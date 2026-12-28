package site.zefx.jianghu;

import com.google.gson.JsonObject;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import net.kyori.adventure.text.format.TextDecoration;
import org.bukkit.Bukkit;
import org.bukkit.Color;
import org.bukkit.GameMode;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.Sound;
import org.bukkit.block.Block;
import org.bukkit.block.BlockState;
import org.bukkit.damage.DamageSource;
import org.bukkit.damage.DamageType;
import org.bukkit.entity.Enemy;
import org.bukkit.entity.Entity;
import org.bukkit.entity.EntityType;
import org.bukkit.entity.LivingEntity;
import org.bukkit.entity.Player;
import org.bukkit.entity.Tameable;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.block.BlockBreakEvent;
import org.bukkit.event.block.BlockPlaceEvent;
import org.bukkit.event.entity.EntityDamageByEntityEvent;
import org.bukkit.event.entity.EntityDamageEvent;
import org.bukkit.event.entity.EntityDeathEvent;
import org.bukkit.inventory.EquipmentSlot;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.ItemMeta;
import org.bukkit.inventory.meta.PotionMeta;
import org.bukkit.persistence.PersistentDataType;

import java.time.LocalDate;
import java.util.ArrayList;
import java.util.EnumSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.Set;
import java.util.UUID;

/** 月相道具：定义、发放、掉落，以及领地/伤害检查这些公用的小工具 */
final class MoonItems implements Listener {
    /** 池子：1 血月，2 黑月，3 死月，4 死月武器（只从死月凋零掉），7 商店道具（不掉落） */
    record Def(String id, int pool, Material mat, String model, int amount, int stack, String name, String... lore) {}

    static final Map<String, Def> DEFS = new LinkedHashMap<>();
    /** 道具可能用到的材质（从 DEFS 自动生成）；id() 先过滤材质，避免给普通物品克隆 ItemMeta */
    private static final Set<Material> ITEM_MATS;

    private static void def(String id, int pool, Material mat, String model, int amount, int stack, String name, String... lore) {
        DEFS.put(id, new Def(id, pool, mat, model, amount, stack, name, lore));
    }

    static {
        // ---- 血月池 ----
        def("thunder_arrow", 1, Material.ARROW, null, 6, 64, "雷击箭", "射中的地方落雷，不用等雷雨");
        def("blast_arrow", 1, Material.ARROW, null, 6, 64, "爆裂箭", "射中处小范围爆炸，只伤怪，不炸方块");
        def("frost_arrow", 1, Material.ARROW, null, 6, 64, "寒霜箭", "射中的生物 3 秒动不了");
        def("blood_potion", 1, Material.POTION, null, 1, 16, "血瓶", "喝下立刻回满血");
        def("blood_magnet", 1, Material.PAPER, "lodestone", 1, 16, "血月磁石", "主世界夜里右键，直接开启血月（用后消失）");
        def("homing_arrow", 1, Material.ARROW, null, 6, 64, "追踪箭", "飞行中自动拐向 20 格内最近的怪");
        def("hook_arrow", 1, Material.ARROW, null, 6, 64, "钩索箭", "插在方块上把你拉过去，落地不摔伤");
        def("tp_arrow", 1, Material.ARROW, null, 6, 64, "传送箭", "落在哪里就把你传到哪里，不伤人");
        def("light_arrow", 1, Material.ARROW, null, 8, 64, "光箭", "落地处插一支火把");
        def("pierce_arrow", 1, Material.ARROW, null, 8, 64, "穿透箭", "一箭穿过 4 个敌人");
        def("ore_finder", 1, Material.PAPER, "recovery_compass", 1, 1, "洞穴探测器", "右键让周围 16 格的矿石发光 10 秒（只有你看得到）", "冷却 30 秒");
        def("grow_powder", 1, Material.BONE_MEAL, null, 8, 64, "催熟粉", "右键地面，半径 4 格内的庄稼和树苗直接长成");
        def("morph_potion", 1, Material.POTION, null, 1, 16, "变身药水", "喝下后 1 分钟变成一只随机动物", "受伤或出手就变回来");
        def("firework_bow", 1, Material.BOW, null, 1, 1, "烟花弹弓", "射出彩色烟花，不伤人");
        def("horn", 1, Material.PAPER, "goat_horn", 1, 16, "全服喇叭", "右键输入一句话，全服大字公告（用后消失）");
        def("blood_mark", 1, Material.PAPER, "red_dye", 1, 16, "血月印记", "集齐血、黑、死三枚印记后右键，换称号「月相猎人」和 3000 金币");
        // ---- 黑月池 ----
        def("thunder_bow", 2, Material.BOW, null, 1, 1, "引雷弓", "射出的箭命中处落雷");
        def("multi_bow", 2, Material.BOW, null, 1, 1, "连射弓", "一次射三支箭，只花一支");
        def("vampire_sword", 2, Material.NETHERITE_SWORD, null, 1, 1, "吸血剑", "造成伤害的 15% 回到自己身上");
        def("tree_axe", 2, Material.DIAMOND_AXE, null, 1, 1, "连锁斧", "砍一块原木整棵树倒下（蹲下砍不触发）");
        def("area_pick", 2, Material.DIAMOND_PICKAXE, null, 1, 1, "范围镐", "一次挖 3×3，蹲下只挖一格");
        def("home_compass", 2, Material.COMPASS, null, 1, 1, "归家罗盘", "右键站着别动 3 秒，回到床边（没床回出生点）", "冷却 10 分钟");
        def("storm_trident", 2, Material.TRIDENT, null, 1, 1, "风暴三叉戟", "投出命中必落雷；蹲下右键向前冲刺（冷却 3 秒）");
        def("boomerang_axe", 2, Material.IRON_AXE, null, 1, 1, "回旋斧", "右键扔出去，砍中路上的怪再飞回手里");
        def("slow_sword", 2, Material.DIAMOND_SWORD, null, 1, 1, "减速剑", "打中的生物缓慢、跳不高 3 秒");
        def("wind_sword", 2, Material.DIAMOND_SWORD, null, 1, 1, "风刃剑", "右键向前发一道剑气，8 格内的怪受伤", "冷却 4 秒");
        def("thorns_chest", 2, Material.DIAMOND_CHESTPLATE, null, 1, 1, "反伤胸甲", "被近战打中时 30% 伤害还给对方");
        def("feather_boots", 2, Material.DIAMOND_BOOTS, null, 1, 1, "羽落靴", "穿上后不会摔伤");
        def("water_helmet", 2, Material.TURTLE_HELMET, null, 1, 1, "水息头盔", "在水下能呼吸、看得清");
        def("jump_legs", 2, Material.DIAMOND_LEGGINGS, null, 1, 1, "浮空护腿", "空中再按一次空格，二段跳");
        def("smelt_pick", 2, Material.DIAMOND_PICKAXE, null, 1, 1, "熔炉镐", "挖矿直接掉锭，沙子变玻璃");
        def("wide_hoe", 2, Material.DIAMOND_HOE, null, 1, 1, "广域锄头", "一次耕 5×5，顺手用背包里的种子种上");
        def("carry_glove", 2, Material.LEATHER, null, 1, 1, "搬运手套", "蹲下右键箱子或木桶，连东西整个收走", "再右键地面放下");
        def("pet_ball", 2, Material.HEART_OF_THE_SEA, null, 1, 1, "抓宠球", "右键动物或村民收进球里，再右键地面放出来");
        def("pocket_bench", 2, Material.PAPER, "crafting_table", 1, 1, "便携工作台", "右键工作台，蹲下右键铁砧，拿在副手右键附魔台");
        def("xp_bottle", 2, Material.PAPER, "experience_bottle", 1, 1, "经验瓶", "右键存入全部经验，再右键全部取出");
        def("death_compass", 2, Material.RECOVERY_COMPASS, null, 1, 16, "返死点罗盘", "右键传送到上次死亡的地方（用后消失）");
        def("fast_saddle", 2, Material.SADDLE, null, 1, 1, "快马鞍", "装在马上：跑得快 60%，跳得高 40%");
        def("rein", 2, Material.PAPER, "lead", 1, 1, "骑怪缰绳", "右键大部分生物就能骑上去，蹲下下来");
        def("black_mark", 2, Material.PAPER, "purple_dye", 1, 16, "黑月印记", "集齐血、黑、死三枚印记后右键，换称号「月相猎人」和 3000 金币");
        // ---- 死月池 ----
        def("totem_charm", 3, Material.PAPER, "totem_of_undying", 1, 16, "不死护符", "放在背包里，死亡时不掉东西不掉经验（用掉一个）");
        def("shadow_cloak", 3, Material.ELYTRA, null, 1, 1, "月影斗篷", "穿着时夜里看得清、走得快，怪离远了就不追你");
        def("fly_pack", 3, Material.PAPER, "phantom_membrane", 1, 16, "飞行券包", "右键得到 3 张全图飞行券");
        def("unbreak_badge", 3, Material.PAPER, "nether_star", 1, 1, "不碎徽章", "在铁砧上和工具、武器或盔甲合在一起，让它永不损坏");
        def("death_skull", 3, Material.WITHER_SKELETON_SKULL, null, 1, 1, "死月头颅", "死月之夜的战利品，可以摆放");
        def("execute_sword", 3, Material.NETHERITE_SWORD, null, 1, 1, "处决剑", "血量低于 20% 的怪一剑斩杀（Boss 除外）");
        def("quake_mace", 3, Material.MACE, null, 1, 1, "震地锤", "拿着从 3 格以上跳下，砸伤 5 格内的怪并击飞", "自己不受这次摔伤");
        def("soul_scythe", 3, Material.NETHERITE_HOE, null, 1, 1, "吸魂镰刀", "每杀一只怪伤害 +0.05，最多 +10");
        def("thor_hammer", 3, Material.PAPER, "mace", 1, 1, "雷神锤", "右键对准 40 格内的方块或生物落雷", "冷却 5 秒");
        def("ghost_coat", 3, Material.NETHERITE_CHESTPLATE, null, 1, 1, "幽灵外套", "受到致命伤害时免死，留 4 颗心并隐身加速", "冷却 10 分钟");
        def("team_beacon", 3, Material.PAPER, "beacon", 1, 16, "队友信标", "右键请所有在线玩家传送到你身边（对方同意才传）", "冷却 5 分钟");
        def("death_mark", 3, Material.PAPER, "black_dye", 1, 16, "死月印记", "集齐血、黑、死三枚印记后右键，换称号「月相猎人」和 3000 金币");
        // ---- 死月凋零专属武器 ----
        def("eclipse_blade", 4, Material.NETHERITE_SWORD, null, 1, 1, "月蚀之刃", "斩杀血量低于 20% 的怪 · 吸血 20%", "右键发剑气（冷却 3 秒）", "死月凋零的遗物");
        def("heaven_bow", 4, Material.BOW, null, 1, 1, "天罚之弓", "箭会追踪、命中落雷、穿透 4 个敌人", "死月凋零的遗物");
        def("wither_staff", 4, Material.BLAZE_ROD, null, 1, 1, "凋零之杖", "右键发射凋零头颅，只伤怪（冷却 1 秒）", "死月凋零的遗物");
        // ---- 暮色世界：召唤信物（暮色世界的怪掉） ----
        def("naga_token", 5, Material.PAPER, "turtle_scute", 1, 16, "娜迦信物", "在暮色世界里右键，召唤首领「娜迦」", "召唤后有冷却");
        def("lich_token", 5, Material.PAPER, "skeleton_skull", 1, 16, "巫妖信物", "在暮色世界里右键，召唤首领「巫妖」", "召唤后有冷却");
        def("hydra_token", 5, Material.PAPER, "fire_charge", 1, 16, "九头蛇信物", "在暮色世界里右键，召唤首领「九头蛇」", "召唤后有冷却");
        // ---- 暮色世界：首领奖励 ----
        def("naga_scale", 6, Material.DIAMOND_CHESTPLATE, null, 1, 1, "娜迦鳞甲", "护甲 9、韧性 3、击退抗性 +30%", "娜迦的遗物");
        def("lich_staff", 6, Material.STICK, "blaze_rod", 1, 1, "巫妖法杖", "右键发火球，只伤怪、不点火（冷却 2 秒）", "巫妖的遗物");
        def("lich_crown", 6, Material.GOLDEN_HELMET, null, 1, 1, "巫妖王冠", "护甲 4、生命 +2 颗心、不会损坏", "巫妖的遗物");
        def("hydra_fang", 6, Material.NETHERITE_SWORD, null, 1, 1, "九头蛇之牙", "攻击 11、火焰附加 II", "九头蛇的遗物");
        // ---- 合成道具（不掉落） ----
        def("militia_badge", 0, Material.PAPER, "emerald", 1, 16, "民兵徽章", "右键成年村民，把他训练成能巡逻和战斗的民兵", "绿宝石 ×1 + 铁锭 ×2 + 纸 ×1 合成");
        // ---- 商店道具（金币商店买，不掉落） ----
        def("build_wand", 7, Material.BLAZE_ROD, null, 1, 1, "建筑魔杖", "右键点两个斜对角方块面，用先点的那种方块铺满中间的面（一次最多 64 块）");
        EnumSet<Material> mats = EnumSet.noneOf(Material.class);
        for (Def d : DEFS.values()) mats.add(d.mat());
        ITEM_MATS = mats;
    }

    static final Set<EntityType> BOSSES = Set.of(EntityType.ELDER_GUARDIAN, EntityType.WARDEN, EntityType.WITHER, EntityType.ENDER_DRAGON);

    final JiangHu plugin;
    final NamespacedKey itemKey, bloodKey, markCoinsKey, markTitleKey;
    private final Random rnd = new Random();
    /** 正在兑换月相印记的玩家（防止连点重复走流程） */
    private final Set<UUID> redeeming = new java.util.HashSet<>();
    /** 我们自己发出的检查事件，自己的监听器要跳过 */
    static boolean checking = false;

    MoonItems(JiangHu plugin) {
        this.plugin = plugin;
        itemKey = JiangHu.key("jh_item");
        bloodKey = JiangHu.key("blood");
        markCoinsKey = JiangHu.key("mark_coins");
        markTitleKey = JiangHu.key("mark_title");
    }

    NamespacedKey key(String k) {
        return JiangHu.key(k);
    }

    static NamedTextColor color(int pool) {
        return pool == 1 ? NamedTextColor.RED : pool == 2 ? NamedTextColor.DARK_PURPLE : pool == 7 ? NamedTextColor.AQUA : pool >= 5 ? NamedTextColor.DARK_GREEN : NamedTextColor.GOLD;
    }

    static String poolName(int pool) {
        return pool == 0 ? "合成" : pool == 1 ? "血月" : pool == 2 ? "黑月" : pool == 3 ? "死月" : pool == 5 ? "暮色世界" : pool == 6 ? "暮色首领" : pool == 7 ? "商店" : "死月凋零";
    }

    // ---------- 物品 ----------
    ItemStack create(String id, int amount) {
        Def d = DEFS.get(id);
        if (d == null) return null;
        ItemStack it = new ItemStack(d.mat(), Math.max(1, amount));
        ItemMeta m = it.getItemMeta();
        m.customName(Component.text(d.name(), color(d.pool())).decoration(TextDecoration.ITALIC, false));
        List<Component> lore = new ArrayList<>();
        for (String l : d.lore()) lore.add(Component.text(l, NamedTextColor.GRAY).decoration(TextDecoration.ITALIC, false));
        if (d.pool() != 7) // 商店道具不加来源行
            lore.add(Component.text(d.pool() == 0 ? "合成道具" : poolName(d.pool()) + (d.pool() == 4 ? "" : "掉落"), color(d.pool())).decoration(TextDecoration.ITALIC, false));
        m.lore(lore);
        if (d.model() != null) m.setItemModel(NamespacedKey.minecraft(d.model()));
        look(id, m);
        if (d.stack() != it.getMaxStackSize()) m.setMaxStackSize(d.stack());
        if (d.pool() >= 3 && d.pool() <= 6) m.setEnchantmentGlintOverride(true);
        if (m instanceof PotionMeta pm) pm.setColor(id.equals("blood_potion") ? Color.fromRGB(0xB0102A) : Color.fromRGB(0x8A3FD1));
        m.getPersistentDataContainer().set(itemKey, PersistentDataType.STRING, id);
        if (plugin.twilightBoss != null) plugin.twilightBoss.decorate(id, m);
        it.setItemMeta(m);
        return it;
    }

    /**
     * 外观：custom_model_data 写一个 "jianghu:<道具id>"。服务器的资源包里，原版物品定义按这个字符串换成我们的模型；
     * 没装资源包的玩家看到的就是原版样子（item_model 仍是原版物品，不会变成紫黑方块）。
     */
    static void look(String id, ItemMeta m) {
        String want = "jianghu:" + id;
        org.bukkit.inventory.meta.components.CustomModelDataComponent c = m.getCustomModelDataComponent();
        if (c.getStrings().equals(List.of(want))) return;
        c.setStrings(List.of(want));
        m.setCustomModelDataComponent(c);
    }

    /** 以前发的道具没有外观标记：补上（返回是否改了） */
    boolean refreshLook(ItemStack it) {
        if (it == null || !ITEM_MATS.contains(it.getType()) || !it.hasItemMeta()) return false;
        ItemMeta m = it.getItemMeta();
        if (m == null) return false;
        String id = m.getPersistentDataContainer().get(itemKey, PersistentDataType.STRING);
        if (id == null || !DEFS.containsKey(id)) return false;
        if (m.getCustomModelDataComponent().getStrings().equals(List.of("jianghu:" + id))) return false;
        look(id, m);
        it.setItemMeta(m);
        return true;
    }

    void refreshLooks(org.bukkit.inventory.Inventory inv) {
        if (inv == null || inv.getHolder() instanceof MenuGui.Gui || inv.getHolder() instanceof ShopGui.Holder) return;
        ItemStack[] c = inv.getContents();
        for (int i = 0; i < c.length; i++)
            if (c[i] != null && refreshLook(c[i])) inv.setItem(i, c[i]);
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void onJoinLooks(org.bukkit.event.player.PlayerJoinEvent e) {
        Player p = e.getPlayer();
        refreshLooks(p.getInventory());
        refreshLooks(p.getEnderChest());
        // 上次印记兑换没发完（断网/关服/退出）：带着原来的请求编号接着办，不会重复发
        if (marksPending(p) && has(p, "blood_mark") && has(p, "black_mark") && has(p, "death_mark"))
            Bukkit.getScheduler().runTaskLater(plugin, () -> { if (p.isOnline()) redeemMarks(p); }, 40L);
    }

    private boolean marksPending(Player p) {
        var pdc = p.getPersistentDataContainer();
        return pdc.get(markCoinsKey, PersistentDataType.STRING) != null
                || pdc.get(markTitleKey, PersistentDataType.STRING) != null;
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onOpenLooks(org.bukkit.event.inventory.InventoryOpenEvent e) {
        refreshLooks(e.getInventory()); // 箱子、木桶等（玩家背包进服时已经补过）
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onPickupLooks(org.bukkit.event.entity.EntityPickupItemEvent e) {
        ItemStack it = e.getItem().getItemStack();
        if (refreshLook(it)) e.getItem().setItemStack(it);
    }

    /** 道具 id；普通物品返回 null */
    String id(ItemStack it) {
        if (it == null || !ITEM_MATS.contains(it.getType()) || !it.hasItemMeta()) return null;
        return it.getItemMeta().getPersistentDataContainer().get(itemKey, PersistentDataType.STRING);
    }

    boolean is(ItemStack it, String id) {
        Def d = DEFS.get(id);
        if (d == null || it == null || it.getType() != d.mat() || !it.hasItemMeta()) return false;
        return id.equals(it.getItemMeta().getPersistentDataContainer().get(itemKey, PersistentDataType.STRING));
    }

    /** 改道具 lore 里以某个前缀开头的那一行（没有就加在最前） */
    static void setLoreLine(ItemMeta m, String prefix, String text) {
        List<Component> lore = m.lore() == null ? new ArrayList<>() : new ArrayList<>(m.lore());
        Component line = Component.text(prefix + text, NamedTextColor.AQUA).decoration(TextDecoration.ITALIC, false);
        for (int i = 0; i < lore.size(); i++) {
            String plain = net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer.plainText().serialize(lore.get(i));
            if (plain.startsWith(prefix)) {
                lore.set(i, line);
                m.lore(lore);
                return;
            }
        }
        lore.add(0, line);
        m.lore(lore);
    }

    void give(Player p, String id, int amount) {
        Def d = DEFS.get(id);
        if (d == null) return;
        int stack = Math.max(1, d.stack());
        while (amount > 0) {
            int n = Math.min(stack, amount);
            amount -= n;
            ItemStack it = create(id, n);
            for (ItemStack left : p.getInventory().addItem(it).values()) p.getWorld().dropItemNaturally(p.getLocation(), left);
        }
    }

    /** 手上的道具用掉一个 */
    static void consume(Player p, EquipmentSlot hand) {
        ItemStack it = p.getInventory().getItem(hand == null ? EquipmentSlot.HAND : hand);
        if (it == null || it.getType().isAir()) return;
        it.setAmount(it.getAmount() - 1);
        p.getInventory().setItem(hand == null ? EquipmentSlot.HAND : hand, it.getAmount() <= 0 ? null : it);
    }

    /** 背包里拿走一个指定道具；返回是否拿到 */
    boolean takeOne(Player p, String id) {
        ItemStack[] c = p.getInventory().getContents();
        for (int i = 0; i < c.length; i++) {
            if (!is(c[i], id)) continue;
            c[i].setAmount(c[i].getAmount() - 1);
            p.getInventory().setItem(i, c[i].getAmount() <= 0 ? null : c[i]);
            return true;
        }
        return false;
    }

    boolean has(Player p, String id) {
        for (ItemStack it : p.getInventory().getContents()) if (is(it, id)) return true;
        return false;
    }

    /** 道具冷却存玩家 PDC（LONG 到期毫秒时间戳），重启不丢；过期时间到了就当没有 */
    private NamespacedKey cooldownKey(String id) {
        return JiangHu.key("jh_cd_" + id);
    }

    /** 冷却：可用返回 true 并开始计时；冷却中在 actionbar 提示 */
    boolean cooldown(Player p, String id, double seconds) {
        NamespacedKey k = cooldownKey(id);
        long now = System.currentTimeMillis();
        Long until = p.getPersistentDataContainer().get(k, PersistentDataType.LONG);
        if (until != null && until > now) {
            p.sendActionBar(Component.text("冷却中，还剩 " + (int) Math.ceil((until - now) / 1000.0) + " 秒", NamedTextColor.GRAY));
            return false;
        }
        p.getPersistentDataContainer().set(k, PersistentDataType.LONG, now + (long) (seconds * 1000));
        return true;
    }

    /** 只看冷却好没好（不开始计时） */
    boolean ready(Player p, String id) {
        Long until = p.getPersistentDataContainer().get(cooldownKey(id), PersistentDataType.LONG);
        long now = System.currentTimeMillis();
        if (until == null || until <= now) return true;
        p.sendActionBar(Component.text("冷却中，还剩 " + (int) Math.ceil((until - now) / 1000.0) + " 秒", NamedTextColor.GRAY));
        return false;
    }

    void resetCooldown(Player p, String id) {
        p.getPersistentDataContainer().remove(cooldownKey(id));
    }

    double cfg(String path, double def) {
        return plugin.getConfig().getDouble(path, def);
    }

    static void bar(Player p, String text, NamedTextColor c) {
        p.sendActionBar(Component.text(text, c));
    }

    // ---------- 领地 / 伤害检查 ----------
    /** 能不能动这个方块（发一个破坏事件给领地插件看） */
    boolean canBreak(Player p, Block b) {
        checking = true;
        try {
            BlockBreakEvent ev = new BlockBreakEvent(b, p);
            ev.setDropItems(false);
            Bukkit.getPluginManager().callEvent(ev);
            return !ev.isCancelled();
        } catch (Throwable t) {
            return false;
        } finally {
            checking = false;
        }
    }

    /** 能不能在这里放方块 */
    boolean canPlace(Player p, Block at, Block against, Material type) {
        checking = true;
        try {
            BlockState old = at.getState();
            ItemStack hand = new ItemStack(type.isItem() ? type : Material.STONE);
            BlockPlaceEvent ev = new BlockPlaceEvent(at, old, against, hand, p, true, EquipmentSlot.HAND);
            Bukkit.getPluginManager().callEvent(ev);
            return !ev.isCancelled() && ev.canBuild();
        } catch (Throwable t) {
            return false;
        } finally {
            checking = false;
        }
    }

    /** 道具能不能伤这个实体：不伤玩家、不伤别人的宠物；动物等交给领地插件判断 */
    boolean mayHurt(Player p, Entity e) {
        if (!(e instanceof LivingEntity) || e.equals(p) || e instanceof Player || e.isDead()) return false;
        if (e instanceof org.bukkit.entity.ArmorStand) return false;
        if (e instanceof Tameable t && t.isTamed() && t.getOwnerUniqueId() != null && !t.getOwnerUniqueId().equals(p.getUniqueId())) return false;
        if (e instanceof Enemy) return true;
        checking = true;
        try {
            DamageSource src = DamageSource.builder(DamageType.PLAYER_ATTACK).withDirectEntity(p).withCausingEntity(p).build();
            EntityDamageByEntityEvent ev = new EntityDamageByEntityEvent(p, e, EntityDamageEvent.DamageCause.ENTITY_ATTACK, src, 1.0);
            Bukkit.getPluginManager().callEvent(ev);
            return !ev.isCancelled();
        } catch (Throwable t) {
            return false;
        } finally {
            checking = false;
        }
    }

    /** 敌对生物（道具范围伤害只打这些） */
    static boolean hostile(Entity e) {
        return e instanceof Enemy && e instanceof LivingEntity && !e.isDead();
    }

    /** 用道具伤害：走正常的伤害事件，领地/保护插件都能拦 */
    void hurt(Player p, LivingEntity e, double dmg) {
        if (!mayHurt(p, e)) return;
        e.damage(dmg, p);
    }

    // ---------- 领地查询（GriefPrevention，反射） ----------
    private java.lang.reflect.Method gpClaimAt;
    private Object gpStore;
    private boolean gpTried;
    private boolean gpFailed;
    private boolean gpWarned;

    /** 是否在任何领地里；查询失败（反射异常/无 GriefPrevention）返回 null，调用方可保守视为被占用 */
    Boolean claimState(Location l) {
        if (gpFailed) return null;
        try {
            if (!gpTried) {
                gpTried = true;
                Class<?> gp = Class.forName("me.ryanhamshire.GriefPrevention.GriefPrevention");
                Class<?> claim = Class.forName("me.ryanhamshire.GriefPrevention.Claim");
                gpStore = gp.getField("dataStore").get(gp.getField("instance").get(null));
                gpClaimAt = gpStore.getClass().getMethod("getClaimAt", Location.class, boolean.class, claim);
            }
            if (gpStore == null) return null;
            return gpClaimAt.invoke(gpStore, l, true, null) != null;
        } catch (Throwable t) {
            gpFailed = true;
            if (!gpWarned) {
                gpWarned = true;
                plugin.getLogger().warning("领地查询失败（GriefPrevention 反射异常，选址等将保守按领地内处理）：" + t);
            }
            return null;
        }
    }

    /** 这个位置在不在任何领地里（查询失败时返回 false；需要保守判定的场景用 claimState） */
    boolean inAnyClaim(Location l) {
        return Boolean.TRUE.equals(claimState(l));
    }

    // ---------- 掉落 ----------
    ItemStack randomFrom(int pool) {
        List<String> ids = new ArrayList<>();
        for (Def d : DEFS.values()) if (d.pool() == pool) ids.add(d.id());
        if (ids.isEmpty()) return null;
        String id = ids.get(rnd.nextInt(ids.size()));
        return create(id, DEFS.get(id).amount());
    }

    static String nameOf(ItemStack it) {
        if (it == null) return "";
        ItemMeta m = it.getItemMeta();
        Component c = m != null && m.customName() != null ? m.customName() : Component.translatable(it.getType().translationKey());
        String s = net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer.plainText().serialize(c);
        return it.getAmount() > 1 ? s + " ×" + it.getAmount() : s;
    }

    /** 死月头颅：写上击杀者和日期 */
    void signSkull(ItemStack it, String killer) {
        if (!is(it, "death_skull")) return;
        ItemMeta m = it.getItemMeta();
        List<Component> lore = m.lore() == null ? new ArrayList<>() : new ArrayList<>(m.lore());
        lore.add(Component.text(killer + " · " + LocalDate.now(), NamedTextColor.WHITE).decoration(TextDecoration.ITALIC, false));
        m.lore(lore);
        it.setItemMeta(m);
    }

    @EventHandler(priority = EventPriority.HIGH)
    public void onKill(EntityDeathEvent e) {
        LivingEntity m = e.getEntity();
        Player k = m.getKiller();
        if (k == null || !(m instanceof Enemy) || m.fromMobSpawner() || BOSSES.contains(m.getType())) return;
        if (m.getWorld().getEnvironment() != org.bukkit.World.Environment.NORMAL) return;
        if (plugin.twilight != null && plugin.twilight.is(m.getWorld())) return; // 暮色世界有自己的掉落
        Byte tag = m.getPersistentDataContainer().get(bloodKey, PersistentDataType.BYTE);
        int kind = Math.max(tag == null ? 0 : tag, plugin.gameplay.moon());
        if (kind <= 0 || kind > 3) return;
        double chance = cfg("moon-item-chance-" + (kind == 1 ? "blood" : kind == 2 ? "black" : "death"), kind == 1 ? 0.02 : kind == 2 ? 0.03 : 0.05);
        if (plugin.levelBonus != null) chance *= plugin.levelBonus.dropMultiplier(k);
        if (rnd.nextDouble() >= chance) return;
        ItemStack it = randomFrom(kind);
        if (it == null) return;
        signSkull(it, k.getName());
        e.getDrops().add(it);
        String what = nameOf(it);
        if (kind == 1) {
            JiangHu.msg(k, Component.text("你在血月里得到了 ", NamedTextColor.GRAY).append(Component.text("[" + what + "]", NamedTextColor.RED)));
            k.playSound(k.getLocation(), Sound.ENTITY_PLAYER_LEVELUP, 0.6f, 1.6f);
        } else {
            Bukkit.broadcast(JiangHu.PREFIX.append(Component.text(k.getName() + " 在" + poolName(kind) + "里得到了 ", NamedTextColor.GRAY))
                    .append(Component.text("[" + what + "]", color(kind))));
            for (Player o : Bukkit.getOnlinePlayers()) o.playSound(o.getLocation(), Sound.UI_TOAST_CHALLENGE_COMPLETE, 0.5f, kind == 3 ? 0.7f : 1.2f);
        }
    }

    // ---------- 月相印记：三枚齐了换称号和金币 ----------
    enum GrantResult { OK, FAILED, UNCERTAIN }

    void redeemMarks(Player p) {
        if (!has(p, "blood_mark") || !has(p, "black_mark") || !has(p, "death_mark")) {
            bar(p, "要血月、黑月、死月三枚印记都在背包里才能兑换", NamedTextColor.YELLOW);
            return;
        }
        UUID u = p.getUniqueId();
        if (!redeeming.add(u)) {
            bar(p, "正在兑换，稍等一下", NamedTextColor.GRAY);
            return;
        }
        redeemNext(p, u);
    }

    /** 先发金币再发称号；每个阶段的 rid 记在玩家 PDC 里（done 表示已确认），印记等两样都成功后才扣 */
    private void redeemNext(Player p, UUID u) {
        if (!p.isOnline()) {
            redeeming.remove(u);
            return;
        }
        var pdc = p.getPersistentDataContainer();
        String coinsRid = pdc.get(markCoinsKey, PersistentDataType.STRING);
        if (!"done".equals(coinsRid)) {
            String rid = coinsRid != null ? coinsRid : "markc-" + UUID.randomUUID();
            if (coinsRid == null) pdc.set(markCoinsKey, PersistentDataType.STRING, rid);
            int coins = (int) cfg("moon-mark-coins", 3000);
            grantRetry(p, "coins", coins, "", rid, res -> {
                if (!p.isOnline()) {
                    redeeming.remove(u);
                    return;
                }
                if (res == GrantResult.OK) {
                    p.getPersistentDataContainer().set(markCoinsKey, PersistentDataType.STRING, "done");
                    redeemNext(p, u);
                } else if (res == GrantResult.FAILED) {
                    p.getPersistentDataContainer().remove(markCoinsKey);
                    redeeming.remove(u);
                    JiangHu.msg(p, "&c金币没发出去，印记还在，稍后再试");
                } else {
                    redeeming.remove(u);
                    JiangHu.msg(p, "&e金币发放结果还没确认，稍后再右键印记继续（不会重复发）");
                }
            });
            return;
        }
        String titleRid = pdc.get(markTitleKey, PersistentDataType.STRING);
        if (!"done".equals(titleRid)) {
            String rid = titleRid != null ? titleRid : "markt-" + UUID.randomUUID();
            if (titleRid == null) pdc.set(markTitleKey, PersistentDataType.STRING, rid);
            grantRetry(p, "title", 0, "月相猎人", rid, res -> {
                if (!p.isOnline()) {
                    redeeming.remove(u);
                    return;
                }
                if (res == GrantResult.OK) {
                    p.getPersistentDataContainer().set(markTitleKey, PersistentDataType.STRING, "done");
                    redeemNext(p, u);
                } else if (res == GrantResult.FAILED) {
                    p.getPersistentDataContainer().remove(markTitleKey);
                    redeeming.remove(u);
                    JiangHu.msg(p, "&e称号没设置成功，金币已到账，稍后再右键印记领称号");
                } else {
                    redeeming.remove(u);
                    JiangHu.msg(p, "&e称号发放结果还没确认，稍后再右键印记继续（不会重复发）");
                }
            });
            return;
        }
        finishMarks(p, u);
    }

    private void finishMarks(Player p, UUID u) {
        redeeming.remove(u);
        if (!p.isOnline()) return;
        boolean a = takeOne(p, "blood_mark");
        boolean b = takeOne(p, "black_mark");
        boolean c = takeOne(p, "death_mark");
        if (!a || !b || !c) plugin.getLogger().warning("月相印记兑换完成但背包里没集齐三枚印记：" + p.getName());
        p.getPersistentDataContainer().remove(markCoinsKey);
        p.getPersistentDataContainer().remove(markTitleKey);
        Bukkit.broadcast(JiangHu.PREFIX.append(Component.text(p.getName() + " 集齐了三枚月相印记，成为「月相猎人」！", NamedTextColor.GOLD)));
        p.playSound(p.getLocation(), Sound.UI_TOAST_CHALLENGE_COMPLETE, 1f, 1f);
    }

    /** 发放；结果不确定时用同一个 rid 最多再试 2 次（1 秒、2 秒后），重试完仍不确定才回调 UNCERTAIN */
    void grantRetry(Player p, String kind, int amount, String text, String rid, java.util.function.Consumer<GrantResult> done) {
        grantRetry(p, kind, amount, text, rid, done, 0);
    }

    private void grantRetry(Player p, String kind, int amount, String text, String rid, java.util.function.Consumer<GrantResult> done, int retries) {
        grant(p, kind, amount, text, rid, res -> {
            if (res != GrantResult.UNCERTAIN || retries >= 2 || !p.isOnline()) {
                done.accept(res);
                return;
            }
            try {
                Bukkit.getScheduler().runTaskLater(plugin, () -> grantRetry(p, kind, amount, text, rid, done, retries + 1), 20L << retries);
            } catch (RuntimeException ex) {
                done.accept(res);
            }
        });
    }

    /** 让网页发东西：fly_global（张数）、coins（金币）、title（称号）。带 rid 时网页按 rid 去重；网页还没更新时退回旧接口 */
    void grant(Player p, String kind, int amount, String text, String rid, java.util.function.Consumer<GrantResult> done) {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("uuid", p.getUniqueId().toString());
        body.put("name", p.getName());
        body.put("kind", kind);
        body.put("amount", amount);
        body.put("text", text);
        body.put("reason", "月相道具");
        if (rid != null) body.put("rid", rid);
        try {
            plugin.api.post("/api/server/grant", body).whenComplete((r, err) -> {
                if (!plugin.runMain(() -> grantResult(p, kind, amount, text, rid, r, err, done)))
                    plugin.getLogger().warning("发放回调未执行（插件已停用）：" + kind + " " + rid);
            });
        } catch (RuntimeException ex) { // 请求还没发出去，肯定没发
            done.accept(GrantResult.FAILED);
        }
    }

    private void grantResult(Player p, String kind, int amount, String text, String rid, JsonObject r, Throwable err,
                             java.util.function.Consumer<GrantResult> done) {
        if (err != null || r == null) {
            done.accept(err != null && Api.notSent(err) ? GrantResult.FAILED : GrantResult.UNCERTAIN);
            return;
        }
        if (r.has("_not_sent")) {
            boolean notSent = r.get("_not_sent").isJsonPrimitive() && r.get("_not_sent").getAsBoolean();
            done.accept(notSent ? GrantResult.FAILED : GrantResult.UNCERTAIN);
            return;
        }
        int st = r.has("_status") && r.get("_status").isJsonPrimitive() ? r.get("_status").getAsInt() : 0;
        if (!r.has("error")) {
            done.accept(GrantResult.OK);
            return;
        }
        if (st == 404) {
            legacyGrant(p, kind, amount, text, done);
            return;
        }
        boolean notJson = r.has("_not_json");
        if (notJson || st <= 0 || st >= 500) {
            done.accept(GrantResult.UNCERTAIN);
            return;
        }
        if (p.isOnline()) JiangHu.msg(p, "&c" + r.get("error").getAsString());
        done.accept(GrantResult.FAILED);
    }

    /** 旧版网页还不认 /api/server/grant 时退回管理接口 / 直接设后缀 */
    private void legacyGrant(Player p, String kind, int amount, String text, java.util.function.Consumer<GrantResult> done) {
        if (kind.equals("title")) {
            Bukkit.dispatchCommand(Bukkit.getConsoleSender(), "lp user " + p.getUniqueId() + " meta removesuffix 50");
            Bukkit.dispatchCommand(Bukkit.getConsoleSender(), "lp user " + p.getUniqueId() + " meta setsuffix 50 \" &7「" + text + "」\"");
            if (p.isOnline()) JiangHu.msg(p, "&a称号已设置为「" + text + "」");
            done.accept(GrantResult.OK);
            return;
        }
        String act = kind.equals("coins") ? "coins" : "fly_global";
        try {
            plugin.api.post("/api/server/admin", Map.of("by", "月相道具", "action", act, "target", p.getName(), "amount", amount, "mode", "add", "rewards", false))
                    .whenComplete((r2, err2) -> {
                        if (!plugin.runMain(() -> legacyGrantResult(p, r2, err2, done)))
                            plugin.getLogger().warning("旧版网页发放回调未执行（插件已停用）：" + kind + " " + p.getName());
                    });
        } catch (RuntimeException ex) {
            done.accept(GrantResult.FAILED);
        }
    }

    private void legacyGrantResult(Player p, JsonObject r, Throwable err, java.util.function.Consumer<GrantResult> done) {
        if (err != null || r == null) {
            done.accept(err != null && Api.notSent(err) ? GrantResult.FAILED : GrantResult.UNCERTAIN);
            return;
        }
        if (r.has("_not_sent")) {
            boolean notSent = r.get("_not_sent").isJsonPrimitive() && r.get("_not_sent").getAsBoolean();
            done.accept(notSent ? GrantResult.FAILED : GrantResult.UNCERTAIN);
            return;
        }
        if (!r.has("error")) {
            done.accept(GrantResult.OK);
            return;
        }
        int st = r.has("_status") && r.get("_status").isJsonPrimitive() ? r.get("_status").getAsInt() : 0;
        boolean notJson = r.has("_not_json");
        done.accept(notJson || st <= 0 || st >= 500 ? GrantResult.UNCERTAIN : GrantResult.FAILED);
    }

    // ---------- 管理员 ----------
    void adminGive(Player by, String[] args) {
        if (!AdminMode.active(by)) {
            JiangHu.msg(by, "&c只有管理员能用");
            return;
        }
        if (args.length < 3) {
            JiangHu.msg(by, "&e/jh give <玩家> <道具id> [数量]  &7道具列表在菜单「管理 → 月相道具」");
            return;
        }
        Player t = Bukkit.getPlayerExact(args[1]);
        if (t == null) {
            JiangHu.msg(by, "&c玩家不在线");
            return;
        }
        if (!DEFS.containsKey(args[2])) {
            JiangHu.msg(by, "&c没有这个道具：" + args[2]);
            return;
        }
        int n = 1;
        if (args.length > 3) try {
            n = Math.max(1, Math.min(640, Integer.parseInt(args[3])));
        } catch (NumberFormatException ignored) {
        }
        give(t, args[2], n);
        JiangHu.msg(by, "&a已给 " + t.getName() + " " + DEFS.get(args[2]).name() + " ×" + n);
    }

    static boolean survival(Player p) {
        return p.getGameMode() == GameMode.SURVIVAL || p.getGameMode() == GameMode.ADVENTURE;
    }

    JsonObject cacheOf(Player p) {
        return plugin.cache.get(p.getUniqueId());
    }
}
