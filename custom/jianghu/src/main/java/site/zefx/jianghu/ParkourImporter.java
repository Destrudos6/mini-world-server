package site.zefx.jianghu;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonNull;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

import org.bukkit.Bukkit;
import org.bukkit.World;
import org.bukkit.command.CommandSender;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.entity.Player;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.net.URI;
import java.net.URISyntaxException;
import java.net.URLDecoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.net.http.HttpTimeoutException;
import java.nio.charset.StandardCharsets;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.Files;
import java.nio.file.StandardCopyOption;
import java.security.MessageDigest;
import java.time.Duration;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.logging.Level;
import java.util.zip.GZIPInputStream;

/**
 * 跑酷地图链接导入：
 * plugins/MiniWorld/parkour/links.txt（管理员在面板里编辑，每行一个直接下载链接），
 * 启用后稍等片刻自动扫描一次，之后每 10 秒看文件有没有改；下载和格式转换在异步线程，放方块/写文件在主线程。
 * 状态记在 links-state.yml；带起终点的 JSON 直接变成可玩地图，纯方块文件变成草稿（drafts/*.json + 已放到跑酷世界的方块）。
 */
final class ParkourImporter {
    static final String LINKS_TEMPLATE = """
            # 跑酷地图导入链接（UTF-8，每行一个）
            # 在面板的文件管理里编辑本文件（plugins/MiniWorld/parkour/links.txt），保存后约 10 秒自动检查。
            # 每行格式：直接下载链接 | 地图名字 | 难度    （后面的名字和难度都可以省略，用 | 分隔）
            #   - 链接必须是 http:// 或 https:// 开头，指向文件本身（不是网页）。
            #   - 地图名字 1~16 个字；不写就用链接文件名（去掉扩展名）。
            #   - 难度只能写：入门 / 进阶 / 高手；不写默认进阶。
            # 支持格式（按文件内容识别，不看扩展名）：
            #   JSON 跑酷地图：必须带合法的 palette、layers、start 和 finish，导入后直接可玩
            #   Sponge .schem（v2 / v3）、原版结构 .nbt、Litematica .litematic：纯方块文件会变成草稿，等管理员设置起终点
            # 危险方块（命令方块、TNT、刷怪笼等）和水/岩浆会自动清除；方块实体（箱子里的东西、告示牌文字等）不保留。
            # 以 # 开头的行和空行会被忽略；删掉一行不会删除已经导入的地图。
            #
            # 例子：
            # https://example.com/my-map.json
            # https://example.com/course.schem | 森林跳跃 | 高手
            """;

    static final class Draft {
        String id, name, difficulty, sourceUrl, format, warning;
        int sx, sy, sz;
        Map<Character, String> palette = new LinkedHashMap<>();
        List<List<String>> layers = new ArrayList<>();
        int[] origin;
        int[] start;
        List<int[]> checkpoints = new ArrayList<>();
        int[] finish;
        float spawnYaw;
    }

    private static final class State {
        String line, url, name, difficulty, status, mapId, error, warning;
        long time;
    }

    private static final class ParsedLine {
        int lineNo;
        String raw, line, hash, url, derivedName, nameOverride, difficultyOverride;
        String error;

        String displayName() {
            if (nameOverride != null) return nameOverride;
            if (derivedName != null) return derivedName;
            return line != null ? line : "第 " + lineNo + " 行";
        }

        String difficulty() {
            return difficultyOverride != null ? difficultyOverride : "进阶";
        }
    }

    static final class LinkStatus {
        public int lineNo;
        public String raw, hash, url, name, difficulty, status, statusText, error, warning, mapId;
        public boolean retryable;
    }

    private final ParkourManager pk;
    private final JiangHu plugin;
    private final File dir, mapsDir, draftsDir, linksFile, stateFile;
    private final Map<String, State> states = new HashMap<>();
    private static final long BODY_TIMEOUT_MS = Math.max(200L,
            Long.getLong("miniworld.parkour.downloadTimeoutMs", 30_000L));
    private final Map<String, Draft> drafts = new LinkedHashMap<>();
    private final Set<String> inflight = ConcurrentHashMap.newKeySet();
    private final Set<InputStream> activeStreams = ConcurrentHashMap.newKeySet();
    private final ScheduledExecutorService watchdog = Executors.newSingleThreadScheduledExecutor(r -> {
        Thread t = new Thread(r, "MiniWorld-ParkourDownload");
        t.setDaemon(true);
        return t;
    });
    private final HttpClient http;
    private String lastFingerprint;
    private String savedFingerprint;
    private int scanTask = -1;
    private volatile boolean closed;

    ParkourImporter(ParkourManager pk) {
        this.pk = pk;
        this.plugin = pk.plugin;
        this.dir = new File(plugin.getDataFolder(), "parkour");
        this.mapsDir = new File(dir, "maps");
        this.draftsDir = new File(dir, "drafts");
        this.linksFile = new File(dir, "links.txt");
        this.stateFile = new File(dir, "links-state.yml");
        this.http = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(15))
                .followRedirects(HttpClient.Redirect.NEVER).build();
        try {
            if (!dir.isDirectory() && !dir.mkdirs()) plugin.getLogger().warning("创建跑酷目录失败：" + dir);
            if (!mapsDir.isDirectory()) mapsDir.mkdirs();
            if (!draftsDir.isDirectory()) draftsDir.mkdirs();
            if (!linksFile.exists()) Files.writeString(linksFile.toPath(), LINKS_TEMPLATE, StandardCharsets.UTF_8);
        } catch (IOException e) {
            plugin.getLogger().warning("初始化跑酷链接文件失败：" + e.getMessage());
        }
        loadStates();
        loadDrafts();
    }

    void start() {
        if (closed) return;
        scanTask = Bukkit.getScheduler().runTaskTimer(plugin, () -> scan(false), 40L, 200L).getTaskId();
    }

    void shutdown() {
        closed = true;
        if (scanTask != -1) Bukkit.getScheduler().cancelTask(scanTask);
        scanTask = -1;
        for (InputStream in : activeStreams) closeQuietly(in);
        activeStreams.clear();
        watchdog.shutdownNow();
        http.shutdownNow();
        inflight.clear();
    }

    private static void closeQuietly(InputStream in) {
        if (in == null) return;
        try {
            in.close();
        } catch (IOException ignored) {
        }
    }

    private static String timeoutText() {
        return Math.max(1L, (BODY_TIMEOUT_MS + 999L) / 1000L) + " 秒";
    }

    // ---------- 持久化 ----------
    private void loadStates() {
        states.clear();
        if (!stateFile.exists()) return;
        YamlConfiguration y = YamlConfiguration.loadConfiguration(stateFile);
        savedFingerprint = y.getString("fingerprint", null);
        lastFingerprint = savedFingerprint;
        ConfigurationSection sec = y.getConfigurationSection("lines");
        if (sec == null) return;
        for (String k : sec.getKeys(false)) {
            ConfigurationSection c = sec.getConfigurationSection(k);
            if (c == null) continue;
            State s = new State();
            s.line = c.getString("line");
            s.url = c.getString("url");
            s.name = c.getString("name");
            s.difficulty = c.getString("difficulty");
            s.status = c.getString("status", "error");
            s.mapId = c.getString("mapId");
            s.error = c.getString("error");
            s.warning = c.getString("warning");
            s.time = c.getLong("time", 0);
            states.put(k, s);
        }
    }

    private synchronized void saveStates() {
        YamlConfiguration y = new YamlConfiguration();
        if (lastFingerprint != null) y.set("fingerprint", lastFingerprint);
        for (var e : states.entrySet()) {
            String p = "lines." + e.getKey() + ".";
            State s = e.getValue();
            if (s.line != null) y.set(p + "line", s.line);
            if (s.url != null) y.set(p + "url", s.url);
            if (s.name != null) y.set(p + "name", s.name);
            if (s.difficulty != null) y.set(p + "difficulty", s.difficulty);
            if (s.status != null) y.set(p + "status", s.status);
            if (s.mapId != null) y.set(p + "mapId", s.mapId);
            if (s.error != null) y.set(p + "error", s.error);
            if (s.warning != null) y.set(p + "warning", s.warning);
            y.set(p + "time", s.time);
        }
        try {
            if (stateFile.getParentFile() != null) stateFile.getParentFile().mkdirs();
            File tmp = new File(stateFile.getParentFile(), stateFile.getName() + ".tmp");
            try {
                y.save(tmp);
                moveReplace(tmp, stateFile);
            } catch (IOException ex) {
                tmp.delete();
                throw ex;
            }
            savedFingerprint = lastFingerprint;
        } catch (IOException ex) {
            plugin.getLogger().warning("保存 links-state.yml 失败：" + ex.getMessage());
        }
    }

    private static void moveReplace(File tmp, File target) throws IOException {
        try {
            Files.move(tmp.toPath(), target.toPath(), StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
        } catch (AtomicMoveNotSupportedException e) {
            Files.move(tmp.toPath(), target.toPath(), StandardCopyOption.REPLACE_EXISTING);
        }
    }

    private static void writeAtomic(File file, String content) throws IOException {
        if (file.getParentFile() != null) file.getParentFile().mkdirs();
        File tmp = new File(file.getParentFile(), file.getName() + ".tmp");
        try {
            Files.writeString(tmp.toPath(), content, StandardCharsets.UTF_8);
            moveReplace(tmp, file);
        } catch (IOException e) {
            tmp.delete();
            throw e;
        }
    }

    private void loadDrafts() {
        drafts.clear();
        File[] files = draftsDir.listFiles((d, n) -> n.endsWith(".json"));
        if (files == null) return;
        java.util.Arrays.sort(files, java.util.Comparator.comparing(File::getName));
        for (File f : files) {
            String fn = f.getName();
            try {
                Draft d = parseDraft(f);
                if (!fn.equals(d.id + ".json"))
                    throw new IllegalArgumentException("文件名和 id 不一致");
                if (drafts.containsKey(d.id) || pk.hasMap(d.id))
                    throw new IllegalArgumentException("id 重复");
                int[] o = pk.originOf(d.id);
                if (o == null) {
                    o = d.origin != null ? d.origin : pk.allocateOrigin(d.id);
                    pk.setOrigin(d.id, o);
                }
                d.origin = o;
                drafts.put(d.id, d);
            } catch (Throwable t) {
                plugin.getLogger().warning("草稿文件 " + fn + " 无效，跳过：" + t.getMessage());
            }
        }
    }

    private Draft parseDraft(File f) throws Exception {
        JsonObject o = JsonParser.parseString(Files.readString(f.toPath(), StandardCharsets.UTF_8)).getAsJsonObject();
        Draft d = new Draft();
        d.id = reqString(o, "id");
        if (!d.id.matches("[a-z0-9_-]{1,48}")) throw new IllegalArgumentException("id 不合法：" + d.id);
        d.name = ParkourFormats.cleanText(reqString(o, "name"), 16);
        if (d.name.isEmpty()) throw new IllegalArgumentException("缺少名字");
        d.difficulty = ParkourFormats.normalizeDifficulty(o.has("difficulty") && o.get("difficulty").isJsonPrimitive() ? o.get("difficulty").getAsString() : null);
        d.sourceUrl = optString(o, "sourceUrl");
        d.format = optString(o, "format");
        d.warning = optString(o, "warning");
        int[] size = ints(o.get("size"), "size");
        d.sx = size[0];
        d.sy = size[1];
        d.sz = size[2];
        if (d.sx <= 0 || d.sy <= 0 || d.sz <= 0 || d.sx > ParkourMap.MAX_SX || d.sy > ParkourMap.MAX_SY || d.sz > ParkourMap.MAX_SZ)
            throw new IllegalArgumentException("size 不合法：" + d.sx + "×" + d.sy + "×" + d.sz);
        JsonElement palEl = o.get("palette");
        if (palEl == null || !palEl.isJsonObject()) throw new IllegalArgumentException("缺少 palette");
        for (var e : palEl.getAsJsonObject().entrySet()) {
            if (e.getKey().length() != 1) throw new IllegalArgumentException("palette 键必须是单个字符");
            if (!e.getValue().isJsonPrimitive()) throw new IllegalArgumentException("palette 值不对");
            d.palette.put(e.getKey().charAt(0), e.getValue().getAsString());
        }
        ParkourFormats.validateBlocks(d.palette);
        JsonElement layersEl = o.get("layers");
        if (layersEl == null || !layersEl.isJsonArray()) throw new IllegalArgumentException("缺少 layers");
        for (JsonElement le : layersEl.getAsJsonArray()) {
            if (!le.isJsonArray()) throw new IllegalArgumentException("layers 格式不对");
            List<String> rows = new ArrayList<>();
            for (JsonElement re : le.getAsJsonArray()) {
                if (!re.isJsonPrimitive()) throw new IllegalArgumentException("layers 行格式不对");
                rows.add(re.getAsString());
            }
            d.layers.add(rows);
        }
        if (d.layers.size() != d.sy) throw new IllegalArgumentException("layers 层数不对");
        for (List<String> layer : d.layers) {
            if (layer.size() != d.sz) throw new IllegalArgumentException("layers 行数不对");
            for (String row : layer) {
                if (row.length() != d.sx) throw new IllegalArgumentException("layers 行长度不对");
                for (int i = 0; i < row.length(); i++) {
                    char c = row.charAt(i);
                    if (c != '.' && c != ' ' && !d.palette.containsKey(c))
                        throw new IllegalArgumentException("layers 有未定义的字符：" + c);
                }
            }
        }
        if (o.has("origin") && !o.get("origin").isJsonNull()) {
            int[] org = ints(o.get("origin"), "origin");
            d.origin = org;
        }
        if (o.has("start") && !o.get("start").isJsonNull()) {
            d.start = ints(o.get("start"), "start");
            checkBounds("start", d.start, d.sx, d.sy, d.sz);
        }
        if (o.has("finish") && !o.get("finish").isJsonNull()) {
            d.finish = ints(o.get("finish"), "finish");
            checkBounds("finish", d.finish, d.sx, d.sy, d.sz);
        }
        if (o.has("checkpoints") && o.get("checkpoints").isJsonArray()) {
            for (JsonElement e : o.getAsJsonArray("checkpoints")) {
                int[] cp = ints(e, "checkpoints");
                checkBounds("checkpoints", cp, d.sx, d.sy, d.sz);
                d.checkpoints.add(cp);
            }
        }
        if (o.has("spawn_yaw") && o.get("spawn_yaw").isJsonPrimitive()) d.spawnYaw = o.get("spawn_yaw").getAsFloat();
        return d;
    }

    private static void checkBounds(String what, int[] p, int sx, int sy, int sz) {
        if (p[0] < 0 || p[0] >= sx || p[1] < 0 || p[1] >= sy || p[2] < 0 || p[2] >= sz)
            throw new IllegalArgumentException(what + " 超出地图范围");
    }

    private static String reqString(JsonObject o, String k) {
        if (!o.has(k) || !o.get(k).isJsonPrimitive()) throw new IllegalArgumentException("缺少 " + k);
        return o.get(k).getAsString();
    }

    private static String optString(JsonObject o, String k) {
        return o.has(k) && o.get(k).isJsonPrimitive() ? o.get(k).getAsString() : null;
    }

    private static int[] ints(JsonElement e, String what) {
        if (e == null || !e.isJsonArray() || e.getAsJsonArray().size() != 3)
            throw new IllegalArgumentException(what + " 需要 3 个整数");
        JsonArray a = e.getAsJsonArray();
        int[] out = new int[3];
        for (int i = 0; i < 3; i++) {
            JsonElement v = a.get(i);
            if (!v.isJsonPrimitive() || !v.getAsJsonPrimitive().isNumber())
                throw new IllegalArgumentException(what + " 不是数字");
            out[i] = v.getAsInt();
        }
        return out;
    }

    File mapFile(String id) {
        return new File(mapsDir, id + ".json");
    }

    void writeMapFile(String id, String json) throws IOException {
        writeAtomic(mapFile(id), json);
    }

    synchronized void saveDraft(Draft d) throws IOException {
        JsonObject o = new JsonObject();
        o.addProperty("id", d.id);
        o.addProperty("name", d.name);
        o.addProperty("difficulty", d.difficulty);
        o.addProperty("sourceUrl", d.sourceUrl == null ? "" : d.sourceUrl);
        if (d.format != null) o.addProperty("format", d.format);
        if (d.warning != null) o.addProperty("warning", d.warning);
        JsonArray size = new JsonArray();
        size.add(d.sx);
        size.add(d.sy);
        size.add(d.sz);
        o.add("size", size);
        o.add("palette", ParkourFormats.paletteToJson(d.palette));
        o.add("layers", ParkourFormats.layersToJson(d.layers));
        o.add("origin", ParkourFormats.intArray(d.origin));
        o.add("start", d.start == null ? JsonNull.INSTANCE : ParkourFormats.intArray(d.start));
        JsonArray cps = new JsonArray();
        if (d.checkpoints != null) for (int[] cp : d.checkpoints) cps.add(ParkourFormats.intArray(cp));
        o.add("checkpoints", cps);
        o.add("finish", d.finish == null ? JsonNull.INSTANCE : ParkourFormats.intArray(d.finish));
        o.addProperty("spawn_yaw", d.spawnYaw);
        writeAtomic(new File(draftsDir, d.id + ".json"), ParkourFormats.PRETTY.toJson(o));
    }

    // ---------- 对外查询 / 操作 ----------
    Draft draft(String id) {
        return id == null ? null : drafts.get(id.toLowerCase(Locale.ROOT));
    }

    List<Draft> drafts() {
        return new ArrayList<>(drafts.values());
    }

    void removeDraft(String id) {
        Draft d = drafts.remove(id);
        if (d != null) new File(draftsDir, id + ".json").delete();
    }

    void markDraftSaved(String id) {
        boolean changed = false;
        for (State s : states.values()) {
            if ("draft".equals(s.status) && id.equals(s.mapId)) {
                s.status = "done";
                s.time = System.currentTimeMillis();
                changed = true;
            }
        }
        if (changed) saveStates();
    }

    void markDraftCancelled(String id) {
        markTargetGone(id, "draft", "草稿已取消（" + id + "）");
    }

    void markMapDeleted(String id) {
        markTargetGone(id, "done", "地图已删除（" + id + "）");
    }

    private void markTargetGone(String id, String expectedStatus, String error) {
        boolean changed = false;
        for (State s : states.values()) {
            if (expectedStatus.equals(s.status) && id.equals(s.mapId)) {
                s.status = "error";
                s.error = error;
                s.time = System.currentTimeMillis();
                changed = true;
            }
        }
        if (changed) saveStates();
    }

    private boolean idTaken(String id) {
        return pk.hasMap(id) || drafts.containsKey(id) || pk.originOf(id) != null
                || new File(mapsDir, id + ".json").exists() || new File(draftsDir, id + ".json").exists();
    }

    void placeDraftsOnFreshWorld(World w) {
        for (Draft d : drafts.values()) {
            int[] o = pk.originOf(d.id);
            if (o == null) {
                o = d.origin != null ? d.origin : pk.allocateOrigin(d.id);
                pk.setOrigin(d.id, o);
            }
            d.origin = o;
            pk.clearBox(w, o, d.sx, d.sy, d.sz);
            pk.placeLayers(w, d.palette, d.layers, o);
        }
    }

    /** 草稿放方块前先清自己网格范围，再重新放一遍（编辑前确保方块是原样） */
    void ensureDraftPlaced(Draft d) {
        World w = pk.world();
        if (w == null) return;
        int[] o = pk.originOf(d.id);
        if (o == null) {
            o = d.origin != null ? d.origin : pk.allocateOrigin(d.id);
            pk.setOrigin(d.id, o);
        }
        d.origin = o;
        pk.clearBox(w, o, d.sx, d.sy, d.sz);
        pk.placeLayers(w, d.palette, d.layers, o);
    }

    List<LinkStatus> linkStatuses() {
        List<LinkStatus> out = new ArrayList<>();
        String text = readLinksText();
        for (ParsedLine l : parseLinks(text)) {
            LinkStatus s = new LinkStatus();
            s.lineNo = l.lineNo;
            s.raw = l.line;
            s.hash = l.hash;
            s.url = l.url != null ? l.url : l.line;
            s.name = l.displayName();
            s.difficulty = l.difficulty();
            if (l.error != null) {
                s.status = "error";
                s.statusText = "格式错误：" + l.error;
                s.error = l.error;
                s.retryable = false;
                out.add(s);
                continue;
            }
            State st = states.get(l.hash);
            if (inflight.contains(l.hash)) {
                s.status = "pending";
                s.statusText = "正在下载…";
                out.add(s);
                continue;
            }
            if (st == null) {
                s.status = "new";
                s.statusText = "等待检查";
                out.add(s);
                continue;
            }
            s.mapId = st.mapId;
            s.warning = st.warning;
            if (st.name != null && !st.name.isEmpty()) s.name = st.name;
            if (st.difficulty != null && !st.difficulty.isEmpty()) s.difficulty = st.difficulty;
            switch (st.status == null ? "" : st.status) {
                case "done" -> {
                    if (st.mapId != null && pk.hasMap(st.mapId)) {
                        s.status = "done";
                        s.statusText = "完成：地图「" + s.name + "」(" + st.mapId + ")";
                    } else {
                        String mid = st.mapId == null ? "" : "（" + st.mapId + "）";
                        s.status = "error";
                        s.error = "地图已删除" + mid;
                        s.statusText = s.error + "，可点一下重新导入";
                        s.retryable = true;
                    }
                }
                case "draft" -> {
                    if (st.mapId != null && drafts.containsKey(st.mapId)) {
                        s.status = "draft";
                        s.statusText = "草稿待设置起终点：草稿 " + st.mapId;
                    } else {
                        String mid = st.mapId == null ? "" : "（" + st.mapId + "）";
                        s.status = "error";
                        s.error = "草稿已取消" + mid;
                        s.statusText = s.error + "，可点一下重新导入";
                        s.retryable = true;
                    }
                }
                default -> {
                    s.status = "error";
                    s.error = st.error == null ? "未知错误" : st.error;
                    if (s.error.startsWith("地图已删除") || s.error.startsWith("草稿已取消"))
                        s.statusText = s.error + "，可点一下重新导入";
                    else
                        s.statusText = "失败：" + s.error;
                    s.retryable = true;
                }
            }
            out.add(s);
        }
        return out;
    }

    private String readLinksText() {
        try {
            if (!linksFile.exists()) return "";
            String text = Files.readString(linksFile.toPath(), StandardCharsets.UTF_8);
            return text.startsWith("\uFEFF") ? text.substring(1) : text;
        } catch (IOException e) {
            return "";
        }
    }

    // ---------- 命令行触发 ----------
    void rescanNow(CommandSender sender) {
        if (sender instanceof Player p) JiangHu.msg(p, "&7正在重新检查 links.txt …");
        else JiangHu.msg(sender, "&7正在重新检查 links.txt …");
        scan(true);
    }

    void retryLine(Player p, String hash) {
        ParsedLine target = null;
        for (ParsedLine l : parseLinks(readLinksText())) {
            if (l.hash.equals(hash)) {
                target = l;
                break;
            }
        }
        if (target == null) {
            JiangHu.msg(p, "&e这行链接已经不在 links.txt 里了");
            return;
        }
        if (target.error != null) {
            JiangHu.msg(p, "&c这一行格式不对：" + target.error + "，请先改 links.txt");
            return;
        }
        String blocked = retryBlockedReason(states.get(target.hash));
        if (blocked != null) {
            JiangHu.msg(p, "&7" + blocked);
            return;
        }
        if (inflight.contains(target.hash)) {
            JiangHu.msg(p, "&7这行正在下载，请稍等");
            return;
        }
        states.remove(target.hash);
        saveStates();
        JiangHu.msg(p, "&7正在重新下载：" + target.url);
        startDownload(target);
    }

    void retryArg(CommandSender sender, String arg) {
        List<ParsedLine> lines = parseLinks(readLinksText());
        ParsedLine target = null;
        int n = -1;
        try {
            n = Integer.parseInt(arg.trim());
        } catch (NumberFormatException ignored) {
        }
        for (ParsedLine l : lines) {
            if (n > 0 && l.lineNo == n) {
                target = l;
                break;
            }
            if (arg.equals(l.hash) || arg.equals(l.url) || arg.equals(l.line)) {
                target = l;
                break;
            }
        }
        if (target == null) {
            for (ParsedLine l : lines) {
                if (l.url != null && l.url.equals(arg.trim())) {
                    target = l;
                    break;
                }
            }
        }
        if (target == null) {
            JiangHu.msg(sender, "&c找不到这行链接（用行号或完整链接）：" + arg);
            return;
        }
        if (target.error != null) {
            JiangHu.msg(sender, "&c这一行格式不对：" + target.error + "，请先改 links.txt");
            return;
        }
        String blocked = retryBlockedReason(states.get(target.hash));
        if (blocked != null) {
            JiangHu.msg(sender, "&7" + blocked);
            return;
        }
        if (inflight.contains(target.hash)) {
            JiangHu.msg(sender, "&7这行正在下载，请稍等");
            return;
        }
        states.remove(target.hash);
        saveStates();
        JiangHu.msg(sender, "&7正在重新下载：" + target.url);
        startDownload(target);
    }

    private String retryBlockedReason(State st) {
        if (st == null) return null;
        if ("done".equals(st.status) && st.mapId != null && pk.hasMap(st.mapId))
            return "已经导入成功，不需要重试";
        if ("draft".equals(st.status) && st.mapId != null && drafts.containsKey(st.mapId))
            return "已经有草稿在等待设置起终点，不需要重试";
        return null;
    }

    // ---------- 扫描与解析 ----------
    private void scan(boolean forceErrors) {
        if (closed) return;
        byte[] data;
        try {
            if (!linksFile.exists()) Files.writeString(linksFile.toPath(), LINKS_TEMPLATE, StandardCharsets.UTF_8);
            data = Files.readAllBytes(linksFile.toPath());
        } catch (IOException e) {
            plugin.getLogger().warning("读取 links.txt 失败：" + e.getMessage());
            return;
        }
        String text = new String(data, StandardCharsets.UTF_8);
        if (text.startsWith("\uFEFF")) text = text.substring(1);
        String fp = sha256Hex(text);
        boolean changed = !fp.equals(lastFingerprint);
        lastFingerprint = fp;
        if (changed && !fp.equals(savedFingerprint)) saveStates();
        List<ParsedLine> lines = parseLinks(text);
        for (ParsedLine l : lines) {
            if (l.error != null) {
                State prev = states.get(l.hash);
                if (changed || forceErrors || prev == null) {
                    State s = makeState(l, "error");
                    s.error = l.error;
                    states.put(l.hash, s);
                    saveStates();
                    if (prev == null || !l.error.equals(prev.error)) {
                        notifyAdmins("&c[跑酷导入] links.txt 第 " + l.lineNo + " 行格式错误：" + l.error);
                    }
                    plugin.getLogger().warning("[跑酷导入] links.txt 第 " + l.lineNo + " 行格式错误：" + l.error);
                }
                continue;
            }
            State st = states.get(l.hash);
            if (st == null) {
                if (!inflight.contains(l.hash)) startDownload(l);
                continue;
            }
            boolean targetOk = ("done".equals(st.status) && st.mapId != null && pk.hasMap(st.mapId))
                    || ("draft".equals(st.status) && st.mapId != null && drafts.containsKey(st.mapId));
            if (targetOk) continue;
            if (changed || forceErrors) {
                if (!inflight.contains(l.hash)) startDownload(l);
            }
        }
    }

    private List<ParsedLine> parseLinks(String text) {
        List<ParsedLine> out = new ArrayList<>();
        String[] arr = text.split("\\R", -1);
        for (int i = 0; i < arr.length; i++) {
            String t = arr[i].trim();
            if (t.isEmpty() || t.startsWith("#")) continue;
            ParsedLine pl = new ParsedLine();
            pl.lineNo = i + 1;
            pl.raw = arr[i];
            pl.line = t;
            pl.hash = sha256Hex(t).substring(0, 16);
            try {
                parseOne(pl, t);
            } catch (ParkourFormats.ImportError e) {
                pl.error = e.getMessage();
            }
            out.add(pl);
        }
        return out;
    }

    private void parseOne(ParsedLine pl, String t) throws ParkourFormats.ImportError {
        String[] parts = t.split("[|｜]", -1);
        if (parts.length > 3) throw new ParkourFormats.ImportError("这一行格式不对：最多三段（链接 | 名字 | 难度）");
        String url = parts[0].trim();
        if (url.isEmpty()) throw new ParkourFormats.ImportError("缺少下载链接");
        if (!(url.regionMatches(true, 0, "http://", 0, 7) || url.regionMatches(true, 0, "https://", 0, 8)))
            throw new ParkourFormats.ImportError("链接必须以 http:// 或 https:// 开头");
        try {
            URI u = new URI(url);
            if (u.getHost() == null) throw new URISyntaxException(url, "no host");
        } catch (URISyntaxException e) {
            throw new ParkourFormats.ImportError("链接格式不对：" + url);
        }
        pl.url = url;
        pl.derivedName = nameFromUrl(url);
        if (parts.length >= 2 && !parts[1].trim().isEmpty()) {
            String nm = ParkourFormats.cleanText(parts[1], 200);
            if (nm.isEmpty()) throw new ParkourFormats.ImportError("地图名字去掉颜色/控制字符后是空的");
            if (nm.codePointCount(0, nm.length()) > 16) throw new ParkourFormats.ImportError("地图名字太长（最多 16 个字）");
            pl.nameOverride = nm;
        }
        if (parts.length >= 3 && !parts[2].trim().isEmpty()) {
            String d = ParkourFormats.cleanText(parts[2], 8);
            if (!d.equals("入门") && !d.equals("进阶") && !d.equals("高手"))
                throw new ParkourFormats.ImportError("难度只能写 入门、进阶 或 高手");
            pl.difficultyOverride = d;
        }
    }

    static String nameFromUrl(String url) {
        try {
            URI u = new URI(url);
            String path = u.getPath();
            if (path != null) {
                int slash = path.lastIndexOf('/');
                String fn = slash >= 0 ? path.substring(slash + 1) : path;
                if (!fn.isEmpty()) {
                    try {
                        fn = URLDecoder.decode(fn.replace("+", "%2B"), StandardCharsets.UTF_8);
                    } catch (IllegalArgumentException ignored) {
                    }
                    int dot = fn.lastIndexOf('.');
                    if (dot > 0) fn = fn.substring(0, dot);
                    String s = ParkourFormats.cleanText(fn, 16);
                    if (!s.isEmpty()) return s;
                }
            }
        } catch (Exception ignored) {
        }
        return "导入地图";
    }

    // ---------- 下载（异步） ----------
    private void startDownload(ParsedLine line) {
        if (closed) return;
        if (!inflight.add(line.hash)) return;
        try {
            Bukkit.getScheduler().runTaskAsynchronously(plugin, () -> {
                ParkourFormats.Prepared prep = null;
                String error = null;
                try {
                    byte[] bytes = fetch(line.url);
                    prep = ParkourFormats.prepare(bytes);
                } catch (ParkourFormats.ImportError e) {
                    error = e.getMessage();
                } catch (Throwable t) {
                    error = "处理文件时出错（看服务器日志）";
                    plugin.getLogger().log(Level.WARNING, "[跑酷导入] 处理文件出错：" + line.url, t);
                }
                final ParkourFormats.Prepared fprep = prep;
                final String ferr = error;
                if (closed) {
                    inflight.remove(line.hash);
                    return;
                }
                try {
                    Bukkit.getScheduler().runTask(plugin, () -> {
                        inflight.remove(line.hash);
                        if (closed) return;
                        if (ferr != null) fail(line, ferr);
                        else if (fprep != null && fprep.isJson()) applyJson(line, fprep);
                        else if (fprep != null && fprep.converted != null) applyConverted(line, fprep.converted);
                        else fail(line, "无法识别的文件格式");
                    });
                } catch (Throwable t) {
                    inflight.remove(line.hash);
                    plugin.getLogger().log(Level.WARNING, "[跑酷导入] 回到主线程处理结果失败", t);
                }
            });
        } catch (Throwable t) {
            inflight.remove(line.hash);
            plugin.getLogger().log(Level.WARNING, "[跑酷导入] 启动下载任务失败", t);
        }
    }

    private byte[] fetch(String url) throws ParkourFormats.ImportError {
        URI uri;
        try {
            uri = new URI(url);
        } catch (URISyntaxException e) {
            throw new ParkourFormats.ImportError("链接格式不对：" + url);
        }
        for (int redirects = 0; ; redirects++) {
            if (closed) throw new ParkourFormats.ImportError("下载已取消（插件正在停用）");
            String scheme = uri.getScheme() == null ? "" : uri.getScheme().toLowerCase(Locale.ROOT);
            if (!scheme.equals("http") && !scheme.equals("https"))
                throw new ParkourFormats.ImportError("只支持 http/https 链接");
            HttpRequest req;
            try {
                req = HttpRequest.newBuilder(uri).timeout(Duration.ofMillis(BODY_TIMEOUT_MS))
                        .header("User-Agent", "MiniWorld-ParkourImporter/1.0").GET().build();
            } catch (IllegalArgumentException e) {
                throw new ParkourFormats.ImportError("链接格式不对：" + url);
            }
            HttpResponse<InputStream> resp;
            try {
                resp = http.send(req, HttpResponse.BodyHandlers.ofInputStream());
            } catch (HttpTimeoutException e) {
                throw new ParkourFormats.ImportError("下载超时（" + timeoutText() + "）");
            } catch (IOException e) {
                throw new ParkourFormats.ImportError("下载失败（连接不上或网络错误）");
            } catch (IllegalArgumentException e) {
                // JDK HttpClient 解析非法 Content-Length 时会在 send 内部直接抛这个异常
                throw new ParkourFormats.ImportError("下载失败：Content-Length 响应头格式不对");
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                throw new ParkourFormats.ImportError("下载被中断");
            }
            int code = resp.statusCode();
            InputStream raw = resp.body();
            if (raw == null) throw new ParkourFormats.ImportError("下载失败：没有响应内容");
            activeStreams.add(raw);
            AtomicBoolean timedOut = new AtomicBoolean(false);
            ScheduledFuture<?> deadline = null;
            try {
                if (code == 301 || code == 302 || code == 303 || code == 307 || code == 308) {
                    String loc = resp.headers().firstValue("Location").orElse(null);
                    if (loc == null || loc.isBlank()) throw new ParkourFormats.ImportError("下载失败：HTTP " + code);
                    if (redirects >= 5) throw new ParkourFormats.ImportError("重定向次数太多（最多 5 次）");
                    URI next;
                    try {
                        next = uri.resolve(loc.trim());
                    } catch (IllegalArgumentException e) {
                        throw new ParkourFormats.ImportError("重定向地址不对");
                    }
                    String ns = next.getScheme() == null ? "" : next.getScheme().toLowerCase(Locale.ROOT);
                    if (!ns.equals("http") && !ns.equals("https"))
                        throw new ParkourFormats.ImportError("重定向到了不支持的地址");
                    uri = next;
                    continue;
                }
                if (code < 200 || code >= 300) throw new ParkourFormats.ImportError("下载失败：HTTP " + code);
                boolean gz = resp.headers().firstValue("Content-Encoding")
                        .map(v -> v.toLowerCase(Locale.ROOT).contains("gzip")).orElse(false);
                long cl;
                try {
                    cl = resp.headers().firstValueAsLong("Content-Length").orElse(-1L);
                } catch (NumberFormatException e) {
                    throw new ParkourFormats.ImportError("下载失败：Content-Length 响应头格式不对");
                }
                if (!gz && cl > ParkourFormats.MAX_DOWNLOAD)
                    throw new ParkourFormats.ImportError("文件太大（超过 8 MiB）");
                deadline = watchdog.schedule(() -> {
                    timedOut.set(true);
                    closeQuietly(raw);
                }, BODY_TIMEOUT_MS, TimeUnit.MILLISECONDS);
                InputStream in = raw;
                if (gz) {
                    try {
                        in = new GZIPInputStream(raw);
                    } catch (IOException e) {
                        if (timedOut.get()) throw new ParkourFormats.ImportError("下载超时（" + timeoutText() + "）");
                        throw new ParkourFormats.ImportError("下载内容解压失败（不是有效的 gzip）");
                    }
                }
                ByteArrayOutputStream out = new ByteArrayOutputStream();
                byte[] buf = new byte[8192];
                int n;
                try {
                    while ((n = in.read(buf)) > 0) {
                        if (timedOut.get()) throw new ParkourFormats.ImportError("下载超时（" + timeoutText() + "）");
                        if (out.size() + n > ParkourFormats.MAX_DOWNLOAD)
                            throw new ParkourFormats.ImportError("文件太大（超过 8 MiB）");
                        out.write(buf, 0, n);
                    }
                } catch (IOException e) {
                    if (timedOut.get()) throw new ParkourFormats.ImportError("下载超时（" + timeoutText() + "）");
                    throw new ParkourFormats.ImportError("下载中断（连接不上或网络错误）");
                }
                if (timedOut.get()) throw new ParkourFormats.ImportError("下载超时（" + timeoutText() + "）");
                return out.toByteArray();
            } finally {
                if (deadline != null) deadline.cancel(false);
                activeStreams.remove(raw);
                closeQuietly(raw);
            }
        }
    }

    // ---------- 主线程：应用结果 ----------
    private State makeState(ParsedLine line, String status) {
        State s = new State();
        s.line = line.line;
        s.url = line.url;
        s.name = line.displayName();
        s.difficulty = line.difficulty();
        s.status = status;
        s.time = System.currentTimeMillis();
        return s;
    }

    private void applyJson(ParsedLine line, ParkourFormats.Prepared prep) {
        JsonObject o = prep.json;
        String baseId = ParkourFormats.sanitizeMapId(o.has("id") && o.get("id").isJsonPrimitive() ? o.get("id").getAsString() : "");
        String id = baseId;
        int n = 2;
        while (idTaken(id)) {
            id = baseId + "_" + n++;
            if (n > 10000) {
                fail(line, "地图 id 冲突太多");
                return;
            }
        }
        o.addProperty("id", id);
        String name;
        if (line.nameOverride != null) {
            name = line.nameOverride;
        } else {
            String jn = o.has("name") && o.get("name").isJsonPrimitive() ? ParkourFormats.cleanText(o.get("name").getAsString(), 16) : "";
            name = jn.isEmpty() ? "导入地图" : jn;
        }
        o.addProperty("name", name);
        String diff = line.difficultyOverride != null ? line.difficultyOverride
                : ParkourFormats.normalizeDifficulty(o.has("difficulty") && o.get("difficulty").isJsonPrimitive() ? o.get("difficulty").getAsString() : null);
        o.addProperty("difficulty", diff);
        String pretty = ParkourFormats.PRETTY.toJson(o);
        ParkourMap m;
        try {
            m = ParkourMap.parse(pretty);
        } catch (Throwable t) {
            fail(line, parseError(t));
            return;
        }
        File file = new File(mapsDir, id + ".json");
        try {
            writeAtomic(file, pretty);
        } catch (IOException e) {
            fail(line, "保存地图文件失败：" + e.getMessage());
            return;
        }
        pk.registerImportedMap(m, file);
        State s = makeState(line, "done");
        s.name = name;
        s.difficulty = diff;
        s.mapId = id;
        s.warning = prep.warning;
        states.put(line.hash, s);
        saveStates();
        String extra = prep.warning == null ? "" : "（" + prep.warning + "）";
        notifyAdmins("&a[跑酷导入] 已导入地图「" + name + "」(" + id + ")" + extra + "，发 /parkour play " + id + " 可以直接玩");
        plugin.getLogger().info("[跑酷导入] 已导入 JSON 地图 " + id + "（links.txt 第 " + line.lineNo + " 行）" + extra);
    }

    private static String parseError(Throwable t) {
        if (t instanceof NumberFormatException || t instanceof UnsupportedOperationException
                || t instanceof ArithmeticException || t instanceof ClassCastException)
            return "JSON 字段格式不对";
        if (t instanceof com.google.gson.JsonParseException || t instanceof IllegalStateException)
            return "JSON 格式不对（解析失败）";
        String msg = t.getMessage();
        return msg == null || msg.isBlank() ? "地图文件格式不对" : msg;
    }

    private void applyConverted(ParsedLine line, ParkourFormats.Converted c) {
        try {
            ParkourFormats.validateBlocks(c.palette);
        } catch (ParkourFormats.ImportError e) {
            fail(line, e.getMessage());
            return;
        }
        String base = "imp_" + sha256Hex(line.url).substring(0, 8);
        String id = base;
        int n = 2;
        while (idTaken(id)) {
            id = base + "_" + n++;
            if (n > 10000) {
                fail(line, "草稿 id 冲突太多");
                return;
            }
        }
        World w = pk.world();
        if (w == null) {
            fail(line, "跑酷世界创建失败，看服务器日志");
            return;
        }
        int[] o = pk.allocateOrigin(id);
        Draft d = new Draft();
        d.id = id;
        d.name = line.nameOverride != null ? line.nameOverride : line.derivedName;
        d.difficulty = line.difficulty();
        d.sourceUrl = line.url;
        d.format = c.format;
        d.warning = c.warning;
        d.sx = c.sx;
        d.sy = c.sy;
        d.sz = c.sz;
        d.palette = c.palette;
        d.layers = c.layers;
        d.origin = o;
        d.checkpoints = new ArrayList<>();
        d.spawnYaw = 0f;
        pk.clearBox(w, o, d.sx, d.sy, d.sz);
        pk.placeLayers(w, d.palette, d.layers, o);
        drafts.put(id, d);
        try {
            saveDraft(d);
        } catch (IOException e) {
            drafts.remove(id);
            pk.clearBox(w, o, d.sx, d.sy, d.sz);
            pk.removeOrigin(id);
            fail(line, "保存草稿文件失败：" + e.getMessage());
            return;
        }
        State s = makeState(line, "draft");
        s.name = d.name;
        s.difficulty = d.difficulty;
        s.mapId = id;
        s.warning = c.warning;
        states.put(line.hash, s);
        saveStates();
        String extra = c.warning == null ? "" : "；" + c.warning;
        notifyAdmins("&a[跑酷导入] 「" + d.name + "」已作为草稿导入（" + c.format + "，" + d.sx + "×" + d.sy + "×" + d.sz + "，" + id
                + "），方块已放好；请打开管理员菜单「世界 → 跑酷地图…」或发 /parkour mapedit " + id + " 设置起点和终点" + extra);
        plugin.getLogger().info("[跑酷导入] 草稿 " + id + "：" + d.name + "（" + c.format + "，" + d.sx + "×" + d.sy + "×" + d.sz
                + "），原点 " + o[0] + "," + o[1] + "," + o[2] + extra);
    }

    private void fail(ParsedLine line, String error) {
        State s = makeState(line, "error");
        s.error = error;
        states.put(line.hash, s);
        saveStates();
        notifyAdmins("&c[跑酷导入] 第 " + line.lineNo + " 行导入失败：" + error + "（" + line.url + "）");
        plugin.getLogger().warning("[跑酷导入] 第 " + line.lineNo + " 行失败：" + error + "（" + line.url + "）");
    }

    private void notifyAdmins(String msg) {
        for (Player p : Bukkit.getOnlinePlayers()) {
            if (AdminMode.active(p) || AdminMode.listed(p.getName())) JiangHu.msg(p, msg);
        }
    }

    static String sha256Hex(String s) {
        try {
            MessageDigest md = MessageDigest.getInstance("SHA-256");
            byte[] d = md.digest(s.getBytes(StandardCharsets.UTF_8));
            StringBuilder sb = new StringBuilder(d.length * 2);
            for (byte b : d) sb.append(Character.forDigit((b >> 4) & 0xF, 16)).append(Character.forDigit(b & 0xF, 16));
            return sb.toString();
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }
}
