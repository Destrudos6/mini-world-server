// 真客户端截图（只在 full 模式跑）：官方 26.3 客户端（离线账号 Hachimew，自动接受服务器资源包）进测试服，
// 对准暮色三首领、打开背包看月相道具图标、打开 MCGUI 菜单的各个页面，逐张截图 + 像素规则检查。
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
  title: "真客户端截图：首领模型、道具图标、菜单页面",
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
    await S.cmd(`execute in ${TW} positioned as ${NAME} run kill @e[type=!player,distance=..64]`);
    await shot("c02-twilight", "暮色世界出生点：昏暗的黄昏色天空、暮色森林的高树和地面，画面正常", { region: CENTER, regionName: "画面中间" });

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

    t.step("打开 MCGUI 菜单，逐页截图");
    await c.chat("menu", 7000); // MCGUI 用地图画界面，软件渲染下要几秒
    await shot("c05-menu", "MCGUI 网页式主菜单：深色面板、中文按钮（商店、领地、家、玩家、等级、暮色、管理员…）带图标，排版整齐不重叠", { region: CENTER, regionName: "菜单" });
    const dir = "u-" + offlineUuid(NAME).slice(0, 8);
    const pages = [
      ["shop", "商店页：分类标签、商品格子（图标+名字+价格）、底部购买栏和余额"],
      ["levels-0", "等级页：等级列表（名称、门槛小时、奖励），当前等级高亮"],
      ["players", "玩家页：在线玩家列表（头像/名字）和传送请求等按钮"],
      ["claims", "领地页：领地说明和按钮"],
      ["homes", "家页：家列表（没有家时有提示）和设家按钮"],
      ["spirit", "精灵页：已结契 1/6，猫一行显示「已召唤」和技能、召回按钮，写明专注解锁二阶/三阶的小时数；中文正常不截断"],
      ["twilight", "暮色说明页：建门方法、解锁条件、三个首领介绍"],
      ["admin", "管理首页：管理模式开关和各分类标签（玩家、世界、月相、暮色、系统）"],
      ["admin-players", "管理 · 玩家：选择玩家、改等级/金币等按钮"],
      ["admin-world", "管理 · 世界：时间、天气等按钮"],
      ["admin-moon", "管理 · 月相：血月/黑月/死月、月相凋零按钮"],
      ["admin-twilight", "管理 · 暮色：去暮色世界、召唤三个首领按钮"],
      ["admin-system", "管理 · 系统：重载、资源包等按钮"],
      ["moonitems-1", "管理 · 月相道具第 1 页（血月）：顶部 4 个分类标签，下面是只有文字的格子（中文名 + 道具 id，按设计没有图标），点了给自己"],
      ["moonitems-2", "月相道具第 2 页（黑月）：同上，文字格子"],
      ["moonitems-3", "月相道具第 3 页（死月 · 凋零武器）：同上，凋零武器格子高亮"],
      ["moonitems-4", "月相道具第 4 页（暮色）：首领信物和首领奖励，文字格子"],
    ];
    for (const [pg, expect] of pages) {
      if (!fs.existsSync(S.file(`plugins/MCGUI/pages/jh/${dir}/${pg}.html`)) && !fs.existsSync(S.file(`plugins/MCGUI/pages/jh/${dir}/${pg}`))) {
        const has = fs.existsSync(S.file(`plugins/MCGUI/pages/jh/${dir}`)) ? fs.readdirSync(S.file(`plugins/MCGUI/pages/jh/${dir}`)).join("、") : "（没有这个目录）";
        t.note(`页面 ${pg} 不在 plugins/MCGUI/pages/jh/${dir}/（有：${has}）`);
      }
      await S.cmd(`mcgui open jh/${dir}/${pg} ${NAME}`);
      await t.sleep(6000);
      await shot(`c06-page-${pg}`, expect, { region: CENTER, regionName: "页面" });
    }
    await S.cmd(`mcgui close ${NAME}`).catch(() => {});
    await c.chat("spirit recall", 1000);
    await c.chat("jh adminmode off", 1000);
    if (bad.length) throw new Error(`有 ${bad.length} 张截图没过像素检查：\n` + bad.join("\n"));
  },
};
