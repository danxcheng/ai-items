package com.danxcheng.aiitems.staging;

import com.danxcheng.aiitems.AiItems;
import com.danxcheng.aiitems.content.CapabilityManager;
import com.danxcheng.aiitems.content.ContentStore;
import com.danxcheng.aiitems.content.ContentSync;
import com.danxcheng.aiitems.content.EffectDefinition;
import com.danxcheng.aiitems.content.JsonUtil;
import com.danxcheng.aiitems.effect.EffectManager;
import com.danxcheng.aiitems.entity.GenericEntity;
import com.danxcheng.aiitems.item.ItemFactory;
import com.danxcheng.aiitems.portal.PortalManager;
import com.danxcheng.aiitems.registry.ModEntities;
import com.danxcheng.aiitems.sanctum.SanctumManager;
import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import net.minecraft.ChatFormatting;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.Identifier;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.EntitySpawnReason;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.storage.LevelResource;
import net.minecraft.world.phys.Vec3;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/**
 * 0.14 异空间加载流程：
 * 许愿生成/校验都在服务端完成（不发布、不打扰客户端）→ prepare 打开入口传送门并暂存 payload
 * → 玩家走进传送门到个人异空间 → 此时才 publish + 客户端同步/热重载资源（玩家在独立加载空间里）
 * → 客户端 ACK 后加载完成，效果/物品/实体在异空间交付 → 玩家走出口传送门回原世界（效果在原位置再播放）。
 * 主世界不会因为模型试错/资源重载卡顿；失败或超时不会发布任何内容。
 */
public final class StagingManager {
    public static final class Staged {
        public String id;
        public UUID owner;
        public String playerName = "";
        public String kind = "effect";
        public String targetId = "";
        public String name = "";
        public String wish = "";
        public JsonObject payload;
        public JsonArray permissions = new JsonArray();
        public String status = "portal"; // portal -> entered -> published -> delivered -> returned
        public int publishedRevision = 0;
        public String effectInstance = "";
        public boolean playedInSanctum = false;
        public long createdMs;

        JsonObject summary() {
            JsonObject o = new JsonObject();
            o.addProperty("id", id);
            o.addProperty("player", owner == null ? "" : owner.toString());
            o.addProperty("kind", kind);
            o.addProperty("target_id", targetId);
            o.addProperty("name", name);
            o.addProperty("status", status);
            o.addProperty("published_revision", publishedRevision);
            o.addProperty("played_in_sanctum", playedInSanctum);
            return o;
        }
    }

    private static final Map<String, Staged> STAGED = new LinkedHashMap<>();
    private static Path storePath;
    private static int nextId = 1;

    private StagingManager() {}

    public static synchronized void init(MinecraftServer server) {
        STAGED.clear();
        nextId = 1;
        storePath = server.getWorldPath(LevelResource.ROOT).resolve("ai_items").resolve("staging").resolve("staging.json");
        if (!Files.exists(storePath)) return;
        try {
            var parsed = JsonUtil.parse(Files.readString(storePath, StandardCharsets.UTF_8));
            if (parsed.isJsonArray()) {
                for (var el : parsed.getAsJsonArray()) {
                    if (!el.isJsonObject()) continue;
                    JsonObject o = el.getAsJsonObject();
                    Staged s = new Staged();
                    s.id = JsonUtil.str(o, "id", "");
                    try { s.owner = UUID.fromString(JsonUtil.str(o, "owner", "")); } catch (Exception e) { s.owner = null; }
                    s.playerName = JsonUtil.str(o, "player_name", "");
                    s.kind = JsonUtil.str(o, "kind", "effect");
                    s.targetId = JsonUtil.str(o, "target_id", "");
                    s.name = JsonUtil.str(o, "name", "");
                    s.wish = JsonUtil.str(o, "wish", "");
                    s.payload = JsonUtil.obj(o, "payload");
                    JsonArray perm = JsonUtil.arr(o, "permissions");
                    if (perm != null) s.permissions = perm;
                    s.status = JsonUtil.str(o, "status", "portal");
                    s.publishedRevision = JsonUtil.i(o, "published_revision", 0);
                    s.effectInstance = JsonUtil.str(o, "effect_instance", "");
                    s.playedInSanctum = JsonUtil.bool(o, "played_in_sanctum", false);
                    s.createdMs = (long) JsonUtil.num(o, "created_ms", System.currentTimeMillis());
                    if (s.id.startsWith("wish_")) {
                        try { nextId = Math.max(nextId, Integer.parseInt(s.id.substring(5)) + 1); } catch (Exception ignored) {}
                    }
                    if (s.owner == null || s.payload == null) continue;
                    if (s.status.equals("portal")) {
                        // 入口传送门实体不跨重启：丢弃未进入的暂存，不发布任何内容
                        AiItems.LOGGER.info("[ai_items] staging {} discarded on restart (portal not entered)", s.id);
                        continue;
                    }
                    STAGED.put(s.id, s);
                }
            }
            AiItems.LOGGER.info("[ai_items] staging loaded: {} pending", STAGED.size());
        } catch (Throwable t) {
            AiItems.LOGGER.warn("[ai_items] staging load failed: {}", t.toString());
        }
        save();
    }

    public static synchronized void save() {
        if (storePath == null) return;
        try {
            JsonArray arr = new JsonArray();
            for (Staged s : STAGED.values()) {
                JsonObject o = new JsonObject();
                o.addProperty("id", s.id);
                o.addProperty("owner", s.owner == null ? "" : s.owner.toString());
                o.addProperty("player_name", s.playerName);
                o.addProperty("kind", s.kind);
                o.addProperty("target_id", s.targetId);
                o.addProperty("name", s.name);
                o.addProperty("wish", s.wish);
                if (s.payload != null) o.add("payload", s.payload);
                o.add("permissions", s.permissions);
                o.addProperty("status", s.status);
                o.addProperty("published_revision", s.publishedRevision);
                o.addProperty("effect_instance", s.effectInstance);
                o.addProperty("played_in_sanctum", s.playedInSanctum);
                o.addProperty("created_ms", s.createdMs);
                arr.add(o);
            }
            Files.createDirectories(storePath.getParent());
            Path tmp = storePath.resolveSibling("staging.json.tmp");
            Files.writeString(tmp, JsonUtil.GSON.toJson(arr) + "\n", StandardCharsets.UTF_8);
            try { Files.move(tmp, storePath, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING); }
            catch (Exception e) { Files.move(tmp, storePath, StandardCopyOption.REPLACE_EXISTING); }
        } catch (Throwable t) {
            AiItems.LOGGER.warn("[ai_items] staging save failed: {}", t.toString());
        }
    }

    /** 仅暂存 + 校验 + 开入口传送门；此时不 publish、不推送客户端。 */
    public static synchronized JsonObject prepare(MinecraftServer server, ServerPlayer player, JsonObject body) {
        JsonObject out = new JsonObject();
        JsonObject payload = JsonUtil.obj(body, "payload");
        if (payload == null) { out.addProperty("ok", false); out.addProperty("error", "payload required"); return out; }
        JsonObject val = ContentStore.validateOnly(payload);
        if (!JsonUtil.bool(val, "ok", false)) {
            out.addProperty("ok", false);
            out.addProperty("stage", "validate");
            out.add("errors", val.get("errors") == null ? new JsonArray() : val.get("errors"));
            return out;
        }
        Staged s = new Staged();
        s.id = "wish_" + (nextId++);
        s.owner = player.getUUID();
        s.playerName = player.getName().getString();
        s.kind = JsonUtil.str(body, "kind", "effect");
        s.targetId = JsonUtil.str(body, "target_id", "");
        s.name = JsonUtil.str(body, "name", s.targetId);
        s.wish = JsonUtil.str(body, "wish", "");
        s.payload = payload;
        JsonArray perms = JsonUtil.arr(body, "permissions");
        if (perms != null) s.permissions = perms;
        s.status = "portal";
        s.createdMs = System.currentTimeMillis();
        STAGED.put(s.id, s);
        String portalId = PortalManager.openEntryPortal((ServerLevel) player.level(), player, s.id);
        if (portalId == null) {
            STAGED.remove(s.id);
            out.addProperty("ok", false);
            out.addProperty("error", "portal open failed");
            return out;
        }
        save();
        player.sendSystemMessage(Component.literal("【许愿】「" + s.name + "」已经准备好，走进面前的传送门去异空间加载资源。").withStyle(ChatFormatting.GOLD));
        PortalManager.Portal portal = PortalManager.getPortal(portalId);
        out.addProperty("ok", true);
        out.addProperty("stagingId", s.id);
        out.addProperty("portalId", portalId);
        if (portal != null) {
            out.addProperty("x", portal.center.x);
            out.addProperty("y", portal.center.y);
            out.addProperty("z", portal.center.z);
        }
        out.addProperty("reply", "许愿收到——「" + s.name + "」已经准备好，走进面前的传送门去异空间加载。");
        AiItems.LOGGER.info("[ai_items] staging prepared {} kind={} target={} portal={} player={}",
                s.id, s.kind, s.targetId, portalId, s.playerName);
        return out;
    }

    public static synchronized JsonObject status(String id) {
        Staged s = id == null ? null : STAGED.get(id);
        JsonObject o = new JsonObject();
        if (s == null) { o.addProperty("ok", false); o.addProperty("error", "not found"); return o; }
        o.addProperty("ok", true);
        o.add("staging", s.summary());
        o.add("staged", s.summary());
        return o;
    }

    public static synchronized Staged get(String id) {
        return id == null ? null : STAGED.get(id);
    }

    public static synchronized String activeEnteredDeliveryId(UUID owner) {
        for (Staged s : STAGED.values()) {
            if (owner != null && owner.equals(s.owner) && !s.status.equals("portal")) return s.id;
        }
        return null;
    }

    public static synchronized void onPortalExpired(MinecraftServer server, String stagingId) {
        Staged s = STAGED.get(stagingId);
        if (s == null) return;
        if (s.status.equals("portal")) {
            STAGED.remove(stagingId);
            save();
            ServerPlayer p = server.getPlayerList().getPlayer(s.owner);
            if (p != null) p.sendSystemMessage(Component.literal("【许愿】传送门等太久关闭了，这次没有加载任何内容；再许一次愿吧。").withStyle(ChatFormatting.GRAY));
            AiItems.LOGGER.info("[ai_items] staging {} expired before entering portal", stagingId);
        }
    }

    /** 玩家走进异空间：此时才 publish（客户端同步/资源重载发生在异空间里）。 */
    public static synchronized void onEnteredSanctum(MinecraftServer server, ServerPlayer player, String stagingId) {
        Staged s = STAGED.get(stagingId);
        if (s == null || s.owner == null || !s.owner.equals(player.getUUID())) return;
        if (!s.status.equals("portal")) return;
        s.status = "entered";
        save();
        JsonObject res = ContentStore.publish(server, s.payload);
        if (!JsonUtil.bool(res, "ok", false)) {
            s.status = "failed";
            save();
            String errs = String.valueOf(res.get("errors"));
            player.sendSystemMessage(Component.literal("【异空间】内容加载失败：" + errs.substring(0, Math.min(160, errs.length()))).withStyle(ChatFormatting.RED));
            AiItems.LOGGER.warn("[ai_items] staging {} publish failed: {}", s.id, errs);
            return;
        }
        s.publishedRevision = JsonUtil.i(res, "revision", 0);
        s.status = "published";
        save();
        player.sendSystemMessage(Component.literal("【异空间】正在加载资源（客户端完成同步后继续）……").withStyle(ChatFormatting.GRAY));
        AiItems.LOGGER.info("[ai_items] staging {} published rev={} while player in sanctum", s.id, s.publishedRevision);
        tryDeliver(server, player);
    }

    public static synchronized void onContentAck(MinecraftServer server, ServerPlayer player, int rev) {
        for (Staged s : new ArrayList<>(STAGED.values())) {
            if (s.owner == null || !s.owner.equals(player.getUUID())) continue;
            if (s.status.equals("published") && rev >= s.publishedRevision) {
                tryDeliver(server, player);
            }
        }
    }

    public static synchronized void tick(MinecraftServer server) {
        for (Staged s : new ArrayList<>(STAGED.values())) {
            if (s.status.equals("published") && s.publishedRevision > 0 && ContentSync.isAcked(s.owner, s.publishedRevision)) {
                ServerPlayer p = server.getPlayerList().getPlayer(s.owner);
                if (p != null) tryDeliver(server, p);
            }
        }
    }

    private static void tryDeliver(MinecraftServer server, ServerPlayer player) {
        Staged s = null;
        for (Staged x : STAGED.values()) {
            if (x.owner != null && x.owner.equals(player.getUUID()) && x.status.equals("published")
                    && x.publishedRevision > 0 && ContentSync.isAcked(player.getUUID(), x.publishedRevision)) {
                s = x;
                break;
            }
        }
        if (s == null) return;
        if (s.kind.equals("effect")) {
            Identifier id = Identifier.tryParse(s.targetId);
            EffectDefinition def = id == null ? null : ContentStore.effect(id);
            if (def == null) { s.status = "failed"; save(); return; }
            grantPerms(player, s);
            Vec3 origin = player.position();
            SanctumManager.Room room = SanctumManager.getRoom(player.getUUID());
            if (room != null && SanctumManager.isSanctum(player.level())) origin = room.pedestalCenter();
            JsonObject r = EffectManager.play(server, def, (ServerLevel) player.level(), origin, player, null);
            s.playedInSanctum = JsonUtil.bool(r, "ok", false);
            s.effectInstance = JsonUtil.str(r, "instanceId", "");
            s.status = "delivered";
            save();
            player.sendSystemMessage(Component.literal("【异空间】资源加载完成——「" + s.name + "」正在加载空间里演示；走右侧传送门返回原世界后会在原地再放一次。").withStyle(ChatFormatting.GOLD));
            AiItems.LOGGER.info("[ai_items] staging {} delivered effect {} in sanctum ok={} instance={}", s.id, s.targetId, s.playedInSanctum, s.effectInstance);
        } else if (s.kind.equals("item") || s.kind.equals("block")) {
            Identifier id = Identifier.tryParse(s.targetId);
            var def = id == null ? null : ContentStore.definition(id);
            if (def == null) { s.status = "failed"; save(); return; }
            ItemStack stack = def.kind().equals("block") ? ItemFactory.blockItem(def) : ItemFactory.create(def, 1);
            boolean added = player.getInventory().add(stack);
            if (!added) player.level().addFreshEntity(new net.minecraft.world.entity.item.ItemEntity(player.level(), player.getX(), player.getY(), player.getZ(), stack));
            s.status = "delivered";
            save();
            player.sendSystemMessage(Component.literal("【异空间】资源加载完成——「" + s.name + "」已放进你的背包；走右侧传送门返回原世界。").withStyle(ChatFormatting.GOLD));
            AiItems.LOGGER.info("[ai_items] staging {} delivered {} {} in sanctum", s.id, s.kind, s.targetId);
        } else if (s.kind.equals("entity")) {
            Identifier id = Identifier.tryParse(s.targetId);
            var def = id == null ? null : ContentStore.definition(id);
            if (def == null) { s.status = "failed"; save(); return; }
            try {
                ServerLevel level = (ServerLevel) player.level();
                GenericEntity e = ModEntities.GENERIC_ENTITY.create(level, EntitySpawnReason.COMMAND);
                if (e != null) {
                    e.setPos(player.getX() + 2.0, player.getY(), player.getZ() + 2.0);
                    e.setContentId(def.id().toString());
                    level.addFreshEntity(e);
                }
            } catch (Throwable t) {
                AiItems.LOGGER.warn("[ai_items] staging entity spawn failed: {}", t.toString());
            }
            s.status = "delivered";
            save();
            player.sendSystemMessage(Component.literal("【异空间】资源加载完成——「" + s.name + "」已经出现在你旁边；走右侧传送门返回原世界。").withStyle(ChatFormatting.GOLD));
            AiItems.LOGGER.info("[ai_items] staging {} delivered entity {}", s.id, s.targetId);
        } else {
            s.status = "delivered";
            save();
        }
    }

    private static void grantPerms(ServerPlayer player, Staged s) {
        Set<String> need = new LinkedHashSet<>();
        if (s.permissions != null) {
            for (var el : s.permissions) {
                if (el.isJsonPrimitive()) {
                    String p = el.getAsString();
                    if (!p.equals("VFX_PLAY") && !p.isBlank()) need.add(p);
                }
            }
        }
        if (!need.isEmpty()) {
            CapabilityManager.issue(player.getUUID(), null, need, 48, 180, 6, "wish");
        }
    }

    public static synchronized void onReturned(MinecraftServer server, ServerPlayer player, String stagingId) {
        Staged s = STAGED.get(stagingId);
        if (s == null || s.owner == null || !s.owner.equals(player.getUUID())) return;
        if (s.kind.equals("effect") && (s.status.equals("delivered") || s.status.equals("published"))) {
            Identifier id = Identifier.tryParse(s.targetId);
            EffectDefinition def = id == null ? null : ContentStore.effect(id);
            if (def != null) {
                grantPerms(player, s);
                JsonObject r = EffectManager.play(server, def, (ServerLevel) player.level(), player.position(), player, null);
                AiItems.LOGGER.info("[ai_items] staging {} replay effect {} in main world ok={} instance={}",
                        s.id, s.targetId, JsonUtil.bool(r, "ok", false), JsonUtil.str(r, "instanceId", ""));
                if (JsonUtil.bool(r, "ok", false)) {
                    player.sendSystemMessage(Component.literal("【许愿】「" + s.name + "」已就绪并展开。").withStyle(ChatFormatting.GOLD));
                }
            }
        }
        STAGED.remove(stagingId);
        save();
        AiItems.LOGGER.info("[ai_items] staging {} returned to origin", stagingId);
    }
}
