package site.zefx.jianghu;

import com.google.gson.JsonObject;
import net.kyori.adventure.bossbar.BossBar;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import net.kyori.adventure.title.Title;
import org.bukkit.Bukkit;
import org.bukkit.GameRule;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.Particle;
import org.bukkit.Sound;
import org.bukkit.World;
import org.bukkit.attribute.Attribute;
import org.bukkit.attribute.AttributeInstance;
import org.bukkit.block.Block;
import org.bukkit.block.data.Ageable;
import org.bukkit.entity.Enemy;
import org.bukkit.entity.EntityType;
import org.bukkit.entity.LivingEntity;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.block.Action;
import org.bukkit.event.block.BlockBreakEvent;
import org.bukkit.event.entity.CreatureSpawnEvent;
import org.bukkit.event.entity.EntityDeathEvent;
import org.bukkit.event.player.PlayerBedEnterEvent;
import org.bukkit.event.player.PlayerInteractEvent;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.inventory.EquipmentSlot;
import org.bukkit.inventory.ItemStack;
import org.bukkit.persistence.PersistentDataType;

import java.time.Duration;
import java.util.Collection;
import java.util.HashMap;
import java.util.Map;
import java.util.Random;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/** 玩法：等级飞行速度、打怪掉金币、血月/黑月、右键收割 */
class Gameplay implements Listener {
    private static final int MAX_EARN_AMOUNT = 5000;
    private static final long RETRY_BASE_MS = 5000L, RETRY_MAX_MS = 60000L;
    private static final int MAX_UNCERTAIN_FAILURES = 20; // 结果不确定（超时/响应中断/非 JSON）时同一 rid 最多重试这么多次

    private record EarnKey(UUID player, String kind) {}

    /** 只在主线程（tick / runTask 回到主线程的回调）读写，不需要同步 */
    private static final class PendingCoins {
        int amount;
        boolean inFlight;
        int failures;
        int uncertain;
        long nextTryAt;
        String rid; // 一批金币从首次发送到拿到明确结果都用同一个 rid，重试金额也用 sent，网页按 rid 去重
        int sent;
    }

    private final JiangHu plugin;
    private final NamespacedKey speedKey, bloodKey;
    private final Map<EarnKey, PendingCoins> pendingCoins = new ConcurrentHashMap<>();
    private final Set<UUID> earningNow = ConcurrentHashMap.newKeySet(); // 同一玩家一次只发一笔，mob/boss 响应不会乱序覆盖金币缓存
    private final Map<UUID, Long> lastBar = new HashMap<>();
    private final Random rnd = new Random();
    /** 0 = 普通夜，1 = 血月，2 = 黑月，3 = 死月 */
    private int moon = 0;
    private boolean wasNight = false, lastWasSpecial = false;
    private final BossBar bloodBar = BossBar.bossBar(Component.text("血月之夜 · 怪物更强更多 · 打怪金币翻倍 · 无法睡觉", NamedTextColor.RED),
            1f, BossBar.Color.RED, BossBar.Overlay.PROGRESS);
    private final BossBar blackBar = BossBar.bossBar(Component.text("黑月之夜 · 怪物巨大且凶残 · 打怪金币 4 倍 · 无法睡觉", NamedTextColor.DARK_PURPLE),
            1f, BossBar.Color.PURPLE, BossBar.Overlay.NOTCHED_10);
    private final BossBar deathBar = BossBar.bossBar(Component.text("死月之夜 · 怪物几乎不死、会拆墙 · 快跑，撑到天亮", NamedTextColor.DARK_GRAY),
            1f, BossBar.Color.WHITE, BossBar.Overlay.NOTCHED_20);
    /** 死月里被怪拆掉的方块，天亮后复原 */
    private final Map<org.bukkit.Location, org.bukkit.block.data.BlockData> broken = new java.util.LinkedHashMap<>();
    private final Map<UUID, Long> lastBreak = new HashMap<>();
    private NamespacedKey hpKey;

    Gameplay(JiangHu plugin) {
        this.plugin = plugin;
        speedKey = JiangHu.key("fly_speed");
        bloodKey = JiangHu.key("blood");
        hpKey = JiangHu.key("hp_boost");
        Bukkit.getScheduler().runTaskTimer(plugin, this::deathTick, 60L, 10L);
        for (World w : Bukkit.getWorlds()) // 一个人睡觉就能跳过夜晚（朋友服不用等所有人）
            if (w.getEnvironment() == World.Environment.NORMAL) w.setGameRule(GameRule.PLAYERS_SLEEPING_PERCENTAGE, 1);
        Bukkit.getScheduler().runTaskTimer(plugin, this::tick, 40L, 40L);
        Bukkit.getScheduler().runTaskTimer(plugin, this::flushCoins, 100L, 100L);
    }

    // ---------- 飞行速度：Lv.0 1 倍，每 10 级 +0.5 倍，满级 3 倍 ----------
    double maxFlyMultiplier(Player p) {
        JsonObject c = plugin.cache.get(p.getUniqueId());
        int lv = c == null ? 0 : c.get("level").getAsInt();
        int max = Math.max(1, plugin.ranks.size() - 1);
        if (lv >= max) return 3.0;
        return 1.0 + Math.floor(lv / 10.0) * 0.5;
    }

    double chosenFly(Player p) {
        Double v = p.getPersistentDataContainer().get(speedKey, PersistentDataType.DOUBLE);
        double max = maxFlyMultiplier(p);
        return v == null ? max : Math.min(v, max);
    }

    /** 菜单按钮：在 1 倍到上限之间轮换 */
    void cycleFly(Player p) {
        double max = maxFlyMultiplier(p), cur = chosenFly(p);
        double next = cur + 0.5 > max + 1e-6 ? 1.0 : cur + 0.5;
        p.getPersistentDataContainer().set(speedKey, PersistentDataType.DOUBLE, next);
        applyFly(p);
        JiangHu.msg(p, "&7飞行速度：&f" + fmt(next) + " 倍 &7（你的上限 " + fmt(max) + " 倍，每 10 级 +0.5，满级 3 倍）");
    }

    static String fmt(double d) {
        return d == Math.floor(d) ? String.valueOf((int) d) : String.valueOf(d);
    }

    private void applyFly(Player p) {
        if (p.isOp()) return; // OP 自己用 /speed
        float want = (float) Math.min(1.0, 0.1 * chosenFly(p));
        if (Math.abs(p.getFlySpeed() - want) > 0.001f) p.setFlySpeed(want);
    }

    @EventHandler
    public void onJoin(PlayerJoinEvent e) {
        Bukkit.getScheduler().runTaskLater(plugin, () -> {
            applyFly(e.getPlayer());
            if (moon > 0 && e.getPlayer().getWorld().getEnvironment() == World.Environment.NORMAL) e.getPlayer().showBossBar(bar());
        }, 40L);
    }

    // ---------- 血月 / 黑月：入夜时随机触发，连着两晚不会都是 ----------
    // 平时：怪物攻击 +15%（服务器难度为困难）；血量统一由 config 的 mob-health-hostile 控制，默认 ×1.5
    // 血月（约 1/7）：血 ×2、攻击 ×1.5、速度 ×1.2，25% 成群
    // 黑月（约 1/25）：体型 ×1.5、血 ×3、攻击 ×2、速度 ×1.25、不怕击退，40% 成群
    private void tick() {
        for (Player p : Bukkit.getOnlinePlayers()) applyFly(p);
        World w = Bukkit.getWorlds().get(0);
        long t = w.getTime();
        boolean night = t >= 13000 && t < 23000;
        if (night && !wasNight) {
            double death = plugin.getConfig().getDouble("death-moon-chance", 0.015);
            double black = plugin.getConfig().getDouble("black-moon-chance", 0.04);
            double blood = plugin.getConfig().getDouble("blood-moon-chance", 0.14);
            double r = rnd.nextDouble();
            if (lastWasSpecial) lastWasSpecial = false;
            else if (r < death) startMoon(w, 3);
            else if (r < death + black) startMoon(w, 2);
            else if (r < death + black + blood) startMoon(w, 1);
        } else if (!night && wasNight && moon > 0) endMoon();
        wasNight = night;
        if (moon > 0) {
            BossBar bar = bar();
            bar.progress((float) Math.max(0, Math.min(1, (23000 - t) / 10000.0)));
            for (Player p : Bukkit.getOnlinePlayers()) {
                if (p.getWorld().equals(w)) p.showBossBar(bar);
                else p.hideBossBar(bar);
            }
        }
    }

    private BossBar bar() {
        return moon == 3 ? deathBar : moon == 2 ? blackBar : bloodBar;
    }

    void startBlood(World w) {
        startMoon(w, 1);
    }

    void startMoon(World w, int kind) {
        if (moon > 0) endMoonQuiet();
        moon = kind;
        lastWasSpecial = true;
        String[] title = switch (kind) {
            case 3 -> new String[]{"死月降临", "怪物几乎杀不死，还会拆墙。别打，跑！撑到天亮"};
            case 2 -> new String[]{"黑月降临", "怪物变得巨大凶残，打怪金币 4 倍，没法睡觉"};
            default -> new String[]{"血月升起", "今晚怪物更强更多，打怪金币翻倍，没法睡觉"};
        };
        NamedTextColor c1 = kind == 3 ? NamedTextColor.DARK_GRAY : kind == 2 ? NamedTextColor.DARK_PURPLE : NamedTextColor.DARK_RED;
        NamedTextColor c2 = kind == 3 ? NamedTextColor.GRAY : kind == 2 ? NamedTextColor.LIGHT_PURPLE : NamedTextColor.RED;
        for (Player p : Bukkit.getOnlinePlayers()) {
            p.showTitle(Title.title(Component.text(title[0], c1), Component.text(title[1], c2),
                    Title.Times.times(Duration.ofMillis(500), Duration.ofSeconds(5), Duration.ofSeconds(1))));
            p.playSound(p.getLocation(), kind >= 2 ? Sound.ENTITY_ENDER_DRAGON_GROWL : Sound.ENTITY_WITHER_SPAWN, 0.6f, kind == 3 ? 0.3f : kind == 2 ? 0.5f : 0.6f);
            if (kind == 3) p.playSound(p.getLocation(), Sound.ENTITY_WARDEN_EMERGE, 0.8f, 0.6f);
        }
        if (plugin.moonWither != null && w.getEnvironment() == World.Environment.NORMAL) plugin.moonWither.onMoonStart(kind);
        // 已经在外面的怪也一起变强
        for (LivingEntity m : w.getLivingEntities())
            if (m instanceof Enemy && !m.fromMobSpawner()) empower(m, kind);
    }

    private void endMoonQuiet() {
        if (moon == 3) cleanupDeath();
        moon = 0;
        for (Player p : Bukkit.getOnlinePlayers()) {
            p.hideBossBar(bloodBar);
            p.hideBossBar(blackBar);
            p.hideBossBar(deathBar);
        }
    }

    // ---------- 死月：怪拆墙；天亮时死月怪化成烟消失，拆掉的方块复原 ----------
    private static final java.util.Set<Material> NO_BREAK = java.util.EnumSet.of(Material.BEDROCK, Material.OBSIDIAN, Material.CRYING_OBSIDIAN,
            Material.REINFORCED_DEEPSLATE, Material.BARRIER, Material.END_PORTAL_FRAME, Material.NETHER_PORTAL, Material.END_PORTAL, Material.RESPAWN_ANCHOR);
    /** 按原条件预计算可拆的材质（非空气、固体或门/玻璃、硬度 0~50 且不在 NO_BREAK） */
    private static final java.util.Set<Material> BREAKABLE = java.util.EnumSet.noneOf(Material.class);

    static {
        for (Material m : Material.values()) {
            if (!m.isBlock()) continue; // 非方块材质不能出现在世界里，getHardness 也会抛异常
            if (m.isAir() || !m.isSolid() && !m.name().contains("DOOR") && !m.name().contains("GLASS")) continue;
            if (NO_BREAK.contains(m) || m.getHardness() < 0 || m.getHardness() >= 50) continue;
            BREAKABLE.add(m);
        }
    }

    private boolean breakable(Block b) {
        if (!BREAKABLE.contains(b.getType())) return false;
        // 只看类型不做快照；箱子、熔炉、告示牌这类带数据的方块不拆
        return !(b.getState(false) instanceof org.bukkit.block.TileState);
    }

    private void deathTick() {
        if (moon != 3) return;
        long now = System.currentTimeMillis();
        for (Player p : Bukkit.getOnlinePlayers()) {
            if (p.getWorld().getEnvironment() != World.Environment.NORMAL || p.getGameMode() == org.bukkit.GameMode.CREATIVE || p.getGameMode() == org.bukkit.GameMode.SPECTATOR) continue;
            for (org.bukkit.entity.Entity en : p.getNearbyEntities(20, 12, 20)) {
                if (!(en instanceof org.bukkit.entity.Mob m) || !(en instanceof Enemy)) continue;
                Byte tag = m.getPersistentDataContainer().get(bloodKey, PersistentDataType.BYTE);
                if (tag == null || tag != 3) continue;
                if (m.getTarget() == null) m.setTarget(p);
                if (now - lastBreak.getOrDefault(m.getUniqueId(), 0L) < 1500) continue;
                // 朝玩家方向，挡在身前的方块（按体型拆一整列）
                org.bukkit.util.Vector d = p.getLocation().toVector().subtract(m.getLocation().toVector()).setY(0);
                if (d.lengthSquared() < 0.01) continue;
                d.normalize();
                double reach = m.getWidth() / 2 + 0.7;
                org.bukkit.Location front = m.getLocation().add(d.multiply(reach));
                int h = (int) Math.ceil(m.getHeight());
                boolean any = false;
                for (int y = 0; y < h; y++) {
                    Block b = front.clone().add(0, y, 0).getBlock();
                    if (!breakable(b)) continue;
                    broken.putIfAbsent(b.getLocation(), b.getBlockData().clone());
                    b.getWorld().spawnParticle(Particle.BLOCK, b.getLocation().add(0.5, 0.5, 0.5), 20, 0.3, 0.3, 0.3, b.getBlockData());
                    b.setType(Material.AIR, false);
                    any = true;
                }
                if (any) {
                    lastBreak.put(m.getUniqueId(), now);
                    m.getWorld().playSound(front, Sound.ENTITY_ZOMBIE_BREAK_WOODEN_DOOR, 1f, 0.6f);
                }
            }
        }
    }

    private void cleanupDeath() {
        for (World w : Bukkit.getWorlds())
            for (LivingEntity m : w.getLivingEntities()) {
                Byte tag = m.getPersistentDataContainer().get(bloodKey, PersistentDataType.BYTE);
                if (tag != null && tag == 3) {
                    w.spawnParticle(Particle.LARGE_SMOKE, m.getLocation().add(0, 1, 0), 30, 0.5, 1, 0.5, 0.02);
                    m.remove();
                }
            }
        for (Map.Entry<org.bukkit.Location, org.bukkit.block.data.BlockData> e : broken.entrySet()) {
            Block b = e.getKey().getBlock();
            if (b.getType().isAir() || b.isLiquid()) b.setBlockData(e.getValue(), false);
        }
        int n = broken.size();
        broken.clear();
        lastBreak.clear();
        if (n > 0) Bukkit.broadcast(Component.text("[迷你世界] ", NamedTextColor.GRAY).append(Component.text("死月里被拆掉的 " + n + " 个方块已经复原。", NamedTextColor.GRAY)));
    }

    void endBlood() {
        endMoon();
    }

    void endMoon() {
        String name = moon == 3 ? "死月" : moon == 2 ? "黑月" : "血月";
        endMoonQuiet();
        Bukkit.broadcast(Component.text("[迷你世界] ", NamedTextColor.GRAY).append(Component.text(name + "退去，天亮了。", NamedTextColor.GOLD)));
    }

    boolean isBloodMoon() {
        return moon > 0;
    }

    int moon() {
        return moon;
    }

    @EventHandler(ignoreCancelled = true)
    public void onSpawn(CreatureSpawnEvent e) {
        LivingEntity m = e.getEntity();
        if (!(m instanceof Enemy)) return;
        CreatureSpawnEvent.SpawnReason why = e.getSpawnReason();
        if (why == CreatureSpawnEvent.SpawnReason.SPAWNER || why == CreatureSpawnEvent.SpawnReason.SPAWNER_EGG || why == CreatureSpawnEvent.SpawnReason.CUSTOM
                || why == CreatureSpawnEvent.SpawnReason.COMMAND || why == CreatureSpawnEvent.SpawnReason.TRIAL_SPAWNER) return;
        if (BOSSES.contains(m.getType())) return; // Boss 保持原样
        boost(m, Attribute.ATTACK_DAMAGE, 1.15); // 平时攻击也稍微痛一点（血量统一在 onAnySpawn 里加）
        if (moon == 0 || m.getWorld().getEnvironment() != World.Environment.NORMAL) return;
        if (plugin.twilight != null && plugin.twilight.is(m.getWorld())) return; // 月相只在主世界
        if (why != CreatureSpawnEvent.SpawnReason.NATURAL && why != CreatureSpawnEvent.SpawnReason.REINFORCEMENTS) return;
        empower(m, moon);
        double pack = moon == 3 ? 0.3 : moon == 2 ? 0.4 : 0.25;
        if (why == CreatureSpawnEvent.SpawnReason.NATURAL && rnd.nextDouble() < pack && m.getType() != EntityType.CREEPER)
            Bukkit.getScheduler().runTask(plugin, () -> {
                if (m.isValid()) m.getWorld().spawnEntity(m.getLocation(), m.getType(), CreatureSpawnEvent.SpawnReason.REINFORCEMENTS);
            });
    }

    /** 血月 / 黑月加成（每只怪只加一次） */
    private void empower(LivingEntity m, int kind) {
        if (m.getPersistentDataContainer().has(bloodKey) || BOSSES.contains(m.getType())) return;
        m.getPersistentDataContainer().set(bloodKey, PersistentDataType.BYTE, (byte) kind);
        if (kind == 3) { // 死月：打不动，只能跑
            boost(m, Attribute.SCALE, 2.0);
            boost(m, Attribute.MAX_HEALTH, 10.0);
            boost(m, Attribute.ATTACK_DAMAGE, 3.0);
            boost(m, Attribute.MOVEMENT_SPEED, 1.3);
            boost(m, Attribute.FOLLOW_RANGE, 2.0);
            AttributeInstance kb = m.getAttribute(Attribute.KNOCKBACK_RESISTANCE);
            if (kb != null) kb.setBaseValue(1.0);
            m.addPotionEffect(new org.bukkit.potion.PotionEffect(org.bukkit.potion.PotionEffectType.RESISTANCE, org.bukkit.potion.PotionEffect.INFINITE_DURATION, 2, false, false));
            m.addPotionEffect(new org.bukkit.potion.PotionEffect(org.bukkit.potion.PotionEffectType.FIRE_RESISTANCE, org.bukkit.potion.PotionEffect.INFINITE_DURATION, 0, false, false));
            m.setRemoveWhenFarAway(true);
        } else if (kind == 2) {
            boost(m, Attribute.SCALE, 1.5);
            boost(m, Attribute.MAX_HEALTH, 3.0);
            boost(m, Attribute.ATTACK_DAMAGE, 2.0);
            boost(m, Attribute.MOVEMENT_SPEED, 1.25);
            AttributeInstance kb = m.getAttribute(Attribute.KNOCKBACK_RESISTANCE);
            if (kb != null) kb.setBaseValue(Math.max(kb.getBaseValue(), 0.6));
        } else {
            boost(m, Attribute.MAX_HEALTH, 2.0);
            boost(m, Attribute.ATTACK_DAMAGE, 1.5);
            boost(m, Attribute.MOVEMENT_SPEED, 1.2);
        }
        heal(m);
    }

    // ---------- 重生：有床/重生锚就回那里（EssentialsSpawn 默认会把所有人改到世界出生点） ----------
    private final Map<UUID, org.bukkit.Location> bedSpawn = new HashMap<>();

    @EventHandler(priority = EventPriority.LOWEST)
    public void onRespawnEarly(org.bukkit.event.player.PlayerRespawnEvent e) {
        if (e.isBedSpawn() || e.isAnchorSpawn()) bedSpawn.put(e.getPlayer().getUniqueId(), e.getRespawnLocation().clone());
        else bedSpawn.remove(e.getPlayer().getUniqueId());
    }

    @EventHandler(priority = EventPriority.HIGHEST)
    public void onRespawnLate(org.bukkit.event.player.PlayerRespawnEvent e) {
        org.bukkit.Location bed = bedSpawn.remove(e.getPlayer().getUniqueId());
        if (bed != null) e.setRespawnLocation(bed);
    }

    // ---------- 所有生物（敌对和友好）血量都提高，玩家、盔甲架、Boss 除外 ----------
    @EventHandler(priority = EventPriority.LOW, ignoreCancelled = true)
    public void onAnySpawn(org.bukkit.event.entity.CreatureSpawnEvent e) {
        hpBoost(e.getEntity());
    }

    @EventHandler
    public void onLoad(org.bukkit.event.world.EntitiesLoadEvent e) {
        for (org.bukkit.entity.Entity en : e.getEntities()) if (en instanceof LivingEntity l) hpBoost(l);
    }

    private void hpBoost(LivingEntity m) {
        if (m instanceof Player || m instanceof org.bukkit.entity.ArmorStand || BOSSES.contains(m.getType())) return;
        if (m.getPersistentDataContainer().has(hpKey)) return;
        double mult = plugin.getConfig().getDouble(m instanceof Enemy ? "mob-health-hostile" : "mob-health-friendly", 1.5);
        m.getPersistentDataContainer().set(hpKey, PersistentDataType.DOUBLE, mult);
        AttributeInstance hp = m.getAttribute(Attribute.MAX_HEALTH);
        if (hp == null) return;
        double ratio = m.getHealth() / hp.getValue();
        hp.setBaseValue(hp.getBaseValue() * mult);
        m.setHealth(Math.max(0.5, Math.min(hp.getValue(), hp.getValue() * ratio)));
    }

    private static void heal(LivingEntity m) {
        AttributeInstance hp = m.getAttribute(Attribute.MAX_HEALTH);
        if (hp != null) m.setHealth(hp.getValue());
    }

    private static void boost(LivingEntity m, Attribute a, double mult) {
        AttributeInstance i = m.getAttribute(a);
        if (i != null) i.setBaseValue(i.getBaseValue() * mult);
    }

    @EventHandler(ignoreCancelled = true)
    public void onBed(PlayerBedEnterEvent e) {
        if (moon > 0 && e.getPlayer().getWorld().getEnvironment() == World.Environment.NORMAL) {
            e.setCancelled(true);
            JiangHu.msg(e.getPlayer(), moon == 3 ? "&8死月之夜，睡下去就醒不来了……快跑" : moon == 2 ? "&5黑月之夜，睡不着……撑到天亮吧" : "&c血月之夜，睡不着……撑到天亮吧");
        }
    }

    // ---------- 打怪掉金币（刷怪笼的怪不给，每天有上限，网页那边记账） ----------
    // 每只怪「平均」给多少金币（小数按概率）。参考：专注 1 小时 = 24 金币，打怪只是零花
    private static final Map<EntityType, Double> MOB_COINS = new HashMap<>();
    private static final java.util.Set<EntityType> BOSSES = java.util.Set.of(EntityType.ELDER_GUARDIAN, EntityType.WARDEN, EntityType.WITHER, EntityType.ENDER_DRAGON);

    static {
        for (EntityType t : new EntityType[]{EntityType.ZOMBIE, EntityType.SKELETON, EntityType.SPIDER, EntityType.CREEPER, EntityType.DROWNED,
                EntityType.HUSK, EntityType.STRAY, EntityType.ZOMBIE_VILLAGER, EntityType.CAVE_SPIDER, EntityType.PHANTOM, EntityType.SLIME,
                EntityType.MAGMA_CUBE, EntityType.ZOMBIFIED_PIGLIN, EntityType.PIGLIN, EntityType.BOGGED})
            MOB_COINS.put(t, 0.2);
        for (EntityType t : new EntityType[]{EntityType.ENDERMAN, EntityType.WITCH, EntityType.BLAZE, EntityType.GHAST, EntityType.PILLAGER,
                EntityType.VINDICATOR, EntityType.GUARDIAN, EntityType.HOGLIN, EntityType.PIGLIN_BRUTE, EntityType.SHULKER, EntityType.BREEZE})
            MOB_COINS.put(t, 0.5);
        MOB_COINS.put(EntityType.WITHER_SKELETON, 1.0);
        MOB_COINS.put(EntityType.EVOKER, 2.0);
        MOB_COINS.put(EntityType.RAVAGER, 2.0);
        MOB_COINS.put(EntityType.ELDER_GUARDIAN, 10.0);
        MOB_COINS.put(EntityType.WARDEN, 20.0);
        MOB_COINS.put(EntityType.WITHER, 30.0);
        MOB_COINS.put(EntityType.ENDER_DRAGON, 50.0);
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void onDeath(EntityDeathEvent e) {
        LivingEntity m = e.getEntity();
        Player k = m.getKiller();
        if (k == null || !(m instanceof Enemy) || m.fromMobSpawner()) return;
        double avg = MOB_COINS.getOrDefault(m.getType(), 0.1);
        if (m instanceof org.bukkit.entity.Slime s && s.getSize() <= 1) avg = 0.05;
        Byte tag = m.getPersistentDataContainer().get(bloodKey, PersistentDataType.BYTE);
        // 月相倍率只在主世界生效（下界、末地、暮色世界不吃）；被月相加强过、带标记的怪仍按标记算
        boolean mainWorld = m.getWorld().getEnvironment() == World.Environment.NORMAL
                && (plugin.twilight == null || !plugin.twilight.is(m.getWorld()));
        int kind = Math.max(tag == null ? 0 : tag, mainWorld ? moon : 0);
        boolean blood = kind > 0;
        if (kind == 3) avg *= 10;
        else if (kind == 2) avg *= 4;
        else if (blood) avg *= 2;
        int coins = (int) Math.floor(avg) + (rnd.nextDouble() < avg - Math.floor(avg) ? 1 : 0);
        if (coins <= 0) return;
        if (BOSSES.contains(m.getType())) { // Boss 不占打怪上限，单独按 boss 记账（每天 100）
            Bukkit.broadcast(Component.text("[迷你世界] ", NamedTextColor.GRAY).append(Component.text(k.getName() + " 击败了 " + m.getName() + "！", NamedTextColor.GOLD)));
            queueCoins(k.getUniqueId(), "boss", coins);
        } else queueCoins(k.getUniqueId(), "mob", coins);
        k.sendActionBar(Component.text("+" + coins + " 金币" + (kind == 3 ? "（死月 10 倍！）" : kind == 2 ? "（黑月 4 倍）" : blood ? "（血月翻倍）" : ""), NamedTextColor.GOLD));
        k.playSound(k.getLocation(), Sound.ENTITY_EXPERIENCE_ORB_PICKUP, 0.3f, 1.6f);
    }

    private void queueCoins(UUID u, String kind, int coins) {
        if (coins <= 0) return;
        pendingCoins.compute(new EarnKey(u, kind), (key, q) -> {
            if (q == null) q = new PendingCoins();
            q.amount += coins;
            return q;
        });
    }

    private void flushCoins() {
        long now = System.currentTimeMillis();
        // lastBar 只做 60 秒提示限频：顺手清掉过期时间戳，避免玩过的玩家永远留一条
        if (!lastBar.isEmpty()) lastBar.values().removeIf(t -> now - t > 60000L);
        for (Map.Entry<EarnKey, PendingCoins> e : pendingCoins.entrySet()) {
            EarnKey key = e.getKey();
            PendingCoins q = e.getValue();
            if (q.inFlight || q.amount <= 0 || now < q.nextTryAt) continue;
            if (!earningNow.add(key.player())) continue;
            if (q.rid == null) { // 新一批：生成 rid；在途期间新击杀继续累加 amount，等这批成功后再换新 rid
                q.rid = UUID.randomUUID().toString();
                q.sent = Math.min(q.amount, MAX_EARN_AMOUNT); // 网页单次上限 5000，多了下一轮再发
            }
            int n = q.sent;
            q.inFlight = true;
            try {
                plugin.api.post("/api/server/earn", Map.of("uuid", key.player().toString(), "amount", n, "kind", key.kind(), "rid", q.rid))
                        .whenComplete((r, err) -> {
                            // 插件正在停用时 runMain 返回 false：回调不会跑，直接在 HTTP 线程清理在途标记，重启后继续重试
                            if (!plugin.runMain(() -> coinResult(key, r, err))) {
                                q.inFlight = false;
                                earningNow.remove(key.player());
                            }
                        });
            } catch (RuntimeException ex) { // 请求还没发出去，肯定没入账
                q.inFlight = false;
                earningNow.remove(key.player());
                retryLater(key, q, "请求未发出");
            }
        }
    }

    private void coinResult(EarnKey key, JsonObject r, Throwable err) {
        earningNow.remove(key.player());
        PendingCoins q = pendingCoins.get(key);
        if (q == null || q.rid == null) return;
        q.inFlight = false;
        int n = q.sent;
        if (err != null) {
            String why = Api.failureReason(err);
            if (Api.notSent(err)) retryLater(key, q, why);
            else retryUncertain(key, q, why);
            return;
        }
        // Api.post 把传输异常转成了 {error,_status:0,_not_sent,_why}，这里按同一套语义处理
        if (r != null && r.has("_not_sent")) {
            String why = r.has("_why") ? r.get("_why").getAsString() : "网络中断";
            if (r.get("_not_sent").getAsBoolean()) retryLater(key, q, why);
            else retryUncertain(key, q, why);
            return;
        }
        int status = r != null && r.has("_status") && r.get("_status").isJsonPrimitive() ? r.get("_status").getAsInt() : 0;
        if (r != null && !r.has("error")) {
            earned(key, q, n, r);
            return;
        }
        boolean notJson = r != null && r.has("_not_json");
        // 2xx 非 JSON、5xx 或异常响应：网页可能已经加过币，用同一 rid 重试（网页去重）；4xx/业务错误是明确没加
        if (status >= 400 && status < 500 && !notJson) retryLater(key, q, "网页返回 " + status);
        else retryUncertain(key, q, status > 0 ? "网页返回 " + status + (notJson ? " 但内容无法解析" : "") : "网页响应异常");
    }

    private void earned(EarnKey key, PendingCoins q, int n, JsonObject r) {
        q.amount = Math.max(0, q.amount - n);
        q.failures = 0;
        q.uncertain = 0;
        q.nextTryAt = 0;
        q.rid = null;
        q.sent = 0;
        if (q.amount <= 0) pendingCoins.remove(key);
        JsonObject c = plugin.cache.get(key.player());
        if (c != null && r.has("coins")) c.addProperty("coins", r.get("coins").getAsInt());
        if (key.kind().equals("mob") && r.has("granted") && r.get("granted").getAsInt() < n) {
            Player p = Bukkit.getPlayer(key.player());
            if (p == null) return;
            long now = System.currentTimeMillis();
            if (now - lastBar.getOrDefault(key.player(), 0L) > 60000) {
                lastBar.put(key.player(), now);
                JiangHu.msg(p, "&7今天打怪的金币已经拿满 " + r.get("cap").getAsInt() + " 了，明天再来（专注不受影响）");
            }
        }
    }

    private void retryLater(EarnKey key, PendingCoins q, String why) {
        q.failures++;
        long delay = Math.min(RETRY_MAX_MS, RETRY_BASE_MS << Math.min(q.failures - 1, 4));
        q.nextTryAt = System.currentTimeMillis() + delay;
        if (q.failures == 1 || q.failures % 20 == 0)
            plugin.getLogger().warning("击杀金币提交失败，稍后重试（第 " + q.failures + " 次，待入账 " + q.amount + " 金币）：" + key.player() + "（" + why + "）");
    }

    // 结果不确定（可能已到网页）：保持同一 rid、同一金额退避重试；网页按 rid 去重，不会重复加币；重试过多才放弃
    private void retryUncertain(EarnKey key, PendingCoins q, String why) {
        q.uncertain++;
        if (q.uncertain > MAX_UNCERTAIN_FAILURES) {
            giveUp(key, q, why + "，重试 " + MAX_UNCERTAIN_FAILURES + " 次仍无结果");
            return;
        }
        retryLater(key, q, why);
    }

    private void giveUp(EarnKey key, PendingCoins q, String why) {
        int n = q.sent;
        q.amount = Math.max(0, q.amount - n);
        q.failures = 0;
        q.uncertain = 0;
        q.nextTryAt = 0;
        q.rid = null;
        q.sent = 0;
        if (q.amount <= 0) pendingCoins.remove(key);
        plugin.getLogger().warning("金币可能未入账（已用同一请求编号重试仍无结果）：" + key.player() + " " + n + " 金币（" + key.kind() + "，" + why + "）");
    }

    // ---------- 右键成熟作物：收割并自动补种 ----------
    private static final Map<Material, Material> SEEDS = Map.of(
            Material.WHEAT, Material.WHEAT_SEEDS, Material.CARROTS, Material.CARROT, Material.POTATOES, Material.POTATO,
            Material.BEETROOTS, Material.BEETROOT_SEEDS, Material.NETHER_WART, Material.NETHER_WART);

    @EventHandler(ignoreCancelled = true)
    public void onHarvest(PlayerInteractEvent e) {
        if (e.getAction() != Action.RIGHT_CLICK_BLOCK || e.getHand() != EquipmentSlot.HAND || e.getPlayer().isSneaking()) return;
        Block b = e.getClickedBlock();
        if (b == null || !SEEDS.containsKey(b.getType()) || !(b.getBlockData() instanceof Ageable a) || a.getAge() < a.getMaximumAge()) return;
        Player p = e.getPlayer();
        if (p.getInventory().getItemInMainHand().getType() == Material.BONE_MEAL) return;
        BlockBreakEvent check = new BlockBreakEvent(b, p); // 让领地插件判断能不能动
        // 这是模拟事件，不当成玩家真的破坏方块（否则会触发自定义道具/月相效果）；领地保护照常检查
        boolean prevChecking = MoonItems.checking;
        MoonItems.checking = true;
        try {
            Bukkit.getPluginManager().callEvent(check);
        } finally {
            MoonItems.checking = prevChecking;
        }
        if (check.isCancelled()) return;
        e.setCancelled(true);
        Collection<ItemStack> drops = b.getDrops(p.getInventory().getItemInMainHand(), p);
        Material seed = SEEDS.get(b.getType());
        boolean took = false;
        for (ItemStack d : drops) {
            if (!took && d.getType() == seed) {
                d.setAmount(d.getAmount() - 1);
                took = true;
            }
            if (d.getAmount() > 0) b.getWorld().dropItemNaturally(b.getLocation().add(0.5, 0.3, 0.5), d);
        }
        a.setAge(0);
        b.setBlockData(a);
        b.getWorld().spawnParticle(Particle.HAPPY_VILLAGER, b.getLocation().add(0.5, 0.5, 0.5), 6, 0.3, 0.2, 0.3);
        p.playSound(b.getLocation(), Sound.BLOCK_CROP_BREAK, 0.8f, 1f);
        p.swingMainHand();
    }
}
