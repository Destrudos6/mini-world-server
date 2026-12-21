// 网页（本地 wrangler dev 跑的真 worker.js + app.html，Playwright 无界面浏览器）：
// 注册（游戏里机器人点确认）→ 登录 → 默认「专注」页 → 开始/结束专注（升级、游戏里收到提示）
// → 切到「游戏」页商店下单（游戏里到货），刷新/浏览器前进后退都记得当前页，弹窗开着后退自动关
// → 退出登录清掉网址标记、重新登录回专注页和商店标签 → 管理员登录看管理页、滚动、改数值
// → 手机尺寸（专注页和游戏页）→ 配置加载失败页和重试 → 资源包下载接口。每步截图。
// 最后直接调 Worker 接口：board 只显示未到期会话（过期 running 仍能结算）、sync 事件按在线过滤且在线优先；
// earn/charge 带 rid 幂等与无 rid 兼容、Boss cap=100。
import { chromium } from "playwright";
import { offlineUuid, sha1, sleep } from "../harness/util.mjs";
import { resetPlayer, setLevel, waitWebPlayer } from "./_lib.mjs";

const PW = "test-pass-123";

/** 直接调 Worker 的网页 POST 接口（不走浏览器；cookie 可选） */
async function postWeb(t, path, body, cookie) {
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

/** 等插件刚同步完一轮（接下来几秒插件不会处理事件，造的事件夹具不会被抢先确认） */
async function waitFreshSync(t, timeout = 20000) {
  const t0 = Date.now();
  while (Date.now() - t0 < timeout) {
    const st = await t.worker.get("/api/status");
    if (st.ago_sec === 0) return;
    await sleep(150);
  }
  throw new Error("/api/status 的 ago_sec 一直不是 0（插件没在同步？）");
}

/** 网页注册：网页提交 → 游戏聊天里出现可点的确认 → 机器人点（执行 /web confirm <token>）→ 网页登录 */
async function registerAndLogin(t, browser, bot) {
  const ctx = await browser.newContext({ viewport: { width: 1280, height: 860 }, locale: "zh-CN" });
  const page = await ctx.newPage();
  page.on("pageerror", (e) => t.trace(`网页脚本出错：${e.message}`));
  page.on("dialog", (d) => d.accept());
  await page.goto(t.worker.url + "/");
  await page.waitForSelector("#au-name");
  await page.click("text=注册");
  await page.fill("#au-name", bot.name);
  await page.fill("#au-pw", PW);
  await page.fill("#au-pw2", PW);
  const m = bot.mark();
  await page.click("button[type=submit]");
  const ask = await bot.waitMsg(/有人在网页上用你的游戏 ID 注册/, 15000, m);
  const raw = JSON.stringify(ask.json?.json ?? ask.json);
  const token = (raw.match(/\/web confirm ([a-z0-9]+)/) || [])[1];
  t.check(token, `${bot.name} 在游戏里收到了带确认按钮的消息`);
  const m2 = bot.cmd(`web confirm ${token}`); // 等于在聊天里点「是我，确认」
  await bot.waitMsg(/网页账号已确认/, 10000, m2);
  await page.goto(t.worker.url + "/");
  await page.waitForSelector("#au-name");
  if (await page.locator("#au-pw2").count()) await page.click("text=登录");
  await page.fill("#au-name", bot.name);
  await page.fill("#au-pw", PW);
  await page.click("button[type=submit]");
  await page.waitForSelector("#who b", { timeout: 10000 });
  return { ctx, page };
}

export default {
  title: "网页：注册登录、专注、商店、管理页、资源包接口",
  timeout: 300000,
  async run(t) {
    const p = await t.bot("TestPlayer");
    const h = await t.bot("Hachimew");
    await resetPlayer(t, "TestPlayer");
    await setLevel(t, p, 0);
    await t.worker.admin("hours", "TestPlayer", 0, "set");
    // 网页数据跨剧本保留：前面的剧本（09 月相道具）给 TestPlayer 发过全图飞行券，先清掉，商店顶部才只会有一张券
    await t.worker.admin("fly_claim", "TestPlayer", 0, "set");
    await t.worker.admin("fly_global", "TestPlayer", 0, "set");
    await waitWebPlayer(t, "Hachimew");
    let browser;
    try {
      browser = await chromium.launch();
    } catch (e) {
      throw new Error("Playwright 浏览器起不来（没装？run.sh 会自动装；Actions 要 npx playwright install --with-deps chromium-headless-shell）：" + e.message);
    }
    try {
      t.step("未登录首页");
      const anon = await browser.newPage({ viewport: { width: 1280, height: 860 } });
      await anon.goto(t.worker.url + "/");
      await anon.waitForSelector("#au-name");
      await anon.screenshot({ path: t.screen("web-01-login", "未登录首页：标题「迷你世界」、游戏 ID/密码输入框、登录按钮、新手攻略链接；黑白简洁，中文正常显示") });
      await anon.close();

      t.step("TestPlayer 在网页注册 → 游戏里确认 → 登录（默认停在「专注」页）");
      const { page } = await registerAndLogin(t, browser, p);
      const reqs = [];
      page.on("request", (r) => { try { const u = new URL(r.url()); if (u.pathname.startsWith("/api/")) reqs.push(u.pathname); } catch {} });
      t.check(/TestPlayer/.test(await page.locator("#who").innerText()), "右上角显示了玩家名和金币");
      await page.waitForSelector(".clock");
      t.eq(await page.locator(".nav button.on").innerText(), "专注", "登录后默认停在「专注」页");
      t.eq(await page.locator(".tabs").count(), 0, "专注页没有商店标签和商品");
      t.eq(await page.locator(".stats").count(), 0, "专注页没有旧的 4 格统计");
      t.eq((await page.locator(".seg button").allInnerTexts()).join(","), "25,45,60,90", "专注页有 25/45/60/90 四个时长选项");
      t.check(/25 分钟 = 1 个番茄.*45 = 2.*60 = 3.*90 = 4/.test(await page.locator(".tnote").innerText()), "时长下面写明 25/45/60/90 分钟 = 1/2/3/4 个番茄");
      t.check(/今天 \d+ 分钟/.test(await page.locator(".clabel").innerText()), "番茄钟下面显示今日专注（今天 X 分钟 · N 个番茄）");
      const foot = await page.locator(".level.foot").innerText();
      t.check(/Lv\.0/.test(foot) && foot.includes("累计") && foot.includes("连续"), "专注页底部显示等级进度、累计小时和连续天数");
      await page.screenshot({ path: t.screen("web-02-home", "登录后默认「专注」页：番茄钟（25/45/60/90 选项、在做什么输入框、开始按钮）、今日专注，下面等级进度和累计小时/连续天数；页面底部「专注 / 游戏」两个切换按钮；没有商店和统计格子"), fullPage: false });

      t.step("开始专注（测试版网页可以选 0.1 分钟）→ 计时结束自动结算 → 升到 Lv.1");
      const m = p.mark();
      reqs.length = 0;
      await page.evaluate(() => setPreset(0.1));
      await page.click("button:has-text('开始')");
      await page.waitForSelector(".zen #clock", { timeout: 8000 });
      t.eq(await page.locator(".nav").count(), 0, "专注沉浸页里底部「专注 / 游戏」切换藏起来");
      await page.screenshot({ path: t.screen("web-03-focus", "专注沉浸页：大号倒计时、进度条、一句励志语录、全屏/放弃按钮；其他内容（含底部切换）都藏起来") });
      await p.waitMsg(/完成一个 .* 分钟的番茄/, 30000, m);
      await p.waitMsg(/TestPlayer 升到了 .*Lv\.1/, 15000, m);
      await page.waitForSelector("text=升级了", { timeout: 15000 });
      await page.screenshot({ path: t.screen("web-04-levelup", "升级弹窗：「升级了」「Lv.1 初开书卷」和奖励说明、「好」按钮") });
      await page.click("button:has-text('好')");
      await page.waitForSelector(".clock");
      t.check(reqs.includes("/api/focus/start") && reqs.includes("/api/focus/finish"), "开始/结算专注调用了接口");
      t.check(!reqs.includes("/api/config") && !reqs.includes("/api/board"), "开始/完成专注只刷新 /api/me，不重拉配置和排行榜");
      t.eq(await page.evaluate(() => quoteT), null, "离开专注后清掉语录定时器");
      const me = await t.worker.player("TestPlayer");
      t.check(me.level === 1 && me.hours >= 3, `网页数据：Lv.${me.level}，${me.hours} 小时`);
      t.eq(await page.locator(".nav button.on").innerText(), "专注", "结算后回到「专注」页");

      t.step("底部切到「游戏」页 → 商店下单 → 游戏里到货");
      await t.worker.admin("coins", "TestPlayer", 500, "set");
      await t.worker.admin("fly_claim", "TestPlayer", 1, "set");
      await page.reload();
      await page.waitForSelector("#who b");
      t.eq(await page.locator(".tabs").count(), 0, "刷新后还在「专注」页");
      t.eq(await page.locator(".tickets").count(), 0, "有飞行券时专注页也不显示飞行券（飞行券在游戏页商店顶部）");
      reqs.length = 0;
      await page.click(".nav button:has-text('游戏')");
      await page.waitForSelector(".tabs");
      await page.waitForTimeout(200);
      t.check(!reqs.includes("/api/board"), "切到游戏页（商店）不拉排行榜");
      t.eq(await page.locator(".nav button.on").innerText(), "游戏", "点「游戏」切到游戏页");
      t.eq(await page.locator(".clock").count(), 0, "游戏页不显示番茄钟");
      t.eq(await page.locator(".stats").count(), 0, "没有旧的 4 格统计");
      await page.waitForSelector(".tickets button");
      t.check(/领地飞行券 ×1/.test(await page.locator(".tickets").innerText()), "飞行券在商店页顶部显示「用一张」");
      t.eq(await page.locator(".tickets button:has-text('用一张')").count(), 1, "飞行券旁边有「用一张」按钮");
      await page.screenshot({ path: t.screen("web-05-game", "游戏页：顶部标签（商店/排行/记录/等级/攻略）、商店分类和商品格子；底部「专注 / 游戏」切换；没有番茄钟、统计格子和等级进度"), fullPage: false });
      await page.goBack();
      await page.waitForSelector(".clock");
      t.eq(await page.locator(".nav button.on").innerText(), "专注", "浏览器后退回到「专注」页");
      await page.goForward();
      await page.waitForSelector(".tabs");
      t.eq(await page.locator(".nav button.on").innerText(), "游戏", "浏览器前进回到「游戏」页");
      await page.reload();
      await page.waitForSelector(".cats button");
      t.eq(await page.locator(".nav button.on").innerText(), "游戏", "刷新后还在「游戏」页（网址记住了当前页）");
      await t.worker.admin("level", "TestPlayer", 16, "set");
      await page.reload();
      await page.waitForSelector(".cats button");
      t.check(/商店折扣 9 折/.test(await page.locator("#page p.note").last().innerText()), "商店底部显示「商店折扣 9 折」（Lv.16 起）");
      await t.worker.admin("level", "TestPlayer", 1, "set");
      await page.reload();
      await page.waitForSelector(".cats button");
      t.check(!/商店折扣/.test(await page.locator("#page p.note").last().innerText()), "Lv.1 时商店底部不显示折扣");
      await page.click(".cats button:has-text('建材')");
      const buy = page.locator(".item:not(.lock) button:has-text('购买')").first();
      const itemName = await page.locator(".item:not(.lock) .n").first().innerText();
      await buy.click();
      await page.waitForSelector(".modal .qty");
      await page.screenshot({ path: t.screen("web-05-buy-dialog", `购买弹窗：商品图标、名字「${itemName}」、−/+ 数量、价格和余额、购买按钮`) });
      const m2 = p.mark();
      await page.click("#mbox button:has-text('购买')");
      await p.waitMsg(/商城到货/, 15000, m2);
      const after = await t.worker.player("TestPlayer");
      t.check(after.coins < 500, `扣了金币（剩 ${after.coins}）`);
      await page.screenshot({ path: t.screen("web-06-shop", "商店页（游戏页的「商店」标签）：分类按钮、商品格子（图标、名字、数量、价格、购买/Lv.X 解锁），底部「专注 / 游戏」切换"), fullPage: false });
      await buy.click();
      await page.waitForSelector(".modal .qty");
      await page.goBack();
      await page.waitForSelector(".clock");
      t.eq(await page.locator(".modal.on").count(), 0, "购买弹窗开着时按浏览器后退：回到专注页，弹窗一起关掉");
      await page.goForward();
      await page.waitForSelector(".tabs");
      t.eq(await page.locator(".modal.on").count(), 0, "前进回游戏页后弹窗不会自己冒出来");
      await page.click(".nav button:has-text('专注')");
      await page.waitForSelector(".clock");
      t.eq(await page.locator(".nav button.on").innerText(), "专注", "还能从商店切回「专注」页");

      t.step("网页商店：新商品附魔金苹果、不死图腾和图标（含盾牌）");
      for (const id of ["shield", "enchanted_golden_apple", "totem_of_undying", "iron_shovel", "stone_axe", "stone_hoe", "oak_log", "bread", "torch", "diamond_sword", "enchanted_book"]) {
        const r = await fetch(`${t.worker.url}/icons/${id}.png`);
        const buf = Buffer.from(await r.arrayBuffer());
        t.check(r.status === 200 && /image\/png/.test(r.headers.get("content-type") || "") && buf.length > 200 && buf[0] === 0x89 && buf[1] === 0x50,
          `/icons/${id}.png 返回正常 PNG（状态 ${r.status}，${buf.length} 字节）`);
      }
      await t.worker.admin("coins", "TestPlayer", 1000, "set");
      await page.click(".nav button:has-text('游戏')");
      await page.waitForSelector(".cats button");
      await page.reload();
      await page.waitForSelector(".cats button");
      const cardOf = (name) => page.locator(".item", { hasText: name }).first();
      const imgLoaded = async (loc) => {
        await loc.scrollIntoViewIfNeeded();
        const src = await loc.getAttribute("src");
        await page.waitForFunction((s) => { const im = [...document.images].find((i) => i.src.includes(s)); return im && im.complete && im.naturalWidth > 0; }, src, { timeout: 15000 }).catch(() => {});
        return loc.evaluate((im) => im.complete && im.naturalWidth > 0);
      };
      const buyCard = async (display, itemId, price, iconId) => {
        const card = cardOf(display);
        await card.waitFor({ timeout: 8000 });
        t.check((await card.innerText()).includes(`${price} 金币`), `网页商店「${display}」标价 ${price} 金币`);
        const src = await card.locator("img").getAttribute("src");
        t.check(src.includes(`/icons/${iconId}.png`), `「${display}」使用图标 ${iconId}.png（实际 ${src}）`);
        t.check(await imgLoaded(card.locator("img")), `「${display}」图标加载成功（不是破图）`);
        const before = p.inventory().filter((i) => i.item === itemId).reduce((n, i) => n + i.count, 0);
        const beforeCoins = (await t.worker.player("TestPlayer")).coins;
        const bm = p.mark();
        await card.locator("button:has-text('购买')").click();
        await page.waitForSelector(".modal .qty");
        t.check((await page.locator("#mbox").innerText()).includes(`${price} 金币`), `「${display}」购买弹窗显示 ${price} 金币`);
        await page.click("#mbox button:has-text('购买')");
        await p.waitMsg(/商城到货/, 15000, bm);
        await t.sleep(800);
        const after = p.inventory().filter((i) => i.item === itemId).reduce((n, i) => n + i.count, 0);
        t.eq(after - before, 1, `游戏背包多了一个「${display}」`);
        t.eq((await t.worker.player("TestPlayer")).coins, beforeCoins - price, `「${display}」扣金币正确`);
      };
      await page.locator(".cats button", { hasText: /^食物农牧$/ }).click();
      await buyCard("附魔金苹果", "enchanted_golden_apple", 120, "enchanted_golden_apple");
      await page.locator(".cats button", { hasText: /^装备$/ }).click();
      const totemImg = cardOf("不死图腾").locator("img");
      t.check(await imgLoaded(totemImg), "「不死图腾」图标加载成功（不是破图）");
      const shieldCard = cardOf("盾牌");
      await shieldCard.waitFor({ timeout: 8000 });
      const shieldSrc = await shieldCard.locator("img").getAttribute("src");
      t.check(shieldSrc.includes("/icons/shield.png"), `「盾牌」使用图标 shield.png（实际 ${shieldSrc}）`);
      t.check(await imgLoaded(shieldCard.locator("img")), "「盾牌」图标加载成功（不再是破图）");
      await page.screenshot({ path: t.screen("web-06b-shop-icons", "装备分类：不死图腾（360 金币）和盾牌（1 金币）卡片，图标都正常显示") });
      await buyCard("不死图腾", "totem_of_undying", 360, "totem_of_undying");
      await page.click(".nav button:has-text('专注')");
      await page.waitForSelector(".clock");

      t.step("接口：/api/me、资源包下载");
      const meApi = await page.evaluate(async () => (await fetch("/api/me")).json());
      t.eq(meApi.name, "TestPlayer", "/api/me 返回自己");
      t.eq(meApi.today.sessions, 1, "测试版 0.1 分钟也算 1 个番茄（/api/me 的 today.sessions）");
      t.eq(meApi.today.minutes, 200, "测试版专注时长仍按 2000 倍放大（0.1 分钟 = 200 分钟）");
      const earn = (kind, amount) => t.worker.server("/api/server/earn", { uuid: meApi.uuid, name: meApi.name, kind, amount });
      const b0 = await earn("boss", 1);
      const bossBase = b0.today;
      const b1 = await earn("boss", 40);
      const expBoss = Math.min(100 - bossBase, 40);
      t.check(b1.granted === expBoss && b1.today === bossBase + expBoss, `打 Boss 掉金币：本次 +${b1.granted}，今日 Boss 累计 ${b1.today}（today 是当日 Boss 所得，不是打怪数）`);
      t.eq(b1.cap, 100, "Boss 掉金币返回 cap=100");
      const toCap = 100 - b1.today;
      const b2 = toCap > 0 ? await earn("boss", Math.min(5000, toCap)) : b1;
      t.eq(b2.today, 100, "Boss 每日上限 100");
      t.eq(b2.cap, 100, "Boss 到上限时返回 cap=100");
      const b3 = await earn("boss", 50);
      t.check(b3.granted === 0 && b3.today === 100 && b3.coins === b2.coins, "Boss 到上限后不再给金币，today 保持 100");
      t.eq(b3.cap, 100, "Boss 到上限后 cap 仍是 100");
      const m0 = await earn("mob", 5);
      const mobBase = m0.today;
      const m1 = await earn("mob", 100);
      const expMob = Math.min(20 - mobBase, 100);
      t.check(m1.granted === expMob && m1.today === mobBase + expMob && m1.cap === 20, `打怪掉金币：本次 +${m1.granted}，今日打怪累计 ${m1.today}，上限 20`);

      t.step("接口：/api/server/earn 带 rid 幂等、无 rid 兼容；/api/server/charge 带 rid 幂等");
      const RIDN = "Rid" + Math.random().toString(36).slice(2, 8);
      const RIDW = { uuid: offlineUuid(RIDN), name: RIDN };
      t.check((await t.worker.server("/api/server/revive", RIDW)).ok, `${RIDN} 已建玩家`);
      const earnR = (body) => t.worker.server("/api/server/earn", { ...RIDW, ...body });
      const ridE = "earn-" + Date.now();
      const er1 = await earnR({ kind: "mob", amount: 7, rid: ridE });
      t.check(er1.ok && er1.granted === 7 && er1.today === 7 && er1.coins === 7 && er1.cap === 20, "带新 rid 的 earn 正常加币");
      const er2 = await earnR({ kind: "mob", amount: 7, rid: ridE });
      t.check(er2.ok && er2.granted === 7 && er2.today === 7 && er2.coins === 7 && er2.cap === 20, "同 rid 重放返回原 granted、当前 today/coins/cap，不再加币");
      const er3 = await earnR({ kind: "mob", amount: 5 });
      t.check(er3.ok && er3.granted === 5 && er3.today === 12 && er3.coins === 12 && er3.cap === 20, "不带 rid 的 earn 保持旧行为（每次都加）");
      const er4 = await earnR({ kind: "mob", amount: 7, rid: ridE });
      t.check(er4.ok && er4.granted === 7 && er4.today === 12 && er4.coins === 12 && er4.cap === 20, "之后重放旧 rid 仍返回原 granted，today/coins 是当前值");
      const er5 = await t.worker.server("/api/server/earn", { uuid: offlineUuid(RIDN + "b"), name: RIDN + "b", kind: "mob", amount: 7, rid: ridE });
      t.check(er5.status === 409 && !!er5.error, "同 rid 换玩家被拒（409）");
      const erBad = await earnR({ kind: "mob", amount: 7, rid: "bad rid!" });
      t.check(erBad.status === 400 && !!erBad.error, "rid 格式不对返回 400");
      await t.worker.admin("coins", RIDN, 100, "set");
      const chg = (body) => t.worker.server("/api/server/charge", { ...RIDW, ...body });
      const ridC = "charge-" + Date.now();
      const cr1 = await chg({ amount: 10, reason: "回血", rid: ridC });
      t.check(cr1.ok && cr1.coins === 90, "带新 rid 的 charge 扣一次金币");
      const cr2 = await chg({ amount: 10, reason: "回血", rid: ridC });
      t.check(cr2.ok && cr2.coins === 90, "同 rid 重放返回当前 coins，不再重复扣");
      t.eq((await t.worker.player(RIDN)).coins, 90, "同 rid 重放后金币仍是 90");
      const cr3 = await chg({ amount: 5, reason: "回血" });
      t.check(cr3.ok && cr3.coins === 85, "不带 rid 的 charge 保持旧行为（再扣 5）");
      const ridFail = "charge-fail-" + Date.now();
      const crF = await chg({ amount: 1000, reason: "回血", rid: ridFail });
      t.check(!!crF.error && !crF.ok, "金币不够时 charge 业务失败");
      await t.worker.admin("coins", RIDN, 2000, "set");
      const crF2 = await chg({ amount: 1000, reason: "回血", rid: ridFail });
      t.check(crF2.ok && crF2.coins === 1000, "业务失败不记 rid：补够金币后同 rid 正常扣款");
      const sha = (await (await fetch(t.worker.url + "/pack.sha1")).text()).trim();
      const zip = Buffer.from(await (await fetch(`${t.worker.url}/pack.zip?v=${sha}`)).arrayBuffer());
      t.eq(sha1(zip), sha, "/pack.zip 的内容和 /pack.sha1 一致");

      t.step("退出登录清掉网址里的页面标记 → 重新登录回到「专注」页和「商店」标签");
      await page.click(".nav button:has-text('游戏')");
      await page.waitForSelector("#shopq");
      reqs.length = 0;
      await page.fill("#shopq", "钻石");
      await page.click(".tabs button:has-text('排行')");
      await page.waitForSelector(".tabs button.on:has-text('排行')");
      await page.waitForSelector("#page .row");
      t.check(reqs.includes("/api/board") && !reqs.includes("/api/config"), "点「排行」才拉 /api/board，不重拉配置");
      t.check(/TestPlayer/.test(await page.locator("#page").innerText()), "排行榜显示了 TestPlayer");
      await page.click("#who button:has-text('退出')");
      await page.waitForSelector("#au-name");
      t.eq(await page.evaluate(() => location.hash), "", "退出后网址里的 #game 被清掉");
      await page.goBack();
      await page.waitForFunction(() => location.hash === "#focus");
      await page.goBack();
      await page.waitForFunction(() => location.hash === "#game");
      t.eq(await page.locator(".nav").count(), 0, "未登录时后退到旧记录也不显示底部切换");
      await page.fill("#au-name", "TestPlayer");
      await page.fill("#au-pw", PW);
      await page.click("button[type=submit]");
      await page.waitForSelector("#who b", { timeout: 10000 });
      await page.waitForSelector(".clock");
      t.eq(await page.locator(".nav button.on").innerText(), "专注", "网址停在 #game 时登录也回到「专注」页");
      t.eq(await page.evaluate(() => location.hash), "", "登录后网址里的 #game 也被清掉");
      await page.click(".nav button:has-text('游戏')");
      await page.waitForSelector("#shopq");
      t.eq(await page.locator(".tabs button.on").innerText(), "商店", "重新登录后游戏页回到「商店」标签（不会停在上一次的排行）");
      t.eq(await page.inputValue("#shopq"), "", "上一次的搜索词不残留");

      t.step("管理员 Hachimew 登录 → 游戏页 → 管理页（标签、滚动、改数值）");
      const admin = await registerAndLogin(t, browser, h);
      const ap = admin.page;
      await ap.click(".nav button:has-text('游戏')");
      await ap.waitForSelector(".tabs");
      await ap.click(".tabs button:has-text('管理')");
      await ap.waitForSelector("#a_who");
      await ap.screenshot({ path: t.screen("web-07-admin", "管理页顶部：玩家下拉框，等级/专注小时/金币/飞行券的输入框和「设为」按钮，快捷按钮") });
      await ap.selectOption("#a_who", "TestPlayer");
      await ap.fill("#v_coins", "777");
      await ap.click(".arow:has(#v_coins) button:has-text('设为')");
      await ap.waitForTimeout(1500);
      t.eq((await t.worker.player("TestPlayer")).coins, 777, "管理页把 TestPlayer 的金币设成 777");
      await ap.mouse.wheel(0, 3000);
      await ap.waitForTimeout(500);
      t.check(await ap.locator("button:has-text('重置服务器密钥')").isVisible(), "滚到底能看到「重置服务器密钥」");
      await ap.screenshot({ path: t.screen("web-08-admin-bottom", "管理页滚到底：清零下单次数、重置这个玩家、重置服务器密钥（只截图，不点）") });
      for (const [tab, file, expect] of [["排行", "web-09-board", "排行榜：玩家名、等级、专注小时"], ["等级", "web-10-levels", "等级表：40 级名称、门槛小时、奖励，自己的等级高亮"], ["攻略", "web-11-guide", "攻略页：分节的中文说明"]]) {
        await ap.click(`.tabs button:has-text('${tab}')`);
        if (tab === "排行") await ap.waitForSelector("#page .row");
        await ap.waitForTimeout(600);
        await ap.screenshot({ path: t.screen(file, expect) });
      }
      t.step("手机尺寸");
      const mob = await browser.newContext({ viewport: { width: 390, height: 844 }, deviceScaleFactor: 2, storageState: await admin.ctx.storageState() });
      const mp = await mob.newPage();
      await mp.goto(t.worker.url + "/");
      await mp.waitForSelector("#who b");
      await mp.screenshot({ path: t.screen("web-12-mobile", "手机竖屏专注页：番茄钟、等级进度、底部「专注 / 游戏」切换；内容不溢出、按钮不挤在一起、字不截断") });
      await mp.click(".nav button:has-text('游戏')");
      await mp.waitForSelector(".tabs");
      await mp.screenshot({ path: t.screen("web-13-mobile-game", "手机竖屏游戏页：顶部标签（商店/排行/记录/等级/攻略/管理）和商店内容、底部「专注 / 游戏」切换；内容不溢出、字不截断") });

      t.step("配置加载失败：显示提示和重试按钮，登录页也能用，无脚本错误");
      const failAnon = await browser.newPage({ viewport: { width: 1280, height: 860 } });
      const anonErrs = [];
      failAnon.on("pageerror", (e) => anonErrs.push(e.message));
      await failAnon.route("**/api/config*", (r) => r.abort());
      await failAnon.goto(t.worker.url + "/");
      await failAnon.waitForSelector("text=配置加载失败");
      t.check(await failAnon.locator("button:has-text('重试')").isVisible(), "未登录时配置加载失败也显示提示和重试按钮");
      t.check(await failAnon.locator("#au-name").isVisible(), "配置失败时登录表单仍可用");
      t.eq(anonErrs.length, 0, "配置失败（fetch 抛错）页面没有脚本错误");
      await failAnon.screenshot({ path: t.screen("web-14-config-fail", "配置加载失败：登录页上有红色「配置加载失败，请检查网络后重试」提示和「重试」按钮，登录表单仍显示，没有白屏") });
      await failAnon.unroute("**/api/config*");
      await failAnon.click("button:has-text('重试')");
      await failAnon.waitForSelector("text=新手攻略", { timeout: 10000 });
      t.check(!(await failAnon.locator("text=配置加载失败").count()), "点重试后配置恢复，攻略链接出现");
      await failAnon.close();

      const failIn = await admin.ctx.newPage();
      const inErrs = [];
      failIn.on("pageerror", (e) => inErrs.push(e.message));
      await failIn.route("**/api/config*", (r) => r.fulfill({ status: 200, contentType: "text/html", body: "<html>gateway error</html>" }));
      await failIn.goto(t.worker.url + "/");
      await failIn.waitForSelector("text=配置加载失败");
      t.check(await failIn.locator("button:has-text('重试')").isVisible(), "已登录时配置失败显示重试按钮");
      t.eq(await failIn.locator("#au-name").count(), 0, "已登录时配置失败显示独立失败页（不是登录表单）");
      await failIn.unroute("**/api/config*");
      await failIn.route("**/api/config*", (r) => r.fulfill({ status: 200, contentType: "application/json", body: JSON.stringify({ error: "配置坏了" }) }));
      await failIn.reload();
      await failIn.waitForSelector("text=配置加载失败");
      t.eq(inErrs.length, 0, "非 JSON / {error} 配置都不报脚本错误");
      await failIn.unroute("**/api/config*");
      await failIn.click("button:has-text('重试')");
      await failIn.waitForSelector(".clock", { timeout: 10000 });
      t.check(!(await failIn.locator("text=配置加载失败").count()), "重试后已登录页面恢复正常");
      await failIn.close();

      t.step("接口：/api/board 的「正在专注」只显示未到期的会话，过期会话仍能正常结算");
      // 用不在游戏里的玩家：在线玩家倒计时归零时插件（tickBars）会先一步调 /api/server/focus finish，测不到这里的 focusFinish
      const BOARD = offlineUuid("BoardWeb");
      const bw = { uuid: BOARD, name: "BoardWeb" };
      const rb = await t.worker.server("/api/server/revive", bw);
      t.check(rb.ok, "BoardWeb 已建玩家");
      const spb = await t.worker.server("/api/server/setpw", { ...bw, password: PW });
      t.check(spb.ok, "BoardWeb 设置网页密码");
      const loginR = await postWeb(t, "/api/login", { name: "BoardWeb", password: PW });
      const cookie = (loginR.setCookie.match(/jh=[^;]+/) || [])[0];
      t.check(loginR.data.ok && !!cookie, "BoardWeb 直接登录拿到网页 cookie");
      const getMe = async () => (await fetch(t.worker.url + "/api/me", { headers: { cookie } })).json();
      const getBoard = async () => (await fetch(t.worker.url + "/api/board")).json();
      const meBefore = await getMe();
      let r = await postWeb(t, "/api/focus/start", { minutes: 25, label: "看板未到期" }, cookie);
      t.check(r.data.ok, "开始一个 25 分钟专注");
      let b = await getBoard();
      const cur = b.focusing.find((x) => x.name === "BoardWeb");
      t.check(!!cur && cur.ends > Date.now(), "/api/board 的 focusing 包含还没到期的进行中会话");
      await postWeb(t, "/api/focus/cancel", {}, cookie);
      b = await getBoard();
      t.check(!b.focusing.some((x) => x.name === "BoardWeb"), "取消后不再出现在 focusing");
      r = await postWeb(t, "/api/focus/start", { minutes: 0.05, label: "看板过期" }, cookie);
      t.check(r.data.ok, "开始一个 0.05 分钟专注（测试版 3 秒）");
      b = await getBoard();
      t.check(b.focusing.some((x) => x.name === "BoardWeb"), "刚开始的会话还在 focusing 里");
      await sleep(3600);
      b = await getBoard();
      t.check(!b.focusing.some((x) => x.name === "BoardWeb"), "过了结束时间，过期的 running 会话不再出现在 focusing");
      const fin = await postWeb(t, "/api/focus/finish", {}, cookie);
      t.check(fin.data.ok && fin.data.tomatoes === 1, "过期的 running 会话仍能正常结算（0.05 分钟 = 1 个番茄）");
      const meAfter = await getMe();
      t.eq(meAfter.today.minutes - meBefore.today.minutes, 100, "过期会话结算仍按原规则记今日专注（测试版 2000 倍：+100 分钟）");
      t.eq(meAfter.today.sessions - meBefore.today.sessions, 1, "今日番茄数 +1（奖励语义未变）");

      t.step("接口：/api/server/sync 事件按在线过滤、在线优先；离线 pwconfirm 上线后仍会下发");
      await waitFreshSync(t);
      const OFF = offlineUuid("OfflineWeb");
      const ON = offlineUuid("OnlineWeb");
      const off = { uuid: OFF, name: "OfflineWeb" };
      const on = { uuid: ON, name: "OnlineWeb" };
      const sync = (online = [], extra = {}) => t.worker.server("/api/server/sync", { online, ...extra });
      // 在线玩家 ON：离线会被过滤掉的 give / levelup / fly / pwconfirm，在线时都要下发
      await sync([on]);
      let reg = null;
      for (let i = 0; i < 5; i++) {
        if (i) await sync([on]);
        reg = await postWeb(t, "/api/register", { name: on.name, password: PW });
        if (reg.data.ok) break;
        if (!/先进服务器/.test(reg.data.error || "")) throw new Error("OnlineWeb 注册失败：" + JSON.stringify(reg.data));
      }
      t.check(reg?.data?.ok, "OnlineWeb 网页注册成功（生成 pwconfirm 事件）");
      await t.worker.admin("coins", on.name, 500, "set");
      let op = await t.worker.server("/api/server/buy", { ...on, item: "cobblestone", count: 1 });
      t.check(op.ok, "OnlineWeb 商城下单（生成 give 事件）");
      await t.worker.admin("level", on.name, 1, "set", true); // levelup
      await t.worker.admin("fly_claim", on.name, 1, "set");
      op = await t.worker.server("/api/server/fly", { ...on, kind: "claim" });
      t.check(op.ok, "OnlineWeb 用飞行券（生成 fly 事件）");

      // 离线玩家 OFF：give / levelup / fly / pwconfirm / focus / setlevel / claim / title 八种事件都造一份
      await t.worker.server("/api/server/revive", off);
      await t.worker.admin("coins", off.name, 500, "set");
      op = await t.worker.server("/api/server/buy", { ...off, item: "cobblestone", count: 1 });
      t.check(op.ok, "OfflineWeb 商城下单（生成离线 give 事件）");
      await t.worker.admin("level", off.name, 8, "set", true); // levelup，并拿到第 8 级领地格（堆叠在领地奖励缩水后仍会发 claim）
      await t.worker.admin("level", off.name, 0, "set"); // 降级收回领地格 → claim + setlevel
      await t.worker.admin("fly_claim", off.name, 1, "set");
      op = await t.worker.server("/api/server/fly", { ...off, kind: "claim" });
      t.check(op.ok, "OfflineWeb 用飞行券（生成离线 fly 事件）");
      await t.worker.admin("hours", off.name, 4000, "set"); // 满级，后面专注不会再触发升级
      const sp = await t.worker.server("/api/server/setpw", { ...off, password: PW });
      t.check(sp.ok, "OfflineWeb 设置网页密码");
      const ol = await postWeb(t, "/api/login", { name: off.name, password: PW });
      const offCookie = (ol.setCookie.match(/jh=[^;]+/) || [])[0];
      t.check(ol.data.ok && !!offCookie, "OfflineWeb 网页登录");
      r = await postWeb(t, "/api/focus/start", { minutes: 25, label: "离线事件" }, offCookie);
      t.check(r.data.ok, "OfflineWeb 开始 25 分钟专注");
      const offFin = await postWeb(t, "/api/focus/finish", {}, offCookie);
      t.check(offFin.data.ok, "OfflineWeb 结算专注（生成 focus 事件）");
      let offReg = null;
      for (let i = 0; i < 5; i++) {
        await sync([off]); // 注册接口要求 60 秒内出现在 last_sync.online 里
        offReg = await postWeb(t, "/api/register", { name: off.name, password: PW });
        if (offReg.data.ok) break;
        if (!/先进服务器/.test(offReg.data.error || "")) throw new Error("OfflineWeb 注册失败：" + JSON.stringify(offReg.data));
      }
      t.check(offReg?.data?.ok, "OfflineWeb 网页注册成功（生成离线 pwconfirm 事件）");
      op = await t.worker.server("/api/server/grant", { ...off, kind: "title", text: "测试" });
      t.check(op.ok, "OfflineWeb 设置称号（生成离线 title 事件）");
      // 最后再造一个在线事件：它的 id 比所有离线事件都新，只有「在线优先」排序才会把它排到前面
      op = await t.worker.server("/api/server/grant", { ...on, kind: "title", text: "在线" });
      t.check(op.ok, "OnlineWeb 设置称号（新的在线事件）");

      const s1 = await sync([on]);
      const offEvs = s1.events.filter((e) => e.uuid === OFF);
      const onEvs = s1.events.filter((e) => e.uuid === ON);
      const offTypes = new Set(offEvs.map((e) => e.type));
      for (const ty of ["focus", "setlevel", "claim", "title"]) t.check(offTypes.has(ty), `离线玩家的事件里有 ${ty}`);
      for (const ty of ["give", "levelup", "fly", "pwconfirm"]) {
        t.check(!offEvs.some((e) => e.type === ty), `离线玩家的事件里没有 ${ty}`);
        t.check(onEvs.some((e) => e.type === ty), `在线玩家的事件里有 ${ty}`);
      }
      const lastOn = Math.max(...onEvs.map((e) => s1.events.indexOf(e)));
      const firstOff = Math.min(...offEvs.map((e) => s1.events.indexOf(e)));
      t.check(lastOn < firstOff, "在线玩家的事件排在离线玩家的事件前面（在线优先，虽然最后一个在线事件 id 更新）");

      const s2 = await sync([off]);
      t.check(s2.events.some((e) => e.uuid === OFF && e.type === "pwconfirm"), "OfflineWeb 上线同步时收到离线期间留下的 pwconfirm 事件");
      // 确认掉测试造的事件，别留给插件的真实同步去做多余操作
      const ids = [...new Set([...s1.events, ...s2.events].filter((e) => [OFF, ON, BOARD].includes(e.uuid)).map((e) => e.id))];
      await sync([], { acks: ids });
      const s3 = await sync([]);
      t.check(!s3.events.some((e) => ids.includes(e.id)), "确认后这些测试事件不再下发");

      t.step("接口：/api/server/ack 立即确认事件、幂等、校验密钥和参数");
      const rawAck = (headers, body) => fetch(t.worker.url + "/api/server/ack", {
        method: "POST", headers: { "content-type": "application/json", ...headers }, body: JSON.stringify(body),
      });
      t.eq((await rawAck({}, { acks: [1] })).status, 403, "不带服务器密钥确认被拒绝");
      t.eq((await rawAck({ "x-server-key": "0".repeat(64) }, { acks: [1] })).status, 403, "错误服务器密钥确认被拒绝");
      op = await t.worker.server("/api/server/buy", { ...on, item: "cobblestone", count: 1 });
      t.check(op.ok, "OnlineWeb 再下一单（造一条在线 give 事件）");
      const s4 = await sync([on]);
      const giveEv = s4.events.filter((e) => e.uuid === ON && e.type === "give").pop();
      t.check(giveEv && giveEv.id > 0, "sync 里有这条待确认的 give 事件");
      const ack1 = await t.worker.server("/api/server/ack", { acks: [giveEv.id] });
      t.check(ack1.ok && ack1.acked === 1, "ack 立即确认成功（acked=1）");
      const s5 = await sync([on]);
      t.check(!s5.events.some((e) => e.id === giveEv.id), "立即确认后不用等下一轮 sync 就不再下发该事件");
      const ack2 = await t.worker.server("/api/server/ack", { acks: [giveEv.id, giveEv.id] });
      t.check(ack2.ok && ack2.acked === 1, "重复确认同一个 id 幂等且去重（acked=1）");
      const ack3 = await t.worker.server("/api/server/ack", { acks: [0, -3, "5", 1.5, null] });
      t.check(ack3.ok && ack3.acked === 0, "无效 id 被忽略（acked=0）");
      const ack4 = await t.worker.server("/api/server/ack", { acks: "不是数组" });
      t.check(ack4.ok && ack4.acked === 0, "acks 不是数组时不报错（acked=0）");
    } finally {
      await browser.close().catch(() => {});
    }
  },
};
