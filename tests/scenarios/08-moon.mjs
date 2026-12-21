// 月相：管理员开/关血月、黑月、死月（全服标题、怪被加强、结束广播）；月相凋零召唤、伤害按血量倍数折算、能打死。
import { adminOn, adminOff, resetPlayer, tp, entityNumber, arena } from "./_lib.mjs";

const MOONS = [
  { cmd: "bloodmoon", title: /血月升起/, end: /血月退去/, pdc: 1 },
  { cmd: "blackmoon", title: /黑月降临/, end: /黑月退去/, pdc: 2 },
  { cmd: "deathmoon", title: /死月降临/, end: /死月退去/, pdc: 3 },
];

export default {
  title: "月相切换与月相凋零",
  timeout: 300000,
  async run(t) {
    const h = await t.bot("Hachimew");
    const p = await t.bot("TestPlayer");
    await resetPlayer(t, "Hachimew");
    await adminOn(t, h);
    await t.server.cmd("minecraft:gamerule mob_griefing false"); // 凋零别把测试场地炸了
    await arena(t, -300, 150, -300, 24);
    await tp(t, h, -300.5, 150, -300.5);
    await tp(t, p, -305.5, 150, -300.5);

    for (const mo of MOONS) {
      t.step(`/jh ${mo.cmd}：开始（先放一只僵尸在外面，看它会不会一起变强）`);
      await t.server.cmd("minecraft:kill @e[tag=mwt]");
      await t.server.cmd(`minecraft:summon zombie -296 150 -296 {NoAI:1b,PersistenceRequired:1b,Tags:["mwt"]}`);
      await t.sleep(300);
      let m = p.mark();
      h.cmd(`jh ${mo.cmd}`);
      const first = await p.waitMsg(new RegExp(mo.title.source + "|" + mo.end.source), 8000, m);
      if (mo.end.test(first.text)) { // 上次没关掉（接到旧环境跑时会这样）：这一下是关，再开一次
        t.note(`${mo.cmd} 开始前已经开着，先关掉再测`);
        await t.server.cmd("minecraft:kill @e[tag=mwt]");
        await t.server.cmd(`minecraft:summon zombie -296 150 -296 {NoAI:1b,PersistenceRequired:1b,Tags:["mwt"]}`);
        await t.sleep(300);
        m = p.mark();
        h.cmd(`jh ${mo.cmd}`);
        await p.waitMsg(mo.title, 8000, m);
      }
      t.check(true, "其他玩家也看到了月相标题");
      const time = await t.server.cmd("minecraft:time query day", /Timeline minecraft:day is at (\d+)/, 5000); // 26.x：时间按 timeline 查
      const tm = Number(time.match(/is at (\d+)/)[1]) % 24000;
      t.check(tm >= 13000 && tm < 23000, `时间被拨到夜里（${tm}）`);

      t.step("已经在外面的怪被月相加强（实体上有 jianghu:blood 标记）");
      await t.sleep(500);
      const tag = await entityNumber(t, `@e[tag=mwt,limit=1]`, `BukkitValues."jianghu:blood"`);
      t.eq(tag, mo.pdc, `僵尸的月相标记是 ${mo.pdc}`);
      await t.server.cmd("minecraft:kill @e[tag=mwt]");

      t.step(`/jh ${mo.cmd}：再执行一次结束`);
      m = p.mark();
      h.cmd(`jh ${mo.cmd}`);
      await p.waitMsg(mo.end, 8000, m);
    }

    t.step("死月怪物拆墙：石头被拆掉、箱子保留，退去后石头复原");
    await t.server.cmd("minecraft:kill @e[tag=mwt]");
    await t.server.cmd("minecraft:setblock -305 150 -301 minecraft:stone");
    await t.server.cmd("minecraft:setblock -305 151 -301 minecraft:chest");
    await t.server.cmd("minecraft:fill -304 150 -301 -303 151 -301 minecraft:air");
    await t.server.cmd(`minecraft:summon zombie -303.5 150 -300.5 {NoAI:1b,PersistenceRequired:1b,Tags:["mwt_break"]}`);
    await t.sleep(300);
    let dm = p.mark();
    h.cmd("jh deathmoon");
    await p.waitMsg(/死月降临/, 8000, dm);
    let broken = false;
    for (let i = 0; i < 20 && !broken; i++) {
      await t.sleep(500);
      const r = await t.server.cmd("minecraft:execute if block -305 150 -301 minecraft:air", /Test passed|Test failed/, 5000);
      broken = /passed/.test(r);
    }
    t.check(broken, "死月僵尸拆掉了面前的石头");
    const kept = await t.server.cmd("minecraft:execute if block -305 151 -301 minecraft:chest", /Test passed|Test failed/, 5000);
    t.check(/passed/.test(kept), "带数据的箱子不会被拆");
    dm = p.mark();
    h.cmd("jh deathmoon");
    await p.waitMsg(/死月退去/, 8000, dm);
    await t.sleep(500);
    const restored = await t.server.cmd("minecraft:execute if block -305 150 -301 minecraft:stone", /Test passed|Test failed/, 5000);
    t.check(/passed/.test(restored), "死月退去后石头复原");
    await t.server.cmd("minecraft:kill @e[tag=mwt_break]");
    await t.server.cmd("minecraft:setblock -305 151 -301 minecraft:air");

    t.step("月相金币倍率只在主世界生效：下界、末地杀普通怪没有倍率，主世界对照有倍率");
    const NETHER = { dim: "minecraft:the_nether", x: 8, y: 110, z: 8 };
    const END = { dim: "minecraft:the_end", x: 8, y: 140, z: 8 };
    const OVER = { dim: "minecraft:overworld" };
    const runIn = (q, c) => q.dim === "minecraft:overworld" ? c : `minecraft:execute in ${q.dim} run ${c}`;
    for (const q of [NETHER, END]) {
      await t.server.cmd(`minecraft:execute in ${q.dim} run minecraft:forceload add ${q.x - 4} ${q.z - 4} ${q.x + 4} ${q.z + 4}`);
      let ok = false;
      for (let i = 0; i < 20 && !ok; i++) {
        await t.server.cmd(runIn(q, `minecraft:fill ${q.x - 4} ${q.y - 1} ${q.z - 4} ${q.x + 4} ${q.y - 1} ${q.z + 4} minecraft:stone`));
        await t.server.cmd(runIn(q, `minecraft:fill ${q.x - 4} ${q.y} ${q.z - 4} ${q.x + 4} ${q.y + 4} ${q.z + 4} minecraft:air`));
        const r = await t.server.cmd(`minecraft:execute in ${q.dim} if block ${q.x} ${q.y - 1} ${q.z} minecraft:stone`, /Test passed|Test failed/, 5000).catch(() => "");
        ok = /Test passed/.test(r);
        if (!ok) await t.sleep(500);
      }
      t.check(ok, `${q.dim} 的测试平台搭好了`);
    }
    // 用凋灵骷髅：基础平均 1 金币，倍率好算（血月 2 / 黑月 4 / 死月 10），而且下界、末地都能待
    const hit = async (q, bloodTag, expect) => {
      const nbt = `{NoAI:1b,PersistenceRequired:1b,Tags:["mwt_gold"]${bloodTag ? ',BukkitValues:{"jianghu:blood":2b}' : ""}}`;
      const pos = q.dim === "minecraft:overworld" ? "-296.5 150 -296.5" : `${q.x + 0.5} ${q.y} ${q.z + 0.5}`;
      await t.server.cmd(runIn(q, `minecraft:summon minecraft:wither_skeleton ${pos} ${nbt}`));
      await t.sleep(300);
      const m = h.mark();
      await t.server.cmd(runIn(q, `minecraft:damage @e[tag=mwt_gold,limit=1] 100000 minecraft:player_attack by Hachimew`));
      const got = await h.waitMsg(expect, 8000, m);
      t.check(true, `收到动作栏：${got.text}`);
      await t.server.cmd(runIn(q, `minecraft:kill @e[tag=mwt_gold]`));
    };

    let cm = p.mark();
    h.cmd("jh blackmoon");
    await p.waitMsg(/黑月降临/, 8000, cm);
    await tp(t, h, NETHER.x - 2.5, NETHER.y, NETHER.z - 2.5, 0, 0, NETHER.dim);
    await hit(NETHER, false, /^\+1 金币$/);
    await tp(t, h, -300.5, 150, -300.5);
    await hit(OVER, false, /^\+4 金币（黑月 4 倍）$/);
    cm = p.mark();
    h.cmd("jh blackmoon");
    await p.waitMsg(/黑月退去/, 8000, cm);

    cm = p.mark();
    h.cmd("jh deathmoon");
    await p.waitMsg(/死月降临/, 8000, cm);
    await tp(t, h, END.x - 2.5, END.y, END.z - 2.5, 0, 0, END.dim);
    await hit(END, false, /^\+1 金币$/);
    await tp(t, h, NETHER.x - 2.5, NETHER.y, NETHER.z - 2.5, 0, 0, NETHER.dim);
    await hit(NETHER, true, /^\+4 金币（黑月 4 倍）$/); // 带月相标记的怪在哪个维度都按标记算
    await tp(t, h, -300.5, 150, -300.5);
    await hit(OVER, false, /^\+10 金币（死月 10 倍！）$/);
    cm = p.mark();
    h.cmd("jh deathmoon");
    await p.waitMsg(/死月退去/, 8000, cm);
    for (const q of [NETHER, END]) {
      await t.server.cmd(runIn(q, `minecraft:kill @e[tag=mwt_gold]`));
      await t.server.cmd(`minecraft:execute in ${q.dim} run minecraft:forceload remove all`);
    }

    t.step("月相凋零：召唤血月凋零");
    let m = h.mark();
    h.cmd("jh moonwither blood");
    await h.waitMsg(/已在前方 15 格召唤/, 8000, m);
    await t.sleep(1500);
    const sel = `@e[type=minecraft:wither,limit=1,nbt={BukkitValues:{"jianghu:moon_wither":1}}]`;
    const hp0 = await entityNumber(t, sel, "Health");
    t.check(hp0 > 0, `找到了血月凋零（血量 ${hp0}）`);

    t.step("伤害按血量倍数折算：同样打 30 点，血月凋零掉的血应该是普通凋零的 1/3");
    // 先定住它：凋零的头颅打死玩家会给它回 5 血，测量就不准了（CI 上出现过 TestPlayer 被打死、比例算成 7.9）
    await t.server.cmd(`data merge entity ${sel} {NoAI:1b}`);
    await t.sleep(300);
    await t.server.cmd(`minecraft:summon wither -290 151 -300 {Tags:["mwt_w"],NoAI:1b}`);
    await t.sleep(600);
    const nsel = "@e[tag=mwt_w,limit=1]";
    const n0 = await entityNumber(t, nsel, "Health");
    const hpBefore = await entityNumber(t, sel, "Health");
    await t.server.cmd(`damage ${sel} 30 minecraft:player_attack by Hachimew`);
    await t.server.cmd(`damage ${nsel} 30 minecraft:player_attack by Hachimew`);
    await t.sleep(600);
    const hp1 = await entityNumber(t, sel, "Health");
    const n1 = await entityNumber(t, nsel, "Health");
    const ratio = (n0 - n1) / Math.max(0.01, hpBefore - hp1);
    t.check(ratio > 2.5 && ratio < 3.5, `普通凋零掉 ${(n0 - n1).toFixed(1)}，血月凋零掉 ${(hpBefore - hp1).toFixed(1)}，比例 ${ratio.toFixed(2)}（期望约 3）`);
    await t.server.cmd("minecraft:kill @e[tag=mwt_w]");

    t.step("打死它");
    m = h.mark();
    await t.server.cmd(`damage ${sel} 100000 minecraft:player_attack by Hachimew`);
    const win = await h.waitMsg(/Hachimew 击败了 血月凋零，掉落了 (.+)/, 8000, m);
    t.check(true, `全服广播击败，掉落：${win.text.replace(/.*掉落了 /, "")}`);

    await t.server.cmd("minecraft:gamerule mob_griefing true");
    await t.server.cmd("minecraft:time set 1000");
    await t.server.cmd("minecraft:kill @e[type=item]");
    await adminOff(t, h);
  },
};
