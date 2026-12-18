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
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/** 玩法：等级飞行速度、打怪掉金币、血月/黑月、右键收割 */
class Gameplay implements Listener {
    private final JiangHu plugin;
    private final NamespacedKey speedKey, bloodKey;
    private final Map<UUID, Integer> pendingCoins = new ConcurrentHashMap<>();
    private final Map<UUID, Long> lastBar = new HashMap<>();
    private final Random rnd = new Random();
    /** 0 = 普通夜，1 = 血月，2 = 黑月 */
    private int moon = 0;
    private boolean wasNight = false, lastWasSpecial = false;
    private final BossBar bloodBar = BossBar.bossBar(Component.text("血月之夜 · 怪物更强更多 · 打怪金币翻倍 · 无法睡觉", NamedTextColor.RED),
            1f, BossBar.Color.RED, BossBar.Overlay.PROGRESS);
    private final BossBar blackBar = BossBar.bossBar(Component.text("黑月之夜 · 怪物巨大且凶残 · 打怪金币 4 倍 · 无法睡觉", NamedTextColor.DARK_PURPLE),
            1f, BossBar.Color.PURPLE, BossBar.Overlay.NOTCHED_10);

    Gameplay(JiangHu plugin) {
        this.plugin = plugin;
        speedKey = new NamespacedKey(plugin, "fly_speed");
        bloodKey = new NamespacedKey(plugin, "blood");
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
            if (moon > 0 && e.getPlayer().getWorld().getEnvironment() == World.Environment.NORMAL) e.getPlayer().showBossBar(moon == 2 ? blackBar : bloodBar);
        }, 40L);
    }

    // ---------- 血月 / 黑月：入夜时随机触发，连着两晚不会都是 ----------
    // 平时：怪物血 +20%、攻击 +15%（服务器难度为困难）
    // 血月（约 1/7）：血 ×2、攻击 ×1.5、速度 ×1.2，25% 成群
    // 黑月（约 1/25）：体型 ×1.5、血 ×3、攻击 ×2、速度 ×1.25、不怕击退，40% 成群
    private void tick() {
        for (Player p : Bukkit.getOnlinePlayers()) applyFly(p);
        World w = Bukkit.getWorlds().get(0);
        long t = w.getTime();
        boolean night = t >= 13000 && t < 23000;
        if (night && !wasNight) {
            double black = plugin.getConfig().getDouble("black-moon-chance", 0.04);
            double blood = plugin.getConfig().getDouble("blood-moon-chance", 0.14);
            double r = rnd.nextDouble();
            if (lastWasSpecial) lastWasSpecial = false;
            else if (r < black) startMoon(w, 2);
            else if (r < black + blood) startMoon(w, 1);
        } else if (!night && wasNight && moon > 0) endMoon();
        wasNight = night;
        if (moon > 0) {
            BossBar bar = moon == 2 ? blackBar : bloodBar;
            bar.progress((float) Math.max(0, Math.min(1, (23000 - t) / 10000.0)));
            for (Player p : Bukkit.getOnlinePlayers()) {
                if (p.getWorld().equals(w)) p.showBossBar(bar);
                else p.hideBossBar(bar);
            }
        }
    }

    void startBlood(World w) {
        startMoon(w, 1);
    }

    void startMoon(World w, int kind) {
        if (moon > 0) endMoonQuiet();
        moon = kind;
        lastWasSpecial = true;
        boolean black = kind == 2;
        for (Player p : Bukkit.getOnlinePlayers()) {
            p.showTitle(Title.title(Component.text(black ? "黑月降临" : "血月升起", black ? NamedTextColor.DARK_PURPLE : NamedTextColor.DARK_RED),
                    Component.text(black ? "怪物变得巨大凶残，打怪金币 4 倍，没法睡觉" : "今晚怪物更强更多，打怪金币翻倍，没法睡觉", black ? NamedTextColor.LIGHT_PURPLE : NamedTextColor.RED),
                    Title.Times.times(Duration.ofMillis(500), Duration.ofSeconds(4), Duration.ofSeconds(1))));
            p.playSound(p.getLocation(), black ? Sound.ENTITY_ENDER_DRAGON_GROWL : Sound.ENTITY_WITHER_SPAWN, 0.5f, black ? 0.5f : 0.6f);
        }
        // 已经在外面的怪也一起变强
        for (LivingEntity m : w.getLivingEntities())
            if (m instanceof Enemy && !m.fromMobSpawner()) empower(m, kind);
    }

    private void endMoonQuiet() {
        moon = 0;
        for (Player p : Bukkit.getOnlinePlayers()) {
            p.hideBossBar(bloodBar);
            p.hideBossBar(blackBar);
        }
    }

    void endBlood() {
        endMoon();
    }

    void endMoon() {
        boolean black = moon == 2;
        endMoonQuiet();
        Bukkit.broadcast(Component.text("[专注] ", NamedTextColor.GRAY).append(Component.text((black ? "黑月" : "血月") + "退去，天亮了。", NamedTextColor.GOLD)));
    }

    boolean isBloodMoon() {
        return moon > 0;
    }

    int moon() {
        return moon;
    }

    @EventHandler(ignoreCancelled = true)
    public void onSpawn(CreatureSpawnEvent e) {
        if (!(e.getEntity() instanceof Enemy)) return;
        LivingEntity m = e.getEntity();
        CreatureSpawnEvent.SpawnReason why = e.getSpawnReason();
        if (why == CreatureSpawnEvent.SpawnReason.SPAWNER || why == CreatureSpawnEvent.SpawnReason.SPAWNER_EGG || why == CreatureSpawnEvent.SpawnReason.CUSTOM
                || why == CreatureSpawnEvent.SpawnReason.COMMAND || why == CreatureSpawnEvent.SpawnReason.TRIAL_SPAWNER) return;
        if (BOSSES.contains(m.getType())) return; // Boss 保持原样
        // 平时就稍微强一点
        boost(m, Attribute.MAX_HEALTH, 1.2);
        boost(m, Attribute.ATTACK_DAMAGE, 1.15);
        heal(m);
        if (moon == 0 || m.getWorld().getEnvironment() != World.Environment.NORMAL) return;
        if (why != CreatureSpawnEvent.SpawnReason.NATURAL && why != CreatureSpawnEvent.SpawnReason.REINFORCEMENTS) return;
        empower(m, moon);
        double pack = moon == 2 ? 0.4 : 0.25;
        if (why == CreatureSpawnEvent.SpawnReason.NATURAL && rnd.nextDouble() < pack && m.getType() != EntityType.CREEPER)
            Bukkit.getScheduler().runTask(plugin, () -> {
                if (m.isValid()) m.getWorld().spawnEntity(m.getLocation(), m.getType(), CreatureSpawnEvent.SpawnReason.REINFORCEMENTS);
            });
    }

    /** 血月 / 黑月加成（每只怪只加一次） */
    private void empower(LivingEntity m, int kind) {
        if (m.getPersistentDataContainer().has(bloodKey) || BOSSES.contains(m.getType())) return;
        m.getPersistentDataContainer().set(bloodKey, PersistentDataType.BYTE, (byte) kind);
        if (kind == 2) {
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
            JiangHu.msg(e.getPlayer(), moon == 2 ? "&5黑月之夜，睡不着……撑到天亮吧" : "&c血月之夜，睡不着……撑到天亮吧");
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
        int kind = Math.max(tag == null ? 0 : tag, moon);
        boolean blood = kind > 0;
        if (kind == 2) avg *= 4;
        else if (blood) avg *= 2;
        int coins = (int) Math.floor(avg) + (rnd.nextDouble() < avg - Math.floor(avg) ? 1 : 0);
        if (coins <= 0) return;
        if (BOSSES.contains(m.getType())) { // Boss 不占每日上限，直接发
            plugin.api.post("/api/server/earn", Map.of("uuid", k.getUniqueId().toString(), "amount", coins, "kind", "boss"));
            Bukkit.broadcast(Component.text("[专注] ", NamedTextColor.GRAY).append(Component.text(k.getName() + " 击败了 " + m.getName() + "！", NamedTextColor.GOLD)));
        } else pendingCoins.merge(k.getUniqueId(), coins, Integer::sum);
        k.sendActionBar(Component.text("+" + coins + " 金币" + (kind == 2 ? "（黑月 4 倍）" : blood ? "（血月翻倍）" : ""), NamedTextColor.GOLD));
        k.playSound(k.getLocation(), Sound.ENTITY_EXPERIENCE_ORB_PICKUP, 0.3f, 1.6f);
    }

    private void flushCoins() {
        for (UUID u : pendingCoins.keySet()) {
            Integer n = pendingCoins.remove(u);
            if (n == null || n <= 0) continue;
            plugin.api.post("/api/server/earn", Map.of("uuid", u.toString(), "amount", n, "kind", "mob")).thenAccept(r ->
                    Bukkit.getScheduler().runTask(plugin, () -> {
                        Player p = Bukkit.getPlayer(u);
                        if (r.has("error")) {
                            if (r.has("_status") && r.get("_status").getAsInt() >= 500) pendingCoins.merge(u, n, Integer::sum);
                            return;
                        }
                        JsonObject c = plugin.cache.get(u);
                        if (c != null && r.has("coins")) c.addProperty("coins", r.get("coins").getAsInt());
                        if (p != null && r.has("granted") && r.get("granted").getAsInt() < n) {
                            long now = System.currentTimeMillis();
                            if (now - lastBar.getOrDefault(u, 0L) > 60000) {
                                lastBar.put(u, now);
                                JiangHu.msg(p, "&7今天打怪的金币已经拿满 " + r.get("cap").getAsInt() + " 了，明天再来（专注不受影响）");
                            }
                        }
                    }));
        }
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
        Bukkit.getPluginManager().callEvent(check);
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
