// 商店：游戏里的箱子商店 → 点商品 → 确认 → 网页扣金币 → 网页发货事件 → 插件把东西放进背包
import { resetPlayer, setLevel, waitWebPlayer } from "./_lib.mjs";

/** 一个个分类翻过去，找到有「左键：买 1 份」的商品（第一个分类「特权券」都要等级） */
async function buyable(t, p) {
  const tabs = p.slots().filter((s) => s.slot < 9);
  for (const tab of tabs) {
    if (tab.lore !== "当前分类") { await p.click(tab.slot); await p.waitWindow(new RegExp("^商店 · " + tab.name)); }
    const goods = p.slots().filter((s) => s.slot >= 9 && s.slot < 45 && /左键：买 1 份/.test(s.lore));
    if (goods.length) { t.trace(`分类「${tab.name}」有 ${goods.length} 件可买`); return goods; }
  }
  return [];
}

export default {
  title: "商店购买扣金币、东西进背包",
  async run(t) {
    const p = await t.bot("TestPlayer");
    await resetPlayer(t, "TestPlayer");
    await setLevel(t, p, 0);
    await waitWebPlayer(t, "TestPlayer");

    t.step("金币不够：买不了");
    await t.worker.admin("coins", "TestPlayer", 0, "set");
    await t.sleep(6000);
    p.cmd("shop");
    await p.waitWindow(/^商店 · /);
    let goods = await buyable(t, p);
    t.check(goods.length > 0, `找到了 Lv.0 能买的商品（${goods.length} 件）`);
    let m = p.mark();
    await p.click(goods[0].slot);
    await p.waitWindow(/^花 \d+ 金币买/);
    await p.click(/^确定$/);
    await p.waitMsg(/金币不够/, 8000, m);

    t.step("给 1000 金币（网页管理操作），等同步");
    await t.worker.admin("coins", "TestPlayer", 1000, "set");
    await t.sleep(6000);
    p.closeWindow();
    p.cmd("shop");
    await p.waitWindow(/^商店 · /);
    t.check(p.findSlot(/^1000 金币$/), "商店显示余额 1000 金币");

    goods = await buyable(t, p);
    const g = goods[0];
    const price = Number((g.lore.match(/(\d+) 金币/) || [])[1]);
    const per = Number((g.lore.match(/每份 ×(\d+)/) || [])[1]);
    t.check(price > 0 && price <= 1000, `商品「${g.name}」每份 ${per} 个，${price} 金币`);
    const before = p.inventory().filter((i) => i.item === g.item).reduce((n, i) => n + i.count, 0);

    t.step(`买 1 份「${g.name}」`);
    m = p.mark();
    await p.click(g.slot);
    await p.waitWindow(new RegExp(`^花 ${price} 金币买`));
    await p.click(/^确定$/);
    await p.waitMsg(new RegExp(`已下单 .*花 ${price} 金币`), 8000, m);
    await p.waitMsg(/商城到货/, 15000, m);
    await t.sleep(800);
    const after = p.inventory().filter((i) => i.item === g.item).reduce((n, i) => n + i.count, 0);
    t.eq(after - before, per, `背包里多了 ${per} 个 ${g.item}`);
    const web = await t.worker.player("TestPlayer");
    t.eq(web.coins, 1000 - price, "网页上的金币扣对了");

    t.step("等级不够的商品：点了提示几级解锁");
    p.closeWindow();
    let locked = null;
    p.cmd("shop");
    await p.waitWindow(/^商店 · /);
    for (const tab of p.slots().filter((s) => s.slot < 9)) {
      if (tab.lore !== "当前分类") { await p.click(tab.slot); await p.waitWindow(new RegExp("^商店 · " + tab.name)); }
      locked = p.slots().find((s) => s.slot >= 9 && s.slot < 45 && /Lv\.\d+ 解锁/.test(s.lore));
      if (locked) break;
    }
    if (!locked) t.note("第一页里没找到要等级的商品，跳过「等级不够」检查");
    else {
      m = p.mark();
      await p.click(locked.slot);
      await p.waitMsg(/等级不够，Lv\.\d+ 解锁/, 5000, m);
    }
  },
};
