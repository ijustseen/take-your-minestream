package takeyourminestream.ijustseen.messages;

import net.minecraft.util.math.Vec3d;
import net.minecraft.client.font.TextRenderer;
import takeyourminestream.ijustseen.core.MessagePanelConstants;
import takeyourminestream.ijustseen.core.text.ChatMessageParser;
import takeyourminestream.ijustseen.ui.gui.MessageCardLayout;

import takeyourminestream.ijustseen.integration.chat.ChatEventType;

import java.util.List;
import java.util.concurrent.atomic.AtomicLong;

/**
 * Модель данных для отображаемого сообщения
 */
public class Message {
    private static final AtomicLong NEXT_ID = new AtomicLong(1);
    /** Возраст сообщений редактора: анимация появления уже прошла, падение ещё не началось. */
    public static final int PREVIEW_AGE = 10;

    private final long id = NEXT_ID.getAndIncrement();
    private final String text;
    private final java.util.List<MessageEmote> emotes;
    private Vec3d position;
    private Vec3d previousPosition;
    private final long spawnTick;
    private int frozenTicks;
    private float yaw;
    private float pitch;
    private float previousYaw;
    private float previousPitch;
    private final Integer authorColorRgb; // null если неизвестен
    // Смещение цели относительно глаз игрока на момент спавна (для Follow Player)
    private final Vec3d targetOffsetFromEye;
    // Текущая скорость для плавного следования
    private Vec3d velocity = Vec3d.ZERO;
    // Отстающая базовая ориентация (yaw), вокруг которой вращается локальное смещение
    private float followBasisYaw;
    private boolean pinned;
    private boolean preview;
    private boolean blockCube;
    private Long historySourceId;
    private String dimensionKey;
    private ChatEventType eventType = ChatEventType.CHAT;
    private MessageAuthorMeta authorMeta;

    private volatile MessagePanelLayout.Dimensions cachedWorldLayout;
    private volatile List<EmoteTextLayout.LineContent> cachedEmoteLines;
    private volatile List<?> cachedWorldWrappedText;
    private volatile MessageCardLayout.Layout cachedHudLayout;
    private volatile int cachedHudMaxWidth = -1;
    private volatile MessageCardLayout.Layout cachedHistoryLayout;
    private volatile int cachedHistoryMaxWidth = -1;
    private volatile ChatMessageParser.ParsedMessage cachedParsed;
    private volatile int cachedWrapWidth = -1;
    
    public Message(String text, Vec3d position, long spawnTick, float yaw, float pitch) {
        this(text, position, spawnTick, yaw, pitch, null, Vec3d.ZERO, java.util.Collections.emptyList());
    }

    public Message(String text, Vec3d position, long spawnTick, float yaw, float pitch, Integer authorColorRgb) {
        this(text, position, spawnTick, yaw, pitch, authorColorRgb, Vec3d.ZERO, java.util.Collections.emptyList());
    }

    public Message(String text, Vec3d position, long spawnTick, float yaw, float pitch, Integer authorColorRgb, Vec3d targetOffsetFromEye) {
        this(text, position, spawnTick, yaw, pitch, authorColorRgb, targetOffsetFromEye, java.util.Collections.emptyList());
    }

    public Message(String text, Vec3d position, long spawnTick, float yaw, float pitch, Integer authorColorRgb, Vec3d targetOffsetFromEye, java.util.List<MessageEmote> emotes) {
        this.text = text;
        this.emotes = emotes == null ? java.util.Collections.emptyList() : java.util.List.copyOf(emotes);
        this.position = position;
        this.spawnTick = spawnTick;
        this.frozenTicks = 0;
        this.yaw = yaw;
        this.pitch = pitch;
        this.previousYaw = yaw;
        this.previousPitch = pitch;
        this.authorColorRgb = authorColorRgb;
        this.targetOffsetFromEye = targetOffsetFromEye;
        this.followBasisYaw = 0.0f;
        this.previousPosition = position;
        this.pinned = false;
    }
    
    public String getText() { 
        return text; 
    }

    public java.util.List<MessageEmote> getEmotes() {
        return emotes;
    }

    /** Ключ пиксельной иконки платформы (provider "platform") или null. */
    public String getPlatformIconKey() {
        for (MessageEmote emote : emotes) {
            if ("platform".equals(emote.getProvider())) {
                return emote.getEmoteId();
            }
        }
        return null;
    }

    /** Ключи бейджей ролей автора (provider "badge") в порядке отображения. */
    public java.util.List<String> getRoleBadgeKeys() {
        java.util.List<String> keys = null;
        for (MessageEmote emote : emotes) {
            if (RoleBadges.PROVIDER.equals(emote.getProvider())) {
                if (keys == null) {
                    keys = new java.util.ArrayList<>(4);
                }
                keys.add(emote.getEmoteId());
            }
        }
        return keys == null ? java.util.List.of() : keys;
    }

    /** Есть ли инлайн-эмоуты, встроенные в текст (исключая иконку платформы). */
    public boolean hasInlineEmotes() {
        for (MessageEmote emote : emotes) {
            if (emote.getStartIndex() >= 0) {
                return true;
            }
        }
        return false;
    }
    
    public Vec3d getPosition() { 
        return position; 
    }
    public void setPosition(Vec3d position) {
        this.previousPosition = this.position;
        this.position = position;
    }
    
    public long getSpawnTick() { 
        return spawnTick; 
    }
    
    public int getFrozenTicks() { 
        return frozenTicks; 
    }
    
    public void incrementFrozenTicks() {
        this.frozenTicks++;
    }
    
    public float getYaw() { return yaw; }
    public void setYaw(float yaw) { this.previousYaw = this.yaw; this.yaw = yaw; }
    public float getPitch() { return pitch; }
    public void setPitch(float pitch) { this.previousPitch = this.pitch; this.pitch = pitch; }
    public Integer getAuthorColorRgb() { return authorColorRgb; }
    public Vec3d getTargetOffsetFromEye() { return targetOffsetFromEye; }
    public Vec3d getVelocity() { return velocity; }
    public void setVelocity(Vec3d velocity) { this.velocity = velocity; }
    public float getFollowBasisYaw() { return followBasisYaw; }
    public void setFollowBasisYaw(float followBasisYaw) { this.followBasisYaw = followBasisYaw; }
    public Vec3d getPreviousPosition() { return previousPosition; }
    public float getPreviousYaw() { return previousYaw; }
    public float getPreviousPitch() { return previousPitch; }
    public boolean isPinned() { return pinned; }
    public boolean isPreview() { return preview; }
    public void setPreview(boolean preview) { this.preview = preview; }
    /** Эталонный куб 1×1 блок вокруг пробного сообщения редактора. */
    public boolean hasBlockCube() { return blockCube; }
    public void setBlockCube(boolean blockCube) { this.blockCube = blockCube; }
    public void setPinned(boolean pinned) { this.pinned = pinned; }
    public long getId() { return id; }
    public Long getHistorySourceId() { return historySourceId; }
    public void setHistorySourceId(Long historySourceId) { this.historySourceId = historySourceId; }
    public String getDimensionKey() { return dimensionKey; }
    public void setDimensionKey(String dimensionKey) { this.dimensionKey = dimensionKey; }
    public ChatEventType getEventType() {
        return eventType != null ? eventType : ChatEventType.CHAT;
    }
    public boolean isEvent() {
        return getEventType().isEvent();
    }
    public void setEventType(ChatEventType eventType) {
        this.eventType = eventType != null ? eventType : ChatEventType.CHAT;
    }
    public MessageAuthorMeta getAuthorMeta() {
        return authorMeta;
    }
    public void setAuthorMeta(MessageAuthorMeta authorMeta) {
        this.authorMeta = authorMeta;
    }
    public boolean isInDimension(String currentDimensionKey) {
        return dimensionKey != null && dimensionKey.equals(currentDimensionKey);
    }
    
    /**
     * Вычисляет эффективный возраст сообщения с учетом замороженного времени
     * @param currentTick текущий тик
     * @return эффективный возраст сообщения в тиках
     */
    public int getEffectiveAge(int currentTick) {
        if (preview) {
            return PREVIEW_AGE;
        }
        int baseAge = currentTick - (int)spawnTick;
        return Math.max(0, baseAge - frozenTicks);
    }

    public MessagePanelLayout.Dimensions getWorldLayout(TextRenderer textRenderer) {
        invalidateLayoutIfWrapChanged();
        MessagePanelLayout.Dimensions cached = cachedWorldLayout;
        if (cached == null) {
            cached = MessagePanelLayout.compute(textRenderer, this);
            cachedWorldLayout = cached;
        }
        return cached;
    }

    /** Уже посчитанный layout без форса вычислений (для дешёвого LOD). */
    public MessagePanelLayout.Dimensions peekWorldLayout() {
        invalidateLayoutIfWrapChanged();
        return cachedWorldLayout;
    }

    public List<EmoteTextLayout.LineContent> getEmoteLines(TextRenderer textRenderer) {
        if (!hasInlineEmotes()) {
            return List.of();
        }
        invalidateLayoutIfWrapChanged();
        List<EmoteTextLayout.LineContent> cached = cachedEmoteLines;
        if (cached == null) {
            cached = EmoteTextLayout.wrap(
                s -> textRenderer.getWidth(s),
                getText(),
                getEmotes(),
                MessageEmote.maxIconSize(getEmotes()) + MessagePanelLayout.EMOTE_ICON_SPACING,
                MessagePanelLayout.wrapWidth(),
                getWorldLayout(textRenderer).firstLineIconOffset()
            );
            cachedEmoteLines = cached;
        }
        return cached;
    }

    public ChatMessageParser.ParsedMessage getParsed() {
        ChatMessageParser.ParsedMessage parsed = cachedParsed;
        if (parsed == null) {
            parsed = ChatMessageParser.parse(text);
            cachedParsed = parsed;
        }
        return parsed;
    }

    public MessageCardLayout.Layout getHistoryLayout(TextRenderer textRenderer, int maxAvailableWidth) {
        invalidateLayoutIfWrapChanged();
        if (cachedHistoryLayout != null && cachedHistoryMaxWidth == maxAvailableWidth) {
            return cachedHistoryLayout;
        }
        TextRenderer fonts = textRenderer;
        MessageCardLayout.Layout layout = MessageCardLayout.compute(fonts, this, maxAvailableWidth);
        cachedHistoryLayout = layout;
        cachedHistoryMaxWidth = maxAvailableWidth;
        return layout;
    }

    public void warmHistoryLayout(TextRenderer textRenderer) {
        if (textRenderer == null || hasWarmedHistoryLayout()) {
            return;
        }
        getParsed();
        getHistoryLayout(textRenderer, MessagePanelConstants.MESSAGE_WRAP_WIDTH);
    }

    public boolean hasWarmedHistoryLayout() {
        return cachedParsed != null
            && cachedHistoryLayout != null
            && cachedHistoryMaxWidth == MessagePanelConstants.MESSAGE_WRAP_WIDTH;
    }

    public MessageCardLayout.Layout getHudLayout(TextRenderer textRenderer, int maxAvailableWidth) {
        invalidateLayoutIfWrapChanged();
        if (cachedHudLayout != null && cachedHudMaxWidth == maxAvailableWidth) {
            return cachedHudLayout;
        }
        MessageCardLayout.Layout layout = MessageCardLayout.computeHud(textRenderer, this, maxAvailableWidth);
        cachedHudLayout = layout;
        cachedHudMaxWidth = maxAvailableWidth;
        return layout;
    }

    /** Перенесённые строки 3D-текста; тип строки зависит от версии MC, поэтому хранится без параметра. */
    @SuppressWarnings("unchecked")
    public <T> List<T> getWorldWrappedText(java.util.function.Supplier<List<T>> compute) {
        invalidateLayoutIfWrapChanged();
        List<?> cached = cachedWorldWrappedText;
        if (cached == null) {
            cached = compute.get();
            cachedWorldWrappedText = cached;
        }
        return (List<T>) cached;
    }

    private void invalidateLayoutIfWrapChanged() {
        int wrapWidth = MessagePanelLayout.wrapWidth();
        if (cachedWrapWidth != wrapWidth) {
            cachedWorldLayout = null;
            cachedEmoteLines = null;
            cachedWorldWrappedText = null;
            cachedHudLayout = null;
            cachedHistoryLayout = null;
            cachedWrapWidth = wrapWidth;
        }
    }
}
