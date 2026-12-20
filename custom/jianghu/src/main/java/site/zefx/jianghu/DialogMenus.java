package site.zefx.jianghu;

import com.google.gson.JsonObject;
import io.papermc.paper.dialog.Dialog;
import io.papermc.paper.registry.data.dialog.ActionButton;
import io.papermc.paper.registry.data.dialog.DialogBase;
import io.papermc.paper.registry.data.dialog.action.DialogAction;
import io.papermc.paper.registry.data.dialog.body.DialogBody;
import io.papermc.paper.registry.data.dialog.type.DialogType;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.event.ClickCallback;
import net.kyori.adventure.text.format.NamedTextColor;
import org.bukkit.Bukkit;
import org.bukkit.Sound;
import org.bukkit.entity.Player;

import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.function.Consumer;

/**
 * 原生 Dialog 主菜单和确认框。
 *
 * <p>商品、精灵、管理员玩家列表这类「大量图标/格子」的界面仍使用原版箱子界面：
 * Dialog 适合按钮、说明和输入框，不适合模拟上千个物品格子。第三方 MCGUI 不再是菜单依赖。
 */
final class DialogMenus {
    private static final ClickCallback.Options OPTS = ClickCallback.Options.builder()
            .uses(1).lifetime(Duration.ofMinutes(10)).build();

    private final JiangHu plugin;

    DialogMenus(JiangHu plugin) {
        this.plugin = plugin;
    }

    /** 旧协议（测试机器人/Via 转换的老客户端）收不到新 Dialog 包时，回退原版箱子菜单。 */
    boolean supported(Player p) {
        if (!plugin.getConfig().getBoolean("native-dialog", true)) return false;
        var viaPlugin = Bukkit.getPluginManager().getPlugin("ViaVersion");
        if (viaPlugin == null) return true;
        // 装了 ViaVersion 时按玩家协议判断：只有和服务器原生协议一致的客户端才用 Dialog，经 Via 转换的旧客户端回退箱子
        try {
            ClassLoader cl = viaPlugin.getClass().getClassLoader(); // 各插件类加载器隔离，必须从 ViaVersion 自己的加载器找
            Class<?> viaCls = Class.forName("com.viaversion.viaversion.api.Via", false, cl);
            Object api = viaCls.getMethod("getAPI").invoke(null);
            Class<?> apiCls = Class.forName("com.viaversion.viaversion.api.ViaAPI", false, cl);
            Object serverVersion = apiCls.getMethod("getServerVersion").invoke(api);
            Class<?> spvCls = Class.forName("com.viaversion.viaversion.api.protocol.version.ServerProtocolVersion", false, cl);
            int nativeVersion = (int) spvCls.getMethod("highestSupportedVersion").invoke(serverVersion);
            Object playerVersion = apiCls.getMethod("getPlayerProtocolVersion", java.util.UUID.class).invoke(api, p.getUniqueId());
            Class<?> pvCls = Class.forName("com.viaversion.viaversion.api.protocol.version.ProtocolVersion", false, cl);
            int version = (int) pvCls.getMethod("getVersion").invoke(playerVersion);
            return version >= nativeVersion;
        } catch (Throwable ignored) {
            return false; // 判断不了就回退箱子，保持旧行为
        }
    }

    private static Component text(String s, NamedTextColor color) {
        return Component.text(s, color);
    }

    private static DialogBody line(String s) {
        return DialogBody.plainMessage(Component.text(s, NamedTextColor.GRAY));
    }

    private ActionButton button(String label, String tip, NamedTextColor color, Runnable action) {
        Component labelComponent = Component.text(label, color == null ? NamedTextColor.WHITE : color);
        Component tipComponent = tip == null ? null : Component.text(tip, NamedTextColor.GRAY);
        return ActionButton.create(labelComponent, tipComponent, 170, DialogAction.customClick((view, audience) -> {
            if (!(audience instanceof Player player)) return;
            Bukkit.getScheduler().runTask(plugin, () -> {
                player.playSound(player.getLocation(), Sound.UI_BUTTON_CLICK, 0.35f, 1.15f);
                action.run();
            });
        }, OPTS));
    }

    private void later(Player p, Runnable r) {
        Bukkit.getScheduler().runTaskLater(plugin, () -> {
            if (p.isOnline()) r.run();
        }, 2L);
    }

    private void command(Player p, String command) {
        plugin.run(p, command);
    }

    private void chest(Player p, Consumer<Player> open) {
        later(p, () -> open.accept(p));
    }

    void openMain(Player p) {
        JsonObject c = plugin.cache.get(p.getUniqueId());
        List<DialogBody> body = new ArrayList<>();
        if (c == null) {
            body.add(line("正在和网页同步，等级和金币稍后显示…"));
        } else {
            JsonObject rank = plugin.rank(c.get("level").getAsInt());
            String rankName = rank == null ? "" : rank.get("name").getAsString();
            body.add(line("Lv." + c.get("level").getAsInt() + " " + rankName
                    + " · 专注 " + String.format("%.1f", c.get("hours").getAsDouble()) + " 小时"));
            body.add(line("今天 " + c.get("today").getAsInt() + " 分钟 · 连续 " + c.get("streak").getAsInt() + " 天"
                    + " · 金币 " + c.get("coins").getAsInt()));
            if (c.has("next") && !c.get("next").isJsonNull()) {
                JsonObject next = c.getAsJsonObject("next");
                double left = next.get("hours").getAsDouble() - c.get("hours").getAsDouble();
                body.add(line(String.format("距「%s」还差 %.1f 小时", next.get("name").getAsString(), Math.max(0, left))));
            }
            long runUntil = c.has("running") ? c.get("running").getAsLong() : 0;
            if (runUntil > System.currentTimeMillis()) {
                long mins = Math.max(1, (runUntil - System.currentTimeMillis() + 59_999) / 60_000);
                body.add(DialogBody.plainMessage(text("专注中 · 还剩 " + mins + " 分钟", NamedTextColor.AQUA)));
            }
        }

        List<ActionButton> buttons = new ArrayList<>();
        buttons.add(button("专注 / 网页", "打开专注网页和登录链接", NamedTextColor.AQUA, () -> plugin.sendWeb(p)));
        buttons.add(button("商店", "用金币购买物资", NamedTextColor.GREEN, () -> chest(p, x -> plugin.shopGui.openDefault(x))));
        buttons.add(button("等级奖励", "查看各等级解锁内容", NamedTextColor.WHITE, () -> chest(p, x -> plugin.menuGui.openLevels(x, 0))));
        if (plugin.spirits != null) {
            buttons.add(button("精灵伙伴", "结契、召唤和精灵技能", NamedTextColor.AQUA, () -> chest(p, plugin.menuGui::openSpirits)));
        }
        if (plugin.worldEvents != null) {
            buttons.add(button("世界事件", "当前事件和四个事件规则", NamedTextColor.GOLD, () -> chest(p, plugin.menuGui::openEvents)));
        }

        buttons.add(button("回城", "回到出生点", null, () -> command(p, "spawn")));
        buttons.add(button("回家", "有多个家时列出选择", null, () -> command(p, "home")));
        buttons.add(button("设家", "把当前位置设为家", null, () -> plugin.menuGui.confirm(p,
                plugin.homeNames(p).contains("home") ? "覆盖原来的家？" : "把脚下设成家？",
                () -> command(p, "sethome"), () -> openMain(p))));
        buttons.add(button("传送玩家", "向在线玩家发送传送请求", null, () -> chest(p, plugin.menuGui::openTpa)));
        buttons.add(button("接受传送", null, NamedTextColor.GREEN, () -> command(p, "tpaccept")));
        buttons.add(button("拒绝传送", null, NamedTextColor.RED, () -> command(p, "tpdeny")));

        feature(p, buttons, "simplebackpack.use", "随身背包", "bp");
        feature(p, buttons, "essentials.workbench", "工作台", "wb");
        feature(p, buttons, "essentials.enderchest", "末影箱", "ec");
        feature(p, buttons, "essentials.anvil", "铁砧", "anvil");
        feature(p, buttons, "essentials.repair", "修理手上物品", "repair");
        feature(p, buttons, "essentials.feed", "吃饱", "feed");
        feature(p, buttons, "essentials.heal", "回满血", "heal");

        feature(p, buttons, "GSit.Sit", "坐下", "sit");
        feature(p, buttons, "GSit.Lay", "躺下", "lay");
        feature(p, buttons, "GSit.Crawl", "爬行", "crawl");

        if (plugin.twilight != null) {
            buttons.add(button("暮色世界", "查看暮色世界说明", NamedTextColor.GOLD, () -> plugin.twilight.sendGuide(p)));
        }
        if (AdminMode.listed(p.getName())) {
            boolean on = plugin.adminMode.isOn(p);
            buttons.add(button(on ? "关闭管理模式" : "开启管理模式",
                    on ? "撤掉 OP 并切回普通状态" : "开启后成为 OP，全服会有提示",
                    on ? NamedTextColor.GOLD : NamedTextColor.RED, () -> {
                        if (on) plugin.adminMode.disable(p);
                        else plugin.menuGui.confirm(p, "开启管理模式（成为 OP）？",
                                () -> plugin.adminMode.enable(p), () -> openMain(p));
                    }));
            if (AdminMode.active(p)) {
                buttons.add(button("管理员面板", "玩家、世界、月相和暮色管理", NamedTextColor.GOLD,
                        () -> chest(p, plugin.menuGui::openAdmin)));
            }
        }

        Dialog dialog = Dialog.create(f -> f.empty()
                .base(DialogBase.builder(text("迷你世界菜单", NamedTextColor.YELLOW))
                        .canCloseWithEscape(true)
                        .afterAction(DialogBase.DialogAfterAction.CLOSE)
                        .body(body)
                        .build())
                .type(DialogType.multiAction(buttons).build()));
        p.showDialog(dialog);
    }

    private void feature(Player p, List<ActionButton> buttons, String permission, String label, String command) {
        if (p.hasPermission(permission)) {
            buttons.add(button(label, null, null, () -> command(p, command)));
            return;
        }
        int level = plugin.menuGui.unlockLevel(permission);
        String tip = level > 0 ? "Lv." + level + " 解锁" : "当前还未解锁";
        buttons.add(button(label + " 🔒", tip, NamedTextColor.DARK_GRAY, () -> {
            JiangHu.msg(p, "&7" + label + (level > 0 ? " 在 Lv." + level + " 解锁" : " 还没解锁"));
            p.playSound(p.getLocation(), Sound.ENTITY_VILLAGER_NO, 0.5f, 1f);
        }));
    }

    void confirm(Player p, String title, Runnable yes, Runnable no) {
        Dialog dialog = Dialog.create(f -> f.empty()
                .base(DialogBase.builder(Component.text(title, NamedTextColor.YELLOW))
                        .canCloseWithEscape(true)
                        .afterAction(DialogBase.DialogAfterAction.CLOSE)
                        .body(List.of(line("请确认这次操作。")))
                        .build())
                .type(DialogType.confirmation(
                        button("确定", null, NamedTextColor.GREEN, yes),
                        button("取消", null, NamedTextColor.RED, no))));
        p.showDialog(dialog);
    }
}
