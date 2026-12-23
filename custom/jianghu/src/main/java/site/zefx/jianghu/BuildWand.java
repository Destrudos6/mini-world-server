package site.zefx.jianghu;

import net.kyori.adventure.text.format.NamedTextColor;
import org.bukkit.GameMode;
import org.bukkit.Material;
import org.bukkit.Particle;
import org.bukkit.Sound;
import org.bukkit.World;
import org.bukkit.block.Block;
import org.bukkit.block.BlockFace;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Set;
import java.util.UUID;

/** 建筑魔杖：右键选两个斜对角方块面，用先点的那种方块铺满中间的面（一次最多 64 块） */
final class BuildWand {
    private static final int MAX = 64;
    private static final long PICK_TIMEOUT = 30_000;
    private static final Set<Material> BANNED = Set.of(
            Material.BEDROCK, Material.BARRIER, Material.COMMAND_BLOCK, Material.CHAIN_COMMAND_BLOCK,
            Material.REPEATING_COMMAND_BLOCK, Material.STRUCTURE_BLOCK, Material.STRUCTURE_VOID, Material.JIGSAW,
            Material.LIGHT, Material.SPAWNER, Material.TRIAL_SPAWNER, Material.VAULT, Material.END_PORTAL,
            Material.END_PORTAL_FRAME, Material.NETHER_PORTAL, Material.MOVING_PISTON, Material.TNT,
            Material.DRAGON_EGG, Material.REINFORCED_DEEPSLATE, Material.PETRIFIED_OAK_SLAB);

    private record Pending(World world, int x, int y, int z, Material mat, long time) {}

    private static final HashMap<UUID, Pending> PENDING = new HashMap<>();

    private BuildWand() {}

    /** 玩家退出时清掉选了一半的角 */
    static void clear(UUID u) {
        PENDING.remove(u);
    }

    static void clearAll() {
        PENDING.clear();
    }

    static void use(JiangHu plugin, Player p, Block clicked, BlockFace face) {
        long now = System.currentTimeMillis();
        Pending first = PENDING.remove(p.getUniqueId());
        if (first != null && now - first.time() <= PICK_TIMEOUT) {
            second(plugin, p, first, clicked, face);
            return;
        }
        first(plugin, p, clicked, face, now);
    }

    /** 第一次右键：记住落点和材质 */
    private static void first(JiangHu plugin, Player p, Block clicked, BlockFace face, long now) {
        Material mat = clicked.getType();
        if (!usable(mat)) {
            MoonItems.bar(p, "这个方块不能用魔杖铺", NamedTextColor.YELLOW);
            return;
        }
        World w = clicked.getWorld();
        int x = clicked.getX() + face.getModX();
        int y = clicked.getY() + face.getModY();
        int z = clicked.getZ() + face.getModZ();
        if (y < w.getMinHeight() || y >= w.getMaxHeight()) {
            MoonItems.bar(p, "这个位置超出世界范围", NamedTextColor.YELLOW);
            return;
        }
        if (p.getGameMode() != GameMode.CREATIVE && count(p, mat) <= 0) {
            MoonItems.bar(p, "背包里没有这种方块", NamedTextColor.YELLOW);
            return;
        }
        PENDING.put(p.getUniqueId(), new Pending(w, x, y, z, mat, now));
        w.spawnParticle(Particle.HAPPY_VILLAGER, x + 0.5, y + 0.5, z + 0.5, 8, 0.3, 0.3, 0.3, 0);
        MoonItems.bar(p, "已选第一个角，再右键另一个角", NamedTextColor.GREEN);
    }

    /** 第二次右键：两个落点决定中间的面，按固定顺序铺满 */
    private static void second(JiangHu plugin, Player p, Pending a, Block clicked, BlockFace face) {
        MoonItems mi = plugin.moonItems;
        World w = clicked.getWorld();
        if (!w.equals(a.world())) {
            MoonItems.bar(p, "两个角要在同一个世界", NamedTextColor.YELLOW);
            return;
        }
        int bx = clicked.getX() + face.getModX();
        int by = clicked.getY() + face.getModY();
        int bz = clicked.getZ() + face.getModZ();
        if (by < w.getMinHeight() || by >= w.getMaxHeight()) {
            MoonItems.bar(p, "这个位置超出世界范围", NamedTextColor.YELLOW);
            return;
        }
        if (a.x() == bx && a.y() == by && a.z() == bz) {
            MoonItems.bar(p, "两个角不能是同一个位置", NamedTextColor.YELLOW);
            return;
        }
        int diff = (a.x() != bx ? 1 : 0) + (a.y() != by ? 1 : 0) + (a.z() != bz ? 1 : 0);
        if (diff == 3) {
            MoonItems.bar(p, "两个角要在同一个平面上", NamedTextColor.YELLOW);
            return;
        }
        int x1 = Math.min(a.x(), bx), x2 = Math.max(a.x(), bx);
        int y1 = Math.min(a.y(), by), y2 = Math.max(a.y(), by);
        int z1 = Math.min(a.z(), bz), z2 = Math.max(a.z(), bz);
        int area = (x2 - x1 + 1) * (y2 - y1 + 1) * (z2 - z1 + 1);
        if (area > MAX) {
            MoonItems.bar(p, "这个面有 " + area + " 块，最多一次 " + MAX + " 块", NamedTextColor.YELLOW);
            return;
        }
        Material mat = a.mat();
        if (!usable(mat)) {
            MoonItems.bar(p, "这个方块不能用魔杖铺", NamedTextColor.YELLOW);
            return;
        }
        boolean creative = p.getGameMode() == GameMode.CREATIVE;
        int have = creative ? 0 : count(p, mat);
        if (!creative && have <= 0) {
            MoonItems.bar(p, "背包里没有这种方块", NamedTextColor.YELLOW);
            return;
        }
        if (!mi.cooldown(p, "build_wand", 0.5)) return;

        List<int[]> cells = new ArrayList<>();
        if (diff == 1) {
            if (a.x() != bx) {
                for (int x = x1; x <= x2; x++) cells.add(new int[]{x, a.y(), a.z()});
            } else if (a.y() != by) {
                for (int y = y1; y <= y2; y++) cells.add(new int[]{a.x(), y, a.z()});
            } else {
                for (int z = z1; z <= z2; z++) cells.add(new int[]{a.x(), a.y(), z});
            }
        } else if (a.y() == by) {
            // 水平面：外层 X，内层 Z
            for (int x = x1; x <= x2; x++)
                for (int z = z1; z <= z2; z++) cells.add(new int[]{x, a.y(), z});
        } else if (a.x() != bx) {
            // 垂直面：外层水平轴 X，内层 Y 从下往上
            for (int x = x1; x <= x2; x++)
                for (int y = y1; y <= y2; y++) cells.add(new int[]{x, y, a.z()});
        } else {
            // 垂直面：外层水平轴 Z，内层 Y 从下往上
            for (int z = z1; z <= z2; z++)
                for (int y = y1; y <= y2; y++) cells.add(new int[]{a.x(), y, z});
        }

        int placed = 0;
        for (int[] c : cells) {
            if (!creative && placed >= have) break;
            int x = c[0], y = c[1], z = c[2];
            if (y < w.getMinHeight() || y >= w.getMaxHeight()) continue;
            if (!w.isChunkLoaded(x >> 4, z >> 4)) continue;
            Block t = w.getBlockAt(x, y, z);
            if (!t.isEmpty() && !t.isLiquid()) continue;
            if (!mi.canPlace(p, t, clicked, mat)) continue;
            t.setBlockData(mat.createBlockData(), false);
            placed++;
        }
        if (placed == 0) {
            mi.resetCooldown(p, "build_wand");
            MoonItems.bar(p, "这个面没有能放的位置", NamedTextColor.YELLOW);
            return;
        }
        if (!creative) take(p, mat, placed);
        MoonItems.bar(p, "已放置 " + placed + " 块", NamedTextColor.GREEN);
        p.playSound(p.getLocation(), Sound.BLOCK_STONE_PLACE, 0.6f, 1.2f);
    }

    private static boolean usable(Material mat) {
        return mat.isBlock() && mat.isSolid() && !mat.hasGravity() && !BANNED.contains(mat);
    }

    private static int count(Player p, Material mat) {
        int n = 0;
        for (ItemStack it : p.getInventory().getStorageContents())
            if (it != null && it.getType() == mat) n += it.getAmount();
        return n;
    }

    /** 从主背包扣掉 n 个 Material 匹配的物品（逐格扣，不会扣到别的材质） */
    private static void take(Player p, Material mat, int n) {
        ItemStack[] c = p.getInventory().getStorageContents();
        for (int i = 0; i < c.length && n > 0; i++) {
            ItemStack it = c[i];
            if (it == null || it.getType() != mat) continue;
            int k = Math.min(n, it.getAmount());
            it.setAmount(it.getAmount() - k);
            n -= k;
            p.getInventory().setItem(i, it.getAmount() <= 0 ? null : it);
        }
    }
}
