// MCGUI 网页式菜单的「点击」自动化：真客户端只截图不点（MCGUI 是渲染在地图上的界面，坐标校准很脆），
// 这里用测试服上的控制台命令 /uitest click <玩家> <动作>（tests/uitest 小插件，反射调 JiangHu 的
// WebGui.handle）模拟点按钮，验证点击后的真实逻辑：商店购买链、敏感操作二次确认、管理改数据、
// 月相道具发放、首领召唤。动作名和真实页面里的 data-do 完全一致。
import fs from "node:fs";
import { offlineUuid } from "../harness/util.mjs";
import { resetPlayer, waitWebPlayer, adminOn, adminOff, tp, dimension, isOp } from "./_lib.mjs";

/** 控制台模拟点一下 MCGUI 按钮（动作和页面里的 data-do 一样；cmd: 类动作里的空格写成 +） */
async function click(t, who, act) {
  await t.server.cmd(`uitest click ${who} ${act}`);
  await t.sleep(800); // 给异步动作（网页请求、延迟几 tick 的命令）留时间
}

async function coins(t, name) {
  const p = await t.worker.player(name);
  return p ? p.coins : null;
}

async function waitCoins(t, name, expect, ms = 20000) {
  const t0 = Date.now();
  for (;;) {
    const c = await coins(t, name);
    if (c === expect) return c;
    if (Date.now() - t0 > ms) throw new Error(`${name} 的金币期望 ${expect}，实际 ${c}`);
    await t.sleep(800);
  }
}

const near = (pos, at, d) => Math.abs(pos.x - at.x) < d && Math.abs(pos.z - at.z) < d;

export default {
  title: "MCGUI 菜单点击：商店链、二次确认、管理改数据、道具/首领按钮",
  timeout: 300000,
  async run(t) {
    const p = await t.bot("TestPlayer");
    const h = await t.bot("Hachimew", { acceptPack: true }); // 管理页要真的打开 MCGUI 页面才会生成
    await resetPlayer(t, "TestPlayer");
    await resetPlayer(t, "Hachimew");
    await waitWebPlayer(t, "TestPlayer");
    await t.worker.admin("coins", "TestPlayer", 1000, "set");
    await t.sleep(6000); // 等插件同步（菜单显示、buy 都依赖网页数据）

    // ---------- 商店点击链 ----------
    t.step("商店：选中商品 → 选份数 → 购买（扣网页金币、东西进背包）");
    await click(t, "TestPlayer", "sel:oak_log");
    await click(t, "TestPlayer", "qty:=8");
    await click(t, "TestPlayer", "buy:oak_log:8");
    await waitCoins(t, "TestPlayer", 920); // 10 × 8
    await p.waitItem(/oak_log/, 15000);
    t.check(true, "买 8 份原木成功：扣了 80 金币，货进了背包");

    t.step("再买一次别的商品（选中 → 数量 → 购买）");
    await click(t, "TestPlayer", "sel:cobblestone");
    await click(t, "TestPlayer", "qty:=2");
    await click(t, "TestPlayer", "buy:cobblestone:2");
    await waitCoins(t, "TestPlayer", 910); // 5 × 2
    await p.waitItem(/cobblestone/, 15000);
    t.check(true, "第二次购买也成功（910 金币）");

    // ---------- 敏感操作要点两次 ----------
    // 用「设家/删家」验证 here: 类敏感动作和 confirm| 确认链：第一次点只提示、第二次才执行。
    // 不测「回家」（传送命令有冷却、还要搭平台防摔，太脆），改成直接读 Essentials 的 userdata 文件看 home 在不在。
    const essFile = `plugins/Essentials/userdata/${offlineUuid("TestPlayer")}.yml`;
    const hasHome = () => { try { return /^  home:\s*$/m.test(fs.readFileSync(t.server.file(essFile), "utf8")); } catch { return false; } };

    t.step("设家：第一次点只是确认提示，还没设上");
    await click(t, "TestPlayer", "here:sethome+home");
    await t.sleep(1000);
    t.check(!hasHome(), "第一次点「设家」没有真的执行（Essentials 里还没有 home）");

    t.step("第二次点：真的设上了");
    await click(t, "TestPlayer", "here:sethome+home");
    await t.sleep(1000);
    t.check(hasHome(), "第二次点后 Essentials 里有了 home");

    t.step("删除家：confirm|… 确认链也要点两次");
    await click(t, "TestPlayer", "confirm|dh-home|here:delhome+home"); // 第一次：只提示
    await t.sleep(1000);
    t.check(hasHome(), "第一次点「删除」没有真的删（home 还在）");
    await click(t, "TestPlayer", "confirm|dh-home|here:delhome+home"); // 第二次：真删
    await t.sleep(1000);
    t.check(!hasHome(), "第二次点真的把 home 删了");

    // ---------- 常用按钮 ----------
    t.step("「专注网页」按钮：发网页地址");
    const m = p.mark();
    await click(t, "TestPlayer", "web");
    await p.waitMsg(/专注网页/, 8000, m);
    t.check(true, "点了「开始专注」收到网页地址提示");

    // ---------- 管理页动作 ----------
    t.step("管理员开管理模式，点玩家名进管理页");
    await adminOn(t, h);
    const hdir = "u-" + offlineUuid("Hachimew").slice(0, 8);
    await click(t, "Hachimew", "pick:TestPlayer");
    await t.sleep(800);
    t.check(fs.existsSync(t.server.file(`plugins/MCGUI/pages/jh/${hdir}/player.html`)), "点玩家名后生成了 player.html");

    t.step("改玩家金币：第一次点只是确认提示，第二次才生效");
    const before = await coins(t, "TestPlayer");
    await click(t, "Hachimew", "adm:TestPlayer:coins:100:add");
    await t.sleep(1500);
    t.eq(await coins(t, "TestPlayer"), before, "第一次点「改数据」没有真的执行");
    await click(t, "Hachimew", "adm:TestPlayer:coins:100:add");
    await waitCoins(t, "TestPlayer", before + 100);
    t.check(true, `第二次点改成功了（${before} → ${before + 100}）`);

    t.step("月相道具按钮：moongive 给自己一份");
    await click(t, "Hachimew", "moongive:thunder_arrow");
    // MCGUI 页面开着时机器人看到的背包同步可能滞后，直接从服务端查实体背包 NBT
    const inv = await t.server.cmd("data get entity Hachimew Inventory", /has the following entity data|Found no elements/, 5000).catch((e) => String(e));
    t.check(/雷击箭|minecraft:arrow/.test(inv), `雷击箭进了管理员背包（${inv.slice(0, 240)}）`);

    t.step("暮色首领按钮：twboss 召唤（前方 8 格），招出来就杀掉");
    // 在出生点上方搭一块石头平台，把管理员传上去（避免 spot() 在 spawn 点附近找不到位置）
    await t.server.cmd("minecraft:execute in minecraft:overworld run minecraft:fill 0 100 0 4 100 4 minecraft:stone");
    await t.server.cmd("minecraft:execute in minecraft:overworld run minecraft:tp Hachimew 2 101 2 0 0");
    await t.sleep(2000);
    const hdim = await dimension(t, "Hachimew");
    t.trace(`Hachimew 在 ${hdim} ${JSON.stringify(h.pos.floored())}，OP=${isOp(t, "Hachimew")}`);
    // twboss 是敏感操作，第一次点只提示「再点一次确认」，第二次才真的召唤
    await click(t, "Hachimew", "twboss:naga");
    await click(t, "Hachimew", "twboss:naga");
    let found = "";
    for (let i = 0; i < 8 && !/passed/.test(found); i++) {
      await t.sleep(1000);
      const world = hdim.includes(":") ? hdim : "minecraft:overworld";
      found = await t.server.cmd(
        `execute in ${world} if entity @e[type=minecraft:silverfish,nbt={BukkitValues:{"jianghu:tw_boss":"naga"}},limit=1]`,
        /Test passed|Test failed/, 8000).catch((e) => "查询失败：" + e.message);
      const any = await t.server.cmd(`execute in ${world} if entity @e[type=minecraft:silverfish,limit=1]`, /Test passed|Test failed/, 8000).catch(() => "?");
      t.trace(`第 ${i + 1} 秒：娜迦=${/passed/.test(found) ? "有" : "无"}；世界里任何银鱼=${/passed/.test(any) ? "有" : "无"}`);
    }
    t.check(/passed/.test(found), "点「召唤娜迦」真的招出来了");
    await t.server.cmd(`minecraft:kill @e[type=minecraft:silverfish,nbt={BukkitValues:{"jianghu:tw_boss":"naga"}}]`);

    t.step("收拾：关管理、两人回初始状态");
    await adminOff(t, h);
    await resetPlayer(t, "TestPlayer");
    await resetPlayer(t, "Hachimew");
  },
};
