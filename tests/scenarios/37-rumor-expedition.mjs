// 传闻奇遇：绿宝石买传闻纸条（行商固定入口 + 主菜单 + 命令）→ 模糊方向/距离区间指引（不泄露精确坐标）
//   → 主世界野外三种小营地（商队驿站/猎户歇脚点/古哨站残迹）→ 宝箱横向与收藏奖励、5 页行商手札、铜铃
//   → 开箱触发 InventoryOpenEvent 标记 looted、纸条提示被翻过；领地/水面/权限保护；周期批量刷新与 max-active-camps 上限。
import fs from "node:fs";
import { resetPlayer, arena, tp } from "./_lib.mjs";

function kv(line, offset = 2) {
  const out = {};
  for (const tok of line.trim().split(/\s+/).slice(offset)) {
    const i = tok.indexOf("=");
    if (i > 0) out[tok.slice(0, i)] = tok.slice(i + 1);
  }
  return out;
}

function sliceAfter(line, marker) {
  const idx = line.lastIndexOf(marker);
  return idx >= 0 ? line.slice(idx + marker.length) : line;
}

async function rumorInfo(t) {
  const line = await t.server.cmd("uitest rumor info", /uitest rumor info/, 8000);
  const d = kv(sliceAfter(line, "uitest rumor info"), 0);
  return { ...d, tracked: Number(d.tracked), fresh: Number(d.fresh), spawn: d.spawn };
}

async function campInfo(t, id) {
  const line = await t.server.cmd(`uitest rumor camp ${id}`, /uitest rumor camp/, 8000);
  const s = sliceAfter(line, "uitest rumor camp").trim();
  if (s === "none") return null;
  const d = kv(s, 0);
  return {
    ...d, kind: Number(d.kind), x: Number(d.x), y: Number(d.y), z: Number(d.z),
    looted: Number(d.looted), containers: Number(d.containers),
  };
}

async function lootInfo(t, id) {
  const line = await t.server.cmd(`uitest rumor loot ${id}`, /uitest rumor loot/, 8000);
  const d = kv(sliceAfter(line, "uitest rumor loot"), 0);
  return {
    stacks: Number(d.stacks), books: Number(d.books), pages: Number(d.pages),
    emeralds: Number(d.emeralds), diamonds: Number(d.diamonds), bells: Number(d.bells),
  };
}

async function invList(t, playerName) {
  const line = await t.server.cmd(`uitest inv ${playerName}`, /uitest inv/, 8000);
  const idx = line.indexOf("uitest inv ");
  const body = idx >= 0 ? line.slice(idx + "uitest inv ".length).trim() : line;
  const out = [];
  for (const tok of body.split(/\s+/)) {
    const parts = tok.split("#");
    if (parts.length !== 5) continue;
    out.push({
      slot: Number(parts[0]), mat: parts[1], count: Number(parts[2]),
      name: Buffer.from(parts[3], "base64").toString("utf8"),
      lore: Buffer.from(parts[4], "base64").toString("utf8"),
    });
  }
  return out;
}

async function emeraldCount(t, playerName) {
  return (await invList(t, playerName)).filter((x) => x.mat === "EMERALD").reduce((s, x) => s + x.count, 0);
}

async function notesOf(t, playerName) {
  return (await invList(t, playerName)).filter((x) => /传闻纸条/.test(x.name));
}

async function noteCount(t, playerName) {
  return (await notesOf(t, playerName)).reduce((s, x) => s + x.count, 0);
}

async function isBlock(t, x, y, z, block) {
  const line = await t.server.cmd(`minecraft:execute if block ${x} ${y} ${z} minecraft:${block}`, /Test passed|Test failed/, 5000);
  return /passed/.test(line);
}

async function spread(t, name, x, z) {
  const tryAt = async (cx, cz, radii) => {
    let lastLine = "";
    for (const r of radii) {
      const line = await t.server.cmd(`minecraft:execute in minecraft:overworld run minecraft:spreadplayers ${cx} ${cz} 0 ${r} false ${name}`, /Spread \d+ entity|Could not spread/i, 8000);
      lastLine = line;
      if (/Could not spread/i.test(line)) continue;
      await t.sleep(400);
      const posLine = await t.server.cmd(`minecraft:data get entity ${name} Pos`, /has the following entity data/i, 5000);
      const m = posLine.match(/\[\s*(-?[\d.]+)d?,\s*(-?[\d.]+)d?,\s*(-?[\d.]+)d?\s*\]/);
      if (!m) throw new Error("解析落点 Pos 失败：" + posLine);
      return { line, pos: { x: Number(m[1]), y: Number(m[2]), z: Number(m[3]) } };
    }
    return { line: lastLine, pos: null };
  };
  let res = await tryAt(x, z, [8, 20, 48, 80]);
  if (res.pos) return res.pos;
  let lastLine = res.line;
  // 目标点可能是海面/未加载区块：围绕目标偏移若干候选中心并临时强加载 3×3 区块再试
  const shifts = [[0, 0], [64, 0], [-64, 0], [0, 64], [0, -64], [128, 0], [-128, 0], [0, 128], [0, -128], [192, 0], [-192, 0], [0, 192], [0, -192], [128, 128], [-128, 128], [128, -128], [-128, -128]];
  for (const [dx, dz] of shifts) {
    const cx = x + dx, cz = z + dz;
    const fx1 = cx - 16, fz1 = cz - 16, fx2 = cx + 16, fz2 = cz + 16;
    await t.server.cmd(`minecraft:execute in minecraft:overworld run minecraft:forceload add ${fx1} ${fz1} ${fx2} ${fz2}`).catch(() => {});
    await t.sleep(600);
    try {
      res = await tryAt(cx, cz, [8, 20, 48, 80]);
      if (res.pos) return res.pos;
      lastLine = res.line;
    } finally {
      await t.server.cmd(`minecraft:execute in minecraft:overworld run minecraft:forceload remove ${fx1} ${fz1} ${fx2} ${fz2}`).catch(() => {});
    }
  }
  throw new Error(`spread 失败（${name} 在 ${x},${z}）：${lastLine}`);
}

const DIRS8 = ["正北", "东北", "正东", "东南", "正南", "西南", "正西", "西北"];
// 与 RumorManager.readNote 完全相同的公式：按服务端真实落点与设定 yaw 计算期望线索文本
function expectClue(pos, yaw, tx, tz) {
  const deg = (Math.atan2(tx - pos.x, -(tz - pos.z)) * 180 / Math.PI + 360) % 360;
  const dir = DIRS8[Math.floor((((deg % 360) + 360) % 360) / 45 + 0.5) % 8];
  const d = Math.hypot(tx - pos.x, tz - pos.z);
  const lo = Math.floor(d / 50) * 50;
  const faceDeg = ((yaw + 180) % 360 + 360) % 360;
  const diff = ((deg - faceDeg + 540) % 360) - 180;
  const turnAbs = Math.round(Math.abs(diff) / 5) * 5;
  return { deg, dir, d, lo, diff, turnAbs };
}

let curT = null;
function t_global_check_reset(t) { curT = t; }
function t_global_check(cond, msg) { curT.check(cond, msg); }
function assertTurnMatches(text, e, label) {
  if (Math.abs(e.diff) <= 20) t_global_check(text.includes("往前直走就行"), label + ` 偏角 ${e.diff.toFixed(1)}° ≤20° 提示直走（${text}）`);
  else if (e.diff > 0) t_global_check(new RegExp("往右转约 " + e.turnAbs + "°").test(text), label + ` 提示往右转约 ${e.turnAbs}°（实际 ${text}）`);
  else t_global_check(new RegExp("往左转约 " + e.turnAbs + "°").test(text), label + ` 提示往左转约 ${e.turnAbs}°（实际 ${text}）`);
}

async function abandonAll(t, p) {
  const m = p.cmd("abandonallclaims confirm");
  const r = await p.waitMsg(/确认：放弃你所有的领地|你还没有领地/, 5000, m).catch(() => null);
  if (r && /确认：放弃/.test(r.text)) {
    const ok = p.cmd("jh ok");
    await p.waitMsg(/已放弃全部领地|你还没有领地|放弃失败/, 8000, ok).catch(() => {});
  }
}

export default {
  title: "传闻奇遇：绿宝石传闻纸条与主世界小营地",
  timeout: 300000,
  async run(t) {
    const p = await t.bot("TestPlayer");
    const h = await t.bot("Hachimew", { acceptPack: true });
    t.cleanup(async () => {
      await abandonAll(t, p).catch(() => {});
      await t.server.cmd("minecraft:forceload remove all").catch(() => {});
    });
    await resetPlayer(t, "TestPlayer");
    await resetPlayer(t, "Hachimew");
    await t.server.cmd("execute in minecraft:overworld run minecraft:gamerule spawn_mobs false");
    await t.server.cmd("minecraft:gamerule advance_time false");
    await t.server.cmd("minecraft:time set 1000");
    await t.server.cmd("minecraft:weather clear");
    await t.server.cmd("minecraft:kill @e[type=!player]").catch(() => {});

    t.step("绿宝石不足时买传闻：先查绿宝石，不扣钱也不选址/新建营地");
    const riPoor0 = await rumorInfo(t);
    t.eq(await emeraldCount(t, "TestPlayer"), 0, "TestPlayer 初始没有绿宝石");
    const mPoor0 = p.cmd("jh rumor buy");
    await p.waitMsg(/绿宝石不够/, 8000, mPoor0);
    await t.sleep(500);
    const riPoor1 = await rumorInfo(t);
    t.eq(riPoor1.tracked, riPoor0.tracked, `绿宝石不够时没有新建营地（tracked ${riPoor0.tracked}→${riPoor1.tracked}）`);
    t.eq(riPoor1.fresh, riPoor0.fresh, `绿宝石不够时未搜刮营地数不变（fresh ${riPoor0.fresh}→${riPoor1.fresh}）`);

    // ---------- 三种小营地显式生成与校验 ----------
    t.step("在主世界自然地皮生成三种小营地（商队驿站 / 猎户歇脚点 / 古哨站残迹），不碰领地/水面/出生点保护");
    const ri0 = await rumorInfo(t);
    const [spx, spz] = ri0.spawn.split(",").map(Number);
    t.trace(`主世界出生点：${spx}, ${spz}；初始传闻状态：${JSON.stringify(ri0)}`);

    // 生成多圈离出生点 ≥165 格、彼此间距 ≥112 格的候选点（测试 override min-camp-spacing 为 90，留足余量）。
    // 世界种子不同，出生点附近可能是大片海洋/山地；候选点要够多且被拒的点不再重复试，避免偶然找不到三块自然地皮。
    const grid = [];
    for (const [rad, n, phase] of [[190, 12, 4], [260, 14, 9], [340, 16, 0], [430, 20, 13], [530, 24, 7], [640, 28, 11], [750, 32, 5]]) {
      for (let i = 0; i < n; i++) {
        const a = ((i * 360) / n + phase) * Math.PI / 180;
        const gx = Math.round(spx + Math.cos(a) * rad);
        const gz = Math.round(spz + Math.sin(a) * rad);
        if (Math.hypot(gx - spx, gz - spz) < 165) continue;
        if (grid.some((g) => Math.hypot(g.x - gx, g.z - gz) < 112)) continue;
        grid.push({ x: gx, z: gz });
      }
    }
    t.check(grid.length >= 40, `准备了 ${grid.length} 个互不干扰的自然点候选`);

    const bad = new Set();
    const spawned = [];
    for (const kind of [0, 1, 2]) {
      let got = null;
      for (let gi = 0; gi < grid.length; gi++) {
        const g = grid[gi];
        if (bad.has(gi)) continue;
        if (spawned.some((s) => Math.hypot(s.x - g.x, s.z - g.z) < 112)) continue;
        const line = await t.server.cmd(`jh rumor spawnat ${g.x} ${g.z} ${kind}`, /已生成传闻营地|未能生成营地/, 8000);
        const m = line.match(/已生成传闻营地 (camp-\d+)/);
        if (m) { got = { id: m[1], kind, x: g.x, z: g.z }; break; }
        if (/未能生成营地/.test(line)) bad.add(gi);
      }
      t.check(got != null, `种类 ${kind} 的营地成功在自然地皮生成（不被选址规则误拦到完全找不到）`);
      spawned.push(got);
    }

    t.step("营地结构方块、宝箱奖励（附魔书/绿宝石/钻石/故事残页/商队铜铃）、无刷怪笼");
    for (const c of spawned) {
      const info = await campInfo(t, c.id);
      const [chx, , chz] = info.chest.split(",").map(Number);
      // 野外营地生成后不做永久强加载（避免占内存），测试读方块/NBT 时临时强加载检查完即释放
      const fx1 = Math.min(info.x - 10, chx - 4), fz1 = Math.min(info.z - 10, chz - 4);
      const fx2 = Math.max(info.x + 10, chx + 4), fz2 = Math.max(info.z + 10, chz + 4);
      await t.server.cmd(`minecraft:forceload add ${fx1} ${fz1} ${fx2} ${fz2}`, /Marked|already|chunks|强加载|加载/i, 8000).catch(() => {});
      await t.sleep(600);
      t.check(info && info.kind === c.kind && info.looted === 0 && info.containers >= 1,
        `${c.id} 初始未搜刮（looted=0）、类型 ${c.kind}、容器数 ${info?.containers}`);
      const loot = await lootInfo(t, c.id);
      t.check(loot.stacks >= 6 && loot.books >= 1 && loot.pages === 1 && loot.emeralds >= 2 && loot.diamonds >= 1 && loot.bells >= 1,
        `${c.id} 宝箱含附魔书(${loot.books})、残页(${loot.pages})、绿宝石(${loot.emeralds})、钻石(${loot.diamonds})、铜铃(${loot.bells})`);
      const chestNbt = await t.server.cmd(`minecraft:data get block ${info.chest.replaceAll(",", " ")} Items`, /has the following.*data|following block entity data|Items|That position is not loaded/i, 8000);
      t.check(/行商手札/.test(chestNbt) && /emerald/.test(chestNbt) && /book/.test(chestNbt),
        `${c.id} 世界里的原版箱子 NBT 中实物包含行商手札、绿宝石和附魔书`);

      if (c.kind === 0) {
        t.check(await isBlock(t, info.x - 4, info.y + 2, info.z - 3, "white_wool")
          && await isBlock(t, info.x + 4, info.y + 2, info.z + 4, "orange_wool")
          && await isBlock(t, info.x, info.y, info.z, "campfire"),
          "商队驿站：白篷货车、橙色摊棚与燃烧的营火都是真方块");
      } else if (c.kind === 1) {
        t.check(await isBlock(t, info.x - 4, info.y + 2, info.z - 1, "brown_wool")
          && await isBlock(t, info.x, info.y, info.z + 2, "fletching_table"),
          "猎户歇脚点：棕色 A 字帐篷与制箭台都是真方块");
      } else {
        t.check(await isBlock(t, info.chest.split(",")[0], info.chest.split(",")[1], info.chest.split(",")[2], "chest")
          && await isBlock(t, info.x - 5, info.y + 2, info.z - 5, "oak_log"),
          "古哨站残迹：地面补给箱与木瞭望台柱都是真方块");
      }
      t.check(!(await isBlock(t, info.x, info.y, info.z, "spawner")), `${c.id} 营地中心没有刷怪笼`);
      await t.server.cmd(`minecraft:forceload remove ${fx1} ${fz1} ${fx2} ${fz2}`).catch(() => {});
    }

    // ---------- 三条购买通道与限购/防重/不扣费规则 ----------
    t.step("三条购买通道：/jh rumor buy、/menu rumor 箱子页、文化村庄行商页固定按钮（slot 48，不动特产池）");
    await t.server.cmd("minecraft:give TestPlayer minecraft:emerald 12");
    await t.sleep(400);
    t.eq(await emeraldCount(t, "TestPlayer"), 12, "TestPlayer 拿到 12 颗绿宝石");

    const mB1 = p.cmd("jh rumor buy");
    await p.waitMsg(/传闻纸条已到手/, 8000, mB1);
    await t.sleep(600);
    t.eq(await emeraldCount(t, "TestPlayer"), 10, "命令买第 1 张纸条扣 2 颗绿宝石（12→10）");
    t.eq(await noteCount(t, "TestPlayer"), 1, "背包出现第 1 张传闻纸条");
    const n0 = (await notesOf(t, "TestPlayer"))[0];
    t.check(n0 && /自出生点往「/.test(n0.lore) && /右键纸条/.test(n0.lore), `纸条 Lore 写有模糊方向线索和查看提示（${n0?.lore?.slice(0, 90)}）`);

    t.step("新纸条只在 PDC 存营地编号，不再存 rumor_note_pos 坐标；Lore 也不含坐标");
    const pdcLine = await t.server.cmd("uitest rumor notepdc TestPlayer", /uitest rumor notepdc/, 8000);
    const pdc = kv(sliceAfter(pdcLine, "uitest rumor notepdc"), 0);
    t.check(/^camp-\d+$/.test(pdc.camp || ""), `纸条 PDC 记录营地编号（camp=${pdc.camp}）`);
    t.eq(pdc.haspos, "0", "纸条 PDC 没有 rumor_note_pos 坐标字段");
    t.eq(pdc.lorecoord, "0", "纸条 Lore 不含 x,z 坐标");
    const invNbt = await t.server.cmd("minecraft:data get entity TestPlayer Inventory", /has the following entity data|Inventory/i, 8000);
    t.check(/rumor_note_camp/.test(invNbt) && !/rumor_note_pos/.test(invNbt) && !/-?\d+;-?\d+/.test(invNbt),
      "玩家背包里纸条 NBT 含 rumor_note_camp、无 rumor_note_pos / x;z 坐标");

    t.step("纸条右键可交互方块放行；右键普通方块取消原版并读纸条");
    const nbx = Math.floor(p.pos.x) + 2, nby = Math.floor(p.pos.y), nbz = Math.floor(p.pos.z);
    await t.server.cmd(`minecraft:setblock ${nbx} ${nby} ${nbz} minecraft:chest`);
    await t.sleep(300);
    const nbChest = await t.server.cmd(`uitest rumor noteblock TestPlayer ${nbx} ${nby} ${nbz}`, /uitest rumor noteblock/, 8000);
    t.check(/mat=CHEST cancelled=0/.test(nbChest), `纸条右键箱子事件不被取消（${nbChest.trim()}）`);
    const nbSpurious = await p.waitMsg(/传闻线索/, 600, p.mark()).catch(() => null);
    t.check(!nbSpurious, "右键箱子没有误触读纸条");
    await t.server.cmd(`minecraft:setblock ${nbx} ${nby} ${nbz} minecraft:dirt`);
    await t.sleep(300);
    const mNB = p.mark();
    const nbDirt = await t.server.cmd(`uitest rumor noteblock TestPlayer ${nbx} ${nby} ${nbz}`, /uitest rumor noteblock/, 8000);
    t.check(/mat=DIRT cancelled=1/.test(nbDirt), `纸条右键普通方块取消原版（${nbDirt.trim()}）`);
    await p.waitMsg(/传闻线索/, 8000, mNB);
    await t.server.cmd(`minecraft:setblock ${nbx} ${nby} ${nbz} minecraft:air`).catch(() => {});

    await t.sleep(1000);
    p.cmd("menu rumor");
    await p.waitWindow(/^传闻奇遇$/);
    t.check(p.findSlot(/^购买传闻纸条$/) && p.findSlot(/^阅读背包里的传闻纸条$/) && p.findSlot(/^返回菜单$/),
      "传闻奇遇箱子回退页有购买、阅读、返回按钮");
    const mB2 = p.mark();
    await p.click(/^购买传闻纸条$/);
    await p.waitMsg(/传闻纸条已到手/, 8000, mB2);
    await p.waitWindow(/^传闻奇遇$/);
    await t.sleep(500);
    t.eq(await emeraldCount(t, "TestPlayer"), 8, "菜单买第 2 张纸条再扣 2 颗绿宝石（10→8）");
    await p.click(/^阅读背包里的传闻纸条$/);
    await p.waitMsg(/传闻线索/, 8000);
    await t.sleep(300);
    t.check(p.bot.currentWindow == null, "点箱子页「阅读背包里的传闻纸条」关掉界面并在聊天栏给线索");

    p.cmd("jh village");
    await p.waitWindow(/^文化村庄$/);
    await p.click(/^行商$/);
    await p.waitWindow(/^行商$/);
    const noteBtn = p.findSlot(/^传闻纸条/);
    t.check(noteBtn && noteBtn.slot === 48, `行商箱子页固定 slot 48 是传闻纸条按钮（实际 ${noteBtn?.slot}）`);
    await t.sleep(1000); // 买传闻 0.8s 冷却
    const mB3 = p.mark();
    await p.click(/^传闻纸条/);
    await p.waitMsg(/传闻纸条已到手/, 8000, mB3);
    await t.sleep(600);
    t.eq(await emeraldCount(t, "TestPlayer"), 6, "行商页买第 3 张纸条扣 2 颗绿宝石（8→6）");
    t.eq(await noteCount(t, "TestPlayer"), 3, "背包有 3 张分别指向 3 处不同未搜刮营地的纸条");

    t.step("防重复扣费与每日限购：包里已集齐所有未搜刮营地线索时不扣绿宝石；每天最多 4 张");
    await t.sleep(1000);
    const mDup = p.cmd("jh rumor buy");
    await p.waitMsg(/都已经各有一张纸条/, 8000, mDup);
    await t.sleep(400);
    t.eq(await emeraldCount(t, "TestPlayer"), 6, "重复传闻拒绝购买时不扣绿宝石（仍 6 颗）");
    t.eq(await noteCount(t, "TestPlayer"), 3, "拒绝购买时不多发纸条");

    await t.server.cmd("minecraft:clear TestPlayer minecraft:paper");
    await t.sleep(400);
    await t.sleep(1000);
    const mB4 = p.cmd("jh rumor buy");
    await p.waitMsg(/传闻纸条已到手/, 8000, mB4);
    await t.sleep(500);
    t.eq(await emeraldCount(t, "TestPlayer"), 4, "第 4 张购买成功（6→4 颗绿宝石）");
    await t.sleep(1000);
    const mB5 = p.cmd("jh rumor buy");
    await p.waitMsg(/每天最多 4 张/, 8000, mB5);
    await t.sleep(400);
    t.eq(await emeraldCount(t, "TestPlayer"), 4, "超过每天 4 张上限拒绝购买且不扣绿宝石");

    t.step("绿宝石不足拒绝购买：Hachimew 只有 1 颗绿宝石时买 2 颗的纸条不扣钱也不发纸");
    await t.server.cmd("minecraft:clear Hachimew");
    await t.server.cmd("minecraft:give Hachimew minecraft:emerald 1");
    await t.sleep(300);
    const mPoorR = h.cmd("jh rumor buy");
    await h.waitMsg(/绿宝石不够/, 8000, mPoorR);
    await t.sleep(400);
    t.eq(await emeraldCount(t, "Hachimew"), 1, "绿宝石不足时 Hachimew 的 1 颗绿宝石没被动");
    t.eq(await noteCount(t, "Hachimew"), 0, "绿宝石不足时没有发纸条");

    // ---------- 纸条实时方向、距离区间、左右转向、不泄露精确坐标 ----------
    t.step("纸条按当前位置实时算八方位、50 格宽距离区间、朝向差（右转 90°），聊天与 Lore 均不泄露精确坐标");
    await t.server.cmd("minecraft:give Hachimew minecraft:emerald 6");
    await t.sleep(300);
    const mHB = h.cmd("jh rumor buy");
    await h.waitMsg(/传闻纸条已到手/, 8000, mHB);
    await t.sleep(400);
    const ncLine = await t.server.cmd("uitest rumor notecamp Hachimew", /uitest rumor notecamp/, 8000);
    const noteCampId = ncLine.trim().split(/\s+/).pop();
    t.check(/^camp-\d+$/.test(noteCampId), `读到 Hachimew 纸条指向的营地编号：${noteCampId}`);
    const tc = await campInfo(t, noteCampId);
    t.check(tc != null, "纸条指向的营地在追踪表里存在");

    // 1) 营地西侧约 160 格（spread 安全落点后读取真实坐标计算期望方向/区间/转向）
    t_global_check_reset(t);
    const p1 = await spread(t, "Hachimew", tc.x - 160, tc.z);
    await t.server.cmd("minecraft:execute as Hachimew at @s run minecraft:tp @s ~ ~ ~ 0 0", /Teleported|teleported/i, 5000);
    await t.sleep(300);
    const e1 = expectClue(p1, 0, tc.x, tc.z);
    const mU1 = h.mark();
    await t.server.cmd("uitest rumor usenote Hachimew", /uitest rumor usenote done/, 8000);
    const clue1 = await h.waitMsg(/传闻线索/, 8000, mU1);
    t.check(clue1.text.includes("往 " + e1.dir), `按真实落点算出的八方位 ${e1.dir} 与线索一致（${clue1.text}）`);
    if (e1.d >= 64) t.check(clue1.text.includes(`大约 ${e1.lo}～${e1.lo + 50} 格`), `距离给出真实落点所在的 50 格模糊区间 ${e1.lo}～${e1.lo + 50}（${clue1.text}）`);
    assertTurnMatches(clue1.text, e1, "落点1");
    t.check(!/\(\s*-?\d+\s*,\s*-?\d+/.test(clue1.text) && !clue1.text.includes(`${tc.x},${tc.z}`) && !/\d+\.\d+/.test(clue1.text),
      "聊天线索不包含精确坐标或小数坐标");

    // 2) 换到营地北侧约 160 格且朝东（yaw=-90），按新落点重新计算方向与左右转向，验证不是静态纸条文案
    const p2 = await spread(t, "Hachimew", tc.x, tc.z - 160);
    await t.server.cmd("minecraft:execute as Hachimew at @s run minecraft:tp @s ~ ~ ~ -90 0", /Teleported|teleported/i, 5000);
    await t.sleep(300);
    const e2 = expectClue(p2, -90, tc.x, tc.z);
    const mU2 = h.mark();
    await t.server.cmd("uitest rumor usenote Hachimew", /uitest rumor usenote done/, 8000);
    const clue2 = await h.waitMsg(/传闻线索/, 8000, mU2);
    t.check(clue2.text.includes("往 " + e2.dir), `换站位后线索方向实时变为 ${e2.dir}（${clue2.text}）`);
    if (e2.d >= 64) t.check(clue2.text.includes(`大约 ${e2.lo}～${e2.lo + 50} 格`), `换站位后距离区间同步更新为 ${e2.lo}～${e2.lo + 50} 格（${clue2.text}）`);
    assertTurnMatches(clue2.text, e2, "落点2");

    // ---------- 开箱 looted 持久化与纸条「被翻过」提示 ----------
    t.step("打开营地补给箱触发 InventoryOpenEvent 标记 looted；之后读同一张纸条提示已被人翻过；YAML 原子保存无 .tmp 残留");
    const cChest = tc.chest.split(",").map(Number);
    await spread(t, "Hachimew", cChest[0] + 2, cChest[2] + 2);
    t.check(tc.barrel && tc.barrel !== "-", `目标营地有食物木桶容器（${tc.barrel}）`);
    const mBarrel = h.mark();
    await t.server.cmd(`uitest rumor openbarrel Hachimew ${noteCampId}`, /uitest rumor openbarrel ok=1/, 8000);
    for (let i = 0; i < 20 && !h.bot.currentWindow; i++) await t.sleep(150);
    t.check(h.bot.currentWindow != null, "营地食物木桶能正常打开在玩家屏幕上");
    h.closeWindow();
    await t.sleep(400);
    t.eq((await campInfo(t, noteCampId)).looted, 0, "只打开食物木桶不把营地标记为已搜刮（looted 仍为 0）");
    const barrelLootMsg = await h.waitMsg(/你找到了传闻中的营地补给/, 500, mBarrel).catch(() => null);
    t.check(!barrelLootMsg, "开木桶没有弹出主奖励箱的搜刮提示");

    const mOpen = h.mark();
    await t.server.cmd(`uitest rumor open Hachimew ${noteCampId}`, /uitest rumor open ok=1/, 8000);
    await h.waitMsg(/你找到了传闻中的营地补给/, 8000, mOpen);
    for (let i = 0; i < 20 && !h.bot.currentWindow; i++) await t.sleep(150);
    t.check(h.bot.currentWindow != null, "营地补给箱以真实箱子库存打开在玩家屏幕上");
    h.closeWindow();
    await t.sleep(400);
    const afterLootInfo = await campInfo(t, noteCampId);
    t.eq(afterLootInfo.looted, 1, "开箱后 camps 记录 looted=1");

    const mU3 = h.mark();
    await t.server.cmd("uitest rumor usenote Hachimew", /uitest rumor usenote done/, 8000);
    const clue3 = await h.waitMsg(/传闻线索/, 8000, mU3);
    t.check(/已经被人翻过/.test(clue3.text), `已搜刮营地后再读纸条会提示补给被翻过（${clue3.text}）`);

    const ymlPath = t.server.file("plugins/MiniWorld/rumors.yml");
    t.check(fs.existsSync(ymlPath), "plugins/MiniWorld/rumors.yml 已落盘保存");
    const yml = fs.readFileSync(ymlPath, "utf8");
    t.check(yml.includes(`${noteCampId}:`) && /looted: true/.test(yml), "rumors.yml 里持久化了该营地 id 和 looted: true");
    const tmpFiles = fs.readdirSync(t.server.file("plugins/MiniWorld")).filter((f) => f.endsWith(".tmp"));
    t.eq(tmpFiles.length, 0, "plugins/MiniWorld 目录下没有残留 .tmp 临时文件");

    // ---------- 权限、水面与玩家领地保护（放在周期批刷之前，camps 集合保持干净） ----------
    t.step("保护规则：非管理员不能手动生成；水面拒绝生成且不改水面方块；玩家领地内拒绝生成且不破坏领地");
    const riPre = await rumorInfo(t);
    const mPerm = p.cmd("jh rumor spawn 1");
    await p.waitMsg(/只有管理员/, 5000, mPerm);
    await t.sleep(300);
    const riPost = await rumorInfo(t);
    t.eq(riPost.tracked, riPre.tracked, "非管理员执行 rumor spawn 被拒绝且营地数没增加");

    // 找一个离出生点和所有已知营地都很远的坐标做 15×15 水面测试池
    let wx = spx + 560, wz = spz + 560;
    const allKnownPts = [...spawned.map((s) => ({ x: s.x, z: s.z }))];
    while (Math.hypot(wx - spx, wz - spz) < 200 || allKnownPts.some((pt) => Math.hypot(pt.x - wx, pt.z - wz) < 150)) {
      wx += 150;
    }
    await t.server.cmd(`minecraft:forceload add ${wx - 16} ${wz - 16} ${wx + 16} ${wz + 16}`).catch(() => {});
    await t.sleep(800);
    await t.server.cmd(`minecraft:fill ${wx - 7} 198 ${wz - 7} ${wx + 7} 198 ${wz + 7} stone`);
    await t.server.cmd(`minecraft:fill ${wx - 7} 199 ${wz - 7} ${wx + 7} 201 ${wz + 7} water`);
    const wLine = await t.server.cmd(`jh rumor spawnat ${wx} ${wz} 0`, /已生成传闻营地|未能生成营地/, 8000);
    t.check(/未能生成营地/.test(wLine), `水面测试池拒绝生成营地（${wLine.trim()}）`);
    t.check(await isBlock(t, wx, 201, wz, "water"), "拒绝后水面方块保持原样没有被填掉或覆盖");
    // 对照实验：把同一坐标的水池抽干铺成平坦草方块，其他条件不变，验证确实能建营地（证明刚才拒绝原因是水面本身）
    await t.server.cmd(`minecraft:fill ${wx - 7} 199 ${wz - 7} ${wx + 7} 206 ${wz + 7} air`);
    await t.server.cmd(`minecraft:fill ${wx - 7} 198 ${wz - 7} ${wx + 7} 198 ${wz + 7} grass_block`);
    await t.sleep(400);
    const wDry = await t.server.cmd(`jh rumor spawnat ${wx} ${wz} 0`, /已生成传闻营地|未能生成营地/, 8000);
    t.check(/已生成传闻营地/.test(wDry), `抽干水面铺平草地后同一坐标可以生成营地（对照实验通过：${wDry.trim()}）`);
    await t.server.cmd(`minecraft:forceload remove ${wx - 16} ${wz - 16} ${wx + 16} ${wz + 16}`).catch(() => {});

    // 玩家草地领地里也不能刷营地
    let cxp = wx - 220, czp = wz;
    while (allKnownPts.some((pt) => Math.hypot(pt.x - cxp, pt.z - czp) < 150) || Math.hypot(cxp - spx, czp - spz) < 180) {
      cxp -= 150;
    }
    await arena(t, cxp, 150, czp, 20, "grass_block");
    // 行商页购买后会重开自身窗口，圈地前必须先关掉，否则窗口底部玩家背包格不与 bot.inventory 同步
    p.closeWindow();
    await t.sleep(400);
    if (p.bot.currentWindow) { p.closeWindow(); await t.sleep(300); }
    await t.server.cmd("adjustbonusclaimblocks TestPlayer 5000");
    await t.server.cmd("minecraft:give TestPlayer minecraft:golden_shovel 1", /Golden Shovel|金铲子/i, 5000);
    await p.waitItem(/金铲子|Golden Shovel/i);
    await p.hold(/金铲子|Golden Shovel|golden_shovel/i);
    await tp(t, p, cxp + 0.5, 150, czp + 0.5);
    await p.ask("claim 5", /领地已创建/, 10000);
    const clLine = await t.server.cmd(`jh rumor spawnat ${cxp} ${czp} 0`, /已生成传闻营地|未能生成营地/, 8000);
    t.check(/未能生成营地/.test(clLine), `玩家领地内拒绝生成营地（${clLine.trim()}）`);
    t.check(await isBlock(t, cxp, 149, czp, "grass_block") && !(await isBlock(t, cxp, 150, czp, "chest")),
      "领地草地原样保留，没有被铺地基或塞箱子");

    // 偏移领地：营地中心与四角都落在领地外，但 footprint 左边缘和领地右边缘重叠 2 格
    const offX = cxp + 12, offZ = czp;
    const offLine = await t.server.cmd(`jh rumor spawnat ${offX} ${offZ} 0`, /已生成传闻营地|未能生成营地/, 8000);
    t.check(/未能生成营地/.test(offLine), `仅 footprint 边缘与领地重叠（中心/四角都不在领地内）也拒绝生成（${offLine.trim()}）`);
    t.check(await isBlock(t, cxp, 149, czp, "grass_block") && !(await isBlock(t, offX, 149, offZ, "chest")),
      "偏移领地测试后草地保持原样，没有铺地基或塞箱子");

    await abandonAll(t, p);
    const offOk = await t.server.cmd(`jh rumor spawnat ${offX} ${offZ} 0`, /已生成传闻营地|未能生成营地/, 8000);
    t.check(/已生成传闻营地/.test(offOk), `放弃领地后同一偏移坐标可以正常生成营地（对照实验：${offOk.trim()}）`);
    await t.server.cmd("adjustbonusclaimblocks TestPlayer -5000").catch(() => {});
    await t.server.cmd("minecraft:clear TestPlayer minecraft:golden_shovel").catch(() => {});

    // ---------- footprint 里有玩家现成箱子/人工方块：拒绝选址，绝不往玩家容器里塞战利品 ----------
    t.step("营地 footprint 内有玩家现成箱子/人工方块时拒绝生成，不覆盖、不装填、不标记 looted");
    let pcx = wx - 440, pcz = wz;
    while (allKnownPts.some((pt) => Math.hypot(pt.x - pcx, pt.z - pcz) < 150) || Math.hypot(pcx - spx, pcz - spz) < 180
        || Math.hypot(pcx - offX, pcz - offZ) < 150) {
      pcx -= 150;
    }
    await arena(t, pcx, 150, pcz, 12, "grass_block");
    // 放在商队驿站种类 0 的主箱位置 (cx-3, baseY, cz-3)：不在 9 个地形采样点里，但在地形 footprint 与旧 ensureContainer 搜索范围内
    const preChest = `${pcx - 3} 150 ${pcz - 3}`;
    await t.server.cmd(`minecraft:setblock ${preChest} minecraft:chest`);
    await t.sleep(300);
    const riChest0 = await rumorInfo(t);
    const preLine = await t.server.cmd(`jh rumor spawnat ${pcx} ${pcz} 0`, /已生成传闻营地|未能生成营地/, 8000);
    t.check(/未能生成营地/.test(preLine), `footprint 内有玩家箱子时拒绝生成营地（${preLine.trim()}）`);
    const riChest1 = await rumorInfo(t);
    t.eq(riChest1.tracked, riChest0.tracked, "拒绝后没有新增营地追踪记录");
    const preNbt = await t.server.cmd(`minecraft:data get block ${preChest} Items`, /no elements|no data|block data|Items|not loaded/i, 8000);
    t.check(!/emerald|行商手札|diamond|book/i.test(preNbt), `玩家原有箱子仍为空，没有被塞入营地战利品（${preNbt.trim()}）`);
    t.check(await isBlock(t, pcx - 3, 150, pcz - 3, "chest"), "玩家原有箱子没有被覆盖、替换或拆掉");
    await t.server.cmd(`minecraft:setblock ${preChest} minecraft:air`);
    await t.sleep(300);
    const chestOk = await t.server.cmd(`jh rumor spawnat ${pcx} ${pcz} 0`, /已生成传闻营地|未能生成营地/, 8000);
    t.check(/已生成传闻营地/.test(chestOk), `移走玩家箱子后同一坐标可以正常生成营地（对照实验：${chestOk.trim()}）`);
    const chestCampId = (chestOk.match(/已生成传闻营地 (camp-\d+)/) || [])[1];
    t.check(chestCampId != null && (await lootInfo(t, chestCampId)).emeralds >= 2,
      `移走玩家箱子后新建的营地宝箱正常装填战利品（${chestCampId}）`);

    // ---------- 周期自动批刷与 max-active-camps 上限 ----------
    t.step("周期传闻批刷：开启自动刷新触发一次以上能生成 1～2 处营地，未搜刮数达到上限后不再滥刷");
    await spread(t, "TestPlayer", spx + 140, spz + 140);
    await spread(t, "Hachimew", spx - 140, spz - 140);
    const riBeforeBatch = await rumorInfo(t);
    let guard = 0;
    while (guard++ < 14) {
      const cur = await rumorInfo(t);
      if (cur.fresh >= 12) break;
      await t.server.cmd("uitest rumor tick", /uitest rumor tick/, 8000);
      await t.sleep(300);
    }
    const riAtCap = await rumorInfo(t);
    t.check(riAtCap.tracked > riBeforeBatch.tracked && riAtCap.fresh > riBeforeBatch.fresh,
      `周期批刷确实生成了新营地（tracked ${riBeforeBatch.tracked}→${riAtCap.tracked}，fresh ${riBeforeBatch.fresh}→${riAtCap.fresh}）`);
    t.check(riAtCap.fresh <= 12, `未搜刮营地数不超过测试上限 12（当前 ${riAtCap.fresh}）`);
    await t.server.cmd("uitest rumor tick", /uitest rumor tick/, 8000);
    await t.sleep(300);
    const riExtra = await rumorInfo(t);
    t.check(riExtra.fresh <= 12, `已达上限后再触发周期任务也不会超过上限（${riExtra.fresh} ≤ 12）`);

    // ---------- 低频率清理：超期未搜刮营地、被拆主奖励箱的营地、失效纸条友好提示 ----------
    t.step("周期清理：未搜刮营地超过 track-days 也过期；被拆主奖励箱的营地记录移除；旧纸条读时给友好提示且不消耗");
    const expireCamp = spawned.find((c) => c.id !== noteCampId) || spawned[0];
    const ageLine = await t.server.cmd(`uitest rumor age ${expireCamp.id} 30`, /uitest rumor age/, 8000);
    t.check(/ok=1/.test(ageLine), `把未搜刮营地 ${expireCamp.id} 的创建时间拨前 30 天（超过 track-days=21）`);
    const tickAfterAge = await t.server.cmd("uitest rumor tick", /uitest rumor tick/, 15000);
    t.check(/scheduledRan/.test(tickAfterAge), "周期任务正常执行（清理与自动补充生成互不阻塞）");
    await t.sleep(300);
    t.eq(await campInfo(t, expireCamp.id), null, "周期任务清掉了超期的未搜刮营地记录（不再永久占用 active 名额）");

    await t.server.cmd(`uitest rumor age ${noteCampId} 30`, /uitest rumor age/, 8000);
    const pruneLine = await t.server.cmd("uitest rumor prune", /uitest rumor prune/, 8000);
    t.check(/changed=1/.test(pruneLine), `清理任务移除超期的已搜刮营地 ${noteCampId}（${pruneLine.trim()}）`);
    t.eq(await campInfo(t, noteCampId), null, "超期的已搜刮营地记录已从追踪表移除");
    const notesBeforeStale = await noteCount(t, "Hachimew");
    const mStale = h.mark();
    await t.server.cmd("uitest rumor usenote Hachimew", /uitest rumor usenote done/, 8000);
    const staleMsg = await h.waitMsg(/已经过时/, 8000, mStale);
    t.check(/已被清理或失效/.test(staleMsg.text), `读失效纸条提示营地记录已清理并引导找行商重买（${staleMsg.text}）`);
    t.eq(await noteCount(t, "Hachimew"), notesBeforeStale, "失效纸条没被消耗（仍在背包里）");

    const missInfo = chestCampId ? await campInfo(t, chestCampId) : null;
    t.check(missInfo != null && missInfo.chest !== "-", `对照生成的营地 ${chestCampId} 记录存在，可测主奖励箱被拆清理`);
    if (missInfo) {
      await t.server.cmd(`minecraft:setblock ${missInfo.chest.replaceAll(",", " ")} minecraft:air`);
      await t.sleep(300);
      const pruneMiss = await t.server.cmd("uitest rumor prune", /uitest rumor prune/, 8000);
      t.check(/changed=1/.test(pruneMiss), `主奖励箱被拆后清理记录（${pruneMiss.trim()}）`);
      t.eq(await campInfo(t, chestCampId), null, `主奖励箱被毁的营地 ${chestCampId} 记录已移除，不占 active 名额`);
    }
  },
};
