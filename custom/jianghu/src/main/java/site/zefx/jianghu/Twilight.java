package site.zefx.jianghu;

import com.google.gson.JsonObject;
import io.papermc.paper.event.entity.EntityInsideBlockEvent;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import net.kyori.adventure.title.Title;
import org.bukkit.Bukkit;
import org.bukkit.Chunk;
import org.bukkit.Difficulty;
import org.bukkit.GameRules;
import org.bukkit.HeightMap;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.Particle;
import org.bukkit.Sound;
import org.bukkit.Tag;
import org.bukkit.WeatherType;
import org.bukkit.World;
import org.bukkit.WorldCreator;
import org.bukkit.attribute.Attribute;
import org.bukkit.attribute.AttributeInstance;
import org.bukkit.block.Biome;
import org.bukkit.block.Block;
import org.bukkit.block.data.Levelled;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.entity.Enemy;
import org.bukkit.entity.Entity;
import org.bukkit.entity.Item;
import org.bukkit.entity.LivingEntity;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.block.BlockBreakEvent;
import org.bukkit.event.block.BlockExplodeEvent;
import org.bukkit.event.block.BlockFromToEvent;
import org.bukkit.event.block.BlockPistonExtendEvent;
import org.bukkit.event.block.BlockPistonRetractEvent;
import org.bukkit.event.entity.CreatureSpawnEvent;
import org.bukkit.event.entity.EntityChangeBlockEvent;
import org.bukkit.event.entity.EntityCombustByBlockEvent;
import org.bukkit.event.entity.EntityCombustByEntityEvent;
import org.bukkit.event.entity.EntityCombustEvent;
import org.bukkit.event.entity.EntityDeathEvent;
import org.bukkit.event.entity.EntityExplodeEvent;
import org.bukkit.event.entity.EntityPortalEnterEvent;
import org.bukkit.event.entity.EntityPortalEvent;
import org.bukkit.event.player.PlayerBedEnterEvent;
import org.bukkit.event.player.PlayerChangedWorldEvent;
import org.bukkit.event.player.PlayerDropItemEvent;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.event.player.PlayerMoveEvent;
import org.bukkit.event.player.PlayerPortalEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.event.player.PlayerTeleportEvent;
import org.bukkit.generator.BiomeParameterPoint;
import org.bukkit.generator.BiomeProvider;
import org.bukkit.generator.WorldInfo;
import org.bukkit.inventory.ItemStack;
import org.bukkit.persistence.PersistentDataType;
import org.bukkit.scheduler.BukkitTask;
import org.bukkit.util.Vector;

import java.io.File;
import java.time.Duration;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;

/**
 * 暮色世界：独立世界 world_twilight（只有阴暗群系，永远黄昏），
 * 主世界用「2×2 水坑 + 一圈花 + 扔钻石」建门，门两头互相连着，存在 twilight-portals.yml。
 */
final class Twilight implements Listener {
    static final String WORLD = "world_twilight";

    private final JiangHu plugin;
    private final MoonItems mi;
    final NamespacedKey mobKey, minionKey;
    private final Random rnd = new Random();
    World world;
    /** 暮色世界和主世界共用一个时钟（改它的时间会连主世界一起改）：这时只改玩家看到的时间 */
    private boolean sharedClock;

    /** 一扇门：a 在主世界，b 在暮色世界（第一次有人进去时才生成）。坐标都是 2×2 门的西北角 */
    static final class Portal {
        final String id;
        Location a, b;
        UUID owner;

        Portal(String id) {
            this.id = id;
        }
    }

    private final Map<String, Portal> portals = new LinkedHashMap<>();
    /** 方块坐标 → 门 id + 哪一头（A/B） */
    private final Map<String, String[]> index = new HashMap<>();
    private final File file;
    private final Map<UUID, Long> lastUse = new ConcurrentHashMap<>();
    private final Set<UUID> pending = ConcurrentHashMap.newKeySet();
    /** 正在建的门的西北角（建好前的 10 tick 里重复扔钻石直接拒绝，避免一次扣两颗） */
    private final Set<String> pendingRituals = ConcurrentHashMap.newKeySet();
    private final Map<UUID, Long> lastWarn = new HashMap<>();
    /** 主世界（门 A 端所在世界）；日常走动时先按世界过滤，不用每个方块都查索引 */
    private final World main;

    Twilight(JiangHu plugin, MoonItems mi) {
        this.plugin = plugin;
        this.mi = mi;
        mobKey = mi.key("tw_mob");
        minionKey = mi.key("tw_minion");
        file = new File(plugin.getDataFolder(), "twilight-portals.yml");
        stateFile = new File(plugin.getDataFolder(), "twilight-state.yml");
        main = Bukkit.getWorlds().get(0);
    }

    // ---------- 全服解锁：有一位玩家达到门槛等级，所有人都能进 ----------
    private final File stateFile;
    private String unlockedBy = null;

    boolean unlocked() {
        return unlockedBy != null;
    }

    private void loadState() {
        if (stateFile.exists()) unlockedBy = YamlConfiguration.loadConfiguration(stateFile).getString("unlocked-by", null);
    }

    /** 检查在线玩家里有没有人达到门槛，达到就全服解锁并广播 */
    void checkUnlock() {
        if (unlocked()) return;
        for (Player p : Bukkit.getOnlinePlayers()) {
            JsonObject c = plugin.cache.get(p.getUniqueId());
            if (c == null || !c.has("level") || c.get("level").getAsInt() < minLevel()) continue;
            unlockedBy = p.getName();
            YamlConfiguration y = new YamlConfiguration();
            y.set("unlocked-by", unlockedBy);
            y.set("unlocked-at", System.currentTimeMillis());
            try {
                plugin.getDataFolder().mkdirs();
                y.save(stateFile);
            } catch (Exception ex) {
                plugin.getLogger().warning("暮色世界解锁状态保存失败：" + ex);
            }
            Bukkit.broadcast(Component.text("【暮色世界】" + p.getName() + " 达到 Lv." + minLevel() + "，暮色世界向所有人开放了！", NamedTextColor.GOLD));
            return;
        }
    }

    // =====================================================================
    // 世界
    // =====================================================================
    void start() {
        try {
            world = new WorldCreator(WORLD).environment(World.Environment.NORMAL).biomeProvider(new Biomes())
                    .generateStructures(true).createWorld();
        } catch (Throwable t) {
            plugin.getLogger().warning("暮色世界创建失败：" + t);
            world = null;
        }
        load();
        loadState();
        Bukkit.getScheduler().runTaskTimer(plugin, this::checkUnlock, 200L, 600L);
        if (world == null) return;
        World main = Bukkit.getWorlds().get(0);
        world.setDifficulty(main.getDifficulty() == Difficulty.PEACEFUL ? Difficulty.HARD : main.getDifficulty());
        world.setGameRule(GameRules.ADVANCE_WEATHER, false);
        world.setStorm(false);
        world.setThundering(false);
        world.setClearWeatherDuration(20 * 60 * 60 * 24);
        // 先试着改这个世界的时间：如果主世界跟着变了，说明时钟是共用的，赶紧改回去，只改玩家看到的
        long mainBefore = main.getFullTime();
        world.setTime(duskTime());
        sharedClock = main.getFullTime() != mainBefore;
        if (sharedClock) {
            main.setFullTime(mainBefore);
            plugin.getLogger().info("暮色世界和主世界共用时钟：只给玩家显示黄昏");
        } else world.setGameRule(GameRules.ADVANCE_TIME, false);
        Bukkit.getScheduler().runTaskTimer(plugin, this::keepDusk, 40L, 40L);
        plugin.getLogger().info("暮色世界已加载（" + WORLD + "）");
    }

    boolean is(World w) {
        return w != null && world != null && w.equals(world);
    }

    boolean enabled() {
        return plugin.getConfig().getBoolean("twilight.enabled", true);
    }

    int minLevel() {
        return plugin.getConfig().getInt("twilight.min-level", 20);
    }

    long duskTime() {
        return plugin.getConfig().getLong("twilight.dusk-time", 12600);
    }

    static boolean admin(Player p) {
        return AdminMode.active(p); // admins.txt 里的人只在管理模式下算
    }

    /** 时间、天气锁住；玩家看到的也锁成黄昏晴天 */
    private void keepDusk() {
        if (world == null || world.getPlayers().isEmpty()) return; // 没人在里面时不白跑
        long dusk = duskTime();
        if (!sharedClock && Math.abs(world.getTime() - dusk) > 20) world.setTime(dusk);
        if (world.hasStorm()) world.setStorm(false);
        if (world.isThundering()) world.setThundering(false);
        for (Player p : world.getPlayers()) look(p);
    }

    private void look(Player p) {
        if (!is(p.getWorld())) return;
        if (p.isPlayerTimeRelative() || p.getPlayerTimeOffset() != duskTime()) p.setPlayerTime(duskTime(), false);
        if (p.getPlayerWeather() != WeatherType.CLEAR) p.setPlayerWeather(WeatherType.CLEAR);
    }

    private void unlook(Player p) {
        p.resetPlayerTime();
        p.resetPlayerWeather();
    }

    @EventHandler
    public void onChangeWorld(PlayerChangedWorldEvent e) {
        if (is(e.getPlayer().getWorld())) look(e.getPlayer());
        else if (is(e.getFrom())) unlook(e.getPlayer());
    }

    @EventHandler
    public void onJoin(PlayerJoinEvent e) {
        if (is(e.getPlayer().getWorld())) look(e.getPlayer());
        else unlook(e.getPlayer());
    }

    /** 只有阴暗的群系：黑森林为主，水边沼泽、河流，深海变蘑菇岛，冷的地方是原始松木针叶林 */
    static final class Biomes extends BiomeProvider {
        private static final List<Biome> ALL = List.of(Biome.DARK_FOREST, Biome.SWAMP, Biome.MUSHROOM_FIELDS, Biome.OLD_GROWTH_PINE_TAIGA, Biome.RIVER);

        @Override
        public Biome getBiome(WorldInfo info, int x, int y, int z) {
            return Biome.DARK_FOREST;
        }

        @Override
        public Biome getBiome(WorldInfo info, int x, int y, int z, BiomeParameterPoint p) {
            double c = p.getContinentalness(), w = p.getWeirdness(), e = p.getErosion();
            double pv = 1 - Math.abs(3 * Math.abs(w) - 2); // 山峰/山谷（原版的算法）
            if (c < -1.05) return Biome.MUSHROOM_FIELDS;          // 原版蘑菇岛的位置
            if (c < -0.455) return Biome.RIVER;                    // 深水：当成宽河
            if (c < -0.19) return Biome.SWAMP;                     // 浅水、海边：沼泽
            if (pv < -0.85 && c < 0.3) return Biome.RIVER;         // 原版河流的位置
            if (p.getHumidity() > 0.3 && e > 0.45) return Biome.SWAMP; // 湿润的平地
            if (p.getTemperature() < -0.45) return Biome.OLD_GROWTH_PINE_TAIGA;
            return Biome.DARK_FOREST;
        }

        @Override
        public List<Biome> getBiomes(WorldInfo info) {
            return ALL;
        }
    }

    // =====================================================================
    // 等级门槛
    // =====================================================================
    /** 能不能进；不能就（可选）提示原因 */
    boolean canEnter(Player p, boolean tell) {
        if (admin(p)) return true;
        if (!enabled()) {
            if (tell) warn(p, "&7暮色世界暂时关闭了");
            return false;
        }
        if (unlocked()) return true;
        checkUnlock();
        if (unlocked()) return true;
        if (tell) warn(p, "&7暮色世界还没解锁：要等服务器里有一位玩家达到 &fLv." + minLevel() + "&7，所有人就都能进");
        return false;
    }

    private void warn(Player p, String text) {
        long now = System.currentTimeMillis();
        if (now - lastWarn.getOrDefault(p.getUniqueId(), 0L) < 2000) return;
        lastWarn.put(p.getUniqueId(), now);
        JiangHu.msg(p, text);
        p.playSound(p.getLocation(), Sound.ENTITY_VILLAGER_NO, 0.5f, 1f);
    }

    /** 等级不够的人也不能用 /home、/tpa 等别的办法进来 */
    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onTeleport(PlayerTeleportEvent e) {
        if (e.getTo() == null || !is(e.getTo().getWorld()) || is(e.getFrom().getWorld())) return;
        if (!canEnter(e.getPlayer(), true)) e.setCancelled(true);
    }

    // =====================================================================
    // 建门：2×2 水源 + 一圈 12 格花 + 扔一颗钻石
    // =====================================================================
    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onDrop(PlayerDropItemEvent e) {
        Item item = e.getItemDrop();
        if (item.getItemStack().getType() != Material.DIAMOND || mi.id(item.getItemStack()) != null) return;
        if (!item.getWorld().equals(Bukkit.getWorlds().get(0)) || world == null) return;
        Player p = e.getPlayer();
        final int[] ticks = {0};
        final BukkitTask[] task = new BukkitTask[1];
        task[0] = Bukkit.getScheduler().runTaskTimer(plugin, () -> {
            ticks[0] += 5;
            if (!item.isValid() || ticks[0] > 20 * 15) {
                task[0].cancel();
                return;
            }
            Block b = item.getLocation().getBlock();
            if (b.getType() != Material.WATER) b = item.getLocation().subtract(0, 0.3, 0).getBlock();
            if (b.getType() != Material.WATER) return;
            task[0].cancel();
            ritual(p, item, b);
        }, 5L, 5L);
    }

    private static boolean source(Block b) {
        return b.getType() == Material.WATER && b.getBlockData() instanceof Levelled l && l.getLevel() == 0;
    }

    private boolean plant(Block b, boolean allowGrass) {
        if (Tag.SMALL_FLOWERS.isTagged(b.getType())) return true;
        return allowGrass && (b.getType() == Material.SHORT_GRASS || b.getType() == Material.FERN);
    }

    private void ritual(Player p, Item item, Block w) {
        // 找包含这格水的 2×2 水源
        Block corner = null;
        for (int[] o : new int[][]{{0, 0}, {-1, 0}, {0, -1}, {-1, -1}}) {
            Block c = w.getRelative(o[0], 0, o[1]);
            if (source(c) && source(c.getRelative(1, 0, 0)) && source(c.getRelative(0, 0, 1)) && source(c.getRelative(1, 0, 1))) {
                corner = c;
                break;
            }
        }
        if (corner == null) return;
        String ck = key(corner);
        if (pendingRituals.contains(ck)) {
            MoonItems.bar(p, "暮色之门正在建，别再扔钻石了", NamedTextColor.YELLOW);
            return;
        }
        // 四周一圈 12 格
        int flowers = 0, bad = 0;
        boolean grass = plugin.getConfig().getBoolean("twilight.portal-allow-grass", true);
        for (int dx = -1; dx <= 2; dx++)
            for (int dz = -1; dz <= 2; dz++) {
                if (dx >= 0 && dx <= 1 && dz >= 0 && dz <= 1) continue;
                // 花种在水面那一层的地面上，所以在水上面一格；水坑砌高了的话也认同一层
                Block r = corner.getRelative(dx, 1, dz);
                if (!plant(r, true)) r = corner.getRelative(dx, 0, dz);
                if (Tag.SMALL_FLOWERS.isTagged(r.getType())) flowers++;
                else if (!plant(r, grass)) bad++;
            }
        int need = Math.max(0, Math.min(12, plugin.getConfig().getInt("twilight.portal-min-flowers", 8)));
        if (bad > 0 || flowers < need) {
            MoonItems.bar(p, "要建暮色之门：水坑四周一圈 12 格都要种上花（至少 " + need + " 朵花" + (grass ? "，其余可以是草" : "") + "），现在有 "
                    + flowers + " 朵" + (bad > 0 ? "，还有 " + bad + " 格空着" : ""), NamedTextColor.YELLOW);
            return;
        }
        String problem = ritualProblem(p, corner);
        if (problem != null) {
            MoonItems.bar(p, problem, NamedTextColor.YELLOW);
            return;
        }
        pendingRituals.add(ck);
        // 收走一颗钻石
        ItemStack st = item.getItemStack();
        if (st.getAmount() <= 1) item.remove();
        else {
            st.setAmount(st.getAmount() - 1);
            item.setItemStack(st);
        }
        Location center = corner.getLocation().add(1, 0, 1);
        corner.getWorld().strikeLightningEffect(center);
        Block c0 = corner;
        Bukkit.getScheduler().runTaskLater(plugin, () -> {
            pendingRituals.remove(ck);
            // 这 10 tick 里开关、水坑或领地可能有变化：重新检查，失败就退回钻石
            String fail = ritualProblem(p, c0);
            if (fail != null) {
                refundDiamond(p, center);
                if (p.isOnline()) MoonItems.bar(p, fail + "，钻石已退回", NamedTextColor.YELLOW);
                return;
            }
            for (Block b : square(c0)) b.setType(Material.END_PORTAL, false);
            Portal po = new Portal(newId());
            po.a = c0.getLocation();
            po.owner = p.getUniqueId();
            portals.put(po.id, po);
            reindex();
            save();
            c0.getWorld().spawnParticle(Particle.PORTAL, center.clone().add(0, 0.5, 0), 120, 1, 0.5, 1, 0.5);
            c0.getWorld().playSound(center, Sound.BLOCK_END_PORTAL_SPAWN, 0.8f, 1.2f);
            if (p.isOnline()) JiangHu.msg(p, "&a暮色之门建好了！走进去就到暮色世界" + (canEnter(p, false) ? "" : "（服务器里有人达到 Lv." + minLevel() + " 后才进得去）"));
        }, 10L);
    }

    /** 建门前的检查：能建返回 null，否则返回提示文字 */
    private String ritualProblem(Player p, Block corner) {
        if (!enabled() && !admin(p)) return "暮色世界暂时关闭了，门建不起来";
        for (Block b : square(corner))
            if (index.containsKey(key(b))) return "这里已经有暮色之门了";
        // 领地：要有建造权限
        for (Block b : square(corner))
            if (!mi.canBreak(p, b) || !mi.canPlace(p, b, b.getRelative(0, -1, 0), Material.STONE)) return "这里是别人的领地，你没有建造权限";
        for (Block b : square(corner))
            if (!source(b)) return "水坑被改动了，门建不起来";
        return null;
    }

    private static void refundDiamond(Player p, Location at) {
        if (p.isOnline()) {
            for (ItemStack left : p.getInventory().addItem(new ItemStack(Material.DIAMOND)).values())
                p.getWorld().dropItemNaturally(p.getLocation(), left);
        } else at.getWorld().dropItemNaturally(at, new ItemStack(Material.DIAMOND));
    }

    private static List<Block> square(Block corner) {
        return List.of(corner, corner.getRelative(1, 0, 0), corner.getRelative(0, 0, 1), corner.getRelative(1, 0, 1));
    }

    private String newId() {
        String id;
        do id = Long.toString(System.currentTimeMillis(), 36) + rnd.nextInt(100); while (portals.containsKey(id));
        return id;
    }

    // =====================================================================
    // 走进门
    // =====================================================================
    private static String key(Block b) {
        return b.getWorld().getName() + ":" + b.getX() + ":" + b.getY() + ":" + b.getZ();
    }

    /** 这个方块是不是我们的门；是就返回 {id, A/B} */
    private String[] portalAt(Block b) {
        if (b == null || index.isEmpty() || b.getType() != Material.END_PORTAL) return null;
        return index.get(key(b));
    }

    @EventHandler(priority = EventPriority.HIGH)
    public void onInside(EntityInsideBlockEvent e) {
        String[] at = portalAt(e.getBlock());
        if (at == null) return;
        e.setCancelled(true); // 不走原版末地传送
        if (e.getEntity() instanceof Player p) enter(p, at);
    }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onMove(PlayerMoveEvent e) {
        Location t = e.getTo();
        Location f = e.getFrom();
        if (t.getBlockX() == f.getBlockX() && t.getBlockY() == f.getBlockY() && t.getBlockZ() == f.getBlockZ()) return;
        if (index.isEmpty()) return;
        World w = t.getWorld();
        if (w == null || !(w.equals(world) || w.equals(main))) return; // 门只会在主世界和暮色世界
        String[] at = portalAt(t.getBlock());
        if (at != null) enter(e.getPlayer(), at);
    }

    private String[] near(Location l) {
        if (l == null) return null;
        Block b = l.getBlock();
        for (int dx = -1; dx <= 1; dx++)
            for (int dy = -1; dy <= 1; dy++)
                for (int dz = -1; dz <= 1; dz++) {
                    String[] at = portalAt(b.getRelative(dx, dy, dz));
                    if (at != null) return at;
                }
        return null;
    }

    @EventHandler(priority = EventPriority.LOWEST)
    public void onPortal(PlayerPortalEvent e) {
        if (e.getCause() != PlayerTeleportEvent.TeleportCause.END_PORTAL) return;
        String[] at = near(e.getFrom());
        if (at == null) return;
        e.setCancelled(true);
        enter(e.getPlayer(), at);
    }

    @EventHandler(priority = EventPriority.LOWEST)
    public void onEntityPortal(EntityPortalEvent e) {
        if (near(e.getFrom()) != null) e.setCancelled(true);
    }

    @EventHandler
    public void onQuit(PlayerQuitEvent e) {
        UUID u = e.getPlayer().getUniqueId();
        lastUse.remove(u);
        lastWarn.remove(u);
        pending.remove(u); // 掉线时清掉开门等待标记，重进后不被 pending 卡住
    }

    @EventHandler(priority = EventPriority.LOWEST)
    public void onEntityPortalEnter(EntityPortalEnterEvent e) {
        if (portalAt(e.getLocation().getBlock()) != null) e.setCancelled(true);
    }

    private void enter(Player p, String[] at) {
        long now = System.currentTimeMillis();
        if (now - lastUse.getOrDefault(p.getUniqueId(), 0L) < 3000 || pending.contains(p.getUniqueId())) return;
        lastUse.put(p.getUniqueId(), now);
        Portal po = portals.get(at[0]);
        if (po == null) return;
        if (at[1].equals("A")) {
            if (world == null || !canEnter(p, true)) {
                bounce(p, po.a);
                return;
            }
            if (po.b != null) {
                go(p, stand(po.b), true);
                return;
            }
            pending.add(p.getUniqueId());
            MoonItems.bar(p, "正在打开通往暮色世界的路…", NamedTextColor.DARK_GREEN);
            try {
                makeOtherSide(po).whenComplete((loc, err) -> plugin.runMain(() -> {
                    pending.remove(p.getUniqueId());
                    lastUse.put(p.getUniqueId(), System.currentTimeMillis());
                    if (err != null || loc == null) {
                        plugin.getLogger().warning("生成回程门失败：" + err);
                        if (p.isOnline()) JiangHu.msg(p, "&c暮色世界那头的门没生成出来，请找管理员看看");
                        return;
                    }
                    if (p.isOnline()) go(p, stand(po.b), true);
                }));
            } catch (RuntimeException ex) {
                pending.remove(p.getUniqueId()); // 同步抛异常也不能把 pending 留在玩家头上
                throw ex;
            }
        } else {
            go(p, po.a == null ? Bukkit.getWorlds().get(0).getSpawnLocation() : stand(po.a), false);
        }
    }

    /** 门外挤回去 */
    private void bounce(Player p, Location corner) {
        Location c = corner.clone().add(1, 0, 1);
        Vector v = p.getLocation().toVector().subtract(c.toVector()).setY(0);
        if (v.lengthSquared() < 0.01) v = new Vector(1, 0, 0);
        p.setVelocity(v.normalize().multiply(0.7).setY(0.45));
    }

    private void go(Player p, Location to, boolean intoTwilight) {
        lastUse.put(p.getUniqueId(), System.currentTimeMillis());
        p.teleportAsync(to, PlayerTeleportEvent.TeleportCause.PLUGIN).thenAccept(ok -> {
            if (!ok) return;
            lastUse.put(p.getUniqueId(), System.currentTimeMillis());
            p.playSound(p.getLocation(), Sound.BLOCK_PORTAL_TRAVEL, 0.25f, 1.4f);
            if (intoTwilight)
                p.showTitle(Title.title(Component.text("暮色世界", NamedTextColor.GOLD), Component.text("这里一直是黄昏，怪物更强，小心", NamedTextColor.GRAY),
                        Title.Times.times(Duration.ofMillis(400), Duration.ofSeconds(3), Duration.ofMillis(800))));
        });
    }

    /** 门旁边站人的位置：门西边那格花上，面朝门 */
    private Location stand(Location corner) {
        World w = corner.getWorld();
        int x = corner.getBlockX() - 1, z = corner.getBlockZ();
        int y = corner.getBlockY();
        for (int dy = 0; dy <= 12; dy++) {
            Block feet = w.getBlockAt(x, y + dy, z);
            if (feet.isPassable() && !feet.isLiquid() && feet.getRelative(0, 1, 0).isPassable() && feet.getRelative(0, -1, 0).isSolid())
                return new Location(w, x + 0.5, y + dy, z + 1.0, -90f, 0f);
        }
        Block top = w.getHighestBlockAt(x, z);
        return new Location(w, x + 0.5, top.getY() + 1, z + 1.0, -90f, 0f);
    }

    // ---------- 暮色世界那头：找块平地，搭门和一圈花 ----------
    private static final Set<Material> GROUND = Set.of(Material.GRASS_BLOCK, Material.DIRT, Material.PODZOL, Material.COARSE_DIRT, Material.MYCELIUM,
            Material.MUD, Material.MOSS_BLOCK, Material.ROOTED_DIRT, Material.DIRT_PATH);
    private static final Material[] FLOWERS = {Material.POPPY, Material.DANDELION, Material.BLUE_ORCHID, Material.ALLIUM, Material.AZURE_BLUET,
            Material.OXEYE_DAISY, Material.CORNFLOWER, Material.LILY_OF_THE_VALLEY, Material.RED_TULIP, Material.WHITE_TULIP};

    private CompletableFuture<Location> makeOtherSide(Portal po) {
        int cx = po.a.getBlockX(), cz = po.a.getBlockZ();
        List<CompletableFuture<Chunk>> loads = new ArrayList<>();
        for (int x = (cx - 24) >> 4; x <= (cx + 26) >> 4; x++)
            for (int z = (cz - 24) >> 4; z <= (cz + 26) >> 4; z++) loads.add(world.getChunkAtAsync(x, z));
        CompletableFuture<Location> out = new CompletableFuture<>();
        CompletableFuture.allOf(loads.toArray(new CompletableFuture[0])).whenComplete((v, err) -> {
            boolean scheduled = plugin.runMain(() -> {
                if (err != null) {
                    out.completeExceptionally(err);
                    return;
                }
                try {
                    if (po.b == null) { // 可能两个人同时进
                        Location c = findSpot(cx, cz);
                        build(c);
                        po.b = c;
                        reindex();
                        save();
                    }
                    out.complete(po.b);
                } catch (Throwable t) {
                    out.completeExceptionally(t);
                }
            });
            if (!scheduled) out.completeExceptionally(new IllegalStateException("插件已停用"));
        });
        return out;
    }

    /** 门的西北角（门所在的那层 = 地面那层，花在上面一格） */
    private Location findSpot(int cx, int cz) {
        for (int r = 0; r <= 24; r += 3)
            for (int dx = -r; dx <= r; dx += 3)
                for (int dz = -r; dz <= r; dz += 3) {
                    if (Math.max(Math.abs(dx), Math.abs(dz)) != r) continue;
                    Location l = flat(cx + dx, cz + dz);
                    if (l != null) return l;
                }
        Block top = world.getHighestBlockAt(cx, cz, HeightMap.MOTION_BLOCKING_NO_LEAVES);
        return new Location(world, cx, Math.max(top.getY(), world.getSeaLevel()), cz);
    }

    /** 4×4（门 + 花圈）都是平整的泥土/草地，且不在领地里 */
    private Location flat(int x0, int z0) {
        int lo = Integer.MAX_VALUE, hi = Integer.MIN_VALUE;
        Block[] tops = new Block[16];
        int n = 0;
        // 先做便宜的地面/高度检查，确定整块 4×4 都合适后再查领地（GP 反射）
        for (int dx = -1; dx <= 2; dx++)
            for (int dz = -1; dz <= 2; dz++) {
                Block g = world.getHighestBlockAt(x0 + dx, z0 + dz, HeightMap.MOTION_BLOCKING_NO_LEAVES);
                if (!GROUND.contains(g.getType())) return null;
                lo = Math.min(lo, g.getY());
                hi = Math.max(hi, g.getY());
                if (hi - lo > 1) return null;
                tops[n++] = g;
            }
        for (Block g : tops)
            if (mi.inAnyClaim(g.getLocation())) return null;
        return new Location(world, x0, hi, z0);
    }

    private void build(Location corner) {
        int x0 = corner.getBlockX(), y = corner.getBlockY(), z0 = corner.getBlockZ();
        for (int dx = -1; dx <= 2; dx++)
            for (int dz = -1; dz <= 2; dz++) {
                boolean inner = dx >= 0 && dx <= 1 && dz >= 0 && dz <= 1;
                int x = x0 + dx, z = z0 + dz;
                // 地基：门在地面这层（像挖出来的水坑），四周是草地，花种在草地上
                world.getBlockAt(x, y - 1, z).setType(Material.DIRT, false);
                if (!inner) world.getBlockAt(x, y, z).setType(Material.GRASS_BLOCK, false);
                for (int yy = y - 2; yy >= y - 6; yy--) {
                    Block b = world.getBlockAt(x, yy, z);
                    if (b.isPassable() || b.isLiquid()) b.setType(Material.DIRT, false);
                    else break;
                }
                // 上面清空（树干、树叶、蘑菇），带数据的方块不动
                for (int yy = inner ? y : y + 1; yy <= y + 5; yy++) {
                    Block b = world.getBlockAt(x, yy, z);
                    if (!b.getType().isAir() && !(b.getState() instanceof org.bukkit.block.TileState)) b.setType(Material.AIR, false);
                }
                if (!inner) world.getBlockAt(x, y + 1, z).setType(FLOWERS[rnd.nextInt(FLOWERS.length)], false);
            }
        for (int dx = 0; dx <= 1; dx++)
            for (int dz = 0; dz <= 1; dz++) world.getBlockAt(x0 + dx, y, z0 + dz).setType(Material.END_PORTAL, false);
        Location c = new Location(world, x0 + 1, y, z0 + 1);
        world.strikeLightningEffect(c);
        world.spawnParticle(Particle.PORTAL, c.clone().add(0, 0.5, 0), 120, 1, 0.5, 1, 0.5);
    }

    // =====================================================================
    // 门的保护
    // =====================================================================
    private boolean isPortal(Block b) {
        return b != null && !index.isEmpty() && b.getType() == Material.END_PORTAL && index.containsKey(key(b));
    }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onBreak(BlockBreakEvent e) {
        if (MoonItems.checking || !isPortal(e.getBlock())) return;
        e.setCancelled(true);
        Player p = e.getPlayer();
        if (!admin(p) || p.getGameMode() != org.bukkit.GameMode.CREATIVE) return;
        String[] at = index.get(key(e.getBlock()));
        Portal po = portals.remove(at[0]);
        if (po == null) return;
        if (po.a != null) for (Block b : square(po.a.getBlock())) if (b.getType() == Material.END_PORTAL) b.setType(Material.WATER);
        if (po.b != null) for (Block b : square(po.b.getBlock())) if (b.getType() == Material.END_PORTAL) b.setType(Material.WATER);
        reindex();
        save();
        JiangHu.msg(p, "&7已拆掉这扇暮色之门（两头都变回水）");
    }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onPistonOut(BlockPistonExtendEvent e) {
        for (Block b : e.getBlocks()) if (isPortal(b) || isPortal(b.getRelative(e.getDirection()))) { e.setCancelled(true); return; }
        if (isPortal(e.getBlock().getRelative(e.getDirection()))) e.setCancelled(true);
    }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onPistonIn(BlockPistonRetractEvent e) {
        for (Block b : e.getBlocks()) if (isPortal(b)) { e.setCancelled(true); return; }
    }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onFlow(BlockFromToEvent e) {
        if (isPortal(e.getToBlock())) e.setCancelled(true);
    }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onExplode(EntityExplodeEvent e) {
        e.blockList().removeIf(this::isPortal);
    }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onBlockExplode(BlockExplodeEvent e) {
        e.blockList().removeIf(this::isPortal);
    }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onChange(EntityChangeBlockEvent e) {
        if (isPortal(e.getBlock())) e.setCancelled(true);
    }

    // =====================================================================
    // 暮色世界里的怪：更强，掉得更好
    // =====================================================================
    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onSpawn(CreatureSpawnEvent e) {
        LivingEntity m = e.getEntity();
        if (!is(m.getWorld()) || !(m instanceof Enemy) || MoonItems.BOSSES.contains(m.getType())) return;
        var pdc = m.getPersistentDataContainer();
        if (pdc.has(mobKey) || (plugin.twilightBoss != null && plugin.twilightBoss.isBoss(m))) return;
        pdc.set(mobKey, PersistentDataType.BYTE, (byte) 1);
        mult(m, Attribute.MAX_HEALTH, plugin.getConfig().getDouble("twilight.mob-health", 1.5));
        mult(m, Attribute.ATTACK_DAMAGE, plugin.getConfig().getDouble("twilight.mob-attack", 1.5));
        AttributeInstance hp = m.getAttribute(Attribute.MAX_HEALTH);
        if (hp != null) m.setHealth(hp.getValue());
    }

    private static void mult(LivingEntity m, Attribute a, double k) {
        AttributeInstance i = m.getAttribute(a);
        if (i != null) i.setBaseValue(i.getBaseValue() * k);
    }

    /** 永远黄昏：怪不会被太阳晒着 */
    @EventHandler(ignoreCancelled = true)
    public void onBurn(EntityCombustEvent e) {
        if (e instanceof EntityCombustByBlockEvent || e instanceof EntityCombustByEntityEvent) return;
        if (is(e.getEntity().getWorld()) && e.getEntity() instanceof Enemy) e.setCancelled(true);
    }

    @EventHandler(priority = EventPriority.HIGH)
    public void onDeath(EntityDeathEvent e) {
        LivingEntity m = e.getEntity();
        Player k = m.getKiller();
        if (k == null || !is(m.getWorld()) || !(m instanceof Enemy) || m.fromMobSpawner()) return;
        if (m.getPersistentDataContainer().has(minionKey) || (plugin.twilightBoss != null && plugin.twilightBoss.isBoss(m))) return;
        double loot = plugin.getConfig().getDouble("twilight.loot-multiplier", 1.5);
        if (loot > 1) {
            List<ItemStack> extra = new ArrayList<>();
            for (ItemStack d : e.getDrops()) {
                if (d == null || d.getMaxStackSize() <= 1 || mi.id(d) != null) continue;
                double add = d.getAmount() * (loot - 1);
                int n = (int) Math.floor(add) + (rnd.nextDouble() < add - Math.floor(add) ? 1 : 0);
                if (n <= 0) continue;
                ItemStack x = d.clone();
                x.setAmount(Math.min(x.getMaxStackSize(), n));
                extra.add(x);
            }
            e.getDrops().addAll(extra);
            e.setDroppedExp((int) Math.round(e.getDroppedExp() * loot));
        }
        double mult = plugin.levelBonus != null ? plugin.levelBonus.dropMultiplier(k) : 1;
        if (rnd.nextDouble() < plugin.getConfig().getDouble("twilight.moon-item-chance", 0.01) * mult) {
            ItemStack it = mi.randomFrom(1);
            if (it != null) {
                e.getDrops().add(it);
                JiangHu.msg(k, Component.text("你在暮色世界得到了 ", NamedTextColor.GRAY).append(Component.text("[" + MoonItems.nameOf(it) + "]", NamedTextColor.RED)));
            }
        }
        if (rnd.nextDouble() < plugin.getConfig().getDouble("twilight.token-chance", 0.01) * mult) {
            String[] ids = {"naga_token", "lich_token", "hydra_token"};
            ItemStack it = mi.create(ids[rnd.nextInt(ids.length)], 1);
            e.getDrops().add(it);
            JiangHu.msg(k, Component.text("你得到了 ", NamedTextColor.GRAY).append(Component.text("[" + MoonItems.nameOf(it) + "]", NamedTextColor.DARK_GREEN))
                    .append(Component.text("，在暮色世界里右键召唤首领", NamedTextColor.GRAY)));
            k.playSound(k.getLocation(), Sound.UI_TOAST_CHALLENGE_COMPLETE, 0.6f, 1.4f);
        }
    }

    @EventHandler(ignoreCancelled = true)
    public void onBed(PlayerBedEnterEvent e) {
        if (!is(e.getPlayer().getWorld())) return;
        e.setCancelled(true);
        JiangHu.msg(e.getPlayer(), "&7暮色世界一直是黄昏，睡不着");
    }

    // =====================================================================
    // 管理 / 说明
    // =====================================================================
    void toggle(Player p) {
        boolean on = !enabled();
        plugin.getConfig().set("twilight.enabled", on);
        plugin.saveConfig();
        Bukkit.broadcast(JiangHu.PREFIX.append(Component.text("暮色世界已" + (on ? "开放" : "暂时关闭（已经在里面的人可以从门回来）"), on ? NamedTextColor.GREEN : NamedTextColor.GRAY)));
    }

    void adminTp(Player p) {
        if (world == null) {
            JiangHu.msg(p, "&c暮色世界没有加载成功，看后台日志");
            return;
        }
        Location s = world.getSpawnLocation();
        world.getChunkAtAsync(s).thenAccept(ch -> {
            Block top = world.getHighestBlockAt(s.getBlockX(), s.getBlockZ(), HeightMap.MOTION_BLOCKING_NO_LEAVES);
            p.teleportAsync(new Location(world, s.getBlockX() + 0.5, top.getY() + 1, s.getBlockZ() + 0.5), PlayerTeleportEvent.TeleportCause.PLUGIN);
        });
    }

    void adminBack(Player p) {
        p.teleportAsync(Bukkit.getWorlds().get(0).getSpawnLocation(), PlayerTeleportEvent.TeleportCause.PLUGIN);
    }

    int portalCount() {
        return portals.size();
    }

    List<String> guide() {
        int need = plugin.getConfig().getInt("twilight.portal-min-flowers", 8);
        boolean grass = plugin.getConfig().getBoolean("twilight.portal-allow-grass", true);
        return List.of(
                "1. 在主世界挖一个 2×2 的水坑，放满 4 格水源",
                "2. 水坑四周一圈 12 格地面种上花（至少 " + need + " 朵花" + (grass ? "，其余可以是草" : "") + "）",
                "3. 往水里扔一颗钻石：落雷后，水变成传送门",
                "4. 走进门就到暮色世界，那边会自动建好回来的门",
                "服务器里有一位玩家达到 Lv." + minLevel() + " 后，所有人都能进；那里一直是黄昏，怪物更强、掉落更好",
                "打怪偶尔掉「首领信物」，在暮色世界右键召唤首领");
    }

    void sendGuide(Player p) {
        JiangHu.msg(p, "&6暮色世界怎么去：");
        for (String l : guide()) p.sendMessage(Component.text("  " + l, NamedTextColor.GRAY));
        if (!enabled()) p.sendMessage(Component.text("  （现在暂时关闭）", NamedTextColor.DARK_GRAY));
        else p.sendMessage(Component.text(unlocked() ? "  已解锁（" + unlockedBy + " 最先达到 Lv." + minLevel() + "），可以进" : "  还没解锁，等有人达到 Lv." + minLevel(),
                unlocked() ? NamedTextColor.GREEN : NamedTextColor.YELLOW));
    }

    // =====================================================================
    // 存档
    // =====================================================================
    private static String loc(Location l) {
        return l.getWorld().getName() + ";" + l.getBlockX() + ";" + l.getBlockY() + ";" + l.getBlockZ();
    }

    private static Location loc(String s) {
        if (s == null || s.isBlank()) return null;
        String[] a = s.split(";");
        World w = Bukkit.getWorld(a[0]);
        if (w == null) return null;
        return new Location(w, Integer.parseInt(a[1]), Integer.parseInt(a[2]), Integer.parseInt(a[3]));
    }

    private void load() {
        portals.clear();
        if (file.exists()) {
            YamlConfiguration y = YamlConfiguration.loadConfiguration(file);
            var sec = y.getConfigurationSection("portals");
            if (sec != null) for (String id : sec.getKeys(false)) {
                try {
                    Portal po = new Portal(id);
                    po.a = loc(sec.getString(id + ".a"));
                    po.b = loc(sec.getString(id + ".b"));
                    String o = sec.getString(id + ".owner");
                    po.owner = o == null || o.isBlank() ? null : UUID.fromString(o);
                    if (po.a != null) portals.put(id, po);
                } catch (Exception ex) {
                    plugin.getLogger().warning("暮色之门 " + id + " 读取失败：" + ex);
                }
            }
        }
        reindex();
    }

    private void save() {
        YamlConfiguration y = new YamlConfiguration();
        y.options().setHeader(List.of("暮色之门：a 在主世界，b 在暮色世界（2×2 门的西北角）。别手改，除非你知道在做什么"));
        for (Portal po : portals.values()) {
            y.set("portals." + po.id + ".a", loc(po.a));
            if (po.b != null) y.set("portals." + po.id + ".b", loc(po.b));
            if (po.owner != null) y.set("portals." + po.id + ".owner", po.owner.toString());
        }
        try {
            plugin.getDataFolder().mkdirs();
            File tmp = new File(file.getPath() + ".tmp");
            y.save(tmp);
            java.nio.file.Files.move(tmp.toPath(), file.toPath(), java.nio.file.StandardCopyOption.REPLACE_EXISTING);
        } catch (Exception ex) {
            plugin.getLogger().warning("保存暮色之门失败：" + ex);
        }
    }

    private void reindex() {
        index.clear();
        for (Portal po : portals.values()) {
            if (po.a != null) for (Block b : square(po.a.getBlock())) index.put(key(b), new String[]{po.id, "A"});
            if (po.b != null) for (Block b : square(po.b.getBlock())) index.put(key(b), new String[]{po.id, "B"});
        }
    }

    /** 让 Boss 等别的类判断实体是不是暮色世界的强化怪 */
    boolean isTwilightMob(Entity e) {
        return e.getPersistentDataContainer().has(mobKey);
    }
}
