// 暮色世界建门仪式（机器人亲手做）：挖好的 2×2 坑里倒 4 桶水、四周 12 格种花、往水里扔一颗钻石 → 门出现。
// 没人到 Lv.20 时走进门被弹开；有人到 Lv.20 后全服解锁、能进；暮色世界那头有回程门，走进去回主世界。
import fs from "node:fs";
import vec3 from "vec3";
import { resetPlayer, setLevel, tp, dimension, arena } from "./_lib.mjs";

const { Vec3 } = vec3;
// 坑的西北角（水面那一层的 y）。X 每次不同：接到旧环境（MWT_ATTACH）反复跑时不会撞上上次的门
const X = 200 + (Math.floor(Date.now() / 1000) % 40) * 16, Y = 120, Z = 200;

export default {
  title: "暮色世界：建门、未解锁弹开、解锁后进出",
  timeout: 300000,
  async run(t) {
    const p = await t.bot("TestPlayer");
    await resetPlayer(t, "TestPlayer");
    await setLevel(t, p, 0);
    const fresh = !fs.existsSync(t.server.file("plugins/MiniWorld/twilight-state.yml"));
    if (!fresh) t.note("暮色世界在这个环境里已经解锁过（不是新环境），跳过「未解锁被弹开」那一步");

    t.step(`在 (${X},${Y},${Z}) 附近铺一块草地平台，挖 2×2 的坑（控制台搭场地）`);
    await arena(t, X, Y + 1, Z, 8, "grass_block");
    await t.server.cmd(`minecraft:fill ${X} ${Y} ${Z} ${X + 1} ${Y} ${Z + 1} air`);
    await tp(t, p, X - 1.5, Y + 1, Z + 0.5, -90, 0);
    for (let i = 0; i < 4; i++) await t.server.cmd(`minecraft:give TestPlayer water_bucket 1`);
    await t.server.cmd(`minecraft:give TestPlayer poppy 12`);
    await t.server.cmd(`minecraft:give TestPlayer diamond 1`);
    await tp(t, p, X - 1.5, Y + 1, Z + 0.5, -90, 0);
    await t.sleep(1000);

    t.step("机器人站在坑边，用水桶往坑里倒 4 桶水");
    // 站在坑西边那格草地的东沿，往坑底远一点的位置倒（太近会倒在坑边的草上）
    for (const [dx, dz] of [[1, 0], [0, 0], [1, 1], [0, 1]]) {
      await tp(t, p, X - 0.7, Y + 1, Z + dz + 0.5, -90, 0);
      await p.hold(/water_bucket|水桶/);
      await p.bot.lookAt(new Vec3(X + dx + 0.8, Y, Z + dz + 0.5), true);
      await t.sleep(200);
      p.bot.activateItem();
      await t.sleep(400);
      p.bot.deactivateItem();
      await t.sleep(300);
    }
    await t.sleep(800);
    for (const [dx, dz] of [[0, 0], [1, 0], [0, 1], [1, 1]]) {
      const b = p.bot.blockAt(new Vec3(X + dx, Y, Z + dz));
      t.check(b && b.name === "water" && Number(b.getProperties().level) === 0, `(${X + dx},${Y},${Z + dz}) 是水源（实际 ${b && b.name} ${JSON.stringify(b && b.getProperties())}）`);
    }

    t.step("在坑四周一圈 12 格种花");
    const ring = [];
    for (let dx = -1; dx <= 2; dx++) for (let dz = -1; dz <= 2; dz++) if (!(dx >= 0 && dx <= 1 && dz >= 0 && dz <= 1)) ring.push([dx, dz]);
    // 分两边站，保证够得着
    for (const side of [{ x: X - 2.5, z: Z + 0.5, yaw: -90, pick: (dx) => dx <= 0 }, { x: X + 3.5, z: Z + 0.5, yaw: 90, pick: (dx) => dx >= 1 }]) {
      await tp(t, p, side.x, Y + 1, side.z, side.yaw, 0);
      for (const [dx, dz] of ring.filter(([dx]) => side.pick(dx))) {
        const ground = p.bot.blockAt(new Vec3(X + dx, Y, Z + dz));
        await p.hold(/poppy|虞美人/);
        try { await p.bot.placeBlock(ground, new Vec3(0, 1, 0)); } catch (e) { t.trace(`放花 (${X + dx},${Y + 1},${Z + dz})：${e.message}`); }
        await t.sleep(250);
      }
    }
    await t.sleep(800);
    const flowers = ring.filter(([dx, dz]) => p.bot.blockAt(new Vec3(X + dx, Y + 1, Z + dz))?.name === "poppy").length;
    t.eq(flowers, 12, "12 格都种上了花");

    t.step("站在坑边，往水里扔一颗钻石");
    await tp(t, p, X - 0.5, Y + 1, Z + 0.5, -90, 0);
    await p.bot.lookAt(new Vec3(X + 1.0, Y + 0.3, Z + 0.5), true);
    await t.sleep(300);
    let m = p.mark();
    await p.hold(/diamond|钻石/);
    await p.bot.tossStack(p.bot.heldItem);
    for (let i = 0; i < 6; i++) { // 过程日志里记下钻石落在哪，失败时好查
      await t.sleep(400);
      const its = Object.values(p.bot.entities).filter((e) => e.name === "item" && e.position.distanceTo(p.pos) < 8);
      t.trace("掉落物位置：" + its.map((e) => e.position.toString()).join("、"));
    }
    await p.waitMsg(/暮色之门建好了/, 15000, m);
    await t.sleep(800);
    for (const [dx, dz] of [[0, 0], [1, 0], [0, 1], [1, 1]]) {
      const b = p.bot.blockAt(new Vec3(X + dx, Y, Z + dz));
      t.check(b && b.name === "end_portal", `(${X + dx},${Y},${Z + dz}) 变成了门（实际 ${b && b.name}）`);
    }
    t.check(!p.has(/diamond/), "钻石被门收走了");

    if (fresh) {
      t.step("没人到 Lv.20：走进门被弹开");
      m = p.mark();
      await tp(t, p, X + 1.0, Y + 0.3, Z + 1.0, -90, 0);
      await p.waitMsg(/暮色世界还没解锁/, 8000, m);
      await t.sleep(1500);
      t.check(/overworld/.test(await dimension(t, "TestPlayer")), "还在主世界");
      await tp(t, p, X - 2.5, Y + 1, Z + 0.5, -90, 0); // 离开门，免得一解锁就被传走
    }

    t.step("TestPlayer 到了 Lv.20 → 全服解锁 → 走进门到暮色世界");
    const m0 = p.mark();
    await setLevel(t, p, 20);
    await tp(t, p, X - 2.5, Y + 1, Z + 0.5, -90, 0);
    await t.sleep(3500); // 门有 3 秒防连跳
    m = p.mark();
    await tp(t, p, X + 1.0, Y + 0.3, Z + 1.0, -90, 0);
    // 插件每 30 秒、以及有人走进门时检查一次：有 Lv.20 的人在线就全服解锁并广播（可能在升级后、也可能在进门时）
    if (fresh) await p.waitMsg(/暮色世界向所有人开放了/, 15000, m0);
    await p.waitMsg(/^暮色世界$/, 30000, m);
    await t.sleep(1500);
    const dim = await dimension(t, "TestPlayer");
    t.check(/twilight/.test(dim), `进入了暮色世界（${dim}）`);
    t.check(fs.existsSync(t.server.file("plugins/MiniWorld/twilight-state.yml")), "解锁记录写进了 twilight-state.yml");

    t.step("暮色世界那头有回程门：往前走进去回主世界");
    await t.sleep(3500);
    const start = p.pos.clone();
    let back = false;
    p.bot.setControlState("forward", true);
    for (let i = 0; i < 12 && !back; i++) {
      await t.sleep(700);
      const d = await dimension(t, "TestPlayer");
      back = /overworld/.test(d);
    }
    p.bot.setControlState("forward", false);
    t.check(back, `走进回程门回到了主世界（出发点 ${start.floored()}）`);
    await t.sleep(1000);
    const pos = p.pos;
    t.check(Math.abs(pos.x - X) < 6 && Math.abs(pos.z - Z) < 6, `回到了主世界这边的门旁边（${pos.floored()}）`);
  },
};
