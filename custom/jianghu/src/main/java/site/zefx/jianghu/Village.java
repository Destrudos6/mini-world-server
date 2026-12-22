package site.zefx.jianghu;

import org.bukkit.Material;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.configuration.file.YamlConfiguration;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.LinkedList;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/** 文化村庄数据模型 + 内存↔YAML 映射。所有字段只在主线程访问。 */

enum RepTier {
    STRANGER(0, "陌生"), FAMILIAR(1, "熟悉"), RELIABLE(2, "可靠"), FRIEND(3, "挚友");

    final int index;
    final String label;

    RepTier(int index, String label) {
        this.index = index;
        this.label = label;
    }

    static RepTier of(int i) {
        RepTier[] v = values();
        return v[Math.max(0, Math.min(v.length - 1, i))];
    }
}

final class ProjectState {
    int stage; // 0..3
    LinkedHashMap<Material, Integer> progress = new LinkedHashMap<>();
}

final class SiegeState {
    int nextDay;
    boolean active;
    long start;
    long end;
    LinkedHashSet<UUID> raiders = new LinkedHashSet<>();
    LinkedHashSet<UUID> participants = new LinkedHashSet<>();
    // 仅内存（不落盘）：预警状态
    boolean warning;
    long warningStart;
    int warningTask = -1;

    void write(YamlConfiguration y, String path) {
        y.set(path + ".next-day", nextDay);
        y.set(path + ".active", active);
        y.set(path + ".start", start);
        y.set(path + ".end", end);
        List<String> rs = new ArrayList<>();
        for (UUID u : raiders) rs.add(u.toString());
        y.set(path + ".raiders", rs);
        List<String> ps = new ArrayList<>();
        for (UUID u : participants) ps.add(u.toString());
        y.set(path + ".participants", ps);
    }

    static SiegeState read(ConfigurationSection s) {
        SiegeState st = new SiegeState();
        if (s == null) return st;
        st.nextDay = s.getInt("next-day", 0);
        st.active = s.getBoolean("active", false);
        st.start = s.getLong("start", 0);
        st.end = s.getLong("end", 0);
        for (String u : s.getStringList("raiders")) {
            try {
                st.raiders.add(UUID.fromString(u));
            } catch (IllegalArgumentException ignored) {
            }
        }
        for (String u : s.getStringList("participants")) {
            try {
                st.participants.add(UUID.fromString(u));
            } catch (IllegalArgumentException ignored) {
            }
        }
        return st;
    }
}

final class QuestState {
    String id;
    String type;
    String template;
    String title;
    Material material;
    int amount;
    int[] target;
    long deadline;
    boolean picked;
    String rewardRid;
    int rewardCoins;
    int rewardRep;
    int rewardXp;
    String rewardItem;

    Map<String, Object> toMap() {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("id", id);
        m.put("type", type);
        m.put("template", template);
        m.put("title", title);
        m.put("material", material == null ? "" : material.name());
        m.put("amount", amount);
        if (target != null && target.length >= 3) m.put("target", List.of(target[0], target[1], target[2]));
        m.put("deadline", deadline);
        m.put("picked", picked);
        m.put("reward-rid", rewardRid == null ? "" : rewardRid);
        m.put("reward-coins", rewardCoins);
        m.put("reward-rep", rewardRep);
        m.put("reward-xp", rewardXp);
        m.put("reward-item", rewardItem == null ? "" : rewardItem);
        return m;
    }

    void write(YamlConfiguration y, String path) {
        y.set(path + ".id", id);
        y.set(path + ".type", type);
        y.set(path + ".template", template);
        y.set(path + ".title", title);
        y.set(path + ".material", material == null ? "" : material.name());
        y.set(path + ".amount", amount);
        if (target != null && target.length >= 3) y.set(path + ".target", List.of(target[0], target[1], target[2]));
        else y.set(path + ".target", null);
        y.set(path + ".deadline", deadline);
        y.set(path + ".picked", picked);
        y.set(path + ".reward-rid", rewardRid == null ? "" : rewardRid);
        y.set(path + ".reward-coins", rewardCoins);
        y.set(path + ".reward-rep", rewardRep);
        y.set(path + ".reward-xp", rewardXp);
        y.set(path + ".reward-item", rewardItem == null ? "" : rewardItem);
    }

    static QuestState fromMap(Map<?, ?> m) {
        if (m == null) return null;
        QuestState q = new QuestState();
        q.id = Village.asStr(m.get("id"), null);
        if (q.id == null) return null;
        q.type = Village.asStr(m.get("type"), "");
        q.template = Village.asStr(m.get("template"), "");
        q.title = Village.asStr(m.get("title"), "");
        String mat = Village.asStr(m.get("material"), "");
        q.material = mat.isEmpty() ? null : Material.matchMaterial(mat);
        q.amount = Village.asInt(m.get("amount"), 0);
        Object t = m.get("target");
        if (t instanceof List<?> l && l.size() >= 3) {
            q.target = new int[]{Village.asInt(l.get(0), 0), Village.asInt(l.get(1), 0), Village.asInt(l.get(2), 0)};
        }
        q.deadline = Village.asLong(m.get("deadline"), 0L);
        q.picked = Village.asBool(m.get("picked"), false);
        q.rewardRid = Village.asStr(m.get("reward-rid"), "");
        q.rewardCoins = Village.asInt(m.get("reward-coins"), 0);
        q.rewardRep = Village.asInt(m.get("reward-rep"), 0);
        q.rewardXp = Village.asInt(m.get("reward-xp"), 0);
        q.rewardItem = Village.asStr(m.get("reward-item"), "");
        return q;
    }
}

final class PlayerVillage {
    int rep;
    long contrib;
    boolean discovered;
    int dailyDay;
    int donateRepToday;
    int tradeRepToday;
    int offersDay;
    int questDay;
    LinkedHashSet<String> questTemplates = new LinkedHashSet<>();
    List<QuestState> active = new ArrayList<>();
    int questsDone;

    void write(YamlConfiguration y, String path) {
        y.set(path + ".rep", rep);
        y.set(path + ".contrib", contrib);
        y.set(path + ".discovered", discovered);
        y.set(path + ".daily-day", dailyDay);
        y.set(path + ".donate-rep-today", donateRepToday);
        y.set(path + ".trade-rep-today", tradeRepToday);
        y.set(path + ".offers-day", offersDay);
        y.set(path + ".quest-day", questDay);
        y.set(path + ".quest-templates", new ArrayList<>(questTemplates));
        y.set(path + ".quests-done", questsDone);
        List<Map<String, Object>> list = new ArrayList<>();
        for (QuestState q : active) list.add(q.toMap());
        y.set(path + ".active", list);
    }

    static PlayerVillage read(ConfigurationSection s) {
        PlayerVillage pv = new PlayerVillage();
        pv.rep = s.getInt("rep", 0);
        pv.contrib = s.getLong("contrib", 0);
        pv.discovered = s.getBoolean("discovered", false);
        pv.dailyDay = s.getInt("daily-day", 0);
        pv.donateRepToday = s.getInt("donate-rep-today", 0);
        pv.tradeRepToday = s.getInt("trade-rep-today", 0);
        pv.offersDay = s.getInt("offers-day", 0);
        pv.questDay = s.getInt("quest-day", 0);
        for (String t : s.getStringList("quest-templates")) {
            if (t != null && !t.isBlank()) pv.questTemplates.add(t);
        }
        pv.questsDone = s.getInt("quests-done", 0);
        for (Map<?, ?> m : s.getMapList("active")) {
            QuestState q = QuestState.fromMap(m);
            if (q != null) pv.active.add(q);
        }
        return pv;
    }
}

final class PlayerVillageData {
    String name = "";
    LinkedHashMap<String, PlayerVillage> villages = new LinkedHashMap<>();
    int hawkerCycle;
    LinkedHashMap<String, Integer> hawkerBought = new LinkedHashMap<>();

    void write(YamlConfiguration y, String path) {
        y.set(path + ".name", name == null ? "" : name);
        for (Map.Entry<String, PlayerVillage> e : villages.entrySet()) {
            e.getValue().write(y, path + ".villages." + e.getKey());
        }
        y.set(path + ".hawker-cycle", hawkerCycle);
        if (!hawkerBought.isEmpty()) {
            LinkedHashMap<String, Integer> m = new LinkedHashMap<>(hawkerBought);
            y.set(path + ".hawker-bought", m);
        }
    }

    static PlayerVillageData read(String fallbackName, ConfigurationSection s) {
        PlayerVillageData d = new PlayerVillageData();
        d.name = s.getString("name", fallbackName == null ? "" : fallbackName);
        ConfigurationSection vs = s.getConfigurationSection("villages");
        if (vs != null) {
            for (String vid : vs.getKeys(false)) {
                ConfigurationSection v = vs.getConfigurationSection(vid);
                if (v != null) d.villages.put(vid, PlayerVillage.read(v));
            }
        }
        d.hawkerCycle = s.getInt("hawker-cycle", 0);
        ConfigurationSection hb = s.getConfigurationSection("hawker-bought");
        if (hb != null) {
            for (String k : hb.getKeys(false)) d.hawkerBought.put(k, hb.getInt(k, 0));
        }
        return d;
    }
}

final class HawkerState {
    int cycle;
    String culture;
    LinkedHashMap<String, Integer> stock = new LinkedHashMap<>();
    int startDay;
    int endDay;

    void write(YamlConfiguration y, String path) {
        y.set(path + ".cycle", cycle);
        y.set(path + ".culture", culture);
        y.set(path + ".start-day", startDay);
        y.set(path + ".end-day", endDay);
        y.set(path + ".stock", new LinkedHashMap<>(stock));
    }

    static HawkerState read(ConfigurationSection s) {
        HawkerState h = new HawkerState();
        if (s == null) return null;
        h.cycle = s.getInt("cycle", 0);
        h.culture = s.getString("culture", "");
        h.startDay = s.getInt("start-day", 0);
        h.endDay = s.getInt("end-day", 0);
        ConfigurationSection st = s.getConfigurationSection("stock");
        if (st != null) {
            for (String k : st.getKeys(false)) h.stock.put(k, st.getInt(k, 0));
        }
        return h;
    }
}

final class PendingReward {
    String rid;
    UUID uuid;
    int coins;
    String reason;
    int attempts;

    Map<String, Object> toMap() {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("rid", rid);
        m.put("uuid", uuid == null ? "" : uuid.toString());
        m.put("coins", coins);
        m.put("reason", reason == null ? "" : reason);
        m.put("attempts", attempts);
        return m;
    }

    static PendingReward fromMap(Map<?, ?> m) {
        if (m == null) return null;
        PendingReward r = new PendingReward();
        r.rid = Village.asStr(m.get("rid"), "");
        if (r.rid == null || r.rid.isEmpty()) return null;
        String u = Village.asStr(m.get("uuid"), "");
        try {
            r.uuid = UUID.fromString(u);
        } catch (IllegalArgumentException e) {
            return null;
        }
        r.coins = Village.asInt(m.get("coins"), 0);
        r.reason = Village.asStr(m.get("reason"), "");
        r.attempts = Village.asInt(m.get("attempts"), 0);
        return r;
    }
}

final class Village {
    String id = "";
    String name = "";
    VillageCulture culture;
    String world = "world";
    int x, y, z;
    int createdDay;
    String createdAt = "";
    UUID elder;
    List<UUID> guards = new ArrayList<>();
    int[] board = new int[3];
    LinkedHashMap<String, ProjectState> projects = new LinkedHashMap<>();
    String current = "";
    LinkedHashMap<UUID, String> votes = new LinkedHashMap<>();
    int day;
    LinkedHashMap<String, Integer> stock = new LinkedHashMap<>();
    boolean discounted;
    SiegeState siege = new SiegeState();
    LinkedList<String> chronicle = new LinkedList<>();

    void write(YamlConfiguration y, String path) {
        y.set(path + ".name", name);
        y.set(path + ".culture", culture == null ? "" : culture.id);
        y.set(path + ".world", world);
        y.set(path + ".x", x);
        y.set(path + ".y", this.y);
        y.set(path + ".z", z);
        y.set(path + ".created-day", createdDay);
        y.set(path + ".created-at", createdAt);
        y.set(path + ".elder", elder == null ? "" : elder.toString());
        List<String> gs = new ArrayList<>();
        for (UUID u : guards) gs.add(u.toString());
        y.set(path + ".guards", gs);
        List<Integer> b = new ArrayList<>();
        if (board != null) for (int i : board) b.add(i);
        y.set(path + ".board", b);
        for (Map.Entry<String, ProjectState> e : projects.entrySet()) {
            ProjectState ps = e.getValue();
            String pp = path + ".projects." + e.getKey();
            y.set(pp + ".stage", ps.stage);
            LinkedHashMap<String, Integer> prog = new LinkedHashMap<>();
            for (Map.Entry<Material, Integer> pe : ps.progress.entrySet()) {
                if (pe.getKey() != null && pe.getValue() != null) prog.put(pe.getKey().name(), pe.getValue());
            }
            y.set(pp + ".progress", prog);
        }
        y.set(path + ".current", current);
        LinkedHashMap<String, String> vs = new LinkedHashMap<>();
        for (Map.Entry<UUID, String> e : votes.entrySet()) vs.put(e.getKey().toString(), e.getValue());
        y.set(path + ".votes", vs);
        y.set(path + ".day", day);
        y.set(path + ".stock", new LinkedHashMap<>(stock));
        y.set(path + ".discounted", discounted);
        (siege == null ? new SiegeState() : siege).write(y, path + ".siege");
        y.set(path + ".chronicle", new ArrayList<>(chronicle));
    }

    static Village read(String id, ConfigurationSection s) {
        if (s == null) return null;
        VillageCulture c = VillageCulture.byId(s.getString("culture", ""));
        if (c == null) return null;
        Village v = new Village();
        v.id = id;
        v.name = s.getString("name", c.defaultName);
        v.culture = c;
        v.world = s.getString("world", "world");
        v.x = s.getInt("x", 0);
        v.y = s.getInt("y", 64);
        v.z = s.getInt("z", 0);
        v.createdDay = s.getInt("created-day", 0);
        v.createdAt = s.getString("created-at", "");
        String es = s.getString("elder", "");
        if (es != null && !es.isEmpty()) {
            try {
                v.elder = UUID.fromString(es);
            } catch (IllegalArgumentException ignored) {
            }
        }
        for (String us : s.getStringList("guards")) {
            try {
                v.guards.add(UUID.fromString(us));
            } catch (IllegalArgumentException ignored) {
            }
        }
        List<Integer> bl = s.getIntegerList("board");
        if (bl.size() >= 3) v.board = new int[]{bl.get(0), bl.get(1), bl.get(2)};
        else v.board = new int[]{v.x + VillageBlueprints.BOARD_DX, v.y + VillageBlueprints.BOARD_DY, v.z + VillageBlueprints.BOARD_DZ};
        List<VillageBlueprints.ProjectDef> defs = VillageBlueprints.PROJECTS.get(c);
        for (VillageBlueprints.ProjectDef def : defs) {
            ProjectState ps = new ProjectState();
            ConfigurationSection psec = s.getConfigurationSection("projects." + def.id);
            if (psec != null) {
                ps.stage = Math.max(0, Math.min(3, psec.getInt("stage", 0)));
                ConfigurationSection prog = psec.getConfigurationSection("progress");
                if (prog != null) {
                    for (String mk : prog.getKeys(false)) {
                        Material m = Material.matchMaterial(mk);
                        int n = prog.getInt(mk, 0);
                        if (m != null && n > 0) ps.progress.put(m, n);
                    }
                }
            }
            v.projects.put(def.id, ps);
        }
        v.current = s.getString("current", defs.get(0).id);
        if (v.current == null || v.current.isEmpty()) v.current = defs.get(0).id;
        ConfigurationSection vt = s.getConfigurationSection("votes");
        if (vt != null) {
            for (String k : vt.getKeys(false)) {
                try {
                    String target = vt.getString(k);
                    if (target != null && !target.isEmpty()) v.votes.put(UUID.fromString(k), target);
                } catch (IllegalArgumentException ignored) {
                }
            }
        }
        v.day = s.getInt("day", v.createdDay);
        ConfigurationSection st = s.getConfigurationSection("stock");
        if (st != null) {
            for (String k : st.getKeys(false)) v.stock.put(k, st.getInt(k, 0));
        }
        for (VillageCulture.GoodDef g : c.goods()) v.stock.putIfAbsent(g.id, 0);
        v.discounted = s.getBoolean("discounted", false);
        v.siege = SiegeState.read(s.getConfigurationSection("siege"));
        List<String> cl = s.getStringList("chronicle");
        for (String line : cl) {
            if (line != null) v.chronicle.add(line);
            if (v.chronicle.size() >= 20) break;
        }
        return v;
    }

    void addChronicle(String entry) {
        chronicle.addFirst(entry);
        while (chronicle.size() > 20) chronicle.removeLast();
    }

    ProjectState projectState(String id) {
        return projects.get(id);
    }

    static int asInt(Object o, int def) {
        if (o instanceof Number n) return n.intValue();
        if (o instanceof String s) {
            try {
                return Integer.parseInt(s.trim());
            } catch (NumberFormatException ignored) {
            }
        }
        return def;
    }

    static long asLong(Object o, long def) {
        if (o instanceof Number n) return n.longValue();
        if (o instanceof String s) {
            try {
                return Long.parseLong(s.trim());
            } catch (NumberFormatException ignored) {
            }
        }
        return def;
    }

    static boolean asBool(Object o, boolean def) {
        if (o instanceof Boolean b) return b;
        if (o instanceof String s) return Boolean.parseBoolean(s);
        return def;
    }

    static String asStr(Object o, String def) {
        return o == null ? def : String.valueOf(o);
    }
}
