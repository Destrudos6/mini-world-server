// 传送冷却：所有玩家传送入口共享、成功后才开始计时；失败传送不消耗冷却；
// /home 连续使用第二次被拒并提示剩余秒数；/spawn、/tpa/tpaccept、菜单回家同样受限；
// /home、/spawn 的别名不能绕过；管理员（管理模式/OP）不受冷却限制，管理 /tp 仍可用。
// 测试服把冷却缩到 5 秒（tests/server-overrides.txt，正式默认 10 秒）。
import { resetPlayer, setLevel, adminOn, adminOff, arena, tp } from "./_lib.mjs";

const X = 420, Y = 64, Z = 420;

async function openMenu(p) {
  p.cmd("menu");
  await p.waitWindow(/^菜单$/);
}

async function openHomes(p) {
  await openMenu(p);
  await p.click(/^回家 \/ 我的家$/);
  return p.waitWindow(/^我的家$/);
}

async function clearHomes(p) {
  await openHomes(p);
  for (let i = 0; i < 10; i++) {
    const del = p.findSlot(/^删除：/);
    if (!del) break;
    await p.click(del.slot);
    await p.waitWindow(/^删除家/);
    await p.click(/^确定$/);
    await p.waitWindow(/^我的家$/);
  }
  if (p.findSlot(/^删除：/)) throw new Error("清理旧的家失败");
}

async function waitNear(p, x, z, ms = 10000) {
  const t0 = Date.now();
  while (Date.now() - t0 < ms) {
    if (Math.abs(p.pos.x - x) < 3 && Math.abs(p.pos.z - z) < 3) return;
    await new Promise((r) => setTimeout(r, 250));
  }
  throw new Error(`${p.name} 没传送到 (${x}, ${z})，现在在 (${p.pos.x.toFixed(1)}, ${p.pos.z.toFixed(1)})`);
}

async function waitFar(p, x, z, min = 30, ms = 10000) {
  const t0 = Date.now();
  while (Date.now() - t0 < ms) {
    if (Math.hypot(p.pos.x - x, p.pos.z - z) > min) return;
    await new Promise((r) => setTimeout(r, 250));
  }
  throw new Error(`${p.name} 没有离开 (${x}, ${z})，现在在 (${p.pos.x.toFixed(1)}, ${p.pos.z.toFixed(1)})`);
}

async function waitCooldown(p, since) {
  return p.waitMsg(/传送冷却中，还要 (\d+) 秒/, 5000, since);
}

export default {
  title: "传送冷却：共享、成功后计时、失败不消耗、菜单/别名/管理员",
  timeout: 300000,
  async run(t) {
    const p = await t.bot("TestPlayer");
    const h = await t.bot("Hachimew");
    await resetPlayer(t, "TestPlayer");
    await resetPlayer(t, "Hachimew");
    await setLevel(t, p, 4); // 能建 2 个家：只有一个家时 /home 任意名字都会回家（Essentials 行为）
    await arena(t, X, Y, Z, 10);

    t.step("准备：在场地中心建家 home、旁边建 home2，人站到 4 格外");
    await clearHomes(p);
    p.closeWindow();
    await tp(t, p, X + 0.5, Y, Z + 0.5);
    await openHomes(p);
    await p.click(/^在脚下新建家：home$/);
    await p.waitWindow(/^把脚下设成新家「home」？$/);
    await p.click(/^确定$/);
    await p.waitWindow(/^我的家$/);
    t.check(p.findSlot(/^回家：home$/), "建好家 home");
    p.closeWindow();
    await tp(t, p, X - 4.5, Y, Z + 0.5);
    await openHomes(p);
    await p.click(/^在脚下新建家：home2$/);
    await p.waitWindow(/^把脚下设成新家「home2」？$/);
    await p.click(/^确定$/);
    await p.waitWindow(/^我的家$/);
    p.closeWindow();
    await tp(t, p, X + 4.5, Y, Z + 0.5);

    t.step("失败传送不消耗冷却：/home 不存在的家失败后，立刻 /home 还能成功");
    p.cmd("home no_such_home");
    await t.sleep(900);
    t.check(Math.abs(p.pos.x - (X + 4.5)) < 3, "不存在的家没有传送");
    // 多个家时 /home 不带名字只列出家名；删掉 home2 回到单家，后面的 /home 才会直接回家
    await openHomes(p);
    await p.click((await p.findSlot(/^删除：home2$/)).slot);
    await p.waitWindow(/^删除家/);
    await p.click(/^确定$/);
    await p.waitWindow(/^我的家$/);
    p.closeWindow();
    p.cmd("home");
    await waitNear(p, X + 0.5, Z + 0.5);
    t.note("上一条失败命令没有开始冷却，紧接着的 /home 成功回到家");

    t.step("连续 /home 第二次被拒，提示剩余秒数");
    let m = p.cmd("home");
    let line = await waitCooldown(p, m);
    let left = Number(line.text.match(/还要 (\d+) 秒/)[1]);
    t.check(left >= 1 && left <= 5, `/home 冷却提示剩余 ${left} 秒`);

    t.step("/spawn 与别名共享同一冷却，不能换命令绕过");
    m = p.cmd("spawn");
    await waitCooldown(p, m);
    t.check(Math.abs(p.pos.x - (X + 0.5)) < 3 && Math.abs(p.pos.z - (Z + 0.5)) < 3, "冷却中 /spawn 被拒绝，没有回城");
    m = p.cmd("espawn");
    await waitCooldown(p, m);
    t.check(Math.abs(p.pos.x - (X + 0.5)) < 3 && Math.abs(p.pos.z - (Z + 0.5)) < 3, "/espawn 别名同样被冷却拦住");
    m = p.cmd("essentials:home");
    await waitCooldown(p, m);
    t.check(Math.abs(p.pos.x - (X + 0.5)) < 3 && Math.abs(p.pos.z - (Z + 0.5)) < 3, "/essentials:home 命名空间写法同样被拦住");
    const hm = h.mark();
    m = p.cmd("call Hachimew");
    await waitCooldown(p, m);
    await t.sleep(500);
    t.check(!h.msgs.slice(hm).some((x) => /想传送到你这里/.test(x.text)), "/call（tpa 别名）冷却中被拒，没有发出请求");

    t.step("冷却结束后 /spawn 成功，并开始新的共享冷却");
    await t.sleep(5300);
    p.cmd("spawn");
    await waitFar(p, X + 0.5, Z + 0.5, 30);
    t.check(true, "/spawn 回到出生点");

    t.step("菜单回家同样受冷却限制：冷却中点了不传送");
    await openHomes(p);
    m = p.mark();
    await p.click(/^回家：home$/);
    await waitCooldown(p, m);
    t.check(Math.hypot(p.pos.x - (X + 0.5), p.pos.z - (Z + 0.5)) > 30, "冷却中菜单点 home 被拒绝，人还在出生点附近");

    t.step("冷却结束后菜单点 home 可以回家");
    await t.sleep(5300);
    await openHomes(p);
    await p.click(/^回家：home$/);
    await waitNear(p, X + 0.5, Z + 0.5);
    t.check(true, "冷却结束后菜单回家成功");

    t.step("/tpa 被接受后的传送也计入共享冷却");
    await t.sleep(5300);
    await tp(t, h, X + 6.5, Y, Z + 6.5);
    const hMark = h.mark();
    p.cmd("tpa Hachimew");
    await h.waitMsg(/想传送到你这里/, 5000, hMark);
    h.cmd("tpaccept");
    await waitNear(p, X + 6.5, Z + 6.5);
    t.check(true, "Hachimew 接受 /tpa 后，TestPlayer 传送到他身边");
    m = p.cmd("home");
    await waitCooldown(p, m);
    t.check(Math.abs(p.pos.x - (X + 6.5)) < 3 && Math.abs(p.pos.z - (Z + 6.5)) < 3, "刚被 /tpa 传送后 /home 也被共享冷却拦住");

    t.step("/tpaccept 按实际被传送的人检查：发送者 /home 名字 冷却中时不能借接受请求绕过");
    await t.sleep(5300);
    let mark = h.mark();
    p.cmd("tpa Hachimew");
    await h.waitMsg(/想传送到你这里/, 5000, mark);
    m = p.cmd("home home");
    await waitNear(p, X + 0.5, Z + 0.5); // 用名字回家成功，发送者进入冷却
    mark = h.mark();
    h.cmd("tpaccept");
    await h.waitMsg(/对方传送冷却中，还要 \d+ 秒/, 5000, mark);
    t.check(Math.abs(p.pos.x - (X + 0.5)) < 3 && Math.abs(p.pos.z - (Z + 0.5)) < 3, "发送者冷却中，/tpaccept 被拒绝，请求还留着");
    await t.sleep(5300);
    h.cmd("tpaccept");
    await waitNear(p, X + 6.5, Z + 6.5);
    t.check(true, "发送者冷却结束后，同一请求可以被接受");

    t.step("管理员（管理模式/OP）无冷却，管理 /tp 可用");
    await adminOn(t, h);
    const adminMark = h.mark();
    h.cmd("spawn");
    await waitFar(h, X + 0.5, Z + 0.5, 30);
    await tp(t, h, X + 6.5, Y, Z + 6.5);
    h.cmd("spawn");
    await waitFar(h, X + 0.5, Z + 0.5, 30);
    t.check(!h.msgs.slice(adminMark).some((x) => /传送冷却中/.test(x.text)), "管理员连续 /spawn 没有冷却提示");
    await t.sleep(5300);
    await tp(t, p, X + 4.5, Y, Z + 0.5);
    p.cmd("home"); // 先让普通玩家成功回家，进入冷却
    await waitNear(p, X + 0.5, Z + 0.5);
    await tp(t, h, X + 6.5, Y, Z + 6.5);
    h.cmd("tp TestPlayer Hachimew");
    await waitNear(p, X + 6.5, Z + 6.5);
    t.check(true, "管理模式下 /tp TestPlayer Hachimew 把冷却中的普通玩家拉过来");
    await adminOff(t, h);
  },
};
