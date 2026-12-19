package site.zefx.jianghu;

import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import org.bukkit.Bukkit;
import org.bukkit.GameMode;
import org.bukkit.Location;
import org.bukkit.NamespacedKey;
import org.bukkit.Sound;
import org.bukkit.World;
import org.bukkit.attribute.Attribute;
import org.bukkit.attribute.AttributeInstance;
import org.bukkit.boss.BarColor;
import org.bukkit.entity.Entity;
import org.bukkit.entity.Player;
import org.bukkit.entity.Projectile;
import org.bukkit.entity.Wither;
import org.bukkit.entity.WitherSkull;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.entity.CreatureSpawnEvent;
import org.bukkit.event.entity.EntityChangeBlockEvent;
import org.bukkit.event.entity.EntityDamageByEntityEvent;
import org.bukkit.event.entity.EntityDamageEvent;
import org.bukkit.event.entity.EntityDeathEvent;
import org.bukkit.event.entity.EntityExplodeEvent;
import org.bukkit.event.world.EntitiesLoadEvent;
import org.bukkit.inventory.ItemStack;
import org.bukkit.persistence.PersistentDataType;
import org.bukkit.potion.PotionEffect;
import org.bukkit.potion.PotionEffectType;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.UUID;

/** 月相凋零：月相之夜搭的凋零会变强，也可能自己刷出来；打掉掉月相道具 */
final class MoonWither implements Listener {
    private final JiangHu plugin;
    private final MoonItems mi;
    private final NamespacedKey kindKey, seenKey;
    private final Random rnd = new Random();
    /** 凋零 → (玩家 → 打了多少血) */
    private final Map<UUID, Map<UUID, Double>> dmg = new HashMap<>();

    MoonWither(JiangHu plugin, MoonItems mi) {
        this.plugin = plugin;
        this.mi = mi;
        kindKey = mi.key("moon_wither");
        seenKey = mi.key("moon_wither_seen");
        Bukkit.getScheduler().runTaskTimer(plugin, this::idleCheck, 400L, 400L);
    }

    static String name(int kind) {
        return kind == 3 ? "死月凋零" : kind == 2 ? "黑月凋零" : "血月凋零";
    }

    static NamedTextColor color(int kind) {
        return kind == 3 ? NamedTextColor.WHITE : kind == 2 ? NamedTextColor.DARK_PURPLE : NamedTextColor.RED;
    }

    private String k(int kind) {
        return kind == 3 ? "death" : kind == 2 ? "black" : "blood";
    }

    int kindOf(Entity e) {
        if (!(e instanceof Wither)) return 0;
        return e.getPersistentDataContainer().getOrDefault(kindKey, PersistentDataType.INTEGER, 0);
    }

    private double hpMult(int kind) {
        return plugin.getConfig().getDouble("moon-wither." + k(kind) + ".health", kind == 3 ? 20 : kind == 2 ? 6 : 3);
    }

    private double atkMult(int kind) {
        return plugin.getConfig().getDouble("moon-wither." + k(kind) + ".attack", kind == 3 ? 3 : kind == 2 ? 2 : 1.5);
    }

    private double scale(int kind) {
        return plugin.getConfig().getDouble("moon-wither." + k(kind) + ".scale", kind == 3 ? 4 : kind == 2 ? 1.5 : 1);
    }

    /** 把一只凋零变成月相凋零 */
    void setup(Wither w, int kind) {
        w.getPersistentDataContainer().set(kindKey, PersistentDataType.INTEGER, kind);
        w.getPersistentDataContainer().set(seenKey, PersistentDataType.LONG, System.currentTimeMillis());
        w.customName(Component.text(name(kind), color(kind)));
        AttributeInstance sc = w.getAttribute(Attribute.SCALE);
        if (sc != null && scale(kind) != 1) sc.setBaseValue(scale(kind));
        if (kind == 3) w.addPotionEffect(new PotionEffect(PotionEffectType.RESISTANCE, PotionEffect.INFINITE_DURATION, 1, false, false));
        w.setRemoveWhenFarAway(false);
        w.setPersistent(true);
        bar(w, kind);
    }

    private void bar(Wither w, int kind) {
        try {
            org.bukkit.boss.BossBar b = w.getBossBar();
            if (b == null) return;
            b.setColor(kind == 3 ? BarColor.WHITE : kind == 2 ? BarColor.PURPLE : BarColor.RED);
            b.setTitle((kind == 3 ? "§f" : kind == 2 ? "§5" : "§c") + name(kind));
        } catch (Throwable ignored) {
        }
    }

    Wither spawn(Location l, int kind) {
        return l.getWorld().spawn(l, Wither.class, w -> setup(w, kind));
    }

    // ---------- 自己刷：月相开始后 1–3 分钟里随机一刻掷一次 ----------
    void onMoonStart(int kind) {
        if (kind <= 0) return;
        long delay = (60 + rnd.nextInt(121)) * 20L;
        Bukkit.getScheduler().runTaskLater(plugin, () -> {
            if (plugin.gameplay.moon() != kind) return;
            double chance = plugin.getConfig().getDouble("moon-wither-chance-" + k(kind), kind == 3 ? 0.6 : kind == 2 ? 0.35 : 0.15);
            if (rnd.nextDouble() < chance) naturalSpawn(kind);
        }, delay);
    }

    private void naturalSpawn(int kind) {
        World w = Bukkit.getWorlds().get(0);
        List<Player> ps = new ArrayList<>();
        for (Player p : w.getPlayers()) if (p.getGameMode() == GameMode.SURVIVAL || p.getGameMode() == GameMode.ADVENTURE) ps.add(p);
        if (ps.isEmpty()) return;
        Player near = ps.get(rnd.nextInt(ps.size()));
        for (int i = 0; i < 16; i++) {
            double ang = rnd.nextDouble() * Math.PI * 2, dist = 40 + rnd.nextDouble() * 20;
            int x = (int) Math.floor(near.getLocation().getX() + Math.cos(ang) * dist), z = (int) Math.floor(near.getLocation().getZ() + Math.sin(ang) * dist);
            int y = w.getHighestBlockYAt(x, z) + 1;
            Location l = new Location(w, x + 0.5, y, z + 0.5);
            if (mi.inAnyClaim(l) || l.clone().subtract(0, 1, 0).getBlock().isLiquid()) continue;
            spawn(l, kind);
            String dir = direction(near.getLocation(), l);
            Bukkit.broadcast(JiangHu.PREFIX.append(Component.text(name(kind), color(kind)))
                    .append(Component.text(" 在 " + near.getName() + " 的" + dir + "约 " + (int) dist + " 格处出现了！坐标 " + x + ", " + y + ", " + z, NamedTextColor.YELLOW)));
            for (Player p : Bukkit.getOnlinePlayers()) p.playSound(p.getLocation(), Sound.ENTITY_WITHER_SPAWN, 0.5f, kind == 3 ? 0.5f : 0.8f);
            return;
        }
    }

    private static String direction(Location from, Location to) {
        double dx = to.getX() - from.getX(), dz = to.getZ() - from.getZ();
        double deg = (Math.toDegrees(Math.atan2(dx, -dz)) + 360) % 360; // 0 = 北
        String[] n = {"北边", "东北边", "东边", "东南边", "南边", "西南边", "西边", "西北边"};
        return n[(int) Math.round(deg / 45) % 8];
    }

    /** 管理员：在身边召唤 */
    void adminSummon(Player p, int kind) {
        if (!p.hasPermission("jianghu.admin")) return;
        org.bukkit.util.Vector d = p.getLocation().getDirection().setY(0);
        if (d.lengthSquared() < 0.01) d = new org.bukkit.util.Vector(1, 0, 0);
        d.normalize().multiply(15);
        Location l = p.getLocation().add(d);
        l.setY(p.getWorld().getHighestBlockYAt(l) + 1);
        spawn(l, kind);
        JiangHu.msg(p, "&a已在前方 15 格召唤" + name(kind));
    }

    // ---------- 玩家搭的凋零 ----------
    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onBuild(CreatureSpawnEvent e) {
        if (!(e.getEntity() instanceof Wither w) || e.getSpawnReason() != CreatureSpawnEvent.SpawnReason.BUILD_WITHER) return;
        int moon = plugin.gameplay.moon();
        if (moon <= 0 || w.getWorld().getEnvironment() != World.Environment.NORMAL) return;
        if (plugin.twilight != null && plugin.twilight.is(w.getWorld())) return;
        setup(w, moon);
        Bukkit.broadcast(JiangHu.PREFIX.append(Component.text("有人在" + MoonItems.poolName(moon) + "之夜召唤了凋零，它变成了 ", NamedTextColor.YELLOW))
                .append(Component.text(name(moon), color(moon))));
    }

    @EventHandler
    public void onLoad(EntitiesLoadEvent e) {
        for (Entity en : e.getEntities()) {
            int kind = kindOf(en);
            if (kind > 0) bar((Wither) en, kind);
        }
    }

    // ---------- 强度：血量按倍数折算到受到的伤害上（原版血量上限 1024，直接改血会被截断） ----------
    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onHurt(EntityDamageEvent e) {
        if (MoonItems.checking) return;
        int kind = kindOf(e.getEntity());
        if (kind > 0) e.setDamage(e.getDamage() / Math.max(0.1, hpMult(kind)));
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onHurtLog(EntityDamageByEntityEvent e) {
        if (MoonItems.checking) return;
        int kind = kindOf(e.getEntity());
        if (kind <= 0) return;
        Player p = e.getDamager() instanceof Player x ? x : e.getDamager() instanceof Projectile pr && pr.getShooter() instanceof Player x2 ? x2 : null;
        if (p == null) return;
        dmg.computeIfAbsent(e.getEntity().getUniqueId(), u -> new HashMap<>()).merge(p.getUniqueId(), e.getFinalDamage(), Double::sum);
    }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onAttack(EntityDamageByEntityEvent e) {
        if (MoonItems.checking) return;
        Entity d = e.getDamager();
        int kind = kindOf(d);
        if (kind == 0 && d instanceof WitherSkull s && s.getShooter() instanceof Wither w) kind = kindOf(w);
        if (kind > 0) e.setDamage(e.getDamage() * atkMult(kind));
    }

    // ---------- 领地里不拆方块 ----------
    private boolean ours(Entity e) {
        if (kindOf(e) > 0) return true;
        return e instanceof WitherSkull s && s.getShooter() instanceof Wither w && kindOf(w) > 0;
    }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onExplode(EntityExplodeEvent e) {
        if (ours(e.getEntity())) e.blockList().removeIf(b -> mi.inAnyClaim(b.getLocation()));
    }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onBreakBlock(EntityChangeBlockEvent e) {
        if (kindOf(e.getEntity()) > 0 && mi.inAnyClaim(e.getBlock().getLocation())) e.setCancelled(true);
    }

    // ---------- 掉落 ----------
    @EventHandler(priority = EventPriority.HIGH)
    public void onDeath(EntityDeathEvent e) {
        int kind = kindOf(e.getEntity());
        if (kind <= 0) return;
        Map<UUID, Double> hits = dmg.remove(e.getEntity().getUniqueId());
        Player owner = null;
        if (hits != null) {
            double best = -1;
            for (Map.Entry<UUID, Double> h : hits.entrySet()) {
                Player p = Bukkit.getPlayer(h.getKey());
                if (p != null && h.getValue() > best) {
                    best = h.getValue();
                    owner = p;
                }
            }
        }
        if (owner == null) owner = e.getEntity().getKiller();
        List<ItemStack> loot = new ArrayList<>();
        if (kind == 1) for (int i = 0; i < 2; i++) loot.add(mi.randomFrom(2));
        else if (kind == 2) for (int i = 0; i < 2; i++) loot.add(mi.randomFrom(3));
        else {
            loot.add(mi.randomFrom(4));
            loot.add(mi.randomFrom(3));
        }
        loot.removeIf(java.util.Objects::isNull);
        StringBuilder names = new StringBuilder();
        for (ItemStack it : loot) {
            if (owner != null) mi.signSkull(it, owner.getName());
            e.getDrops().add(it);
            if (!names.isEmpty()) names.append("、");
            names.append("[").append(MoonItems.nameOf(it)).append("]");
        }
        String who = owner == null ? "有人" : owner.getName();
        Bukkit.broadcast(JiangHu.PREFIX.append(Component.text(who + " 击败了 ", NamedTextColor.GOLD)).append(Component.text(name(kind), color(kind)))
                .append(Component.text("，掉落了 " + names, NamedTextColor.GOLD)));
        for (Player p : Bukkit.getOnlinePlayers()) p.playSound(p.getLocation(), Sound.UI_TOAST_CHALLENGE_COMPLETE, 0.7f, 0.8f);
    }

    // ---------- 20 分钟没人靠近就消失 ----------
    private void idleCheck() {
        long now = System.currentTimeMillis();
        long limit = (long) (plugin.getConfig().getDouble("moon-wither-idle-minutes", 20) * 60000);
        for (World w : Bukkit.getWorlds())
            for (Wither wi : w.getEntitiesByClass(Wither.class)) {
                int kind = kindOf(wi);
                if (kind <= 0) continue;
                bar(wi, kind);
                boolean near = false;
                for (Player p : w.getPlayers())
                    if (p.getGameMode() != GameMode.SPECTATOR && p.getLocation().distanceSquared(wi.getLocation()) < 64 * 64) {
                        near = true;
                        break;
                    }
                if (near) {
                    wi.getPersistentDataContainer().set(seenKey, PersistentDataType.LONG, now);
                    continue;
                }
                long seen = wi.getPersistentDataContainer().getOrDefault(seenKey, PersistentDataType.LONG, now);
                if (now - seen > limit) {
                    dmg.remove(wi.getUniqueId());
                    wi.remove();
                    Bukkit.broadcast(JiangHu.PREFIX.append(Component.text(name(kind), color(kind))).append(Component.text(" 太久没人理，消散了。", NamedTextColor.GRAY)));
                }
            }
    }
}
