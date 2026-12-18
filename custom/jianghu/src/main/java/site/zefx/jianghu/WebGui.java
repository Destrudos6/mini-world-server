package site.zefx.jianghu;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import org.bukkit.Bukkit;
import org.bukkit.Sound;
import org.bukkit.entity.Player;
import org.bukkit.event.Event;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.plugin.Plugin;

import java.io.InputStream;
import java.lang.reflect.Method;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.time.Duration;
import java.util.*;
import java.util.concurrent.ConcurrentHashMap;

/**
 * 用 MCGUI 插件画的界面（像网页一样，鼠标点）。
 * 每个玩家一套页面文件：plugins/MCGUI/pages/jh/<玩家>/*.html，数据变了就重写文件，MCGUI 一秒内刷新。
 * 没装 MCGUI、或者玩家没接受资源包时，退回箱子界面。
 */
final class WebGui implements Listener {
    private final JiangHu plugin;
    private final Path root;
    private final Method open, close, page, hasPack;
    private final Object engine;
    private final Map<UUID, String> rendered = new ConcurrentHashMap<>();
    private final Map<UUID, String[]> toast = new ConcurrentHashMap<>();
    private final Map<UUID, String> armed = new ConcurrentHashMap<>();
    private final Map<UUID, String> adminTarget = new ConcurrentHashMap<>();
    private final Set<String> icons = ConcurrentHashMap.newKeySet();

    private WebGui(JiangHu plugin, Plugin mcgui) throws Exception {
        this.plugin = plugin;
        ClassLoader cl = mcgui.getClass().getClassLoader();
        Class<?> api = cl.loadClass("ai.resourcepack.ui.MCGUI");
        open = api.getMethod("open", Player.class, String.class);
        close = api.getMethod("close", Player.class);
        page = api.getMethod("page", Player.class);
        Class<?> fw = cl.loadClass("ai.resourcepack.ui.framework.api.UIFramework");
        engine = fw.getMethod("get").invoke(null);
        hasPack = fw.getMethod("hasPack", Player.class);
        root = mcgui.getDataFolder().toPath().resolve("pages").resolve("jh");
        @SuppressWarnings("unchecked")
        Class<? extends Event> click = (Class<? extends Event>) cl.loadClass("ai.resourcepack.ui.event.PageClickEvent");
        Method getPlayer = click.getMethod("getPlayer"), getAttr = click.getMethod("getAttribute", String.class), getPage = click.getMethod("getPage");
        Bukkit.getPluginManager().registerEvent(click, this, EventPriority.NORMAL, (l, ev) -> {
            try {
                if (!click.isInstance(ev)) return;
                String pg = (String) getPage.invoke(ev);
                if (pg == null || !pg.startsWith("jh/")) return;
                String act = (String) getAttr.invoke(ev, "data-do");
                if (act != null) handle((Player) getPlayer.invoke(ev), act);
            } catch (Exception e) {
                plugin.getLogger().warning("界面点击出错：" + e);
            }
        }, plugin);
    }

    /** MCGUI 在就建一个，不在就返回 null */
    static WebGui tryCreate(JiangHu plugin) {
        Plugin m = Bukkit.getPluginManager().getPlugin("MCGUI");
        if (m == null || !m.isEnabled()) return null;
        try {
            WebGui g = new WebGui(plugin, m);
            g.setup();
            return g;
        } catch (Throwable e) {
            plugin.getLogger().warning("MCGUI 界面没能启用，改用箱子界面：" + e);
            return null;
        }
    }

    // ---------- 准备：字体、样式、图标、资源包 ----------
    private void setup() throws Exception {
        Files.createDirectories(root.resolve("fonts"));
        Files.createDirectories(root.resolve("icons"));
        for (String f : List.of("NotoSansSC-400.ttf", "NotoSansSC-700.ttf")) {
            Path to = root.resolve("fonts").resolve(f);
            if (Files.exists(to)) continue;
            try (InputStream in = plugin.getResource("fonts/" + f)) {
                if (in != null) Files.copy(in, to, StandardCopyOption.REPLACE_EXISTING);
            }
        }
        try (InputStream in = plugin.getResource("gui/jh.css")) {
            if (in != null) Files.copy(in, root.resolve("jh.css"), StandardCopyOption.REPLACE_EXISTING);
        }
        try (var s = Files.list(root.resolve("icons"))) {
            s.forEach(p -> icons.add(p.getFileName().toString().replace(".png", "")));
        }
        // 旧的玩家页面清掉
        try (var s = Files.list(root)) {
            s.filter(Files::isDirectory).filter(p -> p.getFileName().toString().startsWith("u-")).forEach(WebGui::deleteTree);
        }
        Bukkit.getScheduler().runTaskTimerAsynchronously(plugin, this::fetchIcons, 100L, 20L * 600);
        Bukkit.getScheduler().runTaskLaterAsynchronously(plugin, this::uploadPack, 60L);
    }

    private static void deleteTree(Path p) {
        try (var s = Files.walk(p)) {
            s.sorted(Comparator.reverseOrder()).forEach(f -> f.toFile().delete());
        } catch (Exception ignored) {
        }
    }

    /** 商品图标从网页拿（网页从 GitHub 图标分支转发） */
    private void fetchIcons() {
        HttpClient http = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(10)).build();
        for (JsonElement el : plugin.shop) {
            String id = el.getAsJsonObject().get("id").getAsString();
            if (id.startsWith("ticket:")) id = id.endsWith("global") ? "phantom_membrane" : "feather";
            if (icons.contains(id)) continue;
            try {
                HttpResponse<byte[]> r = http.send(HttpRequest.newBuilder(URI.create(plugin.api.base() + "/icons/" + id + ".png"))
                        .timeout(Duration.ofSeconds(15)).header("user-agent", "JiangHu-Bridge/1.0").build(), HttpResponse.BodyHandlers.ofByteArray());
                if (r.statusCode() == 200 && r.body().length > 100) {
                    Files.write(root.resolve("icons").resolve(id + ".png"), r.body());
                    icons.add(id);
                }
            } catch (Exception ignored) {
            }
        }
    }

    /** MCGUI 造的资源包传到网页上，玩家从 mc.zefx.site/pack.zip 下载（国内能连上） */
    private void uploadPack() {
        try {
            Path pack = root.getParent().getParent().resolve("pack.zip");
            if (!Files.exists(pack)) return;
            byte[] data = Files.readAllBytes(pack);
            String sha = HexFormat.of().formatHex(java.security.MessageDigest.getInstance("SHA-1").digest(data));
            HttpClient http = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(10)).build();
            HttpResponse<String> cur = http.send(HttpRequest.newBuilder(URI.create(plugin.api.base() + "/pack.sha1")).timeout(Duration.ofSeconds(15)).header("user-agent", "JiangHu-Bridge/1.0").build(),
                    HttpResponse.BodyHandlers.ofString());
            if (cur.statusCode() == 200 && cur.body().trim().equals(sha)) return;
            HttpResponse<String> r = http.send(HttpRequest.newBuilder(URI.create(plugin.api.base() + "/api/server/pack"))
                    .timeout(Duration.ofSeconds(60)).header("x-server-key", plugin.api.key()).header("content-type", "application/zip")
                    .header("user-agent", "JiangHu-Bridge/1.0").POST(HttpRequest.BodyPublishers.ofByteArray(data)).build(), HttpResponse.BodyHandlers.ofString());
            plugin.getLogger().info(r.statusCode() == 200 ? "界面资源包已传到网页（" + data.length / 1024 + " KB）" : "上传界面资源包失败：" + r.body());
        } catch (Exception e) {
            plugin.getLogger().warning("上传界面资源包失败：" + e);
        }
    }

    // ---------- 打开 ----------
    private String dir(Player p) {
        return "u-" + p.getUniqueId().toString().substring(0, 8);
    }

    boolean usable(Player p) {
        try {
            return (boolean) hasPack.invoke(engine, p);
        } catch (Exception e) {
            return false;
        }
    }

    boolean isOpen(Player p) {
        try {
            Object s = page.invoke(null, p);
            return s != null && s.toString().startsWith("jh/");
        } catch (Exception e) {
            return false;
        }
    }

    void close(Player p) {
        try {
            close.invoke(null, p);
        } catch (Exception ignored) {
        }
    }

    /** 打开某一页；返回 false 表示用不了（调用方改用箱子界面） */
    boolean open(Player p, String name) {
        if (!usable(p)) return false;
        writeAll(p, true);
        Bukkit.getScheduler().runTaskLater(plugin, () -> {
            try {
                open.invoke(null, p, "jh/" + dir(p) + "/" + name);
            } catch (Exception e) {
                plugin.getLogger().warning("打开界面失败：" + e.getCause());
                plugin.menuGui.open(p);
            }
        }, 1L);
        return true;
    }

    /** 同步后：数据有变化、页面开着的玩家重写页面 */
    void onSync() {
        for (Player p : Bukkit.getOnlinePlayers()) if (isOpen(p)) writeAll(p, false);
    }

    void quit(Player p) {
        rendered.remove(p.getUniqueId());
        armed.remove(p.getUniqueId());
        toast.remove(p.getUniqueId());
        Path d = root.resolve(dir(p));
        Bukkit.getScheduler().runTaskAsynchronously(plugin, () -> deleteTree(d));
    }

    private void say(Player p, String text, boolean ok) {
        toast.put(p.getUniqueId(), new String[]{text, ok ? "ok" : "bad", String.valueOf(System.currentTimeMillis() + 4000)});
        p.playSound(p.getLocation(), ok ? Sound.ENTITY_EXPERIENCE_ORB_PICKUP : Sound.ENTITY_VILLAGER_NO, 0.6f, 1.2f);
        writeAll(p, false);
        Bukkit.getScheduler().runTaskLater(plugin, () -> { if (p.isOnline() && isOpen(p)) writeAll(p, false); }, 90L);
    }

    // ---------- 点击 ----------
    private void handle(Player p, String act) {
        String[] a = act.split(":");
        switch (a[0]) {
            case "cmd" -> { // 留在界面里执行（回城、坐下等先关界面）
                close(p);
                Bukkit.getScheduler().runTaskLater(plugin, () -> plugin.run(p, a[1].replace('+', ' ')), 2L);
            }
            case "here" -> { // 不关界面执行，比如接受传送、时间天气
                plugin.run(p, a[1].replace('+', ' '));
                say(p, "已执行", true);
            }
            case "buy" -> buy(p, a[1], Integer.parseInt(a[2]));
            case "fly" -> {
                close(p);
                Bukkit.getScheduler().runTaskLater(plugin, () -> p.performCommand("jh fly " + (a[1].equals("global") ? "全图" : "领地")), 2L);
            }
            case "title" -> {
                close(p);
                Bukkit.getScheduler().runTaskLater(plugin, () -> plugin.dialogs().openTitle(p), 2L);
            }
            case "web" -> {
                close(p);
                Bukkit.getScheduler().runTaskLater(plugin, () -> p.performCommand("web"), 2L);
            }
            case "pick" -> { // 管理员选玩家
                if (!p.hasPermission("jianghu.admin")) return;
                adminTarget.put(p.getUniqueId(), a[1]);
                armed.remove(p.getUniqueId());
                writeAll(p, false);
                open(p, "player");
            }
            case "adm" -> admin(p, a);
            case "admdata" -> {
                if (!p.hasPermission("jianghu.admin")) return;
                close(p);
                String t = adminTarget.getOrDefault(p.getUniqueId(), "");
                Bukkit.getScheduler().runTaskLater(plugin, () -> plugin.dialogs().openAdminData(p, a.length > 1 ? a[1] : t), 2L);
            }
            case "tpa" -> {
                plugin.run(p, "tpa " + a[1]);
                say(p, "已向 " + a[1] + " 发送传送请求，等对方同意", true);
            }
            default -> {
            }
        }
    }

    private void buy(Player p, String key, int count) {
        JsonObject it = null;
        for (JsonElement el : plugin.shop) if (el.getAsJsonObject().get("key").getAsString().equals(key)) it = el.getAsJsonObject();
        if (it == null) return;
        JsonObject item = it;
        plugin.api.post("/api/server/buy", Map.of("uuid", p.getUniqueId().toString(), "name", p.getName(), "item", key, "count", count))
                .thenAccept(r -> Bukkit.getScheduler().runTask(plugin, () -> {
                    if (r.has("error")) {
                        say(p, r.get("error").getAsString(), false);
                        return;
                    }
                    JsonObject me = plugin.cache.get(p.getUniqueId());
                    if (me != null && r.has("coins")) {
                        me.addProperty("coins", r.get("coins").getAsInt());
                        me.addProperty("orders", me.get("orders").getAsInt() + 1);
                    }
                    say(p, "已买 " + item.get("name").getAsString() + " ×" + item.get("amount").getAsInt() * count + "，花了 " + r.get("price").getAsInt() + " 金币", true);
                }));
    }

    private void admin(Player p, String[] a) {
        if (!p.hasPermission("jianghu.admin") || a.length < 5) return;
        String target = a[1], action = a[2], mode = a[4];
        int amount = Integer.parseInt(a[3]);
        boolean rw = a.length > 5 && a[5].equals("1");
        if (action.equals("reset")) { // 重置要点两次
            String key = "reset:" + target;
            if (!key.equals(armed.get(p.getUniqueId()))) {
                armed.put(p.getUniqueId(), key);
                say(p, "再点一次「重置」确认，" + target + " 的数据会全部清零", false);
                return;
            }
            armed.remove(p.getUniqueId());
        }
        plugin.api.post("/api/server/admin", Map.of("by", p.getName(), "action", action, "target", target,
                "amount", amount, "mode", mode, "rewards", rw)).thenAccept(r -> Bukkit.getScheduler().runTask(plugin, () -> {
            if (r.has("error")) {
                say(p, r.get("error").getAsString(), false);
                return;
            }
            JsonObject pl = r.getAsJsonObject("player");
            plugin.menuGui.remember(target, pl);
            say(p, pl.get("name").getAsString() + " 现在 Lv." + pl.get("level").getAsInt() + "，" + pl.get("coins").getAsInt() + " 金币", true);
        }));
    }

    // ---------- 生成页面 ----------
    private static String esc(Object o) {
        return String.valueOf(o).replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;").replace("\"", "&quot;")
                .replace("{", "&#123;").replace("}", "&#125;").replace("%", "&#37;");
    }

    private static String btn(String label, String sub, String act, String cls) {
        return "<div class=\"tile " + cls + "\" data-event=\"jh\" data-do=\"" + esc(act) + "\"><b>" + esc(label) + "</b>"
                + (sub == null || sub.isEmpty() ? "" : "<small>" + esc(sub) + "</small>") + "</div>";
    }

    private String locked(Player p, String perm, String label, String sub, String act) {
        if (perm == null || p.hasPermission(perm)) return btn(label, sub, act, "");
        int lv = plugin.menuGui.unlockLevel(perm);
        return "<div class=\"tile off\"><b>" + esc(label) + "</b><small>" + (lv > 0 ? "Lv." + lv + " 解锁" : "未解锁") + "</small></div>";
    }

    private String head(String title) {
        return "<!doctype html><html><head><meta charset=\"utf-8\"><title>" + esc(title) + "</title>"
                + "<meta name=\"ui:overlay\" content=\"rgba(0,0,0,0.35) blur\"><meta name=\"ui:click-sound\" content=\"ui.button.click 0.25 1.4\">"
                + "<link rel=\"stylesheet\" href=\"../jh.css\"></head><body><div class=\"panel\">";
    }

    private String top(Player p, String active) {
        JsonObject c = plugin.cache.get(p.getUniqueId());
        StringBuilder s = new StringBuilder("<div class=\"top\"><img class=\"face\" src=\"head:" + p.getName() + "\"><div class=\"who\"><b>" + esc(p.getName()) + "</b>");
        if (c != null) {
            JsonObject r = plugin.rank(c.get("level").getAsInt());
            double hrs = c.get("hours").getAsDouble();
            s.append("<small>Lv.").append(c.get("level").getAsInt()).append(" ").append(esc(r == null ? "" : r.get("name").getAsString()))
                    .append(String.format(" · 累计 %.1f 小时 · 今天 %d 分钟", hrs, c.get("today").getAsInt())).append("</small>");
            if (c.has("next") && !c.get("next").isJsonNull()) {
                JsonObject n = c.getAsJsonObject("next");
                double from = r == null ? 0 : r.get("hours").getAsDouble(), to = n.get("hours").getAsDouble();
                int pct = (int) Math.max(0, Math.min(100, (hrs - from) * 100 / Math.max(0.01, to - from)));
                s.append("<div class=\"bar\"><i style=\"width:").append(pct).append("%\"></i></div>");
            }
        } else s.append("<small>正在和网页同步…</small>");
        s.append("</div><div class=\"coins\">").append(c == null ? "?" : c.get("coins").getAsInt()).append("<small>金币</small></div></div>");
        s.append("<div class=\"nav\">");
        for (String[] t : new String[][]{{"menu", "菜单"}, {"shop-0", "商店"}, {"levels", "等级"}})
            s.append("<a href=\"").append(t[0]).append(".html\" class=\"").append(active.startsWith(t[0].substring(0, 3)) ? "on" : "").append("\">").append(t[1]).append("</a>");
        if (p.hasPermission("jianghu.admin"))
            s.append("<a href=\"admin.html\" class=\"").append(active.startsWith("adm") || active.equals("player") ? "on" : "").append("\">管理</a>");
        s.append("<span class=\"hint\">蹲下关闭 · 滚轮翻动</span></div>");
        String[] t = toast.get(p.getUniqueId());
        if (t != null && Long.parseLong(t[2]) > System.currentTimeMillis())
            s.append("<div class=\"toast ").append(t[1]).append("\">").append(esc(t[0])).append("</div>");
        return s.toString();
    }

    private static final String END = "</div></body></html>";

    private String menu(Player p) {
        JsonObject c = plugin.cache.get(p.getUniqueId());
        StringBuilder s = new StringBuilder(head("菜单")).append(top(p, "menu"));
        long run = c != null && c.has("running") ? c.get("running").getAsLong() : 0;
        s.append("<h3>专注</h3><div class=\"grid\">");
        if (run > System.currentTimeMillis())
            s.append("<div class=\"tile hi\"><b>专注中</b><small>还剩 ").append((run - System.currentTimeMillis() + 59999) / 60000).append(" 分钟</small></div>");
        else s.append(btn("开始专注", "在网页上计时", "web", "hi"));
        s.append(btn("网页登录", "排行、记录", "web", ""));
        int fc = c == null ? 0 : c.get("fly_claim").getAsInt(), fg = c == null ? 0 : c.get("fly_global").getAsInt();
        s.append(fc > 0 ? btn("领地飞行 ×" + fc, "用一张，1 小时", "fly:claim", "") : "<div class=\"tile off\"><b>领地飞行 ×0</b><small>商店可买</small></div>");
        s.append(fg > 0 ? btn("全图飞行 ×" + fg, "用一张，1 小时", "fly:global", "") : "<div class=\"tile off\"><b>全图飞行 ×0</b><small>商店可买</small></div>");
        s.append(p.hasPermission("jianghu.trail.basic") || p.hasPermission("jianghu.trail.advanced") ? btn("粒子尾迹", "开 / 关", "here:jh+trail", "")
                : locked(p, "jianghu.trail.basic", "粒子尾迹", "", ""));
        s.append(locked(p, "jianghu.title", "称号", "显示在名字后", "title"));
        s.append("</div><h3>传送</h3><div class=\"grid\">");
        s.append(btn("回城", "出生点", "cmd:spawn", "")).append(btn("回家", "", "cmd:home", "")).append(btn("设为家", "脚下这里", "here:sethome", ""));
        s.append(locked(p, "essentials.back", "返回", "上一个位置", "cmd:back"));
        s.append("<a class=\"tile\" href=\"tpa.html\"><b>找玩家</b><small>发传送请求</small></a>");
        s.append(btn("接受传送", "", "here:tpaccept", "")).append(btn("拒绝传送", "", "here:tpdeny", ""));
        s.append("</div><h3>工具</h3><div class=\"grid\">");
        s.append(locked(p, "simplebackpack.use", "随身背包", "", "cmd:bp")).append(locked(p, "essentials.workbench", "工作台", "", "cmd:wb"))
                .append(locked(p, "essentials.enderchest", "末影箱", "", "cmd:ec")).append(locked(p, "essentials.anvil", "铁砧", "", "cmd:anvil"))
                .append(locked(p, "essentials.repair", "修理手上", "", "here:repair")).append(locked(p, "essentials.feed", "吃饱", "", "here:feed"))
                .append(locked(p, "essentials.heal", "回血", "", "here:heal")).append(locked(p, "GSit.Sit", "坐下", "", "cmd:sit"))
                .append(locked(p, "GSit.Lay", "躺下", "", "cmd:lay")).append(locked(p, "GSit.Crawl", "爬行", "", "cmd:crawl"));
        s.append("</div>");
        return s.append(END).toString();
    }

    private String shop(Player p, int idx, List<String> cats) {
        JsonObject c = plugin.cache.get(p.getUniqueId());
        int level = c == null ? 0 : c.get("level").getAsInt();
        double d = c == null ? 1 : c.get("discount").getAsDouble();
        StringBuilder s = new StringBuilder(head("商店")).append(top(p, "shop"));
        s.append("<div class=\"cats\">");
        for (int i = 0; i < cats.size(); i++)
            s.append("<a href=\"shop-").append(i).append(".html\" class=\"").append(i == idx ? "on" : "").append("\">").append(esc(cats.get(i))).append("</a>");
        if (c != null)
            s.append("<span class=\"hint\">").append(d < 1 ? "享 " + Math.round(d * 100) / 10.0 + " 折 · " : "").append("今天已下单 ")
                    .append(c.get("orders").getAsInt()).append("/").append(c.get("limit").getAsInt()).append("</span>");
        s.append("</div><div class=\"items\">");
        for (JsonObject it : plugin.itemsOf(cats.get(idx))) {
            int min = it.get("min_level").getAsInt();
            int price = Math.max(1, (int) Math.round(it.get("price").getAsInt() * d));
            String id = it.get("id").getAsString();
            if (id.startsWith("ticket:")) id = id.endsWith("global") ? "phantom_membrane" : "feather";
            boolean lock = level < min;
            s.append("<div class=\"item").append(lock ? " off" : "").append("\">");
            s.append(icons.contains(id) ? "<img src=\"../icons/" + id + ".png\">" : "<span class=\"noimg\"></span>");
            s.append("<div class=\"info\"><b>").append(esc(it.get("name").getAsString())).append("</b><small>×").append(it.get("amount").getAsInt())
                    .append(" · ").append(price).append(" 金币</small></div>");
            if (lock) s.append("<span class=\"lock\">Lv.").append(min).append("</span>");
            else {
                String k = esc(it.get("key").getAsString());
                s.append("<span class=\"buy\" data-event=\"jh\" data-do=\"buy:").append(k).append(":1\">买</span>");
                s.append("<span class=\"buy\" data-event=\"jh\" data-do=\"buy:").append(k).append(":8\">×8</span>");
            }
            s.append("</div>");
        }
        return s.append("</div>").append(END).toString();
    }

    private String levels(Player p) {
        JsonObject c = plugin.cache.get(p.getUniqueId());
        int my = c == null ? 0 : c.get("level").getAsInt();
        StringBuilder s = new StringBuilder(head("等级")).append(top(p, "levels")).append("<div class=\"rows\">");
        for (JsonElement el : plugin.ranks) {
            JsonObject r = el.getAsJsonObject();
            int lv = r.get("level").getAsInt();
            if (lv == 0) continue;
            s.append("<div class=\"row").append(lv <= my ? " done" : "").append(lv == my ? " cur" : "").append("\"><span class=\"lv\">Lv.").append(lv)
                    .append("</span><b>").append(esc(r.get("name").getAsString())).append("</b><span class=\"h\">").append(r.get("hours").getAsInt())
                    .append(" 小时</span><small>").append(esc(r.get("reward").getAsString())).append("</small></div>");
        }
        return s.append("</div>").append(END).toString();
    }

    private String tpa(Player p) {
        StringBuilder s = new StringBuilder(head("找玩家")).append(top(p, "menu")).append("<h3>点一个玩家，对方同意后传送过去</h3><div class=\"grid\">");
        int n = 0;
        for (Player o : Bukkit.getOnlinePlayers()) {
            if (o.equals(p)) continue;
            n++;
            s.append("<div class=\"tile person\" data-event=\"jh\" data-do=\"tpa:").append(o.getName()).append("\"><img src=\"head:").append(o.getName())
                    .append("\"><b>").append(esc(o.getName())).append("</b></div>");
        }
        if (n == 0) s.append("<div class=\"tile off\"><b>没有其他玩家在线</b></div>");
        return s.append("</div>").append(END).toString();
    }

    private String admin(Player p) {
        StringBuilder s = new StringBuilder(head("管理")).append(top(p, "admin")).append("<h3>玩家</h3><div class=\"grid\">");
        for (Player o : Bukkit.getOnlinePlayers()) {
            JsonObject c = plugin.cache.get(o.getUniqueId());
            s.append("<div class=\"tile person\" data-event=\"jh\" data-do=\"pick:").append(o.getName()).append("\"><img src=\"head:").append(o.getName())
                    .append("\"><b>").append(esc(o.getName())).append("</b><small>")
                    .append(c == null ? "" : "Lv." + c.get("level").getAsInt() + " · " + c.get("coins").getAsInt() + " 金币").append("</small></div>");
        }
        s.append(btn("不在线的…", "输入名字", "admdata:", "")).append("</div>");
        s.append("<h3>我自己</h3><div class=\"grid\">");
        s.append(btn("生存", "", "here:gamemode+survival", "")).append(btn("创造", "", "here:gamemode+creative", ""))
                .append(btn("旁观", "", "here:gamemode+spectator", "")).append(btn("飞行开关", "", "here:fly", ""))
                .append(btn("回满血", "", "here:heal", ""));
        s.append("</div><h3>世界</h3><div class=\"grid\">");
        s.append(btn("白天", "", "here:time+set+day", "")).append(btn("夜晚", "", "here:time+set+night", ""))
                .append(btn("晴天", "", "here:weather+clear", "")).append(btn("下雨", "", "here:weather+rain", ""))
                .append(btn("网页管理", "看所有玩家", "web", ""));
        return s.append("</div>").append(END).toString();
    }

    private String player(Player p) {
        String t = adminTarget.get(p.getUniqueId());
        if (t == null) return admin(p);
        JsonObject c = plugin.menuGui.viewOf(t);
        int lv = c == null ? 0 : c.get("level").getAsInt();
        int max = Math.max(0, plugin.ranks.size() - 1);
        StringBuilder s = new StringBuilder(head("管理 " + t)).append(top(p, "player"));
        s.append("<div class=\"target\"><img class=\"face\" src=\"head:").append(t).append("\"><div><b>").append(esc(t)).append("</b><small>");
        if (c != null)
            s.append(String.format("Lv.%d · %.1f 小时 · %d 金币 · 领地券 %d · 全图券 %d", lv, c.get("hours").getAsDouble(), c.get("coins").getAsInt(),
                    c.get("fly_claim").getAsInt(), c.get("fly_global").getAsInt()));
        else s.append("还没有数据，改一次就会显示");
        s.append("</small></div><a href=\"admin.html\" class=\"back\">返回</a></div>");
        String b = "adm:" + t + ":";
        s.append("<h3>等级（降级会收回领地格）</h3><div class=\"grid\">")
                .append(btn("Lv.0", "", b + "level:0:set", "")).append(btn("降 1 级", "", b + "level:" + Math.max(0, lv - 1) + ":set", ""))
                .append(btn("升 1 级", "发奖励", b + "level:" + (lv + 1) + ":set:1", "")).append(btn("升 1 级", "不发奖励", b + "level:" + (lv + 1) + ":set", ""))
                .append(btn("满级", "不发奖励", b + "level:" + max + ":set", "")).append(btn("满级", "发全部奖励", b + "level:" + max + ":set:1", "hi"))
                .append(btn("自定义…", "填任意数", "admdata:" + t, ""));
        s.append("</div><h3>金币</h3><div class=\"grid\">")
                .append(btn("+100", "", b + "coins:100:add", "")).append(btn("+1000", "", b + "coins:1000:add", ""))
                .append(btn("+10000", "", b + "coins:10000:add", "")).append(btn("−1000", "", b + "coins:-1000:add", ""))
                .append(btn("清零", "", b + "coins:0:set", ""));
        s.append("</div><h3>飞行券</h3><div class=\"grid\">")
                .append(btn("领地 +1", "", b + "fly_claim:1:add", "")).append(btn("领地 +3", "", b + "fly_claim:3:add", "")).append(btn("领地清零", "", b + "fly_claim:0:set", ""))
                .append(btn("全图 +1", "", b + "fly_global:1:add", "")).append(btn("全图 +3", "", b + "fly_global:3:add", "")).append(btn("全图清零", "", b + "fly_global:0:set", ""));
        boolean arm = ("reset:" + t).equals(armed.get(p.getUniqueId()));
        s.append("</div><h3>其他</h3><div class=\"grid\">")
                .append(btn("传送过去", "", "cmd:tp+" + t, "")).append(btn("拉过来", "", "here:tp+" + t + "+" + p.getName(), ""))
                .append(btn("看背包", "", "cmd:invsee+" + t, "")).append(btn("看末影箱", "", "cmd:enderchest+" + t, ""))
                .append(btn("清今日下单", "", b + "orders:0:set", "")).append(btn(arm ? "确认重置" : "重置", arm ? "再点一次" : "全部清零", b + "reset:0:set", "danger"));
        return s.append("</div>").append(END).toString();
    }

    /** 生成这个玩家的所有页面；内容没变就不写（不然会一直刷新） */
    private void writeAll(Player p, boolean force) {
        if (plugin.shop.isEmpty()) plugin.loadConfig();
        List<String> cats = new ArrayList<>(plugin.categories());
        Map<String, String> pages = new LinkedHashMap<>();
        pages.put("menu", menu(p));
        for (int i = 0; i < cats.size(); i++) pages.put("shop-" + i, shop(p, i, cats));
        pages.put("levels", levels(p));
        pages.put("tpa", tpa(p));
        if (p.hasPermission("jianghu.admin")) {
            pages.put("admin", admin(p));
            pages.put("player", player(p));
        }
        String sum = String.valueOf(pages.hashCode());
        if (!force && sum.equals(rendered.get(p.getUniqueId()))) return;
        rendered.put(p.getUniqueId(), sum);
        Path d = root.resolve(dir(p));
        {
            try {
                Files.createDirectories(d);
                for (var e : pages.entrySet()) {
                    Path f = d.resolve(e.getKey() + ".html");
                    byte[] b = e.getValue().getBytes(StandardCharsets.UTF_8);
                    if (Files.exists(f) && Arrays.equals(Files.readAllBytes(f), b)) continue;
                    Path tmp = d.resolve(e.getKey() + ".tmp");
                    Files.write(tmp, b);
                    Files.move(tmp, f, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
                }
            } catch (Exception e) {
                plugin.getLogger().warning("写界面页面失败：" + e);
            }
        }
    }
}
