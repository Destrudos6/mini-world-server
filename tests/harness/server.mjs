// 测试服：用仓库的 deploy.sh（和正式服一样的部署流程）在临时目录搭 Paper 26.3 + plugins.lock 里的全部插件，
// 换上本地刚编译的 jianghu.jar，加上只给测试用的 ViaVersion/ViaBackwards（让机器人用旧一点的协议进服）。
//
// 为了快：第一次会建一个「底包」（插件、Paper 依赖、首次开服生成的插件配置、固定种子的世界）放在缓存里，
// plugins.lock / server.conf / properties.txt / 测试插件清单不变就复用。每次测试都从底包复制一份全新的。
import fs from "node:fs";
import path from "node:path";
import { spawn } from "node:child_process";
import { run, sleep, download, getJson, plain, rmrf, copyDir, hashFiles, readText } from "./util.mjs";

const BASE_VERSION = "5"; // 底包的做法变了就改这个数字，强制重建

export class TestServer {
  constructor(ctx) {
    this.ctx = ctx;
    this.root = ctx.root;
    this.cache = ctx.cache;
    this.dir = path.join(ctx.work, "server");
    this.port = ctx.port;
    this.logFile = path.join(ctx.logDir, "server.log");
    this.lines = []; // {t, text}
    this.waiters = [];
    this.java = path.join(process.env.JAVA_HOME || "", "bin", "java");
    if (!fs.existsSync(this.java)) this.java = "java";
  }

  log(s) { this.ctx.say(s); }

  // ---------- 部署用的仓库副本（.deploy/src） ----------
  /** 和 start.sh 解压出来的一样：仓库文件 + 测试用的白名单名字 */
  makeSrc(dst) {
    rmrf(dst);
    fs.mkdirSync(dst, { recursive: true });
    for (const f of ["deploy.sh", "server.conf", "plugins.lock", "plugins.txt", "patches.txt", "properties.txt", "admins.txt", "whitelist.txt", "ranks.txt", "ranks.json", "shop.txt", ".version"]) {
      const s = path.join(this.root, f);
      if (fs.existsSync(s)) fs.copyFileSync(s, path.join(dst, f));
    }
    for (const d of ["server", "server-init"]) if (fs.existsSync(path.join(this.root, d))) copyDir(path.join(this.root, d), path.join(dst, d));
    // 测试服必须是离线模式（机器人是离线账号）；仓库 properties.txt 是正式服用的正版验证（online-mode=true）。
    // 只改这次部署用的副本，不动仓库文件。
    const props = path.join(dst, "properties.txt");
    if (fs.existsSync(props)) {
      const txt = readText(props);
      fs.writeFileSync(props, /^online-mode=.*$/m.test(txt) ? txt.replace(/^online-mode=.*$/m, "online-mode=false") : txt + (txt.endsWith("\n") ? "" : "\n") + "online-mode=false\n");
    }
    // 测试机器人的名字加进白名单（Hachimew 已经在 admins.txt 里）；Stranger 故意不加，用来测白名单
    fs.appendFileSync(path.join(dst, "whitelist.txt"), "\n" + this.ctx.botNames.filter((n) => n !== "Stranger").join("\n") + "\n");
  }

  fakeJava() {
    // deploy.sh 最后会 exec java 开服；这里只想让它装东西，开服由测试自己来（好接控制台）
    const f = path.join(this.ctx.work, "fake-java.sh");
    fs.writeFileSync(f, `#!/bin/sh\ncase "$*" in *-version*|*site.zefx.jianghu.UuidSync*) exec "${this.java}" "$@" ;; esac\necho "[测试] deploy.sh 想开服，这里跳过（由测试框架开服）"\nexit 0\n`);
    fs.chmodSync(f, 0o755);
    return f;
  }

  async deploy(dir) {
    const src = path.join(dir, ".deploy", "src");
    this.makeSrc(src);
    const r = await run("sh", [path.join(src, "deploy.sh"), src], {
      cwd: dir, env: { JAVA: this.fakeJava(), SERVER_MEMORY: "4096" }, logFile: path.join(this.ctx.logDir, "deploy.log"), timeout: 15 * 60000,
    });
    if (r.code !== 0) throw new Error("deploy.sh 失败：\n" + r.out.slice(-3000));
    const failed = r.out.split("\n").filter((l) => /下载失败|校验失败/.test(l));
    if (failed.length) this.ctx.warn("deploy.sh 有插件没装上：\n" + failed.join("\n"));
    return r.out;
  }

  /** 只给测试服装的插件（tests/test-plugins.txt，Modrinth slug） */
  async testPlugins(dir) {
    const mc = (readText(path.join(this.root, "server.conf")).match(/^MC_VERSION=(\S+)/m) || [])[1] || "26.3";
    const list = readText(path.join(this.root, "tests", "test-plugins.txt")).split("\n").map((l) => l.replace(/#.*/, "").trim()).filter(Boolean);
    for (const slug of list) {
      const cached = path.join(this.cache, "test-plugins", `${slug}-${mc}.jar`);
      if (!fs.existsSync(cached)) {
        const vs = await getJson(`https://api.modrinth.com/v2/project/${slug}/version?loaders=%5B%22paper%22%5D&game_versions=%5B%22${mc}%22%5D`);
        const v = vs.find((x) => x.version_type === "release") || vs[0];
        if (!v) throw new Error(`测试插件 ${slug} 没有支持 ${mc} 的版本`);
        const file = v.files.find((f) => f.primary) || v.files[0];
        await download(file.url, cached);
        this.log(`测试插件 ${slug} ${v.version_number}`);
      }
      fs.copyFileSync(cached, path.join(dir, "plugins", `${slug}.jar`));
    }
  }

  writeProps(dir) {
    // 第一次开服前先写好（正式服第一次开服 Paper 才生成这个文件，properties.txt 第二次才生效；测试直接一步到位）
    const props = [
      `server-port=${this.port}`, "server-ip=127.0.0.1", "online-mode=false", "white-list=true", "enforce-whitelist=true",
      "view-distance=4", "simulation-distance=4", "spawn-protection=16", "max-players=10", "sync-chunk-writes=false",
    ];
    const f = path.join(dir, "server.properties");
    let cur = readText(f);
    for (const l of props) {
      const k = l.split("=")[0];
      const re = new RegExp("^" + k.replace(/[.-]/g, "\\$&") + "=.*$", "m");
      cur = re.test(cur) ? cur.replace(re, l) : cur + (cur && !cur.endsWith("\n") ? "\n" : "") + l + "\n";
    }
    fs.writeFileSync(f, cur);
  }

  /** JiangHu 配置：网页地址指向本地，密钥清空（重新向本地网页注册）；加测试需要的少量改动 */
  writeJiangHuConfig(dir, api) {
    const f = path.join(dir, "plugins", "MiniWorld", "config.yml");
    fs.mkdirSync(path.dirname(f), { recursive: true });
    let y = readText(f);
    const set = (k, v) => {
      const re = new RegExp("^" + k + ":.*$", "m");
      y = re.test(y) ? y.replace(re, `${k}: ${v}`) : y + `${k}: ${v}\n`;
    };
    set("api", api);
    set("key", "''");
    fs.writeFileSync(f, y);
  }

  /** tests/server-overrides.txt：只对测试服生效的配置改动（和 patches.txt 同格式），没对上的行要报出来 */
  applyOverrides(dir) {
    const lines = readText(path.join(this.root, "tests", "server-overrides.txt")).split("\n");
    for (const raw of lines) {
      const line = raw.replace(/\r$/, "");
      if (!line.trim() || line.trim().startsWith("#")) continue;
      const [file, from, to] = line.split("|");
      const f = path.join(dir, file);
      const cur = readText(f, null);
      if (cur === null) { this.ctx.warn(`测试配置改动没生效：没有文件 ${file}`); continue; }
      const arr = cur.split("\n");
      const i = arr.findIndex((l) => l.replace(/\r$/, "") === from); // 有的插件配置是 CRLF 换行
      if (i < 0) {
        if (!arr.some((l) => l.replace(/\r$/, "") === to)) this.ctx.warn(`测试配置改动没生效：${file} 里找不到整行「${from}」（插件升级改了写法？）`);
        continue;
      }
      arr[i] = to + (arr[i].endsWith("\r") ? "\r" : "");
      fs.writeFileSync(f, arr.join("\n"));
    }
  }

  baseKey() {
    const files = ["plugins.lock", "server.conf", "properties.txt", "tests/test-plugins.txt"].map((f) => path.join(this.root, f));
    return hashFiles(files, BASE_VERSION + process.arch);
  }

  async prepareBase() {
    const key = this.baseKey();
    const base = path.join(this.cache, "base-" + key);
    if (fs.existsSync(path.join(base, "READY"))) {
      this.log(`复用底包 ${path.basename(base)}`);
      return base;
    }
    // 旧底包删掉，省空间
    for (const d of fs.readdirSync(this.cache)) if (d.startsWith("base-")) rmrf(path.join(this.cache, d));
    this.log("第一次建底包：下载 Paper 和全部插件、首次开服生成配置和世界（几分钟）");
    const tmp = base + ".tmp";
    rmrf(tmp);
    fs.mkdirSync(path.join(tmp, "plugins"), { recursive: true });
    this.writeProps(tmp);
    this.writeJiangHuConfig(tmp, "http://127.0.0.1:9"); // 建底包时网页不可达：不会去连正式网页
    await this.deploy(tmp);
    await this.testPlugins(tmp);
    for (const [src, name] of [[this.ctx.pluginJar, "jianghu.jar"], [this.ctx.uitestJar, "uitest.jar"]])
      if (src) fs.copyFileSync(src, path.join(tmp, "plugins", name));
    this.dir = tmp;
    await this.start({ heap: this.ctx.heap, firstBoot: true });
    // 等 BetterModel / MCGUI 等插件把运行库下完、资源包生成完
    await sleep(25000);
    await this.stop();
    for (const d of ["logs", "crash-reports"]) rmrf(path.join(tmp, d));
    for (const f of ["usercache.json", "plugins/MiniWorld/pack.zip"]) rmrf(path.join(tmp, f));
    fs.writeFileSync(path.join(tmp, "READY"), new Date().toISOString());
    fs.renameSync(tmp, base);
    this.lines = [];
    return base;
  }

  async prepareRun(apiUrl) {
    const base = await this.prepareBase();
    this.dir = path.join(this.ctx.work, "server");
    rmrf(this.dir);
    copyDir(base, this.dir, (rel) => rel !== "READY");
    this.writeProps(this.dir);
    await this.deploy(this.dir); // 先部署（会同步配置并把旧 plugins/JiangHu 迁到 plugins/MiniWorld），再写测试配置
    this.writeJiangHuConfig(this.dir, apiUrl);
    this.applyOverrides(this.dir);
    await this.testPlugins(this.dir);
    for (const [src, name] of [[this.ctx.pluginJar, "jianghu.jar"], [this.ctx.uitestJar, "uitest.jar"]])
      if (src) fs.copyFileSync(src, path.join(this.dir, "plugins", name));
  }

  // ---------- 开服 / 关服 / 控制台 ----------
  async start({ heap = 1536, firstBoot = false } = {}) {
    const parkourTimeout = process.env.MWT_PARKOUR_TIMEOUT_MS || "3000"; // 测试里缩短链接下载读超时（生产默认 30 秒）
    const args = [`-Xms512M`, `-Xmx${heap}M`, "-XX:+UseG1GC", "-Dfile.encoding=UTF-8", "-Dterminal.jline=false", "-Dterminal.ansi=false",
      `-Dminiworld.parkour.downloadTimeoutMs=${parkourTimeout}`, "-jar", "paper.jar", "--nogui"];
    this.lines = [];
    this.startIndex = 0;
    const log = fs.createWriteStream(this.logFile, { flags: "a" });
    log.write(`\n===== ${firstBoot ? "建底包首次开服" : "测试开服"} ${new Date().toISOString()} =====\n`);
    this.proc = spawn(this.java, args, { cwd: this.dir, stdio: ["pipe", "pipe", "pipe"] });
    this.proc.stdin.on("error", () => {}); // 子进程已退出时写 stdin 会触发 EPIPE，别让测试框架崩溃
    let buf = "";
    const onData = (d) => {
      buf += d.toString();
      let i;
      while ((i = buf.indexOf("\n")) >= 0) {
        const text = plain(buf.slice(0, i)).replace(/\r$/, "");
        buf = buf.slice(i + 1);
        const line = { t: Date.now(), text };
        this.lines.push(line);
        log.write(text + "\n");
        for (const w of [...this.waiters]) if (w.re.test(text)) { this.waiters.splice(this.waiters.indexOf(w), 1); w.resolve(text); }
      }
    };
    this.proc.stdout.on("data", onData);
    this.proc.stderr.on("data", onData);
    this.exited = new Promise((r) => this.proc.on("close", r));
    const t0 = Date.now();
    const done = await Promise.race([
      this.waitLog(/Done \([\d.,]+s\)! For help/, 10 * 60000, 0).then(() => true).catch(() => false),
      this.exited.then(() => false),
    ]);
    if (!done) throw new Error("测试服没能开起来（看 logs/server.log 末尾）：\n" + this.tail(40));
    this.log(`测试服已开（${((Date.now() - t0) / 1000).toFixed(0)} 秒）`);
  }

  async stop() {
    if (!this.running) return;
    this.console("stop");
    const ok = await Promise.race([this.exited.then(() => true), sleep(60000).then(() => false)]);
    if (!ok) this.proc.kill("SIGKILL");
  }

  get running() { return !!(this.proc && this.proc.exitCode === null && this.proc.signalCode === null); }

  console(cmd) {
    if (!this.running) throw new Error("测试服没在运行，不能执行：" + cmd);
    this.proc.stdin.write(cmd + "\n");
  }

  mark() { return this.lines.length; }

  /** 等日志里出现某一行（只看 since 之后的） */
  waitLog(re, timeout = 15000, since = this.lines.length) {
    for (let i = since; i < this.lines.length; i++) if (re.test(this.lines[i].text)) return Promise.resolve(this.lines[i].text);
    return new Promise((resolve, reject) => {
      const w = { re, resolve };
      this.waiters.push(w);
      setTimeout(() => {
        const k = this.waiters.indexOf(w);
        if (k >= 0) { this.waiters.splice(k, 1); reject(new Error(`等了 ${timeout / 1000} 秒，日志里没出现 ${re}`)); }
      }, timeout);
    });
  }

  /** 执行控制台命令并等它的输出（re 匹配输出行） */
  async cmd(cmd, re, timeout = 10000) {
    const m = this.mark();
    this.console(cmd);
    const bad = /Incorrect argument for command|Unknown or incomplete command|Unknown command|Can't find element|Expected whitespace|Invalid or unknown/;
    if (!re) {
      await sleep(300);
      const err = this.linesSince(m).find((l) => bad.test(l));
      if (err) throw new Error(`控制台命令写错了（测试代码的问题，不是插件的）：${cmd}\n  → ${err}`);
      return null;
    }
    const line = await this.waitLog(new RegExp(re.source + "|" + bad.source), timeout, m);
    if (bad.test(line) && !re.test(line)) throw new Error(`控制台命令写错了（测试代码的问题，不是插件的）：${cmd}\n  → ${line}`);
    return line;
  }

  linesSince(i) { return this.lines.slice(i).map((l) => l.text); }
  tail(n = 30) { return this.lines.slice(-n).map((l) => l.text).join("\n"); }

  file(rel) { return path.join(this.dir, rel); }
  readJson(rel) { try { return JSON.parse(fs.readFileSync(this.file(rel), "utf8")); } catch { return null; } }
}

/**
 * 接到一个已经开着的测试环境上（sh scripts/test/run.sh serve 开的），省掉每次 1~2 分钟的开服时间。
 * 用法：一个终端 run.sh serve；另一个终端 MWT_ATTACH=1 sh scripts/test/run.sh quick 剧本名
 */
export class AttachedServer {
  constructor(ctx, serveLog) {
    this.ctx = ctx;
    this.dir = path.join(ctx.work, "server");
    this.consoleFile = path.join(ctx.work, "console.txt");
    this.serveLog = serveLog;
    this.lines = [];
    this.waiters = [];
    this.pos = fs.existsSync(serveLog) ? fs.statSync(serveLog).size : 0; // 只看接上之后的日志
    this.buf = "";
    this.timer = setInterval(() => this.poll(), 150);
  }
  poll() {
    let size;
    try { size = fs.statSync(this.serveLog).size; } catch { return; }
    if (size <= this.pos) return;
    const fd = fs.openSync(this.serveLog, "r");
    const b = Buffer.alloc(size - this.pos);
    fs.readSync(fd, b, 0, b.length, this.pos);
    fs.closeSync(fd);
    this.pos = size;
    this.buf += b.toString();
    let i;
    while ((i = this.buf.indexOf("\n")) >= 0) {
      const text = this.buf.slice(0, i);
      this.buf = this.buf.slice(i + 1);
      this.lines.push({ t: Date.now(), text });
      for (const w of [...this.waiters]) if (w.re.test(text)) { this.waiters.splice(this.waiters.indexOf(w), 1); w.resolve(text); }
    }
  }
  get running() { return fs.existsSync(this.consoleFile); }
  console(cmd) { fs.appendFileSync(this.consoleFile, cmd + "\n"); }
  async stop() { clearInterval(this.timer); }
}
for (const k of ["mark", "waitLog", "cmd", "linesSince", "tail", "file", "readJson"]) AttachedServer.prototype[k] = TestServer.prototype[k];
