// 异步 HTTP 回调（/web confirm、/jh fly、/jh title、/jh admin、管理面板）必须切回主线程再操作玩家；
// 管理面板改等级会直接改插件缓存，等级属性加成（最大生命）要立刻刷新；
// 数据没变化的同步不再全量刷新（这个由 19 号剧本的跨日复活对账和 20 号记分板覆盖，这里测可观察的界面行为）。
import { resetPlayer, adminOn, adminOff, waitWebPlayer } from "./_lib.mjs";

async function maxHealth(t, name) {
  const line = await t.server.cmd(`attribute ${name} minecraft:max_health get`, new RegExp(`${name}.*?(-?[\\d.]+)\\s*$|for entity ${name}`), 8000);
  const nums = line.match(/(-?\d+(?:\.\d+)?)/g) || [];
  return Number(nums[nums.length - 1]);
}

async function waitHealth(t, name, want, timeout = 20000) {
  const t0 = Date.now();
  let got = null;
  while (Date.now() - t0 < timeout) {
    got = await maxHealth(t, name);
    if (got === want) return got;
    await new Promise((r) => setTimeout(r, 500));
  }
  throw new Error(`${name} 最大生命 ${timeout / 1000} 秒内没变成 ${want}（现在 ${got}）`);
}

export default {
  title: "异步回调切主线程与管理面板实时刷新",
  timeout: 240000,
  async run(t) {
    const p = await t.bot("TestPlayer");
    const h = await t.bot("Hachimew");
    await resetPlayer(t, "TestPlayer");
    await resetPlayer(t, "Hachimew");
    await waitWebPlayer(t, "TestPlayer");
    await waitWebPlayer(t, "Hachimew");
    await t.worker.admin("reset", "TestPlayer", 0);
    await waitHealth(t, "TestPlayer", 20); // 等同步把上一剧本的 Lv.40 加成退回 Lv.0
    await adminOn(t, h);

    t.step("/web confirm 失败提示：HTTP 回调切主线程后发给玩家");
    let m = p.cmd("web confirm notavalidtoken");
    await p.waitMsg(/确认已过期，请回网页重新注册/, 8000, m);

    t.step("/jh fly 没券的提示：HTTP 回调切主线程后发给玩家");
    m = p.cmd("jh fly 领地");
    await p.waitMsg(/没有这种飞行券/, 8000, m);

    t.step("/jh title 等级不够的提示：HTTP 回调切主线程后发给玩家");
    await t.server.cmd("lp user TestPlayer permission set jianghu.title true");
    await t.sleep(1200);
    m = p.cmd("jh title abc");
    const titleReply = await p.waitMsg(/等级不够/, 8000, m);
    t.check(/^\[迷你世界\] 等级不够$/.test(titleReply.text), `收到网页返回的「等级不够」（实际：${titleReply.text}）`);
    await t.server.cmd("lp user TestPlayer permission unset jianghu.title");

    t.step("/jh admin 命令的成功/失败提示：HTTP 回调切主线程后发给管理员");
    m = h.cmd("jh admin coins TestPlayer 50");
    await h.waitMsg(/已调整：TestPlayer 现在 50 金币/, 8000, m);
    m = h.cmd("jh admin coins NotARealPlayer 5");
    await h.waitMsg(/找不到这个玩家/, 8000, m);
    t.eq((await t.worker.player("TestPlayer")).coins, 50, "网页金币已改成 50");

    t.step("管理员箱子面板改等级：回调回主线程，直接改缓存后最大生命立刻刷新");
    await t.sleep(6000); // 等插件缓存同步到 Lv.0 / 50 金币
    h.cmd("menu");
    await h.waitWindow(/^菜单$/);
    await h.click(/^管理员$/);
    await h.waitWindow(/^管理员 · 常用$/);
    await h.click(/^玩家$/);
    await h.waitWindow(/^管理员 · 玩家$/);
    await h.click(/^TestPlayer$/);
    await h.waitWindow(/^管理 TestPlayer$/);
    m = h.mark();
    await h.click(/^满级（不发奖励）$/);
    await h.waitWindow(/^确认修改 TestPlayer 的数据？$/);
    await h.click(/^确定$/);
    await h.waitMsg(/TestPlayer：Lv\.40/, 10000, m);
    await h.waitWindow(/^管理 TestPlayer$/);
    // 回调里已经执行 refresh(t)，不等下一轮 5 秒同步，马上查一次就应该是 36
    const hpNow = await maxHealth(t, "TestPlayer");
    t.eq(hpNow, 36, "面板改到 Lv.40 后、不等下一次同步，最大生命立刻变 36");
    const web = await t.worker.player("TestPlayer");
    t.eq(web.level, 40, "网页等级是 Lv.40");
    t.eq(web.coins, 50, "金币仍是 50");
    h.closeWindow();

    t.step("收尾：重置 TestPlayer，重同步后属性加成退回 Lv.0");
    await t.worker.admin("reset", "TestPlayer", 0);
    await waitHealth(t, "TestPlayer", 20);
    await adminOff(t, h);
  },
};
