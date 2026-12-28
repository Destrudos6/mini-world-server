package site.zefx.jianghu;

import net.kyori.adventure.key.Key;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import org.bukkit.Bukkit;
import org.bukkit.GameMode;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.block.Block;
import org.bukkit.block.data.Levelled;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.block.Action;
import org.bukkit.event.entity.EntityDamageEvent;
import org.bukkit.event.entity.EntityRegainHealthEvent;
import org.bukkit.event.entity.PlayerDeathEvent;
import org.bukkit.event.player.PlayerInteractEvent;
import org.bukkit.event.player.PlayerItemConsumeEvent;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.event.player.PlayerRespawnEvent;
import org.bukkit.event.world.ClockTimeSkipEvent;
import org.bukkit.inventory.EquipmentSlot;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.PotionMeta;
import org.bukkit.persistence.PersistentDataType;
import org.bukkit.potion.PotionEffect;
import org.bukkit.potion.PotionEffectType;
import org.bukkit.potion.PotionType;
import org.bukkit.scheduler.BukkitTask;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;

/**
 * 口渴值与理智值：生存/冒险模式在线缓慢消耗口渴值，理智值随清醒时间和受伤下降。
 * 状态缓存在内存里，登录/退出/定时/关服写入玩家 PDC，不在每 tick 读写 PDC。
 */
final class Vitals implements Listener {
    private static final Key HUD_FONT = Key.key("jianghu", "hud");
    private static final char ICON_THIRST_FULL = '\uE100';
    private static final char ICON_THIRST_EMPTY = '\uE101';
    private static final char ICON_SANITY_FULL = '\uE102';
    private static final char ICON_SANITY_EMPTY = '\uE103';
    private static final long HUNGER_SNAPSHOT_TTL_MS = 24L * 60 * 60 * 1000;
    private static final int LOW_EFFECT_TICKS = 40;

    private final JiangHu plugin;
    private final boolean enabled;
    private final NamespacedKey keyThirst;
    private final NamespacedKey keySanity;
    private final NamespacedKey keyAwake;

    private final double thirstMax;
    private final double thirstDecayInterval;
    private final double thirstDecayAmount;
    private final double thirstRestoreOnSleep;
    private final double waterBottleRestore;
    private final double waterBucketRestore;
    private final double waterEdgeRestore;
    private final double drinkCooldownSeconds;
    private final double emptyDamageAmount;
    private final double emptyDamageInterval;
    private final double sanityMax;
    private final double sanityDamageLoss;
    private final double sanityDamageCooldown;
    private final double awakeHoursThreshold;
    private final double awakeDecayInterval;
    private final double awakeDecayAmount;
    private final double sanityRestoreOnSleep;
    private final double sanityLowThreshold;
    private final int nauseaAmplifier;
    private final int slownessAmplifier;
    private final double regenMultiplier;

    private final Map<UUID, State> states = new HashMap<>();
    private final Map<UUID, HungerSnapshot> hungerOnDeath = new HashMap<>();
    private BukkitTask tickTask;
    private BukkitTask saveTask;
    private boolean internalDamage;
    private long lastHungerCleanup;

    private static final class State {
        double thirst;
        double sanity;
        double awakeSeconds;
        double thirstDecayAccum;
        double emptyDamageAccum;
        double awakeDecayAccum;
        long lastUpdateMs;
        long drinkReadyMs;
        long lastDamageDeductMs;
        boolean low;
        boolean dirty;

        State(double thirst, double sanity, double awakeSeconds) {
            this.thirst = thirst;
            this.sanity = sanity;
            this.awakeSeconds = awakeSeconds;
        }
    }

    private record HungerSnapshot(int food, float saturation, float exhaustion, long at) {
    }

    Vitals(JiangHu plugin) {
        this.plugin = plugin;
        this.enabled = plugin.getConfig().getBoolean("vitals.enabled", true);
        this.keyThirst = new NamespacedKey(plugin, "thirst");
        this.keySanity = new NamespacedKey(plugin, "sanity");
        this.keyAwake = new NamespacedKey(plugin, "awake_seconds");
        this.thirstMax = Math.max(1, plugin.getConfig().getDouble("vitals.thirst.max", 100));
        this.thirstDecayInterval = plugin.getConfig().getDouble("vitals.thirst.decay-interval-seconds", 60);
        this.thirstDecayAmount = plugin.getConfig().getDouble("vitals.thirst.decay-amount", 1);
        this.thirstRestoreOnSleep = plugin.getConfig().getDouble("vitals.thirst.restore-on-sleep", 20);
        this.waterBottleRestore = plugin.getConfig().getDouble("vitals.thirst.water-bottle-restore", 30);
        this.waterBucketRestore = plugin.getConfig().getDouble("vitals.thirst.water-bucket-restore", 40);
        this.waterEdgeRestore = plugin.getConfig().getDouble("vitals.thirst.water-edge-restore", 15);
        this.drinkCooldownSeconds = plugin.getConfig().getDouble("vitals.thirst.drink-cooldown-seconds", 1.5);
        this.emptyDamageAmount = plugin.getConfig().getDouble("vitals.thirst.empty-damage-amount", 1.0);
        this.emptyDamageInterval = plugin.getConfig().getDouble("vitals.thirst.empty-damage-interval-seconds", 4);
        this.sanityMax = Math.max(1, plugin.getConfig().getDouble("vitals.sanity.max", 100));
        this.sanityDamageLoss = plugin.getConfig().getDouble("vitals.sanity.damage-loss", 4);
        this.sanityDamageCooldown = plugin.getConfig().getDouble("vitals.sanity.damage-cooldown-seconds", 2);
        this.awakeHoursThreshold = plugin.getConfig().getDouble("vitals.sanity.awake-hours-threshold", 2);
        this.awakeDecayInterval = plugin.getConfig().getDouble("vitals.sanity.awake-decay-interval-seconds", 60);
        this.awakeDecayAmount = plugin.getConfig().getDouble("vitals.sanity.awake-decay-amount", 1);
        this.sanityRestoreOnSleep = plugin.getConfig().getDouble("vitals.sanity.restore-on-sleep", 100);
        this.sanityLowThreshold = plugin.getConfig().getDouble("vitals.sanity.low-threshold", 30);
        this.nauseaAmplifier = Math.max(0, plugin.getConfig().getInt("vitals.sanity.nausea-amplifier", 0));
        this.slownessAmplifier = Math.max(0, plugin.getConfig().getInt("vitals.sanity.slowness-amplifier", 0));
        this.regenMultiplier = Math.max(0, plugin.getConfig().getDouble("vitals.sanity.regen-multiplier", 0.5));
        if (enabled) {
            tickTask = Bukkit.getScheduler().runTaskTimer(plugin, this::tickAll, 20L, 20L);
            saveTask = Bukkit.getScheduler().runTaskTimer(plugin, this::saveOnline, 1200L, 1200L);
        }
    }

    private static boolean activeMode(Player p) {
        GameMode gm = p.getGameMode();
        return gm == GameMode.SURVIVAL || gm == GameMode.ADVENTURE;
    }

    private static double clamp(double v, double min, double max) {
        return Math.max(min, Math.min(max, v));
    }

    private State state(Player p) {
        State s = states.get(p.getUniqueId());
        if (s != null) return s;
        var pdc = p.getPersistentDataContainer();
        double t = pdc.getOrDefault(keyThirst, PersistentDataType.DOUBLE, thirstMax);
        double sa = pdc.getOrDefault(keySanity, PersistentDataType.DOUBLE, sanityMax);
        double aw = pdc.getOrDefault(keyAwake, PersistentDataType.DOUBLE, 0.0);
        s = new State(clamp(t, 0, thirstMax), clamp(sa, 0, sanityMax), Math.max(0, aw));
        s.lastUpdateMs = System.currentTimeMillis();
        states.put(p.getUniqueId(), s);
        return s;
    }

    private void save(Player p, State s) {
        var pdc = p.getPersistentDataContainer();
        pdc.set(keyThirst, PersistentDataType.DOUBLE, s.thirst);
        pdc.set(keySanity, PersistentDataType.DOUBLE, s.sanity);
        pdc.set(keyAwake, PersistentDataType.DOUBLE, s.awakeSeconds);
        s.dirty = false;
    }

    private void saveOnline() {
        long now = System.currentTimeMillis();
        if (now - lastHungerCleanup >= 300_000L) {
            lastHungerCleanup = now;
            hungerOnDeath.entrySet().removeIf(en -> now - en.getValue().at() > HUNGER_SNAPSHOT_TTL_MS);
        }
        if (!enabled) return;
        for (Player p : Bukkit.getOnlinePlayers()) {
            State s = states.get(p.getUniqueId());
            if (s != null && s.dirty) save(p, s);
        }
    }

    void shutdown() {
        if (tickTask != null) tickTask.cancel();
        if (saveTask != null) saveTask.cancel();
        for (Player p : Bukkit.getOnlinePlayers()) {
            State s = states.get(p.getUniqueId());
            if (s != null) save(p, s);
        }
        states.clear();
    }

    // =====================================================================
    // 每秒推进
    // =====================================================================
    private void tickAll() {
        if (!enabled) return;
        long now = System.currentTimeMillis();
        for (Player p : Bukkit.getOnlinePlayers()) {
            try {
                tick(p, now);
            } catch (Throwable ex) {
                plugin.getLogger().warning("更新口渴/理智失败（" + p.getName() + "）：" + ex);
            }
        }
    }

    private void tick(Player p, long now) {
        State s = state(p);
        double delta = Math.max(0, (now - s.lastUpdateMs) / 1000.0);
        s.lastUpdateMs = now;
        if (delta > 60) delta = 60;
        if (p.isDead() || !p.isOnline()) return;
        if (!activeMode(p)) {
            s.thirstDecayAccum = 0;
            s.emptyDamageAccum = 0;
            s.awakeDecayAccum = 0;
            return;
        }
        // 口渴：缓慢消耗，归零后按间隔扣血
        if (s.thirst > 0) {
            s.emptyDamageAccum = 0;
            if (thirstDecayInterval > 0 && thirstDecayAmount > 0) {
                s.thirstDecayAccum += delta;
                while (s.thirstDecayAccum >= thirstDecayInterval && s.thirst > 0) {
                    s.thirstDecayAccum -= thirstDecayInterval;
                    s.thirst = clamp(s.thirst - thirstDecayAmount, 0, thirstMax);
                    s.dirty = true;
                }
            }
        } else {
            s.thirstDecayAccum = 0;
            if (emptyDamageInterval > 0 && emptyDamageAmount > 0) {
                s.emptyDamageAccum += delta;
                while (s.emptyDamageAccum >= emptyDamageInterval) {
                    s.emptyDamageAccum -= emptyDamageInterval;
                    if (p.isDead() || !activeMode(p)) break;
                    dealThirstDamage(p);
                }
            }
        }
        // 理智：持续清醒超过阈值后缓慢下降；睡着时不计清醒时间
        if (p.isSleeping()) {
            s.awakeDecayAccum = 0;
        } else {
            s.awakeSeconds += delta;
            s.dirty = true;
            if (s.awakeSeconds >= awakeHoursThreshold * 3600.0) {
                if (awakeDecayInterval > 0 && awakeDecayAmount > 0) {
                    s.awakeDecayAccum += delta;
                    while (s.awakeDecayAccum >= awakeDecayInterval) {
                        s.awakeDecayAccum -= awakeDecayInterval;
                        setSanity(p, s, s.sanity - awakeDecayAmount);
                    }
                }
            } else {
                s.awakeDecayAccum = 0;
            }
        }
        syncLow(p, s);
    }

    private void dealThirstDamage(Player p) {
        if (p.isDead() || !activeMode(p) || emptyDamageAmount <= 0) return;
        internalDamage = true;
        try {
            p.damage(emptyDamageAmount);
        } finally {
            internalDamage = false;
        }
    }

    private void setSanity(Player p, State s, double value) {
        s.sanity = clamp(value, 0, sanityMax);
        s.dirty = true;
        syncLow(p, s);
    }

    private void syncLow(Player p, State s) {
        boolean low = s.sanity < sanityLowThreshold;
        if (low != s.low) {
            s.low = low;
            if (low) JiangHu.msg(p, "&f你觉得头晕目眩，得找张床睡一觉了");
        }
        if (low && activeMode(p) && !p.isDead()) applyLowEffects(p);
    }

    private void applyLowEffects(Player p) {
        applyEffect(p, PotionEffectType.NAUSEA, nauseaAmplifier);
        applyEffect(p, PotionEffectType.SLOWNESS, slownessAmplifier);
    }

    /** 只刷新我们自己挂的效果；玩家已有同级或更强的同名药水效果时不覆盖，也不手动删除 */
    private static void applyEffect(Player p, PotionEffectType type, int amplifier) {
        PotionEffect cur = p.getPotionEffect(type);
        if (cur != null && (cur.getAmplifier() > amplifier || (cur.getAmplifier() == amplifier && cur.getDuration() >= LOW_EFFECT_TICKS))) return;
        p.addPotionEffect(new PotionEffect(type, LOW_EFFECT_TICKS, amplifier, true, false, true));
    }

    // =====================================================================
    // 事件：进出、睡觉、死亡/重生
    // =====================================================================
    @EventHandler
    public void onJoin(PlayerJoinEvent e) {
        if (!enabled) return;
        State s = state(e.getPlayer());
        s.lastUpdateMs = System.currentTimeMillis();
    }

    @EventHandler
    public void onQuit(PlayerQuitEvent e) {
        if (!enabled) return;
        State s = states.remove(e.getPlayer().getUniqueId());
        if (s != null) save(e.getPlayer(), s);
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void onDeath(PlayerDeathEvent e) {
        Player p = e.getEntity();
        if (!activeMode(p)) return;
        long now = System.currentTimeMillis();
        // 即使 vitals.enabled=false（定时保存任务不跑）也要在死亡时清掉过期快照，避免 Map 越积越多
        hungerOnDeath.entrySet().removeIf(en -> now - en.getValue().at() > HUNGER_SNAPSHOT_TTL_MS);
        hungerOnDeath.put(p.getUniqueId(), new HungerSnapshot(p.getFoodLevel(), p.getSaturation(), p.getExhaustion(), now));
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void onRespawn(PlayerRespawnEvent e) {
        if (e.getRespawnReason() != PlayerRespawnEvent.RespawnReason.DEATH) return;
        Player p = e.getPlayer();
        if (enabled) {
            State s = state(p);
            s.thirst = thirstMax;
            s.sanity = sanityMax;
            s.awakeSeconds = 0;
            s.thirstDecayAccum = 0;
            s.emptyDamageAccum = 0;
            s.awakeDecayAccum = 0;
            s.drinkReadyMs = 0;
            s.lastUpdateMs = System.currentTimeMillis();
            s.low = false;
            s.dirty = true;
            save(p, s);
        }
        HungerSnapshot snap = hungerOnDeath.remove(p.getUniqueId());
        if (snap != null) {
            Bukkit.getScheduler().runTaskLater(plugin, () -> {
                if (!p.isOnline()) {
                    hungerOnDeath.putIfAbsent(p.getUniqueId(), snap);
                    return;
                }
                if (!activeMode(p)) return;
                p.setFoodLevel(Math.max(0, Math.min(20, snap.food())));
                p.setSaturation(Math.max(0f, snap.saturation()));
                p.setExhaustion(Math.max(0f, snap.exhaustion()));
            }, 1L);
        }
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onTimeSkip(ClockTimeSkipEvent e) {
        if (!enabled || e.getSkipReason() != ClockTimeSkipEvent.SkipReason.NIGHT_SKIP) return;
        // Paper 26.3 时钟系统：默认发父类 ClockTimeSkipEvent（TimeSkipEvent 只是子类）；只重置正在睡觉的玩家
        for (Player p : Bukkit.getOnlinePlayers()) {
            if (!p.isSleeping() || p.isDead()) continue;
            State s = state(p);
            s.sanity = clamp(s.sanity + sanityRestoreOnSleep, 0, sanityMax);
            s.thirst = clamp(s.thirst + thirstRestoreOnSleep, 0, thirstMax);
            s.awakeSeconds = 0;
            s.thirstDecayAccum = 0;
            s.emptyDamageAccum = 0;
            s.awakeDecayAccum = 0;
            s.low = false;
            s.dirty = true;
            save(p, s);
        }
    }

    // =====================================================================
    // 事件：理智（受伤、自然回血）
    // =====================================================================
    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onDamage(EntityDamageEvent e) {
        if (!enabled || internalDamage || MoonItems.checking) return;
        if (!(e.getEntity() instanceof Player p)) return;
        if (!activeMode(p) || e.getFinalDamage() <= 0) return;
        State s = state(p);
        long now = System.currentTimeMillis();
        if (now - s.lastDamageDeductMs < (long) (sanityDamageCooldown * 1000)) return;
        s.lastDamageDeductMs = now;
        setSanity(p, s, s.sanity - sanityDamageLoss);
    }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onRegain(EntityRegainHealthEvent e) {
        if (!enabled || MoonItems.checking) return;
        if (!(e.getEntity() instanceof Player p)) return;
        if (!activeMode(p)) return;
        EntityRegainHealthEvent.RegainReason reason = e.getRegainReason();
        if (reason != EntityRegainHealthEvent.RegainReason.REGEN && reason != EntityRegainHealthEvent.RegainReason.SATIATED) return;
        State s = state(p);
        if (s.sanity >= sanityLowThreshold) return;
        e.setAmount(e.getAmount() * regenMultiplier);
    }

    // =====================================================================
    // 喝水
    // =====================================================================
    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onConsume(PlayerItemConsumeEvent e) {
        if (!enabled) return;
        Player p = e.getPlayer();
        if (!activeMode(p) || !isWaterBottle(e.getItem())) return;
        State s = state(p);
        if (s.thirst >= thirstMax - 0.001) {
            e.setCancelled(true);
            JiangHu.msg(p, "&7你现在不渴，不用喝水");
            return;
        }
        long now = System.currentTimeMillis();
        if (now < s.drinkReadyMs) {
            e.setCancelled(true);
            JiangHu.msg(p, "&7刚喝过水，稍等一下再喝");
            return;
        }
        drink(p, s, waterBottleRestore, "水瓶");
    }

    private static boolean isWaterBottle(ItemStack it) {
        if (it == null || it.getType() != Material.POTION) return false;
        return it.getItemMeta() instanceof PotionMeta pm && pm.getBasePotionType() == PotionType.WATER;
    }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onInteract(PlayerInteractEvent e) {
        if (!enabled) return;
        Player p = e.getPlayer();
        if (!activeMode(p)) return;
        EquipmentSlot hand = e.getHand();
        if (hand != EquipmentSlot.HAND && hand != EquipmentSlot.OFF_HAND) return;
        ItemStack held = hand == EquipmentSlot.OFF_HAND ? p.getInventory().getItemInOffHand() : p.getInventory().getItemInMainHand();
        Block block = e.getClickedBlock();
        boolean waterBlock = e.getAction() == Action.RIGHT_CLICK_BLOCK && isWaterSource(block);
        if (held != null && held.getType() == Material.WATER_BUCKET) {
            boolean rightClickAir = e.getAction() == Action.RIGHT_CLICK_AIR;
            if (!rightClickAir && !waterBlock) return; // 点固体方块照常放水（暮色门等玩法不受影响）
            e.setCancelled(true);
            State s = state(p);
            if (s.thirst >= thirstMax - 0.001) {
                JiangHu.msg(p, "&7你现在不渴，不用喝水");
                return;
            }
            if (System.currentTimeMillis() < s.drinkReadyMs) {
                JiangHu.msg(p, "&7刚喝过水，稍等一下再喝");
                return;
            }
            if (restoreThirst(p, s, waterBucketRestore)) {
                ItemStack bucket = new ItemStack(Material.BUCKET);
                if (hand == EquipmentSlot.OFF_HAND) p.getInventory().setItemInOffHand(bucket);
                else p.getInventory().setItemInMainHand(bucket);
                drinkFeedback(p, s, waterBucketRestore, "水桶");
            }
            return;
        }
        if (waterBlock && hand == EquipmentSlot.HAND && (held == null || held.getType().isAir())) {
            double dx = p.getLocation().getX() - (block.getX() + 0.5);
            double dy = p.getLocation().getY() - (block.getY() + 0.5);
            double dz = p.getLocation().getZ() - (block.getZ() + 0.5);
            if (dx * dx + dy * dy + dz * dz > 25.0) return;
            e.setCancelled(true);
            State s = state(p);
            if (s.thirst >= thirstMax - 0.001) {
                JiangHu.msg(p, "&7你现在不渴，不用喝水");
                return;
            }
            if (System.currentTimeMillis() < s.drinkReadyMs) {
                JiangHu.msg(p, "&7刚喝过水，稍等一下再喝");
                return;
            }
            if (restoreThirst(p, s, waterEdgeRestore)) drinkFeedback(p, s, waterEdgeRestore, "水边");
        }
    }

    private static boolean isWaterSource(Block b) {
        if (b == null || b.getType() != Material.WATER) return false;
        return !(b.getBlockData() instanceof Levelled l) || l.getLevel() == 0;
    }

    private boolean drink(Player p, State s, double amount, String what) {
        if (!restoreThirst(p, s, amount)) return false;
        drinkFeedback(p, s, amount, what);
        return true;
    }

    private boolean restoreThirst(Player p, State s, double amount) {
        s.thirst = clamp(s.thirst + amount, 0, thirstMax);
        s.dirty = true;
        s.drinkReadyMs = System.currentTimeMillis() + (long) (drinkCooldownSeconds * 1000);
        p.playSound(p.getLocation(), org.bukkit.Sound.ENTITY_GENERIC_DRINK, 1f, 1f);
        return true;
    }

    private void drinkFeedback(Player p, State s, double amount, String what) {
        JiangHu.msg(p, String.format(Locale.ROOT, "&a喝了点水（%s），口渴 +%d，现在 %d/%d", what, (int) Math.round(amount),
                (int) Math.round(s.thirst), (int) Math.round(thirstMax)));
    }

    // =====================================================================
    // HUD / 命令 / 测试辅助
    // =====================================================================
    List<Component> hudLines(Player p) {
        if (!enabled) return List.of();
        State s = state(p);
        List<Component> out = new ArrayList<>(2);
        out.add(hudLine(p, "口渴 ", s.thirst, thirstMax, ICON_THIRST_FULL, ICON_THIRST_EMPTY));
        out.add(hudLine(p, "理智 ", s.sanity, sanityMax, ICON_SANITY_FULL, ICON_SANITY_EMPTY));
        return out;
    }

    private Component hudLine(Player p, String label, double value, double max, char fullChar, char emptyChar) {
        double v = clamp(value, 0, max);
        int cur = (int) Math.round(v);
        int mx = Math.max(1, (int) Math.round(max));
        if (plugin.lookPack == null || !plugin.lookPack.has(p)) {
            return Component.text(label + cur + "/" + mx, NamedTextColor.WHITE);
        }
        int full = Math.max(0, Math.min(10, (int) Math.floor(v / max * 10)));
        String glyphs = String.valueOf(fullChar).repeat(full) + String.valueOf(emptyChar).repeat(10 - full);
        return Component.text(label, NamedTextColor.WHITE)
                .append(Component.text(glyphs, NamedTextColor.WHITE).font(HUD_FONT))
                .append(Component.text(" " + cur + "/" + mx, NamedTextColor.WHITE));
    }

    void command(Player p, String[] args) {
        if (!enabled) {
            JiangHu.msg(p, "&7口渴与理智系统已关闭");
            return;
        }
        State s = state(p);
        JiangHu.msg(p, String.format(Locale.ROOT, "&f口渴 &e%d/%d &f· 理智 &e%d/%d", (int) Math.round(s.thirst), (int) Math.round(thirstMax),
                (int) Math.round(s.sanity), (int) Math.round(sanityMax)));
        JiangHu.msg(p, String.format(Locale.ROOT, "&7已连续清醒 %.1f 小时（超过 %.1f 小时后理智开始下降）", s.awakeSeconds / 3600.0, awakeHoursThreshold));
        JiangHu.msg(p, "&7喝水：喝水瓶、水桶右键、或空手右键水源方块（站在水边）");
    }

    String debugStatus(Player p) {
        State s = state(p);
        return String.format(Locale.ROOT, "uitest vitals player=%s thirst=%.3f sanity=%.3f awake=%.1f drinkReady=%d",
                p.getName(), s.thirst, s.sanity, s.awakeSeconds, Math.max(0, s.drinkReadyMs - System.currentTimeMillis()));
    }

    void debugSet(Player p, String field, double value) {
        State s = state(p);
        switch (field.toLowerCase(Locale.ROOT)) {
            case "thirst" -> s.thirst = clamp(value, 0, thirstMax);
            case "sanity" -> setSanity(p, s, value);
            case "awake" -> s.awakeSeconds = Math.max(0, value);
            default -> throw new IllegalArgumentException("未知字段：" + field);
        }
        s.lastUpdateMs = System.currentTimeMillis();
        s.dirty = true;
        save(p, s);
    }

    void debugReset(Player p) {
        State s = state(p);
        s.thirst = thirstMax;
        s.sanity = sanityMax;
        s.awakeSeconds = 0;
        s.thirstDecayAccum = 0;
        s.emptyDamageAccum = 0;
        s.awakeDecayAccum = 0;
        s.lastDamageDeductMs = 0;
        s.drinkReadyMs = 0;
        s.lastUpdateMs = System.currentTimeMillis();
        s.low = false;
        s.dirty = true;
        save(p, s);
    }

    // 测试辅助：临时把 MoonItems.checking 置位 / 清除（真实模拟月相道具内部检查期）
    void debugSetChecking(boolean on) {
        MoonItems.checking = on;
    }

    void debugSetInternalDamage(boolean on) {
        internalDamage = on;
    }
}
