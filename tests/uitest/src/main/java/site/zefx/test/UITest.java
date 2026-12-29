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
import org.bukkit.entity.ArmorStand;
import org.bukkit.entity.Entity;
import org.bukkit.entity.EntityType;
import org.bukkit.entity.Item;
import org.bukkit.entity.LivingEntity;
import org.bukkit.entity.Mannequin;
import org.bukkit.entity.Mob;
import org.bukkit.entity.Player;
import org.bukkit.entity.ZombieVillager;
import org.bukkit.event.block.BlockBreakEvent;
import org.bukkit.event.entity.CreatureSpawnEvent;
import org.bukkit.event.entity.EntityDamageEvent;
import org.bukkit.event.entity.EntityExhaustionEvent;
import org.bukkit.event.entity.EntityRegainHealthEvent;
import org.bukkit.damage.DamageSource;
import org.bukkit.damage.DamageType;
import org.bukkit.persistence.PersistentDataType;
import org.bukkit.potion.PotionEffect;
import org.bukkit.potion.PotionEffectType;
import net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer;
import org.bukkit.plugin.java.JavaPlugin;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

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
        sender.sendMessage("用法：/uitest spawn <世界> <生物> <x> <y> <z> | exhaust <玩家> <数值> | weather [世界] | plaguecheck [世界] | mobinfo <选择器> | mobflags <选择器> | militiavisual <选择器|UUID> | itemcount <x> <y> <z> <半径> <物品> | dialog <main|homes|claims|players|travel|style|tools|misc|revive|guide> | vitals <status|set|reset|hunger|sethunger|bottle|nocache|damage|regain|checking|internal> <玩家> ... | tinkers hand|open|givepart|givetool ... | stardew info|open|help|hearts|reset ...");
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
        if (args[0].equalsIgnoreCase("militiavisual")) {
            if (args.length < 2) {
                sender.sendMessage("用法：/uitest militiavisual <选择器|UUID>");
                return true;
            }
            var jh = Bukkit.getPluginManager().getPlugin("MiniWorld");
            NamespacedKey vk = jh == null ? null : new NamespacedKey(jh, "militia_visual");
            UUID owner = null;
            if (args[1].matches("[0-9a-fA-F]{8}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{12}")) {
                try { owner = UUID.fromString(args[1]); } catch (Exception ignored) {}
            }
            if (owner == null) {
                try {
                    for (Entity x : Bukkit.selectEntities(sender, args[1])) { owner = x.getUniqueId(); break; }
                } catch (Exception ex) {
                    sender.sendMessage("uitest militiavisual 失败：" + ex);
                    return true;
                }
            }
            if (owner == null) { sender.sendMessage("uitest militiavisual none"); return true; }
            List<Mannequin> mine = new ArrayList<>();
            int total = 0;
            if (vk != null) {
                for (World w : Bukkit.getWorlds()) {
                    for (Entity en : w.getEntities()) {
                        if (!(en instanceof Mannequin m)) continue;
                        String tag = m.getPersistentDataContainer().get(vk, PersistentDataType.STRING);
                        if (tag == null) continue;
                        total++;
                        if (tag.equals(owner.toString())) mine.add(m);
                    }
                }
            }
            StringBuilder sb = new StringBuilder("uitest militiavisual owner=").append(owner)
                    .append(" count=").append(mine.size()).append(" total=").append(total);
            Entity ov = Bukkit.getEntity(owner);
            if (ov != null) {
                Location l = ov.getLocation();
                sb.append(String.format(Locale.ROOT, " otype=%s ox=%.2f oy=%.2f oz=%.2f oyaw=%.1f oinvisible=%s onameVisible=%s",
                        ov.getType(), l.getX(), l.getY(), l.getZ(), l.getYaw(), ov.isInvisible(), ov.isCustomNameVisible()));
                String ohand = "-", ooff = "-";
                if (ov instanceof LivingEntity le && le.getEquipment() != null) {
                    ohand = le.getEquipment().getItemInMainHand().getType().name();
                    ooff = le.getEquipment().getItemInOffHand().getType().name();
                }
                sb.append(" ohand=").append(ohand).append(" ooff=").append(ooff);
            } else {
                sb.append(" otype=none oinvisible=- onameVisible=- ohand=- ooff=-");
            }
            if (!mine.isEmpty()) {
                Mannequin m = mine.get(0);
                Location l = m.getLocation();
                String hand = "-", off = "-", head = "-", chest = "-", legs = "-", feet = "-";
                var eq = m.getEquipment();
                if (eq != null) {
                    hand = eq.getItemInMainHand().getType().name();
                    off = eq.getItemInOffHand().getType().name();
                    head = eq.getHelmet().getType().name();
                    chest = eq.getChestplate().getType().name();
                    legs = eq.getLeggings().getType().name();
                    feet = eq.getBoots().getType().name();
                }
                String name = m.customName() == null ? "-" : PlainTextComponentSerializer.plainText().serialize(m.customName()).replaceAll("\\s+", "_");
                String desc = m.getDescription() == null ? "-" : PlainTextComponentSerializer.plainText().serialize(m.getDescription()).replaceAll("\\s+", "_");
                if (name.isEmpty()) name = "-";
                if (desc.isEmpty()) desc = "-";
                sb.append(String.format(Locale.ROOT,
                        " vtype=%s x=%.2f y=%.2f z=%.2f yaw=%.1f pitch=%.1f hand=%s off=%s head=%s chest=%s legs=%s feet=%s name=%s desc=%s nameVisible=%s visible=%s collidable=%s silent=%s invuln=%s gravity=%s persistent=%s immovable=%s valid=%s",
                        m.getType(), l.getX(), l.getY(), l.getZ(), l.getYaw(), l.getPitch(),
                        hand, off, head, chest, legs, feet, name, desc,
                        m.isCustomNameVisible(), !m.isInvisible(), m.isCollidable(), m.isSilent(),
                        m.isInvulnerable(), m.hasGravity(), m.isPersistent(), m.isImmovable(), m.isValid()));
                if (ov != null) {
                    Location o = ov.getLocation();
                    double dyaw = Math.abs(((l.getYaw() - o.getYaw()) % 360 + 540) % 360 - 180);
                    sb.append(String.format(Locale.ROOT, " dist=%.3f dyaw=%.1f", l.distance(o), dyaw));
                }
            }
            sender.sendMessage(sb.toString());
            return true;
        }
        if (args[0].equalsIgnoreCase("itemcount")) {
            if (args.length < 6) {
                sender.sendMessage("用法：/uitest itemcount <x> <y> <z> <半径> <物品>");
                return true;
            }
            try {
                World w = worldOf("world");
                if (w == null) { sender.sendMessage("世界不存在"); return true; }
                Location c = new Location(w, Double.parseDouble(args[1]), Double.parseDouble(args[2]), Double.parseDouble(args[3]));
                double r = Double.parseDouble(args[4]);
                org.bukkit.Material mat = org.bukkit.Material.valueOf(args[5].toUpperCase(Locale.ROOT));
                int n = 0;
                for (Entity en : w.getNearbyEntities(c, r, r, r)) {
                    if (!(en instanceof Item it)) continue;
                    if (it.getItemStack().getType() == mat) n++;
                }
                sender.sendMessage("uitest itemcount material=" + mat + " count=" + n);
            } catch (Exception ex) {
                sender.sendMessage("uitest itemcount 失败：" + ex);
            }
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
        if (args[0].equalsIgnoreCase("vitals")) {
            if (args.length < 3) {
                sender.sendMessage("用法：/uitest vitals status|set|reset|hunger|sethunger|bottle|nocache|damage|regain|checking|internal <玩家> ...");
                return true;
            }
            String sub = args[1].toLowerCase(Locale.ROOT);
            Player pl = Bukkit.getPlayerExact(args[2]);
            if (pl == null) {
                sender.sendMessage("玩家不在线：" + args[2]);
                return true;
            }
            try {
                var jh = Bukkit.getPluginManager().getPlugin("MiniWorld");
                if (jh == null) { sender.sendMessage("MiniWorld 未加载"); return true; }
                var vf = jh.getClass().getDeclaredField("vitals");
                vf.setAccessible(true);
                Object vitals = vf.get(jh);
                if (vitals == null) { sender.sendMessage("Vitals 未初始化"); return true; }
                switch (sub) {
                    case "status" -> sender.sendMessage(str(vitals, "debugStatus", new Class<?>[]{Player.class}, pl));
                    case "set" -> {
                        if (args.length < 5) { sender.sendMessage("用法：/uitest vitals set <玩家> <thirst|sanity|awake> <数值>"); return true; }
                        call(vitals, "debugSet", new Class<?>[]{Player.class, String.class, double.class}, pl, args[3], Double.parseDouble(args[4]));
                        sender.sendMessage(str(vitals, "debugStatus", new Class<?>[]{Player.class}, pl));
                    }
                    case "reset" -> {
                        call(vitals, "debugReset", new Class<?>[]{Player.class}, pl);
                        sender.sendMessage(str(vitals, "debugStatus", new Class<?>[]{Player.class}, pl));
                    }
                    case "hunger" -> sender.sendMessage(String.format(Locale.ROOT,
                            "uitest vitals hunger player=%s food=%d saturation=%.3f exhaustion=%.3f",
                            pl.getName(), pl.getFoodLevel(), pl.getSaturation(), pl.getExhaustion()));
                    case "sethunger" -> {
                        if (args.length < 6) { sender.sendMessage("用法：/uitest vitals sethunger <玩家> <food> <saturation> <exhaustion>"); return true; }
                        pl.setFoodLevel(Math.max(0, Math.min(20, Integer.parseInt(args[3]))));
                        pl.setSaturation(Float.parseFloat(args[4]));
                        pl.setExhaustion(Float.parseFloat(args[5]));
                        sender.sendMessage(String.format(Locale.ROOT,
                                "uitest vitals hunger player=%s food=%d saturation=%.3f exhaustion=%.3f",
                                pl.getName(), pl.getFoodLevel(), pl.getSaturation(), pl.getExhaustion()));
                    }
                    case "bottle" -> {
                        org.bukkit.inventory.ItemStack it = new org.bukkit.inventory.ItemStack(org.bukkit.Material.POTION);
                        if (it.getItemMeta() instanceof org.bukkit.inventory.meta.PotionMeta pm) {
                            pm.setBasePotionType(org.bukkit.potion.PotionType.WATER);
                            it.setItemMeta(pm);
                        }
                        pl.getInventory().addItem(it);
                        sender.sendMessage("uitest vitals bottle player=" + pl.getName());
                    }
                    case "nocache" -> {
                        var cf = jh.getClass().getDeclaredField("cache");
                        cf.setAccessible(true);
                        Object cache = cf.get(jh);
                        if (cache instanceof java.util.Map<?, ?> m) m.remove(pl.getUniqueId());
                        sender.sendMessage("uitest vitals nocache player=" + pl.getName());
                    }
                    case "damage" -> {
                        if (args.length < 4) { sender.sendMessage("用法：/uitest vitals damage <玩家> <数值> [normal|cancel|checking|internal]"); return true; }
                        double amount = Double.parseDouble(args[3]);
                        String mode = args.length > 4 ? args[4].toLowerCase(Locale.ROOT) : "normal";
                        if (mode.equals("cancel")) {
                            EntityDamageEvent ev = new EntityDamageEvent(pl, EntityDamageEvent.DamageCause.CUSTOM,
                                    DamageSource.builder(DamageType.GENERIC).build(), amount);
                            ev.setCancelled(true);
                            Bukkit.getPluginManager().callEvent(ev);
                            sender.sendMessage("uitest vitals damage mode=cancel cancelled=" + ev.isCancelled());
                        } else {
                            if (mode.equals("checking")) call(vitals, "debugSetChecking", new Class<?>[]{boolean.class}, true);
                            else if (mode.equals("internal")) call(vitals, "debugSetInternalDamage", new Class<?>[]{boolean.class}, true);
                            try {
                                pl.setNoDamageTicks(0);
                                pl.damage(amount);
                            } finally {
                                if (mode.equals("checking")) call(vitals, "debugSetChecking", new Class<?>[]{boolean.class}, false);
                                else if (mode.equals("internal")) call(vitals, "debugSetInternalDamage", new Class<?>[]{boolean.class}, false);
                            }
                            sender.sendMessage("uitest vitals damage mode=" + mode + " health=" + pl.getHealth());
                        }
                    }
                    case "regain" -> {
                        if (args.length < 5) { sender.sendMessage("用法：/uitest vitals regain <玩家> <REGEN|SATIATED|EATING|MAGIC> <数值>"); return true; }
                        double amount = Double.parseDouble(args[4]);
                        EntityRegainHealthEvent.RegainReason reason = EntityRegainHealthEvent.RegainReason.valueOf(args[3].toUpperCase(Locale.ROOT));
                        EntityRegainHealthEvent ev = new EntityRegainHealthEvent(pl, amount, reason);
                        Bukkit.getPluginManager().callEvent(ev);
                        sender.sendMessage(String.format(Locale.ROOT,
                                "uitest vitals regain reason=%s in=%.3f out=%.3f canceled=%s",
                                reason, amount, ev.getAmount(), ev.isCancelled()));
                    }
                    case "checking" -> {
                        if (args.length < 4) { sender.sendMessage("用法：/uitest vitals checking <玩家> <0|1>"); return true; }
                        call(vitals, "debugSetChecking", new Class<?>[]{boolean.class}, args[3].equals("1"));
                        sender.sendMessage("uitest vitals checking=" + args[3]);
                    }
                    case "internal" -> {
                        if (args.length < 4) { sender.sendMessage("用法：/uitest vitals internal <玩家> <0|1>"); return true; }
                        call(vitals, "debugSetInternalDamage", new Class<?>[]{boolean.class}, args[3].equals("1"));
                        sender.sendMessage("uitest vitals internal=" + args[3]);
                    }
                    default -> sender.sendMessage("用法：/uitest vitals status|set|reset|hunger|sethunger|bottle|nocache|damage|regain|checking|internal <玩家> ...");
                }
            } catch (Throwable ex) {
                sender.sendMessage("uitest vitals 失败：" + ex);
            }
            return true;
        }
        if (args[0].equalsIgnoreCase("tinkers")) {
            try {
                var jh = Bukkit.getPluginManager().getPlugin("MiniWorld");
                if (jh == null) { sender.sendMessage("MiniWorld 未加载"); return true; }
                var tf = jh.getClass().getDeclaredField("toolForge");
                tf.setAccessible(true);
                Object forge = tf.get(jh);
                if (forge == null) { sender.sendMessage("ToolForge 未初始化"); return true; }
                String sub = args.length > 1 ? args[1].toLowerCase(Locale.ROOT) : "";
                switch (sub) {
                    case "hand" -> {
                        Player pl = null;
                        if (args.length > 2) pl = Bukkit.getPlayerExact(args[2]);
                        else if (sender instanceof Player sp) pl = sp;
                        if (pl == null) { sender.sendMessage("玩家不在线"); return true; }
                        sender.sendMessage("uitest tinkers hand " + str(forge, "debugHand", new Class<?>[]{Player.class}, pl));
                    }
                    case "open" -> {
                        if (args.length < 3) { sender.sendMessage("用法：/uitest tinkers open <home|parts|materials|assemble> [玩家]"); return true; }
                        Player pl = null;
                        if (args.length > 3) pl = Bukkit.getPlayerExact(args[3]);
                        else if (sender instanceof Player sp) pl = sp;
                        if (pl == null) { sender.sendMessage("玩家不在线"); return true; }
                        call(forge, "debugOpen", new Class<?>[]{Player.class, String.class}, pl, args[2]);
                        sender.sendMessage("uitest tinkers open " + args[2] + " player=" + pl.getName());
                    }
                    case "givepart" -> {
                        if (args.length < 4) { sender.sendMessage("用法：/uitest tinkers givepart <part> <mat> [玩家]"); return true; }
                        Player pl = null;
                        if (args.length > 4) pl = Bukkit.getPlayerExact(args[4]);
                        else if (sender instanceof Player sp) pl = sp;
                        if (pl == null) { sender.sendMessage("玩家不在线"); return true; }
                        call(forge, "debugGivePart", new Class<?>[]{Player.class, String.class, String.class}, pl, args[2], args[3]);
                        sender.sendMessage("uitest tinkers givepart " + args[2] + " " + args[3] + " player=" + pl.getName());
                    }
                    case "givetool" -> {
                        if (args.length < 6) { sender.sendMessage("用法：/uitest tinkers givetool <tool> <head> <handle> <binding> [玩家]"); return true; }
                        Player pl = null;
                        if (args.length > 6) pl = Bukkit.getPlayerExact(args[6]);
                        else if (sender instanceof Player sp) pl = sp;
                        if (pl == null) { sender.sendMessage("玩家不在线"); return true; }
                        call(forge, "debugGiveTool", new Class<?>[]{Player.class, String.class, String.class, String.class, String.class},
                                pl, args[2], args[3], args[4], args[5]);
                        sender.sendMessage("uitest tinkers givetool " + args[2] + " " + args[3] + "/" + args[4] + "/" + args[5] + " player=" + pl.getName());
                    }
                    default -> sender.sendMessage("用法：/uitest tinkers hand [玩家] | open <home|parts|materials|assemble> [玩家] | givepart <part> <mat> [玩家] | givetool <tool> <head> <handle> <binding> [玩家]");
                }
            } catch (Throwable ex) {
                sender.sendMessage("uitest tinkers 失败：" + ex);
            }
            return true;
        }
        if (args[0].equalsIgnoreCase("stardew")) {
            try {
                var jh = Bukkit.getPluginManager().getPlugin("MiniWorld");
                if (jh == null) { sender.sendMessage("MiniWorld 未加载"); return true; }
                var vh = jh.getClass().getDeclaredField("villageHall");
                vh.setAccessible(true);
                Object hall = vh.get(jh);
                if (hall == null) { sender.sendMessage("VillageHall 未初始化"); return true; }
                String sub = args.length > 1 ? args[1].toLowerCase(Locale.ROOT) : "";
                switch (sub) {
                    case "info" -> {
                        Player pl = args.length > 2 ? Bukkit.getPlayerExact(args[2])
                                : (sender instanceof Player sp ? sp : null);
                        if (pl == null) { sender.sendMessage("玩家不在线"); return true; }
                        sender.sendMessage("uitest stardew info " + str(hall, "debugInfo", new Class<?>[]{Player.class}, pl));
                    }
                    case "open" -> {
                        if (args.length < 3) { sender.sendMessage("用法：/uitest stardew open <home|bundles|ship|help|bundle> [bundleId] [玩家]"); return true; }
                        String page = args[2].toLowerCase(Locale.ROOT);
                        String bundleId = null;
                        String plName = null;
                        if (page.equals("bundle")) {
                            if (args.length < 4) { sender.sendMessage("用法：/uitest stardew open bundle <bundleId> [玩家]"); return true; }
                            bundleId = args[3].toLowerCase(Locale.ROOT);
                            if (args.length > 4) plName = args[4];
                        } else if (args.length > 3) {
                            plName = args[3];
                        }
                        Player pl = plName != null ? Bukkit.getPlayerExact(plName)
                                : (sender instanceof Player sp ? sp : null);
                        if (pl == null) { sender.sendMessage("玩家不在线"); return true; }
                        call(hall, "debugOpen", new Class<?>[]{Player.class, String.class, String.class}, pl, page, bundleId);
                        sender.sendMessage("uitest stardew open " + page + (bundleId == null ? "" : " " + bundleId) + " player=" + pl.getName());
                    }
                    case "help" -> {
                        Player pl = args.length > 2 ? Bukkit.getPlayerExact(args[2])
                                : (sender instanceof Player sp ? sp : null);
                        sender.sendMessage("uitest stardew help " + str(hall, "debugHelp", new Class<?>[]{Player.class}, pl));
                    }
                    case "hearts" -> {
                        if (args.length < 3) { sender.sendMessage("用法：/uitest stardew hearts <0..10> [玩家]"); return true; }
                        Player pl = args.length > 3 ? Bukkit.getPlayerExact(args[3])
                                : (sender instanceof Player sp ? sp : null);
                        if (pl == null) { sender.sendMessage("玩家不在线"); return true; }
                        int n = Integer.parseInt(args[2]);
                        sender.sendMessage("uitest stardew hearts player=" + pl.getName() + " "
                                + str(hall, "debugHearts", new Class<?>[]{Player.class, int.class}, pl, n));
                    }
                    case "reset" -> {
                        Player pl = args.length > 2 ? Bukkit.getPlayerExact(args[2])
                                : (sender instanceof Player sp ? sp : null);
                        if (pl == null) { sender.sendMessage("玩家不在线"); return true; }
                        sender.sendMessage("uitest stardew reset player=" + pl.getName() + " "
                                + str(hall, "debugReset", new Class<?>[]{Player.class}, pl));
                    }
                    default -> sender.sendMessage("用法：/uitest stardew info [玩家] | open <home|bundles|ship|help|bundle> [bundleId] [玩家] | help [玩家] | hearts <0..10> [玩家] | reset [玩家]");
                }
            } catch (Throwable ex) {
                sender.sendMessage("uitest stardew 失败：" + ex);
            }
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
        if (args[0].equalsIgnoreCase("militia")) {
            try {
                var jh = Bukkit.getPluginManager().getPlugin("MiniWorld");
                if (jh == null) { sender.sendMessage("MiniWorld 未加载"); return true; }
                var f = jh.getClass().getDeclaredField("militia");
                f.setAccessible(true);
                Object mm = f.get(jh);
                String sub = args.length > 1 ? args[1].toLowerCase(Locale.ROOT) : "";
                switch (sub) {
                    case "info" -> {
                        if (args.length < 3) { sender.sendMessage("用法：/uitest militia info <选择器|UUID>"); return true; }
                        Entity target = findFirst(sender, args[2]);
                        if (target == null) { sender.sendMessage("uitest militia info none"); return true; }
                        sender.sendMessage("uitest militia info " + str(mm, "debugInfo", new Class<?>[]{UUID.class}, target.getUniqueId()));
                    }
                    case "rclick" -> {
                        if (args.length < 4) { sender.sendMessage("用法：/uitest militia rclick <玩家> <选择器|UUID> [sneak 1]"); return true; }
                        Player pl = Bukkit.getPlayerExact(args[2]);
                        Entity target = findFirst(sender, args[3]);
                        if (pl == null || !(target instanceof LivingEntity)) { sender.sendMessage("玩家或目标不存在"); return true; }
                        Entity clicked = target;
                        String kind = "villager";
                        if (target instanceof org.bukkit.entity.Villager) {
                            NamespacedKey vk = new NamespacedKey(jh, "militia_visual");
                            for (Entity en : target.getWorld().getEntities()) {
                                if (!(en instanceof Mannequin m) || !m.isValid()) continue;
                                String tag = m.getPersistentDataContainer().get(vk, PersistentDataType.STRING);
                                if (target.getUniqueId().toString().equals(tag)) { clicked = m; kind = "mannequin"; break; }
                            }
                        }
                        boolean sneak = args.length > 4 && ("1".equals(args[4]) || "true".equalsIgnoreCase(args[4]));
                        try {
                            pl.setSneaking(sneak);
                            var ev = new org.bukkit.event.player.PlayerInteractAtEntityEvent(pl, clicked,
                                    new org.bukkit.util.Vector(0, 1, 0), org.bukkit.inventory.EquipmentSlot.HAND);
                            Bukkit.getPluginManager().callEvent(ev);
                            String title = pl.getOpenInventory() != null
                                    ? PlainTextComponentSerializer.plainText().serialize(pl.getOpenInventory().title()).replaceAll("\\s+", "_")
                                    : "none";
                            sender.sendMessage("uitest militia rclick target=" + kind + " cancelled=" + (ev.isCancelled() ? 1 : 0) + " window=" + title);
                        } finally {
                            pl.setSneaking(false);
                        }
                    }
                    case "blow" -> {
                        if (args.length < 3) { sender.sendMessage("用法：/uitest militia blow <玩家>"); return true; }
                        Player pl = Bukkit.getPlayerExact(args[2]);
                        if (pl == null) { sender.sendMessage("玩家不在线"); return true; }
                        call(mm, "blowHorn", new Class<?>[]{Player.class}, pl);
                        sender.sendMessage("uitest militia blow done");
                    }
                    case "blowitem" -> {
                        if (args.length < 3) { sender.sendMessage("用法：/uitest militia blowitem <玩家> [off]"); return true; }
                        Player pl = Bukkit.getPlayerExact(args[2]);
                        if (pl == null) { sender.sendMessage("玩家不在线"); return true; }
                        boolean off = args.length > 3 && (args[3].equalsIgnoreCase("off") || args[3].equals("1"));
                        org.bukkit.inventory.ItemStack horn = null;
                        if (off) {
                            org.bukkit.inventory.ItemStack oh = pl.getInventory().getItemInOffHand();
                            if ((boolean) call(mm, "isHorn", new Class<?>[]{org.bukkit.inventory.ItemStack.class}, oh)) horn = oh;
                        }
                        if (horn == null) {
                            if ((boolean) call(mm, "isHorn", new Class<?>[]{org.bukkit.inventory.ItemStack.class}, pl.getInventory().getItemInMainHand()))
                                horn = pl.getInventory().getItemInMainHand();
                            if (horn == null) for (org.bukkit.inventory.ItemStack it : pl.getInventory().getStorageContents()) {
                                if ((boolean) call(mm, "isHorn", new Class<?>[]{org.bukkit.inventory.ItemStack.class}, it)) { horn = it; break; }
                            }
                        }
                        if (horn == null) { sender.sendMessage("uitest militia blowitem nohorn"); return true; }
                        var ev = new org.bukkit.event.player.PlayerInteractEvent(pl, org.bukkit.event.block.Action.RIGHT_CLICK_AIR,
                                horn, null, org.bukkit.block.BlockFace.SELF, off ? org.bukkit.inventory.EquipmentSlot.OFF_HAND : org.bukkit.inventory.EquipmentSlot.HAND);
                        Bukkit.getPluginManager().callEvent(ev);
                        sender.sendMessage("uitest militia blowitem cancelled=" + (ev.isCancelled() ? 1 : 0) + " slot=" + (off ? "off" : "main"));
                    }
                    case "blowblock" -> {
                        if (args.length < 6) { sender.sendMessage("用法：/uitest militia blowblock <玩家> <x> <y> <z>"); return true; }
                        Player pl = Bukkit.getPlayerExact(args[2]);
                        if (pl == null) { sender.sendMessage("玩家不在线"); return true; }
                        org.bukkit.inventory.ItemStack horn = null;
                        if ((boolean) call(mm, "isHorn", new Class<?>[]{org.bukkit.inventory.ItemStack.class}, pl.getInventory().getItemInMainHand()))
                            horn = pl.getInventory().getItemInMainHand();
                        if (horn == null) {
                            org.bukkit.inventory.ItemStack oh = pl.getInventory().getItemInOffHand();
                            if ((boolean) call(mm, "isHorn", new Class<?>[]{org.bukkit.inventory.ItemStack.class}, oh)) horn = oh;
                        }
                        if (horn == null) for (org.bukkit.inventory.ItemStack it : pl.getInventory().getStorageContents()) {
                            if ((boolean) call(mm, "isHorn", new Class<?>[]{org.bukkit.inventory.ItemStack.class}, it)) { horn = it; break; }
                        }
                        if (horn == null) { sender.sendMessage("uitest militia blowblock nohorn"); return true; }
                        Block b = pl.getWorld().getBlockAt(Integer.parseInt(args[3]), Integer.parseInt(args[4]), Integer.parseInt(args[5]));
                        var ev = new org.bukkit.event.player.PlayerInteractEvent(pl, org.bukkit.event.block.Action.RIGHT_CLICK_BLOCK,
                                horn, b, org.bukkit.block.BlockFace.UP, org.bukkit.inventory.EquipmentSlot.HAND);
                        Bukkit.getPluginManager().callEvent(ev);
                        sender.sendMessage("uitest militia blowblock mat=" + b.getType().name() + " cancelled=" + (ev.isCancelled() ? 1 : 0));
                    }
                    default -> sender.sendMessage("用法：/uitest militia info|rclick|blow ...");
                }
            } catch (Throwable ex) {
                sender.sendMessage("uitest militia 失败：" + ex);
            }
            return true;
        }
        if (args[0].equalsIgnoreCase("rumor")) {
            try {
                var jh = Bukkit.getPluginManager().getPlugin("MiniWorld");
                if (jh == null) { sender.sendMessage("MiniWorld 未加载"); return true; }
                var f = jh.getClass().getDeclaredField("rumors");
                f.setAccessible(true);
                Object rm = f.get(jh);
                if (rm == null) { sender.sendMessage("RUMOR missing=1"); return true; }
                String sub = args.length > 1 ? args[1].toLowerCase(Locale.ROOT) : "";
                switch (sub) {
                    case "info" -> sender.sendMessage("uitest rumor info " + str(rm, "debugSummary", new Class<?>[]{}));
                    case "camp" -> {
                        if (args.length < 3) { sender.sendMessage("用法：/uitest rumor camp <id>"); return true; }
                        sender.sendMessage("uitest rumor camp " + str(rm, "debugCamp", new Class<?>[]{String.class}, args[2]));
                    }
                    case "loot" -> {
                        if (args.length < 3) { sender.sendMessage("用法：/uitest rumor loot <id>"); return true; }
                        sender.sendMessage("uitest rumor loot " + str(rm, "debugLoot", new Class<?>[]{String.class}, args[2]));
                    }
                    case "open" -> {
                        if (args.length < 4) { sender.sendMessage("用法：/uitest rumor open <玩家> <id>"); return true; }
                        Player pl = Bukkit.getPlayerExact(args[2]);
                        if (pl == null) { sender.sendMessage("玩家不在线"); return true; }
                        boolean ok = (boolean) call(rm, "debugOpenChest", new Class<?>[]{Player.class, String.class}, pl, args[3]);
                        sender.sendMessage("uitest rumor open ok=" + (ok ? 1 : 0));
                    }
                    case "usenote" -> {
                        if (args.length < 3) { sender.sendMessage("用法：/uitest rumor usenote <玩家>"); return true; }
                        Player pl = Bukkit.getPlayerExact(args[2]);
                        if (pl == null) { sender.sendMessage("玩家不在线"); return true; }
                        call(rm, "readNote", new Class<?>[]{Player.class}, pl);
                        sender.sendMessage("uitest rumor usenote done");
                    }
                    case "tick" -> sender.sendMessage("uitest rumor tick " + str(rm, "debugScheduledRun", new Class<?>[]{boolean.class}, true));
                    case "notecamp" -> {
                        if (args.length < 3) { sender.sendMessage("用法：/uitest rumor notecamp <玩家>"); return true; }
                        Player pl = Bukkit.getPlayerExact(args[2]);
                        sender.sendMessage("uitest rumor notecamp " + str(rm, "debugHeldNoteCamp", new Class<?>[]{Player.class}, pl));
                    }
                    case "notepdc" -> {
                        if (args.length < 3) { sender.sendMessage("用法：/uitest rumor notepdc <玩家>"); return true; }
                        Player pl = Bukkit.getPlayerExact(args[2]);
                        sender.sendMessage("uitest rumor notepdc " + str(rm, "debugNotePdc", new Class<?>[]{Player.class}, pl));
                    }
                    case "age" -> {
                        if (args.length < 4) { sender.sendMessage("用法：/uitest rumor age <id> <days>"); return true; }
                        boolean ok = (boolean) call(rm, "debugAgeCamp", new Class<?>[]{String.class, int.class}, args[2], Integer.parseInt(args[3]));
                        sender.sendMessage("uitest rumor age ok=" + (ok ? 1 : 0));
                    }
                    case "prune" -> sender.sendMessage("uitest rumor prune " + str(rm, "debugPrune", new Class<?>[]{}));
                    case "openbarrel" -> {
                        if (args.length < 4) { sender.sendMessage("用法：/uitest rumor openbarrel <玩家> <id>"); return true; }
                        Player pl = Bukkit.getPlayerExact(args[2]);
                        if (pl == null) { sender.sendMessage("玩家不在线"); return true; }
                        boolean ok = (boolean) call(rm, "debugOpenBarrel", new Class<?>[]{Player.class, String.class}, pl, args[3]);
                        sender.sendMessage("uitest rumor openbarrel ok=" + (ok ? 1 : 0));
                    }
                    case "noteblock" -> {
                        if (args.length < 6) { sender.sendMessage("用法：/uitest rumor noteblock <玩家> <x> <y> <z> [off]"); return true; }
                        Player pl = Bukkit.getPlayerExact(args[2]);
                        if (pl == null) { sender.sendMessage("玩家不在线"); return true; }
                        boolean off = args.length > 6 && (args[6].equalsIgnoreCase("off") || args[6].equals("1"));
                        org.bukkit.inventory.ItemStack note = null;
                        if (off) {
                            org.bukkit.inventory.ItemStack oh = pl.getInventory().getItemInOffHand();
                            if ((boolean) call(rm, "isNote", new Class<?>[]{org.bukkit.inventory.ItemStack.class}, oh)) note = oh;
                        } else {
                            if ((boolean) call(rm, "isNote", new Class<?>[]{org.bukkit.inventory.ItemStack.class}, pl.getInventory().getItemInMainHand()))
                                note = pl.getInventory().getItemInMainHand();
                            if (note == null) for (org.bukkit.inventory.ItemStack it : pl.getInventory().getStorageContents()) {
                                if ((boolean) call(rm, "isNote", new Class<?>[]{org.bukkit.inventory.ItemStack.class}, it)) { note = it; break; }
                            }
                            if (note == null) {
                                org.bukkit.inventory.ItemStack oh = pl.getInventory().getItemInOffHand();
                                if ((boolean) call(rm, "isNote", new Class<?>[]{org.bukkit.inventory.ItemStack.class}, oh)) note = oh;
                            }
                        }
                        if (note == null) { sender.sendMessage("uitest rumor noteblock nonote"); return true; }
                        Block b = pl.getWorld().getBlockAt(Integer.parseInt(args[3]), Integer.parseInt(args[4]), Integer.parseInt(args[5]));
                        var ev = new org.bukkit.event.player.PlayerInteractEvent(pl, org.bukkit.event.block.Action.RIGHT_CLICK_BLOCK,
                                note, b, org.bukkit.block.BlockFace.UP, off ? org.bukkit.inventory.EquipmentSlot.OFF_HAND : org.bukkit.inventory.EquipmentSlot.HAND);
                        Bukkit.getPluginManager().callEvent(ev);
                        sender.sendMessage("uitest rumor noteblock mat=" + b.getType().name() + " cancelled=" + (ev.isCancelled() ? 1 : 0));
                    }
                    default -> sender.sendMessage("用法：/uitest rumor info|camp|loot|open|usenote|tick ...");
                }
            } catch (Throwable ex) {
                sender.sendMessage("uitest rumor 失败：" + ex);
            }
            return true;
        }
        if (args[0].equalsIgnoreCase("inv")) {
            Player pl = Bukkit.getPlayerExact(args.length > 1 ? args[1] : "");
            if (pl == null) { sender.sendMessage("uitest inv none"); return true; }
            StringBuilder sb = new StringBuilder("uitest inv");
            int n = 0;
            for (int i = 0; i < pl.getInventory().getSize(); i++) {
                org.bukkit.inventory.ItemStack it = pl.getInventory().getItem(i);
                if (it == null || it.getType().isAir()) continue;
                String name = it.getType().name();
                String lore = "";
                org.bukkit.inventory.meta.ItemMeta meta = it.getItemMeta();
                if (meta != null) {
                    net.kyori.adventure.text.Component comp = meta.customName() != null ? meta.customName()
                            : (meta.hasDisplayName() ? meta.displayName() : null);
                    if (comp != null) name = PlainTextComponentSerializer.plainText().serialize(comp);
                    if (meta.lore() != null) {
                        StringBuilder lb = new StringBuilder();
                        for (net.kyori.adventure.text.Component lc : meta.lore()) {
                            if (lb.length() > 0) lb.append(" / ");
                            lb.append(PlainTextComponentSerializer.plainText().serialize(lc));
                        }
                        lore = lb.toString();
                    }
                }
                n++;
                String b64n = java.util.Base64.getEncoder().encodeToString(name.getBytes(java.nio.charset.StandardCharsets.UTF_8));
                String b64l = java.util.Base64.getEncoder().encodeToString(lore.getBytes(java.nio.charset.StandardCharsets.UTF_8));
                sb.append(' ').append(i).append('#').append(it.getType().name()).append('#').append(it.getAmount()).append('#').append(b64n).append('#').append(b64l);
            }
            sender.sendMessage(sb.toString() + " count=" + n);
            return true;
        }
        usage(sender);
        return true;
    }

    private static Entity findFirst(CommandSender sender, String sel) {
        try {
            UUID u = UUID.fromString(sel);
            return Bukkit.getEntity(u);
        } catch (IllegalArgumentException ignored) {}
        try {
            for (Entity e : Bukkit.selectEntities(sender, sel)) return e;
        } catch (IllegalArgumentException ignored) {}
        return null;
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
