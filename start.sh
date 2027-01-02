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

fetch() {  # fetch URL 输出文件
  if command -v curl >/dev/null 2>&1; then
    # 连续 25s 低于 20KB/s 视为慢流卡死立即断开换源；仓库归档只有约 1.4MB，单源总预算 3 分钟
    curl -sfL --retry 2 --retry-delay 1 --connect-timeout 10 --max-time 120 --retry-max-time 180 --speed-limit 20480 --speed-time 25 -A "$UA" -o "$2" "$1"
  else
    # wget 的 -T 只是读写不活动超时，没有总超时；面板一般自带 curl
    wget -q -t 2 -T 30 -U "$UA" -O "$2" "$1"
  fi
}
# 下面 probe / probe_all 和 deploy.sh 的同名函数一样：并发测速选最快的源。
# start.sh 是粘贴在面板里的独立脚本，引用不到仓库里的文件，所以单独写一份。
probe() {  # probe URL：最多 6 秒只读前 256KB 测速，输出 "http_code 字节/秒"
  curl -sL --connect-timeout 4 --max-time 6 --range 0-262143 -A "$UA" -o /dev/null -w '%{http_code} %{speed_download}' "$1" 2>/dev/null || :
}
probe_all() {  # probe_all URL：并发测 直连 / gh-proxy / ghfast，按速度从快到慢输出前缀（同速或测不出的按这个顺序兜底）
  pdir="$STATE/probe.$$"
  rm -rf "$pdir" && mkdir -p "$pdir"
  n=0
  for p in "" "https://gh-proxy.com/" "https://ghfast.top/"; do
    n=$((n+1))
    printf '%s' "$p" > "$pdir/$n.base"
    ( r=$(probe "${p}$1" 2>/dev/null || :)
      code=${r%% *}; sp=${r#* }
      case "$code" in 200|206) ;; *) sp=0 ;; esac
      case "$sp" in ''|.*|*[!0-9.]*) sp=0 ;; esac
      printf '%s' "${sp%%.*}" > "$pdir/$n.speed" ) &
  done
  wait
  n=0
  : > "$pdir/list"
  for p in "" "https://gh-proxy.com/" "https://ghfast.top/"; do
    n=$((n+1))
    printf '%s %s\n' "$(cat "$pdir/$n.speed" 2>/dev/null || echo 0)" "$n" >> "$pdir/list"
  done
  sort -k1,1nr -k2,2n "$pdir/list" > "$pdir/sorted" 2>/dev/null || cp "$pdir/list" "$pdir/sorted"
  while read -r sp n; do
    cat "$pdir/$n.base" 2>/dev/null
    printf '\n'
  done < "$pdir/sorted"
  rm -rf "$pdir"
}

ARCHIVE="https://github.com/${REPO}/archive/refs/heads/${BRANCH}.tar.gz"
if command -v curl >/dev/null 2>&1; then
  # 以前写死顺序 直连 → ghfast → gh-proxy：直连卡慢流、ghfast 挂掉时要白等好几分钟才轮到 gh-proxy
  bases=$(probe_all "$ARCHIVE")
else
  bases=$(printf '%s\n' "" "https://gh-proxy.com/" "https://ghfast.top/")
fi
ok=0
while IFS= read -r p; do
  echo "[启动] 拉取仓库 ${p:-直连}..."
  if fetch "${p}${ARCHIVE}" "$STATE/repo.tar.gz" && [ -s "$STATE/repo.tar.gz" ]; then
    rm -rf "$STATE/src.new" && mkdir -p "$STATE/src.new"
    if tar -xzf "$STATE/repo.tar.gz" -C "$STATE/src.new" --strip-components=1 2>/dev/null; then
      rm -rf "$STATE/src" && mv "$STATE/src.new" "$STATE/src" && ok=1 && break
    fi
  fi
done <<EOF
$bases
EOF

if [ $ok -eq 0 ]; then
  if [ -f "$STATE/src/deploy.sh" ]; then
    echo "[启动] 拉不到仓库，用上次的版本"
  else
    echo "[启动] 拉不到仓库，也没有旧版本，无法开服"; exit 1
  fi
fi

exec sh "$STATE/src/deploy.sh" "$STATE/src"
