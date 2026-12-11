package takeyourminestream.ijustseen.messages;

import net.minecraft.client.MinecraftClient;
import net.minecraft.sound.SoundEvents;
import net.minecraft.util.math.MathHelper;
import net.minecraft.util.math.Vec3d;
import takeyourminestream.ijustseen.platform.ClientHooks;

/**
 * Отвечает за спавн новых сообщений из очереди
 */
public class MessageSpawner {
    /** 8 с при 20 TPS: не дольше HTTP-таймаута загрузки, но и не вечная пауза чата. */
    private static final int EMOTE_WAIT_TICKS = 160;

    private final MessageQueue messageQueue;
    private final MessageLifecycleManager lifecycleManager;
    private final PinnedMessageInteractionManager pinnedInteractionManager;
    private volatile boolean paused = false;
    private int lastSoundTick = -1;

    public MessageSpawner(MessageQueue messageQueue, MessageLifecycleManager lifecycleManager) {
        this.messageQueue = messageQueue;
        this.lifecycleManager = lifecycleManager;
        this.pinnedInteractionManager = new PinnedMessageInteractionManager(lifecycleManager);

        ClientHooks.get().onEndClientTick(client -> {
            TwitchEmoteTextureCache.drainUploads(client);
            if (client.textRenderer != null) {
                lifecycleManager.warmPendingHistoryLayouts(client.textRenderer, 8);
            }
            if (client.player != null && client.world != null) {
                pinnedInteractionManager.tick(client);
                lifecycleManager.updateMessages(client);
                drainReadyQueue(client);
            }
        });
    }

    private void drainReadyQueue(MinecraftClient client) {
        int tick = lifecycleManager.getTickCounter();
        MessageQueue.QueuedMessage queued;
        while ((queued = messageQueue.pollReady(tick)) != null) {
            spawnQueuedMessage(client, queued, tick);
        }
    }

    private void spawnQueuedMessage(MinecraftClient client, MessageQueue.QueuedMessage queued, int tick) {
        String messageText = queued.text;
        Integer authorColor = queued.authorColorRgb;
        var spawnMode = takeyourminestream.ijustseen.config.ModConfig.getMESSAGE_SPAWN_MODE();

        if (spawnMode == takeyourminestream.ijustseen.config.MessageSpawnMode.HUD_WIDGET) {
            var position = Vec3d.ZERO;
            var message = new Message(
                messageText, position, tick, 0, 0, authorColor, Vec3d.ZERO, queued.emotes
            );
            message.setEventType(queued.eventType);
            message.setAuthorMeta(queued.authorMeta);
            PinnedMessageStore.tagWithCurrentDimension(message, client);
            lifecycleManager.addMessage(message);
        } else {
            var position = (spawnMode == takeyourminestream.ijustseen.config.MessageSpawnMode.FRONT_OF_PLAYER)
                ? MessagePosition.generatePositionInFrontOfPlayer(client)
                : MessagePosition.generateRandomPosition(client);
            var playerEyePos = client.player.getEyePos();
            MessageFacing.Angles facing = MessageFacing.towardEye(
                playerEyePos, position, client.player.getYaw()
            );
            var worldOffset = position.subtract(playerEyePos);
            var message = new Message(
                messageText, position, tick, facing.yaw(), facing.pitch(), authorColor, worldOffset, queued.emotes
            );
            message.setEventType(queued.eventType);
            message.setAuthorMeta(queued.authorMeta);
            PinnedMessageStore.tagWithCurrentDimension(message, client);
            lifecycleManager.addMessage(message);
        }
        playNewMessageSound(tick, platformKeyOf(queued.emotes));
    }

    /** Ключ платформы из маркера-эмоута сообщения; null, если платформа неизвестна. */
    private static String platformKeyOf(java.util.List<MessageEmote> emotes) {
        if (emotes == null) {
            return null;
        }
        for (MessageEmote emote : emotes) {
            if ("platform".equals(emote.getProvider())) {
                return emote.getEmoteId();
            }
        }
        return null;
    }

    public void enqueueMessage(String message, Integer authorColorRgb, java.util.List<MessageEmote> emotes, int readyAtTick) {
        enqueueMessage(message, authorColorRgb, emotes, takeyourminestream.ijustseen.integration.chat.ChatEventType.CHAT, readyAtTick);
    }

    public void enqueueMessage(
        String message,
        Integer authorColorRgb,
        java.util.List<MessageEmote> emotes,
        takeyourminestream.ijustseen.integration.chat.ChatEventType eventType,
        int readyAtTick
    ) {
        enqueueMessage(message, authorColorRgb, emotes, eventType, null, readyAtTick);
    }

    public void enqueueMessage(
        String message,
        Integer authorColorRgb,
        java.util.List<MessageEmote> emotes,
        takeyourminestream.ijustseen.integration.chat.ChatEventType eventType,
        MessageAuthorMeta authorMeta,
        int readyAtTick
    ) {
        if (!paused) {
            messageQueue.enqueueMessage(
                message,
                authorColorRgb,
                emotes,
                eventType,
                authorMeta,
                readyAtTick,
                readyAtTick + EMOTE_WAIT_TICKS
            );
        }
    }

    public int getTickCounter() {
        return lifecycleManager.getTickCounter();
    }

    /**
     * Устанавливает новое сообщение для отображения
     * @param message текст сообщения (пустая строка для остановки)
     */
    public void setCurrentMessage(String message) {
        if (message.isEmpty()) {
            messageQueue.clear();
            lifecycleManager.clearAllMessages();
        } else {
            enqueueMessage(message, null, java.util.Collections.emptyList(), getTickCounter());
        }
    }

    public void setCurrentMessage(String message, Integer authorColorRgb) {
        if (message.isEmpty()) {
            messageQueue.clear();
            lifecycleManager.clearAllMessages();
        } else {
            enqueueMessage(message, authorColorRgb, java.util.Collections.emptyList(), getTickCounter());
        }
    }

    public void setCurrentMessage(String message, Integer authorColorRgb, java.util.List<MessageEmote> emotes) {
        setCurrentMessage(message, authorColorRgb, emotes, takeyourminestream.ijustseen.integration.chat.ChatEventType.CHAT);
    }

    public void setCurrentMessage(
        String message,
        Integer authorColorRgb,
        java.util.List<MessageEmote> emotes,
        takeyourminestream.ijustseen.integration.chat.ChatEventType eventType
    ) {
        setCurrentMessage(message, authorColorRgb, emotes, eventType, null);
    }

    public void setCurrentMessage(
        String message,
        Integer authorColorRgb,
        java.util.List<MessageEmote> emotes,
        takeyourminestream.ijustseen.integration.chat.ChatEventType eventType,
        MessageAuthorMeta authorMeta
    ) {
        if (message.isEmpty()) {
            messageQueue.clear();
            lifecycleManager.clearAllMessages();
        } else {
            enqueueMessage(message, authorColorRgb, emotes, eventType, authorMeta, getTickCounter());
        }
    }

    /** Сбрасывает ожидающие сообщения, не трогая уже показанные. */
    public void clearPendingQueue() {
        messageQueue.clear();
    }

    private void playNewMessageSound(int tick, String platformKey) {
        if (!takeyourminestream.ijustseen.config.ModConfig.isENABLE_MESSAGE_SOUND()) {
            return;
        }
        if (platformKey != null
            && !takeyourminestream.ijustseen.config.ModConfig.isPLATFORM_MESSAGE_SOUND(platformKey)) {
            return;
        }
        if (tick == lastSoundTick) {
            return;
        }
        lastSoundTick = tick;

        float volume = (float) MathHelper.clamp(takeyourminestream.ijustseen.config.ModConfig.getMESSAGE_SOUND_VOLUME(), 0.0, 1.0);
        if (volume <= 0.0f) {
            return;
        }

        MinecraftClient client = MinecraftClient.getInstance();
        if (client != null && client.player != null) {
            client.player.playSound(SoundEvents.BLOCK_NOTE_BLOCK_PLING.value(), volume, 1.25f);
        }
    }

    public MessageLifecycleManager getLifecycleManager() {
        return lifecycleManager;
    }

    public PinnedMessageInteractionManager getPinnedInteractionManager() {
        return pinnedInteractionManager;
    }

    public void pause() {
        paused = true;
    }

    public void resume() {
        paused = false;
    }

    public boolean isPaused() {
        return paused;
    }
}
