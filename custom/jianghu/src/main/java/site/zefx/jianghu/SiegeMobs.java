package site.zefx.jianghu;

import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import org.bukkit.Bukkit;
import org.bukkit.GameMode;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.Particle;
import org.bukkit.Sound;
import org.bukkit.World;
import org.bukkit.block.Block;
import org.bukkit.block.BlockFace;
import org.bukkit.block.data.Bisected;
import org.bukkit.block.data.type.Door;
import org.bukkit.entity.Creeper;
import org.bukkit.entity.Enemy;
import org.bukkit.entity.Entity;
import org.bukkit.entity.EntityType;
import org.bukkit.entity.LivingEntity;
import org.bukkit.entity.Mob;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.entity.CreatureSpawnEvent;
import org.bukkit.event.entity.EntityDamageByEntityEvent;
import org.bukkit.event.entity.EntityDeathEvent;
import org.bukkit.event.entity.EntityExplodeEvent;
import org.bukkit.event.entity.EntityPickupItemEvent;
import org.bukkit.event.entity.EntityTargetEvent;
import org.bukkit.event.entity.ExplosionPrimeEvent;
import org.bukkit.event.entity.PlayerDeathEvent;
import org.bukkit.event.player.PlayerChangedWorldEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.event.player.PlayerTeleportEvent;
import org.bukkit.event.world.EntitiesLoadEvent;
import org.bukkit.inventory.EquipmentSlot;
import org.bukkit.inventory.ItemStack;
import org.bukkit.persistence.PersistentDataType;
import org.bukkit.util.Vector;

import java.util.EnumSet;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Iterator;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/**
 * 常态化攻城怪物：
 * <ul>
 *   <li>普通主世界带工具怪（僵尸、骷髅、掠夺者等能捡装备的敌对怪）：看到在线玩家后记住最后目击位置；
 *       玩家躲到方块后面时仍会朝那个方向寻路，并用手里对应的工具拆挡路的方块；拆够上限或长时间没再看到玩家就清空仇恨。</li>
 *   <li>攻城苦力怕：约普通苦力怕 1.7 倍，仅在先看到在线玩家、获得仇恨后才靠近并引爆炸墙；玩家下线/走远/仇恨过期会取消。</li>
 * </ul>
 * 不记录也不判断方块是谁放的；领地内（GriefPrevention）和文化村庄保护范围内不拆也不炸，作为绝对安全据点。
 */
final class SiegeMobs implements Listener {
    private static final Set<EntityType> TOOL_TYPES = EnumSet.of(
            EntityType.ZOMBIE, EntityType.HUSK, EntityType.DROWNED, EntityType.ZOMBIE_VILLAGER,
            EntityType.SKELETON, EntityType.STRAY, EntityType.BOGGED, EntityType.PARCHED,
            EntityType.PILLAGER, EntityType.VINDICATOR, EntityType.ILLUSIONER,
            EntityType.PIGLIN, EntityType.ZOMBIFIED_PIGLIN, EntityType.PIGLIN_BRUTE);

    private static final Set<Material> NEVER_BREAK = EnumSet.of(
            Material.BEDROCK, Material.BARRIER, Material.COMMAND_BLOCK, Material.REPEATING_COMMAND_BLOCK,
            Material.CHAIN_COMMAND_BLOCK, Material.STRUCTURE_BLOCK, Material.JIGSAW, Material.END_PORTAL_FRAME,
            Material.END_PORTAL, Material.NETHER_PORTAL, Material.REINFORCED_DEEPSLATE, Material.OBSIDIAN,
            Material.CRYING_OBSIDIAN, Material.ANCIENT_DEBRIS, Material.SPAWNER, Material.TRIAL_SPAWNER,
            Material.VAULT);

    private enum ToolKind { AXE, PICKAXE, SHOVEL, HOE, SWORD, OTHER }

    private static final class Memory {
        UUID player;
        Location lastSeen;
        long expireAt;
        int broken;
        long nextBreak;
        long nextPath;
        boolean fuseStarted;
    }

    private final JiangHu plugin;
    private final NamespacedKey creeperKey;
    private final NamespacedKey toolKey;
    private final NamespacedKey spiritKey;
    private final Map<UUID, Memory> memories = new HashMap<>();
    private final Set<UUID> tracked = new HashSet<>();
    private long tickCount;
    private long lastScan;

    SiegeMobs(JiangHu plugin) {
        this.plugin = plugin;
        this.creeperKey = new NamespacedKey(plugin, "siege_creeper");
        this.toolKey = new NamespacedKey(plugin, "siege_tool");
        this.spiritKey = new NamespacedKey(plugin, "spirit_owner");
        Bukkit.getScheduler().runTaskTimer(plugin, this::tick, 20L, 5L);
    }

    // ---------- 配置 ----------
    private double cfg(String k, double def) {
        return plugin.getConfig().getDouble("siege." + k, def);
    }

    private boolean enabled() {
        return plugin.getConfig().getBoolean("siege.enabled", true);
    }

    // ---------- 通用判断 ----------
    private boolean inSiegeWorld(World w) {
        if (w == null || w.getEnvironment() != World.Environment.NORMAL) return false;
        return plugin.twilight == null || !plugin.twilight.is(w);
    }

    private boolean isSpirit(Entity e) {
        return e.getPersistentDataContainer().has(spiritKey, PersistentDataType.STRING);
    }

    private static boolean isBoss(EntityType t) {
        return MoonItems.BOSSES.contains(t);
    }

    private static boolean naturalLike(CreatureSpawnEvent.SpawnReason r) {
        return r == CreatureSpawnEvent.SpawnReason.NATURAL || r == CreatureSpawnEvent.SpawnReason.REINFORCEMENTS
                || r == CreatureSpawnEvent.SpawnReason.PATROL || r == CreatureSpawnEvent.SpawnReason.RAID
                || r == CreatureSpawnEvent.SpawnReason.VILLAGE_INVASION || r == CreatureSpawnEvent.SpawnReason.JOCKEY;
    }

    private boolean isVillageEntity(Entity e) {
        if (e == null || plugin.villages == null) return false;
        String role = plugin.villages.roleOf(e);
        return "raider".equals(role) || "lost_item".equals(role);
    }

    private boolean toolEligible(Entity e) {
        if (e == null || isVillageEntity(e)) return false;
        if (!(e instanceof Mob m) || !(e instanceof Enemy) || m instanceof Creeper) return false;
        if (isBoss(m.getType()) || isSpirit(m) || !inSiegeWorld(m.getWorld())) return false;
        if (TOOL_TYPES.contains(m.getType())) return true;
        // 其他本身就能捡装备、带手槽的主世界敌对怪也一并接入（例如后续版本新增的怪）
        return m.getCanPickupItems() && m.getEquipment() != null;
    }

    private void markToolMob(Mob m) {
        if (!toolEligible(m)) return;
        m.setCanPickupItems(true);
        if (!m.getPersistentDataContainer().has(toolKey, PersistentDataType.BYTE))
            m.getPersistentDataContainer().set(toolKey, PersistentDataType.BYTE, (byte) 1);
        tracked.add(m.getUniqueId());
    }

    private void markSiegeCreeper(Creeper c) {
        if (!inSiegeWorld(c.getWorld())) return;
        c.getPersistentDataContainer().set(creeperKey, PersistentDataType.BYTE, (byte) 1);
        double scale = Math.max(1.5, Math.min(2.0, cfg("creeper-scale", 1.7)));
        var attr = c.getAttribute(org.bukkit.attribute.Attribute.SCALE);
        if (attr != null) attr.setBaseValue(Math.max(1, attr.getBaseValue()) * scale);
        c.setExplosionRadius(Math.max(3, Math.min(8, (int) Math.round(cfg("creeper-explosion-radius", 5)))));
        c.setMaxFuseTicks(Math.max(20, (int) Math.round(cfg("creeper-fuse-ticks", 50))));
        c.customName(Component.text("攻城苦力怕", NamedTextColor.DARK_RED));
        c.setCustomNameVisible(true);
        tracked.add(c.getUniqueId());
    }

    private void trackExisting(Entity e) {
        if (!inSiegeWorld(e.getWorld())) return;
        if (e instanceof Creeper c && c.getPersistentDataContainer().has(creeperKey, PersistentDataType.BYTE)) {
            tracked.add(c.getUniqueId());
        } else if (toolEligible(e)) {
            markToolMob((Mob) e);
        }
    }

    // ---------- 事件：刷怪、加载、拾取、目标 ----------
    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onSpawn(CreatureSpawnEvent e) {
        if (!enabled() || !inSiegeWorld(e.getLocation().getWorld())) return;
        LivingEntity m = e.getEntity();
        if (isSpirit(m) || isBoss(m.getType())) return;
        var why = e.getSpawnReason();
        if (why == CreatureSpawnEvent.SpawnReason.CUSTOM || why == CreatureSpawnEvent.SpawnReason.COMMAND
                || why == CreatureSpawnEvent.SpawnReason.SPAWNER_EGG || why == CreatureSpawnEvent.SpawnReason.TRIAL_SPAWNER) return;
        if (m instanceof Creeper c && naturalLike(why)) {
            double chance = cfg("creeper-chance", 0.22);
            if (chance > 0 && Math.random() < chance) markSiegeCreeper(c);
            return;
        }
        if (toolEligible(m)) markToolMob((Mob) m);
    }

    @EventHandler
    public void onEntitiesLoad(EntitiesLoadEvent e) {
        if (!enabled() || !inSiegeWorld(e.getWorld())) return;
        for (Entity en : e.getEntities()) trackExisting(en);
    }

    @EventHandler(ignoreCancelled = true)
    public void onPickup(EntityPickupItemEvent e) {
        if (!enabled() || !(e.getEntity() instanceof Mob m)) return;
        if (m instanceof Creeper || isVillageEntity(m) || !inSiegeWorld(m.getWorld())) return;
        ItemStack it = e.getItem().getItemStack();
        if (it == null || it.getType().isAir()) return;
        if (toolEligible(m) && toolKind(it) != ToolKind.OTHER) {
            markToolMob(m);
        }
    }

    private static ToolKind toolKind(ItemStack it) {
        if (it == null) return ToolKind.OTHER;
        String n = it.getType().name();
        if (n.endsWith("_AXE")) return ToolKind.AXE;
        if (n.endsWith("_PICKAXE")) return ToolKind.PICKAXE;
        if (n.endsWith("_SHOVEL")) return ToolKind.SHOVEL;
        if (n.endsWith("_HOE")) return ToolKind.HOE;
        if (n.endsWith("_SWORD")) return ToolKind.SWORD;
        return ToolKind.OTHER;
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onTarget(EntityTargetEvent e) {
        if (!enabled() || !(e.getTarget() instanceof Player p)) return;
        if (!(e.getEntity() instanceof LivingEntity mob)) return;
        if (!inSiegeWorld(mob.getWorld()) || isSpirit(mob)) return;
        if (mob instanceof Creeper c && c.getPersistentDataContainer().has(creeperKey, PersistentDataType.BYTE)) {
            acquire(c, p, false);
        } else if (toolEligible(mob)) {
            markToolMob((Mob) mob);
            acquire(mob, p, false);
        }
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onDamagedByPlayer(EntityDamageByEntityEvent e) {
        if (!enabled() || !(e.getDamager() instanceof Player p)) return;
        if (!(e.getEntity() instanceof LivingEntity mob) || !inSiegeWorld(mob.getWorld()) || isSpirit(mob)) return;
        if (mob instanceof Creeper c && c.getPersistentDataContainer().has(creeperKey, PersistentDataType.BYTE)) {
            acquire(c, p, true);
        } else if (toolEligible(mob)) {
            markToolMob((Mob) mob);
            acquire(mob, p, true);
        }
        if (mob instanceof Mob m && (m.getTarget() == null || !m.getTarget().getUniqueId().equals(p.getUniqueId()))) {
            try { m.setTarget(p); } catch (Throwable ignored) {}
        }
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void onPrime(ExplosionPrimeEvent e) {
        if (!(e.getEntity() instanceof Creeper c) || !c.getPersistentDataContainer().has(creeperKey, PersistentDataType.BYTE)) return;
        e.setFire(false);
        e.setRadius((float) Math.max(3, Math.min(8, cfg("creeper-explosion-radius", 5))));
        Memory mem = memories.get(c.getUniqueId());
        if (mem == null || !valid(c, mem, cfg("creeper-lose-range", 32.0))) {
            // 没有有效玩家仇恨，绝不能自己炸
            e.setCancelled(true);
            cancelFuse(c);
            memories.remove(c.getUniqueId());
            return;
        }
        if (plugin.moonItems.inAnyClaim(c.getLocation())) {
            e.setCancelled(true);
            cancelFuse(c);
            clearAggro(c, mem.player);
        }
    }

    @EventHandler(priority = EventPriority.LOWEST)
    public void onExplode(EntityExplodeEvent e) {
        if (!(e.getEntity() instanceof Creeper c) || !c.getPersistentDataContainer().has(creeperKey, PersistentDataType.BYTE)) return;
        e.blockList().removeIf(b -> plugin.moonItems.inAnyClaim(b.getLocation()));
    }

    @EventHandler
    public void onDeath(EntityDeathEvent e) {
        UUID id = e.getEntity().getUniqueId();
        memories.remove(id);
        tracked.remove(id);
    }

    // ---------- 玩家离线/死亡/传送清理 ----------
    private void forgetPlayer(UUID playerId) {
        Iterator<Map.Entry<UUID, Memory>> it = memories.entrySet().iterator();
        while (it.hasNext()) {
            var en = it.next();
            if (!en.getValue().player.equals(playerId)) continue;
            Entity e = Bukkit.getEntity(en.getKey());
            if (e instanceof Creeper c) cancelFuse(c);
            if (e instanceof Mob m && m.getTarget() != null && m.getTarget().getUniqueId().equals(playerId)) m.setTarget(null);
            it.remove();
        }
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void onQuit(PlayerQuitEvent e) {
        forgetPlayer(e.getPlayer().getUniqueId());
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void onDeath(PlayerDeathEvent e) {
        forgetPlayer(e.getEntity().getUniqueId());
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void onWorldChange(PlayerChangedWorldEvent e) {
        forgetPlayer(e.getPlayer().getUniqueId());
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onTeleport(PlayerTeleportEvent e) {
        if (e.getTo() == null) return;
        UUID id = e.getPlayer().getUniqueId();
        double lose = cfg("lose-range", 32.0);
        Iterator<Map.Entry<UUID, Memory>> it = memories.entrySet().iterator();
        while (it.hasNext()) {
            var en = it.next();
            Memory mem = en.getValue();
            if (!mem.player.equals(id)) continue;
            if (mem.lastSeen == null || !mem.lastSeen.getWorld().equals(e.getTo().getWorld())
                    || mem.lastSeen.distanceSquared(e.getTo()) > lose * lose) {
                Entity ent = Bukkit.getEntity(en.getKey());
                if (ent instanceof Creeper c) cancelFuse(c);
                if (ent instanceof Mob m && m.getTarget() != null && m.getTarget().getUniqueId().equals(id)) m.setTarget(null);
                it.remove();
            }
        }
    }

    // ---------- 仇恨 ----------
    private void acquire(LivingEntity mob, Player p, boolean refreshNow) {
        if (p == null || !p.isOnline() || p.isDead() || p.getGameMode() == GameMode.CREATIVE || p.getGameMode() == GameMode.SPECTATOR) return;
        if (!inSiegeWorld(mob.getWorld()) || !p.getWorld().equals(mob.getWorld())) return;
        double lose = cfg(mob instanceof Creeper ? "creeper-lose-range" : "lose-range", 32.0);
        if (mob.getLocation().distanceSquared(p.getLocation()) > lose * lose) return;
        long now = System.currentTimeMillis();
        boolean creeper = mob instanceof Creeper;
        Memory mem = memories.get(mob.getUniqueId());
        if (mem == null) {
            mem = new Memory();
            mem.player = p.getUniqueId();
            memories.put(mob.getUniqueId(), mem);
            tracked.add(mob.getUniqueId());
        }
        mem.player = p.getUniqueId();
        synchronized (mem) {
            if (refreshNow || canSee(mob, p, creeper ? cfg("creeper-sight-range", 20) : cfg("sight-range", 20))) {
                mem.lastSeen = p.getLocation().clone();
                mem.expireAt = now + (long) ((creeper ? cfg("creeper-memory-seconds", 20) : cfg("memory-seconds", 20)) * 1000);
                mem.broken = 0;
            } else if (mem.lastSeen == null) {
                mem.lastSeen = p.getLocation().clone();
                mem.expireAt = now + (long) ((creeper ? cfg("creeper-memory-seconds", 20) : cfg("memory-seconds", 20)) * 1000);
            }
        }
    }

    private boolean canSee(LivingEntity mob, Player p, double range) {
        if (p == null || !p.isOnline() || p.isDead() || !p.getWorld().equals(mob.getWorld())) return false;
        if (p.getGameMode() == GameMode.CREATIVE || p.getGameMode() == GameMode.SPECTATOR) return false;
        double d2 = mob.getLocation().distanceSquared(p.getLocation());
        if (d2 > range * range) return false;
        try {
            return mob.hasLineOfSight(p);
        } catch (Throwable t) {
            return false;
        }
    }

    private boolean valid(LivingEntity mob, Memory mem, double lose) {
        if (mem == null || mem.player == null || mem.lastSeen == null) return false;
        if (System.currentTimeMillis() > mem.expireAt) return false;
        Player p = Bukkit.getPlayer(mem.player);
        if (p == null || !p.isOnline() || p.isDead()) return false;
        if (p.getGameMode() == GameMode.CREATIVE || p.getGameMode() == GameMode.SPECTATOR) return false;
        if (!p.getWorld().equals(mob.getWorld())) return false;
        return mob.getLocation().distanceSquared(p.getLocation()) <= lose * lose;
    }

    private void clearAggro(LivingEntity mob, UUID playerId) {
        Memory mem = memories.remove(mob.getUniqueId());
        if (mob instanceof Mob m) {
            if (m.getTarget() != null && (playerId == null || m.getTarget().getUniqueId().equals(playerId))) m.setTarget(null);
            if (!(mob instanceof Creeper)) {
                try { m.getPathfinder().stopPathfinding(); } catch (Throwable ignored) {}
            }
        }
        if (mob instanceof Creeper c) cancelFuse(c);
    }

    private void cancelFuse(Creeper c) {
        try {
            c.setFuseTicks(0);
            c.setIgnited(false);
        } catch (Throwable ignored) {
        }
    }

    // ---------- 主循环 ----------
    private void tick() {
        if (!enabled() || Bukkit.getOnlinePlayers().isEmpty()) return; // 空服不用扫描/追仇恨
        long now = System.currentTimeMillis();
        tickCount++;
        if (now - lastScan >= 2000) {
            lastScan = now;
            scan();
        }
        // 单次遍历：清理失效实体并更新活着的；不再先 fetch 一遍清理、再 fetch 一遍执行
        for (UUID id : new HashSet<>(tracked)) {
            Entity e = Bukkit.getEntity(id);
            if (!(e instanceof LivingEntity mob) || !mob.isValid() || mob.isDead()) {
                tracked.remove(id);
                memories.remove(id);
                continue;
            }
            if (!inSiegeWorld(mob.getWorld()) || isSpirit(mob)) continue;
            if (mob instanceof Creeper c && c.getPersistentDataContainer().has(creeperKey, PersistentDataType.BYTE)) {
                tickCreeper(c, now);
            } else if (toolEligible(mob)) {
                tickTool((Mob) mob, now);
            }
        }
    }

    private void scan() {
        for (World w : Bukkit.getWorlds()) {
            if (!inSiegeWorld(w)) continue;
            // 只扫敌对生物：Passive 动物、玩家和展示实体不用参与 2 秒一次的全量判断
            for (Enemy le : w.getEntitiesByClass(Enemy.class)) {
                if (le instanceof Creeper c && c.getPersistentDataContainer().has(creeperKey, PersistentDataType.BYTE)) {
                    UUID id = c.getUniqueId();
                    tracked.add(id);
                    // 没仇的攻城苦力怕如果被原版点燃了（比如玩家靠太近），立刻熄火；必须先取得玩家仇恨
                    if (!memories.containsKey(id) && c.getFuseTicks() > 0) cancelFuse(c);
                } else if (toolEligible(le)) {
                    if (!le.getPersistentDataContainer().has(toolKey, PersistentDataType.BYTE)) markToolMob((Mob) le);
                    else {
                        ((Mob) le).setCanPickupItems(true);
                        tracked.add(le.getUniqueId());
                    }
                }
            }
        }
    }

    // ---------- 普通工具怪 ----------
    private void tickTool(Mob m, long now) {
        Memory mem = memories.get(m.getUniqueId());
        if (mem == null) {
            if (m.getTarget() instanceof Player p) acquire(m, p, false);
            mem = memories.get(m.getUniqueId());
            if (mem == null) return;
        }
        double lose = cfg("lose-range", 32.0);
        if (!valid(m, mem, lose)) {
            clearAggro(m, mem.player);
            return;
        }
        Player p = Bukkit.getPlayer(mem.player);
        boolean see = canSee(m, p, cfg("sight-range", 20));
        if (see) {
            mem.lastSeen = p.getLocation().clone();
            mem.expireAt = now + (long) (cfg("memory-seconds", 20) * 1000);
            mem.broken = 0;
        }
        if (m.getTarget() == null || !m.getTarget().getUniqueId().equals(mem.player)) {
            try { m.setTarget(p); } catch (Throwable ignored) {}
        }
        Location target = see ? p.getLocation() : mem.lastSeen;
        if (target == null) return;

        // 寻路：有视线就追玩家；没有视线就追最后看见的位置
        if (now >= mem.nextPath) {
            mem.nextPath = now + 500;
            try {
                boolean ok = m.getPathfinder().moveTo(target, 1.0);
                if (!ok && !see) {
                    Vector dir = target.toVector().subtract(m.getLocation().toVector());
                    dir.setY(0);
                    if (dir.lengthSquared() > 0.01) {
                        Location step = m.getLocation().clone().add(dir.normalize().multiply(1.5));
                        if (!m.getPathfinder().moveTo(step, 1.0)) {
                            Vector v = m.getVelocity();
                            dir = target.toVector().subtract(m.getLocation().toVector()).normalize().multiply(0.22);
                            m.setVelocity(new Vector(dir.getX(), v.getY(), dir.getZ()));
                        }
                    }
                }
            } catch (Throwable ignored) {
            }
        }

        // 拆块间隔还没到就跳过着方块/领地查询；之前每 0.25 秒都会白跑一次 raycast 和 GP 查询
        if (now < mem.nextBreak) return;
        // 先记下一次检查时间：后面任何提前返回（被挡、没工具、不可破坏）都不会每 5 tick 重跑 raycast
        long interval = Math.max(20, (long) (cfg("break-interval-ticks", 20) * 50));
        mem.nextBreak = now + interval;
        // 找挡在眼前的方块
        Block blocker = findBlocker(m, target, see, p);
        if (blocker == null) return;
        ItemStack tool = m.getEquipment() == null ? null : m.getEquipment().getItemInMainHand();
        ToolKind kind = toolKind(tool);
        if (kind == ToolKind.OTHER) {
            mem.nextBreak = now + interval * 2; // 没工具只会追，不会拆方块
            return;
        }
        if (isProtected(blocker)) {
            // 领地和文化村庄是绝对安全据点：不拆保护区里的方块，并放弃这次仇恨
            clearAggro(m, mem.player);
            return;
        }
        double hardness = blocker.getType().getHardness();
        if (!canBreakWith(kind, blocker, hardness)) {
            mem.nextBreak = now + interval * 2;
            return;
        }

        boolean preferred = isPreferred(kind, blocker.getType());
        double factor = preferred ? 1.0 : 2.0;
        factor *= Math.max(0.8, Math.min(2.2, hardness <= 0 ? 1.0 : hardness));
        long wait = Math.max(10, (long) (cfg("break-interval-ticks", 20) * factor * 50));
        mem.nextBreak = now + wait;
        mem.broken++;
        breakBlock(m, blocker, tool, toolKind(tool));
        // 拆够了还没重新看见玩家：仇恨清零
        if (mem.broken >= Math.max(1, (int) Math.round(cfg("break-limit", 12))) && !canSee(m, p, cfg("sight-range", 20))) {
            clearAggro(m, mem.player);
        }
    }

    /** 领地或文化村庄保护范围内的方块（门的两半一起判断） */
    private boolean isProtected(Block b) {
        Location loc = b.getLocation();
        if (plugin.moonItems.inAnyClaim(loc)) return true;
        if (plugin.villages == null) return false;
        if (plugin.villages.protects(loc)) return true;
        if (b.getBlockData() instanceof Door door) {
            Block other = b.getRelative(door.getHalf() == Bisected.Half.BOTTOM ? BlockFace.UP : BlockFace.DOWN);
            return plugin.villages.protects(other.getLocation());
        }
        return false;
    }

    private static boolean isPreferred(ToolKind kind, Material mat) {
        String n = mat.name();
        return switch (kind) {
            case AXE -> n.contains("LOG") || n.contains("WOOD") || n.contains("PLANK") || n.contains("FENCE")
                    || n.contains("DOOR") || n.contains("TRAPDOOR") || n.contains("TABLE") || n.contains("BOOKSHELF")
                    || n.contains("CHEST") || n.contains("BARREL") || n.contains("LADDER") || n.contains("SIGN");
            case PICKAXE -> n.contains("STONE") || n.contains("COBBLE") || n.contains("BRICK") || n.contains("DEEPSLATE")
                    || n.contains("TERRACOTTA") || n.contains("CONCRETE") || n.contains("COPPER") || n.contains("IRON")
                    || n.contains("GOLD") || n.contains("GLASS") || n.contains("ANDESITE") || n.contains("DIORITE")
                    || n.contains("GRANITE") || n.contains("BASALT") || n.contains("BLACKSTONE") || n.contains("TUFF");
            case SHOVEL -> n.contains("DIRT") || n.contains("GRASS_BLOCK") || n.contains("SAND") || n.contains("GRAVEL")
                    || n.contains("CLAY") || n.contains("SNOW") || n.contains("SOUL_SOIL") || n.contains("MUD");
            case HOE -> n.contains("LEAVES") || n.contains("HAY") || n.contains("MOSS") || n.contains("SPONGE")
                    || n.contains("CROP") || n.contains("WHEAT") || n.contains("CARROT") || n.contains("POTATO");
            case SWORD -> n.contains("LEAVES") || n.contains("COBWEB") || n.contains("BAMBOO") || n.contains("PUMPKIN")
                    || n.contains("MELON") || n.contains("CROP") || n.contains("WHEAT");
            default -> false;
        };
    }

    private static boolean canBreakWith(ToolKind kind, Block b, double hardness) {
        Material mat = b.getType();
        if (mat.isAir() || NEVER_BREAK.contains(mat) || hardness < 0) return false;
        if (b.isLiquid() || !mat.isSolid()) return false;
        boolean preferred = isPreferred(kind, mat);
        if (hardness > (preferred ? 5.0 : 1.6)) return false;
        // 剑只适合砍植物/蜘蛛网，不适合拆石头
        if (kind == ToolKind.SWORD && !preferred && hardness > 0.8) return false;
        return true;
    }

    private Block findBlocker(Mob m, Location target, boolean see, Player p) {
        Location eye = m.getEyeLocation();
        Location feet = m.getLocation().clone().add(0, 0.55, 0);
        Location tEye = target.clone().add(0, 1.45, 0);
        Location tFeet = target.clone().add(0, 0.55, 0);
        Block b1 = raySolid(m, eye, tEye, 4.6);
        Block b2 = raySolid(m, feet, tFeet, 4.6);
        Block best = null;
        double bestD = Double.MAX_VALUE;
        for (Block b : new Block[]{b1, b2}) {
            if (b == null) continue;
            if (isOwnBlock(m, b)) continue;
            double d = b.getLocation().clone().add(0.5, 0.5, 0.5).distanceSquared(m.getLocation());
            if (d < bestD) {
                bestD = d;
                best = b;
            }
        }
        if (best != null) return best;
        // 已经贴着最后目击点/玩家但被拐角挡住：看正前方脚下和头顶一格
        double dist = m.getLocation().distanceSquared(target);
        if ((!see || dist <= 3.0 * 3.0) && dist <= 4.0 * 4.0) {
            Vector dir = target.toVector().subtract(m.getLocation().toVector());
            dir.setY(0);
            if (dir.lengthSquared() > 0.01) {
                dir.normalize();
                int frontX = (int) Math.floor(m.getLocation().getX() + dir.getX() * 1.15);
                int frontZ = (int) Math.floor(m.getLocation().getZ() + dir.getZ() * 1.15);
                int y = (int) Math.floor(m.getLocation().getY());
                for (int dy = 0; dy <= 1; dy++) {
                    Block b = m.getWorld().getBlockAt(frontX, y + dy, frontZ);
                    if (isBreakableCandidate(b) && !isOwnBlock(m, b)) return b;
                }
            }
        }
        return null;
    }

    private static boolean isOwnBlock(Mob m, Block b) {
        Location l = m.getLocation();
        return b.getX() == (int) Math.floor(l.getX()) && b.getZ() == (int) Math.floor(l.getZ())
                && (b.getY() == (int) Math.floor(l.getY()) || b.getY() == (int) Math.floor(l.getY() + 1));
    }

    private static boolean isBreakableCandidate(Block b) {
        Material mat = b.getType();
        if (mat.isAir() || NEVER_BREAK.contains(mat) || b.isLiquid() || !mat.isSolid()) return false;
        double h = mat.getHardness();
        return h >= 0 && h <= 5.0;
    }

    private static Block raySolid(Mob m, Location from, Location to, double maxDist) {
        if (!from.getWorld().equals(to.getWorld())) return null;
        Vector delta = to.toVector().subtract(from.toVector());
        double total = delta.length();
        if (total < 0.2) return null;
        double len = Math.min(total - 0.25, maxDist);
        if (len < 0.6) return null;
        Vector step = delta.clone().normalize().multiply(0.25);
        Location cur = from.clone();
        cur.add(step.clone().multiply(2)); // 跳过自己眼睛/脚下 0.5 格
        Block last = null;
        int steps = (int) ((len - 0.5) / 0.25);
        for (int i = 0; i < steps; i++) {
            cur.add(step);
            Block b = cur.getBlock();
            if (b.equals(last)) continue;
            last = b;
            if (isBreakableCandidate(b)) return b;
        }
        return null;
    }

    @SuppressWarnings("deprecation")
    private void breakBlock(Mob m, Block b, ItemStack tool, ToolKind kind) {
        Material mat = b.getType();
        Location c = b.getLocation().clone().add(0.5, 0.5, 0.5);
        boolean drops = plugin.getConfig().getBoolean("siege.break-drops", false);
        if (drops) {
            for (ItemStack d : b.getDrops(tool, m)) {
                if (d != null && !d.getType().isAir()) b.getWorld().dropItemNaturally(c, d);
            }
        }
        var oldData = b.getBlockData();
        if (oldData instanceof Door door) {
            Block other = b.getRelative(door.getHalf() == Bisected.Half.BOTTOM ? BlockFace.UP : BlockFace.DOWN);
            if (other.getType() == mat && !isProtected(other)) other.setType(Material.AIR, false);
        }
        b.setType(Material.AIR, false);
        try {
            b.getWorld().playEffect(c, org.bukkit.Effect.STEP_SOUND, mat);
            b.getWorld().spawnParticle(Particle.BLOCK, c, 8, 0.2, 0.2, 0.2, oldData);
        } catch (Throwable ignored) {
        }
        m.swingHand(EquipmentSlot.HAND);
        int dmg = Math.max(0, (int) Math.round(cfg("tool-damage", 1)));
        if (dmg > 0) {
            try { m.damageItemStack(EquipmentSlot.HAND, dmg); } catch (Throwable ignored) {}
        }
    }

    // ---------- 攻城苦力怕 ----------
    private void tickCreeper(Creeper c, long now) {
        Memory mem = memories.get(c.getUniqueId());
        if (mem == null) {
            ensureFuseOff(c);
            // 每只苦力怕每 10 刻检查一次附近有没有可视线玩家
            if (((tickCount + c.getUniqueId().hashCode()) & 1) != 0) return;
            double range = cfg("creeper-sight-range", 20);
            Player best = null;
            double bestD = range * range;
            for (Player p : c.getWorld().getPlayers()) {
                if (p.isDead() || p.getGameMode() == GameMode.CREATIVE || p.getGameMode() == GameMode.SPECTATOR) continue;
                double d = p.getLocation().distanceSquared(c.getLocation());
                if (d <= bestD && canSee(c, p, range)) {
                    bestD = d;
                    best = p;
                }
            }
            if (best != null) {
                acquire(c, best, true);
                mem = memories.get(c.getUniqueId());
            }
            if (mem == null) return;
        }
        double lose = cfg("creeper-lose-range", 32.0);
        if (!valid(c, mem, lose)) {
            clearAggro(c, mem.player);
            return;
        }
        Player p = Bukkit.getPlayer(mem.player);
        if (p != null && plugin.moonItems.inAnyClaim(p.getLocation())) {
            // 玩家躲进领地：领地是绝对安全据点，立刻取消引信并放弃仇恨
            clearAggro(c, mem.player);
            return;
        }
        boolean see = canSee(c, p, cfg("creeper-sight-range", 20));
        if (see) {
            mem.lastSeen = p.getLocation().clone();
            mem.expireAt = now + (long) (cfg("creeper-memory-seconds", 20) * 1000);
        }
        if (plugin.moonItems.inAnyClaim(c.getLocation())) {
            clearAggro(c, mem.player);
            return;
        }
        Location target = mem.lastSeen;
        if (target == null) return;
        double trigger = cfg("creeper-trigger-distance", 4.0);
        double distTarget = c.getLocation().distance(target);
        boolean nearPlayer = see && c.getLocation().distance(p.getLocation()) <= trigger;
        Block blocker = nearPlayer ? null : findBlocker(c, target, see, p);
        double distBlock = blocker == null ? Double.MAX_VALUE : blocker.getLocation().clone().add(0.5, 0.5, 0.5).distance(c.getLocation());
        boolean atWall = blocker != null && distBlock <= trigger + 0.7;
        boolean shouldStart = nearPlayer || distTarget <= trigger || atWall;

        if (c.getFuseTicks() > 0) {
            // 已点燃：只要仇恨仍有效就继续蓄力；玩家躲墙后也按最后位置炸。
            mem.fuseStarted = true;
            return;
        }
        mem.fuseStarted = false;
        if (shouldStart) {
            // 只能手动点燃：确保仇恨存在
            mem.expireAt = now + (long) (cfg("creeper-memory-seconds", 20) * 1000);
            c.setMaxFuseTicks(Math.max(20, (int) Math.round(cfg("creeper-fuse-ticks", 50))));
            c.ignite();
            mem.fuseStarted = true;
            c.getWorld().playSound(c.getLocation(), Sound.ENTITY_CREEPER_PRIMED, 1.2f, 0.75f);
            return;
        }
        // 靠近最后目击点/挡路方块：不追着玩家满地图跑，当前位置到了就往那个方向走
        if (c.getTarget() == null || !c.getTarget().getUniqueId().equals(mem.player)) {
            try { c.setTarget(p); } catch (Throwable ignored) {}
        }
        if (now >= mem.nextPath) {
            mem.nextPath = now + 500;
            try {
                Location dest = blocker != null ? blocker.getLocation().clone().add(0.5, 0, 0.5) : target;
                if (!c.getPathfinder().moveTo(dest, 0.85) && !see) {
                    Vector dir = target.toVector().subtract(c.getLocation().toVector());
                    dir.setY(0);
                    if (dir.lengthSquared() > 0.01) {
                        Location step = c.getLocation().clone().add(dir.normalize().multiply(1.5));
                        if (!c.getPathfinder().moveTo(step, 0.85)) {
                            Vector v = c.getVelocity();
                            dir = target.toVector().subtract(c.getLocation().toVector()).normalize().multiply(0.22);
                            c.setVelocity(new Vector(dir.getX(), v.getY(), dir.getZ()));
                        }
                    }
                }
            } catch (Throwable ignored) {
            }
        }
    }

    private void ensureFuseOff(Creeper c) {
        if (c.getFuseTicks() > 0 || c.isIgnited()) cancelFuse(c);
    }
}