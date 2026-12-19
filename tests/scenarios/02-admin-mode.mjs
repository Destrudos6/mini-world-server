// 管理模式：admins.txt 里的人平时不是 OP；菜单开（要确认）→ OP、能切创造、菜单多「管理员」；关 → 撤 OP、回生存；
// 控制台 deop 后不会被自动加回；退出再进默认是关的。
import { adminOn, isOp, resetPlayer } from "./_lib.mjs";

export default {
  title: "管理模式开关（默认非 OP、deop 不回来）",
  timeout: 240000,
  async run(t) {
    const h = await t.bot("Hachimew");
    await resetPlayer(t, "Hachimew");

    t.step("默认不是 OP：/gamemode creative 不生效");
    h.cmd("gamemode creative");
    await t.sleep(2000);
    t.eq(h.mode, "survival", "没开管理模式时切不了创造");
    t.check(!isOp(t, "Hachimew"), "ops.json 里没有 Hachimew");

    t.step("菜单 → 管理模式：关 → 确认页 → 确定");
    h.cmd("menu");
    await h.waitWindow(/^菜单$/);
    t.check(!h.findSlot(/^管理员$/), "管理模式关着时菜单里没有「管理员」");
    let m = h.mark();
    await h.click(/管理模式：关/);
    await h.waitWindow(/开启管理模式/);
    await h.click(/^确定$/);
    await h.waitMsg(/已开启管理模式/, 8000, m);
    await t.sleep(800);
    t.check(isOp(t, "Hachimew"), "开启后 ops.json 里有 Hachimew");
    await h.waitMsg(/\[管理\].*Hachimew 开启了管理模式/, 5000, m);

    t.step("管理模式下能切创造，菜单里有「管理员」");
    h.cmd("gamemode creative");
    await t.sleep(1500);
    t.eq(h.mode, "creative", "管理模式下 /gamemode creative 生效");
    h.cmd("menu");
    await h.waitWindow(/^菜单$/);
    t.check(h.findSlot(/^管理员$/), "菜单里出现「管理员」按钮");
    await h.click(/^管理员$/);
    await h.waitWindow(/^管理员/);
    t.check(h.slots().length > 3, "管理员菜单打开了，有按钮");
    h.closeWindow();

    t.step("菜单关闭管理模式：撤 OP、回生存");
    h.cmd("menu");
    await h.waitWindow(/^菜单$/);
    m = h.mark();
    await h.click(/管理模式：开/);
    await h.waitMsg(/已关闭管理模式/, 8000, m);
    await t.sleep(1000);
    t.eq(h.mode, "survival", "关掉后切回生存");
    t.check(!isOp(t, "Hachimew"), "关掉后 ops.json 里没有 Hachimew");

    t.step("聊天命令开管理模式，然后控制台 deop：管理模式跟着关，而且不会被自动加回");
    await adminOn(t, h);
    t.check(isOp(t, "Hachimew"), "/jh adminmode + /jh ok 开启成功");
    m = h.mark();
    await t.server.cmd("deop Hachimew");
    await h.waitMsg(/你被撤掉了 OP，管理模式已关闭/, 8000, m);
    t.step("等 65 秒（插件每分钟检查一次 OP 名单），确认没有被加回 OP");
    await t.sleep(65000);
    t.check(!isOp(t, "Hachimew"), "65 秒后 ops.json 里仍然没有 Hachimew");
    h.cmd("gamemode creative");
    await t.sleep(1500);
    t.eq(h.mode, "survival", "deop 后切不了创造");

    t.step("开着管理模式退出再进：默认关");
    await adminOn(t, h);
    await h.quit();
    await t.sleep(1500);
    t.check(!isOp(t, "Hachimew"), "退出后 OP 被撤掉");
    const h2 = await t.bot("Hachimew");
    t.eq(h2.mode, "survival", "重新进服是生存模式");
    t.check(!isOp(t, "Hachimew"), "重新进服不是 OP");
  },
};
