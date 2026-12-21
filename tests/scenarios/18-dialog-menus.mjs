// 菜单补全（Dialog 菜单与旧客户端回退的箱子菜单共用数据/逻辑）：多个家（新建、回家、改名、删除）、
// 多块领地（列表、改名、信任/取消信任、爆炸开关、放弃脚下/全部）、在线玩家页（tpa/tpahere/私聊/信任）、
// 主菜单里的领地/家/玩家/消息设置入口；以及放箱子不会自动圈地。机器人走 ViaVersion 旧协议，实际点的是箱子回退界面。
import fs from "node:fs";
import vec3 from "vec3";
import { resetPlayer, setLevel, arena, tp } from "./_lib.mjs";

const { Vec3 } = vec3;

async function openMenu(p) {
  p.cmd("menu");
  await p.waitWindow(/^菜单$/);
}

async function openPage(p, buttonRe, titleRe) {
  let lastErr;
  for (let attempt = 0; attempt < 3; attempt++) {
    try {
      await openMenu(p);
      await p.click(buttonRe);
      return await p.waitWindow(titleRe, attempt === 0 ? 5000 : 8000);
    } catch (e) {
      lastErr = e;
      p.closeWindow();
      await new Promise((r) => setTimeout(r, 600));
    }
  }
  throw lastErr;
}

async function openHomes(p) {
  return openPage(p, /^回家 \/ 我的家$/, /^我的家$/);
}

async function openClaims(p) {
  return openPage(p, /^我的领地$/, /^我的领地$/);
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

// GriefPrevention 反刷屏：连续两条聊天间隔 <1.5 秒就累计并警告/禁言，这里发聊天前先等够间隔
async function botSay(t, p, text) {
  await t.sleep(1700);
  p.bot.chat(text);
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
    t.note("测试服传送冷却 5 秒（server-overrides.txt；正式默认 10 秒，Lv.4 没有冷却减免）");
    await t.sleep(5500);
    await openHomes(p);
    await p.click(/^回家：home2$/);
    await waitNear(p, X1 + 4.5, Z1 + 0.5);

    t.step("家：把 home 改成脚下位置，再把 home2 改名");
    await tp(t, p, X1 + 2.5, Y, Z1 + 0.5);
    await openHomes(p);
    await p.click(/^改成脚下：home$/);
    await p.waitWindow(/^把家「home」改到脚下/);
    await p.click(/^确定$/);
    await p.waitWindow(/^我的家$/);
    t.check(/202, 64, 200/.test(p.findSlot(/^回家：home$/).lore), "home 的新位置已更新");

    let m = p.mark();
    await p.click(/^重命名：home2$/);
    await p.waitMsg(/在聊天栏输入家「home2」的新名字/, 8000, m);
    m = p.mark();
    p.bot.chat("mybase");
    await p.waitMsg(/已把家「home2」改名为「mybase」/, 8000, m);
    await p.waitWindow(/^我的家$/);
    const renamedHome = p.findSlot(/^回家：mybase$/);
    t.check(renamedHome, "改名后列表里是 mybase");
    t.check(!p.findSlot(/^回家：home2$/), "旧名字 home2 已不在");
    t.check(/204, 64, 200/.test(renamedHome.lore), `改名后位置不变（${renamedHome.lore}）`);

    t.step("家：中文/连字符名字被拒绝原家还在；大写自动变小写、下划线可用");
    m = p.mark();
    await p.click(/^重命名：home$/);
    await p.waitMsg(/在聊天栏输入家「home」的新名字/, 8000, m);
    m = p.mark();
    await botSay(t, p, "书房");
    await p.waitMsg(/家名只能使用英文、数字和下划线/, 8000, m);
    await p.waitWindow(/^我的家$/);
    t.check(p.findSlot(/^回家：home$/) && !p.findSlot(/^回家：书房$/), "中文名被拒绝，原家 home 还在");

    m = p.mark();
    await p.click(/^重命名：home$/);
    await p.waitMsg(/在聊天栏输入家「home」的新名字/, 8000, m);
    m = p.mark();
    await botSay(t, p, "a-b");
    await p.waitMsg(/家名只能使用英文、数字和下划线/, 8000, m);
    await p.waitWindow(/^我的家$/);
    t.check(p.findSlot(/^回家：home$/) && !p.findSlot(/^回家：a_b$/), "连字符被拒绝，原家仍在、没有被悄悄转成 a_b");

    m = p.mark();
    await p.click(/^重命名：home$/);
    await p.waitMsg(/在聊天栏输入家「home」的新名字/, 8000, m);
    m = p.mark();
    await botSay(t, p, "Home_One");
    await p.waitMsg(/已把家「home」改名为「home_one」/, 8000, m);
    await p.waitWindow(/^我的家$/);
    const upperHome = p.findSlot(/^回家：home_one$/);
    t.check(upperHome, "大写输入自动变小写，下划线可用");
    t.check(!p.findSlot(/^回家：home$/), "旧名字 home 已不在");
    t.check(/202, 64, 200/.test(upperHome.lore), `改名后位置不变（${upperHome.lore}）`);
    m = p.mark();
    await p.click(/^重命名：home_one$/);
    await p.waitMsg(/在聊天栏输入家「home_one」的新名字/, 8000, m);
    m = p.mark();
    await botSay(t, p, "home");
    await p.waitMsg(/已把家「home_one」改名为「home」/, 8000, m);
    await p.waitWindow(/^我的家$/);
    t.check(p.findSlot(/^回家：home$/), "改回 home 供后面的重名/删除测试用");

    t.step("家：重名会被拒绝；取消删除再确认删除 mybase");
    m = p.mark();
    await p.click(/^重命名：home$/);
    await p.waitMsg(/在聊天栏输入家「home」的新名字/, 8000, m);
    m = p.mark();
    await botSay(t, p, "mybase");
    await p.waitMsg(/已经有一个叫「mybase」的家了/, 8000, m);
    await p.waitWindow(/^我的家$/);
    t.check(p.findSlot(/^回家：home$/) && p.findSlot(/^回家：mybase$/), "重名被拒绝，两个家都还在");

    await p.click(/^删除：mybase$/);
    await p.waitWindow(/^删除家「mybase」？$/);
    await p.click(/^取消$/);
    await p.waitWindow(/^我的家$/);
    t.check(p.findSlot(/^回家：mybase$/), "取消删除后 mybase 还在");
    await p.click(/^删除：mybase$/);
    await p.waitWindow(/^删除家「mybase」？$/);
    await p.click(/^确定$/);
    await p.waitWindow(/^我的家$/);
    t.check(!p.findSlot(/^回家：mybase$/), "确认后 mybase 已删除");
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
    await p.ask("claim 10", /领地已创建/);
    await tp(t, p, X2 + 0.5, Y, Z2 + 0.5);
    await p.ask("claim 5", /领地已创建/);

    t.step("领地页：显示两块领地和剩余格子");
    await openClaims(p);
    t.check(p.findSlot(/^我的领地（2 块）$/), "标题显示 2 块领地");
    const c1 = p.findSlot(/^1\. 主世界$/), c2 = p.findSlot(/^2\. 主世界$/);
    t.check(c1 && c2, "列表分别列出第 1、2 块");
    t.check(/21×21/.test(c1.lore) && /441 格/.test(c1.lore), `列表显示尺寸和面积（${c1.lore}）`);
    const info = p.findSlot(/^我的领地（2 块）$/);
    t.check(/还能圈 \d+ 格/.test(info.lore), `显示剩余格子（${info.lore}）`);

    t.step("领地页：点一块领地可以改名，名字存到 claim-names.yml");
    m = p.mark();
    await p.click(/^1\. 主世界$/);
    await p.waitMsg(/在聊天栏输入领地「主世界 \(200, 200\)」的新名字/, 8000, m);
    m = p.mark();
    p.bot.chat("基地");
    await p.waitMsg(/已把这块领地改名为「基地」/, 8000, m);
    await p.waitWindow(/^我的领地$/);
    const namedClaim = p.findSlot(/^1\. 「基地」 主世界$/);
    t.check(namedClaim, "改名后第 1 块显示新名字");
    t.check(/21×21/.test(namedClaim.lore) && /441 格/.test(namedClaim.lore), `改名后尺寸面积不变（${namedClaim.lore}）`);
    t.check(p.findSlot(/^2\. 主世界$/), "第 2 块领地没受影响");
    t.check(fs.readFileSync(t.server.file("plugins/MiniWorld/claim-names.yml"), "utf8").includes("基地"), "名字写进 claim-names.yml");

    t.step("领地页：站在外面时菜单拒绝信任/取消信任（避免误改所有领地）");
    await tp(t, p, X1 + 60.5, Y, Z1 + 60.5);
    await openClaims(p);
    t.check(/脚下不是领地/.test(p.findSlot(/^我的领地（2 块）$/).lore), "外面显示脚下不是领地");
    await p.click(/^信任玩家…$/);
    await p.waitWindow(/^在线玩家$/);
    await p.click(/^Hachimew$/);
    await p.waitWindow(/^玩家 · Hachimew$/);
    t.check(/要先站到自己的领地里/.test(p.findSlot(/^信任（脚下领地）$/).lore), "外面时信任按钮提示先站进领地");
    m = p.mark();
    await p.click(/^信任（脚下领地）$/);
    await p.waitMsg(/先站到自己的领地里面再信任/, 8000, m);
    await p.waitWindow(/^玩家 · Hachimew$/);
    m = p.mark();
    await p.click(/^取消信任$/);
    await p.waitMsg(/先站到自己的领地里面再取消信任/, 8000, m);
    await p.waitWindow(/^玩家 · Hachimew$/);
    p.closeWindow();

    t.step("领地页：在自己的领地里信任/取消信任在线玩家");
    await tp(t, p, X1 + 0.5, Y, Z1 + 0.5);
    await openClaims(p);
    await p.click(/^信任玩家…$/);
    await p.waitWindow(/^在线玩家$/);
    await p.click(/^Hachimew$/);
    await p.waitWindow(/^玩家 · Hachimew$/);
    t.check(p.findSlot(/^传送到他（tpa）$/), "玩家详情有传送到他");
    t.check(p.findSlot(/^叫他过来（tpahere）$/), "玩家详情有叫他过来");
    t.check(p.findSlot(/^私聊$/), "玩家详情有私聊");
    m = p.mark();
    await p.click(/^信任（脚下领地）$/);
    await p.waitWindow(/^给 Hachimew 你脚下领地的权限/);
    await p.click(/^确定$/);
    await p.waitMsg(/已授予 Hachimew 权限|Hachimew.*权限/, 8000, m);
    await p.waitWindow(/^玩家 · Hachimew$/);
    m = p.mark();
    await p.click(/^取消信任$/);
    await p.waitWindow(/^取消 Hachimew 对你脚下领地的权限/);
    await p.click(/^确定$/);
    await p.waitMsg(/已撤销 Hachimew.*权限/, 8000, m);
    await p.waitWindow(/^玩家 · Hachimew$/);
    await p.click(/^返回玩家列表$/);
    await p.waitWindow(/^在线玩家$/);
    await p.click(/^返回菜单$/);
    await p.waitWindow(/^菜单$/);

    t.step("领地：在领地里划一块子领地，列表里标出来");
    await tp(t, p, X1 + 0.5, Y, Z1 + 0.5);
    await p.ask("subdivideclaims", /子领地模式/);
    await p.hold(/金铲子|Golden Shovel/i);
    const subLo = p.bot.blockAt(new Vec3(X1 - 8, Y - 1, Z1 - 8));
    const subHi = p.bot.blockAt(new Vec3(X1 + 1, Y - 1, Z1 + 1));
    await tp(t, p, X1 - 6.5, Y, Z1 - 6.5);
    await p.bot.lookAt(subLo.position.offset(0.5, 0.5, 0.5), true);
    m = p.mark();
    await p.bot.activateBlock(subLo);
    await p.waitMsg(/子领地角已设置/, 8000, m);
    await tp(t, p, X1 - 1.5, Y, Z1 - 1.5);
    await p.bot.lookAt(subHi.position.offset(0.5, 0.5, 0.5), true);
    m = p.mark();
    await p.bot.activateBlock(subHi).catch((e) => t.trace("划分子领地：" + e.message));
    await p.waitMsg(/子领地已创建/, 8000, m);
    p.cmd("basicclaims");
    await t.sleep(400);
    await tp(t, p, X1 + 0.5, Y, Z1 + 0.5);
    await openClaims(p);
    t.check(p.findSlot(/^我的领地（3 块）$/), "列表把子领地也算上（3 块）");
    const subSlot = p.findSlot(/^2\. 主世界（子领地）$/);
    t.check(subSlot, "列表标出第 2 块是子领地");
    t.check(/10×10/.test(subSlot.lore) && /100 格/.test(subSlot.lore), `子领地显示尺寸和面积（${subSlot.lore}）`);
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
    t.check(p.findSlot(/^我的领地（3 块）$/), "切爆炸开关没有动到领地数量");

    t.step("领地：放弃脚下的子领地，父领地还在；再放弃父领地");
    m = p.mark();
    await p.click(/^放弃脚下这块$/);
    await p.waitWindow(/^放弃脚下的领地/);
    await p.click(/^确定$/);
    await p.waitMsg(/已放弃/, 8000, m);
    await p.waitWindow(/^我的领地$/);
    t.check(p.findSlot(/^我的领地（2 块）$/), "放弃子领地后剩下父领地和另一块（2 块）");
    t.check(!p.findSlot(/^2\. 主世界（子领地）$/), "子领地已从列表消失");
    t.check(p.findSlot(/^2\. 主世界$/), "另一块顶层领地在列表里");
    m = p.mark();
    await p.click(/^放弃脚下这块$/);
    await p.waitWindow(/^放弃脚下的领地/);
    await p.click(/^确定$/);
    await p.waitMsg(/已放弃/, 8000, m);
    await p.waitWindow(/^我的领地$/);
    t.check(p.findSlot(/^我的领地（1 块）$/), "再放弃父领地后剩下 1 块");
    t.check(!p.findSlot(/^2\. 主世界$/), "列表只剩一块");
    t.check(!fs.readFileSync(t.server.file("plugins/MiniWorld/claim-names.yml"), "utf8").includes("基地"),
            "放弃改过名的领地后 claim-names.yml 里的名字被清掉");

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

    t.step("领地：没有领地时放箱子，不会被 GriefPrevention 自动圈成领地");
    await tp(t, p, X1 + 3.5, Y, Z1 + 0.5);
    await t.server.cmd("minecraft:give TestPlayer minecraft:chest 1");
    await p.waitItem(/箱子|Chest/i);
    await p.hold(/箱子|Chest/i);
    const ground = p.bot.blockAt(new Vec3(X1 + 5, Y - 1, Z1));
    await p.bot.placeBlock(ground, new Vec3(0, 1, 0));
    await t.sleep(1200);
    const placed = await t.server.cmd(`execute if block ${X1 + 5} ${Y} ${Z1} minecraft:chest`, /Test passed|Test failed/, 5000);
    t.check(/passed/.test(placed), `箱子确实放到了目标位置（${placed}）`);
    await openClaims(p);
    t.check(p.findSlot(/^我的领地（0 块）$/), "放箱子后领地数仍是 0");
    t.check(!p.findSlot(/^1\. 主世界$/), "没有凭空多出领地");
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
