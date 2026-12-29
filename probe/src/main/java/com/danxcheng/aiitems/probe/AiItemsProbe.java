package com.danxcheng.aiitems.probe;

import com.danxcheng.aiitems.client.AIChatScreen;
import com.danxcheng.aiitems.client.AIChatState;
import com.danxcheng.aiitems.client.AiItemsClient;
import com.danxcheng.aiitems.client.ClientContent;
import com.danxcheng.aiitems.content.ContentDefinition;
import com.danxcheng.aiitems.content.EffectDefinition;
import com.danxcheng.aiitems.content.JsonUtil;
import net.fabricmc.api.ClientModInitializer;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.client.Minecraft;
import net.minecraft.client.Screenshot;
import net.minecraft.resources.Identifier;
import net.minecraft.world.item.ItemStack;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;

/** VM 测试探针：读 config/ai_items/probe-cmd.txt 执行指令，写 probe-report.txt，截图到 shots/。 */
public class AiItemsProbe implements ClientModInitializer {
    private int ticks = 0;
    private String pendingShot = null;
    private long pendingShotAt = 0;

    @Override
    public void onInitializeClient() {
        ClientTickEvents.END_CLIENT_TICK.register(client -> {
            if (client.player == null || client.level == null) return;
            ticks++;
            Path dir = FabricLoader.getInstance().getConfigDir().resolve("ai_items");
            Path cmdFile = dir.resolve("probe-cmd.txt");
            try {
                if (Files.exists(cmdFile)) {
                    List<String> lines = Files.readAllLines(cmdFile, StandardCharsets.UTF_8);
                    Files.deleteIfExists(cmdFile);
                    for (String line : lines) {
                        String t = line.trim();
                        if (!t.isEmpty()) client.execute(() -> exec(client, t));
                    }
                }
            } catch (Throwable t) { System.out.println("[ai_probe] cmd error " + t); }
            if (pendingShot != null && System.currentTimeMillis() - pendingShotAt > 450) {
                finishShot(client);
            }
            if (ticks % 20 == 0) writeReport(client);
        });
    }

    private void exec(Minecraft client, String line) {
        try {
            if (line.startsWith("keydown ")) {
                String[] p = line.split("\\s+");
                AiItemsClient.probeKeyAction(Integer.parseInt(p[1]), p.length > 2 ? Integer.parseInt(p[2]) : 0, 1);
            } else if (line.startsWith("keyup ")) {
                String[] p = line.split("\\s+");
                AiItemsClient.probeKeyAction(Integer.parseInt(p[1]), p.length > 2 ? Integer.parseInt(p[2]) : 0, 0);
            } else if (line.startsWith("key ")) {
                String[] p = line.split("\\s+");
                AiItemsClient.probeKeyTap(Integer.parseInt(p[1]), p.length > 2 ? Integer.parseInt(p[2]) : 0);
            } else if (line.equals("openchat")) {
                if (client.gui.screen() == null) AiItemsClient.probeOpenAiChat();
            } else if (line.equals("respawn")) {
                if (client.player != null) client.player.respawn();
                client.gui.setScreen(null);
            } else if (line.equals("closechat")) {
                AiItemsClient.probeCloseScreen();
            } else if (line.startsWith("fill ")) {
                if (client.gui.screen() instanceof AIChatScreen s) s.probeSetInput(line.substring(5));
            } else if (line.startsWith("send ")) {
                if (client.gui.screen() instanceof AIChatScreen s) s.probeSend(line.substring(5));
                else AIChatState.send(line.substring(5));
            } else if (line.startsWith("card ")) {
                String act = line.substring(5).trim();
                List<AIChatState.Msg> msgs = AIChatState.messages();
                for (int i = msgs.size() - 1; i >= 0; i--) {
                    AIChatState.Msg m = msgs.get(i);
                    if ("card".equals(m.role) && m.resolved == null) { AIChatState.cardAction(m, act); break; }
                }
            } else if (line.startsWith("preedit ")) {
                if (client.gui.screen() != null) {
                    String t = line.substring("preedit ".length());
                    client.gui.screen().preeditUpdated(new net.minecraft.client.input.PreeditEvent(t, t.length(), java.util.List.of(t), 0));
                }
            } else if (line.startsWith("shot ")) {
                pendingShot = line.substring(5).trim();
                pendingShotAt = System.currentTimeMillis();
                Screenshot.grab(client, false);
            } else if (line.equals("report")) {
                writeReport(client);
            } else if (line.startsWith("vanillachat ")) {
                String text = line.substring("vanillachat ".length());
                if (client.player != null) client.player.connection.sendChat(text);
            }
            System.out.println("[ai_probe] exec " + line);
        } catch (Throwable t) {
            System.out.println("[ai_probe] exec error " + line + " : " + t);
            t.printStackTrace();
        }
    }

    private void finishShot(Minecraft client) {
        String name = pendingShot;
        pendingShot = null;
        try {
            Path shots = client.gameDirectory.toPath().resolve("screenshots");
            Path latest = null;
            long best = 0;
            if (Files.exists(shots)) {
                try (var st = Files.list(shots)) {
                    for (Path p : (Iterable<Path>) st::iterator) {
                        long m = Files.getLastModifiedTime(p).toMillis();
                        if (m >= pendingShotAt - 100 && m > best) { best = m; latest = p; }
                    }
                }
            }
            if (latest != null) {
                Path outDir = FabricLoader.getInstance().getConfigDir().resolve("ai_items").resolve("shots");
                Files.createDirectories(outDir);
                Path out = outDir.resolve(name.endsWith(".png") ? name : name + ".png");
                Files.copy(latest, out, StandardCopyOption.REPLACE_EXISTING);
                System.out.println("[ai_probe] shot saved " + out);
            }
        } catch (Throwable t) { System.out.println("[ai_probe] shot error " + t); }
    }

    private void writeReport(Minecraft client) {
        try {
            StringBuilder sb = new StringBuilder();
            sb.append("player=").append(client.player.getName().getString()).append("\n");
            sb.append("gameTime=").append(client.level.getGameTime()).append("\n");
            sb.append("screen=").append(AiItemsClient.probeScreenName()).append("\n");
            sb.append("content_revision=").append(ClientContent.revision()).append("\n");
            List<String> defs = new ArrayList<>();
            for (ContentDefinition d : ClientContent.definitions().values()) defs.add(d.id() + "(" + d.kind() + "):" + d.name());
            sb.append("definitions=").append(String.join(",", defs)).append("\n");
            List<String> effs = new ArrayList<>();
            for (EffectDefinition d : ClientContent.effects().values()) effs.add(d.id() + ":" + d.durationTicks());
            sb.append("effects=").append(String.join(",", effs)).append("\n");
            // resource manager checks
            var rm = client.getResourceManager();
            int resOk = 0, resTotal = 0;
            for (ContentDefinition d : ClientContent.definitions().values()) {
                if (d.kind().equals("item")) {
                    Identifier mid = Identifier.tryParse(d.itemModel());
                    if (mid != null) {
                        resTotal++;
                        Identifier res = Identifier.fromNamespaceAndPath(mid.getNamespace(), "items/" + mid.getPath() + ".json");
                        boolean ok = rm.getResource(res).isPresent();
                        if (ok) resOk++;
                        sb.append("item_model_resource[").append(mid).append("]=").append(ok).append("\n");
                    }
                }
                String tex = d.texture();
                if (!tex.isBlank()) {
                    resTotal++;
                    Identifier tid = Identifier.tryParse(JsonUtil.assetIdToTexture(tex));
                    boolean ok = tid != null && rm.getResource(tid).isPresent();
                    if (ok) resOk++;
                    sb.append("texture_resource[").append(tid).append("]=").append(ok).append("\n");
                }
            }
            sb.append("resources_ok=").append(resOk).append("/").append(resTotal).append("\n");
            sb.append("chat_unread=").append(AIChatState.unread).append("\n");
            sb.append("chat_messages:\n");
            synchronized (AIChatState.class) {
                for (AIChatState.Msg m : AIChatState.messages()) {
                    String txt = m.text == null ? "" : m.text.replace("\n", "\\n");
                    if (txt.length() > 160) txt = txt.substring(0, 160) + "…";
                    sb.append("  ").append(m.role).append("|").append(m.status).append("|").append(m.pending ? "pending" : "done").append("|").append(txt).append("\n");
                }
            }
            sb.append("player_pos=").append(String.format("%.2f,%.2f,%.2f", client.player.getX(), client.player.getY(), client.player.getZ())).append("\n");
            sb.append("inventory:\n");
            for (int i = 0; i < client.player.getInventory().getContainerSize(); i++) {
                ItemStack st = client.player.getInventory().getItem(i);
                if (!st.isEmpty()) sb.append("  slot").append(i).append("=").append(st.getItem()).append("x").append(st.getCount()).append(" name=").append(st.getHoverName().getString()).append("\n");
            }
            Path dir = FabricLoader.getInstance().getConfigDir().resolve("ai_items");
            Files.createDirectories(dir);
            Path tmp = dir.resolve("probe-report.tmp");
            Files.writeString(tmp, sb.toString(), StandardCharsets.UTF_8);
            Files.move(tmp, dir.resolve("probe-report.txt"), StandardCopyOption.REPLACE_EXISTING);
        } catch (Throwable t) {
            System.out.println("[ai_probe] report error " + t);
        }
    }
}
