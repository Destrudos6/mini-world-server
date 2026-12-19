package site.zefx.jianghu;

import com.google.gson.Gson;
import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import net.kyori.adventure.resource.ResourcePackInfo;
import net.kyori.adventure.resource.ResourcePackRequest;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import org.bukkit.Bukkit;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.event.player.PlayerResourcePackStatusEvent;
import org.bukkit.plugin.Plugin;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.time.Duration;
import java.util.HexFormat;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.stream.Stream;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;
import java.util.zip.ZipOutputStream;

/**
 * 服务器资源包：开服时把三份合成一个包，传到网页（mc.zefx.site/pack.zip），玩家进服时下发（可选，拒绝也能玩）。
 * <ul>
 *   <li>MC GUI 的菜单界面包（plugins/MCGUI/pack.zip；MCGUI 配成 external + public-url 留空，由这里统一下发）</li>
 *   <li>BetterModel 按 plugins/BetterModel/models 生成的首领模型包</li>
 *   <li>本插件 jar 里 pack/ 下的道具外观（scripts/gen_item_looks.py 生成）</li>
 * </ul>
 * 任何一份变了（比如 BetterModel 重载），半分钟内重新合成；哈希变了就重新上传、给在线玩家重发，玩家客户端会自动重新下载。
 */
final class LookPack implements Listener {
    static final UUID PACK_ID = UUID.nameUUIDFromBytes("jianghu:look-pack".getBytes(StandardCharsets.UTF_8));
    private static final Gson GSON = new Gson();
    private static final long FIXED_TIME = 946684800000L; // 2000-01-01：压缩包里的时间固定，内容不变哈希就不变

    private final JiangHu plugin;
    private final long started = System.currentTimeMillis();
    private final Set<UUID> loaded = ConcurrentHashMap.newKeySet();
    private final Map<UUID, String> sent = new ConcurrentHashMap<>();
    private volatile String sig = "";
    private volatile String sha;
    private volatile boolean hosted;
    private volatile int size;

    LookPack(JiangHu plugin) {
        this.plugin = plugin;
        Bukkit.getScheduler().runTaskTimerAsynchronously(plugin, this::check, 20L * 8, 20L * 30);
    }

    private boolean enabled() {
        return plugin.getConfig().getBoolean("resource-pack.enabled", true);
    }

    /** 玩家装好了这个包（首领模型只给这些玩家显示） */
    boolean has(Player p) {
        return loaded.contains(p.getUniqueId());
    }

    String status() {
        return sha == null ? "还没合成" : (hosted ? "已上传" : "未上传") + "，" + size / 1024 + " KB，sha1 " + sha;
    }

    // =====================================================================
    // 合成
    // =====================================================================
    private Path mcguiPack() {
        Plugin m = Bukkit.getPluginManager().getPlugin("MCGUI");
        if (m == null || !m.isEnabled()) return null;
        Path p = m.getDataFolder().toPath().resolve("pack.zip");
        return Files.isRegularFile(p) ? p : null;
    }

    private Path bmPack() {
        Plugin b = Bukkit.getPluginManager().getPlugin("BetterModel");
        if (b == null || !b.isEnabled()) return null;
        Path dir = b.getDataFolder().toPath();
        for (Path p : new Path[]{dir.resolve("build.zip"), dir.resolve("build")}) if (Files.exists(p)) return p;
        return null;
    }

    private static String stamp(Path p) {
        if (p == null) return "-";
        try (Stream<Path> s = Files.isDirectory(p) ? Files.walk(p) : Stream.of(p)) {
            long[] acc = {0, 0};
            s.filter(Files::isRegularFile).forEach(f -> {
                try {
                    acc[0] += Files.size(f);
                    acc[1] = Math.max(acc[1], Files.getLastModifiedTime(f).toMillis());
                } catch (IOException ignored) {
                }
            });
            return p.getFileName() + ":" + acc[0] + ":" + acc[1];
        } catch (IOException e) {
            return "?";
        }
    }

    private synchronized void check() {
        if (!enabled()) return;
        try {
            Path mc = mcguiPack(), bm = bmPack();
            boolean wantBm = Bukkit.getPluginManager().isPluginEnabled("BetterModel");
            if (wantBm && bm == null && System.currentTimeMillis() - started < 180_000) return; // 等 BetterModel 生成完
            String now = stamp(mc) + "|" + stamp(bm) + "|" + plugin.getPluginMeta().getVersion();
            if (!now.equals(sig) || sha == null) {
                // 文件还在写：两次检查之间没变化再合成
                Thread.sleep(1500);
                if (!now.equals(stamp(mc) + "|" + stamp(bm) + "|" + plugin.getPluginMeta().getVersion())) return;
                byte[] zip = build(mc, bm);
                String h = sha1(zip);
                Files.write(plugin.getDataFolder().toPath().resolve("pack.zip"), zip);
                sig = now;
                if (!h.equals(sha)) {
                    sha = h;
                    size = zip.length;
                    hosted = false;
                    plugin.getLogger().info("资源包已合成：" + zip.length / 1024 + " KB（菜单" + (mc != null ? "✓" : "✗") + " 首领模型" + (bm != null ? "✓" : "✗") + " 道具外观✓）");
                }
            }
            if (!hosted) upload();
        } catch (Exception e) {
            plugin.getLogger().warning("资源包合成失败：" + e);
        }
    }

    private byte[] build(Path mc, Path bm) throws IOException {
        TreeMap<String, byte[]> out = new TreeMap<>();
        JsonObject mcMeta = null;
        // 1. MC GUI（保留它的 overlays：不同游戏版本用不同的着色器）
        if (mc != null) {
            for (Map.Entry<String, byte[]> e : readZip(Files.readAllBytes(mc)).entrySet()) {
                if (e.getKey().equals("pack.mcmeta")) mcMeta = GSON.fromJson(new String(e.getValue(), StandardCharsets.UTF_8), JsonObject.class);
                else out.put(e.getKey(), e.getValue());
            }
        }
        // 2. BetterModel
        if (bm != null) {
            Map<String, byte[]> files = Files.isDirectory(bm) ? readDir(bm) : readZip(Files.readAllBytes(bm));
            for (Map.Entry<String, byte[]> e : files.entrySet()) {
                if (e.getKey().equals("pack.mcmeta") || e.getKey().equals("pack.png")) continue;
                merge(out, e.getKey(), e.getValue());
            }
        }
        // 3. 道具外观（jar 里 pack/，按 files.txt 清单）
        try (InputStream in = plugin.getResource("pack/files.txt")) {
            if (in != null) {
                for (String line : new String(in.readAllBytes(), StandardCharsets.UTF_8).split("\n")) {
                    line = line.trim();
                    if (line.isEmpty()) continue;
                    try (InputStream f = plugin.getResource("pack/" + line)) {
                        if (f != null) merge(out, line, f.readAllBytes());
                    }
                }
            }
        }
        // pack.mcmeta
        JsonObject pack = new JsonObject();
        pack.addProperty("description", "迷你世界：菜单界面、暮色世界和特殊道具的外观｜含暮色森林素材 CC BY-NC-SA 4.0，详见 credits.txt");
        int min = 46, max = 104;
        if (mcMeta != null && mcMeta.has("pack")) {
            JsonObject p = mcMeta.getAsJsonObject("pack");
            if (p.has("min_format")) min = Math.max(min, p.get("min_format").getAsInt());
            if (p.has("max_format")) max = p.get("max_format").getAsInt();
        }
        pack.addProperty("min_format", min);
        pack.addProperty("max_format", max);
        JsonObject meta = new JsonObject();
        meta.add("pack", pack);
        if (mcMeta != null && mcMeta.has("overlays")) meta.add("overlays", mcMeta.get("overlays"));
        out.put("pack.mcmeta", GSON.toJson(meta).getBytes(StandardCharsets.UTF_8));

        ByteArrayOutputStream bos = new ByteArrayOutputStream();
        try (ZipOutputStream zos = new ZipOutputStream(bos)) {
            zos.setLevel(9);
            for (Map.Entry<String, byte[]> e : out.entrySet()) {
                ZipEntry z = new ZipEntry(e.getKey());
                z.setTime(FIXED_TIME);
                zos.putNextEntry(z);
                zos.write(e.getValue());
                zos.closeEntry();
            }
        }
        return bos.toByteArray();
    }

    /** 同名文件：图集（atlases）合并 sources，其余后来的覆盖前面的 */
    private void merge(TreeMap<String, byte[]> out, String path, byte[] data) {
        byte[] old = out.get(path);
        if (old != null && path.contains("/atlases/") && path.endsWith(".json")) {
            try {
                JsonObject a = GSON.fromJson(new String(old, StandardCharsets.UTF_8), JsonObject.class);
                JsonObject b = GSON.fromJson(new String(data, StandardCharsets.UTF_8), JsonObject.class);
                JsonArray src = a.has("sources") ? a.getAsJsonArray("sources") : new JsonArray();
                if (b.has("sources")) src.addAll(b.getAsJsonArray("sources"));
                a.add("sources", src);
                out.put(path, GSON.toJson(a).getBytes(StandardCharsets.UTF_8));
                return;
            } catch (Exception ignored) {
            }
        }
        if (old != null && !java.util.Arrays.equals(old, data)) plugin.getLogger().info("资源包：" + path + " 两份都有，用后一份");
        out.put(path, data);
    }

    private static Map<String, byte[]> readZip(byte[] zip) throws IOException {
        Map<String, byte[]> m = new TreeMap<>();
        try (ZipInputStream z = new ZipInputStream(new java.io.ByteArrayInputStream(zip))) {
            ZipEntry e;
            while ((e = z.getNextEntry()) != null) if (!e.isDirectory()) m.put(e.getName(), z.readAllBytes());
        }
        return m;
    }

    private static Map<String, byte[]> readDir(Path dir) throws IOException {
        Map<String, byte[]> m = new TreeMap<>();
        try (Stream<Path> s = Files.walk(dir)) {
            for (Path f : (Iterable<Path>) s.filter(Files::isRegularFile)::iterator)
                m.put(dir.relativize(f).toString().replace('\\', '/'), Files.readAllBytes(f));
        }
        return m;
    }

    private static String sha1(byte[] b) throws Exception {
        return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-1").digest(b));
    }

    // =====================================================================
    // 上传到网页，玩家从 mc.zefx.site/pack.zip 下载（国内能连上）
    // =====================================================================
    private void upload() {
        String want = sha;
        try {
            byte[] data = Files.readAllBytes(plugin.getDataFolder().toPath().resolve("pack.zip"));
            if (!sha1(data).equals(want)) return;
            HttpClient http = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(10)).build();
            HttpResponse<String> cur = http.send(HttpRequest.newBuilder(URI.create(plugin.api.base() + "/pack.sha1")).timeout(Duration.ofSeconds(15))
                    .header("user-agent", "JiangHu-Bridge/1.0").build(), HttpResponse.BodyHandlers.ofString());
            if (!(cur.statusCode() == 200 && cur.body().trim().equals(want))) {
                HttpResponse<String> r = http.send(HttpRequest.newBuilder(URI.create(plugin.api.base() + "/api/server/pack"))
                        .timeout(Duration.ofSeconds(120)).header("x-server-key", plugin.api.key()).header("content-type", "application/zip")
                        .header("user-agent", "JiangHu-Bridge/1.0").POST(HttpRequest.BodyPublishers.ofByteArray(data)).build(), HttpResponse.BodyHandlers.ofString());
                JsonObject o = GSON.fromJson(r.body(), JsonObject.class);
                if (r.statusCode() != 200 || o == null || !want.equals(o.has("sha") ? o.get("sha").getAsString() : "")) {
                    plugin.getLogger().warning("上传资源包失败（" + r.statusCode() + "）：" + r.body());
                    return;
                }
                plugin.getLogger().info("资源包已传到网页（" + data.length / 1024 + " KB）");
            }
            if (!want.equals(sha)) return;
            hosted = true;
            Bukkit.getScheduler().runTask(plugin, () -> {
                for (Player p : Bukkit.getOnlinePlayers()) send(p);
            });
        } catch (Exception e) {
            plugin.getLogger().warning("上传资源包失败：" + e);
        }
    }

    // =====================================================================
    // 下发：可选（拒绝也能玩，只是看到原版样子）
    // =====================================================================
    void send(Player p) {
        String h = sha;
        if (!enabled() || !hosted || h == null || !p.isOnline()) return;
        if (h.equals(sent.get(p.getUniqueId()))) return;
        sent.put(p.getUniqueId(), h);
        String prompt = plugin.getConfig().getString("resource-pack.prompt", "菜单界面、暮色世界和特殊道具的外观，需要下载");
        boolean required = plugin.getConfig().getBoolean("resource-pack.required", false);
        try {
            ResourcePackInfo info = ResourcePackInfo.resourcePackInfo(PACK_ID, URI.create(plugin.api.base() + "/pack.zip?v=" + h), h);
            p.sendResourcePacks(ResourcePackRequest.resourcePackRequest().packs(info).required(required).replace(false)
                    .prompt(Component.text(prompt + "（约 " + Math.max(1, size / 1024) + " KB）", NamedTextColor.GOLD)));
        } catch (Exception e) {
            plugin.getLogger().warning("下发资源包失败：" + e);
        }
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void onJoin(PlayerJoinEvent e) {
        Player p = e.getPlayer();
        sent.remove(p.getUniqueId());
        loaded.remove(p.getUniqueId());
        Bukkit.getScheduler().runTaskLater(plugin, () -> send(p), 20L);
    }

    @EventHandler
    public void onQuit(PlayerQuitEvent e) {
        loaded.remove(e.getPlayer().getUniqueId());
        sent.remove(e.getPlayer().getUniqueId());
    }

    @EventHandler
    public void onStatus(PlayerResourcePackStatusEvent e) {
        if (!PACK_ID.equals(e.getID())) return;
        Player p = e.getPlayer();
        switch (e.getStatus()) {
            case SUCCESSFULLY_LOADED -> {
                loaded.add(p.getUniqueId());
                if (plugin.twilightModels != null) plugin.twilightModels.packLoaded(p);
            }
            case DECLINED -> {
                loaded.remove(p.getUniqueId());
                if (plugin.twilightModels != null) plugin.twilightModels.packGone(p);
                JiangHu.msg(p, Component.text("没下载外观包也能正常玩，只是首领和特殊道具显示原版样子。想要的话重新进服点「是」。", NamedTextColor.GRAY));
            }
            case FAILED_DOWNLOAD, INVALID_URL, FAILED_RELOAD, DISCARDED -> {
                loaded.remove(p.getUniqueId());
                if (plugin.twilightModels != null) plugin.twilightModels.packGone(p);
            }
            default -> {
            }
        }
    }
}
