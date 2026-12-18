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

    private ActionButton cmd(Player p, String label, String tip, String command) {
        return button(label, tip, 100, (v, a) -> plugin.run(p, command));
    }

    private static Component head(String t) {
        return Component.text(t, NamedTextColor.GRAY);
    }

    /** 主菜单：/menu、按 G（快捷操作）或 Esc 菜单里打开 */
    void openMenu(Player p) {
        JsonObject c = me(p);
        List<DialogBody> body = new ArrayList<>();
        List<ActionButton> btns = new ArrayList<>();
        if (c == null) {
            body.add(DialogBody.plainMessage(head("正在和网页同步，几秒后再打开"), 300));
        } else {
            JsonObject r = plugin.rank(c.get("level").getAsInt());
            String rn = r == null ? "" : r.get("name").getAsString();
            body.add(DialogBody.plainMessage(Component.text("Lv." + c.get("level").getAsInt() + " " + rn, NamedTextColor.WHITE)
                    .append(Component.text(String.format("   累计 %.1f 小时   ", c.get("hours").getAsDouble()), NamedTextColor.GRAY))
                    .append(Component.text(c.get("coins").getAsInt() + " 金币", NamedTextColor.GOLD)), 300));
            long run = c.has("running") ? c.get("running").getAsLong() : 0;
            String line;
            if (run > System.currentTimeMillis()) {
                long left = run - System.currentTimeMillis();
                line = String.format("网页上正在专注，还剩 %02d:%02d", left / 60000, (left % 60000) / 1000);
            } else {
                line = c.has("next") && !c.get("next").isJsonNull()
                        ? String.format("今天专注 %d 分钟 · 还差 %.1f 小时升级", c.get("today").getAsInt(),
                        c.getAsJsonObject("next").get("hours").getAsDouble() - c.get("hours").getAsDouble())
                        : "今天专注 " + c.get("today").getAsInt() + " 分钟 · 已满级";
            }
            body.add(DialogBody.plainMessage(head(line), 300));
        }
        // 第一排：专注相关
        btns.add(button("商店", null, 100, (v, a) -> openMain(p)));
        btns.add(cmd(p, "网页登录", "专注计时在网页上开", "web"));
        btns.add(cmd(p, "我的数据", null, "jh info"));
        if (c != null) {
            int fc = c.get("fly_claim").getAsInt(), fg = c.get("fly_global").getAsInt();
            if (fc > 0) btns.add(cmd(p, "领地飞行券 ×" + fc, "用一张，1 小时", "jh fly 领地"));
            if (fg > 0) btns.add(cmd(p, "全图飞行券 ×" + fg, "用一张，1 小时", "jh fly 全图"));
        }
        // 常用命令
        btns.add(cmd(p, "回城", null, "spawn"));
        btns.add(cmd(p, "回家", null, "home"));
        btns.add(cmd(p, "设为家", "把这里设成家", "sethome"));
        if (p.hasPermission("essentials.back")) btns.add(cmd(p, "返回上个位置", null, "back"));
        btns.add(button("传送到玩家", "发送传送请求", 100, (v, a) -> openTpa(p)));
        btns.add(cmd(p, "接受传送", null, "tpaccept"));
        if (p.hasPermission("simplebackpack.use")) btns.add(cmd(p, "随身背包", null, "bp"));
        if (p.hasPermission("essentials.workbench")) btns.add(cmd(p, "工作台", null, "wb"));
        if (p.hasPermission("essentials.enderchest")) btns.add(cmd(p, "末影箱", null, "ec"));
        if (p.hasPermission("essentials.anvil")) btns.add(cmd(p, "铁砧", null, "anvil"));
        if (p.hasPermission("essentials.repair")) btns.add(cmd(p, "修手上的", null, "repair"));
        if (p.hasPermission("essentials.feed")) btns.add(cmd(p, "吃饱", null, "feed"));
        if (p.hasPermission("essentials.heal")) btns.add(cmd(p, "回血", null, "heal"));
        if (p.hasPermission("GSit.Sit")) btns.add(cmd(p, "坐下", null, "sit"));
        if (p.hasPermission("GSit.Lay")) btns.add(cmd(p, "躺下", null, "lay"));
        if (p.hasPermission("GSit.Crawl")) btns.add(cmd(p, "爬行", null, "crawl"));
        if (p.hasPermission("jianghu.trail.basic") || p.hasPermission("jianghu.trail.advanced")) btns.add(cmd(p, "粒子尾迹", "开/关", "jh trail"));
        if (p.hasPermission("jianghu.title")) btns.add(button("设置称号", null, 100, (v, a) -> openTitle(p)));
        if (p.hasPermission("jianghu.admin")) btns.add(button("管理员", null, 100, (v, a) -> openAdmin(p)));
        p.showDialog(dialog(Component.text("菜单"), body, List.of(),
                DialogType.multiAction(btns).columns(3).exitAction(button("关闭", null, 100, (v, a) -> {})).build()));
    }

    void openTpa(Player p) {
        List<ActionButton> btns = new ArrayList<>();
        for (Player o : Bukkit.getOnlinePlayers()) {
            if (o.equals(p)) continue;
            btns.add(button(o.getName(), "请求传送到 " + o.getName(), 150, (v, a) -> plugin.run(p, "tpa " + o.getName())));
        }
        List<DialogBody> body = List.of(DialogBody.plainMessage(head(btns.isEmpty() ? "现在没有其他玩家在线" : "点一个玩家，对方接受后传送过去"), 300));
        if (btns.isEmpty()) btns.add(button("返回", null, 150, (v, a) -> openMenu(p)));
        p.showDialog(dialog(Component.text("传送到玩家"), body, List.of(),
                DialogType.multiAction(btns).columns(2).exitAction(button("返回", null, 100, (v, a) -> openMenu(p))).build()));
    }

    void openTitle(Player p) {
        p.showDialog(dialog(Component.text("设置称号"), List.of(DialogBody.plainMessage(head("显示在名字后面，8 个字以内，留空就是清除"), 300)),
                List.of(DialogInput.text("t", Component.text("称号")).maxLength(8).width(220).build()),
                DialogType.confirmation(
                        button("保存", null, 120, (v, a) -> {
                            String t = v.getText("t");
                            p.performCommand(("jh title " + (t == null ? "" : t.trim())).trim());
                        }),
                        button("返回", null, 120, (v, a) -> openMenu(p)))));
    }

    // ---------- 管理员面板 ----------
    void openAdmin(Player p) {
        if (!p.hasPermission("jianghu.admin")) return;
        List<ActionButton> btns = new ArrayList<>();
        for (Player o : Bukkit.getOnlinePlayers())
            btns.add(button(o.getName(), "管理这个玩家", 100, (v, a) -> openAdminPlayer(p, o.getName())));
        btns.add(button("输入玩家名…", "不在线的玩家", 100, (v, a) -> openAdminData(p, "")));
        btns.add(cmd(p, "生存", null, "gamemode survival"));
        btns.add(cmd(p, "创造", null, "gamemode creative"));
        btns.add(cmd(p, "旁观", null, "gamemode spectator"));
        btns.add(cmd(p, "白天", null, "time set day"));
        btns.add(cmd(p, "夜晚", null, "time set night"));
        btns.add(cmd(p, "晴天", null, "weather clear"));
        btns.add(cmd(p, "下雨", null, "weather rain"));
        btns.add(cmd(p, "飞行开关", null, "fly"));
        btns.add(cmd(p, "回满血", null, "heal"));
        btns.add(cmd(p, "网页管理", "网页上管理更方便", "web"));
        p.showDialog(dialog(Component.text("管理员"), List.of(DialogBody.plainMessage(head("上面一排是在线玩家，点进去调数据；下面是常用操作"), 300)), List.of(),
                DialogType.multiAction(btns).columns(3).exitAction(button("返回", null, 100, (v, a) -> openMenu(p))).build()));
    }

    void openAdminPlayer(Player p, String name) {
        List<ActionButton> btns = new ArrayList<>();
        btns.add(button("等级 Lv.0", null, 100, (v, a) -> adminCmd(p, "level " + name + " 0", name)));
        btns.add(button("等级 −1", null, 100, (v, a) -> adminStep(p, name, -1)));
        btns.add(button("等级 +1", "发升级奖励", 100, (v, a) -> adminStep(p, name, 1)));
        btns.add(button("满级", "不发奖励", 100, (v, a) -> adminCmd(p, "level " + name + " 999", name)));
        btns.add(button("满级+奖励", "发所有升级奖励", 100, (v, a) -> adminCmd(p, "level " + name + " 999 reward", name)));
        btns.add(button("+1000 金币", null, 100, (v, a) -> adminCmd(p, "coins " + name + " 1000", name)));
        btns.add(button("金币清零", null, 100, (v, a) -> adminCmd(p, "coins " + name + " 0 set", name)));
        btns.add(button("+3 领地券", null, 100, (v, a) -> adminCmd(p, "fly_claim " + name + " 3", name)));
        btns.add(button("+3 全图券", null, 100, (v, a) -> adminCmd(p, "fly_global " + name + " 3", name)));
        btns.add(button("自定义数值…", null, 100, (v, a) -> openAdminData(p, name)));
        btns.add(cmd(p, "传送过去", null, "tp " + name));
        btns.add(cmd(p, "拉过来", null, "tp " + name + " " + p.getName()));
        btns.add(button("重置玩家", "全部清零", 100, (v, a) -> openConfirm(p, "把 " + name + " 的等级、金币、时长、飞行券全部清零？", () -> adminCmd(p, "reset " + name + " 0", name))));
        p.showDialog(dialog(Component.text("管理 " + name), List.of(DialogBody.plainMessage(statusOf(name), 300)), List.of(),
                DialogType.multiAction(btns).columns(3).exitAction(button("返回", null, 100, (v, a) -> openAdmin(p))).build()));
    }

    private Component statusOf(String name) {
        Player t = Bukkit.getPlayerExact(name);
        JsonObject c = t == null ? null : plugin.cache.get(t.getUniqueId());
        if (c == null) return head("改完会在聊天栏显示结果");
        return Component.text(String.format("Lv.%d · %.1f 小时 · %d 金币 · 飞行券 %d/%d", c.get("level").getAsInt(), c.get("hours").getAsDouble(),
                c.get("coins").getAsInt(), c.get("fly_claim").getAsInt(), c.get("fly_global").getAsInt()), NamedTextColor.WHITE);
    }

    private void adminStep(Player p, String name, int d) {
        Player t = Bukkit.getPlayerExact(name);
        JsonObject c = t == null ? null : plugin.cache.get(t.getUniqueId());
        int lv = Math.max(0, (c == null ? 0 : c.get("level").getAsInt()) + d);
        adminCmd(p, "level " + name + " " + lv + (d > 0 ? " reward" : ""), name);
    }

    private void adminCmd(Player p, String args, String name) {
        p.performCommand("jh admin " + args);
        // 等网页返回、同步一下再刷新面板
        Bukkit.getScheduler().runTaskLater(plugin, () -> { if (p.isOnline()) openAdminPlayer(p, name); }, 140L);
    }

    void openConfirm(Player p, String text, Runnable yes) {
        p.showDialog(dialog(Component.text("确认"), List.of(DialogBody.plainMessage(Component.text(text), 300)), List.of(),
                DialogType.confirmation(button("确定", null, 120, (v, a) -> yes.run()), button("取消", null, 120, (v, a) -> openAdmin(p)))));
    }

    void openAdminData(Player p, String name) {
        List<io.papermc.paper.registry.data.dialog.input.SingleOptionDialogInput.OptionEntry> opts = List.of(
                io.papermc.paper.registry.data.dialog.input.SingleOptionDialogInput.OptionEntry.create("level", Component.text("等级"), true),
                io.papermc.paper.registry.data.dialog.input.SingleOptionDialogInput.OptionEntry.create("coins", Component.text("金币"), false),
                io.papermc.paper.registry.data.dialog.input.SingleOptionDialogInput.OptionEntry.create("hours", Component.text("专注小时"), false),
                io.papermc.paper.registry.data.dialog.input.SingleOptionDialogInput.OptionEntry.create("fly_claim", Component.text("领地飞行券"), false),
                io.papermc.paper.registry.data.dialog.input.SingleOptionDialogInput.OptionEntry.create("fly_global", Component.text("全图飞行券"), false));
        p.showDialog(dialog(Component.text("自定义数值"), List.of(DialogBody.plainMessage(head("直接设成填的数；勾上奖励的话，往上调等级会发升级奖励"), 300)),
                List.of(
                        DialogInput.text("who", Component.text("玩家")).initial(name).width(220).build(),
                        DialogInput.singleOption("act", Component.text("改什么"), opts).width(220).build(),
                        DialogInput.text("amt", Component.text("设为")).initial("0").width(220).build(),
                        DialogInput.bool("rw", Component.text("发升级奖励")).initial(false).build()),
                DialogType.confirmation(
                        button("确定", null, 120, (v, a) -> {
                            String who = v.getText("who"), act = v.getText("act"), amt = v.getText("amt");
                            who = who == null || who.isBlank() ? p.getName() : who.trim();
                            String extra = Boolean.TRUE.equals(v.getBoolean("rw")) ? " reward" : " set";
                            adminCmd(p, act + " " + who + " " + (amt == null ? "0" : amt.trim()) + extra, who);
                        }),
                        button("返回", null, 120, (v, a) -> openAdmin(p)))));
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
