package site.zefx.jianghu;

import org.bukkit.Material;

import java.util.Arrays;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Set;

/**
 * 七种文化的静态数据（全部原创）：默认村名、简介、主题、图标、广场地面、4 档称号、
 * 3 种特产、收购清单、固定项目顺序、签名材料。数值与设计文档 §4 一致。
 */
enum VillageCulture {
    NORMAN("norman", "诺曼", "橡木渡", Material.OAK_PLANKS, 0xFFFFFF,
            "石基上立起木骨架，白墙间嵌着彩色玻璃。诺曼人擅长木工与石砌，村子从一间农舍慢慢长成带钟楼和石堡的集镇。",
            "木骨架 + 白灰墙 + 石基 + 彩窗 + 深色斜顶",
            new String[]{"过路人", "村口熟人", "木廊贵客", "石堡挚友"},
            new String[]{"farmhouse", "chapel", "market", "castle"},
            goods(
                    new GoodDef("norman_cider", "苹果酒", Material.HONEY_BOTTLE, 1, 8, "饮用：速度 I，45 秒", true),
                    new GoodDef("norman_candy_apple", "糖渍苹果", Material.APPLE, 1, 18, "食用：生命恢复 I 8 秒、伤害吸收 I 60 秒", true),
                    new GoodDef("norman_glass", "彩窗玻璃片", Material.WHITE_STAINED_GLASS_PANE, 4, 14, "建筑装饰材料，无食用效果", false)),
            accepts(Material.WHEAT, 2, Material.WHITE_WOOL, 3, Material.COBBLESTONE, 1),
            Set.of(Material.COBBLESTONE, Material.STONE_BRICKS, Material.STRIPPED_OAK_LOG, Material.WHITE_TERRACOTTA,
                    Material.DARK_OAK_STAIRS, Material.DARK_OAK_SLAB, Material.RED_STAINED_GLASS_PANE,
                    Material.WHITE_STAINED_GLASS_PANE, Material.BELL, Material.HAY_BLOCK)),

    INDIAN("indian", "印度", "莲井集", Material.ORANGE_TERRACOTTA, 0xFF8C1A,
            "彩绘砖墙配砂岩雕花，阶井里蓄着雨水，香料摊的彩棚连成一片。印度村庄靠商贸和手艺兴旺，层层叠起的砂岩塔门是它的骄傲。",
            "彩绘砖与彩色陶瓦 + 雕花砂岩 + 暖色布棚 + 灯笼",
            new String[]{"异乡客", "街坊", "熟脸买主", "莲塔挚友"},
            new String[]{"painted_house", "stepwell", "spice_market", "shikhara"},
            goods(
                    new GoodDef("indian_chai", "香料奶茶", Material.HONEY_BOTTLE, 1, 8, "饮用：生命恢复 I 8 秒、饱和度 +2", true),
                    new GoodDef("indian_mango", "芒果酥", Material.PUMPKIN_PIE, 1, 18, "食用：伤害吸收 I 60 秒、饱和度 +4", true),
                    new GoodDef("indian_tile", "彩釉陶砖", Material.ORANGE_GLAZED_TERRACOTTA, 2, 20, "建筑装饰材料，无食用效果", false)),
            accepts(Material.SUGAR_CANE, 2, Material.SANDSTONE, 2, Material.BRICKS, 2),
            Set.of(Material.BRICKS, Material.PINK_TERRACOTTA, Material.YELLOW_TERRACOTTA, Material.ORANGE_TERRACOTTA,
                    Material.SANDSTONE, Material.CHISELED_SANDSTONE, Material.SMOOTH_SANDSTONE,
                    Material.SANDSTONE_STAIRS, Material.GOLD_BLOCK, Material.LANTERN)),

    MAYA("maya", "玛雅", "石阶坪", Material.STONE_BRICKS, 0x4CAF50,
            "石台一层层垒起，浮雕记录着雨季与收获。玛雅村庄围着石雕广场和可可晒场生活，中央的阶梯金字塔顶殿在阳光下闪着金饰。",
            "层叠石砌 + 赭红门框 + 木与茅草 + 金饰",
            new String[]{"陌路旅人", "阶前访客", "石雕知音", "圣台挚友"},
            new String[]{"stone_house", "carving_plaza", "cocoa_yard", "pyramid"},
            goods(
                    new GoodDef("maya_cocoa", "苦可可饮", Material.BEETROOT_SOUP, 1, 10, "饮用：速度 I 60 秒", true),
                    new GoodDef("maya_corn", "玉米烤饼", Material.BAKED_POTATO, 1, 20, "食用：跳跃提升 I 45 秒、饱和度 +3", true),
                    new GoodDef("maya_gold", "金饰片", Material.GOLD_NUGGET, 4, 24, "材料，无食用效果", false)),
            accepts(Material.COCOA_BEANS, 2, Material.COBBLESTONE, 1, Material.GOLD_NUGGET, 4),
            Set.of(Material.STONE_BRICKS, Material.CHISELED_STONE_BRICKS, Material.MOSSY_STONE_BRICKS,
                    Material.STONE_BRICK_STAIRS, Material.STONE_BRICK_SLAB, Material.RED_TERRACOTTA,
                    Material.YELLOW_TERRACOTTA, Material.GOLD_BLOCK)),

    JAPANESE("japanese", "日本", "樱落社", Material.RED_TERRACOTTA, 0xFF9EC4,
            "石灯笼夹着参道，朱红鸟居后面是神社本殿；神社旁是水田和町屋，山坡上立着五重塔。日本村庄讲究木构与四季，春天的樱花会落满参道。",
            "朱红木构 + 白墙 + 深瓦 + 樱与灯笼",
            new String[]{"迷路旅人", "参道熟人", "町屋贵客", "塔下挚友"},
            new String[]{"machiya", "rice_paddy", "shrine", "pagoda"},
            goods(
                    new GoodDef("japanese_matcha", "抹茶", Material.HONEY_BOTTLE, 1, 9, "饮用：生命恢复 I 6 秒、饱和度 +1", true),
                    new GoodDef("japanese_sakura", "樱饼", Material.COOKIE, 1, 18, "食用：速度 I 45 秒、跳跃提升 I 30 秒", true),
                    new GoodDef("japanese_paper", "和纸", Material.PAPER, 4, 14, "材料，无食用效果", false)),
            accepts(Material.WHEAT, 2, Material.PAPER, 2, Material.SPRUCE_LOG, 2),
            Set.of(Material.RED_TERRACOTTA, Material.WHITE_TERRACOTTA, Material.DARK_OAK_STAIRS,
                    Material.DARK_OAK_PLANKS, Material.DEEPSLATE_TILE_SLAB, Material.CHERRY_PLANKS,
                    Material.CHERRY_LEAVES, Material.GOLD_BLOCK, Material.LANTERN)),

    BYZANTINE("byzantine", "拜占庭", "金穹港", Material.GOLD_BLOCK, 0xFFD700,
            "石柱撑着圆拱，砖砌圆顶下镶着金蓝马赛克。拜占庭村庄从石柱民居和柱廊市场起家，最后在中央建起金顶大圣殿，圆顶是全村的中心。",
            "厚石墙 + 圆拱 + 砖砌圆顶 + 金蓝马赛克 + 柱廊",
            new String[]{"外乡人", "柱廊熟人", "金顶贵宾", "金穹挚友"},
            new String[]{"column_house", "mosaic_workshop", "stoa_market", "golden_dome"},
            goods(
                    new GoodDef("byzantine_mead", "蜜酒", Material.HONEY_BOTTLE, 1, 10, "饮用：伤害吸收 I 90 秒", true),
                    new GoodDef("byzantine_bread", "芝麻环面包", Material.BREAD, 1, 20, "食用：饱和度 +4、生命恢复 I 8 秒", true),
                    new GoodDef("byzantine_mosaic", "马赛克陶片", Material.LIGHT_BLUE_GLAZED_TERRACOTTA, 2, 22, "建筑装饰材料，无食用效果", false)),
            accepts(Material.SANDSTONE, 2, Material.BRICKS, 2, Material.WHITE_WOOL, 3),
            Set.of(Material.STONE_BRICKS, Material.BRICKS, Material.BRICK_STAIRS, Material.GOLD_BLOCK,
                    Material.LIGHT_BLUE_GLAZED_TERRACOTTA, Material.YELLOW_GLAZED_TERRACOTTA,
                    Material.BLUE_TERRACOTTA, Material.SANDSTONE_STAIRS)),

    SELJUK("seljuk", "塞尔柱", "香料驿", Material.CYAN_TERRACOTTA, 0x20B2AA,
            "泥砖平顶房围着商队驿站的院子，巴扎的拱顶巷子里挂着织毯，香料和灯油的味道混在一起。塞尔柱村庄是旅途中的歇脚处，双塔门楼上镶着绿松石。",
            "泥砖厚墙 + 平顶木梁 + 尖拱 + 绿松石 + 织毯",
            new String[]{"驼队过客", "巴扎熟客", "拱门贵客", "绿穹挚友"},
            new String[]{"mud_house", "caravanserai", "bazaar", "turquoise_gate"},
            goods(
                    new GoodDef("seljuk_pomegranate", "石榴汁", Material.HONEY_BOTTLE, 1, 9, "饮用：速度 I 45 秒、饱和度 +1", true),
                    new GoodDef("seljuk_baklava", "果仁蜜饼", Material.COOKIE, 1, 20, "食用：饱和度 +4、伤害吸收 I 60 秒", true),
                    new GoodDef("seljuk_carpet", "手织毯", Material.RED_CARPET, 2, 18, "建筑装饰材料，无食用效果", false)),
            accepts(Material.SAND, 1, Material.RED_WOOL, 2, Material.WHEAT, 2),
            Set.of(Material.MUD_BRICKS, Material.MUD_BRICK_STAIRS, Material.SANDSTONE_STAIRS,
                    Material.CHISELED_SANDSTONE, Material.CYAN_TERRACOTTA, Material.LIGHT_BLUE_TERRACOTTA,
                    Material.RED_CARPET, Material.RED_WOOL, Material.SANDSTONE)),

    INUIT("inuit", "因纽特", "雪屋湾", Material.SNOW_BLOCK, 0x7FD8FF,
            "雪砖垒成半圆雪屋，草皮盖着长屋的屋顶，风干架挂满鱼干。因纽特村庄在冰雪里点着暖灯，远处的极光冰塔用蓝冰和灯笼给归人指路。",
            "雪与冰 + 云杉木 + 草皮 + 兽皮 + 暖灯",
            new String[]{"雪外来客", "冰屋熟人", "长屋贵客", "极光挚友"},
            new String[]{"igloo", "turf_house", "fish_rack", "ice_spire"},
            goods(
                    new GoodDef("inuit_soup", "热鱼汤", Material.RABBIT_STEW, 1, 12, "饮用：抗火 I 30 秒（御寒）、饱和度 +2", true),
                    new GoodDef("inuit_berries", "风干浆果", Material.DRIED_KELP, 1, 16, "食用：夜视 I 90 秒", true),
                    new GoodDef("inuit_carving", "骨雕挂饰", Material.BONE, 2, 14, "材料，无食用效果", false)),
            accepts(Material.COD, 3, Material.BONE, 2, Material.SPRUCE_LOG, 2),
            Set.of(Material.SNOW_BLOCK, Material.PACKED_ICE, Material.BLUE_ICE, Material.SEA_LANTERN,
                    Material.BROWN_WOOL, Material.DRIED_KELP_BLOCK, Material.IRON_BARS, Material.GRASS_BLOCK));

    static final class GoodDef {
        final String id;
        final String name;
        final Material material;
        final int amount;
        final int price;
        final String effect;
        final boolean edible;

        GoodDef(String id, String name, Material material, int amount, int price, String effect, boolean edible) {
            this.id = id;
            this.name = name;
            this.material = material;
            this.amount = amount;
            this.price = price;
            this.effect = effect;
            this.edible = edible;
        }
    }

    final String id;
    final String displayName;
    final String defaultName;
    final Material icon;
    final int dustColor;
    final String intro;
    final String theme;
    final String[] titles;
    final String[] projectIds;
    private final List<GoodDef> goods;
    final LinkedHashMap<Material, Integer> accepts;
    private final Set<Material> signatureMaterials;

    VillageCulture(String id, String displayName, String defaultName, Material icon, int dustColor,
                   String intro, String theme, String[] titles, String[] projectIds,
                   List<GoodDef> goods, LinkedHashMap<Material, Integer> accepts, Set<Material> signatureMaterials) {
        this.id = id;
        this.displayName = displayName;
        this.defaultName = defaultName;
        this.icon = icon;
        this.dustColor = dustColor;
        this.intro = intro;
        this.theme = theme;
        this.titles = titles;
        this.projectIds = projectIds;
        this.goods = goods;
        this.accepts = accepts;
        this.signatureMaterials = signatureMaterials;
    }

    private static List<GoodDef> goods(GoodDef... g) {
        return Collections.unmodifiableList(Arrays.asList(g));
    }

    private static LinkedHashMap<Material, Integer> accepts(Object... pairs) {
        LinkedHashMap<Material, Integer> m = new LinkedHashMap<>();
        for (int i = 0; i + 1 < pairs.length; i += 2) m.put((Material) pairs[i], (Integer) pairs[i + 1]);
        return m;
    }

    List<GoodDef> goods() {
        return goods;
    }

    String title(int tier) {
        return titles[Math.max(0, Math.min(titles.length - 1, tier))];
    }

    Set<Material> signatureMaterials() {
        return signatureMaterials;
    }

    /** 广场地面方块（局部坐标 rx,rz ∈ [-5,5]，铺在 y=ay）。 */
    Material plazaAt(int rx, int rz) {
        boolean edge = Math.abs(rx) == 5 || Math.abs(rz) == 5;
        int s = Math.floorMod(rx + rz, 4);
        int ax = Math.abs(rx), az = Math.abs(rz);
        return switch (this) {
            case NORMAN -> edge ? Material.COBBLESTONE : (s == 0 ? Material.SPRUCE_PLANKS : Material.STONE_BRICKS);
            case INDIAN -> edge ? Material.SMOOTH_SANDSTONE
                    : ((ax + az) % 3 == 0 ? Material.ORANGE_TERRACOTTA
                    : (rx == 0 || rz == 0 ? Material.PINK_TERRACOTTA : Material.SANDSTONE));
            case MAYA -> edge ? Material.COBBLESTONE
                    : ((s == 1 && (ax + az) % 2 == 0) ? Material.MOSSY_STONE_BRICKS : Material.STONE_BRICKS);
            case JAPANESE -> edge ? Material.COBBLESTONE
                    : ((rx + rz) % 3 == 0 ? Material.GRAVEL : Material.STONE_BRICKS);
            case BYZANTINE -> edge ? Material.SMOOTH_SANDSTONE
                    : ((rx == 0 || rz == 0) && (ax + az) % 2 == 0 ? Material.BRICKS : Material.STONE_BRICKS);
            case SELJUK -> edge ? Material.SANDSTONE
                    : ((rx == 0 || rz == 0) ? Material.RED_CARPET : Material.MUD_BRICKS);
            case INUIT -> edge ? Material.PACKED_ICE
                    : (s == 2 ? Material.SPRUCE_PLANKS : Material.SNOW_BLOCK);
        };
    }

    static VillageCulture byId(String id) {
        if (id == null) return null;
        String raw = id.trim();
        String k = raw.toLowerCase(Locale.ROOT);
        for (VillageCulture c : values()) {
            if (c.id.equals(k) || c.displayName.equals(raw)) return c;
        }
        return null;
    }

    static List<String> allIds() {
        return Arrays.stream(values()).map(c -> c.id).toList();
    }
}
