package site.zefx.jianghu;

import org.bukkit.Bukkit;
import org.bukkit.World;
import org.bukkit.WorldBorder;

import java.util.HashSet;
import java.util.List;
import java.util.Set;

/**
 * 给主世界以外的世界做性能收紧：降低视距/模拟距离、压低刷怪上限。
 * 暮色世界以及以后新加的世界会自动套用；下界和末地默认排除，避免影响原版玩法。
 * 所有数值都只往更省性能的方向调，不会把已经更低的配置抬回去。
 */
final class WorldTune {
    private final JiangHu plugin;
    private final Set<String> done = new HashSet<>();
    private int task = -1;

    WorldTune(JiangHu plugin) {
        this.plugin = plugin;
    }

    void start() {
        tuneAll();
        // 以后插件新建的世界，最多 5 秒内自动套用，不需要到处记着调用
        task = Bukkit.getScheduler().runTaskTimer(plugin, this::tuneAll, 100L, 100L).getTaskId();
    }

    void stop() {
        if (task != -1) {
            Bukkit.getScheduler().cancelTask(task);
            task = -1;
        }
    }

    private void tuneAll() {
        if (!plugin.getConfig().getBoolean("performance.enabled", true)) return;
        List<World> worlds = Bukkit.getWorlds();
        if (worlds.isEmpty()) return;
        World main = worlds.get(0);
        List<String> exclude = plugin.getConfig().isSet("performance.excluded-worlds")
                ? plugin.getConfig().getStringList("performance.excluded-worlds")
                : List.of("world_nether", "world_the_end");
        for (World w : worlds) {
            if (w.equals(main) || exclude.contains(w.getName()) || done.contains(w.getName())) continue;
            try {
                tune(w);
            } catch (RuntimeException ex) {
                // 单个世界的配置或 API 出错不能把整个插件带崩，也不每 5 秒重复报错
                done.add(w.getName());
                plugin.getLogger().warning("世界性能：优化 " + w.getName() + " 失败：" + ex.getMessage());
            }
        }
    }

    private void tune(World w) {
        var cfg = plugin.getConfig();
        // Paper 的 setViewDistance / setSimulationDistance 只接受 2~32，超范围会抛异常
        int view = cfg.getInt("performance.extra-view-distance", 8);
        if (view > 0) {
            if (view < 2 || view > 32) {
                plugin.getLogger().warning("世界性能：extra-view-distance=" + view + " 不在 2~32 之间，跳过 " + w.getName());
            } else if (w.getViewDistance() > view) {
                w.setViewDistance(view);
            }
        }
        int sim = cfg.getInt("performance.extra-simulation-distance", 6);
        if (sim > 0) {
            if (sim < 2 || sim > 32) {
                plugin.getLogger().warning("世界性能：extra-simulation-distance=" + sim + " 不在 2~32 之间，跳过 " + w.getName());
            } else if (w.getSimulationDistance() > sim) {
                w.setSimulationDistance(sim);
            }
        }
        // 视距/模拟距离改完后，模拟距离不能大于视距
        if (w.getSimulationDistance() > w.getViewDistance()) w.setSimulationDistance(w.getViewDistance());

        if (cfg.getBoolean("performance.extra-limit-spawns", true)) {
            int monster = cfg.getInt("performance.extra-monster-limit", 30);
            if (monster > 0 && (w.getMonsterSpawnLimit() < 0 || w.getMonsterSpawnLimit() > monster)) w.setMonsterSpawnLimit(monster);
            int animal = cfg.getInt("performance.extra-animal-limit", 8);
            if (animal > 0 && (w.getAnimalSpawnLimit() < 0 || w.getAnimalSpawnLimit() > animal)) w.setAnimalSpawnLimit(animal);
            int water = cfg.getInt("performance.extra-water-animal-limit", 3);
            if (water > 0 && (w.getWaterAnimalSpawnLimit() < 0 || w.getWaterAnimalSpawnLimit() > water)) w.setWaterAnimalSpawnLimit(water);
            int ambient = cfg.getInt("performance.extra-ambient-limit", 5);
            if (ambient > 0 && (w.getAmbientSpawnLimit() < 0 || w.getAmbientSpawnLimit() > ambient)) w.setAmbientSpawnLimit(ambient);
            int every = cfg.getInt("performance.extra-ticks-per-monster-spawn", 2);
            // 0 表示这个世界的怪物刷新被关掉了，不能当成「间隔太小」再改成 2
            long curEvery = w.getTicksPerMonsterSpawns();
            if (every > 1 && curEvery > 0 && curEvery < every) w.setTicksPerMonsterSpawns(every);
        }

        double radius = cfg.getDouble("performance.extra-border-radius", 0);
        if (radius > 0) {
            WorldBorder border = w.getWorldBorder();
            double diameter = radius * 2;
            // setSize 要求直径在 [1, getMaxSize()] 内，超出会抛异常
            if (diameter < 1.0 || diameter > border.getMaxSize()) {
                plugin.getLogger().warning("世界性能：extra-border-radius=" + radius + " 对应的直径 " + diameter
                        + " 超出范围 [1, " + border.getMaxSize() + "]，跳过 " + w.getName());
            } else if (border.getSize() > diameter) {
                border.setSize(diameter);
            }
        }

        done.add(w.getName());
        plugin.getLogger().info("世界性能：已优化 " + w.getName()
                + "（视距 " + w.getViewDistance()
                + "，模拟距离 " + w.getSimulationDistance()
                + "，刷怪上限 " + w.getMonsterSpawnLimit() + "/" + w.getAnimalSpawnLimit() + "/" + w.getWaterAnimalSpawnLimit() + "/" + w.getAmbientSpawnLimit()
                + "，怪物刷新间隔 " + w.getTicksPerMonsterSpawns() + " tick）");
    }
}
