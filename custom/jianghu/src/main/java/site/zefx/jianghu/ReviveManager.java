package site.zefx.jianghu;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import org.bukkit.Bukkit;
import org.bukkit.command.CommandSender;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.entity.PlayerDeathEvent;
import org.bukkit.event.player.AsyncPlayerPreLoginEvent;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.event.player.PlayerLoginEvent;
import org.bukkit.event.player.PlayerQuitEvent;

import java.io.File;
import java.io.IOException;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.Files;
import java.nio.file.StandardCopyOption;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.TimeUnit;

/**
 * 每日复活：每天默认 5 次（config.yml 的 revive.daily-lives），网页每得 1 个番茄当天多 1 次。
 * 每次死亡消耗 1 次；用完后再死会被踢出并锁定，进不来。被踢后网页专注拿到新番茄，登录时自动扣 1 个番茄放行。
 * 每天北京时间 0 点刷新：已用、番茄、锁定全部清零（没用完的番茄作废）。
 * 世界事件「死亡」期间的阵亡由 WorldEvents 负责（踢出/禁入），不消耗这里的复活次数。
 */
final class ReviveManager implements Listener {
    private static final ZoneId BEIJING = ZoneId.of("Asia/Shanghai");
    private static final String KICK_MSG = "[迷你世界] 今天的复活次数用完了，没有可用的番茄，已被踢出。凌晨 0 点刷新；也可以去网页完成番茄钟获得番茄后再进服";
    private static final String DENY_MSG = "[迷你世界] 今天的复活次数用完了，没有可用的番茄。凌晨 0 点刷新；也可以去网页完成番茄钟获得番茄后再进服";

    static final class State {
        String name = "";
        String day = "";
        int used;
        int tomatoes;
        boolean locked;
    }

    /** 菜单展示用的只读快照：今日剩余、今日番茄、已用、是否锁定、日期 */
    record Snapshot(int remaining, int tomatoes, int used, boolean locked, String day) {
    }

    private final JiangHu plugin;
    private final File file;
    private final Map<UUID, State> players = new HashMap<>();
    private final Map<UUID, String> joinNotice = new HashMap<>();
    // 仅供测试/管理员模拟跨日（/jh revive day）；正常始终用北京时间的今天
    private volatile String dayOverride;
    private boolean saveDeferred, savePending; // onSync 一次批量处理多个玩家时合并成一次写盘

    ReviveManager(JiangHu plugin) {
        this.plugin = plugin;
        this.file = new File(plugin.getDataFolder(), "revives.yml");
        load();
        Bukkit.getScheduler().runTaskTimer(plugin, this::checkDayRollover, 20L, 20L);
    }

    /** 保存：主线程直接同步写；非主线程（异步登录线程）切回主线程再写，不持锁做磁盘 I/O */
    private void scheduleSave() {
        if (Bukkit.isPrimaryThread()) save();
        else if (!plugin.runMain(this::save)) save(); // 插件停用/调度器不可用时退回同步写，别丢数据
    }

    private void load() {
        players.clear();
        if (!file.exists()) return;
        ConfigurationSection sec = YamlConfiguration.loadConfiguration(file).getConfigurationSection("players");
        if (sec == null) return;
        for (String k : sec.getKeys(false)) {
            ConfigurationSection ps = sec.getConfigurationSection(k);
            if (ps == null) continue;
            try {
                State s = new State();
                s.name = ps.getString("name", "");
                s.day = ps.getString("day", "");
                s.used = ps.getInt("used", 0);
                s.tomatoes = ps.getInt("tomatoes", 0);
                s.locked = ps.getBoolean("locked", false);
                players.put(UUID.fromString(k), s);
            } catch (IllegalArgumentException ignored) {}
        }
    }

    private synchronized void save() {
        if (saveDeferred) {
            savePending = true;
            return;
        }
        YamlConfiguration y = new YamlConfiguration();
        for (Map.Entry<UUID, State> e : players.entrySet()) {
            State s = e.getValue();
            String p = "players." + e.getKey() + ".";
            y.set(p + "name", s.name);
            y.set(p + "day", s.day);
            y.set(p + "used", s.used);
            y.set(p + "tomatoes", s.tomatoes);
            y.set(p + "locked", s.locked);
        }
        try {
            if (file.getParentFile() != null) file.getParentFile().mkdirs();
            // 先写临时文件再原子替换，进程崩溃时不会留下写了一半的 YAML（不含断电）
            File tmp = new File(file.getParentFile(), file.getName() + ".tmp");
            try {
                y.save(tmp);
                try {
                    Files.move(tmp.toPath(), file.toPath(), StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
                } catch (AtomicMoveNotSupportedException e) {
                    Files.move(tmp.toPath(), file.toPath(), StandardCopyOption.REPLACE_EXISTING);
                }
            } catch (IOException ex) {
                tmp.delete();
                throw ex;
            }
        } catch (IOException ex) {
            plugin.getLogger().warning("保存 revives.yml 失败：" + ex.getMessage());
        }
    }

    synchronized void shutdown() {
        save();
    }

    String today() {
        String o = dayOverride;
        return o != null ? o : LocalDate.now(BEIJING).toString();
    }

    int dailyLives() {
        return Math.max(0, plugin.getConfig().getInt("revive.daily-lives", 5));
    }

    private int remaining(State s) {
        return Math.max(0, dailyLives() + s.tomatoes - s.used);
    }

    /** 取状态；跨日（北京时间 0 点后第一次访问）时已用/番茄/锁定清零并落盘 */
    private State state(UUID u, String name) {
        State s = players.get(u);
        if (s == null) {
            s = new State();
            s.day = today();
            players.put(u, s);
        }
        if (name != null && !name.isBlank()) s.name = name;
        if (!today().equals(s.day)) {
            s.day = today();
            s.used = 0;
            s.tomatoes = 0;
            s.locked = false;
            scheduleSave();
        }
        return s;
    }

    /** 在线玩家跨过 0 点：重置并提醒（离线玩家下次登录/死亡/事件时懒重置） */
    private synchronized void checkDayRollover() {
        String d = today();
        List<Player> refreshed = new ArrayList<>();
        boolean dirty = false;
        for (Player p : Bukkit.getOnlinePlayers()) {
            State s = players.get(p.getUniqueId());
            if (s != null && !d.equals(s.day)) {
                s.day = d;
                s.used = 0;
                s.tomatoes = 0;
                s.locked = false;
                dirty = true;
                refreshed.add(p);
            }
        }
        if (dirty) save();
        for (Player p : refreshed)
            if (p.isOnline()) JiangHu.msg(p, "&a新的一天（" + d + "）：今日复活次数已刷新（基础 " + dailyLives() + " 次 + 今日番茄）");
    }

    // ---------- 网页番茄 ----------

    /** 网页传来的今日番茄数（focus 事件 / 同步 / 登录核对）。只增不减，重复投递也安全；不是今天的番茄忽略（凌晨已作废） */
    synchronized void applyTomatoes(UUID u, String day, int todayTomatoes, String name) {
        if (day == null || day.isEmpty() || todayTomatoes < 0) return;
        State s = state(u, name);
        if (!today().equals(day)) return;
        if (todayTomatoes > s.tomatoes) {
            s.tomatoes = todayTomatoes;
            scheduleSave();
        }
    }

    synchronized void onSync(JsonObject r) {
        if (r == null || !r.has("day") || !r.has("players")) return;
        String d = r.get("day").getAsString();
        saveDeferred = true;
        try {
            for (Map.Entry<String, JsonElement> e : r.getAsJsonObject("players").entrySet()) {
                JsonObject pl = e.getValue().getAsJsonObject();
                if (!pl.has("today_tomatoes")) continue;
                try {
                    applyTomatoes(UUID.fromString(e.getKey()), d, pl.get("today_tomatoes").getAsInt(), null);
                } catch (IllegalArgumentException ignored) {}
            }
        } finally {
            saveDeferred = false;
            if (savePending) {
                savePending = false;
                save();
            }
        }
    }

    /** 处理网页发来的 focus 事件（玩家可能不在线）；返回当前今日剩余复活次数 */
    synchronized int onFocus(UUID u, String name, JsonObject d) {
        String day = d.has("day") ? d.get("day").getAsString() : null;
        if (day != null && d.has("today_tomatoes"))
            applyTomatoes(u, day, d.get("today_tomatoes").getAsInt(), name);
        return remaining(state(u, name));
    }

    // ---------- 登录 ----------

    private synchronized boolean needsWebCheck(UUID u) {
        State s = state(u, null);
        return s.locked && remaining(s) <= 0;
    }

    /** 被锁的玩家登录时，先异步向网页核对今天的番茄数（刚专注完立刻重登不用等 5 秒一轮的同步） */
    @EventHandler(priority = EventPriority.NORMAL)
    public void onPreLogin(AsyncPlayerPreLoginEvent e) {
        UUID u = e.getUniqueId();
        if (!needsWebCheck(u)) return;
        try {
            JsonObject r = plugin.api.post("/api/server/revive", Map.of("uuid", u.toString(), "name", e.getName()))
                    .get(4, TimeUnit.SECONDS);
            if (r != null && r.has("day") && r.has("today_tomatoes"))
                applyTomatoes(u, r.get("day").getAsString(), r.get("today_tomatoes").getAsInt(), e.getName());
        } catch (Exception ignored) {
            // 网页连不上就按本地记录判断；下次同步或再试就能拿到番茄
        }
    }

    @EventHandler(priority = EventPriority.HIGH) // WorldEvents 的死亡事件拦截在 HIGHEST，优先级比它低
    public void onLogin(PlayerLoginEvent e) {
        Player pl = e.getPlayer();
        UUID u = pl.getUniqueId();
        if (e.getResult() != PlayerLoginEvent.Result.ALLOWED) return;
        // 死亡事件阵亡者在事件结束前由 WorldEvents 拦住：不扣番茄、不抢它的提示
        if (plugin.worldEvents != null && plugin.worldEvents.deathBlocked(u)) return;
        String name = pl.getName();
        String denied = null;
        String notice = null;
        synchronized (this) {
            joinNotice.remove(u);
            State s = state(u, name);
            if (s.locked) {
                if (remaining(s) > 0) { // 被踢后拿到了新番茄：自动扣 1 个番茄换 1 次复活
                    s.used++;
                    s.locked = false;
                    save();
                    notice = "&a已自动用掉 1 个番茄换 1 次复活，今日还剩 " + remaining(s) + " 次复活";
                } else {
                    denied = DENY_MSG;
                }
            }
            if (denied == null && notice != null) joinNotice.put(u, notice);
        }
        if (denied != null) {
            e.disallow(PlayerLoginEvent.Result.KICK_OTHER, Component.text(denied, NamedTextColor.RED));
        }
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void onJoin(PlayerJoinEvent e) {
        UUID u = e.getPlayer().getUniqueId();
        String notice;
        synchronized (this) {
            notice = joinNotice.remove(u);
        }
        if (notice == null) return;
        Bukkit.getScheduler().runTaskLater(plugin, () -> {
            if (e.getPlayer().isOnline()) JiangHu.msg(e.getPlayer(), notice);
        }, 20L);
    }

    @EventHandler
    public void onQuit(PlayerQuitEvent e) {
        synchronized (this) {
            joinNotice.remove(e.getPlayer().getUniqueId());
        }
    }

    // ---------- 死亡 ----------

    @EventHandler(priority = EventPriority.MONITOR)
    public void onDeath(PlayerDeathEvent e) {
        Player p = e.getEntity();
        // 世界事件「死亡」期间由 WorldEvents 管阵亡/踢出/禁入，不消耗这里的复活次数，也不改它的踢出原因
        if (plugin.worldEvents != null && plugin.worldEvents.isActive(WorldEvents.Event.DEATH)) return;
        UUID u = p.getUniqueId();
        boolean kick = false;
        synchronized (this) {
            State s = state(u, p.getName());
            if (remaining(s) <= 0) {
                s.locked = true;
                save();
                kick = true;
            } else {
                s.used++;
                save();
                int left = remaining(s);
                if (left > 0) JiangHu.msg(p, "&e消耗 1 次复活，今日还剩 &f" + left + " &e次");
                else JiangHu.msg(p, "&e消耗 1 次复活，今天的复活次数已用完；再死会被踢出，可以去网页专注换番茄");
            }
        }
        if (kick) Bukkit.getScheduler().runTask(plugin, () -> {
            if (p.isOnline()) p.kick(Component.text(KICK_MSG, NamedTextColor.RED));
        });
    }

    // ---------- 命令 / 状态 ----------

    /**
     * 给屏幕记分板用（只读快照，不改状态、不落盘）：{今日剩余复活次数（含番茄）, 今日番茄数}。
     * 跨日时按重置后的值返回，真正的清零和「新的一天」提示由 checkDayRollover / 登录 / 同步负责。
     */
    synchronized int[] hudCounts(UUID u, String name) {
        State s = players.get(u);
        if (s == null || !today().equals(s.day)) return new int[]{dailyLives(), 0};
        return new int[]{remaining(s), s.tomatoes};
    }

    /** 给菜单用（只读快照，不改状态、不落盘）：无记录或跨日时按重置后的值返回，真正清零由定时/登录/同步负责 */
    synchronized Snapshot snapshot(UUID u) {
        State s = players.get(u);
        String d = today();
        if (s == null || !d.equals(s.day)) return new Snapshot(dailyLives(), 0, 0, false, d);
        return new Snapshot(remaining(s), s.tomatoes, s.used, s.locked, s.day);
    }

    synchronized String statusLine(UUID u, String name) {
        State s = state(u, name);
        String who = s.name.isEmpty() ? u.toString() : s.name;
        return "&f每日复活 " + who + "（" + s.day + "）：今日剩余 &e" + remaining(s) + " &f次（基础 " + dailyLives()
                + " + 番茄 " + s.tomatoes + " − 已用 " + s.used + "）" + (s.locked ? " &c【已用完锁定，拿到新番茄登录会自动扣 1 个】" : "");
    }

    private synchronized UUID findUuid(String name) {
        for (Map.Entry<UUID, State> e : players.entrySet())
            if (e.getValue().name != null && e.getValue().name.equalsIgnoreCase(name)) return e.getKey();
        return null;
    }

    /** 清空所有已知记录（含离线），和 /jh revive reset all 一致；锁内只改内存和主线程写盘，消息由调用方发 */
    synchronized void resetAll() {
        String d = today();
        for (State s : players.values()) {
            s.day = d;
            s.used = 0;
            s.tomatoes = 0;
            s.locked = false;
        }
        save();
    }

    /** 重置单个玩家，返回显示名（找不到返回 null）；锁内只改内存和主线程写盘，消息由调用方发 */
    synchronized String resetOne(String who) {
        Player on = Bukkit.getPlayerExact(who);
        UUID u = on != null ? on.getUniqueId() : findUuid(who);
        if (u == null) return null;
        State s = state(u, on != null ? on.getName() : null);
        s.day = today();
        s.used = 0;
        s.tomatoes = 0;
        s.locked = false;
        save();
        return s.name.isEmpty() ? who : s.name;
    }

    private void help(CommandSender s) {
        JiangHu.msg(s, "&e/jh revive &7查看自己今天还剩几次复活");
        JiangHu.msg(s, "&e/jh revive status [玩家] &7查看复活状态（管理员可看别人）");
        JiangHu.msg(s, "&e/jh revive reset <玩家|all> &7管理员：清空今日复活记录（测试/救急用）");
        JiangHu.msg(s, "&e/jh revive day <yyyy-MM-dd|auto> &7管理员/测试：模拟当前日期，auto 恢复北京时间");
        JiangHu.msg(s, "&7规则：每天默认 " + dailyLives() + " 次复活，网页每得 1 个番茄当天多 1 次；用完后再死会被踢出，专注拿番茄后重登自动扣 1 个进服；每天 0 点刷新");
    }

    boolean command(CommandSender sender, String[] args) {
        String sub = args.length > 1 ? args[1].toLowerCase(Locale.ROOT) : "";
        boolean console = !(sender instanceof Player);
        boolean admin = console || AdminMode.active((Player) sender);
        switch (sub) {
            case "", "status", "状态" -> {
                String who = args.length > 2 ? args[2] : null;
                if (who == null && console) {
                    help(sender);
                    return true;
                }
                if (who != null && !admin) {
                    JiangHu.msg(sender, "&c只有管理员能看别人的复活状态");
                    return true;
                }
                UUID u;
                String name = null;
                if (who == null) {
                    Player self = (Player) sender;
                    u = self.getUniqueId();
                    name = self.getName();
                } else {
                    Player on = Bukkit.getPlayerExact(who);
                    u = on != null ? on.getUniqueId() : findUuid(who);
                    if (u == null) {
                        JiangHu.msg(sender, "&c找不到玩家 " + who + " 的复活记录");
                        return true;
                    }
                    name = on != null ? on.getName() : null;
                }
                JiangHu.msg(sender, statusLine(u, name));
            }
            case "reset", "重置" -> {
                if (!admin) {
                    JiangHu.msg(sender, "&c只有管理员能用");
                    return true;
                }
                String who = args.length > 2 ? args[2] : null;
                if (who == null) {
                    JiangHu.msg(sender, "&e/jh revive reset <玩家|all>");
                    return true;
                }
                if (who.equalsIgnoreCase("all")) {
                    resetAll();
                    JiangHu.msg(sender, "&a已重置所有人的今日复活状态");
                } else {
                    String name = resetOne(who);
                    if (name == null) JiangHu.msg(sender, "&c找不到玩家 " + who);
                    else JiangHu.msg(sender, "&a已重置 " + name + " 的今日复活状态");
                }
            }
            case "day", "日期" -> {
                if (!admin) {
                    JiangHu.msg(sender, "&c只有管理员能用");
                    return true;
                }
                if (args.length < 3) {
                    JiangHu.msg(sender, "&e/jh revive day <yyyy-MM-dd|auto> &7（测试用：模拟当前日期，生产按北京时间 0 点刷新）");
                    return true;
                }
                String v = args[2];
                if (v.equalsIgnoreCase("auto") || v.equals("自动")) {
                    dayOverride = null;
                } else {
                    try {
                        LocalDate.parse(v);
                    } catch (Exception ex) {
                        JiangHu.msg(sender, "&c日期格式要像 2026-12-20");
                        return true;
                    }
                    dayOverride = v;
                }
                checkDayRollover();
                JiangHu.msg(sender, "&a当前复活日期：" + today() + (dayOverride == null ? "（北京时间）" : "（测试模拟）"));
            }
            default -> help(sender);
        }
        return true;
    }

    List<String> tab(String[] args) {
        if (args.length == 2) return List.of("status", "reset", "day");
        if (args.length == 3 && args[1].equalsIgnoreCase("reset"))
            return java.util.stream.Stream.concat(java.util.stream.Stream.of("all"), Bukkit.getOnlinePlayers().stream().map(Player::getName)).toList();
        if (args.length == 3 && (args[1].equalsIgnoreCase("status") || args[1].equals("状态")))
            return Bukkit.getOnlinePlayers().stream().map(Player::getName).toList();
        if (args.length == 3 && args[1].equalsIgnoreCase("day")) return List.of("auto");
        return List.of();
    }
}
