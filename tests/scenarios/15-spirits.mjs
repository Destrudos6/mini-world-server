// 精灵系统：首次打开送空抓宠球 → 收服猫/狼 → 结契消耗抓宠球 → 召唤 → 专属被动 → 专注时长解锁三阶技能
import fs from "node:fs";
import vec3 from "vec3";
import { offlineUuid } from "../harness/util.mjs";
import { resetPlayer, setLevel, tp, arena, adminOn, adminOff } from "./_lib.mjs";

const X = -240, Y = 130, Z = 200;
const { Vec3 } = vec3;

export default {
  title: "精灵：结契消耗抓宠球、召唤跟随、被动与专注技能进阶",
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

    const waitEnt = async (pred, timeout = 6000) => {
      for (let i = 0; i < timeout / 200; i++) {
        const e = Object.values(p.bot.entities).find(pred);
        if (e) return e;
        await t.sleep(200);
      }
      return null;
    };

    const ballCount = () => p.inventory().filter((i) => /抓宠球/.test(i.name)).reduce((n, i) => n + i.count, 0);
    const waitBallCount = async (want, timeout = 3000) => {
      for (let i = 0; i < timeout / 150; i++) {
        if (ballCount() === want) return true;
        await t.sleep(150);
      }
      return ballCount() === want;
    };
    const giveBall = async () => {
      const gm = h.mark();
      h.cmd("jh give TestPlayer pet_ball 1");
      await h.waitMsg(/已给 TestPlayer 抓宠球/, 5000, gm);
      await p.waitItem(/抓宠球/);
      await waitBallCount(1);
      await t.sleep(300);
    };
    const ground = p.bot.blockAt(new Vec3(Math.floor(p.pos.x) + 1, Y - 1, Math.floor(p.pos.z)));

    t.step("用抓宠球收服猫 → 打开精灵界面出现「结契手上的猫」");
    await t.server.cmd(`minecraft:summon cat ${X + 2.5} ${Y} ${Z + 0.5} {NoAI:1b,Tags:["mwt_spirit_cat"]}`);
    const cat = await waitEnt((e) => e.name === "cat" && e.position.distanceTo(p.pos) < 6);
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
    t.check(p.findSlot(/^精灵 · 1\/6$/), `结契后界面显示 1/6（实际：${p.slots().map((s) => s.name).join("、")}）`);
    t.check(await waitBallCount(0), `结契成功后抓宠球被消耗（背包：${p.inventory().map((i) => i.name + "×" + i.count).join("、") || "空"}）`);
    t.check(p.findSlot(/^结契抓宠球$/) && !p.findSlot(/^结契手上的猫$/), "用掉的抓宠球没留在手里，界面回到「结契抓宠球」");
    const catSel = `@e[type=minecraft:cat,nbt={BukkitValues:{"miniworld:spirit_owner":"${uuid}"}}]`;
    const hasCat = await t.server.cmd(`execute if entity ${catSel}`, /Test passed|Test failed/, 5000);
    t.check(/passed/.test(hasCat), "世界里生成了带 miniworld:spirit_owner 的猫精灵");
    const yml = fs.readFileSync(t.server.file("plugins/MiniWorld/spirits.yml"), "utf8");
    t.check(/cat:/.test(yml) && /active: cat/.test(yml), "spirits.yml 保存了猫和当前召唤状态");
    t.check(!fs.existsSync(t.server.file("plugins/MiniWorld/spirits.yml.tmp")), "spirits.yml 保存后没有残留 .tmp 临时文件");
    // 没起名字的猫，名字要显示中文「猫」，不能是服务端英文默认名 Cat（2026-12-20 截图发现）
    const cname = await t.server.cmd(`data get entity ${catSel.replace(/]$/, ",limit=1]")} CustomName`, /has the following entity data|Found no elements/, 5000).catch((e) => String(e));
    t.check(/猫/.test(cname) && !/Cat/.test(cname), `猫精灵头上的名字是中文「猫」（${cname.slice(0, 160)}）`);
    const attr = await t.server.cmd("data get entity TestPlayer attributes", /attributes|has the following entity data|Found no elements/, 5000).catch(() => "");
    t.check(/miniworld:spirit_speed/.test(attr), `猫的被动给玩家添加了 miniworld:spirit_speed 修饰（${attr.slice(0, 160)}）`);
    p.closeWindow();

    t.step("召回猫：实体移除");
    m = p.cmd("spirit recall");
    await p.waitMsg(/已召回精灵/, 5000, m);
    await t.sleep(500);
    const noCat = await t.server.cmd(`execute if entity ${catSel}`, /Test passed|Test failed/, 5000);
    t.check(/failed/.test(noCat), "召回后猫精灵实体消失");

    t.step("普通动物收放、结契失败都不消耗抓宠球；再用同一颗球收服狼并结契");
    await giveBall();
    t.check(ballCount() === 1, "重新给 1 个抓宠球");

    // 普通生物（牛）：收进球里再放出来，抓宠球不消耗，也不支持结契
    await t.server.cmd(`minecraft:summon cow ${X + 2.5} ${Y} ${Z + 0.5} {NoAI:1b,Tags:["mwt_ball_cow"]}`);
    const cow = await waitEnt((e) => e.name === "cow" && e.position.distanceTo(p.pos) < 6);
    t.check(cow, "机器人看到了测试牛");
    await p.hold(/抓宠球/);
    await p.bot.lookAt(cow.position.offset(0, 0.4, 0), true);
    await p.bot.activateEntity(cow);
    await t.sleep(800);
    const cowGone = await t.server.cmd('execute if entity @e[type=minecraft:cow,tag=mwt_ball_cow]', /Test passed|Test failed/, 5000);
    t.check(/failed/.test(cowGone), "牛被收进抓宠球");
    t.check(ballCount() === 1, "收普通动物不消耗抓宠球");
    const cowBind = p.cmd("spirit bind");
    await p.waitMsg(/这只生物还不能结契/, 5000, cowBind);
    t.check(ballCount() === 1, "球里是普通动物时结契失败，不消耗抓宠球");
    await p.bot.activateBlock(ground);
    await t.sleep(700);
    const cowBack = await t.server.cmd('execute if entity @e[type=minecraft:cow,tag=mwt_ball_cow]', /Test passed|Test failed/, 5000);
    t.check(/passed/.test(cowBack), "普通动物被放回世界");
    t.check(ballCount() === 1, "放出普通动物不消耗抓宠球");
    await t.server.cmd("minecraft:kill @e[type=minecraft:cow,tag=mwt_ball_cow]");

    const emptyBind = p.cmd("spirit bind");
    await p.waitMsg(/这个抓宠球是空的/, 5000, emptyBind);
    t.check(ballCount() === 1, "空抓宠球结契失败，不消耗抓宠球");

    // 已结契的猫再抓一只：命令结契失败、不消耗，球里的猫还在且能放回
    await t.server.cmd(`minecraft:summon cat ${X + 2.5} ${Y} ${Z + 0.5} {NoAI:1b,Tags:["mwt_ball_dup"]}`);
    const dupCat = await waitEnt((e) => e.name === "cat" && e.position.distanceTo(p.pos) < 6);
    t.check(dupCat, "机器人看到了第二只猫");
    await p.hold(/抓宠球/);
    await p.bot.lookAt(dupCat.position.offset(0, 0.4, 0), true);
    await p.bot.activateEntity(dupCat);
    await t.sleep(800);
    t.check(ballCount() === 1, "收第二只猫不消耗抓宠球");
    const dupBind = p.cmd("spirit bind");
    await p.waitMsg(/你已经和精灵「猫」结契了/, 5000, dupBind);
    t.check(ballCount() === 1, "已结契的猫再次结契失败，不消耗抓宠球");
    p.cmd("spirit");
    await p.waitWindow(/^精灵$/);
    t.check(p.findSlot(/^结契手上的猫$/), `结契失败后球里的猫还在（实际：${p.slots().map((s) => s.name).join("、")}）`);
    p.closeWindow();
    await t.sleep(300);
    await p.bot.activateBlock(ground);
    await t.sleep(700);
    const dupBack = await t.server.cmd('execute if entity @e[type=minecraft:cat,tag=mwt_ball_dup]', /Test passed|Test failed/, 5000);
    t.check(/passed/.test(dupBack), "第二只猫被放回世界");
    t.check(ballCount() === 1, "放出第二只猫仍不消耗抓宠球");
    await t.server.cmd("minecraft:kill @e[type=minecraft:cat,tag=mwt_ball_dup]");

    // 同一颗球收服狼并结契：成功后才消耗，一个球只能签一只
    await t.server.cmd(`minecraft:summon wolf ${X + 2.5} ${Y} ${Z + 0.5} {NoAI:1b,Tags:["mwt_spirit_wolf"]}`);
    const wolf = await waitEnt((e) => e.name === "wolf" && e.position.distanceTo(p.pos) < 6);
    t.check(wolf, "机器人看到了测试狼");
    await p.hold(/抓宠球/);
    await p.bot.lookAt(wolf.position.offset(0, 0.4, 0), true);
    await p.bot.activateEntity(wolf);
    await t.sleep(900);
    t.check(ballCount() === 1, "收狼不消耗抓宠球");
    p.cmd("spirit");
    await p.waitWindow(/^精灵$/);
    bind = p.findSlot(/^结契手上的狼$/);
    t.check(bind, "用同一颗抓宠球收服狼");
    await p.click(/^结契手上的狼$/);
    await p.waitMsg(/已与精灵「狼」结契/, 8000);
    await p.waitWindow(/^精灵$/);
    await t.sleep(500);
    const wolf1 = p.findSlot(/^狼 · 已召唤$/);
    t.check(wolf1 && /8 格/.test(wolf1.lore) && /5 秒/.test(wolf1.lore), `狼 1 阶技能范围/时长正确（${wolf1 && wolf1.lore}）`);
    t.check(p.findSlot(/^精灵 · 2\/6$/), `结契狼后界面显示 2/6（实际：${p.slots().map((s) => s.name).join("、")}）`);
    t.check(await waitBallCount(0), "结契狼成功后抓宠球再次被消耗，不能拿去签第二只精灵");
    const yml2 = fs.readFileSync(t.server.file("plugins/MiniWorld/spirits.yml"), "utf8");
    t.check(/wolf:/.test(yml2) && /active: wolf/.test(yml2), "spirits.yml 保存了狼和当前召唤状态");
    p.closeWindow();

    t.step("空手右键精灵狼是普通交互（坐下/站起），拿抓宠球右键才拦住");
    await t.sleep(500);
    const wolfSel = `@e[type=minecraft:wolf,nbt={BukkitValues:{"miniworld:spirit_owner":"${uuid}"}},limit=1]`;
    const sitting = async () => {
      const line = await t.server.cmd(`data get entity ${wolfSel} Sitting`, /has the following entity data|Found no elements|No entity/, 5000).catch((e) => String(e));
      return /1b/.test(line);
    };
    const sw = await waitEnt((e) => e.name === "wolf" && e.position.distanceTo(p.pos) < 8);
    t.check(sw, "机器人看到了召唤出来的狼精灵");
    await p.bot.unequip("hand"); // 切到空格子，空手
    await p.bot.lookAt(sw.position.offset(0, 0.4, 0), true);
    t.check(!(await sitting()), "狼精灵召唤出来时是站着的");
    let sm = p.mark();
    await p.bot.activateEntity(sw);
    for (let i = 0; i < 20 && !(await sitting()); i++) await t.sleep(150);
    t.check(await sitting(), "空手右键精灵狼：它坐下了（交互没被拦）");
    await t.sleep(300);
    t.check(!p.msgs.slice(sm).some((x) => /不能收进球里/.test(x.text)), "空手右键精灵狼没有弹「不能收进球里」");
    await p.bot.activateEntity(sw);
    for (let i = 0; i < 20 && (await sitting()); i++) await t.sleep(150);
    t.check(!(await sitting()), "再空手右键一次：狼站起来了");
    await giveBall();
    t.check(ballCount() === 1, "重新给 1 个抓宠球用来测试精灵拦截和兔子");
    await p.hold(/抓宠球/);
    sm = p.mark();
    await p.bot.activateEntity(sw);
    await p.waitMsg(/不能收进球里/, 5000, sm);
    await t.sleep(400);
    t.check(!(await sitting()), "拿抓宠球右键精灵狼被拦住，狼的状态没变");
    const stillWolf = await t.server.cmd(`execute if entity ${wolfSel}`, /Test passed|Test failed/, 5000);
    t.check(/passed/.test(stillWolf), "精灵狼还在，没有被收进球里");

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

    t.step("低矮兔子：点到实体后紧跟的 use_item 不会把刚抓到的兔子放出来");
    // 真实客户端点到动物后，若本地预测不是 Success，会紧接着再发一个 use_item 兜底；
    // 兔子很矮时玩家瞄得低，服务端会把兜底包判成右键地面，触发刚抓到的动物被放出来。
    const useOnEntityWithFallback = async (target, gap = 0) => {
      await p.bot.lookAt(target.position.offset(0, 0.2, 0), true);
      const yaw = 180 - (p.bot.entity.yaw * 180) / Math.PI;
      const pitch = -(p.bot.entity.pitch * 180) / Math.PI;
      p.bot._client.write("use_entity", { target: target.id, mouse: 0, sneaking: false, hand: 0, location: new Vec3(0, 0, 0) });
      if (gap) await t.sleep(gap);
      p.bot._client.write("use_item", { hand: 0, sequence: p.bot._nextSequence(), rotation: { x: yaw, y: pitch } });
    };
    await p.hold(/抓宠球/);
    await t.server.cmd(`minecraft:summon rabbit ${X + 2.5} ${Y} ${Z - 1.5} {NoAI:1b,Tags:["mwt_ball_low"]}`);
    const r1 = await waitEnt((e) => e.name === "rabbit" && e.position.distanceTo(p.pos) < 6);
    t.check(r1, "机器人看到了低矮兔子");
    await useOnEntityWithFallback(r1);
    await t.sleep(600);
    p.cmd("spirit");
    await p.waitWindow(/^精灵$/);
    t.check(p.findSlot(/^结契手上的兔子$/), `同一击补发的 use_item 没有放走兔子（实际：${p.slots().map((s) => s.name).join("、")}）`);
    p.closeWindow();
    const r1Gone = await t.server.cmd('execute if entity @e[type=minecraft:rabbit,tag=mwt_ball_low]', /Test passed|Test failed/, 5000);
    t.check(/failed/.test(r1Gone), "兔子已经被收进球里，不在世界上");

    t.step("球里已有兔子时再点动物：既不放出兔子，也不抓第二只");
    await t.server.cmd(`minecraft:summon rabbit ${X + 2.5} ${Y} ${Z + 1.5} {NoAI:1b,Tags:["mwt_ball_second"]}`);
    const r2 = await waitEnt((e) => e.name === "rabbit" && Math.abs(e.position.x - (X + 2.5)) < 1 && Math.abs(e.position.z - (Z + 1.5)) < 1);
    t.check(r2, "机器人看到了第二只兔子");
    await useOnEntityWithFallback(r2);
    await t.sleep(600);
    p.cmd("spirit");
    await p.waitWindow(/^精灵$/);
    t.check(p.findSlot(/^结契手上的兔子$/), "满球点动物后兔子仍在球里");
    p.closeWindow();
    const r2Alive = await t.server.cmd('execute if entity @e[type=minecraft:rabbit,tag=mwt_ball_second]', /Test passed|Test failed/, 5000);
    t.check(/passed/.test(r2Alive), "满球时第二只兔子没有被抓走");

    t.step("保护窗口过后右键地面照常放出兔子");
    t.check(ground, "找到了旁边的地面方块");
    await p.bot.activateBlock(ground);
    await t.sleep(700);
    p.cmd("spirit");
    await p.waitWindow(/^精灵$/);
    t.check(!p.findSlot(/^结契手上的兔子$/) && p.findSlot(/^结契抓宠球$/), `保护窗口过后右键地面放出兔子，球变空（实际：${p.slots().map((s) => s.name).join("、")}）`);
    p.closeWindow();
    const r1Back = await t.server.cmd('execute if entity @e[type=minecraft:rabbit,tag=mwt_ball_low]', /Test passed|Test failed/, 5000);
    t.check(/passed/.test(r1Back), "兔子被正常放回世界");

    t.step("网络延迟导致两个包隔 80ms 到达时也能正常抓取");
    // 80ms > 1 个服务端 tick（50ms），保证跨 tick 到达；又明显小于 150ms 保护窗口
    await useOnEntityWithFallback(r2, 80);
    await t.sleep(600);
    p.cmd("spirit");
    await p.waitWindow(/^精灵$/);
    t.check(p.findSlot(/^结契手上的兔子$/), "两个包隔 80ms 到达，兔子仍被抓进球里");
    p.closeWindow();

    await t.server.cmd("minecraft:kill @e[tag=mwt_ball_low]");
    await t.server.cmd("minecraft:kill @e[tag=mwt_ball_second]");
    await t.server.cmd("minecraft:kill @e[tag=mwt_spirit_zombie]");
    await t.server.cmd("minecraft:kill @e[tag=mwt_spirit_wolf]");
    await t.server.cmd("minecraft:kill @e[tag=mwt_spirit_cat]");
    await p.cmd("spirit recall");
    await t.sleep(500);
    await adminOff(t, h);
  },
};
