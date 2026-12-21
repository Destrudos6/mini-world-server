#!/bin/sh
# ============================================================
#  迷你世界 一键部署启动脚本
#  把这个文件的全部内容粘贴到面板的启动脚本里就行。
#  每次启动：从 GitHub 拉仓库最新版 → 铺配置 → 装/更新插件 → 开服
#  仓库：https://github.com/Destrudos6/mini-world-server
# ============================================================

REPO="Destrudos6/mini-world-server"
BRANCH="main"

UA="mini-world-server/1.0"
STATE=".deploy"
mkdir -p "$STATE"

fetch() {
  if command -v curl >/dev/null 2>&1; then
    curl -sfL --retry 2 --connect-timeout 15 --max-time 300 --retry-max-time 600 -A "$UA" -o "$2" "$1"
  else
    # wget 的 -T 只是读写不活动超时，没有总超时；面板一般自带 curl
    wget -q -t 2 -T 30 -U "$UA" -O "$2" "$1"
  fi
}

ARCHIVE="https://github.com/${REPO}/archive/refs/heads/${BRANCH}.tar.gz"
ok=0
for p in "" "https://ghfast.top/" "https://gh-proxy.com/"; do
  echo "[启动] 拉取仓库 ${p:-直连}..."
  if fetch "${p}${ARCHIVE}" "$STATE/repo.tar.gz" && [ -s "$STATE/repo.tar.gz" ]; then
    rm -rf "$STATE/src.new" && mkdir -p "$STATE/src.new"
    if tar -xzf "$STATE/repo.tar.gz" -C "$STATE/src.new" --strip-components=1 2>/dev/null; then
      rm -rf "$STATE/src" && mv "$STATE/src.new" "$STATE/src" && ok=1 && break
    fi
  fi
done

if [ $ok -eq 0 ]; then
  if [ -f "$STATE/src/deploy.sh" ]; then
    echo "[启动] 拉不到仓库，用上次的版本"
  else
    echo "[启动] 拉不到仓库，也没有旧版本，无法开服"; exit 1
  fi
fi

exec sh "$STATE/src/deploy.sh" "$STATE/src"
