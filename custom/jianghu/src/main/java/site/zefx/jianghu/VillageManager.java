package site.zefx.jianghu;

import com.google.gson.JsonObject;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import net.kyori.adventure.text.format.TextDecoration;
import org.bukkit.Bukkit;
import org.bukkit.Color;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.Particle;
import org.bukkit.Sound;
import org.bukkit.World;
import org.bukkit.block.Block;
import org.bukkit.block.Sign;
import org.bukkit.block.sign.Side;
import org.bukkit.block.sign.SignSide;
import org.bukkit.command.CommandSender;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.entity.Entity;
import org.bukkit.entity.EntityType;
import org.bukkit.entity.IronGolem;
import org.bukkit.entity.Player;
import org.bukkit.entity.Villager;
import org.bukkit.event.entity.CreatureSpawnEvent;
import org.bukkit.event.inventory.InventoryClickEvent;
import org.bukkit.event.player.PlayerTeleportEvent;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.ItemStack;
import org.bukkit.persistence.PersistentDataType;
import org.bukkit.potion.PotionEffect;

import java.time.LocalDate;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.LinkedList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;

/** 文化村庄总控：数据、放置/修复/重置/删除、捐赠与阶段、投票、发现、传送、命令与菜单路由。 */
final class VillageManager {
    static final ZoneId BEIJING = ZoneId.of("Asia/Shanghai");
    private static final List<VillageCulture> CULTURES = List.of(VillageCulture.values());

    final JiangHu plugin;
    final NamespacedKey keyVillageId;
    final NamespacedKey keyRole;
    final NamespacedKey keyGood;
    final NamespacedKey keyQuestId;
    final NamespacedKey keyQuestOwner;

    private final VillageStore store;
    private final LinkedHashMap<String, Village> villages = new LinkedHashMap<>();
    private final LinkedHashMap<UUID, PlayerVillageData> players = new LinkedHashMap<>();
    final LinkedHashMap<String, PendingReward> pending = new LinkedHashMap<>();
    private final Map<String, Long> attackCooldown = new HashMap<>();
    private HawkerState hawker;
    private int debugOffset;
    private int day;
    private int counter = 1;
    private int tickTask = -1;
    private int tickCount;
    VillageGoods goods;
    VillageTrades trades;
    VillageQuests quests;
    VillageSiege siege;
    VillageGui gui;
    VillageDialogs dialogs;
    private VillageProtection protection;

    VillageManager(JiangHu plugin) {
        this.plugin = plugin;
        this.keyVillageId = new NamespacedKey(plugin, "village_id");
        this.keyRole = new NamespacedKey(plugin, "village_role");
        this.keyGood = new NamespacedKey(plugin, "village_good");
        this.keyQuestId = new NamespacedKey(plugin, "quest_id");
        this.keyQuestOwner = new NamespacedKey(plugin, "quest_owner");
        this.store = new VillageStore(plugin, this);
    }

    // ---------- 生命周期 ----------
    void enable() {
        load();
        recover();
        goods = new VillageGoods(this);
        trades = new VillageTrades(this, goods);
        quests = new VillageQuests(this);
        siege = new VillageSiege(this);
        gui = new VillageGui(this);
        dialogs = new VillageDialogs(this);
        protection = new VillageProtection(this);
        Bukkit.getPluginManager().registerEvents(goods, plugin);
        Bukkit.getPluginManager().registerEvents(protection, plugin);
        Bukkit.getPluginManager().registerEvents(quests, plugin);
        Bukkit.getPluginManager().registerEvents(siege, plugin);
        Bukkit.getPluginManager().registerEvents(gui, plugin);
        quests.expireExpired();
        quests.recoverLostItems();
        siege.recoverOrphans();
        pruneLoadedGuardians();
        tickTask = Bukkit.getScheduler().runTaskTimer(plugin, this::tick, 20L, 20L).getTaskId();
    }

    void shutdown() {
        if (tickTask != -1) {
            try {
                Bukkit.getScheduler().cancelTask(tickTask);
            } catch (RuntimeException ignored) {
            }
            tickTask = -1;
        }
        for (Village v : villages.values()) {
            if (v.siege == null) continue;
            World w = world(v);
            if (w != null) {
                for (UUID u : new ArrayList<>(v.siege.raiders)) {
                    Entity e = w.getEntity(u);
                    if (e != null && e.isValid()) e.remove();
                }
            }
            cancelWarning(v);
            v.siege.active = false;
            v.siege.raiders.clear();
            v.siege.participants.clear();
        }
        if (trades != null) trades.reset();
        store.shutdown();
        villages.clear();
        players.clear();
        pending.clear();
        hawker = null;
        attackCooldown.clear();
    }

    boolean enabled() {
        return plugin.getConfig().getBoolean("village.enabled", true);
    }

    boolean broken() {
        return store.broken();
    }

    boolean writable(CommandSender sender) {
        if (!enabled()) {
            if (sender != null) JiangHu.msg(sender, "&c文化村庄未启用");
            return false;
        }
        if (store.broken()) {
            if (sender != null) JiangHu.msg(sender, "&c文化村庄数据文件损坏，已停写，请管理员检查");
            return false;
        }
        return true;
    }

    boolean checkUsable(Player p) {
        return writable(p);
    }

    void save() {
        store.markDirty();
    }

    /** 立即落盘（卖东西/写 pending 奖励前用，先落盘再发网络请求）。 */
    void persistNow() {
        store.saveNow();
    }

    // ---------- 配置（缺键回退默认值，不缓存） ----------
    int cfgInt(String key, int def) {
        return plugin.getConfig().getInt("village." + key, def);
    }

    double cfgDouble(String key, double def) {
        return plugin.getConfig().getDouble("village." + key, def);
    }

    boolean cfgBool(String key, boolean def) {
        return plugin.getConfig().getBoolean("village." + key, def);
    }

    int[] tiers() {
        int[] fallback = {0, 40, 120, 260};
        List<Integer> l = plugin.getConfig().getIntegerList("village.reputation.tiers");
        if (l == null || l.size() < 4) return fallback;
        int[] t = new int[4];
        for (int i = 0; i < 4; i++) {
            Integer n = l.get(i);
            t[i] = n == null ? fallback[i] : n;
        }
        return t;
    }

    int voteTier() {
        return Math.max(0, Math.min(3, cfgInt("reputation.vote-tier", 2)));
    }

    int discoverRadius() {
        return Math.max(1, cfgInt("discover-radius", 48));
    }

    int donateRadius() {
        return Math.max(1, cfgInt("donate.radius", 32));
    }

    int guardCount() {
        return Math.max(0, Math.min(6, cfgInt("place.guard-count", 2)));
    }

    int everyDays() {
        return Math.max(1, cfgInt("siege.every-days", 5));
    }

    // ---------- 日期 ----------
    int todayEpochDay() {
        return (int) LocalDate.now(BEIJING).toEpochDay() + debugOffset;
    }

    String dayText(int epochDay) {
        return LocalDate.ofEpochDay(epochDay).toString();
    }

    // ---------- 查询 ----------
    Village village(String id) {
        if (id == null) return null;
        return villages.get(id.toLowerCase(Locale.ROOT));
    }

    Collection<Village> villages() {
        return villages.values();
    }

    World world(Village v) {
        return v == null ? null : Bukkit.getWorld(v.world);
    }

    List<VillageBlueprints.ProjectDef> defs(Village v) {
        return v == null ? List.of() : VillageBlueprints.PROJECTS.get(v.culture);
    }

    VillageBlueprints.ProjectDef projectDef(Village v, String projectId) {
        if (v == null || projectId == null) return null;
        for (VillageBlueprints.ProjectDef d : defs(v)) if (d.id.equalsIgnoreCase(projectId)) return d;
        return null;
    }

    VillageBlueprints.ProjectDef currentDef(Village v) {
        if (v == null || "done".equals(v.current)) return null;
        return projectDef(v, v.current);
    }

    int currentStage(Village v) {
        VillageBlueprints.ProjectDef d = currentDef(v);
        if (d == null) return 0;
        ProjectState ps = v.projects.get(d.id);
        return ps == null ? 0 : ps.stage;
    }

    LinkedHashMap<Material, Integer> currentReq(Village v) {
        VillageBlueprints.ProjectDef d = currentDef(v);
        if (d == null) return null;
        ProjectState ps = v.projects.get(d.id);
        if (ps == null || ps.stage >= 3) return null;
        return d.req(ps.stage + 1);
    }

    int completedStages(Village v) {
        int n = 0;
        for (ProjectState ps : v.projects.values()) n += Math.max(0, Math.min(3, ps.stage));
        return n;
    }

    int completedProjects(Village v) {
        int n = 0;
        for (ProjectState ps : v.projects.values()) if (ps.stage >= 3) n++;
        return n;
    }

    int dailyStock(Village v) {
        int base = Math.max(0, cfgInt("trade.base-stock", 6));
        int bonus = Math.max(0, cfgInt("trade.stage-stock-bonus", 1));
        int max = Math.max(0, cfgInt("trade.max-stock", 12));
        int wonder = v.discounted ? Math.max(0, cfgInt("trade.wonder-stock-bonus", 2)) : 0;
        return Math.min(max, base + completedStages(v) * bonus + wonder);
    }

    void fillStockToDaily(Village v) {
        int ds = dailyStock(v);
        for (VillageCulture.GoodDef g : v.culture.goods()) v.stock.put(g.id, ds);
    }

    String currentProjectLine(Village v) {
        VillageBlueprints.ProjectDef d = currentDef(v);
        if (d == null) return "所有建筑已建成";
        ProjectState ps = v.projects.get(d.id);
        return d.name + " · 阶段 " + (ps == null ? 0 : ps.stage) + "/3";
    }

    // ---------- 声望与玩家数据 ----------
    RepTier tierOfRep(int rep) {
        int[] t = tiers();
        int idx = 0;
        for (int i = 0; i < t.length; i++) if (rep >= t[i]) idx = i;
        return RepTier.of(idx);
    }

    RepTier tierOf(Village v, UUID uuid) {
        PlayerVillage pv = findPv(v, uuid);
        return tierOfRep(pv == null ? 0 : pv.rep);
    }

    int repOf(Village v, UUID uuid) {
        PlayerVillage pv = findPv(v, uuid);
        return pv == null ? 0 : pv.rep;
    }

    long contribOf(Village v, UUID uuid) {
        PlayerVillage pv = findPv(v, uuid);
        return pv == null ? 0 : pv.contrib;
    }

    String tierLine(Village v, UUID uuid) {
        int rep = repOf(v, uuid);
        RepTier tier = tierOfRep(rep);
        int[] t = tiers();
        String s = "声望 " + rep + " · 「" + v.culture.title(tier.index) + "」（" + tier.label + "）";
        if (tier.index >= 3) return s + " · 已达最高称号";
        int next = t[tier.index + 1];
        return s + " · 距「" + v.culture.title(tier.index + 1) + "」（" + RepTier.of(tier.index + 1).label + "）还差 " + Math.max(0, next - rep);
    }

    PlayerVillage findPv(Village v, UUID uuid) {
        if (v == null || uuid == null) return null;
        PlayerVillageData d = players.get(uuid);
        return d == null ? null : d.villages.get(v.id);
    }

    PlayerVillageData dataOf(UUID uuid) {
        return uuid == null ? null : players.get(uuid);
    }

    List<UUID> playerUuids() {
        return new ArrayList<>(players.keySet());
    }

    PlayerVillageData dataFor(UUID uuid, String name) {
        PlayerVillageData d = players.get(uuid);
        if (d == null) {
            d = new PlayerVillageData();
            d.name = name == null ? "" : name;
            players.put(uuid, d);
            store.markDirty();
        } else if (name != null && !name.isEmpty() && !name.equals(d.name)) {
            d.name = name;
            store.markDirty();
        }
        return d;
    }

    void touchPlayer(UUID uuid, String name) {
        if (uuid != null) dataFor(uuid, name);
    }

    PlayerVillage ensurePv(Village v, UUID uuid, String name) {
        PlayerVillageData d = dataFor(uuid, name);
        PlayerVillage pv = d.villages.get(v.id);
        if (pv == null) {
            pv = new PlayerVillage();
            pv.dailyDay = todayEpochDay();
            d.villages.put(v.id, pv);
            store.markDirty();
        }
        return pv;
    }

    void ensureDaily(PlayerVillage pv) {
        int today = todayEpochDay();
        if (pv.dailyDay != today) {
            pv.dailyDay = today;
            pv.donateRepToday = 0;
            pv.tradeRepToday = 0;
        }
    }

    void addRep(Village v, UUID uuid, String name, int delta, String reason) {
        if (v == null || uuid == null || delta == 0) return;
        PlayerVillage pv = ensurePv(v, uuid, name);
        int max = Math.max(1, cfgInt("reputation.max", 9999));
        int after = Math.max(0, Math.min(max, pv.rep + delta));
        if (after == pv.rep) return;
        pv.rep = after;
        store.markDirty();
    }

    boolean isDiscovered(Village v, UUID uuid) {
        PlayerVillage pv = findPv(v, uuid);
        return pv != null && pv.discovered;
    }

    int discoveredCount(UUID uuid) {
        int n = 0;
        PlayerVillageData d = players.get(uuid);
        if (d == null) return 0;
        for (Village v : villages.values()) {
            PlayerVillage pv = d.villages.get(v.id);
            if (pv != null && pv.discovered) n++;
        }
        return n;
    }

    int undiscoveredCount(UUID uuid) {
        return Math.max(0, villages.size() - discoveredCount(uuid));
    }

    // ---------- 行商 ----------
    HawkerState hawker() {
        if (hawker == null) ensureHawker(todayEpochDay());
        return hawker;
    }

    VillageCulture hawkerCulture() {
        HawkerState h = hawker();
        VillageCulture c = h == null ? null : VillageCulture.byId(h.culture);
        return c == null ? CULTURES.get(0) : c;
    }

    int hawkerDaysLeft() {
        HawkerState h = hawker();
        return h == null ? 0 : Math.max(0, h.endDay - todayEpochDay());
    }

    String nextCultureId(String current) {
        int idx = 0;
        for (int i = 0; i < CULTURES.size(); i++) if (CULTURES.get(i).id.equals(current)) { idx = i; break; }
        return CULTURES.get((idx + 1) % CULTURES.size()).id;
    }

    void fillHawkerStock(HawkerState h) {
        VillageCulture hc = VillageCulture.byId(h.culture);
        if (hc == null) {
            hc = CULTURES.get(0);
            h.culture = hc.id;
        }
        int per = Math.max(0, cfgInt("hawker.stock-per-good", 4));
        h.stock.clear();
        for (VillageCulture.GoodDef g : hc.goods()) h.stock.put(g.id, per);
    }

    private void initHawker(int today) {
        int rotate = Math.max(1, cfgInt("hawker.rotate-days", 3));
        int cycle = Math.floorDiv(today, rotate);
        HawkerState h = new HawkerState();
        h.cycle = 0;
        h.culture = CULTURES.get(Math.floorMod(cycle, CULTURES.size())).id;
        h.startDay = cycle * rotate;
        h.endDay = h.startDay + rotate;
        fillHawkerStock(h);
        hawker = h;
    }

    private void ensureHawker(int today) {
        if (hawker != null) {
            VillageCulture hc = VillageCulture.byId(hawker.culture);
            if (hc == null || hawker.endDay <= hawker.startDay) {
                hawker = null;
            } else {
                for (VillageCulture.GoodDef g : hc.goods()) hawker.stock.putIfAbsent(g.id, 0);
                return;
            }
        }
        initHawker(today);
    }

    private void resetHawkerLimits() {
        for (PlayerVillageData d : players.values()) {
            if (d.hawkerCycle != hawker.cycle || !d.hawkerBought.isEmpty()) {
                d.hawkerCycle = hawker.cycle;
                d.hawkerBought.clear();
            }
        }
    }

    void rotateHawker(VillageCulture target, int today) {
        ensureHawker(today);
        hawker.cycle++;
        hawker.culture = target != null ? target.id : nextCultureId(hawker.culture);
        int rotate = Math.max(1, cfgInt("hawker.rotate-days", 3));
        hawker.startDay = today;
        hawker.endDay = today + rotate;
        fillHawkerStock(hawker);
        resetHawkerLimits();
        store.markDirty();
    }

    // ---------- 读档/恢复/存档 ----------
    private void load() {
        villages.clear();
        players.clear();
        pending.clear();
        hawker = null;
        debugOffset = 0;
        day = 0;
        counter = 1;
        YamlConfiguration vy = store.loadVillages();
        if (vy != null) {
            debugOffset = vy.getInt("debug-offset", 0);
            day = vy.getInt("day", 0);
            counter = Math.max(1, vy.getInt("counter", 1));
            hawker = HawkerState.read(vy.getConfigurationSection("hawker"));
            for (Map<?, ?> m : vy.getMapList("pending-rewards")) {
                PendingReward r = PendingReward.fromMap(m);
                if (r != null) pending.put(r.rid, r);
            }
            ConfigurationSection vs = vy.getConfigurationSection("villages");
            if (vs != null) {
                for (String id : vs.getKeys(false)) {
                    ConfigurationSection s = vs.getConfigurationSection(id);
                    Village v = Village.read(id, s);
                    if (v == null) {
                        plugin.getLogger().warning("villages.yml 里村庄 " + id + " 无法识别，已跳过");
                        continue;
                    }
                    villages.put(v.id, v);
                    counter = Math.max(counter, suffixOf(v.id) + 1);
                }
            }
        }
        YamlConfiguration py = store.loadPlayers();
        if (py != null) {
            ConfigurationSection ps = py.getConfigurationSection("players");
            if (ps != null) {
                for (String k : ps.getKeys(false)) {
                    ConfigurationSection s = ps.getConfigurationSection(k);
                    if (s == null) continue;
                    try {
                        UUID u = UUID.fromString(k);
                        players.put(u, PlayerVillageData.read("", s));
                    } catch (IllegalArgumentException ignored) {
                    }
                }
            }
        }
    }

    private static int suffixOf(String id) {
        int i = id.lastIndexOf('-');
        if (i < 0) return 0;
        try {
            return Integer.parseInt(id.substring(i + 1));
        } catch (NumberFormatException e) {
            return 0;
        }
    }

    private void repairCurrent(Village v) {
        List<VillageBlueprints.ProjectDef> defs = defs(v);
        if (defs.isEmpty()) {
            v.current = "done";
            return;
        }
        if ("done".equals(v.current)) {
            boolean allDone = true;
            for (VillageBlueprints.ProjectDef d : defs) {
                ProjectState ps = v.projects.get(d.id);
                if (ps == null || ps.stage < 3) {
                    allDone = false;
                    break;
                }
            }
            if (allDone) return;
            v.current = "";
        }
        VillageBlueprints.ProjectDef cur = projectDef(v, v.current);
        if (cur != null) {
            ProjectState ps = v.projects.get(cur.id);
            if (ps != null && ps.stage < 3) return;
        }
        String pick = null;
        VillageBlueprints.ProjectDef wonder = null;
        for (VillageBlueprints.ProjectDef d : defs) {
            ProjectState ps = v.projects.computeIfAbsent(d.id, k -> new ProjectState());
            if (ps.stage >= 3) continue;
            if (d.wonder) {
                if (wonder == null) wonder = d;
                continue;
            }
            if (pick == null) pick = d.id;
        }
        if (pick == null && wonder != null) pick = wonder.id;
        v.current = pick == null ? "done" : pick;
    }

    private void recover() {
        int today = todayEpochDay();
        if (day <= 0 || day > today) day = today;
        ensureHawker(today);
        for (Village v : villages.values()) {
            repairCurrent(v);
            for (VillageBlueprints.ProjectDef d : defs(v)) {
                ProjectState ps = v.projects.computeIfAbsent(d.id, k -> new ProjectState());
                ps.stage = Math.max(0, Math.min(3, ps.stage));
                if (ps.progress == null) ps.progress = new LinkedHashMap<>();
            }
            if (v.board == null || v.board.length < 3)
                v.board = new int[]{v.x, v.y + VillageBlueprints.BOARD_DY, v.z + VillageBlueprints.BOARD_DZ};
            if (v.chronicle == null) v.chronicle = new LinkedList<>();
            if (v.createdDay <= 0) {
                v.createdDay = today;
                if (v.createdAt == null || v.createdAt.isEmpty()) v.createdAt = dayText(today);
            }
            if (v.day <= 0 || v.day > today) v.day = today;
            if (v.siege == null) v.siege = new SiegeState();
            v.siege.warning = false;
            v.siege.warningStart = 0;
            v.siege.warningTask = -1;
            if (v.siege.active) {
                World w = world(v);
                if (w != null) {
                    for (UUID u : v.siege.raiders) {
                        Entity e = w.getEntity(u);
                        if (e != null && e.isValid()) e.remove();
                    }
                }
                v.siege.active = false;
                v.siege.raiders.clear();
                v.siege.participants.clear();
            }
            if (v.siege.nextDay <= 0) v.siege.nextDay = today + everyDays();
            for (VillageCulture.GoodDef g : v.culture.goods()) v.stock.putIfAbsent(g.id, 0);
            ProjectState wonderPs = v.projects.get(defs(v).get(3).id);
            if (wonderPs != null && wonderPs.stage >= 3) v.discounted = true;
            World w = world(v);
            if (w != null && w.isChunkLoaded(v.x >> 4, v.z >> 4)) alignVillage(v);
        }
    }

    YamlConfiguration buildVillagesYaml() {
        YamlConfiguration y = new YamlConfiguration();
        y.set("format", 1);
        y.set("debug-offset", debugOffset);
        y.set("day", day);
        y.set("counter", counter);
        if (hawker != null) hawker.write(y, "hawker");
        List<Map<String, Object>> prs = new ArrayList<>();
        for (PendingReward r : pending.values()) prs.add(r.toMap());
        y.set("pending-rewards", prs);
        for (Village v : villages.values()) v.write(y, "villages." + v.id);
        return y;
    }

    YamlConfiguration buildPlayersYaml() {
        YamlConfiguration y = new YamlConfiguration();
        for (Map.Entry<UUID, PlayerVillageData> e : players.entrySet()) {
            e.getValue().write(y, "players." + e.getKey());
        }
        return y;
    }

    // ---------- 放置/场景 ----------
    Village place(Location loc, VillageCulture culture, String name, Player by) {
        if (!enabled()) throw new IllegalArgumentException("文化村庄未启用");
        if (store.broken()) throw new IllegalArgumentException("文化村庄数据文件损坏，已停写，请管理员检查");
        if (culture == null) throw new IllegalArgumentException("未知文化");
        if (loc == null || loc.getWorld() == null) throw new IllegalArgumentException("位置无效");
        World main = Bukkit.getWorlds().get(0);
        if (loc.getWorld() != main) throw new IllegalArgumentException("只能在主世界放置文化村庄");
        int ax = loc.getBlockX(), ay = loc.getBlockY(), az = loc.getBlockZ();
        if (ay - 2 < main.getMinHeight() || ay + VillageBlueprints.ENV_MAX_Y >= main.getMaxHeight())
            throw new IllegalArgumentException("这里太高或太低，放不下村庄");
        int minDist = Math.max(0, cfgInt("place.min-distance", 80));
        for (Village o : villages.values()) {
            if (!o.world.equals(main.getName())) continue;
            long dx = (long) ax - o.x, dz = (long) az - o.z;
            if (Math.abs(dx) <= 38 && Math.abs(dz) <= 49)
                throw new IllegalArgumentException("和「" + o.name + "」的保护区重叠");
            if (dx * dx + dz * dz < (long) minDist * minDist)
                throw new IllegalArgumentException("离「" + o.name + "」太近（至少 " + minDist + " 格）");
        }
        int today = todayEpochDay();
        Village v = new Village();
        v.id = nextId(culture);
        v.name = clampName(name, culture.defaultName);
        v.culture = culture;
        v.world = main.getName();
        v.x = ax;
        v.y = ay;
        v.z = az;
        v.createdDay = today;
        v.createdAt = dayText(today);
        v.day = today;
        v.discounted = false;
        for (VillageBlueprints.ProjectDef def : defs(v)) v.projects.put(def.id, new ProjectState());
        v.current = defs(v).get(0).id;
        v.board = new int[]{ax, ay + VillageBlueprints.BOARD_DY, az + VillageBlueprints.BOARD_DZ};
        for (VillageCulture.GoodDef g : culture.goods()) v.stock.put(g.id, 0);
        fillStockToDaily(v);
        v.siege = new SiegeState();
        v.siege.nextDay = today + everyDays();
        v.addChronicle("[" + v.createdAt + "] 村庄奠基（" + culture.displayName + "文化）");
        villages.put(v.id, v);
        prepareSite(v);
        store.markDirty();
        Bukkit.broadcast(Component.text("[文化村庄] 新的文化村庄「" + v.name + "」（" + culture.displayName + "文化）已建立，坐标 "
                + v.x + ", " + v.y + ", " + v.z, NamedTextColor.GOLD));
        return v;
    }

    private String nextId(VillageCulture c) {
        int max = 0;
        String prefix = c.id + "-";
        for (String id : villages.keySet()) {
            if (id.startsWith(prefix)) {
                try {
                    max = Math.max(max, Integer.parseInt(id.substring(prefix.length())));
                } catch (NumberFormatException ignored) {
                }
            }
        }
        int next = max + 1;
        counter = Math.max(counter, next + 1);
        return prefix + next;
    }

    private static String clampName(String name, String fallback) {
        String s = name == null ? "" : name.trim().replace("§", "");
        if (s.isEmpty()) s = fallback;
        if (s.codePointCount(0, s.length()) > 12) s = s.substring(0, s.offsetByCodePoints(0, 12)).trim();
        return s.isEmpty() ? fallback : s;
    }

    private void prepareSite(Village v) {
        World w = world(v);
        if (w == null) return;
        clearPlazaAir(w, v);
        paintPlaza(w, v);
        ensureBoard(v, w);
        ensureMarkers(v, w);
        v.elder = null;
        v.guards.clear();
        spawnElder(v, w);
        spawnGuards(v, w);
    }

    private static final int[][] MARKERS = {VillageBlueprints.MARK_SOUTH, VillageBlueprints.MARK_EAST, VillageBlueprints.MARK_WEST};

    private void ensureMarkers(Village v, World w) {
        for (int i = 0; i < MARKERS.length; i++) {
            int[] m = MARKERS[i];
            if (m == null || m.length < 3) continue;
            int x = v.x + m[0], z = v.z + m[2];
            Block base = w.getBlockAt(x, v.y, z);
            Material baseMat = i == 0 ? Material.STONE_BRICKS : Material.COBBLESTONE_WALL;
            if (base.getType().isAir()) base.setType(baseMat, false);
            Block top = w.getBlockAt(x, v.y + 1, z);
            if (top.getType().isAir()) top.setType(Material.LANTERN, false);
        }
    }

    private void clearMarkers(Village v, World w) {
        for (int i = 0; i < MARKERS.length; i++) {
            int[] m = MARKERS[i];
            if (m == null || m.length < 3) continue;
            int x = v.x + m[0], z = v.z + m[2];
            Material baseMat = i == 0 ? Material.STONE_BRICKS : Material.COBBLESTONE_WALL;
            Block base = w.getBlockAt(x, v.y, z);
            Block top = w.getBlockAt(x, v.y + 1, z);
            boolean topLantern = top.getType() == Material.LANTERN;
            if (base.getType() == baseMat && (topLantern || top.getType().isAir())) base.setType(Material.AIR, false);
            if (topLantern) top.setType(Material.AIR, false);
        }
    }

    private void clearPlazaAir(World w, Village v) {
        for (int x = v.x + VillageBlueprints.PLAZA_MIN_X; x <= v.x + VillageBlueprints.PLAZA_MAX_X; x++)
            for (int z = v.z + VillageBlueprints.PLAZA_MIN_Z; z <= v.z + VillageBlueprints.PLAZA_MAX_Z; z++)
                for (int y = v.y + 1; y <= v.y + VillageBlueprints.PLAZA_CLEAR_HEIGHT; y++) setAir(w, x, y, z);
    }

    private void paintPlaza(World w, Village v) {
        for (int rx = VillageBlueprints.PLAZA_MIN_X; rx <= VillageBlueprints.PLAZA_MAX_X; rx++) {
            for (int rz = VillageBlueprints.PLAZA_MIN_Z; rz <= VillageBlueprints.PLAZA_MAX_Z; rz++) {
                Material m = v.culture.plazaAt(rx, rz);
                Block b = w.getBlockAt(v.x + rx, v.y, v.z + rz);
                if (b.getType() != m) b.setType(m, false);
            }
        }
    }

    private void clearPlotAir(World w, Village v, VillageBlueprints.Plot plot) {
        for (int x = v.x + plot.minX; x <= v.x + plot.maxX(); x++)
            for (int z = v.z + plot.minZ; z <= v.z + plot.maxZ(); z++)
                for (int y = v.y + 1; y <= v.y + plot.maxHeight; y++) setAir(w, x, y, z);
    }

    private static void setAir(World w, int x, int y, int z) {
        Block b = w.getBlockAt(x, y, z);
        Material t = b.getType();
        if (!t.isAir()) b.setType(Material.AIR, false);
    }

    private static String clip(String s, int max) {
        if (s == null) return "";
        return s.length() <= max ? s : s.substring(0, max);
    }

    private List<String> boardLines(Village v) {
        return List.of(clip(v.name, 15), clip(v.culture.displayName + "文化", 15), "右键查看", clip(currentProjectLine(v), 15));
    }

    private void ensureBoard(Village v, World w) {
        if (v.board == null || v.board.length < 3)
            v.board = new int[]{v.x, v.y + VillageBlueprints.BOARD_DY, v.z + VillageBlueprints.BOARD_DZ};
        Block b = w.getBlockAt(v.board[0], v.board[1], v.board[2]);
        if (!(b.getState() instanceof Sign)) {
            if (b.getType() != Material.OAK_SIGN) b.setType(Material.OAK_SIGN, false);
        }
        if (b.getState() instanceof Sign sign) {
            List<String> lines = boardLines(v);
            SignSide front = sign.getSide(Side.FRONT);
            for (int i = 0; i < 4; i++) front.line(i, Component.text(lines.get(i)));
            sign.setWaxed(true);
            sign.setEditable(false);
            sign.update(false, false);
        }
    }

    void updateBoard(Village v) {
        World w = world(v);
        if (w == null || v.board == null || v.board.length < 3) return;
        if (!w.isChunkLoaded(v.board[0] >> 4, v.board[2] >> 4)) return;
        ensureBoard(v, w);
    }

    private void spawnElder(Village v, World w) {
        try {
            Location loc = new Location(w, v.x + VillageBlueprints.ELDER_DX, v.y + 1.0, v.z + VillageBlueprints.ELDER_DZ, 180f, 0f);
            Entity ent = w.spawnEntity(loc, EntityType.VILLAGER, CreatureSpawnEvent.SpawnReason.CUSTOM);
            if (!(ent instanceof Villager villager)) {
                if (ent != null) ent.remove();
                return;
            }
            villager.setVillagerType(Villager.Type.PLAINS);
            villager.setProfession(Villager.Profession.CARTOGRAPHER);
            villager.setAI(false);
            villager.setInvulnerable(true);
            villager.setSilent(true);
            villager.setPersistent(true);
            villager.setRemoveWhenFarAway(false);
            villager.setCanPickupItems(false);
            villager.setCollidable(true);
            villager.customName(Component.text(v.name + "村长", NamedTextColor.GOLD).decoration(TextDecoration.ITALIC, false));
            villager.setCustomNameVisible(true);
            var pdc = villager.getPersistentDataContainer();
            pdc.set(keyVillageId, PersistentDataType.STRING, v.id);
            pdc.set(keyRole, PersistentDataType.STRING, "elder");
            v.elder = villager.getUniqueId();
        } catch (RuntimeException ex) {
            plugin.getLogger().warning("生成村庄村长失败：" + ex);
        }
    }

    private void spawnGuards(Village v, World w) {
        int want = guardCount();
        for (int i = 0; i < want; i++) spawnOneGuard(v, w, i);
    }

    private void spawnOneGuard(Village v, World w, int index) {
        try {
            double[] off = VillageBlueprints.GUARD_OFFSETS[Math.floorMod(index, VillageBlueprints.GUARD_OFFSETS.length)];
            Location loc = new Location(w, v.x + off[0], v.y + 1.0, v.z + off[1], 180f, 0f);
            Entity ent = w.spawnEntity(loc, EntityType.IRON_GOLEM, CreatureSpawnEvent.SpawnReason.CUSTOM);
            if (!(ent instanceof IronGolem g)) {
                if (ent != null) ent.remove();
                return;
            }
            g.setPlayerCreated(true);
            g.setPersistent(true);
            g.setRemoveWhenFarAway(false);
            g.customName(Component.text("守村铁傀儡", NamedTextColor.GOLD).decoration(TextDecoration.ITALIC, false));
            g.setCustomNameVisible(true);
            var pdc = g.getPersistentDataContainer();
            pdc.set(keyVillageId, PersistentDataType.STRING, v.id);
            pdc.set(keyRole, PersistentDataType.STRING, "guard");
            v.guards.add(g.getUniqueId());
        } catch (RuntimeException ex) {
            plugin.getLogger().warning("生成村庄守卫失败：" + ex);
        }
    }

    void alignVillage(Village v) {
        World w = world(v);
        if (w == null) return;
        if (!w.isChunkLoaded(v.x >> 4, v.z >> 4)) return;
        ensureBoard(v, w);
        boolean loaded = guardiansLoaded(v, w);
        Entity el = v.elder == null ? null : w.getEntity(v.elder);
        boolean elderOk = el instanceof Villager && el.isValid() && !el.isDead()
                && "elder".equals(roleOf(el)) && v.id.equals(villageIdOf(el));
        if (!elderOk) {
            // 记录里的村长不在已加载区块时 getEntity 为 null，不能当成死亡，等区块加载后再判断
            if (!(el == null && v.elder != null && !loaded)) {
                if (el != null && el.isValid() && !el.isDead()) el.remove();
                spawnElder(v, w);
            }
        }
        v.guards.removeIf(u -> {
            Entity e = w.getEntity(u);
            if (e == null) return loaded; // 区块未加载时 getEntity 为 null，别当成守卫已死而重复生成
            return !e.isValid() || e.isDead() || !(e instanceof IronGolem);
        });
        if (!(v.siege != null && (v.siege.active || v.siege.warning))) {
            int want = guardCount();
            int idx = v.guards.size();
            int attempts = 0;
            while (v.guards.size() < want && attempts++ < want + 2) spawnOneGuard(v, w, idx++);
        }
    }

    /** 村庄保护范围覆盖的区块都已加载时，getEntity 返回 null 才能确定实体真的没了 */
    private static boolean guardiansLoaded(Village v, World w) {
        int minCx = (v.x + VillageBlueprints.ENV_MIN_X) >> 4, maxCx = (v.x + VillageBlueprints.ENV_MAX_X) >> 4;
        int minCz = (v.z + VillageBlueprints.ENV_MIN_Z) >> 4, maxCz = (v.z + VillageBlueprints.ENV_MAX_Z) >> 4;
        for (int cx = minCx; cx <= maxCx; cx++) {
            for (int cz = minCz; cz <= maxCz; cz++) {
                if (!w.isChunkLoaded(cx, cz)) return false;
            }
        }
        return true;
    }

    /** 区块加载/开服时清理删除或重置后遗留的孤儿、重复村长和守卫。 */
    void pruneLoadedGuardians(Collection<Entity> entities) {
        for (Entity e : entities) pruneGuardian(e);
    }

    private void pruneLoadedGuardians() {
        for (World w : Bukkit.getWorlds()) {
            for (Villager el : w.getEntitiesByClass(Villager.class)) pruneGuardian(el);
            for (IronGolem g : w.getEntitiesByClass(IronGolem.class)) pruneGuardian(g);
        }
    }

    private void pruneGuardian(Entity e) {
        if (!e.isValid() || e.isDead() || validGuardian(e)) return;
        e.remove();
    }

    private boolean validGuardian(Entity e) {
        String role = roleOf(e);
        if (!"elder".equals(role) && !"guard".equals(role)) return true;
        Village v = villageOfEntity(e);
        if (v == null) return false;
        UUID id = e.getUniqueId();
        return "elder".equals(role) ? id.equals(v.elder) : v.guards.contains(id);
    }

    private void clearVillageEntities(Village v) {
        World w = world(v);
        if (w == null) {
            v.elder = null;
            v.guards.clear();
            return;
        }
        if (v.elder != null) {
            Entity e = w.getEntity(v.elder);
            if (e != null) e.remove();
            v.elder = null;
        }
        for (UUID u : new ArrayList<>(v.guards)) {
            Entity e = w.getEntity(u);
            if (e != null) e.remove();
        }
        v.guards.clear();
        if (w.isChunkLoaded(v.x >> 4, v.z >> 4)) {
            Location c = new Location(w, v.x + 0.5, v.y + 1.0, v.z + 0.5);
            for (Entity e : w.getNearbyEntities(c, 80, 80, 80)) {
                if (e instanceof Player) continue;
                if (v.id.equals(villageIdOf(e))) e.remove();
            }
        }
        cancelWarning(v);
    }

    void cancelWarning(Village v) {
        if (v.siege == null) return;
        if (v.siege.warningTask != -1) {
            try {
                Bukkit.getScheduler().cancelTask(v.siege.warningTask);
            } catch (RuntimeException ignored) {
            }
            v.siege.warningTask = -1;
        }
        v.siege.warning = false;
    }

    private void clearVillageBlocks(Village v) {
        World w = world(v);
        if (w == null) return;
        clearPlazaAir(w, v);
        for (VillageBlueprints.Plot plot : VillageBlueprints.Plot.values()) clearPlotAir(w, v, plot);
        clearMarkers(v, w);
    }

    void remove(String id) {
        Village v = village(id);
        if (v == null) return;
        clearVillageEntities(v);
        clearVillageBlocks(v);
        villages.remove(v.id);
        for (PlayerVillageData d : players.values()) d.villages.remove(v.id);
        String suffix = "|" + v.id;
        attackCooldown.keySet().removeIf(k -> k.endsWith(suffix));
        store.markDirty();
    }

    void removeAll() {
        for (Village v : new ArrayList<>(villages.values())) {
            clearVillageEntities(v);
            clearVillageBlocks(v);
        }
        if (trades != null) trades.reset();
        villages.clear();
        players.clear();
        pending.clear();
        attackCooldown.clear();
        debugOffset = 0;
        counter = 1;
        hawker = null;
        day = todayEpochDay();
        initHawker(day);
        store.saveNow();
    }

    void reset(String id) {
        Village v = village(id);
        if (v == null) return;
        clearVillageEntities(v);
        clearVillageBlocks(v);
        for (ProjectState ps : v.projects.values()) {
            ps.stage = 0;
            ps.progress.clear();
        }
        v.current = defs(v).get(0).id;
        v.votes.clear();
        v.discounted = false;
        v.chronicle.clear();
        int today = todayEpochDay();
        v.day = today;
        v.createdDay = today;
        v.createdAt = dayText(today);
        v.stock.clear();
        for (VillageCulture.GoodDef g : v.culture.goods()) v.stock.put(g.id, 0);
        fillStockToDaily(v);
        v.siege = new SiegeState();
        v.siege.nextDay = today + everyDays();
        v.addChronicle("[" + v.createdAt + "] 村庄奠基（" + v.culture.displayName + "文化）");
        for (PlayerVillageData d : players.values()) d.villages.remove(v.id);
        String suffix = "|" + v.id;
        attackCooldown.keySet().removeIf(k -> k.endsWith(suffix));
        prepareSite(v);
        store.markDirty();
    }

    void repair(String id) {
        Village v = village(id);
        if (v == null) return;
        World w = world(v);
        if (w == null) return;
        clearPlazaAir(w, v);
        paintPlaza(w, v);
        ensureBoard(v, w);
        ensureMarkers(v, w);
        List<VillageBlueprints.ProjectDef> list = defs(v);
        for (int i = 0; i < list.size(); i++) {
            VillageBlueprints.ProjectDef def = list.get(i);
            ProjectState ps = v.projects.get(def.id);
            int stage = ps == null ? 0 : ps.stage;
            if (stage > 0) buildAndFlush(v, def, stage);
            else clearPlotAir(w, v, def.plot());
        }
        alignVillage(v);
        store.markDirty();
    }

    // ---------- 建造/阶段 ----------
    private boolean buildAndFlush(Village v, VillageBlueprints.ProjectDef def, int stage) {
        World w = world(v);
        if (w == null) return false;
        try {
            VillageBuildKit kit = VillageBlueprints.generate(v.culture, def.plotIndex, stage);
            kit.flush(w, v.x + def.plot().minX, v.y, v.z + def.plot().minZ);
            return true;
        } catch (UnsupportedOperationException ex) {
            plugin.getLogger().warning("文化村庄建筑未实现：" + v.culture.id + " " + def.id + " 阶段 " + stage);
            return false;
        } catch (RuntimeException ex) {
            plugin.getLogger().warning("生成文化村庄建筑失败：" + v.culture.id + " " + def.id + " 阶段 " + stage + "：" + ex);
            return false;
        }
    }

    // ---------- 捐赠 ----------
    boolean inDonateRange(Player p, Village v) {
        if (p == null || v == null) return false;
        World w = world(v);
        if (w == null || p.getWorld() != w) return false;
        Location l = p.getLocation();
        double dx = l.getX() - (v.x + 0.5), dy = l.getY() - (v.y + 1.0), dz = l.getZ() - (v.z + 0.5);
        int r = donateRadius();
        return dx * dx + dy * dy + dz * dz <= (double) r * r;
    }

    int countInInventory(Player p, Material mat) {
        int n = 0;
        for (ItemStack s : p.getInventory().getContents()) {
            if (s != null && s.getType() == mat) n += s.getAmount();
        }
        return n;
    }

    void removeFromInventory(Player p, Material mat, int amount) {
        int left = amount;
        ItemStack[] c = p.getInventory().getContents();
        for (int i = 0; i < c.length && left > 0; i++) {
            ItemStack s = c[i];
            if (s == null || s.getType() != mat) continue;
            int take = Math.min(left, s.getAmount());
            left -= take;
            if (take >= s.getAmount()) {
                p.getInventory().setItem(i, null);
            } else {
                ItemStack n = s.clone();
                n.setAmount(s.getAmount() - take);
                p.getInventory().setItem(i, n);
            }
        }
    }

    private void addDonateRep(Village v, PlayerVillage pv, long before, long after) {
        int per = Math.max(1, cfgInt("donate.items-per-rep", 4));
        int delta = (int) (after / per - before / per);
        if (delta <= 0) return;
        int cap = Math.max(0, cfgInt("donate.rep-daily-cap", 40));
        int gain = Math.min(delta, Math.max(0, cap - pv.donateRepToday));
        if (gain <= 0) return;
        pv.donateRepToday += gain;
        int max = Math.max(1, cfgInt("reputation.max", 9999));
        pv.rep = Math.max(0, Math.min(max, pv.rep + gain));
    }

    int donate(Player p, Village v, Material mat, int want, boolean whole, InventoryClickEvent ctx) {
        if (p == null || v == null || mat == null || mat.isAir()) return 0;
        if (!enabled() || store.broken()) return 0;
        if (!inDonateRange(p, v)) {
            JiangHu.msg(p, "&e离村庄太远，走近 " + donateRadius() + " 格内再捐赠");
            return 0;
        }
        VillageBlueprints.ProjectDef def = currentDef(v);
        if (def == null) {
            JiangHu.msg(p, "&e这座村庄已经全部建成");
            return 0;
        }
        ProjectState ps = v.projects.computeIfAbsent(def.id, k -> new ProjectState());
        if (ps.stage >= 3) return 0;
        int stageNow = ps.stage;
        LinkedHashMap<Material, Integer> req = def.req(stageNow + 1);
        Integer need = req.get(mat);
        if (need == null) {
            JiangHu.msg(p, "&e当前阶段不需要" + VillageGui.label(mat));
            return 0;
        }
        int have = ps.progress.getOrDefault(mat, 0);
        int remaining = need - have;
        if (remaining <= 0) {
            JiangHu.msg(p, "&a" + VillageGui.label(mat) + "已经捐够了");
            return 0;
        }
        int avail;
        if (ctx != null) {
            ItemStack cur = ctx.getCurrentItem();
            avail = cur != null && cur.getType() == mat ? cur.getAmount() : 0;
        } else {
            avail = countInInventory(p, mat);
        }
        if (avail <= 0) return 0;
        int take;
        if (ctx != null) {
            take = Math.min(remaining, whole ? avail : 1);
        } else {
            take = Math.min(remaining, Math.max(1, Math.min(want, avail)));
        }
        if (take <= 0) return 0;
        if (ctx != null) {
            Inventory inv = ctx.getClickedInventory();
            ItemStack cur = ctx.getCurrentItem();
            if (inv == null || cur == null) return 0;
            // raw slot 的下半格按「主背包 0..26、快捷栏 27..35」排列，玩家背包索引是「快捷栏 0..8、主背包 9..35」
            int topSize = ctx.getView().getTopInventory().getSize();
            int local = ctx.getRawSlot() - topSize;
            int invSlot = local < 27 ? local + 9 : local - 27;
            if (cur.getAmount() <= take) {
                inv.setItem(invSlot, null);
            } else {
                ItemStack left = cur.clone();
                left.setAmount(cur.getAmount() - take);
                inv.setItem(invSlot, left);
            }
        } else {
            removeFromInventory(p, mat, take);
        }
        int after = have + take;
        ps.progress.put(mat, after);
        PlayerVillage pv = ensurePv(v, p.getUniqueId(), p.getName());
        ensureDaily(pv);
        long contribBefore = pv.contrib;
        pv.contrib += take;
        addDonateRep(v, pv, contribBefore, pv.contrib);
        store.markDirty();
        checkComplete(v, def);
        return take;
    }

    int fillAll(Player p, Village v) {
        if (p == null || v == null) return 0;
        if (!enabled() || store.broken()) return 0;
        if (!inDonateRange(p, v)) {
            JiangHu.msg(p, "&e离村庄太远，走近 " + donateRadius() + " 格内再捐赠");
            return 0;
        }
        VillageBlueprints.ProjectDef def = currentDef(v);
        if (def == null) {
            JiangHu.msg(p, "&e这座村庄已经全部建成");
            return 0;
        }
        ProjectState ps = v.projects.computeIfAbsent(def.id, k -> new ProjectState());
        if (ps.stage >= 3) return 0;
        int stageBefore = ps.stage;
        LinkedHashMap<Material, Integer> req = def.req(stageBefore + 1);
        int total = 0;
        for (Map.Entry<Material, Integer> e : req.entrySet()) {
            Material mat = e.getKey();
            int rem = e.getValue() - ps.progress.getOrDefault(mat, 0);
            if (rem <= 0) continue;
            int avail = countInInventory(p, mat);
            if (avail <= 0) continue;
            total += donate(p, v, mat, rem, true, null);
            if (ps.stage != stageBefore || !def.id.equals(v.current)) break;
        }
        if (total <= 0) JiangHu.msg(p, "&e背包里没有当前阶段需要的材料");
        else JiangHu.msg(p, "&a已捐 " + total + " 件材料");
        return total;
    }

    void checkComplete(Village v, VillageBlueprints.ProjectDef def) {
        if (v == null || def == null) return;
        ProjectState ps = v.projects.get(def.id);
        if (ps == null || ps.stage >= 3) return;
        for (Map.Entry<Material, Integer> e : def.req(ps.stage + 1).entrySet()) {
            if (ps.progress.getOrDefault(e.getKey(), 0) < e.getValue()) return;
        }
        completeStage(v, def);
    }

    void completeStage(Village v, VillageBlueprints.ProjectDef def) {
        if (v == null || def == null) return;
        ProjectState ps = v.projects.computeIfAbsent(def.id, k -> new ProjectState());
        if (ps.stage >= 3) return;
        ps.stage++;
        ps.progress.clear();
        int stage = ps.stage;
        buildAndFlush(v, def, stage);
        String stageName = def.stageName(stage);
        World w = world(v);
        if (w != null) {
            VillageBlueprints.Plot plot = def.plot();
            Location c = new Location(w, v.x + plot.minX + plot.size / 2.0, v.y + 6.0, v.z + plot.minZ + plot.size / 2.0);
            w.spawnParticle(Particle.DUST, c, 28, 3.0, 2.0, 3.0, 0.0,
                    new Particle.DustOptions(Color.fromRGB(v.culture.dustColor), 1.3f));
            for (Player p : w.getPlayers()) {
                if (p.getLocation().distanceSquared(c) <= 64.0 * 64.0)
                    p.playSound(p.getLocation(), Sound.UI_TOAST_CHALLENGE_COMPLETE, 1f, 1f);
            }
        }
        String text = "「" + v.name + "」的「" + def.name + "」完成第 " + stage + " 阶段「" + stageName + "」！";
        if (stage == 3) text += "已全部建成！";
        v.addChronicle("[" + dayText(todayEpochDay()) + "] 「" + def.name + "」完成第 " + stage + " 阶段「" + stageName + "」");
        if (def.wonder && stage == 3) {
            boolean was = v.discounted;
            v.discounted = true;
            int bonus = Math.max(0, cfgInt("trade.wonder-stock-bonus", 2));
            int ds = dailyStock(v);
            for (VillageCulture.GoodDef g : v.culture.goods()) {
                int cur = v.stock.getOrDefault(g.id, Math.max(0, cfgInt("trade.base-stock", 6)));
                v.stock.put(g.id, Math.min(ds, cur + bonus));
            }
            int zhe = (int) Math.round(cfgDouble("trade.wonder-discount", 0.9) * 10);
            if (!was) text += "奇观「" + def.name + "」落成！" + v.name + " 的特产永久 " + zhe + " 折，每日库存 +" + bonus;
        }
        Bukkit.broadcast(Component.text("[文化村庄] " + text, NamedTextColor.GOLD));
        updateBoard(v);
        if (stage == 3 && def.id.equals(v.current)) {
            if (def.wonder) {
                v.current = "done";
            } else {
                settleVotes(v);
            }
        }
        store.markDirty();
    }

    int votesFor(Village v, String projectId) {
        int n = 0;
        if (v == null || projectId == null) return 0;
        for (String s : v.votes.values()) if (projectId.equals(s)) n++;
        return n;
    }

    String myVote(Village v, UUID uuid) {
        return v == null || uuid == null ? null : v.votes.get(uuid);
    }

    void settleVotes(Village v) {
        if (v == null) return;
        List<VillageBlueprints.ProjectDef> candidates = new ArrayList<>();
        VillageBlueprints.ProjectDef wonder = null;
        for (VillageBlueprints.ProjectDef d : defs(v)) {
            if (d.id.equals(v.current)) continue;
            ProjectState ps = v.projects.get(d.id);
            if (ps != null && ps.stage >= 3) continue;
            if (d.wonder) {
                if (wonder == null) wonder = d;
                continue;
            }
            candidates.add(d);
        }
        String pick;
        if (candidates.isEmpty()) {
            pick = wonder != null ? wonder.id : "done";
        } else if (candidates.size() == 1) {
            pick = candidates.get(0).id;
        } else {
            VillageBlueprints.ProjectDef best = candidates.get(0);
            int bestVotes = votesFor(v, best.id);
            for (int i = 1; i < candidates.size(); i++) {
                int n = votesFor(v, candidates.get(i).id);
                if (n > bestVotes) {
                    bestVotes = n;
                    best = candidates.get(i);
                }
            }
            pick = best.id;
        }
        v.votes.clear();
        v.current = pick;
        VillageBlueprints.ProjectDef nd = projectDef(v, pick);
        if (nd != null) {
            Bukkit.broadcast(Component.text("[文化村庄] 「" + v.name + "」下一个项目：" + nd.name, NamedTextColor.GOLD));
            v.addChronicle("[" + dayText(todayEpochDay()) + "] 下一个项目定为「" + nd.name + "」");
            updateBoard(v);
        }
        store.markDirty();
    }

    int advance(Village v, int stages) {
        if (v == null || "done".equals(v.current)) return 0;
        int done = 0;
        int times = Math.max(1, stages);
        for (int i = 0; i < times; i++) {
            VillageBlueprints.ProjectDef def = currentDef(v);
            if (def == null) break;
            ProjectState ps = v.projects.computeIfAbsent(def.id, k -> new ProjectState());
            if (ps.stage >= 3) break;
            for (Map.Entry<Material, Integer> e : def.req(ps.stage + 1).entrySet()) ps.progress.put(e.getKey(), e.getValue());
            completeStage(v, def);
            done++;
            if ("done".equals(v.current)) break;
        }
        if (done > 0) store.markDirty();
        return done;
    }

    List<VillageBlueprints.ProjectDef> voteCandidates(Village v) {
        List<VillageBlueprints.ProjectDef> l = new ArrayList<>();
        if (v == null) return l;
        for (VillageBlueprints.ProjectDef d : defs(v)) {
            if (d.wonder || d.id.equals(v.current)) continue;
            ProjectState ps = v.projects.get(d.id);
            if (ps != null && ps.stage >= 3) continue;
            l.add(d);
        }
        return l;
    }

    String voteLockLine(Village v, UUID uuid) {
        int vt = voteTier();
        int rep = repOf(v, uuid);
        if (tierOfRep(rep).index >= vt) return null;
        int need = tiers()[vt];
        return "声望达到「" + RepTier.of(vt).label + "」后可投票（还差 " + Math.max(0, need - rep) + " 声望）";
    }

    boolean castVote(Player p, Village v, String projectId) {
        if (p == null || v == null) return false;
        if (!enabled() || store.broken()) return false;
        ensurePv(v, p.getUniqueId(), p.getName());
        String lock = voteLockLine(v, p.getUniqueId());
        if (lock != null) {
            JiangHu.msg(p, "&e" + lock);
            return false;
        }
        VillageBlueprints.ProjectDef def = projectDef(v, projectId);
        if (def == null || def.wonder) {
            JiangHu.msg(p, "&c不能给这个项目投票");
            return false;
        }
        ProjectState ps = v.projects.get(def.id);
        if (ps != null && ps.stage >= 3) {
            JiangHu.msg(p, "&c这个项目已经建成");
            return false;
        }
        if (def.id.equals(v.current)) {
            JiangHu.msg(p, "&c这是当前项目，不用投票");
            return false;
        }
        String prev = v.votes.put(p.getUniqueId(), def.id);
        store.markDirty();
        if (def.id.equals(prev)) JiangHu.msg(p, "&a你已经投给「" + def.name + "」");
        else if (prev == null) JiangHu.msg(p, "&a已投票给「" + def.name + "」");
        else JiangHu.msg(p, "&a已改投「" + def.name + "」");
        return true;
    }

    // ---------- 发现/攻击/传送 ----------
    void tryDiscoverNear(Player p, Village v) {
        if (p == null || v == null || isDiscovered(v, p.getUniqueId())) return;
        double r = discoverRadius();
        tryDiscoverNear(p, v, p.getWorld(), p.getX(), p.getY(), p.getZ(), r * r);
    }

    private void tryDiscoverNear(Player p, Village v, World pw, double px, double py, double pz, double r2) {
        if (isDiscovered(v, p.getUniqueId())) return;
        World w = world(v);
        if (w == null || pw != w) return;
        double dx = px - (v.x + 0.5), dy = py - (v.y + 1.0), dz = pz - (v.z + 0.5);
        if (dx * dx + dy * dy + dz * dz > r2) return;
        discoverNow(p, v);
    }

    void discoverNow(Player p, Village v) {
        PlayerVillage pv = ensurePv(v, p.getUniqueId(), p.getName());
        if (pv.discovered) return;
        pv.discovered = true;
        int gain = Math.max(0, cfgInt("discover-rep", 5));
        int max = Math.max(1, cfgInt("reputation.max", 9999));
        pv.rep = Math.max(0, Math.min(max, pv.rep + gain));
        store.markDirty();
        JiangHu.msg(p, "&6发现了文化村庄「" + v.name + "」（" + v.culture.displayName + "文化）！在主菜单 → 文化村庄 里查看与传送。");
        p.playSound(p.getLocation(), Sound.ENTITY_EXPERIENCE_ORB_PICKUP, 1f, 1f);
    }

    void attackPenalty(Village v, Player p) {
        if (v == null || p == null) return;
        if (AdminMode.active(p)) return;
        int cooldown = Math.max(0, cfgInt("attack-penalty.cooldown-seconds", 30));
        String key = p.getUniqueId() + "|" + v.id;
        long now = System.currentTimeMillis();
        Long last = attackCooldown.get(key);
        if (last != null && now - last < cooldown * 1000L) return;
        attackCooldown.put(key, now);
        int pen = Math.max(0, cfgInt("attack-penalty.rep", 15));
        addRep(v, p.getUniqueId(), p.getName(), -pen, "attack");
        JiangHu.msg(p, "&c不要攻击村长！声望 -" + pen);
    }

    boolean canAccess(Player p, Village v) {
        if (p == null || v == null) return false;
        return AdminMode.active(p) || isDiscovered(v, p.getUniqueId());
    }

    void teleport(Player p, Village v) {
        if (p == null) return;
        if (v == null) {
            JiangHu.msg(p, "&c找不到这个村庄");
            return;
        }
        if (!enabled() || store.broken()) {
            JiangHu.msg(p, "&c文化村庄暂不可用");
            return;
        }
        tryDiscoverNear(p, v);
        if (!canAccess(p, v)) {
            JiangHu.msg(p, "&e还没发现这个村庄，先走近 " + discoverRadius() + " 格内");
            return;
        }
        World w = world(v);
        if (w == null) {
            JiangHu.msg(p, "&c这个村庄所在地图未加载");
            return;
        }
        if (!plugin.tpReady(p)) return;
        Location dest = new Location(w, v.x + VillageBlueprints.ARRIVAL_DX, v.y + 1.0, v.z + VillageBlueprints.ARRIVAL_DZ, 180f, 0f);
        if (p.teleport(dest, PlayerTeleportEvent.TeleportCause.PLUGIN)) {
            plugin.tpMark(p);
            p.playSound(p.getLocation(), Sound.ENTITY_ENDERMAN_TELEPORT, 1f, 1f);
        }
    }

    // ---------- tick 与跨日 ----------
    private void tick() {
        try {
            if (!enabled() || store.broken()) return;
            tickCount++;
            int today = todayEpochDay();
            if (day <= 0) day = today;
            if (today > day) {
                rolloverTo(today);
                store.markDirty();
            }
            for (Player p : Bukkit.getOnlinePlayers()) {
                touchPlayer(p.getUniqueId(), p.getName());
            }
            if (!villages.isEmpty()) {
                double r = discoverRadius(), r2 = r * r;
                for (Player p : Bukkit.getOnlinePlayers()) {
                    World pw = p.getWorld();
                    double px = p.getX(), py = p.getY(), pz = p.getZ();
                    for (Village v : villages.values()) {
                        tryDiscoverNear(p, v, pw, px, py, pz, r2);
                    }
                }
            }
            if (tickCount % 60 == 0 && !attackCooldown.isEmpty()) {
                long nowMs = System.currentTimeMillis();
                long keepMs = Math.max(0, cfgInt("attack-penalty.cooldown-seconds", 30)) * 1000L;
                attackCooldown.values().removeIf(t -> nowMs - t > keepMs);
            }
            if (quests != null) quests.tick();
            if (siege != null) siege.tick(tickCount);
            if (tickCount % 30 == 0) {
                for (Village v : villages.values()) alignVillage(v);
                if (trades != null) trades.retryPending();
            }
        } catch (RuntimeException ex) {
            plugin.getLogger().warning("文化村庄定时任务出错：" + ex);
        }
    }

    private void rolloverTo(int target) {
        if (target <= day) return;
        if (target - day > 36500) day = target - 36500;
        int rotate = Math.max(1, cfgInt("hawker.rotate-days", 3));
        for (int d = day + 1; d <= target; d++) {
            day = d;
            for (Village v : villages.values()) {
                v.day = d;
                fillStockToDaily(v);
            }
            ensureHawker(d);
            boolean rotated = false;
            int guard = 0;
            while (d >= hawker.endDay && guard++ < 5000) {
                hawker.cycle++;
                hawker.culture = nextCultureId(hawker.culture);
                hawker.startDay = hawker.endDay;
                hawker.endDay = hawker.startDay + rotate;
                fillHawkerStock(hawker);
                rotated = true;
            }
            if (rotated) resetHawkerLimits();
            for (PlayerVillageData pd : players.values()) {
                for (PlayerVillage pv : pd.villages.values()) {
                    if (pv.dailyDay != d) {
                        pv.dailyDay = d;
                        pv.donateRepToday = 0;
                        pv.tradeRepToday = 0;
                        pv.offersDay = d;
                        pv.questDay = d;
                        pv.questTemplates.clear();
                    }
                }
            }
        }
        day = target;
    }

    void rollover(int days) {
        int n = Math.max(1, Math.min(3650, days));
        int target = todayEpochDay() + n;
        debugOffset += n;
        if (day <= 0) day = target - n;
        rolloverTo(target);
        store.markDirty();
    }

    // ---------- 保护/交互辅助 ----------
    boolean protects(World w, int x, int y, int z) {
        if (w == null) return false;
        for (Village v : villages.values()) {
            if (!v.world.equals(w.getName())) continue;
            if (VillageBlueprints.protectsRelative(x - v.x, y - v.y, z - v.z)) return true;
        }
        return false;
    }

    boolean protects(Location loc) {
        return loc != null && protects(loc.getWorld(), loc.getBlockX(), loc.getBlockY(), loc.getBlockZ());
    }

    Village boardAt(World w, int x, int y, int z) {
        if (w == null) return null;
        for (Village v : villages.values()) {
            if (!v.world.equals(w.getName()) || v.board == null || v.board.length < 3) continue;
            if (v.board[0] == x && v.board[1] == y && v.board[2] == z) return v;
        }
        return null;
    }

    String villageIdOf(Entity e) {
        if (e == null) return null;
        return e.getPersistentDataContainer().get(keyVillageId, PersistentDataType.STRING);
    }

    String roleOf(Entity e) {
        if (e == null) return null;
        return e.getPersistentDataContainer().get(keyRole, PersistentDataType.STRING);
    }

    Village villageOfEntity(Entity e) {
        return village(villageIdOf(e));
    }

    // ---------- UI 路由 ----------
    boolean useDialog(Player p) {
        return plugin.dialogMenus() != null && plugin.dialogMenus().supported(p);
    }

    void openHome(Player p) {
        if (p == null || !checkUsable(p)) return;
        if (useDialog(p)) dialogs.openHome(p);
        else gui.openHome(p);
    }

    void openCultures(Player p) {
        if (p == null || !checkUsable(p)) return;
        if (useDialog(p)) dialogs.openCultures(p);
        else gui.openCultures(p);
    }

    void openCulture(Player p, VillageCulture c) {
        if (p == null || c == null || !checkUsable(p)) return;
        if (useDialog(p)) dialogs.openCulture(p, c);
        else gui.openCulture(p, c);
    }

    void openVillages(Player p) {
        if (p == null || !checkUsable(p)) return;
        if (useDialog(p)) dialogs.openVillages(p);
        else gui.openVillages(p);
    }

    void openVillage(Player p, String id) {
        if (p == null || !checkUsable(p)) return;
        Village v = village(id);
        if (v == null) {
            JiangHu.msg(p, "&c找不到这个村庄");
            return;
        }
        tryDiscoverNear(p, v);
        if (!canAccess(p, v)) {
            JiangHu.msg(p, "&e还没发现这个村庄，先走近 " + discoverRadius() + " 格内");
            return;
        }
        if (useDialog(p)) dialogs.openVillage(p, v);
        else gui.openVillage(p, v.id);
    }

    void openVillage(Player p, Village v) {
        if (v != null) openVillage(p, v.id);
    }

    void openDonate(Player p, String id) {
        if (p == null || !checkUsable(p)) return;
        Village v = village(id);
        if (v == null) {
            JiangHu.msg(p, "&c找不到这个村庄");
            return;
        }
        if (!inDonateRange(p, v)) {
            JiangHu.msg(p, "&e离村庄太远，走近 " + donateRadius() + " 格内再捐赠");
            return;
        }
        gui.openDonate(p, v.id);
    }

    void openVote(Player p, String id) {
        if (p == null || !checkUsable(p)) return;
        Village v = village(id);
        if (v == null) {
            JiangHu.msg(p, "&c找不到这个村庄");
            return;
        }
        gui.openVote(p, v.id);
    }

    void openChronicle(Player p, String id) {
        if (p == null || !checkUsable(p)) return;
        Village v = village(id);
        if (v == null) return;
        if (useDialog(p)) dialogs.openChronicle(p, v);
        else gui.openChronicle(p, v.id);
    }

    void openQuests(Player p, String id) {
        if (p == null || !checkUsable(p)) return;
        Village v = village(id);
        if (v == null) {
            JiangHu.msg(p, "&c找不到这个村庄");
            return;
        }
        tryDiscoverNear(p, v);
        if (!canAccess(p, v)) {
            JiangHu.msg(p, "&e还没发现这个村庄，先走近 " + discoverRadius() + " 格内");
            return;
        }
        if (quests != null) quests.expireCheckFor(p.getUniqueId(), v);
        gui.openQuests(p, v.id);
    }

    void openShop(Player p, String id) {
        if (p == null || !checkUsable(p)) return;
        Village v = village(id);
        if (v == null) {
            JiangHu.msg(p, "&c找不到这个村庄");
            return;
        }
        tryDiscoverNear(p, v);
        if (!canAccess(p, v)) {
            JiangHu.msg(p, "&e还没发现这个村庄，先走近 " + discoverRadius() + " 格内");
            return;
        }
        gui.openShop(p, v.id);
    }

    void openSell(Player p, String id) {
        if (p == null || !checkUsable(p)) return;
        Village v = village(id);
        if (v == null) {
            JiangHu.msg(p, "&c找不到这个村庄");
            return;
        }
        tryDiscoverNear(p, v);
        if (!canAccess(p, v)) {
            JiangHu.msg(p, "&e还没发现这个村庄，先走近 " + discoverRadius() + " 格内");
            return;
        }
        gui.openSell(p, v.id);
    }

    void openHawker(Player p) {
        if (p == null || !checkUsable(p)) return;
        if (useDialog(p)) dialogs.openHawker(p);
        else gui.openHawker(p);
    }

    /** 原生 Dialog 页面转向行商箱子页（避免 openHawker 又回到 Dialog）。 */
    void openHawkerChest(Player p) {
        if (p == null || !checkUsable(p)) return;
        gui.openHawker(p);
    }

    void openHelp(Player p) {
        if (p == null || !checkUsable(p)) return;
        if (useDialog(p)) dialogs.openHelp(p);
        else gui.openHelp(p);
    }

    void openAdmin(Player p) {
        if (p == null) return;
        if (!AdminMode.active(p)) {
            JiangHu.msg(p, "&c只有管理员能打开这里");
            return;
        }
        if (!checkUsable(p)) return;
        gui.openAdmin(p);
    }

    void openAdminVillage(Player p, String id) {
        if (p == null) return;
        if (!AdminMode.active(p)) {
            JiangHu.msg(p, "&c只有管理员能打开这里");
            return;
        }
        if (!checkUsable(p)) return;
        Village v = village(id);
        if (v == null) {
            JiangHu.msg(p, "&c找不到这个村庄");
            return;
        }
        gui.openAdminVillage(p, v.id);
    }

    String[] homeSummary(Player p) {
        if (!enabled()) return new String[]{"文化村庄未启用"};
        if (store.broken()) return new String[]{"数据文件损坏，已停用"};
        int found = p == null ? 0 : discoveredCount(p.getUniqueId());
        HawkerState h = hawker();
        return new String[]{
                "已发现 " + found + "/" + villages.size() + " 座文化村庄",
                "今日行商：" + hawkerCulture().displayName + "文化 · " + (h == null ? 0 : hawkerDaysLeft()) + " 天后轮换",
                "看文化档案、村庄、捐赠和传送"
        };
    }

    /** 首页顶部：已发现村庄的声望概览（称号）。 */
    String homeRepLine(Player p) {
        if (p == null) return "声望：还没有发现村庄";
        List<String> parts = new ArrayList<>();
        for (Village v : villages.values()) {
            if (!isDiscovered(v, p.getUniqueId())) continue;
            int rep = repOf(v, p.getUniqueId());
            parts.add(v.name + " " + rep + "「" + v.culture.title(tierOfRep(rep).index) + "」");
        }
        return parts.isEmpty() ? "声望：还没有发现村庄" : "声望：" + String.join(" / ", parts);
    }

    /** 首页顶部：进行中/预警中优先，否则最近一场守村战。 */
    String homeSiegeLine(Player p) {
        if (p == null) return "守村战：发现村庄后可见";
        Village active = null, next = null;
        for (Village v : villages.values()) {
            if (!isDiscovered(v, p.getUniqueId()) || v.siege == null) continue;
            if (v.siege.active || v.siege.warning) {
                active = v;
                break;
            }
            if (next == null || v.siege.nextDay < next.siege.nextDay) next = v;
        }
        Village pick = active != null ? active : next;
        if (pick == null) return "守村战：发现村庄后可见";
        return "守村战：" + pick.name + " " + (siege == null ? "未安排" : siege.statusLine(pick));
    }

    // ---------- 命令 ----------
    private void help(CommandSender sender) {
        JiangHu.msg(sender, "&6文化村庄命令");
        JiangHu.msg(sender, "&7/jh village &f— 打开文化村庄菜单");
        JiangHu.msg(sender, "&7/jh village panel <id> &f— 打开某村面板");
        JiangHu.msg(sender, "&7/jh village tp <id> &f— 传送到已发现的村庄");
        JiangHu.msg(sender, "&7/jh village help &f— 查看本帮助");
        JiangHu.msg(sender, "&7管理员：place|remove|reset|repair|advance|status|setrep|rollover|hawker|votes|quest|siege|schedule|removeall");
    }

    private static String join(String[] args, int from) {
        StringBuilder sb = new StringBuilder();
        for (int i = from; i < args.length; i++) {
            if (sb.length() > 0) sb.append(' ');
            sb.append(args[i]);
        }
        return sb.toString();
    }

    private List<String> villageIds() {
        return new ArrayList<>(villages.keySet());
    }

    private List<String> onlineNames() {
        List<String> l = new ArrayList<>();
        for (Player p : Bukkit.getOnlinePlayers()) l.add(p.getName());
        return l;
    }

    private void doPlace(CommandSender sender, Location loc, VillageCulture c, String name, Player actor) {
        try {
            Village v = place(loc, c, name, actor);
            if (sender != null) JiangHu.msg(sender, "&a已建立文化村庄「" + v.name + "」（" + v.id + "）");
        } catch (IllegalArgumentException ex) {
            JiangHu.msg(sender == null ? Bukkit.getConsoleSender() : sender, "&c" + ex.getMessage());
        }
    }

    boolean command(CommandSender sender, String[] args) {
        String sub = args.length > 1 ? args[1].toLowerCase(Locale.ROOT) : "";
        Player p = sender instanceof Player ? (Player) sender : null;
        boolean admin = p == null || AdminMode.active(p);
        switch (sub) {
            case "" -> {
                if (p != null) openHome(p);
                else help(sender);
                return true;
            }
            case "help" -> {
                help(sender);
                return true;
            }
            case "panel" -> {
                if (p == null) {
                    JiangHu.msg(sender, "&c只有玩家能打开村庄面板");
                    return true;
                }
                if (args.length < 3) {
                    JiangHu.msg(sender, "&c用法：/jh village panel <村庄id>");
                    return true;
                }
                openVillage(p, args[2]);
                return true;
            }
            case "tp" -> {
                if (p == null) {
                    JiangHu.msg(sender, "&c只有玩家能传送");
                    return true;
                }
                if (args.length < 3) {
                    JiangHu.msg(sender, "&c用法：/jh village tp <村庄id>");
                    return true;
                }
                Village v = village(args[2]);
                if (v == null) {
                    JiangHu.msg(sender, "&c找不到村庄 " + args[2]);
                    return true;
                }
                teleport(p, v);
                return true;
            }
        }
        if (!admin) {
            JiangHu.msg(sender, "&c只有管理员能用这个命令");
            return true;
        }
        if (!writable(sender)) return true;
        switch (sub) {
            case "place" -> {
                if (p != null) {
                    if (args.length < 3) {
                        JiangHu.msg(sender, "&c用法：/jh village place <文化> [村名]");
                        return true;
                    }
                    VillageCulture c = VillageCulture.byId(args[2]);
                    if (c == null) {
                        JiangHu.msg(sender, "&c未知文化：" + args[2] + "，可用：" + String.join(", ", VillageCulture.allIds()));
                        return true;
                    }
                    String name = args.length >= 4 ? join(args, 3) : c.defaultName;
                    plugin.menuGui.confirm(p, "在脚下建立" + c.displayName + "文化村庄？", () -> {
                        p.closeInventory();
                        doPlace(sender, p.getLocation(), c, name, p);
                    }, () -> p.closeInventory());
                } else {
                    if (args.length < 4) {
                        JiangHu.msg(sender, "&c用法：/jh village place <文化> <玩家> [村名]");
                        return true;
                    }
                    VillageCulture c = VillageCulture.byId(args[2]);
                    if (c == null) {
                        JiangHu.msg(sender, "&c未知文化：" + args[2] + "，可用：" + String.join(", ", VillageCulture.allIds()));
                        return true;
                    }
                    Player target = Bukkit.getPlayerExact(args[3]);
                    if (target == null) {
                        JiangHu.msg(sender, "&c玩家 " + args[3] + " 不在线");
                        return true;
                    }
                    String name = args.length >= 5 ? join(args, 4) : c.defaultName;
                    doPlace(sender, target.getLocation(), c, name, null);
                }
                return true;
            }
            case "remove" -> {
                if (args.length < 3) {
                    JiangHu.msg(sender, "&c用法：/jh village remove <村庄id>");
                    return true;
                }
                Village v = village(args[2]);
                if (v == null) {
                    JiangHu.msg(sender, "&c找不到村庄 " + args[2]);
                    return true;
                }
                if (p != null) {
                    plugin.menuGui.confirm(p, "删除村庄「" + v.name + "」？建筑和进度都会清空", () -> {
                        p.closeInventory();
                        remove(v.id);
                        JiangHu.msg(p, "&a已删除村庄「" + v.name + "」");
                    }, () -> p.closeInventory());
                } else {
                    remove(v.id);
                    JiangHu.msg(sender, "&a已删除村庄「" + v.name + "」");
                }
                return true;
            }
            case "removeall" -> {
                if (p != null) {
                    plugin.menuGui.confirm(p, "删除所有文化村庄？建筑、进度和声望都会清空", () -> {
                        p.closeInventory();
                        removeAll();
                        JiangHu.msg(p, "&a已删除全部文化村庄");
                    }, () -> p.closeInventory());
                } else {
                    removeAll();
                    JiangHu.msg(sender, "&a已删除全部文化村庄");
                }
                return true;
            }
            case "reset" -> {
                if (args.length < 3) {
                    JiangHu.msg(sender, "&c用法：/jh village reset <村庄id>");
                    return true;
                }
                Village v = village(args[2]);
                if (v == null) {
                    JiangHu.msg(sender, "&c找不到村庄 " + args[2]);
                    return true;
                }
                if (p != null) {
                    plugin.menuGui.confirm(p, "重置村庄「" + v.name + "」？建筑和进度都会清空", () -> {
                        p.closeInventory();
                        reset(v.id);
                        JiangHu.msg(p, "&a已重置村庄「" + v.name + "」");
                    }, () -> p.closeInventory());
                } else {
                    reset(v.id);
                    JiangHu.msg(sender, "&a已重置村庄「" + v.name + "」");
                }
                return true;
            }
            case "repair" -> {
                if (args.length < 3) {
                    JiangHu.msg(sender, "&c用法：/jh village repair <村庄id>");
                    return true;
                }
                Village v = village(args[2]);
                if (v == null) {
                    JiangHu.msg(sender, "&c找不到村庄 " + args[2]);
                    return true;
                }
                repair(v.id);
                JiangHu.msg(sender, "&a已修复村庄「" + v.name + "」");
                return true;
            }
            case "advance" -> {
                if (args.length < 3) {
                    JiangHu.msg(sender, "&c用法：/jh village advance <村庄id>");
                    return true;
                }
                Village v = village(args[2]);
                if (v == null) {
                    JiangHu.msg(sender, "&c找不到村庄 " + args[2]);
                    return true;
                }
                if ("done".equals(v.current)) {
                    JiangHu.msg(sender, "&7村庄「" + v.name + "」已全部建成，无需推进");
                    return true;
                }
                if (advance(v, 1) <= 0) {
                    JiangHu.msg(sender, "&7没有可推进的项目");
                    return true;
                }
                JiangHu.msg(sender, "&a已推进村庄「" + v.name + "」：" + currentProjectLine(v));
                return true;
            }
            case "status" -> {
                if (args.length < 3) {
                    JiangHu.msg(sender, "&c用法：/jh village status <村庄id>");
                    return true;
                }
                sender.sendMessage(debugInfo(args[2]));
                return true;
            }
            case "setrep" -> {
                if (args.length < 5) {
                    JiangHu.msg(sender, "&c用法：/jh village setrep <玩家> <村庄id> <声望>");
                    return true;
                }
                Village v = village(args[3]);
                if (v == null) {
                    JiangHu.msg(sender, "&c找不到村庄 " + args[3]);
                    return true;
                }
                int n;
                try {
                    n = Integer.parseInt(args[4]);
                } catch (NumberFormatException ex) {
                    JiangHu.msg(sender, "&c声望必须是数字");
                    return true;
                }
                UUID uuid = findUuidByName(args[2]);
                if (uuid == null) {
                    JiangHu.msg(sender, "&c找不到玩家 " + args[2] + "（需在线或本服有记录）");
                    return true;
                }
                String pname = args[2];
                Player online = Bukkit.getPlayer(uuid);
                if (online != null) pname = online.getName();
                else {
                    PlayerVillageData d = players.get(uuid);
                    if (d != null && d.name != null && !d.name.isEmpty()) pname = d.name;
                }
                int max = Math.max(1, cfgInt("reputation.max", 9999));
                n = Math.max(0, Math.min(max, n));
                PlayerVillage pv = ensurePv(v, uuid, pname);
                pv.rep = n;
                store.markDirty();
                JiangHu.msg(sender, "&a已将 " + pname + " 对「" + v.name + "」的声望设为 " + n);
                return true;
            }
            case "rollover" -> {
                int n = 1;
                if (args.length >= 3) {
                    try {
                        n = Integer.parseInt(args[2]);
                    } catch (NumberFormatException ex) {
                        JiangHu.msg(sender, "&c天数必须是数字");
                        return true;
                    }
                }
                rollover(n);
                JiangHu.msg(sender, "&a已前进 " + Math.max(1, Math.min(3650, n)) + " 天（当前虚拟日 " + dayText(day) + "）");
                return true;
            }
            case "hawker" -> {
                if (args.length < 3 || !args[2].equalsIgnoreCase("rotate")) {
                    JiangHu.msg(sender, "&c用法：/jh village hawker rotate [文化]");
                    return true;
                }
                VillageCulture target = null;
                if (args.length >= 4) {
                    target = VillageCulture.byId(args[3]);
                    if (target == null) {
                        JiangHu.msg(sender, "&c未知文化：" + args[3] + "，可用：" + String.join(", ", VillageCulture.allIds()));
                        return true;
                    }
                }
                rotateHawker(target, todayEpochDay());
                JiangHu.msg(sender, "&a行商已轮换：" + hawkerCulture().displayName + "文化（到 " + dayText(hawker.endDay) + "）");
                return true;
            }
            case "votes" -> {
                if (args.length < 3) {
                    JiangHu.msg(sender, "&c用法：/jh village votes <村庄id>");
                    return true;
                }
                Village v = village(args[2]);
                if (v == null) {
                    JiangHu.msg(sender, "&c找不到村庄 " + args[2]);
                    return true;
                }
                List<VillageBlueprints.ProjectDef> cand = voteCandidates(v);
                if (cand.isEmpty()) {
                    sender.sendMessage("votes none=1");
                    return true;
                }
                int total = 0;
                for (VillageBlueprints.ProjectDef d : cand) {
                    int n = votesFor(v, d.id);
                    total += n;
                    sender.sendMessage("votes project=" + d.id + " count=" + n);
                    sender.sendMessage("votes " + d.id + "=" + n);
                }
                sender.sendMessage("votes total=" + total);
                return true;
            }
            case "quest" -> {
                if (args.length < 5) {
                    JiangHu.msg(sender, "&c用法：/jh village quest offer|list|expire <玩家> <村庄id>");
                    return true;
                }
                String action = args[2].toLowerCase(Locale.ROOT);
                Village v = village(args[4]);
                if (v == null) {
                    JiangHu.msg(sender, "&c找不到村庄 " + args[4]);
                    return true;
                }
                UUID uuid = findUuidByName(args[3]);
                if (uuid == null) {
                    JiangHu.msg(sender, "&c找不到玩家 " + args[3] + "（需在线或本服有记录）");
                    return true;
                }
                switch (action) {
                    case "offer" -> quests.sendOffers(sender, v, uuid);
                    case "list" -> quests.sendActive(sender, findPv(v, uuid));
                    case "expire" -> {
                        int n = quests.expireFor(uuid, args[3], v);
                        if (n > 0) JiangHu.msg(sender, "&a已强制到期 " + n + " 个委托");
                        else JiangHu.msg(sender, "&7没有进行中的委托");
                    }
                    default -> JiangHu.msg(sender, "&c用法：/jh village quest offer|list|expire <玩家> <村庄id>");
                }
                return true;
            }
            case "siege" -> {
                if (args.length < 4) {
                    JiangHu.msg(sender, "&c用法：/jh village siege <村庄id> start [秒]|end");
                    return true;
                }
                Village v = village(args[2]);
                if (v == null) {
                    JiangHu.msg(sender, "&c找不到村庄 " + args[2]);
                    return true;
                }
                String action = args[3].toLowerCase(Locale.ROOT);
                if (action.equals("start")) {
                    if (v.siege != null && v.siege.active) {
                        JiangHu.msg(sender, "&c守村战已经在进行中");
                        return true;
                    }
                    if (world(v) == null) {
                        JiangHu.msg(sender, "&c这个村庄所在地图未加载");
                        return true;
                    }
                    int sec = siege.durationSeconds();
                    if (args.length >= 5) {
                        try {
                            sec = Integer.parseInt(args[4]);
                        } catch (NumberFormatException ex) {
                            JiangHu.msg(sender, "&c秒数必须是数字");
                            return true;
                        }
                    }
                    sec = Math.max(1, Math.min(3600, sec));
                    if (siege.manualStart(v, sec)) JiangHu.msg(sender, "&a已开始守村战（持续 " + sec + " 秒）");
                    else JiangHu.msg(sender, "&c当前无法开始守村战");
                } else if (action.equals("end")) {
                    siege.abort(v);
                    JiangHu.msg(sender, "&a已结束守村战");
                } else {
                    JiangHu.msg(sender, "&c用法：/jh village siege <村庄id> start [秒]|end");
                }
                return true;
            }
            case "schedule" -> {
                if (args.length < 4) {
                    JiangHu.msg(sender, "&c用法：/jh village schedule <村庄id> <天数>");
                    return true;
                }
                Village v = village(args[2]);
                if (v == null) {
                    JiangHu.msg(sender, "&c找不到村庄 " + args[2]);
                    return true;
                }
                if (v.siege != null && (v.siege.active || v.siege.warning)) {
                    JiangHu.msg(sender, "&c守村战预警或进行中，先结束后再改计划");
                    return true;
                }
                int days;
                try {
                    days = Integer.parseInt(args[3]);
                } catch (NumberFormatException ex) {
                    JiangHu.msg(sender, "&c天数必须是数字");
                    return true;
                }
                days = Math.max(0, Math.min(3650, days));
                siege.schedule(v, days);
                JiangHu.msg(sender, "&a下次守村战已改到 " + dayText(v.siege.nextDay) + "（" + days + " 天后）");
                return true;
            }
        }
        JiangHu.msg(sender, "&c未知子命令，/jh village help 查看用法");
        return true;
    }

    List<String> tab(CommandSender sender, String[] args) {
        if (args.length == 2) {
            return List.of("help", "panel", "tp", "place", "remove", "reset", "repair", "advance",
                    "status", "setrep", "rollover", "hawker", "votes", "quest", "siege", "schedule", "removeall");
        }
        String sub = args[1].toLowerCase(Locale.ROOT);
        if (args.length == 3) {
            return switch (sub) {
                case "panel", "tp", "remove", "reset", "repair", "advance", "status", "votes", "siege", "schedule" -> villageIds();
                case "place" -> VillageCulture.allIds();
                case "setrep" -> onlineNames();
                case "hawker" -> List.of("rotate");
                case "rollover" -> List.of("1", "3");
                case "quest" -> List.of("offer", "list", "expire");
                default -> List.of();
            };
        }
        if (args.length == 4) {
            if (sub.equals("setrep") || sub.equals("quest")) return sub.equals("quest") ? onlineNames() : villageIds();
            if (sub.equals("hawker") && args[2].equalsIgnoreCase("rotate")) return VillageCulture.allIds();
            if (sub.equals("place")) return onlineNames();
            if (sub.equals("siege")) return List.of("start", "end");
            return List.of();
        }
        if (args.length == 5) {
            if (sub.equals("setrep")) return List.of("0", "40", "120", "260");
            if (sub.equals("quest")) return villageIds();
            if (sub.equals("siege") && args[4].equalsIgnoreCase("start")) return List.of("60", "180");
        }
        return List.of();
    }

    private UUID findUuidByName(String name) {
        if (name == null) return null;
        Player p = Bukkit.getPlayerExact(name);
        if (p != null) return p.getUniqueId();
        for (Map.Entry<UUID, PlayerVillageData> e : players.entrySet()) {
            if (name.equalsIgnoreCase(e.getValue().name)) return e.getKey();
        }
        return null;
    }

    // ---------- uitest 调试 ----------
    String debugInfo(String id) {
        Village v = village(id);
        if (v == null) return "VILLAGE id=" + id + " missing=1";
        World w = world(v);
        int elder = 0;
        if (w != null && v.elder != null) {
            Entity e = w.getEntity(v.elder);
            if (e != null && e.isValid() && !e.isDead()) elder = 1;
        }
        int guards = 0;
        if (w != null) {
            for (UUID u : v.guards) {
                Entity e = w.getEntity(u);
                if (e != null && e.isValid() && !e.isDead()) guards++;
            }
        }
        int board = 0;
        if (w != null && v.board != null && v.board.length >= 3 && w.isChunkLoaded(v.board[0] >> 4, v.board[2] >> 4)) {
            if (w.getBlockAt(v.board[0], v.board[1], v.board[2]).getType() == Material.OAK_SIGN) board = 1;
        }
        int raiders = 0;
        if (v.siege != null && w != null) {
            for (UUID u : v.siege.raiders) {
                Entity e = w.getEntity(u);
                if (e != null && e.isValid() && !e.isDead()) raiders++;
            }
        }
        int stock = 0;
        for (int n : v.stock.values()) stock += n;
        String cur = v.current == null || v.current.isEmpty() ? "done" : v.current;
        return "VILLAGE id=" + v.id + " culture=" + v.culture.id + " world=" + v.world
                + " x=" + v.x + " y=" + v.y + " z=" + v.z + " current=" + cur
                + " stage=" + currentStage(v) + " done=" + completedProjects(v)
                + " elder=" + elder + " guards=" + guards + " board=" + board
                + " siege=" + (v.siege != null && v.siege.active ? 1 : 0) + " raiders=" + raiders
                + " warning=" + (v.siege != null && v.siege.warning ? 1 : 0)
                + " day=" + v.day + " nextSiege=" + (v.siege == null ? 0 : v.siege.nextDay)
                + " stock=" + stock + " discounted=" + (v.discounted ? 1 : 0)
                + " votes=" + v.votes.size() + " chronicle=" + v.chronicle.size();
    }

    String debugCount(String id, String projectId) {
        Village v = village(id);
        if (v == null) return "VILLAGE-COUNT id=" + id + " missing=1";
        VillageBlueprints.ProjectDef def = projectDef(v, projectId);
        if (def == null) return "VILLAGE-COUNT id=" + v.id + " project=" + projectId + " missing=1";
        World w = world(v);
        int blocks = 0;
        if (w != null) {
            VillageBlueprints.Plot plot = def.plot();
            for (int x = v.x + plot.minX; x <= v.x + plot.maxX(); x++)
                for (int z = v.z + plot.minZ; z <= v.z + plot.maxZ(); z++)
                    for (int y = v.y + 1; y <= v.y + plot.maxHeight; y++)
                        if (!w.getBlockAt(x, y, z).getType().isAir()) blocks++;
        }
        ProjectState ps = v.projects.get(def.id);
        return "VILLAGE-COUNT id=" + v.id + " project=" + def.id + " stage=" + (ps == null ? 0 : ps.stage) + " blocks=" + blocks;
    }

    List<String> debugLandmarks(String id, String projectId, int stage) {
        Village v = village(id);
        if (v == null) return List.of("LANDMARK missing=1");
        VillageBlueprints.ProjectDef def = projectDef(v, projectId);
        if (def == null) return List.of("LANDMARK missing=1");
        int st = Math.max(1, Math.min(3, stage));
        VillageBlueprints.Plot plot = def.plot();
        List<String> out = new ArrayList<>();
        try {
            for (VillageBlueprints.Landmark lm : VillageBlueprints.landmarks(v.culture, def.plotIndex, st)) {
                int wx = v.x + plot.minX + lm.x(), wy = v.y + lm.y(), wz = v.z + plot.minZ + lm.z();
                out.add("LANDMARK x=" + wx + " y=" + wy + " z=" + wz + " block=" + lm.block().name());
            }
        } catch (UnsupportedOperationException ex) {
            out.add("LANDMARK unsupported=1");
        } catch (RuntimeException ex) {
            out.add("LANDMARK error=1");
        }
        return out;
    }

    String debugProtects(World w, int x, int y, int z) {
        return "VILLAGE-PROTECT protected=" + (protects(w, x, y, z) ? 1 : 0);
    }

    String debugPlayer(String name, String id) {
        Village v = village(id);
        if (v == null) return "VILLAGE-PLAYER name=" + name + " missing=1";
        UUID uuid = findUuidByName(name);
        if (uuid == null) return "VILLAGE-PLAYER name=" + name + " missing=1";
        PlayerVillageData d = players.get(uuid);
        PlayerVillage pv = d == null ? null : d.villages.get(v.id);
        int rep = pv == null ? 0 : pv.rep;
        long contrib = pv == null ? 0 : pv.contrib;
        boolean discovered = pv != null && pv.discovered;
        boolean active = pv != null && pv.active != null && !pv.active.isEmpty();
        int done = pv == null ? 0 : pv.questsDone;
        Player online = Bukkit.getPlayer(uuid);
        int xp = online == null ? 0 : online.getTotalExperience();
        int hc = d == null ? 0 : d.hawkerCycle;
        String pname = d != null && d.name != null && !d.name.isEmpty() ? d.name : name;
        int coins = -1;
        JsonObject cj = plugin.cache.get(uuid);
        if (cj != null && cj.has("coins") && cj.get("coins").isJsonPrimitive()) {
            try {
                coins = cj.get("coins").getAsInt();
            } catch (RuntimeException ignored) {
            }
        }
        int tradeRep = pv == null ? 0 : pv.tradeRepToday;
        int donateRep = pv == null ? 0 : pv.donateRepToday;
        int pendingCoins = 0;
        for (PendingReward pr : pending.values()) if (uuid.equals(pr.uuid)) pendingCoins += pr.coins;
        return "VILLAGE-PLAYER name=" + pname + " rep=" + rep + " tier=" + tierOfRep(rep).index
                + " contrib=" + contrib + " discovered=" + (discovered ? 1 : 0)
                + " active=" + (active ? 1 : 0) + " done=" + done + " xp=" + xp + " hawkerCycle=" + hc
                + " coins=" + coins + " tradeRep=" + tradeRep + " donateRep=" + donateRep + " pendingCoins=" + pendingCoins;
    }

    String debugEffects(String name) {
        Player p = name == null ? null : Bukkit.getPlayerExact(name);
        if (p == null) return "VILLAGE-EFFECTS player=" + name + " effects=none";
        List<String> parts = new ArrayList<>();
        for (PotionEffect pe : p.getActivePotionEffects()) {
            if (pe.getType() == null || pe.getType().getKey() == null) continue;
            int sec = Math.max(1, (pe.getDuration() + 19) / 20);
            parts.add(pe.getType().getKey().getKey() + ":" + pe.getAmplifier() + ":" + sec);
        }
        parts.sort(String::compareTo);
        return "VILLAGE-EFFECTS player=" + p.getName() + " effects=" + (parts.isEmpty() ? "none" : String.join(",", parts));
    }

    String debugConsume(String name) {
        Player p = name == null ? null : Bukkit.getPlayerExact(name);
        if (p == null) return "VILLAGE-CONSUME fired=0";
        ItemStack hand = p.getInventory().getItemInMainHand();
        if (hand.getType().isAir()) return "VILLAGE-CONSUME fired=0";
        try {
            Bukkit.getPluginManager().callEvent(new org.bukkit.event.player.PlayerItemConsumeEvent(p, hand));
            return "VILLAGE-CONSUME fired=1";
        } catch (RuntimeException ex) {
            plugin.getLogger().warning("uitest consume 触发失败：" + ex);
            return "VILLAGE-CONSUME fired=0";
        }
    }

    String debugStock(String id) {
        Village v = village(id);
        if (v == null) return "VILLAGE-STOCK id=" + id + " missing=1";
        StringBuilder sb = new StringBuilder("VILLAGE-STOCK id=").append(v.id);
        for (VillageCulture.GoodDef g : v.culture.goods()) {
            sb.append(' ').append(g.id).append(':').append(v.stock.getOrDefault(g.id, 0));
        }
        return sb.toString();
    }

    String debugHawker() {
        HawkerState h = hawker();
        if (h == null) return "VILLAGE-HAWKER missing=1";
        StringBuilder sb = new StringBuilder("VILLAGE-HAWKER cycle=").append(h.cycle)
                .append(" culture=").append(h.culture)
                .append(" startDay=").append(h.startDay)
                .append(" endDay=").append(h.endDay)
                .append(" stock=");
        VillageCulture hc = VillageCulture.byId(h.culture);
        if (hc != null) {
            boolean first = true;
            for (VillageCulture.GoodDef g : hc.goods()) {
                if (!first) sb.append(',');
                first = false;
                sb.append(g.id).append(':').append(h.stock.getOrDefault(g.id, 0));
            }
        }
        return sb.toString();
    }

    String debugEntities(String id) {
        Village v = village(id);
        if (v == null) return "VILLAGE-ENTITIES id=" + id + " missing=1";
        World w = world(v);
        int elder = 0, guards = 0, raiders = 0, raidersTagged = 0;
        if (w != null) {
            if (v.siege != null && v.siege.active) {
                for (UUID u : v.siege.raiders) {
                    Entity e = w.getEntity(u);
                    if (e != null && e.isValid() && !e.isDead()) raiders++;
                }
            }
            if (w.isChunkLoaded(v.x >> 4, v.z >> 4)) {
                Location c = new Location(w, v.x + 0.5, v.y + 1.0, v.z + 0.5);
                for (Entity e : w.getNearbyEntities(c, 80, 80, 80)) {
                    if (e instanceof Player) continue;
                    if (!v.id.equals(villageIdOf(e))) continue;
                    String role = roleOf(e);
                    if ("elder".equals(role) && e.isValid() && !e.isDead()) elder++;
                    else if ("guard".equals(role) && e.isValid() && !e.isDead()) guards++;
                    else if ("raider".equals(role)) raidersTagged++;
                }
            }
        }
        return "VILLAGE-ENTITIES id=" + v.id + " elder=" + elder + " guards=" + guards
                + " raiders=" + raiders + " raidersTagged=" + raidersTagged;
    }

    List<String> debugLint() {
        List<String> errs = new ArrayList<>(VillageBlueprints.lintAll());
        errs.addAll(VillageGoods.lint());
        if (trades != null) errs.addAll(trades.lintConfig());
        if (quests != null) errs.addAll(quests.lintConfig());
        if (siege != null) errs.addAll(siege.lintConfig());
        return errs;
    }
}
