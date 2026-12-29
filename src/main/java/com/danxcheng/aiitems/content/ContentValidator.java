package com.danxcheng.aiitems.content;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;

/** 0.12 内容/特效 Schema 校验：字段白名单、范围、资源存在性、权限与预算。 */
public final class ContentValidator {
    public static final Pattern ID_PATTERN = Pattern.compile("^[a-z0-9_.-]+:[a-z0-9_./-]+$");

    private ContentValidator() {}

    public static JsonObject err(String code, String path, String message) {
        JsonObject o = new JsonObject();
        o.addProperty("code", code);
        o.addProperty("path", path);
        o.addProperty("message", message);
        return o;
    }

    public static JsonObject result(List<JsonObject> errors, List<JsonObject> warnings) {
        JsonObject o = new JsonObject();
        boolean ok = errors.isEmpty();
        o.addProperty("ok", ok);
        JsonArray ea = new JsonArray();
        for (JsonObject e : errors) ea.add(e);
        JsonArray wa = new JsonArray();
        for (JsonObject w : warnings) wa.add(w);
        o.add("errors", ea);
        o.add("warnings", wa);
        return o;
    }

    public static List<JsonObject> validateContent(JsonObject def, Map<String, byte[]> files) {
        List<JsonObject> errors = new ArrayList<>();
        if (def == null) { errors.add(err("BAD_JSON", "$", "definition must be object")); return errors; }
        if (!"ai_items:content/v1".equals(JsonUtil.str(def, "schema", "")))
            errors.add(err("BAD_SCHEMA", "$.schema", "required schema ai_items:content/v1"));
        String id = JsonUtil.str(def, "id", "");
        if (!ID_PATTERN.matcher(id).matches()) errors.add(err("BAD_ID", "$.id", "id must be namespace:path lowercase"));
        String kind = JsonUtil.str(def, "kind", "").toLowerCase(Locale.ROOT);
        if (!Set.of("item", "block", "entity").contains(kind)) {
            errors.add(err("BAD_KIND", "$.kind", "kind must be item|block|entity"));
            return errors;
        }
        JsonObject meta = JsonUtil.obj(def, "metadata");
        if (meta == null) meta = new JsonObject();
        String name = JsonUtil.str(meta, "name", "");
        if (name.isBlank() || name.length() > 64) errors.add(err("BAD_NAME", "$.metadata.name", "name 1..64 chars required"));
        if (JsonUtil.str(meta, "description", "").length() > 300) errors.add(err("BAD_DESCRIPTION", "$.metadata.description", "description max 300"));
        String rarity = JsonUtil.str(meta, "rarity", "common");
        if (!Set.of("common", "uncommon", "rare", "epic").contains(rarity)) errors.add(err("BAD_RARITY", "$.metadata.rarity", "common|uncommon|rare|epic"));
        if (def.toString().length() > 32768) errors.add(err("TOO_LARGE", "$", "definition exceeds 32KB"));

        for (String r : JsonUtil.strList(def, "resources")) checkResource(r, "$.resources", files, errors);
        JsonObject comp = objOrEmpty(def, "components");
        JsonObject vis = objOrEmpty(def, "visual");
        JsonObject beh = objOrEmpty(def, "behavior");

        switch (kind) {
            case "item" -> validateItem(comp, vis, beh, files, errors);
            case "block" -> validateBlock(comp, vis, beh, files, errors);
            case "entity" -> validateEntity(comp, vis, beh, files, errors);
            default -> {}
        }
        return errors;
    }

    private static JsonObject objOrEmpty(JsonObject o, String k) {
        JsonObject x = JsonUtil.obj(o, k);
        return x == null ? new JsonObject() : x;
    }

    private static void allowKeys(JsonObject o, String path, Set<String> allowed, List<JsonObject> errors) {
        for (String k : o.keySet()) if (!allowed.contains(k)) errors.add(err("UNKNOWN_FIELD", path + "." + k, "field not allowed"));
    }

    private static void checkRange(JsonObject o, String key, String path, double min, double max, List<JsonObject> errors) {
        if (!o.has(key)) return;
        JsonElement e = o.get(key);
        if (!e.isJsonPrimitive() || !e.getAsJsonPrimitive().isNumber()) {
            errors.add(err("BAD_TYPE", path + "." + key, "expected number"));
            return;
        }
        double v = e.getAsDouble();
        if (v < min || v > max) errors.add(err("OUT_OF_RANGE", path + "." + key, "must be in [" + min + "," + max + "], got " + v));
    }

    private static void checkResource(String path, String field, Map<String, byte[]> files, List<JsonObject> errors) {
        if (path == null || !JsonUtil.safePath(path) || !path.startsWith("assets/")) {
            errors.add(err("BAD_RESOURCE_PATH", field, "resource path must be safe and start with assets/: " + path));
            return;
        }
        if (files == null || !files.containsKey(path)) {
            errors.add(err("RESOURCE_NOT_FOUND", field, "missing resource: " + path));
            return;
        }
        byte[] data = files.get(path);
        if (path.endsWith(".png")) {
            if (data.length > 128 * 1024) errors.add(err("RESOURCE_TOO_LARGE", field, "png > 128KB: " + path));
            if (data.length < 8 || (data[0] & 0xFF) != 0x89 || data[1] != 'P' || data[2] != 'N' || data[3] != 'G')
                errors.add(err("BAD_PNG", field, "invalid PNG signature: " + path));
        } else if (path.endsWith(".json")) {
            try { JsonUtil.parse(new String(data, java.nio.charset.StandardCharsets.UTF_8)); }
            catch (Exception ex) { errors.add(err("BAD_JSON_RESOURCE", field, "invalid JSON: " + path)); }
        }
    }

    private static void checkAssetRef(String ref, String field, Map<String, byte[]> files, List<JsonObject> errors) {
        if (ref == null || ref.isBlank()) return;
        if (!JsonUtil.safePath(ref) || !ref.startsWith("assets/")) {
            errors.add(err("BAD_RESOURCE_PATH", field, "asset path must start with assets/: " + ref));
            return;
        }
        if (!files.containsKey(ref)) errors.add(err("RESOURCE_NOT_FOUND", field, "missing resource: " + ref));
    }

    private static void validateItem(JsonObject comp, JsonObject vis, JsonObject beh, Map<String, byte[]> files, List<JsonObject> errors) {
        allowKeys(comp, "$.components", Set.of("max_stack_size", "durability", "attack_damage", "attack_speed", "use_effect"), errors);
        checkRange(comp, "max_stack_size", "$.components", 1, 64, errors);
        checkRange(comp, "durability", "$.components", 0, 4096, errors);
        checkRange(comp, "attack_damage", "$.components", 0, 100, errors);
        checkRange(comp, "attack_speed", "$.components", 0.1, 10, errors);
        allowKeys(vis, "$.visual", Set.of("item_model", "texture", "glow"), errors);
        String model = JsonUtil.str(vis, "item_model", "");
        if (!ID_PATTERN.matcher(model).matches()) {
            errors.add(err("BAD_ITEM_MODEL", "$.visual.item_model", "item_model must be namespace:path"));
        } else {
            String[] parts = model.split(":", 2);
            String itemRef = "assets/" + parts[0] + "/items/" + parts[1] + ".json";
            checkAssetRef(itemRef, "$.visual.item_model", files, errors);
        }
        String tex = JsonUtil.str(vis, "texture", "");
        if (!tex.isBlank()) checkResource(tex, "$.visual.texture", files, errors);
        if (beh.has("on_use")) validateActions(beh.get("on_use"), "$.behavior.on_use", errors);
        if (beh.has("script")) errors.add(err("SCRIPT_NOT_ALLOWED", "$.behavior.script", "0.12 items use declarative on_use, not scripts"));
    }

    private static void validateBlock(JsonObject comp, JsonObject vis, JsonObject beh, Map<String, byte[]> files, List<JsonObject> errors) {
        allowKeys(comp, "$.components", Set.of("hardness", "explosion_resistance", "light_level", "sound", "collision", "on_use"), errors);
        checkRange(comp, "hardness", "$.components", 0, 50, errors);
        checkRange(comp, "explosion_resistance", "$.components", 0, 100, errors);
        checkRange(comp, "light_level", "$.components", 0, 15, errors);
        String sound = JsonUtil.str(comp, "sound", "stone");
        if (!Set.of("stone", "glass", "amethyst", "metal", "wood", "wool").contains(sound))
            errors.add(err("BAD_SOUND_TEMPLATE", "$.components.sound", "stone|glass|amethyst|metal|wood|wool"));
        String col = JsonUtil.str(comp, "collision", "full");
        if (!Set.of("full", "none").contains(col)) errors.add(err("BAD_COLLISION", "$.components.collision", "full|none"));
        allowKeys(vis, "$.visual", Set.of("texture", "glow"), errors);
        String tex = JsonUtil.str(vis, "texture", "");
        if (tex.isBlank()) errors.add(err("MISSING_TEXTURE", "$.visual.texture", "block requires texture asset path"));
        else checkResource(tex, "$.visual.texture", files, errors);
        if (beh.has("on_use")) validateActions(beh.get("on_use"), "$.behavior.on_use", errors);
        if (beh.has("script")) errors.add(err("SCRIPT_NOT_ALLOWED", "$.behavior.script", "0.12 blocks use declarative on_use"));
    }

    private static void validateEntity(JsonObject comp, JsonObject vis, JsonObject beh, Map<String, byte[]> files, List<JsonObject> errors) {
        allowKeys(comp, "$.components", Set.of("health", "speed", "width", "height"), errors);
        checkRange(comp, "health", "$.components", 1, 200, errors);
        checkRange(comp, "speed", "$.components", 0, 1, errors);
        checkRange(comp, "width", "$.components", 0.2, 4, errors);
        checkRange(comp, "height", "$.components", 0.2, 4, errors);
        allowKeys(vis, "$.visual", Set.of("texture", "parts", "billboard"), errors);
        String tex = JsonUtil.str(vis, "texture", "");
        if (tex.isBlank()) errors.add(err("MISSING_TEXTURE", "$.visual.texture", "entity requires texture asset path"));
        else checkResource(tex, "$.visual.texture", files, errors);
        JsonArray parts = JsonUtil.arr(vis, "parts");
        if (parts == null || parts.isEmpty()) errors.add(err("MISSING_PARTS", "$.visual.parts", "entity requires parts scene graph"));
        else if (parts.size() > 16) errors.add(err("TOO_MANY_PARTS", "$.visual.parts", "max 16 parts"));
        else {
            Set<String> names = new HashSet<>();
            for (int i = 0; i < parts.size(); i++) {
                String pp = "$.visual.parts[" + i + "]";
                if (!parts.get(i).isJsonObject()) { errors.add(err("BAD_PART", pp, "part must be object")); continue; }
                JsonObject p = parts.get(i).getAsJsonObject();
                allowKeys(p, pp, Set.of("name", "pivot", "rotation_speed", "cuboids"), errors);
                String pn = JsonUtil.str(p, "name", "");
                if (pn.isBlank() || !names.add(pn)) errors.add(err("BAD_PART_NAME", pp + ".name", "unique nonblank name required"));
                vec3(p.get("pivot"), pp + ".pivot", -24, 24, errors);
                JsonArray rs = JsonUtil.arr(p, "rotation_speed");
                if (rs != null) {
                    if (rs.size() != 3) errors.add(err("BAD_VEC3", pp + ".rotation_speed", "3 numbers required"));
                    else for (JsonElement x : rs) if (!x.isJsonPrimitive() || Math.abs(x.getAsDouble()) > 30) errors.add(err("OUT_OF_RANGE", pp + ".rotation_speed", "abs <= 30"));
                }
                JsonArray cuboids = JsonUtil.arr(p, "cuboids");
                if (cuboids == null || cuboids.isEmpty()) { errors.add(err("MISSING_CUBOIDS", pp + ".cuboids", "at least one cuboid")); continue; }
                if (cuboids.size() > 16) { errors.add(err("TOO_MANY_CUBOIDS", pp + ".cuboids", "max 16 cuboids per part")); continue; }
                for (int j = 0; j < cuboids.size(); j++) {
                    String cp = pp + ".cuboids[" + j + "]";
                    if (!cuboids.get(j).isJsonObject()) { errors.add(err("BAD_CUBOID", cp, "cuboid must be object")); continue; }
                    JsonObject c = cuboids.get(j).getAsJsonObject();
                    allowKeys(c, cp, Set.of("from", "to", "uv", "color"), errors);
                    double[] from = vec3(c.get("from"), cp + ".from", -24, 24, errors);
                    double[] to = vec3(c.get("to"), cp + ".to", -24, 24, errors);
                    if (from != null && to != null) for (int k = 0; k < 3; k++) if (from[k] > to[k]) errors.add(err("BAD_CUBOID_BOUNDS", cp, "from must be <= to"));
                }
            }
        }
        if (beh.has("script")) errors.add(err("SCRIPT_NOT_ALLOWED", "$.behavior.script", "entity behavior script not enabled in 0.12 probe"));
    }

    private static double[] vec3(JsonElement e, String path, double min, double max, List<JsonObject> errors) {
        if (e == null || !e.isJsonArray() || e.getAsJsonArray().size() != 3) {
            errors.add(err("BAD_VEC3", path, "expected [x,y,z]"));
            return null;
        }
        double[] out = new double[3];
        for (int i = 0; i < 3; i++) {
            JsonElement x = e.getAsJsonArray().get(i);
            if (!x.isJsonPrimitive() || !x.getAsJsonPrimitive().isNumber()) { errors.add(err("BAD_VEC3", path, "numbers required")); return null; }
            double v = x.getAsDouble();
            if (v < min || v > max) errors.add(err("OUT_OF_RANGE", path, "must be in [" + min + "," + max + "]"));
            out[i] = v;
        }
        return out;
    }

    private static void validateActions(JsonElement e, String path, List<JsonObject> errors) {
        if (!e.isJsonArray()) { errors.add(err("BAD_ACTIONS", path, "expected array")); return; }
        JsonArray a = e.getAsJsonArray();
        if (a.size() > 4) { errors.add(err("TOO_MANY_ACTIONS", path, "max 4 actions")); return; }
        for (int i = 0; i < a.size(); i++) {
            String ap = path + "[" + i + "]";
            if (!a.get(i).isJsonObject()) { errors.add(err("BAD_ACTION", ap, "object required")); continue; }
            JsonObject o = a.get(i).getAsJsonObject();
            String type = JsonUtil.str(o, "type", "");
            if (!Set.of("heal", "effect", "sound", "particle", "message").contains(type)) {
                errors.add(err("UNKNOWN_ACTION", ap + ".type", "heal|effect|sound|particle|message"));
                continue;
            }
            switch (type) {
                case "heal" -> checkRange(o, "amount", ap, 0, 20, errors);
                case "effect" -> { checkRange(o, "duration_ticks", ap, 1, 1200, errors); checkRange(o, "amplifier", ap, 0, 4, errors); }
                case "sound" -> checkRange(o, "volume", ap, 0, 2, errors);
                case "particle" -> { checkRange(o, "count", ap, 1, 100, errors); checkRange(o, "radius", ap, 0, 16, errors); }
                case "message" -> { String t = JsonUtil.str(o, "text", ""); if (t.isBlank() || t.length() > 120) errors.add(err("BAD_MESSAGE", ap + ".text", "1..120 chars")); }
                default -> {}
            }
        }
    }

    private static final Set<String> SOUNDS = Set.of(
            "minecraft:block.beacon.activate", "minecraft:block.end_portal.spawn", "minecraft:entity.lightning_bolt.thunder",
            "minecraft:block.amethyst_block.chime", "minecraft:block.amethyst_block.resonate", "minecraft:block.conduit.activate", "minecraft:entity.wither.spawn",
            "minecraft:item.trident.thunder", "minecraft:entity.enderman.teleport", "minecraft:block.respawn_anchor.charge",
            "minecraft:block.beacon.ambient", "minecraft:block.end_portal_frame.fill", "minecraft:entity.experience_orb.pickup");
    private static final Set<String> PARTICLES = Set.of(
            "end_rod", "flame", "soul_fire_flame", "electric_spark", "enchant", "end_portal", "portal", "reverse_portal",
            "glistering", "happy_villager", "smoke", "cloud", "dragon_breath", "witch", "instant_effect", "firework");
    private static final Set<String> TRACKS = Set.of("GEOMETRY", "VFX", "POST", "WORLD", "AUDIO", "CAMERA", "SCENE", "UI");
    private static final Set<String> PERMS = Set.of("VFX_PLAY", "CAMERA_CONTROL", "WORLD_MODIFY", "ENTITY_CONTROL", "CONTENT_PUBLISH", "RESOURCE_PUSH");

    public static List<JsonObject> validateEffect(JsonObject def, Map<String, byte[]> files) {
        List<JsonObject> errors = new ArrayList<>();
        if (def == null) { errors.add(err("BAD_JSON", "$", "effect must be object")); return errors; }
        if (!"ai_items:effect/v1".equals(JsonUtil.str(def, "schema", "")))
            errors.add(err("BAD_SCHEMA", "$.schema", "required schema ai_items:effect/v1"));
        String id = JsonUtil.str(def, "id", "");
        if (!ID_PATTERN.matcher(id).matches()) errors.add(err("BAD_ID", "$.id", "id must be namespace:path lowercase"));
        String name = JsonUtil.str(objOrEmpty(def, "metadata"), "name", "");
        if (name.isBlank() || name.length() > 64) errors.add(err("BAD_NAME", "$.metadata.name", "name 1..64 chars required"));
        int dur = JsonUtil.i(def, "duration_ticks", 0);
        if (dur < 1 || dur > 2400) errors.add(err("OUT_OF_RANGE", "$.duration_ticks", "1..2400 required"));
        if (def.toString().length() > 32768) errors.add(err("TOO_LARGE", "$", "effect definition exceeds 32KB"));

        JsonObject params = objOrEmpty(def, "parameters");
        if (params.size() > 32) errors.add(err("TOO_MANY_PARAMS", "$.parameters", "max 32 parameters"));
        for (String k : params.keySet()) {
            JsonElement v = params.get(k);
            if (!v.isJsonPrimitive()) { errors.add(err("BAD_PARAM", "$.parameters." + k, "number or string required")); continue; }
            if (v.getAsJsonPrimitive().isString()) {
                String s = v.getAsString();
                if (s.startsWith("#")) {
                    if (!s.matches("^#[0-9A-Fa-f]{6}([0-9A-Fa-f]{2})?$")) errors.add(err("BAD_COLOR", "$.parameters." + k, "expected #RRGGBB"));
                } else if (s.startsWith("$")) {
                    errors.add(err("BAD_PARAM", "$.parameters." + k, "parameter cannot reference another $param"));
                } else {
                    try { Expr.check(s); } catch (Exception ex) { errors.add(err("BAD_EXPR", "$.parameters." + k, ex.getMessage())); }
                }
            }
        }
        JsonObject req = objOrEmpty(def, "requirements");
        allowKeys(req, "$.requirements", Set.of("permissions", "min_runtime_version"), errors);
        List<String> perms = JsonUtil.strList(req, "permissions");
        for (String p : perms) if (!PERMS.contains(p)) errors.add(err("UNKNOWN_PERMISSION", "$.requirements.permissions", p));

        JsonObject bud = objOrEmpty(def, "budgets");
        allowKeys(bud, "$.budgets", Set.of("max_particles", "max_geometry", "max_world_blocks"), errors);
        checkRange(bud, "max_particles", "$.budgets", 0, 2000, errors);
        checkRange(bud, "max_geometry", "$.budgets", 0, 50000, errors);
        checkRange(bud, "max_world_blocks", "$.budgets", 0, 512, errors);
        int maxParticles = JsonUtil.i(bud, "max_particles", 400);
        int maxGeometry = JsonUtil.i(bud, "max_geometry", 12000);
        int maxWorld = JsonUtil.i(bud, "max_world_blocks", 0);

        for (String r : JsonUtil.strList(def, "resources")) checkResource(r, "$.resources", files, errors);

        JsonArray tl = JsonUtil.arr(def, "timeline");
        if (tl == null || tl.isEmpty()) { errors.add(err("EMPTY_TIMELINE", "$.timeline", "at least one timeline event required")); return errors; }
        if (tl.size() > 64) { errors.add(err("TOO_MANY_EVENTS", "$.timeline", "max 64 events")); return errors; }
        Set<String> eventIds = new HashSet<>();
        int particleSum = 0;
        int geomSum = 0;
        boolean hasWorldOp = false;
        boolean hasCamera = false;
        for (int i = 0; i < tl.size(); i++) {
            String ep = "$.timeline[" + i + "]";
            if (!tl.get(i).isJsonObject()) { errors.add(err("BAD_EVENT", ep, "object required")); continue; }
            JsonObject e = tl.get(i).getAsJsonObject();
            allowKeys(e, ep, Set.of("id", "start", "duration", "track", "op", "params", "ease", "on_complete", "on_cancel"), errors);
            String eid = JsonUtil.str(e, "id", "");
            if (eid.isBlank() || !eventIds.add(eid)) errors.add(err("BAD_EVENT_ID", ep + ".id", "unique nonblank id required"));
            int start = JsonUtil.i(e, "start", -1);
            int edur = JsonUtil.i(e, "duration", -1);
            if (start < 0) errors.add(err("OUT_OF_RANGE", ep + ".start", ">=0"));
            if (edur < 1) errors.add(err("OUT_OF_RANGE", ep + ".duration", ">=1"));
            if (start + edur > dur + 1) errors.add(err("OUT_OF_TIMELINE", ep, "start+duration exceeds duration_ticks"));
            String track = JsonUtil.str(e, "track", "").toUpperCase(Locale.ROOT);
            if (!TRACKS.contains(track)) errors.add(err("BAD_TRACK", ep + ".track", "unknown track " + track));
            String ease = JsonUtil.str(e, "ease", "linear");
            if (!Set.of("linear", "in_quad", "out_quad", "in_out_cubic").contains(ease)) errors.add(err("BAD_EASE", ep + ".ease", ease));
            String op = JsonUtil.str(e, "op", "");
            JsonObject p = objOrEmpty(e, "params");
            switch (op) {
                case "ring" -> {
                    allowKeys(p, ep + ".params", Set.of("radius", "thickness", "segments", "color", "alpha", "axis", "tilt", "spin", "pulse", "fade_in", "fade_out", "y"), errors);
                    checkParamNum(p, "radius", ep, 0.2, 24, errors, params); checkParamNum(p, "thickness", ep, 0.01, 2, errors, params);
                    checkParamNum(p, "segments", ep, 8, 128, errors, params); checkParamNum(p, "alpha", ep, 0, 1, errors, params);
                    checkParamNum(p, "tilt", ep, -180, 180, errors, params); checkParamNum(p, "spin", ep, -20, 20, errors, params);
                    checkParamNum(p, "pulse", ep, 0, 1, errors, params); checkParamNum(p, "fade_in", ep, 0, 600, errors, params); checkParamNum(p, "fade_out", ep, 0, 600, errors, params);
                    String axis = JsonUtil.str(p, "axis", "y");
                    if (!Set.of("x", "y", "z").contains(axis)) errors.add(err("BAD_AXIS", ep + ".params.axis", "x|y|z"));
                    checkParamColor(p, "color", ep, errors, params);
                    geomSum += (int) (JsonUtil.num(p, "segments", 64) * 2);
                }
                case "energy_disc" -> {
                    allowKeys(p, ep + ".params", Set.of("radius", "segments", "color", "alpha", "spin", "style", "fade_in", "fade_out", "axis"), errors);
                    checkParamNum(p, "radius", ep, 0.2, 24, errors, params); checkParamNum(p, "alpha", ep, 0, 1, errors, params);
                    checkParamNum(p, "segments", ep, 8, 128, errors, params); checkParamNum(p, "spin", ep, -20, 20, errors, params);
                    checkParamColor(p, "color", ep, errors, params);
                    String style = JsonUtil.str(p, "style", "vortex");
                    if (!Set.of("vortex", "spiral", "web").contains(style)) errors.add(err("BAD_STYLE", ep + ".params.style", "vortex|spiral|web"));
                    geomSum += (int) (JsonUtil.num(p, "segments", 48) * 4);
                }
                case "arc" -> {
                    allowKeys(p, ep + ".params", Set.of("radius", "count", "color", "alpha", "speed", "jitter", "segments"), errors);
                    checkParamNum(p, "radius", ep, 0.2, 24, errors, params); checkParamNum(p, "count", ep, 1, 24, errors, params);
                    checkParamNum(p, "jitter", ep, 0, 1, errors, params); checkParamNum(p, "alpha", ep, 0, 1, errors, params);
                    checkParamNum(p, "speed", ep, -10, 10, errors, params); checkParamColor(p, "color", ep, errors, params);
                    geomSum += (int) (JsonUtil.num(p, "count", 4) * 12);
                }
                case "beam" -> {
                    allowKeys(p, ep + ".params", Set.of("length", "width", "color", "alpha", "dir", "fade_in", "fade_out", "rays"), errors);
                    checkParamNum(p, "length", ep, 0.5, 64, errors, params); checkParamNum(p, "width", ep, 0.02, 2, errors, params);
                    checkParamNum(p, "alpha", ep, 0, 1, errors, params); checkParamColor(p, "color", ep, errors, params);
                    geomSum += 64;
                }
                case "shockwave" -> {
                    allowKeys(p, ep + ".params", Set.of("radius", "color", "alpha", "segments", "style"), errors);
                    checkParamNum(p, "radius", ep, 0.5, 32, errors, params); checkParamNum(p, "alpha", ep, 0, 1, errors, params);
                    checkParamColor(p, "color", ep, errors, params);
                    geomSum += 128;
                }
                case "particles" -> {
                    allowKeys(p, ep + ".params", Set.of("particle", "count", "radius", "speed", "y_offset"), errors);
                    String particle = JsonUtil.str(p, "particle", "");
                    if (!PARTICLES.contains(particle)) errors.add(err("UNKNOWN_PARTICLE", ep + ".params.particle", particle));
                    checkParamNum(p, "count", ep, 1, 500, errors, params); checkParamNum(p, "radius", ep, 0, 24, errors, params);
                    checkParamNum(p, "speed", ep, 0, 2, errors, params);
                    particleSum += JsonUtil.i(p, "count", 0);
                }
                case "sound" -> {
                    allowKeys(p, ep + ".params", Set.of("sound", "volume", "pitch"), errors);
                    String sound = JsonUtil.str(p, "sound", "");
                    if (!SOUNDS.contains(sound)) errors.add(err("UNKNOWN_SOUND", ep + ".params.sound", sound));
                    checkParamNum(p, "volume", ep, 0, 2, errors, params); checkParamNum(p, "pitch", ep, 0.5, 2, errors, params);
                }
                case "camera_path" -> {
                    hasCamera = true;
                    allowKeys(p, ep + ".params", Set.of("from", "to", "look_at", "fov", "shake"), errors);
                    geomSum += 0;
                }
                case "post_tint" -> {
                    allowKeys(p, ep + ".params", Set.of("color", "alpha", "post_effect"), errors);
                    checkParamColor(p, "color", ep, errors, params); checkParamNum(p, "alpha", ep, 0, 0.8, errors, params);
                    checkPostEffectParam(p, ep, errors);
                }
                case "post_vignette" -> {
                    allowKeys(p, ep + ".params", Set.of("color", "strength", "post_effect"), errors);
                    checkParamColor(p, "color", ep, errors, params); checkParamNum(p, "strength", ep, 0, 1, errors, params);
                    checkPostEffectParam(p, ep, errors);
                }
                case "world_fill" -> {
                    hasWorldOp = true;
                    allowKeys(p, ep + ".params", Set.of("shape", "radius", "block", "y_offset"), errors);
                    String shape = JsonUtil.str(p, "shape", "sphere");
                    if (!Set.of("sphere", "box").contains(shape)) errors.add(err("BAD_SHAPE", ep + ".params.shape", "sphere|box"));
                    double radius = JsonUtil.num(p, "radius", 3);
                    if (radius < 1 || radius > 8) errors.add(err("OUT_OF_RANGE", ep + ".params.radius", "1..8"));
                    String block = JsonUtil.str(p, "block", "");
                    if (!Set.of("minecraft:air", "minecraft:stone", "minecraft:deepslate", "minecraft:magma_block", "minecraft:obsidian", "minecraft:glass", "minecraft:glowstone").contains(block))
                        errors.add(err("BAD_BLOCK", ep + ".params.block", block));
                    int est = (int) Math.pow(radius * 2 + 1, 3);
                    if (est > maxWorld) errors.add(err("BUDGET_EXCEEDED", ep, "world_fill estimated " + est + " blocks > max_world_blocks " + maxWorld));
                }
                case "world_restore" -> hasWorldOp = true;
                default -> errors.add(err("UNKNOWN_OP", ep + ".op", "unknown op: " + op));
            }
            // validate $param references / expressions used in params
            for (String k : p.keySet()) {
                JsonElement v = p.get(k);
                if (v.isJsonPrimitive() && v.getAsJsonPrimitive().isString()) {
                    String s = v.getAsString();
                    if (s.startsWith("$") && !params.has(s.substring(1)))
                        errors.add(err("UNKNOWN_PARAM_REF", ep + ".params." + k, "unknown parameter " + s));
                    else if (!s.startsWith("$") && !s.startsWith("#") && !Set.of("particle", "sound", "block", "shape", "style", "axis", "color", "tilt", "from", "to", "look_at", "y_offset", "post_effect").contains(k)) {
                        try { Expr.check(s); } catch (Exception ex) { errors.add(err("BAD_EXPR", ep + ".params." + k, ex.getMessage())); }
                    }
                }
            }
            if (track.equals("WORLD") && !Set.of("world_fill", "world_restore").contains(op))
                errors.add(err("TRACK_OP_MISMATCH", ep, "WORLD track requires world op"));
            if (track.equals("AUDIO") && !op.equals("sound")) errors.add(err("TRACK_OP_MISMATCH", ep, "AUDIO track requires sound op"));
            if (track.equals("CAMERA") && !op.equals("camera_path")) errors.add(err("TRACK_OP_MISMATCH", ep, "CAMERA track requires camera_path"));
        }
        if (particleSum > maxParticles) errors.add(err("BUDGET_EXCEEDED", "$.budgets.max_particles", "total particles " + particleSum + " > " + maxParticles));
        if (geomSum > maxGeometry) errors.add(err("BUDGET_EXCEEDED", "$.budgets.max_geometry", "estimated geometry " + geomSum + " > " + maxGeometry));
        if (hasCamera && !perms.contains("CAMERA_CONTROL")) errors.add(err("MISSING_PERMISSION", "$.requirements.permissions", "camera_path requires CAMERA_CONTROL"));
        if (hasWorldOp && !perms.contains("WORLD_MODIFY")) errors.add(err("MISSING_PERMISSION", "$.requirements.permissions", "world op requires WORLD_MODIFY"));
        return errors;
    }

    private static void checkPostEffectParam(JsonObject p, String ep, List<JsonObject> errors) {
        if (!p.has("post_effect")) return;
        JsonElement v = p.get("post_effect");
        if (!v.isJsonPrimitive() || !v.getAsJsonPrimitive().isString() || !ID_PATTERN.matcher(v.getAsString()).matches())
            errors.add(err("BAD_POST_EFFECT", ep + ".params.post_effect", "identifier required (ns:path)"));
        else if (!v.getAsString().startsWith("ai_items:"))
            errors.add(err("BAD_POST_EFFECT", ep + ".params.post_effect", "post_effect must use ai_items namespace (e.g. ai_items:tint)"));
    }

    private static void checkParamNum(JsonObject p, String key, String ep, double min, double max, List<JsonObject> errors, JsonObject root) {
        if (!p.has(key)) return;
        JsonElement v = p.get(key);
        if (v.isJsonPrimitive() && v.getAsJsonPrimitive().isNumber()) {
            double d = v.getAsDouble();
            if (d < min || d > max) errors.add(err("OUT_OF_RANGE", ep + ".params." + key, "[" + min + "," + max + "] got " + d));
        } else if (v.isJsonPrimitive() && v.getAsJsonPrimitive().isString()) {
            // $param or expression: check static range only when literal
            String s = v.getAsString();
            if (s.startsWith("$")) {
                JsonElement pv = root.get(s.substring(1));
                if (pv == null) errors.add(err("UNKNOWN_PARAM_REF", ep + ".params." + key, s));
            } else if (!s.startsWith("#")) {
                try { double d = Expr.eval(s, Map.of("time", 0.0, "t", 0.0, "rawt", 0.0, "dur", 1.0, "seed", 0.0), 0); if (d < min - Math.abs(max - min) || d > max + Math.abs(max - min)) errors.add(err("OUT_OF_RANGE", ep + ".params." + key, "sample value " + d + " far outside [" + min + "," + max + "]")); }
                catch (Exception ex) { errors.add(err("BAD_EXPR", ep + ".params." + key, ex.getMessage())); }
            }
        } else errors.add(err("BAD_TYPE", ep + ".params." + key, "number/expression expected"));
    }

    private static void checkParamColor(JsonObject p, String key, String ep, List<JsonObject> errors, JsonObject root) {
        if (!p.has(key)) return;
        JsonElement v = p.get(key);
        if (!v.isJsonPrimitive() || !v.getAsJsonPrimitive().isString()) { errors.add(err("BAD_COLOR", ep + ".params." + key, "string color required")); return; }
        String s = v.getAsString();
        if (s.startsWith("$")) {
            JsonElement pv = root.get(s.substring(1));
            if (pv == null) errors.add(err("UNKNOWN_PARAM_REF", ep + ".params." + key, s));
            else if (!pv.isJsonPrimitive() || !pv.getAsString().matches("^#[0-9A-Fa-f]{6}([0-9A-Fa-f]{2})?$"))
                errors.add(err("BAD_COLOR", ep + ".params." + key, "referenced param is not a color"));
        } else if (!s.matches("^#[0-9A-Fa-f]{6}([0-9A-Fa-f]{2})?$")) {
            errors.add(err("BAD_COLOR", ep + ".params." + key, "expected #RRGGBB"));
        }
    }
}
