package site.zefx.jianghu;

import com.google.gson.JsonObject;
import org.bukkit.Bukkit;
import org.bukkit.GameMode;
import org.bukkit.NamespacedKey;
import org.bukkit.attribute.Attribute;
import org.bukkit.attribute.AttributeInstance;
import org.bukkit.attribute.AttributeModifier;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.player.PlayerGameModeChangeEvent;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.event.player.PlayerRespawnEvent;

/** 专注等级给角色的属性加成（生命、攻击、护甲、挖掘、移速），以及月相道具掉率 */
final class LevelBonus implements Listener {
    private final JiangHu plugin;
    private final NamespacedKey kHealth, kAttack, kArmor, kMining, kSpeed;

    LevelBonus(JiangHu plugin) {
        this.plugin = plugin;
        kHealth = new NamespacedKey(plugin, "lv_health");
        kAttack = new NamespacedKey(plugin, "lv_attack");
        kArmor = new NamespacedKey(plugin, "lv_armor");
        kMining = new NamespacedKey(plugin, "lv_mining");
        kSpeed = new NamespacedKey(plugin, "lv_speed");
    }

    private double cfg(String k, double d) {
        return plugin.getConfig().getDouble("level-bonus." + k, d);
    }

    /** 缓存里的等级；还没同步到返回 -1 */
    int level(Player p) {
        JsonObject c = plugin.cache.get(p.getUniqueId());
        return c == null || !c.has("level") ? -1 : Math.max(0, c.get("level").getAsInt());
    }

    /** {生命(点), 攻击(比例), 护甲, 挖掘(比例), 移速(比例)} */
    double[] values(int lv) {
        if (lv <= 0 || !plugin.getConfig().getBoolean("level-bonus.enabled", true)) return new double[5];
        return new double[]{
                (lv / 5) * cfg("health-per-5-levels", 2),
                lv * cfg("attack-percent-per-level", 1) / 100,
                (lv / 10) * cfg("armor-per-10-levels", 1),
                lv * cfg("mining-percent-per-level", 1) / 100,
                lv * cfg("speed-percent-per-level", 0.25) / 100};
    }

    double dropMultiplier(int lv) {
        if (lv <= 0 || !plugin.getConfig().getBoolean("level-bonus.enabled", true)) return 1;
        return 1 + lv * cfg("drop-per-level", 0.015);
    }

    double dropMultiplier(Player p) {
        return dropMultiplier(level(p));
    }

    /** 「生命 +8 心 · 攻击 +40% · …」 */
    String summary(int lv) {
        double[] v = values(lv);
        return "生命 +" + Gameplay.fmt(v[0] / 2) + " 心 · 攻击 +" + pct(v[1]) + "% · 护甲 +" + Gameplay.fmt(v[2]) + " · 挖掘 +" + pct(v[3])
                + "% · 移速 +" + pct(v[4]) + "% · 掉宝 ×" + Gameplay.fmt(Math.round(dropMultiplier(lv) * 1000) / 1000.0);
    }

    private static String pct(double ratio) {
        return Gameplay.fmt(Math.round(ratio * 10000) / 100.0);
    }

    void refresh(Player p) {
        if (!p.isOnline()) return;
        int lv = level(p);
        if (lv < 0) return; // 还没同步到：保留上次的加成（加成会存档）
        if (p.getGameMode() == GameMode.CREATIVE || p.getGameMode() == GameMode.SPECTATOR) lv = 0;
        double[] v = values(lv);
        set(p, Attribute.MAX_HEALTH, kHealth, v[0], AttributeModifier.Operation.ADD_NUMBER);
        set(p, Attribute.ATTACK_DAMAGE, kAttack, v[1], AttributeModifier.Operation.ADD_SCALAR);
        set(p, Attribute.ARMOR, kArmor, v[2], AttributeModifier.Operation.ADD_NUMBER);
        set(p, Attribute.BLOCK_BREAK_SPEED, kMining, v[3], AttributeModifier.Operation.ADD_SCALAR);
        set(p, Attribute.MOVEMENT_SPEED, kSpeed, v[4], AttributeModifier.Operation.ADD_SCALAR);
        AttributeInstance mh = p.getAttribute(Attribute.MAX_HEALTH);
        if (mh != null && p.getHealth() > mh.getValue()) p.setHealth(mh.getValue());
    }

    void refreshAll() {
        for (Player p : Bukkit.getOnlinePlayers()) refresh(p);
    }

    /** 先删旧的再加，数值没变就不动 */
    private static void set(Player p, Attribute a, NamespacedKey k, double amount, AttributeModifier.Operation op) {
        AttributeInstance ai = p.getAttribute(a);
        if (ai == null) return;
        AttributeModifier old = ai.getModifier(k);
        if (old != null && Math.abs(old.getAmount() - amount) < 1e-9 && old.getOperation() == op) return;
        if (old != null) ai.removeModifier(k);
        if (Math.abs(amount) > 1e-9) ai.addModifier(new AttributeModifier(k, amount, op));
    }

    @EventHandler
    public void onJoin(PlayerJoinEvent e) {
        Player p = e.getPlayer();
        Bukkit.getScheduler().runTaskLater(plugin, () -> refresh(p), 20L);
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void onRespawn(PlayerRespawnEvent e) {
        Player p = e.getPlayer();
        Bukkit.getScheduler().runTaskLater(plugin, () -> refresh(p), 1L);
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onMode(PlayerGameModeChangeEvent e) {
        Player p = e.getPlayer();
        Bukkit.getScheduler().runTaskLater(plugin, () -> refresh(p), 1L);
    }
}
