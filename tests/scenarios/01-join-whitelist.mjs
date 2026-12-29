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

    t.step("进服提示有可点的「先看新手指南」（/menu guide）");
    const joinTip = await p.waitMsg(/先看新手指南/, 8000);
    t.check(/\[打开菜单\]/.test(joinTip.text) && /Shift\+F/.test(joinTip.text), `保留 [打开菜单] 和 Shift+F 提示（${joinTip.text}）`);
    const joinRaw = JSON.stringify(joinTip.json?.json ?? joinTip.json);
    t.check(/run_command|runCommand/.test(joinRaw) && /\/menu guide/.test(joinRaw), `[先看新手指南] 的点击事件执行 /menu guide（${joinRaw.slice(0, 500)}）`);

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

    t.step("deploy.sh 加固：properties/patches 保留字面反斜杠，\\n 仍展开成多行（轻量验证）");
    const hard = await deployOnce(t, "deploy-hardening-check", {
      online: false,
      before: (dep) => {
        const src = path.join(dep, ".deploy", "src");
        fs.appendFileSync(path.join(src, "properties.txt"), "literal.prop=a\\tb\\c\n");
        fs.writeFileSync(path.join(dep, "target.yml"), "head\nold\\tline\\u00a7\ntail\n");
        fs.writeFileSync(path.join(dep, "crlf.yml"), "a\r\ncrlf\\told\r\nb\r\n");
        fs.writeFileSync(path.join(src, "patches.txt"), [
          "# 原文含字面反斜杠 / \\t；替换内容里的 \\n 展开成换行",
          "target.yml|old\\tline\\u00a7|newA\\nnewB\\t\\u00a7",
          "crlf.yml|crlf\\told|crlf-new",
        ].join("\n") + "\n");
      },
    });
    const hardSp = readText(path.join(hard.dep, "server.properties"));
    t.check(hardSp.split(/\r?\n/).includes("motd=\\u00a7b迷你世界 \\u00a77| \\u00a7f和朋友一起的生存服"), "server.properties 的 motd 保留字面 \\u00a7");
    t.check(hardSp.split(/\r?\n/).includes("literal.prop=a\\tb\\c"), "server.properties 的值保留字面 \\t 和 \\c");
    t.check(!hardSp.includes("§"), "server.properties 没有写成字面 §");
    t.eq(readText(path.join(hard.dep, "target.yml")), "head\nnewA\nnewB\\t\\u00a7\ntail\n", "patches 的 from 按字面匹配、to 的 \\n 展开为两行且其余反斜杠原样保留");
    t.eq(readText(path.join(hard.dep, "crlf.yml")), "a\r\ncrlf-new\r\nb\r\n", "patches 对 CRLF 文件仍能匹配并保留 \\r");
    t.check(!fs.existsSync(path.join(hard.dep, "server.properties.tmp")) && !fs.existsSync(path.join(hard.dep, "target.yml.tmp")) && !fs.existsSync(path.join(hard.dep, "crlf.yml.tmp")), "部署后没有 .tmp 临时文件残留");

    const junk = (dir) => fs.readdirSync(dir).filter((n) => /\.(?:lines|tmp|tmpout)$/.test(n));
    t.step("deploy.sh 合并白名单：合法旧文件保留控制台条目，并清掉旧临时文件（轻量验证）");
    const consoleUuid = "11111111-2222-3333-4444-555555555555";
    const oldPretty = `[\n  {\n    "uuid": "${consoleUuid}",\n    "name": "ConsoleFriend",\n    "level": 4,\n    "bypassesPlayerLimit": false\n  },\n  { "uuid": "aaaaaaaa-bbbb-cccc-dddd-eeeeeeeeeeee", "name": "Hachimew" }\n]\n`;
    const keep = await deployOnce(t, "deploy-whitelist-keep", {
      online: false,
      before: (dep) => {
        fs.writeFileSync(path.join(dep, "whitelist.json"), oldPretty);
        fs.writeFileSync(path.join(dep, "whitelist.json.lines"), "{旧残留}\n");
        fs.writeFileSync(path.join(dep, "whitelist.json.tmp"), "旧残留\n");
        fs.writeFileSync(path.join(dep, ".deploy", "whitelist.json.lines"), "旧残留\n");
        fs.writeFileSync(path.join(dep, ".deploy", "whitelist.json.tmpout"), "旧残留\n");
      },
    });
    const keepWl = JSON.parse(readText(path.join(keep.dep, "whitelist.json")));
    const cf = keepWl.find((x) => x.name === "ConsoleFriend");
    t.check(cf && cf.uuid === consoleUuid && cf.level === 4 && cf.bypassesPlayerLimit === false, "旧文件里的控制台条目原样保留");
    t.check(!keepWl.some((x) => x.uuid === "aaaaaaaa-bbbb-cccc-dddd-eeeeeeeeeeee"), "同名旧（非离线）UUID 条目被换掉");
    for (const n of ["Hachimew", "aleusive"]) {
      const e = keepWl.find((x) => x.name === n);
      t.check(e && e.uuid === offlineUuid(n), `合法旧文件合并后 ${n} 是离线 UUID`);
    }
    t.eq(junk(keep.dep).join(","), "", "服务器根目录没有 .lines/.tmp 残留");
    t.eq(junk(path.join(keep.dep, ".deploy")).join(","), "", ".deploy 里没有 .lines/.tmp 残留");

    t.step("deploy.sh 合并白名单：截断的旧文件视为空并重建合法 JSON（轻量验证）");
    const trunc = await deployOnce(t, "deploy-whitelist-truncated", {
      online: false,
      before: (dep) => fs.writeFileSync(path.join(dep, "whitelist.json"), `[{"uuid":"${consoleUuid}","name":"ConsoleFriend"},{"uuid":"dead`),
    });
    const truncWl = JSON.parse(readText(path.join(trunc.dep, "whitelist.json")));
    t.check(!truncWl.some((x) => x.name === "ConsoleFriend"), "截断文件里的残缺条目不再沿用");
    for (const n of ["Hachimew", "aleusive"]) {
      const e = truncWl.find((x) => x.name === n);
      t.check(e && e.uuid === offlineUuid(n), `截断文件重建后 ${n} 仍在名单里`);
    }
    t.eq(junk(trunc.dep).join(",") + junk(path.join(trunc.dep, ".deploy")).join(","), "", "截断重建后没有临时文件残留");

    t.step("deploy.sh 合并白名单：首 [ 末 ] 但内部损坏的旧文件重建合法 JSON（轻量验证）");
    const bad = await deployOnce(t, "deploy-whitelist-bad", {
      online: false,
      before: (dep) => fs.writeFileSync(path.join(dep, "whitelist.json"), `[{"uuid":"${consoleUuid}","name":"ConsoleFriend"},{"uuid":"2222","name":"Broken"]`),
    });
    const badWl = JSON.parse(readText(path.join(bad.dep, "whitelist.json")));
    t.check(!badWl.some((x) => x.name === "ConsoleFriend" || x.name === "Broken"), "损坏条目整份丢弃，不写进新文件");
    for (const n of ["Hachimew", "aleusive"]) {
      const e = badWl.find((x) => x.name === n);
      t.check(e && e.uuid === offlineUuid(n), `损坏文件重建后 ${n} 仍在名单里`);
    }
    t.eq(junk(bad.dep).join(",") + junk(path.join(bad.dep, ".deploy")).join(","), "", "损坏重建后没有临时文件残留");

    t.step("deploy.sh 合并白名单：首 [ 末 ] 但条目语法坏的旧文件重建合法 JSON（轻量验证）");
    for (const [tag, content] of [
      ["trailing-comma", `[{"uuid":"${consoleUuid}","name":"ConsoleFriend",},{"uuid":"2222","name":"Broken"}]`],
      ["no-separator", `[{"uuid":"${consoleUuid}","name":"ConsoleFriend"}{"uuid":"2222","name":"Broken"}]`],
    ]) {
      const mal = await deployOnce(t, `deploy-whitelist-malformed-${tag}`, {
        online: false,
        before: (dep) => fs.writeFileSync(path.join(dep, "whitelist.json"), content),
      });
      const malWl = JSON.parse(readText(path.join(mal.dep, "whitelist.json")));
      t.check(!malWl.some((x) => x.name === "ConsoleFriend" || x.name === "Broken"), `${tag}：语法坏的条目整份丢弃`);
      for (const n of ["Hachimew", "aleusive"]) {
        const e = malWl.find((x) => x.name === n);
        t.check(e && e.uuid === offlineUuid(n), `${tag}：重建后 ${n} 仍在名单里`);
      }
      t.eq(junk(mal.dep).join(",") + junk(path.join(mal.dep, ".deploy")).join(","), "", `${tag}：无临时文件残留`);
    }

    t.step("部署脚本：curl 带总超时与慢流断开（轻量静态检查）");
    const startSh = readText(path.join(t.ctx.root, "start.sh"));
    const deploySh = readText(path.join(t.ctx.root, "deploy.sh"));
    t.check(/^\s*curl\b[^\n]*--max-time\s+120\b[^\n]*--retry-max-time\s+180\b[^\n]*--speed-limit\s+20480\b[^\n]*--speed-time\s+25\b/m.test(startSh), "start.sh 的 curl 带 --max-time 120、--retry-max-time 180 与慢流超时（--speed-limit 20480 --speed-time 25）");
    t.check(/^\s*curl\b[^\n]*--max-time\s+900\b[^\n]*--retry-max-time\s+360\b[^\n]*--speed-limit\s+20480\b[^\n]*--speed-time\s+25\b/m.test(deploySh), "deploy.sh 的 curl 带 --max-time 900、--retry-max-time 360 与慢流超时（--speed-limit 20480 --speed-time 25）");
    t.check(/--range\s+0-262143/.test(deploySh) && /for p in "" "https:\/\/gh-proxy\.com\/" "https:\/\/ghfast\.top\/"/.test(deploySh), "deploy.sh 下载 GitHub 文件前先对 直连 / gh-proxy.com / ghfast.top 测速并按快慢选源，测不出按固定顺序兜底");
    t.check(/--range\s+0-262143/.test(startSh) && /for p in "" "https:\/\/gh-proxy\.com\/" "https:\/\/ghfast\.top\/"/.test(startSh), "start.sh 拉仓库归档前也先对 直连 / gh-proxy.com / ghfast.top 测速并按快慢选源，测不出按固定顺序兜底");
    t.check(!deploySh.split("\n").some((l) => !/^\s*#/.test(l) && /\bawk\s+-v\b/.test(l)), "deploy.sh 不再用 awk -v 传值（只用 ENVIRON）");
    const syn1 = await run("sh", ["-n", path.join(t.ctx.root, "start.sh")]);
    const syn2 = await run("sh", ["-n", path.join(t.ctx.root, "deploy.sh")]);
    t.check(syn1.code === 0 && syn2.code === 0, "start.sh / deploy.sh 通过 sh -n 语法检查");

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
