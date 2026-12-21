// 进服与白名单：名单里的人能进、默认不是 OP；名单外的人被挡；进服后网页（本地）里有这个玩家
import fs from "node:fs";
import path from "node:path";
import { offlineUuid, readText, run } from "../harness/util.mjs";

/** 在临时目录里单独跑一遍 deploy.sh（不联网：空 plugins.lock、假 paper.jar、JAVA=/bin/true） */
async function deployOnce(t, name, { online, before } = {}) {
  const dep = path.join(t.ctx.work, name);
  fs.rmSync(dep, { recursive: true, force: true });
  const src = path.join(dep, ".deploy", "src");
  fs.mkdirSync(src, { recursive: true });
  fs.mkdirSync(path.join(dep, "plugins"), { recursive: true });
  for (const f of ["deploy.sh", "properties.txt", "server.conf", "whitelist.txt", "admins.txt"]) fs.copyFileSync(path.join(t.ctx.root, f), path.join(src, f));
  if (!online) {
    const pf = path.join(src, "properties.txt");
    fs.writeFileSync(pf, readText(pf).replace(/^online-mode=.*$/m, "online-mode=false"));
  }
  fs.writeFileSync(path.join(src, "plugins.lock"), "# 空\n");
  fs.writeFileSync(path.join(src, "patches.txt"), "# 空\n");
  fs.writeFileSync(path.join(dep, "server.properties"), "online-mode=false\nwhite-list=true\nenforce-whitelist=true\n");
  fs.writeFileSync(path.join(dep, "paper.jar"), "");
  if (before) before(dep);
  const r = await run("sh", [path.join(src, "deploy.sh"), src], { cwd: dep, env: { JAVA: "/bin/true", SERVER_MEMORY: "4096" }, timeout: 60000 });
  t.eq(r.code, 0, `${name}：deploy.sh 执行成功`);
  return { dep, out: r.out };
}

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
    t.check(!fs.existsSync(t.server.file("whitelist.json.tmp")), "whitelist.json 原子写入后没有残留 .tmp 临时文件");

    t.step("仓库是正版验证，测试服强制离线模式");
    t.check(/^online-mode=true$/m.test(readText(path.join(t.ctx.root, "properties.txt"))), "仓库 properties.txt 是 online-mode=true");
    t.check(/^online-mode=false$/m.test(readText(t.server.file("server.properties"))), "测试服 server.properties 是 online-mode=false");
    t.check(/^online-mode=false$/m.test(readText(t.server.file(".deploy/src/properties.txt"))), "测试部署副本 .deploy/src/properties.txt 被改成 online-mode=false");

    t.step("deploy.sh 正版模式跳过离线 UUID 合并（轻量验证）");
    const oldWl = `[{"uuid":"${offlineUuid("Hachimew")}","name":"Hachimew"}]\n`;
    const on = await deployOnce(t, "deploy-online-check", { online: true, before: (dep) => fs.writeFileSync(path.join(dep, "whitelist.json"), oldWl) });
    t.check(on.out.includes("正版模式"), "deploy.sh 输出正版模式提示");
    t.check(/^online-mode=true$/m.test(readText(path.join(on.dep, "server.properties"))), "deploy.sh 应用 properties.txt 后 server.properties 是 online-mode=true");
    t.eq(readText(path.join(on.dep, "whitelist.json")), oldWl, "正版模式不动 whitelist.json（不写离线 UUID）");

    t.step("deploy.sh 离线模式仍按名字合并离线 UUID（轻量验证）");
    const off = await deployOnce(t, "deploy-offline-check", { online: false });
    const offWl = JSON.parse(readText(path.join(off.dep, "whitelist.json")));
    for (const n of ["Hachimew", "aleusive"]) {
      const e = offWl.find((x) => x.name === n);
      t.check(e && e.uuid === offlineUuid(n), `离线模式 whitelist.json 里 ${n} 是离线 UUID`);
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
