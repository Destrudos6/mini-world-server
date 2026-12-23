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
import java.util.List;
import java.util.Map;

/** 箱子界面的商店：第一排分类，中间四排商品，最后一排翻页和余额 */
final class ShopGui implements Listener {
    private static final int PER_PAGE = 36;
    private static final int CATS_PER_PAGE = 9;
    private final JiangHu plugin;
    private final java.util.Map<java.util.UUID, String> searchQuery = new java.util.concurrent.ConcurrentHashMap<>();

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
                () -> buy(p, it, count, h.cat, h.page), () -> open(p, h.cat, h.page));
    }

    private static void click(Player p) {
        p.playSound(p.getLocation(), Sound.UI_BUTTON_CLICK, 0.4f, 1f);
    }

    /** 下单；成功后刷新界面（金币数先用返回值顶上，下一次同步会再校准） */
    void buy(Player p, JsonObject it, int count, String cat, int page) {
        plugin.api.post("/api/server/buy", Map.of("uuid", p.getUniqueId().toString(), "name", p.getName(),
                "item", it.get("key").getAsString(), "count", count)).thenAccept(r -> plugin.runMain(() -> {
            if (!p.isOnline()) return;
            if (r.has("error")) {
                JiangHu.msg(p, "&c" + r.get("error").getAsString());
                p.playSound(p.getLocation(), Sound.ENTITY_VILLAGER_NO, 0.6f, 1f);
                return;
            }
            JsonObject me = plugin.cache.get(p.getUniqueId());
            if (me != null && r.has("coins")) {
                me.addProperty("coins", r.get("coins").getAsInt());
                me.addProperty("orders", me.get("orders").getAsInt() + 1);
            }
            p.playSound(p.getLocation(), Sound.ENTITY_EXPERIENCE_ORB_PICKUP, 0.7f, 1.2f);
            JiangHu.msg(p, "&a已下单 " + it.get("name").getAsString() + " ×" + it.get("amount").getAsInt() * count
                    + "，花 " + r.get("price").getAsInt() + " 金币" + (it.get("id").getAsString().startsWith("ticket:") ? "（在菜单里使用）" : "，马上进背包"));
            if (p.getOpenInventory().getTopInventory().getHolder() instanceof Holder) open(p, cat, page);
        }));
    }
}
