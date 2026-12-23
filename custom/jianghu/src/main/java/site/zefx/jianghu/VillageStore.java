package site.zefx.jianghu;

import org.bukkit.Bukkit;
import org.bukkit.configuration.file.YamlConfiguration;

import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.Files;
import java.nio.file.StandardCopyOption;

/**
 * 文化村庄存档：villages.yml（共享）+ village-players.yml（个人）。
 * 原子写（临时文件 + 原子替换）；损坏的文件绝不覆盖，并保留 .bad 副本。
 */
final class VillageStore {
    private final JiangHu plugin;
    private final VillageManager manager;
    private final File villagesFile;
    private final File playersFile;
    private boolean villagesBroken, playersBroken;
    private boolean dirty;
    private boolean saveScheduled;
    private int pendingTask = -1;
    private final Object ioLock = new Object();

    VillageStore(JiangHu plugin, VillageManager manager) {
        this.plugin = plugin;
        this.manager = manager;
        File df = plugin.getDataFolder();
        this.villagesFile = new File(df, "villages.yml");
        this.playersFile = new File(df, "village-players.yml");
    }

    boolean broken() {
        return villagesBroken || playersBroken;
    }

    YamlConfiguration loadVillages() {
        return read(villagesFile, true);
    }

    YamlConfiguration loadPlayers() {
        return read(playersFile, false);
    }

    private YamlConfiguration read(File file, boolean villages) {
        if (!file.exists()) return new YamlConfiguration();
        String text;
        try {
            text = Files.readString(file.toPath(), StandardCharsets.UTF_8);
        } catch (IOException ex) {
            markBroken(file, villages, "读取失败：" + ex.getMessage());
            return null;
        }
        try {
            YamlConfiguration y = new YamlConfiguration();
            y.loadFromString(text);
            if (!text.isBlank() && y.getKeys(false).isEmpty()) {
                // 顶层不是映射（例如被写成列表/标量），当作损坏处理
                throw new IllegalArgumentException("顶层不是映射");
            }
            return y;
        } catch (Exception ex) {
            markBroken(file, villages, ex.getMessage());
            return null;
        }
    }

    private void markBroken(File file, boolean villages, String why) {
        if (villages) villagesBroken = true;
        else playersBroken = true;
        plugin.getLogger().severe("文化村庄数据文件 " + file.getName() + " 损坏：" + why + "；已停止写入，请管理员检查");
        try {
            if (file.getParentFile() != null) file.getParentFile().mkdirs();
            Files.copy(file.toPath(), new File(file.getParentFile(), file.getName() + ".bad").toPath(), StandardCopyOption.REPLACE_EXISTING);
        } catch (IOException ignored) {
        }
    }

    /** 合并 5 tick 内的多次变更，只写一次盘 */
    void markDirty() {
        if (broken()) return;
        dirty = true;
        if (saveScheduled) return;
        if (!Bukkit.isPrimaryThread()) {
            if (plugin.runMain(this::markDirty)) return;
            saveNow();
            return;
        }
        saveScheduled = true;
        try {
            pendingTask = Bukkit.getScheduler().runTaskLater(plugin, this::flush, 5L).getTaskId();
        } catch (RuntimeException ex) {
            saveScheduled = false;
            saveNow();
        }
    }

    void flush() {
        saveScheduled = false;
        pendingTask = -1;
        if (!dirty) return;
        if (broken()) {
            dirty = false;
            return;
        }
        saveNow();
    }

    void saveNow() {
        if (!Bukkit.isPrimaryThread()) {
            if (plugin.runMain(this::saveNow)) return;
            plugin.getLogger().warning("文化村庄保存被跳过：不在主线程");
            return;
        }
        if (pendingTask != -1) {
            try {
                Bukkit.getScheduler().cancelTask(pendingTask);
            } catch (RuntimeException ignored) {
            }
            pendingTask = -1;
        }
        saveScheduled = false;
        synchronized (ioLock) {
            dirty = false;
            if (!villagesBroken) writeAtomic(villagesFile, manager.buildVillagesYaml());
            if (!playersBroken) writeAtomic(playersFile, manager.buildPlayersYaml());
        }
    }

    private void writeAtomic(File file, YamlConfiguration y) {
        File tmp = new File(file.getParentFile(), file.getName() + ".tmp");
        try {
            if (file.getParentFile() != null) file.getParentFile().mkdirs();
            Files.writeString(tmp.toPath(), y.saveToString(), StandardCharsets.UTF_8);
            try {
                Files.move(tmp.toPath(), file.toPath(), StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
            } catch (AtomicMoveNotSupportedException e) {
                Files.move(tmp.toPath(), file.toPath(), StandardCopyOption.REPLACE_EXISTING);
            }
        } catch (IOException ex) {
            tmp.delete();
            plugin.getLogger().warning("保存 " + file.getName() + " 失败：" + ex.getMessage());
        }
    }

    void shutdown() {
        if (pendingTask != -1) {
            try {
                Bukkit.getScheduler().cancelTask(pendingTask);
            } catch (RuntimeException ignored) {
            }
            pendingTask = -1;
        }
        saveScheduled = false;
        if (broken()) return;
        if (dirty || villagesFile.exists() || playersFile.exists()) saveNow();
    }
}
