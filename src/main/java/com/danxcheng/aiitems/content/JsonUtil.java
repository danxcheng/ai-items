package com.danxcheng.aiitems.content;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.Base64;
import java.util.List;
import java.util.Map;

public final class JsonUtil {
    public static final Gson GSON = new GsonBuilder().setPrettyPrinting().disableHtmlEscaping().create();
    public static final Gson COMPACT = new GsonBuilder().disableHtmlEscaping().create();

    private JsonUtil() {}

    public static JsonObject parseObj(String s) {
        JsonElement e = JsonParser.parseString(s);
        if (!e.isJsonObject()) throw new IllegalArgumentException("expected JSON object");
        return e.getAsJsonObject();
    }

    public static JsonElement parse(String s) {
        return JsonParser.parseString(s);
    }

    public static JsonObject readObj(Path p) throws IOException {
        return parseObj(Files.readString(p, StandardCharsets.UTF_8));
    }

    public static void writeObj(Path p, JsonElement e) throws IOException {
        Files.createDirectories(p.getParent());
        Files.writeString(p, GSON.toJson(e) + "\n", StandardCharsets.UTF_8);
    }

    public static String sha256Hex(byte[] data) {
        try {
            MessageDigest md = MessageDigest.getInstance("SHA-256");
            byte[] d = md.digest(data);
            StringBuilder sb = new StringBuilder(d.length * 2);
            for (byte b : d) sb.append(String.format("%02x", b));
            return sb.toString();
        } catch (Exception e) {
            throw new RuntimeException(e);
        }
    }

    public static String sha256Hex(String s) {
        return sha256Hex(s.getBytes(StandardCharsets.UTF_8));
    }

    public static byte[] b64(String s) {
        return Base64.getDecoder().decode(s);
    }

    public static String b64(byte[] d) {
        return Base64.getEncoder().encodeToString(d);
    }

    public static String str(JsonObject o, String k, String def) {
        if (o == null) return def;
        JsonElement e = o.get(k);
        if (e == null || e.isJsonNull() || !e.isJsonPrimitive()) return def;
        try { return e.getAsString(); } catch (Exception ex) { return def; }
    }

    public static double num(JsonObject o, String k, double def) {
        if (o == null) return def;
        JsonElement e = o.get(k);
        if (e == null || e.isJsonNull() || !e.isJsonPrimitive()) return def;
        try { return e.getAsDouble(); } catch (Exception ex) { return def; }
    }

    public static int i(JsonObject o, String k, int def) {
        return (int) Math.round(num(o, k, def));
    }

    public static boolean bool(JsonObject o, String k, boolean def) {
        if (o == null) return def;
        JsonElement e = o.get(k);
        if (e == null || e.isJsonNull() || !e.isJsonPrimitive()) return def;
        try { return e.getAsBoolean(); } catch (Exception ex) { return def; }
    }

    public static JsonObject obj(JsonObject o, String k) {
        if (o == null) return null;
        JsonElement e = o.get(k);
        return e != null && e.isJsonObject() ? e.getAsJsonObject() : null;
    }

    public static JsonArray arr(JsonObject o, String k) {
        if (o == null) return null;
        JsonElement e = o.get(k);
        return e != null && e.isJsonArray() ? e.getAsJsonArray() : null;
    }

    public static List<String> strList(JsonObject o, String k) {
        List<String> out = new ArrayList<>();
        JsonArray a = arr(o, k);
        if (a != null) for (JsonElement e : a) if (e.isJsonPrimitive()) out.add(e.getAsString());
        return out;
    }

    public static boolean safePath(String p) {
        if (p == null || p.isBlank() || p.startsWith("/") || p.contains("\\") || p.contains("..")) return false;
        for (String part : p.split("/")) if (part.isEmpty() || part.equals(".") || part.equals("..")) return false;
        return true;
    }

    public static String assetIdToTexture(String assetPath) {
        // assets/<ns>/textures/<path>.png -> <ns>:textures/<path>.png
        if (assetPath == null || !assetPath.startsWith("assets/")) return null;
        String rest = assetPath.substring("assets/".length());
        int slash = rest.indexOf('/');
        if (slash <= 0) return null;
        return rest.substring(0, slash) + ":" + rest.substring(slash + 1);
    }

    public static void copyDir(Path from, Path to) throws IOException {
        Files.createDirectories(to);
        if (!Files.exists(from)) return;
        try (var stream = Files.walk(from)) {
            for (Path src : (Iterable<Path>) stream::iterator) {
                Path rel = from.relativize(src);
                Path dst = to.resolve(rel.toString());
                if (Files.isDirectory(src)) Files.createDirectories(dst);
                else {
                    Files.createDirectories(dst.getParent());
                    Files.copy(src, dst, java.nio.file.StandardCopyOption.REPLACE_EXISTING);
                }
            }
        }
    }

    public static void deleteRecursive(Path p) {
        if (p == null || !Files.exists(p)) return;
        try (var stream = Files.walk(p)) {
            stream.sorted(java.util.Comparator.reverseOrder()).forEach(x -> {
                try { Files.deleteIfExists(x); } catch (IOException ignored) {}
            });
        } catch (IOException ignored) {}
    }
}
