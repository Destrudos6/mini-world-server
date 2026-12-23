package site.zefx.jianghu;

import org.bukkit.Material;
import org.bukkit.block.BlockFace;

import java.util.List;

/** 塞尔柱建筑：泥砖民居、商队驿站、香料巴扎、绿松石门楼。泥砖平顶 + 尖拱 + 绿松石 + 织毯。 */
final class SeljukBuildings implements VillageBlueprints.VillageBuilder {

    @Override
    public void build(VillageBlueprints.ProjectDef def, int stage, VillageBuildKit k) {
        switch (def.id) {
            case "mud_house" -> mudHouse(stage, k);
            case "caravanserai" -> caravanserai(stage, k);
            case "bazaar" -> bazaar(stage, k);
            case "turquoise_gate" -> turquoiseGate(stage, k);
            default -> throw new IllegalArgumentException("未知塞尔柱项目：" + def.id);
        }
    }

    @Override
    public List<VillageBlueprints.Landmark> landmarks(int projectIndex, int stage) {
        if (stage < 1 || stage > 3) throw new IllegalArgumentException("阶段只能是 1..3");
        return switch (projectIndex) {
            case 0 -> switch (stage) {
                case 1 -> List.of(
                        new VillageBlueprints.Landmark(2, 1, 2, Material.MUD_BRICKS),
                        new VillageBlueprints.Landmark(5, 1, 5, Material.PACKED_MUD),
                        new VillageBlueprints.Landmark(4, 2, 2, Material.MUD_BRICKS));
                case 2 -> List.of(
                        new VillageBlueprints.Landmark(5, 5, 5, Material.MUD_BRICK_SLAB),
                        new VillageBlueprints.Landmark(5, 6, 4, Material.STRIPPED_OAK_LOG),
                        new VillageBlueprints.Landmark(2, 4, 2, Material.MUD_BRICKS),
                        new VillageBlueprints.Landmark(4, 2, 2, Material.MUD_BRICKS));
                default -> List.of(
                        new VillageBlueprints.Landmark(5, 4, 10, Material.MUD_BRICK_STAIRS),
                        new VillageBlueprints.Landmark(6, 4, 10, Material.SANDSTONE_STAIRS),
                        new VillageBlueprints.Landmark(5, 2, 10, Material.RED_WOOL),
                        new VillageBlueprints.Landmark(4, 1, 11, Material.STRIPPED_OAK_LOG),
                        new VillageBlueprints.Landmark(5, 3, 11, Material.WHITE_WOOL),
                        new VillageBlueprints.Landmark(3, 3, 10, Material.LANTERN));
            };
            case 1 -> switch (stage) {
                case 1 -> List.of(
                        new VillageBlueprints.Landmark(1, 2, 1, Material.MUD_BRICKS),
                        new VillageBlueprints.Landmark(1, 1, 1, Material.COBBLESTONE),
                        new VillageBlueprints.Landmark(5, 1, 5, Material.SANDSTONE));
                case 2 -> List.of(
                        new VillageBlueprints.Landmark(2, 4, 2, Material.SANDSTONE_STAIRS),
                        new VillageBlueprints.Landmark(2, 4, 3, Material.MUD_BRICK_SLAB),
                        new VillageBlueprints.Landmark(2, 2, 2, Material.SANDSTONE));
                default -> List.of(
                        new VillageBlueprints.Landmark(6, 6, 11, Material.SANDSTONE_STAIRS),
                        new VillageBlueprints.Landmark(6, 5, 11, Material.CHISELED_SANDSTONE),
                        new VillageBlueprints.Landmark(4, 2, 11, Material.CYAN_TERRACOTTA),
                        new VillageBlueprints.Landmark(4, 3, 4, Material.LANTERN),
                        new VillageBlueprints.Landmark(6, 1, 6, Material.WATER),
                        new VillageBlueprints.Landmark(4, 2, 4, Material.CHISELED_SANDSTONE));
            };
            case 2 -> switch (stage) {
                case 1 -> List.of(
                        new VillageBlueprints.Landmark(2, 1, 2, Material.STRIPPED_OAK_LOG),
                        new VillageBlueprints.Landmark(4, 1, 2, Material.OAK_FENCE),
                        new VillageBlueprints.Landmark(3, 1, 3, Material.MUD_BRICKS));
                case 2 -> List.of(
                        new VillageBlueprints.Landmark(3, 4, 2, Material.SANDSTONE_STAIRS),
                        new VillageBlueprints.Landmark(6, 4, 6, Material.SANDSTONE),
                        new VillageBlueprints.Landmark(3, 1, 3, Material.MUD_BRICKS),
                        new VillageBlueprints.Landmark(2, 1, 2, Material.STRIPPED_OAK_LOG));
                default -> List.of(
                        new VillageBlueprints.Landmark(3, 2, 3, Material.RED_CARPET),
                        new VillageBlueprints.Landmark(3, 3, 4, Material.YELLOW_WOOL),
                        new VillageBlueprints.Landmark(3, 1, 5, Material.BARREL),
                        new VillageBlueprints.Landmark(6, 3, 4, Material.LANTERN),
                        new VillageBlueprints.Landmark(3, 4, 2, Material.SANDSTONE_STAIRS));
            };
            case 3 -> switch (stage) {
                case 1 -> List.of(
                        new VillageBlueprints.Landmark(3, 1, 3, Material.SANDSTONE),
                        new VillageBlueprints.Landmark(5, 1, 5, Material.MUD_BRICKS),
                        new VillageBlueprints.Landmark(8, 1, 14, Material.SANDSTONE_STAIRS));
                case 2 -> List.of(
                        new VillageBlueprints.Landmark(5, 2, 11, Material.CYAN_TERRACOTTA),
                        new VillageBlueprints.Landmark(6, 2, 11, Material.CHISELED_SANDSTONE),
                        new VillageBlueprints.Landmark(7, 8, 11, Material.SANDSTONE_STAIRS),
                        new VillageBlueprints.Landmark(8, 10, 11, Material.MUD_BRICKS));
                default -> List.of(
                        new VillageBlueprints.Landmark(4, 14, 11, Material.GOLD_BLOCK),
                        new VillageBlueprints.Landmark(4, 7, 12, Material.CYAN_TERRACOTTA),
                        new VillageBlueprints.Landmark(4, 9, 12, Material.LIGHT_BLUE_TERRACOTTA),
                        new VillageBlueprints.Landmark(4, 6, 12, Material.LANTERN),
                        new VillageBlueprints.Landmark(6, 11, 11, Material.LANTERN),
                        new VillageBlueprints.Landmark(8, 10, 11, Material.GOLD_BLOCK));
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

    // ---------- 泥砖民居（WEST） ----------
    private void mudHouse(int stage, VillageBuildKit k) {
        // 阶段 1：泥砖地 + 泥砖墙
        for (int z = 2; z <= 10; z++)
            for (int x = 2; x <= 10; x++)
                k.set(x, 1, z, (x == 2 || x == 10 || z == 2 || z == 10)
                        ? Material.MUD_BRICKS : Material.PACKED_MUD);
        for (int y = 2; y <= 3; y++)
            for (int z = 2; z <= 10; z++)
                for (int x = 2; x <= 10; x++)
                    if (x == 2 || x == 10 || z == 2 || z == 10) k.set(x, y, z, Material.MUD_BRICKS);
        k.set(6, 2, 10, Material.AIR);
        k.set(6, 3, 10, Material.AIR);
        if (stage == 1) return;

        // 阶段 2：平顶 + 外露木梁 + 泥砖半砖顶面
        for (int y = 2; y <= 4; y++)
            for (int z = 2; z <= 10; z++)
                for (int x = 2; x <= 10; x++)
                    if (x == 2 || x == 10 || z == 2 || z == 10) k.set(x, y, z, Material.MUD_BRICKS);
        k.set(6, 2, 10, Material.AIR);
        k.set(6, 3, 10, Material.AIR);
        for (int z = 2; z <= 10; z++)
            for (int x = 2; x <= 10; x++) {
                boolean edge = x == 2 || x == 10 || z == 2 || z == 10;
                if (edge) k.set(x, 5, z, Material.MUD_BRICKS);
                else k.slab(x, 5, z, Material.MUD_BRICK_SLAB, false);
            }
        for (int z : new int[]{4, 6, 8})
            for (int x = 1; x <= 11; x++) k.set(x, 6, z, Material.STRIPPED_OAK_LOG);
        if (stage == 2) return;

        // 阶段 3：尖拱门 + 彩帘门廊 + 灯笼
        k.stairs(5, 4, 10, Material.MUD_BRICK_STAIRS, BlockFace.EAST);
        k.stairs(7, 4, 10, Material.MUD_BRICK_STAIRS, BlockFace.WEST);
        k.stairs(6, 4, 10, Material.SANDSTONE_STAIRS, BlockFace.SOUTH);
        k.set(5, 2, 10, Material.RED_WOOL);
        k.set(5, 3, 10, Material.RED_WOOL);
        k.set(7, 2, 10, Material.RED_WOOL);
        k.set(7, 3, 10, Material.RED_WOOL);
        k.pillar(4, 11, 1, 3, Material.STRIPPED_OAK_LOG);
        k.pillar(8, 11, 1, 3, Material.STRIPPED_OAK_LOG);
        for (int x = 4; x <= 8; x++)
            k.set(x, 4, 11, x % 2 == 0 ? Material.RED_WOOL : Material.WHITE_WOOL);
        k.set(5, 3, 11, Material.WHITE_WOOL);
        k.set(6, 3, 11, Material.RED_WOOL);
        k.set(7, 3, 11, Material.WHITE_WOOL);
        for (int x : new int[]{2, 3, 4, 5, 6, 7, 8, 9, 10})
            for (int z : new int[]{2, 10}) k.slab(x, 6, z, Material.MUD_BRICK_SLAB, false);
        k.set(3, 3, 10, Material.LANTERN);
        k.set(9, 3, 10, Material.LANTERN);
        k.set(2, 3, 6, Material.LANTERN);
        k.set(10, 3, 6, Material.LANTERN);
    }

    // ---------- 商队驿站（EAST） ----------
    private void caravanserai(int stage, VillageBuildKit k) {
        // 阶段 1：围墙庭院
        for (int z = 1; z <= 11; z++)
            for (int x = 1; x <= 11; x++) {
                boolean edge = x == 1 || x == 11 || z == 1 || z == 11;
                k.set(x, 1, z, edge ? Material.COBBLESTONE : Material.SANDSTONE);
            }
        for (int y = 2; y <= 3; y++)
            for (int z = 1; z <= 11; z++)
                for (int x = 1; x <= 11; x++)
                    if (x == 1 || x == 11 || z == 1 || z == 11) k.set(x, y, z, Material.MUD_BRICKS);
        k.set(6, 2, 11, Material.AIR);
        k.set(6, 3, 11, Material.AIR);
        if (stage == 1) return;

        // 阶段 2：内院柱廊 + 拱券棚顶
        int[][] cols = {{2, 2}, {6, 2}, {10, 2}, {2, 6}, {10, 6}, {2, 10}, {6, 10}, {10, 10},
                {4, 2}, {8, 2}, {4, 10}, {8, 10}};
        for (int[] c : cols) k.pillar(c[0], c[1], 2, 3, Material.SANDSTONE);
        for (int z = 2; z <= 10; z++) {
            for (int x = 2; x <= 10; x++) {
                if (!(x == 2 || x == 10 || z == 2 || z == 10)) continue;
                if ((x + z) % 2 == 0)
                    k.stairs(x, 4, z, Material.SANDSTONE_STAIRS, outward(x, z, 2, 10));
                else k.slab(x, 4, z, Material.MUD_BRICK_SLAB, false);
            }
        }
        if (stage == 2) return;

        // 阶段 3：尖拱大门（绿松石镶边）+ 院中水池与灯
        for (int y = 1; y <= 4; y++) {
            k.set(5, y, 11, Material.SANDSTONE);
            k.set(7, y, 11, Material.SANDSTONE);
        }
        for (int y = 2; y <= 4; y++) {
            k.set(4, y, 11, Material.CYAN_TERRACOTTA);
            k.set(8, y, 11, Material.CYAN_TERRACOTTA);
        }
        k.set(5, 5, 11, Material.SANDSTONE_STAIRS);
        k.set(7, 5, 11, Material.SANDSTONE_STAIRS);
        k.set(6, 5, 11, Material.CHISELED_SANDSTONE);
        k.set(5, 6, 11, Material.CYAN_TERRACOTTA);
        k.set(7, 6, 11, Material.CYAN_TERRACOTTA);
        k.stairs(6, 6, 11, Material.SANDSTONE_STAIRS, BlockFace.SOUTH);
        // 水池：雕花砂岩池沿 + 水面 + 池沿一圈灯
        for (int z = 4; z <= 8; z++) {
            for (int x = 4; x <= 8; x++) {
                boolean edge = x == 4 || x == 8 || z == 4 || z == 8;
                if (edge) {
                    k.set(x, 1, z, Material.CHISELED_SANDSTONE);
                    k.set(x, 2, z, Material.CHISELED_SANDSTONE);
                } else {
                    k.set(x, 1, z, Material.WATER);
                }
            }
        }
        for (int[] p : new int[][]{{4, 3, 4}, {8, 3, 4}, {4, 3, 8}, {8, 3, 8}, {6, 3, 4}, {6, 3, 8}})
            k.set(p[0], p[1], p[2], Material.LANTERN);
    }

    // ---------- 香料巴扎（SOUTH） ----------
    private void bazaar(int stage, VillageBuildKit k) {
        // 阶段 1：六根木柱 + 木栅隔断 + 泥砖摊台
        for (int[] p : new int[][]{{2, 2}, {6, 2}, {10, 2}, {2, 10}, {6, 10}, {10, 10}})
            k.pillar(p[0], p[1], 1, 3, Material.STRIPPED_OAK_LOG);
        for (int[] p : new int[][]{{4, 2}, {8, 2}, {4, 10}, {8, 10}})
            k.pillar(p[0], p[1], 1, 2, Material.OAK_FENCE);
        for (int x : new int[]{2, 3, 4, 5, 7, 8, 9, 10}) {
            k.set(x, 1, 3, Material.MUD_BRICKS);
            k.set(x, 1, 9, Material.MUD_BRICKS);
        }
        if (stage == 1) return;

        // 阶段 2：整片拱顶棚（楼梯檐口 + 砂岩顶面）
        for (int z = 2; z <= 10; z++) {
            for (int x = 2; x <= 10; x++) {
                if (x == 2 || x == 10 || z == 2 || z == 10)
                    k.stairs(x, 4, z, Material.SANDSTONE_STAIRS, outward(x, z, 2, 10));
                else k.set(x, 4, z, Material.SANDSTONE);
            }
        }
        if (stage == 2) return;

        // 阶段 3：地毯摊台 + 黄羊毛帘 + 木桶 + 灯笼
        for (int x : new int[]{2, 3, 4, 5, 7, 8, 9, 10}) {
            k.set(x, 2, 3, Material.RED_CARPET);
            k.set(x, 2, 9, Material.RED_CARPET);
        }
        for (int x : new int[]{2, 3, 4, 5, 7, 8, 9, 10}) k.set(x, 3, 4, Material.YELLOW_WOOL);
        for (int x : new int[]{2, 3, 4, 5}) k.set(x, 3, 8, Material.YELLOW_WOOL);
        for (int[] p : new int[][]{{3, 1, 5}, {8, 1, 5}, {3, 1, 8}, {8, 1, 8}})
            k.set(p[0], p[1], p[2], Material.BARREL);
        for (int[] p : new int[][]{{6, 3, 4}, {6, 3, 6}, {6, 3, 8}, {2, 3, 6},
                {10, 3, 6}, {4, 3, 6}, {8, 3, 6}, {5, 3, 5}})
            k.set(p[0], p[1], p[2], Material.LANTERN);
    }

    // ---------- 绿松石门楼（NORTH 奇观） ----------
    private void turquoiseGate(int stage, VillageBuildKit k) {
        // 阶段 1：砖石高台
        for (int z = 3; z <= 13; z++)
            for (int x = 3; x <= 13; x++) {
                boolean edge = x == 3 || x == 13 || z == 3 || z == 13;
                k.set(x, 1, z, edge ? Material.SANDSTONE : Material.MUD_BRICKS);
            }
        for (int x = 6; x <= 10; x++) k.stairs(x, 1, 14, Material.SANDSTONE_STAIRS, BlockFace.SOUTH);
        if (stage == 1) return;

        // 阶段 2：厚墙 + 高大尖拱（雕花砂岩拱柱、绿松石镶边）
        for (int z : new int[]{10, 11}) {
            for (int y = 2; y <= 10; y++)
                for (int x = 3; x <= 13; x++) k.set(x, y, z, Material.MUD_BRICKS);
            for (int y = 2; y <= 10; y++) {
                k.set(5, y, z, Material.CYAN_TERRACOTTA);
                k.set(11, y, z, Material.CYAN_TERRACOTTA);
            }
            for (int y = 2; y <= 9; y++) {
                k.set(6, y, z, Material.CHISELED_SANDSTONE);
                k.set(10, y, z, Material.CHISELED_SANDSTONE);
            }
            for (int y = 2; y <= 7; y++)
                for (int x = 7; x <= 9; x++) k.set(x, y, z, Material.AIR);
            k.set(8, 8, z, Material.AIR);
            k.stairs(7, 8, z, Material.SANDSTONE_STAIRS, BlockFace.EAST);
            k.stairs(9, 8, z, Material.SANDSTONE_STAIRS, BlockFace.WEST);
            k.stairs(8, 9, z, Material.SANDSTONE_STAIRS, BlockFace.SOUTH);
        }
        if (stage == 2) return;

        // 阶段 3：左右对称双塔（绿松石/淡蓝陶瓦灯带 + 金顶）+ 墙顶灯 + 金色徽
        for (int tx : new int[]{3, 11}) {
            for (int y = 2; y <= 13; y++) {
                for (int z = 10; z <= 12; z++) {
                    for (int x = tx; x <= tx + 2; x++) {
                        boolean corner = (x == tx || x == tx + 2) && (z == 10 || z == 12);
                        boolean edge = x == tx || x == tx + 2 || z == 10 || z == 12;
                        if (!edge) continue;
                        Material m;
                        if (corner) m = Material.SANDSTONE;
                        else if (y == 7 || y == 11) m = Material.CYAN_TERRACOTTA;
                        else if (y == 9) m = Material.LIGHT_BLUE_TERRACOTTA;
                        else m = Material.MUD_BRICKS;
                        k.set(x, y, z, m);
                    }
                }
            }
            k.set(tx + 1, 6, 12, Material.LANTERN);
            k.set(tx + 1, 10, 12, Material.LANTERN);
            k.set(tx, 6, 11, Material.LANTERN);
            k.set(tx + 2, 6, 11, Material.LANTERN);
            for (int z = 10; z <= 12; z++) {
                for (int x = tx; x <= tx + 2; x++) {
                    if (x == tx + 1 && z == 11) k.set(x, 14, z, Material.GOLD_BLOCK);
                    else k.stairs(x, 14, z, Material.SANDSTONE_STAIRS, outwardRect(x, z, tx, tx + 2, 10, 12));
                }
            }
        }
        k.set(8, 10, 11, Material.GOLD_BLOCK);
        k.set(8, 10, 10, Material.GOLD_BLOCK);
        for (int x : new int[]{6, 7, 9, 10}) k.set(x, 11, 11, Material.LANTERN);
    }
}
