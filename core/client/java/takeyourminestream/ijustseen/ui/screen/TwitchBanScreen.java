package takeyourminestream.ijustseen.ui.screen;

import net.minecraft.client.gui.DrawContext;
import net.minecraft.client.gui.widget.ButtonWidget;
import net.minecraft.client.gui.widget.TextFieldWidget;
import net.minecraft.text.Text;
import takeyourminestream.ijustseen.integration.twitch.TwitchBanActions;
import takeyourminestream.ijustseen.integration.twitch.TwitchModerationClient;
import takeyourminestream.ijustseen.messages.Message;
import takeyourminestream.ijustseen.messages.MessageAuthorMeta;
import takeyourminestream.ijustseen.messages.MessageLifecycleManager;

/**
 * Reason and optional timeout before a Twitch ban. The world message stays until Twitch accepts the ban.
 */
public class TwitchBanScreen extends DimScreen {
    private static final int MAX_REASON = 500;
    /** Twitch timeouts last at most 1,209,600 seconds (14 days). */
    private static final int MAX_TIMEOUT_MINUTES = 14 * 24 * 60;

    private final Message targetMessage;
    private final MessageAuthorMeta authorMeta;
    private final MessageLifecycleManager lifecycleManager;

    private TextFieldWidget reasonField;
    private TextFieldWidget timeoutField;
    private ButtonWidget banButton;
    private ButtonWidget cancelButton;
    private boolean busy;
    private boolean cancelled;
    private Text status;

    public TwitchBanScreen(Message targetMessage, MessageAuthorMeta authorMeta, MessageLifecycleManager lifecycleManager) {
        super(Text.translatable("takeyourstreamchat.ban.title", authorMeta.bestDisplayName()));
        this.targetMessage = targetMessage;
        this.authorMeta = authorMeta;
        this.lifecycleManager = lifecycleManager;
    }

    @Override
    protected void init() {
        int center = this.width / 2;
        int y = this.height / 2 - 46;

        this.reasonField = new TextFieldWidget(this.textRenderer, center - 100, y, 200, 20, Text.translatable("takeyourstreamchat.ban.reason"));
        this.reasonField.setMaxLength(MAX_REASON);
        this.reasonField.setSuggestion(Text.translatable("takeyourstreamchat.ban.reason").getString());
        this.addDrawableChild(this.reasonField);

        this.timeoutField = new TextFieldWidget(this.textRenderer, center - 100, y + 28, 200, 20, Text.translatable("takeyourstreamchat.ban.timeout"));
        this.timeoutField.setMaxLength(6);
        this.timeoutField.setSuggestion(Text.translatable("takeyourstreamchat.ban.timeout").getString());
        this.addDrawableChild(this.timeoutField);

        this.banButton = ButtonWidget.builder(Text.translatable("takeyourstreamchat.ban.confirm"), btn -> submit())
            .dimensions(center - 100, y + 56, 98, 20)
            .build();
        this.cancelButton = ButtonWidget.builder(Text.translatable("takeyourstreamchat.ban.cancel"), btn -> cancel())
            .dimensions(center + 2, y + 56, 98, 20)
            .build();
        this.addDrawableChild(this.banButton);
        this.addDrawableChild(this.cancelButton);
    }

    @Override
    public void tick() {
        super.tick();
        if (targetMessage != null && !targetMessage.isPinned()) {
            targetMessage.incrementFrozenTicks();
        }
    }

    @Override
    public boolean shouldPause() {
        return false;
    }

    @Override
    public void render(DrawContext context, int mouseX, int mouseY, float delta) {
        super.render(context, mouseX, mouseY, delta);
        int center = this.width / 2;
        Text hint = Text.translatable("takeyourstreamchat.ban.timeout_hint");
        context.drawTextWithShadow(this.textRenderer, hint, center - 100, this.height / 2 - 62, 0xFFAAAAAA);
        if (status != null) {
            context.drawTextWithShadow(this.textRenderer, status, center - 100, this.height / 2 + 36, 0xFFFF5555);
        }
    }

    private void submit() {
        if (busy || cancelled) {
            return;
        }
        Integer timeoutSeconds = parseTimeoutMinutes(timeoutField.getText());
        if (timeoutSeconds != null && timeoutSeconds < 0) {
            status = Text.translatable("takeyourstreamchat.ban.bad_timeout");
            return;
        }
        busy = true;
        status = Text.translatable("takeyourstreamchat.ban.working");
        banButton.active = false;
        cancelButton.active = false;
        TwitchModerationClient.banAuthorAsync(authorMeta, reasonField.getText(), timeoutSeconds, success -> {
            if (cancelled) {
                return;
            }
            if (success) {
                TwitchBanActions.dismiss(targetMessage, lifecycleManager);
                this.close();
                return;
            }
            busy = false;
            banButton.active = true;
            cancelButton.active = true;
            status = Text.translatable("takeyourstreamchat.ban.failed");
        });
    }

    private void cancel() {
        cancelled = true;
        this.close();
    }

    /** @return seconds, null for a permanent ban, or -1 when the field is not a valid timeout */
    private static Integer parseTimeoutMinutes(String raw) {
        if (raw == null || raw.isBlank()) {
            return null;
        }
        int minutes;
        try {
            minutes = Integer.parseInt(raw.trim());
        } catch (NumberFormatException e) {
            return -1;
        }
        if (minutes <= 0 || minutes > MAX_TIMEOUT_MINUTES) {
            return -1;
        }
        return minutes * 60;
    }
}
