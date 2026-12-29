package com.danxcheng.aiitems.http;

import com.danxcheng.aiitems.AiItems;
import com.danxcheng.aiitems.content.JsonUtil;
import com.google.gson.JsonObject;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.UUID;

public final class AiItemsConfig {
    public record Loaded(boolean httpEnabled, int httpPort, String httpToken, String bridgeUrl) {}

    private AiItemsConfig() {}

    public static Path configDir() {
        return net.fabricmc.loader.api.FabricLoader.getInstance().getConfigDir().resolve("ai_items");
    }

    public static Path configFile() {
        return configDir().resolve("config.json");
    }

    public static Loaded loadOrCreate() {
        boolean enabled = true;
        int port = 8790;
        String token = "";
        String bridgeUrl = "http://127.0.0.1:8765";
        Path file = configFile();
        boolean changed = false;
        try {
            if (Files.exists(file)) {
                JsonObject obj = JsonUtil.readObj(file);
                enabled = JsonUtil.bool(obj, "http_enabled", enabled);
                port = JsonUtil.i(obj, "http_port", port);
                token = JsonUtil.str(obj, "http_token", "").trim();
                bridgeUrl = JsonUtil.str(obj, "bridge_url", bridgeUrl).trim();
                if (!obj.has("bridge_url")) changed = true;
            }
        } catch (Throwable t) {
            AiItems.LOGGER.warn("[ai_items] config.json unreadable, regenerating: {}", t.toString());
            changed = true;
        }
        if (token.isBlank()) { token = UUID.randomUUID().toString().replace("-", ""); changed = true; }
        if (port < 1 || port > 65535) { port = 8790; changed = true; }
        if (bridgeUrl.isBlank()) { bridgeUrl = "http://127.0.0.1:8765"; changed = true; }
        if (changed) {
            try {
                Files.createDirectories(file.getParent());
                JsonObject out = new JsonObject();
                out.addProperty("http_enabled", enabled);
                out.addProperty("http_port", port);
                out.addProperty("http_token", token);
                out.addProperty("bridge_url", bridgeUrl);
                JsonUtil.writeObj(file, out);
            } catch (Throwable t) {
                AiItems.LOGGER.warn("[ai_items] could not write config.json: {}", t.toString());
            }
        }
        return new Loaded(enabled, port, token, bridgeUrl);
    }
}
