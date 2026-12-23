// 自动测试总控：编译插件 → 起本地网页（wrangler dev）→ 搭测试服（deploy.sh）→ 跑剧本 → 查日志 → 写报告
// 入口是 scripts/test/run.sh（会先装好 JDK、Gradle、Node 依赖），也可以 node tests/harness/main.mjs [quick|full|list] [剧本名…]
import fs from "node:fs";
import path from "node:path";
import { fileURLToPath, pathToFileURL } from "node:url";
import { run, sleep, rmrf, readText, plain } from "./util.mjs";
import { LocalWorker } from "./worker.mjs";
import { TestServer, AttachedServer } from "./server.mjs";
import { Bot } from "./bot.mjs";
import { GameClient } from "./client.mjs";
import { loadIgnore, findProblems } from "./logcheck.mjs";
import { writeReport, actionsSummary } from "./report.mjs";
import { resetWorld } from "../scenarios/_lib.mjs";
import { parseShard, selectScenarios } from "./selection.mjs";

const ROOT = path.resolve(path.dirname(fileURLToPath(import.meta.url)), "..", "..");
const args = process.argv.slice(2);
let mode = "quick";
if (["quick", "full", "list", "serve"].includes(args[0])) mode = args.shift();
const filters = args;
let shard = null;
try {
  shard = parseShard(process.env.MWT_SHARD);
} catch (e) {
  console.error(`[测试] ${e.message}`);
  process.exit(2);
}

const ctx = {
  shard,
  root: ROOT,
  mode,
  cache: process.env.MWT_CACHE || path.join(process.env.HOME || "/tmp", ".cache", "mws-test"),
  work: process.env.MWT_WORK || "/tmp/mws-test",
  reportDir: path.join(ROOT, "test-report"),
  port: Number(process.env.MWT_PORT || 25565),
  heap: Number(process.env.MWT_HEAP || 1536),
  botNames: ["Hachimew", "TestPlayer", "Stranger"],
  warnings: [],
  say: (s) => console.log(`[测试] ${s}`),
  warn: (s) => { ctx.warnings.push(s); console.log(`[测试] ⚠️ ${s}`); },
  trace: () => {},
};
if (mode === "serve") ctx.reportDir = path.join(ROOT, "test-report-serve"); // 别和接上来跑剧本的报告混在一起
ctx.logDir = path.join(ctx.reportDir, "logs");
const ATTACH = process.env.MWT_ATTACH === "1" && mode !== "serve";
// 顶层异常时清理已启动的服务（正常结束由 finish() 清理）
const cleanupHooks = { worker: null, server: null };

// ---------- 剧本 ----------
async function loadScenarios() {
  const dir = path.join(ROOT, "tests", "scenarios");
  const files = fs.readdirSync(dir).filter((f) => /^\d\d.*\.mjs$/.test(f)).sort();
  const list = [];
  for (const f of files) {
    const m = (await import(pathToFileURL(path.join(dir, f)).href)).default;
    list.push({ id: f.replace(/\.mjs$/, ""), modes: ["quick", "full"], needs: ["server"], timeout: 180000, ...m });
  }
  return list;
}

function pick(list) {
  return selectScenarios(list, { mode, filters, shard });
}

// ---------- 一个剧本的上下文 ----------
class Failure extends Error {}

function makeT(sc, env) {
  const logFile = path.join(ctx.logDir, "scenarios", sc.id + ".log");
  fs.mkdirSync(path.dirname(logFile), { recursive: true });
  const out = fs.createWriteStream(logFile);
  const t0 = Date.now();
  const res = { id: sc.id, title: sc.title, status: "pass", steps: [], notes: [], shots: [], ms: 0 };
  const bots = [];
  const clients = [];
  const cleanups = [];
  const t = {
    ...env,
    res,
    say: ctx.say,
    trace: (s) => out.write(`${((Date.now() - t0) / 1000).toFixed(1).padStart(6)}  ${s}\n`),
    step(s) { res.steps.push(s); t.trace("▶ " + s); ctx.say(`  ${sc.id} · ${s}`); },
    note(s) { res.notes.push(s); t.trace("📝 " + s); },
    check(cond, msg) { if (!cond) throw new Failure(msg); t.trace("✔ " + msg); },
    eq(a, b, msg) { if (a !== b) throw new Failure(`${msg}：期望 ${JSON.stringify(b)}，实际 ${JSON.stringify(a)}`); t.trace(`✔ ${msg}（${JSON.stringify(a)}）`); },
    skip(reason) { const e = new Failure(reason); e.skip = true; throw e; },
    sleep,
    /** 截图保存路径（并登记到报告的截图清单里）。expect = 人/Agent 看图时应该看到什么 */
    screen(name, expect, check) {
      const file = `screens/${sc.id.slice(0, 2)}-${name}.png`;
      res.shots.push({ name, file, expect, check });
      return path.join(ctx.reportDir, file);
    },
    /** 机器人进服（剧本结束自动下线） */
    async bot(name, opts = {}) {
      const b = new Bot({ ...ctx, trace: t.trace }, name);
      bots.push(b);
      await b.join(opts);
      return b;
    },
    /** 应该被挡在门外的人：返回被踢原因 */
    async kicked(name) {
      const b = new Bot({ ...ctx, trace: t.trace }, name);
      bots.push(b);
      return b.join({ expectKick: true });
    },
    /** 真客户端进服（full 模式）：等它进服、资源包装好再返回；t.client 就是它 */
    async startClient(name) {
      const c = new GameClient({ ...ctx, trace: t.trace }, name);
      clients.push(c);
      t.client = c;
      const sm = env.server.mark();
      ctx.say(`  启动官方客户端 ${c.version}（Xvfb + 软件渲染，第一次要下载约 150 MB）`);
      await c.start(ctx.port);
      await env.server.waitLog(new RegExp(`${name}\\[[^\\]]*\\] logged in|${name} joined the game`), 240000, sm).catch((e) => {
        throw new Error("客户端没进服：" + e.message + "\n客户端日志最后几行：\n" + c.lines.slice(-25).join("\n"));
      });
      // 等资源包下载并开始加载（客户端日志里出现带 server/ 的重载行），再等加载画面消失
      await c.waitLog(/Reloading ResourceManager:.*server\//, 180000).catch((e) => ctx.warn("没等到客户端加载服务器资源包的日志：" + e.message.split("\n")[0]));
      await sleep(3000);
      const s = await c.waitReady();
      t.trace(`客户端画面就绪（等了 ${s.toFixed(0)} 秒）`);
      await c.focus();
      await sleep(3000);
      return c;
    },
    /** 注册清理动作（t.cleanup(fn)）：剧本中途失败也会在机器人下线前依次执行；不带参数则执行全部清理 */
    async cleanup(fn) {
      if (typeof fn === "function") {
        cleanups.push(fn);
        return;
      }
      for (const f of cleanups.splice(0).reverse()) {
        try { await f(); } catch (e) { ctx.warn(`清理失败：${e.message || e}`); }
      }
      for (const b of bots) await b.quit().catch(() => {});
      for (const c of clients) await c.stop().catch(() => {});
      out.end();
    },
  };
  ctx.trace = t.trace;
  return t;
}

// ---------- 主流程 ----------
async function main() {
  const all = await loadScenarios();
  if (mode === "list") {
    for (const s of all) console.log(`${s.id}  ${s.title}  [${s.modes.join("/")}]`);
    return 0;
  }
  const scenarios = mode === "serve" ? [] : pick(all);
  if (!scenarios.length && mode !== "serve") {
    if (shard) { ctx.say(`分片 ${shard.index}/${shard.total} 在这个模式下没有匹配的剧本，跳过`); return 0; }
    ctx.say("没有匹配的剧本（sh scripts/test/run.sh list 看全部）"); return 2;
  }

  // 同一台机器上同时只能跑一个（端口、临时目录会打架）
  const pidFile = path.join(path.dirname(ctx.work), path.basename(ctx.work) + ".pid");
  const other = Number(readText(pidFile).trim());
  if (other && other !== process.pid && !ATTACH) {
    try { process.kill(other, 0); ctx.say(`另一个测试（进程 ${other}）还在跑，等它结束或 kill 掉再来`); return 2; } catch {}
  }
  if (!ATTACH) {
    fs.writeFileSync(pidFile, String(process.pid));
    process.on("exit", () => { if (readText(pidFile).trim() === String(process.pid)) rmrf(pidFile); });
  }
  rmrf(ctx.reportDir);
  fs.mkdirSync(path.join(ctx.logDir, "scenarios"), { recursive: true });
  fs.mkdirSync(path.join(ctx.reportDir, "screens"), { recursive: true });
  fs.mkdirSync(ctx.cache, { recursive: true });
  if (!ATTACH) {
    rmrf(ctx.work);
    fs.mkdirSync(ctx.work, { recursive: true });
  }
  const started = new Date();
  const commit = (await run("git", ["rev-parse", "--short", "HEAD"], { cwd: ROOT })).out.trim() || "未知";
  const dirty = (await run("git", ["status", "--porcelain"], { cwd: ROOT })).out.trim() ? "（有未提交改动）" : "";
  ctx.say(`模式 ${mode}${shard ? `（分片 ${shard.index}/${shard.total}）` : ""}，${scenarios.length} 个剧本，提交 ${commit}${dirty}`);

  const results = [];
  const envFail = (id, title, err) => results.push({ id, title, status: "fail", error: String(err?.stack || err), steps: [], notes: [], shots: [], ms: 0 });
  let worker, server;
  const finish = async (code) => {
    if (server) await server.stop().catch(() => {});
    if (worker) await worker.stop().catch(() => {});
    const extra = {
      commit: commit + dirty, started: started.toLocaleString("zh-CN", { timeZone: "Asia/Shanghai" }) + "（北京时间）",
      duration: ((Date.now() - started) / 60000).toFixed(1) + " 分钟",
      env: `${process.platform}/${process.arch}，Node ${process.version}，机器人协议 ${process.env.BOT_VERSION || "26.1"}${shard ? `，分片 ${shard.index}/${shard.total}` : ""}`,
      warnings: ctx.warnings, shots: results.reduce((n, r) => n + (r.shots?.length || 0), 0),
    };
    const s = writeReport(ctx, results, extra);
    actionsSummary(ctx, results, extra);
    if (process.env.MWT_KEEP !== "1" && !ATTACH) rmrf(ctx.work);
    ctx.say(`完成：通过 ${s.pass} · 失败 ${s.fail} · 跳过 ${s.skip}（${extra.duration}）。报告：test-report/report.md`);
    return code ?? (s.fail ? 1 : 0);
  };

  if (ATTACH) {
    // 接到 run.sh serve 开着的环境：不编译、不开服
    worker = new LocalWorker({ root: ROOT, work: ctx.work, cache: ctx.cache, port: Number(process.env.MWT_WEB_PORT || 8787), logDir: ctx.logDir });
    worker.key = (readText(path.join(ctx.work, "server", "plugins/MiniWorld/config.yml")).match(/^key:\s*'?([0-9a-f]{64})'?/m) || [])[1];
    worker.stop = async () => {};
    server = new AttachedServer(ctx, path.join(ROOT, "test-report-serve", "logs", "server.log"));
    cleanupHooks.worker = worker;
    cleanupHooks.server = server;
    if (!worker.key || !server.running) { ctx.say("没找到开着的测试环境（先另开一个终端跑 sh scripts/test/run.sh serve）"); return 2; }
    ctx.say("已接到开着的测试环境（MWT_ATTACH=1）");
    return runScenarios(scenarios, { ctx, worker, server }, results, finish);
  }
  // 1. 编译插件
  ctx.say("编译 custom/jianghu");
  const g = await run(process.env.GRADLE || "gradle", ["--no-daemon", "-q", "build", "-x", "test"], { cwd: path.join(ROOT, "custom", "jianghu"), logFile: path.join(ctx.logDir, "gradle.log"), timeout: 15 * 60000 });
  const jar = path.join(ROOT, "custom", "jianghu", "build", "libs", "jianghu.jar");
  if (g.code !== 0 || !fs.existsSync(jar)) {
    envFail("00-compile", "编译插件", "gradle build 失败：\n" + g.out.slice(-4000));
    return finish(1);
  }
  ctx.pluginJar = path.join(ctx.work, "jianghu.jar");
  fs.copyFileSync(jar, ctx.pluginJar);

  // 1b. 编译只给测试服用的测试辅助插件（不进正式服，见 tests/uitest）
  ctx.say("编译 tests/uitest");
  const u = await run(process.env.GRADLE || "gradle", ["--no-daemon", "-q", "build", "-x", "test"], { cwd: path.join(ROOT, "tests", "uitest"), logFile: path.join(ctx.logDir, "gradle-uitest.log"), timeout: 15 * 60000 });
  const ujar = path.join(ROOT, "tests", "uitest", "build", "libs", "uitest.jar");
  if (u.code !== 0 || !fs.existsSync(ujar)) {
    envFail("00-compile", "编译 tests/uitest", "gradle build 失败：\n" + u.out.slice(-4000));
    return finish(1);
  }
  ctx.uitestJar = path.join(ctx.work, "uitest.jar");
  fs.copyFileSync(ujar, ctx.uitestJar);
  results.push({ id: "00-compile", title: "编译插件", status: "pass", steps: [], notes: [], shots: [], ms: 0 });

  const needServer = mode === "serve" || scenarios.some((s) => s.needs.includes("server"));
  const env = { ctx };
  // 2. 本地网页
  try {
    worker = new LocalWorker({ root: ROOT, work: ctx.work, cache: ctx.cache, port: Number(process.env.MWT_WEB_PORT || 8787), logDir: ctx.logDir });
    cleanupHooks.worker = worker;
    ctx.say("构建并启动本地网页（wrangler dev，JH_TEST=1）");
    await worker.build();
    await worker.start();
    env.worker = worker;
  } catch (e) {
    envFail("00-env", "测试环境：本地网页", e);
    return finish(2);
  }
  // 3. 测试服
  if (needServer) {
    try {
      server = new TestServer(ctx);
      cleanupHooks.server = server;
      await server.prepareRun(worker.url);
      ctx.say("开测试服");
      await server.start({ heap: ctx.heap });
      env.server = server;
      // 插件向本地网页注册
      for (let i = 0; i < 60; i++) {
        const key = (readText(server.file("plugins/MiniWorld/config.yml")).match(/^key:\s*'?([0-9a-f]{64})'?/m) || [])[1];
        const st = await worker.get("/api/status");
        if (key && st.registered) { worker.key = key; break; }
        await sleep(1000);
      }
      if (!worker.key) throw new Error("插件 60 秒内没有向本地网页注册（看 server.log 里 [MiniWorld] 的行）");
      // 固定在白天、晴天，剧本自己需要夜晚时再改
      await server.cmd("minecraft:gamerule advance_time false"); // 26.x 的规则名（旧名 doDaylightCycle）
      await server.cmd("minecraft:gamerule advance_weather false");
      await server.cmd("minecraft:time set 1000");
      await server.cmd("minecraft:weather clear");
    } catch (e) {
      envFail("00-env", "测试环境：测试服", e);
      return finish(2);
    }
  }
  if (mode === "serve") {
    // 排查用：只把环境搭起来，不跑剧本。服务器控制台命令写进 <MWT_WORK>/console.txt（一行一条）
    const cf = path.join(ctx.work, "console.txt");
    fs.writeFileSync(cf, "");
    ctx.say(`环境已就绪：游戏 127.0.0.1:${ctx.port}，网页 ${worker.url}，服务器密钥 ${worker.key.slice(0, 6)}…（在 ${server.file("plugins/MiniWorld/config.yml")}）`);
    ctx.say(`控制台：echo "命令" >> ${cf}；日志：test-report-serve/logs/server.log；另开终端 MWT_ATTACH=1 sh scripts/test/run.sh quick <剧本> 直接在这个环境上跑剧本；Ctrl+C 结束`);
    let pos = 0;
    let stop = false;
    process.on("SIGINT", () => { stop = true; });
    process.on("SIGTERM", () => { stop = true; });
    while (!stop && server.running) {
      const txt = readText(cf);
      if (txt.length > pos) { for (const l of txt.slice(pos).split("\n")) if (l.trim()) server.console(l.trim()); pos = txt.length; }
      await sleep(500);
    }
    return finish(0);
  }
  return runScenarios(scenarios, env, results, finish);
}

async function runScenarios(scenarios, env, results, finish) {
  const server = env.server;
  const ignore = loadIgnore(path.join(ROOT, "tests", "log-ignore.txt"));
  // 启动日志检查
  if (server) {
    const probs = findProblems(server.linesSince(0), ignore);
    const r = { id: "00-startup", title: "开服日志无报错", status: probs.length ? "fail" : "pass", steps: [], notes: [], shots: [], ms: 0, problems: probs };
    if (probs.length) r.error = `开服日志里有 ${probs.length} 处报错/异常（不在忽略清单里）。第一处：\n${probs[0].text}\n${probs[0].detail.slice(0, 8).join("\n")}`;
    results.push(r);
  }

  // 4. 剧本
  for (const sc of scenarios) {
    ctx.say(`▶ ${sc.id} ${sc.title}`);
    await resetWorld(env); // 先把上一个剧本留下的全局状态清掉，再开始
    const t = makeT(sc, env);
    const mark = server ? server.mark() : 0;
    const t0 = Date.now();
    try {
      if (sc.needs.includes("server") && !(server && server.running)) throw new Failure("测试服没在运行（前面的剧本把它弄崩了？）");
      await Promise.race([sc.run(t), sleep(sc.timeout).then(() => { throw new Failure(`剧本超时（${sc.timeout / 1000} 秒）`); })]);
    } catch (e) {
      if (e.skip) { t.res.status = "skip"; t.res.reason = e.message; }
      else { t.res.status = "fail"; t.res.error = e instanceof Failure ? e.message : String(e?.stack || e); }
      t.trace((e.skip ? "跳过：" : "失败：") + (t.res.reason || t.res.error));
    }
    await t.cleanup();
    if (sc.after) await sc.after(t).catch(() => {});
    t.res.ms = Date.now() - t0;
    if (server) {
      await sleep(500);
      const probs = findProblems(server.lines.map((l) => l.text), ignore, mark, server.lines.length);
      t.res.problems = probs;
      if (probs.length && t.res.status !== "fail" && !sc.allowErrors) {
        t.res.status = "fail";
        t.res.error = `剧本本身通过了，但这段时间服务器日志里有 ${probs.length} 处报错/异常。第一处：\n${probs[0].text}\n${probs[0].detail.slice(0, 10).join("\n")}\n（确认无害就加进 tests/log-ignore.txt 并写原因）`;
      }
      if (t.res.status === "fail") t.res.logTail = server.lines.slice(Math.max(mark, server.lines.length - 25)).map((l) => l.text);
    }
    ctx.say(`  ${t.res.status === "pass" ? "✅" : t.res.status === "skip" ? "⏭️" : "❌"} ${sc.id}${t.res.status === "fail" ? "：" + t.res.error.split("\n")[0] : t.res.status === "skip" ? "：" + t.res.reason : ""}`);
    results.push(t.res);
  }
  return finish();
}

main().then((code) => process.exit(code)).catch(async (e) => {
  console.error("[测试] 测试框架自己出错了：", e);
  try { if (cleanupHooks.server) await cleanupHooks.server.stop(); } catch {}
  try { if (cleanupHooks.worker) await cleanupHooks.worker.stop(); } catch {}
  try { if (process.env.MWT_KEEP !== "1" && !ATTACH) rmrf(ctx.work); } catch {}
  process.exit(2);
});
