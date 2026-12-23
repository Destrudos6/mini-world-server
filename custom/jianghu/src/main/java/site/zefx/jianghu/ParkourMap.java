package site.zefx.jianghu;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

import org.bukkit.Bukkit;
import org.bukkit.block.data.BlockData;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * 一张跑酷地图的数据（来自 jar 里的 parkour/maps/*.json 或服务器导入的 parkour/maps/*.json），坐标都是地图局部方块坐标。
 * 格式见 docs/parkour-maps.md。
 */
final class ParkourMap {
    static final int MAX_SX = 120, MAX_SY = 200, MAX_SZ = 120;
    static final int MAX_BLOCKS = 200000;

    final String id;
    final String name;
    final String difficulty;
    final List<String> tags;
    final String description;
    final Map<Character, String> palette = new LinkedHashMap<>();
    /** layers[y] 是第 y 层；layers[y][z] 是 z 行的字符串，x 是字符串下标 */
    final List<List<String>> layers = new ArrayList<>();
    final int[] start;
    final List<int[]> checkpoints = new ArrayList<>();
    final int[] finish;
    final float spawnYaw;
    final int timeLimit; // 秒，0 不限时

    private ParkourMap(String id, String name, String difficulty, List<String> tags, String description,
                       int[] start, int[] finish, float spawnYaw, int timeLimit) {
        this.id = id;
        this.name = name;
        this.difficulty = difficulty;
        this.tags = tags;
        this.description = description;
        this.start = start;
        this.finish = finish;
        this.spawnYaw = spawnYaw;
        this.timeLimit = timeLimit;
    }

    /** 把 palette 里的方块字符串（如 minecraft:oak_stairs[facing=east,half=bottom]）变成 BlockData，必须在主线程调用 */
    static BlockData blockData(String raw) {
        if (raw == null) throw new IllegalArgumentException("方块名为空");
        String s = raw.trim();
        if (s.isEmpty()) throw new IllegalArgumentException("方块名为空");
        String key = s.toLowerCase(Locale.ROOT);
        if (key.indexOf(':') < 0) key = "minecraft:" + key;
        BlockData bd;
        try {
            bd = Bukkit.createBlockData(key);
        } catch (RuntimeException e) {
            throw new IllegalArgumentException(e.getMessage() == null ? "不支持的方块" : e.getMessage(), e);
        }
        if (bd == null || bd.getMaterial() == null || !bd.getMaterial().isBlock())
            throw new IllegalArgumentException("不是方块");
        return bd;
    }

    static ParkourMap parse(String json) {
        return parse(json, false);
    }

    /** 内置地图：容忍 palette 里无效的方块（旧版就是记日志跳过），导入/外部地图仍严格校验 */
    static ParkourMap parseBuiltin(String json) {
        return parse(json, true);
    }

    private static ParkourMap parse(String json, boolean lenient) {
        JsonObject o = JsonParser.parseString(json).getAsJsonObject();
        String id = reqString(o, "id");
        String name = reqString(o, "name");
        String difficulty = o.has("difficulty") && !o.get("difficulty").isJsonNull() ? o.get("difficulty").getAsString() : "";
        String description = o.has("description") && !o.get("description").isJsonNull() ? o.get("description").getAsString() : "";
        List<String> tags = new ArrayList<>();
        if (o.has("tags") && o.get("tags").isJsonArray()) {
            for (JsonElement e : o.getAsJsonArray("tags")) tags.add(e.getAsString());
        }
        float yaw = o.has("spawn_yaw") && !o.get("spawn_yaw").isJsonNull() ? o.get("spawn_yaw").getAsFloat() : 0f;
        int limit = o.has("time_limit") && !o.get("time_limit").isJsonNull() ? Math.max(0, o.get("time_limit").getAsInt()) : 0;
        int[] start = xyz(o.get("start"), "start");
        int[] finish = xyz(o.get("finish"), "finish");
        ParkourMap m = new ParkourMap(id, name, difficulty, tags, description, start, finish, yaw, limit);

        JsonElement cpsEl = o.get("checkpoints");
        if (cpsEl != null && !cpsEl.isJsonNull()) {
            if (!cpsEl.isJsonArray()) throw new IllegalArgumentException("checkpoints 不是数组");
            for (JsonElement e : cpsEl.getAsJsonArray()) m.checkpoints.add(xyz(e, "checkpoints"));
        }

        JsonElement palEl = o.get("palette");
        if (palEl != null && palEl.isJsonObject()) {
            for (var e : palEl.getAsJsonObject().entrySet()) {
                String k = e.getKey();
                if (k.length() != 1) throw new IllegalArgumentException("palette 键必须是单个字符: " + k);
                if (!e.getValue().isJsonPrimitive()) throw new IllegalArgumentException("palette 值不对: " + k);
                m.palette.put(k.charAt(0), e.getValue().getAsString());
            }
        }
        JsonElement layersEl = o.get("layers");
        if (layersEl == null || !layersEl.isJsonArray() || layersEl.getAsJsonArray().isEmpty())
            throw new IllegalArgumentException("缺少 layers");
        for (JsonElement le : layersEl.getAsJsonArray()) {
            if (!le.isJsonArray()) throw new IllegalArgumentException("layers 格式不对");
            List<String> rows = new ArrayList<>();
            for (JsonElement re : le.getAsJsonArray()) {
                if (!re.isJsonPrimitive() || !re.getAsJsonPrimitive().isString())
                    throw new IllegalArgumentException("layers 行格式不对");
                rows.add(re.getAsString());
            }
            m.layers.add(rows);
        }
        int sx, sy, sz;
        JsonElement sizeEl = o.get("size");
        if (sizeEl != null && !sizeEl.isJsonNull()) {
            int[] size = xyz(sizeEl, "size");
            sx = size[0];
            sy = size[1];
            sz = size[2];
        } else {
            sy = m.layers.size();
            sz = m.layers.get(0).size();
            sx = sz == 0 || m.layers.get(0).get(0) == null ? 0 : m.layers.get(0).get(0).length();
        }
        if (sx <= 0 || sy <= 0 || sz <= 0) throw new IllegalArgumentException("size 不合法");
        if (sx > MAX_SX || sy > MAX_SY || sz > MAX_SZ)
            throw new IllegalArgumentException("地图太大：" + sx + "×" + sy + "×" + sz + "，最大只能 "
                    + MAX_SX + "×" + MAX_SY + "×" + MAX_SZ);
        if (m.layers.size() != sy)
            throw new IllegalArgumentException("layers 层数 " + m.layers.size() + " != sy " + sy);
        for (int y = 0; y < sy; y++) {
            List<String> layer = m.layers.get(y);
            if (layer.size() != sz)
                throw new IllegalArgumentException("第 " + y + " 层行数 " + layer.size() + " != sz " + sz);
            for (int z = 0; z < sz; z++) {
                int len = layer.get(z).length();
                if (len != sx)
                    throw new IllegalArgumentException("第 " + y + " 层第 " + z + " 行长度 " + len + " != sx " + sx);
            }
        }
        Map<Character, BlockData> data = new HashMap<>();
        List<String> bad = new ArrayList<>();
        boolean moreBad = false;
        for (var e : m.palette.entrySet()) {
            try {
                data.put(e.getKey(), blockData(e.getValue()));
            } catch (RuntimeException ex) {
                String base = ParkourFormats.baseOf(e.getValue());
                if (base.isEmpty()) base = String.valueOf(e.getValue());
                if (bad.contains(base)) continue;
                if (bad.size() < 5) bad.add(base);
                else moreBad = true;
            }
        }
        if (!bad.isEmpty() && !lenient)
            throw new IllegalArgumentException("不支持的方块：" + String.join("、", bad) + (moreBad ? " 等" : ""));
        int blocks = 0;
        for (int y = 0; y < sy; y++) {
            List<String> layer = m.layers.get(y);
            for (int z = 0; z < sz; z++) {
                String row = layer.get(z);
                for (int x = 0; x < sx; x++) {
                    char ch = row.charAt(x);
                    if (ch == '.' || ch == ' ') continue;
                    BlockData bd = data.get(ch);
                    if (bd == null) {
                        if (lenient) continue;
                        throw new IllegalArgumentException("第 " + y + " 层第 " + z + " 行有未定义的字符: " + ch);
                    }
                    if (!bd.getMaterial().isAir() && ++blocks > MAX_BLOCKS)
                        throw new IllegalArgumentException("方块太多：超过 " + MAX_BLOCKS + " 个");
                }
            }
        }
        checkBounds("start", start, sx, sy, sz);
        checkBounds("finish", finish, sx, sy, sz);
        for (int i = 0; i < m.checkpoints.size(); i++)
            checkBounds("checkpoints[" + i + "]", m.checkpoints.get(i), sx, sy, sz);
        return m;
    }

    private static void checkBounds(String name, int[] p, int sx, int sy, int sz) {
        if (p[0] < 0 || p[0] >= sx || p[1] < 0 || p[1] >= sy || p[2] < 0 || p[2] >= sz)
            throw new IllegalArgumentException(name + " 超出地图范围: " + p[0] + "," + p[1] + "," + p[2]);
    }

    private static String reqString(JsonObject o, String k) {
        if (!o.has(k) || o.get(k).isJsonNull()) throw new IllegalArgumentException("缺少 " + k);
        JsonElement e = o.get(k);
        if (!e.isJsonPrimitive()) throw new IllegalArgumentException(k + " 不是字符串");
        return e.getAsString();
    }

    private static int[] xyz(JsonElement e, String what) {
        if (e == null || !e.isJsonArray()) throw new IllegalArgumentException(what + " 格式不对");
        JsonArray a = e.getAsJsonArray();
        if (a.size() != 3) throw new IllegalArgumentException(what + " 需要 3 个数");
        int[] out = new int[3];
        for (int i = 0; i < 3; i++) {
            JsonElement v = a.get(i);
            if (!v.isJsonPrimitive() || !v.getAsJsonPrimitive().isNumber())
                throw new IllegalArgumentException(what + " 不是数字: " + v);
            double d = v.getAsDouble();
            if (d != Math.rint(d) || d < Integer.MIN_VALUE || d > Integer.MAX_VALUE)
                throw new IllegalArgumentException(what + " 不是整数: " + v);
            out[i] = (int) d;
        }
        return out;
    }
}
