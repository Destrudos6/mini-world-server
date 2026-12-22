// 文化村庄 WP4：守村战手动开战与标记、参与者与胜利、超时失败扣进度、中止、自动预警开战、持久化与纯 Java 完整性检查。
import fs from "node:fs";
import path from "node:path";
import { offlineUuid, sleep, run } from "../harness/util.mjs";
import { adminOn, resetPlayer, arena, tp, resetWorld, waitWebPlayer } from "./_lib.mjs";

const X = 300, Y = 64, Z = 300;
const VID = "norman-1";

function kvAfter(line, tag) {
  const i = line.indexOf(tag);
  if (i < 0) return {};
  const out = {};
  for (const tok of line.slice(i + tag.length).trim().split(/\s+/)) {
    const j = tok.indexOf("=");
    if (j > 0) {
      const v = tok.slice(j + 1);
      out[tok.slice(0, j)] = /^-?\d+$/.test(v) ? Number(v) : v;
    }
  }
  return out;
}

async function vi(t, id = VID) {
  const line = await t.server.cmd(`uitest village info ${id}`, /VILLAGE id=/, 8000);
  return kvAfter(line, "VILLAGE ");
}

async function ventities(t, id = VID) {
  const line = await t.server.cmd(`uitest village entities ${id}`, /VILLAGE-ENTITIES id=/, 8000);
  return kvAfter(line, "VILLAGE-ENTITIES ");
}

async function vplayer(t, name, id = VID) {
  const line = await t.server.cmd(`uitest village player ${name} ${id}`, /VILLAGE-PLAYER name=/, 8000);
  return kvAfter(line, "VILLAGE-PLAYER ");
}

// 击杀敌对怪时插件按概率给打怪金币（僵尸平均 0.2 枚），动作栏用「+N 金币」提示；守村战测试要把它和胜利奖励分开算
function killCoinBonus(p, since) {
  let sum = 0;
  for (const m of p.msgs.slice(since)) {
    if (m.kind !== "bar") continue;
    const mm = m.text.trim().match(/^\+(\d+) 金币/);
    if (mm) sum += Number(mm[1]);
  }
  return sum;
}

async function waitCoins(t, name, expected, timeout = 20000) {
  const t0 = Date.now();
  let last = null;
  while (Date.now() - t0 < timeout) {
    const w = await t.worker.player(name);
    if (w && w.coins === expected) {
      const vp = await vplayer(t, name);
      last = { worker: w.coins, cache: vp.coins, pending: vp.pendingCoins };
      if (vp.coins === expected && (vp.pendingCoins ?? 0) === 0) return vp;
    } else {
      last = { worker: w ? w.coins : null };
    }
    await sleep(350);
  }
  throw new Error(`${name} 金币没到 ${expected}，最近：${JSON.stringify(last)}`);
}

async function clickInv(p, item, shift = false) {
  const w = p.bot.currentWindow;
  if (!w) throw new Error(`${p.name} 没有打开界面，不能点背包里的 ${item}`);
  const start = w.inventoryStart ?? 54;
  let raw = -1;
  for (let i = start; i < w.slots.length; i++) {
    const it = w.slots[i];
    if (it && it.name === item && it.count > 0) { raw = i; break; }
  }
  if (raw < 0) {
    const have = w.slots.slice(start).filter(Boolean).map((x) => `${x.name}×${x.count}`).join("、") || "空";
    throw new Error(`${p.name} 背包里找不到 ${item}（当前背包：${have}）`);
  }
  p.ctx.trace(`${p.name} 点背包第 ${raw} 格（${item}，count=${w.slots[raw].count}${shift ? "，Shift" : ""}）`);
  await p.bot.clickWindow(raw, 0, shift ? 1 : 0);
  await sleep(700);
}

async function give(t, name, item, n) {
  await t.server.cmd(`minecraft:give ${name} minecraft:${item} ${n}`);
  await sleep(300);
}

async function closeWait(p) {
  p.closeWindow();
  await sleep(350);
}

async function openDonate(p, id = VID) {
  await closeWait(p);
  p.cmd(`jh village panel ${id}`);
  await p.waitWindow(/^村庄 · /);
  await p.click(/^捐赠材料$/);
  return p.waitWindow(/^捐赠 · 当前项目$/);
}

async function landAt(t, bot, x, y, z) {
  await tp(t, bot, x, y, z);
  for (let i = 0; i < 15; i++) {
    if (Math.abs(bot.pos.y - (y - 1)) < 0.6) return;
    await sleep(200);
  }
}

function allJars(root) {
  const out = [];
  for (const e of fs.readdirSync(root, { withFileTypes: true })) {
    const p = path.join(root, e.name);
    if (e.isDirectory()) out.push(...allJars(p));
    else if (e.name.endsWith(".jar")) out.push(p);
  }
  return out;
}

export default {
  title: "文化村庄守村战：开战、胜利、超时失败扣进度、中止、自动预警、持久化与数据检查",
  timeout: 420000,
  async run(t) {
    const p = await t.bot("TestPlayer");
    const h = await t.bot("Hachimew", { acceptPack: true });
    await resetPlayer(t, "TestPlayer");
    await resetPlayer(t, "Hachimew");
    await adminOn(t, h);
    await arena(t, X, Y, Z, 30, "stone", 28);
    await landAt(t, h, X + 0.5, Y + 1, Z + 0.5);
    await waitWebPlayer(t, "TestPlayer");
    await waitWebPlayer(t, "Hachimew");
    await t.worker.admin("coins", "TestPlayer", 100, "set");
    await t.worker.admin("coins", "Hachimew", 100, "set");

    let m = h.mark();
    h.cmd("jh village place norman");
    await h.waitWindow(/^在脚下建立诺曼文化村庄？$/);
    await h.click(/^确定$/);
    await h.waitMsg(/已建立文化村庄「橡木渡」（norman-1）/, 8000, m);
    await sleep(600);
    m = p.mark();
    await tp(t, p, X + 0.5, Y + 1, Z + 6.5);
    await p.waitMsg(/发现了文化村庄「橡木渡」/, 6000, m);
    await waitCoins(t, "TestPlayer", 100);

    // 预捐 12 个圆石留在当前阶段，用于验证失败时扣 20% 进度
    await give(t, "TestPlayer", "cobblestone", 12);
    await p.waitItem(/cobblestone/i);
    await openDonate(p);
    await clickInv(p, "cobblestone", true);
    await p.waitWindow(/^捐赠 · 当前项目$/);
    t.check(!!p.findSlot(/^圆石 12\/24$/), `预捐 12 圆石留在阶段 0（${p.slots().map((s) => s.name).join("、")}）`);
    await closeWait(p);

    // ---------- 1. 初始状态 ----------
    t.step("初始状态：村长 1、守卫 2、无盗匪；siege=0，下次守村战在 day+5");
    let ent = await ventities(t);
    t.check(ent.elder === 1 && ent.guards === 2 && ent.raiders === 0 && ent.raidersTagged === 0,
      `初始实体 elder=1 guards=2 raiders=0 raidersTagged=0（${JSON.stringify(ent)}）`);
    let v = await vi(t);
    t.eq(v.siege, 0, "初始 siege=0");
    t.eq(v.nextSiege, v.day + 5, "初始下次守村战 = 放置日 + 5");

    // ---------- 2. 手动开战 + 标记 ----------
    t.step("手动开战：广播袭击，生成 4 只带村庄/角色标记的盗匪，siege=1");
    const startHMark = h.mark();
    await t.server.cmd("jh village siege norman-1 start 60", /已开始守村战/, 8000);
    const startBroadcast = await h.waitMsg(/盗匪开始袭击「橡木渡」/, 6000, startHMark);
    t.check(/盗匪/.test(startBroadcast.text) && /袭击/.test(startBroadcast.text),
      `开战广播含盗匪/袭击（${startBroadcast.text}）`);
    await sleep(300);
    ent = await ventities(t);
    t.check(ent.raiders === 4 && ent.raidersTagged === 4,
      `开战后 4 只盗匪且都有村庄标记（${JSON.stringify(ent)}）`);
    v = await vi(t);
    t.check(v.siege === 1 && v.raiders === 4, `vi siege=1 raiders=4（${JSON.stringify(v)}）`);
    // 等 SiegeMobs 至少扫一轮（约 2 秒），确认守村战盗匪没被收编成攻城工具怪
    await sleep(2300);
    const zPick = await t.server.cmd(
      `minecraft:data get entity @e[type=zombie,x=${X},y=${Y},z=${Z},distance=..80,nbt={BukkitValues:{"miniworld:village_role":"raider"}},limit=1] CanPickUpLoot`,
      /has the following entity data|No entity|Found no elements/, 8000).catch((e) => String(e));
    t.check(/0b/.test(zPick), `守村战僵尸盗匪 CanPickUpLoot 保持 false（${zPick}）`);
    const sPick = await t.server.cmd(
      `minecraft:data get entity @e[type=skeleton,x=${X},y=${Y},z=${Z},distance=..80,nbt={BukkitValues:{"miniworld:village_role":"raider"}},limit=1] CanPickUpLoot`,
      /has the following entity data|No entity|Found no elements/, 8000).catch((e) => String(e));
    t.check(/0b/.test(sPick), `守村战骷髅盗匪 CanPickUpLoot 保持 false（${sPick}）`);
    const zNbt = await t.server.cmd(
      `minecraft:data get entity @e[type=zombie,x=${X},y=${Y},z=${Z},distance=..80,nbt={BukkitValues:{"miniworld:village_role":"raider"}},limit=1] BukkitValues`,
      /has the following entity data|No entity|Found no elements/, 8000).catch((e) => String(e));
    t.check(/raider/.test(zNbt) && !/siege_tool/.test(zNbt),
      `守村战僵尸盗匪带村庄角色且未被 SiegeMobs 标记 siege_tool（${zNbt}）`);
    const sNbt = await t.server.cmd(
      `minecraft:data get entity @e[type=skeleton,x=${X},y=${Y},z=${Z},distance=..80,nbt={BukkitValues:{"miniworld:village_role":"raider"}},limit=1] BukkitValues`,
      /has the following entity data|No entity|Found no elements/, 8000).catch((e) => String(e));
    t.check(/raider/.test(sNbt) && !/siege_tool/.test(sNbt),
      `守村战骷髅盗匪带村庄角色且未被 SiegeMobs 标记 siege_tool（${sNbt}）`);

    // ---------- 3. 参与者与胜利 ----------
    t.step("参与者与胜利：伤害盗匪记录参与者，清完后广播守住了、声望/金币 +15、nextSiege 重置");
    await tp(t, p, X + 12.5, Y + 1, Z + 12.5);
    const repBeforeWin = (await vplayer(t, "TestPlayer")).rep;
    const chronicleBeforeWin = (await vi(t)).chronicle;
    await t.server.cmd("minecraft:execute at TestPlayer run minecraft:damage @e[type=zombie,limit=1,sort=nearest] 1 minecraft:player_attack by TestPlayer");
    await sleep(250);
    const winHMark = h.mark();
    const winPMark = p.mark();
    await t.server.cmd("minecraft:kill @e[type=zombie]", /Killed|No entity/, 6000).catch(() => {});
    await t.server.cmd("minecraft:kill @e[type=skeleton]", /Killed|No entity/, 6000).catch(() => {});
    const winBroadcast = await h.waitMsg(/守住了！参与者：.*TestPlayer/, 12000, winHMark);
    t.check(/守住了/.test(winBroadcast.text) && /TestPlayer/.test(winBroadcast.text),
      `胜利广播含守住了和参与者 TestPlayer（${winBroadcast.text}）`);
    await p.waitMsg(/守村战胜利！声望 \+15，金币 \+15/, 8000, winPMark);
    await sleep(300);
    let pv = await vplayer(t, "TestPlayer");
    t.eq(pv.rep, repBeforeWin + 15, "守村战胜利参与者声望 +15");
    const killCoins = killCoinBonus(p, winPMark);
    const coinsAfterWin = 115 + killCoins;
    await waitCoins(t, "TestPlayer", coinsAfterWin);
    v = await vi(t);
    t.check(v.siege === 0 && v.raiders === 0 && v.nextSiege === v.day + 5,
      `胜利后 siege=0 raiders=0 nextSiege=day+5（${JSON.stringify(v)}）`);
    t.eq(v.chronicle, chronicleBeforeWin + 1, "胜利写 1 条编年史");
    ent = await ventities(t);
    t.check(ent.raiders === 0 && ent.raidersTagged === 0, `胜利后场上无盗匪标记实体（${JSON.stringify(ent)}）`);
    const leftMobs = await t.server.cmd(
      `minecraft:execute in minecraft:overworld if entity @e[type=zombie,x=${X},y=${Y},z=${Z},distance=..80]`,
      /Test passed|Test failed/, 6000).catch(() => "");
    t.check(/Test failed/.test(leftMobs), "胜利后附近没有僵尸残留");

    // ---------- 4. 超时失败扣进度 ----------
    t.step("超时失败：不杀盗匪等 3 秒，广播失利，当前阶段圆石进度 12 → 9，参与者无奖励、不扣声望");
    const repBeforeFail = (await vplayer(t, "TestPlayer")).rep;
    const chronBeforeFail = (await vi(t)).chronicle;
    const failHMark = h.mark();
    const failPMark = p.mark();
    await t.server.cmd("jh village siege norman-1 start 3", /已开始守村战/, 8000);
    const chronAfterStart = (await vi(t)).chronicle;
    await sleep(300);
    await t.server.cmd("minecraft:execute at TestPlayer run minecraft:damage @e[type=zombie,limit=1,sort=nearest] 1 minecraft:player_attack by TestPlayer").catch(() => {});
    const failBroadcast = await h.waitMsg(/守村战失利.*建设进度受损/, 12000, failHMark);
    t.check(/失利/.test(failBroadcast.text) && /建设进度受损/.test(failBroadcast.text),
      `失败广播含失利/建设进度受损（${failBroadcast.text}）`);
    await p.waitMsg(/守村战失利，村庄建设进度受损/, 6000, failPMark);
    await sleep(1200);
    v = await vi(t);
    t.check(v.siege === 0 && v.raiders === 0, `失败后 siege=0 raiders=0（${JSON.stringify(v)}）`);
    t.eq(v.stage, 0, "失败后阶段仍为 0");
    t.eq(v.nextSiege, v.day + 5, "失败后下次守村战仍是 day+5");
    t.eq(chronAfterStart, chronBeforeFail + 1, "开战写 1 条编年史");
    t.eq(v.chronicle, chronAfterStart + 1, "失败再写 1 条编年史");
    pv = await vplayer(t, "TestPlayer");
    t.eq(pv.rep, repBeforeFail, "失败不扣声望也不奖励参与者声望");
    await waitCoins(t, "TestPlayer", coinsAfterWin);
    await openDonate(p);
    t.check(!!p.findSlot(/^圆石 9\/24$/),
      `失败后圆石进度 12 - max(1,ceil(12*0.2)) = 9（${p.slots().map((s) => s.name).join("、")}）`);
    await closeWait(p);
    await sleep(1200);
    const villagesYmlAfterFail = fs.readFileSync(t.server.file("plugins/MiniWorld/villages.yml"), "utf8");
    t.check(/失利/.test(villagesYmlAfterFail), "villages.yml 编年史落盘含失利记录");

    // ---------- 5. 中止 ----------
    t.step("中止：start 60 后立刻 end，盗匪清掉、无奖惩、进度不变、无胜负广播");
    const repBeforeAbort = (await vplayer(t, "TestPlayer")).rep;
    const abHMark = h.mark();
    await t.server.cmd("jh village siege norman-1 start 60", /已开始守村战/, 8000);
    await sleep(350);
    ent = await ventities(t);
    t.check(ent.raiders === 4 && ent.raidersTagged === 4, `中止前盗匪已生成 4 只（${JSON.stringify(ent)}）`);
    await t.server.cmd("jh village siege norman-1 end", /已结束守村战/, 8000);
    await sleep(800);
    const abMsgs = h.msgs.slice(abHMark).map((x) => x.text).join(" | ");
    t.check(!/守住了|失利/.test(abMsgs), `中止没有胜利/失败广播（${abMsgs}）`);
    ent = await ventities(t);
    t.check(ent.raiders === 0 && ent.raidersTagged === 0, `中止后盗匪实体清掉（${JSON.stringify(ent)}）`);
    v = await vi(t);
    t.check(v.siege === 0 && v.raiders === 0 && v.nextSiege === v.day + 5,
      `中止后 siege=0 nextSiege=day+5（${JSON.stringify(v)}）`);
    pv = await vplayer(t, "TestPlayer");
    t.eq(pv.rep, repBeforeAbort, "中止不奖励也不扣声望");
    await waitCoins(t, "TestPlayer", coinsAfterWin);
    await openDonate(p);
    t.check(!!p.findSlot(/^圆石 9\/24$/), "中止不改变建设进度（圆石仍 9/24）");
    await closeWait(p);

    // ---------- 6. 自动触发（测试服 warning-seconds=2） ----------
    t.step("自动触发：schedule 0 后玩家在村内，预警约 2 秒后自动开战并生成盗匪");
    await tp(t, p, X + 0.5, Y + 1, Z + 3.5);
    const autoHMark = h.mark();
    await t.server.cmd("jh village schedule norman-1 0", /下次守村战已改到/, 8000);
    v = await vi(t);
    t.eq(v.nextSiege, v.day, "schedule 0 把 next-day 改到今天");
    const warnMsg = await h.waitMsg(/警报：盗匪将在 2 秒后袭击「橡木渡」/, 12000, autoHMark);
    t.check(/警报/.test(warnMsg.text) && /橡木渡/.test(warnMsg.text), `收到预警广播（${warnMsg.text}）`);
    const attackMsg = await h.waitMsg(/盗匪开始袭击「橡木渡」/, 12000, autoHMark);
    t.check(/清完盗匪/.test(attackMsg.text), `预警结束后自动开战（${attackMsg.text}）`);
    await sleep(400);
    v = await vi(t);
    t.check(v.siege === 1, `自动开战后 siege=1（${JSON.stringify(v)}）`);
    ent = await ventities(t);
    t.check(ent.raiders === 4 && ent.raidersTagged === 4,
      `自动开战后盗匪已生成 4 只（${JSON.stringify(ent)}）`);
    await t.server.cmd("jh village siege norman-1 end", /已结束守村战/, 8000);
    await sleep(600);
    v = await vi(t);
    t.check(v.siege === 0 && v.raiders === 0, `自动开战结束后 siege=0 raiders=0（${JSON.stringify(v)}）`);
    ent = await ventities(t);
    t.check(ent.raiders === 0 && ent.raidersTagged === 0, `自动开战结束后无盗匪残留（${JSON.stringify(ent)}）`);

    // ---------- 7. 持久化 ----------
    t.step("持久化：villages.yml 含 siege/board/elder/guards/chronicle，village-players.yml 有玩家与 UUID，无 .tmp");
    await sleep(1500);
    const villagesYml = fs.readFileSync(t.server.file("plugins/MiniWorld/villages.yml"), "utf8");
    const playersYml = fs.readFileSync(t.server.file("plugins/MiniWorld/village-players.yml"), "utf8");
    t.check(/siege:/.test(villagesYml) && /next-day:/.test(villagesYml) && /active: false/.test(villagesYml),
      "villages.yml 含 siege:/next-day:/active: false");
    t.check(/board:/.test(villagesYml) && /elder:/.test(villagesYml) && /guards:/.test(villagesYml)
      && /chronicle:/.test(villagesYml), "villages.yml 含 board:/elder:/guards:/chronicle:");
    t.check(/players:/.test(playersYml) && playersYml.toLowerCase().includes(offlineUuid("TestPlayer")),
      "village-players.yml 含 players: 与 TestPlayer 的离线 UUID");
    const dir = t.server.file("plugins/MiniWorld");
    t.check(!fs.readdirSync(dir).some((f) => f.endsWith(".tmp")), "插件数据目录没有 .tmp 残留");

    // ---------- 8. 纯 Java 检查 VillageCheck ----------
    t.step("纯 Java VillageCheck：lintAll 为空，7 文化 × 4 项目 × 3 阶段、特产/称号/收购/委托/守村战数据完整");
    {
      const libs = path.join(t.server.dir, "libraries");
      const cp = [t.ctx.pluginJar, ...allJars(libs)].join(path.delimiter);
      const dir2 = path.join(t.ctx.work, "villagecheck");
      const src = path.join(dir2, "src", "site", "zefx", "jianghu", "VillageCheck.java");
      const classes = path.join(dir2, "classes");
      fs.mkdirSync(path.dirname(src), { recursive: true });
      fs.writeFileSync(src, `package site.zefx.jianghu;
import org.bukkit.Material;
import org.bukkit.event.EventHandler;
import org.bukkit.event.entity.EntityRemoveEvent;
import org.bukkit.event.player.PlayerItemConsumeEvent;
import org.bukkit.event.world.EntitiesLoadEvent;
import java.io.InputStream;
import java.lang.reflect.Method;
import java.nio.charset.StandardCharsets;
import java.util.*;
public class VillageCheck {
  static int bad = 0;
  static void check(boolean ok, String msg) {
    if (!ok) { System.out.println("FAIL " + msg); bad++; }
    else System.out.println("OK " + msg);
  }
  static boolean blank(String s) { return s == null || s.trim().isEmpty(); }
  public static void main(String[] args) throws Exception {
    List<String> errs = VillageBlueprints.lintAll();
    check(errs.isEmpty(), "lintAll empty" + (errs.isEmpty() ? "" : " " + errs));
    VillageCulture[] cs = VillageCulture.values();
    check(cs.length == 7, "7 cultures");
    int projCount = 0, stageCount = 0, goodTotal = 0, edibleTotal = 0, acceptTotal = 0;
    for (VillageCulture c : cs) {
      check(!blank(c.id) && !blank(c.displayName) && !blank(c.defaultName) && !blank(c.intro)
        && !blank(c.theme) && c.icon != null, "culture text " + c.id);
      check(c.titles.length == 4 && !blank(c.title(0)) && !blank(c.title(1)) && !blank(c.title(2)) && !blank(c.title(3)),
        "4 titles " + c.id);
      List<VillageCulture.GoodDef> gs = c.goods();
      check(gs.size() == 3, "3 goods " + c.id);
      int ed = 0;
      for (VillageCulture.GoodDef g : gs) {
        check(!blank(g.id) && !blank(g.name) && !blank(g.effect) && g.material != null && g.price > 0 && g.amount > 0,
          "good fields " + g.id);
        if (g.edible) {
          ed++;
          check(!VillageGoods.effectsOf(g.id).isEmpty() || VillageGoods.saturationOf(g.id) > 0,
            "edible effect " + g.id);
        }
      }
      check(ed == 2, "exactly 2 edible goods " + c.id);
      goodTotal += gs.size();
      edibleTotal += ed;
      check(c.accepts.size() == 3, "3 accepts " + c.id);
      for (Map.Entry<Material, Integer> e : c.accepts.entrySet()) {
        check(e.getKey() != null && e.getKey() != Material.AIR && e.getValue() != null && e.getValue() >= 1,
          "accept entry " + c.id);
      }
      acceptTotal += c.accepts.size();
      List<VillageBlueprints.ProjectDef> defs = VillageBlueprints.PROJECTS.get(c);
      check(defs != null && defs.size() == 4, "4 projects " + c.id);
      if (defs == null) continue;
      for (int i = 0; i < defs.size(); i++) {
        VillageBlueprints.ProjectDef d = defs.get(i);
        projCount++;
        check(!blank(d.id) && !blank(d.name), "project text " + c.id + "/" + d.id);
        check(d.stageNames != null && d.stageNames.length == 3, "3 stages " + c.id + "/" + d.id);
        if (d.stageNames != null) for (String sn : d.stageNames) check(!blank(sn), "stage name " + c.id + "/" + d.id);
        check(d.req.size() == 3, "3 stage req " + c.id + "/" + d.id);
        int prevCount = 0;
        for (int si = 0; si < d.req.size(); si++) {
          stageCount++;
          boolean forbidden = false;
          for (Map.Entry<Material, Integer> e : d.req.get(si).entrySet()) {
            if (e.getKey() == null || e.getKey() == Material.AIR || VillageBlueprints.isForbidden(e.getKey())) forbidden = true;
          }
          check(!forbidden, "no forbidden block " + c.id + "/" + d.id + "/" + (si + 1));
          VillageBlueprints.Plot plot = d.plot();
          VillageBuildKit kit = VillageBlueprints.generate(c, i, si + 1);
          check(kit.oobCount() == 0, "kit in bounds " + c.id + "/" + d.id + "/" + (si + 1));
          int kc = kit.count();
          check(kc > prevCount, "stage count increasing " + c.id + "/" + d.id + "/" + (si + 1));
          prevCount = kc;
          boolean kitForbidden = false;
          for (Material mat : kit.materialSnapshot().values()) {
            if (mat != null && mat != Material.AIR && VillageBlueprints.isForbidden(mat)) kitForbidden = true;
          }
          check(!kitForbidden, "kit no forbidden " + c.id + "/" + d.id + "/" + (si + 1));
          List<VillageBlueprints.Landmark> lms = VillageBlueprints.landmarks(c, i, si + 1);
          check(!lms.isEmpty(), "landmarks nonempty " + c.id + "/" + d.id + "/" + (si + 1));
          boolean allIn = true;
          boolean drawn = true;
          for (VillageBlueprints.Landmark lm : lms) {
            boolean in = lm.x() >= 0 && lm.x() < plot.size && lm.z() >= 0 && lm.z() < plot.size
              && lm.y() >= 1 && lm.y() <= plot.maxHeight;
            if (!in) allIn = false;
            else if (kit.getMaterial(lm.x(), lm.y(), lm.z()) != lm.block()) drawn = false;
          }
          check(allIn, "landmarks in bounds " + c.id + "/" + d.id + "/" + (si + 1));
          check(drawn, "landmarks drawn in kit " + c.id + "/" + d.id + "/" + (si + 1));
        }
      }
    }
    check(projCount == 28, "28 projects total");
    check(stageCount == 84, "84 stages total");
    check(goodTotal == 21 && edibleTotal == 14 && acceptTotal == 21, "goods/edible/accepts totals");
    Method onConsume = VillageGoods.class.getMethod("onConsume", PlayerItemConsumeEvent.class);
    check(onConsume.isAnnotationPresent(EventHandler.class), "PlayerItemConsumeEvent handler present");
    check(VillageQuests.TYPES.size() == 4
      && VillageQuests.TYPES.equals(List.of(VillageQuests.TYPE_DELIVER, VillageQuests.TYPE_COURIER,
        VillageQuests.TYPE_FETCH, VillageQuests.TYPE_VISIT)), "quest 4 type constants");
    for (VillageCulture c : cs) {
      Village vv = new Village();
      vv.id = c.id + "-check";
      vv.name = c.defaultName;
      vv.culture = c;
      vv.x = 0; vv.y = 64; vv.z = 0;
      for (String type : VillageQuests.TYPES) {
        VillageQuests.QuestOffer o = VillageQuests.buildOffer(vv, type,
          VillageQuests.DEFAULT_DELIVER_MINUTES, VillageQuests.DEFAULT_COURIER_MINUTES,
          VillageQuests.DEFAULT_FETCH_MINUTES, VillageQuests.DEFAULT_VISIT_MINUTES);
        check(o != null && !blank(o.title) && !blank(o.template) && o.rewardCoins > 0 && o.rewardRep > 0
          && o.rewardXp > 0 && o.minutes > 0, "quest offer " + c.id + "/" + type);
      }
    }
    check(VillageQuests.DEFAULT_DAILY_OFFERS >= 1 && VillageQuests.DEFAULT_DAILY_OFFERS <= 3
      && VillageQuests.DEFAULT_BONUS_OFFER_TIER >= 0 && VillageQuests.DEFAULT_BONUS_OFFER_TIER <= 3
      && VillageQuests.DEFAULT_MAX_ACTIVE >= 1 && VillageQuests.DEFAULT_DELIVER_MINUTES >= 1
      && VillageQuests.DEFAULT_COURIER_MINUTES >= 1 && VillageQuests.DEFAULT_FETCH_MINUTES >= 1
      && VillageQuests.DEFAULT_VISIT_MINUTES >= 1 && VillageQuests.DEFAULT_FAIL_REP >= 0
      && VillageQuests.DEFAULT_ARRIVE_RADIUS >= 1, "quest defaults valid");
    check(VillageSiege.DEFAULT_EVERY_DAYS >= 1 && VillageSiege.DEFAULT_TRIGGER_RADIUS >= 1
      && VillageSiege.DEFAULT_WARNING_SECONDS >= 1 && VillageSiege.DEFAULT_DURATION_SECONDS >= 1
      && VillageSiege.DEFAULT_BASE_RAIDERS >= 0 && VillageSiege.DEFAULT_RAIDERS_PER_PROJECT >= 0
      && VillageSiege.DEFAULT_MAX_RAIDERS >= VillageSiege.DEFAULT_BASE_RAIDERS
      && VillageSiege.DEFAULT_WIN_REP >= 0 && VillageSiege.DEFAULT_WIN_COINS >= 0
      && VillageSiege.DEFAULT_FAIL_PROGRESS_LOSS > 0 && VillageSiege.DEFAULT_FAIL_PROGRESS_LOSS <= 1,
      "siege defaults valid");
    check(VillageSiege.raiderAlive(false, false, true), "siege unloaded raider treated as alive");
    check(VillageSiege.raiderAlive(true, true, false) && !VillageSiege.raiderAlive(true, false, true),
      "siege loaded raider alive/dead");
    check(VillageSiege.class.getMethod("onEntitiesLoad", EntitiesLoadEvent.class).isAnnotationPresent(EventHandler.class),
      "siege EntitiesLoadEvent cleanup handler");
    check(VillageSiege.class.getMethod("onRemove", EntityRemoveEvent.class).isAnnotationPresent(EventHandler.class),
      "siege EntityRemoveEvent cleanup handler");
    check(VillageQuests.class.getMethod("onEntitiesLoad", EntitiesLoadEvent.class).isAnnotationPresent(EventHandler.class),
      "quests EntitiesLoadEvent lost-item cleanup handler");
    String cfg;
    try (InputStream in = VillageCheck.class.getClassLoader().getResourceAsStream("config.yml")) {
      check(in != null, "config.yml resource present");
      cfg = in == null ? "" : new String(in.readAllBytes(), StandardCharsets.UTF_8);
    }
    String tiersLine = "";
    for (String ln : cfg.split("\\n")) {
      String tr = ln.trim();
      if (tr.startsWith("tiers:")) { tiersLine = tr; break; }
    }
    int lb = tiersLine.indexOf('['), rb = tiersLine.indexOf(']');
    boolean found = lb >= 0 && rb > lb;
    int[] tiers = new int[4];
    int nt = 0;
    if (found) {
      for (String part : tiersLine.substring(lb + 1, rb).split(",")) {
        if (nt < 4) {
          try { tiers[nt] = Integer.parseInt(part.trim()); } catch (NumberFormatException e) { nt = 99; break; }
          nt++;
        }
      }
    }
    check(found && nt == 4 && tiers[0] == 0 && tiers[0] < tiers[1] && tiers[1] < tiers[2] && tiers[2] < tiers[3],
      "thresholds ascending");
    check(bad == 0, "VillageCheck no failures");
    System.exit(bad == 0 ? 0 : 1);
  }
}
`);
      const javac = path.join(process.env.JAVA_HOME || "", "bin", "javac");
      const java = path.join(process.env.JAVA_HOME || "", "bin", "java");
      const c = await run(fs.existsSync(javac) ? javac : "javac", ["-encoding", "UTF-8", "-cp", cp, "-d", classes, src], { timeout: 60000 });
      t.eq(c.code, 0, `编译 VillageCheck 成功${c.code ? "：" + c.out.slice(-1000) : ""}`);
      const r = await run(fs.existsSync(java) ? java : "java", ["-cp", classes + path.delimiter + cp, "site.zefx.jianghu.VillageCheck"], { timeout: 60000 });
      t.eq(r.code, 0, `VillageCheck 全部断言通过${r.code ? "：" + r.out.slice(-1500) : ""}`);
      t.check(r.out.includes("OK lintAll empty") && r.out.includes("OK thresholds ascending")
        && r.out.includes("OK siege defaults valid") && r.out.includes("OK quest 4 type constants")
        && r.out.includes("OK siege unloaded raider treated as alive")
        && r.out.includes("OK siege EntitiesLoadEvent cleanup handler")
        && r.out.includes("OK quests EntitiesLoadEvent lost-item cleanup handler")
        && r.out.includes("OK stage count increasing") && r.out.includes("OK landmarks drawn in kit"),
        "VillageCheck 覆盖 lintAll、阈值升序、阶段递增/地标、委托类型、守村战默认值与清理/未加载断言");
    }

    await resetWorld(t);
  },
};
