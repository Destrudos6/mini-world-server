// 文化村庄 WP1 核心：入口、文化档案、放置与保护、发现、捐料（左键 / Shift / 一键补齐 / 共享进度）、
// 投票与阶段结算、奇观、编年史、修复 / 重置 / 删除、第二村发现与传送冷却、清理。
import fs from "node:fs";
import { sleep } from "../harness/util.mjs";
import { adminOn, resetPlayer, arena, tp, resetWorld, dimension } from "./_lib.mjs";

const X = 300, Y = 64, Z = 300;
const X2 = 500, Z2 = 500;

function kvAfter(line, tag) {
  const i = line.indexOf(tag);
  if (i < 0) return {};
  const out = {};
  for (const tok of line.slice(i + tag.length).trim().split(/\s+/)) {
    const j = tok.indexOf("=");
    if (j > 0) {
      const v = tok.slice(j + 1);
      out[tok.slice(0, j)] = /^-?\d+$/.test(v) ? Number(v) : v;
    }
  }
  return out;
}

async function vi(t, id) {
  const line = await t.server.cmd(`uitest village info ${id}`, /VILLAGE id=/, 8000);
  return kvAfter(line, "VILLAGE ");
}

async function vcount(t, id, project) {
  const line = await t.server.cmd(`uitest village count ${id} ${project}`, /VILLAGE-COUNT id=/, 8000);
  return kvAfter(line, "VILLAGE-COUNT ");
}

async function vplayer(t, name, id) {
  const line = await t.server.cmd(`uitest village player ${name} ${id}`, /VILLAGE-PLAYER name=/, 8000);
  return kvAfter(line, "VILLAGE-PLAYER ");
}

async function protects(t, x, y, z, world = "world") {
  const line = await t.server.cmd(`uitest village protects ${world} ${x} ${y} ${z}`, /VILLAGE-PROTECT protected=/, 8000);
  return /protected=1/.test(line);
}

async function tryBreak(t, player, x, y, z, world = "world") {
  const line = await t.server.cmd(`uitest village trybreak ${player} ${world} ${x} ${y} ${z}`, /VILLAGE-TRYBREAK cancelled=/, 8000);
  return /cancelled=1/.test(line);
}

async function landmarks(t, id, project, stage) {
  const m = t.server.mark();
  t.server.console(`uitest village landmark ${id} ${project} ${stage}`);
  await t.server.waitLog(/LANDMARK /, 5000, m);
  await sleep(250);
  return t.server.linesSince(m).map((l) => l.match(/LANDMARK x=(-?\d+) y=(-?\d+) z=(-?\d+) block=(\S+)/))
    .filter(Boolean)
    .map((x) => ({ x: Number(x[1]), y: Number(x[2]), z: Number(x[3]), block: x[4].toLowerCase() }));
}

async function isBlock(t, x, y, z, block) {
  const line = await t.server.cmd(`minecraft:execute if block ${x} ${y} ${z} minecraft:${block}`, /Test passed|Test failed/, 8000);
  return /Test passed/.test(line);
}

async function checkLandmarks(t, id, project, stage, label) {
  const lms = await landmarks(t, id, project, stage);
  t.check(lms.length > 0, `${label} 地标列表非空（${lms.length} 个）`);
  for (const lm of lms) {
    t.check(await isBlock(t, lm.x, lm.y, lm.z, lm.block), `${label} 地标 (${lm.x},${lm.y},${lm.z}) 是 ${lm.block}`);
  }
  return lms;
}

async function votes(t, id) {
  const m = t.server.mark();
  await t.server.cmd(`jh village votes ${id}`, /votes total=\d+|votes none=1/, 8000);
  const out = {};
  for (const line of t.server.linesSince(m)) {
    const mm = line.match(/votes ([\w-]+)=(\d+)/);
    if (mm) out[mm[1]] = Number(mm[2]);
  }
  return out;
}

function invCount(p, item) {
  const w = p.bot.currentWindow;
  if (w) {
    let n = 0;
    for (let i = w.inventoryStart ?? 54; i < w.slots.length; i++) {
      const it = w.slots[i];
      if (it && it.name === item) n += it.count;
    }
    return n;
  }
  return p.inventory().filter((i) => i.item === item).reduce((n, i) => n + i.count, 0);
}

/** 在当前打开的箱子界面里点自己背包中的某件物品（左键 1 件 / Shift 整组） */
async function clickInv(p, item, shift = false) {
  const w = p.bot.currentWindow;
  if (!w) throw new Error(`${p.name} 没有打开界面，不能点背包里的 ${item}`);
  const start = w.inventoryStart ?? 54;
  let raw = -1;
  for (let i = start; i < w.slots.length; i++) {
    const it = w.slots[i];
    if (it && it.name === item && it.count > 0) { raw = i; break; }
  }
  if (raw < 0) {
    const have = w.slots.slice(start).filter(Boolean).map((x) => `${x.name}×${x.count}`).join("、") || "空";
    throw new Error(`${p.name} 背包里找不到 ${item}（当前背包：${have}）`);
  }
  p.ctx.trace(`${p.name} 点背包第 ${raw} 格（${item}，count=${w.slots[raw].count}${shift ? "，Shift" : ""}）`);
  await p.bot.clickWindow(raw, 0, shift ? 1 : 0);
  await sleep(700);
}

async function give(t, name, item, n) {
  await t.server.cmd(`minecraft:give ${name} minecraft:${item} ${n}`);
  await sleep(300);
}

async function openPanel(p, id) {
  p.cmd(`jh village panel ${id}`);
  return p.waitWindow(/^村庄 · /);
}

async function openDonate(p, id) {
  await openPanel(p, id);
  await p.click(/^捐赠材料$/);
  return p.waitWindow(/^捐赠 · 当前项目$/);
}

async function waitNear(p, x, z, tol = 6, ms = 10000) {
  const t0 = Date.now();
  while (Date.now() - t0 < ms) {
    if (Math.hypot(p.pos.x - x, p.pos.z - z) <= tol) return;
    await sleep(200);
  }
  throw new Error(`${p.name} 没到 (${x}, ${z}) 附近，现在在 (${p.pos.x.toFixed(1)}, ${p.pos.y.toFixed(1)}, ${p.pos.z.toFixed(1)})`);
}

async function landAt(t, bot, x, y, z) {
  await tp(t, bot, x, y, z);
  for (let i = 0; i < 15; i++) {
    if (Math.abs(bot.pos.y - (y - 1)) < 0.6) return;
    await sleep(200);
  }
}

/** 机器人发关闭界面包后立刻又开同名界面时可能丢一次点击，关后稍等再发命令 */
async function closeWait(p) {
  p.closeWindow();
  await sleep(350);
}

export default {
  title: "文化村庄核心：入口、放置、保护、捐料、投票、奇观、修复/重置/删除、发现与传送",
  timeout: 300000,
  async run(t) {
    const p = await t.bot("TestPlayer");
    const h = await t.bot("Hachimew", { acceptPack: true });
    await resetPlayer(t, "TestPlayer");
    await resetPlayer(t, "Hachimew");
    await adminOn(t, h);
    await arena(t, X, Y, Z, 30, "stone", 28);
    await landAt(t, h, X + 0.5, Y + 1, Z + 0.5);

    // ---------- 1. 入口 ----------
    t.step("入口：主菜单有「文化村庄」，首页、/menu village、/jh village 都能打开");
    h.cmd("menu");
    await h.waitWindow(/^菜单$/);
    t.check(!!h.findSlot(/^文化村庄$/), "箱子主菜单有「文化村庄」（slot 43）");
    await h.click(/^文化村庄$/);
    const home = await h.waitWindow(/^文化村庄$/);
    const homeNames = h.slots(home).map((s) => s.name).join("、");
    for (const want of ["文化档案", "已发现的村庄", "行商", "返回"])
      t.check(homeNames.includes(want), `首页有「${want}」（${homeNames}）`);
    await h.click(/^返回$/);
    await h.waitWindow(/^菜单$/);
    await closeWait(h);
    h.cmd("menu village");
    await h.waitWindow(/^文化村庄$/);
    await closeWait(h);
    h.cmd("jh village");
    await h.waitWindow(/^文化村庄$/);
    await closeWait(h);

    // ---------- 2. 文化档案 ----------
    t.step("文化档案：7 种文化；诺曼详情有 3 特产 / 4 称号 / 4 项目；印度显示未发现");
    h.cmd("jh village");
    await h.waitWindow(/^文化村庄$/);
    await h.click(/^文化档案$/);
    const cultures = await h.waitWindow(/^文化档案$/);
    const cultureNames = h.slots(cultures).map((s) => s.name);
    for (const c of ["诺曼", "印度", "玛雅", "日本", "拜占庭", "塞尔柱", "因纽特"])
      t.check(cultureNames.includes(c + "文化"), `文化档案里有「${c}文化」`);
    await h.click(/^诺曼文化$/);
    const norman = await h.waitWindow(/^文化 · 诺曼$/);
    const normanNames = h.slots(norman).map((s) => s.name).join("、");
    for (const want of ["苹果酒", "糖渍苹果", "彩窗玻璃片", "称号「过路人」", "称号「村口熟人」", "称号「木廊贵客」", "称号「石堡挚友」",
      "木筋农舍", "石砌礼拜堂", "木棚集市", "石堡"])
      t.check(normanNames.includes(want), `诺曼详情有「${want}」`);
    const headLore = h.findSlot(/^诺曼文化$/).lore;
    t.check(/木骨架|白墙|石砌/.test(headLore) && /主题：/.test(headLore), `诺曼详情简介和主题有内容（${headLore}）`);
    await h.click(/^返回$/);
    await h.waitWindow(/^文化档案$/);
    await h.click(/^印度文化$/);
    await h.waitWindow(/^文化 · 印度$/);
    t.check(/未发现/.test(h.findSlot(/^印度文化$/).lore), `印度详情提示未发现（${h.findSlot(/^印度文化$/).lore}）`);
    await closeWait(h);

    // ---------- 3. 放置与保护 ----------
    t.step("放置：非管理员被拒；管理员确认后放在脚下，广场/村长/守卫/告示牌就位，保护生效");
    let m = p.cmd("jh village place norman");
    await p.waitMsg(/只有管理员能用这个命令/, 5000, m);
    t.eq((await vi(t, "norman-1")).missing, 1, "还没有 norman-1 时 info 报不存在");

    m = h.mark();
    h.cmd("jh village place norman");
    await h.waitWindow(/^在脚下建立诺曼文化村庄？$/);
    await h.click(/^确定$/);
    await h.waitMsg(/已建立文化村庄「橡木渡」（norman-1）/, 8000, m);
    await sleep(600);

    let v = await vi(t, "norman-1");
    t.eq(v.culture, "norman", "村文化是 norman");
    t.eq(v.x, X, "村中心 x");
    t.eq(v.y, Y, "村中心 y");
    t.eq(v.z, Z, "村中心 z");
    t.eq(v.current, "farmhouse", "初始当前项目是 farmhouse");
    t.eq(v.stage, 0, "初始阶段 0");
    t.eq(v.done, 0, "初始完成项目 0");
    t.eq(v.elder, 1, "村长已生成");
    t.eq(v.guards, 2, "2 只守卫铁傀儡已生成");
    t.eq(v.board, 1, "公告板告示牌已放好");
    t.eq(v.stock, 18, "3 种特产各有 6 个初始库存（合计 18）");
    t.check(await isBlock(t, X, Y + 1, Z + 4, "oak_sign"), "公告板在 (300, 65, 304) 是橡木告示牌");

    t.check(await protects(t, X, Y + 1, Z), "广场内 (300,65,300) 受保护");
    t.check(!(await protects(t, X + 20, Y + 1, Z)), "村外 (320,65,300) 不受保护");
    t.check(await tryBreak(t, "TestPlayer", X, Y, Z), "普通玩家破坏广场方块被拦截");
    t.check(!(await tryBreak(t, "Hachimew", X, Y, Z)), "管理员（管理模式）破坏广场方块不被拦截");

    // 尚未走近的 TestPlayer 看不到村庄
    t.check(Math.hypot(p.pos.x - X, p.pos.z - Z) > 60, `TestPlayer 出生位置离村超过 60 格（${p.pos.x.toFixed(1)}, ${p.pos.z.toFixed(1)}）`);
    m = p.cmd("jh village panel norman-1");
    await p.waitMsg(/还没发现这个村庄/, 5000, m);
    m = p.cmd("jh village tp norman-1");
    await p.waitMsg(/还没发现这个村庄/, 5000, m);
    await sleep(500);
    t.check(Math.hypot(p.pos.x - (X + 2.5), p.pos.z - (Z + 4.5)) > 50, "/jh village tp 未发现村庄被拒且不传送");
    p.cmd("jh village");
    await p.waitWindow(/^文化村庄$/);
    await p.click(/^已发现的村庄$/);
    const hiddenList = await p.waitWindow(/^已发现的村庄$/);
    const hiddenText = p.slots(hiddenList).map((s) => `${s.name} ${s.lore}`).join(" | ");
    t.check(/未发现/.test(hiddenText) && !/橡木渡/.test(hiddenText), `未发现时列表里看不到「橡木渡」（${hiddenText}）`);
    await closeWait(p);
    await sleep(1200);
    t.eq((await vplayer(t, "Hachimew", "norman-1")).discovered, 1, "放置者 Hachimew 自动发现村庄");

    t.step("跨世界放置：在暮色世界（非主世界）放置被拒，不产生新村庄");
    await t.server.cmd("minecraft:effect give Hachimew minecraft:resistance 60 4 true").catch(() => {});
    await t.server.cmd("minecraft:effect give Hachimew minecraft:slow_falling 60 1 true").catch(() => {});
    await t.server.cmd("minecraft:execute in minecraft:world_twilight run minecraft:tp Hachimew 300 80 300");
    for (let i = 0; i < 30; i++) {
      if (/twilight/.test(await dimension(t, "Hachimew"))) break;
      await sleep(200);
    }
    t.check(/twilight/.test(await dimension(t, "Hachimew")), "Hachimew 已到暮色世界");
    m = h.mark();
    h.cmd("jh village place norman");
    await h.waitWindow(/^在脚下建立诺曼文化村庄？$/);
    await h.click(/^确定$/);
    await h.waitMsg(/只能在主世界放置文化村庄/, 6000, m);
    t.check(true, "暮色世界玩家放置被拒（只能在主世界）");
    t.eq((await vi(t, "norman-2")).missing, 1, "跨世界放置被拒后没有创建 norman-2");
    await t.server.cmd("spawn Hachimew");
    for (let i = 0; i < 30; i++) {
      if (!/twilight/.test(await dimension(t, "Hachimew"))) break;
      await sleep(200);
    }
    t.check(!/twilight/.test(await dimension(t, "Hachimew")), "Hachimew 回到主世界");
    await t.server.cmd("minecraft:effect clear Hachimew").catch(() => {});
    await landAt(t, h, X + 0.5, Y + 1, Z + 0.5);

    // ---------- 4. TestPlayer 发现 ----------
    t.step("发现：TestPlayer 走到村边自动发现并 +5 声望");
    m = p.mark();
    await tp(t, p, X + 0.5, Y + 1, Z + 6.5);
    await p.waitMsg(/发现了文化村庄「橡木渡」/, 6000, m);
    const pvDiscover = await vplayer(t, "TestPlayer", "norman-1");
    t.eq(pvDiscover.discovered, 1, "TestPlayer 已发现");
    t.eq(pvDiscover.rep, 5, "首次发现 +5 声望");

    // ---------- 5. 捐料：左键 1、Shift 整组、一键补齐 ----------
    t.step("捐料阶段 1：左键 1 件、Shift 整组、一键补齐，升级广播并画好农舍");
    await give(t, "TestPlayer", "cobblestone", 28);
    await give(t, "TestPlayer", "oak_planks", 20);
    await give(t, "TestPlayer", "stripped_oak_log", 8);
    await p.waitItem(/cobblestone/i);
    await openPanel(p, "norman-1");
    const panelText = p.slots().map((s) => `${s.name} ${s.lore}`).join(" | ");
    t.check(/你的贡献：0 件/.test(panelText), `村页显示个人贡献（${panelText.slice(0, 120)}）`);
    await p.click(/^捐赠材料$/);
    await p.waitWindow(/^捐赠 · 当前项目$/);
    t.check(!!p.findSlot(/^圆石 0\/24$/), `捐赠页列出圆石 0/24（${p.slots().map((s) => s.name).join("、")}）`);

    await clickInv(p, "cobblestone", false);
    await p.waitWindow(/^捐赠 · 当前项目$/);
    t.check(!!p.findSlot(/^圆石 1\/24$/), "左键捐 1 件圆石后界面显示 圆石 1/24");
    t.eq(invCount(p, "cobblestone"), 27, "背包圆石剩 27");
    t.eq((await vi(t, "norman-1")).stage, 0, "阶段 1 材料没齐时阶段仍为 0");

    await clickInv(p, "cobblestone", true);
    await p.waitWindow(/^捐赠 · 当前项目$/);
    t.check(!!p.findSlot(/^圆石 24\/24$/), "Shift 捐整组后界面显示 圆石 24/24");
    t.eq(invCount(p, "cobblestone"), 4, "只收缺少的 23 件，圆石剩 4");

    await clickInv(p, "oak_planks", true);
    await p.waitWindow(/^捐赠 · 当前项目$/);
    t.check(!!p.findSlot(/^橡木木板 12\/12$/), "Shift 捐橡木木板显示 12/12");
    t.eq(invCount(p, "oak_planks"), 8, "橡木木板捐够 12 件，剩 8");

    m = p.mark();
    await p.click(/^一键补齐$/);
    await p.waitMsg(/「橡木渡」的「木筋农舍」完成第 1 阶段「石基木架」/, 8000, m);
    await p.waitWindow(/^捐赠 · 当前项目$/);
    await closeWait(p);
    v = await vi(t, "norman-1");
    t.eq(v.stage, 1, "一键补齐后升到阶段 1");
    t.eq(v.done, 0, "项目还没完成");
    const c1 = (await vcount(t, "norman-1", "farmhouse")).blocks;
    t.check(c1 > 0, `阶段 1 农舍已画出方块（${c1} 块）`);
    await checkLandmarks(t, "norman-1", "farmhouse", 1, "农舍阶段 1");
    const pv1 = await vplayer(t, "TestPlayer", "norman-1");
    t.eq(pv1.contrib, 44, "TestPlayer 累计贡献 44 件");
    t.eq(pv1.rep, 16, "发现 5 + 捐赠 11（44/4）= 16 声望");

    // ---------- 6. 共享进度 + 排行 ----------
    t.step("共享进度：Hachimew 捐一半白陶瓦，TestPlayer 一键补齐到阶段 2，两人贡献都记录");
    await give(t, "Hachimew", "white_terracotta", 12);
    await openDonate(h, "norman-1");
    await clickInv(h, "white_terracotta", true);
    await h.waitWindow(/^捐赠 · 当前项目$/);
    t.check(!!h.findSlot(/^白色陶瓦 12\/24$/), "Hachimew 捐 12 件白色陶瓦后显示 12/24");
    t.eq((await vi(t, "norman-1")).stage, 1, "共享进度还没齐，阶段仍为 1");
    await closeWait(h);

    await give(t, "TestPlayer", "white_terracotta", 12);
    await give(t, "TestPlayer", "stripped_oak_log", 16);
    await give(t, "TestPlayer", "glass_pane", 8);
    await give(t, "TestPlayer", "oak_planks", 8);
    await openDonate(p, "norman-1");
    m = p.mark();
    await p.click(/^一键补齐$/);
    await p.waitMsg(/「橡木渡」的「木筋农舍」完成第 2 阶段「木架白墙」/, 8000, m);
    await p.waitWindow(/^捐赠 · 当前项目$/);
    await closeWait(p);
    v = await vi(t, "norman-1");
    t.eq(v.stage, 2, "共享捐料完成后阶段 2");
    const c2 = (await vcount(t, "norman-1", "farmhouse")).blocks;
    t.check(c2 > c1, `阶段 2 方块数比阶段 1 多（${c1} → ${c2}）`);
    await checkLandmarks(t, "norman-1", "farmhouse", 2, "农舍阶段 2");
    const pv2 = await vplayer(t, "TestPlayer", "norman-1");
    const hv2 = await vplayer(t, "Hachimew", "norman-1");
    t.eq(pv2.contrib, 96, "TestPlayer 累计贡献 96 件");
    t.eq(hv2.contrib, 12, "Hachimew 累计贡献 12 件");
    t.eq(pv2.rep, 29, "TestPlayer 声望 16 + 52/4 = 29");

    // ---------- 7. 投票 ----------
    t.step("投票：可靠（120）可投 / 改投；声望不够显示锁定提示与还差多少");
    await t.server.cmd("jh village setrep TestPlayer norman-1 120", /声望设为 120/, 8000);
    await t.server.cmd("jh village setrep Hachimew norman-1 120", /声望设为 120/, 8000);
    await openPanel(p, "norman-1");
    await p.click(/^投票$/);
    await p.waitWindow(/^下一个项目$/);
    t.check(!!p.findSlot(/^石砌礼拜堂$/), "候选有石砌礼拜堂");
    t.check(!!p.findSlot(/^木棚集市$/), "候选有木棚集市");
    await p.click(/^木棚集市$/);
    await p.waitWindow(/^下一个项目$/);
    t.check(/票数：1/.test(p.findSlot(/^木棚集市$/).lore) && /你已投/.test(p.findSlot(/^木棚集市$/).lore),
      `投给木棚集市后显示票数 1 和你已投（${p.findSlot(/^木棚集市$/).lore}）`);
    let vo = await votes(t, "norman-1");
    t.eq(vo.market, 1, "votes market=1");
    t.eq(vo.total, 1, "总票数 1");
    await p.click(/^石砌礼拜堂$/);
    await p.waitWindow(/^下一个项目$/);
    vo = await votes(t, "norman-1");
    t.eq(vo.chapel, 1, "改投后 votes chapel=1");
    t.eq(vo.market, 0, "改投后 market=0");
    await p.click(/^木棚集市$/);
    await p.waitWindow(/^下一个项目$/);
    vo = await votes(t, "norman-1");
    t.eq(vo.market, 1, "再改投回 market=1");
    await closeWait(p);

    await openPanel(h, "norman-1");
    await h.click(/^投票$/);
    await h.waitWindow(/^下一个项目$/);
    await h.click(/^木棚集市$/);
    await h.waitWindow(/^下一个项目$/);
    await closeWait(h);
    vo = await votes(t, "norman-1");
    t.eq(vo.market, 2, "Hachimew 也投后 votes market=2");
    t.eq(vo.total, 2, "总票数 2");

    await t.server.cmd("jh village setrep TestPlayer norman-1 60", /声望设为 60/, 8000);
    await openPanel(p, "norman-1");
    await p.click(/^投票$/);
    await p.waitWindow(/^下一个项目$/);
    t.check(/声望达到「可靠」后可投票（还差 60 声望）/.test(p.findSlot(/^投票说明$/).lore), "投票页说明显示锁定提示");
    m = p.mark();
    await p.click(/^木棚集市$/);
    await p.waitMsg(/声望达到「可靠」后可投票（还差 60 声望）/, 5000, m);
    vo = await votes(t, "norman-1");
    t.eq(vo.market, 2, "声望不够时投票未改变票数");
    await closeWait(p);

    // ---------- 8. 阶段 3 与下一个项目（票选） ----------
    t.step("农舍阶段 3 完工：按票选进入木棚集市（压过固定顺序的石砌礼拜堂）");
    const before8 = await vi(t, "norman-1");
    m = p.mark();
    await t.server.cmd("jh village advance norman-1", /已推进村庄/, 8000);
    await p.waitMsg(/「橡木渡」的「木筋农舍」完成第 3 阶段「彩窗炊烟」/, 8000, m);
    await p.waitMsg(/下一个项目：木棚集市/, 8000, m);
    await sleep(500);
    v = await vi(t, "norman-1");
    t.eq(v.current, "market", "农舍完成后当前项目是票选出的 market");
    t.eq(v.done, 1, "已完成项目数 1");
    t.eq(v.stage, 0, "新项目从阶段 0 开始");
    t.eq(v.votes, 0, "结算后清空投票");
    t.check(v.chronicle > before8.chronicle, `编年史增加（${before8.chronicle} → ${v.chronicle}）`);

    // ---------- 9. 奇观 ----------
    t.step("后续项目：market → 自动 chapel → 奇观 castle；奇观落成 9 折 + 库存 +2，完成后 done");
    for (let i = 0; i < 3; i++) await t.server.cmd("jh village advance norman-1", /已推进村庄/, 8000);
    v = await vi(t, "norman-1");
    t.eq(v.current, "chapel", "只剩一个普通项目时自动成为 chapel");
    t.eq(v.done, 2, "完成 2 个普通项目");
    for (let i = 0; i < 3; i++) await t.server.cmd("jh village advance norman-1", /已推进村庄/, 8000);
    v = await vi(t, "norman-1");
    t.eq(v.current, "castle", "三个普通项目完成后奇观自动成为当前项目 castle");
    t.eq(v.done, 3, "完成 3 个普通项目");

    m = p.mark();
    await t.server.cmd("jh village advance norman-1", /已推进村庄/, 8000);
    await t.server.cmd("jh village advance norman-1", /已推进村庄/, 8000);
    await t.server.cmd("jh village advance norman-1", /已推进村庄/, 8000);
    await p.waitMsg(/奇观「石堡」落成/, 8000, m);
    await p.waitMsg(/9 折/, 8000, m);
    v = await vi(t, "norman-1");
    t.eq(v.current, "done", "奇观完成后 current=done");
    t.eq(v.done, 4, "4 个项目全部完成");
    t.eq(v.discounted, 1, "奇观折扣标记置 1");
    t.eq(v.stock, 24, "奇观落成后每种库存 +2（3 种共 24）");
    const cc = (await vcount(t, "norman-1", "castle")).blocks;
    for (const proj of ["farmhouse", "chapel", "market"]) {
      const b = (await vcount(t, "norman-1", proj)).blocks;
      t.check(cc > b, `奇观城堡方块数 ${cc} 多于 ${proj} 的 ${b}`);
    }
    await checkLandmarks(t, "norman-1", "castle", 3, "石堡阶段 3");
    m = p.mark();
    await t.server.cmd("jh village advance norman-1", /无需推进/, 8000);
    t.eq((await vi(t, "norman-1")).current, "done", "全部建成后再 advance 无效");

    // ---------- 10. 修复 / 重置 ----------
    t.step("修复：用控制台挖掉一块地标方块，repair 重画恢复");
    const lms3 = await landmarks(t, "norman-1", "farmhouse", 3);
    const lm = lms3[0];
    await t.server.cmd(`minecraft:setblock ${lm.x} ${lm.y} ${lm.z} minecraft:air`);
    t.check(!(await isBlock(t, lm.x, lm.y, lm.z, lm.block)), `地标 (${lm.x},${lm.y},${lm.z}) 已被挖掉`);
    await t.server.cmd("jh village repair norman-1", /已修复村庄「橡木渡」/, 8000);
    await sleep(400);
    t.check(await isBlock(t, lm.x, lm.y, lm.z, lm.block), `repair 后地标恢复为 ${lm.block}`);
    t.eq((await vi(t, "norman-1")).done, 4, "repair 不改动进度");

    t.step("重置：清空建筑/进度/投票/编年史和玩家数据，重建广场与村长守卫告示牌");
    await resetPlayer(t, "TestPlayer"); // 走远，避免重置后立刻又被自动发现
    await landAt(t, h, X + 0.5, Y + 1, Z + 0.5);
    await openPanel(h, "norman-1");
    await closeWait(h);
    m = h.mark();
    h.cmd("jh village reset norman-1");
    await h.waitWindow(/^重置村庄「橡木渡」？/);
    await h.click(/^确定$/);
    await h.waitMsg(/已重置村庄「橡木渡」/, 8000, m);
    await sleep(400);
    v = await vi(t, "norman-1");
    t.eq(v.stage, 0, "重置后阶段 0");
    t.eq(v.done, 0, "重置后已完成项目 0");
    t.eq(v.current, "farmhouse", "重置后当前项目回到 farmhouse");
    t.eq(v.discounted, 0, "重置后折扣清除");
    t.eq(v.stock, 18, "重置后库存回到每种 6（共 18）");
    t.eq(v.chronicle, 1, "重置后编年史只剩奠基记录");
    t.eq(v.elder, 1, "重置后村长在");
    t.eq(v.guards, 2, "重置后守卫在");
    t.eq(v.board, 1, "重置后公告板在");
    t.eq((await vcount(t, "norman-1", "farmhouse")).blocks, 0, "重置后农舍地块清空");
    t.eq((await vcount(t, "norman-1", "castle")).blocks, 0, "重置后城堡地块清空");
    const pvReset = await vplayer(t, "TestPlayer", "norman-1");
    t.eq(pvReset.rep, 0, "重置后 TestPlayer 声望归零");
    t.eq(pvReset.contrib, 0, "重置后 TestPlayer 贡献归零");
    t.eq(pvReset.discovered, 0, "重置后 TestPlayer 发现记录清除");

    // ---------- 11. 第二村、发现、图鉴、传送 ----------
    t.step("第二村：放置印度村（莲井集），未走近不可见/面板被拒，发现后图鉴列出两村");
    await arena(t, X2, Y, Z2, 30, "stone", 28);
    await landAt(t, h, X2 + 0.5, Y + 1, Z2 + 0.5);
    m = h.mark();
    h.cmd("jh village place indian 莲井集");
    await h.waitWindow(/^在脚下建立印度文化村庄？$/);
    await h.click(/^确定$/);
    await h.waitMsg(/已建立文化村庄「莲井集」（indian-1）/, 8000, m);
    await sleep(400);
    let v2 = await vi(t, "indian-1");
    t.eq(v2.culture, "indian", "第二村文化 indian");
    t.eq(v2.x, X2, "第二村 x");
    t.eq(v2.y, Y, "第二村 y");
    t.eq(v2.z, Z2, "第二村 z");
    t.eq(v2.elder, 1, "第二村村长已生成");
    t.eq(v2.guards, 2, "第二村守卫已生成");
    t.eq(v2.board, 1, "第二村公告板已放置");
    t.check(Math.hypot(p.pos.x - X2, p.pos.z - Z2) > 60, `TestPlayer 离第二村超过 60 格（${p.pos.x.toFixed(1)}, ${p.pos.z.toFixed(1)}）`);
    t.eq((await vplayer(t, "TestPlayer", "indian-1")).discovered, 0, "TestPlayer 尚未发现印度村");
    m = p.cmd("jh village panel indian-1");
    await p.waitMsg(/还没发现这个村庄/, 5000, m);

    m = p.mark();
    await tp(t, p, X2 + 0.5, Y + 1, Z2 + 6.5);
    await p.waitMsg(/发现了文化村庄「莲井集」/, 6000, m);
    t.eq((await vplayer(t, "TestPlayer", "indian-1")).discovered, 1, "TestPlayer 发现了印度村");
    // 回到诺曼村边发现（重置后重新发现），这样图鉴里有两座村
    m = p.mark();
    await tp(t, p, X + 0.5, Y + 1, Z + 6.5);
    await p.waitMsg(/发现了文化村庄「橡木渡」/, 6000, m);
    p.cmd("jh village");
    await p.waitWindow(/^文化村庄$/);
    await p.click(/^已发现的村庄$/);
    const list = await p.waitWindow(/^已发现的村庄$/);
    const listNames = p.slots(list).map((s) => s.name).join("、");
    t.check(listNames.includes("橡木渡") && listNames.includes("莲井集"), `已发现的村庄列出两座村（${listNames}）`);
    await closeWait(p);

    t.step("传送：确认框取消不传送；确认后到村口；立刻再传和命令都提示冷却；管理员连传两次不受限");
    const beforeCancel = { x: p.pos.x, z: p.pos.z };
    await openPanel(p, "indian-1");
    await p.click(/^传送$/);
    await p.waitWindow(/^传送到「莲井集」？/);
    await p.click(/^取消$/);
    await sleep(600);
    t.check(Math.hypot(p.pos.x - beforeCancel.x, p.pos.z - beforeCancel.z) < 1.5
      && Math.hypot(p.pos.x - (X2 + 2.5), p.pos.z - (Z2 + 4.5)) > 30, "确认框点取消不传送、位置不变");
    await closeWait(p);
    await openPanel(p, "indian-1");
    await p.click(/^传送$/);
    await p.waitWindow(/^传送到「莲井集」？/);
    await p.click(/^确定$/);
    await waitNear(p, X2 + 2.5, Z2 + 4.5, 3);
    t.check(true, "取消不消耗冷却；确认后传送到村口到达点 (502.5, 504.5)");
    m = p.mark();
    await openPanel(p, "indian-1");
    await p.click(/^传送$/);
    await p.waitWindow(/^传送到「莲井集」？/);
    await p.click(/^确定$/);
    const cd = await p.waitMsg(/传送冷却中，还要 (\d+) 秒/, 6000, m);
    t.check(Number(cd.text.match(/还要 (\d+) 秒/)[1]) >= 1, `立刻再传提示冷却（${cd.text}）`);
    await waitNear(p, X2 + 2.5, Z2 + 4.5, 3);
    await closeWait(p);
    m = p.cmd("jh village tp indian-1");
    await p.waitMsg(/传送冷却中/, 5000, m);
    t.check(true, "/jh village tp 也受共享冷却");

    await landAt(t, h, X + 0.5, Y + 1, Z + 0.5);
    h.cmd("jh village tp indian-1");
    await waitNear(h, X2 + 2.5, Z2 + 4.5, 3);
    await landAt(t, h, X + 0.5, Y + 1, Z + 0.5);
    h.cmd("jh village tp indian-1");
    await waitNear(h, X2 + 2.5, Z2 + 4.5, 3);
    t.check(true, "管理员 Hachimew 连续两次传送都不受冷却限制");

    // ---------- 12. 删除与清理 ----------
    t.step("删除：普通玩家不可用；管理员确认后 remove 清除记录/方块/实体，removeall 清空全部");
    m = p.cmd("jh village remove indian-1");
    await p.waitMsg(/只有管理员能用这个命令/, 5000, m);

    m = h.mark();
    h.cmd("jh village remove norman-1");
    await h.waitWindow(/^删除村庄「橡木渡」？/);
    await h.click(/^确定$/);
    await h.waitMsg(/已删除村庄「橡木渡」/, 8000, m);
    t.eq((await vi(t, "norman-1")).missing, 1, "remove 后 norman-1 不存在");
    t.check(await isBlock(t, X, Y + 1, Z, "air"), "remove 后广场上方是空气");
    t.check(await isBlock(t, lm.x, lm.y, lm.z, "air"), "remove 后原地标位置是空气");
    const entAfter = await t.server.cmd("uitest village entities norman-1", /VILLAGE-ENTITIES/, 8000);
    t.check(/missing=1/.test(entAfter), `remove 后村庄实体查询报不存在（${entAfter}）`);
    const golemLine = await t.server.cmd(`minecraft:execute if entity @e[type=minecraft:iron_golem,x=${X},y=${Y},z=${Z},distance=..80]`, /Test passed|Test failed/, 8000);
    t.check(/Test failed/.test(golemLine), "remove 后村里不再有守卫铁傀儡");

    await t.server.cmd("jh village removeall", /已删除全部文化村庄/, 8000);
    t.eq((await vi(t, "indian-1")).missing, 1, "removeall 后 indian-1 不存在");
    t.eq((await vi(t, "norman-1")).missing, 1, "removeall 后 norman-1 不存在");
    const dir = t.server.file("plugins/MiniWorld");
    const villageTxt = fs.readFileSync(t.server.file("plugins/MiniWorld/villages.yml"), "utf8");
    t.check(!/^\s{2}(norman|indian)-\d+:/m.test(villageTxt), "villages.yml 里没有村庄条目");
    const playersTxt = fs.readFileSync(t.server.file("plugins/MiniWorld/village-players.yml"), "utf8");
    t.check(!/villages:/.test(playersTxt) && !/norman-1|indian-1/.test(playersTxt), "village-players.yml 里没有村庄数据");
    t.check(!fs.readdirSync(dir).some((f) => f.endsWith(".tmp")), "插件数据目录没有 .tmp 残留");

    t.step("resetWorld 清理：再放一座村后用 resetWorld 清掉文件和内存，info 报不存在");
    await landAt(t, h, X + 0.5, Y + 1, Z + 0.5);
    m = h.mark();
    h.cmd("jh village place norman");
    await h.waitWindow(/^在脚下建立诺曼文化村庄？$/);
    await h.click(/^确定$/);
    await h.waitMsg(/已建立文化村庄/, 8000, m);
    t.eq((await vi(t, "norman-1")).id, "norman-1", "清理前 norman-1 存在");
    await resetWorld(t);
    t.eq((await vi(t, "norman-1")).missing, 1, "resetWorld 后 norman-1 不存在");
    t.check(!fs.existsSync(t.server.file("plugins/MiniWorld/villages.yml")), "resetWorld 后 villages.yml 被清掉");
    t.check(!fs.existsSync(t.server.file("plugins/MiniWorld/village-players.yml")), "resetWorld 后 village-players.yml 被清掉");

    // ---------- 13. 七文化外观 ----------
    t.step("七文化 lint：uitest village lint 校验 7 文化 × 4 项目 × 3 阶段全部通过");
    m = t.server.mark();
    t.server.console("uitest village lint");
    await t.server.waitLog(/VILLAGE-LINT ok=/, 30000, m);
    await sleep(300);
    const lintLines = t.server.linesSince(m);
    const lintHead = lintLines.find((l) => /VILLAGE-LINT ok=/.test(l)) || "";
    const lintErrs = lintLines.filter((l) => /LINT-ERROR /.test(l));
    t.check(/VILLAGE-LINT ok=1 errors=0/.test(lintHead),
      `七文化 lint 通过（${lintHead}${lintErrs.length ? "；" + lintErrs.slice(0, 4).join(" | ") : ""}）`);

    t.step("七文化外观：7 种文化依次放置、推进项目 0 三阶段，方块数严格递增、地标命中、删除清空");
    const X3 = 700, Z3 = 700;
    await arena(t, X3, Y, Z3, 26, "stone", 20);
    await landAt(t, h, X3 + 0.5, Y + 1, Z3 + 0.5);
    const sevenCultures = [
      ["norman", "诺曼", "farmhouse"],
      ["indian", "印度", "painted_house"],
      ["maya", "玛雅", "stone_house"],
      ["japanese", "日本", "machiya"],
      ["byzantine", "拜占庭", "column_house"],
      ["seljuk", "塞尔柱", "mud_house"],
      ["inuit", "因纽特", "igloo"],
    ];
    for (const [cid, cname, proj] of sevenCultures) {
      const id = `${cid}-1`;
      t.eq((await vi(t, id)).missing, 1, `${cname}：放置前 ${id} 不存在`);
      m = h.mark();
      h.cmd(`jh village place ${cid} 测试${cname}`);
      await h.waitWindow(/^在脚下建立.+文化村庄？$/);
      await h.click(/^确定$/);
      await h.waitMsg(/已建立文化村庄/, 8000, m);
      await sleep(400);
      const v0 = await vi(t, id);
      t.eq(v0.culture, cid, `${cname}：文化字段 ${cid}`);
      t.eq(v0.current, proj, `${cname}：当前项目 ${proj}`);
      t.eq(v0.stage, 0, `${cname}：初始阶段 0`);

      const counts = [];
      let stage3Landmarks = [];
      for (let stage = 1; stage <= 3; stage++) {
        await t.server.cmd(`jh village advance ${id}`, /已推进村庄/, 8000);
        await sleep(350);
        const cnt = (await vcount(t, id, proj)).blocks;
        counts.push(cnt);
        const lms = await checkLandmarks(t, id, proj, stage, `${cname} ${proj} 阶段 ${stage}`);
        if (stage === 3) stage3Landmarks = lms;
        t.check(cnt > (counts[stage - 2] ?? 0), `${cname}：${proj} 阶段 ${stage} 方块数 ${cnt} 比上一阶段多（${counts.join(" → ")}）`);
      }
      t.check(counts[0] > 0 && counts[1] > counts[0] && counts[2] > counts[1], `${cname}：${proj} 三阶段方块数严格递增（${counts.join(" → ")}）`);
      t.eq((await vcount(t, id, proj)).blocks, counts[2], `${cname}：阶段 3 后地块保持 ${proj} 形态（${counts[2]} 块）`);

      m = h.mark();
      h.cmd(`jh village remove ${id}`);
      await h.waitWindow(/^删除村庄「.+」？/);
      await h.click(/^确定$/);
      await h.waitMsg(/已删除村庄/, 8000, m);
      await sleep(300);
      t.eq((await vi(t, id)).missing, 1, `${cname}：remove 后 ${id} 不存在`);
      const last = stage3Landmarks[0];
      t.check(!!last && await isBlock(t, last.x, last.y, last.z, "air"),
        `${cname}：remove 后地标 (${last?.x},${last?.y},${last?.z}) 变空气`);
    }
    await resetWorld(t);
  },
};
