// 每日复活与番茄时长奖励：
// 每天默认 5 次复活（死 5 次正常复活，第 6 次被踢出并锁定、进不来）→ 被踢后在网页离线完成番茄
// （25/45/60/90 分钟 = 1/2/3/4 个番茄）→ 登录自动扣 1 个番茄放行 → 连续用新番茄状态正确
// → 模拟跨日（锁定、没用完的番茄清零，新的一天 5 次）→ 保命道具（不死图腾）不消耗
// → 世界事件「死亡」期间的阵亡由 17 号剧本验证不消耗、不抢提示 → 普通玩家不能用管理员子命令。
// 测试版（JH_TEST=1）允许提前结算专注，所以 25/45/60/90 分钟不用真等；网页数据跨剧本保留，开头把 TestPlayer 清零。
import fs from "node:fs";
import { offlineUuid, sleep } from "../harness/util.mjs";
import { adminOff, adminOn, resetPlayer, waitWebPlayer } from "./_lib.mjs";

const PW = "revive-test-2026";
const DAY_MS = 86400000;
const bjDay = (ms) => new Date(ms + 8 * 3600 * 1000).toISOString().slice(0, 10);

async function post(t, path, body, cookie) {
  const r = await fetch(t.worker.url + path, {
    method: "POST",
    headers: { "content-type": "application/json", ...(cookie ? { cookie } : {}) },
    body: JSON.stringify(body || {}),
  });
  const text = await r.text();
  let data = {};
  try { data = JSON.parse(text); } catch {}
  return { status: r.status, data, setCookie: r.headers.get("set-cookie") || "" };
}

/** 网页注册：提交 → 游戏聊天里点确认 → 登录拿 cookie（不经过浏览器，快） */
async function registerWeb(t, bot) {
  await waitWebPlayer(t, bot.name);
  let r = null;
  for (let i = 0; i < 12; i++) {
    const m = bot.mark();
    r = await post(t, "/api/register", { name: bot.name, password: PW });
    if (r.data.ok) {
      const ask = await bot.waitMsg(/有人在网页上用你的游戏 ID 注册/, 15000, m);
      const raw = JSON.stringify(ask.json?.json ?? ask.json);
      const token = (raw.match(/\/web confirm ([a-z0-9]+)/) || [])[1];
      if (!token) throw new Error("游戏里弹出的注册确认里没有 token：" + raw.slice(0, 300));
      const m2 = bot.cmd(`web confirm ${token}`);
      await bot.waitMsg(/网页账号已确认/, 10000, m2);
      break;
    }
    if (/先进服务器/.test(r.data.error || "")) { await sleep(1500); continue; }
    throw new Error(`网页注册失败：${JSON.stringify(r.data)}`);
  }
  if (!r?.data?.ok) throw new Error(`网页注册一直说不在线：${JSON.stringify(r?.data)}`);
  const login = await post(t, "/api/login", { name: bot.name, password: PW });
  if (!login.data.ok) throw new Error(`网页登录失败：${JSON.stringify(login.data)}`);
  const cookie = (login.setCookie.match(/jh=[^;]+/) || [])[0];
  if (!cookie) throw new Error("网页登录响应里没有 cookie：" + login.setCookie);
  return cookie;
}

async function focusOnce(t, cookie, minutes) {
  const s = await post(t, "/api/focus/start", { minutes, label: "复活测试" }, cookie);
  if (!s.data.ok) throw new Error(`开始专注失败：${JSON.stringify(s.data)}`);
  const f = await post(t, "/api/focus/finish", {}, cookie);
  if (!f.data.ok) throw new Error(`结算专注失败：${JSON.stringify(f.data)}`);
  return f.data;
}

async function getMe(t, cookie) {
  const r = await fetch(t.worker.url + "/api/me", { headers: { cookie } });
  return r.json();
}

/** 读插件的内存落盘文件 plugins/MiniWorld/revives.yml 里某个 UUID 的记录 */
function reviveState(t, uuid) {
  const f = t.server.file("plugins/MiniWorld/revives.yml");
  if (!fs.existsSync(f)) return null;
  const lines = fs.readFileSync(f, "utf8").split(/\r?\n/);
  const start = lines.findIndex((l) => l.trim() === uuid + ":");
  if (start < 0) return null;
  const out = {};
  for (let i = start + 1; i < lines.length; i++) {
    if (/^ {0,2}\S/.test(lines[i])) break; // 下一个玩家或顶层键
    const m = lines[i].match(/^\s+(\w+):\s*(.*)$/);
    if (m) out[m[1]] = m[2].replace(/^['"]|['"]$/g, "");
  }
  return out;
}

/** 读 revives.yml 里全部玩家的记录（{uuid: {name,day,used,tomatoes,locked}}） */
function reviveAll(t) {
  const f = t.server.file("plugins/MiniWorld/revives.yml");
  if (!fs.existsSync(f)) return {};
  const out = {};
  let cur = null;
  for (const line of fs.readFileSync(f, "utf8").split(/\r?\n/)) {
    const who = line.match(/^ {2}([0-9a-fA-F-]{36}):\s*$/);
    if (who) { cur = who[1]; out[cur] = {}; continue; }
    if (/^\S/.test(line) || /^ {2}\S/.test(line)) { cur = null; continue; }
    const m = cur && line.match(/^\s+(\w+):\s*(.*)$/);
    if (m) out[cur][m[1]] = m[2].replace(/^['"]|['"]$/g, "");
  }
  return out;
}

async function waitRevive(t, uuid, pred, what, timeout = 20000) {
  const t0 = Date.now();
  let last = null;
  while (Date.now() - t0 < timeout) {
    last = reviveState(t, uuid);
    if (last && pred(last)) return last;
    await sleep(300);
  }
  throw new Error(`等插件更新复活状态超时（${what}）：${JSON.stringify(last)}`);
}

/** 死亡后等 mineflayer 自动重生（血量回到 >0 且 isAlive） */
async function waitRespawn(bot, timeout = 8000) {
  const t0 = Date.now();
  while (Date.now() - t0 < timeout) {
    const b = bot.bot;
    if (Date.now() - t0 > 1000 && b?.health > 0 && b?.isAlive !== false) return;
    await sleep(150);
  }
  throw new Error(`${bot.name} 死亡后没有复活（health=${bot.bot?.health} alive=${bot.bot?.isAlive}）`);
}

async function die(t, bot, re, timeout = 10000) {
  const m = bot.mark();
  await t.server.cmd(`minecraft:damage ${bot.name} 100 minecraft:generic`);
  const msg = await bot.waitMsg(re, timeout, m);
  await waitRespawn(bot);
  await sleep(600);
  return msg;
}

async function waitKicked(bot, timeout = 12000) {
  const t0 = Date.now();
  while (Date.now() - t0 < timeout) {
    if (bot.kicked) return bot.kicked;
    await sleep(150);
  }
  throw new Error(`${bot.name} 没有被踢出（ended=${bot.ended}）`);
}

export default {
  title: "每日复活与番茄时长：5 次基础、番茄、踢出锁定、跨日刷新",
  timeout: 300000,
  async run(t) {
    const p = await t.bot("TestPlayer");
    await resetPlayer(t, "TestPlayer");
    await waitWebPlayer(t, "TestPlayer");
    // 网页数据跨剧本保留（11 号会给 TestPlayer 完成一次 0.1 分钟专注）：清零今日番茄，从 0 开始
    await t.worker.admin("reset", "TestPlayer", 0);
    await t.worker.admin("hours", "TestPlayer", 2000, "set"); // 设满级：后面测试番茄不再触发升级/发奖刷屏
    await t.server.cmd("minecraft:gamerule doMobSpawning false").catch(() => {});
    await t.server.cmd("minecraft:kill @e[type=!player]").catch(() => {});
    await t.server.cmd("jh revive day auto", /当前复活日期/, 8000);
    await t.server.cmd("jh revive reset all", /已重置所有人的今日复活状态/, 8000);
    const uuid = (await t.worker.player("TestPlayer")).uuid;

    t.step("初始状态：今天默认 5 次复活，还没用番茄");
    const st0 = await p.ask("jh revive", /每日复活 TestPlayer/, 8000);
    t.check(/今日剩余 5 次/.test(st0.text) && /基础 5 \+ 番茄 0 − 已用 0/.test(st0.text), `初始状态：${st0.text}`);
    t.check(!/锁定/.test(st0.text), "初始没有锁定");

    t.step("主菜单显示今日复活摘要：剩 5 次 · 番茄 0 个");
    p.cmd("menu");
    await p.waitWindow(/^菜单$/);
    const rv0 = p.findSlot(/^今日复活：剩 5 次 · 番茄 0 个$/);
    t.check(!!rv0, `主菜单今日复活摘要正确（实际：${p.slots().map((x) => x.name).filter((n) => /复活/.test(n)).join("、")}）`);
    t.check(/基础 5 次/.test(rv0?.lore || "") && /0 点刷新/.test(rv0?.lore || ""), `摘要 lore 写明基础 5 次和 0 点刷新（${rv0?.lore}）`);
    p.closeWindow();

    t.step("网页注册 TestPlayer（游戏里点确认），后面被踢后用它离线专注");
    const cookie = await registerWeb(t, p);
    const infoLine = await p.ask("jh info", /每日复活 TestPlayer/, 8000);
    t.check(/今日剩余 5 次/.test(infoLine.text), "/jh info 里也显示今日复活次数");

    t.step("默认 5 次复活：连续死 5 次都正常复活，并提示今天还剩几次");
    for (const left of [4, 3, 2, 1]) {
      await die(t, p, new RegExp(`消耗 1 次复活，今日还剩 ${left} 次`));
      t.check(!p.bot.ended && !p.kicked, `死亡后正常复活，今日还剩 ${left} 次`);
    }
    await die(t, p, /消耗 1 次复活，今天的复活次数已用完/);
    t.check(!p.bot.ended && !p.kicked, "用完第 5 次复活时还活着（只警告再死会被踢）");
    let s = reviveState(t, uuid);
    t.eq(s.used, "5", "已用 5 次");
    t.eq(s.tomatoes, "0", "今日番茄 0 个");
    t.eq(s.locked, "false", "还活着，未锁定");
    const stZero = await p.ask("jh revive", /每日复活 TestPlayer/, 8000);
    t.check(/今日剩余 0 次/.test(stZero.text), "命令显示今日剩余 0 次");

    t.step("次数用完时打开今日复活页：剩 0 次、未锁定，页面写明锁定规则");
    p.cmd("menu");
    await p.waitWindow(/^菜单$/);
    t.check(!!p.findSlot(/^今日复活：剩 0 次 · 番茄 0 个$/), "主菜单摘要变为剩 0 次 · 番茄 0 个");
    await p.click(/^今日复活：/);
    await p.waitWindow(/^今日复活$/);
    const zeroPage = p.slots().map((x) => `${x.name} ${x.lore}`).join("\n");
    for (const [what, re] of [["基础 5 次", /基础 5 次/], ["番茄", /番茄/], ["0 点刷新", /0 点刷新/], ["锁定", /锁定/], ["自动扣 1 个", /自动扣 1 个/], ["已用完锁定", /已用完锁定/]])
      t.check(re.test(zeroPage), `今日复活页有「${what}」`);
    t.check(/剩 0 次 · 番茄 0 个/.test(zeroPage) && /未锁定/.test(zeroPage), "用完次数但还没再死时显示未锁定（再死才锁定）");
    await p.click(/^返回菜单$/);
    await p.waitWindow(/^菜单$/);
    p.closeWindow();

    t.step("第 6 次死亡：今天复活次数用完，被强行踢出");
    await t.server.cmd("minecraft:damage TestPlayer 100 minecraft:generic");
    const kickedMsg = await waitKicked(p);
    t.check(/复活次数用完了/.test(kickedMsg) && /番茄/.test(kickedMsg) && /0 点刷新/.test(kickedMsg), `被踢出：${kickedMsg}`);
    s = reviveState(t, uuid);
    t.eq(s.locked, "true", "被踢后标记为锁定");
    t.eq(s.used, "5", "被踢这一下不再消耗次数");

    t.step("今天没有番茄时重新登录：被挡在门外");
    const blocked = await t.kicked("TestPlayer");
    t.check(/复活次数用完了/.test(blocked) && /番茄/.test(blocked) && /0 点刷新/.test(blocked), `被挡住：${blocked}`);

    t.step("被踢后离线专注 25 分钟 = 1 个番茄 → 立刻重登：自动扣 1 个番茄进服");
    let r = await focusOnce(t, cookie, 25);
    t.eq(r.tomatoes, 1, "25 分钟 = 1 个番茄");
    t.eq(r.today_tomatoes, 1, "今日番茄累计 1 个");
    t.eq(r.day, s.day, "番茄记在今天");
    t.eq(r.firstToday, true, "今日首个番茄：响应 firstToday=true");
    t.eq(r.first_today, true, "今日首个番茄：响应 first_today=true");
    t.eq(r.streak, 1, "清零后首个番茄：连续 1 天");
    t.eq(r.streak_bonus, 1, "连续 1 天：金币加成倍率 1");
    t.eq(r.coins, 20, "25 分钟首个番茄双倍金币：10×2=20");
    let p2 = await t.bot("TestPlayer");
    await p2.waitMsg(/已自动用掉 1 个番茄换 1 次复活，今日还剩 0 次复活/, 8000, 0);
    s = reviveState(t, uuid);
    t.eq(s.used, "6", "登录时自动消耗 1 次复活（扣掉 1 个番茄）");
    t.eq(s.tomatoes, "1", "今日番茄 1 个");
    t.eq(s.locked, "false", "已解锁");

    t.step("活着但剩余 0 次：主动退出再进不被卡住，也不重复扣番茄");
    await p2.quit();
    p2 = await t.bot("TestPlayer");
    await t.sleep(1800);
    t.check(!p2.msgs.some((x) => /自动用掉/.test(x.text)), "正常登录没有扣番茄提示");
    s = reviveState(t, uuid);
    t.eq(s.used, "6", "没有重复消耗");
    t.eq(s.tomatoes, "1", "番茄没变");

    t.step("剩余 0 次时再死一次：直接踢出并锁定");
    await t.server.cmd("minecraft:damage TestPlayer 100 minecraft:generic");
    const km2 = await waitKicked(p2);
    t.check(/复活次数用完了/.test(km2), `再死被踢：${km2}`);
    s = reviveState(t, uuid);
    t.eq(s.locked, "true", "锁定");
    t.eq(s.used, "6", "被踢不消耗次数");

    t.step("再离线专注 45 分钟 = 2 个番茄 → 等插件同步收到 → 登录扣 1 个，还剩 1 次");
    r = await focusOnce(t, cookie, 45);
    t.eq(r.tomatoes, 2, "45 分钟 = 2 个番茄");
    t.eq(r.today_tomatoes, 3, "今日番茄累计 3 个");
    t.eq(r.firstToday, false, "今日已有关注：不再双倍（firstToday=false）");
    t.eq(r.first_today, false, "今日已有关注：不再双倍（first_today=false）");
    t.eq(r.streak, 1, "同一天再专注：连续天数仍为 1");
    t.eq(r.streak_bonus, 1, "连续 1 天：金币加成倍率 1");
    t.eq(r.coins, 18, "45 分钟非首个番茄：45×0.4=18 金币");
    s = await waitRevive(t, uuid, (x) => x.tomatoes === "3", "插件同步收到离线 focus 事件");
    t.eq(s.locked, "true", "还没登录时保持锁定");
    t.eq(s.used, "6", "登录前不扣");
    p2 = await t.bot("TestPlayer");
    await p2.waitMsg(/已自动用掉 1 个番茄换 1 次复活，今日还剩 1 次复活/, 8000, 0);
    s = reviveState(t, uuid);
    t.eq(s.used, "7", "登录自动扣 1 次");
    t.eq(s.locked, "false", "解锁，剩余 1 次");

    t.step("拿到番茄后主菜单摘要显示剩 1 次 · 番茄 3 个");
    p2.cmd("menu");
    await p2.waitWindow(/^菜单$/);
    const rv1 = p2.findSlot(/^今日复活：剩 1 次 · 番茄 3 个$/);
    t.check(!!rv1, `主菜单摘要更新为剩 1 次 · 番茄 3 个（实际：${p2.slots().map((x) => x.name).filter((n) => /复活/.test(n)).join("、")}）`);
    t.check(/基础 5 次/.test(rv1?.lore || ""), `摘要 lore 写明基础 5 次（${rv1?.lore}）`);
    p2.closeWindow();

    t.step("用掉最后 1 次后提示用完，再死被踢");
    await die(t, p2, /消耗 1 次复活，今天的复活次数已用完/);
    s = reviveState(t, uuid);
    t.eq(s.used, "8", "已用 8 次");
    t.eq(s.locked, "false", "刚用完最后一次还活着");
    await t.server.cmd("minecraft:damage TestPlayer 100 minecraft:generic");
    const km3 = await waitKicked(p2);
    t.check(/复活次数用完了/.test(km3), `再死被踢：${km3}`);
    s = reviveState(t, uuid);
    t.eq(s.locked, "true", "锁定");

    t.step("跨日刷新：锁定状态下到了第二天，登录直接放行，昨天没用完的番茄作废");
    const today = bjDay(Date.now());
    const tomorrow = bjDay(Date.now() + DAY_MS);
    let dayLine = await t.server.cmd(`jh revive day ${tomorrow}`, /当前复活日期/, 8000);
    t.check(dayLine.includes(tomorrow) && /测试模拟/.test(dayLine), `模拟日期切到 ${tomorrow}：${dayLine}`);
    s = reviveState(t, uuid);
    t.eq(s.day, today, "离线玩家的记录还停在今天（等登录时懒重置）");
    p2 = await t.bot("TestPlayer");
    await t.sleep(1800);
    t.check(!p2.msgs.some((x) => /自动用掉/.test(x.text)), "跨日登录不扣番茄");
    s = reviveState(t, uuid);
    t.eq(s.day, tomorrow, "记录日期变成新的一天");
    t.eq(s.used, "0", "已用清零");
    t.eq(s.tomatoes, "0", "昨天没用完的番茄作废");
    t.eq(s.locked, "false", "锁定清除");
    const stNew = await p2.ask("jh revive", /每日复活 TestPlayer/, 8000);
    t.check(/今日剩余 5 次/.test(stNew.text) && /番茄 0/.test(stNew.text), `新的一天从 5 次开始：${stNew.text}`);

    t.step("切回真实日期：今天已经拿到的番茄由同步对账回来");
    const mMid = p2.mark();
    dayLine = await t.server.cmd("jh revive day auto", /当前复活日期/, 8000);
    t.check(dayLine.includes(today) && /北京时间/.test(dayLine), `切回真实日期 ${today}`);
    await p2.waitMsg(new RegExp(`新的一天（${today}）.*复活次数已刷新`), 8000, mMid);
    s = await waitRevive(t, uuid, (x) => x.day === today && x.tomatoes === "3", "同步把今天的番茄对账回来");
    t.eq(s.used, "0", "切回今天后已用 0");
    const stBack = await p2.ask("jh revive", /每日复活 TestPlayer/, 8000);
    t.check(/今日剩余 8 次/.test(stBack.text) && /番茄 3/.test(stBack.text), `基础 5 + 今天已得的 3 个番茄 = 8 次：${stBack.text}`);

    t.step("时长对应番茄数：60 分钟 = 3 个，90 分钟 = 4 个（同日累计 1+2+3+4=10）");
    let mf = p2.mark();
    r = await focusOnce(t, cookie, 60);
    t.eq(r.tomatoes, 3, "60 分钟 = 3 个番茄");
    t.eq(r.today_tomatoes, 6, "今日番茄累计 6 个");
    const msg60 = await p2.waitMsg(/完成一个 60 分钟的番茄，获得 3 个番茄.*今日复活还剩 11 次/, 12000, mf);
    t.check(!/今日首个双倍/.test(msg60.text) && !/连续/.test(msg60.text), `60 分钟非首个番茄不再提示双倍/连续加成：${msg60.text}`);
    s = await waitRevive(t, uuid, (x) => x.tomatoes === "6", "插件记下 60 分钟番茄");
    t.eq(s.used, "0", "番茄不会自动消耗");
    mf = p2.mark();
    r = await focusOnce(t, cookie, 90);
    t.eq(r.tomatoes, 4, "90 分钟 = 4 个番茄");
    t.eq(r.today_tomatoes, 10, "今日番茄累计 10 个");
    const msg90 = await p2.waitMsg(/完成一个 90 分钟的番茄，获得 4 个番茄.*今日复活还剩 15 次/, 12000, mf);
    t.check(!/今日首个双倍/.test(msg90.text) && !/连续/.test(msg90.text), `90 分钟非首个番茄同样只带复活提示：${msg90.text}`);
    s = await waitRevive(t, uuid, (x) => x.tomatoes === "10", "插件记下 90 分钟番茄");
    const stFull = await p2.ask("jh revive", /每日复活 TestPlayer/, 8000);
    t.check(/今日剩余 15 次/.test(stFull.text) && /番茄 10/.test(stFull.text) && /已用 0/.test(stFull.text), `基础 5 + 10 个番茄 = 15 次：${stFull.text}`);
    const meNow = await getMe(t, cookie);
    t.eq(meNow.today.sessions, 10, "/api/me 的 today.sessions 是今日番茄数（1+2+3+4=10）");
    t.eq(meNow.today.minutes, 440000, "/api/me 的 today.minutes 是专注分钟数（测试版放大 2000 倍：220×2000）");
    const sync = await t.worker.server("/api/server/sync", { online: [{ uuid, name: "TestPlayer", op: false }] });
    t.eq(sync.players?.[uuid]?.today_tomatoes, 10, "/api/server/sync 带上在线玩家今日番茄数");
    t.eq(sync.players?.[uuid]?.today, 440000, "/api/server/sync 的 today 仍是今日分钟数");
    t.eq(sync.players?.[uuid]?.streak, 1, "/api/server/sync 保留原 streak 字段");
    t.eq(sync.players?.[uuid]?.streak_days, 1, "/api/server/sync 带上连续天数 streak_days");
    t.eq(sync.players?.[uuid]?.streak_mult, 1, "/api/server/sync 带上当前金币倍率 streak_mult");
    t.check(sync.players?.[uuid]?.streak_next?.days === 3 && sync.players?.[uuid]?.streak_next?.need === 2 && sync.players?.[uuid]?.streak_next?.mult === 1.1, `/api/server/sync 带上下一档连续奖励（${JSON.stringify(sync.players?.[uuid]?.streak_next)}）`);
    t.check(sync.players?.[uuid]?.next_unlock === null, "/api/server/sync 满级玩家 next_unlock=null");
    t.eq(meNow.streak_days, 1, "/api/me 带上连续天数 streak_days");
    t.eq(meNow.streak_mult, 1, "/api/me 带上当前金币倍率 streak_mult");
    t.check(meNow.streak_next?.days === 3 && meNow.streak_next?.need === 2 && meNow.streak_next?.mult === 1.1, `/api/me 带上下一档连续奖励（${JSON.stringify(meNow.streak_next)}）`);
    t.check(meNow.next_unlock === null, "/api/me 满级玩家没有下一级解锁（next_unlock=null）");
    const rvApi = await t.worker.server("/api/server/revive", { uuid, name: "TestPlayer" });
    t.check(rvApi.ok && rvApi.today_tomatoes === 10 && rvApi.day === today, `登录核对接口返回今日番茄数和日期（${JSON.stringify(rvApi)}）`);

    t.step("保命道具不消耗复活：不死图腾挡下的死亡不扣次数");
    await t.server.cmd("minecraft:item replace entity TestPlayer weapon.offhand with minecraft:totem_of_undying");
    await t.sleep(300);
    await t.server.cmd("minecraft:damage TestPlayer 100 minecraft:generic");
    await t.sleep(1800);
    t.check(!p2.bot.ended && !p2.kicked, "图腾救活了玩家");
    t.check(!p2.msgs.some((x) => /消耗 1 次复活/.test(x.text)), "图腾保命没有提示消耗复活");
    s = reviveState(t, uuid);
    t.eq(s.used, "0", "图腾保命不扣复活次数");
    await t.server.cmd("minecraft:item replace entity TestPlayer weapon.offhand with minecraft:air");
    await t.sleep(500);

    t.step("真正死亡仍消耗 1 次：今日剩余 14 次");
    await die(t, p2, /消耗 1 次复活，今日还剩 14 次/);
    s = reviveState(t, uuid);
    t.eq(s.used, "1", "真实死亡消耗 1 次");

    t.step("普通玩家不能看别人状态、不能重置或改日期");
    const noOther = await p2.ask("jh revive status Hachimew", /只有管理员能看别人的复活状态/, 8000);
    t.check(/只有管理员/.test(noOther.text), "普通玩家不能看别人状态");
    const noReset = await p2.ask("jh revive reset all", /只有管理员能用/, 8000);
    t.check(/只有管理员能用/.test(noReset.text), "普通玩家不能用 reset");
    const noDay = await p2.ask("jh revive day auto", /只有管理员能用/, 8000);
    t.check(/只有管理员能用/.test(noDay.text), "普通玩家不能用 day");

    t.step("管理员复活标签：列出在线玩家状态，重置单人/全部都要二次确认");
    const h = await t.bot("Hachimew");
    const hUuid = offlineUuid("Hachimew");
    await resetPlayer(t, "Hachimew");
    await adminOn(t, h);
    // 切到明天避开网页每 5 秒对账把今日番茄写回，方便直接核对 revives.yml 的重置结果
    const day2 = bjDay(Date.now() + DAY_MS);
    await t.server.cmd(`jh revive day ${day2}`, /当前复活日期/, 8000);
    await die(t, p2, /消耗 1 次复活，今日还剩 4 次/);
    await die(t, h, /消耗 1 次复活，今日还剩 4 次/);
    h.cmd("menu");
    await h.waitWindow(/^菜单$/);
    t.check(!!h.findSlot(/^今日复活：剩 4 次 · 番茄 0 个$/), "管理员主菜单也显示今日复活摘要");
    await h.click(/^管理员$/);
    await h.waitWindow(/^管理员/);
    await h.click(/^复活$/);
    await h.waitWindow(/^管理员 · 复活$/);
    const pHead = h.findSlot(/^TestPlayer$/);
    t.check(!!pHead, "复活标签列出在线玩家 TestPlayer");
    t.check(/今日剩余 4 次/.test(pHead?.lore || "") && /番茄 0 个/.test(pHead?.lore || "") && /已用 1 次/.test(pHead?.lore || "")
      && /未锁定/.test(pHead?.lore || ""), `TestPlayer 头部显示剩余/番茄/已用/未锁定（${pHead?.lore}）`);
    const hHead = h.findSlot(/^Hachimew$/);
    t.check(!!hHead && /今日剩余 4 次/.test(hHead.lore) && /已用 1 次/.test(hHead.lore), `Hachimew 头部也显示已用 1 次（${hHead?.lore}）`);

    let before = reviveState(t, uuid);
    t.eq(before.used, "1", "重置前 TestPlayer 已用 1 次");
    await h.click(/^TestPlayer$/);
    await h.waitWindow(/^重置 TestPlayer 的今日复活状态？$/);
    t.eq(reviveState(t, uuid).used, "1", "打开确认框时还没有改 revives.yml");
    await h.click(/^取消$/);
    await h.waitWindow(/^管理员 · 复活$/);
    t.eq(reviveState(t, uuid).used, "1", "取消后状态不变");

    const resetMark = h.mark();
    await h.click(/^TestPlayer$/);
    await h.waitWindow(/^重置 TestPlayer 的今日复活状态？$/);
    await h.click(/^确定$/);
    await h.waitMsg(/已重置 TestPlayer 的今日复活状态/, 8000, resetMark);
    s = reviveState(t, uuid);
    t.eq(s.used, "0", "菜单重置单人后 used 清零");
    t.eq(s.tomatoes, "0", "菜单重置单人后 tomatoes 清零");
    t.eq(s.locked, "false", "菜单重置单人后 locked=false");
    await h.waitWindow(/^管理员 · 复活$/);
    const pHeadReset = h.findSlot(/^TestPlayer$/);
    t.check(/今日剩余 5 次/.test(pHeadReset?.lore || "") && /已用 0 次/.test(pHeadReset?.lore || ""),
      `重置后头部刷新为剩 5 次、已用 0 次（${pHeadReset?.lore}）`);

    await die(t, p2, /消耗 1 次复活，今日还剩 4 次/);
    t.eq(reviveState(t, uuid).used, "1", "再死一次后 TestPlayer 已用 1 次");
    await p2.quit();
    t.eq(reviveState(t, uuid).used, "1", "TestPlayer 下线后已用记录保留（离线记录也要被重置全部清掉）");
    await h.click(/^重置全部今日复活$/);
    await h.waitWindow(/^重置所有人的今日复活状态（包括离线记录）？$/);
    before = reviveState(t, uuid);
    t.eq(before.used, "1", "打开重置全部确认框时状态没变");
    await h.click(/^取消$/);
    await h.waitWindow(/^管理员 · 复活$/);
    t.eq(reviveState(t, uuid).used, "1", "取消重置全部后离线记录不变");

    const allMark = h.mark();
    await h.click(/^重置全部今日复活$/);
    await h.waitWindow(/^重置所有人的今日复活状态（包括离线记录）？$/);
    await h.click(/^确定$/);
    await h.waitMsg(/已重置所有人的今日复活状态/, 8000, allMark);
    const all = reviveAll(t);
    t.check(Object.keys(all).length >= 2, `revives.yml 里有多个玩家记录（${Object.keys(all).length} 个）`);
    t.check(!!all[uuid] && all[uuid].used === "0" && all[uuid].tomatoes === "0" && all[uuid].locked === "false",
      `离线的 TestPlayer 也被全量重置清零（${JSON.stringify(all[uuid])}）`);
    t.check(!!all[hUuid] && all[hUuid].used === "0" && all[hUuid].tomatoes === "0" && all[hUuid].locked === "false",
      `Hachimew 全量重置后清零（${JSON.stringify(all[hUuid])}）`);
    for (const [k, v] of Object.entries(all))
      t.check(v.used === "0" && v.tomatoes === "0" && v.locked === "false", `全部记录清零 ${v.name || k}（${JSON.stringify(v)}）`);
    await h.waitWindow(/^管理员 · 复活$/);
    h.closeWindow();

    t.step("命令兼容：切回真实日期后 /jh revive、/jh revive status、/jh revive reset 仍正常");
    p2 = await t.bot("TestPlayer");
    await t.server.cmd("jh revive day auto", /当前复活日期/, 8000);
    const stSelf = await p2.ask("jh revive", /每日复活 TestPlayer/, 8000);
    t.check(/今日剩余 \d+ 次/.test(stSelf.text) && /基础 5 \+ 番茄 \d+ − 已用 \d+/.test(stSelf.text), `/jh revive 正常（${stSelf.text}）`);
    const stStatus = await h.ask("jh revive status TestPlayer", /每日复活 TestPlayer/, 8000);
    t.check(/今日剩余 \d+ 次/.test(stStatus.text), `/jh revive status 正常（${stStatus.text}）`);
    await t.server.cmd("jh revive reset TestPlayer", /已重置 TestPlayer 的今日复活状态/, 8000);
    s = reviveState(t, uuid);
    t.eq(s.used, "0", "/jh revive reset 仍能清空今日已用次数");
    await adminOff(t, h);
    await h.quit();

    await t.server.cmd("minecraft:gamerule doMobSpawning true").catch(() => {});
    await t.server.cmd("jh revive reset all", /已重置所有人的今日复活状态/, 8000).catch(() => {});
    await resetPlayer(t, "TestPlayer");
  },
};
