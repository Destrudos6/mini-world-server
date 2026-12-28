// 剧本共用的小步骤（文件名不以数字开头，不会被当成剧本）
import fs from "node:fs";
import { sleep } from "../harness/util.mjs";

/** 等插件把这个玩家同步到网页 */
export async function waitWebPlayer(t, name, timeout = 20000) {
  const t0 = Date.now();
  while (Date.now() - t0 < timeout) {
    const p = await t.worker.player(name);
    if (p) return p;
    await sleep(800);
  }
  throw new Error(`${name} 在线 ${timeout / 1000} 秒了，网页上还没有这个玩家（插件同步没跑？）`);
}

/**
 * 像网页管理员一样改等级（不经过游戏），然后等插件同步过来：
 * 网页记一条 setlevel 事件 → 插件下次同步（每 5 秒）执行 lp user … parent set → 玩家收到提示。
 */
export async function setLevel(t, bot, lv) {
  await waitWebPlayer(t, bot.name);
  const before = await t.worker.player(bot.name);
  const m = bot.mark();
  const sm = t.server.mark();
  await t.worker.admin("level", bot.name, lv, "set");
  if (before.level !== lv) {
    await bot.waitMsg(/管理员把你的等级调整为/, 15000, m);
    const group = lv === 0 ? "default" : "lv" + String(lv).padStart(2, "0");
    await t.server.waitLog(new RegExp(`parent.*${group}|${group}.*parent`, "i"), 10000, sm).catch(() => {});
  }
  // 再等一轮同步，让插件缓存（菜单、商店用的等级）也更新
  await sleep(6000);
  t.trace(`${bot.name} 等级已设为 Lv.${lv}`);
}

/** 管理员开管理模式（走聊天确认，和菜单按钮同一个逻辑） */
export async function adminOn(t, h) {
  let m = h.cmd("jh adminmode");
  await h.waitMsg(/确认：开启管理模式/, 8000, m);
  m = h.cmd("jh ok");
  await h.waitMsg(/已开启管理模式/, 8000, m);
  await sleep(500);
}
export async function adminOff(t, h) {
  const m = h.cmd("jh adminmode off");
  await h.waitMsg(/已关闭管理模式/, 8000, m);
  await sleep(500);
}

export function isOp(t, name) {
  return (t.server.readJson("ops.json") || []).some((o) => o.name.toLowerCase() === name.toLowerCase());
}

/**
 * 在 (x, y, z) 周围搭一块测试场地：先 forceload（没人去过的区块 fill 不了），
 * y-1 层铺 floor，y 到 y+height 清空。返回后再把机器人传过去，免得掉下去摔死。
 * forceload 刚加上时区块可能还没加载完，fill 会落空（人传过来直接从高空摔死），
 * 所以填完验证一次，没成功就再等再填，最多三次。
 */
export async function arena(t, x, y, z, r = 8, floor = "stone", height = 8) {
  await t.server.cmd(`minecraft:forceload add ${x - r} ${z - r} ${x + r} ${z + r}`, /chunk|区块|force/i, 15000).catch(() => {});
  // forceload 加上后区块是异步加载的，没加载完 fill 会落空（人传过来从高空摔死）。
  // 轮询 fill 中心方块，fill 成功（返回匹配数或 "No blocks were filled"）就说明加载好了
  for (let i = 0; i < 30; i++) {
    const line = await t.server.cmd(`minecraft:fill ${x} ${y - 2} ${z} ${x} ${y - 2} ${z} stone`, /fill|blocks|No blocks/i, 5000).catch(() => "");
    if (/fill|blocks/i.test(line)) break;
    await sleep(500);
  }
  // 原版 fill 一次最多改 32768 格：大场地（r=30、高 28）按层拆成几次清空气
  const span = 2 * r + 1;
  const layer = Math.max(1, Math.floor(30000 / (span * span)));
  const fill = () => {
    const ps = [
      t.server.cmd(`minecraft:fill ${x - r} ${y - 2} ${z - r} ${x + r} ${y - 2} ${z + r} stone`),
      t.server.cmd(`minecraft:fill ${x - r} ${y - 1} ${z - r} ${x + r} ${y - 1} ${z + r} ${floor}`),
    ];
    for (let yy = y; yy <= y + height; yy += layer) {
      ps.push(t.server.cmd(`minecraft:fill ${x - r} ${yy} ${z - r} ${x + r} ${Math.min(y + height, yy + layer - 1)} ${z + r} air`));
    }
    return Promise.all(ps);
  };
  for (let i = 0; i < 3; i++) {
    await fill();
    // 用 fill 检测：把中心方块替换成 floor 再查匹配数（fill ... replace 会返回替换了几个）
    const line = await t.server.cmd(`minecraft:fill ${x} ${y - 1} ${z} ${x} ${y - 1} ${z} ${floor}`, /fill|blocks|No blocks/i, 8000).catch(() => "");
    if (/fill|blocks/i.test(line)) return;
    await sleep(1500);
  }
  throw new Error(`搭测试场地失败：(${x},${y - 1},${z}) 不是 ${floor}（区块一直没加载？forceload 没生效？）`);
}

/** 把玩家传到某处并等落地（控制台 tp） */
export async function tp(t, bot, x, y, z, yaw = 0, pitch = 0, world = "minecraft:overworld") {
  await t.server.cmd(`minecraft:execute in ${world} run minecraft:tp ${bot.name} ${x} ${y} ${z} ${yaw} ${pitch}`);
  for (let i = 0; i < 30; i++) {
    await sleep(200);
    const p = bot.pos;
    if (Math.abs(p.x - x) < 1.5 && Math.abs(p.z - z) < 1.5) break;
  }
  await sleep(800);
}

/** 玩家现在在哪个维度（读服务器上的实体数据） */
export async function dimension(t, name) {
  const line = await t.server.cmd(`data get entity ${name} Dimension`, new RegExp(`${name} has the following entity data`), 8000);
  return (line.match(/"([^"]+)"/) || [])[1] || line;
}

/** 读实体某项数据（数字） */
export async function entityNumber(t, selector, pathExpr) {
  const line = await t.server.cmd(`data get entity ${selector} ${pathExpr}`, /has the following entity data|No entity was found|Found no elements/, 8000);
  const m = line.match(/entity data: (-?[\d.]+)/);
  return m ? Number(m[1]) : NaN;
}

/**
 * 每个剧本开始前把「全局」的世界状态恢复成刚开服的样子，免得上一个剧本留下的东西影响下一个：
 * 时间天气、gamerule、两个维度里的怪和掉落物、forceload 的测试平台、暮色的全服解锁记录和传送门连接。
 * 玩家自己的状态（背包、模式、位置）由各剧本开头的 resetPlayer 负责。
 */
export async function resetWorld(t) {
  const S = t.server;
  if (!S || !S.running) return;
  // 时间天气（月相、管理类剧本会改；08 号自己恢复过一部分，这里统一兜底）
  await S.cmd("minecraft:gamerule advance_time false").catch(() => {});
  await S.cmd("minecraft:gamerule advance_weather false").catch(() => {});
  await S.cmd("minecraft:gamerule mob_griefing true").catch(() => {});
  await S.cmd("minecraft:gamerule doMobSpawning true").catch(() => {});
  await S.cmd("minecraft:gamerule send_command_feedback true").catch(() => {});
  // 世界事件（战争/饥荒/瘟疫/死亡）会锁天气、记状态，剧本之间要先结束它并清掉状态
  await S.cmd("jh event end").catch(() => {});
  // 每日复活：19 号剧本会把人踢出去锁住、模拟跨日，剧本之间清回默认（今天、5 次）
  await S.cmd("jh revive day auto").catch(() => {});
  await S.cmd("jh revive reset all").catch(() => {});
  // 文化村庄：清掉方块、实体、进度、玩家声望和存档（剧本之间从零开始）
  await S.cmd("jh village removeall").catch(() => {});
  await S.cmd("minecraft:time set 1000").catch(() => {});
  await S.cmd("minecraft:weather clear").catch(() => {});
  // 主世界和暮色世界分开清：维度之间实体和 gamerule 都不共享
  for (const w of ["minecraft:overworld", "minecraft:world_twilight"]) {
    await S.cmd(`execute in ${w} run minecraft:gamerule spawn_mobs true`).catch(() => {});
    await S.cmd(`execute in ${w} run minecraft:kill @e[type=!player]`).catch(() => {});
  }
  await S.cmd("minecraft:forceload remove all").catch(() => {});
  // 暮色的全服解锁记录和建好的门（04 号会建；下一个剧本从「没解锁、没门」开始）
  for (const f of ["plugins/MiniWorld/twilight-state.yml", "plugins/MiniWorld/twilight-portals.yml", "plugins/MiniWorld/world-events.yml", "plugins/MiniWorld/villages.yml", "plugins/MiniWorld/village-players.yml"]) {
    try { fs.rmSync(S.file(f), { force: true }); } catch {}
  }
}

/** 清背包、回生存、回出生点，避免上一个剧本的状态带过来 */
export async function resetPlayer(t, name) {
  await t.server.cmd(`clear ${name}`);
  await t.server.cmd(`gamemode survival ${name}`);
  await t.server.cmd(`effect clear ${name}`);
  await t.server.cmd(`uitest vitals reset ${name}`).catch(() => {});
  await t.server.cmd(`spawn ${name}`); // 上一个剧本可能把人留在暮色世界
  await sleep(1500);
}

/** 把附近地上的掉落物都捡起来（一个个传过去，世界用 world 指定） */
export async function collectDrops(t, bot, world = "minecraft:overworld", radius = 16, ms = 10000) {
  const t0 = Date.now();
  while (Date.now() - t0 < ms) {
    const items = Object.values(bot.bot.entities).filter((e) => e.name === "item" && e.position.distanceTo(bot.pos) < radius);
    if (!items.length) return;
    items.sort((a, b) => a.position.distanceTo(bot.pos) - b.position.distanceTo(bot.pos));
    const it = items[0].position;
    await t.server.cmd(`minecraft:execute in ${world} run minecraft:tp ${bot.name} ${it.x.toFixed(2)} ${(it.y + 0.2).toFixed(2)} ${it.z.toFixed(2)}`);
    await sleep(900);
  }
}
