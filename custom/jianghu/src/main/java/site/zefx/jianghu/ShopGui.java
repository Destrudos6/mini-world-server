package site.zefx.jianghu;

import com.google.gson.JsonObject;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import net.kyori.adventure.text.format.TextDecoration;
import org.bukkit.Bukkit;
import org.bukkit.Material;
import org.bukkit.Sound;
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

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/** 箱子界面的商店：第一排分类，中间四排商品，最后一排翻页和余额 */
final class ShopGui implements Listener {
    private static final int PER_PAGE = 36;
    private static final int CATS_PER_PAGE = 9;
    private final JiangHu plugin;
    private final java.util.Map<java.util.UUID, String> searchQuery = new java.util.concurrent.ConcurrentHashMap<>();
    /** 正在下单的玩家：同一时间只允许一笔在途订单，防止连点重复扣款 */
    private final Set<UUID> buying = java.util.concurrent.ConcurrentHashMap.newKeySet();
    private static final int BUY_MAX_RETRIES = 2;

    ShopGui(JiangHu plugin) {
        this.plugin = plugin;
    }

    static final class Holder implements InventoryHolder {
        final String cat;
        final int page;
        final int catPage;
        final Map<Integer, JsonObject> slots = new java.util.HashMap<>();
        final Map<Integer, String> tabs = new java.util.HashMap<>();
        Inventory inv;

        Holder(String cat, int page, int catPage) {
            this.cat = cat;
            this.page = page;
            this.catPage = catPage;
        }

        @Override
        public Inventory getInventory() {
            return inv;
        }
    }

    private static Component plain(String s, NamedTextColor c) {
        return Component.text(s, c).decoration(TextDecoration.ITALIC, false);
    }

    private static ItemStack named(Material m, Component name, List<Component> lore, boolean glow) {
        ItemStack it = new ItemStack(m);
        ItemMeta meta = it.getItemMeta();
        meta.customName(name.decoration(TextDecoration.ITALIC, false));
        if (lore != null) meta.lore(lore);
        if (glow) meta.setEnchantmentGlintOverride(true);
        meta.setHideTooltip(false);
        it.setItemMeta(meta);
        return it;
    }

    static Material iconOf(JsonObject it) {
        String id = it.get("id").getAsString();
        MoonItems.Def def = MoonItems.DEFS.get(id);
        if (def != null) return def.mat();
        Material m = id.startsWith("book:") ? Material.ENCHANTED_BOOK
                : id.equals("ticket:fly_claim") ? Material.FEATHER
                : id.equals("ticket:fly_global") ? Material.PHANTOM_MEMBRANE : Material.matchMaterial(id);
        return m == null || !m.isItem() ? Material.BARRIER : m;
    }

    void open(Player p, String cat, int page) {
        open(p, cat, page, -1);
    }

    void open(Player p, String cat, int page, int catPage) {
        if (plugin.shop.isEmpty()) {
            JiangHu.msg(p, "&7商店数据还在加载，几秒后再试");
            plugin.loadConfig();
            return;
        }
        String query = searchQuery.get(p.getUniqueId());
        boolean searching = query != null && !query.isBlank();
        List<String> cats = new ArrayList<>(plugin.categories());
        if (cat == null || !cats.contains(cat)) cat = cats.get(0);
        int catPages = Math.max(1, (cats.size() + CATS_PER_PAGE - 1) / CATS_PER_PAGE);
        if (catPage < 0) catPage = Math.max(0, cats.indexOf(cat)) / CATS_PER_PAGE;
        catPage = Math.max(0, Math.min(catPage, catPages - 1));
        List<JsonObject> items = searching ? searchItems(query) : plugin.itemsOf(cat);
        int pages = Math.max(1, (items.size() + PER_PAGE - 1) / PER_PAGE);
        page = Math.max(0, Math.min(page, pages - 1));

        Holder h = new Holder(cat, page, catPage);
        Inventory inv = Bukkit.createInventory(h, 54, Component.text((searching ? "搜索「" + query + "」" : "商店 · " + cat) + (pages > 1 ? "（" + (page + 1) + "/" + pages + "）" : "")));
        h.inv = inv;

        // 第一排：分类（超过 9 个时用最后一排两侧翻组，原来的 9 格布局不变）
        int catStart = catPage * CATS_PER_PAGE;
        for (int i = 0; i < CATS_PER_PAGE && catStart + i < cats.size(); i++) {
            String c = cats.get(catStart + i);
            List<JsonObject> first = plugin.itemsOf(c);
            Material m = first.isEmpty() ? Material.CHEST : iconOf(first.get(0));
            boolean on = c.equals(cat);
            inv.setItem(i, named(m, plain(c, on ? NamedTextColor.GOLD : NamedTextColor.WHITE),
                    List.of(plain(on ? "当前分类" : "点击切换", NamedTextColor.GRAY)), on));
            h.tabs.put(i, c);
        }

        // 中间：商品
        JsonObject me = plugin.cache.get(p.getUniqueId());
        int level = me == null ? 0 : me.get("level").getAsInt();
        double discount = me == null ? 1 : me.get("discount").getAsDouble();
        int slot = 9;
        for (JsonObject it : items.subList(page * PER_PAGE, Math.min(items.size(), (page + 1) * PER_PAGE))) {
            int minLv = it.get("min_level").getAsInt();
            boolean lock = level < minLv;
            int price = Math.max(1, (int) Math.round(it.get("price").getAsInt() * discount));
            int amount = it.get("amount").getAsInt();
            Material m = iconOf(it);
            ItemStack stack = named(m, plain(it.get("name").getAsString(), lock ? NamedTextColor.GRAY : NamedTextColor.WHITE), null, false);
            stack.setAmount(Math.max(1, Math.min(m.getMaxStackSize(), amount)));
            List<Component> lore = new ArrayList<>();
            lore.add(plain("每份 ×" + amount, NamedTextColor.GRAY));
            lore.add(plain(price + " 金币" + (discount < 1 ? "（原价 " + it.get("price").getAsInt() + "）" : ""), NamedTextColor.GOLD));
            lore.add(Component.empty());
            if (lock) lore.add(plain("Lv." + minLv + " 解锁", NamedTextColor.RED));
            else {
                lore.add(plain("左键：买 1 份", NamedTextColor.YELLOW));
                lore.add(plain("Shift+左键：买 8 份", NamedTextColor.YELLOW));
                lore.add(plain("右键：选数量", NamedTextColor.YELLOW));
            }
            ItemMeta meta = stack.getItemMeta();
            meta.lore(lore);
            stack.setItemMeta(meta);
            inv.setItem(slot, stack);
            h.slots.put(slot, it);
            slot++;
        }

        // 最后一排
        ItemStack glass = named(Material.GRAY_STAINED_GLASS_PANE, Component.text(" "), null, false);
        for (int i = 45; i < 54; i++) inv.setItem(i, glass);
        if (page > 0) inv.setItem(45, named(Material.ARROW, plain("上一页", NamedTextColor.WHITE), null, false));
        if (page < pages - 1) inv.setItem(53, named(Material.ARROW, plain("下一页", NamedTextColor.WHITE), null, false));
        if (catPage > 0) inv.setItem(46, named(Material.ARROW, plain("上一组分类", NamedTextColor.WHITE),
                List.of(plain("第 " + (catPage + 1) + "/" + catPages + " 组", NamedTextColor.GRAY)), false));
        if (catPage < catPages - 1) inv.setItem(51, named(Material.ARROW, plain("下一组分类", NamedTextColor.WHITE),
                List.of(plain("第 " + (catPage + 1) + "/" + catPages + " 组", NamedTextColor.GRAY)), false));
        List<Component> info = new ArrayList<>();
        if (me != null) {
            info.add(plain("折扣：" + (discount < 1 ? Math.round(discount * 100) / 10.0 + " 折" : "无"), NamedTextColor.GRAY));
            info.add(plain("今天已下单 " + me.get("orders").getAsInt() + "/" + me.get("limit").getAsInt() + " 次", NamedTextColor.GRAY));
        }
        inv.setItem(49, named(Material.GOLD_INGOT, plain((me == null ? "?" : me.get("coins").getAsInt()) + " 金币", NamedTextColor.GOLD), info, false));
        inv.setItem(47, named(Material.OAK_SIGN, plain(searching ? "搜索：" + query : "搜索商品", NamedTextColor.AQUA),
                List.of(plain("输入名字、ID 或分类关键词", NamedTextColor.GRAY)), searching));
        inv.setItem(48, named(Material.COMPASS, plain("返回菜单", NamedTextColor.WHITE), null, false));
        inv.setItem(50, named(Material.BARRIER, plain("关闭", NamedTextColor.WHITE), null, false));
        p.openInventory(inv);
    }

    void openDefault(Player p) {
        searchQuery.remove(p.getUniqueId());
        open(p, null, 0);
    }

    void search(Player p, String query) {
        if (query == null || query.isBlank()) searchQuery.remove(p.getUniqueId());
        else searchQuery.put(p.getUniqueId(), query.trim().toLowerCase(java.util.Locale.ROOT));
        open(p, null, 0);
    }

    private List<JsonObject> searchItems(String q) {
        List<JsonObject> out = new ArrayList<>();
        for (var el : plugin.shop) {
            JsonObject it = el.getAsJsonObject();
            String hay = (it.get("name").getAsString() + " " + it.get("id").getAsString()
                    + " " + it.get("cat").getAsString()).toLowerCase(java.util.Locale.ROOT);
            if (hay.contains(q)) out.add(it);
        }
        return out;
    }

    @EventHandler
    public void onDrag(InventoryDragEvent e) {
        if (e.getInventory().getHolder() instanceof Holder) e.setCancelled(true);
    }

    @EventHandler
    public void onClick(InventoryClickEvent e) {
        if (!(e.getInventory().getHolder() instanceof Holder h)) return;
        e.setCancelled(true);
        if (!(e.getWhoClicked() instanceof Player p)) return;
        if (e.getClickedInventory() == null || e.getClickedInventory() != e.getInventory()) return;
        int s = e.getRawSlot();
        if (h.tabs.containsKey(s)) {
            searchQuery.remove(p.getUniqueId());
            open(p, h.tabs.get(s), 0);
            click(p);
            return;
        }
        switch (s) {
            case 45 -> { if (h.page > 0) { open(p, h.cat, h.page - 1); click(p); } return; }
            case 46 -> { if (h.catPage > 0) { open(p, h.cat, 0, h.catPage - 1); click(p); } return; }
            case 51 -> { open(p, h.cat, 0, h.catPage + 1); click(p); return; }
            case 53 -> { open(p, h.cat, h.page + 1); click(p); return; }
            case 47 -> { p.closeInventory(); plugin.dialogs().openSearch(p, searchQuery.get(p.getUniqueId())); return; }
            case 48 -> { searchQuery.remove(p.getUniqueId()); p.closeInventory(); plugin.openMenu(p, "menu"); return; }
            case 50 -> { searchQuery.remove(p.getUniqueId()); p.closeInventory(); return; }
            default -> { }
        }
        JsonObject it = h.slots.get(s);
        if (it == null) return;
        JsonObject me = plugin.cache.get(p.getUniqueId());
        if (me != null && me.get("level").getAsInt() < it.get("min_level").getAsInt()) {
            JiangHu.msg(p, "&c等级不够，Lv." + it.get("min_level").getAsInt() + " 解锁");
            p.playSound(p.getLocation(), Sound.ENTITY_VILLAGER_NO, 0.6f, 1f);
            return;
        }
        if (e.getClick() == ClickType.RIGHT || e.getClick() == ClickType.SHIFT_RIGHT) {
            p.closeInventory();
            plugin.dialogs().openBuy(p, it, h.cat, h.page);
            return;
        }
        int count = e.getClick().isShiftClick() ? 8 : 1;
        double d = me == null ? 1 : me.get("discount").getAsDouble();
        long cost = Math.max(1, Math.round(it.get("price").getAsDouble() * d)) * count;
        plugin.menuGui.confirm(p, "花 " + cost + " 金币买 " + it.get("name").getAsString() + " ×" + it.get("amount").getAsInt() * count + "？",
                () -> buy(p, it, count, h.cat, h.page, true), () -> open(p, h.cat, h.page));
    }

    private static void click(Player p) {
        p.playSound(p.getLocation(), Sound.UI_BUTTON_CLICK, 0.4f, 1f);
    }

    /** 下单；成功后刷新界面（金币数先用返回值顶上，下一次同步会再校准） */
    void buy(Player p, JsonObject it, int count, String cat, int page) {
        buy(p, it, count, cat, page, false);
    }

    void buy(Player p, JsonObject it, int count, String cat, int page, boolean reopen) {
        UUID u = p.getUniqueId();
        if (!buying.add(u)) {
            JiangHu.msg(p, "&7正在下单，稍等…");
            return;
        }
        // 同一个 rid 重试时网页按 rid 去重，不会重复扣款发货
        String rid = "buy-" + UUID.randomUUID();
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("uuid", u.toString());
        body.put("name", p.getName());
        body.put("item", it.get("key").getAsString());
        body.put("count", count);
        body.put("rid", rid);
        sendBuy(p, it, count, cat, page, reopen, rid, body, 0);
    }

    private void sendBuy(Player p, JsonObject it, int count, String cat, int page, boolean reopen, String rid,
                         Map<String, Object> body, int retries) {
        try {
            plugin.api.post("/api/server/buy", body).whenComplete((r, err) ->
                    plugin.runMain(() -> buyResult(p, it, count, cat, page, reopen, rid, body, retries, r, err)));
        } catch (RuntimeException ex) { // 构造请求失败，肯定没下单
            plugin.runMain(() -> buyResult(p, it, count, cat, page, reopen, rid, body, retries, null, ex));
        }
    }

    private void buyResult(Player p, JsonObject it, int count, String cat, int page, boolean reopen, String rid,
                           Map<String, Object> body, int retries, JsonObject r, Throwable err) {
        UUID u = p.getUniqueId();
        if (!p.isOnline()) {
            buying.remove(u);
            return;
        }
        boolean success = err == null && r != null && !r.has("error") && !r.has("_not_json");
        if (!success) {
            boolean businessFail = false, definitelyNotSent = false;
            if (err != null || r == null) {
                definitelyNotSent = err != null && Api.notSent(err);
            } else if (r.has("_not_sent") && r.get("_not_sent").isJsonPrimitive() && r.get("_not_sent").getAsBoolean()) {
                definitelyNotSent = true;
            } else if (!r.has("_not_json")) {
                int st = r.has("_status") && r.get("_status").isJsonPrimitive() ? r.get("_status").getAsInt() : 0;
                // 2xx 业务错误（如金币不够、今日次数用完）或 4xx：网页明确回答，肯定没下单；0/5xx/非 JSON 不确定
                businessFail = st > 0 && st < 500;
            }
            if (!businessFail && retries < BUY_MAX_RETRIES) {
                try {
                    Bukkit.getScheduler().runTaskLater(plugin,
                            () -> sendBuy(p, it, count, cat, page, reopen, rid, body, retries + 1), 20L << retries);
                    return;
                } catch (RuntimeException ex) {
                    // 调度失败按最终结果处理
                }
            }
            buying.remove(u);
            if (businessFail || definitelyNotSent) {
                String error = r != null && r.has("error") && r.get("error").isJsonPrimitive() ? r.get("error").getAsString() : "下单失败";
                JiangHu.msg(p, "&c" + error);
                p.playSound(p.getLocation(), Sound.ENTITY_VILLAGER_NO, 0.6f, 1f);
            } else {
                plugin.getLogger().warning("商店下单结果未知（rid=" + rid + " 玩家=" + p.getName() + " item=" + body.get("item") + " count=" + count + "）");
                JiangHu.msg(p, "&e下单结果未知，请先不要重复购买，到网页「记录」里确认金币和次数");
                plugin.requestSync();
            }
            reopenShop(p, cat, page, reopen);
            return;
        }
        buying.remove(u);
        JsonObject me = plugin.cache.get(u);
        if (me != null) {
            if (r.has("coins") && r.get("coins").isJsonPrimitive()) me.addProperty("coins", r.get("coins").getAsInt());
            else plugin.requestSync();
            boolean duplicate = r.has("duplicate") && r.get("duplicate").isJsonPrimitive() && r.get("duplicate").getAsBoolean();
            if (!duplicate) me.addProperty("orders", me.get("orders").getAsInt() + 1);
        } else if (!(r.has("coins") && r.get("coins").isJsonPrimitive())) {
            plugin.requestSync();
        }
        int price;
        if (r.has("price") && r.get("price").isJsonPrimitive()) price = r.get("price").getAsInt();
        else {
            double d = me == null ? 1 : me.get("discount").getAsDouble();
            price = Math.max(1, (int) Math.round(it.get("price").getAsInt() * d)) * count;
        }
        p.playSound(p.getLocation(), Sound.ENTITY_EXPERIENCE_ORB_PICKUP, 0.7f, 1.2f);
        JiangHu.msg(p, "&a已下单 " + it.get("name").getAsString() + " ×" + it.get("amount").getAsInt() * count
                + "，花 " + price + " 金币" + (it.get("id").getAsString().startsWith("ticket:") ? "（在菜单里使用）" : "，马上进背包"));
        reopenShop(p, cat, page, reopen);
    }

    private void reopenShop(Player p, String cat, int page, boolean reopen) {
        if (!p.isOnline()) return;
        if (reopen || p.getOpenInventory().getTopInventory().getHolder() instanceof Holder) open(p, cat, page);
    }
}
