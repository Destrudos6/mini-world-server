// 暮色三首领：管理员在暮色世界用管理菜单 / 命令召唤 → Boss 血条出现 → 打死（控制台 damage 加速，伤害记在管理员头上）
// → 全服广播谁击败了、掉了什么 → 捡起奖励道具。
import { adminOn, adminOff, resetPlayer, dimension, collectDrops } from "./_lib.mjs";

const BOSSES = [
  { id: "naga", name: "娜迦", type: "silverfish", rewards: /娜迦鳞甲/ },
  { id: "lich", name: "巫妖", type: "skeleton", rewards: /巫妖法杖|巫妖王冠/ },
  { id: "hydra", name: "九头蛇", type: "ravager", rewards: /九头蛇之牙/ },
];

export default {
  title: "三个首领召唤、击败、掉奖励",
  timeout: 300000,
  async run(t) {
    const h = await t.bot("Hachimew");
    await resetPlayer(t, "Hachimew");
    await adminOn(t, h);
    h.cmd("gamemode creative"); // 管理员用创造模式打 Boss，免得被巫妖射死、回主世界
    await t.sleep(1000);
    const bars = [];
    h.bot.on("bossBarCreated", (b) => bars.push(String(b.title)));

    t.step("管理菜单 → 暮色 → 去暮色世界");
    h.cmd("menu");
    await h.waitWindow(/^菜单$/);
    await h.click(/^管理员$/);
    await h.waitWindow(/^管理员/);
    await h.click(/^暮色$/);
    await h.waitWindow(/管理员 · 暮色/);
    await h.click(/^去暮色世界$/);
    await t.sleep(4000);
    t.check(/twilight/.test(await dimension(t, "Hachimew")), "管理员直达暮色世界");
    await t.server.cmd("execute in minecraft:world_twilight run minecraft:gamerule spawn_mobs false");
    await t.server.cmd("execute in minecraft:world_twilight positioned 0 0 0 run kill @e[type=!player,distance=0..]"); // 清掉周围的怪，免得干扰

    for (const [i, b] of BOSSES.entries()) {
      t.step(`召唤${b.name}（${i === 0 ? "菜单按钮 + 确认" : "命令 /jh twilight summon " + b.id}）`);
      const m = h.mark();
      const bm = bars.length;
      if (i === 0) {
        h.cmd("menu");
        await h.waitWindow(/^菜单$/);
        await h.click(/^管理员$/);
        await h.waitWindow(/^管理员/);
        await h.click(/^暮色$/);
        await h.waitWindow(/管理员 · 暮色/);
        await h.click(new RegExp(`^召唤${b.name}$`));
        await h.waitWindow(new RegExp(`召唤${b.name}`));
        await h.click(/^确定$/);
      } else {
        h.cmd(`jh twilight summon ${b.id}`);
      }
      await t.sleep(2500);
      const sel = `@e[type=minecraft:${b.type},limit=1,nbt={BukkitValues:{"jianghu:tw_boss":"${b.id}"}}]`;
      const found = await t.server.cmd(`execute in minecraft:world_twilight if entity ${sel}`, /Test passed|Test failed/, 8000);
      t.check(/passed/.test(found), `${b.name} 出现了（带 tw_boss=${b.id} 标记的 ${b.type}）`);
      for (let k = 0; k < 20 && !bars.slice(bm).some((x) => x.includes(b.name)); k++) await t.sleep(250);
      t.check(bars.slice(bm).some((x) => x.includes(b.name)), `出现了「${b.name}」Boss 血条（收到：${bars.slice(bm).join("、") || "无"}）`);

      t.step(`击败${b.name}`);
      const posLine = await t.server.cmd(`data get entity ${sel} Pos`, /has the following entity data/, 8000);
      const pos = (posLine.match(/-?[\d.]+(?=d)/g) || []).map(Number);
      await t.server.cmd(`damage ${sel} 5000 minecraft:player_attack by Hachimew`);
      const win = await h.waitMsg(new RegExp(`Hachimew 击败了首领 ${b.name}，掉落了 \\[(.+)\\]`), 10000, m);
      const reward = win.text.match(/掉落了 \[(.+)\]/)[1];
      t.check(b.rewards.test(reward), `掉落的奖励是「${reward}」`);

      t.step(`走过去捡起${reward}`);
      if (pos.length === 3) {
        await t.server.cmd(`minecraft:execute in minecraft:world_twilight run minecraft:tp Hachimew ${pos[0]} ${pos[1] + 0.5} ${pos[2]}`);
        await t.sleep(1500);
        await collectDrops(t, h, "minecraft:world_twilight");
        await h.waitItem(new RegExp(reward), 5000);
        t.check(h.has(/diamond|钻石/), "还掉了钻石");
      } else t.note(`没读到 ${b.name} 的位置，跳过捡东西`);
      await t.server.cmd("clear Hachimew");
      await t.sleep(1000);
    }
    t.step("回主世界、关管理模式");
    await t.server.cmd("execute in minecraft:world_twilight run minecraft:gamerule spawn_mobs true");
    h.cmd("jh twilight back");
    await t.sleep(3000);
    await adminOff(t, h);
  },
};
