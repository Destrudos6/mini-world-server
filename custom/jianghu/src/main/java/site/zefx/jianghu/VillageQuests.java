package site.zefx.jianghu;

import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import net.kyori.adventure.text.format.TextDecoration;
import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.Sound;
import org.bukkit.World;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.Entity;
import org.bukkit.entity.Item;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.event.entity.EntityDamageEvent;
import org.bukkit.event.entity.EntityPickupItemEvent;
import org.bukkit.event.entity.ItemDespawnEvent;
import org.bukkit.event.entity.ItemMergeEvent;
import org.bukkit.event.world.EntitiesLoadEvent;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.ItemMeta;
import org.bukkit.persistence.PersistentDataType;
import org.bukkit.util.Vector;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/** 委托任务：每日确定性委托、接取/交付/放弃、限时送达、失物拾取与失败扣声望。 */
final class VillageQuests implements Listener {
    static final String TYPE_DELIVER = "deliver";
    static final String TYPE_COURIER = "courier";
    static final String TYPE_FETCH = "fetch";
    static final String TYPE_VISIT = "visit";
    static final List<String> TYPES = List.of(TYPE_DELIVER, TYPE_COURIER, TYPE_FETCH, TYPE_VISIT);

    static final int DEFAULT_DAILY_OFFERS = 2;
    static final int DEFAULT_BONUS_OFFER_TIER = 2;
    static final int DEFAULT_MAX_ACTIVE = 3;
    static final int DEFAULT_DELIVER_MINUTES = 60;
    static final int DEFAULT_COURIER_MINUTES = 20;
    static final int DEFAULT_FETCH_MINUTES = 45;
    static final int DEFAULT_VISIT_MINUTES = 30;
    static final int DEFAULT_FAIL_REP = 5;
    static final int DEFAULT_ARRIVE_RADIUS = 4;

    static final int DELIVER_AMOUNT = 8;
    static final int COURIER_AMOUNT = 4;
    static final int DELIVER_COINS = 18, DELIVER_REP = 10, DELIVER_XP = 80;
    static final int COURIER_COINS = 24, COURIER_REP = 12, COURIER_XP = 100;
    static final int FETCH_COINS = 26, FETCH_REP = 14, FETCH_XP = 120;
    static final int VISIT_COINS = 10, VISIT_REP = 8, VISIT_XP = 60;

    record LostDef(String name, Material material) {
    }

    static final class QuestOffer {
        final String type, template, title;
        final Material material;
        final int amount;
        final int[] target;
        final int minutes;
        final int rewardCoins, rewardRep, rewardXp;
        final String rewardItem;

        QuestOffer(String type, String template, String title, Material material, int amount, int[] target,
                   int minutes, int rewardCoins, int rewardRep, int rewardXp, String rewardItem) {
            this.type = type;
            this.template = template;
            this.title = title;
            this.material = material;
            this.amount = amount;
            this.target = target;
            this.minutes = minutes;
            this.rewardCoins = rewardCoins;
            this.rewardRep = rewardRep;
            this.rewardXp = rewardXp;
            this.rewardItem = rewardItem == null ? "" : rewardItem;
        }
    }

    private final VillageManager manager;
    private final JiangHu plugin;
    private long nextLostCheck;

    VillageQuests(VillageManager manager) {
        this.manager = manager;
        this.plugin = manager.plugin;
    }

    // ---------- 配置 ----------
    int dailyOffers() {
        return Math.max(1, Math.min(3, manager.cfgInt("quests.daily-offers", DEFAULT_DAILY_OFFERS)));
    }

    int bonusOfferTier() {
        return Math.max(0, Math.min(3, manager.cfgInt("quests.bonus-offer-tier", DEFAULT_BONUS_OFFER_TIER)));
    }

    int maxActive() {
        return Math.max(1, manager.cfgInt("quests.max-active", DEFAULT_MAX_ACTIVE));
    }

    int deliverMinutes() {
        return Math.max(1, manager.cfgInt("quests.deliver-minutes", DEFAULT_DELIVER_MINUTES));
    }

    int courierMinutes() {
        return Math.max(1, manager.cfgInt("quests.courier-minutes", DEFAULT_COURIER_MINUTES));
    }

    int fetchMinutes() {
        return Math.max(1, manager.cfgInt("quests.fetch-minutes", DEFAULT_FETCH_MINUTES));
    }

    int visitMinutes() {
        return Math.max(1, manager.cfgInt("quests.visit-minutes", DEFAULT_VISIT_MINUTES));
    }

    int failRep() {
        return Math.max(0, manager.cfgInt("quests.fail-rep", DEFAULT_FAIL_REP));
    }

    int arriveRadius() {
        return Math.max(1, manager.cfgInt("quests.arrive-radius", DEFAULT_ARRIVE_RADIUS));
    }

    // ---------- 模板 ----------
    static String typeName(String type) {
        if (type == null) return "";
        return switch (type) {
            case TYPE_DELIVER -> "交材料";
            case TYPE_COURIER -> "限时送达";
            case TYPE_FETCH -> "寻回失物";
            case TYPE_VISIT -> "拜访地点";
            default -> type;
        };
    }

    static LostDef lostOf(VillageCulture c) {
        if (c == null) return new LostDef("旧物", Material.PAPER);
        return switch (c) {
            case NORMAN -> new LostDef("旧族谱", Material.BOOK);
            case INDIAN -> new LostDef("旧账本", Material.PAPER);
            case MAYA -> new LostDef("旧拓片", Material.PAPER);
            case JAPANESE -> new LostDef("旧绘马", Material.PAPER);
            case BYZANTINE -> new LostDef("旧马赛克残片", Material.LIGHT_BLUE_GLAZED_TERRACOTTA);
            case SELJUK -> new LostDef("旧织毯边角", Material.RED_CARPET);
            case INUIT -> new LostDef("旧骨雕", Material.BONE);
        };
    }

    static Material firstAccept(VillageCulture c) {
        if (c == null || c.accepts == null || c.accepts.isEmpty()) return null;
        return c.accepts.keySet().iterator().next();
    }

    private static int[] mark(Village v, int[] offset) {
        return new int[]{v.x + offset[0], v.y + offset[1], v.z + offset[2]};
    }

    static QuestOffer buildOffer(Village v, String type, int deliverMin, int courierMin, int fetchMin, int visitMin) {
        if (v == null || v.culture == null || type == null) return null;
        VillageCulture c = v.culture;
        String template = c.id + "_" + type;
        Material first = firstAccept(c);
        String matLabel = VillageGui.label(first);
        if (TYPE_DELIVER.equals(type)) {
            return new QuestOffer(type, template,
                    "为「" + v.name + "」备齐 " + DELIVER_AMOUNT + " 份" + matLabel,
                    first, DELIVER_AMOUNT, null, Math.max(1, deliverMin),
                    DELIVER_COINS, DELIVER_REP, DELIVER_XP, "");
        }
        if (TYPE_COURIER.equals(type)) {
            return new QuestOffer(type, template,
                    "把 " + COURIER_AMOUNT + " 份" + matLabel + "送到村南石标",
                    first, COURIER_AMOUNT, mark(v, VillageBlueprints.MARK_SOUTH), Math.max(1, courierMin),
                    COURIER_COINS, COURIER_REP, COURIER_XP, "");
        }
        if (TYPE_FETCH.equals(type)) {
            LostDef lost = lostOf(c);
            String g1 = c.goods().isEmpty() ? "" : c.goods().get(0).id;
            return new QuestOffer(type, template,
                    "找回「" + v.name + "」遗失的" + lost.name(),
                    lost.material(), 1, mark(v, VillageBlueprints.MARK_WEST), Math.max(1, fetchMin),
                    FETCH_COINS, FETCH_REP, FETCH_XP, g1);
        }
        if (TYPE_VISIT.equals(type)) {
            return new QuestOffer(type, template,
                    "去「" + v.name + "」村东石灯看看",
                    null, 0, mark(v, VillageBlueprints.MARK_EAST), Math.max(1, visitMin),
                    VISIT_COINS, VISIT_REP, VISIT_XP, "");
        }
        return null;
    }

    List<QuestOffer> offersFor(Village v, UUID uuid) {
        List<QuestOffer> out = new ArrayList<>();
        if (v == null) return out;
        int bonus = manager.tierOf(v, uuid).index >= bonusOfferTier() ? 1 : 0;
        int n = Math.min(3, dailyOffers() + bonus);
        int today = manager.todayEpochDay();
        int start = Math.floorMod(today * 7 + v.culture.ordinal() * 3 + v.id.hashCode(), TYPES.size());
        for (int k = 0; k < n; k++) {
            String type = TYPES.get((start + k) % TYPES.size());
            QuestOffer o = buildOffer(v, type, deliverMinutes(), courierMinutes(), fetchMinutes(), visitMinutes());
            if (o != null) out.add(o);
        }
        return out;
    }

    // ---------- 接取 ----------
    private static String newQuestId() {
        return "q-" + UUID.randomUUID().toString().replace("-", "").substring(0, 8);
    }

    boolean acceptedToday(Village v, UUID uuid, String template) {
        PlayerVillage pv = manager.findPv(v, uuid);
        return pv != null && pv.questDay == manager.todayEpochDay() && pv.questTemplates.contains(template);
    }

    boolean accept(Player p, Village v, String type) {
        if (p == null || v == null || type == null) return false;
        if (!manager.enabled() || manager.broken()) return false;
        UUID uuid = p.getUniqueId();
        expireCheckFor(uuid, v);
        PlayerVillage pv = manager.ensurePv(v, uuid, p.getName());
        QuestOffer offer = null;
        for (QuestOffer o : offersFor(v, uuid)) {
            if (o.type.equals(type)) {
                offer = o;
                break;
            }
        }
        if (offer == null) {
            JiangHu.msg(p, "&e今天没有这个委托");
            return false;
        }
        if (pv.active.size() >= maxActive()) {
            JiangHu.msg(p, "&e最多同时接 " + maxActive() + " 个委托");
            return false;
        }
        for (QuestState q : pv.active) {
            if (offer.template.equals(q.template)) {
                JiangHu.msg(p, "&e这个委托已经接了");
                return false;
            }
        }
        int today = manager.todayEpochDay();
        if (pv.questDay != today) {
            pv.questDay = today;
            pv.questTemplates.clear();
        }
        if (pv.questTemplates.contains(offer.template)) {
            JiangHu.msg(p, "&e今天已经接过这个委托了，明天再来");
            return false;
        }
        QuestState q = new QuestState();
        q.id = newQuestId();
        q.type = offer.type;
        q.template = offer.template;
        q.title = offer.title;
        q.material = offer.material;
        q.amount = offer.amount;
        q.target = offer.target;
        q.deadline = System.currentTimeMillis() + offer.minutes * 60_000L;
        q.picked = false;
        q.rewardRid = VillageTrades.newRid();
        q.rewardCoins = offer.rewardCoins;
        q.rewardRep = offer.rewardRep;
        q.rewardXp = offer.rewardXp;
        q.rewardItem = offer.rewardItem;
        pv.active.add(q);
        pv.offersDay = today;
        pv.questTemplates.add(offer.template);
        if (TYPE_FETCH.equals(q.type)) {
            cleanupLostItems(v);
            spawnLostItem(v, q, uuid);
        }
        manager.save();
        JiangHu.msg(p, "&a已接受委托：「" + q.title + "」");
        p.playSound(p.getLocation(), Sound.ENTITY_VILLAGER_YES, 0.7f, 1.2f);
        return true;
    }

    // ---------- 完成/失败/放弃 ----------
    private static QuestState findActive(PlayerVillage pv, String id) {
        if (pv == null || pv.active == null || id == null) return null;
        for (QuestState q : pv.active) if (id.equals(q.id)) return q;
        return null;
    }

    private static boolean isActive(PlayerVillage pv, String id) {
        return findActive(pv, id) != null;
    }

    private static boolean removeActive(PlayerVillage pv, String id) {
        if (pv == null || pv.active == null || id == null) return false;
        return pv.active.removeIf(q -> id.equals(q.id));
    }

    private String nameOf(UUID uuid) {
        Player online = Bukkit.getPlayer(uuid);
        if (online != null) return online.getName();
        PlayerVillageData d = manager.dataOf(uuid);
        return d == null || d.name == null ? "" : d.name;
    }

    boolean complete(Player p, Village v, PlayerVillage pv, QuestState q) {
        if (p == null || v == null || pv == null || q == null) return false;
        if (System.currentTimeMillis() > q.deadline) {
            fail(v, p.getUniqueId(), pv, q);
            return false;
        }
        if (!removeActive(pv, q.id)) return false;
        if (TYPE_FETCH.equals(q.type)) q.picked = true;
        pv.questsDone++;
        manager.addRep(v, p.getUniqueId(), p.getName(), q.rewardRep, "quest");
        if (q.rewardXp > 0) p.giveExp(q.rewardXp);
        if (q.rewardCoins > 0) {
            manager.trades.grantCoinsWithRid(p.getUniqueId(), p.getName(), q.rewardCoins, "委托交付", q.rewardRid);
        }
        String extra = "";
        if (q.rewardItem != null && !q.rewardItem.isEmpty()) {
            VillageCulture.GoodDef g = VillageGoods.def(q.rewardItem);
            if (g != null) {
                ItemStack it = manager.goods.stack(q.rewardItem, 1);
                Map<Integer, ItemStack> left = p.getInventory().addItem(it);
                if (!left.isEmpty()) {
                    for (ItemStack s : left.values()) p.getWorld().dropItemNaturally(p.getLocation(), s);
                }
                extra = "，获得" + g.name + " ×1";
            }
        }
        JiangHu.msg(p, "&a委托完成：「" + q.title + "」！金币 +" + q.rewardCoins + "，声望 +" + q.rewardRep
                + "，经验 +" + q.rewardXp + extra);
        p.playSound(p.getLocation(), Sound.ENTITY_PLAYER_LEVELUP, 0.8f, 1.2f);
        manager.save();
        if (manager.gui != null) manager.gui.refreshIfOpen(p);
        return true;
    }

    void fail(Village v, UUID uuid, PlayerVillage pv, QuestState q) {
        if (v == null || pv == null || q == null) return;
        if (!removeActive(pv, q.id)) return;
        removeLostItem(v, q.id);
        int pen = failRep();
        String name = nameOf(uuid);
        if (pen > 0) manager.addRep(v, uuid, name, -pen, "quest-fail");
        Player online = Bukkit.getPlayer(uuid);
        if (online != null) {
            JiangHu.msg(online, "&c委托「" + q.title + "」超时，声望 -" + pen);
            if (manager.gui != null) manager.gui.refreshIfOpen(online);
        }
        manager.save();
    }

    boolean abandon(Player p, Village v, String questId) {
        if (p == null || v == null) return false;
        PlayerVillage pv = manager.findPv(v, p.getUniqueId());
        QuestState q = findActive(pv, questId);
        if (q == null) return false;
        if (!removeActive(pv, q.id)) return false;
        removeLostItem(v, q.id);
        int pen = failRep();
        if (pen > 0) manager.addRep(v, p.getUniqueId(), p.getName(), -pen, "quest-abandon");
        JiangHu.msg(p, "&c已放弃委托「" + q.title + "」，声望 -" + pen);
        manager.save();
        if (manager.gui != null) manager.gui.refreshIfOpen(p);
        return true;
    }

    boolean deliver(Player p, Village v, String questId) {
        if (p == null || v == null) return false;
        PlayerVillage pv = manager.findPv(v, p.getUniqueId());
        QuestState q = findActive(pv, questId);
        if (q == null || !TYPE_DELIVER.equals(q.type)) return false;
        if (System.currentTimeMillis() > q.deadline) {
            fail(v, p.getUniqueId(), pv, q);
            return false;
        }
        int have = manager.countInInventory(p, q.material);
        if (have < q.amount) {
            JiangHu.msg(p, "&e材料不够：「" + VillageGui.label(q.material) + "」还缺 " + (q.amount - have) + " 个");
            return false;
        }
        manager.removeFromInventory(p, q.material, q.amount);
        return complete(p, v, pv, q);
    }

    // ---------- 定时进度/到期 ----------
    void tick() {
        if (manager.broken()) return;
        long now = System.currentTimeMillis();
        // 失物补刷不必每秒扫附近实体：每 5 秒检查一次
        boolean lostCheck = now >= nextLostCheck;
        if (lostCheck) nextLostCheck = now + 5000;
        for (Player p : Bukkit.getOnlinePlayers()) {
            PlayerVillageData d = manager.dataOf(p.getUniqueId());
            if (d == null || d.villages.isEmpty()) continue;
            boolean anyActive = false; // 没有进行中任务就不分配快照、也不逐个查村庄
            for (PlayerVillage pv0 : d.villages.values()) {
                if (pv0 != null && pv0.active != null && !pv0.active.isEmpty()) { anyActive = true; break; }
            }
            if (!anyActive) continue;
            for (Map.Entry<String, PlayerVillage> e : new ArrayList<>(d.villages.entrySet())) {
                PlayerVillage pv = e.getValue();
                if (pv == null || pv.active == null || pv.active.isEmpty()) continue;
                Village v = manager.village(e.getKey());
                if (v == null) continue;
                for (QuestState q : new ArrayList<>(pv.active)) {
                    if (!isActive(pv, q.id)) continue;
                    if (now > q.deadline) {
                        fail(v, p.getUniqueId(), pv, q);
                        continue;
                    }
                    if (TYPE_COURIER.equals(q.type)) {
                        if (atTarget(p, q.target) && q.material != null
                                && manager.countInInventory(p, q.material) >= q.amount) {
                            manager.removeFromInventory(p, q.material, q.amount);
                            complete(p, v, pv, q);
                        }
                    } else if (TYPE_VISIT.equals(q.type)) {
                        if (atTarget(p, q.target)) complete(p, v, pv, q);
                    } else if (TYPE_FETCH.equals(q.type)) {
                        if (lostCheck) ensureLostItem(v, q, p.getUniqueId());
                    }
                }
            }
        }
    }

    boolean atTarget(Player p, int[] target) {
        if (p == null || target == null || target.length < 3) return false;
        double dx = p.getX() - (target[0] + 0.5);
        double dy = p.getY() - target[1];
        double dz = p.getZ() - (target[2] + 0.5);
        double r = arriveRadius();
        return dx * dx + dy * dy + dz * dz <= r * r;
    }

    void expireCheckFor(UUID uuid, Village v) {
        if (uuid == null || v == null) return;
        PlayerVillageData d = manager.dataOf(uuid);
        PlayerVillage pv = d == null ? null : d.villages.get(v.id);
        if (pv == null || pv.active == null || pv.active.isEmpty()) return;
        long now = System.currentTimeMillis();
        for (QuestState q : new ArrayList<>(pv.active)) {
            if (now > q.deadline) fail(v, uuid, pv, q);
        }
    }

    void expireExpired() {
        for (UUID u : manager.playerUuids()) {
            PlayerVillageData d = manager.dataOf(u);
            if (d == null) continue;
            for (Map.Entry<String, PlayerVillage> e : new ArrayList<>(d.villages.entrySet())) {
                Village v = manager.village(e.getKey());
                if (v != null) expireCheckFor(u, v);
            }
        }
    }

    int expireFor(UUID uuid, String name, Village v) {
        if (uuid == null || v == null) return 0;
        PlayerVillageData d = manager.dataOf(uuid);
        PlayerVillage pv = d == null ? null : d.villages.get(v.id);
        if (pv == null || pv.active == null || pv.active.isEmpty()) return 0;
        long now = System.currentTimeMillis();
        int n = 0;
        for (QuestState q : new ArrayList<>(pv.active)) {
            if (!isActive(pv, q.id)) continue;
            q.deadline = now - 1;
            fail(v, uuid, pv, q);
            n++;
        }
        return n;
    }

    // ---------- 失物 ----------
    private boolean isLostItem(Entity e) {
        return e instanceof Item && "lost_item".equals(manager.roleOf(e));
    }

    private int[] westMark(Village v) {
        return new int[]{v.x + VillageBlueprints.MARK_WEST[0], v.y + VillageBlueprints.MARK_WEST[1],
                v.z + VillageBlueprints.MARK_WEST[2]};
    }

    private boolean lostItemExists(Village v, String questId) {
        World w = manager.world(v);
        if (w == null) return false;
        int[] m = westMark(v);
        if (!w.isChunkLoaded(m[0] >> 4, m[2] >> 4)) return false;
        Location c = new Location(w, m[0] + 0.5, v.y + 2.0, m[2] + 0.5);
        for (Entity e : w.getNearbyEntities(c, 12, 12, 12)) {
            if (!isLostItem(e)) continue;
            String qid = e.getPersistentDataContainer().get(manager.keyQuestId, PersistentDataType.STRING);
            if (questId == null || questId.equals(qid)) return true;
        }
        return false;
    }

    private void spawnLostItem(Village v, QuestState q, UUID owner) {
        World w = manager.world(v);
        if (w == null || owner == null) return;
        int[] m = VillageBlueprints.MARK_WEST;
        double x = v.x + m[0] - 0.5;
        double y = v.y + m[1] + 1.2;
        double z = v.z + m[2] - 0.5;
        Location loc = new Location(w, x, y, z);
        removeLostItem(v, q.id);
        LostDef lost = lostOf(v.culture);
        ItemStack stack = new ItemStack(lost.material());
        ItemMeta meta = stack.getItemMeta();
        if (meta != null) {
            meta.displayName(Component.text(lost.name(), NamedTextColor.GOLD)
                    .decoration(TextDecoration.ITALIC, false));
            meta.lore(List.of(Component.text("「" + v.name + "」遗失的物品", NamedTextColor.GRAY)
                    .decoration(TextDecoration.ITALIC, false)));
            stack.setItemMeta(meta);
        }
        Item item = w.dropItem(loc, stack);
        item.setVelocity(new Vector(0, 0, 0));
        item.setPickupDelay(0);
        item.setPersistent(true);
        item.setGlowing(true);
        item.customName(Component.text(lost.name(), NamedTextColor.GOLD).decoration(TextDecoration.ITALIC, false));
        item.setCustomNameVisible(true);
        try {
            item.setUnlimitedLifetime(true);
        } catch (Throwable ignored) {
        }
        var pdc = item.getPersistentDataContainer();
        pdc.set(manager.keyRole, PersistentDataType.STRING, "lost_item");
        pdc.set(manager.keyVillageId, PersistentDataType.STRING, v.id);
        pdc.set(manager.keyQuestId, PersistentDataType.STRING, q.id);
        pdc.set(manager.keyQuestOwner, PersistentDataType.STRING, owner.toString());
    }

    private void removeLostItem(Village v, String questId) {
        World w = manager.world(v);
        if (w == null) return;
        int[] m = westMark(v);
        if (!w.isChunkLoaded(m[0] >> 4, m[2] >> 4)) return;
        Location c = new Location(w, m[0] + 0.5, v.y + 2.0, m[2] + 0.5);
        for (Entity e : new ArrayList<>(w.getNearbyEntities(c, 12, 12, 12))) {
            if (!isLostItem(e)) continue;
            if (!v.id.equals(manager.villageIdOf(e))) continue;
            String qid = e.getPersistentDataContainer().get(manager.keyQuestId, PersistentDataType.STRING);
            if (questId == null || questId.equals(qid)) e.remove();
        }
    }

    private void ensureLostItem(Village v, QuestState q, UUID owner) {
        if (v == null || q == null || owner == null) return;
        if (lostItemExists(v, q.id)) return;
        World w = manager.world(v);
        if (w == null) return;
        int[] m = westMark(v);
        if (!w.isChunkLoaded(m[0] >> 4, m[2] >> 4)) return;
        spawnLostItem(v, q, owner);
    }

    void recoverLostItems() {
        cleanupLoadedLostItems();
        for (UUID u : manager.playerUuids()) {
            PlayerVillageData d = manager.dataOf(u);
            if (d == null) continue;
            for (Map.Entry<String, PlayerVillage> e : d.villages.entrySet()) {
                Village v = manager.village(e.getKey());
                PlayerVillage pv = e.getValue();
                if (v == null || pv == null || pv.active == null) continue;
                for (QuestState q : new ArrayList<>(pv.active)) {
                    if (TYPE_FETCH.equals(q.type)) ensureLostItem(v, q, u);
                }
            }
        }
    }

    private QuestState activeQuestFor(String ownerStr, String vid, String qid) {
        try {
            UUID u = UUID.fromString(ownerStr);
            Village v = manager.village(vid);
            PlayerVillage pv = manager.findPv(v, u);
            return findActive(pv, qid);
        } catch (RuntimeException ex) {
            return null;
        }
    }

    private boolean ownerHasQuest(String ownerStr, String vid, String qid) {
        QuestState q = activeQuestFor(ownerStr, vid, qid);
        return q != null && TYPE_FETCH.equals(q.type);
    }

    private void cleanupLostItem(Entity e) {
        var pdc = e.getPersistentDataContainer();
        String owner = pdc.get(manager.keyQuestOwner, PersistentDataType.STRING);
        String vid = pdc.get(manager.keyVillageId, PersistentDataType.STRING);
        String qid = pdc.get(manager.keyQuestId, PersistentDataType.STRING);
        if (!ownerHasQuest(owner, vid, qid)) e.remove();
    }

    /** 清理西标记已加载区块里不属于进行中委托的失物（含同一玩家旧委托留下的失物）。 */
    private void cleanupLostItems(Village v) {
        World w = manager.world(v);
        if (v == null || w == null) return;
        int[] m = westMark(v);
        if (!w.isChunkLoaded(m[0] >> 4, m[2] >> 4)) return;
        Location c = new Location(w, m[0] + 0.5, v.y + 2.0, m[2] + 0.5);
        for (Entity e : new ArrayList<>(w.getNearbyEntities(c, 16, 16, 16))) {
            if (!isLostItem(e)) continue;
            if (!v.id.equals(manager.villageIdOf(e))) continue;
            cleanupLostItem(e);
        }
    }

    private void cleanupLoadedLostItems() {
        for (World w : Bukkit.getWorlds()) {
            for (Entity e : new ArrayList<>(w.getEntities())) {
                if (isLostItem(e)) cleanupLostItem(e);
            }
        }
    }

    @EventHandler
    public void onEntitiesLoad(EntitiesLoadEvent e) {
        for (Entity en : e.getEntities()) {
            if (isLostItem(en)) cleanupLostItem(en);
        }
    }

    @EventHandler
    public void onPickup(EntityPickupItemEvent e) {
        Item item = e.getItem();
        if (!isLostItem(item)) return;
        e.setCancelled(true);
        var pdc = item.getPersistentDataContainer();
        String owner = pdc.get(manager.keyQuestOwner, PersistentDataType.STRING);
        String vid = pdc.get(manager.keyVillageId, PersistentDataType.STRING);
        String qid = pdc.get(manager.keyQuestId, PersistentDataType.STRING);
        if (!(e.getEntity() instanceof Player p)) return;
        if (!ownerHasQuest(owner, vid, qid)) {
            item.remove();
            return;
        }
        if (owner == null || !owner.equals(p.getUniqueId().toString())) {
            JiangHu.msg(p, "&e这不是你丢的东西");
            return;
        }
        Village v = manager.village(vid);
        PlayerVillage pv = manager.findPv(v, p.getUniqueId());
        QuestState q = findActive(pv, qid);
        if (v == null || pv == null || q == null || !TYPE_FETCH.equals(q.type)) {
            item.remove();
            return;
        }
        if (System.currentTimeMillis() > q.deadline) {
            item.remove();
            fail(v, p.getUniqueId(), pv, q);
            return;
        }
        item.remove();
        q.picked = true;
        complete(p, v, pv, q);
    }

    @EventHandler
    public void onDespawn(ItemDespawnEvent e) {
        if (isLostItem(e.getEntity())) e.setCancelled(true);
    }

    @EventHandler
    public void onItemDamage(EntityDamageEvent e) {
        if (isLostItem(e.getEntity())) e.setCancelled(true);
    }

    @EventHandler
    public void onMerge(ItemMergeEvent e) {
        if (isLostItem(e.getEntity()) || isLostItem(e.getTarget())) e.setCancelled(true);
    }

    // ---------- 命令输出 ----------
    static String targetText(int[] t) {
        if (t == null || t.length < 3) return "none";
        return t[0] + "," + t[1] + "," + t[2];
    }

    void sendOffers(CommandSender sender, Village v, UUID uuid) {
        List<QuestOffer> list = offersFor(v, uuid);
        int i = 1;
        for (QuestOffer o : list) {
            sender.sendMessage("offer " + (i++) + " type=" + o.type + " template=" + o.template
                    + " material=" + (o.material == null ? "none" : o.material.name())
                    + " amount=" + o.amount + " minutes=" + o.minutes
                    + " target=" + targetText(o.target)
                    + " reward=" + o.rewardCoins + "/" + o.rewardRep + "/" + o.rewardXp);
        }
    }

    void sendActive(CommandSender sender, PlayerVillage pv) {
        if (pv == null || pv.active == null || pv.active.isEmpty()) {
            sender.sendMessage("active none=1");
            return;
        }
        long now = System.currentTimeMillis();
        for (QuestState q : pv.active) {
            sender.sendMessage("active id=" + q.id + " type=" + q.type + " template=" + q.template
                    + " left=" + Math.max(0, (q.deadline - now) / 1000L)
                    + " material=" + (q.material == null ? "none" : q.material.name())
                    + " amount=" + q.amount + " target=" + targetText(q.target)
                    + " reward=" + q.rewardCoins + "/" + q.rewardRep + "/" + q.rewardXp
                    + " picked=" + (q.picked ? 1 : 0));
        }
    }

    // ---------- 自检 ----------
    List<String> lintConfig() {
        List<String> errs = new ArrayList<>();
        if (manager.cfgInt("quests.max-active", DEFAULT_MAX_ACTIVE) < 1) errs.add("委托：max-active 必须 ≥ 1");
        if (manager.cfgInt("quests.deliver-minutes", DEFAULT_DELIVER_MINUTES) < 1) errs.add("委托：deliver-minutes 必须 ≥ 1");
        if (manager.cfgInt("quests.courier-minutes", DEFAULT_COURIER_MINUTES) < 1) errs.add("委托：courier-minutes 必须 ≥ 1");
        if (manager.cfgInt("quests.fetch-minutes", DEFAULT_FETCH_MINUTES) < 1) errs.add("委托：fetch-minutes 必须 ≥ 1");
        if (manager.cfgInt("quests.visit-minutes", DEFAULT_VISIT_MINUTES) < 1) errs.add("委托：visit-minutes 必须 ≥ 1");
        if (manager.cfgInt("quests.fail-rep", DEFAULT_FAIL_REP) < 0) errs.add("委托：fail-rep 不能为负");
        if (manager.cfgInt("quests.arrive-radius", DEFAULT_ARRIVE_RADIUS) < 1) errs.add("委托：arrive-radius 必须 ≥ 1");
        int bt = manager.cfgInt("quests.bonus-offer-tier", DEFAULT_BONUS_OFFER_TIER);
        if (bt < 0 || bt > 3) errs.add("委托：bonus-offer-tier 必须在 0..3");
        return errs;
    }

    private static boolean blank(String s) {
        return s == null || s.trim().isEmpty();
    }

    static List<String> lintStatic() {
        List<String> errs = new ArrayList<>();
        if (!TYPES.equals(List.of(TYPE_DELIVER, TYPE_COURIER, TYPE_FETCH, TYPE_VISIT)))
            errs.add("委托：类型常量不是固定 4 种顺序");
        if (new HashSet<>(TYPES).size() != 4) errs.add("委托：类型常量有重复");
        if (DEFAULT_DAILY_OFFERS < 1 || DEFAULT_DAILY_OFFERS > 3) errs.add("委托：默认每日委托数不在 1..3");
        if (DEFAULT_BONUS_OFFER_TIER < 0 || DEFAULT_BONUS_OFFER_TIER > 3) errs.add("委托：默认奖励档位不在 0..3");
        if (DEFAULT_MAX_ACTIVE < 1) errs.add("委托：默认同时接取上限必须 ≥ 1");
        if (DEFAULT_DELIVER_MINUTES < 1 || DEFAULT_COURIER_MINUTES < 1
                || DEFAULT_FETCH_MINUTES < 1 || DEFAULT_VISIT_MINUTES < 1)
            errs.add("委托：默认时限必须 ≥ 1 分钟");
        if (DEFAULT_FAIL_REP < 0) errs.add("委托：默认失败扣声望不能为负");
        if (DEFAULT_ARRIVE_RADIUS < 1) errs.add("委托：默认到达半径必须 ≥ 1");

        int[][] marks = {VillageBlueprints.MARK_SOUTH, VillageBlueprints.MARK_EAST, VillageBlueprints.MARK_WEST};
        Set<String> markKeys = new HashSet<>();
        for (int[] m : marks) {
            if (m == null || m.length < 3) {
                errs.add("委托：村外标记点常量无效");
                continue;
            }
            String key = m[0] + "," + m[2];
            if (!markKeys.add(key)) errs.add("委托：村外标记点重复 " + key);
            if (m[1] != 1) errs.add("委托：村外标记点高度偏移应为 1");
            if (!VillageBlueprints.protectsRelative(m[0], 1, m[2]))
                errs.add("委托：村外标记点不在保护范围 (" + m[0] + "," + m[1] + "," + m[2] + ")");
        }

        for (VillageCulture c : VillageCulture.values()) {
            Material first = firstAccept(c);
            if (first == null || first == Material.AIR) errs.add("委托：" + c.id + " 缺少可用的第 1 种收购材料");
            LostDef lost = lostOf(c);
            if (blank(lost.name())) errs.add("委托：" + c.id + " 失物名称为空");
            if (lost.material() == null || lost.material() == Material.AIR)
                errs.add("委托：" + c.id + " 失物材料无效");
            if (c.goods() == null || c.goods().isEmpty() || VillageGoods.def(c.goods().get(0).id) == null)
                errs.add("委托：" + c.id + " 缺少可奖励的 G1 特产");
            Village v = new Village();
            v.id = c.id + "-lint";
            v.name = c.defaultName;
            v.culture = c;
            v.x = 0;
            v.y = 64;
            v.z = 0;
            for (String type : TYPES) {
                QuestOffer o = buildOffer(v, type, DEFAULT_DELIVER_MINUTES, DEFAULT_COURIER_MINUTES,
                        DEFAULT_FETCH_MINUTES, DEFAULT_VISIT_MINUTES);
                if (o == null || blank(o.title) || blank(o.template)) {
                    errs.add("委托：" + c.id + "/" + type + " 模板不完整");
                    continue;
                }
                if (o.rewardCoins < 1 || o.rewardRep < 1 || o.rewardXp < 1)
                    errs.add("委托：" + c.id + "/" + type + " 奖励必须为正");
                if (o.minutes < 1) errs.add("委托：" + c.id + "/" + type + " 时限必须 ≥ 1");
                if (TYPE_DELIVER.equals(type)) {
                    if (o.material != first || o.amount != DELIVER_AMOUNT || o.target != null)
                        errs.add("委托：" + c.id + "/deliver 数据不对");
                } else if (TYPE_COURIER.equals(type)) {
                    if (o.material != first || o.amount != COURIER_AMOUNT || targetText(o.target).equals("none"))
                        errs.add("委托：" + c.id + "/courier 数据不对");
                } else if (TYPE_FETCH.equals(type)) {
                    if (o.material != lost.material() || o.amount != 1 || targetText(o.target).equals("none")
                            || blank(o.rewardItem) || VillageGoods.def(o.rewardItem) == null)
                        errs.add("委托：" + c.id + "/fetch 数据不对");
                } else if (TYPE_VISIT.equals(type)) {
                    if (o.material != null || o.amount != 0 || targetText(o.target).equals("none"))
                        errs.add("委托：" + c.id + "/visit 数据不对");
                }
            }
        }
        return errs;
    }
}
