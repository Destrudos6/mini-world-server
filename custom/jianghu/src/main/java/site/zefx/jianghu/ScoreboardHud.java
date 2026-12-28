package site.zefx.jianghu;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import io.papermc.paper.scoreboard.numbers.NumberFormat;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import org.bukkit.Bukkit;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.scoreboard.Criteria;
import org.bukkit.scoreboard.DisplaySlot;
import org.bukkit.scoreboard.Objective;
import org.bukkit.scoreboard.RenderType;
import org.bukkit.scoreboard.Score;
import org.bukkit.scoreboard.Scoreboard;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import java.util.logging.Level;

/** 屏幕右侧记分板：把境界、专注、金币、月相、世界事件等常驻信息直接显示在游戏画面上。 */
final class ScoreboardHud implements Listener {
    private static final String OBJECTIVE = "miniworld_hud";
    private static final int TOP_SCORE = 100;
    private static final long ERROR_LOG_INTERVAL_MS = 60_000L;

    // 固定的前缀和固定行只建一次，避免每秒每玩家重复创建 Component
    private static final Component L_RANK = Component.text("境界 ", NamedTextColor.WHITE);
    private static final Component L_HOURS = Component.text("累计专注 ", NamedTextColor.WHITE);
    private static final Component L_COINS = Component.text("金币 ", NamedTextColor.WHITE);
    private static final Component L_TODAY = Component.text("今日专注 ", NamedTextColor.WHITE);
    private static final Component L_STREAK = Component.text("连续专注 ", NamedTextColor.WHITE);
    private static final Component L_REVIVE = Component.text("今日复活 ", NamedTextColor.WHITE);
    private static final Component L_TIMER = Component.text("番茄钟 ", NamedTextColor.AQUA);
    private static final Component L_NEXT = Component.text("下一境界 ", NamedTextColor.WHITE);
    private static final Component L_EVENT = Component.text("世界事件 ", NamedTextColor.WHITE);
    private static final Component EVENT_OFF = L_EVENT.append(Component.text("已关闭", NamedTextColor.WHITE));
    private static final Component MOON_NORMAL = Component.text("月相 ", NamedTextColor.WHITE)
            .append(Component.text("正常", NamedTextColor.GREEN));
    private static final Component MOON_BLOOD = Component.text("月相 ", NamedTextColor.WHITE)
            .append(Component.text("血月", NamedTextColor.RED));
    private static final Component MOON_BLACK = Component.text("月相 ", NamedTextColor.WHITE)
            .append(Component.text("黑月", NamedTextColor.LIGHT_PURPLE));
    private static final Component MOON_DEATH = Component.text("月相 ", NamedTextColor.WHITE)
            .append(Component.text("死月", NamedTextColor.DARK_GRAY));

    private final JiangHu plugin;
    private final boolean enabled;
    private final Map<UUID, Board> boards = new HashMap<>();
    // 键含等级和境界的配色/名字：/api/config 异步加载或更新后自动换新，不会缓存空名字
    private final Map<String, Component> rankLines = new HashMap<>();
    private final Map<String, Long> errorLoggedAt = new HashMap<>();

    private static final class Board {
        final Scoreboard scoreboard;
        final Objective objective;
        final List<Component> lines = new ArrayList<>();

        Board(Scoreboard scoreboard, Objective objective) {
            this.scoreboard = scoreboard;
            this.objective = objective;
        }
    }

    ScoreboardHud(JiangHu plugin) {
        this.plugin = plugin;
        this.enabled = plugin.getConfig().getBoolean("hud.enabled", true);
        if (enabled) Bukkit.getScheduler().runTaskTimer(plugin, this::tickAll, 20L, 20L);
    }

    private Board board(Player p) {
        Board b = boards.get(p.getUniqueId());
        if (b != null) return b;
        Scoreboard sb = Bukkit.getScoreboardManager().getNewScoreboard();
        Objective obj = sb.registerNewObjective(OBJECTIVE, Criteria.DUMMY, JiangHu.LEGACY.deserialize("&b&l迷你世界"), RenderType.INTEGER);
        obj.setDisplaySlot(DisplaySlot.SIDEBAR);
        obj.numberFormat(NumberFormat.blank());
        b = new Board(sb, obj);
        boards.put(p.getUniqueId(), b);
        p.setScoreboard(sb);
        return b;
    }

    void tickAll() {
        if (!enabled) return;
        for (Player p : Bukkit.getOnlinePlayers()) refresh(p);
    }

    /** 单个玩家刷新失败只记限频日志，不影响其他玩家，也不让异常冒到调度任务 / 网页同步流程里 */
    private void refresh(Player p) {
        try {
            tick(p);
        } catch (Throwable ex) {
            long now = System.currentTimeMillis();
            String key = p.getUniqueId() + "|" + ex.getClass().getName() + "|" + ex.getMessage();
            errorLoggedAt.entrySet().removeIf(e -> now - e.getValue() >= ERROR_LOG_INTERVAL_MS);
            if (errorLoggedAt.putIfAbsent(key, now) != null) return;
            plugin.getLogger().log(Level.WARNING, "刷新记分板 HUD 失败（" + p.getName() + "）", ex);
        }
    }

    void tick(Player p) {
        if (!enabled) return;
        List<Component> next = lines(p);
        Board b = board(p);
        if (p.getScoreboard() != b.scoreboard) p.setScoreboard(b.scoreboard);
        int oldSize = b.lines.size();
        for (int i = 0; i < next.size(); i++) {
            Component line = next.get(i);
            if (i >= oldSize || !line.equals(b.lines.get(i))) {
                Score sc = b.objective.getScore("hud_" + i);
                sc.setScore(TOP_SCORE - i);
                sc.customName(line);
            }
        }
        for (int i = next.size(); i < oldSize; i++) b.scoreboard.resetScores("hud_" + i);
        b.lines.clear();
        b.lines.addAll(next);
    }

    private List<Component> lines(Player p) {
        List<Component> out = new ArrayList<>();
        JsonObject c = plugin.cache.get(p.getUniqueId());
        if (c == null) {
            out.add(Component.text("正在同步网页数据…", NamedTextColor.WHITE));
            if (plugin.vitals != null) out.addAll(plugin.vitals.hudLines(p));
            return out;
        }
        int lv = intField(c, "level", 0);
        double hours = doubleField(c, "hours", 0);
        out.add(rankLine(lv));
        out.add(L_HOURS.append(Component.text(fmt1(hours) + " 小时", NamedTextColor.YELLOW)));
        out.add(L_COINS.append(Component.text(String.valueOf(intField(c, "coins", 0)), NamedTextColor.GOLD)));
        out.add(L_TODAY.append(Component.text(intField(c, "today", 0) + " 分钟", NamedTextColor.WHITE)));
        out.add(L_STREAK.append(Component.text(JiangHu.streakDays(c) + " 天", NamedTextColor.WHITE)));
        if (plugin.revives != null) {
            int[] rc = plugin.revives.hudCounts(p.getUniqueId(), p.getName());
            out.add(L_REVIVE
                    .append(Component.text("剩 " + rc[0] + " 次", rc[0] > 0 ? NamedTextColor.YELLOW : NamedTextColor.RED))
                    .append(Component.text(" · 番茄 " + rc[1] + " 个", NamedTextColor.WHITE)));
        }
        long runUntil = longField(c, "running", 0);
        long now = System.currentTimeMillis();
        if (runUntil > now) {
            long left = runUntil - now;
            Component timer = L_TIMER.append(Component.text(
                    String.format(Locale.ROOT, "还剩 %02d:%02d", left / 60000, (left % 60000) / 1000), NamedTextColor.AQUA));
            String label = JiangHu.focusLabel(c);
            if (!label.isEmpty()) timer = timer.append(Component.text(" · " + label, NamedTextColor.WHITE));
            out.add(timer);
        } else {
            JsonElement nextEl = c.get("next");
            double nextHours = nextEl != null && nextEl.isJsonObject()
                    ? doubleField(nextEl.getAsJsonObject(), "hours", Double.NaN) : Double.NaN;
            if (!Double.isNaN(nextHours)) {
                double left = Math.max(0, nextHours - hours);
                out.add(L_NEXT.append(Component.text("还差 " + fmt1(left) + " 小时", NamedTextColor.WHITE)));
            }
        }
        int moon = plugin.gameplay == null ? 0 : plugin.gameplay.moon();
        out.add(switch (moon) {
            case 3 -> MOON_DEATH;
            case 2 -> MOON_BLACK;
            case 1 -> MOON_BLOOD;
            default -> MOON_NORMAL;
        });
        WorldEvents we = plugin.worldEvents;
        if (we == null || !we.isEnabled()) {
            out.add(EVENT_OFF);
        } else {
            WorldEvents.Event ev = we.activeEvent();
            if (ev != null) {
                out.add(L_EVENT.append(Component.text(ev.name + " · 还剩 " + we.remainingDays() + " 天", ev.textColor)));
            } else {
                out.add(L_EVENT.append(Component.text("无 · 下次 " + we.nextEventDays() + " 天后", NamedTextColor.WHITE)));
            }
        }
        if (plugin.vitals != null) out.addAll(plugin.vitals.hudLines(p));
        return out;
    }

    private Component rankLine(int lv) {
        JsonObject rank = plugin.rank(lv);
        String color = rank == null ? "" : stringField(rank, "color", "");
        String name = rank == null ? "" : stringField(rank, "name", "");
        String key = lv + "\u0000" + color + "\u0000" + name;
        Component line = rankLines.get(key);
        if (line != null) return line;
        Component rankName = rank == null ? Component.text("", NamedTextColor.WHITE)
                : JiangHu.LEGACY.deserialize(color + name);
        line = L_RANK.append(Component.text("Lv." + lv + " ", NamedTextColor.YELLOW)).append(rankName);
        rankLines.put(key, line);
        return line;
    }

    private static JsonElement field(JsonObject o, String key) {
        if (o == null) return null;
        JsonElement e = o.get(key);
        return e == null || e.isJsonNull() || !e.isJsonPrimitive() ? null : e;
    }

    private static int intField(JsonObject o, String key, int fallback) {
        JsonElement e = field(o, key);
        if (e == null) return fallback;
        try {
            return e.getAsInt();
        } catch (RuntimeException ex) {
            return fallback;
        }
    }

    private static double doubleField(JsonObject o, String key, double fallback) {
        JsonElement e = field(o, key);
        if (e == null) return fallback;
        try {
            double v = e.getAsDouble();
            return Double.isFinite(v) ? v : fallback;
        } catch (RuntimeException ex) {
            return fallback;
        }
    }

    private static long longField(JsonObject o, String key, long fallback) {
        JsonElement e = field(o, key);
        if (e == null) return fallback;
        try {
            return e.getAsLong();
        } catch (RuntimeException ex) {
            return fallback;
        }
    }

    private static String stringField(JsonObject o, String key, String fallback) {
        JsonElement e = field(o, key);
        return e != null && e.getAsJsonPrimitive().isString() ? e.getAsString() : fallback;
    }

    private static String fmt1(double v) {
        return String.format(Locale.ROOT, "%.1f", v);
    }

    @EventHandler
    public void onJoin(PlayerJoinEvent e) {
        if (!enabled) return;
        Player p = e.getPlayer();
        Bukkit.getScheduler().runTask(plugin, () -> { if (p.isOnline()) refresh(p); });
    }

    @EventHandler
    public void onQuit(PlayerQuitEvent e) {
        boards.remove(e.getPlayer().getUniqueId());
    }

    void shutdown() {
        for (Player p : Bukkit.getOnlinePlayers()) {
            Board b = boards.get(p.getUniqueId());
            if (b != null && p.getScoreboard() == b.scoreboard)
                p.setScoreboard(Bukkit.getScoreboardManager().getMainScoreboard());
        }
        boards.clear();
    }
}
