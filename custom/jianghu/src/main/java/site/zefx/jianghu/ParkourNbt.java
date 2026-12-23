package site.zefx.jianghu;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.zip.GZIPInputStream;

/**
 * 最小的 NBT 读取器（只读），专门给外部跑酷地图导入用：
 * gzip 解压和数组/字符串分配都按「文件还剩多少字节」设上限，嵌套深度也有限制，防压缩炸弹和畸形文件把内存撑爆。
 * 返回的结构：compound = Map&lt;String,Object&gt;，list = List&lt;Object&gt;，
 * 数字 = Byte/Short/Integer/Long/Float/Double，数组 = byte[]/int[]/long[]，字符串 = String。
 */
final class ParkourNbt {
    static final int MAX_GZIP = 32 * 1024 * 1024;
    private static final int MAX_DEPTH = 128;
    private static final int MAX_VALUES = 8_000_000;

    private final byte[] buf;
    private int pos;
    private int values;

    private ParkourNbt(byte[] buf) {
        this.buf = buf;
    }

    static byte[] gunzip(byte[] data) throws IOException {
        try (GZIPInputStream in = new GZIPInputStream(new ByteArrayInputStream(data))) {
            ByteArrayOutputStream out = new ByteArrayOutputStream(Math.min(data.length * 4, 1 << 20));
            byte[] tmp = new byte[8192];
            int n;
            while ((n = in.read(tmp)) > 0) {
                if (out.size() + n > MAX_GZIP) throw new IOException("解压后超过 32 MiB");
                out.write(tmp, 0, n);
            }
            return out.toByteArray();
        } catch (IOException e) {
            if (e.getMessage() != null && e.getMessage().contains("32 MiB")) throw e;
            throw new IOException("gzip 解压失败（文件损坏或不是有效的压缩文件）");
        }
    }

    /** 解析 gzip 压缩的 NBT，返回根 compound（必须是 compound） */
    static Map<String, Object> parseGzip(byte[] raw) throws IOException {
        return parse(ParkourNbt.gunzip(raw));
    }

    static Map<String, Object> parse(byte[] data) throws IOException {
        ParkourNbt r = new ParkourNbt(data);
        int type = r.u8();
        if (type != 10) throw new IOException("NBT 根不是 compound（类型 " + type + "）");
        r.str();
        Object root = r.payload(10, 0);
        if (!(root instanceof Map)) throw new IOException("NBT 根不是 compound");
        @SuppressWarnings("unchecked") Map<String, Object> m = (Map<String, Object>) root;
        return m;
    }

    private int u8() throws IOException {
        if (pos >= buf.length) throw new IOException("NBT 数据不完整");
        return buf[pos++] & 0xFF;
    }

    private int i16() throws IOException {
        need(2);
        int v = ((buf[pos] & 0xFF) << 8) | (buf[pos + 1] & 0xFF);
        pos += 2;
        return (short) v;
    }

    private int i32() throws IOException {
        need(4);
        int v = ((buf[pos] & 0xFF) << 24) | ((buf[pos + 1] & 0xFF) << 16) | ((buf[pos + 2] & 0xFF) << 8) | (buf[pos + 3] & 0xFF);
        pos += 4;
        return v;
    }

    private long i64() throws IOException {
        long hi = i32() & 0xFFFFFFFFL;
        long lo = i32() & 0xFFFFFFFFL;
        return (hi << 32) | lo;
    }

    private void need(long n) throws IOException {
        if (n < 0 || pos + n > buf.length) throw new IOException("NBT 数据不完整");
    }

    private String str() throws IOException {
        int len = i16() & 0xFFFF;
        need(len);
        String s = new String(buf, pos, len, StandardCharsets.UTF_8);
        pos += len;
        return s;
    }

    private void count() throws IOException {
        if (++values > MAX_VALUES) throw new IOException("NBT 内容太大");
    }

    private Object payload(int type, int depth) throws IOException {
        if (depth > MAX_DEPTH) throw new IOException("NBT 嵌套太深");
        switch (type) {
            case 1: {
                count();
                return (byte) u8();
            }
            case 2: {
                count();
                return (short) i16();
            }
            case 3: {
                count();
                return i32();
            }
            case 4: {
                count();
                return i64();
            }
            case 5: {
                count();
                return Float.intBitsToFloat(i32());
            }
            case 6: {
                count();
                return Double.longBitsToDouble(i64());
            }
            case 7: {
                count();
                int len = i32();
                need(len);
                byte[] a = new byte[len];
                System.arraycopy(buf, pos, a, 0, len);
                pos += len;
                return a;
            }
            case 8: {
                count();
                return str();
            }
            case 9: {
                count();
                int child = u8();
                int len = i32();
                if (len < 0 || len > buf.length - pos || len > MAX_VALUES) throw new IOException("NBT 列表长度不合法");
                if (len > 0 && (child < 1 || child > 12)) throw new IOException("NBT 列表类型不合法");
                List<Object> list = new ArrayList<>(Math.min(len, 4096));
                for (int i = 0; i < len; i++) list.add(payload(child, depth + 1));
                return list;
            }
            case 10: {
                count();
                Map<String, Object> m = new LinkedHashMap<>();
                while (true) {
                    int t = u8();
                    if (t == 0) break;
                    if (t < 1 || t > 12) throw new IOException("NBT compound 类型不合法：" + t);
                    String name = str();
                    m.put(name, payload(t, depth + 1));
                }
                return m;
            }
            case 11: {
                count();
                int len = i32();
                if (len < 0 || (long) len * 4 > buf.length - pos || len > MAX_VALUES) throw new IOException("NBT int 数组长度不合法");
                int[] a = new int[len];
                for (int i = 0; i < len; i++) a[i] = i32();
                return a;
            }
            case 12: {
                count();
                int len = i32();
                if (len < 0 || (long) len * 8 > buf.length - pos || len > MAX_VALUES) throw new IOException("NBT long 数组长度不合法");
                long[] a = new long[len];
                for (int i = 0; i < len; i++) a[i] = i64();
                return a;
            }
            default:
                throw new IOException("未知的 NBT 类型：" + type);
        }
    }

    // ---------- 取值小工具 ----------
    @SuppressWarnings("unchecked")
    static Map<String, Object> map(Object o) {
        return o instanceof Map ? (Map<String, Object>) o : null;
    }

    @SuppressWarnings("unchecked")
    static List<Object> list(Object o) {
        return o instanceof List ? (List<Object>) o : null;
    }

    static byte[] bytes(Object o) {
        return o instanceof byte[] b ? b : null;
    }

    static long[] longs(Object o) {
        return o instanceof long[] a ? a : null;
    }

    static int[] ints(Object o) {
        return o instanceof int[] a ? a : null;
    }

    static String string(Object o) {
        return o instanceof String s ? s : null;
    }

    static boolean isNumber(Object o) {
        return o instanceof Number;
    }

    static double dbl(Object o, double def) {
        return o instanceof Number n ? n.doubleValue() : def;
    }

    static int i32(Object o, int def) {
        return o instanceof Number n ? n.intValue() : def;
    }
}
