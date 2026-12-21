// 屏幕右侧记分板：境界、累计专注、金币、今日专注、连续天数、下一境界/番茄钟倒计时、月相、世界事件。
import { offlineUuid, sleep } from "../harness/util.mjs";
import { resetPlayer, setLevel, adminOn, adminOff, waitWebPlayer } from "./_lib.mjs";

const PW = "test-pass-123";

async function waitSidebar(t, bot, re, timeout = 20000) {
  const t0 = Date.now();
  let last = null;
  while (Date.now() - t0 < timeout) {
    last = bot.sidebar();
    if (last && last.lines.some((l) => re.test(l))) return last;
    await sleep(300);
  }
  throw new Error(`${bot.name} 的记分板 ${timeout / 1000} 秒内没出现 ${re}。当前：${JSON.stringify(last)}`);
}

async function waitBossBars(t, bot, ok, what, timeout = 20000) {
  const t0 = Date.now();
  let last = null;
  while (Date.now() - t0 < timeout) {
    last = bot.bossBarTitles();
    if (ok(last)) return last;
    await sleep(300);
  }
  throw new Error(`${bot.name} 的 BossBar ${timeout / 1000} 秒内没有${what}。当前：${JSON.stringify(last)}`);
}

export default {
  title: "屏幕右侧记分板（HUD）",
  timeout: 180000,
  async run(t) {
    const p = await t.bot("TestPlayer");
    const h = await t.bot("Hachimew");
    await resetPlayer(t, "TestPlayer");
    await resetPlayer(t, "Hachimew");
    // 剧本之间网页数据保留（会留下番茄数）；先把 TestPlayer 的网页数据和本地复活状态清零
    await waitWebPlayer(t, "TestPlayer");
    await t.worker.admin("reset", "TestPlayer", 0);
    await t.server.cmd("jh revive day auto", /当前复活日期/, 8000);
    await t.server.cmd("jh revive reset all", /已重置所有人的今日复活状态/, 8000);
    await adminOn(t, h);

    t.step("记分板显示玩家数据：境界、专注、金币、今日专注、连续天数");
    await setLevel(t, p, 8);
    await t.worker.admin("coins", "TestPlayer", 777, "set");
    let sb = await waitSidebar(t, p, /金币 777/);
    t.trace(`记分板：${sb.title} / ${sb.lines.join(" | ")}`);
    t.eq(sb.title, "迷你世界", "记分板标题是「迷你世界」");
    t.check(sb.lines.some((l) => /境界 Lv\.8 .+/.test(l)), "显示 Lv.8 境界名");
    t.check(sb.lines.some((l) => /累计专注 \d+\.\d 小时/.test(l)), "显示累计专注小时");
    t.check(sb.lines.some((l) => /今日专注 \d+ 分钟/.test(l)), "显示今日专注分钟");
    t.check(sb.lines.some((l) => /连续专注 \d+ 天/.test(l)), "显示连续专注天数");
    t.check(sb.lines.some((l) => /今日复活 剩 5 次 · 番茄 0 个/.test(l)), "显示今日复活剩余次数和今日番茄数");
    t.check(sb.lines.some((l) => /下一境界 还差 \d+\.\d 小时/.test(l)), "没有番茄钟时显示下一境界还差多少小时");
    t.check(sb.lines.some((l) => /月相 正常/.test(l)), "默认显示月相正常");
    t.check(sb.lines.some((l) => /世界事件 无 · 下次 \d+ 天后/.test(l)), "默认显示世界事件倒计时");
    let team = null;
    for (let i = 0; i < 20 && !team; i++) { team = p.bot.teamMap?.[p.name] || null; if (!team) await sleep(300); }
    t.trace(`TAB 队伍前缀：${team ? team.prefix.toString() : "（无）"}`);
    t.check(!!team, "替换记分板后 TAB 的队伍（头顶前缀/排序）仍然生效");

    t.step("月相和世界事件变化会实时反映在记分板上");
    let m = h.cmd("jh bloodmoon");
    await p.waitMsg(/血月升起/, 8000, m);
    sb = await waitSidebar(t, p, /月相 血月/);
    t.check(true, "开血月后记分板显示「月相 血月」");
    m = h.cmd("jh bloodmoon");
    await p.waitMsg(/血月退去/, 8000, m);
    await waitSidebar(t, p, /月相 正常/);
    t.check(true, "关血月后恢复「月相 正常」");

    await t.server.cmd("jh event war 12", /已开启世界事件/, 8000);
    await waitSidebar(t, p, /世界事件 战争 · 还剩 \d+ 天/);
    t.check(true, "开战争事件后记分板显示事件名和剩余天数");
    await t.server.cmd("jh event end", /已结束当前世界事件|世界事件：「.*」结束/, 8000);
    await waitSidebar(t, p, /世界事件 无/);
    t.check(true, "结束事件后恢复无事件倒计时");

    t.step("网页开番茄钟：记分板显示倒计时；取消后恢复下一境界提示");
    const setpw = await t.worker.server("/api/server/setpw", { uuid: offlineUuid("TestPlayer"), name: "TestPlayer", password: PW });
    if (setpw.error) throw new Error("设置网页密码失败：" + setpw.error);
    const lr = await fetch(t.worker.url + "/api/login", {
      method: "POST", headers: { "content-type": "application/json" }, body: JSON.stringify({ name: "TestPlayer", password: PW }),
    });
    const cookie = (lr.headers.get("set-cookie") || "").split(";")[0];
    if (!cookie.startsWith("jh=")) throw new Error("网页登录失败：" + (await lr.text()));
    const fr = await fetch(t.worker.url + "/api/focus/start", {
      method: "POST", headers: { "content-type": "application/json", cookie }, body: JSON.stringify({ minutes: 2, label: "HUD 测试" }),
    });
    const frj = await fr.json();
    if (frj.error) throw new Error("开始番茄失败：" + frj.error);
    sb = await waitSidebar(t, p, /番茄钟 还剩 0[0-2]:\d\d/);
    t.check(true, "番茄钟进行中记分板显示「番茄钟 还剩 MM:SS」");
    const timerLine = sb.lines.find((l) => /番茄钟 还剩 0[0-2]:\d\d/.test(l));
    t.check(/^番茄钟 还剩 0[0-2]:\d\d · HUD 测试$/.test(timerLine || ""), `专注行尾追加本人标签（${timerLine}）`);
    t.eq(sb.lines.filter((l) => /番茄钟/.test(l)).length, 1, "只保留一行番茄钟，不新增也不重排");
    await waitBossBars(t, p, (b) => b.some((x) => /^专注中 · HUD 测试 · 还剩 0[0-2]:\d\d$/.test(x)), "显示带标签的 BossBar");
    t.check(true, "BossBar 标题为「专注中 · 标签 · 还剩 MM:SS」");
    const cr = await fetch(t.worker.url + "/api/focus/cancel", {
      method: "POST", headers: { "content-type": "application/json", cookie }, body: "{}",
    });
    if ((await cr.json()).error) throw new Error("取消番茄失败");
    await waitSidebar(t, p, /下一境界 还差/);
    sb = p.sidebar();
    t.check(!sb.lines.some((l) => /番茄钟/.test(l)), "取消番茄后倒计时行消失");
    await waitBossBars(t, p, (b) => !b.some((x) => /^专注中 ·/.test(x)), "移除专注 BossBar");
    t.check(true, "取消番茄后专注 BossBar 消失");

    t.step("专注标签：无标签保持旧格式，超长标签清洗后截到 9 字+…");
    const startFocus = async (body, what) => {
      const r = await fetch(t.worker.url + "/api/focus/start", {
        method: "POST", headers: { "content-type": "application/json", cookie }, body: JSON.stringify(body),
      });
      const j = await r.json();
      if (j.error) throw new Error(`${what}失败：${j.error}`);
    };
    const cancelFocus = async () => {
      const r = await fetch(t.worker.url + "/api/focus/cancel", {
        method: "POST", headers: { "content-type": "application/json", cookie }, body: "{}",
      });
      if ((await r.json()).error) throw new Error("取消番茄失败");
    };
    await startFocus({ minutes: 2 }, "开始无标签番茄");
    sb = await waitSidebar(t, p, /^番茄钟 还剩 0[0-2]:\d\d$/);
    const bareLine = sb.lines.find((l) => /^番茄钟 /.test(l));
    t.eq(bareLine?.replace(/0[0-2]:\d\d/, "MM:SS"), "番茄钟 还剩 MM:SS", "无标签时行尾没有多余的「 · 」");
    await waitBossBars(t, p, (b) => b.some((x) => /^专注中 · 还剩 0[0-2]:\d\d$/.test(x)), "显示无标签 BossBar");
    t.check(true, "无标签时 BossBar 标题保持「专注中 · 还剩 MM:SS」");
    await cancelFocus();
    await waitSidebar(t, p, /下一境界 还差/);
    await waitBossBars(t, p, (b) => !b.some((x) => /^专注中 ·/.test(x)), "移除无标签专注 BossBar");

    await startFocus({ minutes: 2, label: "§c一二三四五六七八九十十一" }, "开始超长标签番茄");
    sb = await waitSidebar(t, p, /^番茄钟 还剩 0[0-2]:\d\d · 一二三四五六七八九…$/);
    const cutLine = sb.lines.find((l) => /^番茄钟 /.test(l));
    t.check(/^番茄钟 还剩 0[0-2]:\d\d · 一二三四五六七八九…$/.test(cutLine), `记分板标签去掉色码并截到 9 字+…（${cutLine}）`);
    t.check(!cutLine.includes("§") && !cutLine.includes("十"), "记分板标签不含 § 或超长部分");
    await waitBossBars(t, p, (b) => b.some((x) => /^专注中 · 一二三四五六七八九… · 还剩 0[0-2]:\d\d$/.test(x)), "显示截断后的标签 BossBar");
    const cutBars = p.bossBarTitles();
    t.check(!cutBars.some((x) => x.includes("§") || x.includes("十")), "BossBar 标签不含 § 或超长部分");
    await cancelFocus();
    await waitSidebar(t, p, /下一境界 还差/);
    await waitBossBars(t, p, (b) => !b.some((x) => /^专注中 ·/.test(x)), "移除超长标签专注 BossBar");

    const f25 = await fetch(t.worker.url + "/api/focus/start", {
      method: "POST", headers: { "content-type": "application/json", cookie }, body: JSON.stringify({ minutes: 25, label: "HUD 番茄" }),
    });
    if ((await f25.json()).error) throw new Error("开始 25 分钟番茄失败");
    const fin = await fetch(t.worker.url + "/api/focus/finish", {
      method: "POST", headers: { "content-type": "application/json", cookie }, body: "{}",
    });
    const finj = await fin.json();
    if (finj.error) throw new Error("结算 25 分钟番茄失败：" + finj.error);
    t.eq(finj.tomatoes, 1, "25 分钟番茄算 1 个番茄");
    await waitSidebar(t, p, /今日复活 剩 6 次 · 番茄 1 个/);
    t.check(true, "专注拿到番茄后记分板实时更新今日复活剩余 6 次、番茄 1 个");

    t.step("满级（没有下一境界）时旧行被清掉，记分板照常显示");
    await t.worker.admin("hours", "TestPlayer", 2000, "set");
    await waitSidebar(t, p, /境界 Lv\.40 /);
    sb = await waitSidebar(t, p, /累计专注 2000\.0 小时/);
    t.check(!sb.lines.some((l) => /下一境界|番茄钟/.test(l)), "没有下一境界时不再显示下一境界/番茄钟行");
    t.check(sb.lines.some((l) => /今日复活 剩 6 次 · 番茄 1 个/.test(l)), "其他行不受影响（今日复活/番茄仍在）");

    await adminOff(t, h);
  },
};
