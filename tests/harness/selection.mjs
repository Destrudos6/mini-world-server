// 剧本筛选：按模式/关键词过滤，再按 MWT_SHARD=i/n 做稳定分片。
// 分片序号按「符合模式的剧本按文件名排序后的下标 % n」分配，保证每个分片拿到的剧本固定、互不重叠。

export function parseShard(raw) {
  const s = String(raw || "").trim();
  if (!s) return null;
  const m = /^(\d+)\/(\d+)$/.exec(s);
  if (!m) throw new Error(`MWT_SHARD 格式应为 1/3 这样的 i/n，收到：${s}`);
  const index = Number(m[1]);
  const total = Number(m[2]);
  if (total < 1 || index < 1 || index > total) {
    throw new Error(`MWT_SHARD 序号超出范围：${s}（要求 1 <= i <= n）`);
  }
  return { index, total };
}

export function selectScenarios(list, { mode, filters = [], shard = null }) {
  let arr = list.filter((s) => s.modes.includes(mode));
  if (shard) {
    // 先按完整模式列表取模再套关键词，保证同时给多个分片传同一组 ONLY 时结果仍稳定
    arr = arr.filter((_, i) => i % shard.total === shard.index - 1);
  }
  if (filters.length) {
    arr = arr.filter((s) => filters.some((f) => s.id.includes(f) || s.title.includes(f)));
  }
  return arr;
}
