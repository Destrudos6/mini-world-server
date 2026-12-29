# 10 自动测试

改了功能，就让机器人和真客户端替你把服务器从头玩一遍。写于 2026-12-19。

## 1. 一条命令

```sh
sh scripts/test/run.sh            # quick：编译插件 + 剧本（机器人进服、网页、箱子菜单/商店），约 10~15 分钟
sh scripts/test/run.sh full       # full：quick 的全部 + 官方客户端截图（首领模型、道具图标、菜单），约 20~30 分钟
sh scripts/test/run.sh quick 04 shop   # 只跑名字里含 04 或 shop 的剧本
sh scripts/test/run.sh quick 39-tinkers 10-resource-pack 18-dialog-menus   # 匠造台相关：39 匠造台、10 资源包、18 主菜单回归
sh scripts/test/run.sh list       # 列出全部剧本
sh scripts/test/run.sh serve      # 只把环境搭起来不跑剧本（排查用，见第 6 节）
sh scripts/test/run-with-retry.sh quick  # 失败等一会儿后只重跑失败剧本（最多重试一次）
MWT_SHARD=1/3 sh scripts/test/run.sh quick  # 只跑 1/3 分片（并行拆任务用，见第 7 节）
```

- 退出码：`0` 全部通过，`1` 有剧本失败，`2` 测试环境本身没搭起来。
- 报告：`test-report/report.md`（中文结论、失败原因、失败前的服务器日志、截图审阅清单）、`test-report/index.html`（截图一览）、`test-report/results.json`、`test-report/logs/`（`server.log` 测试服、`worker.log` 本地网页、`client.log` 真客户端、`scenarios/<剧本>.log` 每个剧本的详细过程）。
- 需要：Linux（x86_64 或 aarch64）、Node.js 20+、Python 3、`curl`、`unzip`。JDK 25、Gradle 9.2.1、Playwright 浏览器第一次运行时自动下到缓存。full 还要 `Xvfb`、`xdotool`、ImageMagick（`import`）、Mesa（llvmpipe 软件渲染，含 EGL）。
- Linux 本地跑 quick 还要装 Playwright chromium-headless-shell 的系统库（Actions 的 `npx playwright install --with-deps` 会自动装，本地手动跑要自己装）：`sudo apt-get install -y libnss3 libnspr4 libasound2t64`，否则 11-web 会报 `browserType.launch` 起不来。
- 环境变量（都可不设）：
  | 变量 | 默认 | 作用 |
  |---|---|---|
  | `MWT_CACHE` | `~/.cache/mws-test` | 下载缓存（JDK、Gradle、底包、测试插件、客户端文件、浏览器） |
  | `MWT_WORK` | `/tmp/mws-test` | 临时测试服目录（每次清空重建） |
  | `MWT_HEAP` | `1536` | 测试服 Java 堆（MB） |
  | `MWT_CLIENT_HEAP` | `1536` | 真客户端 Java 堆（MB） |
  | `MWT_DISPLAY` | 自动开一个 Xvfb | 用已有的 X 屏幕（如 `:99`） |
  | `MWT_KEEP=1` | | 测完不删临时目录 |
  | `MWT_ATTACH=1` | | 接到 `serve` 开着的环境上跑剧本（省开服时间） |
  | `MWT_SHARD=i/n` | | 只跑第 i 个分片（共 n 个）；按文件名排序取模，互不重叠且结果稳定 |
  | `MWT_RETRY_DELAY` | `60` | `run-with-retry.sh` 首次失败后等待多少秒再重跑（0 为立即） |
  | `BOT_VERSION` | `26.1` | 机器人用的协议版本 |

## 2. 原理

```
run.sh ─ 准备 JDK/Gradle/npm 依赖/浏览器
  └ tests/harness/main.mjs
      1. gradle build custom/jianghu → jianghu.jar
      2. 本地网页：scripts/build_worker.py（JH_TEST=1）→ wrangler dev（本机 127.0.0.1:8787，SQLite 在临时目录）
      3. 测试服：用仓库自己的 deploy.sh 搭 Paper 26.3 + plugins.lock 全部插件（和正式服同一条部署路径）
         + 刚编译的 jianghu.jar + 只给测试用的 ViaVersion/ViaBackwards；MiniWorld（`plugins/MiniWorld`）的 api 指向本地网页
      4. 依次跑 tests/scenarios/NN-*.mjs；每个剧本结束后检查这段时间的服务器日志有没有报错
      5. 写报告；GitHub Actions 里再写中文摘要
```

- **绝不碰正式环境**：测试服监听 127.0.0.1，网页是本地 wrangler，插件密钥是新注册的；不连 mc.zefx.site、不连面板。
- **底包**：第一次会建一个「底包」（Paper、全部插件、首次开服生成的插件配置和世界）放在缓存里。`plugins.lock`、`server.conf`、`properties.txt`、`tests/test-plugins.txt` 和 `BASE_VERSION` 不变就复用；每次测试都从底包复制一份全新的，所以每次都是「全新环境」（暮色世界没解锁、没人有等级）。
- **测试服固定离线模式**：仓库 `properties.txt` 是正式服的正版验证（`online-mode=true`），但机器人是离线账号；`tests/harness/server.mjs` 的 `makeSrc()` 会把测试部署副本 `.deploy/src/properties.txt` 改成 `online-mode=false`（不动仓库文件），这样 `deploy.sh` 仍走离线 UUID 白名单合并。底包 key 包含 `properties.txt`，改它自动重建底包。
- **测试辅助**：只给测试服的小插件 `tests/uitest/`（不进 `plugins.txt`、不上正式服）提供 `/uitest spawn <世界> <生物> <x> <y> <z>`（按 `NATURAL` 原因触发生物刷新，测试刷怪替换）、`/uitest exhaust <玩家> <数值>`（发一次 `EntityExhaustionEvent` 并打印处理后的疲劳值）、`/uitest weather [世界]`（打印天气和持续时间）、`/uitest plaguecheck [世界]`（数瘟疫刷出的僵尸村民和其中不怕太阳的数量）、`/uitest dialog <main|homes|claims|players|travel|style|tools|misc|revive|guide>`（给真客户端截图剧本直接打开原生 Dialog 页面，只给测试服用）、`/uitest mobflags <选择器>`（读攻城/民兵 PDC 标记、体型、引信和四格装备）、`/uitest gpinfo <玩家>`（反射读 GP 剩余/累计/奖励领地和领地数）、`/uitest village info <id>`（`VillageManager.debugInfo`）、`count <id> <project>`、`landmark <id> <project> <stage>`、`protects <world> <x> <y> <z>`、`trybreak <player> <world> <x> <y> <z>`（触发一次 `BlockBreakEvent` 看是否被村庄保护拦下）、`player <name> <id>`、`stock <id>`、`hawker`、`effects <player>`、`consume <player>`（手工触发一次 `PlayerItemConsumeEvent`）、`entities <id>`、`lint`（合并建筑/特产/交易/委托/守村战的配置与静态自检）、`/uitest militiavisual <选择器|UUID>`（跨世界按 PDC `miniworld:militia_visual` 找到跟随该村民的 Mannequin，读位置/朝向、六格装备、铭牌/描述/属性和村民本体隐形状态）、`/uitest itemcount <x> <y> <z> <半径> <物品>`（数地面掉落数量，测死亡不复制装备）、`/uitest militia info|rclick|blowitem`（读民兵指令模式/post/patrolB/prev/hand/target、模拟右键民兵含潜行参数、模拟右键手持/背包号角吹奏）、`/uitest rumor info|camp|loot|open|usenote|tick|notecamp`（读传闻追踪统计、营地位置与容器、宝箱物品计数、模拟开箱、直接读纸条、强制跑一次周期批刷、读主手/背包纸条指向的 campId）、`/uitest inv <玩家>`（服务端权威背包清单：每格输出 `slot#材质#数量#base64中文名#base64lore`，绕开 ViaVersion 对自定义组件名的解析差异）；`/uitest vitals status|set|reset|hunger|sethunger|bottle|nocache|damage|regain|checking|internal ...`（口渴/理智状态读取与设定、重置、饥饿三值、给水瓶、清网页缓存模拟同步前、触发伤害/回血事件并验证 `MoonItems.checking`/口渴自伤标记）。`resetPlayer()` 也会调 `uitest vitals reset`。
- **每个剧本开始前重置世界**：`resetWorld()`（`tests/scenarios/_lib.mjs`）把世界事件结束（`jh event end`）、复活日期恢复自动并重置所有人的今日复活状态（`jh revive day auto`、`jh revive reset all`）并删掉 `world-events.yml`、时间天气、gamerule、两个维度里的怪和掉落物、forceload 平台、暮色的全服解锁记录和传送门连接恢复成刚开服的样子，文化村庄执行 `jh village removeall` 并删掉 `villages.yml`、`village-players.yml`，免得上一个剧本留下的全局状态影响下一个。玩家自己的状态仍由各剧本开头的 `resetPlayer` 负责；世界事件的状态文件被删后，`WorldEvents` 在下一次 tick 会发现文件不存在并重置内存状态（下一场倒计时重新随机）；其余插件内存里的状态（管理模式、月相）仍要剧本自己收尾。跑酷世界、摆放记录和 PB 成绩也不在 `resetWorld` 清理范围（33 号剧本自己 `/parkour leave` 回主世界）。
- **机器人**（`tests/harness/bot.mjs`）：mineflayer 离线账号。mineflayer 目前最高支持 26.1 协议，测试服额外装 ViaVersion + ViaBackwards 让它进 26.3 服（**只装在测试服，绝不写进 plugins.txt**）。测试机器人经 ViaVersion 进入，`DialogMenus` 自动回退到箱子菜单（`MenuGui`），所以剧本可直接断言窗口和槽位。
- **网页**（剧本 11）：Playwright 的无界面 Chromium 打开本地网页：注册（游戏里机器人点确认）→ 登录（默认「专注」页，沉浸页隐藏底部切换）→ 专注（测试版网页可选 0.1 分钟；`JH_TEST=1` 时完成接口跳过「还没到时间」检查，可提前结算 25/45/60/90 分钟档位）→ 升级 → 底部切到「游戏」页商店下单（游戏里到货），刷新还在游戏页 → 管理员管理页 → 手机尺寸（专注页和游戏页），每步截图。
- **真客户端**（剧本 12，只在 full 跑，`tests/harness/client.mjs`）：
  - 自己实现的最小启动器：按 Mojang 版本清单下载官方客户端 jar、库、资源（跳过声音，约 110 MB）。aarch64 上把 LWJGL 原生库换成 Maven Central 的 arm64 版。
  - 离线账号 `Hachimew`（在 admins.txt 里），`--quickPlayMultiplayer` 直接进测试服。
  - 预先写好 `servers.dat`，把测试服的「服务器资源包」设成「启用」→ 进服自动接受资源包，不弹确认框。
  - 预先写好 `options.txt`：中文界面、关声音、跳过第一次启动引导和多人游戏警告、GUI 缩放 2、1280×720。
  - 在 Xvfb 虚拟屏幕上用 Mesa llvmpipe 软件渲染（**必须 `SDL_VIDEO_FORCE_EGL=1`**，见第 8 节）；`xdotool` 按键打字；ImageMagick `import` 截全屏。
  - 剧本：（机器人 Hachimew 先抓一只猫结契、召回、下线）→ 进服 → 开管理模式 → 去暮色世界 → 在高空铺一块平台当摄影棚 → 依次召唤三个首领（定住 NoAI）、换角度对准截图 → 回主世界 → 用 `/jh give` 把全部月相道具分两批放进背包、按 E 截图 → 拍村民民兵外观（用 `summon` 的 `equipment` NBT 直接穿好铁甲+铁剑、钻甲+弓，等跟随的玩家外观 Mannequin 同步六格装备和铭牌、村民本体对客户端隐藏后用显式 yaw/pitch 对准胸口，`c046-militia-iron`、`c047-militia-diamond`）→ 召唤精灵猫对准截图 → 建筑魔杖截图（`c048-build-wand`） → 清空背包后用 `/uitest tinkers givepart` 发 8 件示例部件（七种材料颜色、六种部件形状）和 `/uitest tinkers givetool` 发 7 把不同头/柄/绑定的示例工具（镐/剑/斧/锹，含下界合金防火镐），按 E 截背包图 `c049-tinkers-items`，再 Escape 并清空背包 → `/menu` 打开原生 Dialog 主菜单并截图，再用 `/uitest dialog homes|claims|players|revive|guide` 打开「我的家」「我的领地」「在线玩家」「今日复活」「新手指南」子页截图；再用 `/zao` 截匠造台主页 `c05b-tinkers-home`、`/uitest tinkers open parts` 截做部件网格 `c05c-tinkers-parts`、`/uitest tinkers open assemble` 截组装工具页 `c05d-tinkers-assemble`，再 `/cun` 截村公所主页 `c05e-villagehall`、`/uitest stardew open ship` 截出货箱 `c05f-villagehall-ship`（每张截完 Escape；机器人经 ViaVersion 会自动回退箱子菜单，不会干扰机器人剧本）。
  - **像素规则**（`checkPixels`）：品红缺贴图像素（R、B>230，G<30）超过 0.3% 失败；全黑/全一个颜色失败；指定区域（如画面中间）颜色变化太小算「空的」失败。像素规则只抓明显问题，**模型长得对不对要人/Agent 看图判断**。

## 3. 剧本清单

| 剧本 | 测什么 |
|---|---|
| 01-join-whitelist | 白名单里的人能进、名单外被挡；默认不是 OP；离线 UUID；`whitelist.json` 原子写入后没有残留 `.tmp`；仓库 `properties.txt` 是 `online-mode=true` 而测试服强制 `online-mode=false`；`deploy.sh` 正版分支不生成离线 UUID、离线分支照旧（临时目录轻量验证）；部署脚本加固（临时目录轻量验证）：`server.properties` 保留 `motd` 字面 `\u00a7` 与其他反斜杠、`patches` 的 `from` 按字面匹配（含 `\t`/`\`）且 `to` 的 `\n` 展开为多行、CRLF 保留 `\r`；离线白名单合法旧文件保留控制台条目并清理 `.lines/.tmp` 残留、截断或内部损坏的旧文件按空名单重建合法 JSON 且保留名单玩家；`start.sh`/`deploy.sh` 的 curl 总超时（`deploy.sh` 还检查 `--retry-max-time 360` 与慢流断开 `--speed-limit 20480 --speed-time 25`）静态检查与 `sh -n`；插件把在线玩家同步到网页；`/jh info`；进服 3 秒提示含 [打开菜单] 和可点 [先看新手指南]（`run_command` 指向 `/menu guide`） |
| 02-admin-mode | 管理模式：菜单开（确认）→ OP、能切创造；关 → 撤 OP；控制台 deop 后 65 秒不会被加回；重进默认关 |
| 03-menu | 箱子菜单：按钮齐全、未解锁按钮灰色并写「Lv.X 解锁」、等级奖励页（等级物品仍 >=40，槽 41「下一级解锁」信息物品指向 Lv.1）、商店、关闭；主菜单「今日复活：剩 N 次 · 番茄 M 个」摘要和「新手指南」入口；今日复活页规则（基础 5 次/番茄/0 点刷新/锁定/自动扣 1 个/已用完锁定）和「打开专注网页」发链接+密码入口；新手指南 6 步说明与直达按钮（设家→我的家、等级→等级奖励、圈地→我的领地、世界事件→世界事件、暮色/专注网页→聊天提示或链接）；`/menu guide` 与 `/menu revive` 直达并返回主菜单 |
| 04-twilight-portal | 机器人亲手建暮色之门（倒 4 桶水、种 12 朵花、往水里连扔两颗钻石只收走 1 颗、只建 1 扇门）；建门中途把水坑换成石头则门不建成、钻石退回；没人到 Lv.20 走进门被挡；到 Lv.20 全服解锁、进门、回程门回主世界 |
| 05-level-perks | 网页改等级 → 插件同步 → 随身工作台、坐下等特权和生命/攻击加成按等级生效、降级收回 |
| 06-shop | 箱子商店：金币不够买不了；买了扣网页金币、东西进背包；分类翻组后能找到并购买附魔书；新商品附魔金苹果（120 金币）、不死图腾（360 金币）在对应分类可买并到货 |
| 07-bosses | 管理菜单去暮色世界、召唤三个首领（菜单 + 命令）、Boss 血条、击败广播、捡起奖励 |
| 08-moon | 血月/黑月/死月开关（标题、怪被加强、结束广播）；死月怪物拆石头、带数据的箱子保留、天亮后复原；月相金币倍率只在主世界生效（黑月/死月下界、末地杀普通怪没有倍率，主世界对照有 4/10 倍，下界带月相标记的怪仍按标记 4 倍）；月相凋零召唤、伤害按倍数折算、能打死 |
| 09-moon-items | 代表性月相道具：飞行券包、催熟粉、连锁斧、雷击箭等实际使用的效果；洞穴探测器使用后冷却写进玩家 PDC（`BukkitValues."jianghu:jh_cd_ore_finder"` 是约 30 秒后的到期毫秒时间戳） |
| 10-resource-pack | 资源包合成（只剩首领模型 + 道具外观，不再含/提示 MCGUI 菜单界面；解压后检查 pack.mcmeta、credits.txt 的新文案和 `build_wand` 的贴图/模型）→ 传网页 → 进服收到包请求，地址/哈希和实际文件一致；拒绝也能玩 |
| 11-web | 网页（见上）；网页商店新商品购买、`/icons/*.png`（含盾牌和新商品）返回 200 PNG、盾牌/不死图腾/附魔金苹果卡片图片真正加载成功（`naturalWidth > 0`）；配置加载失败页（拦截 `/api/config` 模拟断网、非 JSON、`{error}`，登录页和已登录页都显示「配置加载失败」+重试按钮、无 pageerror、重试后恢复）；直接调 Worker 接口验证 `/api/server/earn` 带 `rid` 幂等（同 rid 返回原 granted + 当前 today/coins/cap、跨玩家/非法 rid 被拒）与无 rid 兼容、`/api/server/charge` 带 `rid` 幂等（重放不重复扣、业务失败不记 rid、无 rid 兼容）、Boss 上限返回 `cap=100`；`/api/server/sync` 对离线玩家只下发 `focus`/`setlevel`/`claim`/`title`、不下发 `give`/`levelup`/`fly`/`pwconfirm`（在线玩家的事件都下发且排在离线事件前，离线 `pwconfirm` 上线后仍会下发），`/api/board` 的 `focusing` 只含未到期会话、过期 `running` 会话仍能 `/api/focus/finish` 正常结算（今日分钟/番茄数照旧；用不在游戏里的玩家，避开在线时插件先自动结算）；`/api/server/ack` 无密钥/错密钥 403、立即确认后 sync 不再下发、重复 id 幂等去重、无效 id 和非数组参数被忽略；`/api/server/sync` 的 `acks` 传数字/对象不报错、去重过滤后批量确认不再下发；`sync` 更新 `admins` 名单后 `admins()` 缓存立即刷新（新增/清空均即时反映到 `/api/me` 的 `admin`），`o.op` true/false 切换同步 `players.admin` 且连续相同状态正常；`/pack.zip` 带哈希 ETag、匹配 `If-None-Match` 返回 304、复用内存缓存后再次下载内容仍一致；`/api/board` 的 focusing 不含 `label`/`running_label` 且不含标签内容；`/api/server/sync` 的 `running_label`（去 `§` 色码/控制字符/压缩空白、空标签/无字段/非字符串为空串、取消/结算后为空串、按码点截 30 且不拆 emoji，保留 `running`/`running_total` 等旧字段类型和值；`/api/status`、`/api/server/admin`、`/api/admin`、`/api/board` 不含标签）；专注页底部与首次完成后显示连续天数、金币加成/再连续天数、下一级解锁（Lv1/Lv2 还差小时，`/api/me` 保留旧 `streak` 并返回 `streak_days/streak_mult/streak_next/next_unlock`）；EventWeb 的 focus 事件同时带旧字段和 `first_today/streak/streak_bonus`；`/api/history` 返回 `ledger/days/focus/tags`（只含本人 done、按完成时间倒序、空/纯空格标签归「未填」、近 7 天标签聚合和金币），未登录 401，`/api/board`/`/api/status` 不含标签；记录页显示「近 7 天标签」「最近专注」「金币流水」、北京时间、分钟和金币，含 HTML 标签被转义（无注入 img），旧响应 `{ledger:[],days:[]}` 各区块显示空态且无脚本错误；满级 ToastWeb 通过网页开始/`finishFocus()` 完成 25 分钟首个番茄 toast/Notification 含「今日首个双倍」和 +20 金币、同日 45 分钟 +18 金币不再提示双倍/连续、满级底部显示全部等级奖励已解锁；前端和 Worker 纯函数校验倍率/下一档/空档/顺延/旧字段回退/标签归一化和北京时间 |
| 12-client-screens | 真客户端截图（只在 full）：暮色三首领、背包里全部月相道具、村民民兵（铁甲+铁剑/钻甲+弓，玩家外观 Mannequin 显示，村民隐身）、精灵猫、建筑魔杖（`c048-build-wand` 新贴图）、匠造台物品背包图（`c049-tinkers-items`：8 件部件 + 7 把工具，看七种材料颜色、四类工具造型和三层贴图）、原生 Dialog 主菜单（截图说明含连续加成/下一档、下一级解锁或满级提示、今日复活摘要、在线摘要行）、「我的家」「我的领地」「在线玩家」「今日复活」「新手指南」子页，匠造台箱子界面三张（`c05b-tinkers-home` 主页、`c05c-tinkers-parts` 做部件 6×7 网格、`c05d-tinkers-assemble` 组装工具选类型页），以及村公所箱子界面两张（`c05e-villagehall` 主页：收集包/出货箱/每日求助/村长的好感/返回，`c05f-villagehall-ship` 出货箱价目表：今日收购和三排农产品/渔获/料理图标加中文名，无紫黑缺贴图） |
| 14-branding-i18n | 品牌统一与中文补丁：插件名 MiniWorld、旧目录迁移、聊天前缀「迷你世界」、随身背包中文界面、进退服不广播、网页品牌、各插件中文配置就位 |
| 15-spirits | 精灵：首次打开送空抓宠球、抓宠球结契猫/狼成功后消耗（背包里消失、界面回到「结契抓宠球」、1/6→2/6，不能再用同一颗球签第二只）、普通牛收进球再放出来不消耗、空球/普通动物/已结契的猫结契失败不消耗且球里的猫还在、召唤跟随、`miniworld:spirit_*` 实体键、猫被动属性、空手右键精灵狼正常坐下/站起且不弹「不能收进球里」、拿抓宠球右键仍拦截、专注 55 小时解锁三阶狼技能；低矮兔子按真实客户端补发 `use_item` 抓取不会立刻放出、满球再点动物不放出、保护窗口后正常放宠、两包隔 80ms 到达仍能抓；`spirits.yml` 保存后无残留 `.tmp` |
| 16-world-perf | 附加世界性能自动优化：测试服 `server-overrides.txt` 把视距/模拟距离上限压到 3/2，启动日志里暮色世界从 4/4 实际收紧到 3/2，刷怪上限 30/8/3/5 和怪物刷新间隔 2 tick 生效；主世界/下界/末地不被改动；BetterModel 已加载且 max-sight 为 64 |
| 17-world-events | 世界事件：箱子菜单「世界事件」页和管理员「事件」标签、开启/结束要二次确认；战争（晴天；有 AI 的猪/牛/羊/村民被打后转身追人、靠近到近战距离才出手约 3 点并再次出手间隔约 1.5 秒；隔 5–6 格打 NoAI 猪玩家不掉血；记仇到期——测试服 `server-overrides.txt` 覆盖 `anger-seconds: 5`——、目标玩家下线（3 秒内，早于测试服 5 秒记仇到期）、事件结束和直接切换事件后 Goal/目标/速度 II 清理、不再追打、恢复原版 AI；敌对怪僵尸被打/记仇到期/战争结束后不挂 Goal 不加加速、目标保留并继续追近玩家；杀生反噬 4 点无视抗性 IV、自然怪变苦力怕）、饥荒（晴天、疲劳值 ×2、掉血获得 30 秒饥饿 II、结束后恢复）、瘟疫（阴雨、自然怪变女巫、附近刷 2–4 只不怕太阳的僵尸村民、结束清理并恢复天气）、死亡（全服雷暴、图腾正常救活、再死踢出且事件结束前无法进服、结束后可进）；`/time add 1d` 自动结束、无事件日后自动开启 10–30 天事件；红月不重置无事件日倒计时 |
| 19-revive | 每日复活与番茄时长：初始 5 次复活、`/jh info` 显示复活状态；连续死亡扣次数（剩 4/3/2/1/已用完），用完后再死被踢出并锁定、登录被拒；离线完成 25 分钟番茄（1 个）后立刻重登自动扣 1 个进服；45 分钟番茄（2 个）后锁定状态自动拿到番茄数、重登还剩 1 次；跨天（`/jh revive day` 模拟）重置为 5 次、番茄作废，切回当天后从网页同步恢复番茄数；在线完成 60/90 分钟番茄得 3/4 个番茄（聊天提示、`/api/me` 今日 10 个番茄、`/api/server/sync` 与 `/api/server/revive` 一致）；图腾保命不扣次数、普通死亡扣 1 次；非管理员看不了别人状态/重置/改日期，控制台可重置；首个 25 分钟番茄响应 `firstToday/first_today=true`、`streak=1`、`streak_bonus=1`、20 金币，同日 45 分钟 `firstToday/first_today=false`、`streak=1`、`streak_bonus=1`、18 金币，60/90 分钟聊天不误报「今日首个双倍/连续」且复活次数仍为 11/15；`/api/me` 和 `/api/server/sync` 同时保留旧字段并带 `streak_days/streak_mult/streak_next/next_unlock`（满级 `next_unlock=null`）；主菜单摘要初始/用完/拿番茄后（剩 5/0、剩 0/0、剩 1/3）；次数用完时今日复活页显示剩 0 次/未锁定及规则；管理员「复活」标签列出在线玩家剩余/番茄/已用/未锁定，重置单人和「重置全部今日复活」确认框取消不变、确定后 `revives.yml` 清零（含离线记录，用临时 `jh revive day` 避开网页对账），切回日期后 `/jh revive`、`/jh revive status`、`/jh revive reset` 仍兼容 |
| 18-dialog-menus | 菜单补全（机器人走箱子兜底）：主菜单有家/领地/玩家/消息设置/新手指南/今日复活入口及今日复活摘要；多个家（新建 home/home2、回家、改到脚下、改名及重名拒绝、非法家名中文/连字符被拒绝且原家仍在、大写自动变小写且下划线可用、删除、取消删除）；多块领地和子领地（列表标出、剩余格、点领地改名并写进 claim-names.yml、中文领地名可用、放弃改名领地后清掉名字、站在外面拒绝信任/取消信任、站在领地里信任/取消信任、爆炸开关、放弃子领地保留父领地、放弃父领地、放弃全部、之后放箱子且确认位置确实是箱子、不会被自动圈成领地）；消息与设置页（测试服传送冷却经 server-overrides.txt 缩到 5 秒）；专注标签与好友状态（好友专注时主菜单头像 lore 显示「在线 2 人 · 专注中 1 人」且不出现好友标签、在线玩家页好友格子名称仍是玩家名且 lore 显示「专注中 · 剩 N 分钟」但不含标签、本人带 `§c` 和超长标签时主菜单时钟显示清洗截断后的「专注中 · 一二三四五六七八九… · 还剩 N 分钟」且摘要变 2 人、好友在线玩家页看得到专注状态但看不到标签、双方取消后恢复「开始专注」和「在线 2 人 · 专注中 0 人」）；番茄奖励说明与下一级解锁（重置后 Lv4 主菜单头像 lore 显示连续 0 天、连续加成 ×1.0/再连续 3 天到 ×1.1、紧邻 Lv5「还差 6.0 小时升到」和下一级解锁跳过空档指向 Lv6 还差 13.0 小时；等级奖励页仍列出 40+ 个 `Lv.X` 条目、Lv5 无下一级解锁标记、Lv6 有标记、槽 40「连续专注 0 天」与槽 41「下一级解锁」信息物品文案正确）；Java 纯逻辑自检连续倍率/下一档边界、只有 Lv5/29/37 无奖励、下一级解锁映射、旧事件逐字兼容/新事件备注顺序/分数倍率/异常字段、旧缓存回退和明确 `null` 尊重（`javac`/`java` 跑 `FocusRewardCheck`，不新增生产接口） |
| 20-scoreboard-hud | 屏幕右侧记分板：标题、境界/等级、累计专注、金币、今日专注、连续天数、今日复活/番茄、下一境界提示；替换记分板后 TAB 队伍前缀仍在；开/关血月和世界事件实时更新；网页开番茄钟后显示倒计时、取消后恢复；专注行尾追加本人标签（无标签保持旧格式、`§c`+超长标签清洗截到 9 字+…、行数不变）；BossBar 标题「专注中 · 标签 · 还剩 mm:ss」（无标签/截断/取消消失）；完成 25 分钟番茄后今日复活/番茄数实时更新；满级（没有下一境界）时「下一境界」旧行被清掉、其他行正常；HUD 仍用紧邻 `next`，不依赖新的 `next_unlock` 字段 |
| 21-uuid-sync | 正版/离线 UUID 玩家数据双向同步（纯临时目录夹具，不连 Mojang）：离线→正版全部世界/插件/MiniWorld/JSON/YAML 数据同步及备份、源保留；同模式重启幂等不产生新备份；正版→离线反向取最新数据；多次来回切换取最新激活侧；缺映射记 pending 且同模式重启补映射后重试成功；同名多个正版 UUID 警告跳过；首次无 state + prev=online：正版侧较新保留（真实 Essentials `timestamps.logout`、旧 `lastLogoff`、共享文件 mtime 较新但逐玩家较旧）、离线较新/正版无数据/真实 timestamps 更新时补救、共享文件无法判断时保留、`--force-rescue` 强制、首次补救 pending 重试仍按时间比较、补救部分分类失败及中断后按 `rescue_names` 续完不比较时间、完整切换解析前写旧侧标记与写状态失败中止、pending 重试中断不改 `last_mode` 不触发全量覆盖、无源数据不覆盖目标；`prev=unknown` + state.last_mode=offline 按状态补同步；模拟中断后同模式重启补完；在线→离线名字大小写变体用有数据侧消歧；UTF-8 BOM 的 AuraSkills/revives.yml；revives 其他玩家块保留；`level-name` 含空格；SimpleBackpack `.overflow.yml` 同步/备份；普通 pending 重试目标侧后来更新（手写 state 比较源/目标时间、`pending_since` 场景）保留目标并提示 `--force-rescue`；正版→离线 pending 重试保护较新的离线目标并提示该方向不支持 `--force-rescue`、目标未更新时正常重试；普通 pending 复制前持久化 `pending_continue_names`，`mid-migrate` 中断后目标文件变新仍按继续名单直接续完；反向切换含 pending/rescue 跳过名单玩家、保留/合并名单（含同模式同侧启动与写标记后中断）；反向切换时新失败按另一方向单独保存、同模式离线只重试新失败并保留旧保护名单、立即切回正版时保护正版待同步侧；首次补救同时有成功 pair 和缺映射 pending 时 `before-migrate` 预写入保留 `pending_rescue=1`，补映射重试保留较新正版侧；失败→目标游玩（mtime 故意早于 `pending_since`）→反向保护→再切回正版四步回归验证 `pending_target_stamps` 基线保护并日志说明；普通 pending 预写入保留原 `pending_since`；`rescue_names` 无需同步时日志并移出名单；`deploy.sh` 读取旧模式、调用 `UuidSync`、程序失败不阻断开服、多版本 JDBC jar 按版本号选最新；可选验证 GSit SQLite（含 `-journal` 伴随备份）与 CoreProtect DuckDB 迁移（有驱动 jar 时）；第六轮新增回归：已确认继续/检查点重试目标又变化保护、before-migrate 检查点保护、补救与普通失败按名字分开不混桶、rescue_names 反向保护后切回完整切换（保留与续完）、shared-only revives 内容指纹（不再 0 哨兵）、首次补救中断续完与玩家又玩过边界、AuraSkills 同内容不清缓存、同模式复用旧目标基线；独立复核补：跨玩家共享领地指纹掩码、旧版 pending_continue_names 续完、旧版 `pending_target_stamps=-1` 同模式与完整切换、旧版 rescue_names 同模式与反向切换保护、mid-write 单文件写入检查点续完；第七轮补：共享文件被其他玩家追加/非 UUID 改动不移除 pending 且反向切换不用旧正版覆盖离线新数据、旧版分号拼接多条 `pending_write` 逐条解析并续完、旧版 `pending_target_stamps=0` 完整切换时间兜底不覆盖正版共享数据、32 位无连字符 UUID 掩码不误报；总断言 778 项 |
| 22-plugin-reliability | 插件可靠性：正常击杀 1 金币只入账一次（多等一轮 flush 不重复）；Boss 击杀（远古守卫者）按 `boss` 入账 10 金币且不重复；停掉本地网页后击杀并下线 → 记待重试日志、金币保留在队列，重启网页后自动补发且只补一次；显式开启/结束世界事件、重置复活后 `world-events.yml`/`revives.yml` 内容可读且不残留 `.tmp`；网页给在线 TestPlayer 发称号事件后收到聊天提示，2 秒内（不用等下一轮 5 秒 sync）事件已从 `/api/server/sync` 消失（立即确认），`handled-events.txt` 存在、含该事件 id、无 `.tmp`（`MWT_ATTACH=1` 时只跳过断网部分，状态文件/立即确认检查照常跑） |
| 23-main-thread-sync | 异步 HTTP 回调回主线程：`/web confirm` 无效 token、`/jh fly` 没券、`/jh title` 等级不够、`/jh admin` 成功/找不到玩家的提示都能正常收到；管理员箱子面板把玩家改到满级后，回调更新缓存并立刻刷新最大生命（36，不等下一轮同步），收尾重置回 Lv.0 后恢复 20 |
| 24-whitelist-merge | 正版白名单合并纯逻辑（不连 Mojang）：Paper 缓存返回的旧离线/坏 UUID 结果不覆盖现有条目、不新增进白名单；有效正版 UUID 替换旧离线条目并去重；`WhitelistFix.readArray` 对缺失/正常/坏 JSON/非数组返回预期结果（坏文件不会被当空数组覆盖），`writeAtomic` 写入/替换内容正确且不残留 `.tmp` |
| 25-command-gate | 命令闸门：EssentialsX 别名 `eheal`/`eworkbench` 走未解锁提示；`/ermhome home` 先弹二次确认（确认前家还在、确认后才删）；`/home` 后立刻 `/espawn`、`/ehome` 被传送冷却拦截；收费 `/heal` 连发两条只扣一次 10 金币、满血再发不扣、死亡时金币不变且 Essentials 提示「你不能医治死者」、重生后再掉血 `/heal` 生成新 `rid` 正常再扣 10 金币；`/jh admin hours 3 reward` 净加 3 小时并发升级奖励，`coins`/`fly_claim` 带第 5 参数仍按加处理，帮助文本含 `hours ... [reward]` |
| 26-fast-saddle | 快马鞍（给驯服的马装快马鞍后骑上去）：骑乘时马的速度约 ×1.6、跳跃约 ×1.4；下马后属性修饰符被清除、回到基础值；再次骑乘中拆掉快马鞍加成消失；重新装鞍再骑加成恢复、再下马又清除（`/attribute <马> minecraft:movement_speed|jump_strength get` 读总值） |
| 27-teleport-cooldown | 传送冷却（测试服 `server-overrides.txt` 缩到 5 秒）：失败的家命令不耗冷却，紧接着 `/home` 成功；连续 `/home` 被拒并提示剩余秒数；`/spawn`、`/espawn`、`/essentials:home`、`/call` 别名共享冷却不能绕过；冷却后 `/spawn` 成功；冷却中菜单点回家被拒、冷却后菜单回家成功；`/tpa` 接受后也进入共享冷却；`/tpaccept` 按实际被传送者检查（发送者冷却中时接受被拒，冷却后同一请求可接受）；管理员管理模式连续 `/spawn` 无冷却且管理 `/tp` 可移动冷却中的玩家 |
| 28-siege-militia | 常态化攻城怪 + 村民民兵 + 领地奖励缩水：Lv8 奖励为 100、降回 Lv0 后 bonus 归零且已圈好的 11×11 领地保留（GP `gpinfo`）；领地内工具僵尸不拆墙、开放场地石墙被铁镐拆开；攻城苦力怕体型 1.5–2 倍、先见玩家才蓄力、切创造后熄灭引信、墙后按最后目击点贴墙自爆且抗性保护下玩家存活；徽章配方注册、管理员给徽章、两只村民都可转化且锚定附近钟；每只民兵生成 1 个跟随的玩家外观 Mannequin（PDC `miniworld:militia_visual`，本体村民对客户端隐藏但仍负责 AI/战斗/拾取/掉落），巡逻和战斗时位置/朝向跟随，铭牌「民兵 · 战士/弓箭手」与六格装备（铁盔甲四件/钻胸甲替换/铁剑/弓/副手盾牌）同步到 Mannequin，近战伤害转交给隐身村民、无来源伤害不转交，死亡后视觉实体立即清理且不额外复制掉落（`itemcount`）；无敌人时分散巡逻、切换战士/弓箭手、发现僵尸给动作栏警报并击杀；测试服覆盖 `creeper-chance: 1.0` |
| 29-web-rid | 网页管理员名单动态同步：直接调 `/api/server/sync` 验证 `admins` 清洗（trim/小写/去重/丢弃非法项）与空数组覆盖（允许清空）；改测试服 `.deploy/src/admins.txt` 加入 `AdminWeb` → 插件同步后 `/api/me.admin=true`、`/api/admin` 可进；清空名单 → 同步后不再有管理员权限、`/api/admin` 403；最后原样还原 `admins.txt` 并等同步回原名册；直接调 `/api/server/grant` 验证带 `rid` 首次发币并返回 `{coins, rid:true}`、同 rid 重放幂等不再加币、同 rid 改 amount 或换玩家 409 且余额不变、非法 rid（空格/超长）400、不带 rid 仍正常加币（`rid:false`） |
| 30-village-core | 文化村庄核心（超时 300 秒）：主菜单入口「文化村庄」（原生 Dialog 按钮和箱子槽 43）、`/menu village`、`/jh village`；文化档案 7 种文化、诺曼详情 3 特产/4 称号/4 项目、印度显示未发现；非管理员不能放置，管理员确认后放在脚下，广场/村长/守卫/告示牌和保护生效；TestPlayer 走到村边自动发现并 +5 声望；捐料阶段 1（左键 1 件、Shift 整组、一键补齐，升级广播并画好农舍）；共享进度（Hachimew 捐一半白陶瓦，TestPlayer 一键补齐到阶段 2，两人贡献都记录）；投票（可靠 120 可投/改投，声望不够显示锁定和还差多少）；农舍阶段 3 完工按票选进入木棚集市（压过固定顺序的石砌礼拜堂）；后续 market → chapel → 奇观 castle，奇观落成后 9 折 + 库存 +2，完成后 done；修复（挖掉地标方块后 `repair` 恢复）；重置（清空建筑/进度/投票/编年史和玩家数据，重建广场、村长、守卫、告示牌）；第二村（印度莲井集，未走近不可见/面板被拒，发现后图鉴列出两村）；传送（GUI 确认后到村口，立刻再传和命令都提示冷却，管理员连传两次不受限）；删除（普通玩家不可用，管理员确认后 `remove` 清除记录/方块/实体，`removeall` 清空）；`resetWorld` 清理后 `info` 报不存在；七文化 lint；七文化外观（依次放置、推进项目 0 三阶段，方块数严格递增、地标命中、删除清空） |
| 31-village-trade-quests | 文化村庄交易与委托（超时 480 秒）：陌生档 G1 加价 1.1 倍、G2/G3 锁定写清差多少、买苹果酒扣 9 金币/库存 -1/声望 +2；熟悉档价格降回 8，售罄不扣币，`rollover 1` 补满库存并重置交易声望；完成农舍解锁 G2，可靠/挚友档价格 7/6，点 G3 时只差项目数；食物效果（苹果酒给速度 45 秒，糖渍苹果给生命恢复 8 秒和伤害吸收 60 秒）；出售（陌生拒卖，熟悉后小麦左键/Shift 卖、特产回购，Worker 余额逐笔核对）；交易声望每日合计上限 20，`rollover 1` 重置；声望上限 9999，捐赠每日上限 40 跨日恢复；3 个普通项目后 G3 只差声望，可靠解锁彩窗玻璃片，建筑特产无食用效果，奇观落成 9 折；行商（1.2 倍价、库存 4、每人每种限购 2，两个玩家买到售完，`rollover 3` 轮换印度并重置）；攻击村长/守卫（非管理员 −15 声望、30 秒冷却内不重复扣、村长和守卫不掉血，管理员不受罚）；委托 offers 确定性（陌生 2 个、可靠 3 个、重复一致、`rollover 1` 换新）；委托 deliver（面板接取、给 8 份材料、面板交付，金币/声望/经验增加且扣料）；重复接取同一模板被拒；courier（带 4 份材料到村南石标，tick 自动完成并扣料）；visit（到村东石灯自动完成）；fetch（生成失物，到西侧标记拾取即完成，得诺曼 G1 苹果酒 ×1）；失败/放弃（`expire` 超时扣 5 声望并清失物，面板放弃需确认扣 5，重复操作不重复扣）；存档包含行商/库存/玩家交易与行商限购字段且无 `.tmp`，`status` 输出、lint 无新数据错误；守卫铁傀儡查询改为 `distance=..60` 轮询等待（最多 15 秒），避免区块加载/重生成瞬间偶发查不到；不掉血等既有断言不变。 |
| 32-village-siege | 文化村庄守村战（超时 420 秒）：初始村长 1、守卫 2、无盗匪，`siege=0`、下次守村战在 day+5；手动开战广播袭击并生成 4 只带村庄/角色标记的盗匪；伤害盗匪记录参与者，清完广播守住、声望/金币 +15、`nextSiege` 重置；超时失败广播失利、当前阶段圆石进度 12 → 9，参与者无奖励、不扣声望；中止（`start 60` 后立刻 `end`，盗匪清掉、无奖惩、进度不变、无胜负广播）；自动触发（`schedule 0` 后玩家在村内，测试服 `server-overrides.txt` 把 `village.siege.warning-seconds` 覆盖为 2 秒，预警约 2 秒后自动开战并生成盗匪）；持久化（`villages.yml` 含 siege/board/elder/guards/chronicle，`village-players.yml` 有玩家与 UUID，无 `.tmp`）；纯 Java `VillageCheck`（`lintAll` 为空，7 文化 × 4 项目 × 3 阶段、特产/称号/收购/委托/守村战数据完整） |
| 33-parkour | 跑酷世界（超时 300 秒）：从仓库 `parkour/maps/*.json` 读取全部地图 id（当前 20 张，检查含新增 8 张），`/parkour list` 列出全部地图（id、名称、难度）；`/parkour info classic_steps` 和新图 `sakura_steps` 含名称/难度/简介；`/parkour coords` 输出（base/start/finish/checkpoints）与地图 JSON 相对位置核对（classic_steps 和新图 sakura_steps）；单人通关 classic_steps（传送到 `parkour` 世界起点并切冒险模式、挖脚下方块被拒且方块仍在、按顺序过检查点、终点完成记入 `/parkour pb`、更慢的第二次不覆盖 PB、`/parkour leave` 回原位置和生存模式）；练习模式 ladder_climb 不记 PB，之后单人跑才记 PB；双人竞速 two_lane_race（开房/加入、房主 `/parkour start` 约 3 秒倒计时后两人到起点、先后完成、结束广播名次且 TestPlayer 第一、两人 leave）；`/parkour top two_lane_race` 有输出；`/parkour coords no_such_map` 提示找不到地图且服务器正常。未覆盖：`speed_run_30s` 的 30 秒超时失败、原生 Dialog 菜单点击、放置方块拦截、掉虚空回检查点、多人真实延迟与断线、跑酷世界交互/飞行/末影珍珠拦截、新增 8 张图逐张试跳 |
| 34-build-wand | 建筑魔杖（商店道具 `build_wand`）：商店购买到货；右键两个斜对角落点铺面（水平面、竖直墙）、材质取先点的方块、跳过已有方块/障碍、背包不足铺到用完为止并按实际放置数扣背包、一次最多 64 块、所选矩形超过 64 拒绝、两角同一位置/非共面拒绝、背包里没有同种方块提示「背包里没有这种方块」、整个面都放不了提示「这个面没有能放的位置」、沙/基岩等非法材质提示「这个方块不能用魔杖铺」；外观为自绘贴图（资源包 `pack/**` 和 `scripts/gen_item_looks.py` 有改动，按规则跑 full 并看 `c048-build-wand` 截图） |
| 35-parkour-import | 跑酷地图链接导入（超时 420 秒）：用 Node 内置 http 在 `127.0.0.1` 随机端口起本地文件服务器（小样本由 `tests/scenarios/_parkour-fixtures.mjs` 现场生成：JSON 带楼梯状态和 TNT、Sponge v3 5×3×3 含空边/楼梯/梯子/脚手架/水/TNT/命令方块/structure_void、Sponge v2、原版结构 `.nbt` 带箱子物品/楼梯状态/刷怪笼、Litematica 两区域负尺寸且位打包跨 long 边界、坏 JSON、未知方块、121×1×1 超大、HTML 网页、旧 MCEdit `.schematic`、zip，以及修好后可重试成功的 JSON）。覆盖：links.txt 自动创建中文注释模板、非管理员用管理命令被拒；写 links.txt 自动扫描 → JSON 链接导入为 `classic_steps_2`（重名加后缀、链接名字/难度覆盖 JSON、状态楼梯正确、TNT 清掉、管理员收到通知、普通玩家收不到、`/parkour list`/`coords`/`play` 单人通关记 PB）；Sponge v3/v2、原版 `.nbt`、Litematica 变草稿（`imp_<sha256 前 8>`，草稿文件、原点、警告文本、裁边、显式状态方块的梯子不被自动朝向覆盖、脚手架 bottom 保留、水和危险方块清除、structure_void 变空气、箱子物品丢弃、负尺寸/跨 long 正确），草稿对玩家 `list/coords/play/race` 不可见；坏链接/坏文件/太大/未知方块/旧格式/网页/zip/格式错误行都在 links-state.yml 给出中文错误，文件不变 12 秒内不自动重试，`parkour linkscan` 强制重试，修好 `/bad.json` 后重试成功出现在列表，`mapretry` 不存在行报错；管理员 GUI（菜单 → 管理员 → 世界 → 跑酷地图…）列表/草稿/导入地图/链接状态与警告/失败原因、草稿子页；快捷栏右键设起点/加检查点/撤销/覆盖起点再撤销/非法位置（范围外、脚下不是空气）/设终点/保存，保存后恢复位置/模式/快捷栏物品、草稿变地图、立刻可玩、玩家通关记 PB、有人玩时拒绝删除、GUI 删除清方块/原点/文件/成绩且不影响相邻地图、内置地图不能编辑或删除；命令流程 `parkour mapedit/mapset/mapsave/mapdelete`（Litematica 草稿，未设终点时保存报错，保存后玩家通关再删除干净）；编辑中关闭管理模式自动退出并恢复、重新编辑后 `parkour mapcancel` + `jh ok` 取消导入清方块/原点/草稿、GUI 草稿子页取消导入、清理剩余导入地图并确认内置图仍在。另有审查修复覆盖：顶部自动补空气层与单层平图设起终点、Sponge 高度 200 层/畸形 varint、JSON 字段类型错、极端负尺寸 Litematica、发响应头后 body 卡住的下载超时（测试服 `-Dminiworld.parkour.downloadTimeoutMs`，默认 3000ms，可用 `MWT_PARKOUR_TIMEOUT_MS` 覆盖）、非法 Content-Length 中文错误、done/draft 手动 retry 不重复下载、删除地图/取消草稿后的失效状态与 10 秒轮询不自动重下、改 links.txt/`linkscan`/手动重试重新导入、GUI 失败链接点击重试、已有导入地图重新设置起终点保留 tags/description/time_limit、管理员先玩跑酷再编辑保存/取消/关管理模式回到玩之前位置与模式并恢复快捷栏选中槽位、控制台 linkscan/mapretry/mapdelete、`t.cleanup` 失败兜底清理。未覆盖：真实外网 30 秒超时/重定向/gzip 响应/压缩炸弹/超大文件、重启后草稿与状态恢复、跑酷世界被删重建重放、离开跑酷世界/下线/停用退出编辑、大图主线程清/放性能、外部 JSON 标记站立姿势、真客户端右键方块与原生 Dialog |
| 38-vitals | 口渴值与理智值（超时 300 秒）：无网页缓存时侧边栏显示「正在同步网页数据…」+ 纯文字口渴/理智；生存口渴衰减、创造不衰减/不累计清醒；水瓶饮用、水桶右键喝水变空桶且不放水、满口渴时水桶不被消耗并提示「不渴」、水边空手喝水及共用冷却；口渴 0 周期扣血且不扣理智、喝水后停止；实际受伤扣理智与 2 秒冷却、取消伤害/创造/领地预检（`checking`）/口渴自伤不扣；清醒超阈值掉理智、创造不累计；低理智聊天提示、反胃+缓慢、恢复后自然过期且保留玩家自己更强的同名效果、REGEN/SATIATED 回血 ×0.5 而 EATING/MAGIC 不变；血月取消睡觉提示且不重置、真实跳夜（`advance_time true`）只重置正在睡觉的玩家并加口渴/回满理智，没睡的玩家不变；死亡重生回满口渴/理智/清醒且饥饿 `foodLevel`/`saturation`/`exhaustion` 原样保留（`/kill` 真死亡重生）；死亡界面退出重进再重生的饥饿保留与回满；PDC 三键重登与服务器重启后保留。测试期临时关 `natural_health_regeneration` 并设 `advance_time true`，结束恢复。 |

| 36-militia-orders | 民兵站岗/巡逻/集结指令与号令号角（超时 300 秒）：号角配方 `miniworld:militia_horn_recipe` 已注册、绿宝石买号角扣 2 颗且不足不扣货、控制台 `give` 发号角；主菜单（箱子回退页）「民兵号令」「传闻奇遇」入口、「民兵号令」页 3 名民兵列表与菜单购买号角；右键 Mannequin 打开 `民兵指令` 页（`target=mannequin`）与菜单切换驻守/恢复常态守卫、非主人点民兵被拒（`只有他主人才可以指挥`）且不开窗不改模式；驻守到脚下（驻守点精确为脚下中心坐标）、潜行右键快捷驻守且不弹界面/再潜行取消回 GUARD；弓手丢弓后驻守岗位 32 秒级窗口内射杀 10 格远僵尸且全程偏离岗位 ≤4.5 格、近战驻守对 20 格外怪不索敌（`target=-`）对岗位旁 4 格怪击杀；两点巡逻 PATROL 16 秒采样沿线移动跨度 ≥7 格且不离路线，切 `guard` 回 GUARD；`uitest militia blowitem` 真实右键事件吹号取消原版行为、第一次集结 3 人全进 RALLY 且 `prev` 分别为 STAND/PATROL/GUARD、铭牌带集结后缀、向主人靠拢，冷却后再吹一次全员按 `prevMode` 归位（`post`/`patB` 精确保留、GUARD 铭牌恢复原名无后缀）；单兵菜单跟随我/结束集结按钮回调与实体 BukkitValues PDC 持久化。；另外覆盖玩家命令 `/jh militia order stand_here|patrol`（修复前静默失败）、未知模式明确提示、管理员 `follow` 被拒且模式不变；号角副手触发不双吹、右键箱子不拦截、右键泥土仍触发归位。 |
| 37-rumor-expedition | 传闻纸条与主世界小营地奇遇（超时 300 秒）：`jh rumor spawnat` 在自然地皮生成三类营地（商队驿站/猎户歇脚点/古哨站残迹）并核对结构标志方块、无刷怪笼；`loot` 与真实箱子 NBT 核对附魔书/绿宝石/钻石/「行商手札」故事残页/「商队铜铃」齐全；三条购买通道（`/jh rumor buy`、`menu rumor` 箱子页含阅读纸条按钮、行商箱子页固定 slot 48 且原特产页正常）各扣 2 颗绿宝石；包里已集齐全部未搜刮营地线索时拒绝购买不扣绿宝石，每天限 4 张第 5 次拒绝不扣币，绿宝石不足不扣不发；纸条实时按站位算八方位、50 格距离区间与朝向差转向（在西侧/北侧安全落点读服务端真实 `Pos` 坐标并按同一公式核算期望方向/区间/转向，验证随位置实时重算），聊天不含精确坐标对；打开主奖励箱触发 `InventoryOpenEvent` 置 `looted=1`、同一张纸条再读提示「已经被人翻过」、`plugins/MiniWorld/rumors.yml` 含 `looted: true` 且无 `.tmp` 残留；非管理员 `spawn` 被拒且营地数不变，水面测试池拒绝生成且水方块不变（同坐标抽干铺草后对照可生成，证明拒绝原因确为水面），玩家草地领地内拒绝生成（测试前显式关闭行商等残留窗口）且草地/无箱子保持原样；周期批刷 `uitest rumor tick` 能生成新营地且 `fresh` 不超过测试上限 12（到上限后再 tick 不超额）。；另外覆盖绿宝石不足时拒绝且不生成营地；新纸条 PDC 无 `x;z`（`uitest rumor notepdc` 与背包 NBT）；纸条右键箱子不拦截、右键泥土阅读；偏移/部分压线领地拒绝（含放弃领地后对照可生成）；占地已有玩家箱子（非地形采样点）拒绝且箱子保持空未被搜刮；打开木桶不标 `looted`、主箱才标；`uitest rumor age/tick` 验证超期未搜刮营地被清、旧纸条提示已过时且不消耗；主箱被拆后 `uitest rumor prune` 清理记录；测试辅助 `spread` 在目标为海面/未加载区块时围绕目标偏移并临时 forceload 3×3 区块寻找安全落点。 |
| 39-tinkers | 匠造台（超时 300 秒）：主菜单「匠造台」、`/zao` 和中文别名 `/匠造` 打开主页（做部件/组装工具/材料图鉴/灰色玻璃板补底）；材料图鉴 7 种材料数值、倍率和特性（铁锭图标、金倍率 0.5/1.45/1.0、下界合金防火、木头任意木板）；做部件 6 行 × 7 列、材料不够时提示「材料不够：需要 X ×N（还差 M）」且不扣；给木板/圆石/铁锭等材料后做部件扣对材料（木板按 tag、圆石/深板岩圆石/黑石集合）并得到带 PDC、lore、幻翼膜底座的部件；组装铁镐（选工具→选头→选柄→选绑定结→确认页预览；没部件的格子点了不前进；取消/重新选/返回；确认后扣三件部件、得铁镐，lore「耐久 252 · 挖掘速度 5.0」「攻击伤害 4.1 · 攻击速度 1.2」，`uitest tinkers hand` 读组件与 formula 一致）；金剑（`GOLDEN_SWORD`，耐久倍率 0.5、攻击 5.5、攻速 1.6、`dig=0`）；剑刃用完选头页点不动；木镐头/木手柄/下界合金绑定结制作（扣完木板和下界合金锭、绑定结特性防火）；`uitest tinkers givetool` 发铁斧（`IRON_AXE`，攻击 6.875、攻速 0.9、挖掘 5.0、耐久 252、加固 1）、铜锹（`COPPER_SHOVEL`，攻击 3.9375、攻速 1.0、挖掘 5.0、耐久 500）、防火木镐（`WOODEN_PICKAXE`，木镐头 + 木手柄 + 下界合金绑定结，耐久 552、攻击 3.75、攻速 1.2、挖掘 3.75、`fireproof=true`，服务端 `uitest inv` 核对 lore/底座、`uitest tinkers hand` 核对组件） |
| 40-stardew | 村公所（超时 300 秒）：`/cun`、中文别名 `/村公所`、主菜单「村公所」打开主页（收集包/出货箱/每日求助/好感/返回，灰色玻璃板补底）；收集包列表 5 包与 0/5、农夫包 4 项需求、缺材料提示不扣、逐项提交扣对数量并刷新进度、完成后提示 20 金币+好感 +1、`uitest stardew info` 核对 hearts=1/bundles=1/bundleIds=farmer/done 四项、worker 金币到 20、重开列表 1/5、已完成包再点提示已完成；出货箱 20 项价目表中文名与收购价、32 小麦左键两次卖完（soldToday=2）、材料不够提示、南瓜派 4 次卖到 10/10 后第 5 次被上限拦住且剩 2 个没扣、worker 金币共 30；每日求助 `uitest stardew help` 读当天物品/数量/金币、设 9 心、缺材料提示、给材料提交后提示奖励+好感满 10 回礼（50 金币+金苹果）、worker 金币共 30+50+当日奖励、`info` 核对 helpDone/hearts=10/heart10/soldToday=10、再点提示已帮过；重置后 Shift 点击一次卖完并受额度上限限制（48 小麦与 160 小麦卖 7 份留 48 个） |

## 4. 写新剧本

在 `tests/scenarios/` 加 `NN-名字.mjs`（两位数字开头才会被当成剧本；`_lib.mjs` 是共用小步骤）：

```js
import { resetPlayer, setLevel, adminOn, adminOff, tp, arena } from "./_lib.mjs";

export default {
  title: "一句话说测什么",
  timeout: 180000,          // 可选，默认 180 秒
  // modes: ["full"],       // 可选，只在 full 跑
  // allowErrors: true,     // 可选，本剧本允许服务器日志有报错（一般别用）
  async run(t) {
    const p = await t.bot("TestPlayer");           // 机器人进服（剧本结束自动下线）；Hachimew 是管理员，Stranger 不在白名单
    await resetPlayer(t, "TestPlayer");            // 清背包、回生存、回出生点
    await setLevel(t, p, 8);                       // 像网页管理员一样改等级，等插件同步

    t.step("做什么（会出现在报告里）");
    const m = p.cmd("jh wb");                      // 机器人打命令（不带 /）
    await p.waitMsg(/打开了工作台|Lv\.8 解锁/, 5000, m);
    p.cmd("menu"); await p.waitWindow(/^菜单$/); await p.click(/^商店$/);   // 箱子界面
    await t.server.cmd("minecraft:give TestPlayer diamond 1");             // 控制台命令（写错会直接报「测试代码的问题」）
    t.check(p.has(/diamond/), "背包里有钻石");      // 断言；t.eq(实际, 期望, 说明)
    t.note("观察到的、值得记一笔的事");
    // t.worker.admin("coins", "TestPlayer", 500, "set") 改网页数据；t.worker.player("TestPlayer") 读网页数据
  },
};
```

要点：

- **控制台命令用 26.x 写法**，带 `minecraft:` 前缀，免得被 Essentials 同名命令截走：gamerule 用蛇形新名（`advance_time`、`advance_weather`、`spawn_mobs`、`mob_griefing`、`send_command_feedback`），不是旧的 `doDaylightCycle` 等；效果时长用 `infinite`；在别的维度执行用 `execute in minecraft:world_twilight run …`。`t.server.cmd()` 会检查「未知命令/参数错误」并直接报错。
- 等消息时先 `const m = p.mark()` 再操作，`waitMsg(re, 超时, m)` 只看之后的消息，避免匹配到旧消息。
- 剧本之间共用一个测试服：**全局世界状态不用管**（每个剧本开始前有 `resetWorld()`：时间天气、gamerule、怪和掉落物、forceload、暮色解锁记录）；**玩家自己的状态**（背包、模式、位置）要开头 `resetPlayer`；**内存里的状态**（管理模式、正在进行的月相）仍要自己在结尾关掉。
- 要真客户端看画面的，加到剧本 12 或新写一个 `modes: ["full"]` 的剧本，用 `t.startClient(名字)`、`t.client.chat()`、`t.client.key()`、`t.client.shot(file, 规则)`，截图路径用 `t.screen(名字, 应该看到什么)` 取（会登记进报告和 index.html）。
- 日志里新出现的报错默认算失败。确认无害才加进 `tests/log-ignore.txt`，**必须写原因**。
- 只对测试服生效的配置改动写进 `tests/server-overrides.txt`（格式同 `patches.txt`，整行原文匹配），每条写清原因；例如 32 号把 `village.siege.warning-seconds` 从 10 秒缩到 2 秒，38 号把 `vitals.thirst.decay-interval-seconds`、`vitals.thirst.empty-damage-interval-seconds`、`vitals.sanity.awake-decay-interval-seconds` 分别缩到 5/2/2 秒（覆盖行注释按 SnakeYAML 保存后的单空格格式写）。改仓库 `config.yml` 里被覆盖行的默认值或注释文字时要同步改覆盖行，否则报告的环境警告会报「找不到整行」（见 docs/06 #117）。

## 5. 读报告与截图

1. 先看 `report.md` 开头的结论和「结果一览」。
2. 失败的剧本有：失败原因（第一行就是关键）、这段时间服务器日志里的报错、做到哪一步、失败前最后 25 行服务器日志。更细的过程（机器人收到的每条消息、点了哪格）在 `logs/scenarios/<剧本>.log`。
3. 「环境警告」里如果有「测试配置改动没生效」「有插件没装上」，先处理它，后面的失败可能都是它引起的。
4. full 模式要**逐张看截图**：打开 `index.html`，对照每张图下的「应该看到」。重点看：
   - 首领：是暮色森林风格的模型，不是放大的蠹虫/骷髅/劫掠兽；没有紫黑方块；血条名字对。
   - 背包：每格是各自的道具图标，没有紫黑方块，不是一排排同样的纸。
   - 菜单：中文正常、按钮不重叠、不被截断、图标显示。
5. GitHub Actions：每次运行的摘要页有中文要点；Artifacts 里 `test-report-quick` / `test-report-full` 是完整报告，`screenshots` 是截图和 index.html（下载解压后用浏览器打开 index.html）。

## 6. 排查技巧

- **serve 模式**：一个终端 `sh scripts/test/run.sh serve`（搭好环境就停着），另一个终端 `MWT_ATTACH=1 sh scripts/test/run.sh quick 07` 反复跑某个剧本，省掉每次 1~2 分钟的编译和开服。控制台命令：`echo "命令" >> /tmp/mws-test/console.txt`；日志在 `test-report-serve/logs/server.log`。注意 attach 时环境不是全新的（比如 04 的「未解锁被挡」会跳过）。
- 真客户端排查：`MWT_ATTACH=1 sh scripts/test/run.sh full 12`；或者自己开 `Xvfb :95`，`DISPLAY=:95 xdotool …` 按键、`DISPLAY=:95 import -window root x.png` 截图。控制台 `tp <玩家> x y z facing x y z` 的俯仰以脚底为起点，贴近拍生物会仰头把主体压到画面底部；要算显式 `yaw/pitch`（从眼高 1.62 指向胸口）。
- 想保留测试服目录看文件：`MWT_KEEP=1`。
- 底包坏了（比如上次建底包时被打断）：删掉缓存里的 `base-*` 目录，下次自动重建。

## 7. GitHub Actions（`.github/workflows/test.yml`）

> 提效脚本（分片 `MWT_SHARD`、只重跑失败剧本 `scripts/test/run-with-retry.sh`）已经可用，但 workflow 尚未接线（当前 GitHub 登录缺少 `workflow` 权限）；改 workflow 时见 PR 描述里的 `test.yml` 参考方案。

工作流分两个 job：先跑「决定测试模式」（`plan`，几秒钟，用 `git diff` 看这次改了哪些文件），再跑 `quick` 或 `full（含真客户端截图）`。

| 触发 | 跑什么 |
|---|---|
| push 到 main | 改到下表「外观相关路径」任何一个 → **full**；否则 quick。只改 `docs/**` 或 `*.md` 的推送不跑。比较范围是这次推送的 `before...after`（新分支/强推找不到旧提交时只看最后一个提交） |
| PR（每次提交） | 和上面一样，比较范围是 `base...head`（整个 PR 的改动，所以 PR 里只要有一个提交碰过外观文件，后面每次都跑 full） |
| 每天北京时间 05:30（「更新插件版本」04:00 之后） | full |
| 手动（Actions → 自动测试 → Run workflow） | 自己选 full / quick，可只跑某些剧本 |

**外观相关路径**（改到就跑 full；列表写在 `test.yml` 的 `FULL_PATHS`，两边要一起改）。只列真客户端截图（剧本 12）**看得到**的东西：

| 路径 | 是什么 |
|---|---|
| `server/plugins/BetterModel/**` | 首领模型（`tw_*.bbmodel`）和 BetterModel 配置 |
| `custom/jianghu/src/main/resources/pack/**` | 资源包素材：道具外观、贴图、`files.txt`、`credits.txt` |
| `custom/jianghu/.../DialogMenus.java` | 原生 Dialog 主菜单、子页和确认框（12 号截图会直接拍主菜单和各子页，改这里会跑 full；文化村庄主菜单按钮也在 `openMain` 里） |
| `custom/jianghu/.../LookPack.java` | 资源包合成与下发（合进 BetterModel 包和道具外观） |
| `custom/jianghu/.../TwilightModels.java` | 首领绑 BetterModel 模型 |
| `custom/jianghu/.../MoonItems.java` | 道具表（每件道具的外观 id；背包截图按它列道具） |
| `scripts/gen_item_looks.py`、`scripts/gen_tw_models.py` | 生成道具外观 / 首领模型的脚本 |
| `tests/scenarios/12-client-screens.mjs`、`tests/harness/client.mjs` | 截图剧本和真客户端启动器本身 |
| `.github/workflows/test.yml` | 本工作流（改了要确认 full 那条路也还能走通） |

> 注：2026-12-21 的 `f423e7e3` 已把 `FULL_PATHS` 按上表更新：去掉已删除的 MCGUI/字体/WebGui 路径，加入 `DialogMenus.java`（原生 Dialog 主菜单首屏就是 12 号截图对象，所以改它必须跑 full），并用 `set -f` 关闭 shell 通配符展开，避免 `**` 被提前展开。文化村庄的 `VillageDialogs`/`VillageGui`/`VillageManager` 等没有加入 `FULL_PATHS`：12 号没有新增村庄页面截图，村庄页面靠箱子界面剧本 30/31/32 和纯 Java `lintAll` 覆盖；如果以后给 12 号加村庄 Dialog 截图，再把对应路径加进 `FULL_PATHS`。`update.yml` 的自动提交推送重试、镜像备份校验、未配 `CF_API_TOKEN` 时打警告见 docs/01 第 4 节。

**不算**外观（只跑 quick）：箱子菜单 `MenuGui.java`、对话框 `ShopDialogs.java`、暂停菜单数据包 `server/world/datapacks/zhuanzhu-menu/**`（截图剧本拍不到，机器人剧本 03/06 等已覆盖箱子菜单逻辑）、网页 `web/**`（11 号剧本在 quick 里就有网页截图）、文化村庄 `Village*.java`（箱子界面和群系/建筑逻辑由 30/31/32 号剧本覆盖，原生 Dialog 村庄页面未截图）、其他玩法 Java、配置。插件升级（`plugins.lock`）由机器人提交，不触发本工作流，靠每天的 full 兜底。

- **失败就是红**：full 的任何剧本失败（含截图像素检查不过）→ job 失败 → PR 检查显示红叉、main 上那次提交显示红叉。截图「长得对不对」像素规则判断不了，仍要人/Agent 看图。
- 机器：`ubuntu-latest`（x86_64，4 核 16 GB）。full 额外 `apt-get install xvfb xdotool imagemagick mesa…`。
- 缓存：底包、测试插件、客户端文件按 `plugins.lock`、`server.conf`、`properties.txt`、`tests/test-plugins.txt`、`tests/harness/server.mjs`（含底包格式版本号 `BASE_VERSION`）缓存；Gradle 和 npm 由各自的 setup 动作缓存。
- 失败重试：第一次非 0 退出时等 60 秒原样重跑一次（下载抖动、外网超时常见），再失败才算失败；job 超时 90 分钟。
- 并发：同一分支的新推送 / PR 新提交会取消还在跑的旧一轮（不管旧的是 quick 还是 full）；定时和手动各自一组，互不取消。被取消的运行显示灰色「cancelled」，不算失败。
- 只读权限（`contents: read`），不部署任何东西，不需要任何密钥。
- 摘要页最上面有「测试模式：full/quick」和原因，触发 full 时列出是哪些文件。

### 失败只重跑一次

`sh scripts/test/run-with-retry.sh quick`（或 `full`）第一次跑完整流程；如果非 0 退出，会把首轮报告原样备份到 `test-report-attempt1/`，等待 `MWT_RETRY_DELAY` 秒后读取 `results.json`：
- 有具体剧本失败 → 只带这些剧本 id 重跑（跳开已通过的剧本，但仍会重新编译/开服）；
- 只失败在 `00-startup`（开服日志检查）→ 有手动筛选参数就按原参数重跑，否则只跑第一个剧本做冒烟；
- 没有 `results.json`、编译失败或测试环境没搭起来 → 按原参数重跑一次。

重试结果写回 `test-report/`，退出码以第二次为准（第二次还失败仍然返回非 0）。

### 并行分片

`MWT_SHARD=1/3`、`2/3`、`3/3` 可以让三个任务各起一套独立测试服并行跑 quick（或 full）；分片按剧本文件名排序后取模，合起来正好是不重复的全集。分片内没有匹配剧本时以 0 退出（避免 CI 空分片误报失败）。注意分片只拆分剧本；`00-startup` 和编译仍会在每个分片各做一次。

## 8. 已知局限

- 机器人用 26.1 协议经 ViaVersion 转换，个别 26.2/26.3 新内容（新方块、新物品组件）机器人看到的可能是转换后的样子；物品自定义名字/说明能读到。
- 原生 Dialog 主菜单和「我的家」「我的领地」「在线玩家」「今日复活」「新手指南」子页的画面靠真客户端截图（12 号剧本，子页用测试服 `/uitest dialog` 打开）看；Dialog 里的按钮点击逻辑 quick 没有自动化（机器人走箱子菜单兜底，和 Dialog 共用同一套 JiangHu 家/领地/玩家数据与操作），真客户端里的物理点击和确认框未测。今日复活页的「已用完锁定」状态在线时打不开（锁定玩家登录会被拒或被踢），quick 只在「次数用完但未锁定」时检查页面文案。
- 真客户端是软件渲染：慢（每张图要等几秒）、画质设置低（视距 4），光影/高画质下的问题测不出来；也没有测 Windows/macOS 客户端的字体和排版差异（以前出过「Windows 上长名字挤出界面」）。
- 首领在截图时是定住的（NoAI），攻击动画、技能特效没测；模型是否「像」只能看图判断。
- 多人真实交互（两个真人同时开菜单、网络卡顿）、国内网络下下载资源包的速度、面板环境（root、dash、国内镜像）测不了。
- 正版验证（`online-mode=true`）本地测不了真实登录：机器人/真客户端都是离线账号，测试服强制离线；真实正版登录、正版模式控制台 `whitelist add` 都要上线后用正版账号试。`WhitelistFix` 正版同步（`mergeOnline` 纯数据合并 + 临时正版模式测试服连 Mojang 手工跑 `complete(false)`）开发时手工验证过；2026-12-21 热修后 24 号剧本自动覆盖 `mergeOnline` 拒绝离线/坏 UUID 以及 `readArray`/`writeAtomic` 的坏文件保护与无 `.tmp` 残留，另用 `usercache.json` 残留旧离线 UUID 的临时正版模式测试服连 Mojang 手工验证过会改走直查并写回正版 UUID（`Hachimew` → `9d1f7ad5-8faf-447c-8de0-7e67a2015ef7`）。
- UUID 数据同步（21 号剧本）用夹具模拟文件，不连 Mojang：`--no-mojang` 测缺映射 pending；真实 Mojang 查询（当前连接 3 秒/请求 4 秒超时、每次最多 3 个、总请求上限 12、`.deploy/uuid-sync-mojang-cache` 的成功/404/暂时失败缓存与过期）、真实服务器上切换 `online-mode` 后的正版登录未实测。GSit/CoreProtect 迁移只在测试服 `libraries/` 里存在对应 JDBC 驱动 jar 时运行（缓存底包通常有）；缺驱动会打日志跳过。
- 屏幕右侧记分板 HUD（20 号剧本）由机器人读取侧边栏数据验证文字和实时刷新；真客户端里的实际排版、字体宽度和位置没有截图验证（外观相关路径没有 HUD，不触发 full）。新增口渴/理智两行及 `jianghu:hud` 字体图标同样只由机器人核对侧边栏字符（38 号无包纯文字、10 号有包图标），未进入 12 号真客户端截图。
- 连续 3/7/30 天金币加成、断签和跨日没有真实 E2E：测试版没有日期覆盖接口（不新增测试专用生产接口/日期后门），11 号只覆盖首日首番茄双倍、当前 ×1.0、下一档提示和纯函数（`streakMult`/`nextStreakTier`/`effectiveStreak` 的今天/昨天/前天/明天边界），18 号 Java 自检覆盖倍率/空档/旧缓存回退；真实 0 点前后跨午夜提前结算、连续第 3/7/30 天的加成提示未在测试服实际跑出。原生 Dialog 主菜单新增的连续加成/下一级解锁行只编译并通过 12 号 full 截图说明检查；quick 只覆盖箱子回退菜单（18 号）和网页记录页（11 号截图 `web-15-history`，本次未逐张看图），视觉排版/手机宽度未人工确认。
- 传送冷却（27 号剧本）在测试服把冷却缩到 5 秒，覆盖 `/home`、失败不耗冷却、`/spawn`/别名共享、菜单回家、`/tpa`+`/tpaccept` 和管理员绕过；未测：`/trapped` 的 GriefPrevention 延迟 10 秒救援传送、`/back`、`/warp`、`/tpahere`、月相道具传送（传送箭/返死点罗盘/归家罗盘/队友信标）在共享冷却中的实际拒绝、`tpauto` 自动接受请求、Essentials `teleport-delay > 0`（仓库配置保持 0；若调大要同步加长插件 3 秒 pending 凭证）、下线重登保留冷却/切世界保留/服务器重启清零的真实流程（后两项按内存实现，未写自动化）。
- 月相道具只测了代表性的几件的效果；全部 62 件只看了图标。快马鞍（26 号剧本）测了骑乘加成、下马清理、骑乘中拆鞍和重新装鞍再骑再下马；马死亡/区块卸载、插件停用/重载时的清理未自动化。
- 建筑魔杖（34 号剧本）用测试机器人覆盖商店购买、两角选面（水平面、竖直墙、同轴直线按固定顺序）、材质取第一角、跳过已有方块/障碍、背包不足铺到用完为止、64 块上限与所选矩形超限拒绝、两角同一位置/非共面拒绝、无同种方块和整个面放不了提示、沙/基岩非法材质提示；新贴图由 12 号剧本 `c048-build-wand` 真客户端截图检查，10 号剧本检查资源包内含 `build_wand` 贴图和模型。未测：创造模式（不消耗背包）、真实领地/权限插件拒绝某些格子、待选 30 秒过期、0.5 秒冷却、从方块底面（DOWN 面）选点等方向边界、跨世界提示、右键空气不处理。
- 异步线程安全与配置快照的并发竞态无法从机器人剧本完整观测：HTTP 回调在哪个线程执行、空/坏 `/api/config` 是否沿用旧快照、无变化同步是否真的跳过全量刷新，这些靠代码审查保证；23 号剧本覆盖可观察的回调提示和管理面板改缓存后的实时刷新，脚本日志检查覆盖回调里没有抛异常。
- `spirit.enabled: false` 时不召唤精灵、清掉已召唤的伙伴和被动：测试服所有剧本共用一个已启动的服务器，改 `config.yml` 需要重启，quick 没有自动化；代码在 `tick`/进服/重生/切世界都会检查开关，改配置后建议人工确认一次。
- 部署脚本加固（01 号剧本）只在本地 `sh`（dash）+ mawk 下用临时目录轻量跑过 `deploy.sh`：面板实际的 awk 实现（mawk/gawk/busybox）、curl `--max-time`/`--retry-max-time 360`/`--speed-limit 20480 --speed-time 25` 慢流断开在面板网络下的表现、只有 wget 时的慢流（`-T` 不是总超时）未实测；`deploy.sh` 改动随开服自动拉取，本次未改 `start.sh`（不需要重新粘贴启动脚本）。
- 网页商店图标：11 号剧本检查盾牌、附魔金苹果、不死图腾和若干常用商品的 `/icons/<id>.png`（200 `image/png`）以及装备/食物农牧分类里对应卡片图片加载，没有逐个验证全部 1299 个图标；床、16 色旗帜、4 个头颅和饰纹罐共 38 件商品仍缺图标（见 docs/06 第 89 条）。线上 Worker 部署和浏览器缓存刷新未在本地测试。
- 抓宠球结契消耗：抓宠球最大堆叠为 1，堆叠 >1 时「扣 1 并清空剩余球生物数据」的兼容分支只有靠 `/data` 等非常规方式才造得出，未自动化；15 号剧本覆盖箱子界面点击成功、`/spirit bind` 命令失败和普通动物/空球失败路径，`/spirit bind` 命令成功路径只在 full 的 12 号截图剧本里调用。结契只认主手（沿用原逻辑），副手拿抓宠球不能结契，副手场景未测。
- 月相道具冷却存玩家 PDC（09 号剧本断言 `jh_cd_ore_finder` 写入的值）：重启后冷却仍在、重登/切世界保留没有自动化（quick 每个剧本不重启服务器）。手工验证：让 TestPlayer 用一次洞穴探测器 → `data get entity TestPlayer BukkitValues."jianghu:jh_cd_ore_finder"` 有值 → 重启服务器 → 再查仍有值且 30 秒内用会提示冷却中。
- 事件立即确认与 `handled-events.txt`（22 号剧本断言收到聊天提示后 2 秒内 sync 不再下发、文件含事件 id 且无 `.tmp`）：`kill -9` 后重启不重复发货、关服 `flushAcksSync` 超时补确认没有自动化。手工步骤：① 停掉本地网页（或断开网页连接）；② 让 TestPlayer 在线，用管理员在网页给 TA 设置新称号（或买一件东西，确认游戏里到货/聊天提示）；③ 确认 `plugins/MiniWorld/handled-events.txt` 已包含该事件 id 后立刻 `kill -9` 服务器进程（不等插件关服）；④ 重新启动网页和服务器，观察该事件被重新同步时只补确认、不重复执行（不会第二次到货/弹称号）；若要专门验证确认失败路径，可在第 ① 步停网页后重启服务器，再恢复网页。风险：如果恰好在物品已发出但 `handled-events.txt` 还没写完的瞬间 `kill -9`，重启后事件会再执行一次（发货与落盘不是同一事务，窗口很小）。
- 损坏的 `spirits.yml` 不覆盖：手工步骤：停服备份 `plugins/MiniWorld/spirits.yml`，把 `spirits.yml` 写成坏 YAML（例如 `players: [坏`），开服看日志应有 severe「读取 spirits.yml 失败…不会覆盖原文件」，目录里出现 `spirits.yml.bad`，且原 `spirits.yml` 内容不变；此时打开精灵界面/尝试结契应提示数据文件损坏且不写盘；把备份文件放回后重启恢复。读失败/写失败的 `.tmp` 清理分支靠代码检查，没有注入磁盘错误的自动化。
- 损坏的 `whitelist.json` 不覆盖：离线模式手工步骤：停服把 `whitelist.json` 写成坏 JSON，开服（或控制台 `whitelist add` 触发）后应看到「格式不对…这轮先不改它」警告、文件字节不变；修复为合法 JSON 后下一次检查自动恢复。正版模式的 `checkOnline`/`applyOnline` 需要正版测试服连 Mojang：把 `whitelist.json` 写坏等每分钟检查，应告警且不覆盖；修复后按 `whitelist.txt`/`admins.txt` 补正版 UUID（正常路径 2026-12-20 已手工验证过，本次只改坏文件保护与原子写）。`writeAtomic` 的写入/替换/无 `.tmp` 已由 24 号剧本的临时目录 Java 检查覆盖，「不支持原子移动退回普通替换」分支靠代码检查。
- 商店配置校验与坏 `give` 事件：`loadConfig` 的 `shopProblem` 在测试服正常配置下只当回归（06/11 号剧本购买正常）；临时把服务器上 `plugins/MiniWorld/shop.json` 改坏（加未知物品/错误附魔书/错误飞行券 id）后重启或等 30 分钟重载，应告警具体第 N 件/key/id 并继续用旧快照，恢复后正常。`handleEvent` 里永久性坏物品的 `give` 事件（日志带事件 id、item、amount；提示玩家联系管理员；不到货、不再重试；不播到货音效）需要直接造一条坏事件（如在测试服 SQLite 里插一行），quick 里商店/Worker 端校验不会产生这种事件，未自动化；背包满保留重试路径在 13 号等剧本有间接覆盖（`canFit`/补发），坏升级奖励只跳过该件同理靠手工造 `levelup` 事件验证。
- 每日复活的并发保护（`ReviveManager.findUuid` 加锁、跨日重置在异步登录线程经 `runMain` 回主线程写盘、`joinNotice` 放进同一把锁）：19 号剧本覆盖跨日/番茄/锁定的同步流程；异步登录线程与主线程同时触发的真实竞态无法从机器人剧本稳定复现，靠代码审查和 `findUuid` 同步保证。`runMain` 调度失败时金币队列释放 `inFlight`/`earningNow` 的分支也只在插件停用/调度器不可用时发生，未自动化。

- 文化村庄（30/31/32 号剧本）在 quick 里用测试机器人走箱子界面，覆盖放置、七文化外观与地标、保护、发现、捐赠/投票/奇观、修复/重置/删除、传送、商店/出售/行商、食物效果、声望上限、攻击惩罚、委托、编年史、守村战和持久化文件，32 号另用纯 Java `VillageCheck` 跑 `lintAll`。未测：原生 Dialog 的村庄页面（首页/文化档案/文化详情/村庄列表/村庄页/编年史/行商/说明）在真客户端的显示与点击（机器人经 ViaVersion 走箱子界面，12 号没有村庄截图）；区块卸载/重启恢复（进行中守村战锚点区块卸载再加载、孤儿盗匪懒清理、重启后 `recover()`、损坏的 `villages.yml`/`village-players.yml` 保留原文件 + `.bad` + 停写，quick 不卸载区块也不重启）；多名玩家同时参加同一场守村战、参与者离线后发金币、真实断网/超时/旧 Worker 下出售和委托待发金币的重试与提示；真客户端里 7 文化建筑外观、粒子、村长/守卫/盗匪观感；面板内存和国内网络下 `/api/server/charge`/`/api/server/grant` 的超时重试。
- 跑酷世界（33 号剧本）：覆盖列表/详情、单人通关与 PB（更慢成绩不覆盖）、练习不记 PB、双人竞速开房/倒计时/名次广播、离开回原位置、冒险模式挖方块被拒。未测：20 张图（含新增 8 张）在真客户端逐张试跳（史莱姆弹跳、冰面助跑、单格落点、矮通道等手感只有地图校验器的保守近似，见 docs/parkour-maps.md）、原生 Dialog 跑酷列表/单图页在真客户端的显示与点击（机器人经 ViaVersion 走聊天栏可点菜单）、放置方块拦截、跑酷世界交互/飞行/末影珍珠和紫颂果拦截（浮空护腿二段跳）、限时超时失败（`speed_run_30s`/`two_lane_race`/新增的限时图）、掉虚空回上一检查点、外部传送无会话掉虚空回大厅、竞速等待 5 分钟自动解散、房主离开顺延、掉线/离开世界处理、服务器重启后大厅回收和删世界/删摆放记录重摆、`parkour.yml` 跨重启持久化（quick 不重启服务器）。
- 跑酷链接导入（35 号）：本地 HTTP 服务器只测正常 200/404 和小文件；真实外网的超时、重定向、`Content-Encoding: gzip`、8 MiB 下载上限、32 MiB 解压炸弹上限、重启后草稿/进度/原点恢复、`parkour/` 世界被删后重放、离开世界/下线/插件停用退出编辑、真客户端右键脚下（`RIGHT_CLICK_BLOCK`）和原生 Dialog 确认框都未实测（详见 docs/06 末尾清单）。
- 曾经在 CI 偶发失败并已加固的剧本（看到红叉先看是不是同一处，再决定重跑还是修时序）：04 号（慢环境脚本往返超过 10 tick、旧钻石掉落物被误认，`9e0a806`/`b91351e9`/`e60dbdba`）、18 号（打开菜单页偶发窗口切换丢失，`b91351e9`）、28 号（僵尸绕过 5 格宽测试墙、GP 在线时长累计格数影响断言，`dc0714aa`/`b91351e9`）、21 号（夹具文件 mtime 竞争，`4dc89c95`）。文化村庄 30/31/32 号超时分别是 300/480/420 秒（要放 7 文化、反复等 tick/同步和 2 秒预警），不要随意缩短；测试服覆盖行对不上时先看报告开头的环境警告（`tests/server-overrides.txt` 整行匹配），修好再重跑。
- 口渴/理智（38 号剧本）覆盖口渴/理智衰减、喝水三种方式与共用冷却、口渴 0 扣血、受伤扣理智与冷却/豁免、清醒掉理智、低理智反胃+缓慢与自然回血倍率、血月取消睡觉不重置、真实跳夜只重置睡着玩家、死亡重生回满口渴/理智并保留饥饿三值（含死亡界面退出重进再重生）、PDC 重登与服务器重启保留；10 号覆盖 HUD 字体 json/PNG、credits/files 清单、有包图标字符与无包纯文字回退；full 真客户端截图已确认资源包图标字体正常渲染（`chars` 写成嵌套数组会让客户端显示方框，已改用字符串数组并加断言，见 docs/06 #151）。未测：真客户端拒绝资源包时的纯文字回退显示、真客户端睡觉界面观感、跑酷世界内死亡保留饥饿的单独断言（代码按死亡时 20 照常恢复）、24 小时饥饿快照过期清理真实等待。测试睡觉必须临时 `minecraft:gamerule advance_time true`（`resetWorld` 默认设 false，为 false 时服务端不发跳夜事件），测口渴扣血时临时关 `natural_health_regeneration` 防饱和回血干扰，结束都会恢复。

- 民兵指令与号令号角（36 号剧本）和传闻奇遇（37 号剧本）在 quick 里用 26.1 机器人经 ViaVersion 走箱子回退界面（`MenuGui`）与控制台/`uitest` 探针验证。未测：原生 Dialog 的「传闻奇遇」「民兵号令」「民兵指令」三个新页面及行商 Dialog 固定按钮在真人 1.21.6+/26.3 原生客户端上的显示、排版与点击（`DialogMenus` 改了会触发 CI full 跑 12 号主菜单截图，但 12 号不截这三个子页）；吹号角真人客户端长按/松开体验与音效主观听感（测试用真实 `PlayerInteractEvent` 触发 + `blowHorn`）；民兵模式下区块卸载再加载后非 `GUARD` 模式继续巡逻/驻守（PDC 已写入 `BukkitValues` 验证，quick 没卸载区块）、服务器重启后 `rumors.yml` 重新加载与到期清理（quick 共享服不重启）；36 小时自然周期自动刷营地的真实长时间间隔（用 `uitest rumor tick` 强制跑同一周期函数验证）；营地在陡坡/水面/领地/村庄边界附近的选址拒绝已覆盖水面与领地用例，沼泽/森林大树/海洋群岛等极端地形密度靠代码检查；`RumorManager` 全服并发多玩家同时买光线索的现场生成兜底与 `spirits`/`villages` 领地外保护范围叠加未做真人并发压测。

- 匠造台（39 号剧本）在 quick 里用 26.1 机器人经 ViaVersion 走箱子界面：覆盖 `/zao` 别名和主菜单入口、材料图鉴、做部件（扣材料/材料不够不扣/木板 tag/石头集合）、组装完整流程（选头/选柄/选绑定结、没部件点不动、取消/重新选、确认扣部件）、铁镐与金剑的完整 GUI 组装、斧/锹/防火木镐由服务端 `uitest tinkers givetool` 生成后核对组件与 lore。**防火工具不走机器人背包/界面**：mineflayer 26.1 的 `damage_resistant` 类型解析 bug 会让带该组件的物品包出错（见 docs/06 #153），`fireproof=true` 由 `uitest tinkers hand` 在服务端读 `ItemMeta.isFireResistant()` 验证。未测：真客户端里工具附魔/铁砧/耐久消耗/实际挖掘速度和方块掉落（采集等级靠底座原版层级，未逐种方块实测）、防火工具丢岩浆不烧、确认页预览的实际手感；`12-client-screens` 新增的 `c049-tinkers-items`、`c05b/c05c/c05d` 截图本次未跑 full、未看图；改数值只影响之后新做的工具（旧工具组件不刷新）。

## 9. 故障排查

| 现象 | 原因 / 处理 |
|---|---|
| 11-web 跑一半测试服没了、`Killed` | 内存不够。Hark 沙箱的 `/tmp` 和家目录在内存盘上，旧文件会吃掉内存：清掉 `/tmp` 里的大文件，`MWT_CACHE` 放到工作区目录；`MWT_HEAP=1024`。 |
| 客户端日志 `Failed to create backend OpenGL … Couldn't find matching GLX visual` | 26.x 客户端用 SDL3 建窗口，在 Xvfb 上 GLX 找不到它要的 sRGB 视觉 → 已用 `SDL_VIDEO_FORCE_EGL=1` 改走 EGL。要装 Mesa 的 EGL（Ubuntu：`libegl1 libegl-mesa0`）。 |
| `Vulkan is not supported` | 正常，客户端先试 Vulkan 再退回 OpenGL。 |
| 客户端按键没反应 | 资源包重载时是红色 Mojang 加载页，按键会丢；`waitReady()` 会等它消失。另外**别在游戏里没开界面时按 Esc**（会打开暂停菜单）。 |
| `Failed to fetch user properties … 401` | 离线账号，正常。 |
| 机器人进不去、被踢「You are logging in too fast」类 | GriefPrevention 登录冷却；现在正式配置已改 0。 |
| 「控制台命令写错了（测试代码的问题）」 | 26.x 改了命令/规则名，照第 4 节改。 |
| 「剧本本身通过了，但这段时间服务器日志里有报错」 | 真报错先修；确认无害再加 `tests/log-ignore.txt` 并写原因。 |
| 「测试配置改动没生效：找不到整行」 | 插件升级改了配置写法，更新 `tests/server-overrides.txt`。 |
| 「另一个测试还在跑」 | 同一台机器同时只能跑一个；确认没在跑就删 `/tmp/mws-test.pid`。 |

## 10. 测试发现的问题（2026-12-19 第一次全量测试 + 截图审阅）

| 问题 | 处理 |
|---|---|
| `patches.txt` 对 Windows 换行（CRLF）的配置文件不生效：TAB 的 `config.yml` 是 CRLF，排序那行永远对不上，所以 TAB 排序一直没有 lv01–lv40 组（每个等级组都提示不在排序列表里） | 已修：`deploy.sh` 比较时忽略行尾 `\r`、替换时保留 `\r`。下次重启生效 |
| GriefPrevention 默认「退出后 60 秒内不能再进」，和外观包提示「想要的话重新进服点『是』」矛盾 | 已修：`patches.txt` 把 `LoginCooldownSeconds` 改成 0（白名单小服不怕刷屏）。配置文件已存在，下次重启生效 |
| magnetic（自动入包）跨世界报错：玩家被打死回到主世界后，另一个世界里的怪才死（击杀记在这个玩家头上），它算距离抛 `Cannot measure distance between …` | 第三方插件的 bug，只影响那一次「掉落自动入包」。未修，日志检查里登记为已知无害（`tests/log-ignore.txt`） |
| 娜迦截图是空草地（像素检查「画面中间是空的」，`9e0a806` 的 full 失败） | 测试代码的问题：创造模式没在飞，tp 到 22 格高空后掉回平台，只拍到脚下。已修（`07ded33`）：镜头脚下放屏障、方块交互距离设 0（不画准星方块黑框）。没有调低像素阈值 |
| 暮色说明页（菜单 → 暮色世界）最后一行「回来」被截掉一半 | MCGUI 页面不能滚动（`.body` 固定 366px）。已修（`07ded33`）：这页两段的标题和行距收紧，截图确认 4+4 行都完整显示。下次重启生效 |
| 巫妖背后有一根深紫色长杆 | 不是问题：是模型自带的高领（暮色森林 `LichModel` 的 `collar`，转 124° 竖在头后；`tw_lich.bbmodel` 的 collar 组也是 −124°，贴图是原版紫色领子）。侧面看只剩一条边才像杆。截图剧本改成把巫妖转成 3/4 正面拍（`face`），正面看是领子 |
| 月相道具页（管理 → 月相 → 月相道具，4 页）只有文字没有图标 | 不是问题：`WebGui.moonItems()` 用的 `btn()` 本来就只写名字 + id；设计稿写的是「列出全部道具，点一下给自己（测试用）」，从 `b3a10c8` 起就是文字格子（商店页的图标来自网页的原版物品图标，月相道具是资源包里的自定义贴图，菜单没接）。截图说明改成「文字格子」。要加图标得把 `pack/assets/jianghu/textures/item/*.png` 复制进 `pages/jh/icons/`，用户没要求，没做 |

### 截图审阅结论（`f3f5b57` 的 full，36 张）

- **三首领**：娜迦（俯拍）是绿鳞大蛇头 + 4 节身体，静止；巫妖（3/4 正面）金冠、红眼骷髅、紫斗篷 + 头后高领，一手举起，手里没有法杖；九头蛇深色大身体 + 3 个长脖子头 + 尾巴（这次是从背后拍的，首领朝向是随机的，要固定可以给它也加 `face`）。三张都有对应颜色的 Boss 血条，没有紫黑方块，都不是放大的原版生物。
- **背包道具**：两批共 62 件，每格都是各自的图标（箭、药水、宝石、镐斧剑、徽章、王冠等），没有紫黑方块、没有一排排同样的纸。
- **MCGUI 菜单**：主菜单 + 16 页全部正常：中文显示正常、按钮不重叠不截断、未解锁按钮灰色写「Lv.X 解锁」、管理 6 个标签齐全；商店页（特权券分类）商品图标正常。
- **其他**：`c02-twilight` 出生点正好卡在树叶里，画面大半被叶子挡住（不影响判断，没改）；客户端 HUD 一直是「4/20❤」，推测是机器人在前面剧本（首领、凋零）里打 Hachimew 留下的血量，没细查，不影响截图。
- **看不到 / 没测**：首领动画和技能特效（截图时定住）、MCGUI 按钮点击、手持道具外观、Windows/macOS 字体排版、光影。

### 截图审阅结论（`3a9f841` 和 `c1ebd1d` 的 full，2026-12-20，各 38 张）

- **精灵（新增）**：精灵页（菜单 → 精灵）中文正常，精灵共鸣阶位说明、「抓宠球结契 / 可结契生物」两格、「已结契 1/6」、猫一行高亮写「已召唤」并有「技能」「召回」按钮，其余未结契；狐狸、兔子两行在下面，要滚动才看得到（页面可滚动，正常）。**发现两处问题**：① 「美西螈 · 未结契」在 96px 的名字列里折成两行——已改为精灵行名字列 124px 不换行；② 精灵猫头上名字是英文「Cat」——已修（见 docs/06 第 58 条），15 号剧本加了检查。名字前面带「[初入书途]」是原版宠物显示主人队伍前缀（docs/06 第 59 条），没改。精灵猫那张镜头没对准（猫只露在画面最下面），截图剧本改成读猫的位置后算朝向。`c1ebd1d` 复查：猫在画面正中、头上是「[初入书途] 猫」；精灵页名字列不再折行（猫一行的说明较长，折成两行，能读全）。
- **品牌统一后的菜单**：主菜单和 17 页顶部都是玩家头像 + 名字 + 「Lv.0 初入书途」+ 金币，标签栏「菜单 商店 等级 领地 家 精灵 玩家 管理」，没有「江湖」「专注」等旧叫法；按钮不重叠不截断，未解锁的写「Lv.X 解锁」。暮色说明页现在可滚动，最后几行要滚动才看到（正常）。
- **三首领 / 背包道具**：和 12-19 一样正常（九头蛇这次是侧后方，巫妖 3/4 正面，娜迦俯拍），62 件道具各自有图标，没有紫黑方块。
- **其他**：HUD 一直显示「4/20❤」（客户端开头就是），原因没细查，不影响截图。

### 截图审阅结论（2026-12-22 民兵装备显示，本地 full 12，16 张 + 民兵单验 2 张）

- **村民民兵（c046/c047，像素检查通过）**：方案已由早期的「隐形盔甲架」改为「隐形村民 + 玩家外观 Mannequin」。`c046-militia-iron` 里「民兵 · 战士」是玩家史蒂夫外观，穿原版铁头盔/铁胸甲/铁护腿/铁靴子，右手一把铁剑，另一只手空，头顶只显示「民兵 · 战士」（没有默认描述行），画面中没有露出的村民或第二份装备/武器；`c047-militia-diamond` 里「民兵 · 弓箭手」穿全套钻石头盔/胸甲/护腿/靴子、右手一把弓，同屏铁甲民兵也是玩家模型只拿一把剑；两张图装备与身体对齐自然，没有紫黑缺贴图。早期盔甲架版本曾出现双武器、近距视锥剔除，已弃用；Mannequin 版本用真客户端单验（99，已删）和 12 号剧本重拍并由 PR #39 Actions full 通过，`uitest militiavisual` 确认 Mannequin 属性/六格装备/铭牌和村民本体隐形状态。
- **其他 14 张**：首领巫妖（金冠、紫斗篷）、九头蛇（三颈深色模型）正常；两批共 62 件道具图标（第二批截图正常）、精灵猫、主菜单和 5 个原生 Dialog 子页（我的家/我的领地/在线玩家/今日复活/新手指南）文案和布局正常。`c02-twilight` 在本地软件渲染 + 测试服视距 3 下仍只有暮色粉雾/天空渐变（地面被雾吃掉，多次重跑复现，与民兵改动无关）；`c03-boss-naga` 和 `c04-items-1` 偶发软件渲染/按键时序问题（娜迦图空白或只拍到平台、第一张背包图弹出「好友列表」），重跑结果会变，也属既有 flake。本地 full 12 最后以 `c03-boss-naga` 像素检查失败退出 1，但民兵两张截图每次都能通过像素检查并人工确认；真 CI 失败时先看是不是这几张 flake。
