package site.zefx.jianghu;

import com.google.gson.JsonObject;
import io.papermc.paper.dialog.Dialog;
import io.papermc.paper.registry.data.dialog.ActionButton;
import io.papermc.paper.registry.data.dialog.DialogBase;
import io.papermc.paper.registry.data.dialog.action.DialogAction;
import io.papermc.paper.registry.data.dialog.action.DialogActionCallback;
import io.papermc.paper.registry.data.dialog.body.DialogBody;
import io.papermc.paper.registry.data.dialog.input.DialogInput;
import io.papermc.paper.registry.data.dialog.type.DialogType;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.event.ClickCallback;
import net.kyori.adventure.text.format.NamedTextColor;
import org.bukkit.Bukkit;
import org.bukkit.Material;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;

import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/** 游戏内商城：1.21.6+ 的对话框界面，不用箱子菜单 */
final class ShopDialogs {
    private static final int PER_PAGE = 6;
    private static final ClickCallback.Options OPTS = ClickCallback.Options.builder().uses(1).lifetime(Duration.ofMinutes(10)).build();
    private final JiangHu plugin;

    ShopDialogs(JiangHu plugin) {
        this.plugin = plugin;
    }

    private static ActionButton button(String label, String tip, int width, DialogActionCallback cb) {
        return ActionButton.create(Component.text(label), tip == null ? null : Component.text(tip), width, DialogAction.customClick(cb, OPTS));
    }

    private static Dialog dialog(Component title, List<DialogBody> body, List<DialogInput> inputs, DialogType type) {
        return Dialog.create(f -> f.empty()
                .base(DialogBase.builder(title).canCloseWithEscape(true).afterAction(DialogBase.DialogAfterAction.CLOSE)
                        .body(body).inputs(inputs).build())
                .type(type));
    }

    private JsonObject me(Player p) {
        return plugin.cache.get(p.getUniqueId());
    }

    private Component status(Player p) {
        JsonObject c = me(p);
        if (c == null) return Component.text("正在和网页同步……", NamedTextColor.GRAY);
        double d = c.get("discount").getAsDouble();
        return Component.text("金币 ", NamedTextColor.GRAY).append(Component.text(c.get("coins").getAsInt(), NamedTextColor.GOLD))
                .append(Component.text("   折扣 " + (d < 1 ? Math.round(d * 10) + " 折" : "原价")
                        + "   今日下单 " + c.get("orders").getAsInt() + "/" + c.get("limit").getAsInt(), NamedTextColor.GRAY));
    }

    void openMain(Player p) {
        if (plugin.shop.isEmpty()) {
            JiangHu.msg(p, "&7商城数据还在加载，几秒后再试");
            plugin.loadConfig();
            return;
        }
        List<ActionButton> btns = new ArrayList<>();
        for (String cat : plugin.categories()) btns.add(button(cat, null, 150, (v, a) -> openCategory(p, cat, 0)));
        List<DialogBody> body = List.of(
                DialogBody.plainMessage(status(p), 300),
                DialogBody.plainMessage(Component.text("专注换来的金币，在这里换成物资。买完直接进背包。", NamedTextColor.GRAY), 300));
        p.showDialog(dialog(Component.text("江湖商城", NamedTextColor.GOLD), body, List.of(),
                DialogType.multiAction(btns).columns(2).exitAction(button("关闭", null, 100, (v, a) -> {})).build()));
    }

    private ItemStack icon(JsonObject it) {
        String id = it.get("id").getAsString();
        Material m = id.equals("ticket:fly_claim") ? Material.FEATHER
                : id.equals("ticket:fly_global") ? Material.PHANTOM_MEMBRANE : Material.matchMaterial(id);
        if (m == null || !m.isItem()) m = Material.BARRIER;
        return new ItemStack(m, Math.max(1, Math.min(m.getMaxStackSize(), it.get("amount").getAsInt())));
    }

    private int price(Player p, JsonObject it) {
        JsonObject c = me(p);
        double d = c == null ? 1 : c.get("discount").getAsDouble();
        return Math.max(1, (int) Math.round(it.get("price").getAsInt() * d));
    }

    private int level(Player p) {
        JsonObject c = me(p);
        return c == null ? 0 : c.get("level").getAsInt();
    }

    void openCategory(Player p, String cat, int page) {
        List<JsonObject> items = plugin.itemsOf(cat);
        int pages = Math.max(1, (items.size() + PER_PAGE - 1) / PER_PAGE);
        page = Math.max(0, Math.min(page, pages - 1));
        final int pg = page;
        List<DialogBody> body = new ArrayList<>();
        body.add(DialogBody.plainMessage(status(p), 300));
        List<ActionButton> btns = new ArrayList<>();
        for (JsonObject it : items.subList(page * PER_PAGE, Math.min(items.size(), (page + 1) * PER_PAGE))) {
            String name = it.get("name").getAsString();
            int amount = it.get("amount").getAsInt();
            int minLv = it.get("min_level").getAsInt();
            boolean lock = level(p) < minLv;
            Component desc = Component.text(name + " ×" + amount + "  ", NamedTextColor.WHITE)
                    .append(Component.text(price(p, it) + " 金币", NamedTextColor.GOLD));
            if (lock) {
                JsonObject r = plugin.rank(minLv);
                desc = desc.append(Component.text("  需「" + (r == null ? minLv : r.get("name").getAsString()) + "」", NamedTextColor.RED));
            }
            body.add(DialogBody.item(icon(it)).description(DialogBody.plainMessage(desc, 220)).showTooltip(true).build());
            btns.add(button((lock ? "🔒 " : "买 ") + name, name + " ×" + amount, 150, (v, a) -> {
                if (lock) {
                    JiangHu.msg(p, "&c境界不够，暂时买不了");
                    openCategory(p, cat, pg);
                } else openBuy(p, it, cat, pg);
            }));
        }
        if (pg > 0) btns.add(button("◀ 上一页", null, 150, (v, a) -> openCategory(p, cat, pg - 1)));
        if (pg < pages - 1) btns.add(button("下一页 ▶", null, 150, (v, a) -> openCategory(p, cat, pg + 1)));
        p.showDialog(dialog(Component.text(cat + "（" + (pg + 1) + "/" + pages + "）", NamedTextColor.GOLD), body, List.of(),
                DialogType.multiAction(btns).columns(2).exitAction(button("返回", null, 100, (v, a) -> openMain(p))).build()));
    }

    void openBuy(Player p, JsonObject it, String cat, int page) {
        int amount = it.get("amount").getAsInt();
        int price = price(p, it);
        List<DialogBody> body = List.of(
                DialogBody.item(icon(it)).description(DialogBody.plainMessage(Component.text(it.get("name").getAsString() + "  每份 ×" + amount + "  " + price + " 金币"), 220)).build(),
                DialogBody.plainMessage(status(p), 300));
        List<DialogInput> inputs = List.of(DialogInput.numberRange("count", Component.text("份数"), 1, 16).step(1f).initial(1f).width(220).build());
        p.showDialog(dialog(Component.text("购买 " + it.get("name").getAsString(), NamedTextColor.GOLD), body, inputs,
                DialogType.confirmation(
                        button("确认购买", null, 120, (v, a) -> {
                            Float f = v.getFloat("count");
                            int n = f == null ? 1 : Math.max(1, Math.round(f));
                            plugin.api.post("/api/server/buy", Map.of("uuid", p.getUniqueId().toString(), "name", p.getName(), "item", it.get("key").getAsString(), "count", n))
                                    .thenAccept(r -> Bukkit.getScheduler().runTask(plugin, () -> {
                                        if (r.has("error")) JiangHu.msg(p, "&c" + r.get("error").getAsString());
                                        else JiangHu.msg(p, "&a已下单，花费 " + r.get("price").getAsInt() + " 金币，马上送到背包"
                                                + (it.get("id").getAsString().startsWith("ticket:") ? "（飞行券用 /jh fly 使用）" : ""));
                                    }));
                        }),
                        button("返回", null, 120, (v, a) -> openCategory(p, cat, page)))));
    }
}
