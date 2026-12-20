// 品牌统一、中文反馈、进服通知屏蔽：插件名 MiniWorld、旧数据目录迁移、聊天前缀「迷你世界」、
// 网页品牌、背包中文界面、进/退服不广播，以及各插件中文配置文件就位。
import fs from "node:fs";
import { resetPlayer, setLevel, waitWebPlayer } from "./_lib.mjs";

export default {
  title: "中文补丁、品牌统一与进服通知",
  async run(t) {
    t.step("旧数据目录已迁移到 plugins/MiniWorld，旧 plugins/JiangHu 不再存在");
    t.check(fs.existsSync(t.server.file("plugins/MiniWorld/config.yml")), "plugins/MiniWorld/config.yml 存在");
    t.check(!fs.existsSync(t.server.file("plugins/JiangHu")), "旧目录 plugins/JiangHu 已迁走");

    t.step("控制台显示插件名 MiniWorld");
    const log = fs.readFileSync(t.server.file("logs/latest.log"), "utf8");
    t.check(/Enabling MiniWorld/.test(log), "服务端日志出现 Enabling MiniWorld");

    t.step("插件聊天前缀统一为「迷你世界」");
    const p = await t.bot("TestPlayer");
    await resetPlayer(t, "TestPlayer");
    await setLevel(t, p, 0); // 前面的剧本可能把 TestPlayer 升到 Lv.1，先降回 0 保证断言可重复
    await waitWebPlayer(t, "TestPlayer");
    let info = null;
    for (let i = 0; i < 4 && !(info && /等级：.*初入书途/.test(info.text)); i++) {
      await t.sleep(3000); // 进服后等插件首次同步网页数据（每 5 秒一次）
      try { info = await p.ask("jh info", /\[迷你世界\]/, 4000); } catch {}
    }
    t.check(info && /等级：.*初入书途/.test(info.text), "/jh info 显示等级「初入书途」");
    t.check(/\[迷你世界\]/.test(info.text), `插件消息前缀是 [迷你世界]（实际：${info.text}）`);
    t.check(!/\[专注\]/.test(info.text), "不再出现旧的 [专注] 前缀");

    t.step("随身背包是中文界面「随身背包」");
    await setLevel(t, p, 7);
    p.cmd("backpack");
    await p.waitWindow(/^随身背包$/, 8000);
    p.closeWindow();
    await p.ask("jh info", /\[迷你世界\]/, 5000);

    t.step("进出服不广播玩家进退服消息");
    const m = p.mark();
    const h = await t.bot("Hachimew");
    await t.sleep(1200);
    await h.quit();
    await t.sleep(1200);
    const seen = p.msgs.slice(m).map((x) => x.text);
    t.check(!seen.some((s) => /joined the game|加入了游戏|加入了服务器|left the game|退出了游戏/i.test(s)), `没有进退服广播（收到：${seen.join(" | ") || "无"}）`);
    t.check(!seen.some((s) => /Hachimew.*(joined|left|加入|退出)/i.test(s)), "没有带玩家名的进退服提示");

    t.step("网页标题和页头品牌是「迷你世界」");
    const html = await (await fetch(t.worker.url + "/")).text();
    t.check(/<title>迷你世界<\/title>/.test(html), "网页 <title> 是迷你世界");
    t.check(/class="logo">迷你世界</.test(html), "网页页头 logo 是迷你世界");
    t.check(!/<title>专注<\/title>/.test(html), "网页标题不再是「专注」");

    t.step("各插件中文配置与消息文件已就位");
    const has = (rel, text) => {
      const s = fs.readFileSync(t.server.file(rel), "utf8");
      t.check(s.includes(text), `${rel} 含中文「${text}」`);
    };
    has("plugins/GriefPreventionData/messages.yml", "现在会遵守领地规则。");
    has("plugins/CoreProtect/language.yml", "查询结果");
    has("plugins/TAB/messages.yml", "重新加载成功");
    has("plugins/TAB/config.yml", "迷你世界");
    has("plugins/AxGraves/messages.yml", "插件已成功重新加载");
    has("plugins/ClickVillagers/lang/en_US.json", "认领村民");
    has("plugins/SimpleBackpack/lang/messages_en.yml", "随身背包");
    has("plugins/magnetic/translations/en_us.properties", "背包满了");
    has("plugins/Timber/effects.yml", "爱心");
    has("plugins/GSit/config.yml", "lang: zh_cn");
    has("plugins/SkinsRestorer/config.yml", "locale: zh_cn");
  },
};
