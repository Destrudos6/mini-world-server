// 菜单：没装资源包的玩家用箱子菜单。打开、翻页、点按钮、未解锁的按钮提示「Lv.X 解锁」。
import { resetPlayer, setLevel } from "./_lib.mjs";

export default {
  title: "菜单能打开、按钮能点",
  async run(t) {
    const p = await t.bot("TestPlayer");
    await resetPlayer(t, "TestPlayer");
    await setLevel(t, p, 0);

    t.step("/menu 打开箱子菜单");
    p.cmd("menu");
    await p.waitWindow(/^菜单$/);
    const names = p.slots().map((s) => s.name);
    for (const want of ["商店", "网页登录", "等级奖励", "回城", "回家", "暮色世界", "关闭"])
      t.check(names.some((n) => n.includes(want)), `菜单里有「${want}」`);
    t.check(!p.findSlot(/管理模式/), "普通玩家看不到「管理模式」按钮");

    t.step("未解锁的按钮：灰色 + 写明几级解锁，点了提示");
    const wb = p.findSlot(/^工作台$/);
    t.check(wb && wb.item === "gray_dye", `工作台是灰色染料（实际 ${wb && wb.item}）`);
    t.check(/Lv\.8 解锁/.test(wb.lore), `工作台说明里写着 Lv.8 解锁（实际：${wb.lore}）`);
    let m = p.mark();
    await p.click(wb.slot);
    await p.waitMsg(/工作台 在 Lv\.8 解锁/, 5000, m);

    t.step("等级奖励页 → 返回");
    await p.click(/^等级奖励$/);
    const lw = await p.waitWindow(/^等级奖励$/);
    const lv = p.slots(lw).filter((s) => /^Lv\.\d+/.test(s.name));
    t.check(lv.length >= 40, `等级奖励页列出了 ${lv.length} 个等级`);
    await p.click(/^返回$/);
    await p.waitWindow(/^菜单$/);

    t.step("商店按钮打开箱子商店");
    await p.click(/^商店$/);
    await p.waitWindow(/^商店 · /);
    t.check(p.findSlot(/金币$/), "商店底部显示金币余额");
    await p.click(/^返回菜单$/);
    await p.waitWindow(/^菜单$/);

    t.step("暮色世界按钮：关界面并把说明发到聊天栏");
    m = p.mark();
    await p.click(/^暮色世界$/);
    await p.waitMsg(/暮色/, 5000, m);
    t.check(!p.bot.currentWindow, "点完界面关掉了");

    t.step("关闭按钮");
    p.cmd("menu");
    await p.waitWindow(/^菜单$/);
    await p.click(/^关闭$/);
    await t.sleep(500);
    t.check(!p.bot.currentWindow, "点「关闭」后界面关掉");
  },
};
