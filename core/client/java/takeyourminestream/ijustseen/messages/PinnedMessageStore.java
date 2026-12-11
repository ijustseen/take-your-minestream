package takeyourminestream.ijustseen.messages;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.reflect.TypeToken;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.network.ServerInfo;
import net.minecraft.util.WorldSavePath;
import net.minecraft.util.math.Vec3d;
import takeyourminestream.ijustseen.core.storage.StoragePaths;
import takeyourminestream.ijustseen.utils.Logger;

import java.io.IOException;
import java.io.Reader;
import java.io.Writer;
import java.lang.reflect.Type;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;

/**
 * Хранилище закреплённых сообщений на уровне мира/сервера + измерения.
 */
public final class PinnedMessageStore {
    private static final Gson GSON = new GsonBuilder().setPrettyPrinting().create();
    private static final String STORE_DIR = "pinned-messages";
    private static final Type FILE_TYPE = new TypeToken<PinnedMessagesFile>() {}.getType();

    private PinnedMessageStore() {}

    public static synchronized void loadForCurrentWorld(MessageLifecycleManager lifecycleManager) {
        MinecraftClient client = MinecraftClient.getInstance();
        if (client == null || client.world == null || lifecycleManager == null) {
            return;
        }

        removeAllPinnedInMemory(lifecycleManager);

        Path currentScopedFile = getStorageFile(client);
        Path file = currentScopedFile;

        if (Files.notExists(currentScopedFile)) {
            Path legacyFile = getLegacyStorageFile(client);
            if (Files.exists(legacyFile)) {
                file = legacyFile;
            } else {
                ensureFileExists(currentScopedFile, resolveWorldDimensionKey(client));
                file = currentScopedFile;
            }
        }

        if (!Files.exists(file)) {
            return;
        }

        String dimensionKey = getCurrentDimensionKey(client);

        try (Reader reader = Files.newBufferedReader(file)) {
            PinnedMessagesFile data = GSON.fromJson(reader, FILE_TYPE);
            if (data == null || data.messages == null) {
                return;
            }

            for (PinnedMessageEntry entry : data.messages) {
                if (entry == null || entry.text == null || entry.text.isBlank()) {
                    continue;
                }

                Message message = new Message(
                    entry.text,
                    new Vec3d(entry.x, entry.y, entry.z),
                    lifecycleManager.getTickCounter(),
                    entry.yaw,
                    entry.pitch,
                    entry.authorColorRgb,
                    Vec3d.ZERO,
                    entry.emotes != null ? entry.emotes.stream()
                        .map(e -> new MessageEmote(e.provider, e.emoteId, e.emoteCode, e.startIndex, e.endIndex))
                        .collect(java.util.stream.Collectors.toList()) : java.util.Collections.emptyList()
                );
                message.setPinned(true);
                message.setDimensionKey(dimensionKey);
                if (entry.eventType != null && !entry.eventType.isBlank()) {
                    try {
                        message.setEventType(takeyourminestream.ijustseen.integration.chat.ChatEventType.valueOf(entry.eventType));
                    } catch (IllegalArgumentException ignored) {
                    }
                }
                if (entry.platform != null || entry.authorLogin != null || entry.twitchUserId != null) {
                    takeyourminestream.ijustseen.integration.chat.ChatPlatform plat = null;
                    if (entry.platform != null && !entry.platform.isBlank()) {
                        try {
                            plat = takeyourminestream.ijustseen.integration.chat.ChatPlatform.valueOf(entry.platform);
                        } catch (IllegalArgumentException ignored) {
                        }
                    }
                    message.setAuthorMeta(new MessageAuthorMeta(
                        plat,
                        entry.authorLogin,
                        entry.authorDisplayName,
                        entry.twitchUserId,
                        entry.twitchRoomId
                    ));
                }
                // Эмоуты пинов грузим лениво при первом FULL-рендере (MessageRenderLod),
                // иначе сотни пинов сразу забивают GPU/сеть при входе в мир.
                lifecycleManager.addPinnedMessage(message);
            }
        } catch (Exception e) {
            Logger.error("Failed to load pinned messages", e);
        }
    }

    public static synchronized void saveForCurrentWorld(MessageLifecycleManager lifecycleManager) {
        MinecraftClient client = MinecraftClient.getInstance();
        if (client == null || client.world == null || lifecycleManager == null) {
            return;
        }

        saveForDimension(lifecycleManager, getCurrentDimensionKey(client));
    }

    public static synchronized void saveForDimension(MessageLifecycleManager lifecycleManager, String dimensionKey) {
        MinecraftClient client = MinecraftClient.getInstance();
        if (client == null || lifecycleManager == null || dimensionKey == null || dimensionKey.isBlank()) {
            return;
        }

        Path file = getStorageFileForDimension(client, dimensionKey);
        String worldKey = resolveBaseWorldKey(client) + "|dimension:" + dimensionKey;

        List<PinnedMessageEntry> entries = lifecycleManager.getLiveMessages().stream()
            .filter(Message::isPinned)
            .filter(message -> dimensionKey.equals(message.getDimensionKey()))
            .sorted(Comparator.comparing(Message::getText))
            .map(message -> {
                PinnedMessageEntry entry = new PinnedMessageEntry();
                entry.text = message.getText();
                entry.x = message.getPosition().x;
                entry.y = message.getPosition().y;
                entry.z = message.getPosition().z;
                entry.yaw = message.getYaw();
                entry.pitch = message.getPitch();
                entry.authorColorRgb = message.getAuthorColorRgb();
                entry.eventType = message.getEventType().name();
                MessageAuthorMeta meta = message.getAuthorMeta();
                if (meta != null) {
                    entry.platform = meta.platform() != null ? meta.platform().name() : null;
                    entry.authorLogin = meta.authorLogin();
                    entry.authorDisplayName = meta.authorDisplayName();
                    entry.twitchUserId = meta.twitchUserId();
                    entry.twitchRoomId = meta.twitchRoomId();
                }
                entry.emotes = message.getEmotes().stream()
                    .map(e -> {
                        PinnedEmoteEntry pe = new PinnedEmoteEntry();
                        pe.provider = e.getProvider();
                        pe.emoteId = e.getEmoteId();
                        pe.emoteCode = e.getEmoteCode();
                        pe.startIndex = e.getStartIndex();
                        pe.endIndex = e.getEndIndex();
                        return pe;
                    })
                    .collect(java.util.stream.Collectors.toList());
                return entry;
            })
            .toList();

        PinnedMessagesFile data = new PinnedMessagesFile();
        data.schemaVersion = 1;
        data.worldKey = worldKey;
        data.messages = new ArrayList<>(entries);

        try {
            Files.createDirectories(file.getParent());
            try (Writer writer = Files.newBufferedWriter(file)) {
                GSON.toJson(data, FILE_TYPE, writer);
            }
        } catch (IOException e) {
            Logger.error("Failed to save pinned messages", e);
        }
    }

    /** Стирает закрепления текущего измерения и перезаписывает его файл. */
    public static synchronized void clearCurrentWorld(MessageLifecycleManager lifecycleManager) {
        if (lifecycleManager == null) {
            return;
        }
        removeAllPinnedInMemory(lifecycleManager);
        saveForCurrentWorld(lifecycleManager);
        MinecraftClient client = MinecraftClient.getInstance();
        if (client == null) {
            return;
        }
        try {
            Files.deleteIfExists(getLegacyStorageFile(client));
        } catch (IOException e) {
            Logger.error("Failed to clear legacy pinned messages", e);
        }
    }

    /** Стирает закрепления во всех мирах и измерениях. */
    public static synchronized void clearAll(MessageLifecycleManager lifecycleManager) {
        if (lifecycleManager != null) {
            removeAllPinnedInMemory(lifecycleManager);
        }
        Path dir = StoragePaths.getModRootDir().resolve(STORE_DIR);
        if (!Files.isDirectory(dir)) {
            return;
        }
        try (var files = Files.list(dir)) {
            for (Path file : files.toList()) {
                if (Files.isRegularFile(file)) {
                    Files.deleteIfExists(file);
                }
            }
        } catch (IOException e) {
            Logger.error("Failed to clear pinned messages", e);
        }
    }

    private static void removeAllPinnedInMemory(MessageLifecycleManager lifecycleManager) {
        List<Message> activeMessages = new ArrayList<>(lifecycleManager.getLiveMessages());
        for (Message message : activeMessages) {
            if (message.isPinned()) {
                lifecycleManager.removeMessageWithoutParticles(message);
            }
        }
    }

    private static void ensureFileExists(Path file, String worldKey) {
        try {
            Files.createDirectories(file.getParent());
            if (Files.notExists(file)) {
                PinnedMessagesFile data = new PinnedMessagesFile();
                data.schemaVersion = 1;
                data.worldKey = worldKey;
                data.messages = new ArrayList<>();
                try (Writer writer = Files.newBufferedWriter(file)) {
                    GSON.toJson(data, FILE_TYPE, writer);
                }
            }
        } catch (IOException e) {
            Logger.error("Failed to prepare pinned messages file", e);
        }
    }

    public static String getCurrentDimensionKey(MinecraftClient client) {
        return resolveDimensionKey(client);
    }

    public static void tagWithCurrentDimension(Message message, MinecraftClient client) {
        if (message != null && client != null && client.world != null) {
            message.setDimensionKey(getCurrentDimensionKey(client));
        }
    }

    public static boolean belongsToCurrentWorld(Message message, MinecraftClient client) {
        if (message == null || client == null || client.world == null) {
            return false;
        }
        return message.isInDimension(getCurrentDimensionKey(client));
    }

    private static Path getStorageFileForDimension(MinecraftClient client, String dimensionKey) {
        Path modRoot = StoragePaths.getModRootDir();
        Path legacyRoot = StoragePaths.getLegacyModRootDir();
        StoragePaths.migrateDirectoryIfNeeded(legacyRoot.resolve(STORE_DIR), modRoot.resolve(STORE_DIR));
        StoragePaths.migrateDirectoryIfNeeded(StoragePaths.getLegacyGameModRootDir().resolve(STORE_DIR), modRoot.resolve(STORE_DIR));
        String worldKey = resolveBaseWorldKey(client) + "|dimension:" + dimensionKey;
        String fileName = sanitize(worldKey) + "-" + shortHash(worldKey) + ".json";
        return modRoot.resolve(STORE_DIR).resolve(fileName);
    }

    private static Path getStorageFile(MinecraftClient client) {
        return getStorageFileForDimension(client, resolveDimensionKey(client));
    }

    private static Path getLegacyStorageFile(MinecraftClient client) {
        Path modRoot = StoragePaths.getModRootDir();
        String legacyWorldKey = resolveBaseWorldKey(client);
        String legacyFileName = sanitize(legacyWorldKey) + "-" + shortHash(legacyWorldKey) + ".json";
        return modRoot.resolve(STORE_DIR).resolve(legacyFileName);
    }

    private static String resolveWorldDimensionKey(MinecraftClient client) {
        return resolveBaseWorldKey(client) + "|dimension:" + resolveDimensionKey(client);
    }

    private static String resolveBaseWorldKey(MinecraftClient client) {
        ServerInfo serverInfo = client.getCurrentServerEntry();
        if (serverInfo != null && serverInfo.address != null && !serverInfo.address.isBlank()) {
            return "server:" + serverInfo.address.toLowerCase(Locale.ROOT).trim();
        }

        if (client.getServer() != null) {
            try {
                String levelName = client.getServer().getSaveProperties().getLevelName();
                Path levelPath = client.getServer().getSavePath(WorldSavePath.ROOT);
                String folder = levelPath.getFileName() != null ? levelPath.getFileName().toString() : "singleplayer";
                return "world:" + levelName + ":" + folder;
            } catch (Exception ignored) {
                // fallback ниже
            }
        }

        return "unknown-world";
    }

    private static String resolveDimensionKey(MinecraftClient client) {
        if (client.world != null) {
            return client.world.getRegistryKey().getValue().toString();
        }

        return "unknown-dimension";
    }

    private static String sanitize(String input) {
        return input.replaceAll("[^a-zA-Z0-9._-]", "_");
    }

    private static String shortHash(String input) {
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            byte[] bytes = digest.digest(input.getBytes(java.nio.charset.StandardCharsets.UTF_8));
            StringBuilder sb = new StringBuilder();
            for (int i = 0; i < 6; i++) {
                sb.append(String.format("%02x", bytes[i]));
            }
            return sb.toString();
        } catch (NoSuchAlgorithmException e) {
            return Integer.toHexString(input.hashCode());
        }
    }

    @SuppressWarnings("unused")
    private static final class PinnedMessagesFile {
        int schemaVersion;
        String worldKey;
        List<PinnedMessageEntry> messages;
    }

    private static final class PinnedMessageEntry {
        String text;
        double x;
        double y;
        double z;
        float yaw;
        float pitch;
        Integer authorColorRgb;
        String eventType;
        String platform;
        String authorLogin;
        String authorDisplayName;
        String twitchUserId;
        String twitchRoomId;
        List<PinnedEmoteEntry> emotes;
    }

    private static final class PinnedEmoteEntry {
        String provider;
        String emoteId;
        String emoteCode;
        int startIndex;
        int endIndex;
    }
}
