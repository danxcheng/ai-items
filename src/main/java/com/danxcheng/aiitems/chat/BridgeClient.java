package com.danxcheng.aiitems.chat;

import com.danxcheng.aiitems.content.JsonUtil;
import com.google.gson.JsonObject;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;

/** Mod -> mc-bridge gateway（/ai/chat）；Provider 与 API Key 只在桥后端。 */
public final class BridgeClient {
    private static final HttpClient HTTP = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(5)).build();

    private BridgeClient() {}

    public static CompletableFuture<JsonObject> chat(String bridgeUrl, String player, String text, String sessionId) {
        CompletableFuture<JsonObject> out = new CompletableFuture<>();
        try {
            JsonObject body = new JsonObject();
            body.addProperty("player", player);
            body.addProperty("text", text);
            body.addProperty("session", sessionId);
            HttpRequest req = HttpRequest.newBuilder(URI.create(bridgeUrl.replaceAll("/+$", "") + "/ai/chat"))
                    .timeout(Duration.ofSeconds(160))
                    .header("Content-Type", "application/json; charset=utf-8")
                    .POST(HttpRequest.BodyPublishers.ofString(JsonUtil.COMPACT.toJson(body), StandardCharsets.UTF_8))
                    .build();
            HTTP.sendAsync(req, HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8))
                    .orTimeout(165, TimeUnit.SECONDS)
                    .whenComplete((resp, err) -> {
                        if (err != null) {
                            JsonObject e = new JsonObject();
                            e.addProperty("ok", false);
                            e.addProperty("error", "bridge unreachable: " + rootMessage(err));
                            out.complete(e);
                            return;
                        }
                        try {
                            JsonObject obj = JsonUtil.parseObj(resp.body());
                            out.complete(obj);
                        } catch (Throwable t) {
                            JsonObject e = new JsonObject();
                            e.addProperty("ok", false);
                            e.addProperty("error", "bridge HTTP " + resp.statusCode() + ": " + resp.body().substring(0, Math.min(200, resp.body().length())));
                            out.complete(e);
                        }
                    });
        } catch (Throwable t) {
            JsonObject e = new JsonObject();
            e.addProperty("ok", false);
            e.addProperty("error", t.toString());
            out.complete(e);
        }
        return out;
    }

    private static String rootMessage(Throwable t) {
        Throwable c = t;
        while (c.getCause() != null && c.getCause() != c) c = c.getCause();
        return c.getClass().getSimpleName() + ": " + String.valueOf(c.getMessage());
    }
}
