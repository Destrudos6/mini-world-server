// 资源包下发：插件开服时合成资源包（菜单界面 + 首领模型 + 道具外观）→ 传到网页 → 玩家进服时服务器发包请求，
// 地址指向网页 /pack.zip?v=<sha1>，sha1 和实际下载到的文件一致；拒绝也能正常玩（可选包）。
import fs from "node:fs";
import { sha1 } from "../harness/util.mjs";

export default {
  title: "资源包下发流程（地址、哈希、可选）",
  async run(t) {
    t.step("插件合成的包已经传到网页");
    const local = fs.readFileSync(t.server.file("plugins/MiniWorld/pack.zip"));
    const localSha = sha1(local);
    const webSha = (await (await fetch(t.worker.url + "/pack.sha1")).text()).trim();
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

    t.step("按请求里的地址下载，校验哈希和内容");
    const r = await fetch(req.url);
    t.eq(r.status, 200, "下载 /pack.zip 成功");
    const buf = Buffer.from(await r.arrayBuffer());
    t.eq(sha1(buf), req.hash, "下载到的文件 sha1 和请求一致（客户端不会报「哈希不对」）");
    const txt = buf.toString("latin1");
    for (const f of ["pack.mcmeta", "credits.txt", "assets/jianghu/"]) t.check(txt.includes(f), `包里有 ${f}`);

    t.step("拒绝资源包的玩家也能正常进服、收到说明");
    const h = await t.bot("Hachimew", { acceptPack: false });
    await h.waitMsg(/没下载外观包也能正常玩/, 8000);
    h.cmd("menu");
    await h.waitWindow(/^菜单$/);
    t.check(true, "没装包的玩家 /menu 打开的是箱子菜单");
  },
};
