package com.danxcheng.aiitems.client;

import com.danxcheng.aiitems.network.Payloads;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayNetworking;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/** 客户端 AI 私聊状态：独立会话历史/未读/草稿/卡片。 */
public final class AIChatState {
    private AIChatState() {}

    public static final class Msg {
        public String role; // user / assistant / system / card
        public String text = "";
        public String messageId = "";
        public String status = "ok";
        public boolean pending = false;
        public long ts = System.currentTimeMillis();
        // card fields
        public String cardId, title, body, acceptLabel, deferLabel, cancelLabel, nonce, resolved;
    }

    private static final List<Msg> MESSAGES = new ArrayList<>();
    private static final Map<String, Msg> PENDING = new HashMap<>();
    public static String draft = "";
    public static int unread = 0;
    public static boolean screenOpen = false;

    static {
        Msg welcome = new Msg();
        welcome.role = "system";
        welcome.text = "AI 私聊（仅你可见）已连接。按 T 打开原版公屏，Shift+T 打开本窗口。";
        MESSAGES.add(welcome);
    }

    public static synchronized List<Msg> messages() { return new ArrayList<>(MESSAGES); }

    public static synchronized void send(String text) {
        String t = text == null ? "" : text.trim();
        if (t.isEmpty()) return;
        String id = UUID.randomUUID().toString();
        Msg user = new Msg();
        user.role = "user"; user.text = t; user.messageId = id;
        MESSAGES.add(user);
        Msg assistant = new Msg();
        assistant.role = "assistant"; assistant.text = ""; assistant.messageId = id; assistant.pending = true;
        MESSAGES.add(assistant);
        PENDING.put(id, assistant);
        ClientPlayNetworking.send(new Payloads.AIChatRequestC2S(id, t));
    }

    public static synchronized void onResponse(Payloads.AIChatResponseS2C p) {
        if (p.messageId().startsWith("card:")) {
            Msg m = new Msg();
            m.role = "system"; m.text = p.chunk(); m.messageId = p.messageId(); m.status = p.status();
            MESSAGES.add(m);
            if (!screenOpen) unread++;
            return;
        }
        Msg m = PENDING.get(p.messageId());
        if (m == null) {
            m = new Msg();
            m.role = "assistant"; m.messageId = p.messageId(); m.pending = true;
            MESSAGES.add(m);
            PENDING.put(p.messageId(), m);
        }
        if (p.seq() == 0 && !m.pending) m.text = "";
        m.text += p.chunk();
        m.status = p.status();
        if (p.isFinal()) {
            m.pending = false;
            PENDING.remove(p.messageId());
            if (!screenOpen) unread++;
        }
    }

    public static synchronized void onCard(Payloads.DeliveryCardS2C p) {
        Msg m = new Msg();
        m.role = "card";
        m.cardId = p.cardId(); m.title = p.title(); m.body = p.body();
        m.acceptLabel = p.acceptLabel(); m.deferLabel = p.deferLabel(); m.cancelLabel = p.cancelLabel();
        m.nonce = p.nonce();
        MESSAGES.add(m);
        if (!screenOpen) unread++;
    }

    public static synchronized void cardAction(Msg m, String action) {
        if (m == null || m.resolved != null) return;
        m.resolved = action;
        ClientPlayNetworking.send(new Payloads.CardActionC2S(m.cardId, action, m.nonce));
    }
}
