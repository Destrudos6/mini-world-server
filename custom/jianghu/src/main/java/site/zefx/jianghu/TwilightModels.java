package site.zefx.jianghu;

import org.bukkit.Bukkit;
import org.bukkit.entity.Entity;
import org.bukkit.entity.LivingEntity;
import org.bukkit.entity.Player;
import org.bukkit.plugin.Plugin;

import java.lang.reflect.Array;
import java.lang.reflect.Method;
import java.util.Collections;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.WeakHashMap;
import java.util.function.Consumer;
import java.util.function.Predicate;

/**
 * 暮色首领的 BetterModel 模型（tw_naga / tw_lich / tw_hydra，在 plugins/BetterModel/models）。
 * <p>
 * 只给装好了服务器资源包的玩家显示模型、隐藏原版外观；没装包的玩家照旧看到放大的原版生物（不会看到紫黑方块）。
 * BetterModel 没装、模型缺失、接口对不上时什么都不做，首领保持原版外观，不报错。
 * 全部用反射调用（BetterModel 是 Paper 插件，类不直接给别的插件用）。
 */
final class TwilightModels {
    private final JiangHu plugin;
    private boolean ok;
    private Method modelOrNull, adaptEntity, adaptPlayer, create, registryOrNull, regTracker, regSpawn, regRemove, regRefresh,
            trackerClose, spawnCondition, scaler, animate, scEntity, scValue, scComposite, playerUuid;
    private Class<?> scalerClass;
    private Object defaultModifier;
    /** 我们自己挂上去的追踪器（重启后 BetterModel 自己恢复的不算，要换成我们的，才有「只给装了包的人看」） */
    private final Set<Object> ours = Collections.newSetFromMap(new WeakHashMap<>());
    private final Map<UUID, String> attached = new java.util.concurrent.ConcurrentHashMap<>();

    TwilightModels(JiangHu plugin) {
        this.plugin = plugin;
        Plugin bm = Bukkit.getPluginManager().getPlugin("BetterModel");
        if (bm == null || !bm.isEnabled()) return;
        try {
            ClassLoader cl = bm.getClass().getClassLoader();
            Class<?> api = cl.loadClass("kr.toxicity.model.api.BetterModel");
            Class<?> adapter = cl.loadClass("kr.toxicity.model.api.bukkit.platform.BukkitAdapter");
            Class<?> renderer = cl.loadClass("kr.toxicity.model.api.data.renderer.ModelRenderer");
            Class<?> platEntity = cl.loadClass("kr.toxicity.model.api.platform.PlatformEntity");
            Class<?> platPlayer = cl.loadClass("kr.toxicity.model.api.platform.PlatformPlayer");
            Class<?> modifier = cl.loadClass("kr.toxicity.model.api.tracker.TrackerModifier");
            Class<?> tracker = cl.loadClass("kr.toxicity.model.api.tracker.Tracker");
            Class<?> entityTracker = cl.loadClass("kr.toxicity.model.api.tracker.EntityTracker");
            Class<?> registry = cl.loadClass("kr.toxicity.model.api.tracker.EntityTrackerRegistry");
            scalerClass = cl.loadClass("kr.toxicity.model.api.tracker.ModelScaler");
            modelOrNull = api.getMethod("modelOrNull", String.class);
            registryOrNull = api.getMethod("registryOrNull", UUID.class);
            adaptEntity = adapter.getMethod("adapt", Entity.class);
            adaptPlayer = adapter.getMethod("adapt", Player.class);
            create = renderer.getMethod("create", platEntity, modifier, Consumer.class);
            defaultModifier = modifier.getField("DEFAULT").get(null);
            regTracker = registry.getMethod("tracker", String.class);
            regSpawn = registry.getMethod("spawnIfNotSpawned", platPlayer);
            regRemove = registry.getMethod("remove", platPlayer);
            regRefresh = registry.getMethod("refresh");
            trackerClose = tracker.getMethod("close");
            animate = tracker.getMethod("animate", String.class);
            scaler = tracker.getMethod("scaler", scalerClass);
            spawnCondition = entityTracker.getMethod("spawnCondition", Predicate.class);
            scEntity = scalerClass.getMethod("entity");
            scValue = scalerClass.getMethod("value", float.class);
            scComposite = scalerClass.getMethod("composite", scalerClass.arrayType());
            playerUuid = cl.loadClass("kr.toxicity.model.api.platform.PlatformOfflinePlayer").getMethod("uuid");
            ok = true;
            plugin.getLogger().info("BetterModel 已连上：暮色首领会用模型（只对装了资源包的玩家显示）");
        } catch (Throwable t) {
            plugin.getLogger().warning("BetterModel 接口对不上，首领用原版外观：" + t);
        }
    }

    static String modelName(String type) {
        return "tw_" + type;
    }

    boolean has(String type) {
        if (!ok) return false;
        try {
            return modelOrNull.invoke(null, modelName(type)) != null;
        } catch (Throwable t) {
            return false;
        }
    }

    /** 给首领套模型。defaultScale = 首领生成时的放大倍数（模型按这个大小画的；配置改了倍数，模型跟着按比例缩放） */
    void attach(LivingEntity le, String type, double defaultScale) {
        if (!ok || le == null || !le.isValid()) return;
        String name = modelName(type);
        try {
            Object model = modelOrNull.invoke(null, name);
            if (model == null) return;
            Object reg = registryOrNull.invoke(null, le.getUniqueId());
            if (reg != null) {
                Object old = regTracker.invoke(reg, name);
                if (old != null) {
                    if (ours.contains(old)) return;
                    trackerClose.invoke(old); // 重启后 BetterModel 自己恢复的：换成我们的
                }
            }
            Predicate<Object> who = pp -> {
                try {
                    Player p = Bukkit.getPlayer((UUID) playerUuid.invoke(pp));
                    return p != null && plugin.lookPack != null && plugin.lookPack.has(p);
                } catch (Throwable t) {
                    return false;
                }
            };
            Object sc = Array.newInstance(scalerClass, 2);
            Array.set(sc, 0, scEntity.invoke(null));
            Array.set(sc, 1, scValue.invoke(null, (float) (1.0 / Math.max(0.1, defaultScale))));
            Object composite = scComposite.invoke(null, sc);
            Consumer<Object> setup = tr -> {
                try {
                    spawnCondition.invoke(tr, who);
                    scaler.invoke(tr, composite);
                } catch (Throwable t) {
                    plugin.getLogger().warning("首领模型设置失败：" + t);
                }
            };
            Object tr = create.invoke(model, adaptEntity.invoke(null, le), defaultModifier, setup);
            if (tr == null) return;
            ours.add(tr);
            attached.put(le.getUniqueId(), name);
            // 已经在看着它、但没装包的玩家：撤掉模型，恢复原版外观
            Object reg2 = registryOrNull.invoke(null, le.getUniqueId());
            if (reg2 != null) for (Player p : le.getWorld().getPlayers())
                if (plugin.lookPack == null || !plugin.lookPack.has(p)) regRemove.invoke(reg2, adaptPlayer.invoke(null, p));
        } catch (Throwable t) {
            plugin.getLogger().warning("给首领套模型失败（用原版外观）：" + t);
        }
    }

    /** 攻击动画 */
    void attack(LivingEntity le) {
        if (!ok || le == null) return;
        String name = attached.get(le.getUniqueId());
        if (name == null) return;
        try {
            Object reg = registryOrNull.invoke(null, le.getUniqueId());
            Object tr = reg == null ? null : regTracker.invoke(reg, name);
            if (tr != null) animate.invoke(tr, "attack");
        } catch (Throwable ignored) {
        }
    }

    void forget(UUID id) {
        attached.remove(id);
    }

    /** 玩家刚装好包：附近的首领给他显示模型 */
    void packLoaded(Player p) {
        forEachNear(p, reg -> {
            regSpawn.invoke(reg, adaptPlayer.invoke(null, p));
            regRefresh.invoke(reg);
        });
    }

    /** 玩家没装包/包失效：撤掉模型，看到原版外观 */
    void packGone(Player p) {
        forEachNear(p, reg -> regRemove.invoke(reg, adaptPlayer.invoke(null, p)));
    }

    private interface RegAction {
        void run(Object reg) throws Throwable;
    }

    private void forEachNear(Player p, RegAction a) {
        if (!ok) return;
        for (UUID id : attached.keySet()) {
            Entity e = Bukkit.getEntity(id);
            if (e == null || !e.isValid()) {
                attached.remove(id);
                continue;
            }
            if (!e.getWorld().equals(p.getWorld()) || e.getLocation().distanceSquared(p.getLocation()) > 160 * 160) continue;
            try {
                Object reg = registryOrNull.invoke(null, id);
                if (reg != null) a.run(reg);
            } catch (Throwable ignored) {
            }
        }
    }
}
