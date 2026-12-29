# 01 总览与架构

## 1. 整体图

```
 玩家浏览器 ──https──▶ mc.zefx.site（Cloudflare Worker「mc-jianghu」+ Durable Object「Hub」/SQLite）
                          ▲   ▲                    │
     /api/server/*（带密钥）│   │ /pack.zip          │ /icons/*.png 代理 GitHub 仓库 icons 分支
                          │   │                    ▼
 简幻欢面板容器 ─────────────┘   └──── 玩家客户端下载资源包
   start.sh → .deploy/src/deploy.sh → java -jar paper.jar
   plugins/MiniWorld（自写插件）每 5 秒同步一次

 GitHub 仓库（本仓库，公开）
   ├─ main 分支：配置 + 源码
   ├─ icons 分支：商店物品图标 + names.json（Actions 生成，Mojang 贴图不进 main）
   ├─ Release custom-latest：编译好的 jianghu.jar
   └─ Release plugins-mirror：第三方插件 jar 的备份（国内连不上原站时用）
```

## 2. 面板（简幻欢 play.simpfun.cn）

- 地址 `play.simpfun.cn:43057`。面板**只开放游戏端口 43057**。曾经给过一个 14318 端口给 BlueMap，地图已删除，这个端口不再使用。**不要设计需要额外端口的功能**（MCGUI 自带的资源包端口 25602 也不用，见下）。
- 面板用 `sh`（dash）执行启动脚本：脚本必须 POSIX，不认 `[[ ]]`，`echo` 会转义反斜杠，用 `printf`。
- 环境变量 `SERVER_MEMORY`（MB）由面板给出；`deploy.sh` 用 `SERVER_MEMORY - RESERVE` 作为 Java 堆（`RESERVE` 在 `server.conf`，当前 2500）。留太少会被面板强制关服（之前出现过 16.32/16 GB 超限）。
- Java：`deploy.sh` 依次找 `/usr/bin/jdk/jdk-25*/bin/java`、`/usr/bin/jdk/jdk-2[1-9]*/bin/java`，都没有就用 `java`。也可用环境变量 `JAVA` 指定。
- 面板容器以 root 运行，Paper 会打印「YOU ARE RUNNING THIS SERVER AS ... ROOT USER」警告，**可忽略**（面板如此，改不了）。
- 面板有「备份」功能；世界存档不在仓库里，靠面板备份。

## 3. 部署链路：start.sh → deploy.sh

### start.sh（面板里的启动脚本）

1. 下载 `https://github.com/Destrudos6/mini-world-server/archive/refs/heads/main.tar.gz`。有 curl 时先对 直连、`https://gh-proxy.com/`、`https://ghfast.top/` 三个前缀各发 256KB Range 请求并发测速（每源最多 6 秒，与 `deploy.sh` 的 `probe_all` 同理），按速度从快到慢依次尝试，测不出或失败再按 直连 → gh-proxy.com → ghfast.top 兜底；没有 curl 的 wget 分支直接用这个固定顺序。curl 带 `--max-time 120 --retry-max-time 180 --speed-limit 20480 --speed-time 25`（连续 25 秒低于 20 KB/s 断开换源；wget 分支只有 `-T` 读写不活动超时，没有总超时）。
2. 解压到 `.deploy/src`（先解到 `.deploy/src.new` 再替换）。
3. 都失败时用上次的 `.deploy/src`；也没有就退出。
4. `exec sh .deploy/src/deploy.sh .deploy/src`。

> 改了 `start.sh` 不会自动生效：面板里粘贴的是一份拷贝，要让用户重新复制粘贴（2026-12-21 加下载总超时、2026-12-29 加测速选源与慢流断开都改过 `start.sh`，每次都要用户重新粘贴一次才生效）。所以尽量只改 `deploy.sh`。

### deploy.sh（每次开服都跑）

按顺序：

| 步骤 | 做什么 | 相关文件 |
|---|---|---|
| 0 | 读 `server.conf`（`MC_VERSION`、`RESERVE`、`AUTO_UPDATE`） | `server.conf` |
| 1 | `cp -R server/. 服务器根目录/`（**覆盖**）；`server-init/` 里的文件只在服务器上不存在时才复制 | `server/`、`server-init/` |
| 2 | 写之前先读 `server.properties` 里原来的 `online-mode`（记为 `prev_mode`，没有则 `unknown`）；然后把 `properties.txt` 的每行 `key=value` 写进 `server.properties`（已有就替换，没有就追加；值用 `ENVIRON` 传给 awk，字面反斜杠如 `motd` 的 `\u00a7` 原样保留），并得出写后的 `new_mode`。`server.properties` 不存在时跳过（第一次开服由 Paper 生成，所以**第一次开服不生效，第二次才生效**）。线上 `properties.txt` 设 `online-mode=true`（正版验证） | `properties.txt` |
| 3 | 按 `patches.txt` 整行替换插件配置（文件存在、且整行完全相同才换；原文按字面比较，换成的内容里只有 `\n` 展开为换行，CRLF 文件保留行尾 `\r`） | `patches.txt` |
| 3b | 白名单：看步骤 2 后 `server.properties` 的 `online-mode`。正版模式（`true`，线上）：跳过合并，由插件 `WhitelistFix` 按 Mojang 正版 UUID 同步 `whitelist.json`；离线模式（`false`，测试服）：把 `whitelist.txt` + `admins.txt` 的名字按离线 UUID（`md5("OfflinePlayer:名字")` 第 3 版 UUID）合并进 `whitelist.json`，控制台加的人保留。临时文件都放 `.deploy/`，先写临时文件再 `mv -f` 原子替换；旧 `whitelist.json` 去空白后首 `[` 末 `]` 且拆出的每条通过 awk 校验为合法的扁平 JSON 对象（键为带引号字符串，值为字符串/数字/布尔/null）才沿用，截断/损坏的按空名单重建合法 JSON | `whitelist.txt`、`admins.txt` |
| 4 | 按 `plugins.lock` 安装 Paper 和插件：`.deploy/installed` 记录每个文件装的是哪个「地址#sha256」，变了才重下；下载后校验 sha256；curl 带 `--max-time 900 --retry-max-time 360`（单源重试预算 6 分钟）与慢流断开 `--speed-limit 20480 --speed-time 25`（连续 25 秒低于 20 KB/s 断开换源），wget 只有 `-T` 读写不活动超时；github.com 地址先用 256KB Range 请求并发测速 直连 / gh-proxy.com / ghfast.top（每源最多 6 秒），从最快的开始下载，测不出或失败再按 直连 → gh-proxy.com → ghfast.top 兜底；原站失败时改用 Release `plugins-mirror` 里的备份 | `plugins.lock` |
| 4b | lock 里删掉的插件：删除之前由脚本装的 jar | |
| 4c | 清理已停用的 BlueMap（jar、`plugins/BlueMap/`、`bluemap/` 缓存） | |
| 4d | 正版/离线 UUID 玩家数据同步：`plugins/jianghu.jar` 存在时调用 `java -cp plugins/jianghu.jar:可选 JDBC jar site.zefx.jianghu.UuidSync --root . --src .deploy/src --prev <prev_mode> --mode <new_mode>`；同时看 `prev` 与 `.deploy/uuid-sync.state` 的 `last_mode`。**状态按玩家名前向记录**：state 新增 `pending_records=`（每个名字记录来源侧、pending/已决定补救/首次补救待映射/started 检查点标志、pending_since、目标侧时间戳与目标内容指纹（整文件/本人/共享三段）），同时按这些记录派生旧格式字段（`pending_*`/`pending_alt_*`/`rescue_names`）写回；旧 state 无 `pending_records` 时兼容读取并合成按名字记录。完整切换在身份收集/Mojang 查询前先写旧侧 `last_mode` 未完成标记（写失败中止）；有要同步的 pair 时先写检查点（`last_mode=当前模式`）再复制；`SyncProgress` 在每个目标文件原子替换前先把“写完成后的预期指纹”作为 `pending_write=` 落盘（多个检查点用 `;` 拼在一行，读取逐条解析校验）、写入后再更新该玩家目标侧内容指纹/时间检查点并写状态（每个模块尝试后也会再更新一次，写到一半被强杀时下次能认出自己的部分写入）；pending/已决定补救/完整切换同源名单都按内容指纹判断目标在检查点后是否又被修改（逐玩家文件 + `revives.yml`/`spirits.yml` 的玩家块归入本人指纹；`world-events.yml`/`twilight-portals.yml`/`AxGraves/data.json`/`teams.yml`/`ClaimData` 含该 UUID 的掩码内容归入共享指纹；其他玩家 36 位带连字符或 32 位无连字符 UUID 统一掩码后哈希）；本人指纹变化说明目标侧玩家数据又变了，保留目标并日志后移出名单；只有共享指纹变化（可能是别人改动/日常保存）或旧记录分不出改动来源时，保留目标并**保留 pending 冲突记录**，不落回普通全量切换，需人工核对或 `--force-rescue`，不再有 `pending_continue_names`/桶级 `pending_rescue` 无条件绕过保护；旧状态无指纹时按兼容规则处理：旧 `pending_continue_names` 仍按旧语义续完一次并记录新指纹，`pending_target_stamps=-1` 表示目标当时不存在（仍不存在时继续，`0` 在普通重试与完整切换都退回时间兜底），`rescue_names` 合成记录保留 `pending_since`/目标戳并按它检查；其余无基线时退回 `pending_since`/源目标时间比较。首次正版无 state 只按逐玩家可靠时间（世界玩家文件、Essentials 真实 `timestamps.login/logout`（兼容旧 `lastLogoff`）、LuckPerms、GP PlayerData、SimpleBackpack `.yml`/`.overflow.yml`、AuraSkills）比较，共享文件只判断有无数据、不算 mtime，但共享文件内容纳入上述检查点指纹；首次补救/普通 pending/已决定补救各自按名字持久化，互不污染；反向切换时来源侧正是目标侧的名单跳过并保留，来源侧是本次源侧的名单（含 `rescue_names`）同样在完整切换前按指纹/基线检查目标侧，较新则保留；同模式只重试另一方向名单并保留同侧名单。缺映射记 pending 下次重试（每次最多成功解析 3 个；HTTP 404 明确无账号并缓存 24 小时不占额度，超时/5xx 暂时失败最多容忍 6 次并缓存 5 分钟，已解析正版映射/404 持久缓存到 `.deploy/uuid-sync-mojang-cache`，成功缓存同样 24 小时过期、缓存最多 500 条，每次总 HTTP 请求上限 12；3 秒连接/4 秒请求超时）。完整切换/`--force-rescue` 把 state 中名字补进身份簿；切换与 `--force-rescue` 同开打印忽略提示；同内容文件不计 `migratedAny`（AuraSkills 同内容也不清 Essentials 缓存）；备份成功复制后才登记已备份；覆盖前备份到 `.deploy/uuid-sync-backup/`（含回滚状态快照 `uuid-sync.state.bak`，数据库伴随 WAL/SHM/`-journal` 文件一并备份）；SQLite/DuckDB 的 `changes` 仅在 commit 成功后计数；`deploy.sh` 用 `sort -V` 选最新 JDBC jar；程序异常打印醒目警告和堆栈，不阻断开服 | `UuidSync.java`、`.deploy/src/{whitelist,admins}.txt` |
| 5 | 写 `eula=true`，用 Aikar 参数 + Java 25 紧凑对象头启动 `paper.jar --nogui` | |

`AUTO_UPDATE=0` 时：已存在的 jar 一律不更新，只装缺的。

### server/ 和 server-init/ 的区别

- `server/` = **仓库说了算**，每次开服覆盖。放这里的文件在面板上手改会被下次开服冲掉。当前内容：
  - `server/plugins/LuckPerms/yaml-storage/groups/*.yml`、`tracks/jianghu.yml`：41 个等级分组（`default`、`lv01`…`lv40`），由 `scripts/gen_ranks.py` 生成。
  - `server/plugins/BetterModel/config.yml` + `models/tw_naga|tw_lich|tw_hydra.bbmodel`：模型引擎配置和三个首领模型。
  - `server/world/datapacks/zhuanzhu-menu/`：数据包，给原版「快捷操作」（默认 G 键）和 Esc 暂停菜单加一个对话框（打开菜单/随身背包/工作台/末影箱/铁砧）。
- `server-init/` = **只放一次**，之后可以在面板上改。当前只有 `server-init/plugins/LuckPerms/config.yml`（`storage-method: yaml`）。另外 `patches.txt` 也会把 `storage-method: h2` 改成 `yaml`，双保险。

## 4. GitHub Actions（`.github/workflows/update.yml`「更新插件版本」）

触发：每天 UTC 20:00（北京时间 04:00）；手动 Run workflow；推送到 main 且改了 `plugins.txt`、`ranks.txt`、`shop.txt`、`web/**`、`server.conf`、`custom/**`、`scripts/**`、工作流本身。

> 注意：`admins.txt`、`whitelist.txt`、`patches.txt`、`properties.txt`、`server/**` 不在触发路径里。它们由 deploy.sh 开服时直接读，不需要 Actions。网页管理员名单也由插件每轮同步上报 `admins.txt`（Worker 存进 meta，改了名单重启服务器后几秒生效，不用重新部署网页；只有首次同步前的旧插件/新库才回退构建时写进 Worker 的 `DATA.admins` 名单）。

步骤：

1. **编译 `custom/*/`**：Temurin JDK 25 + Gradle 9.2.1，`gradle --no-daemon build -x test`，jar 复制到 `build-out/<模块名>.jar`。
2. **发布到 Release `custom-latest`**（`gh release upload --clobber`）。服务器从 `https://github.com/Destrudos6/mini-world-server/releases/download/custom-latest/jianghu.jar` 下载。
3. **`scripts/resolve.py`**：查 Paper 最新 STABLE 构建（fill.papermc.io v3）、每个插件支持 `MC_VERSION` 的最新 release（Modrinth/Hangar；Jenkins 取 lastSuccessfulBuild），算 sha256，写 `plugins.lock`。查询失败的沿用旧 `plugins.lock` 里的那一行（只有 `plugins.txt` 里删掉的插件才移除），并写进 `build-out/problems.txt` 在日志里警告。
4. **备份插件到 Release `plugins-mirror`**（非 GitHub 地址的 jar 全部下载一份上传；先下到 `.tmp` 并用 `unzip -tq` 校验通过才替换，失败保留旧备份并打 warning，本次全失败时跳过上传；2026-12-21 `f423e7e3`）。
5. **`scripts/gen_ranks.py`**：`ranks.txt` → `ranks.json` + LuckPerms 分组。
6. **有变化就提交**：`plugins.lock`、`ranks.json`、`server/plugins/LuckPerms`，同时更新 `.version`（时间戳），提交人 `github-actions[bot]`，信息「自动更新插件版本 YYYY-MM-DD」。推送被人工提交抢先时自动 `git pull --rebase --autostash` 后重试一次，仍失败报明确错误（`f423e7e3`）。
7. **生成网页图标**：`scripts/build_assets.py` 从 Mojang 下载对应版本客户端，渲染商店用到的物品图标（64×64）和中文名 `names.json`，强推到 `icons` 分支（Mojang 贴图不进 main）。
8. **部署网页**：只有仓库 Secrets 里有 `CF_API_TOKEN` 时才跑 `build_worker.py` + `deploy_worker.py`。**目前没有设置这个 Secret，这一步一直被跳过**，网页都是 Agent 手动部署的；`f423e7e3` 起没配 Token 时会打 `::warning::` 并在运行摘要写明「网页部署：跳过」，不再静默。解决办法：在仓库 Settings → Secrets and variables → Actions 加 `CF_API_TOKEN`（需要「Workers Scripts 编辑」权限的 Cloudflare API 令牌），之后推送 `web/**` 就会自动部署。是否要这样做由用户决定（涉及令牌，Agent 不要自己去建）。

> 因为 Actions 会自动往 main 推提交，Agent 推送前**一定先 `git pull --rebase`**。

## 5. Cloudflare Worker「mc-jianghu」（https://mc.zefx.site）

- 代码：`web/worker.js`（Worker + Durable Object 类 `Hub`，SQLite 存储），前端单页 `web/app.html`（登录后底部切换「专注」「游戏」两页，专注页只放番茄钟和等级进度，游戏页放商店等分类）。
- 构建：`scripts/build_worker.py` 把 `ranks.json`、`shop.txt`（解析成数组）、`admins.txt`（小写名单，仅作插件首次同步前的回退）、物品中文名、`app.html` 塞进 `worker.js` 的 `/*__DATA__*/` 和 `/*__HTML__*/` 占位，输出 `build-out/worker.js`。
- 部署：`scripts/deploy_worker.py` 直接调 Cloudflare API `PUT /accounts/<id>/workers/scripts/mc-jianghu`（不用 wrangler），绑定 Durable Object `HUB` → 类 `Hub`。首次创建时要 `CF_NEW=1`（带 migrations）。
- 自定义域名 `mc.zefx.site` 已绑定；workers.dev 地址也能用（未核实具体子域名）。
- 只有一个 Durable Object 实例：`env.HUB.idFromName("main")`，所有数据都在里面，强一致，不会重复扣钱。

### 职责

| 功能 | 说明 |
|---|---|
| 番茄钟 | 网页开始/完成/放弃；计时存在服务器端，刷新、关页面不打断；完成时按结束时刻记日期；25/45/60/90 分钟 = 1/2/3/4 个番茄（`daily.sessions` 记今日番茄数，完成事件和同步结果带 `tomatoes/today_tomatoes`）；`focusFinish` 响应和 `focus` 事件另带 `first_today`、`streak`、`streak_bonus`（乘数 1/1.1/1.2/1.3，旧字段和 `firstToday` 保留），金币为 `round(minutes × 0.4 × 连续倍率)` 后今日首个番茄再 ×2；可选的专注标签由 `cleanFocusLabel` 清洗（去 `§` 色码/控制与零宽双向字符、空白压成单空格、按 Unicode 码点最多 30 个），经 `/api/server/sync` 的 `running_label` 下发给插件（只在本人界面展示，截到 10 码点；`/api/board`、`/api/status`、管理列表和事件都不含标签） |
| 专注记录 | `/api/history`（需登录）在原 `ledger`/`days` 上新增 `focus`（本人最近 30 条 `status='done'` 明细，按 `COALESCE(finished,start)` 倒序，空/纯空白标签归一为「未填」，每条 `{start,finished,minutes,label,coins}`）和 `tags`（滚动近 7 天按标签汇总 `{label,sessions,minutes,coins}`，分钟降序、标签码点升序）；只查当前登录玩家，不进 `/api/board`、`/api/status` 等公开接口 |
| 等级 | `levelFor(hours)` 按 `ranks.json` 的门槛算；升级时写事件 `levelup` 给插件 |
| 金币 | 账本表 `ledger`；专注 0.4 金币/分钟 × 连续倍率（连续 3/7/30 天 ×1.1/1.2/1.3），每日首个番茄再 ×2；打怪 `earn`；扣费 `charge`；道具发放 `grant` |
| 商店 | `buy`：等级门槛、每日限购次数、折扣；物品通过 `give` 事件发到游戏；飞行券直接加到账户 |
| 网页账号 | 游戏 ID + 密码（PBKDF2-SHA256 10 万次）；注册要玩家在线并在游戏聊天点确认；连错 5 次锁 10 分钟；会话 cookie `jh` 180 天 |
| 网页管理 | admins.txt 名单里的人（插件同步，见下）+ 当前是 OP 的人：看玩家列表、改金币/小时/等级/飞行券、清零下单次数、重置玩家、重置服务器密钥 |
| 资源包托管 | `/pack.zip`（`?v=<sha1>` 时长缓存）、`/pack.sha1`；分块存（每块 1 MB，整包上限 20 MB） |
| 图标代理 | `/icons/<id>.png` → GitHub `icons` 分支（raw.githubusercontent.com，失败再试 jsDelivr），边缘缓存 7 天 |
| 攻略页 | `app.html` 里的「攻略」（未登录也能看），解锁等级从 ranks 自动读 |
| 旧地图地址 | `/map`、`/map/*` 302 回首页（BlueMap 已删） |

### 数据表（Durable Object SQLite）

`players`（uuid、name、focus_sec、coins、level、streak、last_day、fly_claim、fly_global、title、admin、claim_given、pw）、`sessions`、`codes`（旧，已不用）、`focus`（`start/minutes/status/finished/coins/label`，索引 `idx_focus_uuid_done(uuid,status,finished)` 供历史明细/汇总）、`daily`（含 mob、boss 当日打怪金币）、`events`（发给插件的事件队列）、`ledger`、`meta`（`server_key` 的 sha256、`last_sync`、`admins` 同步来的管理员名单）、`pw_pending`、`login_fail`、`pack_chunk`、`pack_meta`（以及旧表 `pack`）；幂等请求编号去重表 `earned_rid`、`charged_rid`（`maintain()` 清理 7 天前记录）。

### 接口一览

服务器接口（请求头 `x-server-key: <密钥>`，网页只存密钥的 sha256）：

| 路径 | 用途 |
|---|---|
| `POST /api/server/register` | 首次注册密钥（已有登记时 403；网页管理页「重置服务器密钥」后可重新注册） |
| `POST /api/server/sync` | 每 5 秒：上报在线玩家（uuid/name/是否管理模式）、OP 列表、`admins.txt` 名单（`admins`，Worker 清洗后存 meta，空数组也覆盖）、已处理事件 id（`acks` 去重过滤后经 `json_each` 批量 UPDATE 确认，非数组忽略；OP `admin` 目标集合未变跳过全表 UPDATE；在线玩家的今日统计/进行中番茄批量预取）；返回在线玩家数据（含 `running`/`running_total`/`running_label`，以及连续/解锁派生字段 `streak_days`/`streak_mult`/`streak_next`/`next_unlock`；同时保留旧 `streak`/`next`。`running_label` 清洗后最多 30 码点，无进行中或空标签时为空串；只在这个服务器密钥接口返回。`streak_days` 只在 `last_day` 是今天、昨天或提前结算的明天时有效，否则为 0；`streak_next` 为 `{days,need,mult}` 或 `null`；`next_unlock` 为 `{level,name,hours,reward}` 或满级 `null`，会跳过没有奖励/内容的等级）和未确认事件（在线玩家的事件全发并优先，离线玩家只发 `focus`/`setlevel`/`claim`/`title`，最多 100 条） |
| `POST /api/server/revive` | 每日复活：被锁定的玩家登录时立刻核对今日番茄数（返回 `{ok, day, today_tomatoes}`） |
| `POST /api/server/pack` | 上传资源包（`content-type: application/zip`） |
| `POST /api/server/buy` | 游戏内下单 |
| `POST /api/server/earn` | 打怪金币（普通怪每日上限 20，Boss 每日上限 100，返回对应 `cap`）；可选 `rid`：同 rid 重放不重复加币，返回原 `granted` 和当前 `today`/`coins`/`cap`；不带 rid 保持旧行为 |
| `POST /api/server/charge` | 修理/吃饱/回血扣金币；可选 `rid`：同 rid 重放不重复扣，返回 `{ok:true, coins: 当前}`；业务失败不记 rid |
| `POST /api/server/grant` | 道具发东西：`fly_global`/`fly_claim`（≤20 张）、`coins`（≤100000，也用于收费未执行的退款）、`title` |
| `POST /api/server/fly`、`/title`、`/focus`、`/setpw`、`/pwconfirm`、`/admin` | 用飞行券、设称号、番茄完成/放弃、游戏内设网页密码、确认网页注册、管理操作 |

网页接口：`/api/config`（公开，ranks + shop）、`/api/board`、`/api/status`（公开：是否注册、上次同步几秒前、在线人数、OP 数）、`/api/register`、`/api/login`、`/api/me`（保留旧 `streak`/`next`，新增 `streak_days`/`streak_mult`/`streak_next`/`next_unlock`）、`/api/logout`、`/api/focus/start|finish|cancel`、`/api/shop/buy`、`/api/fly`、`/api/title`、`/api/history`（需登录；返回 `{ledger,days,focus,tags}`，`focus`/`tags` 只含本人）、`/api/admin`。改数据的接口只接受本站 `POST` + `application/json`（防跨站）。

## 6. 数据流（插件 ↔ 网页）

1. **开服**：插件读 `plugins/MiniWorld/config.yml` 的 `key`；为空就生成 32 字节随机密钥并 `register`。网页只认第一个注册的密钥（TOFU）。
2. **同步（每 5 秒，`JiangHu.sync()`）**：插件 POST 在线玩家 + OP 列表 + `admins.txt` 名单 + acks → 网页 `ensurePlayer`（同名旧 UUID 自动迁到新 UUID）、给在线玩家补算等级、更新网页管理员名单（有同步记录时以同步名单为准，允许清空；无记录回退 `DATA.admins`）、返回 `players`（等级、金币、小时、今日分钟、连续天数、飞行券、正在进行的番茄 `running`/`running_total`/`running_label`、折扣、限购……）和 `events`。`running_label` 是专注标签（清洗后最多 30 码点），插件只在本人 BossBar/主菜单/记分板读取，好友在线列表只用 `running` 时间戳判断是否专注中。
3. **事件处理（`JiangHu.handleEvent`）**：`levelup`（`lp user <uuid> parent set lvXX`、GP 加领地格、发礼包、广播+标题+烟花）、`give`（背包放不下就先不确认，空出位置后自动补发）、`setlevel`、`claim`（降级收回领地格）、`fly`（`lp ... permission settemp essentials.fly|jianghu.fly.claim true 1h accumulate`）、`title`（LuckPerms 后缀）、`focus`（事件带 `first_today`/`streak`/`streak_bonus` 和旧字段，插件拼「今日首个双倍、连续 N 天金币 +P%、今日复活还剩 L 次」备注并兼容没有新字段的旧事件；在线与否都更新每日复活番茄数）、`pwconfirm`（聊天里可点的确认）。玩家不在线的 `give/levelup/fly/pwconfirm` 留在库里等上线再发（插件离线只处理 `focus/setlevel/claim/title`）。处理完的事件 id 在下次同步时确认。
4. **游戏 → 网页的主动请求**：下单、扣费、打怪金币（每 5 秒批量，带 `rid` 幂等编号）、道具发放（含收费未执行退款）、设称号、用飞行券。**Worker 需先于插件上线**：新插件会对不确定的扣费/加币用同一 `rid` 重试，旧 Worker 不认 `rid` 会重复扣/加；新 Worker 兼容旧插件（不带 `rid` 按旧行为）。
5. **网页配置**：插件每 30 分钟 `GET /api/config` 拿 ranks 和商店表（商店/菜单都用它）。
6. **密钥被拒（403）**：插件每分钟最多自动重新注册一次。如果网页已登记别的密钥（比如删档重装后生成了新密钥），需要网页管理员点「重置服务器密钥」，插件会自动重新注册。

## 7. 服务器上的重要文件（不在仓库里）

| 路径 | 内容 | 注意 |
|---|---|---|
| `plugins/MiniWorld/config.yml` | 插件配置，含 **`key` 服务器密钥**（旧版目录 `plugins/JiangHu` 会由 `deploy.sh` 自动迁移） | 绝不进仓库；迁移服务器时要带走，否则要在网页重置密钥 |
| `plugins/MiniWorld/pack.zip` | 合成好的资源包 | 自动生成 |
| `plugins/MiniWorld/twilight-portals.yml` | 暮色之门两头坐标 | 删世界时一起删 |
| `plugins/MiniWorld/twilight-state.yml` | 暮色世界全服解锁记录（谁、何时） | 删了就重新锁上 |
| `plugins/MiniWorld/spirits.yml` | 精灵结契/召唤记录（每种精灵的抓宠球实体数据、名字、当前召唤） | 删了就清空所有精灵 |
| `plugins/MiniWorld/revives.yml` | 每日复活状态（每人：日期、已用、今日番茄数、是否锁定） | 删了就清空当天复活记录 |
| `plugins/MiniWorld/parkour.yml` | 跑酷个人最佳和通关次数（按玩家 UUID、地图 id） | 删了就清空跑酷成绩 |
| `plugins/MiniWorld/parkour-placed.yml` | 每张跑酷地图在 `parkour` 世界的摆放原点（地图 id → `"x,y,z"`） | 删掉某行或整份后对应地图下次用到时重新摆放（见 docs/04 第 10.8 节） |
| `.deploy/src/` | 本次拉下来的仓库 | 插件从 `.deploy/src/admins.txt` 读管理员名单 |
| `.deploy/installed` | 已装插件记录 | 删掉会让所有插件重下一遍 |
| `.deploy/uuid-sync.state` | 上次生效的 `online-mode`（`last_mode`）、权威的按名字记录 `pending_records=`（可附 `pending_write=` 写入前检查点），以及派生写回的按来源方向两组 pending（主组 `pending_source`/`pending_names`/`pending_rescue`/`pending_since`/`pending_continue_names`，另一方向 `pending_alt_source`/`pending_alt_names`/`pending_alt_rescue`/`pending_alt_since`/`pending_alt_continue_names`；旧版只有主组也能读）、已决定补救名单（`rescue_names`） | 完整切换在重 I/O 前先记旧侧标记、完成后才写新侧；pending 重试不改 `last_mode`，并按来源方向校验目标侧是否比 `pending_since`（或源侧）更新；确认继续复制前先写继续名单，中断后直接续完；反向切换目标侧=名单来源侧时跳过名单玩家并按原方向保留名单，新失败写入另一方向不混用 `pending_source`；补救先写 `rescue_names` 再复制，全部成功或确认无需同步才移除；删掉后正版模式首次开服只做安全补救（离线逐玩家数据更新/正版无数据才同步） |
| `.deploy/uuid-sync-backup/<时间>/` | 切换 UUID 时覆盖/修改前的目标原文件备份（按相对路径，只备份原本存在的文件；数据库 `-wal`/`-shm`/`-journal`/`.wal` 若存在一并备份）+ 回滚状态快照 `uuid-sync.state.bak` | 恢复：停服后把除 `uuid-sync.state.bak` 外的文件按原相对路径拷回服务器根目录，手动清理同步新建、不在备份里的目标侧文件，再把 `uuid-sync.state.bak` 复制覆盖 `.deploy/uuid-sync.state`，然后重启；自动累积，确认无误后可手动清理 |
| `whitelist.json`、`ops.json` | 原版白名单/OP | 线上正版模式是 Mojang 正版 UUID（旧离线 UUID 条目由 `WhitelistFix` 按名字改掉）；测试服离线模式是离线 UUID，见 docs/06 |
| `world/`、`world_nether/`、`world_the_end/`、`parkour/` | 世界存档；暮色世界在 `world/dimensions/minecraft/world_twilight`，跑酷世界是服务器根目录的 `parkour/` | 见 docs/04「删世界」和第 10.8 节 |
