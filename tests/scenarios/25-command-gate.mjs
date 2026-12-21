// 命令闸门修复：
// 1) EssentialsX 别名（espawn / ermhome / eheal / eworkbench 等）和主命令一样受传送冷却、敏感命令确认、未解锁提示约束；
// 2) 收费功能（以 /heal 为例）：连发两条只扣一次金币，满血再发不扣，死亡状态不扣（交给 Essentials 提示），重生后再发是新的扣费请求；
// 3) /jh admin 第 5 个参数只影响 level/hours 的 reward，不会把 coins/hours/fly 的「加」变成「设」。
import { resetPlayer, setLevel, adminOn, adminOff, waitWebPlayer } from "./_lib.mjs";

// 服务器卡的时候窗口会比格子内容先到，waitWindow 的空窗口兜底会提前返回，所以点之前等按钮真出现
async function waitSlot(p, re, what, timeout = 12000) {
  const t0 = Date.now();
  while (Date.now() - t0 < timeout) {
    const s = p.findSlot(re);
    if (s) return s;
    await new Promise((r) => setTimeout(r, 150));
  }
  const w = p.bot.currentWindow;
  throw new Error(`等按钮 ${re}（${what}）超时，当前界面：${w ? p.slots().map((x) => x.name).join("、") : "没有界面"}`);
}

// 原版防刷屏：短时间内发太多聊天/命令会被踢（disconnect.spam），每个机器人发命令之间留 1.3 秒
const lastCmd = new WeakMap();
async function cmd(p, c) {
  const wait = 1300 - (Date.now() - (lastCmd.get(p) || 0));
  if (wait > 0) await new Promise((r) => setTimeout(r, wait));
  lastCmd.set(p, Date.now());
  return p.cmd(c);
}

async function openHomes(p) {
  await cmd(p, "menu");
  await p.waitWindow(/^菜单$/, 12000);
  await waitSlot(p, /^回家 \/ 我的家$/, "主菜单");
  await p.click(/^回家 \/ 我的家$/);
  await p.waitWindow(/^我的家$/, 12000);
  return waitSlot(p, /^删除：|^在脚下新建家：/, "我的家");
}

async function clearHomes(p) {
  await openHomes(p);
  for (let i = 0; i < 10; i++) {
    const del = p.findSlot(/^删除：/);
    if (!del) break;
    await p.click(del.slot);
    await p.waitWindow(/^删除家/, 12000);
    await waitSlot(p, /^确定$/, "删除家确认");
    await p.click(/^确定$/);
    await p.waitWindow(/^我的家$/, 12000);
    await waitSlot(p, /^删除：|^在脚下新建家：/, "我的家");
  }
  if (p.findSlot(/^删除：/)) throw new Error("清理旧的家失败");
  p.closeWindow();
}

async function waitFor(pred, what, timeout = 8000) {
  const t0 = Date.now();
  let last;
  while (Date.now() - t0 < timeout) {
    last = await pred();
    if (last) return last;
    await new Promise((r) => setTimeout(r, 200));
  }
  throw new Error(`等「${what}」超时（${timeout / 1000} 秒）`);
}

async function coins(t, name = "TestPlayer") {
  return (await t.worker.player(name)).coins;
}

export default {
  title: "命令闸门：别名冷却/确认/解锁提示、收费防重扣、/jh admin 加减模式",
  timeout: 240000,
  async run(t) {
    const p = await t.bot("TestPlayer", { timeout: 90000 });
    const h = await t.bot("Hachimew", { timeout: 90000 });
    await resetPlayer(t, "TestPlayer");
    await resetPlayer(t, "Hachimew");
    await waitWebPlayer(t, "TestPlayer");
    await waitWebPlayer(t, "Hachimew");
    await t.worker.admin("reset", "TestPlayer", 0);
    await setLevel(t, p, 0);

    t.step("EssentialsX 别名也走未解锁提示（eheal、eworkbench）");
    let m = await cmd(p, "eheal");
    await p.waitMsg(/回血还没解锁：Lv\.36 .*解锁，还差 [\d.]+ 小时专注/, 8000, m);
    m = await cmd(p, "eworkbench");
    await p.waitMsg(/随身工作台还没解锁：Lv\.8 .*解锁/, 8000, m);

    t.step("家：/ermhome home 别名先弹二次确认，确认后才删除");
    await clearHomes(p);
    m = await cmd(p, "sethome");
    await p.waitMsg(/确认：把脚下设成新家「home」/, 8000, m);
    m = await cmd(p, "jh ok");
    await p.waitMsg(/已将你当前的位置设置为家/, 8000, m);

    m = await cmd(p, "ermhome home");
    await p.waitMsg(/确认：删除家「home」/, 8000, m);
    await openHomes(p);
    t.check(!!p.findSlot(/^回家：home$/), "没确认前家还在（别名没有绕过确认直接删）");
    p.closeWindow();
    m = await cmd(p, "jh ok");
    await p.waitMsg(/家.*home.*已被移除/, 8000, m);
    await openHomes(p);
    t.check(!p.findSlot(/^回家：home$/), "确认后家才被删除");
    p.closeWindow();

    t.step("传送冷却：/home 后立刻 /espawn 被冷却拦截（别名不绕过）");
    m = await cmd(p, "sethome");
    await p.waitMsg(/确认：把脚下设成新家「home」/, 8000, m);
    m = await cmd(p, "jh ok");
    await p.waitMsg(/已将你当前的位置设置为家/, 8000, m);
    await cmd(p, "home");
    await t.sleep(600);
    const ms = await cmd(p, "espawn");
    await p.waitMsg(/传送冷却中，还要 \d+ 秒/, 8000, ms);
    const mh0 = await cmd(p, "ehome home");
    await p.waitMsg(/传送冷却中，还要 \d+ 秒/, 8000, mh0);

    t.step("收费 /heal：连发两条只扣一次 10 金币、满血再发不扣");
    await t.server.cmd("lp user TestPlayer permission set essentials.heal true");
    await t.sleep(1200);
    await t.worker.admin("coins", "TestPlayer", 100, "set");
    t.eq(await coins(t), 100, "网页金币先设为 100");
    await t.server.cmd("minecraft:damage TestPlayer 8 minecraft:generic");
    await waitFor(() => p.bot.health > 0 && p.bot.health < 20, "TestPlayer 掉血", 8000);
    await t.sleep(200);
    const mh = p.mark();
    await cmd(p, "heal");
    lastCmd.set(p, 0); // 紧接着立刻再发一条，不等防刷屏间隔（这里就是要测连发）
    p.cmd("heal");
    await p.waitMsg(/正在处理，稍等…/, 6000, mh);
    await p.waitMsg(/回血花了 10 金币，还剩 90/, 8000, mh);
    await p.waitMsg(/你已被治疗/, 8000, mh);
    await t.sleep(1200);
    t.eq(await coins(t), 90, "连发两条 /heal 只扣一次 10 金币（100 → 90）");
    t.eq(p.msgs.slice(mh).filter((x) => /回血花了/.test(x.text)).length, 1, "只出现一次扣费提示");
    t.check(p.bot.health >= 19.5, `/heal 后血量回到 ${p.bot.health}`);
    const mh2 = p.mark();
    await cmd(p, "heal");
    await p.waitMsg(/你已被治疗/, 8000, mh2);
    await t.sleep(1000);
    t.eq(await coins(t), 90, "满血再 /heal 金币不变（仍是 90）");
    t.eq(p.msgs.slice(mh2).filter((x) => /回血花了/.test(x.text)).length, 0, "满血 /heal 没有扣费提示");

    t.step("收费 /heal：死亡状态不扣金币，交给 Essentials 提示「你不能医治死者」");
    const realRespawn = p.bot.respawn;
    p.bot.respawn = () => {}; // 先不自动重生，保持死亡状态发命令
    await t.server.cmd("minecraft:damage TestPlayer 100 minecraft:generic");
    await waitFor(() => p.bot.isAlive === false || p.bot.health <= 0, "TestPlayer 死亡", 8000);
    await t.sleep(600);
    const md = p.mark();
    await cmd(p, "heal");
    await p.waitMsg(/你不能医治死者/, 8000, md);
    await t.sleep(1200);
    t.eq(await coins(t), 90, "死亡时 /heal 金币不变（仍是 90）");
    t.eq(p.msgs.slice(md).filter((x) => /回血花了/.test(x.text)).length, 0, "死亡时 /heal 没有扣费提示");
    p.bot.respawn = realRespawn;
    p.bot.respawn();
    await waitFor(() => p.bot.isAlive && p.bot.health > 0, "TestPlayer 重生", 8000);
    await t.sleep(500);

    t.step("收费 /heal：重生后再掉血，新的请求编号正常再扣 10 金币（旧 rid 不会挡住）");
    await t.server.cmd("minecraft:damage TestPlayer 8 minecraft:generic");
    await waitFor(() => p.bot.health > 0 && p.bot.health < 20, "TestPlayer 重生后掉血", 8000);
    await t.sleep(200);
    const mr = p.mark();
    await cmd(p, "heal");
    await p.waitMsg(/回血花了 10 金币，还剩 80/, 8000, mr);
    await p.waitMsg(/你已被治疗/, 8000, mr);
    await t.sleep(1000);
    t.eq(await coins(t), 80, "重生后再 /heal 正常扣 10 金币（90 → 80）");
    t.eq(p.msgs.slice(mr).filter((x) => /回血花了/.test(x.text)).length, 1, "再次收费只出现一次扣费提示");
    await t.server.cmd("lp user TestPlayer permission unset essentials.heal");
    await t.server.cmd("jh revive reset TestPlayer", /已重置/, 8000);

    t.step("/jh admin：hours 带 reward 是加 3 小时并发升级奖励，coins/fly 带第 5 参数仍是加");
    await setLevel(t, p, 1); // 3 小时、Lv.1
    await t.worker.admin("coins", "TestPlayer", 0, "set");
    await adminOn(t, h);
    let w = await t.worker.player("TestPlayer");
    t.eq(w.level, 1, "TestPlayer 先设成 Lv.1（3 小时）");
    t.eq(w.coins, 0, "金币先设为 0");

    m = await cmd(h, "jh admin hours TestPlayer 3 reward");
    await h.waitMsg(/已调整：TestPlayer 现在 40 金币 · 6(\.0)? 小时/, 8000, m);
    w = await t.worker.player("TestPlayer");
    t.eq(w.hours, 6, "hours 净增 3 小时（3 → 6，不是设为 3）");
    t.eq(w.level, 2, "升到 Lv.2");
    t.eq(w.coins, 40, "reward 发放 Lv.2 升级金币 40");

    await t.worker.admin("coins", "TestPlayer", 100, "set");
    await t.worker.admin("fly_claim", "TestPlayer", 1, "set");
    m = await cmd(h, "jh admin coins TestPlayer 50 reward");
    await h.waitMsg(/已调整：TestPlayer 现在 150 金币/, 8000, m);
    t.eq(await coins(t), 150, "coins 带第 5 参数仍是加 50（100 → 150）");
    m = await cmd(h, "jh admin fly_claim TestPlayer 2 reward");
    await h.waitMsg(/已调整：TestPlayer 现在 150 金币/, 8000, m);
    t.eq((await t.worker.player("TestPlayer")).fly_claim, 3, "fly_claim 带第 5 参数仍是加 2（1 → 3）");

    m = await cmd(h, "jh admin");
    await h.waitMsg(/jh admin hours <玩家> <小时> \[reward\]/, 6000, m);

    t.step("收尾：重置 TestPlayer、关管理模式");
    await t.worker.admin("reset", "TestPlayer", 0);
    await adminOff(t, h);
  },
};
