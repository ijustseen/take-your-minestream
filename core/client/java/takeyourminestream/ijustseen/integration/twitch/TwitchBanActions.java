package takeyourminestream.ijustseen.integration.twitch;

import net.minecraft.client.MinecraftClient;
import net.minecraft.sound.SoundEvents;
import net.minecraft.text.Text;
import takeyourminestream.ijustseen.TakeYourMineStreamClient;
import takeyourminestream.ijustseen.config.MessageSpawnMode;
import takeyourminestream.ijustseen.config.ModConfig;
import takeyourminestream.ijustseen.messages.Message;
import takeyourminestream.ijustseen.messages.MessageAuthorMeta;
import takeyourminestream.ijustseen.messages.MessageClickHandler;
import takeyourminestream.ijustseen.messages.MessageLifecycleManager;
import takeyourminestream.ijustseen.messages.MessageSpawner;
import takeyourminestream.ijustseen.messages.PinnedMessageInteractionManager;
import takeyourminestream.ijustseen.messages.PinnedMessageStore;
import takeyourminestream.ijustseen.ui.screen.TwitchBanScreen;
import takeyourminestream.ijustseen.utils.HudOverlayCompat;
import takeyourminestream.ijustseen.utils.Logger;
import takeyourminestream.ijustseen.utils.ScreenNavigationCompat;

import java.util.ArrayList;

/** Opens the Twitch ban screen for the dragged or looked-at message. */
public final class TwitchBanActions {
    private TwitchBanActions() {}

    public static void tryOpen() {
        try {
            MinecraftClient client = MinecraftClient.getInstance();
            if (client == null || client.player == null || client.world == null || client.currentScreen != null) {
                return;
            }
            if (ModConfig.getMESSAGE_SPAWN_MODE() == MessageSpawnMode.HUD_WIDGET) {
                return;
            }
            MessageSpawner spawner = TakeYourMineStreamClient.getStaticMessageSpawner();
            if (spawner == null || spawner.getLifecycleManager() == null) {
                return;
            }
            MessageLifecycleManager lifecycle = spawner.getLifecycleManager();
            PinnedMessageInteractionManager interaction = spawner.getPinnedInteractionManager();

            Message target = interaction != null ? interaction.getDraggedMessage() : null;
            if (target == null) {
                var candidates = new ArrayList<Message>();
                for (Message message : lifecycle.getActiveMessages()) {
                    if (PinnedMessageStore.belongsToCurrentWorld(message, client)) {
                        candidates.add(message);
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
                HudOverlayCompat.setOverlayMessage(client, Text.translatable("takeyourstreamchat.ban.no_target"), false);
                return;
            }

            MessageAuthorMeta meta = target.getAuthorMeta();
            if (meta == null || !meta.isTwitch()) {
                HudOverlayCompat.setOverlayMessage(client, Text.translatable("takeyourstreamchat.ban.not_twitch"), false);
                return;
            }
            boolean hasId = meta.twitchUserId() != null && !meta.twitchUserId().isBlank();
            boolean hasLogin = meta.authorLogin() != null && !meta.authorLogin().isBlank();
            if (!hasId && !hasLogin) {
                HudOverlayCompat.setOverlayMessage(client, Text.translatable("takeyourstreamchat.ban.no_id"), false);
                return;
            }

            if (interaction != null) {
                interaction.cancelDrag();
            }
            ScreenNavigationCompat.open(client, new TwitchBanScreen(target, meta, lifecycle));
        } catch (Exception e) {
            Logger.error("Failed to open Twitch ban screen", e);
            Logger.sendErrorToPlayer("Failed to open Twitch ban screen");
        }
    }

    public static void dismiss(Message message, MessageLifecycleManager lifecycle) {
        MinecraftClient client = MinecraftClient.getInstance();
        if (message == null || lifecycle == null || client == null) {
            return;
        }
        boolean wasPinned = message.isPinned();
        if (wasPinned) {
            message.setPinned(false);
        }
        lifecycle.removeMessageWithParticles(message, client);
        if (wasPinned) {
            PinnedMessageStore.saveForCurrentWorld(lifecycle);
        }
        if (client.player != null) {
            client.player.playSound(SoundEvents.ENTITY_PLAYER_ATTACK_CRIT, 0.5f, 1.3f);
        }
    }
}
