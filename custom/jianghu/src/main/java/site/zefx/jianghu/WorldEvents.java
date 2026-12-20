package site.zefx.jianghu;

import com.destroystokyo.paper.entity.ai.Goal;
import com.destroystokyo.paper.entity.ai.GoalKey;
import com.destroystokyo.paper.entity.ai.GoalType;
import com.destroystokyo.paper.entity.ai.MobGoals;
import net.kyori.adventure.bossbar.BossBar;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import net.kyori.adventure.text.format.TextDecoration;
import net.kyori.adventure.title.Title;
import org.bukkit.Bukkit;
import org.bukkit.Difficulty;
import org.bukkit.GameMode;
import org.bukkit.Location;
import org.bukkit.NamespacedKey;
import org.bukkit.Sound;
import org.bukkit.World;
import org.bukkit.block.Block;
import org.bukkit.command.CommandSender;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.damage.DamageSource;
import org.bukkit.damage.DamageType;
import org.bukkit.entity.ArmorStand;
import org.bukkit.entity.Creeper;
import org.bukkit.entity.Enemy;
import org.bukkit.entity.Entity;
import org.bukkit.entity.EntityType;
import org.bukkit.entity.LivingEntity;
import org.bukkit.entity.Mob;
import org.bukkit.entity.Player;
import org.bukkit.entity.Projectile;
import org.bukkit.entity.ZombieVillager;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.entity.CreatureSpawnEvent;
import org.bukkit.event.entity.EntityDamageByEntityEvent;
import org.bukkit.event.entity.EntityDamageEvent;
import org.bukkit.event.entity.EntityDeathEvent;
import org.bukkit.event.entity.EntityExhaustionEvent;
import org.bukkit.event.entity.EntityResurrectEvent;
import org.bukkit.event.entity.PlayerDeathEvent;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.event.player.PlayerLoginEvent;
import org.bukkit.event.world.EntitiesLoadEvent;
import org.bukkit.persistence.PersistentDataType;
import org.bukkit.potion.PotionEffect;
import org.bukkit.potion.PotionEffectType;
import org.bukkit.util.BoundingBox;
import org.bukkit.util.Vector;

import java.io.File;
import java.io.IOException;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.Files;
import java.nio.file.StandardCopyOption;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.EnumSet;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Random;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/**
 * 主世界世界事件：战争 / 饥荒 / 瘟疫 / 死亡。
 * 事件按游戏内天数（20 分钟 = 1 天）计时：每次持续 10–30 天，事件结束后正常无事件 5–50 天（最多 50 天）；
 * 红月、黑月、死月不会重置无事件日的计时。同一时间只会有一个事件。
 */
final class WorldEvents implements Listener {
    enum Event {
        WAR("war", "战争", NamedTextColor.RED, BossBar.Color.RED),
        FAMINE("famine", "饥荒", NamedTextColor.GOLD, BossBar.Color.YELLOW),
        PLAGUE("plague", "瘟疫", NamedTextColor.GREEN, BossBar.Color.GREEN),
        DEATH("death", "死亡", NamedTextColor.DARK_RED, BossBar.Color.WHITE);

        final String id, name;
        final NamedTextColor textColor;
        final BossBar.Color barColor;

        Event(String id, String name, NamedTextColor textColor, BossBar.Color barColor) {
            this.id = id;
            this.name = name;
            this.textColor = textColor;
            this.barColor = barColor;
        }

        static Event byId(String id) {
            if (id == null) return null;
            for (Event e : values()) if (e.id.equals(id)) return e;
            return null;
        }

        static Event parse(String s) {
            if (s == null) return null;
            return switch (s.trim().toLowerCase(Locale.ROOT)) {
                case "war", "战争" -> WAR;
                case "famine", "饥荒" -> FAMINE;
                case "plague", "瘟疫" -> PLAGUE;
                case "death", "死亡" -> DEATH;
                default -> null;
            };
        }
    }

    private record Rage(UUID mob, UUID player, long expireAt, long nextHit) {}

    private static final Set<EntityType> BOSSES = Set.of(EntityType.ELDER_GUARDIAN, EntityType.WARDEN, EntityType.WITHER, EntityType.ENDER_DRAGON);
    private static final int WEATHER_LOCK = 1_000_000; // 约 41 个游戏日，超过单次事件最长 30 天
    // 原版 Mob.DEFAULT_ATTACK_REACH：空手近战距离，碰撞箱水平外扩这么多再和目标碰撞箱相交
    private static final double MELEE_REACH = Math.sqrt(2.04) - 0.6;

    private final JiangHu plugin;
    private final File file;
    private final Random rnd = new Random();
    private final NamespacedKey spiritOwnerKey;
    private final NamespacedKey plagueKey;
    private final GoalKey<Mob> warGoalKey;

    private final Map<UUID, Rage> rage = new HashMap<>();
    private final Set<UUID> dead = ConcurrentHashMap.newKeySet();
    private final Set<UUID> speedBoosted = ConcurrentHashMap.newKeySet();

    private volatile boolean enabled;
    private volatile String active;       // 事件 id；没有事件为 null
    private volatile long logicalDay;     // 自己的游戏日计数，不受 /time set 把时间调回去的影响
    private volatile long startDay, endDay;
    private volatile long nextEventDay;
    private volatile long clockTicks;      // 正向累计的游戏刻：事件按刻算，半天开启也不会少算近一天
    private volatile long startTick, endTick;
    private volatile int displayRemaining;
    private String lastEvent = "";

    private long lastRawTime, lastRawDay;
    private long nextPlagueRollAt;
    private BossBar bar;
    private boolean weatherHeld;

    // 绝对伤害：记录这次伤害事件有没有被别的插件取消 / 被不死图腾救活
    private boolean absChecking;
    private Player absTarget;
    private EntityDamageEvent absEvent;
    private boolean absResurrected;

    WorldEvents(JiangHu plugin) {
        this.plugin = plugin;
        this.file = new File(plugin.getDataFolder(), "world-events.yml");
        // 和 SpiritManager 用同一个键（miniworld:spirit_owner），精灵伙伴不参与战争事件
        this.spiritOwnerKey = new NamespacedKey(plugin, "spirit_owner");
        this.plagueKey = new NamespacedKey(plugin, "plague_zombie");
        this.warGoalKey = GoalKey.of(Mob.class, new NamespacedKey(plugin, "war_retaliate"));
        load();
        World main = mainWorld();
        lastRawTime = main == null ? 0 : main.getFullTime();
        lastRawDay = lastRawTime / 24000L;
        displayRemaining = active == null ? 0 : remainingDays();
        if (enabled && current() != null && (endTick <= 0 || clockTicks < endTick)) {
            applyWeather(current());
            weatherHeld = true;
            ensureBar(current());
            updateBar(current());
        }
        Bukkit.getScheduler().runTaskTimer(plugin, this::tick, 20L, 20L);
        Bukkit.getScheduler().runTask(plugin, this::enforcePlagueLoaded);
    }

    // ---------- 状态读写 ----------
    private World mainWorld() {
        return Bukkit.getWorlds().isEmpty() ? null : Bukkit.getWorlds().get(0);
    }

    private boolean isMainWorld(World w) {
        World main = mainWorld();
        return main != null && main.equals(w);
    }

    private Event current() {
        return enabled ? Event.byId(active) : null;
    }

    Event activeEvent() {
        return current();
    }

    boolean isEnabled() {
        return enabled;
    }

    boolean isActive(Event ev) {
        return ev != null && current() == ev;
    }

    String activeName() {
        Event ev = current();
        return ev == null ? null : ev.name;
    }

    int remainingDays() {
        Event ev = current();
        if (ev == null) return 0;
        long leftTicks = endTick > 0 ? endTick - clockTicks : (endDay - logicalDay) * 24000L;
        return Math.max(1, (int) Math.ceil(leftTicks / 24000.0));
    }

    long nextEventDays() {
        if (current() != null) return 0;
        return Math.max(0, nextEventDay - logicalDay);
    }

    int eventDuration() {
        if (endTick > 0 && startTick > 0) return (int) Math.max(1, Math.round((endTick - startTick) / 24000.0));
        return (int) Math.max(1, endDay - startDay);
    }

    private void load() {
        enabled = plugin.getConfig().getBoolean("world-events.enabled", true);
        if (!file.exists()) {
            logicalDay = 0;
            clockTicks = 0;
            startTick = endTick = 0;
            nextEventDay = rollGap();
            save();
            return;
        }
        YamlConfiguration y = YamlConfiguration.loadConfiguration(file);
        logicalDay = y.getLong("day", 0);
        clockTicks = y.getLong("clock-ticks", logicalDay * 24000L);
        String a = y.getString("active", "");
        active = Event.byId(a) == null ? null : a;
        startDay = y.getLong("start-day", 0);
        endDay = y.getLong("end-day", 0);
        nextEventDay = y.getLong("next-event-day", 0);
        startTick = y.getLong("start-tick", 0);
        endTick = y.getLong("end-tick", 0);
        if (active != null && endTick <= 0) {
            // 兼容旧格式：旧状态只存整天，按剩余整天折算成刻
            endTick = clockTicks + Math.max(0, endDay - logicalDay) * 24000L;
            startTick = endTick - Math.max(1, endDay - startDay) * 24000L;
        }
        lastEvent = y.getString("last-event", "");
        dead.clear();
        for (String s : y.getStringList("dead")) {
            try {
                dead.add(UUID.fromString(s));
            } catch (IllegalArgumentException ignored) {
            }
        }
        if (active == null && nextEventDay <= 0) {
            nextEventDay = logicalDay + rollGap();
            save();
        }
    }

    void save() {
        try {
            if (!plugin.getDataFolder().exists() && !plugin.getDataFolder().mkdirs()) return;
            YamlConfiguration y = new YamlConfiguration();
            y.set("day", logicalDay);
            y.set("clock-ticks", clockTicks);
            y.set("active", active == null ? "" : active);
            y.set("start-day", startDay);
            y.set("end-day", endDay);
            y.set("next-event-day", nextEventDay);
            y.set("start-tick", startTick);
            y.set("end-tick", endTick);
            y.set("last-event", lastEvent);
            List<String> ids = new ArrayList<>();
            for (UUID u : dead) ids.add(u.toString());
            ids.sort(String::compareTo);
            y.set("dead", ids);
            writeState(y);
        } catch (IOException e) {
            plugin.getLogger().warning("保存世界事件状态失败：" + e.getMessage());
        }
    }

    /** 先写临时文件再原子替换，进程崩溃时不会留下写了一半的 YAML（不含断电） */
    private void writeState(YamlConfiguration y) throws IOException {
        File tmp = new File(file.getParentFile(), file.getName() + ".tmp");
        try {
            y.save(tmp);
            try {
                Files.move(tmp.toPath(), file.toPath(), StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
            } catch (AtomicMoveNotSupportedException e) {
                Files.move(tmp.toPath(), file.toPath(), StandardCopyOption.REPLACE_EXISTING);
            }
        } catch (IOException e) {
            tmp.delete();
            throw e;
        }
    }

    // ---------- 配置数值 ----------
    private double cfgD(String path, double def) {
        return plugin.getConfig().getDouble(path, def);
    }

    private int cfgI(String path, int def) {
        return plugin.getConfig().getInt(path, def);
    }

    private int minDays() {
        return Math.max(1, cfgI("world-events.min-days", 10));
    }

    private int maxDays() {
        return Math.max(minDays(), cfgI("world-events.max-days", 30));
    }

    private int normalMax() {
        // 用户规则：无事件日单次最多 50 天，配置写大了也按 50 算
        return Math.max(1, Math.min(50, cfgI("world-events.normal-max-days", 50)));
    }

    private int normalMin() {
        return Math.max(1, Math.min(normalMax(), cfgI("world-events.normal-min-days", 5)));
    }

    private int rollGap() {
        int lo = normalMin(), hi = normalMax();
        return Math.min(50, lo + (hi > lo ? rnd.nextInt(hi - lo + 1) : 0));
    }

    private int rollDuration() {
        int lo = minDays(), hi = maxDays();
        return lo + (hi > lo ? rnd.nextInt(hi - lo + 1) : 0);
    }

    private Event pickNext() {
        List<Event> all = new ArrayList<>(Arrays.asList(Event.values()));
        Event last = Event.byId(lastEvent);
        if (last != null && all.size() > 1) all.remove(last);
        return all.get(rnd.nextInt(all.size()));
    }

    private String weatherType(Event ev) {
        String def = switch (ev) {
            case PLAGUE -> "rain";
            case DEATH -> "thunder";
            default -> "clear";
        };
        String s = plugin.getConfig().getString("world-events.weather." + ev.id, def);
        if (s == null) s = def;
        s = s.trim().toLowerCase(Locale.ROOT);
        if (!s.equals("clear") && !s.equals("rain") && !s.equals("thunder")) s = def;
        return s;
    }

    String weatherName(Event ev) {
        return switch (weatherType(ev)) {
            case "rain" -> "阴雨";
            case "thunder" -> "雷暴";
            default -> "晴天";
        };
    }

    private static String pct(double v) {
        return Math.round(v * 100) + "%";
    }

    // ---------- 事件说明（菜单和聊天用） ----------
    String rule(Event ev) {
        return String.join(" ", ruleLines(ev));
    }

    List<String> ruleLines(Event ev) {
        switch (ev) {
            case WAR:
                return List.of(
                        "主世界所有生物（含猪、牛、羊、村民）被打会追上去近战还手。",
                        "贴近到约 3 格内才出手，每次 " + Gameplay.fmt(warDamage()) + " 点，间隔至少 " + Gameplay.fmt(warIntervalMs() / 1000.0) + " 秒；追出 " + Gameplay.fmt(warAngerRadius()) + " 格就放弃。",
                        "生物死亡会对击杀者造成 " + Gameplay.fmt(cfgD("world-events.war.death-damage", 4.0)) + " 点绝对伤害（无视护甲和抗性）。",
                        "自然刷新敌对怪约 " + pct(cfgD("world-events.war.creeper-replace-chance", 0.35)) + " 变成苦力怕；天气固定" + weatherName(ev) + "。");
            case FAMINE:
                return List.of(
                        "主世界玩家饱食度消耗速度 ×" + Gameplay.fmt(cfgD("world-events.famine.exhaustion-multiplier", 2.0)) + "。",
                        "每次掉血获得 " + cfgI("world-events.famine.hunger-seconds", 30) + " 秒饥饿 "
                                + Math.max(1, cfgI("world-events.famine.hunger-amplifier", 1) + 1) + " 级效果。",
                        "天气固定" + weatherName(ev) + "。");
            case PLAGUE:
                return List.of(
                        "主世界自然刷新敌对怪约 " + pct(cfgD("world-events.plague.witch-replace-chance", 0.25)) + " 变成女巫。",
                        "每约 " + cfgI("world-events.plague.group-interval-seconds", 90) + " 秒有 "
                                + pct(cfgD("world-events.plague.group-chance", 0.4)) + " 概率在玩家附近刷出 "
                                + cfgI("world-events.plague.group-min", 2) + "–" + cfgI("world-events.plague.group-max", 4)
                                + " 只不怕阳光的僵尸村民（附近最多 " + cfgI("world-events.plague.max-nearby", 12) + " 只）。",
                        "天气固定" + weatherName(ev) + "。");
            case DEATH:
            default:
                return List.of(
                        "全服生效（不限主世界）：每个玩家只有一条命。",
                        "不死图腾等保命道具正常生效；死亡后立刻踢出服务器。",
                        "事件结束前阵亡玩家无法再进服；天气固定" + weatherName(ev) + "。");
        }
    }

    // ---------- 计时 ----------
    private void resetRuntime(World main) {
        active = null;
        startDay = endDay = 0;
        startTick = endTick = 0;
        logicalDay = 0;
        clockTicks = 0;
        nextEventDay = rollGap();
        lastEvent = "";
        dead.clear();
        clearRage();
        clearSpeedBoosts();
        nextPlagueRollAt = 0;
        if (weatherHeld) releaseWeather();
        hideBar();
        if (main != null) {
            lastRawTime = main.getFullTime();
            lastRawDay = lastRawTime / 24000L;
        }
        save();
        plugin.getLogger().info("世界事件状态文件不存在，已重置计时");
    }

    private void tick() {
        if (!enabled) return;
        World main = mainWorld();
        if (!file.exists()) resetRuntime(main); // 测试/管理员删掉状态文件后，内存里的旧计时也一起清掉
        boolean dayChanged = false;
        if (main != null) {
            long raw = main.getFullTime();
            long rawDay = raw / 24000L;
            if (raw > lastRawTime) {
                clockTicks += raw - lastRawTime; // 正向流逝的刻；/time add 也会推进
                long d = rawDay - lastRawDay;
                if (d > 0) {
                    logicalDay += d; // 时间往后跳（自然流逝或 /time add）
                    dayChanged = true;
                }
            } // raw < lastRawTime 是 /time set 把时间调回去了：不给计时倒扣，只重新对齐
            lastRawTime = raw;
            lastRawDay = rawDay;
        }
        Event ev = current();
        if (ev != null && endTick > 0 && clockTicks >= endTick) {
            end(true);
            ev = current();
        }
        if (ev == null && nextEventDay > 0 && logicalDay >= nextEventDay) {
            start(pickNext(), rollDuration(), true);
            ev = current();
        }
        if (dayChanged) save(); // 每过一天落盘一次，崩服最多丢不到一天进度
        if (ev != null) {
            displayRemaining = remainingDays();
            if (bar == null) ensureBar(ev);
            updateBar(ev);
            enforceWeather(ev, main);
            if (ev == Event.WAR) tickRage();
            if (ev == Event.PLAGUE) tickPlague();
        }
    }

    // ---------- 开始 / 结束 ----------
    boolean start(Event ev, int days, boolean announce) {
        if (!enabled || ev == null) return false;
        if (active != null) finishCurrent(false, false, false); // 后面统一落盘一次
        int d = days <= 0 ? rollDuration() : Math.max(1, Math.min(365, days));
        dead.clear();
        clearRage();
        active = ev.id;
        startDay = logicalDay;
        endDay = logicalDay + d;
        startTick = clockTicks;
        endTick = startTick + d * 24000L;
        nextEventDay = 0;
        lastEvent = ev.id;
        displayRemaining = d;
        if (ev == Event.PLAGUE) nextPlagueRollAt = System.currentTimeMillis() + Math.max(1, cfgI("world-events.plague.group-interval-seconds", 90)) * 1000L;
        applyWeather(ev);
        weatherHeld = true;
        bar = null;
        ensureBar(ev);
        updateBar(ev);
        save();
        plugin.getLogger().info("世界事件：开始「" + ev.name + "」，持续 " + d + " 天（结束于第 " + endDay + " 天）");
        if (announce) announceStart(ev, d);
        return true;
    }

    boolean end(boolean announce) {
        if (active == null) return false;
        Event old = Event.byId(active);
        if (old == null) {
            active = null;
            startTick = endTick = 0;
            nextEventDay = logicalDay + rollGap();
            save();
            return false;
        }
        finishCurrent(true, announce, true);
        return true;
    }

    /** 清理当前事件；scheduleNext=true 时按规则排下一场（无事件日 5–50 天） */
    private void finishCurrent(boolean scheduleNext, boolean announce, boolean persist) {
        Event old = Event.byId(active);
        if (old == null) return;
        int releasedDead = 0;
        if (old == Event.DEATH) {
            releasedDead = dead.size();
            dead.clear();
        }
        if (old == Event.PLAGUE) cleanupPlague();
        clearRage();
        clearSpeedBoosts();
        nextPlagueRollAt = 0;
        if (weatherHeld) releaseWeather();
        hideBar();
        active = null;
        startDay = 0;
        endDay = 0;
        startTick = endTick = 0;
        displayRemaining = 0;
        if (scheduleNext) nextEventDay = logicalDay + rollGap();
        else nextEventDay = 0;
        if (persist) save();
        plugin.getLogger().info("世界事件：「" + old.name + "」结束" + (scheduleNext ? "，下一场大约在 " + nextEventDays() + " 天后" : ""));
        if (announce) announceEnd(old, releasedDead);
    }

    private void announceStart(Event ev, int days) {
        String text = "世界事件「" + ev.name + "」降临！" + rule(ev) + " 持续 " + days + " 天（游戏内天数，20 分钟 = 1 天）。";
        Bukkit.broadcast(JiangHu.PREFIX.append(Component.text("世界事件「" + ev.name + "」", ev.textColor, TextDecoration.BOLD))
                .append(Component.text(" 降临！", NamedTextColor.WHITE)));
        Bukkit.broadcast(Component.text("  " + rule(ev) + " 持续 " + days + " 天（游戏内天数，20 分钟 = 1 天）。", NamedTextColor.GRAY));
        for (Player p : Bukkit.getOnlinePlayers()) {
            p.showTitle(Title.title(Component.text(ev.name + "事件", ev.textColor, TextDecoration.BOLD),
                    Component.text(shortHint(ev) + " · 持续 " + days + " 天", NamedTextColor.WHITE),
                    Title.Times.times(Duration.ofMillis(400), Duration.ofSeconds(5), Duration.ofSeconds(1))));
            switch (ev) {
                case WAR -> p.playSound(p.getLocation(), Sound.ENTITY_WITHER_SPAWN, 0.6f, 0.7f);
                case FAMINE -> p.playSound(p.getLocation(), Sound.ENTITY_ENDER_DRAGON_GROWL, 0.5f, 0.8f);
                case PLAGUE -> p.playSound(p.getLocation(), Sound.ENTITY_WITHER_HURT, 0.7f, 0.6f);
                case DEATH -> {
                    p.playSound(p.getLocation(), Sound.ENTITY_WITHER_SPAWN, 0.8f, 0.5f);
                    p.playSound(p.getLocation(), Sound.ENTITY_WARDEN_EMERGE, 0.8f, 0.6f);
                }
            }
        }
        plugin.getLogger().info(text);
    }

    private void announceEnd(Event ev, int releasedDead) {
        long nextDays = nextEventDays();
        Bukkit.broadcast(JiangHu.PREFIX.append(Component.text("世界事件「" + ev.name + "」结束。", ev.textColor, TextDecoration.BOLD))
                .append(Component.text(" 接下来大约 " + nextDays + " 天内不会有新事件。", NamedTextColor.GRAY)));
        if (ev == Event.DEATH && releasedDead > 0)
            Bukkit.broadcast(JiangHu.PREFIX.append(Component.text("阵亡的玩家现在可以重新进服了。", NamedTextColor.GREEN)));
        for (Player p : Bukkit.getOnlinePlayers()) {
            p.showTitle(Title.title(Component.text(ev.name + "事件结束", ev.textColor),
                    Component.text("天气恢复正常，下一场事件大约 " + nextDays + " 天后", NamedTextColor.GRAY),
                    Title.Times.times(Duration.ofMillis(300), Duration.ofSeconds(3), Duration.ofMillis(800))));
            p.playSound(p.getLocation(), Sound.BLOCK_NOTE_BLOCK_PLING, 1f, 1.2f);
        }
    }

    private String shortHint(Event ev) {
        return switch (ev) {
            case WAR -> "所有生物会反击，死时反噬击杀者，苦力怕更多";
            case FAMINE -> "饱食度消耗翻倍，掉血就饥饿";
            case PLAGUE -> "女巫更多，附近刷不怕阳光的僵尸村民";
            case DEATH -> "只有一条命，死后踢出直到事件结束";
        };
    }

    // ---------- 天气固定 ----------
    private void applyWeather(Event ev) {
        World main = mainWorld();
        if (main != null) applyWeather(main, weatherType(ev));
    }

    private void applyWeather(World w, String type) {
        switch (type) {
            case "rain" -> {
                w.setStorm(true);
                w.setThundering(false);
                w.setWeatherDuration(WEATHER_LOCK);
                w.setThunderDuration(0);
                w.setClearWeatherDuration(0);
            }
            case "thunder" -> {
                w.setStorm(true);
                w.setThundering(true);
                w.setWeatherDuration(WEATHER_LOCK);
                w.setThunderDuration(WEATHER_LOCK);
                w.setClearWeatherDuration(0);
            }
            default -> {
                w.setStorm(false);
                w.setThundering(false);
                w.setClearWeatherDuration(WEATHER_LOCK);
                w.setWeatherDuration(0);
                w.setThunderDuration(0);
            }
        }
    }

    private void enforceWeather(Event ev, World main) {
        if (main == null) return;
        String type = weatherType(ev);
        boolean ok = switch (type) {
            case "rain" -> main.hasStorm() && !main.isThundering() && main.getWeatherDuration() > 6000 && main.getClearWeatherDuration() == 0;
            case "thunder" -> main.hasStorm() && main.isThundering() && main.getWeatherDuration() > 6000 && main.getThunderDuration() > 6000;
            default -> !main.hasStorm() && !main.isThundering() && main.getClearWeatherDuration() > 6000;
        };
        if (!ok) applyWeather(main, type);
    }

    private void releaseWeather() {
        weatherHeld = false;
        World main = mainWorld();
        if (main == null) return;
        main.setStorm(false);
        main.setThundering(false);
        main.setWeatherDuration(0);
        main.setThunderDuration(0);
        main.setClearWeatherDuration(0);
    }

    // ---------- Boss 血条 / 进出服提示 ----------
    private void ensureBar(Event ev) {
        if (bar == null) {
            bar = BossBar.bossBar(Component.text(""), 1f, ev.barColor, ev == Event.DEATH ? BossBar.Overlay.NOTCHED_10 : BossBar.Overlay.PROGRESS);
        }
        for (Player p : Bukkit.getOnlinePlayers()) p.showBossBar(bar);
    }

    private void updateBar(Event ev) {
        if (bar == null) return;
        bar.color(ev.barColor);
        bar.name(Component.text(ev.name + "事件 · 还剩 " + remainingDays() + " 天 · " + shortHint(ev), ev.textColor));
        double left = Math.max(0, endTick - clockTicks);
        double total = Math.max(1, endTick - startTick);
        bar.progress((float) Math.max(0f, Math.min(1f, left / total)));
    }

    private void hideBar() {
        if (bar == null) return;
        for (Player p : Bukkit.getOnlinePlayers()) p.hideBossBar(bar);
        bar = null;
    }

    @EventHandler
    public void onJoin(PlayerJoinEvent e) {
        if (!enabled) return;
        Player p = e.getPlayer();
        Event ev = current();
        Bukkit.getScheduler().runTaskLater(plugin, () -> {
            if (!p.isOnline()) return;
            Event now = current();
            if (now != null) {
                if (bar != null) p.showBossBar(bar);
                JiangHu.msg(p, "&e世界事件进行中：&f" + now.name + " &7（还剩 " + remainingDays() + " 天）&7。" + rule(now));
            } else {
                long d = nextEventDays();
                if (d > 0) JiangHu.msg(p, "&7下一场世界事件大约在 &f" + d + " &7天后（菜单里的「世界事件」可以看四个事件的规则）");
            }
        }, ev == null ? 80L : 40L);
    }

    /** 死亡事件阵亡、事件还没到期时，这个玩家现在不能进服（onLogin 和每日复活共用，免得复活系统抢着扣番茄） */
    boolean deathBlocked(UUID u) {
        if (!enabled || !"death".equals(active)) return false;
        if (!dead.contains(u)) return false;
        return !(endTick > 0 && clockTicks >= endTick);
    }

    @EventHandler(priority = EventPriority.HIGHEST)
    public void onLogin(PlayerLoginEvent e) {
        if (!deathBlocked(e.getPlayer().getUniqueId())) return;
        int left = Math.max(1, displayRemaining);
        e.disallow(PlayerLoginEvent.Result.KICK_OTHER, Component.text("[迷你世界] 死亡事件进行中：你已阵亡，事件结束（还剩 "
                + left + " 天）后才能再进服", NamedTextColor.RED));
    }

    // ---------- 战争 ----------
    private Player playerFrom(Entity damager) {
        if (damager instanceof Player p) return p;
        if (damager instanceof Projectile proj && proj.getShooter() instanceof Player p) return p;
        return null;
    }

    private boolean skipWarTarget(LivingEntity l) {
        if (l instanceof Player || l instanceof ArmorStand) return true;
        return l.getPersistentDataContainer().has(spiritOwnerKey, PersistentDataType.STRING);
    }

    private double warDamage() {
        return Math.max(0, cfgD("world-events.war.retaliate-damage", 3.0));
    }

    private long warIntervalMs() {
        return (long) (Math.max(0.2, cfgD("world-events.war.retaliate-interval-seconds", 1.5)) * 1000);
    }

    /** 记仇/追击范围：只限制追多远，和伤害距离无关 */
    private double warAngerRadius() {
        return Math.max(4, cfgD("world-events.war.anger-radius", 20));
    }

    /** 战争事件里被打的普通生物（非敌对怪）：猪牛羊、村民等都靠这个 Goal 用原版寻路追人，贴近了才咬/打 */
    private final class RetaliateGoal implements Goal<Mob> {
        private final Mob mob;
        private long lastRepath;

        RetaliateGoal(Mob mob) {
            this.mob = mob;
        }

        @Override
        public boolean shouldActivate() {
            return rageTarget(mob) != null;
        }

        @Override
        public boolean shouldStayActive() {
            return rageTarget(mob) != null;
        }

        @Override
        public void start() {
            Player p = rageTarget(mob);
            if (p == null) return;
            mob.setTarget(p);
            mob.lookAt(p, 30f, 30f);
            mob.getPathfinder().moveTo(p, 1.0);
            lastRepath = System.currentTimeMillis();
        }

        @Override
        public void stop() {
            mob.getPathfinder().stopPathfinding();
            if (mob.getTarget() instanceof Player) mob.setTarget(null);
        }

        @Override
        public void tick() {
            long now = System.currentTimeMillis();
            Player p = rageTarget(mob);
            Rage r = rage.get(mob.getUniqueId());
            if (p == null || r == null) return;
            if (mob.getTarget() != p) mob.setTarget(p);
            mob.lookAt(p, 30f, 30f);
            boolean reach = inMeleeReach(mob, p);
            // 贴脸时不用重算寻路；没路径也按 500ms 节流重试，避免卡住时每 tick 狂算 A*
            if (!reach && now - lastRepath >= 500) {
                mob.getPathfinder().moveTo(p, 1.0);
                lastRepath = now;
            }
            if (now >= r.nextHit && reach) {
                warStrike(mob, p);
                // 反击过程中生物可能已经死亡/被清理，别把死实体重新写回记仇表
                if (mob.isValid() && !mob.isDead() && rage.containsKey(r.mob)) {
                    rage.put(r.mob, new Rage(r.mob, r.player, r.expireAt, now + warIntervalMs()));
                }
            }
        }

        @Override
        public GoalKey<Mob> getKey() {
            return warGoalKey;
        }

        @Override
        public EnumSet<GoalType> getTypes() {
            return EnumSet.of(GoalType.MOVE, GoalType.LOOK);
        }
    }

    /** 当前该追的玩家；记仇到期、脱战范围外、玩家死亡/创造/旁观/换世界都返回 null（Goal 随之停下） */
    private Player rageTarget(Mob mob) {
        if (!isActive(Event.WAR) || mob instanceof Enemy) return null;
        Rage r = rage.get(mob.getUniqueId());
        if (r == null || r.expireAt <= System.currentTimeMillis()) return null;
        if (!mob.isValid() || mob.isDead() || !mob.hasAI()) return null;
        Player p = Bukkit.getPlayer(r.player);
        if (p == null || !p.isOnline() || p.isDead() || !p.getWorld().equals(mob.getWorld())) return null;
        if (p.getGameMode() == GameMode.CREATIVE || p.getGameMode() == GameMode.SPECTATOR) return null;
        double radius = warAngerRadius();
        return mob.getLocation().distanceSquared(p.getLocation()) <= radius * radius ? p : null;
    }

    /** 和原版 Mob.isWithinMeleeAttackRange 一致：碰撞箱水平外扩后相交，并且有视线 */
    private static boolean inMeleeReach(Mob mob, Player p) {
        BoundingBox box = mob.getBoundingBox().clone().expand(MELEE_REACH, 0, MELEE_REACH);
        return box.overlaps(p.getBoundingBox()) && mob.hasLineOfSight(p);
    }

    /** 可见的近战动作和伤害同一刻发生：转向、挥臂、前扑、叫声，然后才是伤害 */
    private void warStrike(Mob mob, Player p) {
        double dmg = warDamage();
        if (dmg <= 0) return; // 把反击伤害关掉时不做挥手/前扑/叫声等攻击表现
        mob.lookAt(p, 30f, 30f);
        mob.swingMainHand();
        if (mob.isOnGround() && !mob.isInWater()) {
            Vector dir = p.getLocation().toVector().subtract(mob.getLocation().toVector()).setY(0);
            if (dir.lengthSquared() > 1.0E-4) {
                dir.normalize().multiply(0.35);
                mob.setVelocity(new Vector(dir.getX(), 0.18, dir.getZ()));
            }
        }
        Sound snd = mob.getAmbientSound();
        if (snd != null) mob.getWorld().playSound(mob.getLocation(), snd, 0.9f, 0.8f);
        if (p.getNoDamageTicks() > 0) p.setNoDamageTicks(0);
        DamageSource src = DamageSource.builder(DamageType.MOB_ATTACK).withCausingEntity(mob).withDirectEntity(mob).build();
        // MOB_ATTACK 会按难度缩放（困难 ×1.5、简单减半+1）；这里先反推，让配置里的数值就是裸装实际伤害
        double raw = switch (p.getWorld().getDifficulty()) {
            case HARD -> dmg / 1.5;
            case EASY -> dmg <= 2 ? dmg : 2 * (dmg - 1);
            default -> dmg;
        };
        p.damage(raw, src);
    }

    private void attachWarGoal(Mob mob) {
        if (!mob.hasAI() || mob instanceof Enemy) return;
        MobGoals goals = Bukkit.getMobGoals();
        if (goals.hasGoal(mob, warGoalKey)) return;
        goals.addGoal(mob, 0, new RetaliateGoal(mob)); // 优先级 0：盖过动物逃跑的 PanicGoal（优先级 1）
    }

    private void removeRage(UUID mobId) {
        Rage r = rage.remove(mobId);
        removeSpeedBoost(mobId);
        if (r == null) return;
        Entity e = Bukkit.getEntity(mobId);
        // 只清理被动生物挂上的 Goal/寻路/目标；敌对怪的原版 AI 不归战争管，记仇到期或事件结束也不打断它追人
        if (e instanceof Mob mob && !(mob instanceof Enemy)) {
            MobGoals goals = Bukkit.getMobGoals();
            if (goals.hasGoal(mob, warGoalKey)) goals.removeGoal(mob, warGoalKey);
            mob.getPathfinder().stopPathfinding();
            if (mob.getTarget() instanceof Player) mob.setTarget(null);
        }
    }

    private void removeSpeedBoost(UUID mobId) {
        if (!speedBoosted.remove(mobId)) return;
        Entity e = Bukkit.getEntity(mobId);
        if (e instanceof LivingEntity l && l.isValid()) {
            PotionEffect eff = l.getPotionEffect(PotionEffectType.SPEED);
            if (eff != null && eff.getAmplifier() == 1) l.removePotionEffect(PotionEffectType.SPEED);
        }
    }

    private void clearRage() {
        for (UUID u : new ArrayList<>(rage.keySet())) removeRage(u);
        rage.clear();
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onAttack(EntityDamageByEntityEvent e) {
        if (!isActive(Event.WAR)) return;
        if (!(e.getEntity() instanceof LivingEntity victim) || skipWarTarget(victim)) return;
        if (!isMainWorld(victim.getWorld()) || e.getFinalDamage() <= 0) return;
        Player attacker = playerFrom(e.getDamager());
        if (attacker == null || attacker.equals(victim)) return;
        if (!isMainWorld(attacker.getWorld()) || attacker.isDead()) return;
        long now = System.currentTimeMillis();
        long expire = now + (long) (Math.max(1, cfgD("world-events.war.anger-seconds", 30)) * 1000);
        Rage old = rage.get(victim.getUniqueId());
        long next = old != null && old.nextHit > now ? old.nextHit : now + 300;
        rage.put(victim.getUniqueId(), new Rage(victim.getUniqueId(), attacker.getUniqueId(), expire, next));
        if (victim instanceof Mob mob) {
            if (!(victim instanceof Enemy)) attachWarGoal(mob);
            mob.setTarget(attacker);
        }
        if (!(victim instanceof Enemy)) {
            int ticks = (int) Math.min(Integer.MAX_VALUE, Math.max(20, (expire - now) / 50));
            victim.addPotionEffect(new PotionEffect(PotionEffectType.SPEED, ticks, 1, false, false, true), true);
            speedBoosted.add(victim.getUniqueId());
        }
    }

    private void tickRage() {
        if (rage.isEmpty()) {
            if (!speedBoosted.isEmpty()) clearSpeedBoosts(); // 兜底：记仇已空但加速记录残留
            return;
        }
        for (UUID u : new ArrayList<>(speedBoosted))
            if (!rage.containsKey(u)) removeSpeedBoost(u); // 兜底：清掉没有记仇的残留加速
        long now = System.currentTimeMillis();
        double radius = warAngerRadius();
        for (Rage r : new ArrayList<>(rage.values())) {
            if (r.expireAt <= now) { removeRage(r.mob); continue; }
            Entity e = Bukkit.getEntity(r.mob);
            if (!(e instanceof LivingEntity mob) || mob.isDead() || !mob.isValid()) { removeRage(r.mob); continue; }
            Player p = Bukkit.getPlayer(r.player);
            if (p == null || !p.isOnline()) { removeRage(r.mob); continue; }
            if (p.isDead() || !p.getWorld().equals(mob.getWorld())
                    || p.getGameMode() == GameMode.CREATIVE || p.getGameMode() == GameMode.SPECTATOR) continue;
            if (mob instanceof Enemy) {
                if (mob instanceof Mob m && m.getTarget() != p) m.setTarget(p); // 敌对怪本来就自己会打，只保证它锁定攻击者
                continue;
            }
            if (!(mob instanceof Mob m)) continue;
            if (m.getLocation().distanceSquared(p.getLocation()) > radius * radius) continue; // 脱战范围外不追，记仇还在
            attachWarGoal(m);
            if (m.hasAI() && m.getTarget() != p) m.setTarget(p);
        }
    }

    private void clearSpeedBoosts() {
        if (speedBoosted.isEmpty()) return;
        for (UUID u : new ArrayList<>(speedBoosted)) removeSpeedBoost(u);
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void onDeath(EntityDeathEvent e) {
        if (!isActive(Event.WAR)) return;
        LivingEntity victim = e.getEntity();
        if (skipWarTarget(victim) || !isMainWorld(victim.getWorld())) return;
        removeRage(victim.getUniqueId());
        Player killer = victim.getKiller();
        if (killer == null || killer.equals(victim)) return;
        if (!killer.isOnline() || killer.isDead() || !isMainWorld(killer.getWorld())) return;
        double dmg = cfgD("world-events.war.death-damage", 4.0);
        if (dmg <= 0) return;
        Bukkit.getScheduler().runTask(plugin, () -> {
            if (!isActive(Event.WAR)) return;
            if (!killer.isOnline() || killer.isDead() || !isMainWorld(killer.getWorld())) return;
            if (absoluteDamage(killer, dmg) && killer.isOnline() && !killer.isDead())
                killer.sendActionBar(Component.text("斩杀生灵的反噬：-" + Gameplay.fmt(dmg) + " 生命（绝对伤害）", NamedTextColor.RED));
        });
    }

    // ---------- 饥荒 ----------
    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onExhaustion(EntityExhaustionEvent e) {
        if (!isActive(Event.FAMINE)) return;
        if (!(e.getEntity() instanceof Player p) || !isMainWorld(p.getWorld())) return;
        double mult = cfgD("world-events.famine.exhaustion-multiplier", 2.0);
        if (mult <= 0) return;
        if (mult != 1.0) e.setExhaustion((float) (e.getExhaustion() * mult));
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onHurtForFamine(EntityDamageEvent e) {
        if (!isActive(Event.FAMINE)) return;
        if (!(e.getEntity() instanceof Player p) || !isMainWorld(p.getWorld())) return;
        if (e.getFinalDamage() <= 0 || p.isDead() || p.getHealth() <= 0) return;
        double before = p.getHealth();
        Bukkit.getScheduler().runTask(plugin, () -> {
            if (!isActive(Event.FAMINE)) return;
            if (!p.isOnline() || p.isDead() || !isMainWorld(p.getWorld())) return;
            if (p.getHealth() <= 0 || p.getHealth() >= before - 0.001) return;
            int seconds = Math.max(1, cfgI("world-events.famine.hunger-seconds", 30));
            int amp = Math.max(0, cfgI("world-events.famine.hunger-amplifier", 1));
            p.addPotionEffect(new PotionEffect(PotionEffectType.HUNGER, seconds * 20, amp, false, true, true), true);
        });
    }

    // ---------- 瘟疫 ----------
    @EventHandler(priority = EventPriority.LOWEST, ignoreCancelled = true)
    public void onCreatureSpawn(CreatureSpawnEvent e) {
        if (!enabled) return;
        final Event ev = Event.byId(active);
        if (ev != Event.WAR && ev != Event.PLAGUE) return;
        LivingEntity en = e.getEntity();
        if (!isMainWorld(en.getWorld())) return;
        if (e.getSpawnReason() != CreatureSpawnEvent.SpawnReason.NATURAL) return;
        if (!(en instanceof Enemy) || BOSSES.contains(en.getType())) return;
        EntityType type = en.getType();
        EntityType replacement;
        double chance;
        if (ev == Event.WAR) {
            if (type == EntityType.CREEPER) return;
            replacement = EntityType.CREEPER;
            chance = cfgD("world-events.war.creeper-replace-chance", 0.35);
        } else {
            if (type == EntityType.WITCH) return;
            replacement = EntityType.WITCH;
            chance = cfgD("world-events.plague.witch-replace-chance", 0.25);
        }
        if (chance <= 0) return;
        if (chance < 1 && rnd.nextDouble() >= chance) return;
        e.setCancelled(true);
        Location at = en.getLocation().clone();
        World w = at.getWorld();
        Bukkit.getScheduler().runTask(plugin, () -> {
            if (!isActive(ev)) return; // 事件刚好结束/切换就不再补刷
            if (!w.isChunkLoaded(at.getBlockX() >> 4, at.getBlockZ() >> 4)) return;
            try {
                w.spawnEntity(at, replacement, CreatureSpawnEvent.SpawnReason.NATURAL);
            } catch (Exception ex) {
                plugin.getLogger().warning("世界事件替换刷怪失败：" + ex.getMessage());
            }
        });
    }

    private void tickPlague() {
        long now = System.currentTimeMillis();
        long interval = Math.max(1, cfgI("world-events.plague.group-interval-seconds", 90)) * 1000L;
        if (nextPlagueRollAt <= 0) {
            nextPlagueRollAt = now + interval;
            return;
        }
        if (now < nextPlagueRollAt) return;
        nextPlagueRollAt = now + interval;
        double chance = cfgD("world-events.plague.group-chance", 0.4);
        if (chance <= 0) return;
        for (Player p : Bukkit.getOnlinePlayers()) {
            if (!isMainWorld(p.getWorld()) || p.isDead() || p.getGameMode() == GameMode.CREATIVE || p.getGameMode() == GameMode.SPECTATOR) continue;
            if (chance < 1 && rnd.nextDouble() >= chance) continue;
            spawnPlagueGroup(p);
        }
    }

    private int spawnPlagueGroup(Player p) {
        int maxNearby = Math.max(1, cfgI("world-events.plague.max-nearby", 12));
        int nearby = 0;
        for (Entity e : p.getNearbyEntities(32, 32, 32)) {
            if (e instanceof ZombieVillager && e.getPersistentDataContainer().has(plagueKey, PersistentDataType.BYTE)) nearby++;
        }
        int room = maxNearby - nearby;
        if (room <= 0) return 0;
        int lo = Math.max(1, cfgI("world-events.plague.group-min", 2));
        int hi = Math.max(lo, cfgI("world-events.plague.group-max", 4));
        int want = lo + (hi > lo ? rnd.nextInt(hi - lo + 1) : 0);
        int n = Math.min(want, room);
        double r = Math.max(4, cfgD("world-events.plague.group-radius", 16));
        int spawned = 0;
        for (int i = 0; i < n; i++) {
            Location at = findSpot(p, r);
            if (at == null) continue;
            try {
                Entity ent = p.getWorld().spawnEntity(at, EntityType.ZOMBIE_VILLAGER, CreatureSpawnEvent.SpawnReason.CUSTOM);
                if (!(ent instanceof ZombieVillager zv)) continue;
                zv.setShouldBurnInDay(false);
                zv.setPersistent(true);
                zv.getPersistentDataContainer().set(plagueKey, PersistentDataType.BYTE, (byte) 1);
                zv.setTarget(p);
                spawned++;
            } catch (Exception ex) {
                plugin.getLogger().warning("世界事件生成僵尸村民失败：" + ex.getMessage());
            }
        }
        if (spawned > 0) {
            JiangHu.msg(p, "&2[瘟疫] &7附近出现了 &f" + spawned + " &7只不怕阳光的僵尸村民！");
            p.playSound(p.getLocation(), Sound.ENTITY_ZOMBIE_VILLAGER_AMBIENT, 1f, 0.8f);
        }
        return spawned;
    }

    private Location findSpot(Player p, double r) {
        World w = p.getWorld();
        double min = Math.min(6, r * 0.5);
        for (int i = 0; i < 24; i++) {
            double ang = rnd.nextDouble() * Math.PI * 2;
            double dist = min + rnd.nextDouble() * (r - min);
            int bx = p.getLocation().getBlockX() + (int) Math.round(Math.cos(ang) * dist);
            int bz = p.getLocation().getBlockZ() + (int) Math.round(Math.sin(ang) * dist);
            if (!w.isChunkLoaded(bx >> 4, bz >> 4)) continue;
            int top = w.getHighestBlockYAt(bx, bz);
            int baseY = Math.abs(top - p.getLocation().getBlockY()) <= 16 ? top + 1 : p.getLocation().getBlockY() + 2;
            for (int dy = 0; dy <= 8; dy++) {
                int y = baseY - dy;
                if (y <= w.getMinHeight() || y >= w.getMaxHeight() - 1) continue;
                Block below = w.getBlockAt(bx, y - 1, bz);
                Block feet = w.getBlockAt(bx, y, bz);
                Block head = w.getBlockAt(bx, y + 1, bz);
                if (below.isSolid() && !below.isLiquid() && feet.isPassable() && head.isPassable()
                        && !feet.isLiquid() && !head.isLiquid())
                    return new Location(w, bx + 0.5, y, bz + 0.5, rnd.nextFloat() * 360f, 0f);
            }
        }
        return null;
    }

    /** 瘟疫事件中途重启后，已经刷出来的事件僵尸村民要保持不怕太阳；事件已经结束时把残留的清掉 */
    private void enforcePlagueLoaded() {
        boolean plague = isActive(Event.PLAGUE);
        for (World w : Bukkit.getWorlds()) {
            for (LivingEntity l : w.getLivingEntities()) {
                if (!l.getPersistentDataContainer().has(plagueKey, PersistentDataType.BYTE)) continue;
                if (plague && l instanceof ZombieVillager zv) zv.setShouldBurnInDay(false);
                else if (!plague) l.remove();
            }
        }
    }

    @EventHandler
    public void onEntitiesLoad(EntitiesLoadEvent e) {
        boolean plague = isActive(Event.PLAGUE);
        for (Entity en : e.getEntities()) {
            if (!en.getPersistentDataContainer().has(plagueKey, PersistentDataType.BYTE)) continue;
            if (plague && en instanceof ZombieVillager zv) zv.setShouldBurnInDay(false);
            else if (!plague) en.remove();
        }
    }

    private void cleanupPlague() {
        for (World w : Bukkit.getWorlds()) {
            for (LivingEntity l : w.getLivingEntities()) {
                if (!l.getPersistentDataContainer().has(plagueKey, PersistentDataType.BYTE)) continue;
                w.spawnParticle(org.bukkit.Particle.LARGE_SMOKE, l.getLocation().add(0, 1, 0), 20, 0.4, 0.8, 0.4, 0.02);
                l.remove();
            }
        }
    }

    // ---------- 死亡（全服） ----------
    @EventHandler(priority = EventPriority.MONITOR)
    public void onPlayerDeath(PlayerDeathEvent e) {
        if (!isActive(Event.DEATH)) return;
        Player p = e.getEntity();
        if (!dead.add(p.getUniqueId())) return;
        save();
        int left = Math.max(1, displayRemaining);
        plugin.getLogger().info("世界事件「死亡」：" + p.getName() + " 阵亡，事件结束前不能再进服");
        Bukkit.getScheduler().runTask(plugin, () -> {
            if (!p.isOnline() || !isActive(Event.DEATH) || !dead.contains(p.getUniqueId())) return;
            p.kick(Component.text("[迷你世界] 死亡事件期间你已阵亡，事件结束后才能再进服（还剩 " + left + " 天）", NamedTextColor.RED));
        });
    }

    // ---------- 绝对伤害（无视护甲、抗性和保护附魔；图腾/保命道具照常生效） ----------
    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onResurrect(EntityResurrectEvent e) {
        if (absChecking && e.getEntity().equals(absTarget)) absResurrected = true;
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void onDamageMonitor(EntityDamageEvent e) {
        if (absChecking && absTarget != null && e.getEntity().equals(absTarget)) absEvent = e;
    }

    /** 造成绝对伤害；返回是否真的扣了血/打出了致命伤（被幽灵外套挡下、图腾救活、创造/旁观返回 false） */
    private boolean absoluteDamage(Player p, double dmg) {
        if (!(dmg > 0) || p == null || p.isDead() || !p.isOnline()) return false;
        GameMode gm = p.getGameMode();
        if (gm == GameMode.CREATIVE || gm == GameMode.SPECTATOR) return false;
        double before = p.getHealth();
        if (before <= 0) return false;
        p.setNoDamageTicks(0);
        absChecking = true;
        absTarget = p;
        absEvent = null;
        absResurrected = false;
        PotionEffect savedResistance = p.getPotionEffect(PotionEffectType.RESISTANCE);
        try {
            p.damage(dmg, DamageSource.builder(DamageType.GENERIC).build());
            if (absEvent == null || absEvent.isCancelled() || absResurrected) return false; // 被幽灵外套等挡下，或被图腾救活
            if (p.isDead() || p.getHealth() <= 0) return true;
            double target = before - dmg;
            if (target <= 0) {
                // 致命的一击：先临时拿掉抗性 V（100% 减伤会把 GENERIC 伤害也清零），打出真正的死亡走图腾/死亡流程
                absEvent = null;
                absResurrected = false;
                p.removePotionEffect(PotionEffectType.RESISTANCE);
                p.setNoDamageTicks(0);
                p.damage(100000.0, DamageSource.builder(DamageType.GENERIC).build());
                if (absEvent == null || absEvent.isCancelled() || absResurrected) return false;
                return p.isDead() || p.getHealth() <= 0;
            }
            if (p.getHealth() > target) {
                p.setHealth(target); // 补掉抗性/保护附魔减免的部分
                return true;
            }
            return p.getHealth() < before;
        } finally {
            absChecking = false;
            absTarget = null;
            absEvent = null;
            absResurrected = false;
            if (savedResistance != null && p.isOnline() && !p.isDead() && !p.hasPotionEffect(PotionEffectType.RESISTANCE))
                p.addPotionEffect(savedResistance, true);
        }
    }

    // ---------- 管理员命令 / 菜单 ----------
    boolean command(CommandSender sender, String[] args) {
        // args[0] 是 event / 事件
        String sub = args.length > 1 ? args[1].toLowerCase(Locale.ROOT) : "status";
        boolean console = !(sender instanceof Player);
        if (!console && !AdminMode.active((Player) sender)) {
            JiangHu.msg(sender, "&c只有管理员能用");
            return true;
        }
        switch (sub) {
            case "status", "状态" -> {
                status(sender);
                return true;
            }
            case "end", "stop", "结束" -> {
                if (end(true)) JiangHu.msg(sender, "&a已结束当前世界事件");
                else JiangHu.msg(sender, "&7当前没有进行中的世界事件");
                return true;
            }
            default -> {
                Event ev = Event.parse(sub);
                if (ev == null) {
                    help(sender);
                    return true;
                }
                if (!enabled) {
                    JiangHu.msg(sender, "&c世界事件已关闭（world-events.enabled=false）");
                    return true;
                }
                int days = 0;
                if (args.length > 2) {
                    try {
                        days = Integer.parseInt(args[2]);
                    } catch (NumberFormatException ex) {
                        JiangHu.msg(sender, "&c天数必须是数字，例如 /jh event war 15");
                        return true;
                    }
                    if (days <= 0 || days > 365) {
                        JiangHu.msg(sender, "&c天数要在 1–365 之间（不填就随机 10–30 天）");
                        return true;
                    }
                }
                if (start(ev, days, true)) {
                    Event cur = current();
                    JiangHu.msg(sender, "&a已开启世界事件「" + ev.name + "」，持续 " + eventDuration() + " 天（还剩 " + remainingDays() + " 天）");
                } else {
                    JiangHu.msg(sender, "&c世界事件没能开启（world-events.enabled=false）");
                }
                return true;
            }
        }
    }

    void status(CommandSender sender) {
        if (!enabled) {
            JiangHu.msg(sender, "&7世界事件已关闭（world-events.enabled=false）");
            return;
        }
        Event ev = current();
        if (ev != null) {
            JiangHu.msg(sender, "&e当前世界事件：&f" + ev.name + " &7（还剩 " + remainingDays() + " 天，共 " + eventDuration() + " 天）");
            JiangHu.msg(sender, "&7" + rule(ev));
        } else {
            JiangHu.msg(sender, "&7当前没有世界事件。下一场大约 &f" + nextEventDays() + " &7天后（无事件日最多 50 天；红月/黑月/死月不会重置这个计时）");
            JiangHu.msg(sender, "&7事件持续 10–30 天，四个事件：战争、饥荒、瘟疫、死亡。用 /jh event <事件> [天数] 或菜单开启");
        }
    }

    void help(CommandSender sender) {
        JiangHu.msg(sender, "&e/jh event &7查看当前事件和倒计时");
        JiangHu.msg(sender, "&e/jh event war|famine|plague|death [天数] &7开启事件（不填天数随机 10–30 天）");
        JiangHu.msg(sender, "&e/jh event end &7立刻结束当前事件（控制台也能用）");
    }

    List<String> tab(String[] args) {
        if (args.length == 2) return List.of("status", "war", "famine", "plague", "death", "end");
        return List.of();
    }

    void shutdown() {
        save();
        clearRage();
        clearSpeedBoosts();
        if (weatherHeld) releaseWeather();
        hideBar();
    }
}
