// 菜单补全（Dialog 菜单与旧客户端回退的箱子菜单共用数据/逻辑）：多个家（新建、回家、改名、删除）、
// 多块领地（列表、信任/取消信任、爆炸开关、放弃脚下/全部）、在线玩家页（tpa/tpahere/私聊/信任）、
// 主菜单里的领地/家/玩家/消息设置入口。机器人走 ViaVersion 旧协议，实际点的是箱子回退界面。
import { resetPlayer, setLevel, arena, tp } from "./_lib.mjs";

async function openMenu(p) {
  p.cmd("menu");
  await p.waitWindow(/^菜单$/);
}

async function openHomes(p) {
  await openMenu(p);
  await p.click(/^回家 \/ 我的家$/);
  return p.waitWindow(/^我的家$/);
}

async function openClaims(p) {
  await openMenu(p);
  await p.click(/^我的领地$/);
  return p.waitWindow(/^我的领地$/);
}

async function waitNear(p, x, z, ms = 12000) {
  const t0 = Date.now();
  while (Date.now() - t0 < ms) {
    if (Math.abs(p.pos.x - x) < 3 && Math.abs(p.pos.z - z) < 3) return;
    await new Promise((r) => setTimeout(r, 250));
  }
  throw new Error(`${p.name} 没传送到 (${x}, ${z})，现在在 (${p.pos.x.toFixed(1)}, ${p.pos.z.toFixed(1)})`);
}

async function clearHomes(p) {
  await openHomes(p);
  for (let i = 0; i < 10; i++) {
    const del = p.findSlot(/^删除：/);
    if (!del) break;
    await p.click(del.slot);
    await p.waitWindow(/^删除家/);
    await p.click(/^确定$/);
    await p.waitWindow(/^我的家$/);
  }
  const left = p.findSlot(/^删除：/);
  if (left) throw new Error("清理旧的家失败");
}

async function clearClaims(p) {
  await openClaims(p);
  for (let i = 0; i < 5; i++) {
    const all = p.findSlot(/^放弃全部领地（\d+ 块）$/);
    if (!all) break;
    await p.click(all.slot);
    await p.waitWindow(/^放弃你所有的/);
    await p.click(/^确定$/);
    await p.waitWindow(/^我的领地$/);
  }
  const left = p.findSlot(/^放弃全部领地（\d+ 块）$/);
  if (left) throw new Error("清理旧的领地失败");
}

export default {
  title: "菜单补全：多个家、多块领地、在线玩家",
  timeout: 300000,
  async run(t) {
    const p = await t.bot("TestPlayer");
    const h = await t.bot("Hachimew");
    await resetPlayer(t, "TestPlayer");
    await resetPlayer(t, "Hachimew");
    await setLevel(t, p, 4); // 解锁 home3（最多 3 个家）、essentials.back 等

    // 场地：两块隔开的平地放领地
    const X1 = 200, Z1 = 200, X2 = 330, Z2 = 200, Y = 64;
    await arena(t, X1, Y, Z1, 10);
    await arena(t, X2, Y, Z2, 10);

    t.step("主菜单入口：我的家、我的领地、在线玩家、消息与设置都在");
    p.cmd("menu");
    await p.waitWindow(/^菜单$/);
    const mainNames = p.slots().map((x) => `${x.name} ${x.lore}`).join("\n");
    for (const want of ["回家 / 我的家", "我的领地", "在线玩家", "消息与设置", "设为家"])
      t.check(mainNames.includes(want), `主菜单有「${want}」`);
    p.closeWindow();

    // ---------- 家 ----------
    t.step("家：清理旧家，新建两个家（home 和 home2）");
    await clearHomes(p);
    await tp(t, p, X1 + 0.5, Y, Z1 + 0.5);
    await openHomes(p);
    t.check(!p.findSlot(/^回家：/), "清理后没有旧的家");
    await p.click(/^在脚下新建家：home$/);
    await p.waitWindow(/^把脚下设成新家「home」？$/);
    await p.click(/^确定$/);
    await p.waitWindow(/^我的家$/);
    t.check(p.findSlot(/^回家：home$/), "建好第一个家 home");
    t.check(p.findSlot(/^在脚下新建家：home2$/), "下一个空位是 home2");

    p.closeWindow();
    await tp(t, p, X1 + 4.5, Y, Z1 + 0.5);
    await openHomes(p);
    await p.click(/^在脚下新建家：home2$/);
    await p.waitWindow(/^把脚下设成新家「home2」？$/);
    await p.click(/^确定$/);
    await p.waitWindow(/^我的家$/);
    const h1 = p.findSlot(/^回家：home$/);
    const h2 = p.findSlot(/^回家：home2$/);
    t.check(h1 && h2, "两个家都在列表里");
    t.check(/200, 64, 200/.test(h1.lore), `home 位置是第一个点（${h1.lore}）`);
    t.check(/204, 64, 200/.test(h2.lore), `home2 位置是第二个点（${h2.lore}）`);
    t.check(p.findSlot(/^我的家 2\/3$/), "列表显示已设 2/3 个家");

    t.step("家：点 home 回家");
    await p.click(/^回家：home$/);
    await waitNear(p, X1 + 0.5, Z1 + 0.5);
    t.check(!p.bot.currentWindow, "回家后界面关闭");

    t.step("家：等传送冷却过后点 home2 回家（第二个家也能用）");
    t.note("传送冷却 20 秒（Lv.4 没有冷却减免）");
    await t.sleep(21000);
    await openHomes(p);
    await p.click(/^回家：home2$/);
    await waitNear(p, X1 + 4.5, Z1 + 0.5);

    t.step("家：把 home 改成脚下位置，再取消一次删除、确认删除 home2");
    await tp(t, p, X1 + 2.5, Y, Z1 + 0.5);
    await openHomes(p);
    await p.click(/^改成脚下：home$/);
    await p.waitWindow(/^把家「home」改到脚下/);
    await p.click(/^确定$/);
    await p.waitWindow(/^我的家$/);
    t.check(/202, 64, 200/.test(p.findSlot(/^回家：home$/).lore), "home 的新位置已更新");

    await p.click(/^删除：home2$/);
    await p.waitWindow(/^删除家「home2」？$/);
    await p.click(/^取消$/);
    await p.waitWindow(/^我的家$/);
    t.check(p.findSlot(/^回家：home2$/), "取消删除后 home2 还在");
    await p.click(/^删除：home2$/);
    await p.waitWindow(/^删除家「home2」？$/);
    await p.click(/^确定$/);
    await p.waitWindow(/^我的家$/);
    t.check(!p.findSlot(/^回家：home2$/), "确认后 home2 已删除");
    t.check(p.findSlot(/^我的家 1\/3$/), "列表回到 1/3");
    await clearHomes(p);
    p.closeWindow();

    // ---------- 领地 ----------
    t.step("领地：给玩家加领地块，建两块领地");
    await clearClaims(p);
    p.closeWindow();
    await t.server.cmd("adjustbonusclaimblocks TestPlayer 5000");
    await t.server.cmd("minecraft:give TestPlayer minecraft:golden_shovel 1");
    await p.waitItem(/金铲子|Golden Shovel/i);
    await p.hold(/金铲子|Golden Shovel/i);
    await tp(t, p, X1 + 0.5, Y, Z1 + 0.5);
    await p.ask("claim 5", /领地已创建/);
    await tp(t, p, X2 + 0.5, Y, Z2 + 0.5);
    await p.ask("claim 5", /领地已创建/);

    t.step("领地页：显示两块领地和剩余格子");
    await openClaims(p);
    t.check(p.findSlot(/^我的领地（2 块）$/), "标题显示 2 块领地");
    const c1 = p.findSlot(/^1\. 主世界$/), c2 = p.findSlot(/^2\. 主世界$/);
    t.check(c1 && c2, "列表分别列出第 1、2 块");
    t.check(/11×11/.test(c1.lore) && /121 格/.test(c1.lore), `列表显示尺寸和面积（${c1.lore}）`);
    const info = p.findSlot(/^我的领地（2 块）$/);
    t.check(/还能圈 \d+ 格/.test(info.lore), `显示剩余格子（${info.lore}）`);

    t.step("领地页：信任/取消信任在线玩家");
    await tp(t, p, X1 + 0.5, Y, Z1 + 0.5);
    await openClaims(p);
    await p.click(/^信任玩家…$/);
    await p.waitWindow(/^在线玩家$/);
    await p.click(/^Hachimew$/);
    await p.waitWindow(/^玩家 · Hachimew$/);
    t.check(p.findSlot(/^传送到他（tpa）$/), "玩家详情有传送到他");
    t.check(p.findSlot(/^叫他过来（tpahere）$/), "玩家详情有叫他过来");
    t.check(p.findSlot(/^私聊$/), "玩家详情有私聊");
    let m = p.mark();
    await p.click(/^信任（脚下领地）$/);
    await p.waitWindow(/^给 Hachimew 你脚下领地的权限/);
    await p.click(/^确定$/);
    await p.waitMsg(/已授予 Hachimew 权限|Hachimew.*权限/, 8000, m);
    await p.waitWindow(/^玩家 · Hachimew$/);
    m = p.mark();
    await p.click(/^取消信任$/);
    await p.waitWindow(/^取消 Hachimew 对你领地的权限/);
    await p.click(/^确定$/);
    await p.waitMsg(/已撤销 Hachimew.*权限/, 8000, m);
    await p.waitWindow(/^玩家 · Hachimew$/);
    await p.click(/^返回玩家列表$/);
    await p.waitWindow(/^在线玩家$/);
    await p.click(/^返回菜单$/);
    await p.waitWindow(/^菜单$/);

    t.step("领地页：爆炸开关需要二次确认");
    await openClaims(p);
    m = p.mark();
    await p.click(/^爆炸开关$/);
    await p.waitWindow(/^切换脚下领地的爆炸开关？$/);
    await p.click(/^确定$/);
    await p.waitMsg(/防爆|会被爆炸破坏/, 8000, m);
    await p.waitWindow(/^我的领地$/);
    t.check(p.findSlot(/^我的领地（2 块）$/), "切爆炸开关没有动到领地数量");

    t.step("领地：放弃脚下这块");
    m = p.mark();
    await p.click(/^放弃脚下这块$/);
    await p.waitWindow(/^放弃脚下的领地/);
    await p.click(/^确定$/);
    await p.waitMsg(/已放弃/, 8000, m);
    await p.waitWindow(/^我的领地$/);
    t.check(p.findSlot(/^我的领地（1 块）$/), "放弃一块后剩下 1 块");
    t.check(!p.findSlot(/^2\. 主世界$/), "列表只剩一块");

    t.step("领地：放弃全部领地");
    m = p.mark();
    await p.click(/^放弃全部领地（1 块）$/);
    await p.waitWindow(/^放弃你所有的 1 块领地/);
    await p.click(/^确定$/);
    await p.waitMsg(/已放弃全部领地|放弃.*领地/, 8000, m);
    await p.waitWindow(/^我的领地$/);
    t.check(p.findSlot(/^我的领地（0 块）$/), "全部放弃后是 0 块");
    t.check(!p.findSlot(/^放弃全部领地（\d+ 块）$/), "没有全部放弃按钮了");
    p.closeWindow();

    // ---------- 消息与设置 / 传送页 ----------
    t.step("消息与设置页有技能、看信、写信、网页密码");
    await openMenu(p);
    await p.click(/^消息与设置$/);
    await p.waitWindow(/^消息与设置$/);
    for (const n of ["技能等级", "看信", "写信", "网页密码"])
      t.check(p.findSlot(new RegExp(`^${n}$`)), `消息与设置页有「${n}」`);
    await p.click(/^返回菜单$/);
    await p.waitWindow(/^菜单$/);
    p.closeWindow();

    await h.quit();
  },
};
