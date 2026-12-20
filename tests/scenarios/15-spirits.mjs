// 精灵系统：首次打开送空抓宠球 → 收服猫/狼 → 结契召唤 → 专属被动 → 专注时长解锁三阶技能
import fs from "node:fs";
import { offlineUuid } from "../harness/util.mjs";
import { resetPlayer, setLevel, tp, arena, adminOn, adminOff } from "./_lib.mjs";

const X = -240, Y = 130, Z = 200;

export default {
  title: "精灵：结契、召唤跟随、被动与专注技能进阶",
  timeout: 300000,
  async run(t) {
    const h = await t.bot("Hachimew");
    const p = await t.bot("TestPlayer");
    const uuid = offlineUuid("TestPlayer");
    await resetPlayer(t, "TestPlayer");
    await setLevel(t, p, 0);
    await adminOn(t, h);
    await arena(t, X, Y, Z, 8, "grass_block", 8);
    await tp(t, p, X + 0.5, Y, Z + 0.5);

    t.step("/spirit 第一次打开：送一个空抓宠球，箱子菜单显示 0/6");
    let m = p.cmd("spirit");
    await p.waitMsg(/精灵：送你一个抓宠球/, 8000, m);
    await p.waitWindow(/^精灵$/);
    let info = p.findSlot(/^精灵 · 0\/6$/);
    t.check(info, `精灵界面显示 0/6（实际：${p.slots().map((s) => s.name).join("、")}）`);
    t.check(/10 小时解锁二阶/.test(info.lore) && /55 小时解锁三阶/.test(info.lore), `界面写明专注解锁节点（${info.lore}）`);
    p.closeWindow();
    await p.waitItem(/抓宠球/);
    t.check(p.inventory().filter((i) => /抓宠球/.test(i.name)).length === 1, "背包里只有 1 个赠送的空抓宠球");

    t.step("用抓宠球收服猫 → 打开精灵界面出现「结契手上的猫」");
    await t.server.cmd(`minecraft:summon cat ${X + 2.5} ${Y} ${Z + 0.5} {NoAI:1b,Tags:["mwt_spirit_cat"]}`);
    await t.sleep(800);
    const cat = Object.values(p.bot.entities).find((e) => e.name === "cat" && e.position.distanceTo(p.pos) < 6);
    t.check(cat, "机器人看到了测试猫");
    await p.hold(/抓宠球/);
    await p.bot.lookAt(cat.position.offset(0, 0.4, 0), true);
    await p.bot.activateEntity(cat);
    await t.sleep(900);
    p.cmd("spirit");
    await p.waitWindow(/^精灵$/);
    let bind = p.findSlot(/^结契手上的猫$/);
    t.check(bind, `抓到的猫被识别，出现结契按钮（实际：${p.slots().map((s) => s.name).join("、")}）`);

    t.step("点结契：猫成为精灵并自动召唤，实体带 miniworld 命名空间");
    await p.click(/^结契手上的猫$/);
    await p.waitMsg(/已与精灵「猫」结契/, 8000);
    await p.waitWindow(/^精灵$/);
    await t.sleep(500);
    t.check(p.findSlot(/^猫 · 已召唤$/), "精灵界面显示猫已召唤");
    const catSel = `@e[type=minecraft:cat,nbt={BukkitValues:{"miniworld:spirit_owner":"${uuid}"}}]`;
    const hasCat = await t.server.cmd(`execute if entity ${catSel}`, /Test passed|Test failed/, 5000);
    t.check(/passed/.test(hasCat), "世界里生成了带 miniworld:spirit_owner 的猫精灵");
    const yml = fs.readFileSync(t.server.file("plugins/MiniWorld/spirits.yml"), "utf8");
    t.check(/cat:/.test(yml) && /active: cat/.test(yml), "spirits.yml 保存了猫和当前召唤状态");
    // 没起名字的猫，名字要显示中文「猫」，不能是服务端英文默认名 Cat（2026-12-20 截图发现）
    const cname = await t.server.cmd(`data get entity ${catSel.replace(/]$/, ",limit=1]")} CustomName`, /has the following entity data|Found no elements/, 5000).catch((e) => String(e));
    t.check(/猫/.test(cname) && !/Cat/.test(cname), `猫精灵头上的名字是中文「猫」（${cname.slice(0, 160)}）`);
    const attr = await t.server.cmd("data get entity TestPlayer attributes", /attributes|has the following entity data|Found no elements/, 5000).catch(() => "");
    t.check(/miniworld:spirit_speed/.test(attr), `猫的被动给玩家添加了 miniworld:spirit_speed 修饰（${attr.slice(0, 160)}）`);
    p.closeWindow();

    t.step("召回猫：实体移除，再抓一只狼并结契");
    m = p.cmd("spirit recall");
    await p.waitMsg(/已召回精灵/, 5000, m);
    await t.sleep(500);
    const noCat = await t.server.cmd(`execute if entity ${catSel}`, /Test passed|Test failed/, 5000);
    t.check(/failed/.test(noCat), "召回后猫精灵实体消失");
    await t.server.cmd(`minecraft:summon wolf ${X + 2.5} ${Y} ${Z + 0.5} {NoAI:1b,Tags:["mwt_spirit_wolf"]}`);
    await t.sleep(800);
    const wolf = Object.values(p.bot.entities).find((e) => e.name === "wolf" && e.position.distanceTo(p.pos) < 6);
    t.check(wolf, "机器人看到了测试狼");
    await p.hold(/抓宠球/);
    await p.bot.lookAt(wolf.position.offset(0, 0.4, 0), true);
    await p.bot.activateEntity(wolf);
    await t.sleep(900);
    p.cmd("spirit");
    await p.waitWindow(/^精灵$/);
    bind = p.findSlot(/^结契手上的狼$/);
    t.check(bind, "同一颗空抓宠球可以继续收服狼");
    await p.click(/^结契手上的狼$/);
    await p.waitMsg(/已与精灵「狼」结契/, 8000);
    await p.waitWindow(/^精灵$/);
    await t.sleep(500);
    const wolf1 = p.findSlot(/^狼 · 已召唤$/);
    t.check(wolf1 && /8 格/.test(wolf1.lore) && /5 秒/.test(wolf1.lore), `狼 1 阶技能范围/时长正确（${wolf1 && wolf1.lore}）`);
    p.closeWindow();

    t.step("累计专注到 55 小时（Lv.9）解锁三阶，狼的低吼变强");
    const beforeSet = p.mark();
    await setLevel(t, p, 9);
    await p.waitMsg(/精灵共鸣提升：已解锁 3 阶/, 8000, beforeSet);
    p.cmd("spirit");
    await p.waitWindow(/^精灵$/);
    const wolf3 = p.findSlot(/^狼 · 已召唤$/);
    t.check(wolf3 && /12 格/.test(wolf3.lore) && /9 秒/.test(wolf3.lore), `狼 3 阶技能范围/时长正确（${wolf3 && wolf3.lore}）`);
    p.closeWindow();

    await t.server.cmd(`minecraft:summon zombie ${X + 3.0} ${Y} ${Z + 0.5} {NoAI:1b,Tags:["mwt_spirit_zombie"]}`);
    await t.sleep(800);
    m = p.cmd("spirit skill");
    await p.waitMsg(/狼 · 低吼（3 阶）/, 8000, m);
    const eff = await t.server.cmd("data get entity @e[tag=mwt_spirit_zombie,limit=1] active_effects", /active_effects|has the following entity data|Found no elements|No entity/, 5000).catch((e) => String(e));
    t.check(/slowness/i.test(eff), `僵尸被挂上缓慢效果（${eff.slice(0, 200)}）`);

    await t.server.cmd("minecraft:kill @e[tag=mwt_spirit_zombie]");
    await t.server.cmd("minecraft:kill @e[tag=mwt_spirit_wolf]");
    await t.server.cmd("minecraft:kill @e[tag=mwt_spirit_cat]");
    await p.cmd("spirit recall");
    await t.sleep(500);
    await adminOff(t, h);
  },
};
