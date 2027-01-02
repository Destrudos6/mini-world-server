# 08 变更日志

按提交列出（时间为北京时间，提交信息原文）。`github-actions[bot]` 的「自动更新插件版本」提交（每次改 custom/plugins 后和每天 04:00 自动生成，只改 `plugins.lock` / `ranks.json` / LuckPerms 分组 / `.version`）不逐条列出。

> 提交信息是当时写的，后来有些被推翻了：例如 `f1e0511` 的「admins 自动 OP」已被 `7cd1fad`「管理模式」取代；`b3a10c8` 写「月相道具 50 件」，实际是 52 件月相之夜道具（见 docs/02）；`f07964d` 的「打怪每日 300 上限」已被 `9b1b189` 改为 20。以本套文档和代码为准。

## 仓库建立之前（2026-12-17）

- 用户在简幻欢面板开 Paper 服（最初 26.4，Paper 26.4 当时是 alpha），Agent 给了第一版启动脚本（openjdk25 + Aikar 参数、自动下载 Paper）。
- 服名定为「迷你世界」；用户希望多插件少模组、减少玩家配置。
- SRV 记录方案（让玩家不用输端口）给了用户自己去 Cloudflare 填，是否已填未核实。

## 2026-12-18

上午：一键部署仓库 + 40 级等级；中午：专注网页和 JiangHu 插件；下午：菜单（对话框 → 箱子 → MCGUI）、网页登录、玩法和难度；晚上：离线模式+白名单、月相、种子。期间服务端从 26.4 换成 26.3 稳定版（插件兼容性更好）。

| 提交 | 时间（北京时间） | 说明（提交信息原文） |
|---|---|---|
| `12d2dda` | 2026-12-18 10:00 | Initial commit |
| `948fbbf` | 2026-12-18 10:02 | 一键部署：启动脚本、插件清单、自动更新 Actions |
| `cfa3438` | 2026-12-18 10:11 | BlueMap 首次启动就同意下载 |
| `1460650` | 2026-12-18 11:29 | 40 级江湖境界：LuckPerms 分组、前缀、权限；新增聊天/TAB/玩法插件及配置修补 |
| `2e0b371` | 2026-12-18 11:50 | 江湖专注：网页番茄钟/商城（Worker）、桥接插件 JiangHu、物品图标、境界奖励 |
| `4df34e4` | 2026-12-18 12:22 | 插件下载失败时改用 GitHub 备份（Actions 自动备份 plugins-mirror） |
| `ab0668f` | 2026-12-18 12:32 | 管理员：OP 自动成为网页管理员，可调金币/专注时长/飞行券；/jh admin 命令 |
| `9e36314` | 2026-12-18 12:43 | OP 不在线也算网页管理员 |
| `67202a5` | 2026-12-18 12:48 | admins.txt：指定网页管理员；/api/status 同步状态 |
| `b22334b` | 2026-12-18 12:49 | 修复：自定义插件重新编译后没有更新（按 sha 判断） |
| `0c62b12` | 2026-12-18 12:56 | 游戏内菜单（/menu 对话框）；网页改为简洁版；去掉“江湖”叫法 |
| `25771b7` | 2026-12-18 13:00 | 停用 ClaimFly（会拦全图飞行）；领地飞行改由插件实现：只在自己领地能飞 |
| `20bf9f6` | 2026-12-18 13:05 | 管理：等级可任意升降、数值可设为/加减、重置玩家；降级收回领地格；接口防跨站、只认 POST；称号过滤 |
| `8cda4e5` | 2026-12-18 13:20 | 菜单：按 G / Esc 打开（数据包），常用命令全进菜单，独立管理员面板；去掉游戏内开始专注 |
| `236a149` | 2026-12-18 13:22 | 删掉误提交的测试文件 |
| `71a0482` | 2026-12-18 13:26 | 商店改为箱子界面（分类、翻页、左键买1份、Shift 买8份、右键选数量） |
| `bd999b6` | 2026-12-18 13:40 | 菜单和管理员面板改成箱子界面（图标+点一下）；对话框只留输入；TAB 按等级排序；关 Essentials 更新检查 |
| `4d52484` | 2026-12-18 14:05 | 新菜单界面：用 MCGUI 画（鼠标点，像网页），菜单/商店/等级/找玩家/管理都搬过去；资源包经网页 /pack.zip 分发；没资源包时退回箱子界面；resolve 支持 hangar: |
| `ee327e4` | 2026-12-18 14:05 | 忽略 __pycache__ |
| `ced2e89` | 2026-12-18 14:23 | 新界面：Shift+F 直接打开；外框固定，长列表改分页；加领地、家、玩家页（传送/叫过来/私聊/信任）；管理加踢出/封禁/回滚/禁言等；G 键对话框简化 |
| `34d8a70` | 2026-12-18 14:30 | 修理/吃饱/回血改为花金币（修理按损耗算，满级和 OP 免费），去掉 Essentials 回血冷却 |
| `50a7c7e` | 2026-12-18 14:38 | 网页地图：BlueMap 改用面板端口 14318；菜单和网页加地图入口 |
| `17e30a2` | 2026-12-18 14:46 | 地图放进专注网页：Worker 转发 /map/ 到 BlueMap，网页加「地图」页 |
| `c813b6c` | 2026-12-18 14:57 | 网页改为游戏 ID + 密码登录（注册需在游戏里点确认，或游戏内对话框设密码；连错 5 次锁 10 分钟），去掉一次性链接登录；G 键快捷加随身背包/工作台/末影箱/铁砧 |
| `a0eb8e0` | 2026-12-18 15:12 | 等级没到的功能提示「Lv.X 解锁，还差 N 小时」，不再显示没有权限 |
| `f07964d` | 2026-12-18 15:23 | 玩法：等级飞行速度（满级3倍）、打怪掉金币（每日300上限、刷怪笼不算）、随机血月、右键收割补种、一人睡觉跳夜；加 AuraSkills/ChestSort/FarmProtect；敏感操作全部二次确认 |
| `9b1b189` | 2026-12-18 15:32 | 打怪金币大幅下调（普通怪平均0.2，日上限20，Boss另算日上限100）；打字的设家/覆盖家/删家/放弃领地/信任等命令也要聊天确认；箱子菜单设家确认；新增9个玩法插件 |
| `4ce7e15` | 2026-12-18 15:47 | 删档重装后自动重新注册网页（密钥被拒时每分钟试一次）；网页管理页加「重置服务器密钥」 |
| `2bb96f0` | 2026-12-18 15:48 | 删档后进服自动补回等级分组和升级送的领地格 |
| `97e93ec` | 2026-12-18 15:54 | 网页加「攻略」页（新手入门、等级解锁、领地、家、血月、技能、各插件用法），未登录也能看；菜单加技能入口；ChestSort 权限给所有人 |
| `d318f8e` | 2026-12-18 16:03 | 攻略补充魔法值说明 |
| `7b00698` | 2026-12-18 16:10 | 菜单去掉挂机按钮 |
| `e103662` | 2026-12-18 16:19 | 商店扩到约 1460 件：按配方自动定价补全大部分可采集物品 + 全部附魔书（scripts/gen_shop.py）；网页和游戏菜单加搜索；菜单商店改为只写当前页 |
| `f112d8f` | 2026-12-18 16:21 | 附魔书图标 |
| `329e80e` | 2026-12-18 16:25 | 买东西背包满了先存着，空出位置自动补发；菜单加写信（对话框） |
| `8c2c3a9` | 2026-12-18 16:27 | 不在线时买的东西留着，上线自动发；在线玩家的发货优先 |
| `e892236` | 2026-12-18 16:31 | 附魔书图标加附魔光效；网页图标加版本号避免浏览器缓存旧的失败结果 |
| `9d8e457` | 2026-12-18 16:39 | 附魔书商品 id 用 enchanted_book（图标、箱子界面都靠它）；网页配置地址带版本号防旧缓存 |
| `71640ca` | 2026-12-18 16:41 | 番茄完成按结束时刻记日期 |
| `d7cefee` | 2026-12-18 16:44 | 专注沉浸模式：只留大倒计时，按钮 3 秒自动隐去，可全屏，屏幕常亮，点两下放弃 |
| `dab4aba` | 2026-12-18 16:46 | 专注页随机励志语录（40 句，5 分钟一换） |
| `e649da1` | 2026-12-18 16:48 | 语录扩到 103 句名句，去掉自写的 |
| `451a9aa` | 2026-12-18 20:44 | 传送请求：对方收到时弹标题+提示音+可点[接受][拒绝]，开着菜单也提示；发送失败不再假装成功，关菜单看原因；同意传送不受冷却限制 |
| `f1e0511` | 2026-12-18 21:00 | 不验证正版+白名单（whitelist.txt，UUID 按名字算，admins 自动 OP）；网页数据按名字迁到新 UUID；放弃领地修复：先判断脚下领地/归属，带子领地用 abandontoplevelclaim，放弃全部补 confirm，结果直接提示 |
| `afaeb42` | 2026-12-18 21:10 | 加难度：困难难度+平时怪物血+20%/攻+15%；血月加强（血×2 攻×1.5 成群25%）；新增黑月（约1/25，体型×1.5 血×3 攻×2 抗击退，金币4倍），开始时已有的怪也加强；管理员可开黑月 |
| `9a0b9ac` | 2026-12-18 21:21 | 新增死月（约1/66）：体型×2 血×10+抗性III 攻×3 速×1.3，会拆挡路方块（不拆带数据方块和黑曜石），天亮怪消失、方块复原，击杀10倍金币；所有生物血量×1.5（敌对和友好，可配置） |
| `884587d` | 2026-12-18 21:44 | 重生修复：有床或重生锚时回床边（EssentialsSpawn 默认会改到世界出生点） |
| `fcfecbe` | 2026-12-18 23:48 | 地图种子 8993029848229156632 |
| `e52397b` | 2026-12-18 23:57 | 地图种子改为 95920844204830198 |

## 2026-12-19

上午：商店购买栏、爆炸规则、月相道具 + 月相凋零 + 等级加成、皮肤、白名单修正；下午：暮色世界两步（世界/门/首领 → 模型/外观/资源包）、删除网页地图、管理页标签、MCGUI 改模式修复、管理模式；傍晚：本套文档；晚上：自动测试（机器人剧本 + 本地网页 + 官方客户端截图）和 Actions，第一次全量测试修了 3 个问题。

| 提交 | 时间（北京时间） | 说明（提交信息原文） |
|---|---|---|
| `9292bf2` | 2026-12-19 10:49 | 商店：点商品选中，在购买栏选份数再买；名字可换行；每页16件 |
| `e2b613f` | 2026-12-19 10:59 | 苦力怕在领地外地表也能炸方块 |
| `7abcdc7` | 2026-12-19 11:03 | TNT 在领地外地表也能炸方块 |
| `b3a10c8` | 2026-12-19 11:26 | 月相道具 50 件 + 月相凋零 + 死月武器 + 专注等级属性加成 |
| `3ab7192` | 2026-12-19 11:36 | 加 SkinsRestorer：离线模式显示正版皮肤 |
| `61cbff2` | 2026-12-19 11:46 | 白名单加 aleusive |
| `8a58c25` | 2026-12-19 11:48 | 离线模式下自动把控制台加的白名单/OP 改成离线 UUID |
| `6823213` | 2026-12-19 15:31 | 暮色世界第一步：独立世界、花圈传送门、Lv.20 门槛、强化怪、三个首领 |
| `1d0ea4d` | 2026-12-19 15:38 | 暮色世界改为全服解锁：任一玩家达到 Lv.20 后所有人可进 |
| `80bb75e` | 2026-12-19 16:08 | 暮色世界第二步：BetterModel 首领模型、道具外观、合成资源包并从网页下发 |
| `5192f87` | 2026-12-19 16:51 | 移除网页地图 BlueMap；管理页分标签；修复菜单里切创造/飞行被改回去、管理员 OP 自动修正 |
| `7cd1fad` | 2026-12-19 17:13 | 管理员改为「管理模式」开关：平时是普通玩家，开了才是 OP |
| `fcc7751` | 2026-12-19 17:30 | 补齐开发文档：AGENTS.md 入口 + docs/ 九篇（架构、玩法、代码地图、操作手册、素材授权、踩坑、用户偏好、变更日志、路线图），README 精简并链接文档 |
| `6a73c01` | 2026-12-19 19:18 | 自动测试：一键 scripts/test/run.sh（机器人剧本 + 本地网页 + 官方客户端截图）、Actions 自动测试；修 patches.txt 对 CRLF 配置不生效（TAB 等级排序）、GriefPrevention 登录冷却改 0 |
| `9e0a806` | 2026-12-19 19:36 | 自动测试：修剧本时序（04 解锁广播、08 凋零回血、箱子界面重开）、真客户端首领摄影棚；文档 docs/10-testing.md，AGENTS 黄金规则加测试要求 |
| `07ded33` | 2026-12-19 19:58 | 自动测试：娜迦俯拍镜头脚下放屏障（之前掉到平台上只拍到草地）、巫妖转成 3/4 正面拍、月相道具页截图说明改为文字格子；暮色说明页收紧间距，最后一行「回来」不再被截掉 |
| （文档） | 2026-12-19 20:21 | 测试收尾文档：本表、docs/06 未实测清单、docs/10 第 10 节截图审阅结论、巫妖高领和月相道具页的说明（只改 .md，不触发测试） |
| `ab27f23` | 2026-12-19 22:38 | 游戏内网页界面（MCGUI）体验和性能优化：可滚动布局、单页按需刷新、商店排序筛选与每页 40 件、数字键切换、去掉整屏模糊、图标并行拉取、修复管理员重置数据二次确认 |

**自动测试结果（2026-12-19）**：`9e0a806` quick ✅、full ❌（娜迦截图是空草地，像素检查报「画面中间是空的」）；`07ded33` quick ✅；`f3f5b57`（`07ded33` + 机器人自动更新 lock）full ✅（14/14，含 36 张截图，16 分 47 秒）、quick ✅（9 分 58 秒）。截图审阅结论也在 docs/10 第 10 节。

## 2026-12-20

统一服务器品牌为「迷你世界」：网页标题/页头/动态标题、自写插件显示名（`JiangHu` → `MiniWorld`）和聊天前缀都改掉；补齐 13 个插件的玩家可见中文消息（含已有中文包的 Essentials、AuraSkills），并关掉进退服广播、首次欢迎、MOTD、离线客户端警告、更新提示等与游戏内容无关的进服通知。

| 提交 | 时间（北京时间） | 说明（提交信息原文） |
|---|---|---|
| `3840ff7` | 2026-12-20 00:15 | 统一品牌为迷你世界，补齐插件中文反馈并清理进服无关提示 |
| `fad83a8` | 2026-12-20 11:52 | 新增精灵伙伴系统：6 种原版模型精灵、专注共享三阶技能、抓宠球结契跟随与界面/命令；清理 Lv.0 旧称「初入江湖」为「初入书途」，补齐精灵自动化测试并修复测试脚本中的插件名/资源包/结算竞态 |
| `dffb856` | 2026-12-20 12:23 | 新增精灵伙伴系统：6 种精灵、专注共享三阶技能 (#4)（合并 `fad83a8`、`b82f124`、`28d28e9`） |
| `3a9f841` | 2026-12-20 12:39 | 自动测试：push/PR 改到外观文件（首领模型、资源包、MCGUI 页面与样式字体、道具外观脚本、截图剧本、test.yml）自动跑 full，其余跑 quick；截图剧本 12 加精灵猫和 MCGUI 精灵页 |
| `abecdd9` | 2026-12-20 13:06 | 精灵：没起名字的动物结契后名字用中文（原来头上写英文 Cat）；精灵页名字列加宽不再折行；15 号剧本检查中文名、12 号剧本精灵镜头改为按位置算朝向 |
| `c1ebd1d` | 2026-12-20 13:29 | 15 号剧本：读精灵名字的选择器加 limit=1（`abecdd9` 的 quick 因此失败，是测试代码的问题） |
| （本次 PR） | 2026-12-20 | 商店补上分类翻组，超过 9 类不再丢失下界末地/其他/附魔书；附魔书分类与商品使用附魔书图标，06 号剧本覆盖 |
| `a65a269` | 2026-12-20 13:18 | 优化附加世界性能：WorldTune 自动收紧附加世界的视距/模拟距离/刷怪上限/刷新间隔并支持边界，BetterModel max-sight 64；新增 16 号性能剧本 |
| （本次 PR） | 2026-12-20 | 游戏内主菜单改用 Paper 原生 Dialog，二次确认同步原生化；移除 MCGUI 打包、旧 HTML 菜单适配层、MCGUI 资源/字体和失效点击剧本；商品、精灵等密集列表保留原版箱子界面，ViaVersion 旧客户端自动回退 |
| （世界事件 PR） | 2026-12-20 | 新增主世界世界事件：战争（生物反击、死亡绝对伤害、苦力怕变多）、饥荒（饱食度消耗翻倍、掉血饥饿 II）、瘟疫（女巫变多、附近刷不怕太阳僵尸村民）、死亡（一条命、死后踢出到事件结束）；持续 10–30 天，无事件日最多 50 天，月相不重置计时，事件期间固定天气；菜单/管理页/命令与 17 号剧本 |
| （每日复活 PR） | 2026-12-20 | 每日复活与番茄时长奖励：每天基础 5 次复活（`revive.daily-lives`），番茄钟 25/45/60/90 分钟 = 1/2/3/4 个番茄、每个番茄当天多 1 次复活，北京时间 0 点刷新；次数用完后再死踢出并锁定，专注拿到番茄后重登自动扣 1 个进服（`/api/server/revive` 立刻核对）；世界事件「死亡」期间不扣不锁；网页番茄钟下方和攻略补说明，`/jh revive` 管理命令，19 号剧本 + 11/17 号剧本补充断言 |
| （网页两页 PR） | 2026-12-20 | 网页（`web/app.html`）改成底部切换「专注」「游戏」两页：专注页只放番茄钟、今日专注和等级进度；游戏页放商店/排行/记录/等级/攻略/管理，飞行券和商店折扣挪到商店页；网址用 `#game` 记住当前页（刷新和浏览器前进后退都在当前页），弹窗开着后退自动关，退出登录清掉标记；11 号剧本补浏览器前进后退、退出重登、折扣和飞行券断言 |
| （正版验证 PR） | 2026-12-20 | 开启正版验证（`online-mode=true`）并保留 SkinsRestorer：`deploy.sh` 正版模式跳过离线 UUID 合并（离线模式不变），`WhitelistFix` 按 Mojang 正版 UUID 异步同步 `whitelist.txt`/`admins.txt` 和旧离线条目（失败不写离线 UUID、每分钟重试），测试服仍强制离线，01 剧本补配置与部署分支断言；文档提醒切换 UUID 的数据影响 |
| （记分板 PR） | 2026-12-20 | 新增屏幕右侧记分板 HUD（`ScoreboardHud`）：原生侧边栏常驻显示境界/等级、累计专注、金币、今日专注、连续天数、今日复活/番茄、下一境界或番茄钟倒计时、月相和世界事件，每秒刷新，`hud.enabled` 可关；新增 20 号剧本 |
| （战争反击修复 PR） | 2026-12-20 | 修复世界事件「战争」被动生物反击：原来只 `setTarget` 加每 1.5 秒隔 20 格远程扣 3 点血，动物只会逃跑原地不动；改为 Paper 自定义 Goal（优先级 0，盖过 `PanicGoal`）追着攻击者跑，只在原版近战距离内（约 3 格，按碰撞箱和视线）做转向/挥手/前扑/叫声并同步造成 3 点伤害，`anger-radius` 只限追击距离，记仇到期或事件结束移除 Goal、清目标和速度 II；敌对怪 AI 不动（记仇到期/事件结束也不清目标、不停寻路）；顺手修了战争死亡清理记仇的顺序；`uitest mobinfo` 查 Goal/目标/速度；17 号剧本用真 AI 猪/牛/羊/村民验证追击朝向、5–6 格不掉血、近战伤害和 1.5 秒间隔、记仇到期（测试服覆盖 `anger-seconds: 5`）与事件结束恢复；审计饥荒/瘟疫/死亡未发现需改代码的问题；文档同步 |
| （抓宠球 PR） | 2026-12-20 | 修复抓宠球抓低矮实体（兔子等）时同一击补发的 `use_item` 被服务端判成右键地面、刚抓到又立刻放出的问题；15 号剧本补低矮兔子抓取、满球再点动物、保护窗口后放宠和跨 tick 到达的回归检查 |
| （运维健壮性 PR） | 2026-12-20 | `resolve.py` 查询失败时沿用旧 `plugins.lock` 行并告警（新增离线 `--self-test`），不再静默删插件；`scripts/test/run.sh` 下载 JDK/Gradle 加连接/总超时和重试上限 |
| （网页性能 PR） | 2026-12-20 | 网页 Worker 与前端低风险性能和可靠性优化：SQLite 索引（未确认事件、进行中专注、账本、每日统计）与每小时清理（7 天前已确认事件、过期 `login_fail`/`sessions`/`pw_pending`，不删玩家历史）；`/api/server/sync` 减少写放大（`ensurePlayer` 名字没变不写、管理员/OP 集合式只改变化的行、玩家行只读一次并复用给 `checkLevel`/`profile`）；多步写入用 `transactionSync` 包起来；修 `/api/server/earn` Boss 的 `today` 误用打怪数的 bug；资源包元数据和整包内存缓存（上传后失效）；登录/注册按 IP 限速（每分钟 30 次）且不存在的账号不再写 `login_fail`；前端 `/api/config` 只拉一次、`/api/board` 只在排行页按需/可见时刷、搜索防抖 150ms、离开专注清定时器；11 号剧本补 `/api/server/earn`、按需拉取和定时器断言 |
| （本次 PR） | 2026-12-20 | 资源包去掉已移除的 MCGUI 检查/旧提示/旧署名（老配置自动迁移提示）；`patches.txt` 关掉 GriefPrevention 新玩家第一次放箱子自动圈地；家和领地支持改名（原生 Dialog 输入、箱子菜单走聊天栏输入，领地名存 `claim-names.yml`，Lv0 加 `essentials.renamehome`）；10/18 号剧本补回归检查 |
| （本次 PR 审查修复） | 2026-12-20 | 家改名先用小写规范化并只允许英文/数字/下划线（中文、连字符等直接拒绝并提示，避免 Essentials 悄悄转下划线导致误改名或覆盖同名家）；10 号剧本改为解压后检查资源包文案；18 号剧本补非法家名/大写变小写/放弃改名领地清 `claim-names.yml`/箱子落点断言；箱子「我的家」改每行 2 个（上限 8） |
| （HUD/复活健壮性修复 PR） | 2026-12-20 | 修复记分板 HUD 与每日复活的边界/健壮性：HUD 读网页缓存字段缺失或类型异常时给默认值/跳过该行，`tickAll` 逐玩家异常隔离并限频日志，境界行和固定行缓存，`String.format` 固定 `Locale.ROOT`，`world-events.enabled: false` 时显示「世界事件 已关闭」；`ReviveManager.hudCounts` 改为只读快照（跨日返回重置后的数值，不写盘、不抢跨日重置和提示）；20 号剧本补满级无下一境界时旧行清理断言 |
| （高频路径优化 PR #22） | 2026-12-20 | 插件高频路径性能与内存清理：月相道具材质预筛与过期冷却清理，精灵状态/被动/鹦鹉扫描节流（保持原提醒时机），首领血条只在玩家进出时更新并修 `forget()` 残留记录泄漏，暮色门/选址低成本预检，死月可破坏方块静态预计算，白名单命令预筛与名单 mtime 缓存；08 剧本补死月拆墙、带数据箱子保留和天亮复原断言 |
| （插件可靠性 PR） | 2026-12-20 | 插件可靠性：`Gameplay` 打怪/Boss 金币改队列，成功才扣、网络/TLS/4xx/5xx 明确失败退避重试、请求超时等不确定情况不自动重试并记日志（网页 `/api/server/earn` 无幂等键的限制和 `rid` 建议见 docs/06 第 71 条）；`WorldEvents.tickRage` 兜底清理不在记仇表里的速度 II 残留；`ReviveManager.onSync` 合并一次写盘、`world-events.yml`/`revives.yml` 改 `.tmp` 原子写、`WorldEvents.start` 切换事件不再重复保存；新增 22 号剧本（金币正常/Boss 记账、断网保留/玩家下线补发/不重复、状态文件原子写），17 号剧本补目标下线与直接切换事件的速度清理断言 |
| （主线程安全与配置快照 PR） | 2026-12-20 | 插件性能/可靠性审计 P0-1/P0-2/P1-1：新增 `JiangHu.runMain` 异步 HTTP 回调统一切回主线程（停用/调度失败只警告一次；本次覆盖 JiangHu/ShopGui/ShopDialogs/MenuGui，Gameplay/MoonItems 旧回调留待后续迁移），`/web confirm`、`/jh fly`/`title`/`admin`、设网页密码、商店下单、管理面板回调全部回主线程并检查玩家在线；`Api.post`/`get` 统一对空/坏响应、HTTP ≥400 缺错误信息和网络异常返回 `{error, _status}`；`ranks`/`shop` 改为 `volatile` 深拷贝快照并在主线程整对替换，按 ranks.json/shop 结构校验必需字段，坏/空配置限频告警并沿用旧配置；`handleSync` 仅在玩家数据变化或处理新事件时刷新等级加成/精灵/HUD，复活对账每轮保留；管理面板回调直接改缓存后立刻刷新属性/精灵/HUD，并补拉一轮同步修正 next/discount/limit/orders 等派生字段；网络异常对象带 `_not_sent`/`_why`，`Gameplay` 金币队列按同一语义处理（22 号断网重试保持）；`onEnable` 重置同步标志；事件处理后合并一次刷新；新增 23 号剧本，文档同步 |
| （白名单热修 PR） | 2026-12-21 | 修复正版模式下旧离线玩家进不去（`usercache.json` 缓存离线 UUID → `WhitelistFix` 信了 Paper 档案缓存，`whitelist add` 也报已存在）：校验缓存结果并直查 Mojang 正版 UUID，合并时拒绝离线/坏 UUID，控制台 `whitelist` 命令后尽快重查；新增 24 号纯逻辑回归剧本 |
| （UUID 同步 PR） | 2026-12-20 | 正版/离线 UUID 玩家数据双向同步：新增独立 JDK 命令行 `UuidSync.java`（不依赖 Bukkit），`deploy.sh` 在开服前自动调用，按「切换前生效侧 → 切换后生效侧」同步（世界玩家数据、Essentials、LuckPerms、GP 领地、SimpleBackpack、AuraSkills、MiniWorld yml、AxGraves、GSit SQLite、CoreProtect DuckDB）；同时看旧 `online-mode` 与 state `last_mode` 补完中断/未知场景；无 state 首次正版只在离线数据更新或正版无数据时安全补救（首次补救 pending 重试仍按时间比较），`--force-rescue` 手动强制；覆盖前备份到 `.deploy/uuid-sync-backup/`（含回滚状态快照 `uuid-sync.state.bak`），同模式重启幂等不覆盖，缺 Mojang 映射记 pending（每次最多查 3 个、3s/4s 超时），大小写变体消歧、BOM 兼容；第二轮修复：完整切换在重 I/O 前写旧侧标记（写失败中止）、pending 重试不改 `last_mode`、补救名单 `rescue_names` 复制前持久化且重试不比较时间、共享文件只判有无数据不按整文件 mtime、Essentials 解析真实 `timestamps.login/logout`（兼容旧 `lastLogoff`）；新增 21 号剧本及回归用例，测试框架 fake java 透传 `UuidSync` 调用；文档补充切换、备份/state 恢复与注意事项；第三轮修复：反向切换遇到 pending/rescue 来源侧=本次目标侧时跳过名单玩家并保留/合并名单（旧侧标记与完成状态都保留，同模式同侧启动不清空）；普通 pending 重试新增 `pending_since` 并按逐玩家可靠时间校验目标侧，目标侧后来更新则保留并提示 `--force-rescue`（旧 state 无 `pending_since` 时比较源/目标时间）；SimpleBackpack `.overflow.yml` 纳入同步/备份/时间统计；`rescue_names` 无需同步时明确日志并移出名单；迁移 `changes++` 改为写入成功后计数；SQLite/DuckDB 伴随 `-wal`/`-shm`/`-journal`/`.wal` 文件一并备份；`deploy.sh` 拼接 `UUID_CP` 改用 `if`；文档补回滚新建文件清理、WAL、时间聚合限制与面板 JDK 绝对路径；第四轮修复：正版→离线 pending 重试同样校验离线目标更新时间并给出准确处理提示（该方向不支持 `--force-rescue`）；pending 按来源方向分两组保存（`pending_*`/`pending_alt_*`），反向切换保护旧名单时新失败不再混入旧 `pending_source`（同模式只重试可重试方向并保留另一方向）；普通 pending 确认继续复制前先持久化 `pending_continue_names`，中断/最终状态写失败后重试直接续完不再比较时间；SQLite/DuckDB `changes` 改为 commit 成功后计数；SQLite `-journal` 回滚日志伴随文件纳入备份；Mojang 查询成功额度与 404/暂时失败分开（404 不占额度、暂时失败单独容忍上限）；`deploy.sh` 用 `sort -V` 按版本号选最新 JDBC jar；补上述阻塞与伴随文件回归测试；第五轮修复：首次补救有成功 pair + 缺映射 pending 时预写入改用 `pendingRescueFlag`，保留 `pending_rescue=1`，中断重试仍按首次补救时间比较保留较新正版侧；完整切换不再无条件忽略同源旧 pending，新增 `pending_target_stamps` 记录完整切换失败时目标侧基线并按基线变化/`pending_since`/源侧时间保留较新目标（覆盖目标被游玩但 mtime 回填更早的场景），写标记保留源侧 pending、复制前刷新标记移除已决定覆盖项；预写入/最终状态保留原 `pending_since`；完整切换/`--force-rescue` 把 state 中名字补进身份簿，`--force-rescue` 与切换同开提示忽略；Mojang 增持久缓存 `.deploy/uuid-sync-mojang-cache`（成功、404 24h、暂时失败 5min）与总请求上限 12；`copyContents` 同内容文件不再置 `migratedAny`；`Backup` 成功复制后才登记 done；补上述回归剧本；第六轮修复：状态模型改为按玩家名前向记录（`pending_records=` 每名字记录来源侧、普通 pending/已决定补救/首次补救待映射标志、since、目标基线时间与内容指纹、started 检查点），旧 `pending_*`/`pending_alt_*`/`rescue_names` 兼容读取并派生写回，删除桶级 continue/rescue 绕过保护的捷径；`Migrator` 每模块尝试后更新目标内容指纹并写检查点，普通 pending 续完、已决定补救、完整切换同源名单（含 `rescue_names`）都按指纹/旧基线检查目标变化，保留玩家后来游玩的数据；共享文件-only 玩家改用玩家块/共享内容指纹不再用 0 哨兵；AuraSkills 同内容不再置 `migratedAny`；同模式重试复用已有目标基线；Mojang 成功缓存 U 增 24 小时 TTL 与 500 条上限（与文档一致）；主流程异常打印醒目警告；补阻塞1–4及非阻塞回归测试；独立复核补强：每个目标文件原子替换前先写 `pending_write=` 预期指纹、写入后再更新检查点（写到一半被强杀也能认出自己的部分写入并续完），共享文件指纹哈希前掩码其他玩家 UUID（第六轮原意：避免另一玩家迁移同一领地/共享文件误判本玩家目标变化；第七轮更正：整文件其他改动仍会变化，改为共享冲突保留 pending，见后），旧 `pending_continue_names` 保留续完一次后记录指纹，旧 `pending_target_stamps=-1` 目标仍空时继续、`0` 退回时间兜底，旧 `rescue_names` 合成记录保留 `pending_since`/目标戳并参与同模式与完整切换保护；补对应回归测试；第七轮修复/更正：上文“共享文件掩码避免其他玩家误判”只对“其他玩家 UUID 被同模板替换”有效，共享文件整文件的其他玩家非 UUID 改动（新增墓、事件日期推进、团队改名等）仍会改变整文件指纹；现拆成本人/共享两段指纹（`pending_records=` 追加 personalFp/sharedFp 字段，兼容旧 6 字段记录），本人段变化才保留目标并移出名单，只有共享段变化或旧记录分不出来源时保留目标并保留 pending 冲突记录（不误删待重试、不落回普通全量切换导致反向覆盖待同步侧），需人工核对或 `--force-rescue`；`pending_write=` 统一为分号分隔多条、读取逐条校验解析（坏一条不丢其他），并在认出自己的写入检查点时更新基线/清理该标记，避免多条检查点堆积失效；`maskOtherUuids` 同时掩码 32 位无连字符 UUID（保留本人任一写法）；旧 `pending_target_stamps=0` 在完整切换也按未知哨兵走时间兜底；共享文本读取与按玩家掩码哈希增加 path+mtime+size+fileKey 内存缓存（写入失效），避免 beforeWrite/afterWrite/afterAttempt 反复读盘；补共享文件冲突保留 pending、旧版多条 `pending_write`、0 哨兵完整切换、32 位 UUID 掩码回归测试；文档明确旧桶级派生字段有损、legacyContinue 无指纹跳过保护一次、DB-only 指纹不读数据库等限制 |
| （主动改进 PR：插件玩法修复） | 2026-12-21 | 修复 4 个插件玩法问题：① 暮色之门建门等待的 10 tick 里连扔钻石会重复扣钻/建多扇门 → 同一水坑建门期间拒绝后续钻石，收钻石前和 10 tick 后都检查开关、已建的门、领地权限和 2×2 水源，中途失败退回钻石并提示；② 精灵伙伴拦截了所有右键交互 → 只有主手拿抓宠球时才取消并提示「不能收进球里」，空手/其它物品右键精灵走原版交互（空手右键精灵狼可坐下/站起）；③ 打怪金币的月相倍率在下界/末地也生效 → 只在主世界（且非暮色世界）叠加全局月相，带 `jianghu:blood` 标记的怪仍在任何维度按标记算，动作栏提示跟着合并后的倍率；④ `spirit.enabled: false` 时已绑定玩家仍会被召唤精灵、加被动 → `tick`/进服/重生/切世界都先查开关，关闭时清掉伙伴和被动；04/08/15 号剧本补对应断言（`spirit.enabled: false` 需重启改配置，未自动化，见 docs/10 第 8 节） |
| （命令闸门修复 PR） | 2026-12-20 | 修复命令闸门、收费与管理命令：`JiangHu.canonicalLabel` 按 Bukkit 命令表把 Essentials 别名/带命名空间命令归一成主名，传送冷却、敏感命令确认、未解锁提示不再被 `ehome/eback/espawn/call/ewarp/ermhome/eheal/ecraft` 等别名绕过（`/lp` 归一为 `luckperms` 后仍要确认）；`paidGate` 加 `charging` 在途保护（连发只扣一次，所有回调路径释放，`onDisable` 清空），`utilityPrice` 对死亡/血量 ≤0 返回 0；`/jh admin` 只有 `level` 是设置模式，`reward` 只对 `level`/`hours` 生效，帮助补 `hours [reward]`；新增 25 号剧本，文档同步 |
| （主动改进 PR：抓宠球结契消耗） | 2026-12-21 | 抓宠球改为和精灵结契成功时消耗 1 个：`SpiritManager.bindFromHand` 写盘后在主手用 `MoonItems.consume` 扣 1（最后 1 个清空手持槽，不动副手/背包其它格），已绑定、空球、普通动物、功能关闭等失败路径不消耗，普通生物收进球/放出来仍可反复使用；结契成功提示、精灵界面按钮说明、`/spirit help`、`/jh help` 写明消耗；15 号剧本补猫/狼结契后球消失、失败不消耗、普通牛收放不消耗与 2/6 断言；docs 同步 |
| （主动改进 PR：快马鞍清理） | 2026-12-21 | 修复快马鞍属性修饰符下马后残留在马身上的问题：`MoonPowers.tick10` 记录加过属性的马（`saddleHorses`），下马（不在任何玩家骑乘中）、马消失后移除 `fast_saddle_speed`/`fast_saddle_jump` 属性修饰符并删记录，`shutdown` 也清理；骑乘中生效（速度 ×1.6、跳跃 ×1.4）和拆鞍逻辑不变；新增 26 号剧本用 `/attribute ... get` 验证骑乘加成、下马恢复基础值、骑乘中拆鞍恢复基础值、重新装鞍再次骑乘/下马 |
| （统一传送冷却 PR） | 2026-12-21 | 所有玩家传送统一共享冷却（默认 10 秒，成功传送后才开始计时，失败/取消不消耗）：/home、/spawn、/back、/tpa、/tpahere、/tpaccept、/warp、/trapped、菜单按钮和月相道具传送都走同一冷却，别名/命名空间归一，tpaccept 按实际被传送者检查；管理员（OP/管理模式）和控制台传送不受影响；冷却按 UUID 记在内存，下线重登保留、重启清零并定时清理；旧配置迁移，测试服缩到 5 秒，新增 27 号剧本并更新 18 号剧本和文档 |
| （主动改进 PR：网页事件下发） | 2026-12-20 | 网页 Worker 两个低风险修复（主动改进 PR）：`/api/server/sync` 只下发在线玩家的事件和离线可安全处理的 `focus`/`setlevel`/`claim`/`title`，离线的 `give`/`levelup`/`fly` 不再每 5 秒重复下发占 100 条上限、离线的 `pwconfirm` 也不再被提前确认丢掉（留到玩家上线同步时显示）；`/api/board` 的「正在专注」只显示还没到结束时间的会话（`start + minutes * 60000 > now`），过期的 `running` 会话不再永远显示，结算和奖励语义不变；11 号剧本补 `/api/server/sync` 离线过滤/在线优先/上线后收到 `pwconfirm`、`/api/board` 过滤过期会话和过期会话仍能正常结算的断言（限制见 docs/06 第 85 条） |

**自动测试结果（2026-12-20 下午）**：`3a9f841` push 自动 full ✅（17/17，19.6 分钟）、手动 quick ✅；`abecdd9` 手动 quick ❌（15 号剧本选择器少 limit=1），push 的 full 被下一次推送取消；`c1ebd1d` push quick ✅（16/16，12.6 分钟）、手动 full ✅（17/17，19.6 分钟，38 张截图已看，结论见 docs/10 第 10 节）。

**main 变红的原因（2026-12-20 上午，已在 #4 修好）**：`b1e5d5d`（合并 #2）、PR #3 的 `ba5f5a3`、`855a5c5`（合并 #3）的 quick 都失败，都不是插件 bug，是剧本跟不上代码：
- 13-mcgui-click「点玩家名后生成了 player.html」：`ab27f23`（#2）把 MCGUI 改成「没装资源包的人不生成页面」（`WebGui.open()` 先查 `usable()`，真玩家点菜单时必然已装包），而 13 号剧本是 `de8de81` 直接推到 main 的，管理员机器人没接受资源包，两边各自通过、合在一起才红。`fad83a8` 让机器人 Hachimew `acceptPack: true` 修好。
- 14-branding-i18n「等了 10 秒没收到 等级：初入江湖」：机器人进服 0.5 秒就发 `/jh info`，插件还没和网页同步完，回的是「还在和网页同步，几秒后再试」——剧本时序问题。`fad83a8` 改成先 `resetPlayer`+`setLevel 0`、最多重试 4 次（同时 Lv.0 改名「初入书途」）。
- 报告里的环境警告「plugins/jianghu.jar 校验失败，保留旧版」无害：lock 里的线上 jar 刚被 Actions 重新发布，测试服随后会换成本次编译的 jar。
- `dffb856`（合并 #4）push 的 quick 一次通过（16/16，14.1 分钟）。

**自动测试结果（2026-12-20）**：quick `01 03 13` ✅、`04 08 10 11` ✅（含新增剧本 13；full 真客户端未跑，容器 2 核软件渲染超时）；精灵系统 `fad83a8` 本地 quick 全量各剧本通过（首次全量 01–15 除 11/13/14 外全绿，修复后 11、13、14、15 单独/组合复测均 ✅，最终全量重跑因时间限制人工中止）。

| （商店新商品与盾牌图标 PR） | 2026-12-21 | 金币商店上架附魔金苹果（120 金币，食物农牧）和不死图腾（360 金币，装备），写进 `shop.txt` 手写区（Lv0、1 个 1 份），`gen_shop.py` 从不卖排除表移除；网页商店、游戏内箱子/对话框商店沿用通用购买/发货链路，无需改插件和 Worker；修复网页商店盾牌图标破图：`build_assets.py` 支持 `minecraft:special` 盾牌模型的 3D 投影渲染，重新生成并更新 `icons` 分支；06 号剧本补新商品上架/价格/购买到货/扣金币，11 号剧本补网页购买、盾牌与商品图标 URL/图片加载断言 |
| （插件持久化与事件可靠性 PR） | 2026-12-21 | 月相道具冷却改存玩家 PDC `jianghu:jh_cd_<道具id>`（重启不丢；修正 `jh_ghost_cd` 文档与 `hpBoost` 缺省值）；HTTP 回调全部经 `runMain` 回主线程（`Gameplay.flushCoins`/`MoonItems.grant`/`Twilight`/`ReviveManager` 跨日写盘），`runMain` 返回是否调度成功，`loadConfig` 商店物品校验移到主线程；Worker 新增 `/api/server/ack`，插件处理事件后立即确认并落盘 `handled-events.txt`（原子写、最多 2000 条、重跑只补确认不重复发货、关服同步补确认）；`give` 完整预校验（附魔书段数/等级、Material 存在且是物品），永久性坏物品/坏升级奖励记日志并确认避免 5 秒死循环，商店配置校验商品 key/id/附魔/飞行券并保留旧快照；`spirits.yml` 损坏保留原文件+`.bad` 不覆盖、正常 `.tmp` 原子写；`whitelist.json` 写入改原子替换、坏文件不覆盖；`ReviveManager.findUuid`/玩家表统一加锁；09/11/15/22/24 号剧本与 01 号补断言，文档同步 |

| （网页幂等、管理员同步与配置加载修复 PR） | 2026-12-21 | 网页金币与收费接口支持可选 `rid` 幂等（`earned_rid`/`charged_rid`，同事务写入、7 天清理、无 rid 保持旧行为），Boss 每日上限按 `kind` 返回 `cap: 100`；插件打怪金币队列保存 `rid` 与已发送金额，不确定失败（超时/响应中断/2xx 非 JSON）用同一 `rid` 退避重试（上限 20 次），收费命令 `charging` 覆盖重试全程、同一 `rid` 重试最多 2 次、失败明确提示不诱导重复扣、扣费后离线/死亡/命令未执行用 `/api/server/grant` 退款并限频告警；插件 sync 上报 `admins.txt` 名单，Worker 清洗后存 meta（允许清空、无记录回退 `DATA.admins`、OP 并集照旧），改管理员不用重新部署网页；网页配置加载失败时显示提示和重试按钮（登录页也可见、不白屏、无脚本错误），`api()`/`configOk()`/`meOk()` 处理 fetch 异常、非 JSON 与无效结构；扩展 11/25 号剧本并新增 29 号剧本，文档同步（docs/06 #96–#98） |

| （部署脚本加固 PR） | 2026-12-21 | `deploy.sh` 写 `properties.txt` 和打 `patches.txt` 改用 `ENVIRON` 传值（不再用 `awk -v`）：`server.properties` 保留 `motd` 字面 `\u00a7` 和其他反斜杠；`patches` 的 `from` 按字面匹配（含 `\t`/`\`），`to` 只把 `\n` 展开为换行（多行补丁保持、CRLF 保留 `\r`）；离线白名单 `merge_list` 临时文件移到 `.deploy/`、`whitelist.json` 先写临时文件再 `mv -f` 原子替换，旧文件去空白首 `[` 末 `]` 且每条经 awk 校验为合法扁平 JSON 对象才沿用（截断/损坏按空名单重建合法 JSON，控制台条目保留，清理旧 `.lines/.tmp` 残留）；`start.sh`/`deploy.sh` 的 curl 分别加 `--max-time 300 --retry-max-time 600` / `--max-time 900 --retry-max-time 1200` 总超时（wget 分支保留并注明 `-T` 不是总超时）；01 号剧本补 properties/patches/白名单原子与损坏重建/curl 静态检查回归，`dash -n` 通过；文档同步（`start.sh` 改动需用户重新粘贴到面板启动脚本；docs/10 更新已过时的 `FULL_PATHS` 注记，docs/09 标注未配 `CF_API_TOKEN` 已有警告） |

| （番茄奖励说明与下一级解锁 + 专注记录 PR） | 2026-12-21 | 番茄奖励说明、连续倍率展示与「下一级解锁」预告，网页专注记录明细与近 7 天标签统计：Worker 新增 `STREAK_TIERS=[[3,1.1],[7,1.2],[30,1.3]]`、`streakMult`、`nextStreakTier`、`effectiveStreak`（仅 `last_day` 为今天/昨天/提前结算的明天时有效，断签 0）、`rankHasReward`（不算每级金币；当前 Lv5/29/37 空档）、`nextUnlockRank`（返回 `{level,name,hours,reward}` 或 `null`）、`historyLabel`；`profile()`/`/api/me` 与 `/api/server/sync` 保留旧 `streak`/`next` 并新增 `streak_days/streak_mult/streak_next/next_unlock`；`focusFinish` 金币按 `round(minutes×0.4×倍率)` 后今日首个 ×2，响应/事件新增 `first_today`、`streak_bonus`（乘数 1/1.1/1.2/1.3，旧字段 `firstToday` 等保留），账本 reason 附奖励说明；`/api/history`（仍登录校验、只查本人）新增 `focus`（最近 30 条 done 明细，字段 `start/finished/minutes/label/coins`，空标签归「未填」）和 `tags`（滚动近 7 天按标签汇总 `label/sessions/minutes/coins`，分钟降序），新增索引 `idx_focus_uuid_done`，不进入 `/api/board`/`/api/status`；插件 `JiangHu` 新增连续倍率/空档/下一级解锁/事件文案 helper（`streakMult`/`nextStreakTier`/`normalizeStreakBonus`/`rankHasReward`/`nextUnlockRank`/`nextUnlockOf`/`streakDays`/`streakMultOf`/`streakNextOf`/`streakLine`/`nextUnlockLine`/`nextUnlockWhenText`/`focusEventText`），兼容旧 Worker 缺字段与队列中旧 `focus` 事件（逐字旧文案），备注顺序「今日首个双倍、连续 N 天金币 +P%、今日复活还剩 L 次」；`DialogMenus.openMain` 和 `MenuGui.open` 显示连续加成/下一档和下一级解锁（保留紧邻下一级还差小时），`MenuGui.openLevels` 等级物品名不变、当前下一级条目 lore 加「下一级解锁」、槽 40/41 放「连续专注 X 天」和「下一级解锁」信息物品；`web/app.html` 新增纯函数/回退（`streakMult`/`nextStreakTier`/`rankHasReward`/`nextUnlockRank`/`bonusInfo`/`labelText`/`bjTime`/`fmtMin`/`focusRewardNote`），专注页底部/等级页显示倍率与下一级解锁，记录页显示近 7 天标签、最近专注明细（转义标签防 XSS）和金币流水（旧响应缺字段显示空态），完成 toast/Notification 说明双倍与连续加成；11/19 号补首番茄双倍/后续不双倍、响应与事件字段、`/api/history` 明细/标签/隐私/XSS/旧接口兼容、toast/Notification 和纯函数边界（含跨日 effectiveStreak），18 号补 Lv4 主菜单与等级页、Java 自检旧事件/旧缓存兼容与空档/倍率/满级，03 号补槽 41 下一级解锁，12 号更新原生主菜单截图说明；docs 01/02/03/06/08/10 同步；不改 `ranks.txt`/资源包 |
| （专注标签与好友专注状态 PR） | 2026-12-21 | 专注标签显示与好友专注状态：Worker 新增 `cleanFocusLabel(v, max = 30)`（只接受字符串；去 `§x` 十六进制/`§[0-9a-fk-or]`/残留 `§`，Cc/Cf/Zl/Zp 替换为空格，Unicode 空白压成单空格并 trim，按 Unicode 码点截 30 不拆 emoji），`focusStart` 存清洗后的标签，`/api/server/sync` 每个在线玩家新增 `running_label`（无进行中/空/非字符串为空串；`/api/board`、`/api/status`、`/api/server/admin`、`/api/admin`、事件都不带标签）；插件新增 `FOCUS_LABEL_MAX_CODEPOINTS = 10`、`sanitizeFocusLabel`（同规则清洗后超过 10 码点取前 9 + `…`）、`focusLabel`（只读本人 `running_label` 字符串）、`runningEnd`/`focusRemainingMinutes`/`focusStatus`（安全读 `running`）、`onlineSummary`（「在线 N 人 · 专注中 M 人」，含自己）；BossBar 标题「专注中 · 标签 · 还剩 mm:ss」（无标签保持旧格式，纯 `Component.text`）、原生 Dialog 与箱子主菜单专注行带本人标签、头像 lore 显示在线摘要、在线玩家页好友只显示「专注中 · 剩 N 分钟」（Dialog tooltip / 箱子 lore，名称保持玩家名且不显示好友标签）、记分板番茄钟行尾追加 ` · 标签`；`/jh info`、`openPlayer` 详情页和 `tickBars` 到点 finish 逻辑不变；11/18/20 号剧本补标签清洗/截断/空值与旧字段兼容/隐私/主菜单摘要/BossBar/记分板断言，`tests/harness/bot.mjs` 新增 `bossBarTitles()`，docs 同步 |
| （今日复活菜单与新手指南 PR） | 2026-12-21 | 今日复活菜单与新手指南（菜单版）：`ReviveManager` 新增只读 `Snapshot`/`snapshot(uuid)`（无记录或跨日按重置后数值返回，不建记录不写盘，保留原 `synchronized`/主线程写盘约束），新增 `resetAll()`/`resetOne(who)` 供命令和菜单复用（锁内只改内存和主线程写盘，消息在锁外由调用方发），`/jh revive reset` 语义不变（`all` 清空所有已知记录含离线）；原生 Dialog 主菜单正文/按钮和箱子主菜单槽 1/2 显示「今日复活：剩 N 次 · 番茄 M 个」（锁定追加「（已用完锁定）」）与「新手指南」，新增 `DialogMenus.openRevive`/`openGuide` 和 `MenuGui.openRevive`/`openGuide`（规则：基础 5 次、番茄 +1、锁定后完成番茄登录自动扣 1 个、每天北京时间 0 点刷新；指南 6 步各有直达按钮复用到网页/设密码、我的家、等级奖励、我的领地、暮色说明、世界事件；网页按钮复用 `JiangHu.sendWeb` 避免非法 URI）；`MenuGui` 管理标签加第 8 个「复活」：在线玩家头颅显示剩余/番茄/已用/是否锁定，单人和「重置全部今日复活」都二次确认（全部确认框写明包括离线记录），通过 `resetRevive` 调 `ReviveManager.command(reset)`；`JiangHu.openMenu` 支持 `/menu guide`、`/menu revive`（及中文别名），进服 3 秒提示在 [打开菜单] 后加可点 [先看新手指南]，`/jh help` 补说明；`UITest` 支持 `dialog revive|guide`；01/03/12/18/19 号剧本补进服提示、主菜单摘要、今日复活页/指南页直达、次数用完与番茄后摘要、管理员复活标签单人/全量重置二次确认与 `revives.yml` 清零、命令兼容及截图清单，12 号补 c09-revive/c10-guide 截图说明；docs 02/03/08/09/10 同步 |

## 2026-12-21

- 新增常态化攻城玩法：主世界带工具敌对怪获得「最后目击点」仇恨记忆并会用对应工具拆挡路方块（拆够上限/超时/玩家离线清空）；领地内不拆。新增 1.5–2 倍的攻城苦力怕，必须先有在线玩家仇恨才会贴墙/贴身引爆，玩家离线/走远/进创造会取消，领地绝对安全。
- 新增合成道具「民兵徽章」（1 绿宝石 + 2 铁锭 + 1 纸），右键成年村民转成不限人数的民兵：围绕附近钟/床分散巡逻，只捡玩家丢出的剑/斧/弓/弩/盔甲切换战士或弓箭手，自动战斗并给附近玩家警报；模型暂用原版村民，徽章贴图取自 Apache-2.0 的 Emerald Coins。
- 领地奖励缩水并提高门槛：初始 100 格不变，升级奖励改为 Lv8 +100、Lv16 +150、Lv24 +200、Lv32 +300、Lv40 +400（总上限约 1250 格）；老玩家已经圈好的领地不回收，按新表对账只扣未使用的额外格子。

## 2026-12-22

| （整体性能优化 PR） | 2026-12-22 | 空服与周期任务性能优化：攻城怪/民兵空服跳过扫描、单次实体遍历、按类型扫描敌对怪/村民、拆块冷却前移减少 raycast/领地查询、修复民兵状态残留；粒子尾迹先查权限/开关跳过无尾迹玩家，资源包上传复用 HttpClient；网页 `/pack.zip` 支持 ETag/304，商品购买用 Map 索引，同步复用 `ensurePlayer` 玩家行少查一次；11 号剧本补资源包 304 与缓存复用断言，docs/06 #114 记录细节 |
| （整体性能优化 PR 验证） | 2026-12-22 | `sh scripts/test/run.sh quick 11 28` 本地通过（4 通过 / 0 失败，5.2 分钟；插件编译、测试服启动、11-web 资源包/网页回归、28 号攻城怪与民兵回归） |
- 新增「文化村庄」（D 套餐・多文化完整版，分支 `feat/cultural-villages`，PR 未合并）：**原创设计，受 Millénaire 玩法分类启发，未使用其代码、素材或文本**。7 种文化（诺曼/印度/玛雅/日本/拜占庭/塞尔柱/因纽特），主世界放置，每种文化 3 个普通项目 + 1 个奇观 × 3 阶段、固定地块建筑生成（`VillageBlueprints`/`VillageBuildKit`）、广场/告示牌/村长/守村铁傀儡/村外三处标记；捐赠材料建设与阶段完工、奇观 9 折与库存 +2、可靠档投票选下一项目；声望四档（陌生/熟悉/可靠/挚友，每文化 4 档称号）与购买倍率；特产商店（3 种特产，前两种食物/饮料有效果，第 3 种装饰/材料；解锁条件与每日库存）、收购与特产回购、行商（每 3 天轮换文化、1.2 倍价、限购 2）、发现与传送（共享传送冷却）、村庄保护与告示牌/村长右键开面板、攻击村长/守卫扣声望；4 种委托（交材料/限时送达/寻回失物/拜访地点）；守村战（每 5 天到期、进入 64 格预警 10 秒、盗匪数量随普通项目增加、参与者胜利 +15 声望/+15 金币、超时失败扣当前阶段进度、区块卸载暂停计时、孤儿盗匪懒清理）。数据存 `villages.yml` + `village-players.yml`（原子写、坏文件 `.bad` + 停写）；配置 `village.*`；原生 Dialog 与箱子双界面，管理面板加「文化村庄管理」；命令 `/jh village`（别名 `/jh villages`、`/jh 村庄`、`/jh 文化村`）及管理员子命令；`UuidSync` 把 `village-players.yml` 当逐玩家文件、`villages.yml` 当共享文件。（WP1 `533b6971`、交易与 31 号 `09b26a52`、七文化外观 `01e7628f`、WP4 委托与守村战 `0686e9af`）
- 网页 `/api/server/grant` 支持可选 `rid` 幂等：新表 `granted_rid(rid PK, uuid, amount, created)` + 索引 `idx_granted_rid_created`，同事务写入；同 rid + uuid + amount 重放返回 `{ok:true, coins, rid:true}` 不再加币，同 rid 换玩家或金额 409，非法 rid 400，不带 rid 保持旧行为（`rid:false`）；7 天清理。插件出售/委托/守村战奖励先写 `pending-rewards` 再带 `rid` 发 grant，失败每 30 秒重试（最多 20 次）；旧 Worker 不返回 `rid` 时不自动重试并提示玩家核对。29 号剧本补 grant rid 验证（`71371997`）。
- 自动测试：新增 `30-village-core`（放置、七文化外观与 `lint`、保护、发现、捐赠/投票/奇观、修复/重置/删除、传送）、`31-village-trade-quests`（商店、出售回购、行商、食物效果、声望上限、攻击惩罚、委托、编年史、文化档案）、`32-village-siege`（开战/胜利/失败扣进度/中止/自动预警/持久化/纯 Java `VillageCheck`）；`tests/server-overrides.txt` 把测试服 `warning-seconds` 缩到 2 秒，`resetWorld` 清村庄数据，`BASE_VERSION` 升到 5。文档 docs/02/03/06/08/09/10 和 AGENTS.md 同步。
- **生效**：需要重启服务器 **1 次**；Worker 改动由 Actions 自动部署（没配 `CF_API_TOKEN` 时仍需手动部署，见 docs/09）。正式服建议先上新 Worker，或和插件一起上（新 Worker 向下兼容旧插件）。
- 村民民兵装备显示改为「隐形村民 + 玩家外观 Mannequin」：民兵本体仍是原版村民负责 AI/战斗/拾取/掉落，但客户端取消对它的实体跟踪并用 `hideEntity` 隐藏（只 `setInvisible` 仍会露出叠臂层里的主手武器和铭牌），`refreshName` 不再显示村民名牌；每只民兵跟一个玩家外观的 `Mannequin`（PDC `miniworld:militia_visual` 存民兵 UUID），每 tick 同步位置/朝向、铭牌和六格装备（头/胸/腿/脚/主手/副手，变化才发包），攻击时同步挥手、村民受击时播 Mannequin 受伤动画；Mannequin 默认描述文字用 NMS 反射 `setHideDescription(true)` 隐藏；Mannequin 可见、不可碰撞、无重力、静音、静止、不持久化，非无敌（无敌实体在生存模式下不触发伤害事件），所有伤害事件取消并把玩家近战/弹射物的单点伤害转给后面的村民（爆炸/环境伤害不转交防双倍），交互、怪物索敌和掉落兜底；原版材质、附魔、纹饰自然显示，不需要资源包；转化、区块加载和重启扫描时恢复，死亡和插件停用时清理不掉第二份装备；26.3 真客户端截图确认铁甲+一把铁剑、钻甲+一把弓正常显示（玩家模型、无露出的村民/第二份装备/默认描述行），生存模式左键 Mannequin 伤害转给隐形村民；28 号剧本补 Mannequin 属性、铭牌/六格装备同步、受击转交和死亡清理断言，12 号剧本民兵截图段同步改为 Mannequin。

## 2026-12-25

民兵站岗/巡逻/集结指令与号令号角；绿宝石买传闻纸条与主世界野外小营地奇遇（不依赖资源包新贴图，两玩法均可单独开关）。

| 提交 | 时间（北京时间） | 说明 |
|---|---|---|
| 待提交（PR #49 审查修复） | 2026-12-27 | 修复 13 项审查问题：营地选址只用已加载区块+单区块少量兜底；领地按完整占地 2 格网格检查且反射异常保守拒绝（`MoonItems.claimState`）；拒绝占地已有容器/人工方块、只放全新箱子并校验为空/记录 `addItem` 失败、木桶不再标 `looted`；纸条 PDC 只存营地 id 不存精确坐标（旧 `rumor_note_pos` 兼容），失效纸条友好提示；`buyNote` 先查绿宝石再选址生成、出生点提示固定主世界；`tickWithMode` 低频清理过期（不论搜刮）/主箱缺失/旧 buyers；`followOwner` 仅卡住/无进展且在 `rally-max-distance` 内追传并避开领地，`follow` 拒绝离线/非本人/跨世界；玩家 `/jh militia order` 改用 `args[2]`（修复 `stand_here`/`patrol`）并对未知模式给出中文提示；号角/纸条主副手防双触发、可交互方块放行；统一 `enabled=false` 检查；附带修复 `JiangHu.doConfirm` 对已带 `confirm` 的 `/abandonallclaims` 重复追加 `confirm`。36/37 剧本补新断言并稳定 31 号剧本守卫铁傀儡等待；本地 quick 36/37/31/28/25 全部通过 |
| 待提交（民兵号令与传闻奇遇 PR） | 2026-12-25 | ① 民兵指令与号令号角（`MilitiaManager`）：新增 `OrderMode`（默认 `GUARD` 常态守卫保持原有巡逻/索敌/铭牌不变；`STAND` 驻守：弓手原地 22 格射程放箭不追敌、近战只打 `stand-engage-radius` 默认 7 格内目标，命令点可设民兵当前位置或玩家脚下；`PATROL` 两点往返：A/B 端点停 `patrol-dwell-seconds` 默认 3 秒、`patrol-leash-radius` 默认 12 格内迎击、连续 3 次寻路失败换端；`RALLY` 集结跟随：围绕主人黄金角环形散开、仅在 `rally-max-distance` 内且卡住/无进展时安全追位传送（避开玩家领地），主人下线立即归位/跨维度或超 `rally-max-distance` 持续 60 秒自动归位），模式/驻守点/巡逻终点写实体 PDC（`miniworld:militia_order_mode`/`militia_prev_mode`/`militia_post`/`militia_patrol_b`）重启与区块重载保留；交互入口：空手/号角/普通武器右键民兵（Mannequin 映射）开单兵指挥页（原生 Dialog 优先、箱子页 `MenuGui` 回退），潜行右键驻守到脚下/再潜行取消驻守；新增可复用道具「号令号角」（原版 `GOAT_HORN` + `CALL_GOAT_HORN` 乐器音色 + PDC `miniworld:militia_horn`，配方上两角皮革、正中铁锭、正下绿宝石（皮革×2+铁锭×1+绿宝石×1）合成或 2 绿宝石购买）：右键吹第一次把周围 `rally-radius`（默认 64）内自己的民兵拉进 RALLY（号角广播）并记下各自 `prevMode`，再吹一次全部归位恢复各自 `prevMode` 与原岗位/路线；命令 `/jh militia buy|give|order`（支持选择器或 12 格内最近自己的民兵）、菜单 `/menu militia` 提供全体远程集结（当前世界已加载自己的民兵，不限距离）/吹响归位号/购买/单人列表。② 传闻奇遇（新 `RumorManager`）：默认每 36 小时在主世界自然地形刷 1～2 处小营地（首次延迟 15 分钟、未搜刮上限 `max-active-camps` 默认 4、20 秒周期任务 O(1) 时间戳检查、只选已加载区块（后续审查修复见 2026-12-27 一行）），三类随机：流浪商队驿站（白篷货车/橙摊/营火/铜铃灯）、猎户歇脚点（A 字帐篷/原木凳/制箭台/营火）、古哨站残迹（苔石缺口矮墙/半塌木台/地面箱/熄灭营火）；选址避领地、文化村庄与出生点半径、其他营地间距、水面/岩浆/树干树冠/陡坡与世界边界；奖励直接放在原版箱子/木桶里（含安全池附魔书、2～5 绿宝石、1～3 钻石、金苹果、铁锭、1 件「行商手札 · 残页（一）～（五）」连续故事书与「商队铜铃」收藏品；故事书按营地序号 `(seq-1)%5` 循环发放，连续探索 5 处不同营地可集齐五篇连续故事，之后从头循环；PDC `miniworld:rumor_story_page` 区分；铁锭 4～8 个，金苹果 1 个，另有概率出鞍 55% / 指南针 45%）。**营地方块永不自动删除**（记录清理规则见 2026-12-27 一行），开箱由 `InventoryOpenEvent` 标 `looted`。传闻纸条用原版 `PAPER` + PDC `miniworld:rumor_note`（2 绿宝石物品购买，每日限 4 张、防重复已持线索、0.8s 防连点；入口：`/jh rumor buy`、主菜单/箱子页「传闻奇遇」、行商固定槽 slot 48/Dialog 固定按钮，不动特产随机池），右键或菜单阅读给出从当前位置算的八方位、50 格宽距离区间、朝向差（左转/右转 N°）和**非精确坐标**提示，实时更新 Lore，已搜刮提示被翻过；若全服一张未搜刮营地都没有，购买时会现场尝试生成一处再给线索。③ 持久化 `plugins/MiniWorld/rumors.yml` 原子保存；新增配置 `militia.*` 新键与顶层 `rumors:`（旧 config 有代码默认值兜底）；新增 36、37 号测试剧本与测试服 overrides，文档同步。 |

## 2026-12-23

新增「跑酷世界」：专用虚空世界、20 张原创跑酷地图（后续补充 8 张）、单人计时 / 练习 / 多人竞速；新增商店道具「建筑魔杖」。

| 提交 | 时间（北京时间） | 说明 |
|---|---|---|
| 待提交 | 2026-12-23 | 新增跑酷世界（`ParkourManager`、`ParkourMap`）：专用虚空世界 `parkour`（冒险模式、无伤害无怪物、不能破坏/放置、掉虚空回上一检查点、大厅）、12 张原创地图（`scripts/gen_parkour_maps.py` 生成 `parkour/maps/*.json` 并校验连通性，首次用到时按网格摆放）；单人计时与个人最佳、练习、多人竞速（开房、5 分钟无人开始解散、3 秒倒计时同时起跑、名次广播）；数据存 `parkour.yml` 和 `parkour-placed.yml`；主菜单「跑酷世界」（原生 Dialog 与箱子主菜单槽 44）、旧客户端聊天可点菜单、`/parkour`（别名 `/pk`）及 `list`/`play`/`race`/`start`/`leave`/`pb`/`top`/`info`/`coords` 子命令；`33-parkour` 剧本；文档 docs/02 第 23 节、docs/03、docs/04 第 10.8 节、docs/10、docs/parkour-maps.md |
| 待提交（跑酷修复与新图） | 2026-12-23 | 跑酷审计 7 项修复 + 新增 8 张原创跑酷地图（分支 `feat/parkour-more-maps`）：`ParkourManager` 在跑酷世界取消非 PHYSICAL 交互（`PlayerInteractEvent` LOWEST）、禁止起飞/二段跳（`PlayerToggleFlightEvent` 取消并清飞行，tick 每 tick 清 `allowFlight`/`flying`）、禁止末影珍珠/紫颂果传送（`PlayerTeleportEvent` 取消 `ENDER_PEARL`/`CHORUS_FRUIT`/`CONSUMABLE_EFFECT`）；tick 把没有会话、掉出地图的玩家送回大厅；新增地图原点分配跳过已有/已删地图占用的网格位置（`freeOrigin`），已有原点永不挪动；竞速名次按用时→离终点水平距离→名字/UUID 确定（`compareFinish`/`assignRanks`，同 tick 名次变化补发「名次更正」）；粒子圈改为每个标记附近有玩家才画一次（多人不重复发）；`ParkourMap.parse` 校验 palette 单字符、size 上限与 layers 形状、坐标范围，`loadMaps` 跳过重复 id；倒计时 `pinStart` 的 yaw 差按 360° 归一化（支持 180°）。新增 8 张图（入门 `sakura_steps`/`deepslate_hall`，进阶 `amethyst_corners`/`frost_bridge`/`sakura_spire`，高手 `blackstone_gauntlet`/`sky_bridge_sprint`/`night_fortress`）：四格远跳、转角单格跳、2 格高矮回廊、梯子/脚手架、史莱姆/蜂蜜/冰面组合、多段检查点；`BLOCK_CHARS` 新增 6 种原版实心方块（cherry_planks/cherry_log/deepslate_bricks/blackstone_bricks/amethyst_block/sea_lantern）；校验器新增检查点按顺序可达校验；`33-parkour` 从仓库读全部地图并检查新图 info/coords；文档 docs/02 第 23 节、docs/03、docs/04 第 10.8 节、docs/10、docs/parkour-maps.md（含联网检索与来源说明） |
| 待提交（全面排错与性能优化） | 2026-12-23 | 全面排错与性能优化（分支 `feat/parkour-audit-2026-12-23`）：修复 5 个域审计出的高/中危问题与性能热点（跑酷防作弊/会话/原点/竞速/粒子/校验；村庄保护与攻城拆块/守卫容错/民兵外观与任务扫描；插件确认防连点/配置与番茄限流/道具热路径/发货与下单与印记 rid 幂等/领地补发校验/跑酷世界道具防护；网页注册窗口与限流/`buy` 与 `grant` 全部 kind 的 rid 幂等/前端结算重试、锁屏释放、防连点、过期回写、索引与 `last_sync` 写库节流；可复现 jar、首次部署写入 `properties.txt`、测试进程信号退出判定、lock sha 复用、素材下载缓存）；docs/02/03/06/10 同步。 |
| 待提交（PR #44） | 2026-12-23 | 新增商店道具「建筑魔杖」（`build_wand`，PR #44）：商店分类「工具功能」，1 个 100 金币，Lv0 可买；底层仍是火焰棒，资源包新增自绘 16×16 魔杖贴图（`scripts/gen_item_looks.py` 的 `draw("build_wand")`，CC0，`handheld` 模型，`custom_model_data` 切换；没装资源包仍是原版火焰棒）。用法改为两角铺面：右键实心方块面选两个斜对角落点（点击面外侧相邻一格），第一次提示「已选第一个角，再右键另一个角」并记下材质，第二次把两落点确定的平面（水平面、竖直墙、同轴直线）铺满，材质取先点的那种方块；一次最多 64 块（按所选矩形格数算，含已有方块），超过提示；两角须同世界、同平面且不同位置，否则提示；待选 30 秒过期，右键空气不处理；只替换空气/液体、不覆盖已有方块，跳过已有方块和领地拒绝；黑名单/重力/非实心方块和整个面没有空位时提示，后者不扣背包并重置冷却；生存按实际放置数扣背包（没有同种方块提示「背包里没有这种方块」），不够铺到用完为止，创造不消耗；每格发模拟 `BlockPlaceEvent` 走领地/放置权限检查；冷却 0.5 秒。购买链路：`give` 事件物品 `build_wand`，`JiangHu.give` 优先识别 `MoonItems.DEFS`（池 7 = 商店道具）并调 `MoonItems.give`，`ShopGui.iconOf` 用 `Def.mat()` 显示图标。34 号剧本重写（商店购买、两角水平面/竖直墙、材质取第一角、跳过障碍、背包不足、64 上限、面积超限拒绝、非共面拒绝、无方块/无空位提示）；12 号截图剧本新增 `c048-build-wand`，10 号剧本加入资源包内 build_wand 贴图/模型断言；因改资源包需跑 full 并看截图；文档 docs/02 第 24 节、docs/03、docs/04、docs/08、docs/10。 |

| 待提交（跑酷链接导入） | 2026-12-23 | 跑酷地图链接导入（分支 `feat/parkour-link-import`）：`plugins/MiniWorld/parkour/links.txt`（自动创建中文注释模板，每行直接下载链接，可写 `链接 \| 名字 \| 难度`，只支持 http/https）由 `ParkourImporter` 异步扫描（启用约 2 秒后首扫、之后每 10 秒看文件指纹；`HttpClient` 连接 15 秒/请求 30 秒/最多 5 次重定向/流式上限 8 MiB/支持 gzip；失败行文件不变不自动重试，手动 `linkscan`/`mapretry` 或改文件才重试），状态写 `plugins/MiniWorld/parkour/links-state.yml`（done/draft/error、中文原因、警告、指纹），成功/失败通知在线管理员；按内容识别跑酷地图 JSON、Sponge v3/v2 `.schem`、原版结构 `.nbt`、Litematica `.litematic`（`ParkourFormats`+`ParkourNbt`：严格边界/32 MiB 解压上限防炸弹、Litematica 多区域负尺寸跨 long 位打包），统一转跑酷地图 JSON（裁空边、BMP 单 char 调色板、方块状态 `Bukkit.createBlockData` 校验、危险方块/液体/含水清成空气并计数警告、`structure_void` 变空气、实体/方块实体丢弃、未知方块列前 5 个拒绝、上限 120×200×120 且非空气方块最多 200000，内置生成器仍是 48×40×48）；JSON 链接直接存 `parkour/maps/<id>.json` 并立刻可玩（id 冲突 `_2`/`_3`、链接名字难度覆盖），方块文件成草稿 `imp_<sha256 前 8>` 存 `parkour/drafts/<id>.json`（玩家不可见、自动选网格原点并清包围盒后摆放、世界重建重放）；`ParkourEditor` 管理员设置在 `菜单 → 管理员 → 世界 → 跑酷地图…`（`MenuGui.openAdminParkour/Draft/Map`）或命令 `mapedit/mapset start|cp|finish/mapsave/mapcancel/mapdelete/mapretry/linkscan`：快捷栏 0–5 工具右键脚下设起点/检查点/终点、栈式撤销、非法位置中文报错、保存需起点终点、取消二次确认清方块/原点/草稿、删除导入地图清方块/原点/文件/成绩且有人玩时拒绝、内置图不能编辑删除，编辑中关管理模式/离开世界/下线/停用自动退出并恢复物品/位置/模式/飞行；`ParkourMap.parse` 严格校验（内置图也走严格校验；3 张新图误写的 `minecraft:blackstone_bricks` 改为真实方块 `minecraft:polished_blackstone_bricks` 并重新生成，不再保留宽松分支），`placeLayers` 显式状态不被梯子/脚手架自动修正覆盖；新增剧本 `35-parkour-import`（本地 http 服务器 + `_parkour-fixtures.mjs`）并回归 33；文档 docs/02 第 23 节、docs/03、docs/04 第 10.8 节、docs/06、docs/10、docs/parkour-maps.md 同步。导入的地图只存服务器数据目录，不进仓库；只导入自己做的或已授权的地图。 审查修复（合并前）：① 方块转换裁边后顶部自动补一层空气（原始高度 200 层报「地图太高…最高只能 199 层」），单层平图可设起终点；② done/draft 已存在时手动 `mapretry`/GUI 点击被挡回不重复下载；③ 下载 body 读取加 30 秒看门狗硬超时（测试属性缩短，发响应头后卡住报「下载超时」）；④ 删除地图/取消草稿把链接状态改 error「地图已删除/草稿已取消，可点一下重新导入」，正常 10 秒轮询不自动重下失效行，改动/`linkscan` 或手动重试可重新导入；⑤ 编辑器 `startEdit` 先退出跑酷回玩之前位置再记编辑前状态，保存/取消/关管理模式回玩之前位置和模式并恢复选中槽位；⑥ 删除导入地图先删文件再清世界/原点/内存/记录/标记；⑦ 模板与文档改为 JSON 必须带起终点直接可玩、纯方块文件才变草稿；⑧ Sponge varint 第 6 字节前拒绝（「数字太长」）；⑨ JSON 字段错误/非法 Content-Length/调色板耗尽/Litematica 极端负尺寸统一中文报错，异步异常不向玩家暴露 Java 类名；⑩ 格式错误行名字回退原行不显示 null、取消草稿不踢编辑别的图的管理员、`requireAdmin` 用 `AdminMode.active(sender)`（控制台可 `linkscan`/`mapretry`/`mapdelete`）；测试 35 补单层平图、body 超时、畸形 varint、坏字段、极端 litematic、非法 Content-Length、重试保护、失效状态重导、已有地图重设起终点保留元数据、先玩再编辑回原位置、控制台命令、失败兜底清理，`t.cleanup`/测试服 `downloadTimeoutMs` 与文档同步；生产若修复前已摆过 3 张黑石图需删 `parkour/` 世界或 `parkour-placed.yml` 对应行重摆。 |
## 2026-12-24

| （民兵走路卡顿修复 PR） | 2026-12-24 | 民兵外观位置/朝向恢复每 tick 跟随（移动 >0.01 格/转向 >0.5° 即同步，直读坐标减少分配），铭牌与装备比对移到每 4 tick 一次、隐藏本体每 20 tick 一次；巡逻改为到达岗位后休息、同一岗位有路径时不重复 moveTo、连续 3 次失败才退回据点，并开启开门/过门；修复 `09e4e5f8` 把外观同步降到 5 tick + 0.2 格阈值导致的走路一顿一顿和巡逻重寻路/折返；docs/06 #124/#125 同步；本地 `sh scripts/test/run.sh quick 28` 通过（通过 3 · 失败 0，3.9 分钟，含巡逻跟随、外观同步、装备/铭牌同步、区块重载恢复等断言） |

## 2026-12-25

| （第二轮整体优化 PR） | 2026-12-25 | 第二轮整体优化（分支 `feat/overall-opt-round2`）：① 网页 Worker 降负载与容错：`ackEvents` 去重过滤正整数 id 后按 500 分片用 `json_each` 批量 UPDATE（`/api/server/ack` 与 `/api/server/sync` 共用，修复 `sync` 的 `body.acks` 传数字/对象时抛异常导致整轮 500）；`profile(uuid, withClaim, p, pre)` 支持预取 `today`/`running`，`sync` 各用 1 条批量 SQL 替代每人 2 条查询；`admins()` 实例内缓存并在写 meta 处同步刷新、`maintain()` 缓存 `_maintainedAt` 未过期不查库；`players.admin` 目标集合签名 `opsSig` 未变跳过全表 UPDATE；② 部署下载防慢流卡死：`deploy.sh` curl 加 `--speed-limit 20480 --speed-time 25`（连续 25 秒低于 20 KB/s 断开换源）并把 `--retry-max-time` 从 1200 收紧到 360（保留 `--max-time 900`；`start.sh` 未改无需重贴面板启动脚本）；③ 插件内存缓增清理：`Twilight` 新增 `PlayerQuitEvent` 清理 `lastUse`/`lastWarn`/`pending` 且 `pending.add` 同步异常兜底移除、回程门失败提示仅对在线玩家；`Gameplay.lastBar` 在 `flushCoins` 中清掉 >60 秒条目；`VillageManager.attackCooldown` 每分钟清过期项并在删/重置村庄时清对应 key；④ 周期任务热路径减分配：`VillageManager` 村庄发现先跳过已发现村庄、批量复用半径平方与玩家坐标/世界；`VillageQuests.tick` 无进行中任务时不分配快照/查村庄、`atTarget` 直读坐标；`ParkourManager.tick` 空跑酷世界/无会话不分配快照、`particles` 直读坐标；⑤ 测试与文档：11 号新增 `sync.acks` 容错/批量确认、`admins` 缓存刷新与 `o.op` 同步断言，01 号 curl 静态断言更新；docs/01、docs/03、docs/06（#106 更新、#137–#139）、docs/10 同步；本地 `gradle build -x test` 通过，本地 `sh scripts/test/run.sh quick 01- 04- 11-web 16- 22- 23- 30- 31- 32- 33-` 通过 12 · 失败 0 · 跳过 0（14.6 分钟，含 00-compile/00-startup 与 10 个相关回归剧本） |

## 2026-12-28

新增「口渴值与理智值」：生存/冒险在线口渴缓慢下降、喝水恢复，理智随连续清醒和受伤下降、低理智头晕；记分板 HUD 追加两行（独立字体图标 + 无资源包纯文字回退）；死亡重生回满口渴/理智并保留死亡时饥饿三值。同日新增「匠造台」（`ToolForge`）：用材料和部件拼出自己属性的镐、剑、斧、锹。

| 提交 | 时间（北京时间） | 说明 |
|---|---|---|
| 待提交（口渴值与理智值） | 2026-12-28 | 新增 `Vitals`（分支 `feat/thirst-sanity`）：口渴 0–100 生存/冒险在线每 60 秒 -1，水瓶 +30 / 水桶 +40 喝完变空桶 / 水边空手 +15，共用 1.5 秒冷却，口渴 0 每 4 秒扣 1 血且不扣理智；理智 0–100 连续清醒超 2 小时后每 60 秒 -1，实际受伤 -4（2 秒冷却，尊重取消、`MoonItems.checking`、口渴自伤、创造/旁观），低于 30 时反胃+缓慢并让自然回血（REGEN/SATIATED）×0.5，恢复后自然过期不删玩家已有同名效果；真正睡过一晚（`ClockTimeSkipEvent` NIGHT_SKIP，只对正在睡觉的玩家）回满理智、口渴 +20、清零清醒；死亡重生回满口渴/理智并清零清醒，生存/冒险死亡时的饥饿三值下一 tick 原样恢复（内存 Map 24 小时 TTL，死亡界面退出重进仍生效，创造/旁观/跑酷/每日复活兼容）；玩家 PDC 存 `miniworld:thirst`/`sanity`/`awake_seconds`；记分板 HUD 末尾两行（=10 个图标 + 数值，无网页缓存也显示），`gen_item_looks.py` 生成独立字体 `assets/jianghu/font/hud.json` + 4 张自绘 CC0 图标（PUA `\uE100`–`\uE103`，`chars` 为字符串数组，不覆盖默认字体），无资源包/拒绝包回退纯文字；口渴已满时喝水提示「你现在不渴」且不消耗水瓶/水桶；`/jh vitals` 查询；新增 38 号剧本并扩展 10 号资源包字体/回退检查，测试利用 `server-overrides.txt` 加速口渴/理智间隔，`BASE_VERSION` 升到 6；文档 02/03/04/05/06/08/10 同步。 |

| 待提交（匠造台） | 2026-12-28 | 新增「匠造台」（分支 `feat/mini-tinkers`，仿匠魂 Tinkers' Construct 的简化工具锻造）：`ToolForge`（`JiangHu.toolForge`，注册监听）；7 种材料（木/石/铜/铁/金/钻石/下界合金）、6 种部件（镐头 3 / 剑刃 2 / 斧头 3 / 锹头 1 / 手柄 1 / 绑定结 1）、4 种工具（镐 `atk×0.75 spd1.2` / 剑 `1.0 spd1.6` / 斧 `1.25 spd0.9` / 锹 `0.75 spd1.0`）；耐久、挖掘速度、攻击伤害按三件部件加权与倍率平均计算（铁镐 = 252），攻击速度取工具固定值，强化取三件不重复特性（铁→加固 I 耐久 ×1.25、下界合金→防火）；部件底座幻翼膜、工具底座按头材料取原版工具，用 Paper 数据组件写 `MAX_DAMAGE`/`ATTRIBUTE_MODIFIERS`/`TOOL`/`fireproof` 并隐藏属性提示；箱子界面（主页/做部件/材料图鉴/选工具→选头→选柄→选绑定结→确认组装）；入口主菜单「匠造台」（Dialog + 箱子槽 45）与 `/zao`（别名 `/匠造`）；资源包新增 42 张部件图标和 4 类工具 × 7 头 × 7 柄 = 196 个三层工具模型（`scripts/tinkers_looks.py` + `gen_item_looks.py`，CC0 自绘）；新增剧本 `39-tinkers`，更新 `10-resource-pack`、`12-client-screens`（full 新增 `c049-tinkers-items`、`c05b/c05c/c05d` 匠造台截图）、`18-dialog-menus` 与 `/uitest tinkers hand|open|givepart|givetool`；本地 quick（39-tinkers、10-resource-pack、18-dialog-menus、03-menu）通过，CI full 通过（4 张新截图逐张看过，无缺贴图）；下界合金耐久由 780 调到 1015（全下界合金耐久 2030 ≈ 原版 2031）。 |
| 待提交（部署测速选源） | 2026-12-29 | `deploy.sh` 下载 GitHub 文件前先对 直连 / gh-proxy.com / ghfast.top 各发 256KB Range 请求并发测速（`--connect-timeout 4 --max-time 6`，每源最多等 6 秒），按速度从快到慢依次下载，测不出或失败时按 直连 → gh-proxy.com → ghfast.top 兜底（替换原来写死的 ghfast.top 优先顺序；12-29 ghfast.top 已经连不上，导致下载新插件 `jianghu.jar` 时卡住最长 15 分钟）；wget 分支保持原顺序；01 剧本补静态断言，docs/01、docs/06 同步；本地临时目录用真实插件地址实测：测速+下载+校验安装约 3.4 秒 |
## 2026-12-29

新增「村公所」（星露谷风格）：收集包、出货箱、每日求助和村长的好感。

| 提交 | 时间（北京时间） | 说明 |
|---|---|---|
| 待提交（村公所） | 2026-12-29 | 新增 `VillageHall`（分支 `feat/stardew-v1`，`JiangHu.villageHall`，注册监听，`/cun` 别名 `/村公所`，主菜单原生 Dialog 按钮和箱子槽 46 讲台入口）：5 个收集包（农夫 20 / 渔夫 25 / 矿工 25 / 采集 15 / 厨师 25 金币，4 项材料逐项提交，完成广播 + 好感 +1）、出货箱 20 项收购（左键 1 份/Shift 全部，每日 10 金币上限，北京时间 0 点重置）、每日求助 8 项池按 `todayEpochDay % 8` 取当天项（好感 +1 + 2/3 金币）、好感 0~10 五档称谓和 10 心回礼（50 金币 + 金苹果）；数据存 `villagehall.yml`（原子写、容错读、无 PDC），发金币统一走 `VillageTrades.grantCoins`；`VillageGui.label` 补 23 个材料中文名；`/uitest stardew info|open|help|hearts|reset`；测试 `40-stardew`（已过 quick）和 `18-dialog-menus` 主菜单加「村公所」；`12-client-screens` 加 `c05e-villagehall`/`c05f-villagehall-ship` 两张 full 截图（full 待 CI 跑）。不新增资源包文件。 |
| 待提交（启动脚本测速选源） | 2026-12-29 | `start.sh` 拉仓库归档前也像 `deploy.sh` 一样先对 直连 / gh-proxy.com / ghfast.top 各发 256KB Range 请求并发测速（`--connect-timeout 4 --max-time 6`，每源最多 6 秒），按速度从快到慢依次下载，测不出或失败按 直连 → gh-proxy.com → ghfast.top 兜底（原来写死 直连 → ghfast.top → gh-proxy.com 串行：12-29 ghfast.top 已连不上、直连卡慢流时要白等好几分钟才轮到 gh-proxy，面板日志停在「[启动] 拉取仓库 直连...」；wget 分支保持固定顺序）；curl 超时收紧为 `--max-time 120 --retry-max-time 180` 并加慢流断开 `--speed-limit 20480 --speed-time 25`；01 剧本静态断言同步，docs/01、docs/06 同步；改的是 `start.sh`，面板里粘贴的脚本需要用户重新粘贴一次才生效 |

## 怎么更新这个文件

每次推送功能性提交后，在对应日期下加一行：`| 提交号 | 时间 | 一句话 |`。一天的大方向写在表格上面一句话里。
