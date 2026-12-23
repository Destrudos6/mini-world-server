package site.zefx.jianghu;

import com.google.gson.JsonObject;
import org.bukkit.Bukkit;
import org.bukkit.Material;
import org.bukkit.Sound;
import org.bukkit.entity.Player;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.ItemStack;

import java.util.ArrayList;
import java.util.ConcurrentModificationException;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/** 文化村庄交易：特产买价/解锁、出售回购、行商限购、金币 charge/grant（带 rid）与待发奖励重试。 */
final class VillageTrades {
    private interface ChargeDone {
        void ok(JsonObject r);

        void fail(String error);
    }

    private final VillageManager manager;
    private final JiangHu plugin;
    private final VillageGoods goods;
    private final Set<UUID> trading = ConcurrentHashMap.newKeySet();
    private final Set<String> inFlightGrants = ConcurrentHashMap.newKeySet();
    private boolean grantRidSupported = true;

    VillageTrades(VillageManager manager, VillageGoods goods) {
        this.manager = manager;
        this.plugin = manager.plugin;
        this.goods = goods;
    }

    // ---------- 价格与门槛 ----------
    double buyMultiplier(int tier) {
        double[] fallback = {1.1, 1.0, 0.9, 0.8};
        int i = Math.max(0, Math.min(3, tier));
        List<Double> l = plugin.getConfig().getDoubleList("village.reputation.buy-multipliers");
        if (l == null || l.size() < 4) return fallback[i];
        Double v = l.get(i);
        return v == null || v <= 0 ? fallback[i] : v;
    }

    int buyPrice(Village v, VillageCulture.GoodDef g, int tier) {
        double mult = buyMultiplier(tier);
        double discount = v != null && v.discounted ? manager.cfgDouble("trade.wonder-discount", 0.9) : 1.0;
        return Math.max(1, (int) Math.round(g.price * mult * discount));
    }

    int hawkerPrice(VillageCulture.GoodDef g) {
        return Math.max(1, (int) Math.round(g.price * manager.cfgDouble("hawker.price-multiplier", 1.2)));
    }

    int sellPrice(VillageCulture.GoodDef g) {
        return Math.max(1, (int) Math.round(g.price * manager.cfgDouble("trade.sell-ratio", 0.4)));
    }

    int sellMinTier() {
        return Math.max(0, Math.min(3, manager.cfgInt("trade.sell-min-tier", 1)));
    }

    String sellLockLine(Village v, UUID uuid) {
        if (v == null || uuid == null) return null;
        int min = sellMinTier();
        int rep = manager.repOf(v, uuid);
        if (manager.tierOfRep(rep).index >= min) return null;
        int need = manager.tiers()[min];
        return "声望达到「" + RepTier.of(min).label + "」后可出售（还差 " + Math.max(0, need - rep) + " 声望）";
    }

    int doneNormal(Village v) {
        int n = 0;
        if (v == null) return 0;
        for (VillageBlueprints.ProjectDef d : manager.defs(v)) {
            if (d.wonder) continue;
            ProjectState ps = v.projects.get(d.id);
            if (ps != null && ps.stage >= 3) n++;
        }
        return n;
    }

    List<String> unlockLacks(Village v, VillageCulture.GoodDef g, UUID uuid) {
        List<String> out = new ArrayList<>();
        if (v == null || g == null) return out;
        int idx = v.culture.goods().indexOf(g);
        int rep = manager.repOf(v, uuid);
        int tier = manager.tierOfRep(rep).index;
        int[] t = manager.tiers();
        if (idx == 1) {
            int done = doneNormal(v);
            if (done < 1) out.add("完成任意 1 个普通项目后解锁（当前 " + done + "/1）");
            if (tier < 1) out.add("声望达到「" + RepTier.of(1).label + "」后解锁（还差 " + Math.max(0, t[1] - rep) + " 声望）");
        } else if (idx == 2) {
            int done = doneNormal(v);
            if (done < 3) out.add("完成 3 个普通项目后解锁（当前 " + done + "/3）");
            if (tier < 2) out.add("声望达到「" + RepTier.of(2).label + "」后解锁（还差 " + Math.max(0, t[2] - rep) + " 声望）");
        }
        return out;
    }

    static VillageCulture.GoodDef goodOf(VillageCulture c, String goodId) {
        if (c == null || goodId == null) return null;
        for (VillageCulture.GoodDef g : c.goods()) if (g.id.equals(goodId)) return g;
        return null;
    }

    // ---------- 玩家数据/背包辅助 ----------
    void ensureHawkerPlayer(PlayerVillageData d, HawkerState h) {
        if (d == null || h == null) return;
        if (d.hawkerCycle != h.cycle) {
            d.hawkerCycle = h.cycle;
            d.hawkerBought.clear();
            manager.save();
        }
    }

    int hawkerBought(Player p, String goodId) {
        if (p == null || goodId == null) return 0;
        PlayerVillageData d = manager.dataOf(p.getUniqueId());
        HawkerState h = manager.hawker();
        if (d == null || h == null || d.hawkerCycle != h.cycle) return 0;
        return d.hawkerBought.getOrDefault(goodId, 0);
    }

    int countGood(Player p, String goodId) {
        int n = 0;
        if (p == null || goodId == null) return 0;
        for (ItemStack s : p.getInventory().getContents()) {
            if (s == null) continue;
            if (goodId.equals(goods.goodIdOf(s))) n += s.getAmount();
        }
        return n;
    }

    private static int countMaterial(Player p, Material mat) {
        int n = 0;
        for (ItemStack s : p.getInventory().getContents()) {
            if (s != null && s.getType() == mat) n += s.getAmount();
        }
        return n;
    }

    private static void removeMaterial(Player p, Material mat, int amount) {
        int left = amount;
        ItemStack[] c = p.getInventory().getContents();
        for (int i = 0; i < c.length && left > 0; i++) {
            ItemStack s = c[i];
            if (s == null || s.getType() != mat) continue;
            int take = Math.min(left, s.getAmount());
            left -= take;
            if (take >= s.getAmount()) p.getInventory().setItem(i, null);
            else {
                ItemStack n = s.clone();
                n.setAmount(s.getAmount() - take);
                p.getInventory().setItem(i, n);
            }
        }
    }

    private void removeGood(Player p, String goodId, int amount) {
        int left = amount;
        ItemStack[] c = p.getInventory().getContents();
        for (int i = 0; i < c.length && left > 0; i++) {
            ItemStack s = c[i];
            if (s == null || !goodId.equals(goods.goodIdOf(s))) continue;
            int take = Math.min(left, s.getAmount());
            left -= take;
            if (take >= s.getAmount()) p.getInventory().setItem(i, null);
            else {
                ItemStack n = s.clone();
                n.setAmount(s.getAmount() - take);
                p.getInventory().setItem(i, n);
            }
        }
    }

    private static boolean canFit(Player p, ItemStack item) {
        Inventory test = Bukkit.createInventory(null, 36);
        ItemStack[] cur = p.getInventory().getStorageContents();
        for (int i = 0; i < Math.min(36, cur.length); i++) {
            if (cur[i] != null) test.setItem(i, cur[i].clone());
        }
        return test.addItem(item.clone()).isEmpty();
    }

    private void deliver(Player p, ItemStack item) {
        Map<Integer, ItemStack> left = p.getInventory().addItem(item.clone());
        if (!left.isEmpty()) {
            for (ItemStack s : left.values()) p.getWorld().dropItemNaturally(p.getLocation(), s);
            plugin.getLogger().warning("文化村庄交易发货时背包已满，剩余物品掉落在玩家脚下：" + p.getName());
        }
    }

    private Integer cachedCoins(UUID uuid) {
        JsonObject c = plugin.cache.get(uuid);
        if (c == null || !c.has("coins") || !c.get("coins").isJsonPrimitive()) return null;
        try {
            return c.get("coins").getAsInt();
        } catch (RuntimeException ex) {
            return null;
        }
    }

    private void setCachedCoins(UUID uuid, Integer coins) {
        if (coins == null) return;
        JsonObject c = plugin.cache.get(uuid);
        if (c != null) c.addProperty("coins", coins);
        else plugin.requestSync();
    }

    void addTradeRep(Village v, Player p, int delta) {
        if (v == null || p == null || delta <= 0) return;
        int cap = Math.max(0, manager.cfgInt("trade.trade-rep-daily-cap", 20));
        PlayerVillage pv = manager.ensurePv(v, p.getUniqueId(), p.getName());
        manager.ensureDaily(pv);
        int gain = Math.min(delta, Math.max(0, cap - pv.tradeRepToday));
        if (gain <= 0) return;
        pv.tradeRepToday += gain;
        manager.addRep(v, p.getUniqueId(), p.getName(), gain, "trade");
        manager.save();
    }

    // ---------- 买：村庄商店 ----------
    void buyVillage(Player p, Village village, String goodId) {
        if (p == null || village == null) return;
        if (!manager.writable(p)) return;
        if (!trading.add(p.getUniqueId())) {
            JiangHu.msg(p, "&7上一笔交易还在处理，稍等…");
            return;
        }
        boolean handedOff = false;
        try {
            Village v = manager.village(village.id);
            if (v == null) return;
            VillageCulture.GoodDef g = goodOf(v.culture, goodId);
            if (g == null) return;
            UUID uuid = p.getUniqueId();
            int tier = manager.tierOf(v, uuid).index;
            List<String> lacks = unlockLacks(v, g, uuid);
            if (!lacks.isEmpty()) {
                JiangHu.msg(p, "&e" + String.join("；", lacks));
                p.playSound(p.getLocation(), Sound.ENTITY_VILLAGER_NO, 0.5f, 1f);
                return;
            }
            if (v.stock.getOrDefault(g.id, 0) <= 0) {
                JiangHu.msg(p, "&e今日售罄，明天 0 点补货");
                p.playSound(p.getLocation(), Sound.ENTITY_VILLAGER_NO, 0.5f, 1f);
                return;
            }
            ItemStack item = goods.stack(g.id, g.amount);
            if (!canFit(p, item)) {
                JiangHu.msg(p, "&e背包空间不够，先腾出位置");
                p.playSound(p.getLocation(), Sound.ENTITY_VILLAGER_NO, 0.5f, 1f);
                return;
            }
            int price = buyPrice(v, g, tier);
            Integer coins = cachedCoins(uuid);
            if (coins != null && coins < price) {
                JiangHu.msg(p, "&c金币不够（需要 " + price + " 金币，你有 " + coins + " 金币）");
                p.playSound(p.getLocation(), Sound.ENTITY_VILLAGER_NO, 0.5f, 1f);
                return;
            }
            final String vid = v.id;
            final int finalPrice = price;
            final String rid = newChargeRid();
            handedOff = true;
            sendCharge(p, finalPrice, "买" + g.name, rid, 0, new ChargeDone() {
                @Override
                public void ok(JsonObject r) {
                    if (!p.isOnline()) {
                        refund(uuid, p.getName(), finalPrice, "买" + g.name);
                        return;
                    }
                    Village vv = manager.village(vid);
                    if (vv == null || vv.stock.getOrDefault(g.id, 0) <= 0) {
                        refund(uuid, p.getName(), finalPrice, "买" + g.name);
                        JiangHu.msg(p, "&e该特产刚刚售罄，金币已退回");
                        return;
                    }
                    ItemStack give = goods.stack(g.id, g.amount);
                    if (!canFit(p, give)) {
                        refund(uuid, p.getName(), finalPrice, "买" + g.name);
                        JiangHu.msg(p, "&e背包空间不够，金币已退回");
                        return;
                    }
                    vv.stock.put(g.id, vv.stock.getOrDefault(g.id, 0) - 1);
                    deliver(p, give);
                    addTradeRep(vv, p, manager.cfgInt("trade.trade-rep-buy", 2));
                    manager.save();
                    Integer left = cachedCoins(uuid);
                    JiangHu.msg(p, "&a购买了 " + g.name + "，花 " + finalPrice + " 金币"
                            + (left != null ? "，还剩 " + left + " 金币" : ""));
                    p.playSound(p.getLocation(), Sound.ENTITY_EXPERIENCE_ORB_PICKUP, 0.8f, 1.2f);
                }

                @Override
                public void fail(String error) {
                    JiangHu.msg(p, "&c购买失败：" + error);
                    if (p.isOnline()) p.playSound(p.getLocation(), Sound.ENTITY_VILLAGER_NO, 0.5f, 1f);
                }
            });
        } finally {
            if (!handedOff) trading.remove(p.getUniqueId());
        }
    }

    // ---------- 买：行商 ----------
    void buyHawker(Player p, String goodId) {
        if (p == null) return;
        if (!manager.writable(p)) return;
        if (!trading.add(p.getUniqueId())) {
            JiangHu.msg(p, "&7上一笔交易还在处理，稍等…");
            return;
        }
        boolean handedOff = false;
        try {
            HawkerState h = manager.hawker();
            VillageCulture hc = manager.hawkerCulture();
            VillageCulture.GoodDef g = goodOf(hc, goodId);
            if (h == null || g == null) return;
            UUID uuid = p.getUniqueId();
            PlayerVillageData d = manager.dataFor(uuid, p.getName());
            ensureHawkerPlayer(d, h);
            int limit = Math.max(0, manager.cfgInt("hawker.per-player-limit", 2));
            int bought = d.hawkerBought.getOrDefault(g.id, 0);
            if (limit > 0 && bought >= limit) {
                JiangHu.msg(p, "&e行商限购：每周期每人每种最多 " + limit + " 件，你已经买满");
                p.playSound(p.getLocation(), Sound.ENTITY_VILLAGER_NO, 0.5f, 1f);
                return;
            }
            if (h.stock.getOrDefault(g.id, 0) <= 0) {
                JiangHu.msg(p, "&e行商这种特产本周期已售完，下个周期再来");
                p.playSound(p.getLocation(), Sound.ENTITY_VILLAGER_NO, 0.5f, 1f);
                return;
            }
            ItemStack item = goods.stack(g.id, g.amount);
            if (!canFit(p, item)) {
                JiangHu.msg(p, "&e背包空间不够，先腾出位置");
                p.playSound(p.getLocation(), Sound.ENTITY_VILLAGER_NO, 0.5f, 1f);
                return;
            }
            int price = hawkerPrice(g);
            Integer coins = cachedCoins(uuid);
            if (coins != null && coins < price) {
                JiangHu.msg(p, "&c金币不够（需要 " + price + " 金币，你有 " + coins + " 金币）");
                p.playSound(p.getLocation(), Sound.ENTITY_VILLAGER_NO, 0.5f, 1f);
                return;
            }
            final int cycle = h.cycle;
            final int finalPrice = price;
            handedOff = true;
            sendCharge(p, finalPrice, "行商买" + g.name, newChargeRid(), 0, new ChargeDone() {
                @Override
                public void ok(JsonObject r) {
                    if (!p.isOnline()) {
                        refund(uuid, p.getName(), finalPrice, "行商买" + g.name);
                        return;
                    }
                    HawkerState hh = manager.hawker();
                    if (hh == null || hh.cycle != cycle) {
                        refund(uuid, p.getName(), finalPrice, "行商买" + g.name);
                        JiangHu.msg(p, "&e行商已经轮换，金币已退回");
                        return;
                    }
                    PlayerVillageData dd = manager.dataFor(uuid, p.getName());
                    ensureHawkerPlayer(dd, hh);
                    int limit = Math.max(0, manager.cfgInt("hawker.per-player-limit", 2));
                    if (hh.stock.getOrDefault(g.id, 0) <= 0) {
                        refund(uuid, p.getName(), finalPrice, "行商买" + g.name);
                        JiangHu.msg(p, "&e行商这种特产刚售完，金币已退回");
                        return;
                    }
                    if (limit > 0 && dd.hawkerBought.getOrDefault(g.id, 0) >= limit) {
                        refund(uuid, p.getName(), finalPrice, "行商买" + g.name);
                        JiangHu.msg(p, "&e行商限购已满，金币已退回");
                        return;
                    }
                    ItemStack give = goods.stack(g.id, g.amount);
                    if (!canFit(p, give)) {
                        refund(uuid, p.getName(), finalPrice, "行商买" + g.name);
                        JiangHu.msg(p, "&e背包空间不够，金币已退回");
                        return;
                    }
                    hh.stock.put(g.id, hh.stock.getOrDefault(g.id, 0) - 1);
                    dd.hawkerBought.merge(g.id, 1, Integer::sum);
                    deliver(p, give);
                    manager.save();
                    JiangHu.msg(p, "&a从行商买了 " + g.name + "，花 " + finalPrice + " 金币");
                    p.playSound(p.getLocation(), Sound.ENTITY_EXPERIENCE_ORB_PICKUP, 0.8f, 1.2f);
                }

                @Override
                public void fail(String error) {
                    JiangHu.msg(p, "&c购买失败：" + error);
                    if (p.isOnline()) p.playSound(p.getLocation(), Sound.ENTITY_VILLAGER_NO, 0.5f, 1f);
                }
            });
        } finally {
            if (!handedOff) trading.remove(p.getUniqueId());
        }
    }

    // ---------- 卖：本地材料与特产回购 ----------
    void sellMaterial(Player p, Village village, Material mat, boolean whole) {
        if (p == null || village == null || mat == null || mat.isAir()) return;
        if (!manager.writable(p)) return;
        if (!trading.add(p.getUniqueId())) {
            JiangHu.msg(p, "&7上一笔交易还在处理，稍等…");
            return;
        }
        try {
            Village v = manager.village(village.id);
            if (v == null) return;
            Integer unitPrice = v.culture.accepts.get(mat);
            if (unitPrice == null) return;
            String lock = sellLockLine(v, p.getUniqueId());
            if (lock != null) {
                JiangHu.msg(p, "&e" + lock);
                p.playSound(p.getLocation(), Sound.ENTITY_VILLAGER_NO, 0.5f, 1f);
                return;
            }
            String label = VillageGui.label(mat);
            int have = countMaterial(p, mat);
            if (have <= 0) {
                JiangHu.msg(p, "&e背包里没有" + label + "可卖");
                p.playSound(p.getLocation(), Sound.ENTITY_VILLAGER_NO, 0.5f, 1f);
                return;
            }
            int units = whole ? have : 1;
            int total = Math.max(1, Math.min(100000, unitPrice * units));
            PendingReward pr = newPending(p.getUniqueId(), p.getName(), total, "卖" + label);
            removeMaterial(p, mat, units);
            addTradeRep(v, p, manager.cfgInt("trade.trade-rep-sell", 1));
            manager.persistNow();
            submitGrant(pr);
            JiangHu.msg(p, "&a卖出 " + label + " ×" + units + "，获得 " + total + " 金币");
            p.playSound(p.getLocation(), Sound.ENTITY_EXPERIENCE_ORB_PICKUP, 0.8f, 1.1f);
            manager.gui.refreshIfOpen(p);
        } finally {
            trading.remove(p.getUniqueId());
        }
    }

    void sellGood(Player p, Village village, String goodId, boolean whole) {
        if (p == null || village == null || goodId == null) return;
        if (!manager.writable(p)) return;
        if (!trading.add(p.getUniqueId())) {
            JiangHu.msg(p, "&7上一笔交易还在处理，稍等…");
            return;
        }
        try {
            Village v = manager.village(village.id);
            if (v == null) return;
            VillageCulture.GoodDef g = goodOf(v.culture, goodId);
            if (g == null) return;
            String lock = sellLockLine(v, p.getUniqueId());
            if (lock != null) {
                JiangHu.msg(p, "&e" + lock);
                p.playSound(p.getLocation(), Sound.ENTITY_VILLAGER_NO, 0.5f, 1f);
                return;
            }
            int owned = countGood(p, goodId);
            int bundle = Math.max(1, g.amount);
            if (owned < bundle) {
                JiangHu.msg(p, "&e背包里没有一整份「" + g.name + "」可卖（每份 " + bundle + " 个）");
                p.playSound(p.getLocation(), Sound.ENTITY_VILLAGER_NO, 0.5f, 1f);
                return;
            }
            int units = whole ? owned / bundle : 1;
            if (units <= 0) units = 1;
            int amount = units * bundle;
            int total = Math.max(1, Math.min(100000, sellPrice(g) * units));
            PendingReward pr = newPending(p.getUniqueId(), p.getName(), total, "卖" + g.name);
            removeGood(p, goodId, amount);
            addTradeRep(v, p, manager.cfgInt("trade.trade-rep-sell", 1));
            manager.persistNow();
            submitGrant(pr);
            JiangHu.msg(p, "&a卖出 " + g.name + " ×" + amount + "，获得 " + total + " 金币");
            p.playSound(p.getLocation(), Sound.ENTITY_EXPERIENCE_ORB_PICKUP, 0.8f, 1.1f);
            manager.gui.refreshIfOpen(p);
        } finally {
            trading.remove(p.getUniqueId());
        }
    }

    // ---------- 金币 charge（带 rid 重试） ----------
    private void sendCharge(Player p, int price, String reason, String rid, int retries, ChargeDone cb) {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("uuid", p.getUniqueId().toString());
        body.put("amount", price);
        body.put("reason", reason);
        body.put("rid", rid);
        try {
            plugin.api.post("/api/server/charge", body).whenComplete((r, err) -> {
                if (!plugin.runMain(() -> chargeResult(p, price, reason, rid, retries, r, err, cb)))
                    trading.remove(p.getUniqueId());
            });
        } catch (RuntimeException ex) {
            trading.remove(p.getUniqueId());
            cb.fail("网页连不上，稍后再试");
        }
    }

    private void chargeResult(Player p, int price, String reason, String rid, int retries,
                              JsonObject r, Throwable err, ChargeDone cb) {
        if (err != null || r == null) {
            String why = err == null ? "网页响应异常" : Api.failureReason(err);
            if (err != null && Api.notSent(err)) {
                trading.remove(p.getUniqueId());
                cb.fail("网页连不上，稍后再试");
                return;
            }
            retryCharge(p, price, reason, rid, retries, why, cb);
            return;
        }
        if (r.has("_not_sent")) {
            String why = r.has("_why") && r.get("_why").isJsonPrimitive() ? r.get("_why").getAsString() : "网络中断";
            boolean notSent = r.get("_not_sent").isJsonPrimitive() && r.get("_not_sent").getAsBoolean();
            if (notSent) {
                trading.remove(p.getUniqueId());
                cb.fail("网页连不上，稍后再试");
                return;
            }
            retryCharge(p, price, reason, rid, retries, why, cb);
            return;
        }
        int status = r.has("_status") && r.get("_status").isJsonPrimitive() ? r.get("_status").getAsInt() : 0;
        if (!r.has("error")) {
            if (r.has("coins") && r.get("coins").isJsonPrimitive()) {
                setCachedCoins(p.getUniqueId(), r.get("coins").getAsInt());
            } else if (cachedCoins(p.getUniqueId()) != null) {
                plugin.requestSync();
            }
            try {
                cb.ok(r);
            } catch (RuntimeException ex) {
                plugin.getLogger().warning("文化村庄购买发货出错：" + ex);
            } finally {
                trading.remove(p.getUniqueId());
                manager.gui.refreshIfOpen(p);
            }
            return;
        }
        boolean notJson = r.has("_not_json");
        if (notJson || status <= 0 || status >= 500) {
            retryCharge(p, price, reason, rid, retries,
                    status > 0 ? "网页返回 " + status + (notJson ? "，内容无法解析" : "") : "网页响应异常", cb);
        } else {
            String e = r.get("error").isJsonPrimitive() ? r.get("error").getAsString() : "购买失败";
            trading.remove(p.getUniqueId());
            cb.fail(e);
            manager.gui.refreshIfOpen(p);
        }
    }

    private void retryCharge(Player p, int price, String reason, String rid, int retries, String why, ChargeDone cb) {
        if (retries >= 2) {
            trading.remove(p.getUniqueId());
            plugin.getLogger().warning("文化村庄扣费结果未知（已用同一请求编号重试 " + retries + " 次）：" + p.getName()
                    + " " + reason + " " + price + " 金币（" + why + "，" + rid + "）");
            cb.fail("网页没有响应，扣费结果未知。请先不要重复购买，稍后到网页记录确认或找管理员");
            manager.gui.refreshIfOpen(p);
            return;
        }
        try {
            Bukkit.getScheduler().runTaskLater(plugin, () -> sendCharge(p, price, reason, rid, retries + 1, cb), 20L << retries);
        } catch (RuntimeException ex) {
            trading.remove(p.getUniqueId());
            cb.fail("网页没有响应，稍后再试");
        }
    }

    // ---------- 金币 grant 与待发奖励 ----------
    private static String newChargeRid() {
        return "vc-" + UUID.randomUUID().toString().replace("-", "").substring(0, 16);
    }

    static String newRid() {
        long r = java.util.concurrent.ThreadLocalRandom.current().nextLong(2821109907456L); // 36^8
        String rnd = Long.toString(r, 36);
        while (rnd.length() < 8) rnd = "0" + rnd;
        String ms = Long.toString(System.currentTimeMillis() % 1679616L, 36); // 36^4
        while (ms.length() < 4) ms = "0" + ms;
        return "vr-" + rnd.substring(rnd.length() - 8) + ms.substring(ms.length() - 4);
    }

    private static String clipReason(String s) {
        String r = s == null ? "" : s.trim();
        return r.length() <= 30 ? r : r.substring(0, 30);
    }

    private PendingReward newPending(UUID uuid, String name, int coins, String reason) {
        manager.touchPlayer(uuid, name);
        PendingReward pr = new PendingReward();
        pr.rid = newRid();
        pr.uuid = uuid;
        pr.coins = Math.max(1, Math.min(100000, coins));
        pr.reason = clipReason(reason);
        pr.attempts = 0;
        manager.pending.put(pr.rid, pr);
        return pr;
    }

    /** 发金币的统一入口（卖物资/奖励/退款）：先写 pending 再发 grant，带 rid 幂等。 */
    void grantCoins(UUID uuid, String name, int amount, String reason) {
        if (uuid == null || amount <= 0) return;
        PendingReward pr = newPending(uuid, name, amount, reason);
        manager.save();
        submitGrant(pr);
    }

    /** 委托等预生成 rid 的奖励入口：沿用同一个 rid，重复调用不会多发。 */
    void grantCoinsWithRid(UUID uuid, String name, int amount, String reason, String rid) {
        if (uuid == null || amount <= 0) return;
        if (rid == null || rid.isBlank()) {
            grantCoins(uuid, name, amount, reason);
            return;
        }
        PendingReward existing = manager.pending.get(rid);
        if (existing != null) {
            submitGrant(existing);
            return;
        }
        manager.touchPlayer(uuid, name);
        PendingReward pr = new PendingReward();
        pr.rid = rid;
        pr.uuid = uuid;
        pr.coins = Math.max(1, Math.min(100000, amount));
        pr.reason = clipReason(reason);
        pr.attempts = 0;
        manager.pending.put(pr.rid, pr);
        manager.save();
        submitGrant(pr);
    }

    private void refund(UUID uuid, String name, int amount, String reason) {
        if (uuid == null || amount <= 0) return;
        plugin.getLogger().info("文化村庄交易未完成，退回 " + amount + " 金币：" + name + "（" + reason + "）");
        grantCoins(uuid, name, amount, "退款" + reason);
    }

    void submitGrant(PendingReward pr) {
        if (pr == null || pr.rid == null || pr.uuid == null) return;
        if (!inFlightGrants.add(pr.rid)) return;
        String pname = "";
        Player online = Bukkit.getPlayer(pr.uuid);
        if (online != null) pname = online.getName();
        else {
            PlayerVillageData d = manager.dataOf(pr.uuid);
            if (d != null && d.name != null) pname = d.name;
        }
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("uuid", pr.uuid.toString());
        body.put("name", pname == null ? "" : pname);
        body.put("kind", "coins");
        body.put("amount", pr.coins);
        body.put("reason", pr.reason == null || pr.reason.isBlank() ? "文化村庄" : pr.reason);
        body.put("rid", pr.rid);
        try {
            plugin.api.post("/api/server/grant", body).whenComplete((r, err) -> {
                if (!plugin.runMain(() -> grantResult(pr.rid, r, err))) inFlightGrants.remove(pr.rid);
            });
        } catch (RuntimeException ex) {
            inFlightGrants.remove(pr.rid);
            PendingReward cur = manager.pending.get(pr.rid);
            if (cur != null) handleGrantFailure(cur, "请求未发出", true);
        }
    }

    void retryPending() {
        if (manager.pending.isEmpty()) return;
        try {
            for (PendingReward pr : new ArrayList<>(manager.pending.values())) {
                if (!inFlightGrants.contains(pr.rid)) submitGrant(pr);
            }
        } catch (ConcurrentModificationException ignored) {
        }
    }

    private void grantResult(String rid, JsonObject r, Throwable err) {
        inFlightGrants.remove(rid);
        PendingReward pr = manager.pending.get(rid);
        if (pr == null) return;
        if (err != null || r == null) {
            String why = err == null ? "网页响应异常" : Api.failureReason(err);
            if (err != null && Api.notSent(err)) handleGrantFailure(pr, why, true);
            else handleGrantUncertain(pr, why);
            return;
        }
        boolean notSent = r.has("_not_sent") && r.get("_not_sent").isJsonPrimitive() && r.get("_not_sent").getAsBoolean();
        if (notSent) {
            handleGrantFailure(pr, "网络请求未发出", true);
            return;
        }
        int status = r.has("_status") && r.get("_status").isJsonPrimitive() ? r.get("_status").getAsInt() : 0;
        if (!r.has("error")) {
            manager.pending.remove(rid);
            if (r.has("rid") && r.get("rid").isJsonPrimitive()) grantRidSupported = r.get("rid").getAsBoolean();
            else grantRidSupported = false; // 旧版 Worker 不返回 rid 字段，之后网络超时不自动重试
            JsonObject c = plugin.cache.get(pr.uuid);
            boolean hasCoins = r.has("coins") && r.get("coins").isJsonPrimitive();
            if (c != null && hasCoins) c.addProperty("coins", r.get("coins").getAsInt());
            else plugin.requestSync();
            manager.save();
            return;
        }
        boolean notJson = r.has("_not_json");
        boolean retryable = notJson || status <= 0 || status >= 500;
        if (!retryable) {
            String e = r.get("error").isJsonPrimitive() ? r.get("error").getAsString() : "发放失败";
            handleGrantFailure(pr, "网页拒绝：" + e, false);
            return;
        }
        handleGrantUncertain(pr, status > 0 ? "网页返回 " + status + (notJson ? "，内容无法解析" : "") : "网络超时");
    }

    private void handleGrantUncertain(PendingReward pr, String why) {
        if (!grantRidSupported) {
            // 旧版 Worker 不认 rid：网络超时/5xx 可能已经发过，不自动重试，避免重复发币
            manager.pending.remove(pr.rid);
            manager.save();
            plugin.getLogger().warning("文化村庄奖励发放结果未知，且网页不支持请求编号去重，已停止重试（"
                    + pr.rid + "，" + pr.coins + " 金币，" + pr.uuid + "）：" + why);
            Player p = Bukkit.getPlayer(pr.uuid);
            if (p != null) JiangHu.msg(p, "&e金币奖励结果需要核对，请截图并联系管理员");
            return;
        }
        handleGrantFailure(pr, why, true);
    }

    private void handleGrantFailure(PendingReward pr, String why, boolean retryable) {
        if (!retryable) {
            manager.pending.remove(pr.rid);
            manager.save();
            plugin.getLogger().warning("文化村庄奖励发放失败（不再重试）：" + pr.coins + " 金币，" + pr.reason
                    + "（" + pr.rid + "）：" + why);
            Player p = Bukkit.getPlayer(pr.uuid);
            if (p != null) JiangHu.msg(p, "&c金币奖励发放失败（" + pr.coins + " 金币），请联系管理员");
            return;
        }
        pr.attempts++;
        if (pr.attempts > 20) {
            manager.pending.remove(pr.rid);
            manager.save();
            plugin.getLogger().severe("文化村庄奖励重试超过 20 次，已停止：" + pr.rid + " " + pr.coins + " 金币 "
                    + pr.uuid + "（" + why + "）");
            Player p = Bukkit.getPlayer(pr.uuid);
            if (p != null) JiangHu.msg(p, "&c金币奖励发放失败（" + pr.coins + " 金币），请联系管理员");
            return;
        }
        manager.save();
        plugin.getLogger().warning("文化村庄奖励发放失败，稍后重试（第 " + pr.attempts + " 次，" + pr.rid + "）：" + why);
    }

    // ---------- 清理/自检 ----------
    void reset() {
        trading.clear();
        inFlightGrants.clear();
        grantRidSupported = true;
    }

    List<String> lintConfig() {
        List<String> errs = new ArrayList<>();
        int[] t = manager.tiers();
        if (t[0] != 0 || t[1] <= t[0] || t[2] <= t[1] || t[3] <= t[2])
            errs.add("交易：声望档位必须从 0 起严格递增");
        for (int i = 0; i < 4; i++) {
            if (!(buyMultiplier(i) > 0)) errs.add("交易：第 " + i + " 档购买倍率必须为正");
        }
        if (!(manager.cfgDouble("trade.sell-ratio", 0.4) > 0)) errs.add("交易：sell-ratio 必须为正");
        if (manager.cfgInt("trade.trade-rep-daily-cap", 20) < 0) errs.add("交易：交易声望日上限不能为负");
        if (manager.cfgInt("hawker.stock-per-good", 4) < 1) errs.add("交易：行商库存必须 ≥ 1");
        if (manager.cfgInt("hawker.per-player-limit", 2) < 0) errs.add("交易：行商限购不能为负");
        if (!(manager.cfgDouble("hawker.price-multiplier", 1.2) > 0)) errs.add("交易：行商价格倍率必须为正");
        if (manager.cfgInt("hawker.rotate-days", 3) < 1) errs.add("交易：行商轮换天数必须 ≥ 1");
        return errs;
    }
}
