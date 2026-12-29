// 村公所（星露谷风格）：/cun 与主菜单入口、收集包（5 包、缺料不扣、逐项提交、完成奖励/好感/广播）、
// 出货箱（20 项收购、左键/Shift、每日 10 金币上限）、每日求助（每日池、10 心回礼金苹果）、数据与金币入账。
import { resetPlayer, setLevel } from "./_lib.mjs";
import { sleep } from "../harness/util.mjs";

function decodeInv(line) {
  const out = [];
  for (const tok of line.split(" ").slice(2)) {
    if (tok.startsWith("count=") || !tok.includes("#")) continue;
    const [slot, mat, count, b64n, b64l] = tok.split("#");
    out.push({
      slot: Number(slot), mat, count: Number(count),
      name: Buffer.from(b64n || "", "base64").toString("utf8"),
      lore: Buffer.from(b64l || "", "base64").toString("utf8"),
    });
  }
  return out;
}

async function inv(t, name = "TestPlayer") {
  return decodeInv(await t.server.cmd(`uitest inv ${name}`, /uitest inv/));
}

function countMat(items, mat) {
  return items.filter((i) => i.mat === mat).reduce((n, i) => n + i.count, 0);
}

function parseKv(str) {
  const out = {};
  for (const tok of str.trim().split(/\s+/)) {
    const i = tok.indexOf("=");
    if (i > 0) out[tok.slice(0, i)] = tok.slice(i + 1);
  }
  return out;
}

async function stardewInfo(t, name = "TestPlayer") {
  const line = await t.server.cmd(`uitest stardew info ${name}`, /uitest stardew info hearts=/);
  const tag = "uitest stardew info ";
  return parseKv(line.slice(line.indexOf(tag) + tag.length));
}

async function stardewHelp(t, name = "TestPlayer") {
  const line = await t.server.cmd(`uitest stardew help ${name}`, /uitest stardew help day=/);
  const tag = "uitest stardew help ";
  return parseKv(line.slice(line.indexOf(tag) + tag.length));
}

async function setHearts(t, n, name = "TestPlayer") {
  await t.server.cmd(`uitest stardew hearts ${n} ${name}`, /uitest stardew hearts player=/);
}

async function resetStardew(t, name = "TestPlayer") {
  await t.server.cmd(`uitest stardew reset ${name}`, /uitest stardew reset player=/);
}

async function waitCoins(t, name, expected, timeout = 8000) {
  const t0 = Date.now();
  let last = null;
  while (Date.now() - t0 < timeout) {
    const w = await t.worker.player(name);
    last = w ? w.coins : null;
    if (w && w.coins === expected) return w;
    await sleep(250);
  }
  throw new Error(`${name} 金币没到 ${expected}，最近：${last}`);
}

async function give(t, item, n) {
  await t.server.cmd(`minecraft:give TestPlayer minecraft:${item} ${n}`);
  await sleep(300);
}

async function openVia(t, p, cmd, titleRe) {
  p.closeWindow();
  await sleep(300);
  p.cmd(cmd);
  return await p.waitWindow(titleRe);
}

async function openDebug(t, p, page, titleRe, bundleId) {
  p.closeWindow();
  await sleep(300);
  await t.server.cmd(`uitest stardew open ${page}${bundleId ? " " + bundleId : ""} TestPlayer`, /uitest stardew open /);
  return await p.waitWindow(titleRe);
}

export default {
  title: "村公所：收集包、出货箱、每日求助与好感",
  timeout: 300000,
  async run(t) {
    const p = await t.bot("TestPlayer");
    await resetPlayer(t, "TestPlayer");
    await setLevel(t, p, 0);
    await resetStardew(t);
    await t.worker.admin("coins", "TestPlayer", 0, "set");
    await waitCoins(t, "TestPlayer", 0);

    t.step("入口：/cun、中文别名 /村公所、主菜单「村公所」都能打开主页");
    await openVia(t, p, "cun", /^村公所$/);
    const home = p.slots();
    for (const want of ["收集包", "出货箱", "每日求助", "返回主菜单"])
      t.check(!!p.findSlot(new RegExp(`^${want}$`)), `村公所有「${want}」`);
    t.eq(p.findSlot(/^收集包$/).item, "chest", "收集包图标是箱子");
    t.eq(p.findSlot(/^出货箱$/).item, "chest", "出货箱图标是箱子");
    t.eq(p.findSlot(/^每日求助$/).item, "paper", "每日求助图标是纸");
    t.eq(p.findSlot(/^返回主菜单$/).item, "arrow", "返回主菜单图标是箭头");
    const heartHome = home.find((s) => /^村长的好感：/.test(s.name));
    t.check(!!heartHome && heartHome.item === "red_tulip" && heartHome.name === "村长的好感：0 / 10（陌生）",
      `主页显示村长的好感 0 / 10 陌生（${heartHome && heartHome.name}）`);
    t.check(/已完成 0\/5 包/.test(p.findSlot(/^收集包$/).lore),
      `主页收集包写已完成 0/5 包（${p.findSlot(/^收集包$/).lore}）`);
    t.check(/今日已收购 0 \/ 10 金币/.test(p.findSlot(/^出货箱$/).lore),
      `主页出货箱写今日已收购 0 / 10 金币（${p.findSlot(/^出货箱$/).lore}）`);
    t.check(home.filter((s) => s.item === "gray_stained_glass_pane").length >= 20, "主页其余位置用灰色玻璃板补底");
    await p.click(/^返回主菜单$/);
    await p.waitWindow(/^菜单$/);
    const menuHall = p.findSlot(/^村公所$/);
    t.check(!!menuHall && menuHall.item === "lectern", `主菜单有「村公所」按钮（讲台图标，实际 ${menuHall && menuHall.item}）`);
    await p.click(/^村公所$/);
    await p.waitWindow(/^村公所$/);
    await openVia(t, p, "村公所", /^村公所$/);

    t.step("收集包列表：5 个包都在、初始 0/5");
    await p.click(/^收集包$/);
    await p.waitWindow(/^收集包$/);
    const list = p.slots();
    for (const [slot, name, item] of [
      [11, "农夫包", "wheat"], [12, "渔夫包", "cod"], [13, "矿工包", "iron_pickaxe"],
      [14, "采集包", "apple"], [15, "厨师包", "cake"],
    ]) {
      const s = list.find((x) => x.slot === slot);
      t.check(!!s && s.name === name && s.item === item, `收集包槽 ${slot} 是「${name}」（${item}，实际 ${s && s.name}/${s && s.item}）`);
    }
    const progress = p.findSlot(/^收集包进度$/);
    t.check(!!progress && /已完成 0\/5 包/.test(progress.lore), `收集包页显示已完成 0/5 包（${progress && progress.lore}）`);
    const farmerList = p.findSlot(/^农夫包$/);
    t.check(/已完成 0\/4 项/.test(farmerList.lore) && /奖励 20 金币/.test(farmerList.lore)
      && /小麦 ×16/.test(farmerList.lore) && /南瓜 ×8/.test(farmerList.lore),
      `农夫包列表说明有进度、奖励和 4 项材料（${farmerList.lore}）`);
    t.eq(p.findSlot(/^返回主页$/).item, "arrow", "收集包页有返回主页箭头");

    t.step("农夫包详情：4 项需求、缺材料提示且不扣东西");
    await p.click(/^农夫包$/);
    await p.waitWindow(/^收集包 · 农夫包$/);
    const detail = p.slots();
    for (const [slot, name, item, need] of [
      [10, "小麦 ×16", "wheat", 16], [11, "胡萝卜 ×16", "carrot", 16],
      [12, "马铃薯 ×16", "potato", 16], [13, "南瓜 ×8", "pumpkin", 8],
    ]) {
      const s = detail.find((x) => x.slot === slot);
      t.check(!!s && s.name === name && s.item === item, `农夫包槽 ${slot} 是「${name}」（实际 ${s && s.name}/${s && s.item}）`);
      const short = name.replace(/ ×\d+$/, "");
      t.check(new RegExp(`材料：${short} ×${need}`).test(s.lore) && /背包里有 0 个/.test(s.lore) && /点击提交/.test(s.lore),
        `${name} lore 写材料、背包数量和点击提交（${s.lore}）`);
    }
    let m = p.mark();
    await p.click(/^小麦 ×16$/);
    await p.waitMsg(/材料不够：需要 小麦 ×16（背包有 0 个，还差 16 个）/, 5000, m);
    let items = await inv(t);
    t.eq(items.length, 0, "材料不够时背包没有任何变化");

    t.step("农夫包：给够材料后逐项提交，扣对数量、进度递增，完成得 20 金币和好感 +1");
    await give(t, "wheat", 16);
    await give(t, "carrot", 16);
    await give(t, "potato", 16);
    await give(t, "pumpkin", 8);
    await openDebug(t, p, "bundle", /^收集包 · 农夫包$/, "farmer");
    t.check(/背包里有 16 个/.test(p.slots().find((x) => x.slot === 10).lore), "给材料后详情页刷新背包数量");
    const reqs = [["小麦", 16, "WHEAT"], ["胡萝卜", 16, "CARROT"], ["马铃薯", 16, "POTATO"], ["南瓜", 8, "PUMPKIN"]];
    for (let i = 0; i < reqs.length - 1; i++) {
      const [name, need, mat] = reqs[i];
      const mark = p.mark();
      await p.click(new RegExp(`^${name} ×${need}$`));
      await p.waitMsg(new RegExp(`已提交：${name} ×${need}（农夫包 ${i + 1}/4）`), 5000, mark);
      items = await inv(t);
      t.eq(countMat(items, mat), 0, `提交「${name}」后背包里扣掉 ${need} 个`);
      await p.waitWindow(/^收集包 · 农夫包$/);
      t.check(/已完成/.test(p.slots().find((x) => x.slot === 10 + i).lore),
        `已提交的「${name}」显示已完成（${p.slots().find((x) => x.slot === 10 + i).lore}）`);
    }
    let lastMark = p.mark();
    await p.click(/^南瓜 ×8$/);
    await p.waitMsg(/已提交：南瓜 ×8（农夫包 4\/4）/, 5000, lastMark);
    await p.waitMsg(/收集包「农夫包」完成了！奖励 20 金币，好感 \+1/, 5000, lastMark);
    items = await inv(t);
    for (const mat of ["WHEAT", "CARROT", "POTATO", "PUMPKIN"]) t.eq(countMat(items, mat), 0, `完成农夫包后背包里 ${mat} 扣完`);
    await sleep(300);
    let info = await stardewInfo(t);
    t.eq(Number(info.hearts), 1, "完成农夫包好感变成 1");
    t.eq(Number(info.bundles), 1, "完成 1 个收集包");
    t.eq(info.bundleIds, "farmer", "完成的是农夫包");
    for (const key of ["farmer:wheat", "farmer:carrot", "farmer:potato", "farmer:pumpkin"])
      t.check(info.done.split(",").includes(key), `done 记录里有 ${key}（${info.done}）`);
    await waitCoins(t, "TestPlayer", 20);

    await openDebug(t, p, "bundles", /^收集包$/);
    const doneProgress = p.findSlot(/^收集包进度$/);
    t.check(/已完成 1\/5 包/.test(doneProgress.lore), `重开列表显示已完成 1/5 包（${doneProgress.lore}）`);
    const doneFarmer = p.findSlot(/^农夫包$/);
    t.check(/已完成/.test(doneFarmer.lore) && !/已完成 \d\/4 项/.test(doneFarmer.lore),
      `重开列表农夫包显示已完成（${doneFarmer.lore}）`);
    await p.click(/^农夫包$/);
    await p.waitWindow(/^收集包 · 农夫包$/);
    const doneSlots = p.slots().filter((s) => s.slot >= 10 && s.slot <= 13);
    t.check(doneSlots.length === 4 && doneSlots.every((s) => /已完成/.test(s.lore)), "农夫包 4 项都显示已完成");
    const beforeDone = await inv(t);
    m = p.mark();
    await p.click(/^小麦 ×16$/);
    await p.waitMsg(/这个收集包已经完成了/, 5000, m);
    t.eq((await inv(t)).length, beforeDone.length, "已完成包再点需求不扣东西");

    t.step("出货箱：20 项收购价目表、中文名、左键单卖与每日 10 金币上限");
    await openVia(t, p, "cun", /^村公所$/);
    await p.click(/^出货箱$/);
    await p.waitWindow(/^出货箱$/);
    const ship = p.slots();
    const shipSum = ship.find((s) => s.slot === 4);
    t.check(!!shipSum && shipSum.name === "今日收购"
      && /今日已收购 0 \/ 10 金币/.test(shipSum.lore) && /每天 0 点刷新/.test(shipSum.lore),
      `出货箱槽 4 是今日收购 0 / 10 金币并写每天 0 点刷新（${shipSum && shipSum.lore}）`);
    const sellRows = [
      [10, "小麦", "wheat", 16, 1], [11, "胡萝卜", "carrot", 16, 1], [12, "马铃薯", "potato", 16, 1],
      [13, "甜菜根", "beetroot", 16, 1], [14, "南瓜", "pumpkin", 8, 1], [15, "西瓜", "melon_slice", 8, 1],
      [16, "苹果", "apple", 8, 1], [19, "甜浆果", "sweet_berries", 16, 1], [20, "鸡蛋", "egg", 8, 1],
      [21, "鳕鱼", "cod", 4, 1], [22, "鲑鱼", "salmon", 4, 1], [23, "热带鱼", "tropical_fish", 2, 1],
      [24, "河豚", "pufferfish", 2, 1], [25, "面包", "bread", 4, 1], [28, "曲奇", "cookie", 8, 1],
      [29, "烤马铃薯", "baked_potato", 4, 1], [30, "南瓜派", "pumpkin_pie", 2, 2], [31, "蛋糕", "cake", 1, 2],
      [32, "金胡萝卜", "golden_carrot", 1, 2], [33, "红蘑菇", "red_mushroom", 4, 1],
    ];
    for (const [slot, name, item, unit, price] of sellRows) {
      const s = ship.find((x) => x.slot === slot);
      t.check(!!s && s.name === name && s.item === item && !/[A-Za-z]/.test(s.name),
        `出货箱槽 ${slot} 是「${name}」（${item}，实际 ${s && s.name}/${s && s.item}）`);
      t.check(new RegExp(`收购价：每 ${unit} 个 ${price} 金币`).test(s.lore), `「${name}」写收购价每 ${unit} 个 ${price} 金币（${s.lore}）`);
    }
    const wheat0 = ship.find((x) => x.slot === 10);
    t.check(/背包里有 0 个，可卖 0 份/.test(wheat0.lore) && /左键卖 1 份，Shift 点击卖出能卖的全部/.test(wheat0.lore),
      `小麦条目写背包数量与点击说明（${wheat0.lore}）`);
    t.eq(p.findSlot(/^返回$/).slot, 49, "出货箱返回按钮在槽 49");

    await give(t, "wheat", 32);
    await openDebug(t, p, "ship", /^出货箱$/);
    const wheat32 = p.findSlot(/^小麦$/);
    t.check(/背包里有 32 个，可卖 2 份/.test(wheat32.lore), `给 32 小麦后写背包 32 个、可卖 2 份（${wheat32.lore}）`);
    let mark = p.mark();
    await p.click(/^小麦$/);
    await p.waitMsg(/卖出 16 个小麦，获得 1 金币（今日 1\/10）/, 5000, mark);
    items = await inv(t);
    t.eq(countMat(items, "WHEAT"), 16, "左键卖 1 份小麦扣 16 个（32 → 16）");
    await p.waitWindow(/^出货箱$/);
    mark = p.mark();
    await p.click(/^小麦$/);
    await p.waitMsg(/卖出 16 个小麦，获得 1 金币（今日 2\/10）/, 5000, mark);
    items = await inv(t);
    t.eq(countMat(items, "WHEAT"), 0, "再卖 1 份小麦扣完（16 → 0）");
    info = await stardewInfo(t);
    t.eq(Number(info.soldToday), 2, "卖出 2 金币后 soldToday=2");
    await p.waitWindow(/^出货箱$/);
    mark = p.mark();
    await p.click(/^小麦$/);
    await p.waitMsg(/背包里的小麦不够（需要 16 个，有 0 个）/, 5000, mark);

    await give(t, "pumpkin_pie", 10); // 4 次各卖 2 个（8 个）后剩 2 个，第 5 次被上限拦住
    await openDebug(t, p, "ship", /^出货箱$/);
    for (let i = 0; i < 4; i++) {
      if (i > 0) await p.waitWindow(/^出货箱$/);
      mark = p.mark();
      await p.click(/^南瓜派$/);
      await p.waitMsg(new RegExp(`卖出 2 个南瓜派，获得 2 金币（今日 ${(i + 2) * 2}/10）`), 5000, mark);
    }
    await p.waitWindow(/^出货箱$/);
    const fullSum = p.findSlot(/^今日收购$/);
    t.check(/今日已收购 10 \/ 10 金币/.test(fullSum.lore), `今日收购显示 10 / 10 金币（${fullSum.lore}）`);
    t.check(/今日额度已满，明天 0 点再来/.test(p.findSlot(/^南瓜派$/).lore),
      `额度满后条目 lore 加今日额度已满提示（${p.findSlot(/^南瓜派$/).lore}）`);
    mark = p.mark();
    await p.click(/^南瓜派$/);
    await p.waitMsg(/今天出货箱已经收满了（10\/10 金币），明天 0 点再来/, 5000, mark);
    items = await inv(t);
    t.eq(countMat(items, "PUMPKIN_PIE"), 2, "额度满后再点不扣剩下的 2 个南瓜派");
    info = await stardewInfo(t);
    t.eq(Number(info.soldToday), 10, "soldToday=10");
    await waitCoins(t, "TestPlayer", 30);

    t.step("每日求助：当天需求、缺材料提示、9 心提交后好感满 10 领 50 金币和金苹果");
    const help = await stardewHelp(t);
    t.check(/^\d+$/.test(help.day || ""), `uitest stardew help 给出日期 day=${help.day}`);
    t.check(["WHEAT", "CARROT", "APPLE", "SWEET_BERRIES", "BAKED_POTATO", "BREAD", "COD", "COOKIE"].includes(help.item),
      `每日求助物品在 8 项池里（${help.item}）`);
    const helpCount = Number(help.count), helpCoins = Number(help.coins);
    t.check((helpCount === 4 || helpCount === 8) && (helpCoins === 2 || helpCoins === 3),
      `每日求助数量 ${helpCount}、奖励 ${helpCoins} 金币符合表`);
    t.eq(help.done, "false", "今天还没帮过村长");
    await setHearts(t, 9);
    info = await stardewInfo(t);
    t.eq(Number(info.hearts), 9, "uitest stardew hearts 9 生效");
    t.eq(info.heart10, "false", "设置 <10 时 heart10 重置 false");
    await openDebug(t, p, "help", /^每日求助$/);
    const helpSlots = p.slots();
    const helpHeart = helpSlots.find((s) => /^村长的好感：/.test(s.name));
    t.check(!!helpHeart && helpHeart.name === "村长的好感：9 / 10（挚友）", `求助页显示好感 9 / 10 挚友（${helpHeart && helpHeart.name}）`);
    const helpItem = helpSlots.find((s) => s.slot === 13);
    t.check(!!helpItem && helpItem.item === help.item.toLowerCase() && new RegExp(`×${helpCount}$`).test(helpItem.name),
      `求助物品槽 13 是 ${help.item} ×${helpCount}（实际 ${helpItem && helpItem.name}/${helpItem && helpItem.item}）`);
    t.check(/村长今天想要这个/.test(helpItem.lore) && /背包里有 0 个/.test(helpItem.lore)
      && new RegExp(`点击提交（好感 \\+1，金币 \\+${helpCoins}）`).test(helpItem.lore),
      `求助页 lore 写村长想要、背包 0 个和提交奖励（${helpItem.lore}）`);
    mark = p.mark();
    await p.click(13);
    await p.waitMsg(new RegExp(`材料不够：需要 .+ ×${helpCount}（背包有 0 个，还差 ${helpCount} 个）`), 5000, mark);

    await give(t, help.item.toLowerCase(), helpCount);
    await openDebug(t, p, "help", /^每日求助$/);
    mark = p.mark();
    await p.click(13);
    await p.waitMsg(new RegExp(`帮助了村长：提交 .+ ×${helpCount}，好感 \\+1，奖励 ${helpCoins} 金币`), 5000, mark);
    await p.waitMsg(/村长的好感满了（10 颗心）！收到回礼：50 金币和一个金苹果/, 5000, mark);
    items = await inv(t);
    t.eq(countMat(items, help.item), 0, `提交当天物品后背包里 ${help.item} 扣完`);
    t.check(countMat(items, "GOLDEN_APPLE") >= 1, "10 心回礼收到金苹果");
    const finalCoins = 30 + 50 + helpCoins;
    await waitCoins(t, "TestPlayer", finalCoins);
    await p.waitWindow(/^每日求助$/);
    const doneHelpItem = p.slots().find((s) => s.slot === 13);
    t.check(/今天已经帮过村长了，明天 0 点刷新/.test(doneHelpItem.lore),
      `帮过之后求助页写今天已帮过（${doneHelpItem.lore}）`);
    const helpDoneInfo = await stardewHelp(t);
    t.eq(helpDoneInfo.done, "true", "uitest stardew help 显示 done=true");
    info = await stardewInfo(t);
    t.eq(info.helpDone, "true", "info helpDone=true");
    t.eq(Number(info.hearts), 10, "info hearts=10");
    t.eq(info.heart10, "true", "info heart10=true");
    t.eq(Number(info.soldToday), 10, "info soldToday=10");
    t.eq(Number(info.bundles), 1, "info bundles=1");
    mark = p.mark();
    await p.click(13);
    await p.waitMsg(/今天已经帮过村长了，明天 0 点再来/, 5000, mark);
    items = await inv(t);
    t.check(countMat(items, "GOLDEN_APPLE") >= 1, "已帮过再点不扣金苹果");

    t.step("出货箱 Shift 点击：一次卖完能卖的全部，最多不超过今日额度");
    await resetStardew(t);
    await t.server.cmd("clear TestPlayer");
    await sleep(300);
    await give(t, "wheat", 48);
    await openDebug(t, p, "ship", /^出货箱$/);
    mark = p.mark();
    await p.click(/^小麦$/, { mode: 1 });
    await p.waitMsg(/卖出 48 个小麦，获得 3 金币（今日 3\/10）/, 5000, mark);
    items = await inv(t);
    t.eq(countMat(items, "WHEAT"), 0, "Shift 卖 3 份扣完 48 个小麦");
    await give(t, "wheat", 160);
    await openDebug(t, p, "ship", /^出货箱$/);
    mark = p.mark();
    await p.click(/^小麦$/, { mode: 1 });
    await p.waitMsg(/卖出 112 个小麦，获得 7 金币（今日 10\/10）/, 5000, mark);
    items = await inv(t);
    t.eq(countMat(items, "WHEAT"), 48, "剩余额度只够 7 份时 Shift 留下 48 个小麦");
    info = await stardewInfo(t);
    t.eq(Number(info.soldToday), 10, "Shift 卖完后 soldToday=10");
    await waitCoins(t, "TestPlayer", finalCoins + 10);
  },
};
