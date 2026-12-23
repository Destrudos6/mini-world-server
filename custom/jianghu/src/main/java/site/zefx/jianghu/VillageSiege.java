package site.zefx.jianghu;

import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import net.kyori.adventure.text.format.TextDecoration;
import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.Sound;
import org.bukkit.World;
import org.bukkit.attribute.Attribute;
import org.bukkit.attribute.AttributeInstance;
import org.bukkit.entity.Entity;
import org.bukkit.entity.EntityType;
import org.bukkit.entity.IronGolem;
import org.bukkit.entity.LivingEntity;
import org.bukkit.entity.Mob;
import org.bukkit.entity.Player;
import org.bukkit.entity.Projectile;
import org.bukkit.entity.Skeleton;
import org.bukkit.entity.Zombie;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.entity.CreatureSpawnEvent;
import org.bukkit.event.entity.EntityDamageByEntityEvent;
import org.bukkit.event.entity.EntityDeathEvent;
import org.bukkit.event.entity.EntityRemoveEvent;
import org.bukkit.event.world.EntitiesLoadEvent;
import org.bukkit.inventory.EquipmentSlot;
import org.bukkit.inventory.ItemStack;
import org.bukkit.persistence.PersistentDataType;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/** 守村战：到期预警、盗匪生成、参与者记录、胜负结算与进度惩罚。 */
final class VillageSiege implements Listener {
    static final int DEFAULT_EVERY_DAYS = 5;
    static final int DEFAULT_TRIGGER_RADIUS = 64;
    static final int DEFAULT_WARNING_SECONDS = 10;
    static final int DEFAULT_DURATION_SECONDS = 180;
    static final int DEFAULT_BASE_RAIDERS = 4;
    static final int DEFAULT_RAIDERS_PER_PROJECT = 1;
    static final int DEFAULT_MAX_RAIDERS = 10;
    static final int DEFAULT_WIN_REP = 15;
    static final int DEFAULT_WIN_COINS = 15;
    static final double DEFAULT_FAIL_PROGRESS_LOSS = 0.2;
    private static final int[][] SPAWN_OFFSETS = {{24, -2}, {-24, -2}, {4, 25}, {-4, -25}};

    private final VillageManager manager;
    private final JiangHu plugin;

    VillageSiege(VillageManager manager) {
        this.manager = manager;
        this.plugin = manager.plugin;
    }

    boolean enabled() {
        return manager.cfgBool("siege.enabled", true);
    }

    int triggerRadius() {
        return Math.max(1, manager.cfgInt("siege.trigger-radius", DEFAULT_TRIGGER_RADIUS));
    }

    int warningSeconds() {
        return Math.max(1, manager.cfgInt("siege.warning-seconds", DEFAULT_WARNING_SECONDS));
    }

    int durationSeconds() {
        return Math.max(1, manager.cfgInt("siege.duration-seconds", DEFAULT_DURATION_SECONDS));
    }

    int baseRaiders() {
        return Math.max(0, manager.cfgInt("siege.base-raiders", DEFAULT_BASE_RAIDERS));
    }

    int raidersPerProject() {
        return Math.max(0, manager.cfgInt("siege.raiders-per-project", DEFAULT_RAIDERS_PER_PROJECT));
    }

    int maxRaiders() {
        return Math.max(1, manager.cfgInt("siege.max-raiders", DEFAULT_MAX_RAIDERS));
    }

    int winRep() {
        return Math.max(0, manager.cfgInt("siege.win-rep", DEFAULT_WIN_REP));
    }

    int winCoins() {
        return Math.max(0, manager.cfgInt("siege.win-coins", DEFAULT_WIN_COINS));
    }

    double failProgressLoss() {
        return Math.max(0.0, Math.min(1.0, manager.cfgDouble("siege.fail-progress-loss", DEFAULT_FAIL_PROGRESS_LOSS)));
    }

    int plannedRaiders(Village v) {
        int normalDone = 0;
        for (VillageBlueprints.ProjectDef d : manager.defs(v)) {
            if (d.wonder) continue;
            ProjectState ps = v.projects.get(d.id);
            if (ps != null && ps.stage >= 3) normalDone++;
        }
        return Math.min(maxRaiders(), baseRaiders() + normalDone * raidersPerProject());
    }

    String statusLine(Village v) {
        if (v == null || v.siege == null) return "未安排";
        SiegeState s = v.siege;
        if (s.active) {
            long left = Math.max(0, (s.end - System.currentTimeMillis() + 999L) / 1000L);
            World w = manager.world(v);
            String raiderPart = "";
            if (w != null && w.isChunkLoaded(v.x >> 4, v.z >> 4)) raiderPart = " · 盗匪 " + aliveRaiders(v, w) + " 只";
            return "进行中 · 剩余 " + left + " 秒" + raiderPart + " · 参与者 " + s.participants.size() + " 人";
        }
        if (s.warning) return "预警中 · 盗匪即将来袭";
        int left = Math.max(0, s.nextDay - manager.todayEpochDay());
        return "下次 " + manager.dayText(s.nextDay) + "（" + left + " 天后）";
    }

    // ---------- 定时调度 ----------
    void tick(int tickCount) {
        long now = System.currentTimeMillis();
        for (Village v : new ArrayList<>(manager.villages())) {
            if (v.siege == null) continue;
            if (v.siege.active) {
                World w = manager.world(v);
                if (w == null) continue;
                if (!w.isChunkLoaded(v.x >> 4, v.z >> 4)) {
                    v.siege.end += 1000L;
                    continue;
                }
                if (aliveRaiders(v, w) <= 0) {
                    win(v);
                } else if (now >= v.siege.end) {
                    fail(v);
                }
                continue;
            }
            if (!enabled() || v.siege.warning) continue;
            if (tickCount % 5 != 1) continue;
            if (manager.todayEpochDay() < v.siege.nextDay) continue;
            if (!playerNear(v)) continue;
            startWarning(v);
        }
    }

    private boolean playerNear(Village v) {
        World w = manager.world(v);
        if (w == null) return false;
        double r2 = (double) triggerRadius() * triggerRadius();
        for (Player p : Bukkit.getOnlinePlayers()) {
            if (p.getWorld() != w) continue;
            double dx = p.getLocation().getX() - (v.x + 0.5);
            double dz = p.getLocation().getZ() - (v.z + 0.5);
            if (dx * dx + dz * dz <= r2) return true;
        }
        return false;
    }

    private void startWarning(Village v) {
        int sec = warningSeconds();
        manager.cancelWarning(v);
        v.siege.warning = true;
        v.siege.warningStart = System.currentTimeMillis();
        Bukkit.broadcast(Component.text("[文化村庄] 警报：盗匪将在 " + sec + " 秒后袭击「" + v.name + "」！", NamedTextColor.RED));
        World w = manager.world(v);
        if (w != null) {
            Location c = new Location(w, v.x + 0.5, v.y + 1.0, v.z + 0.5);
            for (Player p : w.getPlayers()) {
                if (p.getLocation().distanceSquared(c) <= 128.0 * 128.0) {
                    p.playSound(p.getLocation(), Sound.EVENT_RAID_HORN, 1.0f, 1.0f);
                }
            }
        }
        v.siege.warningTask = Bukkit.getScheduler().runTaskLater(plugin, () -> {
            Village cur = manager.village(v.id);
            if (cur == null || cur.siege == null || !cur.siege.warning) return;
            cur.siege.warning = false;
            cur.siege.warningTask = -1;
            if (!enabled()) return;
            World ww = manager.world(cur);
            if (ww == null || !ww.isChunkLoaded(cur.x >> 4, cur.z >> 4)) return;
            startBattle(cur, durationSeconds());
        }, sec * 20L).getTaskId();
        manager.save();
    }

    // ---------- 开战/中止/计划 ----------
    boolean manualStart(Village v, int seconds) {
        if (v == null) return false;
        if (v.siege == null) v.siege = new SiegeState();
        if (v.siege.active) return false;
        World w = manager.world(v);
        if (w == null) return false;
        if (!w.isChunkLoaded(v.x >> 4, v.z >> 4)) return false;
        manager.cancelWarning(v);
        return startBattle(v, seconds);
    }

    boolean startBattle(Village v, int seconds) {
        World w = manager.world(v);
        if (w == null) return false;
        if (v.siege == null) v.siege = new SiegeState();
        if (v.siege.active) return false;
        manager.cancelWarning(v);
        v.siege.warning = false;
        v.siege.warningTask = -1;
        removeRaiders(v);
        manager.alignVillage(v);
        healGuards(v, w);
        long now = System.currentTimeMillis();
        int dur = Math.max(1, seconds);
        v.siege.active = true;
        v.siege.start = now;
        v.siege.end = now + dur * 1000L;
        v.siege.participants.clear();
        v.siege.raiders.clear();
        int count = plannedRaiders(v);
        for (int i = 0; i < count; i++) spawnRaider(v, w, i);
        manager.save();
        Bukkit.broadcast(Component.text("[文化村庄] 盗匪开始袭击「" + v.name + "」！在限时内清完盗匪。", NamedTextColor.RED));
        v.addChronicle("[" + manager.dayText(manager.todayEpochDay()) + "] 守村战开始：盗匪来袭（限时 " + dur + " 秒）");
        manager.updateBoard(v);
        return true;
    }

    void abort(Village v) {
        if (v == null || v.siege == null) return;
        removeRaiders(v);
        manager.cancelWarning(v);
        v.siege.active = false;
        v.siege.participants.clear();
        v.siege.raiders.clear();
        v.siege.start = 0;
        v.siege.end = 0;
        v.siege.nextDay = manager.todayEpochDay() + manager.everyDays();
        manager.save();
    }

    void schedule(Village v, int days) {
        if (v == null || v.siege == null) return;
        v.siege.nextDay = manager.todayEpochDay() + Math.max(0, days);
        manager.save();
    }

    private void healGuards(Village v, World w) {
        for (UUID u : new ArrayList<>(v.guards)) {
            Entity e = w.getEntity(u);
            if (!(e instanceof IronGolem g) || !g.isValid() || g.isDead()) continue;
            AttributeInstance attr = g.getAttribute(Attribute.MAX_HEALTH);
            double max = attr == null ? g.getHealth() : attr.getValue();
            if (max > 0 && g.getHealth() < max) g.setHealth(max);
        }
    }

    private void spawnRaider(Village v, World w, int i) {
        try {
            EntityType type = (i % 2 == 0) ? EntityType.ZOMBIE : EntityType.SKELETON;
            int[] off = SPAWN_OFFSETS[i % 4];
            int dx = off[0], dz = off[1];
            if (i >= 4) {
                dx += (i % 2 == 0) ? 2 : -2;
                dz += ((i / 4) % 2 == 0) ? 2 : -2;
            }
            int wx = v.x + dx, wz = v.z + dz;
            int wy = w.getHighestBlockAt(wx, wz).getY() + 1;
            Location loc = new Location(w, wx + 0.5, wy, wz + 0.5);
            Entity ent = w.spawnEntity(loc, type, CreatureSpawnEvent.SpawnReason.CUSTOM);
            if (!(ent instanceof LivingEntity le)) {
                if (ent != null) ent.remove();
                return;
            }
            le.setPersistent(true);
            le.setRemoveWhenFarAway(false);
            le.customName(Component.text("劫掠者", NamedTextColor.RED).decoration(TextDecoration.ITALIC, false));
            le.setCustomNameVisible(true);
            if (le instanceof Mob mob) mob.setCanPickupItems(false);
            var eq = le.getEquipment();
            if (eq != null) {
                try {
                    eq.setHelmet(new ItemStack(Material.LEATHER_HELMET));
                    eq.setDropChance(EquipmentSlot.HEAD, 0f);
                    if (le instanceof Zombie) {
                        eq.setItemInMainHand(new ItemStack(Material.WOODEN_SWORD));
                        eq.setDropChance(EquipmentSlot.HAND, 0f);
                    } else if (le instanceof Skeleton) {
                        eq.setItemInMainHand(new ItemStack(Material.BOW));
                        eq.setDropChance(EquipmentSlot.HAND, 0f);
                    }
                } catch (Throwable ignored) {
                }
            }
            var pdc = le.getPersistentDataContainer();
            pdc.set(manager.keyVillageId, PersistentDataType.STRING, v.id);
            pdc.set(manager.keyRole, PersistentDataType.STRING, "raider");
            v.siege.raiders.add(le.getUniqueId());
        } catch (RuntimeException ex) {
            plugin.getLogger().warning("生成守村战盗匪失败：" + ex);
        }
    }

    /** 未加载区块里的盗匪状态未知，按存活处理，避免整个区块卸载时被误判为已清完。 */
    static boolean raiderAlive(boolean loaded, boolean valid, boolean dead) {
        if (!loaded) return true;
        return valid && !dead;
    }

    private int aliveRaiders(Village v, World w) {
        if (w == null || !w.isChunkLoaded(v.x >> 4, v.z >> 4)) return 0;
        int n = 0;
        for (UUID u : new ArrayList<>(v.siege.raiders)) {
            Entity e = w.getEntity(u);
            if (e == null) {
                if (raiderAlive(false, false, false)) n++;
                continue;
            }
            if (!"raider".equals(manager.roleOf(e)) || !v.id.equals(manager.villageIdOf(e))) {
                v.siege.raiders.remove(u);
                continue;
            }
            if (raiderAlive(true, e.isValid(), e.isDead())) n++;
            else v.siege.raiders.remove(u);
        }
        return n;
    }

    private void removeRaiders(Village v) {
        if (v == null || v.siege == null) return;
        World w = manager.world(v);
        if (w != null) {
            for (UUID u : new ArrayList<>(v.siege.raiders)) {
                Entity e = w.getEntity(u);
                if (e != null && e.isValid() && !e.isDead()) e.remove();
            }
            if (w.isChunkLoaded(v.x >> 4, v.z >> 4)) {
                Location c = new Location(w, v.x + 0.5, v.y + 1.0, v.z + 0.5);
                for (Entity e : w.getNearbyEntities(c, 96, 96, 96)) {
                    if (e instanceof Player) continue;
                    if ("raider".equals(manager.roleOf(e)) && v.id.equals(manager.villageIdOf(e))) e.remove();
                }
            }
        }
        v.siege.raiders.clear();
    }

    // ---------- 结算 ----------
    private String nameOf(UUID u) {
        Player online = Bukkit.getPlayer(u);
        if (online != null) return online.getName();
        PlayerVillageData d = manager.dataOf(u);
        return d == null || d.name == null ? "" : d.name;
    }

    private void win(Village v) {
        removeRaiders(v);
        v.siege.active = false;
        v.siege.nextDay = manager.todayEpochDay() + manager.everyDays();
        int rep = winRep();
        int coins = winCoins();
        List<String> names = new ArrayList<>();
        for (UUID u : new ArrayList<>(v.siege.participants)) {
            String name = nameOf(u);
            if (name.isBlank()) name = u.toString().substring(0, 8);
            names.add(name);
            manager.addRep(v, u, name, rep, "siege-win");
            if (coins > 0) manager.trades.grantCoins(u, name, coins, "守村战奖励");
            Player online = Bukkit.getPlayer(u);
            if (online != null) {
                JiangHu.msg(online, "&a守村战胜利！声望 +" + rep + "，金币 +" + coins);
                online.playSound(online.getLocation(), Sound.ENTITY_PLAYER_LEVELUP, 0.8f, 1.2f);
            }
        }
        String who = names.isEmpty() ? "无" : String.join("、", names);
        Bukkit.broadcast(Component.text("[文化村庄] 「" + v.name + "」守住了！参与者：" + who, NamedTextColor.GOLD));
        v.addChronicle("[" + manager.dayText(manager.todayEpochDay()) + "] 守村战胜利：击退盗匪（参与者 "
                + names.size() + " 人）");
        v.siege.participants.clear();
        v.siege.raiders.clear();
        v.siege.start = 0;
        v.siege.end = 0;
        manager.save();
        manager.updateBoard(v);
        manager.alignVillage(v);
    }

    private void fail(Village v) {
        removeRaiders(v);
        v.siege.active = false;
        v.siege.nextDay = manager.todayEpochDay() + manager.everyDays();
        if (!"done".equals(v.current)) {
            VillageBlueprints.ProjectDef def = manager.currentDef(v);
            ProjectState ps = def == null ? null : v.projects.get(def.id);
            double loss = failProgressLoss();
            if (ps != null && ps.stage < 3 && ps.progress != null && loss > 0) {
                for (Map.Entry<Material, Integer> e : ps.progress.entrySet()) {
                    int have = e.getValue() == null ? 0 : e.getValue();
                    if (have <= 0) continue;
                    int deduct = Math.max(1, (int) Math.ceil(have * loss));
                    e.setValue(Math.max(0, have - deduct));
                }
            }
        }
        Bukkit.broadcast(Component.text("[文化村庄] 「" + v.name + "」守村战失利，建设进度受损！", NamedTextColor.RED));
        for (UUID u : new ArrayList<>(v.siege.participants)) {
            Player online = Bukkit.getPlayer(u);
            if (online != null) JiangHu.msg(online, "&c守村战失利，村庄建设进度受损");
        }
        v.addChronicle("[" + manager.dayText(manager.todayEpochDay()) + "] 守村战失利：建设进度受损");
        v.siege.participants.clear();
        v.siege.raiders.clear();
        v.siege.start = 0;
        v.siege.end = 0;
        manager.save();
        manager.updateBoard(v);
        manager.alignVillage(v);
    }

    // ---------- 参与者 ----------
    private Player attackerOf(Entity damager) {
        if (damager instanceof Player p) return p;
        if (damager instanceof Projectile proj && proj.getShooter() instanceof Player p) return p;
        return null;
    }

    private void record(Entity victim, Player attacker) {
        if (attacker == null || victim == null) return;
        if (!"raider".equals(manager.roleOf(victim))) return;
        Village v = manager.villageOfEntity(victim);
        if (v == null || v.siege == null || !v.siege.active) return;
        if (!v.siege.raiders.contains(victim.getUniqueId())) return;
        if (v.siege.participants.add(attacker.getUniqueId())) manager.save();
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = false)
    public void onDamage(EntityDamageByEntityEvent e) {
        record(e.getEntity(), attackerOf(e.getDamager()));
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = false)
    public void onDeath(EntityDeathEvent e) {
        Entity ent = e.getEntity();
        record(ent, e.getEntity().getKiller());
        if ("raider".equals(manager.roleOf(ent))) {
            Village v = manager.villageOfEntity(ent);
            if (v != null && v.siege != null) v.siege.raiders.remove(ent.getUniqueId());
        }
    }

    @EventHandler
    public void onRemove(EntityRemoveEvent e) {
        if (e.getCause() == EntityRemoveEvent.Cause.UNLOAD) return;
        Entity ent = e.getEntity();
        if (!"raider".equals(manager.roleOf(ent))) return;
        Village v = manager.villageOfEntity(ent);
        if (v != null && v.siege != null) v.siege.raiders.remove(ent.getUniqueId());
    }

    private void handleLoadedRaider(Entity en) {
        String vid = manager.villageIdOf(en);
        Village v = manager.village(vid);
        boolean keep = v != null && v.siege != null && v.siege.active
                && v.world.equals(en.getWorld().getName())
                && v.siege.raiders.contains(en.getUniqueId());
        if (!keep) {
            en.remove();
            return;
        }
        if (en instanceof Mob mob) mob.setCanPickupItems(false);
        if (en instanceof LivingEntity le) {
            le.setPersistent(true);
            le.setRemoveWhenFarAway(false);
        }
    }

    @EventHandler
    public void onEntitiesLoad(EntitiesLoadEvent e) {
        for (Entity en : e.getEntities()) {
            if ("raider".equals(manager.roleOf(en))) handleLoadedRaider(en);
        }
    }

    /** 开服/恢复后懒清理已经加载区块里的无主盗匪；未加载区块的等 EntitiesLoadEvent 再清。 */
    void recoverOrphans() {
        for (World w : Bukkit.getWorlds()) {
            for (Entity en : new ArrayList<>(w.getEntities())) {
                if ("raider".equals(manager.roleOf(en))) handleLoadedRaider(en);
            }
        }
    }

    // ---------- 自检 ----------
    List<String> lintConfig() {
        List<String> errs = new ArrayList<>();
        if (manager.cfgInt("siege.every-days", DEFAULT_EVERY_DAYS) < 1) errs.add("守村战：every-days 必须 ≥ 1");
        if (manager.cfgInt("siege.trigger-radius", DEFAULT_TRIGGER_RADIUS) < 1) errs.add("守村战：trigger-radius 必须 ≥ 1");
        if (manager.cfgInt("siege.warning-seconds", DEFAULT_WARNING_SECONDS) < 1) errs.add("守村战：warning-seconds 必须 ≥ 1");
        if (manager.cfgInt("siege.duration-seconds", DEFAULT_DURATION_SECONDS) < 1) errs.add("守村战：duration-seconds 必须 ≥ 1");
        if (manager.cfgInt("siege.base-raiders", DEFAULT_BASE_RAIDERS) < 0) errs.add("守村战：base-raiders 不能为负");
        if (manager.cfgInt("siege.raiders-per-project", DEFAULT_RAIDERS_PER_PROJECT) < 0) errs.add("守村战：raiders-per-project 不能为负");
        int maxR = manager.cfgInt("siege.max-raiders", DEFAULT_MAX_RAIDERS);
        if (maxR < 1) errs.add("守村战：max-raiders 必须 ≥ 1");
        if (manager.cfgInt("siege.win-rep", DEFAULT_WIN_REP) < 0) errs.add("守村战：win-rep 不能为负");
        if (manager.cfgInt("siege.win-coins", DEFAULT_WIN_COINS) < 0) errs.add("守村战：win-coins 不能为负");
        double loss = manager.cfgDouble("siege.fail-progress-loss", DEFAULT_FAIL_PROGRESS_LOSS);
        if (!(loss >= 0.0 && loss <= 1.0)) errs.add("守村战：fail-progress-loss 必须在 0..1");
        return errs;
    }

    static List<String> lintStatic() {
        List<String> errs = new ArrayList<>();
        if (DEFAULT_EVERY_DAYS < 1) errs.add("守村战：默认周期必须 ≥ 1");
        if (DEFAULT_TRIGGER_RADIUS < 1) errs.add("守村战：默认触发半径必须 ≥ 1");
        if (DEFAULT_WARNING_SECONDS < 1) errs.add("守村战：默认预警秒数必须 ≥ 1");
        if (DEFAULT_DURATION_SECONDS < 1) errs.add("守村战：默认战斗时限必须 ≥ 1");
        if (DEFAULT_BASE_RAIDERS < 0) errs.add("守村战：默认盗匪数不能为负");
        if (DEFAULT_RAIDERS_PER_PROJECT < 0) errs.add("守村战：默认每项目盗匪数不能为负");
        if (DEFAULT_MAX_RAIDERS < 1 || DEFAULT_MAX_RAIDERS < DEFAULT_BASE_RAIDERS)
            errs.add("守村战：默认盗匪上限不合法");
        if (DEFAULT_WIN_REP < 0 || DEFAULT_WIN_COINS < 0) errs.add("守村战：默认奖励不能为负");
        if (!(DEFAULT_FAIL_PROGRESS_LOSS > 0.0 && DEFAULT_FAIL_PROGRESS_LOSS <= 1.0))
            errs.add("守村战：默认失败扣进度比例不合法");
        if (SPAWN_OFFSETS.length != 4) errs.add("守村战：盗匪生成点不是 4 个");
        for (int[] off : SPAWN_OFFSETS) {
            if (off == null || off.length < 2) {
                errs.add("守村战：盗匪生成点定义无效");
                continue;
            }
            for (int i = 0; i < 3; i++) {
                int[] m = marker(i);
                if (m != null && m.length >= 3 && off[0] == m[0] && off[1] == m[2])
                    errs.add("守村战：盗匪生成点与标记柱重叠");
            }
        }
        return errs;
    }

    private static int[] marker(int i) {
        return switch (i) {
            case 0 -> VillageBlueprints.MARK_SOUTH;
            case 1 -> VillageBlueprints.MARK_EAST;
            case 2 -> VillageBlueprints.MARK_WEST;
            default -> null;
        };
    }
}
