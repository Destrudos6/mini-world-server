package site.zefx.test;

import java.util.Locale;
import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.NamespacedKey;
import org.bukkit.World;
import org.bukkit.command.Command;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.Entity;
import org.bukkit.entity.EntityType;
import org.bukkit.entity.LivingEntity;
import org.bukkit.entity.Player;
import org.bukkit.entity.ZombieVillager;
import org.bukkit.event.entity.CreatureSpawnEvent;
import org.bukkit.event.entity.EntityExhaustionEvent;
import org.bukkit.persistence.PersistentDataType;
import org.bukkit.plugin.java.JavaPlugin;

/**
 * 只给自动测试服用的小插件。
 *
 * <p>/uitest spawn &lt;世界&gt; &lt;生物&gt; &lt;x&gt; &lt;y&gt; &lt;z&gt;：按自然刷新调用 spawnEntity，
 * 用来触发 CreatureSpawnEvent（测试世界事件的刷怪替换）。
 *
 * <p>/uitest exhaust &lt;玩家&gt; &lt;数值&gt;：发一次 EntityExhaustionEvent，打印事件处理后的疲劳值（测试饥荒翻倍）。
 *
 * <p>/uitest weather [世界]：打印当前天气和持续时间（测试事件固定天气）。
 *
 * <p>/uitest plaguecheck [世界]：数瘟疫事件刷出的僵尸村民总数和其中「不怕太阳」的数量。
 *
 * <p>只在测试服安装（由 tests/harness 复制），绝不进 plugins.txt、不上正式服。
 */
public final class UITest extends JavaPlugin {

    private static World worldOf(String name) {
        if (name == null) return null;
        World w = Bukkit.getWorld(name);
        if (w == null) {
            NamespacedKey key = NamespacedKey.fromString(name);
            if (key != null) w = Bukkit.getWorld(key);
        }
        if (w == null && name.indexOf(':') >= 0) w = Bukkit.getWorld(name.substring(name.indexOf(':') + 1));
        return w;
    }

    private static void usage(CommandSender sender) {
        sender.sendMessage("用法：/uitest spawn <世界> <生物> <x> <y> <z> | exhaust <玩家> <数值> | weather [世界] | plaguecheck [世界] | dialog <main|homes|claims|players|travel|style|tools|misc>");
    }

    @Override
    public boolean onCommand(CommandSender sender, Command cmd, String label, String[] args) {
        if (!cmd.getName().equalsIgnoreCase("uitest")) return false;
        if (args.length < 1) {
            usage(sender);
            return true;
        }
        if (args[0].equalsIgnoreCase("spawn")) {
            if (args.length < 6) {
                sender.sendMessage("用法：/uitest spawn <世界> <生物> <x> <y> <z>");
                return true;
            }
            try {
                World w = worldOf(args[1]);
                if (w == null) {
                    sender.sendMessage("世界不存在：" + args[1]);
                    return true;
                }
                EntityType type = EntityType.valueOf(args[2].toUpperCase(Locale.ROOT));
                Location loc = new Location(w, Double.parseDouble(args[3]), Double.parseDouble(args[4]), Double.parseDouble(args[5]));
                Entity e = w.spawnEntity(loc, type, CreatureSpawnEvent.SpawnReason.NATURAL);
                sender.sendMessage("uitest spawn " + type + " -> " + (e == null ? "已替换/取消" : e.getType()));
            } catch (Exception ex) {
                sender.sendMessage("uitest spawn 失败：" + ex);
            }
            return true;
        }
        if (args[0].equalsIgnoreCase("dialog")) {
            if (!(sender instanceof Player p)) {
                sender.sendMessage("只能在游戏里用");
                return true;
            }
            String page = args.length > 1 ? args[1].toLowerCase(Locale.ROOT) : "main";
            String method = switch (page) {
                case "main" -> "openMain";
                case "homes" -> "openHomes";
                case "claims" -> "openClaims";
                case "players" -> "openPlayers";
                case "travel" -> "openTravel";
                case "style" -> "openStyle";
                case "tools" -> "openTools";
                case "misc" -> "openMisc";
                default -> null;
            };
            if (method == null) {
                sender.sendMessage("用法：/uitest dialog main|homes|claims|players|travel|style|tools|misc");
                return true;
            }
            try { // 真客户端截图剧本用：直接打开 MiniWorld 的原生 Dialog 子页，绕过已有窗口
                var jh = Bukkit.getPluginManager().getPlugin("MiniWorld");
                var dm = jh.getClass().getDeclaredMethod("dialogMenus");
                dm.setAccessible(true);
                Object menus = dm.invoke(jh);
                var m = menus.getClass().getDeclaredMethod(method, Player.class);
                m.setAccessible(true);
                m.invoke(menus, p);
            } catch (Throwable ex) {
                sender.sendMessage("uitest dialog 失败：" + ex);
            }
            return true;
        }
        if (args[0].equalsIgnoreCase("plaguecheck")) {
            World w = worldOf(args.length > 1 ? args[1] : "world");
            if (w == null) {
                sender.sendMessage("世界不存在");
                return true;
            }
            int total = 0, noBurn = 0;
            for (LivingEntity l : w.getLivingEntities()) {
                if (!(l instanceof ZombieVillager zv)) continue;
                var jh = Bukkit.getPluginManager().getPlugin("MiniWorld");
                if (jh == null) break;
                if (!zv.getPersistentDataContainer().has(new NamespacedKey(jh, "plague_zombie"), PersistentDataType.BYTE)) continue;
                total++;
                if (!zv.shouldBurnInDay()) noBurn++;
            }
            sender.sendMessage("uitest plague total=" + total + " noBurn=" + noBurn);
            return true;
        }
        if (args[0].equalsIgnoreCase("weather")) {
            World w = worldOf(args.length > 1 ? args[1] : "world");
            if (w == null) {
                sender.sendMessage("世界不存在");
                return true;
            }
            sender.sendMessage("uitest weather storm=" + w.hasStorm() + " thunder=" + w.isThundering()
                    + " clear=" + w.getClearWeatherDuration() + " rain=" + w.getWeatherDuration() + " thunderDur=" + w.getThunderDuration());
            return true;
        }
        if (args[0].equalsIgnoreCase("exhaust")) {
            if (args.length < 3) {
                sender.sendMessage("用法：/uitest exhaust <玩家> <数值>");
                return true;
            }
            Player p = Bukkit.getPlayerExact(args[1]);
            if (p == null) {
                sender.sendMessage("玩家不在线：" + args[1]);
                return true;
            }
            try {
                float amount = Float.parseFloat(args[2]);
                EntityExhaustionEvent ev = new EntityExhaustionEvent(p, EntityExhaustionEvent.ExhaustionReason.UNKNOWN, amount);
                Bukkit.getPluginManager().callEvent(ev);
                sender.sendMessage("uitest exhaust " + p.getName() + " in=" + amount + " canceled=" + ev.isCancelled() + " out=" + ev.getExhaustion());
            } catch (Exception ex) {
                sender.sendMessage("uitest exhaust 失败：" + ex);
            }
            return true;
        }
        usage(sender);
        return true;
    }
}
