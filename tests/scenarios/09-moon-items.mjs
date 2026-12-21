// 代表性月相道具：管理员 /jh give 给普通玩家，普通玩家实际使用，检查效果。
//   飞行券包（右键 → 网页加 3 张全图飞行券）、催熟粉（右键耕地 → 小麦长满）、连锁斧（砍一块 → 整棵树倒）、
//   处决剑（血量低于 20% 的怪一刀死）、血瓶（喝了回满血）
import vec3 from "vec3";
import { adminOn, adminOff, resetPlayer, tp, setLevel, entityNumber, arena } from "./_lib.mjs";

const { Vec3 } = vec3;
const X = -200, Y = 130, Z = 200;

export default {
  title: "代表性月相道具效果",
  timeout: 300000,
  async run(t) {
    const h = await t.bot("Hachimew");
    const p = await t.bot("TestPlayer");
    await resetPlayer(t, "TestPlayer");
    await setLevel(t, p, 0);
    await adminOn(t, h);
    await arena(t, X, Y, Z, 8, "grass_block", 10);
    await tp(t, p, X + 0.5, Y, Z + 0.5);

    const give = async (id, n = 1) => {
      const m = h.mark();
      h.cmd(`jh give TestPlayer ${id} ${n}`);
      await h.waitMsg(/已给 TestPlayer/, 5000, m);
      await t.sleep(500);
    };

    t.step("飞行券包：右键 → 全图飞行券 +3");
    const before = (await t.worker.player("TestPlayer")).fly_global;
    await give("fly_pack");
    let item = await p.waitItem(/飞行券包/);
    await p.hold(/飞行券包/);
    let m = p.mark();
    p.bot.activateItem();
    await p.waitMsg(/获得 3 张全图飞行券/, 8000, m);
    const after = (await t.worker.player("TestPlayer")).fly_global;
    t.eq(after - before, 3, "网页上全图飞行券多了 3 张");
    t.check(!p.has(/飞行券包/), "飞行券包用掉了");

    t.step("催熟粉：右键耕地，半径内小麦直接长成");
    for (const dx of [2, 3]) {
      await t.server.cmd(`minecraft:setblock ${X + dx} ${Y - 1} ${Z} farmland[moisture=7]`);
      await t.server.cmd(`minecraft:setblock ${X + dx} ${Y} ${Z} wheat[age=0]`);
    }
    await give("grow_powder", 8);
    await p.waitItem(/催熟粉/);
    await p.hold(/催熟粉/);
    await t.sleep(500);
    const crop = p.bot.blockAt(new Vec3(X + 2, Y, Z));
    await p.bot.lookAt(crop.position.offset(0.5, 0.3, 0.5), true);
    await p.bot.activateBlock(crop).catch((e) => t.trace("activateBlock：" + e.message));
    await t.sleep(1200);
    for (const dx of [2, 3]) {
      const b = p.bot.blockAt(new Vec3(X + dx, Y, Z));
      t.eq(Number(b?.getProperties?.().age), 7, `(${X + dx},${Y},${Z}) 的小麦长满了`);
    }

    t.step("连锁斧：砍最下面一块原木，整棵树倒下");
    await t.server.cmd(`minecraft:fill ${X - 3} ${Y} ${Z - 3} ${X - 3} ${Y + 5} ${Z - 3} oak_log`);
    await give("tree_axe");
    await p.waitItem(/连锁斧/);
    await p.hold(/连锁斧/);
    await tp(t, p, X - 1.5, Y, Z - 2.5);
    const log = p.bot.blockAt(new Vec3(X - 3, Y, Z - 3));
    await p.bot.lookAt(log.position.offset(0.5, 0.5, 0.5), true);
    await p.bot.dig(log, true);
    await t.sleep(1500);
    let left = 0;
    for (let dy = 0; dy <= 5; dy++) if (p.bot.blockAt(new Vec3(X - 3, Y + dy, Z - 3))?.name === "oak_log") left++;
    t.eq(left, 0, "6 块原木全倒了");

    t.step("处决剑：劫掠兽剩 25 血（上限 150 的 17%）→ 一刀斩杀");
    await t.server.cmd("minecraft:kill @e[type=item]");
    await tp(t, p, X + 0.5, Y, Z + 0.5, 0, 0);
    await t.server.cmd(`minecraft:summon ravager ${X + 0.5} ${Y} ${Z + 2.5} {NoAI:1b,Tags:["mwt_exec"]}`);
    await t.sleep(500);
    const max = await entityNumber(t, "@e[tag=mwt_exec,limit=1]", "attributes[{id:\"minecraft:max_health\"}].base");
    await t.server.cmd(`data merge entity @e[tag=mwt_exec,limit=1] {Health:25f}`);
    await give("execute_sword");
    await p.waitItem(/处决剑/);
    await p.hold(/处决剑/);
    await t.sleep(1200); // 攻击冷却蓄满
    const target = Object.values(p.bot.entities).find((e) => e.name === "ravager" && e.position.distanceTo(p.pos) < 6);
    t.check(target, "机器人看到了劫掠兽");
    await p.bot.lookAt(target.position.offset(0, 1, 0), true);
    p.bot.attack(target);
    await t.sleep(1000);
    const alive = await t.server.cmd(`execute if entity @e[tag=mwt_exec]`, /Test passed|Test failed/, 5000);
    t.check(/failed/.test(alive), `劫掠兽一刀被斩杀（最大血量 ${max}）`);

    t.step("洞穴探测器：冷却写进玩家 PDC（重启不丢）");
    await give("ore_finder");
    await p.waitItem(/洞穴探测器/);
    await p.hold(/洞穴探测器/);
    await t.sleep(500);
    p.bot.activateItem();
    await t.sleep(800);
    const cd = await entityNumber(t, "TestPlayer", 'BukkitValues."jianghu:jh_cd_ore_finder"');
    t.check(cd > Date.now() + 20000 && cd < Date.now() + 45000, `PDC 里 jh_cd_ore_finder 是 30 秒后的到期毫秒时间戳（${cd}）`);

    t.step("血瓶：受伤后喝下回满血");
    await t.server.cmd("damage TestPlayer 12 minecraft:generic");
    await t.sleep(800);
    t.check(p.bot.health <= 10, `先掉血到 ${p.bot.health}`);
    await give("blood_potion");
    await p.waitItem(/血瓶/);
    await p.hold(/血瓶/);
    await p.bot.consume().catch((e) => t.trace("consume：" + e.message));
    await t.sleep(1000);
    t.check(p.bot.health >= 19.5, `喝完血量 ${p.bot.health}（满血 20）`);

    await t.server.cmd("minecraft:kill @e[type=item]");
    await adminOff(t, h);
  },
};
