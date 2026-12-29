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
 * 原生 Dialog 菜单：主页 + 家、领地、玩家、传送、飞行外观、随身工具、消息设置等子页。
 *
 * <p>家来自 Essentials（可多个），领地来自 GriefPrevention（可多块）；敏感操作都有二次确认。
 * 旧协议客户端回退箱子菜单 {@link MenuGui}。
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

    static DialogBody line(String s) {
        return DialogBody.plainMessage(Component.text(s, NamedTextColor.GRAY));
    }

    ActionButton button(String label, String tip, NamedTextColor color, Runnable action) {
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

    void later(Player p, Runnable r) {
        Bukkit.getScheduler().runTaskLater(plugin, () -> {
            if (p.isOnline()) r.run();
        }, 3L);
    }

    private void command(Player p, String command) {
        plugin.run(p, command);
    }

    private void commandThen(Player p, String command, Runnable reopen) {
        command(p, command);
        later(p, reopen);
    }

    private void resultThen(Player p, String result, Runnable reopen) {
        if (result != null) JiangHu.msg(p, (result.startsWith("已") ? "&a" : "&e") + result);
        later(p, reopen);
    }

    void chest(Player p, Consumer<Player> open) {
        later(p, () -> open.accept(p));
    }

    void show(Player p, String title, List<DialogBody> body, List<ActionButton> buttons) {
        Dialog dialog = Dialog.create(f -> f.empty()
                .base(DialogBase.builder(text(title, NamedTextColor.YELLOW))
                        .canCloseWithEscape(true)
                        .afterAction(DialogBase.DialogAfterAction.CLOSE)
                        .body(body)
                        .build())
                .type(DialogType.multiAction(buttons).build()));
        p.showDialog(dialog);
    }

    // ---------- 主菜单 ----------
    void openMain(Player p) {
        long now = System.currentTimeMillis();
        JsonObject c = plugin.cache.get(p.getUniqueId());
        List<DialogBody> body = new ArrayList<>();
        if (c == null) {
            body.add(line("正在和网页同步，等级和金币稍后显示…"));
        } else {
            JsonObject rank = plugin.rank(c.get("level").getAsInt());
            String rankName = rank == null ? "" : rank.get("name").getAsString();
            body.add(line("Lv." + c.get("level").getAsInt() + " " + rankName
                    + " · 专注 " + String.format("%.1f", c.get("hours").getAsDouble()) + " 小时"));
            body.add(line("今天 " + c.get("today").getAsInt() + " 分钟 · 连续 " + JiangHu.streakDays(c) + " 天"
                    + " · 金币 " + c.get("coins").getAsInt()));
            body.add(line(JiangHu.streakLine(c)));
            JsonObject unlock = plugin.nextUnlockOf(c);
            if (c.has("next") && !c.get("next").isJsonNull()) {
                JsonObject next = c.getAsJsonObject("next");
                // 紧邻下一级本身有奖励时，下一级解锁行已经写了等级名和还差小时，不再重复一行
                boolean sameAsUnlock = unlock != null && unlock.has("name") && unlock.has("hours")
                        && next.has("name") && next.has("hours")
                        && unlock.get("name").getAsString().equals(next.get("name").getAsString())
                        && Math.abs(unlock.get("hours").getAsDouble() - next.get("hours").getAsDouble()) < 1e-6;
                if (!sameAsUnlock) {
                    double left = next.get("hours").getAsDouble() - c.get("hours").getAsDouble();
                    body.add(line(String.format("距「%s」还差 %.1f 小时", next.get("name").getAsString(), Math.max(0, left))));
                }
            }
            body.add(line(JiangHu.nextUnlockLine(c, unlock)
                    .replace("下一级解锁：", "下一级 ")
                    .replace(" · ", "·")
                    .replace("（还差 ", "（差")
                    .replace(" 小时）", "小时）")));
            long mins = JiangHu.focusRemainingMinutes(c, now);
            if (mins > 0) {
                String label = JiangHu.focusLabel(c);
                body.add(DialogBody.plainMessage(text(
                        label.isEmpty() ? "专注中 · 还剩 " + mins + " 分钟" : "专注中 · " + label + " · 还剩 " + mins + " 分钟",
                        NamedTextColor.AQUA)));
            }
        }
        ReviveManager.Snapshot rs = plugin.revives == null ? null : plugin.revives.snapshot(p.getUniqueId());
        if (rs != null) {
            body.add(line("今日复活：剩 " + rs.remaining() + " 次 · 番茄 " + rs.tomatoes() + " 个"
                    + (rs.locked() ? "（已用完锁定）" : "")));
        }
        body.add(line(plugin.onlineSummary(now)));

        List<ActionButton> buttons = new ArrayList<>();
        buttons.add(button("专注 / 网页", "打开专注网页和登录链接", NamedTextColor.AQUA, () -> plugin.sendWeb(p)));
        buttons.add(button("新手指南", "6 步上手：专注、家、等级、领地、暮色、事件", NamedTextColor.AQUA, () -> openGuide(p)));
        if (rs != null) {
            buttons.add(button("今日复活", "今日复活：剩 " + rs.remaining() + " 次 · 番茄 " + rs.tomatoes() + " 个"
                    + (rs.locked() ? "（已用完锁定）" : ""), NamedTextColor.GOLD, () -> openRevive(p)));
        }
        buttons.add(button("商店", "用金币购买物资", NamedTextColor.GREEN, () -> chest(p, x -> plugin.shopGui.openDefault(x))));
        buttons.add(button("等级奖励", "查看各等级解锁内容", NamedTextColor.WHITE, () -> chest(p, x -> plugin.menuGui.openLevels(x, 0))));
        if (plugin.spirits != null) {
            buttons.add(button("精灵伙伴", "结契、召唤和精灵技能", NamedTextColor.AQUA, () -> chest(p, plugin.menuGui::openSpirits)));
        }
        if (plugin.worldEvents != null) {
            buttons.add(button("世界事件", "当前事件和四个事件规则", NamedTextColor.GOLD, () -> chest(p, plugin.menuGui::openEvents)));
        }
        if (plugin.rumors != null) {
            buttons.add(button("传闻奇遇", "绿宝石向行商买传闻纸条，按模糊线索去主世界找营地", NamedTextColor.GOLD, () -> plugin.rumors.openRumorsUi(p)));
        }
        if (plugin.villages != null) {
            buttons.add(button("文化村庄", "文化档案、村庄、捐赠和传送", NamedTextColor.GOLD, () -> plugin.villages.openHome(p)));
        }
        if (plugin.parkour != null) {
            buttons.add(button("跑酷世界", "单人计时、练习、竞速", NamedTextColor.GOLD, () -> plugin.parkour.openMenu(p)));
        }
        if (plugin.toolForge != null) {
            buttons.add(button("匠造台", "用材料做部件，拼出自己属性的镐、剑、斧、锹", NamedTextColor.GOLD, () -> chest(p, plugin.toolForge::openHome)));
        }
        if (plugin.villageHall != null) {
            buttons.add(button("村公所", "收集包、出货箱和村长的每日求助", NamedTextColor.GREEN, () -> chest(p, plugin.villageHall::openHome)));
        }
        buttons.add(button("我的家", "回家、新建家、改名、删除（可多个）", NamedTextColor.GREEN, () -> openHomes(p)));
        buttons.add(button("我的领地", "查看全部领地、信任、改名、放弃领地", NamedTextColor.GOLD, () -> openClaims(p)));
        buttons.add(button("在线玩家", "传送、叫人过来、私聊、信任", NamedTextColor.WHITE, () -> openPlayers(p)));
        buttons.add(button("传送与回城", "回城、返回上一个位置、接受/拒绝传送", NamedTextColor.WHITE, () -> openTravel(p)));
        buttons.add(button("飞行与外观", "飞行速度、飞行券、粒子尾迹、称号", NamedTextColor.WHITE, () -> openStyle(p)));
        buttons.add(button("随身工具", "背包、工作台、末影箱、铁砧、修理、吃喝、动作", NamedTextColor.WHITE, () -> openTools(p)));
        if (plugin.militia != null) {
            buttons.add(button("民兵号令", "民兵驻守、两点巡逻、集结跟随与号令号角", NamedTextColor.GOLD, () -> plugin.militia.openHubUi(p)));
        }
        buttons.add(button("消息与设置", "技能、看信、写信、网页密码", NamedTextColor.WHITE, () -> openMisc(p)));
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
        show(p, "迷你世界菜单", body, buttons);
    }

    // ---------- 传闻奇遇（传闻纸条购买与使用说明） ----------
    void openRumors(Player p) {
        List<DialogBody> body = new ArrayList<>();
        if (plugin.rumors == null) {
            body.add(line("传闻奇遇当前没有启用。"));
        } else {
            for (String s : plugin.rumors.rumorInfoLines(p)) body.add(line(s));
        }
        List<ActionButton> buttons = new ArrayList<>();
        if (plugin.rumors != null && plugin.rumors.isEnabled()) {
            int price = plugin.rumors.priceEmeralds();
            buttons.add(button("购买传闻纸条（" + price + " 绿宝石）",
                    "绿宝石自动从背包扣除；买的是行商打听到的模糊线索，不会直接给精确坐标",
                    NamedTextColor.GREEN, () -> {
                        plugin.rumors.buyNote(p);
                        later(p, () -> openRumors(p));
                    }));
            buttons.add(button("阅读背包里的传闻纸条",
                    "在聊天栏和行动栏显示：从你当前位置出发的大方向、距离区间和你该往左/右怎么转（关掉菜单看）",
                    NamedTextColor.AQUA, () -> plugin.rumors.readFirstNote(p)));
        }
        buttons.add(button("返回主菜单", null, NamedTextColor.GRAY, () -> openMain(p)));
        show(p, "传闻奇遇", body, buttons);
    }

    // ---------- 民兵号令与单兵指挥 ----------
    void openMilitiaHub(Player p) {
        List<DialogBody> body = new ArrayList<>();
        List<ActionButton> buttons = new ArrayList<>();
        if (plugin.militia == null) {
            body.add(line("民兵系统没有启用。"));
        } else {
            int loaded = plugin.militia.countOwnedLoaded(p.getUniqueId());
            int rallying = plugin.militia.countRallyingOwned(p.getUniqueId());
            body.add(line("你的民兵（已加载区块内）" + loaded + " 名 · 集结跟随中 " + rallying + " 名 · 背包号角 " + plugin.militia.countLoadedHorns(p) + " 把"));
            body.add(line("吹号集结范围：周围 " + (int) plugin.militia.rallyRadius() + " 格内你的民兵；远程集结不限当前世界距离。"));
            body.add(line("配方：皮革×2 + 铁锭×1 + 绿宝石×1；也可以直接花绿宝石买。"));
            body.add(line("快捷下令：右键你的民兵单开面板；潜行右键直接驻守到你脚下（再潜行右键取消）。"));
            List<java.util.UUID> near = plugin.militia.nearbyOwnedMilitia(p, 6);
            if (near.isEmpty()) body.add(line("附近已加载区块内暂时没有你的民兵（已加载总数 " + loaded + " 名）。"));
            buttons.add(button("全体远程集结", "当前世界里你所有已加载的民兵都向你靠拢护卫，不限距离", NamedTextColor.GOLD,
                    () -> { plugin.militia.rallyRemote(p); later(p, () -> openMilitiaHub(p)); }));
            buttons.add(button("吹响归位号（结束集结）", "所有正在集结跟随你的民兵各归各位，恢复吹号前驻守/巡逻/常态守卫", NamedTextColor.AQUA,
                    () -> { plugin.militia.menuEndRally(p); later(p, () -> openMilitiaHub(p)); }));
            int hp = plugin.militia.hornEmeraldPrice();
            buttons.add(button("购买号令号角（" + hp + " 绿宝石）", "绿宝石不够时也可按配方自己合成", NamedTextColor.GREEN,
                    () -> { plugin.militia.buyHorn(p); later(p, () -> openMilitiaHub(p)); }));
            for (java.util.UUID id : near) {
                String summary = plugin.militia.militiaSummaryLine(p, id);
                buttons.add(button(summary, "点这里单独给这名民兵下命令", NamedTextColor.WHITE, () -> openMilitia(p, id)));
            }
        }
        buttons.add(button("返回主菜单", null, NamedTextColor.GRAY, () -> openMain(p)));
        show(p, "民兵号令", body, buttons);
    }

    void openMilitia(Player p, java.util.UUID id) {
        if (plugin.militia == null || !plugin.militia.militiaExists(id)) {
            JiangHu.msg(p, "&e这只民兵现在不在已加载区块里");
            openMilitiaHub(p);
            return;
        }
        List<DialogBody> body = new ArrayList<>();
        for (String s : plugin.militia.militiaInfoLines(p, id)) body.add(line(s));
        List<ActionButton> buttons = new ArrayList<>();
        buttons.add(button("驻守在他当前位置", "钉在他现在站的位置不动：弓箭手站墙上/塔楼远程放箭，近战只守岗位周边", NamedTextColor.GREEN,
                () -> plugin.militia.menuOrderAndRefresh(p, id, "stand_here", () -> openMilitia(p, id))));
        buttons.add(button("驻守到我脚下", "驻守点设成你现在站的位置，他自己走回这个岗位守住", NamedTextColor.GREEN,
                () -> plugin.militia.menuOrderAndRefresh(p, id, "stand_at_player", () -> openMilitia(p, id))));
        buttons.add(button("巡逻：从他这到你脚下", "民兵当前位置为 A、你脚下为 B（至少隔 4 格），两点之间往返巡逻，遇敌迎击后回到路线", NamedTextColor.AQUA,
                () -> plugin.militia.menuOrderAndRefresh(p, id, "patrol_here", () -> openMilitia(p, id))));
        buttons.add(button("跟随我（集结护卫）", "只集结这一名民兵在你身边环形散开跟随护卫", NamedTextColor.GOLD,
                () -> plugin.militia.menuOrderAndRefresh(p, id, "follow", () -> openMilitia(p, id))));
        buttons.add(button("结束集结 / 归位", "结束跟随集结，恢复吹号前的驻守/巡逻/常态守卫岗位", NamedTextColor.WHITE,
                () -> plugin.militia.menuOrderAndRefresh(p, id, "unrally", () -> openMilitia(p, id))));
        buttons.add(button("恢复常态守卫", "回到默认行为：围绕据点（钟/床/家）分散巡逻，发现怪物自动迎击", NamedTextColor.WHITE,
                () -> plugin.militia.menuOrderAndRefresh(p, id, "guard", () -> openMilitia(p, id))));
        buttons.add(button("把据点设在我脚下", "把这里设成他的新「家/据点」，恢复常态守卫围绕这里巡逻（以后搬家有用）", NamedTextColor.YELLOW,
                () -> plugin.militia.menuOrderAndRefresh(p, id, "set_home", () -> openMilitia(p, id))));
        buttons.add(button("返回民兵列表", null, NamedTextColor.GRAY, () -> openMilitiaHub(p)));
        show(p, "民兵指令", body, buttons);
    }

    // ---------- 今日复活 ----------
    void openRevive(Player p) {
        List<DialogBody> body = new ArrayList<>();
        ReviveManager rm = plugin.revives;
        if (rm == null) {
            body.add(line("每日复活没有启用。"));
        } else {
            ReviveManager.Snapshot rs = rm.snapshot(p.getUniqueId());
            body.add(DialogBody.plainMessage(text("今日复活：剩 " + rs.remaining() + " 次 · 番茄 " + rs.tomatoes() + " 个"
                    + (rs.locked() ? "（已用完锁定）" : ""), NamedTextColor.YELLOW)));
            body.add(line("今天（" + rs.day() + "）· " + (rs.locked() ? "已用完锁定" : "未锁定")));
            body.add(line("每天基础 " + rm.dailyLives() + " 次 + 番茄 " + rs.tomatoes() + " 次 − 已用 " + rs.used() + " 次"));
            body.add(line(rs.locked()
                    ? "完成番茄后重新登录，自动扣 1 个进服。"
                    : "次数用完后死亡会被踢出并锁定。"));
            body.add(line("番茄当天 +1：25 分钟=1、45 分钟=2"));
            body.add(line("60 分钟=3、90 分钟=4"));
            body.add(line("每天 0 点刷新，未用完的番茄作废。"));
        }
        List<ActionButton> buttons = new ArrayList<>();
        buttons.add(button("打开专注网页", "把专注网页链接和设置网页密码入口发到聊天栏", NamedTextColor.AQUA, () -> plugin.sendWeb(p)));
        buttons.add(button("返回主菜单", null, NamedTextColor.GRAY, () -> openMain(p)));
        show(p, "今日复活", body, buttons);
    }

    // ---------- 新手指南 ----------
    void openGuide(Player p) {
        int twLv = plugin.twilight != null ? plugin.twilight.minLevel() : plugin.getConfig().getInt("twilight.min-level", 20);
        List<DialogBody> body = List.of(
                line("1. 专注网页：游戏ID+密码登录开番茄钟。"),
                line("专注换等级金币；下方可设网页密码。"),
                line("2. 设家：在我的家点「在脚下新建家」。"),
                line("3. 等级奖励：升级解锁新功能和金币。"),
                line("4. 圈地并信任：金铲子右键两个对角圈地。"),
                line("5. 暮色门 Lv." + twLv + "：2×2水+12花+扔钻石。"),
                line("6. 世界事件：看当前事件和规则。"));
        List<ActionButton> buttons = new ArrayList<>();
        buttons.add(button("1. 打开专注网页", "把专注网页链接和 [设置网页密码] 发到聊天栏", NamedTextColor.AQUA, () -> plugin.sendWeb(p)));
        buttons.add(button("设置网页密码", "在游戏里设置或修改网页登录密码", NamedTextColor.AQUA, () -> plugin.dialogs().openWebPassword(p)));
        buttons.add(button("2. 设第一个家", "打开我的家，在脚下新建家", NamedTextColor.GREEN, () -> openHomes(p)));
        buttons.add(button("3. 看等级奖励", "查看每一级解锁什么", NamedTextColor.WHITE, () -> chest(p, x -> plugin.menuGui.openLevels(x, 0))));
        buttons.add(button("4. 圈地并信任朋友", "圈地方法、我的领地和信任朋友", NamedTextColor.GOLD, () -> openClaims(p)));
        if (plugin.twilight != null) {
            buttons.add(button("5. 暮色世界怎么去", "暮色门建法和 Lv." + twLv + " 解锁说明", NamedTextColor.GOLD, () -> plugin.twilight.sendGuide(p)));
        } else {
            buttons.add(button("5. 暮色世界（未启用）", null, NamedTextColor.DARK_GRAY, () -> JiangHu.msg(p, "&7暮色世界没有启用")));
        }
        if (plugin.worldEvents != null) {
            buttons.add(button("6. 看世界事件", "当前事件和四个事件的规则", NamedTextColor.GOLD, () -> chest(p, plugin.menuGui::openEvents)));
        } else {
            buttons.add(button("6. 世界事件（未启用）", null, NamedTextColor.DARK_GRAY, () -> JiangHu.msg(p, "&7世界事件没有启用")));
        }
        buttons.add(button("返回主菜单", null, NamedTextColor.GRAY, () -> openMain(p)));
        show(p, "新手指南", body, buttons);
    }

    // ---------- 家（Essentials 多个） ----------
    void openHomes(Player p) {
        List<JiangHu.HomeInfo> homes = plugin.homes(p);
        int max = plugin.maxHomes(p);
        List<DialogBody> body = new ArrayList<>();
        body.add(line(max < 0 ? "家数量不限，已设 " + homes.size() + " 个。"
                : "最多 " + max + " 个家，已设 " + homes.size() + " 个（升级能解锁更多）。"));
        if (homes.isEmpty()) {
            body.add(line("还没有家，点下面「在脚下新建家」设置第一个家。"));
        } else {
            for (JiangHu.HomeInfo h : homes) {
                body.add(DialogBody.plainMessage(text(h.name() + " · " + JiangHu.locText(h.location()), NamedTextColor.WHITE)));
            }
        }
        List<ActionButton> buttons = new ArrayList<>();
        for (JiangHu.HomeInfo h : homes) {
            buttons.add(button("回家：" + h.name(), JiangHu.locText(h.location()), NamedTextColor.GREEN,
                    () -> command(p, "home " + h.name())));
        }
        if (!homes.isEmpty()) {
            buttons.add(button("管理我的家…", "把某个家改到脚下、重命名或删除", NamedTextColor.WHITE, () -> openHomeManage(p)));
        }
        if (max < 0 || homes.size() < max) {
            String next = plugin.nextHomeName(p);
            buttons.add(button("在脚下新建家：" + next, "当前位置会保存为新的家", NamedTextColor.AQUA,
                    () -> plugin.menuGui.confirm(p, "把脚下设成新家「" + next + "」？",
                            () -> commandThen(p, "sethome " + next, () -> openHomes(p)),
                            () -> openHomes(p))));
        } else {
            buttons.add(button("家已满（" + max + "/" + max + "）", "升级会解锁更多家", NamedTextColor.DARK_GRAY,
                    () -> JiangHu.msg(p, "&7家已满：最多 " + max + " 个家，升级会解锁更多")));
        }
        buttons.add(button("返回主菜单", null, NamedTextColor.GRAY, () -> openMain(p)));
        show(p, "我的家", body, buttons);
    }

    private void openHomeManage(Player p) {
        List<JiangHu.HomeInfo> homes = plugin.homes(p);
        List<DialogBody> body = List.of(line("选一个家：改成脚下（覆盖原位置）、重命名或删除。"));
        List<ActionButton> buttons = new ArrayList<>();
        for (JiangHu.HomeInfo h : homes) {
            buttons.add(button("管理：" + h.name(), JiangHu.locText(h.location()), NamedTextColor.WHITE, () -> openHomeDetail(p, h.name())));
        }
        buttons.add(button("返回我的家", null, NamedTextColor.GRAY, () -> openHomes(p)));
        show(p, "管理我的家", body, buttons);
    }

    private void openHomeDetail(Player p, String name) {
        JiangHu.HomeInfo found = null;
        for (JiangHu.HomeInfo h : plugin.homes(p)) if (h.name().equalsIgnoreCase(name)) { found = h; break; }
        if (found == null) {
            JiangHu.msg(p, "&7这个家已经不在了");
            openHomes(p);
            return;
        }
        final JiangHu.HomeInfo h = found;
        List<DialogBody> body = List.of(
                DialogBody.plainMessage(text("家「" + h.name() + "」", NamedTextColor.WHITE)),
                line("位置：" + JiangHu.locText(h.location())));
        List<ActionButton> buttons = new ArrayList<>();
        buttons.add(button("回去", JiangHu.locText(h.location()), NamedTextColor.GREEN, () -> command(p, "home " + h.name())));
        buttons.add(button("改成脚下位置", "原来的位置会被覆盖", NamedTextColor.AQUA,
                () -> plugin.menuGui.confirm(p, "把家「" + h.name() + "」改到脚下（覆盖原位置）？",
                        () -> commandThen(p, "sethome " + h.name(), () -> openHomes(p)),
                        () -> openHomeDetail(p, h.name()))));
        buttons.add(button("重命名", "给这个家换个名字", NamedTextColor.WHITE,
                () -> plugin.dialogs().promptRenameHome(p, h.name(), () -> openHomes(p))));
        buttons.add(button("删除这个家", "删除后不能恢复", NamedTextColor.RED,
                () -> plugin.menuGui.confirm(p, "删除家「" + h.name() + "」？",
                        () -> commandThen(p, "delhome " + h.name(), () -> openHomes(p)),
                        () -> openHomeDetail(p, h.name()))));
        buttons.add(button("返回管理", null, NamedTextColor.GRAY, () -> openHomeManage(p)));
        buttons.add(button("返回我的家", null, NamedTextColor.GRAY, () -> openHomes(p)));
        show(p, "家 · " + h.name(), body, buttons);
    }

    // ---------- 领地（GriefPrevention 多块） ----------
    void openClaims(Player p) {
        JiangHu.ClaimOverview over = plugin.claimOverview(p);
        List<DialogBody> body = new ArrayList<>();
        body.add(line("圈地：拿金铲子右键领地的两个对角；木棍右键看边界。"));
        body.add(line(plugin.claimStatus(p)));
        if (over.remaining() >= 0) body.add(line("还能圈 " + over.remaining() + " 格（专注升级会给更多）。"));
        else body.add(line("读取领地数据失败（没有安装领地插件？）"));
        int n = over.claims().size();
        body.add(DialogBody.plainMessage(text("我的领地（" + n + " 块）", NamedTextColor.WHITE)));
        int shown = 0;
        for (int i = 0; i < over.claims().size() && i < 12; i++, shown++) {
            JiangHu.ClaimInfo cl = over.claims().get(i);
            body.add(line((i + 1) + ". " + (cl.name() != null ? "「" + cl.name() + "」 " : "")
                    + (cl.sub() ? "子领地·" : "") + cl.world() + " (" + cl.centerX() + ", " + cl.centerZ() + ") "
                    + cl.width() + "×" + cl.length() + " · " + cl.area() + " 格"));
        }
        if (n > shown) body.add(line("……还有 " + (n - shown) + " 块没列出"));
        if (n == 0) body.add(line("还没有领地"));
        body.add(line("下面「谁有权限」「爆炸开关」「放弃」都作用于你脚下的领地。"));

        List<ActionButton> buttons = new ArrayList<>();
        buttons.add(button("谁有权限", "列出脚下领地的信任名单", NamedTextColor.WHITE, () -> command(p, "trustlist")));
        buttons.add(button("爆炸开关", "切换脚下领地是否允许苦力怕/TNT 破坏", NamedTextColor.WHITE,
                () -> plugin.menuGui.confirm(p, "切换脚下领地的爆炸开关？", () -> {
                    command(p, "claimexplosions");
                    later(p, () -> openClaims(p));
                }, () -> openClaims(p))));
        buttons.add(button("信任玩家…", "在在线玩家列表里选人信任/取消信任", NamedTextColor.WHITE, () -> openPlayers(p)));
        if (n > 0) {
            buttons.add(button("重命名领地…", "给某一块领地起名字", NamedTextColor.WHITE, () -> openClaimRename(p)));
        }
        buttons.add(button("放弃脚下这块", "放弃脚下的领地或子领地（连同它下面的子领地）", NamedTextColor.RED,
                () -> plugin.menuGui.confirm(p, "放弃脚下的领地（连同它下面的子领地）？格子会退回", () -> {
                    resultThen(p, plugin.abandonClaim(p, false), () -> openClaims(p));
                }, () -> openClaims(p))));
        if (n > 0) {
            buttons.add(button("放弃全部领地（" + n + " 块）", "所有领地都会被放弃，格子退回", NamedTextColor.RED,
                    () -> plugin.menuGui.confirm(p, "放弃你所有的 " + n + " 块领地？格子会退回",
                            () -> resultThen(p, plugin.abandonClaim(p, true), () -> openClaims(p)),
                            () -> openClaims(p))));
        } else {
            buttons.add(button("放弃全部领地", "你还没有领地", NamedTextColor.DARK_GRAY,
                    () -> JiangHu.msg(p, "&7你还没有领地")));
        }
        buttons.add(button("卡住了（传出去）", "被卡在别人的领地里/领地内出不去时用", NamedTextColor.WHITE, () -> command(p, "trapped")));
        buttons.add(button("返回主菜单", null, NamedTextColor.GRAY, () -> openMain(p)));
        show(p, "我的领地", body, buttons);
    }

    private void openClaimRename(Player p) {
        JiangHu.ClaimOverview over = plugin.claimOverview(p);
        List<DialogBody> body = new ArrayList<>();
        body.add(line(over.claims().isEmpty() ? "还没有领地。" : "选一块领地改名（子领地也可以单独改）。"));
        List<ActionButton> buttons = new ArrayList<>();
        int shown = 0;
        for (int i = 0; i < over.claims().size() && i < 12; i++) {
            JiangHu.ClaimInfo cl = over.claims().get(i);
            shown++;
            String name = (cl.name() != null ? "「" + cl.name() + "」" : "")
                    + (cl.sub() ? "子领地·" : "") + cl.world() + " (" + cl.centerX() + ", " + cl.centerZ() + ")";
            String target = cl.world() + " (" + cl.centerX() + ", " + cl.centerZ() + ")" + (cl.sub() ? "（子领地）" : "");
            buttons.add(button((i + 1) + ". " + name, "点一下改名", NamedTextColor.WHITE,
                    () -> plugin.dialogs().promptRenameClaim(p, cl.id(), cl.name(), target, () -> openClaims(p))));
        }
        if (over.claims().size() > shown) body.add(line("……还有 " + (over.claims().size() - shown) + " 块没列出"));
        buttons.add(button("返回我的领地", null, NamedTextColor.GRAY, () -> openClaims(p)));
        show(p, "重命名领地", body, buttons);
    }

    // ---------- 在线玩家 ----------
    void openPlayers(Player p) {
        long now = System.currentTimeMillis();
        List<Player> others = new ArrayList<>();
        for (Player o : Bukkit.getOnlinePlayers()) if (!o.equals(p)) others.add(o);
        List<DialogBody> body = new ArrayList<>();
        body.add(line("在线玩家 " + others.size() + " 人（不含自己）。点名字可以传送、叫过来、私聊、信任/取消信任。"));
        List<ActionButton> buttons = new ArrayList<>();
        int count = 0;
        for (Player o : others) {
            if (count++ >= 20) break;
            JsonObject c = plugin.cache.get(o.getUniqueId());
            String base = c == null ? "" : "Lv." + c.get("level").getAsInt() + " · ";
            String status = JiangHu.focusStatus(c, now);
            String tip = (status.isEmpty() ? base : base + status + " · ") + "点击查看操作";
            buttons.add(button(o.getName(), tip, NamedTextColor.WHITE, () -> openPlayer(p, o.getName())));
        }
        if (others.isEmpty()) body.add(line("现在没有其他玩家在线。"));
        else if (others.size() > 20) body.add(line("……还有 " + (others.size() - 20) + " 人没列出"));
        buttons.add(button("接受传送", "同意别人的传送请求", NamedTextColor.GREEN, () -> command(p, "tpaccept")));
        buttons.add(button("拒绝传送", "拒绝别人的传送请求", NamedTextColor.RED, () -> command(p, "tpdeny")));
        buttons.add(button("附近的人", "看看谁在附近", NamedTextColor.WHITE, () -> command(p, "near")));
        buttons.add(button("返回主菜单", null, NamedTextColor.GRAY, () -> openMain(p)));
        show(p, "在线玩家", body, buttons);
    }

    private void openPlayer(Player p, String name) {
        Player target = Bukkit.getPlayerExact(name);
        if (target == null) {
            JiangHu.msg(p, "&7" + name + " 已经下线了");
            openPlayers(p);
            return;
        }
        JsonObject c = plugin.cache.get(target.getUniqueId());
        List<DialogBody> body = new ArrayList<>();
        body.add(DialogBody.plainMessage(text(target.getName() + (c == null ? "" : " · Lv." + c.get("level").getAsInt())
                + " · " + JiangHu.locText(target.getLocation()), NamedTextColor.WHITE)));
        boolean own = plugin.inOwnClaim(p);
        body.add(line(own ? "你现在站在自己的领地里：「信任」「取消信任」只作用于脚下这块领地，只在需要时给。"
                : "你现在不在自己的领地里。菜单的信任/取消信任要先站到自己的领地里（只作用于脚下这块）；站在外面直接输入 /trust 名字 会影响你所有领地。"));
        List<ActionButton> buttons = new ArrayList<>();
        buttons.add(button("传送到他（tpa）", "向他发送传送请求", NamedTextColor.GREEN, () -> command(p, "tpa " + target.getName())));
        buttons.add(button("叫他过来（tpahere）", "请他传送到你这里", NamedTextColor.GREEN, () -> command(p, "tpahere " + target.getName())));
        buttons.add(button("私聊", "在对话框里输入消息", NamedTextColor.AQUA, () -> plugin.dialogs().openMsg(p, target.getName())));
        buttons.add(button("信任（脚下领地）", own ? "给他你脚下领地的权限" : "要先站到自己的领地里", own ? NamedTextColor.GOLD : NamedTextColor.DARK_GRAY,
                () -> askTrust(p, target.getName(), true)));
        buttons.add(button("取消信任", own ? "取消他对你脚下领地的权限" : "要先站到自己的领地里", own ? NamedTextColor.RED : NamedTextColor.DARK_GRAY,
                () -> askTrust(p, target.getName(), false)));
        buttons.add(button("返回玩家列表", null, NamedTextColor.GRAY, () -> openPlayers(p)));
        buttons.add(button("返回主菜单", null, NamedTextColor.GRAY, () -> openMain(p)));
        show(p, "玩家 · " + target.getName(), body, buttons);
    }

    private void askTrust(Player p, String target, boolean grant) {
        if (!plugin.inOwnClaim(p)) {
            JiangHu.msg(p, "&e先站到自己的领地里面再" + (grant ? "信任" : "取消信任")
                    + "（菜单只作用于脚下这块领地；站在外面直接输入命令会影响所有领地）");
            later(p, () -> openPlayer(p, target));
            return;
        }
        plugin.menuGui.confirm(p, grant ? "给 " + target + " 你脚下领地的权限？" : "取消 " + target + " 对你脚下领地的权限？",
                () -> {
                    String r = plugin.trustAtFoot(p, target, grant);
                    if (r != null) JiangHu.msg(p, "&e" + r);
                    later(p, () -> openPlayer(p, target));
                }, () -> openPlayer(p, target));
    }

    // ---------- 传送 ----------
    void openTravel(Player p) {
        List<DialogBody> body = List.of(line("所有传送共用冷却（等级越高越短），成功传送后才开始计时。"));
        List<ActionButton> buttons = new ArrayList<>();
        buttons.add(button("回城", "回到出生点", NamedTextColor.WHITE, () -> command(p, "spawn")));
        feature(p, buttons, "essentials.back", "返回上个位置", "传送或死亡前的位置", "back");
        buttons.add(button("接受传送", "同意别人的传送请求", NamedTextColor.GREEN, () -> command(p, "tpaccept")));
        buttons.add(button("拒绝传送", "拒绝别人的传送请求", NamedTextColor.RED, () -> command(p, "tpdeny")));
        buttons.add(button("附近的人", "看看谁在附近", NamedTextColor.WHITE, () -> command(p, "near")));
        buttons.add(button("传送到玩家…", "从在线玩家列表里选人", NamedTextColor.WHITE, () -> openPlayers(p)));
        buttons.add(button("我的家…", "回家、新建家、管理家", NamedTextColor.WHITE, () -> openHomes(p)));
        buttons.add(button("返回主菜单", null, NamedTextColor.GRAY, () -> openMain(p)));
        show(p, "传送与回城", body, buttons);
    }

    // ---------- 飞行与外观 ----------
    void openStyle(Player p) {
        JsonObject c = plugin.cache.get(p.getUniqueId());
        int fc = c == null ? 0 : c.get("fly_claim").getAsInt();
        int fg = c == null ? 0 : c.get("fly_global").getAsInt();
        List<DialogBody> body = new ArrayList<>();
        body.add(line("飞行速度：" + Gameplay.fmt(plugin.gameplay.chosenFly(p)) + " 倍（上限 "
                + Gameplay.fmt(plugin.gameplay.maxFlyMultiplier(p)) + " 倍，每 10 级 +0.5，满级 3 倍）"));
        body.add(line("领地飞行券 ×" + fc + " · 全图飞行券 ×" + fg + "（每张 1 小时，商店可买）"));
        boolean trailPerm = p.hasPermission("jianghu.trail.basic") || p.hasPermission("jianghu.trail.advanced");
        body.add(line("粒子尾迹：" + (trailPerm ? (plugin.trailOn(p) ? "已开启" : "已关闭") : "未解锁")));
        body.add(line("称号：" + (p.hasPermission("jianghu.title") ? "可设置" : "未解锁")));

        List<ActionButton> buttons = new ArrayList<>();
        buttons.add(button("切换飞行速度（当前 " + Gameplay.fmt(plugin.gameplay.chosenFly(p)) + " 倍）", "在 1 倍到上限之间切换", NamedTextColor.WHITE, () -> {
            plugin.gameplay.cycleFly(p);
            later(p, () -> openStyle(p));
        }));
        if (fc > 0) {
            buttons.add(button("使用领地飞行券 ×" + fc, "1 小时，只能在自己领地飞", NamedTextColor.AQUA, () -> {
                command(p, "jh fly 领地");
                later(p, () -> openStyle(p));
            }));
        } else {
            buttons.add(button("领地飞行券 ×0", "没有了，可以在商店买", NamedTextColor.DARK_GRAY,
                    () -> JiangHu.msg(p, "&7没有领地飞行券了，可以在商店买")));
        }
        if (fg > 0) {
            buttons.add(button("使用全图飞行券 ×" + fg, "1 小时，到处都能飞", NamedTextColor.AQUA, () -> {
                command(p, "jh fly 全图");
                later(p, () -> openStyle(p));
            }));
        } else {
            buttons.add(button("全图飞行券 ×0", "没有了，可以在商店买", NamedTextColor.DARK_GRAY,
                    () -> JiangHu.msg(p, "&7没有全图飞行券了，可以在商店买")));
        }
        if (trailPerm) {
            buttons.add(button("粒子尾迹：" + (plugin.trailOn(p) ? "开" : "关"), "点一下开/关", NamedTextColor.WHITE, () -> {
                command(p, "jh trail");
                later(p, () -> openStyle(p));
            }));
        } else {
            buttons.add(button("粒子尾迹 🔒", lockTip("jianghu.trail.basic"), NamedTextColor.DARK_GRAY,
                    () -> deny(p, "粒子尾迹", "jianghu.trail.basic")));
        }
        if (p.hasPermission("jianghu.title")) {
            buttons.add(button("设置称号", "显示在名字后面，8 个字以内", NamedTextColor.WHITE, () -> plugin.dialogs().openTitle(p)));
        } else {
            buttons.add(button("设置称号 🔒", lockTip("jianghu.title"), NamedTextColor.DARK_GRAY,
                    () -> deny(p, "称号", "jianghu.title")));
        }
        buttons.add(button("返回主菜单", null, NamedTextColor.GRAY, () -> openMain(p)));
        show(p, "飞行与外观", body, buttons);
    }

    // ---------- 随身工具 ----------
    void openTools(Player p) {
        List<DialogBody> body = List.of(line("没解锁的工具会标明等级；修理、吃饱、回血要花金币（满级和 OP 免费）。"));
        List<ActionButton> buttons = new ArrayList<>();
        feature(p, buttons, "simplebackpack.use", "随身背包", "打开你的随身背包", "bp");
        feature(p, buttons, "essentials.workbench", "工作台", "随身工作台", "wb");
        feature(p, buttons, "essentials.enderchest", "末影箱", "随身末影箱", "ec");
        feature(p, buttons, "essentials.anvil", "铁砧", "随身铁砧", "anvil");
        feature(p, buttons, "essentials.repair", "修理手上物品", plugin.utilityHint(p, "repair"), "repair");
        feature(p, buttons, "essentials.feed", "吃饱", plugin.utilityHint(p, "feed"), "feed");
        feature(p, buttons, "essentials.heal", "回满血", plugin.utilityHint(p, "heal"), "heal");
        feature(p, buttons, "GSit.Sit", "坐下", "原地坐下", "sit");
        feature(p, buttons, "GSit.Lay", "躺下", "原地躺下", "lay");
        feature(p, buttons, "GSit.Crawl", "爬行", "趴下爬行", "crawl");
        buttons.add(button("返回主菜单", null, NamedTextColor.GRAY, () -> openMain(p)));
        show(p, "随身工具", body, buttons);
    }

    // ---------- 消息与设置 ----------
    void openMisc(Player p) {
        List<DialogBody> body = List.of(line("技能等级、留言信件和网页登录密码。"));
        List<ActionButton> buttons = new ArrayList<>();
        buttons.add(button("技能等级", "挖矿、种田、战斗等技能（AuraSkills）", NamedTextColor.WHITE, () -> command(p, "skills")));
        buttons.add(button("看信", "别人给你的留言", NamedTextColor.WHITE, () -> command(p, "mail read")));
        buttons.add(button("写信", "对方不在线也能收到", NamedTextColor.WHITE, () -> plugin.dialogs().openMail(p)));
        buttons.add(button("网页密码", "设置或修改网页登录密码", NamedTextColor.AQUA, () -> plugin.dialogs().openWebPassword(p)));
        buttons.add(button("返回主菜单", null, NamedTextColor.GRAY, () -> openMain(p)));
        show(p, "消息与设置", body, buttons);
    }

    private String lockTip(String perm) {
        int level = plugin.menuGui.unlockLevel(perm);
        return level > 0 ? "Lv." + level + " 解锁" : "当前还未解锁";
    }

    private void deny(Player p, String label, String perm) {
        int level = plugin.menuGui.unlockLevel(perm);
        JsonObject c = plugin.cache.get(p.getUniqueId());
        String more = "";
        if (level > 0 && c != null) {
            JsonObject r = plugin.rank(level);
            if (r != null) {
                double left = r.get("hours").getAsDouble() - c.get("hours").getAsDouble();
                if (left > 0) more = String.format("，还差 %.1f 小时专注", left);
            }
        }
        JiangHu.msg(p, "&7" + label + (level > 0 ? " 在 Lv." + level + " 解锁" + more : " 还没解锁"));
        p.playSound(p.getLocation(), Sound.ENTITY_VILLAGER_NO, 0.5f, 1f);
    }

    private void feature(Player p, List<ActionButton> buttons, String permission, String label, String tip, String command) {
        if (p.hasPermission(permission)) {
            buttons.add(button(label, tip, null, () -> command(p, command)));
            return;
        }
        int level = plugin.menuGui.unlockLevel(permission);
        String tipText = level > 0 ? "Lv." + level + " 解锁" : "当前还未解锁";
        buttons.add(button(label + " 🔒", tipText, NamedTextColor.DARK_GRAY, () -> deny(p, label, permission)));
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
