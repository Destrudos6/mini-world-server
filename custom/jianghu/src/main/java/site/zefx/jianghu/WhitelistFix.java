package site.zefx.jianghu;

import com.destroystokyo.paper.profile.PlayerProfile;
import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import org.bukkit.Bukkit;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.player.PlayerCommandPreprocessEvent;
import org.bukkit.event.server.ServerCommandEvent;

import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.Files;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/**
 * 白名单和 OP 的 UUID 修正：
 * - 离线模式（online-mode=false）：控制台 whitelist add / op 会去查正版 UUID，和玩家进服用的离线 UUID 对不上（人进不来、OP 不生效）。
 *   白名单：开服时、有人用这两个命令后、以及每分钟，把名单里的 UUID 改成按名字算的离线 UUID，再重载白名单。
 *   OP：直接改服务器内存里的 OP 名单（不改文件，改文件要重启才生效），把 UUID 不对的条目换成离线 UUID（只改已有的 OP 记录，不新增）。
 * - 正版模式（online-mode=true）：按 Mojang 正版 UUID 同步白名单（异步查询，不阻塞主线程）：
 *   把 whitelist.txt、admins.txt 里的人以及 whitelist.json 里旧的离线 UUID 条目解析成正版 UUID 写进 whitelist.json 并重载；
 *   解析失败的先不写（绝不写离线 UUID），记录警告并每分钟重试；控制台 whitelist add 加的人原样保留。
 * - 两种模式：控制台 / 玩家 deop 某人时，按名字撤掉 OP 记录（离线模式还会撤掉按名字算的离线 UUID）。
 *   admins.txt 里的人平时不是 OP，在菜单里开「管理模式」才是（见 AdminMode）。
 */
class WhitelistFix implements Listener {
    private final JiangHu plugin;
    private final Gson gson = new GsonBuilder().setPrettyPrinting().create();
    private long seenWl;
    // 正版模式：已查到的 名字(小写) → 正版 UUID / 名字；失败过的名字只警告一次；开服时名单里还不在 whitelist.json 的名字
    private final Map<String, Resolved> onlineResolved = new ConcurrentHashMap<>();
    private final Set<String> onlineWarned = ConcurrentHashMap.newKeySet();
    private final Map<String, String> onlinePending = new LinkedHashMap<>();
    private volatile boolean onlineBusy;
    private boolean onlineInit;
    /** 上一轮完整检查时名单/白名单文件的状态；都没变且没有待查项时跳过每分钟的读取 */
    private boolean onlineSettled;
    private String onlineNamesSig = "", onlineWlSig = "";
    private long lastBadWlWarn;

    WhitelistFix(JiangHu plugin) {
        this.plugin = plugin;
    }

    void start() {
        Bukkit.getScheduler().runTaskTimer(plugin, this::fixOps, 40L, 1200L);
        if (Bukkit.getOnlineMode()) {
            Bukkit.getScheduler().runTaskTimer(plugin, this::checkOnline, 20L, 1200L);
            return;
        }
        Bukkit.getScheduler().runTaskTimer(plugin, this::check, 20L, 1200L);
    }

    // ---------- 名单文件 ----------
    private record NameCache(File file, long mtime, long length, List<String> names) {}

    private static final Map<String, NameCache> nameCache = new ConcurrentHashMap<>();

    private static File locate(String path) {
        for (File base : new File[]{Bukkit.getWorldContainer(), new File(".")}) {
            File f = new File(base, path);
            if (f.isFile()) return f;
        }
        return null;
    }

    private static List<String> readNames(String path) {
        File f = locate(path);
        if (f == null) {
            nameCache.remove(path);
            return List.of();
        }
        long mtime = f.lastModified(), length = f.length();
        NameCache cached = nameCache.get(path);
        if (cached != null && cached.file().equals(f) && cached.mtime() == mtime && cached.length() == length)
            return cached.names();
        List<String> out = new ArrayList<>();
        try {
            for (String line : Files.readAllLines(f.toPath(), StandardCharsets.UTF_8)) {
                String n = line.replace("\uFEFF", "").trim();
                if (n.isEmpty() || n.startsWith("#") || !n.matches("[A-Za-z0-9_]{2,16}")) continue;
                out.add(n);
            }
        } catch (Exception ignored) {
            nameCache.remove(path);
            return List.of();
        }
        List<String> names = List.copyOf(out);
        nameCache.put(path, new NameCache(f, mtime, length, names));
        return names;
    }

    private static String stamp(File f) {
        return f == null ? "-" : f.getAbsolutePath() + ":" + f.lastModified() + ":" + f.length();
    }

    private static String namesStamp() {
        return stamp(locate(".deploy/src/whitelist.txt")) + "|" + stamp(locate(".deploy/src/admins.txt"));
    }

    /** 仓库 admins.txt 里的名字（找不到文件就是空的） */
    static List<String> admins() {
        return readNames(".deploy/src/admins.txt");
    }

    /** 仓库 whitelist.txt 里的名字（找不到文件就是空的） */
    static List<String> whitelisted() {
        return readNames(".deploy/src/whitelist.txt");
    }

    // ---------- 离线模式：OP ----------
    /** 带名字的离线玩家（ops.json 里名字不会是空的）；不验证正版时按名字取到的就是离线 UUID */
    @SuppressWarnings("deprecation")
    private static org.bukkit.OfflinePlayer named(String name, UUID want) {
        org.bukkit.OfflinePlayer o = Bukkit.getOfflinePlayer(name);
        return want.equals(o.getUniqueId()) ? o : Bukkit.getOfflinePlayer(want);
    }

    /** 每分钟：OP 名单里 UUID 不对的换成对的（只改已有的 OP 记录，不新增） */
    void fixOps() {
        if (Bukkit.getOnlineMode()) return;
        for (org.bukkit.OfflinePlayer o : new java.util.ArrayList<>(Bukkit.getOperators())) {
            String name = o.getName();
            if (name == null || name.isBlank()) continue;
            UUID want = offline(name);
            if (want.equals(o.getUniqueId())) continue;
            o.setOp(false);
            named(name, want).setOp(true);
            plugin.getLogger().info("OP " + name + " 的 UUID 不对（" + o.getUniqueId() + "），已换成离线 UUID " + want + "，马上生效");
        }
    }

    /** 控制台 / 玩家 deop 某人：OP 名单里同名的条目（不管 UUID 对不对）全部撤掉 */
    @SuppressWarnings("deprecation")
    private void deopAll(String name) {
        if (name == null || !name.matches("[A-Za-z0-9_]{2,16}")) return;
        for (org.bukkit.OfflinePlayer o : new java.util.ArrayList<>(Bukkit.getOperators())) {
            if (name.equalsIgnoreCase(o.getName())) {
                o.setOp(false);
                plugin.getLogger().info("deop " + name + "：撤掉 OP 记录 " + o.getUniqueId());
            }
        }
        if (!Bukkit.getOnlineMode()) {
            String exact = name;
            for (String n : admins()) if (n.equalsIgnoreCase(name)) exact = n; // 离线 UUID 区分大小写
            org.bukkit.OfflinePlayer o = Bukkit.getOfflinePlayer(offline(exact));
            if (o.isOp()) o.setOp(false);
        }
        org.bukkit.entity.Player p = Bukkit.getPlayerExact(name);
        if (p != null && p.isOp()) p.setOp(false);
    }

    static UUID offline(String name) {
        return UUID.nameUUIDFromBytes(("OfflinePlayer:" + name).getBytes(StandardCharsets.UTF_8));
    }

    /** 只有 deop / op / whitelist（可带 minecraft: 前缀）需要处理，其它命令快速跳过 */
    private static boolean relevant(String raw) {
        int i = 0, n = raw.length();
        while (i < n && Character.isWhitespace(raw.charAt(i))) i++;
        if (i < n && raw.charAt(i) == '/') i++;
        while (i < n && Character.isWhitespace(raw.charAt(i))) i++;
        if (i + 10 <= n && raw.regionMatches(true, i, "minecraft:", 0, 10)) i += 10;
        if (i >= n) return false;
        char c = Character.toLowerCase(raw.charAt(i));
        if (c == 'd') return raw.regionMatches(true, i, "deop", 0, 4);
        if (c == 'w') return raw.regionMatches(true, i, "whitelist", 0, 9);
        if (c == 'o') return raw.regionMatches(true, i, "op", 0, 2);
        return false;
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void onConsole(ServerCommandEvent e) {
        if (relevant(e.getCommand())) later(e.getCommand());
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void onPlayerCmd(PlayerCommandPreprocessEvent e) {
        if (e.isCancelled()) return;
        String msg = e.getMessage();
        if (!relevant(msg)) return;
        if (!e.getPlayer().hasPermission("minecraft.command.deop") && msg.toLowerCase(java.util.Locale.ROOT).matches("/(minecraft:)?deop\\b.*")) return;
        later(msg.startsWith("/") ? msg.substring(1) : msg);
    }

    private void later(String cmd) {
        String c = cmd.trim().toLowerCase(java.util.Locale.ROOT);
        if (c.startsWith("minecraft:")) c = c.substring(10);
        if (c.startsWith("deop ")) {
            String[] parts = cmd.trim().split("\\s+");
            String name = parts.length > 1 ? parts[1] : "";
            // 原版 deop 在离线模式下可能按正版 UUID 找人、撤不掉；稍后按名字再撤一遍
            for (long t : new long[]{2L, 20L}) Bukkit.getScheduler().runTaskLater(plugin, () -> deopAll(name), t);
            return;
        }
        if (Bukkit.getOnlineMode()) {
            if (c.startsWith("whitelist")) {
                for (long t : new long[]{20L, 60L, 200L}) Bukkit.getScheduler().runTaskLater(plugin, this::checkOnline, t);
            }
            return;
        }
        if (!c.startsWith("whitelist") && !c.startsWith("op ")) return;
        // 正版 UUID 查询可能是异步的，多检查几次
        for (long t : new long[]{20L, 60L, 200L}) Bukkit.getScheduler().runTaskLater(plugin, () -> { check(); fixOps(); }, t);
    }

    // ---------- 离线模式：白名单 ----------
    private void check() {
        File dir = Bukkit.getWorldContainer();
        File wl = new File(dir, "whitelist.json");
        if (wl.lastModified() != seenWl) {
            if (fix(wl)) {
                Bukkit.reloadWhitelist();
                plugin.getLogger().info("白名单里的正版 UUID 已改成离线 UUID");
            }
            seenWl = wl.lastModified();
        }
        // ops.json 不直接改：服务器内存里的 OP 名单由 fixOps() 改（马上生效，服务器自己会写回文件）
    }

    /** 改了返回 true */
    private boolean fix(File f) {
        if (!f.isFile()) return false;
        try {
            JsonElement root = JsonParser.parseString(Files.readString(f.toPath(), StandardCharsets.UTF_8));
            if (!root.isJsonArray()) return false;
            JsonArray in = root.getAsJsonArray(), out = new JsonArray();
            java.util.Set<String> seen = new java.util.HashSet<>();
            boolean changed = false;
            for (JsonElement el : in) {
                if (!el.isJsonObject()) continue;
                JsonObject o = el.getAsJsonObject();
                if (!o.has("name") || o.get("name").isJsonNull()) { out.add(o); continue; }
                String name = o.get("name").getAsString();
                String want = offline(name).toString();
                if (!want.equals(o.has("uuid") ? o.get("uuid").getAsString() : "")) {
                    o.addProperty("uuid", want);
                    changed = true;
                }
                if (seen.add(want)) out.add(o);
                else changed = true; // 去掉重复
            }
            if (!changed) return false;
            writeAtomic(f, gson.toJson(out));
            return true;
        } catch (Exception ex) {
            plugin.getLogger().warning("检查 " + f.getName() + " 失败：" + ex.getMessage());
            return false;
        }
    }

    // ---------- 正版模式：白名单 ----------
    record Resolved(String name, UUID id) {}

    private static String key(String name) {
        return name.toLowerCase(Locale.ROOT);
    }

    /** whitelist.txt + admins.txt 里的名字（不分大小写去重，保留先出现的写法） */
    private static List<String> desiredNames() {
        Map<String, String> byKey = new LinkedHashMap<>();
        for (String n : whitelisted()) byKey.putIfAbsent(key(n), n);
        for (String n : admins()) byKey.putIfAbsent(key(n), n);
        return new ArrayList<>(byKey.values());
    }

    /** 名字的 UUID 是不是离线 UUID（或空的/坏掉的） */
    private static boolean offlineOrBad(String name, String uuid) {
        if (uuid == null || uuid.isEmpty()) return true;
        if (offline(name).toString().equalsIgnoreCase(uuid)) return true;
        try {
            return UUID.fromString(uuid).version() == 3;
        } catch (IllegalArgumentException e) {
            return true;
        }
    }

    private static final java.net.http.HttpClient HTTP = java.net.http.HttpClient.newBuilder()
            .connectTimeout(java.time.Duration.ofSeconds(3)).build();

    /** 直接问 Mojang 要正版 UUID：Paper 的档案缓存可能还留着 usercache.json 里的旧离线 UUID，不能信 */
    private static Resolved mojangLookup(String name) {
        String enc = java.net.URLEncoder.encode(name, StandardCharsets.UTF_8);
        for (String url : new String[]{
                "https://api.minecraftservices.com/minecraft/profile/lookup/name/" + enc,
                "https://api.mojang.com/users/profiles/minecraft/" + enc}) {
            try {
                java.net.http.HttpRequest req = java.net.http.HttpRequest.newBuilder(java.net.URI.create(url))
                        .timeout(java.time.Duration.ofSeconds(4)).header("Accept", "application/json").GET().build();
                java.net.http.HttpResponse<String> resp = HTTP.send(req, java.net.http.HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
                if (resp.statusCode() != 200) continue;
                JsonObject o = JsonParser.parseString(resp.body()).getAsJsonObject();
                String id = o.has("id") && o.get("id").isJsonPrimitive() ? o.get("id").getAsString() : "";
                String nm = o.has("name") && o.get("name").isJsonPrimitive() ? o.get("name").getAsString() : name;
                if (!id.matches("[0-9a-fA-F]{32}") || !nm.equalsIgnoreCase(name)) continue;
                UUID uuid = UUID.fromString(id.replaceFirst("(.{8})(.{4})(.{4})(.{4})(.{12})", "$1-$2-$3-$4-$5"));
                if (offlineOrBad(name, uuid.toString())) continue;
                return new Resolved(nm, uuid);
            } catch (Throwable ignored) {
            }
        }
        return null;
    }

    /** 文件不存在返回空数组；存在但读不出来/不是 JSON 数组返回 null，调用方不能拿空数组覆盖原文件 */
    static JsonArray readArray(File f) {
        if (!f.isFile()) return new JsonArray();
        try {
            JsonElement root = JsonParser.parseString(Files.readString(f.toPath(), StandardCharsets.UTF_8));
            if (root.isJsonArray()) return root.getAsJsonArray();
        } catch (Exception ignored) {
        }
        return null;
    }

    /** 同目录临时文件写完再原子替换；不支持原子移动时退回普通替换。失败会删掉临时文件 */
    static void writeAtomic(File f, String content) throws IOException {
        File abs = f.getAbsoluteFile();
        File tmp = new File(abs.getParentFile(), abs.getName() + ".tmp");
        try {
            Files.writeString(tmp.toPath(), content, StandardCharsets.UTF_8);
            try {
                Files.move(tmp.toPath(), abs.toPath(), StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
            } catch (AtomicMoveNotSupportedException ex) {
                Files.move(tmp.toPath(), abs.toPath(), StandardCopyOption.REPLACE_EXISTING);
            }
        } catch (IOException ex) {
            try { Files.deleteIfExists(tmp.toPath()); } catch (IOException ignored) {}
            throw ex;
        }
    }

    private void warnBadWl(File wl) {
        long now = System.currentTimeMillis();
        if (now - lastBadWlWarn < 60_000) return;
        lastBadWlWarn = now;
        plugin.getLogger().warning("白名单文件 " + wl.getName() + " 格式不对（读不出来或不是 JSON 数组），这轮先不改它，原文件保持不动，请管理员检查");
    }

    /** 每分钟（开服 1 秒后第一次）：看名单和 whitelist.json 缺哪些正版 UUID，异步去 Mojang 查（不在主线程做网络请求） */
    private void checkOnline() {
        if (onlineBusy || !plugin.isEnabled()) return;
        File wl = new File(Bukkit.getWorldContainer(), "whitelist.json");
        String namesSig = namesStamp();
        String wlSig = stamp(wl.isFile() ? wl : null);
        if (onlineInit && onlineSettled && onlinePending.isEmpty()
                && namesSig.equals(onlineNamesSig) && wlSig.equals(onlineWlSig)) return;
        onlineSettled = false;
        List<String> desired = desiredNames();
        JsonArray cur = readArray(wl);
        if (cur == null) { // whitelist.json 存在但损坏：不覆盖、不初始化，等管理员修好再同步
            warnBadWl(wl);
            return;
        }
        if (!onlineInit) {
            onlineInit = true;
            Set<String> have = new HashSet<>();
            for (JsonElement el : cur) {
                if (!el.isJsonObject()) continue;
                JsonObject o = el.getAsJsonObject();
                if (o.has("name") && o.get("name").isJsonPrimitive()) have.add(key(o.get("name").getAsString()));
            }
            for (String n : desired) if (!have.contains(key(n))) onlinePending.putIfAbsent(key(n), n);
        }
        Map<String, String> ask = new LinkedHashMap<>();
        for (String n : desired) ask.putIfAbsent(key(n), n);
        ask.putAll(onlinePending);
        for (JsonElement el : cur) {
            if (!el.isJsonObject()) continue;
            JsonObject o = el.getAsJsonObject();
            if (!o.has("name") || !o.get("name").isJsonPrimitive()) continue;
            String n = o.get("name").getAsString();
            if (!n.matches("[A-Za-z0-9_]{2,16}")) continue;
            String u = o.has("uuid") && o.get("uuid").isJsonPrimitive() ? o.get("uuid").getAsString() : "";
            if (offlineOrBad(n, u)) ask.putIfAbsent(key(n), n);
        }
        ask.keySet().removeAll(onlineResolved.keySet());
        if (ask.isEmpty()) {
            if (applyOnline(wl)) {
                onlineSettled = true;
                onlineNamesSig = namesSig;
                onlineWlSig = wlSig;
            }
            return;
        }
        Map<String, PlayerProfile> profiles = new LinkedHashMap<>();
        for (Map.Entry<String, String> e : ask.entrySet()) profiles.put(e.getKey(), Bukkit.createProfile(e.getValue()));
        onlineBusy = true;
        try {
            Bukkit.getScheduler().runTaskAsynchronously(plugin, () -> {
                Map<String, Resolved> ok = new LinkedHashMap<>();
                List<String> bad = new ArrayList<>();
                for (Map.Entry<String, PlayerProfile> e : profiles.entrySet()) {
                    String k = e.getKey();
                    String shown = ask.getOrDefault(k, k);
                    Resolved got = null;
                    try {
                        PlayerProfile p = e.getValue();
                        if (p != null && p.complete(false) && p.getId() != null) {
                            String nm = p.getName();
                            String who = nm == null || nm.isBlank() ? shown : nm;
                            if (!offlineOrBad(who, p.getId().toString())) got = new Resolved(who, p.getId());
                        }
                    } catch (Throwable ignored) {
                    }
                    if (got == null) got = mojangLookup(shown);
                    if (got != null) ok.put(k, got);
                    else bad.add(shown);
                }
                try {
                    Bukkit.getScheduler().runTask(plugin, () -> {
                        try {
                            if (!plugin.isEnabled()) return;
                            for (Map.Entry<String, Resolved> e : ok.entrySet()) {
                                onlineResolved.put(e.getKey(), e.getValue());
                                if (onlineWarned.remove(e.getKey()))
                                    plugin.getLogger().info("白名单：" + e.getValue().name() + " 的正版 UUID 已查到");
                            }
                            for (String n : bad) {
                                if (onlineWarned.add(key(n)))
                                    plugin.getLogger().warning("白名单：" + n + " 的正版 UUID 没查到（名字写错或连不上 Mojang），稍后自动重试");
                            }
                            applyOnline(wl);
                        } finally {
                            onlineBusy = false;
                        }
                    });
                } catch (Throwable t) {
                    onlineBusy = false;
                }
            });
        } catch (Throwable t) {
            onlineBusy = false;
        }
    }

    /** 主线程：把查到的正版 UUID 写进 whitelist.json 并重载；没有变化就不写。成功返回 true */
    private boolean applyOnline(File wl) {
        try {
            JsonArray in = readArray(wl);
            if (in == null) {
                warnBadWl(wl);
                return false;
            }
            JsonArray out = new JsonArray();
            List<String> adds = new ArrayList<>(onlinePending.values());
            List<String> changes = mergeOnline(in, out, onlineResolved, adds);
            // 已经在白名单里的名字不再重复补（控制台加过、或者已经补过）
            Set<String> have = new HashSet<>();
            for (JsonElement el : out) {
                if (el.isJsonObject() && el.getAsJsonObject().has("name") && el.getAsJsonObject().get("name").isJsonPrimitive())
                    have.add(key(el.getAsJsonObject().get("name").getAsString()));
            }
            onlinePending.keySet().removeIf(have::contains);
            if (changes.isEmpty()) return true;
            writeAtomic(wl, gson.toJson(out));
            Bukkit.reloadWhitelist();
            plugin.getLogger().info("白名单已按正版 UUID 更新：" + String.join("，", changes));
            return true;
        } catch (Exception ex) {
            plugin.getLogger().warning("同步正版白名单失败：" + ex.getMessage());
            return false;
        }
    }

    /**
     * 纯数据合并（不碰 Bukkit）：
     * - 已有条目：名字查到了正版 UUID 且和记录不一样（旧离线 UUID、空的或坏的 UUID、写错的），改成查到的 UUID 和名字；
     * - 重复条目去掉；没有名字的条目原样保留（控制台加的人不乱动）；
     * - adds 里的名字（名单里新加的）查到正版 UUID 且 whitelist.json 里还没有才补上；查不到的不写（等下次重试）。
     * 返回每条改动（中文，写日志用）；空列表表示文件不用改。
     */
    static List<String> mergeOnline(JsonArray in, JsonArray out, Map<String, Resolved> resolved, List<String> adds) {
        List<String> changes = new ArrayList<>();
        Map<String, Integer> nameAt = new LinkedHashMap<>();
        Map<String, Integer> uuidAt = new LinkedHashMap<>();
        for (JsonElement el : in) {
            if (!el.isJsonObject()) {
                out.add(el);
                continue;
            }
            JsonObject o = el.getAsJsonObject();
            if (!o.has("name") || o.get("name").isJsonNull()) {
                out.add(o);
                continue;
            }
            String name = o.get("name").getAsString();
            String oldUuid = o.has("uuid") && !o.get("uuid").isJsonNull() ? o.get("uuid").getAsString() : "";
            Resolved r = resolved.get(key(name));
            JsonObject keep = o;
            if (r != null && !offlineOrBad(r.name(), r.id().toString()) && !r.id().toString().equalsIgnoreCase(oldUuid)) {
                keep = o.deepCopy();
                keep.addProperty("uuid", r.id().toString());
                keep.addProperty("name", r.name());
                changes.add(r.name() + " 改为正版 UUID");
            }
            String uuid = keep.has("uuid") && !keep.get("uuid").isJsonNull() ? keep.get("uuid").getAsString().toLowerCase(Locale.ROOT) : "";
            String nm = keep.has("name") && !keep.get("name").isJsonNull() ? keep.get("name").getAsString() : name;
            String nk = key(nm);
            boolean off = offlineOrBad(nm, uuid);
            if (!uuid.isEmpty() && uuidAt.containsKey(uuid)) {
                changes.add(nm + " 的重复条目已去掉");
                continue;
            }
            Integer ni = nameAt.get(nk);
            if (ni != null) {
                JsonObject prev = (JsonObject) out.get(ni);
                String prevName = prev.has("name") && !prev.get("name").isJsonNull() ? prev.get("name").getAsString() : nm;
                String prevUuid = prev.has("uuid") && !prev.get("uuid").isJsonNull() ? prev.get("uuid").getAsString().toLowerCase(Locale.ROOT) : "";
                boolean prevOff = offlineOrBad(prevName, prevUuid);
                if (off || !prevOff) {
                    changes.add(nm + " 的重复条目已去掉");
                    continue;
                }
                // 同名条目：留下不是离线 UUID 的那个
                if (!prevUuid.isEmpty()) uuidAt.remove(prevUuid);
                out.set(ni, keep);
                if (!uuid.isEmpty()) uuidAt.put(uuid, ni);
                changes.add(nm + " 的重复条目已去掉");
                continue;
            }
            int idx = out.size();
            out.add(keep);
            nameAt.put(nk, idx);
            if (!uuid.isEmpty()) uuidAt.put(uuid, idx);
        }
        for (String n : adds) {
            String k = key(n);
            if (nameAt.containsKey(k)) continue;
            Resolved r = resolved.get(k);
            if (r == null || offlineOrBad(r.name(), r.id().toString())) continue; // 还没查到：不写离线 UUID，等下次重试
            String uuid = r.id().toString().toLowerCase(Locale.ROOT);
            if (uuidAt.containsKey(uuid)) continue;
            JsonObject o = new JsonObject();
            o.addProperty("uuid", r.id().toString());
            o.addProperty("name", r.name());
            int idx = out.size();
            out.add(o);
            nameAt.put(k, idx);
            uuidAt.put(uuid, idx);
            changes.add("加入 " + r.name());
        }
        return changes;
    }
}
