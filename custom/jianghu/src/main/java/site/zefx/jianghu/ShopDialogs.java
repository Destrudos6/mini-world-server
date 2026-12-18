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

    private static ActionButton cmd(Player p, String label, String tip, String command) {
        return button(label, tip, 150, (v, a) -> p.performCommand(command));
    }

    /** 主菜单：/jh 或 /menu 打开 */
    void openMenu(Player p) {
        JsonObject c = me(p);
        List<DialogBody> body = new ArrayList<>();
        List<ActionButton> btns = new ArrayList<>();
        if (c == null) {
            body.add(DialogBody.plainMessage(Component.text("正在和网页同步，几秒后再打开", NamedTextColor.GRAY), 300));
        } else {
            JsonObject r = plugin.rank(c.get("level").getAsInt());
            String rn = r == null ? "" : r.get("name").getAsString();
            body.add(DialogBody.plainMessage(Component.text("Lv." + c.get("level").getAsInt() + " " + rn, NamedTextColor.WHITE)
                    .append(Component.text(String.format("   累计 %.1f 小时   ", c.get("hours").getAsDouble()), NamedTextColor.GRAY))
                    .append(Component.text(c.get("coins").getAsInt() + " 金币", NamedTextColor.GOLD)), 300));
            String next = c.has("next") && !c.get("next").isJsonNull()
                    ? String.format("还差 %.1f 小时升到「%s」", c.getAsJsonObject("next").get("hours").getAsDouble() - c.get("hours").getAsDouble(), c.getAsJsonObject("next").get("name").getAsString())
                    : "已满级";
            body.add(DialogBody.plainMessage(Component.text("今天专注 " + c.get("today").getAsInt() + " 分钟 · " + next, NamedTextColor.GRAY), 300));
            long run = c.has("running") ? c.get("running").getAsLong() : 0;
            if (run > System.currentTimeMillis()) {
                long left = run - System.currentTimeMillis();
                btns.add(cmd(p, String.format("专注中 %02d:%02d · 放弃", left / 60000, (left % 60000) / 1000), "放弃后这段时间不算", "jh focus stop"));
            } else {
                btns.add(cmd(p, "专注 25 分钟", null, "jh focus 25"));
                btns.add(cmd(p, "专注 45 分钟", null, "jh focus 45"));
            }
            btns.add(button("商店", null, 150, (v, a) -> openMain(p)));
            btns.add(cmd(p, "网页登录链接", "在网页上计时、买东西", "web"));
            int fc = c.get("fly_claim").getAsInt(), fg = c.get("fly_global").getAsInt();
            if (fc > 0) btns.add(cmd(p, "领地飞行券 ×" + fc, "用一张，1 小时", "jh fly 领地"));
            if (fg > 0) btns.add(cmd(p, "全图飞行券 ×" + fg, "用一张，1 小时", "jh fly 全图"));
        }
        if (p.hasPermission("jianghu.trail.basic") || p.hasPermission("jianghu.trail.advanced"))
            btns.add(cmd(p, "粒子尾迹 开/关", null, "jh trail"));
        if (p.hasPermission("jianghu.title")) btns.add(button("设置称号", null, 150, (v, a) -> openTitle(p)));
        if (p.hasPermission("jianghu.admin")) btns.add(button("管理员", null, 150, (v, a) -> openAdmin(p)));
        p.showDialog(dialog(Component.text("专注"), body, List.of(),
                DialogType.multiAction(btns).columns(2).exitAction(button("关闭", null, 100, (v, a) -> {})).build()));
    }

    void openTitle(Player p) {
        JsonObject c = me(p);
        p.showDialog(dialog(Component.text("设置称号"), List.of(DialogBody.plainMessage(Component.text("显示在名字后面，8 个字以内，留空就是清除", NamedTextColor.GRAY), 300)),
                List.of(DialogInput.text("t", Component.text("称号")).maxLength(8).width(220).build()),
                DialogType.confirmation(
                        button("保存", null, 120, (v, a) -> {
                            String t = v.getText("t");
                            p.performCommand(("jh title " + (t == null ? "" : t.trim())).trim());
                        }),
                        button("返回", null, 120, (v, a) -> openMenu(p)))));
    }

    void openAdmin(Player p) {
        List<io.papermc.paper.registry.data.dialog.input.SingleOptionDialogInput.OptionEntry> opts = List.of(
                io.papermc.paper.registry.data.dialog.input.SingleOptionDialogInput.OptionEntry.create("level", Component.text("等级（设为）"), true),
                io.papermc.paper.registry.data.dialog.input.SingleOptionDialogInput.OptionEntry.create("coins", Component.text("金币"), false),
                io.papermc.paper.registry.data.dialog.input.SingleOptionDialogInput.OptionEntry.create("hours", Component.text("专注小时（自动升降级）"), false),
                io.papermc.paper.registry.data.dialog.input.SingleOptionDialogInput.OptionEntry.create("fly_claim", Component.text("领地飞行券"), false),
                io.papermc.paper.registry.data.dialog.input.SingleOptionDialogInput.OptionEntry.create("fly_global", Component.text("全图飞行券"), false));
        p.showDialog(dialog(Component.text("管理员"), List.of(DialogBody.plainMessage(Component.text("等级是直接设为；其他填负数就是扣除。网页上的管理页更方便", NamedTextColor.GRAY), 300)),
                List.of(
                        DialogInput.text("who", Component.text("玩家")).initial(p.getName()).width(220).build(),
                        DialogInput.singleOption("act", Component.text("调整"), opts).width(220).build(),
                        DialogInput.text("amt", Component.text("数量")).initial("1000").width(220).build(),
                        DialogInput.bool("rw", Component.text("往上调等级时发奖励")).initial(false).build()),
                DialogType.confirmation(
                        button("执行", null, 120, (v, a) -> {
                            String who = v.getText("who"), act = v.getText("act"), amt = v.getText("amt");
                            Boolean rw = v.getBoolean("rw");
                            p.performCommand("jh admin " + act + " " + (who == null ? p.getName() : who.trim()) + " " + (amt == null ? "0" : amt.trim())
                                    + (Boolean.TRUE.equals(rw) ? " reward" : ""));
                            Bukkit.getScheduler().runTaskLater(plugin, () -> openAdmin(p), 30L);
                        }),
                        button("返回", null, 120, (v, a) -> openMenu(p)))));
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
                DialogBody.plainMessage(Component.text("买完直接进背包", NamedTextColor.GRAY), 300));
        p.showDialog(dialog(Component.text("商店"), body, List.of(),
                DialogType.multiAction(btns).columns(2).exitAction(button("返回", null, 100, (v, a) -> openMenu(p))).build()));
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
                desc = desc.append(Component.text("  Lv." + minLv + " 解锁", NamedTextColor.RED));
            }
            body.add(DialogBody.item(icon(it)).description(DialogBody.plainMessage(desc, 220)).showTooltip(true).build());
            btns.add(button((lock ? "🔒 " : "买 ") + name, name + " ×" + amount, 150, (v, a) -> {
                if (lock) {
                    JiangHu.msg(p, "&c等级不够，暂时买不了");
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
