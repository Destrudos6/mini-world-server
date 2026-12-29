package site.zefx.jianghu;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import net.kyori.adventure.bossbar.BossBar;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.event.ClickEvent;
import net.kyori.adventure.text.event.HoverEvent;
import net.kyori.adventure.text.format.NamedTextColor;
import net.kyori.adventure.text.serializer.legacy.LegacyComponentSerializer;
import net.kyori.adventure.title.Title;
import org.bukkit.Bukkit;
import org.bukkit.plugin.Plugin;
import org.bukkit.Color;
import org.bukkit.FireworkEffect;
import org.bukkit.GameMode;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.Particle;
import org.bukkit.Sound;
import org.bukkit.World;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.command.Command;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.Firework;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.player.PlayerCommandPreprocessEvent;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.event.player.PlayerTeleportEvent;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.FireworkMeta;
import org.bukkit.persistence.PersistentDataType;
import org.bukkit.plugin.java.JavaPlugin;
import org.bukkit.potion.PotionEffect;
import org.bukkit.potion.PotionEffectType;

import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.Files;
import java.nio.file.StandardCopyOption;
import java.security.SecureRandom;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.logging.Level;
import java.util.regex.Pattern;

public final class JiangHu extends JavaPlugin implements Listener {
    static final LegacyComponentSerializer LEGACY = LegacyComponentSerializer.legacyAmpersand();
    /** PDC 命名空间固定为 jianghu，改插件显示名也不丢旧存档里的数据 */
    static final String LEGACY_NAMESPACE = "jianghu";
    static final Component PREFIX = Component.text("[迷你世界] ", NamedTextColor.GOLD);
    /** 专注标签所有展示最多 10 个 Unicode 码点（超过取前 9 个 + …），与 Worker 清洗规则一致 */
    static final int FOCUS_LABEL_MAX_CODEPOINTS = 10;
    private static final Pattern FOCUS_LABEL_HEX = Pattern.compile("§[xX](?:§[0-9a-fA-F]){6}|§[xX][0-9a-fA-F]{6}");
    private static final Pattern FOCUS_LABEL_FORMAT = Pattern.compile("§[0-9a-fA-Fk-oK-OrR]");
    private static final Pattern FOCUS_LABEL_CONTROL = Pattern.compile("[\\p{Cc}\\p{Cf}\\p{Zl}\\p{Zp}]");
    private static final Pattern FOCUS_LABEL_SPACE = Pattern.compile("(?U)\\s+");

    static String sanitizeFocusLabel(String raw, int max) {
        if (raw == null || raw.isEmpty() || max <= 0) return "";
        String s = FOCUS_LABEL_HEX.matcher(raw).replaceAll("");
        s = FOCUS_LABEL_FORMAT.matcher(s).replaceAll("");
        s = s.replace("§", "");
        s = FOCUS_LABEL_CONTROL.matcher(s).replaceAll(" ");
        s = FOCUS_LABEL_SPACE.matcher(s).replaceAll(" ").strip();
        if (s.isEmpty()) return "";
        if (s.codePointCount(0, s.length()) <= max) return s;
        return s.substring(0, s.offsetByCodePoints(0, max - 1)) + "…";
    }

    /** 只读本人 cache 的 running_label；旧 Worker 没有这个字段或是异常类型时返回空串 */
    static String focusLabel(JsonObject c) {
        if (c == null) return "";
        JsonElement e = c.get("running_label");
        if (e == null || !e.isJsonPrimitive() || !e.getAsJsonPrimitive().isString()) return "";
        return sanitizeFocusLabel(e.getAsString(), FOCUS_LABEL_MAX_CODEPOINTS);
    }

    static long runningEnd(JsonObject c) {
        if (c == null) return 0;
        JsonElement e = c.get("running");
        if (e == null || !e.isJsonPrimitive()) return 0;
        try {
            return e.getAsLong();
        } catch (RuntimeException ex) {
            return 0;
        }
    }

    static long focusRemainingMinutes(JsonObject c, long now) {
        long end = runningEnd(c);
        if (end <= now) return 0;
        return Math.max(1, (end - now + 59_999) / 60_000);
    }

    static String focusStatus(JsonObject c, long now) {
        long mins = focusRemainingMinutes(c, now);
        return mins > 0 ? "专注中 · 剩 " + mins + " 分钟" : "";
    }

    static NamespacedKey key(String k) {
        return new NamespacedKey(LEGACY_NAMESPACE, k);
    }

    Api api;
    /** 最近一次同步拿到的在线玩家数据 */
    final Map<UUID, JsonObject> cache = new ConcurrentHashMap<>();
    /** 网页配置快照：只在主线程整对替换（volatile 安全发布），发布后不再修改 */
    volatile JsonArray ranks = new JsonArray();
    volatile JsonArray shop = new JsonArray();

    private final AtomicBoolean syncing = new AtomicBoolean(false);
    private final AtomicBoolean resyncRequested = new AtomicBoolean(false);
    private final AtomicBoolean runMainWarned = new AtomicBoolean(false);
    private final AtomicBoolean loadingConfig = new AtomicBoolean(false);
    private volatile long lastConfigWarn;
    private volatile long lastConfigAttempt;
    private volatile long lastRefundWarn;
    private volatile long lastClaimWarn;
    private static final int MAX_HANDLED = 2000;
    private final List<Long> acks = new ArrayList<>();
    private final Set<Long> handled = new LinkedHashSet<>();
    private File handledFile;
    private boolean handledDirty;
    private List<Long> ackInFlight;
    private boolean ackFlushInFlight;
    private boolean ackFlushAgain;
    private final Map<UUID, BossBar> bars = new HashMap<>();
    /** 番茄到点后已提交结算（或已确认发送）的玩家 -> 对应的结束时间；同步清掉 running 前不重复发 */
    private final Map<UUID, Long> finishing = new ConcurrentHashMap<>();
    /** 番茄结算失败后的下次重试时间 */
    private final Map<UUID, Long> finishRetryAt = new ConcurrentHashMap<>();
    private final Map<UUID, Long> lastTp = new HashMap<>();
    private final Map<UUID, Long> pendingCmdTp = new HashMap<>();
    private final Map<UUID, Long> pendingPluginTp = new HashMap<>();
    private final Map<UUID, Location> lastLoc = new HashMap<>();
    private NamespacedKey trailKey;
    private ShopDialogs dialogs;
    private DialogMenus dialogMenus;
    ShopGui shopGui;
    MenuGui menuGui;
    AdminMode adminMode;
    Gameplay gameplay;
    MoonItems moonItems;
    MoonPowers moonPowers;
    MoonWither moonWither;
    LevelBonus levelBonus;
    Twilight twilight;
    TwilightBoss twilightBoss;
    LookPack lookPack;
    TwilightModels twilightModels;
    SpiritManager spirits;
    WorldTune worldTune;
    WorldEvents worldEvents;
    SiegeMobs siegeMobs;
    MilitiaManager militia;
    RumorManager rumors;
    ReviveManager revives;
    Vitals vitals;
    ScoreboardHud hud;
    VillageManager villages;
    ParkourManager parkour;
    ToolForge toolForge;
    VillageHall villageHall;

    /** 打开菜单：现代客户端走原生 Dialog；商品/精灵等密集列表仍用原版箱子界面。 */
    void openMenu(Player p, String page) {
        if (page.startsWith("shop")) {
            shopGui.open(p, null, 0);
        } else if (page.startsWith("spirit")) {
            menuGui.openSpirits(p);
        } else if (page.startsWith("guide")) {
            if (dialogMenus != null && dialogMenus.supported(p)) dialogMenus.openGuide(p);
            else menuGui.openGuide(p);
        } else if (page.startsWith("revive")) {
            if (dialogMenus != null && dialogMenus.supported(p)) dialogMenus.openRevive(p);
            else menuGui.openRevive(p);
        } else if (page.startsWith("village")) {
            if (villages != null) villages.openHome(p);
        } else if (page.startsWith("militia")) {
            if (militia != null) militia.openHubUi(p);
        } else if (page.startsWith("rumor")) {
            if (rumors != null) rumors.openRumorsUi(p);
        } else if (dialogMenus != null && dialogMenus.supported(p)) {
            dialogMenus.openMain(p);
        } else {
            menuGui.open(p);
        }
    }

    /** /menu 的可选页名：guide/新手指南、revive/复活，其他都回主菜单 */
    private static String menuPage(String[] args) {
        String sub = args.length > 0 ? args[0].toLowerCase(Locale.ROOT) : "";
        return switch (sub) {
            case "guide", "新手指南" -> "guide";
            case "revive", "复活" -> "revive";
            case "village", "villages", "村庄", "文化村" -> "village";
            case "militia", "民兵", "号令" -> "militia";
            case "rumor", "传闻", "奇遇" -> "rumor";
            default -> "menu";
        };
    }

    ShopDialogs dialogs() {
        return dialogs;
    }

    DialogMenus dialogMenus() {
        return dialogMenus;
    }
    private boolean registered;

    @Override
    public void onEnable() {
        runMainWarned.set(false);
        loadingConfig.set(false);
        lastConfigWarn = 0;
        lastConfigAttempt = 0;
        lastRefundWarn = 0;
        lastClaimWarn = 0;
        syncing.set(false);
        resyncRequested.set(false);
        saveDefaultConfig();
        getConfig().options().copyDefaults(true); // 新加的配置项补进 config.yml，方便调
        // 菜单改用原生 Dialog 后资源包不再包含 MCGUI 菜单界面；老服务器配置里的旧提示改掉
        if ("菜单界面、暮色世界和特殊道具的外观，需要下载".equals(getConfig().getString("resource-pack.prompt"))) {
            getConfig().set("resource-pack.prompt", "暮色世界和特殊道具的外观，需要下载");
        }
        saveConfig();
        handledFile = new File(getDataFolder(), "handled-events.txt");
        acks.clear();
        handled.clear();
        handledDirty = false;
        ackInFlight = null;
        ackFlushInFlight = false;
        ackFlushAgain = false;
        loadHandled();
        trailKey = key("trail");
        String key = getConfig().getString("key", "");
        boolean fresh = key == null || key.isBlank();
        if (fresh) {
            byte[] b = new byte[32];
            new SecureRandom().nextBytes(b);
            StringBuilder sb = new StringBuilder();
            for (byte x : b) sb.append(String.format("%02x", x));
            key = sb.toString();
            getConfig().set("key", key);
            saveConfig();
        }
        api = new Api(getConfig().getString("api", "https://mc.zefx.site"), key);
        dialogs = new ShopDialogs(this);
        dialogMenus = new DialogMenus(this);
        shopGui = new ShopGui(this);
        menuGui = new MenuGui(this);
        gameplay = new Gameplay(this);
        levelBonus = new LevelBonus(this);
        moonItems = new MoonItems(this);
        spirits = new SpiritManager(this);
        moonPowers = new MoonPowers(this, moonItems);
        moonWither = new MoonWither(this, moonItems);
        twilightBoss = new TwilightBoss(this, moonItems);
        twilight = new Twilight(this, moonItems);
        twilight.start();
        worldTune = new WorldTune(this);
        worldTune.start();
        worldEvents = new WorldEvents(this);
        militia = new MilitiaManager(this);
        rumors = new RumorManager(this);
        rumors.enable();
        siegeMobs = new SiegeMobs(this);
        revives = new ReviveManager(this);
        parkour = new ParkourManager(this);
        Bukkit.getPluginManager().registerEvents(parkour, this);
        vitals = new Vitals(this);
        Bukkit.getPluginManager().registerEvents(vitals, this);
        hud = new ScoreboardHud(this);
        Bukkit.getPluginManager().registerEvents(hud, this);
        villages = new VillageManager(this);
        villages.enable();
        toolForge = new ToolForge(this);
        Bukkit.getPluginManager().registerEvents(toolForge, this);
        villageHall = new VillageHall(this);
        Bukkit.getPluginManager().registerEvents(villageHall, this);
        if (fresh) {
            api.post("/api/server/register", Map.of()).thenAccept(r -> runMain(() -> {
                if (r.has("ok")) getLogger().info("已向网页注册服务器");
                else getLogger().warning("注册失败：" + r.get("error") + "（如果网页之前注册过别的服务器，需要在网页后台重置）");
            }));
        }
        Bukkit.getPluginManager().registerEvents(this, this);
        Bukkit.getPluginManager().registerEvents(dialogs, this);
        Bukkit.getPluginManager().registerEvents(shopGui, this);
        Bukkit.getPluginManager().registerEvents(menuGui, this);
        Bukkit.getPluginManager().registerEvents(gameplay, this);
        Bukkit.getPluginManager().registerEvents(levelBonus, this);
        Bukkit.getPluginManager().registerEvents(moonItems, this);
        Bukkit.getPluginManager().registerEvents(spirits, this);
        Bukkit.getPluginManager().registerEvents(moonPowers, this);
        Bukkit.getPluginManager().registerEvents(moonWither, this);
        Bukkit.getPluginManager().registerEvents(twilight, this);
        Bukkit.getPluginManager().registerEvents(twilightBoss, this);
        Bukkit.getPluginManager().registerEvents(worldEvents, this);
        Bukkit.getPluginManager().registerEvents(siegeMobs, this);
        Bukkit.getPluginManager().registerEvents(militia, this);
        if (rumors != null) Bukkit.getPluginManager().registerEvents(rumors, this);
        Bukkit.getPluginManager().registerEvents(revives, this);
        WhitelistFix wlFix = new WhitelistFix(this);
        Bukkit.getPluginManager().registerEvents(wlFix, this);
        wlFix.start();
        adminMode = new AdminMode(this);
        Bukkit.getPluginManager().registerEvents(adminMode, this);
        adminMode.start();
        lookPack = new LookPack(this);
        Bukkit.getPluginManager().registerEvents(lookPack, this);
        // BetterModel 比本插件晚启用：等开服完成再连
        Bukkit.getScheduler().runTask(this, () -> {
            twilightModels = new TwilightModels(this);
            twilightBoss.attachAll();
        });
        Bukkit.getScheduler().runTask(this, this::hookTpa);
        long period = Math.max(2, getConfig().getInt("sync-seconds", 5)) * 20L;
        Bukkit.getScheduler().runTaskTimer(this, this::sync, 40L, period);
        Bukkit.getScheduler().runTaskTimer(this, this::tickBars, 20L, 20L);
        Bukkit.getScheduler().runTaskTimer(this, this::flyGuard, 40L, 10L);
        Bukkit.getScheduler().runTaskTimer(this, this::trails, 20L, 5L);
        Bukkit.getScheduler().runTaskTimer(this, () -> { if (spirits != null) spirits.tick(); }, 40L, 10L);
        Bukkit.getScheduler().runTaskTimerAsynchronously(this, this::loadConfig, 20L, 20L * 60 * 30);
    }

    @Override
    public void onDisable() {
        saveHandled();
        flushAcksSync();
        if (villages != null) villages.shutdown();
        charging.clear();
        BuildWand.clearAll();
        if (vitals != null) vitals.shutdown();
        if (hud != null) hud.shutdown();
        if (worldEvents != null) worldEvents.shutdown();
        if (revives != null) revives.shutdown();
        if (parkour != null) parkour.shutdown();
        if (worldTune != null) worldTune.stop();
        if (spirits != null) spirits.shutdown();
        if (moonPowers != null) moonPowers.shutdown();
        if (twilightBoss != null) twilightBoss.shutdown();
        if (militia != null) militia.shutdown();
        if (rumors != null) rumors.shutdown();
        bars.forEach((u, b) -> {
            Player p = Bukkit.getPlayer(u);
            if (p != null) p.hideBossBar(b);
        });
    }

    /** 异步回调统一切回主线程；成功调度返回 true；插件停用/调度器不可用时返回 false，只警告一次不刷屏 */
    boolean runMain(Runnable task) {
        try {
            Bukkit.getScheduler().runTask(this, task);
            return true;
        } catch (RuntimeException ex) {
            if (runMainWarned.compareAndSet(false, true))
                getLogger().log(Level.WARNING, "插件已停用或调度器不可用，忽略异步回调", ex);
            return false;
        }
    }

    void loadConfig() {
        long now = System.currentTimeMillis();
        if (now - lastConfigAttempt < 60_000) return; // 一分钟最多一次：配置为空或同步每轮发现 ranks 为空时不至于持续请求网页
        if (!loadingConfig.compareAndSet(false, true)) return;
        lastConfigAttempt = now;
        try {
            api.get("/api/config").whenComplete((o, err) -> {
                loadingConfig.set(false);
                if (err != null) {
                    warnConfig("读取网页配置失败：" + err.getMessage());
                    return;
                }
                JsonArray r = o != null && o.get("ranks") instanceof JsonArray a ? a : null;
                JsonArray s = o != null && o.get("shop") instanceof JsonArray a ? a : null;
                if (r == null || s == null || r.isEmpty() || s.isEmpty()) {
                    warnConfig("网页配置为空或格式不对" + (o != null && o.has("error") ? "：" + o.get("error") : "") + "，沿用上次配置");
                    return;
                }
                if (!validRanks(r)) {
                    warnConfig("网页等级配置格式不对" + (o != null && o.has("error") ? "：" + o.get("error") : "") + "，沿用上次配置");
                    return;
                }
                JsonArray nr = new JsonArray(), ns = new JsonArray();
                for (JsonElement e : r) nr.add(e.deepCopy());
                for (JsonElement e : s) ns.add(e.deepCopy());
                String extra = o != null && o.has("error") ? "：" + o.get("error") : "";
                // HTTP 线程只解析+复制；主线程校验商店物品（要查 Material/Registry）并整对替换，读的人不会看到新 ranks 配旧 shop
                runMain(() -> {
                    String shopBad = shopProblem(ns);
                    if (shopBad != null) {
                        warnConfig("网页商店配置有问题（" + shopBad + "）" + extra + "，沿用上次配置");
                        return;
                    }
                    ranks = nr;
                    shop = ns;
                });
            });
        } catch (RuntimeException ex) { // 构造请求就失败，肯定没发出去
            loadingConfig.set(false);
            warnConfig("读取网页配置失败：" + ex);
        }
    }

    private void warnConfig(String message) {
        long now = System.currentTimeMillis();
        if (now - lastConfigWarn < 60_000) return;
        lastConfigWarn = now;
        getLogger().warning(message);
    }

    private static boolean validRanks(JsonArray a) {
        int expected = 0;
        for (JsonElement e : a) {
            if (!e.isJsonObject()) return false;
            JsonObject o = e.getAsJsonObject();
            if (!intNum(o, "level") || !num(o, "hours") || !intNum(o, "coins") || !intNum(o, "claim")
                    || !intNum(o, "fly_claim") || !intNum(o, "fly_global") || !intNum(o, "limit_add")) return false;
            if (!str(o, "realm") || !str(o, "name") || !str(o, "color") || !str(o, "group") || !str(o, "reward")) return false;
            if (!bool(o, "limit_double") || !optNum(o, "discount") || !strArray(o, "perms") || !rankItems(o, "items")) return false;
            if (o.get("level").getAsInt() != expected++) return false;
        }
        return true;
    }

    /** 返回 null 表示商店配置可用；否则返回带具体商品 key/id 的问题说明 */
    private String shopProblem(JsonArray a) {
        int idx = 0;
        for (JsonElement e : a) {
            idx++;
            if (!e.isJsonObject()) return "第 " + idx + " 件不是对象";
            JsonObject o = e.getAsJsonObject();
            if (!str(o, "key") || !str(o, "id") || !str(o, "cat") || !str(o, "name")
                    || !intNum(o, "amount") || !intNum(o, "price") || !intNum(o, "min_level"))
                return "第 " + idx + " 件格式不对";
            String key = o.get("key").getAsString();
            String id = o.get("id").getAsString();
            if (key.startsWith("ticket:")) {
                // 飞行券由网页直接处理，不发 give 事件；id 必须和 key 相同且是网页认识的券
                if (!id.equals(key) || !(key.equals("ticket:fly_claim") || key.equals("ticket:fly_global")))
                    return "第 " + idx + " 件飞行券无效（key=" + key + " id=" + id + "）";
            } else if (key.startsWith("book:")) {
                if (!id.equals("enchanted_book") || parseGive(key) == null)
                    return "第 " + idx + " 件附魔书无效（key=" + key + " id=" + id + "）";
            } else if (!id.equals(key) || parseGive(key) == null) {
                return "第 " + idx + " 件物品无效（key=" + key + " id=" + id + "）";
            }
        }
        return null;
    }

    private static boolean num(JsonObject o, String k) {
        JsonElement e = o.get(k);
        return e != null && e.isJsonPrimitive() && e.getAsJsonPrimitive().isNumber();
    }

    private static boolean intNum(JsonObject o, String k) {
        if (!num(o, k)) return false;
        double d = o.get(k).getAsDouble();
        return !Double.isNaN(d) && !Double.isInfinite(d) && d == Math.rint(d);
    }

    private static boolean optNum(JsonObject o, String k) {
        JsonElement e = o.get(k);
        return e != null && (e.isJsonNull() || (e.isJsonPrimitive() && e.getAsJsonPrimitive().isNumber()));
    }

    private static boolean str(JsonObject o, String k) {
        JsonElement e = o.get(k);
        return e != null && e.isJsonPrimitive() && e.getAsJsonPrimitive().isString();
    }

    private static boolean bool(JsonObject o, String k) {
        JsonElement e = o.get(k);
        return e != null && e.isJsonPrimitive() && e.getAsJsonPrimitive().isBoolean();
    }

    private static boolean strArray(JsonObject o, String k) {
        JsonElement e = o.get(k);
        if (e == null || !e.isJsonArray()) return false;
        for (JsonElement x : e.getAsJsonArray())
            if (!x.isJsonPrimitive() || !x.getAsJsonPrimitive().isString()) return false;
        return true;
    }

    private static boolean rankItems(JsonObject o, String k) {
        JsonElement e = o.get(k);
        if (e == null || !e.isJsonArray()) return false;
        for (JsonElement x : e.getAsJsonArray()) {
            if (!x.isJsonArray()) return false;
            JsonArray it = x.getAsJsonArray();
            if (it.size() < 2 || !it.get(0).isJsonPrimitive() || !it.get(0).getAsJsonPrimitive().isString()
                    || !it.get(1).isJsonPrimitive() || !it.get(1).getAsJsonPrimitive().isNumber()) return false;
        }
        return true;
    }

    JsonObject rank(int level) {
        JsonArray snapshot = ranks;
        for (JsonElement e : snapshot) if (e.getAsJsonObject().get("level").getAsInt() == level) return e.getAsJsonObject();
        return null;
    }

    record StreakTier(int days, int need, double mult) {
    }

    private static final int[] STREAK_TIER_DAYS = {3, 7, 30};
    private static final double[] STREAK_TIER_MULT = {1.1, 1.2, 1.3};

    static double streakMult(int streak) {
        double m = 1.0;
        for (int i = 0; i < STREAK_TIER_DAYS.length; i++) if (streak >= STREAK_TIER_DAYS[i]) m = STREAK_TIER_MULT[i];
        return m;
    }

    static StreakTier nextStreakTier(int streak) {
        int s = Math.max(0, streak);
        for (int i = 0; i < STREAK_TIER_DAYS.length; i++)
            if (s < STREAK_TIER_DAYS[i]) return new StreakTier(STREAK_TIER_DAYS[i], STREAK_TIER_DAYS[i] - s, STREAK_TIER_MULT[i]);
        return null;
    }

    static double normalizeStreakBonus(double v) {
        if (v > 0 && v < 1) return 1 + v; // 兼容分数形式 0.1 = +10%
        return v >= 1 ? v : 1;
    }

    static String streakMultText(double mult) {
        return "×" + String.format(Locale.ROOT, "%.1f", normalizeStreakBonus(mult));
    }

    static String streakTierHint(StreakTier tier) {
        return tier == null ? "已达最高档" : "再连续 " + tier.need() + " 天到 " + streakMultText(tier.mult());
    }

    static boolean rankHasReward(JsonObject r) {
        if (r == null) return false;
        if (!strOr(r, "reward", "").isBlank()) return true;
        JsonElement permsEl = r.get("perms");
        if (permsEl != null && permsEl.isJsonArray()) {
            for (JsonElement pe : permsEl.getAsJsonArray()) {
                if (pe == null || !pe.isJsonPrimitive() || !pe.getAsJsonPrimitive().isString()) continue;
                String perm = pe.getAsString().trim();
                if (!perm.isEmpty() && !perm.startsWith("-")) return true;
            }
        }
        JsonElement itemsEl = r.get("items");
        if (itemsEl != null && itemsEl.isJsonArray() && !itemsEl.getAsJsonArray().isEmpty()) return true;
        for (String k : new String[]{"claim", "fly_claim", "fly_global", "limit_add"})
            if (numOr(r, k, 0) > 0) return true;
        if (numOrNull(r, "discount") != null) return true;
        return boolOrNull(r, "limit_double") == Boolean.TRUE;
    }

    static JsonObject nextUnlockRank(JsonArray ranks, int level) {
        if (ranks == null) return null;
        for (JsonElement e : ranks) {
            if (e == null || !e.isJsonObject()) continue;
            JsonObject r = e.getAsJsonObject();
            if (intOr(r, "level", 0) > level && rankHasReward(r)) return r;
        }
        return null;
    }

    JsonObject nextUnlockRank(int level) {
        return nextUnlockRank(ranks, level);
    }

    static JsonObject nextUnlockOf(JsonArray ranks, JsonObject c) {
        if (c != null) {
            JsonElement e = c.get("next_unlock");
            if (e != null) {
                if (e.isJsonNull()) return null; // 新 Worker 明确表示已满级
                if (e.isJsonObject()) return e.getAsJsonObject();
            }
        }
        return nextUnlockRank(ranks, c == null ? 0 : intOr(c, "level", 0));
    }

    JsonObject nextUnlockOf(JsonObject c) {
        return nextUnlockOf(ranks, c);
    }

    static int streakDays(JsonObject c) {
        if (c == null) return 0;
        Double sd = numOrNull(c, "streak_days");
        if (sd != null) return Math.max(0, (int) Math.round(sd));
        return Math.max(0, intOr(c, "streak", 0));
    }

    static double streakMultOf(JsonObject c) {
        Double m = numOrNull(c, "streak_mult");
        return m != null ? normalizeStreakBonus(m) : streakMult(streakDays(c));
    }

    static StreakTier streakNextOf(JsonObject c) {
        if (c != null) {
            JsonElement e = c.get("streak_next");
            if (e != null && e.isJsonNull()) return null;
            if (e != null && e.isJsonObject()) {
                JsonObject o = e.getAsJsonObject();
                Double need = numOrNull(o, "need");
                Double mult = numOrNull(o, "mult");
                if (need != null || mult != null)
                    return new StreakTier(intOr(o, "days", 0), need == null ? 0 : Math.max(0, (int) Math.round(need)),
                            mult == null ? 1 : normalizeStreakBonus(mult));
            }
        }
        return nextStreakTier(streakDays(c));
    }

    static String streakLine(JsonObject c) {
        return "连续加成：金币 " + streakMultText(streakMultOf(c)) + "（" + streakTierHint(streakNextOf(c)) + "）";
    }

    static String nextUnlockWhenText(JsonObject c, JsonObject nu) {
        if (nu == null) return "";
        double left = numOr(nu, "hours", 0) - numOr(c, "hours", 0);
        return left <= 0 ? "已达标" : String.format(Locale.ROOT, "还差 %.1f 小时", left);
    }

    static String nextUnlockLine(JsonObject c, JsonObject nu) {
        if (nu == null) return "下一级解锁：已满级，全部等级奖励已解锁";
        String reward = strOr(nu, "reward", "").trim();
        String name = strOr(nu, "name", "");
        return "下一级解锁：Lv." + intOr(nu, "level", 0) + " " + name + (reward.isEmpty() ? "" : " · " + reward)
                + "（" + nextUnlockWhenText(c, nu) + "）";
    }

    static String focusEventText(JsonObject d, int left, boolean hasRevives) {
        int minutes = intOr(d, "minutes", 0);
        int tom = intOr(d, "tomatoes", 1);
        int coins = intOr(d, "coins", 0);
        String base = "&a完成一个 " + minutes + " 分钟的番茄，获得 &e" + tom + " 个番茄、" + coins + " 金币";
        Boolean firstToday = boolOrNull(d, "first_today");
        Integer streak = intOrNull(d, "streak");
        Double bonusRaw = numOrNull(d, "streak_bonus");
        if (firstToday == null && streak == null && bonusRaw == null)
            return base + (hasRevives ? "（今日复活还剩 " + left + " 次）" : "");
        List<String> notes = new ArrayList<>();
        if (Boolean.TRUE.equals(firstToday)) notes.add("今日首个双倍");
        if (bonusRaw != null) {
            double bonus = normalizeStreakBonus(bonusRaw);
            if (bonus > 1.0001) {
                int pct = (int) Math.round((bonus - 1) * 100);
                notes.add(streak != null ? "连续 " + streak + " 天金币 +" + pct + "%" : "连续加成 +" + pct + "%");
            }
        }
        if (hasRevives) notes.add("今日复活还剩 " + left + " 次"); // 放最后，兼容「今日复活还剩 N 次」旧正则
        return base + (notes.isEmpty() ? "" : "（" + String.join("、", notes) + "）");
    }

    static int intOr(JsonObject o, String k, int def) {
        Double v = numOrNull(o, k);
        return v == null ? def : (int) Math.round(v);
    }

    static double numOr(JsonObject o, String k, double def) {
        Double v = numOrNull(o, k);
        return v == null ? def : v;
    }

    static String strOr(JsonObject o, String k, String def) {
        if (o == null) return def;
        JsonElement e = o.get(k);
        if (e == null || !e.isJsonPrimitive() || !e.getAsJsonPrimitive().isString()) return def;
        return e.getAsString();
    }

    private static Integer intOrNull(JsonObject o, String k) {
        Double v = numOrNull(o, k);
        return v == null ? null : (int) Math.round(v);
    }

    private static Double numOrNull(JsonObject o, String k) {
        if (o == null) return null;
        JsonElement e = o.get(k);
        if (e == null || !e.isJsonPrimitive() || !e.getAsJsonPrimitive().isNumber()) return null;
        try {
            return e.getAsDouble();
        } catch (RuntimeException ex) {
            return null;
        }
    }

    private static Boolean boolOrNull(JsonObject o, String k) {
        if (o == null) return null;
        JsonElement e = o.get(k);
        if (e == null || !e.isJsonPrimitive() || !e.getAsJsonPrimitive().isBoolean()) return null;
        return e.getAsBoolean();
    }

    static void msg(CommandSender s, Component c) {
        s.sendMessage(PREFIX.append(c));
    }

    static void msg(CommandSender s, String legacy) {
        msg(s, LEGACY.deserialize(legacy));
    }

    // ---------- 同步 ----------
    private long lastRegister = 0;
    private final Set<UUID> healed = ConcurrentHashMap.newKeySet();
    private final NamespacedKey claimKey = key("claim_synced");

    /** 进服后第一次同步：删档/重装后把等级分组补回来；领地格由 syncClaim 按新表对账 */
    private void heal(Player p) {
        JsonObject c = cache.get(p.getUniqueId());
        if (c == null) {
            healed.remove(p.getUniqueId());
            return;
        }
        int lv = c.get("level").getAsInt();
        JsonObject r = rank(lv);
        if (lv > 0 && r != null && r.has("group") && !p.hasPermission("group." + r.get("group").getAsString()))
            cmd("lp user " + p.getUniqueId() + " parent set " + r.get("group").getAsString());
    }

    /** 新领地规则：按当前等级累计应得的升级领地格（初始 100 格仍由 GriefPrevention 给，不在表里） */
    private int claimTotal(int level) {
        var sec = getConfig().getConfigurationSection("claim-rewards");
        if (sec != null) {
            int sum = 0;
            for (String k : sec.getKeys(false)) {
                try {
                    if (level >= Integer.parseInt(k)) sum += Math.max(0, sec.getInt(k));
                } catch (NumberFormatException ignored) {
                }
            }
            return sum;
        }
        int[] need = {8, 16, 24, 32, 40};
        int[] gain = {100, 150, 200, 300, 400};
        int sum = 0;
        for (int i = 0; i < need.length; i++) if (level >= need[i]) sum += gain[i];
        return sum;
    }

    /**
     * 领地格对账：以当前等级应得总数为准。
     * 老玩家已经圈好的地不会动，只是曾经多发的未使用格子会被扣回（GriefPrevention 保留已有领地）。
     */
    private void syncClaim(Player p) {
        org.bukkit.plugin.Plugin gp = Bukkit.getPluginManager().getPlugin("GriefPrevention");
        if (p == null || !p.isOnline() || gp == null || !gp.isEnabled()) return;
        JsonObject c = cache.get(p.getUniqueId());
        if (c == null || !c.has("level")) return;
        int lv = c.get("level").getAsInt();
        int expected = claimTotal(lv);
        var pdc = p.getPersistentDataContainer();
        Integer old = pdc.get(claimKey, PersistentDataType.INTEGER);
        // 老版本/重装后没有标记：以网页记的 claim_given 作为已发数量，交给这轮对账缩水
        int synced = old != null ? old : (c.has("claim_given") ? c.get("claim_given").getAsInt() : 0);
        int delta = expected - synced;
        if (delta != 0) {
            // 命令没执行成功就不更新本地记录，下一轮同步再补
            if (!cmd("adjustbonusclaimblocks " + p.getName() + " " + delta)) {
                long now = System.currentTimeMillis();
                if (now - lastClaimWarn > 60_000) {
                    lastClaimWarn = now;
                    getLogger().warning("调整领地格失败（adjustbonusclaimblocks 没执行），下一轮同步再试：" + p.getName() + " " + delta);
                }
                return;
            }
            pdc.set(claimKey, PersistentDataType.INTEGER, expected);
            msg(p, delta > 0
                    ? "&a领地奖励已补发：&e+" + delta + "&a 格"
                    : "&e领地奖励已按新规则调整：&c" + delta + "&e 格（已经圈好的领地不会被回收）");
        } else if (old == null) {
            pdc.set(claimKey, PersistentDataType.INTEGER, expected);
        }
    }

    private void sync() {
        if (!syncing.compareAndSet(false, true)) return;
        sendSync();
    }

    /** 管理操作改完数据后立刻补一轮同步，拿到完整的派生字段（next/discount/limit/orders 等） */
    void requestSync() {
        if (!syncing.compareAndSet(false, true)) {
            resyncRequested.set(true);
            return;
        }
        sendSync();
    }

    private void resyncIfRequested() {
        if (resyncRequested.getAndSet(false) && isEnabled()) sync();
    }

    private void sendSync() {
        List<Map<String, Object>> online = new ArrayList<>();
        for (Player p : Bukkit.getOnlinePlayers())
            online.add(Map.of("uuid", p.getUniqueId().toString(), "name", p.getName(), "op", AdminMode.active(p)));
        List<Long> sending = new ArrayList<>(acks);
        List<String> ops = new ArrayList<>();
        for (org.bukkit.OfflinePlayer o : Bukkit.getOperators()) ops.add(o.getUniqueId().toString());
        // admins 是 admins.txt 名单（WhitelistFix 按文件 mtime/大小缓存），网页据此实时更新网页管理员
        try {
            // 请求发出去之后才从 acks 里移除；构造/发送抛异常时 acks 原样保留，下次重发
            api.post("/api/server/sync", Map.of("online", online, "acks", sending, "ops", ops, "admins", WhitelistFix.admins())).whenComplete((r, err) -> runMain(() -> {
                syncing.set(false);
                if (err != null || r == null || r.has("error")) {
                    acks.addAll(sending);
                    if (r != null && r.has("_status") && r.get("_status").getAsInt() == 403) {
                        // 网页没有登记密钥（重装过、或管理员在网页上重置了）：自动用现在的密钥重新注册，一分钟最多试一次
                        long now = System.currentTimeMillis();
                        if (now - lastRegister > 60000) {
                            lastRegister = now;
                            api.post("/api/server/register", Map.of()).thenAccept(x -> runMain(() -> {
                                if (x.has("ok")) getLogger().info("已重新向网页注册服务器");
                                else getLogger().warning("网页拒绝了服务器密钥：" + r.get("error") + "。如果服务器重装过，请在网页「管理」页点「重置服务器密钥」");
                            }));
                        }
                    }
                    resyncIfRequested();
                    return;
                }
                handleSync(r);
                resyncIfRequested();
            }));
            acks.clear();
        } catch (RuntimeException ex) {
            getLogger().warning("同步请求发送失败：" + ex);
            syncing.set(false);
            resyncIfRequested();
        }
    }

    private void handleSync(JsonObject r) {
        // 玩家数据没变时不替换缓存，也不重复刷新等级加成/精灵/HUD；变了才刷新
        boolean changed = false;
        if (r.has("players")) {
            Map<UUID, JsonObject> next = new HashMap<>();
            for (Map.Entry<String, JsonElement> e : r.getAsJsonObject("players").entrySet())
                next.put(UUID.fromString(e.getKey()), e.getValue().getAsJsonObject());
            if (!next.equals(cache)) {
                cache.clear();
                cache.putAll(next);
                changed = true;
            }
        }
        if (ranks.isEmpty()) loadConfig();
        else for (Player p : Bukkit.getOnlinePlayers()) if (healed.add(p.getUniqueId())) heal(p);
        // 领地格按当前等级对账（每轮都跑，delta 为 0 时只是读一次 PDC）
        for (Player p : Bukkit.getOnlinePlayers()) syncClaim(p);
        // 复活每轮都要对账：跨日/改日期后玩家数据可能没变，也要把今天的番茄次数补回来
        if (revives != null) revives.onSync(r);
        boolean handledEvent = false;
        JsonElement eventsEl = r.get("events");
        JsonArray events = eventsEl != null && eventsEl.isJsonArray() ? eventsEl.getAsJsonArray() : new JsonArray();
        for (JsonElement el : events) {
            long id = -1;
            try {
                if (!el.isJsonObject()) {
                    getLogger().warning("同步里有一条事件不是对象，已跳过");
                    continue;
                }
                JsonObject ev = el.getAsJsonObject();
                if (!ev.has("id") || !ev.has("type") || !ev.has("uuid")) {
                    getLogger().warning("同步里有一条事件缺少 id/type/uuid，已跳过：" + ev);
                    continue;
                }
                id = ev.get("id").getAsLong();
                if (handled.contains(id)) {
                    // 崩服/关服前还没确认成功的事件重启后会再推一次：已经处理过就只补确认，不重复发货
                    acks.add(id);
                    continue;
                }
                UUID uuid = UUID.fromString(ev.get("uuid").getAsString());
                Player p = Bukkit.getPlayer(uuid);
                JsonObject data = ev.has("data") && ev.get("data").isJsonObject() ? ev.getAsJsonObject("data") : new JsonObject();
                boolean done = handleEvent(id, ev.get("type").getAsString(), uuid, p, data);
                if (done) {
                    handled.add(id);
                    handledDirty = true;
                    acks.add(id);
                    handledEvent = true;
                    while (handled.size() > MAX_HANDLED) handled.remove(handled.iterator().next());
                }
            } catch (RuntimeException ex) {
                // 单条坏事件不能拖垮整批：记日志并确认掉，避免每 5 秒重试一次一直报错；需要补发的看日志
                getLogger().warning("处理同步事件" + (id >= 0 ? " #" + id : "") + " 失败，已跳过并确认（如需人工补发请看此条日志）：" + ex);
                if (id >= 0 && !handled.contains(id)) {
                    handled.add(id);
                    handledDirty = true;
                    acks.add(id);
                    handledEvent = true;
                    while (handled.size() > MAX_HANDLED) handled.remove(handled.iterator().next());
                }
            }
        }
        if (handledDirty) saveHandled();
        flushAcks();
        if (changed || handledEvent) {
            if (levelBonus != null) levelBonus.refreshAll();
            if (spirits != null) spirits.onSync();
            if (hud != null) hud.tickAll();
        }
    }

    private boolean cmd(String c) {
        return Bukkit.dispatchCommand(Bukkit.getConsoleSender(), c);
    }

    /** 已处理事件 id 落盘（同目录临时文件+原子替换）；重启后跳过这些事件并补确认，避免重复发货 */
    private void loadHandled() {
        if (handledFile == null || !handledFile.isFile()) return;
        try {
            for (String line : Files.readAllLines(handledFile.toPath(), StandardCharsets.UTF_8)) {
                line = line.trim();
                if (line.isEmpty()) continue;
                try {
                    handled.add(Long.parseLong(line));
                } catch (NumberFormatException ignored) {
                }
            }
            while (handled.size() > MAX_HANDLED) handled.remove(handled.iterator().next());
        } catch (IOException ex) {
            getLogger().warning("读取已处理事件记录失败，重启后可能重复处理未确认的事件：" + ex.getMessage());
        }
    }

    private void saveHandled() {
        if (handledFile == null || !handledDirty) return;
        File abs = handledFile.getAbsoluteFile();
        File tmp = new File(abs.getParentFile(), abs.getName() + ".tmp");
        try {
            StringBuilder sb = new StringBuilder();
            for (long id : handled) sb.append(id).append('\n');
            Files.writeString(tmp.toPath(), sb.toString(), StandardCharsets.UTF_8);
            try {
                Files.move(tmp.toPath(), abs.toPath(), StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
            } catch (AtomicMoveNotSupportedException ex) {
                Files.move(tmp.toPath(), abs.toPath(), StandardCopyOption.REPLACE_EXISTING);
            }
            handledDirty = false;
        } catch (IOException ex) {
            try { Files.deleteIfExists(tmp.toPath()); } catch (IOException ignored) {}
            getLogger().warning("保存已处理事件记录失败，重启后可能重复处理未确认的事件：" + ex.getMessage());
        }
    }

    /** 主线程：把刚处理完的 id 立即确认给网页，不用等下一轮 sync；失败放回 acks，由下一轮 sync 重发 */
    private void flushAcks() {
        if (api == null || acks.isEmpty()) return;
        if (ackFlushInFlight) {
            ackFlushAgain = true;
            return;
        }
        ackFlushInFlight = true;
        ackFlushAgain = false;
        List<Long> sending = new ArrayList<>(acks);
        acks.clear();
        ackInFlight = sending;
        api.post("/api/server/ack", Map.of("acks", sending)).whenComplete((r, err) ->
                runMain(() -> {
                    ackFlushInFlight = false;
                    ackInFlight = null;
                    if (err != null || r == null || r.has("error")) {
                        Set<Long> back = new LinkedHashSet<>(sending);
                        back.addAll(acks);
                        acks.clear();
                        acks.addAll(back);
                        ackFlushAgain = false; // 等下一轮 sync 再试，网页不可用时不死循环重试
                    } else if (ackFlushAgain && !acks.isEmpty()) {
                        flushAcks();
                    }
                }));
    }

    /** 关服前在主线程同步把未确认的事件 id 发出去（最多等 1.5 秒，不拖慢关服） */
    private void flushAcksSync() {
        if (api == null) return;
        Set<Long> sending = new LinkedHashSet<>();
        if (ackInFlight != null) sending.addAll(ackInFlight);
        sending.addAll(acks);
        acks.clear();
        ackInFlight = null;
        if (sending.isEmpty()) return;
        try {
            JsonObject r = api.post("/api/server/ack", Map.of("acks", new ArrayList<>(sending))).get(1500, TimeUnit.MILLISECONDS);
            if (r == null || r.has("error"))
                getLogger().warning("关服前确认网页事件失败（" + sending.size() + " 条），下次开服会补确认并跳过重复事件");
        } catch (InterruptedException ex) {
            Thread.currentThread().interrupt();
            getLogger().warning("关服前确认网页事件被中断（" + sending.size() + " 条），下次开服会补确认并跳过重复事件");
        } catch (Exception ex) {
            getLogger().warning("关服前确认网页事件超时（" + sending.size() + " 条），下次开服会补确认并跳过重复事件");
        }
    }

    /** 返回 true 表示处理完了，可以确认；玩家不在线的就留到上线。id 只用于日志 */
    private boolean handleEvent(long id, String type, UUID uuid, Player p, JsonObject d) {
        switch (type) {
            case "pwconfirm" -> { // 有人在网页上用这个游戏 ID 注册 / 重设密码
                if (p == null) return true;
                String t = d.get("token").getAsString();
                msg(p, Component.text("有人在网页上用你的游戏 ID 注册或重设密码。", NamedTextColor.YELLOW)
                        .append(Component.text("[是我，确认]", NamedTextColor.GREEN, net.kyori.adventure.text.format.TextDecoration.BOLD)
                                .clickEvent(ClickEvent.runCommand("/web confirm " + t)))
                        .append(Component.text("  不是你就别点，5 分钟后自动作废", NamedTextColor.GRAY)));
                p.playSound(p.getLocation(), Sound.BLOCK_NOTE_BLOCK_PLING, 1f, 1.4f);
                return true;
            }
            case "give" -> {
                if (p == null) return false;
                JsonElement itemEl = d.get("item"), amtEl = d.get("amount");
                String item = itemEl != null && itemEl.isJsonPrimitive() ? itemEl.getAsString() : null;
                int amount = amtEl != null && amtEl.isJsonPrimitive() && amtEl.getAsJsonPrimitive().isNumber() ? amtEl.getAsInt() : 0;
                String name = d.has("name") && d.get("name").isJsonPrimitive() ? d.get("name").getAsString() : String.valueOf(item);
                if (amount <= 0 || parseGive(item) == null) {
                    // 永久性配置错误（网页商店物品 ID/附魔写错）：重试多少次都不会成功，确认掉避免每 5 秒死循环；
                    // 玩家没收到货，日志带事件 id 和物品，管理员核对配置后补发。
                    getLogger().warning("事件 #" + id + " 商城发货失败：物品配置无效（玩家 " + p.getName() + "，item=" + item
                            + "，amount=" + amount + "），已跳过不再重试，请管理员补发");
                    msg(p, "&c商城发货失败：物品配置有误，已记录，请联系管理员补发");
                    return true;
                }
                // 一次超过 36 格时背包本来就不可能全放下：直接发，放不下的自然掉在脚下，不能永远卡着
                boolean overflow = giveSlots(item, amount) > 36;
                if (!overflow && !canFit(p, item, amount)) { // 背包放不下：先不发，空出位置后自动补发（可恢复）
                    long now = System.currentTimeMillis();
                    if (now - fullWarned.getOrDefault(uuid, 0L) > 60000) {
                        fullWarned.put(uuid, now);
                        msg(p, "&e背包满了，「" + name + " ×" + amount + "」先帮你存着，空出位置后几秒内自动送到");
                    }
                    return false;
                }
                if (!give(p, item, amount)) {
                    getLogger().warning("事件 #" + id + " 商城发货失败：物品无效（玩家 " + p.getName() + "，item=" + item
                            + "，amount=" + amount + "），已跳过不再重试，请管理员补发");
                    msg(p, "&c商城发货失败：物品配置有误，已记录，请联系管理员补发");
                    return true;
                }
                msg(p, "&a商城到货：&f" + name + " ×" + amount);
                p.playSound(p.getLocation(), Sound.ENTITY_ITEM_PICKUP, 1f, 1f);
                return true;
            }
            case "levelup" -> {
                if (p == null) return false;
                String group = d.has("group") && d.get("group").isJsonPrimitive() ? d.get("group").getAsString() : null;
                if (group == null || group.isBlank()) {
                    getLogger().warning("事件 #" + id + " 升级奖励缺少 group（玩家 " + p.getName() + "），已跳过");
                    return true;
                }
                cmd("lp user " + uuid + " parent set " + group);
                JsonElement itemsEl = d.get("items");
                JsonArray items = itemsEl != null && itemsEl.isJsonArray() ? itemsEl.getAsJsonArray() : new JsonArray();
                for (JsonElement it : items) {
                    try {
                        JsonArray a = it.getAsJsonArray();
                        String item = a.get(0).getAsString();
                        int amount = a.get(1).getAsInt();
                        if (!give(p, item, amount)) // 坏的奖励物品只跳过这一件，不整条重试（升级本身不能重复执行）
                            getLogger().warning("事件 #" + id + " 升级奖励物品无效（玩家 " + p.getName() + "，item=" + item
                                    + "，amount=" + amount + "），已跳过该物品，请管理员核对配置并补发");
                    } catch (RuntimeException ex) {
                        getLogger().warning("事件 #" + id + " 升级奖励物品格式不对（玩家 " + p.getName() + "），已跳过：" + it);
                    }
                }
                String color = d.get("color").getAsString();
                String name = d.get("name").getAsString();
                Bukkit.broadcast(PREFIX.append(LEGACY.deserialize("&f" + p.getName() + " 升到了 " + color + "Lv." + d.get("level").getAsInt() + " " + name)));
                p.showTitle(Title.title(LEGACY.deserialize(color + name), LEGACY.deserialize("&7升级 · " + d.get("reward").getAsString()),
                        Title.Times.times(Duration.ofMillis(300), Duration.ofSeconds(3), Duration.ofMillis(800))));
                msg(p, "&e升级奖励：" + d.get("reward").getAsString() + "，另得 " + d.get("coins").getAsInt() + " 金币");
                p.playSound(p.getLocation(), Sound.UI_TOAST_CHALLENGE_COMPLETE, 1f, 1f);
                firework(p.getLocation());
                return true;
            }
            case "setlevel" -> {
                cmd("lp user " + uuid + " parent set " + d.get("group").getAsString());
                if (p != null) msg(p, "&7管理员把你的等级调整为「" + d.get("name").getAsString() + "」");
                return true;
            }
            case "claim" -> {
                // 领地格统一由 syncClaim 按当前等级对账，不再直接信任事件里的旧数值
                if (p != null) syncClaim(p);
                return true;
            }
            case "fly" -> {
                if (p == null) return false;
                boolean global = "global".equals(d.get("kind").getAsString());
                cmd("lp user " + uuid + " permission settemp " + (global ? "essentials.fly" : "jianghu.fly.claim") + " true 1h accumulate");
                msg(p, global ? "&b全图飞行券已生效 1 小时，输入 &f/fly &b起飞" : "&b领地飞行券已生效 1 小时，在自己的领地里双击空格起飞");
                return true;
            }
            case "title" -> {
                String text = d.get("text").getAsString();
                cmd("lp user " + uuid + " meta removesuffix 50");
                if (!text.isBlank()) cmd("lp user " + uuid + " meta setsuffix 50 \" &7「" + text + "」\"");
                if (p != null) msg(p, text.isBlank() ? "&7称号已清除" : "&a称号已设置为「" + text + "」");
                return true;
            }
            case "focus" -> {
                // 玩家不在线也要记下今日番茄（被每日复活踢出后在网页专注的情况）
                int left = revives == null ? 0 : revives.onFocus(uuid, p != null ? p.getName() : null, d);
                if (p != null) {
                    msg(p, focusEventText(d, left, revives != null));
                    p.playSound(p.getLocation(), Sound.ENTITY_PLAYER_LEVELUP, 0.7f, 1.4f);
                }
                return true;
            }
            default -> {
                return true;
            }
        }
    }

    private final Map<UUID, Long> fullWarned = new ConcurrentHashMap<>();

    record GiveSpec(Material material, org.bukkit.enchantments.Enchantment enchant, int level) {
    }

    /** 解析发货物品 ID；未知物品/附魔、格式不对、等级超范围都返回 null */
    static GiveSpec parseGive(String id) {
        if (id == null || id.isBlank()) return null;
        if (MoonItems.DEFS.containsKey(id)) { // 自写道具（比如商店卖的 build_wand）
            MoonItems.Def def = MoonItems.DEFS.get(id);
            return new GiveSpec(def.mat(), null, 0);
        }
        if (id.startsWith("book:")) { // 附魔书 book:<附魔>:<等级>
            String[] b = id.split(":", -1);
            if (b.length != 3 || b[1].isEmpty() || b[2].isEmpty()) return null;
            try {
                int level = Integer.parseInt(b[2]);
                if (level <= 0) return null;
                org.bukkit.enchantments.Enchantment en = org.bukkit.Registry.ENCHANTMENT.get(NamespacedKey.minecraft(b[1]));
                if (en == null || level > en.getMaxLevel()) return null;
                return new GiveSpec(Material.ENCHANTED_BOOK, en, level);
            } catch (RuntimeException ex) { // 附魔名不合法时 NamespacedKey/Registry 会抛异常
                return null;
            }
        }
        try {
            Material m = Material.matchMaterial(id);
            if (m == null || !m.isItem()) return null;
            return new GiveSpec(m, null, 0);
        } catch (RuntimeException ex) {
            return null;
        }
    }

    /** 背包能不能整份放下（在副本里试放）；未知物品/数量不对返回 false */
    boolean canFit(Player p, String id, int amount) {
        if (amount <= 0) return false;
        List<ItemStack> stacks = new ArrayList<>();
        if (MoonItems.DEFS.containsKey(id)) {
            int stack = Math.max(1, MoonItems.DEFS.get(id).stack());
            for (int left = amount; left > 0; left -= stack) stacks.add(moonItems.create(id, Math.min(stack, left)));
        } else {
            GiveSpec spec = parseGive(id);
            if (spec == null) return false;
            if (spec.enchant() != null) for (int i = 0; i < amount; i++) stacks.add(new ItemStack(Material.ENCHANTED_BOOK));
            else {
                Material m = spec.material();
                for (int left = amount; left > 0; left -= m.getMaxStackSize()) stacks.add(new ItemStack(m, Math.min(m.getMaxStackSize(), left)));
            }
        }
        org.bukkit.inventory.Inventory test = Bukkit.createInventory(null, 36);
        ItemStack[] cur = p.getInventory().getStorageContents();
        for (int i = 0; i < Math.min(36, cur.length); i++) if (cur[i] != null) test.setItem(i, cur[i].clone());
        return test.addItem(stacks.toArray(new ItemStack[0])).isEmpty();
    }

    /** 这批物品要占几格；物品 ID/数量无效返回 -1 */
    int giveSlots(String id, int amount) {
        if (amount <= 0) return -1;
        if (MoonItems.DEFS.containsKey(id)) {
            int stack = Math.max(1, MoonItems.DEFS.get(id).stack());
            return (amount + stack - 1) / stack;
        }
        GiveSpec spec = parseGive(id);
        if (spec == null) return -1;
        if (spec.enchant() != null) return amount; // 附魔书不堆叠
        int stack = Math.max(1, spec.material().getMaxStackSize());
        return (amount + stack - 1) / stack;
    }

    /** 发货；物品 ID 无效/数量不对返回 false（不产生任何物品） */
    boolean give(Player p, String id, int amount) {
        if (amount <= 0) return false;
        GiveSpec spec = parseGive(id);
        if (spec == null) {
            getLogger().warning("未知物品 " + id);
            return false;
        }
        if (spec.enchant() != null) { // 附魔书
            for (int i = 0; i < amount; i++) {
                ItemStack book = new ItemStack(Material.ENCHANTED_BOOK);
                org.bukkit.inventory.meta.EnchantmentStorageMeta meta = (org.bukkit.inventory.meta.EnchantmentStorageMeta) book.getItemMeta();
                if (meta == null) return false;
                meta.addStoredEnchant(spec.enchant(), spec.level(), true);
                book.setItemMeta(meta);
                for (ItemStack left : p.getInventory().addItem(book).values()) p.getWorld().dropItemNaturally(p.getLocation(), left);
            }
            return true;
        }
        if (MoonItems.DEFS.containsKey(id)) {
            if (moonItems == null) return false;
            moonItems.give(p, id, amount);
            return true;
        }
        Material m = spec.material();
        int max = m.getMaxStackSize();
        while (amount > 0) {
            int n = Math.min(max, amount);
            amount -= n;
            for (ItemStack left : p.getInventory().addItem(new ItemStack(m, n)).values())
                p.getWorld().dropItemNaturally(p.getLocation(), left);
        }
        return true;
    }

    private void firework(Location loc) {
        Firework fw = loc.getWorld().spawn(loc, Firework.class);
        FireworkMeta fm = fw.getFireworkMeta();
        fm.addEffect(FireworkEffect.builder().with(FireworkEffect.Type.BALL_LARGE).withColor(Color.ORANGE, Color.YELLOW).withFade(Color.WHITE).trail(true).build());
        fm.setPower(1);
        fw.setFireworkMeta(fm);
        fw.setSilent(false);
    }

    /** 主菜单在线摘要：在线人数和专注中人数都含自己（与在线玩家页「不含自己」不同） */
    String onlineSummary(long now) {
        int online = 0, focusing = 0;
        for (Player p : Bukkit.getOnlinePlayers()) {
            online++;
            if (focusRemainingMinutes(cache.get(p.getUniqueId()), now) > 0) focusing++;
        }
        return "在线 " + online + " 人 · 专注中 " + focusing + " 人";
    }

    // ---------- 专注进度条：网页或游戏里开的番茄都会显示 ----------
    private void tickBars() {
        long now = System.currentTimeMillis();
        long tpKeep = 60000L + (long) Math.max(0, getConfig().getDouble("teleport-cooldown", 10)) * 1000;
        lastTp.values().removeIf(t -> now - t > tpKeep);
        pendingCmdTp.values().removeIf(t -> t < now);
        pendingPluginTp.values().removeIf(t -> t < now);
        for (Player p : Bukkit.getOnlinePlayers()) {
            JsonObject c = cache.get(p.getUniqueId());
            long end = runningEnd(c);
            BossBar bar = bars.get(p.getUniqueId());
            if (end <= 0) {
                finishing.remove(p.getUniqueId());
                finishRetryAt.remove(p.getUniqueId());
                if (bar != null) {
                    p.hideBossBar(bar);
                    bars.remove(p.getUniqueId());
                }
                continue;
            }
            long left = Math.max(0, end - now);
            String label = focusLabel(c);
            String t = label.isEmpty()
                    ? String.format(Locale.ROOT, "专注中 · 还剩 %02d:%02d", left / 60000, (left % 60000) / 1000)
                    : String.format(Locale.ROOT, "专注中 · %s · 还剩 %02d:%02d", label, left / 60000, (left % 60000) / 1000);
            if (bar == null) {
                bar = BossBar.bossBar(Component.text(t), 1f, BossBar.Color.YELLOW, BossBar.Overlay.PROGRESS);
                bars.put(p.getUniqueId(), bar);
                p.showBossBar(bar);
            }
            bar.name(Component.text(t, NamedTextColor.GOLD));
            long total = c.has("running_total") ? Math.max(1, c.get("running_total").getAsLong()) : 25 * 60000L;
            bar.progress(Math.max(0f, Math.min(1f, left / (float) total)));
            Long sentEnd = finishing.get(p.getUniqueId());
            if (left == 0 && (sentEnd == null || sentEnd != end)) {
                Long retryAt = finishRetryAt.get(p.getUniqueId());
                if (retryAt == null || retryAt <= now) sendFocusFinish(p, end);
            }
        }
    }

    /** 番茄到点，通知网页结算；同一个结束时间不重复发（失败按退避重试，不会每秒狂发） */
    private void sendFocusFinish(Player p, long end) {
        UUID u = p.getUniqueId();
        try {
            api.post("/api/server/focus", Map.of("uuid", u.toString(), "name", p.getName(), "action", "finish"))
                    .whenComplete((r, e) -> runMain(() -> focusFinishResult(u, end, r, e)));
        } catch (RuntimeException ex) {
            finishRetryAt.put(u, System.currentTimeMillis() + 5000);
        }
    }

    private void focusFinishResult(UUID u, long end, JsonObject r, Throwable e) {
        if (Bukkit.getPlayer(u) == null) return; // 已下线：别往清理过的记录里再写
        if (runningEnd(cache.get(u)) != end) return; // 同步已经刷新（结束/新开了一轮），这轮不用再管
        long now = System.currentTimeMillis();
        if (e != null || r == null) {
            finishRetryAt.put(u, now + (e != null && Api.notSent(e) ? 5000 : 10000));
            return;
        }
        if (!r.has("error")) {
            finishing.put(u, end); // 已受理：等同步把 running 清掉，期间不再重发
            finishRetryAt.remove(u);
            return;
        }
        int st = r.has("_status") && r.get("_status").isJsonPrimitive() ? r.get("_status").getAsInt() : 0;
        if (r.has("_not_json") || st <= 0 || st >= 500) {
            finishRetryAt.put(u, now + 10000);
            return;
        }
        String err = r.get("error").isJsonPrimitive() ? r.get("error").getAsString() : "";
        if (err.contains("还没到时间")) { // 本地时钟比网页快：按网页说的等待时间再试
            long wait = r.has("wait") && r.get("wait").isJsonPrimitive() ? r.get("wait").getAsLong() : 5000;
            finishRetryAt.put(u, now + Math.max(1000, Math.min(wait + 500, 60_000)));
            return;
        }
        // 其他业务错误（比如网页上已经没有进行中的番茄）：这轮标记已处理，等同步刷新后再说
        finishing.put(u, end);
    }

    // ---------- 飞行：领地飞行只在自己领地；券到期自动落地 ----------
    private final Map<UUID, Long> claimGrace = new HashMap<>();
    private java.lang.reflect.Method gpGetClaimAt, gpOwner, gpClaimLesser, gpClaimGreater, gpClaimId, gpGetClaims, gpRemaining;
    private Object gpStore;
    private boolean gpTried;

    record HomeInfo(String name, Location location) {}
    record ClaimInfo(String world, String worldKey, int centerX, int centerZ, int width, int length, int area, boolean sub, long id, String name) {}
    record ClaimOverview(int remaining, List<ClaimInfo> claims) {}

    private boolean gpReady() {
        if (gpTried) return gpStore != null;
        gpTried = true;
        try {
            Class<?> gp = Class.forName("me.ryanhamshire.GriefPrevention.GriefPrevention");
            Class<?> claim = Class.forName("me.ryanhamshire.GriefPrevention.Claim");
            Object inst = gp.getField("instance").get(null);
            gpStore = gp.getField("dataStore").get(inst);
            gpGetClaimAt = gpStore.getClass().getMethod("getClaimAt", Location.class, boolean.class, claim);
            gpOwner = claim.getMethod("getOwnerID");
            gpClaimLesser = claim.getMethod("getLesserBoundaryCorner");
            gpClaimGreater = claim.getMethod("getGreaterBoundaryCorner");
            gpClaimId = claim.getMethod("getID");
            Class<?> pd = Class.forName("me.ryanhamshire.GriefPrevention.PlayerData");
            gpGetClaims = pd.getMethod("getClaims");
            gpRemaining = pd.getMethod("getRemainingClaimBlocks");
            return true;
        } catch (Throwable t) {
            getLogger().warning("读取领地失败：" + t);
            gpStore = null;
            return false;
        }
    }

    private Object gpClaimAtRaw(Player p) {
        if (!gpReady()) return null;
        try {
            return gpGetClaimAt.invoke(gpStore, p.getLocation(), true, null);
        } catch (Throwable t) {
            getLogger().warning("读取领地失败：" + t);
            return null;
        }
    }

    private Object gpPlayerData(Player p) {
        if (!gpReady()) return null;
        try {
            return gpStore.getClass().getMethod("getPlayerData", UUID.class).invoke(gpStore, p.getUniqueId());
        } catch (Throwable t) {
            return null;
        }
    }

    /** 脚下是不是自己的领地（GriefPrevention，用反射免得编译依赖） */
    boolean inOwnClaim(Player p) {
        Object c = gpClaimAtRaw(p);
        if (c == null) return false;
        try {
            return p.getUniqueId().equals(gpOwner.invoke(c));
        } catch (Throwable t) {
            return false;
        }
    }

    static String worldLabel(World w) {
        if (w == null) return "";
        return switch (w.getName()) {
            case "world" -> "主世界";
            case "world_nether" -> "下界";
            case "world_the_end" -> "末地";
            case "world_twilight" -> "暮色世界";
            default -> w.getName();
        };
    }

    static String locText(Location l) {
        if (l == null) return "位置未知";
        return worldLabel(l.getWorld()) + " " + l.getBlockX() + ", " + l.getBlockY() + ", " + l.getBlockZ();
    }

    private int claimCount(Player p) {
        Object pd = gpPlayerData(p);
        if (pd == null) return -1;
        try {
            return ((Collection<?>) gpGetClaims.invoke(pd)).size();
        } catch (Throwable t) {
            return -1;
        }
    }

    ClaimOverview claimOverview(Player p) {
        Object pd = gpPlayerData(p);
        if (pd == null) return new ClaimOverview(-1, List.of());
        int remaining = -1;
        try {
            remaining = (int) gpRemaining.invoke(pd);
        } catch (Throwable ignored) {}
        List<ClaimInfo> list = new ArrayList<>();
        try {
            for (Object c : (Collection<?>) gpGetClaims.invoke(pd)) addClaimInfo(c, list, false);
        } catch (Throwable t) {
            getLogger().warning("读取领地列表失败：" + t);
        }
        return new ClaimOverview(remaining, list);
    }

    private void addClaimInfo(Object c, List<ClaimInfo> list, boolean sub) throws Exception {
        Location lo = (Location) gpClaimLesser.invoke(c);
        Location hi = (Location) gpClaimGreater.invoke(c);
        int width = Math.max(1, hi.getBlockX() - lo.getBlockX() + 1);
        int length = Math.max(1, hi.getBlockZ() - lo.getBlockZ() + 1);
        World w = lo.getWorld();
        long id = -1;
        try {
            Object v = gpClaimId.invoke(c);
            if (v instanceof Number n) id = n.longValue();
        } catch (Throwable ignored) {}
        list.add(new ClaimInfo(worldLabel(w), w == null ? "" : w.getName(),
                lo.getBlockX() + width / 2, lo.getBlockZ() + length / 2, width, length, width * length, sub,
                id, id >= 0 ? claimNames().get(id) : null));
        Object kids = c.getClass().getField("children").get(c);
        if (kids instanceof Collection<?> cs) for (Object k : cs) addClaimInfo(k, list, true);
    }

    private Map<Long, String> claimNames;
    private Map<Long, String> claimNames() {
        if (claimNames == null) {
            claimNames = new HashMap<>();
            try {
                YamlConfiguration y = YamlConfiguration.loadConfiguration(new File(getDataFolder(), "claim-names.yml"));
                for (String k : y.getKeys(false)) {
                    String v = y.getString(k);
                    if (v != null && !v.isBlank()) claimNames.put(Long.parseLong(k), v);
                }
            } catch (Throwable t) {
                getLogger().warning("读取领地名字失败：" + t);
            }
        }
        return claimNames;
    }

    private void saveClaimNames() {
        try {
            YamlConfiguration y = new YamlConfiguration();
            for (Map.Entry<Long, String> e : claimNames().entrySet()) y.set(String.valueOf(e.getKey()), e.getValue());
            y.save(new File(getDataFolder(), "claim-names.yml"));
        } catch (Throwable t) {
            getLogger().warning("保存领地名字失败：" + t);
        }
    }

    private Object findClaim(Player p, long id) {
        if (id < 0) return null;
        Object pd = gpPlayerData(p);
        if (pd == null) return null;
        try {
            for (Object c : (Collection<?>) gpGetClaims.invoke(pd)) {
                Object got = findClaim(c, id);
                if (got != null) return got;
            }
        } catch (Throwable ignored) {
        }
        return null;
    }

    private Object findClaim(Object c, long id) throws Exception {
        Object v = gpClaimId.invoke(c);
        if (v instanceof Number n && n.longValue() == id) return c;
        Object kids = c.getClass().getField("children").get(c);
        if (kids instanceof Collection<?> cs) for (Object k : cs) {
            Object got = findClaim(k, id);
            if (got != null) return got;
        }
        return null;
    }

    private void addClaimIds(Object c, List<Long> ids) throws Exception {
        Object v = gpClaimId.invoke(c);
        if (v instanceof Number n) ids.add(n.longValue());
        Object kids = c.getClass().getField("children").get(c);
        if (kids instanceof Collection<?> cs) for (Object k : cs) addClaimIds(k, ids);
    }

    private void collectClaimIds(Player p, List<Long> ids) {
        Object pd = gpPlayerData(p);
        if (pd == null) return;
        try {
            for (Object c : (Collection<?>) gpGetClaims.invoke(pd)) addClaimIds(c, ids);
        } catch (Throwable ignored) {
        }
    }

    private void forgetClaimIds(List<Long> ids) {
        boolean changed = false;
        for (Long id : ids) changed |= claimNames().remove(id) != null;
        if (changed) saveClaimNames();
    }

    /** 菜单给领地名：只会改自己名下的领地，名字存在 plugins/MiniWorld/claim-names.yml（按 GP 领地 id 存） */
    String renameClaim(Player p, long id, String raw) {
        if (Bukkit.getPluginManager().getPlugin("GriefPrevention") == null) return "没有安装领地插件";
        if (findClaim(p, id) == null) return "这块领地已经不在了";
        String name = cleanName(raw);
        if (name == null) return "新名字不能为空";
        if (name.length() > 16) return "新名字最多 16 个字";
        for (int i = 0; i < name.length(); i++) {
            char c = name.charAt(i);
            if (c == '§' || Character.isISOControl(c)) return "新名字里有不能用的字符";
        }
        claimNames().put(id, name);
        saveClaimNames();
        return "已把这块领地改名为「" + name + "」";
    }

    private static String cleanName(String raw) {
        if (raw == null) return null;
        String n = raw.trim();
        return n.isEmpty() ? null : n;
    }

    String claimStatus(Player p) {
        if (Bukkit.getPluginManager().getPlugin("GriefPrevention") == null) return "没有安装领地插件";
        Object c = gpClaimAtRaw(p);
        if (c == null) return "脚下不是领地";
        try {
            return p.getUniqueId().equals(gpOwner.invoke(c)) ? "脚下是你的领地" : "脚下是别人的领地";
        } catch (Throwable t) {
            return "";
        }
    }

    /** 菜单放弃领地：和聊天栏命令一样有二次确认；返回结果提示，null 表示成功走命令提示 */
    String abandonClaim(Player p, boolean all) {
        if (Bukkit.getPluginManager().getPlugin("GriefPrevention") == null) return "没有安装领地插件";
        if (all) {
            int before = claimCount(p);
            if (before == 0) return "你还没有领地";
            List<Long> ids = new ArrayList<>();
            collectClaimIds(p, ids);
            p.performCommand("abandonallclaims confirm");
            int after = claimCount(p);
            if (after == 0) forgetClaimIds(ids);
            return after < 0 ? null : (after == 0 ? "已放弃全部领地" : "放弃失败，请稍后再试");
        }
        Object at = gpClaimAtRaw(p);
        if (at == null) return "脚下不是领地";
        try {
            if (!p.getUniqueId().equals(gpOwner.invoke(at))) return "脚下不是你的领地";
            Object children = at.getClass().getField("children").get(at);
            // 站在子领地里时 GP 的 abandontoplevelclaim 仍只删脚下这块（连同它下面的子领地），不会删父领地
            boolean hasChildren = children instanceof Collection<?> cs && !cs.isEmpty();
            List<Long> ids = new ArrayList<>();
            addClaimIds(at, ids);
            p.performCommand(hasChildren ? "abandontoplevelclaim" : "abandonclaim");
            boolean gone = gpClaimAtRaw(p) != at;
            if (gone) forgetClaimIds(ids);
            return gone ? "已放弃脚下的领地" : "放弃失败，请稍后再试";
        } catch (Throwable t) {
            getLogger().warning("放弃领地失败：" + t);
            return "放弃领地失败，请到聊天栏输入 /abandonclaim";
        }
    }

    /** 菜单信任/取消信任：只作用于脚下自己的领地，避免站在外面时 GP 把权限改到所有领地 */
    String trustAtFoot(Player p, String target, boolean grant) {
        if (Bukkit.getPluginManager().getPlugin("GriefPrevention") == null) return "没有安装领地插件";
        if (!inOwnClaim(p)) return "先站到自己的领地里面，再" + (grant ? "信任" : "取消信任")
                + "（菜单只作用于脚下这块领地；站在外面直接输入命令会影响所有领地）";
        if (!p.performCommand((grant ? "trust " : "untrust ") + target)) return "执行失败，请到聊天栏输入命令";
        return null;
    }

    private void land(Player p, String why) {
        boolean wasFlying = p.isFlying();
        p.setFlying(false);
        p.setAllowFlight(false);
        if (wasFlying) {
            p.addPotionEffect(new PotionEffect(PotionEffectType.SLOW_FALLING, 20 * 20, 0));
            msg(p, why);
        }
    }

    private void flyGuard() {
        long now = System.currentTimeMillis();
        for (Player p : Bukkit.getOnlinePlayers()) {
            if (p.getGameMode() == GameMode.CREATIVE || p.getGameMode() == GameMode.SPECTATOR) continue;
            if (p.hasPermission("essentials.fly")) { claimGrace.remove(p.getUniqueId()); continue; } // 全图飞行，交给 /fly
            if (p.hasPermission("jianghu.fly.claim")) {
                if (inOwnClaim(p)) {
                    claimGrace.remove(p.getUniqueId());
                    if (!p.getAllowFlight()) {
                        moonPowers.releaseDoubleJump(p);
                        p.setAllowFlight(true);
                        p.sendActionBar(Component.text("在自己领地里，双击空格可以飞", NamedTextColor.AQUA));
                    }
                } else if (p.getAllowFlight() && !moonPowers.doubleJump(p)) {
                    Long g = claimGrace.get(p.getUniqueId());
                    if (g == null) {
                        claimGrace.put(p.getUniqueId(), now + 3000);
                        if (p.isFlying()) msg(p, "&e离开了自己的领地，3 秒后停止飞行");
                    } else if (now >= g) {
                        claimGrace.remove(p.getUniqueId());
                        land(p, "&7已离开领地，飞行关闭（加了缓降）");
                    }
                }
                continue;
            }
            claimGrace.remove(p.getUniqueId());
            if (p.isOp() || !p.getAllowFlight() || moonPowers.doubleJump(p)) continue; // 浮空护腿的二段跳不算飞
            land(p, "&7飞行券到期，已为你加上缓降");
        }
    }

    // ---------- 粒子尾迹 ----------
    private void trails() {
        for (Player p : Bukkit.getOnlinePlayers()) {
            UUID id = p.getUniqueId();
            boolean advanced = p.hasPermission("jianghu.trail.advanced");
            // 没权限/没开尾迹的玩家不用每 5 tick 复制坐标、算距离；大多数人属于这种情况
            if (!advanced && !p.hasPermission("jianghu.trail.basic")) { lastLoc.remove(id); continue; }
            if (!trailOn(p) || p.isInvisible() || p.getGameMode() == GameMode.SPECTATOR) { lastLoc.remove(id); continue; }
            Location now = p.getLocation();
            Location before = lastLoc.put(id, now);
            if (before == null || before.getWorld() != now.getWorld() || before.distanceSquared(now) < 0.01) continue;
            Location at = now.clone().add(0, 0.1, 0);
            if (advanced) {
                p.getWorld().spawnParticle(Particle.CHERRY_LEAVES, at, 3, 0.25, 0.1, 0.25, 0);
                p.getWorld().spawnParticle(Particle.ENCHANT, at.clone().add(0, 1, 0), 6, 0.3, 0.4, 0.3, 0.5);
            } else {
                p.getWorld().spawnParticle(Particle.HAPPY_VILLAGER, at, 2, 0.2, 0.05, 0.2, 0);
            }
        }
    }

    boolean trailOn(Player p) {
        return p.getPersistentDataContainer().getOrDefault(trailKey, PersistentDataType.BYTE, (byte) 0).equals((byte) 1);
    }

    // ---------- 传送冷却 ----------
    @EventHandler(priority = EventPriority.LOW, ignoreCancelled = true)
    public void onCommand(PlayerCommandPreprocessEvent e) {
        String cmd = e.getMessage().substring(1);
        if (!unlocked(e.getPlayer(), cmd)) {
            e.setCancelled(true);
            return;
        }
        String why = riskyCommand(e.getPlayer(), cmd);
        if (why != null) { // 敏感命令：先在聊天栏确认
            e.setCancelled(true);
            askConfirm(e.getPlayer(), why, cmd);
            return;
        }
        if (!paidGate(e.getPlayer(), cmd) || !tpGate(e.getPlayer(), cmd)) e.setCancelled(true);
    }

    // ---------- 敏感操作二次确认（打字命令走聊天确认，菜单按钮各自确认） ----------
    private final Map<UUID, String[]> pendingConfirm = new HashMap<>();

    private static int homeIndex(String name) {
        String l = name.toLowerCase(Locale.ROOT);
        if (l.equals("home")) return 1;
        if (l.startsWith("home")) {
            try { return Integer.parseInt(l.substring(4)); } catch (NumberFormatException ignored) {}
        }
        return Integer.MAX_VALUE;
    }

    /** 玩家的所有家（Essentials），按 home1、home2……排序 */
    List<HomeInfo> homes(Player p) {
        List<HomeInfo> out = new ArrayList<>();
        try {
            Plugin ess = Bukkit.getPluginManager().getPlugin("Essentials");
            if (ess == null) return out;
            Object user = ess.getClass().getMethod("getUser", Player.class).invoke(ess, p);
            for (Object n : (List<?>) user.getClass().getMethod("getHomes").invoke(user)) {
                String name = n.toString();
                Location loc = null;
                try { loc = (Location) user.getClass().getMethod("getHome", String.class).invoke(user, name); } catch (Throwable ignored) {}
                out.add(new HomeInfo(name, loc));
            }
            out.sort((a, b) -> {
                int ia = homeIndex(a.name), ib = homeIndex(b.name);
                return ia != ib ? Integer.compare(ia, ib) : a.name.compareToIgnoreCase(b.name);
            });
        } catch (Throwable ignored) {
        }
        return out;
    }

    List<String> homeNames(Player p) {
        List<String> out = new ArrayList<>();
        for (HomeInfo h : homes(p)) out.add(h.name.toLowerCase(Locale.ROOT));
        return out;
    }

    /** 和 Essentials 一致的家数量上限；-1 表示不限（essentials.sethome.multiple.unlimited） */
    int maxHomes(Player p) {
        try {
            Plugin ess = Bukkit.getPluginManager().getPlugin("Essentials");
            if (ess != null) {
                Object user = ess.getClass().getMethod("getUser", Player.class).invoke(ess, p);
                Object settings = ess.getClass().getMethod("getSettings").invoke(ess);
                for (java.lang.reflect.Method m : settings.getClass().getMethods()) {
                    if (m.getName().equals("getHomeLimit") && m.getParameterCount() == 1
                            && m.getParameterTypes()[0].isInstance(user)) {
                        int limit = (Integer) m.invoke(settings, user);
                        if (limit > 0) return p.hasPermission("essentials.sethome.multiple.unlimited") ? -1 : limit;
                        break;
                    }
                }
            }
        } catch (Throwable ignored) {
        }
        if (p.hasPermission("essentials.sethome.multiple.unlimited")) return -1;
        int max = 1;
        for (int n = 2; n <= 20; n++) {
            if (p.hasPermission("essentials.sethome.multiple.home" + n)) max = Math.max(max, n);
        }
        return max;
    }

    /** 下一个没用过的家名：优先 home、home2……，都有就叫 home<数量+1> */
    String nextHomeName(Player p) {
        List<String> have = homeNames(p);
        int max = maxHomes(p);
        int limit = max < 0 ? have.size() + 1 : Math.max(max, have.size() + 1);
        for (int n = 1; n <= limit; n++) {
            String name = n == 1 ? "home" : "home" + n;
            if (!have.contains(name)) return name;
        }
        return "home" + Math.max(2, have.size() + 1);
    }

    /** 菜单给家改名：走 Essentials 的 /renamehome，名字先规范成小写英文/数字/下划线（其它字符会被 Essentials 悄悄换成下划线），不能重名、不能是 bed 或纯数字 */
    String renameHome(Player p, String oldName, String rawNew) {
        if (Bukkit.getPluginManager().getPlugin("Essentials") == null) return "没有安装 Essentials";
        if (!p.hasPermission("essentials.renamehome")) return "还没有改家名的权限";
        String old = oldName == null ? "" : oldName.toLowerCase(Locale.ROOT);
        if (!homeNames(p).contains(old)) return "找不到家「" + oldName + "」";
        String name = cleanName(rawNew);
        if (name == null) return "新名字不能为空";
        name = name.toLowerCase(Locale.ROOT);
        if (name.length() > 16) return "新名字最多 16 个字";
        for (int i = 0; i < name.length(); i++) {
            char c = name.charAt(i);
            if (Character.isWhitespace(c) || c == '§' || Character.isISOControl(c)) return "新名字不能有空格或特殊字符";
        }
        // Essentials 的 /renamehome 会把其它字符用 StringUtil.safeString 转成下划线，先拒绝，避免提示失败但实际已改名或覆盖同名家
        if (!name.matches("[a-z0-9_]+")) return "家名只能使用英文、数字和下划线";
        if (name.equals(old)) return "新名字和原来一样";
        if (name.equals("bed")) return "不能用 bed 当名字";
        if (name.matches("\\d+")) return "名字不能全是数字";
        if (homeNames(p).contains(name)) return "已经有一个叫「" + name + "」的家了";
        boolean ok = p.performCommand("renamehome " + old + " " + name);
        if (!ok || !homeNames(p).contains(name)) return "改名失败，请到聊天栏输入 /renamehome " + old + " " + name;
        return "已把家「" + old + "」改名为「" + name + "」";
    }

    /** 命令别名（ehome、essentials:home 等）归一成命令主名（home）；查不到就退回去掉命名空间的原词 */
    static String canonicalLabel(String cmd) {
        String label = cmd.trim().split("\\s+")[0].toLowerCase(Locale.ROOT);
        if (label.contains(":")) label = label.substring(label.indexOf(':') + 1);
        try {
            Command c = Bukkit.getServer().getCommandMap().getCommand(label);
            if (c != null) label = c.getName().toLowerCase(Locale.ROOT);
        } catch (RuntimeException ignored) {
        }
        return label;
    }

    /** 这条命令是否需要确认；需要就返回说明 */
    String riskyCommand(Player p, String cmd) {
        String[] a = cmd.trim().split("\\s+");
        String l = canonicalLabel(a[0]);
        String arg = a.length > 1 ? a[1] : "";
        switch (l) {
            case "sethome", "esethome", "createhome", "ecreatehome" -> {
                String n = arg.isEmpty() ? "home" : arg.toLowerCase(Locale.ROOT);
                return homeNames(p).contains(n) ? "把家「" + n + "」改到脚下（原来的位置会被覆盖）" : "把脚下设成新家「" + n + "」";
            }
            case "delhome", "edelhome", "remhome", "rmhome" -> {
                return "删除家「" + (arg.isEmpty() ? "home" : arg) + "」";
            }
            case "abandonclaim", "abandontoplevelclaim" -> {
                return "放弃脚下这块领地";
            }
            case "abandonallclaims" -> {
                return "放弃你所有的领地";
            }
            case "trust", "containertrust", "accesstrust", "permissiontrust" -> {
                return arg.isEmpty() ? null : "给 " + arg + " 你领地的权限";
            }
            case "untrust" -> {
                return arg.isEmpty() ? null : "取消 " + arg + " 的领地权限";
            }
            case "tpahere", "etpahere" -> {
                return null;
            }
            case "pay", "epay", "kill", "suicide", "esuicide", "clear", "ci", "clearinventory", "eci" -> {
                return "执行 /" + cmd.trim() + "（可能清东西或掉东西）";
            }
            default -> {
                if (p.isOp() && List.of("ban", "kick", "op", "deop", "stop", "restart", "reload", "whitelist", "co", "lp", "luckperms", "difficulty", "gamerule").contains(l))
                    return "执行管理命令 /" + cmd.trim();
                return null;
            }
        }
    }

    void askConfirm(Player p, String what, String cmd) {
        pendingConfirm.put(p.getUniqueId(), new String[]{cmd, String.valueOf(System.currentTimeMillis() + 30000)});
        msg(p, Component.text("确认：" + what + "？ ", NamedTextColor.YELLOW)
                .append(Component.text("[确认]", NamedTextColor.GREEN, net.kyori.adventure.text.format.TextDecoration.BOLD).clickEvent(ClickEvent.runCommand("/jh ok")))
                .append(Component.text("  "))
                .append(Component.text("[取消]", NamedTextColor.GRAY).clickEvent(ClickEvent.runCommand("/jh no"))));
    }

    private void doConfirm(Player p, boolean yes) {
        String[] c = pendingConfirm.remove(p.getUniqueId());
        if (c == null || Long.parseLong(c[1]) < System.currentTimeMillis()) {
            msg(p, "&7没有要确认的操作（30 秒内有效）");
            return;
        }
        if (!yes) {
            msg(p, "&7已取消");
            return;
        }
        String cmd = c[0].trim();
        String[] parts = cmd.split("\\s+");
        if (canonicalLabel(cmd).equals("abandonallclaims")
                && (parts.length < 2 || !parts[1].equalsIgnoreCase("confirm"))) cmd += " confirm"; // 已经确认过了，GriefPrevention 还要再带 confirm
        if (paidGate(p, cmd) && tpGate(p, cmd)) p.performCommand(cmd);
    }

    // ---------- 等级没到的功能：给出「几级解锁」提示，而不是「没有权限」 ----------
    private static final Map<String, String[]> LOCKED = Map.ofEntries(
            Map.entry("bp", new String[]{"simplebackpack.use", "随身背包"}), Map.entry("backpack", new String[]{"simplebackpack.use", "随身背包"}),
            Map.entry("wb", new String[]{"essentials.workbench", "随身工作台"}), Map.entry("workbench", new String[]{"essentials.workbench", "随身工作台"}),
            Map.entry("craft", new String[]{"essentials.workbench", "随身工作台"}), Map.entry("ewb", new String[]{"essentials.workbench", "随身工作台"}),
            Map.entry("ec", new String[]{"essentials.enderchest", "随身末影箱"}), Map.entry("enderchest", new String[]{"essentials.enderchest", "随身末影箱"}),
            Map.entry("echest", new String[]{"essentials.enderchest", "随身末影箱"}), Map.entry("eec", new String[]{"essentials.enderchest", "随身末影箱"}),
            Map.entry("anvil", new String[]{"essentials.anvil", "随身铁砧"}), Map.entry("eanvil", new String[]{"essentials.anvil", "随身铁砧"}),
            Map.entry("back", new String[]{"essentials.back", "返回上个位置"}), Map.entry("eback", new String[]{"essentials.back", "返回上个位置"}),
            Map.entry("repair", new String[]{"essentials.repair", "修理"}), Map.entry("fix", new String[]{"essentials.repair", "修理"}),
            Map.entry("feed", new String[]{"essentials.feed", "吃饱"}), Map.entry("eat", new String[]{"essentials.feed", "吃饱"}),
            Map.entry("heal", new String[]{"essentials.heal", "回血"}),
            Map.entry("sit", new String[]{"GSit.Sit", "坐下"}), Map.entry("gsit", new String[]{"GSit.Sit", "坐下"}),
            Map.entry("lay", new String[]{"GSit.Lay", "躺下"}), Map.entry("glay", new String[]{"GSit.Lay", "躺下"}),
            Map.entry("crawl", new String[]{"GSit.Crawl", "爬行"}), Map.entry("gcrawl", new String[]{"GSit.Crawl", "爬行"}));

    /** 没解锁就提示几级解锁、还差多少小时，返回 false */
    boolean unlocked(Player p, String cmd) {
        String label = canonicalLabel(cmd);
        String[] f = LOCKED.get(label);
        if (f == null || p.hasPermission(f[0])) return true;
        int lv = menuGui.unlockLevel(f[0]);
        if (lv <= 0) return true;
        JsonObject r = rank(lv), c = cache.get(p.getUniqueId());
        String more = "";
        if (r != null && c != null) {
            double left = r.get("hours").getAsDouble() - c.get("hours").getAsDouble();
            if (left > 0) more = String.format("，还差 %.1f 小时专注", left);
        }
        msg(p, "&7" + f[1] + "还没解锁：&f" + (r == null ? "Lv." + lv : "Lv." + lv + " " + r.get("name").getAsString()) + " &7解锁" + more);
        p.playSound(p.getLocation(), Sound.ENTITY_VILLAGER_NO, 0.5f, 1f);
        return false;
    }

    // ---------- 收费功能：修理、吃饱、回血（满级免费，OP 免费） ----------
    private static final Map<String, String> PAID = Map.ofEntries(
            Map.entry("repair", "repair"), Map.entry("fix", "repair"), Map.entry("erepair", "repair"), Map.entry("efix", "repair"),
            Map.entry("feed", "feed"), Map.entry("eat", "feed"), Map.entry("efeed", "feed"), Map.entry("eeat", "feed"),
            Map.entry("heal", "heal"), Map.entry("eheal", "heal"));

    /** 菜单上显示的价格说明 */
    String utilityHint(Player p, String kind) {
        if (freeUtilities(p)) return "免费";
        return switch (kind) {
            case "repair" -> "每 100 耐久 " + getConfig().getInt("costs.repair-per-100", 3) + " 金币";
            case "feed" -> getConfig().getInt("costs.feed", 5) + " 金币";
            case "heal" -> getConfig().getInt("costs.heal", 10) + " 金币";
            default -> "";
        };
    }

    boolean freeUtilities(Player p) {
        if (p.isOp()) return true;
        JsonObject c = cache.get(p.getUniqueId());
        JsonArray snapshot = ranks;
        return c != null && !snapshot.isEmpty() && c.get("level").getAsInt() >= snapshot.size() - 1;
    }

    /** 这个功能现在要多少金币；0 = 不收（免费、不满足条件、或交给 Essentials 自己报错） */
    int utilityPrice(Player p, String kind) {
        if (p.isDead() || p.getHealth() <= 0) return 0;
        if (freeUtilities(p) || !p.hasPermission("essentials." + kind)) return 0;
        switch (kind) {
            case "repair" -> {
                org.bukkit.inventory.ItemStack it = p.getInventory().getItemInMainHand();
                if (it.getType().isAir() || !(it.getItemMeta() instanceof org.bukkit.inventory.meta.Damageable d) || d.getDamage() <= 0) return 0;
                double per = getConfig().getDouble("costs.repair-per-100", 3);
                return Math.max(getConfig().getInt("costs.repair-min", 5), (int) Math.ceil(d.getDamage() / 100.0 * per));
            }
            case "feed" -> {
                return p.getFoodLevel() >= 20 ? 0 : getConfig().getInt("costs.feed", 5);
            }
            case "heal" -> {
                double max = p.getAttribute(org.bukkit.attribute.Attribute.MAX_HEALTH) == null ? 20 : p.getAttribute(org.bukkit.attribute.Attribute.MAX_HEALTH).getValue();
                return p.getHealth() >= max && p.getFireTicks() <= 0 ? 0 : getConfig().getInt("costs.heal", 10);
            }
            default -> {
                return 0;
            }
        }
    }

    private static final int CHARGE_MAX_RETRIES = 2; // 扣费结果不确定时同一 rid 最多再试 2 次（1 秒、2 秒后）
    /** 收费功能正在扣费中（含重试）的玩家：有最终结果前一直保留，连发命令不会重复扣费 */
    private final Set<UUID> charging = ConcurrentHashMap.newKeySet();

    /** 收费命令：先扣金币，扣成功再执行。返回 false 表示这条命令已被接管 */
    boolean paidGate(Player p, String cmd) {
        String[] parts = cmd.trim().split("\\s+");
        final String label = canonicalLabel(parts[0]);
        String kind = PAID.get(label);
        if (kind == null) return true;
        if (parts.length > 1 && !parts[1].equalsIgnoreCase("hand")) return true; // 带参数的（修全部、给别人）交给 Essentials 判权限
        int price = utilityPrice(p, kind);
        if (price <= 0) return true;
        if (!charging.add(p.getUniqueId())) {
            msg(p, "&7正在处理，稍等…");
            return false;
        }
        String name = Map.of("repair", "修理", "feed", "吃饱", "heal", "回血").get(kind);
        // 一次收费从首次请求到最终结果都用同一个 rid，网页按 rid 去重，重试不会重复扣
        sendCharge(p, cmd, label, name, price, "chg-" + UUID.randomUUID(), 0);
        return false;
    }

    private void sendCharge(Player p, String cmd, String label, String name, int price, String rid, int retries) {
        try {
            api.post("/api/server/charge", Map.of("uuid", p.getUniqueId().toString(), "amount", price, "reason", name, "rid", rid))
                    .whenComplete((r, err) -> runMain(() -> chargeResult(p, cmd, label, name, price, rid, retries, r, err)));
        } catch (RuntimeException ex) { // 请求还没发出去，肯定没扣
            charging.remove(p.getUniqueId());
            getLogger().warning("收费请求未发出：" + p.getName() + " " + name + " " + price + " 金币（" + ex + "）");
            if (p.isOnline()) msg(p, "&c" + name + "：网页连不上，稍后再试");
        }
    }

    private void chargeResult(Player p, String cmd, String label, String name, int price, String rid, int retries, JsonObject r, Throwable err) {
        if (err != null || r == null) {
            String why = err != null ? Api.failureReason(err) : "网页响应异常";
            if (err != null && Api.notSent(err)) failCharge(p, name, "&c" + name + "：网页连不上，稍后再试");
            else retryCharge(p, cmd, label, name, price, rid, retries, why);
            return;
        }
        if (r.has("_not_sent")) {
            String why = r.has("_why") ? r.get("_why").getAsString() : "网络中断";
            if (r.get("_not_sent").getAsBoolean()) failCharge(p, name, "&c" + name + "：网页连不上，稍后再试"); // 肯定没扣，直接让玩家稍后再来
            else retryCharge(p, cmd, label, name, price, rid, retries, why);
            return;
        }
        int status = r.has("_status") && r.get("_status").isJsonPrimitive() ? r.get("_status").getAsInt() : 0;
        if (!r.has("error")) {
            paid(p, cmd, label, name, price, r);
            return;
        }
        boolean notJson = r.has("_not_json");
        // 2xx 非 JSON / 5xx / 异常响应：网页可能已经扣了，用同一 rid 重试；4xx 和 200+error 是明确没扣
        if (notJson || status <= 0 || status >= 500) {
            retryCharge(p, cmd, label, name, price, rid, retries, status > 0 ? "网页返回 " + status + (notJson ? " 但内容无法解析" : "") : "网页响应异常");
        } else {
            String e = r.get("error").isJsonPrimitive() ? r.get("error").getAsString() : "使用失败";
            failCharge(p, name, "&c" + name + "：" + e);
        }
    }

    private void retryCharge(Player p, String cmd, String label, String name, int price, String rid, int retries, String why) {
        if (retries >= CHARGE_MAX_RETRIES) {
            charging.remove(p.getUniqueId());
            getLogger().warning("收费命令扣费结果未知（已用同一请求编号重试 " + retries + " 次）：" + p.getName() + " "
                    + name + " " + price + " 金币（" + why + "，" + rid + "）");
            if (p.isOnline()) msg(p, "&c" + name + "：网页没有响应，扣费结果未知。请先不要重复使用，到网页「记录」里确认金币，或稍后找管理员。");
            return;
        }
        try {
            Bukkit.getScheduler().runTaskLater(this, () -> sendCharge(p, cmd, label, name, price, rid, retries + 1), 20L << retries); // 1 秒、2 秒
        } catch (RuntimeException ex) { // 插件停用/调度失败：不会再重试，明确告警并释放
            charging.remove(p.getUniqueId());
            getLogger().warning("收费命令重试未排上：" + p.getName() + " " + name + " " + price + " 金币（" + why + "，" + rid + "）");
        }
    }

    private void failCharge(Player p, String name, String text) {
        charging.remove(p.getUniqueId());
        if (p.isOnline()) msg(p, text);
    }

    private void paid(Player p, String cmd, String label, String name, int price, JsonObject r) {
        charging.remove(p.getUniqueId());
        JsonObject c = cache.get(p.getUniqueId());
        boolean hasCoins = r.has("coins") && r.get("coins").isJsonPrimitive();
        if (c != null && hasCoins) c.addProperty("coins", r.get("coins").getAsInt());
        if (!p.isOnline()) { refundCharge(p, name, price, "已离线"); return; }
        if (p.isDead() || p.getHealth() <= 0) { refundCharge(p, name, price, "已死亡"); return; }
        boolean ran;
        try {
            ran = p.performCommand(label.equals("fix") ? "repair" : cmd);
        } catch (RuntimeException ex) {
            refundCharge(p, name, price, "命令执行出错");
            return;
        }
        if (!ran) { refundCharge(p, name, price, "命令未执行"); return; }
        msg(p, "&7" + name + "花了 &6" + price + " &7金币，还剩 " + (hasCoins ? r.get("coins").getAsInt() : "?") + "（满级后免费）");
    }

    // 扣费成功但没法执行（玩家掉线/死亡/命令未执行）：通过 /api/server/grant 退回金币并记日志；退款失败限频告警
    private void refundCharge(Player p, String name, int price, String why) {
        UUID uuid = p.getUniqueId();
        getLogger().info("收费命令未执行（" + why + "），退回 " + price + " 金币：" + p.getName() + " " + name + "（" + uuid + "）");
        try {
            api.post("/api/server/grant", Map.of("uuid", uuid.toString(), "kind", "coins", "amount", price, "reason", "退款" + name))
                    .whenComplete((r, err) -> runMain(() -> {
                        if (err == null && r != null && !r.has("error")) {
                            JsonObject c = cache.get(uuid);
                            if (c != null && c.has("coins") && c.get("coins").isJsonPrimitive())
                                c.addProperty("coins", c.get("coins").getAsInt() + price);
                            if (p.isOnline()) msg(p, "&7" + name + "没有执行（" + why + "），已退回 &6" + price + " &7金币");
                            return;
                        }
                        warnRefund("退款失败（" + name + " " + price + " 金币，" + uuid + "）：" + (err != null ? err.getMessage() : String.valueOf(r)));
                    }));
        } catch (RuntimeException ex) {
            warnRefund("退款请求未发出（" + name + " " + price + " 金币，" + uuid + "）：" + ex);
        }
    }

    private void warnRefund(String message) {
        long now = System.currentTimeMillis();
        if (now - lastRefundWarn < 60_000) return;
        lastRefundWarn = now;
        getLogger().warning(message);
    }

    // ---------- 传送请求提醒：Essentials 只在聊天栏说一句，开着菜单或聊得多时根本看不到 ----------
    /** 最近一次成功发出的传送请求：发送者 → 时间 */
    final Map<UUID, Long> tpaSent = new HashMap<>();

    @SuppressWarnings("unchecked")
    void hookTpa() {
        Plugin ess = Bukkit.getPluginManager().getPlugin("Essentials");
        if (ess == null) return;
        try {
            Class<? extends org.bukkit.event.Event> ev = (Class<? extends org.bukkit.event.Event>) ess.getClass().getClassLoader().loadClass("net.ess3.api.events.TPARequestEvent");
            java.lang.reflect.Method req = ev.getMethod("getRequester"), tgt = ev.getMethod("getTarget"), here = ev.getMethod("isTeleportHere"),
                    cancelled = ev.getMethod("isCancelled");
            Bukkit.getPluginManager().registerEvent(ev, this, EventPriority.MONITOR, (l, e) -> {
                try {
                    if (!ev.isInstance(e) || (boolean) cancelled.invoke(e)) return;
                    Object src = req.invoke(e), t = tgt.invoke(e);
                    Player from = (Player) src.getClass().getMethod("getPlayer").invoke(src);
                    Player to = (Player) t.getClass().getMethod("getBase").invoke(t);
                    if (from == null || to == null) return;
                    tpaSent.put(from.getUniqueId(), System.currentTimeMillis());
                    boolean h = (boolean) here.invoke(e);
                    // 等 Essentials 把它自己的话说完再提醒
                    Bukkit.getScheduler().runTaskLater(this, () -> notifyTpa(from, to, h), 1L);
                } catch (Exception x) {
                    getLogger().warning("传送提醒出错：" + x);
                }
            }, this, true);
        } catch (Exception x) {
            getLogger().warning("没能接上 Essentials 的传送请求：" + x);
        }
    }

    void notifyTpa(Player from, Player to, boolean here) {
        if (!to.isOnline()) return;
        String what = here ? from.getName() + " 想把你传送过去" : from.getName() + " 想传送到你这里";
        to.showTitle(Title.title(Component.text("传送请求", NamedTextColor.YELLOW), Component.text(what, NamedTextColor.WHITE),
                Title.Times.times(java.time.Duration.ofMillis(200), java.time.Duration.ofSeconds(3), java.time.Duration.ofMillis(500))));
        to.playSound(to.getLocation(), Sound.BLOCK_NOTE_BLOCK_PLING, 1f, 1.4f);
        msg(to, Component.text(what + "  ", NamedTextColor.YELLOW)
                .append(Component.text("[接受]", NamedTextColor.GREEN, net.kyori.adventure.text.format.TextDecoration.BOLD).clickEvent(ClickEvent.runCommand("/tpaccept")))
                .append(Component.text("  "))
                .append(Component.text("[拒绝]", NamedTextColor.RED).clickEvent(ClickEvent.runCommand("/tpdeny")))
                .append(Component.text("  也可以在菜单里点「接受传送」", NamedTextColor.GRAY)));
    }

    /** 传送类命令的统一共享冷却：返回 false 表示还在冷却；成功传送后才开始计时 */
    boolean tpGate(Player p, String cmd) {
        if (AdminMode.active(p)) return true;
        String label = canonicalLabel(cmd);
        if (!getConfig().getStringList("teleport-commands").contains(label)) return true;
        if (label.equals("tpaccept")) return tpAcceptGate(p, cmd);
        if (!tpReady(p)) return false;
        long now = System.currentTimeMillis();
        if (label.equals("trapped")) pendingPluginTp.put(p.getUniqueId(), now + 12000); // GP 被困救援延迟 200 tick 才传送
        else if (!label.equals("tpa") && !label.equals("tpahere")) pendingCmdTp.put(p.getUniqueId(), now + 3000);
        return true;
    }

    private boolean tpAcceptGate(Player p, String cmd) {
        String[] parts = cmd.trim().split("\\s+");
        Collection<Player> movers = tpAcceptMovers(p, parts);
        for (Player who : movers) {
            if (!tpReady(who)) {
                if (who != p) msg(p, "&7对方传送冷却中，还要 " + tpSeconds(who) + " 秒");
                return false;
            }
        }
        long until = System.currentTimeMillis() + 3000;
        for (Player who : movers) if (!AdminMode.active(who)) pendingCmdTp.put(who.getUniqueId(), until);
        return true;
    }

    /** /tpaccept 实际被传送的人：/tpahere 请求移动的是接受者，/tpa 请求移动的是发送者 */
    private Collection<Player> tpAcceptMovers(Player accepter, String[] parts) {
        List<Player> out = new ArrayList<>();
        try {
            Plugin ess = Bukkit.getPluginManager().getPlugin("Essentials");
            if (ess == null) return List.of(accepter);
            Object user = ess.getClass().getMethod("getUser", Player.class).invoke(ess, accepter);
            boolean all = parts.length > 1 && (parts[1].equals("*") || parts[1].equalsIgnoreCase("all"));
            if (parts.length > 1 && !all) {
                String name = resolvePlayerName(parts[1]);
                Object req = user.getClass().getMethod("getOutstandingTpaRequest", String.class, boolean.class).invoke(user, name, true);
                if (req != null) tpAcceptMover(accepter, req, out);
            } else if (all) {
                Collection<?> keys = (Collection<?>) user.getClass().getMethod("getPendingTpaKeys").invoke(user);
                for (Object k : keys) {
                    Object req = user.getClass().getMethod("getOutstandingTpaRequest", String.class, boolean.class).invoke(user, k, true);
                    if (req != null) tpAcceptMover(accepter, req, out);
                }
            } else {
                Object req = user.getClass().getMethod("getNextTpaRequest", boolean.class, boolean.class, boolean.class).invoke(user, true, false, false);
                if (req != null) tpAcceptMover(accepter, req, out);
            }
        } catch (Throwable ignored) {
            return List.of(accepter);
        }
        // 找不到请求（或对方已离线）时按接受者检查，宁可多拦一次也不放过绕过
        if (out.isEmpty()) return List.of(accepter);
        return out;
    }

    /** 和 Essentials /tpaccept 一样支持完整名字或唯一前缀 */
    private String resolvePlayerName(String want) {
        String w = want.toLowerCase(Locale.ROOT);
        String prefix = null;
        for (Player o : Bukkit.getOnlinePlayers()) {
            String n = o.getName();
            if (n.equalsIgnoreCase(want)) return n;
            if (n.toLowerCase(Locale.ROOT).startsWith(w)) {
                if (prefix != null) return want; // 前缀不唯一，交给 Essentials 报错
                prefix = n;
            }
        }
        return prefix != null ? prefix : want;
    }

    private void tpAcceptMover(Player accepter, Object req, List<Player> out) throws Exception {
        UUID requester = (UUID) req.getClass().getMethod("getRequesterUuid").invoke(req);
        boolean here = (boolean) req.getClass().getMethod("isHere").invoke(req);
        Player mover = Bukkit.getPlayer(here ? accepter.getUniqueId() : requester);
        if (mover != null) out.add(mover);
    }

    private double tpBase(Player p) {
        double base = Math.max(0, getConfig().getDouble("teleport-cooldown", 10));
        if (p.hasPermission("jianghu.tpcd.50")) base *= 0.5;
        else if (p.hasPermission("jianghu.tpcd.75")) base *= 0.75;
        return base;
    }

    private int tpSeconds(Player p) {
        Long last = lastTp.get(p.getUniqueId());
        if (last == null) return 0;
        long left = (long) Math.ceil(tpBase(p) * 1000) - (System.currentTimeMillis() - last);
        return (int) Math.max(0, Math.ceil(left / 1000.0));
    }

    /** 冷却中时发提示并返回 false */
    boolean tpReady(Player p) {
        if (AdminMode.active(p)) return true;
        Long last = lastTp.get(p.getUniqueId());
        if (last != null && System.currentTimeMillis() - last < tpBase(p) * 1000) {
            msg(p, "&7传送冷却中，还要 " + tpSeconds(p) + " 秒（等级越高冷却越短）");
            return false;
        }
        return true;
    }

    /** 传送成功后开始计时（管理员不计） */
    void tpMark(Player p) {
        if (!AdminMode.active(p)) lastTp.put(p.getUniqueId(), System.currentTimeMillis());
    }

    /** 只有经过 tpGate 标记的玩家传送才在成功/失败时检查/记录冷却；控制台、管理员和传送门不受影响 */
    private Map<UUID, Long> tpPending(PlayerTeleportEvent.TeleportCause cause) {
        if (cause == PlayerTeleportEvent.TeleportCause.COMMAND) return pendingCmdTp;
        if (cause == PlayerTeleportEvent.TeleportCause.PLUGIN) return pendingPluginTp;
        return null;
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void onTpCheck(PlayerTeleportEvent e) {
        Player p = e.getPlayer();
        if (AdminMode.active(p)) return;
        Map<UUID, Long> pending = tpPending(e.getCause());
        if (pending == null) return;
        Long until = pending.get(p.getUniqueId());
        if (until == null) return;
        if (until < System.currentTimeMillis()) {
            pending.remove(p.getUniqueId(), until);
            return;
        }
        if (!tpReady(p)) {
            pending.remove(p.getUniqueId(), until);
            e.setCancelled(true);
        }
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onTpDone(PlayerTeleportEvent e) {
        Player p = e.getPlayer();
        if (AdminMode.active(p)) return;
        Map<UUID, Long> pending = tpPending(e.getCause());
        if (pending == null) return;
        Long until = pending.remove(p.getUniqueId());
        if (until == null || until < System.currentTimeMillis()) return;
        pendingCmdTp.remove(p.getUniqueId());
        pendingPluginTp.remove(p.getUniqueId());
        tpMark(p);
    }

    /** 网页入口：链接 + 在游戏里设密码 */
    void sendWeb(Player p) {
        String url = api.base();
        msg(p, Component.text("专注网页：", NamedTextColor.GRAY)
                .append(Component.text(url.replace("https://", ""), NamedTextColor.YELLOW, net.kyori.adventure.text.format.TextDecoration.UNDERLINED)
                        .clickEvent(ClickEvent.openUrl(url)))
                .append(Component.text("  用游戏 ID 和网页密码登录  ", NamedTextColor.GRAY))
                .append(Component.text("[设置网页密码]", NamedTextColor.GREEN).clickEvent(ClickEvent.runCommand("/jh password"))));
    }

    /** 菜单按钮执行命令（走同样的冷却） */
    void run(Player p, String command) {
        if (unlocked(p, command) && paidGate(p, command) && tpGate(p, command)) p.performCommand(command);
    }

    @EventHandler
    public void onJoin(PlayerJoinEvent e) {
        Bukkit.getScheduler().runTaskLater(this, () -> {
            if (e.getPlayer().isOnline())
                msg(e.getPlayer(), Component.text("[打开菜单]", NamedTextColor.YELLOW).clickEvent(ClickEvent.runCommand("/menu"))
                        .append(Component.text(" 也可以按 Shift+F（蹲下按 F）直接打开", NamedTextColor.GRAY))
                        .append(Component.text("  ", NamedTextColor.GRAY))
                        .append(Component.text("[先看新手指南]", NamedTextColor.AQUA).clickEvent(ClickEvent.runCommand("/menu guide"))));
        }, 60L);
    }

    /** 蹲下 + F（副手键）直接打开菜单 */
    @EventHandler
    public void onSwap(org.bukkit.event.player.PlayerSwapHandItemsEvent e) {
        if (!e.getPlayer().isSneaking()) return;
        e.setCancelled(true);
        openMenu(e.getPlayer(), "menu");
    }

    @EventHandler
    public void onQuit(PlayerQuitEvent e) {
        UUID u = e.getPlayer().getUniqueId();
        healed.remove(u);
        bars.remove(u);
        lastLoc.remove(u);
        pendingCmdTp.remove(u);
        pendingPluginTp.remove(u);
        finishing.remove(u);
        finishRetryAt.remove(u);
        BuildWand.clear(u);
        // lastTp 保留：下线重登不能清掉冷却，过期由 tickBars 清理
    }

    // ---------- 命令 ----------
    @Override
    public boolean onCommand(CommandSender sender, Command command, String label, String[] args) {
        if (command.getName().equalsIgnoreCase("parkour")) return parkour != null && parkour.command(sender, args);
        if (!(sender instanceof Player p)) {
            if (command.getName().equals("jh") && args.length > 0) {
                if (worldEvents != null && (args[0].equalsIgnoreCase("event") || args[0].equals("事件")))
                    return worldEvents.command(sender, args);
                if (revives != null && (args[0].equalsIgnoreCase("revive") || args[0].equals("复活")))
                    return revives.command(sender, args);
                if (villages != null && (args[0].equalsIgnoreCase("village") || args[0].equalsIgnoreCase("villages")
                        || args[0].equals("村庄") || args[0].equals("文化村")))
                    return villages.command(sender, args);
                if (militia != null && (args[0].equalsIgnoreCase("militia") || args[0].equalsIgnoreCase("militias")
                        || args[0].equals("民兵") || args[0].equals("号令")))
                    return militia.command(sender, args);
                if (rumors != null && (args[0].equalsIgnoreCase("rumor") || args[0].equalsIgnoreCase("rumors")
                        || args[0].equals("传闻")))
                    return rumors.command(sender, args);
            }
            sender.sendMessage("只能在游戏里用");
            return true;
        }
        String uuid = p.getUniqueId().toString();
        switch (command.getName()) {
            case "web" -> {
                if (args.length >= 2 && args[0].equalsIgnoreCase("confirm")) {
                    api.post("/api/server/pwconfirm", Map.of("uuid", uuid, "token", args[1])).thenAccept(r -> runMain(() -> {
                        if (p.isOnline())
                            msg(p, r.has("error") ? "&c" + r.get("error").getAsString() : "&a网页账号已确认，回网页用游戏 ID 和密码登录吧");
                    }));
                    return true;
                }
                sendWeb(p);
                return true;
            }
            case "shop" -> {
                openMenu(p, "shop");
                return true;
            }
            case "menu" -> {
                openMenu(p, menuPage(args));
                return true;
            }
            case "spirit" -> {
                spirits.command(p, args);
                return true;
            }
            case "zao" -> {
                if (toolForge != null) toolForge.openHome(p);
                return true;
            }
            case "cun" -> {
                if (villageHall != null) villageHall.openHome(p);
                return true;
            }
            default -> {
                return jh(p, args);
            }
        }
    }

    private boolean jh(Player p, String[] args) {
        String uuid = p.getUniqueId().toString();
        String sub = args.length > 0 ? args[0].toLowerCase(Locale.ROOT) : "";
        switch (sub) {
            case "" -> openMenu(p, "menu");
            case "password", "pw", "密码" -> dialogs.openWebPassword(p);
            case "speed", "速度" -> gameplay.cycleFly(p);
            case "give" -> moonItems.adminGive(p, args);
            case "moonwither", "月相凋零" -> {
                if (!AdminMode.active(p)) {
                    msg(p, "&c只有管理员能用");
                    return true;
                }
                int kind = args.length > 1 ? switch (args[1]) { case "3", "death", "死月" -> 3; case "2", "black", "黑月" -> 2; default -> 1; } : 1;
                moonWither.adminSummon(p, kind);
            }
            case "twilight", "暮色" -> {
                String act = args.length > 1 ? args[1].toLowerCase(Locale.ROOT) : "";
                if (act.isEmpty() || !AdminMode.active(p)) {
                    twilight.sendGuide(p);
                    return true;
                }
                switch (act) {
                    case "toggle" -> twilight.toggle(p);
                    case "tp" -> twilight.adminTp(p);
                    case "back" -> twilight.adminBack(p);
                    case "summon" -> {
                        if (args.length > 2) twilightBoss.adminSummon(p, args[2].toLowerCase(Locale.ROOT));
                    }
                    default -> twilight.sendGuide(p);
                }
            }
            case "adminmode", "管理模式" -> {
                if (!AdminMode.listed(p.getName())) {
                    msg(p, "&c只有 admins.txt 里的管理员能用");
                    return true;
                }
                String a1 = args.length > 1 ? args[1].toLowerCase(Locale.ROOT) : "";
                if (a1.equals("on")) adminMode.enable(p); // 聊天确认 / 菜单确认之后走到这里
                else if (a1.equals("off")) adminMode.disable(p);
                else adminMode.toggle(p);
            }
            case "ok" -> doConfirm(p, true);
            case "no" -> doConfirm(p, false);
            case "bloodmoon", "血月" -> {
                if (!AdminMode.active(p)) {
                    msg(p, "&c只有管理员能用");
                    return true;
                }
                if (gameplay.moon() == 1) gameplay.endMoon();
                else {
                    org.bukkit.World w = Bukkit.getWorlds().get(0);
                    if (w.getTime() < 13000 || w.getTime() >= 23000) w.setTime(13000);
                    gameplay.startMoon(w, 1);
                }
            }
            case "deathmoon", "死月" -> {
                if (!AdminMode.active(p)) {
                    msg(p, "&c只有管理员能用");
                    return true;
                }
                if (gameplay.moon() == 3) gameplay.endMoon();
                else {
                    org.bukkit.World w = Bukkit.getWorlds().get(0);
                    if (w.getTime() < 13000 || w.getTime() >= 23000) w.setTime(13000);
                    gameplay.startMoon(w, 3);
                }
            }
            case "blackmoon", "黑月" -> {
                if (!AdminMode.active(p)) {
                    msg(p, "&c只有管理员能用");
                    return true;
                }
                if (gameplay.moon() == 2) gameplay.endMoon();
                else {
                    org.bukkit.World w = Bukkit.getWorlds().get(0);
                    if (w.getTime() < 13000 || w.getTime() >= 23000) w.setTime(13000);
                    gameplay.startMoon(w, 2);
                }
            }
            case "me", "info" -> {
                JsonObject c = cache.get(p.getUniqueId());
                if (c == null) {
                    msg(p, "&7还在和网页同步，几秒后再试");
                    return true;
                }
                JsonObject r = rank(c.get("level").getAsInt());
                String rn = r == null ? "?" : r.get("color").getAsString() + r.get("name").getAsString();
                msg(p, "&f等级：" + rn + " &7(第 " + c.get("level").getAsInt() + " 级)");
                msg(p, String.format("&f累计专注 &e%.1f&f 小时 · 今日 &e%d&f 分钟 · 连续 &e%d&f 天", c.get("hours").getAsDouble(), c.get("today").getAsInt(), streakDays(c)));
                msg(p, "&f金币 &e" + c.get("coins").getAsInt() + " &f· 领地飞行券 &e" + c.get("fly_claim").getAsInt() + " &f· 全图飞行券 &e" + c.get("fly_global").getAsInt());
                if (revives != null) msg(p, revives.statusLine(p.getUniqueId(), p.getName()));
                if (c.has("next") && !c.get("next").isJsonNull()) {
                    JsonObject n = c.getAsJsonObject("next");
                    msg(p, String.format("&7距「%s」还差 %.1f 小时", n.get("name").getAsString(), n.get("hours").getAsDouble() - c.get("hours").getAsDouble()));
                }
                msg(p, Component.text("[打开菜单]", NamedTextColor.GOLD).clickEvent(ClickEvent.runCommand("/menu")).append(Component.text("  ")).append(Component.text("[商店]", NamedTextColor.GOLD).clickEvent(ClickEvent.runCommand("/shop")))
                        .append(Component.text("  ")).append(Component.text("[网页]", NamedTextColor.YELLOW).clickEvent(ClickEvent.runCommand("/web")))
                        .append(Component.text("  ")).append(Component.text("[全部用法]", NamedTextColor.GRAY).clickEvent(ClickEvent.runCommand("/jh help"))));
            }
            case "event", "事件" -> worldEvents.command(p, args);
            case "revive", "复活" -> revives.command(p, args);
            case "vitals", "口渴", "理智" -> vitals.command(p, args);
            case "village", "villages", "村庄", "文化村" -> {
                if (villages != null) villages.command(p, args);
            }
            case "militia", "militias", "民兵", "号令" -> {
                if (militia != null) militia.command(p, args);
            }
            case "rumor", "rumors", "传闻" -> {
                if (rumors != null) rumors.command(p, args);
            }
            case "help" -> {
                msg(p, "&e/menu &7打开菜单（大部分功能都在里面）");
                msg(p, "&e/menu guide &7新手指南；&e/menu revive &7今日复活");
                msg(p, "&e/jh village &7文化村庄菜单（文化档案、村庄、捐赠与传送）");
                msg(p, "&e/jh militia &7民兵号令（驻守/巡逻/跟随与号令号角）；&e/jh rumor &7传闻奇遇（绿宝石买纸条找营地）");
                msg(p, "&e/web &7网页登录链接");
                msg(p, "&e/shop &7商店");
                msg(p, "&7专注计时只能在网页上开（/web），游戏里会显示进度条");
                msg(p, "&e/jh fly 领地 &7或 &e/jh fly 全图 &7使用飞行券（1 小时）");
                msg(p, "&e/jh trail &7开关粒子尾迹（需等级）");
                msg(p, "&e/jh title 文字 &7设置自定义称号（需等级）");
                msg(p, "&e/jh 暮色 &7暮色世界怎么去（建门方法，菜单「常用 → 暮色世界」里也有）");
                msg(p, "&e/spirit &7打开精灵界面，或用 /spirit bind 结契抓宠球里的动物（消耗 1 个抓宠球）");
                msg(p, "&e/jh event &7查看世界事件（战争/饥荒/瘟疫/死亡）；管理员可加事件名和天数开启");
                msg(p, "&e/jh revive &7查看今天还剩几次复活（每天 5 次，网页每得 1 个番茄当天多 1 次）");
                msg(p, "&e/jh vitals &7查看口渴与理智值（喝水：水瓶、水桶右键或空手右键水源方块）");
                if (AdminMode.listed(p.getName()))
                    msg(p, "&e/jh adminmode &7开关管理模式（开了才是 OP、有管理栏；菜单里也有按钮）");
            }
            case "fly" -> {
                String kind = args.length > 1 && (args[1].contains("全") || args[1].equalsIgnoreCase("global")) ? "global" : "claim";
                api.post("/api/server/fly", Map.of("uuid", uuid, "name", p.getName(), "kind", kind))
                        .thenAccept(r -> runMain(() -> {
                            if (p.isOnline() && r.has("error")) msg(p, "&c" + r.get("error").getAsString());
                        }));
            }
            case "title" -> {
                if (!p.hasPermission("jianghu.title")) {
                    msg(p, "&c等级不够，还没解锁");
                    return true;
                }
                String text = args.length > 1 ? String.join(" ", java.util.Arrays.copyOfRange(args, 1, args.length)) : "";
                api.post("/api/server/title", Map.of("uuid", uuid, "name", p.getName(), "text", text))
                        .thenAccept(r -> runMain(() -> {
                            if (p.isOnline() && r.has("error")) msg(p, "&c" + r.get("error").getAsString());
                        }));
            }
            case "trail" -> {
                if (!p.hasPermission("jianghu.trail.basic") && !p.hasPermission("jianghu.trail.advanced")) {
                    msg(p, "&c等级不够，还没解锁");
                    return true;
                }
                byte on = p.getPersistentDataContainer().getOrDefault(trailKey, PersistentDataType.BYTE, (byte) 0);
                p.getPersistentDataContainer().set(trailKey, PersistentDataType.BYTE, (byte) (on == 1 ? 0 : 1));
                msg(p, on == 1 ? "&7粒子尾迹已关闭" : "&a粒子尾迹已开启");
            }
            case "admin" -> {
                if (!AdminMode.active(p)) {
                    msg(p, "&c只有管理员能用");
                    return true;
                }
                if (args.length < 4) {
                    msg(p, "&e/jh admin coins <玩家> <数量> &7加减金币（负数为扣）");
                    msg(p, "&e/jh admin hours <玩家> <小时> [reward] &7加减专注时长，会自动升降级，加 reward 时发升级奖励");
                    msg(p, "&e/jh admin fly_claim|fly_global <玩家> <张数> &7加减飞行券");
                    msg(p, "&e/jh admin level <玩家> <等级> [reward] &7直接设等级，加 reward 往上调时发奖励");
                    msg(p, "&e/jh admin reset <玩家> 0 &7清零这个玩家");
                    msg(p, "&7网页上也有「管理」页（admins.txt 名单里的人、或当前是 OP 的人登录后能看到）");
                    return true;
                }
                String act = args[1].toLowerCase(Locale.ROOT);
                boolean rewards = (act.equals("level") || act.equals("hours")) && args.length > 4 && args[4].equalsIgnoreCase("reward");
                api.post("/api/server/admin", Map.of("by", p.getName(), "action", act, "target", args[2], "amount", args[3],
                                "mode", act.equals("level") ? "set" : "add", "rewards", rewards))
                        .thenAccept(r -> runMain(() -> {
                            if (!p.isOnline()) return;
                            if (r.has("error")) msg(p, "&c" + r.get("error").getAsString());
                            else {
                                JsonObject pl = r.getAsJsonObject("player");
                                msg(p, "&a已调整：" + pl.get("name").getAsString() + " 现在 " + pl.get("coins").getAsInt() + " 金币 · "
                                        + pl.get("hours").getAsDouble() + " 小时 · " + pl.get("rank").getAsString());
                            }
                        }));
            }
            default -> msg(p, "&7用法：/jh help");
        }
        return true;
    }

    @Override
    public List<String> onTabComplete(CommandSender sender, Command command, String alias, String[] args) {
        if (command.getName().equals("spirit")) return spirits == null ? List.of() : spirits.tab(args);
        if (!command.getName().equals("jh")) return List.of();
        if (args.length == 1 && sender instanceof Player sp && AdminMode.listed(sp.getName())) {
            List<String> l = new ArrayList<>(AdminMode.active(sender) ? List.of("help", "info", "fly", "trail", "title", "admin", "give", "moonwither", "twilight", "event", "revive", "vitals", "village") : List.of("help", "info", "fly", "trail", "title", "twilight", "event", "revive", "vitals", "village"));
            l.add("adminmode");
            return l;
        }
        if (args.length == 1) return AdminMode.active(sender) ? List.of("help", "info", "fly", "trail", "title", "admin", "give", "moonwither", "twilight", "event", "revive", "vitals", "village") : List.of("help", "info", "fly", "trail", "title", "twilight", "event", "revive", "vitals", "village");
        if (args.length == 2 && args[0].equals("admin")) return List.of("level", "coins", "hours", "fly_claim", "fly_global", "reset");
        if (args.length == 3 && args[0].equals("admin")) return Bukkit.getOnlinePlayers().stream().map(Player::getName).toList();
        if (args.length == 2 && args[0].equals("give")) return Bukkit.getOnlinePlayers().stream().map(Player::getName).toList();
        if (args.length == 3 && args[0].equals("give")) return MoonItems.DEFS.keySet().stream().filter(k -> k.startsWith(args[2])).toList();
        if (args.length == 2 && args[0].equals("moonwither")) return List.of("blood", "black", "death");
        if (args.length == 2 && args[0].equals("twilight") && AdminMode.active(sender)) return List.of("toggle", "tp", "back", "summon");
        if (args.length == 3 && args[0].equals("twilight") && args[1].equals("summon")) return List.copyOf(TwilightBoss.TYPES.keySet());
        if (args.length == 2 && args[0].equals("fly")) return List.of("领地", "全图");
        if (args.length >= 2 && (args[0].equals("event") || args[0].equals("事件"))) return worldEvents == null ? List.of() : worldEvents.tab(args);
        if (args.length >= 2 && (args[0].equals("revive") || args[0].equals("复活"))) return revives == null ? List.of() : revives.tab(args);
        if (args.length >= 2 && (args[0].equalsIgnoreCase("village") || args[0].equalsIgnoreCase("villages")
                || args[0].equals("村庄") || args[0].equals("文化村"))) return villages == null ? List.of() : villages.tab(sender, args);
        return List.of();
    }

    Set<String> categories() {
        Set<String> s = new LinkedHashSet<>();
        JsonArray snapshot = shop;
        for (JsonElement e : snapshot) s.add(e.getAsJsonObject().get("cat").getAsString());
        return s;
    }

    List<JsonObject> itemsOf(String cat) {
        List<JsonObject> l = new ArrayList<>();
        JsonArray snapshot = shop;
        for (JsonElement e : snapshot) if (e.getAsJsonObject().get("cat").getAsString().equals(cat)) l.add(e.getAsJsonObject());
        return l;
    }

}
