package com.danxcheng.aiitems.content;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;

import java.util.HashMap;
import java.util.Map;

/** 解析 EffectDefinition 参数：$name 引用 parameters，数学表达式用 Expr。 */
public final class Params {
    private Params() {}

    public static Map<String, Double> vars(double time, double rawT, double easedT, double dur, long seed) {
        Map<String, Double> v = new HashMap<>();
        v.put("time", time);
        v.put("t", easedT);
        v.put("rawt", rawT);
        v.put("dur", dur);
        v.put("seed", (double) (seed & 0xFFFFFF));
        return v;
    }

    public static JsonElement deref(JsonElement e, JsonObject root, Map<String, JsonElement> override) {
        int guard = 0;
        while (e != null && e.isJsonPrimitive() && e.getAsJsonPrimitive().isString() && guard++ < 8) {
            String s = e.getAsString().trim();
            if (!s.startsWith("$") || s.length() < 2) break;
            String name = s.substring(1);
            JsonElement n = null;
            if (override != null) n = override.get(name);
            if (n == null && root != null) n = root.get(name);
            if (n == null) break;
            e = n;
        }
        return e;
    }

    public static double num(JsonObject params, String key, JsonObject root, Map<String, JsonElement> override,
                             Map<String, Double> vars, long seed, double def) {
        if (params == null || !params.has(key)) return def;
        JsonElement e = deref(params.get(key), root, override);
        if (e == null || e.isJsonNull()) return def;
        try {
            if (e.isJsonPrimitive()) {
                var p = e.getAsJsonPrimitive();
                if (p.isNumber()) return p.getAsDouble();
                if (p.isString()) {
                    String s = p.getAsString().trim();
                    if (s.isEmpty()) return def;
                    try { return Double.parseDouble(s); } catch (NumberFormatException ignored) {}
                    return Expr.eval(s, vars, seed);
                }
            }
        } catch (Exception ignored) {}
        return def;
    }

    public static String str(JsonObject params, String key, JsonObject root, Map<String, JsonElement> override, String def) {
        if (params == null || !params.has(key)) return def;
        JsonElement e = deref(params.get(key), root, override);
        if (e == null || e.isJsonNull() || !e.isJsonPrimitive()) return def;
        return e.getAsString();
    }

    public static double[] vec3(JsonObject params, String key, JsonObject root, Map<String, JsonElement> override,
                                Map<String, Double> vars, long seed, double[] def) {
        if (params == null || !params.has(key)) return def;
        JsonElement e = deref(params.get(key), root, override);
        if (e == null || !e.isJsonArray()) return def;
        JsonArray a = e.getAsJsonArray();
        if (a.size() < 3) return def;
        double[] out = new double[3];
        for (int i = 0; i < 3; i++) {
            JsonElement x = a.get(i);
            try {
                if (x.isJsonPrimitive() && x.getAsJsonPrimitive().isNumber()) out[i] = x.getAsDouble();
                else if (x.isJsonPrimitive()) out[i] = Expr.eval(x.getAsString(), vars, seed);
                else out[i] = def[i];
            } catch (Exception ex) { out[i] = def[i]; }
        }
        return out;
    }

    public static int color(String hex, int def) {
        if (hex == null) return def;
        String s = hex.trim();
        if (s.startsWith("#")) s = s.substring(1);
        try {
            if (s.length() == 6) return 0xFF000000 | Integer.parseInt(s, 16);
            if (s.length() == 8) {
                long v = Long.parseLong(s, 16);
                return (int) (((v & 0xFF) << 24) | ((v >> 8) & 0xFFFFFF));
            }
        } catch (Exception ignored) {}
        return def;
    }

    public static int color(JsonObject params, String key, JsonObject root, Map<String, JsonElement> override, int def) {
        String s = str(params, key, root, override, null);
        return color(s, def);
    }

    public static int alphaColor(int argb, double alphaMul) {
        int a = (int) Math.round(((argb >>> 24) & 0xFF) * Math.max(0, Math.min(1, alphaMul)));
        return (Math.max(0, Math.min(255, a)) << 24) | (argb & 0xFFFFFF);
    }

    public static Composite composite(JsonObject eventParams, JsonObject root, Map<String, JsonElement> override) {
        return new Composite(eventParams, root, override);
    }

    public static final class Composite {
        public final JsonObject params, root;
        public final Map<String, JsonElement> override;
        public Composite(JsonObject params, JsonObject root, Map<String, JsonElement> override) {
            this.params = params; this.root = root; this.override = override;
        }
        public double num(String key, Map<String, Double> vars, long seed, double def) {
            return Params.num(params, key, root, override, vars, seed, def);
        }
        public String str(String key, String def) {
            return Params.str(params, key, root, override, def);
        }
        public double[] vec3(String key, Map<String, Double> vars, long seed, double[] def) {
            return Params.vec3(params, key, root, override, vars, seed, def);
        }
        public int color(String key, Map<String, Double> vars, int def) {
            String s = str(key, null);
            if (s == null) return def;
            return Params.color(s, def);
        }
        public int color(String key, Map<String, Double> vars, long seed, int def) {
            return color(key, vars, def);
        }
        public boolean has(String key) { return params != null && params.has(key); }
    }
}
