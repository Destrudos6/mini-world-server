package site.zefx.jianghu;

import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import org.bukkit.Bukkit;
import org.bukkit.Material;
import org.bukkit.Sound;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.event.inventory.ClickType;
import org.bukkit.event.inventory.InventoryClickEvent;
import org.bukkit.event.inventory.InventoryDragEvent;
import org.bukkit.inventory.InventoryHolder;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.ItemStack;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.Consumer;

/** 文化村庄箱子界面（旧客户端与机器人走这里）。所有页 6 行。 */
final class VillageGui implements Listener {
    static final class Holder implements InventoryHolder {
        final String kind;
        final String villageId;
        final Map<Integer, Consumer<InventoryClickEvent>> actions = new HashMap<>();
        Inventory inv;

        Holder(String kind, String villageId) {
            this.kind = kind;
            this.villageId = villageId == null ? "" : villageId;
        }

        @Override
        public Inventory getInventory() {
            return inv;
        }
    }

    private final VillageManager manager;
    private final JiangHu plugin;

    VillageGui(VillageManager manager) {
        this.manager = manager;
        this.plugin = manager.plugin;
    }

    private Holder create(String kind, String vid, String title) {
        Holder h = new Holder(kind, vid);
        h.inv = Bukkit.createInventory(h, 54, Component.text(title));
        return h;
    }

    private void set(Holder h, int slot, ItemStack it, Consumer<InventoryClickEvent> act) {
        h.inv.setItem(slot, it);
        if (act != null) h.actions.put(slot, act);
    }

    private void bottom(Holder h) {
        ItemStack glass = MenuGui.item(Material.GRAY_STAINED_GLASS_PANE, " ", NamedTextColor.GRAY);
        for (int i = 45; i < 54; i++) if (h.inv.getItem(i) == null) h.inv.setItem(i, glass);
    }

    private static String clip(String s, int max) {
        if (s == null) return "";
        return s.length() <= max ? s : s.substring(0, max);
    }

    /** 交易/打开界面后刷新当前箱子页（只刷商店/出售/行商，避免打断其他页）。 */
    void refreshIfOpen(Player p) {
        if (p == null || !p.isOnline()) return;
        InventoryHolder topHolder = p.getOpenInventory().getTopInventory().getHolder();
        if (!(topHolder instanceof Holder cur)) return;
        String kind = cur.kind;
        String vid = cur.villageId;
        if (!"shop".equals(kind) && !"sell".equals(kind) && !"hawker".equals(kind) && !"quests".equals(kind)) return;
        Bukkit.getScheduler().runTask(plugin, () -> {
            if (!p.isOnline()) return;
            InventoryHolder now = p.getOpenInventory().getTopInventory().getHolder();
            if (!(now instanceof Holder h)) return;
            if (!kind.equals(h.kind) || !vid.equals(h.villageId)) return;
            switch (kind) {
                case "shop" -> openShop(p, vid);
                case "sell" -> openSell(p, vid);
                case "hawker" -> openHawker(p);
                case "quests" -> openQuests(p, vid);
                default -> {
                }
            }
        });
    }

    // ---------- 监听 ----------
    @EventHandler
    public void onDrag(InventoryDragEvent e) {
        if (e.getInventory().getHolder() instanceof Holder) e.setCancelled(true);
    }

    @EventHandler
    public void onClick(InventoryClickEvent e) {
        if (!(e.getView().getTopInventory().getHolder() instanceof Holder h)) return;
        e.setCancelled(true);
        if (!(e.getWhoClicked() instanceof Player p)) return;
        Inventory top = e.getView().getTopInventory();
        if ("donate".equals(h.kind)
                && e.getClickedInventory() != null && e.getClickedInventory() != top && e.getRawSlot() >= top.getSize()) {
            if (e.getClick() != ClickType.LEFT && e.getClick() != ClickType.RIGHT
                    && e.getClick() != ClickType.SHIFT_LEFT && e.getClick() != ClickType.SHIFT_RIGHT) return;
            ItemStack cur = e.getCurrentItem();
            if (cur == null || cur.getType().isAir()) return;
            Village v = manager.village(h.villageId);
            if (v == null) return;
            boolean whole = e.getClick().isShiftClick();
            manager.donate(p, v, cur.getType(), whole ? cur.getAmount() : 1, whole, e);
            Bukkit.getScheduler().runTask(plugin, () -> {
                if (p.isOnline()) openDonate(p, h.villageId);
            });
            return;
        }
        if (e.getClickedInventory() != top) return;
        Consumer<InventoryClickEvent> a = h.actions.get(e.getRawSlot());
        if (a == null) return;
        p.playSound(p.getLocation(), Sound.UI_BUTTON_CLICK, 0.4f, 1f);
        a.accept(e);
    }

    // ---------- 首页 ----------
    void openHome(Player p) {
        Holder h = create("home", "", "文化村庄");
        int found = manager.discoveredCount(p.getUniqueId());
        int total = manager.villages().size();
        int left = manager.hawkerDaysLeft();
        List<String> info = new ArrayList<>();
        info.add("已发现 " + found + "/" + total + " 座文化村庄");
        info.add(manager.homeRepLine(p));
        info.add(manager.homeSiegeLine(p));
        info.add("今日行商：" + manager.hawkerCulture().displayName + "文化 · " + left + " 天后轮换");
        info.add("走进村庄就能发现它，捐赠材料一起建设");
        set(h, 4, MenuGui.item(Material.BOOK, "文化村庄", NamedTextColor.GOLD, info.toArray(new String[0])), null);
        set(h, 10, MenuGui.item(Material.FILLED_MAP, "文化档案", NamedTextColor.WHITE, "7 种文化的简介、特产、称号和项目"),
                e -> manager.openCultures(p));
        set(h, 11, MenuGui.item(Material.VILLAGER_SPAWN_EGG, "已发现的村庄", NamedTextColor.WHITE, "已发现 " + found + "/" + total + " 座"),
                e -> manager.openVillages(p));
        set(h, 12, MenuGui.item(Material.EMERALD, "行商", NamedTextColor.WHITE,
                "今日行商：" + manager.hawkerCulture().displayName + "文化 · 还剩 " + left + " 天轮换",
                "用金币买跨文化特产，每 3 天换一个文化"),
                e -> manager.openHawker(p));
        set(h, 13, MenuGui.item(Material.PAPER, "说明", NamedTextColor.WHITE, "怎么发现、捐赠、投票和传送"),
                e -> manager.openHelp(p));
        set(h, 49, MenuGui.item(Material.ARROW, "返回", NamedTextColor.WHITE), e -> plugin.openMenu(p, "menu"));
        bottom(h);
        p.openInventory(h.inv);
    }

    // ---------- 文化档案 ----------
    private static String goodsNames(VillageCulture c) {
        StringBuilder sb = new StringBuilder();
        for (VillageCulture.GoodDef g : c.goods()) {
            if (sb.length() > 0) sb.append("、");
            sb.append(g.name);
        }
        return sb.toString();
    }

    private String discoveredOf(Player p, VillageCulture c) {
        int total = 0, seen = 0;
        for (Village v : manager.villages()) {
            if (v.culture != c) continue;
            total++;
            if (manager.isDiscovered(v, p.getUniqueId())) seen++;
        }
        if (total == 0) return "未发现（还没有" + c.displayName + "文化的村庄）";
        if (seen == 0) return "未发现（0/" + total + "）";
        return "已发现 " + seen + "/" + total;
    }

    void openCultures(Player p) {
        Holder h = create("cultures", "", "文化档案");
        int[] slots = {10, 11, 12, 13, 14, 15, 16};
        VillageCulture[] cs = VillageCulture.values();
        for (int i = 0; i < cs.length && i < slots.length; i++) {
            VillageCulture c = cs[i];
            List<String> lore = new ArrayList<>();
            lore.add("主题：" + c.theme);
            lore.add("特产：" + goodsNames(c));
            lore.add(discoveredOf(p, c));
            set(h, slots[i], MenuGui.item(c.icon, c.displayName + "文化", NamedTextColor.WHITE, lore.toArray(new String[0])),
                    e -> manager.openCulture(p, c));
        }
        set(h, 49, MenuGui.item(Material.ARROW, "返回", NamedTextColor.WHITE), e -> manager.openHome(p));
        bottom(h);
        p.openInventory(h.inv);
    }

    private static String plotName(int plotIndex) {
        return switch (plotIndex) {
            case 0 -> "西";
            case 1 -> "东";
            case 2 -> "南";
            case 3 -> "北（奇观）";
            default -> "?";
        };
    }

    void openCulture(Player p, VillageCulture c) {
        if (c == null) return;
        Holder h = create("culture", "", "文化 · " + c.displayName);
        List<String> intro = new ArrayList<>();
        intro.add(c.intro);
        intro.add("主题：" + c.theme);
        intro.add(discoveredOf(p, c));
        set(h, 4, MenuGui.item(c.icon, c.displayName + "文化", NamedTextColor.GOLD, intro.toArray(new String[0])), null);

        int gslot = 10;
        for (int i = 0; i < c.goods().size() && i < 3; i++) {
            VillageCulture.GoodDef g = c.goods().get(i);
            List<String> lore = new ArrayList<>();
            lore.add("基础价：" + g.price + " 金币" + (g.amount > 1 ? " / " + g.amount + " 个" : ""));
            lore.add("效果：" + g.effect);
            if (i == 0) lore.add("解锁：村庄存在即可买");
            else if (i == 1) lore.add("解锁：完成任意 1 个普通项目且达到「熟悉」");
            else lore.add("解锁：3 个普通项目全部完成且达到「可靠」");
            set(h, gslot++, MenuGui.item(g.material, g.name, NamedTextColor.WHITE, lore.toArray(new String[0])), null);
        }
        int[] t = manager.tiers();
        int tslot = 19;
        for (int i = 0; i < 4; i++) {
            String tierName = RepTier.of(i).label;
            String title = c.title(i);
            set(h, tslot++, MenuGui.item(Material.NAME_TAG, "称号「" + title + "」", NamedTextColor.WHITE,
                    "声望 " + t[i] + " 起（" + tierName + "）"), null);
        }
        List<VillageBlueprints.ProjectDef> defs = VillageBlueprints.PROJECTS.get(c);
        int pslot = 28;
        if (defs != null) {
            for (VillageBlueprints.ProjectDef d : defs) {
                List<String> lore = new ArrayList<>();
                lore.add("地块：" + plotName(d.plotIndex) + (d.wonder ? " · 奇观" : ""));
                lore.add(d.stageName(1) + " → " + d.stageName(2) + " → " + d.stageName(3));
                set(h, pslot++, MenuGui.item(d.icon(), d.name, d.wonder ? NamedTextColor.GOLD : NamedTextColor.WHITE,
                        lore.toArray(new String[0])), null);
            }
        }
        int vslot = 37;
        for (Village v : manager.villages()) {
            if (v.culture != c || vslot >= 44) continue;
            boolean seen = manager.isDiscovered(v, p.getUniqueId()) || AdminMode.active(p);
            if (seen) {
                set(h, vslot++, MenuGui.item(v.culture.icon, v.name, NamedTextColor.WHITE,
                        "已发现 · " + manager.currentProjectLine(v)), e -> manager.openVillage(p, v.id));
            } else {
                set(h, vslot++, MenuGui.item(Material.GRAY_DYE, "未发现的" + c.displayName + "村庄", NamedTextColor.GRAY,
                        "未发现", "走近 48 格内就能发现"), null);
            }
        }
        set(h, 49, MenuGui.item(Material.ARROW, "返回", NamedTextColor.WHITE), e -> manager.openCultures(p));
        bottom(h);
        p.openInventory(h.inv);
    }

    // ---------- 村庄列表 ----------
    void openVillages(Player p) {
        Holder h = create("villages", "", "已发现的村庄");
        boolean admin = AdminMode.active(p);
        int[] slots = {10, 11, 12, 13, 14, 15, 16, 19, 20, 21, 22, 23, 24, 25};
        int i = 0;
        for (Village v : manager.villages()) {
            if (!admin && !manager.isDiscovered(v, p.getUniqueId())) continue;
            if (i >= slots.length) break;
            List<String> lore = new ArrayList<>();
            lore.add(v.culture.displayName + "文化 · " + v.x + ", " + v.y + ", " + v.z);
            lore.add(manager.tierLine(v, p.getUniqueId()));
            lore.add("当前：" + manager.currentProjectLine(v));
            lore.add(v.discounted ? "奇观已落成 · 特产 9 折" : "奇观未落成");
            set(h, slots[i++], MenuGui.item(v.culture.icon, v.name, NamedTextColor.WHITE, lore.toArray(new String[0])),
                    e -> manager.openVillage(p, v.id));
        }
        int hidden = admin ? 0 : manager.undiscoveredCount(p.getUniqueId());
        if (hidden > 0 || i == 0) {
            String msg = hidden > 0 ? "还有 " + hidden + " 座未发现" : "还没有发现任何村庄，走近 48 格内就能发现";
            set(h, 4, MenuGui.item(Material.GRAY_DYE, "未发现的村庄", NamedTextColor.GRAY, msg), null);
        }
        set(h, 49, MenuGui.item(Material.ARROW, "返回", NamedTextColor.WHITE), e -> manager.openHome(p));
        bottom(h);
        p.openInventory(h.inv);
    }

    // ---------- 村庄主页 ----------
    private String siegeLine(Village v) {
        return manager.siege == null ? "未安排" : manager.siege.statusLine(v);
    }

    private String questSummary(Player p, Village v) {
        int offers = 0;
        if (manager.quests != null) {
            for (VillageQuests.QuestOffer o : manager.quests.offersFor(v, p.getUniqueId())) {
                if (!manager.quests.acceptedToday(v, p.getUniqueId(), o.template)) offers++;
            }
        }
        PlayerVillage pv = manager.findPv(v, p.getUniqueId());
        int active = pv == null || pv.active == null ? 0 : pv.active.size();
        return "可接 " + offers + " 个 · 进行中 " + active + " 个";
    }

    void openVillage(Player p, String id) {
        Village v = manager.village(id);
        if (v == null) return;
        Holder h = create("village", v.id, "村庄 · " + v.name);
        UUID u = p.getUniqueId();
        List<String> head = new ArrayList<>();
        head.add(manager.tierLine(v, u));
        head.add("你的贡献：" + manager.contribOf(v, u) + " 件");
        head.add("当前项目：" + manager.currentProjectLine(v));
        VillageBlueprints.ProjectDef def = manager.currentDef(v);
        ProjectState ps = def == null ? null : v.projects.get(def.id);
        LinkedHashMap<Material, Integer> req = manager.currentReq(v);
        if (def == null || ps == null || req == null) {
            head.add("所有建筑已建成");
        } else {
            head.add("阶段 " + (ps.stage + 1) + "「" + def.stageName(ps.stage + 1) + "」缺料：");
            for (Map.Entry<Material, Integer> e : req.entrySet()) {
                int need = e.getValue();
                int have = Math.min(ps.progress.getOrDefault(e.getKey(), 0), need);
                int lack = need - have;
                head.add(label(e.getKey()) + " " + have + "/" + need + (lack > 0 ? "（还缺 " + lack + "）" : " 已齐"));
            }
        }
        head.add("守村战：" + siegeLine(v));
        head.add("今日委托：" + questSummary(p, v));
        head.add("今日行商：" + manager.hawkerCulture().displayName + "文化 · 还剩 " + manager.hawkerDaysLeft() + " 天轮换");
        if (v.discounted) head.add("奇观已落成：特产永久 9 折");
        set(h, 4, MenuGui.item(v.culture.icon, v.name, NamedTextColor.GOLD, head.toArray(new String[0])), null);

        set(h, 10, MenuGui.item(Material.CHEST, "捐赠材料", NamedTextColor.WHITE, "捐材料建设当前项目",
                "左键 1 件 · Shift 整组 · 一键补齐"), e -> manager.openDonate(p, v.id));
        set(h, 11, MenuGui.item(Material.EMERALD, "特产商店", NamedTextColor.WHITE,
                "买 3 种特产 · 每日 0 点补货",
                "卖本村收购材料和特产回购"),
                e -> manager.openShop(p, v.id));
        set(h, 12, MenuGui.item(Material.PAPER, "委托任务", NamedTextColor.WHITE,
                "今日委托：" + questSummary(p, v),
                "交材料、限时送达、寻回失物、拜访地点",
                "完成后得金币、声望和经验"),
                e -> manager.openQuests(p, v.id));

        String lock = manager.voteLockLine(v, u);
        String mine = manager.myVote(v, u);
        List<String> voteLore = new ArrayList<>();
        if (lock != null) voteLore.add(lock);
        List<VillageBlueprints.ProjectDef> cand = manager.voteCandidates(v);
        if (cand.isEmpty()) {
            voteLore.add("现在没有可投的项目");
        } else {
            for (VillageBlueprints.ProjectDef d : cand) {
                int n = manager.votesFor(v, d.id);
                voteLore.add(d.name + "：" + n + " 票" + (d.id.equals(mine) ? "（你已投）" : ""));
            }
        }
        set(h, 13, MenuGui.item(Material.COMPARATOR, "投票", lock != null ? NamedTextColor.GRAY : NamedTextColor.WHITE,
                voteLore.toArray(new String[0])), e -> manager.openVote(p, v.id));

        set(h, 14, MenuGui.item(Material.IRON_SWORD, "守村战", NamedTextColor.WHITE,
                "状态：" + siegeLine(v),
                "盗匪来袭时和守卫一起守住村庄，胜利得声望和金币"), e -> openVillage(p, v.id));
        set(h, 15, MenuGui.item(Material.BOOK, "编年史", NamedTextColor.WHITE, "共 " + v.chronicle.size() + " 条"),
                e -> manager.openChronicle(p, v.id));
        set(h, 16, MenuGui.item(Material.ENDER_PEARL, "传送", NamedTextColor.WHITE, "传送到村口到达点", "会进入传送冷却"),
                e -> plugin.menuGui.confirm(p, "传送到「" + v.name + "」？（会进入传送冷却）", () -> {
                    p.closeInventory();
                    manager.teleport(p, v);
                }, () -> openVillage(p, v.id)));
        set(h, 49, MenuGui.item(Material.ARROW, "返回", NamedTextColor.WHITE), e -> manager.openVillages(p));
        bottom(h);
        p.openInventory(h.inv);
    }

    // ---------- 捐赠 ----------
    void openDonate(Player p, String id) {
        Village v = manager.village(id);
        if (v == null) return;
        Holder h = create("donate", v.id, "捐赠 · 当前项目");
        List<String> head = new ArrayList<>();
        head.add("当前：" + v.name + " · " + manager.currentProjectLine(v));
        head.add("点自己背包里的材料：左键捐 1 件，Shift+左键捐整组");
        set(h, 4, MenuGui.item(Material.CHEST, "捐赠材料", NamedTextColor.GOLD, head.toArray(new String[0])), null);
        VillageBlueprints.ProjectDef def = manager.currentDef(v);
        LinkedHashMap<Material, Integer> req = manager.currentReq(v);
        if (def == null || req == null) {
            set(h, 22, MenuGui.item(Material.BARRIER, "已全部建成", NamedTextColor.GRAY, "这座村庄已经没有可捐的项目"), null);
        } else {
            ProjectState ps = v.projects.computeIfAbsent(def.id, k -> new ProjectState());
            head.add("阶段 " + (ps.stage + 1) + "「" + def.stageName(ps.stage + 1) + "」");
            set(h, 4, MenuGui.item(Material.CHEST, "捐赠材料", NamedTextColor.GOLD, head.toArray(new String[0])), null);
            int slot = 10;
            for (Map.Entry<Material, Integer> e : req.entrySet()) {
                if (slot >= 45) break;
                Material m = e.getKey();
                int need = e.getValue();
                int have = Math.min(ps.progress.getOrDefault(m, 0), need);
                int lack = need - have;
                ItemStack it = MenuGui.item(m, label(m) + " " + have + "/" + need,
                        lack == 0 ? NamedTextColor.GREEN : NamedTextColor.WHITE,
                        lack > 0 ? "还缺 " + lack : "已捐够",
                        "已捐进度 " + have + "/" + need);
                set(h, slot++, it, null);
            }
            set(h, 45, MenuGui.item(Material.HOPPER, "一键补齐", NamedTextColor.GREEN, "把背包里当前阶段缺的材料一次捐完"), e -> {
                Village vv = manager.village(h.villageId);
                if (vv == null) return;
                manager.fillAll(p, vv);
                openDonate(p, h.villageId);
            });
        }
        set(h, 49, MenuGui.item(Material.ARROW, "返回", NamedTextColor.WHITE), e -> manager.openVillage(p, h.villageId));
        bottom(h);
        p.openInventory(h.inv);
    }

    // ---------- 委托 ----------
    private String offerObjective(VillageQuests.QuestOffer o) {
        if (o == null) return "";
        return switch (o.type) {
            case VillageQuests.TYPE_DELIVER -> "交 " + o.amount + " 份" + label(o.material) + "，背包凑齐后点交付";
            case VillageQuests.TYPE_COURIER -> "带 " + o.amount + " 份" + label(o.material)
                    + "去 " + VillageQuests.targetText(o.target) + " 附近（半径 " + manager.quests.arriveRadius() + " 格）";
            case VillageQuests.TYPE_FETCH -> "去 " + VillageQuests.targetText(o.target) + " 附近拾取失物";
            case VillageQuests.TYPE_VISIT -> "去 " + VillageQuests.targetText(o.target) + " 附近看看";
            default -> "";
        };
    }

    private String activeObjective(Village v, Player p, QuestState q) {
        return switch (q.type) {
            case VillageQuests.TYPE_DELIVER -> "交 " + q.amount + " 份" + label(q.material)
                    + "（背包 " + manager.countInInventory(p, q.material) + "）";
            case VillageQuests.TYPE_COURIER -> "带 " + q.amount + " 份" + label(q.material)
                    + "去 " + VillageQuests.targetText(q.target) + " 附近（背包 "
                    + (q.material == null ? 0 : manager.countInInventory(p, q.material)) + "）";
            case VillageQuests.TYPE_FETCH -> "去 " + VillageQuests.targetText(q.target) + " 附近拾取失物";
            case VillageQuests.TYPE_VISIT -> "去 " + VillageQuests.targetText(q.target) + " 附近看看";
            default -> "";
        };
    }

    private static String rewardLine(int coins, int rep, int xp, String item) {
        String s = "金币 " + coins + " · 声望 " + rep + " · 经验 " + xp;
        if (item != null && !item.isEmpty()) {
            VillageCulture.GoodDef g = VillageGoods.def(item);
            s += " · " + (g == null ? "特产" : g.name) + " ×1";
        }
        return s;
    }

    void openQuests(Player p, String id) {
        Village v = manager.village(id);
        if (v == null) return;
        Holder h = create("quests", v.id, "委托 · " + v.name);
        UUID u = p.getUniqueId();
        manager.quests.expireCheckFor(u, v);
        PlayerVillage pv = manager.findPv(v, u);
        int activeCount = pv == null || pv.active == null ? 0 : pv.active.size();
        List<String> head = new ArrayList<>();
        head.add("村庄：" + v.name + " · " + v.culture.displayName + "文化");
        head.add("每日委托同村同一天一致；每天 0 点换新");
        head.add("已接 " + activeCount + "/" + manager.quests.maxActive() + " 个 · 放弃扣 "
                + manager.quests.failRep() + " 声望");
        head.add("上面是今日可接，中间是进行中；下方按钮交付或放弃");
        set(h, 4, MenuGui.item(Material.PAPER, "委托任务", NamedTextColor.GOLD, head.toArray(new String[0])), null);

        List<VillageQuests.QuestOffer> offers = manager.quests.offersFor(v, u);
        int slot = 10;
        for (VillageQuests.QuestOffer o : offers) {
            if (slot >= 13) break;
            boolean acceptedToday = manager.quests.acceptedToday(v, u, o.template);
            List<String> lore = new ArrayList<>();
            lore.add("类型：" + VillageQuests.typeName(o.type));
            lore.add("目标：" + offerObjective(o));
            lore.add("时限：" + o.minutes + " 分钟");
            lore.add("奖励：" + rewardLine(o.rewardCoins, o.rewardRep, o.rewardXp, o.rewardItem));
            lore.add(acceptedToday ? "今天已接过，明天再来" : "点击接取");
            Material m = o.material != null ? o.material : Material.LANTERN;
            set(h, slot++, MenuGui.item(m, VillageQuests.typeName(o.type) + "：" + o.title,
                    acceptedToday ? NamedTextColor.GRAY : NamedTextColor.WHITE, lore.toArray(new String[0])), e -> {
                Village vv = manager.village(h.villageId);
                if (vv == null) return;
                manager.quests.accept(p, vv, o.type);
                openQuests(p, h.villageId);
            });
        }

        List<QuestState> actives = pv == null || pv.active == null ? List.of() : pv.active;
        long now = System.currentTimeMillis();
        boolean anyDeliver = false;
        for (int i = 0; i < actives.size() && i < 3; i++) {
            QuestState q = actives.get(i);
            long left = Math.max(0, (q.deadline - now + 999L) / 1000L);
            List<String> lore = new ArrayList<>();
            lore.add("类型：" + VillageQuests.typeName(q.type));
            lore.add("剩余：" + left + " 秒");
            lore.add("目标：" + activeObjective(v, p, q));
            lore.add("奖励：" + rewardLine(q.rewardCoins, q.rewardRep, q.rewardXp, q.rewardItem));
            set(h, 19 + i, MenuGui.item(Material.WRITABLE_BOOK,
                    "进行中：" + VillageQuests.typeName(q.type) + " · " + q.title,
                    NamedTextColor.AQUA, lore.toArray(new String[0])), null);
            if (VillageQuests.TYPE_DELIVER.equals(q.type)) {
                anyDeliver = true;
                set(h, 28 + i, MenuGui.item(Material.LIME_DYE, "交付",
                        NamedTextColor.GREEN, "交付委托：" + q.title,
                        "需要 " + label(q.material) + " ×" + q.amount,
                        "背包已有 " + manager.countInInventory(p, q.material)),
                        e -> {
                            Village vv = manager.village(h.villageId);
                            if (vv == null) return;
                            if (!manager.quests.deliver(p, vv, q.id)) openQuests(p, h.villageId);
                        });
            }
            set(h, 37 + i, MenuGui.item(Material.BARRIER, "放弃",
                    NamedTextColor.RED, "放弃委托：" + q.title,
                    "会扣 " + manager.quests.failRep() + " 声望"),
                    e -> plugin.menuGui.confirm(p,
                            "放弃委托会扣 " + manager.quests.failRep() + " 声望，确定？",
                            () -> {
                                p.closeInventory();
                                Village vv = manager.village(h.villageId);
                                if (vv != null) manager.quests.abandon(p, vv, q.id);
                                openQuests(p, h.villageId);
                            },
                            () -> openQuests(p, h.villageId)));
        }
        if (actives.isEmpty()) {
            set(h, 22, MenuGui.item(Material.GRAY_DYE, "还没有接取委托", NamedTextColor.GRAY,
                    "点上方今日可接的项目接取"), null);
        }
        if (!anyDeliver) {
            set(h, 28, MenuGui.item(Material.GRAY_STAINED_GLASS_PANE, " ", NamedTextColor.GRAY), null);
        }
        set(h, 49, MenuGui.item(Material.ARROW, "返回", NamedTextColor.WHITE), e -> manager.openVillage(p, h.villageId));
        bottom(h);
        p.openInventory(h.inv);
    }

    // ---------- 投票 ----------
    void openVote(Player p, String id) {
        Village v = manager.village(id);
        if (v == null) return;
        Holder h = create("vote", v.id, "下一个项目");
        UUID u = p.getUniqueId();
        String lock = manager.voteLockLine(v, u);
        List<String> info = new ArrayList<>();
        info.add("当前项目：" + manager.currentProjectLine(v));
        info.add("当前项目完工时按票数决定，平票按固定顺序");
        info.add("奇观在三个普通项目后自动成为当前项目");
        if (lock != null) info.add(lock);
        set(h, 4, MenuGui.item(Material.COMPARATOR, "投票说明", NamedTextColor.GOLD, info.toArray(new String[0])), null);
        String mine = manager.myVote(v, u);
        int slot = 10;
        for (VillageBlueprints.ProjectDef d : manager.voteCandidates(v)) {
            int n = manager.votesFor(v, d.id);
            boolean voted = d.id.equals(mine);
            List<String> lore = new ArrayList<>();
            lore.add("项目 ID：" + d.id);
            lore.add("票数：" + n);
            lore.add(voted ? "你已投给这个项目，点击可改投" : "点击投票");
            if (lock != null) lore.add(lock);
            Material m = voted ? Material.LIME_DYE : Material.GRAY_DYE;
            set(h, slot++, MenuGui.item(m, d.name, NamedTextColor.WHITE, lore.toArray(new String[0])), e -> {
                Village vv = manager.village(h.villageId);
                if (vv == null) return;
                if (manager.castVote(p, vv, d.id)) openVote(p, h.villageId);
            });
        }
        if (slot == 10) {
            set(h, 22, MenuGui.item(Material.PAPER, "没有可投的项目", NamedTextColor.GRAY,
                    lock != null ? lock : "当前项目完成后会自动进入下一个项目"), null);
        }
        set(h, 49, MenuGui.item(Material.ARROW, "返回", NamedTextColor.WHITE), e -> manager.openVillage(p, h.villageId));
        bottom(h);
        p.openInventory(h.inv);
    }

    // ---------- 编年史 ----------
    void openChronicle(Player p, String id) {
        Village v = manager.village(id);
        if (v == null) return;
        Holder h = create("chronicle", v.id, "编年史");
        int slot = 0;
        for (String line : v.chronicle) {
            if (slot >= 45) break;
            set(h, slot++, MenuGui.item(Material.PAPER, clip(line, 32), NamedTextColor.WHITE), null);
        }
        if (slot == 0) set(h, 22, MenuGui.item(Material.PAPER, "还没有记录", NamedTextColor.GRAY), null);
        set(h, 49, MenuGui.item(Material.ARROW, "返回", NamedTextColor.WHITE), e -> manager.openVillage(p, h.villageId));
        bottom(h);
        p.openInventory(h.inv);
    }

    // ---------- 商店 ----------
    void openShop(Player p, String id) {
        Village v = manager.village(id);
        if (v == null) return;
        Holder h = create("shop", v.id, "特产 · " + v.name);
        UUID u = p.getUniqueId();
        int tier = manager.tierOf(v, u).index;
        double mult = manager.trades.buyMultiplier(tier);
        List<String> head = new ArrayList<>();
        head.add("文化：" + v.culture.displayName + "文化");
        head.add(manager.tierLine(v, u));
        head.add("你的购买价倍率：×" + (Math.round(mult * 100) / 100.0) + "（" + RepTier.of(tier).label + "档）");
        if (v.discounted) head.add("奇观已落成：价格再 ×" + manager.cfgDouble("trade.wonder-discount", 0.9) + "（已计入）");
        head.add("今日库存每天 0 点补满；左上 3 格是特产，下方可去出售物资");
        set(h, 4, MenuGui.item(Material.EMERALD, "特产商店", NamedTextColor.GOLD, head.toArray(new String[0])), null);
        int slot = 10;
        for (VillageCulture.GoodDef g : v.culture.goods()) {
            List<String> lacks = manager.trades.unlockLacks(v, g, u);
            int stock = v.stock.getOrDefault(g.id, 0);
            int price = manager.trades.buyPrice(v, g, tier);
            List<String> lore = new ArrayList<>();
            lore.add("价格：" + price + " 金币" + (g.amount > 1 ? " / " + g.amount + " 个" : ""));
            lore.add("今日库存：" + stock);
            lore.add("基础价：" + g.price + " 金币");
            lore.add("效果：" + g.effect);
            boolean locked = !lacks.isEmpty();
            if (locked) {
                lore.addAll(lacks);
            } else if (stock <= 0) {
                lore.add("今日售罄，明天 0 点补货");
            } else {
                lore.add("点击买 1" + (g.amount > 1 ? " 份（" + g.amount + " 个）" : " 个"));
            }
            ItemStack it = MenuGui.item(g.material, g.name,
                    locked ? NamedTextColor.GRAY : NamedTextColor.WHITE, lore.toArray(new String[0]));
            if (g.amount > 1) it.setAmount(Math.min(g.material.getMaxStackSize(), g.amount));
            set(h, slot++, it, e -> {
                Village vv = manager.village(h.villageId);
                if (vv != null) manager.trades.buyVillage(p, vv, g.id);
            });
        }
        set(h, 45, MenuGui.item(Material.GOLD_INGOT, "出售物资", NamedTextColor.WHITE,
                "卖本村收购材料和本村特产换金币"), e -> manager.openSell(p, v.id));
        set(h, 46, MenuGui.item(Material.EMERALD, "行商", NamedTextColor.WHITE,
                "今日行商：" + manager.hawkerCulture().displayName + "文化 · " + manager.hawkerDaysLeft() + " 天后轮换"),
                e -> manager.openHawker(p));
        set(h, 49, MenuGui.item(Material.ARROW, "返回", NamedTextColor.WHITE), e -> manager.openVillage(p, h.villageId));
        bottom(h);
        p.openInventory(h.inv);
    }

    // ---------- 出售 ----------
    void openSell(Player p, String id) {
        Village v = manager.village(id);
        if (v == null) return;
        Holder h = create("sell", v.id, "出售物资");
        UUID u = p.getUniqueId();
        String lock = manager.trades.sellLockLine(v, u);
        List<String> head = new ArrayList<>();
        head.add("村庄：" + v.name + " · " + v.culture.displayName + "文化");
        head.add("左键卖 1 件，Shift+左键整组卖出；特产按份回购");
        if (lock != null) {
            head.add(lock);
        } else {
            head.add("本地收购材料和本村特产都可以卖");
        }
        set(h, 4, MenuGui.item(Material.GOLD_INGOT, "出售物资", NamedTextColor.GOLD, head.toArray(new String[0])), null);
        int slot = 10;
        for (Map.Entry<Material, Integer> e : v.culture.accepts.entrySet()) {
            Material mat = e.getKey();
            int price = e.getValue();
            int have = manager.countInInventory(p, mat);
            List<String> lore = new ArrayList<>();
            lore.add("收购价：" + price + " 金币 / 个");
            lore.add("你有：" + have + " 个");
            if (lock != null) lore.add(lock);
            else if (have <= 0) lore.add("背包里没有");
            else lore.add("左键卖 1 个 · Shift 卖整组");
            ItemStack it = MenuGui.item(mat, label(mat),
                    lock != null ? NamedTextColor.GRAY : NamedTextColor.WHITE, lore.toArray(new String[0]));
            set(h, slot++, it, ev -> {
                Village vv = manager.village(h.villageId);
                if (vv != null) manager.trades.sellMaterial(p, vv, mat, ev.getClick().isShiftClick());
            });
        }
        slot = 14;
        for (VillageCulture.GoodDef g : v.culture.goods()) {
            int price = manager.trades.sellPrice(g);
            int have = manager.trades.countGood(p, g.id);
            int bundle = Math.max(1, g.amount);
            List<String> lore = new ArrayList<>();
            lore.add("回购价：" + price + " 金币" + (bundle > 1 ? " / " + bundle + " 个" : ""));
            lore.add("你有：" + have + " 个" + (bundle > 1 ? "（每 " + bundle + " 个一份）" : ""));
            if (lock != null) lore.add(lock);
            else if (have < bundle) lore.add("需要 " + bundle + " 个才能卖一份");
            else lore.add("左键卖 1 份 · Shift 卖所有整份");
            ItemStack it = MenuGui.item(g.material, g.name,
                    lock != null ? NamedTextColor.GRAY : NamedTextColor.WHITE, lore.toArray(new String[0]));
            if (bundle > 1) it.setAmount(Math.min(g.material.getMaxStackSize(), bundle));
            set(h, slot++, it, ev -> {
                Village vv = manager.village(h.villageId);
                if (vv != null) manager.trades.sellGood(p, vv, g.id, ev.getClick().isShiftClick());
            });
        }
        set(h, 49, MenuGui.item(Material.ARROW, "返回", NamedTextColor.WHITE), e -> manager.openShop(p, h.villageId));
        bottom(h);
        p.openInventory(h.inv);
    }

    // ---------- 行商 ----------
    void openHawker(Player p) {
        Holder h = create("hawker", "", "行商");
        HawkerState hk = manager.hawker();
        VillageCulture c = manager.hawkerCulture();
        List<String> head = new ArrayList<>();
        head.add("今日行商：" + c.displayName + "文化 · 还剩 " + manager.hawkerDaysLeft() + " 天轮换");
        head.add("下次轮换：" + (hk == null ? "-" : manager.dayText(hk.endDay)));
        head.add("价格为基础价 ×" + manager.cfgDouble("hawker.price-multiplier", 1.2) + "，不吃声望和奇观折扣");
        head.add("每周期每人每种限购 " + Math.max(0, manager.cfgInt("hawker.per-player-limit", 2)) + " 件");
        set(h, 4, MenuGui.item(Material.EMERALD, "行商", NamedTextColor.GOLD, head.toArray(new String[0])), null);
        int limit = Math.max(0, manager.cfgInt("hawker.per-player-limit", 2));
        int slot = 10;
        for (VillageCulture.GoodDef g : c.goods()) {
            int price = manager.trades.hawkerPrice(g);
            int stock = hk == null ? 0 : hk.stock.getOrDefault(g.id, 0);
            int bought = manager.trades.hawkerBought(p, g.id);
            List<String> lore = new ArrayList<>();
            lore.add("价格：" + price + " 金币" + (g.amount > 1 ? " / " + g.amount + " 个" : ""));
            lore.add("本周期剩余：" + stock);
            lore.add("你已买：" + bought + " / " + limit + "（每周期每人限购 " + limit + " 件）");
            lore.add("效果：" + g.effect);
            boolean canBuy = stock > 0 && (limit <= 0 || bought < limit);
            if (stock <= 0) lore.add("本周期已售完，下个周期再来");
            else if (limit > 0 && bought >= limit) lore.add("已达限购，下个周期可再买");
            else lore.add("点击买 1" + (g.amount > 1 ? " 份（" + g.amount + " 个）" : " 个"));
            ItemStack it = MenuGui.item(g.material, g.name,
                    canBuy ? NamedTextColor.WHITE : NamedTextColor.GRAY, lore.toArray(new String[0]));
            if (g.amount > 1) it.setAmount(Math.min(g.material.getMaxStackSize(), g.amount));
            set(h, slot++, it, e -> manager.trades.buyHawker(p, g.id));
        }
        if (manager.plugin.rumors != null) {
            set(h, 48, MenuGui.item(Material.PAPER, "传闻纸条（绿宝石×" + manager.plugin.rumors.priceEmeralds() + "）", NamedTextColor.GOLD,
                    "固定出售：不占特产库存，花绿宝石买",
                    "写着一处主世界小营地的模糊方位和距离区间",
                    "右键纸条可随时查看从你当前位置出发怎么找"),
                    e -> { manager.plugin.rumors.buyNote(p); });
        }
        set(h, 49, MenuGui.item(Material.ARROW, "返回", NamedTextColor.WHITE), e -> manager.openHome(p));
        bottom(h);
        p.openInventory(h.inv);
    }

    // ---------- 说明 ----------
    void openHelp(Player p) {
        Holder h = create("help", "", "文化村庄说明");
        String[][] rows = {
                {"发现", "走到村庄 48 格内自动发现，首次发现 +5 声望"},
                {"捐赠", "站在村庄 32 格内打开村庄页 → 捐赠材料；左键捐 1 件，Shift+左键捐整组，可一键补齐"},
                {"声望", "每捐 4 件材料 +1 声望，每天最多 +40；声望分陌生 / 熟悉 / 可靠 / 挚友四档"},
                {"建设", "每个文化有 3 个普通项目和 1 个奇观，每个项目 3 个阶段；捐够材料自动建成并解锁新特产"},
                {"商店", "村庄页 → 特产商店：买 3 种特产（G2 需完成任意 1 个普通项目且熟悉，G3 需 3 个普通项目且可靠）；声望越高越便宜，陌生档加价，奇观落成再 9 折"},
                {"出售", "商店页 → 出售物资：声望达到「熟悉」后可卖本村收购材料和特产回购；左键卖 1，Shift 整组；每买 1 次 +2 交易声望、卖 1 次 +1，每天合计最多 +20"},
                {"行商", "首页/商店/行商页：行商每 3 天换一个文化，价格为基础价 ×1.2，每周期每种库存 4、每人限购 2；跨日可重买"},
                {"食物", "特产食物和饮料右键/按住右键食用，有各自效果；建筑装饰类特产没有食用效果"},
                {"投票", "声望达到「可靠」（120）后可给下一个普通项目投票；当前项目完工时按票数决定，平票按固定顺序"},
                {"传送", "已发现的村庄可以在村庄页点传送，所有传送共享冷却"},
                {"保护", "非管理员不能破坏或改动村庄方块，也不能攻击村长和守卫，否则扣 15 声望"},
                {"委托", "村庄页 → 委托任务：每天可接 1–3 个委托（可靠档多 1 个），完成后得金币、声望、经验和特产；超时或放弃扣 5 声望"},
                {"守村战", "每隔几天盗匪会来袭击村庄；和守卫一起在限时内清完盗匪，参与者得声望和金币；失败会损失当前阶段少量进度"}
        };
        for (int i = 0; i < rows.length; i++) {
            set(h, i, MenuGui.item(Material.PAPER, rows[i][0], NamedTextColor.WHITE, rows[i][1]), null);
        }
        set(h, 49, MenuGui.item(Material.ARROW, "返回", NamedTextColor.WHITE), e -> manager.openHome(p));
        bottom(h);
        p.openInventory(h.inv);
    }

    // ---------- 管理员 ----------
    void openAdmin(Player p) {
        Holder h = create("admin", "", "文化村庄管理");
        int[] slots = {10, 11, 12, 13, 14, 15, 16, 19, 20, 21, 22, 23, 24, 25, 28, 29, 30, 31, 32, 33, 34};
        int i = 0;
        for (Village v : manager.villages()) {
            if (i >= slots.length) break;
            List<String> lore = new ArrayList<>();
            lore.add("id：" + v.id + " · " + v.culture.displayName + "文化");
            lore.add("坐标：" + v.x + ", " + v.y + ", " + v.z);
            lore.add("当前：" + manager.currentProjectLine(v) + " · 已完成 " + manager.completedProjects(v) + "/4");
            lore.add("守村战：" + siegeLine(v));
            set(h, slots[i++], MenuGui.item(v.culture.icon, v.name, NamedTextColor.WHITE, lore.toArray(new String[0])),
                    e -> manager.openAdminVillage(p, v.id));
        }
        if (i == 0) set(h, 4, MenuGui.item(Material.BARRIER, "还没有文化村庄", NamedTextColor.GRAY, "用 /jh village place <文化> 放置"), null);
        set(h, 45, MenuGui.item(Material.CLOCK, "跨日（1 天）", NamedTextColor.WHITE, "前进 1 天：补货、行商轮换、每日重置"), e ->
                plugin.menuGui.confirm(p, "虚拟日前进 1 天？", () -> {
                    p.closeInventory();
                    manager.rollover(1);
                    JiangHu.msg(p, "&a已前进 1 天（当前虚拟日 " + manager.dayText(manager.todayEpochDay()) + "）");
                    openAdmin(p);
                }, () -> openAdmin(p)));
        set(h, 46, MenuGui.item(Material.EMERALD, "行商轮换", NamedTextColor.WHITE, "立刻切到下一个文化并重置库存/限购"), e ->
                plugin.menuGui.confirm(p, "立刻轮换行商？", () -> {
                    p.closeInventory();
                    manager.rotateHawker(null, manager.todayEpochDay());
                    JiangHu.msg(p, "&a行商已轮换：" + manager.hawkerCulture().displayName + "文化");
                    openAdmin(p);
                }, () -> openAdmin(p)));
        set(h, 49, MenuGui.item(Material.ARROW, "返回", NamedTextColor.WHITE), e -> plugin.menuGui.openAdmin(p, "common"));
        bottom(h);
        p.openInventory(h.inv);
    }

    void openAdminVillage(Player p, String id) {
        Village v = manager.village(id);
        if (v == null) return;
        Holder h = create("adminVillage", v.id, "村庄管理 · " + v.name);
        List<String> head = new ArrayList<>();
        head.add("id：" + v.id + " · " + v.culture.displayName + "文化");
        head.add("坐标：" + v.x + ", " + v.y + ", " + v.z);
        head.add("当前：" + manager.currentProjectLine(v) + " · 已完成 " + manager.completedProjects(v) + "/4");
        head.add("守村战：" + siegeLine(v));
        set(h, 4, MenuGui.item(v.culture.icon, v.name, NamedTextColor.GOLD, head.toArray(new String[0])), null);
        set(h, 10, MenuGui.item(Material.ENDER_PEARL, "传送到村庄", NamedTextColor.WHITE, "管理员传送不受冷却限制"), e -> {
            p.closeInventory();
            manager.teleport(p, v);
        });
        set(h, 11, MenuGui.item(Material.EMERALD, "完成当前阶段", NamedTextColor.WHITE, "补齐当前阶段材料并升级"), e -> {
            if ("done".equals(v.current)) {
                JiangHu.msg(p, "&7村庄已全部建成");
                return;
            }
            if (manager.advance(v, 1) > 0) {
                JiangHu.msg(p, "&a已推进：" + manager.currentProjectLine(v));
                openAdminVillage(p, v.id);
            }
        });
        set(h, 12, MenuGui.item(Material.BRICKS, "修复外观", NamedTextColor.WHITE, "按记录重画广场和已建阶段"), e -> {
            manager.repair(v.id);
            JiangHu.msg(p, "&a已修复外观");
            openAdminVillage(p, v.id);
        });
        set(h, 13, MenuGui.item(Material.TNT, "重置村庄", NamedTextColor.RED, "清空建筑、进度和玩家声望（二次确认）"), e ->
                plugin.menuGui.confirm(p, "重置村庄「" + v.name + "」？建筑和进度都会清空", () -> {
                    p.closeInventory();
                    manager.reset(v.id);
                    JiangHu.msg(p, "&a已重置村庄「" + v.name + "」");
                    openAdminVillage(p, v.id);
                }, () -> openAdminVillage(p, v.id)));
        set(h, 14, MenuGui.item(Material.BARRIER, "删除村庄", NamedTextColor.RED, "删除记录和建筑（二次确认）"), e ->
                plugin.menuGui.confirm(p, "删除村庄「" + v.name + "」？建筑和进度都会清空", () -> {
                    p.closeInventory();
                    manager.remove(v.id);
                    JiangHu.msg(p, "&a已删除村庄「" + v.name + "」");
                    openAdmin(p);
                }, () -> openAdminVillage(p, v.id)));
        set(h, 15, MenuGui.item(Material.IRON_SWORD, "开始守村战", NamedTextColor.RED,
                "状态：" + siegeLine(v),
                "立刻开始守村战（默认 " + manager.siege.durationSeconds() + " 秒）"),
                e -> plugin.menuGui.confirm(p, "立刻开始「" + v.name + "」的守村战？", () -> {
                    p.closeInventory();
                    Village vv = manager.village(h.villageId);
                    if (vv == null) return;
                    if (manager.siege.manualStart(vv, manager.siege.durationSeconds()))
                        JiangHu.msg(p, "&a已开始守村战");
                    else JiangHu.msg(p, "&c当前无法开始守村战");
                    openAdminVillage(p, h.villageId);
                }, () -> openAdminVillage(p, h.villageId)));
        set(h, 16, MenuGui.item(Material.BARRIER, "结束守村战", NamedTextColor.WHITE,
                "立刻结束当前守村战（无奖励无扣进度）"), e -> {
            Village vv = manager.village(h.villageId);
            if (vv != null) {
                manager.siege.abort(vv);
                JiangHu.msg(p, "&a已结束守村战");
            }
            openAdminVillage(p, h.villageId);
        });
        set(h, 17, MenuGui.item(Material.CLOCK, "计划明天守村战", NamedTextColor.WHITE,
                "把下次守村战改到明天", "当前：" + siegeLine(v)), e -> {
            Village vv = manager.village(h.villageId);
            if (vv == null) return;
            if (vv.siege != null && (vv.siege.active || vv.siege.warning)) {
                JiangHu.msg(p, "&c守村战预警或进行中，先结束后再改计划");
            } else {
                manager.siege.schedule(vv, 1);
                JiangHu.msg(p, "&a下次守村战已改到 " + manager.dayText(vv.siege.nextDay));
            }
            openAdminVillage(p, h.villageId);
        });
        set(h, 49, MenuGui.item(Material.ARROW, "返回", NamedTextColor.WHITE), e -> openAdmin(p));
        bottom(h);
        p.openInventory(h.inv);
    }

    // ---------- 材料中文名 ----------
    static String label(Material m) {
        if (m == null) return "";
        return switch (m) {
            case COBBLESTONE -> "圆石";
            case OAK_PLANKS -> "橡木木板";
            case STRIPPED_OAK_LOG -> "去皮橡木原木";
            case WHITE_TERRACOTTA -> "白色陶瓦";
            case GLASS_PANE -> "玻璃板";
            case WHITE_STAINED_GLASS_PANE -> "白色染色玻璃板";
            case RED_STAINED_GLASS_PANE -> "红色染色玻璃板";
            case DARK_OAK_STAIRS -> "深色橡木楼梯";
            case HAY_BLOCK -> "干草块";
            case TORCH -> "火把";
            case STONE_BRICKS -> "石砖";
            case DARK_OAK_PLANKS -> "深色橡木木板";
            case BELL -> "钟";
            case DARK_OAK_SLAB -> "深色橡木台阶";
            case SANDSTONE -> "砂岩";
            case SANDSTONE_SLAB -> "砂岩台阶";
            case SANDSTONE_STAIRS -> "砂岩楼梯";
            case SMOOTH_SANDSTONE -> "平滑砂岩";
            case SMOOTH_SANDSTONE_SLAB -> "平滑砂岩台阶";
            case CHISELED_SANDSTONE -> "錾制砂岩";
            case BRICKS -> "红砖块";
            case BRICK_SLAB -> "红砖台阶";
            case BRICK_STAIRS -> "红砖楼梯";
            case ORANGE_TERRACOTTA -> "橙色陶瓦";
            case RED_TERRACOTTA -> "红色陶瓦";
            case YELLOW_TERRACOTTA -> "黄色陶瓦";
            case PINK_TERRACOTTA -> "粉红色陶瓦";
            case CYAN_TERRACOTTA -> "青色陶瓦";
            case BLUE_TERRACOTTA -> "蓝色陶瓦";
            case LIGHT_BLUE_TERRACOTTA -> "淡蓝色陶瓦";
            case LIGHT_BLUE_GLAZED_TERRACOTTA -> "淡蓝色带釉陶瓦";
            case YELLOW_GLAZED_TERRACOTTA -> "黄色带釉陶瓦";
            case ORANGE_WOOL -> "橙色羊毛";
            case RED_WOOL -> "红色羊毛";
            case YELLOW_WOOL -> "黄色羊毛";
            case WHITE_WOOL -> "白色羊毛";
            case BROWN_WOOL -> "棕色羊毛";
            case OAK_FENCE -> "橡木栅栏";
            case OAK_SLAB -> "橡木台阶";
            case SPRUCE_PLANKS -> "云杉木板";
            case SPRUCE_FENCE -> "云杉栅栏";
            case SPRUCE_SLAB -> "云杉台阶";
            case SPRUCE_LOG -> "云杉原木";
            case STRIPPED_SPRUCE_LOG -> "去皮云杉原木";
            case DEEPSLATE_BRICKS -> "深板岩砖";
            case DEEPSLATE_TILE_SLAB -> "深板岩瓦台阶";
            case MOSSY_STONE_BRICKS -> "苔石砖";
            case CRACKED_STONE_BRICKS -> "裂纹石砖";
            case CHISELED_STONE_BRICKS -> "錾制石砖";
            case STONE_BRICK_SLAB -> "石砖台阶";
            case STONE_BRICK_STAIRS -> "石砖楼梯";
            case STONE_BRICK_WALL -> "石砖墙";
            case SMOOTH_STONE -> "平滑石头";
            case MUD_BRICKS -> "泥砖";
            case MUD_BRICK_SLAB -> "泥砖台阶";
            case MUD_BRICK_STAIRS -> "泥砖楼梯";
            case PACKED_MUD -> "压实泥巴";
            case BARREL -> "木桶";
            case LANTERN -> "灯笼";
            case IRON_BARS -> "铁栏杆";
            case GOLD_BLOCK -> "金块";
            case RED_CARPET -> "红色地毯";
            case CHERRY_PLANKS -> "樱花木板";
            case CHERRY_LEAVES -> "樱花树叶";
            case SNOW_BLOCK -> "雪块";
            case PACKED_ICE -> "浮冰";
            case BLUE_ICE -> "蓝冰";
            case SEA_LANTERN -> "海晶灯";
            case GRASS_BLOCK -> "草方块";
            case MOSS_BLOCK -> "苔藓块";
            case DRIED_KELP_BLOCK -> "干海带块";
            case GRAVEL -> "沙砾";
            case DIRT -> "泥土";
            case FARMLAND -> "耕地";
            case WHEAT -> "小麦";
            case SUGAR_CANE -> "甘蔗";
            case COCOA_BEANS -> "可可豆";
            case GOLD_NUGGET -> "金粒";
            case PAPER -> "纸";
            case SAND -> "沙子";
            case COD -> "鳕鱼";
            case BONE -> "骨头";
            case CARROT -> "胡萝卜";
            case POTATO -> "马铃薯";
            case PUMPKIN -> "南瓜";
            case MELON_SLICE -> "西瓜";
            case APPLE -> "苹果";
            case SWEET_BERRIES -> "甜浆果";
            case BEETROOT -> "甜菜根";
            case EGG -> "鸡蛋";
            case SALMON -> "鲑鱼";
            case TROPICAL_FISH -> "热带鱼";
            case PUFFERFISH -> "河豚";
            case BREAD -> "面包";
            case COOKIE -> "曲奇";
            case BAKED_POTATO -> "烤马铃薯";
            case PUMPKIN_PIE -> "南瓜派";
            case CAKE -> "蛋糕";
            case GOLDEN_CARROT -> "金胡萝卜";
            case RED_MUSHROOM -> "红蘑菇";
            case COAL -> "煤炭";
            case IRON_INGOT -> "铁锭";
            case GOLD_INGOT -> "金锭";
            case REDSTONE -> "红石";
            case OAK_LOG -> "橡木原木";
            default -> m.name().toLowerCase().replace('_', ' ');
        };
    }
}
