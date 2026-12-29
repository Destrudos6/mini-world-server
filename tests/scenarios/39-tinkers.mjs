// 匠造台（仿匠魂的简化工具锻造）：/menu 和 /zao 入口、做部件、材料图鉴、组装镐/剑/斧/锹、
// 属性公式（耐久、挖掘速度、攻击、攻速、倍率、加固只算一次、防火）、缺材料/缺部件提示、返回/取消。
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

async function waitInv(t, pred, what, timeout = 8000) {
  const t0 = Date.now();
  let items = [];
  while (Date.now() - t0 < timeout) {
    items = await inv(t);
    if (pred(items)) return items;
    await sleep(200);
  }
  throw new Error(`等 ${timeout / 1000} 秒没等到背包 ${what}。当前：${items.map((i) => `${i.name}×${i.count}`).join("、") || "空"}`);
}

function countMat(items, mat) {
  return items.filter((i) => i.mat === mat).reduce((n, i) => n + i.count, 0);
}

function countNamed(items, re) {
  return items.filter((i) => re.test(i.name)).reduce((n, i) => n + i.count, 0);
}

function findItem(items, re) {
  return items.find((i) => re.test(i.name));
}

async function hand(t, name = "TestPlayer") {
  const line = await t.server.cmd(`uitest tinkers hand ${name}`, /uitest tinkers hand/);
  const s = line.replace(/^.*uitest tinkers hand\s*/, "").trim();
  const o = { raw: s };
  for (const kv of s.split(/\s+/)) {
    const i = kv.indexOf("=");
    if (i > 0) o[kv.slice(0, i)] = kv.slice(i + 1);
  }
  return o;
}

function near(actual, want, eps = 1e-6) {
  return Math.abs(Number(actual) - want) <= eps;
}

async function openZao(p) {
  p.closeWindow();
  await sleep(300); // 等服务器先处理关闭包：紧跟着发命令时，关闭包会晚到并关掉新开的界面
  p.cmd("zao");
  await p.waitWindow(/^匠造台$/);
}

async function openParts(t, p) {
  await openZao(p);
  await p.click(/^做部件$/);
  await p.waitWindow(/^匠造 · 做部件$/);
}

async function craft(t, p, nameRe, msgRe) {
  const m = p.mark();
  await p.click(nameRe);
  await p.waitMsg(msgRe, 5000, m);
  await p.waitWindow(/^匠造 · 做部件$/);
  await sleep(150);
}

async function openAssemble(t, p) {
  await openZao(p);
  await p.click(/^组装工具$/);
  await p.waitWindow(/^匠造 · 组装工具$/);
}

async function assemble(t, p, names) {
  // names: [工具名, 头名, 柄名, 绑定结名]
  await openAssemble(t, p);
  await p.click(new RegExp(`^${names[0]}$`));
  await p.waitWindow(/^匠造 · 选/);
  await p.click(new RegExp(`^${names[1]}$`));
  await p.waitWindow(/^匠造 · 选.+的手柄$/);
  await p.click(new RegExp(`^${names[2]}$`));
  await p.waitWindow(/^匠造 · 选.+的绑定结$/);
  await p.click(new RegExp(`^${names[3]}$`));
  return await p.waitWindow(/^匠造 · 确认组装$/);
}

export default {
  title: "匠造台：做部件、组装工具、属性公式、加固与防火",
  timeout: 240000,
  async run(t) {
    const p = await t.bot("TestPlayer");
    await resetPlayer(t, "TestPlayer");
    await setLevel(t, p, 0);

    t.step("入口：主菜单「匠造台」、/zao 和中文别名都能打开");
    p.cmd("menu");
    await p.waitWindow(/^菜单$/);
    t.check(!!p.findSlot(/^匠造台$/), "主菜单里有「匠造台」");
    await p.click(/^匠造台$/);
    await p.waitWindow(/^匠造台$/);
    const home = p.slots();
    for (const want of ["做部件", "组装工具", "材料图鉴", "返回主菜单"])
      t.check(!!p.findSlot(new RegExp(`^${want}$`)), `匠造台有「${want}」`);
    t.eq(p.findSlot(/^做部件$/).item, "smithing_table", "做部件图标是锻造台");
    t.eq(p.findSlot(/^组装工具$/).item, "crafting_table", "组装工具图标是工作台");
    t.eq(p.findSlot(/^材料图鉴$/).item, "book", "材料图鉴图标是书");
    t.check(home.filter((s) => s.item === "gray_stained_glass_pane").length >= 20, "界面其余位置用灰色玻璃板补底");
    await p.click(/^返回主菜单$/);
    await p.waitWindow(/^菜单$/);
    p.closeWindow();
    await sleep(300);
    p.cmd("zao");
    await p.waitWindow(/^匠造台$/);
    p.closeWindow();
    await sleep(300);
    p.cmd("匠造");
    await p.waitWindow(/^匠造台$/);

    t.step("材料图鉴：7 种材料数值、倍率和特性");
    await p.click(/^材料图鉴$/);
    await p.waitWindow(/^匠造 · 材料图鉴$/);
    const bookNames = p.slots().map((s) => s.name);
    for (const m of ["木头", "石头", "铜", "铁", "金", "钻石", "下界合金"])
      t.check(bookNames.includes(m), `材料图鉴有「${m}」`);
    const ironBook = p.findSlot(/^铁$/);
    t.check(ironBook.item === "iron_ingot", `铁图鉴图标是铁锭（实际 ${ironBook.item}）`);
    for (const [re, what] of [
      [/材料物品：铁锭/, "材料物品"], [/耐久 125 · 挖掘速度 3\.0/, "耐久/挖掘速度"],
      [/攻击 3\.0 · 采集等级 3/, "攻击/采集等级"], [/倍率：耐久 ×1\.0 · 速度 ×1\.0 · 攻击 ×1\.0/, "倍率"],
      [/特性：加固 I/, "特性 加固 I"],
    ]) t.check(re.test(ironBook.lore), `铁图鉴写了${what}（${ironBook.lore}）`);
    const goldBook = p.findSlot(/^金$/);
    t.check(/耐久 ×0\.5 · 速度 ×1\.45 · 攻击 ×1\.0/.test(goldBook.lore), `金图鉴写了倍率 0.5/1.45/1.0（${goldBook.lore}）`);
    const netherBook = p.findSlot(/^下界合金$/);
    t.check(/特性：防火/.test(netherBook.lore), `下界合金图鉴写了防火（${netherBook.lore}）`);
    const woodBook = p.findSlot(/^木头$/);
    t.check(/任意木板/.test(woodBook.lore), `木头图鉴写了任意木板（${woodBook.lore}）`);
    await p.click(/^返回匠造台$/);
    await p.waitWindow(/^匠造台$/);

    t.step("做部件：6 行 × 7 种材料，材料不够时不扣东西并提示还差多少");
    await p.click(/^做部件$/);
    await p.waitWindow(/^匠造 · 做部件$/);
    const partNames = p.slots().map((s) => s.name);
    for (const n of ["镐头", "剑刃", "斧头", "锹头", "手柄", "绑定结"])
      t.check(partNames.includes(n), `做部件页有行标签「${n}」`);
    const cells = p.slots().filter((s) => s.item === "phantom_membrane");
    t.eq(cells.length, 42, "做部件页有 6×7 = 42 个部件图标");
    let ironHead = p.findSlot(/^铁镐头$/);
    t.check(ironHead && ironHead.item === "phantom_membrane", "铁镐头是幻翼膜底座");
    for (const [re, what] of [
      [/^用于：镐 \/ 耐久/, "用途：镐"], [/耐久 125 · 挖掘速度 3\.0/, "材料属性"],
      [/攻击 3\.0 · 采集等级 3/, "攻击/采集等级"], [/特性：加固 I/, "特性"],
      [/材料：铁锭 ×3（背包有 0）/, "材料需求"], [/材料不够：需要 铁锭 ×3（还差 3）/, "还差 3"],
    ]) t.check(re.test(ironHead.lore), `铁镐头说明有${what}（${ironHead.lore}）`);
    const woodHandle = p.findSlot(/^木手柄$/);
    t.check(/用于：镐、剑、斧、锹/.test(woodHandle.lore), `木手柄写明用于镐、剑、斧、锹（${woodHandle.lore}）`);
    let m = p.mark();
    await p.click(/^铁镐头$/);
    await p.waitMsg(/材料不够：需要 铁锭 ×3（还差 3）/, 5000, m);
    let items = await inv(t);
    t.eq(countNamed(items, /^铁镐头$/), 0, "材料不够时没有做出部件");
    m = p.mark();
    await p.click(/^石镐头$/);
    await p.waitMsg(/材料不够：需要 圆石 ×3（还差 3）/, 5000, m);

    t.step("给材料后做部件：扣对材料（木板按 tag、石头按集合）并得到带 PDC 的部件");
    for (const [cmd] of [
      ["minecraft:give TestPlayer minecraft:iron_ingot 12"],
      ["minecraft:give TestPlayer minecraft:birch_planks 6"],
      ["minecraft:give TestPlayer minecraft:gold_ingot 2"],
      ["minecraft:give TestPlayer minecraft:netherite_ingot 1"],
      ["minecraft:give TestPlayer minecraft:cobblestone 1"],
    ]) await t.server.cmd(cmd);
    await sleep(500);
    await openParts(t, p);
    ironHead = p.findSlot(/^铁镐头$/);
    t.check(/材料：铁锭 ×3（背包有 12）/.test(ironHead.lore) && /点击制作/.test(ironHead.lore),
      `有材料后铁镐头写「背包有 12」「点击制作」（${ironHead.lore}）`);

    await craft(t, p, /^铁镐头$/, /已做出 铁镐头/);
    items = await inv(t);
    t.eq(countMat(items, "IRON_INGOT"), 9, "做铁镐头扣 3 个铁锭（12 → 9）");
    t.eq(countNamed(items, /^铁镐头$/), 1, "背包里得到 1 个铁镐头");
    const partInv = findItem(items, /^铁镐头$/);
    t.check(partInv.mat === "PHANTOM_MEMBRANE", "铁镐头底座是幻翼膜");
    for (const [re, what] of [[/用于：镐/, "用途"], [/耐久 125 · 挖掘速度 3\.0/, "属性"], [/特性：加固 I/, "特性"]])
      t.check(re.test(partInv.lore), `背包里铁镐头 lore 有${what}（${partInv.lore}）`);
    await p.hold(/^铁镐头$/);
    let h = await hand(t);
    t.eq(h.raw, "part=pickaxe_head mat=iron", "uitest hand 读出部件 PDC");

    await craft(t, p, /^木手柄$/, /已做出 木手柄/);
    items = await inv(t);
    t.eq(countMat(items, "BIRCH_PLANKS"), 5, "做木手柄扣 1 个桦木木板（任意木板都算，6 → 5）");
    await craft(t, p, /^铁绑定结$/, /已做出 铁绑定结/);
    await craft(t, p, /^金剑刃$/, /已做出 金剑刃/);
    await craft(t, p, /^木手柄$/, /已做出 木手柄/);
    await craft(t, p, /^铁绑定结$/, /已做出 铁绑定结/);
    await craft(t, p, /^石锹头$/, /已做出 石锹头/);
    items = await inv(t);
    t.eq(countMat(items, "IRON_INGOT"), 7, "做两个铁绑定结再扣 2 个铁锭（9 → 7）");
    t.eq(countMat(items, "BIRCH_PLANKS"), 4, "做两个木手柄共扣 2 个木板（6 → 4）");
    t.eq(countMat(items, "GOLD_INGOT"), 0, "做金剑刃扣 2 个金锭");
    t.eq(countMat(items, "COBBLESTONE"), 0, "做石锹头扣 1 个圆石");
    t.eq(countNamed(items, /^木手柄$/), 2, "背包里有 2 个木手柄");
    t.eq(countNamed(items, /^铁绑定结$/), 2, "背包里有 2 个铁绑定结");

    t.step("组装铁镐：选头/柄/绑定结流程、无部件点不动、返回/取消/重新选");
    await openAssemble(t, p);
    const toolSlots = p.slots().filter((s) => ["镐", "剑", "斧", "锹"].includes(s.name));
    t.eq(toolSlots.length, 4, "组装工具页有 4 个工具按钮");
    t.check(/需要 3 件部件/.test(toolSlots[0].lore), `工具按钮说明需要三件部件（${toolSlots[0].lore}）`);
    t.eq(p.findSlot(/^镐$/).item, "iron_pickaxe", "镐按钮用铁头木柄图标（铁镐底座）");
    await p.click(/^镐$/);
    await p.waitWindow(/^匠造 · 选镐头$/);
    const noHead = p.findSlot(/^木镐头$/);
    t.check(/背包里没有/.test(noHead.lore) && /先去「做部件」做一个/.test(noHead.lore),
      `没部件的材料写「背包里没有，先去做部件」（${noHead.lore}）`);
    const headWindow = p.bot.currentWindow;
    m = p.mark();
    await p.click(/^木镐头$/);
    await p.waitMsg(/背包里没有 木镐头/, 4000, m);
    t.check(p.bot.currentWindow === headWindow, "点了没部件的材料不前进（还是同一个选镐头窗口）");
    const realHead = p.findSlot(/^铁镐头$/);
    t.check(/背包里有 1 个/.test(realHead.lore), `有的部件写「背包里有 1 个」（${realHead.lore}）`);
    await p.click(/^铁镐头$/);
    await p.waitWindow(/^匠造 · 选镐的手柄$/);
    t.check(/背包里有 2 个/.test(p.findSlot(/^木手柄$/).lore), "选柄页写木手柄有 2 个");
    await p.click(/^返回$/);
    await p.waitWindow(/^匠造 · 选镐头$/);
    await p.click(/^铁镐头$/);
    await p.waitWindow(/^匠造 · 选镐的手柄$/);
    await p.click(/^木手柄$/);
    await p.waitWindow(/^匠造 · 选镐的绑定结$/);
    t.check(/背包里有 2 个/.test(p.findSlot(/^铁绑定结$/).lore), "选绑定结页写铁绑定结有 2 个");
    await p.click(/^返回$/);
    await p.waitWindow(/^匠造 · 选镐的手柄$/);
    await p.click(/^木手柄$/);
    await p.waitWindow(/^匠造 · 选镐的绑定结$/);
    await p.click(/^铁绑定结$/);
    await p.waitWindow(/^匠造 · 确认组装$/);
    const preview = p.findSlot(/^铁镐$/);
    for (const [re, what] of [
      [/部件：铁镐头 · 木手柄 · 铁绑定结/, "部件组合"], [/耐久 252 · 挖掘速度 5\.0/, "耐久 252 / 挖掘速度 5.0"],
      [/攻击伤害 4\.1 · 攻击速度 1\.2/, "攻击伤害 4.1 / 攻击速度 1.2"], [/强化：加固 I/, "强化：加固 I（铁头+铁绑定结只算一次）"],
    ]) t.check(re.test(preview.lore), `确认页预览有${what}（${preview.lore}）`);
    t.check(!/强化：防火/.test(preview.lore), "铁镐没有防火强化");
    const beforeCancel = await inv(t);
    await p.click(/^取消$/);
    await sleep(500);
    t.check(!p.bot.currentWindow, "点取消后界面关闭");
    const afterCancel = await inv(t);
    t.eq(countNamed(afterCancel, /^铁镐头$/), countNamed(beforeCancel, /^铁镐头$/), "取消不吞部件（铁镐头还在）");
    t.eq(countNamed(afterCancel, /^木手柄$/), countNamed(beforeCancel, /^木手柄$/), "取消不吞部件（木手柄还在）");
    t.eq(countNamed(afterCancel, /^铁绑定结$/), countNamed(beforeCancel, /^铁绑定结$/), "取消不吞部件（铁绑定结还在）");

    await assemble(t, p, ["镐", "铁镐头", "木手柄", "铁绑定结"]);
    await p.click(/^重新选$/);
    await p.waitWindow(/^匠造 · 组装工具$/);
    await assemble(t, p, ["镐", "铁镐头", "木手柄", "铁绑定结"]);
    m = p.mark();
    await p.click(/^确认组装$/);
    await p.waitMsg(/已组装：铁镐（铁镐头 · 木手柄 · 铁绑定结）/, 5000, m);
    await p.waitWindow(/^匠造台$/);
    items = await inv(t);
    t.eq(countNamed(items, /^铁镐头$/), 0, "组装后铁镐头被消耗");
    t.eq(countNamed(items, /^木手柄$/), 1, "组装后木手柄剩 1 个");
    t.eq(countNamed(items, /^铁绑定结$/), 1, "组装后铁绑定结剩 1 个");
    const ironPick = findItem(items, /^铁镐$/);
    t.check(!!ironPick && ironPick.mat === "IRON_PICKAXE", `背包里有铁镐（铁镐底座，实际 ${ironPick && ironPick.mat}）`);
    t.check(/部件：铁镐头 · 木手柄 · 铁绑定结/.test(ironPick.lore) && /耐久 252 · 挖掘速度 5\.0/.test(ironPick.lore)
      && /攻击伤害 4\.1 · 攻击速度 1\.2/.test(ironPick.lore) && /强化：加固 I/.test(ironPick.lore),
      `铁镐物品 lore 正确（${ironPick.lore}）`);
    await p.hold(/^铁镐$/);
    h = await hand(t);
    t.check(h.tool === "pickaxe" && h.head === "iron" && h.handle === "wood" && h.binding === "iron",
      `铁镐 PDC 材料正确（${h.raw}）`);
    t.eq(Number(h.durability), 252, "铁镐耐久 252（202 × 1.25 加固）");
    t.check(near(h.attack, 4.125, 1e-3) && near(h.speed, 1.2, 1e-3) && near(h.dig, 5.0, 1e-3),
      `铁镐攻击/攻速/挖掘速度 4.125/1.2/5.0（${h.raw}）`);
    t.eq(Number(h.reinforced), 1, "铁头和铁绑定结同是铁，加固只算 I 一次");
    t.eq(h.fireproof, "false", "铁镐不防火");

    t.step("金剑：金剑刃 + 木手柄 + 铁绑定结（耐久倍率 0.5、攻击 5.5、攻速 1.6）");
    await assemble(t, p, ["剑", "金剑刃", "木手柄", "铁绑定结"]);
    const swordPreview = p.findSlot(/^金剑$/);
    t.check(/部件：金剑刃 · 木手柄 · 铁绑定结/.test(swordPreview.lore)
      && /耐久 121/.test(swordPreview.lore) && /攻击伤害 5\.5 · 攻击速度 1\.6/.test(swordPreview.lore),
      `确认页金剑预览正确（${swordPreview.lore}）`);
    m = p.mark();
    await p.click(/^确认组装$/);
    await p.waitMsg(/已组装：金剑（金剑刃 · 木手柄 · 铁绑定结）/, 5000, m);
    await p.waitWindow(/^匠造台$/);
    items = await inv(t);
    t.eq(countNamed(items, /^金剑刃$/), 0, "组装后金剑刃被消耗");
    t.eq(countNamed(items, /^木手柄$/), 0, "组装后木手柄用完了");
    t.eq(countNamed(items, /^铁绑定结$/), 0, "组装后铁绑定结用完了");
    const goldSword = findItem(items, /^金剑$/);
    t.check(!!goldSword && goldSword.mat === "GOLDEN_SWORD", `背包里有金剑（金剑底座，实际 ${goldSword && goldSword.mat}）`);
    await p.hold(/^金剑$/);
    h = await hand(t);
    t.check(h.tool === "sword" && h.head === "gold" && h.handle === "wood" && h.binding === "iron",
      `金剑 PDC 材料正确（${h.raw}）`);
    t.eq(Number(h.durability), 121, "金剑耐久 121（97 × 1.25，金耐久倍率 0.5 生效）");
    t.check(near(h.attack, 5.5, 1e-3) && near(h.speed, 1.6, 1e-3) && near(h.dig, 0, 1e-6),
      `金剑攻击/攻速 5.5/1.6，剑不挖矿（${h.raw}）`);
    t.eq(Number(h.reinforced), 1, "金剑加固 I");
    t.eq(h.fireproof, "false", "金剑不防火");

    t.step("部件用完后选头页都点不动；返回可用");
    await p.click(/^组装工具$/);
    await p.waitWindow(/^匠造 · 组装工具$/);
    await p.click(/^剑$/);
    await p.waitWindow(/^匠造 · 选剑刃$/);
    const noBlade = p.findSlot(/^金剑刃$/);
    t.check(/背包里没有/.test(noBlade.lore), `用完的金剑刃写背包里没有（${noBlade.lore}）`);
    const bladeWindow = p.bot.currentWindow;
    m = p.mark();
    await p.click(/^金剑刃$/);
    await p.waitMsg(/背包里没有 金剑刃/, 4000, m);
    t.check(p.bot.currentWindow === bladeWindow, "没部件点不动（还是同一个选剑刃窗口）");
    await p.click(/^返回$/);
    await p.waitWindow(/^匠造 · 组装工具$/);
    await p.click(/^返回匠造台$/);
    await p.waitWindow(/^匠造台$/);

    t.step("下界合金绑定结与剩余部件：做完最后 3 件，扣完木板和下界合金锭");
    await openParts(t, p);
    await craft(t, p, /^木镐头$/, /已做出 木镐头/);
    await craft(t, p, /^木手柄$/, /已做出 木手柄/);
    await craft(t, p, /^下界合金绑定结$/, /已做出 下界合金绑定结/);
    items = await inv(t);
    t.eq(countMat(items, "BIRCH_PLANKS"), 0, "做木镐头和木手柄用完木板");
    t.eq(countMat(items, "NETHERITE_INGOT"), 0, "做下界合金绑定结扣下界合金锭");
    const netherBinding = findItem(items, /^下界合金绑定结$/);
    t.check(!!netherBinding && netherBinding.mat === "PHANTOM_MEMBRANE" && /特性：防火/.test(netherBinding.lore),
      `下界合金绑定结是幻翼膜底座并写特性防火（${netherBinding && netherBinding.lore}）`);

    // 下面用 uitest tinkers givetool / hand 直接核对工具公式。机器人客户端是 26.1 协议，
    // 解析不了防火工具新增的 damage_resistant 组件（26.3 真客户端正常），所以防火工具只在服务端核对。
    t.step("斧、锹的工具倍率与攻速（uitest tinkers givetool 生成后读 lore 和 hand）");
    await t.server.cmd("clear TestPlayer");
    await p.bot.setQuickBarSlot(0);
    await t.server.cmd("uitest tinkers givetool axe iron wood iron TestPlayer");
    await sleep(400);
    items = await inv(t);
    const ironAxe = findItem(items, /^铁斧$/);
    t.check(!!ironAxe && ironAxe.mat === "IRON_AXE", `背包里有铁斧（铁斧底座，实际 ${ironAxe && ironAxe.mat}）`);
    t.check(/部件：铁斧头 · 木手柄 · 铁绑定结/.test(ironAxe.lore) && /耐久 252 · 挖掘速度 5\.0/.test(ironAxe.lore)
      && /攻击伤害 6\.9 · 攻击速度 0\.9/.test(ironAxe.lore) && /强化：加固 I/.test(ironAxe.lore),
      `铁斧 lore 正确（${ironAxe.lore}）`);
    h = await hand(t);
    t.check(h.tool === "axe" && h.head === "iron" && h.handle === "wood" && h.binding === "iron",
      `铁斧 PDC 材料正确（${h.raw}）`);
    t.eq(Number(h.durability), 252, "铁斧耐久 252（和铁镐同公式）");
    t.check(near(h.attack, 6.875, 1e-3) && near(h.speed, 0.9, 1e-3) && near(h.dig, 5.0, 1e-3),
      `铁斧攻击 6.875（×1.25 工具倍率）/攻速 0.9/挖掘速度 5.0（${h.raw}）`);
    t.eq(Number(h.reinforced), 1, "铁斧加固 I 只算一次");
    t.eq(h.fireproof, "false", "铁斧不防火");

    await t.server.cmd("clear TestPlayer");
    await sleep(300);
    await t.server.cmd("uitest tinkers givetool shovel copper diamond wood TestPlayer");
    await sleep(400);
    items = await inv(t);
    const copperShovel = findItem(items, /^铜锹$/);
    t.check(!!copperShovel && copperShovel.mat === "COPPER_SHOVEL", `背包里有铜锹（铜锹底座，实际 ${copperShovel && copperShovel.mat}）`);
    t.check(/部件：铜锹头 · 钻石手柄 · 木绑定结/.test(copperShovel.lore) && /耐久 500 · 挖掘速度 5\.0/.test(copperShovel.lore)
      && /攻击伤害 3\.9 · 攻击速度 1\.0/.test(copperShovel.lore) && !/加固|防火/.test(copperShovel.lore),
      `铜锹 lore 正确（${copperShovel.lore}）`);
    h = await hand(t);
    t.check(h.tool === "shovel" && h.head === "copper" && h.handle === "diamond" && h.binding === "wood",
      `铜锹 PDC 材料正确（${h.raw}）`);
    t.eq(Number(h.durability), 500, "铜锹耐久 500");
    t.check(near(h.attack, 3.9375, 1e-3) && near(h.speed, 1.0, 1e-3) && near(h.dig, 5.0, 1e-3),
      `铜锹攻击 3.9375（×0.75 工具倍率）/攻速 1.0/挖掘速度 5.0（${h.raw}）`);
    t.eq(Number(h.reinforced), 0, "铜锹没有加固");
    t.eq(h.fireproof, "false", "铜锹不防火");

    t.step("防火：木镐头 + 木手柄 + 下界合金绑定结（服务端核对 lore 与 hand）");
    await t.server.cmd("clear TestPlayer");
    await sleep(300);
    await p.bot.setQuickBarSlot(0);
    await t.server.cmd("uitest tinkers givetool pickaxe wood wood netherite TestPlayer");
    await sleep(400);
    items = await inv(t);
    const woodPick = findItem(items, /^木镐$/);
    t.check(!!woodPick && woodPick.mat === "WOODEN_PICKAXE", `背包里有木镐（木镐底座，实际 ${woodPick && woodPick.mat}）`);
    t.check(/部件：木镐头 · 木手柄 · 下界合金绑定结/.test(woodPick.lore) && /耐久 552 · 挖掘速度 3\.8/.test(woodPick.lore)
      && /强化：防火/.test(woodPick.lore) && !/加固/.test(woodPick.lore),
      `木镐 lore 正确且有防火（${woodPick.lore}）`);
    h = await hand(t);
    t.check(h.tool === "pickaxe" && h.head === "wood" && h.handle === "wood" && h.binding === "netherite",
      `木镐 PDC 材料正确（${h.raw}）`);
    t.eq(Number(h.durability), 552, "木镐耐久 552（30 + 15 + 507.5，无加固）");
    t.check(near(h.attack, 3.75, 1e-3) && near(h.speed, 1.2, 1e-3) && near(h.dig, 3.75, 1e-3),
      `木镐攻击/攻速/挖掘速度 3.75/1.2/3.75（${h.raw}）`);
    t.eq(Number(h.reinforced), 0, "木镐没有加固");
    t.eq(h.fireproof, "true", "下界合金部件让木镐防火");
  },
};
