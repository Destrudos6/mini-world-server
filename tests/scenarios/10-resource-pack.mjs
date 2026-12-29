// 资源包下发：插件开服时合成资源包（首领模型 + 道具外观，菜单已是原生 Dialog 不再含 MCGUI）→ 传到网页 → 玩家进服时服务器发包请求，
// 地址指向网页 /pack.zip?v=<sha1>，sha1 和实际下载到的文件一致；拒绝也能正常玩（可选包）。
import fs from "node:fs";
import path from "node:path";
import zlib from "node:zlib";
import { sha1 } from "../harness/util.mjs";

// 按 zip 中央目录解出所有文件：Java ZipOutputStream 写 DEFLATED 条目时本地头里大小是 0，直接搜字节会漏掉压缩后的内容
function unzip(buf) {
  let eocd = -1;
  for (let i = buf.length - 22; i >= Math.max(0, buf.length - 65557); i--) {
    if (buf.readUInt32LE(i) === 0x06054b50) { eocd = i; break; }
  }
  if (eocd < 0) throw new Error("不是合法的 zip（找不到中央目录结尾）");
  const count = buf.readUInt16LE(eocd + 10);
  let pos = buf.readUInt32LE(eocd + 16);
  const files = new Map();
  for (let n = 0; n < count; n++) {
    if (buf.readUInt32LE(pos) !== 0x02014b50) throw new Error("zip 中央目录损坏");
    const method = buf.readUInt16LE(pos + 10);
    const csize = buf.readUInt32LE(pos + 20);
    const nlen = buf.readUInt16LE(pos + 28), elen = buf.readUInt16LE(pos + 30), clen = buf.readUInt16LE(pos + 32);
    const name = buf.toString("utf8", pos + 46, pos + 46 + nlen);
    const lo = buf.readUInt32LE(pos + 42);
    const start = lo + 30 + buf.readUInt16LE(lo + 26) + buf.readUInt16LE(lo + 28);
    const data = buf.subarray(start, start + csize);
    if (!name.endsWith("/")) {
      if (method !== 0 && method !== 8) throw new Error(`不认识的压缩方式 ${method}：${name}`);
      files.set(name, method === 0 ? Buffer.from(data) : zlib.inflateRawSync(data));
    }
    pos += 46 + nlen + elen + clen;
  }
  return files;
}

export default {
  title: "资源包下发流程（地址、哈希、可选）",
  async run(t) {
    t.step("插件合成的包已经传到网页");
    // 先等插件这次开服真的合成完，避免读到残留的旧 pack.zip
    await t.server.waitLog(/资源包已合成：/, 30000, 0);
    let local = null;
    for (let i = 0; i < 40 && !local; i++) {
      try { local = fs.readFileSync(t.server.file("plugins/MiniWorld/pack.zip")); } catch { await t.sleep(500); }
    }
    if (!local) throw new Error("等 20 秒插件还没合成 plugins/MiniWorld/pack.zip");
    const localSha = sha1(local);
    // 本地 pack.zip 写完后插件才上传网页，等一下 /pack.sha1 变成这个哈希
    let webSha = "";
    for (let i = 0; i < 40; i++) {
      webSha = (await (await fetch(t.worker.url + "/pack.sha1")).text()).trim();
      if (webSha === localSha) break;
      await t.sleep(500);
    }
    t.eq(webSha, localSha, "网页 /pack.sha1 = 服务器 plugins/MiniWorld/pack.zip 的 sha1");
    t.note(`资源包大小 ${(local.length / 1024).toFixed(0)} KB`);
    t.check(local.length < 20e6, "资源包小于网页上限 20 MB");

    t.step("进服（接受资源包）：服务器发出包请求");
    const p = await t.bot("TestPlayer", { acceptPack: true });
    for (let i = 0; i < 30 && !p.packs.length; i++) await t.sleep(200);
    t.check(p.packs.length >= 1, `收到了资源包请求（${p.packs.length} 个）`);
    const req = p.packs[p.packs.length - 1];
    t.check(req.url.startsWith(t.worker.url + "/pack.zip?v="), `包地址指向网页：${req.url}`);
    t.eq(req.hash, localSha, "请求里带的 sha1 和包一致");
    t.eq(new URL(req.url).searchParams.get("v"), localSha, "地址里的 v= 也是这个 sha1");
    t.eq(!!req.forced, false, "包是可选的（不强制）");
    t.check(!/菜单界面/.test(req.prompt || ""), `资源包提示不再提菜单界面（实际：${req.prompt}）`);

    t.step("按请求里的地址下载，校验哈希和内容");
    const r = await fetch(req.url);
    t.eq(r.status, 200, "下载 /pack.zip 成功");
    const buf = Buffer.from(await r.arrayBuffer());
    t.eq(sha1(buf), req.hash, "下载到的文件 sha1 和请求一致（客户端不会报「哈希不对」）");
    const files = unzip(buf);
    for (const f of ["pack.mcmeta", "credits.txt"]) t.check(files.has(f), `包里有 ${f}`);
    t.check([...files.keys()].some((n) => n.startsWith("assets/jianghu/")), "包里有 assets/jianghu/ 道具外观");
    const mcmeta = files.get("pack.mcmeta").toString("utf8");
    const credits = files.get("credits.txt").toString("utf8");
    t.check(mcmeta.includes("暮色世界和特殊道具的外观"), `pack.mcmeta 是新描述（${mcmeta}）`);
    t.check(!/菜单界面/.test(mcmeta), `pack.mcmeta 描述不再提菜单界面（实际：${mcmeta}）`);
    t.check(credits.includes("BetterModel"), "credits.txt 能解压读出来（不是空内容）");
    t.check(!/菜单界面/.test(credits), "包内署名不再写 MCGUI 菜单界面");
    t.check(files.has("assets/jianghu/textures/item/build_wand.png"), "包里有建筑魔杖贴图 assets/jianghu/textures/item/build_wand.png");
    t.check(files.has("assets/jianghu/models/item/build_wand.json"), "包里有建筑魔杖模型 assets/jianghu/models/item/build_wand.json");
    const blazeItems = files.get("assets/minecraft/items/blaze_rod.json");
    t.check(!!blazeItems, "包里有 assets/minecraft/items/blaze_rod.json（火焰棒物品定义）");
    t.check(!!blazeItems && blazeItems.toString("utf8").includes("jianghu:build_wand"), "blaze_rod 物品定义把建筑魔杖指向 jianghu:build_wand 模型");
    t.check(credits.includes("build_wand"), "credits.txt 里有 build_wand 的贴图来源");

    t.step("记分板 HUD 字体：独立 hud.json + 4 个自绘图标，不动原版 default.json");
    const hf = files.get("assets/jianghu/font/hud.json");
    t.check(!!hf, "包里有独立字体 assets/jianghu/font/hud.json");
    t.check(!files.has("assets/minecraft/font/default.json"), "包不覆盖 assets/minecraft/font/default.json");
    let hudFont = null;
    try { hudFont = JSON.parse(hf.toString("utf8")); } catch {}
    const providers = hudFont?.providers || [];
    t.eq(providers.length, 4, "hud.json 有 4 个 bitmap 图标");
    const wantGlyphs = ["\uE100", "\uE101", "\uE102", "\uE103"];
    const wantNames = ["hud_thirst_full", "hud_thirst_empty", "hud_sanity_full", "hud_sanity_empty"];
    for (let i = 0; i < 4; i++) {
      const pr = providers[i] || {};
      t.eq(pr.type, "bitmap", `第 ${i + 1} 个图标是 bitmap`);
      t.eq(pr.file, `jianghu:font/${wantNames[i]}.png`, `第 ${i + 1} 个图标指向 ${wantNames[i]}.png`);
      t.eq(pr.chars?.[0], wantGlyphs[i], `第 ${i + 1} 个图标字符是 U+E10${i}（chars 每项是字符串行，不能嵌套数组）`);
      t.check(files.has(`assets/jianghu/textures/font/${wantNames[i]}.png`), `包里有图标贴图 assets/jianghu/textures/font/${wantNames[i]}.png`);
      const png = files.get(`assets/jianghu/textures/font/${wantNames[i]}.png`);
      t.check(!!png && png.length > 30 && png.subarray(1, 4).toString() === "PNG", `${wantNames[i]}.png 是有效 PNG`);
    }
    t.check(credits.includes("assets/jianghu/font/hud.json") && credits.includes("hud_thirst_full") && /CC0/.test(credits), "credits.txt 登记了自绘 HUD 字体图标（CC0）");
    const manifest = fs.readFileSync(path.join(t.server.root, "custom/jianghu/src/main/resources/pack/files.txt"), "utf8").split(/\r?\n/).map((x) => x.trim());
    for (const f of ["assets/jianghu/font/hud.json", ...wantNames.map((n) => `assets/jianghu/textures/font/${n}.png`)])
      t.check(manifest.includes(f), `pack/files.txt 收录了 ${f}`);

    t.step("匠造台资源包：42 个部件图标、工具分层模型、物品定义和清单/署名");
    const texPath = (v) => {
      const str = String(v || "");
      const i = str.indexOf(":");
      return i < 0 ? "" : `assets/${str.slice(0, i)}/textures/${str.slice(i + 1)}.png`;
    };
    const casesOf = (path) => {
      const f = files.get(path);
      if (!f) return [];
      try { return (JSON.parse(f.toString("utf8")).model?.cases || []).map((c) => String(c.when || "")); } catch { return []; }
    };
    const phantomCases = casesOf("assets/minecraft/items/phantom_membrane.json");
    const partCases = phantomCases.filter((w) => /tinkers_part_/.test(w));
    t.eq(partCases.length, 42, "phantom_membrane 物品定义有 42 个匠造台部件 case（6 部件 × 7 材料）");
    for (const id of ["tinkers_part_pickaxe_head_wood", "tinkers_part_sword_blade_diamond", "tinkers_part_axe_head_gold",
      "tinkers_part_shovel_head_copper", "tinkers_part_handle_iron", "tinkers_part_binding_netherite"])
      t.check(phantomCases.some((w) => w.endsWith(id)), `phantom_membrane 有 case jianghu:${id}`);
    t.check(files.has("assets/jianghu/models/item/tinkers_part_pickaxe_head_iron.json"), "包里有 tinkers_part_pickaxe_head_iron 模型");
    t.check(files.has("assets/jianghu/textures/item/tinkers_part_binding_netherite.png"), "包里有 tinkers_part_binding_netherite 贴图");
    const pickCases = casesOf("assets/minecraft/items/iron_pickaxe.json");
    t.eq(pickCases.filter((w) => w.includes("tinkers_tool_pickaxe_iron_")).length, 7, "iron_pickaxe 物品定义有 7 个铁头镐 case（7 种手柄材料）");
    t.check(pickCases.some((w) => w.endsWith("tinkers_tool_pickaxe_iron_wood")), "iron_pickaxe 有铁头木柄镐 case");
    const swordCases = casesOf("assets/minecraft/items/diamond_sword.json");
    t.check(swordCases.some((w) => w.endsWith("slow_sword")), "diamond_sword 原有的 slow_sword case 还在");
    t.eq(swordCases.filter((w) => w.includes("tinkers_tool_sword_diamond_")).length, 7, "diamond_sword 有 7 个钻石头剑 case");
    const axeCases = casesOf("assets/minecraft/items/copper_axe.json");
    t.eq(axeCases.filter((w) => w.includes("tinkers_tool_axe_copper_")).length, 7, "copper_axe 有 7 个铜头斧 case");
    const toolModelPath = "assets/jianghu/models/item/tinkers_tool_pickaxe_iron_wood.json";
    const toolModel = files.get(toolModelPath);
    t.check(!!toolModel, `包里有工具模型 ${toolModelPath}`);
    let layers = {};
    try { layers = JSON.parse(toolModel.toString("utf8")).textures || {}; } catch {}
    for (const layer of ["layer0", "layer1", "layer2"]) {
      const png = texPath(layers[layer]);
      t.check(!!png && files.has(png), `工具模型 ${layer} 指向的贴图在包里（${png}）`);
    }
    t.check(credits.includes("匠造") && /tinkers_part_.*CC0/.test(credits), "credits.txt 写明了匠造台自绘图标和 CC0");
    for (const f of ["assets/minecraft/items/phantom_membrane.json", "assets/minecraft/items/iron_pickaxe.json",
      "assets/minecraft/items/diamond_sword.json", "assets/minecraft/items/copper_axe.json",
      "assets/jianghu/models/item/tinkers_part_pickaxe_head_iron.json", toolModelPath,
      "assets/jianghu/textures/item/tinkers_tool_pickaxe_handle_wood.png",
      "assets/jianghu/textures/item/tinkers_tool_pickaxe_head_iron.png"])
      t.check(manifest.includes(f), `pack/files.txt 收录了 ${f}`);

    t.step("拒绝资源包的玩家也能正常进服、收到说明");
    const h = await t.bot("Hachimew", { acceptPack: false });
    await h.waitMsg(/没下载外观包也能正常玩/, 8000);
    h.cmd("menu");
    await h.waitWindow(/^菜单$/);
    t.check(true, "没装包的玩家 /menu 打开的是箱子菜单");

    t.step("记分板 HUD：装了包用图标字体，没装包回退纯文字");
    await t.server.cmd("uitest vitals reset TestPlayer").catch(() => {});
    await t.server.cmd("uitest vitals reset Hachimew").catch(() => {});
    await t.server.cmd("uitest vitals set TestPlayer thirst 60").catch(() => {});
    await t.server.cmd("uitest vitals set TestPlayer sanity 72").catch(() => {});
    await t.server.cmd("uitest vitals set Hachimew thirst 60").catch(() => {});
    await t.server.cmd("uitest vitals set Hachimew sanity 72").catch(() => {});
    let pb = null, hb = null;
    for (let i = 0; i < 25; i++) {
      pb = p.sidebar();
      hb = h.sidebar();
      const pOk = pb?.lines.some((l) => l.includes("\uE100".repeat(6) + "\uE101".repeat(4)) && l.includes(" 60/100"))
        && pb?.lines.some((l) => l.includes("\uE102".repeat(7) + "\uE103".repeat(3)) && l.includes(" 72/100"));
      const hOk = hb?.lines.some((l) => /^口渴 60\/100$/.test(l)) && hb?.lines.some((l) => /^理智 72\/100$/.test(l));
      if (pOk && hOk) break;
      await t.sleep(300);
    }
    t.trace("装包记分板：" + (pb ? pb.lines.join(" | ") : "null"));
    t.trace("没装包记分板：" + (hb ? hb.lines.join(" | ") : "null"));
    t.check(!!pb && pb.lines.some((l) => l.includes("\uE100".repeat(6) + "\uE101".repeat(4)) && l.includes(" 60/100")), "装包玩家 HUD 口渴行用 10 个图标字符（6 满 4 空）+ 数值");
    t.check(!!pb && pb.lines.some((l) => l.includes("\uE102".repeat(7) + "\uE103".repeat(3)) && l.includes(" 72/100")), "装包玩家 HUD 理智行用 10 个图标字符（7 满 3 空）+ 数值");
    t.check(!!pb && !pb.lines.some((l) => /^口渴 60\/100$/.test(l)), "装包玩家不再显示纯文字的口渴行");
    t.check(!!hb && hb.lines.some((l) => /^口渴 60\/100$/.test(l)) && hb.lines.some((l) => /^理智 72\/100$/.test(l)), "没装包玩家回退纯文字且不含私有区字符");
    t.check(!!hb && !hb.lines.some((l) => /[\uE100-\uE103]/.test(l)), "没装包玩家记分板里没有图标字符");
  },
};
