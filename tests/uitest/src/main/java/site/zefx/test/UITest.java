package site.zefx.test;

import com.destroystokyo.paper.entity.ai.GoalKey;
import java.util.Locale;
import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.block.Block;
import org.bukkit.NamespacedKey;
import org.bukkit.World;
import org.bukkit.command.Command;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.Entity;
import org.bukkit.entity.EntityType;
import org.bukkit.entity.LivingEntity;
import org.bukkit.entity.Mob;
import org.bukkit.entity.Player;
import org.bukkit.entity.ZombieVillager;
import org.bukkit.event.block.BlockBreakEvent;
import org.bukkit.event.entity.CreatureSpawnEvent;
import org.bukkit.event.entity.EntityExhaustionEvent;
import org.bukkit.persistence.PersistentDataType;
import org.bukkit.potion.PotionEffect;
import org.bukkit.potion.PotionEffectType;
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
 * <p>/uitest mobinfo &lt;选择器&gt;：打印生物的坐标、朝向、AI、目标、是否挂着战争的追击 Goal、疾跑效果和寻路状态。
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
        sender.sendMessage("用法：/uitest spawn <世界> <生物> <x> <y> <z> | exhaust <玩家> <数值> | weather [世界] | plaguecheck [世界] | mobinfo <选择器> | dialog <main|homes|claims|players|travel|style|tools|misc|revive|guide>");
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
        if (args[0].equalsIgnoreCase("village")) {
            try {
                var jh = Bukkit.getPluginManager().getPlugin("MiniWorld");
                if (jh == null) {
                    sender.sendMessage("MiniWorld 未加载");
                    return true;
                }
                var f = jh.getClass().getDeclaredField("villages");
                f.setAccessible(true);
                Object vm = f.get(jh);
                if (vm == null) {
                    sender.sendMessage("VILLAGE missing=1");
                    return true;
                }
                String sub = args.length > 1 ? args[1].toLowerCase(Locale.ROOT) : "";
                switch (sub) {
                    case "info" -> {
                        if (args.length < 3) { sender.sendMessage("用法：/uitest village info <id>"); return true; }
                        sender.sendMessage(str(vm, "debugInfo", new Class<?>[]{String.class}, args[2]));
                    }
                    case "count" -> {
                        if (args.length < 4) { sender.sendMessage("用法：/uitest village count <id> <project>"); return true; }
                        sender.sendMessage(str(vm, "debugCount", new Class<?>[]{String.class, String.class}, args[2], args[3]));
                    }
                    case "landmark" -> {
                        if (args.length < 5) { sender.sendMessage("用法：/uitest village landmark <id> <project> <stage>"); return true; }
                        int stage = Integer.parseInt(args[4]);
                        for (Object line : (java.util.List<?>) call(vm, "debugLandmarks", new Class<?>[]{String.class, String.class, int.class}, args[2], args[3], stage))
                            sender.sendMessage(String.valueOf(line));
                    }
                    case "protects" -> {
                        if (args.length < 6) { sender.sendMessage("用法：/uitest village protects <world> <x> <y> <z>"); return true; }
                        World w = worldOf(args[2]);
                        if (w == null) { sender.sendMessage("世界不存在：" + args[2]); return true; }
                        sender.sendMessage(str(vm, "debugProtects", new Class<?>[]{World.class, int.class, int.class, int.class},
                                w, Integer.parseInt(args[3]), Integer.parseInt(args[4]), Integer.parseInt(args[5])));
                    }
                    case "trybreak" -> {
                        if (args.length < 7) { sender.sendMessage("用法：/uitest village trybreak <player> <world> <x> <y> <z>"); return true; }
                        Player pl = Bukkit.getPlayerExact(args[2]);
                        World w = worldOf(args[3]);
                        if (pl == null || w == null) { sender.sendMessage("玩家或世界不存在"); return true; }
                        Block b = w.getBlockAt(Integer.parseInt(args[4]), Integer.parseInt(args[5]), Integer.parseInt(args[6]));
                        BlockBreakEvent ev = new BlockBreakEvent(b, pl);
                        Bukkit.getPluginManager().callEvent(ev);
                        sender.sendMessage("VILLAGE-TRYBREAK cancelled=" + (ev.isCancelled() ? 1 : 0));
                    }
                    case "player" -> {
                        if (args.length < 4) { sender.sendMessage("用法：/uitest village player <name> <id>"); return true; }
                        sender.sendMessage(str(vm, "debugPlayer", new Class<?>[]{String.class, String.class}, args[2], args[3]));
                    }
                    case "stock" -> {
                        if (args.length < 3) { sender.sendMessage("用法：/uitest village stock <id>"); return true; }
                        sender.sendMessage(str(vm, "debugStock", new Class<?>[]{String.class}, args[2]));
                    }
                    case "hawker" -> sender.sendMessage(str(vm, "debugHawker", new Class<?>[]{}));
                    case "effects" -> {
                        if (args.length < 3) { sender.sendMessage("用法：/uitest village effects <player>"); return true; }
                        sender.sendMessage(str(vm, "debugEffects", new Class<?>[]{String.class}, args[2]));
                    }
                    case "consume" -> {
                        if (args.length < 3) { sender.sendMessage("用法：/uitest village consume <player>"); return true; }
                        sender.sendMessage(str(vm, "debugConsume", new Class<?>[]{String.class}, args[2]));
                    }
                    case "entities" -> {
                        if (args.length < 3) { sender.sendMessage("用法：/uitest village entities <id>"); return true; }
                        sender.sendMessage(str(vm, "debugEntities", new Class<?>[]{String.class}, args[2]));
                    }
                    case "lint" -> {
                        var errs = (java.util.List<?>) call(vm, "debugLint", new Class<?>[]{});
                        sender.sendMessage("VILLAGE-LINT ok=" + (errs.isEmpty() ? 1 : 0) + " errors=" + errs.size());
                        for (Object e : errs) sender.sendMessage("LINT-ERROR " + e);
                    }
                    default -> sender.sendMessage("用法：/uitest village info|count|landmark|protects|trybreak|player|stock|hawker|effects|consume|entities|lint ...");
                }
            } catch (Throwable ex) {
                sender.sendMessage("uitest village 失败：" + ex);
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
                case "revive" -> "openRevive";
                case "guide" -> "openGuide";
                default -> null;
            };
            if (method == null) {
                sender.sendMessage("用法：/uitest dialog main|homes|claims|players|travel|style|tools|misc|revive|guide");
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
        if (args[0].equalsIgnoreCase("mobinfo")) {
            if (args.length < 2) {
                sender.sendMessage("用法：/uitest mobinfo <选择器>");
                return true;
            }
            Entity e = null;
            try {
                for (Entity x : Bukkit.selectEntities(sender, args[1])) { e = x; break; }
            } catch (Exception ex) {
                sender.sendMessage("uitest mobinfo 失败：" + ex);
                return true;
            }
            if (e == null) {
                sender.sendMessage("uitest mobinfo none");
                return true;
            }
            boolean ai = false, goal = false, speed = false, hasPath = false;
            String target = "none";
            if (e instanceof Mob m) {
                ai = m.hasAI();
                LivingEntity tg = m.getTarget();
                if (tg != null) target = tg.getName();
                var jh = Bukkit.getPluginManager().getPlugin("MiniWorld");
                if (jh != null) goal = Bukkit.getMobGoals().hasGoal(m, GoalKey.of(Mob.class, new NamespacedKey(jh, "war_retaliate")));
                hasPath = m.getPathfinder().hasPath();
            }
            if (e instanceof LivingEntity l) {
                PotionEffect eff = l.getPotionEffect(PotionEffectType.SPEED);
                speed = eff != null && eff.getAmplifier() == 1;
            }
            Location loc = e.getLocation();
            sender.sendMessage(String.format(Locale.ROOT,
                    "uitest mobinfo type=%s x=%.2f y=%.2f z=%.2f yaw=%.1f ai=%s target=%s goal=%s speed=%s path=%s",
                    e.getType(), loc.getX(), loc.getY(), loc.getZ(), loc.getYaw(), ai, target, goal, speed, hasPath));
            return true;
        }
        if (args[0].equalsIgnoreCase("mobflags")) {
            if (args.length < 2) {
                sender.sendMessage("用法：/uitest mobflags <选择器>");
                return true;
            }
            Entity e = null;
            try {
                for (Entity x : Bukkit.selectEntities(sender, args[1])) { e = x; break; }
            } catch (Exception ex) {
                sender.sendMessage("uitest mobflags 失败：" + ex);
                return true;
            }
            if (e == null) { sender.sendMessage("uitest mobflags none"); return true; }
            var jh = Bukkit.getPluginManager().getPlugin("MiniWorld");
            var pdc = e.getPersistentDataContainer();
            int siege = 0, tool = 0, militia = 0;
            String home = "-";
            if (jh != null) {
                siege = pdc.getOrDefault(new NamespacedKey(jh, "siege_creeper"), PersistentDataType.BYTE, (byte) 0);
                tool = pdc.getOrDefault(new NamespacedKey(jh, "siege_tool"), PersistentDataType.BYTE, (byte) 0);
                militia = pdc.getOrDefault(new NamespacedKey(jh, "militia"), PersistentDataType.BYTE, (byte) 0);
                String h = pdc.get(new NamespacedKey(jh, "militia_home"), PersistentDataType.STRING);
                if (h != null) home = h;
            }
            double scale = 1.0;
            int fuse = 0;
            String hand = "-", off = "-", head = "-", chest = "-", legs = "-", feet = "-";
            if (e instanceof LivingEntity l) {
                var attr = l.getAttribute(org.bukkit.attribute.Attribute.SCALE);
                if (attr != null) scale = attr.getValue();
                if (l instanceof org.bukkit.entity.Creeper c) fuse = c.getFuseTicks();
                var eq = l.getEquipment();
                if (eq != null) {
                    hand = eq.getItemInMainHand().getType().name();
                    off = eq.getItemInOffHand().getType().name();
                    head = eq.getHelmet().getType().name();
                    chest = eq.getChestplate().getType().name();
                    legs = eq.getLeggings().getType().name();
                    feet = eq.getBoots().getType().name();
                }
            }
            sender.sendMessage(String.format(Locale.ROOT,
                    "uitest mobflags type=%s scale=%.2f fuse=%d hand=%s off=%s head=%s chest=%s legs=%s feet=%s siege=%d tool=%d militia=%d home=%s",
                    e.getType(), scale, fuse, hand, off, head, chest, legs, feet, siege, tool, militia, home));
            return true;
        }
        if (args[0].equalsIgnoreCase("gpinfo")) {
            if (args.length < 2) { sender.sendMessage("用法：/uitest gpinfo <玩家>"); return true; }
            Player p = Bukkit.getPlayerExact(args[1]);
            if (p == null) { sender.sendMessage("玩家不在线：" + args[1]); return true; }
            try {
                Class<?> main = Class.forName("me.ryanhamshire.GriefPrevention.GriefPrevention");
                Object gp = main.getField("instance").get(null);
                var dsField = main.getField("dataStore");
                Object ds = dsField.get(gp);
                Object pd = ds.getClass().getMethod("getPlayerData", java.util.UUID.class).invoke(ds, p.getUniqueId());
                var cls = pd.getClass();
                int remaining = (int) cls.getMethod("getRemainingClaimBlocks").invoke(pd);
                int accrued = (int) cls.getMethod("getAccruedClaimBlocks").invoke(pd);
                int bonus = (int) cls.getMethod("getBonusClaimBlocks").invoke(pd);
                var claims = (java.util.List<?>) cls.getMethod("getClaims").invoke(pd);
                sender.sendMessage("uitest gpinfo remaining=" + remaining + " accrued=" + accrued + " bonus=" + bonus + " claims=" + claims.size());
            } catch (Throwable ex) {
                sender.sendMessage("uitest gpinfo 失败：" + ex);
            }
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

    private static Object call(Object target, String name, Class<?>[] types, Object... args) throws Exception {
        var m = target.getClass().getDeclaredMethod(name, types);
        m.setAccessible(true);
        return m.invoke(target, args);
    }

    private static String str(Object target, String name, Class<?>[] types, Object... args) throws Exception {
        return String.valueOf(call(target, name, types, args));
    }
}
