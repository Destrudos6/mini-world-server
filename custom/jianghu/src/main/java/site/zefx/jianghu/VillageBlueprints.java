package site.zefx.jianghu;

import org.bukkit.Material;
import org.bukkit.block.data.BlockData;

import java.util.ArrayList;
import java.util.Collections;
import java.util.EnumMap;
import java.util.EnumSet;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * 文化村庄的建筑元数据与布局常量：7 文化 × 4 项目 × 3 阶段的需求表、Builder 注册、
 * generate()/landmarks()/lintAll() 纯函数。7 个文化的 Builder 均已接入（诺曼 + 六文化）。
 */
final class VillageBlueprints {

    // ---------- 布局常量（相对锚点 ax, ay=地面, az） ----------
    static final int PLAZA_MIN_X = -5, PLAZA_MAX_X = 5, PLAZA_MIN_Z = -5, PLAZA_MAX_Z = 5;
    static final int PLAZA_CLEAR_HEIGHT = 8;
    static final int ENV_MIN_X = -19, ENV_MAX_X = 19, ENV_MIN_Y = -2, ENV_MAX_Y = 23, ENV_MIN_Z = -27, ENV_MAX_Z = 22;
    static final int BOARD_DX = 0, BOARD_DY = 1, BOARD_DZ = 4;
    static final double ELDER_DX = 2.5, ELDER_DZ = 2.5;
    static final double ARRIVAL_DX = 2.5, ARRIVAL_DZ = 4.5;
    static final double[][] GUARD_OFFSETS = {
            {-3.5, 2.5}, {3.5, 2.5}, {0.5, 3.5}, {-2.5, 0.5}, {2.5, 0.5}, {0.5, 1.5}
    };
    // 村外标记点（WP4 委托用，这里先给常量）
    static final int[] MARK_SOUTH = {0, 1, 23};
    static final int[] MARK_EAST = {20, 1, -2};
    static final int[] MARK_WEST = {-20, 1, -2};

    enum Plot {
        WEST(-18, -4, 13, 13),
        EAST(6, -4, 13, 13),
        SOUTH(-6, 9, 13, 13),
        NORTH(-8, -26, 17, 21);

        final int minX, minZ, size, maxHeight;

        Plot(int minX, int minZ, int size, int maxHeight) {
            this.minX = minX;
            this.minZ = minZ;
            this.size = size;
            this.maxHeight = maxHeight;
        }

        int maxX() { return minX + size - 1; }
        int maxZ() { return minZ + size - 1; }
    }

    record Landmark(int x, int y, int z, Material block) {}

    static final class ProjectDef {
        final String id;
        final String name;
        final boolean wonder;
        final int plotIndex;
        final String[] stageNames;
        final List<LinkedHashMap<Material, Integer>> req;
        final VillageCulture culture;

        ProjectDef(VillageCulture culture, int plotIndex, String id, String name, boolean wonder,
                   String[] stageNames, LinkedHashMap<Material, Integer> s1,
                   LinkedHashMap<Material, Integer> s2, LinkedHashMap<Material, Integer> s3) {
            this.culture = culture;
            this.plotIndex = plotIndex;
            this.id = id;
            this.name = name;
            this.wonder = wonder;
            this.stageNames = stageNames;
            this.req = List.of(s1, s2, s3);
        }

        Plot plot() {
            return Plot.values()[plotIndex];
        }

        LinkedHashMap<Material, Integer> req(int stage) {
            return req.get(stage - 1);
        }

        String stageName(int stage) {
            return stageNames[stage - 1];
        }

        Material icon() {
            return req.get(0).keySet().iterator().next();
        }
    }

    interface VillageBuilder {
        void build(ProjectDef def, int stage, VillageBuildKit kit);

        List<Landmark> landmarks(int projectIndex, int stage);
    }

    /** 不占捐赠需求表、但 Builder 可以免费放的方块。 */
    static final Set<Material> FREE_MATERIALS = EnumSet.of(
            Material.AIR, Material.WATER, Material.FARMLAND, Material.WHEAT,
            Material.SHORT_GRASS, Material.TALL_GRASS, Material.POPPY, Material.DANDELION, Material.SNOW);

    static final EnumMap<VillageCulture, List<ProjectDef>> PROJECTS = buildProjects();
    private static final VillageBuilder NORMAN_BUILDER = new NormanBuildings();
    private static final VillageBuilder INDIAN_BUILDER = new IndianBuildings();
    private static final VillageBuilder MAYA_BUILDER = new MayaBuildings();
    private static final VillageBuilder JAPANESE_BUILDER = new JapaneseBuildings();
    private static final VillageBuilder BYZANTINE_BUILDER = new ByzantineBuildings();
    private static final VillageBuilder SELJUK_BUILDER = new SeljukBuildings();
    private static final VillageBuilder INUIT_BUILDER = new InuitBuildings();

    // ---------- 布局判断 ----------
    static boolean inEnvelope(int rx, int ry, int rz) {
        return rx >= ENV_MIN_X && rx <= ENV_MAX_X && ry >= ENV_MIN_Y && ry <= ENV_MAX_Y
                && rz >= ENV_MIN_Z && rz <= ENV_MAX_Z;
    }

    static boolean inPlaza(int rx, int ry, int rz) {
        return rx >= PLAZA_MIN_X && rx <= PLAZA_MAX_X && rz >= PLAZA_MIN_Z && rz <= PLAZA_MAX_Z
                && ry >= -1 && ry <= PLAZA_CLEAR_HEIGHT;
    }

    static boolean inPlot(Plot p, int rx, int ry, int rz) {
        return rx >= p.minX && rx <= p.maxX() && rz >= p.minZ && rz <= p.maxZ()
                && ry >= 0 && ry <= p.maxHeight;
    }

    static boolean inMarkerColumn(int rx, int ry, int rz) {
        if (ry < 0 || ry > 3) return false;
        for (int[] m : new int[][]{MARK_SOUTH, MARK_EAST, MARK_WEST}) {
            if (rx == m[0] && rz == m[2]) return true;
        }
        return false;
    }

    static boolean protectsRelative(int rx, int ry, int rz) {
        if (inMarkerColumn(rx, ry, rz)) return true;
        if (!inEnvelope(rx, ry, rz)) return false;
        if (inPlaza(rx, ry, rz)) return true;
        for (Plot p : Plot.values()) if (inPlot(p, rx, ry, rz)) return true;
        return false;
    }

    // ---------- Builder 注册 ----------
    static VillageBuilder builder(VillageCulture culture) {
        if (culture == null) return null;
        return switch (culture) {
            case NORMAN -> NORMAN_BUILDER;
            case INDIAN -> INDIAN_BUILDER;
            case MAYA -> MAYA_BUILDER;
            case JAPANESE -> JAPANESE_BUILDER;
            case BYZANTINE -> BYZANTINE_BUILDER;
            case SELJUK -> SELJUK_BUILDER;
            case INUIT -> INUIT_BUILDER;
        };
    }

    /** 唯一生成入口：先清足迹，再由 Builder 按 1..stage 累积画完整形态。 */
    static VillageBuildKit generate(VillageCulture culture, int projectIndex, int stage) {
        if (culture == null) throw new IllegalArgumentException("未知文化");
        if (projectIndex < 0 || projectIndex >= 4) throw new IllegalArgumentException("项目序号超出范围：" + projectIndex);
        if (stage < 1 || stage > 3) throw new IllegalArgumentException("阶段只能是 1..3：" + stage);
        ProjectDef def = PROJECTS.get(culture).get(projectIndex);
        VillageBuilder b = builder(culture);
        if (b == null) throw new UnsupportedOperationException("文化「" + culture.displayName + "」的建筑尚未实现");
        VillageBuildKit kit = new VillageBuildKit(def.plot());
        kit.clearFootprint();
        b.build(def, stage, kit);
        return kit;
    }

    static List<Landmark> landmarks(VillageCulture culture, int projectIndex, int stage) {
        if (culture == null || projectIndex < 0 || projectIndex >= 4 || stage < 1 || stage > 3)
            throw new IllegalArgumentException("参数超出范围");
        VillageBuilder b = builder(culture);
        if (b == null) throw new UnsupportedOperationException("文化「" + culture.displayName + "」的建筑尚未实现");
        List<Landmark> l = b.landmarks(projectIndex, stage);
        return l == null ? List.of() : l;
    }

    // ---------- 数据构建 ----------
    private static LinkedHashMap<Material, Integer> req(Object... pairs) {
        LinkedHashMap<Material, Integer> m = new LinkedHashMap<>();
        for (int i = 0; i + 1 < pairs.length; i += 2) m.put((Material) pairs[i], (Integer) pairs[i + 1]);
        return m;
    }

    private static String[] stages(String a, String b, String c) {
        return new String[]{a, b, c};
    }

    private static EnumMap<VillageCulture, List<ProjectDef>> buildProjects() {
        EnumMap<VillageCulture, List<ProjectDef>> map = new EnumMap<>(VillageCulture.class);
        for (VillageCulture c : VillageCulture.values()) {
            List<ProjectDef> l = new ArrayList<>();
            switch (c) {
                case NORMAN -> {
                    l.add(new ProjectDef(c, 0, "farmhouse", "木筋农舍", false,
                            stages("石基木架", "木架白墙", "彩窗炊烟"),
                            req(Material.COBBLESTONE, 24, Material.OAK_PLANKS, 12, Material.STRIPPED_OAK_LOG, 8),
                            req(Material.WHITE_TERRACOTTA, 24, Material.STRIPPED_OAK_LOG, 16, Material.OAK_PLANKS, 16, Material.GLASS_PANE, 8),
                            req(Material.WHITE_STAINED_GLASS_PANE, 12, Material.RED_STAINED_GLASS_PANE, 6, Material.DARK_OAK_STAIRS, 20, Material.HAY_BLOCK, 6, Material.TORCH, 6)));
                    l.add(new ProjectDef(c, 1, "chapel", "石砌礼拜堂", false,
                            stages("石砌中殿", "尖拱彩窗", "钟楼"),
                            req(Material.STONE_BRICKS, 32, Material.COBBLESTONE, 16, Material.STRIPPED_OAK_LOG, 8),
                            req(Material.STONE_BRICKS, 24, Material.GLASS_PANE, 12, Material.DARK_OAK_PLANKS, 16, Material.DARK_OAK_STAIRS, 16),
                            req(Material.STONE_BRICKS, 24, Material.WHITE_STAINED_GLASS_PANE, 8, Material.BELL, 1, Material.DARK_OAK_SLAB, 12, Material.TORCH, 4)));
                    l.add(new ProjectDef(c, 2, "market", "木棚集市", false,
                            stages("木柱棚架", "摊位货架", "石铺广场"),
                            req(Material.OAK_FENCE, 16, Material.STRIPPED_OAK_LOG, 12, Material.OAK_PLANKS, 16),
                            req(Material.OAK_PLANKS, 24, Material.OAK_SLAB, 12, Material.WHITE_WOOL, 12, Material.OAK_FENCE, 12),
                            req(Material.COBBLESTONE, 24, Material.STONE_BRICKS, 12, Material.RED_WOOL, 8, Material.WHITE_WOOL, 8, Material.TORCH, 6, Material.BARREL, 2)));
                    l.add(new ProjectDef(c, 3, "castle", "石堡", true,
                            stages("外郭石墙", "主堡塔楼", "城垛旗塔"),
                            req(Material.COBBLESTONE, 64, Material.STONE_BRICKS, 32, Material.STONE_BRICK_STAIRS, 16),
                            req(Material.STONE_BRICKS, 64, Material.DEEPSLATE_BRICKS, 24, Material.STRIPPED_OAK_LOG, 16, Material.DARK_OAK_PLANKS, 24),
                            req(Material.STONE_BRICKS, 40, Material.STONE_BRICK_SLAB, 24, Material.WHITE_STAINED_GLASS_PANE, 12, Material.DARK_OAK_STAIRS, 16, Material.TORCH, 8)));
                }
                case INDIAN -> {
                    l.add(new ProjectDef(c, 0, "painted_house", "彩绘砖屋", false,
                            stages("泥砖地基", "彩绘砖墙", "雕花平顶"),
                            req(Material.MUD_BRICKS, 24, Material.SANDSTONE, 16, Material.BRICKS, 8),
                            req(Material.BRICKS, 24, Material.PINK_TERRACOTTA, 16, Material.YELLOW_TERRACOTTA, 12, Material.SANDSTONE, 12),
                            req(Material.CHISELED_SANDSTONE, 12, Material.SMOOTH_SANDSTONE_SLAB, 16, Material.SANDSTONE_STAIRS, 12, Material.ORANGE_TERRACOTTA, 8, Material.TORCH, 6)));
                    l.add(new ProjectDef(c, 1, "stepwell", "阶井水池", false,
                            stages("石阶坑", "水渠围栏", "拱廊与灯"),
                            req(Material.SANDSTONE, 32, Material.SMOOTH_SANDSTONE, 12, Material.STONE_BRICKS, 12),
                            req(Material.SANDSTONE_STAIRS, 20, Material.SANDSTONE, 16, Material.SANDSTONE_SLAB, 12, Material.IRON_BARS, 8),
                            req(Material.CHISELED_SANDSTONE, 12, Material.SANDSTONE_STAIRS, 16, Material.SMOOTH_SANDSTONE, 16, Material.LANTERN, 6, Material.LIGHT_BLUE_GLAZED_TERRACOTTA, 8)));
                    l.add(new ProjectDef(c, 2, "spice_market", "香料棚市", false,
                            stages("砂岩柱", "彩布棚顶", "香料摊台"),
                            req(Material.SANDSTONE, 24, Material.SANDSTONE_SLAB, 8, Material.OAK_FENCE, 8),
                            req(Material.ORANGE_WOOL, 16, Material.RED_WOOL, 12, Material.YELLOW_WOOL, 12, Material.SANDSTONE_SLAB, 12),
                            req(Material.SANDSTONE, 16, Material.BRICKS, 16, Material.ORANGE_TERRACOTTA, 8, Material.BARREL, 2, Material.LANTERN, 6)));
                    l.add(new ProjectDef(c, 3, "shikhara", "砂岩层塔", true,
                            stages("塔基", "层叠塔身", "莲瓣塔冠"),
                            req(Material.SANDSTONE, 64, Material.SMOOTH_SANDSTONE, 24, Material.SANDSTONE_STAIRS, 16),
                            req(Material.SANDSTONE, 64, Material.CHISELED_SANDSTONE, 24, Material.SANDSTONE_STAIRS, 24, Material.PINK_TERRACOTTA, 16),
                            req(Material.SANDSTONE_STAIRS, 32, Material.SMOOTH_SANDSTONE_SLAB, 24, Material.ORANGE_TERRACOTTA, 16, Material.GOLD_BLOCK, 4, Material.LANTERN, 6)));
                }
                case MAYA -> {
                    l.add(new ProjectDef(c, 0, "stone_house", "石砌民居", false,
                            stages("石基平台", "石墙门洞", "顶与门楣"),
                            req(Material.COBBLESTONE, 24, Material.STONE_BRICKS, 16, Material.SMOOTH_STONE, 8),
                            req(Material.STONE_BRICKS, 24, Material.MOSSY_STONE_BRICKS, 12, Material.STONE_BRICK_STAIRS, 8),
                            req(Material.OAK_PLANKS, 16, Material.CHISELED_STONE_BRICKS, 8, Material.YELLOW_TERRACOTTA, 8, Material.RED_TERRACOTTA, 4, Material.TORCH, 6)));
                    l.add(new ProjectDef(c, 1, "carving_plaza", "石雕广场", false,
                            stages("石铺地", "石碑祭台", "浮雕台阶"),
                            req(Material.STONE_BRICKS, 24, Material.COBBLESTONE, 24),
                            req(Material.CHISELED_STONE_BRICKS, 12, Material.STONE_BRICKS, 16, Material.STONE_BRICK_SLAB, 12, Material.MOSSY_STONE_BRICKS, 8),
                            req(Material.STONE_BRICK_STAIRS, 24, Material.CRACKED_STONE_BRICKS, 12, Material.MOSSY_STONE_BRICKS, 12, Material.TORCH, 8)));
                    l.add(new ProjectDef(c, 2, "cocoa_yard", "可可晒场", false,
                            stages("木架晒台", "石槽陶罐", "石棚货堆"),
                            req(Material.OAK_FENCE, 16, Material.OAK_PLANKS, 16, Material.STRIPPED_OAK_LOG, 8),
                            req(Material.STONE_BRICKS, 16, Material.BRICKS, 12, Material.OAK_SLAB, 12, Material.BROWN_WOOL, 8),
                            req(Material.STONE_BRICKS, 16, Material.STONE_BRICK_STAIRS, 12, Material.OAK_PLANKS, 12, Material.BARREL, 4, Material.TORCH, 6)));
                    l.add(new ProjectDef(c, 3, "pyramid", "阶梯金字塔", true,
                            stages("台基", "阶梯与浮雕", "顶殿金饰"),
                            req(Material.STONE_BRICKS, 72, Material.COBBLESTONE, 32, Material.STONE_BRICK_STAIRS, 16),
                            req(Material.STONE_BRICKS, 64, Material.CHISELED_STONE_BRICKS, 20, Material.STONE_BRICK_STAIRS, 32, Material.MOSSY_STONE_BRICKS, 16),
                            req(Material.STONE_BRICKS, 24, Material.CHISELED_STONE_BRICKS, 12, Material.GOLD_BLOCK, 6, Material.STONE_BRICK_SLAB, 20, Material.TORCH, 8)));
                }
                case JAPANESE -> {
                    l.add(new ProjectDef(c, 0, "machiya", "町屋", false,
                            stages("石基木柱", "白墙格窗", "深色瓦顶"),
                            req(Material.STONE_BRICKS, 16, Material.STRIPPED_SPRUCE_LOG, 16, Material.COBBLESTONE, 16),
                            req(Material.WHITE_TERRACOTTA, 24, Material.SPRUCE_PLANKS, 16, Material.OAK_FENCE, 8),
                            req(Material.DARK_OAK_STAIRS, 24, Material.DARK_OAK_PLANKS, 16, Material.DEEPSLATE_TILE_SLAB, 12, Material.LANTERN, 4)));
                    l.add(new ProjectDef(c, 1, "rice_paddy", "稻田水渠", false,
                            stages("水田泥埂", "田埂木桥", "稻草垛与栅"),
                            req(Material.DIRT, 24, Material.OAK_FENCE, 8, Material.HAY_BLOCK, 8),
                            req(Material.OAK_PLANKS, 16, Material.OAK_SLAB, 12, Material.OAK_FENCE, 12, Material.GRAVEL, 16),
                            req(Material.HAY_BLOCK, 16, Material.OAK_FENCE, 16, Material.DRIED_KELP_BLOCK, 8, Material.LANTERN, 4)));
                    l.add(new ProjectDef(c, 2, "shrine", "神社参道", false,
                            stages("石径石灯", "朱红鸟居", "本殿与绘马架"),
                            req(Material.STONE_BRICKS, 24, Material.COBBLESTONE, 16, Material.STONE_BRICK_WALL, 8, Material.TORCH, 4),
                            req(Material.RED_TERRACOTTA, 16, Material.STRIPPED_SPRUCE_LOG, 12, Material.DARK_OAK_PLANKS, 12, Material.STONE_BRICKS, 12),
                            req(Material.SPRUCE_PLANKS, 24, Material.WHITE_TERRACOTTA, 16, Material.DARK_OAK_STAIRS, 16, Material.CHERRY_PLANKS, 12, Material.LANTERN, 6)));
                    l.add(new ProjectDef(c, 3, "pagoda", "五重塔", true,
                            stages("塔基", "三重塔身", "五重檐与相轮"),
                            req(Material.STONE_BRICKS, 64, Material.COBBLESTONE, 24, Material.STONE_BRICK_STAIRS, 16),
                            req(Material.RED_TERRACOTTA, 32, Material.SPRUCE_PLANKS, 48, Material.WHITE_TERRACOTTA, 24, Material.DARK_OAK_STAIRS, 24),
                            req(Material.DARK_OAK_STAIRS, 48, Material.RED_TERRACOTTA, 24, Material.CHERRY_PLANKS, 16, Material.GOLD_BLOCK, 4, Material.LANTERN, 8, Material.CHERRY_LEAVES, 16)));
                }
                case BYZANTINE -> {
                    l.add(new ProjectDef(c, 0, "column_house", "石柱民居", false,
                            stages("石基", "圆拱门窗", "陶瓦圆顶"),
                            req(Material.STONE_BRICKS, 24, Material.COBBLESTONE, 16, Material.SMOOTH_SANDSTONE, 12),
                            req(Material.STONE_BRICK_STAIRS, 16, Material.STONE_BRICKS, 16, Material.GLASS_PANE, 8, Material.SANDSTONE, 12),
                            req(Material.BRICKS, 24, Material.BRICK_STAIRS, 16, Material.BRICK_SLAB, 12, Material.ORANGE_TERRACOTTA, 8)));
                    l.add(new ProjectDef(c, 1, "mosaic_workshop", "马赛克坊", false,
                            stages("石墙", "拱廊", "金蓝马赛克"),
                            req(Material.STONE_BRICKS, 28, Material.SMOOTH_SANDSTONE, 16),
                            req(Material.SANDSTONE_STAIRS, 16, Material.SMOOTH_SANDSTONE, 16, Material.STONE_BRICKS, 16),
                            req(Material.LIGHT_BLUE_GLAZED_TERRACOTTA, 12, Material.YELLOW_GLAZED_TERRACOTTA, 8, Material.BLUE_TERRACOTTA, 12, Material.GOLD_BLOCK, 4, Material.LANTERN, 6)));
                    l.add(new ProjectDef(c, 2, "stoa_market", "柱廊市场", false,
                            stages("石柱列", "拱券棚", "石板地货摊"),
                            req(Material.SMOOTH_SANDSTONE, 24, Material.SANDSTONE, 16, Material.STONE_BRICKS, 8),
                            req(Material.SANDSTONE_STAIRS, 20, Material.SMOOTH_SANDSTONE_SLAB, 12, Material.STONE_BRICKS, 12),
                            req(Material.STONE_BRICKS, 24, Material.SMOOTH_STONE, 12, Material.ORANGE_WOOL, 12, Material.BARREL, 4, Material.LANTERN, 6)));
                    l.add(new ProjectDef(c, 3, "golden_dome", "金穹圣殿", true,
                            stages("石基柱廊", "中央大穹顶", "半穹顶与环廊"),
                            req(Material.STONE_BRICKS, 64, Material.SMOOTH_SANDSTONE, 32, Material.SANDSTONE_STAIRS, 16),
                            req(Material.STONE_BRICKS, 48, Material.BRICKS, 32, Material.BRICK_STAIRS, 24, Material.GOLD_BLOCK, 8),
                            req(Material.BRICK_STAIRS, 24, Material.GOLD_BLOCK, 12, Material.LIGHT_BLUE_GLAZED_TERRACOTTA, 16, Material.YELLOW_GLAZED_TERRACOTTA, 12, Material.LANTERN, 8)));
                }
                case SELJUK -> {
                    l.add(new ProjectDef(c, 0, "mud_house", "泥砖民居", false,
                            stages("泥砖墙", "平顶木梁", "尖拱彩帘"),
                            req(Material.MUD_BRICKS, 28, Material.PACKED_MUD, 12),
                            req(Material.STRIPPED_OAK_LOG, 12, Material.MUD_BRICK_SLAB, 16, Material.MUD_BRICKS, 16),
                            req(Material.MUD_BRICK_STAIRS, 12, Material.SANDSTONE_STAIRS, 8, Material.RED_WOOL, 12, Material.WHITE_WOOL, 8, Material.LANTERN, 4)));
                    l.add(new ProjectDef(c, 1, "caravanserai", "商队驿站", false,
                            stages("围墙庭院", "拱廊客房", "尖拱大门水池"),
                            req(Material.MUD_BRICKS, 32, Material.COBBLESTONE, 16, Material.SANDSTONE, 12),
                            req(Material.SANDSTONE_STAIRS, 20, Material.SANDSTONE, 24, Material.MUD_BRICK_SLAB, 12),
                            req(Material.CHISELED_SANDSTONE, 12, Material.SANDSTONE_STAIRS, 16, Material.CYAN_TERRACOTTA, 8, Material.LANTERN, 6)));
                    l.add(new ProjectDef(c, 2, "bazaar", "香料巴扎", false,
                            stages("木柱棚", "拱顶巷道", "织毯摊灯"),
                            req(Material.OAK_FENCE, 16, Material.STRIPPED_OAK_LOG, 12, Material.MUD_BRICKS, 12),
                            req(Material.SANDSTONE_STAIRS, 16, Material.MUD_BRICKS, 20, Material.SANDSTONE, 12),
                            req(Material.RED_CARPET, 16, Material.YELLOW_WOOL, 12, Material.BARREL, 4, Material.LANTERN, 8)));
                    l.add(new ProjectDef(c, 3, "turquoise_gate", "绿松石门楼", true,
                            stages("砖石高台", "尖拱与镶边", "双塔与铜灯"),
                            req(Material.MUD_BRICKS, 48, Material.SANDSTONE, 40, Material.SANDSTONE_STAIRS, 16),
                            req(Material.SANDSTONE, 40, Material.CHISELED_SANDSTONE, 16, Material.CYAN_TERRACOTTA, 24, Material.SANDSTONE_STAIRS, 24),
                            req(Material.MUD_BRICKS, 48, Material.CYAN_TERRACOTTA, 16, Material.LIGHT_BLUE_TERRACOTTA, 16, Material.LANTERN, 12, Material.GOLD_BLOCK, 4)));
                }
                case INUIT -> {
                    l.add(new ProjectDef(c, 0, "igloo", "雪屋", false,
                            stages("雪砖堆", "雪屋冰门", "兽皮门帘暖灯"),
                            req(Material.SNOW_BLOCK, 32, Material.PACKED_ICE, 8),
                            req(Material.SNOW_BLOCK, 24, Material.BLUE_ICE, 8, Material.PACKED_ICE, 8),
                            req(Material.BROWN_WOOL, 12, Material.SPRUCE_PLANKS, 12, Material.LANTERN, 4, Material.SNOW_BLOCK, 8)));
                    l.add(new ProjectDef(c, 1, "turf_house", "草皮长屋", false,
                            stages("石基木架", "草皮屋顶", "兽皮棚石灶"),
                            req(Material.COBBLESTONE, 20, Material.SPRUCE_LOG, 12, Material.STRIPPED_SPRUCE_LOG, 8),
                            req(Material.GRASS_BLOCK, 24, Material.MOSS_BLOCK, 12, Material.SPRUCE_PLANKS, 16),
                            req(Material.BROWN_WOOL, 12, Material.SPRUCE_PLANKS, 12, Material.COBBLESTONE, 12, Material.LANTERN, 4)));
                    l.add(new ProjectDef(c, 2, "fish_rack", "冰窖鱼架", false,
                            stages("木架冰槽", "雪墙储棚", "风干架石灯"),
                            req(Material.SPRUCE_FENCE, 16, Material.SPRUCE_PLANKS, 16, Material.PACKED_ICE, 8),
                            req(Material.SNOW_BLOCK, 24, Material.SPRUCE_PLANKS, 12, Material.SPRUCE_SLAB, 8),
                            req(Material.SPRUCE_FENCE, 12, Material.DRIED_KELP_BLOCK, 8, Material.PACKED_ICE, 12, Material.LANTERN, 6)));
                    l.add(new ProjectDef(c, 3, "ice_spire", "极光冰塔", true,
                            stages("冰台石基", "螺旋冰塔", "冰晶灯冠"),
                            req(Material.PACKED_ICE, 48, Material.STONE_BRICKS, 32, Material.SNOW_BLOCK, 24),
                            req(Material.BLUE_ICE, 24, Material.PACKED_ICE, 48, Material.SNOW_BLOCK, 32, Material.SPRUCE_PLANKS, 16),
                            req(Material.BLUE_ICE, 24, Material.SEA_LANTERN, 8, Material.SNOW_BLOCK, 24, Material.IRON_BARS, 12, Material.LANTERN, 8)));
                }
            }
            map.put(c, Collections.unmodifiableList(l));
        }
        return map;
    }

    // ---------- 禁用/校验 ----------
    static boolean isForbidden(Material m) {
        if (m == null || m == Material.AIR || m == Material.CAVE_AIR || m == Material.VOID_AIR) return false;
        if (m == Material.BARREL) return false;
        String n = m.name();
        if (m == Material.BEDROCK || m == Material.BARRIER || m == Material.STRUCTURE_BLOCK || m == Material.STRUCTURE_VOID
                || m == Material.JIGSAW || m == Material.LIGHT || m == Material.SPAWNER || m == Material.TRIAL_SPAWNER
                || m == Material.VAULT) return true;
        if (n.startsWith("COMMAND_BLOCK") || n.equals("REPEATING_COMMAND_BLOCK") || n.equals("CHAIN_COMMAND_BLOCK")) return true;
        if (n.startsWith("END_PORTAL") || n.equals("END_GATEWAY")) return true;
        if (n.equals("CHEST") || n.equals("TRAPPED_CHEST") || n.equals("ENDER_CHEST")) return true;
        if (n.contains("SIGN") || n.contains("BANNER") || n.equals("DECORATED_POT")) return true;
        if (n.equals("CAMPFIRE") || n.equals("SOUL_CAMPFIRE")) return true;
        if (n.contains("HEAD") || n.contains("SKULL") || n.equals("CONDUIT") || n.equals("BEEHIVE") || n.equals("BEE_NEST"))
            return true;
        return false;
    }

    private static boolean blank(String s) {
        return s == null || s.trim().isEmpty();
    }

    /** 纯 Java 完整性/生成检查：数据全部 7 文化，生成器已接的才跑生成；未实现的报 LINT-ERROR。 */
    static List<String> lintAll() {
        List<String> errors = new ArrayList<>();
        Set<String> seenIds = new HashSet<>();
        for (VillageCulture c : VillageCulture.values()) {
            if (c.goods().size() != 3) errors.add("数据：" + c.id + " 特产数量不是 3");
            int edible = 0;
            for (VillageCulture.GoodDef g : c.goods()) {
                if (blank(g.id) || blank(g.name) || blank(g.effect) || g.material == null
                        || g.material == Material.AIR || g.amount < 1 || g.price < 1)
                    errors.add("数据：" + c.id + " 特产定义不完整");
                if (g.edible) edible++;
            }
            if (edible < 1 || edible > 2) errors.add("数据：" + c.id + " 可食用特产数量不在 1..2");
            if (c.titles.length != 4) errors.add("数据：" + c.id + " 称号不是 4 个");
            for (String t : c.titles) if (blank(t)) errors.add("数据：" + c.id + " 称号为空");
            if (c.accepts.size() != 3) errors.add("数据：" + c.id + " 收购项不是 3 个");
            for (Map.Entry<Material, Integer> e : c.accepts.entrySet())
                if (e.getKey() == null || e.getValue() == null || e.getValue() < 1) errors.add("数据：" + c.id + " 收购项无效");
            if (blank(c.intro) || blank(c.theme) || blank(c.defaultName) || blank(c.displayName) || c.icon == null)
                errors.add("数据：" + c.id + " 文化基础字段为空");

            List<ProjectDef> defs = PROJECTS.get(c);
            if (defs == null || defs.size() != 4) {
                errors.add("数据：" + c.id + " 项目数量不是 4");
                continue;
            }
            for (int i = 0; i < defs.size(); i++) {
                ProjectDef d = defs.get(i);
                if (!c.id.equals(d.culture == null ? null : d.culture.id)) errors.add("数据：" + c.id + "/" + d.id + " 文化不符");
                if (d.plotIndex != i) errors.add("数据：" + c.id + "/" + d.id + " 地块序号不是 " + i);
                if (d.wonder != (i == 3)) errors.add("数据：" + c.id + "/" + d.id + " 奇观标记不对");
                if (!d.id.equals(c.projectIds[i])) errors.add("数据：" + c.id + "/" + d.id + " 与固定项目顺序不符");
                if (!seenIds.add(c.id + "/" + d.id)) errors.add("数据：" + c.id + "/" + d.id + " 项目 id 重复");
                if (blank(d.id) || blank(d.name)) errors.add("数据：" + c.id + "/" + d.id + " 名称为空");
                if (d.stageNames == null || d.stageNames.length != 3) errors.add("数据：" + c.id + "/" + d.id + " 阶段名不是 3 个");
                else for (String s : d.stageNames) if (blank(s)) errors.add("数据：" + c.id + "/" + d.id + " 阶段名为空");
                for (int si = 0; si < 3; si++) {
                    LinkedHashMap<Material, Integer> r = d.req.get(si);
                    if (r.size() < 2 || r.size() > 6) errors.add("数据：" + c.id + "/" + d.id + " 阶段" + (si + 1) + " 材料种类不在 2..6");
                    int total = 0;
                    for (Map.Entry<Material, Integer> e : r.entrySet()) {
                        Material m = e.getKey();
                        Integer n = e.getValue();
                        if (m == null || m == Material.AIR || m == Material.CAVE_AIR || m == Material.VOID_AIR || isForbidden(m))
                            errors.add("数据：" + c.id + "/" + d.id + " 阶段" + (si + 1) + " 材料不合规：" + m);
                        if (n == null || n < 1) errors.add("数据：" + c.id + "/" + d.id + " 阶段" + (si + 1) + " 数量无效");
                        else total += n;
                    }
                    int lo = d.wonder ? 60 : 20, hi = d.wonder ? 260 : 108;
                    if (total < lo || total > hi)
                        errors.add("数据：" + c.id + "/" + d.id + " 阶段" + (si + 1) + " 总量 " + total + " 不在 " + lo + ".." + hi);
                }
            }

            VillageBuilder b = builder(c);
            if (b == null) {
                errors.add("未实现：文化「" + c.displayName + "」(" + c.id + ") 的建筑生成器");
                continue;
            }
            for (int i = 0; i < defs.size(); i++) {
                ProjectDef d = defs.get(i);
                Plot plot = d.plot();
                int[] count = new int[4];
                for (int stage = 1; stage <= 3; stage++) {
                    VillageBuildKit kit;
                    try {
                        kit = generate(c, i, stage);
                    } catch (Throwable t) {
                        errors.add("生成失败：" + c.id + "/" + d.id + "/" + stage + "：" + t);
                        continue;
                    }
                    if (kit.oobCount() > 0)
                        errors.add("越界：" + c.id + "/" + d.id + "/" + stage + " 有 " + kit.oobCount() + " 个坐标超出地块");
                    Set<Material> allowed = new HashSet<>(FREE_MATERIALS);
                    for (int s = 0; s < stage; s++) allowed.addAll(d.req.get(s).keySet());
                    for (Map.Entry<Long, Material> e : kit.materialSnapshot().entrySet()) {
                        Material m = e.getValue();
                        if (m == null || m == Material.AIR) continue;
                        if (isForbidden(m))
                            errors.add("禁用方块：" + c.id + "/" + d.id + "/" + stage + " 出现 " + m);
                        else if (!allowed.contains(m))
                            errors.add("材料不合规：" + c.id + "/" + d.id + "/" + stage + " 出现 " + m + "（不在需求表或免费表）");
                    }
                    count[stage] = kit.count();
                    List<Landmark> lms;
                    try {
                        lms = landmarks(c, i, stage);
                    } catch (Throwable t) {
                        errors.add("地标失败：" + c.id + "/" + d.id + "/" + stage + "：" + t);
                        continue;
                    }
                    if (lms.isEmpty())
                        errors.add("缺少地标：" + c.id + "/" + d.id + "/" + stage);
                    if (stage == 3 && lms.size() < 2)
                        errors.add("阶段 3 地标少于 2 个：" + c.id + "/" + d.id);
                    for (Landmark lm : lms) {
                        boolean in = lm.x() >= 0 && lm.x() < plot.size && lm.z() >= 0 && lm.z() < plot.size
                                && lm.y() >= 1 && lm.y() <= plot.maxHeight;
                        Material got = in ? kit.getMaterial(lm.x(), lm.y(), lm.z()) : null;
                        if (!in || got == null || got != lm.block())
                            errors.add("地标未画出：" + c.id + "/" + d.id + "/" + stage + " 期待 " + lm.block()
                                    + " @(" + lm.x() + "," + lm.y() + "," + lm.z() + ") 实际 " + (got == null ? "无" : got));
                    }
                    if (stage == 3) {
                        boolean sig = false;
                        for (Material m : kit.nonAirMaterials()) {
                            if (c.signatureMaterials().contains(m)) {
                                sig = true;
                                break;
                            }
                        }
                        if (!sig) errors.add("阶段 3 缺少签名材料：" + c.id + "/" + d.id);
                    }
                }
                if (!(count[1] > 0 && count[1] < count[2] && count[2] < count[3]))
                    errors.add("阶段体量未严格递增：" + c.id + "/" + d.id + " -> " + count[1] + "/" + count[2] + "/" + count[3]);
            }
        }
        for (int[] m : new int[][]{MARK_SOUTH, MARK_EAST, MARK_WEST}) {
            if (m == null || m.length < 3) {
                errors.add("数据：村外标记点常量无效");
                continue;
            }
            boolean inPlot = false;
            for (Plot p : Plot.values()) if (inPlot(p, m[0], 1, m[2])) inPlot = true;
            if (inPlot) errors.add("数据：村外标记点落在项目地块内 (" + m[0] + "," + m[1] + "," + m[2] + ")");
            if (!protectsRelative(m[0], m[1], m[2]))
                errors.add("数据：村外标记点不在保护范围 (" + m[0] + "," + m[1] + "," + m[2] + ")");
        }
        errors.addAll(VillageQuests.lintStatic());
        errors.addAll(VillageSiege.lintStatic());
        return errors;
    }

    private VillageBlueprints() {}
}
