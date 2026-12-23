package site.zefx.jianghu;

import org.bukkit.Material;
import org.bukkit.World;
import org.bukkit.block.Block;
import org.bukkit.block.data.Ageable;
import org.bukkit.block.data.Bisected;
import org.bukkit.block.data.BlockData;
import org.bukkit.block.data.Directional;
import org.bukkit.block.data.Levelled;
import org.bukkit.block.data.type.Farmland;
import org.bukkit.block.data.type.Slab;
import org.bukkit.block.data.type.Snow;
import org.bukkit.block.data.type.Stairs;
import org.bukkit.block.BlockFace;
import org.bukkit.block.data.Rotatable;

import java.util.Collections;
import java.util.EnumSet;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;

/**
 * 本地坐标画布：x,z ∈ [0,size-1]，y ∈ [1,maxHeight]（1 = 世界 ay+1）。
 * 生成阶段只记录「材料 + 朝向等少量状态」，不调用 createBlockData / Bukkit，
 * 这样纯 Java 的 lint 也能跑；真正落世界时才在 flush() 里转成 BlockData。
 */
final class VillageBuildKit {

    private static final Material AIR_MAT = Material.AIR;

    static final class Cell {
        final Material material;
        final BlockFace facing;
        final Boolean top;
        final Integer layers;

        Cell(Material material, BlockFace facing, Boolean top, Integer layers) {
            this.material = material;
            this.facing = facing;
            this.top = top;
            this.layers = layers;
        }

        BlockData toBlockData() {
            BlockData d = material.createBlockData();
            if (facing != null && d instanceof Directional dir) dir.setFacing(facing);
            if (top != null) {
                if (d instanceof Stairs st) st.setHalf(top ? Bisected.Half.TOP : Bisected.Half.BOTTOM);
                else if (d instanceof Slab sl) sl.setType(top ? Slab.Type.TOP : Slab.Type.BOTTOM);
                else if (d instanceof Bisected bi) bi.setHalf(top ? Bisected.Half.TOP : Bisected.Half.BOTTOM);
            }
            if (d instanceof Stairs st && st.getHalf() == null) st.setHalf(Bisected.Half.BOTTOM);
            if (d instanceof Farmland f) f.setMoisture(f.getMaximumMoisture());
            if (d instanceof Ageable a) a.setAge(a.getMaximumAge());
            if (d instanceof Levelled l && material == Material.WATER) l.setLevel(0);
            if (d instanceof Snow s) s.setLayers(layers == null ? 1 : Math.max(1, Math.min(s.getMaximumLayers(), layers)));
            return d;
        }
    }

    private static final Cell AIR_CELL = new Cell(AIR_MAT, null, null, null);

    final VillageBlueprints.Plot plot;
    final int size;
    final int maxHeight;
    private final Map<Long, Cell> cells = new HashMap<>();
    private int oob;

    VillageBuildKit(VillageBlueprints.Plot plot) {
        this.plot = plot;
        this.size = plot.size;
        this.maxHeight = plot.maxHeight;
    }

    private static long key(int x, int y, int z) {
        return ((long) y << 12) | ((long) z << 6) | (x & 63L);
    }

    static int keyX(long k) { return (int) (k & 63L); }
    static int keyZ(long k) { return (int) ((k >> 6) & 63L); }
    static int keyY(long k) { return (int) (k >> 12); }

    private boolean inBounds(int x, int y, int z) {
        return x >= 0 && x < size && z >= 0 && z < size && y >= 1 && y <= maxHeight;
    }

    void set(int x, int y, int z, Material m) {
        if (m == null) m = AIR_MAT;
        if (!inBounds(x, y, z)) {
            oob++;
            return;
        }
        if (m == AIR_MAT) cells.put(key(x, y, z), AIR_CELL);
        else cells.put(key(x, y, z), new Cell(m, null, null, null));
    }

    void set(int x, int y, int z, BlockData d) {
        if (d == null) {
            set(x, y, z, AIR_MAT);
            return;
        }
        if (!inBounds(x, y, z)) {
            oob++;
            return;
        }
        Material m = d.getMaterial();
        if (m == AIR_MAT) {
            cells.put(key(x, y, z), AIR_CELL);
            return;
        }
        BlockFace facing = d instanceof Directional dir ? dir.getFacing() : null;
        Boolean top = null;
        if (d instanceof Slab sl) top = sl.getType() == Slab.Type.TOP;
        else if (d instanceof Bisected bi) top = bi.getHalf() == Bisected.Half.TOP;
        Integer layers = d instanceof Snow s ? s.getLayers() : null;
        cells.put(key(x, y, z), new Cell(m, facing, top, layers));
    }

    /** 楼梯（默认下半）。 */
    void stairs(int x, int y, int z, Material stairs, BlockFace facing) {
        if (!inBounds(x, y, z)) {
            oob++;
            return;
        }
        cells.put(key(x, y, z), new Cell(stairs, facing, Boolean.FALSE, null));
    }

    void slab(int x, int y, int z, Material slab, boolean top) {
        if (!inBounds(x, y, z)) {
            oob++;
            return;
        }
        cells.put(key(x, y, z), new Cell(slab, null, top, null));
    }

    void snow(int x, int y, int z, int layers) {
        if (!inBounds(x, y, z)) {
            oob++;
            return;
        }
        cells.put(key(x, y, z), new Cell(Material.SNOW, null, null, layers));
    }

    Cell cell(int x, int y, int z) {
        return cells.get(key(x, y, z));
    }

    Material getMaterial(int x, int y, int z) {
        Cell c = cells.get(key(x, y, z));
        return c == null ? null : c.material;
    }

    /** 转换回 BlockData（需要服务端已启动）；lint 请用 materialSnapshot()/getMaterial()。 */
    BlockData get(int x, int y, int z) {
        Cell c = cells.get(key(x, y, z));
        return c == null ? null : c.toBlockData();
    }

    void box(int x1, int y1, int z1, int x2, int y2, int z2, Material m) {
        int ax = Math.min(x1, x2), bx = Math.max(x1, x2);
        int ay = Math.min(y1, y2), by = Math.max(y1, y2);
        int az = Math.min(z1, z2), bz = Math.max(z1, z2);
        for (int y = ay; y <= by; y++)
            for (int z = az; z <= bz; z++)
                for (int x = ax; x <= bx; x++) set(x, y, z, m);
    }

    void hollow(int x1, int y1, int z1, int x2, int y2, int z2, Material m) {
        int ax = Math.min(x1, x2), bx = Math.max(x1, x2);
        int ay = Math.min(y1, y2), by = Math.max(y1, y2);
        int az = Math.min(z1, z2), bz = Math.max(z1, z2);
        for (int y = ay; y <= by; y++)
            for (int z = az; z <= bz; z++)
                for (int x = ax; x <= bx; x++) {
                    if (x == ax || x == bx || y == ay || y == by || z == az || z == bz) set(x, y, z, m);
                }
    }

    void line(int x1, int y1, int z1, int x2, int y2, int z2, Material m) {
        int dx = x2 - x1, dy = y2 - y1, dz = z2 - z1;
        int steps = Math.max(Math.max(Math.abs(dx), Math.abs(dy)), Math.abs(dz));
        if (steps == 0) {
            set(x1, y1, z1, m);
            return;
        }
        for (int i = 0; i <= steps; i++) {
            double t = (double) i / steps;
            set((int) Math.round(x1 + dx * t), (int) Math.round(y1 + dy * t), (int) Math.round(z1 + dz * t), m);
        }
    }

    void pillar(int x, int z, int y1, int y2, Material m) {
        for (int y = Math.min(y1, y2); y <= Math.max(y1, y2); y++) set(x, y, z, m);
    }

    void walls(int x1, int z1, int x2, int z2, int y1, int y2, Material m, int doorX, int doorZ, Material door) {
        int ax = Math.min(x1, x2), bx = Math.max(x1, x2);
        int az = Math.min(z1, z2), bz = Math.max(z1, z2);
        int ay = Math.min(y1, y2), by = Math.max(y1, y2);
        for (int y = ay; y <= by; y++)
            for (int z = az; z <= bz; z++)
                for (int x = ax; x <= bx; x++) {
                    if (!(x == ax || x == bx || z == az || z == bz)) continue;
                    if (x == doorX && z == doorZ && y <= ay + 1) {
                        set(x, y, z, door == null ? m : door);
                    } else {
                        set(x, y, z, m);
                    }
                }
    }

    void ring(int cx, int cz, int y, double radius, Material m) {
        for (int z = 0; z < size; z++) {
            for (int x = 0; x < size; x++) {
                double d = Math.sqrt((x - cx) * (x - cx) + (z - cz) * (z - cz));
                if (Math.abs(d - radius) <= 0.5) set(x, y, z, m);
            }
        }
    }

    void disc(int cx, int cz, int y, double radius, Material m) {
        for (int z = 0; z < size; z++) {
            for (int x = 0; x < size; x++) {
                double d = Math.sqrt((x - cx) * (x - cx) + (z - cz) * (z - cz));
                if (d <= radius + 0.25) set(x, y, z, m);
            }
        }
    }

    void dome(int cx, int cz, int baseY, double radius, Material shell, Material cap, BlockData capData) {
        int r = (int) Math.ceil(radius);
        int yTop = Math.min(maxHeight, baseY + r + 1);
        for (int y = Math.max(1, baseY); y <= yTop; y++) {
            for (int z = 0; z < size; z++) {
                for (int x = 0; x < size; x++) {
                    double dx = x - cx, dz = z - cz, dy = y - baseY;
                    double d = Math.sqrt(dx * dx + dy * dy + dz * dz);
                    if (d > radius + 0.35 || d < radius - 1.05) continue;
                    boolean isCap = dy >= radius - 0.8;
                    if (isCap && capData != null) set(x, y, z, capData);
                    else if (isCap && cap != null) set(x, y, z, cap);
                    else set(x, y, z, shell);
                }
            }
        }
    }

    void gableRoof(int x1, int z1, int x2, int z2, int baseY, Material stairs, Material ridge) {
        int ax = Math.min(x1, x2), bx = Math.max(x1, x2);
        int az = Math.min(z1, z2), bz = Math.max(z1, z2);
        int dx = bx - ax, dz = bz - az;
        if (dx >= dz) {
            // 屋脊沿 x 轴，两侧朝北/朝南
            int layers = dz / 2 + 1;
            for (int i = 0; i < layers; i++) {
                int zN = az + i, zS = bz - i, y = baseY + i;
                if (zN > zS || y > maxHeight) break;
                for (int x = ax; x <= bx; x++) {
                    if (zN == zS) set(x, y, zN, ridge);
                    else {
                        stairs(x, y, zN, stairs, BlockFace.NORTH);
                        stairs(x, y, zS, stairs, BlockFace.SOUTH);
                    }
                }
            }
        } else {
            // 屋脊沿 z 轴，两侧朝西/朝东
            int layers = dx / 2 + 1;
            for (int i = 0; i < layers; i++) {
                int xW = ax + i, xE = bx - i, y = baseY + i;
                if (xW > xE || y > maxHeight) break;
                for (int z = az; z <= bz; z++) {
                    if (xW == xE) set(xW, y, z, ridge);
                    else {
                        stairs(xW, y, z, stairs, BlockFace.WEST);
                        stairs(xE, y, z, stairs, BlockFace.EAST);
                    }
                }
            }
        }
    }

    void clearFootprint() {
        cells.clear();
        for (int y = 1; y <= maxHeight; y++)
            for (int z = 0; z < size; z++)
                for (int x = 0; x < size; x++) cells.put(key(x, y, z), AIR_CELL);
    }

    Map<Long, BlockData> snapshot() {
        Map<Long, BlockData> out = new HashMap<>();
        for (Map.Entry<Long, Cell> e : cells.entrySet()) out.put(e.getKey(), e.getValue().toBlockData());
        return out;
    }

    Map<Long, Material> materialSnapshot() {
        Map<Long, Material> out = new HashMap<>();
        for (Map.Entry<Long, Cell> e : cells.entrySet()) out.put(e.getKey(), e.getValue().material);
        return out;
    }

    int count() {
        int n = 0;
        for (Cell c : cells.values()) if (c.material != AIR_MAT) n++;
        return n;
    }

    Set<Material> nonAirMaterials() {
        Set<Material> s = EnumSet.noneOf(Material.class);
        for (Cell c : cells.values()) if (c.material != AIR_MAT) s.add(c.material);
        return s;
    }

    boolean hasAny(Set<Material> mats) {
        for (Cell c : cells.values()) if (c.material != AIR_MAT && mats.contains(c.material)) return true;
        return false;
    }

    int oobCount() {
        return oob;
    }

    /** 一次性铺完（setBlockData(data,false)，不触发物理更新与事件）。 */
    void flush(World w, int ox, int oy, int oz) {
        for (Map.Entry<Long, Cell> e : cells.entrySet()) {
            long k = e.getKey();
            int x = keyX(k), z = keyZ(k), y = keyY(k);
            Cell c = e.getValue();
            BlockData d = c.material == AIR_MAT ? Material.AIR.createBlockData() : c.toBlockData();
            Block b = w.getBlockAt(ox + x, oy + y, oz + z);
            if (!b.getBlockData().equals(d)) b.setBlockData(d, false);
        }
    }
}
