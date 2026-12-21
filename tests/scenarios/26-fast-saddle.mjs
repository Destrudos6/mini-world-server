// 快马鞍：骑上装了快马鞍的马时速度/跳跃加成生效；下马、拆鞍后属性修饰符必须清除，不能残留在马身上。
import { sleep } from "../harness/util.mjs";
import { resetPlayer, tp, arena } from "./_lib.mjs";

// 测试服卡的时候共享的 adminOn/adminOff 只等 8 秒，这里放宽并允许重发一次
async function adminOn(t, h) {
  for (let attempt = 0; attempt < 3; attempt++) {
    const m = h.mark();
    h.cmd("jh adminmode");
    try { await h.waitMsg(/确认：开启管理模式/, 25000, m); } catch { continue; }
    const m2 = h.mark();
    h.cmd("jh ok");
    await h.waitMsg(/已开启管理模式/, 25000, m2);
    await sleep(500);
    return;
  }
  throw new Error("开启管理模式失败：一直没收到确认提示");
}
async function adminOff(t, h) {
  const m = h.mark();
  h.cmd("jh adminmode off");
  await h.waitMsg(/已关闭管理模式/, 25000, m).catch(() => {});
  await sleep(300);
}

const X = -260, Y = 130, Z = 260;
const HORSE = "@e[tag=mwt_saddle,limit=1]";

async function attr(t, id) {
  const line = await t.server.cmd(
    `minecraft:attribute ${HORSE} minecraft:${id} get`,
    /The value of attribute .* for entity Horse is -?[\d.]+|No entity was found/,
    20000,
  );
  const m = line.match(/ is (-?[\d.]+)/);
  if (!m) throw new Error(`读属性 ${id} 失败：${line}`);
  return Number(m[1]);
}

// 测试服负载高时 TPS 会掉，等 tick10（每 10 tick 跑一次）要留足时间
async function waitRatio(t, id, base, want, timeout = 25000) {
  const t0 = Date.now();
  let v = await attr(t, id);
  while (Math.abs(v / base - want) >= 0.01 && Date.now() - t0 < timeout) {
    await sleep(400);
    v = await attr(t, id);
  }
  return v;
}

// mineflayer 的 set_passengers 处理只在 packet 里包含自己时改 bot.vehicle，
// 下马包（乘客列表为空）不会清掉 bot.vehicle，这里按原始包自己记骑乘状态。
function watchRiding(p) {
  const st = { vehicleId: null };
  p.bot._client.on("set_passengers", ({ entityId, passengers }) => {
    if (passengers.includes(p.bot.entity.id)) st.vehicleId = entityId;
    else if (st.vehicleId === entityId) st.vehicleId = null;
  });
  return st;
}

async function waitVehicle(ride, p, want, timeout = 30000) {
  const t0 = Date.now();
  while (Date.now() - t0 < timeout) {
    if ((ride.vehicleId != null) === want) return ride.vehicleId;
    await sleep(150);
  }
  throw new Error(`${p.name} 在 ${timeout / 1000} 秒内没有${want ? "上马" : "下马"}（vehicle=${ride.vehicleId ?? "无"}）`);
}

// 用原版 /ride 让玩家下马（效果和玩家按 Shift 下马一样调用 stopRiding）；
// mineflayer 发的 player_input 潜行/跳跃在这个 ViaVersion 组合下不会让马下马。
async function dismount(t, p, ride) {
  await t.server.cmd(`minecraft:ride ${p.name} dismount`, /stopped riding|No entity|not riding|Only one entity|Can't/i, 20000);
  await waitVehicle(ride, p, false);
}

async function waitEnt(p, pred, timeout = 30000) {
  for (let i = 0; i < timeout / 300; i++) {
    const e = Object.values(p.bot.entities).find(pred);
    if (e) return e;
    await sleep(300);
  }
  return null;
}

export default {
  title: "快马鞍：骑着生效，下马/拆鞍后属性修饰符清除",
  timeout: 420000,
  async run(t) {
    const h = await t.bot("Hachimew");
    const p = await t.bot("TestPlayer");
    const ride = watchRiding(p);
    await resetPlayer(t, "Hachimew");
    await resetPlayer(t, "TestPlayer");
    await adminOn(t, h);
    await arena(t, X, Y, Z, 8, "grass_block", 8);
    await tp(t, p, X + 0.5, Y, Z + 0.5);

    const saddleNow = async () => t.server.cmd(
      `minecraft:data get entity ${HORSE} equipment.saddle`,
      /has the following entity data|Found no elements|No entity was found/,
      20000,
    ).catch((e) => String(e));

    const giveSaddle = async () => {
      const m = h.mark();
      h.cmd("jh give TestPlayer fast_saddle 1");
      await h.waitMsg(/已给 TestPlayer/, 20000, m);
      await p.waitItem(/快马鞍/, 20000);
      await p.hold(/快马鞍/);
      let saddle = "";
      for (let attempt = 0; attempt < 4 && !/fast_saddle/.test(saddle); attempt++) {
        await p.bot.lookAt(horse.position.offset(0, 1, 0), true);
        await p.bot.activateEntity(horse);
        for (let i = 0; i < 4; i++) {
          await sleep(500);
          saddle = await saddleNow();
          if (/fast_saddle/.test(saddle)) break;
        }
      }
      t.check(/fast_saddle/.test(saddle), `快马鞍装到了马鞍槽（${saddle.slice(0, 200)}）`);
    };

    t.step("召唤一匹驯服的马，装上快马鞍");
    await t.server.cmd("minecraft:kill @e[tag=mwt_saddle]", /Killed|No entity was found/, 20000).catch(() => {});
    await t.server.cmd(`minecraft:summon minecraft:horse ${X + 2.5} ${Y} ${Z + 0.5} {Tame:1b,PersistenceRequired:1b,Tags:["mwt_saddle"],NoAI:1b}`, /Summoned new|Unable to summon|No entity/, 20000);
    const horse = await waitEnt(p, (e) => e.name === "horse" && e.position.distanceTo(p.pos) < 8);
    t.check(horse, "机器人看到了测试马");
    await giveSaddle();
    const baseSpeed = await attr(t, "movement_speed");
    const baseJump = await attr(t, "jump_strength");
    t.note(`马的基础属性：速度 ${baseSpeed}，跳跃 ${baseJump}`);

    const mount = async () => {
      await p.bot.unequip("hand");
      await sleep(500);
      for (let i = 0; i < 5 && ride.vehicleId == null; i++) {
        await p.bot.lookAt(horse.position.offset(0, 1, 0), true);
        await p.bot.activateEntity(horse);
        await sleep(1000);
      }
      await waitVehicle(ride, p, true);
    };

    t.step("骑上去：移动速度 ×1.6、跳跃 ×1.4");
    await mount();
    let speed = await waitRatio(t, "movement_speed", baseSpeed, 1.6);
    let jump = await waitRatio(t, "jump_strength", baseJump, 1.4);
    t.check(Math.abs(speed / baseSpeed - 1.6) < 0.01, `骑乘时移动速度约为 1.6 倍（${baseSpeed} → ${speed}）`);
    t.check(Math.abs(jump / baseJump - 1.4) < 0.01, `骑乘时跳跃约为 1.4 倍（${baseJump} → ${jump}）`);

    t.step("下马：加在马身上的属性修饰符被清除，恢复基础值");
    await dismount(t, p, ride);
    speed = await waitRatio(t, "movement_speed", baseSpeed, 1);
    jump = await waitRatio(t, "jump_strength", baseJump, 1);
    t.check(Math.abs(speed / baseSpeed - 1) < 0.01, `下马后移动速度回到基础值（期望 ${baseSpeed}，实际 ${speed}）`);
    t.check(Math.abs(jump / baseJump - 1) < 0.01, `下马后跳跃回到基础值（期望 ${baseJump}，实际 ${jump}）`);

    t.step("再骑一次，骑乘中拆掉快马鞍：加成消失");
    await mount();
    speed = await waitRatio(t, "movement_speed", baseSpeed, 1.6);
    t.check(Math.abs(speed / baseSpeed - 1.6) < 0.01, `第二次骑乘速度仍为 1.6 倍（${speed}）`);
    await t.server.cmd(`minecraft:item replace entity ${HORSE} saddle with minecraft:air`, /Replaced|No entity/, 20000);
    speed = await waitRatio(t, "movement_speed", baseSpeed, 1);
    jump = await waitRatio(t, "jump_strength", baseJump, 1);
    t.check(Math.abs(speed / baseSpeed - 1) < 0.01, `拆鞍后移动速度回到基础值（实际 ${speed}）`);
    t.check(Math.abs(jump / baseJump - 1) < 0.01, `拆鞍后跳跃回到基础值（实际 ${jump}）`);
    if (ride.vehicleId != null) await dismount(t, p, ride);
    speed = await waitRatio(t, "movement_speed", baseSpeed, 1);
    jump = await waitRatio(t, "jump_strength", baseJump, 1);
    t.check(Math.abs(speed / baseSpeed - 1) < 0.01 && Math.abs(jump / baseJump - 1) < 0.01, `拆鞍（及下马）后没有残留修饰符（速度 ${speed}，跳跃 ${jump}）`);

    t.step("重新装上快马鞍再骑再下马：加成仍会生效并再次清除");
    await giveSaddle();
    await mount();
    speed = await waitRatio(t, "movement_speed", baseSpeed, 1.6);
    t.check(Math.abs(speed / baseSpeed - 1.6) < 0.01, `重新装鞍后速度恢复 1.6 倍（${speed}）`);
    await dismount(t, p, ride);
    speed = await waitRatio(t, "movement_speed", baseSpeed, 1);
    jump = await waitRatio(t, "jump_strength", baseJump, 1);
    t.check(Math.abs(speed / baseSpeed - 1) < 0.01, `再次下马后移动速度回到基础值（实际 ${speed}）`);
    t.check(Math.abs(jump / baseJump - 1) < 0.01, `再次下马后跳跃回到基础值（实际 ${jump}）`);

    await t.server.cmd(`minecraft:kill ${HORSE}`).catch(() => {});
    await t.server.cmd("minecraft:kill @e[type=item]").catch(() => {});
    await adminOff(t, h);
  },
};
