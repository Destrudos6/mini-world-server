#!/bin/sh
# 跑一轮自动测试；失败后等一会儿，只重跑失败的剧本（最多重试一次）。
#
#   sh scripts/test/run-with-retry.sh quick
#   sh scripts/test/run-with-retry.sh full
#   MWT_RETRY_DELAY=0 sh scripts/test/run-with-retry.sh quick 28
#
# 第一次的完整报告会保留在 test-report-attempt1/，重试结果写回 test-report/。
# 注意：自动重跑只适合兜住网络/依赖/偶发超时；如果失败是确定性 bug，第二次仍会失败并如实返回非 0。
set -u
ROOT=$(cd "$(dirname "$0")/../.." && pwd)
MODE=${1:-quick}
[ $# -gt 0 ] && shift

say() { printf '[测试] %s\n' "$*"; }
run_suite() {
  sh "$ROOT/scripts/test/run.sh" "$MODE" "$@"
}

cd "$ROOT" || exit 2
rm -rf "$ROOT/test-report-attempt1"

run_suite "$@"
code=$?
if [ "$code" -eq 0 ]; then
  exit 0
fi

if [ -f "$ROOT/test-report/results.json" ]; then
  cp -R "$ROOT/test-report" "$ROOT/test-report-attempt1"
fi

delay=${MWT_RETRY_DELAY:-60}
if [ "$delay" -gt 0 ] 2>/dev/null; then
  say "第一次失败（退出码 $code），${delay} 秒后重试失败的剧本"
  sleep "$delay"
else
  say "第一次失败（退出码 $code），立即重试失败的剧本"
fi

plan=$(node "$ROOT/scripts/test/retry-failed.mjs" "$ROOT/test-report-attempt1/results.json" "$MODE" "$@") || plan="__ALL__"
case "$plan" in
  ""|"__ALL__")
    say "没有可单独重跑的失败剧本，按原参数重跑"
    run_suite "$@"
    ;;
  "__ORIGINAL__")
    say "只失败在开服检查，按原参数重跑"
    run_suite "$@"
    ;;
  *)
    say "只重跑失败的剧本：$plan"
    # shellcheck disable=SC2086  # 剧本 id 里没有空格
    run_suite $plan
    ;;
esac
exit $?
