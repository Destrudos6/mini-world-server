package site.zefx.jianghu;

import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import net.kyori.adventure.text.format.TextDecoration;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.event.player.PlayerItemConsumeEvent;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.ItemMeta;
import org.bukkit.persistence.PersistentDataType;
import org.bukkit.potion.PotionEffect;
import org.bukkit.potion.PotionEffectType;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/** 文化特产物品工厂、食物/饮料效果监听与数据自检。所有来源（商店、行商、委托）都走 stack()。 */
final class VillageGoods implements Listener {
    record Effect(PotionEffectType type, int seconds, int amplifier) {
    }

    private static final Map<String, List<Effect>> EFFECTS = new LinkedHashMap<>();
    private static final Map<String, Integer> SATURATION = new LinkedHashMap<>();

    static {
        EFFECTS.put("norman_cider", List.of(new Effect(PotionEffectType.SPEED, 45, 0)));
        EFFECTS.put("norman_candy_apple", List.of(
                new Effect(PotionEffectType.REGENERATION, 8, 0), new Effect(PotionEffectType.ABSORPTION, 60, 0)));

        EFFECTS.put("indian_chai", List.of(new Effect(PotionEffectType.REGENERATION, 8, 0)));
        SATURATION.put("indian_chai", 2);
        EFFECTS.put("indian_mango", List.of(new Effect(PotionEffectType.ABSORPTION, 60, 0)));
        SATURATION.put("indian_mango", 4);

        EFFECTS.put("maya_cocoa", List.of(new Effect(PotionEffectType.SPEED, 60, 0)));
        EFFECTS.put("maya_corn", List.of(new Effect(PotionEffectType.JUMP_BOOST, 45, 0)));
        SATURATION.put("maya_corn", 3);

        EFFECTS.put("japanese_matcha", List.of(new Effect(PotionEffectType.REGENERATION, 6, 0)));
        SATURATION.put("japanese_matcha", 1);
        EFFECTS.put("japanese_sakura", List.of(
                new Effect(PotionEffectType.SPEED, 45, 0), new Effect(PotionEffectType.JUMP_BOOST, 30, 0)));

        EFFECTS.put("byzantine_mead", List.of(new Effect(PotionEffectType.ABSORPTION, 90, 0)));
        EFFECTS.put("byzantine_bread", List.of(new Effect(PotionEffectType.REGENERATION, 8, 0)));
        SATURATION.put("byzantine_bread", 4);

        EFFECTS.put("seljuk_pomegranate", List.of(new Effect(PotionEffectType.SPEED, 45, 0)));
        SATURATION.put("seljuk_pomegranate", 1);
        EFFECTS.put("seljuk_baklava", List.of(new Effect(PotionEffectType.ABSORPTION, 60, 0)));
        SATURATION.put("seljuk_baklava", 4);

        EFFECTS.put("inuit_soup", List.of(new Effect(PotionEffectType.FIRE_RESISTANCE, 30, 0)));
        SATURATION.put("inuit_soup", 2);
        EFFECTS.put("inuit_berries", List.of(new Effect(PotionEffectType.NIGHT_VISION, 90, 0)));
    }

    private static final Map<String, String> EFFECT_NAMES = Map.of(
            "speed", "速度", "regeneration", "生命恢复", "absorption", "伤害吸收",
            "jump_boost", "跳跃提升", "fire_resistance", "抗火", "night_vision", "夜视");

    private final JiangHu plugin;
    private final NamespacedKey keyGood;

    VillageGoods(VillageManager manager) {
        this.plugin = manager.plugin;
        this.keyGood = manager.keyGood;
    }

    static VillageCulture cultureOf(String goodId) {
        if (goodId == null) return null;
        for (VillageCulture c : VillageCulture.values()) {
            for (VillageCulture.GoodDef g : c.goods()) if (g.id.equals(goodId)) return c;
        }
        return null;
    }

    static VillageCulture.GoodDef def(String goodId) {
        if (goodId == null) return null;
        for (VillageCulture c : VillageCulture.values()) {
            for (VillageCulture.GoodDef g : c.goods()) if (g.id.equals(goodId)) return g;
        }
        return null;
    }

    static List<Effect> effectsOf(String goodId) {
        List<Effect> l = EFFECTS.get(goodId);
        return l == null ? List.of() : l;
    }

    static int saturationOf(String goodId) {
        return SATURATION.getOrDefault(goodId, 0);
    }

    /** 统一工厂：所有特产物品都必须从这里生成，保证名称、lore、PDC 一致。 */
    ItemStack stack(String goodId, int amount) {
        VillageCulture.GoodDef g = def(goodId);
        if (g == null) throw new IllegalArgumentException("unknown good " + goodId);
        int n = Math.max(1, Math.min(Math.max(1, g.material.getMaxStackSize()), amount));
        ItemStack it = new ItemStack(g.material, n);
        ItemMeta meta = it.getItemMeta();
        if (meta != null) {
            meta.displayName(Component.text(g.name, NamedTextColor.GOLD).decoration(TextDecoration.ITALIC, false));
            List<Component> lore = new ArrayList<>();
            VillageCulture c = cultureOf(goodId);
            lore.add(Component.text((c == null ? "" : c.displayName + "文化") + "特产", NamedTextColor.GRAY)
                    .decoration(TextDecoration.ITALIC, false));
            lore.add(Component.text(g.edible ? g.effect : "建筑装饰材料", NamedTextColor.GRAY)
                    .decoration(TextDecoration.ITALIC, false));
            if (g.edible) lore.add(Component.text("右键/按住右键食用", NamedTextColor.DARK_GRAY)
                    .decoration(TextDecoration.ITALIC, false));
            meta.lore(lore);
            meta.getPersistentDataContainer().set(keyGood, PersistentDataType.STRING, g.id);
            it.setItemMeta(meta);
        }
        return it;
    }

    String goodIdOf(ItemStack it) {
        if (it == null || it.getType().isAir() || !it.hasItemMeta()) return null;
        ItemMeta meta = it.getItemMeta();
        if (meta == null) return null;
        return meta.getPersistentDataContainer().get(keyGood, PersistentDataType.STRING);
    }

    boolean isGood(ItemStack it, String goodId) {
        return goodId != null && goodId.equals(goodIdOf(it));
    }

    @EventHandler(ignoreCancelled = true)
    public void onConsume(PlayerItemConsumeEvent e) {
        ItemStack it = e.getItem();
        String id = goodIdOf(it);
        if (id == null) return;
        VillageCulture.GoodDef g = def(id);
        if (g == null || !g.edible) return;
        Player p = e.getPlayer();
        List<Effect> effs = effectsOf(id);
        if (effs.isEmpty() && saturationOf(id) <= 0) return;
        StringBuilder text = new StringBuilder();
        for (Effect ef : effs) {
            p.addPotionEffect(new PotionEffect(ef.type, ef.seconds * 20, ef.amplifier, true, true, true));
            if (text.length() > 0) text.append("、");
            text.append(effectName(ef.type)).append(' ').append(ef.seconds).append(" 秒");
        }
        int sat = saturationOf(id);
        if (sat > 0) {
            try {
                p.setSaturation(Math.min(20f, p.getSaturation() + sat));
            } catch (RuntimeException ex) {
                plugin.getLogger().warning("设置饱和度失败：" + ex);
            }
            if (text.length() > 0) text.append("、");
            text.append("饱和度 +").append(sat);
        }
        String verb = switch (g.material) {
            case HONEY_BOTTLE, BEETROOT_SOUP, RABBIT_STEW -> "喝下";
            default -> "吃下";
        };
        JiangHu.msg(p, "&a" + verb + g.name + "：" + text);
    }

    private static String effectName(PotionEffectType type) {
        NamespacedKey k = type.getKey();
        return EFFECT_NAMES.getOrDefault(k.getKey(), k.getKey());
    }

    /** 静态数据自检，错误带「特产：」前缀，由 uitest village lint 汇总输出。 */
    static List<String> lint() {
        List<String> errs = new ArrayList<>();
        Set<String> ids = new HashSet<>();
        int total = 0;
        for (VillageCulture c : VillageCulture.values()) {
            List<VillageCulture.GoodDef> gs = c.goods();
            if (gs == null || gs.size() != 3) {
                errs.add("特产：" + c.id + " 应当有 3 种特产");
                continue;
            }
            int edible = 0;
            for (VillageCulture.GoodDef g : gs) {
                total++;
                if (g.id == null || g.id.isBlank()) errs.add("特产：" + c.id + " 有特产缺少 id");
                else if (!ids.add(g.id)) errs.add("特产：id 重复 " + g.id);
                if (g.name == null || g.name.isBlank()) errs.add("特产：" + g.id + " 缺少名称");
                if (g.material == null || g.material.isAir() || !g.material.isItem())
                    errs.add("特产：" + g.id + " 材料无效");
                else if (g.amount < 1 || g.amount > g.material.getMaxStackSize())
                    errs.add("特产：" + g.id + " 份量 " + g.amount + " 超出堆叠上限");
                if (g.price < 1) errs.add("特产：" + g.id + " 价格必须 ≥ 1");
                if (g.effect == null || g.effect.isBlank()) errs.add("特产：" + g.id + " 缺少效果说明");
                boolean hasEffect = !effectsOf(g.id).isEmpty() || saturationOf(g.id) > 0;
                if (g.edible) {
                    edible++;
                    if (!hasEffect) errs.add("特产：" + g.id + " 标为可食用但没有效果定义");
                    for (Effect ef : effectsOf(g.id)) {
                        if (ef.type == null || ef.seconds <= 0 || ef.amplifier < 0)
                            errs.add("特产：" + g.id + " 效果数值不对");
                    }
                    if (saturationOf(g.id) < 0) errs.add("特产：" + g.id + " 饱和度不能为负");
                } else if (hasEffect) {
                    errs.add("特产：" + g.id + " 不是可食用却配置了效果");
                }
            }
            if (edible != 2) errs.add("特产：" + c.id + " 应当恰好 2 种可食用特产（当前 " + edible + "）");
            if (c.accepts == null || c.accepts.size() != 3) errs.add("特产：" + c.id + " 收购清单应当有 3 种材料");
            else {
                for (Map.Entry<Material, Integer> e : c.accepts.entrySet()) {
                    if (e.getKey() == null || e.getKey().isAir()) errs.add("特产：" + c.id + " 收购材料无效");
                    if (e.getValue() == null || e.getValue() < 1) errs.add("特产：" + c.id + " 收购价必须 ≥ 1");
                }
            }
            if (c.titles == null || c.titles.length != 4) errs.add("特产：" + c.id + " 应当有 4 档称号");
        }
        if (total != 21) errs.add("特产：7 种文化应当共 21 种特产（当前 " + total + "）");
        for (String id : EFFECTS.keySet()) {
            if (!ids.contains(id)) errs.add("特产：效果定义指向不存在的特产 " + id);
        }
        for (String id : SATURATION.keySet()) {
            if (!ids.contains(id)) errs.add("特产：饱和度定义指向不存在的特产 " + id);
        }
        return errs;
    }
}
