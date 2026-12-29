package com.danxcheng.aiitems.content;

import com.google.gson.JsonObject;
import net.minecraft.resources.Identifier;

import java.util.List;

/** 统一内容定义（item / block / entity），与 EffectDefinition 分离。 */
public record ContentDefinition(
        Identifier id,
        String kind,
        String name,
        String description,
        JsonObject metadata,
        JsonObject components,
        JsonObject visual,
        JsonObject behavior,
        List<String> resources,
        JsonObject raw,
        int revision
) {
    public static ContentDefinition fromJson(JsonObject raw, int revision) {
        String ids = JsonUtil.str(raw, "id", "");
        Identifier id = Identifier.tryParse(ids);
        if (id == null) throw new IllegalArgumentException("bad id: " + ids);
        String kind = JsonUtil.str(raw, "kind", "");
        JsonObject meta = JsonUtil.obj(raw, "metadata");
        if (meta == null) meta = new JsonObject();
        String name = JsonUtil.str(meta, "name", JsonUtil.str(raw, "name", ""));
        String desc = JsonUtil.str(meta, "description", JsonUtil.str(raw, "description", ""));
        JsonObject comp = JsonUtil.obj(raw, "components");
        if (comp == null) comp = new JsonObject();
        JsonObject vis = JsonUtil.obj(raw, "visual");
        if (vis == null) vis = new JsonObject();
        JsonObject beh = JsonUtil.obj(raw, "behavior");
        if (beh == null) beh = new JsonObject();
        return new ContentDefinition(id, kind, name, desc, meta, comp, vis, beh,
                List.copyOf(JsonUtil.strList(raw, "resources")), raw.deepCopy(), revision);
    }

    public String rarity() { return JsonUtil.str(metadata, "rarity", "common"); }
    public JsonObject meta() { return metadata; }
    public JsonObject comp() { return components; }
    public JsonObject vis() { return visual; }
    public JsonObject beh() { return behavior; }

    public String itemModel() { return JsonUtil.str(visual, "item_model", ""); }
    public String texture() { return JsonUtil.str(visual, "texture", ""); }
    public String script() { return JsonUtil.str(behavior, "script", ""); }
}
