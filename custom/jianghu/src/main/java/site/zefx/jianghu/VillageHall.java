package site.zefx.jianghu;

import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import net.kyori.adventure.text.format.TextDecoration;
import org.bukkit.Bukkit;
import org.bukkit.Material;
import org.bukkit.Sound;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.event.inventory.ClickType;
import org.bukkit.event.inventory.InventoryClickEvent;
import org.bukkit.event.inventory.InventoryDragEvent;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.InventoryHolder;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.ItemMeta;

import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.Files;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import java.util.function.Consumer;

/** 村公所：收集包、出货箱和村长的每日求助（星露谷风格）。 */
final class VillageHall implements Listener {
    // ---------- 数值表（改这里） ----------

    static final int SELL_DAILY_CAP = 10;
    static final int HEART_MAX = 10;
    static final int HEART10_COINS = 50;

    record Req(Material mat, int need) {}

    record Bundle(String id, String name, Material icon, List<Req> reqs, int coins) {}

    record Sell(Material mat, int unit, int price) {}

    record Help(Material mat, int count, int coins) {}

    private static final List<Bundle> BUNDLES = List.of(
            new Bundle("farmer", "农夫包", Material.WHEAT, List.of(
                    new Req(Material.WHEAT, 16), new Req(Material.CARROT, 16),
                    new Req(Material.POTATO, 16), new Req(Material.PUMPKIN, 8)), 20),
            new Bundle("fisher", "渔夫包", Material.COD, List.of(
                    new Req(Material.COD, 4), new Req(Material.SALMON, 4),
                    new Req(Material.PUFFERFISH, 2), new Req(Material.TROPICAL_FISH, 2)), 25),
            new Bundle("miner", "矿工包", Material.IRON_PICKAXE, List.of(
                    new Req(Material.COAL, 16), new Req(Material.IRON_INGOT, 8),
                    new Req(Material.GOLD_INGOT, 4), new Req(Material.REDSTONE, 16)), 25),
            new Bundle("forager", "采集包", Material.APPLE, List.of(
                    new Req(Material.OAK_LOG, 16), new Req(Material.APPLE, 8),
                    new Req(Material.SWEET_BERRIES, 16), new Req(Material.RED_MUSHROOM, 4)), 15),
            new Bundle("cook", "厨师包", Material.CAKE, List.of(
                    new Req(Material.BREAD, 4), new Req(Material.COOKIE, 8),
                    new Req(Material.BAKED_POTATO, 4), new Req(Material.PUMPKIN_PIE, 2)), 25)
    );
    private static final Map<String, Bundle> BUNDLE_BY_ID = new LinkedHashMap<>();

    // 按顺序显示在出货箱三排（槽 10..16、19..25、28..34）
    private static final List<Sell> SELL_TABLE = List.of(
            new Sell(Material.WHEAT, 16, 1), new Sell(Material.CARROT, 16, 1), new Sell(Material.POTATO, 16, 1),
            new Sell(Material.BEETROOT, 16, 1), new Sell(Material.PUMPKIN, 8, 1), new Sell(Material.MELON_SLICE, 8, 1),
            new Sell(Material.APPLE, 8, 1), new Sell(Material.SWEET_BERRIES, 16, 1), new Sell(Material.EGG, 8, 1),
            new Sell(Material.COD, 4, 1), new Sell(Material.SALMON, 4, 1), new Sell(Material.TROPICAL_FISH, 2, 1),
            new Sell(Material.PUFFERFISH, 2, 1), new Sell(Material.BREAD, 4, 1), new Sell(Material.COOKIE, 8, 1),
            new Sell(Material.BAKED_POTATO, 4, 1), new Sell(Material.PUMPKIN_PIE, 2, 2), new Sell(Material.CAKE, 1, 2),
            new Sell(Material.GOLDEN_CARROT, 1, 2), new Sell(Material.RED_MUSHROOM, 4, 1)
    );

    private static final List<Help> HELP_POOL = List.of(
            new Help(Material.WHEAT, 8, 2), new Help(Material.CARROT, 8, 2), new Help(Material.APPLE, 4, 2),
            new Help(Material.SWEET_BERRIES, 8, 2), new Help(Material.BAKED_POTATO, 4, 3), new Help(Material.BREAD, 4, 3),
            new Help(Material.COD, 4, 3), new Help(Material.COOKIE, 4, 3)
    );

    static {
        for (Bundle b : BUNDLES) BUNDLE_BY_ID.put(b.id, b);
    }

    static final class PlayerData {
        String name = "";
        int hearts;
        final LinkedHashSet<String> bundles = new LinkedHashSet<>();
        final LinkedHashSet<String> done = new LinkedHashSet<>();
        int day;
        int soldToday;
        boolean helpDone;
        boolean heart10;
    }

    static final class Holder implements InventoryHolder {
        final String kind;
        final Map<Integer, Consumer<InventoryClickEvent>> actions = new HashMap<>();
        Inventory inv;

        Holder(String kind) {
            this.kind = kind;
        }

        @Override
        public Inventory getInventory() {
            return inv;
        }
    }

    private final JiangHu plugin;
    private final Map<UUID, PlayerData> data = new HashMap<>();
    private final File file;

    VillageHall(JiangHu plugin) {
        this.plugin = plugin;
        this.file = new File(plugin.getDataFolder(), "villagehall.yml");
        load();
    }

    // ---------- 存档 ----------

    private void load() {
        if (!file.exists()) return;
        try {
            YamlConfiguration y = YamlConfiguration.loadConfiguration(file);
            for (String k : y.getKeys(false)) {
                UUID uuid;
                try {
                    uuid = UUID.fromString(k);
                } catch (IllegalArgumentException ex) {
                    continue;
                }
                ConfigurationSection s = y.getConfigurationSection(k);
                if (s == null) continue;
                try {
                    PlayerData d = new PlayerData();
                    d.name = String.valueOf(s.get("name", ""));
                    d.hearts = clamp(s.getInt("hearts", 0), 0, HEART_MAX);
                    for (String id : strList(s, "bundles")) if (BUNDLE_BY_ID.containsKey(id)) d.bundles.add(id);
                    d.done.addAll(strList(s, "done"));
                    d.day = s.getInt("day", 0);
                    d.soldToday = clamp(s.getInt("soldToday", 0), 0, SELL_DAILY_CAP);
                    d.helpDone = s.getBoolean("helpDone", false);
                    d.heart10 = s.getBoolean("heart10", false);
                    data.put(uuid, d);
                } catch (Exception ignored) {
                    // 单个玩家记录写坏就按默认值重新开始
                }
            }
        } catch (Exception ex) {
            plugin.getLogger().warning("读取 villagehall.yml 失败，按空数据处理：" + ex.getMessage());
        }
    }

    private static List<String> strList(ConfigurationSection s, String key) {
        try {
            if (!s.isList(key)) return List.of();
            List<String> out = new ArrayList<>();
            for (Object o : s.getList(key, List.of())) if (o != null) out.add(String.valueOf(o));
            return out;
        } catch (Exception ex) {
            return List.of();
        }
    }

    private void save() {
        YamlConfiguration y = new YamlConfiguration();
        for (Map.Entry<UUID, PlayerData> e : data.entrySet()) {
            PlayerData d = e.getValue();
            String base = e.getKey().toString();
            y.set(base + ".name", d.name);
            y.set(base + ".hearts", d.hearts);
            y.set(base + ".bundles", new ArrayList<>(d.bundles));
            y.set(base + ".done", new ArrayList<>(d.done));
            y.set(base + ".day", d.day);
            y.set(base + ".soldToday", d.soldToday);
            y.set(base + ".helpDone", d.helpDone);
            y.set(base + ".heart10", d.heart10);
        }
        File tmp = new File(file.getParentFile(), file.getName() + ".tmp");
        try {
            if (file.getParentFile() != null) file.getParentFile().mkdirs();
            Files.writeString(tmp.toPath(), y.saveToString(), StandardCharsets.UTF_8);
            try {
                Files.move(tmp.toPath(), file.toPath(), StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
            } catch (AtomicMoveNotSupportedException ex) {
                Files.move(tmp.toPath(), file.toPath(), StandardCopyOption.REPLACE_EXISTING);
            }
        } catch (IOException ex) {
            tmp.delete();
            plugin.getLogger().warning("保存 villagehall.yml 失败：" + ex.getMessage());
        }
    }

    // ---------- 数据访问 ----------

    private int today() {
        return plugin.villages.todayEpochDay();
    }

    private static int clamp(int v, int lo, int hi) {
        return Math.max(lo, Math.min(hi, v));
    }

    private PlayerData dataOf(Player p) {
        PlayerData d = data.computeIfAbsent(p.getUniqueId(), k -> new PlayerData());
        boolean changed = false;
        if (!p.getName().equals(d.name)) {
            d.name = p.getName();
            changed = true;
        }
        int day = today();
        if (d.day != day) {
            d.day = day;
            d.soldToday = 0;
            d.helpDone = false;
            changed = true;
        }
        if (changed) save();
        return d;
    }

    private Help todayHelp() {
        return HELP_POOL.get(Math.floorMod(today(), HELP_POOL.size()));
    }

    private static String reqKey(Bundle b, Req r) {
        return b.id + ":" + r.mat.name().toLowerCase(Locale.ROOT);
    }

    private static String label(Material m) {
        return VillageGui.label(m);
    }

    private static String heartName(int hearts) {
        if (hearts <= 0) return "陌生";
        if (hearts <= 2) return "面熟";
        if (hearts <= 5) return "朋友";
        if (hearts <= 8) return "好友";
        return "挚友";
    }

    private static String heartTitle(PlayerData d) {
        return "村长的好感：" + d.hearts + " / " + HEART_MAX + "（" + heartName(d.hearts) + "）";
    }

    private static List<Component> heartLore(PlayerData d) {
        List<Component> lore = new ArrayList<>();
        lore.add(gray("完成收集包或每天的求助，好感 +1"));
        lore.add(gray("好感满 10 颗心可领一次回礼：50 金币和一个金苹果"));
        if (d.heart10) lore.add(gray("10 心回礼已经领过了"));
        return lore;
    }

    // ---------- 背包材料 ----------

    private static int countMat(Player p, Material mat) {
        int n = 0;
        for (ItemStack it : p.getInventory().getContents()) {
            if (it != null && !it.getType().isAir() && it.getType() == mat) n += it.getAmount();
        }
        return n;
    }

    private static void takeMat(Player p, Material mat, int need) {
        ItemStack[] c = p.getInventory().getContents();
        for (int i = 0; i < c.length && need > 0; i++) {
            ItemStack it = c[i];
            if (it == null || it.getType() != mat) continue;
            int take = Math.min(need, it.getAmount());
            need -= take;
            it.setAmount(it.getAmount() - take);
            p.getInventory().setItem(i, it.getAmount() <= 0 ? null : it);
        }
    }

    private static boolean giveItem(Player p, ItemStack it) {
        Map<Integer, ItemStack> left = p.getInventory().addItem(it);
        if (left.isEmpty()) return false;
        for (ItemStack l : left.values()) p.getWorld().dropItemNaturally(p.getLocation(), l);
        return true;
    }

    // ---------- 界面工具 ----------

    private static Component plain(String s, NamedTextColor c) {
        return Component.text(s, c).decoration(TextDecoration.ITALIC, false);
    }

    private static Component gray(String s) {
        return plain(s, NamedTextColor.GRAY);
    }

    private static Component green(String s) {
        return plain(s, NamedTextColor.GREEN);
    }

    private static ItemStack named(Material m, Component name, List<Component> lore) {
        ItemStack it = new ItemStack(m);
        ItemMeta meta = it.getItemMeta();
        meta.customName(name.decoration(TextDecoration.ITALIC, false));
        if (lore != null) meta.lore(lore);
        it.setItemMeta(meta);
        return it;
    }

    private static ItemStack backButton(String label) {
        return named(Material.ARROW, plain(label, NamedTextColor.WHITE), null);
    }

    private Holder create(String kind, int rows, String title) {
        Holder h = new Holder(kind);
        h.inv = Bukkit.createInventory(h, rows * 9, Component.text(title));
        return h;
    }

    private static void fillGlass(Inventory inv) {
        ItemStack glass = named(Material.GRAY_STAINED_GLASS_PANE, plain(" ", NamedTextColor.GRAY), null);
        for (int i = 0; i < inv.getSize(); i++) inv.setItem(i, glass);
    }

    private static void set(Holder h, int slot, ItemStack it, Consumer<InventoryClickEvent> act) {
        h.inv.setItem(slot, it);
        if (act != null) h.actions.put(slot, act);
    }

    // ---------- 页面 ----------

    void openHome(Player p) {
        PlayerData d = dataOf(p);
        Holder h = create("home", 3, "村公所");
        fillGlass(h.inv);
        set(h, 4, named(Material.RED_TULIP, plain(heartTitle(d), NamedTextColor.LIGHT_PURPLE), heartLore(d)),
                e -> openHelp(p));
        set(h, 11, named(Material.CHEST, plain("收集包", NamedTextColor.WHITE),
                List.of(gray("完成收集包换金币和村长的好感"),
                        gray("已完成 " + d.bundles.size() + "/" + BUNDLES.size() + " 包"),
                        gray("点一下查看"))), e -> openBundles(p));
        set(h, 13, named(Material.CHEST, plain("出货箱", NamedTextColor.WHITE),
                List.of(gray("把背包里的农产品、渔获和料理卖给村公所"),
                        gray("今日已收购 " + d.soldToday + " / " + SELL_DAILY_CAP + " 金币"),
                        gray("点一下打开"))), e -> openShip(p));
        set(h, 15, named(Material.PAPER, plain("每日求助", NamedTextColor.WHITE),
                List.of(gray("村长每天想要一样东西"),
                        d.helpDone ? gray("今天已经帮过村长了") : gray("提交后得金币和好感"),
                        gray("点一下查看"))), e -> openHelp(p));
        set(h, 22, backButton("返回主菜单"), e -> {
            p.closeInventory();
            plugin.openMenu(p, "menu");
        });
        p.openInventory(h.inv);
    }

    void openBundles(Player p) {
        PlayerData d = dataOf(p);
        Holder h = create("bundles", 3, "收集包");
        fillGlass(h.inv);
        set(h, 4, named(Material.PAPER, plain("收集包进度", NamedTextColor.WHITE),
                List.of(gray("已完成 " + d.bundles.size() + "/" + BUNDLES.size() + " 包"))), null);
        for (int i = 0; i < BUNDLES.size(); i++) {
            Bundle b = BUNDLES.get(i);
            boolean done = d.bundles.contains(b.id);
            int submitted = 0;
            for (Req r : b.reqs) if (d.done.contains(reqKey(b, r))) submitted++;
            List<Component> lore = new ArrayList<>();
            lore.add(gray("需要材料："));
            for (Req r : b.reqs) lore.add(gray("· " + label(r.mat) + " ×" + r.need));
            lore.add(done ? green("已完成") : gray("已完成 " + submitted + "/" + b.reqs.size() + " 项"));
            lore.add(gray("奖励 " + b.coins + " 金币"));
            lore.add(gray(done ? "这个收集包已经完成了" : "点击查看"));
            set(h, 11 + i, named(b.icon, plain(b.name, NamedTextColor.WHITE), lore), e -> openBundle(p, b.id));
        }
        set(h, 22, backButton("返回主页"), e -> openHome(p));
        p.openInventory(h.inv);
    }

    void openBundle(Player p, String id) {
        Bundle b = BUNDLE_BY_ID.get(id);
        if (b == null) return;
        PlayerData d = dataOf(p);
        boolean done = d.bundles.contains(b.id);
        int submitted = 0;
        for (Req r : b.reqs) if (d.done.contains(reqKey(b, r))) submitted++;
        Holder h = create("bundle", 3, "收集包 · " + b.name);
        fillGlass(h.inv);
        List<Component> headLore = new ArrayList<>();
        headLore.add(done ? green("已完成") : gray("已完成 " + submitted + "/" + b.reqs.size() + " 项"));
        headLore.add(gray("奖励 " + b.coins + " 金币"));
        set(h, 4, named(b.icon, plain(b.name, NamedTextColor.WHITE), headLore), null);
        for (int i = 0; i < b.reqs.size(); i++) {
            Req r = b.reqs.get(i);
            boolean sub = d.done.contains(reqKey(b, r));
            int have = countMat(p, r.mat);
            List<Component> lore = new ArrayList<>();
            lore.add(gray("材料：" + label(r.mat) + " ×" + r.need));
            if (sub) {
                lore.add(green("已完成"));
            } else {
                lore.add(gray("背包里有 " + have + " 个"));
                lore.add(done ? gray("这个收集包已经完成了") : gray("点击提交"));
            }
            ItemStack it = named(r.mat, plain(label(r.mat) + " ×" + r.need,
                    sub ? NamedTextColor.GREEN : NamedTextColor.WHITE), lore);
            int idx = i;
            set(h, 10 + i, it, e -> submitReq(p, b.id, idx));
        }
        set(h, 22, backButton("返回收集包列表"), e -> openBundles(p));
        p.openInventory(h.inv);
    }

    void openShip(Player p) {
        PlayerData d = dataOf(p);
        Holder h = create("ship", 6, "出货箱");
        fillGlass(h.inv);
        set(h, 4, named(Material.CHEST, plain("今日收购", NamedTextColor.WHITE),
                List.of(gray("今日已收购 " + d.soldToday + " / " + SELL_DAILY_CAP + " 金币"),
                        gray("每天 0 点刷新"))), null);
        int[] slots = {10, 11, 12, 13, 14, 15, 16, 19, 20, 21, 22, 23, 24, 25, 28, 29, 30, 31, 32, 33};
        for (int i = 0; i < SELL_TABLE.size(); i++) {
            Sell s = SELL_TABLE.get(i);
            int have = countMat(p, s.mat);
            int units = have / s.unit;
            List<Component> lore = new ArrayList<>();
            lore.add(gray("收购价：每 " + s.unit + " 个 " + s.price + " 金币"));
            lore.add(gray("背包里有 " + have + " 个，可卖 " + units + " 份"));
            lore.add(gray("左键卖 1 份，Shift 点击卖出能卖的全部"));
            if (d.soldToday >= SELL_DAILY_CAP) lore.add(gray("今日额度已满，明天 0 点再来"));
            set(h, slots[i], named(s.mat, plain(label(s.mat), NamedTextColor.WHITE), lore), e -> sell(p, s, e.getClick()));
        }
        set(h, 49, backButton("返回"), e -> openHome(p));
        p.openInventory(h.inv);
    }

    void openHelp(Player p) {
        PlayerData d = dataOf(p);
        Help hl = todayHelp();
        Holder h = create("help", 3, "每日求助");
        fillGlass(h.inv);
        set(h, 4, named(Material.RED_TULIP, plain(heartTitle(d), NamedTextColor.LIGHT_PURPLE), heartLore(d)), null);
        int have = countMat(p, hl.mat);
        List<Component> lore = new ArrayList<>();
        lore.add(gray("村长今天想要这个"));
        lore.add(gray("背包里有 " + have + " 个"));
        if (d.helpDone) lore.add(gray("今天已经帮过村长了，明天 0 点刷新"));
        else lore.add(gray("点击提交（好感 +1，金币 +" + hl.coins + "）"));
        set(h, 13, named(hl.mat, plain(label(hl.mat) + " ×" + hl.count, NamedTextColor.WHITE), lore), e -> submitHelp(p));
        set(h, 22, backButton("返回主页"), e -> openHome(p));
        p.openInventory(h.inv);
    }

    // ---------- 点击逻辑 ----------

    private void submitReq(Player p, String bundleId, int idx) {
        Bundle b = BUNDLE_BY_ID.get(bundleId);
        if (b == null || idx < 0 || idx >= b.reqs.size()) return;
        PlayerData d = dataOf(p);
        if (d.bundles.contains(b.id)) {
            JiangHu.msg(p, "&e这个收集包已经完成了");
            p.playSound(p.getLocation(), Sound.ENTITY_VILLAGER_NO, 0.6f, 1f);
            return;
        }
        Req r = b.reqs.get(idx);
        String key = reqKey(b, r);
        if (d.done.contains(key)) {
            JiangHu.msg(p, "&e这一项已经提交过了");
            p.playSound(p.getLocation(), Sound.ENTITY_VILLAGER_NO, 0.6f, 1f);
            return;
        }
        int have = countMat(p, r.mat);
        if (have < r.need) {
            JiangHu.msg(p, "&c材料不够：需要 " + label(r.mat) + " ×" + r.need
                    + "（背包有 " + have + " 个，还差 " + (r.need - have) + " 个）");
            p.playSound(p.getLocation(), Sound.ENTITY_VILLAGER_NO, 0.6f, 1f);
            return;
        }
        takeMat(p, r.mat, r.need);
        d.done.add(key);
        int submitted = 0;
        for (Req rr : b.reqs) if (d.done.contains(reqKey(b, rr))) submitted++;
        save();
        JiangHu.msg(p, "&a已提交：" + label(r.mat) + " ×" + r.need + "（" + b.name + " " + submitted + "/" + b.reqs.size() + "）");
        p.playSound(p.getLocation(), Sound.ENTITY_EXPERIENCE_ORB_PICKUP, 0.6f, 1.2f);
        if (submitted >= b.reqs.size()) {
            d.bundles.add(b.id);
            save();
            JiangHu.msg(p, "&a收集包「" + b.name + "」完成了！奖励 " + b.coins + " 金币，好感 +1");
            Bukkit.broadcast(Component.text("[村公所] " + p.getName() + " 完成了收集包「" + b.name + "」", NamedTextColor.YELLOW));
            plugin.villages.trades.grantCoins(p.getUniqueId(), p.getName(), b.coins, "村公所收集包");
            p.playSound(p.getLocation(), Sound.ENTITY_PLAYER_LEVELUP, 0.7f, 1.2f);
            addHeart(p, d, 1);
        }
        openBundle(p, b.id);
    }

    private void sell(Player p, Sell s, ClickType click) {
        if (click != ClickType.LEFT && click != ClickType.SHIFT_LEFT) return;
        boolean shift = click == ClickType.SHIFT_LEFT;
        PlayerData d = dataOf(p);
        int have = countMat(p, s.mat);
        if (have < s.unit) {
            JiangHu.msg(p, "&c背包里的" + label(s.mat) + "不够（需要 " + s.unit + " 个，有 " + have + " 个）");
            p.playSound(p.getLocation(), Sound.ENTITY_VILLAGER_NO, 0.6f, 1f);
            return;
        }
        int remaining = SELL_DAILY_CAP - d.soldToday;
        if (remaining < s.price) {
            JiangHu.msg(p, remaining <= 0
                    ? "&c今天出货箱已经收满了（" + SELL_DAILY_CAP + "/" + SELL_DAILY_CAP + " 金币），明天 0 点再来"
                    : "&c今天收购额度只剩 " + remaining + " 金币，不够卖这一份（每份 " + s.price + " 金币），明天 0 点再来");
            p.playSound(p.getLocation(), Sound.ENTITY_VILLAGER_NO, 0.6f, 1f);
            return;
        }
        int units = shift ? Math.min(have / s.unit, remaining / s.price) : 1;
        if (units <= 0) return;
        int amount = units * s.unit;
        int coins = units * s.price;
        takeMat(p, s.mat, amount);
        d.soldToday += coins;
        save();
        plugin.villages.trades.grantCoins(p.getUniqueId(), p.getName(), coins, "村公所出货箱");
        JiangHu.msg(p, "&a卖出 " + amount + " 个" + label(s.mat) + "，获得 " + coins + " 金币（今日 "
                + d.soldToday + "/" + SELL_DAILY_CAP + "）");
        p.playSound(p.getLocation(), Sound.ENTITY_EXPERIENCE_ORB_PICKUP, 0.7f, 1.2f);
        openShip(p);
    }

    private void submitHelp(Player p) {
        PlayerData d = dataOf(p);
        if (d.helpDone) {
            JiangHu.msg(p, "&e今天已经帮过村长了，明天 0 点再来");
            p.playSound(p.getLocation(), Sound.ENTITY_VILLAGER_NO, 0.6f, 1f);
            return;
        }
        Help hl = todayHelp();
        int have = countMat(p, hl.mat);
        if (have < hl.count) {
            JiangHu.msg(p, "&c材料不够：需要 " + label(hl.mat) + " ×" + hl.count
                    + "（背包有 " + have + " 个，还差 " + (hl.count - have) + " 个）");
            p.playSound(p.getLocation(), Sound.ENTITY_VILLAGER_NO, 0.6f, 1f);
            return;
        }
        takeMat(p, hl.mat, hl.count);
        d.helpDone = true;
        save();
        JiangHu.msg(p, "&a帮助了村长：提交 " + label(hl.mat) + " ×" + hl.count + "，好感 +1，奖励 " + hl.coins + " 金币");
        p.playSound(p.getLocation(), Sound.ENTITY_EXPERIENCE_ORB_PICKUP, 0.7f, 1.2f);
        plugin.villages.trades.grantCoins(p.getUniqueId(), p.getName(), hl.coins, "村公所每日求助");
        addHeart(p, d, 1);
        openHelp(p);
    }

    private void addHeart(Player p, PlayerData d, int add) {
        d.hearts = clamp(d.hearts + add, 0, HEART_MAX);
        boolean reward = d.hearts >= HEART_MAX && !d.heart10;
        if (reward) d.heart10 = true;
        save();
        if (!reward) return;
        plugin.villages.trades.grantCoins(p.getUniqueId(), p.getName(), HEART10_COINS, "村公所好感回礼");
        boolean dropped = giveItem(p, new ItemStack(Material.GOLDEN_APPLE));
        JiangHu.msg(p, "&6村长的好感满了（10 颗心）！收到回礼：50 金币和一个金苹果"
                + (dropped ? "（背包满了，金苹果掉在脚下）" : ""));
    }

    // ---------- 事件 ----------

    @EventHandler
    public void onDrag(InventoryDragEvent e) {
        if (e.getView().getTopInventory().getHolder() instanceof Holder) e.setCancelled(true);
    }

    @EventHandler
    public void onClick(InventoryClickEvent e) {
        if (!(e.getView().getTopInventory().getHolder() instanceof Holder h)) return;
        e.setCancelled(true);
        if (!(e.getWhoClicked() instanceof Player p)) return;
        if (e.getClickedInventory() != e.getView().getTopInventory()) return;
        Consumer<InventoryClickEvent> a = h.actions.get(e.getRawSlot());
        if (a == null) return;
        a.accept(e);
    }

    // ---------- 测试辅助（UITest 反射调用） ----------

    String debugInfo(Player p) {
        PlayerData d = dataOf(p);
        int coins = 0;
        var c = plugin.cache.get(p.getUniqueId());
        if (c != null && c.has("coins") && c.get("coins").isJsonPrimitive()) {
            try {
                coins = c.get("coins").getAsInt();
            } catch (Exception ignored) {
            }
        }
        return "hearts=" + d.hearts
                + " bundles=" + d.bundles.size()
                + " soldToday=" + d.soldToday
                + " helpDone=" + d.helpDone
                + " heart10=" + d.heart10
                + " day=" + d.day
                + " coins=" + coins
                + " bundleIds=" + (d.bundles.isEmpty() ? "-" : String.join(",", d.bundles))
                + " done=" + (d.done.isEmpty() ? "-" : String.join(",", d.done));
    }

    String debugHelp(Player p) {
        int day = today();
        Help h = todayHelp();
        boolean done = p != null && dataOf(p).helpDone;
        return "day=" + day + " item=" + h.mat.name() + " count=" + h.count + " coins=" + h.coins + " done=" + done;
    }

    String debugHearts(Player p, int n) {
        PlayerData d = dataOf(p);
        d.hearts = clamp(n, 0, HEART_MAX);
        if (d.hearts < HEART_MAX) d.heart10 = false;
        save();
        return "hearts=" + d.hearts + " heart10=" + d.heart10;
    }

    String debugReset(Player p) {
        PlayerData d = new PlayerData();
        d.name = p.getName();
        d.day = today();
        data.put(p.getUniqueId(), d);
        save();
        return "hearts=0 bundles=0 soldToday=0 helpDone=false heart10=false day=" + d.day;
    }

    void debugOpen(Player p, String page, String bundleId) {
        switch (page == null ? "" : page.toLowerCase(Locale.ROOT)) {
            case "home" -> openHome(p);
            case "bundles" -> openBundles(p);
            case "ship" -> openShip(p);
            case "help" -> openHelp(p);
            case "bundle" -> {
                if (bundleId == null || !BUNDLE_BY_ID.containsKey(bundleId)) throw new IllegalArgumentException("未知收集包：" + bundleId);
                openBundle(p, bundleId);
            }
            default -> throw new IllegalArgumentException("未知页面：" + page);
        }
    }
}
