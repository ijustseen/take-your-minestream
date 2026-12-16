package takeyourminestream.ijustseen.integration.twitch;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import takeyourminestream.ijustseen.TakeYourMineStreamClient;
import takeyourminestream.ijustseen.core.storage.StoragePaths;

import java.io.IOException;
import java.io.Reader;
import java.io.Writer;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.PosixFilePermission;
import java.nio.file.attribute.PosixFilePermissions;
import java.util.Set;

/**
 * Access and refresh tokens for Twitch moderation live in their own file, not in the shared settings JSON.
 */
public final class TwitchTokenStore {
    private static final Gson GSON = new GsonBuilder().setPrettyPrinting().create();
    private static final Object LOCK = new Object();
    private static boolean loaded;
    private static String accessToken = "";
    private static String refreshToken = "";

    private TwitchTokenStore() {}

    public static String getAccessToken() {
        synchronized (LOCK) {
            ensureLoaded();
            return accessToken;
        }
    }

    public static String getRefreshToken() {
        synchronized (LOCK) {
            ensureLoaded();
            return refreshToken;
        }
    }

    public static void set(String access, String refresh) {
        synchronized (LOCK) {
            accessToken = access != null ? access.trim() : "";
            refreshToken = refresh != null ? refresh.trim() : "";
            loaded = true;
            write();
        }
    }

    public static void clear() {
        synchronized (LOCK) {
            accessToken = "";
            refreshToken = "";
            loaded = true;
            try {
                Files.deleteIfExists(file());
            } catch (IOException e) {
                TakeYourMineStreamClient.LOGGER.warn("Could not delete Twitch token file: {}", e.getMessage());
            }
        }
    }

    /**
     * Moves tokens out of the main settings object. Returns true when that object changed and should be rewritten.
     */
    public static boolean migrateOutOfMainConfig(JsonObject raw) {
        if (raw == null) {
            return false;
        }
        boolean present = raw.has("twitchOAuthToken") || raw.has("twitchRefreshToken") || raw.has("twitchOAuthPort");
        if (!present) {
            return false;
        }
        String access = text(raw.get("twitchOAuthToken"));
        String refresh = text(raw.get("twitchRefreshToken"));
        raw.remove("twitchOAuthToken");
        raw.remove("twitchRefreshToken");
        raw.remove("twitchOAuthPort");
        if ((!access.isEmpty() || !refresh.isEmpty()) && getAccessToken().isEmpty() && getRefreshToken().isEmpty()) {
            set(access, refresh);
        }
        return true;
    }

    private static void ensureLoaded() {
        if (loaded) {
            return;
        }
        loaded = true;
        Path path = file();
        if (!Files.isRegularFile(path)) {
            return;
        }
        try (Reader reader = Files.newBufferedReader(path, StandardCharsets.UTF_8)) {
            JsonObject json = GSON.fromJson(reader, JsonObject.class);
            if (json != null) {
                accessToken = text(json.get("accessToken"));
                refreshToken = text(json.get("refreshToken"));
            }
        } catch (Exception e) {
            TakeYourMineStreamClient.LOGGER.warn("Could not read Twitch token file: {}", e.getMessage());
        }
    }

    private static void write() {
        try {
            Path path = file();
            Files.createDirectories(path.getParent());
            try (Writer writer = Files.newBufferedWriter(path, StandardCharsets.UTF_8)) {
                JsonObject json = new JsonObject();
                json.addProperty("accessToken", accessToken);
                json.addProperty("refreshToken", refreshToken);
                GSON.toJson(json, writer);
            }
            restrict(path);
        } catch (IOException e) {
            TakeYourMineStreamClient.LOGGER.warn("Could not write Twitch token file: {}", e.getMessage());
        }
    }

    private static void restrict(Path path) {
        try {
            Set<PosixFilePermission> perms = PosixFilePermissions.fromString("rw-------");
            Files.setPosixFilePermissions(path, perms);
        } catch (UnsupportedOperationException ignored) {
            // Windows has no POSIX mode bits.
        } catch (IOException ignored) {
        }
    }

    private static Path file() {
        return StoragePaths.getModRootDir().resolve("twitch-moderation.json");
    }

    private static String text(JsonElement element) {
        if (element == null || element.isJsonNull()) {
            return "";
        }
        return element.getAsString().trim();
    }
}
