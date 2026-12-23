package site.zefx.jianghu;

import com.google.gson.JsonObject;

import net.kyori.adventure.text.format.NamedTextColor;

import org.bukkit.Bukkit;
import org.bukkit.GameMode;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.World;
import org.bukkit.block.Block;
import org.bukkit.block.BlockFace;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.event.inventory.InventoryClickEvent;
import org.bukkit.event.inventory.InventoryDragEvent;
import org.bukkit.event.player.PlayerDropItemEvent;
import org.bukkit.event.player.PlayerSwapHandItemsEvent;
import org.bukkit.event.player.PlayerTeleportEvent;
import org.bukkit.inventory.ItemStack;
import org.bukkit.util.Vector;

import java.io.File;
import java.io.IOException;
import java.nio.file.Files;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;

/**
 * 跑酷地图编辑器：管理员在游戏里给草稿/导入地图设置起点、检查点、终点（快捷栏物品或命令），
 * 保存、取消导入、删除导入地图。编辑期间可临时飞行，退出时恢复原位置/模式/飞行和快捷栏 0–5 格。
 */
final class ParkourEditor implements Listener {
    private final ParkourManager pk;
    private final JiangHu plugin;
    private final Map<UUID, Edit> edits = new HashMap<>();

    private static final class Undo {
        int kind; // 0 起点，1 检查点，2 终点
        int[] prev;
        float prevYaw;
    }

    private static final class Edit {
        final String id;
        final boolean existing;
        final int[] origin;
        final int sx, sy, sz;
        String name, difficulty, sourceUrl, format, warning;
        Map<Character, String> palette;
        List<List<String>> layers;
        List<String> tags;
        String description;
        int timeLimit;
        int[] start, finish;
        List<int[]> checkpoints;
        float spawnYaw;
        ParkourManager.Origin savedOrigin;
        int savedSlot;
        final ItemStack[] savedInv = new ItemStack[6];
        final Deque<Undo> undo = new ArrayDeque<>();

        Edit(String id, boolean existing, int[] origin, int sx, int sy, int sz) {
            this.id = id;
            this.existing = existing;
            this.origin = origin;
            this.sx = sx;
            this.sy = sy;
            this.sz = sz;
        }
    }

    ParkourEditor(ParkourManager pk) {
        this.pk = pk;
        this.plugin = pk.plugin;
    }

    boolean isEditing(UUID u) {
        return edits.containsKey(u);
    }

    private static ItemStack[] hotbarItems(boolean existing) {
        return new ItemStack[]{
                MenuGui.item(Material.LIME_DYE, "设起点（右键脚下）", NamedTextColor.GREEN,
                        "站在要设起点的方块上，右键脚下", "会记下你现在的朝向作为出生朝向"),
                MenuGui.item(Material.YELLOW_DYE, "加检查点（右键脚下）", NamedTextColor.YELLOW,
                        "站在要设检查点的方块上，右键脚下", "按设置的先后顺序经过"),
                MenuGui.item(Material.ORANGE_DYE, "设终点（右键脚下）", NamedTextColor.GOLD,
                        "站在要设终点的方块上，右键脚下"),
                MenuGui.item(Material.BOOK, "撤销上一个", NamedTextColor.WHITE,
                        "撤销最近一次设起点 / 检查点 / 终点"),
                MenuGui.item(Material.EMERALD, "保存地图", NamedTextColor.GREEN,
                        "起点和终点都设好后点保存，立刻可玩"),
                MenuGui.item(Material.BARRIER, existing ? "取消编辑" : "取消导入", NamedTextColor.RED,
                        existing ? "结束编辑，地图保持原样" : "右键后还要在聊天栏确认一次",
                        existing ? "原图不会改动" : "会清除已放的方块并删除草稿")
        };
    }

    // ---------- 进入 / 退出编辑 ----------
    boolean startEdit(Player p, String id) {
        if (!AdminMode.active(p)) {
            JiangHu.msg(p, "&c这个操作只有管理员能用（先在菜单里开启管理模式）");
            return false;
        }
        if (id == null || id.isBlank()) {
            JiangHu.msg(p, "&e/parkour mapedit <草稿id 或 导入地图id>");
            return false;
        }
        String key = id.trim().toLowerCase(Locale.ROOT);
        ParkourImporter imp = pk.importer();
        ParkourImporter.Draft draft = imp.draft(key);
        ParkourMap map = draft == null ? pk.mapById(key) : null;
        if (draft == null && map == null) {
            JiangHu.msg(p, "&c找不到草稿或导入地图「" + id + "」");
            return false;
        }
        if (draft == null && !pk.isImportedMap(map.id)) {
            JiangHu.msg(p, "&c内置地图不能编辑或删除");
            return false;
        }
        String targetId = draft != null ? draft.id : map.id;
        for (var en : edits.entrySet()) {
            if (!en.getKey().equals(p.getUniqueId()) && en.getValue().id.equals(targetId)) {
                JiangHu.msg(p, "&c已经有管理员在编辑「" + targetId + "」，等对方完成或取消");
                return false;
            }
        }
        int[] o;
        World w;
        Edit e;
        if (draft != null) {
            w = pk.world();
            if (w == null) {
                JiangHu.msg(p, "&c跑酷世界创建失败，看服务器日志");
                return false;
            }
            o = pk.originOf(draft.id);
            if (o == null) {
                o = draft.origin != null ? draft.origin : pk.allocateOrigin(draft.id);
                pk.setOrigin(draft.id, o);
            }
            draft.origin = o;
            imp.ensureDraftPlaced(draft);
            e = new Edit(draft.id, false, o, draft.sx, draft.sy, draft.sz);
            e.name = draft.name;
            e.difficulty = draft.difficulty;
            e.sourceUrl = draft.sourceUrl;
            e.format = draft.format;
            e.warning = draft.warning;
            e.palette = draft.palette;
            e.layers = draft.layers;
            e.start = draft.start == null ? null : draft.start.clone();
            e.checkpoints = new ArrayList<>();
            for (int[] cp : draft.checkpoints) e.checkpoints.add(cp.clone());
            e.finish = draft.finish == null ? null : draft.finish.clone();
            e.spawnYaw = draft.spawnYaw;
            e.tags = List.of("导入");
            e.description = "外部导入" + (draft.format != null ? "（" + draft.format + "）" : "");
            e.timeLimit = 0;
        } else {
            o = pk.ensurePlaced(map);
            if (o == null) {
                JiangHu.msg(p, "&c跑酷世界创建失败，看服务器日志");
                return false;
            }
            w = pk.worldIfLoaded();
            if (w == null) w = pk.world();
            if (w == null) {
                JiangHu.msg(p, "&c跑酷世界创建失败，看服务器日志");
                return false;
            }
            int sx = map.layers.get(0).get(0).length(), sy = map.layers.size(), sz = map.layers.get(0).size();
            e = new Edit(map.id, true, o, sx, sy, sz);
            e.name = map.name;
            e.difficulty = map.difficulty;
            e.palette = map.palette;
            e.layers = map.layers;
            e.tags = new ArrayList<>(map.tags);
            e.description = map.description;
            e.timeLimit = map.timeLimit;
            e.start = map.start.clone();
            e.checkpoints = new ArrayList<>();
            for (int[] cp : map.checkpoints) e.checkpoints.add(cp.clone());
            e.finish = map.finish.clone();
            e.spawnYaw = map.spawnYaw;
        }
        if (edits.containsKey(p.getUniqueId())) endEditing(p, true, false, null);
        // 先把正在跑酷的管理员送回进跑酷前的位置，再记下编辑前位置；否则编辑完回不到跑酷前
        pk.leave(p, true);
        e.savedOrigin = new ParkourManager.Origin(p.getLocation(), p.getGameMode(), p.getAllowFlight(), p.isFlying());
        e.savedSlot = p.getInventory().getHeldItemSlot();
        for (int i = 0; i < 6; i++) {
            ItemStack it = p.getInventory().getItem(i);
            e.savedInv[i] = it == null ? null : it.clone();
        }
        edits.put(p.getUniqueId(), e);
        if (p.getGameMode() != GameMode.ADVENTURE) p.setGameMode(GameMode.ADVENTURE);
        Location dest = new Location(w, o[0] + e.sx / 2.0 + 0.5, o[1] + e.sy + 2.5, o[2] + e.sz / 2.0 + 0.5);
        if (!p.teleport(dest, PlayerTeleportEvent.TeleportCause.PLUGIN)) {
            edits.remove(p.getUniqueId());
            restore(p, e, false, false, "&c传送失败，请稍后再试");
            return false;
        }
        p.setAllowFlight(true);
        p.setFlying(true);
        p.setPlayerTime(6000, false);
        p.setFallDistance(0f);
        p.setVelocity(new Vector(0, 0, 0));
        ItemStack[] items = hotbarItems(e.existing);
        for (int i = 0; i < 6; i++) p.getInventory().setItem(i, items[i]);
        p.getInventory().setHeldItemSlot(0);
        JiangHu.msg(p, "&a已进入地图编辑：「" + e.name + "」(" + e.id + ")，大小 " + e.sx + "×" + e.sy + "×" + e.sz
                + "，局部坐标范围 x 0.." + (e.sx - 1) + "，y 0.." + (e.sy - 1) + "，z 0.." + (e.sz - 1));
        JiangHu.msg(p, "&7快捷栏：0 设起点、1 加检查点、2 设终点、3 撤销上一个、4 保存地图、5 "
                + (e.existing ? "取消编辑" : "取消导入") + "；也可站在方块上发 /parkour mapset start|cp|finish，/parkour mapsave 保存");
        JiangHu.msg(p, "&7当前：起点 " + (e.start == null ? "未设" : fmtLoc(e.start)) + "，检查点 " + e.checkpoints.size() + " 个，终点 "
                + (e.finish == null ? "未设" : fmtLoc(e.finish)));
        return true;
    }

    void endEditing(Player p, boolean teleport, boolean quitting, String msg) {
        Edit e = edits.remove(p.getUniqueId());
        if (e == null) return;
        restore(p, e, teleport, quitting, msg);
    }

    private void restore(Player p, Edit e, boolean teleport, boolean quitting, String msg) {
        for (int i = 0; i < 6; i++) {
            p.getInventory().setItem(i, e.savedInv[i] == null ? null : e.savedInv[i].clone());
        }
        p.getInventory().setHeldItemSlot(Math.max(0, Math.min(8, e.savedSlot)));
        ParkourManager.Origin so = e.savedOrigin;
        boolean moved = false;
        if (teleport && !quitting) {
            World dw = so == null || so.loc.getWorld() == null ? null : Bukkit.getWorld(so.loc.getWorld().getName());
            Location dest = dw != null ? so.loc.clone() : Bukkit.getWorlds().get(0).getSpawnLocation();
            p.teleport(dest, PlayerTeleportEvent.TeleportCause.PLUGIN);
            moved = true;
        }
        if (so != null) {
            GameMode mode = so.mode;
            if (pk.isParkour(p.getWorld()) && mode != GameMode.ADVENTURE) mode = GameMode.ADVENTURE;
            if (p.getGameMode() != mode) p.setGameMode(mode);
            if (so.fly) {
                p.setAllowFlight(true);
                if (so.flying) p.setFlying(true);
            } else {
                p.setAllowFlight(false);
                p.setFlying(false);
            }
        }
        p.resetPlayerTime();
        if (moved) {
            p.setFallDistance(0f);
            p.setVelocity(new Vector(0, 0, 0));
        }
        if (msg != null) JiangHu.msg(p, msg);
    }

    void teleportToEditSpot(Player p) {
        Edit e = edits.get(p.getUniqueId());
        if (e == null) return;
        World w = pk.worldIfLoaded();
        if (w == null) return;
        Location dest = new Location(w, e.origin[0] + e.sx / 2.0 + 0.5, e.origin[1] + e.sy + 2.5, e.origin[2] + e.sz / 2.0 + 0.5,
                p.getLocation().getYaw(), p.getLocation().getPitch());
        p.teleport(dest, PlayerTeleportEvent.TeleportCause.PLUGIN);
        p.setAllowFlight(true);
        p.setFlying(true);
        p.setPlayerTime(6000, false);
        p.setFallDistance(0f);
        p.setVelocity(new Vector(0, 0, 0));
        JiangHu.msg(p, "&7已传回地图上方");
    }

    void onQuit(Player p) {
        endEditing(p, false, true, null);
    }

    void shutdown() {
        for (UUID u : new ArrayList<>(edits.keySet())) {
            Player p = Bukkit.getPlayer(u);
            if (p != null) endEditing(p, true, false, "&7服务器关闭，已退出地图编辑");
            else edits.remove(u);
        }
    }

    // ---------- 快捷栏 / 命令 ----------
    void onRightClick(Player p) {
        Edit e = edits.get(p.getUniqueId());
        if (e == null) return;
        int slot = p.getInventory().getHeldItemSlot();
        switch (slot) {
            case 0 -> setMarker(p, "start");
            case 1 -> setMarker(p, "cp");
            case 2 -> setMarker(p, "finish");
            case 3 -> undo(p);
            case 4 -> save(p);
            case 5 -> {
                if (e.existing) endEditing(p, true, false, "&7已结束编辑，地图没有改动");
                else requestCancel(p);
            }
            default -> {
            }
        }
    }

    boolean setMarker(Player p, String kind) {
        Edit e = edits.get(p.getUniqueId());
        if (e == null) {
            JiangHu.msg(p, "&c你不在地图编辑模式，先发 /parkour mapedit <草稿id> 或在管理员菜单里点「开始设置起终点」");
            return false;
        }
        if (!pk.isParkour(p.getWorld())) {
            JiangHu.msg(p, "&c你不在跑酷世界里，先发 /parkour mapedit " + e.id + " 回到编辑位置");
            return false;
        }
        Location l = p.getLocation();
        int lx = l.getBlockX() - e.origin[0], ly = l.getBlockY() - e.origin[1], lz = l.getBlockZ() - e.origin[2];
        if (lx < 0 || lx >= e.sx || ly < 0 || ly >= e.sy || lz < 0 || lz >= e.sz) {
            JiangHu.msg(p, "&c你站的位置不在地图范围内（局部坐标 " + lx + "," + ly + "," + lz + "，应在 x 0.." + (e.sx - 1)
                    + "，y 0.." + (e.sy - 1) + "，z 0.." + (e.sz - 1) + "）");
            return false;
        }
        World w = p.getWorld();
        Block feet = w.getBlockAt(l.getBlockX(), l.getBlockY(), l.getBlockZ());
        Block below = feet.getRelative(BlockFace.DOWN);
        if (!below.getType().isSolid()) {
            JiangHu.msg(p, "&c脚下需要是实心方块（站到要设置的方块上面，右键脚下）");
            return false;
        }
        if (!feet.getType().isAir()) {
            JiangHu.msg(p, "&c你脚下这一格不是空气（不要卡在方块里）");
            return false;
        }
        if (ly + 1 < e.sy) {
            Block head = w.getBlockAt(l.getBlockX(), l.getBlockY() + 1, l.getBlockZ());
            if (!head.getType().isAir()) {
                JiangHu.msg(p, "&c你头顶这一格不是空气（需要站直、头顶留空）");
                return false;
            }
        }
        int[] local = {lx, ly, lz};
        String k = kind == null ? "" : kind.toLowerCase(Locale.ROOT);
        switch (k) {
            case "start", "起点" -> {
                Undo u = new Undo();
                u.kind = 0;
                u.prev = e.start == null ? null : e.start.clone();
                u.prevYaw = e.spawnYaw;
                e.undo.push(u);
                e.start = local;
                e.spawnYaw = normYaw(l.getYaw());
                syncDraft(e);
                JiangHu.msg(p, "&a起点已设在局部 " + fmtLoc(local) + "（朝向 " + Math.round(e.spawnYaw) + "°）");
            }
            case "cp", "checkpoint", "检查点" -> {
                Undo u = new Undo();
                u.kind = 1;
                e.undo.push(u);
                e.checkpoints.add(local);
                syncDraft(e);
                JiangHu.msg(p, "&a已加检查点 #" + e.checkpoints.size() + "：" + fmtLoc(local));
            }
            case "finish", "终点" -> {
                Undo u = new Undo();
                u.kind = 2;
                u.prev = e.finish == null ? null : e.finish.clone();
                e.undo.push(u);
                e.finish = local;
                syncDraft(e);
                JiangHu.msg(p, "&a终点已设在局部 " + fmtLoc(local));
            }
            default -> {
                JiangHu.msg(p, "&e用法：/parkour mapset start|cp|finish");
                return false;
            }
        }
        return true;
    }

    private void undo(Player p) {
        Edit e = edits.get(p.getUniqueId());
        if (e == null) return;
        Undo u = e.undo.poll();
        if (u == null) {
            JiangHu.msg(p, "&c没有可以撤销的操作");
            return;
        }
        switch (u.kind) {
            case 0 -> {
                e.start = u.prev;
                e.spawnYaw = u.prevYaw;
                JiangHu.msg(p, "&7已撤销起点" + (e.start == null ? "（现在起点未设）" : "，回到 " + fmtLoc(e.start)));
            }
            case 1 -> {
                if (!e.checkpoints.isEmpty()) e.checkpoints.remove(e.checkpoints.size() - 1);
                JiangHu.msg(p, "&7已撤销上一个检查点（还剩 " + e.checkpoints.size() + " 个）");
            }
            case 2 -> {
                e.finish = u.prev;
                JiangHu.msg(p, "&7已撤销终点" + (e.finish == null ? "（现在终点未设）" : "，回到 " + fmtLoc(e.finish)));
            }
            default -> {
            }
        }
        syncDraft(e);
    }

    private static float normYaw(float yaw) {
        float y = yaw % 360f;
        if (y >= 180f) y -= 360f;
        if (y < -180f) y += 360f;
        return y;
    }

    private static String fmtLoc(int[] p) {
        return "(" + p[0] + "," + p[1] + "," + p[2] + ")";
    }

    private void syncDraft(Edit e) {
        if (e.existing) return;
        ParkourImporter.Draft d = pk.importer().draft(e.id);
        if (d == null) return;
        d.start = e.start == null ? null : e.start.clone();
        d.checkpoints = new ArrayList<>();
        for (int[] cp : e.checkpoints) d.checkpoints.add(cp.clone());
        d.finish = e.finish == null ? null : e.finish.clone();
        d.spawnYaw = e.spawnYaw;
        try {
            pk.importer().saveDraft(d);
        } catch (IOException ex) {
            plugin.getLogger().warning("[跑酷导入] 保存草稿进度失败：" + ex.getMessage());
        }
    }

    boolean save(Player p) {
        Edit e = edits.get(p.getUniqueId());
        if (e == null) {
            JiangHu.msg(p, "&c你不在地图编辑模式");
            return false;
        }
        if (e.start == null || e.finish == null) {
            JiangHu.msg(p, "&c还没设好起点和终点（起点：" + (e.start == null ? "未设" : fmtLoc(e.start)) + "，终点："
                    + (e.finish == null ? "未设" : fmtLoc(e.finish)) + "），设好后再保存");
            return false;
        }
        List<String> tags;
        String desc;
        int limit;
        if (e.existing) {
            tags = e.tags == null ? new ArrayList<>() : new ArrayList<>(e.tags);
            desc = e.description == null ? "" : e.description;
            limit = e.timeLimit;
        } else {
            tags = List.of("导入");
            desc = "外部导入" + (e.format != null ? "（" + e.format + "）" : "");
            limit = 0;
        }
        JsonObject o = ParkourFormats.buildMapJson(e.id, e.name, e.difficulty, tags, desc, e.palette, e.layers, e.sx, e.sy, e.sz,
                e.start, e.checkpoints, e.finish, e.spawnYaw, limit);
        String pretty = ParkourFormats.PRETTY.toJson(o);
        ParkourMap m;
        try {
            m = ParkourMap.parse(pretty);
        } catch (Throwable t) {
            JiangHu.msg(p, "&c保存失败：" + (t.getMessage() == null ? "地图数据不对" : t.getMessage()));
            return false;
        }
        try {
            pk.importer().writeMapFile(e.id, pretty);
        } catch (IOException ex) {
            JiangHu.msg(p, "&c保存失败：写文件出错（" + ex.getMessage() + "）");
            return false;
        }
        if (e.existing) {
            pk.replaceImportedMap(m);
            pk.rebuildMarkersNow();
            endEditing(p, true, false, "&a已更新地图「" + m.name + "」的起终点，立刻生效");
            return true;
        }
        pk.registerImportedMap(m, pk.importer().mapFile(m.id));
        pk.markPlaced(m.id);
        pk.rebuildMarkersNow();
        pk.importer().removeDraft(e.id);
        pk.importer().markDraftSaved(e.id);
        for (Player other : new ArrayList<>(Bukkit.getOnlinePlayers())) {
            Edit oe = edits.get(other.getUniqueId());
            if (oe != null && oe.id.equals(m.id)) {
                endEditing(other, true, false, other == p ? null : "&a「" + m.name + "」已被保存为地图");
            }
        }
        if (edits.containsKey(p.getUniqueId())) endEditing(p, true, false, null);
        JiangHu.msg(p, "&a地图「" + m.name + "」(" + m.id + ") 已保存，立刻可以玩：/parkour play " + m.id + " solo");
        plugin.getLogger().info("[跑酷导入] 草稿 " + m.id + " 已保存为地图「" + m.name + "」");
        return true;
    }

    void requestCancel(Player p) {
        Edit e = edits.get(p.getUniqueId());
        if (e == null) {
            JiangHu.msg(p, "&c你不在地图编辑模式");
            return;
        }
        if (e.existing) {
            endEditing(p, true, false, "&7已结束编辑，地图没有改动");
            return;
        }
        plugin.askConfirm(p, "取消导入「" + e.name + "」并清除已放的方块", "parkour mapcancel confirm");
    }

    void commandCancel(Player p, boolean confirm) {
        if (!confirm) {
            requestCancel(p);
            return;
        }
        Edit e = edits.get(p.getUniqueId());
        if (e == null) {
            JiangHu.msg(p, "&7你现在没有在编辑地图（可能已经取消过了）");
            return;
        }
        if (e.existing) {
            endEditing(p, true, false, "&7已结束编辑，地图没有改动");
            return;
        }
        cancelDraft(p, e.id);
    }

    private World worldForEdit() {
        World w = pk.worldIfLoaded();
        if (w == null && !pk.importer().drafts().isEmpty()) w = pk.world();
        return w;
    }

    boolean cancelDraft(Player requester, String id) {
        ParkourImporter imp = pk.importer();
        ParkourImporter.Draft d = imp.draft(id);
        if (d == null) {
            JiangHu.msg(requester, "&e草稿「" + id + "」已经不存在了");
            return false;
        }
        for (var en : edits.entrySet()) {
            if (en.getValue().id.equals(d.id) && !en.getKey().equals(requester.getUniqueId())) {
                JiangHu.msg(requester, "&c有管理员正在编辑这张草稿，先让对方完成或取消");
                return false;
            }
        }
        int[] o = pk.originOf(d.id);
        if (o == null) o = d.origin;
        World w = pk.worldIfLoaded();
        if (o != null && w == null) w = worldForEdit();
        if (o != null && w != null) pk.clearBox(w, o, d.sx, d.sy, d.sz);
        pk.removeOrigin(d.id);
        imp.removeDraft(d.id);
        imp.markDraftCancelled(d.id);
        Edit re = edits.get(requester.getUniqueId());
        if (re != null && re.id.equals(d.id)) endEditing(requester, true, false, null);
        JiangHu.msg(requester, "&a已取消导入「" + d.name + "」，草稿方块和原点已清除");
        plugin.getLogger().info("[跑酷导入] 已取消草稿 " + d.id + "：「" + d.name + "」");
        return true;
    }

    boolean deleteImportedMap(CommandSender sender, String id) {
        if (!AdminMode.active(sender)) {
            JiangHu.msg(sender, "&c这个命令只有管理员能用（先在菜单里开启管理模式）");
            return false;
        }
        if (id == null || id.isBlank()) {
            JiangHu.msg(sender, "&e/parkour mapdelete <地图id>");
            return false;
        }
        ParkourMap m = pk.mapById(id.trim());
        if (m == null) {
            JiangHu.msg(sender, "&c找不到地图「" + id + "」");
            return false;
        }
        if (!pk.isImportedMap(m.id)) {
            JiangHu.msg(sender, "&c内置地图不能删除");
            return false;
        }
        if (pk.mapInUse(m.id)) {
            JiangHu.msg(sender, "&c有人正在玩这张地图（单人/练习/竞速），等他们结束再删");
            return false;
        }
        for (Edit e : edits.values()) {
            if (e.id.equals(m.id)) {
                JiangHu.msg(sender, "&c有管理员正在编辑这张地图，先结束编辑再删");
                return false;
            }
        }
        int sx = m.layers.get(0).get(0).length(), sy = m.layers.size(), sz = m.layers.get(0).size();
        int[] o = pk.originOf(m.id);
        // 先删文件：删文件失败就直接返回，世界方块和内存地图保持原样
        File f = pk.importedFile(m.id);
        if (f == null) f = pk.importer().mapFile(m.id);
        try {
            Files.deleteIfExists(f.toPath());
        } catch (IOException ex) {
            JiangHu.msg(sender, "&c删除地图文件失败：" + ex.getMessage());
            return false;
        }
        if (o != null) {
            World w = pk.worldIfLoaded();
            if (w == null) w = pk.world();
            if (w != null) pk.clearBox(w, o, sx, sy, sz);
        }
        pk.removeOrigin(m.id);
        pk.removeImportedMapMemory(m.id);
        pk.removeRecordsForMap(m.id);
        pk.rebuildMarkersNow();
        pk.importer().markMapDeleted(m.id);
        JiangHu.msg(sender, "&a已删除导入地图「" + m.name + "」(" + m.id + ")，方块、地图文件和成绩记录已清除");
        plugin.getLogger().info("[跑酷导入] 已删除导入地图 " + m.id + "：「" + m.name + "」");
        return true;
    }

    // ---------- 编辑期间的物品栏保护 ----------
    @EventHandler
    public void onClick(InventoryClickEvent e) {
        if (!(e.getWhoClicked() instanceof Player p)) return;
        if (!edits.containsKey(p.getUniqueId())) return;
        if (e.getView().getTopInventory().getHolder() instanceof MenuGui.Gui) return;
        e.setCancelled(true);
    }

    @EventHandler
    public void onDrag(InventoryDragEvent e) {
        if (!(e.getWhoClicked() instanceof Player p)) return;
        if (!edits.containsKey(p.getUniqueId())) return;
        if (e.getView().getTopInventory().getHolder() instanceof MenuGui.Gui) return;
        e.setCancelled(true);
    }

    @EventHandler
    public void onSwap(PlayerSwapHandItemsEvent e) {
        if (edits.containsKey(e.getPlayer().getUniqueId())) e.setCancelled(true);
    }

    @EventHandler
    public void onDrop(PlayerDropItemEvent e) {
        if (edits.containsKey(e.getPlayer().getUniqueId())) e.setCancelled(true);
    }
}
