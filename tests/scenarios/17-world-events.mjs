// 世界事件（战争 / 饥荒 / 瘟疫 / 死亡）：箱子菜单和管理员事件页、二次确认、四种事件效果、天气固定、
// 按游戏内天数自动结束和开启、无事件日最多 50 天、月相不重置事件计时。
// 测试服在 tests/server-overrides.txt 里把苦力怕/女巫替换概率设成 1.0、僵尸村民群间隔设成 3 秒且必触发。
import fs from "node:fs";
import { adminOn, adminOff, resetPlayer, tp, entityNumber, arena } from "./_lib.mjs";

function readState(t) {
  const f = t.server.file("plugins/MiniWorld/world-events.yml");
  if (!fs.existsSync(f)) return null;
  const raw = fs.readFileSync(f, "utf8");
  const get = (k) => {
    const m = raw.match(new RegExp(`^${k}:[ \\t]*(.*)$`, "m"));
    return m ? m[1].trim().replace(/^['"]|['"]$/g, "") : null;
  };
  return {
    day: Number(get("day")),
    active: get("active") || "",
    startDay: Number(get("start-day")),
    endDay: Number(get("end-day")),
    nextEventDay: Number(get("next-event-day")),
  };
}

async function weather(t) {
  const line = await t.server.cmd("uitest weather", /uitest weather storm=/, 8000);
  const m = line.match(/storm=(\w+) thunder=(\w+) clear=(-?\d+) rain=(-?\d+) thunderDur=(-?\d+)/);
  if (!m) throw new Error("读不到天气：" + line);
  return { storm: m[1] === "true", thunder: m[2] === "true", clear: Number(m[3]), rain: Number(m[4]) };
}

async function startEvent(t, id, days) {
  await t.server.cmd(`jh event ${id}${days ? " " + days : ""}`, /已开启世界事件/, 8000);
}

async function endEvent(t) {
  await t.server.cmd("jh event end", /已结束当前世界事件|世界事件：「.*」结束/, 8000);
  await t.sleep(300);
}

export default {
  title: "世界事件：战争、饥荒、瘟疫、死亡与天数调度",
  timeout: 300000,
  async run(t) {
    const p = await t.bot("TestPlayer");
    const h = await t.bot("Hachimew", { acceptPack: true });
    await resetPlayer(t, "TestPlayer");
    await resetPlayer(t, "Hachimew");
    await adminOn(t, h);
    await t.server.cmd("minecraft:gamerule natural_health_regeneration false");
    await t.server.cmd("minecraft:gamerule advance_time false");
    await t.server.cmd("minecraft:gamerule advance_weather false");

    // ---------- 箱子菜单 ----------
    t.step("箱子菜单：主菜单有「世界事件」，点进去能看到四个事件和规则");
    p.cmd("menu");
    await p.waitWindow(/^菜单$/);
    await p.click(/世界事件/);
    const w = await p.waitWindow(/^世界事件$/);
    const names = p.slots(w).map((s) => s.name).join("、");
    t.check(/战争/.test(names) && /饥荒/.test(names) && /瘟疫/.test(names) && /死亡/.test(names), `世界事件页有四种事件（${names}）`);
    p.closeWindow();

    // ---------- 管理员箱子菜单与二次确认 ----------
    t.step("管理员箱子菜单：事件页开启和结束都要二次确认");
    h.cmd("menu");
    await h.waitWindow(/^菜单$/);
    await h.click(/^管理员$/);
    await h.waitWindow(/^管理员/);
    await h.click(/^事件$/);
    const adminEvents = await h.waitWindow(/^管理员 · 事件$/);
    const adminNames = h.slots(adminEvents).map((s) => s.name).join("、");
    t.check(/开启战争/.test(adminNames) && /开启饥荒/.test(adminNames) && /开启瘟疫/.test(adminNames) && /开启死亡/.test(adminNames),
      `管理员事件页有四个开启按钮（${adminNames}）`);
    await h.click(/^开启战争$/);
    t.check(readState(t)?.active !== "war", "第一次点「开启战争」没有立刻开启（打开确认框）");
    await h.waitWindow(/^开启世界事件「战争」/);
    await h.click(/^确定$/);
    await t.sleep(800);
    let st = readState(t);
    t.eq(st?.active, "war", "点「确定」后世界事件变成战争");
    const durRandom = st.endDay - st.startDay;
    t.check(durRandom >= 10 && durRandom <= 30, `随机时长在 10–30 天（${durRandom} 天）`);
    h.cmd("menu");
    await h.waitWindow(/^菜单$/);
    await h.click(/^管理员$/);
    await h.waitWindow(/^管理员/);
    await h.click(/^事件$/);
    await h.waitWindow(/^管理员 · 事件$/);
    await h.click(/^结束当前事件$/);
    t.eq(readState(t)?.active, "war", "第一次点「结束当前事件」还没结束（打开确认框）");
    await h.waitWindow(/^立刻结束世界事件「战争」/);
    await h.click(/^确定$/);
    await t.sleep(800);
    st = readState(t);
    t.eq(st?.active || "", "", "点「确定」后事件已结束");
    const gap0 = st.nextEventDay - st.day;
    t.check(gap0 >= 5 && gap0 <= 50, `结束后安排了 5–50 天无事件日（${gap0} 天）`);

    // ---------- 战争 ----------
    t.step("战争：天气固定晴天，被打的猪会反击");
    await arena(t, -300, 150, -300, 24);
    await tp(t, p, -300.5, 150, -300.5);
    let mEv = p.mark();
    await startEvent(t, "war", 2);
    await p.waitMsg(/世界事件「战争」/, 8000, mEv);
    let wth = await weather(t);
    t.check(!wth.storm && !wth.thunder && wth.clear > 6000, `战争期间天气固定晴天（${JSON.stringify(wth)}）`);
    await t.server.cmd("minecraft:effect give TestPlayer minecraft:instant_health 1 10 true");
    await t.sleep(500);
    await t.server.cmd("minecraft:effect clear TestPlayer");
    await t.sleep(300);
    const hp0 = await entityNumber(t, "TestPlayer", "Health");
    await t.server.cmd("minecraft:kill @e[tag=mwt]");
    await t.server.cmd('minecraft:summon pig -296 150 -300 {NoAI:1b,PersistenceRequired:1b,Tags:["mwt"],Health:20.0f}');
    await t.sleep(500);
    await t.server.cmd("minecraft:damage @e[tag=mwt,type=minecraft:pig,limit=1] 1 minecraft:player_attack by TestPlayer");
    await t.sleep(1400);
    const hp1 = await entityNumber(t, "TestPlayer", "Health");
    const dmg1 = hp0 - hp1;
    t.check(dmg1 > 2.5 && dmg1 < 3.5, `猪被打后反击，玩家掉了约 3 点生命（${hp0} → ${hp1}）`);
    await tp(t, p, -320.5, 150, -300.5); // 离开记仇范围，免得测反噬时又被打

    t.step("战争：杀死生物反噬 4 点绝对伤害（有抗性 IV 也照扣）");
    await t.server.cmd("minecraft:effect give TestPlayer minecraft:resistance 60 3 true");
    const hpBefore = await entityNumber(t, "TestPlayer", "Health");
    await t.server.cmd("minecraft:damage @e[tag=mwt,type=minecraft:pig,limit=1] 100 minecraft:player_attack by TestPlayer");
    await t.sleep(1200);
    const hpAfter = await entityNumber(t, "TestPlayer", "Health");
    const dmg2 = hpBefore - hpAfter;
    t.check(dmg2 > 3.8 && dmg2 < 4.2, `反噬无视抗性造成 4 点绝对伤害（${hpBefore} → ${hpAfter}）`);
    await t.server.cmd("minecraft:effect clear TestPlayer");

    t.step("战争：自然刷新的敌对怪变成苦力怕");
    await t.server.cmd("uitest spawn minecraft:overworld zombie -280 150 -295");
    await t.sleep(1200);
    const creeper = await t.server.cmd("execute in minecraft:overworld if entity @e[type=minecraft:creeper,x=-280,y=150,z=-295,distance=..3]", /Test passed|Test failed/, 8000);
    const zombie = await t.server.cmd("execute in minecraft:overworld if entity @e[type=minecraft:zombie,x=-280,y=150,z=-295,distance=..3]", /Test passed|Test failed/, 8000);
    t.check(/passed/.test(creeper) && /failed/.test(zombie), "僵尸被替换成了苦力怕");
    await t.server.cmd("minecraft:kill @e[type=minecraft:creeper,x=-280,y=150,z=-295,distance=..3]").catch(() => {});

    t.step("结束战争：拔掉事件和固定天气");
    mEv = p.mark();
    await endEvent(t);
    await p.waitMsg(/战争.*结束/, 8000, mEv);
    wth = await weather(t);
    t.check(!wth.storm && !wth.thunder, `战争结束后不再锁天气（${JSON.stringify(wth)}）`);
    t.eq(readState(t)?.active || "", "", "状态文件里已没有进行中的事件");

    // ---------- 饥荒 ----------
    t.step("饥荒：天气固定晴天，饱食度消耗翻倍");
    await t.server.cmd("minecraft:time set 1000");
    mEv = p.mark();
    await startEvent(t, "famine", 3);
    await p.waitMsg(/世界事件「饥荒」/, 8000, mEv);
    wth = await weather(t);
    t.check(!wth.storm && wth.clear > 6000, `饥荒期间天气固定晴天（${JSON.stringify(wth)}）`);
    const exOn = await t.server.cmd("uitest exhaust TestPlayer 1.5", /uitest exhaust/);
    const outOn = Number((exOn.match(/out=([\d.]+)/) || [])[1]);
    t.check(Math.abs(outOn - 3.0) < 0.01, `疲劳值 1.5 被翻倍成 ${outOn}`);

    t.step("饥荒：掉血获得 30 秒饥饿 II");
    await t.server.cmd("minecraft:effect clear TestPlayer");
    await t.server.cmd("minecraft:damage TestPlayer 2 minecraft:generic");
    await t.sleep(900);
    const eff = await t.server.cmd("data get entity TestPlayer active_effects", /has the following entity data|Found no elements/, 5000).catch((e) => String(e));
    t.check(/hunger/i.test(eff), `掉血后获得了饥饿效果（${eff.slice(0, 200)}）`);
    t.check(/amplifier:\s*1/.test(eff), "饥饿等级是 II（amplifier 1）");
    const dm = eff.match(/duration:\s*(\d+)/);
    t.check(dm && Number(dm[1]) > 400 && Number(dm[1]) <= 600, `饥饿持续约 30 秒（剩 ${dm ? dm[1] : "?"} 刻）`);

    t.step("结束饥荒：疲劳值不再翻倍");
    await t.server.cmd("minecraft:effect clear TestPlayer");
    await t.server.cmd("minecraft:effect give TestPlayer minecraft:instant_health 1 10 true");
    await t.sleep(300);
    await t.server.cmd("minecraft:effect clear TestPlayer");
    await endEvent(t);
    const exOff = await t.server.cmd("uitest exhaust TestPlayer 1.5", /uitest exhaust/);
    const outOff = Number((exOff.match(/out=([\d.]+)/) || [])[1]);
    t.check(Math.abs(outOff - 1.5) < 0.01, `事件结束后疲劳值恢复原样（${outOff}）`);

    // ---------- 瘟疫 ----------
    t.step("瘟疫：天气固定阴雨，自然刷新的敌对怪变成女巫");
    await t.server.cmd("gamemode spectator Hachimew"); // 只让 TestPlayer 参与附近刷僵尸村民，计数不会被另一个玩家干扰
    await tp(t, p, -300.5, 150, -300.5);
    mEv = p.mark();
    await startEvent(t, "plague", 3);
    await p.waitMsg(/世界事件「瘟疫」/, 8000, mEv);
    wth = await weather(t);
    t.check(wth.storm && !wth.thunder, `瘟疫期间天气固定阴雨（${JSON.stringify(wth)}）`);
    await t.server.cmd("uitest spawn minecraft:overworld zombie -280 150 -295");
    await t.sleep(1200);
    const witch = await t.server.cmd("execute in minecraft:overworld if entity @e[type=minecraft:witch,x=-280,y=150,z=-295,distance=..4]", /Test passed|Test failed/, 8000);
    t.check(/passed/.test(witch), "僵尸被替换成了女巫");
    await t.server.cmd("minecraft:kill @e[type=minecraft:witch,x=-280,y=150,z=-295,distance=..4]").catch(() => {});

    t.step("瘟疫：玩家附近定时刷出不怕太阳的僵尸村民");
    // 测试服覆盖配置：每 3 秒判定一次且必触发，一次 2–4 只
    await t.server.cmd("minecraft:kill @e[type=minecraft:zombie_villager]").catch(() => {});
    let found = "";
    for (let i = 0; i < 24 && !/passed/.test(found); i++) {
      await t.sleep(500);
      found = await t.server.cmd('execute in minecraft:overworld if entity @e[type=minecraft:zombie_villager,nbt={BukkitValues:{"miniworld:plague_zombie":1b}},limit=1]',
        /Test passed|Test failed/, 8000).catch(() => "");
    }
    t.check(/passed/.test(found), "玩家附近刷出了事件僵尸村民");
    // 传到平台上，免得被僵尸村民围殴（后面还要测死亡事件）
    await t.server.cmd("minecraft:fill -301 155 -301 -299 155 -299 minecraft:stone").catch(() => {});
    await t.server.cmd("minecraft:tp TestPlayer -300.5 156 -300.5");
    await t.sleep(400);
    const pc = await t.server.cmd("uitest plaguecheck", /uitest plague/);
    const pcm = pc.match(/total=(\d+) noBurn=(\d+)/);
    const total = Number(pcm?.[1] || 0), noBurn = Number(pcm?.[2] || 0);
    t.check(total >= 2 && total <= 12, `一次刷出 2–4 只（目前附近共 ${total} 只，上限 12）`);
    t.eq(noBurn, total, `事件僵尸村民全都不怕太阳（${noBurn}/${total}）`);

    t.step("结束瘟疫：清掉事件僵尸村民，恢复自然天气");
    await endEvent(t);
    await t.sleep(500);
    const left = await t.server.cmd("uitest plaguecheck", /uitest plague/);
    const leftM = left.match(/total=(\d+)/);
    t.eq(Number(leftM?.[1] ?? -1), 0, "事件结束后事件僵尸村民被清掉");
    wth = await weather(t);
    t.check(!wth.storm && !wth.thunder, `瘟疫结束后不再下雨（${JSON.stringify(wth)}）`);
    await t.server.cmd("gamemode survival Hachimew");

    // ---------- 死亡 ----------
    t.step("死亡：天气固定雷暴；不死图腾正常生效，第二次死亡被踢出且进不来；不消耗每日复活");
    await t.server.cmd("minecraft:effect clear TestPlayer");
    await t.server.cmd("minecraft:effect give TestPlayer minecraft:instant_health 1 10 true");
    await t.sleep(400);
    await t.server.cmd("minecraft:effect clear TestPlayer");
    await t.server.cmd("jh revive reset TestPlayer", /复活状态/, 8000);
    // 网页上的今日番茄可能被前一个剧本（11-web）留下，剩余次数 = 基础 5 + 番茄 − 已用，只要求已用为 0
    const reviveUntouched = (rv) => {
      const m = rv.match(/今日剩余 (\d+) 次（基础 5 \+ 番茄 (\d+) − 已用 (\d+)）/);
      return !!m && Number(m[1]) === 5 + Number(m[2]) - Number(m[3]) && Number(m[3]) === 0;
    };
    const mDeath = p.mark();
    mEv = p.mark();
    await startEvent(t, "death", 2);
    await p.waitMsg(/世界事件「死亡」/, 8000, mEv);
    wth = await weather(t);
    t.check(wth.storm && wth.thunder, `死亡期间天气固定雷暴（${JSON.stringify(wth)}）`);
    await t.server.cmd("minecraft:item replace entity TestPlayer weapon.offhand with minecraft:totem_of_undying");
    await t.sleep(300);
    await t.server.cmd("minecraft:damage TestPlayer 100 minecraft:generic");
    await t.sleep(1500);
    t.check(!p.bot.ended && !p.kicked, "有不死图腾时致命伤被救活，没有被踢");
    const hpTotem = await entityNumber(t, "TestPlayer", "Health");
    t.check(hpTotem > 0, `图腾后玩家还活着（生命 ${hpTotem}）`);
    let rv = await t.server.cmd("jh revive status TestPlayer", /每日复活 TestPlayer/, 8000);
    t.check(reviveUntouched(rv), `图腾保命不消耗每日复活（${rv}）`);
    await t.server.cmd("minecraft:damage TestPlayer 100 minecraft:generic");
    let kickedMsg = "";
    for (let i = 0; i < 40 && !kickedMsg; i++) {
      await t.sleep(200);
      if (p.kicked) kickedMsg = p.kicked;
    }
    t.check(/阵亡/.test(kickedMsg) && /死亡事件/.test(kickedMsg), `第二次死亡被踢出：${kickedMsg}`);
    t.check(!p.msgs.slice(mDeath).some((x) => /消耗 1 次复活|复活次数/.test(x.text)), "死亡事件期间阵亡没有消耗每日复活次数");
    rv = await t.server.cmd("jh revive status TestPlayer", /每日复活 TestPlayer/, 8000);
    t.check(reviveUntouched(rv) && !/已用完锁定/.test(rv), `死亡事件阵亡不扣复活也不锁定（${rv}）`);
    const blocked = await t.kicked("TestPlayer");
    t.check(/阵亡/.test(blocked) && /死亡事件/.test(blocked), `事件结束前重新进服被挡住：${blocked}`);
    t.check(!/复活次数用完了/.test(blocked), "被挡在门外时用的是死亡事件提示，不是复活用尽提示");
    await endEvent(t);
    const p2 = await t.bot("TestPlayer");
    t.check(!p2.bot.ended, "事件结束后阵亡玩家可以重新进服");
    rv = await t.server.cmd("jh revive status TestPlayer", /每日复活 TestPlayer/, 8000);
    t.check(reviveUntouched(rv), `死亡事件结束后复活状态正常（${rv}）`);

    // ---------- 天数调度 ----------
    t.step("天数调度：1 天的饥荒过完自动结束，无事件日后自动开启 10–30 天的事件");
    await t.server.cmd("minecraft:time set 1000");
    await startEvent(t, "famine", 1);
    let s0 = readState(t);
    t.check(s0.active === "famine" && s0.endDay - s0.startDay === 1, "手动开了 1 天饥荒");
    const mEnd = t.server.mark();
    await t.server.cmd("minecraft:time add 1d");
    await t.server.waitLog(/世界事件：「饥荒」结束/, 10000, mEnd);
    let s1 = readState(t);
    t.eq(s1.active || "", "", "过完 1 天后事件自动结束");
    const gap = s1.nextEventDay - s1.day;
    t.check(gap >= 5 && gap <= 50, `自动安排 5–50 天无事件日（${gap} 天）`);
    const mStart = t.server.mark();
    await t.server.cmd(`minecraft:time add ${gap}d`);
    await t.server.waitLog(/世界事件：开始「/, 10000, mStart);
    const s2 = readState(t);
    t.check(["war", "famine", "plague", "death"].includes(s2.active), `无事件日结束自动开启事件（${s2.active}）`);
    const autoDur = s2.endDay - s2.startDay;
    t.check(autoDur >= 10 && autoDur <= 30, `自动事件持续 10–30 天（${autoDur} 天）`);
    await endEvent(t);

    t.step("月相不会重置无事件日计时");
    await t.server.cmd("minecraft:time set 1000");
    const beforeMoon = readState(t);
    const gapBefore = beforeMoon.nextEventDay - beforeMoon.day;
    let mMoon = p2.mark();
    h.cmd("jh bloodmoon");
    await p2.waitMsg(/血月升起/, 8000, mMoon);
    await t.sleep(700);
    h.cmd("jh bloodmoon");
    await p2.waitMsg(/血月退去/, 8000, mMoon);
    await t.sleep(700);
    const statusLine = await t.server.cmd("jh event status", /下一场大约/, 8000);
    const sm = statusLine.match(/下一场大约 (\d+) 天后/);
    t.check(sm && Number(sm[1]) === gapBefore, `红月前后下一场倒计时不变（${gapBefore} 天 → ${sm ? sm[1] : "?"} 天）`);
    await startEvent(t, "war", 1);
    const afterStart = readState(t);
    t.eq(afterStart.startDay, beforeMoon.day, "红月没有推进事件天数");
    await endEvent(t);

    await t.server.cmd("minecraft:gamerule natural_health_regeneration true");
    await adminOff(t, h);
    await resetPlayer(t, "TestPlayer");
    await resetPlayer(t, "Hachimew");
  },
};
