package site.zefx.jianghu;

import org.bukkit.Material;
import org.bukkit.block.BlockFace;

import java.util.List;

/** 因纽特建筑：雪屋、草皮长屋、冰窖鱼架、极光冰塔。雪砖/冰/草皮/木架 + 暖灯。 */
final class InuitBuildings implements VillageBlueprints.VillageBuilder {

    @Override
    public void build(VillageBlueprints.ProjectDef def, int stage, VillageBuildKit k) {
        switch (def.id) {
            case "igloo" -> igloo(stage, k);
            case "turf_house" -> turfHouse(stage, k);
            case "fish_rack" -> fishRack(stage, k);
            case "ice_spire" -> iceSpire(stage, k);
            default -> throw new IllegalArgumentException("未知因纽特项目：" + def.id);
        }
    }

    @Override
    public List<VillageBlueprints.Landmark> landmarks(int projectIndex, int stage) {
        if (stage < 1 || stage > 3) throw new IllegalArgumentException("阶段只能是 1..3");
        return switch (projectIndex) {
            case 0 -> switch (stage) {
                case 1 -> List.of(
                        new VillageBlueprints.Landmark(2, 1, 6, Material.SNOW_BLOCK),
                        new VillageBlueprints.Landmark(6, 1, 11, Material.PACKED_ICE),
                        new VillageBlueprints.Landmark(5, 2, 11, Material.SNOW_BLOCK));
                case 2 -> List.of(
                        new VillageBlueprints.Landmark(5, 3, 12, Material.BLUE_ICE),
                        new VillageBlueprints.Landmark(6, 2, 12, Material.BLUE_ICE),
                        new VillageBlueprints.Landmark(4, 1, 1, Material.SNOW_BLOCK),
                        new VillageBlueprints.Landmark(1, 1, 4, Material.PACKED_ICE));
                default -> List.of(
                        new VillageBlueprints.Landmark(6, 2, 12, Material.BROWN_WOOL),
                        new VillageBlueprints.Landmark(5, 4, 10, Material.SPRUCE_PLANKS),
                        new VillageBlueprints.Landmark(4, 4, 12, Material.LANTERN),
                        new VillageBlueprints.Landmark(3, 1, 1, Material.SNOW_BLOCK),
                        new VillageBlueprints.Landmark(5, 3, 12, Material.BLUE_ICE),
                        new VillageBlueprints.Landmark(6, 1, 11, Material.PACKED_ICE));
            };
            case 1 -> switch (stage) {
                case 1 -> List.of(
                        new VillageBlueprints.Landmark(5, 1, 5, Material.COBBLESTONE),
                        new VillageBlueprints.Landmark(1, 3, 2, Material.SPRUCE_LOG),
                        new VillageBlueprints.Landmark(2, 4, 2, Material.STRIPPED_SPRUCE_LOG),
                        new VillageBlueprints.Landmark(2, 2, 2, Material.COBBLESTONE));
                case 2 -> List.of(
                        new VillageBlueprints.Landmark(2, 5, 2, Material.GRASS_BLOCK),
                        new VillageBlueprints.Landmark(3, 5, 2, Material.MOSS_BLOCK),
                        new VillageBlueprints.Landmark(1, 5, 4, Material.SPRUCE_PLANKS),
                        new VillageBlueprints.Landmark(5, 1, 5, Material.COBBLESTONE));
                default -> List.of(
                        new VillageBlueprints.Landmark(4, 3, 12, Material.BROWN_WOOL),
                        new VillageBlueprints.Landmark(5, 1, 11, Material.SPRUCE_PLANKS),
                        new VillageBlueprints.Landmark(2, 1, 11, Material.COBBLESTONE),
                        new VillageBlueprints.Landmark(5, 3, 12, Material.LANTERN),
                        new VillageBlueprints.Landmark(2, 5, 2, Material.GRASS_BLOCK),
                        new VillageBlueprints.Landmark(1, 3, 2, Material.SPRUCE_LOG));
            };
            case 2 -> switch (stage) {
                case 1 -> List.of(
                        new VillageBlueprints.Landmark(2, 1, 2, Material.PACKED_ICE),
                        new VillageBlueprints.Landmark(2, 1, 8, Material.SPRUCE_FENCE),
                        new VillageBlueprints.Landmark(3, 3, 8, Material.SPRUCE_PLANKS));
                case 2 -> List.of(
                        new VillageBlueprints.Landmark(6, 1, 1, Material.SNOW_BLOCK),
                        new VillageBlueprints.Landmark(7, 1, 2, Material.SPRUCE_PLANKS),
                        new VillageBlueprints.Landmark(6, 4, 1, Material.SPRUCE_SLAB),
                        new VillageBlueprints.Landmark(9, 3, 1, Material.SNOW_BLOCK));
                default -> List.of(
                        new VillageBlueprints.Landmark(3, 2, 8, Material.DRIED_KELP_BLOCK),
                        new VillageBlueprints.Landmark(2, 1, 11, Material.SPRUCE_FENCE),
                        new VillageBlueprints.Landmark(7, 1, 6, Material.PACKED_ICE),
                        new VillageBlueprints.Landmark(2, 4, 8, Material.LANTERN),
                        new VillageBlueprints.Landmark(6, 1, 1, Material.SNOW_BLOCK),
                        new VillageBlueprints.Landmark(3, 3, 11, Material.SPRUCE_PLANKS));
            };
            case 3 -> switch (stage) {
                case 1 -> List.of(
                        new VillageBlueprints.Landmark(3, 1, 3, Material.STONE_BRICKS),
                        new VillageBlueprints.Landmark(6, 1, 6, Material.PACKED_ICE),
                        new VillageBlueprints.Landmark(4, 2, 4, Material.SNOW_BLOCK));
                case 2 -> List.of(
                        new VillageBlueprints.Landmark(8, 6, 6, Material.BLUE_ICE),
                        new VillageBlueprints.Landmark(7, 3, 6, Material.PACKED_ICE),
                        new VillageBlueprints.Landmark(6, 3, 6, Material.SNOW_BLOCK),
                        new VillageBlueprints.Landmark(8, 7, 6, Material.SPRUCE_PLANKS));
                default -> List.of(
                        new VillageBlueprints.Landmark(7, 18, 8, Material.SEA_LANTERN),
                        new VillageBlueprints.Landmark(6, 17, 6, Material.BLUE_ICE),
                        new VillageBlueprints.Landmark(8, 17, 8, Material.SNOW_BLOCK),
                        new VillageBlueprints.Landmark(8, 18, 6, Material.IRON_BARS),
                        new VillageBlueprints.Landmark(6, 20, 6, Material.LANTERN),
                        new VillageBlueprints.Landmark(8, 15, 6, Material.LANTERN),
                        new VillageBlueprints.Landmark(7, 3, 6, Material.PACKED_ICE),
                        new VillageBlueprints.Landmark(8, 7, 6, Material.SPRUCE_PLANKS));
            };
            default -> throw new IllegalArgumentException("项目序号超出范围：" + projectIndex);
        };
    }

    private static boolean isCorner(int x, int z, int minX, int maxX, int minZ, int maxZ) {
        return (x == minX || x == maxX) && (z == minZ || z == maxZ);
    }

    // ---------- 雪屋（WEST） ----------
    private void igloo(int stage, VillageBuildKit k) {
        // 阶段 1：雪砖穹顶 + 冰槽入口通道
        k.dome(6, 6, 1, 4.0, Material.SNOW_BLOCK, Material.SNOW_BLOCK, null);
        for (int z = 3; z <= 9; z++)
            for (int x = 3; x <= 9; x++) k.set(x, 1, z, Material.SNOW_BLOCK);
        // 入口通道 x5..7, z10..12
        for (int z = 10; z <= 12; z++) {
            for (int y = 1; y <= 2; y++) {
                k.set(5, y, z, Material.SNOW_BLOCK);
                k.set(7, y, z, Material.SNOW_BLOCK);
            }
            for (int x = 5; x <= 7; x++) k.set(x, 3, z, Material.SNOW_BLOCK);
        }
        for (int z = 10; z <= 12; z++) k.set(6, 1, z, Material.PACKED_ICE);
        k.set(6, 1, 9, Material.PACKED_ICE);
        k.set(5, 1, 12, Material.PACKED_ICE);
        k.set(7, 1, 12, Material.PACKED_ICE);
        k.set(6, 2, 10, Material.AIR);
        if (stage == 1) return;

        // 阶段 2：蓝冰拱门 + 外侧冰砖 + 雪挡风墙
        for (int x = 5; x <= 7; x++) k.set(x, 3, 12, Material.BLUE_ICE);
        k.set(5, 2, 12, Material.BLUE_ICE);
        k.set(7, 2, 12, Material.BLUE_ICE);
        k.set(6, 2, 12, Material.BLUE_ICE);
        k.set(4, 1, 12, Material.BLUE_ICE);
        k.set(8, 1, 12, Material.BLUE_ICE);
        for (int z = 4; z <= 8; z++) k.set(1, 1, z, Material.PACKED_ICE);
        for (int z = 5; z <= 7; z++) k.set(11, 1, z, Material.PACKED_ICE);
        for (int x = 4; x <= 8; x++) {
            k.set(x, 1, 1, Material.SNOW_BLOCK);
            k.set(x, 2, 1, Material.SNOW_BLOCK);
        }
        if (stage == 2) return;

        // 阶段 3：兽皮门帘棚 + 木箱 + 暖灯 + 雪堆
        k.set(6, 2, 12, Material.BROWN_WOOL);
        k.set(4, 2, 12, Material.BROWN_WOOL);
        k.set(8, 2, 12, Material.BROWN_WOOL);
        k.set(4, 3, 12, Material.BROWN_WOOL);
        k.set(8, 3, 12, Material.BROWN_WOOL);
        for (int x = 5; x <= 7; x++) k.set(x, 4, 12, Material.BROWN_WOOL);
        for (int z = 11; z <= 12; z++) {
            k.set(4, 1, z, Material.BROWN_WOOL);
            k.set(8, 1, z, Material.BROWN_WOOL);
        }
        k.set(4, 2, 11, Material.BROWN_WOOL);
        k.set(8, 2, 11, Material.BROWN_WOOL);
        for (int x = 5; x <= 7; x++) k.set(x, 4, 10, Material.SPRUCE_PLANKS);
        k.set(5, 4, 11, Material.SPRUCE_PLANKS);
        k.set(7, 4, 11, Material.SPRUCE_PLANKS);
        for (int z = 2; z <= 3; z++) {
            k.set(1, 1, z, Material.SPRUCE_PLANKS);
            k.set(1, 2, z, Material.SPRUCE_PLANKS);
        }
        k.set(1, 1, 9, Material.SPRUCE_PLANKS);
        k.set(1, 2, 9, Material.SPRUCE_PLANKS);
        k.set(1, 1, 10, Material.SPRUCE_PLANKS);
        k.set(4, 4, 12, Material.LANTERN);
        k.set(8, 4, 12, Material.LANTERN);
        k.set(4, 3, 11, Material.LANTERN);
        k.set(8, 3, 11, Material.LANTERN);
        k.set(3, 1, 1, Material.SNOW_BLOCK);
        k.set(9, 1, 1, Material.SNOW_BLOCK);
        k.set(3, 2, 1, Material.SNOW_BLOCK);
        k.set(9, 2, 1, Material.SNOW_BLOCK);
        for (int x = 5; x <= 7; x++) k.set(x, 3, 1, Material.SNOW_BLOCK);
    }

    // ---------- 草皮长屋（EAST） ----------
    private void turfHouse(int stage, VillageBuildKit k) {
        // 阶段 1：石基 + 原木柱框 + 去皮原木顶梁
        for (int z = 2; z <= 10; z++)
            for (int x = 1; x <= 11; x++) k.set(x, 1, z, Material.COBBLESTONE);
        for (int z = 2; z <= 10; z++)
            for (int x = 1; x <= 11; x++)
                if (x == 1 || x == 11 || z == 2 || z == 10) k.set(x, 2, z, Material.COBBLESTONE);
        k.set(6, 2, 10, Material.AIR);
        int[][] posts = {{1, 2}, {4, 2}, {8, 2}, {11, 2}, {1, 10}, {4, 10}, {8, 10}, {11, 10}};
        for (int[] p : posts) k.pillar(p[0], p[1], 2, 4, Material.SPRUCE_LOG);
        for (int z = 2; z <= 10; z++) {
            for (int x = 1; x <= 11; x++) {
                if (!(x == 1 || x == 11 || z == 2 || z == 10)) continue;
                boolean post = false;
                for (int[] p : posts) if (p[0] == x && p[1] == z) post = true;
                if (!post) k.set(x, 4, z, Material.STRIPPED_SPRUCE_LOG);
            }
        }
        if (stage == 1) return;

        // 阶段 2：木板墙 + 草皮/苔藓阶梯屋顶 + 木板山墙
        for (int z = 2; z <= 10; z++) {
            for (int x = 1; x <= 11; x++) {
                if (!(x == 1 || x == 11 || z == 2 || z == 10)) continue;
                boolean post = false;
                for (int[] p : posts) if (p[0] == x && p[1] == z) post = true;
                if (!post) k.set(x, 3, z, Material.SPRUCE_PLANKS);
            }
        }
        k.set(6, 3, 10, Material.AIR);
        for (int i = 0; i <= 4; i++) {
            int y = 5 + i;
            int zN = 2 + i, zS = 10 - i;
            for (int x = 1; x <= 11; x++) {
                Material m = ((x + i) % 3 == 0) ? Material.MOSS_BLOCK : Material.GRASS_BLOCK;
                k.set(x, y, zN, m);
                if (zS != zN) k.set(x, y, zS, m);
            }
        }
        for (int x : new int[]{1, 11}) {
            for (int z = 2; z <= 10; z++) {
                int roofY = 5 + Math.min(z - 2, 10 - z);
                for (int y = 5; y < roofY; y++) k.set(x, y, z, Material.SPRUCE_PLANKS);
            }
        }
        if (stage == 2) return;

        // 阶段 3：门廊兽皮棚 + 木甲板 + 石灶 + 灯
        for (int z = 11; z <= 12; z++)
            for (int x = 4; x <= 8; x++) k.set(x, 1, z, Material.SPRUCE_PLANKS);
        k.pillar(5, 11, 2, 3, Material.SPRUCE_LOG);
        k.pillar(7, 11, 2, 3, Material.SPRUCE_LOG);
        k.pillar(4, 11, 2, 3, Material.SPRUCE_PLANKS);
        k.pillar(8, 11, 2, 3, Material.SPRUCE_PLANKS);
        for (int z = 11; z <= 12; z++)
            for (int x = 4; x <= 8; x++) k.set(x, 4, z, Material.BROWN_WOOL);
        k.set(4, 3, 12, Material.BROWN_WOOL);
        k.set(8, 3, 12, Material.BROWN_WOOL);
        // 石灶（x1..3, z11..12）
        for (int z = 11; z <= 12; z++)
            for (int x = 1; x <= 3; x++) k.set(x, 1, z, Material.COBBLESTONE);
        for (int y = 2; y <= 3; y++)
            for (int x = 1; x <= 3; x++) k.set(x, y, 11, Material.COBBLESTONE);
        k.set(2, 2, 12, Material.LANTERN);
        k.set(5, 3, 12, Material.LANTERN);
        k.set(7, 3, 12, Material.LANTERN);
        k.set(6, 3, 11, Material.LANTERN);
    }

    // ---------- 冰窖鱼架（SOUTH） ----------
    private void fishRack(int stage, VillageBuildKit k) {
        // 阶段 1：冰槽 + 两排木架
        for (int z = 2; z <= 5; z++)
            for (int x = 2; x <= 5; x++) {
                boolean edge = x == 2 || x == 5 || z == 2 || z == 5;
                k.set(x, 1, z, edge ? Material.PACKED_ICE : Material.WATER);
            }
        for (int[] p : new int[][]{{2, 8}, {6, 8}, {10, 8}})
            k.pillar(p[0], p[1], 1, 3, Material.SPRUCE_FENCE);
        for (int x : new int[]{3, 4, 5, 7, 8, 9}) k.set(x, 3, 8, Material.SPRUCE_PLANKS);
        k.pillar(8, 4, 1, 3, Material.SPRUCE_FENCE);
        k.pillar(11, 4, 1, 3, Material.SPRUCE_FENCE);
        for (int x = 9; x <= 10; x++) {
            k.set(x, 2, 4, Material.SPRUCE_PLANKS);
            k.set(x, 3, 4, Material.SPRUCE_PLANKS);
        }
        if (stage == 1) return;

        // 阶段 2：雪墙储棚 + 木板地 + 半砖顶
        for (int y = 1; y <= 3; y++) {
            for (int z = 1; z <= 3; z++) {
                for (int x = 6; x <= 11; x++) {
                    if (!(x == 6 || x == 11 || z == 1 || z == 3)) continue;
                    k.set(x, y, z, Material.SNOW_BLOCK);
                }
            }
        }
        k.set(8, 1, 3, Material.AIR);
        k.set(8, 2, 3, Material.AIR);
        for (int x = 7; x <= 10; x++) k.set(x, 1, 2, Material.SPRUCE_PLANKS);
        for (int z = 1; z <= 3; z++)
            for (int x = 6; x <= 11; x++) k.slab(x, 4, z, Material.SPRUCE_SLAB, false);
        if (stage == 2) return;

        // 阶段 3：风干鱼架 + 更多鱼干 + 冰砖储台 + 灯
        for (int[] p : new int[][]{{2, 11}, {6, 11}, {10, 11}})
            k.pillar(p[0], p[1], 1, 3, Material.SPRUCE_FENCE);
        for (int x : new int[]{3, 4, 5, 7, 8, 9}) k.set(x, 3, 11, Material.SPRUCE_PLANKS);
        for (int x : new int[]{3, 4, 5}) k.set(x, 2, 8, Material.DRIED_KELP_BLOCK);
        for (int x : new int[]{3, 4, 5, 7, 8}) k.set(x, 2, 11, Material.DRIED_KELP_BLOCK);
        for (int z = 5; z <= 7; z++)
            for (int x = 7; x <= 10; x++) k.set(x, 1, z, Material.PACKED_ICE);
        for (int[] p : new int[][]{{2, 4, 8}, {6, 4, 8}, {10, 4, 8}, {2, 4, 11}, {6, 4, 11}, {10, 4, 11}})
            k.set(p[0], p[1], p[2], Material.LANTERN);
    }

    // ---------- 极光冰塔（NORTH 奇观） ----------
    private void iceSpire(int stage, VillageBuildKit k) {
        // 阶段 1：双层冰台石基
        for (int z = 3; z <= 13; z++)
            for (int x = 3; x <= 13; x++) {
                boolean edge = x == 3 || x == 13 || z == 3 || z == 13;
                k.set(x, 1, z, edge ? Material.STONE_BRICKS : Material.PACKED_ICE);
            }
        for (int z = 4; z <= 12; z++)
            for (int x = 4; x <= 12; x++) {
                boolean edge = x == 4 || x == 12 || z == 4 || z == 12;
                k.set(x, 2, z, edge ? Material.SNOW_BLOCK : Material.PACKED_ICE);
            }
        if (stage == 1) return;

        // 阶段 2：5×5 螺旋冰塔（蓝冰带 + 雪角 + 木板窗）
        for (int y = 3; y <= 16; y++) {
            for (int z = 6; z <= 10; z++) {
                for (int x = 6; x <= 10; x++) {
                    if (!(x == 6 || x == 10 || z == 6 || z == 10)) continue;
                    Material m;
                    if (y == 6 || y == 10 || y == 14) m = Material.BLUE_ICE;
                    else if (isCorner(x, z, 6, 10, 6, 10)) m = Material.SNOW_BLOCK;
                    else m = Material.PACKED_ICE;
                    k.set(x, y, z, m);
                }
            }
        }
        for (int y : new int[]{7, 9, 11, 13}) {
            k.set(8, y, 6, Material.SPRUCE_PLANKS);
            k.set(8, y, 10, Material.SPRUCE_PLANKS);
            k.set(6, y, 8, Material.SPRUCE_PLANKS);
            k.set(10, y, 8, Material.SPRUCE_PLANKS);
        }
        if (stage == 2) return;

        // 阶段 3：冰晶灯冠（蓝冰基 + 四角冰晶 + 海晶灯 + 铁栏杆天线 + 灯）
        for (int z = 6; z <= 10; z++)
            for (int x = 6; x <= 10; x++) {
                boolean edge = x == 6 || x == 10 || z == 6 || z == 10;
                k.set(x, 17, z, edge ? Material.BLUE_ICE : Material.SNOW_BLOCK);
            }
        for (int[] c : new int[][]{{6, 6}, {6, 10}, {10, 6}, {10, 10}}) {
            k.set(c[0], 18, c[1], Material.BLUE_ICE);
            k.set(c[0], 19, c[1], Material.SNOW_BLOCK);
            k.set(c[0], 20, c[1], Material.LANTERN);
        }
        for (int[] p : new int[][]{{8, 6}, {8, 10}, {6, 8}, {10, 8}})
            k.set(p[0], 18, p[1], Material.IRON_BARS);
        // 中央 3×3 晶体
        k.set(8, 18, 8, Material.SNOW_BLOCK);
        for (int[] p : new int[][]{{7, 7}, {7, 9}, {9, 7}, {9, 9}}) k.set(p[0], 18, p[1], Material.SNOW_BLOCK);
        for (int[] p : new int[][]{{7, 8}, {9, 8}, {8, 7}, {8, 9}}) k.set(p[0], 18, p[1], Material.SEA_LANTERN);
        for (int z = 7; z <= 9; z++)
            for (int x = 7; x <= 9; x++) {
                if (x == 8 && z == 8) k.set(x, 19, z, Material.BLUE_ICE);
                else k.set(x, 19, z, Material.SNOW_BLOCK);
            }
        k.set(8, 20, 8, Material.BLUE_ICE);
        for (int[] p : new int[][]{{8, 7}, {8, 9}, {7, 8}, {9, 8}}) k.set(p[0], 20, p[1], Material.SEA_LANTERN);
        for (int[] c : new int[][]{{7, 7}, {7, 9}, {9, 7}, {9, 9}}) {
            k.set(c[0], 20, c[1], Material.IRON_BARS);
            k.set(c[0], 21, c[1], Material.IRON_BARS);
        }
        k.set(8, 21, 8, Material.SNOW_BLOCK);
        k.set(8, 15, 6, Material.LANTERN);
        k.set(8, 15, 10, Material.LANTERN);
        k.set(6, 15, 8, Material.LANTERN);
        k.set(10, 15, 8, Material.LANTERN);
    }
}
