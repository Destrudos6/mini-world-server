// 真客户端截图（只在 full 模式跑）：官方 26.3 客户端（离线账号 Hachimew，自动接受服务器资源包）进测试服，
// 对准暮色三首领、打开背包看月相道具图标、打开原生 Dialog 菜单，逐张截图 + 像素规则检查。
// 像素规则只抓明显问题（紫黑缺贴图、全黑、该有东西的地方是空的）；模型长得对不对要人/Agent 看图判断，
// 每张图都写了「应该看到什么」，报告的「截图审阅清单」和 index.html 里能对照着看。
import fs from "node:fs";
import path from "node:path";
import { offlineUuid } from "../harness/util.mjs";
import { resetPlayer, arena, tp } from "./_lib.mjs";

const BOSSES = [
  { id: "naga", name: "娜迦", type: "silverfish", cam: [6, 22, 14], expect: "娜迦：暮色森林风格的绿色大蛇头 + 后面一节节身体（BetterModel 模型），不是一只放大的蠹虫；上方有「娜迦」Boss 血条" },
  // face：把首领转过来朝着镜头偏 face 度（3/4 正面），看得到脸、领子和斗篷（侧面看领子只是一根紫色斜杆）
  { id: "lich", name: "巫妖", type: "skeleton", cam: [-7, 1.5, 3], face: 35, expect: "巫妖：戴金冠、披紫斗篷的骷髅法师模型，头后有一圈竖起的紫色高领（模型自带，侧面看像一根斜杆），手里没有法杖；上方有「巫妖」Boss 血条" },
  { id: "hydra", name: "九头蛇", type: "ravager", cam: [-14, 4, 6], expect: "九头蛇：深色大身体 + 3 个长脖子的头（BetterModel 模型），不是劫掠兽；上方有「九头蛇」Boss 血条" },
];

const CENTER = [0.3, 0.2, 0.7, 0.8];

export default {
  title: "真客户端截图：首领模型、道具图标、菜单",
  modes: ["full"],
  needs: ["server", "client"],
  timeout: 20 * 60000,
  async run(t) {
    const bad = [];
    const shot = async (name, expect, rules) => {
      const file = t.screen(name, expect);
      const r = await t.client.shot(file, rules);
      const s = t.res.shots[t.res.shots.length - 1];
      s.ok = r.ok;
      s.check = r.check;
      t.trace(`截图 ${name}：${r.ok ? "✔" : "✘"} ${r.check}`);
      if (!r.ok) bad.push(`${name}：${r.check}`);
      return r;
    };
    const S = t.server;
    const NAME = "Hachimew";

    // 精灵：真客户端没法稳定地「拿球右键动物」，先让同名机器人 Hachimew 抓一只猫结契（数据存在 spirits.yml），
    // 召回后下线；客户端进服后再召唤出来拍照，并拍 MCGUI 精灵页（有一只已结契的猫）
    t.step("准备精灵：机器人 Hachimew 先抓一只猫并结契，然后召回、下线");
    const SX = -240, SY = 130, SZ = 260;
    await arena(t, SX, SY, SZ, 8, "grass_block", 8);
    {
      const hb = await t.bot(NAME);
      await resetPlayer(t, NAME);
      await tp(t, hb, SX + 0.5, SY, SZ + 0.5);
      const m0 = hb.cmd("spirit");
      await hb.waitMsg(/精灵：送你一个抓宠球/, 8000, m0).catch(() => {});
      await hb.waitWindow(/^精灵$/).catch(() => {});
      hb.closeWindow();
      await hb.waitItem(/抓宠球/);
      await S.cmd(`minecraft:summon cat ${SX + 2.5} ${SY} ${SZ + 0.5} {NoAI:1b,Tags:["mwt_shot_cat"]}`);
      await t.sleep(800);
      const cat = Object.values(hb.bot.entities).find((e) => e.name === "cat" && e.position.distanceTo(hb.pos) < 6);
      if (!cat) throw new Error("机器人没看到要收服的猫");
      await hb.hold(/抓宠球/);
      await hb.bot.lookAt(cat.position.offset(0, 0.4, 0), true);
      await hb.bot.activateEntity(cat);
      await t.sleep(900);
      const m1 = hb.cmd("spirit bind");
      await hb.waitMsg(/已与精灵「猫」结契/, 8000, m1);
      const m2 = hb.cmd("spirit recall");
      await hb.waitMsg(/已召回精灵/, 5000, m2);
      await S.cmd("minecraft:kill @e[tag=mwt_shot_cat]").catch(() => {});
      await hb.quit();
      await t.sleep(1500);
    }

    t.step("官方客户端进服（离线账号 Hachimew），自动接受资源包");
    const c = await t.startClient(NAME);
    await t.sleep(3000);
    await shot("c01-join", "刚进服：主世界白天，画面正常（没有紫黑方块），右下/左上没有报错提示；聊天栏有欢迎和资源包相关提示", { region: CENTER, regionName: "画面中间" });

    t.step("开管理模式、创造模式，去暮色世界");
    const TW = "minecraft:world_twilight";
    await c.chat("jh adminmode");
    await c.chat("jh ok", 1500);
    await c.chat("gamemode creative", 1000);
    for (const w of ["minecraft:overworld", TW]) await S.cmd(`execute in ${w} run minecraft:gamerule send_command_feedback false`).catch(() => {}); // 别让命令回显挡画面
    await S.cmd(`minecraft:effect give ${NAME} minecraft:night_vision infinite 0 true`).catch(() => {});
    await c.chat("jh twilight tp", 6000);
    await S.cmd(`execute in ${TW} run minecraft:gamerule spawn_mobs false`);
    // 暮色世界不是固定种子，出生点可能正好在树里（2026-12-20 PR #6 的 full 就卡在这张：镜头贴着树叶一片黑）。
    // 读到落点后抬高 40 格、放屏障站住、向下俯拍森林，保证画面稳定有内容。
    const tpLine = await S.cmd(`execute in ${TW} run data get entity ${NAME} Pos`, /has the following entity data/, 8000);
    const [tx, ty, tz] = (tpLine.match(/-?[\d.]+(?=d)/g) || []).map(Number);
    if ([tx, ty, tz].some((v) => !Number.isFinite(v))) throw new Error(`读不到暮色落点：${tpLine}`);
    const bx = Math.floor(tx), bz = Math.floor(tz), vy = Math.ceil(ty) + 40;
    await S.cmd(`execute in ${TW} run minecraft:forceload add ${bx - 2} ${bz - 2} ${bx + 2} ${bz + 2}`).catch(() => {});
    await t.sleep(1200);
    await S.cmd(`execute in ${TW} run minecraft:setblock ${bx} ${vy - 1} ${bz} minecraft:barrier`);
    await S.cmd(`execute in ${TW} run minecraft:tp ${NAME} ${bx + 0.5} ${vy} ${bz + 0.5} 45 40`);
    await t.sleep(2500);
    await shot("c02-twilight", "暮色世界：从高处俯看昏暗的黄昏色天空、暮色森林的高树和地面，画面正常", { region: CENTER, regionName: "画面中间" });
    await S.cmd(`execute in ${TW} run minecraft:forceload remove ${bx - 2} ${bz - 2} ${bx + 2} ${bz + 2}`).catch(() => {});

    // 在暮色世界的高空铺一块平台当摄影棚（四周没有树挡着），首领召唤在玩家前方 8 格
    const AX = 400, AY = 200, AZ = 400, R = 20;
    await S.cmd(`execute in ${TW} run minecraft:forceload add ${AX - R} ${AZ - R} ${AX + R} ${AZ + R}`).catch(() => {});
    await t.sleep(2000);
    await S.cmd(`execute in ${TW} run minecraft:fill ${AX - R} ${AY - 1} ${AZ - R} ${AX + R} ${AY - 1} ${AZ + R} minecraft:grass_block`);
    await S.cmd(`minecraft:attribute ${NAME} minecraft:block_interaction_range base set 0`).catch((e) => t.note(`改方块交互距离失败：${e.message}`)); // 准星对着的方块不画黑框

    for (const b of BOSSES) {
      t.step(`召唤${b.name}，定住，站远一点对准它截图`);
      await S.cmd(`execute in ${TW} run minecraft:tp ${NAME} ${AX - 6} ${AY} ${AZ} -90 0`);
      await t.sleep(2500);
      await c.chat(`jh twilight summon ${b.id}`, 3000);
      const sel = `@e[type=minecraft:${b.type},limit=1,nbt={BukkitValues:{"jianghu:tw_boss":"${b.id}"}}]`;
      const found = await S.cmd(`execute in ${TW} if entity ${sel}`, /Test passed|Test failed/, 8000);
      if (!/passed/.test(found)) { bad.push(`${b.name} 没召唤出来`); continue; }
      // 定住：NoAI + 移动速度 0（娜迦的冲撞是插件推的，光 NoAI 还会往前窜）
      await S.cmd(`execute in ${TW} run data merge entity ${sel} {NoAI:1b}`);
      await S.cmd(`execute in ${TW} run minecraft:attribute ${sel} minecraft:movement_speed base set 0`).catch(() => {});
      await S.cmd(`execute in ${TW} run minecraft:effect give ${sel} minecraft:slowness infinite 255 true`).catch(() => {});
      // 站到首领旁边（相对它现在的位置）对准它；等模型画出来后再对一次，免得它挪了位置。
      // 镜头位置脚下放一块屏障：创造模式没在飞，tp 到半空会掉下去（2026-12-19 娜迦俯拍就是掉到平台上、只拍到草地）
      for (const wait of [5000, 3000]) {
        const posLine = await S.cmd(`execute in ${TW} run data get entity ${sel} Pos`, /has the following entity data/, 8000);
        const [x, y, z] = (posLine.match(/-?[\d.]+(?=d)/g) || []).map(Number);
        const [cx, cy, cz] = [x + b.cam[0], y + b.cam[1], z + b.cam[2]];
        if (b.face != null) { // 首领转向镜头（再偏一点成 3/4 正面）；MC 的 yaw：朝向 = (-sin, cos)
          const yaw = (Math.atan2(-(cx - x), cz - z) * 180) / Math.PI + b.face;
          await S.cmd(`execute in ${TW} run minecraft:tp ${sel} ${x.toFixed(2)} ${y.toFixed(2)} ${z.toFixed(2)} ${yaw.toFixed(1)} 0`).catch((e) => t.note(`${b.name}转向镜头失败：${e.message}`));
        }
        await S.cmd(`execute in ${TW} run minecraft:setblock ${Math.floor(cx)} ${Math.floor(cy) - 1} ${Math.floor(cz)} minecraft:barrier`).catch((e) => t.note(`镜头脚下放屏障失败：${e.message}`));
        await S.cmd(`execute in ${TW} run minecraft:tp ${NAME} ${cx.toFixed(1)} ${cy.toFixed(1)} ${cz.toFixed(1)} facing ${x.toFixed(1)} ${(y + 1.2).toFixed(1)} ${z.toFixed(1)}`);
        await t.sleep(wait); // 等区块和模型在软件渲染下画出来
      }
      await shot(`c03-boss-${b.id}`, b.expect, { region: CENTER, regionName: "画面中间（首领）" });
      await S.cmd(`execute in ${TW} run minecraft:kill ${sel}`);
      await t.sleep(1000);
      await S.cmd(`execute in ${TW} positioned ${AX} ${AY} ${AZ} run minecraft:kill @e[type=!player,distance=..40]`);
      await t.sleep(1500);
    }
    await S.cmd(`minecraft:attribute ${NAME} minecraft:block_interaction_range base reset`).catch(() => {});
    await S.cmd(`execute in ${TW} run minecraft:forceload remove ${AX - R} ${AZ - R} ${AX + R} ${AZ + R}`).catch(() => {});

    t.step("回主世界，背包里放满月相道具，打开背包看图标");
    await c.chat("jh twilight back", 4000);
    await c.chat("gamemode survival", 1000);
    const src = fs.readFileSync(path.join(t.ctx.root, "custom/jianghu/src/main/java/site/zefx/jianghu/MoonItems.java"), "utf8");
    const ids = [...src.matchAll(/^\s*def\("(\w+)"/gm)].map((m) => m[1]);
    t.check(ids.length >= 30, `从 MoonItems.java 读到 ${ids.length} 件道具`);
    for (let i = 0, page = 1; i < ids.length; i += 36, page++) {
      await S.cmd(`clear ${NAME}`);
      for (const id of ids.slice(i, i + 36)) await c.chat(`jh give ${NAME} ${id} 1`, 350);
      await t.sleep(1500);
      await c.key("e", 1500);
      await c.xdo("mousemove", "1270", "710"); // 鼠标移到角落，免得挡住格子、弹出说明
      await t.sleep(600);
      await shot(`c04-items-${page}`, `背包第 ${page} 批（${ids.slice(i, i + 36).length} 件）：每格都是有自己样子的道具图标（箭、药水、宝石、卷轴等），不是紫黑方块，也不全是同一种纸/原版物品`, { region: [0.3, 0.15, 0.7, 0.85], regionName: "背包界面" });
      await c.key("Escape", 500);
    }
    await S.cmd(`clear ${NAME}`);

    t.step("单独拍建筑魔杖图标");
    await S.cmd(`clear ${NAME}`);
    await c.chat(`jh give ${NAME} build_wand 1`, 1200);
    await t.sleep(1200);
    await c.key("e", 1500);
    await c.xdo("mousemove", "1270", "710"); // 鼠标移到角落，免得挡住格子、弹出说明
    await t.sleep(600);
    await shot("c048-build-wand", "背包里有建筑魔杖图标：自绘的魔杖（斜向手柄 + 金色/青蓝色杖头像素图），不是原版火焰棒，也不是紫黑缺贴图", { region: [0.3, 0.15, 0.7, 0.85], regionName: "背包界面" });
    await c.key("Escape", 500);
    await S.cmd(`clear ${NAME}`);

    t.step("拍匠造台部件和工具图标");
    await S.cmd(`clear ${NAME}`);
    for (const cmd of [
      "uitest tinkers givepart pickaxe_head iron",
      "uitest tinkers givepart sword_blade diamond",
      "uitest tinkers givepart axe_head gold",
      "uitest tinkers givepart shovel_head copper",
      "uitest tinkers givepart handle wood",
      "uitest tinkers givepart handle stone",
      "uitest tinkers givepart binding netherite",
      "uitest tinkers givepart binding iron",
      "uitest tinkers givetool pickaxe iron wood iron",
      "uitest tinkers givetool sword diamond gold iron",
      "uitest tinkers givetool axe gold iron iron",
      "uitest tinkers givetool shovel copper diamond wood",
      "uitest tinkers givetool pickaxe netherite wood netherite",
      "uitest tinkers givetool sword stone wood wood",
      "uitest tinkers givetool pickaxe wood gold wood",
    ]) await c.chat(cmd, 250);
    await t.sleep(1500);
    await c.key("e", 1500);
    await c.xdo("mousemove", "1270", "710"); // 鼠标移到角落，免得挡住格子、弹出说明
    await t.sleep(600);
    await shot("c049-tinkers-items", "背包里 15 件匠造台物品：8 件部件（幻翼膜底、自绘部件图标：铁镐头、钻石剑刃、金斧头、铜锹头、木手柄、石手柄、下界合金绑定结、铁绑定结，颜色区分材料）和 7 把工具（铁头木柄镐、钻石头金柄剑、金头铁柄斧、铜头钻石柄锹、下界合金头木柄镐、石头木柄剑、木头金柄镐，各自有不同的工具造型和材料配色，带木柄和绑带），不是紫黑缺贴图，也不是同一张原版图标", { region: [0.3, 0.15, 0.7, 0.85], regionName: "背包界面" });
    await c.key("Escape", 500);
    await S.cmd(`clear ${NAME}`);

    t.step("拍村民民兵外观：铁甲+铁剑、钻石甲+弓（隐形村民+玩家模型 Mannequin 显示六格装备和铭牌）");
    const MX = 340, MY = 140, MZ = 340;
    await arena(t, MX, MY, MZ, 8, "grass_block", 8);
    await S.cmd("minecraft:time set 6000");
    await S.cmd("minecraft:weather clear");
    const ownerUuid = offlineUuid(NAME);
    const home = `world;${MX};${MY};${MZ}`;
    const militiaNbt = (tag, slot, hand, armor) => `{NoAI:1b,PersistenceRequired:1b,Tags:["${tag}"],Rotation:[0f,0f],equipment:{mainhand:{id:"minecraft:${hand}",count:1},head:{id:"minecraft:${armor}_helmet",count:1},chest:{id:"minecraft:${armor}_chestplate",count:1},legs:{id:"minecraft:${armor}_leggings",count:1},feet:{id:"minecraft:${armor}_boots",count:1}},BukkitValues:{"miniworld:militia":1b,"miniworld:militia_owner":"${ownerUuid}","miniworld:militia_home":"${home}","miniworld:militia_slot":${slot}i}}`;
    await S.cmd(`minecraft:summon villager ${MX + 0.5} ${MY} ${MZ + 0.5} ${militiaNbt("mwt_shot_militia1", 0, "iron_sword", "iron")}`);
    await S.cmd(`minecraft:summon villager ${MX + 3.5} ${MY} ${MZ + 0.5} ${militiaNbt("mwt_shot_militia2", 1, "bow", "diamond")}`);
    for (const tag of ["mwt_shot_militia1", "mwt_shot_militia2"]) {
      await S.cmd(`minecraft:attribute @e[tag=${tag},limit=1] minecraft:movement_speed base set 0`).catch(() => {});
      let ok = false;
      for (let i = 0; i < 30 && !ok; i++) {
        const line = await S.cmd(`uitest militiavisual @e[tag=${tag},limit=1]`, /uitest militiavisual/, 5000).catch(() => "");
        ok = /count=1/.test(line) && /\svtype=MANNEQUIN\b/.test(line) && /\sotype=VILLAGER\b/.test(line)
          && /\soinvisible=true\b/.test(line) && /\sonameVisible=false\b/.test(line)
          && /\sname=民兵_·_(战士|弓箭手)(?=\s|$)/.test(line) && /\sdesc=-/.test(line)
          && /\shead=(IRON|DIAMOND)_HELMET\b/.test(line) && /\schest=(IRON|DIAMOND)_CHESTPLATE\b/.test(line)
          && /\shand=(IRON_SWORD|BOW)\b/.test(line) && /\soff=AIR\b/.test(line);
        if (!ok) await t.sleep(300);
      }
      if (!ok) bad.push(`${tag} 的视觉 Mannequin 没生成或装备/铭牌没同步`);
    }
    const aimAt = async (x) => {
      // 用 yaw/pitch 明确对准胸口：控制台 tp … facing 以脚底为起点算俯仰，会仰头把民兵压到画面底部
      const cx = x, cy = MY, cz = MZ + 4.3;
      const dx = x - cx, dz = (MZ + 0.5) - cz, dy = (MY + 1.05) - (cy + 1.62);
      const yaw = (Math.atan2(-dx, dz) * 180) / Math.PI;
      const pitch = (-Math.atan2(dy, Math.hypot(dx, dz)) * 180) / Math.PI;
      await S.cmd(`minecraft:tp ${NAME} ${cx.toFixed(2)} ${cy} ${cz.toFixed(2)} ${yaw.toFixed(1)} ${pitch.toFixed(1)}`);
    };
    await aimAt(MX + 0.5); // 先传过去等新区域的地形和民兵画出来，否则第一张民兵图只有天空
    await t.sleep(6000);
    for (const m of [
      { tag: "mwt_shot_militia1", x: MX + 0.5, name: "c046-militia-iron", expect: "村民民兵（村民本体隐形，显示为原版玩家模型/史蒂夫外观的 Mannequin）：身穿原版铁头盔、铁胸甲、铁护腿、铁靴子，手里只拿着一把铁剑（不是两把）；装备位置和身体对齐自然，头顶只有「民兵 · 战士」名字，没有多出来的人偶默认标签/描述文字；没有紫黑缺贴图，也没有盔甲架或第二个模型" },
      { tag: "mwt_shot_militia2", x: MX + 3.5, name: "c047-militia-diamond", expect: "村民民兵（村民本体隐形，显示为原版玩家模型/史蒂夫外观的 Mannequin）：身穿原版钻石头盔、钻石胸甲、钻石护腿、钻石靴子，手里只拿着一把弓（不是两把）；装备位置和身体对齐自然，头顶只有「民兵 · 弓箭手」名字，没有多出来的人偶默认标签/描述文字；没有紫黑缺贴图，也没有盔甲架或第二个模型" },
    ]) {
      await aimAt(m.x);
      await t.sleep(3000);
      await shot(m.name, m.expect, { region: CENTER, regionName: "画面中间（民兵）" });
    }
    await S.cmd(`minecraft:kill @e[tag=mwt_shot_militia1]`).catch(() => {});
    await S.cmd(`minecraft:kill @e[tag=mwt_shot_militia2]`).catch(() => {});
    await t.sleep(600);

    t.step("召唤精灵猫，对准它截图");
    await S.cmd(`minecraft:tp ${NAME} ${SX + 0.5} ${SY} ${SZ + 0.5} -90 10`);
    await t.sleep(2500);
    await c.chat("spirit summon cat", 3000);
    const catSel = `@e[type=minecraft:cat,limit=1,nbt={BukkitValues:{"miniworld:spirit_owner":"${offlineUuid(NAME)}"}}]`;
    const hasCat = await S.cmd(`execute if entity ${catSel}`, /Test passed|Test failed/, 5000).catch((e) => String(e));
    if (!/passed/.test(hasCat)) bad.push("精灵猫没召唤出来");
    else {
      await S.cmd(`data merge entity ${catSel} {NoAI:1b}`).catch(() => {});
      // 精灵会被插件拉回到玩家前方约 1.8 格，所以不去摆猫，而是读它现在的位置，把镜头退后一点、算好朝向对准它
      // （2026-12-20 第一次用 tp … facing 时镜头没转过去，猫只露在画面最下面）
      for (const wait of [2500, 2500]) {
        const posLine = await S.cmd(`data get entity ${catSel} Pos`, /has the following entity data/, 8000);
        const [x, y, z] = (posLine.match(/-?[\d.]+(?=d)/g) || []).map(Number);
        const [cx, cy, cz] = [x - 3.2, y, z]; // 站在猫西边 3.2 格
        const dx = x - cx, dz = z - cz, dy = (y + 0.35) - (cy + 1.62);
        const yaw = (Math.atan2(-dx, dz) * 180) / Math.PI;
        const pitch = (-Math.atan2(dy, Math.hypot(dx, dz)) * 180) / Math.PI;
        await S.cmd(`minecraft:tp ${NAME} ${cx.toFixed(2)} ${cy.toFixed(2)} ${cz.toFixed(2)} ${yaw.toFixed(1)} ${pitch.toFixed(1)}`);
        await t.sleep(wait);
      }
      await shot("c045-spirit-cat", "精灵猫：画面中间一只猫（原版猫模型），头上名字是中文「猫」（前面带主人的等级前缀，是原版宠物显示主人队伍前缀的行为）；画面正常没有紫黑方块", { region: CENTER, regionName: "画面中间（精灵）" });
    }

    t.step("打开原生 Dialog 主菜单截图");
    await c.chat("menu", 2500);
    await shot("c05-menu", "Paper 原生 Dialog 主菜单：标题「迷你世界菜单」、状态说明（含连续天数和「连续加成：金币 ×1.0（再连续 N 天到 ×1.1）」、等级升级进度与「下一级 Lv.X 名称·奖励（差H小时）」或满级提示、「今日复活：剩 5 次 · 番茄 0 个」和「在线 N 人 · 专注中 M 人」摘要行）和整齐的中文按钮（专注/网页、新手指南、今日复活、商店、等级奖励、精灵伙伴、我的家、我的领地、在线玩家、传送与回城、飞行与外观、随身工具、消息与设置等）", { region: CENTER, regionName: "原生菜单" });
    await c.key("Escape", 500);
    t.step("箱子界面：匠造台主页、做部件网格、组装工具");
    await c.chat("zao", 2000);
    await shot("c05b-tinkers-home", "箱子界面「匠造台」：3 个入口按钮——做部件（锻造台图标）、组装工具（工作台图标）、材料图鉴（书图标）和返回主菜单（箭头），其余是灰色玻璃板补底，中文正常", { region: CENTER, regionName: "匠造台界面" });
    await c.key("Escape", 500);
    await c.chat("uitest tinkers open parts", 1800);
    await shot("c05c-tinkers-parts", "箱子界面「匠造 · 做部件」：6 行 × 7 列彩色部件图标，每行形状不同（镐头/剑刃/斧头/锹头/手柄/绑定结），每列材料颜色不同（木棕、石灰、铜橙、铁白、金黄、钻青、下界合金深灰），第 0 列是纸标签，右下是返回；不是紫黑方块，也不是一排排同样的纸", { region: [0.15, 0.05, 0.85, 0.95], regionName: "做部件网格" });
    await c.key("Escape", 500);
    await c.chat("uitest tinkers open assemble", 1800);
    await shot("c05d-tinkers-assemble", "箱子界面「匠造 · 组装工具」：中间一排 4 个带木柄的工具图标（镐、剑、斧、锹），右下是返回；工具图标各自样子正常，不是紫黑方块", { region: CENTER, regionName: "组装工具界面" });
    await c.key("Escape", 500);
    await c.chat("cun", 1500);
    await shot("c05e-villagehall", "箱子界面「村公所」：收集包（箱子图标）、出货箱（箱子图标）、每日求助（纸图标）、村长的好感（红色郁金香，「村长的好感：X / 10（陌生）」）和返回主菜单（箭头），其余灰色玻璃板补底，中文正常", { region: CENTER, regionName: "村公所界面" });
    await c.key("Escape", 500);
    await c.chat("uitest stardew open ship", 1800);
    await shot("c05f-villagehall-ship", "箱子界面「出货箱」：槽 4「今日收购」写今日已收购 X / 10 金币，下方三排农产品、渔获和料理图标加中文名（小麦、胡萝卜、马铃薯、甜菜根、南瓜、西瓜、苹果、甜浆果、鸡蛋、鳕鱼、鲑鱼、热带鱼、河豚、面包、曲奇、烤马铃薯、南瓜派、蛋糕、金胡萝卜、红蘑菇），格子整齐、无紫黑缺贴图", { region: [0.15, 0.05, 0.85, 0.95], regionName: "出货箱界面" });
    await c.key("Escape", 500);
    t.step("原生 Dialog 子页：我的家、我的领地、在线玩家、今日复活、新手指南");
    const dialogPages = [
      ["homes", "c06-homes", "原生 Dialog「我的家」页：写着家的数量上限（管理员 OP 为不限）和已设 0 个，按钮有「在脚下新建家：home」「返回主菜单」"],
      ["claims", "c07-claims", "原生 Dialog「我的领地」页：写着圈地方式、脚下状态、剩余格数、我的领地（0 块），按钮有谁有权限、爆炸开关、信任玩家…、放弃脚下这块、放弃全部领地、卡住了、返回主菜单"],
      ["players", "c08-players", "原生 Dialog「在线玩家」页：说明在线玩家 0 人（不含自己），没有好友时不显示专注状态，按钮有接受传送、拒绝传送、附近的人、返回主菜单"],
      ["revive", "c09-revive", "原生 Dialog「今日复活」页：写「今日复活：剩 5 次 · 番茄 0 个」、当天日期与未锁定状态、每天基础 5 次 + 番茄 0 次 − 已用 0 次、番茄加成规则（25/45 分钟=1/2 个、60/90 分钟=3/4 个）、锁定时自动扣 1 个进服和 0 点刷新，按钮有「打开专注网页」「返回主菜单」"],
      ["guide", "c10-guide", "原生 Dialog「新手指南」页：6 条编号说明（1 专注网页、2 设家、3 等级奖励、4 圈地并信任、5 暮色门 Lv.20、6 世界事件），每条一行不折行，按钮有「1. 打开专注网页」「设置网页密码」「2. 设第一个家」「3. 看等级奖励」「4. 圈地并信任朋友」「5. 暮色世界怎么去」「6. 看世界事件」「返回主菜单」"],
    ];
    for (const [page, name, expect] of dialogPages) {
      await c.chat(`uitest dialog ${page}`, 2200);
      await shot(name, expect, { region: CENTER, regionName: "原生菜单" });
      await c.key("Escape", 500);
    }
    await c.chat("spirit recall", 1000);
    await c.chat("jh adminmode off", 1000);
    if (bad.length) throw new Error(`有 ${bad.length} 张截图没过像素检查：\n` + bad.join("\n"));
  },
};
