// 常态化攻城怪物 + 村民民兵 + 领地奖励缩水：
// 1) 领地奖励改为 Lv8/16/24/32/40 阶梯，降级/迁移时只收回未使用的额外格子，已圈好的领地保留；
// 2) 带工具主世界怪记得最后目击位置，玩家躲在方块后仍会拆挡路的方块；领地内不拆；
// 3) 攻城苦力怕约 1.7 倍，先有玩家仇恨才靠近引爆；玩家进创造/离线/走远会取消，墙后仍按记忆炸墙；
// 4) 民兵徽章合成配方、右键成年村民转化、只捡玩家丢的装备、分散巡逻、自动战斗与警报。
import vec3 from "vec3";
import { adminOn, adminOff, resetPlayer, setLevel, arena, tp, entityNumber } from "./_lib.mjs";

const { Vec3 } = vec3;

async function gpInfo(t, name = "TestPlayer") {
  const line = await t.server.cmd(`uitest gpinfo ${name}`, /uitest gpinfo/, 8000);
  const m = line.match(/remaining=(-?\d+) accrued=(-?\d+) bonus=(-?\d+) claims=(\d+)/);
  if (!m) throw new Error("读不到 GP 信息：" + line);
  return { remaining: Number(m[1]), accrued: Number(m[2]), bonus: Number(m[3]), claims: Number(m[4]) };
}

async function mobFlags(t, selector) {
  const line = await t.server.cmd(`uitest mobflags ${selector}`, /uitest mobflags/, 8000);
  if (/uitest mobflags none/.test(line)) return null;
  const m = line.match(/type=(\S+) scale=([\d.]+) fuse=(-?\d+) hand=(\S+) off=(\S+) head=(\S+) chest=(\S+) legs=(\S+) feet=(\S+) siege=(-?\d+) tool=(-?\d+) militia=(-?\d+) home=(\S+)/);
  if (!m) throw new Error("读不到 mobflags：" + line);
  return {
    type: m[1], scale: Number(m[2]), fuse: Number(m[3]),
    hand: m[4], off: m[5], head: m[6], chest: m[7], legs: m[8], feet: m[9],
    siege: Number(m[10]), tool: Number(m[11]), militia: Number(m[12]), home: m[13],
  };
}

async function mobInfo(t, selector) {
  const line = await t.server.cmd(`uitest mobinfo ${selector}`, /uitest mobinfo/, 8000);
  if (/uitest mobinfo none/.test(line)) return null;
  const m = line.match(/type=(\S+) x=(-?[\d.]+) y=(-?[\d.]+) z=(-?[\d.]+) yaw=(-?[\d.]+) ai=(\w+) target=(\S+) goal=(\w+) speed=(\w+) path=(\w+)/);
  if (!m) throw new Error("读不到 mobinfo：" + line);
  return {
    type: m[1], x: Number(m[2]), y: Number(m[3]), z: Number(m[4]), yaw: Number(m[5]),
    ai: m[6] === "true", target: m[7], path: m[10] === "true",
  };
}

async function militiaVisual(t, selectorOrUuid) {
  const line = await t.server.cmd(`uitest militiavisual ${selectorOrUuid}`, /uitest militiavisual/, 8000);
  if (/uitest militiavisual none/.test(line)) return null;
  const kv = {};
  for (const tok of line.trim().split(/\s+/).slice(2)) {
    const i = tok.indexOf("=");
    if (i > 0) kv[tok.slice(0, i)] = tok.slice(i + 1);
  }
  if (kv.count == null) throw new Error("读不到 militiavisual：" + line);
  return { ...kv, count: Number(kv.count), total: Number(kv.total), dist: kv.dist == null ? null : Number(kv.dist), dyaw: kv.dyaw == null ? null : Number(kv.dyaw) };
}

async function itemCount(t, x, y, z, r, mat) {
  const line = await t.server.cmd(`uitest itemcount ${x} ${y} ${z} ${r} ${mat}`, /uitest itemcount/, 8000);
  const m = line.match(/count=(\d+)/);
  if (!m) throw new Error("读不到 itemcount：" + line);
  return Number(m[1]);
}

async function tossEquip(t, p, selector, id) {
  await t.server.cmd(`minecraft:give TestPlayer minecraft:${id} 1`);
  await p.waitItem(new RegExp(id));
  const raw = p.bot.inventory.items().find((x) => x.name.includes(id));
  if (!raw) throw new Error(`背包里找不到 ${id}`);
  // 民兵本体对客户端隐藏后机器人跟踪不到它移动，直接按服务器当前坐标传过去并马上扔；
  // 不用 tp() 自带的那 800ms 停顿，否则民兵走远，掉落物会落在 3 格拾取范围外。
  const near = await mobInfo(t, selector);
  if (!near) throw new Error(`找不到投掷目标 ${selector}`);
  // 站 2.4 格远：扔出的装备落在民兵 3 格拾取范围内，换下来的旧装备不会掉进玩家的自动拾取范围
  await t.server.cmd(`minecraft:tp TestPlayer ${near.x - 2.4} ${near.y} ${near.z}`, /Teleported TestPlayer/, 5000);
  const cur = await mobInfo(t, selector);
  if (!cur) throw new Error(`找不到投掷目标 ${selector}`);
  await p.bot.lookAt(new Vec3(cur.x, cur.y + 1.0, cur.z), true);
  await p.bot.tossStack(raw);
  // 兜底：民兵边巡逻边移动，若 1 秒后掉落物还留在原地，就挪到民兵脚边（等同玩家走到它跟前丢下）
  await t.sleep(1000);
  if ((await itemCount(t, p.pos.x, p.pos.y, p.pos.z, 6, id)) > 0) {
    const now = await mobInfo(t, selector);
    if (now) {
      await t.server.cmd(`minecraft:execute at TestPlayer run minecraft:tp @e[type=minecraft:item,distance=..6,limit=1,sort=nearest,nbt={Item:{id:"minecraft:${id}"}}] ${now.x} ${now.y} ${now.z}`).catch(() => {});
    }
  }
}

async function holdNearLook(t, p, selector, ms) {
  const end = Date.now() + ms;
  let cur = await mobInfo(t, selector);
  if (!cur) throw new Error(`找不到注视目标 ${selector}`);
  let lastPosAt = 0;
  let lastTpAt = 0;
  while (Date.now() < end) {
    if (Date.now() - lastPosAt >= 500) {
      const info = await mobInfo(t, selector);
      if (info) cur = info;
      lastPosAt = Date.now();
      const target = new Vec3(cur.x, cur.y, cur.z);
      if (p.pos.distanceTo(target) > 2.8 && Date.now() - lastTpAt >= 800) {
        lastTpAt = Date.now();
        await tp(t, p, cur.x - 1.8, cur.y, cur.z);
      }
    }
    await p.bot.lookAt(new Vec3(cur.x, cur.y + 1.0, cur.z), true);
    await t.sleep(120);
  }
}

async function isBlock(t, x, y, z, block) {
  const line = await t.server.cmd(`minecraft:execute if block ${x} ${y} ${z} minecraft:${block}`, /Test passed|Test failed/, 5000);
  return /passed/.test(line);
}

async function waitFor(t, timeout, stepMs, fn, label) {
  const t0 = Date.now();
  while (Date.now() - t0 < timeout) {
    const v = await fn();
    if (v) return v;
    await t.sleep(stepMs);
  }
  throw new Error(`等待超时：${label}`);
}

async function waitEntity(t, bot, pred, timeout = 6000) {
  for (let i = 0; i < timeout / 200; i++) {
    const e = Object.values(bot.bot.entities).find(pred);
    if (e) return e;
    await t.sleep(200);
  }
  return null;
}



async function abandonAll(t, p) {
  const m = p.cmd("abandonallclaims confirm");
  const r = await p.waitMsg(/确认：放弃你所有的领地|你还没有领地/, 4000, m).catch(() => "");
  if (/确认：放弃/.test(r?.text || "")) {
    const ok = p.cmd("jh ok");
    await p.waitMsg(/已放弃全部领地|你还没有领地|放弃失败/, 6000, ok).catch(() => {});
  }
}

export default {
  title: "常态化攻城怪物 + 村民民兵 + 领地奖励缩水",
  timeout: 300000,
  async run(t) {
    const p = await t.bot("TestPlayer");
    const h = await t.bot("Hachimew", { acceptPack: true });
    await resetPlayer(t, "TestPlayer");
    await resetPlayer(t, "Hachimew");
    await abandonAll(t, p);
    await adminOn(t, h);
    await t.server.cmd("execute in minecraft:overworld run minecraft:gamerule spawn_mobs false");
    await t.server.cmd("minecraft:gamerule advance_time false");
    await t.server.cmd("minecraft:time set 18000");
    await t.server.cmd("minecraft:weather clear");
    await t.server.cmd("minecraft:kill @e[type=!player]").catch(() => {});

    // ---------- 领地奖励缩水与老领地保留 ----------
    t.step("领地奖励新表：Lv8 只加 100 格，Lv16/24/32/40 阶梯递减；降级只扣未使用格子，不回收已有领地");
    await setLevel(t, p, 0);
    let gi = await gpInfo(t);
    if (gi.bonus !== 0) {
      await t.server.cmd(`adjustbonusclaimblocks TestPlayer ${-gi.bonus}`);
      await t.sleep(400);
      gi = await gpInfo(t);
    }
    t.eq(gi.bonus, 0, "Lv.0 领地奖励为 0");

    const m8 = p.mark();
    await setLevel(t, p, 8);
    gi = await gpInfo(t);
    t.eq(gi.bonus, 100, "Lv.8 领地奖励从 300 缩水为 100");
    await p.waitMsg(/领地奖励已补发：.*\+100/, 5000, m8).catch(() => {});

    const cx = -400, cy = 150, cz = -400;
    await arena(t, cx, cy, cz, 12);
    await tp(t, p, cx + 0.5, cy, cz + 0.5);
    await t.server.cmd("minecraft:give TestPlayer minecraft:golden_shovel 1");
    await p.waitItem(/金铲子|Golden Shovel/i);
    await p.hold(/金铲子|Golden Shovel/i);
    await p.ask("claim 5", /领地已创建/);
    gi = await gpInfo(t);
    t.eq(gi.claims, 1, "Lv.8 在测试场圈了一块 11×11 领地");
    const mDrop = p.mark();
    await setLevel(t, p, 0);
    await p.waitMsg(/领地奖励已按新规则调整/, 5000, mDrop);
    gi = await gpInfo(t);
    t.eq(gi.bonus, 0, "降到 Lv.0 后未使用的 100 格奖励被收回");
    t.eq(gi.claims, 1, "已经圈好的领地在缩水后仍然保留");
    // GP 初始 100 格，另按在线时长累计（默认 120 格/小时），跑完整套剧本后 accrued 可能超过 121，remaining 不一定是负数；
    // 关键不变量：缩水后只按 accrued 计算（bonus 已清零），11×11 领地（121 格）仍照常扣着，不够时 GP 记为待补
    t.eq(gi.remaining, gi.accrued - 121, `剩余未使用格数按新规则缩水（remaining=${gi.remaining}，accrued=${gi.accrued}，已圈领地超出部分记为待补）`);

    // ---------- 领地里的建筑绝对安全 ----------
    t.step("带工具僵尸：领地内方块不拆，并放弃这次仇恨");
    await t.server.cmd("minecraft:kill @e[type=!player]").catch(() => {});
    await tp(t, p, cx + 0.5, cy, cz + 0.5);
    await t.server.cmd(`uitest spawn world zombie ${cx - 8.5} ${cy} ${cz + 0.5}`);
    await t.sleep(500);
    await t.server.cmd("minecraft:item replace entity @e[type=minecraft:zombie,limit=1] weapon.mainhand with minecraft:iron_pickaxe");
    let zf = await mobFlags(t, "@e[type=minecraft:zombie,limit=1]");
    t.check(zf && zf.tool === 1 && zf.hand === "IRON_PICKAXE", `主世界僵尸自动标记为工具怪并拿着镐（${JSON.stringify(zf)}）`);
    await waitFor(t, 8000, 250, async () => {
      const info = await mobInfo(t, "@e[type=minecraft:zombie,limit=1]");
      return info && info.target === "TestPlayer" ? info : null;
    }, "僵尸发现玩家");
    // 在领地内部砌墙挡在僵尸与玩家之间
    await t.server.cmd(`minecraft:fill ${cx - 2} ${cy} ${cz - 1} ${cx - 2} ${cy + 2} ${cz + 1} minecraft:stone`);
    t.check(await isBlock(t, cx - 2, cy, cz, "stone"), "领地内墙体已建好");
    await t.sleep(6000);
    t.check(await isBlock(t, cx - 2, cy, cz, "stone"), "6 秒后领地内墙体仍然完好（怪物不在领地内拆方块）");
    t.check(await isBlock(t, cx - 2, cy + 1, cz, "stone"), "领地上层方块也完好");
    await t.server.cmd("minecraft:kill @e[type=!player]").catch(() => {});
    await t.sleep(400);

    // ---------- 普通带工具怪：墙后凭仇恨记忆拆方块 ----------
    t.step("带工具僵尸：玩家躲到石墙后面后仍记得位置，拿出镐拆墙");
    const wx = -460, wy = 150, wz = -460;
    // 场地放大、僵尸生成点放远一点（仍在 20 格视野内），确保墙砌好前它跑不到墙边
    await arena(t, wx, wy, wz, 20);
    await tp(t, p, wx + 0.5, wy, wz + 0.5);
    await t.server.cmd(`uitest spawn world zombie ${wx - 16.5} ${wy} ${wz + 0.5}`);
    await t.sleep(500);
    await t.server.cmd("minecraft:item replace entity @e[type=minecraft:zombie,limit=1] weapon.mainhand with minecraft:iron_pickaxe");
    await waitFor(t, 8000, 250, async () => {
      const info = await mobInfo(t, "@e[type=minecraft:zombie,limit=1]");
      return info && info.target === "TestPlayer" ? info : null;
    }, "工具僵尸先看到玩家并取得仇恨");
    // 把玩家四面围在 3×3 小屋里；五格宽的墙会被僵尸从两边绕过去，慢 CI 上偶发等不到拆墙
    await t.server.cmd(`minecraft:fill ${wx - 2} ${wy} ${wz - 2} ${wx + 2} ${wy + 2} ${wz - 2} minecraft:stone`);
    await t.server.cmd(`minecraft:fill ${wx - 2} ${wy} ${wz + 2} ${wx + 2} ${wy + 2} ${wz + 2} minecraft:stone`);
    await t.server.cmd(`minecraft:fill ${wx - 2} ${wy} ${wz - 2} ${wx - 2} ${wy + 2} ${wz + 2} minecraft:stone`);
    await t.server.cmd(`minecraft:fill ${wx + 2} ${wy} ${wz - 2} ${wx + 2} ${wy + 2} ${wz + 2} minecraft:stone`);
    t.check(await isBlock(t, wx - 2, wy, wz, "stone"), "小屋西墙已挡住玩家");
    const broke = await waitFor(t, 24000, 500, async () => {
      if (await isBlock(t, wx - 2, wy, wz, "air")) return "feet";
      if (await isBlock(t, wx - 2, wy + 1, wz, "air")) return "head";
      return null;
    }, "工具僵尸拆开石墙");
    t.check(!!broke, `墙被僵尸用镐拆开了（${broke} 层出现空气）`);
    const afterBreak = await mobFlags(t, "@e[type=minecraft:zombie,limit=1]");
    t.check(afterBreak && afterBreak.tool === 1 && afterBreak.hand === "IRON_PICKAXE", "拆墙后仍是工具僵尸且保留镐");
    await t.server.cmd("minecraft:kill @e[type=!player]").catch(() => {});
    await t.sleep(400);

    // ---------- 攻城苦力怕 ----------
    t.step("攻城苦力怕：约 1.7 倍、必须先取得玩家仇恨才蓄力；玩家切创造立刻取消引爆");
    const sx = -560, sy = 150, sz = -560;
    await arena(t, sx, sy, sz, 14);
    await tp(t, p, sx + 0.5, sy, sz + 0.5);
    await t.server.cmd(`uitest spawn world creeper ${sx - 8.5} ${sy} ${sz + 0.5}`);
    await t.sleep(400);
    let cf = await mobFlags(t, "@e[type=minecraft:creeper,limit=1]");
    t.check(cf && cf.siege === 1 && cf.scale >= 1.5 && cf.scale <= 2.0, `自然刷新的苦力怕变成 1.5~2 倍攻城苦力怕（${JSON.stringify(cf)}）`);
    await waitFor(t, 10000, 200, async () => {
      const f = await mobFlags(t, "@e[type=minecraft:creeper,limit=1]");
      return f && f.fuse > 0 ? f : null;
    }, "攻城苦力怕开始蓄力");
    await t.server.cmd("minecraft:gamemode creative TestPlayer");
    await t.sleep(3200);
    const still = await mobFlags(t, "@e[type=minecraft:creeper,limit=1]");
    t.check(still && still.siege === 1, "玩家切创造后攻城苦力怕没有自爆（仍活着）");
    t.eq(still ? still.fuse : -1, 0, "取消仇恨后引信归零");
    await t.server.cmd("minecraft:kill @e[type=!player]").catch(() => {});
    await t.server.cmd("minecraft:gamemode survival TestPlayer");
    await tp(t, p, sx + 0.5, sy, sz + 0.5);
    await t.server.cmd("minecraft:effect give TestPlayer minecraft:resistance 25 4 true");
    await t.sleep(400);

    t.step("攻城苦力怕：玩家先被看到，躲到石墙后仍按最后位置贴墙引爆拆墙");
    await t.server.cmd(`uitest spawn world creeper ${sx - 9.5} ${sy} ${sz + 0.5}`);
    await waitFor(t, 8000, 250, async () => {
      const info = await mobInfo(t, "@e[type=minecraft:creeper,limit=1]");
      return info && info.target === "TestPlayer" ? info : null;
    }, "攻城苦力怕锁定玩家");
    await t.server.cmd(`minecraft:fill ${sx - 5} ${sy} ${sz - 2} ${sx - 5} ${sy + 2} ${sz + 2} minecraft:stone`);
    t.check(await isBlock(t, sx - 5, sy, sz, "stone"), "石墙已挡住苦力怕");
    await waitFor(t, 14000, 300, async () => {
      const f = await mobFlags(t, "@e[type=minecraft:creeper,limit=1]");
      return f == null ? true : null;
    }, "攻城苦力怕贴墙自爆");
    const wallBroken = (await isBlock(t, sx - 5, sy, sz, "air")) || (await isBlock(t, sx - 5, sy + 1, sz, "air"));
    t.check(wallBroken, "苦力怕在墙边爆炸炸开了墙体");
    const hp = await entityNumber(t, "TestPlayer", "Health");
    t.check(hp > 0, `玩家在抗性保护下存活（${hp}）`);
    await t.server.cmd("minecraft:kill @e[type=!player]").catch(() => {});
    await t.server.cmd("minecraft:effect clear TestPlayer").catch(() => {});

    // ---------- 民兵 ----------
    t.step("民兵徽章：配方存在，右键成年村民转化，不限制人数；民兵只捡玩家丢出的装备");
    const mx = -600, my = 150, mz = -600;
    await arena(t, mx, my, mz, 14);
    await tp(t, p, mx + 0.5, my, mz + 0.5);
    await t.server.cmd(`minecraft:setblock ${mx} ${my} ${mz + 4} minecraft:bell`);
    await t.server.cmd(`minecraft:summon villager ${mx + 2.5} ${my} ${mz + 0.5} {PersistenceRequired:1b,Tags:["mv1"]}`);
    await t.server.cmd(`minecraft:summon villager ${mx + 2.5} ${my} ${mz - 1.5} {PersistenceRequired:1b,Tags:["mv2"]}`);
    const recipeLine = await t.server.cmd("minecraft:recipe give TestPlayer miniworld:militia_badge_recipe", /recipe|配方|Gave|Unknown/i, 5000);
    t.check(!/Unknown recipe/i.test(recipeLine), "民兵徽章合成配方已注册（不是 Unknown recipe）");

    const mGive = h.cmd("jh give TestPlayer militia_badge 2");
    await h.waitMsg(/已给 TestPlayer 民兵徽章 ×2/, 8000, mGive);
    await p.waitItem(/民兵徽章/);
    const v1 = await waitEntity(t, p, (e) => e.name === "villager" && e.position.distanceTo(p.pos) < 8);
    t.check(v1, "机器人看到了测试村民");
    await waitFor(t, 5000, 200, async () => Object.values(p.bot.entities).filter((e) => e.name === "villager").length >= 2, "两只测试村民都出现");
    const villagers = Object.values(p.bot.entities).filter((e) => e.name === "villager").sort((a, b) => a.position.z - b.position.z);
    // 假设 mv1 z 更大（mz+0.5），mv2 z 更小；按位置判断
    const vHigh = villagers[0].position.z > villagers[1].position.z ? villagers[0] : villagers[1];
    const vLow = vHigh === villagers[0] ? villagers[1] : villagers[0];

    await tp(t, p, mx + 1.5, my, mz - 0.5); // 站到两只村民中间，避免原版闲逛走出交互距离
    const convertWithBadge = async (tag, entId) => {
      for (let i = 0; i < 8; i++) {
        const done = await mobFlags(t, `@e[tag=${tag},limit=1]`);
        if (done && done.militia === 1) return done;
        if (i > 0) { // 重试时追到村民当前脚下，防止它已走开
          const mi = await mobInfo(t, `@e[tag=${tag},limit=1]`);
          if (mi) await tp(t, p, mi.x - 1.3, mi.y, mi.z + 0.2);
        }
        const ent = p.bot.entities[entId];
        if (ent) {
          await p.hold(/民兵徽章/);
          await p.bot.lookAt(ent.position.offset(0, 1, 0), true);
          await p.bot.activateEntity(ent);
        }
        await t.sleep(600);
      }
      return await mobFlags(t, `@e[tag=${tag},limit=1]`);
    };
    const m1 = await convertWithBadge("mv1", vHigh.id);
    t.check(m1 && m1.militia === 1, `第 1 个村民变成民兵（${JSON.stringify(m1)}）`);
    const m2 = await convertWithBadge("mv2", vLow.id);
    t.check(m2 && m2.militia === 1, `第 2 个村民也能变成民兵（没有 1 个据点最多 1 个的限制，${JSON.stringify(m2)}）`);
    t.check(m1 && m1.home !== "-" && m2 && m2.home !== "-", `民兵据点锚定在附近的钟（${m1?.home} / ${m2?.home}）`);
    t.check(!p.bot.inventory.items().some((i) => i.name === "paper"), "两个民兵徽章都被消耗");

    t.step("民兵外观：本体是隐形村民，每只民兵跟着一个玩家外观 Mannequin 显示六格装备和铭牌");
    for (const tag of ["mv1", "mv2"]) {
      const vv = await waitFor(t, 6000, 250, async () => {
        const v = await militiaVisual(t, `@e[tag=${tag},limit=1]`);
        return v && v.count === 1 && v.vtype === "MANNEQUIN" && v.otype === "VILLAGER" && v.dist != null && v.dist <= 1.0 && v.dyaw <= 25 ? v : null;
      }, `${tag} 生成跟随 Mannequin`);
      t.check(vv.vtype === "MANNEQUIN" && vv.visible === "true" && vv.collidable === "false" && vv.silent === "true"
          && vv.invuln === "false" && vv.gravity === "false" && vv.persistent === "false" && vv.immovable === "true" && vv.valid === "true",
        `${tag} 视觉 Mannequin 属性正确（玩家外观/可见/不可碰撞/静音/非无敌（靠事件取消转交伤害）/无重力/不持久化/静止）`);
      t.check(vv.otype === "VILLAGER" && vv.oinvisible === "true" && vv.onameVisible === "false",
        `${tag} 本体仍是村民实体，但对客户端隐形且不显示自己的铭牌`);
      t.check(vv.nameVisible === "true" && vv.name === "民兵_·_待命" && vv.desc === "-",
        `${tag} 铭牌「民兵 · 待命」显示在 Mannequin 上，默认描述文字已清空（${vv.name} / desc=${vv.desc}）`);
      t.check(vv.hand === "AIR" && vv.off === "AIR", `${tag} 初始视觉 Mannequin 主手/副手为空`);
      // 本体在 Mannequin 同位置不可见，距离阈值放宽到 1 格
    }
    const bothVis = await militiaVisual(t, "@e[tag=mv1,limit=1]");
    t.eq(bothVis.total, 2, "两只民兵各有一个视觉 Mannequin，没有多余视觉实体");

    t.step("民兵受击转交：攻击 Mannequin 的近战伤害转给后面的隐形村民，无来源伤害不转交");
    const viz1 = bothVis.owner;
    const mannequinSel = `@e[type=minecraft:mannequin,limit=1,nbt={BukkitValues:{"miniworld:militia_visual":"${viz1}"}}]`;
    const hp0 = await entityNumber(t, "@e[tag=mv1,limit=1]", "Health");
    await t.server.cmd(`minecraft:damage ${mannequinSel} 4 minecraft:player_attack by TestPlayer`);
    await t.sleep(300);
    const hp1 = await entityNumber(t, "@e[tag=mv1,limit=1]", "Health");
    t.check(Number.isFinite(hp0) && hp1 < hp0 && hp1 > 0, `攻击 Mannequin 的 4 点近战伤害转给隐形村民（血量 ${hp0} -> ${hp1}）`);
    await t.server.cmd(`minecraft:damage ${mannequinSel} 4 minecraft:generic`);
    await t.sleep(300);
    const hp2 = await entityNumber(t, "@e[tag=mv1,limit=1]", "Health");
    t.check(hp2 === hp1, `无来源的伤害不重复转交（血量仍为 ${hp2}）`);

    t.step("民兵 AI：无敌人时围绕据点分散巡逻，不会挤在一起");
    let patrolFollow = null;
    await waitFor(t, 12000, 300, async () => {
      const a = await mobInfo(t, "@e[tag=mv1,limit=1]");
      const b = await mobInfo(t, "@e[tag=mv2,limit=1]");
      if (!a || !b) return null;
      if (!patrolFollow) {
        for (const [tag, info] of [["mv1", a], ["mv2", b]]) {
          if (!info.path) continue;
          const vis = await militiaVisual(t, `@e[tag=${tag},limit=1]`);
          if (vis && vis.count === 1 && vis.dist <= 0.5 && vis.dyaw <= 25) {
            patrolFollow = { tag, info, vis };
            break;
          }
        }
      }
      const d = Math.hypot(a.x - b.x, a.z - b.z);
      return d >= 2.0 ? { a, b, d } : null;
    }, "两个民兵分散巡逻");
    t.check(!!patrolFollow, `巡逻走动时 Mannequin 跟着村民位置和朝向（${patrolFollow ? patrolFollow.tag + " dist=" + patrolFollow.vis.dist + " dyaw=" + patrolFollow.vis.dyaw : "未采样到走动"}）`);

    t.step("民兵装备：只认玩家丢出的武器/盔甲，剑→战士、弓→弓箭手、铁甲自动穿上，Mannequin 同步六格装备和铭牌");
    await tp(t, p, mx + 1.5, my, mz + 0.5);
    await tossEquip(t, p, "@e[tag=mv1,limit=1]", "iron_sword");
    await waitFor(t, 6000, 250, async () => {
      const f = await mobFlags(t, "@e[tag=mv1,limit=1]");
      return f && f.hand === "IRON_SWORD" ? f : null;
    }, "民兵捡起铁剑并切换成战士");
    const visSword = await waitFor(t, 4000, 200, async () => {
      const f = await mobFlags(t, "@e[tag=mv1,limit=1]");
      const v = await militiaVisual(t, "@e[tag=mv1,limit=1]");
      return f && v && f.hand === "IRON_SWORD" && v.ohand === "IRON_SWORD" && v.hand === "IRON_SWORD"
          && v.off === "AIR" && v.name === "民兵_·_战士" ? v : null;
    }, "村民主手和 Mannequin 主手都同步铁剑，铭牌更新为民兵 · 战士");
    t.check(visSword.ohand === "IRON_SWORD" && visSword.hand === "IRON_SWORD" && visSword.off === "AIR"
        && visSword.name === "民兵_·_战士",
      "Mannequin 同步铁剑、副手为空，铭牌更新为「民兵 · 战士」");

    t.step("民兵免疫原版展示交易行为：玩家靠近并持续看向民兵，主手铁剑和兵种/铭牌不被清空");
    await holdNearLook(t, p, "@e[tag=mv1,limit=1]", 6000);
    const afterLook = await mobFlags(t, "@e[tag=mv1,limit=1]");
    t.check(afterLook && afterLook.hand === "IRON_SWORD", `玩家靠近注视 6 秒后村民主手仍是铁剑（${afterLook?.hand}）`);
    const afterLookVis = await militiaVisual(t, "@e[tag=mv1,limit=1]");
    t.check(afterLookVis && afterLookVis.name === "民兵_·_战士" && afterLookVis.hand === "IRON_SWORD" && afterLookVis.ohand === "IRON_SWORD",
      `玩家靠近注视 6 秒后铭牌仍是「民兵 · 战士」且 Mannequin 主手仍为铁剑（${afterLookVis?.name} / ${afterLookVis?.hand}）`);

    await tossEquip(t, p, "@e[tag=mv1,limit=1]", "iron_chestplate");
    await waitFor(t, 6000, 250, async () => {
      const f = await mobFlags(t, "@e[tag=mv1,limit=1]");
      return f && f.chest === "IRON_CHESTPLATE" ? f : null;
    }, "民兵自动换上铁胸甲");
    await tossEquip(t, p, "@e[tag=mv1,limit=1]", "iron_helmet");
    await tossEquip(t, p, "@e[tag=mv1,limit=1]", "iron_leggings");
    await tossEquip(t, p, "@e[tag=mv1,limit=1]", "iron_boots");
    let visEq = await waitFor(t, 10000, 250, async () => {
      const f = await mobFlags(t, "@e[tag=mv1,limit=1]");
      const v = await militiaVisual(t, "@e[tag=mv1,limit=1]");
      return f && v && f.head === "IRON_HELMET" && f.legs === "IRON_LEGGINGS" && f.feet === "IRON_BOOTS"
          && v.head === "IRON_HELMET" && v.chest === "IRON_CHESTPLATE" && v.legs === "IRON_LEGGINGS" && v.feet === "IRON_BOOTS"
          && v.hand === "IRON_SWORD" && v.off === "AIR" ? v : null;
    }, "Mannequin 同步头盔/胸甲/护腿/靴子，手持铁剑保持");
    t.check(visEq.head === "IRON_HELMET" && visEq.chest === "IRON_CHESTPLATE" && visEq.legs === "IRON_LEGGINGS" && visEq.feet === "IRON_BOOTS"
        && visEq.hand === "IRON_SWORD" && visEq.off === "AIR",
      `四格盔甲都同步到 Mannequin（${visEq.head}/${visEq.chest}/${visEq.legs}/${visEq.feet}）且仍持铁剑`);
    await tossEquip(t, p, "@e[tag=mv1,limit=1]", "diamond_chestplate");
    visEq = await waitFor(t, 8000, 250, async () => {
      const f = await mobFlags(t, "@e[tag=mv1,limit=1]");
      const v = await militiaVisual(t, "@e[tag=mv1,limit=1]");
      return f && v && f.chest === "DIAMOND_CHESTPLATE" && v.chest === "DIAMOND_CHESTPLATE" ? v : null;
    }, "换更好的钻石胸甲后 Mannequin 同步更新");
    t.check(visEq.chest === "DIAMOND_CHESTPLATE", "换上钻石胸甲后 Mannequin 跟着换成钻石胸甲");
    t.check((await itemCount(t, mx, my, mz, 14, "iron_chestplate")) >= 1, "换下来的铁胸甲掉在地上（没有被吃掉或复制）");
    await t.server.cmd("minecraft:item replace entity @e[tag=mv1,limit=1] weapon.offhand with minecraft:shield");
    const visOff = await waitFor(t, 4000, 200, async () => {
      const f = await mobFlags(t, "@e[tag=mv1,limit=1]");
      const v = await militiaVisual(t, "@e[tag=mv1,limit=1]");
      return f && v && f.off === "SHIELD" && v.off === "SHIELD" && v.hand === "IRON_SWORD" ? v : null;
    }, "Mannequin 同步副手盾牌");
    t.check(visOff.ooff === "SHIELD" && visOff.off === "SHIELD" && visOff.hand === "IRON_SWORD",
      "副手盾牌同步到 Mannequin，主手仍为铁剑");
    await t.server.cmd("minecraft:item replace entity @e[tag=mv1,limit=1] weapon.offhand with minecraft:air");
    await waitFor(t, 4000, 200, async () => {
      const v = await militiaVisual(t, "@e[tag=mv1,limit=1]");
      return v && v.hand === "IRON_SWORD" && v.off === "AIR" ? v : null;
    }, "清空副手后 Mannequin 副手也清空");

    t.step("民兵重载持久化：区块卸载再加载后兵种、铭牌、主手武器、盔甲和 Mannequin 都恢复");
    const mv1Sel = "@e[tag=mv1,limit=1]";
    const pdcBefore = await t.server.cmd(`minecraft:data get entity ${mv1Sel} BukkitValues`, /has the following entity data/, 8000);
    t.check(/militia_role/.test(pdcBefore) && /WARRIOR/.test(pdcBefore) && /militia_weapon/.test(pdcBefore),
      `民兵角色和主手武器已写入 PDC（${pdcBefore.slice(0, 140)}）`);
    await tp(t, p, cx + 0.5, cy, cz + 0.5);
    // 只撤销民兵场地的 forceload 还不够：隔壁攻城苦力怕场地（-560）的 forceload 区块离这里只隔 1~2 个区块，
    // 区块票据传播会把民兵区块卡在「已加载但不刷实体」的 33 级，实体不会卸载；必须全部撤销再重新加载。
    await t.server.cmd("minecraft:forceload remove all");
    await waitFor(t, 30000, 500, async () => {
      const line = await t.server.cmd(`minecraft:execute if entity ${mv1Sel}`, /Test passed|Test failed/, 5000);
      return /failed/.test(line);
    }, "民兵所在区块卸载（实体从世界中移除）");
    await t.sleep(1500);
    await t.server.cmd("minecraft:save-all flush");
    await t.sleep(1000);
    await t.server.cmd("minecraft:forceload add -614 -614 -586 -586");
    await tp(t, p, mx + 1.5, my, mz + 0.5);
    const reloadedFlags = await waitFor(t, 15000, 250, async () => {
      const f = await mobFlags(t, mv1Sel);
      return f && f.hand === "IRON_SWORD" && f.chest === "DIAMOND_CHESTPLATE" && f.head === "IRON_HELMET" ? f : null;
    }, "区块重载后民兵恢复主手铁剑和盔甲");
    t.check(reloadedFlags.hand === "IRON_SWORD" && reloadedFlags.chest === "DIAMOND_CHESTPLATE" && reloadedFlags.head === "IRON_HELMET",
      `区块重载后主手铁剑和盔甲都还在（${reloadedFlags.hand} / ${reloadedFlags.chest} / ${reloadedFlags.head}）`);
    const reloadedVis = await waitFor(t, 10000, 250, async () => {
      const v = await militiaVisual(t, mv1Sel);
      return v && v.count === 1 && v.name === "民兵_·_战士" && v.hand === "IRON_SWORD" && v.ohand === "IRON_SWORD"
          && v.chest === "DIAMOND_CHESTPLATE" ? v : null;
    }, "区块重载后 Mannequin 与铭牌恢复");
    t.check(reloadedVis.name === "民兵_·_战士" && reloadedVis.hand === "IRON_SWORD" && reloadedVis.ohand === "IRON_SWORD"
        && reloadedVis.chest === "DIAMOND_CHESTPLATE" && reloadedVis.count === 1,
      "区块重载后铭牌仍是「民兵 · 战士」，Mannequin 主手铁剑、胸甲同步，没有多余视觉实体");
    const reloadedTotal = await militiaVisual(t, mv1Sel);
    t.eq(reloadedTotal.total, 2, "区块重载后两只民兵各有一个视觉 Mannequin（没有泄漏）");

    t.step("民兵主手保护：运行中主手被清空后按持久化备份恢复");
    await t.server.cmd(`minecraft:item replace entity ${mv1Sel} weapon.mainhand with minecraft:air`);
    const guarded = await waitFor(t, 5000, 200, async () => {
      const f = await mobFlags(t, mv1Sel);
      return f && f.hand === "IRON_SWORD" ? f : null;
    }, "主手被清空后自动恢复铁剑");
    t.check(guarded.hand === "IRON_SWORD", "主手被清空后下一轮 AI tick 自动恢复铁剑");
    const guardedVis = await militiaVisual(t, mv1Sel);
    t.check(guardedVis && guardedVis.name === "民兵_·_战士" && guardedVis.hand === "IRON_SWORD",
      `恢复后铭牌和 Mannequin 仍为战士持铁剑（${guardedVis?.name} / ${guardedVis?.hand}）`);

    await tossEquip(t, p, "@e[tag=mv1,limit=1]", "bow");
    await waitFor(t, 6000, 250, async () => {
      const f = await mobFlags(t, "@e[tag=mv1,limit=1]");
      return f && f.hand === "BOW" ? f : null;
    }, "民兵捡起弓并切换成弓箭手");
    const visBow = await waitFor(t, 4000, 200, async () => {
      const f = await mobFlags(t, "@e[tag=mv1,limit=1]");
      const v = await militiaVisual(t, "@e[tag=mv1,limit=1]");
      return f && v && f.hand === "BOW" && v.ohand === "BOW" && v.hand === "BOW"
          && v.off === "AIR" && v.name === "民兵_·_弓箭手" ? v : null;
    }, "切换成弓箭手后 Mannequin 主手同步弓，铭牌更新为民兵 · 弓箭手");
    t.check(visBow.ohand === "BOW" && visBow.hand === "BOW" && visBow.off === "AIR" && visBow.name === "民兵_·_弓箭手",
      "Mannequin 同步弓、副手为空，铭牌更新为「民兵 · 弓箭手」");

    t.step("民兵战斗：发现怪物后自动攻击，并给附近玩家警报");
    const mAlarm = p.mark();
    await t.server.cmd(`minecraft:summon zombie ${mx + 5.5} ${my} ${mz + 0.5} {NoAI:1b,PersistenceRequired:1b,Tags:["mwt_enemy"]}`);
    await p.waitMsg(/村民民兵：发现/, 8000, mAlarm);
    const combatVis = await waitFor(t, 8000, 200, async () => {
      const vis = await militiaVisual(t, "@e[tag=mv1,limit=1]");
      return vis && vis.count === 1 && vis.dist != null && vis.dist <= 0.5 && vis.dyaw <= 25 ? vis : null;
    }, "战斗中 Mannequin 紧跟民兵位置和朝向");
    t.check(combatVis.dist <= 0.5 && combatVis.dyaw <= 25, `战斗时 Mannequin 位置/朝向同步（dist=${combatVis.dist}, dyaw=${combatVis.dyaw}）`);
    await waitFor(t, 18000, 300, async () => {
      const line = await t.server.cmd("minecraft:execute if entity @e[tag=mwt_enemy]", /Test passed|Test failed/, 5000);
      return /failed/.test(line);
    }, "民兵把测试僵尸打死");

    t.step("民兵死亡：视觉 Mannequin 立即清理，不掉落第二份装备");
    const mv1Before = await militiaVisual(t, "@e[tag=mv1,limit=1]");
    const mv1Uuid = mv1Before.owner;
    // 玩家先退到场地角落，免得自动入包/拾取把掉落物捡走，影响数量断言
    await tp(t, p, mx + 9.5, my, mz + 9.5);
    // 用 damage 走正常死亡流程：/kill 直接移除实体，不会掉装备
    await t.server.cmd("minecraft:damage @e[tag=mv1,limit=1] 1000 minecraft:generic by TestPlayer").catch(() => {});
    await waitFor(t, 6000, 200, async () => {
      const v = await militiaVisual(t, mv1Uuid);
      return v && v.count === 0 ? v : null;
    }, "民兵死亡后视觉 Mannequin 被清理");
    const afterDeath = await militiaVisual(t, mv1Uuid);
    t.eq(afterDeath.count, 0, "死亡后该民兵的视觉 Mannequin 数量为 0");
    t.eq(afterDeath.total, 1, "只剩另一只民兵的 1 个视觉 Mannequin（没有泄漏）");
    await t.sleep(600);
    for (const mat of ["BOW", "DIAMOND_CHESTPLATE", "IRON_HELMET", "IRON_LEGGINGS", "IRON_BOOTS"]) {
      const n = await itemCount(t, mx, my, mz, 14, mat);
      t.eq(n, 1, `民兵死亡后 ${mat} 正好掉 1 份（视觉 Mannequin 没有复制掉落）`);
    }

    // 清理
    await t.server.cmd("minecraft:kill @e[type=!player]").catch(() => {});
    await abandonAll(t, p);
    await adminOff(t, h);
  },
};