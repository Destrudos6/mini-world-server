// 本地网页后端：用仓库里真的 web/worker.js（JH_TEST=1 构建），wrangler dev 在本机跑，
// Durable Object 的 SQLite 存在临时目录里，绝不碰正式的 mc.zefx.site。
import fs from "node:fs";
import path from "node:path";
import { spawn } from "node:child_process";
import { run, sleep, download, plain } from "./util.mjs";

export class LocalWorker {
  constructor({ root, work, cache, port = 8787, logDir }) {
    this.root = root;
    this.dir = path.join(work, "worker");
    this.cache = cache;
    this.port = port;
    this.url = `http://localhost:${port}`;
    this.logFile = path.join(logDir, "worker.log");
    this.key = null; // 服务器密钥（插件注册后从 config.yml 读）
  }

  async build() {
    fs.mkdirSync(this.dir, { recursive: true });
    // 物品中文名：优先用缓存，没有就从 icons 分支拿，都没有就空表（只影响商品显示名）
    const names = path.join(this.cache, "names.json");
    if (!fs.existsSync(names)) {
      try {
        await download("https://raw.githubusercontent.com/Destrudos6/mini-world-server/icons/names.json", names);
      } catch {
        fs.writeFileSync(names, "{}");
      }
    }
    const r = await run("python3", ["scripts/build_worker.py", names], { cwd: this.root, env: { JH_TEST: "1" }, logFile: this.logFile });
    if (r.code !== 0) throw new Error("构建网页 Worker 失败：\n" + r.out.slice(-2000));
    fs.copyFileSync(path.join(this.root, "build-out", "worker.js"), path.join(this.dir, "worker.js"));
    // 和 scripts/deploy_worker.py 一样：模块 Worker + Durable Object 绑定 HUB → Hub（SQLite）
    fs.writeFileSync(path.join(this.dir, "wrangler.toml"), [
      'name = "mc-jianghu-localtest"',
      'main = "worker.js"',
      'compatibility_date = "2026-12-01"',
      "[[durable_objects.bindings]]",
      'name = "HUB"',
      'class_name = "Hub"',
      "[[migrations]]",
      'tag = "v1"',
      'new_sqlite_classes = ["Hub"]',
      "",
    ].join("\n"));
  }

  async start() {
    const bin = path.join(this.root, "tests", "node_modules", ".bin", "wrangler");
    const log = fs.createWriteStream(this.logFile, { flags: "a" });
    this.proc = spawn(bin, ["dev", "--local", "--port", String(this.port), "--ip", "127.0.0.1", "--persist-to", path.join(this.dir, "state"), "--log-level", "info"], {
      cwd: this.dir,
      env: { ...process.env, CI: "1", WRANGLER_SEND_METRICS: "false", NO_COLOR: "1", WRANGLER_LOG_PATH: path.join(this.dir, "wrangler-logs") },
      stdio: ["ignore", "pipe", "pipe"],
    });
    this.out = "";
    const on = (d) => { const s = plain(d.toString()); this.out += s; log.write(s); };
    this.proc.stdout.on("data", on);
    this.proc.stderr.on("data", on);
    for (let i = 0; i < 120; i++) {
      await sleep(1000);
      if (this.proc.exitCode !== null || this.proc.signalCode !== null) throw new Error("wrangler dev 退出了：\n" + this.out.slice(-2000));
      try {
        const r = await fetch(this.url + "/api/status");
        if (r.ok) return;
      } catch {}
    }
    throw new Error("wrangler dev 120 秒没起来：\n" + this.out.slice(-2000));
  }

  async stop() {
    if (this.proc && this.proc.exitCode === null && this.proc.signalCode === null) {
      this.proc.kill("SIGTERM");
      await sleep(1500);
      if (this.proc.exitCode === null && this.proc.signalCode === null) this.proc.kill("SIGKILL");
    }
  }

  // ---------- 接口 ----------
  async get(p) {
    const r = await fetch(this.url + p);
    const text = await r.text();
    try { return { status: r.status, ...JSON.parse(text) }; } catch { return { status: r.status, text }; }
  }
  /** 用服务器密钥调 /api/server/*（和插件一样） */
  async server(p, body) {
    if (!this.key) throw new Error("还没拿到服务器密钥（插件没注册？）");
    const r = await fetch(this.url + p, { method: "POST", headers: { "x-server-key": this.key, "content-type": "application/json" }, body: JSON.stringify(body || {}) });
    const text = await r.text();
    try { return { status: r.status, ...JSON.parse(text) }; } catch { return { status: r.status, text }; }
  }
  /** 管理操作：等级/小时/金币/飞行券/重置（不经过游戏，模拟网页管理员） */
  async admin(action, target, amount = 0, mode = "set", rewards = false) {
    const r = await this.server("/api/server/admin", { by: "自动测试", action, target, amount, mode, rewards });
    if (r.error) throw new Error(`网页管理操作 ${action} ${target} 失败：${r.error}`);
    return r;
  }
  async players() {
    return (await this.server("/api/server/admin", { action: "list" })).players || [];
  }
  async player(name) {
    return (await this.players()).find((p) => p.name.toLowerCase() === name.toLowerCase()) || null;
  }
}
