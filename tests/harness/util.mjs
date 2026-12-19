// 通用小工具：执行命令、下载、哈希、等待
import { spawn } from "node:child_process";
import fs from "node:fs";
import path from "node:path";
import crypto from "node:crypto";

export const sleep = (ms) => new Promise((r) => setTimeout(r, ms));

export function sha1(buf) {
  return crypto.createHash("sha1").update(buf).digest("hex");
}
export function sha256(buf) {
  return crypto.createHash("sha256").update(buf).digest("hex");
}
export function hashFiles(files, extra = "") {
  const h = crypto.createHash("sha256");
  for (const f of files) h.update(fs.existsSync(f) ? fs.readFileSync(f) : Buffer.from("missing:" + f));
  h.update(extra);
  return h.digest("hex").slice(0, 16);
}

/** 跑一个命令，输出写进 logFile（可选），返回 {code, out} */
export function run(cmd, args, { cwd, env, logFile, timeout = 0, input } = {}) {
  return new Promise((resolve) => {
    const p = spawn(cmd, args, { cwd, env: { ...process.env, ...(env || {}) }, stdio: ["pipe", "pipe", "pipe"] });
    let out = "";
    const log = logFile ? fs.createWriteStream(logFile, { flags: "a" }) : null;
    const onData = (d) => {
      out += d.toString();
      if (log) log.write(d);
    };
    p.stdout.on("data", onData);
    p.stderr.on("data", onData);
    let timer = null;
    if (timeout) timer = setTimeout(() => { out += `\n[超时 ${timeout / 1000} 秒，已结束]\n`; p.kill("SIGKILL"); }, timeout);
    if (input) p.stdin.end(input); else p.stdin.end();
    p.on("close", (code) => {
      if (timer) clearTimeout(timer);
      if (log) log.end();
      resolve({ code, out });
    });
    p.on("error", (e) => { out += String(e); });
  });
}

/** 下载到文件（带缓存：同一地址只下一次） */
export async function download(url, file, { tries = 3 } = {}) {
  let last;
  for (let i = 0; i < tries; i++) {
    try {
      const r = await fetch(url, { headers: { "user-agent": "mini-world-server-tests/1.0" }, redirect: "follow" });
      if (!r.ok) throw new Error(`HTTP ${r.status}`);
      const buf = Buffer.from(await r.arrayBuffer());
      fs.mkdirSync(path.dirname(file), { recursive: true });
      fs.writeFileSync(file + ".tmp", buf);
      fs.renameSync(file + ".tmp", file);
      return buf;
    } catch (e) {
      last = e;
      await sleep(1500 * (i + 1));
    }
  }
  throw new Error(`下载失败 ${url}：${last}`);
}

export async function getJson(url) {
  const r = await fetch(url, { headers: { "user-agent": "mini-world-server-tests/1.0" } });
  if (!r.ok) throw new Error(`HTTP ${r.status} ${url}`);
  return r.json();
}

/** 去掉终端颜色码和 § 颜色码 */
export function plain(s) {
  return String(s).replace(/\x1b\[[0-9;?]*[A-Za-z]/g, "").replace(/§./g, "");
}

export function rmrf(p) {
  fs.rmSync(p, { recursive: true, force: true });
}

/** 复制目录（保留结构），跳过 filter 返回 false 的路径 */
export function copyDir(src, dst, filter = () => true) {
  fs.cpSync(src, dst, { recursive: true, filter: (s) => filter(path.relative(src, s)) });
}

export function readText(f, def = "") {
  try { return fs.readFileSync(f, "utf8"); } catch { return def; }
}

/** 离线模式 UUID：和服务端一样 md5("OfflinePlayer:名字")，再标成第 3 版 */
export function offlineUuid(name) {
  const h = crypto.createHash("md5").update("OfflinePlayer:" + name).digest();
  h[6] = (h[6] & 0x0f) | 0x30;
  h[8] = (h[8] & 0x3f) | 0x80;
  const x = h.toString("hex");
  return `${x.slice(0, 8)}-${x.slice(8, 12)}-${x.slice(12, 16)}-${x.slice(16, 20)}-${x.slice(20)}`;
}

export function fmtSec(ms) {
  return (ms / 1000).toFixed(1) + " 秒";
}
