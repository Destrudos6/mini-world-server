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
import net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer;
import io.papermc.paper.event.player.AsyncChatEvent;
import org.bukkit.Bukkit;
import org.bukkit.Material;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.inventory.ItemStack;

import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/** 游戏内商城：1.21.6+ 的对话框界面，不用箱子菜单 */
final class ShopDialogs implements Listener {
    private static final int PER_PAGE = 6;
    private static final ClickCallback.Options OPTS = ClickCallback.Options.builder().uses(1).lifetime(Duration.ofMinutes(10)).build();
    private final JiangHu plugin;
    /** 旧协议/箱子菜单兜底：等玩家在聊天栏输入新名字 */
    private record Pending(String kind, String old, long claimId, String label, long expires, Runnable back) {}
    private final Map<UUID, Pending> pending = new ConcurrentHashMap<>();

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

    void openMsg(Player p, String to) {
        p.showDialog(dialog(Component.text("私聊 " + to), List.of(),
                List.of(DialogInput.text("t", Component.text("说点什么")).maxLength(200).width(300).build()),
                DialogType.confirmation(
                        button("发送", null, 120, (v, a) -> {
                            String t = v.getText("t");
                            if (t != null && !t.isBlank()) p.performCommand("msg " + to + " " + t.trim());
                        }),
                        button("取消", null, 120, (v, a) -> {}))));
    }

    /** 在游戏里设网页密码（对话框里输入，不会进聊天记录） */
    void openWebPassword(Player p) {
        p.showDialog(dialog(Component.text("设置网页密码"), List.of(DialogBody.plainMessage(head("设好后在网页上用游戏 ID「" + p.getName() + "」和这个密码登录，至少 6 位"), 300)),
                List.of(DialogInput.text("a", Component.text("密码")).maxLength(64).width(240).build(),
                        DialogInput.text("b", Component.text("再输一遍")).maxLength(64).width(240).build()),
                DialogType.confirmation(
                        button("保存", null, 120, (v, x) -> {
                            String a = v.getText("a"), b = v.getText("b");
                            if (a == null || a.length() < 6) { JiangHu.msg(p, "&c密码至少 6 位"); return; }
                            if (!a.equals(b)) { JiangHu.msg(p, "&c两次输入不一样"); return; }
                            plugin.api.post("/api/server/setpw", java.util.Map.of("uuid", p.getUniqueId().toString(), "password", a)).thenAccept(r ->
                                    plugin.runMain(() -> {
                                        if (p.isOnline())
                                            JiangHu.msg(p, r.has("error") ? "&c" + r.get("error").getAsString() : "&a网页密码已设置，网页上用游戏 ID 和这个密码登录");
                                    }));
                        }),
                        button("取消", null, 120, (v, x) -> {}))));
    }

    /** 商店搜索：输入名字或关键词 */
    void openSearch(Player p, String old) {
        p.showDialog(dialog(Component.text("搜索商品"), List.of(DialogBody.plainMessage(head("输入物品名字的一部分，比如「钻石」「附魔书」「锋利」「橡木」"), 300)),
                List.of(DialogInput.text("q", Component.text("关键词")).initial(old == null ? "" : old).maxLength(30).width(240).build()),
                DialogType.confirmation(
                        button("搜索", null, 120, (v, x) -> plugin.shopGui.search(p, v.getText("q"))),
                        button("清除", null, 120, (v, x) -> plugin.shopGui.search(p, "")))));
    }

    /** 给别人留言（对方不在线也行，下次上线能看到） */
    void openMail(Player p) {
        p.showDialog(dialog(Component.text("写信"), List.of(DialogBody.plainMessage(head("给任何玩家留言，对方不在线也没关系，下次进服会提示他看信"), 300)),
                List.of(DialogInput.text("to", Component.text("对方游戏 ID")).maxLength(16).width(240).build(),
                        DialogInput.text("text", Component.text("内容")).maxLength(200).width(300).build()),
                DialogType.confirmation(
                        button("发送", null, 120, (v, x) -> {
                            String to = v.getText("to") == null ? "" : v.getText("to").trim(), text = v.getText("text") == null ? "" : v.getText("text").trim();
                            if (!to.matches("[A-Za-z0-9_]{2,16}") || text.isEmpty()) { JiangHu.msg(p, "&c游戏 ID 或内容不对"); return; }
                            plugin.run(p, "mail send " + to + " " + text);
                        }),
                        button("取消", null, 120, (v, x) -> {}))));
    }

    void openTitle(Player p) {
        p.showDialog(dialog(Component.text("设置称号"), List.of(DialogBody.plainMessage(head("显示在名字后面，8 个字以内，留空就是清除"), 300)),
                List.of(DialogInput.text("t", Component.text("称号")).maxLength(8).width(220).build()),
                DialogType.confirmation(
                        button("保存", null, 120, (v, a) -> {
                            String t = v.getText("t");
                            p.performCommand(("jh title " + (t == null ? "" : t.trim())).trim());
                        }),
                        button("返回", null, 120, (v, a) -> plugin.openMenu(p, "menu")))));
    }

    // ---------- 家和领地改名 ----------
    private void reopenLater(Player p, Runnable back) {
        if (back != null) Bukkit.getScheduler().runTaskLater(plugin, () -> {
            if (p.isOnline()) back.run();
        }, 2L);
    }

    private void renameDone(Player p, String result, Runnable back) {
        JiangHu.msg(p, (result.startsWith("已把") ? "&a" : "&e") + result);
        reopenLater(p, back);
    }

    void openRenameHome(Player p, String old, Runnable back) {
        p.showDialog(dialog(Component.text("重命名家"),
                List.of(DialogBody.plainMessage(head("把家「" + old + "」换个名字（1-16 个字，只能英文、数字和下划线；英文会变成小写）"), 300)),
                List.of(DialogInput.text("n", Component.text("新名字")).initial(old).maxLength(16).width(240).build()),
                DialogType.confirmation(
                        button("保存", null, 120, (v, a) -> renameDone(p, plugin.renameHome(p, old, v.getText("n")), back)),
                        button("取消", null, 120, (v, a) -> reopenLater(p, back)))));
    }

    private void openRenameClaim(Player p, long id, String oldName, String label, Runnable back) {
        p.showDialog(dialog(Component.text("重命名领地"),
                List.of(DialogBody.plainMessage(head("给领地「" + label + "」起个名字（1-16 个字）"), 300)),
                List.of(DialogInput.text("n", Component.text("新名字")).initial(oldName == null ? "" : oldName).maxLength(16).width(240).build()),
                DialogType.confirmation(
                        button("保存", null, 120, (v, a) -> renameDone(p, plugin.renameClaim(p, id, v.getText("n")), back)),
                        button("取消", null, 120, (v, a) -> reopenLater(p, back)))));
    }

    void promptRenameHome(Player p, String old, Runnable back) {
        if (plugin.dialogMenus() != null && plugin.dialogMenus().supported(p)) {
            openRenameHome(p, old, back);
            return;
        }
        pending.put(p.getUniqueId(), new Pending("home", old, 0, null, System.currentTimeMillis() + 30000, back));
        JiangHu.msg(p, "&e在聊天栏输入家「" + old + "」的新名字（1-16 个字，只能英文、数字和下划线，英文会变成小写），输入「取消」放弃。");
    }

    void promptRenameClaim(Player p, long id, String oldName, String label, Runnable back) {
        if (plugin.dialogMenus() != null && plugin.dialogMenus().supported(p)) {
            openRenameClaim(p, id, oldName, label, back);
            return;
        }
        pending.put(p.getUniqueId(), new Pending("claim", oldName, id, label, System.currentTimeMillis() + 30000, back));
        JiangHu.msg(p, "&e在聊天栏输入领地「" + label + "」的新名字（1-16 个字），输入「取消」放弃。");
    }

    @EventHandler
    public void onChat(AsyncChatEvent e) {
        UUID uuid = e.getPlayer().getUniqueId();
        Pending pd = pending.get(uuid);
        if (pd == null) return;
        if (pd.expires() < System.currentTimeMillis()) {
            pending.remove(uuid, pd);
            return;
        }
        e.setCancelled(true);
        pending.remove(uuid, pd);
        String text = PlainTextComponentSerializer.plainText().serialize(e.message()).trim();
        plugin.runMain(() -> {
            Player p = Bukkit.getPlayer(uuid);
            if (p == null || !p.isOnline()) return;
            if (text.isEmpty() || text.equalsIgnoreCase("取消") || text.equalsIgnoreCase("cancel")) {
                JiangHu.msg(p, "&7已取消");
                reopenLater(p, pd.back());
                return;
            }
            String r = "home".equals(pd.kind()) ? plugin.renameHome(p, pd.old(), text)
                    : plugin.renameClaim(p, pd.claimId(), text);
            renameDone(p, r, pd.back());
        });
    }

    @EventHandler
    public void onQuit(PlayerQuitEvent e) {
        pending.remove(e.getPlayer().getUniqueId());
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
                            String target = who == null || who.isBlank() ? p.getName() : who.trim();
                            int n;
                            try { n = (int) Math.round(Double.parseDouble(amt == null ? "0" : amt.trim())); } catch (NumberFormatException ex) { JiangHu.msg(p, "&c数量要填数字"); return; }
                            plugin.menuGui.admin(p, target, act, n, "set", Boolean.TRUE.equals(v.getBoolean("rw")));
                            Bukkit.getScheduler().runTaskLater(plugin, () -> plugin.menuGui.openAdminPlayer(p, target), 2L);
                        }),
                        button("返回", null, 120, (v, a) -> plugin.menuGui.openAdmin(p)))));
    }

    private ItemStack icon(JsonObject it) {
        Material m = ShopGui.iconOf(it);
        return new ItemStack(m, Math.max(1, Math.min(m.getMaxStackSize(), it.get("amount").getAsInt())));
    }

    private int price(Player p, JsonObject it) {
        JsonObject c = me(p);
        double d = c == null ? 1 : c.get("discount").getAsDouble();
        return Math.max(1, (int) Math.round(it.get("price").getAsInt() * d));
    }

    void openBuy(Player p, JsonObject it, String cat, int page) {
        int amount = it.get("amount").getAsInt();
        int price = price(p, it);
        List<DialogBody> body = List.of(
                DialogBody.item(icon(it)).description(DialogBody.plainMessage(Component.text(it.get("name").getAsString() + "  每份 ×" + amount + "  " + price + " 金币"), 220)).build(),
                DialogBody.plainMessage(status(p), 300));
        // 一次最多买 36 格能放下的份数：再多背包肯定装不下，发货会卡住等腾位置
        int maxCount = 64;
        String id = it.get("id").getAsString();
        if (!id.startsWith("ticket:")) {
            String key = it.get("key").getAsString();
            String giveId = key.startsWith("book:") ? key : id;
            while (maxCount > 1 && plugin.giveSlots(giveId, amount * maxCount) > 36) maxCount--;
        }
        final int maxN = maxCount;
        List<DialogInput> inputs = List.of(DialogInput.numberRange("count", Component.text("份数"), 1, maxN).step(1f).initial(1f).width(260).build());
        p.showDialog(dialog(Component.text("购买 " + it.get("name").getAsString()), body, inputs,
                DialogType.confirmation(
                        button("购买", null, 120, (v, a) -> {
                            Float f = v.getFloat("count");
                            int n = f == null ? 1 : Math.max(1, Math.min(maxN, Math.round(f)));
                            plugin.shopGui.buy(p, it, n, cat, page);
                            Bukkit.getScheduler().runTaskLater(plugin, () -> plugin.shopGui.open(p, cat, page), 2L);
                        }),
                        button("返回", null, 120, (v, a) -> plugin.shopGui.open(p, cat, page)))));
    }
}
