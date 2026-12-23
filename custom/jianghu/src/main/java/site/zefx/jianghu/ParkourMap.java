package site.zefx.jianghu;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 一张跑酷地图的数据（来自 jar 里的 parkour/maps/*.json），坐标都是地图局部方块坐标。
 * 格式见 docs/parkour-maps.md。
 */
final class ParkourMap {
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

    static ParkourMap parse(String json) {
        JsonObject o = JsonParser.parseString(json).getAsJsonObject();
        String id = reqString(o, "id");
        String name = reqString(o, "name");
        String difficulty = o.has("difficulty") ? o.get("difficulty").getAsString() : "";
        String description = o.has("description") ? o.get("description").getAsString() : "";
        List<String> tags = new ArrayList<>();
        if (o.has("tags") && o.get("tags").isJsonArray()) {
            for (JsonElement e : o.getAsJsonArray("tags")) tags.add(e.getAsString());
        }
        float yaw = o.has("spawn_yaw") && !o.get("spawn_yaw").isJsonNull() ? o.get("spawn_yaw").getAsFloat() : 0f;
        int limit = o.has("time_limit") && !o.get("time_limit").isJsonNull() ? Math.max(0, o.get("time_limit").getAsInt()) : 0;
        int[] start = xyz(o.get("start"));
        int[] finish = xyz(o.get("finish"));
        ParkourMap m = new ParkourMap(id, name, difficulty, tags, description, start, finish, yaw, limit);

        JsonArray cps = o.getAsJsonArray("checkpoints");
        if (cps != null) for (JsonElement e : cps) m.checkpoints.add(xyz(e));

        if (o.has("palette") && o.get("palette").isJsonObject()) {
            for (var e : o.getAsJsonObject("palette").entrySet()) {
                String k = e.getKey();
                if (!k.isEmpty()) m.palette.put(k.charAt(0), e.getValue().getAsString());
            }
        }
        JsonArray layers = o.getAsJsonArray("layers");
        if (layers == null || layers.isEmpty()) throw new IllegalArgumentException("缺少 layers");
        for (JsonElement le : layers) {
            if (!le.isJsonArray()) throw new IllegalArgumentException("layers 格式不对");
            List<String> rows = new ArrayList<>();
            for (JsonElement re : le.getAsJsonArray()) rows.add(re.getAsString());
            m.layers.add(rows);
        }
        return m;
    }

    private static String reqString(JsonObject o, String k) {
        if (!o.has(k) || o.get(k).isJsonNull()) throw new IllegalArgumentException("缺少 " + k);
        return o.get(k).getAsString();
    }

    private static int[] xyz(JsonElement e) {
        if (e == null || !e.isJsonArray()) throw new IllegalArgumentException("坐标格式不对");
        JsonArray a = e.getAsJsonArray();
        if (a.size() < 3) throw new IllegalArgumentException("坐标需要 3 个数");
        return new int[]{a.get(0).getAsInt(), a.get(1).getAsInt(), a.get(2).getAsInt()};
    }
}
