// 正版 / 离线 UUID 玩家数据双向同步：直接运行 jianghu.jar 里的 UuidSync CLI（临时夹具，不联网）。
import fs from "node:fs";
import path from "node:path";
import { offlineUuid, run, sha256 } from "../harness/util.mjs";

const A_ON = "11111111-1111-4111-8111-111111111111";
const B_ON = "22222222-2222-4222-8222-222222222222";
const P_ON = "33333333-3333-4333-8333-333333333333";
const A_OFF = offlineUuid("Alice");
const B_OFF = offlineUuid("Bob");
const P_OFF = offlineUuid("PendingPlayer");
const N_ON = "66666666-6666-4666-8666-666666666666";
const N_OFF = offlineUuid("NoOffline");
const A_OFF_LOWER = offlineUuid("alice");
const OTHER = "99999999-9999-4999-8999-999999999999";
const D_ON = "77777777-7777-4777-8777-777777777777";
const E_ON = "88888888-8888-4888-8888-888888888888";
const F_ON = "aaaaaaaa-aaaa-4aaa-8aaa-aaaaaaaaaaaa";
const G_ON = "bbbbbbbb-bbbb-4bbb-8bbb-bbbbbbbbbbbb";
const D_OFF = offlineUuid("Dave");
const E_OFF = offlineUuid("Eve");
const F_OFF = offlineUuid("Frank");
const G_OFF = offlineUuid("Grace");

function w(p, data) {
  fs.mkdirSync(path.dirname(p), { recursive: true });
  fs.writeFileSync(p, data);
}
function rt(p) { return fs.readFileSync(p, "utf8"); }
function rb(p) { return fs.readFileSync(p); }
function ex(p) { return fs.existsSync(p); }
function json(v) { return JSON.stringify(v, null, 2); }
function setMtime(p, iso) {
  const t = new Date(iso);
  fs.utimesSync(p, t, t);
}
function setMtimeMs(p, ms) {
  const t = new Date(ms);
  fs.utimesSync(p, t, t);
}

function snapshot(dir) {
  const out = {};
  const walk = (d) => {
    for (const ent of fs.readdirSync(d, { withFileTypes: true })) {
      const p = path.join(d, ent.name);
      if (ent.isDirectory()) walk(p);
      else out[path.relative(dir, p).replace(/\\/g, "/")] = sha256(fs.readFileSync(p));
    }
  };
  walk(dir);
  return JSON.stringify(Object.keys(out).sort().map((k) => [k, out[k]]));
}

function backups(root) {
  const d = path.join(root, ".deploy", "uuid-sync-backup");
  return fs.existsSync(d) ? fs.readdirSync(d).sort() : [];
}

function stateOf(root) {
  const f = path.join(root, ".deploy", "uuid-sync.state");
  const out = {};
  if (!fs.existsSync(f)) return out;
  for (const line of rt(f).split(/\r?\n/)) {
    const i = line.indexOf("=");
    if (i > 0) out[line.slice(0, i)] = line.slice(i + 1);
  }
  return out;
}

function javaBin() {
  const j = process.env.JAVA_HOME ? path.join(process.env.JAVA_HOME, "bin", "java") : "";
  return j && fs.existsSync(j) ? j : "java";
}

function jarOf(t) {
  const p = t.ctx.pluginJar || path.join(t.ctx.root, "custom", "jianghu", "build", "libs", "jianghu.jar");
  t.check(fs.existsSync(p), `找到编译好的插件 jar：${p}`);
  return p;
}

async function runSync(t, root, src, args, extraCp = [], env = {}) {
  const cp = [jarOf(t), ...extraCp.filter(Boolean)].join(path.delimiter);
  const r = await run(javaBin(), ["-cp", cp, "site.zefx.jianghu.UuidSync", "--root", root, "--src", src, ...args], { timeout: 90000, env });
  t.eq(r.code, 0, `UuidSync 退出码 0（${args.join(" ")}）`);
  t.trace(`UuidSync ${args.join(" ")}:\n${r.out}`);
  return r;
}

function findJar(dir, prefix) {
  if (!dir || !fs.existsSync(dir)) return null;
  let found = null;
  const walk = (d) => {
    for (const ent of fs.readdirSync(d, { withFileTypes: true })) {
      const p = path.join(d, ent.name);
      if (ent.isDirectory()) walk(p);
      else if (!found && ent.name.startsWith(prefix) && ent.name.endsWith(".jar")) found = p;
    }
  };
  walk(dir);
  return found;
}

function setupMainFixture(t) {
  const base = path.join(t.ctx.work, "uuid-sync-main");
  fs.rmSync(base, { recursive: true, force: true });
  const root = path.join(base, "root");
  const src = path.join(base, "src");
  const f = (rel) => path.join(root, rel);

  w(f("server.properties"), "online-mode=false\nlevel-name=world\n");
  w(f("usercache.json"), json([{ name: "Alice", uuid: A_ON, expiresOn: "2026-12-31T00:00:00Z" }]));
  w(f("whitelist.json"), json([{ name: "Bob", uuid: B_ON }]));
  w(f("ops.json"), json([{ name: "Bob", uuid: B_ON, level: 4, bypassesPlayerLimit: false }]));
  w(path.join(src, "whitelist.txt"), "Alice\nBob\nNoData\n");
  w(path.join(src, "admins.txt"), "# 管理员\nAlice\n");
  w(f("plugins/LuckPerms/yaml-storage/uuidcache.txt"), `# cache\n${B_ON}:Bob\n${B_OFF}:Bob\n`);

  // 世界：Paper 26.3 的 players/... 布局
  const wd = "world/players";
  w(f(`${wd}/data/${A_OFF}.dat`), "OFFLINE-DAT-NEW");
  w(f(`${wd}/data/${A_OFF}.dat_old`), "OFFLINE-DAT-OLD");
  w(f(`${wd}/data/${A_OFF}.dat.tmp`), "OFFLINE-DAT-TMP");
  w(f(`${wd}/data/${A_ON}.dat`), "ONLINE-DAT-OLD");
  w(f(`${wd}/data/${A_ON}.dat_old`), "ONLINE-DAT-OLD2");
  w(f(`${wd}/advancements/${A_OFF}.json`), '{"progress":"offline"}');
  w(f(`${wd}/advancements/${A_ON}.json`), '{"progress":"online-old"}');
  w(f(`${wd}/stats/${A_OFF}.json`), '{"stat":"offline"}');
  w(f(`${wd}/stats/${A_ON}.json`), '{"stat":"online-old"}');
  w(f(`${wd}/data/${B_OFF}.dat`), "BOB-OFFLINE-DAT");
  // 旧布局世界（playerdata/advancements/stats）
  w(f(`world_old/playerdata/${A_OFF}.dat`), "OLD-LAYOUT-OFFLINE");
  w(f(`world_old/playerdata/${A_ON}.dat`), "OLD-LAYOUT-ONLINE-OLD");
  w(f(`world_old/playerdata/${A_OFF}.dat_old`), "OLD-LAYOUT-TMP");
  w(f(`world_old/advancements/${A_OFF}.json`), '{"old":"adv"}');
  w(f(`world_old/stats/${A_OFF}.json`), '{"old":"stats"}');

  // Essentials / LuckPerms / GP / SimpleBackpack / AuraSkills
  const essOld = "last-account-name: Alice\nmoney: '1.0'\n";
  w(f(`plugins/Essentials/userdata/${A_OFF}.yml`), "last-account-name: Alice\nmoney: '123.45'\nhomes: {}\n");
  w(f(`plugins/Essentials/userdata/${A_ON}.yml`), essOld);
  w(f("plugins/Essentials/usermap.bin"), Buffer.from([0, 1, 2, 3, 255]));
  w(f("plugins/Essentials/uuids.bin"), "uuid-cache-v1");
  w(f(`plugins/LuckPerms/yaml-storage/users/${A_OFF}.yml`), "name: Alice\nprimary-group: lv10\npermissions: []\n");
  w(f(`plugins/LuckPerms/yaml-storage/users/${A_ON}.yml`), "name: Alice\nprimary-group: default\n");
  w(f(`plugins/GriefPreventionData/PlayerData/${A_OFF}`), "GP-PLAYER-OFFLINE");
  w(f(`plugins/GriefPreventionData/PlayerData/${A_ON}`), "GP-PLAYER-ONLINE-OLD");
  w(f(`plugins/SimpleBackpack/backpacks/${A_OFF}.yml`), "inventory:\n- offline-item\n");
  w(f(`plugins/SimpleBackpack/backpacks/${A_ON}.yml`), "inventory: []\n");
  w(f(`plugins/SimpleBackpack/backpacks/${A_OFF}.overflow.yml`), "overflow:\n- offline-overflow\n");
  w(f(`plugins/SimpleBackpack/backpacks/${A_ON}.overflow.yml`), "overflow:\n- online-overflow-old\n");
  w(f(`plugins/AuraSkills/userdata/${A_OFF}.yml`), `\uFEFFuuid: ${A_OFF}\nname: Alice\nskills:\n  mining: 42\n`);
  w(f(`plugins/AuraSkills/userdata/${A_ON}.yml`), `uuid: ${A_ON}\nname: Alice\nskills:\n  mining: 1\n`);

  // GriefPrevention 领地
  const claim1Old = `Owner: '${A_OFF.toUpperCase()}'\nBuilders:\n- ${A_OFF}\n- ${OTHER}\nContainers: []\n`;
  w(f("plugins/GriefPreventionData/ClaimData/claim1.yml"), claim1Old);
  const claim2 = `Owner: '${OTHER}'\nBuilders: []\n`;
  w(f("plugins/GriefPreventionData/ClaimData/claim2.yml"), claim2);

  // MiniWorld
  const revives = `\uFEFFplayers:\n  ${A_OFF}:\n    name: Alice\n    day: '2026-12-20'\n    used: 1\n    tomatoes: 2\n    locked: false\n  ${A_ON}:\n    name: Alice\n    day: '2026-12-19'\n    used: 5\n  ${OTHER}:\n    day: '2026-12-18'\n    used: 2\n    tomatoes: 1\n    locked: false\n`;
  w(f("plugins/MiniWorld/revives.yml"), revives);
  const spirits = `players:\n  ${A_OFF}:\n    starter: true\n    active: cat\n    bound:\n      cat:\n        name: 猫\n        data: QUJD\n  ${A_ON}:\n    starter: false\n    active: wolf\n`;
  w(f("plugins/MiniWorld/spirits.yml"), spirits);
  w(f("plugins/MiniWorld/world-events.yml"), `day: 12\nclock-ticks: 1000\nactive: ''\ndead:\n- ${A_OFF}\n- ${OTHER}\n`);
  w(f("plugins/MiniWorld/twilight-portals.yml"), `portals:\n  p1:\n    owner: ${A_OFF}\n    a: world,1,2,3,0,0\n    b: world_twilight,1,2,3,0,0\n`);
  const villages = `format: 1\ndebug-offset: 0\nday: 20476\nvillages:\n  norman-1:\n    name: 橡木渡\n    culture: norman\n    world: world\n    x: 300\n    y: 64\n    z: 300\n    elder: ${A_OFF}\n    guards:\n    - ${A_OFF}\n    - ${OTHER}\n    votes:\n      ${A_OFF}: farmhouse\n      ${OTHER}: chapel\n    chronicle:\n    - '[2026-12-20] 村庄奠基'\n`;
  w(f("plugins/MiniWorld/villages.yml"), villages);
  const villagePlayers = `players:\n  ${A_OFF}:\n    name: Alice\n    villages:\n      norman-1:\n        rep: 55\n        contrib: 12\n        discovered: true\n    hawker-cycle: 3\n  ${OTHER}:\n    name: Other\n    villages:\n      norman-1:\n        rep: 7\n`;
  w(f("plugins/MiniWorld/village-players.yml"), villagePlayers);

  // AxGraves / SimpleBackpack teams
  w(f("plugins/AxGraves/data.json"), json([{ owner: A_OFF, name: "Alice", items: [] }]));
  w(f("plugins/SimpleBackpack/teams.yml"), `version: 1\nteams:\n  owners:\n  - ${A_OFF}\n  members:\n  - ${A_OFF}\n`);

  return { base, root, src, f, orig: { essOld, claim1Old, claim2, revives, spirits, villages, villagePlayers } };
}

async function setupDeploy(t, name, { srcOnline, currentOnline, corruptJar = false }) {
  const dep = path.join(t.ctx.work, name);
  fs.rmSync(dep, { recursive: true, force: true });
  const src = path.join(dep, ".deploy", "src");
  fs.mkdirSync(src, { recursive: true });
  fs.mkdirSync(path.join(dep, "plugins"), { recursive: true });
  for (const file of ["deploy.sh", "properties.txt", "server.conf", "whitelist.txt", "admins.txt"]) {
    fs.copyFileSync(path.join(t.ctx.root, file), path.join(src, file));
  }
  const pf = path.join(src, "properties.txt");
  fs.writeFileSync(pf, rt(pf).replace(/^online-mode=.*$/m, `online-mode=${srcOnline}`));
  w(path.join(src, "plugins.lock"), "# 空\n");
  w(path.join(src, "patches.txt"), "# 空\n");
  w(path.join(dep, "server.properties"), `online-mode=${currentOnline}\nlevel-name=world\n`);
  w(path.join(dep, "paper.jar"), "");
  if (corruptJar) w(path.join(dep, "plugins", "jianghu.jar"), "not a jar");
  else fs.copyFileSync(jarOf(t), path.join(dep, "plugins", "jianghu.jar"));
  const fake = path.join(dep, "fake-java.sh");
  w(fake, `#!/bin/sh\nprintf '%s\\n' "$*" >> "$(dirname "$0")/fake-java.log"\ncase "$*" in *-version*|*site.zefx.jianghu.UuidSync*) exec "${javaBin()}" "$@" ;; esac\nexit 0\n`);
  fs.chmodSync(fake, 0o755);
  const r = await run("sh", [path.join(src, "deploy.sh"), src], {
    cwd: dep, env: { JAVA: fake, SERVER_MEMORY: "4096" }, timeout: 120000,
  });
  t.trace(`deploy ${name}（exit ${r.code}）:\n${r.out}`);
  return { dep, r };
}

export default {
  title: "正版/离线 UUID 玩家数据双向同步",
  timeout: 240000,
  async run(t) {
    const fx = setupMainFixture(t);
    const { root, src, f } = fx;

    t.step("离线 → 正版：世界数据、各插件数据、领地、MiniWorld、JSON/YAML 全部同步");
    let r = await runSync(t, root, src, ["--prev", "offline", "--mode", "online", "--no-mojang"]);
    t.check(/\[UUID同步\]/.test(r.out), "日志带 [UUID同步] 前缀");
    t.check(/离线 → 正版/.test(r.out), "识别为离线 → 正版切换");

    const wd = "world/players";
    t.eq(rt(f(`${wd}/data/${A_ON}.dat`)), "OFFLINE-DAT-NEW", "正版 .dat 被离线数据覆盖");
    t.eq(rt(f(`${wd}/data/${A_ON}.dat_old`)), "OFFLINE-DAT-OLD", "正版 .dat_old 被覆盖");
    t.eq(rt(f(`${wd}/data/${A_ON}.dat.tmp`)), "OFFLINE-DAT-TMP", "临时前缀文件也按目标名复制");
    t.eq(rt(f(`${wd}/data/${A_OFF}.dat`)), "OFFLINE-DAT-NEW", "源 .dat 保留");
    t.eq(rt(f(`${wd}/advancements/${A_ON}.json`)), '{"progress":"offline"}', "advancements 同步");
    t.eq(rt(f(`${wd}/stats/${A_ON}.json`)), '{"stat":"offline"}', "stats 同步");
    t.eq(rt(f(`world_old/playerdata/${A_ON}.dat`)), "OLD-LAYOUT-OFFLINE", "旧 playerdata 布局兼容");
    t.eq(rt(f(`world_old/playerdata/${A_ON}.dat_old`)), "OLD-LAYOUT-TMP", "旧 playerdata 临时文件兼容");
    t.eq(rt(f(`world_old/advancements/${A_ON}.json`)), '{"old":"adv"}', "旧 advancements 兼容");
    t.eq(rt(f(`world_old/stats/${A_ON}.json`)), '{"old":"stats"}', "旧 stats 兼容");
    t.eq(rt(f(`${wd}/data/${B_ON}.dat`)), "BOB-OFFLINE-DAT", "第二个玩家（whitelist.json 映射）也同步");

    t.eq(rt(f(`plugins/Essentials/userdata/${A_ON}.yml`)), "last-account-name: Alice\nmoney: '123.45'\nhomes: {}\n", "Essentials userdata 同步");
    t.eq(rt(f(`plugins/Essentials/userdata/${A_OFF}.yml`)), "last-account-name: Alice\nmoney: '123.45'\nhomes: {}\n", "Essentials 源文件保留");
    t.eq(rt(f(`plugins/LuckPerms/yaml-storage/users/${A_ON}.yml`)), "name: Alice\nprimary-group: lv10\npermissions: []\n", "LuckPerms 用户文件同步");
    t.eq(rt(f(`plugins/LuckPerms/yaml-storage/users/${A_OFF}.yml`)), "name: Alice\nprimary-group: lv10\npermissions: []\n", "LuckPerms 源文件保留");
    t.eq(rt(f(`plugins/GriefPreventionData/PlayerData/${A_ON}`)), "GP-PLAYER-OFFLINE", "GriefPrevention PlayerData 同步");
    t.eq(rt(f(`plugins/SimpleBackpack/backpacks/${A_ON}.yml`)), "inventory:\n- offline-item\n", "SimpleBackpack 背包同步");
    t.eq(rt(f(`plugins/SimpleBackpack/backpacks/${A_ON}.overflow.yml`)), "overflow:\n- offline-overflow\n", "SimpleBackpack 溢出物品文件同步");
    const aura = rt(f(`plugins/AuraSkills/userdata/${A_ON}.yml`));
    t.check(aura.startsWith("\uFEFF"), "AuraSkills 源文件带 UTF-8 BOM 时仍能匹配并保留 BOM");
    t.check(aura.includes(`uuid: ${A_ON}`), "AuraSkills 目标是新 UUID");
    t.check(aura.includes("mining: 42"), "AuraSkills 技能数据同步");
    t.check(rt(f(`plugins/AuraSkills/userdata/${A_OFF}.yml`)).includes(`uuid: ${A_OFF}`), "AuraSkills 源文件未改");

    const c1 = rt(f("plugins/GriefPreventionData/ClaimData/claim1.yml"));
    t.check(c1.includes(`Owner: '${A_ON}'`), "领地 Owner（大小写不敏感）改为新 UUID");
    t.check(c1.includes(`- ${A_ON}`) && !c1.includes(`- ${A_OFF}`), "领地 Builders 改为新 UUID");
    t.check(c1.includes(OTHER), "领地其他玩家不变");
    t.eq(rt(f("plugins/GriefPreventionData/ClaimData/claim2.yml")), fx.orig.claim2, "无关领地文件不变");

    const rev = rt(f("plugins/MiniWorld/revives.yml"));
    t.check(rev.startsWith("\uFEFF"), "revives 源文件带 UTF-8 BOM 时仍能解析并保留 BOM");
    t.check(rev.includes(`  ${A_ON}:\n    name: Alice\n    day: '2026-12-20'\n    used: 1\n    tomatoes: 2\n    locked: false`), "revives 源块改到目标 UUID 且保留内容");
    t.check(!rev.includes(A_OFF), "revives 旧目标块和旧键已移除");
    t.check(!rev.includes("used: 5"), "revives 目标旧值被覆盖");
    t.check(rev.includes(`  ${OTHER}:\n    day: '2026-12-18'\n    used: 2\n    tomatoes: 1`), "revives 其他玩家块原样保留");
    const spr = rt(f("plugins/MiniWorld/spirits.yml"));
    t.check(spr.includes(`  ${A_ON}:\n    starter: true\n    active: cat\n    bound:\n      cat:\n        name: 猫\n        data: QUJD`), "spirits 嵌套块完整保留并改名");
    t.check(!spr.includes("active: wolf") && !spr.includes(A_OFF), "spirits 旧目标块已移除");
    const ev = rt(f("plugins/MiniWorld/world-events.yml"));
    t.check(ev.includes(`- ${A_ON}`) && !ev.includes(A_OFF) && ev.includes(OTHER), "world-events dead 列表 UUID 替换");
    const tp = rt(f("plugins/MiniWorld/twilight-portals.yml"));
    t.check(tp.includes(`owner: ${A_ON}`) && tp.includes("a: world,1,2,3,0,0"), "twilight-portals owner 替换");
    const vg = rt(f("plugins/MiniWorld/villages.yml"));
    t.check(vg.includes(`elder: ${A_ON}`) && vg.includes(`- ${A_ON}`) && vg.includes(`${A_ON}: farmhouse`)
      && !vg.includes(A_OFF), "villages.yml 村长/守卫/投票 UUID 替换");
    t.check(vg.includes(`- ${OTHER}`) && vg.includes(`${OTHER}: chapel`), "villages.yml 其他玩家和村庄数据保留");
    const vp = rt(f("plugins/MiniWorld/village-players.yml"));
    t.check(vp.includes(`  ${A_ON}:\n    name: Alice\n    villages:\n      norman-1:\n        rep: 55\n        contrib: 12\n        discovered: true\n    hawker-cycle: 3`)
      && !vp.includes(A_OFF), "village-players.yml 玩家块改名并保留嵌套村庄数据");
    t.check(vp.includes(`  ${OTHER}:\n    name: Other\n    villages:\n      norman-1:\n        rep: 7`), "village-players.yml 其他玩家块保留");
    const ax = rt(f("plugins/AxGraves/data.json"));
    t.check(ax.includes(A_ON) && !ax.includes(A_OFF), "AxGraves data.json UUID 替换");
    const teams = rt(f("plugins/SimpleBackpack/teams.yml"));
    t.check(teams.includes(`- ${A_ON}`) && !teams.includes(A_OFF), "SimpleBackpack teams.yml UUID 替换");
    t.check(!ex(f("plugins/Essentials/usermap.bin")), "Essentials usermap.bin 已删除");
    t.check(!ex(f("plugins/Essentials/uuids.bin")), "Essentials uuids.bin 已删除");

    let st = stateOf(root);
    t.eq(st.last_mode, "online", "状态记录 last_mode=online");
    t.eq(st.pending_names, "", "没有待重试名字");

    const bks = backups(root);
    t.eq(bks.length, 1, "首次同步产生一个备份目录");
    const bk1 = path.join(root, ".deploy", "uuid-sync-backup", bks[0]);
    t.eq(rt(path.join(bk1, `${wd}/data/${A_ON}.dat`)), "ONLINE-DAT-OLD", "备份里有被覆盖的正版旧 .dat");
    t.eq(rt(path.join(bk1, `plugins/Essentials/userdata/${A_ON}.yml`)), fx.orig.essOld, "备份里有旧 Essentials 文件");
    t.eq(rt(path.join(bk1, `plugins/SimpleBackpack/backpacks/${A_ON}.overflow.yml`)), "overflow:\n- online-overflow-old\n", "备份里有旧 SimpleBackpack 溢出物品文件");
    t.eq(rt(path.join(bk1, "plugins/GriefPreventionData/ClaimData/claim1.yml")), fx.orig.claim1Old, "备份里有旧领地文件");
    t.eq(rt(path.join(bk1, "plugins/MiniWorld/revives.yml")), fx.orig.revives, "备份里有旧 revives.yml");
    t.eq(rt(path.join(bk1, "plugins/MiniWorld/villages.yml")), fx.orig.villages, "备份里有旧 villages.yml");
    t.eq(rt(path.join(bk1, "plugins/MiniWorld/village-players.yml")), fx.orig.villagePlayers, "备份里有旧 village-players.yml");
    t.check(!ex(path.join(bk1, "plugins/GriefPreventionData/ClaimData/claim2.yml")), "没改的文件不备份");
    t.check(Buffer.compare(rb(path.join(bk1, "plugins/Essentials/usermap.bin")), Buffer.from([0, 1, 2, 3, 255])) === 0, "备份里有 usermap.bin");
    t.check(rt(path.join(bk1, "uuid-sync.state.bak")).includes("last_mode=online"), "完整切换备份含回滚状态快照（last_mode=当前模式）");

    t.step("同一模式重启：幂等，不改文件、不产生新备份");
    const snap1 = snapshot(root);
    r = await runSync(t, root, src, ["--prev", "online", "--mode", "online", "--no-mojang"]);
    t.check(/没有变化|无需同步/.test(r.out), "同模式重启识别为无需同步");
    t.eq(snapshot(root), snap1, "同模式重启后所有文件内容不变");
    t.eq(backups(root).length, 1, "同模式重启不产生新备份");

    t.step("正版 → 离线（反向）：正版侧新数据覆盖离线侧");
    w(f(`${wd}/data/${A_ON}.dat`), "ONLINE-DAT-V2");
    w(f(`${wd}/data/${A_ON}.dat_old`), "ONLINE-DAT-V2-OLD");
    w(f(`${wd}/advancements/${A_ON}.json`), '{"progress":"online-v2"}');
    w(f(`${wd}/stats/${A_ON}.json`), '{"stat":"online-v2"}');
    w(f(`plugins/Essentials/userdata/${A_ON}.yml`), "last-account-name: Alice\nmoney: '999.0'\nhomes: {}\n");
    w(f(`plugins/LuckPerms/yaml-storage/users/${A_ON}.yml`), "name: Alice\nprimary-group: lv20\n");
    w(f(`plugins/GriefPreventionData/PlayerData/${A_ON}`), "GP-ONLINE-V2");
    w(f(`plugins/SimpleBackpack/backpacks/${A_ON}.yml`), "inventory:\n- online-v2\n");
    w(f(`plugins/SimpleBackpack/backpacks/${A_ON}.overflow.yml`), "overflow:\n- online-overflow-v2\n");
    w(f(`plugins/AuraSkills/userdata/${A_ON}.yml`), `uuid: ${A_ON}\nname: Alice\nskills:\n  mining: 99\n`);
    w(f("plugins/GriefPreventionData/ClaimData/claim1.yml"), `Owner: '${A_ON}'\nBuilders:\n- ${A_ON}\nContainers: []\n`);
    w(f("plugins/MiniWorld/revives.yml"), `players:\n  ${A_ON}:\n    name: Alice\n    day: '2026-12-21'\n    used: 3\n    tomatoes: 4\n  ${OTHER}:\n    day: '2026-12-18'\n    used: 2\n    tomatoes: 1\n    locked: false\n`);
    w(f("plugins/MiniWorld/spirits.yml"), `players:\n  ${A_ON}:\n    starter: true\n    active: wolf\n    bound:\n      wolf:\n        name: 狼\n        data: WFla\n`);
    w(f("plugins/MiniWorld/world-events.yml"), `day: 13\nactive: ''\ndead:\n- ${A_ON}\n`);
    w(f("plugins/MiniWorld/twilight-portals.yml"), `portals:\n  p1:\n    owner: ${A_ON}\n    a: world,1,2,3,0,0\n`);
    w(f("plugins/MiniWorld/villages.yml"), `format: 1\nvillages:\n  norman-1:\n    elder: ${A_ON}\n    votes:\n      ${A_ON}: market\n      ${OTHER}: chapel\n`);
    w(f("plugins/MiniWorld/village-players.yml"), `players:\n  ${A_ON}:\n    name: Alice\n    villages:\n      norman-1:\n        rep: 66\n`);
    w(f("plugins/AxGraves/data.json"), json([{ owner: A_ON, name: "Alice", items: ["v2"] }]));
    w(f("plugins/SimpleBackpack/teams.yml"), `version: 1\nteams:\n  owners:\n  - ${A_ON}\n`);
    w(f("plugins/Essentials/usermap.bin"), "cache-v2");
    w(f("plugins/Essentials/uuids.bin"), Buffer.from([9, 8, 7]));

    r = await runSync(t, root, src, ["--prev", "online", "--mode", "offline", "--no-mojang"]);
    t.check(/正版 → 离线/.test(r.out), "识别为正版 → 离线切换");
    t.eq(rt(f(`${wd}/data/${A_OFF}.dat`)), "ONLINE-DAT-V2", "离线 .dat 被正版新数据覆盖");
    t.eq(rt(f(`${wd}/data/${A_OFF}.dat_old`)), "ONLINE-DAT-V2-OLD", "离线 .dat_old 被覆盖");
    t.eq(rt(f(`${wd}/data/${A_ON}.dat`)), "ONLINE-DAT-V2", "正版源 .dat 保留");
    t.eq(rt(f(`${wd}/advancements/${A_OFF}.json`)), '{"progress":"online-v2"}', "advancements 反向同步");
    t.eq(rt(f(`${wd}/stats/${A_OFF}.json`)), '{"stat":"online-v2"}', "stats 反向同步");
    t.eq(rt(f(`plugins/Essentials/userdata/${A_OFF}.yml`)), "last-account-name: Alice\nmoney: '999.0'\nhomes: {}\n", "Essentials 反向同步");
    t.eq(rt(f(`plugins/LuckPerms/yaml-storage/users/${A_OFF}.yml`)), "name: Alice\nprimary-group: lv20\n", "LuckPerms 反向同步");
    t.eq(rt(f(`plugins/GriefPreventionData/PlayerData/${A_OFF}`)), "GP-ONLINE-V2", "GP PlayerData 反向同步");
    t.eq(rt(f(`plugins/SimpleBackpack/backpacks/${A_OFF}.yml`)), "inventory:\n- online-v2\n", "SimpleBackpack 反向同步");
    t.eq(rt(f(`plugins/SimpleBackpack/backpacks/${A_OFF}.overflow.yml`)), "overflow:\n- online-overflow-v2\n", "SimpleBackpack 溢出物品反向同步");
    const auraBack = rt(f(`plugins/AuraSkills/userdata/${A_OFF}.yml`));
    t.check(auraBack.includes(`uuid: ${A_OFF}`) && auraBack.includes("mining: 99"), "AuraSkills 反向同步并替换内部 uuid");
    const c1b = rt(f("plugins/GriefPreventionData/ClaimData/claim1.yml"));
    t.check(c1b.includes(`Owner: '${A_OFF}'`) && c1b.includes(`- ${A_OFF}`), "领地归属反向替换");
    const revB = rt(f("plugins/MiniWorld/revives.yml"));
    t.check(revB.includes(`  ${A_OFF}:\n    name: Alice\n    day: '2026-12-21'\n    used: 3\n    tomatoes: 4`), "revives 反向迁移块");
    t.check(!revB.includes(A_ON), "revives 旧正版块移除");
    t.check(revB.includes(`  ${OTHER}:\n    day: '2026-12-18'\n    used: 2`), "revives 反向迁移时其他玩家块保留");
    const sprB = rt(f("plugins/MiniWorld/spirits.yml"));
    t.check(sprB.includes(`  ${A_OFF}:\n    starter: true\n    active: wolf`) && !sprB.includes(A_ON), "spirits 反向迁移块");
    t.check(rt(f("plugins/MiniWorld/world-events.yml")).includes(`- ${A_OFF}`), "world-events 反向替换");
    t.check(rt(f("plugins/MiniWorld/twilight-portals.yml")).includes(`owner: ${A_OFF}`), "twilight-portals 反向替换");
    const vgB = rt(f("plugins/MiniWorld/villages.yml"));
    t.check(vgB.includes(`elder: ${A_OFF}`) && vgB.includes(`${A_OFF}: market`) && !vgB.includes(A_ON)
      && vgB.includes(`${OTHER}: chapel`), "villages.yml 反向替换并保留其他玩家");
    const vpB = rt(f("plugins/MiniWorld/village-players.yml"));
    t.check(vpB.includes(`  ${A_OFF}:\n    name: Alice\n    villages:\n      norman-1:\n        rep: 66`)
      && !vpB.includes(A_ON), "village-players.yml 反向迁移玩家块");
    t.check(rt(f("plugins/AxGraves/data.json")).includes(A_OFF), "AxGraves 反向替换");
    t.check(rt(f("plugins/SimpleBackpack/teams.yml")).includes(`- ${A_OFF}`), "teams.yml 反向替换");
    t.check(!ex(f("plugins/Essentials/usermap.bin")) && !ex(f("plugins/Essentials/uuids.bin")), "Essentials 缓存再次删除");
    st = stateOf(root);
    t.eq(st.last_mode, "offline", "状态记录 last_mode=offline");
    t.eq(st.pending_names, "", "反向同步无待重试");
    const bks2 = backups(root);
    t.eq(bks2.length, 2, "反向同步产生第二个备份目录");
    const bk2 = path.join(root, ".deploy", "uuid-sync-backup", bks2[bks2.length - 1]);
    t.eq(rt(path.join(bk2, `${wd}/data/${A_OFF}.dat`)), "OFFLINE-DAT-NEW", "反向备份里是离线侧旧数据");
    t.eq(rt(path.join(bk2, `plugins/SimpleBackpack/backpacks/${A_OFF}.overflow.yml`)), "overflow:\n- offline-overflow\n", "反向备份里有旧溢出物品文件");
    t.check(rb(path.join(bk2, "plugins/Essentials/uuids.bin")).equals(Buffer.from([9, 8, 7])), "反向备份里有新缓存");

    t.step("离线 → 正版再次切换：每次都取最新激活侧");
    w(f(`${wd}/data/${A_OFF}.dat`), "OFFLINE-DAT-V3");
    w(f(`${wd}/stats/${A_OFF}.json`), '{"stat":"offline-v3"}');
    w(f(`plugins/Essentials/userdata/${A_OFF}.yml`), "last-account-name: Alice\nmoney: '777.0'\nhomes: {}\n");
    w(f("plugins/MiniWorld/revives.yml"), `players:\n  ${A_OFF}:\n    name: Alice\n    day: '2026-12-22'\n    used: 0\n    tomatoes: 7\n`);
    w(f("plugins/Essentials/usermap.bin"), "cache-v3");
    r = await runSync(t, root, src, ["--prev", "offline", "--mode", "online", "--no-mojang"]);
    t.eq(rt(f(`${wd}/data/${A_ON}.dat`)), "OFFLINE-DAT-V3", "再次切正版：正版侧拿到离线 V3");
    t.eq(rt(f(`${wd}/data/${A_OFF}.dat`)), "OFFLINE-DAT-V3", "离线源保留");
    t.eq(rt(f(`${wd}/stats/${A_ON}.json`)), '{"stat":"offline-v3"}', "stats V3 同步");
    t.eq(rt(f(`plugins/Essentials/userdata/${A_ON}.yml`)), "last-account-name: Alice\nmoney: '777.0'\nhomes: {}\n", "Essentials V3 同步");
    t.check(rt(f("plugins/MiniWorld/revives.yml")).includes(`  ${A_ON}:\n    name: Alice\n    day: '2026-12-22'\n    used: 0\n    tomatoes: 7`), "revives V3 同步");
    const vg3 = rt(f("plugins/MiniWorld/villages.yml"));
    t.check(vg3.includes(`elder: ${A_ON}`) && vg3.includes(`${A_ON}: market`) && !vg3.includes(A_OFF), "villages.yml V3 再次替换");
    const vp3 = rt(f("plugins/MiniWorld/village-players.yml"));
    t.check(vp3.includes(`  ${A_ON}:\n    name: Alice`) && !vp3.includes(A_OFF), "village-players.yml V3 再次迁移");
    t.eq(stateOf(root).last_mode, "online", "再次切正版状态正确");
    t.eq(backups(root).length, 3, "第三次切换产生第三个备份目录");
    const bk3 = path.join(root, ".deploy", "uuid-sync-backup", backups(root)[2]);
    t.eq(rt(path.join(bk3, `${wd}/data/${A_ON}.dat`)), "ONLINE-DAT-V2", "第三次备份保留正版侧 V2 旧数据");

    t.step("缺正版映射：记 pending，补上映射后同模式重启重试成功");
    const pbase = path.join(t.ctx.work, "uuid-sync-pending");
    fs.rmSync(pbase, { recursive: true, force: true });
    const proot = path.join(pbase, "root");
    const psrc = path.join(pbase, "src");
    const pf = (rel) => path.join(proot, rel);
    w(pf("server.properties"), "online-mode=false\nlevel-name=world\n");
    w(path.join(psrc, "whitelist.txt"), "PendingPlayer\nGhost\n");
    w(pf(`world/players/data/${P_OFF}.dat`), "PENDING-OFFLINE");
    w(pf(`plugins/Essentials/userdata/${P_OFF}.yml`), "last-account-name: PendingPlayer\nmoney: '55.0'\n");
    r = await runSync(t, proot, psrc, ["--prev", "offline", "--mode", "online", "--no-mojang"]);
    t.check(/缺少 PendingPlayer 的正版 UUID/.test(r.out), "日志提示缺正版 UUID");
    st = stateOf(proot);
    t.eq(st.last_mode, "online", "pending 状态仍记录当前模式");
    t.eq(st.pending_source, "offline", "pending_source=offline");
    t.eq(st.pending_names, "PendingPlayer", "只把有离线数据的名字记 pending（无数据的 Ghost 不记）");
    t.check(Number(st.pending_since) > 0, "pending 记录决策时间 pending_since");
    t.check(!ex(pf(`world/players/data/${P_ON}.dat`)), "pending 时目标数据未创建");
    t.eq(backups(proot).length, 0, "没有改动不产生备份");

    w(pf("usercache.json"), json([{ name: "PendingPlayer", uuid: P_ON }]));
    r = await runSync(t, proot, psrc, ["--prev", "online", "--mode", "online", "--no-mojang"]);
    t.check(/继续上次未完成的同步/.test(r.out), "同模式重启会重试 pending");
    t.eq(rt(pf(`world/players/data/${P_ON}.dat`)), "PENDING-OFFLINE", "补映射后世界数据同步成功");
    t.eq(rt(pf(`plugins/Essentials/userdata/${P_ON}.yml`)), "last-account-name: PendingPlayer\nmoney: '55.0'\n", "补映射后 Essentials 同步成功");
    st = stateOf(proot);
    t.eq(st.pending_names, "", "重试成功后清空 pending");
    t.eq(st.pending_since, "0", "pending 清空后 pending_since 归零");
    const psnap = snapshot(proot);
    await runSync(t, proot, psrc, ["--prev", "online", "--mode", "online", "--no-mojang"]);
    t.eq(snapshot(proot), psnap, "pending 清空后同模式重启不再改动");

    t.step("歧义映射：同名多个正版 UUID 时警告并跳过，不合并");
    const abase = path.join(t.ctx.work, "uuid-sync-ambiguous");
    fs.rmSync(abase, { recursive: true, force: true });
    const aroot = path.join(abase, "root");
    const asrc = path.join(abase, "src");
    const af = (rel) => path.join(aroot, rel);
    w(af("server.properties"), "online-mode=false\n");
    w(path.join(asrc, "whitelist.txt"), "Alice\n");
    w(af("usercache.json"), json([
      { name: "Alice", uuid: "44444444-4444-4444-8444-444444444444" },
      { name: "Alice", uuid: "55555555-5555-4555-8555-555555555555" },
    ]));
    w(af(`world/players/data/${A_OFF}.dat`), "AMBIG-OFFLINE");
    r = await runSync(t, aroot, asrc, ["--prev", "offline", "--mode", "online", "--no-mojang"]);
    t.check(/多个正版 UUID 候选/.test(r.out), "警告多个正版 UUID 候选");
    t.check(!ex(af(`world/players/data/44444444-4444-4444-8444-444444444444.dat`)), "歧义时不写入候选一");
    t.check(!ex(af(`world/players/data/55555555-5555-4555-8555-555555555555.dat`)), "歧义时不写入候选二");
    t.eq(stateOf(aroot).pending_names, "", "歧义不算缺映射，不记 pending");
    t.eq(backups(aroot).length, 0, "歧义时无备份");

    t.step("首次无 state + prev=online：正版侧较新保留，离线较新或正版无数据才补救；--force-rescue 强制");
    {
      const base = path.join(t.ctx.work, "uuid-sync-first-rescue");
      fs.rmSync(base, { recursive: true, force: true });
      const root = path.join(base, "root");
      const src = path.join(base, "src");
      const f = (rel) => path.join(root, rel);
      w(f("server.properties"), "online-mode=true\nlevel-name=world\n");
      w(path.join(src, "whitelist.txt"), "Alice\nBob\nCarol\nNoOffline\nDave\nEve\nFrank\nGrace\n");
      w(f("usercache.json"), json([
        { name: "Alice", uuid: A_ON },
        { name: "Bob", uuid: B_ON },
        { name: "Carol", uuid: P_ON },
        { name: "NoOffline", uuid: N_ON },
        { name: "Dave", uuid: D_ON },
        { name: "Eve", uuid: E_ON },
        { name: "Frank", uuid: F_ON },
        { name: "Grace", uuid: G_ON },
      ]));
      const offFiles = [
        [`world/players/data/${A_OFF}.dat`, "ALICE-OFF-OLD", "2026-12-03T00:00:00Z"],
        [`world/players/data/${B_OFF}.dat`, "BOB-OFF-NEW", "2026-12-03T00:00:00Z"],
        [`world/players/data/${P_OFF}.dat`, "CAROL-OFF-ONLY", "2026-12-01T00:00:00Z"],
        [`world/players/data/${D_OFF}.dat`, "DAVE-OFF-OLD", "2026-12-03T00:00:00Z"],
        [`world/players/data/${E_OFF}.dat`, "EVE-OFF-OLD", "2026-12-01T00:00:00Z"],
        [`world/players/data/${F_OFF}.dat`, "FRANK-OFF-OLD", "2026-12-01T00:00:00Z"],
        [`plugins/Essentials/userdata/${A_OFF}.yml`, "last-account-name: Alice\nmoney: '1.0'\n", "2026-12-03T00:00:00Z"],
        [`plugins/Essentials/userdata/${B_OFF}.yml`, "last-account-name: Bob\nmoney: '2.0'\n", "2026-12-03T00:00:00Z"],
        [`plugins/Essentials/userdata/${P_OFF}.yml`, "last-account-name: Carol\nmoney: '3.0'\n", "2026-12-01T00:00:00Z"],
        [`plugins/Essentials/userdata/${E_OFF}.yml`, "last-account-name: Eve\nmoney: '5.0'\ntimestamps:\n  login: 4102444700000\n  logout: 4102444800000\n", "2026-12-01T00:00:00Z"],
      ];
      for (const [rel, data, iso] of offFiles) { w(f(rel), data); setMtime(f(rel), iso); }
      const onFiles = [
        [`world/players/data/${A_ON}.dat`, "ALICE-ON-NEW", "2026-12-02T00:00:00Z"],
        [`world/players/data/${B_ON}.dat`, "BOB-ON-OLD", "2026-12-01T00:00:00Z"],
        [`world/players/data/${D_ON}.dat`, "DAVE-ON-NEW", "2026-12-01T00:00:00Z"],
        [`world/players/data/${E_ON}.dat`, "EVE-ON-NEW", "2026-12-02T00:00:00Z"],
        [`world/players/data/${F_ON}.dat`, "FRANK-ON-NEW", "2026-12-02T00:00:00Z"],
        [`world/players/data/${N_ON}.dat`, "NOOFFLINE-ON-ONLY", "2026-12-02T00:00:00Z"],
        [`plugins/Essentials/userdata/${A_ON}.yml`, "last-account-name: Alice\nmoney: '10.0'\ntimestamps:\n  login: 4102444700000\n  logout: 4102444800000\n", "2026-12-02T00:00:00Z"],
        [`plugins/Essentials/userdata/${B_ON}.yml`, "last-account-name: Bob\nmoney: '20.0'\n", "2026-12-01T00:00:00Z"],
        [`plugins/Essentials/userdata/${D_ON}.yml`, "last-account-name: Dave\nmoney: '30.0'\nlastLogoff: 4102444800\n", "2026-12-01T00:00:00Z"],
        [`plugins/Essentials/userdata/${E_ON}.yml`, "last-account-name: Eve\nmoney: '50.0'\ntimestamps:\n  login: 1700000000000\n  logout: 1700000000000\n", "2026-12-02T00:00:00Z"],
        [`plugins/Essentials/userdata/${N_ON}.yml`, "last-account-name: NoOffline\nmoney: '40.0'\n", "2026-12-02T00:00:00Z"],
      ];
      for (const [rel, data, iso] of onFiles) { w(f(rel), data); setMtime(f(rel), iso); }
      // 共享文件整文件 mtime 更新（模拟 WorldEvents/revives 每日保存），不能影响逐玩家时间比较
      w(f("plugins/MiniWorld/world-events.yml"), `day: 12\nclock-ticks: 1000\nactive: ''\ndead:\n- ${A_OFF}\n- ${B_OFF}\n- ${F_OFF}\n`);
      setMtime(f("plugins/MiniWorld/world-events.yml"), "2026-12-05T00:00:00Z");
      w(f("plugins/MiniWorld/revives.yml"), `players:\n  ${F_OFF}:\n    name: Frank\n    day: '2026-12-18'\n    used: 1\n  ${G_OFF}:\n    name: Grace\n    day: '2026-12-18'\n    used: 1\n`);
      setMtime(f("plugins/MiniWorld/revives.yml"), "2026-12-05T00:00:00Z");
      w(f("plugins/MiniWorld/twilight-portals.yml"), `portals:\n  p1:\n    owner: ${G_ON}\n    a: world,1,2,3,0,0\n`);
      setMtime(f("plugins/MiniWorld/twilight-portals.yml"), "2026-12-04T00:00:00Z");

      let rr = await runSync(t, root, src, ["--prev", "online", "--mode", "online", "--no-mojang"]);
      t.check(/首次运行且没有有效的同步状态/.test(rr.out), "首次运行无 state 且同为正版模式进入安全补救");
      t.check(/首次补救保留正版侧：Alice/.test(rr.out), "真实 Essentials timestamps.logout 更新时保留正版侧");
      t.check(/首次补救保留正版侧：Dave/.test(rr.out), "旧格式 lastLogoff 兼容，仍保留正版侧");
      t.check(/首次补救保留正版侧：Frank/.test(rr.out), "共享文件 mtime 较新但逐玩家文件较旧时保留正版侧");
      t.check(/首次补救跳过 Grace：无法判断两侧数据时间/.test(rr.out), "两边只有共享文件、无可靠逐玩家时间时保留现状");
      t.check(/首次补救同步：Bob/.test(rr.out), "离线侧逐玩家文件较新时补救同步");
      t.check(/首次补救同步：Carol/.test(rr.out), "正版侧无对应数据时补救同步");
      t.check(/首次补救同步：Eve/.test(rr.out), "离线 Essentials 真实 timestamps.logout 更新时补救同步");
      t.eq(rt(f(`world/players/data/${A_ON}.dat`)), "ALICE-ON-NEW", "Alice 正版较新 .dat 不被离线旧数据覆盖");
      t.eq(rt(f(`world/players/data/${A_OFF}.dat`)), "ALICE-OFF-OLD", "Alice 离线旧数据保留");
      t.eq(rt(f(`plugins/Essentials/userdata/${A_ON}.yml`)), "last-account-name: Alice\nmoney: '10.0'\ntimestamps:\n  login: 4102444700000\n  logout: 4102444800000\n", "Alice 正版 Essentials 真实 timestamps 更新，不被离线覆盖");
      t.eq(rt(f(`world/players/data/${D_ON}.dat`)), "DAVE-ON-NEW", "Dave 正版较新（旧 lastLogoff）不被覆盖");
      t.eq(rt(f(`world/players/data/${F_ON}.dat`)), "FRANK-ON-NEW", "Frank 共享文件 mtime 较新也不得覆盖正版较新逐玩家数据");
      t.check(!ex(f(`world/players/data/${G_ON}.dat`)), "Grace 两侧只有共享文件无法判断时间时不创建正版目标");
      t.eq(rt(f(`world/players/data/${B_ON}.dat`)), "BOB-OFF-NEW", "Bob 离线较新 .dat 补救到正版");
      t.eq(rt(f(`plugins/Essentials/userdata/${B_ON}.yml`)), "last-account-name: Bob\nmoney: '2.0'\n", "Bob 离线较新 Essentials 补救到正版");
      t.eq(rt(f(`world/players/data/${P_ON}.dat`)), "CAROL-OFF-ONLY", "Carol 正版无数据时离线数据补救到正版");
      t.eq(rt(f(`plugins/Essentials/userdata/${P_ON}.yml`)), "last-account-name: Carol\nmoney: '3.0'\n", "Carol 正版无 Essentials 时补救");
      t.eq(rt(f(`world/players/data/${E_ON}.dat`)), "EVE-OFF-OLD", "Eve 离线真实 timestamps 更新时世界数据补救到正版");
      t.check(rt(f(`plugins/Essentials/userdata/${E_ON}.yml`)).includes("logout: 4102444800000"), "Eve 离线 Essentials 补救到正版");
      t.eq(rt(f(`world/players/data/${N_ON}.dat`)), "NOOFFLINE-ON-ONLY", "无离线源数据时不覆盖正版目标");
      t.eq(rt(f(`plugins/Essentials/userdata/${N_ON}.yml`)), "last-account-name: NoOffline\nmoney: '40.0'\n", "无离线源数据时不覆盖正版 Essentials");
      t.check(!ex(f(`world/players/data/${N_OFF}.dat`)), "无离线源数据时不创建离线目标");
      t.eq(stateOf(root).last_mode, "online", "首次补救后写入 last_mode=online");
      t.eq(stateOf(root).rescue_names || "", "", "首次补救完成后清空 rescue_names");
      t.eq(backups(root).length, 1, "首次补救只为被覆盖的目标建一个备份目录");
      const bk = path.join(root, ".deploy", "uuid-sync-backup", backups(root)[0]);
      t.eq(rt(path.join(bk, `world/players/data/${B_ON}.dat`)), "BOB-ON-OLD", "备份里有 Bob 被覆盖的正版旧 .dat");
      t.eq(rt(path.join(bk, `plugins/Essentials/userdata/${B_ON}.yml`)), "last-account-name: Bob\nmoney: '20.0'\n", "备份里有 Bob 被覆盖的正版旧 Essentials");
      t.check(!ex(path.join(bk, `world/players/data/${A_ON}.dat`)), "被保留的 Alice 正版文件不进备份");
      t.check(!ex(path.join(bk, `world/players/data/${F_ON}.dat`)), "被保留的 Frank 正版文件不进备份");
      const bakState = rt(path.join(bk, "uuid-sync.state.bak"));
      t.check(bakState.includes("last_mode=online") && bakState.includes("pending_names=\n") && bakState.includes("rescue_names=\n"), "备份目录含回滚用状态快照");

      // 显式 --force-rescue：即使正版侧更新也强制用离线数据覆盖
      w(f(`world/players/data/${A_OFF}.dat`), "ALICE-OFF-FORCE");
      setMtime(f(`world/players/data/${A_OFF}.dat`), "2026-12-01T00:00:00Z");
      w(f(`plugins/Essentials/userdata/${A_OFF}.yml`), "last-account-name: Alice\nmoney: '99.0'\n");
      setMtime(f(`plugins/Essentials/userdata/${A_OFF}.yml`), "2026-12-01T00:00:00Z");
      setMtime(f(`world/players/data/${A_ON}.dat`), "2026-12-02T00:00:00Z");
      setMtime(f(`plugins/Essentials/userdata/${A_ON}.yml`), "2026-12-02T00:00:00Z");
      rr = await runSync(t, root, src, ["--prev", "online", "--mode", "online", "--force-rescue", "--no-mojang"]);
      t.check(/--force-rescue/.test(rr.out), "--force-rescue 输出强制补救说明");
      t.eq(rt(f(`world/players/data/${A_ON}.dat`)), "ALICE-OFF-FORCE", "--force-rescue 无视时间比较强制覆盖正版 .dat");
      t.eq(rt(f(`plugins/Essentials/userdata/${A_ON}.yml`)), "last-account-name: Alice\nmoney: '99.0'\n", "--force-rescue 强制覆盖正版 Essentials");
      const bks2 = backups(root);
      t.eq(bks2.length, 2, "--force-rescue 产生新备份目录");
      t.eq(rt(path.join(root, ".deploy", "uuid-sync-backup", bks2[bks2.length - 1], `world/players/data/${A_ON}.dat`)), "ALICE-ON-NEW", "--force-rescue 备份被覆盖的正版旧文件");
      t.eq(stateOf(root).last_mode, "online", "force-rescue 后状态仍为 online");
      t.eq(stateOf(root).rescue_names || "", "", "force-rescue 完成后清空 rescue_names");

      // 无 state 且 prev=unknown（等价于同模式）也必须走安全时间比较
      w(f(`world/players/data/${A_ON}.dat`), "ALICE-ON-NEWER");
      setMtime(f(`world/players/data/${A_ON}.dat`), "2026-12-05T00:00:00Z");
      setMtime(f(`world/players/data/${A_OFF}.dat`), "2026-12-01T00:00:00Z");
      setMtime(f(`plugins/Essentials/userdata/${A_ON}.yml`), "2026-12-05T00:00:00Z");
      setMtime(f(`plugins/Essentials/userdata/${A_OFF}.yml`), "2026-12-01T00:00:00Z");
      fs.rmSync(f(".deploy/uuid-sync.state"), { force: true });
      rr = await runSync(t, root, src, ["--prev", "unknown", "--mode", "online", "--no-mojang"]);
      t.eq(rt(f(`world/players/data/${A_ON}.dat`)), "ALICE-ON-NEWER", "prev=unknown 无 state 时正版较新仍保留正版");
      t.eq(backups(root).length, 2, "prev=unknown 无 state 保留正版侧时不产生新备份");
    }

    t.step("首次补救缺正版映射记 pending：补齐映射后仍按时间比较，不盲覆盖正版");
    {
      const base = path.join(t.ctx.work, "uuid-sync-first-rescue-pending");
      fs.rmSync(base, { recursive: true, force: true });
      const root = path.join(base, "root");
      const src = path.join(base, "src");
      const f = (rel) => path.join(root, rel);
      w(f("server.properties"), "online-mode=true\nlevel-name=world\n");
      w(path.join(src, "whitelist.txt"), "Alice\n");
      w(f(`world/players/data/${A_OFF}.dat`), "RESCUE-PENDING-OFF-OLD");
      setMtime(f(`world/players/data/${A_OFF}.dat`), "2026-12-01T00:00:00Z");
      w(f(`world/players/data/${A_ON}.dat`), "RESCUE-PENDING-ON-NEW");
      setMtime(f(`world/players/data/${A_ON}.dat`), "2026-12-05T00:00:00Z");
      let rr = await runSync(t, root, src, ["--prev", "online", "--mode", "online", "--no-mojang"]);
      t.check(/已记入待重试/.test(rr.out), "首次补救缺正版 UUID 记 pending");
      let st = stateOf(root);
      t.eq(st.last_mode, "online", "首次补救 pending 后状态 last_mode=online");
      t.eq(st.pending_names, "Alice", "状态记下待重试 Alice");
      t.eq(st.pending_rescue, "1", "状态标记仍是首次安全补救");
      t.eq(rt(f(`world/players/data/${A_ON}.dat`)), "RESCUE-PENDING-ON-NEW", "缺映射时不覆盖正版数据");
      // 下次开服补齐了正版 UUID 映射，仍在同模式重试：正版侧更新，必须保留正版侧
      w(f("usercache.json"), json([{ name: "Alice", uuid: A_ON }]));
      rr = await runSync(t, root, src, ["--prev", "online", "--mode", "online", "--no-mojang"]);
      t.check(/仍按首次补救的时间比较规则/.test(rr.out) && /首次补救保留正版侧：Alice/.test(rr.out), "pending 重试仍走首次补救时间比较");
      t.eq(rt(f(`world/players/data/${A_ON}.dat`)), "RESCUE-PENDING-ON-NEW", "pending 重试不盲覆盖较新的正版数据");
      st = stateOf(root);
      t.eq(st.pending_names, "", "补救完成清空待重试");
      t.eq(st.pending_rescue, "0", "补救完成清除 pending_rescue 标记");
    }

    t.step("完整切换在解析前先写旧侧标记；状态写失败中止迁移");
    {
      const base = path.join(t.ctx.work, "uuid-sync-marker-before-io");
      fs.rmSync(base, { recursive: true, force: true });
      const root = path.join(base, "root");
      const src = path.join(base, "src");
      const f = (rel) => path.join(root, rel);
      w(f("server.properties"), "online-mode=true\nlevel-name=world\n");
      w(path.join(src, "whitelist.txt"), "Alice\n");
      w(f("usercache.json"), json([{ name: "Alice", uuid: A_ON }]));
      w(f(`world/players/data/${A_OFF}.dat`), "PRE-MARK-OFF");
      w(f(`world/players/data/${A_ON}.dat`), "PRE-MARK-ON-OLD");
      let rr = await runSync(t, root, src, ["--prev", "offline", "--mode", "online", "--no-mojang"], [], { UUID_SYNC_TEST_ABORT: "after-marker" });
      t.check(/测试钩子：在完整切换标记后中止/.test(rr.out), "在身份解析前中止测试钩子生效");
      t.eq(stateOf(root).last_mode, "offline", "解析前已把旧侧 last_mode=offline 写入状态");
      t.eq(rt(f(`world/players/data/${A_ON}.dat`)), "PRE-MARK-ON-OLD", "标记阶段尚未复制数据");
      rr = await runSync(t, root, src, ["--prev", "offline", "--mode", "online", "--no-mojang"]);
      t.eq(rt(f(`world/players/data/${A_ON}.dat`)), "PRE-MARK-OFF", "带旧侧标记重跑后完整切换成功");
      t.eq(stateOf(root).last_mode, "online", "完整切换完成后写入新侧 last_mode");

      const root2 = path.join(base, "root2");
      const f2 = (rel) => path.join(root2, rel);
      w(f2("server.properties"), "online-mode=true\nlevel-name=world\n");
      w(path.join(src, "whitelist.txt"), "Alice\n");
      w(f2("usercache.json"), json([{ name: "Alice", uuid: A_ON }]));
      w(f2(`world/players/data/${A_OFF}.dat`), "NO-MARK-OFF");
      w(f2(`world/players/data/${A_ON}.dat`), "NO-MARK-ON-OLD");
      fs.mkdirSync(f2(".deploy"), { recursive: true });
      fs.chmodSync(f2(".deploy"), 0o555);
      let rr2;
      try {
        rr2 = await runSync(t, root2, src, ["--prev", "offline", "--mode", "online", "--no-mojang"]);
      } finally {
        fs.chmodSync(f2(".deploy"), 0o755);
      }
      t.check(/写入同步状态失败/.test(rr2.out) && /已中止本次切换同步/.test(rr2.out), "状态写失败打印日志并中止切换");
      t.eq(rt(f2(`world/players/data/${A_ON}.dat`)), "NO-MARK-ON-OLD", "无标记时中止迁移，不覆盖正版数据");
    }

    t.step("pending 重试中断不改 last_mode，不会误触发全量覆盖");
    {
      const base = path.join(t.ctx.work, "uuid-sync-pending-interrupt");
      fs.rmSync(base, { recursive: true, force: true });
      const root = path.join(base, "root");
      const src = path.join(base, "src");
      const f = (rel) => path.join(root, rel);
      w(f("server.properties"), "online-mode=true\nlevel-name=world\n");
      w(path.join(src, "whitelist.txt"), "Alice\nBob\n");
      w(f("usercache.json"), json([{ name: "Alice", uuid: A_ON }, { name: "Bob", uuid: B_ON }]));
      w(f(".deploy/uuid-sync.state"), "last_mode=online\npending_source=offline\npending_names=Alice\npending_rescue=0\n");
      w(f(`world/players/data/${A_OFF}.dat`), "A-PENDING-OFF");
      setMtime(f(`world/players/data/${A_OFF}.dat`), "2026-12-03T00:00:00Z");
      w(f(`world/players/data/${B_OFF}.dat`), "B-FULL-OFF-DO-NOT-COPY");
      w(f(`world/players/data/${A_ON}.dat`), "A-ON-OLD");
      setMtime(f(`world/players/data/${A_ON}.dat`), "2026-12-01T00:00:00Z");
      w(f(`world/players/data/${B_ON}.dat`), "B-ON-NEW-KEEP");
      let rr = await runSync(t, root, src, ["--prev", "online", "--mode", "online", "--no-mojang"], [], { UUID_SYNC_TEST_ABORT: "before-migrate" });
      t.check(/测试钩子：在迁移前中止/.test(rr.out), "pending 重试在迁移前中止");
      let st = stateOf(root);
      t.eq(st.last_mode, "online", "pending 重试中断后 last_mode 仍是 online，不写旧侧标记");
      t.eq(st.pending_names, "Alice", "pending 重试中断后原 pending_names 保留");
      t.eq(st.pending_source, "offline", "pending 重试中断后 pending_source 保留");
      t.eq(backups(root).length, 0, "中断时未开始复制，不产生备份");
      t.eq(rt(f(`world/players/data/${A_ON}.dat`)), "A-ON-OLD", "中断时 pending 目标尚未复制");
      rr = await runSync(t, root, src, ["--prev", "online", "--mode", "online", "--no-mojang"]);
      t.eq(rt(f(`world/players/data/${A_ON}.dat`)), "A-PENDING-OFF", "重启后只续完 pending 的 Alice");
      t.eq(rt(f(`world/players/data/${B_ON}.dat`)), "B-ON-NEW-KEEP", "非 pending 的 Bob 正版数据不被全量覆盖");
      t.eq(rt(f(`world/players/data/${B_OFF}.dat`)), "B-FULL-OFF-DO-NOT-COPY", "非 pending 玩家离线源文件保持原样");
      st = stateOf(root);
      t.eq(st.last_mode, "online", "pending 重试完成后 last_mode=online");
      t.eq(st.pending_names, "", "pending 重试完成后清空 pending");
    }


    t.step("pending 重试时目标侧后来变新：保留目标并提示人工 --force-rescue");
    {
      const base = path.join(t.ctx.work, "uuid-sync-pending-newer");
      fs.rmSync(base, { recursive: true, force: true });
      const root = path.join(base, "root");
      const src = path.join(base, "src");
      const f = (rel) => path.join(root, rel);
      w(f("server.properties"), "online-mode=true\nlevel-name=world\n");
      w(path.join(src, "whitelist.txt"), "Alice\n");
      w(f("usercache.json"), json([{ name: "Alice", uuid: A_ON }]));
      w(f(".deploy/uuid-sync.state"), "last_mode=online\npending_source=offline\npending_names=Alice\npending_rescue=0\n");
      w(f(`world/players/data/${A_OFF}.dat`), "OFFLINE-OLD");
      setMtime(f(`world/players/data/${A_OFF}.dat`), "2026-12-01T00:00:00Z");
      w(f(`world/players/data/${A_ON}.dat`), "ONLINE-NEW-PLAYED");
      setMtime(f(`world/players/data/${A_ON}.dat`), "2026-12-05T00:00:00Z");
      let rr = await runSync(t, root, src, ["--prev", "online", "--mode", "online", "--no-mojang"]);
      t.check(/pending 重试保留正版侧：Alice/.test(rr.out), "目标侧切换后更新时保留正版侧");
      t.check(/--force-rescue/.test(rr.out), "提示确需覆盖可手动 --force-rescue");
      t.check(/待重试名单中的 Alice 本次无需同步或无法确定/.test(rr.out), "日志明确说明 Alice 移出待重试名单");
      t.eq(rt(f(`world/players/data/${A_ON}.dat`)), "ONLINE-NEW-PLAYED", "较新的正版目标数据不被旧离线 pending 覆盖");
      t.eq(rt(f(`world/players/data/${A_OFF}.dat`)), "OFFLINE-OLD", "离线源保持不变");
      t.eq(backups(root).length, 0, "没有覆盖时不产生备份");
      let st = stateOf(root);
      t.eq(st.last_mode, "online", "paused pending 后 last_mode 保持 online");
      t.eq(st.pending_names, "", "保留目标后清空 pending_names");
      t.eq(st.pending_source, "", "清空 pending 后 pending_source 为空");

      // 有 pending_since（正常状态机生成）时：目标侧写入时间晚于决策时间也要保留
      const base2 = path.join(t.ctx.work, "uuid-sync-pending-since");
      fs.rmSync(base2, { recursive: true, force: true });
      const root2 = path.join(base2, "root");
      const src2 = path.join(base2, "src");
      const f2 = (rel) => path.join(root2, rel);
      w(f2("server.properties"), "online-mode=false\nlevel-name=world\n");
      w(path.join(src2, "whitelist.txt"), "Alice\n");
      w(f2(".deploy/uuid-sync.state"), "last_mode=online\npending_source=\npending_names=\n");
      w(f2(`world/players/data/${A_OFF}.dat`), "GEN-OFF");
      rr = await runSync(t, root2, src2, ["--prev", "offline", "--mode", "online", "--no-mojang"]);
      st = stateOf(root2);
      t.eq(st.pending_names, "Alice", "缺映射生成 pending_since 场景");
      t.eq(st.pending_rescue, "0", "普通完整切换缺映射不是首次补救 pending");
      t.check(Number(st.pending_since) > 0, "生成状态含 pending_since");
      w(f2("usercache.json"), json([{ name: "Alice", uuid: A_ON }]));
      w(f2(`world/players/data/${A_ON}.dat`), "GEN-ON-TARGET-UPDATED");
      setMtime(f2(`world/players/data/${A_ON}.dat`), "2030-01-01T00:00:00Z");
      rr = await runSync(t, root2, src2, ["--prev", "online", "--mode", "online", "--no-mojang"]);
      t.check(/pending 重试保留正版侧：Alice/.test(rr.out), "按 pending_since 判断目标侧后来有更新");
      t.eq(rt(f2(`world/players/data/${A_ON}.dat`)), "GEN-ON-TARGET-UPDATED", "pending_since 场景不覆盖较新目标");
      st = stateOf(root2);
      t.eq(st.pending_names, "", "pending_since 场景保留后清空 pending");
      t.eq(st.pending_since, "0", "pending_since 清空归零");
    }

    t.step("反向切换含 pending/rescue：跳过待同步侧玩家并保留名单，不整份覆盖");
    {
      const base = path.join(t.ctx.work, "uuid-sync-reverse-pending");
      fs.rmSync(base, { recursive: true, force: true });
      const root = path.join(base, "root");
      const src = path.join(base, "src");
      const f = (rel) => path.join(root, rel);
      w(f("server.properties"), "online-mode=false\nlevel-name=world\n");
      w(path.join(src, "whitelist.txt"), "Alice\nBob\n");
      w(f("usercache.json"), json([{ name: "Alice", uuid: A_ON }, { name: "Bob", uuid: B_ON }]));
      w(f(".deploy/uuid-sync.state"), "last_mode=online\npending_source=offline\npending_names=Alice\npending_rescue=0\n");
      w(f(`world/players/data/${A_OFF}.dat`), "ALICE-OFF-FULL-NEWER");
      setMtime(f(`world/players/data/${A_OFF}.dat`), "2026-12-05T00:00:00Z");
      w(f(`world/players/data/${A_ON}.dat`), "ALICE-ON-OLD-PARTIAL");
      setMtime(f(`world/players/data/${A_ON}.dat`), "2026-12-01T00:00:00Z");
      w(f(`world/players/data/${B_OFF}.dat`), "BOB-OFF-OLD");
      w(f(`world/players/data/${B_ON}.dat`), "BOB-ON-NEW");
      let rr = await runSync(t, root, src, ["--prev", "online", "--mode", "offline", "--no-mojang"]);
      t.check(/来源侧 离线 正是本次切换目标侧/.test(rr.out), "识别 pending 来源侧就是本次目标侧");
      t.check(/不覆盖待同步侧数据：Alice/.test(rr.out), "日志说明跳过并保留 Alice");
      t.check(!/忽略上次未完成/.test(rr.out), "不再静默忽略 pending 名单");
      t.eq(rt(f(`world/players/data/${A_OFF}.dat`)), "ALICE-OFF-FULL-NEWER", "待同步侧 Alice 离线全量数据不被正版旧数据覆盖");
      t.eq(rt(f(`world/players/data/${A_ON}.dat`)), "ALICE-ON-OLD-PARTIAL", "Alice 正版侧也不动");
      t.eq(rt(f(`world/players/data/${B_OFF}.dat`)), "BOB-ON-NEW", "其他玩家仍正常反向切换");
      let st = stateOf(root);
      t.eq(st.last_mode, "offline", "反向切换完成记录 last_mode=offline");
      t.eq(st.pending_source, "offline", "pending_source 继续保留 offline");
      t.eq(st.pending_names, "Alice", "pending_names 仍保留 Alice");
      const bks = backups(root);
      t.eq(bks.length, 1, "只备份被覆盖的 Bob 离线文件");
      t.check(!ex(path.join(root, ".deploy", "uuid-sync-backup", bks[0], `world/players/data/${A_OFF}.dat`)), "Alice 离线源文件未被备份（未覆盖）");
      // 保持离线模式重启：名单来源与当前模式相同，必须继续保留而不是清空
      const snap = snapshot(root);
      rr = await runSync(t, root, src, ["--prev", "offline", "--mode", "offline", "--no-mojang"]);
      t.check(/来源与当前模式相同（离线），保留名单/.test(rr.out), "同模式启动遇到同侧名单保留等待切换");
      t.eq(snapshot(root), snap, "同模式保留名单不改任何文件/状态");
      st = stateOf(root);
      t.eq(st.pending_names, "Alice", "同模式重启后 pending_names 仍保留");
      t.eq(st.last_mode, "offline", "同模式重启后 last_mode 仍为 offline");

      // 反向切换含 rescue_names：跳过并保留
      const base2 = path.join(t.ctx.work, "uuid-sync-reverse-rescue");
      fs.rmSync(base2, { recursive: true, force: true });
      const root2 = path.join(base2, "root");
      const f2 = (rel) => path.join(root2, rel);
      w(f2("server.properties"), "online-mode=false\nlevel-name=world\n");
      w(path.join(src, "whitelist.txt"), "Alice\n");
      w(f2("usercache.json"), json([{ name: "Alice", uuid: A_ON }]));
      w(f2(".deploy/uuid-sync.state"), "last_mode=online\npending_source=offline\npending_names=\npending_rescue=0\nrescue_names=Alice\n");
      w(f2(`world/players/data/${A_OFF}.dat`), "RESCUE-OFF-FULL");
      w(f2(`world/players/data/${A_ON}.dat`), "RESCUE-ON-PARTIAL");
      w(f2(`plugins/Essentials/userdata/${A_OFF}.yml`), "last-account-name: Alice\nmoney: '88.0'\n");
      rr = await runSync(t, root2, src, ["--prev", "online", "--mode", "offline", "--no-mojang"]);
      t.check(/来源侧 离线 正是本次切换目标侧/.test(rr.out) && /不覆盖待同步侧数据：Alice/.test(rr.out), "rescue 名单在反向切换时同样受保护");
      t.check(!/忽略上次未完成/.test(rr.out), "rescue 名单不静默丢弃");
      t.eq(rt(f2(`world/players/data/${A_OFF}.dat`)), "RESCUE-OFF-FULL", "rescue 离线全量数据不被半截正版数据覆盖");
      t.eq(rt(f2(`plugins/Essentials/userdata/${A_OFF}.yml`)), "last-account-name: Alice\nmoney: '88.0'\n", "rescue 离线 Essentials 不被覆盖");
      st = stateOf(root2);
      t.eq(st.last_mode, "offline", "rescue 反向切换记录 last_mode=offline");
      t.eq(st.rescue_names, "Alice", "rescue_names 继续保留");
      t.eq(st.pending_source, "offline", "rescue 保留时 pending_source 仍为 offline");
      rr = await runSync(t, root2, src, ["--prev", "offline", "--mode", "offline", "--no-mojang"]);
      t.eq(stateOf(root2).rescue_names, "Alice", "同模式离线重启仍保留 rescue_names");

      // 反向切换在写标记后被杀：标记状态里也必须保留名单
      const base3 = path.join(t.ctx.work, "uuid-sync-reverse-marker");
      fs.rmSync(base3, { recursive: true, force: true });
      const root3 = path.join(base3, "root");
      const f3 = (rel) => path.join(root3, rel);
      w(f3("server.properties"), "online-mode=false\nlevel-name=world\n");
      w(path.join(src, "whitelist.txt"), "Alice\n");
      w(f3("usercache.json"), json([{ name: "Alice", uuid: A_ON }]));
      w(f3(".deploy/uuid-sync.state"), "last_mode=online\npending_source=offline\npending_names=Alice\npending_rescue=0\n");
      w(f3(`world/players/data/${A_OFF}.dat`), "REVERSE-MARK-OFF");
      w(f3(`world/players/data/${A_ON}.dat`), "REVERSE-MARK-ON");
      rr = await runSync(t, root3, src, ["--prev", "online", "--mode", "offline", "--no-mojang"], [], { UUID_SYNC_TEST_ABORT: "after-marker" });
      t.check(/测试钩子：在完整切换标记后中止/.test(rr.out), "反向切换在标记后中止");
      st = stateOf(root3);
      t.eq(st.last_mode, "online", "标记阶段记录旧侧 last_mode=online");
      t.eq(st.pending_names, "Alice", "标记阶段保留 pending_names");
      t.eq(st.pending_source, "offline", "标记阶段保留 pending_source");
      t.eq(rt(f3(`world/players/data/${A_OFF}.dat`)), "REVERSE-MARK-OFF", "标记阶段未覆盖离线待同步数据");
      rr = await runSync(t, root3, src, ["--prev", "offline", "--mode", "offline", "--no-mojang"]);
      st = stateOf(root3);
      t.eq(st.last_mode, "offline", "标记后重跑补完反向切换");
      t.eq(st.pending_names, "Alice", "补完后仍保留 pending_names");
      t.eq(rt(f3(`world/players/data/${A_OFF}.dat`)), "REVERSE-MARK-OFF", "补完后仍不覆盖待同步侧 Alice");
    }

    t.step("pending 正版→离线重试同样保护较新的离线目标；方向提示准确");
    {
      const base = path.join(t.ctx.work, "uuid-sync-pending-online-offline");
      fs.rmSync(base, { recursive: true, force: true });
      const root = path.join(base, "root");
      const src = path.join(base, "src");
      const f = (rel) => path.join(root, rel);
      w(f("server.properties"), "online-mode=false\nlevel-name=world\n");
      w(path.join(src, "whitelist.txt"), "Alice\n");
      w(f("usercache.json"), json([{ name: "Alice", uuid: A_ON }]));
      w(f(`world/players/data/${A_ON}.dat`), "ONLINE-SOURCE-OLD");
      setMtime(f(`world/players/data/${A_ON}.dat`), "2026-12-01T00:00:00Z");
      w(f(`plugins/Essentials/userdata/${A_ON}.yml`), "last-account-name: Alice\nmoney: '10.0'\n");
      setMtime(f(`plugins/Essentials/userdata/${A_ON}.yml`), "2026-12-01T00:00:00Z");
      const essDir = f("plugins/Essentials/userdata");
      fs.chmodSync(essDir, 0o555);
      let rr;
      try {
        rr = await runSync(t, root, src, ["--prev", "online", "--mode", "offline", "--no-mojang"]);
      } finally {
        fs.chmodSync(essDir, 0o755);
      }
      t.check(/Essentials 玩家数据失败/.test(rr.out), "模拟正版→离线完整切换时 Essentials 失败");
      let st = stateOf(root);
      t.eq(st.last_mode, "offline", "完整切换失败后记录 last_mode=offline");
      t.eq(st.pending_source, "online", "反向 pending_source=online");
      t.eq(st.pending_names, "Alice", "反向 pending_names=Alice");
      t.eq(st.pending_rescue, "0", "普通反向 pending 不是补救");
      t.check(Number(st.pending_since) > 0, "反向 pending 记录 pending_since");
      t.eq(rt(f(`world/players/data/${A_OFF}.dat`)), "ONLINE-SOURCE-OLD", "世界分类先复制到离线目标");
      t.check(!ex(f(`plugins/Essentials/userdata/${A_OFF}.yml`)), "Essentials 分类失败未写入离线目标");
      // 切换后离线玩家又玩了，离线目标比 pending_since 和正版源都新
      w(f(`world/players/data/${A_OFF}.dat`), "OFFLINE-PLAYER-NEWER");
      setMtimeMs(f(`world/players/data/${A_OFF}.dat`), Number(st.pending_since) + 60000);
      rr = await runSync(t, root, src, ["--prev", "offline", "--mode", "offline", "--no-mojang"]);
      t.check(/pending 重试保留离线侧：Alice/.test(rr.out), "正版→离线 pending 重试也检查离线目标更新时间");
      t.check(/该方向不支持 --force-rescue/.test(rr.out), "正版→离线跳过时提示准确的处理方式，不误指 --force-rescue");
      t.check(!/pending 重试保留正版侧：Alice/.test(rr.out), "保留的是离线目标侧");
      t.eq(rt(f(`world/players/data/${A_OFF}.dat`)), "OFFLINE-PLAYER-NEWER", "较新的离线目标不被旧正版 pending 覆盖");
      t.check(!ex(f(`plugins/Essentials/userdata/${A_OFF}.yml`)), "保留离线目标后不补写旧正版 Essentials");
      t.eq(rt(f(`world/players/data/${A_ON}.dat`)), "ONLINE-SOURCE-OLD", "正版源数据保留不变");
      st = stateOf(root);
      t.eq(st.last_mode, "offline", "保留后 last_mode 仍为 offline");
      t.eq(st.pending_names, "", "保留离线目标后清空 pending_names");
      t.eq(st.pending_source, "", "保留后清空 pending_source");
      t.eq(st.pending_since, "0", "保留后 pending_since 归零");

      // 正版→离线 pending 目标没有更新时仍正常重试完成
      const base2 = path.join(t.ctx.work, "uuid-sync-pending-online-offline-retry");
      fs.rmSync(base2, { recursive: true, force: true });
      const root2 = path.join(base2, "root");
      const src2 = path.join(base2, "src");
      const f2 = (rel) => path.join(root2, rel);
      w(f2("server.properties"), "online-mode=false\nlevel-name=world\n");
      w(path.join(src2, "whitelist.txt"), "Bob\n");
      w(f2("usercache.json"), json([{ name: "Bob", uuid: B_ON }]));
      w(f2(".deploy/uuid-sync.state"), "last_mode=offline\npending_source=online\npending_names=Bob\npending_rescue=0\npending_since=0\n");
      w(f2(`world/players/data/${B_ON}.dat`), "BOB-ON-NEW");
      setMtime(f2(`world/players/data/${B_ON}.dat`), "2026-12-05T00:00:00Z");
      w(f2(`world/players/data/${B_OFF}.dat`), "BOB-OFF-OLD");
      setMtime(f2(`world/players/data/${B_OFF}.dat`), "2026-12-01T00:00:00Z");
      w(f2(`plugins/Essentials/userdata/${B_ON}.yml`), "last-account-name: Bob\nmoney: '20.0'\n");
      setMtime(f2(`plugins/Essentials/userdata/${B_ON}.yml`), "2026-12-05T00:00:00Z");
      w(f2(`plugins/Essentials/userdata/${B_OFF}.yml`), "last-account-name: Bob\nmoney: '2.0'\n");
      setMtime(f2(`plugins/Essentials/userdata/${B_OFF}.yml`), "2026-12-01T00:00:00Z");
      rr = await runSync(t, root2, src2, ["--prev", "offline", "--mode", "offline", "--no-mojang"]);
      t.check(/继续上次未完成的同步（正版 → 离线）：Bob/.test(rr.out), "正版→离线 pending 目标未更新时正常重试");
      t.eq(rt(f2(`world/players/data/${B_OFF}.dat`)), "BOB-ON-NEW", "反向 pending 重试同步世界数据");
      t.eq(rt(f2(`plugins/Essentials/userdata/${B_OFF}.yml`)), "last-account-name: Bob\nmoney: '20.0'\n", "反向 pending 重试同步 Essentials");
      st = stateOf(root2);
      t.eq(st.pending_names, "", "反向 pending 重试成功后清空 pending");
      t.eq(st.pending_source, "", "反向 pending 重试成功后清空 pending_source");
    }

    t.step("反向切换时新失败 pending 与旧保护名单按方向分开，不混在同一个 pending_source");
    {
      const base = path.join(t.ctx.work, "uuid-sync-reverse-new-failure");
      fs.rmSync(base, { recursive: true, force: true });
      const root = path.join(base, "root");
      const src = path.join(base, "src");
      const f = (rel) => path.join(root, rel);
      w(f("server.properties"), "online-mode=false\nlevel-name=world\n");
      w(path.join(src, "whitelist.txt"), "Alice\nBob\n");
      w(f("usercache.json"), json([{ name: "Alice", uuid: A_ON }, { name: "Bob", uuid: B_ON }]));
      w(f(".deploy/uuid-sync.state"), "last_mode=online\npending_source=offline\npending_names=Alice\npending_rescue=0\n");
      w(f(`world/players/data/${A_OFF}.dat`), "ALICE-OFF-FULL");
      w(f(`world/players/data/${A_ON}.dat`), "ALICE-ON-PARTIAL");
      w(f(`world/players/data/${B_ON}.dat`), "BOB-ON-NEW-WORLD");
      w(f(`world/players/data/${B_OFF}.dat`), "BOB-OFF-OLD");
      w(f(`plugins/Essentials/userdata/${B_ON}.yml`), "last-account-name: Bob\nmoney: '200.0'\n");
      w(f(`plugins/Essentials/userdata/${B_OFF}.yml`), "last-account-name: Bob\nmoney: '2.0'\n");
      const essDir = f("plugins/Essentials/userdata");
      fs.chmodSync(essDir, 0o555);
      let rr;
      try {
        rr = await runSync(t, root, src, ["--prev", "online", "--mode", "offline", "--no-mojang"]);
      } finally {
        fs.chmodSync(essDir, 0o755);
      }
      t.check(/Essentials 玩家数据失败/.test(rr.out), "反向保护 Alice 时 Bob 的 Essentials 迁移失败");
      t.eq(rt(f(`world/players/data/${A_OFF}.dat`)), "ALICE-OFF-FULL", "Alice 离线待同步数据仍被保护");
      t.eq(rt(f(`world/players/data/${B_OFF}.dat`)), "BOB-ON-NEW-WORLD", "Bob 世界数据已切换到离线");
      t.eq(rt(f(`plugins/Essentials/userdata/${B_OFF}.yml`)), "last-account-name: Bob\nmoney: '2.0'\n", "Bob Essentials 迁移失败仍是旧值");
      let st = stateOf(root);
      t.eq(st.last_mode, "offline", "反向切换含新失败后 last_mode=offline");
      t.eq(st.pending_source, "online", "新失败 Bob 的来源是 online");
      t.eq(st.pending_names, "Bob", "主 pending 只包含同一方向的新失败 Bob");
      t.eq(st.pending_alt_source, "offline", "旧保护名单 Alice 保存在另一个方向字段");
      t.eq(st.pending_alt_names, "Alice", "旧保护名单 Alice 不与 Bob 混在一起");
      // 同模式离线启动：应重试 active 的 Bob（online→offline），同时保留 waiting 的 Alice
      rr = await runSync(t, root, src, ["--prev", "offline", "--mode", "offline", "--no-mojang"]);
      t.check(/继续上次未完成的同步（正版 → 离线）：Bob/.test(rr.out), "离线同模式启动只重试 Bob 的 online→offline pending");
      t.check(!/继续上次未完成的同步（正版 → 离线）：Bob、Alice/.test(rr.out), "不会把 Alice 混进反向 pending 重试");
      t.check(/另有 1 个待重试\/待补救名字来源是当前模式（离线），保留/.test(rr.out), "保留同侧的 Alice 等待下次切回正版");
      t.eq(rt(f(`plugins/Essentials/userdata/${B_OFF}.yml`)), "last-account-name: Bob\nmoney: '200.0'\n", "Bob 恢复权限后补齐 Essentials");
      t.eq(rt(f(`world/players/data/${A_OFF}.dat`)), "ALICE-OFF-FULL", "重试 Bob 时 Alice 离线数据仍不被覆盖");
      st = stateOf(root);
      t.eq(st.last_mode, "offline", "Bob 重试完成后 last_mode=offline");
      t.eq(st.pending_source, "offline", "只剩 Alice 时 pending_source=offline");
      t.eq(st.pending_names, "Alice", "Bob 成功后只剩等待的 Alice");
      t.eq(st.pending_alt_names || "", "", "Bob 成功后清空 alt pending");
      t.eq(st.pending_alt_source || "", "", "Bob 成功后清空 alt source");

      // 反向失败后直接切回正版：保护正版侧 Bob 的新数据，同时 Alice 按离线→正版切换
      const base2 = path.join(t.ctx.work, "uuid-sync-reverse-new-failure-switchback");
      fs.rmSync(base2, { recursive: true, force: true });
      const root2 = path.join(base2, "root");
      const src2 = path.join(base2, "src");
      const f2 = (rel) => path.join(root2, rel);
      w(f2("server.properties"), "online-mode=false\nlevel-name=world\n");
      w(path.join(src2, "whitelist.txt"), "Alice\nBob\n");
      w(f2("usercache.json"), json([{ name: "Alice", uuid: A_ON }, { name: "Bob", uuid: B_ON }]));
      w(f2(".deploy/uuid-sync.state"), "last_mode=online\npending_source=offline\npending_names=Alice\npending_rescue=0\n");
      w(f2(`world/players/data/${A_OFF}.dat`), "ALICE-OFF-FULL");
      setMtime(f2(`world/players/data/${A_OFF}.dat`), "2026-12-05T00:00:00Z");
      w(f2(`world/players/data/${A_ON}.dat`), "ALICE-ON-PARTIAL");
      setMtime(f2(`world/players/data/${A_ON}.dat`), "2026-12-01T00:00:00Z");
      w(f2(`plugins/Essentials/userdata/${B_ON}.yml`), "last-account-name: Bob\nmoney: '200.0'\n");
      setMtime(f2(`plugins/Essentials/userdata/${B_ON}.yml`), "2026-12-01T00:00:00Z");
      w(f2(`plugins/Essentials/userdata/${B_OFF}.yml`), "last-account-name: Bob\nmoney: '2.0'\n");
      setMtime(f2(`plugins/Essentials/userdata/${B_OFF}.yml`), "2026-12-01T00:00:00Z");
      const essDir2 = f2("plugins/Essentials/userdata");
      fs.chmodSync(essDir2, 0o555);
      try {
        await runSync(t, root2, src2, ["--prev", "online", "--mode", "offline", "--no-mojang"]);
      } finally {
        fs.chmodSync(essDir2, 0o755);
      }
      // 切回正版前，正版侧 Bob 又有新数据
      w(f2(`plugins/Essentials/userdata/${B_ON}.yml`), "last-account-name: Bob\nmoney: 'NEW-ONLINE'\n");
      rr = await runSync(t, root2, src2, ["--prev", "offline", "--mode", "online", "--no-mojang"]);
      t.check(/不覆盖待同步侧数据：Bob/.test(rr.out), "切回正版时保护 Bob 的正版待同步侧");
      t.eq(rt(f2(`plugins/Essentials/userdata/${B_ON}.yml`)), "last-account-name: Bob\nmoney: 'NEW-ONLINE'\n", "Bob 较新的正版 Essentials 不被半截离线数据覆盖");
      t.eq(rt(f2(`world/players/data/${A_ON}.dat`)), "ALICE-OFF-FULL", "Alice 在离线→正版完整切换中正常同步");
      st = stateOf(root2);
      t.eq(st.pending_source, "online", "切回正版后等待的 Bob 仍记在 online 方向");
      t.eq(st.pending_names, "Bob", "状态只保留 Bob 的待同步记录");
      t.eq(st.pending_alt_names || "", "", "Alice 已在完整切换中解决，不残留旧方向名单");
      // 再切回离线：完整切换用正版 NEW-ONLINE 补齐离线 Bob
      rr = await runSync(t, root2, src2, ["--prev", "online", "--mode", "offline", "--no-mojang"]);
      t.eq(rt(f2(`plugins/Essentials/userdata/${B_OFF}.yml`)), "last-account-name: Bob\nmoney: 'NEW-ONLINE'\n", "再次切回离线时把正版新数据同步到离线，避免半截数据");
      st = stateOf(root2);
      t.eq(st.pending_names || "", "", "完整切换解决 Bob 后清空 pending");
      t.eq(st.pending_alt_names || "", "", "完整切换解决 Bob 后清空 alt pending");
    }

    t.step("普通 pending 重试中途被中断：复制前先记继续名单，重跑直接续完不被自己写新的目标误判");
    {
      const base = path.join(t.ctx.work, "uuid-sync-pending-mid-interrupt");
      fs.rmSync(base, { recursive: true, force: true });
      const root = path.join(base, "root");
      const src = path.join(base, "src");
      const f = (rel) => path.join(root, rel);
      w(f("server.properties"), "online-mode=false\nlevel-name=world\n");
      w(path.join(src, "whitelist.txt"), "Alice\n");
      w(f(`world/players/data/${A_OFF}.dat`), "PENDING-OFF-WORLD");
      w(f(`plugins/Essentials/userdata/${A_OFF}.yml`), "last-account-name: Alice\nmoney: '66.0'\n");
      let rr = await runSync(t, root, src, ["--prev", "offline", "--mode", "online", "--no-mojang"]);
      let st = stateOf(root);
      t.eq(st.pending_source, "offline", "先生成普通待重试 pending");
      t.eq(st.pending_names, "Alice", "缺映射生成 pending Alice");
      const originalSince = st.pending_since;
      t.check(Number(originalSince) > 0, "生成普通 pending_since");
      w(f("usercache.json"), json([{ name: "Alice", uuid: A_ON }]));
      // 重试时在复制完世界数据、还没同步 Essentials/写最终状态时中断
      rr = await runSync(t, root, src, ["--prev", "online", "--mode", "online", "--no-mojang"], [], { UUID_SYNC_TEST_ABORT: "mid-migrate" });
      t.check(/测试钩子：在迁移中途中止/.test(rr.out), "普通 pending 重试在迁移中途中止");
      t.check(/同步过程出错/.test(rr.out), "中断模拟不写最终状态（主流程捕获）");
      t.eq(rt(f(`world/players/data/${A_ON}.dat`)), "PENDING-OFF-WORLD", "中断前世界数据已复制到目标");
      t.check(!ex(f(`plugins/Essentials/userdata/${A_ON}.yml`)), "中断时 Essentials 尚未复制");
      st = stateOf(root);
      t.eq(st.last_mode, "online", "中断后 last_mode 保持 online");
      t.eq(st.pending_source, "offline", "中断后 pending_source 保持 offline");
      t.eq(st.pending_names, "Alice", "中断后 pending_names 仍包含 Alice");
      t.eq(st.pending_continue_names, "Alice", "复制前持久化的继续名单包含 Alice");
      t.eq(st.pending_since, originalSince, "预写入保留原 pending_since，不重置为当前时间");
      // 目标文件现在比 pending_since 更新（自己刚写入的），继续名单必须让重试直接续完
      setMtime(f(`world/players/data/${A_ON}.dat`), "2030-01-01T00:00:00Z");
      rr = await runSync(t, root, src, ["--prev", "online", "--mode", "online", "--no-mojang"]);
      t.check(/已确认继续的 1 个名字不再比较时间/.test(rr.out), "重跑识别继续名单跳过目标时间比较");
      t.check(!/pending 重试保留正版侧：Alice/.test(rr.out), "不会把刚复制的目标文件误判为玩家后来更新");
      t.eq(rt(f(`plugins/Essentials/userdata/${A_ON}.yml`)), "last-account-name: Alice\nmoney: '66.0'\n", "重跑补齐未完成的 Essentials 分类");
      t.eq(rt(f(`world/players/data/${A_ON}.dat`)), "PENDING-OFF-WORLD", "重跑不破坏已复制世界数据");
      st = stateOf(root);
      t.eq(st.pending_names, "", "续完后清空 pending_names");
      t.eq(st.pending_continue_names || "", "", "续完后清空继续名单");
      t.eq(st.pending_source, "", "续完后清空 pending_source");
      t.eq(st.pending_since, "0", "续完后 pending_since 归零");
    }

    t.step("首次补救同时有成功 pair 与缺映射 pending：预写入保留 pending_rescue，中断重试保留较新正版侧");
    {
      const base = path.join(t.ctx.work, "uuid-sync-first-rescue-pending");
      fs.rmSync(base, { recursive: true, force: true });
      const root = path.join(base, "root");
      const src = path.join(base, "src");
      const f = (rel) => path.join(root, rel);
      w(f("server.properties"), "online-mode=true\nlevel-name=world\n");
      w(path.join(src, "whitelist.txt"), "Alice\nBob\n");
      w(f("usercache.json"), json([{ name: "Bob", uuid: B_ON }]));
      w(f(`world/players/data/${B_OFF}.dat`), "BOB-OFF-NEW(12-06)");
      setMtime(f(`world/players/data/${B_OFF}.dat`), "2026-12-06T00:00:00Z");
      w(f(`world/players/data/${B_ON}.dat`), "BOB-ON-OLD(12-01)");
      setMtime(f(`world/players/data/${B_ON}.dat`), "2026-12-01T00:00:00Z");
      w(f(`world/players/data/${A_OFF}.dat`), "ALICE-OFF-OLD(11-01)");
      setMtime(f(`world/players/data/${A_OFF}.dat`), "2026-11-01T00:00:00Z");
      w(f(`plugins/Essentials/userdata/${A_OFF}.yml`), "last-account-name: Alice\nmoney: 'OLD-OFF-11-01'\n");
      setMtime(f(`plugins/Essentials/userdata/${A_OFF}.yml`), "2026-11-01T00:00:00Z");
      w(f(`world/players/data/${A_ON}.dat`), "ALICE-ON-NEW(12-05)");
      setMtime(f(`world/players/data/${A_ON}.dat`), "2026-12-05T00:00:00Z");
      w(f(`plugins/Essentials/userdata/${A_ON}.yml`), "money: 'NEW-ON-12-05'\n");
      setMtime(f(`plugins/Essentials/userdata/${A_ON}.yml`), "2026-12-05T00:00:00Z");

      let rr = await runSync(t, root, src, ["--prev", "online", "--mode", "online", "--no-mojang"], [], { UUID_SYNC_TEST_ABORT: "before-migrate" });
      t.check(/测试钩子：在迁移前中止/.test(rr.out), "首次补救 + 缺映射 pending 在迁移前中止");
      let st = stateOf(root);
      t.eq(st.last_mode, "online", "首次补救中断后 last_mode=online");
      t.eq(st.pending_source, "offline", "首次补救中断后 pending_source=offline");
      t.eq(st.pending_names, "Alice", "缺映射的 Alice 进入 pending_names");
      t.eq(st.pending_rescue, "1", "首次补救预写入保留 pending_rescue=1");
      t.eq(st.rescue_names, "Bob", "成功 pair 的 Bob 已写入 rescue_names");
      t.check(Number(st.pending_since) > 0, "预写入记录 pending_since");
      t.eq(rt(f(`world/players/data/${B_ON}.dat`)), "BOB-ON-OLD(12-01)", "中断时 Bob 尚未复制");
      t.eq(rt(f(`world/players/data/${A_ON}.dat`)), "ALICE-ON-NEW(12-05)", "中断时 Alice 正版目标未被覆盖");

      w(f("usercache.json"), json([{ name: "Alice", uuid: A_ON }, { name: "Bob", uuid: B_ON }]));
      rr = await runSync(t, root, src, ["--prev", "online", "--mode", "online", "--no-mojang"]);
      t.check(/首次补救保留正版侧：Alice/.test(rr.out), "同模式重试按首次补救时间比较保留较新的正版 Alice");
      t.eq(rt(f(`world/players/data/${A_ON}.dat`)), "ALICE-ON-NEW(12-05)", "Alice 较新的正版世界数据不被旧离线 pending 覆盖");
      t.eq(rt(f(`plugins/Essentials/userdata/${A_ON}.yml`)), "money: 'NEW-ON-12-05'\n", "Alice 较新的正版 Essentials 不被覆盖");
      t.eq(rt(f(`world/players/data/${B_ON}.dat`)), "BOB-OFF-NEW(12-06)", "Bob 按已决定补救继续同步到正版");
      st = stateOf(root);
      t.eq(st.pending_names || "", "", "重试后清空 pending_names");
      t.eq(st.pending_rescue, "0", "重试后清除 pending_rescue");
      t.eq(st.rescue_names || "", "", "重试后清空 rescue_names");
    }

    t.step("目标侧后来游玩 → 反向切换保护 → 再切回正版：完整切换保留较新正版数据，不覆盖旧离线 pending");
    {
      const base = path.join(t.ctx.work, "uuid-sync-fullswitch-source-pending");
      fs.rmSync(base, { recursive: true, force: true });
      const root = path.join(base, "root");
      const src = path.join(base, "src");
      const f = (rel) => path.join(root, rel);
      w(f("server.properties"), "online-mode=true\nlevel-name=world\n");
      w(path.join(src, "whitelist.txt"), "Alice\n");
      w(f("usercache.json"), json([{ name: "Alice", uuid: A_ON }]));
      w(f(`world/players/data/${A_OFF}.dat`), "OFF-WORLD(12-01)");
      setMtime(f(`world/players/data/${A_OFF}.dat`), "2026-12-01T00:00:00Z");
      w(f(`plugins/Essentials/userdata/${A_OFF}.yml`), "last-account-name: Alice\nmoney: 'OFF-OLD-11-01'\n");
      setMtime(f(`plugins/Essentials/userdata/${A_OFF}.yml`), "2026-11-01T00:00:00Z");
      w(f(`world/players/data/${A_ON}.dat`), "ON-WORLD-OLD");
      setMtime(f(`world/players/data/${A_ON}.dat`), "2026-11-01T00:00:00Z");
      w(f(`plugins/Essentials/userdata/${A_ON}.yml`), "last-account-name: Alice\nmoney: 'ON-OLD'\n");
      setMtime(f(`plugins/Essentials/userdata/${A_ON}.yml`), "2026-11-01T00:00:00Z");

      const essDir = f("plugins/Essentials/userdata");
      fs.chmodSync(essDir, 0o555);
      try {
        await runSync(t, root, src, ["--prev", "offline", "--mode", "online", "--no-mojang"]);
      } finally {
        fs.chmodSync(essDir, 0o755);
      }
      let st = stateOf(root);
      t.eq(st.last_mode, "online", "四步①完整切换失败后 last_mode=online");
      t.eq(st.pending_source, "offline", "四步①生成 pending_source=offline");
      t.eq(st.pending_names, "Alice", "四步①Essentials 失败留下 pending Alice");
      t.check(/alice:/.test(st.pending_target_stamps || ""), "四步①记录目标侧基线快照");
      t.eq(rt(f(`world/players/data/${A_ON}.dat`)), "OFF-WORLD(12-01)", "四步①世界数据已复制到目标");
      t.eq(rt(f(`plugins/Essentials/userdata/${A_ON}.yml`)), "last-account-name: Alice\nmoney: 'ON-OLD'\n", "四步①Essentials 失败仍为旧值");

      // ② 正版期 Alice 游玩（故意把 mtime 设为比 pending_since 旧，验证基线快照也能识别目标已变化）
      w(f(`world/players/data/${A_ON}.dat`), "ON-WORLD-NEW(12-10)");
      setMtime(f(`world/players/data/${A_ON}.dat`), "2026-12-10T00:00:00Z");
      w(f(`plugins/Essentials/userdata/${A_ON}.yml`), "last-account-name: Alice\nmoney: 'NEW-ON-PLAY(12-10)'\n");
      setMtime(f(`plugins/Essentials/userdata/${A_ON}.yml`), "2026-12-10T00:00:00Z");

      // ③ 切回离线：反向保护 Alice，离线旧数据不覆盖、名单保留
      let rr = await runSync(t, root, src, ["--prev", "online", "--mode", "offline", "--no-mojang"]);
      t.check(/不覆盖待同步侧数据：Alice/.test(rr.out), "四步③反向切换保护离线待同步 Alice");
      t.eq(rt(f(`world/players/data/${A_OFF}.dat`)), "OFF-WORLD(12-01)", "四步③离线数据保持原样");
      t.eq(rt(f(`world/players/data/${A_ON}.dat`)), "ON-WORLD-NEW(12-10)", "四步③正版游玩数据保持原样");
      st = stateOf(root);
      t.eq(st.last_mode, "offline", "四步③反向切换完成 last_mode=offline");
      t.eq(st.pending_source, "offline", "四步③pending 来源仍为 offline");
      t.eq(st.pending_names, "Alice", "四步③pending 名单保留 Alice");

      // ④ 再切回正版：不能无条件忽略同源 pending，必须保留已更新的正版目标
      rr = await runSync(t, root, src, ["--prev", "offline", "--mode", "online", "--no-mojang"]);
      t.check(/完整切换保留正版侧：Alice/.test(rr.out), "四步④完整切换检查目标侧并日志说明保留 Alice");
      t.check(!/忽略上次未完成/.test(rr.out), "四步④不再静默忽略同源 pending");
      t.eq(rt(f(`world/players/data/${A_ON}.dat`)), "ON-WORLD-NEW(12-10)", "四步④较新的正版世界数据不被旧离线 pending 覆盖");
      t.eq(rt(f(`plugins/Essentials/userdata/${A_ON}.yml`)), "last-account-name: Alice\nmoney: 'NEW-ON-PLAY(12-10)'\n", "四步④较新的正版 Essentials 不被旧离线 pending 覆盖");
      t.eq(rt(f(`world/players/data/${A_OFF}.dat`)), "OFF-WORLD(12-01)", "四步④离线源保持原样");
      t.eq(rt(f(`plugins/Essentials/userdata/${A_OFF}.yml`)), "last-account-name: Alice\nmoney: 'OFF-OLD-11-01'\n", "四步④离线 Essentials 源保持原样");
      st = stateOf(root);
      t.eq(st.last_mode, "online", "四步④完整切换完成 last_mode=online");
      t.eq(st.pending_names || "", "", "四步④保留目标后清空 pending");
      t.eq(st.pending_target_stamps || "", "", "四步④清空 pending 后清空目标快照");
    }

    t.step("缺映射 pending 后正版期游玩 → 反向保护 → 再切回正版：无基线时按 pending_since/源侧时间保留目标");
    {
      const base = path.join(t.ctx.work, "uuid-sync-fullswitch-source-pending-nomap");
      fs.rmSync(base, { recursive: true, force: true });
      const root = path.join(base, "root");
      const src = path.join(base, "src");
      const f = (rel) => path.join(root, rel);
      w(f("server.properties"), "online-mode=true\nlevel-name=world\n");
      w(path.join(src, "whitelist.txt"), "Alice\n");
      w(f(`world/players/data/${A_OFF}.dat`), "NOMAP-OFF-OLD(12-01)");
      setMtime(f(`world/players/data/${A_OFF}.dat`), "2026-12-01T00:00:00Z");
      w(f(`plugins/Essentials/userdata/${A_OFF}.yml`), "last-account-name: Alice\nmoney: 'OFF-OLD'\n");
      setMtime(f(`plugins/Essentials/userdata/${A_OFF}.yml`), "2026-12-01T00:00:00Z");
      let rr = await runSync(t, root, src, ["--prev", "offline", "--mode", "online", "--no-mojang"]);
      let st = stateOf(root);
      t.eq(st.pending_names, "Alice", "缺映射生成待重试 pending Alice");
      t.eq(st.pending_target_stamps || "", "", "缺映射时没有目标基线快照");
      t.check(Number(st.pending_since) > 0, "记录 pending_since");
      // 正版期补上映射并游玩
      w(f("usercache.json"), json([{ name: "Alice", uuid: A_ON }]));
      w(f(`world/players/data/${A_ON}.dat`), "NOMAP-ON-NEW(12-10)");
      setMtime(f(`world/players/data/${A_ON}.dat`), "2026-12-10T00:00:00Z");
      w(f(`plugins/Essentials/userdata/${A_ON}.yml`), "last-account-name: Alice\nmoney: 'ON-NEW'\n");
      setMtime(f(`plugins/Essentials/userdata/${A_ON}.yml`), "2026-12-10T00:00:00Z");
      rr = await runSync(t, root, src, ["--prev", "online", "--mode", "offline", "--no-mojang"]);
      t.check(/不覆盖待同步侧数据：Alice/.test(rr.out), "缺映射 pending 反向切换保护离线侧");
      t.eq(rt(f(`world/players/data/${A_OFF}.dat`)), "NOMAP-OFF-OLD(12-01)", "离线源不被覆盖");
      t.eq(rt(f(`world/players/data/${A_ON}.dat`)), "NOMAP-ON-NEW(12-10)", "正版游玩数据保持");
      rr = await runSync(t, root, src, ["--prev", "offline", "--mode", "online", "--no-mojang"]);
      t.check(/完整切换保留正版侧：Alice/.test(rr.out), "再切回正版按时间保留较新目标");
      t.eq(rt(f(`world/players/data/${A_ON}.dat`)), "NOMAP-ON-NEW(12-10)", "较新正版世界数据不被旧离线 pending 覆盖");
      t.eq(rt(f(`plugins/Essentials/userdata/${A_ON}.yml`)), "last-account-name: Alice\nmoney: 'ON-NEW'\n", "较新正版 Essentials 不被覆盖");
      st = stateOf(root);
      t.eq(st.last_mode, "online", "完整切换后 last_mode=online");
      t.eq(st.pending_names || "", "", "保留目标后清空 pending_names");
    }

    t.step("rescue_names 重试时目标无需同步：日志明确并移出名单，不永久残留");
    {
      const base = path.join(t.ctx.work, "uuid-sync-rescue-stale");
      fs.rmSync(base, { recursive: true, force: true });
      const root = path.join(base, "root");
      const src = path.join(base, "src");
      const f = (rel) => path.join(root, rel);
      w(f("server.properties"), "online-mode=true\nlevel-name=world\n");
      w(path.join(src, "whitelist.txt"), "Alice\n");
      w(f("usercache.json"), json([{ name: "Alice", uuid: A_ON }]));
      w(f(`world/players/data/${A_ON}.dat`), "ONLINE-ONLY");
      w(f(".deploy/uuid-sync.state"), "last_mode=online\npending_source=offline\npending_names=\npending_rescue=0\nrescue_names=Alice\n");
      const rr = await runSync(t, root, src, ["--prev", "online", "--mode", "online", "--no-mojang"]);
      t.check(/补救名单中的 Alice 本次无需同步或无法确定/.test(rr.out), "rescue 无需同步时日志明确说明");
      t.eq(rt(f(`world/players/data/${A_ON}.dat`)), "ONLINE-ONLY", "保留正版数据");
      const st = stateOf(root);
      t.eq(st.rescue_names, "", "rescue_names 移出无需同步的 Alice，不再永久残留");
      t.eq(st.pending_names, "", "pending_names 为空");
    }

    t.step("首次补救先写 rescue_names：部分分类失败或中途中断后重试不再比较时间");
    {
      const base = path.join(t.ctx.work, "uuid-sync-rescue-partial");
      fs.rmSync(base, { recursive: true, force: true });
      const root = path.join(base, "root");
      const src = path.join(base, "src");
      const f = (rel) => path.join(root, rel);
      w(f("server.properties"), "online-mode=true\nlevel-name=world\n");
      w(path.join(src, "whitelist.txt"), "Alice\n");
      w(f("usercache.json"), json([{ name: "Alice", uuid: A_ON }]));
      w(f(`world/players/data/${A_OFF}.dat`), "PARTIAL-OFF-DAT");
      setMtime(f(`world/players/data/${A_OFF}.dat`), "2026-12-01T00:00:00Z");
      w(f(`plugins/Essentials/userdata/${A_OFF}.yml`), "last-account-name: Alice\nmoney: '77.0'\n");
      setMtime(f(`plugins/Essentials/userdata/${A_OFF}.yml`), "2026-12-01T00:00:00Z");
      const essDir = f("plugins/Essentials/userdata");
      fs.chmodSync(essDir, 0o555);
      let rr;
      try {
        rr = await runSync(t, root, src, ["--prev", "online", "--mode", "online", "--no-mojang"]);
      } finally {
        fs.chmodSync(essDir, 0o755);
      }
      t.check(/Essentials 玩家数据失败/.test(rr.out), "模拟 Essentials 目录只读导致该分类失败");
      let st = stateOf(root);
      t.eq(st.last_mode, "online", "补救部分失败后 last_mode 仍为 online");
      t.eq(st.rescue_names, "Alice", "部分失败后 rescue_names 保留 Alice");
      t.eq(st.pending_names || "", "", "Alice 由 rescue_names 记录，不重复进 pending_names");
      t.eq(rt(f(`world/players/data/${A_ON}.dat`)), "PARTIAL-OFF-DAT", "世界 .dat 分类先成功");
      t.check(!ex(f(`plugins/Essentials/userdata/${A_ON}.yml`)), "Essentials 分类失败未写入");
      // 目标 .dat 刚写入导致 mtime 变新；重试仍应按 rescue_names 直接续完，不比较时间
      setMtime(f(`world/players/data/${A_ON}.dat`), "2026-12-06T00:00:00Z");
      rr = await runSync(t, root, src, ["--prev", "online", "--mode", "online", "--no-mojang"]);
      t.check(/已决定补救的 1 个名字不再比较时间/.test(rr.out), "重试识别 rescue_names 并跳过时间比较");
      t.check(!/首次补救保留正版侧：Alice/.test(rr.out), "rescue_names 重试不再走时间保留分支");
      t.eq(rt(f(`plugins/Essentials/userdata/${A_ON}.yml`)), "last-account-name: Alice\nmoney: '77.0'\n", "恢复权限后重试补齐 Essentials 剩余分类");
      st = stateOf(root);
      t.eq(st.rescue_names || "", "", "全部成功后清空 rescue_names");
      t.eq(st.pending_names || "", "", "全部成功后清空 pending_names");

      const base2 = path.join(t.ctx.work, "uuid-sync-rescue-interrupt");
      fs.rmSync(base2, { recursive: true, force: true });
      const root2 = path.join(base2, "root");
      const f2 = (rel) => path.join(root2, rel);
      w(f2("server.properties"), "online-mode=true\nlevel-name=world\n");
      w(path.join(src, "whitelist.txt"), "Alice\n");
      w(f2("usercache.json"), json([{ name: "Alice", uuid: A_ON }]));
      w(f2(`world/players/data/${A_OFF}.dat`), "RESCUE-INTERRUPT-OFF");
      setMtime(f2(`world/players/data/${A_OFF}.dat`), "2026-12-06T00:00:00Z");
      w(f2(`world/players/data/${A_ON}.dat`), "RESCUE-INTERRUPT-ON-OLD");
      setMtime(f2(`world/players/data/${A_ON}.dat`), "2026-12-01T00:00:00Z");
      rr = await runSync(t, root2, src, ["--prev", "online", "--mode", "online", "--no-mojang"], [], { UUID_SYNC_TEST_ABORT: "before-migrate" });
      t.check(/测试钩子：在迁移前中止/.test(rr.out), "首次补救在复制前中止");
      st = stateOf(root2);
      t.eq(st.last_mode, "online", "补救中断后 last_mode=online，不写旧侧标记");
      t.eq(st.rescue_names, "Alice", "补救决定在任何复制前已写入 rescue_names");
      t.eq(st.pending_source, "offline", "补救中断后 pending_source=offline");
      t.eq(rt(f2(`world/players/data/${A_ON}.dat`)), "RESCUE-INTERRUPT-ON-OLD", "中断时目标文件保持原样");
      // 中断续完边界：目标内容没变（只是 mtime 变新），按检查点确认是中断续完，不误判为玩家游玩
      setMtime(f2(`world/players/data/${A_ON}.dat`), "2030-01-01T00:00:00Z");
      rr = await runSync(t, root2, src, ["--prev", "online", "--mode", "online", "--no-mojang"]);
      t.check(/已决定补救的 1 个名字不再比较时间/.test(rr.out), "内容未变时识别 rescue_names 续完并核对写入检查点");
      t.check(!/pending 重试保留正版侧：Alice/.test(rr.out), "内容未变不误判为目标已更新");
      t.eq(rt(f2(`world/players/data/${A_ON}.dat`)), "RESCUE-INTERRUPT-OFF", "中断续完覆盖未变目标");
      st = stateOf(root2);
      t.eq(st.rescue_names || "", "", "中断续完后清空 rescue_names");
      t.eq(backups(root2).length, 1, "中断续完覆盖目标时生成一个备份");

      // 玩家又玩过边界：中断后目标内容变了，即使已决定补救也必须保留较新目标
      const base3 = path.join(t.ctx.work, "uuid-sync-rescue-interrupt-played");
      fs.rmSync(base3, { recursive: true, force: true });
      const root3 = path.join(base3, "root");
      const f3 = (rel) => path.join(root3, rel);
      w(f3("server.properties"), "online-mode=true\nlevel-name=world\n");
      w(path.join(src, "whitelist.txt"), "Alice\n");
      w(f3("usercache.json"), json([{ name: "Alice", uuid: A_ON }]));
      w(f3(`world/players/data/${A_OFF}.dat`), "RESCUE-PLAYED-OFF");
      setMtime(f3(`world/players/data/${A_OFF}.dat`), "2026-12-06T00:00:00Z");
      w(f3(`world/players/data/${A_ON}.dat`), "RESCUE-PLAYED-ON-OLD");
      setMtime(f3(`world/players/data/${A_ON}.dat`), "2026-12-01T00:00:00Z");
      rr = await runSync(t, root3, src, ["--prev", "online", "--mode", "online", "--no-mojang"], [], { UUID_SYNC_TEST_ABORT: "before-migrate" });
      t.check(/测试钩子：在迁移前中止/.test(rr.out), "已决定补救中断后目标侧又游玩");
      w(f3(`world/players/data/${A_ON}.dat`), "ONLINE-NEWER-PLAYER-PLAYED");
      setMtime(f3(`world/players/data/${A_ON}.dat`), "2026-12-25T00:00:00Z");
      rr = await runSync(t, root3, src, ["--prev", "online", "--mode", "online", "--no-mojang"]);
      t.check(/pending 重试保留正版侧：Alice/.test(rr.out), "中断后目标又变化时保留较新正版侧");
      t.check(/目标侧数据在写入检查点后已有变化/.test(rr.out), "日志说明检查点变化原因");
      t.eq(rt(f3(`world/players/data/${A_ON}.dat`)), "ONLINE-NEWER-PLAYER-PLAYED", "玩家又玩过的正版目标不被旧离线补救覆盖");
      t.eq(rt(f3(`world/players/data/${A_OFF}.dat`)), "RESCUE-PLAYED-OFF", "离线源保持原样");
      st = stateOf(root3);
      t.eq(st.rescue_names || "", "", "保留较新目标后移出 rescue_names");
      t.eq(st.pending_names || "", "", "保留较新目标后无残留 pending");
      t.eq(backups(root3).length, 0, "保留目标时不产生备份");
    }

    t.step("回归 阻塞1：已确认继续的检查点重试仍保护目标侧后来变化（完整切换+继续失败→游玩→反向→切回）");
    {
      const base = path.join(t.ctx.work, "uuid-sync-r6-continue-guard");
      fs.rmSync(base, { recursive: true, force: true });
      const root = path.join(base, "root");
      const src = path.join(base, "src");
      const f = (rel) => path.join(root, rel);
      w(f("server.properties"), "online-mode=true\nlevel-name=world\n");
      w(path.join(src, "whitelist.txt"), "Alice\n");
      w(f("usercache.json"), json([{ name: "Alice", uuid: A_ON }]));
      w(f(`world/players/data/${A_OFF}.dat`), "B1-OFF-WORLD");
      setMtime(f(`world/players/data/${A_OFF}.dat`), "2026-12-01T00:00:00Z");
      w(f(`plugins/Essentials/userdata/${A_OFF}.yml`), "last-account-name: Alice\nmoney: 'B1-OFF'\n");
      setMtime(f(`plugins/Essentials/userdata/${A_OFF}.yml`), "2026-12-01T00:00:00Z");
      w(f(`world/players/data/${A_ON}.dat`), "B1-ON-OLD");
      setMtime(f(`world/players/data/${A_ON}.dat`), "2026-11-01T00:00:00Z");
      w(f(`plugins/Essentials/userdata/${A_ON}.yml`), "last-account-name: Alice\nmoney: 'B1-ON-OLD'\n");
      setMtime(f(`plugins/Essentials/userdata/${A_ON}.yml`), "2026-11-01T00:00:00Z");
      const essDir = f("plugins/Essentials/userdata");
      fs.chmodSync(essDir, 0o555);
      let rr;
      try {
        rr = await runSync(t, root, src, ["--prev", "offline", "--mode", "online", "--no-mojang"]);
        t.check(/Essentials 玩家数据失败/.test(rr.out), "阻塞1 完整切换先复制世界，Essentials 失败");
        let st = stateOf(root);
        t.check(/^Alice\|offline\|PS\|/.test(st.pending_records || ""), "失败记录按玩家名保存 pending+started 检查点");
        t.check(/[0-9a-f]{64}$/.test(st.pending_records || ""), "记录目标侧内容指纹");
        t.eq(st.pending_continue_names, "Alice", "已开始写入的普通 pending 有继续标记");
        rr = await runSync(t, root, src, ["--prev", "online", "--mode", "online", "--no-mojang"]);
        t.check(/已确认继续的 1 个名字不再比较时间/.test(rr.out), "同模式重试识别已确认继续的玩家");
        t.eq(rt(f(`world/players/data/${A_ON}.dat`)), "B1-OFF-WORLD", "继续重试后目标世界仍是自己写入的检查点内容");
      } finally {
        fs.chmodSync(essDir, 0o755);
      }
      w(f(`world/players/data/${A_ON}.dat`), "B1-ON-NEW-PLAY");
      setMtime(f(`world/players/data/${A_ON}.dat`), "2026-12-25T00:00:00Z");
      w(f(`plugins/Essentials/userdata/${A_ON}.yml`), "last-account-name: Alice\nmoney: 'B1-ON-NEW-PLAY'\n");
      setMtime(f(`plugins/Essentials/userdata/${A_ON}.yml`), "2026-12-25T00:00:00Z");
      rr = await runSync(t, root, src, ["--prev", "online", "--mode", "offline", "--no-mojang"]);
      t.check(/不覆盖待同步侧数据：Alice/.test(rr.out), "反向切换保护离线待同步 Alice");
      t.eq(rt(f(`world/players/data/${A_ON}.dat`)), "B1-ON-NEW-PLAY", "反向切换不覆盖正版新数据");
      t.eq(rt(f(`world/players/data/${A_OFF}.dat`)), "B1-OFF-WORLD", "离线源保持原样");
      rr = await runSync(t, root, src, ["--prev", "offline", "--mode", "online", "--no-mojang"]);
      t.check(/完整切换保留正版侧：Alice/.test(rr.out), "继续检查点后目标又变化，切回完整切换仍保留正版侧");
      t.eq(rt(f(`world/players/data/${A_ON}.dat`)), "B1-ON-NEW-PLAY", "较新的正版世界数据不被旧离线继续记录覆盖");
      t.eq(rt(f(`plugins/Essentials/userdata/${A_ON}.yml`)), "last-account-name: Alice\nmoney: 'B1-ON-NEW-PLAY'\n", "较新的正版 Essentials 不被覆盖");
      const st = stateOf(root);
      t.eq(st.pending_names || "", "", "保留目标后清空 pending_names");
      t.eq(st.pending_source || "", "", "保留目标后清空 pending_source");

      // before-migrate 检查点后目标又变化：同模式重试不能把检查点当无条件继续
      const base2 = path.join(t.ctx.work, "uuid-sync-r6-before-migrate-guard");
      fs.rmSync(base2, { recursive: true, force: true });
      const root2 = path.join(base2, "root");
      const src2 = path.join(base2, "src");
      const f2 = (rel) => path.join(root2, rel);
      w(f2("server.properties"), "online-mode=true\nlevel-name=world\n");
      w(path.join(src2, "whitelist.txt"), "Alice\n");
      w(f2(`world/players/data/${A_OFF}.dat`), "B1B-OFF-WORLD");
      setMtime(f2(`world/players/data/${A_OFF}.dat`), "2026-12-01T00:00:00Z");
      await runSync(t, root2, src2, ["--prev", "offline", "--mode", "online", "--no-mojang"]);
      let st2 = stateOf(root2);
      t.eq(st2.pending_names, "Alice", "缺映射生成待重试 Alice");
      w(f2("usercache.json"), json([{ name: "Alice", uuid: A_ON }]));
      w(f2(`world/players/data/${A_ON}.dat`), "B1B-ON-OLD");
      setMtime(f2(`world/players/data/${A_ON}.dat`), "2026-12-02T00:00:00Z");
      let rr2 = await runSync(t, root2, src2, ["--prev", "online", "--mode", "online", "--no-mojang"], [], { UUID_SYNC_TEST_ABORT: "before-migrate" });
      t.check(/测试钩子：在迁移前中止/.test(rr2.out), "重试在迁移前中止并写入检查点");
      st2 = stateOf(root2);
      t.check(/^Alice\|offline\|PS\|/.test(st2.pending_records || "") && /[0-9a-f]{64}$/.test(st2.pending_records || ""), "预写入保存 started 与目标内容指纹");
      w(f2(`world/players/data/${A_ON}.dat`), "B1B-ON-PLAYER-NEW");
      setMtime(f2(`world/players/data/${A_ON}.dat`), "2026-12-25T00:00:00Z");
      rr2 = await runSync(t, root2, src2, ["--prev", "online", "--mode", "online", "--no-mojang"]);
      t.check(/pending 重试保留正版侧：Alice/.test(rr2.out), "检查点后目标变化同模式重试保留正版侧");
      t.check(/目标侧数据在写入检查点后已有变化/.test(rr2.out), "日志说明按检查点识别到目标变化");
      t.eq(rt(f2(`world/players/data/${A_ON}.dat`)), "B1B-ON-PLAYER-NEW", "玩家后来更新的正版目标不被覆盖");
      st2 = stateOf(root2);
      t.eq(st2.pending_names || "", "", "保留目标后移出待重试名单");
    }

    t.step("回归 阻塞2：补救与普通待重试按玩家名分开记录，不被完整切换/重试误判丢失");
    {
      const base = path.join(t.ctx.work, "uuid-sync-r6-per-name-rescue");
      fs.rmSync(base, { recursive: true, force: true });
      const root = path.join(base, "root");
      const src = path.join(base, "src");
      const f = (rel) => path.join(root, rel);
      w(f("server.properties"), "online-mode=true\nlevel-name=world\n");
      w(path.join(src, "whitelist.txt"), "Alice\nBob\n");
      w(f("usercache.json"), json([{ name: "Bob", uuid: B_ON }]));
      w(f(`world/players/data/${A_OFF}.dat`), "B2-ALICE-OFF");
      setMtime(f(`world/players/data/${A_OFF}.dat`), "2026-12-01T00:00:00Z");
      w(f(`world/players/data/${B_OFF}.dat`), "B2-BOB-OFF-WORLD");
      setMtime(f(`world/players/data/${B_OFF}.dat`), "2026-12-01T00:00:00Z");
      w(f(`plugins/Essentials/userdata/${B_OFF}.yml`), "last-account-name: Bob\nmoney: 'B2-BOB-OFF-ESS'\n");
      setMtime(f(`plugins/Essentials/userdata/${B_OFF}.yml`), "2026-12-01T00:00:00Z");
      w(f(`world/players/data/${B_ON}.dat`), "B2-BOB-ON-WORLD-OLD");
      setMtime(f(`world/players/data/${B_ON}.dat`), "2026-11-01T00:00:00Z");
      w(f(`plugins/Essentials/userdata/${B_ON}.yml`), "last-account-name: Bob\nmoney: 'B2-BOB-ON-ESS-OLD'\n");
      setMtime(f(`plugins/Essentials/userdata/${B_ON}.yml`), "2026-11-01T00:00:00Z");
      const essDir = f("plugins/Essentials/userdata");
      fs.chmodSync(essDir, 0o555);
      let rr = await runSync(t, root, src, ["--prev", "online", "--mode", "online", "--no-mojang"]);
      t.check(/首次补救同步：Bob/.test(rr.out) && /缺少 Alice 的正版 UUID/.test(rr.out), "首次补救 Bob 失败 + Alice 缺映射");
      let st = stateOf(root);
      t.eq(st.pending_names, "Alice", "Alice 进 pending_names");
      t.eq(st.rescue_names, "Bob", "Bob 进 rescue_names");
      t.eq(st.pending_rescue, "1", "只有首次补救待映射 Alice 标 pending_rescue");
      t.check(/Alice\|offline\|PF\|/.test(st.pending_records || ""), "Alice 按名字记录首次补救 pending 标志");
      t.check(/Bob\|offline\|RS\|/.test(st.pending_records || ""), "Bob 按名字记录已决定补救标志");
      rr = await runSync(t, root, src, ["--prev", "online", "--mode", "offline", "--no-mojang"]);
      t.check(/不覆盖待同步侧数据：Alice、Bob/.test(rr.out), "反向切换同时保护两个离线待同步名字");
      t.eq(rt(f(`plugins/Essentials/userdata/${B_OFF}.yml`)), "last-account-name: Bob\nmoney: 'B2-BOB-OFF-ESS'\n", "离线 Bob 好数据保持原样");
      rr = await runSync(t, root, src, ["--prev", "offline", "--mode", "online", "--no-mojang"]);
      t.check(/上次已决定补救的 1 个名字随完整切换处理：Bob/.test(rr.out), "完整切换把 Bob 当补救记录处理");
      t.check(/Essentials 玩家数据失败/.test(rr.out), "Bob Essentials 仍失败");
      st = stateOf(root);
      t.eq(st.pending_names, "Alice", "Bob 失败后仍不混入普通 pending_names");
      t.eq(st.rescue_names, "Bob", "Bob 仍独立保留在 rescue_names");
      t.check(/Alice\|offline\|PF\|/.test(st.pending_records || "") && /Bob\|offline\|RS\|/.test(st.pending_records || ""), "失败重写仍按名字保留不同语义");
      t.check(!/Bob\|offline\|P[FS]?\|/.test(st.pending_records || ""), "普通 pending 的桶级 pending_rescue 不会污染 Bob");
      fs.chmodSync(essDir, 0o755);
      rr = await runSync(t, root, src, ["--prev", "online", "--mode", "online", "--no-mojang"]);
      t.check(/已决定补救的 1 个名字不再比较时间/.test(rr.out), "同模式重试识别 Bob 的已决定补救记录");
      t.check(!/首次补救保留正版侧：Bob/.test(rr.out), "Bob 不会被误当成首次补救待映射而放弃");
      t.eq(rt(f(`plugins/Essentials/userdata/${B_ON}.yml`)), "last-account-name: Bob\nmoney: 'B2-BOB-OFF-ESS'\n", "Bob Essentials 恢复权限后被补齐");
      st = stateOf(root);
      t.eq(st.rescue_names || "", "", "Bob 成功后清空 rescue_names");
      t.eq(st.pending_names, "Alice", "只剩待映射 Alice");
      t.check(!/Bob\|/.test(st.pending_records || ""), "Bob 成功后按名字移除记录");
      rr = await runSync(t, root, src, ["--prev", "online", "--mode", "offline", "--no-mojang"]);
      t.eq(rt(f(`plugins/Essentials/userdata/${B_OFF}.yml`)), "last-account-name: Bob\nmoney: 'B2-BOB-OFF-ESS'\n", "再次完整切换不会用旧正版数据覆盖离线 Bob 好数据");
      t.eq(rt(f(`world/players/data/${B_OFF}.dat`)), "B2-BOB-OFF-WORLD", "离线 Bob 世界数据保持完好");
      t.eq(rt(f(`world/players/data/${A_OFF}.dat`)), "B2-ALICE-OFF", "离线待同步 Alice 仍被保护");
    }

    t.step("回归 阻塞3：rescue_names 在反向保护→切回完整切换时检查目标侧变化（保留与续完）");
    {
      const base = path.join(t.ctx.work, "uuid-sync-r6-rescue-switchback");
      fs.rmSync(base, { recursive: true, force: true });
      const root = path.join(base, "root");
      const src = path.join(base, "src");
      const f = (rel) => path.join(root, rel);
      w(f("server.properties"), "online-mode=true\nlevel-name=world\n");
      w(path.join(src, "whitelist.txt"), "Alice\n");
      w(f("usercache.json"), json([{ name: "Alice", uuid: A_ON }]));
      w(f(`world/players/data/${A_OFF}.dat`), "B3-OFF-OLD");
      setMtime(f(`world/players/data/${A_OFF}.dat`), "2026-12-01T00:00:00Z");
      w(f(`world/players/data/${A_ON}.dat`), "B3-ON-OLD");
      setMtime(f(`world/players/data/${A_ON}.dat`), "2026-11-01T00:00:00Z");
      let rr = await runSync(t, root, src, ["--prev", "online", "--mode", "online", "--no-mojang"], [], { UUID_SYNC_TEST_ABORT: "before-migrate" });
      t.check(/测试钩子：在迁移前中止/.test(rr.out), "首次补救决定后中断");
      let st = stateOf(root);
      t.check(/Alice\|offline\|RS\|/.test(st.pending_records || "") && /[0-9a-f]{64}$/.test(st.pending_records || ""), "rescue_names 记录携带目标基线指纹");
      w(f(`world/players/data/${A_ON}.dat`), "B3-ON-NEW-PLAY");
      setMtime(f(`world/players/data/${A_ON}.dat`), "2026-12-25T00:00:00Z");
      rr = await runSync(t, root, src, ["--prev", "online", "--mode", "offline", "--no-mojang"]);
      t.check(/不覆盖待同步侧数据：Alice/.test(rr.out), "反向切换保护 rescue 离线侧");
      rr = await runSync(t, root, src, ["--prev", "offline", "--mode", "online", "--no-mojang"]);
      t.check(/完整切换保留正版侧：Alice/.test(rr.out), "切回完整切换时 rescue_names 同样检查目标侧变化");
      t.check(/目标侧数据在待重试后已有变化/.test(rr.out), "日志说明 rescue 目标侧已有变化");
      t.eq(rt(f(`world/players/data/${A_ON}.dat`)), "B3-ON-NEW-PLAY", "较新的正版数据不被旧 rescue 记录覆盖");
      t.eq(rt(f(`world/players/data/${A_OFF}.dat`)), "B3-OFF-OLD", "离线源保持原样");
      st = stateOf(root);
      t.eq(st.rescue_names || "", "", "保留较新目标后清空 rescue_names");
      t.eq(st.pending_names || "", "", "保留较新目标后无 pending");

      // 目标未变化：反向保护后切回完整切换应续完 rescue 决定
      const base2 = path.join(t.ctx.work, "uuid-sync-r6-rescue-switchback-continue");
      fs.rmSync(base2, { recursive: true, force: true });
      const root2 = path.join(base2, "root");
      const src2 = path.join(base2, "src");
      const f2 = (rel) => path.join(root2, rel);
      w(f2("server.properties"), "online-mode=true\nlevel-name=world\n");
      w(path.join(src2, "whitelist.txt"), "Alice\n");
      w(f2("usercache.json"), json([{ name: "Alice", uuid: A_ON }]));
      w(f2(`world/players/data/${A_OFF}.dat`), "B3B-OFF-NEW");
      setMtime(f2(`world/players/data/${A_OFF}.dat`), "2026-12-01T00:00:00Z");
      w(f2(`world/players/data/${A_ON}.dat`), "B3B-ON-OLD");
      setMtime(f2(`world/players/data/${A_ON}.dat`), "2026-11-01T00:00:00Z");
      await runSync(t, root2, src2, ["--prev", "online", "--mode", "online", "--no-mojang"], [], { UUID_SYNC_TEST_ABORT: "before-migrate" });
      rr = await runSync(t, root2, src2, ["--prev", "online", "--mode", "offline", "--no-mojang"]);
      t.check(/不覆盖待同步侧数据：Alice/.test(rr.out), "反向切换保护未变的 rescue 离线侧");
      rr = await runSync(t, root2, src2, ["--prev", "offline", "--mode", "online", "--no-mojang"]);
      t.check(/上次已决定补救的 1 个名字随完整切换处理：Alice/.test(rr.out), "切回完整切换继续处理 rescue 记录");
      t.eq(rt(f2(`world/players/data/${A_ON}.dat`)), "B3B-OFF-NEW", "目标未变时 rescue 决定在切回完整切换后续完");
      st = stateOf(root2);
      t.eq(st.rescue_names || "", "", "rescue 续完后清空 rescue_names");
      t.eq(st.pending_names || "", "", "rescue 续完后无 pending");
    }

    t.step("回归 阻塞4：只有共享文件数据的玩家保存内容指纹作基线（不再用 0 哨兵）");
    {
      const base = path.join(t.ctx.work, "uuid-sync-r6-shared-fingerprint");
      fs.rmSync(base, { recursive: true, force: true });
      const root = path.join(base, "root");
      const src = path.join(base, "src");
      const f = (rel) => path.join(root, rel);
      w(f("server.properties"), "online-mode=true\nlevel-name=world\n");
      w(path.join(src, "whitelist.txt"), "Alice\n");
      w(f("usercache.json"), json([{ name: "Alice", uuid: A_ON }]));
      const revives = (onValue) => `players:\n  ${A_OFF}:\n    name: Alice\n    revives: 1\n  ${A_ON}:\n    name: Alice\n    revives: ${onValue}\n`;
      w(f("plugins/MiniWorld/revives.yml"), revives(5));
      const mw = f("plugins/MiniWorld");
      fs.chmodSync(mw, 0o555);
      let rr;
      try {
        rr = await runSync(t, root, src, ["--prev", "offline", "--mode", "online", "--no-mojang"]);
      } finally {
        fs.chmodSync(mw, 0o755);
      }
      t.check(/MiniWorld revives\.yml失败/.test(rr.out), "共享文件迁移失败留下 pending");
      let st = stateOf(root);
      t.eq(st.pending_names, "Alice", "shared-only 玩家进入 pending_names");
      t.check(!/alice:0/.test(st.pending_target_stamps || ""), "不再把 shared-only 基线记为 0 哨兵");
      t.check(/^Alice\|offline\|PS\|/.test(st.pending_records || "") && /[0-9a-f]{64}$/.test(st.pending_records || ""), "shared-only 玩家保存目标共享段内容指纹");
      // 正版玩家游玩：只改正版玩家在 revives.yml 的块 5 -> 9，离线块保持 1
      w(f("plugins/MiniWorld/revives.yml"), revives(9));
      setMtime(f("plugins/MiniWorld/revives.yml"), "2026-12-01T00:00:00Z");
      rr = await runSync(t, root, src, ["--prev", "online", "--mode", "offline", "--no-mojang"]);
      t.check(/不覆盖待同步侧数据：Alice/.test(rr.out), "shared-only pending 反向切换保护离线待同步侧");
      t.check(rt(f("plugins/MiniWorld/revives.yml")).includes("revives: 9"), "正版共享段 9 保持");
      rr = await runSync(t, root, src, ["--prev", "offline", "--mode", "online", "--no-mojang"]);
      t.check(/完整切换保留正版侧：Alice/.test(rr.out), "完整切换按共享段指纹识别目标已变化");
      const finalRevives = rt(f("plugins/MiniWorld/revives.yml"));
      t.check(finalRevives.includes("revives: 9") && finalRevives.includes("revives: 1"), "较新的正版 revives 块 9 不被离线旧块 1 覆盖");
      st = stateOf(root);
      t.eq(st.pending_names || "", "", "保留目标后清空 shared-only pending");

      // 共享段没变：同模式重试按指纹确认是自己的基线并完成迁移
      const base2 = path.join(t.ctx.work, "uuid-sync-r6-shared-continue");
      fs.rmSync(base2, { recursive: true, force: true });
      const root2 = path.join(base2, "root");
      const src2 = path.join(base2, "src");
      const f2 = (rel) => path.join(root2, rel);
      w(f2("server.properties"), "online-mode=true\nlevel-name=world\n");
      w(path.join(src2, "whitelist.txt"), "Alice\n");
      w(f2("usercache.json"), json([{ name: "Alice", uuid: A_ON }]));
      w(f2("plugins/MiniWorld/revives.yml"), revives(5));
      const mw2 = f2("plugins/MiniWorld");
      fs.chmodSync(mw2, 0o555);
      try {
        await runSync(t, root2, src2, ["--prev", "offline", "--mode", "online", "--no-mojang"]);
      } finally {
        fs.chmodSync(mw2, 0o755);
      }
      await runSync(t, root2, src2, ["--prev", "online", "--mode", "online", "--no-mojang"]);
      const fixedRevives = rt(f2("plugins/MiniWorld/revives.yml"));
      t.check(!fixedRevives.includes("revives: 5") && fixedRevives.includes("revives: 1"), "共享段未变时同模式重试完成 revives 迁移");
      st = stateOf(root2);
      t.eq(st.pending_names || "", "", "shared-only 续完后清空 pending");
    }

    t.step("回归 非阻塞：AuraSkills 同内容不写目标也不清 Essentials 缓存；同模式复用已有目标基线");
    {
      const base = path.join(t.ctx.work, "uuid-sync-r6-auraskills-same");
      fs.rmSync(base, { recursive: true, force: true });
      const root = path.join(base, "root");
      const src = path.join(base, "src");
      const f = (rel) => path.join(root, rel);
      w(f("server.properties"), "online-mode=true\nlevel-name=world\n");
      w(path.join(src, "whitelist.txt"), "Alice\n");
      w(f("usercache.json"), json([{ name: "Alice", uuid: A_ON }]));
      w(f(`plugins/AuraSkills/userdata/${A_OFF}.yml`), `uuid: ${A_OFF}\nname: Alice\nskills:\n  mining: 42\n`);
      w(f(`plugins/AuraSkills/userdata/${A_ON}.yml`), `uuid: ${A_ON}\nname: Alice\nskills:\n  mining: 42\n`);
      w(f("plugins/Essentials/usermap.bin"), Buffer.from([1, 2, 3]));
      w(f("plugins/Essentials/uuids.bin"), "cache-bytes");
      let rr = await runSync(t, root, src, ["--prev", "offline", "--mode", "online", "--no-mojang"]);
      t.check(!/将备份并删除 Essentials 缓存/.test(rr.out) && !/已备份并删除 Essentials 缓存/.test(rr.out), "AuraSkills 同内容不触发清理 Essentials 缓存");
      t.check(ex(f("plugins/Essentials/usermap.bin")) && ex(f("plugins/Essentials/uuids.bin")), "Essentials 缓存文件保留");
      t.eq(backups(root).length, 0, "没有任何实际写入时不产生备份");
      t.eq(stateOf(root).last_mode, "online", "AuraSkills 同内容同步完成更新状态");

      const base2 = path.join(t.ctx.work, "uuid-sync-r6-auraskills-dry");
      fs.rmSync(base2, { recursive: true, force: true });
      const root2 = path.join(base2, "root");
      const src2 = path.join(base2, "src");
      const f2 = (rel) => path.join(root2, rel);
      w(f2("server.properties"), "online-mode=true\nlevel-name=world\n");
      w(path.join(src2, "whitelist.txt"), "Alice\n");
      w(f2("usercache.json"), json([{ name: "Alice", uuid: A_ON }]));
      w(f2(`plugins/AuraSkills/userdata/${A_OFF}.yml`), `uuid: ${A_OFF}\nname: Alice\n`);
      w(f2(`plugins/AuraSkills/userdata/${A_ON}.yml`), `uuid: ${A_ON}\nname: Alice\n`);
      w(f2("plugins/Essentials/usermap.bin"), "dry-cache");
      rr = await runSync(t, root2, src2, ["--prev", "offline", "--mode", "online", "--no-mojang", "--dry-run"]);
      t.check(!/将备份并删除 Essentials 缓存/.test(rr.out), "dry-run 下 AuraSkills 同内容不误报清理缓存");
      t.check(ex(f2("plugins/Essentials/usermap.bin")), "dry-run 不清缓存");
      t.check(!ex(f2(".deploy/uuid-sync.state")), "dry-run 不写状态");

      // 同模式 pending 重试复用旧状态里的目标基线（不再固定 baseline=null）
      const base3 = path.join(t.ctx.work, "uuid-sync-r6-stamp-guard");
      fs.rmSync(base3, { recursive: true, force: true });
      const root3 = path.join(base3, "root");
      const src3 = path.join(base3, "src");
      const f3 = (rel) => path.join(root3, rel);
      w(f3("server.properties"), "online-mode=true\nlevel-name=world\n");
      w(path.join(src3, "whitelist.txt"), "Alice\n");
      w(f3("usercache.json"), json([{ name: "Alice", uuid: A_ON }]));
      w(f3(`world/players/data/${A_OFF}.dat`), "STAMP-OFF");
      w(f3(`world/players/data/${A_ON}.dat`), "STAMP-ON-UNCHANGED");
      setMtimeMs(f3(`world/players/data/${A_ON}.dat`), Date.parse("2026-12-05T00:00:00Z"));
      const stamp = Math.floor(fs.statSync(f3(`world/players/data/${A_ON}.dat`)).mtimeMs);
      w(f3(".deploy/uuid-sync.state"), `last_mode=online\npending_source=offline\npending_names=Alice\npending_rescue=0\npending_target_stamps=alice:${stamp}\n`);
      rr = await runSync(t, root3, src3, ["--prev", "online", "--mode", "online", "--no-mojang"]);
      t.eq(rt(f3(`world/players/data/${A_ON}.dat`)), "STAMP-OFF", "同模式重试复用旧目标基线，目标未变时正常续完");
      t.eq(stateOf(root3).pending_names || "", "", "复用基线续完后清空 pending");

      const base4 = path.join(t.ctx.work, "uuid-sync-r6-stamp-guard-changed");
      fs.rmSync(base4, { recursive: true, force: true });
      const root4 = path.join(base4, "root");
      const src4 = path.join(base4, "src");
      const f4 = (rel) => path.join(root4, rel);
      w(f4("server.properties"), "online-mode=true\nlevel-name=world\n");
      w(path.join(src4, "whitelist.txt"), "Alice\n");
      w(f4("usercache.json"), json([{ name: "Alice", uuid: A_ON }]));
      w(f4(`world/players/data/${A_OFF}.dat`), "STAMP4-OFF");
      w(f4(`world/players/data/${A_ON}.dat`), "STAMP4-ON-OLD");
      setMtimeMs(f4(`world/players/data/${A_ON}.dat`), Date.parse("2026-12-05T00:00:00Z"));
      const stamp4 = Math.floor(fs.statSync(f4(`world/players/data/${A_ON}.dat`)).mtimeMs);
      w(f4(".deploy/uuid-sync.state"), `last_mode=online\npending_source=offline\npending_names=Alice\npending_rescue=0\npending_target_stamps=alice:${stamp4}\n`);
      w(f4(`world/players/data/${A_ON}.dat`), "STAMP4-ON-CHANGED");
      setMtimeMs(f4(`world/players/data/${A_ON}.dat`), Date.parse("2026-12-06T00:00:00Z"));
      rr = await runSync(t, root4, src4, ["--prev", "online", "--mode", "online", "--no-mojang"]);
      t.check(/pending 重试保留正版侧：Alice/.test(rr.out), "复用旧目标基线检测到目标变化后保留");
      t.eq(rt(f4(`world/players/data/${A_ON}.dat`)), "STAMP4-ON-CHANGED", "目标变化后不被旧离线 pending 覆盖");
      t.eq(stateOf(root4).pending_names || "", "", "保留目标后清空 pending");
    }

    t.step("回归 复核：跨玩家共享文件指纹、旧 state 兼容与单文件写入检查点");
    {
      // 1) 两个玩家共用同一个领地文件：Bob 的迁移不能把 Alice 的共享文件指纹判成“目标被玩家改过”
      const base1 = path.join(t.ctx.work, "uuid-sync-r7-shared-claim");
      fs.rmSync(base1, { recursive: true, force: true });
      const root1 = path.join(base1, "root");
      const src1 = path.join(base1, "src");
      const f1 = (rel) => path.join(root1, rel);
      w(f1("server.properties"), "online-mode=false\nlevel-name=world\n");
      w(path.join(src1, "whitelist.txt"), "Alice\nBob\n");
      w(f1("usercache.json"), json([{ name: "Alice", uuid: A_ON }, { name: "Bob", uuid: B_ON }]));
      w(f1(`world/players/data/${A_OFF}.dat`), "SHARE-A-OFF");
      w(f1(`world/players/data/${B_OFF}.dat`), "SHARE-B-OFF");
      w(f1(`world/players/data/${A_ON}.dat`), "SHARE-A-ON-OLD");
      w(f1(`world/players/data/${B_ON}.dat`), "SHARE-B-ON-OLD");
      w(f1(`plugins/Essentials/userdata/${A_OFF}.yml`), "last-account-name: Alice\nmoney: 'A-OFF'\n");
      w(f1(`plugins/Essentials/userdata/${B_OFF}.yml`), "last-account-name: Bob\nmoney: 'B-OFF'\n");
      w(f1(`plugins/Essentials/userdata/${B_ON}.yml`), "last-account-name: Bob\nmoney: 'B-OLD'\n");
      w(f1("plugins/GriefPreventionData/ClaimData/claim1.yml"), `Owner: '${A_OFF}'\nBuilders:\n- ${B_OFF}\n`);
      const blockedEss = f1(`plugins/Essentials/userdata/${A_ON}.yml`);
      fs.mkdirSync(blockedEss, { recursive: true });
      w(path.join(blockedEss, "block"), "x");
      let rr = await runSync(t, root1, src1, ["--prev", "offline", "--mode", "online", "--no-mojang"]);
      let st = stateOf(root1);
      t.check(/^Alice\|offline\|PS\|/.test(st.pending_records || "") && /[0-9a-f]{64}$/.test(st.pending_records || ""), "共享领地夹具：Alice 记录目标指纹");
      t.check(rt(f1("plugins/GriefPreventionData/ClaimData/claim1.yml")).includes(A_ON) && rt(f1("plugins/GriefPreventionData/ClaimData/claim1.yml")).includes(B_ON), "共享领地夹具：两人的 UUID 都完成迁移");
      fs.rmSync(blockedEss, { recursive: true, force: true });
      rr = await runSync(t, root1, src1, ["--prev", "online", "--mode", "online", "--no-mojang"]);
      t.check(!/pending 重试保留正版侧：Alice/.test(rr.out), "另一玩家迁移同一共享领地文件不会误报 Alice 目标变化");
      t.eq(rt(f1(`plugins/Essentials/userdata/${A_ON}.yml`)), "last-account-name: Alice\nmoney: 'A-OFF'\n", "Alice 同模式重试正常补完 Essentials");
      st = stateOf(root1);
      t.eq(st.pending_names || "", "", "跨玩家共享文件场景续完后清空 pending");
      t.eq(st.pending_write || "", "", "跨玩家共享文件场景无残留 pending_write");

      // 2) 旧版 pending_continue_names（无指纹）中断续完：旧版自己写过的目标不能被当成玩家新数据
      const base2 = path.join(t.ctx.work, "uuid-sync-r7-legacy-continue");
      fs.rmSync(base2, { recursive: true, force: true });
      const root2 = path.join(base2, "root");
      const src2 = path.join(base2, "src");
      const f2 = (rel) => path.join(root2, rel);
      w(f2("server.properties"), "online-mode=true\nlevel-name=world\n");
      w(path.join(src2, "whitelist.txt"), "Alice\n");
      w(f2("usercache.json"), json([{ name: "Alice", uuid: A_ON }]));
      w(f2(`world/players/data/${A_OFF}.dat`), "LEGC-OFF-DAT");
      w(f2(`world/players/data/${A_ON}.dat`), "LEGC-ON-OLD-PARTIAL");
      setMtime(f2(`world/players/data/${A_ON}.dat`), "2026-12-10T00:00:00Z");
      w(f2(`plugins/Essentials/userdata/${A_OFF}.yml`), "last-account-name: Alice\nmoney: 'LEGC-OFF-ESS'\n");
      const since2 = Date.parse("2026-12-01T00:00:00Z");
      w(f2(".deploy/uuid-sync.state"), `last_mode=online\npending_source=offline\npending_names=Alice\npending_rescue=0\npending_since=${since2}\npending_continue_names=Alice\n`);
      rr = await runSync(t, root2, src2, ["--prev", "online", "--mode", "online", "--no-mojang"]);
      t.check(!/pending 重试保留正版侧：Alice/.test(rr.out), "旧版 pending_continue_names 按旧语义继续，不把旧版自己写过的目标当成玩家更新");
      t.eq(rt(f2(`plugins/Essentials/userdata/${A_ON}.yml`)), "last-account-name: Alice\nmoney: 'LEGC-OFF-ESS'\n", "旧版继续名单补完 Essentials");
      t.eq(stateOf(root2).pending_names || "", "", "旧版继续名单完成后清空 pending");

      // 3) 旧版 pending_target_stamps=-1（当时目标不存在）：目标仍不存在时继续同步
      const base3 = path.join(t.ctx.work, "uuid-sync-r7-legacy-stamp-empty");
      fs.rmSync(base3, { recursive: true, force: true });
      const root3 = path.join(base3, "root");
      const src3 = path.join(base3, "src");
      const f3 = (rel) => path.join(root3, rel);
      w(f3("server.properties"), "online-mode=true\nlevel-name=world\n");
      w(path.join(src3, "whitelist.txt"), "Alice\n");
      w(f3("usercache.json"), json([{ name: "Alice", uuid: A_ON }]));
      w(f3(`plugins/Essentials/userdata/${A_OFF}.yml`), "last-account-name: Alice\nmoney: 'EMPTY-TARGET-ESS'\n");
      const since3 = Date.parse("2026-12-01T00:00:00Z");
      w(f3(".deploy/uuid-sync.state"), `last_mode=online\npending_source=offline\npending_names=Alice\npending_rescue=0\npending_since=${since3}\npending_target_stamps=alice:-1\n`);
      rr = await runSync(t, root3, src3, ["--prev", "online", "--mode", "online", "--no-mojang"]);
      t.check(!/pending 重试跳过 Alice/.test(rr.out), "旧版 -1 哨兵在目标仍不存在时不被当成未知而跳过");
      t.eq(rt(f3(`plugins/Essentials/userdata/${A_ON}.yml`)), "last-account-name: Alice\nmoney: 'EMPTY-TARGET-ESS'\n", "旧版 -1 哨兵目标仍空时同模式重试完成同步");
      t.eq(stateOf(root3).pending_names || "", "", "旧版 -1 哨兵同步完成后清空 pending");

      const base3b = path.join(t.ctx.work, "uuid-sync-r7-legacy-stamp-empty-full");
      fs.rmSync(base3b, { recursive: true, force: true });
      const root3b = path.join(base3b, "root");
      const src3b = path.join(base3b, "src");
      const f3b = (rel) => path.join(root3b, rel);
      w(f3b("server.properties"), "online-mode=true\nlevel-name=world\n");
      w(path.join(src3b, "whitelist.txt"), "Alice\n");
      w(f3b("usercache.json"), json([{ name: "Alice", uuid: A_ON }]));
      w(f3b(`plugins/Essentials/userdata/${A_OFF}.yml`), "last-account-name: Alice\nmoney: 'EMPTY-FULL-ESS'\n");
      w(f3b(".deploy/uuid-sync.state"), `last_mode=online\npending_source=offline\npending_names=Alice\npending_rescue=0\npending_since=${since3}\npending_target_stamps=alice:-1\n`);
      rr = await runSync(t, root3b, src3b, ["--prev", "offline", "--mode", "online", "--no-mojang"]);
      t.eq(rt(f3b(`plugins/Essentials/userdata/${A_ON}.yml`)), "last-account-name: Alice\nmoney: 'EMPTY-FULL-ESS'\n", "旧版 -1 哨兵在完整切换目标仍空时完成同步");

      // 4) 旧版 rescue_names：同模式重试与反向保护→切回完整切换都按 pending_since/时间保留较新目标
      const base4 = path.join(t.ctx.work, "uuid-sync-r7-legacy-rescue-retry");
      fs.rmSync(base4, { recursive: true, force: true });
      const root4 = path.join(base4, "root");
      const src4 = path.join(base4, "src");
      const f4 = (rel) => path.join(root4, rel);
      w(f4("server.properties"), "online-mode=true\nlevel-name=world\n");
      w(path.join(src4, "whitelist.txt"), "Alice\n");
      w(f4("usercache.json"), json([{ name: "Alice", uuid: A_ON }]));
      w(f4(`world/players/data/${A_OFF}.dat`), "OFF-RESCUE-OLD");
      w(f4(`world/players/data/${A_ON}.dat`), "ON-PLAYED-AFTER");
      setMtime(f4(`world/players/data/${A_OFF}.dat`), "2026-12-01T00:00:00Z");
      setMtime(f4(`world/players/data/${A_ON}.dat`), "2026-12-25T00:00:00Z");
      const since4 = Date.parse("2026-12-15T00:00:00Z");
      const rescueState = `last_mode=online\npending_source=offline\npending_names=\npending_rescue=0\npending_since=${since4}\nrescue_names=Alice\n`;
      w(f4(".deploy/uuid-sync.state"), rescueState);
      rr = await runSync(t, root4, src4, ["--prev", "online", "--mode", "online", "--no-mojang"]);
      t.check(/pending 重试保留正版侧：Alice/.test(rr.out), "旧版 rescue_names 同模式重试按 pending_since 保护较新正版目标");
      t.eq(rt(f4(`world/players/data/${A_ON}.dat`)), "ON-PLAYED-AFTER", "旧版 rescue_names 同模式重试不覆盖较新正版数据");
      t.eq(stateOf(root4).rescue_names || "", "", "旧版 rescue_names 保留目标后移出名单");

      const base5 = path.join(t.ctx.work, "uuid-sync-r7-legacy-rescue-switch");
      fs.rmSync(base5, { recursive: true, force: true });
      const root5 = path.join(base5, "root");
      const src5 = path.join(base5, "src");
      const f5 = (rel) => path.join(root5, rel);
      w(f5("server.properties"), "online-mode=true\nlevel-name=world\n");
      w(path.join(src5, "whitelist.txt"), "Alice\n");
      w(f5("usercache.json"), json([{ name: "Alice", uuid: A_ON }]));
      w(f5(`world/players/data/${A_OFF}.dat`), "OFF-RESCUE-OLD2");
      w(f5(`world/players/data/${A_ON}.dat`), "ON-PLAYED-LATER2");
      setMtime(f5(`world/players/data/${A_OFF}.dat`), "2026-12-01T00:00:00Z");
      setMtime(f5(`world/players/data/${A_ON}.dat`), "2026-12-25T00:00:00Z");
      w(f5(".deploy/uuid-sync.state"), rescueState);
      await runSync(t, root5, src5, ["--prev", "online", "--mode", "offline", "--no-mojang"]);
      t.check(new RegExp(`^Alice\\|offline\\|R\\|${since4}\\|`).test(stateOf(root5).pending_records || ""), "旧版 rescue_names 反向保护后保留原 pending_since");
      rr = await runSync(t, root5, src5, ["--prev", "offline", "--mode", "online", "--no-mojang"]);
      t.check(/完整切换保留正版侧：Alice/.test(rr.out), "旧版 rescue_names 反向保护→切回完整切换时保护较新正版目标");
      t.eq(rt(f5(`world/players/data/${A_ON}.dat`)), "ON-PLAYED-LATER2", "旧版 rescue_names 完整切换不覆盖较新正版数据");
      t.eq(stateOf(root5).rescue_names || "", "", "旧版 rescue_names 完整切换保留目标后移出名单");

      // 5) 单个目标文件写入后、检查点提交前被强杀：pending_write 让下一次重试认出自己的写入并续完
      const base6 = path.join(t.ctx.work, "uuid-sync-r7-mid-write");
      fs.rmSync(base6, { recursive: true, force: true });
      const root6 = path.join(base6, "root");
      const src6 = path.join(base6, "src");
      const f6 = (rel) => path.join(root6, rel);
      w(f6("server.properties"), "online-mode=true\nlevel-name=world\n");
      w(path.join(src6, "whitelist.txt"), "Alice\n");
      w(f6("usercache.json"), json([{ name: "Alice", uuid: A_ON }]));
      w(f6(`world/players/data/${A_OFF}.dat`), "MIDW-OFF-DAT");
      w(f6(`world/players/data/${A_ON}.dat`), "MIDW-ON-OLD-DAT");
      w(f6(`plugins/Essentials/userdata/${A_OFF}.yml`), "last-account-name: Alice\nmoney: 'MIDW-OFF-ESS'\n");
      w(f6(`plugins/Essentials/userdata/${A_ON}.yml`), "last-account-name: Alice\nmoney: 'MIDW-ON-OLD-ESS'\n");
      rr = await runSync(t, root6, src6, ["--prev", "offline", "--mode", "online", "--no-mojang"], [], { UUID_SYNC_TEST_ABORT: "mid-write" });
      t.check(/同步过程出错|mid-write/.test(rr.out), "mid-write 钩子模拟写入后、检查点提交前进程中止");
      st = stateOf(root6);
      t.check(/^Alice\|offline\|PS\|/.test(st.pending_records || ""), "mid-write 中断后旧指纹记录仍在");
      t.check(/^[^|]+\|[^|]+\|[0-9a-f]{64}$/.test(st.pending_write || ""), "mid-write 中断后状态里有写入前落盘的 pending_write 预期指纹");
      t.check(st.pending_write.split("|")[2] !== st.pending_records.split("|")[5], "pending_write 预期指纹与实际写入后的目标一致且不同于旧指纹");
      t.eq(rt(f6(`world/players/data/${A_ON}.dat`)), "MIDW-OFF-DAT", "第一份目标文件已原子写入");
      t.eq(rt(f6(`plugins/Essentials/userdata/${A_ON}.yml`)), "last-account-name: Alice\nmoney: 'MIDW-ON-OLD-ESS'\n", "Essentials 尚未复制");
      rr = await runSync(t, root6, src6, ["--prev", "online", "--mode", "online", "--no-mojang"]);
      t.check(/检测到上次中断前已写入的检查点，继续：Alice/.test(rr.out), "重试认出上次写到一半的自己的写入并继续");
      t.check(!/pending 重试保留正版侧：Alice/.test(rr.out), "不把自己中断前的部分写入误判成玩家改动");
      t.eq(rt(f6(`plugins/Essentials/userdata/${A_ON}.yml`)), "last-account-name: Alice\nmoney: 'MIDW-OFF-ESS'\n", "mid-write 中断重试补完剩余模块");
      st = stateOf(root6);
      t.eq(st.pending_names || "", "", "mid-write 中断重试完成后清空 pending");
      t.eq(st.pending_write || "", "", "mid-write 中断重试完成后清空 pending_write");
    }

    t.step("回归 第七轮：共享文件非本人改动保留 pending、多写检查点、旧 0 哨兵与 32 位 UUID 掩码");
    {
      // 1) 共享文件被其他玩家追加/非 UUID 改动：不能移出 pending，反向切换不能用旧正版覆盖离线新数据
      const base1 = path.join(t.ctx.work, "uuid-sync-r7-shared-conflict");
      fs.rmSync(base1, { recursive: true, force: true });
      const root1 = path.join(base1, "root");
      const src1 = path.join(base1, "src");
      const f1 = (rel) => path.join(root1, rel);
      w(f1("server.properties"), "online-mode=false\nlevel-name=world\n");
      w(path.join(src1, "whitelist.txt"), "Alice\n");
      w(f1("usercache.json"), json([{ name: "Alice", uuid: A_ON }]));
      w(f1(`world/players/data/${A_OFF}.dat`), "OFF-WORLD-NEW");
      setMtime(f1(`world/players/data/${A_OFF}.dat`), "2026-12-20T00:00:00Z");
      w(f1(`plugins/Essentials/userdata/${A_OFF}.yml`), "last-account-name: Alice\nmoney: 'OFF-ESS-NEW'\n");
      w(f1(`world/players/data/${A_ON}.dat`), "ON-WORLD-OLD");
      setMtime(f1(`world/players/data/${A_ON}.dat`), "2026-12-01T00:00:00Z");
      w(f1(`plugins/Essentials/userdata/${A_ON}.yml`), "last-account-name: Alice\nmoney: 'ON-ESS-OLD'\n");
      w(f1("plugins/AxGraves/data.json"), json([{ owner: A_OFF, name: "Alice", items: [] }]));
      w(f1("plugins/MiniWorld/world-events.yml"), `day: 12\nactive: ''\ndead:\n- ${A_OFF}\n`);
      const essDir1 = f1("plugins/Essentials/userdata");
      fs.chmodSync(essDir1, 0o555);
      let rr;
      try {
        rr = await runSync(t, root1, src1, ["--prev", "offline", "--mode", "online", "--no-mojang"]);
      } finally {
        fs.chmodSync(essDir1, 0o755);
      }
      t.check(/Essentials 玩家数据失败/.test(rr.out), "共享冲突夹具：Essentials 只读失败留下 pending");
      let st = stateOf(root1);
      t.check(/^Alice\|offline\|PS\|/.test(st.pending_records || "") && st.pending_records.split("|").length === 8, "共享冲突夹具：记录含整文件/本人/共享三段指纹");
      t.check(rt(f1("plugins/AxGraves/data.json")).includes(A_ON), "共享冲突夹具：AxGraves 已迁移");
      t.check(rt(f1("plugins/MiniWorld/world-events.yml")).includes(A_ON), "共享冲突夹具：world-events 已迁移");
      // 正版期间：Bob 新增墓（含非 UUID 字段）、世界事件日期推进（纯非 UUID 改动）
      w(f1("plugins/AxGraves/data.json"), json([
        { owner: A_ON, name: "Alice", items: [] },
        { owner: B_ON, name: "Bob", items: ["bob-stuff"], updated: 123 },
      ]));
      w(f1("plugins/MiniWorld/world-events.yml"), `day: 13\nactive: ''\ndead:\n- ${A_ON}\n`);
      rr = await runSync(t, root1, src1, ["--prev", "online", "--mode", "online", "--no-mojang"]);
      t.check(/pending 重试保留正版侧：Alice/.test(rr.out), "共享文件变化时仍保留正版侧");
      t.check(/共享文件在待重试后已有变化/.test(rr.out) && /保留待重试记录与目标侧数据/.test(rr.out), "日志说明共享文件冲突并保留待重试记录");
      st = stateOf(root1);
      t.eq(st.pending_names, "Alice", "共享文件非本人改动不移除 pending_names");
      t.check(/^Alice\|offline\|PS\|/.test(st.pending_records || ""), "共享文件非本人改动保留 per-name 记录");
      t.eq(st.pending_write || "", "", "共享文件冲突后不残留写检查点");
      t.check(rt(f1(`plugins/Essentials/userdata/${A_ON}.yml`)).includes("ON-ESS-OLD"), "冲突时未覆盖正版 Essentials");
      rr = await runSync(t, root1, src1, ["--prev", "online", "--mode", "offline", "--no-mojang"]);
      t.check(/不覆盖待同步侧数据：Alice/.test(rr.out), "共享冲突 pending 反向切换保护离线待同步侧");
      t.eq(rt(f1(`plugins/Essentials/userdata/${A_OFF}.yml`)), "last-account-name: Alice\nmoney: 'OFF-ESS-NEW'\n", "反向切换不用旧正版 Essentials 覆盖离线新数据");
      st = stateOf(root1);
      t.eq(st.last_mode, "offline", "反向保护后 last_mode=offline");
      t.eq(st.pending_names, "Alice", "反向保护后共享冲突 pending 仍在");
      t.eq(st.pending_source, "offline", "反向保护后 pending 来源仍为离线");

      // 2) 旧版把多条 pending_write 用 ; 拼成一条：逐条解析，仍能认出并续完
      const base2 = path.join(t.ctx.work, "uuid-sync-r7-multi-write");
      fs.rmSync(base2, { recursive: true, force: true });
      const root2 = path.join(base2, "root");
      const src2 = path.join(base2, "src");
      const f2 = (rel) => path.join(root2, rel);
      w(f2("server.properties"), "online-mode=false\nlevel-name=world\n");
      w(path.join(src2, "whitelist.txt"), "Alice\nBob\n");
      w(f2("usercache.json"), json([{ name: "Alice", uuid: A_ON }, { name: "Bob", uuid: B_ON }]));
      w(f2(`world/players/data/${A_OFF}.dat`), "MULTI-A-OFF-WORLD");
      w(f2(`world/players/data/${B_OFF}.dat`), "MULTI-B-OFF-WORLD");
      w(f2(`plugins/Essentials/userdata/${A_OFF}.yml`), "last-account-name: Alice\nmoney: 'MULTI-A-OFF-ESS'\n");
      w(f2(`plugins/Essentials/userdata/${B_OFF}.yml`), "last-account-name: Bob\nmoney: 'MULTI-B-OFF-ESS'\n");
      w(f2(`world/players/data/${A_ON}.dat`), "MULTI-A-ON-OLD");
      w(f2(`world/players/data/${B_ON}.dat`), "MULTI-B-ON-OLD");
      w(f2(`plugins/Essentials/userdata/${A_ON}.yml`), "last-account-name: Alice\nmoney: 'MULTI-A-ON-OLD'\n");
      w(f2(`plugins/Essentials/userdata/${B_ON}.yml`), "last-account-name: Bob\nmoney: 'MULTI-B-ON-OLD'\n");
      await runSync(t, root2, src2, ["--prev", "offline", "--mode", "online", "--no-mojang"], [], { UUID_SYNC_TEST_ABORT: "mid-write" });
      const st1 = stateOf(root2);
      t.check(st1.pending_write && st1.pending_write.startsWith("Alice|"), "第一次 mid-write 留下 Alice 单条写检查点");
      // 换序让 Bob 先写，再次 mid-write 留下 Bob 单条写检查点（Alice 已被检查点认出并清理）
      w(f2("usercache.json"), json([{ name: "Bob", uuid: B_ON }, { name: "Alice", uuid: A_ON }]));
      await runSync(t, root2, src2, ["--prev", "online", "--mode", "online", "--no-mojang"], [], { UUID_SYNC_TEST_ABORT: "mid-write" });
      const st2 = stateOf(root2);
      t.check(st2.pending_write && st2.pending_write.startsWith("Bob|"), "第二次 mid-write 留下 Bob 单条写检查点");
      const recOf = (st, name) => (st.pending_records || "").split(";").find((x) => x.startsWith(name + "|")) || "";
      const aliceRec = recOf(st1, "Alice");
      const bobRec = recOf(st2, "Bob");
      t.check(!!aliceRec && !!bobRec && !!st1.pending_write && !!st2.pending_write, "取得两条旧记录与两条写检查点");
      // 手工还原旧版把两条检查点用 ; 拼在同一行 pending_write 的状态
      w(f2(".deploy/uuid-sync.state"), `last_mode=online\npending_records=${aliceRec};${bobRec}\npending_write=${st1.pending_write};${st2.pending_write}\n`);
      rr = await runSync(t, root2, src2, ["--prev", "online", "--mode", "online", "--no-mojang"]);
      t.check(/检测到上次中断前已写入的检查点，继续：Bob/.test(rr.out) && /检测到上次中断前已写入的检查点，继续：Alice/.test(rr.out), "旧版分号拼接的多条 pending_write 逐条认出");
      t.check(!/保留正版侧：Alice|保留正版侧：Bob/.test(rr.out), "多写检查点不被误判成目标变化");
      t.eq(rt(f2(`plugins/Essentials/userdata/${A_ON}.yml`)), "last-account-name: Alice\nmoney: 'MULTI-A-OFF-ESS'\n", "多写检查点场景 Alice Essentials 续完");
      t.eq(rt(f2(`plugins/Essentials/userdata/${B_ON}.yml`)), "last-account-name: Bob\nmoney: 'MULTI-B-OFF-ESS'\n", "多写检查点场景 Bob Essentials 续完");
      st = stateOf(root2);
      t.eq(st.pending_names || "", "", "多写检查点续完后清空 pending");
      t.eq(st.pending_write || "", "", "多写检查点续完后清空 pending_write");

      // 3) 旧版 pending_target_stamps=名字:0 在完整切换里按未知哨兵走时间兜底，不覆盖较新正版共享数据
      const base3 = path.join(t.ctx.work, "uuid-sync-r7-legacy-zero-full");
      fs.rmSync(base3, { recursive: true, force: true });
      const root3 = path.join(base3, "root");
      const src3 = path.join(base3, "src");
      const f3 = (rel) => path.join(root3, rel);
      w(f3("server.properties"), "online-mode=true\nlevel-name=world\n");
      w(path.join(src3, "whitelist.txt"), "Alice\n");
      w(f3("usercache.json"), json([{ name: "Alice", uuid: A_ON }]));
      w(f3("plugins/MiniWorld/revives.yml"), `players:\n  ${A_OFF}:\n    name: Alice\n    revives: 1\n  ${A_ON}:\n    name: Alice\n    revives: 5\n`);
      setMtime(f3("plugins/MiniWorld/revives.yml"), "2026-12-01T00:00:00Z");
      const since3 = Date.parse("2026-12-15T00:00:00Z");
      w(f3(".deploy/uuid-sync.state"), `last_mode=online\npending_source=offline\npending_names=Alice\npending_rescue=0\npending_since=${since3}\npending_target_stamps=alice:0\n`);
      rr = await runSync(t, root3, src3, ["--prev", "offline", "--mode", "online", "--no-mojang"]);
      t.check(/完整切换跳过 Alice：无法判断正版侧数据时间/.test(rr.out), "旧版 0 哨兵完整切换走时间兜底并跳过无法判断的目标");
      const rev3 = rt(f3("plugins/MiniWorld/revives.yml"));
      t.check((rev3.match(/revives: 5/g) || []).length === 1, "旧版 0 哨兵不在完整切换里覆盖正版共享数据");
      t.eq(stateOf(root3).pending_names || "", "", "旧版 0 哨兵保留目标后清空 pending");

      // 4) 32 位无连字符 UUID 也参与掩码：其他玩家 32 位 UUID 迁移/替换不会误报共享文件变化
      const base4 = path.join(t.ctx.work, "uuid-sync-r7-compact-uuid");
      fs.rmSync(base4, { recursive: true, force: true });
      const root4 = path.join(base4, "root");
      const src4 = path.join(base4, "src");
      const f4 = (rel) => path.join(root4, rel);
      const A_ON_COMPACT = A_ON.replace(/-/g, "");
      const B_ON_COMPACT = B_ON.replace(/-/g, "");
      const P_ON_COMPACT = P_ON.replace(/-/g, "");
      w(f4("server.properties"), "online-mode=false\nlevel-name=world\n");
      w(path.join(src4, "whitelist.txt"), "Alice\n");
      w(f4("usercache.json"), json([{ name: "Alice", uuid: A_ON }]));
      w(f4(`world/players/data/${A_OFF}.dat`), "COMPACT-OFF-WORLD");
      w(f4(`plugins/Essentials/userdata/${A_OFF}.yml`), "last-account-name: Alice\nmoney: 'COMPACT-OFF-ESS'\n");
      w(f4(`world/players/data/${A_ON}.dat`), "COMPACT-ON-OLD");
      w(f4(`plugins/Essentials/userdata/${A_ON}.yml`), "last-account-name: Alice\nmoney: 'COMPACT-ON-OLD'\n");
      w(f4("plugins/AxGraves/data.json"), json([{ owner: A_ON_COMPACT, name: "Alice" }, { owner: B_ON_COMPACT, name: "Other" }]));
      fs.chmodSync(f4("plugins/Essentials/userdata"), 0o555);
      try {
        await runSync(t, root4, src4, ["--prev", "offline", "--mode", "online", "--no-mojang"]);
      } finally {
        fs.chmodSync(f4("plugins/Essentials/userdata"), 0o755);
      }
      w(f4("plugins/AxGraves/data.json"), json([{ owner: A_ON_COMPACT, name: "Alice" }, { owner: P_ON_COMPACT, name: "Other" }]));
      rr = await runSync(t, root4, src4, ["--prev", "online", "--mode", "online", "--no-mojang"]);
      t.check(!/共享文件在待重试后已有变化|pending 重试保留正版侧：Alice/.test(rr.out), "32 位 UUID 其他玩家替换被掩码，不误报 Alice 目标变化");
      t.eq(rt(f4(`plugins/Essentials/userdata/${A_ON}.yml`)), "last-account-name: Alice\nmoney: 'COMPACT-OFF-ESS'\n", "32 位 UUID 掩码场景正常续完 Essentials");
      t.eq(stateOf(root4).pending_names || "", "", "32 位 UUID 掩码场景清空 pending");
    }

    t.step("大小写变体：在线→离线用有数据的离线侧消歧，不跳过");
    {
      const base = path.join(t.ctx.work, "uuid-sync-case-variant");
      fs.rmSync(base, { recursive: true, force: true });
      const root = path.join(base, "root");
      const src = path.join(base, "src");
      const f = (rel) => path.join(root, rel);
      w(f("server.properties"), "online-mode=true\nlevel-name=world\n");
      w(f("usercache.json"), json([{ name: "Alice", uuid: A_ON }]));
      w(path.join(src, "whitelist.txt"), "Alice\n");
      w(f(`plugins/Essentials/userdata/${A_ON}.yml`), "last-account-name: alice\nmoney: '5.0'\n");
      w(f(`world/players/data/${A_ON}.dat`), "CASE-ONLINE-DAT");
      w(f(`world/players/data/${A_OFF_LOWER}.dat`), "CASE-LOWER-OFFLINE");
      const rr = await runSync(t, root, src, ["--prev", "online", "--mode", "offline", "--no-mojang"]);
      t.check(!/多个大小写写法/.test(rr.out) && !/多个离线 UUID 候选/.test(rr.out), "大小写变体不直接跳过");
      t.eq(rt(f(`world/players/data/${A_OFF_LOWER}.dat`)), "CASE-ONLINE-DAT", "正版数据同步到有数据的 alice 离线 UUID");
      t.check(!ex(f(`world/players/data/${A_OFF}.dat`)), "没有误写到 Alice（大写）的另一个离线 UUID");
      t.eq(rt(f(`plugins/Essentials/userdata/${A_OFF_LOWER}.yml`)), "last-account-name: alice\nmoney: '5.0'\n", "Essentials 同步到消歧后的离线 UUID");
      t.eq(stateOf(root).last_mode, "offline", "大小写消歧同步后状态正确");
    }

    t.step("prev=unknown 且 state.last_mode=offline：按状态补同步");
    {
      const base = path.join(t.ctx.work, "uuid-sync-state-unknown");
      fs.rmSync(base, { recursive: true, force: true });
      const root = path.join(base, "root");
      const src = path.join(base, "src");
      const f = (rel) => path.join(root, rel);
      w(f("server.properties"), "online-mode=true\nlevel-name=world\n");
      w(f("usercache.json"), json([{ name: "Alice", uuid: A_ON }]));
      w(path.join(src, "whitelist.txt"), "Alice\n");
      w(f(".deploy/uuid-sync.state"), "last_mode=offline\npending_source=\npending_names=\n");
      w(f(`world/players/data/${A_OFF}.dat`), "STATE-OFFLINE-DATA");
      setMtime(f(`world/players/data/${A_OFF}.dat`), "2026-12-01T00:00:00Z");
      w(f(`world/players/data/${A_ON}.dat`), "STATE-ONLINE-STALE");
      setMtime(f(`world/players/data/${A_ON}.dat`), "2026-12-02T00:00:00Z");
      const rr = await runSync(t, root, src, ["--prev", "unknown", "--mode", "online", "--no-mojang"]);
      t.check(/按上次同步状态/.test(rr.out), "prev=unknown 时根据 state.last_mode 判断切换");
      t.eq(rt(f(`world/players/data/${A_ON}.dat`)), "STATE-OFFLINE-DATA", "状态驱动的切换正常同步并覆盖旧正版文件");
      t.eq(rt(f(`world/players/data/${A_OFF}.dat`)), "STATE-OFFLINE-DATA", "状态驱动同步后离线源保留");
      t.eq(stateOf(root).last_mode, "online", "补同步后状态更新为 online");
    }

    t.step("模拟切换中断：旧 state + 同模式重启自动补完");
    {
      const base = path.join(t.ctx.work, "uuid-sync-interrupted");
      fs.rmSync(base, { recursive: true, force: true });
      const root = path.join(base, "root");
      const src = path.join(base, "src");
      const f = (rel) => path.join(root, rel);
      w(f("server.properties"), "online-mode=true\nlevel-name=world\n");
      w(f("usercache.json"), json([{ name: "Alice", uuid: A_ON }]));
      w(path.join(src, "whitelist.txt"), "Alice\n");
      w(f(".deploy/uuid-sync.state"), "last_mode=offline\npending_source=\npending_names=\n");
      w(f(`world/players/data/${A_OFF}.dat`), "INTERRUPT-OFFLINE-FULL");
      w(f(`plugins/Essentials/userdata/${A_OFF}.yml`), "last-account-name: Alice\nmoney: '77.0'\n");
      w(f(`world/players/data/${A_ON}.dat`), "INTERRUPT-PARTIAL");
      setMtime(f(`world/players/data/${A_ON}.dat`), "2026-12-05T00:00:00Z");
      const rr = await runSync(t, root, src, ["--prev", "online", "--mode", "online", "--no-mojang"]);
      t.check(/上次切换中断/.test(rr.out), "同模式重启发现上次切换未完成");
      t.eq(rt(f(`world/players/data/${A_ON}.dat`)), "INTERRUPT-OFFLINE-FULL", "中断后重新同步完整覆盖半截世界数据");
      t.eq(rt(f(`plugins/Essentials/userdata/${A_ON}.yml`)), "last-account-name: Alice\nmoney: '77.0'\n", "中断后补齐其他玩家数据");
      t.eq(stateOf(root).last_mode, "online", "补完后状态记录 online");
      const bks = backups(root);
      t.check(bks.length === 1 && rt(path.join(root, ".deploy", "uuid-sync-backup", bks[0], `world/players/data/${A_ON}.dat`)) === "INTERRUPT-PARTIAL", "中断重试前备份了半截目标文件");
    }

    t.step("level-name 含空格 + 正常切换无源数据不覆盖目标");
    {
      const base = path.join(t.ctx.work, "uuid-sync-level-space");
      fs.rmSync(base, { recursive: true, force: true });
      const root = path.join(base, "root");
      const src = path.join(base, "src");
      const f = (rel) => path.join(root, rel);
      w(f("server.properties"), "online-mode=false\nlevel-name=My World\n");
      w(f("usercache.json"), json([{ name: "Alice", uuid: A_ON }, { name: "Bob", uuid: B_ON }]));
      w(path.join(src, "whitelist.txt"), "Alice\nBob\n");
      w(f(`My World/players/data/${A_OFF}.dat`), "SPACED-WORLD-DATA");
      w(f(`My World/players/data/${B_ON}.dat`), "BOB-ONLINE-KEEP");
      const rr = await runSync(t, root, src, ["--prev", "offline", "--mode", "online", "--no-mojang"]);
      t.eq(rt(f(`My World/players/data/${A_ON}.dat`)), "SPACED-WORLD-DATA", "level-name 含空格的世界数据同步成功");
      t.eq(rt(f(`My World/players/data/${A_OFF}.dat`)), "SPACED-WORLD-DATA", "含空格世界源文件保留");
      t.eq(rt(f(`My World/players/data/${B_ON}.dat`)), "BOB-ONLINE-KEEP", "离线侧无源数据时不覆盖正版目标");
    }

    t.step("deploy.sh：读取旧 online-mode、调用 UuidSync、失败不阻断开服");
    const d1 = await setupDeploy(t, "deploy-uuid-online", { srcOnline: true, currentOnline: false });
    t.eq(d1.r.code, 0, "deploy.sh 退出码 0");
    t.check(/检查正版\/离线 UUID 玩家数据同步（offline -> online）/.test(d1.r.out), "deploy.sh 检测到 offline -> online");
    t.check(/\[UUID同步\]/.test(d1.r.out), "deploy.sh 实际执行了 UuidSync");
    t.eq(stateOf(d1.dep).last_mode, "online", "deploy.sh 后状态 last_mode=online");

    const d2 = await setupDeploy(t, "deploy-uuid-reverse", { srcOnline: false, currentOnline: true });
    w(path.join(d2.dep, ".deploy", "uuid-sync.state"), "last_mode=online\npending_source=\npending_names=\n");
    // 重新跑一次（上面的 setupDeploy 已跑过一遍；重写状态后再验证反向检测）
    const fake2 = path.join(d2.dep, "fake-java.sh");
    const d2src = path.join(d2.dep, ".deploy", "src");
    fs.writeFileSync(path.join(d2.dep, "server.properties"), "online-mode=true\nlevel-name=world\n");
    fs.writeFileSync(path.join(d2.dep, ".deploy", "uuid-sync.state"), "last_mode=online\npending_source=\npending_names=\n");
    const r2 = await run("sh", [path.join(d2src, "deploy.sh"), d2src], {
      cwd: d2.dep, env: { JAVA: fake2, SERVER_MEMORY: "4096" }, timeout: 120000,
    });
    t.trace(`deploy 反向重跑:\n${r2.out}`);
    t.eq(r2.code, 0, "deploy.sh 反向退出码 0");
    t.check(/检查正版\/离线 UUID 玩家数据同步（online -> offline）/.test(r2.out), "deploy.sh 检测到 online -> offline");
    t.check(/正版 → 离线/.test(r2.out), "UuidSync 接收到正确的旧/新模式");
    t.eq(stateOf(d2.dep).last_mode, "offline", "deploy.sh 后状态 last_mode=offline");

    const d3 = await setupDeploy(t, "deploy-uuid-badjat", { srcOnline: true, currentOnline: false, corruptJar: true });
    t.eq(d3.r.code, 0, "插件 jar 异常时 deploy.sh 仍然退出 0");
    t.check(/UUID 同步程序运行失败/.test(d3.r.out) && /继续开服/.test(d3.r.out), "deploy.sh 打印跳过提示并继续开服");

    const d4 = await setupDeploy(t, "deploy-uuid-unknown", { srcOnline: true, currentOnline: false });
    const d4src = path.join(d4.dep, ".deploy", "src");
    w(path.join(d4.dep, "server.properties"), "level-name=world\n");
    w(path.join(d4.dep, ".deploy", "uuid-sync.state"), "last_mode=offline\npending_source=\npending_names=\n");
    w(path.join(d4.dep, "usercache.json"), json([{ name: "Alice", uuid: A_ON }]));
    w(path.join(d4.dep, "world/players/data", `${A_OFF}.dat`), "DEPLOY-UNKNOWN-OFFLINE");
    const r4 = await run("sh", [path.join(d4src, "deploy.sh"), d4src], {
      cwd: d4.dep, env: { JAVA: path.join(d4.dep, "fake-java.sh"), SERVER_MEMORY: "4096" }, timeout: 120000,
    });
    t.trace(`deploy unknown 重跑:\n${r4.out}`);
    t.eq(r4.code, 0, "deploy.sh 缺 online-mode 时仍退出 0");
    t.check(/检查正版\/离线 UUID 玩家数据同步（unknown -> online）/.test(r4.out), "deploy.sh 读到缺省旧模式为 unknown");
    t.check(/按上次同步状态/.test(r4.out), "UuidSync 用 state.last_mode 补完切换");
    t.eq(rt(path.join(d4.dep, `world/players/data/${A_ON}.dat`)), "DEPLOY-UNKNOWN-OFFLINE", "deploy.sh + prev=unknown 正确同步离线数据到正版");
    t.eq(stateOf(d4.dep).last_mode, "online", "deploy.sh 缺省旧模式补完后状态正确");

    const emptyZip = Buffer.from([0x50, 0x4b, 0x05, 0x06, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0]);
    w(path.join(d4.dep, "libraries/org/xerial/sqlite-jdbc/3.9.0/sqlite-jdbc-3.9.0.jar"), emptyZip);
    w(path.join(d4.dep, "libraries/org/xerial/sqlite-jdbc/3.10.0/sqlite-jdbc-3.10.0.jar"), emptyZip);
    fs.rmSync(path.join(d4.dep, "fake-java.log"), { force: true });
    const r5 = await run("sh", [path.join(d4src, "deploy.sh"), d4src], {
      cwd: d4.dep, env: { JAVA: path.join(d4.dep, "fake-java.sh"), SERVER_MEMORY: "4096" }, timeout: 120000,
    });
    t.eq(r5.code, 0, "deploy.sh 多版本 JDBC jar 时仍退出 0");
    const syncArgs = rt(path.join(d4.dep, "fake-java.log")).split(/\r?\n/).filter((l) => l.includes("site.zefx.jianghu.UuidSync")).pop() || "";
    t.check(syncArgs.includes("sqlite-jdbc-3.10.0.jar") && !syncArgs.includes("sqlite-jdbc-3.9.0.jar"), "deploy.sh 按版本号选最新 JDBC jar（不会字典序选到 3.9.0）");

    t.step("可选：GSit SQLite 数据库迁移");
    const libs = path.join(t.server.dir, "libraries");
    const sqliteJar = findJar(libs, "sqlite-jdbc");
    const slf4jJar = findJar(libs, "slf4j-api");
    if (!sqliteJar) {
      t.note("没找到 sqlite-jdbc jar，跳过 SQLite 测试");
    } else {
      const sbase = path.join(t.ctx.work, "uuid-sync-sqlite");
      fs.rmSync(sbase, { recursive: true, force: true });
      const sroot = path.join(sbase, "root");
      const ssrc = path.join(sbase, "src");
      const sf = (rel) => path.join(sroot, rel);
      w(sf("server.properties"), "online-mode=false\n");
      w(path.join(ssrc, "whitelist.txt"), "Alice\n");
      w(sf("usercache.json"), json([{ name: "Alice", uuid: A_ON }]));
      const db = sf("plugins/GSit/data/data.db");
      w(db, "");
      const py = `import sqlite3,sys\np,s,d=sys.argv[1:4]\nc=sqlite3.connect(p)\nfor t in ("gsit_sit_toggle","gsit_player_toggle","gsit_crawl_toggle"): c.execute(f"CREATE TABLE {t} (uuid TEXT)")\nc.execute("INSERT INTO gsit_sit_toggle VALUES (?)",(s,))\nc.execute("INSERT INTO gsit_player_toggle VALUES (?)",(s,))\nc.execute("INSERT INTO gsit_player_toggle VALUES (?)",(d,))\nc.execute("INSERT INTO gsit_crawl_toggle VALUES (?)",("${OTHER}",))\nc.commit()\n`;
      const pr = await run("python3", ["-c", py, db, A_OFF, A_ON], { timeout: 30000 });
      if (pr.code !== 0) {
        t.note("python3 sqlite3 建夹具失败，跳过 SQLite 测试：" + pr.out.slice(0, 200));
      } else {
        // 建库完成后放一个回滚日志伴随文件（模拟崩溃残留），备份必须一起收走
        w(db + "-journal", "SQLITE-ROLLBACK-JOURNAL-SIDECAR");
        r = await runSync(t, sroot, ssrc, ["--prev", "offline", "--mode", "online", "--no-mojang"], [sqliteJar, slf4jJar]);
        t.check(/GSit 数据库/.test(r.out), "执行了 GSit 数据库迁移");
        const q = `import sqlite3,sys,json\nc=sqlite3.connect(sys.argv[1])\nprint(json.dumps({t:c.execute(f"SELECT uuid FROM {t} ORDER BY uuid").fetchall() for t in ("gsit_sit_toggle","gsit_player_toggle","gsit_crawl_toggle")}))\n`;
        const qr = await run("python3", ["-c", q, db], { timeout: 30000 });
        const rows = JSON.parse(qr.out.trim().split("\n").pop());
        t.eq(JSON.stringify(rows.gsit_sit_toggle), JSON.stringify([[A_ON]]), "GSit 无目标行时旧行改为新 UUID");
        t.eq(JSON.stringify(rows.gsit_player_toggle), JSON.stringify([[A_ON]]), "GSit 目标已存在时删除重复旧行、保留目标行");
        t.eq(JSON.stringify(rows.gsit_crawl_toggle), JSON.stringify([[OTHER]]), "GSit 无关玩家不变");
        const sbk = backups(sroot);
        t.check(sbk.length === 1 && ex(path.join(sroot, ".deploy", "uuid-sync-backup", sbk[0], "plugins/GSit/data/data.db")), "GSit 数据库迁移前已备份");
        t.check(ex(path.join(sroot, ".deploy", "uuid-sync-backup", sbk[0], "plugins/GSit/data/data.db-journal")), "GSit 回滚日志 data.db-journal 伴随文件也一并备份");
      }
    }

    t.step("可选：CoreProtect DuckDB 数据库迁移");
    const duckJar = findJar(libs, "duckdb_jdbc");
    if (!duckJar) {
      t.note("没找到 duckdb_jdbc jar，跳过 DuckDB 测试");
    } else {
      const dbase = path.join(t.ctx.work, "uuid-sync-duckdb");
      fs.rmSync(dbase, { recursive: true, force: true });
      const droot = path.join(dbase, "root");
      const dsrc = path.join(dbase, "src");
      const df = (rel) => path.join(droot, rel);
      w(df("server.properties"), "online-mode=false\n");
      w(path.join(dsrc, "whitelist.txt"), "Alice\nBob\n");
      w(df("usercache.json"), json([{ name: "Alice", uuid: A_ON }, { name: "Bob", uuid: B_ON }]));
      const db = df("plugins/CoreProtect/database.duckdb");
      fs.mkdirSync(path.dirname(db), { recursive: true });
      const mkJava = path.join(dbase, "MakeDuck.java");
      w(mkJava, `import java.sql.*;
public class MakeDuck {
  public static void main(String[] a) throws Exception {
    try (Connection c = DriverManager.getConnection("jdbc:duckdb:" + a[0]); Statement s = c.createStatement()) {
      s.execute("CREATE TABLE co_user (rowid INTEGER, time INTEGER, user VARCHAR, uuid VARCHAR)");
      s.execute("CREATE TABLE co_block (rowid BIGINT, time INTEGER, user INTEGER, action TINYINT)");
      s.execute("CREATE TABLE co_chat (rowid BIGINT, user INTEGER, message VARCHAR)");
      s.execute("CREATE TABLE co_username_log (rowid INTEGER, time INTEGER, uuid VARCHAR, user VARCHAR)");
      s.execute("CREATE TABLE co_entity_spawn (rowid INTEGER, time INTEGER, uuid VARCHAR)");
      s.execute("INSERT INTO co_user VALUES (1,1,'Alice','" + a[1] + "'),(2,2,'Alice','" + a[2] + "')");
      s.execute("INSERT INTO co_block VALUES (10,1,1,0),(11,1,2,0)");
      s.execute("INSERT INTO co_chat VALUES (20,1,'hi')");
      s.execute("INSERT INTO co_username_log VALUES (30,1,'" + a[1] + "','Alice')");
      s.execute("INSERT INTO co_entity_spawn VALUES (40,1,'" + a[1] + "')");
      s.execute("INSERT INTO co_user VALUES (3,3,'Bob','" + a[3] + "')");
      s.execute("INSERT INTO co_username_log VALUES (31,1,'" + a[3] + "','Bob')");
      s.execute("INSERT INTO co_entity_spawn VALUES (41,1,'" + a[3] + "')");
    }
  }
}
`);
      const dcp = [duckJar, slf4jJar].filter(Boolean).join(path.delimiter);
      const mk = await run(javaBin(), ["-cp", dcp, mkJava, db, A_OFF, A_ON, B_OFF], { timeout: 90000 });
      if (mk.code !== 0) {
        t.note("DuckDB 夹具创建失败，跳过 DuckDB 测试：" + mk.out.slice(-300));
      } else {
        r = await runSync(t, droot, dsrc, ["--prev", "offline", "--mode", "online", "--no-mojang"], [duckJar, slf4jJar]);
        t.check(/CoreProtect 数据库/.test(r.out), "执行了 CoreProtect 数据库迁移");
        const ckJava = path.join(dbase, "CheckDuck.java");
        w(ckJava, `import java.sql.*;
public class CheckDuck {
  public static void main(String[] a) throws Exception {
    try (Connection c = DriverManager.getConnection("jdbc:duckdb:" + a[0]); Statement s = c.createStatement()) {
      String[][] qs = {{"user","SELECT rowid || ':' || user || ':' || uuid FROM co_user ORDER BY rowid"},
        {"block","SELECT rowid || ':' || user FROM co_block ORDER BY rowid"},
        {"chat","SELECT rowid || ':' || user FROM co_chat ORDER BY rowid"},
        {"log","SELECT rowid || ':' || uuid FROM co_username_log ORDER BY rowid"},
        {"spawn","SELECT rowid || ':' || uuid FROM co_entity_spawn ORDER BY rowid"}};
      for (String[] q : qs) {
        StringBuilder sb = new StringBuilder(q[0] + "=");
        try (ResultSet r = s.executeQuery(q[1])) { while (r.next()) sb.append(r.getString(1)).append(";"); }
        System.out.println(sb);
      }
    }
  }
}
`);
        const ck = await run(javaBin(), ["-cp", dcp, ckJava, db], { timeout: 90000 });
        t.eq(ck.code, 0, "DuckDB 检查脚本运行成功");
        t.trace(ck.out);
        t.check(ck.out.includes(`user=2:Alice:${A_ON};3:Bob:${B_ON};`), "co_user：目标已有行时合并到目标、无目标行时改 uuid");
        t.check(ck.out.includes("block=10:2;11:2;"), "co_block 的 user 指向目标行");
        t.check(ck.out.includes("chat=20:2;"), "co_chat 的 user 指向目标行");
        t.check(ck.out.includes(`log=30:${A_ON};31:${B_ON};`), "co_username_log.uuid 替换");
        t.check(ck.out.includes(`spawn=40:${A_ON};41:${B_ON};`), "co_entity_spawn.uuid 替换");
        const dbk = backups(droot);
        t.check(dbk.length === 1 && ex(path.join(droot, ".deploy", "uuid-sync-backup", dbk[0], "plugins/CoreProtect/database.duckdb")), "DuckDB 在打开写连接前已备份");
      }
    }
  },
};
