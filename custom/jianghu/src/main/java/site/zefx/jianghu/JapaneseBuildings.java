package site.zefx.jianghu;

import org.bukkit.Material;
import org.bukkit.block.BlockFace;

import java.util.List;

/** 日本建筑：町屋、稻田水渠、神社参道、五重塔。木柱白墙 + 朱红构架 + 深瓦出檐 + 樱与灯笼。 */
final class JapaneseBuildings implements VillageBlueprints.VillageBuilder {

    @Override
    public void build(VillageBlueprints.ProjectDef def, int stage, VillageBuildKit k) {
        switch (def.id) {
            case "machiya" -> machiya(stage, k);
            case "rice_paddy" -> ricePaddy(stage, k);
            case "shrine" -> shrine(stage, k);
            case "pagoda" -> pagoda(stage, k);
            default -> throw new IllegalArgumentException("未知日本项目：" + def.id);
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
                        new VillageBlueprints.Landmark(2, 2, 2, Material.STRIPPED_SPRUCE_LOG));
                case 2 -> List.of(
                        new VillageBlueprints.Landmark(3, 3, 10, Material.WHITE_TERRACOTTA),
                        new VillageBlueprints.Landmark(3, 2, 2, Material.SPRUCE_PLANKS),
                        new VillageBlueprints.Landmark(4, 3, 10, Material.OAK_FENCE),
                        new VillageBlueprints.Landmark(2, 2, 2, Material.STRIPPED_SPRUCE_LOG));
                default -> List.of(
                        new VillageBlueprints.Landmark(3, 5, 10, Material.DARK_OAK_STAIRS),
                        new VillageBlueprints.Landmark(5, 9, 6, Material.DARK_OAK_PLANKS),
                        new VillageBlueprints.Landmark(5, 10, 6, Material.DEEPSLATE_TILE_SLAB),
                        new VillageBlueprints.Landmark(3, 4, 11, Material.LANTERN),
                        new VillageBlueprints.Landmark(4, 3, 10, Material.OAK_FENCE));
            };
            case 1 -> switch (stage) {
                case 1 -> List.of(
                        new VillageBlueprints.Landmark(0, 1, 0, Material.DIRT),
                        new VillageBlueprints.Landmark(2, 1, 2, Material.WATER),
                        new VillageBlueprints.Landmark(1, 2, 1, Material.WHEAT),
                        new VillageBlueprints.Landmark(0, 2, 2, Material.HAY_BLOCK),
                        new VillageBlueprints.Landmark(4, 2, 4, Material.OAK_FENCE));
                case 2 -> List.of(
                        new VillageBlueprints.Landmark(6, 2, 6, Material.OAK_PLANKS),
                        new VillageBlueprints.Landmark(2, 2, 0, Material.OAK_SLAB),
                        new VillageBlueprints.Landmark(3, 3, 6, Material.OAK_FENCE),
                        new VillageBlueprints.Landmark(0, 1, 1, Material.GRAVEL));
                default -> List.of(
                        new VillageBlueprints.Landmark(1, 2, 12, Material.HAY_BLOCK),
                        new VillageBlueprints.Landmark(0, 2, 1, Material.OAK_FENCE),
                        new VillageBlueprints.Landmark(2, 3, 4, Material.DRIED_KELP_BLOCK),
                        new VillageBlueprints.Landmark(0, 3, 0, Material.LANTERN),
                        new VillageBlueprints.Landmark(6, 2, 6, Material.OAK_PLANKS));
            };
            case 2 -> switch (stage) {
                case 1 -> List.of(
                        new VillageBlueprints.Landmark(6, 1, 6, Material.STONE_BRICKS),
                        new VillageBlueprints.Landmark(5, 1, 6, Material.COBBLESTONE),
                        new VillageBlueprints.Landmark(4, 2, 4, Material.STONE_BRICK_WALL),
                        new VillageBlueprints.Landmark(4, 3, 4, Material.TORCH));
                case 2 -> List.of(
                        new VillageBlueprints.Landmark(4, 1, 9, Material.RED_TERRACOTTA),
                        new VillageBlueprints.Landmark(4, 1, 2, Material.STRIPPED_SPRUCE_LOG),
                        new VillageBlueprints.Landmark(4, 2, 3, Material.DARK_OAK_PLANKS),
                        new VillageBlueprints.Landmark(4, 2, 4, Material.STONE_BRICK_WALL),
                        new VillageBlueprints.Landmark(6, 1, 6, Material.STONE_BRICKS));
                default -> List.of(
                        new VillageBlueprints.Landmark(4, 1, 9, Material.RED_TERRACOTTA),
                        new VillageBlueprints.Landmark(4, 2, 11, Material.STONE_BRICK_WALL),
                        new VillageBlueprints.Landmark(4, 3, 11, Material.TORCH),
                        new VillageBlueprints.Landmark(6, 1, 2, Material.CHERRY_PLANKS),
                        new VillageBlueprints.Landmark(6, 7, 2, Material.CHERRY_PLANKS),
                        new VillageBlueprints.Landmark(6, 5, 4, Material.DARK_OAK_STAIRS),
                        new VillageBlueprints.Landmark(3, 4, 5, Material.LANTERN));
            };
            case 3 -> switch (stage) {
                case 1 -> List.of(
                        new VillageBlueprints.Landmark(3, 1, 3, Material.COBBLESTONE),
                        new VillageBlueprints.Landmark(8, 1, 8, Material.STONE_BRICKS),
                        new VillageBlueprints.Landmark(8, 2, 12, Material.STONE_BRICK_STAIRS),
                        new VillageBlueprints.Landmark(8, 2, 8, Material.STONE_BRICKS));
                case 2 -> List.of(
                        new VillageBlueprints.Landmark(6, 3, 6, Material.RED_TERRACOTTA),
                        new VillageBlueprints.Landmark(7, 3, 6, Material.SPRUCE_PLANKS),
                        new VillageBlueprints.Landmark(7, 4, 6, Material.WHITE_TERRACOTTA),
                        new VillageBlueprints.Landmark(8, 5, 11, Material.DARK_OAK_STAIRS),
                        new VillageBlueprints.Landmark(7, 6, 7, Material.RED_TERRACOTTA));
                default -> List.of(
                        new VillageBlueprints.Landmark(8, 21, 8, Material.GOLD_BLOCK),
                        new VillageBlueprints.Landmark(8, 14, 10, Material.DARK_OAK_STAIRS),
                        new VillageBlueprints.Landmark(7, 12, 7, Material.RED_TERRACOTTA),
                        new VillageBlueprints.Landmark(8, 12, 7, Material.CHERRY_PLANKS),
                        new VillageBlueprints.Landmark(5, 4, 8, Material.LANTERN),
                        new VillageBlueprints.Landmark(6, 18, 6, Material.CHERRY_LEAVES));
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

    // ---------- 町屋（WEST） ----------
    private void machiya(int stage, VillageBuildKit k) {
        // 阶段 1：石基（石砖边 + 圆石内）+ 木柱
        for (int z = 2; z <= 10; z++)
            for (int x = 2; x <= 10; x++) {
                boolean edge = x == 2 || x == 10 || z == 2 || z == 10;
                k.set(x, 1, z, edge ? Material.STONE_BRICKS : Material.COBBLESTONE);
            }
        for (int[] c : new int[][]{{2, 2}, {10, 2}, {2, 10}, {10, 10}})
            k.pillar(c[0], c[1], 2, 4, Material.STRIPPED_SPRUCE_LOG);
        k.pillar(6, 2, 2, 3, Material.STRIPPED_SPRUCE_LOG);
        k.pillar(6, 10, 2, 3, Material.STRIPPED_SPRUCE_LOG);
        if (stage == 1) return;

        // 阶段 2：白墙 + 木板墙裙 + 格窗 + 门洞
        for (int y = 2; y <= 4; y++) {
            for (int z = 2; z <= 10; z++) {
                for (int x = 2; x <= 10; x++) {
                    if (!(x == 2 || x == 10 || z == 2 || z == 10)) continue;
                    boolean corner = (x == 2 || x == 10) && (z == 2 || z == 10);
                    if (corner) k.set(x, y, z, Material.STRIPPED_SPRUCE_LOG);
                    else if (y == 2) k.set(x, y, z, Material.SPRUCE_PLANKS);
                    else k.set(x, y, z, Material.WHITE_TERRACOTTA);
                }
            }
        }
        int[][] fences = {{4, 3, 10}, {5, 3, 10}, {7, 3, 10}, {8, 3, 10},
                {2, 3, 5}, {2, 3, 7}, {10, 3, 5}, {10, 3, 7}};
        for (int[] p : fences) k.set(p[0], p[1], p[2], Material.OAK_FENCE);
        k.set(6, 2, 10, Material.AIR);
        k.set(6, 3, 10, Material.AIR);
        if (stage == 2) return;

        // 阶段 3：深色双坡瓦顶 +  ridge 石板 + 檐下灯笼
        k.gableRoof(2, 2, 10, 10, 5, Material.DARK_OAK_STAIRS, Material.DARK_OAK_PLANKS);
        for (int x = 2; x <= 10; x++) k.slab(x, 10, 6, Material.DEEPSLATE_TILE_SLAB, false);
        for (int x = 5; x <= 7; x++) k.slab(x, 4, 11, Material.DEEPSLATE_TILE_SLAB, false);
        for (int[] p : new int[][]{{3, 4, 11}, {9, 4, 11}, {3, 4, 1}, {9, 4, 1}})
            k.set(p[0], p[1], p[2], Material.LANTERN);
    }

    // ---------- 稻田水渠（EAST） ----------
    private void ricePaddy(int stage, VillageBuildKit k) {
        // 阶段 1：田埂（每 4 格一道泥埂）+ 九格水田（水/耕地/小麦）+ 木栅与稻草垛
        for (int z = 0; z < 13; z++) {
            for (int x = 0; x < 13; x++) {
                if (x % 4 == 0 || z % 4 == 0) {
                    k.set(x, 1, z, Material.DIRT);
                } else {
                    int pz = (z - 1) % 4;
                    if (pz == 1) {
                        k.set(x, 1, z, Material.WATER);
                    } else {
                        k.set(x, 1, z, Material.FARMLAND);
                        k.set(x, 2, z, Material.WHEAT);
                    }
                }
            }
        }
        for (int[] p : new int[][]{{4, 2, 4}, {8, 2, 4}, {4, 2, 8}, {8, 2, 8},
                {0, 2, 0}, {12, 2, 0}, {0, 2, 12}, {12, 2, 12}})
            k.set(p[0], p[1], p[2], Material.OAK_FENCE);
        for (int[] p : new int[][]{{0, 2, 2}, {0, 2, 6}, {12, 2, 2}, {12, 2, 6},
                {2, 2, 0}, {6, 2, 0}, {2, 2, 12}, {6, 2, 12}})
            k.set(p[0], p[1], p[2], Material.HAY_BLOCK);
        if (stage == 1) return;

        // 阶段 2：田埂石板 + 木桥 + 碎石路 + 桥栏
        for (int x = 0; x <= 12; x++) k.set(x, 2, 6, Material.OAK_PLANKS);
        for (int[] p : new int[][]{{1, 2, 0}, {2, 2, 0}, {3, 2, 0}, {5, 2, 0}, {6, 2, 0}, {7, 2, 0},
                {9, 2, 0}, {10, 2, 0}, {11, 2, 0}, {0, 2, 5}, {0, 2, 6}, {0, 2, 7}})
            k.slab(p[0], p[1], p[2], Material.OAK_SLAB, false);
        for (int[] p : new int[][]{{0, 1, 1}, {0, 1, 2}, {0, 1, 3}, {0, 1, 5}, {0, 1, 6}, {0, 1, 7},
                {12, 1, 1}, {12, 1, 2}, {12, 1, 3}, {12, 1, 5}, {12, 1, 6}, {12, 1, 7},
                {1, 1, 0}, {2, 1, 0}, {3, 1, 0}, {5, 1, 0}})
            k.set(p[0], p[1], p[2], Material.GRAVEL);
        for (int[] p : new int[][]{{1, 3, 6}, {3, 3, 6}, {5, 3, 6}, {7, 3, 6}, {9, 3, 6}, {11, 3, 6},
                {4, 2, 2}, {4, 2, 10}, {8, 2, 2}, {8, 2, 10}, {2, 2, 4}, {10, 2, 4}})
            k.set(p[0], p[1], p[2], Material.OAK_FENCE);
        if (stage == 2) return;

        // 阶段 3：稻草垛、外围木栅、风干海带与四角灯笼
        for (int[] p : new int[][]{{1, 2, 12}, {3, 2, 12}, {5, 2, 12}, {7, 2, 12}, {9, 2, 12}, {10, 2, 12}, {11, 2, 12},
                {1, 3, 12}, {5, 3, 12}, {10, 3, 12}, {0, 2, 8}, {12, 2, 8}, {4, 2, 0}, {8, 2, 0},
                {0, 2, 4}, {12, 2, 4}})
            k.set(p[0], p[1], p[2], Material.HAY_BLOCK);
        for (int[] p : new int[][]{{0, 2, 1}, {0, 2, 3}, {0, 2, 9}, {0, 2, 11},
                {12, 2, 1}, {12, 2, 3}, {12, 2, 9}, {12, 2, 11},
                {4, 2, 2}, {4, 2, 10}, {8, 2, 2}, {8, 2, 10},
                {2, 2, 8}, {10, 2, 8}, {6, 2, 4}, {6, 2, 8}})
            k.set(p[0], p[1], p[2], Material.OAK_FENCE);
        for (int[] p : new int[][]{{2, 3, 4}, {6, 3, 4}, {10, 3, 4}, {2, 3, 8}, {6, 3, 8}, {10, 3, 8},
                {4, 3, 0}, {8, 3, 0}})
            k.set(p[0], p[1], p[2], Material.DRIED_KELP_BLOCK);
        for (int[] p : new int[][]{{0, 3, 0}, {12, 3, 0}, {0, 3, 12}, {12, 3, 12}})
            k.set(p[0], p[1], p[2], Material.LANTERN);
    }

    // ---------- 神社参道（SOUTH） ----------
    private void shrine(int stage, VillageBuildKit k) {
        // 阶段 1：石板参道 + 四座石灯
        for (int z = 1; z <= 12; z++) {
            k.set(6, 1, z, Material.STONE_BRICKS);
            k.set(5, 1, z, Material.COBBLESTONE);
            k.set(7, 1, z, Material.COBBLESTONE);
        }
        for (int[] p : new int[][]{{4, 4}, {8, 4}, {4, 11}, {8, 11}}) {
            k.set(p[0], 1, p[1], Material.STONE_BRICKS);
            k.set(p[0], 2, p[1], Material.STONE_BRICK_WALL);
            k.set(p[0], 3, p[1], Material.TORCH);
        }
        if (stage == 1) return;

        // 阶段 2：朱红鸟居 + 参道木柱与横栏
        for (int y = 1; y <= 5; y++) {
            k.set(4, y, 9, Material.RED_TERRACOTTA);
            k.set(8, y, 9, Material.RED_TERRACOTTA);
        }
        for (int x = 5; x <= 7; x++) k.set(x, 4, 9, Material.RED_TERRACOTTA);
        for (int x = 3; x <= 9; x++) k.set(x, 6, 9, Material.RED_TERRACOTTA);
        for (int x = 4; x <= 8; x++) k.set(x, 7, 9, Material.RED_TERRACOTTA);
        for (int z : new int[]{2, 6, 10}) {
            k.pillar(4, z, 1, 2, Material.STRIPPED_SPRUCE_LOG);
            k.pillar(8, z, 1, 2, Material.STRIPPED_SPRUCE_LOG);
        }
        for (int z : new int[]{3, 5, 7, 8}) {
            k.set(4, 2, z, Material.DARK_OAK_PLANKS);
            k.set(8, 2, z, Material.DARK_OAK_PLANKS);
        }
        if (stage == 2) return;

        // 阶段 3：本殿（木柱白墙 + 深瓦坡顶 + 樱木）与绘马架 + 灯笼
        for (int z = 1; z <= 4; z++) {
            for (int x = 3; x <= 9; x++) {
                boolean edge = x == 3 || x == 9 || z == 1 || z == 4;
                k.set(x, 1, z, edge ? Material.STONE_BRICKS : Material.CHERRY_PLANKS);
            }
        }
        for (int y = 2; y <= 4; y++) {
            for (int z = 1; z <= 4; z++) {
                for (int x = 3; x <= 9; x++) {
                    if (!(x == 3 || x == 9 || z == 1 || z == 4)) continue;
                    boolean corner = (x == 3 || x == 9) && (z == 1 || z == 4);
                    if (corner) k.set(x, y, z, Material.RED_TERRACOTTA);
                    else if (y == 2) k.set(x, y, z, Material.SPRUCE_PLANKS);
                    else k.set(x, y, z, Material.WHITE_TERRACOTTA);
                }
            }
        }
        // 樱木门框与门洞
        for (int y = 2; y <= 4; y++) {
            k.set(5, y, 4, Material.CHERRY_PLANKS);
            k.set(7, y, 4, Material.CHERRY_PLANKS);
        }
        k.set(6, 2, 4, Material.AIR);
        k.set(6, 3, 4, Material.AIR);
        k.set(6, 4, 4, Material.CHERRY_PLANKS);
        k.gableRoof(2, 0, 10, 4, 5, Material.DARK_OAK_STAIRS, Material.CHERRY_PLANKS);
        // 绘马架
        k.pillar(10, 5, 1, 3, Material.SPRUCE_PLANKS);
        k.pillar(10, 8, 1, 3, Material.SPRUCE_PLANKS);
        k.set(10, 3, 6, Material.DARK_OAK_PLANKS);
        k.set(10, 3, 7, Material.DARK_OAK_PLANKS);
        k.set(10, 2, 6, Material.CHERRY_PLANKS);
        k.set(10, 2, 7, Material.CHERRY_PLANKS);
        for (int[] p : new int[][]{{3, 4, 5}, {9, 4, 5}, {2, 4, 2}, {10, 4, 2}, {2, 4, 4}, {10, 4, 4}})
            k.set(p[0], p[1], p[2], Material.LANTERN);
    }

    // ---------- 五重塔（NORTH 奇观） ----------
    private void pagoda(int stage, VillageBuildKit k) {
        // 阶段 1：两级石塔基
        for (int z = 3; z <= 13; z++)
            for (int x = 3; x <= 13; x++) {
                boolean edge = x == 3 || x == 13 || z == 3 || z == 13;
                k.set(x, 1, z, edge ? Material.COBBLESTONE : Material.STONE_BRICKS);
            }
        for (int z = 4; z <= 12; z++) {
            for (int x = 4; x <= 12; x++) {
                if (x == 4 || x == 12 || z == 4 || z == 12)
                    k.stairs(x, 2, z, Material.STONE_BRICK_STAIRS, outward(x, z, 4, 12));
                else k.set(x, 2, z, Material.STONE_BRICKS);
            }
        }
        for (int x = 7; x <= 9; x++) k.stairs(x, 1, 14, Material.STONE_BRICK_STAIRS, BlockFace.SOUTH);
        if (stage == 1) return;

        // 阶段 2：三重塔身（朱红柱 + 木板/白墙 + 深木挑檐）
        buildStory(k, 3, 4, 6, 10, false);   // 一层 5×5
        eave(k, 5, 5, 11);
        buildStory(k, 6, 7, 7, 9, false);
        eave(k, 8, 6, 10);
        buildStory(k, 9, 10, 7, 9, false);
        eave(k, 11, 6, 10);
        if (stage == 2) return;

        // 阶段 3：四、五层重檐 + 樱木栏杆 + 金相轮 + 灯笼 + 樱枝
        buildStory(k, 12, 13, 7, 9, true);
        eave(k, 14, 6, 10);
        buildStory(k, 15, 16, 7, 9, true);
        eave(k, 17, 6, 10);
        k.pillar(8, 8, 18, 21, Material.GOLD_BLOCK);
        for (int[] p : new int[][]{{5, 4, 8}, {11, 4, 8}, {8, 4, 5}, {8, 4, 11},
                {6, 7, 8}, {10, 7, 8}, {8, 7, 6}, {8, 7, 10}})
            k.set(p[0], p[1], p[2], Material.LANTERN);
        for (int[] p : new int[][]{{6, 18, 6}, {7, 18, 6}, {6, 18, 7}, {10, 18, 6}, {9, 18, 6}, {10, 18, 7},
                {6, 18, 10}, {7, 18, 10}, {6, 18, 9}, {10, 18, 10}, {9, 18, 10}, {10, 18, 9},
                {6, 19, 8}, {10, 19, 8}, {8, 19, 6}, {8, 19, 10}})
            k.set(p[0], p[1], p[2], Material.CHERRY_LEAVES);
    }

    /** 一层塔身：方形塔心，四角朱红柱，上白墙下木板；一层留南门洞。cherry 为真时用樱木板做下墙。 */
    private static void buildStory(VillageBuildKit k, int y1, int y2, int min, int max, boolean cherry) {
        for (int y = y1; y <= y2; y++) {
            for (int z = min; z <= max; z++) {
                for (int x = min; x <= max; x++) {
                    if (!(x == min || x == max || z == min || z == max)) continue;
                    boolean corner = (x == min || x == max) && (z == min || z == max);
                    if (corner) k.set(x, y, z, Material.RED_TERRACOTTA);
                    else if (y == y1) k.set(x, y, z, cherry ? Material.CHERRY_PLANKS : Material.SPRUCE_PLANKS);
                    else k.set(x, y, z, Material.WHITE_TERRACOTTA);
                }
            }
        }
        if (min == 6 && max == 10) {
            k.set(8, y1, max, Material.AIR);
            k.set(8, y2, max, Material.AIR);
        }
    }

    /** 出檐：方形外圈深色木楼梯，朝向屋外。 */
    private static void eave(VillageBuildKit k, int y, int min, int max) {
        for (int z = min; z <= max; z++)
            for (int x = min; x <= max; x++)
                if (x == min || x == max || z == min || z == max)
                    k.stairs(x, y, z, Material.DARK_OAK_STAIRS, outward(x, z, min, max));
    }
}
