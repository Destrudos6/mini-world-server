package site.zefx.jianghu;

import org.bukkit.Material;
import org.bukkit.block.BlockFace;

import java.util.List;

/** 玛雅建筑：石砌民居、石雕广场、可可晒场、阶梯金字塔。层叠石台 + 赭红门框 + 木棚 + 金饰。 */
final class MayaBuildings implements VillageBlueprints.VillageBuilder {

    @Override
    public void build(VillageBlueprints.ProjectDef def, int stage, VillageBuildKit k) {
        switch (def.id) {
            case "stone_house" -> stoneHouse(stage, k);
            case "carving_plaza" -> carvingPlaza(stage, k);
            case "cocoa_yard" -> cocoaYard(stage, k);
            case "pyramid" -> pyramid(stage, k);
            default -> throw new IllegalArgumentException("未知玛雅项目：" + def.id);
        }
    }

    @Override
    public List<VillageBlueprints.Landmark> landmarks(int projectIndex, int stage) {
        if (stage < 1 || stage > 3) throw new IllegalArgumentException("阶段只能是 1..3");
        return switch (projectIndex) {
            case 0 -> switch (stage) {
                case 1 -> List.of(
                        new VillageBlueprints.Landmark(1, 1, 1, Material.COBBLESTONE),
                        new VillageBlueprints.Landmark(5, 1, 5, Material.STONE_BRICKS),
                        new VillageBlueprints.Landmark(3, 2, 3, Material.SMOOTH_STONE));
                case 2 -> List.of(
                        new VillageBlueprints.Landmark(4, 2, 3, Material.STONE_BRICKS),
                        new VillageBlueprints.Landmark(3, 2, 3, Material.MOSSY_STONE_BRICKS),
                        new VillageBlueprints.Landmark(3, 4, 3, Material.STONE_BRICK_STAIRS),
                        new VillageBlueprints.Landmark(6, 2, 6, Material.SMOOTH_STONE));
                default -> List.of(
                        new VillageBlueprints.Landmark(6, 4, 9, Material.CHISELED_STONE_BRICKS),
                        new VillageBlueprints.Landmark(5, 2, 9, Material.RED_TERRACOTTA),
                        new VillageBlueprints.Landmark(5, 6, 6, Material.OAK_PLANKS),
                        new VillageBlueprints.Landmark(2, 2, 2, Material.TORCH),
                        new VillageBlueprints.Landmark(3, 5, 5, Material.YELLOW_TERRACOTTA));
            };
            case 1 -> switch (stage) {
                case 1 -> List.of(
                        new VillageBlueprints.Landmark(2, 1, 2, Material.STONE_BRICKS),
                        new VillageBlueprints.Landmark(3, 1, 2, Material.COBBLESTONE));
                case 2 -> List.of(
                        new VillageBlueprints.Landmark(6, 4, 6, Material.CHISELED_STONE_BRICKS),
                        new VillageBlueprints.Landmark(4, 2, 4, Material.MOSSY_STONE_BRICKS),
                        new VillageBlueprints.Landmark(6, 3, 5, Material.STONE_BRICKS),
                        new VillageBlueprints.Landmark(6, 8, 6, Material.STONE_BRICK_SLAB));
                default -> List.of(
                        new VillageBlueprints.Landmark(6, 4, 6, Material.CHISELED_STONE_BRICKS),
                        new VillageBlueprints.Landmark(3, 2, 6, Material.STONE_BRICK_STAIRS),
                        new VillageBlueprints.Landmark(3, 2, 3, Material.CRACKED_STONE_BRICKS),
                        new VillageBlueprints.Landmark(4, 2, 4, Material.MOSSY_STONE_BRICKS),
                        new VillageBlueprints.Landmark(2, 2, 2, Material.TORCH));
            };
            case 2 -> switch (stage) {
                case 1 -> List.of(
                        new VillageBlueprints.Landmark(2, 1, 3, Material.STRIPPED_OAK_LOG),
                        new VillageBlueprints.Landmark(3, 2, 3, Material.OAK_PLANKS),
                        new VillageBlueprints.Landmark(4, 3, 3, Material.OAK_FENCE));
                case 2 -> List.of(
                        new VillageBlueprints.Landmark(2, 1, 9, Material.STONE_BRICKS),
                        new VillageBlueprints.Landmark(7, 1, 9, Material.BRICKS),
                        new VillageBlueprints.Landmark(3, 1, 5, Material.OAK_SLAB),
                        new VillageBlueprints.Landmark(2, 1, 2, Material.BROWN_WOOL),
                        new VillageBlueprints.Landmark(3, 1, 10, Material.WATER));
                default -> List.of(
                        new VillageBlueprints.Landmark(3, 4, 9, Material.STONE_BRICK_STAIRS),
                        new VillageBlueprints.Landmark(6, 1, 10, Material.BARREL),
                        new VillageBlueprints.Landmark(2, 1, 7, Material.OAK_PLANKS),
                        new VillageBlueprints.Landmark(2, 1, 2, Material.BROWN_WOOL),
                        new VillageBlueprints.Landmark(4, 4, 3, Material.TORCH),
                        new VillageBlueprints.Landmark(2, 2, 9, Material.STONE_BRICKS));
            };
            case 3 -> switch (stage) {
                case 1 -> List.of(
                        new VillageBlueprints.Landmark(1, 1, 1, Material.COBBLESTONE),
                        new VillageBlueprints.Landmark(8, 1, 8, Material.STONE_BRICKS),
                        new VillageBlueprints.Landmark(8, 2, 14, Material.STONE_BRICK_STAIRS));
                case 2 -> List.of(
                        new VillageBlueprints.Landmark(4, 4, 4, Material.CHISELED_STONE_BRICKS),
                        new VillageBlueprints.Landmark(5, 5, 5, Material.MOSSY_STONE_BRICKS),
                        new VillageBlueprints.Landmark(8, 5, 11, Material.STONE_BRICK_STAIRS),
                        new VillageBlueprints.Landmark(8, 6, 8, Material.STONE_BRICKS));
                default -> List.of(
                        new VillageBlueprints.Landmark(8, 12, 8, Material.GOLD_BLOCK),
                        new VillageBlueprints.Landmark(8, 7, 9, Material.STONE_BRICK_STAIRS),
                        new VillageBlueprints.Landmark(7, 8, 7, Material.CHISELED_STONE_BRICKS),
                        new VillageBlueprints.Landmark(8, 10, 8, Material.STONE_BRICK_SLAB),
                        new VillageBlueprints.Landmark(5, 5, 5, Material.MOSSY_STONE_BRICKS),
                        new VillageBlueprints.Landmark(1, 2, 1, Material.TORCH));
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

    private static BlockFace outwardRect(int x, int z, int xMin, int xMax, int zMin, int zMax) {
        if (z == zMin) return BlockFace.NORTH;
        if (z == zMax) return BlockFace.SOUTH;
        if (x == xMin) return BlockFace.WEST;
        return BlockFace.EAST;
    }

    // ---------- 石砌民居（WEST） ----------
    private void stoneHouse(int stage, VillageBuildKit k) {
        // 阶段 1：石基平台（11×11 外圈圆石 + 9×9 石砖 + 内台平滑石）
        for (int z = 1; z <= 11; z++) {
            for (int x = 1; x <= 11; x++) {
                boolean edge = x == 1 || x == 11 || z == 1 || z == 11;
                k.set(x, 1, z, edge ? Material.COBBLESTONE : Material.STONE_BRICKS);
            }
        }
        for (int z = 3; z <= 9; z++)
            for (int x = 3; x <= 9; x++) k.set(x, 2, z, Material.SMOOTH_STONE);
        if (stage == 1) return;

        // 阶段 2：石墙门洞（苔石点缀 + 楼梯檐口）
        for (int z = 3; z <= 9; z++) {
            for (int x = 3; x <= 9; x++) {
                if (!(x == 3 || x == 9 || z == 3 || z == 9)) continue;
                k.set(x, 2, z, Material.STONE_BRICKS);
                k.set(x, 3, z, Material.STONE_BRICKS);
            }
        }
        for (int z = 3; z <= 9; z++) {
            for (int x = 3; x <= 9; x++) {
                if (!(x == 3 || x == 9 || z == 3 || z == 9)) continue;
                boolean corner = (x == 3 || x == 9) && (z == 3 || z == 9);
                boolean mossy = corner || (x + z) % 3 == 0;
                if (mossy) {
                    k.set(x, 2, z, Material.MOSSY_STONE_BRICKS);
                    k.set(x, 3, z, Material.MOSSY_STONE_BRICKS);
                }
                k.stairs(x, 4, z, Material.STONE_BRICK_STAIRS, outward(x, z, 3, 9));
            }
        }
        k.set(6, 2, 9, Material.AIR);
        k.set(6, 3, 9, Material.AIR);
        if (stage == 2) return;

        // 阶段 3：赭红门框 + 雕花门楣 + 黄陶瓦腰线 + 木板坡顶 + 火把
        k.set(5, 2, 9, Material.RED_TERRACOTTA);
        k.set(5, 3, 9, Material.RED_TERRACOTTA);
        k.set(5, 4, 9, Material.RED_TERRACOTTA);
        k.set(7, 2, 9, Material.RED_TERRACOTTA);
        k.set(7, 3, 9, Material.RED_TERRACOTTA);
        k.set(7, 4, 9, Material.RED_TERRACOTTA);
        k.set(6, 4, 9, Material.CHISELED_STONE_BRICKS);
        // 屋顶：y5 黄陶瓦檐边 + 木板，逐层收分成坡顶
        for (int z = 3; z <= 9; z++)
            for (int x = 3; x <= 9; x++) {
                boolean edge = x == 3 || x == 9 || z == 3 || z == 9;
                k.set(x, 5, z, edge ? Material.YELLOW_TERRACOTTA : Material.OAK_PLANKS);
            }
        for (int z = 4; z <= 8; z++)
            for (int x = 3; x <= 9; x++) k.set(x, 6, z, Material.OAK_PLANKS);
        for (int z = 5; z <= 7; z++)
            for (int x = 3; x <= 9; x++) k.set(x, 7, z, Material.OAK_PLANKS);
        for (int x = 3; x <= 9; x++) k.set(x, 8, 6, Material.OAK_PLANKS);
        for (int[] p : new int[][]{{2, 2, 2}, {10, 2, 2}, {2, 2, 10}, {10, 2, 10}, {6, 2, 11}, {6, 2, 1}})
            k.set(p[0], p[1], p[2], Material.TORCH);
    }

    // ---------- 石雕广场（EAST） ----------
    private void carvingPlaza(int stage, VillageBuildKit k) {
        // 阶段 1：11×11 石砖/圆石棋盘铺地
        for (int z = 1; z <= 11; z++)
            for (int x = 1; x <= 11; x++)
                k.set(x, 1, z, (x + z) % 2 == 0 ? Material.STONE_BRICKS : Material.COBBLESTONE);
        if (stage == 1) return;

        // 阶段 2：中央层叠祭台 + 雕纹石碑
        for (int z = 4; z <= 8; z++)
            for (int x = 4; x <= 8; x++) {
                boolean edge = x == 4 || x == 8 || z == 4 || z == 8;
                if (edge) k.set(x, 2, z, Material.MOSSY_STONE_BRICKS);
                else k.slab(x, 2, z, Material.STONE_BRICK_SLAB, false);
            }
        for (int z = 5; z <= 7; z++)
            for (int x = 5; x <= 7; x++) {
                boolean edge = x == 5 || x == 7 || z == 5 || z == 7;
                k.set(x, 3, z, edge ? Material.STONE_BRICKS : Material.CHISELED_STONE_BRICKS);
            }
        k.pillar(6, 6, 4, 7, Material.CHISELED_STONE_BRICKS);
        k.slab(6, 8, 6, Material.STONE_BRICK_SLAB, false);
        if (stage == 2) return;

        // 阶段 3：四面浮雕台阶 + 裂纹石砖点缀 + 火把
        for (int x = 4; x <= 8; x++) {
            k.stairs(x, 2, 3, Material.STONE_BRICK_STAIRS, BlockFace.SOUTH);
            k.stairs(x, 2, 9, Material.STONE_BRICK_STAIRS, BlockFace.NORTH);
        }
        for (int z = 4; z <= 8; z++) {
            k.stairs(3, 2, z, Material.STONE_BRICK_STAIRS, BlockFace.EAST);
            k.stairs(9, 2, z, Material.STONE_BRICK_STAIRS, BlockFace.WEST);
        }
        for (int[] p : new int[][]{{3, 2, 3}, {9, 2, 3}, {3, 2, 9}, {9, 2, 9}})
            k.set(p[0], p[1], p[2], Material.CRACKED_STONE_BRICKS);
        for (int[] p : new int[][]{{2, 1, 3}, {3, 1, 9}, {8, 1, 2}, {10, 1, 8},
                {2, 1, 10}, {10, 1, 2}, {4, 1, 10}, {8, 1, 10}, {1, 1, 6}, {11, 1, 6}, {6, 1, 1}, {6, 1, 11}})
            k.set(p[0], p[1], p[2], Material.CRACKED_STONE_BRICKS);
        for (int[] p : new int[][]{{2, 2, 2}, {10, 2, 2}, {2, 2, 10}, {10, 2, 10},
                {6, 2, 2}, {6, 2, 10}, {2, 2, 6}, {10, 2, 6}})
            k.set(p[0], p[1], p[2], Material.TORCH);
    }

    // ---------- 可可晒场（SOUTH） ----------
    private void cocoaYard(int stage, VillageBuildKit k) {
        // 阶段 1：两排木架晒台（剥皮原木柱 + 木板台面 + 木栅挂杆）
        for (int z : new int[]{3, 8}) {
            for (int x : new int[]{2, 6, 10}) k.pillar(x, z, 1, 2, Material.STRIPPED_OAK_LOG);
            for (int x = 3; x <= 5; x++) k.set(x, 2, z, Material.OAK_PLANKS);
            for (int x = 7; x <= 9; x++) k.set(x, 2, z, Material.OAK_PLANKS);
            for (int x = 2; x <= 10; x++) k.set(x, 3, z, Material.OAK_FENCE);
        }
        if (stage == 1) return;

        // 阶段 2：石槽（带水）+ 陶罐 + 木托盘 + 麻袋
        for (int z = 9; z <= 11; z++)
            for (int x = 2; x <= 5; x++) {
                boolean edge = x == 2 || x == 5 || z == 9 || z == 11;
                k.set(x, 1, z, edge ? Material.STONE_BRICKS : Material.WATER);
            }
        for (int x = 7; x <= 10; x++) k.pillar(x, 9, 1, 2, Material.BRICKS);
        for (int z = 5; z <= 6; z++)
            for (int x = 3; x <= 8; x++) k.slab(x, 1, z, Material.OAK_SLAB, false);
        for (int[] p : new int[][]{{2, 1, 2}, {3, 1, 2}, {2, 2, 2}, {3, 2, 2},
                {9, 1, 2}, {10, 1, 2}, {9, 2, 2}, {10, 2, 2}})
            k.set(p[0], p[1], p[2], Material.BROWN_WOOL);
        if (stage == 2) return;

        // 阶段 3：后侧石棚（楼梯檐口）+ 木箱堆 + 木桶 + 火把
        for (int[] p : new int[][]{{2, 9}, {10, 9}, {2, 11}, {10, 11}})
            k.pillar(p[0], p[1], 1, 3, Material.STONE_BRICKS);
        for (int z = 9; z <= 11; z++)
            for (int x = 2; x <= 10; x++) {
                if (x == 2 || x == 10 || z == 9 || z == 11)
                    k.stairs(x, 4, z, Material.STONE_BRICK_STAIRS, outwardRect(x, z, 2, 10, 9, 11));
                else k.set(x, 4, z, Material.STONE_BRICKS);
            }
        for (int x = 6; x <= 9; x++) k.set(x, 1, 10, Material.BARREL);
        for (int x = 2; x <= 5; x++) {
            k.set(x, 1, 7, Material.OAK_PLANKS);
            k.set(x, 2, 7, Material.OAK_PLANKS);
        }
        for (int x = 6; x <= 9; x++) k.set(x, 1, 7, Material.OAK_PLANKS);
        for (int[] p : new int[][]{{2, 3, 10}, {10, 3, 10}, {6, 3, 9}, {6, 3, 11}, {4, 4, 3}, {8, 4, 3}})
            k.set(p[0], p[1], p[2], Material.TORCH);
    }

    // ---------- 阶梯金字塔（NORTH 奇观） ----------
    private void pyramid(int stage, VillageBuildKit k) {
        // 阶段 1：三级台基（底层圆石边，正面楼梯收分）
        for (int z = 1; z <= 15; z++)
            for (int x = 1; x <= 15; x++) {
                boolean edge = x == 1 || x == 15 || z == 1 || z == 15;
                k.set(x, 1, z, edge ? Material.COBBLESTONE : Material.STONE_BRICKS);
            }
        for (int z = 2; z <= 14; z++)
            for (int x = 2; x <= 14; x++) k.set(x, 2, z, Material.STONE_BRICKS);
        for (int x = 3; x <= 13; x++) k.stairs(x, 2, 14, Material.STONE_BRICK_STAIRS, BlockFace.SOUTH);
        for (int z = 3; z <= 13; z++)
            for (int x = 3; x <= 13; x++) k.set(x, 3, z, Material.STONE_BRICKS);
        for (int x = 4; x <= 12; x++) k.stairs(x, 3, 13, Material.STONE_BRICK_STAIRS, BlockFace.SOUTH);
        if (stage == 1) return;

        // 阶段 2：继续收分两级 + 雕纹浮雕带 + 苔石腰线 + 各级正面台阶
        for (int z = 4; z <= 12; z++)
            for (int x = 4; x <= 12; x++) {
                boolean edge = x == 4 || x == 12 || z == 4 || z == 12;
                k.set(x, 4, z, edge ? Material.CHISELED_STONE_BRICKS : Material.STONE_BRICKS);
            }
        for (int z = 5; z <= 11; z++)
            for (int x = 5; x <= 11; x++) {
                boolean edge = x == 5 || x == 11 || z == 5 || z == 11;
                k.set(x, 5, z, edge ? Material.MOSSY_STONE_BRICKS : Material.STONE_BRICKS);
            }
        for (int x = 6; x <= 10; x++) k.stairs(x, 5, 11, Material.STONE_BRICK_STAIRS, BlockFace.SOUTH);
        for (int z = 6; z <= 10; z++)
            for (int x = 6; x <= 10; x++) {
                boolean edge = x == 6 || x == 10 || z == 6 || z == 10;
                k.set(x, 6, z, edge ? Material.CHISELED_STONE_BRICKS : Material.STONE_BRICKS);
            }
        for (int x = 7; x <= 9; x++) k.stairs(x, 6, 10, Material.STONE_BRICK_STAIRS, BlockFace.SOUTH);
        if (stage == 2) return;

        // 阶段 3：顶层小台 + 顶殿（雕花石砖 + 金饰宝顶）+ 半砖顶 + 火把
        for (int z = 7; z <= 9; z++)
            for (int x = 7; x <= 9; x++) {
                boolean corner = (x == 7 || x == 9) && (z == 7 || z == 9);
                if (corner) k.set(x, 7, z, Material.CHISELED_STONE_BRICKS);
                else if (x == 8 && z == 9) k.stairs(x, 7, z, Material.STONE_BRICK_STAIRS, BlockFace.SOUTH);
                else k.set(x, 7, z, Material.STONE_BRICKS);
            }
        for (int y = 8; y <= 9; y++) {
            for (int z = 7; z <= 9; z++)
                for (int x = 7; x <= 9; x++) {
                    if (!(x == 7 || x == 9 || z == 7 || z == 9)) continue;
                    boolean corner = (x == 7 || x == 9) && (z == 7 || z == 9);
                    k.set(x, y, z, corner ? Material.CHISELED_STONE_BRICKS : Material.STONE_BRICKS);
                }
        }
        k.set(8, 8, 9, Material.AIR);
        k.set(8, 9, 9, Material.AIR);
        for (int z = 7; z <= 9; z++)
            for (int x = 7; x <= 9; x++) k.slab(x, 10, z, Material.STONE_BRICK_SLAB, false);
        for (int[] p : new int[][]{{7, 11, 7}, {9, 11, 7}, {7, 11, 9}, {9, 11, 9}, {8, 11, 8}})
            k.set(p[0], p[1], p[2], Material.GOLD_BLOCK);
        k.set(8, 12, 8, Material.GOLD_BLOCK);
        for (int[] p : new int[][]{{1, 2, 1}, {15, 2, 1}, {1, 2, 15}, {15, 2, 15},
                {2, 3, 2}, {14, 3, 2}, {2, 3, 14}, {14, 3, 14}})
            k.set(p[0], p[1], p[2], Material.TORCH);
    }
}
