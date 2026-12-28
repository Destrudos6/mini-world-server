// 文化村庄 WP3：特产商店、出售/回购、行商、食物效果、交易/捐赠声望与上限、攻击惩罚、自检与存档。
// 委托/守村战（WP4）以后在本剧本后追加。
import fs from "node:fs";
import { sleep } from "../harness/util.mjs";
import { adminOn, adminOff, resetPlayer, arena, tp, resetWorld, entityNumber, waitWebPlayer } from "./_lib.mjs";

const X = 300, Y = 64, Z = 300;
const VID = "norman-1";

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

async function vplayer(t, name, id = VID) {
  const line = await t.server.cmd(`uitest village player ${name} ${id}`, /VILLAGE-PLAYER name=/, 8000);
  return kvAfter(line, "VILLAGE-PLAYER ");
}

async function vstock(t, id = VID) {
  const line = await t.server.cmd(`uitest village stock ${id}`, /VILLAGE-STOCK id=/, 8000);
  const out = {};
  for (const tok of line.replace(/^.*VILLAGE-STOCK /, "").trim().split(/\s+/)) {
    const j = tok.indexOf(":");
    if (j > 0) out[tok.slice(0, j).replace(/^id=$/, "")] = Number(tok.slice(j + 1));
  }
  // 第一项是 id=norman-1（不含冒号），村 id 单独从整行取
  return out;
}

async function vhawker(t) {
  const line = await t.server.cmd("uitest village hawker", /VILLAGE-HAWKER /, 8000);
  const kv = kvAfter(line, "VILLAGE-HAWKER ");
  const stock = {};
  for (const tok of String(kv.stock || "").split(",")) {
    const j = tok.indexOf(":");
    if (j > 0) stock[tok.slice(0, j)] = Number(tok.slice(j + 1));
  }
  kv.stockMap = stock;
  return kv;
}

async function veffects(t, name) {
  const line = await t.server.cmd(`uitest village effects ${name}`, /VILLAGE-EFFECTS player=/, 8000);
  return kvAfter(line, "VILLAGE-EFFECTS ").effects;
}

async function vconsume(t, name) {
  const line = await t.server.cmd(`uitest village consume ${name}`, /VILLAGE-CONSUME fired=/, 8000);
  return /fired=1/.test(line);
}

function effectMap(s) {
  const out = {};
  if (!s || s === "none") return out;
  for (const part of String(s).split(",")) {
    const [k, amp, sec] = part.split(":");
    if (k) out[k] = { amp: Number(amp), sec: Number(sec) };
  }
  return out;
}

async function setRep(t, name, id, n) {
  await t.server.cmd(`jh village setrep ${name} ${id} ${n}`, new RegExp(`声望设为 ${n}`), 8000);
}

/** 等 Worker 余额和插件缓存余额都到位，且没有未到账的待发奖励 */
async function waitCoins(t, name, expected, timeout = 20000) {
  const t0 = Date.now();
  let last = null;
  while (Date.now() - t0 < timeout) {
    const w = await t.worker.player(name);
    if (w && w.coins === expected) {
      const vp = await vplayer(t, name);
      last = { worker: w.coins, cache: vp.coins, pending: vp.pendingCoins };
      if (vp.coins === expected && (vp.pendingCoins ?? 0) === 0) return vp;
    } else {
      last = { worker: w ? w.coins : null };
    }
    await sleep(350);
  }
  throw new Error(`${name} 金币没到 ${expected}，最近：${JSON.stringify(last)}`);
}

function nameCount(p, name) {
  return p.inventory().filter((i) => i.name === name).reduce((n, i) => n + i.count, 0);
}

function rawCount(p, item) {
  return p.inventory().filter((i) => i.item === item).reduce((n, i) => n + i.count, 0);
}

async function give(t, name, item, n) {
  await t.server.cmd(`minecraft:give ${name} minecraft:${item} ${n}`);
  await sleep(250);
}

async function giveMany(t, name, list) {
  for (const [item, n] of list) await give(t, name, item, n);
}

async function closeWait(p) {
  p.closeWindow();
  await sleep(350);
}

async function landAt(t, bot, x, y, z) {
  await tp(t, bot, x, y, z);
  for (let i = 0; i < 15; i++) {
    if (Math.abs(bot.pos.y - (y - 1)) < 0.6) return;
    await sleep(200);
  }
}

async function openShop(p, id = VID) {
  await closeWait(p);
  p.cmd(`jh village panel ${id}`);
  await p.waitWindow(/^村庄 · /);
  await p.click(/^特产商店$/);
  return p.waitWindow(/^特产 · /);
}

async function openSell(p, id = VID) {
  await openShop(p, id);
  await p.click(/^出售物资$/);
  return p.waitWindow(/^出售物资$/);
}

async function openDonate(p, id = VID) {
  await closeWait(p);
  p.cmd(`jh village panel ${id}`);
  await p.waitWindow(/^村庄 · /);
  await p.click(/^捐赠材料$/);
  return p.waitWindow(/^捐赠 · 当前项目$/);
}

async function openHawker(p) {
  await closeWait(p);
  p.cmd("jh village");
  await p.waitWindow(/^文化村庄$/);
  await p.click(/^行商$/);
  return p.waitWindow(/^行商$/);
}

/** 在当前箱子界面点一个已解锁商品买入并等界面刷新 */
async function buyInShop(p, slotRe, msgRe, windowRe = /^特产 · /) {
  const m = p.mark();
  await p.click(slotRe);
  const got = await p.waitMsg(msgRe, 8000, m);
  await sleep(250);
  await p.waitWindow(windowRe);
  return got;
}

async function attackNear(p, typeName) {
  let target = null;
  for (let i = 0; i < 25 && !target; i++) {
    target = Object.values(p.bot.entities)
      .filter((e) => e.name === typeName && e.isValid !== false && e.position.distanceTo(p.pos) <= 5)
      .sort((a, b) => a.position.distanceTo(p.pos) - b.position.distanceTo(p.pos))[0];
    if (!target) await sleep(200);
  }
  if (!target) throw new Error(`${p.name} 附近 5 格内找不到 ${typeName}`);
  await p.bot.lookAt(target.position.offset(0, 1, 0), true);
  await sleep(150);
  p.bot.attack(target);
}

const QUEST_NAME = { deliver: "交材料", courier: "限时送达", fetch: "寻回失物", visit: "拜访地点" };

function parseOffer(line) {
  const o = kvAfter(line, "offer ");
  const reward = String(o.reward || "").split("/").map(Number);
  return {
    type: o.type,
    template: o.template,
    material: o.material,
    amount: Number(o.amount),
    minutes: Number(o.minutes),
    target: o.target === "none" ? null : String(o.target),
    reward: o.reward,
    coins: reward[0],
    rep: reward[1],
    xp: reward[2],
  };
}

async function questOffers(t, name = "TestPlayer", id = VID) {
  const m = t.server.mark();
  await t.server.cmd(`jh village quest offer ${name} ${id}`, /offer 1 type=/, 8000);
  await sleep(200);
  return t.server.linesSince(m).filter((l) => /offer \d+ type=/.test(l)).map(parseOffer);
}

async function questActive(t, name = "TestPlayer", id = VID) {
  const m = t.server.mark();
  await t.server.cmd(`jh village quest list ${name} ${id}`, /active (?:id=|none=1)/, 8000);
  await sleep(200);
  return t.server.linesSince(m).filter((l) => /active (?:id=|none=1)/.test(l));
}

async function openQuests(p, id = VID) {
  await closeWait(p);
  p.cmd(`jh village panel ${id}`);
  await p.waitWindow(/^村庄 · /);
  await p.click(/^委托任务$/);
  return p.waitWindow(/^委托 · /);
}

async function ensureOffer(t, type) {
  let list = await questOffers(t);
  for (let i = 0; i < 4 && !list.some((o) => o.type === type); i++) {
    await t.server.cmd("jh village rollover 1", /已前进 1 天/, 8000);
    list = await questOffers(t);
  }
  const o = list.find((x) => x.type === type);
  if (!o) throw new Error(`连续换日也找不到 ${type} 委托：${JSON.stringify(list)}`);
  return o;
}

async function itemNear(t, x, y, z, r = 5) {
  const line = await t.server.cmd(
    `minecraft:execute in minecraft:overworld if entity @e[type=item,x=${x},y=${y},z=${z},distance=..${r}]`,
    /Test passed|Test failed|No entity/, 6000);
  return /Test passed/.test(line);
}

export default {
  title: "文化村庄交易：特产、商店、出售回购、行商、食物效果、声望上限与攻击惩罚",
  timeout: 480000,
  async run(t) {
    const p = await t.bot("TestPlayer");
    const h = await t.bot("Hachimew", { acceptPack: true });
    await resetPlayer(t, "TestPlayer");
    await resetPlayer(t, "Hachimew");
    await adminOn(t, h);
    await arena(t, X, Y, Z, 30, "stone", 28);
    await landAt(t, h, X + 0.5, Y + 1, Z + 0.5);
    await waitWebPlayer(t, "TestPlayer");
    await waitWebPlayer(t, "Hachimew");
    await t.worker.admin("coins", "TestPlayer", 500, "set");
    await t.worker.admin("coins", "Hachimew", 500, "set");

    // 建诺曼村，TestPlayer 走近发现
    let m = h.mark();
    h.cmd("jh village place norman");
    await h.waitWindow(/^在脚下建立诺曼文化村庄？$/);
    await h.click(/^确定$/);
    await h.waitMsg(/已建立文化村庄「橡木渡」（norman-1）/, 8000, m);
    await sleep(600);
    m = p.mark();
    await tp(t, p, X + 0.5, Y + 1, Z + 6.5);
    await p.waitMsg(/发现了文化村庄「橡木渡」/, 6000, m);
    await waitCoins(t, "TestPlayer", 500);
    await waitCoins(t, "Hachimew", 500);
    let v = await vi(t, VID);
    t.eq(v.stock, 18, "初始 3 种特产各 6 件（共 18）");
    // 本剧本多次 rollover，把守村战排到远处，避免自动触发盗匪打断交易/委托测试（守村战在 32 号专测）
    await t.server.cmd(`jh village schedule ${VID} 3650`, /下次守村战已改到/, 8000);
    await setRep(t, "TestPlayer", VID, 0);

    // ---------- 1. 陌生档：价格、锁定文案、买 G1、PDC ----------
    t.step("陌生档：G1 加价 1.1 倍；G2/G3 锁定写清差多少；买苹果酒扣 9 金币、库存 -1、声望 +2");
    await openShop(p);
    let cider = p.findSlot(/^苹果酒$/);
    let candy = p.findSlot(/^糖渍苹果$/);
    let glass = p.findSlot(/^彩窗玻璃片$/);
    t.check(/价格：9 金币/.test(cider.lore), `陌生档苹果酒 9 金币（${cider.lore}）`);
    t.check(/今日库存：6/.test(cider.lore), "苹果酒今日库存 6");
    t.check(/基础价：18 金币/.test(candy.lore), "糖渍苹果基础价 18");
    t.check(/完成任意 1 个普通项目后解锁（当前 0\/1）/.test(candy.lore), "G2 提示完成任意 1 个普通项目（当前 0/1）");
    t.check(/声望达到「熟悉」后解锁（还差 40 声望）/.test(candy.lore), "G2 提示声望还差 40");
    t.check(/基础价：14 金币/.test(glass.lore), "彩窗玻璃片基础价 14");
    t.check(/完成 3 个普通项目后解锁（当前 0\/3）/.test(glass.lore), "G3 提示完成 3 个普通项目（当前 0/3）");
    t.check(/声望达到「可靠」后解锁（还差 120 声望）/.test(glass.lore), "G3 提示声望还差 120");

    m = p.mark();
    await p.click(/^彩窗玻璃片$/);
    await p.waitMsg(/完成 3 个普通项目后解锁（当前 0\/3）/, 5000, m);
    await p.waitMsg(/声望达到「可靠」后解锁（还差 120 声望）/, 5000, m);
    await sleep(200);
    await waitCoins(t, "TestPlayer", 500);
    t.eq((await vplayer(t, "TestPlayer")).rep, 0, "点锁定商品不扣声望");

    const firstBuyMsg = await buyInShop(p, /^苹果酒$/, /购买了 苹果酒，花 9 金币/);
    t.check(/还剩 491 金币/.test(firstBuyMsg.text), `购买消息显示剩余金币 491（${firstBuyMsg.text}）`);
    await waitCoins(t, "TestPlayer", 491);
    let st = await vstock(t);
    t.eq(st.norman_cider, 5, "苹果酒库存 6 → 5");
    let vp = await vplayer(t, "TestPlayer");
    t.eq(vp.rep, 2, "买 1 次 +2 声望");
    t.eq(vp.tradeRep, 2, "今日交易声望 2");
    await p.waitItem(/^苹果酒$/);
    t.eq(nameCount(p, "苹果酒"), 1, "背包里有 1 个苹果酒");
    const invNbt = await t.server.cmd("minecraft:data get entity TestPlayer Inventory", /has the following entity data/, 8000);
    t.check(/village_good/.test(invNbt) && /norman_cider/.test(invNbt), "苹果酒物品带 miniworld:village_good PDC 标记");

    // ---------- 2. 熟悉档与售罄/补货 ----------
    t.step("熟悉档：苹果酒降到 8 金币；买到售罄后不扣币；rollover 1 补满库存并重置交易声望");
    await setRep(t, "TestPlayer", VID, 40);
    await openShop(p);
    cider = p.findSlot(/^苹果酒$/);
    candy = p.findSlot(/^糖渍苹果$/);
    glass = p.findSlot(/^彩窗玻璃片$/);
    t.check(/价格：8 金币/.test(cider.lore), `熟悉档苹果酒 8 金币（${cider.lore}）`);
    t.check(/完成任意 1 个普通项目后解锁（当前 0\/1）/.test(candy.lore), "完成 0 个项目时 G2 仍锁");
    t.check(/完成 3 个普通项目后解锁（当前 0\/3）/.test(glass.lore) && /声望达到「可靠」后解锁（还差 80 声望）/.test(glass.lore),
      `熟悉档 G3 声望提示还差 80（${glass.lore}）`);

    for (let i = 0; i < 5; i++) await buyInShop(p, /^苹果酒$/, /购买了 苹果酒，花 8 金币/);
    await waitCoins(t, "TestPlayer", 451);
    st = await vstock(t);
    t.eq(st.norman_cider, 0, "苹果酒全部售罄（库存 0）");
    vp = await vplayer(t, "TestPlayer");
    t.eq(vp.rep, 50, "5 次购买后声望 40 + 10 = 50");
    t.eq(vp.tradeRep, 12, "交易声望 2 + 10 = 12");
    cider = p.findSlot(/^苹果酒$/);
    t.check(/今日售罄，明天 0 点补货/.test(cider.lore) && !/点击买/.test(cider.lore), `售罄显示提示（${cider.lore}）`);
    m = p.mark();
    await p.click(/^苹果酒$/);
    await p.waitMsg(/今日售罄，明天 0 点补货/, 5000, m);
    await sleep(200);
    await waitCoins(t, "TestPlayer", 451);
    t.eq((await vplayer(t, "TestPlayer")).tradeRep, 12, "售罄点击不加交易声望");

    await t.server.cmd("jh village rollover 1", /已前进 1 天/, 8000);
    st = await vstock(t);
    t.check(st.norman_cider === 6 && st.norman_candy_apple === 6 && st.norman_glass === 6,
      `rollover 1 后三种库存补到每日基础 6（${JSON.stringify(st)}）`);
    vp = await vplayer(t, "TestPlayer");
    t.eq(vp.tradeRep, 0, "跨日后交易声望清零");
    t.eq(vp.donateRep, 0, "跨日后捐赠声望清零");
    t.eq(vp.rep, 50, "跨日不清总声望");

    // ---------- 3. G2 解锁、各档折扣 ----------
    t.step("完成农舍解锁 G2；可靠/挚友档价格 7/6；点 G3 只差项目数");
    for (let i = 0; i < 3; i++) await t.server.cmd("jh village advance norman-1", /已推进村庄/, 8000);
    v = await vi(t, VID);
    t.eq(v.done, 1, "完成 1 个普通项目（木筋农舍）");
    t.eq(v.current, "chapel", "下一个自动接石砌礼拜堂");
    await openShop(p);
    candy = p.findSlot(/^糖渍苹果$/);
    glass = p.findSlot(/^彩窗玻璃片$/);
    t.check(/价格：18 金币/.test(candy.lore), `熟悉档糖渍苹果 18 金币（${candy.lore}）`);
    t.check(!/后解锁/.test(candy.lore) && /点击买 1 个/.test(candy.lore), "完成 1 个项目且熟悉后 G2 解锁");
    t.check(/完成 3 个普通项目后解锁（当前 1\/3）/.test(glass.lore), "G3 项目进度显示当前 1/3");
    t.check(/声望达到「可靠」后解锁（还差 70 声望）/.test(glass.lore), "熟悉档 G3 声望还差 70");

    await buyInShop(p, /^糖渍苹果$/, /购买了 糖渍苹果，花 18 金币/);
    await waitCoins(t, "TestPlayer", 433);
    st = await vstock(t);
    t.eq(st.norman_candy_apple, 5, "糖渍苹果库存 6 → 5");
    vp = await vplayer(t, "TestPlayer");
    t.eq(vp.rep, 52, "声望 50 + 2 = 52");
    t.eq(vp.tradeRep, 2, "跨日后首次购买交易声望 2");

    await setRep(t, "TestPlayer", VID, 120);
    await openShop(p);
    cider = p.findSlot(/^苹果酒$/);
    candy = p.findSlot(/^糖渍苹果$/);
    glass = p.findSlot(/^彩窗玻璃片$/);
    t.check(/价格：7 金币/.test(cider.lore), `可靠档苹果酒 round(8*0.9)=7（${cider.lore}）`);
    t.check(/价格：16 金币/.test(candy.lore), `可靠档糖渍苹果 round(18*0.9)=16（${candy.lore}）`);
    t.check(/价格：13 金币/.test(glass.lore), `可靠档彩窗玻璃片 round(14*0.9)=13（${glass.lore}）`);
    t.check(/完成 3 个普通项目后解锁（当前 1\/3）/.test(glass.lore) && !/声望达到/.test(glass.lore),
      `可靠档 G3 只差项目数（${glass.lore}）`);
    m = p.mark();
    await p.click(/^彩窗玻璃片$/);
    await p.waitMsg(/完成 3 个普通项目后解锁（当前 1\/3）/, 5000, m);
    await sleep(200);
    await waitCoins(t, "TestPlayer", 433);

    await setRep(t, "TestPlayer", VID, 260);
    await openShop(p);
    cider = p.findSlot(/^苹果酒$/);
    candy = p.findSlot(/^糖渍苹果$/);
    glass = p.findSlot(/^彩窗玻璃片$/);
    t.check(/价格：6 金币/.test(cider.lore), `挚友档苹果酒 round(8*0.8)=6（${cider.lore}）`);
    t.check(/价格：14 金币/.test(candy.lore), `挚友档糖渍苹果 round(18*0.8)=14（${candy.lore}）`);
    t.check(/价格：11 金币/.test(glass.lore), `挚友档彩窗玻璃片 round(14*0.8)=11（${glass.lore}）`);

    await buyInShop(p, /^苹果酒$/, /购买了 苹果酒，花 6 金币/);
    await waitCoins(t, "TestPlayer", 427);
    st = await vstock(t);
    t.eq(st.norman_cider, 5, "苹果酒库存 6 → 5");
    vp = await vplayer(t, "TestPlayer");
    t.eq(vp.rep, 262, "声望 260 + 2 = 262");
    t.eq(vp.tradeRep, 4, "交易声望 2 + 2 = 4");
    t.eq(nameCount(p, "苹果酒"), 7, "买到的苹果酒在背包里（此前已有 6 个）");

    // ---------- 4. 食物/饮料效果 ----------
    t.step("食物效果：苹果酒给速度 45 秒；糖渍苹果给生命恢复 8 秒和伤害吸收 60 秒");
    await t.server.cmd("minecraft:effect clear TestPlayer");
    await sleep(200);
    await p.hold(/^苹果酒$/);
    m = p.mark();
    t.check(await vconsume(t, "TestPlayer"), "uitest village consume 触发 PlayerItemConsumeEvent");
    await p.waitMsg(/喝下苹果酒：速度 45 秒/, 5000, m);
    let eff = effectMap(await veffects(t, "TestPlayer"));
    t.check(!!eff.speed && eff.speed.amp === 0 && eff.speed.sec >= 40 && eff.speed.sec <= 45,
      `苹果酒给速度 I 约 45 秒（${JSON.stringify(eff)}）`);

    await p.hold(/^糖渍苹果$/);
    m = p.mark();
    t.check(await vconsume(t, "TestPlayer"), "糖渍苹果 consume 事件触发");
    await p.waitMsg(/吃下糖渍苹果：生命恢复 8 秒、伤害吸收 60 秒/, 5000, m);
    eff = effectMap(await veffects(t, "TestPlayer"));
    t.check(!!eff.regeneration && eff.regeneration.amp === 0 && eff.regeneration.sec >= 1 && eff.regeneration.sec <= 8,
      `糖渍苹果给生命恢复 I 8 秒（${JSON.stringify(eff)}）`);
    t.check(!!eff.absorption && eff.absorption.amp === 0 && eff.absorption.sec >= 50 && eff.absorption.sec <= 60,
      `糖渍苹果给伤害吸收 I 60 秒（${JSON.stringify(eff)}）`);

    // ---------- 5. 出售与回购 ----------
    t.step("出售：陌生拒卖；熟悉后小麦左键/Shift 卖、特产回购，Worker 余额逐笔核对");
    await setRep(t, "TestPlayer", VID, 0);
    await t.server.cmd("minecraft:clear TestPlayer");
    await sleep(200);
    await give(t, "TestPlayer", "wheat", 10);
    await openSell(p);
    let wheat = p.findSlot(/^小麦$/);
    t.check(/收购价：2 金币 \/ 个/.test(wheat.lore), `小麦收购价 2 金币（${wheat.lore}）`);
    t.check(/你有：10 个/.test(wheat.lore), "卖页显示背包有 10 个小麦");
    t.check(/声望达到「熟悉」后可出售（还差 40 声望）/.test(wheat.lore), "陌生档出售提示还差 40 声望");
    t.check(/声望达到「熟悉」后可出售（还差 40 声望）/.test(p.findSlot(/^苹果酒$/).lore), "陌生档特产回购也灰");
    m = p.mark();
    await p.click(/^小麦$/);
    await p.waitMsg(/声望达到「熟悉」后可出售（还差 40 声望）/, 5000, m);
    await sleep(250);
    await waitCoins(t, "TestPlayer", 427);
    t.eq(rawCount(p, "wheat"), 10, "拒卖时不扣小麦");
    vp = await vplayer(t, "TestPlayer");
    t.eq(vp.rep, 0, "拒卖不加声望");
    t.eq(vp.tradeRep, 4, "拒卖不加交易声望");

    await setRep(t, "TestPlayer", VID, 40);
    await openSell(p);
    wheat = p.findSlot(/^小麦$/);
    t.check(/左键卖 1 个 · Shift 卖整组/.test(wheat.lore) && !/声望达到/.test(wheat.lore), "熟悉后小麦可卖");
    m = p.mark();
    await p.click(/^小麦$/);
    await p.waitMsg(/卖出 小麦 ×1，获得 2 金币/, 6000, m);
    await waitCoins(t, "TestPlayer", 429);
    t.eq(rawCount(p, "wheat"), 9, "左键卖 1 个，小麦剩 9");
    vp = await vplayer(t, "TestPlayer");
    t.eq(vp.rep, 41, "卖 1 次 +1 声望（40 → 41）");
    t.eq(vp.tradeRep, 5, "卖 1 次 +1 交易声望（4 → 5）");
    await sleep(250);
    await p.waitWindow(/^出售物资$/);
    t.check(/你有：9 个/.test(p.findSlot(/^小麦$/).lore), "出售页刷新显示小麦剩 9 个");

    m = p.mark();
    await p.click(/^小麦$/, { mode: 1 });
    await p.waitMsg(/卖出 小麦 ×9，获得 18 金币/, 6000, m);
    await waitCoins(t, "TestPlayer", 447);
    t.eq(rawCount(p, "wheat"), 0, "Shift 卖光小麦");
    vp = await vplayer(t, "TestPlayer");
    t.eq(vp.rep, 42, "卖 1 次 +1 声望（41 → 42）");
    t.eq(vp.tradeRep, 6, "卖 1 次 +1 交易声望（5 → 6）");
    await sleep(250);
    await p.waitWindow(/^出售物资$/);

    await openShop(p);
    await buyInShop(p, /^苹果酒$/, /购买了 苹果酒，花 8 金币/);
    await waitCoins(t, "TestPlayer", 439);
    t.eq(nameCount(p, "苹果酒"), 1, "买 1 个苹果酒");
    await openSell(p);
    let sellCider = p.findSlot(/^苹果酒$/);
    t.check(/回购价：3 金币/.test(sellCider.lore), `苹果酒回购价 round(8*0.4)=3（${sellCider.lore}）`);
    t.check(/你有：1 个/.test(sellCider.lore) && /Shift 卖所有整份/.test(sellCider.lore), "回购显示有 1 个苹果酒");
    m = p.mark();
    await p.click(/^苹果酒$/, { mode: 1 });
    await p.waitMsg(/卖出 苹果酒 ×1，获得 3 金币/, 6000, m);
    await waitCoins(t, "TestPlayer", 442);
    t.eq(nameCount(p, "苹果酒"), 0, "Shift 卖光 1 个苹果酒");
    vp = await vplayer(t, "TestPlayer");
    t.eq(vp.rep, 45, "声望 44（买 +2）后卖 +1 = 45");
    t.eq(vp.tradeRep, 9, "交易声望 6 + 2（买）+ 1（卖）= 9");
    await sleep(250);
    await p.waitWindow(/^出售物资$/);

    // ---------- 6. 交易声望日上限与跨日重置 ----------
    t.step("交易声望每日合计上限 20：买卖到顶后不再加；rollover 1 重置额度");
    await setRep(t, "TestPlayer", VID, 40);
    await openShop(p);
    for (let i = 0; i < 4; i++) await buyInShop(p, /^苹果酒$/, /购买了 苹果酒，花 8 金币/);
    await waitCoins(t, "TestPlayer", 410);
    st = await vstock(t);
    t.eq(st.norman_cider, 0, "买 4 个苹果酒后库存 0");
    await buyInShop(p, /^糖渍苹果$/, /购买了 糖渍苹果，花 18 金币/);
    await waitCoins(t, "TestPlayer", 392);
    vp = await vplayer(t, "TestPlayer");
    t.eq(vp.rep, 50, "4 次买苹果酒 + 1 次买糖渍苹果 = +10 声望（40 → 50）");
    t.eq(vp.tradeRep, 19, "交易声望 9 + 4×2 + 2 = 19");
    await buyInShop(p, /^糖渍苹果$/, /购买了 糖渍苹果，花 18 金币/);
    await waitCoins(t, "TestPlayer", 374);
    vp = await vplayer(t, "TestPlayer");
    t.eq(vp.rep, 51, "交易声望只剩 1 点额度，再买糖渍苹果只 +1 声望（50 → 51）");
    t.eq(vp.tradeRep, 20, "交易声望 19 + 2 封顶 20");

    await buyInShop(p, /^糖渍苹果$/, /购买了 糖渍苹果，花 18 金币/);
    await waitCoins(t, "TestPlayer", 356);
    vp = await vplayer(t, "TestPlayer");
    t.eq(vp.tradeRep, 20, "上限后继续买交易声望仍 20");
    t.eq(vp.rep, 51, "上限后继续买总声望不涨");
    st = await vstock(t);
    t.eq(st.norman_candy_apple, 2, "上限后仍能买东西（糖渍苹果库存 5 → 4 → 3 → 2）");

    await give(t, "TestPlayer", "cobblestone", 1);
    await openSell(p);
    m = p.mark();
    await p.click(/^圆石$/);
    await p.waitMsg(/卖出 圆石 ×1，获得 1 金币/, 6000, m);
    await waitCoins(t, "TestPlayer", 357);
    vp = await vplayer(t, "TestPlayer");
    t.eq(vp.tradeRep, 20, "上限后卖东西不加交易声望");
    t.eq(vp.rep, 51, "上限后卖东西不加总声望");
    await sleep(250);
    await p.waitWindow(/^出售物资$/);

    await t.server.cmd("jh village rollover 1", /已前进 1 天/, 8000);
    st = await vstock(t);
    t.check(st.norman_cider === 9 && st.norman_candy_apple === 9 && st.norman_glass === 9,
      `完成农舍 3 阶段后每日库存 6+3=9（${JSON.stringify(st)}）`);
    vp = await vplayer(t, "TestPlayer");
    t.eq(vp.tradeRep, 0, "跨日后交易声望额度重置为 0");
    t.eq(vp.rep, 51, "跨日不清总声望");
    await give(t, "TestPlayer", "cobblestone", 1);
    await openSell(p);
    m = p.mark();
    await p.click(/^圆石$/);
    await p.waitMsg(/卖出 圆石 ×1，获得 1 金币/, 6000, m);
    await waitCoins(t, "TestPlayer", 358);
    vp = await vplayer(t, "TestPlayer");
    t.eq(vp.tradeRep, 1, "跨日后出售重新获得交易声望 1");
    t.eq(vp.rep, 52, "总声望 51 + 1 = 52");
    await sleep(250);
    await p.waitWindow(/^出售物资$/);

    // ---------- 7. 声望上限与捐赠每日上限 ----------
    t.step("声望上限 9999：满声望买东西仍扣币但不涨声望；捐赠每日上限 40，跨日恢复");
    await setRep(t, "TestPlayer", VID, 9999);
    await openShop(p);
    await buyInShop(p, /^苹果酒$/, /购买了 苹果酒，花 6 金币/);
    await waitCoins(t, "TestPlayer", 352);
    vp = await vplayer(t, "TestPlayer");
    t.eq(vp.rep, 9999, "声望封顶 9999 不再增加");
    t.eq(vp.tradeRep, 3, "满声望时交易声望仍照常记 1 + 2 = 3");
    st = await vstock(t);
    t.eq(st.norman_cider, 8, "满声望仍能买，库存 9 → 8");

    await setRep(t, "TestPlayer", VID, 0);
    await giveMany(t, "TestPlayer", [["stone_bricks", 32], ["cobblestone", 16], ["stripped_oak_log", 8]]);
    await openDonate(p);
    m = p.mark();
    await p.click(/^一键补齐$/);
    await p.waitMsg(/「橡木渡」的「石砌礼拜堂」完成第 1 阶段「石砌中殿」/, 8000, m);
    await sleep(200);
    await p.waitWindow(/^捐赠 · 当前项目$/);
    vp = await vplayer(t, "TestPlayer");
    t.eq(vp.contrib, 56, "礼拜堂阶段 1 捐 56 件");
    t.eq(vp.rep, 14, "捐赠 56/4 = 14 声望");
    t.eq(vp.donateRep, 14, "今日捐赠声望 14");

    await giveMany(t, "TestPlayer", [["stone_bricks", 24], ["glass_pane", 12], ["dark_oak_planks", 16], ["dark_oak_stairs", 16]]);
    m = p.mark();
    await p.click(/^一键补齐$/);
    await p.waitMsg(/「橡木渡」的「石砌礼拜堂」完成第 2 阶段「尖拱彩窗」/, 8000, m);
    await sleep(200);
    await p.waitWindow(/^捐赠 · 当前项目$/);
    vp = await vplayer(t, "TestPlayer");
    t.eq(vp.contrib, 124, "累计捐 56 + 68 = 124 件");
    t.eq(vp.rep, 31, "累计捐赠声望 floor(124/4) = 31");
    t.eq(vp.donateRep, 31, "今日捐赠声望 31");

    await giveMany(t, "TestPlayer", [["stone_bricks", 24], ["white_stained_glass_pane", 8], ["bell", 1], ["dark_oak_slab", 12], ["torch", 4]]);
    m = p.mark();
    await p.click(/^一键补齐$/);
    await p.waitMsg(/「橡木渡」的「石砌礼拜堂」完成第 3 阶段「钟楼」/, 8000, m);
    await sleep(200);
    await p.waitWindow(/^捐赠 · 当前项目$/);
    vp = await vplayer(t, "TestPlayer");
    t.eq(vp.contrib, 173, "累计捐 124 + 49 = 173 件");
    t.eq(vp.donateRep, 40, "今日捐赠声望封顶 40（173/4=43 但超出不记）");
    t.eq(vp.rep, 40, "总声望只涨到 40");
    v = await vi(t, VID);
    t.check(v.done === 2 && v.current === "market" && v.stage === 0, `礼拜堂完成，当前木棚集市（done=${v.done} current=${v.current}）`);

    await giveMany(t, "TestPlayer", [["oak_fence", 16], ["stripped_oak_log", 12], ["oak_planks", 16]]);
    m = p.mark();
    await p.click(/^一键补齐$/);
    await p.waitMsg(/「橡木渡」的「木棚集市」完成第 1 阶段「木柱棚架」/, 8000, m);
    await sleep(200);
    await p.waitWindow(/^捐赠 · 当前项目$/);
    vp = await vplayer(t, "TestPlayer");
    t.eq(vp.contrib, 217, "又捐 44 件，累计 217");
    t.eq(vp.donateRep, 40, "当日已达上限，继续捐捐赠声望仍 40");
    t.eq(vp.rep, 40, "总声望仍 40");
    await closeWait(p);

    await t.server.cmd("jh village rollover 1", /已前进 1 天/, 8000);
    st = await vstock(t);
    t.check(st.norman_cider === 12 && st.norman_candy_apple === 12 && st.norman_glass === 12,
      `完成 7 个阶段后每日库存封顶 12（${JSON.stringify(st)}）`);
    vp = await vplayer(t, "TestPlayer");
    t.eq(vp.donateRep, 0, "跨日后捐赠声望清零");
    t.eq(vp.tradeRep, 0, "跨日后交易声望清零");
    t.eq(vp.rep, 40, "跨日不清总声望");

    await giveMany(t, "TestPlayer", [["oak_planks", 24], ["oak_slab", 12], ["white_wool", 12], ["oak_fence", 12]]);
    await openDonate(p);
    m = p.mark();
    await p.click(/^一键补齐$/);
    await p.waitMsg(/「橡木渡」的「木棚集市」完成第 2 阶段「摊位货架」/, 8000, m);
    await sleep(200);
    await p.waitWindow(/^捐赠 · 当前项目$/);
    vp = await vplayer(t, "TestPlayer");
    t.eq(vp.contrib, 277, "跨日捐 60 件，累计 277");
    t.eq(vp.donateRep, 15, "跨日后捐赠声望重新记 60/4 = 15");
    t.eq(vp.rep, 55, "总声望 40 + 15 = 55");
    await closeWait(p);

    // ---------- 8. G3 解锁、建筑特产无食用效果、奇观 9 折 ----------
    t.step("3 个普通项目后 G3 只差声望；可靠解锁彩窗玻璃片；建筑特产无食用效果；奇观落成 9 折");
    await t.server.cmd("jh village advance norman-1", /已推进村庄/, 8000);
    v = await vi(t, VID);
    t.check(v.done === 3 && v.current === "castle" && v.stage === 0,
      `3 个普通项目完成，奇观石堡成为当前项目（done=${v.done} current=${v.current}）`);
    await openShop(p);
    glass = p.findSlot(/^彩窗玻璃片$/);
    t.check(/声望达到「可靠」后解锁（还差 65 声望）/.test(glass.lore) && !/完成 3 个普通项目后解锁/.test(glass.lore),
      `项目数够了，G3 只差 65 声望（${glass.lore}）`);
    m = p.mark();
    await p.click(/^彩窗玻璃片$/);
    await p.waitMsg(/声望达到「可靠」后解锁（还差 65 声望）/, 5000, m);
    await sleep(200);
    await waitCoins(t, "TestPlayer", 352);

    await setRep(t, "TestPlayer", VID, 120);
    await openShop(p);
    glass = p.findSlot(/^彩窗玻璃片$/);
    t.check(/价格：13 金币/.test(glass.lore) && /点击买 1 份（4 个）/.test(glass.lore), `G3 解锁后可买，13 金币 4 个一份（${glass.lore}）`);
    await buyInShop(p, /^彩窗玻璃片$/, /购买了 彩窗玻璃片，花 13 金币/);
    await waitCoins(t, "TestPlayer", 339);
    st = await vstock(t);
    t.eq(st.norman_glass, 11, "彩窗玻璃片买一份扣 1 库存（12 → 11）");
    t.eq(nameCount(p, "彩窗玻璃片"), 4, "一份 4 个彩窗玻璃片进背包");
    vp = await vplayer(t, "TestPlayer");
    t.eq(vp.rep, 122, "声望 120 + 2 = 122");
    t.eq(vp.tradeRep, 2, "跨日后买一份交易声望 2");

    await t.server.cmd("minecraft:effect clear TestPlayer");
    await sleep(200);
    await p.hold(/^彩窗玻璃片$/);
    m = p.mark();
    t.check(await vconsume(t, "TestPlayer"), "彩窗玻璃片 consume 事件可触发");
    await sleep(400);
    t.eq(await veffects(t, "TestPlayer"), "none", "建筑装饰特产没有食用效果");
    t.check(!p.msgs.slice(m).some((x) => /喝下|吃下/.test(x.text)), "建筑特产不提示喝下/吃下");

    const wonderMark = p.mark();
    for (let i = 0; i < 3; i++) await t.server.cmd("jh village advance norman-1", /已推进村庄/, 8000);
    await p.waitMsg(/奇观「石堡」落成/, 8000, wonderMark);
    await p.waitMsg(/9 折/, 8000, wonderMark);
    v = await vi(t, VID);
    t.check(v.done === 4 && v.current === "done" && v.discounted === 1,
      `奇观完成：done=4 current=done discounted=1（done=${v.done} current=${v.current} discounted=${v.discounted}）`);
    st = await vstock(t);
    t.check(st.norman_cider === 12 && st.norman_candy_apple === 12 && st.norman_glass === 12,
      `奇观落成库存 +2 封顶 12（${JSON.stringify(st)}）`);

    await setRep(t, "TestPlayer", VID, 260);
    await openShop(p);
    const shopHead = p.findSlot(/^特产商店$/).lore;
    t.check(/奇观已落成：价格再 ×0.9（已计入）/.test(shopHead), `商店页标注奇观 9 折（${shopHead}）`);
    t.check(/×0.8（挚友档）/.test(shopHead), "商店页显示挚友档倍率 ×0.8");
    cider = p.findSlot(/^苹果酒$/);
    candy = p.findSlot(/^糖渍苹果$/);
    glass = p.findSlot(/^彩窗玻璃片$/);
    t.check(/价格：6 金币/.test(cider.lore), `奇观 9 折 + 挚友 8 折苹果酒 6 金币（${cider.lore}）`);
    t.check(/价格：13 金币/.test(candy.lore), `奇观 9 折 + 挚友 8 折糖渍苹果 13 金币（${candy.lore}）`);
    t.check(/价格：10 金币/.test(glass.lore), `奇观 9 折 + 挚友 8 折彩窗玻璃片 10 金币（${glass.lore}）`);

    await buyInShop(p, /^彩窗玻璃片$/, /购买了 彩窗玻璃片，花 10 金币/);
    await waitCoins(t, "TestPlayer", 329);
    t.eq(nameCount(p, "彩窗玻璃片"), 8, "再买一份 4 个，共 8 个彩窗玻璃片");
    st = await vstock(t);
    t.eq(st.norman_glass, 11, "奇观补到 12 后再买一份剩 11");
    vp = await vplayer(t, "TestPlayer");
    t.eq(vp.rep, 262, "声望 260 + 2 = 262");
    t.eq(vp.tradeRep, 4, "交易声望 2 + 2 = 4");

    await openSell(p);
    sellCider = p.findSlot(/^彩窗玻璃片$/);
    t.check(/回购价：6 金币 \/ 4 个/.test(sellCider.lore), `彩窗玻璃片回购按份 6 金币/4 个（${sellCider.lore}）`);
    t.check(/你有：8 个（每 4 个一份）/.test(sellCider.lore), "回购页显示 8 个（每 4 个一份）");
    m = p.mark();
    await p.click(/^彩窗玻璃片$/);
    await p.waitMsg(/卖出 彩窗玻璃片 ×4，获得 6 金币/, 6000, m);
    await waitCoins(t, "TestPlayer", 335);
    t.eq(nameCount(p, "彩窗玻璃片"), 4, "左键卖 1 份（4 个），剩 4 个");
    vp = await vplayer(t, "TestPlayer");
    t.eq(vp.rep, 263, "声望 262 + 1 = 263");
    t.eq(vp.tradeRep, 5, "交易声望 4 + 1 = 5");
    await sleep(250);
    await p.waitWindow(/^出售物资$/);
    m = p.mark();
    await p.click(/^彩窗玻璃片$/, { mode: 1 });
    await p.waitMsg(/卖出 彩窗玻璃片 ×4，获得 6 金币/, 6000, m);
    await waitCoins(t, "TestPlayer", 341);
    t.eq(nameCount(p, "彩窗玻璃片"), 0, "Shift 卖光剩余彩窗玻璃片");
    vp = await vplayer(t, "TestPlayer");
    t.eq(vp.rep, 264, "声望 263 + 1 = 264");
    t.eq(vp.tradeRep, 6, "交易声望 5 + 1 = 6");
    await sleep(250);
    await p.waitWindow(/^出售物资$/);
    await closeWait(p);

    // ---------- 9. 行商 ----------
    t.step("行商：1.2 倍价格、库存 4、每人每种限购 2；两个玩家买到售完；rollover 3 轮换印度并重置");
    await setRep(t, "Hachimew", VID, 260);
    await waitCoins(t, "Hachimew", 500);
    await t.server.cmd("jh village hawker rotate norman", /行商已轮换：诺曼文化/, 8000);
    let hk = await vhawker(t);
    t.eq(hk.culture, "norman", "行商强制切到诺曼文化");
    t.check(hk.stockMap.norman_cider === 4 && hk.stockMap.norman_candy_apple === 4 && hk.stockMap.norman_glass === 4,
      `行商诺曼 3 种特产各 4 库存（${JSON.stringify(hk.stockMap)}）`);
    const hkCycle = hk.cycle;

    await closeWait(p);
    p.cmd("jh village");
    await p.waitWindow(/^文化村庄$/);
    let homeHawker = p.findSlot(/^行商$/);
    t.check(/今日行商：诺曼文化 · 还剩 3 天轮换/.test(homeHawker.lore), `首页行商条目显示诺曼文化还剩 3 天（${homeHawker.lore}）`);
    t.check(/每 3 天换一个文化/.test(homeHawker.lore), "首页行商条目说明每 3 天轮换");
    await p.click(/^行商$/);
    await p.waitWindow(/^行商$/);
    const hkHead = p.findSlot(/^行商$/).lore;
    t.check(/今日行商：诺曼文化 · 还剩 3 天轮换/.test(hkHead) && /价格为基础价 ×1.2，不吃声望和奇观折扣/.test(hkHead)
      && /每周期每人每种限购 2 件/.test(hkHead), `行商页头显示文化/倍率/限购（${hkHead}）`);
    cider = p.findSlot(/^苹果酒$/);
    t.check(/价格：10 金币/.test(cider.lore), `行商苹果酒 10 金币（8×1.2=9.6，${cider.lore}）`);
    t.check(/本周期剩余：4/.test(cider.lore) && /你已买：0 \/ 2/.test(cider.lore), `行商显示库存 4 / 已买 0/2（${cider.lore}）`);

    const pCiderBefore = nameCount(p, "苹果酒");
    for (let i = 0; i < 2; i++) await buyInShop(p, /^苹果酒$/, /从行商买了 苹果酒，花 10 金币/, /^行商$/);
    await waitCoins(t, "TestPlayer", 321);
    t.eq(nameCount(p, "苹果酒"), pCiderBefore + 2, "行商买 2 个苹果酒进背包");
    hk = await vhawker(t);
    t.eq(hk.stockMap.norman_cider, 2, "行商苹果酒库存 4 → 2");
    vp = await vplayer(t, "TestPlayer");
    t.eq(vp.hawkerCycle, hkCycle, "TestPlayer 限购周期记录当前行商周期");
    t.eq(vp.tradeRep, 6, "行商购买不改变村庄交易声望");

    m = p.mark();
    await p.click(/^苹果酒$/);
    await p.waitMsg(/行商限购：每周期每人每种最多 2 件，你已经买满/, 5000, m);
    await sleep(200);
    await waitCoins(t, "TestPlayer", 321);
    hk = await vhawker(t);
    t.eq(hk.stockMap.norman_cider, 2, "被限购拒绝时不扣行商库存");
    await closeWait(p);

    await openHawker(h);
    cider = h.findSlot(/^苹果酒$/);
    t.check(/价格：10 金币/.test(cider.lore), `Hachimew 声望 260 行商价仍是 10 金币（${cider.lore}）`);
    t.check(/本周期剩余：2/.test(cider.lore) && /你已买：0 \/ 2/.test(cider.lore), "Hachimew 行商页显示剩余 2 / 已买 0/2");
    for (let i = 0; i < 2; i++) await buyInShop(h, /^苹果酒$/, /从行商买了 苹果酒，花 10 金币/, /^行商$/);
    await waitCoins(t, "Hachimew", 480);
    t.eq(nameCount(h, "苹果酒"), 2, "Hachimew 行商买 2 个苹果酒");
    hk = await vhawker(t);
    t.eq(hk.stockMap.norman_cider, 0, "两名玩家各买 2 个后行商苹果酒售完（库存 0）");
    let hv = await vplayer(t, "Hachimew");
    t.eq(hv.hawkerCycle, hkCycle, "Hachimew 限购周期记录当前行商周期");
    m = h.mark();
    await h.click(/^苹果酒$/);
    await h.waitMsg(/行商限购|本周期已售完/, 5000, m);
    await sleep(200);
    await waitCoins(t, "Hachimew", 480);
    await closeWait(h);

    await t.server.cmd("jh village rollover 3", /已前进 3 天/, 8000);
    hk = await vhawker(t);
    t.eq(hk.culture, "indian", "rollover 3 后行商轮到印度文化");
    t.eq(hk.cycle, hkCycle + 1, "行商周期 +1");
    t.check(hk.stockMap.indian_chai === 4 && hk.stockMap.indian_mango === 4 && hk.stockMap.indian_tile === 4,
      `印度行商 3 种特产库存重置为 4（${JSON.stringify(hk.stockMap)}）`);
    vp = await vplayer(t, "TestPlayer");
    hv = await vplayer(t, "Hachimew");
    t.check(vp.hawkerCycle === hk.cycle && hv.hawkerCycle === hk.cycle, "轮换后两名玩家限购周期都更新");
    t.eq(vp.tradeRep, 0, "rollover 3 重置交易声望");
    t.eq(vp.donateRep, 0, "rollover 3 重置捐赠声望");

    await openHawker(p);
    const chai = p.findSlot(/^香料奶茶$/);
    t.check(/价格：10 金币/.test(chai.lore), `印度香料奶茶行商价 10 金币（8×1.2，${chai.lore}）`);
    t.check(/本周期剩余：4/.test(chai.lore) && /你已买：0 \/ 2/.test(chai.lore), "轮换后限购重置为 0/2、库存 4");
    for (let i = 0; i < 2; i++) await buyInShop(p, /^香料奶茶$/, /从行商买了 香料奶茶，花 10 金币/, /^行商$/);
    await waitCoins(t, "TestPlayer", 301);
    t.eq(nameCount(p, "香料奶茶"), 2, "TestPlayer 轮换后买 2 个香料奶茶");
    hk = await vhawker(t);
    t.eq(hk.stockMap.indian_chai, 2, "印度香料奶茶行商库存 4 → 2");
    vp = await vplayer(t, "TestPlayer");
    t.eq(vp.rep, 264, "行商购买不加村庄声望（仍 264）");
    await closeWait(p);

    // ---------- 10. 攻击村长/守卫惩罚与冷却 ----------
    t.step("攻击村长/守卫：非管理员 -15 声望、30 秒冷却内不重复扣、村长和守卫不掉血；管理员不受罚");
    await setRep(t, "Hachimew", VID, 100);
    // 村庄范围较大，守卫可能巡逻走远或刚被村务定时任务补刷：放宽搜索半径轮询等它出现，再挪到中央广场空地
    const golemSel = `@e[type=minecraft:iron_golem,x=${X},y=${Y},z=${Z},distance=..60,limit=1]`;
    let golemHp0 = NaN;
    for (let i = 0; i < 30 && !(golemHp0 > 0); i++) {
      await t.server.cmd(`minecraft:tp ${golemSel} ${X + 0.5} ${Y + 1} ${Z + 0.5}`, /Teleported|No entity|No entities/, 6000).catch(() => {});
      await sleep(500);
      golemHp0 = await entityNumber(t, golemSel, "Health");
    }
    t.check(golemHp0 > 0, `守卫铁傀儡存在且满血（${golemHp0}）`);
    let hm = h.mark();
    await t.server.cmd(`minecraft:damage ${golemSel} 1 minecraft:player_attack by Hachimew`);
    await sleep(500);
    t.check(!h.msgs.slice(hm).some((x) => /声望 -15/.test(x.text)), "管理员模式打守卫不扣声望");
    t.eq((await vplayer(t, "Hachimew")).rep, 100, "管理员模式打守卫声望仍 100");
    t.check(Math.abs((await entityNumber(t, golemSel, "Health")) - golemHp0) < 0.01, "管理员模式打守卫也不掉血");

    await adminOff(t, h);
    hm = h.mark();
    await t.server.cmd(`minecraft:damage ${golemSel} 1 minecraft:player_attack by Hachimew`);
    await h.waitMsg(/声望 -15/, 6000, hm);
    await sleep(250);
    t.eq((await vplayer(t, "Hachimew")).rep, 85, "非管理员打守卫扣 15 声望（100 → 85）");
    t.check(Math.abs((await entityNumber(t, golemSel, "Health")) - golemHp0) < 0.01, `守卫被攻击不掉血（仍 ${golemHp0}）`);
    await sleep(1300);
    const hm2 = h.mark();
    await t.server.cmd(`minecraft:damage ${golemSel} 1 minecraft:player_attack by Hachimew`);
    await sleep(600);
    t.check(!h.msgs.slice(hm2).some((x) => /声望 -15/.test(x.text)), "30 秒冷却内再打守卫不再提示扣声望");
    t.eq((await vplayer(t, "Hachimew")).rep, 85, "30 秒冷却内再打守卫声望仍 85");
    t.check(Math.abs((await entityNumber(t, golemSel, "Health")) - golemHp0) < 0.01, "冷却内再打守卫仍不掉血");

    await setRep(t, "TestPlayer", VID, 100);
    await tp(t, p, X + 2.5, Y + 1, Z + 1.5);
    const elderSel = `@e[type=minecraft:villager,x=${X + 2},y=${Y},z=${Z + 2},distance=..10,limit=1]`;
    const elderHp0 = await entityNumber(t, elderSel, "Health");
    t.check(elderHp0 > 0, `村长存在且满血（${elderHp0}）`);
    let pm = p.mark();
    await attackNear(p, "villager");
    await p.waitMsg(/声望 -15/, 6000, pm);
    await sleep(250);
    t.eq((await vplayer(t, "TestPlayer")).rep, 85, "非管理员打村长扣 15 声望（100 → 85）");
    t.check(Math.abs((await entityNumber(t, elderSel, "Health")) - elderHp0) < 0.01, `村长被攻击不掉血（仍 ${elderHp0}）`);
    await sleep(1300);
    pm = p.mark();
    await attackNear(p, "villager");
    await sleep(900);
    t.check(!p.msgs.slice(pm).some((x) => /声望 -15/.test(x.text)), "30 秒冷却内再打村长不再提示扣声望");
    t.eq((await vplayer(t, "TestPlayer")).rep, 85, "30 秒冷却内再打村长声望仍 85");
    t.check(Math.abs((await entityNumber(t, elderSel, "Health")) - elderHp0) < 0.01, "冷却内再打村长仍不掉血");

    // ---------- 11. 委托任务（WP4） ----------
    t.step("委托 offers 确定性：陌生档 2 个、可靠档 3 个、重复一致、rollover 1 换新");
    await t.server.cmd("minecraft:clear TestPlayer");
    await sleep(250);
    await closeWait(p);
    await waitCoins(t, "TestPlayer", 301);
    let bal = 301;
    let qOffers = await questOffers(t);
    t.eq(qOffers.length, 2, "TestPlayer 声望 85（未到可靠档）每日 2 个委托");
    for (const o of qOffers) {
      const needTarget = o.type !== "deliver";
      const matOk = o.type === "visit" ? o.material === "none" && o.amount === 0 : o.material !== "none" && o.amount > 0;
      t.check(!!o.type && !!o.template && matOk && o.minutes > 0
        && (needTarget ? !!o.target : true) && !!o.reward,
        `offer 行字段齐全（type=${o.type} material=${o.material} amount=${o.amount} target=${o.target} reward=${o.reward}）`);
    }
    await setRep(t, "TestPlayer", VID, 120);
    const qOffers3 = await questOffers(t);
    t.eq(qOffers3.length, 3, "可靠档每日 3 个委托");
    t.eq(new Set(qOffers3.map((o) => o.type)).size, 3, "可靠档 3 个委托类型互不重复");
    t.eq(JSON.stringify(await questOffers(t)), JSON.stringify(qOffers3), "同村同一天 offers 重复查询一致");
    await t.server.cmd("jh village rollover 1", /已前进 1 天/, 8000);
    const qOffersRoll = await questOffers(t);
    t.eq(qOffersRoll.length, 3, "rollover 后可靠档仍是 3 个委托");
    t.check(JSON.stringify(qOffersRoll) !== JSON.stringify(qOffers3),
      `rollover 1 后 offers 换一批（${qOffers3.map((o) => o.type)} → ${qOffersRoll.map((o) => o.type)}）`);

    // deliver
    t.step("委托 deliver：面板接取、给 8 份材料、面板交付，金币/声望/经验增加且扣料");
    await t.server.cmd("minecraft:clear TestPlayer");
    await sleep(250);
    const deliverOffer = await ensureOffer(t, "deliver");
    await openQuests(p);
    let qm = p.mark();
    await p.click(new RegExp("^" + QUEST_NAME.deliver + "："));
    await p.waitMsg(/已接受委托/, 6000, qm);
    await sleep(300);
    await p.waitWindow(/^委托 · /);
    vp = await vplayer(t, "TestPlayer");
    t.eq(vp.active, 1, "接取 deliver 后 active=1");
    let ql = await questActive(t);
    t.check(ql.some((l) => /type=deliver/.test(l) && /left=\d+/.test(l) && /reward=18\/10\/80/.test(l)),
      `quest list 输出进行中委托（${ql.join(" | ")}）`);
    const delMat = String(deliverOffer.material).toLowerCase();
    await give(t, "TestPlayer", delMat, 8);
    await sleep(250);
    await openQuests(p);
    const delBefore = await vplayer(t, "TestPlayer");
    qm = p.mark();
    await p.click(/^交付$/);
    const delMsg = await p.waitMsg(/委托完成：「/, 8000, qm);
    t.check(/金币 \+18/.test(delMsg.text) && /声望 \+10/.test(delMsg.text) && /经验 \+80/.test(delMsg.text),
      `交付完成消息写清金币/声望/经验（${delMsg.text}）`);
    await waitCoins(t, "TestPlayer", bal + 18);
    bal += 18;
    vp = await vplayer(t, "TestPlayer");
    t.eq(vp.active, 0, "交付后 active=0");
    t.eq(vp.rep, delBefore.rep + 10, "委托交付声望 +10");
    t.eq(vp.xp, delBefore.xp + 80, "委托交付给 80 原版经验");
    t.eq(rawCount(p, delMat), 0, "8 份材料已从背包扣除");
    await sleep(350);
    await p.waitWindow(/^委托 · /);

    t.step("委托重复接取：完成后再接同一模板被拒，不重复给奖励");
    const repBeforeDup = (await vplayer(t, "TestPlayer")).rep;
    const xpBeforeDup = (await vplayer(t, "TestPlayer")).xp;
    const coinsBeforeDup = (await t.worker.player("TestPlayer")).coins;
    qm = p.mark();
    await p.click(new RegExp("^" + QUEST_NAME.deliver + "："));
    const dupMsg = await p.waitMsg(/今天已经接过这个委托了/, 6000, qm);
    t.check(/明天再来/.test(dupMsg.text), `同日同模板重复接取被拒提示（${dupMsg.text}）`);
    await sleep(350);
    await p.waitWindow(/^委托 · /);
    vp = await vplayer(t, "TestPlayer");
    t.eq(vp.active, 0, "重复接取被拒 active 仍为 0");
    t.eq(vp.rep, repBeforeDup, "重复接取被拒不扣声望");
    t.eq(vp.xp, xpBeforeDup, "重复接取被拒不重复给经验");
    t.eq((await t.worker.player("TestPlayer")).coins, coinsBeforeDup, "重复接取被拒不重复给金币");

    // courier
    t.step("委托 courier：接取、带 4 份材料到村南石标，tick 自动完成并扣料");
    await t.server.cmd("minecraft:clear TestPlayer");
    await sleep(250);
    const courierOffer = await ensureOffer(t, "courier");
    await openQuests(p);
    qm = p.mark();
    await p.click(new RegExp("^" + QUEST_NAME.courier + "："));
    await p.waitMsg(/已接受委托/, 6000, qm);
    await sleep(300);
    await p.waitWindow(/^委托 · /);
    t.eq((await vplayer(t, "TestPlayer")).active, 1, "接取 courier 后 active=1");
    const cMat = String(courierOffer.material).toLowerCase();
    const cAmount = Number(courierOffer.amount);
    await give(t, "TestPlayer", cMat, cAmount);
    await sleep(250);
    const cBefore = await vplayer(t, "TestPlayer");
    const [ctx, cty, ctz] = String(courierOffer.target).split(",").map(Number);
    qm = p.mark();
    await tp(t, p, ctx, cty, ctz);
    const cMsg = await p.waitMsg(/委托完成：「/, 8000, qm);
    t.check(/金币 \+24/.test(cMsg.text) && /声望 \+12/.test(cMsg.text) && /经验 \+100/.test(cMsg.text),
      `courier 完成消息（${cMsg.text}）`);
    await waitCoins(t, "TestPlayer", bal + 24);
    bal += 24;
    vp = await vplayer(t, "TestPlayer");
    t.eq(vp.active, 0, "courier 到达并完成，active=0");
    t.eq(vp.rep, cBefore.rep + 12, "courier 声望 +12");
    t.eq(rawCount(p, cMat), 0, "courier 自动扣除材料");

    // visit
    t.step("委托 visit：接取、到村东石灯自动完成");
    const visitOffer = await ensureOffer(t, "visit");
    await openQuests(p);
    qm = p.mark();
    await p.click(new RegExp("^" + QUEST_NAME.visit + "："));
    await p.waitMsg(/已接受委托/, 6000, qm);
    await sleep(300);
    await p.waitWindow(/^委托 · /);
    t.eq((await vplayer(t, "TestPlayer")).active, 1, "接取 visit 后 active=1");
    const vBefore = await vplayer(t, "TestPlayer");
    const [vx, vy, vz] = String(visitOffer.target).split(",").map(Number);
    qm = p.mark();
    await tp(t, p, vx, vy, vz);
    const vMsg = await p.waitMsg(/委托完成：「/, 8000, qm);
    t.check(/金币 \+10/.test(vMsg.text) && /声望 \+8/.test(vMsg.text) && /经验 \+60/.test(vMsg.text),
      `visit 完成消息（${vMsg.text}）`);
    await waitCoins(t, "TestPlayer", bal + 10);
    bal += 10;
    vp = await vplayer(t, "TestPlayer");
    t.eq(vp.active, 0, "visit 到达并完成，active=0");
    t.eq(vp.rep, vBefore.rep + 8, "visit 声望 +8");

    // fetch
    t.step("委托 fetch：接取生成失物，到西侧标记拾取即完成，得诺曼 G1 苹果酒 ×1");
    await t.server.cmd("minecraft:clear TestPlayer");
    await sleep(250);
    await t.server.cmd(`minecraft:execute in minecraft:overworld run minecraft:kill @e[type=item,x=${X - 20},y=${Y + 2},z=${Z - 2},distance=..6]`).catch(() => {});
    await sleep(250);
    const fetchOffer = await ensureOffer(t, "fetch");
    await openQuests(p);
    qm = p.mark();
    await p.click(new RegExp("^" + QUEST_NAME.fetch + "："));
    await p.waitMsg(/已接受委托/, 6000, qm);
    await sleep(500);
    await p.waitWindow(/^委托 · /);
    t.eq((await vplayer(t, "TestPlayer")).active, 1, "接取 fetch 后 active=1");
    t.check(await itemNear(t, X - 20, Y + 2, Z - 2, 6), "accept fetch 后西侧标记上方生成失物实体");
    const fBefore = await vplayer(t, "TestPlayer");
    const [fx, fy, fz] = String(fetchOffer.target).split(",").map(Number);
    qm = p.mark();
    await tp(t, p, fx, fy, fz);
    const fMsg = await p.waitMsg(/委托完成：「/, 9000, qm);
    t.check(/金币 \+26/.test(fMsg.text) && /声望 \+14/.test(fMsg.text) && /获得苹果酒 ×1/.test(fMsg.text),
      `fetch 完成消息含苹果酒奖励（${fMsg.text}）`);
    await waitCoins(t, "TestPlayer", bal + 26);
    bal += 26;
    vp = await vplayer(t, "TestPlayer");
    t.eq(vp.active, 0, "拾取失物后 active=0");
    t.eq(vp.rep, fBefore.rep + 14, "fetch 声望 +14");
    t.eq(nameCount(p, "苹果酒"), 1, "背包获得诺曼 G1 苹果酒 ×1");
    t.check(!(await itemNear(t, X - 20, Y + 2, Z - 2, 6)), "拾取后失物实体消失");

    // fail + abandon
    t.step("委托失败/放弃：expire 超时扣 5 声望并清失物；面板放弃需确认扣 5；重复操作不重复扣");
    await t.server.cmd("minecraft:clear TestPlayer");
    await sleep(250);
    // 上一段站在西侧失物点，先离开，免得新失物一生成就被自动拾取；跨日后同一 fetch 模板可再接（每日重置）
    await tp(t, p, X + 0.5, Y + 1, Z + 6.5);
    await sleep(400);
    await t.server.cmd("jh village rollover 1", /已前进 1 天/, 8000);
    await ensureOffer(t, "fetch");
    await openQuests(p);
    qm = p.mark();
    await p.click(new RegExp("^" + QUEST_NAME.fetch + "："));
    await p.waitMsg(/已接受委托/, 6000, qm);
    await sleep(500);
    t.check(await itemNear(t, X - 20, Y + 2, Z - 2, 6), "再次接取 fetch 又生成失物实体");
    let failBefore = await vplayer(t, "TestPlayer");
    qm = p.mark();
    await t.server.cmd("jh village quest expire TestPlayer norman-1", /已强制到期 1 个委托/, 8000);
    const failMsg = await p.waitMsg(/委托「.*」超时，声望 -5/, 6000, qm);
    t.check(/超时/.test(failMsg.text), `超时消息（${failMsg.text}）`);
    await sleep(300);
    vp = await vplayer(t, "TestPlayer");
    t.eq(vp.active, 0, "expire 后 active=0");
    t.eq(vp.rep, failBefore.rep - 5, "expire 失败扣 5 声望");
    t.check(!(await itemNear(t, X - 20, Y + 2, Z - 2, 6)), "expire 清掉失物实体");
    ql = await questActive(t);
    t.check(ql.some((l) => /active none=1/.test(l)), `quest list 空时输出 active none=1（${ql.join(" | ")}）`);
    await t.server.cmd("jh village quest expire TestPlayer norman-1", /没有进行中的委托/, 8000);
    t.eq((await vplayer(t, "TestPlayer")).rep, failBefore.rep - 5, "重复 expire 不再扣声望");

    const abOffers = await questOffers(t);
    const abOffer = abOffers.find((o) => o.type !== "fetch") || abOffers[0];
    await openQuests(p);
    qm = p.mark();
    await p.click(new RegExp("^" + QUEST_NAME[abOffer.type] + "："));
    await p.waitMsg(/已接受委托/, 6000, qm);
    await sleep(300);
    await p.waitWindow(/^委托 · /);
    t.eq((await vplayer(t, "TestPlayer")).active, 1, "放弃前已接 1 个委托");
    const abBefore = await vplayer(t, "TestPlayer");
    await closeWait(p);
    await openQuests(p);
    await p.click(/^放弃$/);
    await p.waitWindow(/^放弃委托会扣 5 声望，确定？$/);
    qm = p.mark();
    await p.click(/^确定$/);
    const abMsg = await p.waitMsg(/已放弃委托.*声望 -5/, 6000, qm);
    t.check(/已放弃委托/.test(abMsg.text), `放弃消息（${abMsg.text}）`);
    await sleep(300);
    await p.waitWindow(/^委托 · /);
    vp = await vplayer(t, "TestPlayer");
    t.eq(vp.active, 0, "确认放弃后 active=0");
    t.eq(vp.rep, abBefore.rep - 5, "放弃委托扣 5 声望");
    await t.server.cmd("jh village quest expire TestPlayer norman-1", /没有进行中的委托/, 8000);
    t.eq((await vplayer(t, "TestPlayer")).rep, abBefore.rep - 5, "放弃后再 expire 不重复扣声望");
    t.eq((await vplayer(t, "TestPlayer")).active, 0, "放弃后没有残留进行中委托");
    await closeWait(p);

    // 恢复行商为印度文化并重买 2 个香料奶茶，后续存档字段断言沿用 WP3 状态（委托测试期间 rollover 会轮换行商）
    await t.server.cmd("jh village hawker rotate indian", /行商已轮换：印度文化/, 8000);
    await openHawker(p);
    for (let i = 0; i < 2; i++) await buyInShop(p, /^香料奶茶$/, /从行商买了 香料奶茶，花 10 金币/, /^行商$/);
    await closeWait(p);

    // ---------- 12. 存档字段、status、lint、清理 ----------
    t.step("存档包含行商/库存/玩家交易与行商限购字段且无 .tmp；status 输出、lint 无新数据错误；清理");
    await sleep(1200);
    const villagesYml = fs.readFileSync(t.server.file("plugins/MiniWorld/villages.yml"), "utf8");
    const playersYml = fs.readFileSync(t.server.file("plugins/MiniWorld/village-players.yml"), "utf8");
    t.check(/^hawker:/m.test(villagesYml) && /culture: indian/.test(villagesYml), "villages.yml 有行商当前文化 indian");
    t.check(/stock:/.test(villagesYml), "villages.yml 有库存字段");
    t.check(/pending-rewards: \[\]/.test(villagesYml), "villages.yml 的 pending-rewards 已发完为空");
    t.check(/discounted: true/.test(villagesYml), "villages.yml 记录奇观折扣 discounted: true");
    t.check(/trade-rep-today:/.test(playersYml) && /donate-rep-today:/.test(playersYml), "village-players.yml 有每日交易/捐赠声望字段");
    t.check(/hawker-cycle:/.test(playersYml) && /hawker-bought:/.test(playersYml), "village-players.yml 有行商周期/限购字段");
    t.check(/indian_chai: 2/.test(playersYml), "village-players.yml 记录行商买了 indian_chai 2 件");
    t.check(/active: \[\]/.test(playersYml), "village-players.yml 进行中委托为空");
    t.check(/quest-day:/.test(playersYml) && /quest-templates:/.test(playersYml) && /norman_/.test(playersYml),
      "village-players.yml 持久化当日已接委托模板");
    const dir = t.server.file("plugins/MiniWorld");
    t.check(!fs.readdirSync(dir).some((f) => f.endsWith(".tmp")), "插件数据目录没有 .tmp 残留");

    const statusLine = await t.server.cmd("jh village status norman-1", /VILLAGE id=/, 8000);
    t.check(/id=norman-1/.test(statusLine) && /current=done/.test(statusLine) && /discounted=1/.test(statusLine),
      `jh village status 输出村庄状态（${statusLine}）`);

    const lm = t.server.mark();
    const lintSummary = await t.server.cmd("uitest village lint", /VILLAGE-LINT ok=/, 10000);
    await sleep(400);
    const lintLines = t.server.linesSince(lm);
    const lintErrs = lintLines.filter((l) => /LINT-ERROR /.test(l));
    const badErrs = lintErrs.filter((l) => !/LINT-ERROR 未实现：/.test(l));
    t.check(/VILLAGE-LINT ok=/.test(lintSummary), `lint 输出汇总行（${lintSummary.match(/VILLAGE-LINT[^\n]*/)?.[0] || ""}）`);
    t.eq(badErrs.length, 0, `lint 没有数据/特产/交易错误（${badErrs.join(" | ") || "无"}）`);
    if (lintErrs.length > 0) t.note(`本工作树尚无 WP2 六文化 Builder，lint 仅剩未实现项 ${lintErrs.length} 个`);

    await resetWorld(t);
    t.check(!fs.existsSync(t.server.file("plugins/MiniWorld/villages.yml")), "resetWorld 后 villages.yml 已清掉");
    t.check(!fs.existsSync(t.server.file("plugins/MiniWorld/village-players.yml")), "resetWorld 后 village-players.yml 已清掉");
  },
};
