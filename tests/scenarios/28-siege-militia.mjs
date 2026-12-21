// 常态化攻城怪物 + 村民民兵 + 领地奖励缩水：
// 1) 领地奖励改为 Lv8/16/24/32/40 阶梯，降级/迁移时只收回未使用的额外格子，已圈好的领地保留；
// 2) 带工具主世界怪记得最后目击位置，玩家躲在方块后仍会拆挡路的方块；领地内不拆；
// 3) 攻城苦力怕约 1.7 倍，先有玩家仇恨才靠近引爆；玩家进创造/离线/走远会取消，墙后仍按记忆炸墙；
// 4) 民兵徽章合成配方、右键成年村民转化、只捡玩家丢的装备、分散巡逻、自动战斗与警报。
import { adminOn, adminOff, resetPlayer, setLevel, arena, tp, entityNumber } from "./_lib.mjs";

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

    await p.hold(/民兵徽章/);
    await p.bot.lookAt(vHigh.position.offset(0, 1, 0), true);
    await p.bot.activateEntity(vHigh);
    await t.sleep(700);
    const m1 = await mobFlags(t, "@e[tag=mv1,limit=1]");
    t.check(m1 && m1.militia === 1, `第 1 个村民变成民兵（${JSON.stringify(m1)}）`);
    await p.hold(/民兵徽章/);
    await p.bot.lookAt(vLow.position.offset(0, 1, 0), true);
    await p.bot.activateEntity(vLow);
    await t.sleep(700);
    const m2 = await mobFlags(t, "@e[tag=mv2,limit=1]");
    t.check(m2 && m2.militia === 1, "第 2 个村民也能变成民兵（没有 1 个据点最多 1 个的限制）");
    t.check(m1 && m1.home !== "-" && m2 && m2.home !== "-", `民兵据点锚定在附近的钟（${m1?.home} / ${m2?.home}）`);
    t.check(!p.bot.inventory.items().some((i) => i.name === "paper"), "两个民兵徽章都被消耗");

    t.step("民兵 AI：无敌人时围绕据点分散巡逻，不会挤在一起");
    await waitFor(t, 12000, 500, async () => {
      const a = await mobInfo(t, "@e[tag=mv1,limit=1]");
      const b = await mobInfo(t, "@e[tag=mv2,limit=1]");
      if (!a || !b) return null;
      const d = Math.hypot(a.x - b.x, a.z - b.z);
      return d >= 2.0 ? { a, b, d } : null;
    }, "两个民兵分散巡逻");

    t.step("民兵装备：只认玩家丢出的武器/盔甲，剑→战士、弓→弓箭手、铁甲自动穿上");
    await tp(t, p, mx + 1.5, my, mz + 0.5);
    await t.server.cmd("minecraft:give TestPlayer minecraft:iron_sword 1");
    let raw = (await p.waitItem(/铁剑|Iron Sword/i)) && p.bot.inventory.items().find((x) => /iron_sword/.test(x.name));
    await p.bot.lookAt(vHigh.position.offset(0, 1, 0), true);
    await p.bot.tossStack(raw);
    await waitFor(t, 6000, 250, async () => {
      const f = await mobFlags(t, "@e[tag=mv1,limit=1]");
      return f && f.hand === "IRON_SWORD" ? f : null;
    }, "民兵捡起铁剑并切换成战士");
    await t.server.cmd("minecraft:give TestPlayer minecraft:iron_chestplate 1");
    raw = (await p.waitItem(/铁胸甲|Iron Chestplate/i)) && p.bot.inventory.items().find((x) => /iron_chestplate/.test(x.name));
    await p.bot.lookAt(vHigh.position.offset(0, 1, 0), true);
    await p.bot.tossStack(raw);
    await waitFor(t, 6000, 250, async () => {
      const f = await mobFlags(t, "@e[tag=mv1,limit=1]");
      return f && f.chest === "IRON_CHESTPLATE" ? f : null;
    }, "民兵自动换上铁胸甲");
    await t.server.cmd("minecraft:give TestPlayer minecraft:bow 1");
    raw = (await p.waitItem(/弓|Bow/i)) && p.bot.inventory.items().find((x) => x.name === "bow");
    await p.bot.lookAt(vHigh.position.offset(0, 1, 0), true);
    await p.bot.tossStack(raw);
    await waitFor(t, 6000, 250, async () => {
      const f = await mobFlags(t, "@e[tag=mv1,limit=1]");
      return f && f.hand === "BOW" ? f : null;
    }, "民兵捡起弓并切换成弓箭手");

    t.step("民兵战斗：发现怪物后自动攻击，并给附近玩家警报");
    const mAlarm = p.mark();
    await t.server.cmd(`minecraft:summon zombie ${mx + 5.5} ${my} ${mz + 0.5} {NoAI:1b,PersistenceRequired:1b,Tags:["mwt_enemy"]}`);
    await p.waitMsg(/村民民兵：发现/, 8000, mAlarm);
    await waitFor(t, 18000, 300, async () => {
      const line = await t.server.cmd("minecraft:execute if entity @e[tag=mwt_enemy]", /Test passed|Test failed/, 5000);
      return /failed/.test(line);
    }, "民兵把测试僵尸打死");

    // 清理
    await t.server.cmd("minecraft:kill @e[type=!player]").catch(() => {});
    await abandonAll(t, p);
    await adminOff(t, h);
  },
};