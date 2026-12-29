// 菜单：没装资源包的玩家用箱子菜单。打开、翻页、点按钮、未解锁的按钮提示「Lv.X 解锁」。
import { resetPlayer, setLevel } from "./_lib.mjs";
import { sleep } from "../harness/util.mjs";

export default {
  title: "菜单能打开、按钮能点",
  async run(t) {
    const p = await t.bot("TestPlayer");
    await resetPlayer(t, "TestPlayer");
    await setLevel(t, p, 0);
    await t.server.cmd("jh revive day auto", /当前复活日期/, 8000);
    await t.server.cmd("jh revive reset all", /已重置所有人的今日复活状态/, 8000);

    t.step("/menu 打开箱子菜单");
    p.cmd("menu");
    await p.waitWindow(/^菜单$/);
    const names = p.slots().map((s) => s.name);
    for (const want of ["商店", "网页登录", "等级奖励", "回城", "回家", "暮色世界", "关闭"])
      t.check(names.some((n) => n.includes(want)), `菜单里有「${want}」`);
    t.check(!p.findSlot(/管理模式/), "普通玩家看不到「管理模式」按钮");
    t.check(names.some((n) => /^今日复活：剩 \d+ 次 · 番茄 \d+ 个$/.test(n)), `菜单里有今日复活摘要（实际：${names.filter((n) => /复活/.test(n)).join("、")}）`);
    t.check(!!p.findSlot(/^新手指南$/), "菜单里有「新手指南」");

    t.step("今日复活页：规则、打开专注网页、返回菜单");
    await p.click(/^今日复活：/);
    await p.waitWindow(/^今日复活$/);
    const rvText = p.slots().map((s) => `${s.name} ${s.lore}`).join("\n");
    for (const [what, re] of [["基础 5 次", /基础 5 次/], ["番茄", /番茄/], ["0 点刷新", /0 点刷新/], ["锁定", /锁定/], ["自动扣 1 个", /自动扣 1 个/], ["已用完锁定", /已用完锁定/]])
      t.check(re.test(rvText), `今日复活页有「${what}」（${rvText.replace(/\n/g, " | ")}）`);
    await p.click(/^返回菜单$/);
    await p.waitWindow(/^菜单$/);
    await p.click(/^今日复活：/);
    await p.waitWindow(/^今日复活$/);
    const rvMark = p.mark();
    await p.click(/^打开专注网页$/);
    const rvLink = await p.waitMsg(/专注网页：/, 5000, rvMark);
    t.check(/设置网页密码/.test(rvLink.text), `聊天里有 [设置网页密码]（${rvLink.text}）`);
    t.check(!p.bot.currentWindow, "点「打开专注网页」后界面关掉了");

    t.step("新手指南页：6 步都列出，点每一步能直达对应页面");
    p.cmd("menu");
    await p.waitWindow(/^菜单$/);
    await p.click(/^新手指南$/);
    await p.waitWindow(/^新手指南$/);
    const stepRe = [
      [/^1\. .*网页专注.*设密码/, "网页专注/设密码"],
      [/^2\. 设第一个家$/, "设第一个家"],
      [/^3\. 看等级奖励$/, "看等级奖励"],
      [/^4\. 圈地并信任朋友$/, "圈地并信任朋友"],
      [/^5\. 暮色门与 Lv\.20 解锁$/, "暮色门与 Lv.20"],
      [/^6\. 世界事件$/, "世界事件"],
    ];
    for (let i = 0; i < stepRe.length; i++) {
      const [re, label] = stepRe[i];
      t.check(!!p.findSlot(re), `新手指南第 ${i + 1} 步包含「${label}」（实际：${p.slots().map((s) => s.name).join("、")}）`);
    }
    await p.click(/^2\. 设第一个家$/);
    await p.waitWindow(/^我的家$/);
    p.closeWindow();
    await sleep(300); // 等 close_window 先被服务端处理完再发命令，避免迟到的关窗把新界面关掉
    p.cmd("menu guide");
    await p.waitWindow(/^新手指南$/);
    await p.click(/^3\. 看等级奖励$/);
    await p.waitWindow(/^等级奖励$/);
    p.closeWindow();
    await sleep(300); // 等 close_window 先被服务端处理完再发命令，避免迟到的关窗把新界面关掉
    p.cmd("menu guide");
    await p.waitWindow(/^新手指南$/);
    await p.click(/^4\. 圈地并信任朋友$/);
    await p.waitWindow(/^我的领地$/);
    p.closeWindow();
    await sleep(300); // 等 close_window 先被服务端处理完再发命令，避免迟到的关窗把新界面关掉
    p.cmd("menu guide");
    await p.waitWindow(/^新手指南$/);
    await p.click(/^6\. 世界事件$/);
    await p.waitWindow(/^世界事件$/);
    p.closeWindow();
    await sleep(300); // 等 close_window 先被服务端处理完再发命令，避免迟到的关窗把新界面关掉
    p.cmd("menu guide");
    await p.waitWindow(/^新手指南$/);
    const twMark = p.mark();
    await p.click(/^5\. 暮色门与 Lv\.20 解锁$/);
    await p.waitMsg(/暮色/, 5000, twMark);
    t.check(!p.bot.currentWindow, "点第 5 步后界面关闭并把暮色说明发到聊天栏");
    p.cmd("menu guide");
    await p.waitWindow(/^新手指南$/);
    const webMark = p.mark();
    await p.click(/^1\. 打开网页专注 \/ 设密码$/);
    const webMsg = await p.waitMsg(/专注网页：/, 5000, webMark);
    t.check(/设置网页密码/.test(webMsg.text), `第 1 步聊天里有 [设置网页密码]（${webMsg.text}）`);
    t.check(!p.bot.currentWindow, "点第 1 步后界面关闭");

    t.step("/menu guide 和 /menu revive 备用入口，能返回主菜单");
    p.cmd("menu guide");
    await p.waitWindow(/^新手指南$/);
    await p.click(/^返回菜单$/);
    await p.waitWindow(/^菜单$/);
    p.cmd("menu revive");
    await p.waitWindow(/^今日复活$/);
    await p.click(/^返回菜单$/);
    await p.waitWindow(/^菜单$/);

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
    const lvSlots = p.slots(lw);
    const lv = lvSlots.filter((s) => /^Lv\.\d+/.test(s.name));
    t.check(lv.length >= 40, `等级奖励页列出了 ${lv.length} 个等级`);
    const nextInfo = lvSlots.find((s) => s.slot === 41);
    t.check(!!nextInfo && nextInfo.name === "下一级解锁" && /Lv\.1 初开书卷 · 新手礼包/.test(nextInfo.lore),
      `等级奖励页槽 41 是「下一级解锁」信息物品并指向 Lv.1（${nextInfo?.name} — ${nextInfo?.lore}）`);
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
