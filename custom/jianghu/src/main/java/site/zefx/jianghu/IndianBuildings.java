package site.zefx.jianghu;

import org.bukkit.Material;
import org.bukkit.block.BlockFace;

import java.util.List;

/** 印度建筑：彩绘砖屋、阶井水池、香料棚市、砂岩层塔。4 项目 × 3 阶段累积画，只用需求表内方块。 */
final class IndianBuildings implements VillageBlueprints.VillageBuilder {

    @Override
    public void build(VillageBlueprints.ProjectDef def, int stage, VillageBuildKit k) {
        switch (def.id) {
            case "painted_house" -> paintedHouse(stage, k);
            case "stepwell" -> stepwell(stage, k);
            case "spice_market" -> spiceMarket(stage, k);
            case "shikhara" -> shikhara(stage, k);
            default -> throw new IllegalArgumentException("未知印度项目：" + def.id);
        }
    }

    @Override
    public List<VillageBlueprints.Landmark> landmarks(int projectIndex, int stage) {
        if (stage < 1 || stage > 3) throw new IllegalArgumentException("阶段只能是 1..3");
        return switch (projectIndex) {
            case 0 -> switch (stage) {
                case 1 -> List.of(
                        new VillageBlueprints.Landmark(2, 1, 2, Material.MUD_BRICKS),
                        new VillageBlueprints.Landmark(2, 2, 2, Material.SANDSTONE),
                        new VillageBlueprints.Landmark(3, 1, 3, Material.BRICKS));
                case 2 -> List.of(
                        new VillageBlueprints.Landmark(4, 2, 2, Material.PINK_TERRACOTTA),
                        new VillageBlueprints.Landmark(4, 3, 2, Material.YELLOW_TERRACOTTA),
                        new VillageBlueprints.Landmark(5, 3, 2, Material.BRICKS),
                        new VillageBlueprints.Landmark(6, 5, 5, Material.SANDSTONE));
                default -> List.of(
                        new VillageBlueprints.Landmark(6, 4, 2, Material.CHISELED_SANDSTONE),
                        new VillageBlueprints.Landmark(4, 2, 2, Material.PINK_TERRACOTTA),
                        new VillageBlueprints.Landmark(3, 5, 2, Material.SANDSTONE_STAIRS),
                        new VillageBlueprints.Landmark(5, 6, 5, Material.SANDSTONE),
                        new VillageBlueprints.Landmark(6, 9, 6, Material.ORANGE_TERRACOTTA),
                        new VillageBlueprints.Landmark(5, 2, 2, Material.TORCH));
            };
            case 1 -> switch (stage) {
                case 1 -> List.of(
                        new VillageBlueprints.Landmark(6, 1, 6, Material.WATER),
                        new VillageBlueprints.Landmark(1, 1, 1, Material.SANDSTONE),
                        new VillageBlueprints.Landmark(2, 1, 2, Material.SMOOTH_SANDSTONE),
                        new VillageBlueprints.Landmark(3, 2, 6, Material.SANDSTONE));
                case 2 -> List.of(
                        new VillageBlueprints.Landmark(6, 1, 6, Material.WATER),
                        new VillageBlueprints.Landmark(3, 2, 6, Material.SANDSTONE_STAIRS),
                        new VillageBlueprints.Landmark(2, 2, 2, Material.SANDSTONE_SLAB),
                        new VillageBlueprints.Landmark(1, 3, 3, Material.IRON_BARS));
                default -> List.of(
                        new VillageBlueprints.Landmark(6, 1, 6, Material.WATER),
                        new VillageBlueprints.Landmark(3, 2, 6, Material.SANDSTONE_STAIRS),
                        new VillageBlueprints.Landmark(1, 2, 2, Material.LIGHT_BLUE_GLAZED_TERRACOTTA),
                        new VillageBlueprints.Landmark(1, 4, 1, Material.CHISELED_SANDSTONE),
                        new VillageBlueprints.Landmark(1, 5, 6, Material.SANDSTONE_STAIRS),
                        new VillageBlueprints.Landmark(2, 4, 6, Material.LANTERN));
            };
            case 2 -> switch (stage) {
                case 1 -> List.of(
                        new VillageBlueprints.Landmark(2, 1, 2, Material.SANDSTONE),
                        new VillageBlueprints.Landmark(3, 1, 3, Material.OAK_FENCE),
                        new VillageBlueprints.Landmark(3, 2, 3, Material.SANDSTONE_SLAB));
                case 2 -> List.of(
                        new VillageBlueprints.Landmark(2, 4, 2, Material.ORANGE_WOOL),
                        new VillageBlueprints.Landmark(2, 4, 3, Material.RED_WOOL),
                        new VillageBlueprints.Landmark(2, 4, 4, Material.YELLOW_WOOL),
                        new VillageBlueprints.Landmark(2, 2, 2, Material.SANDSTONE));
                default -> List.of(
                        new VillageBlueprints.Landmark(2, 3, 2, Material.ORANGE_TERRACOTTA),
                        new VillageBlueprints.Landmark(2, 4, 3, Material.RED_WOOL),
                        new VillageBlueprints.Landmark(2, 4, 4, Material.YELLOW_WOOL),
                        new VillageBlueprints.Landmark(6, 1, 4, Material.BARREL),
                        new VillageBlueprints.Landmark(6, 3, 3, Material.LANTERN),
                        new VillageBlueprints.Landmark(3, 1, 3, Material.BRICKS));
            };
            case 3 -> switch (stage) {
                case 1 -> List.of(
                        new VillageBlueprints.Landmark(8, 1, 8, Material.SANDSTONE),
                        new VillageBlueprints.Landmark(8, 2, 8, Material.SMOOTH_SANDSTONE),
                        new VillageBlueprints.Landmark(8, 3, 8, Material.SANDSTONE),
                        new VillageBlueprints.Landmark(8, 1, 15, Material.SANDSTONE_STAIRS));
                case 2 -> List.of(
                        new VillageBlueprints.Landmark(6, 7, 6, Material.CHISELED_SANDSTONE),
                        new VillageBlueprints.Landmark(7, 12, 7, Material.PINK_TERRACOTTA),
                        new VillageBlueprints.Landmark(5, 8, 5, Material.SANDSTONE_STAIRS),
                        new VillageBlueprints.Landmark(8, 4, 8, Material.SANDSTONE));
                default -> List.of(
                        new VillageBlueprints.Landmark(8, 16, 8, Material.GOLD_BLOCK),
                        new VillageBlueprints.Landmark(7, 14, 7, Material.ORANGE_TERRACOTTA),
                        new VillageBlueprints.Landmark(6, 13, 6, Material.SANDSTONE_STAIRS),
                        new VillageBlueprints.Landmark(7, 13, 7, Material.SMOOTH_SANDSTONE_SLAB),
                        new VillageBlueprints.Landmark(5, 9, 8, Material.LANTERN),
                        new VillageBlueprints.Landmark(6, 7, 6, Material.CHISELED_SANDSTONE));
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

    // ---------- 彩绘砖屋（WEST） ----------
    private void paintedHouse(int stage, VillageBuildKit k) {
        for (int z = 2; z <= 10; z++) {
            for (int x = 2; x <= 10; x++) {
                boolean edge = x == 2 || x == 10 || z == 2 || z == 10;
                k.set(x, 1, z, edge ? Material.MUD_BRICKS : Material.SANDSTONE);
            }
        }
        k.set(3, 1, 3, Material.BRICKS);
        k.set(9, 1, 3, Material.BRICKS);
        k.set(3, 1, 9, Material.BRICKS);
        k.set(9, 1, 9, Material.BRICKS);
        for (int x = 5; x <= 7; x++) k.set(x, 1, 1, Material.MUD_BRICKS);
        if (stage == 1) {
            for (int[] c : new int[][]{{2, 2}, {10, 2}, {2, 10}, {10, 10}})
                k.pillar(c[0], c[1], 2, 3, Material.SANDSTONE);
            return;
        }

        // 阶段 2/3：彩绘砖墙（粉色墙裙 + 黄色陶瓦饰板 + 砂岩压顶）
        for (int y = 2; y <= 4; y++) {
            for (int z = 2; z <= 10; z++) {
                for (int x = 2; x <= 10; x++) {
                    if (!(x == 2 || x == 10 || z == 2 || z == 10)) continue;
                    boolean corner = (x == 2 || x == 10) && (z == 2 || z == 10);
                    if (corner) k.set(x, y, z, Material.SANDSTONE);
                    else if (y == 2) k.set(x, y, z, Material.PINK_TERRACOTTA);
                    else if (y == 4) k.set(x, y, z, Material.SANDSTONE);
                    else k.set(x, y, z, Material.BRICKS);
                }
            }
        }
        for (int[] p : new int[][]{{4, 3, 2}, {8, 3, 2}, {2, 3, 5}, {2, 3, 7}, {10, 3, 5}, {10, 3, 7},
                {4, 3, 10}, {8, 3, 10}}) k.set(p[0], p[1], p[2], Material.YELLOW_TERRACOTTA);
        k.set(6, 2, 2, Material.AIR);
        k.set(6, 3, 2, Material.AIR);
        for (int x = 2; x <= 10; x++)
            for (int z = 2; z <= 10; z++) k.set(x, 5, z, Material.SANDSTONE);
        if (stage == 2) return;

        // 阶段 3：雕花门楣 + 檐口楼梯 + 橙陶瓦女儿墙 + 屋顶小阁与灯
        for (int x = 4; x <= 8; x++) k.set(x, 4, 2, Material.CHISELED_SANDSTONE);
        for (int z = 2; z <= 10; z++) {
            for (int x = 2; x <= 10; x++) {
                if (x == 2 || x == 10 || z == 2 || z == 10) {
                    k.stairs(x, 5, z, Material.SANDSTONE_STAIRS, outward(x, z, 2, 10));
                    k.set(x, 6, z, (x + z) % 2 == 0 ? Material.ORANGE_TERRACOTTA : Material.PINK_TERRACOTTA);
                } else {
                    k.slab(x, 5, z, Material.SMOOTH_SANDSTONE_SLAB, false);
                }
            }
        }
        k.set(5, 2, 2, Material.TORCH);
        k.set(7, 2, 2, Material.TORCH);
        k.set(2, 3, 4, Material.TORCH);
        k.set(2, 3, 8, Material.TORCH);
        k.set(10, 3, 4, Material.TORCH);
        k.set(10, 3, 8, Material.TORCH);
        for (int[] c : new int[][]{{5, 5}, {7, 5}, {5, 7}, {7, 7}})
            k.pillar(c[0], c[1], 6, 7, Material.SANDSTONE);
        for (int x = 5; x <= 7; x++)
            for (int z = 5; z <= 7; z++) k.slab(x, 8, z, Material.SMOOTH_SANDSTONE_SLAB, false);
        k.set(6, 9, 6, Material.ORANGE_TERRACOTTA);
    }

    // ---------- 阶井水池（EAST） ----------
    private void stepwell(int stage, VillageBuildKit k) {
        // y1：外圈砂岩 + 中圈平滑砂岩 + 内圈石砖 + 中央水池
        for (int z = 1; z <= 11; z++) {
            for (int x = 1; x <= 11; x++) {
                if (x == 1 || x == 11 || z == 1 || z == 11) k.set(x, 1, z, Material.SANDSTONE);
                else if (x == 2 || x == 10 || z == 2 || z == 10) k.set(x, 1, z, Material.SMOOTH_SANDSTONE);
                else if (x == 3 || x == 9 || z == 3 || z == 9) k.set(x, 1, z, Material.STONE_BRICKS);
                else k.set(x, 1, z, Material.WATER);
            }
        }
        // 外圈矮墙
        for (int x = 1; x <= 11; x++) {
            k.set(x, 2, 1, Material.SANDSTONE);
            k.set(x, 2, 11, Material.SANDSTONE);
        }
        for (int z = 1; z <= 11; z++) {
            k.set(1, 2, z, Material.SANDSTONE);
            k.set(11, 2, z, Material.SANDSTONE);
        }
        if (stage >= 2) {
            // 外圈陶砖嵌片
            for (int[] p : new int[][]{{1, 2, 2}, {1, 2, 10}, {11, 2, 2}, {11, 2, 10},
                    {2, 2, 1}, {10, 2, 1}, {2, 2, 11}, {10, 2, 11}})
                if (stage >= 3) k.set(p[0], p[1], p[2], Material.LIGHT_BLUE_GLAZED_TERRACOTTA);
            // 走道半砖
            for (int z = 2; z <= 10; z++)
                for (int x = 2; x <= 10; x++)
                    if (x == 2 || x == 10 || z == 2 || z == 10)
                        k.slab(x, 2, z, Material.SANDSTONE_SLAB, false);
        }
        // 池边台阶
        for (int z = 3; z <= 9; z++) {
            for (int x = 3; x <= 9; x++) {
                if (!(x == 3 || x == 9 || z == 3 || z == 9)) continue;
                if (stage == 1) {
                    k.set(x, 2, z, Material.SANDSTONE);
                } else {
                    BlockFace f = x == 3 ? BlockFace.EAST : x == 9 ? BlockFace.WEST
                            : z == 3 ? BlockFace.SOUTH : BlockFace.NORTH;
                    if (x == 3 && z == 3) f = BlockFace.EAST;
                    else if (x == 9 && z == 3) f = BlockFace.WEST;
                    else if (x == 3 && z == 9) f = BlockFace.EAST;
                    else if (x == 9 && z == 9) f = BlockFace.WEST;
                    k.stairs(x, 2, z, Material.SANDSTONE_STAIRS, f);
                }
            }
        }
        if (stage == 1) return;

        // 阶段 2：铁栏杆围栏
        for (int[] p : new int[][]{{1, 3, 3}, {1, 3, 9}, {11, 3, 3}, {11, 3, 9},
                {3, 3, 1}, {9, 3, 1}, {3, 3, 11}, {9, 3, 11}})
            k.set(p[0], p[1], p[2], Material.IRON_BARS);
        if (stage == 2) return;

        // 阶段 3：八根拱廊柱 + 雕花柱头 + 楼梯檐口 + 平顶 + 灯
        int[][] pillars = {{1, 1}, {1, 6}, {1, 11}, {6, 1}, {6, 11}, {11, 1}, {11, 6}, {11, 11}};
        for (int[] p : pillars) {
            k.pillar(p[0], p[1], 3, 4, Material.SANDSTONE);
            k.set(p[0], 4, p[1], Material.CHISELED_SANDSTONE);
        }
        for (int z = 1; z <= 11; z++) {
            for (int x = 1; x <= 11; x++) {
                if (x == 1 || x == 11 || z == 1 || z == 11) {
                    k.stairs(x, 5, z, Material.SANDSTONE_STAIRS, outward(x, z, 1, 11));
                } else if (x == 2 || x == 10 || z == 2 || z == 10) {
                    k.set(x, 5, z, Material.SMOOTH_SANDSTONE);
                }
            }
        }
        for (int[] p : new int[][]{{2, 4, 6}, {10, 4, 6}, {6, 4, 2}, {6, 4, 10},
                {3, 3, 6}, {9, 3, 6}})
            k.set(p[0], p[1], p[2], Material.LANTERN);
    }

    // ---------- 香料棚市（SOUTH） ----------
    private static final int[][] STALLS = {{2, 2}, {7, 2}, {2, 7}, {7, 7}};

    private void spiceMarket(int stage, VillageBuildKit k) {
        for (int[] s : STALLS) {
            int x0 = s[0], z0 = s[1];
            for (int[] c : new int[][]{{x0, z0}, {x0 + 3, z0}, {x0, z0 + 3}, {x0 + 3, z0 + 3}})
                k.pillar(c[0], c[1], 1, 3, Material.SANDSTONE);
            if (stage >= 3) {
                k.set(x0, 3, z0, Material.ORANGE_TERRACOTTA);
                k.set(x0 + 3, 3, z0, Material.ORANGE_TERRACOTTA);
                k.set(x0, 3, z0 + 3, Material.ORANGE_TERRACOTTA);
                k.set(x0 + 3, 3, z0 + 3, Material.ORANGE_TERRACOTTA);
            }
            for (int x = x0 + 1; x <= x0 + 2; x++)
                for (int z = z0 + 1; z <= z0 + 2; z++) {
                    if (stage >= 3) k.set(x, 1, z, Material.BRICKS);
                    k.slab(x, 2, z, Material.SANDSTONE_SLAB, false);
                }
            if (stage == 1) {
                k.pillar(x0 + 1, z0 + 1, 1, 1, Material.OAK_FENCE);
                k.pillar(x0 + 2, z0 + 2, 1, 1, Material.OAK_FENCE);
            }
        }
        if (stage == 1) return;

        // 阶段 2：三色布棚（按 z 行橙/红/黄/橙）
        for (int[] s : STALLS) {
            int x0 = s[0], z0 = s[1];
            for (int x = x0; x <= x0 + 3; x++) {
                for (int z = z0; z <= z0 + 3; z++) {
                    Material m = switch (z - z0) {
                        case 0, 3 -> Material.ORANGE_WOOL;
                        case 1 -> Material.RED_WOOL;
                        default -> Material.YELLOW_WOOL;
                    };
                    k.set(x, 4, z, m);
                }
            }
        }
        if (stage == 2) return;

        // 阶段 3：香料桶 + 吊灯
        k.set(6, 1, 4, Material.BARREL);
        k.set(6, 1, 8, Material.BARREL);
        for (int[] p : new int[][]{{6, 3, 3}, {6, 3, 7}, {6, 3, 10}, {3, 3, 6}, {8, 3, 6}, {5, 3, 6}})
            k.set(p[0], p[1], p[2], Material.LANTERN);
    }

    // ---------- 砂岩层塔（NORTH 奇观） ----------
    private void shikhara(int stage, VillageBuildKit k) {
        // 阶段 1：三级塔基
        for (int z = 2; z <= 14; z++)
            for (int x = 2; x <= 14; x++) k.set(x, 1, z, Material.SANDSTONE);
        for (int z = 4; z <= 12; z++)
            for (int x = 4; x <= 12; x++) k.set(x, 2, z, Material.SMOOTH_SANDSTONE);
        for (int z = 5; z <= 11; z++)
            for (int x = 5; x <= 11; x++) k.set(x, 3, z, Material.SANDSTONE);
        for (int x = 7; x <= 9; x++) k.stairs(x, 1, 15, Material.SANDSTONE_STAIRS, BlockFace.SOUTH);
        if (stage == 1) return;

        // 阶段 2：两层层叠塔身（雕带 + 粉陶瓦腰线 + 楼梯挑檐）
        for (int y = 4; y <= 7; y++)
            for (int z = 6; z <= 10; z++)
                for (int x = 6; x <= 10; x++) {
                    boolean edge = x == 6 || x == 10 || z == 6 || z == 10;
                    if (y == 7 && edge) k.set(x, y, z, Material.CHISELED_SANDSTONE);
                    else k.set(x, y, z, Material.SANDSTONE);
                }
        for (int z = 5; z <= 11; z++)
            for (int x = 5; x <= 11; x++) {
                if (x == 5 || x == 11 || z == 5 || z == 11)
                    k.stairs(x, 8, z, Material.SANDSTONE_STAIRS, outward(x, z, 5, 11));
                else k.set(x, 8, z, Material.SANDSTONE);
            }
        for (int y = 9; y <= 12; y++)
            for (int z = 7; z <= 9; z++)
                for (int x = 7; x <= 9; x++) {
                    boolean edge = x == 7 || x == 9 || z == 7 || z == 9;
                    if (y == 12 && edge) k.set(x, y, z, Material.PINK_TERRACOTTA);
                    else k.set(x, y, z, Material.SANDSTONE);
                }
        if (stage == 2) return;

        // 阶段 3：莲瓣塔冠（橙陶瓦莲瓣 + 平滑砂岩半砖 + 金宝顶 + 灯）
        for (int z = 6; z <= 10; z++)
            for (int x = 6; x <= 10; x++) {
                if (x == 6 || x == 10 || z == 6 || z == 10)
                    k.stairs(x, 13, z, Material.SANDSTONE_STAIRS, outward(x, z, 6, 10));
                else k.slab(x, 13, z, Material.SMOOTH_SANDSTONE_SLAB, false);
            }
        for (int z = 7; z <= 9; z++)
            for (int x = 7; x <= 9; x++) {
                boolean edge = x == 7 || x == 9 || z == 7 || z == 9;
                k.set(x, 14, z, edge ? Material.ORANGE_TERRACOTTA : Material.SANDSTONE);
            }
        for (int z = 7; z <= 9; z++)
            for (int x = 7; x <= 9; x++) {
                if (x == 7 || x == 9 || z == 7 || z == 9)
                    k.stairs(x, 15, z, Material.SANDSTONE_STAIRS, outward(x, z, 7, 9));
                else k.set(x, 15, z, Material.SANDSTONE);
            }
        for (int z = 7; z <= 9; z++)
            for (int x = 7; x <= 9; x++) {
                if (x == 8 && z == 8) k.set(x, 16, z, Material.GOLD_BLOCK);
                else k.slab(x, 16, z, Material.SMOOTH_SANDSTONE_SLAB, false);
            }
        k.pillar(8, 8, 17, 19, Material.GOLD_BLOCK);
        for (int[] p : new int[][]{{5, 9, 8}, {11, 9, 8}, {8, 9, 5}, {8, 9, 11}, {6, 14, 8}, {10, 14, 8}})
            k.set(p[0], p[1], p[2], Material.LANTERN);
    }
}
