package site.zefx.jianghu;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import org.bukkit.Bukkit;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.player.PlayerCommandPreprocessEvent;
import org.bukkit.event.server.ServerCommandEvent;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.UUID;

/**
 * 离线模式下，控制台 whitelist add / op 会去查正版 UUID，和玩家进服用的离线 UUID 对不上，人进不来。
 * 这里在开服时、有人用这两个命令后、以及每分钟，把名单里的 UUID 改成按名字算的离线 UUID，再重载白名单。
 */
class WhitelistFix implements Listener {
    private final JiangHu plugin;
    private final Gson gson = new GsonBuilder().setPrettyPrinting().create();
    private long seenWl, seenOps;

    WhitelistFix(JiangHu plugin) {
        this.plugin = plugin;
    }

    void start() {
        if (Bukkit.getOnlineMode()) return;
        Bukkit.getScheduler().runTaskTimer(plugin, this::check, 20L, 1200L);
    }

    static UUID offline(String name) {
        return UUID.nameUUIDFromBytes(("OfflinePlayer:" + name).getBytes(StandardCharsets.UTF_8));
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void onConsole(ServerCommandEvent e) {
        later(e.getCommand());
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void onPlayerCmd(PlayerCommandPreprocessEvent e) {
        later(e.getMessage().startsWith("/") ? e.getMessage().substring(1) : e.getMessage());
    }

    private void later(String cmd) {
        if (Bukkit.getOnlineMode()) return;
        String c = cmd.trim().toLowerCase(java.util.Locale.ROOT);
        if (c.startsWith("minecraft:")) c = c.substring(10);
        if (!c.startsWith("whitelist") && !c.startsWith("op ")) return;
        // 正版 UUID 查询可能是异步的，多检查几次
        for (long t : new long[]{20L, 60L, 200L}) Bukkit.getScheduler().runTaskLater(plugin, this::check, t);
    }

    private void check() {
        File dir = Bukkit.getWorldContainer();
        File wl = new File(dir, "whitelist.json"), ops = new File(dir, "ops.json");
        if (wl.lastModified() != seenWl) {
            if (fix(wl)) {
                Bukkit.reloadWhitelist();
                plugin.getLogger().info("白名单里的正版 UUID 已改成离线 UUID");
            }
            seenWl = wl.lastModified();
        }
        if (ops.lastModified() != seenOps) {
            if (fix(ops)) plugin.getLogger().info("ops.json 里的正版 UUID 已改成离线 UUID（重启后生效）");
            seenOps = ops.lastModified();
        }
    }

    /** 改了返回 true */
    private boolean fix(File f) {
        if (!f.isFile()) return false;
        try {
            JsonElement root = JsonParser.parseString(Files.readString(f.toPath(), StandardCharsets.UTF_8));
            if (!root.isJsonArray()) return false;
            JsonArray in = root.getAsJsonArray(), out = new JsonArray();
            java.util.Set<String> seen = new java.util.HashSet<>();
            boolean changed = false;
            for (JsonElement el : in) {
                if (!el.isJsonObject()) continue;
                JsonObject o = el.getAsJsonObject();
                if (!o.has("name") || o.get("name").isJsonNull()) { out.add(o); continue; }
                String name = o.get("name").getAsString();
                String want = offline(name).toString();
                if (!want.equals(o.has("uuid") ? o.get("uuid").getAsString() : "")) {
                    o.addProperty("uuid", want);
                    changed = true;
                }
                if (seen.add(want)) out.add(o);
                else changed = true; // 去掉重复
            }
            if (!changed) return false;
            Files.writeString(f.toPath(), gson.toJson(out), StandardCharsets.UTF_8);
            return true;
        } catch (Exception ex) {
            plugin.getLogger().warning("检查 " + f.getName() + " 失败：" + ex.getMessage());
            return false;
        }
    }
}
