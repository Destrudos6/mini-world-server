// 菜单补全（Dialog 菜单与旧客户端回退的箱子菜单共用数据/逻辑）：多个家（新建、回家、改名、删除）、
// 多块领地（列表、改名、信任/取消信任、爆炸开关、放弃脚下/全部）、在线玩家页（tpa/tpahere/私聊/信任）、
// 主菜单里的领地/家/玩家/消息设置入口；以及放箱子不会自动圈地。机器人走 ViaVersion 旧协议，实际点的是箱子回退界面。
import fs from "node:fs";
import path from "node:path";
import vec3 from "vec3";
import { offlineUuid, sleep, run } from "../harness/util.mjs";
import { resetPlayer, setLevel, arena, tp } from "./_lib.mjs";

const { Vec3 } = vec3;
const PW = "test-pass-123";

function allJars(root) {
  const out = [];
  for (const e of fs.readdirSync(root, { withFileTypes: true })) {
    const p = path.join(root, e.name);
    if (e.isDirectory()) out.push(...allJars(p));
    else if (e.name.endsWith(".jar")) out.push(p);
  }
  return out;
}

async function webLogin(t, name) {
  const sp = await t.worker.server("/api/server/setpw", { uuid: offlineUuid(name), name, password: PW });
  if (sp.error) throw new Error(`${name} 设置网页密码失败：${sp.error}`);
  const lr = await fetch(t.worker.url + "/api/login", {
    method: "POST", headers: { "content-type": "application/json" }, body: JSON.stringify({ name, password: PW }),
  });
  const cookie = (lr.headers.get("set-cookie") || "").split(";")[0];
  if (!cookie.startsWith("jh=")) throw new Error(`${name} 网页登录失败：${await lr.text()}`);
  return cookie;
}

async function webFocus(t, cookie, body) {
  const r = await fetch(t.worker.url + "/api/focus/start", {
    method: "POST", headers: { "content-type": "application/json", cookie }, body: JSON.stringify(body),
  });
  const j = await r.json();
  if (j.error) throw new Error("开始番茄失败：" + j.error);
}

async function webCancel(t, cookie) {
  const r = await fetch(t.worker.url + "/api/focus/cancel", {
    method: "POST", headers: { "content-type": "application/json", cookie }, body: "{}",
  });
  const j = await r.json();
  if (j.error) throw new Error("取消番茄失败：" + j.error);
}

async function waitMainMenu(p, pred, what, timeout = 15000) {
  const t0 = Date.now();
  let last = "";
  while (Date.now() - t0 < timeout) {
    p.closeWindow();
    await sleep(300);
    await openMenu(p);
    const slots = p.slots();
    last = slots.map((x) => `${x.slot}:${x.name} | ${x.lore}`).join("\n");
    if (pred(slots)) return slots;
    p.closeWindow();
    await sleep(800);
  }
  p.closeWindow();
  throw new Error(`主菜单 ${timeout / 1000} 秒内没有出现 ${what}。当前：\n${last}`);
}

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

    t.step("主菜单入口：我的家、我的领地、在线玩家、消息与设置、新手指南和今日复活都在");
    p.cmd("menu");
    await p.waitWindow(/^菜单$/);
    const mainNames = p.slots().map((x) => `${x.name} ${x.lore}`).join("\n");
    for (const want of ["回家 / 我的家", "我的领地", "在线玩家", "消息与设置", "设为家", "新手指南", "匠造台", "村公所"])
      t.check(mainNames.includes(want), `主菜单有「${want}」`);
    t.check(/今日复活：剩 \d+ 次 · 番茄 \d+ 个/.test(mainNames), `主菜单有今日复活摘要（${mainNames.split("\n").filter((x) => /复活/.test(x)).join("、")}）`);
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
    await sleep(300); // docs/06 第 152 条：close_window 后等一下再发 /menu，避免迟到关闭包把新界面关掉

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

    // ---------- 专注标签与好友专注状态 ----------
    t.step("专注标签与好友状态：好友只看得到专注中，看不到标签；主菜单摘要含自己");
    const hc = await webLogin(t, h.name);
    const pc = await webLogin(t, p.name);
    await webCancel(t, hc);
    await webCancel(t, pc);
    await webFocus(t, hc, { minutes: 25, label: "好友秘密标签" });
    let slots = await waitMainMenu(p, (s) => {
      const head = s.find((x) => x.slot === 4);
      return !!head && /在线 2 人 · 专注中 1 人/.test(head.lore);
    }, "在线 2 人 · 专注中 1 人");
    let head = slots.find((x) => x.slot === 4);
    t.check(/在线 2 人 · 专注中 1 人/.test(head.lore), `TestPlayer 主菜单头像 lore 显示「在线 2 人 · 专注中 1 人」（${head.lore}）`);
    t.check(!slots.some((x) => x.lore.includes("好友秘密标签") || x.name.includes("好友秘密标签")), "主菜单不显示好友的标签");
    await p.click(/^在线玩家$/);
    await p.waitWindow(/^在线玩家$/);
    const hSlot = p.findSlot(new RegExp(`^${h.name}$`));
    t.check(!!hSlot, "在线玩家页里 Hachimew 格子名称仍是玩家名");
    t.check(/专注中 · 剩 \d+ 分钟/.test(hSlot.lore), `Hachimew 格子 lore 显示专注中剩余分钟（${hSlot.lore}）`);
    t.check(!hSlot.lore.includes("好友秘密标签"), "好友格子 lore 不含标签");
    const pageText = p.slots().map((x) => `${x.name} ${x.lore}`).join("\n");
    t.check(!pageText.includes("好友秘密标签"), "在线玩家整页不含好友标签");
    p.closeWindow();

    t.step("专注标签：本人主菜单显示清洗截断后的标签；好友的在线玩家页只看得到专注状态");
    await webFocus(t, pc, { minutes: 25, label: "§c一二三四五六七八九十十一" });
    slots = await waitMainMenu(p, (s) => {
      const clock = s.find((x) => x.slot === 0);
      const headSlot = s.find((x) => x.slot === 4);
      return !!clock && /^专注中 · 一二三四五六七八九… · 还剩 \d+ 分钟$/.test(clock.name)
        && !!headSlot && /在线 2 人 · 专注中 2 人/.test(headSlot.lore);
    }, "本人标签「专注中 · 一二三四五六七八九… · 还剩 N 分钟」和在线 2 人 · 专注中 2 人");
    const clock = slots.find((x) => x.slot === 0);
    t.check(/^专注中 · 一二三四五六七八九… · 还剩 \d+ 分钟$/.test(clock.name), `主菜单时钟显示本人标签（去色码、9 字+…，${clock.name}）`);
    t.check(!clock.name.includes("§") && !clock.name.includes("十"), "本人标签不含 § 或超长部分");
    head = slots.find((x) => x.slot === 4);
    t.check(/在线 2 人 · 专注中 2 人/.test(head.lore), `头像 lore 摘要变为「在线 2 人 · 专注中 2 人」（${head.lore}）`);
    p.closeWindow();

    h.cmd("menu");
    await h.waitWindow(/^菜单$/);
    await h.click(/^在线玩家$/);
    await h.waitWindow(/^在线玩家$/);
    const pSlot = h.findSlot(new RegExp(`^${p.name}$`));
    t.check(!!pSlot, "Hachimew 的在线玩家页里 TestPlayer 格子名称仍是玩家名");
    t.check(/专注中 · 剩 \d+ 分钟/.test(pSlot.lore), `Hachimew 看到 TestPlayer 的专注状态（${pSlot.lore}）`);
    const hPage = h.slots().map((x) => `${x.name} ${x.lore}`).join("\n");
    t.check(!hPage.includes("一二三四五六七八九") && !hPage.includes("§c") && !hPage.includes("好友秘密标签"),
      "Hachimew 的在线玩家页不含任何好友标签");
    h.closeWindow();

    t.step("专注取消后主菜单恢复「开始专注」和「在线 2 人 · 专注中 0 人」");
    await webCancel(t, hc);
    await webCancel(t, pc);
    slots = await waitMainMenu(p, (s) => {
      const clockSlot = s.find((x) => x.slot === 0);
      const headSlot = s.find((x) => x.slot === 4);
      return !!clockSlot && /^开始专注$/.test(clockSlot.name) && !!headSlot && /在线 2 人 · 专注中 0 人/.test(headSlot.lore);
    }, "「开始专注」和「在线 2 人 · 专注中 0 人」");
    t.eq(slots.find((x) => x.slot === 0).name, "开始专注", "双方取消专注后主菜单时钟恢复「开始专注」");
    t.check(/在线 2 人 · 专注中 0 人/.test(slots.find((x) => x.slot === 4).lore), "摘要回到「在线 2 人 · 专注中 0 人」");
    p.closeWindow();

    // ---------- 番茄奖励说明与下一级解锁预告 ----------
    t.step("番茄奖励说明：主菜单和等级奖励页显示连续加成、下一级解锁顺延到 Lv.6");
    const mr = p.mark();
    await t.worker.admin("reset", "TestPlayer", 0);
    await p.waitMsg(/管理员把你的等级调整为/, 15000, mr);
    await setLevel(t, p, 4);
    await openMenu(p);
    const mainSlots = p.slots();
    const mhead = mainSlots.find((x) => x.slot === 4);
    t.check(!!mhead && mhead.lore.includes("连续 0 天"), `重置后主菜单连续天数显示 0 天（${mhead?.lore}）`);
    t.check(!!mhead && mhead.lore.includes("连续加成：金币 ×1.0（再连续 3 天到 ×1.1）"), `主菜单显示当前连续加成和到下一档天数（${mhead?.lore}）`);
    t.check(!!mhead && mhead.lore.includes("还差 6.0 小时升到「闻鸡起舞」"), `主菜单保留紧邻下一级 Lv.5 的还差小时（${mhead?.lore}）`);
    t.check(!!mhead && mhead.lore.includes("下一级解锁：Lv.6 挑灯夜读 · 领地飞行券×1（还差 13.0 小时）"),
      `主菜单下一级解锁跳过空档 Lv.5 指向 Lv.6（${mhead?.lore}）`);
    await p.click(/^等级奖励$/);
    const lvWin = await p.waitWindow(/^等级奖励$/);
    const lvSlots = p.slots(lvWin);
    const lvItems = lvSlots.filter((s) => /^Lv\.\d+/.test(s.name));
    t.check(lvItems.length >= 40, `等级奖励页仍有 ${lvItems.length} 个「Lv.X 名称」条目（物品名没改）`);
    const lv5 = lvSlots.find((s) => /^Lv\.5 /.test(s.name));
    const lv6 = lvSlots.find((s) => /^Lv\.6 /.test(s.name));
    t.check(!!lv5 && !lv5.lore.includes("下一级解锁"), `Lv.5 空档仍列出但不带下一级解锁标记（${lv5?.lore}）`);
    t.check(!!lv6 && lv6.lore.includes("下一级解锁"), `Lv.6 条目 lore 带下一级解锁标记（${lv6?.lore}）`);
    const infoStreak = lvSlots.find((s) => /^连续专注 /.test(s.name));
    t.check(!!infoStreak && infoStreak.name === "连续专注 0 天" && infoStreak.lore.includes("当前金币加成 ×1.0") && infoStreak.lore.includes("再连续 3 天到 ×1.1"),
      `等级页信息物品显示连续专注天数和倍率（${infoStreak?.name} — ${infoStreak?.lore}）`);
    const infoNext = lvSlots.find((s) => /^下一级解锁$/.test(s.name));
    t.check(!!infoNext && infoNext.lore.includes("Lv.6 挑灯夜读 · 领地飞行券×1") && infoNext.lore.includes("还差 13.0 小时"),
      `等级页信息物品预告下一级解锁 Lv.6 和还差 13.0 小时（${infoNext?.lore}）`);
    await p.click(/^返回$/);
    await p.waitWindow(/^菜单$/);
    p.closeWindow();

    t.step("Java 纯逻辑：连续倍率、空档等级、旧事件文案兼容和旧 Worker 缺字段回退");
    {
      const libs = path.join(t.server.dir, "libraries");
      const cp = [t.ctx.pluginJar, ...allJars(libs)].join(path.delimiter);
      const dir = path.join(t.ctx.work, "focusrewardcheck");
      const src = path.join(dir, "src", "site", "zefx", "jianghu", "FocusRewardCheck.java");
      const classes = path.join(dir, "classes");
      fs.mkdirSync(path.dirname(src), { recursive: true });
      fs.writeFileSync(src, `package site.zefx.jianghu;
import com.google.gson.*;
import java.nio.file.*;
public class FocusRewardCheck {
  static int bad = 0;
  static void check(boolean ok, String msg) {
    if (!ok) { System.out.println("FAIL " + msg); bad++; } else System.out.println("OK " + msg);
  }
  static JsonObject obj(String json) { return JsonParser.parseString(json).getAsJsonObject(); }
  static String legacy(JsonObject d, int left, boolean rev) { return JiangHu.focusEventText(d, left, rev); }
  public static void main(String[] args) throws Exception {
    int[] streaks = {0, 1, 2, 3, 6, 7, 29, 30, 31};
    double[] mults = {1, 1, 1, 1.1, 1.1, 1.2, 1.2, 1.3, 1.3};
    int[] needs = {3, 2, 1, 4, 1, 23, 1, -1, -1};
    double[] nextM = {1.1, 1.1, 1.1, 1.2, 1.2, 1.3, 1.3, 0, 0};
    for (int i = 0; i < streaks.length; i++) {
      int s = streaks[i];
      check(Math.abs(JiangHu.streakMult(s) - mults[i]) < 1e-9, "streakMult(" + s + ")=" + mults[i]);
      JiangHu.StreakTier t = JiangHu.nextStreakTier(s);
      int need = t == null ? -1 : t.need();
      check(need == needs[i], "nextStreakTier(" + s + ").need=" + needs[i]);
      if (t != null) check(Math.abs(t.mult() - nextM[i]) < 1e-9, "nextStreakTier(" + s + ").mult=" + nextM[i]);
    }
    JsonArray ranks = JsonParser.parseString(Files.readString(Path.of(args[0]))).getAsJsonArray();
    StringBuilder empty = new StringBuilder();
    for (JsonElement el : ranks) {
      JsonObject r = el.getAsJsonObject();
      int lv = r.get("level").getAsInt();
      if (lv < 1 || lv > 40) continue;
      boolean has = JiangHu.rankHasReward(r);
      boolean expected = lv != 5 && lv != 29 && lv != 37;
      if (!has) empty.append(lv).append(",");
      check(has == expected, "rankHasReward(" + lv + ")=" + expected);
    }
    check(empty.toString().equals("5,29,37,"), "只有 Lv5/Lv29/Lv37 是无奖励空档，实际：" + empty);
    int[][] nu = {{0, 1}, {4, 6}, {5, 6}, {28, 30}, {36, 38}, {39, 40}, {40, -1}};
    for (int[] c : nu) {
      JsonObject r = JiangHu.nextUnlockRank(ranks, c[0]);
      int got = r == null ? -1 : r.get("level").getAsInt();
      check(got == c[1], "nextUnlockRank(" + c[0] + ")=" + got);
    }
    JsonObject oldEv = obj("""
        {"minutes":25,"coins":20,"tomatoes":1,"today_tomatoes":1,"day":"2026-12-21","name":"X"}
        """);
    check(legacy(oldEv, 11, true).equals("&a完成一个 25 分钟的番茄，获得 &e1 个番茄、20 金币（今日复活还剩 11 次）"), "旧格式事件含复活文案逐字兼容");
    check(legacy(oldEv, 0, false).equals("&a完成一个 25 分钟的番茄，获得 &e1 个番茄、20 金币"), "旧格式事件无复活文案逐字兼容");
    JsonObject firstEv = obj("""
        {"minutes":25,"coins":20,"tomatoes":1,"first_today":true,"streak":1,"streak_bonus":1}
        """);
    check(legacy(firstEv, 11, true).equals("&a完成一个 25 分钟的番茄，获得 &e1 个番茄、20 金币（今日首个双倍、今日复活还剩 11 次）"), "新事件首个双倍文案");
    JsonObject laterEv = obj("""
        {"minutes":45,"coins":18,"tomatoes":2,"first_today":false,"streak":1,"streak_bonus":1}
        """);
    check(legacy(laterEv, 11, true).equals("&a完成一个 45 分钟的番茄，获得 &e2 个番茄、18 金币（今日复活还剩 11 次）"), "同日后续番茄不误报双倍");
    JsonObject streakEv = obj("""
        {"minutes":25,"coins":11,"tomatoes":1,"first_today":false,"streak":3,"streak_bonus":1.1}
        """);
    check(legacy(streakEv, 5, true).equals("&a完成一个 25 分钟的番茄，获得 &e1 个番茄、11 金币（连续 3 天金币 +10%、今日复活还剩 5 次）"), "连续 3 天 +10% 文案，复活备注在最后");
    JsonObject bothEv = obj("""
        {"minutes":25,"coins":22,"tomatoes":1,"first_today":true,"streak":3,"streak_bonus":1.1}
        """);
    check(legacy(bothEv, 5, true).equals("&a完成一个 25 分钟的番茄，获得 &e1 个番茄、22 金币（今日首个双倍、连续 3 天金币 +10%、今日复活还剩 5 次）"), "双倍和连续加成同时出现时顺序正确");
    JsonObject fracEv = obj("""
        {"minutes":25,"coins":11,"tomatoes":1,"first_today":false,"streak_bonus":0.2}
        """);
    check(legacy(fracEv, 5, false).equals("&a完成一个 25 分钟的番茄，获得 &e1 个番茄、11 金币（连续加成 +20%）"), "分数形式 streak_bonus 兼容为 +20%，缺 streak 时用连续加成");
    JsonObject badEv = obj("""
        {"minutes":"坏","coins":null,"tomatoes":"x","first_today":"yes","streak":null,"streak_bonus":"1.1"}
        """);
    check(legacy(badEv, 7, true).equals("&a完成一个 0 分钟的番茄，获得 &e1 个番茄、0 金币（今日复活还剩 7 次）"), "字段类型异常按缺失处理，不抛异常");
    JsonObject newCache = obj("""
        {"streak":5,"streak_days":3,"streak_mult":1.1,"streak_next":{"days":7,"need":4,"mult":1.2},"level":4,"hours":15,
         "next_unlock":{"level":6,"name":"挑灯夜读","hours":28,"reward":"领地飞行券×1"}}
        """);
    check(JiangHu.streakDays(newCache) == 3, "优先读 streak_days");
    check(Math.abs(JiangHu.streakMultOf(newCache) - 1.1) < 1e-9, "优先读 streak_mult");
    JiangHu.StreakTier st = JiangHu.streakNextOf(newCache);
    check(st != null && st.need() == 4 && Math.abs(st.mult() - 1.2) < 1e-9, "优先读 streak_next");
    JsonObject nuCache = JiangHu.nextUnlockOf(ranks, newCache);
    check(JiangHu.nextUnlockLine(newCache, nuCache).equals("下一级解锁：Lv.6 挑灯夜读 · 领地飞行券×1（还差 13.0 小时）"), "缓存 next_unlock 生成下一级解锁文案");
    JsonObject oldCache = obj("""
        {"streak":5,"level":4,"hours":15}
        """);
    check(JiangHu.streakDays(oldCache) == 5 && Math.abs(JiangHu.streakMultOf(oldCache) - 1.1) < 1e-9, "旧 Worker 缺字段时回退原始 streak 和倍率");
    st = JiangHu.streakNextOf(oldCache);
    check(st != null && st.need() == 2 && Math.abs(st.mult() - 1.2) < 1e-9, "旧 Worker 缺字段时按 streak 算下一档");
    check(JiangHu.nextUnlockOf(ranks, oldCache).get("level").getAsInt() == 6, "旧 Worker 缺 next_unlock 时按等级和 ranks 顺延到 Lv.6");
    JsonObject maxCache = obj("""
        {"streak":40,"streak_days":40,"streak_mult":1.3,"streak_next":null,"level":40,"hours":985,"next_unlock":null}
        """);
    check(JiangHu.streakNextOf(maxCache) == null, "新 Worker 返回 streak_next=null 时尊重最高档");
    check(JiangHu.nextUnlockOf(ranks, maxCache) == null, "新 Worker 返回 next_unlock=null 时尊重已满级");
    check(JiangHu.nextUnlockLine(maxCache, null).equals("下一级解锁：已满级，全部等级奖励已解锁"), "满级下一级解锁文案");
    check(JiangHu.streakDays(null) == 0 && JiangHu.streakMultOf(null) == 1 && JiangHu.streakNextOf(null) != null
        && JiangHu.nextUnlockWhenText(null, null).equals(""), "cache 为 null 时各读取 helper 不抛异常");
    System.exit(bad == 0 ? 0 : 1);
  }
}
`);
      const javac = path.join(process.env.JAVA_HOME || "", "bin", "javac");
      const java = path.join(process.env.JAVA_HOME || "", "bin", "java");
      const c = await run(fs.existsSync(javac) ? javac : "javac", ["-encoding", "UTF-8", "-cp", cp, "-d", classes, src], { timeout: 60000 });
      t.eq(c.code, 0, `编译 FocusRewardCheck 成功${c.code ? "：" + c.out.slice(-1000) : ""}`);
      const ranksPath = path.join(t.ctx.root, "ranks.json");
      const r = await run(fs.existsSync(java) ? java : "java", ["-cp", classes + path.delimiter + cp, "site.zefx.jianghu.FocusRewardCheck", ranksPath], { timeout: 60000 });
      t.eq(r.code, 0, `FocusRewardCheck 全部断言通过${r.code ? "：" + r.out.slice(-1500) : ""}`);
      t.check(r.out.includes("OK 旧格式事件含复活文案逐字兼容") && r.out.includes("OK 连续 3 天 +10% 文案，复活备注在最后")
        && r.out.includes("OK 新 Worker 返回 next_unlock=null 时尊重已满级"), "走完了旧事件文案兼容、连续加成文案和空档顺延检查");
    }

    await h.quit();
  },
};
