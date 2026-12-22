package site.zefx.jianghu;

import org.bukkit.Material;
import org.bukkit.block.BlockFace;

import java.util.List;

/** 诺曼建筑样板：木筋农舍、石砌礼拜堂、木棚集市、石堡。4 项目 × 3 阶段累积画。 */
final class NormanBuildings implements VillageBlueprints.VillageBuilder {

    @Override
    public void build(VillageBlueprints.ProjectDef def, int stage, VillageBuildKit k) {
        switch (def.id) {
            case "farmhouse" -> farmhouse(stage, k);
            case "chapel" -> chapel(stage, k);
            case "market" -> market(stage, k);
            case "castle" -> castle(stage, k);
            default -> throw new IllegalArgumentException("未知诺曼项目：" + def.id);
        }
    }

    @Override
    public List<VillageBlueprints.Landmark> landmarks(int projectIndex, int stage) {
        if (stage < 1 || stage > 3) throw new IllegalArgumentException("阶段只能是 1..3");
        return switch (projectIndex) {
            case 0 -> switch (stage) {
                case 1 -> List.of(
                        new VillageBlueprints.Landmark(3, 2, 3, Material.STRIPPED_OAK_LOG),
                        new VillageBlueprints.Landmark(6, 1, 3, Material.COBBLESTONE));
                case 2 -> List.of(
                        new VillageBlueprints.Landmark(5, 2, 3, Material.WHITE_TERRACOTTA),
                        new VillageBlueprints.Landmark(4, 3, 3, Material.GLASS_PANE),
                        new VillageBlueprints.Landmark(3, 2, 3, Material.STRIPPED_OAK_LOG));
                default -> List.of(
                        new VillageBlueprints.Landmark(3, 6, 6, Material.RED_STAINED_GLASS_PANE),
                        new VillageBlueprints.Landmark(2, 5, 2, Material.DARK_OAK_STAIRS),
                        new VillageBlueprints.Landmark(5, 1, 2, Material.HAY_BLOCK),
                        new VillageBlueprints.Landmark(5, 2, 3, Material.TORCH));
            };
            case 1 -> switch (stage) {
                case 1 -> List.of(
                        new VillageBlueprints.Landmark(3, 2, 2, Material.STRIPPED_OAK_LOG),
                        new VillageBlueprints.Landmark(6, 1, 5, Material.STONE_BRICKS));
                case 2 -> List.of(
                        new VillageBlueprints.Landmark(3, 3, 5, Material.GLASS_PANE),
                        new VillageBlueprints.Landmark(2, 5, 1, Material.DARK_OAK_STAIRS),
                        new VillageBlueprints.Landmark(5, 2, 2, Material.STONE_BRICKS));
                default -> List.of(
                        new VillageBlueprints.Landmark(6, 6, 11, Material.WHITE_STAINED_GLASS_PANE),
                        new VillageBlueprints.Landmark(6, 10, 10, Material.BELL),
                        new VillageBlueprints.Landmark(5, 11, 9, Material.DARK_OAK_SLAB),
                        new VillageBlueprints.Landmark(2, 1, 2, Material.TORCH));
            };
            case 2 -> switch (stage) {
                case 1 -> List.of(
                        new VillageBlueprints.Landmark(2, 1, 2, Material.STRIPPED_OAK_LOG),
                        new VillageBlueprints.Landmark(3, 1, 3, Material.OAK_FENCE),
                        new VillageBlueprints.Landmark(4, 1, 4, Material.OAK_PLANKS));
                case 2 -> List.of(
                        new VillageBlueprints.Landmark(3, 3, 3, Material.OAK_SLAB),
                        new VillageBlueprints.Landmark(5, 3, 4, Material.WHITE_WOOL),
                        new VillageBlueprints.Landmark(4, 2, 3, Material.OAK_PLANKS));
                default -> List.of(
                        new VillageBlueprints.Landmark(3, 3, 3, Material.RED_WOOL),
                        new VillageBlueprints.Landmark(4, 3, 3, Material.WHITE_WOOL),
                        new VillageBlueprints.Landmark(4, 1, 4, Material.BARREL),
                        new VillageBlueprints.Landmark(2, 4, 2, Material.TORCH));
            };
            case 3 -> switch (stage) {
                case 1 -> List.of(
                        new VillageBlueprints.Landmark(2, 1, 8, Material.COBBLESTONE),
                        new VillageBlueprints.Landmark(3, 3, 2, Material.STONE_BRICKS),
                        new VillageBlueprints.Landmark(8, 1, 15, Material.STONE_BRICK_STAIRS));
                case 2 -> List.of(
                        new VillageBlueprints.Landmark(5, 2, 5, Material.STRIPPED_OAK_LOG),
                        new VillageBlueprints.Landmark(7, 5, 7, Material.DEEPSLATE_BRICKS),
                        new VillageBlueprints.Landmark(8, 12, 8, Material.DARK_OAK_PLANKS),
                        new VillageBlueprints.Landmark(3, 5, 2, Material.STONE_BRICKS));
                default -> List.of(
                        new VillageBlueprints.Landmark(2, 7, 2, Material.STONE_BRICK_SLAB),
                        new VillageBlueprints.Landmark(5, 9, 5, Material.STONE_BRICK_SLAB),
                        new VillageBlueprints.Landmark(6, 5, 11, Material.WHITE_STAINED_GLASS_PANE),
                        new VillageBlueprints.Landmark(6, 12, 6, Material.DARK_OAK_STAIRS),
                        new VillageBlueprints.Landmark(7, 1, 15, Material.TORCH));
            };
            default -> throw new IllegalArgumentException("项目序号超出范围：" + projectIndex);
        };
    }

    // ---------- 木筋农舍（WEST） ----------
    private static final int[][] FARM_CORNERS = {{3, 3}, {9, 3}, {3, 9}, {9, 9}};

    private void farmhouse(int stage, VillageBuildKit k) {
        // 阶段 1：石基圈 + 木板地 + 四角木柱
        for (int z = 3; z <= 9; z++) {
            for (int x = 3; x <= 9; x++) {
                boolean edge = x == 3 || x == 9 || z == 3 || z == 9;
                k.set(x, 1, z, edge ? Material.COBBLESTONE : Material.OAK_PLANKS);
            }
        }
        for (int[] c : FARM_CORNERS) k.pillar(c[0], c[1], 2, 3, Material.STRIPPED_OAK_LOG);
        if (stage == 1) return;

        // 阶段 2：白灰墙 + 木框 + 玻璃窗
        for (int y = 2; y <= 4; y++) {
            for (int z = 3; z <= 9; z++) {
                for (int x = 3; x <= 9; x++) {
                    if (!(x == 3 || x == 9 || z == 3 || z == 9)) continue;
                    boolean corner = (x == 3 || x == 9) && (z == 3 || z == 9);
                    if (corner || y == 4) k.set(x, y, z, Material.STRIPPED_OAK_LOG);
                    else k.set(x, y, z, Material.WHITE_TERRACOTTA);
                }
            }
        }
        k.set(6, 2, 3, Material.OAK_PLANKS);
        k.set(6, 3, 3, Material.OAK_PLANKS);
        int[][] panes = {{4, 3, 3}, {8, 3, 3}, {3, 3, 5}, {3, 3, 7}, {9, 3, 5}, {9, 3, 7}, {4, 3, 9}, {8, 3, 9}};
        for (int[] p : panes) k.set(p[0], p[1], p[2], Material.GLASS_PANE);
        if (stage == 2) return;

        // 阶段 3：山墙 + 彩窗 + 深色斜顶 + 干草 + 火把 + 烟囱
        for (int xG : new int[]{3, 9}) {
            for (int z = 3; z <= 9; z++) {
                int roofY = 5 + Math.min(z - 2, 10 - z);
                for (int y = 5; y < roofY; y++) k.set(xG, y, z, Material.WHITE_TERRACOTTA);
            }
            k.set(xG, 5, 6, Material.WHITE_STAINED_GLASS_PANE);
            k.set(xG, 6, 5, Material.RED_STAINED_GLASS_PANE);
            k.set(xG, 6, 6, Material.RED_STAINED_GLASS_PANE);
            k.set(xG, 6, 7, Material.RED_STAINED_GLASS_PANE);
            k.set(xG, 7, 6, Material.WHITE_STAINED_GLASS_PANE);
            k.set(xG, 8, 6, Material.WHITE_STAINED_GLASS_PANE);
        }
        k.gableRoof(2, 2, 10, 10, 5, Material.DARK_OAK_STAIRS, Material.STRIPPED_OAK_LOG);
        // 正面/侧面白色彩窗、背面红彩窗
        k.set(4, 3, 3, Material.WHITE_STAINED_GLASS_PANE);
        k.set(8, 3, 3, Material.WHITE_STAINED_GLASS_PANE);
        k.set(3, 3, 5, Material.WHITE_STAINED_GLASS_PANE);
        k.set(3, 3, 7, Material.WHITE_STAINED_GLASS_PANE);
        k.set(9, 3, 5, Material.WHITE_STAINED_GLASS_PANE);
        k.set(9, 3, 7, Material.WHITE_STAINED_GLASS_PANE);
        k.set(5, 3, 3, Material.RED_STAINED_GLASS_PANE);
        k.set(7, 3, 3, Material.RED_STAINED_GLASS_PANE);
        k.set(5, 3, 9, Material.RED_STAINED_GLASS_PANE);
        k.set(7, 3, 9, Material.RED_STAINED_GLASS_PANE);
        // 门口干草
        int[][] hay = {{4, 1, 2}, {5, 1, 2}, {7, 1, 2}, {8, 1, 2}, {4, 2, 2}, {8, 2, 2}};
        for (int[] h : hay) k.set(h[0], h[1], h[2], Material.HAY_BLOCK);
        // 火把
        int[][] torches = {{5, 2, 3}, {7, 2, 3}, {4, 2, 9}, {8, 2, 9}, {3, 2, 5}, {9, 2, 5}};
        for (int[] t : torches) k.set(t[0], t[1], t[2], Material.TORCH);
        // 烟囱
        k.pillar(8, 7, 5, 10, Material.COBBLESTONE);
    }

    // ---------- 石砌礼拜堂（EAST） ----------
    private static final int[][] CHAPEL_CORNERS = {{3, 2}, {9, 2}, {3, 8}, {9, 8}};
    private static final int[][] TOWER_CORNERS = {{5, 9}, {7, 9}, {5, 11}, {7, 11}};

    private void chapel(int stage, VillageBuildKit k) {
        // 阶段 1：中殿地面 + 塔基 + 木柱
        for (int z = 2; z <= 8; z++) {
            for (int x = 3; x <= 9; x++) {
                boolean edge = x == 3 || x == 9 || z == 2 || z == 8;
                k.set(x, 1, z, edge ? Material.COBBLESTONE : Material.STONE_BRICKS);
            }
        }
        for (int x = 5; x <= 7; x++)
            for (int z = 9; z <= 11; z++) k.set(x, 1, z, Material.STONE_BRICKS);
        for (int[] c : CHAPEL_CORNERS) k.pillar(c[0], c[1], 2, 3, Material.STRIPPED_OAK_LOG);
        for (int[] c : TOWER_CORNERS) k.pillar(c[0], c[1], 2, 3, Material.STRIPPED_OAK_LOG);
        if (stage == 1) return;

        // 阶段 2：中殿石墙 + 尖拱窗 + 双坡顶 + 前方塔楼
        for (int y = 2; y <= 4; y++) {
            for (int z = 2; z <= 8; z++) {
                for (int x = 3; x <= 9; x++) {
                    if (!(x == 3 || x == 9 || z == 2 || z == 8)) continue;
                    boolean corner = (x == 3 || x == 9) && (z == 2 || z == 8);
                    k.set(x, y, z, corner ? Material.STRIPPED_OAK_LOG : Material.STONE_BRICKS);
                }
            }
        }
        k.set(6, 2, 8, Material.AIR);
        k.set(6, 3, 8, Material.AIR);
        int[][] panes = {
                {3, 3, 4}, {3, 3, 5}, {3, 3, 6},
                {9, 3, 4}, {9, 3, 5}, {9, 3, 6},
                {4, 3, 2}, {6, 3, 2}, {8, 3, 2},
                {3, 4, 5}, {9, 4, 5}, {5, 4, 2}, {6, 4, 2}, {7, 4, 2}};
        for (int[] p : panes) k.set(p[0], p[1], p[2], Material.GLASS_PANE);
        // 山墙
        for (int xG : new int[]{3, 9}) {
            for (int z = 2; z <= 8; z++) {
                int roofY = 5 + Math.min(z - 1, 9 - z);
                for (int y = 5; y < roofY; y++) k.set(xG, y, z, Material.STONE_BRICKS);
            }
        }
        k.gableRoof(2, 1, 10, 9, 5, Material.DARK_OAK_STAIRS, Material.DARK_OAK_PLANKS);
        // 塔楼二层
        for (int y = 2; y <= 5; y++) {
            for (int z = 9; z <= 11; z++) {
                for (int x = 5; x <= 7; x++) {
                    if (!(x == 5 || x == 7 || z == 9 || z == 11)) continue;
                    k.set(x, y, z, Material.STONE_BRICKS);
                }
            }
        }
        k.set(6, 2, 9, Material.AIR);
        k.set(6, 3, 9, Material.AIR);
        k.set(6, 2, 11, Material.AIR);
        k.set(6, 3, 11, Material.AIR);
        for (int x = 5; x <= 7; x++)
            for (int z = 9; z <= 11; z++) k.set(x, 6, z, Material.DARK_OAK_PLANKS);
        if (stage == 2) return;

        // 阶段 3：钟楼升到 11 层、钟、白彩窗、板顶与尖顶、火把
        for (int y = 2; y <= 8; y++) {
            for (int z = 9; z <= 11; z++) {
                for (int x = 5; x <= 7; x++) {
                    if (!(x == 5 || x == 7 || z == 9 || z == 11)) continue;
                    k.set(x, y, z, Material.STONE_BRICKS);
                }
            }
        }
        k.set(6, 2, 9, Material.AIR);
        k.set(6, 3, 9, Material.AIR);
        k.set(6, 2, 11, Material.AIR);
        k.set(6, 3, 11, Material.AIR);
        // 钟室：四角柱 + 中空
        for (int y = 9; y <= 10; y++)
            for (int z = 9; z <= 11; z++)
                for (int x = 5; x <= 7; x++) k.set(x, y, z, Material.AIR);
        for (int[] c : TOWER_CORNERS) k.pillar(c[0], c[1], 9, 10, Material.STONE_BRICKS);
        int[][] whitePanes = {
                {6, 6, 11}, {6, 7, 11}, {5, 6, 10}, {5, 7, 10},
                {7, 6, 10}, {7, 7, 10}, {6, 6, 9}, {6, 7, 9}};
        for (int[] p : whitePanes) k.set(p[0], p[1], p[2], Material.WHITE_STAINED_GLASS_PANE);
        k.set(6, 10, 10, Material.BELL);
        for (int x = 5; x <= 7; x++)
            for (int z = 9; z <= 11; z++) k.slab(x, 11, z, Material.DARK_OAK_SLAB, false);
        k.pillar(6, 10, 12, 13, Material.STONE_BRICKS);
        int[][] torches = {{2, 1, 2}, {10, 1, 2}, {4, 1, 9}, {8, 1, 9}};
        for (int[] t : torches) k.set(t[0], t[1], t[2], Material.TORCH);
    }

    // ---------- 木棚集市（SOUTH） ----------
    private static final int[][] MARKET_CORNERS = {{2, 2}, {10, 2}, {2, 10}, {10, 10}};
    private static final int[][] STALLS = {{3, 3}, {6, 7}}; // x0,z0；每个 5×3

    private void market(int stage, VillageBuildKit k) {
        // 阶段 1：四角木柱 + 两排摊位木架与台面
        for (int[] c : MARKET_CORNERS) k.pillar(c[0], c[1], 1, 3, Material.STRIPPED_OAK_LOG);
        for (int[] s : STALLS) {
            int x0 = s[0], z0 = s[1];
            k.pillar(x0, z0, 1, 2, Material.OAK_FENCE);
            k.pillar(x0 + 4, z0, 1, 2, Material.OAK_FENCE);
            k.pillar(x0, z0 + 2, 1, 2, Material.OAK_FENCE);
            k.pillar(x0 + 4, z0 + 2, 1, 2, Material.OAK_FENCE);
            for (int x = x0 + 1; x <= x0 + 3; x++) k.set(x, 1, z0 + 1, Material.OAK_PLANKS);
        }
        if (stage == 1) return;

        // 阶段 2：摊位棚顶（木半砖边 + 白羊毛心）+ 木货架
        for (int[] s : STALLS) {
            int x0 = s[0], z0 = s[1];
            for (int x = x0; x <= x0 + 4; x++)
                for (int z = z0; z <= z0 + 2; z++) {
                    boolean edge = x == x0 || x == x0 + 4 || z == z0 || z == z0 + 2;
                    k.set(x, 3, z, edge ? Material.OAK_SLAB : Material.WHITE_WOOL);
                }
            for (int x = x0 + 1; x <= x0 + 3; x++) k.set(x, 2, z0, Material.OAK_PLANKS);
        }
        if (stage == 2) return;

        // 阶段 3：石铺地 + 红白条纹棚 + 木桶 + 火把
        for (int x = 2; x <= 10; x++)
            for (int z = 2; z <= 10; z++) {
                Material cur = k.getMaterial(x, 1, z);
                if (cur == null || cur == Material.AIR)
                    k.set(x, 1, z, (x + z) % 2 == 0 ? Material.COBBLESTONE : Material.STONE_BRICKS);
            }
        for (int[] s : STALLS) {
            int x0 = s[0], z0 = s[1];
            for (int x = x0; x <= x0 + 4; x++)
                for (int z = z0; z <= z0 + 2; z++)
                    k.set(x, 3, z, (x + z) % 2 == 0 ? Material.RED_WOOL : Material.WHITE_WOOL);
        }
        k.set(4, 1, 4, Material.BARREL);
        k.set(8, 1, 8, Material.BARREL);
        int[][] torches = {{2, 4, 2}, {10, 4, 2}, {2, 4, 10}, {10, 4, 10}, {5, 2, 4}, {8, 2, 8}};
        for (int[] t : torches) k.set(t[0], t[1], t[2], Material.TORCH);
    }

    // ---------- 石堡（NORTH 奇观） ----------
    private static final int[][] CASTLE_TOWERS = {{2, 2}, {12, 2}, {2, 12}, {12, 12}};

    private void castle(int stage, VillageBuildKit k) {
        // 阶段 1：外郭石墙 + 四角塔 + 门洞与石阶
        for (int y = 1; y <= 3; y++) {
            for (int x = 2; x <= 14; x++) {
                for (int z = 2; z <= 14; z++) {
                    if (!(x == 2 || x == 14 || z == 2 || z == 14)) continue;
                    k.set(x, y, z, y <= 2 ? Material.COBBLESTONE : Material.STONE_BRICKS);
                }
            }
        }
        for (int[] t : CASTLE_TOWERS) {
            int ox = t[0], oz = t[1];
            for (int y = 1; y <= 6; y++) {
                for (int x = ox; x <= ox + 2; x++) {
                    for (int z = oz; z <= oz + 2; z++) {
                        if (!(x == ox || x == ox + 2 || z == oz || z == oz + 2)) continue;
                        k.set(x, y, z, y <= 2 ? Material.COBBLESTONE : Material.STONE_BRICKS);
                    }
                }
            }
        }
        for (int y = 1; y <= 3; y++) k.set(8, y, 14, Material.AIR);
        k.stairs(8, 1, 15, Material.STONE_BRICK_STAIRS, BlockFace.SOUTH);
        k.stairs(8, 1, 16, Material.STONE_BRICK_STAIRS, BlockFace.SOUTH);
        if (stage == 1) return;

        // 阶段 2：中央主堡 + 木地板/回廊 + 中央深板岩塔
        for (int x = 6; x <= 10; x++)
            for (int z = 6; z <= 10; z++) k.set(x, 1, z, Material.DARK_OAK_PLANKS);
        for (int y = 1; y <= 7; y++) {
            for (int x = 5; x <= 11; x++) {
                for (int z = 5; z <= 11; z++) {
                    if (!(x == 5 || x == 11 || z == 5 || z == 11)) continue;
                    boolean corner = (x == 5 || x == 11) && (z == 5 || z == 11);
                    if (corner) k.pillar(x, z, 1, 7, Material.STRIPPED_OAK_LOG);
                    else k.set(x, y, z, y <= 4 ? Material.STONE_BRICKS : Material.DEEPSLATE_BRICKS);
                }
            }
        }
        for (int y = 1; y <= 3; y++) k.set(8, y, 11, Material.AIR);
        for (int x = 5; x <= 11; x++)
            for (int z = 5; z <= 11; z++) {
                if (x == 5 || x == 11 || z == 5 || z == 11) k.set(x, 8, z, Material.DARK_OAK_PLANKS);
            }
        for (int y = 2; y <= 11; y++) {
            for (int x = 7; x <= 9; x++) {
                for (int z = 7; z <= 9; z++) {
                    if (!(x == 7 || x == 9 || z == 7 || z == 9)) continue;
                    k.set(x, y, z, y <= 4 ? Material.STONE_BRICKS : Material.DEEPSLATE_BRICKS);
                }
            }
        }
        k.set(8, 2, 9, Material.AIR);
        k.set(8, 3, 9, Material.AIR);
        for (int x = 7; x <= 9; x++)
            for (int z = 7; z <= 9; z++) k.set(x, 12, z, Material.DARK_OAK_PLANKS);
        if (stage == 2) return;

        // 阶段 3：城垛半砖 + 角塔压顶 + 白彩窗 + 深色塔顶 + 火把
        for (int x = 2; x <= 14; x++)
            for (int z = 2; z <= 14; z++) {
                if (!(x == 2 || x == 14 || z == 2 || z == 14)) continue;
                if ((x + z) % 2 == 0) k.slab(x, 4, z, Material.STONE_BRICK_SLAB, false);
            }
        for (int[] t : CASTLE_TOWERS) {
            int ox = t[0], oz = t[1];
            for (int x = ox; x <= ox + 2; x++)
                for (int z = oz; z <= oz + 2; z++) k.slab(x, 7, z, Material.STONE_BRICK_SLAB, false);
            k.slab(ox + 1, 8, oz + 1, Material.STONE_BRICK_SLAB, false);
        }
        for (int x = 5; x <= 11; x++)
            for (int z = 5; z <= 11; z++) {
                if (!(x == 5 || x == 11 || z == 5 || z == 11)) continue;
                if ((x + z) % 2 == 0) k.slab(x, 9, z, Material.STONE_BRICK_SLAB, false);
            }
        int[][] keepWindows = {{6, 5, 11}, {10, 5, 11}, {5, 5, 7}, {11, 5, 7}};
        for (int[] p : keepWindows) k.set(p[0], p[1], p[2], Material.WHITE_STAINED_GLASS_PANE);
        int[][] towerWindows = {
                {8, 9, 7}, {8, 10, 7}, {8, 9, 9}, {8, 10, 9},
                {7, 9, 8}, {7, 10, 8}, {9, 9, 8}, {9, 10, 8}};
        for (int[] p : towerWindows) k.set(p[0], p[1], p[2], Material.WHITE_STAINED_GLASS_PANE);
        k.gableRoof(6, 6, 10, 10, 12, Material.DARK_OAK_STAIRS, Material.DARK_OAK_PLANKS);
        int[][] torches = {
                {7, 1, 15}, {9, 1, 15}, {7, 1, 12}, {9, 1, 12},
                {1, 1, 8}, {15, 1, 8}, {8, 1, 1}, {4, 1, 15}};
        for (int[] t : torches) k.set(t[0], t[1], t[2], Material.TORCH);
    }
}
