package takeyourminestream.ijustseen.input;

import net.minecraft.client.MinecraftClient;
import net.minecraft.client.option.KeyBinding;
import net.minecraft.client.util.InputUtil;
import net.minecraft.text.Text;
import org.lwjgl.glfw.GLFW;
import takeyourminestream.ijustseen.TakeYourMineStreamClient;
import takeyourminestream.ijustseen.integration.twitch.TwitchBanActions;
import takeyourminestream.ijustseen.interfaces.IChatConnectionManager;
import takeyourminestream.ijustseen.messages.MessageSpawner;
import takeyourminestream.ijustseen.platform.ClientHooks;
import takeyourminestream.ijustseen.platform.NeoForgeClientHooks;
import takeyourminestream.ijustseen.ui.screen.MessageHistoryScreen;
import takeyourminestream.ijustseen.ui.screen.ModConfigScreen;
import takeyourminestream.ijustseen.utils.Logger;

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
                    TwitchBanActions.tryOpen();
                }
            }
        });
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
