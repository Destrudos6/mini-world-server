package site.zefx.jianghu;

import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import org.bukkit.Bukkit;
import org.bukkit.GameMode;
import org.bukkit.OfflinePlayer;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.plugin.Plugin;
import org.bukkit.potion.PotionEffect;
import org.bukkit.potion.PotionEffectType;

import java.util.HashMap;
import java.util.HashSet;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/**
 * 管理模式：admins.txt 里的人平时是普通玩家（不是 OP，特权全按专注等级走），
 * 在菜单里点「管理模式」开启后才成为 OP、看到「管理」栏。
 * <p>
 * 对 admins.txt 里的人，「管理模式开着」就等于「是 OP」：
 * - 菜单开启 = 给 OP；关闭 = 撤 OP、切回生存、关掉不是等级给的飞行、清掉管理期间拿到的药水效果；
 * - 在控制台 deop 他 = 管理模式跟着关（同样清理）；控制台 op 他 = 当作开了管理模式；
 * - 退出游戏、重启服务器都会关掉（开服时撤掉 admins.txt 里所有人的 OP）。
 * 不在 admins.txt 里的 OP（控制台手动加的）照旧，OP 就是管理员。
 */
final class AdminMode implements Listener {
    private final JiangHu plugin;
    /** 开着管理模式的人 → 开启那一刻身上的药水效果（关闭时只清掉新增或变强的） */
    private final Map<UUID, Map<PotionEffectType, Integer>> on = new ConcurrentHashMap<>();
    private static volatile Set<String> listed = Set.of();
    private int ticks;

    AdminMode(JiangHu plugin) {
        this.plugin = plugin;
    }

    // ---------- 谁是管理员、现在能不能用管理员特权 ----------
    static void reloadList() {
        Set<String> s = new HashSet<>();
        for (String n : WhitelistFix.admins()) s.add(n.toLowerCase(Locale.ROOT));
        listed = Set.copyOf(s);
    }

    /** 这个名字在 admins.txt 里 */
    static boolean listed(String name) {
        return name != null && listed.contains(name.toLowerCase(Locale.ROOT));
    }

    /**
     * 现在能不能用管理员特权（管理栏、绕过暮色门槛、召唤首领、改数据等）。
     * admins.txt 里的人只在管理模式（= OP）时算；LuckPerms 单独给的 jianghu.admin 对他们不生效。
     */
    static boolean active(Player p) {
        if (p.isOp()) return true;
        return !listed(p.getName()) && p.hasPermission("jianghu.admin");
    }

    static boolean active(CommandSender s) {
        return s instanceof Player p ? active(p) : s.hasPermission("jianghu.admin");
    }

    boolean isOn(Player p) {
        return on.containsKey(p.getUniqueId());
    }

    // ---------- 开服 ----------
    void start() {
        reloadList();
        revokeAll();
        Bukkit.getScheduler().runTaskTimer(plugin, this::tick, 20L, 20L);
    }

    /** 开服时：admins.txt 里所有人都撤掉 OP（管理模式默认关） */
    private void revokeAll() {
        for (OfflinePlayer o : new java.util.ArrayList<>(Bukkit.getOperators())) {
            if (!listed(o.getName())) continue;
            o.setOp(false);
            plugin.getLogger().info("管理模式默认关闭：撤掉 " + o.getName() + " 的 OP（" + o.getUniqueId() + "）");
        }
        if (!Bukkit.getOnlineMode()) {
            for (String n : listed) {
                @SuppressWarnings("deprecation") OfflinePlayer o = Bukkit.getOfflinePlayer(n);
                if (o.isOp()) o.setOp(false);
            }
        }
        for (Player p : Bukkit.getOnlinePlayers()) if (listed(p.getName()) && p.isOp()) p.setOp(false); // /reload 的情况
    }

    /** 每秒：控制台 op/deop 过的人，管理模式状态跟着 OP 走 */
    private void tick() {
        if (++ticks % 30 == 0) reloadList();
        for (Player p : Bukkit.getOnlinePlayers()) {
            if (!listed(p.getName())) {
                if (on.remove(p.getUniqueId()) != null) cleanup(p, false); // 被移出 admins.txt
                continue;
            }
            boolean op = p.isOp();
            if (op && !isOn(p)) {
                on.put(p.getUniqueId(), effects(p));
                plugin.getLogger().info(p.getName() + " 被设为 OP，当作开启了管理模式");
                announce(p, true);
            } else if (!op && isOn(p)) {
                Map<PotionEffectType, Integer> before = on.remove(p.getUniqueId());
                closeMenus(p);
                Bukkit.getScheduler().runTaskLater(plugin, () -> {
                    if (!p.isOnline()) return;
                    cleanup(p, before);
                    JiangHu.msg(p, "&7你被撤掉了 OP，管理模式已关闭");
                }, 3L);
                plugin.getLogger().info(p.getName() + " 被撤掉 OP，管理模式跟着关闭");
                announce(p, false);
            }
        }
    }

    // ---------- 开 / 关 ----------
    void enable(Player p) {
        if (!listed(p.getName()) || isOn(p)) return;
        on.put(p.getUniqueId(), effects(p));
        p.setOp(true);
        p.recalculatePermissions();
        p.updateCommands();
        plugin.getLogger().info(p.getName() + " 开启了管理模式（成为 OP）");
        announce(p, true);
        JiangHu.msg(p, "&6已开启管理模式：&f你现在是 OP，菜单里多了「管理」栏。玩完记得关掉（退出游戏或重启也会自动关）");
    }

    void disable(Player p) {
        if (!isOn(p) && !(listed(p.getName()) && p.isOp())) return;
        Map<PotionEffectType, Integer> before = on.remove(p.getUniqueId());
        p.setOp(false); // 马上撤，免得每秒检查把他当成「被手动 op」
        p.recalculatePermissions();
        closeMenus(p);
        // 先关界面：MCGUI 关界面时会把模式切回「打开前的模式」，等它切完再改
        Bukkit.getScheduler().runTaskLater(plugin, () -> {
            if (!p.isOnline()) return;
            cleanup(p, before);
            JiangHu.msg(p, "&7已关闭管理模式：你现在是普通玩家，特权按专注等级走");
        }, 3L);
        plugin.getLogger().info(p.getName() + " 关闭了管理模式（撤掉 OP）");
        announce(p, false);
    }

    /** 开启需要确认；关闭直接关 */
    void toggle(Player p) {
        if (!listed(p.getName())) return;
        if (isOn(p)) disable(p);
        else plugin.askConfirm(p, "开启管理模式（成为 OP，全服会看到提示）", "jh adminmode on");
    }

    private void cleanup(Player p, boolean msg) {
        cleanup(p, null);
        if (msg) JiangHu.msg(p, "&7管理模式已关闭");
    }

    /** 撤 OP、切回生存、关掉不是等级给的飞行、清掉管理期间拿到的效果 */
    private void cleanup(Player p, Map<PotionEffectType, Integer> before) {
        if (p.isOp()) p.setOp(false);
        p.recalculatePermissions();
        p.updateCommands();
        if (p.getGameMode() == GameMode.CREATIVE || p.getGameMode() == GameMode.SPECTATOR) p.setGameMode(GameMode.SURVIVAL);
        essentialsOff(p);
        if (plugin.webGui != null) plugin.webGui.forgetFlight(p);
        if (before != null) {
            for (PotionEffect e : p.getActivePotionEffects()) {
                Integer amp = before.get(e.getType());
                if (amp == null || e.getAmplifier() > amp) p.removePotionEffect(e.getType());
            }
        }
        boolean wasFlying = p.isFlying();
        if (p.getAllowFlight() && !levelFly(p)) {
            p.setFlying(false);
            p.setAllowFlight(false);
            if (wasFlying) p.addPotionEffect(new PotionEffect(PotionEffectType.SLOW_FALLING, 20 * 20, 0));
        }
        p.setFallDistance(0);
    }

    /** 关掉管理模式后还能飞：等级/飞行券给的全图飞行、在自己领地里的领地飞行、浮空护腿二段跳 */
    private boolean levelFly(Player p) {
        if (p.hasPermission("essentials.fly")) return true;
        if (p.hasPermission("jianghu.fly.claim") && plugin.inOwnClaim(p)) return true;
        return plugin.moonPowers != null && plugin.moonPowers.doubleJump(p);
    }

    /** Essentials 的隐身、无敌（管理期间开的）关掉 */
    private void essentialsOff(Player p) {
        Plugin ess = Bukkit.getPluginManager().getPlugin("Essentials");
        if (ess == null || !ess.isEnabled()) return;
        try {
            Object user = ess.getClass().getMethod("getUser", Player.class).invoke(ess, p);
            if (user == null) return;
            Class<?> c = user.getClass();
            if ((boolean) c.getMethod("isVanished").invoke(user)) c.getMethod("setVanished", boolean.class).invoke(user, false);
            if ((boolean) c.getMethod("isGodModeEnabled").invoke(user)) c.getMethod("setGodModeEnabled", boolean.class).invoke(user, false);
        } catch (Throwable t) {
            plugin.getLogger().warning("关闭 " + p.getName() + " 的隐身/无敌失败：" + t);
        }
    }

    private static Map<PotionEffectType, Integer> effects(Player p) {
        Map<PotionEffectType, Integer> m = new HashMap<>();
        for (PotionEffect e : p.getActivePotionEffects()) m.put(e.getType(), e.getAmplifier());
        return m;
    }

    private void closeMenus(Player p) {
        if (plugin.webGui != null && plugin.webGui.isOpen(p)) plugin.webGui.close(p);
        if (p.getOpenInventory().getTopInventory().getHolder() instanceof MenuGui.Gui) p.closeInventory();
    }

    /** 全服提示一次，免得朋友误会 */
    private void announce(Player p, boolean enabled) {
        Bukkit.broadcast(Component.text("[管理] ", NamedTextColor.GOLD)
                .append(Component.text(p.getName() + (enabled ? " 开启了管理模式" : " 关闭了管理模式"), enabled ? NamedTextColor.YELLOW : NamedTextColor.GRAY)));
    }

    // ---------- 进服 / 退出 ----------
    /** 进服时管理模式一律是关的：admins.txt 里的人身上有 OP（比如上次没关就崩服了）就撤掉，创造/旁观切回生存 */
    @EventHandler(priority = EventPriority.LOWEST)
    public void onJoin(PlayerJoinEvent e) {
        Player p = e.getPlayer();
        if (!listed(p.getName())) return;
        on.remove(p.getUniqueId());
        if (p.isOp()) {
            plugin.getLogger().info(p.getName() + " 进服时是 OP，管理模式默认关闭，已撤掉");
            cleanup(p, null);
        } else if (p.getGameMode() == GameMode.CREATIVE || p.getGameMode() == GameMode.SPECTATOR) {
            p.setGameMode(GameMode.SURVIVAL);
        }
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void onQuit(PlayerQuitEvent e) {
        Player p = e.getPlayer();
        Map<PotionEffectType, Integer> before = on.remove(p.getUniqueId());
        if (before == null && !(listed(p.getName()) && p.isOp())) return;
        cleanup(p, before);
        plugin.getLogger().info(p.getName() + " 退出游戏，管理模式已关闭");
        announce(p, false);
    }
}
