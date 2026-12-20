// 进服与白名单：名单里的人能进、默认不是 OP；名单外的人被挡；进服后网页（本地）里有这个玩家
import { offlineUuid } from "../harness/util.mjs";

export default {
  title: "进服与白名单",
  async run(t) {
    t.step("名单外的 Stranger 进服应该被挡");
    const why = await t.kicked("Stranger");
    t.check(/white|白名单|not whitelisted/i.test(String(why)), `Stranger 被拒绝进服（原因：${why}）`);

    t.step("TestPlayer（whitelist.txt）进服");
    const p = await t.bot("TestPlayer");
    t.eq(p.mode, "survival", "TestPlayer 是生存模式");

    t.step("Hachimew（admins.txt）进服：默认不是 OP");
    const h = await t.bot("Hachimew");
    t.eq(h.mode, "survival", "Hachimew 进服是生存模式");
    const ops = t.server.readJson("ops.json") || [];
    t.check(!ops.some((o) => o.name.toLowerCase() === "hachimew"), "ops.json 里没有 Hachimew（管理模式默认关）");

    t.step("白名单用的是离线 UUID（按名字算）");
    const wl = t.server.readJson("whitelist.json") || [];
    for (const n of ["Hachimew", "TestPlayer"]) {
      const e = wl.find((x) => x.name === n);
      t.check(e && e.uuid === offlineUuid(n), `whitelist.json 里 ${n} 的 UUID 是离线 UUID`);
    }

    t.step("插件把在线玩家同步到网页（本地）");
    let found = null;
    for (let i = 0; i < 15 && !found; i++) {
      found = await t.worker.player("TestPlayer");
      if (!found) await t.sleep(1000);
    }
    t.check(found && found.level === 0, "网页上有 TestPlayer，等级 0");

    t.step("进服提示：/jh info 能显示网页数据");
    await p.ask("jh info", /等级：.*初入书途/, 10000);
  },
};
