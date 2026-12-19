// 服务器日志检查：ERROR 行、异常堆栈都算问题，tests/log-ignore.txt 里登记过的已知无害项除外。
import fs from "node:fs";

export function loadIgnore(file) {
  const out = [];
  if (!fs.existsSync(file)) return out;
  for (const raw of fs.readFileSync(file, "utf8").split("\n")) {
    const line = raw.trim();
    if (!line || line.startsWith("#")) continue;
    // 格式：正则  ##  为什么可以忽略
    const [re, why] = line.split(/\s+##\s+/);
    try { out.push({ re: new RegExp(re), why: why || "" , src: re }); } catch (e) { throw new Error(`log-ignore.txt 正则写错了：${re}（${e.message}）`); }
  }
  return out;
}

const LEVEL = /^\[\d\d:\d\d:\d\d (ERROR|WARN|INFO|FATAL)\]/;

/** 从一段日志里找问题：返回 [{index, text, detail[]}]；detail 是后面跟着的堆栈 */
export function findProblems(lines, ignore, from = 0, to = lines.length) {
  const out = [];
  for (let i = from; i < to; i++) {
    const t = lines[i];
    const lv = (t.match(LEVEL) || [])[1];
    const isErr = lv === "ERROR" || lv === "FATAL";
    // WARN/INFO 里打出来的异常（插件事件出错常是 WARN + 堆栈）
    const isExc = !isErr && lv && /(?:^|[\s:])(?:[\w$.]+\.)?[A-Z][\w$]*(?:Exception|Error)(?::|\s*$)/.test(t.replace(LEVEL, "")) && !/\bINFO\]/.test(t.slice(0, 20));
    const isTrace = !lv && /^\s*(Caused by: |Exception in thread )/.test(t);
    if (!isErr && !isExc && !isTrace) continue;
    const detail = [];
    let j = i + 1;
    while (j < to && j < i + 40 && !LEVEL.test(lines[j])) { detail.push(lines[j]); j++; }
    const whole = [t, ...detail].join("\n");
    const ig = ignore.find((x) => x.re.test(whole));
    if (ig) continue;
    out.push({ index: i, text: t, detail: detail.slice(0, 25) });
    i = j - 1;
  }
  return out;
}
