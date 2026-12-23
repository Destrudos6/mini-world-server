package site.zefx.jianghu;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParseException;
import com.google.gson.JsonParser;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;

/**
 * 外部跑酷地图的识别与转换（纯 JDK/Gson，不碰 Bukkit，可以在异步线程跑）：
 * JSON 跑酷地图（清洗危险方块）、Sponge .schem v2/v3、原版结构 .nbt、Litematica .litematic。
 * 方块地图统一转成 palette（单字符 → 方块状态字符串）+ layers 并裁掉四周空边界；
 * 危险方块和液体转成空气并计入警告；方块实体的内容不读取、不保留。
 */
final class ParkourFormats {
    static final int MAX_DOWNLOAD = 8 * 1024 * 1024;
    static final Gson GSON = new GsonBuilder().disableHtmlEscaping().create();
    static final Gson PRETTY = new GsonBuilder().disableHtmlEscaping().setPrettyPrinting().create();

    private ParkourFormats() {
    }

    static final class ImportError extends Exception {
        ImportError(String message) {
            super(message);
        }
    }

    enum Kind {AIR, KEEP, DANGEROUS, LIQUID}

    static final class Norm {
        final String block;   // 规范化后的方块字符串（带状态）
        final String base;    // 不带命名空间、属性的方块 id
        final Kind kind;
        final boolean waterloggedRemoved;

        Norm(String block, String base, Kind kind, boolean waterloggedRemoved) {
            this.block = block;
            this.base = base;
            this.kind = kind;
            this.waterloggedRemoved = waterloggedRemoved;
        }
    }

    static final class Converted {
        String format;
        int sx, sy, sz;
        Map<Character, String> palette = new LinkedHashMap<>();
        List<List<String>> layers = new ArrayList<>();
        String warning;
    }

    static final class Prepared {
        final JsonObject json;
        final Converted converted;
        final String warning;

        Prepared(JsonObject json, Converted converted, String warning) {
            this.json = json;
            this.converted = converted;
            this.warning = warning;
        }

        boolean isJson() {
            return json != null;
        }
    }

    // ---------- 方块分类 ----------
    private static final Set<String> AIR = Set.of("air", "cave_air", "void_air", "structure_void");
    private static final Set<String> DANGEROUS = Set.of(
            "command_block", "chain_command_block", "repeating_command_block", "structure_block", "jigsaw",
            "spawner", "trial_spawner", "vault", "moving_piston", "piston", "sticky_piston", "piston_head",
            "tnt", "respawn_anchor", "end_crystal", "dispenser", "dropper",
            "nether_portal", "end_portal", "end_gateway", "fire", "soul_fire");
    private static final Set<String> LIQUID = Set.of("water", "lava", "flowing_water", "flowing_lava", "bubble_column");

    static String baseOf(String block) {
        if (block == null) return "";
        String s = block.trim();
        int br = s.indexOf('[');
        if (br >= 0) s = s.substring(0, br).trim();
        return s;
    }

    static Norm normalizeBlock(String raw) throws ImportError {
        if (raw == null) throw new ImportError("方块名为空");
        String s = raw.trim();
        if (s.isEmpty()) throw new ImportError("方块名为空");
        if (s.length() > 512) throw new ImportError("方块状态太长：" + s.substring(0, 40) + "…");
        String props = null;
        int br = s.indexOf('[');
        if (br >= 0) {
            if (!s.endsWith("]")) throw new ImportError("方块状态格式不对：" + s);
            props = s.substring(br + 1, s.length() - 1);
            s = s.substring(0, br).trim();
            if (s.isEmpty()) throw new ImportError("方块状态格式不对：" + raw);
        }
        if (s.indexOf(':') < 0) s = "minecraft:" + s;
        s = s.toLowerCase(Locale.ROOT);
        String base = s.substring(s.indexOf(':') + 1);
        if (base.isEmpty()) throw new ImportError("方块名格式不对：" + raw);
        TreeMap<String, String> kv = new TreeMap<>();
        boolean wlRemoved = false;
        if (props != null && !props.isBlank()) {
            for (String p : props.split(",")) {
                String t = p.trim();
                if (t.isEmpty()) continue;
                int eq = t.indexOf('=');
                if (eq <= 0 || eq == t.length() - 1) throw new ImportError("方块状态格式不对：" + raw);
                String k = t.substring(0, eq).trim().toLowerCase(Locale.ROOT);
                String v = t.substring(eq + 1).trim();
                if (k.equals("waterlogged")) {
                    if (v.equalsIgnoreCase("true")) wlRemoved = true;
                    continue;
                }
                kv.put(k, v);
            }
        }
        StringBuilder sb = new StringBuilder(s);
        if (!kv.isEmpty()) {
            sb.append('[');
            boolean first = true;
            for (var e : kv.entrySet()) {
                if (!first) sb.append(',');
                first = false;
                sb.append(e.getKey()).append('=').append(e.getValue());
            }
            sb.append(']');
        }
        Kind kind = AIR.contains(base) ? Kind.AIR : DANGEROUS.contains(base) ? Kind.DANGEROUS
                : LIQUID.contains(base) ? Kind.LIQUID : Kind.KEEP;
        return new Norm(sb.toString(), base, kind, wlRemoved);
    }

    static String warning(Map<String, Integer> removed, int waterlogged) {
        int total = 0;
        for (int v : removed.values()) total += v;
        List<String> parts = new ArrayList<>();
        if (total > 0) {
            StringBuilder sb = new StringBuilder("已移除 ").append(total).append(" 个危险/液体方块（");
            boolean first = true;
            for (var e : removed.entrySet()) {
                if (!first) sb.append("、");
                first = false;
                sb.append(e.getKey()).append("×").append(e.getValue());
            }
            sb.append("）");
            parts.add(sb.toString());
        }
        if (waterlogged > 0) parts.add("已清除 " + waterlogged + " 处含水状态");
        return parts.isEmpty() ? null : String.join("；", parts);
    }

    // ---------- 文本清洗 ----------
    static String cleanText(String raw, int max) {
        if (raw == null) return "";
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < raw.length(); i++) {
            char c = raw.charAt(i);
            if ((c == '§' || c == '&') && i + 1 < raw.length() && isFormatCode(raw.charAt(i + 1))) {
                i++;
                continue;
            }
            if (Character.isISOControl(c) || Character.isSurrogate(c) || Character.getType(c) == Character.FORMAT) continue;
            sb.append(c);
        }
        String s = sb.toString().trim();
        if (s.codePointCount(0, s.length()) > Math.max(1, max)) s = s.substring(0, s.offsetByCodePoints(0, Math.max(1, max)));
        return s;
    }

    private static boolean isFormatCode(char c) {
        return "0123456789abcdefklmnorxABCDEFKLMNORX".indexOf(c) >= 0;
    }

    static String sanitizeMapId(String raw) {
        String s = raw == null ? "" : raw.trim().toLowerCase(Locale.ROOT);
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < s.length() && sb.length() < 40; i++) {
            char c = s.charAt(i);
            if ((c >= 'a' && c <= 'z') || (c >= '0' && c <= '9') || c == '_' || c == '-') sb.append(c);
        }
        String out = sb.toString();
        return out.isEmpty() ? "imported" : out;
    }

    static String normalizeDifficulty(Object raw) {
        String s = raw instanceof String str ? cleanText(str, 8) : "";
        return ("入门".equals(s) || "高手".equals(s) || "进阶".equals(s)) ? s : "进阶";
    }

    // ---------- 入口：识别格式 ----------
    static Prepared prepare(byte[] bytes) throws ImportError {
        if (bytes == null || bytes.length == 0) throw new ImportError("文件是空的");
        if (bytes.length >= 3 && (bytes[0] & 0xFF) == 0xEF && (bytes[1] & 0xFF) == 0xBB && (bytes[2] & 0xFF) == 0xBF)
            bytes = Arrays.copyOfRange(bytes, 3, bytes.length);
        if (isJson(bytes)) {
            String text = new String(bytes, StandardCharsets.UTF_8);
            JsonElement el;
            try {
                el = JsonParser.parseString(text);
            } catch (JsonParseException | IllegalStateException e) {
                throw new ImportError("JSON 格式不对（解析失败）");
            }
            if (el == null || !el.isJsonObject()) throw new ImportError("JSON 根不是对象（不是跑酷地图 JSON）");
            return prepareJson(el.getAsJsonObject());
        }
        if (bytes.length >= 2 && (bytes[0] & 0xFF) == 0x1F && (bytes[1] & 0xFF) == 0x8B) {
            Map<String, Object> root;
            try {
                root = ParkourNbt.parseGzip(bytes);
            } catch (IOException e) {
                throw new ImportError(e.getMessage());
            }
            return prepareNbt(root);
        }
        if (bytes.length >= 4 && bytes[0] == 'P' && bytes[1] == 'K' && bytes[2] == 3 && bytes[3] == 4)
            throw new ImportError("这是压缩包（zip），不支持整张世界或整合包；请解压后单独上传地图文件");
        String head = new String(bytes, 0, Math.min(bytes.length, 512), StandardCharsets.UTF_8).trim().toLowerCase(Locale.ROOT);
        if (head.startsWith("<!doctype") || head.startsWith("<html") || head.startsWith("<head") || head.startsWith("<body") || head.startsWith("<?xml"))
            throw new ImportError("这是网页的内容，不是地图文件；请填直接下载文件的链接");
        throw new ImportError("无法识别的文件格式（只支持 .json 跑酷地图、Sponge .schem v2/v3、原版结构 .nbt、Litematica .litematic）");
    }

    private static boolean isJson(byte[] b) {
        int i = 0;
        while (i < b.length && (b[i] == ' ' || b[i] == '\t' || b[i] == '\r' || b[i] == '\n')) i++;
        return i < b.length && b[i] == '{';
    }

    private static Prepared prepareNbt(Map<String, Object> root) throws ImportError {
        Map<String, Object> sch = ParkourNbt.map(root.get("Schematic"));
        if (sch != null) {
            if (!ParkourNbt.isNumber(sch.get("Version"))) throw new ImportError("Sponge v3 文件缺少 Version");
            int ver = ParkourNbt.i32(sch.get("Version"), -1);
            if (ver != 3) throw new ImportError("Sponge 地图版本不支持（只支持 v2 / v3，实际 Version=" + ver + "）");
            Converted c = readSponge(sch, true);
            return new Prepared(null, c, c.warning);
        }
        Object verO = root.get("Version");
        if (ParkourNbt.isNumber(verO) && ParkourNbt.i32(verO, -1) == 3 && ParkourNbt.map(root.get("Blocks")) != null) {
            Converted c = readSponge(root, true);
            return new Prepared(null, c, c.warning);
        }
        if (ParkourNbt.isNumber(verO) && ParkourNbt.i32(verO, -1) == 2 && root.get("Palette") != null && root.get("BlockData") != null) {
            Converted c = readSponge(root, false);
            return new Prepared(null, c, c.warning);
        }
        if (root.get("Regions") != null && (root.get("MinecraftDataVersion") != null || root.get("Metadata") != null)) {
            Converted c = readLitematic(root);
            return new Prepared(null, c, c.warning);
        }
        if (root.get("size") != null && (root.get("palette") != null || root.get("palettes") != null) && root.get("blocks") != null) {
            Converted c = readStructure(root);
            return new Prepared(null, c, c.warning);
        }
        if (root.get("Materials") != null && root.get("Blocks") != null)
            throw new ImportError("不支持旧版 MCEdit .schematic，请用 WorldEdit / FAWE 另存为 Sponge .schem（v2 或 v3）");
        if (ParkourNbt.isNumber(verO) && ParkourNbt.i32(verO, -1) == 1)
            throw new ImportError("不支持 Sponge v1 格式，请另存为 Sponge v2 或 v3");
        throw new ImportError("无法识别的 NBT 文件（支持 Sponge .schem v2/v3、原版结构 .nbt、Litematica .litematic）");
    }

    // ---------- JSON 跑酷地图：清洗方块表 ----------
    private static Prepared prepareJson(JsonObject o) throws ImportError {
        if (!o.has("palette") || !o.get("palette").isJsonObject()) throw new ImportError("不是跑酷地图 JSON：缺少 palette");
        if (!o.has("layers") || !o.get("layers").isJsonArray()) throw new ImportError("不是跑酷地图 JSON：缺少 layers");
        JsonObject pal = o.getAsJsonObject("palette");
        JsonObject newPal = new JsonObject();
        Map<Character, String> replaced = new LinkedHashMap<>();
        Map<Character, Boolean> waterlogged = new LinkedHashMap<>();
        for (Map.Entry<String, JsonElement> e : pal.entrySet()) {
            String k = e.getKey();
            if (k.length() != 1) throw new ImportError("palette 键必须是单个字符：" + k);
            JsonElement v = e.getValue();
            if (v == null || !v.isJsonPrimitive() || !v.getAsJsonPrimitive().isString())
                throw new ImportError("palette 值不对：" + k);
            Norm nb = normalizeBlock(v.getAsString());
            char c = k.charAt(0);
            if (nb.kind == Kind.AIR) {
                newPal.addProperty(k, "minecraft:air");
            } else if (nb.kind == Kind.DANGEROUS || nb.kind == Kind.LIQUID) {
                newPal.addProperty(k, "minecraft:air");
                replaced.put(c, nb.base);
            } else {
                newPal.addProperty(k, nb.block);
                if (nb.waterloggedRemoved) waterlogged.put(c, true);
            }
        }
        Map<String, Integer> removed = new LinkedHashMap<>();
        int wl = 0;
        if (!replaced.isEmpty() || !waterlogged.isEmpty()) {
            for (JsonElement le : o.getAsJsonArray("layers")) {
                if (!le.isJsonArray()) continue;
                for (JsonElement re : le.getAsJsonArray()) {
                    if (!re.isJsonPrimitive() || !re.getAsJsonPrimitive().isString()) continue;
                    String row = re.getAsString();
                    for (int i = 0; i < row.length(); i++) {
                        char c = row.charAt(i);
                        String base = replaced.get(c);
                        if (base != null) removed.merge(base, 1, Integer::sum);
                        if (waterlogged.containsKey(c)) wl++;
                    }
                }
            }
        }
        o.add("palette", newPal);
        if (o.has("name") && o.get("name").isJsonPrimitive()) o.addProperty("name", cleanText(o.get("name").getAsString(), 16));
        if (o.has("description") && o.get("description").isJsonPrimitive())
            o.addProperty("description", cleanText(o.get("description").getAsString(), 120));
        if (o.has("tags") && o.get("tags").isJsonArray()) {
            JsonArray nt = new JsonArray();
            for (JsonElement t : o.getAsJsonArray("tags")) {
                if (nt.size() >= 4) break;
                if (!t.isJsonPrimitive()) continue;
                String s = cleanText(t.getAsString(), 12);
                if (!s.isEmpty()) nt.add(s);
            }
            o.add("tags", nt);
        }
        return new Prepared(o, null, warning(removed, wl));
    }

    // ---------- 方块地图：通用的两遍扫描转换 ----------
    @FunctionalInterface
    private interface CellConsumer {
        void accept(int x, int y, int z, Norm nb) throws ImportError;
    }

    @FunctionalInterface
    private interface CellSource {
        void forEach(CellConsumer c) throws ImportError;
    }

    private static final class CharAllocator {
        private int ascii = 33;
        private int cp = 0x00A1;

        char next() throws ImportError {
            while (ascii <= 126) {
                char c = (char) ascii++;
                if (c != '.') return c;
            }
            while (cp <= 0xD7FF) {
                int c = cp++;
                if (c == '.' || c == 32 || Character.isISOControl(c)) continue;
                int t = Character.getType(c);
                if (t == Character.SURROGATE || t == Character.FORMAT || t == Character.PRIVATE_USE || t == Character.UNASSIGNED
                        || t == Character.SPACE_SEPARATOR || t == Character.LINE_SEPARATOR || t == Character.PARAGRAPH_SEPARATOR) continue;
                return (char) c;
            }
            throw new ImportError("方块种类太多，无法分配字符");
        }
    }

    private static Converted convert(CellSource source) throws ImportError {
        long[] bb = {Long.MAX_VALUE, Long.MAX_VALUE, Long.MAX_VALUE, Long.MIN_VALUE, Long.MIN_VALUE, Long.MIN_VALUE};
        int[] kept = {0};
        Map<String, Integer> removed = new LinkedHashMap<>();
        int[] wl = {0};
        source.forEach((x, y, z, nb) -> {
            if (nb.kind == Kind.KEEP) {
                if (++kept[0] > ParkourMap.MAX_BLOCKS)
                    throw new ImportError("方块太多：超过 " + ParkourMap.MAX_BLOCKS + " 个");
                if (x < bb[0]) bb[0] = x;
                if (y < bb[1]) bb[1] = y;
                if (z < bb[2]) bb[2] = z;
                if (x > bb[3]) bb[3] = x;
                if (y > bb[4]) bb[4] = y;
                if (z > bb[5]) bb[5] = z;
                if (nb.waterloggedRemoved) wl[0]++;
            } else if (nb.kind == Kind.DANGEROUS || nb.kind == Kind.LIQUID) {
                removed.merge(nb.base, 1, Integer::sum);
            }
        });
        if (kept[0] == 0) throw new ImportError("地图里没有可用的方块（全是空气或被过滤的危险方块）");
        long sxL = bb[3] - bb[0] + 1, syL = bb[4] - bb[1] + 1, szL = bb[5] - bb[2] + 1;
        if (sxL > ParkourMap.MAX_SX || syL > ParkourMap.MAX_SY || szL > ParkourMap.MAX_SZ)
            throw new ImportError("地图太大：" + sxL + "×" + syL + "×" + szL + "，最大只能 "
                    + ParkourMap.MAX_SX + "×" + ParkourMap.MAX_SY + "×" + ParkourMap.MAX_SZ);
        if (syL >= ParkourMap.MAX_SY)
            throw new ImportError("地图太高：最高方块已到第 " + ParkourMap.MAX_SY + " 层，顶部需要留一层空气，最高只能 "
                    + (ParkourMap.MAX_SY - 1) + " 层");
        // 与地图生成器一致：最高方块上方多留一层全空气，玩家才能站在最高层设起点/终点
        int sx = (int) sxL, sy = (int) syL + 1, sz = (int) szL;
        final int fsx = sx, fsy = sy, fsz = sz;
        final int minX = (int) bb[0], minY = (int) bb[1], minZ = (int) bb[2];
        char[] grid = new char[fsx * fsy * fsz];
        Arrays.fill(grid, '.');
        Map<String, Character> toChar = new LinkedHashMap<>();
        Map<Character, String> palette = new LinkedHashMap<>();
        CharAllocator alloc = new CharAllocator();
        source.forEach((x, y, z, nb) -> {
            if (nb.kind != Kind.KEEP) return;
            Character c = toChar.get(nb.block);
            if (c == null) {
                char ch = alloc.next();
                c = ch;
                toChar.put(nb.block, ch);
                palette.put(ch, nb.block);
            }
            grid[(((y - minY) * fsz) + (z - minZ)) * fsx + (x - minX)] = c;
        });
        Converted out = new Converted();
        out.sx = fsx;
        out.sy = fsy;
        out.sz = fsz;
        out.palette = palette;
        for (int y = 0; y < fsy; y++) {
            List<String> rows = new ArrayList<>(fsz);
            for (int z = 0; z < fsz; z++) {
                int off = ((y * fsz) + z) * fsx;
                rows.add(new String(grid, off, fsx));
            }
            out.layers.add(rows);
        }
        out.warning = warning(removed, wl[0]);
        return out;
    }

    private static int dim(Map<String, Object> m, String key, String label) throws ImportError {
        Object v = m.get(key);
        if (!ParkourNbt.isNumber(v)) throw new ImportError(label + "缺少 " + key);
        int d;
        if (v instanceof Short s) d = s & 0xFFFF;
        else if (v instanceof Byte b) d = b & 0xFF;
        else d = ParkourNbt.i32(v, -1);
        if (d <= 0) throw new ImportError(label + key + " 不合法：" + d);
        return d;
    }

    private static int num(Object o, String what) throws ImportError {
        if (!ParkourNbt.isNumber(o)) throw new ImportError(what + " 不是数字");
        return ParkourNbt.i32(o, 0);
    }

    private static long numLong(Object o, String what) throws ImportError {
        if (!ParkourNbt.isNumber(o)) throw new ImportError(what + " 不是数字");
        if (o instanceof Double || o instanceof Float) {
            double d = ((Number) o).doubleValue();
            if (!Double.isFinite(d) || d != Math.rint(d)) throw new ImportError(what + " 不是整数");
            return (long) d;
        }
        return ((Number) o).longValue();
    }

    // ---------- Sponge v2 / v3 ----------
    private static Converted readSponge(Map<String, Object> sch, boolean v3) throws ImportError {
        String label = v3 ? "Sponge v3 文件" : "Sponge v2 文件";
        int w = dim(sch, "Width", label), h = dim(sch, "Height", label), l = dim(sch, "Length", label);
        Map<String, Object> paletteMap;
        byte[] data;
        if (v3) {
            Map<String, Object> blocks = ParkourNbt.map(sch.get("Blocks"));
            if (blocks == null) throw new ImportError("Sponge v3 文件缺少 Blocks");
            paletteMap = ParkourNbt.map(blocks.get("Palette"));
            data = ParkourNbt.bytes(blocks.get("Data"));
        } else {
            paletteMap = ParkourNbt.map(sch.get("Palette"));
            data = ParkourNbt.bytes(sch.get("BlockData"));
        }
        if (paletteMap == null || data == null) throw new ImportError(label + "缺少 Palette 或方块数据");
        if (w > 8_000_000 || h > 8_000_000 || l > 8_000_000 || (long) w * h > 8_000_000L / l)
            throw new ImportError("地图太大：原始范围 " + w + "×" + h + "×" + l + "，请裁剪后再导入（最大 "
                    + ParkourMap.MAX_SX + "×" + ParkourMap.MAX_SY + "×" + ParkourMap.MAX_SZ + "）");
        long volume = (long) w * h * l;
        if (volume > data.length) throw new ImportError("方块数据不完整（长度不对）");
        Norm[] pals = new Norm[0];
        int maxId = -1;
        Map<Integer, Norm> byId = new LinkedHashMap<>();
        for (var e : paletteMap.entrySet()) {
            if (!ParkourNbt.isNumber(e.getValue())) throw new ImportError("Palette 编号不是数字：" + e.getKey());
            int id = ParkourNbt.i32(e.getValue(), -1);
            if (id < 0 || id > 65535) throw new ImportError("Palette 编号不合法：" + id);
            byId.put(id, normalizeBlock(e.getKey()));
            if (id > maxId) maxId = id;
        }
        if (maxId < 0) throw new ImportError("Palette 是空的");
        pals = new Norm[maxId + 1];
        for (var e : byId.entrySet()) pals[e.getKey()] = e.getValue();
        final Norm[] fpals = pals;
        CellSource src = sink -> {
            int p = 0;
            for (long idx = 0; idx < volume; idx++) {
                int val = 0, shift = 0;
                while (true) {
                    if (shift >= 35) throw new ImportError("方块数据损坏（数字太长）");
                    if (p >= data.length) throw new ImportError("方块数据不完整（长度不对）");
                    int b = data[p++] & 0xFF;
                    val |= (b & 0x7F) << shift;
                    if ((b & 0x80) == 0) break;
                    shift += 7;
                }
                if (val < 0 || val >= fpals.length || fpals[val] == null)
                    throw new ImportError("方块数据引用了不存在的 Palette 编号：" + val);
                long rest = idx / w;
                int x = (int) (idx % w);
                int z = (int) (rest % l);
                int y = (int) (rest / l);
                sink.accept(x, y, z, fpals[val]);
            }
            if (p != data.length) throw new ImportError("方块数据长度不对（有多余数据）");
        };
        Converted c = convert(src);
        c.format = v3 ? "Sponge v3" : "Sponge v2";
        return c;
    }

    // ---------- 原版结构 .nbt ----------
    private static Norm[] parsePaletteList(List<Object> list, String label) throws ImportError {
        if (list == null || list.isEmpty()) throw new ImportError(label + "缺少方块表（palette 为空）");
        if (list.size() > 65536) throw new ImportError(label + "方块种类太多");
        Norm[] pals = new Norm[list.size()];
        for (int i = 0; i < list.size(); i++) {
            Map<String, Object> c = ParkourNbt.map(list.get(i));
            if (c == null) throw new ImportError(label + " palette 第 " + i + " 项格式不对");
            String name = ParkourNbt.string(c.get("Name"));
            if (name == null || name.isBlank()) throw new ImportError(label + " palette 第 " + i + " 项缺少 Name");
            StringBuilder raw = new StringBuilder(name.trim());
            Map<String, Object> props = ParkourNbt.map(c.get("Properties"));
            if (props != null && !props.isEmpty()) {
                TreeMap<String, String> sorted = new TreeMap<>();
                for (var e : props.entrySet()) {
                    Object v = e.getValue();
                    sorted.put(e.getKey().trim().toLowerCase(Locale.ROOT),
                            v instanceof String s ? s.trim() : String.valueOf(v));
                }
                raw.append('[');
                boolean first = true;
                for (var e : sorted.entrySet()) {
                    if (!first) raw.append(',');
                    first = false;
                    raw.append(e.getKey()).append('=').append(e.getValue());
                }
                raw.append(']');
            }
            try {
                pals[i] = normalizeBlock(raw.toString());
            } catch (ImportError e) {
                throw new ImportError(label + " palette 第 " + i + " 项：" + e.getMessage());
            }
        }
        return pals;
    }

    private static Converted readStructure(Map<String, Object> root) throws ImportError {
        List<Object> sizeL = ParkourNbt.list(root.get("size"));
        if (sizeL == null || sizeL.size() != 3) throw new ImportError("原版结构文件缺少 size");
        int[] size = new int[3];
        for (int i = 0; i < 3; i++) {
            size[i] = num(sizeL.get(i), "原版结构 size");
            if (size[i] <= 0) throw new ImportError("原版结构 size 不合法：" + size[i]);
        }
        List<Object> palList = ParkourNbt.list(root.get("palette"));
        if (palList == null || palList.isEmpty()) {
            List<Object> plurals = ParkourNbt.list(root.get("palettes"));
            if (plurals != null) for (Object o : plurals) {
                List<Object> l = ParkourNbt.list(o);
                if (l != null && !l.isEmpty()) {
                    palList = l;
                    break;
                }
            }
        }
        if (palList == null) throw new ImportError("原版结构文件缺少 palette");
        Norm[] pals = parsePaletteList(palList, "原版结构");
        List<Object> blocks = ParkourNbt.list(root.get("blocks"));
        if (blocks == null) throw new ImportError("原版结构文件缺少 blocks");
        final List<Object> fblocks = blocks;
        CellSource src = sink -> {
            for (Object bo : fblocks) {
                Map<String, Object> b = ParkourNbt.map(bo);
                if (b == null) throw new ImportError("原版结构 blocks 格式不对");
                List<Object> pos = ParkourNbt.list(b.get("pos"));
                if (pos == null || pos.size() != 3) throw new ImportError("原版结构方块缺少 pos");
                int x = num(pos.get(0), "方块 pos"), y = num(pos.get(1), "方块 pos"), z = num(pos.get(2), "方块 pos");
                int state = num(b.get("state"), "方块 state");
                if (x < 0 || x >= size[0] || y < 0 || y >= size[1] || z < 0 || z >= size[2])
                    throw new ImportError("原版结构方块坐标超出范围：" + x + "," + y + "," + z);
                if (state < 0 || state >= pals.length)
                    throw new ImportError("原版结构方块引用了不存在的 palette 编号：" + state);
                sink.accept(x, y, z, pals[state]);
            }
        };
        Converted c = convert(src);
        c.format = "原版结构 .nbt";
        return c;
    }

    // ---------- Litematica .litematic ----------
    private static final long LITEMATIC_COORD_LIMIT = 30_000_000L;

    private static final class Region {
        final int minX, minY, minZ, sx, sy, sz, bits;
        final Norm[] pals;
        final long[] longs;

        Region(int minX, int minY, int minZ, int sx, int sy, int sz, Norm[] pals, long[] longs, int bits) {
            this.minX = minX;
            this.minY = minY;
            this.minZ = minZ;
            this.sx = sx;
            this.sy = sy;
            this.sz = sz;
            this.pals = pals;
            this.longs = longs;
            this.bits = bits;
        }
    }

    private static Converted readLitematic(Map<String, Object> root) throws ImportError {
        Map<String, Object> regions = ParkourNbt.map(root.get("Regions"));
        if (regions == null || regions.isEmpty()) throw new ImportError("Litematic 文件里没有区域（Regions）");
        List<Region> list = new ArrayList<>();
        long totalVol = 0;
        for (var e : regions.entrySet()) {
            Map<String, Object> reg = ParkourNbt.map(e.getValue());
            if (reg == null) continue;
            Map<String, Object> pos = ParkourNbt.map(reg.get("Position"));
            Map<String, Object> size = ParkourNbt.map(reg.get("Size"));
            if (pos == null || size == null) throw new ImportError("Litematic 区域「" + e.getKey() + "」缺少 Position 或 Size");
            long px = numLong(pos.get("x"), "Position.x"), py = numLong(pos.get("y"), "Position.y"), pz = numLong(pos.get("z"), "Position.z");
            long rx = numLong(size.get("x"), "Size.x"), ry = numLong(size.get("y"), "Size.y"), rz = numLong(size.get("z"), "Size.z");
            if (rx == 0 || ry == 0 || rz == 0) throw new ImportError("Litematic 区域「" + e.getKey() + "」尺寸为 0");
            if (rx == Long.MIN_VALUE || ry == Long.MIN_VALUE || rz == Long.MIN_VALUE)
                throw new ImportError("Litematic 区域「" + e.getKey() + "」尺寸不合法");
            if (px < -LITEMATIC_COORD_LIMIT || px > LITEMATIC_COORD_LIMIT
                    || py < -LITEMATIC_COORD_LIMIT || py > LITEMATIC_COORD_LIMIT
                    || pz < -LITEMATIC_COORD_LIMIT || pz > LITEMATIC_COORD_LIMIT)
                throw new ImportError("Litematic 区域「" + e.getKey() + "」坐标超出范围");
            long ax = Math.abs(rx), ay = Math.abs(ry), az = Math.abs(rz);
            long vol;
            if (ax > 8_000_000L || ay > 8_000_000L || az > 8_000_000L || ax > 8_000_000L / ay) {
                vol = -1;
            } else {
                long area = ax * ay;
                vol = az > 8_000_000L / area ? -1 : area * az;
            }
            if (vol <= 0)
                throw new ImportError("Litematic 区域「" + e.getKey() + "」尺寸不合法或太大");
            totalVol += vol;
            if (totalVol > 8_000_000L)
                throw new ImportError("地图太大：原始范围过大，请裁剪后再导出（最大 "
                        + ParkourMap.MAX_SX + "×" + ParkourMap.MAX_SY + "×" + ParkourMap.MAX_SZ + "）");
            long minXl = rx >= 0 ? px : px + rx + 1;
            long minYl = ry >= 0 ? py : py + ry + 1;
            long minZl = rz >= 0 ? pz : pz + rz + 1;
            if (minXl < -LITEMATIC_COORD_LIMIT || minYl < -LITEMATIC_COORD_LIMIT || minZl < -LITEMATIC_COORD_LIMIT
                    || minXl + ax - 1 > LITEMATIC_COORD_LIMIT || minYl + ay - 1 > LITEMATIC_COORD_LIMIT
                    || minZl + az - 1 > LITEMATIC_COORD_LIMIT)
                throw new ImportError("Litematic 区域「" + e.getKey() + "」坐标超出范围");
            int minX = (int) minXl, minY = (int) minYl, minZ = (int) minZl;
            List<Object> palList = ParkourNbt.list(reg.get("BlockStatePalette"));
            if (palList == null) throw new ImportError("Litematic 区域「" + e.getKey() + "」缺少 BlockStatePalette");
            Norm[] pals = parsePaletteList(palList, "Litematic");
            long[] longs = ParkourNbt.longs(reg.get("BlockStates"));
            if (longs == null) throw new ImportError("Litematic 区域「" + e.getKey() + "」缺少 BlockStates");
            int bits = pals.length <= 1 ? 2 : Math.max(2, 32 - Integer.numberOfLeadingZeros(pals.length - 1));
            if (bits > 32) throw new ImportError("Litematic 方块种类太多");
            long need = (vol * bits + 63) / 64;
            if (longs.length < need) throw new ImportError("方块数据不完整（长度不对）");
            list.add(new Region(minX, minY, minZ, (int) ax, (int) ay, (int) az, pals, longs, bits));
        }
        if (list.isEmpty()) throw new ImportError("Litematic 文件里没有区域（Regions）");
        CellSource src = sink -> {
            for (Region r : list) {
                long mask = (1L << r.bits) - 1;
                long idx = 0;
                for (int y = 0; y < r.sy; y++) {
                    for (int z = 0; z < r.sz; z++) {
                        for (int x = 0; x < r.sx; x++, idx++) {
                            long off = idx * r.bits;
                            int arr = (int) (off >>> 6);
                            int bit = (int) (off & 63);
                            long v = r.longs[arr] >>> bit;
                            if (bit + r.bits > 64) v |= r.longs[arr + 1] << (64 - bit);
                            int pi = (int) (v & mask);
                            if (pi < 0 || pi >= r.pals.length || r.pals[pi] == null)
                                throw new ImportError("方块数据引用了不存在的 palette 编号：" + pi);
                            sink.accept(r.minX + x, r.minY + y, r.minZ + z, r.pals[pi]);
                        }
                    }
                }
            }
        };
        Converted c = convert(src);
        c.format = "Litematica .litematic";
        return c;
    }

    // ---------- 主线程上的方块校验 / JSON 拼装 ----------
    static void validateBlocks(Map<Character, String> palette) throws ImportError {
        List<String> bad = new ArrayList<>();
        boolean more = false;
        for (String block : palette.values()) {
            try {
                ParkourMap.blockData(block);
            } catch (Throwable t) {
                String base = baseOf(block);
                if (base.isEmpty()) base = String.valueOf(block);
                if (bad.contains(base)) continue;
                if (bad.size() < 5) bad.add(base);
                else more = true;
            }
        }
        if (!bad.isEmpty())
            throw new ImportError("不支持的方块：" + String.join("、", bad) + (more ? " 等" : ""));
    }

    static JsonArray intArray(int[] v) {
        JsonArray a = new JsonArray();
        if (v != null) for (int x : v) a.add(x);
        return a;
    }

    static JsonArray layersToJson(List<List<String>> layers) {
        JsonArray out = new JsonArray();
        for (List<String> layer : layers) {
            JsonArray rows = new JsonArray();
            for (String row : layer) rows.add(row);
            out.add(rows);
        }
        return out;
    }

    static JsonObject paletteToJson(Map<Character, String> palette) {
        JsonObject p = new JsonObject();
        for (var e : palette.entrySet()) p.addProperty(String.valueOf(e.getKey()), e.getValue());
        return p;
    }

    static JsonObject buildMapJson(String id, String name, String difficulty, List<String> tags, String description,
                                   Map<Character, String> palette, List<List<String>> layers, int sx, int sy, int sz,
                                   int[] start, List<int[]> checkpoints, int[] finish, float spawnYaw, int timeLimit) {
        JsonObject o = new JsonObject();
        o.addProperty("id", id);
        o.addProperty("name", name);
        o.addProperty("difficulty", difficulty);
        JsonArray ta = new JsonArray();
        if (tags != null) for (String t : tags) ta.add(t);
        o.add("tags", ta);
        o.addProperty("description", description == null ? "" : description);
        JsonArray size = new JsonArray();
        size.add(sx);
        size.add(sy);
        size.add(sz);
        o.add("size", size);
        o.add("palette", paletteToJson(palette));
        o.add("layers", layersToJson(layers));
        o.add("start", intArray(start));
        JsonArray cps = new JsonArray();
        if (checkpoints != null) for (int[] cp : checkpoints) cps.add(intArray(cp));
        o.add("checkpoints", cps);
        o.add("finish", intArray(finish));
        o.addProperty("spawn_yaw", spawnYaw);
        o.addProperty("time_limit", Math.max(0, timeLimit));
        return o;
    }
}
