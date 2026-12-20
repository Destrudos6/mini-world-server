// 附加世界（暮色世界等）自动做性能收紧：降低视距/模拟距离和刷怪上限，主世界保持原样。
import fs from "node:fs";

export default {
  title: "附加世界性能自动优化",
  async run(t) {
    const log = fs.readFileSync(t.server.file("logs/latest.log"), "utf8");
    t.step("启动时自动优化暮色世界");
    const m = log.match(/世界性能：已优化 world_twilight（视距 (\d+)，模拟距离 (\d+)，刷怪上限 (\d+)\/(\d+)\/(\d+)\/(\d+)，怪物刷新间隔 (\d+) tick）/);
    t.check(!!m, "日志里有 world_twilight 的性能优化记录");
    if (m) {
      const [, view, sim, monster, animal, water, ambient, every] = m.map(Number);
      // 测试服 server.properties 固定 view-distance=4 / simulation-distance=4（server.mjs），插件只能往低调、不能抬高
      t.check(view === 4, `不抬高测试服已有的低视距 4（实际 ${view}）`);
      t.check(sim === 4, `不抬高测试服已有的低模拟距离 4（实际 ${sim}）`);
      t.check(sim <= view, `模拟距离不大于视距（${sim} ≤ ${view}）`);
      t.check(monster === 30, `敌对怪上限收紧到 30（实际 ${monster}）`);
      t.check(animal === 8, `动物上限收紧到 8（实际 ${animal}）`);
      t.check(water === 3, `水生动物上限收紧到 3（实际 ${water}）`);
      t.check(ambient === 5, `环境生物上限收紧到 5（实际 ${ambient}）`);
      t.check(every === 2, `怪物刷新间隔设为 2 tick（实际 ${every}）`);
    }

    t.step("主世界、下界和末地不被附加世界规则改动");
    t.check(!/世界性能：已优化 world（/.test(log), "主世界没有套用附加世界限制");
    t.check(!/世界性能：已优化 world_nether（/.test(log), "下界默认保持原版刷怪设置");
    t.check(!/世界性能：已优化 world_the_end（/.test(log), "末地默认保持原版刷怪设置");

    t.step("BetterModel 已加载且模型发包距离配置为 64 格");
    t.check(/\[BetterModel\] Plugin is loaded/.test(log), "BetterModel 插件已加载");
    const bm = fs.readFileSync(t.server.file("plugins/BetterModel/config.yml"), "utf8");
    t.check(/max-sight:\s*64\b/.test(bm), "BetterModel 配置 max-sight 为 64 格");
  },
};
