package site.zefx.jianghu;

import io.papermc.paper.event.player.PlayerTrackEntityEvent;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import net.kyori.adventure.text.format.TextDecoration;
import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.Particle;
import org.bukkit.Sound;
import org.bukkit.Tag;
import org.bukkit.World;
import org.bukkit.attribute.Attribute;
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
import org.bukkit.event.inventory.InventoryOpenEvent;
import org.bukkit.event.inventory.PrepareItemCraftEvent;
import org.bukkit.event.player.PlayerDropItemEvent;
import org.bukkit.event.player.PlayerInteractAtEntityEvent;
import org.bukkit.event.player.PlayerInteractEntityEvent;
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
import java.util.HashMap;
import java.util.HashSet;
import java.util.Iterator;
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
 *   <li>民兵本体仍是原版村民，负责 AI/战斗/拾取/掉落，但客户端看不到它（取消实体跟踪 + hideEntity）；
 *       每只民兵跟一个玩家外观的 Mannequin（标记 militia_visual）显示铭牌、六格装备和武器，位置/朝向每 tick 同步（铭牌/装备每 4 tick 检查）。</li>
 * </ul>
 */
final class MilitiaManager implements Listener {
    private enum Role { IDLE, ARCHER, WARRIOR }

    private static final class State {
        UUID id;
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
        registerRecipe();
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
            e.getInventory().setResult(plugin.moonItems.create("militia_badge", 1));
        }
    }

    // ---------- 把村民变成民兵 ----------
    @EventHandler(priority = EventPriority.LOWEST)
    public void onInteract(PlayerInteractEntityEvent e) {
        if (!enabled() || !(e.getRightClicked() instanceof Villager v)) return;
        Player p = e.getPlayer();
        if (isMilitia(v)) {
            e.setCancelled(true);
            if (p.isSneaking() || plugin.moonItems.id(getHand(p, e.getHand())) != null) {
                JiangHu.msg(p, "&e这个村民已经是民兵了");
            }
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
        st.home = home;
        st.slot = slot;
        ItemStack hand = eq == null ? null : eq.getItemInMainHand();
        Role handRole = hand == null || hand.getType().isAir() ? null : weaponRole(hand.getType());
        st.role = handRole == null ? Role.IDLE : handRole;
        if (handRole != null) {
            st.weapon = hand.clone();
            st.weapon.setAmount(1);
        }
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

    private void refreshName(Villager v, State st) {
        String role = switch (st.role) {
            case ARCHER -> "弓箭手";
            case WARRIOR -> "战士";
            default -> "待命";
        };
        NamedTextColor c = st.role == Role.IDLE ? NamedTextColor.GRAY : st.role == Role.ARCHER ? NamedTextColor.AQUA : NamedTextColor.RED;
        v.customName(Component.text("民兵", NamedTextColor.GOLD).append(Component.text(" · " + role, c))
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
        }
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
        if (isVisualEntity(e.getRightClicked())) e.setCancelled(true);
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
        st.home = parseLoc(v.getPersistentDataContainer().get(homeKey, PersistentDataType.STRING));
        if (st.home == null) st.home = v.getLocation().clone();
        Integer s = v.getPersistentDataContainer().get(slotKey, PersistentDataType.INTEGER);
        st.slot = s == null ? vHash(v) : s;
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
        // 校验当前目标
        LivingEntity target = null;
        if (st.targetId != null) {
            Entity e = Bukkit.getEntity(st.targetId);
            if (e instanceof LivingEntity le && isHostile(le) && validTargetFor(v, st, le)) target = le;
            else {
                st.targetId = null;
                st.hadTarget = false;
                try { v.setTarget(null); } catch (Throwable ignored) {}
            }
        }
        if (target == null && now >= st.nextThink) {
            st.nextThink = now + 500;
            LivingEntity found = findTarget(v, st);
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
            idlePatrol(v, st, now);
            return;
        }
        st.patrolTarget = null;
        st.patrolFails = 0;
        double dist = v.getLocation().distance(target.getLocation());
        double eyeDist = v.getEyeLocation().distance(target.getEyeLocation());
        boolean los = safeLos(v, target);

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
                        try { v.getPathfinder().stopPathfinding(); } catch (Throwable ignored) {}
                    }
                }
            } else if (now >= st.nextPath) {
                st.nextPath = now + 600;
                try { v.getPathfinder().moveTo(target, 0.95); } catch (Throwable ignored) {}
            }
        } else {
            if (dist <= 3.0 && (los || dist <= 1.8)) {
                if (now >= st.nextMelee) {
                    st.nextMelee = now + 900;
                    melee(v, st, target);
                }
                try { v.lookAt(target, 30, 30); } catch (Throwable ignored) {}
                try { v.getPathfinder().stopPathfinding(); } catch (Throwable ignored) {}
            } else if (now >= st.nextPath) {
                st.nextPath = now + 500;
                try {
                    if (!v.getPathfinder().moveTo(target, 1.1)) {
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
    }

    private boolean validTargetFor(Villager v, State st, LivingEntity t) {
        if (!v.getWorld().equals(t.getWorld())) return false;
        double defend = cfg("defend-radius", 18);
        if (st.home != null && t.getLocation().distanceSquared(st.home) > defend * defend * 1.6) return false;
        double maxFollow = cfg("target-radius", 18) * 1.8;
        return v.getLocation().distanceSquared(t.getLocation()) <= maxFollow * maxFollow;
    }

    private boolean isHostile(Entity e) {
        if (!(e instanceof Enemy) || !(e instanceof LivingEntity le) || le.isDead() || le.isInvulnerable()) return false;
        if (e.getPersistentDataContainer().has(spiritKey, PersistentDataType.STRING)) return false;
        return !isMilitia(e);
    }

    private LivingEntity findTarget(Villager v, State st) {
        double r = cfg("target-radius", 18);
        double defend = cfg("defend-radius", 18);
        int maxAttackers = Math.max(1, (int) Math.round(cfg("max-attackers-per-target", 3)));
        LivingEntity best = null;
        double bestScore = Double.MAX_VALUE;
        for (Entity e : v.getNearbyEntities(r, Math.min(12, r), r)) {
            if (!(e instanceof LivingEntity le) || !isHostile(e)) continue;
            if (st.home != null && e.getLocation().distanceSquared(st.home) > defend * defend) continue;
            if (countAttackers(e.getUniqueId(), v) >= maxAttackers) continue;
            double d = v.getLocation().distanceSquared(e.getLocation());
            if (d > r * r) continue;
            double score = d;
            if (isSiegeCreeper(e)) score -= 14 * 14;
            else if (isToolMob(e)) score -= 7 * 7;
            if (score < bestScore) {
                bestScore = score;
                best = le;
            }
        }
        return best;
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

    // ---------- 视觉 Mannequin：民兵本体是隐形村民，用跟随的玩家模型显示铭牌、装备和武器 ----------
    void shutdown() {
        if (aiTask != null) aiTask.cancel();
        if (visualTask != null) visualTask.cancel();
        aiTask = null;
        visualTask = null;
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

    /** 禁用原版 ShowTradesToPlayer：玩家靠近并看向村民时它会清空主手并把主手掉落率改成 0.085 */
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
                        set.removeIf(b -> b != null && b.getClass().getName().contains("ShowTradesToPlayer"));
                    }
                }
            }
        } catch (Throwable t) {
            if (!tradesWarned) {
                tradesWarned = true;
                plugin.getLogger().warning("无法移除村民展示交易行为：" + t);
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