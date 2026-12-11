package takeyourminestream.ijustseen.ui.screen;

import net.minecraft.client.MinecraftClient;
import net.minecraft.client.gui.DrawContext;
import net.minecraft.client.gui.screen.Screen;
import net.minecraft.client.gui.screen.ingame.BookScreen;
import net.minecraft.client.gui.widget.ButtonWidget;
import net.minecraft.client.util.SelectionManager;
import net.minecraft.sound.SoundEvents;
import net.minecraft.text.OrderedText;
import net.minecraft.text.Text;
import net.minecraft.util.Formatting;
import org.lwjgl.glfw.GLFW;
import takeyourminestream.ijustseen.integration.twitch.TwitchModerationClient;
import takeyourminestream.ijustseen.messages.Message;
import takeyourminestream.ijustseen.messages.MessageAuthorMeta;
import takeyourminestream.ijustseen.messages.MessageLifecycleManager;
import takeyourminestream.ijustseen.messages.PinnedMessageStore;

import java.util.ArrayList;
import java.util.List;

/**
 * Book & Quill style screen for entering a Twitch ban reason and confirming the ban.
 */
public class TwitchBanBookScreen extends Screen {
    private static final int BOOK_WIDTH = 192;
    private static final int BOOK_HEIGHT = 192;
    private static final int PAGE_OFFSET_X = 36;
    private static final int PAGE_WIDTH = 114;
    private static final int MAX_REASON_LENGTH = 500;

    private static final int INK_PRIMARY = 0xFF000000;
    private static final int INK_MUTED = 0xFF6B5B45;
    private static final int INK_PLACEHOLDER = 0xFF8C7B63;
    private static final int DIVIDER_COLOR = 0x555C4A32;
    private static final int SELECTION_COLOR = 0x553366CC;

    private final Message targetMessage;
    private final MessageAuthorMeta authorMeta;
    private final MessageLifecycleManager lifecycleManager;

    private String reason = "";
    private SelectionManager selectionManager;
    private int tickCounter;

    public TwitchBanBookScreen(
        Message targetMessage,
        MessageAuthorMeta authorMeta,
        MessageLifecycleManager lifecycleManager
    ) {
        super(Text.translatable("takeyourstreamchat.ban_book.title", authorMeta.bestDisplayName()));
        this.targetMessage = targetMessage;
        this.authorMeta = authorMeta;
        this.lifecycleManager = lifecycleManager;
    }

    @Override
    protected void init() {
        this.selectionManager = new SelectionManager(
            () -> this.reason,
            value -> this.reason = value,
            SelectionManager.makeClipboardGetter(this.client),
            SelectionManager.makeClipboardSetter(this.client),
            value -> value != null && value.length() <= MAX_REASON_LENGTH
        );
        this.selectionManager.putCursorAtEnd();

        int bookY = bookTop();
        int buttonsY = bookY + BOOK_HEIGHT + 4;

        this.addDrawableChild(ButtonWidget.builder(
            Text.translatable("takeyourstreamchat.ban_book.sign"),
            btn -> confirmAndBan()
        ).dimensions(this.width / 2 - 100, buttonsY, 98, 20).build());

        this.addDrawableChild(ButtonWidget.builder(
            Text.translatable("takeyourstreamchat.ban_book.cancel"),
            btn -> this.close()
        ).dimensions(this.width / 2 + 2, buttonsY, 98, 20).build());
    }

    @Override
    public boolean shouldPause() {
        return false;
    }

    @Override
    public void tick() {
        super.tick();
        tickCounter++;
        // Keep a non-pinned target message frozen while the moderator types the ban reason.
        if (targetMessage != null && !targetMessage.isPinned()) {
            targetMessage.incrementFrozenTicks();
        }
    }

    private void confirmAndBan() {
        MinecraftClient mc = this.client != null ? this.client : MinecraftClient.getInstance();
        if (targetMessage != null && lifecycleManager != null && mc != null) {
            boolean wasPinned = targetMessage.isPinned();
            if (wasPinned) {
                targetMessage.setPinned(false);
            }
            lifecycleManager.removeMessageWithParticles(targetMessage, mc);
            if (wasPinned) {
                PinnedMessageStore.saveForCurrentWorld(lifecycleManager);
            }
            if (mc.player != null) {
                mc.player.playSound(SoundEvents.ENTITY_PLAYER_ATTACK_CRIT, 0.5f, 1.3f);
            }
        }
        TwitchModerationClient.banAuthorAsync(authorMeta, this.reason);
        this.close();
    }

    @Override
    public boolean keyPressed(int keyCode, int scanCode, int modifiers) {
        if (keyCode == GLFW.GLFW_KEY_ESCAPE) {
            this.close();
            return true;
        }
        if ((keyCode == GLFW.GLFW_KEY_ENTER || keyCode == GLFW.GLFW_KEY_KP_ENTER)) {
            boolean ctrl = (modifiers & GLFW.GLFW_MOD_CONTROL) != 0 || (modifiers & GLFW.GLFW_MOD_SUPER) != 0;
            if (ctrl) {
                confirmAndBan();
                return true;
            }
            if (this.selectionManager != null) {
                this.selectionManager.insert('\n');
                return true;
            }
        }
        if (this.selectionManager != null && this.selectionManager.handleSpecialKey(keyCode)) {
            return true;
        }
        return super.keyPressed(keyCode, scanCode, modifiers);
    }

    @Override
    public boolean charTyped(char chr, int modifiers) {
        if (super.charTyped(chr, modifiers)) {
            return true;
        }
        if (this.selectionManager != null && chr >= 32 && chr != 127) {
            this.selectionManager.insert(chr);
            return true;
        }
        return false;
    }

    @Override
    public void renderBackground(DrawContext context, int mouseX, int mouseY, float delta) {
        this.renderInGameBackground(context);
        int bookX = bookLeft();
        int bookY = bookTop();
        context.drawTexture(BookScreen.BOOK_TEXTURE, bookX, bookY, 0, 0, BOOK_WIDTH, BOOK_HEIGHT);
    }

    @Override
    public void render(DrawContext context, int mouseX, int mouseY, float delta) {
        super.render(context, mouseX, mouseY, delta);

        int pageLeft = bookLeft() + PAGE_OFFSET_X;
        int y = bookTop() + 16;

        // Book header: "Ban : <author>"
        Text header = Text.translatable("takeyourstreamchat.ban_book.title", authorMeta.bestDisplayName())
            .formatted(Formatting.BOLD);
        List<OrderedText> titleLines = this.textRenderer.wrapLines(header, PAGE_WIDTH);
        int titleLineLimit = Math.min(2, titleLines.size());
        for (int i = 0; i < titleLineLimit; i++) {
            context.drawText(this.textRenderer, titleLines.get(i), pageLeft, y, INK_PRIMARY, false);
            y += this.textRenderer.fontHeight;
        }

        // Subtle login + message snippet preview
        String bodyPreview = extractSnippet();
        if (!bodyPreview.isEmpty()) {
            y += 2;
            context.fill(pageLeft, y, pageLeft + PAGE_WIDTH, y + 1, DIVIDER_COLOR);
            y += 3;
            List<OrderedText> previewLines = this.textRenderer.wrapLines(Text.literal(bodyPreview), PAGE_WIDTH);
            int previewLimit = Math.min(2, previewLines.size());
            for (int i = 0; i < previewLimit; i++) {
                context.drawText(this.textRenderer, previewLines.get(i), pageLeft, y, INK_MUTED, false);
                y += this.textRenderer.fontHeight;
            }
        }

        y += 3;
        context.fill(pageLeft, y, pageLeft + PAGE_WIDTH, y + 1, DIVIDER_COLOR);
        y += 5;

        int editorBottom = bookTop() + BOOK_HEIGHT - 34;
        renderReasonEditor(context, pageLeft, y, PAGE_WIDTH, editorBottom);

        // Footer counter & shortcut hint inside the page
        String countText = this.reason.length() + "/" + MAX_REASON_LENGTH;
        int countWidth = this.textRenderer.getWidth(countText);
        int footerY = bookTop() + BOOK_HEIGHT - 28;
        context.drawText(this.textRenderer, "Ctrl+Enter", pageLeft, footerY, INK_PLACEHOLDER, false);
        context.drawText(this.textRenderer, countText, pageLeft + PAGE_WIDTH - countWidth, footerY, INK_MUTED, false);
    }

    private void renderReasonEditor(DrawContext context, int left, int top, int maxWidth, int bottom) {
        int lineHeight = this.textRenderer.fontHeight;
        int maxVisibleLines = Math.max(1, (bottom - top) / lineHeight);

        if (this.reason.isEmpty()) {
            List<OrderedText> placeholderLines = this.textRenderer.wrapLines(
                Text.translatable("takeyourstreamchat.ban_book.placeholder"),
                maxWidth
            );
            for (int i = 0; i < Math.min(maxVisibleLines, placeholderLines.size()); i++) {
                context.drawText(this.textRenderer, placeholderLines.get(i), left, top + i * lineHeight, INK_PLACEHOLDER, false);
            }
            if ((tickCounter / 6) % 2 == 0) {
                context.drawText(this.textRenderer, "_", left, top, INK_PRIMARY, false);
            }
            return;
        }

        List<LineSlice> lines = wrapWithIndices(this.reason, maxWidth);
        int cursorPos = this.selectionManager != null ? this.selectionManager.getSelectionStart() : this.reason.length();
        int selStart = this.selectionManager != null
            ? Math.min(this.selectionManager.getSelectionStart(), this.selectionManager.getSelectionEnd())
            : cursorPos;
        int selEnd = this.selectionManager != null
            ? Math.max(this.selectionManager.getSelectionStart(), this.selectionManager.getSelectionEnd())
            : cursorPos;

        int cursorLine = findLineIndex(lines, cursorPos);
        int startLine = 0;
        if (lines.size() > maxVisibleLines) {
            startLine = Math.max(0, Math.min(lines.size() - maxVisibleLines, cursorLine - maxVisibleLines + 1));
        }

        boolean showCursor = (tickCounter / 6) % 2 == 0;
        for (int idx = startLine; idx < Math.min(lines.size(), startLine + maxVisibleLines); idx++) {
            LineSlice slice = lines.get(idx);
            int drawY = top + (idx - startLine) * lineHeight;

            if (selEnd > selStart && selEnd > slice.start && selStart < slice.end) {
                int hlStart = Math.max(selStart, slice.start) - slice.start;
                int hlEnd = Math.min(selEnd, slice.end) - slice.start;
                int x1 = left + this.textRenderer.getWidth(slice.text.substring(0, hlStart));
                int x2 = left + this.textRenderer.getWidth(slice.text.substring(0, hlEnd));
                context.fill(x1, drawY - 1, Math.max(x1 + 1, x2), drawY + lineHeight, SELECTION_COLOR);
            }

            context.drawText(this.textRenderer, slice.text, left, drawY, INK_PRIMARY, false);

            if (showCursor && idx == cursorLine) {
                int localOffset = Math.max(0, Math.min(slice.text.length(), cursorPos - slice.start));
                int cursorX = left + this.textRenderer.getWidth(slice.text.substring(0, localOffset));
                if (cursorPos >= this.reason.length() && idx == lines.size() - 1) {
                    context.drawText(this.textRenderer, "_", cursorX, drawY, INK_PRIMARY, false);
                } else {
                    context.fill(cursorX, drawY - 1, cursorX + 1, drawY + lineHeight, INK_PRIMARY);
                }
            }
        }
    }

    private record LineSlice(String text, int start, int end) {}

    private List<LineSlice> wrapWithIndices(String input, int maxWidth) {
        List<LineSlice> result = new ArrayList<>();
        int len = input.length();
        int pos = 0;
        while (pos <= len) {
            int nl = input.indexOf('\n', pos);
            int segEnd = nl == -1 ? len : nl;
            if (pos == segEnd) {
                result.add(new LineSlice("", pos, pos));
            } else {
                int cur = pos;
                while (cur < segEnd) {
                    String remaining = input.substring(cur, segEnd);
                    String chunk = this.textRenderer.trimToWidth(remaining, maxWidth);
                    if (chunk.isEmpty()) {
                        chunk = remaining.substring(0, 1);
                    }
                    int next = cur + chunk.length();
                    if (next < segEnd) {
                        int lastSpace = chunk.lastIndexOf(' ');
                        if (lastSpace > 0) {
                            chunk = chunk.substring(0, lastSpace);
                            next = cur + lastSpace + 1;
                        }
                    }
                    result.add(new LineSlice(chunk, cur, cur + chunk.length()));
                    cur = next;
                }
            }
            if (nl == -1) {
                break;
            }
            pos = nl + 1;
        }
        if (result.isEmpty()) {
            result.add(new LineSlice("", 0, 0));
        }
        return result;
    }

    private static int findLineIndex(List<LineSlice> lines, int pos) {
        for (int i = 0; i < lines.size(); i++) {
            LineSlice s = lines.get(i);
            if (pos >= s.start && pos <= s.end) {
                return i;
            }
        }
        return Math.max(0, lines.size() - 1);
    }

    private String extractSnippet() {
        if (targetMessage == null) {
            return "";
        }
        String body = targetMessage.getParsed().bodyPlain();
        if (body == null || body.isBlank()) {
            return "";
        }
        String cleaned = body.replaceAll("§.", "").trim();
        return cleaned.length() > 70 ? cleaned.substring(0, 67) + "..." : cleaned;
    }

    private int bookLeft() {
        return (this.width - BOOK_WIDTH) / 2;
    }

    private int bookTop() {
        return Math.max(2, (this.height - (BOOK_HEIGHT + 28)) / 2);
    }
}
