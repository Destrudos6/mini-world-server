// 专注等级特权：等级由「网页」决定（这里用本地网页的管理接口直接改等级，和网页管理员操作一样），
// 插件同步后 LuckPerms 分组跟着变，特权按等级生效；属性加成（生命、攻击）跟着等级走。
import { resetPlayer, setLevel } from "./_lib.mjs";

async function maxHealth(t, name) {
  const line = await t.server.cmd(`attribute ${name} minecraft:max_health get`, new RegExp(`${name}.*?(-?[\\d.]+)\\s*$|for entity ${name}`), 8000);
  const nums = line.match(/(-?\d+(?:\.\d+)?)/g) || [];
  return Number(nums[nums.length - 1]);
}

export default {
  title: "专注等级特权按等级生效",
  timeout: 240000,
  async run(t) {
    const p = await t.bot("TestPlayer");
    await resetPlayer(t, "TestPlayer");
    await setLevel(t, p, 0);

    t.step("Lv.0：随身工作台、坐下都没解锁，提示几级解锁");
    await p.ask("wb", /随身工作台还没解锁：Lv\.8 .*解锁，还差 [\d.]+ 小时专注/);
    await p.ask("sit", /坐下还没解锁：Lv\.2/);
    t.eq(await maxHealth(t, "TestPlayer"), 20, "Lv.0 最大生命 20（没有加成）");

    t.step("网页把等级改成 Lv.8 → 插件同步 → 随身工作台能用");
    await setLevel(t, p, 8);
    await t.server.cmd(`lp user TestPlayer parent info`, /lv08/i, 8000);
    t.note("等级改动约 5~11 秒后游戏内生效（插件每 5 秒同步一次）");
    p.cmd("wb");
    const w = await p.waitWindow(null, 8000);
    t.check(/craft|crafting|工作台/i.test(w.type + " " + JSON.stringify(w.title)), `/wb 打开了工作台（${w.type}）`);
    p.closeWindow();
    t.step("菜单里的工作台按钮也变成可点");
    p.cmd("menu");
    await p.waitWindow(/^菜单$/);
    const wb = p.findSlot(/^工作台$/);
    t.eq(wb && wb.item, "crafting_table", "菜单里工作台按钮不再是灰色");
    p.closeWindow();

    t.step("Lv.40：属性加成（生命 +8 心）");
    await setLevel(t, p, 40);
    t.eq(await maxHealth(t, "TestPlayer"), 36, "Lv.40 最大生命 36（20 + 16）");

    t.step("降回 Lv.0：特权和加成收回");
    await setLevel(t, p, 0);
    await p.ask("wb", /随身工作台还没解锁/);
    t.eq(await maxHealth(t, "TestPlayer"), 20, "回到 Lv.0 最大生命 20");
  },
};
