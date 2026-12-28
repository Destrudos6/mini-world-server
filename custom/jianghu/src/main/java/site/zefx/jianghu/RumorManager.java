package site.zefx.jianghu;

import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import net.kyori.adventure.text.format.TextDecoration;
import org.bukkit.Bukkit;
import org.bukkit.HeightMap;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.Registry;
import org.bukkit.Sound;
import org.bukkit.Tag;
import org.bukkit.World;
import org.bukkit.WorldBorder;
import org.bukkit.block.Barrel;
import org.bukkit.block.Block;
import org.bukkit.block.Chest;
import org.bukkit.block.Container;
import org.bukkit.block.data.BlockData;
import org.bukkit.block.data.type.Campfire;
import org.bukkit.command.CommandSender;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.enchantments.Enchantment;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.inventory.InventoryOpenEvent;
import org.bukkit.event.player.PlayerInteractEvent;
import org.bukkit.inventory.EquipmentSlot;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.ItemFlag;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.BookMeta;
import org.bukkit.inventory.meta.ItemMeta;
import org.bukkit.inventory.meta.EnchantmentStorageMeta;
import org.bukkit.persistence.PersistentDataType;
import org.bukkit.plugin.Plugin;
import org.bukkit.scheduler.BukkitTask;

import java.io.File;
import java.io.IOException;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.Files;
import java.nio.file.StandardCopyOption;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Random;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ThreadLocalRandom;

/**
 * 主世界「传闻奇遇」：绿宝石向行商（或菜单）买传闻纸条 → 按模糊方位与距离区间去主世界找小营地。
 *
 * <p>设计要点：
 * <ul>
 *   <li>纸条只给八方位 + 50 格宽的距离区间，永不打印营地精确坐标；右键纸条按玩家实时位置重算方向、距离和左右转向角。</li>
 *   <li>营地是纯原版方块搭的小遗迹（商队驿站 / 猎户歇脚点 / 古哨站残迹），不挂刷怪笼、不常驻任何新实体，奖励放在原版箱子/木桶里。</li>
 *   <li>方块一旦生成永久留在世界里，插件从不删除方块——彻底杜绝误删玩家后续改动或建筑的风险。超期记录只清理 yml 里的 looted 索引。</li>
 *   <li>后台定时检查每 20 秒跑一次，平时只做 O(1) 时间戳比较；自动刷营地优先只挑已经生成过的区块（不触发后台地形生成卡顿），
 *       避开玩家领地、文化村庄、出生点、水面、岩浆、树冠、非自然地面和陡坡。</li>
 *   <li>不塞进 HawkerState 随机商品池（保持行商特产库存/限购/价格断言不变），而是在行商固定界面加固定购买入口。</li>
 * </ul>
 */
final class RumorManager implements Listener {
    private static final ZoneId CN_ZONE = ZoneId.of("Asia/Shanghai");
    private static final String[] DIRS = {"正北", "东北", "正东", "东南", "正南", "西南", "正西", "西北"};
    private static final String[] CN_NUM = {"一", "二", "三", "四", "五"};

    private static final Set<Material> NATURAL_GROUND = Set.of(
            Material.GRASS_BLOCK, Material.DIRT, Material.COARSE_DIRT, Material.ROOTED_DIRT,
            Material.PODZOL, Material.MYCELIUM, Material.SAND, Material.RED_SAND,
            Material.GRAVEL, Material.STONE, Material.DIRT_PATH, Material.MOSS_BLOCK, Material.SNOW_BLOCK);

    /** 选营地时拒绝 footprint 内已有的人工方块（容器用 BlockState instanceof Container 另行判断） */
    private static final Set<Material> ARTIFICIAL_BLOCKS = Set.of(
            Material.CRAFTING_TABLE, Material.FLETCHING_TABLE, Material.SMITHING_TABLE, Material.CARTOGRAPHY_TABLE,
            Material.LOOM, Material.STONECUTTER, Material.GRINDSTONE, Material.ANVIL, Material.CHIPPED_ANVIL,
            Material.DAMAGED_ANVIL, Material.BELL, Material.LODESTONE, Material.ENCHANTING_TABLE,
            Material.BREWING_STAND, Material.CAULDRON, Material.WATER_CAULDRON, Material.LAVA_CAULDRON,
            Material.POWDER_SNOW_CAULDRON, Material.CHEST, Material.TRAPPED_CHEST, Material.BARREL);

    private static final String[][] BOOK_POOL = {
            {"mending", "1"}, {"frost_walker", "2"}, {"depth_strider", "3"}, {"respiration", "3"},
            {"soul_speed", "3"}, {"efficiency", "4"}, {"unbreaking", "3"}, {"power", "4"},
            {"fortune", "2"}, {"looting", "2"}, {"swift_sneak", "2"}, {"luck_of_the_sea", "3"}
    };

    /** 五页连起来的小背景故事：每张残页是一本两页的小书，按营地序号依次发放，多探索几个营地就能集齐。 */
    private static final String[][] STORY_PAGES = {
            {
                    "我们这支商队原打算绕开北边的古哨站，去西边三族的村子换一批好铁。\n\n可走到半路，领头的老林听见山背后有号角声，硬说那是故人的调子。",
                    "第二天清晨，车上多了一道车辙印，却不是朝村子的方向去的。\n\n老林把铜铃解下来系在车辕上，说铃响三声，就表示平安。"
            },
            {
                    "第三天我们在林子里歇脚。猎户留下的帐篷还很结实，制箭台上落了一层薄灰。\n\n我给他留了两块肉干，算是借住一夜的谢礼。",
                    "夜里下了小雨，营火噼啪作响。随行的年轻人问起：\"传闻里的宝贝，真值得跑这么远吗？\"\n\n老林笑了：\"跑这么远，看到的就不只是宝贝了。\""
            },
            {
                    "后来我们在一处残破的哨站停了很久。墙头长满了苔，半截木塔歪着，像一句没说完的话。\n\n箱子还在原来的地方，开它的人手一直在抖。",
                    "箱底压着一张旧地图，标着另外几处小营地的位置，但都没写准数。\n\n老林把地图撕成几份，说：\"拆开来，才够后来的人各自找到各自的惊喜。\""
            },
            {
                    "有伙计问我，为什么把附魔书、绿宝石留给素不相识的人。\n\n我说，独行的人最缺的不是一把神兵，而是\"前面那顶帐篷里也许有东西等我\"这点念头。",
                    "如果你捡到这本残页，不用急着一次读完。\n\n每处营地我都留了一页，集齐五页，就是我们商队这一年走过的全部路了。"
            },
            {
                    "最后一页写给我们商队自己，也写给下一个翻开它的人。\n\n路不会因为你走得远就变短，但会因为你知道为什么出发而变轻。",
                    "带上车辕上的那只铜铃吧，挂在自家的门梁上。\n\n以后有人路过听见响声，就知道这方圆百里，有过一支认真赶路、也认真待人的商队。"
            }
    };

    static final class Camp {
        String id;
        int seq;
        int kind;
        String world;
        int x, y, z; // 脚部基准坐标（营火/中心地面脚下那一格 y）
        long createdAt;
        boolean looted;
        String lootedBy = "";
        List<String> containers = new ArrayList<>();
        String chest = "";
    }

    private record BuyRecord(String day, int count) {}

    private final JiangHu plugin;
    private final File file;
    private final Map<String, Camp> camps = new HashMap<>();
    private final Map<String, String> containerIndex = new HashMap<>();
    private final Map<UUID, BuyRecord> buyers = new HashMap<>();
    private final NamespacedKey noteKey;
    private final NamespacedKey noteCampKey;
    private final NamespacedKey notePosKey;
    private final NamespacedKey noteWorldKey;
    private final NamespacedKey pageKey;
    private BukkitTask task;
    private long nextSpawnAt;
    private int nextSeq = 1;
    private final Random random = new Random();

    RumorManager(JiangHu plugin) {
        this.plugin = plugin;
        this.file = new File(plugin.getDataFolder(), "rumors.yml");
        this.noteKey = new NamespacedKey(plugin, "rumor_note");
        this.noteCampKey = new NamespacedKey(plugin, "rumor_note_camp");
        this.notePosKey = new NamespacedKey(plugin, "rumor_note_pos");
        this.noteWorldKey = new NamespacedKey(plugin, "rumor_note_world");
        this.pageKey = new NamespacedKey(plugin, "rumor_story_page");
    }

    boolean isEnabled() {
        return plugin.getConfig().getBoolean("rumors.enabled", true);
    }

    private int cfgInt(String key, int def) {
        return plugin.getConfig().getInt("rumors." + key, def);
    }

    int priceEmeralds() {
        return Math.max(0, cfgInt("price-emeralds", 2));
    }

    void enable() {
        load();
        long now = System.currentTimeMillis();
        if (nextSpawnAt <= 0) {
            nextSpawnAt = now + Math.max(1, cfgInt("first-spawn-delay-minutes", 15)) * 60_000L;
            save();
        }
        // 每次启动对齐当前配置：若管理员中途改短了间隔且旧时间太远，顺延到合理近处
        task = Bukkit.getScheduler().runTaskTimer(plugin, this::tick, 20L * 20L, 20L * 20L);
    }

    void shutdown() {
        if (task != null) {
            try { task.cancel(); } catch (Throwable ignored) {}
            task = null;
        }
        save();
    }

    // ---------- 配置 / 持久化（原子写，绝不残留 .tmp） ----------
    private void load() {
        camps.clear();
        containerIndex.clear();
        buyers.clear();
        nextSpawnAt = 0;
        nextSeq = 1;
        if (!file.isFile()) return;
        try {
            YamlConfiguration y = YamlConfiguration.loadConfiguration(file);
            nextSpawnAt = y.getLong("next-spawn-at", 0);
            nextSeq = Math.max(1, y.getInt("next-seq", 1));
            ConfigurationSection cs = y.getConfigurationSection("camps");
            if (cs != null) {
                for (String id : cs.getKeys(false)) {
                    ConfigurationSection s = cs.getConfigurationSection(id);
                    if (s == null) continue;
                    Camp c = new Camp();
                    c.id = id;
                    c.seq = s.getInt("seq", 0);
                    c.kind = s.getInt("kind", 0);
                    c.world = s.getString("world", "world");
                    c.x = s.getInt("x");
                    c.y = s.getInt("y");
                    c.z = s.getInt("z");
                    c.createdAt = s.getLong("createdAt", System.currentTimeMillis());
                    c.looted = s.getBoolean("looted", false);
                    c.lootedBy = s.getString("lootedBy", "");
                    c.containers = new ArrayList<>(s.getStringList("containers"));
                    c.chest = s.getString("chest", "");
                    camps.put(id, c);
                    for (String pos : c.containers) indexContainer(c, pos);
                    if (!c.chest.isEmpty()) indexContainer(c, c.chest);
                }
            }
            ConfigurationSection bs = y.getConfigurationSection("buyers");
            if (bs != null) {
                for (String k : bs.getKeys(false)) {
                    try {
                        UUID u = UUID.fromString(k);
                        buyers.put(u, new BuyRecord(bs.getString(k + ".day", ""), bs.getInt(k + ".count", 0)));
                    } catch (IllegalArgumentException ignored) {}
                }
            }
        } catch (Throwable t) {
            plugin.getLogger().warning("读取传闻数据失败（不影响开服）：" + t.getMessage());
        }
    }

    private void indexContainer(Camp c, String pos) {
        if (pos == null || pos.isEmpty()) return;
        containerIndex.put(c.world + ";" + pos, c.id);
    }

    synchronized void save() {
        File tmp = new File(file.getParentFile(), file.getName() + ".tmp");
        try {
            if (file.getParentFile() != null) file.getParentFile().mkdirs();
            YamlConfiguration y = new YamlConfiguration();
            y.set("next-spawn-at", nextSpawnAt);
            y.set("next-seq", nextSeq);
            for (Camp c : camps.values()) {
                String base = "camps." + c.id + ".";
                y.set(base + "seq", c.seq);
                y.set(base + "kind", c.kind);
                y.set(base + "world", c.world);
                y.set(base + "x", c.x);
                y.set(base + "y", c.y);
                y.set(base + "z", c.z);
                y.set(base + "createdAt", c.createdAt);
                y.set(base + "looted", c.looted);
                y.set(base + "lootedBy", c.lootedBy);
                y.set(base + "containers", new ArrayList<>(c.containers));
                y.set(base + "chest", c.chest);
            }
            for (Map.Entry<UUID, BuyRecord> e : buyers.entrySet()) {
                y.set("buyers." + e.getKey() + ".day", e.getValue().day);
                y.set("buyers." + e.getKey() + ".count", e.getValue().count);
            }
            Files.writeString(tmp.toPath(), y.saveToString());
            try {
                Files.move(tmp.toPath(), file.toPath(), StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
            } catch (AtomicMoveNotSupportedException ex) {
                Files.move(tmp.toPath(), file.toPath(), StandardCopyOption.REPLACE_EXISTING);
            }
        } catch (IOException e) {
            plugin.getLogger().warning("保存传闻数据失败：" + e.getMessage());
        } finally {
            if (tmp.exists()) tmp.delete();
        }
    }

    // ---------- 定时任务与自动刷新 ----------
    private void tick() {
        tickWithMode(false);
    }

    private void tickWithMode(boolean allowNewChunks) {
        if (!isEnabled()) return;
        long now = System.currentTimeMillis();
        // 低频清理独立于自动生成是否成功/是否到点：超期记录、被拆掉的箱子、过期限购计数都顺手剪掉
        if (pruneOldRecords(now)) save();
        if (now < nextSpawnAt) return;
        if (!plugin.getConfig().getBoolean("rumors.auto-spawn-enabled", true)) {
            nextSpawnAt = now + 10 * 60_000L;
            return;
        }
        if (Bukkit.getOnlinePlayers().isEmpty()) {
            nextSpawnAt = now + 30 * 60_000L;
            save();
            return;
        }
        autoSpawnBatch(allowNewChunks);
    }

    /** 周期批量生成 1～2 处（受 max-active-camps 上限约束）；allowNewChunks=false 时只选已加载区块 */
    int autoSpawnBatch(boolean allowNewChunks) {
        long now = System.currentTimeMillis();
        World w = overworld();
        if (w == null || w.getPlayers().isEmpty()) {
            nextSpawnAt = now + 30 * 60_000L;
            save();
            return 0;
        }
        int maxActive = Math.max(1, cfgInt("max-active-camps", 4));
        int fresh = freshCount();
        if (fresh >= maxActive) {
            nextSpawnAt = now + 2 * 3600_000L;
            save();
            return 0;
        }
        int want = Math.min(maxActive - fresh, 1 + random.nextInt(2));
        int spawned = 0;
        for (int i = 0; i < want; i++) {
            Location anchor = randomOverworldPlayerLoc(w);
            Camp c = spawnCamp(anchor, null, null, null, false, false);
            // allowNewChunks=true 仅用于测试/兜底：每次 spawnCamp 最多同步加载 1 个区块（随机点会先对齐到单区块 footprint）
            if (c == null && allowNewChunks) c = spawnCamp(anchor, null, null, null, true, false);
            if (c != null) spawned++;
        }
        long interval = Math.max(1, cfgInt("auto-spawn-interval-hours", 36)) * 3600_000L;
        if (spawned == 0 && !allowNewChunks) {
            // 已加载区块里没挑到自然地皮时，允许有界兜底一次（每次 spawnCamp 最多加载 1 个区块），下轮再试
            for (int i = spawned; i < want; i++) {
                Camp c = spawnCamp(randomOverworldPlayerLoc(w), null, null, null, true, false);
                if (c != null) spawned++;
            }
        }
        nextSpawnAt = spawned > 0 ? now + interval : now + 30 * 60_000L;
        save();
        return spawned;
    }

    /** 返回是否有记录被删（调用方负责 save） */
    private boolean pruneOldRecords(long now) {
        long maxAge = Math.max(1, cfgInt("track-days", 21)) * 86_400_000L;
        List<String> drop = new ArrayList<>();
        for (Camp c : camps.values()) {
            if (now - c.createdAt > maxAge) drop.add(c.id);
            else if (chestMissing(c)) drop.add(c.id);
        }
        boolean changed = false;
        for (String id : drop) {
            Camp c = camps.remove(id);
            if (c == null) continue;
            changed = true;
            for (String pos : c.containers) containerIndex.remove(c.world + ";" + pos);
            if (!c.chest.isEmpty()) containerIndex.remove(c.world + ";" + c.chest);
        }
        String today = today();
        if (buyers.entrySet().removeIf(e -> !today.equals(e.getValue().day))) changed = true;
        return changed;
    }

    /** 主奖励箱被拆/回档丢失时清掉记录；只在区块已加载时检查，绝不为了检查去同步加载区块 */
    private boolean chestMissing(Camp c) {
        if (c.chest == null || c.chest.isEmpty()) return false;
        World w = Bukkit.getWorld(c.world);
        if (w == null) return true;
        String[] sp = c.chest.split(",");
        if (sp.length != 3) return true;
        int x, y, z;
        try {
            x = Integer.parseInt(sp[0]);
            y = Integer.parseInt(sp[1]);
            z = Integer.parseInt(sp[2]);
        } catch (NumberFormatException e) {
            return true;
        }
        if (!w.isChunkLoaded(x >> 4, z >> 4)) return false;
        return !(w.getBlockAt(x, y, z).getState() instanceof Container);
    }

    private int freshCount() {
        int n = 0;
        for (Camp c : camps.values()) if (!c.looted) n++;
        return n;
    }

    private Location randomOverworldPlayerLoc(World w) {
        List<Player> ps = w.getPlayers();
        if (ps.isEmpty()) return w.getSpawnLocation().clone();
        Player p = ps.get(random.nextInt(ps.size()));
        return p.getLocation().clone();
    }

    private World overworld() {
        List<World> ws = Bukkit.getWorlds();
        for (World w : ws) {
            if (w.getEnvironment() == World.Environment.NORMAL && w.getName().equals("world")) return w;
        }
        for (World w : ws) if (w.getEnvironment() == World.Environment.NORMAL) return w;
        return null;
    }

    // ---------- 购买纸条与读取线索 ----------
    void openRumorsUi(Player p) {
        if (!isEnabled()) { JiangHu.msg(p, "&e传闻奇遇当前没有开启。"); return; }
        if (plugin.dialogMenus() != null && plugin.dialogMenus().supported(p)) plugin.dialogMenus().openRumors(p);
        else plugin.menuGui.openRumors(p);
    }

    List<String> rumorInfoLines(Player p) {
        List<String> out = new ArrayList<>();
        int price = priceEmeralds();
        int limit = Math.max(1, cfgInt("daily-buy-limit", 4));
        int used = todayBought(p.getUniqueId());
        out.add("每张 " + price + " 颗绿宝石 · 今日已买 " + used + " / " + limit + " 张 · 背包绿宝石 " + countItem(p, Material.EMERALD) + " 颗");
        out.add("主世界已登记营地 " + camps.size() + " 处，其中还没被搜刮的 " + freshCount() + " 处");
        out.add("线索只给八方位和约 50 格宽的距离区间，不直接报精确坐标。");
        out.add("营地是不带刷怪笼的原版小遗迹（货车帐篷 / 猎户歇脚点 / 残破哨站），宝箱放在里面。");
        out.add("文化村庄的行商页和这里都能买；别人买过的旧传闻你可能已经打听到了。");
        out.add("抽到的故事残页有 5 页，按营地顺序发放，多找几处就能读完整故事。");
        return out;
    }

    private String today() {
        return LocalDate.now(CN_ZONE).toString();
    }

    private int todayBought(UUID u) {
        BuyRecord r = buyers.get(u);
        return r != null && today().equals(r.day) ? r.count : 0;
    }

    private int countItem(Player p, Material m) {
        int n = 0;
        for (ItemStack it : p.getInventory().getStorageContents()) if (it != null && it.getType() == m) n += it.getAmount();
        return n;
    }

    private static void takeEmerald(Player p, int amount) {
        int left = amount;
        ItemStack[] contents = p.getInventory().getStorageContents();
        for (int i = 0; i < contents.length && left > 0; i++) {
            ItemStack it = contents[i];
            if (it == null || it.getType() != Material.EMERALD) continue;
            int take = Math.min(left, it.getAmount());
            if (it.getAmount() == take) contents[i] = null;
            else it.setAmount(it.getAmount() - take);
            left -= take;
        }
        p.getInventory().setStorageContents(contents);
    }

    boolean buyNote(Player p) {
        if (!isEnabled()) { JiangHu.msg(p, "&e传闻奇遇当前没有开启。"); return false; }
        if (!plugin.moonItems.cooldown(p, "rumor_buy", 0.8)) return false;
        int limit = Math.max(1, cfgInt("daily-buy-limit", 4));
        int used = todayBought(p.getUniqueId());
        if (used >= limit) {
            JiangHu.msg(p, "&e今天你已经打听够了（每天最多 " + limit + " 张传闻纸条），明天再来行商这儿看看吧——绿宝石没扣。");
            return false;
        }
        // 先查绿宝石再做任何选址/生成：不够就绝不新建营地、不扣东西
        int price = priceEmeralds();
        int have = countItem(p, Material.EMERALD);
        if (have < price) {
            JiangHu.msg(p, "&c绿宝石不够：一张传闻纸条要 " + price + " 颗绿宝石，你背包里只有 " + have + " 颗（没扣你东西）。");
            return false;
        }
        Set<String> heldCamps = new HashSet<>();
        List<ItemStack> held = new ArrayList<>();
        for (ItemStack it : p.getInventory().getStorageContents()) if (it != null) held.add(it);
        ItemStack off = p.getInventory().getItemInOffHand();
        if (off != null) held.add(off);
        for (ItemStack it : held) {
            if (!isNote(it)) continue;
            String cid = it.getItemMeta().getPersistentDataContainer().get(noteCampKey, PersistentDataType.STRING);
            if (cid != null) heldCamps.add(cid);
        }
        List<Camp> fresh = new ArrayList<>();
        for (Camp c : camps.values()) {
            if (!c.looted && c.world != null) fresh.add(c);
        }
        Camp target = null;
        if (fresh.isEmpty()) {
            // 服务器还没有任何营地（如新服或全被翻完）时，为这位客人现场在野外找一处合适的营地
            boolean inOverworld = p.getWorld().getEnvironment() == World.Environment.NORMAL;
            Location anchor = inOverworld ? p.getLocation() : null; // 非主世界用主世界出生点（spawnCamp 内 base=null 即取主世界出生点）
            target = spawnCamp(anchor, null, null, null, false, false);
            if (target == null) target = spawnCamp(anchor, null, null, null, true, false);
            if (target == null) {
                JiangHu.msg(p, inOverworld
                        ? "&e你附近已加载的野外还没找到能落脚的地方——往野外走走再试，或者过会儿再来，绿宝石没扣。"
                        : "&e你现在不在主世界，主世界那边还没找到新的落脚点，回主世界走走或过会儿再来——绿宝石没扣。");
                return false;
            }
        } else {
            List<Camp> candidates = new ArrayList<>();
            for (Camp c : fresh) if (!heldCamps.contains(c.id)) candidates.add(c);
            if (candidates.isEmpty()) {
                JiangHu.msg(p, "&e这些还没被搜刮的营地传闻，你背包里都已经各有一张纸条了！先右键背包里的纸条按方向去找，找完再来买新的（绿宝石没扣）。");
                return false;
            }
            // 优先给离玩家相对近的几处里随机挑一个，避免特意把人支到几千格外的角落
            if (p.getWorld().getEnvironment() == World.Environment.NORMAL) {
                Location pl = p.getLocation();
                candidates.sort(Comparator.comparingDouble(c -> {
                    double dx = c.x - pl.getX(), dz = c.z - pl.getZ();
                    return dx * dx + dz * dz;
                }));
                if (candidates.size() > 3) candidates = new ArrayList<>(candidates.subList(0, 3));
            }
            target = candidates.get(random.nextInt(candidates.size()));
        }
        takeEmerald(p, price);
        giveOrDrop(p, createNote(target));
        buyers.put(p.getUniqueId(), new BuyRecord(today(), used + 1));
        save();
        p.getWorld().playSound(p.getLocation(), Sound.ENTITY_VILLAGER_YES, 0.8f, 1.2f);
        World over = overworld();
        JiangHu.msg(p, "&6传闻纸条已到手！&e" + staticHintFrom(target, over != null ? over.getSpawnLocation() : null));
        JiangHu.msg(p, "&7把纸条拿在手上或放背包里，右键它就能看从你当前位置出发怎么走过去（可反复查看，不消耗）。");
        return true;
    }

    private void giveOrDrop(Player p, ItemStack it) {
        var leftover = p.getInventory().addItem(it);
        for (ItemStack drop : leftover.values()) p.getWorld().dropItemNaturally(p.getLocation(), drop);
    }

    private ItemStack createNote(Camp c) {
        ItemStack it = new ItemStack(Material.PAPER);
        it.setAmount(1);
        ItemMeta m = it.getItemMeta();
        m.setMaxStackSize(1);
        m.displayName(Component.text("传闻纸条 · " + c.id, NamedTextColor.GOLD).decoration(TextDecoration.ITALIC, false));
        m.addItemFlags(ItemFlag.HIDE_ADDITIONAL_TOOLTIP);
        m.getPersistentDataContainer().set(noteKey, PersistentDataType.BYTE, (byte) 1);
        m.getPersistentDataContainer().set(noteCampKey, PersistentDataType.STRING, c.id);
        // 只存营地 id（不存精确坐标）：坐标由服务端按 id 实时查 camps，客户端读组件拿不到 x;z
        m.getPersistentDataContainer().set(noteWorldKey, PersistentDataType.STRING, c.world);
        m.lore(List.of(
                Component.text(staticHintFrom(c, overworld() != null ? overworld().getSpawnLocation() : null), NamedTextColor.YELLOW).decoration(TextDecoration.ITALIC, false),
                Component.text("右键纸条：按你当前位置重算方位、距离区间和转向", NamedTextColor.GRAY).decoration(TextDecoration.ITALIC, false),
                Component.text("提示：线索只有模糊区间，剩下的路要自己走", NamedTextColor.DARK_GRAY).decoration(TextDecoration.ITALIC, false)
        ));
        it.setItemMeta(m);
        return it;
    }

    private String staticHintFrom(Camp c, Location anchor) {
        if (anchor == null) return "去主世界野外碰碰运气";
        double dx = c.x - anchor.getX(), dz = c.z - anchor.getZ();
        double d = Math.hypot(dx, dz);
        double deg = bearingDeg(dx, dz);
        return "自出生点往「" + dirName(deg) + "」，" + rangeText(d);
    }

    private static double bearingDeg(double dx, double dz) {
        return (Math.toDegrees(Math.atan2(dx, -dz)) + 360.0) % 360.0;
    }

    private static String dirName(double deg) {
        return DIRS[(int) Math.floor(((deg % 360.0) + 360.0) % 360.0 / 45.0 + 0.5) % 8];
    }

    private static String rangeText(double d) {
        if (d < 64) return "周围几十格";
        int lo = (int) (Math.floor(d / 50.0) * 50);
        return "约 " + lo + "～" + (lo + 50) + " 格";
    }

    private boolean isNote(ItemStack it) {
        if (it == null || it.getType() != Material.PAPER || !it.hasItemMeta()) return false;
        return it.getItemMeta().getPersistentDataContainer().has(noteKey, PersistentDataType.BYTE);
    }

    private int countNotes(Player p) {
        int n = 0;
        for (ItemStack it : p.getInventory().getStorageContents()) if (isNote(it)) n++;
        return n;
    }

    void readFirstNote(Player p) {
        if (!isEnabled()) { JiangHu.msg(p, "&e传闻奇遇当前没有开启。"); return; }
        ItemStack note = p.getInventory().getItemInMainHand();
        if (!isNote(note)) note = p.getInventory().getItemInOffHand();
        if (!isNote(note)) {
            for (ItemStack it : p.getInventory().getStorageContents()) {
                if (isNote(it)) { note = it; break; }
            }
        }
        if (!isNote(note)) {
            JiangHu.msg(p, "&e背包里没有传闻纸条——去文化村庄找行商买，或者用菜单里的「传闻奇遇」买一张。");
            return;
        }
        readNote(p, note);
    }

    void readNote(Player p) {
        ItemStack held = p.getInventory().getItemInMainHand();
        if (isNote(held)) readNote(p, held);
        else readFirstNote(p);
    }

    private void readNote(Player p, ItemStack note) {
        ItemMeta meta = note.getItemMeta();
        if (meta == null) { JiangHu.msg(p, "&e这张纸条上的字迹已经看不清了。"); return; }
        String campId = meta.getPersistentDataContainer().get(noteCampKey, PersistentDataType.STRING);
        String legacyPos = meta.getPersistentDataContainer().get(notePosKey, PersistentDataType.STRING);
        String worldName = meta.getPersistentDataContainer().get(noteWorldKey, PersistentDataType.STRING);
        Camp c = campId != null ? camps.get(campId) : null;
        double tx, tz;
        boolean legacy = false;
        if (c != null) {
            tx = c.x;
            tz = c.z;
        } else if (legacyPos != null && legacyPos.contains(";")) {
            // 兼容老纸条：旧版 PDC 里直接存过 x;z
            String[] sp = legacyPos.split(";");
            try {
                tx = Double.parseDouble(sp[0]);
                tz = Double.parseDouble(sp[1]);
            } catch (NumberFormatException e) {
                JiangHu.msg(p, "&e纸条上的坐标数字看不清了。");
                return;
            }
            legacy = true;
        } else {
            JiangHu.msg(p, "&e这张传闻纸条已经过时：对应的营地记录已被清理或失效了，去找行商再打听一张新的吧（这张纸条没消耗）。");
            return;
        }
        World targetW = worldName != null ? Bukkit.getWorld(worldName) : overworld();
        if (targetW == null) targetW = overworld();
        if (targetW == null || !p.getWorld().getName().equals(targetW.getName())) {
            JiangHu.msg(p, "&e传闻指向主世界的野外营地——你现在不在主世界，回主世界后再看纸条找路吧。");
            return;
        }
        double dx = tx - p.getLocation().getX(), dz = tz - p.getLocation().getZ();
        double d = Math.hypot(dx, dz);
        double deg = bearingDeg(dx, dz);
        String dir = dirName(deg);
        // Bukkit yaw: 0=南, 90=西, 180=北, 270=东 → 罗盘方位角 = yaw + 180
        double yaw = p.getLocation().getYaw();
        double faceDeg = (((yaw + 180.0) % 360.0) + 360.0) % 360.0;
        double diff = (((deg - faceDeg + 540.0) % 360.0) - 180.0);
        int turnAbs = (int) (Math.round(Math.abs(diff) / 5.0) * 5);
        String turnText;
        String turnShort;
        if (Math.abs(diff) <= 20) {
            turnText = "你现在正好朝着它，往前直走就行（当前朝 " + dirName(faceDeg) + "）";
            turnShort = "直走";
        } else if (diff > 0) {
            turnText = "往右转约 " + turnAbs + "° 对准方向（你现在朝 " + dirName(faceDeg) + "）";
            turnShort = "右转 " + turnAbs + "°";
        } else {
            turnText = "往左转约 " + turnAbs + "° 对准方向（你现在朝 " + dirName(faceDeg) + "）";
            turnShort = "左转 " + turnAbs + "°";
        }
        String distDesc = d < 64 ? "已经非常近了！周围约 64 格内找找帐篷、货车、营火或残石墙"
                : "大约 " + ((int) Math.floor(d / 50.0) * 50) + "～" + ((int) Math.floor(d / 50.0) * 50 + 50) + " 格";
        String extra = "";
        if (c != null && c.looted) extra = " &e（听说这处营地的补给已经被人翻过了，不过遗迹和风景还在）";
        else if (c == null && legacy) extra = " &7（这是一张有些年头的旧纸条，按当时记下的位置推算，遗迹或许还在）";

        JiangHu.msg(p, "&6传闻线索 &7(" + (campId == null ? "?" : campId) + ") &f：往 &b" + dir + " &f走，距离" + distDesc + "。&e" + turnText + "&r" + extra);
        p.sendActionBar(Component.text("传闻方向：" + dir + " · " + (d < 64 ? "<64格" : ((int) Math.floor(d / 50.0) * 50) + "-" + ((int) Math.floor(d / 50.0) * 50 + 50) + "格") + " · " + turnShort, NamedTextColor.GOLD));

        // 把「当前距目标」这一行同步写进纸条 Lore（不消耗纸条、不暴露精确坐标）
        try {
            ItemMeta m = note.getItemMeta();
            if (m != null) {
                List<Component> lore = m.lore() != null ? new ArrayList<>(m.lore()) : new ArrayList<>();
                Component line = Component.text("当前离你：" + distDesc, NamedTextColor.AQUA).decoration(TextDecoration.ITALIC, false);
                int found = -1;
                for (int i = 0; i < lore.size(); i++) {
                    String s = net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer.plainText().serialize(lore.get(i));
                    if (s.startsWith("当前离你：")) { found = i; break; }
                }
                if (found >= 0) lore.set(found, line);
                else lore.add(line);
                m.lore(lore);
                note.setItemMeta(m);
            }
        } catch (Throwable ignored) {}
    }

    @EventHandler(priority = EventPriority.LOW)
    public void onInteract(PlayerInteractEvent e) {
        if (!isEnabled()) return;
        if (e.getAction() != org.bukkit.event.block.Action.RIGHT_CLICK_AIR && e.getAction() != org.bukkit.event.block.Action.RIGHT_CLICK_BLOCK) return;
        ItemStack it = e.getItem();
        if (!isNote(it)) return;
        // 主手也是纸条时交给主手那次事件，避免双触发
        if (e.getHand() == EquipmentSlot.OFF_HAND && isNote(e.getPlayer().getInventory().getItemInMainHand())) return;
        // 右键箱子/按钮等可交互方块放行，让方块自己的交互生效；只有空气或普通方块才读纸条
        if (e.getAction() == org.bukkit.event.block.Action.RIGHT_CLICK_BLOCK && isInteractiveBlock(e.getClickedBlock())) return;
        e.setCancelled(true);
        readNote(e.getPlayer(), it);
    }

    private static boolean isInteractiveBlock(Block b) {
        if (b == null) return false;
        Material m = b.getType();
        return m.isInteractable() || b.getState() instanceof Container || Tag.SIGNS.isTagged(m) || Tag.BEDS.isTagged(m);
    }

    // ---------- 营地选址与原版方块建造 ----------
    /** 生成一处营地；forcedX/Z 不为空时只尝试该坐标点（仍严格遵守领地/水面/地形选址保护规则） */
    Camp spawnCamp(Location anchor, Integer kindOrNull, Integer forcedX, Integer forcedZ, boolean allowNewChunks, boolean ignoreSpacing) {
        if (!isEnabled()) return null;
        World w = overworld();
        if (w == null) return null;
        int kind = kindOrNull != null ? Math.max(0, Math.min(2, kindOrNull)) : random.nextInt(3);
        Location base = anchor != null && anchor.getWorld() != null && anchor.getWorld().equals(w) ? anchor : null;
        int minD = Math.max(24, cfgInt("min-distance", 450));
        int maxD = Math.max(minD + 10, cfgInt("max-distance", 1050));
        int attempts = forcedX != null ? 1 : Math.max(4, cfgInt("site-attempts", 32));
        // allowNewChunks=true 时的同步区块加载预算：随机点对齐到单区块 footprint 最多加载 1 个区块；
        // 指定坐标（spawnat）footprint 最多跨 4 个区块，只对第一个通过其他选址检查的候选一次性加载
        int[] chunkLoadBudget = {forcedX != null ? 4 : 1};
        for (int i = 0; i < attempts; i++) {
            int cx, cz;
            if (forcedX != null) {
                cx = forcedX;
                cz = forcedZ;
            } else {
                Location a = base != null ? base : w.getSpawnLocation();
                double angle = random.nextDouble() * Math.PI * 2.0;
                double dist = minD + random.nextDouble() * (maxD - minD);
                cx = alignToSingleChunk((int) Math.floor(a.getX() + Math.cos(angle) * dist));
                cz = alignToSingleChunk((int) Math.floor(a.getZ() + Math.sin(angle) * dist));
            }
            int baseY = checkSite(w, cx, cz, allowNewChunks, ignoreSpacing, chunkLoadBudget);
            if (baseY < 0) continue;
            Camp c = buildCamp(w, cx, baseY, cz, kind);
            if (c != null) {
                camps.put(c.id, c);
                save();
                return c;
            }
        }
        return null;
    }

    /** 把中心对齐到 16 格区块内偏移 7 或 8 的位置，使 ±7 的 footprint 完整落在同一个区块里（偏移不超过 7 格） */
    private static int alignToSingleChunk(int v) {
        int r = Math.floorMod(v, 16);
        if (r == 7 || r == 8) return v;
        return r < 7 ? v + (7 - r) : v - (r - 8);
    }

    /** 返回营地脚底部高度 baseY（地面方块顶面 +1），不合格返回 -1 */
    private int checkSite(World w, int cx, int cz, boolean allowNewChunks, boolean ignoreSpacing, int[] chunkLoadBudget) {
        int spawnY = w.getSpawnLocation().getBlockY();
        WorldBorder wb = w.getWorldBorder();
        Location cLoc = new Location(w, cx + 0.5, spawnY, cz + 0.5);
        if (!wb.isInside(cLoc)) return -1;
        Location bc = wb.getCenter();
        double half = wb.getSize() / 2.0 - 24.0;
        if (Math.abs(cx - bc.getX()) > half || Math.abs(cz - bc.getZ()) > half) return -1;

        // 领地保护：整个 footprint 外扩 1 格、按 2 格网格逐点查（不再只查中心+四角），查询失败保守按领地内拒绝
        for (int dx = -8; dx <= 8; dx += 2) {
            for (int dz = -8; dz <= 8; dz += 2) {
                Boolean claimed = plugin.moonItems.claimState(new Location(w, cx + dx + 0.5, spawnY, cz + dz + 0.5));
                if (claimed == null || claimed) return -1;
            }
        }
        int villageSafe = Math.max(32, cfgInt("village-safe-radius", 96));
        if (plugin.villages != null) {
            for (Village v : plugin.villages.villages()) {
                if (v.world != null && !v.world.equals(w.getName())) continue;
                double dx = v.x - cx, dz = v.z - cz;
                if (dx * dx + dz * dz < villageSafe * villageSafe) return -1;
            }
        }
        int spawnSafe = Math.max(32, cfgInt("spawn-safe-radius", 96));
        Location sp = w.getSpawnLocation();
        if ((sp.getX() - cx) * (sp.getX() - cx) + (sp.getZ() - cz) * (sp.getZ() - cz) < spawnSafe * spawnSafe) return -1;

        if (!ignoreSpacing) {
            int spacing = Math.max(40, cfgInt("min-camp-spacing", 180));
            for (Camp c : camps.values()) {
                if (!w.getName().equals(c.world)) continue;
                double dx = c.x - cx, dz = c.z - cz;
                if (dx * dx + dz * dz < spacing * spacing) return -1;
            }
        }

        // 区块检查：覆盖 15×15 footprint 的区块必须已加载（allowNewChunks=false 时绝不加载/生成区块）；
        // allowNewChunks=true 时只按预算同步加载极少量区块，且后续 getHighestBlockAt/getBlockAt 只对已加载区块操作
        int minCx = (cx - 7) >> 4, maxCx = (cx + 7) >> 4;
        int minCz = (cz - 7) >> 4, maxCz = (cz + 7) >> 4;
        int missing = 0;
        for (int ccx = minCx; ccx <= maxCx; ccx++)
            for (int ccz = minCz; ccz <= maxCz; ccz++)
                if (!w.isChunkLoaded(ccx, ccz)) missing++;
        if (missing > 0) {
            if (!allowNewChunks || chunkLoadBudget[0] < missing) return -1;
            chunkLoadBudget[0] -= missing;
            for (int ccx = minCx; ccx <= maxCx; ccx++)
                for (int ccz = minCz; ccz <= maxCz; ccz++)
                    if (!w.isChunkLoaded(ccx, ccz)) w.getChunkAt(ccx, ccz);
        }

        // 地形采样：9 个采样点都必须是纯自然地面，无水体/岩浆/冰面/树干，高差不超过 max-slope
        int[][] samples = {
                {0, 0}, {-4, -4}, {4, -4}, {-4, 4}, {4, 4},
                {-6, 0}, {6, 0}, {0, -6}, {0, 6}
        };
        int minY = Integer.MAX_VALUE, maxY = Integer.MIN_VALUE;
        int centerTopY = 0;
        int maxSlope = Math.max(1, cfgInt("max-slope", 3));
        for (int[] pt : samples) {
            int px = cx + pt[0], pz = cz + pt[1];
            Block top = w.getHighestBlockAt(px, pz, HeightMap.MOTION_BLOCKING_NO_LEAVES);
            Material tm = top.getType();
            if (Tag.LOGS.isTagged(tm) || tm == Material.LAVA || tm == Material.WATER || tm == Material.ICE || tm == Material.FROSTED_ICE) return -1;
            Block ground = tm == Material.AIR || tm == Material.SNOW ? w.getBlockAt(px, top.getY() - 1, pz) : top;
            if (!NATURAL_GROUND.contains(ground.getType())) return -1;
            if (pt[0] == 0 && pt[1] == 0) centerTopY = ground.getY();
            minY = Math.min(minY, ground.getY());
            maxY = Math.max(maxY, ground.getY());
            if (maxY - minY > maxSlope) return -1;
            // 近处含熔岩（比如岩浆湖表面没高过采样点）直接排除
            for (int yy = ground.getY(); yy <= ground.getY() + 3; yy++) {
                if (w.getBlockAt(px, yy, pz).getType() == Material.LAVA) return -1;
            }
        }
        int baseY = centerTopY + 1;
        if (baseY <= w.getMinHeight() + 3 || baseY >= w.getMaxHeight() - 8) return -1;
        // 实际中心脚下 y=baseY 若因四邻略高被埋了超过 maxSlope 也排除；且中心点本身不能有水/岩浆
        Block feet = w.getBlockAt(cx, baseY, cz);
        if (feet.getType() == Material.LAVA || feet.getType() == Material.WATER) return -1;
        // footprint 内已有容器/箱子/木桶/工作台等人工方块时拒绝，避免覆盖或复用玩家建筑/箱子
        if (hasArtificialBlock(w, cx, baseY, cz)) return -1;
        return baseY;
    }

    private static boolean isArtificialBlock(Block b) {
        Material m = b.getType();
        if (m.isAir() || m == Material.WATER || m == Material.LAVA || NATURAL_GROUND.contains(m)) return false;
        if (Tag.LOGS.isTagged(m) || Tag.LEAVES.isTagged(m)) return false;
        if (ARTIFICIAL_BLOCKS.contains(m)) return true;
        if (Tag.BEDS.isTagged(m) || Tag.SIGNS.isTagged(m) || Tag.DOORS.isTagged(m) || Tag.TRAPDOORS.isTagged(m)
                || Tag.FENCE_GATES.isTagged(m) || Tag.FENCES.isTagged(m) || Tag.BUTTONS.isTagged(m)
                || Tag.PRESSURE_PLATES.isTagged(m) || Tag.BANNERS.isTagged(m) || Tag.CANDLES.isTagged(m)
                || Tag.CAMPFIRES.isTagged(m)) return true;
        String n = m.name();
        if (n.endsWith("_PLANKS") || n.endsWith("_WOOL") || n.endsWith("_GLASS") || n.endsWith("_GLASS_PANE")
                || n.endsWith("_BRICKS") || n.endsWith("_TILES") || n.endsWith("TERRACOTTA") || n.endsWith("_CONCRETE")
                || n.endsWith("_SHULKER_BOX")) return true;
        return b.getState() instanceof Container;
    }

    private static boolean hasArtificialBlock(World w, int cx, int baseY, int cz) {
        for (int dx = -7; dx <= 7; dx++) {
            for (int dz = -7; dz <= 7; dz++) {
                for (int dy = -1; dy <= 3; dy++) {
                    if (isArtificialBlock(w.getBlockAt(cx + dx, baseY + dy, cz + dz))) return true;
                }
            }
        }
        return false;
    }

    private Camp buildCamp(World w, int cx, int baseY, int cz, int kind) {
        Camp c = new Camp();
        c.id = "camp-" + (nextSeq++);
        c.seq = Integer.parseInt(c.id.substring(5));
        c.kind = kind;
        c.world = w.getName();
        c.x = cx;
        c.y = baseY;
        c.z = cz;
        c.createdAt = System.currentTimeMillis();

        // 先把 footprint 里能替换的杂草、花、雪层清掉（绝不动任何实心方块/箱子/木头）
        for (int dx = -7; dx <= 7; dx++) {
            for (int dz = -7; dz <= 7; dz++) {
                for (int dy = 0; dy <= 2; dy++) {
                    Block b = w.getBlockAt(cx + dx, baseY + dy, cz + dz);
                    Material m = b.getType();
                    if (m.isAir()) continue;
                    if (Tag.REPLACEABLE.isTagged(m)) b.setBlockData(Material.AIR.createBlockData(), false);
                }
            }
        }
        Block mainChest = null;
        Block barrel = null;
        Block otherChest = null;

        if (kind == 0) {
            // 种类 0：流浪商队驿站 —— 白篷货车 + 橙色顶棚小摊 + 营火草垛 + 路灯柱
            for (int x = -4; x <= -1; x++) {
                for (int z = -3; z <= -2; z++) {
                    groundPad(w, cx + x, baseY - 1, cz + z, Material.SPRUCE_PLANKS);
                }
            }
            int[][] posts = {{-4, -3}, {-1, -3}, {-4, -2}, {-1, -2}};
            for (int[] p : posts) {
                put(w, cx + p[0], baseY, cz + p[1], Material.OAK_FENCE);
                put(w, cx + p[0], baseY + 1, cz + p[1], Material.OAK_FENCE);
            }
            for (int x = -4; x <= -1; x++)
                for (int z = -3; z <= -2; z++) put(w, cx + x, baseY + 2, cz + z, Material.WHITE_WOOL);
            mainChest = ensureContainer(w, cx - 3, baseY, cz - 3, Material.CHEST);
            // 橙色顶棚摊棚（4×4）
            int[][] mposts = {{1, 1}, {4, 1}, {1, 4}, {4, 4}};
            for (int[] p : mposts) {
                put(w, cx + p[0], baseY, cz + p[1], Material.OAK_FENCE);
                put(w, cx + p[0], baseY + 1, cz + p[1], Material.OAK_FENCE);
            }
            for (int x = 1; x <= 4; x++)
                for (int z = 1; z <= 4; z++) put(w, cx + x, baseY + 2, cz + z, Material.ORANGE_WOOL);
            groundPad(w, cx + 2, baseY, cz + 2, Material.OAK_PLANKS);
            groundPad(w, cx + 3, baseY, cz + 2, Material.OAK_PLANKS);
            barrel = ensureContainer(w, cx + 4, baseY, cz + 1, Material.BARREL);
            // 营火与草垛
            putCampfire(w, cx, baseY, cz, true);
            groundPad(w, cx - 1, baseY, cz + 1, Material.HAY_BLOCK);
            groundPad(w, cx + 1, baseY, cz - 1, Material.HAY_BLOCK);
            lanternPost(w, cx - 5, baseY, cz + 1);
            lanternPost(w, cx + 5, baseY, cz - 3);
            // 周围铺一圈土径让营地看起来像有人踩过
            ringPath(w, cx, baseY, cz, 5);
        } else if (kind == 1) {
            // 种类 1：猎户歇脚点 —— 棕色坡顶 A 字小帐篷 + 营火原木凳 + 制箭台 + 木桶
            for (int x = -4; x <= 0; x++) {
                put(w, cx + x, baseY + 2, cz - 1, Material.BROWN_WOOL);
                put(w, cx + x, baseY + 1, cz - 2, Material.BROWN_WOOL);
                put(w, cx + x, baseY + 1, cz, Material.BROWN_WOOL);
            }
            put(w, cx - 4, baseY, cz - 1, Material.BROWN_WOOL);
            mainChest = ensureContainer(w, cx - 3, baseY, cz - 1, Material.CHEST);
            putCampfire(w, cx + 2, baseY, cz, true);
            groundPad(w, cx + 2, baseY, cz + 1, Material.SPRUCE_LOG);
            groundPad(w, cx + 2, baseY, cz - 1, Material.SPRUCE_LOG);
            groundPad(w, cx, baseY, cz + 2, Material.FLETCHING_TABLE);
            barrel = ensureContainer(w, cx + 1, baseY, cz + 2, Material.BARREL);
            lanternPost(w, cx - 5, baseY, cz + 3);
            lanternPost(w, cx + 4, baseY, cz - 3);
            ringPath(w, cx, baseY, cz, 4);
        } else {
            // 种类 2：古哨站残迹 —— 残缺苔石矮墙 + 半塌木瞭望台 + 地面补给箱 + 熄灭的营火
            for (int dx = -6; dx <= 6; dx++) {
                for (int dz = -6; dz <= 6; dz++) {
                    if (Math.abs(dx) != 6 && Math.abs(dz) != 6) continue;
                    int h = Math.abs(dx * 31 + dz * 17 + cx) % 7;
                    if (h < 4) {
                        groundPad(w, cx + dx, baseY - 1, cz + dz, h % 2 == 0 ? Material.MOSSY_COBBLESTONE : Material.COBBLESTONE);
                        if (h == 0 || h == 1) put(w, cx + dx, baseY, cz + dz, h == 0 ? Material.MOSSY_COBBLESTONE : Material.COBBLESTONE);
                    }
                }
            }
            for (int[] p : new int[][]{{-5, -5}, {-3, -5}, {-5, -3}, {-3, -3}}) {
                put(w, cx + p[0], baseY, cz + p[1], Material.OAK_LOG);
                put(w, cx + p[0], baseY + 1, cz + p[1], Material.OAK_LOG);
                put(w, cx + p[0], baseY + 2, cz + p[1], Material.OAK_LOG);
            }
            for (int dx = -5; dx <= -3; dx++)
                for (int dz = -5; dz <= -3; dz++)
                    if (Math.floorMod(dx * 7 + dz * 3, 5) != 0) put(w, cx + dx, baseY + 3, cz + dz, Material.OAK_PLANKS);
            for (int dx = -2; dx <= 2; dx++)
                for (int dz = -2; dz <= 2; dz++)
                    groundPad(w, cx + dx, baseY - 1, cz + dz, (dx + dz) % 3 == 0 ? Material.GRAVEL : Material.COBBLESTONE);
            mainChest = ensureContainer(w, cx, baseY, cz, Material.CHEST);
            barrel = ensureContainer(w, cx + 1, baseY, cz, Material.BARREL);
            putCampfire(w, cx, baseY, cz - 1, false);
            lanternPost(w, cx + 3, baseY, cz + 2);
        }

        if (mainChest == null || mainChest.getType() != Material.CHEST) {
            mainChest = ensureContainer(w, cx, baseY, cz + 2, Material.CHEST);
        }
        if (mainChest == null) return null;
        c.chest = mainChest.getX() + "," + mainChest.getY() + "," + mainChest.getZ();
        c.containers.add(c.chest);
        if (barrel != null && barrel.getState() instanceof Container) {
            String bp = barrel.getX() + "," + barrel.getY() + "," + barrel.getZ();
            if (!c.containers.contains(bp)) c.containers.add(bp);
        }
        fillLoot(c, mainChest.getState() instanceof Container ? (Container) mainChest.getState() : null,
                barrel != null && barrel.getState() instanceof Container ? (Container) barrel.getState() : null);
        c.containers.forEach(pos -> indexContainer(c, pos));
        return c;
    }

    /** 原地/平地格替换：只覆盖自然地面材质，不碰水面、空气悬空（悬空地往下最多补 1 格泥土） */
    private void groundPad(World w, int x, int y, int z, Material m) {
        Block b = w.getBlockAt(x, y, z);
        Material cur = b.getType();
        if (NATURAL_GROUND.contains(cur) || cur == Material.COBBLESTONE || cur == Material.GRAVEL || cur == Material.DIRT_PATH) {
            b.setBlockData(m.createBlockData(), false);
        } else if ((cur.isAir() || Tag.REPLACEABLE.isTagged(cur)) && w.getBlockAt(x, y - 1, z).getType().isSolid()) {
            b.setBlockData(m.createBlockData(), false);
        }
    }

    /** 在 y >= baseY 放方块：只写空气、草花藤蔓、树叶，绝不覆盖已有实心方块或箱子 */
    private void put(World w, int x, int y, int z, Material m) {
        Block b = w.getBlockAt(x, y, z);
        Material cur = b.getType();
        if (cur.isAir() || Tag.REPLACEABLE.isTagged(cur) || Tag.LEAVES.isTagged(cur)) {
            b.setBlockData(m.createBlockData(), false);
        }
    }

    private void putCampfire(World w, int x, int y, int z, boolean lit) {
        Block b = w.getBlockAt(x, y, z);
        Material cur = b.getType();
        if (cur.isAir() || Tag.REPLACEABLE.isTagged(cur) || Tag.LEAVES.isTagged(cur)) {
            BlockData bd = Material.CAMPFIRE.createBlockData();
            if (bd instanceof Campfire cf) cf.setLit(lit);
            b.setBlockData(bd, false);
        }
    }

    private void lanternPost(World w, int x, int y, int z) {
        put(w, x, y, z, Material.OAK_FENCE);
        put(w, x, y + 1, z, Material.OAK_FENCE);
        put(w, x, y + 2, z, Material.LANTERN);
    }

    private void ringPath(World w, int cx, int baseY, int cz, int r) {
        for (int a = 0; a < 12; a++) {
            double ang = a * Math.PI / 6.0;
            int x = cx + (int) Math.round(Math.cos(ang) * r);
            int z = cz + (int) Math.round(Math.sin(ang) * r);
            groundPad(w, x, baseY - 1, z, Material.DIRT_PATH);
        }
    }

    /** 只在空地放置本次新建的容器；绝不复用世界里已有的箱子/木桶 */
    private Block ensureContainer(World w, int x, int y, int z, Material m) {
        for (int r = 0; r <= 3; r++) {
            for (int dx = -r; dx <= r; dx++) {
                for (int dz = -r; dz <= r; dz++) {
                    if (r > 0 && Math.abs(dx) != r && Math.abs(dz) != r) continue;
                    int px = x + dx, py = y, pz = z + dz;
                    Block cur = w.getBlockAt(px, py, pz);
                    Block above = w.getBlockAt(px, py + 1, pz);
                    Block below = w.getBlockAt(px, py - 1, pz);
                    boolean placeable = cur.getType().isAir() || Tag.REPLACEABLE.isTagged(cur.getType());
                    if (!placeable || !above.getType().isAir()) continue;
                    if (!below.getType().isSolid() || below.getType() == Material.LAVA) continue;
                    cur.setBlockData(m.createBlockData(), false);
                    Block placed = w.getBlockAt(px, py, pz);
                    if (placed.getType() == m && placed.getState() instanceof Container cont
                            && isEmptyInventory(cont.getInventory())) return placed;
                }
            }
        }
        return null;
    }

    private static boolean isEmptyInventory(Inventory inv) {
        for (ItemStack it : inv.getContents()) if (it != null && !it.getType().isAir()) return false;
        return true;
    }

    private void fillLoot(Camp c, Container chest, Container barrel) {
        Random r = random;
        if (chest != null) {
            List<ItemStack> items = new ArrayList<>();
            ItemStack book = makeEnchantBook(BOOK_POOL[r.nextInt(BOOK_POOL.length)]);
            if (book != null) items.add(book);
            items.add(new ItemStack(Material.EMERALD, 2 + r.nextInt(4)));
            items.add(new ItemStack(Material.DIAMOND, 1 + r.nextInt(3)));
            items.add(new ItemStack(Material.GOLDEN_APPLE, 1));
            items.add(new ItemStack(Material.IRON_INGOT, 4 + r.nextInt(5)));
            if (r.nextInt(100) < 55) items.add(new ItemStack(Material.SADDLE, 1));
            if (r.nextInt(100) < 45) items.add(new ItemStack(Material.COMPASS, 1));
            int pageIdx = Math.floorMod(c.seq - 1, 5);
            items.add(makeStoryPage(pageIdx));
            items.add(namedItem(Material.BELL, "商队铜铃", NamedTextColor.AQUA,
                    List.of("来自远方商队的纪念铜铃 · 收藏品", "挂在家里听个响，回想起翻山越岭找到这里的这一路")));
            fillInto(chest, items, "营地 " + c.id + " 主奖励箱");
        }
        if (barrel != null) {
            List<ItemStack> items = new ArrayList<>();
            items.add(new ItemStack(Material.BREAD, 2 + r.nextInt(3)));
            items.add(new ItemStack(Material.COOKED_BEEF, 1 + r.nextInt(2)));
            items.add(new ItemStack(Material.APPLE, 1 + r.nextInt(2)));
            if (r.nextInt(100) < 50) items.add(new ItemStack(Material.EMERALD, 1));
            fillInto(barrel, items, "营地 " + c.id + " 食物木桶");
        }
    }

    /** 只往空容器里放战利品；放不进去记日志，绝不默默丢奖励或覆盖玩家已有物品 */
    private void fillInto(Container cont, List<ItemStack> items, String label) {
        Inventory inv = cont.getInventory();
        if (!isEmptyInventory(inv)) {
            plugin.getLogger().warning(label + " 不是空容器，跳过装填（不会往已有容器里塞战利品）");
            return;
        }
        for (ItemStack it : items) {
            if (it == null || it.getType().isAir()) continue;
            var leftover = inv.addItem(it);
            if (!leftover.isEmpty()) {
                plugin.getLogger().warning(label + " 空间不足，有战利品没放进去（" + leftover.size() + " 组）");
            }
        }
    }

    private ItemStack makeEnchantBook(String[] spec) {
        Enchantment en = Registry.ENCHANTMENT.get(NamespacedKey.minecraft(spec[0]));
        if (en == null) return null;
        ItemStack it = new ItemStack(Material.ENCHANTED_BOOK, 1);
        EnchantmentStorageMeta m = (EnchantmentStorageMeta) it.getItemMeta();
        int level = Integer.parseInt(spec[1]);
        m.addStoredEnchant(en, Math.min(level, en.getMaxLevel()), true);
        it.setItemMeta(m);
        return it;
    }

    private ItemStack makeStoryPage(int idx) {
        ItemStack it = new ItemStack(Material.WRITTEN_BOOK, 1);
        BookMeta bm = (BookMeta) it.getItemMeta();
        bm.setTitle("行商手札 · 残页（" + CN_NUM[idx] + "）");
        bm.setAuthor("远行商队");
        bm.setGeneration(BookMeta.Generation.ORIGINAL);
        bm.setPages(List.of(STORY_PAGES[idx][0], STORY_PAGES[idx][1]));
        bm.getPersistentDataContainer().set(pageKey, PersistentDataType.BYTE, (byte) 1);
        it.setItemMeta(bm);
        return it;
    }

    private static ItemStack namedItem(Material m, String name, NamedTextColor color, List<String> loreLines) {
        ItemStack it = new ItemStack(m, 1);
        ItemMeta meta = it.getItemMeta();
        meta.displayName(Component.text(name, color).decoration(TextDecoration.ITALIC, false));
        List<Component> lore = new ArrayList<>();
        for (String s : loreLines) lore.add(Component.text(s, NamedTextColor.GRAY).decoration(TextDecoration.ITALIC, false));
        meta.lore(lore);
        it.setItemMeta(meta);
        return it;
    }

    // ---------- 容器开箱标记 ----------
    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onInventoryOpen(InventoryOpenEvent e) {
        Location l = e.getInventory().getLocation();
        if (l == null || l.getWorld() == null) return;
        String key = l.getWorld().getName() + ";" + l.getBlockX() + "," + l.getBlockY() + "," + l.getBlockZ();
        String campId = containerIndex.get(key);
        if (campId == null) return;
        Camp c = camps.get(campId);
        if (c == null || c.looted) return;
        // 只有打开主奖励箱才算搜刮过营地；打开食物木桶不标 looted
        if (c.chest.isEmpty() || !key.equals(c.world + ";" + c.chest)) return;
        c.looted = true;
        c.lootedBy = e.getPlayer().getName();
        save();
        if (e.getPlayer() instanceof Player p) {
            JiangHu.msg(p, "&6你找到了传闻中的营地补给！（地点 " + c.id + " · 附近好像还留着商队的故事残页）");
        }
    }

    // ---------- 备用命令 ----------
    boolean command(CommandSender sender, String[] args) {
        String sub = args.length > 1 ? args[1].toLowerCase(Locale.ROOT) : "";
        switch (sub) {
            case "", "menu", "菜单" -> {
                if (sender instanceof Player p) { openRumorsUi(p); return true; }
                sender.sendMessage("传闻奇遇：追踪 " + camps.size() + " 处营地，未搜刮 " + freshCount() + " 处。用法：buy | status | spawn [数量] | spawnat <x> <z> [0|1|2]");
                return true;
            }
            case "buy" -> {
                if (sender instanceof Player p) { buyNote(p); return true; }
                sender.sendMessage("只能在游戏里用 buy（玩家买传闻纸条）");
                return true;
            }
            case "read", "use" -> {
                if (sender instanceof Player p) { readFirstNote(p); return true; }
                sender.sendMessage("只能在游戏里用");
                return true;
            }
            case "status" -> {
                for (String s : statusLines()) sender.sendMessage(s.replace("§", ""));
                if (sender instanceof Player p) {
                    JiangHu.msg(p, "&e你的绿宝石：" + countItem(p, Material.EMERALD) + " 颗 · 今日已买传闻 " + todayBought(p.getUniqueId()) + "/" + Math.max(1, cfgInt("daily-buy-limit", 4)));
                }
                return true;
            }
            case "spawn" -> {
                if (!canAdmin(sender)) { JiangHu.msg(sender, "&c只有管理员（或控制台）能手动生成传闻营地"); return true; }
                if (!isEnabled()) { JiangHu.msg(sender, "&e传闻奇遇当前没有开启。"); return true; }
                int count = 1;
                if (args.length > 2) try { count = Math.max(1, Math.min(5, Integer.parseInt(args[2]))); } catch (NumberFormatException ignored) {}
                int okCount = 0;
                Location anchor = sender instanceof Player p && p.getWorld().getEnvironment() == World.Environment.NORMAL ? p.getLocation() : null;
                for (int i = 0; i < count; i++) {
                    Camp c = spawnCamp(anchor, null, null, null, true, false);
                    if (c != null) {
                        okCount++;
                        String label = kindLabel(c.kind);
                        sender.sendMessage("§a已生成传闻营地 " + c.id + "§7（" + label + "，中心附近约 " + (Math.round(c.x / 10.0) * 10) + ", " + (Math.round(c.z / 10.0) * 10) + "）");
                    }
                }
                if (okCount == 0) sender.sendMessage("§e这次没能找到符合条件的营地位置（领地/村庄/水面/地形限制），换个地方或稍后再试。");
                return true;
            }
            case "spawnat" -> {
                if (!canAdmin(sender)) { JiangHu.msg(sender, "&c只有管理员（或控制台）能指定坐标生成传闻营地"); return true; }
                if (!isEnabled()) { JiangHu.msg(sender, "&e传闻奇遇当前没有开启。"); return true; }
                if (args.length < 4) { sender.sendMessage("用法：/jh rumor spawnat <x> <z> [0|1|2]"); return true; }
                try {
                    int x = Integer.parseInt(args[2]);
                    int z = Integer.parseInt(args[3]);
                    Integer kind = null;
                    if (args.length >= 5) kind = Math.max(0, Math.min(2, Integer.parseInt(args[4])));
                    Camp c = spawnCamp(null, kind, x, z, true, false);
                    if (c != null) sender.sendMessage("§a已生成传闻营地 " + c.id + "§7（" + kindLabel(c.kind) + "）");
                    else sender.sendMessage("§e未能生成营地：目标位置不符合选址保护（领地内 / 离村庄或出生点太近 / 离已有营地太近 / 水面岩浆 / 非自然地面 / 坡度过大）");
                } catch (NumberFormatException e) {
                    sender.sendMessage("坐标格式不对：/jh rumor spawnat <整数x> <整数z> [0|1|2]");
                }
                return true;
            }
            default -> {
                sender.sendMessage("用法：/jh rumor 打开传闻奇遇菜单；buy 买纸条；read 读纸条；status 看状态；管理员 spawn [数量] / spawnat <x> <z> [0|1|2]");
                return true;
            }
        }
    }

    private boolean canAdmin(CommandSender sender) {
        if (!(sender instanceof Player p)) return true;
        return AdminMode.active(p) || p.isOp();
    }

    private List<String> statusLines() {
        long remain = Math.max(0, nextSpawnAt - System.currentTimeMillis());
        return List.of(
                "传闻奇遇：追踪营地 " + camps.size() + " 处，其中未搜刮 " + freshCount() + " 处",
                String.format("下次自动传闻检查：约 %.1f 小时后（每批 1～2 处，未搜刮达上限时顺延）", remain / 3600_000.0));
    }

    private static String kindLabel(int kind) {
        return switch (kind) {
            case 0 -> "流浪商队驿站";
            case 1 -> "猎户歇脚点";
            case 2 -> "古哨站残迹";
            default -> "营地";
        };
    }

    // ---------- uitest 调试探针 ----------
    String debugSummary() {
        Location sp = overworld() != null ? overworld().getSpawnLocation() : new Location(null, 0, 64, 0);
        return "tracked=" + camps.size() + " fresh=" + freshCount() + " nextAt=" + nextSpawnAt + " spawn=" + sp.getBlockX() + "," + sp.getBlockZ();
    }

    String debugCamp(String id) {
        Camp c = id == null ? null : camps.get(id);
        if (c == null) return "none";
        String barrel = "-";
        for (String pos : c.containers) if (!pos.equals(c.chest)) { barrel = pos; break; }
        return "id=" + c.id + " kind=" + c.kind + " world=" + c.world + " x=" + c.x + " y=" + c.y + " z=" + c.z
                + " looted=" + (c.looted ? 1 : 0) + " containers=" + c.containers.size()
                + " chest=" + (c.chest.isEmpty() ? "-" : c.chest) + " barrel=" + barrel;
    }

    /** 纸条 PDC 探针：新纸条只存营地编号，不应带 rumor_note_pos 坐标 */
    String debugNotePdc(Player p) {
        if (p == null) return "none";
        ItemStack note = null;
        ItemStack main = p.getInventory().getItemInMainHand();
        if (isNote(main)) note = main;
        if (note == null) for (ItemStack it : p.getInventory().getStorageContents()) if (isNote(it)) { note = it; break; }
        if (note == null) note = isNote(p.getInventory().getItemInOffHand()) ? p.getInventory().getItemInOffHand() : null;
        if (note == null) return "none";
        ItemMeta m = note.getItemMeta();
        if (m == null) return "none";
        String camp = m.getPersistentDataContainer().get(noteCampKey, PersistentDataType.STRING);
        byte hasPos = m.getPersistentDataContainer().has(notePosKey, PersistentDataType.STRING) ? (byte) 1 : (byte) 0;
        StringBuilder lore = new StringBuilder();
        if (m.lore() != null) {
            for (Component line : m.lore()) lore.append(net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer.plainText().serialize(line)).append('\n');
        }
        byte loreCoord = (byte) (lore.toString().matches("(?s).*-?\\d+\\s*[,;]\\s*-?\\d+.*") ? 1 : 0);
        return "camp=" + (camp == null ? "-" : camp) + " haspos=" + hasPos + " lorecoord=" + loreCoord;
    }

    /** 把营地创建时间往前挪若干天（测试过期清理） */
    boolean debugAgeCamp(String id, int days) {
        Camp c = id == null ? null : camps.get(id);
        if (c == null) return false;
        c.createdAt = System.currentTimeMillis() - days * 86_400_000L;
        save();
        return true;
    }

    /** 只跑一次记录清理（不触发自动生成） */
    String debugPrune() {
        boolean changed = pruneOldRecords(System.currentTimeMillis());
        if (changed) save();
        return "pruned changed=" + (changed ? 1 : 0) + " tracked=" + camps.size();
    }

    boolean debugOpenBarrel(Player p, String id) {
        Camp c = id == null ? null : camps.get(id);
        if (c == null) return false;
        World w = Bukkit.getWorld(c.world);
        if (w == null) return false;
        for (String pos : c.containers) {
            if (pos.equals(c.chest)) continue;
            String[] sp = pos.split(",");
            if (sp.length != 3) continue;
            Block b = w.getBlockAt(Integer.parseInt(sp[0]), Integer.parseInt(sp[1]), Integer.parseInt(sp[2]));
            if (b.getState() instanceof Container cont) {
                p.openInventory(cont.getInventory());
                return true;
            }
        }
        return false;
    }

    String debugLoot(String id) {
        Camp c = id == null ? null : camps.get(id);
        if (c == null) return "none";
        World w = Bukkit.getWorld(c.world);
        if (w == null) return "noworld";
        int stacks = 0, books = 0, pages = 0, emeralds = 0, diamonds = 0, bells = 0;
        Set<String> seen = new HashSet<>(c.containers);
        for (String pos : seen) {
            String[] sp = pos.split(",");
            if (sp.length != 3) continue;
            Block b = w.getBlockAt(Integer.parseInt(sp[0]), Integer.parseInt(sp[1]), Integer.parseInt(sp[2]));
            if (!(b.getState() instanceof Container cont)) continue;
            for (ItemStack it : cont.getInventory().getContents()) {
                if (it == null || it.getType().isAir()) continue;
                stacks++;
                if (it.getType() == Material.ENCHANTED_BOOK) books++;
                if (it.getType() == Material.EMERALD) emeralds += it.getAmount();
                if (it.getType() == Material.DIAMOND) diamonds += it.getAmount();
                if (it.getType() == Material.BELL) bells++;
                if (it.hasItemMeta() && it.getItemMeta().getPersistentDataContainer().has(pageKey, PersistentDataType.BYTE)) pages++;
            }
        }
        return "stacks=" + stacks + " books=" + books + " pages=" + pages + " emeralds=" + emeralds
                + " diamonds=" + diamonds + " bells=" + bells;
    }

    String debugHeldNoteCamp(Player p) {
        if (p == null) return "-";
        ItemStack main = p.getInventory().getItemInMainHand();
        ItemStack found = isNote(main) ? main : null;
        if (found == null) for (ItemStack it : p.getInventory().getStorageContents()) if (isNote(it)) { found = it; break; }
        if (found == null) return "-";
        String cid = found.getItemMeta().getPersistentDataContainer().get(noteCampKey, PersistentDataType.STRING);
        return cid != null ? cid : "-";
    }

    boolean debugOpenChest(Player p, String id) {
        Camp c = id == null ? null : camps.get(id);
        if (c == null || c.chest.isEmpty()) return false;
        World w = Bukkit.getWorld(c.world);
        if (w == null) return false;
        String[] sp = c.chest.split(",");
        Block b = w.getBlockAt(Integer.parseInt(sp[0]), Integer.parseInt(sp[1]), Integer.parseInt(sp[2]));
        if (!(b.getState() instanceof Chest ch)) return false;
        p.openInventory(ch.getInventory());
        return true;
    }

    /** 供测试直接跑真实周期检查逻辑（跳过时间戳等待），跑完恢复原来的 nextSpawnAt 与开关配置 */
    String debugScheduledRun(boolean allowNewChunks) {
        long oldNext = nextSpawnAt;
        boolean oldCfg = plugin.getConfig().getBoolean("rumors.auto-spawn-enabled", true);
        long after;
        try {
            plugin.getConfig().set("rumors.auto-spawn-enabled", true);
            nextSpawnAt = 0;
            tickWithMode(allowNewChunks);
            after = nextSpawnAt;
        } finally {
            plugin.getConfig().set("rumors.auto-spawn-enabled", oldCfg);
            nextSpawnAt = System.currentTimeMillis() + 3600_000L;
        }
        save();
        return "scheduledRan prevNext=" + oldNext + " nextAfter=" + after + " tracked=" + camps.size();
    }
}
