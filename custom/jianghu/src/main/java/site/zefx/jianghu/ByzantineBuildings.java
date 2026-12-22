package site.zefx.jianghu;

import org.bukkit.Material;
import org.bukkit.block.BlockFace;

import java.util.List;

/** 拜占庭建筑：石柱民居、马赛克坊、柱廊市场、金穹圣殿。圆顶 + 砖瓦 + 金蓝马赛克 + 柱廊。 */
final class ByzantineBuildings implements VillageBlueprints.VillageBuilder {

    @Override
    public void build(VillageBlueprints.ProjectDef def, int stage, VillageBuildKit k) {
        switch (def.id) {
            case "column_house" -> columnHouse(stage, k);
            case "mosaic_workshop" -> mosaicWorkshop(stage, k);
            case "stoa_market" -> stoaMarket(stage, k);
            case "golden_dome" -> goldenDome(stage, k);
            default -> throw new IllegalArgumentException("未知拜占庭项目：" + def.id);
        }
    }

    @Override
    public List<VillageBlueprints.Landmark> landmarks(int projectIndex, int stage) {
        if (stage < 1 || stage > 3) throw new IllegalArgumentException("阶段只能是 1..3");
        return switch (projectIndex) {
            case 0 -> switch (stage) {
                case 1 -> List.of(
                        new VillageBlueprints.Landmark(2, 1, 2, Material.STONE_BRICKS),
                        new VillageBlueprints.Landmark(5, 1, 5, Material.COBBLESTONE),
                        new VillageBlueprints.Landmark(2, 2, 2, Material.SMOOTH_SANDSTONE));
                case 2 -> List.of(
                        new VillageBlueprints.Landmark(2, 4, 5, Material.STONE_BRICK_STAIRS),
                        new VillageBlueprints.Landmark(5, 2, 10, Material.STONE_BRICKS),
                        new VillageBlueprints.Landmark(2, 3, 5, Material.GLASS_PANE),
                        new VillageBlueprints.Landmark(3, 4, 2, Material.SANDSTONE),
                        new VillageBlueprints.Landmark(2, 2, 2, Material.SMOOTH_SANDSTONE));
                default -> List.of(
                        new VillageBlueprints.Landmark(6, 5, 4, Material.BRICKS),
                        new VillageBlueprints.Landmark(6, 5, 3, Material.BRICK_STAIRS),
                        new VillageBlueprints.Landmark(6, 8, 6, Material.ORANGE_TERRACOTTA),
                        new VillageBlueprints.Landmark(3, 5, 2, Material.BRICK_SLAB),
                        new VillageBlueprints.Landmark(2, 4, 5, Material.STONE_BRICK_STAIRS),
                        new VillageBlueprints.Landmark(2, 3, 5, Material.GLASS_PANE));
            };
            case 1 -> switch (stage) {
                case 1 -> List.of(
                        new VillageBlueprints.Landmark(5, 2, 10, Material.STONE_BRICKS),
                        new VillageBlueprints.Landmark(2, 2, 2, Material.SMOOTH_SANDSTONE));
                case 2 -> List.of(
                        new VillageBlueprints.Landmark(3, 5, 10, Material.SANDSTONE_STAIRS),
                        new VillageBlueprints.Landmark(6, 5, 6, Material.SMOOTH_SANDSTONE),
                        new VillageBlueprints.Landmark(6, 4, 11, Material.SANDSTONE_STAIRS),
                        new VillageBlueprints.Landmark(5, 2, 10, Material.STONE_BRICKS));
                default -> List.of(
                        new VillageBlueprints.Landmark(5, 7, 10, Material.LIGHT_BLUE_GLAZED_TERRACOTTA),
                        new VillageBlueprints.Landmark(6, 7, 10, Material.YELLOW_GLAZED_TERRACOTTA),
                        new VillageBlueprints.Landmark(6, 8, 10, Material.BLUE_TERRACOTTA),
                        new VillageBlueprints.Landmark(4, 7, 10, Material.GOLD_BLOCK),
                        new VillageBlueprints.Landmark(3, 3, 11, Material.LANTERN),
                        new VillageBlueprints.Landmark(3, 5, 10, Material.SANDSTONE_STAIRS));
            };
            case 2 -> switch (stage) {
                case 1 -> List.of(
                        new VillageBlueprints.Landmark(2, 1, 3, Material.SANDSTONE),
                        new VillageBlueprints.Landmark(2, 2, 3, Material.SMOOTH_SANDSTONE),
                        new VillageBlueprints.Landmark(4, 1, 3, Material.STONE_BRICKS));
                case 2 -> List.of(
                        new VillageBlueprints.Landmark(1, 5, 5, Material.SANDSTONE_STAIRS),
                        new VillageBlueprints.Landmark(6, 5, 5, Material.SMOOTH_SANDSTONE_SLAB),
                        new VillageBlueprints.Landmark(4, 4, 3, Material.SANDSTONE_STAIRS),
                        new VillageBlueprints.Landmark(4, 1, 3, Material.STONE_BRICKS));
                default -> List.of(
                        new VillageBlueprints.Landmark(1, 1, 1, Material.STONE_BRICKS),
                        new VillageBlueprints.Landmark(5, 1, 5, Material.SMOOTH_STONE),
                        new VillageBlueprints.Landmark(3, 4, 6, Material.ORANGE_WOOL),
                        new VillageBlueprints.Landmark(4, 2, 6, Material.BARREL),
                        new VillageBlueprints.Landmark(3, 4, 5, Material.LANTERN),
                        new VillageBlueprints.Landmark(1, 5, 5, Material.SANDSTONE_STAIRS));
            };
            case 3 -> switch (stage) {
                case 1 -> List.of(
                        new VillageBlueprints.Landmark(1, 1, 1, Material.STONE_BRICKS),
                        new VillageBlueprints.Landmark(8, 1, 8, Material.SMOOTH_SANDSTONE),
                        new VillageBlueprints.Landmark(3, 2, 3, Material.SMOOTH_SANDSTONE),
                        new VillageBlueprints.Landmark(3, 6, 3, Material.SANDSTONE_STAIRS));
                case 2 -> List.of(
                        new VillageBlueprints.Landmark(7, 7, 4, Material.BRICKS),
                        new VillageBlueprints.Landmark(8, 7, 4, Material.BRICK_STAIRS),
                        new VillageBlueprints.Landmark(8, 11, 8, Material.GOLD_BLOCK),
                        new VillageBlueprints.Landmark(4, 7, 4, Material.GOLD_BLOCK));
                default -> List.of(
                        new VillageBlueprints.Landmark(8, 11, 8, Material.GOLD_BLOCK),
                        new VillageBlueprints.Landmark(8, 7, 4, Material.BRICK_STAIRS),
                        new VillageBlueprints.Landmark(3, 7, 3, Material.LIGHT_BLUE_GLAZED_TERRACOTTA),
                        new VillageBlueprints.Landmark(4, 7, 3, Material.YELLOW_GLAZED_TERRACOTTA),
                        new VillageBlueprints.Landmark(5, 5, 3, Material.LANTERN),
                        new VillageBlueprints.Landmark(7, 7, 4, Material.BRICKS));
            };
            default -> throw new IllegalArgumentException("项目序号超出范围：" + projectIndex);
        };
    }

    private static BlockFace outward(int x, int z, int min, int max) {
        if (z == min) return BlockFace.NORTH;
        if (z == max) return BlockFace.SOUTH;
        if (x == min) return BlockFace.WEST;
        return BlockFace.EAST;
    }

    // ---------- 石柱民居（WEST） ----------
    private void columnHouse(int stage, VillageBuildKit k) {
        // 阶段 1：石基 + 四角平滑砂岩柱
        for (int z = 2; z <= 10; z++)
            for (int x = 2; x <= 10; x++) {
                boolean edge = x == 2 || x == 10 || z == 2 || z == 10;
                k.set(x, 1, z, edge ? Material.STONE_BRICKS : Material.COBBLESTONE);
            }
        for (int[] c : new int[][]{{2, 2}, {10, 2}, {2, 10}, {10, 10}})
            k.pillar(c[0], c[1], 2, 4, Material.SMOOTH_SANDSTONE);
        if (stage == 1) return;

        // 阶段 2：厚石墙 + 圆拱门窗
        for (int y = 2; y <= 4; y++) {
            for (int z = 2; z <= 10; z++) {
                for (int x = 2; x <= 10; x++) {
                    if (!(x == 2 || x == 10 || z == 2 || z == 10)) continue;
                    boolean corner = (x == 2 || x == 10) && (z == 2 || z == 10);
                    if (corner) k.set(x, y, z, Material.SMOOTH_SANDSTONE);
                    else if (y == 4) k.set(x, y, z, Material.SANDSTONE);
                    else k.set(x, y, z, Material.STONE_BRICKS);
                }
            }
        }
        for (int[] p : new int[][]{{2, 3, 5}, {2, 3, 7}, {10, 3, 5}, {10, 3, 7}, {4, 3, 2}, {8, 3, 2}})
            k.set(p[0], p[1], p[2], Material.GLASS_PANE);
        for (int[] p : new int[][]{{2, 4, 5}, {2, 4, 7}, {10, 4, 5}, {10, 4, 7}, {4, 4, 2}, {8, 4, 2},
                {5, 4, 10}, {7, 4, 10}})
            k.stairs(p[0], p[1], p[2], Material.STONE_BRICK_STAIRS, outward(p[0], p[2], 2, 10));
        k.set(6, 2, 10, Material.AIR);
        k.set(6, 3, 10, Material.AIR);
        if (stage == 2) return;

        // 阶段 3：砖砌小圆顶 + 砖半砖檐口 + 砖楼梯棱肋 + 橙陶瓦
        k.dome(6, 6, 5, 3.0, Material.BRICKS, Material.ORANGE_TERRACOTTA, null);
        for (int z = 2; z <= 10; z++) {
            for (int x = 2; x <= 10; x++) {
                if (x == 2 || x == 10 || z == 2 || z == 10) {
                    boolean corner = (x == 2 || x == 10) && (z == 2 || z == 10);
                    if (corner) k.set(x, 5, z, Material.ORANGE_TERRACOTTA);
                    else k.slab(x, 5, z, Material.BRICK_SLAB, false);
                }
            }
        }
        k.stairs(6, 5, 3, Material.BRICK_STAIRS, BlockFace.NORTH);
        k.stairs(6, 5, 9, Material.BRICK_STAIRS, BlockFace.SOUTH);
        k.stairs(3, 5, 6, Material.BRICK_STAIRS, BlockFace.WEST);
        k.stairs(9, 5, 6, Material.BRICK_STAIRS, BlockFace.EAST);
    }

    // ---------- 马赛克坊（EAST） ----------
    private void mosaicWorkshop(int stage, VillageBuildKit k) {
        // 阶段 1：石墙方屋
        for (int z = 2; z <= 10; z++)
            for (int x = 2; x <= 10; x++) {
                boolean edge = x == 2 || x == 10 || z == 2 || z == 10;
                k.set(x, 1, z, edge ? Material.STONE_BRICKS : Material.SMOOTH_SANDSTONE);
            }
        for (int y = 2; y <= 4; y++) {
            for (int z = 2; z <= 10; z++) {
                for (int x = 2; x <= 10; x++) {
                    if (!(x == 2 || x == 10 || z == 2 || z == 10)) continue;
                    boolean corner = (x == 2 || x == 10) && (z == 2 || z == 10);
                    k.set(x, y, z, corner ? Material.SMOOTH_SANDSTONE : Material.STONE_BRICKS);
                }
            }
        }
        k.set(6, 2, 10, Material.AIR);
        k.set(6, 3, 10, Material.AIR);
        if (stage == 1) return;

        // 阶段 2：前廊柱 + 拱券棚 + 平顶
        for (int x : new int[]{2, 4, 8, 10}) k.pillar(x, 11, 1, 3, Material.SMOOTH_SANDSTONE);
        for (int x = 2; x <= 10; x++) k.stairs(x, 4, 11, Material.SANDSTONE_STAIRS, BlockFace.SOUTH);
        for (int z = 2; z <= 10; z++) {
            for (int x = 2; x <= 10; x++) {
                if (x == 2 || x == 10 || z == 2 || z == 10)
                    k.stairs(x, 5, z, Material.SANDSTONE_STAIRS, outward(x, z, 2, 10));
                else k.set(x, 5, z, Material.SMOOTH_SANDSTONE);
            }
        }
        if (stage == 2) return;

        // 阶段 3：环屋马赛克带 + 正面金蓝镶嵌山墙 + 檐下灯笼
        for (int z = 2; z <= 10; z++) {
            for (int x = 2; x <= 10; x++) {
                if (!(x == 2 || x == 10 || z == 2 || z == 10)) continue;
                int m = Math.floorMod(x + z, 4);
                k.set(x, 6, z, switch (m) {
                    case 0 -> Material.LIGHT_BLUE_GLAZED_TERRACOTTA;
                    case 1 -> Material.YELLOW_GLAZED_TERRACOTTA;
                    case 2 -> Material.BLUE_TERRACOTTA;
                    default -> Material.GOLD_BLOCK;
                });
            }
        }
        int[][] panel = {
                {4, 7, 10, 1}, {5, 7, 10, 0}, {6, 7, 10, 2}, {7, 7, 10, 0}, {8, 7, 10, 1},
                {4, 8, 10, 0}, {5, 8, 10, 2}, {6, 8, 10, 3}, {7, 8, 10, 2}, {8, 8, 10, 0},
                {4, 9, 10, 1}, {5, 9, 10, 0}, {6, 9, 10, 1}, {7, 9, 10, 0}, {8, 9, 10, 1},
        };
        for (int[] p : panel) {
            Material m = switch (p[3]) {
                case 0 -> Material.LIGHT_BLUE_GLAZED_TERRACOTTA;
                case 1 -> Material.GOLD_BLOCK;
                case 2 -> Material.YELLOW_GLAZED_TERRACOTTA;
                default -> Material.BLUE_TERRACOTTA;
            };
            k.set(p[0], p[1], p[2], m);
        }
        for (int[] p : new int[][]{{3, 3, 11}, {5, 3, 11}, {7, 3, 11}, {9, 3, 11}, {2, 3, 1}, {10, 3, 1}})
            k.set(p[0], p[1], p[2], Material.LANTERN);
    }

    // ---------- 柱廊市场（SOUTH） ----------
    private void stoaMarket(int stage, VillageBuildKit k) {
        // 阶段 1：两排石柱（砂岩基座 + 平滑砂岩柱身 + 石砖柱脚）
        for (int[] row : new int[][]{{3}, {9}}) {
            int z = row[0];
            for (int x = 2; x <= 10; x++) k.set(x, 1, z, Material.STONE_BRICKS);
            for (int x : new int[]{2, 6, 10}) {
                k.set(x, 1, z, Material.SANDSTONE);
                k.pillar(x, z, 2, 4, Material.SMOOTH_SANDSTONE);
            }
        }
        if (stage == 1) return;

        // 阶段 2：柱间拱券 + 挑檐棚顶
        for (int z : new int[]{3, 9}) {
            for (int x : new int[]{3, 4, 5, 7, 8, 9})
                k.stairs(x, 4, z, Material.SANDSTONE_STAIRS, z == 3 ? BlockFace.NORTH : BlockFace.SOUTH);
        }
        for (int z = 2; z <= 10; z++) {
            for (int x = 1; x <= 11; x++) {
                if (x == 1 || x == 11 || z == 2 || z == 10)
                    k.stairs(x, 5, z, Material.SANDSTONE_STAIRS, outward(x, z, 1, 11));
                else k.slab(x, 5, z, Material.SMOOTH_SANDSTONE_SLAB, false);
            }
        }
        if (stage == 2) return;

        // 阶段 3：石板地 + 橙布摊棚 + 木桶 + 吊灯
        for (int z = 1; z <= 11; z++) {
            for (int x = 1; x <= 11; x++) {
                Material cur = k.getMaterial(x, 1, z);
                if (cur != null && cur != Material.AIR) continue;
                boolean edge = x == 1 || x == 11 || z == 1 || z == 11;
                k.set(x, 1, z, edge ? Material.STONE_BRICKS : Material.SMOOTH_STONE);
            }
        }
        for (int z : new int[]{6, 7})
            for (int x : new int[]{3, 4, 5, 7, 8, 9}) k.set(x, 4, z, Material.ORANGE_WOOL);
        for (int[] p : new int[][]{{4, 2, 6}, {8, 2, 6}, {4, 2, 7}, {8, 2, 7}})
            k.set(p[0], p[1], p[2], Material.BARREL);
        for (int[] p : new int[][]{{3, 4, 5}, {6, 4, 5}, {9, 4, 5}, {3, 4, 8}, {6, 4, 8}, {9, 4, 8}})
            k.set(p[0], p[1], p[2], Material.LANTERN);
    }

    // ---------- 金穹圣殿（NORTH 奇观） ----------
    private void goldenDome(int stage, VillageBuildKit k) {
        // 阶段 1：15×15 石基 + 八根平滑砂岩柱 + 楼梯环廊
        for (int z = 1; z <= 15; z++)
            for (int x = 1; x <= 15; x++) {
                boolean edge = x == 1 || x == 15 || z == 1 || z == 15;
                k.set(x, 1, z, edge ? Material.STONE_BRICKS : Material.SMOOTH_SANDSTONE);
            }
        for (int[] p : new int[][]{{3, 3}, {8, 3}, {13, 3}, {3, 8}, {13, 8}, {3, 13}, {8, 13}, {13, 13}})
            k.pillar(p[0], p[1], 2, 5, Material.SMOOTH_SANDSTONE);
        for (int z = 3; z <= 13; z++)
            for (int x = 3; x <= 13; x++)
                if (x == 3 || x == 13 || z == 3 || z == 13)
                    k.stairs(x, 6, z, Material.SANDSTONE_STAIRS, outward(x, z, 3, 13));
        if (stage == 1) return;

        // 阶段 2：中央大圆顶（砖砌 + 金顶）+ 砖楼梯棱肋 + 四角金饰
        k.dome(8, 8, 7, 4.5, Material.BRICKS, Material.GOLD_BLOCK, null);
        for (int[] p : new int[][]{{8, 7, 4}, {12, 7, 8}, {8, 7, 12}, {4, 7, 8},
                {5, 7, 5}, {11, 7, 5}, {5, 7, 11}, {11, 7, 11}}) {
            BlockFace f = p[0] == 8 && p[2] < 8 ? BlockFace.NORTH
                    : p[0] == 8 && p[2] > 8 ? BlockFace.SOUTH
                    : p[2] == 8 && p[0] < 8 ? BlockFace.WEST
                    : p[2] == 8 ? BlockFace.EAST
                    : p[0] < 8 && p[2] < 8 ? BlockFace.NORTH
                    : p[0] > 8 && p[2] < 8 ? BlockFace.NORTH
                    : p[0] < 8 ? BlockFace.SOUTH : BlockFace.SOUTH;
            k.stairs(p[0], p[1], p[2], Material.BRICK_STAIRS, f);
        }
        for (int[] p : new int[][]{{4, 7, 4}, {12, 7, 4}, {4, 7, 12}, {12, 7, 12}})
            k.set(p[0], p[1], p[2], Material.GOLD_BLOCK);
        if (stage == 2) return;

        // 阶段 3：两侧小穹顶（砖楼梯顶）+ 内环蓝金马赛克带 + 廊下灯笼
        for (int z = 3; z <= 13; z++)
            for (int x = 3; x <= 13; x++)
                if (x == 3 || x == 13 || z == 3 || z == 13)
                    k.set(x, 7, z, (x + z) % 2 == 0
                            ? Material.LIGHT_BLUE_GLAZED_TERRACOTTA : Material.YELLOW_GLAZED_TERRACOTTA);
        k.dome(3, 8, 7, 2.0, Material.BRICKS, Material.BRICK_STAIRS, null);
        k.dome(13, 8, 7, 2.0, Material.BRICKS, Material.BRICK_STAIRS, null);
        for (int[] p : new int[][]{{5, 5, 3}, {11, 5, 3}, {5, 5, 13}, {11, 5, 13},
                {3, 5, 6}, {3, 5, 10}, {13, 5, 6}, {13, 5, 10}})
            k.set(p[0], p[1], p[2], Material.LANTERN);
    }
}
