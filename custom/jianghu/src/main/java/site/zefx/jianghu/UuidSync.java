package site.zefx.jianghu;

import java.io.IOException;
import java.io.InputStream;
import java.net.URI;
import java.net.URLDecoder;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.DirectoryStream;
import java.nio.file.FileVisitResult;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.nio.file.SimpleFileVisitor;
import java.nio.file.StandardCopyOption;
import java.nio.file.attribute.BasicFileAttributes;
import java.security.MessageDigest;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.time.Duration;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HexFormat;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.function.Consumer;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 正版 / 离线 UUID 玩家数据双向同步（独立命令行工具）。
 *
 * 只依赖 JDK，由 deploy.sh 在开服前用 jianghu.jar 里的类直接运行：
 *   java -cp plugins/jianghu.jar site.zefx.jianghu.UuidSync --root <服务器根> --src <仓库目录>
 *       --prev <online|offline|unknown> --mode <online|offline> [--dry-run] [--no-mojang]
 *
 * 方向：每次 online-mode 切换，把切换前那一侧 UUID 的数据同步到切换后那一侧；
 * 同模式重启不覆盖；源数据保留；覆盖目标前先备份到 .deploy/uuid-sync-backup/<时间戳>/；
 * 缺正版 UUID / 查询失败 / 迁移失败的名字记入 .deploy/uuid-sync.state，下次启动重试。
 * 任何错误只记日志，不抛到退出码，避免阻断开服。
 */
public final class UuidSync {
    private static final String TAG = "[UUID同步]";
    private static final DateTimeFormatter BACKUP_TIME = DateTimeFormatter.ofPattern("yyyyMMdd-HHmmss-SSS");

    private UuidSync() {}

    public static void main(String[] args) {
        try {
            run(args);
        } catch (Throwable t) {
            warn("!!!!!!!! 同步过程出错，已中止本次同步（不影响开服，但请立即检查日志与 .deploy/uuid-sync.state）：" + describe(t));
            warn("!!!!!!!! 若中断发生在复制玩家数据期间，请修复问题后先备份目标侧数据，再按同一模式启动以按检查点续完。");
            t.printStackTrace(System.out);
        }
    }

    private static void run(String[] args) throws Exception {
        Map<String, String> opts = parseArgs(args);
        if (opts.containsKey("help")) {
            log("用法：UuidSync --root <服务器根目录> [--src <仓库目录>] --prev <online|offline|unknown> --mode <online|offline> [--dry-run] [--no-mojang] [--force-rescue]");
            return;
        }
        String mode = normMode(opts.get("mode"));
        if (mode.isEmpty()) {
            warn("缺少或无法识别 --mode（应为 online 或 offline），跳过");
            return;
        }
        String rootArg = opts.get("root");
        if (rootArg == null || rootArg.isBlank()) {
            warn("缺少 --root，跳过");
            return;
        }
        Path root = Paths.get(rootArg).toAbsolutePath().normalize();
        if (!Files.isDirectory(root)) {
            warn("服务器目录不存在：" + root + "，跳过");
            return;
        }
        Path src = null;
        String srcArg = opts.get("src");
        if (srcArg != null && !srcArg.isBlank()) src = Paths.get(srcArg).toAbsolutePath().normalize();
        String prev = normMode(opts.get("prev"));
        boolean dryRun = opts.containsKey("dry-run");
        boolean noMojang = opts.containsKey("no-mojang") || "1".equals(System.getenv("UUID_SYNC_NO_MOJANG"));
        boolean forceRescue = opts.containsKey("force-rescue");

        clearHashCache();
        Path deployDir = root.resolve(".deploy");
        Path stateFile = deployDir.resolve("uuid-sync.state");
        SyncState state = SyncState.read(stateFile);
        boolean hasLastMode = !state.lastMode.isEmpty();

        LinkedHashMap<String, PendingRecord> records = new LinkedHashMap<>();
        for (PendingRecord raw : state.records.values()) {
            PendingRecord c = raw.copy();
            if (!c.source.equals("online") && !c.source.equals("offline")) c.source = opposite(mode);
            PendingRecord norm = normalizeRecord(c);
            if (norm != null) records.putIfAbsent(norm.key(), norm);
        }
        List<String> previousStateNames = new ArrayList<>();
        for (PendingRecord r : records.values()) previousStateNames.add(r.name);
        boolean stateHasPending = !records.isEmpty();

        String source = "";
        boolean fullSwitch = false;
        boolean forceRescueMode = false;
        boolean firstRescue = false;
        Set<String> activeLower = null;
        Set<String> protectedLower = new HashSet<>();
        List<PendingRecord> protectedRecords = new ArrayList<>();
        List<PendingRecord> sourceRecords = new ArrayList<>();

        if (forceRescue && !mode.equals("online")) {
            warn("--force-rescue 只用于把离线数据强制同步到正版模式（--mode online），已忽略");
        }
        boolean switching = (!prev.isEmpty() && !prev.equals(mode)) || (hasLastMode && !state.lastMode.equals(mode));
        if (forceRescue && mode.equals("online") && switching) {
            warn("同时指定了 --force-rescue 和模式切换，本次按完整切换处理，--force-rescue 已忽略");
        }
        if (!prev.isEmpty() && !prev.equals(mode)) {
            source = prev;
            fullSwitch = true;
            log("检测到正版验证切换：" + cnMode(source) + " → " + cnMode(mode));
        } else if (hasLastMode && !state.lastMode.equals(mode)) {
            // 上次切换可能已改了 server.properties 但同步中途失败/被杀：用状态里的旧激活模式补完
            source = state.lastMode;
            fullSwitch = true;
            log("检测到正版验证切换（按上次同步状态，可能上次切换中断）：" + cnMode(source) + " → " + cnMode(mode));
        } else if (forceRescue && mode.equals("online")) {
            source = "offline";
            forceRescueMode = true;
            log("--force-rescue：强制把离线 UUID 的玩家数据同步到正版 UUID（不比较数据新旧）");
            if (stateHasPending) {
                log("忽略上次未完成的 " + records.size() + " 个待重试/待补救名字，按强制补救处理");
                records.clear();
            }
        } else if (stateHasPending) {
            String activeSource = opposite(mode);
            List<PendingRecord> active = new ArrayList<>();
            List<PendingRecord> waiting = new ArrayList<>();
            for (PendingRecord r : records.values()) {
                if (r.source.equals(mode)) waiting.add(r);
                else {
                    r.source = activeSource;
                    active.add(r);
                }
            }
            if (active.isEmpty()) {
                log("待重试/待补救名单的来源与当前模式相同（" + cnMode(mode) + "），保留名单，等待下次切换回另一侧时再处理");
                return;
            }
            source = activeSource;
            LinkedHashMap<String, String> onlyMap = new LinkedHashMap<>();
            int decidedRescue = 0;
            int decidedContinue = 0;
            int firstRescuePendingCount = 0;
            for (PendingRecord r : active) {
                onlyMap.putIfAbsent(r.key(), r.name);
                if (r.rescueDecided) decidedRescue++;
                else {
                    if (r.started) decidedContinue++;
                    if (r.firstRescuePending && mode.equals("online") && source.equals("offline")) firstRescuePendingCount++;
                }
            }
            activeLower = new LinkedHashSet<>(onlyMap.keySet());
            log("继续上次未完成的同步（" + cnMode(source) + " → " + cnMode(mode) + "）：" + String.join("、", onlyMap.values())
                    + (decidedRescue > 0 ? "（已决定补救的 " + decidedRescue + " 个名字不再比较时间，按写入检查点核对目标）" : "")
                    + (decidedContinue > 0 ? "（已确认继续的 " + decidedContinue + " 个名字不再比较时间，按写入检查点核对目标）" : "")
                    + (firstRescuePendingCount > 0 ? "（待映射名字仍按首次补救的时间比较规则）" : ""));
            if (!waiting.isEmpty()) {
                log("另有 " + waiting.size() + " 个待重试/待补救名字来源是当前模式（" + cnMode(mode) + "），保留等待下次切回另一侧");
            }
        } else if (!hasLastMode && mode.equals("online")) {
            source = "offline";
            firstRescue = true;
            log("首次运行且没有有效的同步状态：仅在离线侧有数据且比正版侧新（或正版侧没有对应数据）时补救同步离线 UUID → 正版 UUID；正版侧较新则保留");
        } else {
            log("online-mode 没有变化（" + cnMode(mode) + "），无需同步玩家数据");
            if (!dryRun) writeState(stateFile, mode, Collections.emptyList());
            return;
        }

        if (fullSwitch) {
            for (PendingRecord r : records.values()) {
                if (r.source.equals(mode)) {
                    protectedRecords.add(r);
                    protectedLower.add(r.key());
                } else {
                    r.source = source;
                    sourceRecords.add(r);
                }
            }
            if (!protectedRecords.isEmpty()) {
                List<String> pnames = new ArrayList<>();
                for (PendingRecord r : protectedRecords) pnames.add(r.name);
                log("检测到 " + protectedRecords.size() + " 个待重试/待补救玩家（来源侧 " + cnMode(mode)
                        + " 正是本次切换目标侧），跳过这些玩家并保留名单，不覆盖待同步侧数据：" + String.join("、", pnames));
            }
            if (!sourceRecords.isEmpty()) {
                List<String> spnames = new ArrayList<>();
                List<String> rescueSourceNames = new ArrayList<>();
                for (PendingRecord r : sourceRecords) {
                    spnames.add(r.name);
                    if (r.rescueDecided) rescueSourceNames.add(r.name);
                }
                log("检测到 " + sourceRecords.size() + " 个待重试/待补救玩家来自本次源侧（" + cnMode(source)
                        + "），完整切换前检查目标侧是否后来有更新，目标较新则保留：" + String.join("、", spnames));
                if (!rescueSourceNames.isEmpty()) {
                    log("上次已决定补救的 " + rescueSourceNames.size() + " 个名字随完整切换处理："
                            + String.join("、", rescueSourceNames));
                }
            }
        }

        if (!dryRun && fullSwitch) {
            // 完整切换必须在身份收集/Mojang 查询等重 I/O 之前先写旧侧标记：中途被杀下次才会补完
            if (!writeState(stateFile, source, records.values())) {
                warn("写入同步状态失败，已中止本次切换同步（避免无标记执行）");
                return;
            }
            if ("after-marker".equals(System.getenv("UUID_SYNC_TEST_ABORT"))) {
                log("测试钩子：在完整切换标记后中止");
                return;
            }
        }

        IdentityBook book = new IdentityBook();
        collectIdentities(root, src, book);
        if (activeLower != null) {
            for (PendingRecord r : records.values()) if (activeLower.contains(r.key())) book.addNameOnly(r.name);
        } else if (fullSwitch) {
            for (PendingRecord r : records.values()) book.addNameOnly(r.name);
        } else if (forceRescueMode) {
            for (String n : previousStateNames) book.addNameOnly(n);
        }

        LinkedHashSet<String> pendingDisplay = new LinkedHashSet<>();
        List<Pair> pairs = new ArrayList<>();
        MojangLookup mojang = new MojangLookup(noMojang,
                dryRun ? null : deployDir.resolve("uuid-sync-mojang-cache"));
        for (Identity info : book.all()) {
            if (activeLower != null && !activeLower.contains(info.lower)) continue;
            if (protectedLower.contains(info.lower)) continue;
            PendingRecord rec = records.get(info.lower);
            if (fullSwitch && rec != null && rec.source.equals(mode)) continue;
            boolean rescueDirect = forceRescueMode || (rec != null && rec.rescueDecided);
            boolean rescueCompare = !rescueDirect && (firstRescue
                    || (rec != null && rec.firstRescuePending && source.equals("offline") && mode.equals("online")));
            PendingTargetGuard guard = null;
            if (rec != null) {
                // 旧 state 里的 pending_continue_names 没有指纹，这条记录来自旧版中断的续完，
                // 不能拿当前 mtime 跟旧 since 比（否则会把旧版自己写过的目标当成玩家改动）；本次续完后会记录新指纹。
                boolean legacyContinue = rec.started && (rec.fingerprint == null || rec.fingerprint.isEmpty());
                if (!legacyContinue) {
                    guard = new PendingTargetGuard(rec.since, fullSwitch, rec.stamp, rec.fingerprint,
                            rec.personalFp, rec.sharedFp, rec.writeFp);
                }
            }
            int pairsBefore = pairs.size();
            ResolveOutcome outcome;
            try {
                outcome = resolvePair(info, source, root, pairs, pendingDisplay, mojang, rescueCompare, rescueDirect,
                        guard);
            } catch (Exception e) {
                String name = info.primaryName();
                warn("解析 " + name + " 的 UUID 失败：" + describe(e));
                if (name != null) pendingDisplay.add(name);
                outcome = ResolveOutcome.PENDING;
            }
            String display = info.primaryName();
            String low = info.lower;
            Pair added = pairs.size() > pairsBefore ? pairs.get(pairs.size() - 1) : null;
            if (outcome == ResolveOutcome.NONE) {
                if (rec != null) {
                    if (guard != null && guard.keepPending) {
                        rec.clearWriteMarker();
                        pendingDisplay.add(rec.name);
                    } else {
                        records.remove(low);
                        if (activeLower != null && display != null) {
                            log((rec.rescueDecided ? "补救名单中的 " : "待重试名单中的 ") + display
                                    + " 本次无需同步或无法确定，已移出待重试/补救名单");
                        }
                    }
                }
                continue;
            }
            if (outcome == ResolveOutcome.PENDING) {
                if (rec == null && display != null) {
                    String c = cleanName(display);
                    if (c != null && !c.isEmpty()) {
                        rec = new PendingRecord();
                        rec.name = c;
                        rec.source = source;
                        rec.pending = true;
                        rec.since = System.currentTimeMillis();
                        if (forceRescueMode) {
                            rec.pending = false;
                            rec.rescueDecided = true;
                            rec.firstRescuePending = false;
                        } else if (firstRescue) {
                            rec.firstRescuePending = true;
                        }
                        records.put(rec.key(), rec);
                    }
                } else if (rec != null && forceRescueMode) {
                    rec.pending = false;
                    rec.rescueDecided = true;
                    rec.firstRescuePending = false;
                }
                if (rec != null) pendingDisplay.add(rec.name);
                else if (display != null) pendingDisplay.add(display);
                continue;
            }
            if (added != null) {
                if (rec == null) {
                    String c = cleanName(added.name());
                    if (c != null && !c.isEmpty()) {
                        rec = new PendingRecord();
                        rec.name = c;
                        rec.source = source;
                        rec.pending = true;
                        rec.since = System.currentTimeMillis();
                        records.put(rec.key(), rec);
                    }
                }
                if (rec != null) {
                    if (guard != null && guard.ownWriteAccepted && guard.acceptedFp != null) {
                        rec.fingerprint = guard.acceptedFp.all();
                        rec.personalFp = guard.acceptedFp.personal();
                        rec.sharedFp = guard.acceptedFp.shared();
                        rec.clearWriteMarker();
                        rec.started = true;
                    }
                    if (outcome == ResolveOutcome.PAIR_RESCUE) {
                        rec.pending = false;
                        rec.rescueDecided = true;
                        rec.firstRescuePending = false;
                    } else if (!rec.rescueDecided) {
                        rec.pending = true;
                    }
                    if (rec.since <= 0) rec.since = System.currentTimeMillis();
                    rec.started = true;
                    if (rec.fingerprint == null || rec.fingerprint.isEmpty()) captureBaseline(root, rec, added.dst());
                }
            }
        }

        if (pairs.isEmpty()) {
            log("没有需要同步的玩家数据");
        } else {
            StringBuilder sb = new StringBuilder();
            for (Pair p : pairs) {
                if (sb.length() > 0) sb.append("、");
                sb.append(p.name());
            }
            log("需要同步的玩家（" + pairs.size() + " 个）：" + sb);
        }
        if (!pendingDisplay.isEmpty()) {
            warn("暂未同步（缺正版 UUID、查询失败或迁移失败），下次启动重试：" + String.join("、", pendingDisplay));
        }

        if (!dryRun && !pairs.isEmpty()) {
            // 决定补救/继续后先落盘检查点再复制；last_mode 保持当前模式，避免下次被当成完整切换全量覆盖
            if (!writeState(stateFile, mode, records.values())) {
                warn("写入同步状态失败，已中止本次同步（避免未记录决定就复制）");
                return;
            }
        }
        if ("before-migrate".equals(System.getenv("UUID_SYNC_TEST_ABORT"))) {
            log("测试钩子：在迁移前中止");
            return;
        }
        SyncProgress progress = new SyncProgress(root, stateFile, mode, dryRun, records);
        Migrator migrator = new Migrator(root, dryRun, mode, progress);
        if (!pairs.isEmpty()) {
            migrator.run(pairs);
            pendingDisplay.addAll(migrator.failedNames);
            Set<String> failedLower = new HashSet<>();
            for (String fn : migrator.failedNames) {
                String c = cleanName(fn);
                if (c != null) failedLower.add(c.toLowerCase(Locale.ROOT));
            }
            for (Pair p : pairs) {
                String c = cleanName(p.name());
                if (c == null) continue;
                String low = c.toLowerCase(Locale.ROOT);
                if (!failedLower.contains(low)) {
                    records.remove(low);
                } else {
                    PendingRecord rec = records.get(low);
                    if (rec == null) {
                        rec = new PendingRecord();
                        rec.name = c;
                        rec.source = source;
                        rec.pending = true;
                        rec.since = System.currentTimeMillis();
                        records.put(low, rec);
                    } else if (!rec.rescueDecided) {
                        rec.pending = true;
                    }
                    rec.clearWriteMarker();
                    rec.started = true;
                    captureBaseline(root, rec, p.dst());
                }
            }
        }
        if (!dryRun) {
            boolean ok = writeState(stateFile, mode, records.values());
            if (!ok) warn("写入同步状态失败，下次开服会按上次状态重试或补完");
            if (!records.isEmpty()) {
                log("完成（有 " + records.size() + " 个玩家待下次重试/补完）");
            } else {
                log("完成");
            }
        } else {
            log("dry-run：只打印计划，不修改文件、不写状态");
        }
    }

    // =====================================================================
    // 参数 / 状态
    // =====================================================================

    private static Map<String, String> parseArgs(String[] args) {
        Map<String, String> opts = new LinkedHashMap<>();
        for (int i = 0; i < args.length; i++) {
            String a = args[i];
            if (a == null) continue;
            if (a.equals("--dry-run") || a.equals("--no-mojang") || a.equals("--force-rescue") || a.equals("--help") || a.equals("-h")) {
                opts.put(a.equals("-h") ? "help" : a.substring(2), "");
            } else if (a.startsWith("--")) {
                String key;
                String val = null;
                int eq = a.indexOf('=');
                if (eq > 2) {
                    key = a.substring(2, eq);
                    val = a.substring(eq + 1);
                } else {
                    key = a.substring(2);
                }
                if (val == null && i + 1 < args.length && !args[i + 1].startsWith("--")) {
                    val = args[++i];
                }
                opts.put(key, val == null ? "" : val);
            }
        }
        return opts;
    }

    private static String normMode(String s) {
        if (s == null) return "";
        String v = s.trim().toLowerCase(Locale.ROOT);
        if (v.equals("online") || v.equals("true")) return "online";
        if (v.equals("offline") || v.equals("false")) return "offline";
        return "";
    }

    private static String opposite(String mode) {
        return mode.equals("online") ? "offline" : "online";
    }

    private static String cnMode(String mode) {
        return mode.equals("online") ? "正版" : "离线";
    }

    private static final class PendingRecord {
        String name = "";
        String source = "";
        boolean pending = false;
        boolean rescueDecided = false;
        boolean firstRescuePending = false;
        boolean started = false;
        long since = 0L;
        Long stamp = null;
        String fingerprint = "";
        String personalFp = "";
        String sharedFp = "";
        String writeFp = "";
        String writePath = "";

        String key() {
            return name.toLowerCase(Locale.ROOT);
        }

        void clearWriteMarker() {
            writeFp = "";
            writePath = "";
        }

        PendingRecord copy() {
            PendingRecord r = new PendingRecord();
            r.name = name;
            r.source = source;
            r.pending = pending;
            r.rescueDecided = rescueDecided;
            r.firstRescuePending = firstRescuePending;
            r.started = started;
            r.since = since;
            r.stamp = stamp;
            r.fingerprint = fingerprint;
            r.personalFp = personalFp;
            r.sharedFp = sharedFp;
            r.writeFp = writeFp;
            r.writePath = writePath;
            return r;
        }
    }

    private static PendingRecord normalizeRecord(PendingRecord r) {
        if (r == null) return null;
        String c = cleanName(r.name);
        if (c == null || c.isEmpty()) return null;
        r.name = c;
        r.source = normMode(r.source);
        if (r.rescueDecided) {
            r.pending = false;
            r.firstRescuePending = false;
            if (r.source.isEmpty()) r.source = "offline";
        }
        if (r.firstRescuePending) r.pending = true;
        if (!r.pending && !r.rescueDecided) return null;
        if (r.fingerprint == null) r.fingerprint = "";
        r.fingerprint = r.fingerprint.trim().toLowerCase(Locale.ROOT);
        if (r.fingerprint.equals("-")) r.fingerprint = "";
        if (r.personalFp == null) r.personalFp = "";
        r.personalFp = r.personalFp.trim().toLowerCase(Locale.ROOT);
        if (!r.personalFp.matches("[0-9a-f]{64}")) r.personalFp = "";
        if (r.sharedFp == null) r.sharedFp = "";
        r.sharedFp = r.sharedFp.trim().toLowerCase(Locale.ROOT);
        if (!r.sharedFp.matches("[0-9a-f]{64}")) r.sharedFp = "";
        if (r.writeFp == null) r.writeFp = "";
        r.writeFp = r.writeFp.trim().toLowerCase(Locale.ROOT);
        if (!r.writeFp.matches("[0-9a-f]{64}")) r.writeFp = "";
        if (r.writePath == null) r.writePath = "";
        r.writePath = r.writePath.trim();
        if (r.writeFp.isEmpty()) r.writePath = "";
        r.since = Math.max(0L, r.since);
        return r;
    }

    private static final class LegacyBucket {
        String source = "";
        List<String> names = new ArrayList<>();
        boolean rescue = false;
        long since = 0L;
        List<String> continueNames = new ArrayList<>();
        Map<String, Long> targetStamps = new LinkedHashMap<>();

        boolean isEmpty() {
            return names.isEmpty() && continueNames.isEmpty();
        }

        void mergeFrom(LegacyBucket other) {
            LinkedHashMap<String, String> merged = new LinkedHashMap<>();
            for (String n : names) {
                String c = cleanName(n);
                if (c != null && !c.isEmpty()) merged.putIfAbsent(c.toLowerCase(Locale.ROOT), c);
            }
            for (String n : other.names) {
                String c = cleanName(n);
                if (c != null && !c.isEmpty()) merged.putIfAbsent(c.toLowerCase(Locale.ROOT), c);
            }
            names = new ArrayList<>(merged.values());
            LinkedHashMap<String, String> cont = new LinkedHashMap<>();
            for (String n : continueNames) {
                String c = cleanName(n);
                if (c != null && !c.isEmpty() && merged.containsKey(c.toLowerCase(Locale.ROOT))) cont.putIfAbsent(c.toLowerCase(Locale.ROOT), c);
            }
            for (String n : other.continueNames) {
                String c = cleanName(n);
                if (c != null && !c.isEmpty() && merged.containsKey(c.toLowerCase(Locale.ROOT))) cont.putIfAbsent(c.toLowerCase(Locale.ROOT), c);
            }
            continueNames = new ArrayList<>(cont.values());
            rescue = rescue || other.rescue;
            since = Math.max(since, other.since);
            for (Map.Entry<String, Long> e : other.targetStamps.entrySet()) {
                if (e.getKey() != null && e.getValue() != null) targetStamps.putIfAbsent(e.getKey(), e.getValue());
            }
        }
    }

    private static Map<String, Long> parseStamps(String v) {
        LinkedHashMap<String, Long> out = new LinkedHashMap<>();
        if (v == null || v.isEmpty()) return out;
        for (String item : v.split(",")) {
            int idx = item.lastIndexOf(':');
            if (idx <= 0 || idx == item.length() - 1) continue;
            String c = cleanName(item.substring(0, idx));
            if (c == null || c.isEmpty()) continue;
            try {
                out.put(c.toLowerCase(Locale.ROOT), Long.parseLong(item.substring(idx + 1).trim()));
            } catch (Exception ignored) {
            }
        }
        return out;
    }

    private static String formatStamps(Map<String, Long> stamps) {
        if (stamps == null || stamps.isEmpty()) return "";
        StringBuilder sb = new StringBuilder();
        for (Map.Entry<String, Long> e : new java.util.TreeMap<>(stamps).entrySet()) {
            if (sb.length() > 0) sb.append(',');
            sb.append(e.getKey()).append(':').append(e.getValue());
        }
        return sb.toString();
    }

    private static final class SyncState {
        String lastMode = "";
        LinkedHashMap<String, PendingRecord> records = new LinkedHashMap<>();

        static SyncState read(Path file) {
            SyncState st = new SyncState();
            if (!Files.isRegularFile(file)) return st;
            LegacyBucket primary = new LegacyBucket();
            LegacyBucket alt = new LegacyBucket();
            List<String> rescueNames = new ArrayList<>();
            List<String> pendingWrites = new ArrayList<>();
            boolean hasRecordLine = false;
            LinkedHashMap<String, PendingRecord> parsedRecords = new LinkedHashMap<>();
            try {
                for (String raw : Files.readAllLines(file, StandardCharsets.UTF_8)) {
                    String line = raw.trim();
                    if (line.isEmpty() || line.startsWith("#")) continue;
                    int eq = line.indexOf('=');
                    if (eq < 0) continue;
                    String k = line.substring(0, eq).trim();
                    String v = line.substring(eq + 1).trim();
                    switch (k) {
                        case "last_mode", "mode" -> st.lastMode = normMode(v);
                        case "pending_source", "pending" -> primary.source = normMode(v);
                        case "pending_rescue" -> primary.rescue = parseBool(v);
                        case "pending_names" -> primary.names = parseNameList(v);
                        case "pending_since" -> primary.since = parseLong(v);
                        case "pending_continue_names" -> primary.continueNames = parseNameList(v);
                        case "pending_target_stamps" -> primary.targetStamps = parseStamps(v);
                        case "pending_alt_source" -> alt.source = normMode(v);
                        case "pending_alt_names" -> alt.names = parseNameList(v);
                        case "pending_alt_rescue" -> alt.rescue = parseBool(v);
                        case "pending_alt_since" -> alt.since = parseLong(v);
                        case "pending_alt_continue_names" -> alt.continueNames = parseNameList(v);
                        case "pending_alt_target_stamps" -> alt.targetStamps = parseStamps(v);
                        case "rescue_names" -> rescueNames = parseNameList(v);
                        case "pending_write" -> pendingWrites.add(v);
                        case "pending_records" -> {
                            LinkedHashMap<String, PendingRecord> parsed = parseRecords(v);
                            if (v.isEmpty() || !parsed.isEmpty()) {
                                hasRecordLine = true;
                                parsedRecords = parsed;
                            } else {
                                warn("同步状态里的 pending_records 无法解析，改按旧格式读取");
                            }
                        }
                        default -> {}
                    }
                }
            } catch (Exception e) {
                warn("读取同步状态失败（忽略旧状态）：" + describe(e));
            }
            if (hasRecordLine) {
                for (PendingRecord r : parsedRecords.values()) {
                    PendingRecord norm = normalizeRecord(r);
                    if (norm != null) st.records.putIfAbsent(norm.key(), norm);
                }
                for (String pw : pendingWrites) attachPendingWrite(st, pw);
                return st;
            }

            String fallback = st.lastMode.isEmpty() ? "" : opposite(st.lastMode);
            normalizeLegacyBucket(primary, fallback);
            String altFallback = primary.source.isEmpty() ? fallback : opposite(primary.source);
            normalizeLegacyBucket(alt, altFallback);
            LinkedHashMap<String, LegacyBucket> bySource = new LinkedHashMap<>();
            for (LegacyBucket b : Arrays.asList(primary, alt)) {
                if (b.isEmpty()) continue;
                LegacyBucket cur = bySource.get(b.source);
                if (cur == null) bySource.put(b.source, b);
                else cur.mergeFrom(b);
            }
            for (LegacyBucket b : bySource.values()) {
                Set<String> cont = new HashSet<>();
                for (String n : b.continueNames) {
                    String c = cleanName(n);
                    if (c != null && !c.isEmpty()) cont.add(c.toLowerCase(Locale.ROOT));
                }
                for (String n : b.names) {
                    String c = cleanName(n);
                    if (c == null || c.isEmpty()) continue;
                    PendingRecord r = new PendingRecord();
                    r.name = c;
                    r.source = b.source;
                    r.pending = true;
                    r.firstRescuePending = b.rescue && b.source.equals("offline");
                    r.since = b.since;
                    r.started = cont.contains(r.key());
                    r.stamp = b.targetStamps.get(r.key());
                    PendingRecord norm = normalizeRecord(r);
                    if (norm != null) st.records.putIfAbsent(norm.key(), norm);
                }
            }
            long rescueSince = primary.since > 0 ? primary.since : alt.since;
            for (String n : rescueNames) {
                String c = cleanName(n);
                if (c == null || c.isEmpty()) continue;
                PendingRecord r = new PendingRecord();
                r.name = c;
                r.source = "offline";
                r.rescueDecided = true;
                r.since = rescueSince;
                Long stamp = primary.targetStamps.get(r.key());
                if (stamp == null) stamp = alt.targetStamps.get(r.key());
                r.stamp = stamp;
                PendingRecord norm = normalizeRecord(r);
                if (norm != null) st.records.put(norm.key(), norm);
            }
            return st;
        }

        private static void attachPendingWrite(SyncState st, String line) {
            if (line == null || line.isEmpty()) return;
            // 多个检查点用 ; 分隔（名字/路径已 URL 编码，不会含裸 ;）；坏一条不影响其他条
            for (String item : line.split(";")) {
                if (item.isEmpty()) continue;
                String[] parts = item.split("\\|", -1);
                if (parts.length != 3) continue;
                String name;
                String path;
                try {
                    name = URLDecoder.decode(parts[0], StandardCharsets.UTF_8);
                    path = URLDecoder.decode(parts[1], StandardCharsets.UTF_8);
                } catch (Exception e) {
                    continue;
                }
                String c = cleanName(name);
                if (c == null || c.isEmpty()) continue;
                String fp = parts[2].trim().toLowerCase(Locale.ROOT);
                if (!fp.matches("[0-9a-f]{64}")) continue;
                PendingRecord rec = st.records.get(c.toLowerCase(Locale.ROOT));
                if (rec == null) continue;
                rec.writeFp = fp;
                rec.writePath = path;
            }
        }

        private static boolean parseBool(String v) {
            return v.equals("1") || v.equalsIgnoreCase("true") || v.equalsIgnoreCase("yes");
        }

        private static long parseLong(String v) {
            try { return Math.max(0L, Long.parseLong(v)); } catch (Exception e) { return 0L; }
        }

        private static void normalizeLegacyBucket(LegacyBucket b, String fallbackSource) {
            b.source = normMode(b.source);
            LinkedHashMap<String, String> names = new LinkedHashMap<>();
            for (String n : b.names) {
                String c = cleanName(n);
                if (c != null && !c.isEmpty()) names.putIfAbsent(c.toLowerCase(Locale.ROOT), c);
            }
            b.names = new ArrayList<>(names.values());
            List<String> cont = new ArrayList<>();
            Set<String> seen = new HashSet<>();
            for (String n : b.continueNames) {
                String c = cleanName(n);
                if (c == null || c.isEmpty()) continue;
                String low = c.toLowerCase(Locale.ROOT);
                if (names.containsKey(low) && seen.add(low)) cont.add(c);
            }
            b.continueNames = cont;
            if (b.source.isEmpty() && !b.isEmpty()) b.source = fallbackSource;
        }

        private static List<String> parseNameList(String v) {
            List<String> out = new ArrayList<>();
            if (v.isEmpty()) return out;
            for (String n : v.split(",")) {
                String name = cleanName(n);
                if (name != null && !name.isEmpty()) out.add(name);
            }
            return out;
        }

        private static LinkedHashMap<String, PendingRecord> parseRecords(String v) {
            LinkedHashMap<String, PendingRecord> out = new LinkedHashMap<>();
            if (v == null || v.isEmpty()) return out;
            for (String item : v.split(";")) {
                String[] parts = item.split("\\|", -1);
                if (parts.length < 6) continue;
                String name;
                try {
                    name = URLDecoder.decode(parts[0], StandardCharsets.UTF_8);
                } catch (Exception e) {
                    continue;
                }
                PendingRecord r = new PendingRecord();
                r.name = name;
                r.source = normMode(parts[1]);
                String flags = parts[2];
                if (flags.equals("-")) flags = "";
                r.pending = flags.contains("P");
                r.rescueDecided = flags.contains("R");
                r.firstRescuePending = flags.contains("F");
                r.started = flags.contains("S");
                try { r.since = Math.max(0L, Long.parseLong(parts[3])); } catch (Exception ignored) {}
                if (!parts[4].isEmpty() && !parts[4].equals("-")) {
                    try { r.stamp = Long.parseLong(parts[4]); } catch (Exception ignored) {}
                }
                r.fingerprint = parts[5].equals("-") ? "" : parts[5];
                if (parts.length >= 8) {
                    r.personalFp = parts[6].equals("-") ? "" : parts[6];
                    r.sharedFp = parts[7].equals("-") ? "" : parts[7];
                }
                PendingRecord norm = normalizeRecord(r);
                if (norm != null) out.putIfAbsent(norm.key(), norm);
            }
            return out;
        }
    }

    private static final class BucketView {
        String source = "";
        List<String> names = new ArrayList<>();
        List<String> continueNames = new ArrayList<>();
        Map<String, Long> stamps = new LinkedHashMap<>();
        boolean hasOrdinaryPending = false;
        long since = 0L;

        BucketView(String source) {
            this.source = source;
        }
    }

    private static String stateContent(String lastMode, Collection<PendingRecord> records) {
        String lm = normMode(lastMode);
        List<PendingRecord> sorted = new ArrayList<>();
        if (records != null) {
            for (PendingRecord raw : records) {
                PendingRecord norm = normalizeRecord(raw == null ? null : raw.copy());
                if (norm != null) sorted.add(norm);
            }
        }
        sorted.sort(Comparator.comparing(PendingRecord::key));
        LinkedHashMap<String, BucketView> bySource = new LinkedHashMap<>();
        List<String> resc = new ArrayList<>();
        for (PendingRecord r : sorted) {
            if (r.rescueDecided) {
                resc.add(r.name);
                continue;
            }
            if (!r.pending) continue;
            BucketView b = bySource.computeIfAbsent(r.source, BucketView::new);
            b.names.add(r.name);
            if (r.started) b.continueNames.add(r.name);
            if (!r.firstRescuePending) b.hasOrdinaryPending = true;
            if (r.since > 0 && (b.since == 0 || r.since < b.since)) b.since = r.since;
            if (r.stamp != null && r.stamp > 0) b.stamps.put(r.key(), r.stamp);
        }
        if (!resc.isEmpty() && !bySource.containsKey("offline")) {
            bySource.put("offline", new BucketView("offline"));
        }
        List<BucketView> out = new ArrayList<>(bySource.values());
        if (out.size() > 1 && !lm.isEmpty()) {
            int activeIdx = -1;
            for (int i = 0; i < out.size(); i++) {
                if (!out.get(i).source.equals(lm)) { activeIdx = i; break; }
            }
            if (activeIdx > 0) {
                BucketView active = out.remove(activeIdx);
                out.add(0, active);
            }
        }
        while (out.size() > 2) out.remove(out.size() - 1);
        BucketView p = out.isEmpty() ? new BucketView("") : out.get(0);
        BucketView a = out.size() > 1 ? out.get(1) : new BucketView("");
        boolean pRescue = !p.names.isEmpty() && !p.hasOrdinaryPending;
        StringBuilder recLine = new StringBuilder();
        for (PendingRecord r : sorted) {
            if (recLine.length() > 0) recLine.append(';');
            String flags = (r.pending ? "P" : "") + (r.rescueDecided ? "R" : "")
                    + (r.firstRescuePending ? "F" : "") + (r.started ? "S" : "");
            if (flags.isEmpty()) flags = "-";
            String stamp = r.stamp == null ? "-" : String.valueOf(r.stamp);
            String fp = r.fingerprint == null || r.fingerprint.isEmpty() ? "-" : r.fingerprint;
            String pfp = r.personalFp == null || r.personalFp.isEmpty() ? "-" : r.personalFp;
            String sfp = r.sharedFp == null || r.sharedFp.isEmpty() ? "-" : r.sharedFp;
            recLine.append(URLEncoder.encode(r.name, StandardCharsets.UTF_8)).append('|')
                    .append(r.source).append('|').append(flags).append('|').append(r.since).append('|')
                    .append(stamp).append('|').append(fp).append('|').append(pfp).append('|').append(sfp);
        }
        StringBuilder writeLine = new StringBuilder();
        for (PendingRecord r : sorted) {
            if (r.writeFp == null || r.writeFp.isEmpty()) continue;
            if (writeLine.length() > 0) writeLine.append(';');
            writeLine.append(URLEncoder.encode(r.name, StandardCharsets.UTF_8)).append('|')
                    .append(URLEncoder.encode(r.writePath == null ? "" : r.writePath, StandardCharsets.UTF_8)).append('|')
                    .append(r.writeFp);
        }
        return "last_mode=" + lm + "\n"
                + "pending_source=" + p.source + "\n"
                + "pending_names=" + String.join(",", p.names) + "\n"
                + "pending_rescue=" + (pRescue ? "1" : "0") + "\n"
                + "pending_since=" + p.since + "\n"
                + "pending_continue_names=" + String.join(",", p.continueNames) + "\n"
                + "pending_target_stamps=" + formatStamps(p.stamps) + "\n"
                + "rescue_names=" + String.join(",", resc) + "\n"
                + "pending_alt_source=" + a.source + "\n"
                + "pending_alt_names=" + String.join(",", a.names) + "\n"
                + "pending_alt_rescue=" + (!a.names.isEmpty() && !a.hasOrdinaryPending ? "1" : "0") + "\n"
                + "pending_alt_since=" + a.since + "\n"
                + "pending_alt_continue_names=" + String.join(",", a.continueNames) + "\n"
                + "pending_alt_target_stamps=" + formatStamps(a.stamps) + "\n"
                + "pending_records=" + recLine + "\n"
                + (writeLine.length() > 0 ? "pending_write=" + writeLine + "\n" : "");
    }

    private static boolean writeState(Path stateFile, String lastMode, Collection<PendingRecord> records) {
        try {
            Files.createDirectories(stateFile.getParent());
            byte[] data = stateContent(lastMode, records).getBytes(StandardCharsets.UTF_8);
            if (Files.isRegularFile(stateFile) && Arrays.equals(Files.readAllBytes(stateFile), data)) return true;
            writeAtomic(stateFile, data);
            return true;
        } catch (Exception e) {
            warn("写入同步状态失败：" + describe(e));
            return false;
        }
    }

    // =====================================================================
    // 名字 ↔ UUID 收集
    // =====================================================================

    private static final class Identity {
        final String lower;
        final LinkedHashSet<String> exactNames = new LinkedHashSet<>();
        final LinkedHashSet<String> observed = new LinkedHashSet<>();

        Identity(String lower) {
            this.lower = lower;
        }

        String primaryName() {
            return exactNames.isEmpty() ? null : exactNames.iterator().next();
        }
    }

    private static final class IdentityBook {
        private final LinkedHashMap<String, Identity> map = new LinkedHashMap<>();

        void addNameOnly(String raw) {
            String name = cleanName(raw);
            if (name == null || name.isEmpty()) return;
            Identity id = map.computeIfAbsent(name.toLowerCase(Locale.ROOT), Identity::new);
            id.exactNames.add(name);
        }

        void add(String rawName, String rawUuid) {
            String name = cleanName(rawName);
            if (name == null || name.isEmpty()) return;
            String uuid = normalizeUuid(rawUuid);
            if (uuid == null) return;
            Identity id = map.computeIfAbsent(name.toLowerCase(Locale.ROOT), Identity::new);
            id.exactNames.add(name);
            id.observed.add(uuid);
        }

        List<Identity> all() {
            return new ArrayList<>(map.values());
        }
    }

    private static void collectIdentities(Path root, Path src, IdentityBook book) {
        collectJsonList(root.resolve("usercache.json"), "usercache.json", book);
        collectJsonList(root.resolve("whitelist.json"), "whitelist.json", book);
        collectJsonList(root.resolve("ops.json"), "ops.json", book);
        collectEssentials(root, book);
        collectLuckPerms(root, book);
        collectRevives(root, book);
        if (src != null) {
            collectNameFile(src.resolve("whitelist.txt"), book);
            collectNameFile(src.resolve("admins.txt"), book);
        }
    }

    private static void collectJsonList(Path file, String label, IdentityBook book) {
        if (!Files.isRegularFile(file)) return;
        try {
            String text = Files.readString(file, StandardCharsets.UTF_8);
            Object parsed = new JsonParser(text).parse();
            if (!(parsed instanceof List<?> list)) return;
            for (Object item : list) {
                if (!(item instanceof Map<?, ?> m)) continue;
                Object n = m.get("name");
                Object u = m.get("uuid");
                if (n instanceof String ns && u instanceof String us) book.add(ns, us);
            }
        } catch (Exception e) {
            warn("读取 " + label + " 失败（忽略）：" + describe(e));
        }
    }

    private static void collectEssentials(Path root, IdentityBook book) {
        Path dir = root.resolve("plugins/Essentials/userdata");
        if (!Files.isDirectory(dir)) return;
        try (DirectoryStream<Path> ds = Files.newDirectoryStream(dir, "*.yml")) {
            for (Path f : ds) {
                String fn = f.getFileName().toString();
                if (fn.length() <= 4) continue;
                String uuid = normalizeUuid(fn.substring(0, fn.length() - 4));
                if (uuid == null) continue;
                String name = readYamlScalar(f, "last-account-name");
                if (name != null && !name.isBlank()) book.add(name, uuid);
            }
        } catch (Exception e) {
            warn("读取 Essentials 玩家数据目录失败（忽略）：" + describe(e));
        }
    }

    private static void collectLuckPerms(Path root, IdentityBook book) {
        Path file = root.resolve("plugins/LuckPerms/yaml-storage/uuidcache.txt");
        if (!Files.isRegularFile(file)) file = root.resolve("plugins/LuckPerms/uuidcache.txt");
        if (!Files.isRegularFile(file)) return;
        try {
            for (String raw : Files.readAllLines(file, StandardCharsets.UTF_8)) {
                String line = raw.trim();
                if (line.isEmpty() || line.startsWith("#")) continue;
                int idx = line.indexOf(':');
                if (idx <= 0) continue;
                String uuid = normalizeUuid(line.substring(0, idx));
                String name = cleanName(line.substring(idx + 1));
                if (uuid != null && name != null && !name.isEmpty()) book.add(name, uuid);
            }
        } catch (Exception e) {
            warn("读取 LuckPerms uuidcache.txt 失败（忽略）：" + describe(e));
        }
    }

    private static void collectRevives(Path root, IdentityBook book) {
        Path file = root.resolve("plugins/MiniWorld/revives.yml");
        if (!Files.isRegularFile(file)) return;
        try {
            String text = stripBom(Files.readString(file, StandardCharsets.UTF_8));
            for (PlayerBlock b : PlayerBlocks.parse(text).values()) {
                String name = blockPlayerName(text, b);
                if (name != null && !name.isEmpty()) book.add(name, b.uuid);
            }
        } catch (Exception e) {
            warn("读取 revives.yml 失败（忽略）：" + describe(e));
        }
    }

    private static void collectNameFile(Path file, IdentityBook book) {
        if (!Files.isRegularFile(file)) return;
        try {
            boolean first = true;
            for (String raw : Files.readAllLines(file, StandardCharsets.UTF_8)) {
                String line = raw;
                if (first && !line.isEmpty() && line.charAt(0) == '\uFEFF') line = line.substring(1);
                first = false;
                line = line.trim();
                if (line.isEmpty() || line.startsWith("#")) continue;
                String name = line.replaceAll("\\s+", "");
                if (!name.isEmpty()) book.addNameOnly(name);
            }
        } catch (Exception e) {
            warn("读取 " + file.getFileName() + " 失败（忽略）：" + describe(e));
        }
    }

    private static String stripBom(String s) {
        return s != null && !s.isEmpty() && s.charAt(0) == '\uFEFF' ? s.substring(1) : s;
    }

    private static String cleanName(String raw) {
        if (raw == null) return null;
        String s = raw.replace("\uFEFF", "").trim();
        if (s.length() >= 2 && ((s.startsWith("'") && s.endsWith("'")) || (s.startsWith("\"") && s.endsWith("\"")))) {
            s = s.substring(1, s.length() - 1).trim();
        }
        return s;
    }

    private static String readYamlScalar(Path file, String key) {
        try {
            Pattern p = Pattern.compile("^\\s*" + Pattern.quote(key) + "\\s*:\\s*(.*)$");
            boolean first = true;
            for (String raw : Files.readAllLines(file, StandardCharsets.UTF_8)) {
                String line = raw;
                if (first && !line.isEmpty() && line.charAt(0) == '\uFEFF') line = line.substring(1);
                first = false;
                if (line.endsWith("\r")) line = line.substring(0, line.length() - 1);
                Matcher m = p.matcher(line);
                if (m.matches()) return unquoteYaml(m.group(1));
            }
        } catch (Exception ignored) {
        }
        return null;
    }

    private static String unquoteYaml(String raw) {
        if (raw == null) return null;
        String v = raw.trim();
        if (v.length() >= 2 && v.startsWith("'") && v.endsWith("'")) {
            return v.substring(1, v.length() - 1).replace("''", "'").trim();
        }
        if (v.length() >= 2 && v.startsWith("\"") && v.endsWith("\"")) {
            return v.substring(1, v.length() - 1).replace("\\\"", "\"").replace("\\\\", "\\").trim();
        }
        return v;
    }

    // =====================================================================
    // UUID 工具 / 配对解析
    // =====================================================================

    private record Pair(String name, String src, String dst) {}

    private enum ResolveOutcome { NONE, PAIR, PAIR_RESCUE, PENDING }

    private static String offlineUuid(String name) {
        UUID u = UUID.nameUUIDFromBytes(("OfflinePlayer:" + name).getBytes(StandardCharsets.UTF_8));
        return u.toString().toLowerCase(Locale.ROOT);
    }

    private static String normalizeUuid(String raw) {
        if (raw == null) return null;
        String s = raw.trim();
        if (s.startsWith("'") && s.endsWith("'") && s.length() >= 2) s = s.substring(1, s.length() - 1);
        if (s.startsWith("\"") && s.endsWith("\"") && s.length() >= 2) s = s.substring(1, s.length() - 1);
        s = s.trim().toLowerCase(Locale.ROOT).replace("-", "");
        if (s.length() != 32) return null;
        for (int i = 0; i < 32; i++) {
            if (Character.digit(s.charAt(i), 16) < 0) return null;
        }
        return s.substring(0, 8) + "-" + s.substring(8, 12) + "-" + s.substring(12, 16) + "-"
                + s.substring(16, 20) + "-" + s.substring(20);
    }

    private static int uuidVersion(String normalized) {
        if (normalized == null || normalized.length() != 36) return -1;
        int v = Character.digit(normalized.charAt(14), 16);
        return v < 0 ? -1 : v;
    }

    private static Set<String> v4Uuids(Identity info) {
        LinkedHashSet<String> out = new LinkedHashSet<>();
        for (String u : info.observed) if (uuidVersion(u) == 4) out.add(u);
        return out;
    }

    private static final class PendingTargetGuard {
        final long since;
        final boolean fullSwitch;
        final Long baseline;
        final String fingerprint;
        final String personalFp;
        final String sharedFp;
        final String pendingFp;
        boolean keepPending;
        boolean ownWriteAccepted;
        TargetFingerprint acceptedFp;

        PendingTargetGuard(long since, boolean fullSwitch, Long baseline, String fingerprint,
                           String personalFp, String sharedFp, String pendingFp) {
            this.since = since;
            this.fullSwitch = fullSwitch;
            this.baseline = baseline;
            this.fingerprint = fingerprint == null ? "" : fingerprint;
            this.personalFp = personalFp == null ? "" : personalFp;
            this.sharedFp = sharedFp == null ? "" : sharedFp;
            this.pendingFp = pendingFp == null ? "" : pendingFp;
        }
    }

    private static boolean pendingTargetShouldSkip(Path root, String srcUuid, String dstUuid, String display,
                                                   String targetMode, PendingTargetGuard guard) {
        String hint = targetMode.equals("online")
                ? "确需强制覆盖请停服后手动 --force-rescue"
                : "该方向不支持 --force-rescue，确需强制用正版侧覆盖离线侧请先停服备份离线侧后手动处理";
        if (guard.fingerprint != null && !guard.fingerprint.isEmpty()) {
            TargetFingerprint current = targetFingerprintParts(root, dstUuid);
            if (!current.all().equals(guard.fingerprint)) {
                if (guard.pendingFp != null && !guard.pendingFp.isEmpty() && current.all().equals(guard.pendingFp)) {
                    guard.ownWriteAccepted = true;
                    guard.acceptedFp = current;
                    log("检测到上次中断前已写入的检查点，继续：" + display);
                    return false;
                }
                boolean personalChanged = guard.personalFp != null && !guard.personalFp.isEmpty()
                        && guard.sharedFp != null && !guard.sharedFp.isEmpty()
                        && !guard.personalFp.equals(current.personal());
                if (!personalChanged) {
                    // 共享文件整文件变化可能是其他玩家/每日保存造成的，不能当成“本人数据变了”并移除 pending；
                    // 旧记录只有整文件指纹、分不出改动来源时也保守保留待重试记录。
                    guard.keepPending = true;
                    String why = guard.sharedFp != null && !guard.sharedFp.isEmpty()
                            ? "共享文件在待重试后已有变化，无法确认是否本人改动"
                            : "目标侧数据与旧指纹不一致，旧记录无法区分本人/共享文件改动";
                    if (guard.fullSwitch) {
                        log("完整切换保留" + cnMode(targetMode) + "侧：" + display
                                + "（" + why + "，保留待重试记录与目标侧数据，不覆盖；" + hint + "）");
                    } else {
                        log("pending 重试保留" + cnMode(targetMode) + "侧：" + display
                                + "（" + why + "，保留待重试记录与目标侧数据，不覆盖；" + hint + "）");
                    }
                    return true;
                }
                if (guard.fullSwitch) {
                    log("完整切换保留" + cnMode(targetMode) + "侧：" + display
                            + "（目标侧数据在待重试后已有变化，不覆盖）");
                } else {
                    log("pending 重试保留" + cnMode(targetMode) + "侧：" + display
                            + "（目标侧数据在写入检查点后已有变化，不覆盖；" + hint + "）");
                }
                return true;
            }
            return false;
        }
        DataStat src = dataStat(root, srcUuid);
        DataStat dst = dataStat(root, dstUuid);
        if (guard.fullSwitch) {
            if (guard.baseline != null && guard.baseline != 0L) {
                // -1 是旧版“目标当时不存在”的哨兵：目标仍不存在（current == -1）时继续同步；
                // 0 是旧版共享文件-only 的未知哨兵，退回时间兜底。
                long current = dst.found ? dst.latest : -1L;
                if (current != guard.baseline) {
                    log("完整切换保留" + cnMode(targetMode) + "侧：" + display
                            + "（目标侧数据在待重试后已有变化，不覆盖）");
                    return true;
                }
                return false;
            }
            if (!dst.found) return false;
            if (dst.latest <= 0) {
                log("完整切换跳过 " + display + "：无法判断" + cnMode(targetMode) + "侧数据时间，保留现状");
                return true;
            }
            // pending_since 记录待重试决定时间；目标比决定时间新，或没有决定时间时目标比源侧新，都保守保留
            boolean targetUpdated;
            if (guard.since > 0) {
                targetUpdated = dst.latest > guard.since
                        || (src.latest > 0 && dst.latest > src.latest);
            } else {
                targetUpdated = src.latest <= 0 || dst.latest > src.latest;
            }
            if (targetUpdated) {
                log("完整切换保留" + cnMode(targetMode) + "侧：" + display
                        + "（目标侧在待重试后已有更新，不覆盖）");
                return true;
            }
            return false;
        }
        if (guard.baseline != null && guard.baseline != 0L) {
            // 旧版 -1（目标不存在）与正数时间戳都按快照比较；0 是旧版共享文件-only 的未知哨兵，退回时间兜底
            long current = dst.found ? dst.latest : -1L;
            if (current != guard.baseline) {
                log("pending 重试保留" + cnMode(targetMode) + "侧：" + display
                        + "（目标侧数据在待重试后已有变化，不覆盖；" + hint + "）");
                return true;
            }
            return false;
        }
        if (!dst.found) return false;
        if (dst.latest <= 0) {
            log("pending 重试跳过 " + display + "：无法判断" + cnMode(targetMode) + "侧数据时间，保留现状（" + hint + "）");
            return true;
        }
        boolean targetUpdated = guard.since > 0
                ? dst.latest > guard.since
                : (src.latest <= 0 || dst.latest >= src.latest);
        if (targetUpdated) {
            log("pending 重试保留" + cnMode(targetMode) + "侧：" + display
                    + "（目标侧在切换/待重试后已有更新，不覆盖；" + hint + "）");
            return true;
        }
        return false;
    }

    private static void captureBaseline(Path root, PendingRecord rec, String dstUuid) {
        if (rec == null) return;
        TargetFingerprint fp = targetFingerprintParts(root, dstUuid);
        rec.fingerprint = fp.all();
        rec.personalFp = fp.personal();
        rec.sharedFp = fp.shared();
        DataStat st = dataStat(root, dstUuid);
        rec.stamp = st.found ? st.latest : -1L;
        rec.started = true;
    }

    private static final Pattern UUID_TOKEN = Pattern.compile(
            "[0-9a-fA-F]{8}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{12}"
                    + "|(?<![0-9a-fA-F-])[0-9a-fA-F]{32}(?![0-9a-fA-F-])");
    private static final Map<String, HashCacheEntry> TARGET_HASH_CACHE = new HashMap<>();
    private static final Map<String, HashCacheEntry> MASKED_HASH_CACHE = new HashMap<>();
    private static final Map<String, TextCacheEntry> TARGET_TEXT_CACHE = new HashMap<>();
    private static final String CACHE_KEY_SEP = String.valueOf((char) 0);

    private record HashCacheEntry(long mtime, long size, String fileKey, String hash) {}
    private record TextCacheEntry(long mtime, long size, String fileKey, String text) {}

    private static void clearHashCache() {
        TARGET_HASH_CACHE.clear();
        MASKED_HASH_CACHE.clear();
        TARGET_TEXT_CACHE.clear();
    }

    private static void invalidateHashCache(Path f) {
        if (f == null) return;
        try {
            String key = f.toAbsolutePath().normalize().toString();
            TARGET_HASH_CACHE.remove(key);
            TARGET_TEXT_CACHE.remove(key);
            String prefix = key + CACHE_KEY_SEP;
            MASKED_HASH_CACHE.keySet().removeIf(k -> k.startsWith(prefix));
        } catch (Exception ignored) {
        }
    }

    private static boolean samePath(Path a, Path b) {
        if (a == null || b == null) return false;
        try {
            return a.toAbsolutePath().normalize().equals(b.toAbsolutePath().normalize());
        } catch (Exception e) {
            return false;
        }
    }

    private record TargetFingerprint(String all, String personal, String shared) {}

    private static String targetFingerprint(Path root, String uuid) {
        return targetFingerprintParts(root, uuid, null, null).all();
    }

    private static String targetFingerprint(Path root, String uuid, Path overridePath, byte[] overrideData) {
        return targetFingerprintParts(root, uuid, overridePath, overrideData).all();
    }

    private static TargetFingerprint targetFingerprintParts(Path root, String uuid) {
        return targetFingerprintParts(root, uuid, null, null);
    }

    // overridePath/overrideData 用于写入前计算“这次原子写完成后”的指纹，生成 pending_write 检查点
    private static TargetFingerprint targetFingerprintParts(Path root, String uuid, Path overridePath, byte[] overrideData) {
        String u = normalizeUuid(uuid);
        if (u == null) u = uuid == null ? "" : uuid.toLowerCase(Locale.ROOT);
        Path ov = overridePath == null ? null : overridePath.toAbsolutePath().normalize();
        byte[] ovData = overrideData == null ? new byte[0] : overrideData;
        List<String> personal = new ArrayList<>();
        List<String> shared = new ArrayList<>();
        try {
            for (Path world : worldDirs(root)) {
                addPrefixHashes(root, world.resolve("players/data"), u, personal, ov, ovData);
                addHashIfExists(root, world.resolve("players/advancements").resolve(u + ".json"), personal, ov, ovData);
                addHashIfExists(root, world.resolve("players/stats").resolve(u + ".json"), personal, ov, ovData);
                addPrefixHashes(root, world.resolve("playerdata"), u, personal, ov, ovData);
                addHashIfExists(root, world.resolve("advancements").resolve(u + ".json"), personal, ov, ovData);
                addHashIfExists(root, world.resolve("stats").resolve(u + ".json"), personal, ov, ovData);
            }
        } catch (Exception e) {
            personal.add("world-error:" + e.getClass().getSimpleName());
        }
        for (String rel : new String[]{
                "plugins/Essentials/userdata/" + u + ".yml",
                "plugins/LuckPerms/yaml-storage/users/" + u + ".yml",
                "plugins/GriefPreventionData/PlayerData/" + u,
                "plugins/SimpleBackpack/backpacks/" + u + ".yml",
                "plugins/SimpleBackpack/backpacks/" + u + ".overflow.yml",
                "plugins/AuraSkills/userdata/" + u + ".yml"}) {
            addHashIfExists(root, root.resolve(rel), personal, ov, ovData);
        }
        for (String rel : new String[]{"plugins/MiniWorld/revives.yml", "plugins/MiniWorld/spirits.yml", "plugins/MiniWorld/village-players.yml"}) {
            Path f = root.resolve(rel).toAbsolutePath().normalize();
            String block = playerBlockText(f, u, ov, ovData);
            if (block != null) block = maskOtherUuids(block, u);
            personal.add(rel + ":" + (block == null ? "none" : sha256Hex(block.getBytes(StandardCharsets.UTF_8))));
        }
        // 共享文件整文件指纹只能证明“文件变了”，不能证明是本玩家改的；
        // 单独记 sharedFp，变化时保守保留 pending，不因其他玩家改动误删保护。
        for (String rel : new String[]{"plugins/MiniWorld/world-events.yml", "plugins/MiniWorld/twilight-portals.yml",
                "plugins/MiniWorld/villages.yml", "plugins/AxGraves/data.json", "plugins/SimpleBackpack/teams.yml"}) {
            Path abs = root.resolve(rel).toAbsolutePath().normalize();
            boolean overridden = ov != null && abs.equals(ov);
            if (!overridden && !Files.isRegularFile(abs)) continue;
            try {
                String hash = overridden ? maskedUuidHashFromText(new String(ovData, StandardCharsets.UTF_8), u)
                        : cachedMaskedUuidHash(abs, u);
                if (hash != null) shared.add(rel + ":" + hash);
            } catch (Exception e) {
                shared.add(rel + ":error:" + e.getClass().getSimpleName());
            }
        }
        Path claimsAbs = root.resolve("plugins/GriefPreventionData/ClaimData").toAbsolutePath().normalize();
        boolean overrideClaim = ov != null && ov.getParent() != null && ov.getParent().equals(claimsAbs)
                && ov.getFileName() != null && ov.getFileName().toString().endsWith(".yml");
        if (Files.isDirectory(claimsAbs) || overrideClaim) {
            List<Path> files = new ArrayList<>();
            try {
                if (Files.isDirectory(claimsAbs)) {
                    try (DirectoryStream<Path> ds = Files.newDirectoryStream(claimsAbs, "*.yml")) {
                        for (Path f : ds) if (Files.isRegularFile(f)) files.add(f);
                    }
                }
            } catch (Exception ignored) {
            }
            if (overrideClaim) {
                boolean found = false;
                for (Path f : files) if (samePath(f, ov)) { found = true; break; }
                if (!found) files.add(ov);
            }
            files.sort(Comparator.comparing(p -> p.getFileName().toString()));
            for (Path f : files) {
                try {
                    boolean overridden = samePath(f, ov);
                    if (!overridden && !Files.isRegularFile(f)) continue;
                    String hash = overridden ? maskedUuidHashFromText(new String(ovData, StandardCharsets.UTF_8), u)
                            : cachedMaskedUuidHash(f, u);
                    if (hash == null) continue;
                    String rel;
                    try { rel = root.relativize(f.toAbsolutePath().normalize()).toString().replace('\\', '/'); }
                    catch (Exception e) { rel = f.getFileName().toString(); }
                    shared.add("claim:" + rel + ":" + hash);
                } catch (Exception ignored) {
                }
            }
        }
        List<String> all = new ArrayList<>(personal.size() + shared.size());
        all.addAll(personal);
        all.addAll(shared);
        return new TargetFingerprint(sha256Parts(all), sha256Parts(personal), sha256Parts(shared));
    }

    private static String sha256Parts(List<String> parts) {
        List<String> sorted = new ArrayList<>(parts);
        Collections.sort(sorted);
        return sha256Hex(("v1\n" + String.join("\n", sorted)).getBytes(StandardCharsets.UTF_8));
    }

    private static String maskedUuidHashFromText(String text, String uuid) {
        if (!textContainsUuidString(text, uuid)) return null;
        return sha256Hex(maskOtherUuids(text, uuid).getBytes(StandardCharsets.UTF_8));
    }

    private static String maskOtherUuids(String text, String keepUuid) {
        if (text == null) return null;
        String keep = keepUuid == null ? "" : keepUuid.toLowerCase(Locale.ROOT).replace("-", "");
        Matcher m = UUID_TOKEN.matcher(text);
        StringBuffer sb = new StringBuffer();
        while (m.find()) {
            String token = m.group();
            String compact = token.replace("-", "").toLowerCase(Locale.ROOT);
            String replacement = !keep.isEmpty() && compact.equals(keep) ? token : "<uuid>";
            m.appendReplacement(sb, Matcher.quoteReplacement(replacement));
        }
        m.appendTail(sb);
        return sb.toString();
    }

    private static String cachedMaskedUuidHash(Path f, String uuid) throws IOException {
        Path abs = f.toAbsolutePath().normalize();
        if (!Files.isRegularFile(abs)) return null;
        long mtime = Files.getLastModifiedTime(abs).toMillis();
        long size = Files.size(abs);
        String fileKey = fileKeyOf(abs);
        String key = abs + CACHE_KEY_SEP + uuid;
        HashCacheEntry c = MASKED_HASH_CACHE.get(key);
        if (c != null && c.mtime == mtime && c.size == size && java.util.Objects.equals(c.fileKey, fileKey)) {
            return c.hash.equals("-") ? null : c.hash;
        }
        String text = cachedReadText(abs);
        String h = maskedUuidHashFromText(text, uuid);
        MASKED_HASH_CACHE.put(key, new HashCacheEntry(mtime, size, fileKey, h == null ? "-" : h));
        return h;
    }

    private static String cachedReadText(Path f) throws IOException {
        Path abs = f.toAbsolutePath().normalize();
        long mtime = Files.getLastModifiedTime(abs).toMillis();
        long size = Files.size(abs);
        String fileKey = fileKeyOf(abs);
        String key = abs.toString();
        TextCacheEntry c = TARGET_TEXT_CACHE.get(key);
        if (c != null && c.mtime == mtime && c.size == size && java.util.Objects.equals(c.fileKey, fileKey)) return c.text;
        String text = Files.readString(abs, StandardCharsets.UTF_8);
        TARGET_TEXT_CACHE.put(key, new TextCacheEntry(mtime, size, fileKey, text));
        return text;
    }

    private static String fileKeyOf(Path abs) {
        try {
            Object fk = Files.readAttributes(abs, BasicFileAttributes.class).fileKey();
            return fk == null ? "" : fk.toString();
        } catch (Exception e) {
            return "";
        }
    }

    private static void addPrefixHashes(Path root, Path dir, String uuid, List<String> parts,
                                        Path overridePath, byte[] overrideData) {
        Path dirAbs = dir.toAbsolutePath().normalize();
        String overrideName = "";
        if (overridePath != null && overridePath.getParent() != null && overridePath.getParent().equals(dirAbs)
                && overridePath.getFileName() != null) {
            overrideName = overridePath.getFileName().toString();
        }
        boolean overrideInDir = overrideName.length() >= 36
                && overrideName.regionMatches(true, 0, uuid, 0, 36);
        if (!Files.isDirectory(dirAbs) && !overrideInDir) return;
        boolean overrideHandled = false;
        if (Files.isDirectory(dirAbs)) {
            try (DirectoryStream<Path> ds = Files.newDirectoryStream(dirAbs)) {
                List<Path> files = new ArrayList<>();
                for (Path f : ds) {
                    if (!Files.isRegularFile(f)) continue;
                    String n = f.getFileName().toString();
                    if (n.length() >= 36 && n.regionMatches(true, 0, uuid, 0, 36)) files.add(f);
                }
                files.sort(Comparator.comparing(p -> p.getFileName().toString()));
                for (Path f : files) {
                    if (overridePath != null && samePath(f, overridePath)) overrideHandled = true;
                    addHashIfExists(root, f, parts, overridePath, overrideData);
                }
            } catch (Exception ignored) {
            }
        }
        if (overrideInDir && !overrideHandled) {
            addHashIfExists(root, dirAbs.resolve(overrideName), parts, overridePath, overrideData);
        }
    }

    private static void addHashIfExists(Path root, Path f, List<String> parts,
                                        Path overridePath, byte[] overrideData) {
        if (f == null) return;
        Path abs = f.toAbsolutePath().normalize();
        String rel;
        try { rel = root.relativize(abs).toString().replace('\\', '/'); }
        catch (Exception e) { rel = f.getFileName().toString(); }
        if (overridePath != null && abs.equals(overridePath)) {
            parts.add(rel + ":" + sha256Hex(overrideData == null ? new byte[0] : overrideData));
            return;
        }
        if (!Files.isRegularFile(abs)) return;
        parts.add(rel + ":" + cachedSha256File(abs));
    }

    private static String playerBlockText(Path f, String uuid, Path overridePath, byte[] overrideData) {
        if (f == null) return null;
        Path abs = f.toAbsolutePath().normalize();
        boolean overridden = overridePath != null && abs.equals(overridePath);
        if (!overridden && !Files.isRegularFile(abs)) return null;
        try {
            String text = stripBom(overridden ? new String(overrideData == null ? new byte[0] : overrideData,
                    StandardCharsets.UTF_8) : cachedReadText(abs));
            PlayerBlock block = PlayerBlocks.parse(text).get(uuid);
            if (block == null) return null;
            String[] lines = text.split("\n", -1);
            if (block.keyIndex < 0 || block.keyIndex >= lines.length) return null;
            int end = Math.min(block.end, lines.length);
            if (end <= block.keyIndex) return null;
            return String.join("\n", Arrays.copyOfRange(lines, block.keyIndex, end));
        } catch (Exception e) {
            return null;
        }
    }

    private static boolean textContainsUuidString(String text, String uuid) {
        if (text == null || uuid == null || uuid.isEmpty()) return false;
        String keep = uuid.toLowerCase(Locale.ROOT).replace("-", "");
        if (keep.isEmpty()) return false;
        Matcher m = UUID_TOKEN.matcher(text);
        while (m.find()) {
            if (m.group().replace("-", "").equalsIgnoreCase(keep)) return true;
        }
        return false;
    }

    private static MessageDigest sha256Digest() {
        try {
            return MessageDigest.getInstance("SHA-256");
        } catch (Exception e) {
            throw new IllegalStateException("SHA-256 不可用", e);
        }
    }

    private static String sha256Hex(byte[] data) {
        return HexFormat.of().formatHex(sha256Digest().digest(data == null ? new byte[0] : data));
    }

    private static String cachedSha256File(Path f) {
        try {
            Path abs = f.toAbsolutePath().normalize();
            String key = abs.toString();
            long mtime = Files.getLastModifiedTime(abs).toMillis();
            long size = Files.size(abs);
            String fileKey = "";
            try {
                Object fk = Files.readAttributes(abs, BasicFileAttributes.class).fileKey();
                if (fk != null) fileKey = fk.toString();
            } catch (Exception ignored) {
            }
            HashCacheEntry c = TARGET_HASH_CACHE.get(key);
            if (c != null && c.mtime == mtime && c.size == size
                    && java.util.Objects.equals(c.fileKey, fileKey)) return c.hash;
            String h = sha256File(abs);
            TARGET_HASH_CACHE.put(key, new HashCacheEntry(mtime, size, fileKey, h));
            return h;
        } catch (Exception e) {
            return sha256File(f);
        }
    }

    private static String sha256File(Path f) {
        try (InputStream in = Files.newInputStream(f)) {
            MessageDigest md = sha256Digest();
            byte[] buf = new byte[8192];
            int n;
            while ((n = in.read(buf)) > 0) md.update(buf, 0, n);
            return HexFormat.of().formatHex(md.digest());
        } catch (Exception e) {
            return "unreadable:" + e.getClass().getSimpleName();
        }
    }

    private static ResolveOutcome resolvePair(Identity info, String source, Path root, List<Pair> pairs,
                                              Set<String> pending, MojangLookup mojang,
                                              boolean rescueCompare, boolean rescueDirect,
                                              PendingTargetGuard pendingGuard) {
        String display = info.primaryName();
        if (display == null || display.isEmpty()) return ResolveOutcome.NONE;
        if (source.equals("offline")) {
            LinkedHashMap<String, String> offs = new LinkedHashMap<>();
            for (String n : info.exactNames) offs.putIfAbsent(offlineUuid(n), n);
            for (String u : info.observed) if (uuidVersion(u) == 3) offs.putIfAbsent(u, display);
            if (offs.isEmpty()) return ResolveOutcome.NONE;

            String srcUuid;
            String srcName;
            if (offs.size() == 1) {
                Map.Entry<String, String> e = offs.entrySet().iterator().next();
                srcUuid = e.getKey();
                srcName = e.getValue();
            } else {
                List<Map.Entry<String, String>> withData = new ArrayList<>();
                for (Map.Entry<String, String> e : offs.entrySet()) {
                    if (hasSourceData(root, e.getKey())) withData.add(e);
                }
                if (withData.size() == 1) {
                    srcUuid = withData.get(0).getKey();
                    srcName = withData.get(0).getValue();
                } else {
                    warn("名字 " + display + " 对应多个离线 UUID 候选（" + String.join("、", offs.keySet())
                            + "），无法确定源，跳过且不合并");
                    return ResolveOutcome.NONE;
                }
            }

            if (!hasAnySourceData(root, srcUuid)) return ResolveOutcome.NONE; // 离线侧没有任何数据，无需同步/不必查映射
            Set<String> v4 = v4Uuids(info);
            if (v4.size() > 1) {
                warn("名字 " + display + " 有多个正版 UUID 候选（" + String.join("、", v4) + "），跳过且不合并");
                return ResolveOutcome.NONE;
            }
            String dstUuid;
            if (v4.size() == 1) {
                dstUuid = v4.iterator().next();
            } else {
                if (!hasAnySourceData(root, srcUuid)) return ResolveOutcome.NONE;
                dstUuid = mojang.lookup(srcName);
                if (dstUuid == null) {
                    pending.add(srcName);
                    warn("缺少 " + srcName + " 的正版 UUID（离线侧有数据），已记入待重试");
                    return ResolveOutcome.PENDING;
                }
            }
            if (dstUuid.equals(srcUuid)) return ResolveOutcome.NONE;
            if (pendingGuard != null && pendingTargetShouldSkip(root, srcUuid, dstUuid, srcName, "online", pendingGuard)) {
                return ResolveOutcome.NONE;
            }
            if (rescueCompare) {
                DataStat off = dataStat(root, srcUuid);
                if (!off.found) return ResolveOutcome.NONE;
                DataStat on = dataStat(root, dstUuid);
                if (on.found) {
                    if (off.latest <= 0 || on.latest <= 0) {
                        log("首次补救跳过 " + srcName + "：无法判断两侧数据时间，保留现状");
                        return ResolveOutcome.NONE;
                    }
                    if (off.latest <= on.latest) {
                        log("首次补救保留正版侧：" + srcName + "（正版侧有数据且不早于离线侧）");
                        return ResolveOutcome.NONE;
                    }
                }
                log("首次补救同步：" + srcName + "（离线侧有数据且正版侧无数据或更旧）");
            }
            pairs.add(new Pair(srcName, srcUuid, dstUuid));
            return (rescueCompare || rescueDirect) ? ResolveOutcome.PAIR_RESCUE : ResolveOutcome.PAIR;
        } else {
            Set<String> v4 = v4Uuids(info);
            if (v4.size() > 1) {
                warn("名字 " + display + " 有多个正版 UUID 候选（" + String.join("、", v4) + "），跳过且不合并");
                return ResolveOutcome.NONE;
            }
            if (v4.isEmpty()) return ResolveOutcome.NONE;
            String srcUuid = v4.iterator().next();

            LinkedHashMap<String, String> offs = new LinkedHashMap<>();
            for (String n : info.exactNames) offs.putIfAbsent(offlineUuid(n), n);
            for (String u : info.observed) {
                if (uuidVersion(u) != 3) continue;
                String n = display;
                for (String exact : info.exactNames) {
                    if (offlineUuid(exact).equals(u)) { n = exact; break; }
                }
                offs.putIfAbsent(u, n);
            }
            if (offs.isEmpty()) return ResolveOutcome.NONE;
            Map.Entry<String, String> chosen;
            if (offs.size() == 1) {
                chosen = offs.entrySet().iterator().next();
            } else {
                // 大小写变体（Alice / alice）会算出不同离线 UUID：优先用离线侧已有数据消歧
                List<Map.Entry<String, String>> withData = new ArrayList<>();
                for (Map.Entry<String, String> e : offs.entrySet()) {
                    if (hasSourceData(root, e.getKey())) withData.add(e);
                }
                if (withData.size() == 1) {
                    chosen = withData.get(0);
                } else if (withData.size() > 1) {
                    warn("名字 " + display + " 对应多个离线 UUID 候选（" + String.join("、", offs.keySet())
                            + "），且都有数据，无法确定目标，跳过且不合并");
                    return ResolveOutcome.NONE;
                } else {
                    // 离线侧还没有数据：优先已出现过的离线 v3 UUID，否则按正版侧第一顺位名字（usercache 优先）
                    Map.Entry<String, String> observedV3 = null;
                    int observedCount = 0;
                    for (Map.Entry<String, String> e : offs.entrySet()) {
                        if (info.observed.contains(e.getKey()) && uuidVersion(e.getKey()) == 3) {
                            observedCount++;
                            observedV3 = e;
                        }
                    }
                    if (observedCount == 1) {
                        chosen = observedV3;
                    } else {
                        Map.Entry<String, String> primary = null;
                        for (Map.Entry<String, String> e : offs.entrySet()) {
                            if (e.getValue().equals(display)) { primary = e; break; }
                        }
                        chosen = primary != null ? primary : offs.entrySet().iterator().next();
                        log("名字 " + display + " 有多个大小写写法且离线侧没有数据可消歧，按 "
                                + chosen.getValue() + " 的离线 UUID 作为目标");
                    }
                }
            }
            String dstUuid = chosen.getKey();
            if (dstUuid.equals(srcUuid)) return ResolveOutcome.NONE;
            if (pendingGuard != null && pendingTargetShouldSkip(root, srcUuid, dstUuid, chosen.getValue(), "offline", pendingGuard)) {
                return ResolveOutcome.NONE;
            }
            pairs.add(new Pair(chosen.getValue(), srcUuid, dstUuid));
            return (rescueCompare || rescueDirect) ? ResolveOutcome.PAIR_RESCUE : ResolveOutcome.PAIR;
        }
    }

    // =====================================================================
    // Mojang 查询（可选，短超时，最多几次）
    // =====================================================================

    private static final class MojangLookup {
        private static final int MAX_LOOKUPS = 3;
        private static final int MAX_TRANSIENT_FAILURES = 6;
        private static final int MAX_TOTAL_REQUESTS = 12;
        private static final long SUCCESS_TTL_MS = 24L * 60 * 60 * 1000;
        private static final long NOT_FOUND_TTL_MS = 24L * 60 * 60 * 1000;
        private static final long TRANSIENT_TTL_MS = 5L * 60 * 1000;
        private static final int MAX_CACHE_ENTRIES = 500;
        private final boolean disabled;
        private final Path cacheFile;
        private final Map<String, String[]> cache = new LinkedHashMap<>();
        private int resolved = 0;
        private int transientFailures = 0;
        private int requests = 0;
        private boolean cappedLogged = false;
        private boolean disabledLogged = false;
        private HttpClient client;

        MojangLookup(boolean disabled, Path cacheFile) {
            this.disabled = disabled;
            this.cacheFile = cacheFile;
            if (!disabled) loadCache();
        }

        private void loadCache() {
            if (cacheFile == null || !Files.isRegularFile(cacheFile)) return;
            try {
                for (String raw : Files.readAllLines(cacheFile, StandardCharsets.UTF_8)) {
                    String line = raw.trim();
                    int eq = line.indexOf('=');
                    if (eq <= 0) continue;
                    String key = line.substring(0, eq).trim().toLowerCase(Locale.ROOT);
                    String[] parts = line.substring(eq + 1).split(":", 3);
                    if (key.isEmpty() || parts.length != 3) continue;
                    cache.put(key, new String[]{parts[0], parts[1], parts[2]});
                }
            } catch (Exception ignored) {
            }
        }

        private void saveCache() {
            if (cacheFile == null) return;
            try {
                Files.createDirectories(cacheFile.getParent());
                StringBuilder sb = new StringBuilder();
                for (Map.Entry<String, String[]> e : new java.util.TreeMap<>(cache).entrySet()) {
                    String[] v = e.getValue();
                    sb.append(e.getKey()).append('=').append(v[0]).append(':').append(v[1]).append(':').append(v[2]).append('\n');
                }
                writeAtomic(cacheFile, sb.toString().getBytes(StandardCharsets.UTF_8));
            } catch (Exception ignored) {
            }
        }

        private void cacheResult(String name, String kind, String value) {
            cache.put(name.toLowerCase(Locale.ROOT), new String[]{kind, value, String.valueOf(System.currentTimeMillis())});
            trimCache();
            saveCache();
        }

        private void trimCache() {
            while (cache.size() > MAX_CACHE_ENTRIES) {
                String oldestKey = null;
                long oldestTs = Long.MAX_VALUE;
                for (Map.Entry<String, String[]> e : cache.entrySet()) {
                    long ts = Long.MAX_VALUE;
                    try { ts = Long.parseLong(e.getValue()[2]); } catch (Exception ignored) {}
                    if (oldestKey == null || ts < oldestTs) {
                        oldestKey = e.getKey();
                        oldestTs = ts;
                    }
                }
                if (oldestKey == null) break;
                cache.remove(oldestKey);
            }
        }

        private boolean cacheFresh(String[] entry, long ttl) {
            if (entry == null || entry.length != 3) return false;
            try {
                long ts = Long.parseLong(entry[2]);
                return System.currentTimeMillis() - ts < ttl;
            } catch (Exception e) {
                return false;
            }
        }

        String lookup(String name) {
            if (disabled) {
                if (!disabledLogged) {
                    disabledLogged = true;
                    log("已关闭 Mojang 在线查询（--no-mojang），缺失的正版 UUID 记入待重试");
                }
                return null;
            }
            String key = name.toLowerCase(Locale.ROOT);
            String[] cached = cache.get(key);
            if (cached != null && cached.length == 3) {
                if ("U".equals(cached[0]) && normalizeUuid(cached[1]) != null && cacheFresh(cached, SUCCESS_TTL_MS)) {
                    return normalizeUuid(cached[1]);
                }
                if ("N".equals(cached[0]) && cacheFresh(cached, NOT_FOUND_TTL_MS)) {
                    log("Mojang 查询 " + name + "：没有此正版账号（缓存）");
                    return null;
                }
                if ("T".equals(cached[0]) && cacheFresh(cached, TRANSIENT_TTL_MS)) {
                    log("Mojang 查询 " + name + "：最近暂时失败，跳过重查");
                    return null;
                }
            }
            if (resolved >= MAX_LOOKUPS || transientFailures >= MAX_TRANSIENT_FAILURES
                    || requests >= MAX_TOTAL_REQUESTS) {
                if (!cappedLogged) {
                    cappedLogged = true;
                    warn("本次 Mojang 查询额度已用尽（成功 " + MAX_LOOKUPS + " 个 / 暂时失败 "
                            + MAX_TRANSIENT_FAILURES + " 次 / 总请求 " + MAX_TOTAL_REQUESTS + " 次），其余记入待重试");
                }
                return null;
            }
            try {
                if (client == null) {
                    client = HttpClient.newBuilder()
                            .connectTimeout(Duration.ofSeconds(3))
                            .followRedirects(HttpClient.Redirect.NORMAL)
                            .build();
                }
                String encoded = URLEncoder.encode(name, StandardCharsets.UTF_8).replace("+", "%20");
                URI uri = URI.create("https://api.mojang.com/users/profiles/minecraft/" + encoded);
                HttpRequest req = HttpRequest.newBuilder(uri)
                        .timeout(Duration.ofSeconds(4))
                        .header("User-Agent", "mini-world-server-uuid-sync/1.0")
                        .GET()
                        .build();
                requests++;
                HttpResponse<String> resp = client.send(req, HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
                int status = resp.statusCode();
                if (status == 404) {
                    // 404 是明确“当前无此正版账号”，缓存后不重复查询，也不占成功查询额度
                    cacheResult(name, "N", "-");
                    log("Mojang 查询 " + name + "：没有此正版账号（HTTP 404）");
                    return null;
                }
                if (status != 200) {
                    transientFailures++;
                    cacheResult(name, "T", "-");
                    log("Mojang 查询 " + name + " 暂时失败：HTTP " + status);
                    return null;
                }
                Matcher m = Pattern.compile("\"id\"\\s*:\\s*\"([0-9a-fA-F]{32})\"").matcher(resp.body());
                if (!m.find()) {
                    transientFailures++;
                    cacheResult(name, "T", "-");
                    log("Mojang 查询 " + name + " 暂时失败：返回内容没有 id");
                    return null;
                }
                String uuid = normalizeUuid(m.group(1));
                if (uuid == null) {
                    transientFailures++;
                    cacheResult(name, "T", "-");
                    log("Mojang 查询 " + name + " 暂时失败：id 格式无法识别");
                    return null;
                }
                resolved++;
                cacheResult(name, "U", uuid);
                return uuid;
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                transientFailures++;
                return null;
            } catch (Exception e) {
                transientFailures++;
                cacheResult(name, "T", "-");
                log("Mojang 查询 " + name + " 暂时失败：" + describe(e));
                return null;
            }
        }
    }

    // =====================================================================
    // 源数据是否存在（用于判断要不要查 Mojang / 记 pending）
    // =====================================================================

    private static final class DataStat {
        boolean found;
        long latest;

        void see(Path f) {
            if (f == null || !Files.isRegularFile(f)) return;
            found = true;
            try {
                long t = Files.getLastModifiedTime(f).toMillis();
                if (t > latest) latest = t;
            } catch (Exception ignored) {
            }
        }

        void seeTime(long t) {
            if (t > latest) latest = t;
        }

        void seePresence() {
            found = true;
        }
    }

    private static DataStat dataStat(Path root, String uuid) {
        DataStat st = new DataStat();
        for (Path world : worldDirs(root)) {
            seePrefixData(world.resolve("players/data"), uuid, st);
            st.see(world.resolve("players/advancements").resolve(uuid + ".json"));
            st.see(world.resolve("players/stats").resolve(uuid + ".json"));
            seePrefixData(world.resolve("playerdata"), uuid, st);
            st.see(world.resolve("advancements").resolve(uuid + ".json"));
            st.see(world.resolve("stats").resolve(uuid + ".json"));
        }
        Path ess = root.resolve("plugins/Essentials/userdata/" + uuid + ".yml");
        if (Files.isRegularFile(ess)) {
            st.see(ess);
            seeEssentialsTimes(ess, st);
        }
        for (String rel : new String[]{
                "plugins/LuckPerms/yaml-storage/users/" + uuid + ".yml",
                "plugins/GriefPreventionData/PlayerData/" + uuid,
                "plugins/SimpleBackpack/backpacks/" + uuid + ".yml",
                "plugins/SimpleBackpack/backpacks/" + uuid + ".overflow.yml",
                "plugins/AuraSkills/userdata/" + uuid + ".yml"}) {
            st.see(root.resolve(rel));
        }
        // 共享文件只说明“这一侧有数据”（found），整文件 mtime 会被其他玩家/每日保存刷新，绝不能计入 latest
        for (String rel : new String[]{"plugins/MiniWorld/revives.yml", "plugins/MiniWorld/spirits.yml", "plugins/MiniWorld/village-players.yml"}) {
            Path f = root.resolve(rel);
            if (!Files.isRegularFile(f)) continue;
            try {
                String text = stripBom(Files.readString(f, StandardCharsets.UTF_8));
                if (PlayerBlocks.parse(text).containsKey(uuid)) st.seePresence();
            } catch (Exception ignored) {
            }
        }
        for (String rel : new String[]{"plugins/MiniWorld/world-events.yml", "plugins/MiniWorld/twilight-portals.yml",
                "plugins/MiniWorld/villages.yml", "plugins/AxGraves/data.json", "plugins/SimpleBackpack/teams.yml"}) {
            if (textContainsUuid(root.resolve(rel), uuid)) st.seePresence();
        }
        Path claims = root.resolve("plugins/GriefPreventionData/ClaimData");
        if (Files.isDirectory(claims)) {
            try (DirectoryStream<Path> ds = Files.newDirectoryStream(claims, "*.yml")) {
                for (Path f : ds) if (textContainsUuid(f, uuid)) st.seePresence();
            } catch (Exception ignored) {
            }
        }
        return st;
    }

    private static void seeEssentialsTimes(Path ess, DataStat st) {
        try {
            boolean first = true;
            boolean inTimestamps = false;
            int timestampsIndent = 0;
            for (String raw : Files.readAllLines(ess, StandardCharsets.UTF_8)) {
                String line = raw;
                if (first && !line.isEmpty() && line.charAt(0) == '\uFEFF') line = line.substring(1);
                first = false;
                if (line.endsWith("\r")) line = line.substring(0, line.length() - 1);
                String trimmed = line.trim();
                if (trimmed.isEmpty() || trimmed.startsWith("#")) continue;
                int indent = indentWidth(line);
                if (inTimestamps) {
                    if (indent <= timestampsIndent) {
                        inTimestamps = false;
                    } else {
                        Matcher m = Pattern.compile("^(login|logout)\\s*:\\s*(.*)$").matcher(trimmed);
                        if (m.matches()) seeTimestampValue(m.group(2), st);
                        continue;
                    }
                }
                if (indent == 0 && Pattern.compile("^timestamps\\s*:\\s*(?:#.*)?$").matcher(trimmed).matches()) {
                    inTimestamps = true;
                    timestampsIndent = indent;
                    continue;
                }
                // 兼容旧格式顶层 lastLogoff（真实 EssentialsX 2.22.1 用 timestamps.login/logout 毫秒时间戳）
                if (indent == 0) {
                    Matcher m = Pattern.compile("^lastLogoff\\s*:\\s*(.*)$").matcher(trimmed);
                    if (m.matches()) seeTimestampValue(m.group(1), st);
                }
            }
        } catch (Exception ignored) {
        }
    }

    private static void seeTimestampValue(String raw, DataStat st) {
        if (raw == null) return;
        Matcher m = Pattern.compile("^[\'\"]?([0-9]+)[\'\"]?(?:\\s*(?:#.*)?)?$").matcher(raw.trim());
        if (!m.matches()) return;
        try {
            long t = Long.parseLong(m.group(1));
            if (t > 0) st.seeTime(t < 100_000_000_000L ? t * 1000L : t);
        } catch (Exception ignored) {
        }
    }

    private static void seePrefixData(Path dir, String uuid, DataStat st) {
        if (!Files.isDirectory(dir)) return;
        try (DirectoryStream<Path> ds = Files.newDirectoryStream(dir)) {
            for (Path f : ds) {
                if (!Files.isRegularFile(f)) continue;
                String n = f.getFileName().toString();
                if (n.length() >= 36 && n.regionMatches(true, 0, uuid, 0, 36)) st.see(f);
            }
        } catch (Exception ignored) {
        }
    }

    private static boolean hasSourceData(Path root, String uuid) {
        return dataStat(root, uuid).found;
    }

    private static boolean hasAnySourceData(Path root, String uuid) {
        if (hasSourceData(root, uuid)) return true;
        // 数据库里的行不在逐玩家文件里；文件存在就继续让 Migrator 尝试查询迁移
        return Files.isRegularFile(root.resolve("plugins/GSit/data/data.db"))
                || Files.isRegularFile(root.resolve("plugins/CoreProtect/database.duckdb"));
    }

    private static boolean textContainsUuid(Path f, String uuid) {
        if (!Files.isRegularFile(f)) return false;
        try {
            return textContainsUuidString(cachedReadText(f), uuid);
        } catch (Exception e) {
            return false;
        }
    }

    // =====================================================================
    // 迁移
    // =====================================================================

    @FunctionalInterface
    private interface ThrowingRunnable {
        void run() throws Exception;
    }

    private static final class SyncProgress {
        private final Path root;
        private final Path stateFile;
        private final String mode;
        private final boolean dryRun;
        private final LinkedHashMap<String, PendingRecord> records;

        SyncProgress(Path root, Path stateFile, String mode, boolean dryRun,
                     LinkedHashMap<String, PendingRecord> records) {
            this.root = root;
            this.stateFile = stateFile;
            this.mode = mode;
            this.dryRun = dryRun;
            this.records = records;
        }

        private PendingRecord recFor(Pair p) {
            String c = cleanName(p.name());
            if (c == null || c.isEmpty()) return null;
            return records.get(c.toLowerCase(Locale.ROOT));
        }

        // 目标文件原子替换前先把“这次写完成后的目标指纹”落盘，写到一半被杀也能认出自己的写入
        void beforeWrite(Pair p, Path dst, byte[] data) throws IOException {
            if (dryRun) return;
            PendingRecord rec = recFor(p);
            if (rec == null) return;
            Path abs = dst.toAbsolutePath().normalize();
            String expected = targetFingerprint(root, p.dst(), abs, data);
            rec.writeFp = expected;
            try { rec.writePath = root.relativize(abs).toString().replace('\\', '/'); }
            catch (Exception e) { rec.writePath = abs.toString(); }
            if (!writeState(stateFile, mode, records.values())) {
                throw new IOException("写入同步检查点失败（目标写入前）");
            }
        }

        void afterWrite(Pair p) {
            if (dryRun) return;
            PendingRecord rec = recFor(p);
            if (rec == null) return;
            try {
                rec.clearWriteMarker();
                captureBaseline(root, rec, p.dst());
                if (!writeState(stateFile, mode, records.values())) {
                    warn("写入同步检查点失败：" + rec.name);
                }
            } catch (Exception e) {
                warn("记录 " + p.name() + " 的同步检查点失败：" + describe(e));
            }
        }

        void afterAttempt(Pair p) {
            if (dryRun) return;
            PendingRecord rec = recFor(p);
            if (rec == null) return;
            try {
                rec.clearWriteMarker();
                captureBaseline(root, rec, p.dst());
                if (!writeState(stateFile, mode, records.values())) {
                    warn("写入同步检查点失败：" + rec.name);
                }
            } catch (Exception e) {
                warn("记录 " + p.name() + " 的同步检查点失败：" + describe(e));
            }
        }
    }

    private static final class Migrator {
        private final Path root;
        private final boolean dryRun;
        private final Backup backup;
        private final SyncProgress progress;
        final LinkedHashSet<String> failedNames = new LinkedHashSet<>();
        private boolean migratedAny = false;
        private int changes = 0;

        Migrator(Path root, boolean dryRun, String rollbackMode, SyncProgress progress) {
            this.root = root;
            this.dryRun = dryRun;
            this.backup = new Backup(root, dryRun, rollbackMode);
            this.progress = progress;
        }

        void run(List<Pair> pairs) {
            for (Pair p : pairs) {
                attempt(p, "世界玩家数据", () -> migrateWorld(p));
                if ("mid-migrate".equals(System.getenv("UUID_SYNC_TEST_ABORT"))) {
                    log("测试钩子：在迁移中途中止");
                    throw new IllegalStateException("UUID_SYNC_TEST_ABORT=mid-migrate");
                }
                attempt(p, "Essentials 玩家数据", () -> copySingle(p,
                        "plugins/Essentials/userdata/" + p.src + ".yml",
                        "plugins/Essentials/userdata/" + p.dst + ".yml"));
                attempt(p, "LuckPerms 玩家数据", () -> copySingle(p,
                        "plugins/LuckPerms/yaml-storage/users/" + p.src + ".yml",
                        "plugins/LuckPerms/yaml-storage/users/" + p.dst + ".yml"));
                attempt(p, "GriefPrevention 玩家数据", () -> copySingle(p,
                        "plugins/GriefPreventionData/PlayerData/" + p.src,
                        "plugins/GriefPreventionData/PlayerData/" + p.dst));
                attempt(p, "GriefPrevention 领地归属", () -> migrateClaims(p));
                attempt(p, "SimpleBackpack 背包", () -> copySingle(p,
                        "plugins/SimpleBackpack/backpacks/" + p.src + ".yml",
                        "plugins/SimpleBackpack/backpacks/" + p.dst + ".yml"));
                attempt(p, "SimpleBackpack 溢出物品", () -> copySingle(p,
                        "plugins/SimpleBackpack/backpacks/" + p.src + ".overflow.yml",
                        "plugins/SimpleBackpack/backpacks/" + p.dst + ".overflow.yml"));
                attempt(p, "AuraSkills 玩家数据", () -> migrateAuraSkills(p));
                attempt(p, "MiniWorld revives.yml", () -> migratePlayerBlocks(p, "plugins/MiniWorld/revives.yml"));
                attempt(p, "MiniWorld spirits.yml", () -> migratePlayerBlocks(p, "plugins/MiniWorld/spirits.yml"));
                attempt(p, "MiniWorld village-players.yml", () -> migratePlayerBlocks(p, "plugins/MiniWorld/village-players.yml"));
                attempt(p, "MiniWorld world-events.yml", () -> replaceTextFile(p, "plugins/MiniWorld/world-events.yml"));
                attempt(p, "MiniWorld twilight-portals.yml", () -> replaceTextFile(p, "plugins/MiniWorld/twilight-portals.yml"));
                attempt(p, "MiniWorld villages.yml", () -> replaceTextFile(p, "plugins/MiniWorld/villages.yml"));
                attempt(p, "AxGraves 墓碑", () -> replaceTextFile(p, "plugins/AxGraves/data.json"));
                attempt(p, "SimpleBackpack 团队", () -> replaceTextFile(p, "plugins/SimpleBackpack/teams.yml"));
            }
            migrateSqlite(pairs);
            migrateDuckDb(pairs);
            cleanupEssentialsCaches();

            log("同步结果：改动 " + changes + " 处"
                    + (backup.createdPath() != null ? "，备份目录 .deploy/uuid-sync-backup/" + backup.createdPath().getFileName() : "，无需备份")
                    + (dryRun ? "（dry-run）" : ""));
        }

        private void attempt(Pair p, String label, ThrowingRunnable r) {
            try {
                r.run();
            } catch (Exception e) {
                failedNames.add(p.name);
                warn("同步 " + p.name + " 的" + label + "失败：" + describe(e));
            }
            if (progress != null) progress.afterAttempt(p);
        }

        private void targetWrite(Pair p, Path dst, byte[] data) throws IOException {
            if (progress != null) progress.beforeWrite(p, dst, data);
            writeAtomic(dst, data);
            if ("mid-write".equals(System.getenv("UUID_SYNC_TEST_ABORT"))) {
                log("测试钩子：在写入一个目标文件后中止");
                throw new Error("UUID_SYNC_TEST_ABORT=mid-write");
            }
            if (progress != null) progress.afterWrite(p);
        }

        private String rel(Path p) {
            try {
                return root.relativize(p).toString().replace('\\', '/');
            } catch (Exception e) {
                return p.toString();
            }
        }

        private void migrateWorld(Pair p) throws Exception {
            for (Path world : worldDirs(root)) {
                copyPrefixFiles(p, world.resolve("players/data"));
                copyExact(p, world.resolve("players/advancements"), p.src + ".json", p.dst + ".json");
                copyExact(p, world.resolve("players/stats"), p.src + ".json", p.dst + ".json");
                copyPrefixFiles(p, world.resolve("playerdata"));
                copyExact(p, world.resolve("advancements"), p.src + ".json", p.dst + ".json");
                copyExact(p, world.resolve("stats"), p.src + ".json", p.dst + ".json");
            }
        }

        private void copyPrefixFiles(Pair p, Path dir) throws IOException {
            if (!Files.isDirectory(dir)) return;
            List<Path> files = new ArrayList<>();
            try (DirectoryStream<Path> ds = Files.newDirectoryStream(dir)) {
                for (Path f : ds) {
                    if (!Files.isRegularFile(f)) continue;
                    String name = f.getFileName().toString();
                    if (name.length() >= 36 && name.regionMatches(true, 0, p.src, 0, 36)) files.add(f);
                }
            }
            Collections.sort(files);
            for (Path f : files) {
                String name = f.getFileName().toString();
                String suffix = name.substring(36);
                Path dst = dir.resolve(p.dst + suffix);
                copyContents(p, f, dst);
            }
        }

        private void copyExact(Pair p, Path dir, String srcName, String dstName) throws IOException {
            if (!Files.isDirectory(dir)) return;
            Path src = dir.resolve(srcName);
            if (!Files.isRegularFile(src)) return;
            copyContents(p, src, dir.resolve(dstName));
        }

        private void copySingle(Pair p, String relSrc, String relDst) throws IOException {
            Path src = root.resolve(relSrc);
            if (!Files.isRegularFile(src)) return;
            copyContents(p, src, root.resolve(relDst));
        }

        private void copyContents(Pair p, Path src, Path dst) throws IOException {
            if (!Files.isRegularFile(src)) return;
            if (sameContent(src, dst)) return;
            migratedAny = true;
            String line = "同步 " + rel(dst) + " ← " + rel(src);
            if (dryRun) {
                log("dry-run：" + line);
                return;
            }
            if (Files.exists(dst)) backup.backup(dst);
            byte[] data = Files.readAllBytes(src);
            targetWrite(p, dst, data);
            changes++;
            log(line);
        }

        private void migrateAuraSkills(Pair p) throws IOException {
            String relSrc = "plugins/AuraSkills/userdata/" + p.src + ".yml";
            String relDst = "plugins/AuraSkills/userdata/" + p.dst + ".yml";
            Path src = root.resolve(relSrc);
            if (!Files.isRegularFile(src)) return;
            String text = Files.readString(src, StandardCharsets.UTF_8);
            String out = replaceUuidField(text, p.src, p.dst);
            Path dst = root.resolve(relDst);
            byte[] newData = out.getBytes(StandardCharsets.UTF_8);
            if (Files.isRegularFile(dst) && Arrays.equals(Files.readAllBytes(dst), newData)) return;
            migratedAny = true;
            String line = "同步 " + relDst + " ← " + relSrc + "（替换文件内 uuid）";
            if (dryRun) {
                log("dry-run：" + line);
                return;
            }
            if (Files.exists(dst)) backup.backup(dst);
            targetWrite(p, dst, newData);
            changes++;
            log(line);
        }

        private void migrateClaims(Pair p) throws IOException {
            Path dir = root.resolve("plugins/GriefPreventionData/ClaimData");
            if (!Files.isDirectory(dir)) return;
            List<Path> files = new ArrayList<>();
            try (DirectoryStream<Path> ds = Files.newDirectoryStream(dir, "*.yml")) {
                for (Path f : ds) if (Files.isRegularFile(f)) files.add(f);
            }
            Collections.sort(files);
            for (Path f : files) {
                String text = Files.readString(f, StandardCharsets.UTF_8);
                String out = replaceUuidText(text, p.src, p.dst);
                if (out.equals(text)) continue;
                migratedAny = true;
                String line = "更新领地归属 " + rel(f);
                if (dryRun) {
                    log("dry-run：" + line);
                    continue;
                }
                backup.backup(f);
                targetWrite(p, f, out.getBytes(StandardCharsets.UTF_8));
                changes++;
                log(line);
            }
        }

        private void migratePlayerBlocks(Pair p, String rel) throws IOException {
            Path f = root.resolve(rel);
            if (!Files.isRegularFile(f)) return;
            String text = Files.readString(f, StandardCharsets.UTF_8);
            String out = PlayerBlocks.renameBlock(text, p.src, p.dst);
            if (out == null || out.equals(text)) return;
            migratedAny = true;
            String line = "迁移玩家记录 " + rel + "（" + p.src + " → " + p.dst + "）";
            if (dryRun) {
                log("dry-run：" + line);
                return;
            }
            backup.backup(f);
            targetWrite(p, f, out.getBytes(StandardCharsets.UTF_8));
            changes++;
            log(line);
        }

        private void replaceTextFile(Pair p, String rel) throws IOException {
            Path f = root.resolve(rel);
            if (!Files.isRegularFile(f)) return;
            String text = Files.readString(f, StandardCharsets.UTF_8);
            String out = replaceUuidText(text, p.src, p.dst);
            if (out.equals(text)) return;
            migratedAny = true;
            String line = "替换 UUID " + rel;
            if (dryRun) {
                log("dry-run：" + line);
                return;
            }
            backup.backup(f);
            targetWrite(p, f, out.getBytes(StandardCharsets.UTF_8));
            changes++;
            log(line);
        }

        private void cleanupEssentialsCaches() {
            if (!migratedAny) return;
            for (String rel : new String[]{"plugins/Essentials/usermap.bin", "plugins/Essentials/uuids.bin"}) {
                Path f = root.resolve(rel);
                if (!Files.isRegularFile(f)) continue;
                if (dryRun) {
                    log("dry-run：将备份并删除 Essentials 缓存 " + rel);
                    continue;
                }
                try {
                    backup.backup(f);
                    Files.deleteIfExists(f);
                    changes++;
                    log("已备份并删除 Essentials 缓存 " + rel + "（让 Essentials 重建）");
                } catch (Exception e) {
                    warn("处理 Essentials 缓存 " + rel + " 失败：" + describe(e));
                }
            }
        }

        // ---------- GSit SQLite ----------
        private void migrateSqlite(List<Pair> pairs) {
            if (pairs.isEmpty()) return;
            Path db = root.resolve("plugins/GSit/data/data.db");
            if (!Files.isRegularFile(db)) return;
            if (dryRun) {
                log("dry-run：跳过 GSit 数据库迁移");
                return;
            }
            try {
                Class.forName("org.sqlite.JDBC");
            } catch (Throwable e) {
                log("跳过 GSit 数据库：没有 SQLite 驱动（不影响其他数据）");
                return;
            }
            try {
                backup.backup(db);
                try (Connection c = DriverManager.getConnection("jdbc:sqlite:" + db.toAbsolutePath())) {
                    c.setAutoCommit(false);
                    Set<String> tables = new HashSet<>();
                    try (Statement st = c.createStatement();
                         ResultSet rs = st.executeQuery("SELECT lower(name) FROM sqlite_master WHERE type='table'")) {
                        while (rs.next()) tables.add(rs.getString(1));
                    }
                    int pendingChanges = 0;
                    List<String> pendingLogs = new ArrayList<>();
                    try {
                        for (String table : Arrays.asList("gsit_sit_toggle", "gsit_player_toggle", "gsit_crawl_toggle")) {
                            if (!tables.contains(table)) continue;
                            String q = quoteSql(table);
                            for (Pair p : pairs) {
                                if (!sqliteHas(c, q, p.src)) continue;
                                int n;
                                if (sqliteHas(c, q, p.dst)) {
                                    try (PreparedStatement ps = c.prepareStatement("DELETE FROM " + q + " WHERE lower(uuid)=lower(?)")) {
                                        ps.setString(1, p.src);
                                        n = ps.executeUpdate();
                                    }
                                } else {
                                    try (PreparedStatement ps = c.prepareStatement("UPDATE " + q + " SET uuid=? WHERE lower(uuid)=lower(?)")) {
                                        ps.setString(1, p.dst);
                                        ps.setString(2, p.src);
                                        n = ps.executeUpdate();
                                    }
                                }
                                if (n > 0) {
                                    pendingChanges++;
                                    pendingLogs.add("GSit 数据库 " + table + "：" + p.name + " 迁移 " + n + " 行");
                                }
                            }
                        }
                        c.commit();
                        changes += pendingChanges;
                        if (pendingChanges > 0) migratedAny = true;
                        for (String line : pendingLogs) log(line);
                    } catch (Exception e) {
                        try { c.rollback(); } catch (Exception ignored) {}
                        throw e;
                    }
                }
            } catch (Throwable e) {
                warn("同步 GSit 数据库失败：" + describe(e));
                for (Pair p : pairs) failedNames.add(p.name);
            }
        }

        private boolean sqliteHas(Connection c, String quotedTable, String uuid) throws SQLException {
            try (PreparedStatement ps = c.prepareStatement("SELECT 1 FROM " + quotedTable + " WHERE lower(uuid)=lower(?) LIMIT 1")) {
                ps.setString(1, uuid);
                try (ResultSet rs = ps.executeQuery()) {
                    return rs.next();
                }
            }
        }

        // ---------- CoreProtect DuckDB ----------
        private void migrateDuckDb(List<Pair> pairs) {
            if (pairs.isEmpty()) return;
            Path db = root.resolve("plugins/CoreProtect/database.duckdb");
            if (!Files.isRegularFile(db)) return;
            if (dryRun) {
                log("dry-run：跳过 CoreProtect 数据库迁移");
                return;
            }
            try {
                Class.forName("org.duckdb.DuckDBDriver");
            } catch (Throwable e) {
                log("跳过 CoreProtect 数据库：没有 DuckDB 驱动（不影响其他数据）");
                return;
            }
            try {
                // 必须在打开写连接之前备份
                backup.backup(db);
                try (Connection c = DriverManager.getConnection("jdbc:duckdb:" + db.toAbsolutePath())) {
                    c.setAutoCommit(false);
                    try {
                        DuckMeta meta = DuckMeta.read(c);
                        int pendingChanges = 0;
                        for (Pair p : pairs) {
                            if (migrateDuckPair(c, meta, p)) pendingChanges++;
                        }
                        c.commit();
                        changes += pendingChanges;
                        if (pendingChanges > 0) migratedAny = true;
                    } catch (Exception e) {
                        try { c.rollback(); } catch (Exception ignored) {}
                        throw e;
                    }
                }
            } catch (Throwable e) {
                warn("同步 CoreProtect 数据库失败：" + describe(e));
                for (Pair p : pairs) failedNames.add(p.name);
            }
        }

        private boolean migrateDuckPair(Connection c, DuckMeta meta, Pair p) throws SQLException {
            boolean touched = false;
            if (meta.hasTable("co_user")) {
                List<Long> srcRows = duckUserRows(c, p.src);
                List<Long> dstRows = duckUserRows(c, p.dst);
                if (!srcRows.isEmpty()) {
                    touched = true;
                    if (!dstRows.isEmpty()) {
                        long target = dstRows.get(0);
                        for (long srow : srcRows) {
                            for (String table : meta.userRefTables) {
                                try (PreparedStatement ps = c.prepareStatement("UPDATE " + quoteSql(table) + " SET \"user\"=? WHERE \"user\"=?")) {
                                    ps.setLong(1, target);
                                    ps.setLong(2, srow);
                                    ps.executeUpdate();
                                }
                            }
                            try (PreparedStatement ps = c.prepareStatement("DELETE FROM \"co_user\" WHERE rowid=?")) {
                                ps.setLong(1, srow);
                                ps.executeUpdate();
                            }
                        }
                        log("CoreProtect 数据库：" + p.name + " 的旧记录转到已有正版用户行");
                    } else {
                        long keep = srcRows.get(0);
                        for (int i = 1; i < srcRows.size(); i++) {
                            long srow = srcRows.get(i);
                            for (String table : meta.userRefTables) {
                                try (PreparedStatement ps = c.prepareStatement("UPDATE " + quoteSql(table) + " SET \"user\"=? WHERE \"user\"=?")) {
                                    ps.setLong(1, keep);
                                    ps.setLong(2, srow);
                                    ps.executeUpdate();
                                }
                            }
                            try (PreparedStatement ps = c.prepareStatement("DELETE FROM \"co_user\" WHERE rowid=?")) {
                                ps.setLong(1, srow);
                                ps.executeUpdate();
                            }
                        }
                        String expr = meta.coUserUuidIsUuid ? "CAST(? AS UUID)" : "?";
                        try (PreparedStatement ps = c.prepareStatement("UPDATE \"co_user\" SET \"uuid\"=" + expr + " WHERE rowid=?")) {
                            ps.setString(1, p.dst);
                            ps.setLong(2, keep);
                            ps.executeUpdate();
                        }
                        log("CoreProtect 数据库：" + p.name + " 的 co_user 行改为正版 UUID");
                    }
                }
            }
            if (meta.hasTable("co_username_log") && meta.hasColumn("co_username_log", "uuid")) {
                String expr = meta.uuidIsUuid("co_username_log") ? "CAST(? AS UUID)" : "?";
                try (PreparedStatement ps = c.prepareStatement("UPDATE \"co_username_log\" SET \"uuid\"=" + expr
                        + " WHERE lower(CAST(\"uuid\" AS VARCHAR))=lower(?)")) {
                    ps.setString(1, p.dst);
                    ps.setString(2, p.src);
                    if (ps.executeUpdate() > 0) touched = true;
                }
            }
            if (meta.hasTable("co_entity_spawn") && meta.hasColumn("co_entity_spawn", "uuid")) {
                String expr = meta.uuidIsUuid("co_entity_spawn") ? "CAST(? AS UUID)" : "?";
                try (PreparedStatement ps = c.prepareStatement("UPDATE \"co_entity_spawn\" SET \"uuid\"=" + expr
                        + " WHERE lower(CAST(\"uuid\" AS VARCHAR))=lower(?)")) {
                    ps.setString(1, p.dst);
                    ps.setString(2, p.src);
                    if (ps.executeUpdate() > 0) touched = true;
                }
            }
            if (touched) log("CoreProtect 数据库：" + p.name + " 的 UUID 记录已迁移");
            return touched;
        }

        private List<Long> duckUserRows(Connection c, String uuid) throws SQLException {
            List<Long> out = new ArrayList<>();
            try (PreparedStatement ps = c.prepareStatement(
                    "SELECT rowid FROM \"co_user\" WHERE lower(CAST(\"uuid\" AS VARCHAR))=lower(?) ORDER BY rowid")) {
                ps.setString(1, uuid);
                try (ResultSet rs = ps.executeQuery()) {
                    while (rs.next()) out.add(rs.getLong(1));
                }
            }
            return out;
        }
    }

    private static final class DuckMeta {
        final Set<String> tables = new HashSet<>();
        final List<String> userRefTables = new ArrayList<>();
        final Map<String, Map<String, String>> columns = new HashMap<>();
        boolean coUserUuidIsUuid = false;

        static DuckMeta read(Connection c) throws SQLException {
            DuckMeta m = new DuckMeta();
            try (Statement st = c.createStatement();
                 ResultSet rs = st.executeQuery("SELECT table_name FROM information_schema.tables WHERE table_schema='main'")) {
                while (rs.next()) m.tables.add(rs.getString(1).toLowerCase(Locale.ROOT));
            }
            try (Statement st = c.createStatement();
                 ResultSet rs = st.executeQuery("SELECT table_name, column_name, data_type FROM information_schema.columns WHERE table_schema='main'")) {
                while (rs.next()) {
                    String t = rs.getString(1).toLowerCase(Locale.ROOT);
                    String col = rs.getString(2).toLowerCase(Locale.ROOT);
                    String type = rs.getString(3);
                    m.columns.computeIfAbsent(t, k -> new HashMap<>()).put(col, type == null ? "" : type);
                    if (col.equals("user") && !t.equals("co_user") && type != null
                            && type.toUpperCase(Locale.ROOT).contains("INT")) {
                        if (!m.userRefTables.contains(t)) m.userRefTables.add(t);
                    }
                }
            }
            Map<String, String> userCols = m.columns.get("co_user");
            if (userCols != null) {
                String t = userCols.get("uuid");
                m.coUserUuidIsUuid = t != null && t.equalsIgnoreCase("UUID");
            }
            return m;
        }

        boolean hasTable(String t) {
            return tables.contains(t.toLowerCase(Locale.ROOT));
        }

        boolean hasColumn(String t, String col) {
            Map<String, String> m = columns.get(t.toLowerCase(Locale.ROOT));
            return m != null && m.containsKey(col.toLowerCase(Locale.ROOT));
        }

        boolean uuidIsUuid(String t) {
            Map<String, String> m = columns.get(t.toLowerCase(Locale.ROOT));
            String type = m == null ? null : m.get("uuid");
            return type != null && type.equalsIgnoreCase("UUID");
        }
    }

    // =====================================================================
    // 备份 / 原子写 / 文本替换
    // =====================================================================

    private static final class Backup {
        private final Path root;
        private final boolean dryRun;
        private final String rollbackMode;
        private Path backupRoot;
        private final Set<Path> done = new HashSet<>();

        Backup(Path root, boolean dryRun, String rollbackMode) {
            this.root = root;
            this.dryRun = dryRun;
            this.rollbackMode = rollbackMode;
        }

        Path createdPath() {
            return backupRoot;
        }

        void backup(Path target) throws IOException {
            if (dryRun) return;
            if (!Files.exists(target)) return;
            Path abs = target.toAbsolutePath().normalize();
            if (done.contains(abs)) return;
            if (backupRoot == null) {
                Path base = root.resolve(".deploy/uuid-sync-backup");
                String stamp = LocalDateTime.now().format(BACKUP_TIME);
                Path candidate = base.resolve(stamp);
                int n = 2;
                while (Files.exists(candidate)) candidate = base.resolve(stamp + "-" + n++);
                Files.createDirectories(candidate);
                // 回滚用状态快照：恢复备份文件后覆盖 .deploy/uuid-sync.state，同模式重启不会再自动覆盖
                Files.writeString(candidate.resolve("uuid-sync.state.bak"),
                        stateContent(rollbackMode, Collections.emptyList()),
                        StandardCharsets.UTF_8);
                backupRoot = candidate;
            }
            Path rel = root.relativize(abs);
            Path dst = backupRoot.resolve(rel);
            Files.createDirectories(dst.getParent());
            if (Files.isDirectory(target)) copyTree(target, dst);
            else Files.copy(target, dst, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.COPY_ATTRIBUTES);
            String name = abs.getFileName().toString();
            if (Files.isRegularFile(abs) && (name.endsWith(".db") || name.endsWith(".duckdb"))) {
                for (String suffix : new String[]{"-wal", "-shm", "-journal", ".wal"}) {
                    Path side = abs.resolveSibling(name + suffix);
                    if (!Files.isRegularFile(side) || done.contains(side)) continue;
                    Path sideDst = backupRoot.resolve(root.relativize(side));
                    Files.createDirectories(sideDst.getParent());
                    Files.copy(side, sideDst, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.COPY_ATTRIBUTES);
                    done.add(side);
                }
            }
            done.add(abs);
        }
    }

    private static void copyTree(Path src, Path dst) throws IOException {
        Files.walkFileTree(src, new SimpleFileVisitor<>() {
            @Override
            public FileVisitResult preVisitDirectory(Path dir, BasicFileAttributes attrs) throws IOException {
                Files.createDirectories(dst.resolve(src.relativize(dir)));
                return FileVisitResult.CONTINUE;
            }

            @Override
            public FileVisitResult visitFile(Path file, BasicFileAttributes attrs) throws IOException {
                Files.copy(file, dst.resolve(src.relativize(file)), StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.COPY_ATTRIBUTES);
                return FileVisitResult.CONTINUE;
            }
        });
    }

    private static boolean sameContent(Path a, Path b) throws IOException {
        if (!Files.exists(b)) return false;
        if (!Files.isRegularFile(b)) return false;
        return Files.mismatch(a, b) == -1;
    }

    private static void writeAtomic(Path target, byte[] data) throws IOException {
        Path parent = target.getParent();
        if (parent != null) Files.createDirectories(parent);
        Path tmp = target.resolveSibling("." + target.getFileName() + ".uuid-sync.tmp");
        try {
            Files.write(tmp, data);
            try {
                Files.move(tmp, target, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
            } catch (AtomicMoveNotSupportedException e) {
                Files.move(tmp, target, StandardCopyOption.REPLACE_EXISTING);
            }
        } finally {
            try { Files.deleteIfExists(tmp); } catch (Exception ignored) {}
        }
        invalidateHashCache(target);
    }

    private static String replaceUuidText(String text, String from, String to) {
        Pattern p = Pattern.compile("(?i)(?<![0-9a-f-])" + Pattern.quote(from) + "(?![0-9a-f-])");
        return p.matcher(text).replaceAll(Matcher.quoteReplacement(to));
    }

    private static String replaceUuidField(String text, String from, String to) {
        boolean bom = text.startsWith("\uFEFF");
        String body = bom ? text.substring(1) : text;
        Pattern p = Pattern.compile("(?im)^(\\s*uuid\\s*:\\s*['\"]?)" + Pattern.quote(from) + "(['\"]?\\s*(?:#.*)?)$");
        String out = p.matcher(body).replaceAll("$1" + Matcher.quoteReplacement(to) + "$2");
        return bom ? "\uFEFF" + out : out;
    }

    private static String quoteSql(String ident) {
        return "\"" + ident.replace("\"", "\"\"") + "\"";
    }

    // =====================================================================
    // 世界目录 / server.properties
    // =====================================================================

    private static List<Path> worldDirs(Path root) {
        LinkedHashSet<Path> out = new LinkedHashSet<>();
        String level = readProperty(root.resolve("server.properties"), "level-name");
        if (level == null || level.isBlank()) level = "world";
        Path named = root.resolve(level).normalize();
        if (Files.isDirectory(named)) out.add(named);
        try (DirectoryStream<Path> ds = Files.newDirectoryStream(root, Files::isDirectory)) {
            for (Path p : ds) {
                if (Files.isDirectory(p.resolve("players/data")) || Files.isDirectory(p.resolve("playerdata"))) {
                    out.add(p.toAbsolutePath().normalize());
                }
            }
        } catch (Exception ignored) {
        }
        return new ArrayList<>(out);
    }

    private static String readProperty(Path file, String key) {
        if (!Files.isRegularFile(file)) return null;
        try {
            boolean first = true;
            for (String raw : Files.readAllLines(file, StandardCharsets.UTF_8)) {
                String line = raw;
                if (first && !line.isEmpty() && line.charAt(0) == '\uFEFF') line = line.substring(1);
                first = false;
                if (line.endsWith("\r")) line = line.substring(0, line.length() - 1);
                int eq = line.indexOf('=');
                if (eq <= 0) continue;
                if (line.substring(0, eq).trim().equals(key)) return line.substring(eq + 1).trim();
            }
        } catch (Exception ignored) {
        }
        return null;
    }

    // =====================================================================
    // MiniWorld players: 按 UUID 分块的 YAML（只动 players 下的直接子块，保留其他行）
    // =====================================================================

    private static final class PlayerBlock {
        final String uuid;
        final int keyIndex;
        final int end;

        PlayerBlock(String uuid, int keyIndex, int end) {
            this.uuid = uuid;
            this.keyIndex = keyIndex;
            this.end = end;
        }
    }

    private static final class PlayerBlocks {
        private static final Pattern PLAYERS_LINE = Pattern.compile("^(\\s*)players\\s*:\\s*(?:#.*)?$");
        private static final Pattern UUID_KEY = Pattern.compile("^(\\s*)(['\"]?)([0-9a-fA-F-]{32,36})\\2(\\s*:.*)$");

        static Map<String, PlayerBlock> parse(String text) {
            LinkedHashMap<String, PlayerBlock> out = new LinkedHashMap<>();
            text = stripBom(text);
            String[] lines = text.split("\n", -1);
            int playersIdx = -1;
            int playersIndent = 0;
            for (int i = 0; i < lines.length; i++) {
                String bare = stripCr(lines[i]);
                Matcher m = PLAYERS_LINE.matcher(bare);
                if (m.matches()) {
                    playersIdx = i;
                    playersIndent = indentWidth(m.group(1));
                    break;
                }
            }
            if (playersIdx < 0) return out;
            int sectionEnd = lines.length;
            for (int i = playersIdx + 1; i < lines.length; i++) {
                String bare = stripCr(lines[i]);
                String t = bare.trim();
                if (t.isEmpty() || t.startsWith("#")) continue;
                if (indentWidth(bare) <= playersIndent) {
                    sectionEnd = i;
                    break;
                }
            }
            int childIndent = Integer.MAX_VALUE;
            for (int i = playersIdx + 1; i < sectionEnd; i++) {
                String bare = stripCr(lines[i]);
                String t = bare.trim();
                if (t.isEmpty() || t.startsWith("#")) continue;
                childIndent = Math.min(childIndent, indentWidth(bare));
            }
            if (childIndent == Integer.MAX_VALUE) return out;
            List<Object[]> keys = new ArrayList<>();
            for (int i = playersIdx + 1; i < sectionEnd; i++) {
                String bare = stripCr(lines[i]);
                if (indentWidth(bare) != childIndent) continue;
                Matcher m = UUID_KEY.matcher(bare);
                if (!m.matches()) continue;
                String uuid = normalizeUuid(m.group(3));
                if (uuid != null) keys.add(new Object[]{uuid, i});
            }
            int lastContentEnd = sectionEnd;
            if (lastContentEnd == lines.length && lines.length > 0 && lines[lines.length - 1].isEmpty()) {
                lastContentEnd = lines.length - 1;
            }
            for (int k = 0; k < keys.size(); k++) {
                String uuid = (String) keys.get(k)[0];
                int start = (Integer) keys.get(k)[1];
                int end = (k + 1 < keys.size()) ? (Integer) keys.get(k + 1)[1] : lastContentEnd;
                out.putIfAbsent(uuid, new PlayerBlock(uuid, start, end));
            }
            return out;
        }

        static String renameBlock(String text, String srcUuid, String dstUuid) {
            boolean bom = text.startsWith("\uFEFF");
            String body = bom ? text.substring(1) : text;
            Map<String, PlayerBlock> blocks = parse(body);
            PlayerBlock sb = blocks.get(srcUuid);
            if (sb == null) return null;
            PlayerBlock db = blocks.get(dstUuid);
            String[] lines = body.split("\n", -1);
            List<String> out = new ArrayList<>(lines.length);
            for (int i = 0; i < lines.length; i++) {
                if (db != null && i >= db.keyIndex && i < db.end) continue;
                if (i == sb.keyIndex) {
                    String raw = lines[i];
                    String cr = "";
                    String bare = raw;
                    if (bare.endsWith("\r")) {
                        cr = "\r";
                        bare = bare.substring(0, bare.length() - 1);
                    }
                    Matcher m = UUID_KEY.matcher(bare);
                    if (m.matches()) out.add(m.group(1) + m.group(2) + dstUuid + m.group(2) + m.group(4) + cr);
                    else out.add(raw);
                } else {
                    out.add(lines[i]);
                }
            }
            String result = String.join("\n", out);
            return bom ? "\uFEFF" + result : result;
        }
    }

    private static String blockPlayerName(String text, PlayerBlock b) {
        text = stripBom(text);
        String[] lines = text.split("\n", -1);
        Pattern p = Pattern.compile("^\\s*name\\s*:\\s*(.*)$");
        for (int i = b.keyIndex + 1; i < b.end && i < lines.length; i++) {
            String bare = stripCr(lines[i]);
            Matcher m = p.matcher(bare);
            if (m.matches()) {
                String v = unquoteYaml(m.group(1));
                if (v != null && !v.isEmpty()) return v;
            }
        }
        return null;
    }

    private static String stripCr(String s) {
        return s.endsWith("\r") ? s.substring(0, s.length() - 1) : s;
    }

    private static int indentWidth(String line) {
        int n = 0;
        while (n < line.length()) {
            char c = line.charAt(n);
            if (c == ' ' || c == '\t') n++;
            else break;
        }
        return n;
    }

    // =====================================================================
    // 极简 JSON 解析（usercache / whitelist / ops；不依赖 Gson）
    // =====================================================================

    private static final class JsonParser {
        private final String s;
        private int i = 0;

        JsonParser(String text) {
            String t = text == null ? "" : text;
            if (!t.isEmpty() && t.charAt(0) == '\uFEFF') t = t.substring(1);
            this.s = t;
        }

        Object parse() {
            ws();
            Object v = value();
            ws();
            if (i != s.length()) throw err("多余内容");
            return v;
        }

        private Object value() {
            ws();
            if (i >= s.length()) throw err("意外结束");
            char c = s.charAt(i);
            return switch (c) {
                case '{' -> object();
                case '[' -> array();
                case '"' -> string();
                case 't' -> { expectWord("true"); yield Boolean.TRUE; }
                case 'f' -> { expectWord("false"); yield Boolean.FALSE; }
                case 'n' -> { expectWord("null"); yield null; }
                default -> number();
            };
        }

        private Map<String, Object> object() {
            LinkedHashMap<String, Object> m = new LinkedHashMap<>();
            i++;
            ws();
            if (peek('}')) { i++; return m; }
            while (true) {
                ws();
                if (!peek('"')) throw err("对象键必须是字符串");
                String k = string();
                ws();
                if (!peek(':')) throw err("缺少冒号");
                i++;
                m.put(k, value());
                ws();
                if (peek(',')) { i++; continue; }
                if (peek('}')) { i++; return m; }
                throw err("对象未结束");
            }
        }

        private List<Object> array() {
            List<Object> list = new ArrayList<>();
            i++;
            ws();
            if (peek(']')) { i++; return list; }
            while (true) {
                list.add(value());
                ws();
                if (peek(',')) { i++; continue; }
                if (peek(']')) { i++; return list; }
                throw err("数组未结束");
            }
        }

        private String string() {
            if (!peek('"')) throw err("缺少字符串引号");
            i++;
            StringBuilder sb = new StringBuilder();
            while (i < s.length()) {
                char c = s.charAt(i++);
                if (c == '"') return sb.toString();
                if (c == '\\') {
                    if (i >= s.length()) throw err("转义不完整");
                    char e = s.charAt(i++);
                    switch (e) {
                        case '"', '\\', '/' -> sb.append(e);
                        case 'b' -> sb.append('\b');
                        case 'f' -> sb.append('\f');
                        case 'n' -> sb.append('\n');
                        case 'r' -> sb.append('\r');
                        case 't' -> sb.append('\t');
                        case 'u' -> {
                            if (i + 4 > s.length()) throw err("unicode 转义不完整");
                            int cp = Integer.parseInt(s.substring(i, i + 4), 16);
                            i += 4;
                            sb.append((char) cp);
                        }
                        default -> throw err("未知转义");
                    }
                } else {
                    sb.append(c);
                }
            }
            throw err("字符串未结束");
        }

        private Object number() {
            int start = i;
            while (i < s.length()) {
                char c = s.charAt(i);
                if ((c >= '0' && c <= '9') || c == '-' || c == '+' || c == '.' || c == 'e' || c == 'E') i++;
                else break;
            }
            if (i == start) throw err("无法识别的值");
            return s.substring(start, i);
        }

        private void expectWord(String w) {
            if (!s.startsWith(w, i)) throw err("预期的值不对");
            i += w.length();
        }

        private boolean peek(char c) {
            return i < s.length() && s.charAt(i) == c;
        }

        private void ws() {
            while (i < s.length()) {
                char c = s.charAt(i);
                if (c == ' ' || c == '\t' || c == '\r' || c == '\n') i++;
                else break;
            }
        }

        private IllegalArgumentException err(String msg) {
            return new IllegalArgumentException(msg + "（位置 " + i + "）");
        }
    }

    // =====================================================================
    // 日志
    // =====================================================================

    private static void log(String s) {
        System.out.println(TAG + " " + s);
    }

    private static void warn(String s) {
        System.out.println(TAG + " [警告] " + s);
    }

    private static String describe(Throwable t) {
        if (t == null) return "未知错误";
        String msg = t.getMessage();
        return t.getClass().getSimpleName() + (msg == null || msg.isBlank() ? "" : "：" + msg);
    }
}
