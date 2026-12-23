// 跑酷地图链接导入（links.txt）：
//   1) links.txt 自动创建模板；写入 JSON 链接自动扫描导入，重名 id 自动加后缀、链接里的名字/难度覆盖 JSON，
//      地图立刻出现在 /parkour list、可单人通关记 PB、带状态方块正确、危险方块（TNT）被清除；
//   2) Sponge v3/v2 .schem、原版结构 .nbt、Litematica .litematic 变成草稿：玩家看不到、方块放到跑酷世界网格、
//      危险方块/液体清除、含水清除、梯子/脚手架显式状态不被覆盖、litematic 跨 long 位打包与负尺寸正确；
//   3) 坏链接/坏文件/太大/未知方块/旧版格式/网页/zip/格式错误行都在 links-state.yml 里给出中文错误，
//      文件不变不自动重试，手动 linkscan/mapretry 可重试，修好后重试成功；
//   4) 管理员 GUI（菜单 → 管理员 → 世界 → 跑酷地图…）与命令：设置起终点（快捷栏和命令两种）、撤销、
//      进编辑/保存/取消/删除、管理员模式关闭自动退出编辑、非管理员拒绝、内置地图不能删、有玩家在玩时不能删、
//      删除后清方块/原点/文件/记录且不影响相邻地图；
//   5) 顶部补空气层（单层平图可设起终点）、畸形 varint/高度 200/坏字段/坏 litematic/Content-Length 非法/发头不发 body 超时、
//      done/draft 不重复重试、取消/删除后链接状态可重试并重新导入、已有地图重新设置起终点保留 tags/description/time_limit、
//      先玩再编辑后回到进跑酷前位置和模式、快捷栏选中槽位恢复、控制台管理员命令。
import fs from "node:fs";
import path from "node:path";
import http from "node:http";
import net from "node:net";
import crypto from "node:crypto";
import { sleep } from "../harness/util.mjs";
import { itemName } from "../harness/bot.mjs";
import { resetPlayer, adminOn, adminOff, tp } from "./_lib.mjs";
import { makeFixtures, draftIdForUrl } from "./_parkour-fixtures.mjs";

const PARKOUR = "minecraft:parkour";
const OVERWORLD = "minecraft:overworld";
const sha256hex = (s) => crypto.createHash("sha256").update(s, "utf8").digest("hex");

async function waitFor(timeout, stepMs, fn, label) {
  const t0 = Date.now();
  while (Date.now() - t0 < timeout) {
    const v = await fn();
    if (v) return v;
    await sleep(stepMs);
  }
  throw new Error(`等待超时：${label || "条件未满足"}`);
}

async function collect(bot, cmd, { timeout = 3000, settle = 350, until = null } = {}) {
  const m = bot.cmd(cmd);
  const t0 = Date.now();
  let firstAt = 0;
  while (Date.now() - t0 < timeout) {
    const texts = bot.msgs.slice(m).map((x) => x.text);
    if (until && texts.length && until(texts)) { await sleep(settle); break; }
    if (!until && texts.length) {
      if (!firstAt) firstAt = Date.now();
      if (Date.now() - firstAt >= settle) break;
    }
    await sleep(120);
  }
  return bot.msgs.slice(m).map((x) => x.text);
}

async function inWorld(t, name, world) {
  const line = await t.server.cmd(`minecraft:execute in ${world} if entity ${name}`, /Test passed|Test failed/, 5000);
  return /Test passed/.test(line);
}

async function forceLoad(t, o, sx, sz) {
  const x1 = o[0] - 16, z1 = o[2] - 16, x2 = o[0] + sx + 15, z2 = o[2] + sz + 15;
  await t.server.cmd(`minecraft:execute in ${PARKOUR} run minecraft:forceload add ${x1} ${z1} ${x2} ${z2}`, /force|chunk|marked|loaded/i, 8000).catch(() => {});
}

async function isBlock(t, x, y, z, spec) {
  for (let i = 0; i < 25; i++) {
    const line = await t.server.cmd(`minecraft:execute in ${PARKOUR} if block ${x} ${y} ${z} ${spec}`, /Test passed|Test failed|not loaded/, 5000);
    if (/Test passed/.test(line)) return true;
    if (/Test failed/.test(line)) return false;
    await sleep(300);
  }
  throw new Error(`检查方块超时（区块一直没加载）：${x} ${y} ${z} ${spec}`);
}

function nearBlock(pos, pt, tol = 1.8, dyTol = 2.0) {
  return Math.hypot(pos.x - (pt.x + 0.5), pos.z - (pt.z + 0.5)) <= tol && Math.abs(pos.y - pt.y) <= dyTol;
}

function parseCoords(text, id) {
  const esc = id.replace(/[.*+?^${}()|[\]\\]/g, "\\$&");
  const re = new RegExp(`coords\\s+${esc}\\s+base\\s+(-?\\d+)\\s+(-?\\d+)\\s+(-?\\d+)\\s+start\\s+(-?\\d+)\\s+(-?\\d+)\\s+(-?\\d+)\\s+finish\\s+(-?\\d+)\\s+(-?\\d+)\\s+(-?\\d+)\\s+checkpoints\\s+(.+?)\\s*$`);
  const m = text.match(re);
  if (!m) throw new Error(`解析 /parkour coords ${id} 失败：${text}`);
  const n = (i) => Number(m[i]);
  const base = { x: n(1), y: n(2), z: n(3) };
  const start = { x: n(4), y: n(5), z: n(6) };
  const finish = { x: n(7), y: n(8), z: n(9) };
  const rest = m[10].trim().replace(/[.。]$/, "");
  let checkpoints = [];
  if (rest !== "-" && rest !== "无" && rest !== "") {
    checkpoints = rest.split(";").map((s) => {
      const p = s.trim().split(/\s+/).map(Number);
      return { x: p[0], y: p[1], z: p[2] };
    });
  }
  return { id, base, start, finish, checkpoints, raw: text };
}

async function getCoords(t, bot, id) {
  const msg = await bot.ask(`parkour coords ${id}`, new RegExp(`coords\\s+${id}\\s+base`), 8000);
  return parseCoords(msg.text, id);
}

async function tpLocal(t, bot, o, lx, ly, lz, yaw = 0, pitch = 0) {
  const x = o[0] + lx + 0.5, y = o[1] + ly, z = o[2] + lz + 0.5;
  await tp(t, bot, x, y, z, yaw, pitch, PARKOUR);
  await waitFor(6000, 200, () => Math.abs(bot.pos.x - x) < 1.5 && Math.abs(bot.pos.z - z) < 1.5 && Math.abs(bot.pos.y - y) < 1.2,
    `${bot.name} 传送到局部 (${lx},${ly},${lz})`);
}

async function playAndWait(t, bot, id, coords) {
  bot.cmd(`parkour play ${id} solo`);
  await waitFor(8000, 250, async () => nearBlock(bot.pos, coords.start) && await inWorld(t, bot.name, PARKOUR), `${bot.name} play ${id} 到起点`);
  await waitFor(4000, 150, () => bot.mode === "adventure", `${bot.name} 切到冒险模式`);
}

async function runRoute(t, bot, coords) {
  for (let i = 0; i < coords.checkpoints.length; i++) {
    const cp = coords.checkpoints[i];
    const m = bot.mark();
    await tp(t, bot, cp.x + 0.5, cp.y, cp.z + 0.5, 0, 0, PARKOUR);
    const msg = await bot.waitMsg(/检查点/, 4000, m).catch(() => null);
    if (!msg && i === 0) {
      await tp(t, bot, coords.start.x + 0.5, coords.start.y, coords.start.z + 0.5, 0, 0, PARKOUR);
      await sleep(300);
      const m2 = bot.mark();
      await tp(t, bot, cp.x + 0.5, cp.y, cp.z + 0.5, 0, 0, PARKOUR);
      await bot.waitMsg(/检查点/, 4000, m2);
    } else if (!msg) {
      throw new Error(`${bot.name} 到第 ${i + 1} 个检查点没收到提示`);
    }
  }
  const mf = bot.mark();
  await tp(t, bot, coords.finish.x + 0.5, coords.finish.y, coords.finish.z + 0.5, 0, 0, PARKOUR);
  return await bot.waitMsg(/完成|用时/, 6000, mf);
}

async function pbContains(t, bot, id, timeout = 6000) {
  const t0 = Date.now();
  let texts = [];
  while (Date.now() - t0 < timeout) {
    texts = await collect(bot, "parkour pb", { timeout: 1500, settle: 350 });
    if (texts.some((x) => x.includes(id))) return true;
    await sleep(300);
  }
  return false;
}

async function leaveToHome(t, bot, home) {
  bot.cmd("parkour leave");
  await waitFor(8000, 300, async () => {
    const pos = bot.pos;
    const near = Math.hypot(pos.x - home.x, pos.z - home.z) <= 3 && Math.abs(pos.y - home.y) <= 4;
    return near && await inWorld(t, bot.name, OVERWORLD);
  }, `${bot.name} leave 回到主世界原位置`);
  await waitFor(3000, 150, () => bot.mode === "survival", "leave 后恢复生存").catch(() => {});
}

function yamlUnquote(v) {
  const t = v.trim();
  if (t.length >= 2 && t.startsWith("'") && t.endsWith("'")) return t.slice(1, -1).replace(/''/g, "'");
  if (t.length >= 2 && t.startsWith('"') && t.endsWith('"')) {
    try { return JSON.parse(t); } catch { return t.slice(1, -1).replace(/\\"/g, '"').replace(/\\\\/g, "\\"); }
  }
  return t;
}

function parseLinksState(text) {
  const out = {};
  let cur = null;
  let lastKey = null;
  for (const raw of text.split(/\r?\n/)) {
    if (!raw.trim()) continue;
    const indent = raw.match(/^\s*/)[0].length;
    const m = raw.trim().match(/^['"]?([0-9a-f]{16})['"]?:$/);
    if (m && indent > 0 && indent <= 2) {
      cur = { hash: m[1] };
      out[m[1]] = cur;
      lastKey = null;
      continue;
    }
    if (!cur) continue;
    const kv = raw.trim().match(/^([A-Za-z]+):\s?(.*)$/);
    if (kv && indent >= 2 && indent <= 4) {
      cur[kv[1]] = yamlUnquote(kv[2]);
      lastKey = kv[1];
    } else if (lastKey && indent > 4) {
      cur[lastKey] += " " + raw.trim();
    }
  }
  return out;
}

function nearPos(pos, home, tol = 3, dyTol = 4) {
  return Math.hypot(pos.x - home.x, pos.z - home.z) <= tol && Math.abs(pos.y - home.y) <= dyTol;
}

function stateForUrl(states, url) {
  return Object.values(states).find((s) => s.url === url || (s.line && s.line.includes(url)));
}

function readPlacedOrigin(t, id) {
  const f = path.join(t.server.dir, "plugins", "MiniWorld", "parkour-placed.yml");
  if (!fs.existsSync(f)) return null;
  for (const line of fs.readFileSync(f, "utf8").split(/\r?\n/)) {
    const m = line.match(/^\s*['"]?([^'":]+)['"]?\s*:\s*['"]?(-?\d+),(-?\d+),(-?\d+)['"]?\s*$/);
    if (m && m[1].trim() === id) return [Number(m[2]), Number(m[3]), Number(m[4])];
  }
  return null;
}

async function hotbarNames(bot) {
  const out = [];
  for (let i = 0; i < 9; i++) {
    await bot.bot.setQuickBarSlot(i);
    await sleep(120);
    out.push(itemName(bot.bot.heldItem));
  }
  await bot.bot.setQuickBarSlot(0);
  await sleep(120);
  return out;
}

async function useSlot(bot, slot) {
  await bot.bot.setQuickBarSlot(slot);
  await sleep(250);
  bot.bot.activateItem();
  await sleep(120);
  bot.bot.deactivateItem();
  await sleep(250);
}

function closeGui(bot) {
  try { bot.closeWindow(); } catch {}
}

async function openAdminParkourGui(h) {
  h.cmd("menu");
  await h.waitWindow(/^菜单$/);
  await h.click(/^管理员$/);
  await h.waitWindow(/^管理员/);
  await h.click(/^世界$/);
  await h.waitWindow(/^管理员 · 世界$/);
  await h.click(/^跑酷地图…$/);
  await h.waitWindow(/^跑酷地图管理/);
}

export default {
  title: "跑酷地图链接导入：JSON/Sponge/原版结构/Litematica、错误提示与重试、草稿编辑起终点、保存/取消/删除",
  timeout: 420000,
  async run(t) {
    const p = await t.bot("TestPlayer");
    const h = await t.bot("Hachimew", { acceptPack: true });
    await resetPlayer(t, "TestPlayer");
    await resetPlayer(t, "Hachimew");
    const homeP = { x: p.pos.x, y: p.pos.y, z: p.pos.z };
    const homeH = { x: h.pos.x, y: h.pos.y, z: h.pos.z };

    const dataDir = path.join(t.server.dir, "plugins", "MiniWorld", "parkour");
    const linksFile = path.join(dataDir, "links.txt");
    const stateFile = path.join(dataDir, "links-state.yml");
    const mapsDir = path.join(dataDir, "maps");
    const draftsDir = path.join(dataDir, "drafts");
    const readState = () => parseLinksState(fs.existsSync(stateFile) ? fs.readFileSync(stateFile, "utf8") : "");
    const draftJson = (id) => JSON.parse(fs.readFileSync(path.join(draftsDir, id + ".json"), "utf8"));
    const mapJson = (id) => JSON.parse(fs.readFileSync(path.join(mapsDir, id + ".json"), "utf8"));

    // 底包缓存里可能留着旧版本插件生成的 links.txt；删掉再让当前插件重新生成，确保测的是当前模板
    if (fs.existsSync(linksFile)) fs.unlinkSync(linksFile);
    await t.server.cmd("parkour linkscan", /正在重新检查/, 5000);
    await waitFor(4000, 100, () => fs.existsSync(linksFile), "links.txt 重新生成");

    // 本地 HTTP 服务器：提供小测试地图文件，记录每个路径被请求了几次
    const hits = {};
    let fixedRetry = null;
    const { files, fixedRetry: fixedBuf } = makeFixtures("http://127.0.0.1");
    fixedRetry = fixedBuf;
    const sockets = new Set();
    const server = http.createServer((req, res) => {
      const u = new URL(req.url, "http://127.0.0.1");
      hits[u.pathname] = (hits[u.pathname] || 0) + 1;
      if (u.pathname === "/stall.schem") {
        // 只发响应头和一小段 body，之后一直不结束：验证读取 body 的硬超时
        res.writeHead(200, { "Content-Type": "application/octet-stream", "Content-Length": 100000 });
        res.write(Buffer.from("partial-body"));
        return;
      }
      const body = files[u.pathname];
      if (!body) {
        res.writeHead(404, { "Content-Type": "text/plain" });
        res.end("not found");
        return;
      }
      res.writeHead(200, { "Content-Type": "application/octet-stream", "Content-Length": body.length });
      res.end(body);
    });
    server.on("connection", (s) => { sockets.add(s); s.on("close", () => sockets.delete(s)); });
    await new Promise((resolve) => server.listen(0, "127.0.0.1", resolve));
    const port = server.address().port;
    const base = `http://127.0.0.1:${port}`;
    // 原生 TCP 服务器：返回非法的 Content-Length 响应头
    const rawServer = net.createServer((s) => {
      sockets.add(s);
      s.on("close", () => sockets.delete(s));
      s.on("error", () => {});
      s.write("HTTP/1.1 200 OK\r\nContent-Type: text/plain\r\nContent-Length: abc\r\nConnection: close\r\n\r\n{}");
      setTimeout(() => { try { s.end(); } catch {} }, 200);
    });
    await new Promise((resolve) => rawServer.listen(0, "127.0.0.1", resolve));
    const badSizeUrl = `http://127.0.0.1:${rawServer.address().port}/badlen.json`;
    t.note(`本地测试地图服务器：${base}；非法 Content-Length：${badSizeUrl}`);

    const jsonUrl = `${base}/map.json`;
    const courseUrl = `${base}/course.schem`;
    const flatUrl = `${base}/flat.schem`;
    const structureUrl = `${base}/structure.nbt`;
    const liteUrl = `${base}/multi.litematic`;
    const v2Url = `${base}/legacy_v2.schem`;
    const impCourse = draftIdForUrl(courseUrl, sha256hex);
    const impStruct = draftIdForUrl(structureUrl, sha256hex);
    const impLite = draftIdForUrl(liteUrl, sha256hex);
    const impV2 = draftIdForUrl(v2Url, sha256hex);
    const impFlat = draftIdForUrl(flatUrl, sha256hex);

    t.cleanup(async () => {
      try { fs.writeFileSync(linksFile, "# 测试结束，链接已清空\n", "utf8"); } catch {}
      try { await t.server.cmd("minecraft:execute in minecraft:parkour run minecraft:forceload remove all", /force|chunk|marked|loaded|removed/i, 5000); } catch {}
      for (const id of ["classic_steps_2", "fixed_retry", impStruct, impLite, impFlat, "classic_steps_3"]) {
        try { await t.server.cmd(`parkour mapdelete ${id}`, /已删除|找不到地图|内置地图|有人正在玩|正在编辑/, 5000); } catch {}
      }
      try { h.cmd("jh adminmode off"); } catch {}
      try { h.cmd("parkour leave"); } catch {}
      try { p.cmd("parkour leave"); } catch {}
      await sleep(300);
    });

    try {
      // ---------- 0. links.txt 模板 + 非管理员拒绝 ----------
      t.step("links.txt 模板自动创建；非管理员用管理命令被拒绝并提示开启管理模式");
      t.check(fs.existsSync(linksFile), "links.txt 已自动创建");
      const tpl = fs.readFileSync(linksFile, "utf8");
      t.check(tpl.includes("#") && tpl.includes("http"), "links.txt 有中文注释模板和示例");
      t.check(/JSON 跑酷地图：必须带合法的 palette、layers、start 和 finish，导入后直接可玩/.test(tpl), "模板写明 JSON 必须带起终点、导入后直接可玩");
      t.check(/纯方块文件会变成草稿/.test(tpl) && !/JSON[^\n]*草稿/.test(tpl), "模板写明方块文件才是草稿，不再说 JSON 会变草稿");
      for (const cmd of ["parkour linkscan", "parkour mapedit x", "parkour mapset start", "parkour mapsave", "parkour mapcancel", "parkour mapdelete x", "parkour mapretry 1"]) {
        const msg = await p.ask(cmd, /管理员|管理模式/, 5000);
        t.check(/管理员|管理模式/.test(msg.text), `普通玩家 ${cmd} 被拒绝（${msg.text}）`);
      }
      // 控制台带 jianghu.admin：linkscan/mapretry/mapdelete 可用，需要玩家的命令仍提示只能在游戏里用
      const conScan = await t.server.cmd("parkour linkscan", /正在重新检查/, 5000);
      t.check(/正在重新检查/.test(conScan), `控制台执行 linkscan 不被管理员检查拒绝（${conScan.slice(0, 80)}）`);
      const conRetry = await t.server.cmd("parkour mapretry 99999", /找不到这行链接/, 5000);
      t.check(/找不到这行链接/.test(conRetry), `控制台执行 mapretry 可用（${conRetry.slice(0, 80)}）`);
      const conDel = await t.server.cmd("parkour mapdelete no_such_map", /找不到地图/, 5000);
      t.check(/找不到地图/.test(conDel), `控制台执行 mapdelete 可用（${conDel.slice(0, 80)}）`);
      const conEdit = await t.server.cmd("parkour mapedit x", /只能在游戏里用/, 5000);
      t.check(/只能在游戏里用/.test(conEdit), `控制台执行 mapedit 仍要求玩家（${conEdit.slice(0, 80)}）`);

      await adminOn(t, h);

      // ---------- 1. JSON 链接自动导入 + 单人通关 ----------
      t.step("写入 JSON 链接 → 自动扫描 → classic_steps_2 立刻出现在列表、可玩、带状态方块正确、TNT 清除");
      const lines1 = [
        "# 测试链接",
        `${jsonUrl} | 链接图 | 入门`,
        courseUrl,
        `${structureUrl} | 原版结构 | 高手`,
        liteUrl,
        v2Url,
        flatUrl,
      ];
      const markH = h.mark();
      const markP = p.mark();
      fs.writeFileSync(linksFile, lines1.join("\n") + "\n", "utf8");
      await waitFor(30000, 400, () => {
        const st = stateForUrl(readState(), jsonUrl);
        return st && st.status === "done" && st.mapId === "classic_steps_2";
      }, "map.json 导入为 classic_steps_2");
      const doneMsg = await h.waitMsg(/跑酷导入.*(已导入地图「链接图」|链接图)/, 15000, markH);
      t.check(/跑酷导入/.test(doneMsg.text), `管理员收到导入成功提示（${doneMsg.text}）`);
      await sleep(400);
      t.check(!p.msgs.slice(markP).some((m) => /跑酷导入/.test(m.text)), "普通玩家收不到导入提示");

      const state1 = readState();
      const jsonState = stateForUrl(state1, jsonUrl);
      t.check(jsonState.warning && /tnt×1/.test(jsonState.warning), `JSON 导入状态里有 TNT 清除警告（${jsonState.warning}）`);

      const listTexts1 = await collect(p, "parkour list", { timeout: 8000, settle: 400, until: (xs) => xs.some((x) => x.includes("classic_steps_2")) });
      const joined1 = listTexts1.join("\n");
      t.check(joined1.includes("classic_steps_2") && joined1.includes("链接图") && joined1.includes("入门"), "/parkour list 出现 classic_steps_2（名字/难度被链接覆盖）");
      const classicLine = listTexts1.find((x) => /\bclassic_steps\b/.test(x) && !x.includes("classic_steps_2")) || "";
      t.check(/经典台阶/.test(classicLine), "内置 classic_steps 仍在且名字没变");
      t.check(!joined1.includes("imp_") && !joined1.includes("原版结构") && !joined1.includes("草稿"), "草稿不出现在 /parkour list");

      const cJson = await getCoords(t, p, "classic_steps_2");
      const baseJson = [cJson.base.x, cJson.base.y, cJson.base.z];
      await forceLoad(t, baseJson, 6, 1);
      t.eq(JSON.stringify([cJson.start.x - cJson.base.x, cJson.start.y - cJson.base.y, cJson.start.z - cJson.base.z]), "[0,1,0]", "JSON 图起点相对坐标正确");
      t.eq(JSON.stringify([cJson.finish.x - cJson.base.x, cJson.finish.y - cJson.base.y, cJson.finish.z - cJson.base.z]), "[5,1,0]", "JSON 图终点相对坐标正确");
      t.eq(cJson.checkpoints.length, 1, "JSON 图检查点 1 个");
      t.eq(JSON.stringify([cJson.checkpoints[0].x - cJson.base.x, cJson.checkpoints[0].y - cJson.base.y, cJson.checkpoints[0].z - cJson.base.z]), "[2,1,0]", "JSON 图检查点相对坐标正确");
      t.check(await isBlock(t, baseJson[0] + 4, baseJson[1], baseJson[2], "minecraft:oak_stairs[facing=east,half=bottom]"), "JSON 图带状态楼梯正确放置（facing=east,half=bottom）");
      t.check(await isBlock(t, baseJson[0] + 3, baseJson[1] + 1, baseJson[2], "minecraft:air"), "JSON 图里的 TNT 被清除成空气");

      await playAndWait(t, p, "classic_steps_2", cJson);
      const finJson = await runRoute(t, p, cJson);
      t.check(/完成|用时/.test(finJson.text), `classic_steps_2 单人完成（${finJson.text}）`);
      t.check(await pbContains(t, p, "classic_steps_2"), "/parkour pb 出现 classic_steps_2 记录");
      await leaveToHome(t, p, homeP);

      // ---------- 2. 方块文件变成草稿，放好方块 ----------
      t.step("Sponge v3/v2、原版结构 .nbt、Litematica .litematic 链接变成草稿并放到跑酷世界（玩家不可见）");
      await waitFor(30000, 400, () => {
        const st = readState();
        return [courseUrl, structureUrl, liteUrl, v2Url, flatUrl].every((u) => {
          const s = stateForUrl(st, u);
          return s && s.status === "draft" && s.mapId && s.mapId.startsWith("imp_");
        });
      }, "5 个方块链接都成为草稿");
      for (const id of [impCourse, impStruct, impLite, impV2, impFlat]) {
        t.check(fs.existsSync(path.join(draftsDir, id + ".json")), `草稿文件 drafts/${id}.json 存在`);
        t.check(readPlacedOrigin(t, id) != null, `parkour-placed.yml 记下草稿原点 ${id}`);
      }
      await sleep(500);
      const adminNotices = h.msgs.slice(markH).map((m) => m.text).join("\n");
      t.check(/原版结构/.test(adminNotices) && /草稿/.test(adminNotices), "管理员收到草稿导入提示（设置起终点）");

      const dCourse = draftJson(impCourse);
      const dStruct = draftJson(impStruct);
      const dLite = draftJson(impLite);
      const dV2 = draftJson(impV2);
      const dFlat = draftJson(impFlat);
      t.eq(dCourse.name, "course", "course.schem 名字取链接文件名");
      t.eq(dCourse.difficulty, "进阶", "未写难度默认进阶");
      t.eq(JSON.stringify(dCourse.size), "[4,4,3]", "Sponge v3 裁掉空边界并补顶层空气后是 4×4×3");
      t.eq(JSON.stringify(dStruct.size), "[6,3,2]", "原版结构补顶层空气后尺寸 6×3×2");
      t.eq(JSON.stringify(dLite.size), "[11,3,3]", "Litematica 两区域合并补顶层空气后 11×3×3");
      t.eq(JSON.stringify(dV2.size), "[2,3,1]", "Sponge v2 补顶层空气后尺寸 2×3×1");
      t.eq(JSON.stringify(dFlat.size), "[6,2,1]", "单层 1 格高平图补顶层空气后 6×2×1");
      t.check(dFlat.layers[dFlat.layers.length - 1].join("") === "......", "单层平图最顶层是一整层空气（.）");
      t.eq(dStruct.name, "原版结构", "链接里的名字覆盖原版结构草稿名");
      t.eq(dStruct.difficulty, "高手", "链接里的难度覆盖原版结构草稿难度");
      t.eq(dLite.name, "multi", "litematic 名字取链接文件名");
      t.eq(dV2.name, "legacy_v2", "Sponge v2 名字取链接文件名");
      t.check(!dCourse.start && !dCourse.finish, "草稿起点/终点为空");
      t.check(/已移除 3 个危险\/液体方块/.test(dCourse.warning || "") && /water×1/.test(dCourse.warning || ""),
        `Sponge v3 草稿警告（${dCourse.warning}）`);
      t.check(/spawner×1/.test(dStruct.warning || ""), `原版结构草稿警告（${dStruct.warning}）`);
      t.check(/water×1/.test(dLite.warning || "") && /tnt×1/.test(dLite.warning || ""), `Litematica 草稿警告（${dLite.warning}）`);
      const stFile = fs.readFileSync(stateFile, "utf8");
      t.check(stFile.includes("已移除 3 个危险/液体方块") || stFile.includes("已移除 3 个危险"), "links-state.yml 记录危险方块警告");

      // 原点互不重叠（网格位置不同）且不在内置地图原点上
      const origins = [impCourse, impStruct, impLite, impV2, impFlat].map((id) => JSON.stringify(readPlacedOrigin(t, id)));
      t.eq(new Set(origins).size, 5, "5 个草稿的原点各不相同");
      const oc = dCourse.origin, os = dStruct.origin, ol = dLite.origin, ov = dV2.origin, of = dFlat.origin;
      await forceLoad(t, oc, 4, 3);
      await forceLoad(t, os, 6, 3);
      await forceLoad(t, ol, 11, 3);
      await forceLoad(t, ov, 2, 3);
      await forceLoad(t, of, 6, 2);

      // Sponge v3 方块：显式梯子/脚手架状态不被自动修正覆盖；水和危险方块清掉；structure_void 变空气
      t.check(await isBlock(t, oc[0], oc[1], oc[2], "minecraft:stone"), "course 地板石头在原点");
      t.check(await isBlock(t, oc[0] + 1, oc[1] + 1, oc[2], "minecraft:oak_stairs[facing=east,half=bottom]"), "course 楼梯状态正确");
      t.check(await isBlock(t, oc[0] + 2, oc[1] + 1, oc[2], "minecraft:ladder[facing=north]"), "course 梯子保留显式 facing=north（东边有石头也没被覆盖）");
      t.check(await isBlock(t, oc[0], oc[1] + 1, oc[2], "minecraft:air"), "course 的水被清除");
      t.check(await isBlock(t, oc[0] + 1, oc[1] + 1, oc[2] + 1, "minecraft:air"), "course 的 TNT 被清除");
      t.check(await isBlock(t, oc[0] + 2, oc[1] + 1, oc[2] + 1, "minecraft:air"), "course 的命令方块被清除");
      t.check(await isBlock(t, oc[0] + 3, oc[1] + 1, oc[2] + 1, "minecraft:air"), "course 的 structure_void 变空气");
      t.check(await isBlock(t, oc[0], oc[1] + 2, oc[2] + 2, "minecraft:scaffolding[bottom=true]"), "course 脚手架保留显式 bottom=true");
      t.check(await isBlock(t, oc[0] + 4, oc[1] + 1, oc[2], "minecraft:air"), "course 裁掉的多余列没放方块");

      // 原版结构：箱子/楼梯状态/刷怪笼过滤/箱子内容丢失
      t.check(await isBlock(t, os[0], os[1], os[2], "minecraft:stone"), "structure 地板石头");
      t.check(await isBlock(t, os[0], os[1] + 1, os[2], "minecraft:chest"), "structure 箱子保留");
      t.check(await isBlock(t, os[0] + 1, os[1] + 1, os[2], "minecraft:oak_stairs[facing=west,half=top]"), "structure 楼梯 Properties 生效（facing=west,half=top）");
      t.check(await isBlock(t, os[0] + 2, os[1] + 1, os[2], "minecraft:air"), "structure 刷怪笼被清除");
      t.check(await isBlock(t, os[0] + 1, os[1] + 1, os[2] + 1, "minecraft:oak_planks"), "structure 橡木板保留");
      const chestData = await t.server.cmd(`minecraft:execute in ${PARKOUR} run minecraft:data get block ${os[0]} ${os[1] + 1} ${os[2]} Items`, /no elements|no data|block data|Items|not loaded/i, 5000);
      t.note(`箱子数据：${String(chestData).slice(0, 160)}`);
      t.check(!/diamond/i.test(String(chestData)), "箱子里的物品数据被丢弃");

      // Litematica：多区域、负尺寸、跨 long 边界位打包
      t.check(await isBlock(t, ol[0] + 1, ol[1] + 1, ol[2], "minecraft:oak_stairs[facing=east,half=bottom]"), "litematic 区域 A 楼梯状态正确");
      t.check(await isBlock(t, ol[0], ol[1] + 1, ol[2], "minecraft:air"), "litematic 区域 A 水清除");
      t.check(await isBlock(t, ol[0] + 2, ol[1] + 1, ol[2], "minecraft:air"), "litematic 区域 A TNT 清除");
      t.check(await isBlock(t, ol[0] + 8, ol[1] + 1, ol[2] + 2, "minecraft:gold_block"), "litematic 区域 B 负尺寸 + 跨 long 边界方块（金块）位置正确");
      t.check(await isBlock(t, ol[0] + 9, ol[1] + 1, ol[2] + 2, "minecraft:oak_planks"), "litematic 区域 B 跨边界后下一项（橡木板）正确");
      t.check(await isBlock(t, ol[0] + 7, ol[1], ol[2] + 2, "minecraft:stone"), "litematic 区域 B 负尺寸起点地板正确");
      t.check(await isBlock(t, ol[0] + 8, ol[1] + 1, ol[2] + 1, "minecraft:air"), "litematic 区域 B 原位空气正确");
      // Sponge v2
      t.check(await isBlock(t, ov[0], ov[1], ov[2], "minecraft:stone"), "Sponge v2 地板石头");
      t.check(await isBlock(t, ov[0], ov[1] + 1, ov[2], "minecraft:oak_planks"), "Sponge v2 木板");
      // 单层平图：地板石头，补出来的顶层（局部 y=1）是空气
      t.check(await isBlock(t, of[0], of[1], of[2], "minecraft:stone"), "单层平图地板石头");
      t.check(await isBlock(t, of[0], of[1] + 1, of[2], "minecraft:air"), "单层平图顶部自动留了一层空气");
      t.eq(fs.readdirSync(draftsDir).filter((f) => f.endsWith(".json")).length, 5, "恰好 5 个草稿文件");

      // 已导入成功 / 已有草稿的行，手动 mapretry 不重复下载、不产生新文件
      const hitsDoneBefore = hits["/map.json"] || 0;
      const hitsDraftBefore = hits["/course.schem"] || 0;
      const mRetryDone = await h.ask(`parkour mapretry ${jsonUrl}`, /已经导入成功，不需要重试/, 5000);
      t.check(/已经导入成功，不需要重试/.test(mRetryDone.text), `已完成的行 mapretry 被挡住（${mRetryDone.text}）`);
      const mRetryDraft = await h.ask(`parkour mapretry ${courseUrl}`, /已经有草稿在等待设置起终点，不需要重试/, 5000);
      t.check(/已经有草稿在等待设置起终点，不需要重试/.test(mRetryDraft.text), `草稿行 mapretry 被挡住（${mRetryDraft.text}）`);
      await sleep(1200);
      t.eq(hits["/map.json"] || 0, hitsDoneBefore, "已完成的行 mapretry 不重新下载");
      t.eq(hits["/course.schem"] || 0, hitsDraftBefore, "草稿行 mapretry 不重新下载");
      t.eq(fs.readdirSync(draftsDir).filter((f) => f.endsWith(".json")).length, 5, "mapretry 被挡后没有多出草稿/地图文件");
      t.check(!fs.readdirSync(mapsDir).some((f) => f.startsWith("classic_steps_3")), "已完成的行 mapretry 不产生重复地图 imp/后缀文件");

      // 普通玩家看不到草稿
      t.step("普通玩家看不到草稿：list/coords/play/race 都不认");
      const listDraft = (await collect(p, "parkour list", { timeout: 3000, settle: 350 })).join("\n");
      t.check(!listDraft.includes(impCourse) && !listDraft.includes("原版结构") && !listDraft.includes("multi"), "草稿不在 /parkour list 里");
      for (const [cmd, label] of [[`parkour coords ${impCourse}`, "coords"], [`parkour play ${impCourse}`, "play"], [`parkour race ${impCourse}`, "race"]]) {
        const msg = await p.ask(cmd, /找不到|不存在|没有/, 5000);
        t.check(/找不到|不存在|没有/.test(msg.text), `草稿对玩家 ${label} 不可用（${msg.text}）`);
      }

      // ---------- 3. 坏链接/坏文件/格式错误 ----------
      t.step("坏链接/坏文件/太大/未知方块/旧格式/网页/zip/格式错误都给中文错误，文件不变不重试，手动 linkscan 和重试成功");
      const errUrls = [`${base}/missing.schem`, `${base}/bad.json`, `${base}/unknown.schem`, `${base}/big.schem`,
        `${base}/page.html`, `${base}/old.schem`, `${base}/archive.zip`,
        `${base}/bad_varint.schem`, `${base}/tall.schem`, `${base}/stall.schem`,
        `${base}/bad_field.json`, `${base}/bad_litematic.litematic`, badSizeUrl];
      const badLine = "ftp://example.com/x.schem";
      const markH2 = h.mark();
      const markP2 = p.mark();
      fs.writeFileSync(linksFile, lines1.concat(errUrls, ["", badLine]).join("\n") + "\n", "utf8");
      await waitFor(40000, 400, () => {
        const st = readState();
        const allUrls = errUrls.every((u) => { const s = stateForUrl(st, u); return s && s.status === "error" && s.error; });
        const malformed = Object.values(st).some((s) => s.status === "error" && s.line && s.line.includes("ftp://"));
        return allUrls && malformed;
      }, "所有错误链接都有 error 状态");
      const stErr = readState();
      const errOf = (u) => stateForUrl(stErr, u).error || "";
      t.check(/HTTP 404/.test(errOf(errUrls[0])), `404 提示（${errOf(errUrls[0])}）`);
      t.check(/JSON/.test(errOf(errUrls[1])) && /(解析|格式)/.test(errOf(errUrls[1])), `坏 JSON 提示（${errOf(errUrls[1])}）`);
      t.check(/不支持的方块/.test(errOf(errUrls[2])) && /not_a_real_block/.test(errOf(errUrls[2])), `未知方块提示（${errOf(errUrls[2])}）`);
      t.check(/地图太大：121×1×1/.test(errOf(errUrls[3])) && /最大只能 120×200×120/.test(errOf(errUrls[3])), `太大提示（${errOf(errUrls[3])}）`);
      t.check(/网页/.test(errOf(errUrls[4])), `网页提示（${errOf(errUrls[4])}）`);
      t.check(/MCEdit|Sponge/.test(errOf(errUrls[5])), `旧版 .schematic 提示（${errOf(errUrls[5])}）`);
      t.check(/zip|压缩包/.test(errOf(errUrls[6])), `zip 提示（${errOf(errUrls[6])}）`);
      t.check(/数字太长/.test(errOf(errUrls[7])), `畸形 varint 提示（${errOf(errUrls[7])}）`);
      t.check(/地图太高/.test(errOf(errUrls[8])) && /199/.test(errOf(errUrls[8])), `高度 200 层提示（${errOf(errUrls[8])}）`);
      t.check(/下载超时/.test(errOf(errUrls[9])), `发头后卡住 body 触发下载超时（${errOf(errUrls[9])}）`);
      t.check(/JSON 字段格式不对/.test(errOf(errUrls[10])), `JSON 字段类型不对提示（${errOf(errUrls[10])}）`);
      t.check(/Litematic/.test(errOf(errUrls[11])) && /尺寸不合法|太大/.test(errOf(errUrls[11])) && !/java\.|Exception/.test(errOf(errUrls[11])), `极端 litematic 尺寸中文报错（${errOf(errUrls[11])}）`);
      t.check(/Content-Length/.test(errOf(errUrls[12])) && !/java\.|Exception/.test(errOf(errUrls[12])), `非法 Content-Length 中文报错（${errOf(errUrls[12])}）`);
      for (const u of errUrls.slice(7)) {
        const e = errOf(u);
        t.check(!/java\.|Exception|NullPointer/.test(e), `错误信息不含 Java 类名（${e}）`);
      }
      const malformedState = Object.values(readState()).find((s) => s.status === "error" && s.line && s.line.includes("ftp://"));
      t.check(/http/.test(malformedState.error), `格式错误行提示（${malformedState.error}）`);
      const failMsg = await h.waitMsg(/导入失败|格式错误/, 8000, markH2);
      t.check(/导入失败|格式错误/.test(failMsg.text), `管理员收到失败提示（${failMsg.text}）`);
      t.check(!p.msgs.slice(markP2).some((m) => /跑酷导入/.test(m.text)), "普通玩家收不到失败提示");
      await sleep(500);
      const alive = await t.server.cmd("minecraft:execute if entity @a[name=TestPlayer]", /Test passed|Test failed/, 5000);
      t.check(/Test passed/.test(alive), "一堆坏链接后服务器仍正常");
      t.eq(fs.readdirSync(draftsDir).filter((f) => f.endsWith(".json")).length, 5, "坏链接没有多出草稿");

      // 文件不变不自动重试
      const hitBefore = hits["/missing.schem"] || 0;
      await sleep(12000);
      t.eq(hits["/missing.schem"] || 0, hitBefore, "links.txt 没变时失败的链接不会自动重试");
      // 手动 linkscan 重试
      const mScan = h.cmd("parkour linkscan");
      await h.waitMsg(/正在重新检查/, 5000, mScan);
      await waitFor(8000, 300, () => (hits["/missing.schem"] || 0) > hitBefore, "linkscan 重新下载失败的链接");
      t.check((hits["/missing.schem"] || 0) === hitBefore + 1, "手动 linkscan 只重试一次");
      // mapretry 不存在的行
      const mRetryBad = await h.ask("parkour mapretry 99999", /找不到/, 5000);
      t.check(/找不到/.test(mRetryBad.text), `mapretry 不存在的行报错（${mRetryBad.text}）`);

      // 修好 /bad.json 再 linkscan → 重试成功变成地图
      files["/bad.json"] = fixedRetry;
      h.cmd("parkour linkscan");
      await waitFor(15000, 400, () => {
        const s = stateForUrl(readState(), errUrls[1]);
        return s && s.status === "done" && s.mapId === "fixed_retry";
      }, "修好的 bad.json 重试成功");
      const listFixed = (await collect(p, "parkour list", { timeout: 6000, settle: 400, until: (xs) => xs.some((x) => x.includes("fixed_retry")) })).join("\n");
      t.check(listFixed.includes("fixed_retry") && listFixed.includes("修好的图"), "重试成功的 fixed_retry 出现在列表");

      // ---------- 4. GUI：草稿管理页、编辑、快捷栏设置起终点、撤销、保存 ----------
      t.step("管理员 GUI：世界 → 跑酷地图… 列表、草稿子页；失败链接触发重试；已有地图重新设置起终点保留元数据；先玩再编辑后回到玩之前的位置/模式/快捷栏槽位；快捷栏设起终点、撤销、保存");
      await openAdminParkourGui(h);
      let slots = h.slots();
      const draftSlots = slots.filter((s) => /^草稿：/.test(s.name));
      const mapSlots = slots.filter((s) => /^导入地图：/.test(s.name));
      const linkSlots = slots.filter((s) => /^链接：/.test(s.name));
      t.check(draftSlots.length === 5, `管理页列出 5 个草稿（实际 ${draftSlots.length}：${draftSlots.map((s) => s.name).join("、")}）`);
      t.check(mapSlots.some((s) => /链接图/.test(s.name)) && mapSlots.some((s) => /修好的图/.test(s.name)), "管理页列出导入地图");
      t.check(linkSlots.length === 20, `管理页列出全部 20 条链接状态（实际 ${linkSlots.length} 条）`);
      t.check(slots.some((s) => /重新检查链接文件/.test(s.name)), "管理页底部有「重新检查链接文件」按钮");
      const courseSlot = draftSlots.find((s) => /course/.test(s.name));
      t.check(courseSlot && /已移除 3 个危险\/液体方块/.test(courseSlot.lore), `草稿条目显示危险方块警告（${courseSlot && courseSlot.lore}）`);
      const missingSlot = linkSlots.find((s) => /^链接：missing$/.test(s.name));
      t.check(missingSlot && /失败/.test(missingSlot.lore) && /HTTP 404/.test(missingSlot.lore) && /点一下重试这一行/.test(missingSlot.lore), `链接条目显示失败原因和可重试提示（${missingSlot && missingSlot.lore}）`);
      const ftpSlot = linkSlots.find((s) => /ftp:\/\//.test(s.lore));
      t.check(ftpSlot && /^链接：ftp:\/\/example\.com\/x\.schem$/.test(ftpSlot.name) && !/null/.test(ftpSlot.name), `格式错误行名字回退成原行而不是 null（${ftpSlot && ftpSlot.name}）`);
      const badLinkSlot = linkSlots.find((s) => /\/bad\.json/.test(s.lore));
      t.check(badLinkSlot && /完成/.test(badLinkSlot.lore) && /修好的图/.test(badLinkSlot.lore), `重试成功的链接显示完成（${badLinkSlot && badLinkSlot.lore}）`);

      // GUI 里点失败的链接也会重新下载（重试一次后仍 404），并重新打开管理页
      const guiRetryMark = h.mark();
      const hitsBeforeGuiRetry = hits["/missing.schem"] || 0;
      await h.click(missingSlot.slot);
      await waitFor(8000, 250, () => (hits["/missing.schem"] || 0) > hitsBeforeGuiRetry, "GUI 点击失败链接重新下载");
      const guiRetryMsg = await h.waitMsg(/HTTP 404/, 8000, guiRetryMark);
      t.check(/HTTP 404/.test(guiRetryMsg.text), `GUI 重试失败后管理员收到提示（${guiRetryMsg.text}）`);
      await waitFor(6000, 200, () => h.slots().some((s) => /^草稿：原版结构$/.test(s.name)), "GUI 重试后管理页自动刷新");
      const missingAfter = h.slots().find((s) => /^链接：missing$/.test(s.name));
      t.check(missingAfter && /HTTP 404/.test(missingAfter.lore) && /点一下重试这一行/.test(missingAfter.lore), `GUI 重试后仍显示可重试的失败状态（${missingAfter && missingAfter.lore}）`);

      // 已有导入地图「重新设置起终点」：保存后保留 tags/description/time_limit，新起终点立刻生效
      const cFrBefore = await getCoords(t, p, "fixed_retry");
      const frOrigin = [cFrBefore.base.x, cFrBefore.base.y, cFrBefore.base.z];
      t.check(readPlacedOrigin(t, "fixed_retry") != null, "fixed_retry 查询坐标后已放置并记录原点");
      await forceLoad(t, frOrigin, 3, 2);
      await h.click(/^导入地图：修好的图$/);
      await h.waitWindow(/^导入地图 · 修好的图$/);
      const mFrEnter = h.mark();
      await h.click(/^重新设置起终点$/);
      await h.waitMsg(/已进入地图编辑/, 8000, mFrEnter);
      await waitFor(6000, 200, async () => await inWorld(t, "Hachimew", PARKOUR), "重新编辑已有地图时在跑酷世界");
      await tpLocal(t, h, frOrigin, 1, 1, 0, 45, 0);
      let mFr = h.mark(); h.cmd("parkour mapset start");
      await h.waitMsg(/起点已设/, 5000, mFr);
      await tpLocal(t, h, frOrigin, 0, 1, 0, 0, 0);
      mFr = h.mark(); h.cmd("parkour mapset finish");
      await h.waitMsg(/终点已设/, 5000, mFr);
      mFr = h.mark(); h.cmd("parkour mapsave");
      const frSaveMsg = await h.waitMsg(/已更新地图|已保存/, 8000, mFr);
      t.check(/已更新地图/.test(frSaveMsg.text), `已有地图保存提示（${frSaveMsg.text}）`);
      await waitFor(8000, 250, async () => await inWorld(t, "Hachimew", OVERWORLD), "已有地图保存后回主世界");
      await waitFor(4000, 200, () => h.mode === "survival", "已有地图保存后恢复生存模式");
      const savedFr = mapJson("fixed_retry");
      t.eq(JSON.stringify(savedFr.start), "[1,1,0]", "已有地图新起点写入");
      t.eq(JSON.stringify(savedFr.finish), "[0,1,0]", "已有地图新终点写入");
      t.check(Array.isArray(savedFr.tags) && savedFr.tags.includes("测试") && savedFr.tags.includes("导入"), `已有地图保留 tags（${JSON.stringify(savedFr.tags)}）`);
      t.eq(savedFr.description, "重试成功后导入", "已有地图保留 description");
      t.eq(savedFr.time_limit, 75, "已有地图保留 time_limit");
      t.eq(savedFr.name, "修好的图", "已有地图保留名字");
      t.eq(savedFr.difficulty, "进阶", "已有地图保留难度");
      t.check(fs.existsSync(path.join(mapsDir, "fixed_retry.json")) && !fs.existsSync(path.join(draftsDir, "fixed_retry.json")), "重新编辑已有地图不会变成草稿");
      const cFr = await getCoords(t, p, "fixed_retry");
      t.eq(cFr.start.x - cFr.base.x, 1, "新起点 x 立刻生效（coords）");
      t.eq(cFr.finish.x - cFr.base.x, 0, "新终点 x 立刻生效（coords）");

      // 准备快捷栏物品，记录编辑前（玩跑酷前）的位置/模式/选中槽位
      await t.server.cmd("minecraft:item replace entity Hachimew hotbar.0 with minecraft:diamond");
      await t.server.cmd("minecraft:item replace entity Hachimew hotbar.1 with minecraft:apple");
      await sleep(400);
      const invBefore = await hotbarNames(h);
      t.check(/diamond|钻石/i.test(invBefore[0]) && /apple|苹果/i.test(invBefore[1]), `编辑前快捷栏 0/1 放了钻石和苹果（${invBefore.slice(0, 2).join(" / ")}）`);
      const prePlayHome = { x: h.pos.x, y: h.pos.y, z: h.pos.z };
      const prePlayMode = h.mode;
      t.eq(prePlayMode, "survival", "玩跑酷前是生存模式");
      // 管理员先玩 classic_steps_2，再直接开始编辑别的草稿：保存后应回到玩之前的主世界位置
      await playAndWait(t, h, "classic_steps_2", cJson);
      await waitFor(3000, 150, () => h.mode === "adventure", "管理员玩跑酷时是冒险模式");
      h.bot.setQuickBarSlot(3);
      await sleep(200);
      await openAdminParkourGui(h);
      await h.click(/^草稿：原版结构$/);
      await h.waitWindow(/^草稿 · 原版结构$/);
      slots = h.slots();
      t.check(slots.some((s) => /^开始设置起终点$/.test(s.name)) && slots.some((s) => /^取消导入$/.test(s.name)), "草稿子页有开始设置起终点/取消导入");
      const mEnter = h.mark();
      await h.click(/^开始设置起终点$/);
      const editMsg = await h.waitMsg(/已进入地图编辑/, 8000, mEnter);
      t.check(/原版结构/.test(editMsg.text), `进入编辑提示（${editMsg.text}）`);
      await waitFor(6000, 200, async () => await inWorld(t, "Hachimew", PARKOUR), "编辑时 Hachimew 在跑酷世界");
      await waitFor(4000, 150, () => h.mode === "adventure", "编辑时仍是冒险模式");
      t.check(Math.hypot(h.pos.x - (os[0] + 2.0), h.pos.z - (os[2] + 1.5)) < 2.5, `编辑时传送到地图中间上方（${h.pos.x.toFixed(1)},${h.pos.y.toFixed(1)},${h.pos.z.toFixed(1)}）`);
      const hb = await hotbarNames(h);
      const wantHotbar = [/设起点（右键脚下）/, /加检查点（右键脚下）/, /设终点（右键脚下）/, /撤销上一个/, /保存地图/, /取消导入/];
      wantHotbar.forEach((re, i) => t.check(re.test(hb[i]), `编辑快捷栏第 ${i} 格是 ${re}（实际 ${hb[i]}）`));
      try {
        const ab = await t.server.cmd("minecraft:data get entity Hachimew abilities", /has the following entity data|Found no elements|No entity/i, 5000);
        t.note(`编辑中 abilities：${ab.slice(0, 160)}`);
        if (/mayfly/i.test(ab)) t.check(/mayfly:\s*1b/.test(ab), "编辑中允许临时飞行（mayfly=1b）");
      } catch (e) { t.note(`abilities 查询没输出：${e.message.slice(0, 80)}`); }

      // 设起点（局部 5,1,1，朝向 90）
      await tpLocal(t, h, os, 5, 1, 1, 90, 0);
      let mm = h.mark();
      await useSlot(h, 0);
      let msg = await h.waitMsg(/起点已设/, 5000, mm);
      t.check(/5,1,1/.test(msg.text), `快捷栏右键设起点（${msg.text}）`);
      t.eq(JSON.stringify(draftJson(impStruct).start), "[5,1,1]", "草稿进度立刻写入 start");
      t.eq(Math.round(draftJson(impStruct).spawn_yaw), 90, "起点记下当前朝向 spawn_yaw=90");

      // 加两个检查点再撤销一个，再加回来
      await tpLocal(t, h, os, 0, 1, 1, 0, 0);
      mm = h.mark(); await useSlot(h, 1);
      msg = await h.waitMsg(/检查点 #1/, 5000, mm);
      t.check(/0,1,1/.test(msg.text), `加检查点 #1（${msg.text}）`);
      await tpLocal(t, h, os, 2, 1, 0, 0, 0);
      mm = h.mark(); await useSlot(h, 1);
      msg = await h.waitMsg(/检查点 #2/, 5000, mm);
      t.check(/2,1,0/.test(msg.text), `加检查点 #2（${msg.text}）`);
      mm = h.mark(); await useSlot(h, 3);
      msg = await h.waitMsg(/撤销上一个检查点/, 5000, mm);
      t.check(/还剩 1/.test(msg.text), `撤销上一个检查点（${msg.text}）`);
      t.eq(draftJson(impStruct).checkpoints.length, 1, "草稿文件里撤销后剩 1 个检查点");
      await tpLocal(t, h, os, 2, 1, 0, 0, 0);
      mm = h.mark(); await useSlot(h, 1);
      await h.waitMsg(/检查点 #2/, 5000, mm);

      // 覆盖起点然后撤销 → 回到 2,1,0 和朝向 90
      await tpLocal(t, h, os, 0, 1, 1, 0, 0);
      mm = h.mark(); await useSlot(h, 0);
      await h.waitMsg(/起点已设.*0,1,1/, 5000, mm);
      mm = h.mark(); await useSlot(h, 3);
      msg = await h.waitMsg(/撤销起点/, 5000, mm);
      t.check(/5,1,1/.test(msg.text), `撤销起点回到上一个起点（${msg.text}）`);
      t.eq(JSON.stringify(draftJson(impStruct).start), "[5,1,1]", "撤销后草稿起点回到 5,1,1");
      t.eq(Math.round(draftJson(impStruct).spawn_yaw), 90, "撤销起点恢复原朝向");

      // 非法位置：超出地图范围（关掉客户端物理，别让 bot 掉回地面）、脚下不是空气（站在箱子里，脚所在格是箱子）
      h.bot.physicsEnabled = false;
      await tpLocal(t, h, os, 0, 3, 0, 0, 0);
      mm = h.mark(); await useSlot(h, 2);
      msg = await h.waitMsg(/不在地图范围内/, 5000, mm);
      t.check(/不在地图范围内/.test(msg.text), `范围外设终点被拒（${msg.text}）`);
      t.eq(draftJson(impStruct).finish, undefined, "被拒后草稿终点仍为空");
      h.bot.physicsEnabled = true;
      await tpLocal(t, h, os, 0, 1, 0, 0, 0);
      mm = h.mark(); await useSlot(h, 2);
      msg = await h.waitMsg(/不是空气/, 5000, mm);
      t.check(/不是空气/.test(msg.text), `脚下不是空气时被拒（${msg.text}）`);

      // 设终点（局部 5,1,0）并保存
      await tpLocal(t, h, os, 5, 1, 0, 0, 0);
      mm = h.mark(); await useSlot(h, 2);
      msg = await h.waitMsg(/终点已设/, 5000, mm);
      t.check(/5,1,0/.test(msg.text), `设终点（${msg.text}）`);
      mm = h.mark(); await useSlot(h, 4);
      msg = await h.waitMsg(/已保存.*可以玩|已保存/, 8000, mm);
      t.check(/原版结构/.test(msg.text), `保存地图提示（${msg.text}）`);
      await waitFor(8000, 250, async () => await inWorld(t, "Hachimew", OVERWORLD), "保存后 Hachimew 回到主世界");
      await waitFor(4000, 200, () => nearPos(h.pos, prePlayHome), "保存后回到玩跑酷之前的主世界位置");
      await waitFor(4000, 200, () => h.mode === prePlayMode, "保存后恢复玩跑酷之前的生存模式");
      await waitFor(4000, 150, () => h.bot.quickBarSlot === 3, "保存后恢复编辑前选中的快捷栏槽位 3");
      const invAfter = await hotbarNames(h);
      for (let i = 0; i < 6; i++) t.eq(invAfter[i], invBefore[i], `保存后快捷栏第 ${i} 格原样恢复`);
      t.check(!fs.existsSync(path.join(draftsDir, impStruct + ".json")), "保存后草稿文件删除");
      t.check(fs.existsSync(path.join(mapsDir, impStruct + ".json")), "保存后写出 maps/<id>.json");
      const savedStruct = mapJson(impStruct);
      t.eq(savedStruct.id, impStruct, "保存的地图 id 沿用草稿 id");
      t.eq(savedStruct.name, "原版结构", "保存的地图名字正确");
      t.eq(savedStruct.difficulty, "高手", "保存的地图难度正确");
      t.eq(JSON.stringify(savedStruct.start), "[5,1,1]", "保存的起点正确");
      t.eq(JSON.stringify(savedStruct.checkpoints), "[[0,1,1],[2,1,0]]", "保存的检查点顺序正确");
      t.eq(JSON.stringify(savedStruct.finish), "[5,1,0]", "保存的终点正确");
      t.eq(Math.round(savedStruct.spawn_yaw), 90, "保存的 spawn_yaw=90");
      t.check(Array.isArray(savedStruct.tags) && savedStruct.tags.includes("导入"), "保存的地图带导入标签");
      t.check(JSON.stringify(readPlacedOrigin(t, impStruct)) === JSON.stringify(os), "保存后原点不变");
      t.check(await isBlock(t, os[0] + 1, os[1] + 1, os[2], "minecraft:oak_stairs[facing=west,half=top]"), "保存后方块保持原样");
      t.eq(stateForUrl(readState(), structureUrl).status, "done", "保存后对应链接状态变为 done");
      const listStruct = (await collect(p, "parkour list", { timeout: 6000, settle: 400, until: (xs) => xs.some((x) => x.includes(impStruct)) })).join("\n");
      t.check(listStruct.includes(impStruct) && listStruct.includes("原版结构") && listStruct.includes("高手"), "保存后的地图立刻出现在 /parkour list");

      // 玩家单人通关保存的地图记 PB
      t.step("保存后的地图立刻可玩：玩家单人通关记 PB；有人玩时不能删；GUI 删除清方块/原点/记录且不影响相邻地图");
      const cStruct = await getCoords(t, p, impStruct);
      await playAndWait(t, p, impStruct, cStruct);
      const finStruct = await runRoute(t, p, cStruct);
      t.check(/完成|用时/.test(finStruct.text), `imp_nbt 单人完成（${finStruct.text}）`);
      t.check(await pbContains(t, p, impStruct), "PB 出现 imp_nbt 记录");
      // 还在会话里：删除应被拒绝
      const mBusy = await h.ask(`parkour mapdelete ${impStruct}`, /有人正在玩/, 5000);
      t.check(/有人正在玩/.test(mBusy.text), `有人正在玩时拒绝删除（${mBusy.text}）`);
      await leaveToHome(t, p, homeP);

      // GUI 删除
      await openAdminParkourGui(h);
      await h.click(/^导入地图：原版结构$/);
      await h.waitWindow(/^导入地图 · 原版结构$/);
      slots = h.slots();
      t.check(slots.some((s) => /^重新设置起终点$/.test(s.name)) && slots.some((s) => /^删除地图$/.test(s.name)), "导入地图子页有重新设置起终点/删除地图");
      await h.click(/^删除地图$/);
      await h.waitWindow(/删除导入地图「原版结构」/);
      const mDel = h.mark();
      await h.click(/^确定$/);
      const delMsg = await h.waitMsg(/已删除导入地图「原版结构」/, 8000, mDel);
      t.check(/已删除/.test(delMsg.text), `GUI 删除地图提示（${delMsg.text}）`);
      await sleep(600);
      closeGui(h);
      t.check(!fs.existsSync(path.join(mapsDir, impStruct + ".json")), "删除后地图文件没了");
      t.check(readPlacedOrigin(t, impStruct) == null, "删除后原点记录没了");
      t.check(await isBlock(t, os[0], os[1], os[2], "minecraft:air"), "删除后草稿/地图方块清空（原点）");
      t.check(await isBlock(t, os[0] + 1, os[1] + 1, os[2], "minecraft:air"), "删除后箱子/楼梯位置清空");
      t.check(!(await collect(p, "parkour pb", { timeout: 2000, settle: 350 })).some((x) => x.includes(impStruct)), "删除后成绩记录没了");
      t.check(!fs.readFileSync(path.join(t.server.dir, "plugins", "MiniWorld", "parkour.yml"), "utf8").includes(impStruct), "parkour.yml 里不再有这张图的记录");
      t.check(!(await collect(p, "parkour list", { timeout: 3000, settle: 350 })).join("\n").includes(impStruct), "删除后列表里没有这张图");
      const delState = stateForUrl(readState(), structureUrl);
      t.eq(delState.status, "error", "删除地图后对应链接状态变成 error（不再假装还是 done）");
      t.check(/地图已删除/.test(delState.error), `删除地图后的状态写明地图已删除（${delState.error}）`);
      await openAdminParkourGui(h);
      const staleSlot = h.slots().find((s) => /^链接：/.test(s.name) && /\/structure\.nbt/.test(s.lore));
      t.check(staleSlot && /地图已删除/.test(staleSlot.lore) && /点一下重新导入|点一下重试这一行/.test(staleSlot.lore), `GUI 里已删除地图的链接显示可重试（${staleSlot && staleSlot.lore}）`);
      closeGui(h);
      // 手动 mapretry 重新下载、重新生成草稿
      let mStale = h.mark(); h.cmd(`parkour mapretry ${structureUrl}`);
      await h.waitMsg(/正在重新下载/, 5000, mStale);
      await waitFor(15000, 400, () => {
        const st = stateForUrl(readState(), structureUrl);
        return st && st.status === "draft" && st.mapId === impStruct && readPlacedOrigin(t, impStruct) != null;
      }, "已删除地图的链接重新导入成草稿");
      const osNew = readPlacedOrigin(t, impStruct);
      await forceLoad(t, osNew, 6, 3);
      t.check(await isBlock(t, osNew[0], osNew[1], osNew[2], "minecraft:stone"), "重新导入的草稿地板石头放好");
      t.check(await isBlock(t, osNew[0] + 1, osNew[1] + 1, osNew[2], "minecraft:oak_stairs[facing=west,half=top]"), "重新导入的草稿楼梯状态正确");
      const reStructDraft = draftJson(impStruct);
      t.check(!reStructDraft.start && !reStructDraft.finish, "重新导入的是全新草稿（起终点为空）");
      const listNeighbor = (await collect(p, "parkour list", { timeout: 3000, settle: 350 })).join("\n");
      t.check(listNeighbor.includes("classic_steps_2") && listNeighbor.includes("经典台阶"), "删除地图不影响相邻的导入图和内置图");
      t.eq(JSON.stringify(readPlacedOrigin(t, "classic_steps_2")), JSON.stringify(baseJson), "相邻导入图原点不变");
      t.check(await isBlock(t, baseJson[0] + 4, baseJson[1], baseJson[2], "minecraft:oak_stairs[facing=east,half=bottom]"), "相邻导入图方块完好");
      // 内置图不能编辑/删除
      const mBuiltinEdit = await h.ask("parkour mapedit classic_steps", /内置地图不能编辑/, 5000);
      t.check(/内置地图不能编辑/.test(mBuiltinEdit.text), `内置地图不能编辑（${mBuiltinEdit.text}）`);
      const mBuiltinDel = await h.ask("parkour mapdelete classic_steps", /内置地图不能删除/, 5000);
      t.check(/内置地图不能删除/.test(mBuiltinDel.text), `内置地图不能删除（${mBuiltinDel.text}）`);

      // ---------- 5. 命令流程：litematic 草稿 → 命令设置并保存 → 玩家通关 → 命令删除 ----------
      t.step("命令流程：parkour mapedit/mapset/mapsave 编辑保存 litematic 草稿；玩家通关后 mapdelete 清干净");
      mm = h.cmd(`parkour mapedit ${impLite}`);
      msg = await h.waitMsg(/已进入地图编辑/, 8000, mm);
      t.check(/multi/.test(msg.text), `命令进入编辑（${msg.text}）`);
      await waitFor(6000, 200, async () => await inWorld(t, "Hachimew", PARKOUR), "命令编辑时在跑酷世界");
      // 还没设终点就保存 → 报错
      await tpLocal(t, h, ol, 2, 1, 0, -45, 0);
      mm = h.mark(); h.cmd("parkour mapset start");
      await h.waitMsg(/起点已设/, 5000, mm);
      const mEarlySave = await h.ask("parkour mapsave", /还没设好起点和终点/, 5000);
      t.check(/还没设好起点和终点/.test(mEarlySave.text), `没设终点不能保存（${mEarlySave.text}）`);
      await tpLocal(t, h, ol, 7, 1, 1, 0, 0);
      mm = h.mark(); h.cmd("parkour mapset cp");
      await h.waitMsg(/检查点 #1/, 5000, mm);
      await tpLocal(t, h, ol, 10, 1, 2, 0, 0);
      mm = h.mark(); h.cmd("parkour mapset finish");
      await h.waitMsg(/终点已设/, 5000, mm);
      mm = h.mark(); h.cmd("parkour mapsave");
      await h.waitMsg(/已保存.*可以玩|已保存/, 8000, mm);
      await waitFor(8000, 250, async () => await inWorld(t, "Hachimew", OVERWORLD), "命令保存后回到主世界");
      t.check(!fs.existsSync(path.join(draftsDir, impLite + ".json")), "命令保存后草稿删除");
      const savedLite = mapJson(impLite);
      t.eq(JSON.stringify(savedLite.start), "[2,1,0]", "litematic 地图起点记录");
      t.eq(JSON.stringify(savedLite.checkpoints), "[[7,1,1]]", "litematic 地图检查点记录");
      t.eq(JSON.stringify(savedLite.finish), "[10,1,2]", "litematic 地图终点记录");
      t.eq(Math.round(savedLite.spawn_yaw), -45, "litematic 地图 spawn_yaw=-45");
      t.eq(savedLite.name, "multi", "litematic 地图名 multi");
      t.check(await isBlock(t, ol[0] + 8, ol[1] + 1, ol[2] + 2, "minecraft:gold_block"), "litematic 保存后金块仍在");

      const cLite = await getCoords(t, p, impLite);
      await playAndWait(t, p, impLite, cLite);
      const finLite = await runRoute(t, p, cLite);
      t.check(/完成|用时/.test(finLite.text), `litematic 地图单人完成（${finLite.text}）`);
      t.check(await pbContains(t, p, impLite), "litematic 地图 PB 已记录");
      await leaveToHome(t, p, homeP);

      mm = h.mark(); h.cmd(`parkour mapdelete ${impLite}`);
      const del2 = await h.waitMsg(/已删除导入地图「multi」/, 8000, mm);
      t.check(/已删除/.test(del2.text), `命令删除地图（${del2.text}）`);
      t.check(!fs.existsSync(path.join(mapsDir, impLite + ".json")), "命令删除后地图文件删除");
      t.check(readPlacedOrigin(t, impLite) == null, "命令删除后原点记录删除");
      t.check(await isBlock(t, ol[0] + 8, ol[1] + 1, ol[2] + 2, "minecraft:air"), "命令删除后金块位置清空");
      t.check(await isBlock(t, ol[0], ol[1], ol[2], "minecraft:air"), "命令删除后地板清空");
      t.check(!(await pbContains(t, p, impLite, 1500)), "命令删除后 PB 记录清除");
      t.check(JSON.stringify(readPlacedOrigin(t, "classic_steps_2")) === JSON.stringify(baseJson), "命令删除后相邻地图原点不变");

      // 单层平图草稿：补出的顶层空气可以设起点和终点，保存后仍是 6×2×1
      t.step("单层平图草稿：顶部补空气层可设起点/终点并保存成地图");
      await forceLoad(t, of, 6, 2);
      mm = h.cmd(`parkour mapedit ${impFlat}`);
      await h.waitMsg(/已进入地图编辑/, 8000, mm);
      await waitFor(6000, 200, async () => await inWorld(t, "Hachimew", PARKOUR), "单层平图编辑时在跑酷世界");
      await tpLocal(t, h, of, 0, 1, 0, 0, 0);
      mm = h.mark(); h.cmd("parkour mapset start");
      await h.waitMsg(/起点已设/, 5000, mm);
      await tpLocal(t, h, of, 5, 1, 0, 0, 0);
      mm = h.mark(); h.cmd("parkour mapset finish");
      await h.waitMsg(/终点已设/, 5000, mm);
      mm = h.mark(); h.cmd("parkour mapsave");
      await h.waitMsg(/已保存.*可以玩|已保存/, 8000, mm);
      await waitFor(8000, 250, async () => await inWorld(t, "Hachimew", OVERWORLD), "单层平图保存后回主世界");
      const savedFlat = mapJson(impFlat);
      t.eq(JSON.stringify(savedFlat.size), "[6,2,1]", "单层平图保存后仍为 6×2×1");
      t.eq(JSON.stringify(savedFlat.start), "[0,1,0]", "单层平图起点记录");
      t.eq(JSON.stringify(savedFlat.finish), "[5,1,0]", "单层平图终点记录");
      t.eq(savedFlat.layers.length, 2, "单层平图保存后有两层（地板 + 顶层空气）");
      t.check(savedFlat.layers[1].join("") === "......", "保存后顶层仍全是空气");
      t.check(await isBlock(t, of[0], of[1] + 1, of[2], "minecraft:air"), "单层平图顶部空气方块保留");
      t.check(await isBlock(t, of[0], of[1], of[2], "minecraft:stone"), "单层平图地板保留");
      const cFlat = await getCoords(t, p, impFlat);
      t.eq(JSON.stringify([cFlat.start.x - cFlat.base.x, cFlat.start.y - cFlat.base.y, cFlat.start.z - cFlat.base.z]), "[0,1,0]", "单层平图 coords 起点正确");
      t.eq(JSON.stringify([cFlat.finish.x - cFlat.base.x, cFlat.finish.y - cFlat.base.y, cFlat.finish.z - cFlat.base.z]), "[5,1,0]", "单层平图 coords 终点正确");

      // ---------- 6. 管理员模式关闭自动退出编辑；命令取消导入（两次确认） ----------
      t.step("编辑中关闭管理模式自动退出编辑并恢复；重新编辑后 parkour mapcancel + jh ok 取消导入，清方块/原点/草稿");
      const prePlayA = { x: h.pos.x, y: h.pos.y, z: h.pos.z };
      await playAndWait(t, h, "classic_steps_2", cJson);
      await waitFor(3000, 150, () => h.mode === "adventure", "关闭管理模式前管理员正在玩跑酷（冒险模式）");
      const invBefore2 = await hotbarNames(h);
      mm = h.cmd(`parkour mapedit ${impCourse}`);
      await h.waitMsg(/已进入地图编辑/, 8000, mm);
      await waitFor(6000, 200, async () => await inWorld(t, "Hachimew", PARKOUR), "再次进入编辑");
      const mOff = h.mark();
      await adminOff(t, h);
      const offMsg = await h.waitMsg(/管理模式已关闭.*已退出地图编辑/, 8000, mOff);
      t.check(/已退出地图编辑/.test(offMsg.text), `关闭管理模式自动退出编辑（${offMsg.text}）`);
      await waitFor(8000, 250, async () => await inWorld(t, "Hachimew", OVERWORLD), "退出编辑后回主世界");
      await waitFor(4000, 200, () => h.mode === "survival", "退出编辑后恢复生存模式");
      await waitFor(4000, 200, () => nearPos(h.pos, prePlayA), "关闭管理模式退出编辑后回到玩跑酷之前的位置");
      const invAfter2 = await hotbarNames(h);
      for (let i = 0; i < 6; i++) t.eq(invAfter2[i], invBefore2[i], `退出编辑快捷栏第 ${i} 格恢复`);
      t.check(fs.existsSync(path.join(draftsDir, impCourse + ".json")), "退出编辑后草稿还在");
      t.check(await isBlock(t, oc[0], oc[1], oc[2], "minecraft:stone"), "退出编辑后草稿方块还在");

      await adminOn(t, h);
      const prePlayB = { x: h.pos.x, y: h.pos.y, z: h.pos.z };
      await playAndWait(t, h, "classic_steps_2", cJson);
      await waitFor(3000, 150, () => h.mode === "adventure", "取消导入前管理员正在玩跑酷（冒险模式）");
      const invBefore3 = await hotbarNames(h);
      mm = h.cmd(`parkour mapedit ${impCourse}`);
      await h.waitMsg(/已进入地图编辑/, 8000, mm);
      await waitFor(6000, 200, async () => await inWorld(t, "Hachimew", PARKOUR), "取消前再次进入编辑");
      await tpLocal(t, h, oc, 0, 1, 0, 0, 0);
      mm = h.mark(); h.cmd("parkour mapset start");
      await h.waitMsg(/起点已设/, 5000, mm);
      t.eq(JSON.stringify(draftJson(impCourse).start), "[0,1,0]", "取消前进度已写入草稿");
      const mCancel = h.cmd("parkour mapcancel");
      await h.waitMsg(/确认：取消导入「course」/, 5000, mCancel);
      mm = h.mark(); h.cmd("jh ok");
      const cancelMsg = await h.waitMsg(/已取消导入「course」/, 8000, mm);
      t.check(/已取消导入/.test(cancelMsg.text), `命令取消导入（${cancelMsg.text}）`);
      await waitFor(8000, 250, async () => await inWorld(t, "Hachimew", OVERWORLD), "取消导入后回主世界");
      await waitFor(4000, 200, () => h.mode === "survival", "取消导入后恢复生存");
      await waitFor(4000, 200, () => nearPos(h.pos, prePlayB), "取消导入后回到玩跑酷之前的位置");
      const invAfter3 = await hotbarNames(h);
      for (let i = 0; i < 6; i++) t.eq(invAfter3[i], invBefore3[i], `取消导入后快捷栏第 ${i} 格恢复`);
      t.check(!fs.existsSync(path.join(draftsDir, impCourse + ".json")), "取消导入后草稿文件删除");
      t.check(readPlacedOrigin(t, impCourse) == null, "取消导入后原点记录删除");
      t.check(await isBlock(t, oc[0], oc[1], oc[2], "minecraft:air"), "取消导入后草稿方块全部清空（原点）");
      t.check(await isBlock(t, oc[0] + 1, oc[1] + 1, oc[2], "minecraft:air"), "取消导入后草稿方块全部清空（楼梯）");
      t.check(await isBlock(t, oc[0], oc[1] + 2, oc[2] + 2, "minecraft:air"), "取消导入后草稿方块全部清空（脚手架）");
      t.check(!fs.existsSync(path.join(mapsDir, impCourse + ".json")), "取消导入不产生地图文件");
      const cancelSt = stateForUrl(readState(), courseUrl);
      t.eq(cancelSt.status, "error", "取消草稿后链接状态变成 error（不再假装还是草稿）");
      t.check(/草稿已取消/.test(cancelSt.error), `取消草稿后的状态写明草稿已取消（${cancelSt.error}）`);

      // 文件不变时正常 10 秒轮询不会自动重新下载已取消的草稿
      const hitsCourseCancel = hits["/course.schem"] || 0;
      await sleep(12000);
      t.eq(hits["/course.schem"] || 0, hitsCourseCancel, "links.txt 没变时 10 秒轮询不会自动重新下载已取消的草稿");
      // 改一下 links.txt（changed 扫描）→ 已取消的链接自动重新导入成草稿
      fs.appendFileSync(linksFile, "# 触发 changed 扫描\n", "utf8");
      await waitFor(15000, 400, () => {
        const st = stateForUrl(readState(), courseUrl);
        return st && st.status === "draft" && st.mapId === impCourse && readPlacedOrigin(t, impCourse) != null;
      }, "links.txt 改动后已取消的草稿重新导入");
      const ocNew = readPlacedOrigin(t, impCourse);
      t.check(ocNew != null && fs.existsSync(path.join(draftsDir, impCourse + ".json")), "重新导入后草稿文件和原点重现");
      await forceLoad(t, ocNew, 4, 4);
      t.check(await isBlock(t, ocNew[0], ocNew[1], ocNew[2], "minecraft:stone"), "重新导入后地板石头放回");
      t.check(await isBlock(t, ocNew[0], ocNew[1] + 2, ocNew[2] + 2, "minecraft:scaffolding[bottom=true]"), "重新导入后脚手架状态正确");
      const reCourseDraft = draftJson(impCourse);
      t.check(!reCourseDraft.start && !reCourseDraft.finish, "重新导入的 course 是全新草稿");

      // ---------- 7. GUI 取消 legacy_v2 草稿 ----------
      t.step("管理员 GUI 草稿子页取消导入（确认后清方块、删原点、删草稿）");
      await openAdminParkourGui(h);
      await h.click(/^草稿：legacy_v2$/);
      await h.waitWindow(/^草稿 · legacy_v2$/);
      await h.click(/^取消导入$/);
      await h.waitWindow(/取消导入「legacy_v2」/);
      const mCancel2 = h.mark();
      await h.click(/^确定$/);
      const cancelMsg2 = await h.waitMsg(/已取消导入「legacy_v2」/, 8000, mCancel2);
      t.check(/已取消导入/.test(cancelMsg2.text), `GUI 取消导入（${cancelMsg2.text}）`);
      await sleep(500);
      await waitFor(6000, 200, async () => await inWorld(t, "Hachimew", OVERWORLD), "GUI 取消后回主世界");
      t.check(!fs.existsSync(path.join(draftsDir, impV2 + ".json")), "GUI 取消后草稿文件删除");
      t.check(readPlacedOrigin(t, impV2) == null, "GUI 取消后原点删除");
      t.check(await isBlock(t, ov[0], ov[1], ov[2], "minecraft:air"), "GUI 取消后方块清空");
      t.check(!(await collect(p, "parkour list", { timeout: 2500, settle: 350 })).join("\n").includes(impV2), "取消的草稿没变成地图");
      const v2CancelSt = stateForUrl(readState(), v2Url);
      t.eq(v2CancelSt.status, "error", "GUI 取消后链接状态变成 error");
      t.check(/草稿已取消/.test(v2CancelSt.error), `GUI 取消后的状态写明草稿已取消（${v2CancelSt.error}）`);
      await sleep(400);
      closeGui(h);

      // GUI 里点已取消草稿对应的链接：重新导入成草稿（只下载一次），方块放回
      await openAdminParkourGui(h);
      const v2LinkSlot = h.slots().find((s) => /^链接：/.test(s.name) && /\/legacy_v2\.schem/.test(s.lore));
      t.check(v2LinkSlot && /草稿已取消/.test(v2LinkSlot.lore) && /点一下重新导入|点一下重试这一行/.test(v2LinkSlot.lore), `GUI 里已取消草稿的链接显示可重试（${v2LinkSlot && v2LinkSlot.lore}）`);
      const hitsV2Before = hits["/legacy_v2.schem"] || 0;
      await h.click(v2LinkSlot.slot);
      await waitFor(10000, 300, () => {
        const st = stateForUrl(readState(), v2Url);
        return (hits["/legacy_v2.schem"] || 0) > hitsV2Before && st && st.status === "draft" && st.mapId === impV2 && readPlacedOrigin(t, impV2) != null;
      }, "GUI 点击已取消草稿的链接重新导入");
      t.eq(hits["/legacy_v2.schem"] || 0, hitsV2Before + 1, "GUI 重试已取消草稿只下载一次");
      const ovNew = readPlacedOrigin(t, impV2);
      t.check(fs.existsSync(path.join(draftsDir, impV2 + ".json")), "GUI 重试后重新生成草稿文件");
      await forceLoad(t, ovNew, 2, 3);
      t.check(await isBlock(t, ovNew[0], ovNew[1], ovNew[2], "minecraft:stone"), "GUI 重试后方块石头放回");
      t.check(await isBlock(t, ovNew[0], ovNew[1] + 1, ovNew[2], "minecraft:oak_planks"), "GUI 重试后方块木板放回");
      closeGui(h);

      // ---------- 8. 清理：删除剩余导入地图 ----------
      t.step("清理：删除 fixed_retry 和 classic_steps_2，不影响内置地图；结束本地 HTTP 服务器");
      for (const [id, name] of [["fixed_retry", "修好的图"], ["classic_steps_2", "链接图"], [impFlat, "flat"]]) {
        if (await inWorld(t, "Hachimew", OVERWORLD) === false) break;
        mm = h.mark(); h.cmd(`parkour mapdelete ${id}`);
        await h.waitMsg(new RegExp(`已删除导入地图「${name}」`), 8000, mm);
        t.check(!fs.existsSync(path.join(mapsDir, id + ".json")), `${id} 地图文件删除`);
        t.check(readPlacedOrigin(t, id) == null, `${id} 原点删除`);
      }
      t.check(await isBlock(t, baseJson[0], baseJson[1], baseJson[2], "minecraft:air"), "classic_steps_2 方块清空");
      t.check(await isBlock(t, of[0], of[1], of[2], "minecraft:air"), "单层平图方块清空");
      const listEnd = (await collect(p, "parkour list", { timeout: 5000, settle: 400, until: (xs) => xs.some((x) => x.includes("classic_steps")) })).join("\n");
      t.check(!listEnd.includes("classic_steps_2") && !listEnd.includes("fixed_retry") && !listEnd.includes("imp_"), "导入的地图已全部删除");
      t.check(listEnd.includes("经典台阶") && listEnd.includes("sakura_steps"), "内置地图仍在（至少 20 张中的代表）");
      t.check(!fs.readFileSync(path.join(t.server.dir, "plugins", "MiniWorld", "parkour.yml"), "utf8").includes("classic_steps_2"), "classic_steps_2 的成绩记录清掉");

      // 还原链接文件，别影响后续
      await t.server.cmd("minecraft:execute in minecraft:parkour run minecraft:forceload remove all", /force|chunk|marked|loaded|removed/i, 5000).catch(() => {});
      fs.writeFileSync(linksFile, "# 测试结束，链接已清空\n", "utf8");
      await adminOff(t, h);
      await resetPlayer(t, "TestPlayer");
      await resetPlayer(t, "Hachimew");
      t.note("未覆盖：真实外部网络/超时/重定向与 Content-Encoding gzip 下载、重启后草稿与进度恢复、跑酷世界被删重建后草稿重放、真实客户端原生 Dialog、断线时退出编辑（仅验证了下线与关闭管理模式路径中的一部分）");
    } finally {
      for (const s of sockets) { try { s.destroy(); } catch {} }
      await Promise.all([
        new Promise((resolve) => server.close(resolve)),
        new Promise((resolve) => rawServer.close(resolve)),
      ]);
    }
  },
};
