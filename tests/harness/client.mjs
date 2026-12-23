// 真客户端（full 模式）：官方 Minecraft Java 版客户端，离线账号，跑在 Xvfb 虚拟屏幕上（Mesa 软件渲染），
// 用 xdotool 按键/打字，用 ImageMagick import 截屏。不装任何模组，看到的就是玩家看到的。
//
// 自己实现了一个最小启动器（不依赖第三方启动器）：按 Mojang 的版本清单下载客户端、库、资源（跳过声音），
// 拼出启动命令。servers.dat 里预先把测试服的「服务器资源包」设成「启用」，进服时自动接受资源包，不弹窗。
//
// 需要：Linux + Xvfb + xdotool + ImageMagick(import) + Mesa（llvmpipe）。x86_64 用 Mojang 自带的原生库；
// aarch64（开发机）从 Maven Central 换成 LWJGL 的 arm64 原生库。
import fs from "node:fs";
import path from "node:path";
import { spawn } from "node:child_process";
import nbt from "prismarine-nbt";
import { PNG } from "pngjs";
import { run, sleep, download, getJson, offlineUuid, readText, rmrf } from "./util.mjs";

const W = 1280, H = 720;

function allowed(rules) {
  if (!rules) return true;
  let ok = false;
  for (const r of rules) {
    let match = true;
    if (r.os?.name && r.os.name !== "linux") match = false;
    if (r.os?.arch && r.os.arch !== (process.arch === "x64" ? "x86_64" : process.arch)) match = false;
    if (r.features) match = false; // 只按需求手动加（分辨率、快速进服）
    if (match) ok = r.action === "allow";
  }
  return ok;
}

export class GameClient {
  constructor(ctx, name) {
    this.ctx = ctx;
    this.name = name;
    this.version = (readText(path.join(ctx.root, "server.conf")).match(/^MC_VERSION=(\S+)/m) || [])[1] || "26.3";
    this.dir = path.join(ctx.cache, "client"); // 下载缓存（库、资源、客户端 jar）
    this.game = path.join(ctx.work, "client-game"); // 游戏目录（每次全新）
    this.logFile = path.join(ctx.logDir, "client.log");
    this.lines = [];
    this.display = null;
  }

  log(s) { this.ctx.say(s); }

  // ---------- 下载 ----------
  async fetchFile(url, file, sha1) {
    if (fs.existsSync(file) && fs.statSync(file).size > 0) return;
    await download(url, file);
  }

  async prepare() {
    fs.mkdirSync(this.dir, { recursive: true });
    const vjson = path.join(this.dir, `${this.version}.json`);
    if (!fs.existsSync(vjson)) {
      const man = await getJson("https://piston-meta.mojang.com/mc/game/version_manifest_v2.json");
      const v = man.versions.find((x) => x.id === this.version);
      if (!v) throw new Error(`Mojang 版本清单里没有 ${this.version}`);
      await download(v.url, vjson);
    }
    const v = JSON.parse(fs.readFileSync(vjson, "utf8"));
    this.v = v;
    const jar = path.join(this.dir, `client-${this.version}.jar`);
    await this.fetchFile(v.downloads.client.url, jar);
    const cp = [];
    const arm = process.arch === "arm64";
    const jobs = [];
    for (const lib of v.libraries) {
      if (!allowed(lib.rules)) continue;
      const a = lib.downloads?.artifact;
      if (!a) continue;
      let url = a.url, rel = a.path;
      const name = lib.name.split(":");
      const classifier = name[3] || "";
      if (classifier.startsWith("natives-") && classifier !== "natives-linux") continue; // 别的系统的原生库
      if (arm && classifier === "natives-linux") {
        if (name[0] !== "org.lwjgl") continue; // jtracy 等没有 arm64 版，用不到
        const ver = name[2].replace(/-mojang.*$/, "");
        url = `https://repo1.maven.org/maven2/org/lwjgl/${name[1]}/${ver}/${name[1]}-${ver}-natives-linux-arm64.jar`;
        rel = `arm64/${name[1]}-${ver}-natives-linux-arm64.jar`;
      }
      if (/netty-transport-native-epoll/.test(lib.name) && !lib.name.includes(arm ? "aarch_64" : "x86_64")) continue;
      const f = path.join(this.dir, "libraries", rel);
      cp.push(f);
      jobs.push(() => this.fetchFile(url, f));
    }
    // 资源：只下非声音的（语言文件、字体等，约 110 MB），声音对截图没用
    const idxFile = path.join(this.dir, "assets", "indexes", v.assetIndex.id + ".json");
    await this.fetchFile(v.assetIndex.url, idxFile);
    const objs = JSON.parse(fs.readFileSync(idxFile, "utf8")).objects;
    for (const [k, o] of Object.entries(objs)) {
      if (k.endsWith(".ogg")) continue;
      const h = o.hash;
      const f = path.join(this.dir, "assets", "objects", h.slice(0, 2), h);
      jobs.push(() => this.fetchFile(`https://resources.download.minecraft.net/${h.slice(0, 2)}/${h}`, f));
    }
    const missing = jobs.length;
    let i = 0;
    const worker = async () => { while (i < jobs.length) await jobs[i++](); };
    await Promise.all(Array.from({ length: 8 }, worker));
    this.log(`客户端 ${this.version} 文件就绪（${missing} 个库/资源文件）`);
    cp.push(jar);
    this.classpath = cp;
  }

  // ---------- 虚拟屏幕 ----------
  async startDisplay() {
    if (process.env.MWT_DISPLAY) { this.display = process.env.MWT_DISPLAY; return; }
    for (let n = 99; n < 120; n++) {
      if (fs.existsSync(`/tmp/.X11-unix/X${n}`) || fs.existsSync(`/tmp/.X${n}-lock`)) continue;
      this.xvfb = spawn("Xvfb", [`:${n}`, "-screen", "0", `${W}x${H}x24`, "-nolisten", "tcp", "+extension", "GLX"], { stdio: "ignore" });
      await sleep(1500);
      if (this.xvfb.exitCode === null && this.xvfb.signalCode === null) { this.display = `:${n}`; return; }
    }
    throw new Error("Xvfb 起不来（没装？Actions 上 apt-get install xvfb）");
  }

  env() {
    return { ...process.env, DISPLAY: this.display, LIBGL_ALWAYS_SOFTWARE: "1", GALLIUM_DRIVER: "llvmpipe", SDL_VIDEODRIVER: "x11", SDL_VIDEO_FORCE_EGL: "1", ALSOFT_DRIVERS: "null" };
  }

  writeGameDir(port) {
    rmrf(this.game);
    fs.mkdirSync(this.game, { recursive: true });
    // 关掉第一次启动的引导页、多人游戏警告、声音；中文界面；GUI 缩放 2
    fs.writeFileSync(path.join(this.game, "options.txt"), [
      "onboardAccessibility:false", "skipMultiplayerWarning:true", "joinedFirstServer:true", "tutorialStep:none",
      "narrator:0", "soundCategory_master:0.0", "lang:zh_cn", "guiScale:2", "renderDistance:4", "simulationDistance:5",
      "maxFps:30", "pauseOnLostFocus:false", "fullscreen:false", "renderClouds:\"false\"", "chatVisibility:0",
      "hideServerAddress:false", "darkMojangStudiosBackground:false", "realmsNotifications:false", "allowServerListing:true",
      "telemetryOptInExtra:false", "fov:0.0", "bobView:false", "autoJump:false", "advancedItemTooltips:false",
      "",
    ].join("\n"));
    // 服务器列表：测试服，资源包「启用」（acceptTextures=1）→ 进服自动接受，不弹确认框
    const data = nbt.comp({
      servers: nbt.list(nbt.comp([{ ip: nbt.string(`127.0.0.1:${port}`), name: nbt.string("测试服"), acceptTextures: nbt.byte(1), hidden: nbt.byte(0) }])),
    });
    fs.writeFileSync(path.join(this.game, "servers.dat"), nbt.writeUncompressed(data, "big"));
  }

  // ---------- 启动 / 关闭 ----------
  async start(port) {
    if (!this.classpath) await this.prepare();
    await this.startDisplay();
    this.writeGameDir(port);
    const java = path.join(process.env.JAVA_HOME || "", "bin", "java");
    const natives = path.join(this.game, "natives");
    const args = [
      "-Xms512M", `-Xmx${process.env.MWT_CLIENT_HEAP || 1536}M`, "-XX:+UseG1GC",
      "--enable-native-access=ALL-UNNAMED", "--add-exports", "java.base/jdk.internal.misc=ALL-UNNAMED",
      `-Djava.library.path=${natives}/java`, `-Djna.tmpdir=${natives}/jna`, `-Dorg.lwjgl.system.SharedLibraryExtractPath=${natives}/lwjgl`,
      `-Dio.netty.native.workdir=${natives}/netty`, "-Dminecraft.launcher.brand=mws-test", "-Dminecraft.launcher.version=1",
      "-cp", this.classpath.join(":"),
      this.v.mainClass,
      "--username", this.name, "--version", this.version, "--gameDir", this.game,
      "--assetsDir", path.join(this.dir, "assets"), "--assetIndex", this.v.assetIndex.id,
      "--uuid", offlineUuid(this.name).replace(/-/g, ""), "--accessToken", "0", "--clientId", "0", "--xuid", "0",
      "--versionType", "release", "--width", String(W), "--height", String(H),
      "--quickPlayPath", path.join(this.game, "quickplay.json"), "--quickPlayMultiplayer", `127.0.0.1:${port}`,
    ];
    const log = fs.createWriteStream(this.logFile, { flags: "a" });
    this.proc = spawn(fs.existsSync(java) ? java : "java", args, { cwd: this.game, env: this.env(), stdio: ["ignore", "pipe", "pipe"] });
    let buf = "";
    const on = (d) => {
      buf += d.toString();
      let i;
      while ((i = buf.indexOf("\n")) >= 0) { const l = buf.slice(0, i); buf = buf.slice(i + 1); this.lines.push(l); log.write(l + "\n"); }
    };
    this.proc.stdout.on("data", on);
    this.proc.stderr.on("data", on);
    this.exited = new Promise((r) => this.proc.on("close", r));
  }

  get running() { return !!(this.proc && this.proc.exitCode === null && this.proc.signalCode === null); }

  async waitLog(re, timeout) {
    const t0 = Date.now();
    let from = 0;
    while (Date.now() - t0 < timeout) {
      for (; from < this.lines.length; from++) if (re.test(this.lines[from])) return this.lines[from];
      if (!this.running) throw new Error("客户端退出了：\n" + this.lines.slice(-30).join("\n"));
      await sleep(300);
    }
    throw new Error(`客户端 ${timeout / 1000} 秒内日志里没出现 ${re}。最后几行：\n` + this.lines.slice(-20).join("\n"));
  }

  async stop() {
    if (this.running) {
      this.proc.kill("SIGTERM");
      await Promise.race([this.exited, sleep(8000)]);
      if (this.running) this.proc.kill("SIGKILL");
    }
    if (this.xvfb && this.xvfb.exitCode === null && this.xvfb.signalCode === null) this.xvfb.kill("SIGTERM");
  }

  // ---------- 操作 ----------
  async xdo(...args) {
    const r = await run("xdotool", args, { env: { DISPLAY: this.display } });
    if (r.code !== 0) this.ctx.trace(`xdotool ${args.join(" ")} 出错：${r.out.trim()}`);
    return r.out.trim();
  }
  async focus() {
    const id = (await this.xdo("search", "--onlyvisible", "--name", "Minecraft")).split("\n")[0];
    if (id) { this.win = id; await this.xdo("windowfocus", id); }
    return id;
  }
  async key(k, wait = 300) { await this.xdo("key", "--clearmodifiers", k); await sleep(wait); }
  /** 在聊天栏输入命令（不带 /），回车 */
  async chat(cmd, wait = 800) {
    this.ctx.trace(`客户端 ${this.name} 输入：/${cmd}`);
    await this.key("t", 600); // 注意：别先按 Esc，游戏里没开界面时 Esc 会打开暂停菜单
    await this.xdo("type", "--delay", "30", "/" + cmd);
    await sleep(200);
    await this.key("Return", wait);
  }
  async click(x, y, wait = 500) {
    await this.xdo("mousemove", String(x), String(y));
    await sleep(150);
    await this.xdo("click", "1");
    await sleep(wait);
  }

  /**
   * 等画面可以操作：资源包重载时整屏是 Mojang 红色加载页，这时按键会丢。
   * 连续两次截图红色占比都低于 30% 才算好了。
   */
  async waitReady(timeout = 180000) {
    const f = path.join(this.game, "ready.png");
    const t0 = Date.now();
    let good = 0;
    while (Date.now() - t0 < timeout) {
      if (!this.running) throw new Error("客户端退出了：\n" + this.lines.slice(-30).join("\n"));
      const r = await run("import", ["-window", "root", f], { env: { DISPLAY: this.display } });
      if (r.code === 0 && fs.existsSync(f)) {
        const red = redRatio(f);
        good = red < 0.3 ? good + 1 : 0;
        if (good >= 2) return (Date.now() - t0) / 1000;
      }
      await sleep(2000);
    }
    throw new Error(`客户端 ${timeout / 1000} 秒还停在加载画面`);
  }

  /** 截屏并做像素检查。返回 {ok, check}；file 是绝对路径 */
  async shot(file, rules = {}) {
    fs.mkdirSync(path.dirname(file), { recursive: true });
    const r = await run("import", ["-window", "root", file], { env: { DISPLAY: this.display } });
    if (r.code !== 0 || !fs.existsSync(file)) return { ok: false, check: "截图失败：" + r.out.trim() };
    return checkPixels(file, rules);
  }
}

/** Mojang 加载页的红色（#EF323D 附近）占比 */
function redRatio(file) {
  const { data } = PNG.sync.read(fs.readFileSync(file));
  let red = 0, n = 0;
  for (let i = 0; i < data.length; i += 4 * 7) {
    n++;
    if (Math.abs(data[i] - 239) < 12 && Math.abs(data[i + 1] - 50) < 15 && Math.abs(data[i + 2] - 61) < 15) red++;
  }
  return red / n;
}

/**
 * 像素规则：
 * - 紫黑缺失贴图：品红色（#F800F8 附近）像素占比 > maxMagenta（默认 0.3%）算失败
 * - 全黑/全一个颜色：画面颜色的标准差太小算失败
 * - region：指定区域（相对坐标 0~1）不能是空的（标准差要够大，说明有东西）
 */
export function checkPixels(file, { maxMagenta = 0.003, region = null, regionName = "预期区域", minStd = 12 } = {}) {
  const png = PNG.sync.read(fs.readFileSync(file));
  const { width, height, data } = png;
  let magenta = 0, n = 0;
  const stat = (x0, y0, x1, y1) => {
    let s = 0, s2 = 0, c = 0;
    for (let y = y0; y < y1; y += 2) for (let x = x0; x < x1; x += 2) {
      const i = (y * width + x) * 4;
      const l = 0.299 * data[i] + 0.587 * data[i + 1] + 0.114 * data[i + 2];
      s += l; s2 += l * l; c++;
    }
    const m = s / c;
    return { mean: m, std: Math.sqrt(Math.max(0, s2 / c - m * m)) };
  };
  for (let i = 0; i < data.length; i += 4 * 3) {
    n++;
    const r = data[i], g = data[i + 1], b = data[i + 2];
    if (r > 230 && b > 230 && g < 30) magenta++;
  }
  const out = [];
  let ok = true;
  const mr = magenta / n;
  if (mr > maxMagenta) { ok = false; out.push(`紫黑缺贴图像素 ${(mr * 100).toFixed(2)}%（上限 ${(maxMagenta * 100).toFixed(1)}%）`); }
  else out.push(`紫黑像素 ${(mr * 100).toFixed(2)}%`);
  const all = stat(0, 0, width, height);
  if (all.mean < 8 && all.std < 6) { ok = false; out.push("画面几乎全黑"); }
  else if (all.std < 4) { ok = false; out.push("画面几乎是一个颜色"); }
  if (region) {
    const [rx0, ry0, rx1, ry1] = region;
    const s = stat(Math.floor(rx0 * width), Math.floor(ry0 * height), Math.floor(rx1 * width), Math.floor(ry1 * height));
    if (s.std < minStd) { ok = false; out.push(`${regionName}是空的（颜色变化 ${s.std.toFixed(1)} < ${minStd}）`); }
    else out.push(`${regionName}有内容（颜色变化 ${s.std.toFixed(1)}）`);
  }
  return { ok, check: out.join("；"), magenta: mr };
}
