package site.zefx.jianghu;

import io.papermc.paper.event.player.PlayerTrackEntityEvent;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import net.kyori.adventure.text.format.TextDecoration;
import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.MusicInstrument;
import org.bukkit.NamespacedKey;
import org.bukkit.Particle;
import org.bukkit.Sound;
import org.bukkit.Tag;
import org.bukkit.World;
import org.bukkit.attribute.Attribute;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.AbstractArrow;
import org.bukkit.entity.Arrow;
import org.bukkit.entity.Creeper;
import org.bukkit.entity.Enemy;
import org.bukkit.entity.Entity;
import org.bukkit.entity.Item;
import org.bukkit.entity.LivingEntity;
import org.bukkit.entity.Mannequin;
import org.bukkit.entity.Mob;
import org.bukkit.entity.Player;
import org.bukkit.entity.Villager;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.world.EntitiesLoadEvent;
import org.bukkit.event.entity.EntityDamageByEntityEvent;
import org.bukkit.event.entity.EntityDamageEvent;
import org.bukkit.event.entity.EntityDeathEvent;
import org.bukkit.event.entity.EntityPickupItemEvent;
import org.bukkit.event.entity.EntityTargetLivingEntityEvent;
import org.bukkit.event.block.Action;
import org.bukkit.event.inventory.InventoryOpenEvent;
import org.bukkit.event.inventory.PrepareItemCraftEvent;
import org.bukkit.event.player.PlayerDropItemEvent;
import org.bukkit.event.player.PlayerInteractAtEntityEvent;
import org.bukkit.event.player.PlayerInteractEntityEvent;
import org.bukkit.event.player.PlayerInteractEvent;
import org.bukkit.inventory.EntityEquipment;
import org.bukkit.inventory.EquipmentSlot;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.MainHand;
import org.bukkit.inventory.Recipe;
import org.bukkit.inventory.ShapedRecipe;
import org.bukkit.inventory.meta.ItemMeta;
import org.bukkit.persistence.PersistentDataType;
import org.bukkit.scheduler.BukkitTask;
import org.bukkit.util.Vector;

import java.lang.reflect.Field;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Iterator;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/**
 * 村民民兵：
 * <ul>
 *   <li>玩家用「民兵徽章」右键成年村民，把它变成不会繁殖、会自动守卫据点的民兵；没有人数上限。</li>
 *   <li>民兵只捡玩家主动丢出的武器和盔甲：弓/弩 → 弓箭手，剑/斧/三叉戟 → 战士；更好的盔甲会自动换上。</li>
 *   <li>空闲时围绕据点（附近钟/床，没有就原位置）按不同方位分散巡逻；发现怪物时优先工具怪和攻城苦力怕，
 *       同一目标最多同时由配置数量的民兵围攻，其余继续守外围。</li>
 *   <li>命令模式（存在村民 PDC，重启保留）：常态守卫 GUARD（默认旧行为）、原地驻守 STAND（钉在驻守点，弓箭手不挪窝放箭、
 *       近战只打岗位周边再拉回岗位）、往返巡逻 PATROL（驻守点 A ↔ 巡逻点 B 两点来回走）、集结跟随 RALLY（向主人靠拢护卫，
 *       主人离线/离开太久自动恢复原岗位）。右键自己的民兵打开原生 Dialog 指挥页（旧客户端回退箱子页），潜行右键驻守到脚下；
 *       「号令号角」右键空气吹集结/归位广播，右键单个民兵直接下令。</li>
 *   <li>民兵本体仍是原版村民，负责 AI/战斗/拾取/掉落，但客户端看不到它（取消实体跟踪 + hideEntity）；
 *       每只民兵跟一个玩家外观的 Mannequin（标记 militia_visual）显示铭牌、六格装备和武器，位置/朝向每 tick 同步（铭牌/装备每 4 tick 检查）。</li>
 * </ul>
 */
final class MilitiaManager implements Listener {
    private enum Role { IDLE, ARCHER, WARRIOR }
    private enum OrderMode { GUARD, STAND, PATROL, RALLY }

    private static final class State {
        UUID id;
        UUID ownerId;
        Location home;
        int slot;
        UUID targetId;
        long nextThink;
        long nextPath;
        long nextShot;
        long nextMelee;
        long lastAlarm;
        boolean hadTarget;
        Location patrolTarget;
        int patrolFails;
        Role role = Role.IDLE;
        ItemStack weapon;
        OrderMode mode = OrderMode.GUARD;
        OrderMode prevMode = OrderMode.GUARD;
        Location post;
        Location patrolB;
        int patrolLeg;
        long nextLegAt;
        long lastRallyCatchup;
        long rallyAwaySince;
        long rallyStuckSince;
        long rallySampleAt;
        double rallyLastX;
        double rallyLastZ;
    }

    private final JiangHu plugin;
    private final NamespacedKey militiaKey;
    private final NamespacedKey ownerKey;
    private final NamespacedKey homeKey;
    private final NamespacedKey slotKey;
    private final NamespacedKey dropKey;
    private final NamespacedKey spiritKey;
    private final NamespacedKey recipeKey;
    private final NamespacedKey creeperKey;
    private final NamespacedKey toolKey;
    private final NamespacedKey visualKey;
    private final NamespacedKey roleKey;
    private final NamespacedKey weaponKey;
    private final NamespacedKey modeKey;
    private final NamespacedKey prevModeKey;
    private final NamespacedKey postKey;
    private final NamespacedKey patrolBKey;
    private final NamespacedKey hornKey;
    private final NamespacedKey hornRecipeKey;
    private final Map<UUID, Long> clickDebounce = new HashMap<>();
    private final Map<UUID, Long> warnDebounce = new HashMap<>();
    private final Map<UUID, State> states = new HashMap<>();
    private final Map<UUID, UUID> visualIds = new HashMap<>();
    private BukkitTask aiTask;
    private BukkitTask visualTask;
    private final Set<UUID> tracked = new HashSet<>();
    private long lastScan;
    private long tickCount;
    private long visualTick;
    private boolean descWarned;
    private boolean tradesWarned;
    private static final EquipmentSlot[] VISUAL_SLOTS = {EquipmentSlot.HEAD, EquipmentSlot.CHEST, EquipmentSlot.LEGS, EquipmentSlot.FEET, EquipmentSlot.HAND, EquipmentSlot.OFF_HAND};

    MilitiaManager(JiangHu plugin) {
        this.plugin = plugin;
        this.militiaKey = new NamespacedKey(plugin, "militia");
        this.ownerKey = new NamespacedKey(plugin, "militia_owner");
        this.homeKey = new NamespacedKey(plugin, "militia_home");
        this.slotKey = new NamespacedKey(plugin, "militia_slot");
        this.dropKey = new NamespacedKey(plugin, "militia_drop");
        this.recipeKey = new NamespacedKey(plugin, "militia_badge_recipe");
        this.creeperKey = new NamespacedKey(plugin, "siege_creeper");
        this.toolKey = new NamespacedKey(plugin, "siege_tool");
        this.spiritKey = new NamespacedKey(plugin, "spirit_owner");
        this.visualKey = new NamespacedKey(plugin, "militia_visual");
        this.roleKey = new NamespacedKey(plugin, "militia_role");
        this.weaponKey = new NamespacedKey(plugin, "militia_weapon");
        this.modeKey = new NamespacedKey(plugin, "militia_order_mode");
        this.prevModeKey = new NamespacedKey(plugin, "militia_prev_mode");
        this.postKey = new NamespacedKey(plugin, "militia_post");
        this.patrolBKey = new NamespacedKey(plugin, "militia_patrol_b");
        this.hornKey = new NamespacedKey(plugin, "militia_horn");
        this.hornRecipeKey = new NamespacedKey(plugin, "militia_horn_recipe");
        registerRecipe();
        registerHornRecipe();
        aiTask = Bukkit.getScheduler().runTaskTimer(plugin, this::tick, 20L, 10L);
        // 位置和朝向必须每 tick 跟随，否则 Mannequin 每 0.25 秒瞬移一次，走路看起来一顿一顿的
        visualTask = Bukkit.getScheduler().runTaskTimer(plugin, this::tickVisuals, 1L, 1L);
    }

    private boolean enabled() {
        return plugin.getConfig().getBoolean("militia.enabled", true);
    }

    private double cfg(String k, double def) {
        return plugin.getConfig().getDouble("militia." + k, def);
    }

    // ---------- 合成配方 ----------
    private void registerRecipe() {
        ItemStack result = plugin.moonItems.create("militia_badge", 1);
        if (result == null) return;
        try { Bukkit.removeRecipe(recipeKey); } catch (Throwable ignored) {}
        ShapedRecipe r = new ShapedRecipe(recipeKey, result);
        r.shape(" P ", "IEI");
        r.setIngredient('P', Material.PAPER);
        r.setIngredient('I', Material.IRON_INGOT);
        r.setIngredient('E', Material.EMERALD);
        Bukkit.addRecipe(r);
    }

    @EventHandler
    public void onPrepareCraft(PrepareItemCraftEvent e) {
        Recipe r = e.getRecipe();
        if (r instanceof org.bukkit.Keyed k && recipeKey.equals(k.getKey())) {
            e.getInventory().setResult(enabled() ? plugin.moonItems.create("militia_badge", 1) : null);
        }
    }

    // ---------- 号令号角：配方、外观、绿宝石购买 ----------
    private void registerHornRecipe() {
        try { Bukkit.removeRecipe(hornRecipeKey); } catch (Throwable ignored) {}
        ShapedRecipe r = new ShapedRecipe(hornRecipeKey, createHorn(1));
        r.shape("L L", " I ", " E ");
        r.setIngredient('L', Material.LEATHER);
        r.setIngredient('I', Material.IRON_INGOT);
        r.setIngredient('E', Material.EMERALD);
        Bukkit.addRecipe(r);
    }

    ItemStack createHorn(int amount) {
        ItemStack it = new ItemStack(Material.GOAT_HORN, 1);
        ItemMeta m = it.getItemMeta();
        m.customName(Component.text("号令号角", NamedTextColor.GOLD).decoration(TextDecoration.ITALIC, false));
        List<Component> lore = new ArrayList<>();
        for (String s : List.of(
                "右键吹响：召集 64 格内你的民兵到身边护卫",
                "再吹一次：全体归位，恢复各自原来的岗位与命令",
                "右键你的民兵：单独下令（驻守 / 巡逻 / 跟随）",
                "潜行右键你的民兵：驻守到你脚下；再潜行右键取消",
                "皮革×2 + 铁锭×1 + 绿宝石×1 合成")) {
            lore.add(Component.text(s, NamedTextColor.GRAY).decoration(TextDecoration.ITALIC, false));
        }
        m.lore(lore);
        // 不加自定义 instrument / max_stack_size / tooltip_display 组件：保留原版山羊角默认组件，
        // 避免 ViaVersion 跨版本下发时额外组件导致客户端物品栈解码异常；吹响由右键事件取消后自播音效实现。
        m.getPersistentDataContainer().set(hornKey, PersistentDataType.BYTE, (byte) 1);
        it.setItemMeta(m);
        return it;
    }

    boolean isHorn(ItemStack it) {
        return it != null && it.getType() == Material.GOAT_HORN && it.hasItemMeta()
                && it.getItemMeta().getPersistentDataContainer().has(hornKey, PersistentDataType.BYTE);
    }

    private int countHorns(Player p) {
        int n = 0;
        for (ItemStack it : p.getInventory().getStorageContents()) if (isHorn(it)) n += it.getAmount();
        return n;
    }

    private int emeraldPrice() {
        return Math.max(0, (int) Math.round(cfg("horn-emerald-price", 2)));
    }

    private static int countItem(Player p, Material m) {
        int n = 0;
        for (ItemStack it : p.getInventory().getStorageContents()) if (it != null && it.getType() == m) n += it.getAmount();
        return n;
    }

    private static void takeItem(Player p, Material m, int n) {
        ItemStack[] c = p.getInventory().getStorageContents();
        for (int i = 0; i < c.length && n > 0; i++) {
            ItemStack it = c[i];
            if (it == null || it.getType() != m) continue;
            int k = Math.min(n, it.getAmount());
            it.setAmount(it.getAmount() - k);
            n -= k;
            p.getInventory().setItem(i, it.getAmount() <= 0 ? null : it);
        }
    }

    private static void giveOrDrop(Player p, ItemStack it) {
        if (it == null) return;
        for (ItemStack left : p.getInventory().addItem(it).values()) p.getWorld().dropItemNaturally(p.getLocation(), left);
    }

    /** 用绿宝石买一把号令号角（命令、原生 Dialog、箱子回退页共用） */
    boolean buyHorn(Player p) {
        if (!enabled()) { JiangHu.msg(p, "&e民兵系统当前没有开启"); return false; }
        int price = emeraldPrice();
        if (countItem(p, Material.EMERALD) < price) {
            JiangHu.msg(p, "&e绿宝石不够：一把号令号角要 " + price + " 颗绿宝石，也可以用皮革×2+铁锭×1+绿宝石×1 自己合成");
            p.playSound(p.getLocation(), Sound.ENTITY_VILLAGER_NO, 0.6f, 1f);
            return false;
        }
        if (!plugin.moonItems.cooldown(p, "militia_horn_buy", 0.8)) return false;
        if (price > 0) takeItem(p, Material.EMERALD, price);
        giveOrDrop(p, createHorn(1));
        p.playSound(p.getLocation(), Sound.ENTITY_EXPERIENCE_ORB_PICKUP, 0.8f, 1.2f);
        JiangHu.msg(p, "&a买到了号令号角（花 " + price + " 颗绿宝石）。右键吹响集结/归位，右键单个民兵单独下令。");
        return true;
    }

    @EventHandler(priority = EventPriority.LOW)
    public void onHornUse(PlayerInteractEvent e) {
        if (!enabled()) return;
        Action action = e.getAction();
        if (action != Action.RIGHT_CLICK_AIR && action != Action.RIGHT_CLICK_BLOCK) return;
        if (!isHorn(e.getItem())) return;
        // 主手也是号角时交给主手那次事件，避免主副手各触发一次
        if (e.getHand() == EquipmentSlot.OFF_HAND && isHorn(e.getPlayer().getInventory().getItemInMainHand())) return;
        // 右键箱子/按钮等可交互方块放行，不拦方块自己的交互也不吹号
        if (action == Action.RIGHT_CLICK_BLOCK && isInteractiveBlock(e.getClickedBlock())) return;
        // 取消原版山羊角的长按吹奏/冷却，改用我们自己的一次广播号令
        e.setCancelled(true);
        blowHorn(e.getPlayer());
    }

    private static boolean isInteractiveBlock(org.bukkit.block.Block b) {
        if (b == null) return false;
        Material m = b.getType();
        return m.isInteractable()
                || b.getState() instanceof org.bukkit.block.Container
                || org.bukkit.Tag.SIGNS.isTagged(m) || org.bukkit.Tag.BEDS.isTagged(m);
    }

    @EventHandler(priority = EventPriority.LOW)
    public void onHornPrepareCraft(PrepareItemCraftEvent e) {
        Recipe r = e.getRecipe();
        if (r instanceof org.bukkit.Keyed k && hornRecipeKey.equals(k.getKey())) {
            e.getInventory().setResult(enabled() ? createHorn(1) : null);
        }
    }

    /** 吹一次号：若名下有集结中的民兵则全体归位；否则召集周围 rally-radius 内的民兵向自己靠拢 */
    void blowHorn(Player p) {
        if (!enabled()) return;
        double cd = Math.max(0, cfg("horn-cooldown-seconds", 2.0));
        if (!plugin.moonItems.cooldown(p, "rally_horn", cd)) return;
        int rallying = 0;
        for (State st : states.values()) if (st.mode == OrderMode.RALLY && p.getUniqueId().equals(ownerOf(st))) rallying++;
        if (rallying > 0) {
            int n = endRallyFor(p);
            playHornSound(p, 0.85f);
            JiangHu.msg(p, "&6归位号吹响：" + n + " 名民兵返回各自原来的岗位和命令。");
            MoonItems.bar(p, "号声悠长——民兵各归各位", NamedTextColor.GOLD);
            return;
        }
        double radius = Math.max(4, cfg("rally-radius", 64));
        int called = 0;
        for (State st : new ArrayList<>(states.values())) {
            if (!p.getUniqueId().equals(ownerOf(st))) continue;
            Entity en = Bukkit.getEntity(st.id);
            if (!(en instanceof Villager v) || !v.isValid() || v.isDead() || !isMilitia(v)) continue;
            if (!v.getWorld().equals(p.getWorld()) || v.getLocation().distanceSquared(p.getLocation()) > radius * radius) continue;
            enterRally(p, v, st, false);
            called++;
        }
        playHornSound(p, 1.08f);
        p.getWorld().spawnParticle(Particle.NOTE, p.getLocation().add(0, 1.4, 0), 10, 0.4, 0.3, 0.4, 0);
        if (called > 0) {
            JiangHu.msg(p, "&6集结号吹响：" + called + " 名附近的民兵向你靠拢护卫。再吹一次号（或右键民兵菜单点「结束集结」）就能让他们各归各位。");
            MoonItems.bar(p, "集结号——附近 " + called + " 名民兵向你靠拢", NamedTextColor.GOLD);
        } else {
            JiangHu.msg(p, "&e号角响了，但 " + (int) radius + " 格内没有你的民兵响应。走近据点再吹，或用民兵号令菜单「全体远程集结」。");
            MoonItems.bar(p, "附近没有响应号角的民兵", NamedTextColor.YELLOW);
        }
    }

    private static void playHornSound(Player p, float pitch) {
        Sound s = MusicInstrument.CALL_GOAT_HORN.getSound();
        p.getWorld().playSound(p.getLocation(), s != null ? s : Sound.ITEM_GOAT_HORN_SOUND_0, 1f, pitch);
    }

    // ---------- 把村民变成民兵 ----------
    @EventHandler(priority = EventPriority.LOWEST)
    public void onInteract(PlayerInteractEntityEvent e) {
        if (!enabled() || !(e.getRightClicked() instanceof Villager v)) return;
        Player p = e.getPlayer();
        if (isMilitia(v)) {
            e.setCancelled(true);
            if (e.getHand() != EquipmentSlot.HAND) return;
            handleMilitiaInteract(p, v, getHand(p, e.getHand()), p.isSneaking());
            return;
        }
        EquipmentSlot hand = e.getHand();
        ItemStack held = getHand(p, hand);
        if (!plugin.moonItems.is(held, "militia_badge")) return;
        e.setCancelled(true);
        if (!v.isAdult()) {
            MoonItems.bar(p, "只有成年村民才能训练成民兵", NamedTextColor.RED);
            return;
        }
        MoonItems.consume(p, hand);
        convert(v, p);
        p.playSound(p.getLocation(), Sound.ENTITY_VILLAGER_YES, 1f, 1.1f);
        MoonItems.bar(p, "已训练为村民民兵，给他丢剑、斧、弓或盔甲就能武装他", NamedTextColor.GREEN);
        JiangHu.msg(p, "&a" + v.getName() + " 已成为村民民兵。丢武器/盔甲给他就能自动装备并战斗；没有人数上限。");
    }

    private static ItemStack getHand(Player p, EquipmentSlot slot) {
        if (slot == EquipmentSlot.OFF_HAND) return p.getInventory().getItemInOffHand();
        return p.getInventory().getItemInMainHand();
    }

    private boolean isMilitia(Entity e) {
        return e != null && e.getPersistentDataContainer().has(militiaKey, PersistentDataType.BYTE);
    }

    private void convert(Villager v, Player owner) {
        v.getPersistentDataContainer().set(militiaKey, PersistentDataType.BYTE, (byte) 1);
        v.getPersistentDataContainer().set(ownerKey, PersistentDataType.STRING, owner.getUniqueId().toString());
        Location home = findAnchor(v);
        v.getPersistentDataContainer().set(homeKey, PersistentDataType.STRING, serializeLoc(home));
        int slot = nextSlot(home, v);
        v.getPersistentDataContainer().set(slotKey, PersistentDataType.INTEGER, slot);
        applyTraits(v);
        var hp = v.getAttribute(Attribute.MAX_HEALTH);
        if (hp != null && hp.getBaseValue() < 30) {
            hp.setBaseValue(30);
            v.setHealth(Math.max(v.getHealth(), 30));
        }
        var eq = v.getEquipment();
        if (eq != null) for (EquipmentSlot s : EquipmentSlot.values()) {
            try { eq.setDropChance(s, 1f); } catch (Throwable ignored) {}
        }
        stripShowTrades(v);
        State st = new State();
        st.id = v.getUniqueId();
        st.ownerId = owner.getUniqueId();
        st.home = home;
        st.slot = slot;
        st.post = centerBlock(v.getLocation());
        st.patrolB = home.clone();
        ItemStack hand = eq == null ? null : eq.getItemInMainHand();
        Role handRole = hand == null || hand.getType().isAir() ? null : weaponRole(hand.getType());
        st.role = handRole == null ? Role.IDLE : handRole;
        if (handRole != null) {
            st.weapon = hand.clone();
            st.weapon.setAmount(1);
        }
        saveOrder(v, st);
        saveRole(v, st);
        saveWeapon(v, st.weapon);
        states.put(st.id, st);
        tracked.add(st.id);
        refreshName(v, st);
        ensureVisual(v);
        v.getWorld().spawnParticle(Particle.HAPPY_VILLAGER, v.getLocation().add(0, 1, 0), 10, 0.4, 0.5, 0.4);
    }

    private int nextSlot(Location home, Villager self) {
        Set<Integer> used = new HashSet<>();
        for (Entity e : home.getWorld().getNearbyEntities(home, 32, 16, 32)) {
            if (e.equals(self) || !isMilitia(e)) continue;
            Integer s = e.getPersistentDataContainer().get(slotKey, PersistentDataType.INTEGER);
            if (s != null) used.add(s);
        }
        for (int i = 0; i < 64; i++) if (!used.contains(i)) return i;
        return vHash(self);
    }

    private static int vHash(Entity e) {
        return Math.floorMod(e.getUniqueId().hashCode(), 64);
    }

    /** 据点：优先附近 12 格内的钟，其次床，没有就用村民当前位置 */
    private Location findAnchor(Villager v) {
        Location origin = v.getLocation();
        BlockFinder bf = new BlockFinder(v.getWorld(), origin);
        Location bell = bf.find(m -> m == Material.BELL, 10);
        if (bell != null) return bell.clone().add(0, 1, 0);
        Location bed = bf.find(m -> Tag.BEDS.isTagged(m), 10);
        if (bed != null) return bed.clone().add(0.5, 0.7, 0.5);
        return origin.clone();
    }

    @FunctionalInterface
    private interface BlockFilter { boolean test(Material m); }

    private static final class BlockFinder {
        final World w;
        final Location c;
        BlockFinder(World w, Location c) { this.w = w; this.c = c; }
        Location find(BlockFilter f, int r) {
            int ox = c.getBlockX(), oy = c.getBlockY(), oz = c.getBlockZ();
            Location best = null;
            double bestD = Double.MAX_VALUE;
            for (int x = ox - r; x <= ox + r; x++) {
                for (int z = oz - r; z <= oz + r; z++) {
                    for (int y = Math.max(w.getMinHeight() + 1, oy - 5); y <= Math.min(w.getMaxHeight() - 1, oy + 6); y++) {
                        Material m = w.getBlockAt(x, y, z).getType();
                        if (!f.test(m)) continue;
                        double d = c.distanceSquared(new Location(w, x + 0.5, y + 0.5, z + 0.5));
                        if (d < bestD) {
                            bestD = d;
                            best = new Location(w, x, y, z);
                        }
                    }
                }
            }
            return best;
        }
    }

    static String roleLabel(Role r) {
        return switch (r) {
            case ARCHER -> "弓箭手";
            case WARRIOR -> "战士";
            default -> "待命";
        };
    }

    static String modeLabel(OrderMode m) {
        return switch (m) {
            case STAND -> "驻守";
            case PATROL -> "巡逻";
            case RALLY -> "集结";
            default -> "常态守卫";
        };
    }

    private void refreshName(Villager v, State st) {
        String role = roleLabel(st.role);
        String rolePart = st.mode == OrderMode.GUARD ? role : role + " · " + modeLabel(st.mode);
        NamedTextColor c = st.role == Role.IDLE ? NamedTextColor.GRAY : st.role == Role.ARCHER ? NamedTextColor.AQUA : NamedTextColor.RED;
        v.customName(Component.text("民兵", NamedTextColor.GOLD).append(Component.text(" · " + rolePart, c))
                .decoration(TextDecoration.ITALIC, false));
        // 铭牌由跟随的 Mannequin 显示，村民本体不显示名字
        v.setCustomNameVisible(false);
    }

    private void applyTraits(Villager v) {
        v.setCanPickupItems(true);
        try { v.getPathfinder().setCanOpenDoors(true); v.getPathfinder().setCanPassDoors(true); } catch (Throwable ignored) {}
        try { v.setBreed(false); } catch (Throwable ignored) {}
        v.setPersistent(true);
        v.setRemoveWhenFarAway(false);
        v.setAware(true);
        try { if (v.getProfession() != Villager.Profession.NONE) v.setProfession(Villager.Profession.NONE); } catch (Throwable ignored) {}
    }

    // ---------- 角色/武器持久化 ----------
    private void saveRole(Villager v, State st) {
        v.getPersistentDataContainer().set(roleKey, PersistentDataType.STRING, st.role.name());
    }

    private void saveWeapon(Villager v, ItemStack it) {
        if (emptyItem(it)) {
            v.getPersistentDataContainer().remove(weaponKey);
            return;
        }
        ItemStack one = it.clone();
        one.setAmount(1);
        try {
            v.getPersistentDataContainer().set(weaponKey, PersistentDataType.BYTE_ARRAY, one.serializeAsBytes());
        } catch (Throwable t) {
            plugin.getLogger().warning("无法保存民兵武器：" + t);
        }
    }

    private Role savedRole(Villager v) {
        String s = v.getPersistentDataContainer().get(roleKey, PersistentDataType.STRING);
        if (s == null) return null;
        try { return Role.valueOf(s); } catch (IllegalArgumentException e) { return null; }
    }

    private static ItemStack deserializeWeapon(byte[] bytes) {
        try {
            ItemStack it = ItemStack.deserializeBytes(bytes);
            return it == null || it.getType().isAir() ? null : it;
        } catch (Throwable t) {
            return null;
        }
    }

    private static void mainHandDropChanceOne(EntityEquipment eq) {
        try { eq.setItemInMainHandDropChance(1f); } catch (Throwable ignored) {}
    }

    /** 读档/区块重载时从主手和 PDC 恢复角色与武器；主手有武器时以主手为准并升级持久化 */
    private void restoreEquipment(Villager v, State st) {
        EntityEquipment eq = v.getEquipment();
        ItemStack hand = eq == null ? null : eq.getItemInMainHand();
        Role handRole = hand == null || hand.getType().isAir() ? null : weaponRole(hand.getType());
        if (handRole != null) {
            st.role = handRole;
            st.weapon = hand.clone();
            st.weapon.setAmount(1);
            saveRole(v, st);
            saveWeapon(v, st.weapon);
            mainHandDropChanceOne(eq);
            return;
        }
        Role saved = savedRole(v);
        byte[] bytes = v.getPersistentDataContainer().get(weaponKey, PersistentDataType.BYTE_ARRAY);
        if (saved != null && saved != Role.IDLE && bytes != null && eq != null) {
            ItemStack backup = deserializeWeapon(bytes);
            if (backup != null && weaponRole(backup.getType()) == saved) {
                backup.setAmount(1);
                eq.setItemInMainHand(backup.clone(), true);
                mainHandDropChanceOne(eq);
                st.role = saved;
                st.weapon = backup;
                return;
            }
        }
        // 主手没武器且没有可用备份（老民兵或坏数据）：回退待命并清掉坏 key
        st.role = Role.IDLE;
        st.weapon = null;
        saveRole(v, st);
        v.getPersistentDataContainer().remove(weaponKey);
    }

    /** 运行期保护：原版逻辑清空/替换主手后按备份恢复武器与掉落率 */
    private void guardWeapon(Villager v, State st) {
        if (st.role == Role.IDLE || st.weapon == null) return;
        EntityEquipment eq = v.getEquipment();
        if (eq == null) return;
        ItemStack cur = eq.getItemInMainHand();
        // 只比材质：武器掉耐久后 isSimilar 会变成 false，不能每 0.5 秒把耐久重置回备份值
        boolean same = cur != null && !emptyItem(cur) && cur.getType() == st.weapon.getType();
        if (!same) {
            eq.setItemInMainHand(st.weapon.clone(), true);
            mainHandDropChanceOne(eq);
            syncVisualNow(v); // 立即同步人偶外观，不等 4 tick 的低频比对（避免刚恢复武器时人偶仍显空手）
        } else {
            try {
                if (eq.getItemInMainHandDropChance() != 1f) eq.setItemInMainHandDropChance(1f);
            } catch (Throwable ignored) {}
        }
        Role wr = weaponRole(st.weapon.getType());
        if (wr != null && wr != st.role) {
            st.role = wr;
            saveRole(v, st);
            refreshName(v, st);
            syncVisualNow(v);
        }
    }

    private void syncVisualNow(Villager v) {
        UUID mid = visualIds.get(v.getUniqueId());
        if (mid == null) return;
        Entity me = Bukkit.getEntity(mid);
        if (me instanceof Mannequin m && m.isValid()) syncVisualMeta(v, m);
    }

    // ---------- 只捡玩家丢出的装备 ----------
    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onPlayerDrop(PlayerDropItemEvent e) {
        if (!enabled()) return;
        Item item = e.getItemDrop();
        item.getPersistentDataContainer().set(dropKey, PersistentDataType.BYTE, (byte) 1);
    }

    @EventHandler(ignoreCancelled = true)
    public void onPickup(EntityPickupItemEvent e) {
        if (!enabled() || !(e.getEntity() instanceof Villager v) || !isMilitia(v)) return;
        // 统一由民兵逻辑手动捡，避免捡走普通掉落物；只认玩家丢出的装备
        e.setCancelled(true);
    }

    @EventHandler(ignoreCancelled = true)
    public void onOpen(InventoryOpenEvent e) {
        if (e.getInventory().getHolder() instanceof Villager v && isMilitia(v)) e.setCancelled(true);
    }

    private boolean isEquipable(ItemStack it) {
        if (it == null || it.getType().isAir()) return false;
        Material m = it.getType();
        if (weaponRole(m) != null) return true;
        EquipmentSlot s = armorSlot(m);
        return s != null;
    }

    private static EquipmentSlot armorSlot(Material m) {
        if (m == Material.TURTLE_HELMET) return EquipmentSlot.HEAD;
        if (m == Material.ELYTRA) return null;
        EquipmentSlot s = m.getEquipmentSlot();
        return switch (s) {
            case HEAD, CHEST, LEGS, FEET -> s;
            default -> null;
        };
    }

    private static Role weaponRole(Material m) {
        if (m == Material.BOW || m == Material.CROSSBOW) return Role.ARCHER;
        String n = m.name();
        if (n.endsWith("_SWORD") || n.endsWith("_AXE") || m == Material.TRIDENT || m == Material.MACE) return Role.WARRIOR;
        return null;
    }

    private static int armorScore(ItemStack it) {
        if (it == null) return -1;
        String n = it.getType().name();
        if (n.startsWith("NETHERITE_")) return 5;
        if (n.startsWith("DIAMOND_")) return 4;
        if (n.startsWith("IRON_")) return 3;
        if (n.startsWith("CHAINMAIL_") || n.startsWith("GOLDEN_") || it.getType() == Material.TURTLE_HELMET) return 2;
        if (n.startsWith("LEATHER_")) return 1;
        return 0;
    }

    private static int weaponScore(Material m) {
        String n = m.name();
        if (n.startsWith("NETHERITE_")) return 6;
        if (n.startsWith("DIAMOND_")) return 5;
        if (n.startsWith("IRON_")) return 4;
        if (n.startsWith("STONE_")) return 3;
        if (n.startsWith("WOODEN_") || n.startsWith("GOLDEN_")) return 2;
        if (m == Material.TRIDENT || m == Material.MACE || m == Material.CROSSBOW) return 4;
        if (m == Material.BOW) return 2;
        return 0;
    }

    /** 尝试把一件装备装到民兵身上；返回是否确实用上了（没用上就留在原地） */
    private boolean equip(Villager v, State st, ItemStack it) {
        Material mat = it.getType();
        var eq = v.getEquipment();
        if (eq == null) return false;
        Role wr = weaponRole(mat);
        if (wr != null) {
            ItemStack cur = eq.getItemInMainHand();
            Role curRole = cur == null || cur.getType().isAir() ? null : weaponRole(cur.getType());
            int curScore = cur == null || cur.getType().isAir() ? -1 : weaponScore(cur.getType());
            int newScore = weaponScore(mat);
            if (curRole != null && curRole == wr && curScore >= newScore) return false;
            // 同角色时只换更好的；不同角色允许玩家主动切换兵种
            eq.setItemInMainHand(it, true);
            mainHandDropChanceOne(eq);
            if (cur != null && !cur.getType().isAir()) dropOld(v, cur);
            st.role = wr;
            st.weapon = it.clone();
            st.weapon.setAmount(1);
            saveRole(v, st);
            saveWeapon(v, st.weapon);
            refreshName(v, st);
            return true;
        }
        EquipmentSlot slot = armorSlot(mat);
        if (slot != null) {
            ItemStack cur = eq.getItem(slot);
            if (cur != null && !cur.getType().isAir() && armorScore(cur) >= armorScore(it)) return false;
            eq.setItem(slot, it, true);
            try { eq.setDropChance(slot, 1f); } catch (Throwable ignored) {}
            if (cur != null && !cur.getType().isAir()) dropOld(v, cur);
            return true;
        }
        return false;
    }

    private void dropOld(Villager v, ItemStack old) {
        v.getWorld().dropItemNaturally(v.getLocation().add(0, 0.6, 0), old);
    }

    private void tryPickup(Villager v, State st) {
        double r = cfg("pickup-distance", 3.0);
        for (Entity e : v.getNearbyEntities(r, r + 1, r)) {
            if (!(e instanceof Item item)) continue;
            if (!item.getPersistentDataContainer().has(dropKey, PersistentDataType.BYTE)) continue;
            ItemStack all = item.getItemStack();
            if (!isEquipable(all)) continue;
            ItemStack one = all.clone();
            one.setAmount(1);
            if (!equip(v, st, one)) continue;
            if (all.getAmount() > 1) {
                all.setAmount(all.getAmount() - 1);
                item.setItemStack(all);
            } else {
                item.remove();
            }
            v.getWorld().playSound(v.getLocation(), Sound.ENTITY_ITEM_PICKUP, 0.9f, 1.2f);
            v.getWorld().spawnParticle(Particle.HAPPY_VILLAGER, v.getLocation().add(0, 1.2, 0), 5, 0.25, 0.3, 0.25);
            break;
        }
    }

    // ---------- 主循环 ----------
    @EventHandler
    public void onLoad(EntitiesLoadEvent e) {
        if (!enabled()) return;
        for (Entity en : e.getEntities()) if (en instanceof Villager v && isMilitia(v)) registerLoaded(v);
    }

    @EventHandler
    public void onDeath(EntityDeathEvent e) {
        if (isMilitia(e.getEntity())) {
            UUID id = e.getEntity().getUniqueId();
            states.remove(id);
            tracked.remove(id);
            removeVisual(id);
        } else if (isVisualEntity(e.getEntity())) {
            // 视觉载体绝不能再掉一份装备
            e.getDrops().clear();
            UUID owner = visualOwner(e.getEntity());
            if (owner != null) visualIds.remove(owner, e.getEntity().getUniqueId());
        }
    }

    @EventHandler
    public void onVisualHurt(EntityDamageEvent e) {
        if (!isVisualEntity(e.getEntity())) return;
        // 玩家模型自己绝不掉血/死亡，所有伤害都取消
        e.setCancelled(true);
        // 只有单体攻击（近战/弹射物）才把伤害转给后面的村民本体；
        // 爆炸、火焰、摔落等范围/环境伤害会直接打到同位置的村民，转交会变成双倍
        if (!(e instanceof EntityDamageByEntityEvent)) return;
        EntityDamageEvent.DamageCause cause = e.getCause();
        if (cause != EntityDamageEvent.DamageCause.ENTITY_ATTACK && cause != EntityDamageEvent.DamageCause.PROJECTILE) return;
        if (e.getDamage() <= 0) return;
        UUID ownerId = visualOwner(e.getEntity());
        Entity o = ownerId == null ? null : Bukkit.getEntity(ownerId);
        if (!(o instanceof Villager v) || !v.isValid() || v.isDead() || !isMilitia(v)) return;
        var src = e.getDamageSource();
        if (src == null) return;
        Entity attacker = src.getCausingEntity();
        if (attacker != null && (attacker.getUniqueId().equals(v.getUniqueId()) || attacker.getUniqueId().equals(e.getEntity().getUniqueId()))) return;
        v.damage(e.getDamage(), src);
    }

    @EventHandler
    public void onVisualInteract(PlayerInteractEntityEvent e) {
        if (!isVisualEntity(e.getRightClicked())) return;
        e.setCancelled(true);
        if (e.getHand() != EquipmentSlot.HAND) return;
        UUID vid = visualOwner(e.getRightClicked());
        Entity en = vid == null ? null : Bukkit.getEntity(vid);
        if (en instanceof Villager v && isMilitia(v)) {
            Player p = e.getPlayer();
            handleMilitiaInteract(p, v, p.getInventory().getItemInMainHand(), p.isSneaking());
        }
    }

    @EventHandler
    public void onVisualInteractAt(PlayerInteractAtEntityEvent e) {
        if (isVisualEntity(e.getRightClicked())) e.setCancelled(true);
    }

    @EventHandler
    public void onTrack(PlayerTrackEntityEvent e) {
        // 村民本体只负责 AI，不让客户端看到它（隐形只隐藏身体，村民叠臂层仍会画出主手物品）
        if (e.getEntity() instanceof Villager v && isMilitia(v)) e.setCancelled(true);
    }

    @EventHandler
    public void onVisualTarget(EntityTargetLivingEntityEvent e) {
        if (isVisualEntity(e.getTarget())) e.setCancelled(true);
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onMilitiaHurt(EntityDamageEvent e) {
        if (!(e.getEntity() instanceof Villager v) || !isMilitia(v)) return;
        Mannequin m = resolveVisual(v.getUniqueId());
        if (m != null) m.playHurtAnimation(0f);
    }

    private void registerLoaded(Villager v) {
        if (states.containsKey(v.getUniqueId())) return;
        State st = new State();
        st.id = v.getUniqueId();
        String ownerStr = v.getPersistentDataContainer().get(ownerKey, PersistentDataType.STRING);
        if (ownerStr != null) try { st.ownerId = UUID.fromString(ownerStr); } catch (IllegalArgumentException ignored) {}
        st.home = parseLoc(v.getPersistentDataContainer().get(homeKey, PersistentDataType.STRING));
        if (st.home == null) st.home = v.getLocation().clone();
        Integer s = v.getPersistentDataContainer().get(slotKey, PersistentDataType.INTEGER);
        st.slot = s == null ? vHash(v) : s;
        loadOrder(v, st);
        applyTraits(v);
        stripShowTrades(v);
        restoreEquipment(v, st);
        states.put(st.id, st);
        tracked.add(st.id);
        refreshName(v, st);
        ensureVisual(v);
    }

    private void scan() {
        for (World w : Bukkit.getWorlds()) {
            // 只扫村民和 Mannequin：不再遍历每个世界所有实体再 instanceof
            for (Villager v : w.getEntitiesByClass(Villager.class)) {
                if (!isMilitia(v)) continue;
                if (!states.containsKey(v.getUniqueId())) registerLoaded(v);
                else {
                    tracked.add(v.getUniqueId());
                    // brain 重建后原版展示交易行为可能回来，定期再清掉
                    stripShowTrades(v);
                    ensureVisual(v);
                }
            }
            // 清理没有民兵主人的视觉 Mannequin；有效的重新挂回映射（区块重载后恢复）
            for (Mannequin m : w.getEntitiesByClass(Mannequin.class)) {
                if (!isVisualEntity(m)) continue;
                UUID owner = visualOwner(m);
                Entity o = owner == null ? null : Bukkit.getEntity(owner);
                if (!(o instanceof Villager v) || !v.isValid() || v.isDead() || !isMilitia(v)) {
                    discardVisual(m);
                    if (owner != null) visualIds.remove(owner, m.getUniqueId());
                } else {
                    visualIds.put(owner, m.getUniqueId());
                }
            }
        }
    }

    private void tick() {
        if (!enabled() || Bukkit.getOnlinePlayers().isEmpty()) return; // 空服不用巡逻/战斗
        long now = System.currentTimeMillis();
        tickCount++;
        if (now - lastScan >= 2000) {
            lastScan = now;
            scan();
        }
        // 单次遍历：失效的连状态和视觉实体一起按 id 清掉（区块卸载/死亡时 getEntity 为 null 也能清），活着的直接更新
        for (UUID id : new HashSet<>(tracked)) {
            Entity e = Bukkit.getEntity(id);
            if (!(e instanceof Villager v) || !v.isValid() || v.isDead()) {
                tracked.remove(id);
                states.remove(id);
                removeVisual(id);
                continue;
            }
            State st = states.get(id);
            if (st == null) {
                registerLoaded(v);
                st = states.get(id);
                if (st == null) continue;
            }
            if (st.home == null || !st.home.getWorld().equals(v.getWorld())) {
                st.home = v.getLocation().clone();
            }
            guardWeapon(v, st);
            tryPickup(v, st);
            updateCombat(v, st, now);
        }
    }

    private void updateCombat(Villager v, State st, long now) {
        Player rallyOwner = null;
        if (st.mode == OrderMode.RALLY) {
            rallyOwner = checkRallyOwner(v, st, now);
            if (rallyOwner == null) return; // 已自动归位，下个 AI tick 按恢复后的模式行动
        }
        LivingEntity target = null;
        if (st.targetId != null) {
            Entity e = Bukkit.getEntity(st.targetId);
            if (e instanceof LivingEntity le && isHostile(le) && validTargetFor(v, st, le, rallyOwner)) target = le;
            else clearTarget(v, st);
        }
        if (target == null && now >= st.nextThink) {
            st.nextThink = now + 500;
            LivingEntity found = findTarget(v, st, rallyOwner);
            if (found != null) {
                target = found;
                st.targetId = found.getUniqueId();
                try { v.setTarget(found); } catch (Throwable ignored) {}
                if (!st.hadTarget) {
                    st.hadTarget = true;
                    alarm(v, st, found, now);
                }
            }
        }
        if (target == null) {
            idleBehavior(v, st, now, rallyOwner);
            return;
        }
        st.patrolFails = 0;
        double dist = v.getLocation().distance(target.getLocation());
        double eyeDist = v.getEyeLocation().distance(target.getEyeLocation());
        boolean los = safeLos(v, target);

        if (st.mode == OrderMode.STAND) {
            standCombat(v, st, target, now, dist, eyeDist, los);
            return;
        }
        if (st.mode == OrderMode.RALLY && rallyOwner != null) {
            rallyCombat(v, st, target, rallyOwner, now, dist, eyeDist, los);
            return;
        }
        // GUARD 与 PATROL 战斗中沿用原打法；PATROL 的巡逻路线约束在索敌与 validTargetFor 里完成
        st.patrolTarget = null;
        if (st.role == Role.ARCHER) {
            if (dist <= 18 && (los || eyeDist <= 4)) {
                if (now >= st.nextShot) {
                    st.nextShot = now + Math.max(10, (long) (cfg("ranged-cooldown-ticks", 24) * 50));
                    shoot(v, st, target);
                }
                try { v.lookAt(target, 30, 30); } catch (Throwable ignored) {}
                if (now >= st.nextPath) {
                    st.nextPath = now + 600;
                    if (dist < 4) {
                        // 太近后撤一点（找远离目标的方向）
                        Vector away = v.getLocation().toVector().subtract(target.getLocation().toVector());
                        away.setY(0);
                        if (away.lengthSquared() > 0.01) {
                            Location back = v.getLocation().clone().add(away.normalize().multiply(3));
                            try { v.getPathfinder().moveTo(back, 0.9); } catch (Throwable ignored) {}
                        }
                    } else if (dist > 9) {
                        try { v.getPathfinder().moveTo(target, 0.9); } catch (Throwable ignored) {}
                    } else {
                        stopIfPathing(v);
                    }
                }
            } else if (now >= st.nextPath) {
                st.nextPath = now + 600;
                try { v.getPathfinder().moveTo(target, 0.95); } catch (Throwable ignored) {}
            }
        } else {
            meleeChase(v, st, target, now, dist, los, 1.1);
        }
    }

    private void meleeChase(Villager v, State st, LivingEntity target, long now, double dist, boolean los, double speed) {
        if (dist <= 3.0 && (los || dist <= 1.8)) {
            if (now >= st.nextMelee) {
                st.nextMelee = now + 900;
                melee(v, st, target);
            }
            try { v.lookAt(target, 30, 30); } catch (Throwable ignored) {}
            stopIfPathing(v);
        } else if (now >= st.nextPath) {
            st.nextPath = now + 500;
            try {
                if (!v.getPathfinder().moveTo(target, speed)) {
                    Vector dir = target.getLocation().toVector().subtract(v.getLocation().toVector());
                    dir.setY(0);
                    if (dir.lengthSquared() > 0.01) {
                        Vector vel = v.getVelocity();
                        dir.normalize().multiply(0.2);
                        v.setVelocity(new Vector(dir.getX(), vel.getY(), dir.getZ()));
                    }
                }
            } catch (Throwable ignored) {
            }
        }
    }

    /** 原地驻守：弓手站在岗位射程内放箭不挪窝；近战只打岗位周边，敌人走远立刻放弃目标 */
    private void standCombat(Villager v, State st, LivingEntity target, long now, double dist, double eyeDist, boolean los) {
        Location post = validLocIn(st.post, v.getWorld(), v.getLocation());
        if (st.role == Role.ARCHER) {
            if (dist <= 22 && (los || eyeDist <= 4)) {
                if (now >= st.nextShot) {
                    st.nextShot = now + Math.max(10, (long) (cfg("ranged-cooldown-ticks", 24) * 50));
                    shoot(v, st, target);
                }
                try { v.lookAt(target, 30, 30); } catch (Throwable ignored) {}
                if (now >= st.nextPath) {
                    st.nextPath = now + 1500;
                    if (post != null && v.getLocation().distanceSquared(post) > 2.0 * 2.0) {
                        try { v.getPathfinder().moveTo(post, 0.9); } catch (Throwable ignored) {}
                    } else stopIfPathing(v);
                }
            } else {
                // 打不到（隔墙或超射程）就放弃这个目标换别的，绝不为追敌走下城墙
                clearTarget(v, st);
            }
            return;
        }
        double engage = Math.max(2, cfg("stand-engage-radius", 7));
        if (post != null && target.getLocation().distanceSquared(post) > engage * engage * 1.2) {
            clearTarget(v, st);
            return;
        }
        meleeChase(v, st, target, now, dist, los, 1.1);
    }

    /** 集结护卫：守在主人附近反击，近战平乱范围围绕主人，弓手不追离主人太远的目标 */
    private void rallyCombat(Villager v, State st, LivingEntity target, Player owner, long now, double dist, double eyeDist, boolean los) {
        Location ownerLoc = owner.getLocation();
        if (target.getLocation().distanceSquared(ownerLoc) > 24 * 24) {
            clearTarget(v, st);
            return;
        }
        if (st.role == Role.ARCHER) {
            if (dist <= 18 && (los || eyeDist <= 4)) {
                if (now >= st.nextShot) {
                    st.nextShot = now + Math.max(10, (long) (cfg("ranged-cooldown-ticks", 24) * 50));
                    shoot(v, st, target);
                }
                try { v.lookAt(target, 30, 30); } catch (Throwable ignored) {}
                if (now >= st.nextPath) {
                    st.nextPath = now + 800;
                    if (dist < 4) {
                        Vector away = v.getLocation().toVector().subtract(target.getLocation().toVector());
                        away.setY(0);
                        if (away.lengthSquared() > 0.01) {
                            Location back = v.getLocation().clone().add(away.normalize().multiply(2.5));
                            if (back.distanceSquared(ownerLoc) <= 10 * 10) {
                                try { v.getPathfinder().moveTo(back, 0.9); } catch (Throwable ignored) {}
                            } else stopIfPathing(v);
                        } else stopIfPathing(v);
                    } else if (v.getLocation().distanceSquared(ownerLoc) > 9 * 9) {
                        try { v.getPathfinder().moveTo(ownerLoc, 1.1); } catch (Throwable ignored) {}
                    } else stopIfPathing(v);
                }
            } else if (now >= st.nextPath) {
                st.nextPath = now + 700;
                if (target.getLocation().distanceSquared(ownerLoc) <= 20 * 20) {
                    try { v.getPathfinder().moveTo(target, 0.95); } catch (Throwable ignored) {}
                } else clearTarget(v, st);
            }
            return;
        }
        meleeChase(v, st, target, now, dist, los, 1.2);
    }

    private void clearTarget(Villager v, State st) {
        st.targetId = null;
        st.hadTarget = false;
        try { v.setTarget(null); } catch (Throwable ignored) {}
    }

    private boolean validTargetFor(Villager v, State st, LivingEntity t) {
        return validTargetFor(v, st, t, st.mode == OrderMode.RALLY ? ownerPlayer(st) : null);
    }

    private boolean validTargetFor(Villager v, State st, LivingEntity t, Player rallyOwner) {
        if (!v.getWorld().equals(t.getWorld())) return false;
        switch (st.mode) {
            case STAND -> {
                Location post = validLocIn(st.post, v.getWorld(), v.getLocation());
                double r = st.role == Role.ARCHER ? cfg("target-radius", 18) * 1.25 : Math.max(2, cfg("stand-engage-radius", 7)) * 1.35;
                return post != null && t.getLocation().distanceSquared(post) <= r * r
                        && v.getLocation().distanceSquared(t.getLocation()) <= 32 * 32;
            }
            case PATROL -> {
                Location a = validLocIn(st.post, v.getWorld(), st.home != null ? st.home : v.getLocation());
                Location b = validLocIn(st.patrolB, v.getWorld(), st.home != null ? st.home : v.getLocation());
                if (a == null || b == null) return false;
                double leash = Math.max(4, cfg("patrol-leash-radius", 12)) * 1.5;
                double maxFollow = cfg("target-radius", 18) * 1.8;
                return segDistSqXZ(t.getLocation(), a, b) <= leash * leash
                        && v.getLocation().distanceSquared(t.getLocation()) <= maxFollow * maxFollow;
            }
            case RALLY -> {
                if (rallyOwner == null || !rallyOwner.isOnline() || !rallyOwner.getWorld().equals(v.getWorld())) return false;
                double r = Math.max(6, cfg("rally-target-radius", 16)) * 1.5;
                double maxFollow = cfg("target-radius", 18) * 2.2;
                return t.getLocation().distanceSquared(rallyOwner.getLocation()) <= r * r
                        && v.getLocation().distanceSquared(t.getLocation()) <= maxFollow * maxFollow;
            }
            default -> {
                double defend = cfg("defend-radius", 18);
                if (st.home != null && t.getLocation().distanceSquared(st.home) > defend * defend * 1.6) return false;
                double maxFollow = cfg("target-radius", 18) * 1.8;
                return v.getLocation().distanceSquared(t.getLocation()) <= maxFollow * maxFollow;
            }
        }
    }

    private boolean isHostile(Entity e) {
        if (!(e instanceof Enemy) || !(e instanceof LivingEntity le) || le.isDead() || le.isInvulnerable()) return false;
        if (e.getPersistentDataContainer().has(spiritKey, PersistentDataType.STRING)) return false;
        return !isMilitia(e);
    }

    private LivingEntity findTarget(Villager v, State st) {
        return findTarget(v, st, st.mode == OrderMode.RALLY ? ownerPlayer(st) : null);
    }

    private LivingEntity findTarget(Villager v, State st, Player rallyOwner) {
        Location center;
        double r;
        switch (st.mode) {
            case STAND -> {
                center = validLocIn(st.post, v.getWorld(), v.getLocation());
                r = st.role == Role.ARCHER ? cfg("target-radius", 18) : Math.min(cfg("target-radius", 18), Math.max(2, cfg("stand-engage-radius", 7)));
            }
            case RALLY -> {
                if (rallyOwner == null || !rallyOwner.getWorld().equals(v.getWorld())) return null;
                center = rallyOwner.getLocation();
                r = Math.max(6, cfg("rally-target-radius", 16));
            }
            default -> {
                center = v.getLocation();
                r = cfg("target-radius", 18);
            }
        }
        if (center == null) return null;
        double defend = cfg("defend-radius", 18);
        int maxAttackers = Math.max(1, (int) Math.round(cfg("max-attackers-per-target", 3)));
        Location a = st.mode == OrderMode.PATROL ? validLocIn(st.post, v.getWorld(), st.home) : null;
        Location b = st.mode == OrderMode.PATROL ? validLocIn(st.patrolB, v.getWorld(), st.home) : null;
        double leash = Math.max(4, cfg("patrol-leash-radius", 12));
        LivingEntity best = null;
        double bestScore = Double.MAX_VALUE;
        for (Entity e : v.getWorld().getNearbyEntities(center, r, Math.min(12, r), r)) {
            if (!(e instanceof LivingEntity le) || !isHostile(e)) continue;
            if (st.mode == OrderMode.GUARD && st.home != null && e.getLocation().distanceSquared(st.home) > defend * defend) continue;
            if (st.mode == OrderMode.PATROL) {
                if (a != null && b != null && segDistSqXZ(e.getLocation(), a, b) > leash * leash) continue;
            } else if (st.mode == OrderMode.RALLY) {
                if (e.getLocation().distanceSquared(center) > r * r) continue;
            }
            if (countAttackers(e.getUniqueId(), v) >= maxAttackers) continue;
            double d = v.getLocation().distanceSquared(e.getLocation());
            if (st.mode != OrderMode.STAND && st.mode != OrderMode.RALLY && d > r * r) continue;
            if (st.mode == OrderMode.RALLY && d > (r * 2.4) * (r * 2.4)) continue;
            double score = d;
            if (st.mode == OrderMode.STAND && st.role == Role.ARCHER && !safeLos(v, le)) score += 900;
            if (isSiegeCreeper(e)) score -= 14 * 14;
            else if (isToolMob(e)) score -= 7 * 7;
            if (score < bestScore) {
                bestScore = score;
                best = le;
            }
        }
        return best;
    }

    private static double segDistSqXZ(Location p, Location a, Location b) {
        double ax = a.getX(), az = a.getZ(), bx = b.getX(), bz = b.getZ();
        double dx = bx - ax, dz = bz - az;
        double len2 = dx * dx + dz * dz;
        double t = len2 < 1e-6 ? 0 : Math.max(0, Math.min(1, ((p.getX() - ax) * dx + (p.getZ() - az) * dz) / len2));
        double cx = ax + t * dx, cz = az + t * dz;
        double ex = p.getX() - cx, ez = p.getZ() - cz;
        return ex * ex + ez * ez;
    }

    private int countAttackers(UUID target, Villager self) {
        int n = 0;
        for (State s : states.values()) {
            if (s.id.equals(self.getUniqueId())) continue;
            if (target.equals(s.targetId)) {
                Entity e = Bukkit.getEntity(s.id);
                if (e != null && e.isValid() && !e.isDead()) n++;
            }
        }
        return n;
    }

    private boolean isSiegeCreeper(Entity e) {
        return e instanceof Creeper && e.getPersistentDataContainer().has(creeperKey, PersistentDataType.BYTE);
    }

    private boolean isToolMob(Entity e) {
        if (!(e instanceof LivingEntity le)) return false;
        if (le.getPersistentDataContainer().has(toolKey, PersistentDataType.BYTE)) return true;
        if (le.getEquipment() == null) return false;
        ItemStack it = le.getEquipment().getItemInMainHand();
        String n = it == null ? "" : it.getType().name();
        return n.endsWith("_AXE") || n.endsWith("_PICKAXE") || n.endsWith("_SHOVEL") || n.endsWith("_HOE");
    }

    private boolean safeLos(LivingEntity a, LivingEntity b) {
        try { return a.hasLineOfSight(b); } catch (Throwable t) { return false; }
    }

    private void shoot(Villager v, State st, LivingEntity target) {
        ItemStack weapon = v.getEquipment() == null ? null : v.getEquipment().getItemInMainHand();
        double dmg = weaponDamage(weapon);
        Location from = v.getEyeLocation();
        Location to = target.getLocation().add(0, target.getHeight() * 0.55, 0);
        Vector dir = to.toVector().subtract(from.toVector());
        if (dir.lengthSquared() < 0.01) return;
        dir.normalize();
        // 轻微预判目标移动，误差小一点
        Vector vel = target instanceof Player p ? p.getVelocity() : target.getVelocity();
        dir.add(vel.multiply(0.12));
        dir.normalize();
        try {
            Arrow arrow = v.launchProjectile(Arrow.class, dir.multiply(1.85));
            arrow.setShooter(v);
            arrow.setDamage(dmg);
            arrow.setCritical(true);
            try { arrow.setPickupStatus(AbstractArrow.PickupStatus.DISALLOWED); } catch (Throwable ignored) {}
        } catch (Throwable ignored) {}
        v.swingHand(EquipmentSlot.HAND);
        Mannequin vm = resolveVisual(v.getUniqueId());
        if (vm != null) vm.swingMainHand();
        v.getWorld().playSound(v.getLocation(), Sound.ENTITY_ARROW_SHOOT, 1f, 1.1f);
    }

    private void melee(Villager v, State st, LivingEntity target) {
        ItemStack weapon = v.getEquipment() == null ? null : v.getEquipment().getItemInMainHand();
        double dmg = weaponDamage(weapon);
        v.swingHand(EquipmentSlot.HAND);
        Mannequin vm = resolveVisual(v.getUniqueId());
        if (vm != null) vm.swingMainHand();
        try { v.lookAt(target, 30, 30); } catch (Throwable ignored) {}
        target.damage(dmg, v);
        v.getWorld().playSound(v.getLocation(), Sound.ENTITY_PLAYER_ATTACK_SWEEP, 0.8f, 1.0f);
    }

    private double weaponDamage(ItemStack it) {
        if (it == null || it.getType().isAir()) return Math.max(0.5, cfg("melee-damage-base", 2.5));
        Material m = it.getType();
        if (m == Material.BOW) return 4.5;
        if (m == Material.CROSSBOW) return 5.5;
        if (m == Material.TRIDENT || m == Material.MACE) return 7.0;
        String n = m.name();
        boolean sword = n.endsWith("_SWORD");
        boolean axe = n.endsWith("_AXE");
        if (!sword && !axe) return Math.max(0.5, cfg("melee-damage-base", 2.5));
        double base;
        if (n.startsWith("WOODEN_")) base = 2.5;
        else if (n.startsWith("STONE_")) base = 3.5;
        else if (n.startsWith("IRON_")) base = 4.5;
        else if (n.startsWith("GOLDEN_")) base = 2.5;
        else if (n.startsWith("DIAMOND_")) base = 5.5;
        else if (n.startsWith("NETHERITE_")) base = 6.5;
        else base = Math.max(0.5, cfg("melee-damage-base", 2.5));
        return sword ? base : base + 1.0;
    }

    // ---------- 命令模式下的空闲移动（常态守卫 GUARD 完全走原 idlePatrol） ----------
    private void idleBehavior(Villager v, State st, long now, Player rallyOwner) {
        switch (st.mode) {
            case STAND -> holdPost(v, st, now);
            case PATROL -> patrolRoute(v, st, now);
            case RALLY -> {
                if (rallyOwner != null) followOwner(v, st, rallyOwner, now);
            }
            default -> idlePatrol(v, st, now);
        }
    }

    private void holdPost(Villager v, State st, long now) {
        Location post = validLocIn(st.post, v.getWorld(), null);
        if (post == null) {
            post = centerBlock(v.getLocation());
            st.post = post;
            saveOrder(v, st);
        }
        double dSq = v.getLocation().distanceSquared(post);
        if (dSq <= 1.5 * 1.5) {
            stopIfPathing(v);
            st.patrolTarget = null;
            st.patrolFails = 0;
            st.nextPath = now + 1200;
            return;
        }
        if (now < st.nextPath) return;
        if (st.patrolTarget != null && st.patrolTarget.distanceSquared(post) < 0.5 && v.getPathfinder().hasPath()) {
            st.nextPath = now + 1500;
            return;
        }
        try {
            boolean ok = v.getPathfinder().moveTo(post, 0.85);
            if (ok) {
                st.patrolTarget = post.clone();
                st.patrolFails = 0;
                st.nextPath = now + 1800;
            } else {
                st.patrolFails++;
                st.nextPath = now + 1500;
                if (st.patrolFails >= 5 && dSq > 18 * 18 && now - st.lastRallyCatchup >= 3500
                        && safeCatchupTeleport(v, post)) {
                    st.lastRallyCatchup = now;
                    st.patrolFails = 0;
                    st.patrolTarget = null;
                }
            }
        } catch (Throwable ignored) {
            st.nextPath = now + 2000;
        }
    }

    /** 两点往返巡逻：驻守点 A ↔ 巡逻点 B，到端点歇 patrol-dwell-seconds 秒再走另一端；走不通换方向 */
    private void patrolRoute(Villager v, State st, long now) {
        Location a = validLocIn(st.post, v.getWorld(), st.home != null ? st.home : v.getLocation());
        Location b = validLocIn(st.patrolB, v.getWorld(), st.home != null ? st.home : v.getLocation());
        if (a == null) a = centerBlock(v.getLocation());
        if (b == null) b = a;
        Location wp = st.patrolLeg == 0 ? a : b;
        if (v.getLocation().distanceSquared(wp) <= 2.2 * 2.2) {
            stopIfPathing(v);
            st.patrolTarget = null;
            long dwell = Math.max(0, (long) (cfg("patrol-dwell-seconds", 3) * 1000));
            if (st.nextLegAt == 0 || now >= st.nextLegAt) {
                st.patrolLeg ^= 1;
                st.nextLegAt = now + dwell;
                st.patrolFails = 0;
                st.nextPath = now + 200;
            }
            return;
        }
        if (now < st.nextPath) return;
        boolean sameTarget = st.patrolTarget != null && st.patrolTarget.distanceSquared(wp) < 1.0;
        if (sameTarget && v.getPathfinder().hasPath()) {
            st.nextPath = now + 1800;
            return;
        }
        try {
            boolean ok = v.getPathfinder().moveTo(wp, 0.8);
            if (ok) {
                st.patrolTarget = wp.clone();
                st.patrolFails = 0;
                st.nextPath = now + 2000;
            } else {
                st.patrolFails++;
                st.nextPath = now + 1500;
                if (st.patrolFails >= 3) {
                    st.patrolLeg ^= 1;
                    st.patrolFails = 0;
                    st.patrolTarget = null;
                    st.nextPath = now + 1200;
                }
            }
        } catch (Throwable ignored) {
            st.nextPath = now + 2000;
        }
    }

    /** 集结跟随：围绕主人按 slot 黄金角散开成一圈，不挤在一起；只有真的被挡住走不动才安全追位传送，且不超过 rally-max-distance */
    private void followOwner(Villager v, State st, Player owner, long now) {
        if (!owner.getWorld().equals(v.getWorld())) return;
        double angle = Math.toRadians((st.slot % 64) * 137.508);
        double rad = 2.4 + (st.slot % 4) * 0.6;
        Location goal = groundNear(owner.getLocation().clone().add(Math.cos(angle) * rad, 0, Math.sin(angle) * rad));
        Location vl = v.getLocation();
        double dOwnerSq = vl.distanceSquared(owner.getLocation());
        double maxD = Math.max(32, cfg("rally-max-distance", 120));
        boolean withinMax = dOwnerSq <= maxD * maxD;
        // 没进展检测：每 1.5 秒采样一次位置，连续没挪动 1 格以上超过 3 秒算卡住（正常赶路不传送）
        if (st.rallySampleAt == 0) {
            st.rallySampleAt = now;
            st.rallyLastX = vl.getX();
            st.rallyLastZ = vl.getZ();
            st.rallyStuckSince = 0;
        } else if (now - st.rallySampleAt >= 1500) {
            boolean moved = Math.hypot(vl.getX() - st.rallyLastX, vl.getZ() - st.rallyLastZ) >= 1.0;
            if (moved) st.rallyStuckSince = 0;
            else if (st.rallyStuckSince == 0) st.rallyStuckSince = now;
            st.rallySampleAt = now;
            st.rallyLastX = vl.getX();
            st.rallyLastZ = vl.getZ();
        }
        boolean stuck = st.patrolFails >= 3 || (st.rallyStuckSince > 0 && now - st.rallyStuckSince >= 3000);
        if (withinMax && vl.distanceSquared(goal) > 3 * 3 && stuck && now - st.lastRallyCatchup >= 3500) {
            st.lastRallyCatchup = now;
            if (safeCatchupTeleport(v, goal)) {
                st.patrolTarget = null;
                st.patrolFails = 0;
                st.rallyStuckSince = 0;
                st.nextPath = now + 800;
                return;
            }
        }
        if (v.getLocation().distanceSquared(goal) <= 2.0 * 2.0) {
            stopIfPathing(v);
            st.patrolTarget = null;
            st.nextPath = now + 1000;
            try { v.lookAt(owner, 25, 25); } catch (Throwable ignored) {}
            return;
        }
        if (now < st.nextPath) return;
        if (st.patrolTarget != null && st.patrolTarget.distanceSquared(goal) <= 2.25 && v.getPathfinder().hasPath()) {
            st.nextPath = now + 1000;
            return;
        }
        try {
            double speed = Math.max(0.8, cfg("rally-follow-speed", 1.2));
            boolean ok = v.getPathfinder().moveTo(goal, speed);
            if (ok) {
                st.patrolTarget = goal.clone();
                st.patrolFails = 0;
                st.nextPath = now + 1200;
            } else {
                st.patrolFails++;
                st.nextPath = now + 1200;
            }
        } catch (Throwable ignored) {
            st.nextPath = now + 1500;
        }
    }

    /** 召集/回防跨地形卡住时的兜底：在目标点附近找一块能站的地再传过去，绝不传进墙、岩浆或玩家领地（查询失败也保守跳过） */
    private boolean safeCatchupTeleport(Villager v, Location near) {
        if (near == null || near.getWorld() == null || !near.getWorld().equals(v.getWorld())) return false;
        for (int i = 0; i < 8; i++) {
            double a = i * Math.PI / 4.0;
            double r = i == 0 ? 0 : 2.0;
            Location c = groundNear(near.clone().add(Math.cos(a) * r, 0, Math.sin(a) * r));
            if (c == null || c.getWorld() == null) continue;
            if (!Boolean.FALSE.equals(plugin.moonItems.claimState(c))) continue;
            if (isSafeStand(c) && v.teleport(c)) {
                Mannequin m = resolveVisual(v.getUniqueId());
                if (m != null) m.teleport(c);
                return true;
            }
        }
        return false;
    }

    private static boolean isSafeStand(Location c) {
        World w = c.getWorld();
        if (w == null) return false;
        int x = c.getBlockX(), y = c.getBlockY(), z = c.getBlockZ();
        if (y <= w.getMinHeight() || y >= w.getMaxHeight() - 1) return false;
        Material floor = w.getBlockAt(x, y - 1, z).getType();
        Material feet = w.getBlockAt(x, y, z).getType();
        Material head = w.getBlockAt(x, y + 1, z).getType();
        return floor.isSolid() && floor != Material.LAVA && floor != Material.MAGMA_BLOCK
                && !feet.isSolid() && feet != Material.LAVA && feet != Material.WATER
                && !head.isSolid() && head != Material.LAVA && head != Material.WATER;
    }

    private static void stopIfPathing(Villager v) {
        try { if (v.getPathfinder().hasPath()) v.getPathfinder().stopPathfinding(); } catch (Throwable ignored) {}
    }

    private static Location validLocIn(Location l, World w, Location fallback) {
        if (l != null && l.getWorld() != null && l.getWorld().equals(w)) return l;
        if (fallback != null && fallback.getWorld() != null && fallback.getWorld().equals(w)) return fallback;
        return null;
    }

    private static Location centerBlock(Location l) {
        if (l == null) return null;
        return new Location(l.getWorld(), l.getBlockX() + 0.5, l.getBlockY(), l.getBlockZ() + 0.5, l.getYaw(), l.getPitch());
    }

    // ---------- 分散巡逻与警报 ----------
    private void idlePatrol(Villager v, State st, long now) {
        if (now < st.nextPath) return;
        Location home = st.home;
        if (home == null || !home.getWorld().equals(v.getWorld())) {
            st.nextPath = now + 2000;
            return;
        }
        double radius = Math.max(2.0, cfg("patrol-radius", 7.0));
        double angle = Math.toRadians((st.slot % 32) * 137.508);
        double r = radius * (0.55 + 0.45 * ((st.slot * 37 % 100) / 100.0));
        Location post = home.clone().add(Math.cos(angle) * r, 0, Math.sin(angle) * r);
        post = groundNear(post);
        if (v.getLocation().distanceSquared(post) <= 2.2 * 2.2) {
            // 已经到岗位附近：不重复 moveTo 打断走路，歇一会儿再检查
            st.patrolTarget = null;
            st.patrolFails = 0;
            st.nextPath = now + 2500;
            return;
        }
        // 正在走向同一岗位且路径有效时不重算路径（频繁 moveTo 会让寻路每 1.5 秒重启一次，走起来一顿一顿）
        boolean sameTarget = st.patrolTarget != null && st.patrolTarget.distanceSquared(post) < 1.0;
        if (sameTarget && v.getPathfinder().hasPath()) {
            st.nextPath = now + 2000;
            return;
        }
        try {
            boolean ok = v.getPathfinder().moveTo(post, 0.55);
            if (ok) {
                st.patrolTarget = post;
                st.patrolFails = 0;
                st.nextPath = now + 2000;
            } else {
                // 单次 moveTo 失败不立刻改走 home（避免在岗位和据点之间来回折返）；连续 3 次走不通才退回据点方向
                st.patrolTarget = null;
                st.patrolFails++;
                if (st.patrolFails >= 3 && v.getLocation().distanceSquared(home) > 4 * 4) {
                    v.getPathfinder().moveTo(home, 0.55);
                    st.patrolFails = 0;
                    st.nextPath = now + 3000;
                } else {
                    st.nextPath = now + 1200;
                }
            }
        } catch (Throwable ignored) {
            st.nextPath = now + 2000;
        }
    }

    private Location groundNear(Location l) {
        World w = l.getWorld();
        if (w == null) return l;
        int x = l.getBlockX(), z = l.getBlockZ();
        int y0 = Math.max(w.getMinHeight() + 2, Math.min(w.getMaxHeight() - 2, l.getBlockY()));
        for (int dy = 3; dy >= -5; dy--) {
            int y = y0 + dy;
            if (y <= w.getMinHeight() + 1 || y >= w.getMaxHeight() - 1) continue;
            Material floor = w.getBlockAt(x, y - 1, z).getType();
            Material here = w.getBlockAt(x, y, z).getType();
            Material up = w.getBlockAt(x, y + 1, z).getType();
            if (floor.isSolid() && !here.isSolid() && (here != Material.WATER && here != Material.LAVA) && !up.isSolid()) {
                return new Location(w, x + 0.5, y, z + 0.5, l.getYaw(), 0);
            }
        }
        return l;
    }

    private void alarm(Villager v, State st, LivingEntity target, long now) {
        long cd = Math.max(1000, (long) (cfg("alarm-cooldown-seconds", 8) * 1000));
        if (now - st.lastAlarm < cd) return;
        st.lastAlarm = now;
        String who = target.customName() != null
                ? net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer.plainText().serialize(target.customName())
                : target.getType().name().toLowerCase(Locale.ROOT).replace('_', ' ');
        if (isSiegeCreeper(target)) who = "攻城苦力怕";
        double r = cfg("alarm-radius", 30.0);
        Component msg = Component.text("村民民兵：发现 " + who + "！", NamedTextColor.GOLD);
        for (Player p : v.getWorld().getPlayers()) {
            if (p.getLocation().distanceSquared(v.getLocation()) <= r * r) p.sendActionBar(msg);
        }
        if (st.home != null && st.home.getWorld().equals(v.getWorld())) {
            boolean bell = v.getWorld().getBlockAt(st.home).getType() == Material.BELL
                    || v.getWorld().getBlockAt((int) Math.floor(st.home.getX()), (int) Math.floor(st.home.getY()) - 1, (int) Math.floor(st.home.getZ())).getType() == Material.BELL;
            v.getWorld().playSound(st.home, bell ? Sound.BLOCK_BELL_USE : Sound.BLOCK_NOTE_BLOCK_BELL, 1.2f, bell ? 0.9f : 1.4f);
        }
    }

    // ---------- 命令模式持久化与集结/归位 ----------
    private void saveOrder(Villager v, State st) {
        v.getPersistentDataContainer().set(modeKey, PersistentDataType.STRING, st.mode.name());
        OrderMode prev = st.prevMode == null || st.prevMode == OrderMode.RALLY ? OrderMode.GUARD : st.prevMode;
        v.getPersistentDataContainer().set(prevModeKey, PersistentDataType.STRING, prev.name());
        if (st.post != null && st.post.getWorld() != null)
            v.getPersistentDataContainer().set(postKey, PersistentDataType.STRING, serializeLoc(st.post));
        else v.getPersistentDataContainer().remove(postKey);
        if (st.patrolB != null && st.patrolB.getWorld() != null)
            v.getPersistentDataContainer().set(patrolBKey, PersistentDataType.STRING, serializeLoc(st.patrolB));
        else v.getPersistentDataContainer().remove(patrolBKey);
        if (st.ownerId != null)
            v.getPersistentDataContainer().set(ownerKey, PersistentDataType.STRING, st.ownerId.toString());
    }

    private static OrderMode parseMode(String s, OrderMode def) {
        if (s == null) return def;
        try { return OrderMode.valueOf(s); } catch (IllegalArgumentException e) { return def; }
    }

    private void loadOrder(Villager v, State st) {
        OrderMode m = parseMode(v.getPersistentDataContainer().get(modeKey, PersistentDataType.STRING), OrderMode.GUARD);
        OrderMode prev = parseMode(v.getPersistentDataContainer().get(prevModeKey, PersistentDataType.STRING), OrderMode.GUARD);
        if (prev == OrderMode.RALLY) prev = OrderMode.GUARD;
        st.mode = m;
        st.prevMode = prev;
        st.post = parseLoc(v.getPersistentDataContainer().get(postKey, PersistentDataType.STRING));
        if (st.post == null) st.post = centerBlock(v.getLocation());
        st.patrolB = parseLoc(v.getPersistentDataContainer().get(patrolBKey, PersistentDataType.STRING));
        if (st.patrolB == null) st.patrolB = st.home != null ? st.home.clone() : st.post.clone();
    }

    private UUID ownerOf(State st) {
        if (st.ownerId != null) return st.ownerId;
        Entity e = Bukkit.getEntity(st.id);
        if (e != null) {
            String s = e.getPersistentDataContainer().get(ownerKey, PersistentDataType.STRING);
            if (s != null) try { st.ownerId = UUID.fromString(s); } catch (IllegalArgumentException ignored) {}
        }
        return st.ownerId;
    }

    private Player ownerPlayer(State st) {
        UUID u = ownerOf(st);
        return u == null ? null : Bukkit.getPlayer(u);
    }

    private boolean canCommand(Player p, Villager v) {
        String o = v.getPersistentDataContainer().get(ownerKey, PersistentDataType.STRING);
        return p.getUniqueId().toString().equals(o) || AdminMode.active(p);
    }

    private void enterRally(Player p, Villager v, State st, boolean remote) {
        if (st.mode != OrderMode.RALLY) st.prevMode = st.mode == null ? OrderMode.GUARD : st.mode;
        if (st.prevMode == null || st.prevMode == OrderMode.RALLY) st.prevMode = OrderMode.GUARD;
        st.mode = OrderMode.RALLY;
        st.patrolTarget = null;
        st.patrolFails = 0;
        st.nextPath = 0;
        st.rallyAwaySince = 0;
        st.rallyStuckSince = 0;
        st.rallySampleAt = 0;
        saveOrder(v, st);
        refreshName(v, st);
    }

    private void restoreFromRally(Villager v, State st) {
        OrderMode back = st.prevMode == null || st.prevMode == OrderMode.RALLY ? OrderMode.GUARD : st.prevMode;
        st.mode = back;
        st.prevMode = back;
        st.patrolTarget = null;
        st.patrolFails = 0;
        st.patrolLeg = 0;
        st.nextLegAt = 0;
        st.nextPath = 0;
        st.rallyAwaySince = 0;
        st.rallyStuckSince = 0;
        st.rallySampleAt = 0;
        stopIfPathing(v);
        clearTarget(v, st);
        saveOrder(v, st);
        refreshName(v, st);
    }

    private int endRallyFor(Player p) {
        int n = 0;
        for (State st : new ArrayList<>(states.values())) {
            if (st.mode != OrderMode.RALLY || !p.getUniqueId().equals(ownerOf(st))) continue;
            Entity en = Bukkit.getEntity(st.id);
            if (en instanceof Villager v && v.isValid() && !v.isDead()) {
                restoreFromRally(v, st);
                n++;
            }
        }
        return n;
    }

    void menuEndRally(Player p) {
        if (!enabled()) { JiangHu.msg(p, "&e民兵系统当前没有开启"); return; }
        int n = endRallyFor(p);
        if (n > 0) playHornSound(p, 0.85f);
        JiangHu.msg(p, n > 0 ? "&a已让 " + n + " 名集结中的民兵返回各自原来的岗位和命令。" : "&e当前没有处于集结跟随状态的民兵。");
    }

    /** 全体远程集结（菜单/备用命令）：当前世界里所有你的民兵都向你靠拢，不限 64 格 */
    int rallyRemote(Player p) {
        if (!enabled()) { JiangHu.msg(p, "&e民兵系统当前没有开启"); return 0; }
        int n = 0, otherDim = 0;
        for (State st : new ArrayList<>(states.values())) {
            if (!p.getUniqueId().equals(ownerOf(st))) continue;
            Entity en = Bukkit.getEntity(st.id);
            if (!(en instanceof Villager v) || !v.isValid() || v.isDead() || !isMilitia(v)) continue;
            if (!v.getWorld().equals(p.getWorld())) { otherDim++; continue; }
            enterRally(p, v, st, true);
            n++;
        }
        if (n > 0) {
            playHornSound(p, 1.08f);
            JiangHu.msg(p, "&6集结号响起：" + n + " 名你的民兵正向你靠拢护卫"
                    + (otherDim > 0 ? "（另有 " + otherDim + " 名在其他世界未响应）" : "")
                    + "。点「结束集结」或再吹一次号角各归各位。");
        } else {
            JiangHu.msg(p, "&e当前世界附近/已加载区块里没找到你的民兵（在其他维度有 " + otherDim + " 名）");
        }
        return n;
    }

    /** RALLY 检查主人是否还能跟：离线立刻归位；跨维度/超 120 格持续 60 秒也归位 */
    private Player checkRallyOwner(Villager v, State st, long now) {
        Player owner = ownerPlayer(st);
        if (owner == null || !owner.isOnline()) {
            restoreFromRally(v, st);
            return null;
        }
        double maxD = Math.max(32, cfg("rally-max-distance", 120));
        boolean away = !owner.getWorld().equals(v.getWorld())
                || v.getLocation().distanceSquared(owner.getLocation()) > maxD * maxD;
        if (!away) st.rallyAwaySince = 0;
        else {
            if (st.rallyAwaySince == 0) st.rallyAwaySince = now;
            else if (now - st.rallyAwaySince > 60_000) {
                restoreFromRally(v, st);
                return null;
            }
        }
        return owner;
    }

    @EventHandler
    public void onOwnerQuit(org.bukkit.event.player.PlayerQuitEvent e) {
        UUID u = e.getPlayer().getUniqueId();
        clickDebounce.remove(u);
        warnDebounce.remove(u);
        for (State st : new ArrayList<>(states.values())) {
            if (st.mode != OrderMode.RALLY || !u.equals(ownerOf(st))) continue;
            Entity en = Bukkit.getEntity(st.id);
            if (en instanceof Villager v && v.isValid() && !v.isDead() && isMilitia(v)) restoreFromRally(v, st);
        }
    }

    // ---------- 右键指挥与菜单/命令数据 ----------
    private void handleMilitiaInteract(Player p, Villager v, ItemStack held, boolean sneaking) {
        if (!enabled()) return;
        long now = System.currentTimeMillis();
        Long last = clickDebounce.get(p.getUniqueId());
        if (last != null && now - last < 350) return; // PlayerInteractAtEntityEvent 与主副手重复派发只算一次
        clickDebounce.put(p.getUniqueId(), now);
        if (!canCommand(p, v)) {
            warnThrottled(p, "&e这是别人的民兵，只有他主人才可以指挥");
            return;
        }
        if (sneaking) {
            State st = stateOf(v);
            if (st.mode == OrderMode.STAND && st.post != null && st.post.getWorld() != null
                    && st.post.getWorld().equals(p.getWorld())
                    && st.post.distanceSquared(centerBlock(p.getLocation())) <= 1.6 * 1.6) {
                militiaOrder(p, v.getUniqueId(), "guard");
                return;
            }
            militiaOrder(p, v.getUniqueId(), "stand_at_player");
            return;
        }
        // 拿民兵徽章等自写道具点民兵保持原来的提示；拿号角或空手/武器点民兵打开单独指挥页
        if (plugin.moonItems.id(held) != null) {
            JiangHu.msg(p, "&e这个村民已经是民兵了（普通空手/拿号角右键可下令，潜行右键驻守到脚下）");
            return;
        }
        openMilitiaUi(p, v.getUniqueId());
    }

    private void warnThrottled(Player p, String legacy) {
        long now = System.currentTimeMillis();
        Long last = warnDebounce.get(p.getUniqueId());
        if (last != null && now - last < 1500) return;
        warnDebounce.put(p.getUniqueId(), now);
        JiangHu.msg(p, legacy);
    }

    private State stateOf(Villager v) {
        State st = states.get(v.getUniqueId());
        if (st == null) {
            registerLoaded(v);
            st = states.get(v.getUniqueId());
        }
        return st;
    }

    void openMilitiaUi(Player p, UUID id) {
        if (!enabled()) { JiangHu.msg(p, "&e民兵系统当前没有开启"); return; }
        if (plugin.dialogMenus() != null && plugin.dialogMenus().supported(p))
            plugin.dialogMenus().openMilitia(p, id);
        else plugin.menuGui.openMilitia(p, id);
    }

    void openHubUi(Player p) {
        if (!enabled()) { JiangHu.msg(p, "&e民兵系统当前没有开启"); return; }
        if (plugin.dialogMenus() != null && plugin.dialogMenus().supported(p))
            plugin.dialogMenus().openMilitiaHub(p);
        else plugin.menuGui.openMilitiaHub(p);
    }

    /** 玩家附近（同世界已加载）属于自己的民兵 UUID，按距离从近到远 */
    List<UUID> nearbyOwnedMilitia(Player p, int limit) {
        List<State> mine = new ArrayList<>();
        for (State st : states.values()) {
            if (!p.getUniqueId().equals(ownerOf(st))) continue;
            Entity en = Bukkit.getEntity(st.id);
            if (!(en instanceof Villager v) || !v.isValid() || v.isDead() || !isMilitia(v)) continue;
            if (!v.getWorld().equals(p.getWorld())) continue;
            mine.add(st);
        }
        mine.sort(Comparator.comparingDouble(st -> {
            Entity en = Bukkit.getEntity(st.id);
            return en == null ? Double.MAX_VALUE : en.getLocation().distanceSquared(p.getLocation());
        }));
        List<UUID> out = new ArrayList<>();
        for (State st : mine) {
            if (out.size() >= limit) break;
            out.add(st.id);
        }
        return out;
    }

    int countOwnedLoaded(UUID owner) {
        int n = 0;
        for (State st : states.values()) {
            if (!owner.equals(ownerOf(st))) continue;
            Entity en = Bukkit.getEntity(st.id);
            if (en instanceof Villager v && v.isValid() && !v.isDead()) n++;
        }
        return n;
    }

    int countRallyingOwned(UUID owner) {
        int n = 0;
        for (State st : states.values()) if (st.mode == OrderMode.RALLY && owner.equals(ownerOf(st))) n++;
        return n;
    }

    int countLoadedHorns(Player p) {
        return countHorns(p);
    }

    int hornEmeraldPrice() {
        return emeraldPrice();
    }

    double rallyRadius() {
        return Math.max(4, cfg("rally-radius", 64));
    }

    String militiaSummaryLine(Player p, UUID id) {
        Entity en = Bukkit.getEntity(id);
        if (!(en instanceof Villager v) || !v.isValid() || !isMilitia(v)) return "民兵（不在附近或已离开）";
        State st = stateOf(v);
        String dist = v.getWorld().equals(p.getWorld()) ? " · 距你 " + (int) Math.round(v.getLocation().distance(p.getLocation())) + " 格" : "";
        return roleLabel(st.role) + " · " + modeLabel(st.mode) + dist;
    }

    List<String> militiaInfoLines(Player p, UUID id) {
        Entity en = Bukkit.getEntity(id);
        if (!(en instanceof Villager v) || !v.isValid() || !isMilitia(v)) return List.of("这只民兵当前不在已加载区块，走远一点或稍后再看。");
        State st = stateOf(v);
        List<String> lines = new ArrayList<>();
        String weapon = v.getEquipment() == null ? "空手" : v.getEquipment().getItemInMainHand().getType().name();
        lines.add("兵种：" + roleLabel(st.role) + "（丢弓变弓箭手，丢剑/斧变战士）");
        lines.add("当前命令：" + modeLabel(st.mode) + (st.mode == OrderMode.RALLY && st.prevMode != null ? "（结束集结后恢复「" + modeLabel(st.prevMode) + "」）" : ""));
        if (st.mode == OrderMode.STAND && st.post != null)
            lines.add(String.format("驻守点：%d, %d, %d", st.post.getBlockX(), st.post.getBlockY(), st.post.getBlockZ()));
        if (st.mode == OrderMode.PATROL) {
            Location b = st.patrolB != null ? st.patrolB : st.home;
            if (b != null) lines.add(String.format("巡逻终点 B：%d, %d, %d（起点 A 是驻守点）", b.getBlockX(), b.getBlockY(), b.getBlockZ()));
        }
        if (st.home != null)
            lines.add(String.format("据点（家）：%d, %d, %d", st.home.getBlockX(), st.home.getBlockY(), st.home.getBlockZ()));
        if (v.getWorld().equals(p.getWorld()))
            lines.add("距离你 " + (int) Math.round(v.getLocation().distance(p.getLocation())) + " 格");
        lines.add("手持武器：" + weapon);
        return lines;
    }

    boolean militiaExists(UUID id) {
        Entity en = id == null ? null : Bukkit.getEntity(id);
        return en instanceof Villager v && v.isValid() && !v.isDead() && isMilitia(v);
    }

    /** 对单只民兵执行命令；执行结果发中文提示并返回该提示（供菜单与备用命令共用） */
    String militiaOrder(Player p, UUID id, String action) {
        return militiaOrderInternal(p == null ? null : p.getName(), id, action, null, true);
    }

    private static boolean knownOrderAction(String action) {
        return switch (action) {
            case "stand_here", "stand_at_player", "standat", "patrol_here", "patrolat", "guard", "set_home",
                 "follow", "rally", "unrally", "unrally_one" -> true;
            default -> false;
        };
    }

    /** 集结跟随的前置检查：主人必须在线、下令者必须是主人本人、必须和民兵同世界（避免提示「已集结」后立刻被归位） */
    private String followBlockReason(Player actor, Villager v, State st) {
        UUID ownerId = ownerOf(st);
        Player owner = ownerId == null ? null : Bukkit.getPlayer(ownerId);
        if (owner == null || !owner.isOnline()) {
            return "这只民兵的主人现在不在线，没法集结跟随；等他上线后再下令吧（可以先用驻守 / 巡逻 / 常态守卫）";
        }
        if (actor != null && !actor.getUniqueId().equals(ownerId)) {
            return "只有民兵的主人本人可以下令集结跟随（管理员可以用驻守 / 巡逻 / 常态守卫）";
        }
        if (v.getWorld() == null || owner.getWorld() == null || !v.getWorld().equals(owner.getWorld())) {
            return "民兵和主人现在不在同一个世界，没法集结跟随";
        }
        return null;
    }

    private String militiaOrderInternal(String playerName, UUID id, String action, double[] coords, boolean needOwnerCheck) {
        if (!enabled()) {
            if (playerName != null) {
                Player pp = Bukkit.getPlayerExact(playerName);
                if (pp != null) JiangHu.msg(pp, "&e民兵系统当前没有开启");
            }
            return null;
        }
        Entity en = id == null ? null : Bukkit.getEntity(id);
        if (!(en instanceof Villager v) || !v.isValid() || v.isDead() || !isMilitia(v)) {
            if (playerName != null) {
                Player pp = Bukkit.getPlayerExact(playerName);
                if (pp != null) JiangHu.msg(pp, "&c找不到这只民兵（可能走太远区块没加载或已经阵亡）");
            }
            return null;
        }
        Player actor = playerName == null ? null : Bukkit.getPlayerExact(playerName);
        if (needOwnerCheck && actor != null && !canCommand(actor, v)) {
            JiangHu.msg(actor, "&c只有主人才可以指挥这只民兵");
            return null;
        }
        if (!knownOrderAction(action)) {
            if (actor != null) JiangHu.msg(actor, "&c不认识的命令模式：&f" + action + "&c（可用：guard 常态守卫 / stand 驻守 / stand_here 就地驻守 / patrol 巡逻 / follow 集结跟随 / unrally 归位）");
            return null;
        }
        State st = stateOf(v);
        if (action.equals("follow") || action.equals("rally")) {
            String reason = followBlockReason(actor, v, st);
            if (reason != null) {
                if (actor != null) JiangHu.msg(actor, "&e" + reason);
                return null;
            }
        }
        String msg = applyOrderAction(actor, v, st, action, coords);
        if (msg != null) {
            saveOrder(v, st);
            refreshName(v, st);
            st.nextPath = 0;
            if (actor != null) {
                v.getWorld().playSound(v.getLocation(), Sound.ENTITY_VILLAGER_YES, 0.8f, 1.1f);
                v.getWorld().spawnParticle(Particle.HAPPY_VILLAGER, v.getLocation().add(0, 1.5, 0), 6, 0.3, 0.3, 0.3, 0);
                JiangHu.msg(actor, "&a" + msg);
            }
        }
        return msg;
    }

    private String applyOrderAction(Player actor, Villager v, State st, String action, double[] coords) {
        switch (action) {
            case "stand_here" -> {
                st.post = centerBlock(v.getLocation());
                st.mode = OrderMode.STAND;
                st.prevMode = OrderMode.STAND;
                st.patrolTarget = null;
                clearTarget(v, st);
                return "已驻守：民兵留在当前位置原地驻守（弓箭手不挪窝放箭，近战只守岗位周边）";
            }
            case "stand_at_player" -> {
                if (actor == null) return null;
                if (!actor.getWorld().equals(v.getWorld())) return "要和民兵在同一个世界才能把驻守点设到你脚下";
                st.post = centerBlock(actor.getLocation());
                st.mode = OrderMode.STAND;
                st.prevMode = OrderMode.STAND;
                st.patrolTarget = null;
                clearTarget(v, st);
                return "已驻守：驻守点设在你脚下，他会自己走回这个岗位守住";
            }
            case "standat" -> {
                if (coords == null || coords.length < 3) return null;
                st.post = new Location(v.getWorld(), coords[0], coords[1], coords[2]);
                st.mode = OrderMode.STAND;
                st.prevMode = OrderMode.STAND;
                st.patrolTarget = null;
                clearTarget(v, st);
                return String.format("已驻守：驻守点设在 (%d, %d, %d)", st.post.getBlockX(), st.post.getBlockY(), st.post.getBlockZ());
            }
            case "patrol_here" -> {
                if (actor == null) return null;
                if (!actor.getWorld().equals(v.getWorld())) return "要和民兵在同一个世界才能设两点巡逻";
                Location a = centerBlock(v.getLocation());
                Location b = centerBlock(actor.getLocation());
                double dx = a.getX() - b.getX(), dz = a.getZ() - b.getZ();
                if (dx * dx + dz * dz < 4 * 4) return "巡逻两点太近啦：请离民兵至少隔 4 格（最好 10～30 格）再点，让他在两端之间来回走";
                st.post = a;
                st.patrolB = b;
                st.patrolLeg = 0;
                st.nextLegAt = 0;
                st.patrolTarget = null;
                st.mode = OrderMode.PATROL;
                st.prevMode = OrderMode.PATROL;
                return "已设为两点巡逻：在他当前位置 ↔ 你脚下之间往返，到端点歇 3 秒，遇敌迎击后回到路线";
            }
            case "patrolat" -> {
                if (coords == null || coords.length < 6) return null;
                st.post = new Location(v.getWorld(), coords[0], coords[1], coords[2]);
                st.patrolB = new Location(v.getWorld(), coords[3], coords[4], coords[5]);
                st.patrolLeg = 0;
                st.nextLegAt = 0;
                st.patrolTarget = null;
                st.mode = OrderMode.PATROL;
                st.prevMode = OrderMode.PATROL;
                return "已设为两点巡逻：A 点到 B 点之间往返";
            }
            case "guard" -> {
                st.mode = OrderMode.GUARD;
                st.prevMode = OrderMode.GUARD;
                st.patrolTarget = null;
                st.nextLegAt = 0;
                stopIfPathing(v);
                clearTarget(v, st);
                return "已恢复常态守卫：围绕据点分散巡逻，发现怪物自动迎击";
            }
            case "set_home" -> {
                if (actor == null) return null;
                if (!actor.getWorld().equals(v.getWorld())) return "要和民兵在同一个世界才能把据点设到你脚下";
                st.home = centerBlock(actor.getLocation());
                v.getPersistentDataContainer().set(homeKey, PersistentDataType.STRING, serializeLoc(st.home));
                st.mode = OrderMode.GUARD;
                st.prevMode = OrderMode.GUARD;
                st.patrolTarget = null;
                stopIfPathing(v);
                clearTarget(v, st);
                return "已把家/据点改到你脚下：以后常态守卫围绕这里巡逻";
            }
            case "follow", "rally" -> {
                enterRally(actor, v, st, false);
                return "已集结跟随：他会向你（主人）身边靠拢并护卫，主人退出游戏会自动归位";
            }
            case "unrally", "unrally_one" -> {
                if (st.mode == OrderMode.RALLY) restoreFromRally(v, st);
                else {
                    st.mode = OrderMode.GUARD;
                    st.prevMode = OrderMode.GUARD;
                    st.patrolTarget = null;
                }
                return "已下令归位：结束跟随/驻守，回到原来的岗位与命令";
            }
            default -> {
                return null;
            }
        }
    }

    /** 菜单按钮点击后：执行命令并稍后刷新到民兵详情页或列表页（原生 Dialog 与箱子页通用） */
    void menuOrderAndRefresh(Player p, UUID id, String action, Runnable reopen) {
        militiaOrder(p, id, action);
        Bukkit.getScheduler().runTaskLater(plugin, () -> { if (p.isOnline()) reopen.run(); }, 3L);
    }

    private Villager findMilitiaBySelector(CommandSender sender, String selector) {
        try {
            UUID u = UUID.fromString(selector);
            Entity e = Bukkit.getEntity(u);
            return e instanceof Villager v && isMilitia(v) ? v : null;
        } catch (IllegalArgumentException ignored) {}
        try {
            for (Entity e : Bukkit.selectEntities(sender, selector)) if (e instanceof Villager v && isMilitia(v)) return v;
        } catch (IllegalArgumentException ignored) {}
        return null;
    }

    private Villager nearestOwned(Player p, double maxDist) {
        UUID best = null;
        double bestSq = maxDist * maxDist;
        for (UUID id : nearbyOwnedMilitia(p, 64)) {
            Entity en = Bukkit.getEntity(id);
            if (en == null) continue;
            double d = en.getLocation().distanceSquared(p.getLocation());
            if (d <= bestSq) { bestSq = d; best = id; }
        }
        return best == null ? null : (Villager) Bukkit.getEntity(best);
    }

    /** /jh militia ...（args[0] 是 militia；支持控制台与玩家） */
    boolean command(CommandSender sender, String[] args) {
        if (!enabled()) { JiangHu.msg(sender, "&e民兵系统当前没有开启"); return true; }
        String sub = args.length > 1 ? args[1].toLowerCase(Locale.ROOT) : "";
        switch (sub) {
            case "", "menu", "菜单" -> {
                if (sender instanceof Player p) { openHubUi(p); return true; }
                sender.sendMessage("用法：/jh militia buy | rally | unrally | order <模式>；管理员：/jh militia give <玩家> [数量]、order <选择器> ...");
                return true;
            }
            case "buy" -> {
                if (sender instanceof Player p) { buyHorn(p); return true; }
                sender.sendMessage("只能在游戏里用 buy（玩家买号角）");
                return true;
            }
            case "rally" -> {
                if (sender instanceof Player p) { rallyRemote(p); return true; }
                sender.sendMessage("只能在游戏里用 rally（让当前世界你的民兵向你集结）");
                return true;
            }
            case "unrally", "home", "归位" -> {
                if (sender instanceof Player p) {
                    int n = endRallyFor(p);
                    JiangHu.msg(p, n > 0 ? "&a已让 " + n + " 名集结中的民兵返回各自原来的岗位和命令。" : "&e当前没有处于集结跟随状态的民兵。");
                    return true;
                }
                sender.sendMessage("只能在游戏里用");
                return true;
            }
            case "give" -> {
                boolean admin = !(sender instanceof Player p) || AdminMode.active(p);
                if (!admin) { JiangHu.msg(sender, "&c只有管理员（或控制台）能用 give"); return true; }
                if (args.length < 3) { sender.sendMessage("用法：/jh militia give <玩家> [数量]"); return true; }
                Player t = Bukkit.getPlayerExact(args[2]);
                if (t == null) { sender.sendMessage("玩家不在线：" + args[2]); return true; }
                int n = 1;
                if (args.length > 3) try { n = Math.max(1, Math.min(64, Integer.parseInt(args[3]))); } catch (NumberFormatException ignored) {}
                for (int i = 0; i < n; i++) giveOrDrop(t, createHorn(1));
                JiangHu.msg(sender, "&a已给 " + t.getName() + " 号令号角 ×" + n);
                return true;
            }
            case "order" -> {
                if (args.length < 3) {
                    sender.sendMessage("用法：/jh militia order <guard|stand|patrol|follow|unrally> 或对单个：order <选择器> <stand|patrol> <坐标...>");
                    return true;
                }
                boolean selectorForm = args[2].startsWith("@") || isUuid(args[2]);
                if (selectorForm) {
                    if (args.length < 4) { sender.sendMessage("缺少命令模式（stand/patrol/guard/follow/unrally）"); return true; }
                    Villager v = findMilitiaBySelector(sender, args[2]);
                    if (v == null) { sender.sendMessage("找不到对应的民兵：" + args[2]); return true; }
                    Player actor = sender instanceof Player sp ? sp : ownerPlayer(stateOf(v));
                    if (sender instanceof Player sp && !canCommand(sp, v)) { JiangHu.msg(sp, "&c只有主人才可以指挥这只民兵（管理员需先开管理模式）"); return true; }
                    String actRaw = args[3].toLowerCase(Locale.ROOT);
                    double[] coords = null;
                    String action;
                    if (actRaw.equals("stand") && args.length >= 7) {
                        action = "standat";
                        coords = new double[]{parseD(args[4]), parseD(args[5]), parseD(args[6])};
                    } else if (actRaw.equals("patrol") && args.length >= 10) {
                        action = "patrolat";
                        coords = new double[]{parseD(args[4]), parseD(args[5]), parseD(args[6]), parseD(args[7]), parseD(args[8]), parseD(args[9])};
                    } else {
                        action = switch (actRaw) {
                            case "stand", "驻守" -> "stand_here";
                            case "guard", "守卫", "常态" -> "guard";
                            case "patrol", "巡逻" -> "patrol_here";
                            case "follow", "rally", "跟随", "集结" -> "follow";
                            case "unrally", "return", "归位" -> "unrally";
                            default -> actRaw;
                        };
                    }
                    String msg = militiaOrderInternal(actor != null ? actor.getName() : null, v.getUniqueId(), action, coords, !(sender instanceof Player));
                    if (msg == null) sender.sendMessage("命令没有执行成功（可能命令模式不对、缺少玩家位置、目标主人离线或不在同一世界）：" + String.join(" ", args));
                    else if (!(sender instanceof Player)) sender.sendMessage("[民兵指令] " + msg);
                    return true;
                }
                if (!(sender instanceof Player p)) {
                    sender.sendMessage("控制台请指定目标选择器：/jh militia order <选择器> <模式> [坐标]");
                    return true;
                }
                String raw = args[2].toLowerCase(Locale.ROOT);
                String act = switch (raw) {
                    case "stand", "驻守" -> "stand_at_player";
                    case "guard", "守卫", "常态" -> "guard";
                    case "follow", "rally", "跟随", "集结" -> "follow";
                    case "unrally", "归位" -> "unrally";
                    default -> act2(raw);
                };
                Villager near = nearestOwned(p, 12);
                if (near == null) { JiangHu.msg(p, "&e12 格内找不到你的民兵（对准民兵右键可以直接指挥他）"); return true; }
                militiaOrder(p, near.getUniqueId(), act);
                return true;
            }
            default -> {
                JiangHu.msg(sender, "&e用法：/jh militia 打开民兵号令菜单；buy 买号角；rally 全体集结；unrally 全体归位；order <模式> 指挥最近民兵");
                return true;
            }
        }
    }

    private static String act2(String s) {
        return switch (s) {
            case "patrol", "巡逻" -> "patrol_here";
            case "stand_here", "就地驻守" -> "stand_here";
            default -> s;
        };
    }

    boolean isEnabled() {
        return enabled();
    }

    private static boolean isUuid(String s) {
        if (s == null || s.length() != 36) return false;
        try { UUID.fromString(s); return true; } catch (IllegalArgumentException e) { return false; }
    }

    private static double parseD(String s) {
        try { return Double.parseDouble(s); } catch (NumberFormatException e) { return 0; }
    }

    // ---------- uitest 调试 ----------
    String debugInfo(UUID id) {
        Entity en = id == null ? null : Bukkit.getEntity(id);
        if (!(en instanceof Villager v) || !v.isValid()) return null;
        State st = states.get(id);
        OrderMode m = st != null ? st.mode : parseMode(v.getPersistentDataContainer().get(modeKey, PersistentDataType.STRING), OrderMode.GUARD);
        OrderMode prev = st != null ? st.prevMode : parseMode(v.getPersistentDataContainer().get(prevModeKey, PersistentDataType.STRING), OrderMode.GUARD);
        Location post = st != null ? st.post : parseLoc(v.getPersistentDataContainer().get(postKey, PersistentDataType.STRING));
        Location pb = st != null ? st.patrolB : parseLoc(v.getPersistentDataContainer().get(patrolBKey, PersistentDataType.STRING));
        Location home = st != null ? st.home : parseLoc(v.getPersistentDataContainer().get(homeKey, PersistentDataType.STRING));
        Location l = v.getLocation();
        LivingEntity t = v.getTarget();
        String hand = v.getEquipment() == null ? "-" : v.getEquipment().getItemInMainHand().getType().name();
        return String.format(Locale.ROOT,
                "militia=%s uuid=%s mode=%s prev=%s role=%s x=%.2f y=%.2f z=%.2f post=%s patB=%s home=%s hand=%s target=%s hasPath=%s",
                isMilitia(v) ? 1 : 0, id, m.name(), prev == null ? "-" : prev.name(), st != null ? st.role.name() : "UNKNOWN",
                l.getX(), l.getY(), l.getZ(),
                post != null ? String.format(Locale.ROOT, "%.1f,%.1f,%.1f", post.getX(), post.getY(), post.getZ()) : "-",
                pb != null ? String.format(Locale.ROOT, "%.1f,%.1f,%.1f", pb.getX(), pb.getY(), pb.getZ()) : "-",
                home != null ? String.format(Locale.ROOT, "%.1f,%.1f,%.1f", home.getX(), home.getY(), home.getZ()) : "-",
                hand, t != null ? t.getUniqueId().toString() : "-", v.getPathfinder().hasPath());
    }

    // ---------- 视觉 Mannequin：民兵本体是隐形村民，用跟随的玩家模型显示铭牌、装备和武器 ----------
    void shutdown() {
        if (aiTask != null) aiTask.cancel();
        if (visualTask != null) visualTask.cancel();
        aiTask = null;
        visualTask = null;
        clickDebounce.clear();
        warnDebounce.clear();
        for (World w : Bukkit.getWorlds()) {
            for (Entity en : new ArrayList<>(w.getEntities())) {
                if (isVisualEntity(en)) discardVisual(en);
            }
        }
        visualIds.clear();
        states.clear();
        tracked.clear();
    }

    private boolean isVisualEntity(Entity e) {
        return e instanceof Mannequin && e.getPersistentDataContainer().has(visualKey, PersistentDataType.STRING);
    }

    private UUID visualOwner(Entity e) {
        String s = e.getPersistentDataContainer().get(visualKey, PersistentDataType.STRING);
        if (s == null) return null;
        try { return UUID.fromString(s); } catch (IllegalArgumentException ex) { return null; }
    }

    private void discardVisual(Entity e) {
        if (e == null) return;
        e.remove();
    }

    /**
     * 去掉会干扰民兵指挥的原版村民脑行为：
     * ShowTradesToPlayer（靠近看村民会清空主手/改掉落率）、恐慌逃跑 VillagerPanicTrigger / SetWalkTargetAwayFrom
     * （驻守弓手会被附近僵尸吓离岗位）、闲逛随机走动（STAND 时自己离开驻守点）。
     */
    private static final String[] VANILLA_BEHAVIOR_BLOCKLIST = {
            "ShowTradesToPlayer", "VillagerPanicTrigger", "SetWalkTargetAwayFrom",
            "VillageBoundRandomStroll", "RandomStroll", "StrollAroundPoi", "StrollToPoi", "StrollToPoiList",
            "SetWalkTargetFromLookTarget", "SetWalkTargetFromBlockMemory", "GoToPotentialJobSite", "GoToWantedItem",
            "InteractWith", "TradeWithVillager", "VillagerMakeLove", "SocializeAtBell", "CelebrateVillagersSurvivedRaid"
    };

    private void stripShowTrades(Villager v) {
        try {
            Object handle = v.getClass().getMethod("getHandle").invoke(v);
            Object brain = handle.getClass().getMethod("getBrain").invoke(handle);
            Field field = brain.getClass().getDeclaredField("availableBehaviorsByPriority");
            field.setAccessible(true);
            Object byPriority = field.get(brain);
            if (!(byPriority instanceof Map<?, ?> priorities)) return;
            for (Object byActivity : priorities.values()) {
                if (!(byActivity instanceof Map<?, ?> activities)) continue;
                for (Object behaviors : activities.values()) {
                    if (behaviors instanceof Set<?> set) {
                        set.removeIf(b -> {
                            if (b == null) return false;
                            String n = b.getClass().getName();
                            for (String bad : VANILLA_BEHAVIOR_BLOCKLIST) if (n.contains(bad)) return true;
                            return false;
                        });
                    }
                }
            }
            // 清掉转换前原版闲逛留下的行走目标，避免 MoveToTargetSink 抢走插件设的寻路
            for (java.lang.reflect.Method m : brain.getClass().getMethods()) {
                if (!m.getName().equals("eraseMemory") || m.getParameterCount() != 1) continue;
                Class<?> mmt = m.getParameterTypes()[0];
                Object walkTarget = mmt.getField("WALK_TARGET").get(null);
                m.invoke(brain, walkTarget);
                break;
            }
        } catch (Throwable t) {
            if (!tradesWarned) {
                tradesWarned = true;
                plugin.getLogger().warning("无法移除村民原版脑行为：" + t);
            }
        }
    }

    private void hideDescription(Mannequin m) {
        // Paper API 没暴露 HideDescription；NMS 26.3 的 setHideDescription(true) 才会去掉名字下方的描述分隔线
        try {
            Object handle = m.getClass().getMethod("getHandle").invoke(m);
            handle.getClass().getMethod("setHideDescription", boolean.class).invoke(handle, true);
        } catch (Throwable t) {
            if (!descWarned) {
                descWarned = true;
                plugin.getLogger().warning("无法隐藏 Mannequin 描述文字：" + t);
            }
        }
    }

    private void hideVillager(Villager v) {
        v.setInvisible(true);
        v.setCustomNameVisible(false);
        for (Player p : v.getWorld().getPlayers()) {
            if (p.canSee(v)) p.hideEntity(plugin, v);
        }
    }

    private Mannequin resolveVisual(UUID villagerId) {
        UUID sid = visualIds.get(villagerId);
        if (sid == null) return null;
        Entity e = Bukkit.getEntity(sid);
        if (e instanceof Mannequin m && m.isValid() && !m.isDead() && villagerId.equals(visualOwner(m))) return m;
        return null;
    }

    private void ensureVisual(Villager v) {
        hideVillager(v);
        Mannequin m = resolveVisual(v.getUniqueId());
        if (m == null) {
            // 复用已存在且标着同一 UUID 的 Mannequin（区块重载等情况）
            for (Entity en : v.getNearbyEntities(2, 2, 2)) {
                if (en instanceof Mannequin found && v.getUniqueId().equals(visualOwner(found))) {
                    m = found;
                    break;
                }
            }
        }
        if (m != null) {
            visualIds.put(v.getUniqueId(), m.getUniqueId());
            hideDescription(m);
            syncVisualPos(v, m, true);
            syncVisualMeta(v, m);
            return;
        }
        final UUID owner = v.getUniqueId();
        Mannequin spawned = v.getWorld().spawn(v.getLocation(), Mannequin.class, s -> {
            s.setPersistent(false);
            // 不能设 invulnerable：无敌实体在生存模式下连 EntityDamageEvent 都不触发，伤害转交会失效
            s.setInvulnerable(false);
            s.setCollidable(false);
            s.setGravity(false);
            s.setSilent(true);
            s.setImmovable(true);
            s.setMainHand(MainHand.RIGHT);
            hideDescription(s);
            s.customName(v.customName());
            s.setCustomNameVisible(v.customName() != null);
            s.getPersistentDataContainer().set(visualKey, PersistentDataType.STRING, owner.toString());
        });
        if (spawned == null) return;
        visualIds.put(owner, spawned.getUniqueId());
        syncVisualPos(v, spawned, true);
        syncVisualMeta(v, spawned);
    }

    private void removeVisual(UUID villagerId) {
        UUID sid = visualIds.remove(villagerId);
        if (sid == null) return;
        Entity e = Bukkit.getEntity(sid);
        if (e instanceof Mannequin m && villagerId.equals(visualOwner(m))) discardVisual(m);
        // 映射丢失的遗留 Mannequin 由 scan() 每 2 秒按 PDC 兜底清理，不在每次卸载/死亡时全服遍历实体
    }

    private void tickVisuals() {
        if (!enabled()) {
            if (!visualIds.isEmpty()) {
                for (UUID id : new ArrayList<>(visualIds.keySet())) removeVisual(id);
            }
            return;
        }
        if (Bukkit.getOnlinePlayers().isEmpty()) return;
        visualTick++;
        boolean metaTick = (visualTick & 3) == 0;   // 铭牌/装备每 4 tick 检查一次（unchanged 不发包）
        boolean rehide = (visualTick % 20L) == 0;   // 每 20 tick 补一次隐藏本体
        Iterator<Map.Entry<UUID, UUID>> it = visualIds.entrySet().iterator();
        while (it.hasNext()) {
            Map.Entry<UUID, UUID> entry = it.next();
            UUID id = entry.getKey();
            UUID mid = entry.getValue();
            Entity e = Bukkit.getEntity(id);
            if (!(e instanceof Villager v) || !v.isValid() || v.isDead() || !isMilitia(v)) {
                Entity me = Bukkit.getEntity(mid);
                if (me instanceof Mannequin m && id.equals(visualOwner(m))) discardVisual(m);
                it.remove();
                continue;
            }
            if (v.getWorld().getPlayers().isEmpty()) continue;
            if (rehide) hideVillager(v);
            Mannequin m = mid == null ? null : resolveVisualById(mid, id);
            if (m == null) {
                ensureVisual(v);
                continue; // ensureVisual 内已做完整同步
            }
            syncVisualPos(v, m, false);
            if (metaTick) syncVisualMeta(v, m);
        }
    }

    private Mannequin resolveVisualById(UUID mannequinId, UUID ownerId) {
        Entity e = Bukkit.getEntity(mannequinId);
        if (e instanceof Mannequin m && m.isValid() && !m.isDead() && ownerId.equals(visualOwner(m))) return m;
        return null;
    }

    /** 每 tick 的位置/朝向跟随：直接读坐标不分配 Location，动过才 teleport，保证客户端 3 tick 插值连续不断 */
    private void syncVisualPos(Villager v, Mannequin m, boolean force) {
        double dx = m.getX() - v.getX(), dy = m.getY() - v.getY(), dz = m.getZ() - v.getZ();
        if (force || !m.getWorld().equals(v.getWorld())
                || dx * dx + dy * dy + dz * dz > 1e-4
                || Math.abs(yawDelta(m.getYaw(), v.getYaw())) > 0.5f
                || Math.abs(m.getPitch() - v.getPitch()) > 0.5f) {
            m.teleport(v.getLocation());
        }
    }

    /** 低频外观数据同步：只在内容变化时发包 */
    private void syncVisualMeta(Villager v, Mannequin m) {
        Component name = v.customName();
        if (name != null && !name.equals(m.customName())) m.customName(name);
        if (name != null && !m.isCustomNameVisible()) m.setCustomNameVisible(true);
        EntityEquipment from = v.getEquipment();
        EntityEquipment dest = m.getEquipment();
        if (from == null || dest == null) return;
        for (EquipmentSlot slot : VISUAL_SLOTS) {
            ItemStack src = from.getItem(slot);
            ItemStack dst = dest.getItem(slot);
            boolean srcEmpty = emptyItem(src);
            boolean dstEmpty = emptyItem(dst);
            if (srcEmpty && dstEmpty) continue;
            if (!srcEmpty && !dstEmpty && src.isSimilar(dst)) continue;
            dest.setItem(slot, srcEmpty ? null : src.clone(), true);
        }
    }

    private static boolean emptyItem(ItemStack it) {
        return it == null || it.getType().isAir() || it.getAmount() <= 0;
    }

    private static double yawDelta(float a, float b) {
        return ((a - b) % 360 + 540) % 360 - 180;
    }

    private String serializeLoc(Location l) {
        return l.getWorld().getName() + ";" + l.getX() + ";" + l.getY() + ";" + l.getZ();
    }

    private Location parseLoc(String s) {
        if (s == null) return null;
        String[] p = s.split(";", -1);
        if (p.length < 4) return null;
        try {
            World w = Bukkit.getWorld(p[0]);
            if (w == null) return null;
            return new Location(w, Double.parseDouble(p[1]), Double.parseDouble(p[2]), Double.parseDouble(p[3]));
        } catch (Exception e) {
            return null;
        }
    }
}