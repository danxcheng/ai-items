package com.danxcheng.aiitems.content;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import net.minecraft.resources.Identifier;

import java.util.ArrayList;
import java.util.List;

/** EffectDefinition / Effect v1：不可变 revision，统一时间轴（tick）。 */
public record EffectDefinition(
        Identifier id,
        String name,
        int durationTicks,
        boolean loop,
        JsonObject parameters,
        JsonObject requirements,
        JsonObject budgets,
        List<String> resources,
        List<Event> timeline,
        JsonObject raw,
        int revision
) {
    public record Event(String id, int start, int duration, String track, String op, String ease, JsonObject params) {}

    public static EffectDefinition fromJson(JsonObject raw, int revision) {
        Identifier id = Identifier.tryParse(JsonUtil.str(raw, "id", ""));
        if (id == null) throw new IllegalArgumentException("bad id");
        JsonObject meta = JsonUtil.obj(raw, "metadata");
        String name = meta == null ? "" : JsonUtil.str(meta, "name", "");
        int dur = JsonUtil.i(raw, "duration_ticks", 100);
        boolean loop = JsonUtil.bool(raw, "loop", false);
        JsonObject params = JsonUtil.obj(raw, "parameters");
        if (params == null) params = new JsonObject();
        JsonObject req = JsonUtil.obj(raw, "requirements");
        if (req == null) req = new JsonObject();
        JsonObject bud = JsonUtil.obj(raw, "budgets");
        if (bud == null) bud = new JsonObject();
        List<Event> events = new ArrayList<>();
        JsonArray tl = JsonUtil.arr(raw, "timeline");
        if (tl != null) {
            for (JsonElement el : tl) {
                if (!el.isJsonObject()) continue;
                JsonObject o = el.getAsJsonObject();
                JsonObject p = JsonUtil.obj(o, "params");
                if (p == null) p = new JsonObject();
                events.add(new Event(
                        JsonUtil.str(o, "id", ""),
                        JsonUtil.i(o, "start", 0),
                        JsonUtil.i(o, "duration", 1),
                        JsonUtil.str(o, "track", "").toUpperCase(),
                        JsonUtil.str(o, "op", ""),
                        JsonUtil.str(o, "ease", "linear"),
                        p.deepCopy()
                ));
            }
        }
        return new EffectDefinition(id, name, dur, loop, params.deepCopy(), req.deepCopy(), bud.deepCopy(),
                List.copyOf(JsonUtil.strList(raw, "resources")), List.copyOf(events), raw.deepCopy(), revision);
    }

    public int budgetInt(String key, int def) {
        return JsonUtil.i(budgets, key, def);
    }

    public List<String> permissions() {
        return JsonUtil.strList(requirements, "permissions");
    }
}
