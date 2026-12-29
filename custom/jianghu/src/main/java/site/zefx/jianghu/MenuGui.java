package site.zefx.jianghu;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import net.kyori.adventure.text.format.TextDecoration;
import org.bukkit.Bukkit;
import org.bukkit.Material;
import org.bukkit.OfflinePlayer;
import org.bukkit.Sound;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.event.inventory.InventoryClickEvent;
import org.bukkit.event.inventory.InventoryDragEvent;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.InventoryHolder;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.ItemMeta;
import org.bukkit.inventory.meta.SkullMeta;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Consumer;

/** 箱子界面的菜单：主菜单、传送、管理员 */
final class MenuGui implements Listener {
    private final JiangHu plugin;
    /** 管理员最近一次看到的玩家数据（来自网页返回） */
    private final Map<String, JsonObject> adminView = new ConcurrentHashMap<>();

    MenuGui(JiangHu plugin) {
        this.plugin = plugin;
    }

    // ---------- 通用 ----------
    static final class Gui implements InventoryHolder {
        final Map<Integer, Consumer<InventoryClickEvent>> actions = new HashMap<>();
        final String kind;
        Inventory inv;

        Gui(String kind) {
            this.kind = kind;
        }

        @Override
        public Inventory getInventory() {
            return inv;
        }
    }

    private static Component t(String s, NamedTextColor c) {
        return Component.text(s, c).decoration(TextDecoration.ITALIC, false);
    }

    static ItemStack item(Material m, String name, NamedTextColor color, String... lore) {
        ItemStack it = new ItemStack(m);
        ItemMeta meta = it.getItemMeta();
        meta.customName(t(name, color));
        List<Component> l = new ArrayList<>();
        for (String s : lore) l.add(t(s, NamedTextColor.GRAY));
        if (!l.isEmpty()) meta.lore(l);
        it.setItemMeta(meta);
        return it;
    }

    private static ItemStack head(OfflinePlayer o, String name, String... lore) {
        ItemStack it = item(Material.PLAYER_HEAD, name, NamedTextColor.WHITE, lore);
        SkullMeta meta = (SkullMeta) it.getItemMeta();
        meta.setOwningPlayer(o);
        it.setItemMeta(meta);
        return it;
    }

    private Gui create(String kind, int rows, String title) {
        Gui g = new Gui(kind);
        g.inv = Bukkit.createInventory(g, rows * 9, Component.text(title));
        return g;
    }

    private void set(Gui g, int slot, ItemStack it, Consumer<InventoryClickEvent> act) {
        g.inv.setItem(slot, it);
        if (act != null) g.actions.put(slot, act);
    }

    private void bottomBar(Gui g) {
        int rows = g.inv.getSize() / 9;
        ItemStack glass = item(Material.GRAY_STAINED_GLASS_PANE, " ", NamedTextColor.GRAY);
        for (int i = (rows - 1) * 9; i < rows * 9; i++) if (g.inv.getItem(i) == null) g.inv.setItem(i, glass);
    }

    /** 关掉界面再执行命令（走传送冷却） */
    private Consumer<InventoryClickEvent> run(Player p, String command) {
        return e -> {
            p.closeInventory();
            plugin.run(p, command);
        };
    }

    /** 某个权限在第几级解锁，-1 表示不是等级奖励 */
    int unlockLevel(String perm) {
        for (JsonElement el : plugin.ranks) {
            JsonObject r = el.getAsJsonObject();
            if (!r.has("perms")) continue;
            for (JsonElement p : r.getAsJsonArray("perms")) if (p.getAsString().equalsIgnoreCase(perm)) return r.get("level").getAsInt();
        }
        return -1;
    }

    /** 带权限的功能：有权限就能点；没有就灰掉并写明几级解锁 */
    private void feature(Gui g, int slot, Player p, String perm, Material m, String name, String desc, String command) {
        if (perm == null || p.hasPermission(perm)) {
            set(g, slot, item(m, name, NamedTextColor.WHITE, desc), run(p, command));
        } else {
            int lv = unlockLevel(perm);
            set(g, slot, item(Material.GRAY_DYE, name, NamedTextColor.DARK_GRAY, lv > 0 ? "Lv." + lv + " 解锁" : "还没解锁"), e -> {
                JiangHu.msg(p, "&7" + name + (lv > 0 ? " 在 Lv." + lv + " 解锁" : " 还没解锁"));
                p.playSound(p.getLocation(), Sound.ENTITY_VILLAGER_NO, 0.5f, 1f);
            });
        }
    }

    @EventHandler
    public void onDrag(InventoryDragEvent e) {
        if (e.getInventory().getHolder() instanceof Gui) e.setCancelled(true);
    }

    @EventHandler
    public void onClick(InventoryClickEvent e) {
        if (!(e.getInventory().getHolder() instanceof Gui g)) return;
        e.setCancelled(true);
        if (e.getClickedInventory() != e.getInventory()) return;
        Consumer<InventoryClickEvent> a = g.actions.get(e.getRawSlot());
        if (a == null) return;
        if (e.getWhoClicked() instanceof Player p) p.playSound(p.getLocation(), Sound.UI_BUTTON_CLICK, 0.4f, 1f);
        a.accept(e);
    }

    // ---------- 主菜单 ----------
    void open(Player p) {
        long now = System.currentTimeMillis();
        Gui g = create("menu", 6, "菜单");
        JsonObject c = plugin.cache.get(p.getUniqueId());

        // 第一排：自己的信息
        List<String> info = new ArrayList<>();
        if (c != null) {
            JsonObject r = plugin.rank(c.get("level").getAsInt());
            info.add("Lv." + c.get("level").getAsInt() + " " + (r == null ? "" : r.get("name").getAsString()));
            info.add(String.format("累计专注 %.1f 小时", c.get("hours").getAsDouble()));
            info.add("今天 " + c.get("today").getAsInt() + " 分钟 · 连续 " + JiangHu.streakDays(c) + " 天");
            info.add(JiangHu.streakLine(c));
            if (c.has("next") && !c.get("next").isJsonNull())
                info.add(String.format("还差 %.1f 小时升到「%s」", c.getAsJsonObject("next").get("hours").getAsDouble() - c.get("hours").getAsDouble(),
                        c.getAsJsonObject("next").get("name").getAsString()));
            info.add(JiangHu.nextUnlockLine(c, plugin.nextUnlockOf(c)));
        } else info.add("正在和网页同步…");
        info.add(plugin.onlineSummary(now));
        set(g, 4, head(p, p.getName(), info.toArray(new String[0])), e -> { p.closeInventory(); p.performCommand("jh info"); });
        long mins = JiangHu.focusRemainingMinutes(c, now);
        if (mins > 0) {
            String label = JiangHu.focusLabel(c);
            String title = label.isEmpty() ? "专注中 · 还剩 " + mins + " 分钟" : "专注中 · " + label + " · 还剩 " + mins + " 分钟";
            set(g, 0, item(Material.CLOCK, title, NamedTextColor.AQUA, "在网页上计时，到点自动结算"), null);
        } else {
            set(g, 0, item(Material.CLOCK, "开始专注", NamedTextColor.AQUA, "专注计时在网页上开", "点我拿网页登录链接"), run(p, "web"));
        }
        set(g, 8, item(Material.GOLD_INGOT, (c == null ? "?" : c.get("coins").getAsInt()) + " 金币", NamedTextColor.GOLD, "点我打开商店"),
                e -> plugin.shopGui.openDefault(p));
        if (plugin.revives != null) {
            ReviveManager.Snapshot rs = plugin.revives.snapshot(p.getUniqueId());
            String summary = "今日复活：剩 " + rs.remaining() + " 次 · 番茄 " + rs.tomatoes() + " 个"
                    + (rs.locked() ? "（已用完锁定）" : "");
            List<String> rl = new ArrayList<>();
            rl.add("基础 " + plugin.revives.dailyLives() + " 次 + 每个番茄 +1 · 0 点刷新");
            rl.add(rs.locked() ? "已用完锁定：完成番茄后登录自动扣 1 个进服" : "锁定时：完成番茄后登录自动扣 1 个进服");
            rl.add("点一下看规则");
            set(g, 1, item(Material.TOTEM_OF_UNDYING, summary, rs.locked() ? NamedTextColor.RED : NamedTextColor.GOLD,
                    rl.toArray(new String[0])), e -> openRevive(p));
        }
        set(g, 2, item(Material.KNOWLEDGE_BOOK, "新手指南", NamedTextColor.AQUA,
                "6 步上手：专注网页、家、等级、领地、暮色、事件", "点一下看每步怎么走和直达按钮"), e -> openGuide(p));

        // 第二排：专注相关
        set(g, 10, item(Material.EMERALD, "商店", NamedTextColor.GREEN, "用金币换物资"), e -> plugin.shopGui.openDefault(p));
        set(g, 11, item(Material.COMPASS, "网页登录", NamedTextColor.WHITE, "专注计时、排行、记录"), run(p, "web"));
        int fc = c == null ? 0 : c.get("fly_claim").getAsInt(), fgl = c == null ? 0 : c.get("fly_global").getAsInt();
        set(g, 12, item(Material.FEATHER, "领地飞行券 ×" + fc, fc > 0 ? NamedTextColor.WHITE : NamedTextColor.DARK_GRAY, fc > 0 ? "点一下用一张：1 小时，只能在自己领地飞" : "没有了，可以在商店买"),
                fc > 0 ? run(p, "jh fly 领地") : null);
        set(g, 9, item(Material.ELYTRA, "飞行速度：" + Gameplay.fmt(plugin.gameplay.chosenFly(p)) + " 倍", NamedTextColor.WHITE,
                "点击切换，你的上限 " + Gameplay.fmt(plugin.gameplay.maxFlyMultiplier(p)) + " 倍", "每 10 级 +0.5 倍，满级 3 倍"), e -> { plugin.gameplay.cycleFly(p); open(p); });
        set(g, 13, item(Material.PHANTOM_MEMBRANE, "全图飞行券 ×" + fgl, fgl > 0 ? NamedTextColor.WHITE : NamedTextColor.DARK_GRAY, fgl > 0 ? "点一下用一张：1 小时，到处都能飞" : "没有了，可以在商店买"),
                fgl > 0 ? run(p, "jh fly 全图") : null);
        if (p.hasPermission("jianghu.trail.basic") || p.hasPermission("jianghu.trail.advanced"))
            set(g, 14, item(Material.BLAZE_POWDER, "粒子尾迹", NamedTextColor.WHITE, "点一下开/关"), run(p, "jh trail"));
        else feature(g, 14, p, "jianghu.trail.basic", Material.BLAZE_POWDER, "粒子尾迹", "", "");
        if (p.hasPermission("jianghu.title"))
            set(g, 15, item(Material.NAME_TAG, "设置称号", NamedTextColor.WHITE, "显示在名字后面"), e -> { p.closeInventory(); plugin.dialogs().openTitle(p); });
        else feature(g, 15, p, "jianghu.title", Material.NAME_TAG, "设置称号", "", "");
        set(g, 16, item(Material.BOOK, "等级奖励", NamedTextColor.WHITE, "看每一级解锁什么"), e -> openLevels(p, 0));

        // 第三排：传送 / 家 / 领地 / 玩家
        set(g, 18, item(Material.GOLDEN_SHOVEL, "我的领地", NamedTextColor.GOLD, "查看全部领地、信任、放弃领地"), e -> openClaims(p));
        set(g, 19, item(Material.LODESTONE, "回城", NamedTextColor.WHITE, "回到出生点"), run(p, "spawn"));
        set(g, 20, item(Material.RED_BED, "回家 / 我的家", NamedTextColor.WHITE, "列出所有家：回家、新建、改名、删除"), e -> openHomes(p));
        set(g, 21, item(Material.WHITE_BED, "设为家", NamedTextColor.WHITE, "在脚下新建一个家"), e -> {
            int max = plugin.maxHomes(p), count = plugin.homes(p).size();
            if (max >= 0 && count >= max) { JiangHu.msg(p, "&7家已满：最多 " + max + " 个家，升级会解锁更多"); p.playSound(p.getLocation(), Sound.ENTITY_VILLAGER_NO, 0.5f, 1f); return; }
            String next = plugin.nextHomeName(p);
            confirm(p, "把脚下设成新家「" + next + "」？", () -> { p.closeInventory(); plugin.run(p, "sethome " + next); }, () -> open(p));
        });
        feature(g, 22, p, "essentials.back", Material.ENDER_PEARL, "返回上个位置", "传送或死亡前的位置", "back");
        set(g, 23, item(Material.PLAYER_HEAD, "在线玩家", NamedTextColor.WHITE, "传送、叫人过来、私聊、信任/取消信任"), e -> openPlayers(p));
        set(g, 24, item(Material.LIME_DYE, "接受传送", NamedTextColor.GREEN, "同意别人的传送请求"), run(p, "tpaccept"));
        set(g, 25, item(Material.RED_DYE, "拒绝传送", NamedTextColor.RED), run(p, "tpdeny"));
        set(g, 26, item(Material.SPYGLASS, "附近的人", NamedTextColor.WHITE, "看看谁在附近"), run(p, "near"));
        set(g, 27, item(Material.EXPERIENCE_BOTTLE, "消息与设置", NamedTextColor.WHITE, "技能、看信、写信、网页密码"), e -> openMisc(p));

        // 第四排：随身工具
        feature(g, 28, p, "simplebackpack.use", Material.CHEST, "随身背包", "", "bp");
        feature(g, 29, p, "essentials.workbench", Material.CRAFTING_TABLE, "工作台", "", "wb");
        feature(g, 30, p, "essentials.enderchest", Material.ENDER_CHEST, "末影箱", "", "ec");
        feature(g, 31, p, "essentials.anvil", Material.ANVIL, "铁砧", "", "anvil");
        feature(g, 32, p, "essentials.repair", Material.DAMAGED_ANVIL, "修手上的东西", plugin.utilityHint(p, "repair"), "repair");
        feature(g, 33, p, "essentials.feed", Material.COOKED_BEEF, "吃饱", plugin.utilityHint(p, "feed"), "feed");
        feature(g, 34, p, "essentials.heal", Material.GOLDEN_APPLE, "回满血", plugin.utilityHint(p, "heal"), "heal");
        if (plugin.militia != null) set(g, 35, item(Material.GOAT_HORN, "民兵号令", NamedTextColor.GOLD,
                "驻守、两点巡逻、集结跟随与号令号角", "点一下打开民兵指挥菜单"), e -> openMilitiaHub(p));
        // 第五排：动作
        feature(g, 37, p, "GSit.Sit", Material.OAK_STAIRS, "坐下", "", "sit");
        feature(g, 38, p, "GSit.Lay", Material.CYAN_BED, "躺下", "", "lay");
        feature(g, 39, p, "GSit.Crawl", Material.LEATHER_BOOTS, "爬行", "", "crawl");
        if (plugin.rumors != null) set(g, 36, item(Material.FILLED_MAP, "传闻奇遇", NamedTextColor.GOLD,
                "绿宝石向行商买传闻纸条，去主世界找小营地", "点一下打开传闻奇遇页"), e -> openRumors(p));
        if (plugin.twilight != null) {
            List<String> lore = new ArrayList<>(plugin.twilight.guide());
            lore.add("点一下把说明发到聊天栏");
            set(g, 41, item(Material.DARK_OAK_SAPLING, "暮色世界", NamedTextColor.GOLD, lore.toArray(new String[0])),
                    e -> { p.closeInventory(); plugin.twilight.sendGuide(p); });
        }
        if (plugin.spirits != null) {
            set(g, 42, item(Material.CAT_SPAWN_EGG, "精灵", NamedTextColor.AQUA, "结契、召唤和培养精灵伙伴", "点一下打开精灵图鉴"), e -> openSpirits(p));
        }
        if (plugin.worldEvents != null) {
            WorldEvents.Event ev = plugin.worldEvents.activeEvent();
            String sub = ev != null ? "进行中：" + ev.name + " · 还剩 " + plugin.worldEvents.remainingDays() + " 天"
                    : "下一场大约 " + plugin.worldEvents.nextEventDays() + " 天后";
            set(g, 40, item(Material.BELL, "世界事件", NamedTextColor.GOLD, sub, "点一下看四个事件的规则"), e -> openEvents(p));
        }
        if (plugin.villages != null) {
            List<String> lore = new ArrayList<>(List.of(plugin.villages.homeSummary(p)));
            lore.add("点一下打开文化村庄");
            set(g, 43, item(Material.VILLAGER_SPAWN_EGG, "文化村庄", NamedTextColor.GOLD, lore.toArray(new String[0])),
                    e -> plugin.villages.openHome(p));
        }
        if (plugin.parkour != null) {
            set(g, 44, item(Material.DIAMOND_BOOTS, "跑酷世界", NamedTextColor.GOLD, "单人计时、练习、竞速", "点一下打开跑酷菜单"),
                    e -> { p.closeInventory(); plugin.parkour.openMenu(p); });
        }
        if (plugin.toolForge != null) {
            set(g, 45, item(Material.SMITHING_TABLE, "匠造台", NamedTextColor.GOLD,
                    "用材料做部件，拼出自己属性的镐、剑、斧、锹", "点一下打开匠造台"), e -> plugin.toolForge.openHome(p));
        }
        if (plugin.villageHall != null) {
            set(g, 46, item(Material.LECTERN, "村公所", NamedTextColor.GREEN,
                    "收集包、出货箱、每日求助", "点一下打开村公所"), e -> plugin.villageHall.openHome(p));
        }

        // 最后一排
        set(g, 49, item(Material.BARRIER, "关闭", NamedTextColor.WHITE), e -> p.closeInventory());
        if (AdminMode.listed(p.getName())) { // 只有 admins.txt 里的人看得到
            boolean am = plugin.adminMode.isOn(p);
            set(g, 52, item(am ? Material.REDSTONE_TORCH : Material.LEVER, "管理模式：" + (am ? "开" : "关"), am ? NamedTextColor.GOLD : NamedTextColor.WHITE,
                    am ? "点一下关闭：撤掉 OP、切回生存" : "开启后成为 OP，菜单多一个「管理员」", am ? "退出游戏或重启也会自动关" : "全服会看到一次提示"),
                    e -> {
                        if (am) { p.closeInventory(); plugin.adminMode.disable(p); }
                        else confirm(p, "开启管理模式（成为 OP）？", () -> { p.closeInventory(); plugin.adminMode.enable(p); }, () -> open(p));
                    });
        }
        if (AdminMode.active(p)) set(g, 53, item(Material.COMMAND_BLOCK, "管理员", NamedTextColor.GOLD, "管理玩家和服务器"), e -> openAdmin(p));
        bottomBar(g);
        p.openInventory(g.inv);
    }


    // ---------- 家（多个） ----------
    void openHomes(Player p) {
        List<JiangHu.HomeInfo> homes = plugin.homes(p);
        int max = plugin.maxHomes(p);
        Gui g = create("homes", 6, "我的家");
        set(g, 4, item(Material.RED_BED, "我的家 " + homes.size() + (max < 0 ? "（不限）" : "/" + max), NamedTextColor.WHITE,
                max < 0 ? "家数量不限" : "最多 " + max + " 个家，升级能解锁更多", "回家、改成脚下、重命名、删除"), null);
        for (int i = 0; i < homes.size() && i < 8; i++) {
            JiangHu.HomeInfo h = homes.get(i);
            int slot = 9 + (i / 2) * 9 + (i % 2) * 4;
            set(g, slot, item(Material.RED_BED, "回家：" + h.name(), NamedTextColor.GREEN, JiangHu.locText(h.location())), run(p, "home " + h.name()));
            set(g, slot + 1, item(Material.NAME_TAG, "改成脚下：" + h.name(), NamedTextColor.AQUA, JiangHu.locText(h.location()), "把家改到当前站的位置"),
                    e -> confirm(p, "把家「" + h.name() + "」改到脚下（覆盖原位置）？", () -> {
                        p.closeInventory();
                        plugin.run(p, "sethome " + h.name());
                        Bukkit.getScheduler().runTaskLater(plugin, () -> { if (p.isOnline()) openHomes(p); }, 3L);
                    }, () -> openHomes(p)));
            set(g, slot + 2, item(Material.BARRIER, "删除：" + h.name(), NamedTextColor.RED, "删除后不能恢复"),
                    e -> confirm(p, "删除家「" + h.name() + "」？", () -> {
                        p.closeInventory();
                        plugin.run(p, "delhome " + h.name());
                        Bukkit.getScheduler().runTaskLater(plugin, () -> { if (p.isOnline()) openHomes(p); }, 3L);
                    }, () -> openHomes(p)));
            set(g, slot + 3, item(Material.NAME_TAG, "重命名：" + h.name(), NamedTextColor.WHITE, "给这个家换个名字"),
                    e -> {
                        p.closeInventory();
                        plugin.dialogs().promptRenameHome(p, h.name(), () -> openHomes(p));
                    });
        }
        if (homes.isEmpty()) set(g, 22, item(Material.PAPER, "还没有家", NamedTextColor.GRAY, "点下方「在脚下新建家」"), null);
        if (max < 0 || homes.size() < max) {
            String next = plugin.nextHomeName(p);
            set(g, 51, item(Material.WHITE_BED, "在脚下新建家：" + next, NamedTextColor.AQUA, "当前位置会保存为新的家"),
                    e -> confirm(p, "把脚下设成新家「" + next + "」？", () -> {
                        p.closeInventory();
                        plugin.run(p, "sethome " + next);
                        Bukkit.getScheduler().runTaskLater(plugin, () -> { if (p.isOnline()) openHomes(p); }, 3L);
                    }, () -> openHomes(p)));
        } else {
            set(g, 51, item(Material.GRAY_DYE, "家已满（" + max + "/" + max + "）", NamedTextColor.DARK_GRAY, "升级会解锁更多家"),
                    e -> JiangHu.msg(p, "&7家已满：最多 " + max + " 个家，升级会解锁更多"));
        }
        set(g, 49, item(Material.ARROW, "返回菜单", NamedTextColor.WHITE), e -> plugin.openMenu(p, "menu"));
        bottomBar(g);
        p.openInventory(g.inv);
    }

    // ---------- 领地（多块） ----------
    void openClaims(Player p) {
        JiangHu.ClaimOverview over = plugin.claimOverview(p);
        Gui g = create("claims", 6, "我的领地");
        List<String> info = new ArrayList<>();
        info.add(plugin.claimStatus(p));
        if (over.remaining() >= 0) info.add("还能圈 " + over.remaining() + " 格（专注升级会给更多）");
        else info.add("读取领地数据失败（没有安装领地插件？）");
        info.add("圈地：拿金铲子右键领地的两个对角；木棍右键看边界");
        info.add("下面「谁有权限」「爆炸开关」「放弃」作用于你脚下的领地");
        set(g, 4, item(Material.GOLDEN_SHOVEL, "我的领地（" + over.claims().size() + " 块）", NamedTextColor.GOLD, info.toArray(new String[0])), null);
        for (int i = 0; i < over.claims().size() && i < 36; i++) {
            JiangHu.ClaimInfo cl = over.claims().get(i);
            String target = cl.world() + " (" + cl.centerX() + ", " + cl.centerZ() + ")" + (cl.sub() ? "（子领地）" : "");
            set(g, 9 + i, item(Material.GRASS_BLOCK, (i + 1) + ". " + (cl.name() != null ? "「" + cl.name() + "」 " : "")
                            + cl.world() + (cl.sub() ? "（子领地）" : ""), NamedTextColor.WHITE,
                    "中心 (" + cl.centerX() + ", " + cl.centerZ() + ")",
                    cl.width() + "×" + cl.length() + " · " + cl.area() + " 格",
                    "点一下给这块领地改名"),
                    e -> {
                        p.closeInventory();
                        plugin.dialogs().promptRenameClaim(p, cl.id(), cl.name(), target, () -> openClaims(p));
                    });
        }
        if (over.claims().isEmpty()) set(g, 22, item(Material.PAPER, "还没有领地", NamedTextColor.GRAY, "拿金铲子右键两个对角圈地"), null);
        set(g, 45, item(Material.NAME_TAG, "谁有权限", NamedTextColor.WHITE, "列出脚下领地的信任名单"), run(p, "trustlist"));
        set(g, 46, item(Material.TNT, "爆炸开关", NamedTextColor.WHITE, "切换脚下领地是否允许苦力怕/TNT 破坏"),
                e -> confirm(p, "切换脚下领地的爆炸开关？", () -> {
                    p.closeInventory();
                    plugin.run(p, "claimexplosions");
                    Bukkit.getScheduler().runTaskLater(plugin, () -> { if (p.isOnline()) openClaims(p); }, 3L);
                }, () -> openClaims(p)));
        set(g, 47, item(Material.BARRIER, "放弃脚下这块", NamedTextColor.RED, "放弃脚下的领地或子领地（连同它下面的子领地）"),
                e -> confirm(p, "放弃脚下的领地（连同它下面的子领地）？格子会退回", () -> {
                    p.closeInventory();
                    String r = plugin.abandonClaim(p, false);
                    if (r != null) JiangHu.msg(p, (r.startsWith("已") ? "&a" : "&e") + r);
                    Bukkit.getScheduler().runTaskLater(plugin, () -> { if (p.isOnline()) openClaims(p); }, 3L);
                }, () -> openClaims(p)));
        int n = over.claims().size();
        if (n > 0) {
            set(g, 48, item(Material.BARRIER, "放弃全部领地（" + n + " 块）", NamedTextColor.RED, "所有领地都会被放弃，格子退回"),
                    e -> confirm(p, "放弃你所有的 " + n + " 块领地？格子会退回", () -> {
                        p.closeInventory();
                        String r = plugin.abandonClaim(p, true);
                        if (r != null) JiangHu.msg(p, (r.startsWith("已") ? "&a" : "&e") + r);
                        Bukkit.getScheduler().runTaskLater(plugin, () -> { if (p.isOnline()) openClaims(p); }, 3L);
                    }, () -> openClaims(p)));
        } else {
            set(g, 48, item(Material.GRAY_DYE, "放弃全部领地", NamedTextColor.DARK_GRAY, "你还没有领地"), null);
        }
        set(g, 50, item(Material.PLAYER_HEAD, "信任玩家…", NamedTextColor.WHITE, "在在线玩家列表里选人信任/取消信任"), e -> openPlayers(p));
        set(g, 51, item(Material.ENDER_PEARL, "卡住了（传出去）", NamedTextColor.WHITE, "被卡在别人的领地里时用"), run(p, "trapped"));
        set(g, 53, item(Material.ARROW, "返回菜单", NamedTextColor.WHITE), e -> plugin.openMenu(p, "menu"));
        bottomBar(g);
        p.openInventory(g.inv);
    }

    // ---------- 在线玩家（传送/私聊/信任） ----------
    void openPlayers(Player p) {
        long now = System.currentTimeMillis();
        Gui g = create("players", 6, "在线玩家");
        int slot = 0;
        for (Player o : Bukkit.getOnlinePlayers()) {
            if (o.equals(p) || slot >= 45) continue;
            JsonObject c = plugin.cache.get(o.getUniqueId());
            List<String> lore = new ArrayList<>();
            lore.add(c == null ? "点击查看操作" : "Lv." + c.get("level").getAsInt());
            String status = JiangHu.focusStatus(c, now);
            if (!status.isEmpty()) lore.add(status);
            lore.add("传送、叫过来、私聊、信任/取消信任");
            set(g, slot++, head(o, o.getName(), lore.toArray(new String[0])), e -> openPlayer(p, o.getName()));
        }
        if (slot == 0) set(g, 22, item(Material.PAPER, "现在没有其他玩家在线", NamedTextColor.GRAY), null);
        set(g, 45, item(Material.LIME_DYE, "接受传送", NamedTextColor.GREEN), run(p, "tpaccept"));
        set(g, 46, item(Material.RED_DYE, "拒绝传送", NamedTextColor.RED), run(p, "tpdeny"));
        set(g, 47, item(Material.SPYGLASS, "附近的人", NamedTextColor.WHITE), run(p, "near"));
        set(g, 53, item(Material.ARROW, "返回菜单", NamedTextColor.WHITE), e -> plugin.openMenu(p, "menu"));
        bottomBar(g);
        p.openInventory(g.inv);
    }

    void openPlayer(Player p, String name) {
        Player target = Bukkit.getPlayerExact(name);
        if (target == null) {
            JiangHu.msg(p, "&7" + name + " 已经下线了");
            openPlayers(p);
            return;
        }
        Gui g = create("player", 6, "玩家 · " + target.getName());
        JsonObject c = plugin.cache.get(target.getUniqueId());
        boolean own = plugin.inOwnClaim(p);
        set(g, 4, head(target, target.getName(), c == null ? "" : "Lv." + c.get("level").getAsInt(), JiangHu.locText(target.getLocation()),
                own ? "「信任」= 让他能在脚下这块领地里动手"
                        : "你现在不在自己的领地：菜单信任/取消信任要先站进自己的领地（站在外面直接用命令会影响所有领地）"), null);
        set(g, 10, item(Material.ENDER_PEARL, "传送到他（tpa）", NamedTextColor.GREEN, "向他发送传送请求"), run(p, "tpa " + target.getName()));
        set(g, 12, item(Material.LEAD, "叫他过来（tpahere）", NamedTextColor.GREEN, "请他传送到你这里"), run(p, "tpahere " + target.getName()));
        set(g, 14, item(Material.PAPER, "私聊", NamedTextColor.AQUA, "在对话框里输入消息"),
                e -> { p.closeInventory(); plugin.dialogs().openMsg(p, target.getName()); });
        set(g, 19, item(Material.GOLD_INGOT, "信任（脚下领地）", own ? NamedTextColor.GOLD : NamedTextColor.DARK_GRAY,
                own ? "给他你脚下领地的权限" : "要先站到自己的领地里"), e -> askTrust(p, target.getName(), true));
        set(g, 21, item(Material.RED_DYE, "取消信任", own ? NamedTextColor.RED : NamedTextColor.DARK_GRAY,
                own ? "取消他对你脚下领地的权限" : "要先站到自己的领地里"), e -> askTrust(p, target.getName(), false));
        set(g, 49, item(Material.ARROW, "返回玩家列表", NamedTextColor.WHITE), e -> openPlayers(p));
        set(g, 53, item(Material.ARROW, "返回菜单", NamedTextColor.WHITE), e -> plugin.openMenu(p, "menu"));
        bottomBar(g);
        p.openInventory(g.inv);
    }

    private void askTrust(Player p, String name, boolean grant) {
        if (!plugin.inOwnClaim(p)) {
            p.closeInventory();
            JiangHu.msg(p, "&e先站到自己的领地里面再" + (grant ? "信任" : "取消信任")
                    + "（菜单只作用于脚下这块领地；站在外面直接输入命令会影响所有领地）");
            Bukkit.getScheduler().runTaskLater(plugin, () -> { if (p.isOnline()) openPlayer(p, name); }, 3L);
            return;
        }
        confirm(p, grant ? "给 " + name + " 你脚下领地的权限？" : "取消 " + name + " 对你脚下领地的权限？", () -> {
            p.closeInventory();
            String r = plugin.trustAtFoot(p, name, grant);
            if (r != null) JiangHu.msg(p, "&e" + r);
            Bukkit.getScheduler().runTaskLater(plugin, () -> { if (p.isOnline()) openPlayer(p, name); }, 3L);
        }, () -> openPlayer(p, name));
    }

    // ---------- 消息与设置 ----------
    void openMisc(Player p) {
        Gui g = create("misc", 3, "消息与设置");
        set(g, 10, item(Material.EXPERIENCE_BOTTLE, "技能等级", NamedTextColor.WHITE, "挖矿、种田、战斗等技能"), run(p, "skills"));
        set(g, 12, item(Material.PAPER, "看信", NamedTextColor.WHITE, "别人给你的留言"), run(p, "mail read"));
        set(g, 14, item(Material.WRITABLE_BOOK, "写信", NamedTextColor.WHITE, "对方不在线也能收到"), e -> { p.closeInventory(); plugin.dialogs().openMail(p); });
        set(g, 16, item(Material.NAME_TAG, "网页密码", NamedTextColor.AQUA, "设置或修改网页登录密码"), e -> { p.closeInventory(); plugin.dialogs().openWebPassword(p); });
        set(g, 22, item(Material.ARROW, "返回菜单", NamedTextColor.WHITE), e -> plugin.openMenu(p, "menu"));
        bottomBar(g);
        p.openInventory(g.inv);
    }

    // ---------- 今日复活 ----------
    void openRevive(Player p) {
        Gui g = create("revive", 3, "今日复活");
        ReviveManager rm = plugin.revives;
        if (rm == null) {
            set(g, 4, item(Material.BARRIER, "每日复活没有启用", NamedTextColor.GRAY), null);
        } else {
            ReviveManager.Snapshot rs = rm.snapshot(p.getUniqueId());
            String summary = "今日复活：剩 " + rs.remaining() + " 次 · 番茄 " + rs.tomatoes() + " 个"
                    + (rs.locked() ? "（已用完锁定）" : "");
            set(g, 4, item(Material.TOTEM_OF_UNDYING, summary, rs.locked() ? NamedTextColor.RED : NamedTextColor.GOLD,
                    "今天（" + rs.day() + "）：基础 " + rm.dailyLives() + " 次 + 番茄 " + rs.tomatoes() + " 次 − 已用 " + rs.used() + " 次",
                    rs.locked() ? "状态：已用完锁定（完成番茄后重新登录，自动扣 1 个番茄进服）"
                            : "状态：未锁定（次数用完后再死会被踢出并锁定）"), null);
            set(g, 10, item(Material.PAPER, "基础 " + rm.dailyLives() + " 次 + 番茄 +1", NamedTextColor.WHITE,
                    "每天基础 " + rm.dailyLives() + " 次复活",
                    "网页每得 1 个番茄当天 +1：25/45/60/90 分钟 = 1/2/3/4 个"), null);
            set(g, 12, item(Material.PAPER, "已用完锁定后怎么进服", NamedTextColor.WHITE,
                    "次数用完后再死会被踢出并锁定，没有番茄进不来",
                    "去网页完成番茄后重新登录",
                    "登录时自动扣 1 个番茄换 1 次复活"), null);
            set(g, 14, item(Material.PAPER, "每天北京时间 0 点刷新", NamedTextColor.WHITE,
                    "已用、番茄、锁定全部清零",
                    "没用完的番茄作废，重新从基础 " + rm.dailyLives() + " 次开始"), null);
        }
        set(g, 16, item(Material.COMPASS, "打开专注网页", NamedTextColor.AQUA,
                "点一下关闭菜单，把专注网页链接和设置网页密码入口发到聊天栏"),
                e -> { p.closeInventory(); plugin.sendWeb(p); });
        set(g, 22, item(Material.ARROW, "返回菜单", NamedTextColor.WHITE), e -> plugin.openMenu(p, "menu"));
        bottomBar(g);
        p.openInventory(g.inv);
    }

    // ---------- 新手指南 ----------
    void openGuide(Player p) {
        int twLv = plugin.twilight != null ? plugin.twilight.minLevel() : plugin.getConfig().getInt("twilight.min-level", 20);
        Gui g = create("guide", 6, "新手指南");
        set(g, 4, item(Material.KNOWLEDGE_BOOK, "新手指南（6 步）", NamedTextColor.AQUA,
                "点下面每一步的物品直接跳到对应页面", "也可以随时用 /menu guide 打开这一页"), null);
        set(g, 10, item(Material.COMPASS, "1. 打开网页专注 / 设密码", NamedTextColor.AQUA,
                "在网页上用游戏 ID 和网页密码登录", "开番茄钟：专注时长换等级和金币",
                "点一下把专注网页链接和 [设置网页密码] 发到聊天栏"),
                e -> { p.closeInventory(); plugin.sendWeb(p); });
        set(g, 11, item(Material.RED_BED, "2. 设第一个家", NamedTextColor.GREEN,
                "打开我的家，在脚下新建第一个家", "以后能随时回家"), e -> openHomes(p));
        set(g, 12, item(Material.EXPERIENCE_BOTTLE, "3. 看等级奖励", NamedTextColor.WHITE,
                "每升一级解锁新功能、金币和更多领地格", "点一下看全部等级奖励"), e -> openLevels(p, 0));
        set(g, 13, item(Material.GOLDEN_SHOVEL, "4. 圈地并信任朋友", NamedTextColor.GOLD,
                "拿金铲子右键领地的两个对角圈地", "在「我的领地」里信任朋友"), e -> openClaims(p));
        set(g, 14, item(plugin.twilight != null ? Material.DARK_OAK_SAPLING : Material.GRAY_DYE, "5. 暮色门与 Lv." + twLv + " 解锁",
                plugin.twilight != null ? NamedTextColor.GOLD : NamedTextColor.DARK_GRAY,
                "2×2 水 + 周围 12 格种花 + 往水里扔一颗钻石",
                "服务器里有人达到 Lv." + twLv + " 后所有人能进",
                plugin.twilight != null ? "点一下把暮色世界说明发到聊天栏" : "暮色世界没有启用"),
                e -> { p.closeInventory(); if (plugin.twilight != null) plugin.twilight.sendGuide(p); else JiangHu.msg(p, "&7暮色世界没有启用"); });
        set(g, 15, item(Material.BELL, "6. 世界事件", NamedTextColor.GOLD,
                "看当前事件和四个事件的规则", "不同事件有不同玩法和固定天气"), e -> openEvents(p));
        set(g, 49, item(Material.ARROW, "返回菜单", NamedTextColor.WHITE), e -> plugin.openMenu(p, "menu"));
        bottomBar(g);
        p.openInventory(g.inv);
    }

    // ---------- 世界事件说明（所有玩家都能看） ----------
    void openEvents(Player p) {
        Gui g = create("events", 6, "世界事件");
        WorldEvents we = plugin.worldEvents;
        if (we == null) {
            set(g, 22, item(Material.BARRIER, "世界事件没有启用", NamedTextColor.GRAY), null);
            set(g, 49, item(Material.ARROW, "返回", NamedTextColor.WHITE), e -> open(p));
            bottomBar(g);
            p.openInventory(g.inv);
            return;
        }
        WorldEvents.Event cur = we.activeEvent();
        List<String> info = new ArrayList<>();
        if (!we.isEnabled()) info.add("世界事件已关闭");
        else if (cur != null) {
            info.add("当前事件：" + cur.name + "（还剩 " + we.remainingDays() + " 天，共 " + we.eventDuration() + " 天）");
            info.add("天气固定：" + we.weatherName(cur));
        } else {
            info.add("当前没有世界事件");
            info.add("下一场大约 " + we.nextEventDays() + " 天后");
        }
        info.add("1 天 = 游戏内 20 分钟 · 一次只有一种事件");
        info.add("每个事件持续 10–30 天；无事件日 5–50 天（单次最多 50 天）");
        info.add("红月、黑月、死月不会重置无事件日计时");
        set(g, 4, item(Material.BELL, "世界事件", NamedTextColor.GOLD, info.toArray(new String[0])), null);
        int[] slots = {10, 12, 14, 16};
        Material[] mats = {Material.IRON_SWORD, Material.ROTTEN_FLESH, Material.FERMENTED_SPIDER_EYE, Material.SKELETON_SKULL};
        NamedTextColor[] cols = {NamedTextColor.RED, NamedTextColor.GOLD, NamedTextColor.GREEN, NamedTextColor.DARK_RED};
        WorldEvents.Event[] evs = WorldEvents.Event.values();
        for (int i = 0; i < evs.length; i++) {
            WorldEvents.Event ev = evs[i];
            List<String> lore = new ArrayList<>();
            if (cur == ev) lore.add("进行中 · 还剩 " + we.remainingDays() + " 天");
            lore.addAll(we.ruleLines(ev));
            lore.add("持续 10–30 天");
            set(g, slots[i], item(mats[i], ev.name + (cur == ev ? "（进行中）" : ""), cols[i], lore.toArray(new String[0])), null);
        }
        set(g, 49, item(Material.ARROW, "返回", NamedTextColor.WHITE), e -> open(p));
        bottomBar(g);
        p.openInventory(g.inv);
    }

    // ---------- 民兵号令与单兵指令（没有原生 Dialog 时的箱子界面） ----------
    void openMilitiaHub(Player p) {
        if (plugin.militia != null && !plugin.militia.isEnabled()) { JiangHu.msg(p, "&e民兵系统当前没有开启"); return; }
        Gui g = create("militiahub", 4, "民兵号令");
        List<String> lore = new ArrayList<>();
        int loaded = plugin.militia == null ? 0 : plugin.militia.countOwnedLoaded(p.getUniqueId());
        int rallying = plugin.militia == null ? 0 : plugin.militia.countRallyingOwned(p.getUniqueId());
        lore.add("你的民兵（已加载）" + loaded + " 名 · 集结中 " + rallying + " 名");
        if (plugin.militia != null) lore.add("背包里号令号角：" + plugin.militia.countLoadedHorns(p) + " 把");
        lore.add("右键民兵单独下令；潜行右键驻守到脚下");
        lore.add("下面列出附近同世界的民兵，点一个直接指挥");
        set(g, 4, item(Material.GOAT_HORN, "民兵号令总览", NamedTextColor.GOLD, lore.toArray(new String[0])), null);
        if (plugin.militia != null) {
            set(g, 10, item(Material.BELL, "全体远程集结", NamedTextColor.GOLD,
                    "当前世界里你所有已加载的民兵都向你靠拢护卫，不限距离"), e -> { plugin.militia.rallyRemote(p); openMilitiaHub(p); });
            set(g, 12, item(Material.BELL, "吹响归位号", NamedTextColor.AQUA,
                    "所有正在集结跟随你的民兵各归各位，恢复原来的岗位"), e -> { plugin.militia.menuEndRally(p); openMilitiaHub(p); });
            set(g, 14, item(Material.GOAT_HORN, "购买号令号角（" + plugin.militia.hornEmeraldPrice() + " 绿宝石）", NamedTextColor.GREEN,
                    "也可以用皮革×2 + 铁锭×1 + 绿宝石×1 合成",
                    "右键号角：吹集结/归位广播；右键民兵：单独下令"), e -> { plugin.militia.buyHorn(p); openMilitiaHub(p); });
            List<java.util.UUID> ids = plugin.militia.nearbyOwnedMilitia(p, 9);
            for (int i = 0; i < ids.size(); i++) {
                java.util.UUID id = ids.get(i);
                String summary = plugin.militia.militiaSummaryLine(p, id);
                Material icon = summary.startsWith("弓箭手") ? Material.BOW : summary.startsWith("战士") ? Material.IRON_SWORD : Material.EMERALD;
                set(g, 18 + i, item(icon, "我的民兵：" + summary, NamedTextColor.WHITE, plugin.militia.militiaInfoLines(p, id).toArray(new String[0])),
                        e -> openMilitia(p, id));
            }
        }
        set(g, 31, item(Material.ARROW, "返回菜单", NamedTextColor.WHITE), e -> plugin.openMenu(p, "menu"));
        bottomBar(g);
        p.openInventory(g.inv);
    }

    void openMilitia(Player p, java.util.UUID id) {
        if (plugin.militia != null && !plugin.militia.isEnabled()) { JiangHu.msg(p, "&e民兵系统当前没有开启"); return; }
        if (plugin.militia == null || !plugin.militia.militiaExists(id)) {
            openMilitiaHub(p);
            return;
        }
        Gui g = create("militiaorder", 4, "民兵指令");
        set(g, 4, item(Material.BOOK, "民兵当前状态", NamedTextColor.GOLD,
                plugin.militia.militiaInfoLines(p, id).toArray(new String[0])), null);
        set(g, 10, item(Material.SHIELD, "驻守在他当前位置", NamedTextColor.GREEN,
                "弓箭手站在墙上/塔楼放箭不挪窝；近战只守岗位周边"),
                e -> { plugin.militia.militiaOrder(p, id, "stand_here"); openMilitia(p, id); });
        set(g, 11, item(Material.SHIELD, "驻守到我脚下", NamedTextColor.GREEN,
                "驻守点设在你现在的位置，他自己走回这个岗位"),
                e -> { plugin.militia.militiaOrder(p, id, "stand_at_player"); openMilitia(p, id); });
        set(g, 12, item(Material.LEATHER_BOOTS, "巡逻：从他这到你脚下", NamedTextColor.AQUA,
                "民兵当前位置 ↔ 你脚下两点之间往返（至少隔 4 格）", "遇敌迎击后回到巡逻路线，走不通自动换方向"),
                e -> { plugin.militia.militiaOrder(p, id, "patrol_here"); openMilitia(p, id); });
        set(g, 13, item(Material.COMPASS, "跟随我（集结护卫）", NamedTextColor.GOLD,
                "只把这一名民兵集结到身边环形散开跟随"),
                e -> { plugin.militia.militiaOrder(p, id, "follow"); openMilitia(p, id); });
        set(g, 14, item(Material.BELL, "结束集结 / 归位", NamedTextColor.WHITE,
                "结束跟随，恢复之前的驻守/巡逻/常态守卫"),
                e -> { plugin.militia.militiaOrder(p, id, "unrally"); openMilitia(p, id); });
        set(g, 15, item(Material.VILLAGER_SPAWN_EGG, "恢复常态守卫", NamedTextColor.WHITE,
                "围绕据点分散巡逻，发现怪物自动迎击"),
                e -> { plugin.militia.militiaOrder(p, id, "guard"); openMilitia(p, id); });
        set(g, 16, item(Material.RED_BED, "把据点设在我脚下", NamedTextColor.YELLOW,
                "把这里设成他新的家/据点，之后常态守卫围绕这里"),
                e -> { plugin.militia.militiaOrder(p, id, "set_home"); openMilitia(p, id); });
        set(g, 22, item(Material.ARROW, "返回民兵列表", NamedTextColor.WHITE), e -> openMilitiaHub(p));
        set(g, 31, item(Material.BARRIER, "返回菜单", NamedTextColor.WHITE), e -> plugin.openMenu(p, "menu"));
        bottomBar(g);
        p.openInventory(g.inv);
    }

    // ---------- 传闻奇遇（旧客户端箱子界面） ----------
    void openRumors(Player p) {
        if (plugin.rumors != null && !plugin.rumors.isEnabled()) { JiangHu.msg(p, "&e传闻奇遇当前没有开启。"); return; }
        Gui g = create("rumors", 3, "传闻奇遇");
        if (plugin.rumors != null) {
            String[] info = plugin.rumors.rumorInfoLines(p).toArray(new String[0]);
            set(g, 4, item(Material.FILLED_MAP, "传闻纸条（" + plugin.rumors.priceEmeralds() + " 颗绿宝石 / 张）", NamedTextColor.GOLD, info), null);
            set(g, 11, item(Material.PAPER, "购买传闻纸条", NamedTextColor.GREEN,
                    "花 " + plugin.rumors.priceEmeralds() + " 颗绿宝石买一张传闻纸条",
                    "行商给你一处营地的模糊方位与距离区间，右键纸条随时再看"),
                    e -> { plugin.rumors.buyNote(p); openRumors(p); });
        } else {
            set(g, 4, item(Material.BARRIER, "传闻奇遇没有启用", NamedTextColor.GRAY), null);
        }
        set(g, 13, item(Material.COMPASS, "阅读背包里的传闻纸条", NamedTextColor.AQUA,
                "关掉菜单，在聊天栏和行动栏告诉你：", "从当前位置出发的大方向、距离区间、往左转还是往右转"),
                e -> { p.closeInventory(); if (plugin.rumors != null) plugin.rumors.readFirstNote(p); });
        set(g, 22, item(Material.ARROW, "返回菜单", NamedTextColor.WHITE), e -> plugin.openMenu(p, "menu"));
        bottomBar(g);
        p.openInventory(g.inv);
    }

    // ---------- 精灵（没有资源包时的箱子界面） ----------
    void openSpirits(Player p) {
        if (plugin.spirits == null) return;
        plugin.spirits.maybeStarter(p);
        Gui g = create("spirits", 6, "精灵");
        int tier = plugin.spirits.tier(p);
        double hrs = plugin.spirits.hours(p);
        List<SpiritManager.Species> bound = plugin.spirits.bound(p);
        String active = plugin.spirits.activeId(p);
        List<String> info = new ArrayList<>();
        info.add(String.format("累计专注 %.1f 小时 · 当前 %d 阶技能", hrs, tier));
        info.add("专注 10 小时解锁二阶，55 小时解锁三阶");
        info.add("被动天生生效，主动技能在精灵界面或 /spirit skill 释放");
        set(g, 4, item(Material.NETHER_STAR, "精灵 · " + bound.size() + "/6", NamedTextColor.AQUA, info.toArray(new String[0])), null);

        int slot = 10;
        for (SpiritManager.Species sp : SpiritManager.Species.values()) {
            boolean has = bound.contains(sp);
            boolean on = sp.id.equals(active);
            if (has) {
                List<String> lore = new ArrayList<>();
                lore.add("基础：" + sp.baseStats);
                lore.add("被动「" + sp.passiveName + "」：" + sp.passiveDesc);
                lore.add("主动「" + sp.skillName + "」：" + sp.skillDesc(tier));
                lore.add("	冷却 " + sp.skillCooldown(tier));
                lore.add(on ? "点一下释放主动技能" : "点一下召唤");
                set(g, slot, item(sp.egg, sp.name + (on ? " · 已召唤" : ""), sp.color, lore.toArray(new String[0])), e -> {
                    SpiritManager.Result r = on ? plugin.spirits.useSkill(p) : plugin.spirits.summon(p, sp.id);
                    JiangHu.msg(p, (r.ok() ? "&a" : "&e") + r.text());
                    openSpirits(p);
                });
            } else {
                set(g, slot, item(Material.GRAY_DYE, "未结契 · " + sp.name, NamedTextColor.DARK_GRAY,
                        "基础：" + sp.baseStats, "用抓宠球收服一只" + sp.name, "再点下方「结契」"), null);
            }
            slot++;
        }

        SpiritManager.Species hand = plugin.spirits.handBallSpecies(p);
        if (hand != null) {
            set(g, 45, item(hand.egg, "结契手上的" + hand.name, NamedTextColor.GREEN, "把抓宠球里的动物登记为精灵", "结契成功后消耗 1 个抓宠球"),
                    e -> {
                        SpiritManager.Result r = plugin.spirits.bindFromHand(p);
                        JiangHu.msg(p, (r.ok() ? "&a" : "&e") + r.text());
                        openSpirits(p);
                    });
        } else {
            set(g, 45, item(Material.HEART_OF_THE_SEA, "结契抓宠球", NamedTextColor.GRAY, "手里拿着装着动物的抓宠球", "支持猫、狼、鹦鹉、美西螈、狐狸、兔子"), null);
        }
        set(g, 47, item(Material.BLAZE_POWDER, "释放精灵技能", NamedTextColor.WHITE,
                active == null ? "先召唤一只精灵" : "释放当前召唤精灵的主动技能"),
                active == null ? null : e -> {
                    SpiritManager.Result r = plugin.spirits.useSkill(p);
                    JiangHu.msg(p, (r.ok() ? "&a" : "&e") + r.text());
                    openSpirits(p);
                });
        set(g, 49, item(Material.ARROW, "召回精灵", NamedTextColor.WHITE, "把精灵收回，不再跟随"),
                active == null ? null : e -> {
                    SpiritManager.Result r = plugin.spirits.recall(p);
                    JiangHu.msg(p, (r.ok() ? "&a" : "&e") + r.text());
                    openSpirits(p);
                });
        set(g, 53, item(Material.ARROW, "返回菜单", NamedTextColor.WHITE), e -> plugin.openMenu(p, "menu"));
        bottomBar(g);
        p.openInventory(g.inv);
    }

    void openLevels(Player p, int page) {
        Gui g = create("levels", 6, "等级奖励");
        JsonObject c = plugin.cache.get(p.getUniqueId());
        int my = c == null ? 0 : c.get("level").getAsInt();
        JsonObject nu = plugin.nextUnlockOf(c);
        List<JsonObject> rs = new ArrayList<>();
        for (JsonElement el : plugin.ranks) if (el.getAsJsonObject().get("level").getAsInt() > 0) rs.add(el.getAsJsonObject());
        int slot = 0;
        for (JsonObject r : rs) {
            if (slot >= 45) break;
            int lv = r.get("level").getAsInt();
            Material m = lv <= my ? Material.LIME_STAINED_GLASS_PANE : Material.WHITE_STAINED_GLASS_PANE;
            if (lv == my) m = Material.NETHER_STAR;
            List<String> lore = new ArrayList<>();
            lore.add(r.get("hours").getAsInt() + " 小时");
            lore.add(r.get("reward").getAsString());
            lore.add("另送 " + r.get("coins").getAsInt() + " 金币");
            if (nu != null && JiangHu.intOr(nu, "level", 0) == lv) lore.add("下一级解锁");
            ItemStack it = item(m, "Lv." + lv + " " + r.get("name").getAsString(), lv <= my ? NamedTextColor.GREEN : NamedTextColor.WHITE,
                    lore.toArray(new String[0]));
            set(g, slot++, it, null);
        }
        int infoSlot = Math.max(40, slot);
        if (infoSlot + 1 < 49) {
            set(g, infoSlot, item(Material.CLOCK, "连续专注 " + JiangHu.streakDays(c) + " 天", NamedTextColor.GOLD,
                    "当前金币加成 " + JiangHu.streakMultText(JiangHu.streakMultOf(c)), JiangHu.streakTierHint(JiangHu.streakNextOf(c))), null);
            if (nu == null) {
                set(g, infoSlot + 1, item(Material.EXPERIENCE_BOTTLE, "下一级解锁", NamedTextColor.GOLD,
                        "已满级，全部等级奖励已解锁"), null);
            } else {
                String name = JiangHu.strOr(nu, "name", "");
                String reward = JiangHu.strOr(nu, "reward", "").trim();
                set(g, infoSlot + 1, item(Material.EXPERIENCE_BOTTLE, "下一级解锁", NamedTextColor.GOLD,
                        "Lv." + JiangHu.intOr(nu, "level", 0) + " " + name + (reward.isEmpty() ? "" : " · " + reward),
                        JiangHu.nextUnlockWhenText(c, nu)), null);
            }
        }
        set(g, 49, item(Material.ARROW, "返回", NamedTextColor.WHITE), e -> plugin.openMenu(p, "menu"));
        bottomBar(g);
        p.openInventory(g.inv);
    }

    void openTpa(Player p) {
        Gui g = create("tpa", 6, "传送到玩家");
        int slot = 0;
        for (Player o : Bukkit.getOnlinePlayers()) {
            if (o.equals(p) || slot >= 45) continue;
            set(g, slot++, head(o, o.getName(), "点一下发送传送请求", "对方同意后传送过去"), run(p, "tpa " + o.getName()));
        }
        if (slot == 0) set(g, 22, item(Material.PAPER, "现在没有其他玩家在线", NamedTextColor.GRAY), null);
        set(g, 49, item(Material.ARROW, "返回", NamedTextColor.WHITE), e -> plugin.openMenu(p, "menu"));
        bottomBar(g);
        p.openInventory(g.inv);
    }

    // ---------- 管理员（分标签：最后一排切换，上面五排放按钮） ----------
    private static final String[][] ADMIN_TABS = {{"common", "常用"}, {"players", "玩家"}, {"world", "世界"}, {"events", "事件"}, {"moon", "月相"}, {"twilight", "暮色"}, {"system", "系统"}, {"revive", "复活"}};
    private static final Material[] ADMIN_TAB_ICONS = {Material.NETHER_STAR, Material.PLAYER_HEAD, Material.GRASS_BLOCK, Material.BELL, Material.CLOCK, Material.DARK_OAK_SAPLING, Material.COMMAND_BLOCK, Material.TOTEM_OF_UNDYING};

    void openAdmin(Player p) {
        openAdmin(p, "common");
    }

    void openAdmin(Player p, String tab) {
        if (!AdminMode.active(p)) return;
        String title = "管理员";
        for (String[] t : ADMIN_TABS) if (t[0].equals(tab)) title = "管理员 · " + t[1];
        Gui g = create("admin-" + tab, 6, title);
        switch (tab) {
            case "players" -> {
                int slot = 0;
                for (Player o : Bukkit.getOnlinePlayers()) {
                    if (slot >= 44) break;
                    JsonObject c = plugin.cache.get(o.getUniqueId());
                    set(g, slot++, head(o, o.getName(), c == null ? "点击管理" : String.format("Lv.%d · %.1f 小时 · %d 金币", c.get("level").getAsInt(),
                            c.get("hours").getAsDouble(), c.get("coins").getAsInt()), "点击管理"), e -> openAdminPlayer(p, o.getName()));
                }
                set(g, 44, item(Material.NAME_TAG, "不在线的玩家…", NamedTextColor.WHITE, "输入名字调数据"), e -> { p.closeInventory(); plugin.dialogs().openAdminData(p, ""); });
            }
            case "world" -> {
                set(g, 10, item(Material.SUNFLOWER, "白天", NamedTextColor.WHITE, "全服"), e -> confirm(p, "把全服改成白天？", () -> { p.closeInventory(); plugin.run(p, "time set day"); }, () -> openAdmin(p, tab)));
                set(g, 11, item(Material.BLACK_CANDLE, "夜晚", NamedTextColor.WHITE, "全服"), e -> confirm(p, "把全服改成夜晚？", () -> { p.closeInventory(); plugin.run(p, "time set night"); }, () -> openAdmin(p, tab)));
                set(g, 12, item(Material.LIGHT_BLUE_DYE, "晴天", NamedTextColor.WHITE, "全服"), e -> confirm(p, "把全服改成晴天？", () -> { p.closeInventory(); plugin.run(p, "weather clear"); }, () -> openAdmin(p, tab)));
                set(g, 13, item(Material.WATER_BUCKET, "下雨", NamedTextColor.WHITE, "全服"), e -> confirm(p, "让全服下雨？", () -> { p.closeInventory(); plugin.run(p, "weather rain"); }, () -> openAdmin(p, tab)));
                set(g, 15, item(Material.HOPPER, "清掉落物", NamedTextColor.WHITE, "附近 100 格"), e -> confirm(p, "清掉附近 100 格的掉落物？", () -> { p.closeInventory(); plugin.run(p, "remove drops 100"); }, () -> openAdmin(p, tab)));
                set(g, 16, item(Material.DIAMOND_BOOTS, "跑酷地图…", NamedTextColor.GOLD, "导入链接、设置起终点、删除导入地图", "点一下打开跑酷地图管理"), e -> openAdminParkour(p, 0));
            }
            case "events" -> {
                WorldEvents we = plugin.worldEvents;
                if (we == null) {
                    set(g, 22, item(Material.BARRIER, "世界事件没有启用", NamedTextColor.GRAY), null);
                    break;
                }
                WorldEvents.Event cur = we.activeEvent();
                List<String> lore = new ArrayList<>();
                if (!we.isEnabled()) lore.add("世界事件已关闭（world-events.enabled=false）");
                else if (cur != null) {
                    lore.add("进行中：还剩 " + we.remainingDays() + " 天（共 " + we.eventDuration() + " 天）");
                    lore.add("天气固定：" + we.weatherName(cur));
                } else {
                    lore.add("当前没有事件");
                    lore.add("下一场大约 " + we.nextEventDays() + " 天后（无事件日最多 50 天）");
                }
                lore.add("月相事件不会重置无事件日计时");
                set(g, 4, item(Material.BELL, "世界事件", NamedTextColor.GOLD, lore.toArray(new String[0])), null);
                int[] slots = {10, 11, 12, 13};
                Material[] mats = {Material.IRON_SWORD, Material.ROTTEN_FLESH, Material.FERMENTED_SPIDER_EYE, Material.SKELETON_SKULL};
                NamedTextColor[] cols = {NamedTextColor.RED, NamedTextColor.GOLD, NamedTextColor.GREEN, NamedTextColor.DARK_RED};
                WorldEvents.Event[] evs = WorldEvents.Event.values();
                for (int i = 0; i < evs.length; i++) {
                    WorldEvents.Event ev = evs[i];
                    set(g, slots[i], item(mats[i], "开启" + ev.name + (cur == ev ? "（重开）" : ""), cols[i], "持续 10–30 天 · 全服主世界", "天气固定：" + we.weatherName(ev)),
                            e -> confirm(p, "开启世界事件「" + ev.name + "」（持续 10–30 天，全服生效）？", () -> {
                                p.closeInventory();
                                boolean ok = we.start(ev, 0, true);
                                if (!ok) JiangHu.msg(p, "&c世界事件已关闭（world-events.enabled=false）");
                            }, () -> openAdmin(p, tab)));
                }
                set(g, 22, item(Material.BARRIER, "结束当前事件", cur == null ? NamedTextColor.DARK_GRAY : NamedTextColor.RED, cur == null ? "当前没有事件" : "立刻结束「" + cur.name + "」"),
                        cur == null ? null : e -> confirm(p, "立刻结束世界事件「" + cur.name + "」？", () -> {
                            p.closeInventory();
                            we.end(true);
                        }, () -> openAdmin(p, tab)));
            }
            case "moon" -> {
                set(g, 10, item(Material.RED_DYE, "血月", NamedTextColor.RED, "今晚开始 / 结束", "全服"), e -> confirm(p, "开启或结束血月（全服）？", () -> { p.closeInventory(); plugin.run(p, "jh bloodmoon"); }, () -> openAdmin(p, tab)));
                set(g, 11, item(Material.BLACK_DYE, "黑月", NamedTextColor.DARK_GRAY, "今晚开始 / 结束", "全服"), e -> confirm(p, "开启或结束黑月（全服）？", () -> { p.closeInventory(); plugin.run(p, "jh blackmoon"); }, () -> openAdmin(p, tab)));
                set(g, 12, item(Material.WITHER_ROSE, "死月", NamedTextColor.DARK_PURPLE, "今晚开始 / 结束", "全服，怪会拆墙"), e -> confirm(p, "开启或结束死月（全服，怪会拆墙）？", () -> { p.closeInventory(); plugin.run(p, "jh deathmoon"); }, () -> openAdmin(p, tab)));
                for (int k = 1; k <= 3; k++) {
                    int kind = k;
                    set(g, 18 + k, item(Material.WITHER_SKELETON_SKULL, MoonWither.name(kind), NamedTextColor.WHITE, "召唤到前方 15 格"),
                            e -> confirm(p, "在前方 15 格召唤" + MoonWither.name(kind) + "？", () -> { p.closeInventory(); plugin.moonWither.adminSummon(p, kind); }, () -> openAdmin(p, tab)));
                }
                set(g, 28, item(Material.CHEST, "月相道具", NamedTextColor.GOLD, "点一下看列表，点道具给自己"), e -> openAdminItems(p, false, 0));
            }
            case "twilight" -> {
                if (plugin.twilight == null) {
                    set(g, 22, item(Material.BARRIER, "暮色世界没有启用", NamedTextColor.GRAY), null);
                    break;
                }
                boolean on = plugin.twilight.enabled();
                set(g, 10, item(on ? Material.LIME_DYE : Material.GRAY_DYE, "暮色世界：" + (on ? "开放中" : "已关闭"), NamedTextColor.GOLD, on ? "点一下关闭（管理员照常能进）" : "点一下开放"),
                        e -> confirm(p, on ? "关闭暮色世界？" : "开放暮色世界？", () -> { plugin.twilight.toggle(p); openAdmin(p, tab); }, () -> openAdmin(p, tab)));
                set(g, 11, item(Material.DARK_OAK_SAPLING, "去暮色世界", NamedTextColor.WHITE, "管理员直达"), e -> { p.closeInventory(); plugin.twilight.adminTp(p); });
                set(g, 12, item(Material.GRASS_BLOCK, "回主世界", NamedTextColor.WHITE, "出生点"), e -> { p.closeInventory(); plugin.twilight.adminBack(p); });
                int slot = 19;
                for (TwilightBoss.Type t : TwilightBoss.TYPES.values()) {
                    set(g, slot++, item(Material.ZOMBIE_HEAD, "召唤" + t.name(), NamedTextColor.WHITE, "前方 8 格"),
                            e -> confirm(p, "在前方召唤" + t.name() + "？", () -> { p.closeInventory(); plugin.twilightBoss.adminSummon(p, t.id()); }, () -> openAdmin(p, tab)));
                }
                set(g, 28, item(Material.CHEST, "暮色道具", NamedTextColor.GOLD, "信物和首领奖励", "点道具给自己"), e -> openAdminItems(p, true, 0));
            }
            case "system" -> {
                set(g, 10, item(Material.COMPASS, "网页管理", NamedTextColor.WHITE, "网页上能看到所有玩家"), run(p, "web"));
                set(g, 11, item(Material.WRITABLE_BOOK, "保存世界", NamedTextColor.WHITE), run(p, "save-all"));
            }
            case "revive" -> {
                if (plugin.revives == null) {
                    set(g, 22, item(Material.BARRIER, "每日复活没有启用", NamedTextColor.GRAY), null);
                    break;
                }
                int slot = 0;
                for (Player o : Bukkit.getOnlinePlayers()) {
                    if (slot >= 44) break;
                    ReviveManager.Snapshot rs = plugin.revives.snapshot(o.getUniqueId());
                    set(g, slot++, head(o, o.getName(),
                            "今日剩余 " + rs.remaining() + " 次 · 番茄 " + rs.tomatoes() + " 个",
                            "基础 " + plugin.revives.dailyLives() + " + 番茄 " + rs.tomatoes() + " − 已用 " + rs.used() + " 次",
                            rs.locked() ? "已用完锁定" : "未锁定",
                            "点一下重置他的今日复活状态（要确认）"),
                            e -> confirm(p, "重置 " + o.getName() + " 的今日复活状态？",
                                    () -> resetReviveOne(p, o.getName()),
                                    () -> openAdmin(p, "revive")));
                }
                if (slot == 0) set(g, 22, item(Material.PAPER, "现在没有玩家在线", NamedTextColor.GRAY), null);
                set(g, 44, item(Material.RED_DYE, "重置全部今日复活", NamedTextColor.RED,
                        "清空所有已知记录的今日复活状态",
                        "包括离线玩家（和 /jh revive reset all 一样）",
                        "点一下要先确认"),
                        e -> confirm(p, "重置所有人的今日复活状态（包括离线记录）？",
                                () -> resetRevive(p, "all"),
                                () -> openAdmin(p, "revive")));
            }
            default -> { // 常用：改自己（箱子界面关掉再执行，不受 MCGUI 影响）
                set(g, 10, item(Material.GRASS_BLOCK, "我切生存", NamedTextColor.WHITE), run(p, "gamemode survival"));
                set(g, 11, item(Material.DIAMOND_BLOCK, "我切创造", NamedTextColor.WHITE), run(p, "gamemode creative"));
                set(g, 12, item(Material.ENDER_EYE, "我切旁观", NamedTextColor.WHITE), run(p, "gamemode spectator"));
                set(g, 13, item(Material.ELYTRA, "我的飞行开关", NamedTextColor.WHITE), run(p, "fly"));
                set(g, 14, item(Material.GLASS, "隐身开关", NamedTextColor.WHITE), run(p, "vanish"));
                set(g, 15, item(Material.GOLDEN_APPLE, "回满血", NamedTextColor.WHITE), run(p, "heal"));
                set(g, 16, item(Material.COOKED_BEEF, "吃饱", NamedTextColor.WHITE), run(p, "feed"));
                set(g, 19, item(Material.SUNFLOWER, "白天", NamedTextColor.WHITE, "全服"), e -> confirm(p, "把全服改成白天？", () -> { p.closeInventory(); plugin.run(p, "time set day"); }, () -> openAdmin(p, tab)));
                set(g, 20, item(Material.LIGHT_BLUE_DYE, "晴天", NamedTextColor.WHITE, "全服"), e -> confirm(p, "把全服改成晴天？", () -> { p.closeInventory(); plugin.run(p, "weather clear"); }, () -> openAdmin(p, tab)));
                set(g, 21, item(Material.SPYGLASS, "查方块记录", NamedTextColor.WHITE, "开/关，点方块看谁动过"), run(p, "co i"));
                if (plugin.villages != null) {
                    set(g, 22, item(Material.EMERALD, "文化村庄管理", NamedTextColor.WHITE, "放置、修复、重置、跨日和行商"),
                            e -> plugin.villages.openAdmin(p));
                }
            }
        }
        adminTabBar(g, p, tab);
        p.openInventory(g.inv);
    }

    /** 重置全部复活状态（走 /jh revive reset all 同一路径），然后回到管理员「复活」标签 */
    private void resetRevive(Player p, String who) {
        p.closeInventory();
        if (!AdminMode.active(p) || plugin.revives == null) return;
        plugin.revives.command(p, new String[]{"revive", "reset", who});
        Bukkit.getScheduler().runTaskLater(plugin, () -> {
            if (p.isOnline() && AdminMode.active(p)) openAdmin(p, "revive");
        }, 3L);
    }

    /** 管理员单人重置：直接调 resetOne，不经过命令字符串（避免在线玩家名为 all 时被当成重置全部） */
    private void resetReviveOne(Player p, String who) {
        p.closeInventory();
        if (!AdminMode.active(p) || plugin.revives == null) return;
        String name = plugin.revives.resetOne(who);
        if (name == null) JiangHu.msg(p, "&c找不到玩家 " + who);
        else JiangHu.msg(p, "&a已重置 " + name + " 的今日复活状态");
        Bukkit.getScheduler().runTaskLater(plugin, () -> {
            if (p.isOnline() && AdminMode.active(p)) openAdmin(p, "revive");
        }, 3L);
    }

    /** 最后一排：八个标签 + 返回菜单 */
    private void adminTabBar(Gui g, Player p, String cur) {
        for (int i = 0; i < ADMIN_TABS.length; i++) {
            String key = ADMIN_TABS[i][0];
            boolean on = key.equals(cur) || cur.startsWith(key + ":");
            ItemStack it = item(on ? Material.LIME_STAINED_GLASS_PANE : ADMIN_TAB_ICONS[i], ADMIN_TABS[i][1], on ? NamedTextColor.GREEN : NamedTextColor.WHITE, on ? "当前" : "点击切换");
            set(g, 45 + i, it, on && !cur.contains(":") ? null : e -> openAdmin(p, key));
        }
        set(g, 53, item(Material.ARROW, "返回菜单", NamedTextColor.WHITE), e -> plugin.openMenu(p, "menu"));
        bottomBar(g);
    }

    // ---------- 跑酷地图管理（世界 → 跑酷地图…） ----------
    private static final int PARKOUR_PAGE = 43;

    private static String locText(int[] p) {
        return p == null ? "未设" : p[0] + "," + p[1] + "," + p[2];
    }

    private static String truncate(String s, int max) {
        if (s == null) return "";
        return s.length() <= max ? s : s.substring(0, max - 1) + "…";
    }

    void openAdminParkour(Player p, int page) {
        if (!AdminMode.active(p)) return;
        if (plugin.parkour == null) {
            Gui g = create("admin-world:parkour", 3, "跑酷地图管理");
            set(g, 13, item(Material.BARRIER, "跑酷世界没有启用", NamedTextColor.GRAY), null);
            set(g, 22, item(Material.ARROW, "返回", NamedTextColor.WHITE), e -> openAdmin(p, "world"));
            p.openInventory(g.inv);
            return;
        }
        ParkourImporter imp = plugin.parkour.importer();
        List<ItemStack> icons = new ArrayList<>();
        List<Consumer<InventoryClickEvent>> acts = new ArrayList<>();
        for (ParkourImporter.Draft d : imp.drafts()) {
            List<String> lore = new ArrayList<>();
            lore.add("草稿 id：" + d.id + " · " + d.difficulty + " · " + d.sx + "×" + d.sy + "×" + d.sz);
            lore.add("起点：" + locText(d.start) + " · 检查点 " + d.checkpoints.size() + " 个");
            lore.add("终点：" + locText(d.finish));
            if (d.format != null) lore.add("格式：" + d.format);
            if (d.warning != null) lore.add(d.warning);
            lore.add("点一下管理（开始设置起终点 / 取消导入）");
            icons.add(item(Material.PAPER, "草稿：" + d.name, NamedTextColor.YELLOW, lore.toArray(new String[0])));
            String did = d.id;
            acts.add(e -> openAdminParkourDraft(p, did));
        }
        for (ParkourMap m : plugin.parkour.importedMaps()) {
            int sx = m.layers.get(0).get(0).length(), sy = m.layers.size(), sz = m.layers.get(0).size();
            List<String> lore = new ArrayList<>();
            lore.add("地图 id：" + m.id + " · " + m.difficulty + " · " + sx + "×" + sy + "×" + sz);
            lore.add("起点：" + locText(m.start) + " · 检查点 " + m.checkpoints.size() + " 个 · 终点：" + locText(m.finish));
            lore.add("点一下管理（重新设置起终点 / 删除地图）");
            icons.add(item(Material.FILLED_MAP, "导入地图：" + m.name, NamedTextColor.GREEN, lore.toArray(new String[0])));
            String mid = m.id;
            acts.add(e -> openAdminParkourMap(p, mid));
        }
        for (ParkourImporter.LinkStatus s : imp.linkStatuses()) {
            Material mat = switch (s.status) {
                case "done" -> Material.LIME_DYE;
                case "draft" -> Material.YELLOW_DYE;
                case "error" -> Material.RED_DYE;
                case "pending", "new" -> Material.GRAY_DYE;
                default -> Material.PAPER;
            };
            NamedTextColor col = switch (s.status) {
                case "done" -> NamedTextColor.GREEN;
                case "draft" -> NamedTextColor.YELLOW;
                case "error" -> NamedTextColor.RED;
                default -> NamedTextColor.GRAY;
            };
            List<String> lore = new ArrayList<>();
            lore.add("第 " + s.lineNo + " 行 · 难度 " + s.difficulty);
            lore.add(truncate(s.url, 48));
            lore.add("状态：" + s.statusText);
            if (s.warning != null) lore.add(s.warning);
            if ("error".equals(s.status) && s.retryable) lore.add("点一下重试这一行");
            else if ("error".equals(s.status)) lore.add("请修改 links.txt 里的这一行");
            icons.add(item(mat, "链接：" + s.name, col, lore.toArray(new String[0])));
            if (s.retryable) {
                String hash = s.hash;
                acts.add(e -> {
                    imp.retryLine(p, hash);
                    Bukkit.getScheduler().runTaskLater(plugin, () -> {
                        if (p.isOnline() && AdminMode.active(p)) openAdminParkour(p, 0);
                    }, 2L);
                });
            } else {
                acts.add(null);
            }
        }
        int pages = Math.max(1, (icons.size() + PARKOUR_PAGE - 1) / PARKOUR_PAGE);
        int pg = Math.max(0, Math.min(pages - 1, page));
        Gui g = create("admin-world:parkour", 6, "跑酷地图管理" + (pages > 1 ? "（" + (pg + 1) + "/" + pages + "）" : ""));
        int from = pg * PARKOUR_PAGE;
        for (int i = from; i < Math.min(icons.size(), from + PARKOUR_PAGE); i++) {
            set(g, i - from, icons.get(i), acts.get(i));
        }
        if (icons.isEmpty()) {
            set(g, 22, item(Material.PAPER, "还没有导入的地图或链接", NamedTextColor.GRAY,
                    "在面板里编辑 plugins/MiniWorld/parkour/links.txt", "每行填一个地图文件的直接下载链接"), null);
        }
        if (pg > 0) set(g, 43, item(Material.ARROW, "上一页", NamedTextColor.WHITE), e -> openAdminParkour(p, pg - 1));
        if (pg + 1 < pages) set(g, 44, item(Material.ARROW, "下一页", NamedTextColor.WHITE), e -> openAdminParkour(p, pg + 1));
        set(g, 49, item(Material.CLOCK, "重新检查链接文件", NamedTextColor.AQUA, "马上检查 links.txt 并重试失败的链接"), e -> {
            imp.rescanNow(p);
            Bukkit.getScheduler().runTaskLater(plugin, () -> {
                if (p.isOnline() && AdminMode.active(p)) openAdminParkour(p, 0);
            }, 3L);
        });
        set(g, 53, item(Material.ARROW, "返回", NamedTextColor.WHITE), e -> openAdmin(p, "world"));
        bottomBar(g);
        p.openInventory(g.inv);
    }

    void openAdminParkourDraft(Player p, String id) {
        if (!AdminMode.active(p)) return;
        ParkourImporter.Draft d = plugin.parkour == null ? null : plugin.parkour.importer().draft(id);
        if (d == null) {
            JiangHu.msg(p, "&7草稿已经不存在了");
            openAdminParkour(p, 0);
            return;
        }
        Gui g = create("admin-world:parkour-draft", 3, "草稿 · " + d.name);
        List<String> lore = new ArrayList<>();
        lore.add("草稿 id：" + d.id);
        lore.add("尺寸：" + d.sx + "×" + d.sy + "×" + d.sz + " · 难度：" + d.difficulty);
        lore.add("起点：" + locText(d.start) + " · 检查点 " + d.checkpoints.size() + " 个");
        lore.add("终点：" + locText(d.finish));
        if (d.origin != null) lore.add("原点：" + d.origin[0] + "," + d.origin[1] + "," + d.origin[2]);
        if (d.format != null) lore.add("格式：" + d.format);
        if (d.sourceUrl != null && !d.sourceUrl.isEmpty()) lore.add(truncate(d.sourceUrl, 48));
        if (d.warning != null) lore.add(d.warning);
        set(g, 4, item(Material.PAPER, d.name, NamedTextColor.YELLOW, lore.toArray(new String[0])), null);
        set(g, 11, item(Material.LIME_DYE, "开始设置起终点", NamedTextColor.GREEN,
                "传送到草稿上方，快捷栏换成设置工具", "右键脚下的方块设起点/检查点/终点，保存后立刻可玩"), e -> {
            p.closeInventory();
            if (!plugin.parkour.editor().startEdit(p, d.id)) {
                Bukkit.getScheduler().runTaskLater(plugin, () -> {
                    if (p.isOnline() && AdminMode.active(p)) openAdminParkourDraft(p, d.id);
                }, 2L);
            }
        });
        set(g, 15, item(Material.BARRIER, "取消导入", NamedTextColor.RED,
                "清除已经放好的方块并删除草稿", "点一下还要确认"), e -> confirm(p, "取消导入「" + d.name + "」并清除已放的方块？", () -> {
            plugin.parkour.editor().cancelDraft(p, d.id);
            Bukkit.getScheduler().runTaskLater(plugin, () -> {
                if (p.isOnline() && AdminMode.active(p)) openAdminParkour(p, 0);
            }, 1L);
        }, () -> openAdminParkourDraft(p, d.id)));
        set(g, 22, item(Material.ARROW, "返回", NamedTextColor.WHITE), e -> openAdminParkour(p, 0));
        bottomBar(g);
        p.openInventory(g.inv);
    }

    void openAdminParkourMap(Player p, String id) {
        if (!AdminMode.active(p)) return;
        ParkourMap m = plugin.parkour == null ? null : plugin.parkour.mapById(id);
        if (m == null || !plugin.parkour.isImportedMap(m.id)) {
            JiangHu.msg(p, "&7这张导入地图已经不存在了");
            openAdminParkour(p, 0);
            return;
        }
        Gui g = create("admin-world:parkour-map", 3, "导入地图 · " + m.name);
        int sx = m.layers.get(0).get(0).length(), sy = m.layers.size(), sz = m.layers.get(0).size();
        List<String> lore = new ArrayList<>();
        lore.add("地图 id：" + m.id + " · " + m.difficulty + " · " + sx + "×" + sy + "×" + sz);
        lore.add("起点：" + locText(m.start) + " · 检查点 " + m.checkpoints.size() + " 个 · 终点：" + locText(m.finish));
        if (m.description != null && !m.description.isEmpty()) lore.add(truncate(m.description, 40));
        set(g, 4, item(Material.FILLED_MAP, m.name, NamedTextColor.GREEN, lore.toArray(new String[0])), null);
        set(g, 11, item(Material.LIME_DYE, "重新设置起终点", NamedTextColor.GREEN, "进入编辑模式，保存后更新这张图"), e -> {
            p.closeInventory();
            if (!plugin.parkour.editor().startEdit(p, m.id)) {
                Bukkit.getScheduler().runTaskLater(plugin, () -> {
                    if (p.isOnline() && AdminMode.active(p)) openAdminParkourMap(p, m.id);
                }, 2L);
            }
        });
        set(g, 15, item(Material.BARRIER, "删除地图", NamedTextColor.RED, "清除方块、地图文件和成绩记录", "点一下还要确认"),
                e -> confirm(p, "删除导入地图「" + m.name + "」？方块和成绩都会清除", () -> {
                    plugin.parkour.editor().deleteImportedMap(p, m.id);
                    Bukkit.getScheduler().runTaskLater(plugin, () -> {
                        if (p.isOnline() && AdminMode.active(p)) openAdminParkour(p, 0);
                    }, 1L);
                }, () -> openAdminParkourMap(p, m.id)));
        set(g, 22, item(Material.ARROW, "返回", NamedTextColor.WHITE), e -> openAdminParkour(p, 0));
        bottomBar(g);
        p.openInventory(g.inv);
    }

    /** 月相 / 暮色道具列表，点一下给自己一份；一页 43 个（44、45 留给翻页，最后一行是管理员标签栏） */
    void openAdminItems(Player p, boolean twilight, int page) {
        if (!AdminMode.active(p)) return;
        List<MoonItems.Def> defs = new ArrayList<>();
        for (MoonItems.Def d : MoonItems.DEFS.values()) if ((d.pool() == 5 || d.pool() == 6) == twilight) defs.add(d);
        int pages = Math.max(1, (defs.size() + 42) / 43);
        int pg = Math.max(0, Math.min(pages - 1, page));
        String tab = twilight ? "twilight" : "moon";
        Gui g = create("admin-" + tab + ":items", 6, (twilight ? "暮色道具" : "月相道具") + (pages > 1 ? "（" + (pg + 1) + "/" + pages + "）" : ""));
        for (int i = pg * 43, slot = 0; i < defs.size() && slot < 43; i++, slot++) {
            MoonItems.Def d = defs.get(i);
            ItemStack it = plugin.moonItems.create(d.id(), Math.max(1, Math.min(d.amount(), 64)));
            ItemMeta meta = it.getItemMeta();
            List<Component> lore = meta.hasLore() && meta.lore() != null ? new ArrayList<>(meta.lore()) : new ArrayList<>();
            lore.add(t("点一下给自己 ×" + d.amount(), NamedTextColor.YELLOW));
            meta.lore(lore);
            it.setItemMeta(meta);
            set(g, slot, it, e -> {
                plugin.moonItems.give(p, d.id(), d.amount());
                JiangHu.msg(p, "&a已给你 " + d.name() + " ×" + d.amount());
            });
        }
        adminTabBar(g, p, tab + ":items");
        if (pages > 1) {
            set(g, 43, item(Material.ARROW, "上一页", NamedTextColor.WHITE), e -> openAdminItems(p, twilight, pg - 1));
            set(g, 44, item(Material.ARROW, "下一页", NamedTextColor.WHITE), e -> openAdminItems(p, twilight, pg + 1));
        }
        p.openInventory(g.inv);
    }

    JsonObject viewOf(String name) {
        Player t = Bukkit.getPlayerExact(name);
        JsonObject c = t == null ? null : plugin.cache.get(t.getUniqueId());
        return c != null ? c : adminView.get(name.toLowerCase());
    }

    void openAdminPlayer(Player p, String name) {
        if (!AdminMode.active(p)) return;
        Gui g = create("admin:" + name, 6, "管理 " + name);
        JsonObject c = viewOf(name);
        OfflinePlayer op = Bukkit.getOfflinePlayer(name);
        int lv = c == null ? 0 : c.get("level").getAsInt();
        set(g, 4, head(op, name, c == null ? "数据同步中" : String.format("Lv.%d · %.1f 小时", lv, c.get("hours").getAsDouble()),
                c == null ? "" : c.get("coins").getAsInt() + " 金币 · 飞行券 " + c.get("fly_claim").getAsInt() + "/" + c.get("fly_global").getAsInt()), null);
        int max = Math.max(0, plugin.ranks.size() - 1);

        set(g, 9, item(Material.EXPERIENCE_BOTTLE, "等级", NamedTextColor.AQUA, "右边几个按钮改等级", "降级会收回对应的领地格"), null);
        set(g, 10, item(Material.RED_CONCRETE, "设为 Lv.0", NamedTextColor.WHITE), e -> confirm(p, "确认修改 " + name + " 的数据？", () -> admin(p, name, "level", 0, "set", false), () -> openAdminPlayer(p, name)));
        set(g, 11, item(Material.ORANGE_CONCRETE, "降 1 级", NamedTextColor.WHITE), e -> confirm(p, "确认修改 " + name + " 的数据？", () -> admin(p, name, "level", Math.max(0, lv - 1), "set", false), () -> openAdminPlayer(p, name)));
        set(g, 12, item(Material.LIME_CONCRETE, "升 1 级（发奖励）", NamedTextColor.WHITE), e -> confirm(p, "确认修改 " + name + " 的数据？", () -> admin(p, name, "level", lv + 1, "set", true), () -> openAdminPlayer(p, name)));
        set(g, 13, item(Material.GREEN_CONCRETE, "升 1 级（不发奖励）", NamedTextColor.WHITE), e -> confirm(p, "确认修改 " + name + " 的数据？", () -> admin(p, name, "level", lv + 1, "set", false), () -> openAdminPlayer(p, name)));
        set(g, 14, item(Material.BEACON, "满级（不发奖励）", NamedTextColor.WHITE, "直接到 Lv." + max), e -> confirm(p, "确认修改 " + name + " 的数据？", () -> admin(p, name, "level", max, "set", false), () -> openAdminPlayer(p, name)));
        set(g, 15, item(Material.NETHER_STAR, "满级（发全部奖励）", NamedTextColor.GOLD, "一路升上去，金币物品都会发"), e -> confirm(p, "确认修改 " + name + " 的数据？", () -> admin(p, name, "level", max, "set", true), () -> openAdminPlayer(p, name)));
        set(g, 16, item(Material.WRITABLE_BOOK, "自定义数值…", NamedTextColor.WHITE, "填任意数"), e -> { p.closeInventory(); plugin.dialogs().openAdminData(p, name); });

        set(g, 18, item(Material.GOLD_INGOT, "金币", NamedTextColor.GOLD), null);
        set(g, 19, item(Material.GOLD_NUGGET, "+100", NamedTextColor.WHITE), e -> confirm(p, "确认修改 " + name + " 的数据？", () -> admin(p, name, "coins", 100, "add", false), () -> openAdminPlayer(p, name)));
        set(g, 20, item(Material.GOLD_INGOT, "+1000", NamedTextColor.WHITE), e -> confirm(p, "确认修改 " + name + " 的数据？", () -> admin(p, name, "coins", 1000, "add", false), () -> openAdminPlayer(p, name)));
        set(g, 21, item(Material.GOLD_BLOCK, "+10000", NamedTextColor.WHITE), e -> confirm(p, "确认修改 " + name + " 的数据？", () -> admin(p, name, "coins", 10000, "add", false), () -> openAdminPlayer(p, name)));
        set(g, 22, item(Material.IRON_NUGGET, "−1000", NamedTextColor.WHITE), e -> confirm(p, "确认修改 " + name + " 的数据？", () -> admin(p, name, "coins", -1000, "add", false), () -> openAdminPlayer(p, name)));
        set(g, 23, item(Material.BUCKET, "清零", NamedTextColor.WHITE), e -> confirm(p, "确认修改 " + name + " 的数据？", () -> admin(p, name, "coins", 0, "set", false), () -> openAdminPlayer(p, name)));

        set(g, 27, item(Material.FEATHER, "领地飞行券", NamedTextColor.WHITE), null);
        set(g, 28, item(Material.FEATHER, "+1", NamedTextColor.WHITE), e -> confirm(p, "确认修改 " + name + " 的数据？", () -> admin(p, name, "fly_claim", 1, "add", false), () -> openAdminPlayer(p, name)));
        set(g, 29, item(Material.FEATHER, "+3", NamedTextColor.WHITE), e -> confirm(p, "确认修改 " + name + " 的数据？", () -> admin(p, name, "fly_claim", 3, "add", false), () -> openAdminPlayer(p, name)));
        set(g, 30, item(Material.BUCKET, "清零", NamedTextColor.WHITE), e -> confirm(p, "确认修改 " + name + " 的数据？", () -> admin(p, name, "fly_claim", 0, "set", false), () -> openAdminPlayer(p, name)));
        set(g, 31, item(Material.PHANTOM_MEMBRANE, "全图飞行券", NamedTextColor.WHITE), null);
        set(g, 32, item(Material.PHANTOM_MEMBRANE, "+1", NamedTextColor.WHITE), e -> confirm(p, "确认修改 " + name + " 的数据？", () -> admin(p, name, "fly_global", 1, "add", false), () -> openAdminPlayer(p, name)));
        set(g, 33, item(Material.PHANTOM_MEMBRANE, "+3", NamedTextColor.WHITE), e -> confirm(p, "确认修改 " + name + " 的数据？", () -> admin(p, name, "fly_global", 3, "add", false), () -> openAdminPlayer(p, name)));
        set(g, 34, item(Material.BUCKET, "清零", NamedTextColor.WHITE), e -> confirm(p, "确认修改 " + name + " 的数据？", () -> admin(p, name, "fly_global", 0, "set", false), () -> openAdminPlayer(p, name)));

        set(g, 37, item(Material.ENDER_PEARL, "传送过去", NamedTextColor.WHITE), run(p, "tp " + name));
        set(g, 38, item(Material.LEAD, "拉过来", NamedTextColor.WHITE), run(p, "tp " + name + " " + p.getName()));
        set(g, 39, item(Material.CHEST, "看背包", NamedTextColor.WHITE), run(p, "invsee " + name));
        set(g, 40, item(Material.ENDER_CHEST, "看末影箱", NamedTextColor.WHITE), run(p, "enderchest " + name));
        set(g, 41, item(Material.CLOCK, "清零今日下单次数", NamedTextColor.WHITE), e -> confirm(p, "确认修改 " + name + " 的数据？", () -> admin(p, name, "orders", 0, "set", false), () -> openAdminPlayer(p, name)));
        set(g, 43, item(Material.TNT, "重置这个玩家", NamedTextColor.RED, "等级、金币、时长、飞行券全部清零"), e -> confirm(p, "重置 " + name + "？",
                () -> admin(p, name, "reset", 0, "set", false), () -> openAdminPlayer(p, name)));

        set(g, 49, item(Material.ARROW, "返回", NamedTextColor.WHITE), e -> openAdmin(p, "players"));
        bottomBar(g);
        p.openInventory(g.inv);
    }

    void confirm(Player p, String title, Runnable yes, Runnable no) {
        if (plugin.dialogMenus() != null && plugin.dialogMenus().supported(p)) {
            plugin.dialogMenus().confirm(p, title, yes, no);
            return;
        }
        openChestConfirm(p, title, yes, no);
    }

    private void openChestConfirm(Player p, String title, Runnable yes, Runnable no) {
        Gui g = create("confirm", 3, title);
        // 点一次就清掉按钮并关界面，连点/双击不会把同一个操作执行两次
        set(g, 11, item(Material.LIME_WOOL, "确定", NamedTextColor.GREEN), e -> {
            if (g.actions.isEmpty()) return;
            g.actions.clear();
            p.closeInventory();
            yes.run();
        });
        set(g, 15, item(Material.RED_WOOL, "取消", NamedTextColor.RED), e -> {
            if (g.actions.isEmpty()) return;
            g.actions.clear();
            p.closeInventory();
            no.run();
        });
        p.openInventory(g.inv);
    }

    /** 调网页接口改数据，改完刷新这个面板 */
    void admin(Player p, String name, String action, int amount, String mode, boolean rewards) {
        plugin.api.post("/api/server/admin", Map.of("by", p.getName(), "action", action, "target", name,
                "amount", amount, "mode", mode, "rewards", rewards)).thenAccept(r -> plugin.runMain(() -> {
            if (!p.isOnline()) return;
            if (r.has("error")) {
                JiangHu.msg(p, "&c" + r.get("error").getAsString());
                return;
            }
            JsonObject pl = r.getAsJsonObject("player");
            adminView.put(name.toLowerCase(), pl);
            Player t = Bukkit.getPlayerExact(name);
            JsonObject c = t == null ? null : plugin.cache.get(t.getUniqueId());
            if (c != null) {
                for (String k : List.of("coins", "level", "hours", "fly_claim", "fly_global")) c.add(k, pl.get(k));
                // 缓存被直接改了，下一轮同步看到的可能和缓存一样（changed=false），这里立刻刷新等级加成/精灵/HUD
                if (plugin.levelBonus != null) plugin.levelBonus.refresh(t);
                if (plugin.spirits != null) plugin.spirits.onSync();
                if (plugin.hud != null) plugin.hud.tickAll();
            }
            // /api/server/admin 只回少量字段，立刻补拉一轮同步修正 next/discount/limit/orders 等派生字段
            if (t != null) plugin.requestSync();
            JiangHu.msg(p, "&a" + pl.get("name").getAsString() + "：Lv." + pl.get("level").getAsInt() + " · " + pl.get("hours").getAsDouble()
                    + " 小时 · " + pl.get("coins").getAsInt() + " 金币");
            InventoryHolder top = p.getOpenInventory().getTopInventory().getHolder();
            if (top instanceof Gui g) {
                if (g.kind.startsWith("admin") || g.kind.equals("confirm")) openAdminPlayer(p, name);
            } else if (!(top instanceof ShopGui.Holder) && !(top instanceof VillageGui.Holder)) {
                // 确认界面点确定后已关闭：没有开着别的菜单就回到这个玩家的管理面板
                openAdminPlayer(p, name);
            }
        }));
    }
}
