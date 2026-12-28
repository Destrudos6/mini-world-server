// 口渴值与理智值：HUD 文本回退（无网页缓存也显示）、口渴衰减/归零掉血、三种喝水与冷却、
// 理智受伤/清醒衰减、低理智头晕与自然回血倍率、真正睡觉重置、死亡复活重置 + 饥饿三值保留、
// PDC 跨退出/重进/重启保留。
import vec3 from "vec3";
import { resetPlayer, setLevel, adminOn, adminOff, tp, arena, entityNumber } from "./_lib.mjs";
import { sleep } from "../harness/util.mjs";

const { Vec3 } = vec3;
const X = -300, Y = 150, Z = -300;
const WATER = new Vec3(X - 3, Y - 1, Z);   // 地面上一格水源（周围都是地板）
const BED_FOOT = new Vec3(X - 6, Y, Z);
const BED_HEAD = new Vec3(X - 7, Y, Z);

async function waitSidebar(bot, re, timeout = 8000) {
  const t0 = Date.now();
  let last = null;
  while (Date.now() - t0 < timeout) {
    last = bot.sidebar();
    if (last && last.lines.some((l) => re.test(l))) return last;
    await sleep(200);
  }
  throw new Error(`${bot.name} 的记分板 ${timeout / 1000} 秒内没出现 ${re}。当前：${JSON.stringify(last)}`);
}

async function waitFor(fn, what, timeout = 8000) {
  const t0 = Date.now();
  while (Date.now() - t0 < timeout) {
    if (await fn()) return true;
    await sleep(150);
  }
  throw new Error(`等 ${timeout / 1000} 秒没等到：${what}`);
}

async function status(t, name = "TestPlayer") {
  const line = await t.server.cmd(`uitest vitals status ${name}`, /uitest vitals player=/);
  const num = (k) => Number((line.match(new RegExp(`${k}=(-?[\\d.]+)`)) || [])[1]);
  return { line, thirst: num("thirst"), sanity: num("sanity"), awake: num("awake") };
}

async function hunger(t, name = "TestPlayer") {
  const line = await t.server.cmd(`uitest vitals hunger ${name}`, /uitest vitals hunger player=/);
  return {
    line,
    food: Number((line.match(/food=(\d+)/) || [])[1]),
    saturation: Number((line.match(/saturation=([\d.]+)/) || [])[1]),
    exhaustion: Number((line.match(/exhaustion=([\d.]+)/) || [])[1]),
  };
}

async function setVitals(t, field, value, name = "TestPlayer") {
  await t.server.cmd(`uitest vitals set ${name} ${field} ${value}`);
}

async function resetVitals(t, name = "TestPlayer") {
  await t.server.cmd(`uitest vitals reset ${name}`);
}

async function heal(t, name = "TestPlayer") {
  await t.server.cmd("minecraft:effect clear " + name).catch(() => {});
  await t.server.cmd(`minecraft:effect give ${name} minecraft:instant_health 1 10 true`).catch(() => {});
  await sleep(250);
  await t.server.cmd("minecraft:effect clear " + name).catch(() => {});
}

async function activeEffects(t, name = "TestPlayer") {
  return t.server.cmd(`data get entity ${name} active_effects`, /has the following entity data|Found no elements/, 5000).catch((e) => String(e));
}

async function regain(t, reason, amount, name = "TestPlayer") {
  const line = await t.server.cmd(`uitest vitals regain ${name} ${reason} ${amount}`, /uitest vitals regain/);
  return Number((line.match(/out=([\d.]+)/) || [])[1]);
}

async function waitRespawn(bot, timeout = 8000) {
  const t0 = Date.now();
  while (Date.now() - t0 < timeout) {
    const b = bot.bot;
    if (Date.now() - t0 > 1000 && b?.health > 0 && b?.isAlive !== false) return;
    await sleep(150);
  }
  throw new Error(`${bot.name} 死亡后没有复活（health=${bot.bot?.health} alive=${bot.bot?.isAlive}）`);
}

async function holdPotion(p) {
  const it = p.bot.inventory.items().find((x) => x.name === "potion");
  if (!it) throw new Error(`${p.name} 背包里没有药水瓶（water bottle）`);
  await p.bot.equip(it, "hand");
  await sleep(300);
}

async function lookAtWater(p) {
  await p.bot.lookAt(WATER.offset(0.5, 0.9, 0.5), true);
  await sleep(150);
}

export default {
  title: "口渴值与理智值",
  timeout: 300000,
  async run(t) {
    let p = await t.bot("TestPlayer");
    const h = await t.bot("Hachimew");
    await resetPlayer(t, "TestPlayer");
    await resetPlayer(t, "Hachimew");
    await t.server.cmd("jh revive day auto", /当前复活日期/, 8000);
    await t.server.cmd("jh revive reset all", /已重置所有人的今日复活状态/, 8000);
    await adminOn(t, h);
    await setLevel(t, p, 0);
    await t.server.cmd("minecraft:gamerule natural_health_regeneration false"); // 避免自然回血干扰口渴扣血断言

    t.step("HUD：没有网页缓存时也显示口渴/理智两行，没装资源包用纯文字回退");
    await t.server.cmd("gamemode creative TestPlayer");
    await resetVitals(t);
    await setVitals(t, "thirst", 60);
    await setVitals(t, "sanity", 72);
    let sb = null;
    for (let i = 0; i < 12; i++) {
      await setVitals(t, "thirst", 60);
      await setVitals(t, "sanity", 72);
      await t.server.cmd("uitest vitals nocache TestPlayer");
      await sleep(1150);
      sb = p.sidebar();
      if (sb && sb.lines.includes("正在同步网页数据…")
          && sb.lines.some((l) => /^口渴 60\/100$/.test(l))
          && sb.lines.some((l) => /^理智 72\/100$/.test(l))) break;
    }
    t.trace("无缓存回退记分板：" + (sb ? sb.lines.join(" | ") : "null"));
    t.check(!!sb && sb.lines.includes("正在同步网页数据…"), "无网页缓存时仍显示「正在同步网页数据…」");
    t.check(!!sb && sb.lines.some((l) => /^口渴 60\/100$/.test(l)), "无缓存时显示纯文本「口渴 60/100」");
    t.check(!!sb && sb.lines.some((l) => /^理智 72\/100$/.test(l)), "无缓存时显示纯文本「理智 72/100」");
    t.check(!!sb && !sb.lines.some((l) => /[\uE100-\uE103]/.test(l)), "没装资源包时不下发私有区图标字符");
    await t.server.cmd("gamemode survival TestPlayer");
    await resetVitals(t);
    await heal(t);

    t.step("场景搭建：测试平台、一格水源和一张床");
    await arena(t, X, Y, Z, 10, "stone", 10);
    await t.server.cmd(`minecraft:setblock ${WATER.x} ${WATER.y} ${WATER.z} minecraft:water[level=0]`);
    await t.server.cmd(`minecraft:setblock ${BED_FOOT.x} ${BED_FOOT.y} ${BED_FOOT.z} minecraft:white_bed[part=foot,facing=west]`);
    await t.server.cmd(`minecraft:setblock ${BED_HEAD.x} ${BED_HEAD.y} ${BED_HEAD.z} minecraft:white_bed[part=head,facing=west]`);
    await tp(t, p, X - 1.5, Y, Z + 0.5);
    await tp(t, h, X + 4.5, Y, Z + 4.5);
    await sleep(600);
    const wb = p.bot.blockAt(WATER);
    t.eq(wb?.name, "water", "水源方块已放置");
    t.eq(Number(wb?.getProperties?.().level), 0, "放置的是水源（level=0）");
    const footState = await t.server.cmd(`minecraft:execute if block ${BED_FOOT.x} ${BED_FOOT.y} ${BED_FOOT.z} minecraft:white_bed[part=foot,facing=west]`, /Test passed|Test failed/i, 5000);
    t.check(/passed/i.test(footState), "床脚方块是 white_bed[part=foot,facing=west]");
    const headState = await t.server.cmd(`minecraft:execute if block ${BED_HEAD.x} ${BED_HEAD.y} ${BED_HEAD.z} minecraft:white_bed[part=head,facing=west]`, /Test passed|Test failed/i, 5000);
    t.check(/passed/i.test(headState), "床头方块是 white_bed[part=head,facing=west]");

    t.step("口渴：生存模式按间隔下降；创造/旁观不下降、不受口渴伤害、不触发头晕");
    await resetVitals(t);
    await setVitals(t, "thirst", 50);
    await setVitals(t, "sanity", 80);
    const d0 = await status(t);
    await sleep(6200);
    const d1 = await status(t);
    t.check(d1.thirst < d0.thirst && d1.thirst >= d0.thirst - 2, `生存口渴从 ${d0.thirst.toFixed(1)} 降到 ${d1.thirst.toFixed(1)}（每 5 秒 1 点）`);

    await t.server.cmd("gamemode creative TestPlayer");
    await t.server.cmd("effect clear TestPlayer");
    await resetVitals(t);
    await setVitals(t, "thirst", 40);
    await setVitals(t, "sanity", 20);
    await setVitals(t, "awake", 7201);
    await sleep(5800);
    const dc = await status(t);
    t.check(dc.thirst === 40, `创造模式口渴不下降（${dc.thirst}）`);
    t.check(dc.sanity === 20, `创造模式理智不下降/不清醒衰减（${dc.sanity}）`);
    t.check(Math.abs(dc.awake - 7201) < 0.2, `创造模式不累计清醒时间（${dc.awake}）`);
    const ec = await activeEffects(t);
    t.check(!/nausea/i.test(ec) && !/slowness/i.test(ec), `创造模式理智再低也没有反胃/缓慢（${ec.slice(0, 120)}）`);
    await t.server.cmd("gamemode survival TestPlayer");
    await resetVitals(t);
    await heal(t);

    t.step("喝水：水瓶（饮用后消耗并恢复 30）、水桶（右键变空桶并恢复 40）");
    await resetVitals(t);
    await setVitals(t, "thirst", 20);
    await t.server.cmd("uitest vitals bottle TestPlayer");
    await holdPotion(p);
    await p.bot.consume().catch((e) => t.trace("consume：" + e.message));
    await sleep(500);
    let st = await status(t);
    t.check(Math.abs(st.thirst - 50) < 0.2, `喝水瓶恢复 30（20 → ${st.thirst}）`);
    t.check(!p.inventory().some((i) => i.item === "potion"), "水瓶喝完后消耗了");

    await resetVitals(t);
    await setVitals(t, "thirst", 20);
    await t.server.cmd("minecraft:give TestPlayer minecraft:water_bucket 1");
    await sleep(300);
    await p.hold(/water_bucket|water bucket|水桶/i);
    await lookAtWater(p);
    await p.bot.activateBlock(p.bot.blockAt(WATER));
    await sleep(500);
    st = await status(t);
    t.check(Math.abs(st.thirst - 60) < 0.2, `喝桶里的水恢复 40（20 → ${st.thirst}）`);
    t.check(p.inventory().some((i) => i.item === "bucket") && !p.inventory().some((i) => i.item === "water_bucket"), "水桶变成空桶");
    const stillWater = p.bot.blockAt(WATER);
    t.check(stillWater?.name === "water" && Number(stillWater.getProperties().level) === 0, "喝水桶没有破坏/改变水源方块");

    await resetVitals(t);
    await t.server.cmd("minecraft:clear TestPlayer");
    await t.server.cmd("minecraft:give TestPlayer minecraft:water_bucket 1");
    await sleep(300);
    await setVitals(t, "thirst", 100);
    await p.hold(/water_bucket|water bucket|水桶/i);
    await lookAtWater(p);
    const mFull = p.mark();
    await p.bot.activateBlock(p.bot.blockAt(WATER));
    await sleep(400);
    t.check(p.inventory().some((i) => i.item === "water_bucket") && !p.inventory().some((i) => i.item === "bucket"), "满口渴时右键水桶不消耗水桶");
    await p.waitMsg(/不渴/, 2000, mFull);
    t.check(true, "满口渴时给出「不渴」提示");

    t.step("水边喝水：空手右键水源方块恢复 15；连点冷却阻止刷水，方块不变");
    await resetVitals(t);
    await setVitals(t, "thirst", 20);
    await t.server.cmd("minecraft:clear TestPlayer");
    await sleep(400);
    await p.bot.unequip("hand").catch(() => {});
    await sleep(300);
    await lookAtWater(p);
    const mEdge = p.mark();
    await p.bot.activateBlock(p.bot.blockAt(WATER));
    await sleep(400);
    st = await status(t);
    t.check(Math.abs(st.thirst - 35) < 0.2, `水边喝一口恢复 15（20 → ${st.thirst}）`);
    await p.bot.activateBlock(p.bot.blockAt(WATER));
    await sleep(350);
    const st2 = await status(t);
    t.check(Math.abs(st2.thirst - 35) < 0.2, `冷却中再点水边不增加口渴（${st2.thirst}）`);
    await p.waitMsg(/刚喝过水/, 2500, mEdge);
    t.check(true, "冷却中给出「刚喝过水」提示");
    const wb2 = p.bot.blockAt(WATER);
    t.check(wb2?.name === "water" && Number(wb2.getProperties().level) === 0, "水边喝水不破坏/不消耗水源方块");
    t.check(!p.inventory().some((i) => i.item === "water_bucket"), "水边喝水不会凭空给桶");

    t.step("口渴为 0：按间隔扣血、不扣理智；喝水后停止扣血");
    await resetVitals(t);
    await heal(t);
    await setVitals(t, "thirst", 0);
    await setVitals(t, "sanity", 80);
    const hp0 = p.bot.health;
    await sleep(2600);
    st = await status(t);
    const hp1 = p.bot.health;
    t.check(hp1 < hp0 - 0.5, `口渴为 0 时按间隔掉血（${hp0} → ${hp1}）`);
    t.check(Math.abs(st.sanity - 80) < 0.1, `口渴掉血不扣理智（理智 ${st.sanity}）`);
    await p.bot.unequip("hand").catch(() => {});
    await lookAtWater(p);
    const beforeDrink = p.bot.health;
    await p.bot.activateBlock(p.bot.blockAt(WATER));
    await sleep(300);
    st = await status(t);
    t.check(st.thirst >= 14.9, `喝一口水后口渴恢复（${st.thirst}）`);
    await sleep(2400);
    t.check(p.bot.health >= beforeDrink - 0.01, `喝水后口渴不再为 0，停止扣血（${beforeDrink} → ${p.bot.health}）`);

    t.step("理智：实际受伤扣 4，2 秒内连续受伤只算一次；取消伤害/创造/月相检查期不扣");
    await resetVitals(t);
    await heal(t);
    await setVitals(t, "sanity", 80);
    await t.server.cmd("uitest vitals damage TestPlayer 1 normal");
    await sleep(200);
    st = await status(t);
    t.check(Math.abs(st.sanity - 76) < 0.1, `实际受伤 1 次理智 80 → ${st.sanity}`);
    await t.server.cmd("uitest vitals damage TestPlayer 1 normal");
    await sleep(200);
    st = await status(t);
    t.check(Math.abs(st.sanity - 76) < 0.1, `2 秒内连续受伤不重复扣理智（${st.sanity}）`);
    await sleep(2200);
    await t.server.cmd("uitest vitals damage TestPlayer 1 normal");
    await sleep(200);
    st = await status(t);
    t.check(Math.abs(st.sanity - 72) < 0.1, `冷却过后再受伤继续扣理智（${st.sanity}）`);

    await resetVitals(t);
    await setVitals(t, "sanity", 80);
    await t.server.cmd("uitest vitals damage TestPlayer 2 cancel");
    await sleep(200);
    st = await status(t);
    t.check(Math.abs(st.sanity - 80) < 0.1, `被取消的伤害不扣理智（${st.sanity}）`);
    await t.server.cmd("gamemode creative TestPlayer");
    await t.server.cmd("uitest vitals damage TestPlayer 2 normal");
    await sleep(200);
    st = await status(t);
    t.check(Math.abs(st.sanity - 80) < 0.1, `创造模式受伤不扣理智（${st.sanity}）`);
    await t.server.cmd("gamemode survival TestPlayer");
    await resetVitals(t);
    await setVitals(t, "sanity", 80);
    await t.server.cmd("uitest vitals damage TestPlayer 1 checking");
    await sleep(200);
    st = await status(t);
    t.check(Math.abs(st.sanity - 80) < 0.1, `月相道具检查期（MoonItems.checking）受伤不扣理智（${st.sanity}）`);

    t.step("理智：清醒未超过阈值不衰减，超过 2 小时后按间隔下降");
    await resetVitals(t);
    await heal(t);
    await setVitals(t, "awake", 10);
    await setVitals(t, "sanity", 100);
    await sleep(2500);
    st = await status(t);
    t.check(Math.abs(st.sanity - 100) < 0.1, `清醒时间没超阈值时理智不衰减（${st.sanity}）`);
    await setVitals(t, "awake", 7200);
    await sleep(2800);
    st = await status(t);
    t.check(st.sanity < 99.9 && st.sanity >= 97.9, `清醒超过 2 小时后理智按间隔下降（100 → ${st.sanity}）`);

    t.step("低理智：聊天提示、反胃+缓慢、自然回血 ×0.5（吃/药水/魔法不变）、恢复后自然过期");
    await resetVitals(t);
    await t.server.cmd("effect clear TestPlayer");
    await sleep(300);
    const mLow = p.mark();
    const baseRegen = await regain(t, "REGEN", 2.0);
    const baseSat = await regain(t, "SATIATED", 1.0);
    await setVitals(t, "sanity", 29);
    const lowMsg = await p.waitMsg(/头晕目眩/, 3000, mLow);
    t.check(/头晕目眩/.test(lowMsg.text), `低理智给出中文提示：${lowMsg.text}`);
    await sleep(1100);
    let eff = await activeEffects(t);
    t.trace("低理智效果：" + eff.slice(0, 300));
    t.check(/nausea/i.test(eff), "低理智挂上反胃（nausea）");
    t.check(/slowness/i.test(eff), "低理智挂上缓慢（slowness）");
    t.check(!/id: "minecraft:(nausea|slowness)"[^}]*amplifier: [1-9]/.test(eff), "反胃/缓慢等级为 I（amplifier 0，NBT 省略默认值 0）");
    const outRegen = await regain(t, "REGEN", 2.0);
    const outSat = await regain(t, "SATIATED", 1.0);
    const outEat = await regain(t, "EATING", 2.0);
    const outMagic = await regain(t, "MAGIC", 2.0);
    t.check(Math.abs(outRegen - baseRegen * 0.5) < 0.03, `头晕时自然回血减半（REGEN ${baseRegen} → ${outRegen}）`);
    t.check(Math.abs(outSat - baseSat * 0.5) < 0.03, `头晕时饱食回血减半（SATIATED ${baseSat} → ${outSat}）`);
    t.check(Math.abs(outEat - 2.0) < 0.001, `吃东西回血 EATING 不变（${outEat}）`);
    t.check(Math.abs(outMagic - 2.0) < 0.001, `魔法回血 MAGIC 不变（${outMagic}）`);
    await setVitals(t, "sanity", 80);
    await sleep(3200);
    eff = await activeEffects(t);
    t.check(!/nausea/i.test(eff) && !/slowness/i.test(eff), `理智恢复后反胃/缓慢自然过期（${eff.slice(0, 120)}）`);

    // 玩家自己的同名药水效果不能手动删掉
    await t.server.cmd("effect clear TestPlayer");
    await t.server.cmd("minecraft:effect give TestPlayer minecraft:nausea 20 1 true");
    await sleep(300);
    await setVitals(t, "sanity", 25);
    await setVitals(t, "sanity", 80);
    await sleep(500);
    eff = await activeEffects(t);
    t.check(/nausea/i.test(eff) && /amplifier:\s*1/.test(eff), "恢复后不会手动删除玩家自己的同名药水效果");
    await t.server.cmd("effect clear TestPlayer");

    t.step("真正睡觉跳过夜晚：恢复满理智、清清醒时间、口渴 +20；没睡的玩家不重置；血月取消的睡觉不重置");
    // 血月时尝试睡觉：被原版/玩法取消，绝不能重置
    let m = h.cmd("jh bloodmoon");
    await p.waitMsg(/血月升起/, 8000, m);
    await sleep(500);
    await resetVitals(t);
    await setVitals(t, "thirst", 50);
    await setVitals(t, "sanity", 50);
    await setVitals(t, "awake", 5000);
    await tp(t, p, X - 4.5, Y, Z + 0.5);
    await p.bot.lookAt(BED_FOOT.offset(0.5, 0.5, 0.5), true);
    await sleep(300);
    const mBed = p.mark();
    await p.bot.activateBlock(p.bot.blockAt(BED_FOOT));
    await p.waitMsg(/血月之夜，睡不着/, 3000, mBed);
    await sleep(700);
    st = await status(t);
    const bedCancelled = !p.bot.isSleeping && Math.abs(st.sanity - 50) < 0.1 && st.awake >= 4990 && st.thirst >= 48;
    t.check(bedCancelled, `血月取消的睡觉不重置（sleeping=${p.bot.isSleeping} sanity=${st.sanity} awake=${st.awake} thirst=${st.thirst}）`);
    m = h.cmd("jh bloodmoon");
    await p.waitMsg(/血月退去/, 8000, m);
    await sleep(500);

    await t.server.cmd("minecraft:gamerule spawn_mobs false");
    await t.server.cmd("minecraft:kill @e[type=!player]");
    await t.server.cmd("minecraft:gamerule advance_time true"); // 26.3：不开启时间流动时睡觉只会醒来，不会触发跳过夜晚事件
    await t.server.cmd("minecraft:time set 18000");
    await t.server.cmd("minecraft:weather clear");
    await resetVitals(t);
    await setVitals(t, "thirst", 60);
    await setVitals(t, "sanity", 25);
    await setVitals(t, "awake", 5000);
    await resetVitals(t, "Hachimew");
    await setVitals(t, "thirst", 60, "Hachimew");
    await setVitals(t, "sanity", 40, "Hachimew");
    await setVitals(t, "awake", 5000, "Hachimew");
    await tp(t, p, X - 4.5, Y, Z + 0.5);
    await sleep(400);
    await p.bot.lookAt(BED_FOOT.offset(0.5, 0.5, 0.5), true);
    await sleep(200);
    const bed = p.bot.blockAt(BED_FOOT);
    await p.bot.sleep(bed);
    await sleep(1200);
    await waitFor(() => !p.bot.isSleeping, "睡醒（夜晚跳过）", 5000);
    await sleep(900);
    st = await status(t);
    t.trace(`睡醒后 TestPlayer：${st.line}`);
    t.check(Math.abs(st.sanity - 100) < 0.1, `睡觉恢复满理智（${st.sanity}）`);
    t.check(st.awake < 15, `睡觉清零清醒时间（${st.awake}）`);
    t.check(st.thirst >= 78.9 && st.thirst <= 80.1, `睡觉口渴 +20（60 → ${st.thirst}）`);
    const hs = await status(t, "Hachimew");
    t.check(Math.abs(hs.sanity - 40) < 0.1 && hs.awake >= 4990, `没睡觉的玩家不被重置（理智 ${hs.sanity}，清醒 ${hs.awake}）`);
    await sleep(2500);
    eff = await activeEffects(t);
    t.check(!/nausea/i.test(eff) && !/slowness/i.test(eff), `睡醒理智恢复后反胃/缓慢自然过期（${eff.slice(0, 120)}）`);
    await t.server.cmd("minecraft:gamerule spawn_mobs true");
    await t.server.cmd("minecraft:time set 1000");
    await adminOff(t, h);

    t.step("死亡复活：口渴/理智/清醒重置为满/空，饥饿三值（food/saturation/exhaustion）保持死亡时的数值");
    await resetPlayer(t, "TestPlayer");
    await t.server.cmd("jh revive reset all", /已重置所有人的今日复活状态/, 8000);
    await heal(t);
    await setVitals(t, "thirst", 37);
    await setVitals(t, "sanity", 62);
    await setVitals(t, "awake", 4321);
    await t.server.cmd("uitest vitals sethunger TestPlayer 6 1.2 0.7");
    const hg0 = await hunger(t);
    t.check(hg0.food === 6 && Math.abs(hg0.saturation - 1.2) < 0.01 && Math.abs(hg0.exhaustion - 0.7) < 0.01,
      `死亡前饥饿值已设为 6 / 1.2 / 0.7（${hg0.line}）`);
    await t.server.cmd("minecraft:damage TestPlayer 100 minecraft:generic");
    await waitRespawn(p);
    await sleep(900);
    const hg1 = await hunger(t);
    t.check(hg1.food === 6 && Math.abs(hg1.saturation - 1.2) < 0.01 && Math.abs(hg1.exhaustion - 0.7) < 0.2,
      `复活后饥饿三值与死亡时一致（${hg1.line}）`);
    st = await status(t);
    t.check(st.thirst >= 95 && Math.abs(st.sanity - 100) < 0.1 && st.awake < 20,
      `复活后口渴/理智回满、清醒时间清零（thirst=${st.thirst} sanity=${st.sanity} awake=${st.awake}）`);

    t.step("死亡界面退出后重进再点重生：饥饿快照不因退出丢失，复活仍恢复同样三值并重置口渴/理智");
    await setVitals(t, "thirst", 45);
    await setVitals(t, "sanity", 33);
    await setVitals(t, "awake", 2222);
    await t.server.cmd("uitest vitals sethunger TestPlayer 7 0.9 0.4");
    const realRespawn = p.bot.respawn;
    p.bot.respawn = () => {}; // 先不自动重生，退出死亡界面重进
    await t.server.cmd("minecraft:damage TestPlayer 100 minecraft:generic");
    await waitFor(() => p.bot.isAlive === false || p.bot.health <= 0, "TestPlayer 死亡停在死亡界面", 8000);
    await sleep(400);
    await p.quit();
    await sleep(600);
    p = await t.bot("TestPlayer");
    await sleep(800);
    if (p.bot.isAlive === false || p.bot.health <= 0) {
      p.bot.respawn();
    }
    await waitRespawn(p);
    await sleep(900);
    const hg2 = await hunger(t);
    t.check(hg2.food === 7 && Math.abs(hg2.saturation - 0.9) < 0.01 && Math.abs(hg2.exhaustion - 0.4) < 0.2,
      `退出重进后复活仍恢复死亡时饥饿值（${hg2.line}）`);
    st = await status(t);
    t.check(st.thirst >= 95 && Math.abs(st.sanity - 100) < 0.1 && st.awake < 20,
      `退出重进后复活仍重置口渴/理智/清醒（thirst=${st.thirst} sanity=${st.sanity} awake=${st.awake}）`);

    t.step("PDC 持久化：退出重进与测试服重启后口渴/理智/清醒时间保留");
    await resetVitals(t);
    await setVitals(t, "thirst", 42);
    await setVitals(t, "sanity", 55);
    await setVitals(t, "awake", 123);
    const pdcThirst = await entityNumber(t, "TestPlayer", 'BukkitValues."miniworld:thirst"');
    const pdcSanity = await entityNumber(t, "TestPlayer", 'BukkitValues."miniworld:sanity"');
    const pdcAwake = await entityNumber(t, "TestPlayer", 'BukkitValues."miniworld:awake_seconds"');
    t.check(Math.abs(pdcThirst - 42) < 0.01 && Math.abs(pdcSanity - 55) < 0.01 && Math.abs(pdcAwake - 123) < 0.1,
      `玩家 PDC 写入 miniworld:thirst/sanity/awake_seconds（${pdcThirst}/${pdcSanity}/${pdcAwake}）`);
    await p.quit();
    await sleep(500);
    p = await t.bot("TestPlayer");
    await sleep(500);
    st = await status(t);
    t.check(Math.abs(st.thirst - 42) < 0.1 && Math.abs(st.sanity - 55) < 0.1 && st.awake >= 123 && st.awake < 132,
      `退出重进后数值保留（thirst=${st.thirst} sanity=${st.sanity} awake=${st.awake}）`);

    await setVitals(t, "thirst", 36);
    await setVitals(t, "sanity", 44);
    await setVitals(t, "awake", 234);
    await p.quit();
    await sleep(500);
    await t.server.stop();
    await t.server.start();
    await sleep(800);
    p = await t.bot("TestPlayer");
    await sleep(600);
    st = await status(t);
    t.check(Math.abs(st.thirst - 36) < 0.1 && Math.abs(st.sanity - 44) < 0.1 && st.awake >= 234 && st.awake < 245,
      `测试服重启后 PDC 数值保留（thirst=${st.thirst} sanity=${st.sanity} awake=${st.awake}）`);

    await t.server.cmd("jh revive reset all", /已重置所有人的今日复活状态/, 8000).catch(() => {});
    await t.server.cmd("jh revive day auto", /当前复活日期/, 8000).catch(() => {});
    await t.server.cmd("minecraft:gamerule spawn_mobs true").catch(() => {});
    await t.server.cmd("minecraft:gamerule natural_health_regeneration true").catch(() => {});
    await t.server.cmd("minecraft:gamerule advance_time false").catch(() => {});
    await t.server.cmd("minecraft:gamerule advance_weather false").catch(() => {});
    await t.server.cmd("minecraft:time set 1000").catch(() => {});
    await t.server.cmd("minecraft:weather clear").catch(() => {});
    await resetVitals(t);
    await t.server.cmd("gamemode survival TestPlayer").catch(() => {});
    await t.server.cmd("effect clear TestPlayer").catch(() => {});
  },
};
