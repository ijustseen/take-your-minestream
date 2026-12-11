package takeyourminestream.ijustseen.mixin.client;

import net.minecraft.client.MinecraftClient;
import net.minecraft.client.Mouse;
import net.minecraft.client.network.ClientPlayerEntity;
import net.minecraft.sound.SoundEvents;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import takeyourminestream.ijustseen.TakeYourMineStreamClient;
import takeyourminestream.ijustseen.config.MessageSpawnMode;
import takeyourminestream.ijustseen.config.ModConfig;
import takeyourminestream.ijustseen.messages.Message;
import takeyourminestream.ijustseen.messages.MessageClickHandler;
import takeyourminestream.ijustseen.messages.PinnedMessageStore;

import java.util.ArrayList;

/** Mixin для обработки кликов по 3D-сообщениям. */
@Mixin(Mouse.class)
public class MouseHandlerMixin {
    @Shadow @Final private MinecraftClient client;

    @Inject(method = "onMouseButton", at = @At("HEAD"), cancellable = true)
    private void onMouseButton(long window, int button, int action, int mods, CallbackInfo ci) {
        if (client.player == null || client.world == null || client.currentScreen != null) {
            return;
        }

        if (ModConfig.getMESSAGE_SPAWN_MODE() == MessageSpawnMode.HUD_WIDGET) {
            return;
        }

        var messageSpawner = TakeYourMineStreamClient.getStaticMessageSpawner();
        if (messageSpawner == null) {
            return;
        }

        var lifecycleManager = messageSpawner.getLifecycleManager();
        if (lifecycleManager == null) {
            return;
        }

        if (button == 1) {
            var interactionManager = messageSpawner.getPinnedInteractionManager();
            if (interactionManager == null) {
                return;
            }

            if (action == 1) {
                if (!client.player.getMainHandStack().isEmpty()) {
                    return;
                }
                if (interactionManager.onRightMousePressed(client)) {
                    ci.cancel();
                }
                return;
            }

            if (action == 0) {
                interactionManager.onRightMouseReleased();
            }
            return;
        }

        if (!ModConfig.isENABLE_CLICK_TO_REMOVE() || button != 0 || action != 1) {
            return;
        }

        if (!client.player.getMainHandStack().isEmpty()) {
            return;
        }

        var candidates = new ArrayList<Message>();
        for (Message message : lifecycleManager.getActiveMessages()) {
            if (!PinnedMessageStore.belongsToCurrentWorld(message, client)) {
                continue;
            }
            if (message.isPinned()) {
                continue;
            }
            candidates.add(message);
        }

        MessageClickHandler.MessageHit hit = MessageClickHandler.findClosestMessageHit(
            client,
            candidates,
            lifecycleManager.getTickCounter()
        );
        if (hit != null) {
            lifecycleManager.removeMessageWithParticles(hit.getMessage(), client);
            ClientPlayerEntity player = MinecraftClient.getInstance().player;
            player.swingHand(player.getActiveHand());
            player.playSound(SoundEvents.ENTITY_PLAYER_ATTACK_CRIT, 0.5f, 1.5f);
            ci.cancel();
        }
    }
}
