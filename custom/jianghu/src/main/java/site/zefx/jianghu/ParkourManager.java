package site.zefx.jianghu;

import io.papermc.paper.registry.data.dialog.ActionButton;
import io.papermc.paper.registry.data.dialog.body.DialogBody;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.event.ClickEvent;
import net.kyori.adventure.text.format.NamedTextColor;
import net.kyori.adventure.text.format.TextDecoration;
import net.kyori.adventure.title.Title;
import org.bukkit.Bukkit;
import org.bukkit.Color;
import org.bukkit.Difficulty;
import org.bukkit.GameMode;
import org.bukkit.GameRule;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.Particle;
import org.bukkit.Sound;
import org.bukkit.World;
import org.bukkit.WorldCreator;
import org.bukkit.WorldType;
import org.bukkit.block.Block;
import org.bukkit.block.BlockFace;
import org.bukkit.block.data.BlockData;
import org.bukkit.block.data.type.Ladder;
import org.bukkit.block.data.type.Scaffolding;
import org.bukkit.command.CommandSender;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.block.Action;
import org.bukkit.event.block.BlockBreakEvent;
import org.bukkit.event.block.BlockPlaceEvent;
import org.bukkit.event.entity.CreatureSpawnEvent;
import org.bukkit.event.entity.EntityDamageEvent;
import org.bukkit.event.entity.EntityPickupItemEvent;
import org.bukkit.event.entity.FoodLevelChangeEvent;
import org.bukkit.event.player.PlayerChangedWorldEvent;
import org.bukkit.event.player.PlayerDropItemEvent;
import org.bukkit.event.player.PlayerGameModeChangeEvent;
import org.bukkit.event.player.PlayerInteractEvent;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.event.player.PlayerRespawnEvent;
import org.bukkit.event.player.PlayerTeleportEvent;
import org.bukkit.event.player.PlayerToggleFlightEvent;
import org.bukkit.util.Vector;

import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.nio.file.StandardCopyOption;
import java.security.CodeSource;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.UUID;
import java.util.jar.JarFile;

/**
 * 跑酷世界：专用虚空世界 + 原创跑酷地图（jar 里 parkour/maps/*.json）。
 * 单人计时（SOLO）、练习（PRACTICE）、多人竞速（RACE）；数据存 plugins/MiniWorld/parkour.yml 和 parkour-placed.yml。
 */
final class ParkourManager implements Listener {
    static final String WORLD = "parkour";
    private static final String AIR_FLAT = "{\"layers\":[{\"block\":\"minecraft:air\",\"height\":1}],\"biome\":\"minecraft:plains\",\"features\":false,\"lakes\":false}";
    private static final int GRID = 128;
    private static final int BASE_Y = 64;
    private static final int LOBBY_R = 3;
    private static final int PAGE = 6;
    private static final long RACE_WAIT_MS = 5 * 60_000L;

    enum Mode { SOLO, PRACTICE, RACE }

    static final class PlayerRecord {
        String name = "";
        final Map<String, MapRecord> maps = new HashMap<>();
        String returnLoc;
        String returnMode;
    }

    static final class MapRecord {
        long best;
        int finishes;
    }

    static final class Origin {
        final Location loc;
        final GameMode mode;
        final boolean fly;
        final boolean flying;

        Origin(Location loc, GameMode mode, boolean fly, boolean flying) {
            this.loc = loc.clone();
            this.mode = mode;
            this.fly = fly;
            this.flying = flying;
        }
    }

    private record Marker(double x, double y, double z, Particle.DustOptions dust) {
    }

    static final class Session {
        final UUID uuid;
        final ParkourMap map;
        final Mode mode;
        final int[] origin;
        final Location startLoc;
        final Location finishLoc;
        Location lastCp;
        int nextCp;
        boolean started;
        long startMs;
        boolean finished;
        long finishMs;
        Race race;
        Racer racer;
        String notice = "";
        long noticeUntil;
        long finishWarnAt;

        Session(Player p, ParkourMap map, Mode mode, int[] origin, Location startLoc, Location finishLoc) {
            this.uuid = p.getUniqueId();
            this.map = map;
            this.mode = mode;
            this.origin = origin;
            this.startLoc = startLoc;
            this.finishLoc = finishLoc;
            this.lastCp = startLoc.clone();
        }
    }

    static final class Racer {
        final UUID uuid;
        final String name;
        boolean finished, failed, left;
        long finishMs;
        double finishDist;
        int rank;

        Racer(Player p) {
            this.uuid = p.getUniqueId();
            this.name = p.getName();
        }
    }

    enum RacePhase { WAITING, COUNTDOWN, RUNNING }

    static final class Race {
        final int id;
        final ParkourMap map;
        final int[] origin;
        final Map<UUID, Racer> racers = new LinkedHashMap<>();
        final long createdMs;
        UUID owner;
        RacePhase phase = RacePhase.WAITING;
        long countdownStartMs;
        long startMs;
        int lastCount = -1;
        boolean ended;

        Race(int id, ParkourMap map, int[] origin, Player owner) {
            this.id = id;
            this.map = map;
            this.origin = origin;
            this.owner = owner.getUniqueId();
            this.createdMs = System.currentTimeMillis();
        }
    }

    final JiangHu plugin;
    private final File dataFile;
    private final File placedFile;
    private final Map<String, ParkourMap> maps = new LinkedHashMap<>();
    private final Set<String> importedIds = new java.util.LinkedHashSet<>();
    private final Map<String, File> importedFiles = new LinkedHashMap<>();
    private ParkourImporter importer;
    private ParkourEditor editor;
    private final Map<UUID, PlayerRecord> records = new HashMap<>();
    private final Map<String, int[]> origins = new LinkedHashMap<>(); // mapId -> 绝对原点
    private final Set<String> placedNow = new HashSet<>();            // 当前世界里已经放好的图
    private final List<Marker> markers = new ArrayList<>();
    private final Map<UUID, Origin> savedOrigin = new HashMap<>();
    private final Map<UUID, Session> sessions = new HashMap<>();
    private final Map<String, Race> rooms = new HashMap<>(); // mapId -> 竞速房（每图同时最多一个）
    private int nextRaceId = 1;
    private World world;
    private int tickTask = -1;
    private int particleTask = -1;
    private long ticks;

    ParkourManager(JiangHu plugin) {
        this.plugin = plugin;
        this.dataFile = new File(plugin.getDataFolder(), "parkour.yml");
        this.placedFile = new File(plugin.getDataFolder(), "parkour-placed.yml");
        loadMaps();
        loadData();
        loadPlaced();
        importer = new ParkourImporter(this);
        editor = new ParkourEditor(this);
        Bukkit.getPluginManager().registerEvents(editor, plugin);
        importer.start();
        tickTask = Bukkit.getScheduler().runTaskTimer(plugin, this::tick, 20L, 1L).getTaskId();
        particleTask = Bukkit.getScheduler().runTaskTimer(plugin, this::particles, 40L, 10L).getTaskId();
    }

    void shutdown() {
        if (tickTask != -1) Bukkit.getScheduler().cancelTask(tickTask);
        if (particleTask != -1) Bukkit.getScheduler().cancelTask(particleTask);
        tickTask = particleTask = -1;
        if (importer != null) importer.shutdown();
        if (editor != null) editor.shutdown();
        saveData();
    }

    ParkourImporter importer() {
        return importer;
    }

    ParkourEditor editor() {
        return editor;
    }

    boolean isParkour(World w) {
        return w != null && WORLD.equals(w.getName());
    }

    // ---------- 地图加载 ----------
    private void loadMaps() {
        Map<String, String> raw = new TreeMap<>(); // 文件名 -> 内容（按文件名排序，重复 id 时取哪个是确定的）
        try {
            CodeSource cs = getClass().getProtectionDomain().getCodeSource();
            URL loc = cs == null ? null : cs.getLocation();
            if (loc != null) {
                Path path = Paths.get(loc.toURI());
                if (Files.isDirectory(path)) {
                    Path dir = path.resolve("parkour/maps");
                    if (Files.isDirectory(dir)) try (var st = Files.list(dir)) {
                        for (Path f : st.sorted().toList()) {
                            String fn = f.getFileName().toString();
                            if (fn.endsWith(".json")) raw.put(fn, Files.readString(f, StandardCharsets.UTF_8));
                        }
                    }
                } else if (Files.isRegularFile(path)) {
                    try (JarFile jar = new JarFile(path.toFile())) {
                        var en = jar.entries();
                        while (en.hasMoreElements()) {
                            var je = en.nextElement();
                            String n = je.getName();
                            if (je.isDirectory() || !n.startsWith("parkour/maps/") || !n.endsWith(".json")) continue;
                            try (InputStream in = jar.getInputStream(je)) {
                                raw.put(n.substring("parkour/maps/".length()), new String(in.readAllBytes(), StandardCharsets.UTF_8));
                            }
                        }
                    }
                }
            }
        } catch (Throwable t) {
            plugin.getLogger().warning("读取跑酷地图失败：" + t);
        }
        List<ParkourMap> parsed = new ArrayList<>();
        for (String fn : raw.keySet()) {
            try {
                parsed.add(ParkourMap.parse(raw.get(fn)));
            } catch (Throwable t) {
                plugin.getLogger().warning("跑酷地图 " + fn + " 解析失败，跳过：" + t.getMessage());
            }
        }
        parsed.sort(Comparator.comparing(m -> m.id));
        for (ParkourMap m : parsed) {
            if (maps.containsKey(m.id)) {
                plugin.getLogger().warning("跑酷地图 id 重复，跳过：" + m.id);
                continue;
            }
            maps.put(m.id, m);
        }
        int builtin = maps.size();
        // 服务器导入的地图（内置地图优先；重复 id / 无效文件跳过并记日志）
        File extDir = new File(new File(plugin.getDataFolder(), "parkour"), "maps");
        if (extDir.isDirectory()) {
            File[] files = extDir.listFiles((d, n) -> n.endsWith(".json"));
            if (files != null) {
                java.util.Arrays.sort(files, Comparator.comparing(File::getName));
                for (File f : files) {
                    String fn = f.getName();
                    String fid = fn.substring(0, fn.length() - 5);
                    if (maps.containsKey(fid)) {
                        plugin.getLogger().warning("导入地图文件 " + fn + " 和已有地图 id 重复，跳过");
                        continue;
                    }
                    try {
                        ParkourMap m = ParkourMap.parse(Files.readString(f.toPath(), StandardCharsets.UTF_8));
                        if (!m.id.equals(fid))
                            throw new IllegalArgumentException("文件名和 id 不一致（" + m.id + "）");
                        maps.put(m.id, m);
                        importedIds.add(m.id);
                        importedFiles.put(m.id, f);
                    } catch (Throwable t) {
                        plugin.getLogger().warning("导入地图 " + fn + " 无效，跳过：" + t.getMessage());
                    }
                }
            }
        }
        plugin.getLogger().info("跑酷地图已加载：" + maps.size() + " 张（内置 " + builtin + "，导入 " + importedIds.size() + "）");
    }

    // ---------- parkour.yml ----------
    private synchronized void loadData() {
        records.clear();
        if (!dataFile.exists()) return;
        ConfigurationSection sec = YamlConfiguration.loadConfiguration(dataFile).getConfigurationSection("players");
        if (sec == null) return;
        for (String k : sec.getKeys(false)) {
            try {
                ConfigurationSection ps = sec.getConfigurationSection(k);
                if (ps == null) continue;
                PlayerRecord r = new PlayerRecord();
                r.name = ps.getString("name", "");
                ConfigurationSection ms = ps.getConfigurationSection("maps");
                if (ms != null) for (String mid : ms.getKeys(false)) {
                    ConfigurationSection one = ms.getConfigurationSection(mid);
                    if (one == null) continue;
                    MapRecord mr = new MapRecord();
                    mr.best = one.getLong("best", 0);
                    mr.finishes = one.getInt("finishes", 0);
                    r.maps.put(mid, mr);
                }
                r.returnLoc = ps.getString("return.loc");
                r.returnMode = ps.getString("return.mode");
                records.put(UUID.fromString(k), r);
            } catch (IllegalArgumentException ignored) {
            }
        }
    }

    synchronized void saveData() {
        YamlConfiguration y = new YamlConfiguration();
        for (var e : records.entrySet()) {
            String p = "players." + e.getKey() + ".";
            PlayerRecord r = e.getValue();
            y.set(p + "name", r.name);
            for (var m : r.maps.entrySet()) {
                y.set(p + "maps." + m.getKey() + ".best", m.getValue().best);
                y.set(p + "maps." + m.getKey() + ".finishes", m.getValue().finishes);
            }
            if (r.returnLoc != null) {
                y.set(p + "return.loc", r.returnLoc);
                y.set(p + "return.mode", r.returnMode);
            }
        }
        writeYaml(y, dataFile, "parkour.yml");
    }

    private void writeYaml(YamlConfiguration y, File file, String label) {
        try {
            if (file.getParentFile() != null) file.getParentFile().mkdirs();
            // 先写临时文件再原子替换，进程崩溃时不会留下写了一半的 YAML
            File tmp = new File(file.getParentFile(), file.getName() + ".tmp");
            try {
                y.save(tmp);
                try {
                    Files.move(tmp.toPath(), file.toPath(), StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
                } catch (AtomicMoveNotSupportedException e) {
                    Files.move(tmp.toPath(), file.toPath(), StandardCopyOption.REPLACE_EXISTING);
                }
            } catch (IOException ex) {
                tmp.delete();
                throw ex;
            }
        } catch (IOException ex) {
            plugin.getLogger().warning("保存 " + label + " 失败：" + ex.getMessage());
        }
    }

    // ---------- parkour-placed.yml ----------
    private void loadPlaced() {
        origins.clear();
        if (!placedFile.exists()) return;
        YamlConfiguration y = YamlConfiguration.loadConfiguration(placedFile);
        for (String id : y.getKeys(false)) {
            String[] p = y.getString(id, "").split(",");
            if (p.length != 3) continue;
            try {
                origins.put(id, new int[]{Integer.parseInt(p[0].trim()), Integer.parseInt(p[1].trim()), Integer.parseInt(p[2].trim())});
            } catch (NumberFormatException ignored) {
            }
        }
    }

    private void savePlaced() {
        YamlConfiguration y = new YamlConfiguration();
        for (var e : origins.entrySet()) {
            int[] o = e.getValue();
            y.set(e.getKey(), o[0] + "," + o[1] + "," + o[2]);
        }
        writeYaml(y, placedFile, "parkour-placed.yml");
    }

    // ---------- 世界 ----------
    World world() {
        if (world != null) return world;
        World w = Bukkit.getWorld(WORLD);
        boolean fresh = false;
        if (w == null) {
            fresh = !new File(new File(Bukkit.getWorldContainer(), WORLD), "level.dat").exists();
            try {
                w = new WorldCreator(WORLD).environment(World.Environment.NORMAL).type(WorldType.FLAT)
                        .generateStructures(false).generatorSettings(AIR_FLAT).createWorld();
            } catch (Throwable t) {
                plugin.getLogger().warning("跑酷世界创建失败：" + t);
                return null;
            }
        }
        if (w == null) return null;
        world = w;
        setupRules(w);
        buildLobby(w);
        if (fresh) { // 世界被删重建过：旧的放置记录还在，但方块要重放
            placedNow.clear();
            markers.clear();
            if (importer != null) importer.placeDraftsOnFreshWorld(w);
        } else if (placedNow.isEmpty()) {
            for (String id : origins.keySet()) if (maps.containsKey(id)) placedNow.add(id);
            rebuildMarkers();
        }
        plugin.getLogger().info("跑酷世界已加载（" + WORLD + "）");
        return w;
    }

    World worldIfLoaded() {
        if (world != null) return world;
        return Bukkit.getWorld(WORLD);
    }

    private void setupRules(World w) {
        w.setGameRule(GameRule.DO_DAYLIGHT_CYCLE, false);
        w.setGameRule(GameRule.DO_WEATHER_CYCLE, false);
        w.setGameRule(GameRule.DO_MOB_SPAWNING, false);
        w.setGameRule(GameRule.DO_FIRE_TICK, false);
        w.setGameRule(GameRule.KEEP_INVENTORY, true);
        w.setGameRule(GameRule.FALL_DAMAGE, false);
        w.setGameRule(GameRule.ANNOUNCE_ADVANCEMENTS, false);
        w.setGameRule(GameRule.NATURAL_REGENERATION, false);
        w.setGameRule(GameRule.DO_TRADER_SPAWNING, false);
        w.setGameRule(GameRule.DO_PATROL_SPAWNING, false);
        w.setGameRule(GameRule.DO_INSOMNIA, false);
        w.setGameRule(GameRule.RANDOM_TICK_SPEED, 0);
        w.setGameRule(GameRule.SPAWN_RADIUS, 0);
        w.setStorm(false);
        w.setThundering(false);
        w.setDifficulty(Difficulty.PEACEFUL);
    }

    private void buildLobby(World w) {
        BlockData stone = Material.STONE.createBlockData();
        for (int x = -LOBBY_R; x <= LOBBY_R; x++)
            for (int z = -LOBBY_R; z <= LOBBY_R; z++)
                w.getBlockAt(x, BASE_Y, z).setBlockData(stone, false);
        w.setSpawnLocation(0, BASE_Y + 1, 0);
    }

    private Location lobbyLocation(World w) {
        return new Location(w, 0.5, BASE_Y + 1, 0.5);
    }

    // ---------- 地图放置 ----------
    int[] ensurePlaced(ParkourMap map) {
        World w = world();
        if (w == null) return null;
        if (placedNow.contains(map.id)) return origins.get(map.id);
        int[] o = origins.get(map.id);
        if (o == null) {
            o = freeOrigin(map.id);
            origins.put(map.id, o);
        }
        place(w, map, o);
        placedNow.add(map.id);
        savePlaced();
        addMarkers(map, o);
        return o;
    }

    /** 按 id 排序序号起找第一个没被任何已有原点占用的网格位置；已有原点（含已删地图的）永远不挪 */
    private int[] freeOrigin(String id) {
        int idx = Math.max(0, new ArrayList<>(maps.keySet()).indexOf(id));
        while (true) {
            int col = 1 + idx % 5, row = idx / 5;
            int[] o = new int[]{128 + col * GRID, BASE_Y, row * GRID};
            boolean taken = false;
            for (int[] e : origins.values()) {
                if (e[0] == o[0] && e[1] == o[1] && e[2] == o[2]) {
                    taken = true;
                    break;
                }
            }
            if (!taken) return o;
            idx++;
        }
    }

    private void place(World w, ParkourMap map, int[] o) {
        placeLayers(w, map.palette, map.layers, o);
    }

    /** 按 palette 和 layers 放方块；palette 支持带状态的方块字符串（如 minecraft:oak_stairs[facing=east,half=bottom]） */
    void placeLayers(World w, Map<Character, String> palette, List<List<String>> layers, int[] o) {
        Map<Character, BlockData> cache = new HashMap<>();
        Set<Character> warned = new HashSet<>();
        Set<Character> explicit = new HashSet<>();
        for (int y = 0; y < layers.size(); y++) {
            List<String> layer = layers.get(y);
            for (int z = 0; z < layer.size(); z++) {
                String row = layer.get(z);
                for (int x = 0; x < row.length(); x++) {
                    char c = row.charAt(x);
                    if (c == '.' || c == ' ') continue;
                    BlockData bd = cache.get(c);
                    if (bd == null) {
                        if (warned.contains(c)) continue;
                        String bid = palette.get(c);
                        try {
                            bd = ParkourMap.blockData(bid);
                        } catch (RuntimeException ex) {
                            plugin.getLogger().warning("跑酷方块字符 '" + c + "' 找不到方块（" + bid + "）：" + ex.getMessage() + "，跳过");
                            warned.add(c);
                            continue;
                        }
                        cache.put(c, bd);
                        if (bid != null && bid.indexOf('[') >= 0) explicit.add(c);
                    }
                    w.getBlockAt(o[0] + x, o[1] + y, o[2] + z).setBlockData(bd, false);
                }
            }
        }
        // 梯子朝向 / 脚手架 bottom 需要按周围方块补一遍，默认 BlockData 会贴错面或挡路；
        // palette 里明确写了状态的（带 [...]）保留原状态，不覆盖
        for (int y = 0; y < layers.size(); y++) {
            List<String> layer = layers.get(y);
            for (int z = 0; z < layer.size(); z++) {
                String row = layer.get(z);
                for (int x = 0; x < row.length(); x++) {
                    char c = row.charAt(x);
                    if (c == '.' || c == ' ' || explicit.contains(c)) continue;
                    int bx = o[0] + x, by = o[1] + y, bz = o[2] + z;
                    Block b = w.getBlockAt(bx, by, bz);
                    if (b.getBlockData() instanceof Ladder ladder) {
                        for (BlockFace face : new BlockFace[]{BlockFace.NORTH, BlockFace.SOUTH, BlockFace.EAST, BlockFace.WEST}) {
                            Block n = b.getRelative(face);
                            if (n.getType().isSolid()) {
                                ladder.setFacing(face.getOppositeFace());
                                b.setBlockData(ladder, false);
                                break;
                            }
                        }
                    } else if (b.getBlockData() instanceof Scaffolding sc) {
                        boolean bottom = !(b.getRelative(BlockFace.DOWN).getBlockData() instanceof Scaffolding);
                        if (sc.isBottom() != bottom) {
                            sc.setBottom(bottom);
                            b.setBlockData(sc, false);
                        }
                    }
                }
            }
        }
    }

    void clearBox(World w, int[] o, int sx, int sy, int sz) {
        BlockData air = Material.AIR.createBlockData();
        for (int y = 0; y < sy; y++)
            for (int z = 0; z < sz; z++)
                for (int x = 0; x < sx; x++) {
                    Block b = w.getBlockAt(o[0] + x, o[1] + y, o[2] + z);
                    if (!b.getType().isAir()) b.setBlockData(air, false);
                }
    }

    // ---------- 导入地图 / 草稿共享的存储操作 ----------
    ParkourMap mapById(String id) {
        return map(id);
    }

    boolean hasMap(String id) {
        return id != null && maps.containsKey(id);
    }

    boolean isImportedMap(String id) {
        return id != null && importedIds.contains(id);
    }

    File importedFile(String id) {
        return importedFiles.get(id);
    }

    List<ParkourMap> importedMaps() {
        List<ParkourMap> out = new ArrayList<>();
        for (String id : importedIds) {
            ParkourMap m = maps.get(id);
            if (m != null) out.add(m);
        }
        return out;
    }

    int[] originOf(String id) {
        return origins.get(id);
    }

    int[] allocateOrigin(String id) {
        int[] o = freeOrigin(id);
        origins.put(id, o);
        savePlaced();
        return o;
    }

    void setOrigin(String id, int[] o) {
        origins.put(id, o.clone());
        savePlaced();
    }

    void removeOrigin(String id) {
        origins.remove(id);
        placedNow.remove(id);
        savePlaced();
    }

    void registerImportedMap(ParkourMap m, File file) {
        maps.put(m.id, m);
        importedIds.add(m.id);
        importedFiles.put(m.id, file);
    }

    void replaceImportedMap(ParkourMap m) {
        maps.put(m.id, m);
    }

    void removeImportedMapMemory(String id) {
        maps.remove(id);
        importedIds.remove(id);
        importedFiles.remove(id);
        placedNow.remove(id);
    }

    void markPlaced(String id) {
        placedNow.add(id);
    }

    void rebuildMarkersNow() {
        if (world != null) rebuildMarkers();
    }

    void removeRecordsForMap(String id) {
        synchronized (this) {
            boolean changed = false;
            for (PlayerRecord r : records.values()) {
                if (r.maps.remove(id) != null) changed = true;
            }
            if (changed) saveData();
        }
    }

    boolean mapInUse(String id) {
        for (Session s : sessions.values()) {
            if (s.map.id.equals(id)) return true;
        }
        Race r = rooms.get(id);
        return r != null && !r.ended;
    }

    private void addMarkers(ParkourMap map, int[] o) {
        Particle.DustOptions green = new Particle.DustOptions(Color.LIME, 1.0f);
        Particle.DustOptions yellow = new Particle.DustOptions(Color.YELLOW, 1.0f);
        Particle.DustOptions gold = new Particle.DustOptions(Color.ORANGE, 1.0f);
        markers.add(new Marker(o[0] + map.start[0] + 0.5, o[1] + map.start[1], o[2] + map.start[2] + 0.5, green));
        for (int[] cp : map.checkpoints)
            markers.add(new Marker(o[0] + cp[0] + 0.5, o[1] + cp[1], o[2] + cp[2] + 0.5, yellow));
        markers.add(new Marker(o[0] + map.finish[0] + 0.5, o[1] + map.finish[1], o[2] + map.finish[2] + 0.5, gold));
    }

    private void rebuildMarkers() {
        markers.clear();
        for (String id : placedNow) {
            ParkourMap m = maps.get(id);
            int[] o = origins.get(id);
            if (m != null && o != null) addMarkers(m, o);
        }
    }

    private void particles() {
        World w = world;
        if (w == null || markers.isEmpty()) return;
        List<Player> players = w.getPlayers();
        if (players.isEmpty()) return;
        for (Marker m : markers) {
            boolean near = false;
            for (Player p : players) {
                double dx = p.getX() - m.x(), dz = p.getZ() - m.z();
                if (dx * dx + dz * dz <= 48 * 48) {
                    near = true;
                    break;
                }
            }
            if (!near) continue;
            for (int i = 0; i < 8; i++) {
                double a = Math.PI * 2 * i / 8;
                w.spawnParticle(Particle.DUST, m.x() + Math.cos(a) * 0.7, m.y() + 0.15, m.z() + Math.sin(a) * 0.7,
                        1, 0, 0, 0, 0, m.dust());
            }
        }
    }

    // ---------- 会话 ----------
    private void rememberOrigin(Player p) {
        if (isParkour(p.getWorld())) return; // 已在跑酷世界里（比如重开服后），原位置不可知
        savedOrigin.put(p.getUniqueId(), new Origin(p.getLocation(), p.getGameMode(), p.getAllowFlight(), p.isFlying()));
    }

    private boolean enterParkour(Player p, Location loc) {
        if (!p.teleport(loc)) return false;
        if (p.getGameMode() != GameMode.ADVENTURE) p.setGameMode(GameMode.ADVENTURE);
        p.setAllowFlight(false);
        p.setFlying(false);
        p.setPlayerTime(6000, false);
        p.setFallDistance(0f);
        p.setVelocity(new Vector(0, 0, 0));
        p.setFireTicks(0);
        p.setFoodLevel(20);
        p.setSaturation(20f);
        p.setExhaustion(0f);
        return true;
    }

    private Location startLocation(World w, ParkourMap map, int[] o) {
        return new Location(w, o[0] + map.start[0] + 0.5, o[1] + map.start[1], o[2] + map.start[2] + 0.5, map.spawnYaw, 0f);
    }

    private Location finishLocation(World w, ParkourMap map, int[] o) {
        return new Location(w, o[0] + map.finish[0] + 0.5, o[1] + map.finish[1], o[2] + map.finish[2] + 0.5, map.spawnYaw, 0f);
    }

    private static void title(Player p, String main, String sub, NamedTextColor color) {
        p.showTitle(Title.title(Component.text(main, color, TextDecoration.BOLD),
                Component.text(sub == null ? "" : sub, NamedTextColor.GRAY),
                Title.Times.times(Duration.ZERO, Duration.ofMillis(900), Duration.ofMillis(150))));
    }

    private Session newSession(Player p, ParkourMap map, Mode mode, int[] o, Location st, Race race) {
        Session s = new Session(p, map, mode, o, st, finishLocation(st.getWorld(), map, o));
        if (race != null) {
            s.race = race;
            s.racer = race.racers.get(p.getUniqueId());
        }
        sessions.put(p.getUniqueId(), s);
        return s;
    }

    /** 退出当前会话但不传送、不删原位置记录（要玩新图时用） */
    private void dropCurrent(Player p) {
        Session s = sessions.remove(p.getUniqueId());
        if (s != null && s.mode == Mode.RACE) dropFromRace(s, p, true);
    }

    private void play(Player p, ParkourMap map, boolean practice) {
        World w = world();
        if (w == null) { JiangHu.msg(p, "&c跑酷世界创建失败，看服务器日志"); return; }
        int[] o = ensurePlaced(map);
        if (o == null) return;
        dropCurrent(p);
        boolean wasIn = isParkour(p.getWorld());
        rememberOrigin(p);
        Location st = startLocation(w, map, o);
        if (!enterParkour(p, st)) {
            if (!wasIn) savedOrigin.remove(p.getUniqueId());
            JiangHu.msg(p, "&c传送失败，请稍后再试");
            return;
        }
        newSession(p, map, practice ? Mode.PRACTICE : Mode.SOLO, o, st, null);
        title(p, "准备", "离开起点开始计时", NamedTextColor.GOLD);
    }

    /** 退出跑酷：离开会话；teleportBack 时传回原位置（没有原位置记录就送到主世界出生点） */
    void leave(Player p, boolean teleportBack) {
        UUID u = p.getUniqueId();
        Session s = sessions.remove(u);
        if (s != null && s.mode == Mode.RACE) dropFromRace(s, p, true);
        if (!teleportBack) {
            savedOrigin.remove(u);
            return;
        }
        Origin o = savedOrigin.get(u);
        boolean wasIn = isParkour(p.getWorld());
        if (wasIn) {
            Location dest = null;
            World dw = o == null ? null : Bukkit.getWorld(o.loc.getWorld().getName());
            if (dw != null) dest = o.loc.clone();
            else dest = Bukkit.getWorlds().get(0).getSpawnLocation();
            p.teleport(dest);
            p.resetPlayerTime();
            p.setFallDistance(0f);
        }
        savedOrigin.remove(u);
        if (o != null) {
            if (p.getGameMode() != o.mode) p.setGameMode(o.mode);
            p.setAllowFlight(o.fly);
            if (o.fly && o.flying) p.setFlying(true);
        } else if (p.getGameMode() == GameMode.ADVENTURE) {
            p.setGameMode(GameMode.SURVIVAL);
        }
        if (wasIn && o == null) JiangHu.msg(p, "&7你不在跑酷里，已送回主世界");
        clearReturn(u);
    }

    /** 记住玩家在跑酷里下线时的原位置，重进时送回（跨重启） */
    private void saveReturn(UUID u) {
        Origin o = savedOrigin.get(u);
        if (o == null) return;
        synchronized (this) {
            PlayerRecord r = records.computeIfAbsent(u, k -> new PlayerRecord());
            r.returnLoc = o.loc.getWorld().getName() + "," + o.loc.getX() + "," + o.loc.getY() + "," + o.loc.getZ() + "," + o.loc.getYaw() + "," + o.loc.getPitch();
            r.returnMode = o.mode.name() + "," + o.fly + "," + o.flying;
            saveData();
        }
    }

    private void clearReturn(UUID u) {
        synchronized (this) {
            PlayerRecord r = records.get(u);
            if (r == null || r.returnLoc == null) return;
            r.returnLoc = null;
            r.returnMode = null;
            saveData();
        }
    }

    /** 读回下线时保存的原位置；读不到返回 null */
    private Origin takeReturn(Player p) {
        PlayerRecord r;
        synchronized (this) { r = records.get(p.getUniqueId()); }
        if (r == null || r.returnLoc == null) return null;
        String[] a = r.returnLoc.split(",");
        if (a.length != 6) { clearReturn(p.getUniqueId()); return null; }
        try {
            World w = Bukkit.getWorld(a[0]);
            if (w == null) return null;
            Location loc = new Location(w, Double.parseDouble(a[1]), Double.parseDouble(a[2]), Double.parseDouble(a[3]), Float.parseFloat(a[4]), Float.parseFloat(a[5]));
            GameMode mode = GameMode.SURVIVAL;
            boolean fly = false, flying = false;
            String[] m = r.returnMode == null ? new String[0] : r.returnMode.split(",");
            try { if (m.length > 0) mode = GameMode.valueOf(m[0]); } catch (IllegalArgumentException ignored) {}
            if (m.length > 2) { fly = Boolean.parseBoolean(m[1]); flying = Boolean.parseBoolean(m[2]); }
            clearReturn(p.getUniqueId());
            return new Origin(loc, mode, fly, flying);
        } catch (NumberFormatException ex) {
            clearReturn(p.getUniqueId());
            return null;
        }
    }

    private synchronized boolean recordSolo(UUID u, String mapId, String name, long ms) {
        PlayerRecord r = records.computeIfAbsent(u, k -> new PlayerRecord());
        r.name = name;
        MapRecord m = r.maps.computeIfAbsent(mapId, k -> new MapRecord());
        boolean isNew = m.finishes == 0 || ms < m.best;
        if (isNew) m.best = ms;
        m.finishes++;
        saveData();
        return isNew;
    }

    synchronized Long bestOf(UUID u, String mapId) {
        PlayerRecord r = records.get(u);
        if (r == null) return null;
        MapRecord m = r.maps.get(mapId);
        return m == null || m.finishes <= 0 ? null : m.best;
    }

    private void tick() {
        ticks++;
        long now = System.currentTimeMillis();
        tickRaces(now);
        World pw = Bukkit.getWorld(WORLD);
        List<Player> wp = pw == null ? List.of() : pw.getPlayers();
        if (!wp.isEmpty()) {
            for (Player p : new ArrayList<>(wp)) {
                if (editor != null && editor.isEditing(p.getUniqueId())) {
                    if (!AdminMode.active(p)) {
                        editor.endEditing(p, true, false, "&c管理模式已关闭，已退出地图编辑并恢复");
                        continue;
                    }
                    if (p.getY() < BASE_Y - 12 || p.getY() < 40) editor.teleportToEditSpot(p);
                    continue;
                }
                // 跑酷世界一律不许飞（浮空护腿等被动会把 allowFlight 打开）
                if (p.isFlying()) p.setFlying(false);
                if (p.getAllowFlight()) p.setAllowFlight(false);
                // 外部传送进跑酷世界、没有会话的玩家掉下去：送回大厅，不要无限坠入虚空
                if (!sessions.containsKey(p.getUniqueId()) && (p.getY() < BASE_Y - 12 || p.getY() < 40)) {
                    Location lobby = lobbyLocation(pw);
                    lobby.setYaw(p.getLocation().getYaw());
                    lobby.setPitch(p.getLocation().getPitch());
                    p.teleport(lobby);
                    p.setFallDistance(0f);
                    p.setVelocity(new Vector(0, 0, 0));
                }
            }
        }
        for (Session s : sessions.isEmpty() ? List.<Session>of() : new ArrayList<>(sessions.values())) {
            if (sessions.get(s.uuid) != s) continue;
            Player p = Bukkit.getPlayer(s.uuid);
            if (p == null) continue;
            if (!isParkour(p.getWorld())) {
                sessions.remove(s.uuid);
                if (s.mode == Mode.RACE) dropFromRace(s, p, true);
                continue;
            }
            if (p.getY() < s.origin[1] - 12 || p.getY() < 40) {
                voidBack(p, s);
                continue;
            }
            if (s.mode == Mode.RACE) {
                Race r = s.race;
                if (r == null || r.ended || r.phase != RacePhase.RUNNING) continue;
            }
            if (s.finished) continue;
            Location l = p.getLocation();
            if (!s.started) {
                double dx = l.getX() - s.startLoc.getX(), dz = l.getZ() - s.startLoc.getZ();
                if (Math.hypot(dx, dz) <= 1.5 && Math.abs(l.getY() - s.startLoc.getY()) <= 0.3) continue;
                s.started = true;
                s.startMs = s.mode == Mode.RACE && s.race != null ? s.race.startMs : now;
                p.playSound(l, Sound.BLOCK_NOTE_BLOCK_PLING, 0.6f, 1.4f);
            }
            if (s.mode != Mode.PRACTICE && s.map.timeLimit > 0 && now - s.startMs > s.map.timeLimit * 1000L) {
                if (s.mode == Mode.RACE) raceTimeout(s, p);
                else {
                    title(p, "超时", "超过 " + s.map.timeLimit + " 秒", NamedTextColor.RED);
                    JiangHu.msg(p, "&c超时！「" + s.map.name + "」限时 " + s.map.timeLimit + " 秒，本次未完成");
                    leave(p, true);
                }
                continue;
            }
            // 检查点必须按顺序过
            if (s.nextCp < s.map.checkpoints.size()) {
                int[] cp = s.map.checkpoints.get(s.nextCp);
                double cx = s.origin[0] + cp[0] + 0.5, cy = s.origin[1] + cp[1], cz = s.origin[2] + cp[2] + 0.5;
                double dy = l.getY() - cy;
                if (Math.hypot(l.getX() - cx, l.getZ() - cz) <= 2.0 && dy >= -1 && dy <= 2) {
                    s.nextCp++;
                    s.lastCp = new Location(p.getWorld(), cx, cy, cz, s.map.spawnYaw, 0f);
                    s.notice = "检查点 " + s.nextCp + "/" + s.map.checkpoints.size();
                    s.noticeUntil = now + 1500;
                    p.playSound(l, Sound.ENTITY_EXPERIENCE_ORB_PICKUP, 0.8f, 1.2f);
                }
            }
            // 终点：还有检查点没过不算完成
            double fdy = l.getY() - s.finishLoc.getY();
            if (Math.hypot(l.getX() - s.finishLoc.getX(), l.getZ() - s.finishLoc.getZ()) <= 2.5 && fdy >= -1 && fdy <= 2) {
                int left = s.map.checkpoints.size() - s.nextCp;
                if (left > 0) {
                    if (now >= s.finishWarnAt) {
                        s.finishWarnAt = now + 2000;
                        JiangHu.msg(p, "&e还差 " + left + " 个检查点（下一个是第 " + (s.nextCp + 1) + " 个），不算完成");
                    }
                } else {
                    complete(s, p, now);
                    continue;
                }
            }
            if (now < s.noticeUntil) p.sendActionBar(Component.text(s.notice, NamedTextColor.YELLOW));
            else if (s.mode != Mode.PRACTICE && ticks % 5 == 0) p.sendActionBar(Component.text("用时 " + fmt(now - s.startMs), NamedTextColor.YELLOW));
        }
    }

    private void voidBack(Player p, Session s) {
        Location back = (s.lastCp != null ? s.lastCp : s.startLoc).clone();
        back.setYaw(p.getLocation().getYaw());
        back.setPitch(p.getLocation().getPitch());
        p.teleport(back);
        p.setFallDistance(0f);
        p.setVelocity(new Vector(0, 0, 0));
        p.playSound(back, Sound.ENTITY_ENDERMAN_TELEPORT, 0.6f, 1.2f);
        if (!s.finished) {
            s.notice = s.nextCp > 0 ? "掉下去了，回到上一个检查点" : "掉下去了，回到起点";
            s.noticeUntil = System.currentTimeMillis() + 1500;
        }
    }

    private void complete(Session s, Player p, long now) {
        long ms = Math.max(0, now - s.startMs);
        s.finished = true;
        s.finishMs = ms;
        s.lastCp = s.finishLoc.clone();
        if (s.mode == Mode.SOLO) {
            boolean isNew = recordSolo(p.getUniqueId(), s.map.id, p.getName(), ms);
            Long best = bestOf(p.getUniqueId(), s.map.id);
            title(p, "完成 " + fmt(ms), isNew ? "新纪录!" : "", NamedTextColor.GOLD);
            p.playSound(p.getLocation(), Sound.UI_TOAST_CHALLENGE_COMPLETE, 0.8f, 1f);
            if (isNew) JiangHu.msg(p, "&a完成「" + s.map.name + "」用时 " + fmt(ms) + "，新纪录！");
            else JiangHu.msg(p, "&a完成「" + s.map.name + "」用时 " + fmt(ms) + "（个人最佳 " + fmt(best == null ? ms : best) + "）");
        } else if (s.mode == Mode.PRACTICE) {
            title(p, "完成", "练习不计成绩", NamedTextColor.GOLD);
            p.playSound(p.getLocation(), Sound.UI_TOAST_CHALLENGE_COMPLETE, 0.8f, 1f);
            JiangHu.msg(p, "&a练习完成「" + s.map.name + "」（不计成绩）");
        } else if (s.mode == Mode.RACE) {
            raceFinish(s, p, ms);
        }
    }

    // ---------- 竞速 ----------
    private void raceJoin(Player p, ParkourMap map) {
        Race r = rooms.get(map.id);
        if (r != null && !r.ended) {
            if (r.phase != RacePhase.WAITING) {
                JiangHu.msg(p, "&e「" + map.name + "」正在比赛，等这场结束再加入");
                return;
            }
            if (r.racers.containsKey(p.getUniqueId())) {
                boolean owner = p.getUniqueId().equals(r.owner);
                JiangHu.msg(p, "&7你已经在竞速房（" + r.racers.size() + " 人）" + (owner ? "，发送 /parkour start 开始" : "，等房主开始"));
                return;
            }
        }
        World w = world();
        if (w == null) { JiangHu.msg(p, "&c跑酷世界创建失败，看服务器日志"); return; }
        int[] o = ensurePlaced(map);
        if (o == null) return;
        dropCurrent(p);
        rememberOrigin(p);
        Location st = startLocation(w, map, o);
        if (!enterParkour(p, st)) {
            JiangHu.msg(p, "&c传送失败，请稍后再试");
            return;
        }
        if (r == null || r.ended) {
            r = new Race(nextRaceId++, map, o, p);
            rooms.put(map.id, r);
            r.racers.put(p.getUniqueId(), new Racer(p));
            newSession(p, map, Mode.RACE, o, st, r);
            JiangHu.msg(p, "&a已创建「" + map.name + "」竞速房间（1 人），等待其他人加入。发送 &f/parkour start &a或菜单点「开始竞速」开始；5 分钟无人开始自动解散");
        } else {
            r.racers.put(p.getUniqueId(), new Racer(p));
            newSession(p, map, Mode.RACE, o, st, r);
            broadcastRace(r, "&e" + p.getName() + " 加入了竞速房（" + r.racers.size() + " 人）");
            JiangHu.msg(p, "&7已加入「" + map.name + "」竞速房，等房主发送 /parkour start");
        }
    }

    private void raceStart(Player p) {
        Session s = sessions.get(p.getUniqueId());
        if (s == null || s.mode != Mode.RACE || s.race == null || s.race.ended) {
            JiangHu.msg(p, "&7你不在竞速房里，先用 /parkour race <id> 开房或加入");
            return;
        }
        Race r = s.race;
        if (r.phase != RacePhase.WAITING) {
            JiangHu.msg(p, "&7比赛已经开始了");
            return;
        }
        if (!p.getUniqueId().equals(r.owner)) {
            Racer or = r.racers.get(r.owner);
            JiangHu.msg(p, "&7只有房主" + (or != null ? " " + or.name : "") + " 能开始比赛");
            return;
        }
        r.phase = RacePhase.COUNTDOWN;
        r.countdownStartMs = System.currentTimeMillis();
        r.lastCount = -1;
        broadcastRace(r, "&e3 秒后开始比赛！");
    }

    private void broadcastRace(Race r, String msg) {
        for (Racer x : r.racers.values()) {
            Player p = Bukkit.getPlayer(x.uuid);
            if (p != null) JiangHu.msg(p, msg);
        }
    }

    private void pinStart(Player p, Session s) {
        Location st = s.startLoc;
        Location cur = p.getLocation();
        float dyaw = ((cur.getYaw() - st.getYaw()) % 360f + 540f) % 360f - 180f;
        if (cur.getWorld() != st.getWorld() || cur.distanceSquared(st) > 0.0001
                || Math.abs(dyaw) > 0.1f || Math.abs(cur.getPitch() - st.getPitch()) > 0.1f) {
            p.teleport(st);
        }
        p.setVelocity(new Vector(0, 0, 0));
        p.setFallDistance(0f);
    }

    private void tickRaces(long now) {
        if (rooms.isEmpty()) return;
        for (Race r : new ArrayList<>(rooms.values())) {
            if (r.ended) continue;
            if (r.phase == RacePhase.WAITING) {
                if (now - r.createdMs > RACE_WAIT_MS) disbandRoom(r, "竞速房 5 分钟无人开始，已自动解散");
                continue;
            }
            if (r.phase == RacePhase.COUNTDOWN) {
                long elapsed = now - r.countdownStartMs;
                boolean go = elapsed >= 3000;
                int step = go ? 0 : (int) (3 - elapsed / 1000);
                if (step != r.lastCount) {
                    r.lastCount = step;
                    String txt = step == 0 ? "GO" : String.valueOf(step);
                    for (Racer x : r.racers.values()) {
                        if (x.left || x.failed) continue;
                        Player p = Bukkit.getPlayer(x.uuid);
                        if (p != null) title(p, txt, "准备起跑", step == 0 ? NamedTextColor.GREEN : NamedTextColor.GOLD);
                    }
                }
                // 倒计时期间固定在起点
                for (Racer x : r.racers.values()) {
                    if (x.left || x.failed) continue;
                    Player p = Bukkit.getPlayer(x.uuid);
                    Session s = sessions.get(x.uuid);
                    if (p != null && s != null && s.race == r) pinStart(p, s);
                }
                if (go) {
                    r.phase = RacePhase.RUNNING;
                    r.startMs = now;
                    for (Racer x : r.racers.values()) {
                        if (x.left || x.failed) continue;
                        Session s = sessions.get(x.uuid);
                        if (s != null && s.race == r) {
                            s.started = true;
                            s.startMs = now;
                        }
                    }
                    broadcastRace(r, "&a开始！");
                }
                checkRaceEnd(r);
            }
        }
    }

    private void dropFromRace(Session s, Player p, boolean left) {
        Race r = s.race;
        if (r == null || r.ended) return;
        UUID u = p.getUniqueId();
        Racer e = r.racers.get(u);
        if (e == null) return;
        if (r.phase == RacePhase.WAITING) {
            // 等待中直接移除；房主走了交给下一个人，没人了就关房
            r.racers.remove(u);
            broadcastRace(r, "&e" + p.getName() + " 离开了竞速房");
            if (u.equals(r.owner)) {
                UUID next = r.racers.isEmpty() ? null : r.racers.keySet().iterator().next();
                r.owner = next;
                if (next != null) broadcastRace(r, "&e" + r.racers.get(next).name + " 成为新房主");
            }
            if (r.racers.isEmpty()) closeRoom(r);
            return;
        }
        if (!e.finished && !e.failed && !e.left) {
            if (left) e.left = true; else e.failed = true;
            broadcastRace(r, "&e" + p.getName() + (left ? " 退出了比赛" : " 未完成比赛"));
        }
        if (u.equals(r.owner)) {
            UUID next = null;
            for (Racer x : r.racers.values()) if (!x.uuid.equals(u) && !x.left && !x.failed && !x.finished) { next = x.uuid; break; }
            if (next != null) {
                r.owner = next;
                broadcastRace(r, "&e" + r.racers.get(next).name + " 成为新房主");
            }
        }
        checkRaceEnd(r);
    }

    private void raceTimeout(Session s, Player p) {
        Race r = s.race;
        title(p, "超时", "超过 " + s.map.timeLimit + " 秒", NamedTextColor.RED);
        JiangHu.msg(p, "&c超时！本次竞速未完成");
        if (r != null && !r.ended && s.racer != null && !s.racer.finished && !s.racer.failed && !s.racer.left) {
            s.racer.failed = true;
            broadcastRace(r, "&c" + p.getName() + " 超时未完成");
        }
        leave(p, true);
    }

    /** 竞速名次：先比用时，同 tick 到达再比离终点中心的水平距离，再按名字/UUID 兜底，保证确定 */
    private static int compareFinish(Racer a, Racer b) {
        int c = Long.compare(a.finishMs, b.finishMs);
        if (c != 0) return c;
        c = Double.compare(a.finishDist, b.finishDist);
        if (c != 0) return c;
        c = a.name.compareToIgnoreCase(b.name);
        return c != 0 ? c : a.uuid.compareTo(b.uuid);
    }

    private void assignRanks(Race r) {
        List<Racer> done = new ArrayList<>();
        for (Racer x : r.racers.values()) if (x.finished) done.add(x);
        done.sort(ParkourManager::compareFinish);
        for (int i = 0; i < done.size(); i++) done.get(i).rank = i + 1;
    }

    private void raceFinish(Session s, Player p, long ms) {
        Race r = s.race;
        Racer e = s.racer;
        if (r == null || e == null || r.ended) return;
        if (e.finished || e.failed || e.left) return;
        Location l = p.getLocation();
        e.finished = true;
        e.finishMs = ms;
        e.finishDist = Math.hypot(l.getX() - s.finishLoc.getX(), l.getZ() - s.finishLoc.getZ());
        Map<UUID, Integer> before = new HashMap<>();
        for (Racer x : r.racers.values()) if (x.finished && x != e && x.rank > 0) before.put(x.uuid, x.rank);
        assignRanks(r);
        p.playSound(p.getLocation(), Sound.UI_TOAST_CHALLENGE_COMPLETE, 0.8f, 1f);
        title(p, "完成 " + fmt(ms), e.rank == 1 ? "冠军!" : "第 " + e.rank + " 名", NamedTextColor.GOLD);
        broadcastRace(r, "&6" + p.getName() + " 第 " + e.rank + " 名 用时 " + fmt(ms) + (e.rank == 1 ? "，获得冠军！" : ""));
        for (Racer x : r.racers.values()) {
            if (!x.finished || x == e) continue;
            Integer old = before.get(x.uuid);
            if (old != null && old != x.rank) {
                broadcastRace(r, "&6名次更正：" + x.name + " 第 " + x.rank + " 名 用时 " + fmt(x.finishMs));
            }
        }
        checkRaceEnd(r);
    }

    private void checkRaceEnd(Race r) {
        if (r.ended) return;
        if (r.phase != RacePhase.RUNNING) {
            boolean any = false;
            for (Racer x : r.racers.values()) if (!x.left && !x.failed) { any = true; break; }
            if (!any) closeRoom(r);
            return;
        }
        for (Racer x : r.racers.values()) if (!x.finished && !x.failed && !x.left) return;
        finishRace(r);
    }

    private void finishRace(Race r) {
        if (r.ended) return;
        r.ended = true;
        rooms.remove(r.map.id, r);
        List<Racer> done = new ArrayList<>(), rest = new ArrayList<>();
        for (Racer x : r.racers.values()) {
            if (x.finished) done.add(x); else rest.add(x);
        }
        assignRanks(r);
        done.sort(ParkourManager::compareFinish);
        broadcastRace(r, "&6竞速结束「" + r.map.name + "」：");
        if (done.isEmpty()) broadcastRace(r, "&7没有人完成");
        for (Racer x : done) broadcastRace(r, "&a第 " + x.rank + " 名 " + x.name + " " + fmt(x.finishMs));
        for (Racer x : rest) broadcastRace(r, "&7" + x.name + " 未完成");
    }

    private void closeRoom(Race r) {
        if (r.ended) return;
        r.ended = true;
        rooms.remove(r.map.id, r);
    }

    private void disbandRoom(Race r, String reason) {
        List<Player> inside = new ArrayList<>();
        for (UUID u : r.racers.keySet()) {
            Player p = Bukkit.getPlayer(u);
            if (p != null) inside.add(p);
        }
        broadcastRace(r, "&e" + reason);
        closeRoom(r);
        for (Player p : inside) {
            Session s = sessions.get(p.getUniqueId());
            if (s != null && s.race == r) leave(p, true);
        }
    }


    // ---------- 工具 ----------
    static String fmt(long ms) {
        long cs = Math.max(0, Math.round(ms / 10.0));
        return String.format(Locale.ROOT, "%02d:%02d.%02d", cs / 6000, (cs / 100) % 60, cs % 100);
    }

    private ParkourMap map(String id) {
        return id == null ? null : maps.get(id.toLowerCase(Locale.ROOT));
    }

    private void unknown(CommandSender sender, String id) {
        JiangHu.msg(sender, "&c找不到地图「" + id + "」。可用地图：" + String.join("、", maps.keySet()));
    }

    private boolean requirePlayer(CommandSender sender) {
        if (sender instanceof Player) return true;
        JiangHu.msg(sender, "&c这个命令只能在游戏里用");
        return false;
    }

    private boolean requireAdmin(CommandSender sender) {
        if (AdminMode.active(sender)) return true;
        JiangHu.msg(sender, "&c这个命令只有管理员能用（先在菜单里开启管理模式）");
        return false;
    }

    // ---------- 命令 ----------
    boolean command(CommandSender sender, String[] args) {
        String sub = args.length > 0 ? args[0].toLowerCase(Locale.ROOT) : "";
        Player p = sender instanceof Player pl ? pl : null;
        switch (sub) {
            case "", "menu", "菜单" -> {
                if (p != null) openMenu(p);
                else help(sender);
            }
            case "list", "列表" -> list(sender);
            case "play", "玩" -> {
                if (!requirePlayer(sender)) return true;
                if (args.length < 2) { JiangHu.msg(p, "&e/parkour play <地图id> [solo|practice]"); return true; }
                ParkourMap m = map(args[1]);
                if (m == null) { unknown(p, args[1]); return true; }
                boolean practice = false;
                if (args.length > 2) {
                    String mode = args[2].toLowerCase(Locale.ROOT);
                    if (mode.equals("practice") || mode.equals("练习")) practice = true;
                    else if (!mode.equals("solo") && !mode.equals("单人") && !mode.equals("计时")) {
                        JiangHu.msg(p, "&e模式只能是 solo（单人计时）或 practice（练习）");
                        return true;
                    }
                }
                play(p, m, practice);
            }
            case "race", "竞速" -> {
                if (!requirePlayer(sender)) return true;
                if (args.length < 2) { JiangHu.msg(p, "&e/parkour race <地图id>"); return true; }
                ParkourMap m = map(args[1]);
                if (m == null) { unknown(p, args[1]); return true; }
                raceJoin(p, m);
            }
            case "start", "开始" -> {
                if (!requirePlayer(sender)) return true;
                raceStart(p);
            }
            case "leave", "退出" -> {
                if (!requirePlayer(sender)) return true;
                if (!isParkour(p.getWorld()) && !sessions.containsKey(p.getUniqueId()) && !savedOrigin.containsKey(p.getUniqueId())) {
                    JiangHu.msg(p, "&7你不在跑酷里");
                    return true;
                }
                leave(p, true);
                JiangHu.msg(p, "&7已退出跑酷");
            }
            case "pb", "最佳" -> {
                if (!requirePlayer(sender)) return true;
                pb(p);
            }
            case "top", "排行" -> {
                if (args.length < 2) { JiangHu.msg(sender, "&e/parkour top <地图id>"); return true; }
                ParkourMap m = map(args[1]);
                if (m == null) { unknown(sender, args[1]); return true; }
                top(sender, m);
            }
            case "info", "信息" -> {
                if (args.length < 2) { JiangHu.msg(sender, "&e/parkour info <地图id>"); return true; }
                ParkourMap m = map(args[1]);
                if (m == null) { unknown(sender, args[1]); return true; }
                info(sender, p, m);
            }
            case "coords", "坐标" -> {
                if (args.length < 2) { JiangHu.msg(sender, "&e/parkour coords <地图id>"); return true; }
                ParkourMap m = map(args[1]);
                if (m == null) { unknown(sender, args[1]); return true; }
                coords(sender, m);
            }
            case "linkscan", "扫描链接" -> {
                if (!requireAdmin(sender)) return true;
                importer.rescanNow(sender);
            }
            case "mapedit", "编辑地图" -> {
                if (!requireAdmin(sender)) return true;
                if (!requirePlayer(sender)) return true;
                if (args.length < 2) { JiangHu.msg(p, "&e/parkour mapedit <草稿id 或 导入地图id>"); return true; }
                editor.startEdit(p, args[1]);
            }
            case "mapset", "设置标记" -> {
                if (!requireAdmin(sender)) return true;
                if (!requirePlayer(sender)) return true;
                if (args.length < 2) { JiangHu.msg(p, "&e/parkour mapset start|cp|finish"); return true; }
                editor.setMarker(p, args[1]);
            }
            case "mapsave", "保存地图" -> {
                if (!requireAdmin(sender)) return true;
                if (!requirePlayer(sender)) return true;
                editor.save(p);
            }
            case "mapcancel", "取消导入" -> {
                if (!requireAdmin(sender)) return true;
                if (!requirePlayer(sender)) return true;
                boolean confirm = args.length >= 2 && (args[1].equalsIgnoreCase("confirm") || args[1].equals("确认"));
                editor.commandCancel(p, confirm);
            }
            case "mapdelete", "删除地图" -> {
                if (!requireAdmin(sender)) return true;
                if (args.length < 2) { JiangHu.msg(sender, "&e/parkour mapdelete <地图id>"); return true; }
                editor.deleteImportedMap(sender, args[1]);
            }
            case "mapretry", "重试链接" -> {
                if (!requireAdmin(sender)) return true;
                if (args.length < 2) { JiangHu.msg(sender, "&e/parkour mapretry <行号 或 完整链接>"); return true; }
                importer.retryArg(sender, args[1]);
            }
            default -> help(sender);
        }
        return true;
    }

    private void list(CommandSender sender) {
        JiangHu.msg(sender, "&6跑酷地图（" + maps.size() + " 张）：");
        UUID u = sender instanceof Player p ? p.getUniqueId() : null;
        for (ParkourMap m : maps.values()) {
            Long best = u == null ? null : bestOf(u, m.id);
            Race r = rooms.get(m.id);
            String race = "";
            if (r != null && !r.ended) race = r.phase == RacePhase.WAITING ? " [竞速等待中 " + r.racers.size() + " 人]" : " [竞速中]";
            JiangHu.msg(sender, "&f" + m.id + " &7" + m.name + "（" + m.difficulty + "） "
                    + (best == null ? "未通关" : "最佳 " + fmt(best)) + race);
        }
    }

    private void pb(Player p) {
        List<String> lines = new ArrayList<>();
        synchronized (this) {
            PlayerRecord r = records.get(p.getUniqueId());
            if (r != null) for (ParkourMap m : maps.values()) {
                MapRecord mr = r.maps.get(m.id);
                if (mr != null && mr.finishes > 0)
                    lines.add("&f" + m.name + " &7（" + m.id + "）最佳 " + fmt(mr.best) + "，通关 " + mr.finishes + " 次");
            }
        }
        if (lines.isEmpty()) {
            JiangHu.msg(p, "&7还没有通关记录，发送 /parkour play <地图id> 开始");
            return;
        }
        JiangHu.msg(p, "&6你的跑酷最佳：");
        for (String line : lines) JiangHu.msg(p, line);
    }

    private List<String> topLines(String mapId, int limit) {
        List<String> names = new ArrayList<>();
        List<Long> bests = new ArrayList<>();
        synchronized (this) {
            for (PlayerRecord r : records.values()) {
                MapRecord mr = r.maps.get(mapId);
                if (mr == null || mr.finishes <= 0 || mr.best <= 0) continue;
                names.add(r.name == null || r.name.isBlank() ? "?" : r.name);
                bests.add(mr.best);
            }
        }
        List<Integer> order = new ArrayList<>();
        for (int i = 0; i < names.size(); i++) order.add(i);
        order.sort((a, b) -> {
            int c = Long.compare(bests.get(a), bests.get(b));
            return c != 0 ? c : names.get(a).compareToIgnoreCase(names.get(b));
        });
        List<String> out = new ArrayList<>();
        for (int i = 0; i < order.size() && i < limit; i++) {
            int k = order.get(i);
            out.add((i + 1) + ". " + names.get(k) + " " + fmt(bests.get(k)));
        }
        return out;
    }

    private void top(CommandSender sender, ParkourMap m) {
        List<String> lines = topLines(m.id, 10);
        JiangHu.msg(sender, "&6「" + m.name + "」前 10 名：" + (lines.isEmpty() ? "还没有通关记录" : ""));
        for (String line : lines) JiangHu.msg(sender, "&f" + line);
    }

    private void info(CommandSender sender, Player p, ParkourMap m) {
        JiangHu.msg(sender, "&6" + m.name + " &7（" + m.id + "）");
        JiangHu.msg(sender, "&7难度：" + m.difficulty + " · 标签：" + String.join("、", m.tags));
        JiangHu.msg(sender, "&7简介：" + m.description);
        JiangHu.msg(sender, "&7限时：" + (m.timeLimit > 0 ? m.timeLimit + " 秒" : "不限") + " · 检查点 " + m.checkpoints.size() + " 个");
        if (p != null) {
            Long best = bestOf(p.getUniqueId(), m.id);
            JiangHu.msg(sender, "&7个人最佳：" + (best == null ? "未通关" : fmt(best)));
        }
        List<String> top3 = topLines(m.id, 3);
        if (top3.isEmpty()) JiangHu.msg(sender, "&7前 3 名：还没有人通关");
        else {
            JiangHu.msg(sender, "&7前 3 名：");
            for (String line : top3) JiangHu.msg(sender, "&f" + line);
        }
    }

    private void coords(CommandSender sender, ParkourMap m) {
        int[] o = ensurePlaced(m);
        if (o == null) {
            sender.sendMessage("parkour world unavailable");
            return;
        }
        StringBuilder sb = new StringBuilder("coords ").append(m.id);
        sb.append(" base ").append(o[0]).append(' ').append(o[1]).append(' ').append(o[2]);
        sb.append(" start ").append(o[0] + m.start[0]).append(' ').append(o[1] + m.start[1]).append(' ').append(o[2] + m.start[2]);
        sb.append(" finish ").append(o[0] + m.finish[0]).append(' ').append(o[1] + m.finish[1]).append(' ').append(o[2] + m.finish[2]);
        sb.append(" checkpoints ");
        if (m.checkpoints.isEmpty()) sb.append('-');
        else for (int i = 0; i < m.checkpoints.size(); i++) {
            int[] cp = m.checkpoints.get(i);
            if (i > 0) sb.append(';');
            sb.append(o[0] + cp[0]).append(' ').append(o[1] + cp[1]).append(' ').append(o[2] + cp[2]);
        }
        sender.sendMessage(sb.toString());
    }

    private void help(CommandSender sender) {
        JiangHu.msg(sender, "&e跑酷世界命令：");
        JiangHu.msg(sender, "&f/parkour &7打开跑酷菜单；/parkour list 看全部地图");
        JiangHu.msg(sender, "&f/parkour play <id> [solo|practice] &7单人计时或练习（默认 solo）");
        JiangHu.msg(sender, "&f/parkour race <id> &7开竞速房或加入等待中的房间；/parkour start 房主开始");
        JiangHu.msg(sender, "&f/parkour leave &7退出跑酷；/parkour pb 个人最佳；/parkour top <id> 排行；/parkour info <id> 地图详情");
        JiangHu.msg(sender, "&7管理员：/parkour linkscan 检查链接；/parkour mapedit <id> 编辑起终点；/parkour mapset start|cp|finish；/parkour mapsave；/parkour mapcancel；/parkour mapdelete <id>；/parkour mapretry <行号或链接>");
    }

    void openMenu(Player p) {
        if (plugin.dialogMenus() != null && plugin.dialogMenus().supported(p) && !maps.isEmpty()) openDialog(p, 0);
        else chatMenu(p);
    }

    private static NamedTextColor difficultyColor(String d) {
        if ("入门".equals(d)) return NamedTextColor.GREEN;
        if ("高手".equals(d)) return NamedTextColor.RED;
        return NamedTextColor.GOLD;
    }

    /** 原生 Dialog 主菜单：身体显示个人 PB 概览，按钮每页最多 6 张图 + 上一页/下一页/关闭 */
    private void openDialog(Player p, int page) {
        DialogMenus dm = plugin.dialogMenus();
        List<ParkourMap> list = new ArrayList<>(maps.values());
        int pages = Math.max(1, (list.size() + PAGE - 1) / PAGE);
        final int cur = Math.max(0, Math.min(page, pages - 1));
        List<DialogBody> body = new ArrayList<>();
        int cleared = 0;
        for (ParkourMap m : list) {
            Long b = bestOf(p.getUniqueId(), m.id);
            if (b == null) continue;
            cleared++;
            body.add(DialogMenus.line(m.name + "：" + fmt(b)));
        }
        body.add(0, DialogMenus.line("共 " + list.size() + " 张图，已通关 " + cleared + " 张"));
        if (cleared == 0) body.add(DialogMenus.line("个人最佳：还没有通关记录，选一张图开始吧"));
        body.add(DialogMenus.line("点一张图进入：单人计时、练习或竞速（第 " + (cur + 1) + "/" + pages + " 页）"));
        List<ActionButton> buttons = new ArrayList<>();
        int from = cur * PAGE;
        for (int i = from; i < Math.min(list.size(), from + PAGE); i++) {
            ParkourMap m = list.get(i);
            Long b = bestOf(p.getUniqueId(), m.id);
            String tip = (b == null ? "未通关" : "个人最佳 " + fmt(b)) + " · " + String.join("、", m.tags);
            buttons.add(dm.button(m.name + " · " + m.difficulty, tip, difficultyColor(m.difficulty), () -> openMapDialog(p, m)));
        }
        if (cur > 0) buttons.add(dm.button("上一页", null, NamedTextColor.GRAY, () -> openDialog(p, cur - 1)));
        if (cur + 1 < pages) buttons.add(dm.button("下一页", "第 " + (cur + 2) + "/" + pages + " 页", NamedTextColor.GRAY, () -> openDialog(p, cur + 1)));
        buttons.add(dm.button("关闭", null, NamedTextColor.GRAY, () -> {}));
        dm.show(p, "跑酷世界", body, buttons);
    }

    /** 单张地图子页：简介、限时、个人最佳、前 3 名和操作按钮 */
    private void openMapDialog(Player p, ParkourMap m) {
        DialogMenus dm = plugin.dialogMenus();
        List<DialogBody> body = new ArrayList<>();
        body.add(DialogMenus.line("难度：" + m.difficulty + " · 标签：" + String.join("、", m.tags)));
        body.add(DialogMenus.line("简介：" + m.description));
        body.add(DialogMenus.line("限时：" + (m.timeLimit > 0 ? m.timeLimit + " 秒" : "不限") + " · 检查点 " + m.checkpoints.size() + " 个"));
        Long b = bestOf(p.getUniqueId(), m.id);
        body.add(DialogMenus.line("个人最佳：" + (b == null ? "未通关" : fmt(b))));
        List<String> top3 = topLines(m.id, 3);
        if (top3.isEmpty()) body.add(DialogMenus.line("前 3 名：还没有人通关"));
        else for (String line : top3) body.add(DialogMenus.line("排行 " + line));
        Race r = rooms.get(m.id);
        boolean waiting = r != null && !r.ended && r.phase == RacePhase.WAITING;
        boolean racing = r != null && !r.ended && r.phase != RacePhase.WAITING;
        List<ActionButton> buttons = new ArrayList<>();
        buttons.add(dm.button("单人计时", "从起点出发，记录个人最佳", NamedTextColor.GREEN,
                () -> plugin.run(p, "parkour play " + m.id + " solo")));
        buttons.add(dm.button("练习", "不限时、不计时、不记成绩", NamedTextColor.AQUA,
                () -> plugin.run(p, "parkour play " + m.id + " practice")));
        buttons.add(dm.button(waiting ? "竞速（加入房间）" : racing ? "竞速（比赛中）" : "竞速（开房）",
                racing ? "这张图正在比赛，结束后才能开新房" : "3 秒倒计时同时起跑，按用时排名", NamedTextColor.GOLD,
                () -> plugin.run(p, "parkour race " + m.id)));
        if (waiting && p.getUniqueId().equals(r.owner)) {
            buttons.add(dm.button("开始竞速", "所有人在起点同时起跑", NamedTextColor.GREEN,
                    () -> plugin.run(p, "parkour start")));
        }
        buttons.add(dm.button("查看排行", "把前 10 名发到聊天栏", NamedTextColor.WHITE,
                () -> plugin.run(p, "parkour top " + m.id)));
        buttons.add(dm.button("返回", null, NamedTextColor.GRAY, () -> openDialog(p, 0)));
        dm.show(p, m.name, body, buttons);
    }

    private void chatMenu(Player p) {
        JiangHu.msg(p, "&6跑酷世界（" + maps.size() + " 张图）：");
        for (ParkourMap m : maps.values()) {
            Long best = bestOf(p.getUniqueId(), m.id);
            Component line = Component.text(" - " + m.name + "（" + m.difficulty + "）", NamedTextColor.WHITE)
                    .append(Component.text("  [计时]", NamedTextColor.GREEN).clickEvent(ClickEvent.runCommand("/parkour play " + m.id + " solo")))
                    .append(Component.text(" [练习]", NamedTextColor.AQUA).clickEvent(ClickEvent.runCommand("/parkour play " + m.id + " practice")))
                    .append(Component.text(" [竞速]", NamedTextColor.GOLD).clickEvent(ClickEvent.runCommand("/parkour race " + m.id)))
                    .append(Component.text(" [详情]", NamedTextColor.YELLOW).clickEvent(ClickEvent.runCommand("/parkour info " + m.id)))
                    .append(Component.text(best == null ? "  未通关" : "  最佳 " + fmt(best), NamedTextColor.GRAY));
            JiangHu.msg(p, line);
        }
        JiangHu.msg(p, "&7/parkour leave 退出；/parkour pb 个人最佳；/parkour start 房主开始竞速");
    }

    // ---------- 事件：跑酷世界里禁止破坏、伤害、刷怪、换模式 ----------
    @EventHandler(ignoreCancelled = true)
    public void onBreak(BlockBreakEvent e) {
        if (isParkour(e.getBlock().getWorld())) e.setCancelled(true);
    }

    @EventHandler(ignoreCancelled = true)
    public void onPlace(BlockPlaceEvent e) {
        if (isParkour(e.getBlock().getWorld())) e.setCancelled(true);
    }

    @EventHandler(ignoreCancelled = true)
    public void onDamage(EntityDamageEvent e) {
        if (isParkour(e.getEntity().getWorld())) e.setCancelled(true);
    }

    @EventHandler(ignoreCancelled = true)
    public void onFood(FoodLevelChangeEvent e) {
        if (e.getEntity() instanceof Player && isParkour(e.getEntity().getWorld())) e.setCancelled(true);
    }

    @EventHandler(ignoreCancelled = true)
    public void onDrop(PlayerDropItemEvent e) {
        if (isParkour(e.getPlayer().getWorld())) e.setCancelled(true);
    }

    @EventHandler(ignoreCancelled = true)
    public void onPickup(EntityPickupItemEvent e) {
        if (e.getEntity() instanceof Player && isParkour(e.getEntity().getWorld())) e.setCancelled(true);
    }

    @EventHandler(ignoreCancelled = true)
    public void onCreatureSpawn(CreatureSpawnEvent e) {
        if (e.getLocation() != null && isParkour(e.getLocation().getWorld())) e.setCancelled(true);
    }

    /** 跑酷世界里禁止一切非 PHYSICAL 交互（右键道具/方块、左键等）；PHYSICAL 留给压力板之类 */
    @EventHandler(priority = EventPriority.LOWEST, ignoreCancelled = false)
    public void onInteract(PlayerInteractEvent e) {
        if (e.getAction() == Action.PHYSICAL) return;
        Player p = e.getPlayer();
        if (!isParkour(p.getWorld())) return;
        e.setCancelled(true);
        if (editor != null && editor.isEditing(p.getUniqueId())
                && (e.getAction() == Action.RIGHT_CLICK_AIR || e.getAction() == Action.RIGHT_CLICK_BLOCK)
                && e.getHand() == org.bukkit.inventory.EquipmentSlot.HAND) {
            editor.onRightClick(p);
        }
    }

    /** 跑酷世界里禁止起飞/二段跳（浮空护腿等被动会打开 allowFlight）；地图编辑期间允许临时飞行 */
    @EventHandler(priority = EventPriority.LOWEST, ignoreCancelled = false)
    public void onToggleFlight(PlayerToggleFlightEvent e) {
        Player p = e.getPlayer();
        if (!isParkour(p.getWorld())) return;
        if (editor != null && editor.isEditing(p.getUniqueId())) return;
        e.setCancelled(true);
        p.setFlying(false);
        p.setAllowFlight(false);
    }

    /** 跑酷世界里禁止末影珍珠/紫颂果传送（跨世界或世界内都禁） */
    @EventHandler(priority = EventPriority.LOWEST, ignoreCancelled = false)
    public void onTeleport(PlayerTeleportEvent e) {
        PlayerTeleportEvent.TeleportCause cause = e.getCause();
        boolean pearl = cause == PlayerTeleportEvent.TeleportCause.ENDER_PEARL;
        boolean chorus = cause == PlayerTeleportEvent.TeleportCause.CHORUS_FRUIT
                || cause == PlayerTeleportEvent.TeleportCause.CONSUMABLE_EFFECT; // 26.3 紫颂果走 CONSUMABLE_EFFECT
        if (!pearl && !chorus) return;
        Location to = e.getTo();
        if (isParkour(e.getFrom().getWorld()) || (to != null && isParkour(to.getWorld()))) e.setCancelled(true);
    }

    @EventHandler(ignoreCancelled = true)
    public void onGameModeChange(PlayerGameModeChangeEvent e) {
        Player p = e.getPlayer();
        if (isParkour(p.getWorld()) && e.getNewGameMode() != GameMode.ADVENTURE) {
            e.setCancelled(true);
            JiangHu.msg(p, "&7跑酷世界里只能用冒险模式");
        }
    }

    @EventHandler
    public void onChangedWorld(PlayerChangedWorldEvent e) {
        Player p = e.getPlayer();
        boolean fromParkour = isParkour(e.getFrom());
        boolean toParkour = isParkour(p.getWorld());
        if (editor != null && editor.isEditing(p.getUniqueId())) {
            if (toParkour) {
                if (p.getGameMode() != GameMode.ADVENTURE) p.setGameMode(GameMode.ADVENTURE);
                p.setPlayerTime(6000, false);
                return;
            }
            if (fromParkour) editor.endEditing(p, false, false, "&7离开了跑酷世界，已退出地图编辑");
        }
        if (fromParkour && !toParkour) {
            // 玩家自己用别的方式离开跑酷世界：清理会话和原位置记录
            Session s = sessions.remove(p.getUniqueId());
            if (s != null && s.mode == Mode.RACE) dropFromRace(s, p, true);
            p.resetPlayerTime();
            Origin o = savedOrigin.remove(p.getUniqueId());
            if (o != null) {
                if (p.getGameMode() != o.mode) p.setGameMode(o.mode);
                p.setAllowFlight(o.fly);
                if (o.fly && o.flying) p.setFlying(true);
            }
            clearReturn(p.getUniqueId());
        } else if (toParkour) {
            if (!sessions.containsKey(p.getUniqueId()) && !savedOrigin.containsKey(p.getUniqueId())) {
                // 外部传送进跑酷世界：记一个大致原位置（来的世界出生点），leave 时能回去
                savedOrigin.put(p.getUniqueId(), new Origin(e.getFrom().getSpawnLocation(), p.getGameMode(), p.getAllowFlight(), p.isFlying()));
            }
            if (p.getGameMode() != GameMode.ADVENTURE) p.setGameMode(GameMode.ADVENTURE);
            p.setAllowFlight(false);
            p.setFlying(false);
            p.setPlayerTime(6000, false);
        }
    }

    @EventHandler
    public void onJoin(PlayerJoinEvent e) {
        Player p = e.getPlayer();
        if (!isParkour(p.getWorld())) return;
        Bukkit.getScheduler().runTask(plugin, () -> {
            if (!p.isOnline() || !isParkour(p.getWorld()) || sessions.containsKey(p.getUniqueId())) return;
            // 重开服后还在跑酷世界（没有会话）：送回下线时保存的原位置，没有就送回主世界出生点
            Origin o = takeReturn(p);
            if (o != null) {
                p.teleport(o.loc.clone());
                if (p.getGameMode() != o.mode) p.setGameMode(o.mode);
                p.setAllowFlight(o.fly);
                if (o.fly && o.flying) p.setFlying(true);
                p.resetPlayerTime();
                JiangHu.msg(p, "&7已离开跑酷世界，送回你下线前的位置");
                return;
            }
            World main = Bukkit.getWorlds().get(0);
            p.teleport(main.getSpawnLocation());
            if (p.getGameMode() == GameMode.ADVENTURE) p.setGameMode(GameMode.SURVIVAL);
            p.resetPlayerTime();
            JiangHu.msg(p, "&7你在跑酷世界但没有进行中的会话，已送回主世界出生点");
        });
    }

    @EventHandler
    public void onQuit(PlayerQuitEvent e) {
        Player p = e.getPlayer();
        if (editor != null) editor.onQuit(p);
        Session s = sessions.remove(p.getUniqueId());
        if (s != null && s.mode == Mode.RACE) dropFromRace(s, p, true);
        if (savedOrigin.containsKey(p.getUniqueId())) saveReturn(p.getUniqueId());
        savedOrigin.remove(p.getUniqueId());
    }

    @EventHandler
    public void onRespawn(PlayerRespawnEvent e) {
        Player p = e.getPlayer();
        Location respawn = e.getRespawnLocation();
        boolean inParkour = isParkour(p.getWorld()) || (respawn != null && isParkour(respawn.getWorld()));
        if (!inParkour) return;
        Session s = sessions.remove(p.getUniqueId());
        if (s != null && s.mode == Mode.RACE) dropFromRace(s, p, true);
        Origin o = savedOrigin.remove(p.getUniqueId());
        World dest = o == null ? null : Bukkit.getWorld(o.loc.getWorld().getName());
        if (dest != null) {
            e.setRespawnLocation(o.loc.clone());
            GameMode mode = o.mode;
            Bukkit.getScheduler().runTask(plugin, () -> {
                if (p.isOnline() && p.getGameMode() != mode) p.setGameMode(mode);
                p.resetPlayerTime();
            });
        } else {
            e.setRespawnLocation(Bukkit.getWorlds().get(0).getSpawnLocation());
            Bukkit.getScheduler().runTask(plugin, () -> {
                if (p.isOnline() && p.getGameMode() == GameMode.ADVENTURE) p.setGameMode(GameMode.SURVIVAL);
                p.resetPlayerTime();
            });
        }
    }
}
