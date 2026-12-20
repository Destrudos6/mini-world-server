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
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * 用 MCGUI 插件画的界面（像网页一样，鼠标点）。
 * 每个玩家一套页面文件：plugins/MCGUI/pages/jh/u-<UUID 前 8 位>/*.html，数据变了就重写文件，MCGUI 一秒内刷新。
 * 没装 MCGUI、或者玩家没接受资源包时，退回箱子界面。
 */
final class WebGui implements Listener {
    private final JiangHu plugin;
    private final Path root;
    private final Method open, close, page, hasPack;
    private final Object engine;
    /** 已经写到磁盘的页面内容（按玩家）；内容没变就不重写、也不读旧文件 */
    private final Map<UUID, Map<String, String>> written = new ConcurrentHashMap<>();
    /** 数据变化时玩家不在开着界面，下一次打开再整体重写 */
    private final Set<UUID> dirty = ConcurrentHashMap.newKeySet();
    private final Map<UUID, String[]> toast = new ConcurrentHashMap<>();
    private record Armed(String act, long at) {}
    private static final long ARM_TTL_MS = 10_000; // 二次确认 10 秒内有效，避免点过一次后过很久误触生效
    private final Map<UUID, Armed> armed = new ConcurrentHashMap<>();
    private final Map<UUID, String> adminTarget = new ConcurrentHashMap<>();
    private final Set<String> icons = ConcurrentHashMap.newKeySet();
    private ExecutorService iconPool;
    private final HttpClient http = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(5)).build();
    private String onlineSig = "";
    private long lastFullRefresh;
    // 商店筛选：排序 0 默认 / 1 价格从低到高 / 2 价格从高到低；只看买得起
    private final Map<UUID, Integer> shopSort = new ConcurrentHashMap<>();
    private final Set<UUID> shopAfford = ConcurrentHashMap.newKeySet();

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
        iconPool = Executors.newFixedThreadPool(6, r -> {
            Thread t = new Thread(r, "JiangHu-Icons");
            t.setDaemon(true);
            return t;
        });
        Bukkit.getScheduler().runTaskTimerAsynchronously(plugin, this::fetchIcons, 60L, 20L * 300);
        Bukkit.getScheduler().runTaskTimer(plugin, this::restoreFlight, 20L, 2L);
    }

    private static void deleteTree(Path p) {
        try (var s = Files.walk(p)) {
            s.sorted(Comparator.reverseOrder()).forEach(f -> f.toFile().delete());
        } catch (Exception ignored) {
        }
    }

    /** 商品图标从网页拿（网页从 GitHub 图标分支转发）；相同 id 只拉一次，6 个线程并行，不阻塞别的玩家开界面 */
    private void fetchIcons() {
        if (iconPool == null) return;
        Set<String> todo = new LinkedHashSet<>();
        for (JsonElement el : plugin.shop) {
            String id = el.getAsJsonObject().get("id").getAsString();
            if (id.startsWith("ticket:")) id = id.endsWith("global") ? "phantom_membrane" : "feather";
            if (!icons.contains(id)) todo.add(id);
        }
        for (String id : todo) iconPool.submit(() -> fetchIcon(id));
    }

    private void fetchIcon(String id) {
        if (icons.contains(id)) return;
        try {
            HttpResponse<byte[]> r = http.send(HttpRequest.newBuilder(URI.create(plugin.api.base() + "/icons/" + id + ".png"))
                    .timeout(Duration.ofSeconds(8)).header("user-agent", "JiangHu-Bridge/1.0").build(), HttpResponse.BodyHandlers.ofByteArray());
            if (r.statusCode() == 200 && r.body().length > 100) {
                Path dir = root.resolve("icons");
                Path tmp = dir.resolve(id + ".tmp");
                Files.write(tmp, r.body());
                Files.move(tmp, dir.resolve(id + ".png"), StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
                icons.add(id);
            }
        } catch (Exception ignored) {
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

    // ---------- MCGUI 打开界面时把人切成冒险模式，关界面时切回「打开前的模式」 ----------
    // 所以：① 界面开着时改游戏模式，一关界面就被改回去（管理页「创造」按钮失效的原因）；
    //       ② 切模式会顺带关掉飞行，开过菜单的人飞行没了。
    // 对策：改自己模式/飞行/隐身的按钮先关界面再执行；打开界面前记下飞行状态，关掉后补回来。
    private final Map<UUID, long[]> flyKeep = new ConcurrentHashMap<>(); // {记下的时间, 是否正在飞}

    private void rememberFlight(Player p) {
        if (isOpen(p) || flyKeep.containsKey(p.getUniqueId())) return;
        org.bukkit.GameMode m = p.getGameMode();
        if (p.getAllowFlight() && (m == org.bukkit.GameMode.SURVIVAL || m == org.bukkit.GameMode.ADVENTURE))
            flyKeep.put(p.getUniqueId(), new long[]{System.currentTimeMillis(), p.isFlying() ? 1 : 0});
    }

    /** 关管理模式时：不要再把管理期间的飞行补回来 */
    void forgetFlight(Player p) {
        flyKeep.remove(p.getUniqueId());
    }

    private void restoreFlight() {
        long now = System.currentTimeMillis();
        for (var it = flyKeep.entrySet().iterator(); it.hasNext(); ) {
            var e = it.next();
            Player p = Bukkit.getPlayer(e.getKey());
            if (p == null) { it.remove(); continue; }
            if (now - e.getValue()[0] < 1000 || isOpen(p)) continue;
            it.remove();
            org.bukkit.GameMode m = p.getGameMode();
            if (!p.getAllowFlight() && (m == org.bukkit.GameMode.SURVIVAL || m == org.bukkit.GameMode.ADVENTURE)) {
                p.setAllowFlight(true); // 飞行券到期、出了领地等情况，飞行守卫会再按规则收回
                if (e.getValue()[1] == 1) p.setFlying(true);
            }
        }
    }

    /** 改的是自己的游戏模式、飞行、隐身：界面开着执行会被 MCGUI 关界面时改回去，要先关界面 */
    static boolean selfState(Player p, String cmd) {
        String[] a = cmd.trim().split("\\s+");
        String l = a[0].toLowerCase(Locale.ROOT);
        if (l.contains(":")) l = l.substring(l.indexOf(':') + 1);
        int targetAt;
        switch (l) {
            case "gamemode", "egamemode", "gm", "egm" -> targetAt = 2;
            case "gmc", "egmc", "gms", "egms", "gma", "egma", "gmsp", "egmsp", "gmt", "egmt", "creative", "survival", "adventure", "spectator",
                 "fly", "efly", "vanish", "evanish", "v", "ev" -> targetAt = 1;
            default -> { return false; }
        }
        return a.length <= targetAt || a[targetAt].equalsIgnoreCase(p.getName()) || a[targetAt].equalsIgnoreCase("on") || a[targetAt].equalsIgnoreCase("off");
    }

    /** 打开某一页；返回 false 表示用不了（调用方改用箱子界面） */
    boolean open(Player p, String name) {
        if (!usable(p)) return false;
        UUID id = p.getUniqueId();
        if (name.equals("spirit") && plugin.spirits != null) plugin.spirits.maybeStarter(p);
        Map<String, String> pages = written.get(id);
        // 第一次打开、离线期间数据变过、或者刚开管理模式（管理页还没生成）：整套页面写一遍；
        // 否则只重画要打开的那一页，别的页面靠同步和链接导航继续用磁盘上的版本
        boolean needAll = dirty.remove(id) || pages == null || (AdminMode.active(p) && !pages.containsKey("admin"));
        if (needAll) writeAll(p);
        else writePage(p, name);
        Bukkit.getScheduler().runTaskLater(plugin, () -> {
            try {
                rememberFlight(p);
                open.invoke(null, p, "jh/" + dir(p) + "/" + name);
            } catch (Exception e) {
                plugin.getLogger().warning("打开界面失败：" + e.getCause());
                plugin.menuGui.open(p);
            }
        }, 1L);
        return true;
    }

    /** 当前正开着哪一页（页面名）；没开或认不出来返回 null */
    private String currentPage(Player p) {
        try {
            Object s = page.invoke(null, p);
            if (s == null) return null;
            String x = s.toString();
            if (!x.startsWith("jh/")) return null;
            int slash = x.lastIndexOf('/');
            String name = slash >= 0 ? x.substring(slash + 1) : x;
            if (name.endsWith(".html")) name = name.substring(0, name.length() - 5);
            if (name.startsWith("levels-")) {
                try {
                    Integer.parseInt(name.substring(7));
                    return name;
                } catch (NumberFormatException e) {
                    return null;
                }
            }
            for (String ok : PAGE_NAMES) if (ok.equals(name)) return name;
        } catch (Exception ignored) {
        }
        return null;
    }

    /** 只重画当前这一页（toast、选数量、翻页这种小变化不用把整套页面都生成一遍） */
    private void refreshCurrent(Player p) {
        String name = currentPage(p);
        if (name != null) writePage(p, name);
    }

    /** 同步后：数据有变化就重写页面；没变化时每 5 秒只刷新当前页，每 15 秒兜底全量刷新一次 */
    void onSync(boolean dataChanged) {
        long now = System.currentTimeMillis();
        String sig = onlineSignature();
        boolean onlineChanged = !sig.equals(onlineSig);
        onlineSig = sig;
        boolean full = dataChanged || onlineChanged || now - lastFullRefresh >= 15_000;
        if (full) lastFullRefresh = now;
        for (Player p : Bukkit.getOnlinePlayers()) {
            if (isOpen(p)) {
                if (full) writeAll(p);
                else refreshCurrent(p);
            } else if (full) {
                dirty.add(p.getUniqueId());
            }
        }
    }

    private String onlineSignature() {
        List<String> parts = new ArrayList<>();
        for (Player o : Bukkit.getOnlinePlayers())
            parts.add(o.getUniqueId() + ":" + o.getName() + ":" + AdminMode.active(o));
        Collections.sort(parts);
        return String.join("|", parts);
    }

    void quit(Player p) {
        UUID id = p.getUniqueId();
        written.remove(id);
        dirty.remove(id);
        armed.remove(id);
        toast.remove(id);
        shopPick.remove(id);
        shopPos.remove(id);
        shopQuery.remove(id);
        shopSort.remove(id);
        shopAfford.remove(id);
        adminTarget.remove(id);
        Path d = root.resolve(dir(p));
        Bukkit.getScheduler().runTaskAsynchronously(plugin, () -> deleteTree(d));
    }

    /** 有人发来传送请求：对方开着菜单时在菜单里也弹一下 */
    void tpaIncoming(Player to, String from, boolean here) {
        if (isOpen(to)) say(to, (here ? from + " 想把你传送过去" : from + " 想传送到你这里") + "，点「接受传送」同意", true);
    }

    private void say(Player p, String text, boolean ok) {
        toast.put(p.getUniqueId(), new String[]{text, ok ? "ok" : "bad", String.valueOf(System.currentTimeMillis() + 4000)});
        p.playSound(p.getLocation(), ok ? Sound.ENTITY_EXPERIENCE_ORB_PICKUP : Sound.ENTITY_VILLAGER_NO, 0.6f, 1.2f);
        if (isOpen(p)) {
            refreshCurrent(p);
            Bukkit.getScheduler().runTaskLater(plugin, () -> { if (p.isOnline() && isOpen(p)) refreshCurrent(p); }, 90L);
        }
    }

    // ---------- 点击 ----------
    private void handle(Player p, String act) {
        if (!act.startsWith("confirm|")) { // 可能敏感的操作一律点两次
            String why = sensitive(p, act);
            if (why != null) {
                if (!isArmed(p, act)) {
                    arm(p, act);
                    say(p, "再点一次确认：" + why + "（10 秒内有效）", false);
                    return;
                }
                armed.remove(p.getUniqueId());
            }
        }
        if (act.startsWith("confirm|")) { // 危险操作要点两次
            String[] c = act.split("\\|", 3);
            if (!isArmed(p, c[1])) {
                arm(p, c[1]);
                say(p, "再点一次确认（10 秒内有效）", false);
                return;
            }
            armed.remove(p.getUniqueId());
            act = c[2];
        }
        String[] a = act.split(":");
        switch (a[0]) {
            case "cmd" -> { // 先关界面再执行（回城、打开背包、改自己的模式等）
                close(p);
                String cmd = act.substring(4).replace('+', ' ');
                Bukkit.getScheduler().runTaskLater(plugin, () -> plugin.run(p, cmd), 3L);
            }
            case "here" -> { // 不关界面执行，结果看聊天栏
                String cmd = act.substring(5).replace('+', ' ');
                if (selfState(p, cmd)) { // 改自己模式/飞行/隐身：先关界面，不然关界面时会被改回去
                    close(p);
                    Bukkit.getScheduler().runTaskLater(plugin, () -> plugin.run(p, cmd), 3L);
                    return;
                }
                plugin.run(p, cmd);
                say(p, "已执行，结果看聊天栏", true);
            }
            case "buy" -> buy(p, act.substring(4, act.lastIndexOf(':')), Integer.parseInt(act.substring(act.lastIndexOf(':') + 1)));
            case "sel" -> { // 点商品：选中它，数量回到 1
                String k = act.substring(4);
                String[] old = shopPick.get(p.getUniqueId());
                if (old != null && old[0].equals(k)) shopPick.remove(p.getUniqueId());
                else shopPick.put(p.getUniqueId(), new String[]{k, "1"});
                refreshCurrent(p);
            }
            case "qty" -> { // 调数量：qty:+1 / qty:-1 / qty:=8
                String[] cur = shopPick.get(p.getUniqueId());
                if (cur == null) return;
                int n = Integer.parseInt(cur[1]);
                String v = a[1];
                n = v.startsWith("=") ? Integer.parseInt(v.substring(1)) : n + Integer.parseInt(v);
                cur[1] = String.valueOf(Math.max(1, Math.min(64, n)));
                refreshCurrent(p);
            }
            case "sort" -> { // 商店排序：默认 / 价格升序 / 价格降序
                int v = a.length > 1 ? Integer.parseInt(a[1]) : 0;
                if (v == 0) shopSort.remove(p.getUniqueId());
                else shopSort.put(p.getUniqueId(), v);
                shopPos.put(p.getUniqueId(), new int[]{shopPos.getOrDefault(p.getUniqueId(), new int[]{0, 0})[0], 0});
                refreshCurrent(p);
            }
            case "afford" -> { // 只看买得起
                if (!shopAfford.remove(p.getUniqueId())) shopAfford.add(p.getUniqueId());
                shopPos.put(p.getUniqueId(), new int[]{shopPos.getOrDefault(p.getUniqueId(), new int[]{0, 0})[0], 0});
                refreshCurrent(p);
            }
            case "shopcat" -> {
                shopQuery.remove(p.getUniqueId());
                shopPos.put(p.getUniqueId(), new int[]{Integer.parseInt(a[1]), 0});
                open(p, "shop");
            }
            case "shoppg" -> {
                int[] pos = shopPos.getOrDefault(p.getUniqueId(), new int[]{0, 0});
                shopPos.put(p.getUniqueId(), new int[]{pos[0], Integer.parseInt(a[1])});
                open(p, "shop");
            }
            case "mail" -> {
                close(p);
                Bukkit.getScheduler().runTaskLater(plugin, () -> plugin.dialogs().openMail(p), 2L);
            }
            case "search" -> {
                close(p);
                Bukkit.getScheduler().runTaskLater(plugin, () -> plugin.dialogs().openSearch(p, shopQuery.getOrDefault(p.getUniqueId(), "")), 2L);
            }
            case "fly" -> {
                close(p);
                Bukkit.getScheduler().runTaskLater(plugin, () -> p.performCommand("jh fly " + (a[1].equals("global") ? "全图" : "领地")), 2L);
            }
            case "title" -> {
                close(p);
                Bukkit.getScheduler().runTaskLater(plugin, () -> plugin.dialogs().openTitle(p), 2L);
            }
            case "spirit" -> {
                if (plugin.spirits == null || a.length < 2) return;
                SpiritManager.Result r = null;
                switch (a[1]) {
                    case "bind" -> r = plugin.spirits.bindFromHand(p);
                    case "summon" -> r = a.length > 2 ? plugin.spirits.summon(p, a[2]) : new SpiritManager.Result("没有指定精灵", false);
                    case "recall" -> r = plugin.spirits.recall(p);
                    case "skill" -> r = plugin.spirits.useSkill(p);
                }
                if (r != null) say(p, r.text(), r.ok());
                refreshCurrent(p);
            }
            case "adminmode" -> { // 管理员自己开/关管理模式（开启前已经点过两次确认）
                if (!AdminMode.listed(p.getName())) return;
                close(p);
                boolean wasOn = plugin.adminMode.isOn(p);
                Bukkit.getScheduler().runTaskLater(plugin, () -> {
                    if (wasOn) plugin.adminMode.disable(p);
                    else plugin.adminMode.enable(p);
                }, 3L);
            }
            case "web" -> {
                close(p);
                Bukkit.getScheduler().runTaskLater(plugin, () -> p.performCommand("web"), 2L);
            }
            case "pick" -> { // 管理员选玩家
                if (!AdminMode.active(p)) return;
                adminTarget.put(p.getUniqueId(), a[1]);
                armed.remove(p.getUniqueId());
                open(p, "player");
            }
            case "adm" -> admin(p, a);
            case "moongive" -> { // 管理员：月相道具给自己
                if (!AdminMode.active(p) || a.length < 2 || !MoonItems.DEFS.containsKey(a[1])) return;
                MoonItems.Def d = MoonItems.DEFS.get(a[1]);
                plugin.moonItems.give(p, a[1], d.amount());
                say(p, "已给你 " + d.name() + " ×" + d.amount(), true);
            }
            case "twboss" -> {
                if (!AdminMode.active(p) || a.length < 2) return;
                close(p);
                Bukkit.getScheduler().runTaskLater(plugin, () -> plugin.twilightBoss.adminSummon(p, a[1]), 2L);
            }
            case "moonwither" -> {
                if (!AdminMode.active(p) || a.length < 2) return;
                close(p);
                int kind = Integer.parseInt(a[1]);
                Bukkit.getScheduler().runTaskLater(plugin, () -> plugin.moonWither.adminSummon(p, kind), 2L);
            }
            case "admdata" -> {
                if (!AdminMode.active(p)) return;
                close(p);
                String t = adminTarget.getOrDefault(p.getUniqueId(), "");
                Bukkit.getScheduler().runTaskLater(plugin, () -> plugin.dialogs().openAdminData(p, a.length > 1 ? a[1] : t), 2L);
            }
            case "tpa", "tpahere" -> {
                Long before = plugin.tpaSent.get(p.getUniqueId());
                plugin.run(p, a[0] + " " + a[1]);
                Long after = plugin.tpaSent.get(p.getUniqueId());
                if (after != null && !after.equals(before)) {
                    say(p, a[0].equals("tpa") ? "已请求传送到 " + a[1] + "，等对方同意" : "已请 " + a[1] + " 传送过来，等对方同意", true);
                } else { // 没发出去（冷却、对方拒收、已经发过等）：关掉界面让玩家看到聊天栏里的原因
                    close(p);
                    p.sendActionBar(net.kyori.adventure.text.Component.text("传送请求没发出去，原因见聊天栏", net.kyori.adventure.text.format.NamedTextColor.RED));
                }
            }
            case "abandon" -> abandon(p, a[1].equals("all"));
            case "msg" -> {
                close(p);
                Bukkit.getScheduler().runTaskLater(plugin, () -> plugin.dialogs().openMsg(p, a[1]), 2L);
            }
            default -> {
            }
        }
    }

    private boolean isArmed(Player p, String key) {
        Armed a = armed.get(p.getUniqueId());
        if (a == null) return false;
        if (System.currentTimeMillis() - a.at > ARM_TTL_MS) {
            armed.remove(p.getUniqueId(), a);
            return false;
        }
        return key.equals(a.act);
    }

    private void arm(Player p, String key) {
        armed.put(p.getUniqueId(), new Armed(key, System.currentTimeMillis()));
    }

    /** 需要二次确认的操作，返回提示文字；不需要返回 null */
    private String sensitive(Player p, String act) {
        // buy:<物品>:<份数> 不在这里：商店里先选中、再选份数、再点购买，本身就是确认
        if (act.startsWith("adm:")) return "修改玩家数据";
        if (act.equals("adminmode") && !plugin.adminMode.isOn(p)) return "开启管理模式（成为 OP，全服会看到提示）";
        if (act.startsWith("here:trust+")) return "让 " + act.substring(11) + " 能在你的领地里建造";
        if (act.startsWith("here:untrust+")) return "取消 " + act.substring(13) + " 的领地权限";
        if (act.equals("here:claimexplosions")) return "切换领地爆炸";
        if (act.startsWith("here:remove+")) return "清掉附近掉落物";
        if (act.matches("(here|cmd):gamemode\\+(creative|spectator).*")) return "切换游戏模式";
        if (act.startsWith("here:time+") || act.startsWith("here:weather+")) return "改全服时间/天气";
        if (act.equals("here:jh+bloodmoon")) return "开启或结束血月（全服）";
        if (act.equals("here:jh+blackmoon")) return "开启或结束黑月（全服）";
        if (act.equals("here:jh+deathmoon")) return "开启或结束死月（全服，怪会拆墙）";
        if (act.equals("here:jh+twilight+toggle")) return plugin.twilight != null && plugin.twilight.enabled() ? "关闭暮色世界（玩家进不去，管理员照常）" : "开放暮色世界";
        if (act.startsWith("twboss:")) return "在前方召唤首领";
        if (act.startsWith("moonwither:")) return "在前方 15 格召唤" + MoonWither.name(act.endsWith("3") ? 3 : act.endsWith("2") ? 2 : 1);
        if (act.startsWith("here:repair") || act.startsWith("here:feed") || act.startsWith("here:heal")) {
            String kind = act.startsWith("here:repair") ? "repair" : act.startsWith("here:feed") ? "feed" : "heal";
            int price = plugin.utilityPrice(p, kind);
            return price > 0 ? "花 " + price + " 金币" : null;
        }
        if (act.startsWith("cmd:sethome") || act.startsWith("here:sethome")) {
            String n = act.contains("+") ? act.substring(act.indexOf('+') + 1).toLowerCase(java.util.Locale.ROOT) : "home";
            return plugin.homeNames(p).contains(n) ? "把家「" + n + "」改到脚下，原位置会被覆盖" : "把脚下设成新家「" + n + "」";
        }
        return null;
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
        if (!AdminMode.active(p) || a.length < 5) return;
        String target = a[1], action = a[2], mode = a[4];
        int amount = Integer.parseInt(a[3]);
        boolean rw = a.length > 5 && a[5].equals("1");
        // 重置走 confirm|reset-<玩家>|... 这一层确认（和回滚、踢出、封禁一样），这里直接执行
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
        // 不用 blur：整屏模糊是 MCGUI 渲染最贵的效果，面板本身几乎不透明，去掉后看不出区别
        return "<!doctype html><html><head><meta charset=\"utf-8\"><title>" + esc(title) + "</title>"
                + "<meta name=\"ui:overlay\" content=\"rgba(0,0,0,0.45)\"><meta name=\"ui:click-sound\" content=\"ui.button.click 0.25 1.4\">"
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
        List<String[]> tabs = new ArrayList<>(List.of(new String[]{"menu", "菜单"}, new String[]{"shop", "商店"}, new String[]{"levels-" + levelPage(p), "等级"},
                new String[]{"claims", "领地"}, new String[]{"homes", "家"}, new String[]{"spirit", "精灵"}, new String[]{"players", "玩家"}));
        if (AdminMode.active(p)) tabs.add(new String[]{"admin", "管理"});
        for (int i = 0; i < tabs.size(); i++) {
            String[] t = tabs.get(i);
            String k = t[0].split("-")[0];
            boolean on = active.equals(k) || (k.equals("admin") && active.equals("player"));
            // 数字键 1–7 可以直接切顶部标签
            s.append("<a href=\"").append(t[0]).append(".html\" data-key=\"").append(i + 1).append("\" class=\"").append(on ? "on" : "").append("\">").append(t[1]).append("</a>");
        }
        s.append("<span class=\"hint\">滚轮滚动 · 蹲下关闭</span></div>");
        String[] t = toast.get(p.getUniqueId());
        if (t != null && Long.parseLong(t[2]) > System.currentTimeMillis())
            s.append("<div class=\"toast ").append(t[1]).append("\">").append(esc(t[0])).append("</div>");
        return s.toString();
    }

    private static final String END = "</div></body></html>";

    private String menu(Player p) {
        JsonObject c = plugin.cache.get(p.getUniqueId());
        StringBuilder s = new StringBuilder(head("菜单")).append(top(p, "menu")).append("<div class=\"body\">");
        long run = c != null && c.has("running") ? c.get("running").getAsLong() : 0;
        s.append("<h3>专注</h3><div class=\"grid\">");
        if (run > System.currentTimeMillis())
            s.append("<div class=\"tile hi\"><b>专注中</b><small>还剩 ").append((run - System.currentTimeMillis() + 59999) / 60000).append(" 分钟</small></div>");
        else s.append(btn("开始专注", "在网页上计时", "web", "hi"));
        s.append(btn("飞行速度 " + Gameplay.fmt(plugin.gameplay.chosenFly(p)) + "/" + Gameplay.fmt(plugin.gameplay.maxFlyMultiplier(p)) + "×", "点击切换", "here:jh+speed", ""));
        int fc = c == null ? 0 : c.get("fly_claim").getAsInt(), fg = c == null ? 0 : c.get("fly_global").getAsInt();
        s.append(fc > 0 ? btn("领地飞行 ×" + fc, "用一张，1 小时", "fly:claim", "") : "<div class=\"tile off\"><b>领地飞行 ×0</b><small>商店可买</small></div>");
        s.append(fg > 0 ? btn("全图飞行 ×" + fg, "用一张，1 小时", "fly:global", "") : "<div class=\"tile off\"><b>全图飞行 ×0</b><small>商店可买</small></div>");
        s.append(p.hasPermission("jianghu.trail.basic") || p.hasPermission("jianghu.trail.advanced") ? btn("粒子尾迹", "开 / 关", "here:jh+trail", "")
                : locked(p, "jianghu.trail.basic", "粒子尾迹", "", ""));
        s.append(locked(p, "jianghu.title", "称号", "显示在名字后", "title"));
        if (AdminMode.listed(p.getName())) // 只有 admins.txt 里的人看得到（这一排正好第 7 格，不会挤出界面）
            s.append(plugin.adminMode.isOn(p) ? btn("管理模式：开", "点一下关闭", "adminmode", "hi") : btn("管理模式：关", "开启后成为 OP", "adminmode", ""));
        s.append("</div><h3>常用</h3><div class=\"grid\">");
        s.append(btn("回城", "出生点", "cmd:spawn", "")).append(locked(p, "essentials.back", "返回", "上一个位置", "cmd:back"))
                .append(btn("接受传送", "", "here:tpaccept", "")).append(btn("拒绝传送", "", "here:tpdeny", ""))
                .append(btn("附近的人", "", "cmd:near", "")).append(btn("网页密码", "设置 / 修改", "cmd:jh+password", ""))
                .append("<a class=\"tile\" href=\"twilight.html\"><b>暮色世界</b><small>Lv.").append(plugin.twilight == null ? 20 : plugin.twilight.minLevel()).append(" 可进</small></a>");
        s.append("</div><h3>工具</h3><div class=\"grid\">");
        s.append(locked(p, "simplebackpack.use", "随身背包", "", "cmd:bp")).append(locked(p, "essentials.workbench", "工作台", "", "cmd:wb"))
                .append(locked(p, "essentials.enderchest", "末影箱", "", "cmd:ec")).append(locked(p, "essentials.anvil", "铁砧", "", "cmd:anvil"))
                .append(locked(p, "essentials.repair", "修理手上", plugin.utilityHint(p, "repair"), "here:repair"))
                .append(locked(p, "essentials.feed", "吃饱", plugin.utilityHint(p, "feed"), "here:feed"))
                .append(locked(p, "essentials.heal", "回血", plugin.utilityHint(p, "heal"), "here:heal")).append(locked(p, "GSit.Sit", "坐下", "", "cmd:sit"))
                .append(locked(p, "GSit.Lay", "躺下", "", "cmd:lay")).append(locked(p, "GSit.Crawl", "爬行", "", "cmd:crawl"))
                .append(btn("技能", "挖矿种田战斗", "cmd:skills", "")).append(btn("看信", "别人给你的留言", "cmd:mail+read", "")).append(btn("写信", "离线也能收", "mail", ""));
        s.append("</div></div>");
        return s.append(END).toString();
    }

    private static final int SHOP_PER = 40;

    /** 每个玩家当前看的商店分类 / 页码 / 搜索词（只写当前这一页，商品多了也不卡） */
    private final Map<UUID, int[]> shopPos = new HashMap<>();
    private final Map<UUID, String> shopQuery = new HashMap<>();
    /** 选中的商品 key 和份数 */
    private final Map<UUID, String[]> shopPick = new HashMap<>();

    void shopSearch(Player p, String q) {
        q = q == null ? "" : q.trim();
        if (q.isEmpty()) shopQuery.remove(p.getUniqueId());
        else shopQuery.put(p.getUniqueId(), q);
        shopPos.put(p.getUniqueId(), new int[]{shopPos.getOrDefault(p.getUniqueId(), new int[]{0, 0})[0], 0});
        open(p, "shop");
    }

    private List<JsonObject> searchItems(String q) {
        String k = q.toLowerCase(java.util.Locale.ROOT);
        List<JsonObject> out = new ArrayList<>();
        for (JsonElement e : plugin.shop) {
            JsonObject it = e.getAsJsonObject();
            if (it.get("name").getAsString().toLowerCase(java.util.Locale.ROOT).contains(k) || it.get("key").getAsString().contains(k.replace(' ', '_')))
                out.add(it);
        }
        return out;
    }

    private static String iconId(JsonObject it) {
        String id = it.get("id").getAsString();
        if (id.startsWith("ticket:")) id = id.endsWith("global") ? "phantom_membrane" : "feather";
        return id;
    }

    private static int priceOf(JsonObject it, double discount) {
        return Math.max(1, (int) Math.round(it.get("price").getAsInt() * discount));
    }

    private static String initial(String name) {
        if (name == null || name.isEmpty()) return "?";
        return new String(Character.toChars(name.codePointAt(0)));
    }

    /** 有图标用图标，没下载到/不存在就显示名字第一个字，不再是灰方块 */
    private String iconImg(String iconId, String name) {
        return icons.contains(iconId) ? "<img src=\"../icons/" + iconId + ".png\">"
                : "<span class=\"noimg\">" + esc(initial(name)) + "</span>";
    }

    private String shop(Player p, List<String> cats) {
        UUID uid = p.getUniqueId();
        int[] pos = shopPos.getOrDefault(uid, new int[]{0, 0});
        int idx = Math.max(0, Math.min(cats.size() - 1, pos[0]));
        String q = shopQuery.get(uid);
        JsonObject c = plugin.cache.get(uid);
        int level = c == null ? 0 : c.get("level").getAsInt();
        double d = c == null ? 1 : c.get("discount").getAsDouble();
        int coins = c == null ? 0 : c.get("coins").getAsInt();
        boolean afford = shopAfford.contains(uid);
        int sort = shopSort.getOrDefault(uid, 0);
        List<JsonObject> all = new ArrayList<>(q != null ? searchItems(q) : cats.isEmpty() ? List.<JsonObject>of() : plugin.itemsOf(cats.get(idx)));
        if (afford) all.removeIf(it -> priceOf(it, d) > coins);
        if (sort == 1) all.sort(Comparator.comparingInt(it -> priceOf(it, d)));
        else if (sort == 2) all.sort(Comparator.comparingInt((JsonObject it) -> priceOf(it, d)).reversed());
        int pages = Math.max(1, (all.size() + SHOP_PER - 1) / SHOP_PER);
        int pg = Math.max(0, Math.min(pages - 1, pos[1]));
        StringBuilder s = new StringBuilder(head("商店")).append(top(p, "shop")).append("<div class=\"body shop\">");
        s.append("<div class=\"cats\">");
        s.append("<a class=\"").append(q != null ? "on" : "").append("\" data-event=\"jh\" data-do=\"search\">搜索</a>");
        if (q != null) s.append("<a data-event=\"jh\" data-do=\"shopcat:").append(idx).append("\">「").append(esc(q)).append("」✕</a>");
        else for (int i = 0; i < cats.size(); i++)
            s.append("<a data-event=\"jh\" data-do=\"shopcat:").append(i).append("\" class=\"").append(i == idx ? "on" : "").append("\">").append(esc(cats.get(i))).append("</a>");
        s.append("</div><div class=\"shopmeta\">");
        if (pages > 1) {
            s.append(pg > 0 ? "<a class=\"pg\" data-key=\"a\" data-event=\"jh\" data-do=\"shoppg:" + (pg - 1) + "\">‹</a>" : "<span class=\"pg off\">‹</span>");
            s.append("<span class=\"pgn\">").append(pg + 1).append("/").append(pages).append("</span>");
            s.append(pg < pages - 1 ? "<a class=\"pg\" data-key=\"d\" data-event=\"jh\" data-do=\"shoppg:" + (pg + 1) + "\">›</a>" : "<span class=\"pg off\">›</span>");
        }
        s.append("<span class=\"hint\">");
        if (q != null) s.append("找到 ").append(all.size()).append(" 件");
        else if (c != null)
            s.append(d < 1 ? "享 " + Math.round(d * 100) / 10.0 + " 折 · " : "").append("今天下单 ").append(c.get("orders").getAsInt()).append("/").append(c.get("limit").getAsInt());
        if (all.size() > 20) s.append(" · 滚轮往下看");
        s.append("</span><span class=\"spacer\"></span>");
        s.append("<span class=\"buy").append(sort == 0 ? " on" : "").append("\" data-event=\"jh\" data-do=\"sort:0\">默认</span>")
                .append("<span class=\"buy").append(sort == 1 ? " on" : "").append("\" data-event=\"jh\" data-do=\"sort:1\">价格↑</span>")
                .append("<span class=\"buy").append(sort == 2 ? " on" : "").append("\" data-event=\"jh\" data-do=\"sort:2\">价格↓</span>")
                .append("<span class=\"buy").append(afford ? " on" : "").append("\" data-event=\"jh\" data-do=\"afford\">只看买得起</span>");
        s.append("</div>");
        // 购买栏：点商品选中后在这里选份数再买
        String[] pick = shopPick.get(uid);
        JsonObject sel = null;
        if (pick != null) for (JsonElement el : plugin.shop) if (el.getAsJsonObject().get("key").getAsString().equals(pick[0])) sel = el.getAsJsonObject();
        s.append("<div class=\"pickbar\">");
        if (sel == null) s.append("<small>点商品选数量 · 滚轮往下看更多</small>");
        else {
            int n = Integer.parseInt(pick[1]);
            int each = priceOf(sel, d);
            String name = sel.get("name").getAsString();
            s.append(iconImg(iconId(sel), name));
            s.append("<b class=\"pname\">").append(esc(name)).append("</b>");
            s.append("<span class=\"buy\" data-event=\"jh\" data-do=\"qty:-1\">−</span><span class=\"qn\">").append(n).append(" 份</span>")
                    .append("<span class=\"buy\" data-event=\"jh\" data-do=\"qty:1\">+</span>");
            for (int q2 : new int[]{1, 8, 16, 64})
                s.append("<span class=\"buy").append(q2 == n ? " on" : "").append("\" data-event=\"jh\" data-do=\"qty:=").append(q2).append("\">").append(q2).append("</span>");
            s.append("<small>共 ").append(sel.get("amount").getAsInt() * n).append(" 个</small>");
            s.append("<span class=\"go\" data-event=\"jh\" data-do=\"buy:").append(esc(pick[0])).append(":").append(n).append("\">购买 · ").append(each * n).append(" 金币</span>");
        }
        s.append("</div><div class=\"itemscroll\"><div class=\"items\">");
        if (all.isEmpty()) {
            String empty = afford && q == null ? "当前分类没有买得起的商品，点上面的「只看买得起」取消筛选" : "没找到，换个词试试（比如「钻石」「附魔书」「锋利」）";
            s.append("<div class=\"row\"><small>").append(empty).append("</small></div>");
        }
        for (JsonObject it : all.subList(pg * SHOP_PER, Math.min(all.size(), (pg + 1) * SHOP_PER))) {
            int min = it.get("min_level").getAsInt();
            int price = priceOf(it, d);
            String name = it.get("name").getAsString();
            boolean lock = level < min;
            String k = esc(it.get("key").getAsString());
            boolean on = sel != null && pick[0].equals(it.get("key").getAsString());
            s.append("<div class=\"item").append(lock ? " off" : "").append(on ? " sel" : "").append("\"")
                    .append(lock ? "" : " data-event=\"jh\" data-do=\"sel:" + k + "\"").append(">");
            s.append(iconImg(iconId(it), name));
            s.append("<div class=\"info\"><b>").append(esc(name)).append("</b><small>×").append(it.get("amount").getAsInt())
                    .append(" · ").append(price).append(" 金币").append(lock ? " · 需 Lv." + min : "").append("</small></div>");
            s.append("</div>");
        }
        return s.append("</div></div></div>").append(END).toString();
    }

    private static final int LV_PER = 8;

    private int levelPage(Player p) {
        JsonObject c = plugin.cache.get(p.getUniqueId());
        int my = c == null ? 0 : c.get("level").getAsInt();
        return Math.max(0, Math.min((plugin.ranks.size() - 2) / LV_PER, (Math.max(1, my) - 1) / LV_PER));
    }

    private String levels(Player p, int pg) {
        JsonObject c = plugin.cache.get(p.getUniqueId());
        int my = c == null ? 0 : c.get("level").getAsInt();
        int max = plugin.ranks.size() - 1, pages = Math.max(1, (max + LV_PER - 1) / LV_PER);
        StringBuilder s = new StringBuilder(head("等级")).append(top(p, "levels")).append("<div class=\"body\"><div class=\"cats\">");
        for (int i = 0; i < pages; i++)
            s.append("<a href=\"levels-").append(i).append(".html\" class=\"").append(i == pg ? "on" : "").append("\">Lv.").append(i * LV_PER + 1)
                    .append("–").append(Math.min(max, i * LV_PER + LV_PER)).append("</a>");
        s.append("</div>");
        if (plugin.levelBonus != null)
            s.append("<div style=\"margin-top:6px;color:#b5b5b5;font-size:12px\">当前加成（Lv.").append(my).append("）：")
                    .append(esc(plugin.levelBonus.summary(my))).append("</div>");
        s.append("<div class=\"rows\">");
        for (JsonElement el : plugin.ranks) {
            JsonObject r = el.getAsJsonObject();
            int lv = r.get("level").getAsInt();
            if (lv <= pg * LV_PER || lv > pg * LV_PER + LV_PER) continue;
            s.append("<div class=\"row").append(lv <= my ? " done" : "").append(lv == my ? " cur" : "").append("\"><span class=\"lv\">Lv.").append(lv)
                    .append("</span><b>").append(esc(r.get("name").getAsString())).append("</b><span class=\"h\">").append(r.get("hours").getAsInt())
                    .append(" 小时</span><small>").append(esc(r.get("reward").getAsString())).append("</small></div>");
        }
        return s.append("</div></div>").append(END).toString();
    }

    private String players(Player p) {
        List<Player> others = new ArrayList<>();
        for (Player o : Bukkit.getOnlinePlayers()) if (!o.equals(p)) others.add(o);
        StringBuilder s = new StringBuilder(head("玩家")).append(top(p, "players")).append("<div class=\"body\"><h3>在线玩家 · ")
                .append(others.size()).append(" 人（信任 = 让他能动你脚下这块领地）").append(others.size() > 4 ? " · 滚轮往下看" : "").append("</h3><div class=\"rows\">");
        for (Player o : others) {
            JsonObject c = plugin.cache.get(o.getUniqueId());
            String name = o.getName();
            s.append("<div class=\"row\"><img class=\"mini\" src=\"head:").append(name).append("\"><b>").append(esc(name)).append("</b><small>")
                    .append(c == null ? "" : "Lv." + c.get("level").getAsInt()).append("</small>")
                    .append(chip("传送过去", "tpa:" + name)).append(chip("叫他过来", "tpahere:" + name)).append(chip("私聊", "msg:" + name))
                    .append(chip("信任", "here:trust+" + name)).append(chip("取消信任", "here:untrust+" + name)).append("</div>");
        }
        if (others.isEmpty()) s.append("<div class=\"row\"><small>现在没有其他玩家在线</small></div>");
        return s.append("</div></div>").append(END).toString();
    }

    private static String chip(String label, String act) {
        return "<span class=\"buy\" data-event=\"jh\" data-do=\"" + esc(act) + "\">" + esc(label) + "</span>";
    }

    // GriefPrevention / Essentials 的数据（反射读，免得编译依赖）
    private Object gpData(Player p) {
        try {
            Class<?> gp = Class.forName("me.ryanhamshire.GriefPrevention.GriefPrevention");
            Object inst = gp.getField("instance").get(null);
            Object store = gp.getField("dataStore").get(inst);
            return store.getClass().getMethod("getPlayerData", UUID.class).invoke(store, p.getUniqueId());
        } catch (Throwable e) {
            return null;
        }
    }

    /** 脚下的领地（没有返回 null） */
    private Object claimAt(Player p) {
        try {
            Class<?> gp = Class.forName("me.ryanhamshire.GriefPrevention.GriefPrevention");
            Object store = gp.getField("dataStore").get(gp.getField("instance").get(null));
            for (java.lang.reflect.Method m : store.getClass().getMethods())
                if (m.getName().equals("getClaimAt") && m.getParameterCount() == 3 && m.getParameterTypes()[0] == org.bukkit.Location.class)
                    return m.invoke(store, p.getLocation(), true, null);
        } catch (Throwable ignored) {
        }
        return null;
    }

    private int claimCount(Player p) {
        try {
            Object pd = gpData(p);
            return ((Collection<?>) pd.getClass().getMethod("getClaims").invoke(pd)).size();
        } catch (Throwable e) {
            return -1;
        }
    }

    /** 放弃领地：GriefPrevention 的命令有坑（不站在领地里、带子领地、放弃全部要加 confirm），失败理由又只在聊天栏，所以这里先判断好 */
    private void abandon(Player p, boolean all) {
        if (all) {
            int before = claimCount(p);
            if (before == 0) { say(p, "你还没有领地", false); return; }
            p.performCommand("abandonallclaims confirm");
            int after = claimCount(p);
            if (after == 0) say(p, "已放弃全部 " + before + " 块领地，格子已退回", true);
            else say(p, "没放弃成功（" + after + " 块还在），看聊天栏的原因", false);
            return;
        }
        Object c = claimAt(p);
        if (c == null) { say(p, "你脚下不是领地，先走到要放弃的那块领地里", false); return; }
        boolean top = false;
        try {
            Object parent = c.getClass().getField("parent").get(c);
            if (parent != null) c = parent; // 站在子领地里也放弃整块
            Object owner = c.getClass().getField("ownerID").get(c);
            if (!p.getUniqueId().equals(owner)) { say(p, "脚下这块领地不是你的", false); return; }
            top = !((Collection<?>) c.getClass().getField("children").get(c)).isEmpty() || parent != null;
        } catch (Throwable ignored) {
        }
        p.performCommand(top ? "abandontoplevelclaim" : "abandonclaim");
        if (claimAt(p) == null) say(p, "已放弃这块领地，格子已退回", true);
        else say(p, "没放弃成功，看聊天栏的原因", false);
    }

    private String claims(Player p) {
        StringBuilder s = new StringBuilder(head("领地")).append(top(p, "claims")).append("<div class=\"body\">");
        Object pd = gpData(p);
        List<String> list = new ArrayList<>();
        int remain = -1;
        if (pd != null) {
            try {
                remain = (int) pd.getClass().getMethod("getRemainingClaimBlocks").invoke(pd);
                for (Object cl : (Collection<?>) pd.getClass().getMethod("getClaims").invoke(pd)) {
                    org.bukkit.Location lo = (org.bukkit.Location) cl.getClass().getMethod("getLesserBoundaryCorner").invoke(cl);
                    org.bukkit.Location hi = (org.bukkit.Location) cl.getClass().getMethod("getGreaterBoundaryCorner").invoke(cl);
                    int w = hi.getBlockX() - lo.getBlockX() + 1, l = hi.getBlockZ() - lo.getBlockZ() + 1;
                    String world = lo.getWorld() == null ? "" : lo.getWorld().getName().replace("world_nether", "下界").replace("world_the_end", "末地").replace("world", "主世界");
                    list.add(world + "|" + (lo.getBlockX() + w / 2) + ", " + (lo.getBlockZ() + l / 2) + "|" + w + "×" + l + "|" + w * l);
                }
            } catch (Throwable ignored) {
            }
        }
        s.append("<div class=\"note\">拿<b>金铲子</b>右键领地的两个对角就能圈地；拿<b>木棍</b>右键看领地边界。")
                .append(remain >= 0 ? "还能圈 <b>" + remain + "</b> 格（专注升级会给更多）。" : "").append("</div>");
        s.append("<h3>操作（对你脚下这块领地）</h3><div class=\"grid\">");
        s.append(btn("谁有权限", "信任列表", "cmd:trustlist", "")).append(btn("爆炸开关", "苦力怕/TNT", "here:claimexplosions", ""))
                .append(btn("放弃这块", "格子会退回", "confirm|ab|abandon:one", isArmed(p, "ab") ? "danger" : ""))
                .append(btn("放弃全部", "所有领地", "confirm|aball|abandon:all", isArmed(p, "aball") ? "danger" : ""))
                .append(btn("卡住了", "传送出去", "cmd:trapped", "")).append("<a class=\"tile\" href=\"players.html\"><b>信任玩家</b><small>在「玩家」页</small></a>");
        s.append("</div><h3>我的领地（").append(list.size()).append(" 块）").append(list.size() > 4 ? " · 滚轮往下看" : "").append("</h3><div class=\"rows\">");
        for (String row : list) {
            String[] x = row.split("\\|");
            s.append("<div class=\"row\"><span class=\"lv\">").append(esc(x[0])).append("</span><b>").append(esc(x[1])).append("</b><span class=\"h\">")
                    .append(x[2]).append("</span><small>").append(x[3]).append(" 格</small></div>");
        }
        if (list.isEmpty()) s.append("<div class=\"row\"><small>还没有领地</small></div>");
        return s.append("</div></div>").append(END).toString();
    }

    private String homes(Player p) {
        StringBuilder s = new StringBuilder(head("家")).append(top(p, "homes")).append("<div class=\"body\">");
        List<String> names = new ArrayList<>();
        Map<String, org.bukkit.Location> locs = new HashMap<>();
        try {
            Object ess = Bukkit.getPluginManager().getPlugin("Essentials");
            Object user = ess.getClass().getMethod("getUser", Player.class).invoke(ess, p);
            for (Object n : (List<?>) user.getClass().getMethod("getHomes").invoke(user)) {
                names.add(n.toString());
                try {
                    locs.put(n.toString(), (org.bukkit.Location) user.getClass().getMethod("getHome", String.class).invoke(user, n.toString()));
                } catch (Throwable ignored) {
                }
            }
        } catch (Throwable ignored) {
        }
        int max = 1;
        for (int i = 2; i <= 10; i++) if (p.hasPermission("essentials.sethome.multiple.home" + i)) max = i;
        String next = null;
        for (int i = 1; i <= max && next == null; i++) {
            String n = i == 1 ? "home" : "home" + i;
            if (!names.contains(n)) next = n;
        }
        s.append("<div class=\"note line\"><span style=\"width:auto;flex:1;color:#b5b5b5;font-size:14px\">最多 <b>").append(max).append("</b> 个家，已设 ")
                .append(names.size()).append(" 个，升级能解锁更多</span>")
                .append(next != null ? chip("在脚下新建一个家", "here:sethome+" + next) : "<small>已满</small>").append("</div><div class=\"rows\">");
        for (String n : names) {
            org.bukkit.Location l = locs.get(n);
            String id = "dh-" + n;
            s.append("<div class=\"row\"><b>").append(esc(n)).append("</b><small>")
                    .append(l == null ? "" : esc((l.getWorld() == null ? "" : l.getWorld().getName()) + "  " + l.getBlockX() + ", " + l.getBlockY() + ", " + l.getBlockZ()))
                    .append("</small>").append(chip("回去", "cmd:home+" + n)).append(chip("改成脚下", "here:sethome+" + n))
                    .append(chip(isArmed(p, id) ? "确认删除" : "删除", "confirm|" + id + "|here:delhome+" + n)).append("</div>");
        }
        if (names.isEmpty()) s.append("<div class=\"row\"><small>还没有家</small></div>");
        return s.append("</div></div>").append(END).toString();
    }

    /** 暮色世界说明（玩家菜单里没有直接传送，靠自己建门） */
    private String twilightPage(Player p) {
        StringBuilder s = new StringBuilder(head("暮色世界")).append(top(p, "menu")).append("<div class=\"body\">");
        s.append("<div class=\"cats\"><span class=\"hint\">一直是黄昏的阴暗森林，怪物更强、掉落更好，还有三个首领</span><a href=\"menu.html\" class=\"back\">返回</a></div>");
        // 页面可以往下滚了，说明和规则全部列出来
        s.append("<h3 style=\"margin:6px 0 2px\">怎么去</h3><div class=\"rows\" style=\"margin-top:2px\">");
        List<String> g = plugin.twilight.guide();
        for (String line : g) s.append("<div class=\"row\"><small>").append(esc(line)).append("</small></div>");
        s.append("</div><h3 style=\"margin:6px 0 2px\">规则</h3><div class=\"rows\" style=\"margin-top:2px\">");
        JsonObject c = plugin.cache.get(p.getUniqueId());
        int need = plugin.twilight.minLevel(), my = c == null ? -1 : c.get("level").getAsInt();
        JsonObject r = plugin.rank(need);
        String st = !plugin.twilight.enabled() ? "现在暂时关闭" : Twilight.admin(p) || my >= need ? "你可以进" : my < 0 ? "正在同步你的等级" : "你现在 Lv." + my + "，还进不去";
        s.append("<div class=\"row\"><b>进入</b><small>需要 Lv.").append(need).append(r == null ? "" : " " + esc(r.get("name").getAsString())).append(" · ").append(esc(st)).append("</small></div>");
        s.append("<div class=\"row\"><b>怪物</b><small>血和攻击都更高，打死掉得更多；偶尔掉血月道具和首领信物</small></div>");
        s.append("<div class=\"row\"><b>首领</b><small>娜迦、巫妖、九头蛇：拿对应的信物在暮色世界右键召唤，打败掉专属装备</small></div>");
        s.append("<div class=\"row\"><b>回来</b><small>走进那边的门回到你进去的门旁边；死了在主世界复活</small></div>");
        return s.append("</div></div>").append(END).toString();
    }

    /** 管理页分成几个标签，滚动后每页可以放很多内容（不再硬性截断） */
    static final String[][] ADMIN_TABS = {{"admin", "常用"}, {"admin-players", "玩家"}, {"admin-world", "世界"},
            {"admin-moon", "月相"}, {"admin-twilight", "暮色"}, {"admin-system", "系统"}};

    private String adminTabs(String cur, String hint) {
        StringBuilder s = new StringBuilder("<div class=\"cats\">");
        for (String[] t : ADMIN_TABS) {
            if (t[0].equals("admin-twilight") && plugin.twilight == null) continue;
            s.append("<a href=\"").append(t[0]).append(".html\" class=\"").append(t[0].equals(cur) ? "on" : "").append("\">").append(t[1]).append("</a>");
        }
        return s.append("<span class=\"hint\">").append(esc(hint)).append("</span></div>").toString();
    }

    private String adminStart(Player p, String cur, String hint) {
        return new StringBuilder(head("管理")).append(top(p, "admin")).append("<div class=\"body\">").append(adminTabs(cur, hint)).toString();
    }

    /** 常用：改自己的状态（先关界面再执行，避免被 MCGUI 改回去） */
    private String admin(Player p) {
        StringBuilder s = new StringBuilder(adminStart(p, "admin", "改自己的模式会先关掉菜单"));
        s.append("<h3>我自己</h3><div class=\"grid\">");
        s.append(btn("生存", "", "cmd:gamemode+survival", "")).append(btn("创造", "", "cmd:gamemode+creative", ""))
                .append(btn("旁观", "", "cmd:gamemode+spectator", "")).append(btn("飞行开关", "", "cmd:fly", ""))
                .append(btn("隐身开关", "", "cmd:vanish", "")).append(btn("回满血", "", "here:heal", "")).append(btn("吃饱", "", "here:feed", ""));
        s.append("</div><h3>快捷</h3><div class=\"grid\">");
        s.append(btn("白天", "", "here:time+set+day", "")).append(btn("晴天", "", "here:weather+clear", ""))
                .append(btn("查方块记录", "点方块看记录", "here:co+i", "")).append(btn("网页管理", "看所有玩家", "web", ""));
        return s.append("</div></div>").append(END).toString();
    }

    private String adminPlayers(Player p) {
        List<Player> online = new ArrayList<>(Bukkit.getOnlinePlayers());
        StringBuilder s = new StringBuilder(adminStart(p, "admin-players", "点名字进去调数据"));
        s.append("<h3>在线 ").append(online.size()).append(" 人").append(online.size() > 14 ? " · 滚轮往下看" : "").append("</h3><div class=\"grid\">");
        for (Player o : online) {
            JsonObject c = plugin.cache.get(o.getUniqueId());
            s.append("<div class=\"tile person\" data-event=\"jh\" data-do=\"pick:").append(o.getName()).append("\"><img src=\"head:").append(o.getName())
                    .append("\"><b>").append(esc(o.getName())).append("</b><small>")
                    .append(c == null ? "" : "Lv." + c.get("level").getAsInt() + " · " + c.get("coins").getAsInt()).append("</small></div>");
        }
        s.append(btn("不在线的…", "输入名字", "admdata:", "")).append("</div>");
        return s.append("</div>").append(END).toString();
    }

    private String adminWorld(Player p) {
        StringBuilder s = new StringBuilder(adminStart(p, "admin-world", "对全服生效，点两次确认"));
        s.append("<h3>时间和天气</h3><div class=\"grid\">");
        s.append(btn("白天", "", "here:time+set+day", "")).append(btn("夜晚", "", "here:time+set+night", ""))
                .append(btn("晴天", "", "here:weather+clear", "")).append(btn("下雨", "", "here:weather+rain", ""));
        s.append("</div><h3>清理</h3><div class=\"grid\">");
        s.append(btn("清掉落物", "附近 100 格", "here:remove+drops+100", ""));
        return s.append("</div></div>").append(END).toString();
    }

    private String adminMoon(Player p) {
        StringBuilder s = new StringBuilder(adminStart(p, "admin-moon", "月相事件对全服生效"));
        s.append("<h3>月相事件</h3><div class=\"grid\">");
        s.append(btn("血月", "开始 / 结束", "here:jh+bloodmoon", "")).append(btn("黑月", "开始 / 结束", "here:jh+blackmoon", ""))
                .append(btn("死月", "开始 / 结束", "here:jh+deathmoon", ""));
        s.append("</div><h3>凋零</h3><div class=\"grid\">");
        s.append(btn("血月凋零", "召唤到身边", "moonwither:1", "")).append(btn("黑月凋零", "召唤到身边", "moonwither:2", ""))
                .append(btn("死月凋零", "召唤到身边", "moonwither:3", ""));
        s.append("</div><h3>道具</h3><div class=\"grid\">");
        s.append("<a class=\"tile\" href=\"moonitems-1.html\"><b>月相道具</b><small>点一下给自己</small></a>");
        return s.append("</div></div>").append(END).toString();
    }

    private String adminTwilight(Player p) {
        StringBuilder s = new StringBuilder(adminStart(p, "admin-twilight", "暮色世界"));
        if (plugin.twilight == null) return s.append("<div class=\"note\">暮色世界没有启用</div></div>").append(END).toString();
        boolean on = plugin.twilight.enabled();
        s.append("<h3>开关和传送</h3><div class=\"grid\">");
        s.append(btn(on ? "已开放" : "已关闭", on ? "点一下关闭" : "点一下开放", "here:jh+twilight+toggle", on ? "" : "danger"))
                .append(btn("去暮色世界", "管理员直达", "cmd:jh+twilight+tp", "")).append(btn("回主世界", "出生点", "cmd:jh+twilight+back", ""));
        s.append("</div><h3>首领和道具</h3><div class=\"grid\">");
        for (TwilightBoss.Type t : TwilightBoss.TYPES.values()) s.append(btn("召唤" + t.name(), "前方 8 格", "twboss:" + t.id(), ""));
        s.append("<a class=\"tile\" href=\"moonitems-4.html\"><b>暮色道具</b><small>信物和首领奖励</small></a>");
        return s.append("</div></div>").append(END).toString();
    }

    private String adminSystem(Player p) {
        StringBuilder s = new StringBuilder(adminStart(p, "admin-system", "服务器"));
        s.append("<h3>服务器</h3><div class=\"grid\">");
        s.append(btn("保存世界", "", "here:save-all", "")).append(btn("网页管理", "看所有玩家", "web", ""));
        return s.append("</div></div>").append(END).toString();
    }

    /** 管理：月相道具列表（三页：血月 / 黑月 / 死月和凋零武器） */
    private String moonItems(Player p, int pool) {
        StringBuilder s = new StringBuilder(head("月相道具")).append(top(p, "admin")).append("<div class=\"body\"><div class=\"cats\">");
        String[] tabs = {"血月", "黑月", "死月 · 凋零武器", "暮色"};
        for (int i = 1; i <= 4; i++)
            s.append("<a href=\"moonitems-").append(i).append(".html\" class=\"").append(i == pool ? "on" : "").append("\">").append(tabs[i - 1]).append("</a>");
        s.append("<span class=\"hint\">点一下给自己一份</span><a href=\"").append(pool == 4 ? "admin-twilight" : "admin-moon").append(".html\" class=\"back\">返回</a></div><div class=\"grid\" style=\"margin-top:10px\">");
        for (MoonItems.Def d : MoonItems.DEFS.values()) {
            if (d.pool() != pool && !(pool == 3 && d.pool() == 4) && !(pool == 4 && d.pool() >= 5)) continue;
            if (pool == 4 && d.pool() < 5) continue;
            s.append(btn(d.name(), d.id(), "moongive:" + d.id(), d.pool() == 4 || d.pool() == 6 ? "hi" : ""));
        }
        return s.append("</div></div>").append(END).toString();
    }

    private String player(Player p) {
        String t = adminTarget.get(p.getUniqueId());
        if (t == null) return adminPlayers(p);
        JsonObject c = plugin.menuGui.viewOf(t);
        int lv = c == null ? 0 : c.get("level").getAsInt();
        int max = Math.max(0, plugin.ranks.size() - 1);
        StringBuilder s = new StringBuilder(head("管理 " + t)).append(top(p, "player")).append("<div class=\"body\">");
        s.append("<div class=\"target\"><img class=\"face\" src=\"head:").append(t).append("\"><div><b>").append(esc(t)).append("</b><small>");
        if (c != null)
            s.append(String.format("Lv.%d · %.1f 小时 · %d 金币 · 领地券 %d · 全图券 %d", lv, c.get("hours").getAsDouble(), c.get("coins").getAsInt(),
                    c.get("fly_claim").getAsInt(), c.get("fly_global").getAsInt()));
        else s.append("还没有数据，改一次就会显示");
        s.append("</small></div><a href=\"admin-players.html\" class=\"back\">返回</a></div>");
        String b = "adm:" + t + ":";
        s.append("<div class=\"line\"><span>等级</span>").append(chip("Lv.0", b + "level:0:set")).append(chip("−1", b + "level:" + Math.max(0, lv - 1) + ":set"))
                .append(chip("+1 发奖励", b + "level:" + (lv + 1) + ":set:1")).append(chip("+1", b + "level:" + (lv + 1) + ":set"))
                .append(chip("满级", b + "level:" + max + ":set")).append(chip("满级+全部奖励", b + "level:" + max + ":set:1")).append(chip("自定义…", "admdata:" + t)).append("</div>");
        s.append("<div class=\"line\"><span>金币</span>").append(chip("+100", b + "coins:100:add")).append(chip("+1000", b + "coins:1000:add"))
                .append(chip("+10000", b + "coins:10000:add")).append(chip("−1000", b + "coins:-1000:add")).append(chip("清零", b + "coins:0:set")).append("</div>");
        s.append("<div class=\"line\"><span>飞行券</span>").append(chip("领地 +1", b + "fly_claim:1:add")).append(chip("领地 +3", b + "fly_claim:3:add"))
                .append(chip("领地清零", b + "fly_claim:0:set")).append(chip("全图 +1", b + "fly_global:1:add")).append(chip("全图 +3", b + "fly_global:3:add"))
                .append(chip("全图清零", b + "fly_global:0:set")).append("</div>");
        s.append("<div class=\"line\"><span>位置</span>").append(chip("传送过去", "cmd:tp+" + t)).append(chip("拉过来", "here:tp+" + t + "+" + p.getName()))
                .append(chip("看背包", "cmd:invsee+" + t)).append(chip("看末影箱", "cmd:enderchest+" + t)).append("</div>");
        s.append("<div class=\"line\"><span>状态</span>").append(chip("回血", "here:heal+" + t)).append(chip("喂饱", "here:feed+" + t))
                .append(chip("切生存", "here:gamemode+survival+" + t)).append(chip("切创造", "here:gamemode+creative+" + t))
                .append(chip("禁言开关", "here:mute+" + t)).append(chip("清今日下单", b + "orders:0:set")).append("</div>");
        s.append("<div class=\"line\"><span>处罚</span>")
                .append(chip(isArmed(p, "rb-" + t) ? "确认回滚" : "回滚他 1 小时", "confirm|rb-" + t + "|here:co+rollback+u:" + t + "+t:1h+r:30"))
                .append(chip(isArmed(p, "kick-" + t) ? "确认踢出" : "踢出", "confirm|kick-" + t + "|here:kick+" + t))
                .append(chip(isArmed(p, "ban-" + t) ? "确认封禁" : "封禁", "confirm|ban-" + t + "|here:ban+" + t))
                .append(chip(isArmed(p, "reset-" + t) ? "确认重置" : "重置数据", "confirm|reset-" + t + "|" + b + "reset:0:set")).append("</div>");
        return s.append("</div>").append(END).toString();
    }

    private String spirit(Player p) {
        StringBuilder s = new StringBuilder(head("精灵")).append(top(p, "spirit")).append("<div class=\"body\">");
        int tier = plugin.spirits.tier(p);
        double hrs = plugin.spirits.hours(p);
        List<SpiritManager.Species> bound = plugin.spirits.bound(p);
        String active = plugin.spirits.activeId(p);
        SpiritManager.Species hand = plugin.spirits.handBallSpecies(p);
        s.append("<h3>精灵共鸣 · 当前 ").append(tier).append(" 阶 · 累计 ").append(String.format("%.1f", hrs)).append(" 小时</h3>");
        s.append("<div class=\"note\">每只精灵自带基础属性、天生被动和专属主动技能；累计专注时长决定所有精灵共享的技能阶位：初始 1 阶，10 小时 2 阶，55 小时 3 阶。</div>");
        s.append("<h3>结契</h3><div class=\"grid\">");
        if (hand != null) s.append(btn("结契手上的" + hand.name, "收进球里的动物登记为精灵", "spirit:bind", "hi"));
        else s.append("<div class=\"tile off\"><b>抓宠球结契</b><small>手里拿着装着动物的抓宠球</small></div>");
        s.append("<div class=\"tile off\"><b>可结契生物</b><small>猫 · 狼 · 鹦鹉 · 美西螈 · 狐狸 · 兔子</small></div>");
        s.append("</div><h3>已结契 ").append(bound.size()).append("/6</h3><div class=\"rows\">");
        if (bound.isEmpty()) s.append("<div class=\"note\">还没有精灵。用抓宠球收服一只动物，再拿着球回到这里点「结契」。</div>");
        for (SpiritManager.Species sp : SpiritManager.Species.values()) {
            boolean has = bound.contains(sp), on = sp.id.equals(active);
            String info = "基础：" + sp.baseStats + " · 被动「" + sp.passiveName + "」" + sp.passiveDesc
                    + " · 主动「" + sp.skillName + "」" + sp.skillDesc(tier) + " / 冷却 " + sp.skillCooldown(tier);
            if (!has) {
                s.append("<div class=\"row sp\"><span class=\"lv\">").append(esc(sp.name.substring(0, 1))).append("</span><b>")
                        .append(esc(sp.name)).append(" · 未结契</b><small>").append(esc(info)).append("</small></div>");
                continue;
            }
            s.append("<div class=\"row sp").append(on ? " cur" : "").append("\"><span class=\"lv\">")
                    .append(esc(sp.name.substring(0, 1))).append("</span><b>").append(esc(sp.name)).append(on ? " · 已召唤" : "")
                    .append("</b><small>").append(esc(info)).append("</small>");
            if (on) s.append("<span class=\"buy\" data-event=\"jh\" data-do=\"spirit:skill\">技能</span>")
                    .append("<span class=\"buy\" data-event=\"jh\" data-do=\"spirit:recall\">召回</span>");
            else s.append("<span class=\"buy\" data-event=\"jh\" data-do=\"spirit:summon:").append(sp.id).append("\">召唤</span>");
            s.append("</div>");
        }
        return s.append("</div>").append(END).toString();
    }

    private static final List<String> PAGE_NAMES = List.of("menu", "shop", "players", "claims", "homes", "spirit", "twilight",
            "admin", "admin-players", "admin-world", "admin-moon", "admin-twilight", "admin-system", "player",
            "moonitems-1", "moonitems-2", "moonitems-3", "moonitems-4");

    /** 只生成指定的一页；页面不存在或不适用返回 null */
    private String render(Player p, String name, List<String> cats) {
        if (name.equals("menu")) return menu(p);
        if (name.equals("shop")) return shop(p, cats);
        if (name.startsWith("levels-")) {
            try {
                return levels(p, Integer.parseInt(name.substring(7)));
            } catch (NumberFormatException e) {
                return null;
            }
        }
        switch (name) {
            case "players": return players(p);
            case "claims": return claims(p);
            case "homes": return homes(p);
            case "spirit": return plugin.spirits == null ? null : spirit(p);
            case "twilight": return plugin.twilight == null ? null : twilightPage(p);
            default: break;
        }
        if (!AdminMode.active(p)) return null;
        switch (name) {
            case "admin": return admin(p);
            case "admin-players": return adminPlayers(p);
            case "admin-world": return adminWorld(p);
            case "admin-moon": return adminMoon(p);
            case "admin-twilight": return adminTwilight(p);
            case "admin-system": return adminSystem(p);
            case "player": return player(p);
            case "moonitems-1": return moonItems(p, 1);
            case "moonitems-2": return moonItems(p, 2);
            case "moonitems-3": return moonItems(p, 3);
            case "moonitems-4": return moonItems(p, 4);
            default: return null;
        }
    }

    /** 生成这个玩家的所有页面；内容没变就不写（对比内存里上次写过的内容，不再读磁盘） */
    private void writeAll(Player p) {
        if (plugin.shop.isEmpty()) plugin.loadConfig();
        List<String> cats = new ArrayList<>(plugin.categories());
        List<String> names = new ArrayList<>(List.of("menu", "shop", "players", "claims", "homes"));
        if (plugin.spirits != null) names.add("spirit");
        for (int i = 0; i < Math.max(1, (plugin.ranks.size() - 1 + LV_PER - 1) / LV_PER); i++) names.add("levels-" + i);
        if (plugin.twilight != null) names.add("twilight");
        boolean admin = AdminMode.active(p);
        if (admin) {
            names.addAll(List.of("admin", "admin-players", "admin-world", "admin-moon", "admin-twilight", "admin-system", "player"));
            for (int i = 1; i <= 4; i++) names.add("moonitems-" + i);
        }
        Map<String, String> cache = written.computeIfAbsent(p.getUniqueId(), k -> new HashMap<>());
        if (!admin) cache.keySet().removeIf(n -> n.startsWith("admin") || n.equals("player") || n.startsWith("moonitems-"));
        for (String name : names) {
            String html = render(p, name, cats);
            if (html != null) writeOne(p, name, html, cache);
        }
    }

    /** 只重写一页（翻页、选数量、toast 这种小变化用，不再整套重建） */
    private void writePage(Player p, String name) {
        if (!PAGE_NAMES.contains(name) && !name.startsWith("levels-")) return;
        if (plugin.shop.isEmpty()) plugin.loadConfig();
        List<String> cats = name.equals("shop") ? new ArrayList<>(plugin.categories()) : null;
        String html = render(p, name, cats);
        if (html == null) return;
        Map<String, String> cache = written.computeIfAbsent(p.getUniqueId(), k -> new HashMap<>());
        writeOne(p, name, html, cache);
    }

    private void writeOne(Player p, String name, String html, Map<String, String> cache) {
        Path d = root.resolve(dir(p));
        Path f = d.resolve(name + ".html");
        try {
            if (html.equals(cache.get(name)) && Files.exists(f)) return;
            Files.createDirectories(d);
            byte[] b = html.getBytes(StandardCharsets.UTF_8);
            Path tmp = d.resolve(name + ".tmp");
            Files.write(tmp, b);
            Files.move(tmp, f, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
            cache.put(name, html);
        } catch (Exception e) {
            plugin.getLogger().warning("写界面页面失败：" + e);
        }
    }
}
