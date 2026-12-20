package site.zefx.jianghu;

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

/** 屏幕右侧记分板：把境界、专注、金币、月相、世界事件等常驻信息直接显示在游戏画面上。 */
final class ScoreboardHud implements Listener {
    private static final String OBJECTIVE = "miniworld_hud";
    private static final int TOP_SCORE = 100;
    private final JiangHu plugin;
    private final boolean enabled;
    private final Map<UUID, Board> boards = new HashMap<>();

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
        for (Player p : Bukkit.getOnlinePlayers()) tick(p);
    }

    void tick(Player p) {
        if (!enabled) return;
        Board b = board(p);
        if (p.getScoreboard() != b.scoreboard) p.setScoreboard(b.scoreboard);
        List<Component> next = lines(p);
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
            out.add(Component.text("正在同步网页数据…", NamedTextColor.GRAY));
            return out;
        }
        int lv = c.get("level").getAsInt();
        JsonObject rank = plugin.rank(lv);
        Component rankName = rank == null ? Component.text("", NamedTextColor.WHITE)
                : JiangHu.LEGACY.deserialize(rank.get("color").getAsString() + rank.get("name").getAsString());
        out.add(Component.text("境界 ", NamedTextColor.GRAY)
                .append(Component.text("Lv." + lv + " ", NamedTextColor.YELLOW)).append(rankName));
        out.add(Component.text("累计专注 ", NamedTextColor.GRAY)
                .append(Component.text(fmt1(c.get("hours").getAsDouble()) + " 小时", NamedTextColor.YELLOW)));
        out.add(Component.text("金币 ", NamedTextColor.GRAY)
                .append(Component.text(String.valueOf(c.get("coins").getAsInt()), NamedTextColor.GOLD)));
        out.add(Component.text("今日专注 ", NamedTextColor.GRAY)
                .append(Component.text(c.get("today").getAsInt() + " 分钟", NamedTextColor.WHITE)));
        out.add(Component.text("连续专注 ", NamedTextColor.GRAY)
                .append(Component.text(c.get("streak").getAsInt() + " 天", NamedTextColor.WHITE)));
        if (plugin.revives != null) {
            int[] rc = plugin.revives.hudCounts(p.getUniqueId(), p.getName());
            out.add(Component.text("今日复活 ", NamedTextColor.GRAY)
                    .append(Component.text("剩 " + rc[0] + " 次", rc[0] > 0 ? NamedTextColor.YELLOW : NamedTextColor.RED))
                    .append(Component.text(" · 番茄 " + rc[1] + " 个", NamedTextColor.WHITE)));
        }
        long runUntil = c.has("running") && !c.get("running").isJsonNull() ? c.get("running").getAsLong() : 0;
        long now = System.currentTimeMillis();
        if (runUntil > now) {
            long left = runUntil - now;
            out.add(Component.text("番茄钟 ", NamedTextColor.AQUA)
                    .append(Component.text(String.format("还剩 %02d:%02d", left / 60000, (left % 60000) / 1000), NamedTextColor.AQUA)));
        } else if (c.has("next") && !c.get("next").isJsonNull()) {
            JsonObject next = c.getAsJsonObject("next");
            double left = Math.max(0, next.get("hours").getAsDouble() - c.get("hours").getAsDouble());
            out.add(Component.text("下一境界 ", NamedTextColor.GRAY)
                    .append(Component.text("还差 " + fmt1(left) + " 小时", NamedTextColor.WHITE)));
        }
        int moon = plugin.gameplay == null ? 0 : plugin.gameplay.moon();
        String moonName = switch (moon) {
            case 3 -> "死月";
            case 2 -> "黑月";
            case 1 -> "血月";
            default -> "正常";
        };
        NamedTextColor moonColor = switch (moon) {
            case 3 -> NamedTextColor.DARK_GRAY;
            case 2 -> NamedTextColor.LIGHT_PURPLE;
            case 1 -> NamedTextColor.RED;
            default -> NamedTextColor.GRAY;
        };
        out.add(Component.text("月相 ", NamedTextColor.GRAY).append(Component.text(moonName, moonColor)));
        WorldEvents.Event ev = plugin.worldEvents == null ? null : plugin.worldEvents.activeEvent();
        if (ev != null) {
            out.add(Component.text("世界事件 ", NamedTextColor.GRAY)
                    .append(Component.text(ev.name + " · 还剩 " + plugin.worldEvents.remainingDays() + " 天", ev.textColor)));
        } else {
            long nextDays = plugin.worldEvents == null ? 0 : plugin.worldEvents.nextEventDays();
            out.add(Component.text("世界事件 ", NamedTextColor.GRAY)
                    .append(Component.text("无 · 下次 " + nextDays + " 天后", NamedTextColor.GRAY)));
        }
        return out;
    }

    private static String fmt1(double v) {
        return String.format(Locale.ROOT, "%.1f", v);
    }

    @EventHandler
    public void onJoin(PlayerJoinEvent e) {
        if (!enabled) return;
        Player p = e.getPlayer();
        Bukkit.getScheduler().runTask(plugin, () -> { if (p.isOnline()) tick(p); });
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
