// 建筑魔杖（商店道具 build_wand）：商店「工具功能」100 金币购买；第一次右键选角、第二次右键选对角，
// 用第一次点到的那种方块铺满两个落点确定的面，一次最多 64 块；只替换空气/液体，跳过已有方块，
// 按实际放置数扣背包里同种方块；材质取第一次点到的方块，每个位置走模拟 BlockPlaceEvent（领地检查）。
import vec3 from "vec3";
import { resetPlayer, setLevel, tp, arena } from "./_lib.mjs";
import { itemName, itemLore } from "../harness/bot.mjs";

const { Vec3 } = vec3;
const X = 300, Y = 130, Z = 300; // 远离其他剧本的测试场地（arena 清空 Y..Y+10，地板在 Y-1）
const UP = new Vec3(0, 1, 0);
const NORTH = new Vec3(0, 0, -1);

function countItem(p, item) {
  return p.inventory().filter((i) => i.item === item).reduce((n, i) => n + i.count, 0);
}

function wandCount(p) {
  return p.inventory().filter((i) => /建筑魔杖/.test(i.name)).reduce((n, i) => n + i.count, 0);
}

async function waitCount(t, p, item, want, timeout = 8000) {
  const t0 = Date.now();
  let n = countItem(p, item);
  while (n !== want && Date.now() - t0 < timeout) {
    await t.sleep(200);
    n = countItem(p, item);
  }
  return n;
}

async function isBlock(t, x, y, z, block) {
  const line = await t.server.cmd(`minecraft:execute if block ${x} ${y} ${z} minecraft:${block}`, /Test passed|Test failed/, 5000);
  return /passed/.test(line);
}

/** 把长方体里的 block 换成空气，返回替换了几块（用来数一片区域里有多少这种方块） */
async function replaceCount(t, x1, y1, z1, x2, y2, z2, block = "stone_bricks") {
  const line = await t.server.cmd(
    `minecraft:fill ${x1} ${y1} ${z1} ${x2} ${y2} ${z2} minecraft:air replace minecraft:${block}`,
    /Successfully filled \d+ block\(s\)|No blocks were filled/, 8000);
  if (/No blocks were filled/.test(line)) return 0;
  return Number(line.match(/Successfully filled (\d+) block\(s\)/)[1]);
}

/** 清掉石砖后给 n 个石砖，等机器人背包数量对上 */
async function setBricks(t, p, n) {
  await t.server.cmd("minecraft:clear TestPlayer stone_bricks");
  await waitCount(t, p, "stone_bricks", 0, 3000);
  if (n > 0) {
    await t.server.cmd(`minecraft:give TestPlayer minecraft:stone_bricks ${n}`);
    const got = await waitCount(t, p, "stone_bricks", n);
    t.eq(got, n, `背包里准备了 ${n} 个石砖`);
  }
}

/** 等机器人客户端看到 (x,y,z) 是指定方块（服务器改方块后客户端要收包/加载区块） */
async function waitBlock(t, p, x, y, z, name, timeout = 6000) {
  await p.bot.waitForChunksToLoad().catch(() => {});
  const t0 = Date.now();
  let b = null;
  while (Date.now() - t0 < timeout) {
    b = p.bot.blockAt(new Vec3(x, y, z));
    if (b && b.name === name) return b;
    await t.sleep(100);
  }
  throw new Error(`机器人客户端看不到 (${x},${y},${z}) 是 ${name}（看到 ${b && b.name}）`);
}

/** 拿建筑魔杖右键 (x,y,z) 的指定面（默认顶面）；返回操作前的消息位置，方便 waitMsg */
async function clickBlock(t, p, x, y, z, { face = UP, block = "stone_bricks" } = {}) {
  const b = await waitBlock(t, p, x, y, z, block);
  await p.hold(/建筑魔杖/);
  const m = p.mark();
  await p.bot.activateBlock(b, face);
  return m;
}

/**
 * 待选已清空时再点这个石砖角：应重新提示「已选第一个角」，而不是继续和旧角配对；
 * 再点同一位置报「两个角不能是同一个位置」并清掉待选（不影响后续步骤）。
 */
async function verifyClearedAndReset(t, p, x, y, z) {
  let m = await clickBlock(t, p, x, y, z);
  await p.waitMsg(/已选第一个角，再右键另一个角/, 8000, m);
  m = await clickBlock(t, p, x, y, z);
  await p.waitMsg(/两个角不能是同一个位置/, 8000, m);
}

/** 在箱子商店里翻分类组，找到并切到某个分类 */
async function openCategory(t, p, cat) {
  for (let i = 0; i < 5; i++) {
    const tab = p.slots().find((s) => s.slot < 9 && s.name === cat);
    if (tab) {
      if (tab.lore !== "当前分类") {
        await p.click(tab.slot);
        await p.waitWindow(new RegExp("^商店 · " + cat));
      }
      return;
    }
    const next = p.findSlot(/^下一组分类$/);
    if (!next) break;
    await p.click(next.slot);
    await t.sleep(600);
  }
  throw new Error(`商店里找不到「${cat}」分类（第一排：${p.slots().filter((s) => s.slot < 9).map((s) => s.name).join("、")}）`);
}

// 测试场地里的独立坐标（第一个角方块都在 (x, Y, z) 顶面上）：
// 场地清空 Y..Y+10，地板在 Y-1；各步在自己的位置操作，互不干扰。

export default {
  title: "建筑魔杖：商店购买、两角选面铺最多 64 块、取第一次材质、跳过障碍、扣背包",
  timeout: 480000,
  async run(t) {
    const p = await t.bot("TestPlayer");
    await resetPlayer(t, "TestPlayer");
    await setLevel(t, p, 0);
    await arena(t, X, Y, Z, 26, "stone", 10);

    t.step("商店「工具功能」买建筑魔杖：100 金币、每份 ×1、Lv.0 可买、火焰棒底材图标、说明含「两个斜对角」「一次最多 64 块」");
    await t.worker.admin("coins", "TestPlayer", 1000, "set");
    await t.sleep(6000);
    p.cmd("shop");
    await p.waitWindow(/^商店 · /);
    t.check(!!p.findSlot(/^1000 金币$/), "商店显示余额 1000 金币");
    await openCategory(t, p, "工具功能");
    const slot = p.slots().find((s) => s.slot >= 9 && s.slot < 45 && /建筑魔杖/.test(s.name));
    t.check(!!slot, "「工具功能」分类里找到「建筑魔杖」");
    t.check(slot.item === "blaze_rod", `建筑魔杖底材是原版火焰棒（实际 ${slot.item}）`);
    t.check(/每份 ×1/.test(slot.lore), `建筑魔杖每份 ×1（${slot.lore}）`);
    t.check(/100 金币/.test(slot.lore), `建筑魔杖 100 金币（${slot.lore}）`);
    t.check(/左键：买 1 份/.test(slot.lore), `Lv.0 能买建筑魔杖（${slot.lore}）`);
    let m = p.mark();
    await p.click(slot.slot);
    await p.waitWindow(/^花 100 金币买/);
    await p.click(/^确定$/);
    await p.waitMsg(/已下单 .*花 100 金币/, 8000, m);
    await p.waitMsg(/商城到货/, 15000, m);
    await t.sleep(800);
    const wand = await p.waitItem(/建筑魔杖/);
    t.eq(wand.item, "blaze_rod", "到货的建筑魔杖底材是 blaze_rod");
    t.eq(wandCount(p), 1, "背包里正好 1 根建筑魔杖");
    const raw = p.bot.inventory.items().find((i) => /建筑魔杖/.test(itemName(i)));
    const lore = raw ? itemLore(raw) : "";
    t.check(/两个斜对角/.test(lore), `建筑魔杖说明写着「两个斜对角」（实际：${lore}）`);
    t.check(/一次最多\s*64\s*块/.test(lore), `建筑魔杖说明写着「一次最多 64 块」（实际：${lore}）`);
    t.eq((await t.worker.player("TestPlayer")).coins, 900, "网页金币 1000 - 100 = 900");
    p.closeWindow();

    t.step("第一次点击选角；点同一位置第二次提示「两个角不能是同一个位置」：不放方块、不扣方块；可以重新选");
    const S2 = { x: 280, z: 280 };
    await t.server.cmd(`minecraft:setblock ${S2.x} ${Y} ${S2.z} minecraft:stone_bricks`);
    await setBricks(t, p, 5);
    await tp(t, p, S2.x - 1.5, Y, S2.z + 0.5);
    m = await clickBlock(t, p, S2.x, Y, S2.z);
    await p.waitMsg(/已选第一个角，再右键另一个角/, 8000, m);
    m = await clickBlock(t, p, S2.x, Y, S2.z);
    await p.waitMsg(/两个角不能是同一个位置/, 8000, m);
    await t.sleep(400);
    t.eq(countItem(p, "stone_bricks"), 5, "同一个位置报错不扣背包里的石砖");
    t.check(await isBlock(t, S2.x, Y + 1, S2.z, "air"), "落点上方仍然是空气（没放方块）");
    t.check(await isBlock(t, S2.x, Y, S2.z, "stone_bricks"), "点击的角方块还在");
    // 重新选：再点这个角应重新提示「已选第一个角」（说明报错后待选已清空）；再点同一位置清掉待选
    await verifyClearedAndReset(t, p, S2.x, Y, S2.z);
    t.eq(await waitCount(t, p, "stone_bricks", 5, 3000), 5, "重新选、清掉待选后背包还是 5 块");

    t.step("水平面（地面）两对角：第一次点 stone_bricks、第二次点 stone（材质取第一次点的），4×3 铺 12 块，背包 20→8");
    const S3 = { x: 282, z: 288 };
    await t.server.cmd(`minecraft:setblock ${S3.x} ${Y} ${S3.z} minecraft:stone_bricks`);
    await t.server.cmd(`minecraft:setblock ${S3.x + 3} ${Y} ${S3.z + 2} minecraft:stone`);
    await setBricks(t, p, 20);
    await tp(t, p, S3.x - 1.5, Y, S3.z + 0.5);
    m = await clickBlock(t, p, S3.x, Y, S3.z);
    await p.waitMsg(/已选第一个角，再右键另一个角/, 8000, m);
    await tp(t, p, S3.x + 4.5, Y, S3.z + 2.5);
    m = await clickBlock(t, p, S3.x + 3, Y, S3.z + 2, { block: "stone" });
    await p.waitMsg(/已放置\s*12\s*块/, 8000, m);
    t.eq(await waitCount(t, p, "stone_bricks", 8), 8, "背包里石砖剩 8 个（20 - 12）");
    t.eq(await replaceCount(t, S3.x - 1, Y + 1, S3.z - 1, S3.x + 4, Y + 1, S3.z + 3), 12,
      "水平面（Y+1，含四周 1 格余量）恰好 12 块石砖，区域外没有");
    t.check(await isBlock(t, S3.x, Y, S3.z, "stone_bricks"), "第一次点击的石砖角没被覆盖");
    t.check(await isBlock(t, S3.x + 3, Y, S3.z + 2, "stone"), "第二次点击的石头角没被覆盖（铺的是第一次点的石砖）");

    t.step("竖直面（墙）两对角：支撑墙北侧铺 3×4=12 块石砖，支撑墙不变，背包扣 12");
    const S4 = { x: 282, z: 300 };
    await t.server.cmd(`minecraft:fill ${S4.x} ${Y} ${S4.z} ${S4.x + 2} ${Y + 3} ${S4.z} minecraft:stone`);
    await t.server.cmd(`minecraft:setblock ${S4.x} ${Y} ${S4.z} minecraft:stone_bricks`);
    await setBricks(t, p, 20);
    await tp(t, p, S4.x + 1.5, Y, S4.z - 2.5);
    m = await clickBlock(t, p, S4.x, Y, S4.z, { face: NORTH });
    await p.waitMsg(/已选第一个角，再右键另一个角/, 8000, m);
    m = await clickBlock(t, p, S4.x + 2, Y + 3, S4.z, { face: NORTH, block: "stone" });
    await p.waitMsg(/已放置\s*12\s*块/, 8000, m);
    t.eq(await waitCount(t, p, "stone_bricks", 8), 8, "背包里石砖剩 8 个（20 - 12）");
    t.eq(await replaceCount(t, S4.x - 1, Y - 1, S4.z - 1, S4.x + 3, Y + 4, S4.z - 1), 12,
      "墙北面（z-1，含四周 1 格余量）恰好 12 块石砖");
    t.check(await isBlock(t, S4.x, Y, S4.z, "stone_bricks"), "第一次点击的石砖角还在墙上");
    t.eq(await replaceCount(t, S4.x, Y, S4.z, S4.x + 2, Y + 3, S4.z, "stone"), 11,
      "支撑墙其余 11 块还是石头（没被铺掉或换成石砖）");

    t.step("跳过障碍：3×3 面中间先放石头障碍，背包 10 块 → 实际放 8 块、剩 2，障碍保留、空位补满");
    const S5 = { x: 282, z: 310 };
    await t.server.cmd(`minecraft:setblock ${S5.x} ${Y} ${S5.z} minecraft:stone_bricks`);
    await t.server.cmd(`minecraft:setblock ${S5.x + 2} ${Y} ${S5.z + 2} minecraft:stone`);
    await t.server.cmd(`minecraft:setblock ${S5.x + 1} ${Y + 1} ${S5.z + 1} minecraft:stone`);
    await setBricks(t, p, 10);
    await tp(t, p, S5.x - 1.5, Y, S5.z + 0.5);
    m = await clickBlock(t, p, S5.x, Y, S5.z);
    await p.waitMsg(/已选第一个角，再右键另一个角/, 8000, m);
    await tp(t, p, S5.x + 4.5, Y, S5.z + 2.5);
    m = await clickBlock(t, p, S5.x + 2, Y, S5.z + 2, { block: "stone" });
    await p.waitMsg(/已放置\s*8\s*块/, 8000, m);
    t.eq(await waitCount(t, p, "stone_bricks", 2), 2, "背包里石砖剩 2 个（10 - 8）");
    t.check(await isBlock(t, S5.x + 1, Y + 1, S5.z + 1, "stone"), "中间的石头障碍没有被覆盖");
    t.eq(await replaceCount(t, S5.x - 1, Y + 1, S5.z - 1, S5.x + 3, Y + 1, S5.z + 3), 8,
      "3×3 面（含四周 1 格余量）除障碍外 8 个空位都铺上了石砖");

    t.step("背包不够时铺到用完（补充）：3×3 面只有 5 块石砖 → 按固定顺序（先 X 后 Z）铺 5 块，剩 0");
    const S5B = { x: 282, z: 318 };
    await t.server.cmd(`minecraft:setblock ${S5B.x} ${Y} ${S5B.z} minecraft:stone_bricks`);
    await t.server.cmd(`minecraft:setblock ${S5B.x + 2} ${Y} ${S5B.z + 2} minecraft:stone`);
    await setBricks(t, p, 5);
    await tp(t, p, S5B.x - 1.5, Y, S5B.z + 0.5);
    m = await clickBlock(t, p, S5B.x, Y, S5B.z);
    await p.waitMsg(/已选第一个角，再右键另一个角/, 8000, m);
    await tp(t, p, S5B.x + 4.5, Y, S5B.z + 2.5);
    m = await clickBlock(t, p, S5B.x + 2, Y, S5B.z + 2, { block: "stone" });
    await p.waitMsg(/已放置\s*5\s*块/, 8000, m);
    t.eq(await waitCount(t, p, "stone_bricks", 0), 0, "5 块石砖按实际放置数全部扣完");
    t.check(await isBlock(t, S5B.x, Y + 1, S5B.z, "stone_bricks"), "固定顺序第 1 格（X 最小、Z 最小）铺了石砖");
    t.check(await isBlock(t, S5B.x, Y + 1, S5B.z + 2, "stone_bricks"), "固定顺序第 3 格（同一 X 列 Z 最大）铺了石砖");
    t.check(await isBlock(t, S5B.x + 1, Y + 1, S5B.z + 1, "stone_bricks"), "固定顺序第 5 格（X+1 列第 2 格）铺了石砖");
    t.check(await isBlock(t, S5B.x + 1, Y + 1, S5B.z + 2, "air"), "第 6 格还是空气（没铺到 X+1 列第 3 格）");
    t.check(await isBlock(t, S5B.x + 2, Y + 1, S5B.z, "air"), "下一列（X+2）还是空气");
    t.eq(await replaceCount(t, S5B.x - 1, Y + 1, S5B.z - 1, S5B.x + 3, Y + 1, S5B.z + 3), 5,
      "3×3 面（含余量）总共只铺了 5 块");

    t.step("超过 64 块拒绝：9×8=72 格 → 「这个面有 72 块，最多一次 64 块」，不放、不扣、待选清空");
    const S6 = { x: 296, z: 280 };
    await t.server.cmd(`minecraft:setblock ${S6.x} ${Y} ${S6.z} minecraft:stone_bricks`);
    await t.server.cmd(`minecraft:setblock ${S6.x + 8} ${Y} ${S6.z + 7} minecraft:stone`);
    await setBricks(t, p, 10);
    await tp(t, p, S6.x - 1.5, Y, S6.z + 0.5);
    m = await clickBlock(t, p, S6.x, Y, S6.z);
    await p.waitMsg(/已选第一个角，再右键另一个角/, 8000, m);
    await tp(t, p, S6.x + 9.5, Y, S6.z + 7.5);
    m = await clickBlock(t, p, S6.x + 8, Y, S6.z + 7, { block: "stone" });
    await p.waitMsg(/这个面有\s*72\s*块，最多一次\s*64\s*块/, 8000, m);
    t.eq(await waitCount(t, p, "stone_bricks", 10, 3000), 10, "超过 64 块不扣背包里的石砖");
    t.eq(await replaceCount(t, S6.x - 1, Y + 1, S6.z - 1, S6.x + 9, Y + 1, S6.z + 8), 0, "72 格平面里一块都没放");
    t.check(await isBlock(t, S6.x, Y, S6.z, "stone_bricks"), "第一次点击的石砖角还在");
    t.check(await isBlock(t, S6.x + 8, Y, S6.z + 7, "stone"), "第二次点击的石头角还在");
    // 待选已清空：再点这个角应重新提示「已选第一个角」，而不是继续和上一个角配对
    await tp(t, p, S6.x - 1.5, Y, S6.z + 0.5);
    await verifyClearedAndReset(t, p, S6.x, Y, S6.z);
    t.eq(await waitCount(t, p, "stone_bricks", 10, 3000), 10, "待选清空重选后背包仍是 10 块");

    t.step("64 块上限：8×8=64 格，背包 70 块 → 「已放置 64 块」，背包剩 6，该面 64 块全铺上");
    const S7 = { x: 298, z: 300 };
    await t.server.cmd(`minecraft:setblock ${S7.x} ${Y} ${S7.z} minecraft:stone_bricks`);
    await t.server.cmd(`minecraft:setblock ${S7.x + 7} ${Y} ${S7.z + 7} minecraft:stone`);
    await setBricks(t, p, 70);
    await tp(t, p, S7.x - 1.5, Y, S7.z + 0.5);
    m = await clickBlock(t, p, S7.x, Y, S7.z);
    await p.waitMsg(/已选第一个角，再右键另一个角/, 8000, m);
    await tp(t, p, S7.x + 8.5, Y, S7.z + 7.5);
    m = await clickBlock(t, p, S7.x + 7, Y, S7.z + 7, { block: "stone" });
    await p.waitMsg(/已放置\s*64\s*块/, 8000, m);
    t.eq(await waitCount(t, p, "stone_bricks", 6), 6, "背包里石砖剩 6 个（70 - 64）");
    t.eq(await replaceCount(t, S7.x - 1, Y + 1, S7.z - 1, S7.x + 8, Y + 1, S7.z + 8), 64,
      "8×8 平面（含四周 1 格余量）恰好 64 块石砖");
    t.check(await isBlock(t, S7.x, Y, S7.z, "stone_bricks"), "第一次点击的石砖角还在");
    t.check(await isBlock(t, S7.x + 7, Y, S7.z + 7, "stone"), "第二次点击的石头角还在");

    t.step("三个坐标都不同：提示「两个角要在同一个平面上」，不放、不扣");
    const S8 = { x: 312, z: 280 };
    await t.server.cmd(`minecraft:setblock ${S8.x} ${Y} ${S8.z} minecraft:stone_bricks`);
    await t.server.cmd(`minecraft:setblock ${S8.x + 2} ${Y + 2} ${S8.z + 2} minecraft:stone`);
    await setBricks(t, p, 10);
    await tp(t, p, S8.x - 1.5, Y, S8.z + 0.5);
    m = await clickBlock(t, p, S8.x, Y, S8.z);
    await p.waitMsg(/已选第一个角，再右键另一个角/, 8000, m);
    await tp(t, p, S8.x + 3.5, Y, S8.z + 2.5);
    m = await clickBlock(t, p, S8.x + 2, Y + 2, S8.z + 2, { block: "stone" });
    await p.waitMsg(/两个角要在同一个平面上/, 8000, m);
    t.eq(await waitCount(t, p, "stone_bricks", 10, 3000), 10, "三个坐标都不同时不扣背包里的石砖");
    t.eq(await replaceCount(t, S8.x, Y + 1, S8.z, S8.x + 2, Y + 3, S8.z + 2), 0, "两角围成的 3×3×3 范围里没有放石砖");
    t.check(await isBlock(t, S8.x, Y, S8.z, "stone_bricks"), "第一次点击的石砖角还在");
    t.check(await isBlock(t, S8.x + 2, Y + 2, S8.z + 2, "stone"), "抬高的第二个点击角还在");

    t.step("背包里没有同种方块：第一次点击就提示「背包里没有这种方块」，没放方块、魔杖还在");
    const S9 = { x: 312, z: 290 };
    await t.server.cmd(`minecraft:setblock ${S9.x} ${Y} ${S9.z} minecraft:stone_bricks`);
    await setBricks(t, p, 0);
    await tp(t, p, S9.x - 1.5, Y, S9.z + 0.5);
    m = await clickBlock(t, p, S9.x, Y, S9.z);
    await p.waitMsg(/背包里没有这种方块/, 8000, m);
    await t.sleep(300);
    t.check(await isBlock(t, S9.x, Y + 1, S9.z, "air"), "落点仍然是空气（没放方块）");
    t.eq(countItem(p, "stone_bricks"), 0, "背包里仍然没有石砖");
    t.check(!!p.has(/建筑魔杖/), "建筑魔杖还在背包里");

    t.step("这个面没有能放的位置：3×2 平面预先填满石头，再选两个对角 → 提示且不扣背包");
    const S10 = { x: 312, z: 300 };
    await t.server.cmd(`minecraft:setblock ${S10.x} ${Y} ${S10.z} minecraft:stone_bricks`);
    await t.server.cmd(`minecraft:setblock ${S10.x + 2} ${Y} ${S10.z + 1} minecraft:stone`);
    await t.server.cmd(`minecraft:fill ${S10.x} ${Y + 1} ${S10.z} ${S10.x + 2} ${Y + 1} ${S10.z + 1} minecraft:stone`);
    await setBricks(t, p, 5);
    await tp(t, p, S10.x - 1.5, Y, S10.z + 0.5);
    m = await clickBlock(t, p, S10.x, Y, S10.z);
    await p.waitMsg(/已选第一个角，再右键另一个角/, 8000, m);
    await tp(t, p, S10.x + 3.5, Y, S10.z + 1.5);
    m = await clickBlock(t, p, S10.x + 2, Y, S10.z + 1, { block: "stone" });
    await p.waitMsg(/这个面没有能放的位置/, 8000, m);
    t.eq(await waitCount(t, p, "stone_bricks", 5, 3000), 5, "没有能放的位置时不扣背包里的石砖");
    t.eq(await replaceCount(t, S10.x - 1, Y + 1, S10.z - 1, S10.x + 3, Y + 1, S10.z + 2), 0, "平面上没有多出石砖");
    t.eq(await replaceCount(t, S10.x - 1, Y + 1, S10.z - 1, S10.x + 3, Y + 1, S10.z + 2, "stone"), 6,
      "3×2 平面原有的 6 块石头都还在");
    t.check(await isBlock(t, S10.x, Y, S10.z, "stone_bricks"), "第一次点击的支撑角还是石砖");
    t.check(await isBlock(t, S10.x + 2, Y, S10.z + 1, "stone"), "第二次点击的支撑角还是石头");

    t.step("非法材质（补充）：重力和黑名单方块不能用魔杖铺，不扣方块");
    const S11 = { x: 312, z: 310 };
    await t.server.cmd(`minecraft:setblock ${S11.x} ${Y} ${S11.z} minecraft:sand`);
    await t.server.cmd(`minecraft:setblock ${S11.x + 2} ${Y} ${S11.z} minecraft:bedrock`);
    await t.server.cmd("minecraft:give TestPlayer minecraft:sand 5");
    t.eq(await waitCount(t, p, "sand", 5, 5000), 5, "背包里准备了 5 个沙子");
    await tp(t, p, S11.x + 1.5, Y, S11.z + 0.5);
    m = await clickBlock(t, p, S11.x, Y, S11.z, { block: "sand" });
    await p.waitMsg(/这个方块不能用魔杖铺/, 8000, m);
    m = await clickBlock(t, p, S11.x + 2, Y, S11.z, { block: "bedrock" });
    await p.waitMsg(/这个方块不能用魔杖铺/, 8000, m);
    await t.sleep(300);
    t.eq(countItem(p, "sand"), 5, "非法材质不扣背包里的沙子");
    t.check(await isBlock(t, S11.x, Y + 1, S11.z, "air") && await isBlock(t, S11.x + 2, Y + 1, S11.z, "air"),
      "两个点击角上方都没有放方块");
    t.check(await isBlock(t, S11.x, Y, S11.z, "sand") && await isBlock(t, S11.x + 2, Y, S11.z, "bedrock"),
      "沙子和基岩方块还在（没被替换）");
  },
};
