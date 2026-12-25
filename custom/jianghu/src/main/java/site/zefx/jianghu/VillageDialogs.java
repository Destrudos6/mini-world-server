package site.zefx.jianghu;

import io.papermc.paper.registry.data.dialog.ActionButton;
import io.papermc.paper.registry.data.dialog.body.DialogBody;
import net.kyori.adventure.text.format.NamedTextColor;
import org.bukkit.Material;
import org.bukkit.entity.Player;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.UUID;

/** 文化村庄原生 Dialog 页：首页、文化档案、村庄摘要、编年史、行商、说明。密集页与需点背包的页面走箱子。 */
final class VillageDialogs {
    private final VillageManager manager;
    private final JiangHu plugin;

    VillageDialogs(VillageManager manager) {
        this.manager = manager;
        this.plugin = manager.plugin;
    }

    private DialogMenus dm() {
        return plugin.dialogMenus();
    }

    void openHome(Player p) {
        DialogMenus d = dm();
        if (d == null) {
            manager.openHome(p);
            return;
        }
        List<DialogBody> body = new ArrayList<>();
        body.add(d.line("已发现 " + manager.discoveredCount(p.getUniqueId()) + "/" + manager.villages().size() + " 座文化村庄"));
        body.add(d.line(manager.homeRepLine(p)));
        body.add(d.line(manager.homeSiegeLine(p)));
        body.add(d.line("今日行商：" + manager.hawkerCulture().displayName + "文化 · " + manager.hawkerDaysLeft() + " 天后轮换"));
        body.add(d.line("走进村庄 48 格内自动发现；捐材料一起建设"));
        List<ActionButton> b = new ArrayList<>();
        b.add(d.button("文化档案", "7 种文化的简介、特产、称号和项目", NamedTextColor.GOLD, () -> openCultures(p)));
        b.add(d.button("村庄", "已发现的村庄、捐赠、投票和传送", NamedTextColor.GREEN, () -> openVillages(p)));
        b.add(d.button("行商", "今日行商特产和轮换时间", NamedTextColor.AQUA, () -> openHawker(p)));
        b.add(d.button("说明", "怎么发现、捐赠、投票和传送", NamedTextColor.WHITE, () -> openHelp(p)));
        b.add(d.button("返回主菜单", null, NamedTextColor.GRAY, () -> d.openMain(p)));
        d.show(p, "文化村庄", body, b);
    }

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

    private static String plotName(int plotIndex) {
        return switch (plotIndex) {
            case 0 -> "西";
            case 1 -> "东";
            case 2 -> "南";
            case 3 -> "北（奇观）";
            default -> "?";
        };
    }

    void openCultures(Player p) {
        DialogMenus d = dm();
        if (d == null) return;
        List<DialogBody> body = new ArrayList<>();
        body.add(d.line("7 种文化：点一个看简介、特产、称号和项目"));
        List<ActionButton> b = new ArrayList<>();
        for (VillageCulture c : VillageCulture.values()) {
            String tip = c.theme + " · 特产：" + goodsNames(c) + " · " + discoveredOf(p, c);
            b.add(d.button(c.displayName + "文化", tip, NamedTextColor.WHITE, () -> openCulture(p, c)));
        }
        b.add(d.button("返回", null, NamedTextColor.GRAY, () -> openHome(p)));
        d.show(p, "文化档案", body, b);
    }

    void openCulture(Player p, VillageCulture c) {
        DialogMenus d = dm();
        if (d == null || c == null) return;
        List<DialogBody> body = new ArrayList<>();
        body.add(d.line(c.intro));
        body.add(d.line("主题：" + c.theme));
        String disc = discoveredOf(p, c);
        body.add(d.line(disc + (disc.startsWith("未发现（0/") ? " · 走近 48 格内就能发现" : "")));
        List<VillageCulture.GoodDef> goods = c.goods();
        for (int i = 0; i < goods.size(); i++) {
            VillageCulture.GoodDef g = goods.get(i);
            String unlock = i == 0 ? "村庄存在即可买"
                    : (i == 1 ? "完成任意 1 个普通项目且达到「熟悉」" : "3 个普通项目全部完成且达到「可靠」");
            body.add(d.line("特产「" + g.name + "」：基础价 " + g.price + " 金币"
                    + (g.amount > 1 ? " / " + g.amount + " 个" : "") + " · " + g.effect + " · 解锁：" + unlock));
        }
        int[] t = manager.tiers();
        for (int i = 0; i < 4; i++) {
            body.add(d.line("称号「" + c.title(i) + "」：" + t[i] + " 声望（" + RepTier.of(i).label + "）"));
        }
        List<VillageBlueprints.ProjectDef> defs = VillageBlueprints.PROJECTS.get(c);
        if (defs != null) {
            for (VillageBlueprints.ProjectDef def : defs) {
                body.add(d.line("项目「" + def.name + "」（" + plotName(def.plotIndex) + (def.wonder ? " · 奇观" : "") + "）："
                        + def.stageName(1) + " → " + def.stageName(2) + " → " + def.stageName(3)));
            }
        }
        List<ActionButton> b = new ArrayList<>();
        for (Village v : manager.villages()) {
            if (v.culture != c) continue;
            if (manager.isDiscovered(v, p.getUniqueId()) || AdminMode.active(p)) {
                b.add(d.button("去「" + v.name + "」", "已发现 · " + manager.currentProjectLine(v),
                        NamedTextColor.GREEN, () -> openVillage(p, v)));
            }
        }
        b.add(d.button("返回文化档案", null, NamedTextColor.GRAY, () -> openCultures(p)));
        b.add(d.button("返回首页", null, NamedTextColor.GRAY, () -> openHome(p)));
        d.show(p, "文化 · " + c.displayName, body, b);
    }

    void openVillages(Player p) {
        DialogMenus d = dm();
        if (d == null) return;
        List<DialogBody> body = new ArrayList<>();
        body.add(d.line("已发现 " + manager.discoveredCount(p.getUniqueId()) + "/" + manager.villages().size() + " 座"));
        boolean admin = AdminMode.active(p);
        List<ActionButton> b = new ArrayList<>();
        for (Village v : manager.villages()) {
            if (!admin && !manager.isDiscovered(v, p.getUniqueId())) continue;
            String tip = v.culture.displayName + "文化 · " + v.x + ", " + v.y + ", " + v.z
                    + " · " + manager.tierLine(v, p.getUniqueId())
                    + " · 当前：" + manager.currentProjectLine(v)
                    + (v.discounted ? " · 奇观已落成 9 折" : "");
            b.add(d.button(v.name, tip, NamedTextColor.WHITE, () -> openVillage(p, v)));
        }
        int hidden = admin ? 0 : manager.undiscoveredCount(p.getUniqueId());
        if (hidden > 0) body.add(d.line("还有 " + hidden + " 座未发现 · 走近 48 格内就能发现"));
        if (b.isEmpty()) body.add(d.line("还没有发现任何村庄，走近 48 格内就能发现"));
        b.add(d.button("返回", null, NamedTextColor.GRAY, () -> openHome(p)));
        d.show(p, "已发现的村庄", body, b);
    }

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

    void openVillage(Player p, Village v) {
        DialogMenus d = dm();
        if (d == null || v == null) return;
        List<DialogBody> body = new ArrayList<>();
        body.add(d.line(v.name + " · " + v.culture.displayName + "文化 · " + v.x + ", " + v.y + ", " + v.z));
        body.add(d.line(manager.tierLine(v, p.getUniqueId())));
        body.add(d.line("你的贡献：" + manager.contribOf(v, p.getUniqueId()) + " 件"));
        body.add(d.line("当前项目：" + manager.currentProjectLine(v)));
        VillageBlueprints.ProjectDef def = manager.currentDef(v);
        ProjectState ps = def == null ? null : v.projects.get(def.id);
        LinkedHashMap<Material, Integer> req = manager.currentReq(v);
        if (def == null || ps == null || req == null) {
            body.add(d.line("所有建筑已建成"));
        } else {
            StringBuilder sb = new StringBuilder("阶段 " + (ps.stage + 1) + "「" + def.stageName(ps.stage + 1) + "」缺料：");
            boolean first = true;
            for (var e : req.entrySet()) {
                int need = e.getValue();
                int have = Math.min(ps.progress.getOrDefault(e.getKey(), 0), need);
                int lack = need - have;
                if (!first) sb.append("，");
                first = false;
                sb.append(VillageGui.label(e.getKey())).append(' ').append(have).append('/').append(need)
                        .append(lack > 0 ? "（还缺 " + lack + "）" : " 已齐");
            }
            body.add(d.line(sb.toString()));
        }
        body.add(d.line("守村战：" + siegeLine(v)));
        body.add(d.line("今日委托：" + questSummary(p, v)));
        body.add(d.line("今日行商：" + manager.hawkerCulture().displayName + "文化 · 还剩 " + manager.hawkerDaysLeft() + " 天轮换"));
        if (v.discounted) body.add(d.line("奇观已落成：特产永久 9 折"));
        UUID u = p.getUniqueId();
        String lock = manager.voteLockLine(v, u);
        String mine = manager.myVote(v, u);
        List<VillageBlueprints.ProjectDef> cand = manager.voteCandidates(v);
        String voteTip;
        if (lock != null) {
            voteTip = lock;
            body.add(d.line("投票：" + lock));
        } else if (cand.isEmpty()) {
            voteTip = "现在没有可投的项目";
            body.add(d.line("投票：现在没有可投的项目"));
        } else {
            StringBuilder vs = new StringBuilder();
            for (VillageBlueprints.ProjectDef cd : cand) {
                if (vs.length() > 0) vs.append(" · ");
                vs.append(cd.name).append(' ').append(manager.votesFor(v, cd.id)).append(" 票")
                        .append(cd.id.equals(mine) ? "（你已投）" : "");
            }
            voteTip = vs.toString();
            body.add(d.line("投票：" + voteTip));
        }
        List<ActionButton> b = new ArrayList<>();
        b.add(d.button("捐赠材料", "捐材料建设当前项目（开箱子界面）", NamedTextColor.GREEN,
                () -> d.chest(p, x -> manager.openDonate(x, v.id))));
        b.add(d.button("特产商店", "买特产、卖材料换金币（开箱子界面）", NamedTextColor.AQUA,
                () -> d.chest(p, x -> manager.openShop(x, v.id))));
        b.add(d.button("委托任务", "今日委托：" + questSummary(p, v) + "（开箱子界面）", NamedTextColor.GOLD,
                () -> d.chest(p, x -> manager.openQuests(x, v.id))));
        b.add(d.button("投票", voteTip + "（开箱子界面）", lock != null ? NamedTextColor.GRAY : NamedTextColor.WHITE,
                () -> d.chest(p, x -> manager.openVote(x, v.id))));
        b.add(d.button("编年史", "查看村庄事件记录（共 " + v.chronicle.size() + " 条）", NamedTextColor.WHITE,
                () -> openChronicle(p, v)));
        b.add(d.button("传送", "传送到村口到达点（会进入传送冷却）", NamedTextColor.AQUA,
                () -> plugin.menuGui.confirm(p, "传送到「" + v.name + "」？（会进入传送冷却）",
                        () -> manager.teleport(p, v), () -> openVillage(p, v))));
        b.add(d.button("返回", null, NamedTextColor.GRAY, () -> openVillages(p)));
        d.show(p, "村庄 · " + v.name, body, b);
    }

    void openChronicle(Player p, Village v) {
        DialogMenus d = dm();
        if (d == null || v == null) return;
        List<DialogBody> body = new ArrayList<>();
        if (v.chronicle.isEmpty()) {
            body.add(d.line("还没有记录"));
        } else {
            for (String line : v.chronicle) body.add(d.line(line));
        }
        List<ActionButton> b = new ArrayList<>();
        b.add(d.button("返回村庄", null, NamedTextColor.GRAY, () -> openVillage(p, v)));
        d.show(p, "编年史 · " + v.name, body, b);
    }

    void openHawker(Player p) {
        DialogMenus d = dm();
        if (d == null) return;
        HawkerState hk = manager.hawker();
        VillageCulture c = manager.hawkerCulture();
        List<DialogBody> body = new ArrayList<>();
        body.add(d.line("今日行商：" + c.displayName + "文化 · 下次轮换 " + (hk == null ? "-" : manager.dayText(hk.endDay))
                + "（" + manager.hawkerDaysLeft() + " 天后）"));
        body.add(d.line("价格为基础价 ×" + manager.cfgDouble("hawker.price-multiplier", 1.2) + "，不吃声望和奇观折扣。"));
        int limit = Math.max(0, manager.cfgInt("hawker.per-player-limit", 2));
        body.add(d.line("每周期每人每种限购 " + limit + " 件；本周期剩余库存售完等下个周期"));
        for (VillageCulture.GoodDef g : c.goods()) {
            int price = manager.trades.hawkerPrice(g);
            int stock = hk == null ? 0 : hk.stock.getOrDefault(g.id, 0);
            int bought = manager.trades.hawkerBought(p, g.id);
            body.add(d.line(g.name + "：" + price + " 金币 · 剩余 " + stock + " · 你已买 " + bought + "/" + limit
                    + " · " + g.effect));
        }
        List<ActionButton> b = new ArrayList<>();
        b.add(d.button("购买特产", "打开行商箱子界面（点特产买 1）", NamedTextColor.GREEN,
                () -> d.chest(p, x -> manager.openHawkerChest(x))));
        if (manager.plugin.rumors != null) {
            b.add(d.button("传闻纸条（绿宝石×" + manager.plugin.rumors.priceEmeralds() + "）",
                    "固定出售：花绿宝石买一张主世界营地传闻线索（不占特产库存）",
                    NamedTextColor.GOLD, () -> manager.plugin.rumors.buyNote(p)));
        }
        b.add(d.button("返回", null, NamedTextColor.GRAY, () -> openHome(p)));
        d.show(p, "行商", body, b);
    }

    void openHelp(Player p) {
        DialogMenus d = dm();
        if (d == null) return;
        List<DialogBody> body = new ArrayList<>();
        body.add(d.line("发现：走到村庄 48 格内自动发现，首次发现 +5 声望"));
        body.add(d.line("捐赠：站在村庄 32 格内打开村庄页 → 捐赠材料；左键 1 件，Shift 整组，可一键补齐"));
        body.add(d.line("声望：每捐 4 件材料 +1 声望，每天最多 +40；分陌生 / 熟悉 / 可靠 / 挚友四档"));
        body.add(d.line("建设：每个文化有 3 个普通项目和 1 个奇观，每个项目 3 个阶段"));
        body.add(d.line("商店：村庄页 → 特产商店，声望越高越便宜，陌生档加价，奇观落成再 9 折；G2 需完成任意 1 个普通项目且熟悉，G3 需 3 个普通项目且可靠"));
        body.add(d.line("出售：商店页 → 出售物资，熟悉档后可卖本村收购材料和特产回购；买 1 次 +2、卖 1 次 +1，每天合计最多 +20 声望"));
        body.add(d.line("行商：每 3 天换一个文化，价格为基础价 ×1.2，每周期每种库存 4、每人限购 2"));
        body.add(d.line("食物：特产食物和饮料右键/按住右键食用，有各自效果；建筑装饰类特产没有食用效果"));
        body.add(d.line("投票：声望达到「可靠」（120）后可投下一个普通项目，当前项目完工时按票数决定，平票按固定顺序"));
        body.add(d.line("传送：已发现的村庄可以传送，所有传送共享冷却"));
        body.add(d.line("保护：非管理员不能破坏或改动村庄方块，也不能攻击村长和守卫，否则扣 15 声望"));
        body.add(d.line("委托：村庄页 → 委托任务，每天 1–3 个；完成得金币、声望、经验和特产，超时或放弃扣 5 声望"));
        body.add(d.line("守村战：每隔几天盗匪来袭，限时清完得声望和金币；失败会损失当前阶段少量进度"));
        List<ActionButton> b = new ArrayList<>();
        b.add(d.button("返回", null, NamedTextColor.GRAY, () -> openHome(p)));
        d.show(p, "文化村庄说明", body, b);
    }
}
