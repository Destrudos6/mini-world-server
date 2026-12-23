// 跑酷世界：
//   1) /parkour list 列出仓库里全部地图（读 parkour/maps/*.json，含新增 8 张）、
//      /parkour info 输出 map 详情（classic_steps 与新图 sakura_steps）、/parkour coords 新图；
//   2) 单人通关 classic_steps：传送到 parkour 世界起点并切冒险模式、冒险模式挖不动方块、
//      按顺序过检查点、终点完成并记录 PB、更慢的第二次不覆盖 PB、/parkour leave 回到原位置；
//   3) 练习模式 practice 不记 PB（ladder_climb），随后单人跑才记 PB；
//   4) 双人竞速 two_lane_race：开房/加入、房主 start 后约 3 秒倒计时传送到起点、
//      先完成者第一、全部完成后广播名次、两人 leave；
//   5) /parkour top 有输出；/parkour coords 不存在的图报错且服务器正常。
//
// 依赖的插件输出（都按宽松关键词匹配，核心实现需对齐）：
//   - /parkour coords <id>：一行 `coords <id> base x y z start x y z finish x y z checkpoints x y z;x y z`（无检查点写 -）
//   - 检查点提示：聊天/动作栏/标题含「检查点」
//   - 完成提示：聊天/动作栏/标题含「完成」或「用时」
//   - /parkour pb、/parkour list：每张图的行里含地图 id（和时间数字）
//   - 开房/加入提示：含「房间」「等待」「创建」「加入」之一
//   - 竞速结束名次广播：含「名次」「排名」「最终」「结束」「结算」「成绩」之一，且含两名玩家名字；
//     TestPlayer 排第一的行含「第 1」「第一名」「冠军」或「1. TestPlayer」
//   - 不存在的图：/parkour coords 提示含「不存在」「找不到」「没有」「无效」「未知」「错误」之一
import fs from "node:fs";
import path from "node:path";
import vec3 from "vec3";
import { sleep } from "../harness/util.mjs";
import { resetPlayer, tp } from "./_lib.mjs";

const { Vec3 } = vec3;

const PARKOUR = "minecraft:parkour";
const OVERWORLD = "minecraft:overworld";
const MAPS_DIR = path.join("custom", "jianghu", "src", "main", "resources", "parkour", "maps");

/** 仓库里全部地图 id（按文件名排序），和生成脚本写出的 JSON 保持一致 */
function repoMapIds(t) {
  return fs.readdirSync(path.join(t.ctx.root, MAPS_DIR))
    .filter((f) => f.endsWith(".json"))
    .map((f) => f.slice(0, -5))
    .sort();
}

async function waitFor(t, timeout, stepMs, fn, label) {
  const t0 = Date.now();
  let last;
  while (Date.now() - t0 < timeout) {
    last = await fn();
    if (last) return last;
    await sleep(stepMs);
  }
  throw new Error(`等待超时：${label || "条件未满足"}`);
}

async function waitMsgOpt(bot, re, timeout, since) {
  try { return await bot.waitMsg(re, timeout, since); } catch { return null; }
}

/** 发一条命令并收集之后的聊天/动作栏/标题，直到 until 满足或超时 */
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

function nearBlock(pos, pt, tol = 1.5, dyTol = 1.5) {
  return Math.hypot(pos.x - (pt.x + 0.5), pos.z - (pt.z + 0.5)) <= tol && Math.abs(pos.y - pt.y) <= dyTol;
}

async function tpTo(t, bot, pt, world = PARKOUR) {
  await tp(t, bot, pt.x + 0.5, pt.y, pt.z + 0.5, 0, 0, world);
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
      if (p.length !== 3 || p.some((v) => !Number.isFinite(v))) throw new Error(`检查点解析失败：${s}（整行：${text}）`);
      return { x: p[0], y: p[1], z: p[2] };
    });
  }
  return { id, base, start, finish, checkpoints, raw: text };
}

async function getCoords(t, id, { via = "console", bot = null } = {}) {
  let line;
  if (via === "player") {
    const msg = await bot.ask(`parkour coords ${id}`, new RegExp(`coords\\s+${id}\\s+base`), 8000);
    line = msg.text;
  } else {
    line = await t.server.cmd(`parkour coords ${id}`, new RegExp(`coords\\s+${id}\\s+base`), 15000);
  }
  const c = parseCoords(line, id);
  t.check(c.start.x !== c.finish.x || c.start.z !== c.finish.z, `${id}：coords 的起点和终点不同`);
  verifyCoords(t, id, c);
  return c;
}

/** 用地图 JSON 的相对位置核对 coords 输出（只比相对起点的位移，不假设 base 的含义） */
function verifyCoords(t, id, c) {
  const f = path.join(t.ctx.root, "custom", "jianghu", "src", "main", "resources", "parkour", "maps", `${id}.json`);
  if (!fs.existsSync(f)) { t.note(`没找到 ${f}，跳过 ${id} 的 coords 与地图 JSON 核对`); return; }
  const map = JSON.parse(fs.readFileSync(f, "utf8"));
  const rel = (a, o) => [a.x - o.x, a.y - o.y, a.z - o.z];
  const wantFinish = [map.finish[0] - map.start[0], map.finish[1] - map.start[1], map.finish[2] - map.start[2]];
  t.eq(JSON.stringify(rel(c.finish, c.start)), JSON.stringify(wantFinish), `${id}：coords 起终点位移与地图 JSON 一致`);
  t.eq(c.checkpoints.length, map.checkpoints.length, `${id}：coords 检查点数量与地图 JSON 一致`);
  for (let i = 0; i < Math.min(c.checkpoints.length, map.checkpoints.length); i++) {
    const got = rel(c.checkpoints[i], c.start);
    const want = [map.checkpoints[i][0] - map.start[0], map.checkpoints[i][1] - map.start[1], map.checkpoints[i][2] - map.start[2]];
    t.eq(JSON.stringify(got), JSON.stringify(want), `${id}：第 ${i + 1} 个检查点相对位置与地图 JSON 一致`);
  }
}

function parsePbSeconds(text) {
  const s = String(text).replace(/§./g, "");
  let m = s.match(/(\d+)\s*分\s*(\d+(?:\.\d+)?)\s*秒/);
  if (m) return Number(m[1]) * 60 + Number(m[2]);
  m = s.match(/(\d+):(\d+(?:\.\d+)?)/);
  if (m) return Number(m[1]) * 60 + Number(m[2]);
  m = s.match(/(\d+(?:\.\d+)?)\s*(?:秒|s\b)/);
  if (m) return Number(m[1]);
  return null;
}

async function waitPbLine(t, bot, id, timeout = 6000) {
  const t0 = Date.now();
  let last = [];
  while (Date.now() - t0 < timeout) {
    last = await collect(bot, "parkour pb", { timeout: 1500, settle: 300, until: (xs) => xs.some((x) => x.includes(id)) });
    const hit = last.find((x) => x.includes(id));
    if (hit) return hit;
    await sleep(400);
  }
  throw new Error(`${bot.name} 的 /parkour pb 等了 ${timeout / 1000} 秒没出现 ${id}。输出：${last.join(" | ") || "（空）"}`);
}

async function pbHas(bot, id) {
  const texts = await collect(bot, "parkour pb", { timeout: 1500, settle: 350, until: (xs) => xs.some((x) => x.includes(id)) });
  const hit = texts.find((x) => x.includes(id)) || null;
  return { hit, texts };
}

async function playAndWait(t, bot, id, mode, coords) {
  bot.cmd(mode ? `parkour play ${id} ${mode}` : `parkour play ${id}`);
  await waitFor(t, 8000, 250, async () => nearBlock(bot.pos, coords.start) && await inWorld(t, bot.name, PARKOUR),
    `${bot.name} /parkour play ${id}${mode ? " " + mode : ""} 后传送到起点`);
  await waitFor(t, 4000, 150, () => bot.mode === "adventure", `${bot.name} 进入冒险模式`);
}

async function leaveAndCheck(t, bot, home, label) {
  bot.cmd("parkour leave");
  await waitFor(t, 8000, 300, async () => {
    const pos = bot.pos;
    const near = Math.hypot(pos.x - home.x, pos.z - home.z) <= 3 && Math.abs(pos.y - home.y) <= 4;
    return near && await inWorld(t, bot.name, OVERWORLD);
  }, `${label}：/parkour leave 回到之前的位置和主世界`);
  await waitFor(t, 3000, 150, () => bot.mode === "survival", "").catch(() => {});
  t.eq(bot.mode, "survival", `${label}：/parkour leave 后恢复生存模式`);
}

/** 在 parkour 世界起点尝试挖脚下的方块：冒险模式下应被拒绝、方块仍在 */
async function tryBreakUnderfoot(t, bot) {
  await sleep(200);
  // 跨世界传送（respawn）后客户端要重新收区块，等区块到齐再看方块
  await bot.bot.waitForChunksToLoad().catch((e) => t.note(`等待区块加载超时：${e.message}`));
  const bx = Math.floor(bot.pos.x);
  const by = Math.floor(bot.pos.y) - 1;
  const bz = Math.floor(bot.pos.z);
  const srvLine = await t.server.cmd(`minecraft:execute in ${PARKOUR} if block ${bx} ${by} ${bz} minecraft:stone`, /Test passed|Test failed/, 5000);
  t.note(`起点脚下服务端检查（${bx},${by},${bz}）：${srvLine}`);
  const under = await waitFor(t, 8000, 200, () => {
    const b = bot.bot.blockAt(new Vec3(bx, by, bz));
    return b && b.name && !/air$/.test(b.name) ? b : null;
  }, "起点脚下有实体方块（客户端区块）");
  const digP = Promise.resolve()
    .then(() => bot.bot.dig(under, true))
    .then(() => t.trace(`${bot.name} 的 dig 请求结束`))
    .catch((e) => t.trace(`${bot.name} 的 dig 被拒绝/中止：${e.message}`));
  await Promise.race([digP, sleep(1500)]);
  try { bot.bot.stopDigging?.(); } catch {}
  await sleep(500);
  const line = await t.server.cmd(`minecraft:execute in ${PARKOUR} if block ${bx} ${by} ${bz} minecraft:${under.name}`, /Test passed|Test failed/, 5000);
  t.check(/Test passed/.test(line), `冒险模式尝试挖脚下 ${under.name}，方块仍然完好（${bx},${by},${bz}）`);
  await waitFor(t, 3000, 150, () => bot.mode === "adventure", "尝试破坏方块后仍是冒险模式");
  t.check(await inWorld(t, bot.name, PARKOUR), "尝试破坏方块后仍在 parkour 世界");
}

/** 单人/练习模式路线：离开起点 → 按 coords 顺序经过检查点 → 终点；返回终点提示消息 */
async function runRoute(t, bot, coords, { strict = true, slow = false, finishRe = /完成|用时/ } = {}) {
  const cps = coords.checkpoints;
  for (let i = 0; i < cps.length; i++) {
    if (slow) await sleep(400);
    const m = bot.mark();
    await tpTo(t, bot, cps[i]);
    let msg = await waitMsgOpt(bot, /检查点/, strict ? 2500 : 1200, m);
    if (!msg && i === 0) {
      // 先回起点再踩第一次检查点：确保「离开起点开始计时」早于检查点判定，避免同 tick 顺序问题
      await tpTo(t, bot, coords.start);
      await sleep(250);
      const m2 = bot.mark();
      await tpTo(t, bot, cps[i]);
      msg = await waitMsgOpt(bot, /检查点/, strict ? 2500 : 1200, m2);
    }
    if (strict) {
      if (!msg) throw new Error(`${bot.name} tp 到第 ${i + 1} 个检查点后没收到含「检查点」的提示`);
      t.trace(`${bot.name} 检查点 ${i + 1}：${msg.text}`);
    } else if (msg) {
      t.trace(`${bot.name} 检查点 ${i + 1}：${msg.text}`);
    } else {
      await sleep(350);
    }
  }
  const mf = bot.mark();
  await tpTo(t, bot, coords.finish);
  return await bot.waitMsg(finishRe, 6000, mf);
}

/** 竞速路线：检查点提示不强制（兼容按跑道只提示自己那条），以终点完成为准 */
async function raceRun(t, bot, coords, { slow = false } = {}) {
  const cps = coords.checkpoints;
  for (let i = 0; i < cps.length; i++) {
    if (slow) await sleep(400);
    const m = bot.mark();
    await tpTo(t, bot, cps[i]);
    let msg = await waitMsgOpt(bot, /检查点/, slow ? 900 : 1500, m);
    if (!msg && i === 0) {
      await tpTo(t, bot, coords.start);
      await sleep(250);
      const m2 = bot.mark();
      await tpTo(t, bot, cps[i]);
      msg = await waitMsgOpt(bot, /检查点/, 1500, m2);
    }
    if (msg) t.trace(`${bot.name} 竞速检查点 ${i + 1}：${msg.text}`);
    else t.trace(`${bot.name} 竞速经过检查点 ${i + 1} 未收到「检查点」提示（继续）`);
  }
  const mf = bot.mark();
  await tpTo(t, bot, coords.finish);
  return await bot.waitMsg(/完成|用时/, 6000, mf);
}

export default {
  title: "跑酷世界：列表/详情、单人通关与 PB、练习模式、双人竞速与离开",
  timeout: 300000,
  async run(t) {
    const p = await t.bot("TestPlayer");
    const h = await t.bot("Hachimew", { acceptPack: true });
    await resetPlayer(t, "TestPlayer");
    await resetPlayer(t, "Hachimew");
    const snap = (bot) => ({ x: bot.pos.x, y: bot.pos.y, z: bot.pos.z });
    const homeP = snap(p);
    const homeH = snap(h);
    t.check(await inWorld(t, "TestPlayer", OVERWORLD) && await inWorld(t, "Hachimew", OVERWORLD), "开场两人都在主世界");

    // ---------- 1. list / info ----------
    const ALL_MAPS = repoMapIds(t);
    t.check(ALL_MAPS.length >= 20, `仓库跑酷地图至少 20 张（实际 ${ALL_MAPS.length} 张）`);
    t.check(["sakura_steps", "deepslate_hall", "amethyst_corners", "frost_bridge", "sakura_spire",
      "blackstone_gauntlet", "sky_bridge_sprint", "night_fortress"].every((id) => ALL_MAPS.includes(id)),
      "仓库跑酷地图包含新增的 8 张图");
    t.step(`/parkour list 列出全部 ${ALL_MAPS.length} 张地图（id、名称、难度、个人最佳）；/parkour info classic_steps 与新图 sakura_steps 含名称、难度和简介`);
    const listTexts = await collect(p, "parkour list", {
      timeout: 8000, settle: 400, until: (xs) => ALL_MAPS.every((id) => xs.some((x) => x.includes(id))),
    });
    const listJoined = listTexts.join("\n");
    for (const id of ALL_MAPS) t.check(listJoined.includes(id), `/parkour list 输出含地图 ${id}`);
    for (const d of ["入门", "进阶", "高手"]) t.check(listJoined.includes(d), `/parkour list 输出含难度「${d}」`);
    const classicLine = listTexts.find((x) => x.includes("classic_steps")) || "";
    t.check(/经典台阶/.test(classicLine) && /入门/.test(classicLine),
      `classic_steps 这一行同时含 id、名称和难度（${classicLine}）`);
    t.note(`/parkour list 输出 ${listTexts.length} 条消息`);

    const infoTexts = await collect(p, "parkour info classic_steps", {
      timeout: 4000, settle: 400, until: (xs) => xs.some((x) => x.includes("经典台阶")),
    });
    const infoJoined = infoTexts.join("\n");
    t.check(infoJoined.includes("经典台阶"), "/parkour info classic_steps 含名称「经典台阶」");
    t.check(infoJoined.includes("入门"), "/parkour info classic_steps 含难度「入门」");
    t.check(/石台|木板|热身/.test(infoJoined), "/parkour info classic_steps 含地图简介（石台/木板/热身）");
    t.note(`/parkour info classic_steps：${infoJoined.replace(/\n/g, " | ").slice(0, 200)}`);

    const newInfoTexts = await collect(p, "parkour info sakura_steps", {
      timeout: 4000, settle: 400, until: (xs) => xs.some((x) => x.includes("樱花梯田")),
    });
    const newInfoJoined = newInfoTexts.join("\n");
    t.check(newInfoJoined.includes("樱花梯田"), "/parkour info sakura_steps 含名称「樱花梯田」");
    t.check(newInfoJoined.includes("入门"), "/parkour info sakura_steps 含难度「入门」");
    t.check(/樱花|走廊|梯子/.test(newInfoJoined), "/parkour info sakura_steps 含地图简介（樱花/走廊/梯子）");
    t.note(`/parkour info sakura_steps：${newInfoJoined.replace(/\n/g, " | ").slice(0, 200)}`);
    const sakura = await getCoords(t, "sakura_steps", { via: "console" });
    t.note(`sakura_steps coords：${sakura.raw}`);

    // ---------- 2. 单人通关 classic_steps ----------
    t.step("单人通关 classic_steps：传送到起点并切冒险模式、尝试挖方块无效、按顺序过检查点、终点完成并记录 PB");
    const classic = await getCoords(t, "classic_steps", { via: "console" });
    t.note(`classic_steps coords：${classic.raw}`);
    await playAndWait(t, p, "classic_steps", null, classic);
    t.check(await inWorld(t, "TestPlayer", PARKOUR), "play 后 TestPlayer 在 parkour 世界");
    t.eq(p.mode, "adventure", "play 后游戏模式是冒险");
    t.check(nearBlock(p.pos, classic.start), `play 后位置在起点附近（${p.pos.x.toFixed(1)}, ${p.pos.y.toFixed(1)}, ${p.pos.z.toFixed(1)}）`);
    await tryBreakUnderfoot(t, p);

    const fin1 = await runRoute(t, p, classic, { strict: true });
    t.check(/完成|用时/.test(fin1.text), `classic_steps 到达终点后收到完成提示（${fin1.text}）`);
    t.note(`classic_steps 首次完成提示：${fin1.text}`);
    const pb1 = await waitPbLine(t, p, "classic_steps");
    t.check(/\d/.test(pb1), `/parkour pb 出现 classic_steps 的成绩（${pb1}）`);
    const sec1 = parsePbSeconds(pb1);
    if (sec1 == null) t.note(`PB 行里没解析出秒数格式，只验证有记录：${pb1}`);
    t.note(`PB 行：${pb1}`);

    await leaveAndCheck(t, p, homeP, "classic_steps 首次完成后");
    const pbAfterLeave = await waitPbLine(t, p, "classic_steps");
    t.check(pbAfterLeave.includes("classic_steps"), `/parkour leave 后 /parkour pb 仍可查（${pbAfterLeave}）`);

    t.step("显式 solo 再跑一次更慢的 classic_steps：PB 不被更慢的成绩覆盖");
    await playAndWait(t, p, "classic_steps", "solo", classic);
    const fin2 = await runRoute(t, p, classic, { strict: true, slow: true });
    t.check(/完成|用时/.test(fin2.text), `第二次完成提示（${fin2.text}）`);
    const pb2 = await waitPbLine(t, p, "classic_steps");
    t.check(/\d/.test(pb2), `第二次完成后 classic_steps 的 PB 仍在（${pb2}）`);
    const sec2 = parsePbSeconds(pb2);
    if (sec1 != null && sec2 != null) {
      t.check(sec2 <= sec1 + 0.05, `更慢的第二次没有把 PB 变差（${sec1}s -> ${sec2}s）`);
    } else {
      t.note(`PB 时间未解析（第一次 ${sec1}，第二次 ${sec2}），只验证 PB 仍存在`);
    }
    await leaveAndCheck(t, p, homeP, "classic_steps 第二次完成后");

    // ---------- 3. 练习模式不记 PB ----------
    t.step("练习模式 practice 不记 PB：ladder_climb 练习完成后 /parkour pb 仍无记录，随后单人跑才出现");
    const ladder = await getCoords(t, "ladder_climb", { via: "console" });
    t.note(`ladder_climb coords：${ladder.raw}`);
    const pbBefore = await pbHas(p, "ladder_climb");
    t.check(!pbBefore.hit, `/parkour pb 一开始没有 ladder_climb 记录（${pbBefore.texts.join(" | ").slice(0, 120)}）`);

    await playAndWait(t, p, "ladder_climb", "practice", ladder);
    const finPrac = await runRoute(t, p, ladder, { strict: false, finishRe: /完成|用时|练习/ });
    t.check(/完成|用时|练习/.test(finPrac.text), `练习模式到达终点有提示（${finPrac.text}）`);
    await sleep(500);
    const pbAfterPractice = await pbHas(p, "ladder_climb");
    t.check(!pbAfterPractice.hit, `练习完成后 /parkour pb 仍没有 ladder_climb（${pbAfterPractice.texts.join(" | ").slice(0, 160)}）`);
    await leaveAndCheck(t, p, homeP, "练习模式完成后");

    await playAndWait(t, p, "ladder_climb", null, ladder);
    const finLadder = await runRoute(t, p, ladder, { strict: true });
    t.check(/完成|用时/.test(finLadder.text), `ladder_climb 单人完成提示（${finLadder.text}）`);
    const pbLadder = await waitPbLine(t, p, "ladder_climb");
    t.check(/\d/.test(pbLadder), `单人跑完 ladder_climb 后 /parkour pb 出现记录（${pbLadder}）`);
    await leaveAndCheck(t, p, homeP, "ladder_climb 单人完成后");

    // ---------- 4. 双人竞速 ----------
    t.step("双人竞速 two_lane_race：开房/加入、房主 start 约 3 秒倒计时后两人到起点、先完成者第一、结束后广播名次");
    const race = await getCoords(t, "two_lane_race", { via: "player", bot: p });
    t.note(`two_lane_race coords：${race.raw}`);
    t.check(await inWorld(t, "TestPlayer", OVERWORLD) && await inWorld(t, "Hachimew", OVERWORLD), "竞速开始前两人都在主世界");

    const mCreate = p.mark();
    p.cmd("parkour race two_lane_race");
    const created = await p.waitMsg(/房间|等待|创建|加入|已加入/, 6000, mCreate);
    t.note(`TestPlayer 开房提示：${created.text}`);
    await sleep(500);
    const mJoin = h.mark();
    h.cmd("parkour race two_lane_race");
    const joined = await h.waitMsg(/房间|等待|创建|加入|已加入/, 6000, mJoin);
    t.note(`Hachimew 加入提示：${joined.text}`);
    await sleep(600);

    const pCountMark = p.mark();
    const hCountMark = h.mark();
    p.cmd("parkour start");
    await sleep(3500);
    await waitFor(t, 8000, 200, () => nearBlock(p.pos, race.start), "竞速开始后 TestPlayer 被传到起点");
    await waitFor(t, 8000, 200, () => nearBlock(h.pos, race.start), "竞速开始后 Hachimew 被传到起点");
    await waitFor(t, 4000, 150, () => p.mode === "adventure" && h.mode === "adventure", "竞速开始后两人都是冒险模式");
    t.check(await inWorld(t, "TestPlayer", PARKOUR) && await inWorld(t, "Hachimew", PARKOUR), "竞速开始后两人都在 parkour 世界");
    t.note(`起跑阶段消息：${[...p.msgs.slice(pCountMark), ...h.msgs.slice(hCountMark)].map((x) => x.text).join(" | ").slice(0, 240)}`);

    const pRaceMark = p.mark();
    const hRaceMark = h.mark();
    const pFin = await raceRun(t, p, race);
    t.check(/完成|用时/.test(pFin.text), `TestPlayer 先跑完竞速（${pFin.text}）`);
    const pFinAt = pFin.t;
    const hFin = await raceRun(t, h, race, { slow: true });
    t.check(/完成|用时/.test(hFin.text), `Hachimew 随后跑完竞速（${hFin.text}）`);
    t.check(pFinAt <= hFin.t, "TestPlayer 比 Hachimew 先完成");

    const finalTexts = await waitFor(t, 8000, 250, () => {
      const all = [...p.msgs.slice(pRaceMark), ...h.msgs.slice(hRaceMark)].map((x) => x.text);
      const joinedAll = all.join("\n");
      if (/(名次|排名|最终|结束|结算|成绩)/.test(joinedAll) && joinedAll.includes("TestPlayer") && joinedAll.includes("Hachimew")) return all;
      return null;
    }, "比赛结束后广播名次（含两名玩家）");
    const finalJoined = finalTexts.join("\n");
    t.check(/(第\s*1|第一名|冠军|1[.、)]\s*TestPlayer|TestPlayer[^\n]{0,30}第\s*1)/.test(finalJoined),
      `名次广播里 TestPlayer 排第一（${finalJoined.slice(-320)}）`);
    t.note(`竞速结果消息：${finalJoined.replace(/\n/g, " | ").slice(-360)}`);

    await leaveAndCheck(t, p, homeP, "竞速结束后 TestPlayer");
    await leaveAndCheck(t, h, homeH, "竞速结束后 Hachimew");

    // ---------- 5. top 与容错 ----------
    t.step("/parkour top two_lane_race 有输出；/parkour coords 不存在的图给错误提示且服务器正常");
    const topTexts = await collect(p, "parkour top two_lane_race", { timeout: 3000, settle: 400 });
    const topJoined = topTexts.join("\n");
    t.check(topJoined.trim().length > 0, `/parkour top two_lane_race 有输出（${topJoined.replace(/\n/g, " | ").slice(0, 160)}）`);
    t.check(!/未知命令|Unknown command/i.test(topJoined), "/parkour top 不是未知命令");

    const badMark = p.mark();
    p.cmd("parkour coords no_such_map");
    const badMsg = await p.waitMsg(/不存在|找不到|没有|无效|未知|错误/, 5000, badMark);
    t.check(/不存在|找不到|没有|无效|未知|错误/.test(badMsg.text), `/parkour coords 不存在的图提示错误（${badMsg.text}）`);
    const alive = await t.server.cmd("minecraft:execute if entity @a[name=TestPlayer]", /Test passed|Test failed/, 5000);
    t.check(/Test passed/.test(alive), "错误命令后服务器仍正常响应命令");
    t.check(await inWorld(t, "TestPlayer", OVERWORLD), "错误命令后 TestPlayer 仍在主世界");

    t.note("未覆盖：speed_run_30s 的 30 秒超时失败、原生 Dialog 菜单点击、放置方块拦截、多人真实延迟与断线、跑酷世界交互/飞行/珍珠拦截、新增 8 张图逐张试跳");
  },
};
