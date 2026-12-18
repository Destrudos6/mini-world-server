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

/** 玩法：等级飞行速度、打怪掉金币、血月、右键收割 */
class Gameplay implements Listener {
    private final JiangHu plugin;
    private final NamespacedKey speedKey, bloodKey;
    private final Map<UUID, Integer> pendingCoins = new ConcurrentHashMap<>();
    private final Map<UUID, Long> lastBar = new HashMap<>();
    private final Random rnd = new Random();
    private boolean bloodMoon = false, wasNight = false, lastWasBlood = false;
    private final BossBar bloodBar = BossBar.bossBar(Component.text("血月之夜 · 怪物更强 · 打怪金币翻倍 · 无法睡觉", NamedTextColor.RED),
            1f, BossBar.Color.RED, BossBar.Overlay.PROGRESS);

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
            if (bloodMoon && e.getPlayer().getWorld().getEnvironment() == World.Environment.NORMAL) e.getPlayer().showBossBar(bloodBar);
        }, 40L);
    }

    // ---------- 血月：入夜时随机触发（约 1/7），连着两晚不会都是 ----------
    private void tick() {
        for (Player p : Bukkit.getOnlinePlayers()) applyFly(p);
        World w = Bukkit.getWorlds().get(0);
        long t = w.getTime();
        boolean night = t >= 13000 && t < 23000;
        if (night && !wasNight) {
            double chance = plugin.getConfig().getDouble("blood-moon-chance", 0.14);
            if (!lastWasBlood && rnd.nextDouble() < chance) startBlood(w);
            else lastWasBlood = false;
        } else if (!night && wasNight && bloodMoon) endBlood();
        wasNight = night;
        if (bloodMoon) {
            bloodBar.progress((float) Math.max(0, Math.min(1, (23000 - t) / 10000.0)));
            for (Player p : Bukkit.getOnlinePlayers()) {
                if (p.getWorld().equals(w)) p.showBossBar(bloodBar);
                else p.hideBossBar(bloodBar);
            }
        }
    }

    void startBlood(World w) {
        bloodMoon = true;
        lastWasBlood = true;
        for (Player p : Bukkit.getOnlinePlayers()) {
            p.showTitle(Title.title(Component.text("血月升起", NamedTextColor.DARK_RED),
                    Component.text("今晚怪物更强，打怪金币翻倍，没法睡觉", NamedTextColor.RED),
                    Title.Times.times(Duration.ofMillis(500), Duration.ofSeconds(4), Duration.ofSeconds(1))));
            p.playSound(p.getLocation(), Sound.ENTITY_WITHER_SPAWN, 0.5f, 0.6f);
        }
    }

    void endBlood() {
        bloodMoon = false;
        for (Player p : Bukkit.getOnlinePlayers()) p.hideBossBar(bloodBar);
        Bukkit.broadcast(Component.text("[专注] ", NamedTextColor.GRAY).append(Component.text("血月退去，天亮了。", NamedTextColor.GOLD)));
    }

    boolean isBloodMoon() {
        return bloodMoon;
    }

    @EventHandler(ignoreCancelled = true)
    public void onSpawn(CreatureSpawnEvent e) {
        if (!bloodMoon || !(e.getEntity() instanceof Enemy) || e.getEntity().getWorld().getEnvironment() != World.Environment.NORMAL) return;
        if (e.getSpawnReason() != CreatureSpawnEvent.SpawnReason.NATURAL && e.getSpawnReason() != CreatureSpawnEvent.SpawnReason.REINFORCEMENTS) return;
        LivingEntity m = e.getEntity();
        boost(m, Attribute.MAX_HEALTH, 1.5);
        boost(m, Attribute.ATTACK_DAMAGE, 1.3);
        boost(m, Attribute.MOVEMENT_SPEED, 1.15);
        AttributeInstance hp = m.getAttribute(Attribute.MAX_HEALTH);
        if (hp != null) m.setHealth(hp.getValue());
        m.getPersistentDataContainer().set(bloodKey, PersistentDataType.BYTE, (byte) 1);
        // 血月里 15% 的怪多带一个同伴
        if (rnd.nextDouble() < 0.15 && m.getType() != EntityType.CREEPER)
            Bukkit.getScheduler().runTask(plugin, () -> {
                if (m.isValid()) m.getWorld().spawnEntity(m.getLocation(), m.getType(), CreatureSpawnEvent.SpawnReason.REINFORCEMENTS);
            });
    }

    private static void boost(LivingEntity m, Attribute a, double mult) {
        AttributeInstance i = m.getAttribute(a);
        if (i != null) i.setBaseValue(i.getBaseValue() * mult);
    }

    @EventHandler(ignoreCancelled = true)
    public void onBed(PlayerBedEnterEvent e) {
        if (bloodMoon && e.getPlayer().getWorld().getEnvironment() == World.Environment.NORMAL) {
            e.setCancelled(true);
            JiangHu.msg(e.getPlayer(), "&c血月之夜，睡不着……撑到天亮吧");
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
        boolean blood = m.getPersistentDataContainer().has(bloodKey) || bloodMoon;
        if (blood) avg *= 2;
        int coins = (int) Math.floor(avg) + (rnd.nextDouble() < avg - Math.floor(avg) ? 1 : 0);
        if (coins <= 0) return;
        if (BOSSES.contains(m.getType())) { // Boss 不占每日上限，直接发
            plugin.api.post("/api/server/earn", Map.of("uuid", k.getUniqueId().toString(), "amount", coins, "kind", "boss"));
            Bukkit.broadcast(Component.text("[专注] ", NamedTextColor.GRAY).append(Component.text(k.getName() + " 击败了 " + m.getName() + "！", NamedTextColor.GOLD)));
        } else pendingCoins.merge(k.getUniqueId(), coins, Integer::sum);
        k.sendActionBar(Component.text("+" + coins + " 金币" + (blood ? "（血月翻倍）" : ""), NamedTextColor.GOLD));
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
