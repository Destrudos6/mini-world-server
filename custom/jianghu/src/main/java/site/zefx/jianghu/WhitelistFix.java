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
 * 离线模式下，控制台 whitelist add / op 会去查正版 UUID，和玩家进服用的离线 UUID 对不上：人进不来、OP 不生效。
 * 白名单：开服时、有人用这两个命令后、以及每分钟，把名单里的 UUID 改成按名字算的离线 UUID，再重载白名单。
 * OP：直接改服务器内存里的 OP 名单（不改文件，改文件要重启才生效）：
 *   - OP 名单里 UUID 不对的条目换成离线 UUID；
 *   只修正已有的 OP 记录，不新增 OP。admins.txt 里的人平时不是 OP，在菜单里开「管理模式」才是（见 AdminMode）。
 *   控制台 deop 某人时，按名字算的离线 UUID 也一并撤掉，保证 deop 之后不会被加回来。
 */
class WhitelistFix implements Listener {
    private final JiangHu plugin;
    private final Gson gson = new GsonBuilder().setPrettyPrinting().create();
    private long seenWl;

    WhitelistFix(JiangHu plugin) {
        this.plugin = plugin;
    }

    void start() {
        Bukkit.getScheduler().runTaskTimer(plugin, this::fixOps, 40L, 1200L);
        if (Bukkit.getOnlineMode()) return;
        Bukkit.getScheduler().runTaskTimer(plugin, this::check, 20L, 1200L);
    }

    // ---------- OP ----------
    /** 仓库 admins.txt 里的名字（找不到文件就是空的） */
    static java.util.List<String> admins() {
        java.util.List<String> out = new java.util.ArrayList<>();
        for (File base : new File[]{Bukkit.getWorldContainer(), new File(".")}) {
            File f = new File(base, ".deploy/src/admins.txt");
            if (!f.isFile()) continue;
            try {
                for (String line : Files.readAllLines(f.toPath(), StandardCharsets.UTF_8)) {
                    String n = line.replace("\uFEFF", "").trim();
                    if (n.isEmpty() || n.startsWith("#") || !n.matches("[A-Za-z0-9_]{2,16}")) continue;
                    out.add(n);
                }
            } catch (Exception ignored) {
            }
            break;
        }
        return out;
    }

    /** 带名字的离线玩家（ops.json 里名字不会是空的）；不验证正版时按名字取到的就是离线 UUID */
    @SuppressWarnings("deprecation")
    private static org.bukkit.OfflinePlayer named(String name, UUID want) {
        org.bukkit.OfflinePlayer o = Bukkit.getOfflinePlayer(name);
        return want.equals(o.getUniqueId()) ? o : Bukkit.getOfflinePlayer(want);
    }

    private UUID expected(String name) {
        return Bukkit.getOnlineMode() ? null : offline(name);
    }

    /** 每分钟：OP 名单里 UUID 不对的换成对的（只改已有的 OP 记录，不新增） */
    void fixOps() {
        if (Bukkit.getOnlineMode()) return;
        for (org.bukkit.OfflinePlayer o : new java.util.ArrayList<>(Bukkit.getOperators())) {
            String name = o.getName();
            if (name == null || name.isBlank()) continue;
            UUID want = offline(name);
            if (want.equals(o.getUniqueId())) continue;
            o.setOp(false);
            named(name, want).setOp(true);
            plugin.getLogger().info("OP " + name + " 的 UUID 不对（" + o.getUniqueId() + "），已换成离线 UUID " + want + "，马上生效");
        }
    }

    /** 控制台 / 玩家 deop 某人：OP 名单里同名的条目（不管 UUID 对不对）全部撤掉 */
    @SuppressWarnings("deprecation")
    private void deopAll(String name) {
        if (name == null || !name.matches("[A-Za-z0-9_]{2,16}")) return;
        for (org.bukkit.OfflinePlayer o : new java.util.ArrayList<>(Bukkit.getOperators())) {
            if (name.equalsIgnoreCase(o.getName())) {
                o.setOp(false);
                plugin.getLogger().info("deop " + name + "：撤掉 OP 记录 " + o.getUniqueId());
            }
        }
        if (!Bukkit.getOnlineMode()) {
            String exact = name;
            for (String n : admins()) if (n.equalsIgnoreCase(name)) exact = n; // 离线 UUID 区分大小写
            org.bukkit.OfflinePlayer o = Bukkit.getOfflinePlayer(offline(exact));
            if (o.isOp()) o.setOp(false);
        }
        org.bukkit.entity.Player p = Bukkit.getPlayerExact(name);
        if (p != null && p.isOp()) p.setOp(false);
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
        if (e.isCancelled() || !e.getPlayer().hasPermission("minecraft.command.deop") && e.getMessage().toLowerCase(java.util.Locale.ROOT).matches("/(minecraft:)?deop\\b.*")) return;
        later(e.getMessage().startsWith("/") ? e.getMessage().substring(1) : e.getMessage());
    }

    private void later(String cmd) {
        String c = cmd.trim().toLowerCase(java.util.Locale.ROOT);
        if (c.startsWith("minecraft:")) c = c.substring(10);
        if (c.startsWith("deop ")) {
            String[] parts = cmd.trim().split("\\s+");
            String name = parts.length > 1 ? parts[1] : "";
            // 原版 deop 在离线模式下可能按正版 UUID 找人、撤不掉；稍后按名字再撤一遍
            for (long t : new long[]{2L, 20L}) Bukkit.getScheduler().runTaskLater(plugin, () -> deopAll(name), t);
            return;
        }
        if (Bukkit.getOnlineMode()) return;
        if (!c.startsWith("whitelist") && !c.startsWith("op ")) return;
        // 正版 UUID 查询可能是异步的，多检查几次
        for (long t : new long[]{20L, 60L, 200L}) Bukkit.getScheduler().runTaskLater(plugin, () -> { check(); fixOps(); }, t);
    }

    private void check() {
        File dir = Bukkit.getWorldContainer();
        File wl = new File(dir, "whitelist.json");
        if (wl.lastModified() != seenWl) {
            if (fix(wl)) {
                Bukkit.reloadWhitelist();
                plugin.getLogger().info("白名单里的正版 UUID 已改成离线 UUID");
            }
            seenWl = wl.lastModified();
        }
        // ops.json 不直接改：服务器内存里的 OP 名单由 fixOps() 改（马上生效，服务器自己会写回文件）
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
