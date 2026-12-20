#!/bin/sh
# 一键自动测试入口（给人和 AI Agent 用）
#
#   sh scripts/test/run.sh                 # quick：编译 + 机器人功能剧本 + 网页测试
#   sh scripts/test/run.sh full            # full：再加真客户端截图（需要 x86_64 + Xvfb，见 docs/10）
#   sh scripts/test/run.sh quick 03 shop   # 只跑名字里含 03 或 shop 的剧本
#   sh scripts/test/run.sh list            # 列出全部剧本
#
# 报告：test-report/report.md（中文），截图 test-report/screens/，日志 test-report/logs/
# 退出码：0 全部通过；1 有剧本失败；2 测试环境本身没搭起来
#
# 环境变量（都可不设）：
#   MWT_CACHE   下载缓存（JDK、Gradle、Paper、插件、客户端），默认 ~/.cache/mws-test
#   MWT_WORK    临时测试服目录，默认 /tmp/mws-test
#   MWT_KEEP=1  测完不删临时目录（排查用）
#   BOT_VERSION 机器人用的协议版本，默认 26.1（经测试服上的 ViaVersion 转换）
# 只用 POSIX sh 写法（和仓库其他脚本一致）。

set -e
ROOT=$(cd "$(dirname "$0")/../.." && pwd)
CACHE=${MWT_CACHE:-$HOME/.cache/mws-test}
mkdir -p "$CACHE"
export MWT_CACHE="$CACHE"

say() { printf '[测试] %s\n' "$*"; }

# ---------- 工具：JDK 25、Gradle 9.2.1、Node 依赖 ----------
case "$(uname -m)" in
  aarch64|arm64) ARCH=aarch64 ;;
  x86_64|amd64) ARCH=x64 ;;
  *) say "不认识的 CPU 架构 $(uname -m)"; exit 2 ;;
esac

if [ -n "$JAVA_HOME" ] && [ -x "$JAVA_HOME/bin/java" ] && "$JAVA_HOME/bin/java" -version 2>&1 | grep -q '"25'; then
  :
elif [ -x "$CACHE/jdk/bin/java" ]; then
  JAVA_HOME="$CACHE/jdk"
else
  say "下载 JDK 25（Temurin，$ARCH）"
  curl -sfL --connect-timeout 15 --max-time 900 --retry 3 --retry-delay 2 --retry-max-time 1200 -o "$CACHE/jdk.tgz" "https://api.adoptium.net/v3/binary/latest/25/ga/linux/$ARCH/jdk/hotspot/normal/eclipse"
  rm -rf "$CACHE/jdk" && mkdir -p "$CACHE/jdk"
  tar -xzf "$CACHE/jdk.tgz" -C "$CACHE/jdk" --strip-components=1 && rm -f "$CACHE/jdk.tgz"
  JAVA_HOME="$CACHE/jdk"
fi
export JAVA_HOME
PATH="$JAVA_HOME/bin:$PATH"

if command -v gradle >/dev/null 2>&1 && gradle --version 2>/dev/null | grep -q 'Gradle 9.2.1'; then
  GRADLE=gradle
elif [ -x "$CACHE/gradle-9.2.1/bin/gradle" ]; then
  GRADLE="$CACHE/gradle-9.2.1/bin/gradle"
else
  say "下载 Gradle 9.2.1"
  curl -sfL --connect-timeout 15 --max-time 900 --retry 3 --retry-delay 2 --retry-max-time 1200 -o "$CACHE/gradle.zip" https://services.gradle.org/distributions/gradle-9.2.1-bin.zip
  (cd "$CACHE" && unzip -qo gradle.zip && rm -f gradle.zip)
  GRADLE="$CACHE/gradle-9.2.1/bin/gradle"
fi
export GRADLE PATH

command -v node >/dev/null 2>&1 || { say "需要 Node.js 20+（没找到 node）"; exit 2; }
if [ ! -d "$ROOT/tests/node_modules/mineflayer" ] || [ "$ROOT/tests/package-lock.json" -nt "$ROOT/tests/node_modules/.package-lock.json" ]; then
  say "安装测试依赖（npm ci）"
  (cd "$ROOT/tests" && npm ci --no-audit --no-fund --loglevel=error)
fi

# 网页测试用的无界面浏览器（Playwright 的 chromium-headless-shell）
PLAYWRIGHT_BROWSERS_PATH=${PLAYWRIGHT_BROWSERS_PATH:-$CACHE/ms-playwright}
export PLAYWRIGHT_BROWSERS_PATH
if ! ls "$PLAYWRIGHT_BROWSERS_PATH"/chromium_headless_shell-*/INSTALLATION_COMPLETE >/dev/null 2>&1; then
  say "安装 Playwright 浏览器（第一次）"
  (cd "$ROOT/tests" && npx playwright install chromium-headless-shell) || say "浏览器没装上，网页剧本会失败（Linux 可能还要 sudo npx playwright install-deps）"
fi

cd "$ROOT"
exec node tests/harness/main.mjs "$@"
