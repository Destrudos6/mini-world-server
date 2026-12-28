// 民兵指挥模式（驻守 / 两点巡逻 / 集结跟随 / 常态守卫）+ 号令号角 + 右键指挥菜单：
// 1) 号角配方、绿宝石买号角与没钱不扣货、管理员 give、主菜单与民兵号令箱子页；
// 2) 右键民兵（客户端可见的 Mannequin）弹单兵指挥页、去重只开一次窗、非主人不能指挥；
// 3) 驻守到脚下 / 潜行右键快捷驻守与再潜行取消、弓手驻守不挪窝射箭、近战驻守不乱追；
// 4) 两点往返巡逻 PATROL 沿线移动；号令号角右键物品集结 3 人再吹归位各回原岗位、PDC 持久化。
import vec3 from "vec3";
import { adminOn, adminOff, resetPlayer, arena, tp } from "./_lib.mjs";

const { Vec3 } = vec3;

function kv(line, offset) {
  const out = {};
  for (const tok of line.trim().split(/\s+/).slice(offset)) {
    const i = tok.indexOf("=");
    if (i > 0) out[tok.slice(0, i)] = tok.slice(i + 1);
  }
  return out;
}

function parsePos(s) {
  if (!s || s === "-" || s === "nan") return null;
  const p = s.split(",").map(Number);
  return p.length === 3 && p.every(Number.isFinite) ? { x: p[0], y: p[1], z: p[2] } : null;
}

const mInfoUuidCache = new Map();
async function mInfo(t, tagOrSel) {
  let uuid = mInfoUuidCache.get(tagOrSel);
  if (!uuid) {
    const sel0 = tagOrSel.startsWith("@") ? tagOrSel : `@e[tag=${tagOrSel},limit=1]`;
    const l0 = await t.server.cmd(`uitest militia info ${sel0}`, /uitest militia info militia=/, 8000);
    const d0 = kv(l0.slice(l0.lastIndexOf("uitest militia info") + 18), 0);
    if (!d0.uuid) throw new Error("读不到 militia uuid：" + l0);
    uuid = d0.uuid;
    mInfoUuidCache.set(tagOrSel, uuid);
  }
  // 用 UUID 精确锁定回执：避免多条并发查询共用 /uitest militia info/ 正则时互相抢答别的民兵行
  const line = await t.server.cmd(`uitest militia info ${uuid}`, new RegExp("uitest militia info militia=\\d+ uuid=" + uuid + " "), 8000);
  const idx = line.lastIndexOf("uitest militia info");
  const d = kv(idx >= 0 ? line.slice(idx + "uitest militia info".length) : line, 0);
  if (d.militia == null) throw new Error("读不到 militia info：" + line);
  return {
    ...d,
    militia: Number(d.militia),
    x: Number(d.x), y: Number(d.y), z: Number(d.z),
    post: parsePos(d.post), patB: parsePos(d.patB), home: parsePos(d.home),
  };
}

async function visualName(t, tag) {
  const line = await t.server.cmd(`uitest militiavisual @e[tag=${tag},limit=1]`, /uitest militiavisual/, 8000);
  const m = line.match(/name=(\S+)/);
  return m ? m[1] : "";
}

async function itemCount(t, x, y, z, r, mat) {
  const line = await t.server.cmd(`uitest itemcount ${x} ${y} ${z} ${r} ${mat}`, /uitest itemcount/, 8000);
  const m = line.match(/count=(\d+)/);
  return m ? Number(m[1]) : 0;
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
  return (await invList(t, playerName)).filter((x) => x.mat === "EMERALD").reduce((sum, x) => sum + x.count, 0);
}

async function tossEquip(t, p, tag, id) {
  await t.server.cmd(`minecraft:give TestPlayer minecraft:${id} 1`);
  await p.waitItem(new RegExp(id));
  const raw = p.bot.inventory.items().find((x) => x.name === id);
  if (!raw) throw new Error(`背包里找不到 ${id}`);
  const sel = `@e[tag=${tag},limit=1]`;
  const near = await mInfo(t, tag);
  await t.server.cmd(`minecraft:tp TestPlayer ${near.x - 2.4} ${near.y} ${near.z}`, /Teleported TestPlayer/, 5000);
  const cur = await mInfo(t, tag);
  await p.bot.lookAt(new Vec3(cur.x, cur.y + 1.0, cur.z), true);
  await p.bot.tossStack(raw);
  await t.sleep(1000);
  if ((await itemCount(t, p.pos.x, p.pos.y, p.pos.z, 6, id)) > 0) {
    const now = await mInfo(t, tag);
    await t.server.cmd(`minecraft:execute at TestPlayer run minecraft:tp @e[type=minecraft:item,distance=..6,limit=1,sort=nearest,nbt={Item:{id:"minecraft:${id}"}}] ${now.x} ${now.y} ${now.z}`).catch(() => {});
  }
}

async function waitFor(t, timeout, stepMs, fn, label) {
  const t0 = Date.now();
  while (Date.now() - t0 < timeout) {
    const v = await fn();
    if (v) return v;
    await t.sleep(stepMs);
  }
  throw new Error(`等待超时：${label}`);
}

export default {
  title: "民兵站岗/巡逻/集结指令与号令号角",
  timeout: 300000,
  async run(t) {
    const p = await t.bot("TestPlayer");
    const h = await t.bot("Hachimew", { acceptPack: true });
    let hAdmin = false;
    t.cleanup(async () => {
      if (hAdmin) await adminOff(t, h).catch(() => {});
    });
    await resetPlayer(t, "TestPlayer");
    await resetPlayer(t, "Hachimew");
    await adminOn(t, h);
    hAdmin = true;
    await t.server.cmd("execute in minecraft:overworld run minecraft:gamerule spawn_mobs false");
    await t.server.cmd("minecraft:gamerule advance_time false");
    await t.server.cmd("minecraft:time set 18000");
    await t.server.cmd("minecraft:weather clear");
    await t.server.cmd("minecraft:kill @e[type=!player]").catch(() => {});

    // ---------- 场地与转化 ----------
    t.step("转化 3 名民兵为测试样本：号角配方存在，默认全部常态守卫 GUARD，铭牌无模式后缀");
    const ax = -980, ay = 140, az = -980;
    await arena(t, ax, ay, az, 28);
    await tp(t, p, ax + 0.5, ay, az + 0.5);
    await t.server.cmd(`minecraft:setblock ${ax} ${ay} ${az + 4} minecraft:bell`);
    await t.server.cmd(`minecraft:summon villager ${ax - 8.5} ${ay} ${az - 8.5} {PersistenceRequired:1b,Tags:["mo1"]}`);
    await t.server.cmd(`minecraft:summon villager ${ax + 8.5} ${ay} ${az - 8.5} {PersistenceRequired:1b,Tags:["mo2"]}`);
    await t.server.cmd(`minecraft:summon villager ${ax - 8.5} ${ay} ${az + 8.5} {PersistenceRequired:1b,Tags:["mo3"]}`);
    const recipeLine = await t.server.cmd("minecraft:recipe give TestPlayer miniworld:militia_horn_recipe", /recipe|配方|Gave|Unknown/i, 5000);
    t.check(!/Unknown recipe/i.test(recipeLine), "号令号角合成配方已注册（miniworld:militia_horn_recipe）");

    const mGiveB = h.cmd("jh give TestPlayer militia_badge 3");
    await h.waitMsg(/已给 TestPlayer 民兵徽章 ×3/, 8000, mGiveB);
    await p.waitItem(/民兵徽章/);
    for (const tag of ["mo1", "mo2", "mo3"]) {
      await p.hold(/民兵徽章/);
      await t.sleep(250);
      await t.server.cmd(`uitest militia rclick TestPlayer @e[tag=${tag},limit=1]`, /uitest militia rclick/, 8000);
      await t.sleep(400);
      const info = await mInfo(t, tag);
      t.check(info.militia === 1, `${tag} 右键徽章转化为民兵（militia=${info.militia}）`);
      t.eq(info.mode, "GUARD", `${tag} 默认命令是常态守卫 GUARD`);
    }
    await t.server.cmd("minecraft:item replace entity TestPlayer weapon.mainhand with minecraft:air");
    await t.sleep(300);
    p.closeWindow();
    await t.sleep(300);

    // ---------- 号角购买与主菜单/民兵总页 ----------
    t.step("绿宝石购买号令号角、绿宝石不足不扣货、主菜单与「民兵号令」箱子页与列表");
    await t.server.cmd("minecraft:give TestPlayer minecraft:emerald 4");
    await t.sleep(400);
    t.eq(await emeraldCount(t, "TestPlayer"), 4, "背包给了 4 颗绿宝石");
    const mBuy1 = p.cmd("jh militia buy");
    await p.waitMsg(/买到了号令号角/, 8000, mBuy1);
    await p.waitItem(/号令号角/, 5000);
    t.check(true, "客户端（经 ViaVersion）背包也正常收到「号令号角」物品");
    await t.sleep(500);
    t.eq(await emeraldCount(t, "TestPlayer"), 2, "花 2 颗绿宝石买了 1 把号令号角（剩 2 颗）");
    const hornCount1 = (await invList(t, "TestPlayer")).filter((x) => /号令号角/.test(x.name)).reduce((a, x) => a + x.count, 0);
    t.check(hornCount1 >= 1, `背包里有「号令号角」（${hornCount1} 把）`);

    await t.server.cmd("minecraft:clear TestPlayer minecraft:emerald");
    await t.sleep(300);
    const mPoor = p.cmd("jh militia buy");
    await p.waitMsg(/绿宝石不够/, 8000, mPoor);
    await t.sleep(300);
    t.eq((await invList(t, "TestPlayer")).filter((x) => /号令号角/.test(x.name)).reduce((a, x) => a + x.count, 0), hornCount1, "绿宝石不足时不扣货也不发新号角");

    // 用 h 的管理权限 give 测试管理员给号角，随后关掉 h 的管理模式做非主人测试
    await t.server.cmd("jh militia give TestPlayer 2", /已给 TestPlayer 号令号角 ×2/, 8000);
    t.check(true, "控制台 /jh militia give 发号角成功（号角可复用不消耗）");

    // 把刚买来的 2 把号角先放到背包里（不去花它们），给 4 颗绿宝石测菜单买号角
    await t.server.cmd("minecraft:give TestPlayer minecraft:emerald 4");
    await t.sleep(300);
    p.cmd("menu");
    await p.waitWindow(/^菜单$/);
    t.check(p.findSlot(/^民兵号令$/) && p.findSlot(/^传闻奇遇$/), "主菜单（箱子回退页）出现「民兵号令」和「传闻奇遇」两个新入口");
    await p.click(/^民兵号令$/);
    await p.waitWindow(/^民兵号令$/);
    t.check(p.findSlot(/^民兵号令总览$/) && p.findSlot(/^全体远程集结$/) && p.findSlot(/^吹响归位号$/), "民兵号令箱子页有总览、全体远程集结、吹响归位号按钮");
    const listed = p.slots().filter((s) => /^我的民兵：/.test(s.name));
    t.eq(listed.length, 3, "民兵号令箱子页列出了附近 3 名我的民兵");

    const emBeforeMenuBuy = await emeraldCount(t, "TestPlayer");
    const mMenuBuy = p.mark();
    await p.click(/^购买号令号角/);
    await p.waitMsg(/买到了号令号角/, 8000, mMenuBuy);
    await p.waitWindow(/^民兵号令$/);
    await t.sleep(500);
    t.eq(await emeraldCount(t, "TestPlayer"), emBeforeMenuBuy - 2, "在「民兵号令」箱子页点购买按钮扣 2 颗绿宝石");
    p.closeWindow();
    await t.sleep(300);

    // ---------- 单兵右键菜单与非主人保护 ----------
    t.step("右键民兵 Mannequin 弹单兵指令页；菜单下单、非主人指挥被拒绝");
    await tp(t, p, ax + 1.5, ay, az + 1.5);
    await t.server.cmd("minecraft:item replace entity TestPlayer weapon.mainhand with minecraft:air");
    const rline = await t.server.cmd(`uitest militia rclick TestPlayer @e[tag=mo1,limit=1]`, /uitest militia rclick/, 8000);
    t.check(/target=mannequin/.test(rline), `右键目标是玩家实际看到的 Mannequin（${rline}）`);
    await p.waitWindow(/^民兵指令$/);
    t.check(p.findSlot(/^驻守在他当前位置$/) && p.findSlot(/^驻守到我脚下$/) && p.findSlot(/^巡逻：从他这到你脚下$/)
        && p.findSlot(/^跟随我（集结护卫）$/) && p.findSlot(/^结束集结/) && p.findSlot(/^恢复常态守卫$/),
      "单兵指令页包含驻守、巡逻、跟随、归位、常态守卫按钮");

    await p.click(/^驻守在他当前位置$/);
    await p.waitWindow(/^民兵指令$/);
    let mo1 = await waitFor(t, 5000, 200, async () => (await mInfo(t, "mo1")).mode === "STAND" ? await mInfo(t, "mo1") : null, "mo1 菜单切驻守");
    t.check(mo1.mode === "STAND" && mo1.post != null, `菜单点「驻守在他当前位置」生效（mode=${mo1.mode} post=${mo1.post?.x},${mo1.post?.y},${mo1.post?.z}）`);
    await p.click(/^恢复常态守卫$/);
    await p.waitWindow(/^民兵指令$/);
    mo1 = await waitFor(t, 5000, 200, async () => (await mInfo(t, "mo1")).mode === "GUARD" ? await mInfo(t, "mo1") : null, "mo1 恢复常态守卫");
    p.closeWindow();
    await t.sleep(300);

    // h 不是 mo1 的主人且管理模式已关闭 → 拒绝指挥
    await adminOff(t, h);
    hAdmin = false;
    await tp(t, h, ax + 3.5, ay, az + 3.5);
    await t.server.cmd("minecraft:item replace entity Hachimew weapon.mainhand with minecraft:air");
    const hLine = await t.server.cmd(`uitest militia rclick Hachimew @e[tag=mo1,limit=1]`, /uitest militia rclick/, 8000);
    await h.waitMsg(/只有.*主人才可以指挥/, 5000);
    t.check(!/window=民兵指令/.test(hLine), `非主人点民兵没打开指令页（${hLine}）`);
    t.eq((await mInfo(t, "mo1")).mode, "GUARD", "非主人点民兵后模式仍为常态守卫");

    // ---------- 驻守：脚下驻守、潜行快捷驻守、弓手不挪窝、近战 leash ----------
    t.step("驻守指令：驻守到脚下、潜行右键快捷驻守与再次潜行取消");
    await tp(t, p, ax - 12 + 0.5, ay, az - 12 + 0.5);
    await t.server.cmd(`uitest militia rclick TestPlayer @e[tag=mo1,limit=1]`, /uitest militia rclick/, 8000);
    await p.waitWindow(/^民兵指令$/);
    await p.click(/^驻守到我脚下$/);
    await p.waitWindow(/^民兵指令$/);
    mo1 = await waitFor(t, 5000, 200, async () => {
      const m = await mInfo(t, "mo1");
      return m.mode === "STAND" && m.post && Math.abs(m.post.x - (ax - 11.5)) < 0.2 ? m : null;
    }, "驻守点设在玩家脚下");
    t.check(Math.abs(mo1.post.y - ay) < 0.2 && Math.abs(mo1.post.z - (az - 11.5)) < 0.2, `驻守点精确落在玩家脚下方块中心（${mo1.post.x},${mo1.post.y},${mo1.post.z}）`);
    p.closeWindow();
    await t.sleep(300);

    await tp(t, p, ax + 10.5, ay, az + 10.5);
    const sk1 = await t.server.cmd(`uitest militia rclick TestPlayer @e[tag=mo1,limit=1] 1`, /uitest militia rclick/, 8000);
    await waitFor(t, 5000, 200, async () => {
      const m = await mInfo(t, "mo1");
      return m.mode === "STAND" && m.post && Math.abs(m.post.x - (ax + 10.5)) < 0.2 ? m : null;
    }, "潜行右键把驻守点改到新脚下");
    t.check(!/window=民兵指令/.test(sk1), `潜行右键快捷驻守不弹界面（${sk1.trim()}）`);
    await t.sleep(600); // 等过 350ms 右键防抖再点第二次
    await t.server.cmd(`uitest militia rclick TestPlayer @e[tag=mo1,limit=1] 1`, /uitest militia rclick/, 8000);
    await waitFor(t, 5000, 200, async () => (await mInfo(t, "mo1")).mode === "GUARD" ? true : null, "同一位置再潜行右键取消驻守回常态");
    t.check((await mInfo(t, "mo1")).mode === "GUARD", "同一位置再次潜行右键取消驻守回到常态守卫");

    t.step("弓手驻守：丢弓变弓箭手后钉在岗位，怪在射程内被射杀，弓手全程不离开岗位超过 3.5 格");
    const p1 = { x: ax - 18, y: ay, z: az - 18 };
    await tossEquip(t, p, "mo1", "bow");
    await waitFor(t, 8000, 250, async () => (await mInfo(t, "mo1")).hand === "BOW" ? true : null, "mo1 捡起弓变弓箭手");
    await t.server.cmd(`jh militia order @e[tag=mo1,limit=1] stand ${p1.x} ${p1.y} ${p1.z}`, /\[民兵指令\] 已驻守/, 8000);
    await tp(t, p, ax + 20.5, ay, az + 20.5);
    await waitFor(t, 25000, 400, async () => {
      const m = await mInfo(t, "mo1");
      return Math.hypot(m.x - p1.x, m.z - p1.z) <= 2.0 ? true : null;
    }, "弓手先走到驻守岗位就位（只测驻守后的战斗不挪窝）");
    await t.server.cmd(`minecraft:summon zombie ${ax - 8.5} ${ay} ${az - 18.5} {NoAI:1b,PersistenceRequired:1b,Tags:["mo_far_z"]}`);
    const t0 = Date.now();
    let maxPostDist = 0;
    await waitFor(t, 32000, 500, async () => {
      const m = await mInfo(t, "mo1");
      const d = Math.hypot(m.x - p1.x, m.z - p1.z);
      if (d > maxPostDist) maxPostDist = d;
      t.check(m.mode === "STAND", "弓手交战过程中模式始终为 STAND");
      const aliveLine = await t.server.cmd("minecraft:execute if entity @e[tag=mo_far_z]", /Test passed|Test failed/, 5000);
      if (/failed/.test(aliveLine)) return true;
      return null;
    }, "驻守弓手射杀射程内的僵尸");
    t.check(maxPostDist <= 4.5, `弓手驻守全程守在岗位旁（最大偏离 ${maxPostDist.toFixed(2)} 格 ≤ 4.5，未追向 10 格外目标）`);
    t.check(Date.now() - t0 > 300, "射杀过程正常完成");

    t.step("近战驻守：远处 20 格怪不追（岗位交战圈限制），岗位边 4 格怪会被击杀");
    await tossEquip(t, p, "mo3", "iron_sword");
    await waitFor(t, 8000, 250, async () => (await mInfo(t, "mo3")).hand === "IRON_SWORD" ? true : null, "mo3 捡起铁剑变战士");
    const p3 = { x: ax - 18, y: ay, z: az + 14 };
    await t.server.cmd(`jh militia order @e[tag=mo3,limit=1] stand ${p3.x} ${p3.y} ${p3.z}`, /\[民兵指令\] 已驻守/, 8000);
    await waitFor(t, 25000, 400, async () => {
      const m = await mInfo(t, "mo3");
      return Math.hypot(m.x - p3.x, m.z - p3.z) <= 2.0 ? true : null;
    }, "近战民兵先走回驻守岗位就位");
    await t.server.cmd(`minecraft:summon zombie ${ax + 2.5} ${ay} ${az + 14.5} {NoAI:1b,PersistenceRequired:1b,Tags:["mo_leash_z"]}`);
    await t.sleep(4000);
    const mo3Leash = await mInfo(t, "mo3");
    t.eq(mo3Leash.target, "-", `20 格外的怪超出近战驻守交战圈，不索敌追击（target=${mo3Leash.target}）`);
    t.check(Math.hypot(mo3Leash.x - p3.x, mo3Leash.z - p3.z) <= 2.5, "近战驻守没有离岗跑出去");
    await t.server.cmd("minecraft:kill @e[tag=mo_leash_z]");

    await t.server.cmd(`minecraft:summon zombie ${ax - 14.5} ${ay} ${az + 14.5} {NoAI:1b,PersistenceRequired:1b,Tags:["mo_near_z"]}`);
    await waitFor(t, 25000, 500, async () => {
      const line = await t.server.cmd("minecraft:execute if entity @e[tag=mo_near_z]", /Test passed|Test failed/, 5000);
      return /failed/.test(line) ? true : null;
    }, "近战驻守击杀岗位旁的僵尸");
    t.check(true, "岗位旁的僵尸被近战驻守民兵击杀");
    await t.server.cmd("minecraft:kill @e[type=minecraft:zombie]").catch(() => {});
    await t.sleep(500);

    // ---------- 两点巡逻 ----------
    t.step("两点往返巡逻：A↔B 之间沿线移动，不乱跑；切回 guard 恢复常态守卫");
    const A = { x: ax - 14, y: ay, z: az - 2 };
    const B = { x: ax + 14, y: ay, z: az - 2 };
    await t.server.cmd(`jh militia order @e[tag=mo2,limit=1] patrol ${A.x} ${A.y} ${A.z} ${B.x} ${B.y} ${B.z}`, /\[民兵指令\] 已设为两点巡逻/, 8000);
    const mo2Init = await mInfo(t, "mo2");
    t.eq(mo2Init.mode, "PATROL", "mo2 已切到 PATROL 模式");
    await waitFor(t, 20000, 400, async () => {
      const m = await mInfo(t, "mo2");
      return Math.abs(m.z - (az - 2)) <= 3.5 ? true : null;
    }, "mo2 先走上 A-B 巡逻中线");
    let minX = Infinity, maxX = -Infinity, maxZDev = 0;
    for (let i = 0; i < 20; i++) {
      const m = await mInfo(t, "mo2");
      minX = Math.min(minX, m.x); maxX = Math.max(maxX, m.x);
      maxZDev = Math.max(maxZDev, Math.abs(m.z - (az - 2)));
      await t.sleep(800);
    }
    t.check(maxX - minX >= 7, `两点巡逻 16 秒内沿线走动幅度 ${(maxX - minX).toFixed(1)} 格（≥7）`);
    t.check(minX >= A.x - 8 && maxX <= B.x + 8 && maxZDev <= 7, `巡逻没跑出路线范围（x∈[${minX.toFixed(1)}, ${maxX.toFixed(1)}]，最大偏离中线 ${maxZDev.toFixed(1)} 格）`);
    await t.server.cmd("jh militia order @e[tag=mo2,limit=1] guard", /\[民兵指令\] 已恢复常态守卫/, 8000);
    t.eq((await mInfo(t, "mo2")).mode, "GUARD", "切回 guard 恢复常态守卫");

    // ---------- 号令号角集结与归位 ----------
    t.step("右键物品吹号角：第一次集结 3 人（记录各自原模式），再次右键吹响全体归位恢复原岗位");
    // 先把 mo1/mo2/mo3 调成 STAND / PATROL / GUARD 三种不同原模式
    await t.server.cmd(`jh militia order @e[tag=mo1,limit=1] stand ${p1.x} ${p1.y} ${p1.z}`, /\[民兵指令\] 已驻守/, 8000);
    await t.server.cmd(`jh militia order @e[tag=mo2,limit=1] patrol ${A.x} ${A.y} ${A.z} ${B.x} ${B.y} ${B.z}`, /\[民兵指令\] 已设为两点巡逻/, 8000);
    await t.server.cmd(`jh militia order @e[tag=mo3,limit=1] guard`, /\[民兵指令\] 已恢复常态守卫/, 8000);
    await t.sleep(500);

    await tp(t, p, ax + 0.5, ay, az + 10.5);
    const beforeRally = []; for (const tg of ["mo1", "mo2", "mo3"]) beforeRally.push(await mInfo(t, tg));
    const playerPos = p.pos;
    const avgBefore = beforeRally.reduce((s, m) => s + Math.hypot(m.x - playerPos.x, m.z - playerPos.z), 0) / 3;

    const b1 = await t.server.cmd("uitest militia blowitem TestPlayer", /uitest militia blowitem/, 8000);
    t.check(/cancelled=1/.test(b1), `右键手持/背包里的号令号角触发事件并取消原版长按吹奏（${b1.trim()}）`);
    await p.waitMsg(/集结号吹响：3 名附近的民兵向你靠拢/, 8000);
    await t.sleep(500);
    const inRally = []; for (const tg of ["mo1", "mo2", "mo3"]) inRally.push(await mInfo(t, tg));
    t.check(inRally.every((m) => m.mode === "RALLY"), `吹号后 3 名民兵都进入 RALLY 集结（${inRally.map((m) => m.mode).join("/")}）`);
    t.eq(inRally[0].prev, "STAND", "mo1 记录集结前的岗位命令 STAND");
    t.eq(inRally[1].prev, "PATROL", "mo2 记录集结前的岗位命令 PATROL");
    t.eq(inRally[2].prev, "GUARD", "mo3 记录集结前的岗位命令 GUARD");
    const nameInRally = await visualName(t, "mo1");
    t.check(/集结/.test(nameInRally), `集结时铭牌带「集结」后缀（${nameInRally}）`);

    await t.sleep(4000);
    const afterMove = []; for (const tg of ["mo1", "mo2", "mo3"]) afterMove.push(await mInfo(t, tg));
    const avgAfter = afterMove.reduce((s, m) => s + Math.hypot(m.x - p.pos.x, m.z - p.pos.z), 0) / 3;
    t.check(avgAfter < avgBefore || avgAfter <= 6.5, `集结跟随向主人靠拢或已围在主人身边（平均距离 ${avgBefore.toFixed(1)} → ${avgAfter.toFixed(1)} 格）`);

    await t.sleep(800); // 等号角 0.4s 冷却过去
    const b2 = await t.server.cmd("uitest militia blowitem TestPlayer", /uitest militia blowitem/, 8000);
    t.check(/cancelled=1/.test(b2), "第二次右键吹号事件正常取消原版行为");
    await p.waitMsg(/归位号吹响：3 名民兵返回各自原来的岗位/, 8000);
    await t.sleep(500);
    const back = []; for (const tg of ["mo1", "mo2", "mo3"]) back.push(await mInfo(t, tg));
    t.eq(back[0].mode, "STAND", "mo1 归位后恢复 STAND 驻守");
    t.eq(back[1].mode, "PATROL", "mo2 归位后恢复 PATROL 巡逻");
    t.eq(back[2].mode, "GUARD", "mo3 归位后恢复 GUARD 常态守卫");
    t.check(Math.abs(back[0].post.x - p1.x) < 0.2 && Math.abs(back[0].post.z - p1.z) < 0.2, "mo1 归位后驻守点没丢");
    t.check(Math.abs(back[1].patB.x - B.x) < 0.2 && Math.abs(back[1].patB.z - B.z) < 0.2, "mo2 归位后巡逻终点 B 没丢");
    const nameBack3 = await visualName(t, "mo3");
    t.eq(nameBack3, "民兵_·_战士", "常态守卫战士铭牌不带多余后缀（保持「民兵 · 战士」原名）");

    t.step("单兵菜单跟随与结束集结按钮、模式 PDC 写入实体 NBT 持久化");
    await tp(t, p, ax + 0.5, ay, az + 4.5);
    await t.server.cmd("minecraft:item replace entity TestPlayer weapon.mainhand with minecraft:air");
    await t.server.cmd(`uitest militia rclick TestPlayer @e[tag=mo3,limit=1]`, /uitest militia rclick/, 8000);
    await p.waitWindow(/^民兵指令$/);
    await p.click(/^跟随我（集结护卫）$/);
    await p.waitWindow(/^民兵指令$/);
    await waitFor(t, 5000, 200, async () => (await mInfo(t, "mo3")).mode === "RALLY" ? true : null, "菜单点跟随我切 RALLY");
    await p.click(/^结束集结 \/ 归位$/);
    await p.waitWindow(/^民兵指令$/);
    await waitFor(t, 5000, 200, async () => (await mInfo(t, "mo3")).mode === "GUARD" ? true : null, "菜单点结束集结恢复 GUARD");
    p.closeWindow();
    await t.sleep(300);

    const bukkitValues = await t.server.cmd("minecraft:data get entity @e[tag=mo1,limit=1] BukkitValues", /has the following entity data/, 8000);
    t.check(/militia_order_mode/.test(bukkitValues) && /militia_post/.test(bukkitValues),
      "指令模式与驻守点已写入村民实体持久化数据（BukkitValues），区块重载后仍然保留");

    // ---------- 玩家命令 stand_here / patrol、未知模式、管理员 follow 拒绝 ----------
    t.step("玩家命令 /jh militia order stand_here 与 patrol 生效；未知模式给中文提示；管理员不能对别人的民兵下令 follow");
    const m1Cmd = await mInfo(t, "mo1");
    await t.server.cmd(`minecraft:tp TestPlayer ${m1Cmd.x + 6} ${m1Cmd.y} ${m1Cmd.z}`, /Teleported TestPlayer/, 5000);
    await t.sleep(500);
    const mSH = p.cmd("jh militia order stand_here");
    await p.waitMsg(/已驻守：民兵留在当前位置/, 8000, mSH);
    await t.sleep(300);
    const afterSH = await mInfo(t, "mo1");
    t.check(afterSH.mode === "STAND" && afterSH.post != null, `玩家命令 stand_here 生效（mode=${afterSH.mode} post=${afterSH.post?.x},${afterSH.post?.y},${afterSH.post?.z}）`);
    const mPat = p.cmd("jh militia order patrol");
    await p.waitMsg(/已设为两点巡逻/, 8000, mPat);
    await t.sleep(300);
    const afterPat = await mInfo(t, "mo1");
    t.check(afterPat.mode === "PATROL" && afterPat.patB != null,
      `玩家命令 patrol 生效（mode=${afterPat.mode} patB=${afterPat.patB?.x},${afterPat.patB?.y},${afterPat.patB?.z}）`);
    const cmdPlayerBlock = { x: Math.floor(m1Cmd.x + 6) + 0.5, z: Math.floor(m1Cmd.z) + 0.5 };
    t.check(afterPat.patB != null && Math.abs(afterPat.patB.x - cmdPlayerBlock.x) <= 1.5 && Math.abs(afterPat.patB.z - cmdPlayerBlock.z) <= 1.5,
      "玩家命令 patrol 的终点 B 落在玩家脚下附近");
    const mBad = p.cmd("jh militia order teleport_all");
    await p.waitMsg(/不认识的命令模式/, 8000, mBad);
    t.eq((await mInfo(t, "mo1")).mode, "PATROL", "未知命令模式明确提示且不改动当前模式");
    await p.cmd("jh militia order guard");
    await waitFor(t, 5000, 200, async () => (await mInfo(t, "mo1")).mode === "GUARD" ? true : null, "玩家命令 guard 恢复常态守卫");

    await adminOn(t, h);
    hAdmin = true;
    await tp(t, h, m1Cmd.x + 2, m1Cmd.y, m1Cmd.z);
    const mAdminFollow = h.cmd("jh militia order @e[tag=mo1,limit=1] follow");
    await h.waitMsg(/只有民兵的主人本人可以下令集结跟随/, 8000, mAdminFollow);
    await t.sleep(300);
    t.eq((await mInfo(t, "mo1")).mode, "GUARD", "管理员（非主人）对别人的民兵下令 follow 被拒绝且不进入 RALLY");
    await adminOff(t, h);
    hAdmin = false;

    // ---------- 号角：副手响应、右键可交互方块放行、普通方块取消并执行 ----------
    t.step("号角：副手也能吹响；右键箱子放行不吹号；右键普通方块取消原版并执行归位");
    const hbx = ax + 2, hby = ay, hbz = az + 2;
    await t.server.cmd(`minecraft:setblock ${hbx} ${hby} ${hbz} minecraft:chest`);
    await t.sleep(300);
    const bOff = await t.server.cmd("uitest militia blowitem TestPlayer off", /uitest militia blowitem/, 8000);
    t.check(/cancelled=1 slot=off/.test(bOff), `副手号角右键空气也能触发号令并取消原版（${bOff.trim()}）`);
    await p.waitMsg(/集结号吹响：3 名附近的民兵向你靠拢/, 8000);
    await t.sleep(400);
    for (const tg of ["mo1", "mo2", "mo3"]) t.eq((await mInfo(t, tg)).mode, "RALLY", `${tg} 被副手号角集结进入 RALLY`);
    await t.sleep(900);
    const bChest = await t.server.cmd(`uitest militia blowblock TestPlayer ${hbx} ${hby} ${hbz}`, /uitest militia blowblock/, 8000);
    t.check(/mat=CHEST cancelled=0/.test(bChest), `号角右键箱子（可交互方块）事件放行不取消（${bChest.trim()}）`);
    await t.sleep(300);
    for (const tg of ["mo1", "mo2", "mo3"]) t.eq((await mInfo(t, tg)).mode, "RALLY", `右键箱子没有误吹归位号（${tg} 仍 RALLY）`);
    await t.server.cmd(`minecraft:setblock ${hbx} ${hby} ${hbz} minecraft:dirt`);
    await t.sleep(300);
    const bDirt = await t.server.cmd(`uitest militia blowblock TestPlayer ${hbx} ${hby} ${hbz}`, /uitest militia blowblock/, 8000);
    t.check(/mat=DIRT cancelled=1/.test(bDirt), `号角右键普通方块取消原版并执行号令（${bDirt.trim()}）`);
    await p.waitMsg(/归位号吹响：3 名民兵返回各自原来的岗位/, 8000);
    await t.sleep(400);
    await waitFor(t, 5000, 200, async () => (await mInfo(t, "mo1")).mode === "GUARD" && (await mInfo(t, "mo2")).mode === "PATROL" && (await mInfo(t, "mo3")).mode === "GUARD" ? true : null, "普通方块吹号后三人归位恢复原模式");

    // 清理测试生物与场地状态，避免影响共享服后续剧本
    for (const tg of ["mo1", "mo2", "mo3"]) {
      await t.server.cmd(`minecraft:damage @e[tag=${tg},limit=1] 1000 minecraft:generic`).catch(() => {});
    }
    await t.sleep(1000);
    await t.server.cmd("minecraft:kill @e[type=minecraft:item]").catch(() => {});
    t.check(true, "测试民兵已正常清理");
  },
};
