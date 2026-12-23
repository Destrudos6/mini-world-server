package site.zefx.jianghu;

import io.papermc.paper.dialog.Dialog;
import io.papermc.paper.registry.data.dialog.ActionButton;
import io.papermc.paper.registry.data.dialog.DialogBase;
import io.papermc.paper.registry.data.dialog.action.DialogAction;
import io.papermc.paper.registry.data.dialog.body.DialogBody;
import io.papermc.paper.registry.data.dialog.input.DialogInput;
import io.papermc.paper.registry.data.dialog.type.DialogType;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.event.ClickCallback;
import net.kyori.adventure.text.format.NamedTextColor;
import net.kyori.adventure.title.Title;
import org.bukkit.Bukkit;
import org.bukkit.Color;
import org.bukkit.FireworkEffect;
import org.bukkit.FluidCollisionMode;
import org.bukkit.GameMode;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.Particle;
import org.bukkit.Sound;
import org.bukkit.Tag;
import org.bukkit.World;
import org.bukkit.attribute.Attribute;
import org.bukkit.attribute.AttributeInstance;
import org.bukkit.attribute.AttributeModifier;
import org.bukkit.block.Block;
import org.bukkit.block.BlockFace;
import org.bukkit.block.Container;
import org.bukkit.block.data.Ageable;
import org.bukkit.block.data.BlockData;
import org.bukkit.block.data.Directional;
import org.bukkit.entity.AbstractArrow;
import org.bukkit.entity.AbstractHorse;
import org.bukkit.entity.AbstractVillager;
import org.bukkit.entity.Animals;
import org.bukkit.entity.BlockDisplay;
import org.bukkit.entity.Enemy;
import org.bukkit.entity.Entity;
import org.bukkit.entity.EntityType;
import org.bukkit.entity.Firework;
import org.bukkit.entity.HumanEntity;
import org.bukkit.entity.ItemDisplay;
import org.bukkit.entity.LightningStrike;
import org.bukkit.entity.LivingEntity;
import org.bukkit.entity.Player;
import org.bukkit.entity.Projectile;
import org.bukkit.entity.Tameable;
import org.bukkit.entity.Trident;
import org.bukkit.entity.WitherSkull;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.block.Action;
import org.bukkit.event.block.BlockBreakEvent;
import org.bukkit.event.block.BlockIgniteEvent;
import org.bukkit.event.entity.EntityCombustByEntityEvent;
import org.bukkit.event.entity.EntityDamageByEntityEvent;
import org.bukkit.event.entity.EntityDamageEvent;
import org.bukkit.event.entity.EntityDeathEvent;
import org.bukkit.event.entity.EntityShootBowEvent;
import org.bukkit.event.entity.EntityTargetLivingEntityEvent;
import org.bukkit.event.entity.EntityTransformEvent;
import org.bukkit.event.entity.ExplosionPrimeEvent;
import org.bukkit.event.entity.PlayerDeathEvent;
import org.bukkit.event.entity.ProjectileHitEvent;
import org.bukkit.event.inventory.PrepareAnvilEvent;
import org.bukkit.event.player.PlayerChangedWorldEvent;
import org.bukkit.event.player.PlayerInteractEntityEvent;
import org.bukkit.event.player.PlayerInteractEvent;
import org.bukkit.event.player.PlayerItemConsumeEvent;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.event.player.PlayerToggleFlightEvent;
import org.bukkit.inventory.EquipmentSlot;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.FireworkMeta;
import org.bukkit.inventory.meta.ItemMeta;
import org.bukkit.persistence.PersistentDataContainer;
import org.bukkit.persistence.PersistentDataType;
import org.bukkit.potion.PotionEffect;
import org.bukkit.potion.PotionEffectType;
import org.bukkit.util.RayTraceResult;
import org.bukkit.util.Transformation;
import org.bukkit.util.Vector;
import org.joml.AxisAngle4f;
import org.joml.Vector3f;

import java.time.Duration;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.Set;
import java.util.UUID;

/** 月相道具的效果（所有监听器都先认 PDC，普通物品直接跳过） */
final class MoonPowers implements Listener {
    private final JiangHu plugin;
    private final MoonItems mi;
    private final Random rnd = new Random();
    private final NamespacedKey projKey, usesKey, xpKey, gloveItems, gloveBlock, ballData, ballName, soulKey, ghostKey, frostKey, slowKey, saddleSpeed, saddleJump, spiritOwnerKey;

    private final Set<Projectile> homing = new HashSet<>();
    private final Map<UUID, Object[]> frozen = new HashMap<>(); // 实体 → {实体, 位置, 结束 tick}
    private final Map<UUID, UUID> bolts = new HashMap<>();       // 道具召来的雷 → 玩家
    private final List<Object[]> boltSpots = new ArrayList<>();   // {位置, 时间}
    private final Map<UUID, Long> noFall = new HashMap<>();
    private final Map<UUID, Object[]> morphs = new HashMap<>();   // 玩家 → {替身, 结束时间}
    private final Map<UUID, Integer> homeTasks = new HashMap<>();
    private final Set<UUID> dj = new HashSet<>();                 // 浮空护腿接管了 allowFlight 的玩家
    private final Set<UUID> saddleHorses = new HashSet<>();       // 加过快马鞍属性的马
    private final Map<UUID, Boom> booms = new HashMap<>();
    private final Map<UUID, String> lastUse = new HashMap<>();
    private final Map<UUID, Long> ballGuard = new HashMap<>();    // 玩家 → 忽略补发 use_item 的截止时间
    private boolean reflecting;
    private long tick;

    private static final class Boom {
        ItemDisplay disp;
        ItemStack item;
        int slot, t;
        Location pos;
        Vector dir;
        boolean back;
        final Set<UUID> hit = new HashSet<>();
    }

    MoonPowers(JiangHu plugin, MoonItems mi) {
        this.plugin = plugin;
        this.mi = mi;
        projKey = mi.key("jh_proj");
        usesKey = mi.key("jh_uses");
        xpKey = mi.key("jh_xp");
        gloveItems = mi.key("jh_glove_items");
        gloveBlock = mi.key("jh_glove_block");
        ballData = mi.key("jh_ball");
        ballName = mi.key("jh_ball_name");
        soulKey = mi.key("jh_souls");
        ghostKey = mi.key("jh_ghost_cd");
        frostKey = mi.key("frost");
        slowKey = mi.key("slow_sword");
        saddleSpeed = mi.key("fast_saddle_speed");
        saddleJump = mi.key("fast_saddle_jump");
        spiritOwnerKey = new NamespacedKey(plugin, "spirit_owner");
        Bukkit.getScheduler().runTaskTimer(plugin, this::tick1, 1L, 1L);
        Bukkit.getScheduler().runTaskTimer(plugin, this::tick10, 20L, 10L);
    }

    private double cfg(String k, double d) {
        return mi.cfg(k, d);
    }

    private String id(ItemStack it) {
        return mi.id(it);
    }

    // =====================================================================
    // 每 tick：追踪箭、冻结、变身、回旋斧、二段跳
    // =====================================================================
    private void tick1() {
        tick++;
        // 追踪箭
        for (Iterator<Projectile> i = homing.iterator(); i.hasNext(); ) {
            Projectile pr = i.next();
            if (!pr.isValid() || pr.getTicksLived() > 200 || (pr instanceof AbstractArrow a && a.isInBlock())) {
                i.remove();
                continue;
            }
            LivingEntity best = null;
            double bd = 400;
            for (Entity en : pr.getNearbyEntities(20, 20, 20)) {
                if (!MoonItems.hostile(en)) continue;
                double d = en.getLocation().distanceSquared(pr.getLocation());
                if (d < bd) {
                    bd = d;
                    best = (LivingEntity) en;
                }
            }
            if (best == null) continue;
            Vector v = pr.getVelocity();
            double speed = Math.max(0.6, v.length());
            Vector to = best.getLocation().add(0, best.getHeight() / 2, 0).toVector().subtract(pr.getLocation().toVector()).normalize();
            Vector nv = v.clone().normalize().multiply(0.7).add(to.multiply(0.3)).normalize().multiply(speed);
            pr.setVelocity(nv);
        }
        // 寒霜箭冻住的生物
        for (Iterator<Map.Entry<UUID, Object[]>> i = frozen.entrySet().iterator(); i.hasNext(); ) {
            Object[] f = i.next().getValue();
            LivingEntity le = (LivingEntity) f[0];
            if (!le.isValid() || tick > (long) f[2]) {
                unmod(le, Attribute.MOVEMENT_SPEED, frostKey);
                unmod(le, Attribute.JUMP_STRENGTH, frostKey);
                i.remove();
                continue;
            }
            Location at = ((Location) f[1]).clone();
            at.setYaw(le.getLocation().getYaw());
            at.setPitch(le.getLocation().getPitch());
            if (le.getLocation().distanceSquared(at) > 0.01) le.teleport(at);
            le.setVelocity(new Vector());
        }
        // 变身
        long now = System.currentTimeMillis();
        for (UUID u : new ArrayList<>(morphs.keySet())) {
            Player p = Bukkit.getPlayer(u);
            Object[] m = morphs.get(u);
            LivingEntity body = (LivingEntity) m[0];
            if (p == null || !p.isOnline() || !body.isValid() || p.getWorld() != body.getWorld() || now > (long) m[1]) {
                endMorph(u, p != null && now > (long) m[1] ? "&7变身时间到了" : null);
                continue;
            }
            body.teleport(p.getLocation());
        }
        // 回旋斧
        for (UUID u : new ArrayList<>(booms.keySet())) boomTick(u);
        // 二段跳（每 2 tick 看一次落地）
        if (tick % 2 == 0) for (Player p : Bukkit.getOnlinePlayers()) jumpLegs(p);
        // 摔落保护过期
        if (tick % 100 == 0) noFall.values().removeIf(t -> t < System.currentTimeMillis());
    }

    // =====================================================================
    // 每 10 tick：穿戴效果、快马鞍
    // =====================================================================
    private void tick10() {
        World main = Bukkit.getWorlds().get(0);
        long t = main.getTime();
        boolean night = t >= 13000 && t < 23000;
        Set<UUID> riding = new HashSet<>();
        for (Player p : Bukkit.getOnlinePlayers()) {
            ItemStack chest = p.getInventory().getChestplate(), helm = p.getInventory().getHelmet();
            if (mi.is(chest, "shadow_cloak") && night && p.getWorld().equals(main)) {
                nightVision(p);
                p.addPotionEffect(new PotionEffect(PotionEffectType.SPEED, 40, 0, true, false, true));
            }
            if (mi.is(helm, "water_helmet") && p.isUnderWater()) {
                nightVision(p);
                p.addPotionEffect(new PotionEffect(PotionEffectType.WATER_BREATHING, 60, 0, true, false, true));
            }
            if (p.getVehicle() instanceof AbstractHorse h) {
                riding.add(h.getUniqueId());
                boolean fast = mi.is(h.getInventory().getSaddle(), "fast_saddle");
                if (fast) {
                    mod(h, Attribute.MOVEMENT_SPEED, saddleSpeed, cfg("fast-saddle-speed", 1.6) - 1);
                    mod(h, Attribute.JUMP_STRENGTH, saddleJump, cfg("fast-saddle-jump", 1.4) - 1);
                    saddleHorses.add(h.getUniqueId());
                } else {
                    unmodSaddle(h);
                    saddleHorses.remove(h.getUniqueId());
                }
            }
        }
        // 玩家下马后上面的循环看不到这匹马了，这里补清残留属性（马已消失就只删记录，临时修饰符本来也不存档）
        for (Iterator<UUID> i = saddleHorses.iterator(); i.hasNext(); ) {
            UUID u = i.next();
            if (riding.contains(u)) continue;
            Entity e = Bukkit.getEntity(u);
            if (e instanceof AbstractHorse h) unmodSaddle(h);
            i.remove();
        }
        long now = System.currentTimeMillis();
        boltSpots.removeIf(b -> now - (long) b[1] > 3000);
    }

    private static void nightVision(Player p) {
        PotionEffect cur = p.getPotionEffect(PotionEffectType.NIGHT_VISION);
        if (cur == null || (cur.getDuration() < 300 && cur.getDuration() != PotionEffect.INFINITE_DURATION))
            p.addPotionEffect(new PotionEffect(PotionEffectType.NIGHT_VISION, 400, 0, true, false, true));
    }

    /** 临时属性（不存档） */
    private static void mod(LivingEntity e, Attribute a, NamespacedKey k, double scalar) {
        AttributeInstance ai = e.getAttribute(a);
        if (ai == null) return;
        AttributeModifier old = ai.getModifier(k);
        if (old != null && Math.abs(old.getAmount() - scalar) < 1e-9) return;
        if (old != null) ai.removeModifier(k);
        ai.addTransientModifier(new AttributeModifier(k, scalar, AttributeModifier.Operation.ADD_SCALAR));
    }

    private static void unmod(LivingEntity e, Attribute a, NamespacedKey k) {
        AttributeInstance ai = e.getAttribute(a);
        if (ai != null && ai.getModifier(k) != null) ai.removeModifier(k);
    }

    private void unmodSaddle(AbstractHorse h) {
        unmod(h, Attribute.MOVEMENT_SPEED, saddleSpeed);
        unmod(h, Attribute.JUMP_STRENGTH, saddleJump);
    }

    // =====================================================================
    // 弓和箭
    // =====================================================================
    private Set<String> tags(Entity e) {
        String s = e.getPersistentDataContainer().get(projKey, PersistentDataType.STRING);
        return s == null ? Set.of() : new HashSet<>(Arrays.asList(s.split(",")));
    }

    private void tag(Entity e, Set<String> t) {
        if (!t.isEmpty()) e.getPersistentDataContainer().set(projKey, PersistentDataType.STRING, String.join(",", t));
    }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onShoot(EntityShootBowEvent e) {
        if (!(e.getEntity() instanceof Player p)) return;
        String bow = id(e.getBow()), arrow = id(e.getConsumable());
        if (bow == null && arrow == null) return;
        if ("firework_bow".equals(bow)) { // 换成烟花
            Entity old = e.getProjectile();
            Vector v = old.getVelocity();
            Firework fw = p.getWorld().spawn(p.getEyeLocation().add(p.getLocation().getDirection().multiply(0.6)), Firework.class, f -> {
                FireworkMeta fm = f.getFireworkMeta();
                Color[] cs = {Color.RED, Color.ORANGE, Color.YELLOW, Color.LIME, Color.AQUA, Color.BLUE, Color.FUCHSIA, Color.WHITE};
                FireworkEffect.Type[] ts = FireworkEffect.Type.values();
                fm.addEffect(FireworkEffect.builder().with(ts[rnd.nextInt(ts.length)]).withColor(cs[rnd.nextInt(cs.length)], cs[rnd.nextInt(cs.length)])
                        .withFade(cs[rnd.nextInt(cs.length)]).trail(rnd.nextBoolean()).flicker(rnd.nextBoolean()).build());
                fm.setPower(1);
                f.setFireworkMeta(fm);
                f.setShotAtAngle(true);
                f.setShooter(p);
                f.getPersistentDataContainer().set(projKey, PersistentDataType.STRING, "nodmg");
            });
            fw.setVelocity(v);
            e.setProjectile(fw);
            e.setConsumeItem(false);
            return;
        }
        if (!(e.getProjectile() instanceof AbstractArrow a)) return;
        Set<String> t = new HashSet<>();
        if (arrow != null && arrow.endsWith("_arrow")) {
            t.add(arrow);
            a.setPickupStatus(AbstractArrow.PickupStatus.DISALLOWED); // 特殊箭射出去就没了，免得捡回来无限用
        }
        if ("thunder_bow".equals(bow)) t.add("thunder_arrow");
        if ("heaven_bow".equals(bow)) {
            t.add("thunder_arrow");
            t.add("homing_arrow");
            t.add("pierce_arrow");
        }
        if (t.contains("pierce_arrow")) a.setPierceLevel(Math.max(a.getPierceLevel(), 4));
        tag(a, t);
        if (t.contains("homing_arrow")) homing.add(a);
        if ("multi_bow".equals(bow)) {
            for (int deg : new int[]{-10, 10}) {
                Vector v = a.getVelocity().clone().rotateAroundY(Math.toRadians(deg));
                org.bukkit.entity.Arrow x = p.launchProjectile(org.bukkit.entity.Arrow.class, v);
                x.setPickupStatus(AbstractArrow.PickupStatus.CREATIVE_ONLY);
                x.setCritical(a.isCritical());
                x.setPierceLevel(a.getPierceLevel());
                x.setFireTicks(a.getFireTicks());
                tag(x, t);
                if (t.contains("homing_arrow")) homing.add(x);
            }
        }
    }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onHit(ProjectileHitEvent e) {
        Projectile pr = e.getEntity();
        Entity he = e.getHitEntity();
        Block hb = e.getHitBlock();
        // 风暴三叉戟：命中必落雷
        if (pr instanceof Trident tr && tr.getShooter() instanceof Player p && mi.is(tr.getItemStack(), "storm_trident")) {
            if (he == null || mi.mayHurt(p, he) || he instanceof Enemy) strike(p, he != null ? he.getLocation() : pr.getLocation());
            return;
        }
        Set<String> t = tags(pr);
        if (t.isEmpty()) return;
        // 凋零之杖的头颅：自己处理，不让原版爆炸伤人
        if (pr instanceof WitherSkull && t.contains("staff")) {
            e.setCancelled(true);
            if (pr.getShooter() instanceof Player p) staffHit(p, pr.getLocation(), he);
            pr.remove();
            return;
        }
        if (!(pr.getShooter() instanceof Player p)) return;
        homing.remove(pr);
        Location at = he != null ? he.getLocation() : pr.getLocation();
        if (t.contains("tp_arrow")) {
            e.setCancelled(true);
            pr.remove();
            Location dest = null;
            if (hb != null && e.getHitBlockFace() != null) {
                BlockFace f = e.getHitBlockFace();
                Block to = hb.getRelative(f);
                if (f == BlockFace.DOWN) to = to.getRelative(BlockFace.DOWN);
                if (to.isPassable() && to.getRelative(BlockFace.UP).isPassable()) dest = to.getLocation().add(0.5, 0, 0.5);
            } else if (he != null) {
                Vector back = p.getLocation().toVector().subtract(he.getLocation().toVector()).setY(0);
                if (back.lengthSquared() > 0.01) back.normalize();
                dest = he.getLocation().add(back.multiply(he.getWidth() / 2 + 0.8));
            }
            if (dest == null) dest = pr.getLocation();
            if (dest.getWorld() != p.getWorld()) return;
            dest.setYaw(p.getLocation().getYaw());
            dest.setPitch(p.getLocation().getPitch());
            if (!plugin.tpReady(p)) return;
            if (!p.teleport(dest)) return;
            plugin.tpMark(p);
            p.setFallDistance(0);
            p.playSound(dest, Sound.ENTITY_ENDERMAN_TELEPORT, 0.8f, 1.2f);
            return;
        }
        if (t.contains("hook_arrow") && hb != null) {
            Vector v = pr.getLocation().toVector().subtract(p.getLocation().toVector());
            double len = v.length();
            if (len > 0.5 && len < 64 && pr.getWorld() == p.getWorld()) {
                Vector vel = v.normalize().multiply(Math.min(3.2, 0.8 + len * 0.1));
                vel.setY(vel.getY() + 0.45);
                p.setVelocity(vel);
                noFall.put(p.getUniqueId(), System.currentTimeMillis() + 10000);
                p.playSound(p.getLocation(), Sound.ENTITY_FISHING_BOBBER_RETRIEVE, 1f, 0.8f);
            }
            pr.remove();
            return;
        }
        if (t.contains("light_arrow") && hb != null) {
            BlockFace f = e.getHitBlockFace();
            if (f != null && f != BlockFace.DOWN && hb.getType().isSolid()) {
                Block to = hb.getRelative(f);
                if (to.getType().isAir()) {
                    if (mi.canPlace(p, to, hb, Material.TORCH)) {
                        if (f == BlockFace.UP) to.setType(Material.TORCH);
                        else {
                            BlockData bd = Material.WALL_TORCH.createBlockData();
                            ((Directional) bd).setFacing(f);
                            to.setBlockData(bd);
                        }
                        p.playSound(to.getLocation(), Sound.BLOCK_WOOD_PLACE, 0.8f, 1.2f);
                    } else MoonItems.bar(p, "这里是别人的领地，光箭没插上火把", NamedTextColor.YELLOW);
                }
            }
            pr.remove();
            return;
        }
        if (t.contains("frost_arrow") && he instanceof LivingEntity le && mi.mayHurt(p, le)) freeze(le, (int) (cfg("frost-seconds", 3) * 20));
        if (t.contains("blast_arrow")) {
            double r = cfg("blast-arrow-radius", 3), dmg = cfg("blast-arrow-damage", 6);
            at.getWorld().spawnParticle(Particle.EXPLOSION, at, 2, 0.3, 0.3, 0.3, 0);
            at.getWorld().playSound(at, Sound.ENTITY_GENERIC_EXPLODE, 0.7f, 1.3f);
            for (Entity en : at.getWorld().getNearbyEntities(at, r, r, r))
                if (MoonItems.hostile(en)) mi.hurt(p, (LivingEntity) en, dmg);
            if (hb != null) pr.remove();
        }
        if (t.contains("thunder_arrow")) {
            if (he == null || MoonItems.hostile(he) || mi.mayHurt(p, he)) strike(p, at);
        }
    }

    private void freeze(LivingEntity le, int ticks) {
        mod(le, Attribute.MOVEMENT_SPEED, frostKey, -1);
        mod(le, Attribute.JUMP_STRENGTH, frostKey, -1);
        le.setFreezeTicks(Math.max(le.getFreezeTicks(), 140));
        frozen.put(le.getUniqueId(), new Object[]{le, le.getLocation(), tick + ticks});
        le.getWorld().spawnParticle(Particle.SNOWFLAKE, le.getLocation().add(0, 1, 0), 30, 0.4, 0.6, 0.4, 0.02);
        le.getWorld().playSound(le.getLocation(), Sound.BLOCK_GLASS_BREAK, 0.7f, 1.6f);
    }

    // ---------- 雷：只伤该伤的 ----------
    void strike(Player owner, Location l) {
        if (l == null || l.getWorld() == null) return;
        LightningStrike ls = l.getWorld().strikeLightning(l);
        ls.setCausingPlayer(owner);
        bolts.put(ls.getUniqueId(), owner.getUniqueId());
        boltSpots.add(new Object[]{l.clone(), System.currentTimeMillis()});
        UUID id = ls.getUniqueId();
        Bukkit.getScheduler().runTaskLater(plugin, () -> bolts.remove(id), 60L);
    }

    @EventHandler(priority = EventPriority.LOW, ignoreCancelled = true)
    public void onBoltDamage(EntityDamageByEntityEvent e) {
        if (MoonItems.checking) return;
        Entity d = e.getDamager();
        UUID o = bolts.get(d.getUniqueId());
        if (o != null) {
            Player p = Bukkit.getPlayer(o);
            if (p == null || !mi.mayHurt(p, e.getEntity())) e.setCancelled(true);
            return;
        }
        if (d instanceof Firework && tags(d).contains("nodmg")) e.setCancelled(true);
    }

    @EventHandler(ignoreCancelled = true)
    public void onBoltBurn(EntityCombustByEntityEvent e) {
        UUID o = bolts.get(e.getCombuster().getUniqueId());
        if (o == null) return;
        Player p = Bukkit.getPlayer(o);
        if (p == null || !mi.mayHurt(p, e.getEntity())) e.setCancelled(true);
    }

    @EventHandler(ignoreCancelled = true)
    public void onBoltFire(BlockIgniteEvent e) {
        if (e.getIgnitingEntity() != null && bolts.containsKey(e.getIgnitingEntity().getUniqueId()) && !plugin.getConfig().getBoolean("lightning-fire", false))
            e.setCancelled(true);
    }

    @EventHandler(ignoreCancelled = true)
    public void onBoltTransform(EntityTransformEvent e) {
        if (e.getTransformReason() != EntityTransformEvent.TransformReason.LIGHTNING) return;
        Location l = e.getEntity().getLocation();
        for (Object[] b : boltSpots) {
            Location bl = (Location) b[0];
            if (bl.getWorld() == l.getWorld() && bl.distanceSquared(l) < 25) {
                e.setCancelled(true); // 道具的雷不把猪变僵尸猪灵、村民变女巫
                return;
            }
        }
    }

    // =====================================================================
    // 近战
    // =====================================================================
    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onMelee(EntityDamageByEntityEvent e) {
        if (MoonItems.checking || !(e.getDamager() instanceof Player p) || !(e.getEntity() instanceof LivingEntity v)) return;
        if (e.getCause() != EntityDamageEvent.DamageCause.ENTITY_ATTACK && e.getCause() != EntityDamageEvent.DamageCause.ENTITY_SWEEP_ATTACK) return;
        if (morphs.containsKey(p.getUniqueId())) endMorph(p.getUniqueId(), "&7你出手了，变回原样");
        ItemStack hand = p.getInventory().getItemInMainHand();
        String id = id(hand);
        if (id == null) return;
        switch (id) {
            case "soul_scythe" -> {
                int souls = hand.getItemMeta().getPersistentDataContainer().getOrDefault(soulKey, PersistentDataType.INTEGER, 0);
                e.setDamage(e.getDamage() + Math.min(cfg("soul-scythe-max", 10), souls * cfg("soul-scythe-per-kill", 0.05)));
            }
            case "execute_sword", "eclipse_blade" -> {
                double max = v.getAttribute(Attribute.MAX_HEALTH) == null ? v.getHealth() : v.getAttribute(Attribute.MAX_HEALTH).getValue();
                if (!(v instanceof Player) && !MoonItems.BOSSES.contains(v.getType()) && v.getHealth() < max * cfg("execute-threshold", 0.2)) {
                    e.setDamage(Math.max(e.getDamage(), (v.getHealth() + v.getAbsorptionAmount()) * 25 + 100));
                    v.getWorld().spawnParticle(Particle.DAMAGE_INDICATOR, v.getLocation().add(0, 1, 0), 12, 0.3, 0.5, 0.3, 0.1);
                    p.playSound(p.getLocation(), Sound.ENTITY_PLAYER_ATTACK_CRIT, 1f, 0.6f);
                }
            }
            case "slow_sword" -> {
                v.addPotionEffect(new PotionEffect(PotionEffectType.SLOWNESS, 60, 1));
                mod(v, Attribute.JUMP_STRENGTH, slowKey, -0.5);
                UUID u = v.getUniqueId();
                Bukkit.getScheduler().runTaskLater(plugin, () -> {
                    Entity en = Bukkit.getEntity(u);
                    if (en instanceof LivingEntity le) unmod(le, Attribute.JUMP_STRENGTH, slowKey);
                }, 60L);
            }
            default -> {
            }
        }
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onMeleeAfter(EntityDamageByEntityEvent e) {
        if (MoonItems.checking || !(e.getEntity() instanceof LivingEntity v)) return;
        // 吸血
        if (e.getDamager() instanceof Player p && (e.getCause() == EntityDamageEvent.DamageCause.ENTITY_ATTACK || e.getCause() == EntityDamageEvent.DamageCause.ENTITY_SWEEP_ATTACK)) {
            String id = id(p.getInventory().getItemInMainHand());
            double ratio = "vampire_sword".equals(id) ? cfg("vampire-ratio", 0.15) : "eclipse_blade".equals(id) ? cfg("eclipse-vampire-ratio", 0.2) : 0;
            if (ratio > 0) {
                double heal = Math.min(e.getFinalDamage(), v.getHealth()) * ratio;
                AttributeInstance mh = p.getAttribute(Attribute.MAX_HEALTH);
                if (mh != null && heal > 0) p.setHealth(Math.min(mh.getValue(), p.getHealth() + heal));
            }
        }
        // 反伤胸甲
        if (v instanceof Player victim && !reflecting && e.getCause() == EntityDamageEvent.DamageCause.ENTITY_ATTACK
                && e.getDamager() instanceof LivingEntity attacker && mi.is(victim.getInventory().getChestplate(), "thorns_chest")) {
            double back = e.getFinalDamage() * cfg("thorns-ratio", 0.3);
            if (back > 0) {
                reflecting = true;
                try {
                    attacker.damage(back, victim);
                } finally {
                    reflecting = false;
                }
            }
        }
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void onSoulKill(EntityDeathEvent e) {
        Player k = e.getEntity().getKiller();
        if (k == null || !(e.getEntity() instanceof Enemy)) return;
        ItemStack hand = k.getInventory().getItemInMainHand();
        if (!mi.is(hand, "soul_scythe")) return;
        ItemMeta m = hand.getItemMeta();
        int souls = m.getPersistentDataContainer().getOrDefault(soulKey, PersistentDataType.INTEGER, 0);
        double max = cfg("soul-scythe-max", 10), per = cfg("soul-scythe-per-kill", 0.05);
        if (souls * per >= max) return;
        souls++;
        m.getPersistentDataContainer().set(soulKey, PersistentDataType.INTEGER, souls);
        MoonItems.setLoreLine(m, "当前加成：", String.format("+%.2f 伤害（%d 个灵魂）", Math.min(max, souls * per), souls));
        hand.setItemMeta(m);
    }

    // =====================================================================
    // 右键
    // =====================================================================
    @EventHandler(priority = EventPriority.HIGH)
    public void onUse(PlayerInteractEvent e) {
        // 跑酷世界里 ParkourManager 在 LOWEST 取消交互，道具不触发；别的原因被取消的交互照旧处理
        if (e.isCancelled() && plugin.parkour != null && plugin.parkour.isParkour(e.getPlayer().getWorld())) return;
        if (e.getAction() != Action.RIGHT_CLICK_AIR && e.getAction() != Action.RIGHT_CLICK_BLOCK) return;
        EquipmentSlot hand = e.getHand();
        if (hand == null) return;
        ItemStack it = e.getItem();
        String id = id(it);
        if (id == null) return;
        if (hand == EquipmentSlot.OFF_HAND && !id.equals("pocket_bench")) return;
        Player p = e.getPlayer();
        // 同一 tick 里重复触发（点方块又点空气）只算一次
        String stamp = Bukkit.getCurrentTick() + ":" + id;
        if (stamp.equals(lastUse.get(p.getUniqueId()))) {
            if (!isArmor(id)) e.setCancelled(true);
            return;
        }
        Block b = e.getClickedBlock();
        BlockFace face = e.getBlockFace();
        switch (id) {
            case "blood_magnet" -> {
                e.setCancelled(true);
                World w = Bukkit.getWorlds().get(0);
                long t = w.getTime();
                if (!p.getWorld().equals(w) || t < 13000 || t >= 23000) {
                    MoonItems.bar(p, "要在主世界的夜里才能用", NamedTextColor.YELLOW);
                    break;
                }
                if (plugin.gameplay.moon() != 0) {
                    MoonItems.bar(p, "今晚已经有月相了", NamedTextColor.YELLOW);
                    break;
                }
                MoonItems.consume(p, hand);
                Bukkit.broadcast(JiangHu.PREFIX.append(Component.text(p.getName() + " 用血月磁石唤来了血月！", NamedTextColor.RED)));
                plugin.gameplay.startMoon(w, 1);
            }
            case "ore_finder" -> {
                e.setCancelled(true);
                if (!mi.cooldown(p, id, cfg("ore-finder-cooldown", 30))) break;
                oreScan(p);
                ItemMeta m = it.getItemMeta();
                int uses = m.getPersistentDataContainer().getOrDefault(usesKey, PersistentDataType.INTEGER, (int) cfg("ore-finder-uses", 20)) - 1;
                if (uses <= 0) {
                    MoonItems.consume(p, hand);
                    MoonItems.bar(p, "洞穴探测器用坏了", NamedTextColor.GRAY);
                    p.playSound(p.getLocation(), Sound.ENTITY_ITEM_BREAK, 1f, 1f);
                } else {
                    m.getPersistentDataContainer().set(usesKey, PersistentDataType.INTEGER, uses);
                    MoonItems.setLoreLine(m, "剩余次数：", String.valueOf(uses));
                    it.setItemMeta(m);
                }
            }
            case "grow_powder" -> {
                e.setCancelled(true);
                if (b != null) grow(p, b, hand);
            }
            case "build_wand" -> {
                if (b == null) break;
                e.setCancelled(true);
                BuildWand.use(plugin, p, b, face);
            }
            case "horn" -> {
                e.setCancelled(true);
                openHorn(p);
            }
            case "home_compass" -> {
                e.setCancelled(true);
                goHome(p);
            }
            case "storm_trident" -> {
                if (!p.isSneaking()) break;
                e.setCancelled(true);
                if (!mi.cooldown(p, id, cfg("storm-dash-cooldown", 3))) break;
                Vector v = p.getLocation().getDirection().multiply(cfg("storm-dash-speed", 2.0));
                if (v.getY() < 0.2) v.setY(Math.max(v.getY(), 0.3));
                p.setVelocity(v);
                noFall.put(p.getUniqueId(), System.currentTimeMillis() + 6000);
                p.getWorld().playSound(p.getLocation(), Sound.ITEM_TRIDENT_RIPTIDE_1, 1f, 1f);
                p.getWorld().spawnParticle(Particle.SPLASH, p.getLocation(), 40, 0.4, 0.4, 0.4, 0.2);
            }
            case "boomerang_axe" -> {
                e.setCancelled(true);
                throwAxe(p);
            }
            case "wind_sword" -> {
                e.setCancelled(true);
                if (mi.cooldown(p, id, cfg("wind-sword-cooldown", 4))) wave(p, cfg("wind-sword-damage", 6), 8);
            }
            case "eclipse_blade" -> {
                e.setCancelled(true);
                if (mi.cooldown(p, id, cfg("eclipse-wave-cooldown", 3))) wave(p, cfg("eclipse-wave-damage", 8), 8);
            }
            case "thor_hammer" -> {
                e.setCancelled(true);
                if (!mi.cooldown(p, id, cfg("thor-hammer-cooldown", 5))) break;
                RayTraceResult r = p.getWorld().rayTrace(p.getEyeLocation(), p.getEyeLocation().getDirection(), 40, FluidCollisionMode.NEVER, true, 0.4,
                        en -> en instanceof LivingEntity && !en.equals(p));
                if (r == null) {
                    mi.resetCooldown(p, id);
                    MoonItems.bar(p, "40 格内没有目标", NamedTextColor.GRAY);
                    break;
                }
                Location l = r.getHitEntity() != null ? r.getHitEntity().getLocation() : r.getHitPosition().toLocation(p.getWorld());
                strike(p, l);
            }
            case "carry_glove" -> {
                if (b == null) break;
                ItemMeta m = it.getItemMeta();
                if (m.getPersistentDataContainer().has(gloveItems)) {
                    e.setCancelled(true);
                    gloveDrop(p, it, b, face);
                } else if (p.isSneaking() && (b.getType() == Material.CHEST || b.getType() == Material.BARREL)) {
                    e.setCancelled(true);
                    gloveTake(p, it, b);
                }
            }
            case "pet_ball" -> {
                e.setCancelled(true);
                Long guard = ballGuard.remove(p.getUniqueId());
                if (guard != null && guard > System.currentTimeMillis()) break;
                if (b != null && it.getItemMeta().getPersistentDataContainer().has(ballData)) ballRelease(p, it, b, face);
            }
            case "pocket_bench" -> {
                e.setCancelled(true);
                if (hand == EquipmentSlot.OFF_HAND) p.openEnchanting(p.getLocation(), true);
                else if (p.isSneaking()) p.openAnvil(p.getLocation(), true);
                else p.openWorkbench(p.getLocation(), true);
            }
            case "xp_bottle" -> {
                e.setCancelled(true);
                ItemMeta m = it.getItemMeta();
                int stored = m.getPersistentDataContainer().getOrDefault(xpKey, PersistentDataType.INTEGER, 0);
                if (stored > 0) {
                    p.giveExp(stored);
                    m.getPersistentDataContainer().remove(xpKey);
                    MoonItems.setLoreLine(m, "存着：", "空");
                    MoonItems.bar(p, "取出了 " + stored + " 点经验", NamedTextColor.GREEN);
                } else {
                    int total = p.calculateTotalExperiencePoints();
                    if (total <= 0) {
                        MoonItems.bar(p, "你身上没有经验可以存", NamedTextColor.GRAY);
                        break;
                    }
                    p.setExperienceLevelAndProgress(0);
                    m.getPersistentDataContainer().set(xpKey, PersistentDataType.INTEGER, total);
                    MoonItems.setLoreLine(m, "存着：", total + " 点经验");
                    MoonItems.bar(p, "存入了 " + total + " 点经验", NamedTextColor.GREEN);
                }
                it.setItemMeta(m);
                p.playSound(p.getLocation(), Sound.ENTITY_EXPERIENCE_ORB_PICKUP, 0.8f, 1f);
            }
            case "death_compass" -> {
                e.setCancelled(true);
                Location l = p.getLastDeathLocation();
                if (l == null || l.getWorld() == null) {
                    MoonItems.bar(p, "还没有死亡记录", NamedTextColor.GRAY);
                    break;
                }
                if (!plugin.tpReady(p)) break;
                MoonItems.consume(p, hand);
                if (p.teleport(l.clone().add(0.5, 0, 0.5))) plugin.tpMark(p);
                p.setFallDistance(0);
                p.playSound(p.getLocation(), Sound.ENTITY_ENDERMAN_TELEPORT, 0.8f, 1f);
            }
            case "team_beacon" -> {
                e.setCancelled(true);
                List<Player> others = new ArrayList<>();
                for (Player o : Bukkit.getOnlinePlayers()) if (!o.equals(p)) others.add(o);
                if (others.isEmpty()) {
                    MoonItems.bar(p, "现在没有其他玩家在线", NamedTextColor.GRAY);
                    break;
                }
                if (!plugin.tpReady(p)) break;
                if (!mi.cooldown(p, id, cfg("team-beacon-cooldown", 300))) break;
                for (Player o : others) p.performCommand("tpahere " + o.getName());
                JiangHu.msg(p, "&a已向 " + others.size() + " 位在线玩家发出「过来」的请求，等他们同意");
            }
            case "fly_pack" -> {
                e.setCancelled(true);
                MoonItems.consume(p, hand);
                int n = (int) cfg("fly-pack-tickets", 3);
                // 同一个 rid 重试：结果不确定时网页会去重，不会多给；只有确定没发出去才退道具
                String rid = "fly-" + UUID.randomUUID();
                mi.grantRetry(p, "fly_global", n, "", rid, res -> {
                    if (res == MoonItems.GrantResult.OK) {
                        if (p.isOnline()) JiangHu.msg(p, "&b获得 " + n + " 张全图飞行券，菜单里点「全图飞行」使用");
                    } else if (res == MoonItems.GrantResult.FAILED) {
                        if (p.isOnline()) {
                            mi.give(p, "fly_pack", 1);
                            JiangHu.msg(p, "&e飞行券包已退回");
                        } else {
                            plugin.getLogger().warning("飞行券包发放失败但玩家已离线，未退回：" + p.getName() + " rid=" + rid);
                        }
                    } else {
                        plugin.getLogger().warning("飞行券发放结果未知（rid=" + rid + " 玩家=" + p.getName() + " 张数=" + n + "）");
                        if (p.isOnline()) JiangHu.msg(p, "&e飞行券发放结果未知，请稍后到菜单看全图飞行券，没有的话找管理员（别重复用飞行券包）");
                    }
                });
            }
            case "blood_mark", "black_mark", "death_mark" -> {
                e.setCancelled(true);
                mi.redeemMarks(p);
            }
            case "wither_staff" -> {
                e.setCancelled(true);
                if (!mi.cooldown(p, id, cfg("wither-staff-cooldown", 1))) break;
                WitherSkull sk = p.launchProjectile(WitherSkull.class);
                sk.setYield(0f);
                sk.setIsIncendiary(false);
                sk.getPersistentDataContainer().set(projKey, PersistentDataType.STRING, "staff");
                p.playSound(p.getLocation(), Sound.ENTITY_WITHER_SHOOT, 0.7f, 1.2f);
            }
            case "rein", "totem_charm", "unbreak_badge" -> e.setCancelled(true);
            default -> {
                return;
            }
        }
        lastUse.put(p.getUniqueId(), stamp);
    }

    private static boolean isArmor(String id) {
        return id.endsWith("_chest") || id.endsWith("_boots") || id.endsWith("_helmet") || id.endsWith("_legs") || id.equals("shadow_cloak") || id.equals("ghost_coat");
    }

    // ---------- 洞穴探测器 ----------
    private static Color oreColor(Material m) {
        String n = m.name();
        if (n.contains("DIAMOND")) return Color.AQUA;
        if (n.contains("EMERALD")) return Color.LIME;
        if (n.contains("GOLD")) return Color.YELLOW;
        if (n.contains("IRON")) return Color.fromRGB(0xD8AF93);
        if (n.contains("REDSTONE")) return Color.RED;
        if (n.contains("LAPIS")) return Color.BLUE;
        if (n.contains("COPPER")) return Color.ORANGE;
        if (n.contains("QUARTZ")) return Color.WHITE;
        if (n.contains("DEBRIS")) return Color.PURPLE;
        return Color.GRAY;
    }

    private void oreScan(Player p) {
        Location c = p.getLocation();
        World w = p.getWorld();
        int r = (int) cfg("ore-finder-radius", 16), found = 0;
        int minY = Math.max(w.getMinHeight(), c.getBlockY() - r), maxY = Math.min(w.getMaxHeight() - 1, c.getBlockY() + r);
        List<BlockDisplay> shown = new ArrayList<>();
        outer:
        for (int x = c.getBlockX() - r; x <= c.getBlockX() + r; x++)
            for (int z = c.getBlockZ() - r; z <= c.getBlockZ() + r; z++) {
                if (!w.isChunkLoaded(x >> 4, z >> 4)) continue;
                for (int y = minY; y <= maxY; y++) {
                    Block b = w.getBlockAt(x, y, z);
                    Material m = b.getType();
                    if (!m.name().endsWith("_ORE") && m != Material.ANCIENT_DEBRIS) continue;
                    BlockData bd = b.getBlockData();
                    Color col = oreColor(m);
                    BlockDisplay d = w.spawn(b.getLocation(), BlockDisplay.class, x2 -> {
                        x2.setBlock(bd);
                        x2.setGlowing(true);
                        x2.setGlowColorOverride(col);
                        x2.setVisibleByDefault(false);
                        x2.setPersistent(false);
                        x2.setTransformation(new Transformation(new Vector3f(0.02f, 0.02f, 0.02f), new AxisAngle4f(), new Vector3f(0.96f, 0.96f, 0.96f), new AxisAngle4f()));
                    });
                    p.showEntity(plugin, d);
                    shown.add(d);
                    if (++found >= 400) break outer;
                }
            }
        MoonItems.bar(p, found == 0 ? "附近 " + r + " 格内没有矿" : "找到 " + found + " 块矿石，发光 10 秒", found == 0 ? NamedTextColor.GRAY : NamedTextColor.AQUA);
        p.playSound(p.getLocation(), Sound.BLOCK_BEACON_POWER_SELECT, 0.6f, 1.6f);
        Bukkit.getScheduler().runTaskLater(plugin, () -> shown.forEach(Entity::remove), (long) (cfg("ore-finder-seconds", 10) * 20));
    }

    // ---------- 催熟粉 ----------
    private void grow(Player p, Block center, EquipmentSlot hand) {
        int r = (int) cfg("grow-powder-radius", 4), n = 0;
        boolean denied = false;
        for (int x = -r; x <= r; x++)
            for (int z = -r; z <= r; z++)
                for (int y = -2; y <= 2; y++) {
                    Block b = center.getRelative(x, y, z);
                    Material m = b.getType();
                    boolean crop = b.getBlockData() instanceof Ageable a && a.getAge() < a.getMaximumAge() && (Tag.CROPS.isTagged(m) || m == Material.NETHER_WART || m == Material.SWEET_BERRY_BUSH || m == Material.COCOA);
                    boolean sapling = Tag.SAPLINGS.isTagged(m) || m == Material.BAMBOO_SAPLING;
                    if (!crop && !sapling) continue;
                    if (!mi.canPlace(p, b, b.getRelative(BlockFace.DOWN), m)) {
                        denied = true;
                        continue;
                    }
                    for (int i = 0; i < 16 && b.getType() == m; i++) {
                        if (b.getBlockData() instanceof Ageable a && a.getAge() >= a.getMaximumAge()) break;
                        if (!b.applyBoneMeal(BlockFace.UP)) break;
                    }
                    if (b.getBlockData() instanceof Ageable a && crop && a.getAge() < a.getMaximumAge()) { // 骨粉催不动的直接设满
                        a.setAge(a.getMaximumAge());
                        b.setBlockData(a);
                    }
                    b.getWorld().spawnParticle(Particle.HAPPY_VILLAGER, b.getLocation().add(0.5, 0.5, 0.5), 6, 0.3, 0.3, 0.3);
                    n++;
                }
        if (n > 0) {
            MoonItems.consume(p, hand);
            p.playSound(p.getLocation(), Sound.ITEM_BONE_MEAL_USE, 1f, 1f);
            MoonItems.bar(p, "催熟了 " + n + " 株" + (denied ? "（别人领地里的没动）" : ""), NamedTextColor.GREEN);
        } else MoonItems.bar(p, denied ? "这里是别人的领地，催熟不了" : "附近没有能催熟的庄稼或树苗", NamedTextColor.GRAY);
    }

    // ---------- 全服喇叭 ----------
    private static final ClickCallback.Options OPTS = ClickCallback.Options.builder().uses(1).lifetime(Duration.ofMinutes(5)).build();

    private void openHorn(Player p) {
        p.showDialog(Dialog.create(f -> f.empty()
                .base(DialogBase.builder(Component.text("全服喇叭")).canCloseWithEscape(true).afterAction(DialogBase.DialogAfterAction.CLOSE)
                        .body(List.of(DialogBody.plainMessage(Component.text("说一句话（40 字以内），全服都会在屏幕上看到", NamedTextColor.GRAY), 300)))
                        .inputs(List.of(DialogInput.text("t", Component.text("内容")).maxLength(40).width(300).build())).build())
                .type(DialogType.confirmation(
                        ActionButton.create(Component.text("广播"), null, 120, DialogAction.customClick((v, a) -> {
                            String t = v.getText("t");
                            Bukkit.getScheduler().runTask(plugin, () -> hornSend(p, t));
                        }, OPTS)),
                        ActionButton.create(Component.text("取消"), null, 120, DialogAction.customClick((v, a) -> {}, OPTS))))));
    }

    private void hornSend(Player p, String t) {
        if (!p.isOnline()) return;
        t = t == null ? "" : t.replaceAll("[&§\\n\\r]", "").trim();
        if (t.isEmpty()) return;
        if (t.length() > 40) t = t.substring(0, 40);
        if (!mi.takeOne(p, "horn")) {
            JiangHu.msg(p, "&c喇叭不在背包里了");
            return;
        }
        NamedTextColor[] cs = {NamedTextColor.GOLD, NamedTextColor.AQUA, NamedTextColor.LIGHT_PURPLE, NamedTextColor.GREEN, NamedTextColor.YELLOW};
        NamedTextColor c = cs[rnd.nextInt(cs.length)];
        Title title = Title.title(Component.text(p.getName() + " 喊道", NamedTextColor.WHITE), Component.text(t, c),
                Title.Times.times(Duration.ofMillis(300), Duration.ofSeconds(4), Duration.ofMillis(700)));
        for (Player o : Bukkit.getOnlinePlayers()) {
            o.showTitle(title);
            o.playSound(o.getLocation(), Sound.ITEM_GOAT_HORN_SOUND_0, 0.8f, 1f);
        }
        Bukkit.broadcast(Component.text("[喇叭] ", NamedTextColor.GOLD).append(Component.text(p.getName() + "：", NamedTextColor.WHITE)).append(Component.text(t, c)));
    }

    // ---------- 归家罗盘 ----------
    private void goHome(Player p) {
        UUID u = p.getUniqueId();
        if (homeTasks.containsKey(u) || !mi.ready(p, "home_compass")) return;
        if (!plugin.tpReady(p)) return;
        Location start = p.getLocation();
        int[] n = {0};
        int id = Bukkit.getScheduler().runTaskTimer(plugin, () -> {
            if (!p.isOnline() || p.getWorld() != start.getWorld() || p.getLocation().distanceSquared(start) > 0.36) {
                cancelHome(p, "&7你动了，回家取消");
                return;
            }
            n[0]++;
            p.sendActionBar(Component.text("回家中… " + String.format("%.1f", Math.max(0, 3 - n[0] * 0.25)) + " 秒，别动", NamedTextColor.AQUA));
            p.getWorld().spawnParticle(Particle.PORTAL, p.getLocation().add(0, 1, 0), 10, 0.4, 0.8, 0.4, 0.2);
            if (n[0] >= 12) {
                Bukkit.getScheduler().cancelTask(homeTasks.remove(u));
                if (!plugin.tpReady(p)) return;
                Location bed = p.getRespawnLocation();
                Location dest = bed != null ? bed : Bukkit.getWorlds().get(0).getSpawnLocation();
                if (!p.teleport(dest)) return;
                plugin.tpMark(p);
                p.playSound(dest, Sound.ENTITY_ENDERMAN_TELEPORT, 0.8f, 1f);
                MoonItems.bar(p, bed != null ? "回到了床边" : "没有床，回到了出生点", NamedTextColor.GREEN);
                mi.cooldown(p, "home_compass", cfg("home-compass-cooldown", 600));
            }
        }, 5L, 5L).getTaskId();
        homeTasks.put(u, id);
    }

    private void cancelHome(Player p, String why) {
        Integer t = homeTasks.remove(p.getUniqueId());
        if (t == null) return;
        Bukkit.getScheduler().cancelTask(t);
        if (why != null && p.isOnline()) JiangHu.msg(p, why);
    }

    // ---------- 回旋斧 ----------
    private void throwAxe(Player p) {
        if (booms.containsKey(p.getUniqueId())) return;
        int slot = p.getInventory().getHeldItemSlot();
        ItemStack item = p.getInventory().getItem(slot);
        if (item == null) return;
        Boom b = new Boom();
        b.item = item.clone();
        b.slot = slot;
        b.pos = p.getEyeLocation().subtract(0, 0.3, 0);
        b.dir = p.getEyeLocation().getDirection().normalize();
        p.getInventory().setItem(slot, null);
        b.disp = p.getWorld().spawn(b.pos, ItemDisplay.class, d -> {
            d.setItemStack(b.item);
            d.setPersistent(false);
            d.setTeleportDuration(1);
        });
        booms.put(p.getUniqueId(), b);
        p.playSound(p.getLocation(), Sound.ENTITY_PLAYER_ATTACK_SWEEP, 1f, 0.8f);
    }

    private void boomTick(UUID u) {
        Boom b = booms.get(u);
        Player p = Bukkit.getPlayer(u);
        if (p == null || !p.isOnline() || p.isDead()) return; // 下线/死亡在各自事件里处理
        b.t++;
        if (b.pos.getWorld() != p.getWorld() || b.t > 100) {
            boomReturn(p);
            return;
        }
        if (!b.back) {
            Location next = b.pos.clone().add(b.dir.clone().multiply(0.9));
            if (next.getBlock().getType().isSolid() || b.t >= 14) b.back = true;
            else b.pos = next;
        } else {
            Vector to = p.getEyeLocation().subtract(0, 0.4, 0).toVector().subtract(b.pos.toVector());
            if (to.length() < 1.3) {
                boomReturn(p);
                return;
            }
            b.pos.add(to.normalize().multiply(1.1));
        }
        Location show = b.pos.clone();
        show.setYaw((b.t * 47) % 360);
        if (b.disp.isValid()) b.disp.teleport(show);
        double dmg = cfg("boomerang-damage", 7);
        for (Entity en : b.pos.getWorld().getNearbyEntities(b.pos, 1.3, 1.3, 1.3)) {
            if (!MoonItems.hostile(en) || !b.hit.add(en.getUniqueId())) continue;
            mi.hurt(p, (LivingEntity) en, dmg);
        }
        if (b.t % 4 == 0) b.pos.getWorld().playSound(b.pos, Sound.ENTITY_PLAYER_ATTACK_SWEEP, 0.4f, 1.4f);
    }

    /** 斧头飞回来：放回原格子，被占了就塞背包，塞不下掉脚下 */
    private void boomReturn(Player p) {
        Boom b = booms.remove(p.getUniqueId());
        if (b == null) return;
        if (b.disp != null) b.disp.remove();
        ItemStack cur = p.getInventory().getItem(b.slot);
        if (cur == null || cur.getType().isAir()) p.getInventory().setItem(b.slot, b.item);
        else for (ItemStack left : p.getInventory().addItem(b.item).values()) p.getWorld().dropItemNaturally(p.getLocation(), left);
    }

    // ---------- 剑气 ----------
    private void wave(Player p, double dmg, double range) {
        Location eye = p.getEyeLocation();
        Vector d = eye.getDirection().normalize();
        Set<UUID> hit = new HashSet<>();
        p.getWorld().playSound(eye, Sound.ENTITY_PLAYER_ATTACK_SWEEP, 1f, 0.7f);
        for (double s = 0.8; s <= range; s += 0.5) {
            Location pt = eye.clone().add(d.clone().multiply(s));
            if (pt.getBlock().getType().isSolid()) break;
            pt.getWorld().spawnParticle(Particle.SWEEP_ATTACK, pt, 1, 0, 0, 0, 0);
            pt.getWorld().spawnParticle(Particle.CLOUD, pt, 2, 0.1, 0.1, 0.1, 0.01);
            for (Entity en : pt.getWorld().getNearbyEntities(pt, 0.9, 0.9, 0.9))
                if (MoonItems.hostile(en) && hit.add(en.getUniqueId())) mi.hurt(p, (LivingEntity) en, dmg);
        }
    }

    // ---------- 凋零之杖 ----------
    private void staffHit(Player p, Location at, Entity he) {
        at.getWorld().spawnParticle(Particle.SMOKE, at, 20, 0.4, 0.4, 0.4, 0.05);
        at.getWorld().playSound(at, Sound.ENTITY_WITHER_HURT, 0.5f, 1.5f);
        double dmg = cfg("wither-staff-damage", 8), splash = cfg("wither-staff-splash", 4);
        if (he instanceof LivingEntity le && MoonItems.hostile(le)) {
            mi.hurt(p, le, dmg);
            le.addPotionEffect(new PotionEffect(PotionEffectType.WITHER, 100, 1));
        }
        for (Entity en : at.getWorld().getNearbyEntities(at, 2, 2, 2))
            if (!en.equals(he) && MoonItems.hostile(en)) mi.hurt(p, (LivingEntity) en, splash);
    }

    @EventHandler(ignoreCancelled = true)
    public void onSkullBoom(ExplosionPrimeEvent e) {
        if (e.getEntity() instanceof WitherSkull && tags(e.getEntity()).contains("staff")) e.setCancelled(true);
    }

    // ---------- 搬运手套 ----------
    private void gloveTake(Player p, ItemStack glove, Block b) {
        if (!(b.getState() instanceof Container c)) return;
        if (c.getInventory().getHolder() instanceof org.bukkit.block.DoubleChest) {
            MoonItems.bar(p, "大箱子搬不动，只能搬单个箱子或木桶", NamedTextColor.YELLOW);
            return;
        }
        if (!mi.canBreak(p, b)) {
            MoonItems.bar(p, "这里是别人的领地，搬不走", NamedTextColor.YELLOW);
            return;
        }
        org.bukkit.inventory.Inventory inv = c.getInventory();
        for (HumanEntity h : new ArrayList<>(inv.getViewers())) h.closeInventory();
        ItemStack[] items = inv.getContents();
        int used = 0;
        for (int i = 0; i < items.length; i++) {
            if (items[i] == null || items[i].getType().isAir()) items[i] = ItemStack.empty();
            else used++;
        }
        byte[] data = ItemStack.serializeItemsAsBytes(items);
        ItemMeta m = glove.getItemMeta();
        m.getPersistentDataContainer().set(gloveItems, PersistentDataType.BYTE_ARRAY, data);
        m.getPersistentDataContainer().set(gloveBlock, PersistentDataType.STRING, b.getBlockData().getAsString());
        MoonItems.setLoreLine(m, "装着：", (b.getType() == Material.CHEST ? "箱子" : "木桶") + "（" + used + " 格有东西）");
        glove.setItemMeta(m);
        p.getInventory().setItemInMainHand(glove);
        inv.clear(); // 先清空再拆，拆的时候不会掉东西
        b.setType(Material.AIR);
        p.playSound(b.getLocation(), Sound.BLOCK_CHEST_CLOSE, 1f, 0.8f);
        MoonItems.bar(p, "收进了手套，右键地面放下", NamedTextColor.GREEN);
    }

    private void gloveDrop(Player p, ItemStack glove, Block b, BlockFace face) {
        Block to = b.isReplaceable() ? b : b.getRelative(face == null ? BlockFace.UP : face);
        if (!to.isReplaceable()) {
            MoonItems.bar(p, "这里放不下", NamedTextColor.YELLOW);
            return;
        }
        ItemMeta m = glove.getItemMeta();
        PersistentDataContainer pdc = m.getPersistentDataContainer();
        byte[] data = pdc.get(gloveItems, PersistentDataType.BYTE_ARRAY);
        String bs = pdc.get(gloveBlock, PersistentDataType.STRING);
        if (data == null || bs == null) return;
        BlockData bd;
        try {
            bd = Bukkit.createBlockData(bs);
        } catch (Exception ex) {
            bd = Material.CHEST.createBlockData();
        }
        if (!mi.canPlace(p, to, b, bd.getMaterial())) {
            MoonItems.bar(p, "这里是别人的领地，放不下", NamedTextColor.YELLOW);
            return;
        }
        if (bd instanceof Directional d && d.getFaces().contains(p.getFacing().getOppositeFace())) d.setFacing(p.getFacing().getOppositeFace());
        if (bd instanceof org.bukkit.block.data.type.Chest ch) ch.setType(org.bukkit.block.data.type.Chest.Type.SINGLE);
        if (bd instanceof org.bukkit.block.data.Waterlogged wl) wl.setWaterlogged(false);
        ItemStack[] items = ItemStack.deserializeItemsFromBytes(data);
        // 先清手套，再放箱子，避免复制
        pdc.remove(gloveItems);
        pdc.remove(gloveBlock);
        MoonItems.setLoreLine(m, "装着：", "空");
        glove.setItemMeta(m);
        p.getInventory().setItemInMainHand(glove);
        to.setBlockData(bd, false);
        if (to.getState() instanceof Container c) {
            org.bukkit.inventory.Inventory inv = c.getInventory();
            ItemStack[] fit = Arrays.copyOf(items, inv.getSize());
            for (int i = 0; i < fit.length; i++) if (fit[i] != null && fit[i].isEmpty()) fit[i] = null;
            inv.setContents(fit);
            for (int i = inv.getSize(); i < items.length; i++) // 理论上不会发生：格数对不上就掉出来
                if (items[i] != null && !items[i].isEmpty()) to.getWorld().dropItemNaturally(to.getLocation(), items[i]);
        }
        p.playSound(to.getLocation(), Sound.BLOCK_CHEST_OPEN, 1f, 1f);
    }

    // ---------- 抓宠球、骑怪缰绳 ----------
    @EventHandler(priority = EventPriority.HIGH)
    public void onUseEntity(PlayerInteractEntityEvent e) {
        Player p = e.getPlayer();
        if (e.getHand() == EquipmentSlot.HAND && "pet_ball".equals(id(p.getInventory().getItemInMainHand()))) {
            // 客户端点到实体后会再补发一个 use_item；低矮实体瞄得低时服务端会把它判成右键地面，忽略紧接着的这次放宠
            ballGuard.put(p.getUniqueId(), System.currentTimeMillis() + 150);
        }
        Entity en = e.getRightClicked();
        if (en.getPersistentDataContainer().has(mi.key("morph"))) {
            e.setCancelled(true);
            return;
        }
        if (e.getHand() != EquipmentSlot.HAND) return;
        ItemStack it = p.getInventory().getItemInMainHand();
        String id = id(it);
        if (id == null) return;
        if (id.equals("pet_ball")) {
            e.setCancelled(true);
            if (en.getPersistentDataContainer().has(spiritOwnerKey, PersistentDataType.STRING)) {
                MoonItems.bar(p, "这是精灵伙伴，不能收进球里", NamedTextColor.YELLOW);
                return;
            }
            ItemMeta m = it.getItemMeta();
            if (m.getPersistentDataContainer().has(ballData)) {
                MoonItems.bar(p, "球里已经有一只了，先右键地面放出来", NamedTextColor.YELLOW);
                return;
            }
            if (!(en instanceof Animals || en instanceof AbstractVillager) || MoonItems.BOSSES.contains(en.getType())) {
                MoonItems.bar(p, "只能抓动物和村民", NamedTextColor.YELLOW);
                return;
            }
            if (en instanceof Tameable t && t.isTamed() && t.getOwnerUniqueId() != null && !t.getOwnerUniqueId().equals(p.getUniqueId())) {
                MoonItems.bar(p, "这是别人的宠物", NamedTextColor.YELLOW);
                return;
            }
            if (!en.getPassengers().isEmpty() || en.isInsideVehicle()) {
                MoonItems.bar(p, "它身上有人或在坐骑上，抓不了", NamedTextColor.YELLOW);
                return;
            }
            if (!mi.mayHurt(p, en)) {
                MoonItems.bar(p, "这里是别人的领地，抓不了", NamedTextColor.YELLOW);
                return;
            }
            if (en instanceof LivingEntity le && le.isLeashed()) {
                le.setLeashHolder(null);
                en.getWorld().dropItemNaturally(en.getLocation(), new ItemStack(Material.LEAD));
            }
            byte[] data;
            try {
                data = Bukkit.getUnsafe().serializeEntity(en);
            } catch (Throwable ex) {
                MoonItems.bar(p, "这只抓不了", NamedTextColor.YELLOW);
                return;
            }
            // 没起名字的动物用中文种类名（getName() 是服务端英文默认名，如 Cat），起过名字的保留名字
            SpiritManager.Species sp = SpiritManager.Species.of(en.getType());
            String name = en.customName() != null ? net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer.plainText().serialize(en.customName())
                    : sp != null ? sp.name : en.getName();
            m.getPersistentDataContainer().set(ballData, PersistentDataType.BYTE_ARRAY, data);
            m.getPersistentDataContainer().set(ballName, PersistentDataType.STRING, name);
            MoonItems.setLoreLine(m, "装着：", name);
            it.setItemMeta(m);
            p.getInventory().setItemInMainHand(it);
            en.getWorld().spawnParticle(Particle.POOF, en.getLocation().add(0, 0.5, 0), 15, 0.3, 0.3, 0.3, 0.02);
            en.remove();
            p.playSound(p.getLocation(), Sound.ENTITY_ITEM_PICKUP, 1f, 0.6f);
        } else if (id.equals("rein")) {
            e.setCancelled(true);
            if (!(en instanceof LivingEntity) || en instanceof Player || MoonItems.BOSSES.contains(en.getType()) || en.getType() == EntityType.ARMOR_STAND) {
                MoonItems.bar(p, "这个骑不了", NamedTextColor.YELLOW);
                return;
            }
            if (en instanceof Tameable t && t.isTamed() && t.getOwnerUniqueId() != null && !t.getOwnerUniqueId().equals(p.getUniqueId())) {
                MoonItems.bar(p, "这是别人的宠物", NamedTextColor.YELLOW);
                return;
            }
            if (!(en instanceof Enemy) && !mi.mayHurt(p, en)) {
                MoonItems.bar(p, "这里是别人的领地，骑不了", NamedTextColor.YELLOW);
                return;
            }
            if (!en.getPassengers().isEmpty()) return;
            if (p.isInsideVehicle()) p.leaveVehicle();
            en.addPassenger(p);
            MoonItems.bar(p, "骑上去了，蹲下就能下来", NamedTextColor.GREEN);
        } else if (id.equals("carry_glove") || id.equals("wither_staff") || id.equals("thor_hammer") || id.equals("xp_bottle")) {
            // 对着生物右键也照常触发（不然点到怪身上没反应）
            e.setCancelled(true);
        }
    }

    private void ballRelease(Player p, ItemStack ball, Block b, BlockFace face) {
        Block to = b.isPassable() ? b : b.getRelative(face == null ? BlockFace.UP : face);
        if (!to.isPassable()) {
            MoonItems.bar(p, "这里放不出来", NamedTextColor.YELLOW);
            return;
        }
        if (!mi.canPlace(p, to, b, Material.STONE)) {
            MoonItems.bar(p, "这里是别人的领地，放不出来", NamedTextColor.YELLOW);
            return;
        }
        ItemMeta m = ball.getItemMeta();
        byte[] data = m.getPersistentDataContainer().get(ballData, PersistentDataType.BYTE_ARRAY);
        if (data == null) return;
        Entity en;
        try {
            en = Bukkit.getUnsafe().deserializeEntity(data, to.getWorld(), false);
        } catch (Throwable ex) {
            MoonItems.bar(p, "球里的生物读不出来，换个地方再试", NamedTextColor.RED);
            plugin.getLogger().warning("抓宠球放出失败：" + ex);
            return;
        }
        Location at = to.getLocation().add(0.5, 0, 0.5);
        at.setYaw(p.getLocation().getYaw() + 180);
        if (!en.spawnAt(at)) {
            MoonItems.bar(p, "放不出来（可能被别的插件拦了）", NamedTextColor.RED);
            return;
        }
        m.getPersistentDataContainer().remove(ballData);
        m.getPersistentDataContainer().remove(ballName);
        MoonItems.setLoreLine(m, "装着：", "空");
        ball.setItemMeta(m);
        p.getInventory().setItemInMainHand(ball);
        at.getWorld().spawnParticle(Particle.POOF, at.clone().add(0, 0.5, 0), 15, 0.3, 0.3, 0.3, 0.02);
        p.playSound(at, Sound.ENTITY_CHICKEN_EGG, 1f, 1f);
    }

    // ---------- 范围镐 / 熔炉镐 / 连锁斧 ----------
    private static final Map<Material, Material> SMELT = new HashMap<>();

    static {
        SMELT.put(Material.RAW_IRON, Material.IRON_INGOT);
        SMELT.put(Material.RAW_GOLD, Material.GOLD_INGOT);
        SMELT.put(Material.RAW_COPPER, Material.COPPER_INGOT);
        SMELT.put(Material.SAND, Material.GLASS);
        SMELT.put(Material.RED_SAND, Material.GLASS);
        SMELT.put(Material.COBBLESTONE, Material.STONE);
        SMELT.put(Material.COBBLED_DEEPSLATE, Material.DEEPSLATE);
        SMELT.put(Material.ANCIENT_DEBRIS, Material.NETHERITE_SCRAP);
        SMELT.put(Material.NETHERRACK, Material.NETHER_BRICK);
        SMELT.put(Material.CLAY_BALL, Material.BRICK);
        SMELT.put(Material.STONE, Material.SMOOTH_STONE);
        SMELT.put(Material.WET_SPONGE, Material.SPONGE);
        SMELT.put(Material.CACTUS, Material.GREEN_DYE);
    }

    private static final Set<Material> NEVER = Set.of(Material.BEDROCK, Material.OBSIDIAN, Material.CRYING_OBSIDIAN, Material.REINFORCED_DEEPSLATE,
            Material.END_PORTAL_FRAME, Material.BARRIER, Material.RESPAWN_ANCHOR, Material.SPAWNER);

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onBreak(BlockBreakEvent e) {
        if (MoonItems.checking) return;
        Player p = e.getPlayer();
        if (p.getGameMode() == GameMode.CREATIVE || p.getGameMode() == GameMode.SPECTATOR) return;
        ItemStack tool = p.getInventory().getItemInMainHand();
        String id = id(tool);
        if (id == null) return;
        Block b = e.getBlock();
        switch (id) {
            case "smelt_pick" -> {
                if (!e.isDropItems()) return;
                java.util.Collection<ItemStack> drops = b.getDrops(tool, p);
                boolean any = false;
                for (ItemStack d : drops) if (SMELT.containsKey(d.getType())) any = true;
                if (!any) return;
                e.setDropItems(false);
                int smelted = 0;
                for (ItemStack d : drops) {
                    Material to = SMELT.get(d.getType());
                    if (to != null) {
                        smelted += d.getAmount();
                        d = new ItemStack(to, d.getAmount());
                    }
                    b.getWorld().dropItemNaturally(b.getLocation().add(0.5, 0.3, 0.5), d);
                }
                e.setExpToDrop(e.getExpToDrop() + (int) Math.round(smelted * 0.5));
                b.getWorld().spawnParticle(Particle.FLAME, b.getLocation().add(0.5, 0.5, 0.5), 6, 0.25, 0.25, 0.25, 0.01);
            }
            case "area_pick" -> {
                if (p.isSneaking() || NEVER.contains(b.getType())) return;
                BlockFace f = p.getTargetBlockFace(6);
                if (f == null) f = BlockFace.UP;
                float hard = b.getType().getHardness();
                for (int a = -1; a <= 1; a++)
                    for (int c = -1; c <= 1; c++) {
                        if (a == 0 && c == 0) continue;
                        Block o = switch (f) {
                            case UP, DOWN -> b.getRelative(a, 0, c);
                            case NORTH, SOUTH -> b.getRelative(a, c, 0);
                            default -> b.getRelative(0, a, c);
                        };
                        Material m = o.getType();
                        if (m.isAir() || o.isLiquid() || NEVER.contains(m) || m.getHardness() < 0 || m.getHardness() > hard + 0.01) continue;
                        if (o.getState() instanceof org.bukkit.block.TileState || !o.isPreferredTool(tool)) continue;
                        if (!breakExtra(p, o)) return;
                    }
            }
            case "tree_axe" -> {
                if (p.isSneaking() || !Tag.LOGS.isTagged(b.getType())) return;
                Material type = b.getType();
                int max = (int) cfg("tree-axe-max", 128);
                java.util.ArrayDeque<Block> q = new java.util.ArrayDeque<>();
                Set<Block> seen = new HashSet<>();
                seen.add(b);
                q.add(b);
                List<Block> logs = new ArrayList<>();
                while (!q.isEmpty() && logs.size() < max) {
                    Block cur = q.poll();
                    for (int x = -1; x <= 1; x++)
                        for (int y = -1; y <= 1; y++)
                            for (int z = -1; z <= 1; z++) {
                                Block n = cur.getRelative(x, y, z);
                                if (n.getType() != type || !seen.add(n)) continue;
                                logs.add(n);
                                q.add(n);
                            }
                }
                Bukkit.getScheduler().runTask(plugin, () -> { // 等这块先断，再砍剩下的
                    for (Block l : logs) {
                        if (!p.isOnline() || !mi.is(p.getInventory().getItemInMainHand(), "tree_axe")) return;
                        if (l.getType() != type) continue; // 可能已经被别的插件砍掉了
                        if (!breakExtra(p, l)) return;
                    }
                });
            }
            default -> {
            }
        }
    }

    /** 额外挖一块：先过领地检查，扣耐久；工具坏了返回 false */
    private boolean breakExtra(Player p, Block o) {
        ItemStack tool = p.getInventory().getItemInMainHand();
        if (tool.getType().isAir()) return false;
        if (!mi.canBreak(p, o)) return true;
        if (mi.is(tool, "smelt_pick")) o.breakNaturally(tool, true);
        else o.breakNaturally(tool, true);
        p.damageItemStack(EquipmentSlot.HAND, 1);
        return !p.getInventory().getItemInMainHand().getType().isAir();
    }

    // ---------- 广域锄头 ----------
    private static final Map<Material, Material> SEEDS = Map.of(Material.WHEAT_SEEDS, Material.WHEAT, Material.CARROT, Material.CARROTS,
            Material.POTATO, Material.POTATOES, Material.BEETROOT_SEEDS, Material.BEETROOTS, Material.TORCHFLOWER_SEEDS, Material.TORCHFLOWER_CROP,
            Material.PITCHER_POD, Material.PITCHER_CROP, Material.MELON_SEEDS, Material.MELON_STEM, Material.PUMPKIN_SEEDS, Material.PUMPKIN_STEM);
    private static final Set<Material> TILL = Set.of(Material.DIRT, Material.GRASS_BLOCK, Material.DIRT_PATH, Material.COARSE_DIRT, Material.FARMLAND);

    @EventHandler(priority = EventPriority.HIGH)
    public void onHoe(PlayerInteractEvent e) {
        if (e.getAction() != Action.RIGHT_CLICK_BLOCK || e.getHand() != EquipmentSlot.HAND || e.getClickedBlock() == null) return;
        if (!mi.is(e.getItem(), "wide_hoe") || !TILL.contains(e.getClickedBlock().getType())) return;
        Player p = e.getPlayer();
        Block center = e.getClickedBlock();
        e.setCancelled(true);
        int tilled = 0, planted = 0, r = (int) cfg("wide-hoe-radius", 2);
        boolean denied = false;
        for (int x = -r; x <= r; x++)
            for (int z = -r; z <= r; z++) {
                Block b = center.getRelative(x, 0, z);
                if (!TILL.contains(b.getType()) || !b.getRelative(BlockFace.UP).getType().isAir()) continue;
                if (b.getType() != Material.FARMLAND) {
                    if (!mi.canPlace(p, b, b.getRelative(BlockFace.DOWN), Material.FARMLAND)) {
                        denied = true;
                        continue;
                    }
                    b.setType(b.getType() == Material.COARSE_DIRT ? Material.DIRT : Material.FARMLAND);
                    if (b.getType() != Material.FARMLAND) continue;
                    tilled++;
                }
                // 顺手播种
                Material seed = null;
                for (ItemStack s : p.getInventory().getStorageContents())
                    if (s != null && SEEDS.containsKey(s.getType()) && id(s) == null) {
                        seed = s.getType();
                        break;
                    }
                if (seed == null) continue;
                Block up = b.getRelative(BlockFace.UP);
                if (!mi.canPlace(p, up, b, SEEDS.get(seed))) continue;
                up.setType(SEEDS.get(seed));
                p.getInventory().removeItem(new ItemStack(seed, 1));
                planted++;
            }
        if (tilled > 0) p.damageItemStack(EquipmentSlot.HAND, Math.max(1, tilled / 5));
        p.playSound(center.getLocation(), Sound.ITEM_HOE_TILL, 1f, 1f);
        if (denied) MoonItems.bar(p, "别人领地里的地没动", NamedTextColor.YELLOW);
        else if (tilled + planted > 0) MoonItems.bar(p, "耕了 " + tilled + " 块，种下 " + planted + " 颗", NamedTextColor.GREEN);
    }

    // =====================================================================
    // 喝药水
    // =====================================================================
    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onDrink(PlayerItemConsumeEvent e) {
        String id = id(e.getItem());
        if (id == null) return;
        Player p = e.getPlayer();
        if (id.equals("blood_potion")) {
            Bukkit.getScheduler().runTask(plugin, () -> {
                AttributeInstance mh = p.getAttribute(Attribute.MAX_HEALTH);
                if (mh != null && !p.isDead()) p.setHealth(mh.getValue());
                p.getWorld().spawnParticle(Particle.HEART, p.getLocation().add(0, 2, 0), 6, 0.4, 0.3, 0.4);
                p.playSound(p.getLocation(), Sound.ENTITY_PLAYER_LEVELUP, 0.6f, 1.8f);
            });
        } else if (id.equals("morph_potion")) Bukkit.getScheduler().runTask(plugin, () -> startMorph(p));
    }

    // ---------- 变身 ----------
    private static final EntityType[] MORPHS = {EntityType.SHEEP, EntityType.PIG, EntityType.COW, EntityType.CHICKEN, EntityType.CREEPER, EntityType.VILLAGER, EntityType.RABBIT};

    private static final Map<EntityType, String> MORPH_NAMES = Map.of(EntityType.SHEEP, "羊", EntityType.PIG, "猪", EntityType.COW, "牛",
            EntityType.CHICKEN, "鸡", EntityType.CREEPER, "苦力怕", EntityType.VILLAGER, "村民", EntityType.RABBIT, "兔子");

    private void startMorph(Player p) {
        if (!p.isOnline() || p.isDead()) return;
        endMorph(p.getUniqueId(), null);
        EntityType t = MORPHS[rnd.nextInt(MORPHS.length)];
        Class<? extends Entity> cls = t.getEntityClass();
        if (cls == null) return;
        Entity raw = p.getWorld().spawn(p.getLocation(), cls, en -> {
            en.setInvulnerable(true);
            en.setSilent(true);
            en.setPersistent(false);
            en.getPersistentDataContainer().set(mi.key("morph"), PersistentDataType.BYTE, (byte) 1);
            if (en instanceof LivingEntity le) {
                le.setAI(false);
                le.setCollidable(false);
                le.setRemoveWhenFarAway(false);
            }
            if (en instanceof org.bukkit.entity.Ageable a) a.setAdult();
        });
        if (!(raw instanceof LivingEntity body)) {
            raw.remove();
            return;
        }
        p.hideEntity(plugin, body); // 自己第一人称不挡视线
        for (Player o : Bukkit.getOnlinePlayers()) if (!o.equals(p)) o.hideEntity(plugin, p);
        morphs.put(p.getUniqueId(), new Object[]{body, System.currentTimeMillis() + (long) (cfg("morph-seconds", 60) * 1000)});
        p.getWorld().spawnParticle(Particle.POOF, p.getLocation().add(0, 1, 0), 30, 0.4, 0.8, 0.4, 0.05);
        MoonItems.bar(p, "你变成了一只" + MORPH_NAMES.getOrDefault(t, "动物") + "，受伤或出手就会变回来", NamedTextColor.LIGHT_PURPLE);
    }

    private void endMorph(UUID u, String why) {
        Object[] m = morphs.remove(u);
        if (m == null) return;
        ((Entity) m[0]).remove();
        Player p = Bukkit.getPlayer(u);
        if (p == null) return;
        for (Player o : Bukkit.getOnlinePlayers()) if (!o.equals(p)) o.showEntity(plugin, p);
        if (p.isOnline()) {
            p.getWorld().spawnParticle(Particle.POOF, p.getLocation().add(0, 1, 0), 30, 0.4, 0.8, 0.4, 0.05);
            if (why != null) JiangHu.msg(p, why);
        }
    }

    // =====================================================================
    // 受伤相关：变身打断、回家打断、羽落靴、钩索、震地锤、幽灵外套
    // =====================================================================
    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onHurt(EntityDamageEvent e) {
        if (MoonItems.checking || !(e.getEntity() instanceof Player p)) return;
        if (e.getCause() == EntityDamageEvent.DamageCause.FALL) {
            if (mi.is(p.getInventory().getItemInMainHand(), "quake_mace")) {
                double drop = Math.max(p.getFallDistance(), e.getDamage() + 3);
                if (drop >= 3) {
                    e.setCancelled(true);
                    quake(p, drop);
                    return;
                }
            }
            Long nf = noFall.remove(p.getUniqueId());
            if ((nf != null && nf > System.currentTimeMillis()) || mi.is(p.getInventory().getBoots(), "feather_boots")) {
                e.setCancelled(true);
                return;
            }
        }
        if (homeTasks.containsKey(p.getUniqueId())) cancelHome(p, "&7受到伤害，回家被打断");
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onHurtAfter(EntityDamageEvent e) {
        if (MoonItems.checking || !(e.getEntity() instanceof Player p)) return;
        if (morphs.containsKey(p.getUniqueId())) endMorph(p.getUniqueId(), "&7受到伤害，变回原样");
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void onLethal(EntityDamageEvent e) {
        if (MoonItems.checking || !(e.getEntity() instanceof Player p)) return;
        if (!mi.is(p.getInventory().getChestplate(), "ghost_coat")) return;
        String cause = e.getCause().name();
        if (cause.equals("VOID") || cause.equals("KILL") || cause.equals("SUICIDE") || cause.equals("WORLD_BORDER")) return;
        if (e.getFinalDamage() < p.getHealth() + p.getAbsorptionAmount()) return;
        long now = System.currentTimeMillis();
        long cd = p.getPersistentDataContainer().getOrDefault(ghostKey, PersistentDataType.LONG, 0L);
        if (cd > now) return;
        e.setCancelled(true);
        AttributeInstance mh = p.getAttribute(Attribute.MAX_HEALTH);
        p.setHealth(Math.min(mh == null ? 20 : mh.getValue(), cfg("ghost-coat-health", 8)));
        p.addPotionEffect(new PotionEffect(PotionEffectType.INVISIBILITY, 100, 0));
        p.addPotionEffect(new PotionEffect(PotionEffectType.SPEED, 100, 1));
        p.getPersistentDataContainer().set(ghostKey, PersistentDataType.LONG, now + (long) (cfg("ghost-coat-cooldown", 600) * 1000));
        p.getWorld().spawnParticle(Particle.SOUL, p.getLocation().add(0, 1, 0), 30, 0.4, 0.8, 0.4, 0.05);
        p.playSound(p.getLocation(), Sound.ENTITY_VEX_CHARGE, 1f, 0.6f);
        p.showTitle(Title.title(Component.empty(), Component.text("幽灵外套替你挡下了致命一击", NamedTextColor.AQUA),
                Title.Times.times(Duration.ofMillis(100), Duration.ofSeconds(2), Duration.ofMillis(400))));
    }

    private void quake(Player p, double drop) {
        double dmg = Math.min(cfg("quake-max-damage", 60), drop * cfg("quake-damage-per-block", 2));
        double r = cfg("quake-radius", 5);
        Location at = p.getLocation();
        at.getWorld().spawnParticle(Particle.EXPLOSION, at, 3, 1, 0.2, 1, 0);
        at.getWorld().spawnParticle(Particle.BLOCK, at, 60, 2, 0.2, 2, at.clone().subtract(0, 1, 0).getBlock().getBlockData());
        at.getWorld().playSound(at, Sound.ITEM_MACE_SMASH_GROUND_HEAVY, 1f, 0.8f);
        for (Entity en : at.getWorld().getNearbyEntities(at, r, r, r)) {
            if (!MoonItems.hostile(en) || en.getLocation().distanceSquared(at) > r * r) continue;
            mi.hurt(p, (LivingEntity) en, dmg);
            Vector kb = en.getLocation().toVector().subtract(at.toVector()).setY(0);
            if (kb.lengthSquared() > 0.01) kb.normalize();
            en.setVelocity(kb.multiply(1.2).setY(0.8));
        }
    }

    // ---------- 浮空护腿（二段跳） ----------
    boolean doubleJump(Player p) {
        return dj.contains(p.getUniqueId());
    }

    /** 领地飞行接手时放掉二段跳 */
    void releaseDoubleJump(Player p) {
        dj.remove(p.getUniqueId());
    }

    private boolean flyPerm(Player p) {
        return p.isOp() || p.hasPermission("essentials.fly") || (p.hasPermission("jianghu.fly.claim") && plugin.inOwnClaim(p));
    }

    private void jumpLegs(Player p) {
        UUID u = p.getUniqueId();
        // 跑酷世界不给二段跳/飞行，防止用靴子作弊
        if (plugin.parkour != null && plugin.parkour.isParkour(p.getWorld())) {
            dj.remove(u);
            p.setAllowFlight(false);
            p.setFlying(false);
            return;
        }
        boolean wear = mi.is(p.getInventory().getLeggings(), "jump_legs") && MoonItems.survival(p);
        if (wear && !dj.contains(u) && flyPerm(p)) return; // 有飞行权限的不接管
        if (wear) {
            if (dj.contains(u) && flyPerm(p)) { // 中途拿到飞行券：交还
                dj.remove(u);
                return;
            }
            if (p.isOnGround() && !p.getAllowFlight()) p.setAllowFlight(true);
            dj.add(u);
        } else if (dj.remove(u)) {
            if (MoonItems.survival(p) && !flyPerm(p)) {
                p.setFlying(false);
                p.setAllowFlight(false);
            }
        }
    }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onToggleFly(PlayerToggleFlightEvent e) {
        Player p = e.getPlayer();
        if (!e.isFlying() || !dj.contains(p.getUniqueId()) || !MoonItems.survival(p) || flyPerm(p)) return;
        e.setCancelled(true);
        p.setFlying(false);
        p.setAllowFlight(false); // 落地后再打开
        Vector v = p.getLocation().getDirection().setY(0);
        if (v.lengthSquared() > 0.01) v.normalize().multiply(0.35);
        v.setY(cfg("double-jump-power", 0.9));
        p.setVelocity(v);
        p.setFallDistance(0);
        p.getWorld().spawnParticle(Particle.CLOUD, p.getLocation(), 12, 0.3, 0.05, 0.3, 0.02);
        p.playSound(p.getLocation(), Sound.ENTITY_BREEZE_JUMP, 0.6f, 1.2f);
    }

    // ---------- 月影斗篷：怪离远了就不追 ----------
    @EventHandler(ignoreCancelled = true)
    public void onTarget(EntityTargetLivingEntityEvent e) {
        if (!(e.getTarget() instanceof Player p) || !(e.getEntity() instanceof Enemy)) return;
        if (!mi.is(p.getInventory().getChestplate(), "shadow_cloak")) return;
        if (e.getEntity().getWorld() == p.getWorld() && e.getEntity().getLocation().distanceSquared(p.getLocation()) > 64) e.setCancelled(true);
    }

    // ---------- 不死护符 ----------
    @EventHandler(priority = EventPriority.LOWEST)
    public void onDeath(PlayerDeathEvent e) {
        Player p = e.getPlayer();
        endMorph(p.getUniqueId(), null);
        cancelHome(p, null);
        Boom b = booms.remove(p.getUniqueId());
        if (b != null) {
            if (b.disp != null) b.disp.remove();
            if (e.getKeepInventory()) e.getItemsToKeep().add(b.item);
            else e.getDrops().add(b.item);
        }
        if (e.getKeepInventory() || !mi.has(p, "totem_charm")) return;
        mi.takeOne(p, "totem_charm");
        e.setKeepInventory(true);
        e.setKeepLevel(true);
        e.getDrops().clear();
        e.setDroppedExp(0);
        if (b != null) p.getInventory().addItem(b.item); // 回旋斧也留着
        JiangHu.msg(p, "&6不死护符碎了，你的东西和经验都保住了");
    }

    // ---------- 不碎徽章（铁砧） ----------
    @EventHandler
    public void onAnvil(PrepareAnvilEvent e) {
        ItemStack a = e.getInventory().getFirstItem(), b = e.getInventory().getSecondItem();
        if (!mi.is(b, "unbreak_badge") || a == null || a.getType().isAir() || a.getType().getMaxDurability() <= 0 || a.getAmount() != 1) return;
        ItemMeta m = a.getItemMeta();
        if (m == null || m.isUnbreakable()) return;
        ItemStack out = a.clone();
        ItemMeta om = out.getItemMeta();
        om.setUnbreakable(true);
        out.setItemMeta(om);
        e.setResult(out);
        e.getView().setRepairCost((int) cfg("unbreak-badge-levels", 5));
        e.getView().setRepairItemCountCost(1);
    }

    // =====================================================================
    // 进出服
    // =====================================================================
    @EventHandler
    public void onJoin(PlayerJoinEvent e) {
        for (UUID u : morphs.keySet()) {
            Player m = Bukkit.getPlayer(u);
            if (m != null && !m.equals(e.getPlayer())) e.getPlayer().hideEntity(plugin, m);
        }
    }

    @EventHandler
    public void onQuit(PlayerQuitEvent e) {
        Player p = e.getPlayer();
        endMorph(p.getUniqueId(), null);
        cancelHome(p, null);
        boomReturn(p);
        if (dj.remove(p.getUniqueId()) && MoonItems.survival(p) && !flyPerm(p)) {
            p.setFlying(false);
            p.setAllowFlight(false);
        }
        lastUse.remove(p.getUniqueId());
        ballGuard.remove(p.getUniqueId());
    }

    @EventHandler
    public void onWorld(PlayerChangedWorldEvent e) {
        endMorph(e.getPlayer().getUniqueId(), null);
    }

    void shutdown() {
        for (UUID u : new ArrayList<>(morphs.keySet())) endMorph(u, null);
        for (UUID u : new ArrayList<>(booms.keySet())) {
            Player p = Bukkit.getPlayer(u);
            if (p != null) boomReturn(p);
        }
        for (UUID u : new ArrayList<>(dj)) {
            Player p = Bukkit.getPlayer(u);
            if (p != null && MoonItems.survival(p) && !flyPerm(p)) p.setAllowFlight(false);
        }
        dj.clear();
        for (Object[] f : frozen.values()) {
            unmod((LivingEntity) f[0], Attribute.MOVEMENT_SPEED, frostKey);
            unmod((LivingEntity) f[0], Attribute.JUMP_STRENGTH, frostKey);
        }
        frozen.clear();
        for (UUID u : saddleHorses) {
            Entity e = Bukkit.getEntity(u);
            if (e instanceof AbstractHorse h) unmodSaddle(h);
        }
        saddleHorses.clear();
    }
}
