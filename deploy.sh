#!/bin/sh
# 由面板里的 start.sh 调用：铺配置、装 Paper 和插件，然后开服。
# 只用 POSIX sh 写法（很多面板用 dash 跑脚本）。
# 用法：sh deploy.sh <仓库解压目录>

SRC="$1"
ROOT=$(pwd)
STATE="$ROOT/.deploy"
UA="mini-world-server/1.0"
mkdir -p "$STATE" plugins

# ---------- 读 server.conf ----------
MC_VERSION=26.3; RESERVE=2500; AUTO_UPDATE=1
# shellcheck disable=SC1090
. "$SRC/server.conf"

# ---------- 下载工具 ----------
fetch() {  # fetch URL 输出文件
  if command -v curl >/dev/null 2>&1; then
    # 连续 25s 低于 20KB/s 视为慢流卡死立即断开换源；单源重试总预算 6 分钟（保留 --max-time 900 给大文件单次下载兜底）
    curl -sfL --retry 3 --retry-delay 2 --connect-timeout 15 --max-time 900 --retry-max-time 360 --speed-limit 20480 --speed-time 25 -A "$UA" -o "$2" "$1"
  else
    # wget 的 -T 只是读写不活动超时，没有总超时；面板一般自带 curl
    wget -q -t 3 -T 30 -U "$UA" -O "$2" "$1"
  fi
}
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
download() {  # download URL 输出文件（github.com 地址会先测速选源）
  case "$1" in
    https://github.com/*)
      # 每个源最多测 6 秒（256KB），最快的先下；测不出来或下载失败再按 直连 → gh-proxy → ghfast 依次兜底
      if command -v curl >/dev/null 2>&1; then
        bases=$(probe_all "$1")
      else
        bases=$(printf '%s\n' "" "https://gh-proxy.com/" "https://ghfast.top/")
      fi
      while IFS= read -r p; do
        fetch "${p}$1" "$2" && [ -s "$2" ] && return 0
      done <<EOF2
$bases
EOF2
      return 1 ;;
    *)
      fetch "$1" "$2" && [ -s "$2" ] && return 0
      # 国内连不上原站时，用仓库 Actions 备份到 GitHub 的同一个文件（再走加速）
      [ -n "$MIRROR_NAME" ] || return 1
      echo "[部署] 原站下载失败，改用仓库备份：$MIRROR_NAME"
      download "https://github.com/${REPO:-Destrudos6/mini-world-server}/releases/download/plugins-mirror/$MIRROR_NAME" "$2" ;;
  esac
}
sha_of() {
  if command -v sha256sum >/dev/null 2>&1; then sha256sum "$1" | cut -d' ' -f1; else echo skip; fi
}

echo "[部署] 仓库版本：$(cat "$SRC/.version" 2>/dev/null || echo 未知)"

# ---------- 1. 配置文件 ----------
# server/      每次启动覆盖（仓库说了算）
# server-init/ 只在服务器上没有这个文件时才放（之后可以在面板里自己改）
if [ -d "$SRC/server" ]; then
  cp -R "$SRC/server/." "$ROOT/" && echo "[部署] 已同步 server/ 配置"
fi
# 插件显示名从 JiangHu 改为 MiniWorld，Paper 的数据目录会跟着改名；旧目录自动迁移，保留密钥和存档数据
if [ -d plugins/JiangHu ] && [ ! -d plugins/MiniWorld ]; then
  mv plugins/JiangHu plugins/MiniWorld && echo "[部署] 已迁移插件数据目录 plugins/JiangHu -> plugins/MiniWorld"
fi
if [ -d "$SRC/server-init" ]; then
  ( cd "$SRC/server-init" && find . -type f ) | while read -r f; do
    if [ ! -e "$ROOT/$f" ]; then
      mkdir -p "$ROOT/$(dirname "$f")"
      cp "$SRC/server-init/$f" "$ROOT/$f" && echo "[部署] 初始化 $f"
    fi
  done
fi

# ---------- 2. server.properties 里要强制的几项 ----------
# 应用 properties.txt 之前先记下旧的 online-mode（用来判断这次是不是切换了正版验证）
old_online=$(sed -n 's/^online-mode=\([^[:space:]]*\).*/\1/p' server.properties 2>/dev/null | tail -n 1 | tr -d '\r' | tr 'A-Z' 'a-z')
case "$old_online" in
  true) prev_mode=online ;;
  false) prev_mode=offline ;;
  *) prev_mode=unknown ;;
esac
# properties.txt 每行 key=value；端口等面板自动写的项别放进去
# 第一次开服时 server.properties 还不存在：先建空文件写进 properties.txt 的项，其余由 Paper 开服时生成
if [ -f "$SRC/properties.txt" ]; then
  [ -f server.properties ] || : > server.properties
  grep -v '^[[:space:]]*#' "$SRC/properties.txt" | sed 's/\r//' | while IFS= read -r line; do
    [ -z "$line" ] && continue
    key=${line%%=*}
    # 用 ENVIRON 传值：awk -v 会把值里的反斜杠转义（如 motd 的字面 \u00a7）吃掉
    PROP_KEY="$key" PROP_LINE="$line" awk 'BEGIN{k=ENVIRON["PROP_KEY"]; l=ENVIRON["PROP_LINE"]; d=0} index($0,k"=")==1{print l;d=1;next}{print} END{if(!d)print l}' \
      server.properties > server.properties.tmp && mv server.properties.tmp server.properties
  done
  echo "[部署] 已应用 properties.txt"
fi

# ---------- 3. 修补插件生成的配置 ----------
# patches.txt 每行：文件|整行原文|换成的内容（\n 表示换行；整行完全相同才换，文件存在才改）
if [ -f "$SRC/patches.txt" ]; then
  grep -v '^[[:space:]]*#' "$SRC/patches.txt" | sed 's/\r//' | while IFS='|' read -r file from to; do
    [ -z "$file" ] && continue
    [ -f "$file" ] || continue
    # 比较时忽略行尾的 \r：有的插件（如 TAB）生成的配置是 Windows 换行（CRLF），原样比较永远对不上
    # 用 ENVIRON 传原文：awk -v 会把 from 里的反斜杠/转义（如 \t）解释掉
    if PATCH_FROM="$from" awk 'BEGIN{a=ENVIRON["PATCH_FROM"]} { sub(/\r$/, "") } $0 == a { f = 1 } END { exit !f }' "$file"; then
      # to 只用 ENVIRON 传字面值，在 awk 里只把 \n 展开成换行，其余反斜杠原样保留
      PATCH_FROM="$from" PATCH_TO="$to" awk 'BEGIN{a=ENVIRON["PATCH_FROM"]; b=ENVIRON["PATCH_TO"]; gsub(/\\n/, "\n", b)} { l = $0; cr = ""; if (sub(/\r$/, "", l)) cr = "\r"; if (l == a) print b cr; else print }' \
        "$file" > "$file.tmp" && mv "$file.tmp" "$file" && echo "[部署] 已修补 $file：$from"
    fi
  done
fi

# ---------- 3b. 白名单和 OP ----------
# 离线模式（online-mode=false）：按名字算离线 UUID 合并进 whitelist.json。
# 正版模式（online-mode=true）：这里不动 whitelist.json，由 WhitelistFix 按 Mojang 正版 UUID 同步。
# whitelist.txt：能进服的游戏 ID；admins.txt 里的人也加进白名单，但不给 OP（平时是普通玩家，游戏里开「管理模式」才是 OP）。
# 面板控制台 whitelist add 加的人也会保留
offline_uuid() {  # 和服务端一样：md5("OfflinePlayer:名字")，再标成第 3 版 UUID
  h=$(printf 'OfflinePlayer:%s' "$1" | md5sum | cut -c1-32)
  b6=$(( (0x$(printf '%s' "$h" | cut -c13-14) & 15) | 48 ))
  b8=$(( (0x$(printf '%s' "$h" | cut -c17-18) & 63) | 128 ))
  h=$(printf '%s%02x%s%02x%s' "$(printf '%s' "$h" | cut -c1-12)" "$b6" "$(printf '%s' "$h" | cut -c15-16)" "$b8" "$(printf '%s' "$h" | cut -c19-32)")
  printf '%s-%s-%s-%s-%s' "$(printf '%s' "$h" | cut -c1-8)" "$(printf '%s' "$h" | cut -c9-12)" "$(printf '%s' "$h" | cut -c13-16)" "$(printf '%s' "$h" | cut -c17-20)" "$(printf '%s' "$h" | cut -c21-32)"
}
names_of() { [ -f "$1" ] && grep -v '^[[:space:]]*#' "$1" | sed 's/\r//; s/[[:space:]]//g' | grep -v '^$'; }
merge_list() {  # merge_list 目标json 是否OP 名字...
  out="$1"; op="$2"; shift 2
  base=$(basename "$out")
  lines="$STATE/$base.lines"
  work="$STATE/$base.tmp"
  outtmp="$STATE/$base.tmpout"
  # 临时文件都放 .deploy（和 whitelist.json 同一文件系统），顺便清掉旧版留在根目录的残留
  rm -f "$out.lines" "$out.tmp" "$lines" "$work" "$outtmp"
  # 旧文件去空白后首 [ 末 ] 才沿用旧条目；截断/损坏的文件当作空名单重建合法 JSON
  old=""
  if [ -f "$out" ]; then
    old=$(tr -d '[:space:]' < "$out" 2>/dev/null) || old=""
    case "$old" in
      \[*\] ) ;;
      *) old=""; echo "[部署] $out 内容损坏，按空名单重建" ;;
    esac
  fi
  # 一行一个条目；控制台加的人原样保留，名单里的人换成按名字算的 UUID（以前正版的 UUID 不再有效）
  printf '%s' "$old" | sed 's/^\[//; s/\]$//; s/},{/}\
{/g' | grep '{' > "$lines" || :
  # 分出来的每一行都必须是合法的扁平 JSON 对象（键为带引号字符串，值为字符串/数字/布尔/null），否则整份旧文件视为损坏
  if ! awk 'BEGIN{k="\"[^\"]*\""; v="(\"[^\"]*\"|-?[0-9]+(\\.[0-9]+)?([eE][-+]?[0-9]+)?|true|false|null)"; re="^[{]" k ":" v "(," k ":" v ")*[}]$"} $0 !~ re { bad=1 } END { exit bad }' "$lines"; then
    : > "$lines"
    echo "[部署] $out 内容损坏，按空名单重建"
  fi
  for n in "$@"; do
    u=$(offline_uuid "$n")
    if grep -i "\"name\"[[:space:]]*:[[:space:]]*\"$n\"" "$lines" | grep -q "$u"; then continue; fi
    grep -vi "\"name\"[[:space:]]*:[[:space:]]*\"$n\"" "$lines" > "$work" || :
    mv -f "$work" "$lines"
    if [ "$op" = 1 ]; then echo "{\"uuid\":\"$u\",\"name\":\"$n\",\"level\":4,\"bypassesPlayerLimit\":false}" >> "$lines"
    else echo "{\"uuid\":\"$u\",\"name\":\"$n\"}" >> "$lines"; fi
    echo "[部署] $out 加入 $n"
  done
  if { printf '['; paste -sd, "$lines"; printf ']\n'; } | tr -d '\n' > "$outtmp"; then
    printf '\n' >> "$outtmp"
    mv -f "$outtmp" "$out"
  else
    echo "[部署] 写 $out 失败，保留旧文件"
  fi
  rm -f "$lines" "$work" "$outtmp"
}
# 看 server.properties 里实际生效的 online-mode（步骤 2 刚应用过 properties.txt；文件还没有就看 properties.txt，默认正版）
online_mode=$(sed -n 's/^online-mode=\([^[:space:]]*\).*/\1/p' server.properties 2>/dev/null | tail -n 1 | tr -d '\r' | tr 'A-Z' 'a-z')
if [ -z "$online_mode" ] && [ -f "$SRC/properties.txt" ]; then
  online_mode=$(sed -n 's/^online-mode=\([^[:space:]]*\).*/\1/p' "$SRC/properties.txt" | tail -n 1 | tr -d '\r' | tr 'A-Z' 'a-z')
fi
if [ "$online_mode" = "false" ]; then new_mode=offline; else new_mode=online; fi
if [ "$online_mode" != "false" ]; then
  echo "[部署] 正版模式（online-mode=true）：跳过离线 UUID 合并，白名单由插件按正版 UUID 同步"
elif command -v md5sum >/dev/null 2>&1; then
  # shellcheck disable=SC2046
  merge_list whitelist.json 0 $(names_of "$SRC/whitelist.txt") $(names_of "$SRC/admins.txt")
else
  echo "[部署] 没有 md5sum，跳过白名单（请在控制台用 whitelist add 加人）"
fi

# ---------- 4. Paper 和插件 ----------
# 按 plugins.lock 安装；.deploy/installed 记着每个文件装的是哪个地址
touch "$STATE/installed"
: > "$STATE/installed.new"
grep -v '^#' "$SRC/plugins.lock" | while IFS='|' read -r path url sha ver kind; do
  [ -z "$path" ] && continue
  id="$url#$sha"   # 地址不变但内容变了（比如自定义插件重新编译）也要重装
  old=$(grep "^$path|" "$STATE/installed" | head -1 | cut -d'|' -f2)
  if [ -f "$path" ] && { [ "$old" = "$id" ] || [ "$AUTO_UPDATE" != "1" ]; }; then
    echo "$path|${old:-$id}" >> "$STATE/installed.new"
    continue
  fi
  mkdir -p "$(dirname "$path")"
  MIRROR_NAME=$(basename "$path")
  if download "$url" "$path.tmp"; then
    got=$(sha_of "$path.tmp")
    if [ "$got" != "skip" ] && [ "$got" != "$sha" ]; then
      echo "[部署] $path 校验失败，保留旧版"; rm -f "$path.tmp"
      [ -n "$old" ] && echo "$path|$old" >> "$STATE/installed.new"
      continue
    fi
    mv -f "$path.tmp" "$path"
    echo "$path|$id" >> "$STATE/installed.new"
    tag=""; [ "$kind" != "release" ] && [ "$kind" != "stable" ] && tag="（$kind）"
    echo "[部署] 已安装 $path $ver$tag"
  else
    rm -f "$path.tmp"
    if [ -f "$path" ]; then echo "[部署] $path 下载失败，保留旧版"; else echo "[部署] $path 下载失败，这次先不装，下次启动再试"; fi
    [ -n "$old" ] && echo "$path|$old" >> "$STATE/installed.new"
  fi
done

# 清单里删掉的插件：删除之前由本脚本装的 jar
cut -d'|' -f1 "$STATE/installed" | while read -r p; do
  [ -z "$p" ] && continue
  if ! grep -q "^$p|" "$STATE/installed.new" && ! grep -q "^$p|" "$SRC/plugins.lock"; then
    rm -f "$p" && echo "[部署] 已移除 $p"
  fi
done
mv -f "$STATE/installed.new" "$STATE/installed"

# 已停用的网页地图 BlueMap：删掉插件和它的配置、渲染出来的地图（只是缓存，占硬盘；世界存档不受影响）
for f in plugins/bluemap.jar plugins/BlueMap.jar plugins/bluemap-*.jar plugins/BlueMap-*.jar; do
  [ -f "$f" ] && rm -f "$f" && echo "[部署] 已移除 $f（网页地图已停用）"
done
for d in plugins/BlueMap bluemap; do
  [ -d "$d" ] && rm -rf "$d" && echo "[部署] 已删除 $d/（网页地图的配置和地图缓存）"
done

if [ ! -f paper.jar ]; then
  echo "[部署] 没有 paper.jar，无法开服"; exit 1
fi

# ---------- 5. 开服 ----------
echo "eula=true" > eula.txt

JAVA_BIN="${JAVA:-}"
if [ -z "$JAVA_BIN" ]; then
  for j in /usr/bin/jdk/jdk-25*/bin/java /usr/bin/jdk/jdk-2[1-9]*/bin/java; do
    [ -x "$j" ] && JAVA_BIN="$j" && break
  done
fi
[ -z "$JAVA_BIN" ] && JAVA_BIN=java

MEM=${SERVER_MEMORY:-4096}
maxmem=$((MEM - RESERVE))
[ "$maxmem" -lt 1024 ] && maxmem=1024
echo "[部署] Java：$JAVA_BIN，堆内存 ${maxmem}MB"

# Java 25 起才有紧凑对象头，旧版 Java 不加这个参数
EXTRA=""
"$JAVA_BIN" -XX:+UseCompactObjectHeaders -version >/dev/null 2>&1 && EXTRA="-XX:+UseCompactObjectHeaders"

# 正版/离线 UUID 玩家数据双向同步：切换 online-mode 时把切换前那一侧的数据同步到切换后那一侧。
# 只依赖 JDK 和插件 jar；可选数据库驱动从服务器 libraries/ 里找，找不到也没关系。失败不影响开服。
if [ -f plugins/jianghu.jar ]; then
  UUID_CP="plugins/jianghu.jar"
  for pat in 'sqlite-jdbc*.jar' 'duckdb_jdbc*.jar' 'slf4j-api*.jar'; do
    j=$(find libraries -type f -name "$pat" 2>/dev/null | sort -V 2>/dev/null | tail -n 1)
    [ -n "$j" ] || j=$(find libraries -type f -name "$pat" 2>/dev/null | sort | tail -n 1)
    if [ -n "$j" ]; then
      UUID_CP="$UUID_CP:$j"
    fi
  done
  echo "[部署] 检查正版/离线 UUID 玩家数据同步（$prev_mode -> $new_mode）"
  if ! "$JAVA_BIN" -cp "$UUID_CP" site.zefx.jianghu.UuidSync --root "$ROOT" --src "$SRC" --prev "$prev_mode" --mode "$new_mode"; then
    echo "[部署] UUID 同步程序运行失败（可能是旧版插件还没有这个功能），已跳过，继续开服"
  fi
fi

exec "$JAVA_BIN" -Xms${maxmem}M -Xmx${maxmem}M \
  -XX:+AlwaysPreTouch -XX:+DisableExplicitGC -XX:+PerfDisableSharedMem \
  -XX:+UnlockExperimentalVMOptions -XX:+UseG1GC \
  -XX:G1HeapRegionSize=8M -XX:G1MaxNewSizePercent=40 \
  -XX:G1MixedGCCountTarget=4 -XX:G1MixedGCLiveThresholdPercent=90 \
  -XX:G1NewSizePercent=30 -XX:G1RSetUpdatingPauseTimePercent=5 \
  -XX:G1ReservePercent=20 -XX:InitiatingHeapOccupancyPercent=15 \
  -XX:MaxTenuringThreshold=1 -XX:SurvivorRatio=32 \
  $EXTRA \
  -Dusing.aikars.flags=https://mcflags.emc.gs -Daikars.new.flags=true \
  -jar paper.jar --nogui
