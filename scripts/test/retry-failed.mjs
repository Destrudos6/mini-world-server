// 根据上一次 test-report/results.json 计算第二次要重跑什么。
// 输出：
//   "01-join-whitelist 28-siege-militia"  只重跑失败的剧本
//   "__ORIGINAL__"                        只失败在开服检查时，按原来参数重跑
//   "__ALL__"                             没有结果/编译失败/信息不足，按原来参数重跑
import fs from "node:fs";
import path from "node:path";
import { fileURLToPath } from "node:url";

const ROOT = path.resolve(path.dirname(fileURLToPath(import.meta.url)), "..", "..");
const [resultsFile, mode = "quick", ...origFilters] = process.argv.slice(2);

function out(s) {
  console.log(s);
  process.exit(0);
}

let data;
try {
  data = JSON.parse(fs.readFileSync(resultsFile, "utf8"));
} catch {
  out("__ALL__");
}

const results = Array.isArray(data?.results) ? data.results : [];
const failed = results.filter((r) => r && r.status === "fail").map((r) => String(r.id || ""));
const scenarioFails = failed.filter((id) => /^\d\d-/.test(id) && !id.startsWith("00-"));
if (scenarioFails.length) out([...new Set(scenarioFails)].join(" "));

if (failed.includes("00-startup")) {
  if (origFilters.length) out("__ORIGINAL__");
  // 只失败在开服日志检查，没有单独失败的剧本：挑第一个剧本触发一次开服 + 冒烟
  const dir = path.join(ROOT, "tests", "scenarios");
  try {
    const first = fs.readdirSync(dir).filter((f) => /^\d\d.*\.mjs$/.test(f)).sort()[0];
    if (first) out(first.replace(/\.mjs$/, ""));
  } catch {}
}

out("__ALL__");
