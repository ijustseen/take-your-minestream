package takeyourminestream.ijustseen.input;

import net.minecraft.client.MinecraftClient;
import net.minecraft.client.option.KeyBinding;
import net.minecraft.client.util.InputUtil;
import net.minecraft.text.Text;
import org.lwjgl.glfw.GLFW;
import takeyourminestream.ijustseen.TakeYourMineStreamClient;
import takeyourminestream.ijustseen.config.MessageSpawnMode;
import takeyourminestream.ijustseen.config.ModConfig;
import takeyourminestream.ijustseen.integration.chat.ChatPlatform;
import takeyourminestream.ijustseen.interfaces.IChatConnectionManager;
import takeyourminestream.ijustseen.messages.Message;
import takeyourminestream.ijustseen.messages.MessageAuthorMeta;
import takeyourminestream.ijustseen.messages.MessageClickHandler;
import takeyourminestream.ijustseen.messages.MessageSpawner;
import takeyourminestream.ijustseen.messages.PinnedMessageStore;
import takeyourminestream.ijustseen.platform.ClientHooks;
import takeyourminestream.ijustseen.platform.NeoForgeClientHooks;
import takeyourminestream.ijustseen.ui.screen.MessageHistoryScreen;
import takeyourminestream.ijustseen.ui.screen.ModConfigScreen;
import takeyourminestream.ijustseen.ui.screen.TwitchBanBookScreen;
import takeyourminestream.ijustseen.utils.HudOverlayCompat;
import takeyourminestream.ijustseen.utils.Logger;

import java.util.ArrayList;

/** Keybindings для NeoForge 1.21.1 (категория — String, хуки через ClientHooks). */
public class KeyBindingManager {
    private static final String KEY_CATEGORY = "key.categories.takeyourstreamchat";
    private final IChatConnectionManager chatConnectionManager;
    private final MessageSpawner messageSpawner;
    private volatile KeyBinding openConfigScreenKeyBinding;
    private volatile KeyBinding startAndStopMessagesKeyBinding;
    private volatile KeyBinding openMessageHistoryKeyBinding;
    private volatile KeyBinding banAuthorKeyBinding;

    public KeyBindingManager(IChatConnectionManager chatConnectionManager, MessageSpawner messageSpawner) {
        this.chatConnectionManager = chatConnectionManager;
        this.messageSpawner = messageSpawner;
    }

    public void registerKeyBindings() {
        ClientHooks hooks = ClientHooks.get();
        if (hooks instanceof NeoForgeClientHooks neoHooks) {
            neoHooks.registerKeyBindingDeferred(
                () -> new KeyBinding(
                    "key.takeyourstreamchat.openconfig",
                    InputUtil.Type.KEYSYM,
                    GLFW.GLFW_KEY_RIGHT_BRACKET,
                    KEY_CATEGORY
                ),
                key -> openConfigScreenKeyBinding = key
            );
            neoHooks.registerKeyBindingDeferred(
                () -> new KeyBinding(
                    "key.takeyourstreamchat.startandstop",
                    InputUtil.Type.KEYSYM,
                    GLFW.GLFW_KEY_LEFT_BRACKET,
                    KEY_CATEGORY
                ),
                key -> startAndStopMessagesKeyBinding = key
            );
            neoHooks.registerKeyBindingDeferred(
                () -> new KeyBinding(
                    "key.takeyourstreamchat.openhistory",
                    InputUtil.Type.KEYSYM,
                    GLFW.GLFW_KEY_BACKSLASH,
                    KEY_CATEGORY
                ),
                key -> openMessageHistoryKeyBinding = key
            );
            neoHooks.registerKeyBindingDeferred(
                () -> new KeyBinding(
                    "key.takeyourstreamchat.banauthor",
                    InputUtil.Type.KEYSYM,
                    GLFW.GLFW_KEY_KP_SUBTRACT,
                    KEY_CATEGORY
                ),
                key -> banAuthorKeyBinding = key
            );
        } else {
            openConfigScreenKeyBinding = hooks.registerKeyBinding(new KeyBinding(
                "key.takeyourstreamchat.openconfig",
                InputUtil.Type.KEYSYM,
                GLFW.GLFW_KEY_RIGHT_BRACKET,
                KEY_CATEGORY
            ));

            startAndStopMessagesKeyBinding = hooks.registerKeyBinding(new KeyBinding(
                "key.takeyourstreamchat.startandstop",
                InputUtil.Type.KEYSYM,
                GLFW.GLFW_KEY_LEFT_BRACKET,
                KEY_CATEGORY
            ));

            openMessageHistoryKeyBinding = hooks.registerKeyBinding(new KeyBinding(
                "key.takeyourstreamchat.openhistory",
                InputUtil.Type.KEYSYM,
                GLFW.GLFW_KEY_BACKSLASH,
                KEY_CATEGORY
            ));

            banAuthorKeyBinding = hooks.registerKeyBinding(new KeyBinding(
                "key.takeyourstreamchat.banauthor",
                InputUtil.Type.KEYSYM,
                GLFW.GLFW_KEY_KP_SUBTRACT,
                KEY_CATEGORY
            ));
        }

        hooks.onEndClientTick(client -> {
            KeyBinding openConfig = openConfigScreenKeyBinding;
            if (openConfig != null) {
                while (openConfig.wasPressed()) {
                    handleOpenConfigScreen();
                }
            }
            KeyBinding startStop = startAndStopMessagesKeyBinding;
            if (startStop != null) {
                while (startStop.wasPressed()) {
                    handleChatToggle();
                }
            }
            KeyBinding openHistory = openMessageHistoryKeyBinding;
            if (openHistory != null) {
                while (openHistory.wasPressed()) {
                    handleOpenMessageHistory();
                }
            }
            KeyBinding banAuthor = banAuthorKeyBinding;
            if (banAuthor != null) {
                while (banAuthor.wasPressed()) {
                    handleBanTargetedAuthor();
                }
            }
        });
    }

    private void handleBanTargetedAuthor() {
        try {
            MinecraftClient client = MinecraftClient.getInstance();
            if (client == null || client.player == null || client.world == null || client.currentScreen != null) {
                return;
            }
            if (ModConfig.getMESSAGE_SPAWN_MODE() == MessageSpawnMode.HUD_WIDGET) {
                return;
            }
            MessageSpawner spawner = this.messageSpawner != null
                ? this.messageSpawner
                : TakeYourMineStreamClient.getStaticMessageSpawner();
            if (spawner == null) {
                return;
            }
            var lifecycle = spawner.getLifecycleManager();
            if (lifecycle == null) {
                return;
            }

            Message target = null;
            var interactionManager = spawner.getPinnedInteractionManager();
            if (interactionManager != null) {
                target = interactionManager.getDraggedMessage();
            }

            if (target == null) {
                var candidates = new ArrayList<Message>();
                for (Message msg : lifecycle.getActiveMessages()) {
                    if (PinnedMessageStore.belongsToCurrentWorld(msg, client)) {
                        candidates.add(msg);
                    }
                }
                MessageClickHandler.MessageHit hit = MessageClickHandler.findClosestMessageHit(
                    client,
                    candidates,
                    lifecycle.getTickCounter()
                );
                if (hit != null) {
                    target = hit.getMessage();
                }
            }

            if (target == null) {
                HudOverlayCompat.setOverlayMessage(client, Text.translatable("takeyourstreamchat.ban_book.no_target"), false);
                return;
            }

            MessageAuthorMeta meta = resolveTwitchAuthorMeta(target);
            if (meta == null || !meta.isTwitch()) {
                HudOverlayCompat.setOverlayMessage(client, Text.translatable("takeyourstreamchat.ban_book.not_twitch"), false);
                return;
            }

            if (interactionManager != null) {
                interactionManager.cancelDrag();
            }
            client.setScreen(new TwitchBanBookScreen(target, meta, lifecycle));
        } catch (Exception e) {
            Logger.error("Failed to open Twitch ban book screen", e);
            Logger.sendErrorToPlayer("Failed to open Twitch ban screen");
        }
    }

    private static MessageAuthorMeta resolveTwitchAuthorMeta(Message message) {
        MessageAuthorMeta meta = message.getAuthorMeta();
        if (meta != null) {
            return meta;
        }
        // Fallback for older pinned Twitch messages saved before metadata persistence.
        if ("twitch".equals(message.getPlatformIconKey())) {
            String author = message.getParsed().username();
            if (author != null) {
                String clean = author.replaceAll("§.", "").replaceFirst("^\\[dev\\]\\s*", "").trim();
                if (!clean.isEmpty()) {
                    return new MessageAuthorMeta(ChatPlatform.TWITCH, clean.toLowerCase(), clean, null, null);
                }
            }
        }
        return null;
    }

    private void handleOpenConfigScreen() {
        try {
            net.minecraft.client.MinecraftClient.getInstance().setScreen(new ModConfigScreen());
        } catch (Exception e) {
            Logger.error("Failed to open settings screen", e);
            Logger.sendErrorToPlayer("Failed to open settings screen");
        }
    }

    private void handleOpenMessageHistory() {
        try {
            MessageSpawner spawner = this.messageSpawner != null
                ? this.messageSpawner
                : TakeYourMineStreamClient.getStaticMessageSpawner();
            if (spawner == null) {
                return;
            }
            var client = net.minecraft.client.MinecraftClient.getInstance();
            if (client.currentScreen instanceof MessageHistoryScreen) {
                return;
            }
            var lifecycle = spawner.getLifecycleManager();
            if (client.textRenderer != null) {
                lifecycle.warmHistoryLayouts(client.textRenderer);
            }
            client.setScreen(new MessageHistoryScreen(client.currentScreen, lifecycle));
        } catch (Exception e) {
            Logger.error("Failed to open message history", e);
            Logger.sendErrorToPlayer("Failed to open message history");
        }
    }

    private void handleChatToggle() {
        try {
            MessageSpawner spawner = this.messageSpawner != null
                ? this.messageSpawner
                : TakeYourMineStreamClient.getStaticMessageSpawner();
            if (chatConnectionManager.isParserEnabled()) {
                chatConnectionManager.disconnect();
            } else if (spawner != null) {
                chatConnectionManager.connect(spawner);
            }
        } catch (Exception e) {
            TakeYourMineStreamClient.LOGGER.error("Chat connection error: ", e);
        }
    }

    public KeyBinding getOpenConfigScreenKeyBinding() {
        return openConfigScreenKeyBinding;
    }
}
