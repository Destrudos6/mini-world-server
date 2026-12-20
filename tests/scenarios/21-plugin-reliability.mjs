// 插件可靠性：打怪金币正常只入账一次；网页断开（连接失败）时金币留在队列里，
// 网页恢复后自动补发且只补一次；每日复活/世界事件的状态文件原子写入不残留临时文件。
// 注：本地网页需要能停能起，MWT_ATTACH=1 接入已有环境时跳过断网部分。
import fs from "node:fs";
import { sleep } from "../harness/util.mjs";
import { resetPlayer, waitWebPlayer, arena, tp } from "./_lib.mjs";

async function coinsOf(t, name) {
  const p = await t.worker.player(name);
  if (!p) throw new Error(`网页上找不到玩家 ${name}`);
  return p.coins;
}

async function waitCoins(t, name, want, timeout = 25000) {
  const t0 = Date.now();
  let last = null;
  while (Date.now() - t0 < timeout) {
    last = await coinsOf(t, name);
    if (last === want) return last;
    await sleep(300);
  }
  throw new Error(`等金币变成 ${want} 超时（当前 ${last}）`);
}

async function killOne(t, x, y, z) {
  await t.server.cmd(`minecraft:summon minecraft:wither_skeleton ${x} ${y} ${z} {PersistenceRequired:1b,Tags:["mwt"]}`);
  await sleep(500);
  await t.server.cmd(`minecraft:damage @e[tag=mwt,type=minecraft:wither_skeleton,limit=1] 100 minecraft:player_attack by TestPlayer`);
  await sleep(500);
}

export default {
  title: "插件可靠性：金币断网不丢、不重复入账，状态文件原子保存",
  timeout: 180000,
  async run(t) {
    const p = await t.bot("TestPlayer");
    await resetPlayer(t, "TestPlayer");
    await waitWebPlayer(t, "TestPlayer");
    await t.worker.admin("reset", "TestPlayer", 0);
    await sleep(6000); // 等插件同步把重置后的金币缓存刷新过来
    await t.server.cmd("minecraft:kill @e[tag=mwt]").catch(() => {});
    await arena(t, -300, 150, -300, 8);
    await tp(t, p, -300.5, 150, -300.5);
    const base = await coinsOf(t, "TestPlayer");

    t.step("正常击杀：1 金币成功入账，多等一轮 flush 也不会重复加");
    await killOne(t, -302.5, 150, -300.5);
    await waitCoins(t, "TestPlayer", base + 1, 15000);
    await sleep(6500);
    t.eq(await coinsOf(t, "TestPlayer"), base + 1, "只入账一次（接着等了一轮 5 秒 flush）");

    if (process.env.MWT_ATTACH === "1") {
      t.skip("接入模式（MWT_ATTACH=1）不能停启本地网页，跳过断网保留金币测试");
    }

    t.step("网页断开时击杀：连接失败后金币保留在队列里，恢复后自动补发且只补一次");
    const mark = t.server.mark();
    await t.worker.stop();
    await sleep(800);
    await killOne(t, -302.5, 150, -300.5);
    const warn = await t.server.waitLog(/击杀金币提交失败，稍后重试/, 15000, mark);
    t.check(/击杀金币提交失败，稍后重试/.test(warn), `网页连不上时记了待重试日志：${warn.trim()}`);
    await t.worker.start();
    await waitCoins(t, "TestPlayer", base + 2, 25000);
    await sleep(6500);
    t.eq(await coinsOf(t, "TestPlayer"), base + 2, "恢复后补发了 1 金币，之后不再重复加");

    t.step("状态文件原子保存后不残留 .tmp 文件、内容可读");
    const worldEvents = t.server.file("plugins/MiniWorld/world-events.yml");
    t.check(fs.existsSync(worldEvents), "world-events.yml 存在（插件重置后已落盘）");
    t.check(!fs.existsSync(worldEvents + ".tmp"), "world-events.yml 没有留下 .tmp 临时文件");
    t.check(/^day:\s*\d+/m.test(fs.readFileSync(worldEvents, "utf8")), "world-events.yml 是正常 YAML");
    const revives = t.server.file("plugins/MiniWorld/revives.yml");
    if (fs.existsSync(revives)) {
      t.check(!fs.existsSync(revives + ".tmp"), "revives.yml 没有留下 .tmp 临时文件");
      t.check(/^players:/m.test(fs.readFileSync(revives, "utf8")), "revives.yml 是正常 YAML");
    }
  },
};
