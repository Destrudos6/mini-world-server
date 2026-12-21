package site.zefx.jianghu;

import com.google.gson.JsonObject;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.Particle;
import org.bukkit.Sound;
import org.bukkit.World;
import org.bukkit.attribute.Attribute;
import org.bukkit.attribute.AttributeInstance;
import org.bukkit.attribute.AttributeModifier;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.configuration.InvalidConfigurationException;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.entity.ArmorStand;
import org.bukkit.entity.Cat;
import org.bukkit.entity.Entity;
import org.bukkit.entity.EntityType;
import org.bukkit.entity.Enemy;
import org.bukkit.entity.LivingEntity;
import org.bukkit.entity.Mob;
import org.bukkit.entity.Parrot;
import org.bukkit.entity.Player;
import org.bukkit.entity.Projectile;
import org.bukkit.entity.Tameable;
import org.bukkit.entity.Wolf;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.entity.EntityDamageByEntityEvent;
import org.bukkit.event.entity.EntityDamageEvent;
import org.bukkit.event.entity.EntityDeathEvent;
import org.bukkit.event.entity.EntityTargetLivingEntityEvent;
import org.bukkit.event.player.PlayerChangedWorldEvent;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.event.player.PlayerRespawnEvent;
import org.bukkit.inventory.EquipmentSlot;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.ItemMeta;
import org.bukkit.persistence.PersistentDataType;
import org.bukkit.potion.PotionEffect;
import org.bukkit.potion.PotionEffectType;
import org.bukkit.util.Vector;

import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.Files;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.Base64;
import java.util.Comparator;
import java.util.EnumMap;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/**
 * 迷你世界精灵：用抓宠球结契，跟随玩家，靠累计专注时长解锁三阶技能。
 * 玩家可见名字统一叫「精灵」，新数据键统一放在 miniworld 命名空间。
 */
final class SpiritManager implements Listener {
    record Result(String text, boolean ok) {}

    enum Species {
        CAT("cat", "猫", EntityType.CAT, Material.CAT_SPAWN_EGG, NamedTextColor.GOLD,
                "速度 快 · 感知 中", "轻快", "玩家移动速度 +5%", "轻步",
                1.35, new double[]{0, 0, 0}, new int[]{8, 12, 16}, new int[]{60, 50, 40}),
        WOLF("wolf", "狼", EntityType.WOLF, Material.WOLF_SPAWN_EGG, NamedTextColor.GRAY,
                "速度 中 · 助战 高", "并肩", "对玩家攻击目标追加 10% 伤害", "低吼",
                1.05, new double[]{8, 10, 12}, new int[]{5, 7, 9}, new int[]{45, 40, 35}),
        PARROT("parrot", "鹦鹉", EntityType.PARROT, Material.PARROT_SPAWN_EGG, NamedTextColor.AQUA,
                "速度 快 · 感知 高", "警觉", "附近出现敌人时提醒玩家", "盘旋",
                1.25, new double[]{12, 16, 20}, new int[]{8, 12, 16}, new int[]{60, 50, 40}),
        AXOLOTL("axolotl", "美西螈", EntityType.AXOLOTL, Material.AXOLOTL_SPAWN_EGG, NamedTextColor.LIGHT_PURPLE,
                "速度 慢 · 水域 强", "水息", "玩家在水下不会溺水", "泡泡护盾",
                0.90, new double[]{0, 0, 0}, new int[]{10, 14, 18}, new int[]{60, 50, 40}),
        FOX("fox", "狐狸", EntityType.FOX, Material.FOX_SPAWN_EGG, NamedTextColor.GOLD,
                "速度 快 · 感知 高", "轻巧", "玩家受到的摔落伤害 -25%", "狐火",
                1.15, new double[]{8, 10, 12}, new int[]{4, 6, 8}, new int[]{45, 40, 35}),
        RABBIT("rabbit", "兔子", EntityType.RABBIT, Material.RABBIT_SPAWN_EGG, NamedTextColor.WHITE,
                "速度 快 · 弹跳 高", "弹跳", "玩家获得跳跃提升 I", "连跳",
                1.20, new double[]{0, 0, 0}, new int[]{8, 12, 16}, new int[]{60, 50, 40});

        final String id, name, baseStats, passiveName, passiveDesc, skillName;
        final EntityType type;
        final Material egg;
        final NamedTextColor color;
        final double followSpeed;
        final double[] radius;
        final int[] duration, cooldown;

        Species(String id, String name, EntityType type, Material egg, NamedTextColor color,
                String baseStats, String passiveName, String passiveDesc, String skillName,
                double followSpeed, double[] radius, int[] duration, int[] cooldown) {
            this.id = id;
            this.name = name;
            this.type = type;
            this.egg = egg;
            this.color = color;
            this.baseStats = baseStats;
            this.passiveName = passiveName;
            this.passiveDesc = passiveDesc;
            this.skillName = skillName;
            this.followSpeed = followSpeed;
            this.radius = radius;
            this.duration = duration;
            this.cooldown = cooldown;
        }

        static Species byId(String id) {
            if (id == null) return null;
            for (Species s : values()) if (s.id.equalsIgnoreCase(id)) return s;
            return null;
        }

        static Species of(EntityType type) {
            for (Species s : values()) if (s.type == type) return s;
            return null;
        }

        String skillDesc(int tier) {
            int i = Math.max(0, Math.min(2, tier - 1));
            return switch (this) {
                case CAT -> "速度 II + 缓落 " + duration[i] + " 秒";
                case WOLF -> "周围 " + (int) radius[i] + " 格怪物缓慢 " + duration[i] + " 秒";
                case PARROT -> "标记周围 " + (int) radius[i] + " 格怪物 " + duration[i] + " 秒";
                case AXOLOTL -> "吸收护盾 + 水下呼吸 " + duration[i] + " 秒";
                case FOX -> "点燃周围 " + (int) radius[i] + " 格怪物 " + duration[i] + " 秒";
                case RABBIT -> "跳跃提升 + 速度 I，持续 " + duration[i] + " 秒";
            };
        }

        String skillCooldown(int tier) {
            return cooldown[Math.max(0, Math.min(2, tier - 1))] + " 秒";
        }
    }

    private static final String NAMESPACE = "miniworld";
    private final JiangHu plugin;
    private final NamespacedKey kOwner, kType, kSpeed;
    private final NamespacedKey ballKey, ballNameKey;
    private final File file;
    private final YamlConfiguration data;
    /** spirits.yml 读不出来时置为 true：本次开服绝不覆盖原文件 */
    private final boolean broken;
    private final Map<UUID, UUID> companions = new ConcurrentHashMap<>();
    private final Map<UUID, Long> skillReady = new HashMap<>();
    private final Map<UUID, Long> lastWarn = new HashMap<>();
    private final Map<UUID, Integer> lastTier = new HashMap<>();
    /** 玩家当前召唤的精灵缓存（切换/召回/退出时更新，不用每 0.5 秒读 YAML） */
    private final Map<UUID, Optional<Species>> activeCache = new HashMap<>();
    /** 已经给玩家加上过会残留的被动（猫速度、兔子跳跃），没加过就不用每 0.5 秒去清 */
    private final Set<UUID> passiveOn = new HashSet<>();
    private final double tier2Hours, tier3Hours, catSpeed;

    SpiritManager(JiangHu plugin) {
        this.plugin = plugin;
        tier2Hours = plugin.getConfig().getDouble("spirit.tier2-hours", 10);
        tier3Hours = plugin.getConfig().getDouble("spirit.tier3-hours", 55);
        catSpeed = plugin.getConfig().getDouble("spirit.cat-speed-percent", 5) / 100.0;
        // 插件显示名是 MiniWorld，NamespacedKey 会自动生成 miniworld 命名空间
        kOwner = new NamespacedKey(plugin, "spirit_owner");
        kType = new NamespacedKey(plugin, "spirit_type");
        kSpeed = new NamespacedKey(plugin, "spirit_speed");
        ballKey = JiangHu.key("jh_ball");
        ballNameKey = JiangHu.key("jh_ball_name");
        file = new File(plugin.getDataFolder(), "spirits.yml");
        if (!plugin.getDataFolder().exists()) plugin.getDataFolder().mkdirs();
        YamlConfiguration loaded = new YamlConfiguration();
        boolean loadFailed = false;
        if (file.isFile()) {
            try {
                loaded.loadFromString(Files.readString(file.toPath(), StandardCharsets.UTF_8));
            } catch (IOException | InvalidConfigurationException | RuntimeException ex) {
                // 文件存在但解析失败：保留原文件等管理员修，绝不拿空数据覆盖；另备一份 .bad 方便排查
                loadFailed = true;
                plugin.getLogger().severe("读取 spirits.yml 失败，文件可能损坏；本次开服不会覆盖原文件（原文件保持不动，另备份 spirits.yml.bad）：" + ex);
                try {
                    File bad = new File(file.getAbsoluteFile().getParentFile(), "spirits.yml.bad");
                    Files.copy(file.toPath(), bad.toPath(), StandardCopyOption.REPLACE_EXISTING);
                } catch (IOException copyEx) {
                    plugin.getLogger().warning("备份损坏的 spirits.yml 为 spirits.yml.bad 失败：" + copyEx.getMessage());
                }
            }
        }
        broken = loadFailed;
        data = loaded;
    }

    /** 精灵新数据键所在的命名空间（测试和文档用） */
    static String namespace() {
        return NAMESPACE;
    }

    private void save() {
        if (broken) return; // 损坏文件不覆盖
        File abs = file.getAbsoluteFile();
        File tmp = new File(abs.getParentFile(), abs.getName() + ".tmp");
        try {
            Files.writeString(tmp.toPath(), data.saveToString(), StandardCharsets.UTF_8);
            try {
                Files.move(tmp.toPath(), abs.toPath(), StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
            } catch (AtomicMoveNotSupportedException e) {
                Files.move(tmp.toPath(), abs.toPath(), StandardCopyOption.REPLACE_EXISTING);
            }
        } catch (IOException e) {
            try { Files.deleteIfExists(tmp.toPath()); } catch (IOException ignored) {}
            plugin.getLogger().warning("保存 spirits.yml 失败：" + e.getMessage());
        }
    }

    private String path(Player p, String rest) {
        return "players." + p.getUniqueId() + "." + rest;
    }

    private ConfigurationSection section(Player p, boolean create) {
        String base = "players." + p.getUniqueId();
        ConfigurationSection s = data.getConfigurationSection(base);
        if (s == null && create) s = data.createSection(base);
        return s;
    }

    // ---------- 数据 ----------
    boolean bound(Player p, Species s) {
        return data.contains(path(p, "bound." + s.id));
    }

    List<Species> bound(Player p) {
        List<Species> out = new ArrayList<>();
        for (Species s : Species.values()) if (bound(p, s)) out.add(s);
        return out;
    }

    private String storedName(Player p, Species s) {
        String n = data.getString(path(p, "bound." + s.id + ".name"), s.name);
        return n == null || n.isBlank() || isDefaultName(n, s) ? s.name : n;
    }

    /** 没起过名字的动物，服务端 getName() 给的是英文默认名（Cat、Wolf…），这种不当作名字，显示中文种类名 */
    static boolean isDefaultName(String n, Species s) {
        return n != null && n.trim().replace(' ', '_').equalsIgnoreCase(s.type.getKey().getKey());
    }

    private byte[] storedData(Player p, Species s) {
        String b = data.getString(path(p, "bound." + s.id + ".data"), null);
        if (b == null || b.isBlank()) return null;
        try {
            return Base64.getDecoder().decode(b);
        } catch (IllegalArgumentException e) {
            return null;
        }
    }

    private Species activeSpecies(Player p) {
        Optional<Species> cached = activeCache.get(p.getUniqueId());
        if (cached != null) return cached.orElse(null);
        Species sp = Species.byId(data.getString(path(p, "active"), null));
        if (sp != null && !bound(p, sp)) sp = null;
        activeCache.put(p.getUniqueId(), Optional.ofNullable(sp));
        return sp;
    }

    String activeId(Player p) {
        Species sp = activeSpecies(p);
        return sp == null ? null : sp.id;
    }

    private void setActive(Player p, String id) {
        if (id == null) data.set(path(p, "active"), null);
        else data.set(path(p, "active"), id);
        activeCache.put(p.getUniqueId(), Optional.ofNullable(Species.byId(id)));
        save();
    }

    /** 缓存里的累计专注小时数；尚未同步时按 0 算 */
    double hours(Player p) {
        JsonObject c = plugin.cache.get(p.getUniqueId());
        if (c == null || !c.has("hours")) return 0;
        try {
            return c.get("hours").getAsDouble();
        } catch (Exception e) {
            return 0;
        }
    }

    /** 三阶技能：初始 1 阶，累计专注 10 小时 2 阶，55 小时 3 阶（所有精灵共享） */
    int tier(Player p) {
        double h = hours(p);
        if (h >= tier3Hours) return 3;
        if (h >= tier2Hours) return 2;
        return 1;
    }

    // ---------- 抓宠球结契 ----------
    private Entity inspectBall(Player p, ItemStack it) {
        if (it == null || it.getType().isAir() || !it.hasItemMeta()) return null;
        if (!plugin.moonItems.is(it, "pet_ball")) return null;
        byte[] raw = it.getItemMeta().getPersistentDataContainer().get(ballKey, PersistentDataType.BYTE_ARRAY);
        if (raw == null) return null;
        try {
            return Bukkit.getUnsafe().deserializeEntity(raw, p.getWorld(), false);
        } catch (Throwable e) {
            return null;
        }
    }

    /** 手里抓宠球里装着哪种可结契的动物；没有返回 null */
    Species handBallSpecies(Player p) {
        Entity en = inspectBall(p, p.getInventory().getItemInMainHand());
        return en == null ? null : Species.of(en.getType());
    }

    boolean hasPetBall(Player p) {
        return plugin.moonItems.has(p, "pet_ball");
    }

    /** 第一次打开精灵界面且没有任何精灵/抓宠球时送一个空球，让新玩家也能开始收集 */
    void maybeStarter(Player p) {
        if (broken) return; // 数据文件损坏时不发也不写
        if (!plugin.getConfig().getBoolean("spirit.starter-ball", true)) return;
        if (data.getBoolean(path(p, "starter"), false)) return;
        if (!bound(p).isEmpty() || hasPetBall(p)) return;
        data.set(path(p, "starter"), true);
        save();
        ItemStack ball = plugin.moonItems.create("pet_ball", 1);
        if (ball != null) {
            for (ItemStack left : p.getInventory().addItem(ball).values()) p.getWorld().dropItemNaturally(p.getLocation(), left);
        }
        JiangHu.msg(p, "&d精灵：送你一个抓宠球，对着猫、狼、鹦鹉、美西螈、狐狸或兔子右键收进去，再回来结契（结契会消耗这个抓宠球）");
    }

    private boolean enabled() {
        return plugin.getConfig().getBoolean("spirit.enabled", true);
    }

    Result bindFromHand(Player p) {
        if (broken) return new Result("精灵数据文件损坏，暂时不能结契，请联系管理员", false);
        if (!enabled()) return new Result("精灵功能未开启", false);
        ItemStack it = p.getInventory().getItemInMainHand();
        if (!plugin.moonItems.is(it, "pet_ball")) return new Result("手里先拿着一个装着动物的抓宠球", false);
        ItemMeta meta = it.getItemMeta();
        byte[] raw = meta.getPersistentDataContainer().get(ballKey, PersistentDataType.BYTE_ARRAY);
        if (raw == null) return new Result("这个抓宠球是空的，先去收服一只动物", false);
        Entity inspected;
        try {
            inspected = Bukkit.getUnsafe().deserializeEntity(raw, p.getWorld(), false);
        } catch (Throwable e) {
            return new Result("球里的生物读不出来，换一只动物再试", false);
        }
        Species sp = Species.of(inspected.getType());
        if (sp == null) return new Result("这只生物还不能结契（支持：猫、狼、鹦鹉、美西螈、狐狸、兔子）", false);
        if (bound(p, sp)) return new Result("你已经和精灵「" + sp.name + "」结契了", false);
        String name = meta.getPersistentDataContainer().get(ballNameKey, PersistentDataType.STRING);
        if (name == null || name.isBlank() || inspected.customName() == null || isDefaultName(name, sp)) name = sp.name;
        data.set(path(p, "bound." + sp.id + ".data"), Base64.getEncoder().encodeToString(raw));
        data.set(path(p, "bound." + sp.id + ".name"), name);
        data.set(path(p, "active"), sp.id);
        save();
        meta.getPersistentDataContainer().remove(ballKey);
        meta.getPersistentDataContainer().remove(ballNameKey);
        List<Component> lore = meta.lore();
        if (lore != null) {
            lore.removeIf(c -> net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer.plainText().serialize(c).startsWith("装着："));
            meta.lore(lore);
        }
        it.setItemMeta(meta);
        p.getInventory().setItemInMainHand(it);
        MoonItems.consume(p, EquipmentSlot.HAND); // 结契成功才消耗 1 个抓宠球，最后一个清空手持槽
        p.playSound(p.getLocation(), Sound.ENTITY_PLAYER_LEVELUP, 0.7f, 1.4f);
        return summonResult(p, sp);
    }

    // ---------- 召唤 / 召回 ----------
    private Location near(Player p) {
        Location loc = p.getLocation().clone();
        Vector dir = loc.getDirection();
        dir.setY(0);
        if (dir.lengthSquared() < 0.01) dir.setZ(1);
        dir.normalize().multiply(1.8);
        loc.add(dir);
        loc.setY(p.getLocation().getY());
        return loc;
    }

    private void configure(Entity en, Player p, Species sp) {
        en.getPersistentDataContainer().set(kOwner, PersistentDataType.STRING, p.getUniqueId().toString());
        en.getPersistentDataContainer().set(kType, PersistentDataType.STRING, sp.id);
        en.setPersistent(false);
        en.setFallDistance(0);
        if (en instanceof LivingEntity le) {
            le.setRemoveWhenFarAway(false);
            le.setInvulnerable(true);
            le.setCollidable(false);
            le.setCanPickupItems(false);
            le.customName(Component.text(storedName(p, sp), sp.color));
            le.setCustomNameVisible(true);
            if (le instanceof Mob m) {
                m.setAware(true);
                m.setTarget(null);
            }
            if (le instanceof Tameable t) {
                t.setTamed(true);
                t.setOwner(p);
            }
            if (le instanceof Cat c) c.setSitting(false);
            if (le instanceof Wolf w) {
                w.setSitting(false);
                w.setAngry(false);
            }
            if (le instanceof Parrot pa) pa.setSitting(false);
        }
    }

    private Entity spawnCompanion(Player p, Species sp) {
        Location at = near(p);
        Entity en = null;
        byte[] raw = storedData(p, sp);
        if (raw != null) {
            try {
                Entity d = Bukkit.getUnsafe().deserializeEntity(raw, p.getWorld(), false);
                if (d != null && d.getType() == sp.type && d.spawnAt(at)) en = d;
            } catch (Throwable ignored) {
            }
        }
        if (en == null) {
            try {
                en = p.getWorld().spawnEntity(at, sp.type);
            } catch (Throwable e) {
                plugin.getLogger().warning("生成精灵失败：" + e);
                return null;
            }
        }
        configure(en, p, sp);
        companions.put(p.getUniqueId(), en.getUniqueId());
        p.getWorld().spawnParticle(Particle.HAPPY_VILLAGER, at.add(0, 0.6, 0), 8, 0.35, 0.35, 0.35, 0);
        p.playSound(p.getLocation(), Sound.ENTITY_ITEM_PICKUP, 0.8f, 1.4f);
        return en;
    }

    private Entity companion(Player p) {
        UUID id = companions.get(p.getUniqueId());
        if (id == null) return null;
        Entity e = Bukkit.getEntity(id);
        if (e == null || !e.isValid() || e.isDead()) {
            companions.remove(p.getUniqueId(), id);
            return null;
        }
        return e;
    }

    private void removeCompanionEntity(Player p) {
        UUID id = companions.remove(p.getUniqueId());
        if (id != null) {
            Entity e = Bukkit.getEntity(id);
            if (e != null) e.remove();
        }
        clearPassives(p);
    }

    Result summon(Player p, String id) {
        if (!enabled()) return new Result("精灵功能未开启", false);
        Species sp = Species.byId(id);
        if (sp == null) return new Result("没有这种精灵", false);
        if (!bound(p, sp)) return new Result("还没有和精灵「" + sp.name + "」结契", false);
        removeCompanionEntity(p);
        setActive(p, sp.id);
        Entity en = spawnCompanion(p, sp);
        if (en == null) return new Result("精灵召唤失败，请加管理员", false);
        applyPassives(p, sp, true);
        return new Result("已召唤精灵「" + sp.name + "」（" + sp.passiveName + " · " + sp.skillName + "）", true);
    }

    private Result summonResult(Player p, Species sp) {
        Result r = summon(p, sp.id);
        if (r.ok()) return new Result("已与精灵「" + sp.name + "」结契并召唤（消耗 1 个抓宠球）", true);
        return r;
    }

    Result recall(Player p) {
        if (activeId(p) == null && companion(p) == null) return new Result("现在没有召唤精灵", false);
        removeCompanionEntity(p);
        setActive(p, null);
        return new Result("已召回精灵", true);
    }

    // ---------- 主动技能 ----------
    private List<LivingEntity> nearbyHostiles(Player p, double radius) {
        List<LivingEntity> out = new ArrayList<>();
        for (Entity e : p.getWorld().getNearbyEntities(p.getLocation(), radius, radius, radius)) {
            if (!(e instanceof LivingEntity le) || e instanceof Player || e instanceof ArmorStand) continue;
            if (e.getPersistentDataContainer().has(kOwner, PersistentDataType.STRING)) continue;
            if (!(e instanceof Enemy)) continue;
            out.add(le);
        }
        out.sort(Comparator.comparingDouble(e -> e.getLocation().distanceSquared(p.getLocation())));
        return out;
    }

    /** 鹦鹉被动只需要知道有没有敌人，不用排序 */
    private boolean hasNearbyHostile(Player p, double radius) {
        for (Entity e : p.getWorld().getNearbyEntities(p.getLocation(), radius, radius, radius)) {
            if (!(e instanceof LivingEntity) || e instanceof Player || e instanceof ArmorStand) continue;
            if (e.getPersistentDataContainer().has(kOwner, PersistentDataType.STRING)) continue;
            if (e instanceof Enemy) return true;
        }
        return false;
    }

    Result useSkill(Player p) {
        if (!enabled()) return new Result("精灵功能未开启", false);
        Species sp = activeSpecies(p);
        if (sp == null) return new Result("先召唤一只精灵", false);
        Entity companion = companion(p);
        if (companion == null) return new Result("精灵正在赶来，稍等一下", false);
        long now = System.currentTimeMillis();
        Long ready = skillReady.get(p.getUniqueId());
        if (ready != null && ready > now) {
            long left = (ready - now + 999) / 1000;
            p.sendActionBar(Component.text("精灵技能冷却中，还剩 " + left + " 秒", NamedTextColor.GRAY));
            return new Result("精灵技能冷却中，还剩 " + left + " 秒", false);
        }
        int tier = tier(p);
        int i = tier - 1;
        int ticks = sp.duration[i] * 20;
        switch (sp) {
            case CAT -> {
                p.addPotionEffect(new PotionEffect(PotionEffectType.SPEED, ticks, 1, true, true));
                p.addPotionEffect(new PotionEffect(PotionEffectType.SLOW_FALLING, ticks, 0, true, true));
                p.getWorld().spawnParticle(Particle.CLOUD, p.getLocation().add(0, 0.5, 0), 12, 0.4, 0.25, 0.4, 0.02);
            }
            case WOLF -> {
                List<LivingEntity> targets = nearbyHostiles(p, sp.radius[i]);
                if (targets.isEmpty()) return new Result("附近没有可威慑的怪物", false);
                for (int n = 0; n < Math.min(8, targets.size()); n++) {
                    LivingEntity le = targets.get(n);
                    le.addPotionEffect(new PotionEffect(PotionEffectType.SLOWNESS, ticks, 1, true, true));
                    le.getWorld().spawnParticle(Particle.CLOUD, le.getLocation().add(0, 1, 0), 8, 0.3, 0.3, 0.3, 0.01);
                }
            }
            case PARROT -> {
                List<LivingEntity> targets = nearbyHostiles(p, sp.radius[i]);
                if (targets.isEmpty()) return new Result("附近没有可标记的怪物", false);
                for (int n = 0; n < Math.min(12, targets.size()); n++) {
                    LivingEntity le = targets.get(n);
                    le.addPotionEffect(new PotionEffect(PotionEffectType.GLOWING, ticks, 0, true, true));
                }
                p.getWorld().spawnParticle(Particle.ENCHANT, p.getLocation().add(0, 1, 0), 16, 1, 0.8, 1, 0.2);
            }
            case AXOLOTL -> {
                p.addPotionEffect(new PotionEffect(PotionEffectType.ABSORPTION, ticks, tier - 1, true, true));
                p.addPotionEffect(new PotionEffect(PotionEffectType.WATER_BREATHING, ticks, 0, true, true));
                p.setFireTicks(0);
                p.getWorld().spawnParticle(Particle.BUBBLE, p.getLocation().add(0, 1, 0), 16, 0.5, 0.5, 0.5, 0.05);
            }
            case FOX -> {
                List<LivingEntity> targets = nearbyHostiles(p, sp.radius[i]);
                if (targets.isEmpty()) return new Result("附近没有可点燃的怪物", false);
                for (int n = 0; n < Math.min(8, targets.size()); n++) {
                    LivingEntity le = targets.get(n);
                    le.setFireTicks(Math.max(le.getFireTicks(), ticks));
                    le.addPotionEffect(new PotionEffect(PotionEffectType.GLOWING, ticks, 0, true, true));
                    le.getWorld().spawnParticle(Particle.FLAME, le.getLocation().add(0, 1, 0), 10, 0.3, 0.3, 0.3, 0.01);
                }
            }
            case RABBIT -> {
                p.addPotionEffect(new PotionEffect(PotionEffectType.JUMP_BOOST, ticks, tier, true, true));
                p.addPotionEffect(new PotionEffect(PotionEffectType.SPEED, ticks, 0, true, true));
                p.getWorld().spawnParticle(Particle.HAPPY_VILLAGER, p.getLocation().add(0, 0.4, 0), 12, 0.4, 0.2, 0.4, 0);
            }
        }
        skillReady.put(p.getUniqueId(), now + sp.cooldown[i] * 1000L);
        p.playSound(p.getLocation(), Sound.ENTITY_EXPERIENCE_ORB_PICKUP, 0.8f, 1.4f);
        String text = sp.name + " · " + sp.skillName + "（" + tier + " 阶）";
        p.sendActionBar(Component.text(text, sp.color));
        return new Result(text, true);
    }

    // ---------- 被动和跟随 ----------
    private void applyPassives(Player p, Species sp, boolean on) {
        if (!on) {
            clearPassives(p);
            return;
        }
        if (sp == Species.CAT) {
            passiveOn.add(p.getUniqueId());
            AttributeInstance ai = p.getAttribute(Attribute.MOVEMENT_SPEED);
            if (ai != null) {
                AttributeModifier old = ai.getModifier(kSpeed);
                if (old == null || Math.abs(old.getAmount() - catSpeed) > 1e-9) {
                    if (old != null) ai.removeModifier(kSpeed);
                    ai.addModifier(new AttributeModifier(kSpeed, catSpeed, AttributeModifier.Operation.ADD_SCALAR));
                }
            }
        } else if (sp == Species.RABBIT) {
            passiveOn.add(p.getUniqueId());
            p.addPotionEffect(new PotionEffect(PotionEffectType.JUMP_BOOST, 80, 0, true, false, false));
        } else if (sp == Species.AXOLOTL) {
            if (p.isInWater() || p.getEyeLocation().getBlock().isLiquid()) p.setRemainingAir(p.getMaximumAir());
        }
    }

    private void clearPassives(Player p) {
        if (!passiveOn.remove(p.getUniqueId())) return;
        AttributeInstance ai = p.getAttribute(Attribute.MOVEMENT_SPEED);
        if (ai != null) ai.removeModifier(kSpeed);
        PotionEffect eff = p.getPotionEffect(PotionEffectType.JUMP_BOOST);
        if (eff != null && eff.getAmplifier() == 0 && eff.getDuration() <= 100) p.removePotionEffect(PotionEffectType.JUMP_BOOST);
    }

    private void follow(Player p, Entity en, Species sp) {
        Location target = p.getLocation();
        Location cur = en.getLocation();
        if (cur.getWorld() != target.getWorld() || cur.distanceSquared(target) > 144) {
            en.teleport(near(p));
            return;
        }
        if (cur.distanceSquared(target) > 9) {
            Vector v = target.toVector().subtract(cur.toVector());
            v.setY(0);
            if (v.lengthSquared() > 0.01) {
                v.normalize().multiply(0.24 * sp.followSpeed);
                double y = en.isOnGround() ? 0.18 : Math.min(0.05, en.getVelocity().getY());
                v.setY(y);
                en.setVelocity(v);
                en.setRotation((float) Math.toDegrees(Math.atan2(-v.getX(), v.getZ())), 0);
            }
        }
        if (en instanceof Mob m) m.setTarget(null);
    }

    private void passiveTick(Player p, Species sp, boolean summoned) {
        if (!summoned) {
            clearPassives(p);
            return;
        }
        if (sp == Species.CAT || sp == Species.RABBIT || sp == Species.AXOLOTL) applyPassives(p, sp, true);
        if (sp == Species.PARROT) {
            long now = System.currentTimeMillis();
            UUID id = p.getUniqueId();
            Long last = lastWarn.get(id);
            if (last != null && now - last < 4000) return;
            double radius = plugin.getConfig().getDouble("spirit.parrot-warn-radius", 12);
            if (hasNearbyHostile(p, radius)) {
                lastWarn.put(id, now);
                p.sendActionBar(Component.text("鹦鹉：附近有危险！", NamedTextColor.YELLOW));
                p.playSound(p.getLocation(), Sound.BLOCK_NOTE_BLOCK_PLING, 0.5f, 1.6f);
            }
        }
    }

    /** 主任务：每 10 tick 跑一次，更新跟随与被动 */
    void tick() {
        boolean on = enabled();
        for (Player p : Bukkit.getOnlinePlayers()) {
            if (!on) { // 精灵功能关闭：已经召唤的伙伴和被动一起清掉
                removeCompanionEntity(p);
                continue;
            }
            Species sp = activeSpecies(p);
            if (sp == null) {
                clearPassives(p);
                continue;
            }
            Entity en = companion(p);
            if (en == null && !p.isDead() && p.isOnline()) en = spawnCompanion(p, sp);
            if (en != null) follow(p, en, sp);
            passiveTick(p, sp, en != null);
        }
    }

    void onSync() {
        for (Player p : Bukkit.getOnlinePlayers()) {
            int t = tier(p);
            Integer before = lastTier.put(p.getUniqueId(), t);
            if (before != null && t > before && !bound(p).isEmpty()) {
                JiangHu.msg(p, "&d精灵共鸣提升：已解锁 " + t + " 阶技能效果（" + (t == 2 ? "累计专注 10 小时" : "累计专注 55 小时") + "）");
                p.playSound(p.getLocation(), Sound.UI_TOAST_CHALLENGE_COMPLETE, 0.7f, 1.4f);
            }
        }
    }

    void quit(Player p) {
        removeCompanionEntity(p);
        activeCache.remove(p.getUniqueId());
        passiveOn.remove(p.getUniqueId());
        skillReady.remove(p.getUniqueId());
        lastWarn.remove(p.getUniqueId());
        lastTier.remove(p.getUniqueId());
    }

    void shutdown() {
        for (Player p : Bukkit.getOnlinePlayers()) {
            removeCompanionEntity(p);
        }
        companions.clear();
        save();
    }

    // ---------- 事件 ----------
    @EventHandler
    public void onJoin(PlayerJoinEvent e) {
        Player p = e.getPlayer();
        passiveOn.add(p.getUniqueId()); // 进服先清一次，去掉上次异常退出可能留下的被动
        lastTier.put(p.getUniqueId(), tier(p));
        Bukkit.getScheduler().runTaskLater(plugin, () -> {
            if (!p.isOnline()) return;
            if (!enabled()) {
                removeCompanionEntity(p);
                return;
            }
            Species sp = activeSpecies(p);
            if (sp != null && companion(p) == null) {
                spawnCompanion(p, sp);
                applyPassives(p, sp, true);
            }
        }, 20L);
    }

    @EventHandler
    public void onQuit(PlayerQuitEvent e) {
        quit(e.getPlayer());
    }

    @EventHandler
    public void onRespawn(PlayerRespawnEvent e) {
        Player p = e.getPlayer();
        Bukkit.getScheduler().runTaskLater(plugin, () -> {
            if (!p.isOnline()) return;
            if (!enabled()) {
                removeCompanionEntity(p);
                return;
            }
            Species sp = activeSpecies(p);
            if (sp != null) {
                removeCompanionEntity(p);
                spawnCompanion(p, sp);
                applyPassives(p, sp, true);
            }
        }, 10L);
    }

    @EventHandler
    public void onChangedWorld(PlayerChangedWorldEvent e) {
        Player p = e.getPlayer();
        Bukkit.getScheduler().runTaskLater(plugin, () -> {
            if (!p.isOnline()) return;
            if (!enabled()) {
                removeCompanionEntity(p);
                return;
            }
            Entity en = companion(p);
            if (en != null) en.teleport(near(p));
        }, 2L);
    }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onTarget(EntityTargetLivingEntityEvent e) {
        if (companions.isEmpty()) return;
        if (e.getTarget() != null && e.getTarget().getPersistentDataContainer().has(kOwner, PersistentDataType.STRING)) e.setCancelled(true);
    }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onSpiritDamage(EntityDamageEvent e) {
        Entity en = e.getEntity();
        if (!companions.isEmpty() && en.getPersistentDataContainer().has(kOwner, PersistentDataType.STRING)) {
            e.setCancelled(true); // 精灵不会被打死，也不会被推下岩浆
            return;
        }
        if (!(en instanceof Player p)) return;
        if (e.getCause() == EntityDamageEvent.DamageCause.FALL) {
            Species sp = activeSpecies(p);
            if (sp == Species.FOX && companion(p) != null) {
                double reduce = plugin.getConfig().getDouble("spirit.fox-fall-reduce-percent", 25) / 100.0;
                e.setDamage(e.getDamage() * Math.max(0, 1 - reduce));
            }
        }
    }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onSpiritAssist(EntityDamageByEntityEvent e) {
        if (MoonItems.checking) return;
        Entity damager = e.getDamager();
        if (damager instanceof Projectile pr && pr.getShooter() instanceof Player) damager = (Entity) pr.getShooter();
        if (!(damager instanceof Player p)) return;
        if (activeSpecies(p) != Species.WOLF) return;
        if (!(e.getEntity() instanceof LivingEntity target) || target instanceof Player) return;
        if (target.getPersistentDataContainer().has(kOwner, PersistentDataType.STRING)) return;
        Entity en = companion(p);
        if (en == null || en.getWorld() != p.getWorld() || en.getLocation().distanceSquared(p.getLocation()) > 256) return;
        double bonus = plugin.getConfig().getDouble("spirit.wolf-assist-percent", 10) / 100.0;
        e.setDamage(e.getDamage() * (1 + Math.max(0, bonus)));
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void onSpiritDeath(EntityDeathEvent e) {
        if (companions.isEmpty()) return;
        if (e.getEntity().getPersistentDataContainer().has(kOwner, PersistentDataType.STRING)) {
            e.getDrops().clear();
            e.setDroppedExp(0);
            companions.values().removeIf(id -> id.equals(e.getEntity().getUniqueId()));
        }
    }

    // ---------- 命令 ----------
    void command(Player p, String[] args) {
        String sub = args.length > 0 ? args[0].toLowerCase(Locale.ROOT) : "";
        Result r;
        switch (sub) {
            case "", "menu", "菜单" -> {
                maybeStarter(p);
                plugin.openMenu(p, "spirit");
                return;
            }
            case "bind", "结契" -> r = bindFromHand(p);
            case "recall", "召回" -> r = recall(p);
            case "skill", "技能", "use" -> r = useSkill(p);
            case "summon", "召唤" -> {
                if (args.length > 1) r = summon(p, args[1]);
                else r = new Result("用法：/spirit summon <cat|wolf|parrot|axolotl|fox|rabbit>", false);
            }
            case "help" -> {
                JiangHu.msg(p, "&e/spirit &7打开精灵界面");
                JiangHu.msg(p, "&e/spirit bind &7结契手里抓宠球中的动物（消耗 1 个抓宠球）");
                JiangHu.msg(p, "&e/spirit summon <id> &7召唤精灵（cat/wolf/parrot/axolotl/fox/rabbit）");
                JiangHu.msg(p, "&e/spirit skill &7释放当前精灵的主动技能");
                JiangHu.msg(p, "&e/spirit recall &7召回精灵");
                return;
            }
            default -> r = new Result("用法：/spirit [bind|summon|skill|recall|help]", false);
        }
        if (r != null) JiangHu.msg(p, (r.ok() ? "&a" : "&e") + r.text());
    }

    List<String> tab(String[] args) {
        if (args.length <= 1) {
            String pfx = args.length == 0 ? "" : args[0].toLowerCase(Locale.ROOT);
            return List.of("menu", "bind", "summon", "skill", "recall", "help").stream().filter(s -> s.startsWith(pfx)).toList();
        }
        if (args.length == 2 && args[0].equalsIgnoreCase("summon")) {
            String pfx = args[1].toLowerCase(Locale.ROOT);
            return List.of(Species.values()).stream().map(s -> s.id).filter(s -> s.startsWith(pfx)).toList();
        }
        return List.of();
    }
}
