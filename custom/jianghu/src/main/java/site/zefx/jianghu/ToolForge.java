package site.zefx.jianghu;

import io.papermc.paper.datacomponent.DataComponentTypes;
import io.papermc.paper.datacomponent.item.ItemAttributeModifiers;
import io.papermc.paper.datacomponent.item.TooltipDisplay;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import net.kyori.adventure.text.format.TextColor;
import net.kyori.adventure.text.format.TextDecoration;
import org.bukkit.Bukkit;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.Sound;
import org.bukkit.Tag;
import org.bukkit.attribute.Attribute;
import org.bukkit.attribute.AttributeModifier;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.event.inventory.InventoryClickEvent;
import org.bukkit.event.inventory.InventoryDragEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.inventory.EquipmentSlotGroup;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.InventoryHolder;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.ItemMeta;
import org.bukkit.persistence.PersistentDataType;

import java.util.ArrayList;
import java.util.EnumSet;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.function.Consumer;

/** 匠造台：用材料和部件拼出自己属性的镐、剑、斧、锹（仿匠魂的简化版） */
final class ToolForge implements Listener {
    private record Mat(String id, String name, String shortName, String reqName, String desc, Material rep,
                       double dur, double dig, double atk, int level,
                       double durMult, double speedMult, double atkMult, String trait, int color) {}

    private record Part(String id, String name, int cost) {}

    private record ToolDef(String id, String name, String headPart, double atkMult, double atkSpeed,
                           String suffix, boolean mining) {}

    private static final class Stats {
        final int durability;
        final double dig, attack, attackSpeed;
        final int reinforced;
        final boolean fireproof;

        Stats(int durability, double dig, double attack, double attackSpeed, int reinforced, boolean fireproof) {
            this.durability = durability;
            this.dig = dig;
            this.attack = attack;
            this.attackSpeed = attackSpeed;
            this.reinforced = reinforced;
            this.fireproof = fireproof;
        }
    }

    private static final List<String> MAT_ORDER = List.of("wood", "stone", "copper", "iron", "gold", "diamond", "netherite");
    private static final Map<String, Mat> MATS = new LinkedHashMap<>();
    private static final List<String> PART_ORDER = List.of("pickaxe_head", "sword_blade", "axe_head", "shovel_head", "handle", "binding");
    private static final Map<String, Part> PARTS = new LinkedHashMap<>();
    private static final Map<String, ToolDef> TOOLS = new LinkedHashMap<>();
    private static final Set<Material> STONE_MATS = EnumSet.of(Material.COBBLESTONE, Material.COBBLED_DEEPSLATE, Material.BLACKSTONE);

    static {
        mat("wood", "木头", "木", "木板", "任意木板", Material.OAK_PLANKS, 30, 1.0, 2.0, 1, 1.0, 1.0, 1.0, null, 0xC29D62);
        mat("stone", "石头", "石", "圆石", "圆石、深板岩圆石或黑石", Material.STONE, 65, 2.0, 2.5, 2, 1.0, 1.0, 1.0, null, 0xA6A6A6);
        mat("copper", "铜", "铜", "铜锭", "铜锭", Material.COPPER_INGOT, 95, 2.5, 2.5, 2, 1.0, 1.0, 1.0, null, 0xFCBF9C);
        mat("iron", "铁", "铁", "铁锭", "铁锭", Material.IRON_INGOT, 125, 3.0, 3.0, 3, 1.0, 1.0, 1.0, "reinforced", 0xE6E6E6);
        mat("gold", "金", "金", "金锭", "金锭", Material.GOLD_INGOT, 40, 4.0, 3.0, 2, 0.5, 1.45, 1.0, null, 0xF5C43A);
        mat("diamond", "钻石", "钻石", "钻石", "钻石", Material.DIAMOND, 780, 4.0, 3.5, 4, 1.0, 1.0, 1.0, null, 0x33EBCB);
        mat("netherite", "下界合金", "下界合金", "下界合金锭", "下界合金锭", Material.NETHERITE_INGOT, 1015, 4.5, 4.0, 4, 1.0, 1.0, 1.0, "fireproof", 0x7A6E78);
        part("pickaxe_head", "镐头", 3);
        part("sword_blade", "剑刃", 2);
        part("axe_head", "斧头", 3);
        part("shovel_head", "锹头", 1);
        part("handle", "手柄", 1);
        part("binding", "绑定结", 1);
        tool("pickaxe", "镐", "pickaxe_head", 0.75, 1.2, "PICKAXE", true);
        tool("sword", "剑", "sword_blade", 1.0, 1.6, "SWORD", false);
        tool("axe", "斧", "axe_head", 1.25, 0.9, "AXE", true);
        tool("shovel", "锹", "shovel_head", 0.75, 1.0, "SHOVEL", true);
    }

    private static void mat(String id, String name, String shortName, String reqName, String desc, Material rep,
                            double dur, double dig, double atk, int level, double durMult, double speedMult,
                            double atkMult, String trait, int color) {
        MATS.put(id, new Mat(id, name, shortName, reqName, desc, rep, dur, dig, atk, level, durMult, speedMult, atkMult, trait, color));
    }

    private static void part(String id, String name, int cost) {
        PARTS.put(id, new Part(id, name, cost));
    }

    private static void tool(String id, String name, String headPart, double atkMult, double atkSpeed,
                             String suffix, boolean mining) {
        TOOLS.put(id, new ToolDef(id, name, headPart, atkMult, atkSpeed, suffix, mining));
    }

    private final JiangHu plugin;
    private final NamespacedKey partKey, matKey, toolKey, headKey, handleKey, bindingKey;
    private final Map<UUID, Sel> selections = new HashMap<>();

    private static final class Sel {
        final String tool;
        String head, handle, binding;

        Sel(String tool) {
            this.tool = tool;
        }
    }

    static final class Holder implements InventoryHolder {
        final String kind;
        final Map<Integer, Consumer<InventoryClickEvent>> actions = new HashMap<>();
        Inventory inv;

        Holder(String kind) {
            this.kind = kind;
        }

        @Override
        public Inventory getInventory() {
            return inv;
        }
    }

    ToolForge(JiangHu plugin) {
        this.plugin = plugin;
        partKey = JiangHu.key("tinkers_part");
        matKey = JiangHu.key("tinkers_mat");
        toolKey = JiangHu.key("tinkers_tool");
        headKey = JiangHu.key("tinkers_head");
        handleKey = JiangHu.key("tinkers_handle");
        bindingKey = JiangHu.key("tinkers_binding");
    }

    // ---------- 基础工具函数 ----------

    private static Component plain(String s, NamedTextColor c) {
        return Component.text(s, c).decoration(TextDecoration.ITALIC, false);
    }

    private static Component plainHex(String s, int rgb) {
        return Component.text(s, TextColor.color(rgb)).decoration(TextDecoration.ITALIC, false);
    }

    private static Component gray(String s) {
        return plain(s, NamedTextColor.GRAY);
    }

    private static String fmt1(double v) {
        return String.format(Locale.ROOT, "%.1f", v);
    }

    private static String fmtMult(double v) {
        if (Math.abs(v - Math.rint(v)) < 1e-9) return String.format(Locale.ROOT, "%.1f", v);
        return String.format(Locale.ROOT, "%.2f", v).replaceAll("0+$", "");
    }

    private static String roman(int n) {
        return switch (n) {
            case 1 -> "I";
            case 2 -> "II";
            case 3 -> "III";
            case 4 -> "IV";
            case 5 -> "V";
            default -> String.valueOf(n);
        };
    }

    private static String traitName(String trait) {
        if ("reinforced".equals(trait)) return "加固 I";
        if ("fireproof".equals(trait)) return "防火";
        return "无";
    }

    private static String partName(String partId, String matId) {
        return MATS.get(matId).shortName + PARTS.get(partId).name;
    }

    private static String toolName(String toolId, String matId) {
        return MATS.get(matId).shortName + TOOLS.get(toolId).name;
    }

    private static String usedFor(String partId) {
        List<String> names = new ArrayList<>();
        for (ToolDef t : TOOLS.values()) {
            if (t.headPart.equals(partId) || "handle".equals(partId) || "binding".equals(partId)) names.add(t.name);
        }
        return String.join("、", names);
    }

    private static Material baseMaterial(ToolDef t, Mat head) {
        String prefix = switch (head.id) {
            case "wood" -> "WOODEN_";
            case "stone" -> "STONE_";
            case "copper" -> "COPPER_";
            case "iron" -> "IRON_";
            case "gold" -> "GOLDEN_";
            case "diamond" -> "DIAMOND_";
            case "netherite" -> "NETHERITE_";
            default -> throw new IllegalArgumentException("未知材料：" + head.id);
        };
        return Material.valueOf(prefix + t.suffix);
    }

    private static Stats stats(ToolDef tool, Mat head, Mat handle, Mat binding) {
        Set<String> unique = new LinkedHashSet<>();
        unique.add(head.id);
        unique.add(handle.id);
        unique.add(binding.id);
        int reinforced = 0;
        boolean fireproof = false;
        for (String id : unique) {
            Mat m = MATS.get(id);
            if ("reinforced".equals(m.trait)) reinforced++;
            if ("fireproof".equals(m.trait)) fireproof = true;
        }
        long baseDur = (long) Math.floor((head.dur + 0.5 * handle.dur + 0.5 * binding.dur)
                * ((head.durMult + handle.durMult + binding.durMult) / 3.0));
        int durability = (int) Math.max(1, Math.floor(baseDur * Math.pow(1.25, reinforced)));
        double dig = (head.dig + 0.5 * handle.dig + 0.5 * binding.dig)
                * ((head.speedMult + handle.speedMult + binding.speedMult) / 3.0);
        double attack = tool.atkMult * (head.atk + 0.5 * handle.atk + 0.5 * binding.atk)
                * ((head.atkMult + handle.atkMult + binding.atkMult) / 3.0);
        return new Stats(durability, dig, attack, tool.atkSpeed, reinforced, fireproof);
    }

    private static List<Component> materialStatLore(Mat m) {
        List<Component> lore = new ArrayList<>();
        lore.add(gray("耐久 " + (int) m.dur + " · 挖掘速度 " + fmt1(m.dig)));
        lore.add(gray("攻击 " + fmt1(m.atk) + " · 采集等级 " + m.level));
        return lore;
    }

    ItemStack createPart(String partId, String matId) {
        Part part = PARTS.get(partId);
        Mat m = MATS.get(matId);
        if (part == null || m == null) throw new IllegalArgumentException("未知部件或材料：" + partId + " / " + matId);
        ItemStack it = new ItemStack(Material.PHANTOM_MEMBRANE);
        ItemMeta meta = it.getItemMeta();
        meta.customName(plainHex(partName(partId, matId), m.color));
        List<Component> lore = new ArrayList<>();
        lore.add(gray("用于：" + usedFor(partId)));
        lore.addAll(materialStatLore(m));
        if (m.trait != null) lore.add(gray("特性：" + traitName(m.trait)));
        meta.lore(lore);
        MoonItems.look("tinkers_part_" + partId + "_" + matId, meta);
        meta.getPersistentDataContainer().set(partKey, PersistentDataType.STRING, partId);
        meta.getPersistentDataContainer().set(matKey, PersistentDataType.STRING, matId);
        it.setItemMeta(meta);
        return it;
    }

    private List<Component> toolLore(ToolDef tool, Mat head, Mat handle, Mat binding, Stats st) {
        List<Component> lore = new ArrayList<>();
        lore.add(gray("部件：" + partName(tool.headPart, head.id) + " · " + partName("handle", handle.id)
                + " · " + partName("binding", binding.id)));
        lore.add(gray(tool.mining
                ? "耐久 " + st.durability + " · 挖掘速度 " + fmt1(st.dig)
                : "耐久 " + st.durability));
        lore.add(gray("攻击伤害 " + fmt1(st.attack) + " · 攻击速度 " + fmt1(st.attackSpeed)));
        if (st.reinforced > 0) lore.add(gray("强化：加固 " + roman(st.reinforced)));
        if (st.fireproof) lore.add(gray("强化：防火"));
        return lore;
    }

    ItemStack createTool(String toolId, String headId, String handleId, String bindingId) {
        ToolDef tool = TOOLS.get(toolId);
        Mat head = MATS.get(headId), handle = MATS.get(handleId), binding = MATS.get(bindingId);
        if (tool == null || head == null || handle == null || binding == null)
            throw new IllegalArgumentException("未知工具或材料：" + toolId + " / " + headId + " / " + handleId + " / " + bindingId);
        Stats st = stats(tool, head, handle, binding);
        ItemStack it = new ItemStack(baseMaterial(tool, head));
        it.editPersistentDataContainer(pdc -> {
            pdc.set(toolKey, PersistentDataType.STRING, tool.id);
            pdc.set(headKey, PersistentDataType.STRING, head.id);
            pdc.set(handleKey, PersistentDataType.STRING, handle.id);
            pdc.set(bindingKey, PersistentDataType.STRING, binding.id);
        });
        it.setData(DataComponentTypes.MAX_DAMAGE, st.durability);
        it.setData(DataComponentTypes.ATTRIBUTE_MODIFIERS, ItemAttributeModifiers.itemAttributes()
                .addModifier(Attribute.ATTACK_DAMAGE, new AttributeModifier(
                        NamespacedKey.minecraft("base_attack_damage"), st.attack - 1.0,
                        AttributeModifier.Operation.ADD_NUMBER, EquipmentSlotGroup.MAINHAND))
                .addModifier(Attribute.ATTACK_SPEED, new AttributeModifier(
                        NamespacedKey.minecraft("base_attack_speed"), st.attackSpeed - 4.0,
                        AttributeModifier.Operation.ADD_NUMBER, EquipmentSlotGroup.MAINHAND))
                .build());
        if (tool.mining) {
            io.papermc.paper.datacomponent.item.Tool base = it.getData(DataComponentTypes.TOOL);
            if (base != null) {
                List<io.papermc.paper.datacomponent.item.Tool.Rule> rules = new ArrayList<>();
                for (io.papermc.paper.datacomponent.item.Tool.Rule rule : base.rules()) {
                    rules.add(rule.speed() == null ? rule
                            : io.papermc.paper.datacomponent.item.Tool.rule(rule.blocks(), (float) st.dig, rule.correctForDrops()));
                }
                it.setData(DataComponentTypes.TOOL, io.papermc.paper.datacomponent.item.Tool.tool()
                        .defaultMiningSpeed(base.defaultMiningSpeed())
                        .damagePerBlock(base.damagePerBlock())
                        .canDestroyBlocksInCreative(base.canDestroyBlocksInCreative())
                        .addRules(rules)
                        .build());
            }
        }
        ItemMeta meta = it.getItemMeta();
        meta.customName(plainHex(toolName(tool.id, head.id), head.color));
        meta.lore(toolLore(tool, head, handle, binding, st));
        if (st.fireproof) meta.setFireResistant(true);
        MoonItems.look("tinkers_tool_" + tool.id + "_" + head.id + "_" + handle.id, meta);
        it.setItemMeta(meta);
        it.setData(DataComponentTypes.TOOLTIP_DISPLAY, TooltipDisplay.tooltipDisplay()
                .addHiddenComponents(DataComponentTypes.ATTRIBUTE_MODIFIERS)
                .build());
        return it;
    }

    // ---------- 背包匹配 ----------

    private static boolean matchesMat(ItemStack it, Mat m) {
        if (it == null || it.getType().isAir()) return false;
        return switch (m.id) {
            case "wood" -> Tag.PLANKS.isTagged(it.getType());
            case "stone" -> STONE_MATS.contains(it.getType());
            default -> it.getType() == m.rep;
        };
    }

    static int countMaterial(Player p, Mat m) {
        int n = 0;
        for (ItemStack it : p.getInventory().getContents()) if (matchesMat(it, m)) n += it.getAmount();
        return n;
    }

    private static void takeMaterial(Player p, Mat m, int need) {
        ItemStack[] c = p.getInventory().getContents();
        for (int i = 0; i < c.length && need > 0; i++) {
            if (!matchesMat(c[i], m)) continue;
            int take = Math.min(need, c[i].getAmount());
            need -= take;
            c[i].setAmount(c[i].getAmount() - take);
            p.getInventory().setItem(i, c[i].getAmount() <= 0 ? null : c[i]);
        }
    }

    private static boolean isPart(ItemStack it, String partId, String matId, NamespacedKey partKey, NamespacedKey matKey) {
        if (it == null || it.getType() != Material.PHANTOM_MEMBRANE || !it.hasItemMeta()) return false;
        var pdc = it.getItemMeta().getPersistentDataContainer();
        return partId.equals(pdc.get(partKey, PersistentDataType.STRING))
                && matId.equals(pdc.get(matKey, PersistentDataType.STRING));
    }

    private int countPart(Player p, String partId, String matId) {
        int n = 0;
        for (ItemStack it : p.getInventory().getContents())
            if (isPart(it, partId, matId, partKey, matKey)) n += it.getAmount();
        return n;
    }

    private boolean takePart(Player p, String partId, String matId) {
        ItemStack[] c = p.getInventory().getContents();
        for (int i = 0; i < c.length; i++) {
            if (!isPart(c[i], partId, matId, partKey, matKey)) continue;
            c[i].setAmount(c[i].getAmount() - 1);
            p.getInventory().setItem(i, c[i].getAmount() <= 0 ? null : c[i]);
            return true;
        }
        return false;
    }

    private static boolean giveItem(Player p, ItemStack it) {
        Map<Integer, ItemStack> left = p.getInventory().addItem(it);
        if (left.isEmpty()) return false;
        for (ItemStack l : left.values()) p.getWorld().dropItemNaturally(p.getLocation(), l);
        return true;
    }

    // ---------- 界面 ----------

    private static ItemStack named(Material m, Component name, List<Component> lore) {
        ItemStack it = new ItemStack(m);
        ItemMeta meta = it.getItemMeta();
        meta.customName(name.decoration(TextDecoration.ITALIC, false));
        if (lore != null) meta.lore(lore);
        it.setItemMeta(meta);
        return it;
    }

    private Holder create(String kind, int rows, String title) {
        Holder h = new Holder(kind);
        h.inv = Bukkit.createInventory(h, rows * 9, Component.text(title));
        return h;
    }

    private static void fillGlass(Inventory inv) {
        ItemStack glass = named(Material.GRAY_STAINED_GLASS_PANE, Component.text(" "), null);
        for (int i = 0; i < inv.getSize(); i++) inv.setItem(i, glass);
    }

    private static void set(Holder h, int slot, ItemStack it, Consumer<InventoryClickEvent> act) {
        h.inv.setItem(slot, it);
        if (act != null) h.actions.put(slot, act);
    }

    private static ItemStack backButton(String label) {
        return named(Material.ARROW, plain(label, NamedTextColor.WHITE), null);
    }

    void openHome(Player p) {
        selections.remove(p.getUniqueId());
        Holder h = create("home", 3, "匠造台");
        fillGlass(h.inv);
        set(h, 11, named(Material.SMITHING_TABLE, plain("做部件", NamedTextColor.WHITE),
                List.of(gray("用材料做 镐头、剑刃、斧头、锹头、手柄、绑定结"), gray("点一下打开"))), e -> openParts(p));
        set(h, 13, named(Material.CRAFTING_TABLE, plain("组装工具", NamedTextColor.WHITE),
                List.of(gray("把三件部件拼成自己属性的镐、剑、斧、锹"), gray("点一下打开"))), e -> openAssemble(p));
        set(h, 15, named(Material.BOOK, plain("材料图鉴", NamedTextColor.WHITE),
                List.of(gray("7 种材料的耐久、速度、攻击和特性"), gray("点一下打开"))), e -> openMaterials(p));
        set(h, 22, backButton("返回主菜单"), e -> {
            p.closeInventory();
            plugin.openMenu(p, "menu");
        });
        p.openInventory(h.inv);
    }

    void openParts(Player p) {
        Holder h = create("parts", 6, "匠造 · 做部件");
        fillGlass(h.inv);
        for (int row = 0; row < PART_ORDER.size(); row++) {
            String pid = PART_ORDER.get(row);
            Part part = PARTS.get(pid);
            set(h, row * 9, named(Material.PAPER, plain(part.name, NamedTextColor.WHITE),
                    List.of(gray("用于：" + usedFor(pid)), gray("每件消耗材料 ×" + part.cost))), null);
            for (int i = 0; i < MAT_ORDER.size(); i++) {
                Mat m = MATS.get(MAT_ORDER.get(i));
                int have = countMaterial(p, m);
                ItemStack it = createPart(pid, m.id);
                ItemMeta meta = it.getItemMeta();
                List<Component> lore = meta.lore() == null ? new ArrayList<>() : new ArrayList<>(meta.lore());
                lore.add(gray("材料：" + m.reqName + " ×" + part.cost + "（背包有 " + have + "）"));
                if (have >= part.cost) lore.add(gray("点击制作"));
                else lore.add(gray("材料不够：需要 " + m.reqName + " ×" + part.cost + "（还差 " + (part.cost - have) + "）"));
                meta.lore(lore);
                it.setItemMeta(meta);
                set(h, row * 9 + 1 + i, it, e -> craft(p, pid, m.id));
            }
        }
        set(h, 53, backButton("返回匠造台"), e -> openHome(p));
        p.openInventory(h.inv);
    }

    void openMaterials(Player p) {
        Holder h = create("materials", 3, "匠造 · 材料图鉴");
        fillGlass(h.inv);
        for (int i = 0; i < MAT_ORDER.size(); i++) {
            Mat m = MATS.get(MAT_ORDER.get(i));
            List<Component> lore = new ArrayList<>();
            lore.add(gray("材料物品：" + m.desc));
            lore.addAll(materialStatLore(m));
            lore.add(gray("倍率：耐久 ×" + fmtMult(m.durMult) + " · 速度 ×" + fmtMult(m.speedMult)
                    + " · 攻击 ×" + fmtMult(m.atkMult)));
            lore.add(gray("特性：" + traitName(m.trait)));
            set(h, 10 + i, named(m.rep, plain(m.name, NamedTextColor.WHITE), lore), null);
        }
        set(h, 22, backButton("返回匠造台"), e -> openHome(p));
        p.openInventory(h.inv);
    }

    void openAssemble(Player p) {
        selections.remove(p.getUniqueId());
        Holder h = create("assemble", 3, "匠造 · 组装工具");
        fillGlass(h.inv);
        int[] slots = {10, 11, 13, 14};
        int k = 0;
        for (ToolDef t : TOOLS.values()) {
            ItemStack it = createTool(t.id, "iron", "wood", "wood");
            ItemMeta meta = it.getItemMeta();
            meta.customName(plain(t.name, NamedTextColor.WHITE));
            meta.lore(List.of(gray("需要 3 件部件：" + PARTS.get(t.headPart).name + "、手柄、绑定结"),
                    gray("点一下选" + PARTS.get(t.headPart).name)));
            it.setItemMeta(meta);
            set(h, slots[k++], it, e -> openHead(p, t.id));
        }
        set(h, 22, backButton("返回匠造台"), e -> openHome(p));
        p.openInventory(h.inv);
    }

    private void addSelectItem(Holder h, Player p, String partId, Mat m, int slot, Runnable onPick) {
        int count = countPart(p, partId, m.id);
        ItemStack it = createPart(partId, m.id);
        ItemMeta meta = it.getItemMeta();
        List<Component> lore = meta.lore() == null ? new ArrayList<>() : new ArrayList<>(meta.lore());
        if (count > 0) {
            lore.add(gray("背包里有 " + count + " 个"));
            lore.add(gray("点击选择"));
            meta.lore(lore);
            it.setItemMeta(meta);
            set(h, slot, it, e -> onPick.run());
        } else {
            meta.customName(plain(partName(partId, m.id), NamedTextColor.DARK_GRAY));
            lore.add(gray("背包里没有，先去「做部件」做一个"));
            meta.lore(lore);
            it.setItemMeta(meta);
            set(h, slot, it, e -> {
                JiangHu.msg(p, "&7背包里没有 " + partName(partId, m.id) + "，先去「做部件」做一个");
                p.playSound(p.getLocation(), Sound.ENTITY_VILLAGER_NO, 0.6f, 1f);
            });
        }
    }

    void openHead(Player p, String toolId) {
        ToolDef t = TOOLS.get(toolId);
        if (t == null) return;
        Sel sel = new Sel(toolId);
        selections.put(p.getUniqueId(), sel);
        Holder h = create("head", 3, "匠造 · 选" + PARTS.get(t.headPart).name);
        fillGlass(h.inv);
        for (int i = 0; i < MAT_ORDER.size(); i++) {
            Mat m = MATS.get(MAT_ORDER.get(i));
            addSelectItem(h, p, t.headPart, m, 10 + i, () -> {
                sel.head = m.id;
                openHandle(p, toolId);
            });
        }
        set(h, 22, backButton("返回"), e -> openAssemble(p));
        p.openInventory(h.inv);
    }

    void openHandle(Player p, String toolId) {
        ToolDef t = TOOLS.get(toolId);
        Sel sel = selections.get(p.getUniqueId());
        if (t == null || sel == null || !sel.tool.equals(toolId) || sel.head == null) {
            openHead(p, toolId);
            return;
        }
        Holder h = create("handle", 3, "匠造 · 选" + t.name + "的手柄");
        fillGlass(h.inv);
        for (int i = 0; i < MAT_ORDER.size(); i++) {
            Mat m = MATS.get(MAT_ORDER.get(i));
            addSelectItem(h, p, "handle", m, 10 + i, () -> {
                sel.handle = m.id;
                openBinding(p, toolId);
            });
        }
        set(h, 22, backButton("返回"), e -> openHead(p, toolId));
        p.openInventory(h.inv);
    }

    void openBinding(Player p, String toolId) {
        ToolDef t = TOOLS.get(toolId);
        Sel sel = selections.get(p.getUniqueId());
        if (t == null || sel == null || !sel.tool.equals(toolId) || sel.head == null || sel.handle == null) {
            openHead(p, toolId);
            return;
        }
        Holder h = create("binding", 3, "匠造 · 选" + t.name + "的绑定结");
        fillGlass(h.inv);
        for (int i = 0; i < MAT_ORDER.size(); i++) {
            Mat m = MATS.get(MAT_ORDER.get(i));
            addSelectItem(h, p, "binding", m, 10 + i, () -> {
                sel.binding = m.id;
                openConfirm(p, toolId);
            });
        }
        set(h, 22, backButton("返回"), e -> openHandle(p, toolId));
        p.openInventory(h.inv);
    }

    void openConfirm(Player p, String toolId) {
        ToolDef t = TOOLS.get(toolId);
        Sel sel = selections.get(p.getUniqueId());
        if (t == null || sel == null || !sel.tool.equals(toolId) || sel.head == null || sel.handle == null || sel.binding == null) {
            openAssemble(p);
            return;
        }
        Holder h = create("confirm", 3, "匠造 · 确认组装");
        fillGlass(h.inv);
        set(h, 4, createTool(sel.tool, sel.head, sel.handle, sel.binding), null);
        set(h, 11, createPart(t.headPart, sel.head), null);
        set(h, 12, createPart("handle", sel.handle), null);
        set(h, 13, createPart("binding", sel.binding), null);
        set(h, 20, named(Material.LIME_CONCRETE, plain("确认组装", NamedTextColor.GREEN),
                List.of(gray("消耗这三件部件，做出 " + toolName(sel.tool, sel.head)))), e -> confirmAssemble(p));
        set(h, 22, named(Material.ARROW, plain("重新选", NamedTextColor.WHITE), null), e -> openAssemble(p));
        set(h, 24, named(Material.BARRIER, plain("取消", NamedTextColor.WHITE), null), e -> {
            selections.remove(p.getUniqueId());
            p.closeInventory();
        });
        p.openInventory(h.inv);
    }

    private void craft(Player p, String partId, String matId) {
        Part part = PARTS.get(partId);
        Mat m = MATS.get(matId);
        int have = countMaterial(p, m);
        if (have < part.cost) {
            JiangHu.msg(p, "&c材料不够：需要 " + m.reqName + " ×" + part.cost + "（还差 " + (part.cost - have) + "）");
            p.playSound(p.getLocation(), Sound.ENTITY_VILLAGER_NO, 0.6f, 1f);
            return;
        }
        takeMaterial(p, m, part.cost);
        boolean dropped = giveItem(p, createPart(partId, matId));
        JiangHu.msg(p, "&a已做出 " + partName(partId, matId) + (dropped ? " &e背包满了，部件掉在脚下" : ""));
        p.playSound(p.getLocation(), Sound.ENTITY_EXPERIENCE_ORB_PICKUP, 0.7f, 1.2f);
        openParts(p);
    }

    private void confirmAssemble(Player p) {
        Sel sel = selections.get(p.getUniqueId());
        if (sel == null || sel.head == null || sel.handle == null || sel.binding == null) {
            openAssemble(p);
            return;
        }
        ToolDef t = TOOLS.get(sel.tool);
        List<String> lack = new ArrayList<>();
        if (countPart(p, t.headPart, sel.head) < 1) lack.add(partName(t.headPart, sel.head));
        if (countPart(p, "handle", sel.handle) < 1) lack.add(partName("handle", sel.handle));
        if (countPart(p, "binding", sel.binding) < 1) lack.add(partName("binding", sel.binding));
        if (!lack.isEmpty()) {
            JiangHu.msg(p, "&c缺少部件：" + String.join("、", lack) + "，请重新选");
            p.playSound(p.getLocation(), Sound.ENTITY_VILLAGER_NO, 0.6f, 1f);
            selections.remove(p.getUniqueId());
            openAssemble(p);
            return;
        }
        takePart(p, t.headPart, sel.head);
        takePart(p, "handle", sel.handle);
        takePart(p, "binding", sel.binding);
        boolean dropped = giveItem(p, createTool(sel.tool, sel.head, sel.handle, sel.binding));
        String msg = "&a已组装：" + toolName(sel.tool, sel.head) + "（" + partName(t.headPart, sel.head) + " · "
                + partName("handle", sel.handle) + " · " + partName("binding", sel.binding) + "）"
                + (dropped ? " &e背包满了，工具掉在脚下" : "");
        JiangHu.msg(p, msg);
        p.playSound(p.getLocation(), Sound.BLOCK_ANVIL_USE, 0.6f, 1.2f);
        selections.remove(p.getUniqueId());
        openHome(p);
    }

    // ---------- 事件 ----------

    @EventHandler
    public void onDrag(InventoryDragEvent e) {
        if (e.getView().getTopInventory().getHolder() instanceof Holder) e.setCancelled(true);
    }

    @EventHandler
    public void onClick(InventoryClickEvent e) {
        if (!(e.getView().getTopInventory().getHolder() instanceof Holder h)) return;
        e.setCancelled(true);
        if (!(e.getWhoClicked() instanceof Player p)) return;
        if (e.getClickedInventory() != e.getView().getTopInventory()) return;
        Consumer<InventoryClickEvent> a = h.actions.get(e.getRawSlot());
        if (a == null) return;
        p.playSound(p.getLocation(), Sound.UI_BUTTON_CLICK, 0.4f, 1f);
        a.accept(e);
    }

    @EventHandler
    public void onQuit(PlayerQuitEvent e) {
        selections.remove(e.getPlayer().getUniqueId());
    }

    // ---------- 测试辅助（UITest 反射调用） ----------

    String debugHand(Player p) {
        ItemStack it = p.getInventory().getItemInMainHand();
        if (it == null || it.getType().isAir() || !it.hasItemMeta()) return "none";
        ItemMeta meta = it.getItemMeta();
        var pdc = meta.getPersistentDataContainer();
        String tool = pdc.get(toolKey, PersistentDataType.STRING);
        String part = pdc.get(partKey, PersistentDataType.STRING);
        if (tool == null && part == null) return "none";
        if (tool == null) {
            String mat = pdc.get(matKey, PersistentDataType.STRING);
            return "part=" + part + " mat=" + mat;
        }
        String head = pdc.get(headKey, PersistentDataType.STRING);
        String handle = pdc.get(handleKey, PersistentDataType.STRING);
        String binding = pdc.get(bindingKey, PersistentDataType.STRING);
        Integer maxDamage = it.getData(DataComponentTypes.MAX_DAMAGE);
        int durability = maxDamage == null ? 0 : maxDamage;
        double attack = 0, speed = 0;
        ItemAttributeModifiers am = it.getData(DataComponentTypes.ATTRIBUTE_MODIFIERS);
        if (am != null) {
            for (ItemAttributeModifiers.Entry e : am.modifiers()) {
                if (Attribute.ATTACK_DAMAGE.equals(e.attribute())) attack = e.modifier().getAmount() + 1.0;
                else if (Attribute.ATTACK_SPEED.equals(e.attribute())) speed = e.modifier().getAmount() + 4.0;
            }
        }
        ToolDef td = TOOLS.get(tool);
        double dig = 0;
        // 剑不挖矿，TOOL 组件保留原版规则（蛛网 15），这里的 dig 只报挖掘工具的挖掘速度
        if (td != null && td.mining) {
            io.papermc.paper.datacomponent.item.Tool toolComp = it.getData(DataComponentTypes.TOOL);
            if (toolComp != null) {
                for (io.papermc.paper.datacomponent.item.Tool.Rule r : toolComp.rules()) {
                    if (r.speed() != null) {
                        dig = r.speed();
                        break;
                    }
                }
            }
        }
        int reinforced = 0;
        Mat hm = MATS.get(head), hdm = MATS.get(handle), bm = MATS.get(binding);
        if (td != null && hm != null && hdm != null && bm != null) reinforced = stats(td, hm, hdm, bm).reinforced;
        boolean fireproof = meta.isFireResistant();
        return String.format(Locale.ROOT,
                "tool=%s head=%s handle=%s binding=%s durability=%d attack=%.3f speed=%.3f dig=%.3f reinforced=%d fireproof=%s",
                tool, head, handle, binding, durability, attack, speed, dig, reinforced, fireproof);
    }

    void debugOpen(Player p, String page) {
        switch (page == null ? "" : page.toLowerCase(Locale.ROOT)) {
            case "home" -> openHome(p);
            case "parts" -> openParts(p);
            case "materials" -> openMaterials(p);
            case "assemble" -> openAssemble(p);
            default -> throw new IllegalArgumentException("未知页面：" + page);
        }
    }

    void debugGivePart(Player p, String partId, String matId) {
        giveItem(p, createPart(partId, matId));
    }

    void debugGiveTool(Player p, String toolId, String headId, String handleId, String bindingId) {
        giveItem(p, createTool(toolId, headId, handleId, bindingId));
    }
}
