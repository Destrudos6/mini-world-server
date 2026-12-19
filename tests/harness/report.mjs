// 测试报告：test-report/report.md（中文，给人和 Agent 看）、results.json（给程序看）、index.html（截图一览）
import fs from "node:fs";
import path from "node:path";

const ICON = { pass: "✅ 通过", fail: "❌ 失败", skip: "⏭️ 跳过" };

export function writeReport(ctx, results, extra) {
  const dir = ctx.reportDir;
  const pass = results.filter((r) => r.status === "pass").length;
  const fail = results.filter((r) => r.status === "fail").length;
  const skip = results.filter((r) => r.status === "skip").length;
  const L = [];
  L.push(`# 自动测试报告（${ctx.mode}）`);
  L.push("");
  L.push(`- 结论：**${fail ? `有 ${fail} 个剧本失败` : "全部通过"}**（通过 ${pass} · 失败 ${fail} · 跳过 ${skip}）`);
  L.push(`- 提交：\`${extra.commit}\` · 时间：${extra.started} · 用时 ${extra.duration}`);
  L.push(`- 环境：${extra.env}`);
  L.push(`- 日志：\`logs/server.log\`（测试服）、\`logs/worker.log\`（本地网页）、\`logs/scenarios/<剧本>.log\`（每个剧本的详细过程）`);
  if (extra.shots) L.push(`- 截图：${extra.shots} 张，见 \`screens/\` 和 \`index.html\`（真客户端截图要逐张看一遍，见文末「截图审阅清单」）`);
  if (extra.warnings?.length) {
    L.push("");
    L.push("## 环境警告");
    for (const w of extra.warnings) L.push("- " + w.replace(/\n/g, "\n  "));
  }
  L.push("");
  L.push("## 结果一览");
  L.push("");
  L.push("| 剧本 | 结果 | 用时 | 说明 |");
  L.push("|---|---|---|---|");
  for (const r of results) {
    const why = r.status === "fail" ? firstLine(r.error) : r.status === "skip" ? r.reason : (r.notes[0] || "");
    L.push(`| ${r.id} ${r.title} | ${ICON[r.status]} | ${(r.ms / 1000).toFixed(1)}s | ${esc(why)} |`);
  }
  for (const r of results.filter((x) => x.status === "fail")) {
    L.push("");
    L.push(`## ❌ ${r.id} ${r.title}`);
    L.push("");
    L.push("**失败原因**");
    L.push("");
    L.push("```");
    L.push(String(r.error).slice(0, 3000));
    L.push("```");
    if (r.problems?.length) {
      L.push("");
      L.push("**这段时间服务器日志里的报错/异常**（不在 tests/log-ignore.txt 忽略清单里）");
      L.push("");
      L.push("```");
      for (const p of r.problems.slice(0, 6)) L.push([p.text, ...p.detail.slice(0, 12)].join("\n"));
      L.push("```");
    }
    L.push("");
    L.push("**做到哪一步了**");
    L.push("");
    for (const s of r.steps.slice(-12)) L.push(`- ${s}`);
    if (r.logTail?.length) {
      L.push("");
      L.push("**服务器日志（失败前最后几行）**");
      L.push("");
      L.push("```");
      L.push(r.logTail.join("\n"));
      L.push("```");
    }
    if (r.shots?.length) {
      L.push("");
      L.push("**截图**：" + r.shots.map((s) => `\`${s.file}\``).join("、"));
    }
    L.push("");
    L.push(`完整过程：\`logs/scenarios/${r.id}.log\``);
  }
  const notes = results.filter((r) => r.notes.length > 1 || (r.status !== "fail" && r.notes.length));
  if (notes.length) {
    L.push("");
    L.push("## 备注（通过的剧本里记下的观察）");
    for (const r of notes) for (const n of r.notes) L.push(`- ${r.id}：${n}`);
  }
  const shots = results.flatMap((r) => (r.shots || []).map((s) => ({ ...s, scenario: r.id })));
  if (shots.length) {
    L.push("");
    L.push("## 截图审阅清单");
    L.push("");
    L.push("像素规则只能抓「紫黑缺贴图、全黑、模型没出现」这类明显问题。请用看图能力逐张看，对照「应该看到」：");
    L.push("");
    L.push("| 截图 | 应该看到 | 自动检查 |");
    L.push("|---|---|---|");
    for (const s of shots) L.push(`| \`${s.file}\` | ${esc(s.expect || "")} | ${s.ok === false ? "❌ " : s.ok ? "✅ " : ""}${esc(s.check || "")} |`);
  }
  L.push("");
  L.push("---");
  L.push("怎么读这份报告、失败了怎么查：docs/10-testing.md");
  fs.writeFileSync(path.join(dir, "report.md"), L.join("\n") + "\n");
  fs.writeFileSync(path.join(dir, "results.json"), JSON.stringify({ ...extra, pass, fail, skip, results }, null, 2));
  if (shots.length) writeGallery(dir, shots);
  return { pass, fail, skip };
}

function writeGallery(dir, shots) {
  const h = [`<!doctype html><meta charset="utf-8"><title>截图一览</title><style>body{font:14px sans-serif;margin:16px;background:#111;color:#eee}figure{display:inline-block;margin:8px;width:640px;vertical-align:top}img{width:640px;border:1px solid #444}.bad{color:#f66}.ok{color:#6f6}</style><h1>真客户端截图</h1>`];
  for (const s of shots) {
    h.push(`<figure><a href="${s.file}"><img src="${s.file}" loading="lazy"></a><figcaption><b>${s.scenario} · ${escHtml(s.name)}</b><br>应该看到：${escHtml(s.expect || "")}<br><span class="${s.ok === false ? "bad" : "ok"}">${escHtml(s.check || "")}</span></figcaption></figure>`);
  }
  fs.writeFileSync(path.join(dir, "index.html"), h.join("\n"));
}

/** GitHub Actions 摘要（中文要点） */
export function actionsSummary(ctx, results, extra) {
  const f = process.env.GITHUB_STEP_SUMMARY;
  if (!f) return;
  const fail = results.filter((r) => r.status === "fail");
  const L = [`## 自动测试（${ctx.mode}）：${fail.length ? `❌ ${fail.length} 个剧本失败` : "✅ 全部通过"}`, ""];
  L.push(`通过 ${results.filter((r) => r.status === "pass").length} · 失败 ${fail.length} · 跳过 ${results.filter((r) => r.status === "skip").length} · 用时 ${extra.duration}`);
  L.push("");
  for (const r of fail) L.push(`- **${r.id} ${r.title}**：${esc(firstLine(r.error))}`);
  if (fail.length) L.push("", "详细报告在本次运行的 Artifacts「test-report」里的 report.md。");
  fs.appendFileSync(f, L.join("\n") + "\n");
}

function firstLine(s) {
  return String(s || "").split("\n")[0].slice(0, 200);
}
function esc(s) {
  return String(s || "").replace(/\|/g, "\\|").replace(/\n/g, " ");
}
function escHtml(s) {
  return String(s).replace(/[&<>"]/g, (c) => ({ "&": "&amp;", "<": "&lt;", ">": "&gt;", '"': "&quot;" })[c]);
}
