package site.zefx.jianghu;

import net.kyori.adventure.bossbar.BossBar;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import org.bukkit.Bukkit;
import org.bukkit.GameMode;
import org.bukkit.HeightMap;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.Particle;
import org.bukkit.Sound;
import org.bukkit.attribute.Attribute;
import org.bukkit.attribute.AttributeInstance;
import org.bukkit.attribute.AttributeModifier;
import org.bukkit.block.Block;
import org.bukkit.enchantments.Enchantment;
import org.bukkit.entity.AbstractSkeleton;
import org.bukkit.entity.Entity;
import org.bukkit.entity.EntityType;
import org.bukkit.entity.LivingEntity;
import org.bukkit.entity.Mob;
import org.bukkit.entity.Player;
import org.bukkit.entity.Projectile;
import org.bukkit.entity.SmallFireball;
import org.bukkit.entity.Zombie;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.block.Action;
import org.bukkit.event.entity.EntityDamageByEntityEvent;
import org.bukkit.event.entity.EntityDeathEvent;
import org.bukkit.event.entity.ProjectileHitEvent;
import org.bukkit.event.player.PlayerInteractEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.event.world.EntitiesLoadEvent;
import org.bukkit.inventory.EquipmentSlot;
import org.bukkit.inventory.EquipmentSlotGroup;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.ItemMeta;
import org.bukkit.persistence.PersistentDataContainer;
import org.bukkit.persistence.PersistentDataType;
import org.bukkit.potion.PotionEffect;
import org.bukkit.potion.PotionEffectType;
import org.bukkit.util.Vector;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.Set;
import java.util.UUID;

/**
 * 暮色世界的三个首领：原版生物放大 + 强化 + Boss 血条 + 几个简单技能。
 * 首领实体统一打 PDC 标记 jianghu:tw_boss = naga / lich / hydra；装了 BetterModel 时按这个套上暮色森林的模型（TwilightModels）。
 */
final class TwilightBoss implements Listener {
    record Type(String id, String name, EntityType entity, NamedTextColor color, BossBar.Color bar, String token, String[] rewards,
                double health, double attack, double scale) {}

    static final Map<String, Type> TYPES = new java.util.LinkedHashMap<>();

    static {
        TYPES.put("naga", new Type("naga", "娜迦", EntityType.SILVERFISH, NamedTextColor.DARK_GREEN, BossBar.Color.GREEN, "naga_token",
                new String[]{"naga_scale"}, 300, 8, 5));
        TYPES.put("lich", new Type("lich", "巫妖", EntityType.SKELETON, NamedTextColor.LIGHT_PURPLE, BossBar.Color.PURPLE, "lich_token",
                new String[]{"lich_staff", "lich_crown"}, 400, 7, 2.5));
        TYPES.put("hydra", new Type("hydra", "九头蛇", EntityType.RAVAGER, NamedTextColor.RED, BossBar.Color.RED, "hydra_token",
                new String[]{"hydra_fang"}, 600, 12, 1.6));
    }

    private final JiangHu plugin;
    private final MoonItems mi;
    final NamespacedKey bossKey, ownerKey, seenKey, fireKey, hpKey;
    private final Random rnd = new Random();
    /** 一个首领的血条状态：记住哪些玩家已经显示着血条，只在进出范围时 show/hide */
    private static final class BarState {
        final BossBar bar;
        final Set<UUID> shown = new HashSet<>();
        float progress = -1f;
        long seenAt;

        BarState(BossBar bar, long seenAt) {
            this.bar = bar;
            this.seenAt = seenAt;
        }
    }
    private final Map<UUID, BarState> bars = new HashMap<>();
    /** 首领 → 各技能下次能放的时间 */
    private final Map<UUID, long[]> cds = new HashMap<>();
    /** 首领 → (玩家 → 打了多少血) */
    private final Map<UUID, Map<UUID, Double>> dmg = new HashMap<>();
    private final List<UUID> alive = new ArrayList<>();

    TwilightBoss(JiangHu plugin, MoonItems mi) {
        this.plugin = plugin;
        this.mi = mi;
        bossKey = mi.key("tw_boss");
        ownerKey = mi.key("tw_boss_of");
        seenKey = mi.key("tw_boss_seen");
        fireKey = mi.key("tw_fire");
        hpKey = mi.key("hp_boost"); // 和 Gameplay 的血量加成同一个标记：打上就不再乘全服的 1.5 倍
        Bukkit.getScheduler().runTaskTimer(plugin, this::tick, 20L, 10L);
    }

    private double cfg(String t, String k, double d) {
        return plugin.getConfig().getDouble("twilight.bosses." + t + "." + k, d);
    }

    String typeOf(Entity e) {
        return e == null ? null : e.getPersistentDataContainer().get(bossKey, PersistentDataType.STRING);
    }

    boolean isBoss(Entity e) {
        return typeOf(e) != null;
    }

    // =====================================================================
    // 道具：奖励的属性；信物和法杖的右键
    // =====================================================================
    /** MoonItems.create 生成道具时调用：给首领奖励加上属性 */
    void decorate(String id, ItemMeta m) {
        switch (id) {
            case "naga_scale" -> {
                attr(m, Attribute.ARMOR, "tw_naga_armor", 9, EquipmentSlotGroup.CHEST);
                attr(m, Attribute.ARMOR_TOUGHNESS, "tw_naga_tough", 3, EquipmentSlotGroup.CHEST);
                attr(m, Attribute.KNOCKBACK_RESISTANCE, "tw_naga_kb", 0.3, EquipmentSlotGroup.CHEST);
            }
            case "lich_crown" -> {
                attr(m, Attribute.ARMOR, "tw_lich_armor", 4, EquipmentSlotGroup.HEAD);
                attr(m, Attribute.MAX_HEALTH, "tw_lich_hp", 4, EquipmentSlotGroup.HEAD);
                m.setUnbreakable(true);
            }
            case "hydra_fang" -> {
                attr(m, Attribute.ATTACK_DAMAGE, "tw_hydra_dmg", 10, EquipmentSlotGroup.MAINHAND);
                attr(m, Attribute.ATTACK_SPEED, "tw_hydra_spd", -2.4, EquipmentSlotGroup.MAINHAND);
                m.addEnchant(Enchantment.FIRE_ASPECT, 2, true);
            }
            default -> {
            }
        }
    }

    private void attr(ItemMeta m, Attribute a, String key, double v, EquipmentSlotGroup slot) {
        m.addAttributeModifier(a, new AttributeModifier(mi.key(key), v, AttributeModifier.Operation.ADD_NUMBER, slot));
    }

    @EventHandler(priority = EventPriority.HIGH)
    public void onUse(PlayerInteractEvent e) {
        if (e.getAction() != Action.RIGHT_CLICK_AIR && e.getAction() != Action.RIGHT_CLICK_BLOCK) return;
        if (e.getHand() != EquipmentSlot.HAND) return;
        String id = mi.id(e.getItem());
        if (id == null) return;
        Player p = e.getPlayer();
        if (id.equals("lich_staff")) {
            e.setCancelled(true);
            if (!mi.cooldown(p, id, plugin.getConfig().getDouble("twilight.lich-staff-cooldown", 2))) return;
            SmallFireball f = p.launchProjectile(SmallFireball.class);
            f.setIsIncendiary(false);
            f.getPersistentDataContainer().set(fireKey, PersistentDataType.STRING, "staff");
            p.playSound(p.getLocation(), Sound.ENTITY_BLAZE_SHOOT, 0.6f, 1.3f);
            return;
        }
        Type t = null;
        for (Type x : TYPES.values()) if (x.token().equals(id)) t = x;
        if (t == null) return;
        e.setCancelled(true);
        if (plugin.twilight == null || !plugin.twilight.is(p.getWorld())) {
            MoonItems.bar(p, "首领信物只能在暮色世界里使用", NamedTextColor.YELLOW);
            return;
        }
        if (!mi.ready(p, "tw_summon")) return;
        Location at = spot(p);
        if (at == null) {
            MoonItems.bar(p, "这里太挤了，到开阔点的地方再召唤", NamedTextColor.YELLOW);
            return;
        }
        mi.cooldown(p, "tw_summon", plugin.getConfig().getDouble("twilight.summon-cooldown", 600));
        MoonItems.consume(p, EquipmentSlot.HAND);
        spawn(t, at, p);
        Bukkit.broadcast(JiangHu.PREFIX.append(Component.text(p.getName() + " 在暮色世界召唤了首领 ", NamedTextColor.YELLOW))
                .append(Component.text(t.name(), t.color())));
    }

    /** 玩家前方 8 格的地面 */
    private Location spot(Player p) {
        Vector d = p.getLocation().getDirection().setY(0);
        if (d.lengthSquared() < 0.01) d = new Vector(1, 0, 0);
        Location l = p.getLocation().add(d.normalize().multiply(8));
        Block top = l.getWorld().getHighestBlockAt(l.getBlockX(), l.getBlockZ(), HeightMap.MOTION_BLOCKING_NO_LEAVES);
        int y = top.getY() + 1;
        if (Math.abs(y - p.getLocation().getBlockY()) > 8) y = p.getLocation().getBlockY(); // 树冠、洞里：就放在玩家同高
        Location at = new Location(l.getWorld(), l.getBlockX() + 0.5, y, l.getBlockZ() + 0.5);
        if (!at.getBlock().isPassable() || !at.clone().add(0, 1, 0).getBlock().isPassable()) return null;
        return at;
    }

    // ---------- 法杖火球：只伤怪，不点火 ----------
    private Player staffOwner(Entity damager) {
        if (damager instanceof SmallFireball f && "staff".equals(f.getPersistentDataContainer().get(fireKey, PersistentDataType.STRING))
                && f.getShooter() instanceof Player p) return p;
        return null;
    }

    @EventHandler(priority = EventPriority.LOW, ignoreCancelled = true)
    public void onStaffHit(ProjectileHitEvent e) {
        Player p = staffOwner(e.getEntity());
        if (p == null || e.getHitEntity() == null) return;
        if (!mi.mayHurt(p, e.getHitEntity())) {
            e.setCancelled(true);
            return;
        }
        if (e.getHitEntity() instanceof LivingEntity le) {
            le.damage(plugin.getConfig().getDouble("twilight.lich-staff-damage", 7), p);
            le.setFireTicks(Math.max(le.getFireTicks(), 60));
        }
        e.getEntity().remove();
        e.setCancelled(true);
    }

    @EventHandler(priority = EventPriority.LOW, ignoreCancelled = true)
    public void onStaffDamage(EntityDamageByEntityEvent e) {
        if (MoonItems.checking) return;
        Player p = staffOwner(e.getDamager());
        if (p != null && !mi.mayHurt(p, e.getEntity())) e.setCancelled(true);
    }

    // =====================================================================
    // 生成
    // =====================================================================
    LivingEntity spawn(Type t, Location at, Player by) {
        double hp = Math.min(1024, cfg(t.id(), "health", t.health()));
        double atk = cfg(t.id(), "attack", t.attack());
        double scale = Math.max(0.1, Math.min(16, cfg(t.id(), "scale", t.scale())));
        Entity en = at.getWorld().spawnEntity(at, t.entity(), org.bukkit.event.entity.CreatureSpawnEvent.SpawnReason.CUSTOM, x -> {
            LivingEntity le = (LivingEntity) x;
            PersistentDataContainer pdc = le.getPersistentDataContainer();
            pdc.set(bossKey, PersistentDataType.STRING, t.id());
            pdc.set(hpKey, PersistentDataType.DOUBLE, 1.0);
            pdc.set(seenKey, PersistentDataType.LONG, System.currentTimeMillis());
            le.customName(Component.text(t.name(), t.color()));
            le.setCustomNameVisible(true);
            set(le, Attribute.MAX_HEALTH, hp);
            set(le, Attribute.ATTACK_DAMAGE, atk);
            set(le, Attribute.SCALE, scale);
            set(le, Attribute.KNOCKBACK_RESISTANCE, 0.8);
            set(le, Attribute.FOLLOW_RANGE, 40);
            if (t.id().equals("naga")) set(le, Attribute.MOVEMENT_SPEED, 0.3);
            le.setHealth(hp);
            le.setRemoveWhenFarAway(false);
            le.setPersistent(true);
            le.addPotionEffect(new PotionEffect(PotionEffectType.FIRE_RESISTANCE, PotionEffect.INFINITE_DURATION, 0, false, false));
            if (le instanceof AbstractSkeleton s) {
                s.setShouldBurnInDay(false);
                s.getEquipment().setItemInMainHand(new ItemStack(Material.BOW));
                s.getEquipment().setHelmet(new ItemStack(Material.GOLDEN_HELMET));
                s.getEquipment().setHelmetDropChance(0f);
                s.getEquipment().setItemInMainHandDropChance(0f);
            }
            if (le instanceof Mob m && by != null) m.setTarget(by);
        });
        LivingEntity le = (LivingEntity) en;
        track(le);
        model(le);
        at.getWorld().strikeLightningEffect(at);
        at.getWorld().playSound(at, Sound.ENTITY_WITHER_SPAWN, 0.6f, 1.3f);
        return le;
    }

    private static void set(LivingEntity le, Attribute a, double v) {
        AttributeInstance i = le.getAttribute(a);
        if (i != null) i.setBaseValue(v);
    }

    private void track(LivingEntity le) {
        UUID id = le.getUniqueId();
        if (!alive.contains(id)) alive.add(id);
        Type t = TYPES.get(typeOf(le));
        if (t != null && !bars.containsKey(id)) {
            Long seen = le.getPersistentDataContainer().get(seenKey, PersistentDataType.LONG);
            bars.put(id, new BarState(BossBar.bossBar(Component.text(t.name(), t.color()), 1f, t.bar(), BossBar.Overlay.NOTCHED_10),
                    seen == null ? System.currentTimeMillis() : seen));
        }
    }

    @EventHandler
    public void onLoad(EntitiesLoadEvent e) {
        for (Entity en : e.getEntities())
            if (en instanceof LivingEntity le && isBoss(le)) {
                track(le);
                // BetterModel 自己也会恢复模型；晚几 tick 换成我们的（只给装了包的人看）
                Bukkit.getScheduler().runTaskLater(plugin, () -> model(le), 5L);
            }
    }

    /** 套模型（BetterModel 不在或模型缺失时什么都不做，保持原版外观） */
    private void model(LivingEntity le) {
        Type t = TYPES.get(typeOf(le));
        if (t != null && plugin.twilightModels != null && le.isValid()) plugin.twilightModels.attach(le, t.id(), t.scale());
    }

    /** 开服时已经加载着的首领 */
    void attachAll() {
        for (UUID id : new ArrayList<>(alive)) if (Bukkit.getEntity(id) instanceof LivingEntity le) model(le);
    }

    private void anim(LivingEntity le) {
        if (plugin.twilightModels != null) plugin.twilightModels.attack(le);
    }

    /** 首领近身打中人：攻击动画 */
    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onBossHit(EntityDamageByEntityEvent e) {
        if (MoonItems.checking || alive.isEmpty()) return;
        if (e.getDamager() instanceof LivingEntity le && isBoss(le)) anim(le);
    }

    /** 召唤管理员身边（菜单「管理」用） */
    void adminSummon(Player p, String id) {
        Type t = TYPES.get(id);
        if (t == null || !Twilight.admin(p)) return;
        Location at = spot(p);
        spawn(t, at == null ? p.getLocation() : at, p);
    }

    // =====================================================================
    // 每半秒：血条、技能、没人理就消失
    // =====================================================================
    private long tickN = 0;

    private void tick() {
        tickN++;
        if (alive.isEmpty()) return;
        long now = System.currentTimeMillis();
        long idle = (long) (plugin.getConfig().getDouble("twilight.boss-idle-minutes", 20) * 60000);
        for (UUID id : new ArrayList<>(alive)) {
            Entity en = Bukkit.getEntity(id);
            BarState st = bars.get(id);
            if (!(en instanceof LivingEntity le) || !le.isValid()) {
                if (en == null || en.isDead()) { // 没加载的不算死，只把血条收起来
                    if (en != null) forget(id);
                    else if (st != null) {
                        hideBar(id, st);
                        alive.remove(id);
                    }
                }
                continue;
            }
            Type t = TYPES.get(typeOf(le));
            if (t == null) continue;
            if (st == null) { // 正常由 track() 登记；这里兜底
                Long seen = le.getPersistentDataContainer().get(seenKey, PersistentDataType.LONG);
                st = new BarState(BossBar.bossBar(Component.text(t.name(), t.color()), 1f, t.bar(), BossBar.Overlay.NOTCHED_10),
                        seen == null ? now : seen);
                bars.put(id, st);
            }
            AttributeInstance mx = le.getAttribute(Attribute.MAX_HEALTH);
            float frac = (float) Math.max(0, Math.min(1, le.getHealth() / (mx == null ? 1 : mx.getValue())));
            boolean near = false;
            var world = le.getWorld();
            var loc = le.getLocation();
            for (Player p : Bukkit.getOnlinePlayers()) {
                boolean in = p.getWorld().equals(world) && p.getLocation().distanceSquared(loc) < 48 * 48;
                if (in && !near && p.getGameMode() != GameMode.SPECTATOR) near = true;
                UUID pu = p.getUniqueId();
                if (in) {
                    if (st.shown.add(pu)) p.showBossBar(st.bar);
                } else if (st.shown.remove(pu)) {
                    p.hideBossBar(st.bar);
                }
            }
            if (st.progress != frac) {
                st.progress = frac;
                st.bar.progress(frac);
            }
            if (near) {
                st.seenAt = now;
                if (tickN % 20 == 0) le.getPersistentDataContainer().set(seenKey, PersistentDataType.LONG, now);
            } else {
                if (now - st.seenAt > idle) {
                    clearMinions(le);
                    le.remove();
                    forget(id);
                    Bukkit.broadcast(JiangHu.PREFIX.append(Component.text(t.name(), t.color())).append(Component.text(" 太久没人理，回到了暮色深处。", NamedTextColor.GRAY)));
                }
                continue;
            }
            if (tickN % 2 == 0) skills(le, t, frac < 0.5);
        }
    }

    private void hideBar(UUID id, BarState st) {
        if (st == null) return;
        for (UUID u : st.shown) {
            Player p = Bukkit.getPlayer(u);
            if (p != null) p.hideBossBar(st.bar);
        }
        st.shown.clear();
        bars.remove(id, st);
    }

    private void forget(UUID id) {
        alive.remove(id);
        if (plugin.twilightModels != null) plugin.twilightModels.forget(id);
        cds.remove(id);
        dmg.remove(id);
        hideBar(id, bars.get(id));
    }

    @EventHandler
    public void onQuit(PlayerQuitEvent e) {
        UUID u = e.getPlayer().getUniqueId();
        for (BarState st : bars.values()) st.shown.remove(u);
    }

    private Player target(LivingEntity le) {
        if (le instanceof Mob m && m.getTarget() instanceof Player p && p.isValid() && fair(p) && p.getWorld().equals(le.getWorld())) return p;
        Player best = null;
        double bd = 24 * 24;
        Location bl = le.getLocation();
        for (Player p : le.getWorld().getPlayers()) {
            if (!fair(p)) continue;
            double d = p.getLocation().distanceSquared(bl);
            if (d < bd) {
                bd = d;
                best = p;
            }
        }
        if (best != null && le instanceof Mob m) m.setTarget(best);
        return best;
    }

    private static boolean fair(Player p) {
        return p.getGameMode() == GameMode.SURVIVAL || p.getGameMode() == GameMode.ADVENTURE;
    }

    /** 技能冷却：到了返回 true 并重新计时（狂暴时冷却 ×0.6） */
    private boolean ready(LivingEntity le, int slot, double seconds, boolean rage) {
        long[] c = cds.computeIfAbsent(le.getUniqueId(), u -> {
            long n = System.currentTimeMillis();
            return new long[]{n + 3000, n + 6000, n + 9000};
        });
        long now = System.currentTimeMillis();
        if (now < c[slot]) return false;
        c[slot] = now + (long) (seconds * 1000 * (rage ? 0.6 : 1));
        return true;
    }

    private void skills(LivingEntity le, Type t, boolean rage) {
        Player p = target(le);
        if (p == null) return;
        double atk = cfg(t.id(), "attack", t.attack());
        double dist = p.getLocation().distance(le.getLocation());
        switch (t.id()) {
            case "naga" -> {
                // 猛扑：扑向目标，落地时近身的被咬并缠住
                if (dist > 3 && dist < 16 && ready(le, 0, 6, rage)) {
                    Vector v = p.getLocation().toVector().subtract(le.getLocation().toVector()).setY(0).normalize().multiply(1.4).setY(0.35);
                    le.setVelocity(v);
                    anim(le);
                    le.getWorld().playSound(le.getLocation(), Sound.ENTITY_SILVERFISH_AMBIENT, 1.5f, 0.5f);
                    Bukkit.getScheduler().runTaskLater(plugin, () -> {
                        if (!le.isValid()) return;
                        for (Player o : le.getWorld().getPlayers())
                            if (fair(o) && o.getLocation().distanceSquared(le.getLocation()) < 3.5 * 3.5) {
                                o.damage(atk, le);
                                o.addPotionEffect(new PotionEffect(PotionEffectType.SLOWNESS, 40, 2));
                            }
                    }, 12L);
                }
                // 召唤小蛇
                if (ready(le, 1, 14, rage) && minions(le) < 6)
                    for (int i = 0; i < 3; i++) minion(le, EntityType.SILVERFISH);
            }
            case "lich" -> {
                // 三发火球
                if (ready(le, 0, 4, rage)) {
                    if (le instanceof Mob m) m.lookAt(p);
                    anim(le);
                    Location eye = le.getEyeLocation();
                    Vector base = p.getEyeLocation().toVector().subtract(eye.toVector()).normalize();
                    for (int i = -1; i <= 1; i++) {
                        Vector dir = base.clone().rotateAroundY(Math.toRadians(i * 8));
                        SmallFireball f = le.getWorld().spawn(eye.clone().add(dir.clone().multiply(1.5)), SmallFireball.class, x -> {
                            x.setShooter(le);
                            x.setIsIncendiary(false);
                        });
                        f.setVelocity(dir.multiply(1.2));
                    }
                    le.getWorld().playSound(eye, Sound.ENTITY_BLAZE_SHOOT, 1f, 0.7f);
                }
                // 召唤亡灵
                if (ready(le, 1, 16, rage) && minions(le) < 6) {
                    minion(le, EntityType.ZOMBIE);
                    minion(le, EntityType.ZOMBIE);
                    minion(le, EntityType.SKELETON);
                    le.getWorld().spawnParticle(Particle.SOUL, le.getLocation().add(0, 1, 0), 40, 1.5, 1, 1.5, 0.02);
                }
                // 闪现：离得太远或太近就瞬移到目标附近
                if ((dist > 14 || dist < 3) && ready(le, 2, 9, rage)) blink(le, p);
                // 有亡灵在身边时减伤
                if (minions(le) > 0) {
                    le.addPotionEffect(new PotionEffect(PotionEffectType.RESISTANCE, 25, 1, false, false));
                    le.getWorld().spawnParticle(Particle.ENCHANT, le.getLocation().add(0, le.getHeight() / 2, 0), 10, 0.6, 1, 0.6, 0.5);
                }
            }
            case "hydra" -> {
                // 喷火：前方扇形 9 格
                if (dist < 9 && ready(le, 0, 5, rage)) {
                    if (le instanceof Mob m) m.lookAt(p);
                    anim(le);
                    Location eye = le.getEyeLocation();
                    Vector fw = p.getLocation().toVector().subtract(le.getLocation().toVector()).setY(0).normalize();
                    for (int s = 1; s <= 9; s++)
                        le.getWorld().spawnParticle(Particle.FLAME, eye.clone().add(fw.clone().multiply(s)), 12, s * 0.15, 0.3, s * 0.15, 0.02);
                    le.getWorld().playSound(eye, Sound.ENTITY_BLAZE_SHOOT, 1.2f, 0.5f);
                    for (Player o : le.getWorld().getPlayers()) {
                        if (!fair(o)) continue;
                        Vector to = o.getLocation().toVector().subtract(le.getLocation().toVector()).setY(0);
                        if (to.length() > 9 || to.lengthSquared() < 0.01 || Math.toDegrees(to.angle(fw)) > 40) continue;
                        o.damage(atk * 0.6, le);
                        o.setFireTicks(Math.max(o.getFireTicks(), 80));
                    }
                }
                // 震地：周围 6 格击飞
                if (dist < 6 && ready(le, 1, 10, rage)) {
                    anim(le);
                    le.getWorld().spawnParticle(Particle.EXPLOSION, le.getLocation(), 6, 2, 0.2, 2, 0);
                    le.getWorld().playSound(le.getLocation(), Sound.ENTITY_RAVAGER_ROAR, 1.5f, 0.6f);
                    for (Player o : le.getWorld().getPlayers()) {
                        if (!fair(o) || o.getLocation().distanceSquared(le.getLocation()) > 36) continue;
                        o.damage(atk * 0.5, le);
                        Vector away = o.getLocation().toVector().subtract(le.getLocation().toVector()).setY(0);
                        if (away.lengthSquared() < 0.01) away = new Vector(1, 0, 0);
                        o.setVelocity(away.normalize().multiply(1.2).setY(0.6));
                    }
                }
            }
            default -> {
            }
        }
    }

    private void blink(LivingEntity le, Player p) {
        for (int i = 0; i < 8; i++) {
            double ang = rnd.nextDouble() * Math.PI * 2;
            int x = (int) Math.floor(p.getLocation().getX() + Math.cos(ang) * 6), z = (int) Math.floor(p.getLocation().getZ() + Math.sin(ang) * 6);
            Block top = p.getWorld().getHighestBlockAt(x, z, HeightMap.MOTION_BLOCKING_NO_LEAVES);
            Location to = new Location(p.getWorld(), x + 0.5, top.getY() + 1, z + 0.5);
            if (Math.abs(to.getY() - p.getLocation().getY()) > 4 || top.isLiquid()) continue;
            le.getWorld().spawnParticle(Particle.PORTAL, le.getLocation().add(0, 1, 0), 60, 0.5, 1, 0.5, 0.5);
            le.teleport(to);
            le.getWorld().playSound(to, Sound.ENTITY_ENDERMAN_TELEPORT, 1f, 0.6f);
            return;
        }
    }

    private int minions(LivingEntity boss) {
        int n = 0;
        String me = boss.getUniqueId().toString();
        for (Entity e : boss.getNearbyEntities(32, 16, 32))
            if (e.isValid() && me.equals(e.getPersistentDataContainer().get(ownerKey, PersistentDataType.STRING))) n++;
        return n;
    }

    private void minion(LivingEntity boss, EntityType type) {
        Location l = boss.getLocation().add(rnd.nextDouble() * 4 - 2, 0, rnd.nextDouble() * 4 - 2);
        if (!l.getBlock().isPassable()) l = boss.getLocation();
        boss.getWorld().spawnEntity(l, type, org.bukkit.event.entity.CreatureSpawnEvent.SpawnReason.CUSTOM, x -> {
            x.getPersistentDataContainer().set(ownerKey, PersistentDataType.STRING, boss.getUniqueId().toString());
            if (plugin.twilight != null) x.getPersistentDataContainer().set(plugin.twilight.minionKey, PersistentDataType.BYTE, (byte) 1);
            if (x instanceof Zombie z) {
                z.setShouldBurnInDay(false);
                z.setAdult();
            }
            if (x instanceof AbstractSkeleton s) s.setShouldBurnInDay(false);
            if (x instanceof Mob m && boss instanceof Mob bm && bm.getTarget() != null) m.setTarget(bm.getTarget());
            if (x instanceof LivingEntity le) le.setRemoveWhenFarAway(true);
        });
    }

    private void clearMinions(LivingEntity boss) {
        String me = boss.getUniqueId().toString();
        for (Entity e : boss.getWorld().getEntities())
            if (me.equals(e.getPersistentDataContainer().get(ownerKey, PersistentDataType.STRING))) e.remove();
    }

    // =====================================================================
    // 记伤害、击败奖励
    // =====================================================================
    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onHurt(EntityDamageByEntityEvent e) {
        if (MoonItems.checking || alive.isEmpty() || !isBoss(e.getEntity())) return;
        Player p = e.getDamager() instanceof Player x ? x : e.getDamager() instanceof Projectile pr && pr.getShooter() instanceof Player x2 ? x2 : null;
        if (p == null) return;
        dmg.computeIfAbsent(e.getEntity().getUniqueId(), u -> new HashMap<>()).merge(p.getUniqueId(), e.getFinalDamage(), Double::sum);
    }

    /** 首领的小兵不打首领，首领的火球不伤自己人 */
    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onFriendly(EntityDamageByEntityEvent e) {
        if (MoonItems.checking) return;
        Entity src = e.getDamager() instanceof Projectile pr && pr.getShooter() instanceof Entity sh ? sh : e.getDamager();
        boolean srcSide = isBoss(src) || src.getPersistentDataContainer().has(ownerKey);
        boolean dstSide = isBoss(e.getEntity()) || e.getEntity().getPersistentDataContainer().has(ownerKey);
        if (srcSide && dstSide) e.setCancelled(true);
    }

    @EventHandler(priority = EventPriority.HIGH)
    public void onDeath(EntityDeathEvent e) {
        LivingEntity le = e.getEntity();
        Type t = TYPES.get(typeOf(le));
        if (t == null) {
            if (le.getPersistentDataContainer().has(ownerKey)) { // 小兵不掉东西
                e.getDrops().clear();
                e.setDroppedExp(0);
            }
            return;
        }
        Map<UUID, Double> hits = dmg.remove(le.getUniqueId());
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
        if (owner == null) owner = le.getKiller();
        e.getDrops().clear();
        String rid = t.rewards()[rnd.nextInt(t.rewards().length)];
        ItemStack reward = mi.create(rid, 1);
        e.getDrops().add(reward);
        e.getDrops().add(new ItemStack(Material.DIAMOND, 3 + rnd.nextInt(3)));
        e.setDroppedExp(300);
        clearMinions(le);
        forget(le.getUniqueId());
        String who = owner == null ? "有人" : owner.getName();
        Bukkit.broadcast(JiangHu.PREFIX.append(Component.text(who + " 击败了首领 ", NamedTextColor.GOLD)).append(Component.text(t.name(), t.color()))
                .append(Component.text("，掉落了 [" + MoonItems.nameOf(reward) + "]", NamedTextColor.GOLD)));
        for (Player p : Bukkit.getOnlinePlayers()) p.playSound(p.getLocation(), Sound.UI_TOAST_CHALLENGE_COMPLETE, 0.7f, 0.9f);
    }

    void shutdown() {
        for (BarState st : bars.values()) {
            for (Player p : Bukkit.getOnlinePlayers()) p.hideBossBar(st.bar);
            st.shown.clear();
        }
    }
}
