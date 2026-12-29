package com.danxcheng.aiitems.client;

import com.mojang.blaze3d.platform.InputConstants;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.input.KeyEvent;
import net.minecraft.client.input.MouseButtonEvent;
import net.minecraft.network.chat.Component;

import java.util.ArrayList;
import java.util.List;

/** Shift+T 右侧 AI 私聊窗口（独立 Screen，不暂停单机世界，EditBox 走原版焦点/IME）。 */
public class AIChatScreen extends Screen {
    private EditBox input;
    private int panelX, panelY, panelW, panelH;
    private int inputH = 18;
    private int scrollLines = 0;
    private int maxScroll = 0;
    private final List<int[]> buttonRects = new ArrayList<>();
    private final List<AIChatState.Msg> buttonMsgs = new ArrayList<>();
    private final List<String> buttonActions = new ArrayList<>();

    public AIChatScreen() {
        super(Component.literal("AI 私聊"));
    }

    @Override
    public boolean isPauseScreen() { return false; }

    @Override
    protected void init() {
        // 复用原版 ChatScreen 样式，仅把面板放到右侧：无边框输入框 + 原版聊天背景色 + 原版字体阴影
        panelW = Math.max(280, Math.min(460, (int) (this.width * 0.32)));
        panelX = this.width - panelW - 2;
        panelY = 2;
        panelH = this.height - 4;
        inputH = 12;
        int inputY = this.height - 14;
        input = new EditBox(this.font, panelX + 4, inputY, panelW - 8, inputH, Component.literal(""));
        input.setMaxLength(500);
        input.setBordered(false);
        input.setTextColor(0xFFFFFFFF);
        input.setValue(AIChatState.draft == null ? "" : AIChatState.draft);
        addRenderableWidget(input);
        setInitialFocus(input);
        input.setFocused(true);
        AIChatState.screenOpen = true;
        AIChatState.unread = 0;
        AIChatState.draft = "";
    }

    public void probeSend(String text) {
        if (input != null) { input.setValue(text); sendCurrent(); }
    }

    public void probeSetInput(String text) {
        if (input != null) { input.setValue(text); input.setFocused(true); setFocused(input); }
    }

    private void sendCurrent() {
        if (input == null) return;
        String text = input.getValue().trim();
        if (text.isEmpty()) return;
        input.setValue("");
        scrollLines = 0;
        AIChatState.send(text);
    }

    @Override
    public void removed() {
        AIChatState.screenOpen = false;
        if (input != null) AIChatState.draft = input.getValue();
        super.removed();
    }

    @Override
    public boolean keyPressed(KeyEvent event) {
        if (event.key() == InputConstants.KEY_RETURN || event.key() == InputConstants.KEY_NUMPADENTER) { // Enter (SDL keycode)
            sendCurrent();
            return true;
        }
        return super.keyPressed(event);
    }

    @Override
    public boolean mouseScrolled(double mouseX, double mouseY, double scrollX, double scrollY) {
        if (mouseX >= panelX && mouseX <= panelX + panelW && mouseY >= panelY && mouseY <= panelY + panelH) {
            scrollLines = Math.max(0, Math.min(maxScroll, scrollLines + (scrollY > 0 ? 3 : -3)));
            return true;
        }
        return super.mouseScrolled(mouseX, mouseY, scrollX, scrollY);
    }

    @Override
    public boolean mouseClicked(MouseButtonEvent event, boolean doubleClick) {
        double mx = event.x(), my = event.y();
        for (int i = 0; i < buttonRects.size(); i++) {
            int[] r = buttonRects.get(i);
            if (mx >= r[0] && mx <= r[2] && my >= r[1] && my <= r[3]) {
                AIChatState.cardAction(buttonMsgs.get(i), buttonActions.get(i));
                return true;
            }
        }
        return super.mouseClicked(event, doubleClick);
    }

    @Override
    public void extractRenderState(GuiGraphicsExtractor g, int mouseX, int mouseY, float partialTick) {
        int bg = minecraft == null ? 0x80000000 : minecraft.options.getBackgroundColor(0x80000000);
        int msgTop = panelY + 2;
        int msgBottom = this.height - 16;
        int lineH = 10;
        int maxW = panelW - 8;

        // 原版风格：消息行从底部往上排，每行半透明黑底 + 带阴影文字
        List<String> lines = new ArrayList<>();
        List<Integer> colors = new ArrayList<>();
        List<Boolean> isCardHead = new ArrayList<>();
        buttonRects.clear();
        buttonMsgs.clear();
        buttonActions.clear();
        int visibleLines = Math.max(1, (msgBottom - msgTop) / lineH);
        List<AIChatState.Msg> msgs = AIChatState.messages();
        for (AIChatState.Msg m : msgs) {
            if ("card".equals(m.role)) {
                lines.add("[" + (m.title == null ? "卡片" : m.title) + "]");
                colors.add(0xFFFFAA00); isCardHead.add(true);
                for (String part : wrap(m.body == null ? "" : m.body, maxW)) {
                    lines.add("  " + part); colors.add(0xFFFFFFFF); isCardHead.add(false);
                }
                if (m.resolved == null) {
                    lines.add("  [" + nz(m.acceptLabel, "立即领取") + "] [" + nz(m.deferLabel, "稍后") + "] [" + nz(m.cancelLabel, "取消") + "]");
                    colors.add(0xFF55FFFF); isCardHead.add(true);
                } else {
                    lines.add("  已选择: " + m.resolved);
                    colors.add(0xFF55FF55); isCardHead.add(false);
                }
                continue;
            }
            String prefix = "user".equals(m.role) ? "你: " : ("assistant".equals(m.role) ? "AI: " : "");
            int color = switch (m.role) {
                case "user" -> 0xFFFFFFFF;
                case "assistant" -> "error".equals(m.status) ? 0xFFFF5555 : 0xFFFFFFFF;
                default -> 0xFFFFAA00;
            };
            String body = m.text == null ? "" : m.text;
            if (body.isEmpty() && m.pending) body = "思考中…";
            for (String w : wrap(prefix + body, maxW)) {
                lines.add(w); colors.add(color); isCardHead.add(false);
            }
        }
        maxScroll = Math.max(0, lines.size() - visibleLines);
        if (scrollLines > maxScroll) scrollLines = maxScroll;
        int startLine = Math.max(0, lines.size() - visibleLines - scrollLines);
        int endLine = Math.min(lines.size(), startLine + visibleLines);
        int shown = endLine - startLine;
        int y = msgBottom - shown * lineH;
        g.enableScissor(panelX, msgTop, panelX + panelW, msgBottom);
        for (int i = startLine; i < endLine; i++, y += lineH) {
            String line = lines.get(i);
            g.fill(panelX, y - 1, panelX + panelW, y + lineH - 1, bg);
            if (isCardHead.get(i) && line.trim().startsWith("[")) {
                recordCardButtons(msgs, panelX + 4, y);
            }
            g.text(font, line, panelX + 4, y, colors.get(i), true);
        }
        g.disableScissor();
        // 原版输入栏背景条（右侧面板宽度）
        g.fill(panelX, this.height - 14, panelX + panelW, this.height - 2, bg);
        super.extractRenderState(g, mouseX, mouseY, partialTick);
    }

    private void recordCardButtons(List<AIChatState.Msg> msgs, int x, int y) {
        // find the last unresolved card at visible bottom-most; approximate: associate with last unresolved card msg
        AIChatState.Msg target = null;
        for (int i = msgs.size() - 1; i >= 0; i--) {
            if ("card".equals(msgs.get(i).role) && msgs.get(i).resolved == null) { target = msgs.get(i); break; }
        }
        if (target == null) return;
        String[] labels = {
                "[" + nz(target.acceptLabel, "立即领取") + "]",
                "[" + nz(target.deferLabel, "稍后") + "]",
                "[" + nz(target.cancelLabel, "取消") + "]"
        };
        String[] acts = {"accept", "defer", "cancel"};
        int cx = x;
        for (int i = 0; i < 3; i++) {
            int w = font.width(labels[i]);
            buttonRects.add(new int[]{cx, y - 1, cx + w, y + 10});
            buttonMsgs.add(target);
            buttonActions.add(acts[i]);
            cx += w + font.width(" ");
        }
    }

    private String nz(String s, String def) { return s == null || s.isBlank() ? def : s; }

    private List<String> wrap(String text, int maxWidth) {
        List<String> out = new ArrayList<>();
        for (String para : text.split("\n", -1)) {
            if (para.isEmpty()) { out.add(""); continue; }
            StringBuilder cur = new StringBuilder();
            int curW = 0;
            int i = 0;
            while (i < para.length()) {
                int cp = para.codePointAt(i);
                String ch = new String(Character.toChars(cp));
                int w = font.width(ch);
                if (curW + w > maxWidth && cur.length() > 0) {
                    out.add(cur.toString());
                    cur.setLength(0); curW = 0;
                }
                cur.append(ch);
                curW += w;
                i += Character.charCount(cp);
            }
            if (cur.length() > 0 || out.isEmpty()) out.add(cur.toString());
        }
        return out;
    }
}
