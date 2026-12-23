# 06 踩坑与经验

每条：现象 → 原因 → 现在的处理 → 以后注意什么。

## 部署 / 面板

1. **面板脚本报 `[[: not found`**
   面板用 dash 执行 `sh`。只写 POSIX：`[ ]`、`case`、`printf`；不要 `[[ ]]`、数组、`echo -e`、`source`（用 `.`）、`$'...'`。改完可用 `dash -n deploy.sh` 或 `sh -n` 做语法检查。
2. **root 用户警告**
   「YOU ARE RUNNING THIS SERVER AS AN ADMINISTRATIVE OR ROOT USER」——面板容器就是 root，改不了，忽略。
3. **连不上 Minecraft Services / GitHub / 插件更新检查超时**
   国内网络常态：`discovery.minecraftservices.com` 连不上（会重试，玩家能进就没事）；SkinsRestorer 更新检查超时；Essentials 更新检查已用补丁关掉；MCGUI、BetterModel 的更新检查/遥测在仓库配置里关掉了。新加的插件也尽量关掉联网检查。
4. **插件下载失败**
   Modrinth 等原站在面板上偶尔连不上（12-18 第一次开服 magnetic、simplebackpack 就失败了）→ Actions 每次把非 GitHub 的 jar 备份到 Release `plugins-mirror`，`deploy.sh` 原站失败时改下备份（GitHub 地址再走 ghfast.top / gh-proxy.com 加速）。都失败就保留旧版，没有旧版就这次不装。
5. **新插件要重启两次**
   第一次装插件、插件生成默认配置；`patches.txt` 只改已存在的文件，所以第二次重启补丁才生效。新世界的 `properties.txt` 同理。
6. **`resolve.py` 查询失败会沿用旧 lock 行（2026-12-20 已修）**
   以前某个插件暂时没有当前 `MC_VERSION` 的版本（或 API 出错）→ 不写进 lock → 下次开服 `deploy.sh` 会**删掉已装的 jar**。现在查询失败、限流、网络异常、暂时找不到可用版本时，会读旧 `plugins.lock`，按目标路径保留旧行并在 stderr 和 `build-out/problems.txt` 告警；只有 `plugins.txt` 里删掉的插件才从 lock 移除；全新插件没有旧行时跳过（不写坏 lock）。升级 `MC_VERSION` 前仍要逐个核对兼容性，Actions 日志里的告警要当回事。
7. **Jenkins（EssentialsX）不按版本过滤**：取最新成功构建。目前 26.3 正常，换版本时要自己确认。
8. **自定义插件重新编译后服务器没更新**（12-18 修过）
   以前只按下载地址判断，`custom-latest` 地址不变 → 改成按「地址 + sha256」判断。
9. **推送冲突**
   Actions 会自动往 main 推「自动更新插件版本」，Agent 推送前必须 `git pull --rebase`。
10. **`/tmp` 会被清空**（Hark 沙箱）
    之前放在 `/tmp` 的仓库副本、JDK、Gradle 被清过。长期用的东西放工作区目录；每次开工先确认工具还在。
11. **沙箱是 aarch64**：JDK 要下 aarch64 版（Temurin），x64 的跑不起来。
12. **Gradle 首次构建要下载依赖**，可能超过 2 分钟的命令时限——分步跑或放后台。

## 正版验证 / 离线模式 / 白名单 / OP

13. **离线模式 UUID 和正版 UUID 不同**
    正式服现在是正版验证（`online-mode=true`），玩家 UUID 是 Mojang 正版 UUID；测试服仍强制 `online-mode=false`（离线机器人）。离线模式 UUID = `md5("OfflinePlayer:名字")`（第 3 版 UUID，**名字区分大小写**），和正版 UUID 不同。离线模式下控制台 `whitelist add`、`op` 会去查正版 UUID，写进去的是正版 UUID → 人进不来、OP 不生效；处理：`deploy.sh` 离线分支按名字算离线 UUID 合并白名单，`WhitelistFix` 在命令后和每分钟把 whitelist.json 改成离线 UUID 并 reload，把内存里的 OP 记录换成离线 UUID（不改 ops.json 文件，改文件要重启）。正版模式下 `deploy.sh` 跳过离线合并，`WhitelistFix` 反过来按 Mojang 正版 UUID 同步白名单（见 #66）。
14. **LuckPerms 里有旧 UUID 的记录**
    切离线模式后，LuckPerms 会提示某玩家从旧 UUID 切到新 UUID（日志里看到过 aleusive），是数据迁移提醒，可忽略。现在模式切换时 `UuidSync` 会自动迁移 `yaml-storage/users/<旧UUID>.yml`（同 #15）；若仍有漏掉的用户文件或没走 deploy 切换，等级分组由插件进服时按网页等级补回（`JiangHu.heal`）。正版模式下同理：如果 LuckPerms 用户文件还是以前离线 UUID 的，正版 UUID 会提示换 UUID，等级分组同样由 `heal()` 按网页等级补回。
15. **切换离线/正版后背包、家、领地、Essentials 余额「丢了」**
    这些按 UUID 存，离线 UUID 和正版 UUID 是两份数据。现在开服前 `deploy.sh` 会自动调用插件 jar 里的 `UuidSync` 同步：每次模式切换（离线↔正版）按「切换前生效一侧 → 切换后生效一侧」同步；判断切换同时看 `server.properties` 旧 `online-mode` 和 `.deploy/uuid-sync.state` 的 `last_mode`，上次同步中断或 `prev=unknown` 时也能补完。同模式重启不覆盖；无有效 state 且当前正版模式时走首次安全补救：只按逐玩家可靠时间比较（世界玩家文件、Essentials userdata mtime 与真实 `timestamps.logout`/`timestamps.login` 毫秒时间戳、兼容旧顶层 `lastLogoff`、LuckPerms、GP PlayerData、SimpleBackpack 背包和 `.overflow.yml`、AuraSkills；共享的 revives/world-events/twilight/AxGraves/teams/ClaimData 只判断有没有数据，不算整文件 mtime；每侧取该玩家各可靠文件里最新的时间聚合比较，不是每个模块分别比较），仅离线侧有数据且比正版侧对应数据新（或正版侧没有对应数据）才同步，正版侧较新/无法判断保留现状。**第六轮改为按玩家名前向记录**：`.deploy/uuid-sync.state` 的 `pending_records=` 为权威数据，每个名字单独存来源侧、是否普通 pending/已决定补救/首次补救待映射、`pending_since`、started、目标侧时间戳与目标内容指纹；旧格式字段兼容读并派生写回，旧 state 无 `pending_records` 时也能合成记录（旧 `pending_continue_names` 作为旧版中断续完记录续完一次并记新指纹，旧 `rescue_names` 保留 `pending_since`/目标戳；`pending_target_stamps=-1` 表示目标当时不存在，仍不存在时继续，`0` 在普通重试与完整切换都退回时间兜底；旧桶级派生字段（`pending_continue_names`、`pending_rescue`、`stamps` 丢 -1、started、alt 合并 since 取 max）只用于旧/损坏 state，可能有损）。完整切换在解析身份/查 Mojang 之前先写旧侧 `last_mode` 标记，pending 重试不改 `last_mode`。复制前先落盘检查点；每个目标文件原子替换前先写 `pending_write=`（本次写完成后的预期指纹；多条用 `;` 拼在一行，读取逐条校验，坏一条不丢其他条），写入后再更新目标内容指纹并写状态，`Migrator` 每尝试一个模块（包括失败导致的部分写入）也会更新一次，因此单个文件写到一半被强杀后下次能认出自己的部分写入并续完；指纹分整文件/本人/共享三段：逐玩家文件和 `revives.yml`/`spirits.yml` 玩家块归本人段；`world-events.yml`/`twilight-portals.yml`/`AxGraves/data.json`/`teams.yml`/`ClaimData` 中该玩家 UUID 所在整份文件掩码后归共享段（`maskOtherUuids` 同时掩码 36 位带连字符和 32 位无连字符的其他玩家 UUID，保留本人 UUID 任一写法；同模板替换其他玩家 UUID 可能被掩码掩盖，属已接受限制）。本人指纹变化才说明目标侧玩家又改过，保留目标并移出名单；只有共享段变化（可能是其他玩家刷墓/改领地/每日事件推进等非本人改动）或旧记录只有整文件指纹、分不出改动来源时，保留目标并**保留 pending 冲突记录**，日志 `共享文件在待重试后已有变化…保留待重试记录…`，不误删 pending 导致后续反向切换覆盖待同步侧，也不落回普通全量切换，需人工核对或 `--force-rescue`。共享文件-only 玩家也有内容指纹，不再记 0 哨兵。普通 pending 重试、已确认继续名字、已决定补救名字、完整切换中来自源侧的旧 pending/rescue 名单在复制前都比对目标指纹：内容仍是上次自己写入的检查点（即使 mtime 变新）就续完，本人数据在自己写入后又变化（玩家又玩过）就保留较新目标并日志（`pending 重试保留…` / `完整切换保留…`），不会出现“继续名单/桶级 pending_rescue 绕过保护”或“补救与普通失败混在同一桶导致误判丢失”。旧 state 没有指纹时按兼容规则处理：旧 `pending_continue_names`（无指纹 started）按旧语义续完一次并记录新指纹，**这一次会跳过目标指纹保护**（仅旧版中断状态兼容）；`pending_target_stamps=-1` 目标仍不存在时继续、出现则保留；`0` 在普通重试与完整切换都退回时间兜底；旧 `rescue_names` 用保留的 `pending_since`/目标戳参与保护；其余看 `pending_since`、基线或无基线时源/目标可靠时间比较。DB-only 玩家（只有 GSit SQLite/CoreProtect DuckDB 数据）的内容指纹不读数据库，数据库变化不会触发目标指纹保护，只能靠时间/基线规则。指纹缓存按 path+mtime+size+fileKey 命中，目标文件写入后失效；同一次运行内重复计算共享文件/ClaimData 时只读一次并复用按玩家掩码哈希，避免每模块重复读盘。反向切换时若名单来源侧正好是本次目标侧，跳过名单里的玩家、其他玩家照常切换，名单和 `pending_source` 在标记与完成状态里都保留；同模式启动且名单来源侧=当前模式也只保留等待下次切换；来源侧=本次源侧的名单（含 `rescue_names`）同样在完整切换前检查目标变化，较新则保留。首次补救待映射名字补齐映射后仍按首次补救时间比较规则，不会盲覆盖正版。缺 Mojang 正版 UUID 的名字记 pending 下次开服重试（每次最多成功在线解析 3 个；HTTP 404 明确无账号不占额度并缓存 24 小时，已解析映射同样缓存 24 小时过期、缓存最多 500 条，持久缓存到 `.deploy/uuid-sync-mojang-cache`、命中不占额度；超时/5xx 暂时失败最多容忍 6 次并把失败名字缓存 5 分钟；每次总 HTTP 请求上限 12；连接 3 秒/请求 4 秒超时）；完整切换/`--force-rescue` 把 state 里的待重试/补救名字补进身份簿，两者同开时提示 `--force-rescue` 被忽略；备份成功后才登记 done，同内容文件不计迁移改动（AuraSkills 同内容也不置 `migratedAny`/不清 Essentials 缓存）；SQLite/DuckDB 的 `changes` 只在 commit 成功后计数；`deploy.sh` 用 `sort -V` 选最新 JDBC jar，同名多个正版 UUID 时警告跳过；大小写变体按有数据的离线侧消歧，带 BOM 的 AuraSkills/revives.yml 也能处理。覆盖目标前把目标原文件备份到 `.deploy/uuid-sync-backup/<时间>/`；注意**源数据并非所有模块都只读**（GP ClaimData、MiniWorld yml、world-events/twilight/AxGraves/teams 原地改文本；GSit/CoreProtect 原地 UPDATE/DELETE；Essentials 缓存备份后删除），备份目录含回滚状态快照 `uuid-sync.state.bak` 和存在的数据库 `-wal`/`-shm`/`-journal`（SQLite 回滚日志）/`.wal` 伴随文件，**只备份原本存在且被覆盖/修改的文件，同步新建的目标文件不在备份里**；恢复步骤：停服 → 将备份目录里除 `uuid-sync.state.bak` 外的文件按原相对路径拷回服务器根目录 → 手动清理同步新建的目标侧文件 → 把 `uuid-sync.state.bak` 复制覆盖 `.deploy/uuid-sync.state` → 重启；手动强制补救用 `--force-rescue`（先确认无服务器进程，用面板 JDK 绝对路径如 `/usr/bin/jdk/jdk-25*/bin/java`，命令见 docs/02 §12）。程序异常会打印 `!!!!!!!! 同步过程出错…` 醒目警告和堆栈，仍退出 0 不阻断开服，但可能留下检查点状态，修复后请先备份再同模式启动续完。切换方法是合并后等 Actions 自动编译并更新 `plugins.lock`（新 jar 才带 `UuidSync`），关服后改 `properties.txt` 的 `online-mode` 再重启一次（不要直接改 `server.properties`，否则 deploy 读不到旧模式）；首次切换前建议停服确认 backup；详见 docs/02 §12。网页数据（专注时长、等级、金币）仍按名字自动迁移（`worker.js ensurePlayer`）；插件 `heal()` 仍会补回 LuckPerms 等级分组和升级送的领地格（`claim_synced`）。
16. **OP 默认拥有所有权限，导致误以为等级特权生效了**
    用户（当时是 OP）发现自己能一斧砍树，其实 Timber 要 Lv12 的 `timber.capitate`。所以**测试等级特权时不要用 OP 账号**；这也是改成「管理模式」的起因之一。
17. **deop 之后又被加回 OP**（12-19 下午出现）
    当时 admins.txt 的人会被自动补 OP。用户明确反对（「我要自己玩」）。现在：插件**绝不自动加 OP**；deop 会按名字把同名的 OP 记录（含离线 UUID）全撤掉。以后不要再加任何「自动给 OP」的逻辑。

## 界面

> 2026-12-20 起主菜单已改为 Paper 原生 Dialog，MCGUI 与 `WebGui` 已从默认部署移除；下面涉及 MCGUI 地图界面、`WebGui` 点击模拟和资源包页面的条目仅作历史记录。当前密集列表使用原版箱子界面，输入框使用 `ShopDialogs`。


18. **管理页点「创造」无效，飞行也被关**（12-19 用机器人复现）
    MCGUI 打开界面时把玩家切成冒险模式并记下原模式，关界面时切回「打开前的模式」→ 在界面开着时执行的 `/gamemode` 会被改回去，切模式又顺带关掉了飞行。处理：改自己模式/飞行/隐身的按钮用 `cmd:`（先关界面，3 tick 后执行，`WebGui.selfState` 也会自动识别）；打开界面前记下飞行状态，关掉后补回来（`rememberFlight/restoreFlight`，关管理模式时 `forgetFlight`）。**新加的这类按钮照这个做。**
19. **MCGUI 页面能往下滚**（0.9.2 起支持 `overflow` + 滚动，滚轮或 W/S）：`.body` 是 flex + `overflow:auto`，长列表（领地、在线玩家、管理玩家、暮色说明）直接滚动展示，不再截断；商店每页 40 件 + 固定购买栏/分类，商品区 `.itemscroll` 单独滚。管理页仍分 6 个标签只是方便找。别再用「以为不能滚」做截断。
20. **Windows 上长名字把按钮挤出界面**（mac 正常）：商店改成「点选商品 + 底部购买栏」，名字允许换行；每页 40 件（可滚）。菜单 tile 的标题/小字统一单行省略（`white-space:nowrap; text-overflow:ellipsis`），新按钮文案别超过 100px（约 8 个汉字）。
    **另外**：`ui:overlay` 加 `blur` 很贵（整屏模糊是 MCGUI 最耗的性能项），面板几乎不透明所以只用半透明遮罩；`armed` 二次确认存时间戳 10 秒自动过期；`adm:*` 的重置统一走 `confirm|reset-<玩家>|...`，避免和 `sensitive()` 的通用确认互相覆盖。
21. **中文**：MCGUI 渲染中文需要字体，插件内置 Noto Sans SC 子集，开服复制到 `pages/jh/fonts/`。新加的生僻字可能不在子集里（未核实子集范围）。
22. **开着光影看不到菜单**：MCGUI 的限制，配置里写了中文提示「请先关掉光影（Iris 按 K）」。
23. **G 键不能直接开完整菜单**：原版快捷操作键必须先弹一个对话框，所以对话框里放了「打开菜单」和几个常用按钮；直接开菜单用 Shift+F。
24. **传送请求看不到**：Essentials 只在聊天栏说一句，开着菜单或聊天多时看不到 → 插件监听 `TPARequestEvent` 弹标题 + 音效 + 可点按钮，菜单里也提示。菜单发送请求时以前不管成败都提示「已请求」，现在失败会关菜单让玩家看到原因。

**记分板 HUD（12-20 新增）**：用 Paper 原生侧边栏记分板（`ScoreboardHud`，每玩家独立 Scoreboard），每行用 1.20.3+ 的 `Score.customName` 写组件，`NumberFormat.blank()` 隐藏右侧红字分数，不依赖资源包/TAB/PlaceholderAPI；`hud.enabled` 代码里缺省按 true（旧 `config.yml` 没有这一项也生效）。今日复活/番茄数从 `ReviveManager.hudCounts` 取（只读快照，跨日按重置后数值显示，不写 `revives.yml`，清零和提示仍归 `checkDayRollover`/登录/同步）。HUD 读网页缓存字段时一律给默认值或跳过，`tickAll` 逐玩家 try/catch（同一错误 60 秒最多记一次日志），避免网页字段异常把同步事件处理带崩。世界事件关闭（`world-events.enabled: false`）时该行显示「世界事件 已关闭」，不要显示「下次 0 天后」。TAB 的记分板功能默认关着，不要同时开 TAB 侧边栏（会抢玩家 Scoreboard）；TAB 的队伍/头顶前缀走独立发包，20 号剧本会检查替换记分板后队伍仍在；如果以后要开 TAB 侧边栏，先把 `hud.enabled` 关掉。

## 玩法实现

25. **凋零血量 1024 上限**：原版 `max_health` 上限 1024，月相凋零 ×20 会被截断 → 改为「受到的伤害 ÷ 倍数」（`MoonWither.onHurt`）。首领血量直接 `min(1024, ...)`。以后要做超高血量 Boss 都用除伤害的办法。
26. **月相凋零模型没做**：原版凋零没有开放授权的模型/贴图可改，暮色森林里也没有对应的凋零模型，要从头画；而且资源包换凋零外观会影响所有凋零（除非也用 BetterModel 套在指定实体上）。目前保持原版外观。
27. **EssentialsSpawn 把重生点改到出生点**：`respawn-at-home=false` 时它会覆盖床/重生锚 → 插件 LOWEST 记下、HIGHEST 改回（`Gameplay.onRespawnEarly/Late`）。
28. **GriefPrevention 放弃领地的坑**：不站在领地里、带子领地（要 `abandontoplevelclaim`）、放弃全部要再加 `confirm`，失败原因只在聊天栏 → 菜单的放弃按钮先自己判断再执行并直接提示。
28b. **没有领地的新玩家第一次放箱子会被自动圈地**（2026-12-20 用户报告「放箱子莫名其妙变成领地」）：GriefPrevention 默认 `AutomaticNewPlayerClaimsRadius: 4`，玩家没有任何领地时第一次放箱子会在周围自动创建领地。处理：`patches.txt` 把该项改成 `-1` 关闭（重启生效）；之前已经自动圈出来的领地要本人站进去在菜单「我的领地 → 放弃脚下这块」或 `/abandonclaim` 放弃。18 号剧本加了「放弃全部后放箱子仍是 0 块领地」的回归检查。
28c. **领地名清理的边界**：菜单「我的领地」放弃脚下/全部领地时会按 GriefPrevention 领地 id 清掉 `plugins/MiniWorld/claim-names.yml` 里的名字（18 号剧本有断言）；玩家直接在聊天栏打 `/abandonclaim`、`/abandontoplevelclaim`、`/abandonallclaims` 放弃的领地不会立刻清（没有额外监听 GP 事件）。GP 领地 id 递增不复用，残留条目不会套到新领地上，只是在文件里留着旧名字。
29. **ClaimFly 会拦全图飞行**：它对所有玩家起飞都做领地检查 → 停用，领地飞行自己做（`flyGuard`）。
30. **Essentials 回血冷却**：收金币后还被 60 秒冷却拦住 → 补丁把 `heal-cooldown` 改成 0。
31. **打怪金币太多**：最初 2–300/只、每天 300，用户批评 → 普通怪平均 0.2、每天 20（专注 1 小时 = 24 金币，打怪只是零花）。
32. **背包满了商城发货丢地上** → 先预判能否放下（`canFit`），放不下就不确认事件，空出位置自动补发。
33. **离线玩家的网页订单堵住队列**：事件每次最多返回 100 条 → 在线玩家的事件优先。
34. **附魔书图标 404**：`build_worker.py` 把 `book:*` 当 id，图标地址变成 `/icons/book:...png` → id 统一用 `enchanted_book`，`key` 保留 `book:<附魔>:<等级>`。Safari 会缓存 404 → 图标和配置地址加版本号。
35. **番茄跨天**：关页面第二天才结算会算错日期 → 按计划结束时刻记日期。
36. **删档后网页拒绝新密钥**：网页只认第一个注册的密钥 → 网页管理页加「重置服务器密钥」，插件 403 时每分钟自动重新注册一次；进服自动补回等级分组和领地格。
37. **CoreProtect / LogBlock**：12-19 日志检查时看到 LogBlock 相关提示，判断为可忽略（具体是哪个插件打的未细查，推测是某插件在探测方块日志插件）。我们用的是 CoreProtect，管理菜单「查方块记录」= `co i`，回滚 `co rollback u:玩家 t:1h r:20`。
38. **TreeTimber（Timber）提示**：插件提示语是英文；权限 `timber.capitate` 靠补丁 `needsperms: true` 才生效——补丁失效时所有人都能一斧砍树。
39. **AxGraves 首次启动要从作者服务器下载依赖**，偶尔 502；日志里的 `Unsafe` 警告可忽略。
40. **BetterModel 首次启动要下载运行库**，下不动时首领退回原版外观（不影响开服）。资源包合成会等它最多 3 分钟。
41. **资源包可能被 Cloudflare 质询拦住**：见 docs/04 第 6 节的跳过规则（尚未配置）。
41b. **移除 MCGUI 后资源包检查还在找它**（2026-12-20 用户贴日志发现）：主菜单改用原生 Dialog、MCGUI 插件删掉后，`LookPack` 还留着 `mcguiPack()` 检查，日志一直打「资源包已合成：…（菜单✗ 首领模型✓ 道具外观✓）」，旧配置里的下载提示还在说「菜单界面」，玩家进服以为要下 MCGUI 包。处理：`LookPack` 只合成 BetterModel 首领模型 + 道具外观、不再检查 MCGUI；`config.yml` 默认提示和 `pack.mcmeta`/`credits.txt` 去掉菜单界面；`JiangHu.onEnable` 把线上旧配置里的旧提示自动迁成新提示；10 号剧本检查资源包请求提示和包内容不再提菜单界面。
42. **盔甲换外观的取舍**：只换背包图标；换穿戴外观会让没装包的人看到隐形盔甲。
43. **BlueMap 网页地图**：用户觉得没用、费带宽，12-19 已删除；`deploy.sh` 会清理残留。面板端口 14318 不再使用。别再加网页地图。
44. **游戏内开始专注**：做过又删了，用户认为专注应该离开游戏去做。
45. **每日复活的时区和重投**：日期必须按北京时间（插件 `Asia/Shanghai`，Worker `TZ=+8h`），不能用服务器默认时区（可能是 UTC），否则 0 点刷新错 8 小时。网页事件可能重投，插件记番茄数用 `max(已有, 本次今日番茄数)` 而不是累加，重复收到不会多给复活。
46. **每日复活和世界事件「死亡」**：死亡事件期间死人不扣复活次数、不锁定，由世界事件自己踢人；被死亡事件锁住的人登录时每日复活也不能放行/不扣番茄（`WorldEvents.deathBlocked`）。真正保命（图腾、幽灵外套）不触发 `PlayerDeathEvent`，不扣。
47. **被踢后马上重登的竞态**：同步每 5 秒一轮，刚在网页拿到番茄马上重登时插件还没同步到 → `AsyncPlayerPreLoginEvent` 里立刻调 `/api/server/revive`（4 秒超时，失败退回等正常同步）。
48. **测试版网页提前结算**：`JH_TEST=1` 时 `focusFinish` 不再检查是否到时间（`endAt = min(scheduled, now)`），方便剧本 19 直接结算 25/45/60/90 分钟档；正式环境不受影响。测试版专注时长还会 ×2000 记入 `today.minutes`（所以 220 分钟在 `/api/me` 里是 440000）。
49. **旧底包缺新配置项**：测试底包和线上已有的 `config.yml` 里没有 `revive.daily-lives` → 代码用 `getInt(..., 5)` 兜底，不能改成 `getInt` 无默认值。
50. **剧本之间的网页番茄数**：Worker 数据跨剧本保留，11 号剧本给 TestPlayer 记了 1 个番茄 → 19 号剧本开头先 `t.worker.admin("reset", "TestPlayer", 0)` 清掉当天记录再把小时数设到 2000（避免测试版 ×2000 专注时长触发一堆升级事件）。

## 自动测试（2026-12-19，详见 docs/10）

45. **26.x 改了命令和规则名**：gamerule 改成蛇形新名（`advance_time`、`advance_weather`、`spawn_mobs`、`mob_griefing`、`send_command_feedback`），旧名 `doDaylightCycle` 等会报未知；控制台命令一律带 `minecraft:` 前缀，免得被 Essentials 同名命令（`time`、`give`、`kill`…）截走；在暮色世界执行要 `execute in minecraft:world_twilight run …`；`execute in 暮色 run time set` 改的却是主世界时间（时间不按维度分）。测试框架的 `server.cmd()` 会把「未知命令/参数错误」当成测试代码的错直接报出来。
46. **mineflayer 只支持到 26.1 协议**：测试服额外装 ViaVersion + ViaBackwards 让机器人进 26.3（只在 `tests/test-plugins.txt`，**绝不写进 plugins.txt**）。mineflayer 自带的拒绝资源包在新协议下会多发一个坏包把连接弄断 → 机器人直接回原始的 `resource_pack_receive` 包。物品名字/说明在 26.x 是 NBT 组件，要先 `nbt.simplify` 再取文字。
47. **GriefPrevention 登录冷却**：默认同一个人退出 60 秒内不能再进，和外观包提示「重新进服点『是』」矛盾；机器人反复进出也被挡 → `patches.txt` 改成 0。
48. **`patches.txt` 对 CRLF 文件不生效**：TAB 的 `config.yml` 是 Windows 换行，整行比较永远对不上，所以 TAB 排序一直缺 lv01–lv40 组 → `deploy.sh` 比较时忽略行尾 `\r`。以后新加补丁先 `cat -A` 看一眼目标文件的换行。
49. **26.x 客户端在 Xvfb 上开不了 OpenGL**：客户端改用 SDL3 + 自研渲染层，GLX 下报 `Couldn't find matching GLX visual` → 设 `SDL_VIDEO_FORCE_EGL=1` 走 EGL（Mesa llvmpipe）。
50. **真客户端加载资源包时按键会丢**：重载资源时整屏是 Mojang 红色加载页，软件渲染下要十几到几十秒；要等它消失再操作。游戏里没开界面时按 Esc 会打开暂停菜单，别用 Esc「保险地关界面」。
51. **MCGUI 用地图画界面**，打开后软件渲染下 5 秒左右才画完；`mcgui open jh/u-<uuid前8位>/<页面> <玩家>` 可以在控制台直接开某一页（页面由 JiangHu 在玩家打开菜单时写出，管理页只在管理模式下写）。
52. **MCGUI 按钮点击不要靠坐标**（历史）：MCGUI 已移除（主菜单改用原生 Dialog，见 #6），当时用 `tests/uitest` 反射调 `WebGui.handle` 的 13 号剧本也已删除。现在的 `tests/uitest` 只保留世界事件测试辅助命令（`spawn`/`exhaust`/`weather`/`plaguecheck`）。
53. **Hark 沙箱的 `/tmp` 和家目录在内存盘上**：之前的剧本 11（网页 + 浏览器）总被杀，其实是 `/tmp` 里堆了 4 GB 旧文件吃掉了内存。测试缓存放工作区，开工先清 `/tmp`。
54. **magnetic 跨世界报错（未修，第三方 bug）**：玩家被打死回主世界后，另一个世界里的怪才死、击杀算在他头上时，magnetic 算距离抛 `Cannot measure distance between …`。只影响那一次掉落自动入包；已登记在 `tests/log-ignore.txt`。
55. **截图摄影棚：tp 到半空会掉下去**：创造模式没在飞，`tp` 到平台上方 22 格后几秒内掉回平台，镜头朝向不变 → 娜迦俯拍只拍到脚下草地，像素检查报「画面中间是空的」。处理：镜头位置脚下放一块屏障（屏障不手持就看不见），并把玩家 `block_interaction_range` 设 0，准星对着的方块不画黑框。
56. **巫妖背后的「紫色长杆」是模型自带的高领**：暮色森林 `LichModel` 的 `collar`（12×12×1 的紫色板，绕 X 轴转 124°，竖在头后），转换后的 `tw_lich.bbmodel` 里 collar 组同样是 −124°，贴图是原版的紫色领子区域。从侧面看只剩一条边，像一根斜杆；正面看是头后一圈领子。不是多余部件，别删。截图剧本已把巫妖转成 3/4 正面拍。
57. **`arena()` 检测区块加载不能用 `data get block`**：`data get block` 对非 block entity 方块（石头、草方块等）返回 "The target block is not a block entity"，不是 "block state"，导致检测循环超时、fill 落空。改用 `fill` 命令检测——fill 成功（返回 "Successfully filled" 或 "No blocks were filled"）就说明区块已加载。WSL 本地跑 04/09 号剧本时踩过这个坑。
58. **没起名字的动物 `getName()` 是英文**：服务端没有中文语言，`Entity.getName()` 对没起名字的猫返回 `Cat`。抓宠球原来把它当名字存进球里，结契后精灵头上就写 `Cat`（2026-12-20 截图发现）。已改：抓宠球对可结契的六种动物用中文种类名，结契和显示时把英文默认名（和实体类型 id 一样的名字）换成「猫」「狼」等；起过名字的动物保留名字。
59. **精灵头上的名字前面带主人的等级前缀**（如「[初入书途] 猫」）：原版行为——驯服的动物在客户端算作主人所在的计分板队伍，TAB 用队伍给玩家加了等级前缀，宠物名字就跟着带上。TAB 6 已去掉以前的「pet name fix」选项；要去掉只能不给精灵设 owner（会影响原版跟随/狼助战），暂未改，等用户决定。
60. **剧本跟不上代码会让 main 变红**：一个 PR 改了行为（如 `ab27f23` 起 MCGUI 不给没装资源包的人生成页面），另一个直接推到 main 的提交加了按旧行为写的剧本（`de8de81` 的 13 号剧本），两边各自绿、合在一起红。合并前 rebase 到最新 main 再跑一次测试；剧本里依赖资源包的步骤要让机器人 `acceptPack: true`。
61. **世界事件的天数不能直接用 `getFullTime()/24000`**：Paper 26.3 的 `/time set` 会把时间往后/往前直接设（`getFullTime()` 可能倒退，比如测试剧本每次 `resetWorld` 的 `/time set 1000`），直接看原始天数会被重置或倒退。`WorldEvents` 自己维护 `logicalDay` 和单调正向累计的 `clockTicks`（都存 `world-events.yml`），只把 `getFullTime()` 的正向增量加进去，倒退时只重新对齐基准；天数按 `getFullTime()/24000` 的正向差分算（`/time add 1d` 推进天数，月相 `setTime(13000)` 在同一天内不涨天数），事件结束按 `clockTicks` 的刻数精确算（半天开启也不会少算），每过一天存盘。
62. **绝对伤害要绕开护甲/抗性/保护附魔，又要尊重图腾和幽灵外套**：`LivingEntity#damage` 返回 void，不能看事件返回值；`DamageType.GENERIC` 无视护甲和盾牌但仍受抗性/保护附魔减免。做法：`WorldEvents.absoluteDamage` 先 `damage(dmg, GENERIC)`，用 MONITOR 的 `EntityDamageEvent` 看事件有没有被别的插件取消（幽灵外套会取消），用 `EntityResurrectEvent` 看有没有触发不死图腾；若没取消/没复活且还活着，血比 `之前 - dmg` 高就 `setHealth(之前 - dmg)` 补扣；目标血量 ≤0 时先临时移除抗性提升效果、清零受伤无敌帧，再补一次 100000 的 `GENERIC` 伤害走原版死亡/图腾流程（之后若还活着就还原抗性效果）。
63. **`setShouldBurnInDay(false)` 不写进 NBT**：`Zombie#shouldBurnInDay` 只是内存字段，服务器重启或区块重载后事件僵尸村民会恢复怕太阳。`WorldEvents` 用 PDC `miniworld:plague_zombie` 标记，在 `EntitiesLoadEvent` 和开服后延迟一 tick 扫描已加载的标记实体重新 `setShouldBurnInDay(false)`；瘟疫事件不在进行中时看到残留标记直接清掉。测试服 `uitest plaguecheck` 检查标记数和不怕太阳的数量。
64. **测试服配置覆盖要在底包重建后才有新键**：`tests/server-overrides.txt` 在开服前按整行匹配配置，底包里的 `config.yml` 是上次建底包时的插件生成的，没有新加的 `world-events.*` 键就会对不上。这次把 `tests/harness/server.mjs` 的 `BASE_VERSION` 从 3 升到 4，强制重建底包。以后新增配置键需要覆盖时也要升这个版本号。
65. **Paper 26.3 的 `setKeepSpawnInMemory` 已无实现**：`World` 接口里的 `get/setKeepSpawnInMemory` 变成默认空实现（编译还会报 removal warning），不能靠它关出生点常驻；新世界性能靠 `WorldTune` 的视距/模拟距离/刷怪上限/刷新间隔和可选的 `extra-border-radius` 控制，别再调用这个废弃方法。

## 正版验证（2026-12-20）

66. **正版模式下白名单要按 Mojang 正版 UUID，不能写离线 UUID**
    线上 `properties.txt` 是 `online-mode=true`。`deploy.sh` 步骤 3b 看 `server.properties` 实际生效的 `online-mode`：正版模式跳过离线 UUID 合并；离线模式照旧。`WhitelistFix` 正版模式在异步任务里先用 Paper 的 `Bukkit.createProfile(名字).complete(false)` 查 UUID，**但 Paper 会先信 `usercache.json` 里的缓存档案**：旧离线模式留下的同名离线 UUID 会被直接返回，不会去问 Mojang（控制台 `whitelist add 名字` 用同一个缓存，所以会报「Player is already whitelisted」，正版登录却因 UUID 对不上被挡）。现在拿到缓存结果后先用 `offlineOrBad` 校验（离线 UUID / 第 3 版 / 坏值都不收），不合格或查不到就由 `mojangLookup` 直接 HTTP 请求 `api.minecraftservices.com/minecraft/profile/lookup/name/<名字>`（失败再试 `api.mojang.com/users/profiles/minecraft/<名字>`，连接 3 秒/请求 4 秒），只接受非离线 UUID；`mergeOnline` 合并时也再拦一次，绝不把离线 UUID 写进正版白名单。主线程写 `whitelist.json` 再 `Bukkit.reloadWhitelist()`；开服时把 `whitelist.txt` + `admins.txt` 里缺的人补上、把旧离线 UUID/坏 UUID 条目改掉，控制台 `whitelist add` 加的正版条目原样保留，控制台 `whitelist` 命令后也会尽快重查。查不到（名字错、国内连不上 Mojang）**不写离线 UUID**，日志警告一次并每分钟重试。旧离线 UUID 条目先保留（正版进服不匹配），查到后再改。控制台 `whitelist remove` 掉的人不会被自动加回（`whitelist.txt` 没删的话重启后会再加回来）。
67. **测试服必须离线，但不要靠「部署后覆盖 server.properties」**
    机器人是离线账号（mineflayer + 离线正式客户端），`online-mode=true` 进不来。`tests/harness/server.mjs` 的 `makeSrc()` 只把测试部署副本 `.deploy/src/properties.txt` 的 `online-mode` 改成 `false`，仓库 `properties.txt` 保持 `true`；这样 `deploy.sh` 仍走离线白名单合并（如果部署后再覆盖 `server.properties`，步骤 3b 已经按正版跳过合并，现有 01 剧本会挂）。`baseKey` 包含 `properties.txt`，改了它自动重建底包。
68. **`WhitelistFix` 正版查询失败的名字会一直重试**
    名字写错或网络失败时，名字留在待查集合里每分钟重试一次，日志只警告一次；修正 `whitelist.txt` 并重启后正常。`Bukkit.createProfile(name)` 在主线程建、`.complete(false)` 在异步任务里查，不要在同步代码里调 `complete`（会卡主线程）；直接 HTTP 查询同样只在异步任务里做。

## 战争反击（2026-12-20）

69. **被动生物不会自己近战，`setTarget` 加定时远程扣血是错的**
   猪、牛、羊、村民的原版 AI 没有 `MeleeAttackGoal`/`HurtByTargetGoal`，被打只会触发 `PanicGoal` 逃跑，`Mob#setTarget` 对它们不产生追击和攻击；旧版 `WorldEvents.tickRage` 每 1.5 秒直接 `p.damage(3)` 只隔 `anger-radius`（20 格）和视线，造成 5–6 格隔空掉血、同时动物只乱跑。现在给被打的非敌对生物挂 Paper 自定义 Goal（`Bukkit.getMobGoals().addGoal(mob, 0, new RetaliateGoal(mob))`，Key `miniworld:war_retaliate`，`MOVE+LOOK`）：优先级 0 能抢过优先级 1 的 `PanicGoal`，用 `Pathfinder#moveTo` 追人并持续 `lookAt`/保持 target；只在 `inMeleeReach` 为真时出手——用 `BoundingBox#expand(Math.sqrt(2.04) - 0.6, 0, ...)` 和玩家碰撞箱相交再加视线，对齐原版 `Mob#isWithinMeleeAttackRange`（空手约 1.6 格中心距离），`warStrike` 同一 tick 做转向、`swingMainHand`、前扑速度、环境叫声和 `MOB_ATTACK` 伤害（伤害值按难度反算成配置值）。`anger-radius` 只用来判断放弃追击。记仇到期/战争结束/死亡时 `removeRage`/`clearRage` 移除 Goal、停寻路、清 target 和速度 II，动物恢复原版 AI。敌对怪（`Enemy`）不挂 Goal、不加加速，照旧只 `setTarget`；`removeRage` 只清理非 `Enemy` 生物的 Goal/寻路/目标，记仇到期或战争结束对敌对怪只删记仇表，不清 target、不停寻路，原版追击不中断。`PaperCustomGoal` 每 2 tick 执行一次 tick（0.1 秒），贴身后的第一击最迟约 0.1 秒内判定。测试里 `NoAI` 动物只当「5–6 格打它不掉血」的对照；真实追击/出手用有 AI 的猪、牛、羊、村民验证，僵尸验证记仇到期/战争结束后目标仍在、继续追近玩家；`uitest mobinfo` 查看 Goal/target/速度/寻路状态。村民是 Brain AI，实测同样能追能打。

## 抓宠球（2026-12-20）

70. **抓宠球抓低矮动物会一抓就放出来**：真实客户端右键点到动物时先发 `use_entity`；本地预测不是 `Success` 时，同一次点击还会紧接着补发一个 `use_item` 兜底包。动物很矮时玩家必须瞄得很低，服务端处理这个 `use_item` 会沿视线打到地面并触发 `PlayerInteractEvent(RIGHT_CLICK_BLOCK)`；`MoonPowers.onUseEntity` 刚把动物收进球，`onUse` 的 `pet_ball` 分支马上把它放出来（原来的 `lastUse` 去重只在 `onUse` 内记录，管不到 `onUseEntity`）。修法：`onUseEntity` 看到主手是抓宠球时记 `ballGuard` 截止时间（150ms，真实客户端右键间隔 4 tick = 200ms），`onUse` 的 `pet_ball` 分支在这段时间内忽略这次假右键地面；只对抓宠球生效，搬运手套、引雷锤等本来就靠这个兜底包触发的道具不受影响。测试机器人只发 `use_entity` 不会复现，15 号剧本里直接按真实客户端补发 `use_item`。

## 插件可靠性（2026-12-20）

71. **打怪/首领金币上报：没有幂等键时只能保守处理（2026-12-21 已加 `rid`，见 #96）**
    `Gameplay.flushCoins` 原来先 `pendingCoins.remove` 再 POST，失败只把 5xx 放回去，4xx 和抛异常（超时、断网）直接丢金币；Boss 直发也没有失败处理。现在按「玩家 + mob/boss」入队，每 5 秒发最多 5000 一笔，同一玩家一次只发一笔（mob/boss 串行，响应不会乱序覆盖金币缓存），成功才从队列扣掉；连接失败/连接超时/域名解析/连接拒绝、TLS 握手失败或 HTTPS 连到明文端口（`SSLException` 里带 SSL message/handshake/plaintext 的消息）这类请求发出前的 TLS 错误，以及网页 4xx/5xx 属于明确未入账 → 保留并退避重试（5 秒起、每次翻倍、最多 60 秒）。请求可能已经被网页处理后超时、响应中断、响应阶段其它网络/TLS 异常、2xx 非 JSON 属于「不确定是否入账」：旧版没有幂等键只能保守地不自动重试、只记 warning 日志；**现在请求带 `rid`，不确定失败用同一 `rid`、同一已发送金额退避重试（有上限），Worker 按 `rid` 去重返回原结果，不再直接丢金币（行为见 #96）**。Worker 需先于插件上线；旧 Worker 不认 `rid` 会重复加币。
72. **世界事件速度 II 残留清理**：`speedBoosted` 记录战争期间加过速度 II 的被动生物；记仇到期、生物死亡、目标玩家下线、事件结束或直接切换、关服时清掉记录，并尝试移除 `SPEED amplifier 1` 药水（只按 amplifier 1 判断，无法区分玩家/其它来源给的速度 II，会一并移除；实体已卸载/不在线时只能清掉记录，药水效果随时间消失）。`tickRage` 每秒还会兜底清掉不在 `rage` 里的残留记录，防止集合只增不减。
73. **状态/配置文件保存与损坏保护**：`revives.yml`、`world-events.yml`、`spirits.yml`、`whitelist.json`、`handled-events.txt` 状态都小、保存频率低，保留同步写入（测试和崩溃一致性都要立刻看到完整文件）；统一先写同目录 `.tmp` 再 `ATOMIC_MOVE` 替换（不支持原子移动时退回普通替换，失败删 `.tmp` 并告警），进程崩溃时避免留下写了一半的文件（不含断电：没有 fsync，掉电仍可能丢最后一次更新）。`spirits.yml` 读不出来时保留原文件并备份 `.bad`，本次开服不覆盖；`WhitelistFix.readArray` 文件不存在当空数组、存在但坏/不是数组返回 `null`，离线/正版同步跳过本轮不覆盖原文件；`ReviveManager.onSync` 一次同步里多个玩家的番茄变化合并成一次写盘；`WorldEvents.start` 切换事件时不再先 `finishCurrent` 写一次再写一次。

## 主线程回调与配置快照（2026-12-20）

74. **HTTP 回调线程不能直接碰 Bukkit/玩家**：`Api.post`/`get` 用 `java.net.http` 的 `sendAsync`，完成回调跑在 HTTP 线程；Paper 上直接 `sendMessage`/开界面/动背包会抛 `IllegalStateException`（消息发不出去），还可能和主线程抢缓存。现在 `JiangHu`/`ShopGui`/`ShopDialogs`/`MenuGui`/`Gameplay`/`MoonItems`/`Twilight` 的异步 HTTP 回调全部走 `JiangHu.runMain(Runnable)`：`runTask` 调度失败（关服/插件停用）时捕获 `RuntimeException`，每个启用周期只警告一次不刷屏并返回 `false`；回调里操作玩家前先 `p.isOnline()`。`Gameplay.flushCoins` 的 `whenComplete` 在 `runMain` 返回 `false` 时在 HTTP 线程放回 `inFlight`/`earningNow`；`MoonItems.grant` 回调改为 `runMain`；`Twilight.enter`/`makeOtherSide` 调度失败时 `out.completeExceptionally`。`loadConfig` 的 HTTP 线程只解析 JSON 和深拷贝，商店物品校验（`parseGive` 要查 `Material`/`Registry`）也放到主线程 `runMain` 里再整对替换快照。`ReviveManager.onPreLogin` 是异步登录线程里同步 `.get(4s)`，不碰 Bukkit API；`state()` 跨日重置在非主线程用 `plugin.runMain(this::save)`，不持锁写盘（插件停用/调度器不可用时退回同步写，别丢数据），`findUuid` 与玩家表操作统一加锁。新增异步回调照 `runMain` 写，不要裸调不捕获。
75. **`ranks`/`shop` 只做整对快照，不原地改**：以前 HTTP 线程直接给 `ranks`/`shop` 赋值（非 `volatile`，且可能只更新一半）→ 改为 `volatile` 字段 + HTTP 线程校验/深拷贝 + 主线程任务里整对替换；`Api.post`/`get` 统一对空响应、非 JSON、HTTP ≥400 但缺 `error` 的响应、以及网络异常返回 `{error, _status}`（网络异常 `_status` 为 0，并带 `_not_sent`/`_why`；`Gameplay` 金币队列据此区分请求发出前失败可重试与超时等不确定情况，不确定情况用同一 `rid` 重试（见 #96），避免 #24 的断网重试被吞掉）而不是 NPE；配置为空、缺数组、条目不是对象，或 ranks 条目缺 ranks.json 的必需字段/类型不对（`level` 需从 0 连续、还校验 `name/color/hours/group/reward/coins/realm/perms/items` 等）、shop 条目缺 `key/id/cat/name/amount/price/min_level` 或类型不对，都算坏配置，保留旧快照并限频 60 秒告警。
76. **`handleSync` 的 `changed` 只省刷新，不能省复活对账**：玩家数据没变且没处理新事件时不再每 5 秒全量 `levelBonus.refreshAll()`/`spirits.onSync()`/`hud.tickAll()`（HUD 1 秒定时器照常刷新）；一旦处理了新事件，三者也都会在事件后刷新；`revives.onSync(r)` 每轮都要跑——19 号剧本用 `/jh revive day auto` 模拟跨日，网页玩家数据没变也要把今日番茄次数拿回来。管理面板 `MenuGui.admin` 直接改 `plugin.cache` 并立刻刷新 `levelBonus.refresh(t)`、`spirits.onSync()`、`hud.tickAll()`，同时调用 `plugin.requestSync()` 补拉一轮同步，修正 `/api/server/admin` 没返回的 `next/discount/limit/orders` 等派生字段（同步请求进行中时用 `resyncRequested` 标记，完成后补跑一次，不会递归）；以后再加直接改缓存字段的地方也要照做。

## 插件玩法修复（2026-12-21，主动改进 PR）

81. **四个玩法边界的修法**：① 暮色之门收钻石后等 10 tick 才放门，期间同一水坑再扔钻石会重复收钻/建多扇门 → `Twilight` 用 `pendingRituals`（按水坑西北角 `key`）拒绝建门期间的重复钻石，把开关/已有门/领地/2×2 水源检查抽成 `ritualProblem`，收钻石前和 10 tick 后各查一次，中途失败用 `refundDiamond` 退回并提示（水源用 `source()` 判断，流动水不算）。② `MoonPowers.onUseEntity` 原来先对精灵 `setCancelled(true)` 再判断主手，空手/拿别的物品右键精灵也会被拦并弹「不能收进球里」→ 只有主手是 `pet_ball` 时才取消并提示，其它物品交回原版（空手右键驯服的精灵狼可正常坐下/站起）。③ 打怪金币的月相倍率不管维度都用全局 `moon`，下界/末地杀普通怪也吃死月 ×10 → 只有主世界（且非暮色世界）叠加全局 `moon`，带 `jianghu:blood` 标记的怪在任何维度都按标记算，动作栏提示跟合并后的 `kind` 走。④ `spirit.enabled: false` 只拦了绑定/召唤入口，已绑定玩家仍会被 `tick`/进服/重生/切世界召唤并加被动 → 这几处都先查 `enabled()`，关闭时 `removeCompanionEntity` 清掉伙伴和被动；关闭配置需要重启，未写自动化剧本（见 docs/10 第 8 节）。顺带：26.x 里 `Player#sendActionBar` 走独立的 `action_bar` 包，mineflayer 不会转成 `actionBar` 事件，`tests/harness/bot.mjs` 现在直接监听 `_client` 的 `action_bar` 包，剧本里的动作栏断言（金币提示、退回钻石、精灵拦截等）才收得到。

## 命令闸门、收费与管理命令（2026-12-20）

82. **EssentialsX 命令别名会绕过闸门**：`onCommand`/`riskyCommand`/`unlocked`/`paidGate`/`tpAllowed`/`doConfirm` 以前按玩家输入的字面 label 匹配，Essentials 的别名（`home` 的 `ehome/homes/ehomes`、`spawn` 的 `espawn`、`back` 的 `eback/return/ereturn`、`tpa` 的 `call/etpa/tpask`、`warp` 的 `ewarp/warps`、`delhome` 的 `ermhome/remhome`、`repair` 的 `efix/erepair`、`heal` 的 `eheal`、`feed` 的 `eeat/efeed`、`workbench` 的 `ecraft/eworkbench`、`enderchest` 的 `eechest/eenderchest` 等）都能绕过传送冷却、敏感命令确认和未解锁提示。修法：`JiangHu.canonicalLabel(cmd)` 去掉命名空间后查 `Bukkit.getServer().getCommandMap().getCommand(label)`，用 `getName()` 小写作为主命令名（查不到用去掉命名空间的原词），所有闸门统一用它判断；原始命令串仍保留给 `askConfirm` 和 `performCommand`（`doConfirm` 的 `abandonallclaims` 补 `confirm` 也按归一后的主名判断）。没有硬编码别名清单。注意 `/lp` 归一后是 LuckPerms 主名 `luckperms`，已加进 OP 管理命令确认清单；以后新加的按主名匹配的清单要按命令实际主名核对。测试脚本 `25-command-gate`。
83. **收费命令连发会重复扣费、死亡状态也扣费（2026-12-21 补 `rid` 重试与退款，见 #96）**：`paidGate` 在 HTTP 扣费返回前不设防，连发两条 `/heal` 会各发一次 `/api/server/charge`，扣两次钱（第一条成功治疗，第二条也可能扣钱）；玩家已死（`isDead()` 或 `getHealth() <= 0`）时 `/heal` 仍算价格并扣费，但 Essentials 直接拒绝治疗。修法：`charging`（`ConcurrentHashMap.newKeySet()`）标记在途扣费（现在保持到重试/最终结果，重试期间连发也不能绕过），重复请求提示「正在处理，稍等…」并取消命令；`utilityPrice` 对死亡/血量 ≤0 返回 0，让 Essentials 返回自己的「你不能医治死者！」提示。每次新收费生成 `rid`：结果不确定（超时/响应中断/2xx 非 JSON）时用同一 `rid` 1 秒、2 秒后退避重试（`CHARGE_MAX_RETRIES` 2 次，期间 `charging` 不释放），仍无结果写 warning 并提示「扣费结果未知，请先不要重复使用」；`_not_sent=true` 和 4xx/200+error 是明确没扣，直接提示。扣费成功但玩家已离线/已死/`performCommand` 返回 false 或抛错时调用 `/api/server/grant` 退款并记日志（退款失败 60 秒限频告警）。Worker `/api/server/charge` 带 `rid` 同事务去重（见 #96）；旧 Worker 不认 `rid` 会重复扣，所以 Worker 先上线。测试脚本 `25-command-gate`（含重生后再次收费生成新 `rid` 正常扣款）。
84. **`/jh admin` 的第 5 个参数把加减变成设置**：原来 `mode` 写成 `act.equals("level") || args.length > 4 ? "set" : "add"`，管理员多打一个参数（如 `/jh admin hours Alice 5 reward`、`coins ... reward`、`fly_claim ... reward`）就从「加」变成「设」，可能把数值直接改小。修法：只有 `level` 用 `set`，其余 `add`；`reward` 只在 `level`/`hours` 且第 5 个参数为 `reward`（忽略大小写）时生效；帮助文本标明 `hours` 也支持 `[reward]`。worker 的 `hours` 支持 `rewards`，加完时长升级时照常发奖励。测试脚本 `25-command-gate`。

## 网页事件下发与看板（2026-12-20）

85. **`/api/server/sync` 不能把离线玩家处理不了的事件也下发；离线 `pwconfirm` 不能提前确认丢掉**：以前每次同步都返回全部 `acked=0` 事件（在线优先、`LIMIT 100`）。插件 `handleEvent` 对离线玩家的 `give`/`levelup`/`fly` 返回 false 不确认，这些事件每 5 秒重复下发、占满 100 条上限并挤占在线玩家；`pwconfirm` 在 `p == null` 时却返回 true 被确认丢掉，玩家上线后再也看不到确认提示。现在 Worker 查询只返回在线玩家的事件，加上离线安全的 `focus`/`setlevel`/`claim`/`title`（插件离线也能执行并确认：每日复活番茄记账、控制台命令改分组/领地格/称号）；离线的 `give`/`levelup`/`fly`/`pwconfirm` 留在库里等玩家上线再下发。插件 `pwconfirm` 的 `p == null` 分支仍是 `return true`（这次没改插件），靠 Worker 过滤兜底；以后新增事件类型要一起想清楚离线能不能处理。另外 `/api/board` 的 `focusing` 只返回 `start + minutes * 60000 > now` 的进行中会话，关掉页面后过期没结算的 `running` 行不再永远显示「剩 0 分」；`focusFinish` 的自动结算和奖励语义没变。

## 快马鞍属性清理（2026-12-21，主动改进 PR）

86. **快马鞍的属性修饰符在下马后残留在马身上**：`MoonPowers.tick10` 原来只在 `p.getVehicle() instanceof AbstractHorse` 时检查马鞍：装着快马鞍就 `mod(h, MOVEMENT_SPEED/JUMP_STRENGTH, ...)`，否则 `unmod`。玩家一下马，循环里就再也看不到这匹马，`unmod` 不会执行，马会一直带着 ×1.6 速度 / ×1.4 跳跃（骑着时感觉正常，直到以后有人骑它时下一次 `tick10` 才顺手清掉）。修法：加 `saddleHorses`（UUID 集合）记录加过属性的马；`tick10` 先收集所有在线玩家正骑着的马 UUID，骑乘中的按原逻辑加/撤并增删记录，再对不在骑乘集合里的记录用 `Bukkit.getEntity` 找回马并 `unmodSaddle`（移除两个修饰符）后删记录；马已死亡/区块卸载时 `getEntity` 返回 null，只删记录（临时属性修饰符本来不存档）；`shutdown` 也对记录里的马清一遍（插件停用/重载时实体还在内存里）；骑乘中拆掉快马鞍仍走原来的 else 分支。`/attribute <实体> minecraft:movement_speed get` 能读出含修饰符的总值（输出「The value of attribute Speed ... is X」），26 号剧本用它验证骑乘时 1.6/1.4 倍、下马后回到基础值、骑乘中 `/item replace entity <马> saddle with air` 拆鞍后回到基础值，以及重新装鞍再骑再下马。写剧本时注意：26.3 马鞍 NBT 路径是 `equipment.saddle`（旧的 `SaddleItem` 已不存在）；机器人下马用控制台 `minecraft:ride <玩家> dismount`（走 `stopRiding()`，和玩家按 Shift 下马同一条路径）再等 `bot.vehicle` 变空；mineflayer 自带的 `bot.dismount()` 发的是 `jump`，`setControlState("sneak", true)` 发潜行 `player_input` 经 ViaVersion 实测都没让马下马；下马后 mineflayer 的 `bot.vehicle` 也不会清（它的 `set_passengers` 处理只在乘客列表包含自己时更新，空列表的下马包被忽略），剧本要自己监听 `set_passengers` 原始包记录骑乘状态。

## 抓宠球结契消耗（2026-12-21，主动改进 PR）

87. **抓宠球只在精灵结契成功时消耗**：`SpiritManager.bindFromHand` 先检查精灵开关、主手是抓宠球、球里有生物、是六种精灵之一、还没结契，任何一步失败都直接返回、不动物品；把精灵数据写进 `spirits.yml` 并清掉球的 `jh_ball`/`jh_ball_name` 后，再用现成的 `MoonItems.consume(p, EquipmentSlot.HAND)` 从主手扣 1 个（数量减 1，最后一个清空主手槽），副手和背包其它格不动。主手抓宠球最多堆叠 1，代码仍兼容堆叠 >1：先清掉剩余球的生物数据再扣 1，不能让剩下的球接着签第二只。`MoonPowers` 里普通动物收进球/放出来完全不碰数量，所以抓普通生物可反复使用同一个球。结契成功提示、精灵界面「结契手上的 X」的说明、`/spirit help` 与 `/jh help` 都写明「消耗 1 个抓宠球」。15 号剧本覆盖：猫结契后球消失、牛收放不消耗、空球/普通动物/已结契的猫结契失败不消耗且猫还在球里、之后用同一颗球收服狼结契后球再次消失、界面 2/6。

## 统一传送冷却（2026-12-21，主动改进 PR）

88. **传送冷却要统一、成功后才计时，别在命令预处理时记**：旧实现有几个漏洞——`onCommand` 里校验通过就立刻写 `lastTp`（命令还没执行，失败也耗冷却）；只按传入的第一个词匹配 `teleport-commands`，`/ehome`、`/espawn`、`/call`、`/essentials:home` 和菜单 `plugin.run`（内部 `performCommand` 不走 `PlayerCommandPreprocessEvent`）都能绕过；`tpaccept` 被整个豁免；`/trapped`、`jump`、`top` 等没进列表；只认 `p.isOp()` 不认管理模式；`lastTp` 从不清理。现在的处理：① `tpGate` 在预处理、聊天二次确认、菜单 `run` 三处统一校验；`canonicalLabel` **只取命令行的第一个词**（整串含参数传给 `getCommandMap()` 会导致 `/home 名字`、`/tpa 名字`、`/call 名字` 全部匹配不上而绕过），去掉命名空间后通过 `Bukkit.getCommandMap().getCommand(label)` 把别名/命名空间归一成主命令名（PR #26 已合入，直接复用它的实现）；② 校验通过**不记冷却**，只放一个短时 `pendingCmdTp`（3 秒）或 `pendingPluginTp`（`trapped` 用 12 秒）意图标记，监听 `PlayerTeleportEvent`：HIGHEST 时若标记对应的玩家正在冷却就取消，MONITOR 时消费标记并 `tpMark`（成功才计时）。失败、Twilight 取消、传送门、重生、控制台传送、管理员操作都没有标记，不受影响；**不能**对裸的 `cause == COMMAND` 全局拦截/记录——控制台 `minecraft:tp`、测试 `_lib.tp()`/`resetPlayer()` 的控制台 `spawn` 也会产生 `cause COMMAND`（而且没有玩家预处理事件），会把管理调试和测试误伤；`cause PLUGIN` 也不能裸拦（Twilight 回程、插件传送等）。③ GriefPrevention `/trapped` 权限默认所有人有，救援任务延迟 200 tick（10 秒）才用 `cause PLUGIN` 传送，所以单独用 12 秒的 `pendingPluginTp`，且凭证类型分开（COMMAND 只认 `pendingCmdTp`，PLUGIN 只认 `pendingPluginTp`），避免普通插件传送误吃命令标记。④ `/tpaccept` 用反射读 Essentials `User.getNextTpaRequest(true,false,false)` / `getOutstandingTpaRequest(name,true)`（`/tpaccept 名字` 支持唯一前缀；`*`/`all` 遍历 `getPendingTpaKeys()`，反射失败时宁可回退检查接受者自己），按请求方向找实际被传送的人（`/tpa` 是请求发送者、`/tpahere` 是接受者），按这个人查冷却并给 TA 放标记；被拒时命令不执行，请求还留在 Essentials 队列里，冷却结束可以再接受。⑤ 管理员判定用 `AdminMode.active(p)`（OP 或开启管理模式）直接放行且不记冷却；下线只清两个 pending 标记、**不清** `lastTp`（防重登清冷却），`tickBars` 每秒清理过期 `lastTp` 和标记。⑥ 月相道具直接传送（`tp_arrow`、`death_compass`、`home_compass`）在 `p.teleport` 前 `tpReady`、返回 true 后 `tpMark`；`team_beacon` 发 `tpahere` 前先 `tpReady`，各道具自己的冷却仍保留；`home_compass` 读条 3 秒结束传送前再查一次冷却。⑦ 凭证有效期 3 秒依赖 Essentials `teleport-delay: 0`（仓库配置本来就是 0，也避免双延迟）；以后若把 Essentials 延迟调大，事件发生时会因标记过期而不记冷却，要把 `tpGate` 里的 3000 同步调大。⑧ 配置迁移：底包/线上旧 `config.yml` 是 `teleport-cooldown: 20` 和旧命令列表，`patches.txt` 的 `teleport-cooldown: 20` 那行迁到 10，旧命令列表在插件保存后是分行 YAML（`- homes`），所以还有一行把 `- homes` 换成新增的命令行（不能保留 `- homes` 在替换内容里，否则每次开服都会重复追加；也不能用 `- tp` 当替换内容含 `- tp` 的锚点）；资源默认值同步改成 10；`tests/server-overrides.txt` 的整行替换要匹配**打完 `patches.txt` 之后**的值（本次是 `teleport-cooldown: 10|…: 5`），不是底包里的旧 20。测试服缩到 5 秒，18 号剧本等 5.5 秒；新增 27 号剧本。

## 商店商品与图标（2026-12-21，主动改进 PR）

89. **网页商店「盾牌」破图（`/icons/shield.png` 404）**：网页商店用 `<img src="/icons/${id}.png?v=2">`，Worker `/icons/*` 从 GitHub `icons` 分支代理 `raw.githubusercontent.com/.../icons/<id>.png`（失败再试 jsdelivr），404 就返回 404，页面显示破图。`scripts/build_assets.py` 生成图标时只特判了 `minecraft:chest` 类型的 `minecraft:special` 模型；盾牌的 item 模型是 `minecraft:special`（`model.type=minecraft:shield`，基础模型 `item/shield` 只有 `particle` 贴图和 display 变换，没有 layer/elements），`render()` 取 `m[1]` 走 `render_flat` 返回 None → 图标没生成 → `icons` 分支没有 `shield.png` → 破图（铁锹/石斧/石锄是普通 `minecraft:model`，所以正常）。修法：`render()` 增加 `minecraft:shield` 分支和 `render_shield()`，按原版 `ShieldModel` 的两块长方体（盾面 `(-6,-11,-2)-(6,11,-1)` + 把手 `(-1,-3,-1)-(1,3,5)`）和 `textures/entity/shield/shield_base_nopattern.png` 的标准盒式 UV 裁切，用物品栏显示旋转 `[15,-25,-5]`（`Rz(-5°)·Ry(-25°)·Rx(15°)`）投影到屏幕、按 z 深度排序、自动居中缩放到 64×64，重新生成并推送 `icons` 分支。**同类遗留（本次未修）**：全部 17 张床（16 色 + `straw_bed`，`composite` 模型）、16 色旗帜（`*_banner`，`minecraft:special` banner）、4 个头颅（`creeper_head`/`piglin_head`/`skeleton_skull`/`zombie_head`，`minecraft:special` head）和 `decorated_pot` 共 38 件商品也缺 PNG 图标，网页商店同样会破图；以后给 `render()` 补这些模型类型或换图标来源。新增/修改商品后看 `build_assets.py` 输出的「缺 N 个」列表，并在本地 `GET /icons/<id>.png` 确认是 200 `image/png`；`icons` 分支是自动生成产物，改了渲染脚本或商品后重新生成（Actions `update.yml` 推 main 时会用最新 main 重建 `icons` 分支，别把 PNG 提交进 main）。

## 常态化攻城怪与民兵（2026-12-21）

90. **不追踪玩家方块**：攻城怪不查询 CoreProtect/不维护「玩家放置方块」集合，也不区分自然地形和玩家建筑——只看仇恨与最后目击点，性能开销仅是少量内存 Map + 每 0.25 秒扫描已加载世界生物。领地由 `MoonItems.inAnyClaim` 显式判断，领地内不拆也不炸，并直接清掉该怪对玩家的仇恨。
91. **攻城苦力怕必须先生效仇恨才能引爆**：`ExplosionPrimeEvent` 监听器优先级 HIGHEST 再次校验仇恨、引信与领地；无有效记忆或玩家不在线/创造/旁观就直接取消，并写 `setFuseTicks(0)`、`setIgnited(false)`，不能只取消事件（原版/插件可能保留点燃状态）。原版自然刷新苦力怕的普通爆炸逻辑不动。
92. **工具怪拆块用 `setType(AIR)` 而非 `breakNaturally`**：不触发方块掉落（`break-drops` 默认 false），避免拆墙掉一地道具/增加实体；拆除前用 `findBlocker` 判断工具是否适配、硬度是否 ≤ `tool-eligible`，并通过 `inAnyClaim` 放弃领地内方块。每次拆块必须走一次工具耐久消耗 + `swingHand` + 粒子/音效；不要用 Bukkit 调度器对每个怪起独立任务。
93. **民兵拾取必须只认玩家主动丢出的物品**：`PlayerDropItemEvent` 给物品 PDC 打 `militia_drop`，`tick` 手动扫 3 格内带标记 Item 并取消普通 `EntityPickupItemEvent`，防止民兵捡战利品/玩家没丢的装备。旧装备换下时掉回地面要**去掉标记**，否则会被另一只民兵瞬间捡走互抢；`tick` 同样带 40 tick 扫描间隔，避免实体过多时卡服。
94. **民兵巡逻点用黄金角分布**：每只民兵按 `militia_slot` 分配 137.5° 方位角，在据点 `patrol-radius` 内找 `groundNear` 落脚；不要用随机点（会重合）或都绕钟转（会推挤）。同一目标用 `targetId` 计数限制最多 `max-attackers-per-target` 个民兵出战，其余守原位。
95. **旧领地缩水用 PDC 对账**：`JiangHu.syncClaim()` 按当前等级的 `claim-rewards` 总额与 PDC `claim_synced` 比较，用 `adjustbonusclaimblocks` 补/扣差额；`syncClaim` 每轮 sync 跑（delta=0 只读 PDC），不要只在 `levelup`/`claim` 事件里改，否则管理员后台改等级、网页侧调整或降级迁移会不同步。老玩家已有领地不回收，降级只扣未使用的 bonus 格子，GP 自己会按剩余可圈格处理。

## 网页幂等、管理员同步与配置加载修复（2026-12-21）

96. **打怪金币与收费的幂等编号（`rid`）、Boss 每日上限返回**：`/api/server/earn` 原来没有幂等键，插件对「请求可能已到网页」的超时/响应中断只能放弃；`/api/server/charge` 也一样，结果不确定时无法安全重试；Boss 的每日上限写死 100 但返回的 `cap` 错用了打怪上限 20。现在：① Worker 新增表 `earned_rid(rid, uuid, kind, granted, created)` 和 `charged_rid(rid, uuid, amount, created)`（`CREATE TABLE IF NOT EXISTS`，不删已有表），`maintain()` 清理 7 天前记录；`parseRid()` 接受 1–64 位 `[A-Za-z0-9_-]`，不传/空串保持旧行为兼容。② `/api/server/earn` 在同一个 `this.tx` 里完成去重查询、加币/写 `daily`/写 `earned_rid`、返回响应：同 `rid` 重复请求校验 `uuid`/`kind` 一致（不一致 409）后返回原 `granted`、当前 `coins` 和当前 `today`、正确 `cap`，不再加币/写 `daily`/`ledger`；`BOSS_DAILY_CAP = 100`、`MOB_DAILY_CAP = 20`，按 `kind` 返回 `cap`。③ `/api/server/charge` 同样带可选 `rid`，同 `uuid`/金额重放返回 `{ok:true, coins: 当前}`、不重复扣；金币不够等业务失败不写 `charged_rid`。④ 插件 `Gameplay.PendingCoins` 记 `rid` 和已发送金额 `sent`：新批次生成 `rid`，`flushCoins` 带 `rid`；成功才扣减 `amount` 并清空 `rid`/`sent`，下一批换新 `rid`，在途期间新增金币只累加 `amount`、不改变重试金额；`Api` 对 2xx 非 JSON 响应标 `_not_json`，`coinResult` 对 `_not_sent=false`（超时/响应中断/2xx 非 JSON）用 `retryUncertain` 同一 `rid`、同一金额退避重试（`MAX_UNCERTAIN_FAILURES = 20`），4xx 等明确失败仍走 `retryLater`，超限才 `giveUp` 并 warning。⑤ 收费见 #83；`charging` 覆盖重试全程，退款成功/失败都记日志（失败 60 秒限频告警）。**部署顺序：Worker 必须先于插件上线**，新 Worker 兼容不带 `rid` 的旧插件，但旧 Worker 不认 `rid`，新插件的重试会被重复加币/扣费。测试：11 号（earn/charge rid 幂等与无 rid 兼容、Boss `cap=100`、非法/跨玩家 rid）、25 号（重生后再次收费新 `rid`）、29 号（admins.txt 同步网页管理员）。
97. **`admins.txt` 同步网页管理员，不再写死**：网页管理员名单以前只在构建 Worker 时从 `admins.txt` 打包进 `DATA.admins`，改了名单必须重新部署网页。现在插件 `JiangHu.sendSync()` 每轮（5 秒）请求体增加 `admins`（来自 `WhitelistFix.admins()`，按文件 mtime/大小缓存），Worker `/api/server/sync` 把 `body.admins` 清洗（只收字符串、trim、小写、`[a-z0-9_]{2,16}`、去重、最多 200 个）后存进 `meta` 的 `admins`（没变不写，空数组也覆盖）；`Hub.admins()`/`isWebAdmin(name)` 统一判断：有同步记录时以同步名单为准（允许清空），没有记录才回退 `DATA.admins`；`profile().admin` 和 `/api/admin` 鉴权都用它，`players.admin`（OP/管理模式同步来的）照旧并集。改 `admins.txt` 后重启服务器约 5 秒生效；测试服要改 `.deploy/src/admins.txt`，29 号剧本改完在 `finally` 里原样还原并等同步回原名册。旧 Worker 不认字段会忽略，重新部署网页后新插件上报即可。
98. **网页配置加载失败白屏**：以前 `load()` 直接把 `/api/config` 的结果赋给 `CFG`，Worker 报错、网关返回非 JSON、断网时 `CFG` 可能是 `{error}` 或空，`render()`/`guide()`/`renderShopList()` 直接读 `CFG.ranks`/`CFG.shop` 抛异常，页面白屏（登录页和已登录页都中招）。现在 `api()` 统一捕获 fetch 异常/非 JSON 返回 `{error}`；`configOk()` 要求对象、无 `error`、`ranks`/`shop` 都是非空数组，`meOk()` 校验 `/api/me` 的基本结构；`load()` 校验失败时置 `CFG = null`；`render()` 在访问任何 `CFG.*` 之前先渲染「配置加载失败，请检查网络后重试」+「重试」按钮（调用 `load()`），未登录时仍保留登录表单（不显示攻略入口），已登录时显示独立失败页并清掉计时器/沉浸态；`renderPage()`/`drawAdmin()`/`admLv()`/`renderShopList()`/`buyDlg()`/`guide()` 都做了 `CFG` 空值保护。11 号剧本用 Playwright 拦截 `/api/config` 模拟断网、非 JSON、`{error}`，验证提示、重试按钮、登录表单/已登录页和「无 pageerror、重试后恢复」。

## 插件持久化与事件可靠性（2026-12-21，主动改进 PR）

99. **月相道具冷却存玩家 PDC；全服血量缺省统一**：`MoonItems` 原来用内存 `Map` 存冷却并每秒扫过期，服务器重启后道具冷却清零。现在 `cooldown`/`ready`/`resetCooldown` 直接读写玩家 PDC LONG `jianghu:jh_cd_<道具id>`（到期毫秒时间戳），没有内存冷却表和扫描任务；过期时间到了自然可用，重登/切世界/重启都不丢。PDC 命名空间仍是 `jianghu:`（`JiangHu.key`），不要跟着插件显示名改。`jh_ghost_cd` 不是废键：`MoonPowers` 用它存幽灵外套免死冷却（docs/03 原先写错已改）。`Gameplay.hpBoost()` 里敌对/友好的缺省值都明确写 1.5（原先三元表达式两面都是 1.5），配置里两个键仍都写了。09 号剧本断言使用洞穴探测器后 `BukkitValues."jianghu:jh_cd_ore_finder"` 是 30 秒后的到期毫秒时间戳；重启保留未自动化（见 docs/10 第 8 节）。

100. **异步 HTTP 回调全部切回主线程；ReviveManager 并发**：`JiangHu.runMain` 改为返回 `boolean`（调度成功 true；插件停用/调度失败只警告一次并返回 false）。`Gameplay.flushCoins` 的 `whenComplete` 看返回值，false 时在 HTTP 线程释放 `inFlight`/`earningNow`，不会卡住该玩家后续金币；`MoonItems.grant` 回调改走 `runMain`；`Twilight.enter`/`makeOtherSide` 改用 `runMain`，调度失败时 `out.completeExceptionally`；`loadConfig` 的商店物品校验（`parseGive`）移到主线程 `runMain` 内，HTTP 线程只解析/复制 JSON。`ReviveManager`：`findUuid` 改为 `synchronized`，所有对 `players` 的访问（含 `state()` 的调用方）都在 `this` 锁内；`state()` 跨日重置和 `applyTomatoes` 写盘走 `scheduleSave()`：主线程直接 `save()`，非主线程（异步登录线程）用 `plugin.runMain(this::save)` 不持锁写盘，只有插件停用/调度器不可用时才退回同步写以免丢数据；`onLogin` 的 `joinNotice` 放置也移进同一个锁。`onPreLogin` 仍在异步登录线程同步 `.get(4s)`，不碰 Bukkit API。

101. **网页事件立即确认 + 已处理事件 id 落盘**：Worker 新增 `/api/server/ack`（服务器密钥校验与其它 `/api/server/*` 相同；body `acks` 只收正的 safe integer 并去重；事务里 `UPDATE events SET acked = 1 WHERE id = ? AND acked != 1`，重复确认幂等；返回 `{ok:true, acked:<有效唯一 id 数>}`，不是实际改动行数）。插件处理完一轮事件后：先 `saveHandled()` 把已处理 id 原子写入 `plugins/MiniWorld/handled-events.txt`（每行一个 id，最多 2000 条，超出丢最旧的），再 `flushAcks()` 立即在后台 POST `/api/server/ack`，不用等下一轮 5 秒同步；确认失败把 id 放回 `acks`，由下一轮 `/api/server/sync` 的 `acks` 重发，不在失败时死循环重试。`handled` 里的重复事件不再执行、只补确认；`onDisable` 先 `saveHandled()` 再 `flushAcksSync()`（最多等 1.5 秒）再执行其它关服清理。**限制/风险**：① 发货和写 `handled-events.txt` 不是同一个事务，若在发完物品后、落盘前被 `kill -9`，重启后仍可能重复发一次（窗口很小，和以前一样）；② 关服时确认超时不会丢数据，但下一次开服会先补确认并跳过已处理事件；③ 如果网页的事件库被清空/重建（`AUTOINCREMENT` 从 1 重新开始），旧的 `handled-events.txt` 里的 id 可能和新事件撞号，导致新事件被当成已处理直接确认——重置网页数据时请顺手删掉 `plugins/MiniWorld/handled-events.txt`。11 号剧本测 `/api/server/ack` 鉴权/幂等/去重/过滤无效参数/立即生效，22 号剧本测插件立即确认、`handled-events.txt` 内容和无 `.tmp`；`kill -9` 重启不重复的手工步骤见 docs/10 第 8 节。

102. **发货/升级事件的永久错误不死循环，商店配置完整校验**：`JiangHu.parseGive` 完整校验：附魔书 `book:<附魔>:<等级>` 必须正好 3 段、等级为正且不超过附魔最大等级，`NamespacedKey`/`Registry.ENCHANTMENT` 查找的异常都捕获；普通物品必须 `Material.matchMaterial` 存在且 `isItem()`。`give()` 返回 boolean，`canFit()` 对未知物品/数量 ≤0 返回 false。`handleEvent` 的 `give`：物品无效/数量 ≤0 属于永久错误，写 warning（带事件 id、玩家、item、amount）并提示玩家「发货失败，请联系管理员补发」，不发「商城到货」也不播到货音效，返回 true 确认掉，避免每 5 秒死循环；背包满仍返回 false 等空位补发（提示限频 60 秒）；`give()` 返回 false 也走永久失败处理。`levelup` 的奖励物品逐件 try/catch，坏物品只跳过该件并记日志（带事件 id 和物品），升级分组/广播照常完成并返回 true，避免非幂等的升级重复执行。`handleSync` 每条事件单独 try/catch，坏事件记日志并确认。`loadConfig` 的 `shopProblem` 校验每个商品：字段类型；`ticket:fly_claim`/`ticket:fly_global` 必须 id==key 且是这两种；`book:*` 必须 id==`enchanted_book` 且 `parseGive(key)` 通过；普通商品必须 id==key 且 `parseGive(key)` 通过；坏配置保留旧快照并告警具体商品序号/key/id（限频 60 秒）。测试 06 号商店购买、11 号网页购买/发货回归；坏商店配置和坏 `give` 事件路径未自动化（要造坏事件或改配置重启，见 docs/10 第 8 节）。

103. **spirits.yml / whitelist.json 损坏保护与原子写**：`SpiritManager` 加载时区分「文件不存在」（空数据）和「存在但解析失败」（`IOException`/`InvalidConfigurationException`/`RuntimeException`）：失败时 `broken=true`、打 severe 日志、把原文件复制为 `spirits.yml.bad`，原文件保持不动；`save()` 在 `broken` 时直接返回不覆盖，`maybeStarter`/`bindFromHand` 也拒绝写入并提示。正常保存写同目录 `spirits.yml.tmp` 再 `REPLACE_EXISTING`+`ATOMIC_MOVE`（不支持则普通替换），失败删 `.tmp` 并告警。`WhitelistFix.readArray`：文件不存在返回空数组，存在但读不出来/不是 JSON 数组返回 `null`；`checkOnline`/`applyOnline` 遇到 `null` 跳过本轮并限频 60 秒告警，原文件不覆盖/不清空；离线 `fix`、`applyOnline` 写 `whitelist.json` 都走 `writeAtomic`（同目录 `.tmp` + 原子替换，失败删 `.tmp`）。15 号剧本断言 `spirits.yml` 无 `.tmp`，01 号断言 `whitelist.json` 无 `.tmp`，24 号剧本的 Java 检查新增 `readArray`（缺失/正常/坏 JSON/非数组）和 `writeAtomic`（写入/替换/无 `.tmp`）断言；损坏文件不覆盖和正版 `applyOnline` 连 Mojang 的手工步骤见 docs/10 第 8 节。

104. **`deploy.sh` 用 `awk -v` 传值会吃掉反斜杠/转义**：`properties.txt` 的 `motd=\u00a7…` 和 `patches.txt` 含 `\t`/`\` 的原文经 `awk -v` 传入时，gawk 等实现会把 `\u00a7` 解成 §、mawk 会把 `\t` 变成真 TAB、`\n` 变成换行，导致 `server.properties` 写错或补丁永远对不上。现在 properties 和 patches 的原文/替换内容都改用 `ENVIRON` 传值：properties 原样写回；`patches` 的 `from` 按字面比较，`to` 在 awk 里只把 `\n` 展开成换行（保留多行补丁能力），行尾 `\r` 的 CRLF 处理不变。`properties.txt` 里的 `\u00a7` 保持字面不要改成 §（Java Properties 开服时会解码）。以后不要在脚本里用 `awk -v` 传配置值。
105. **`deploy.sh` 合并离线白名单不是原子写，且会沿用损坏的旧文件**：以前 `merge_list` 直接 `> whitelist.json` 截断写、`.lines/.tmp` 临时文件放在服务器根目录，中途被中断会留下半个 JSON；旧 `whitelist.json` 截断或损坏时还会把垃圾拼进新文件。现在临时文件都放 `.deploy/`（和根目录同一文件系统），先写 `.deploy/whitelist.json.tmpout` 再 `mv -f` 原子替换 `whitelist.json`，并清掉旧版留在根目录的 `.lines/.tmp`；读旧文件先去空白检查首 `[` 末 `]`，再用 awk 校验拆出的每条都是合法的扁平 JSON 对象（键为带引号字符串，值为字符串/数字/布尔/null），否则整份视为损坏、按空名单重建合法 JSON（`whitelist.txt`/`admins.txt` 的名单照常写入，控制台加的人及其 `level` 等字段照常保留）。不要靠 python3。
106. **下载只有连接超时，没有总超时**：`curl --connect-timeout 15` 只管建立连接，`--retry` 遇到服务器慢慢吐数据或挂起时会反复等待，国内网络差时开服可能拖到面板超时。现在 `start.sh` 的 curl 加 `--max-time 300 --retry-max-time 600`，`deploy.sh` 的 curl 加 `--max-time 900 --retry-max-time 1200`（对齐 `scripts/test/run.sh` 的约定）；wget 分支保留 `-t/-T`，但 `-T` 只是读写不活动超时、没有总超时（面板一般自带 curl）。**改了 `start.sh` 必须让用户把新内容重新粘贴到面板的启动脚本里才生效**（面板里存的是一份拷贝）。

## 专注标签与好友专注状态（2026-12-21）

107. **专注标签清洗和截断口径要两头一致**：Worker `cleanFocusLabel(v, max = 30)` 只接受字符串（其他类型返回空串），按顺序去掉 `§x` 十六进制色码（`§x§f§f§0§0§0§0` 或 `§xff0000`）、`§[0-9a-fk-or]` 和残留 `§`；把 `Cc`/`Cf`/`Zl`/`Zp`（控制字符、零宽、双向控制、行段分隔）替换为空格；Unicode 空白（含 NBSP、全角空格）压成一个 ASCII 空格并 trim；按 Unicode 码点截到 30（`[...s]`，不用 `.slice()`，避免拆坏 emoji 代理对）。插件 `JiangHu.sanitizeFocusLabel` 用同样的规则再截到 10 个码点：不超过 10 原样，超过取前 9 个 + `…`（总长 10）。`&` 不删（`Component.text` 不解析，保留 `R&D` 之类内容）；所有展示必须用 `Component.text` 等纯文本构建，不能走 `LEGACY.deserialize` 拼颜色。
108. **标签隐私边界**：`/api/server/sync` 是服务器密钥保护的服务器级接口，会返回所有在线玩家的 `running_label`（无进行中/空标签/非字符串时为空串）；插件只在本人 `cache.get(p.getUniqueId())` 的 BossBar、主菜单和记分板里调用 `focusLabel`。在线玩家列表、玩家详情、管理员页面不得调用 `focusLabel`，好友专注状态只能用 `focusStatus`（只读 `running` 时间戳，不读 `running_label`）显示为「专注中 · 剩 N 分钟」。Dialog 在线玩家页把状态放按钮 tooltip、箱子放头颅 lore，按钮/头颅名称保持玩家名不变（避免 170 宽裁切和 18 号剧本按名字点击失效）。`/api/board`、`/api/status`、`/api/server/admin`、`/api/admin` 和事件载荷都不带标签；`/api/history` 现在只向已登录本人返回自己的 `focus`/`tags`（包含本人标签，用来显示记录页），不得把别人的记录或标签带出来。
109. **旧版本兼容与已知边界**：旧 Worker 的 sync 没有 `running_label` 时 `focusLabel` 返回空串，BossBar/主菜单/记分板按无标签旧格式显示，不能抛异常；新 Worker 多出字段会让旧插件 `next.equals(cache)` 先刷新一次（一次性正常行为），旧字段一个都不能删或改名。专注标签只由 `focusStart` 存库时清洗，旧数据库里已有的未清洗 label 只在 sync 输出时清洗，`/api/me` 仍可能返回旧原始标签。主菜单「在线 N 人 · 专注中 M 人」含自己（和在线玩家页「不含自己」不同），M 要等下一轮 sync（默认 5 秒）才更新，菜单打开瞬间可能短暂滞后；过期但尚未结算的 `running` 在 `tickBars` 里仍会短暂显示「专注中 · 标签 · 还剩 00:00」直到 finish/sync 变 0（既有逻辑，本次未改）；`/jh info` 和 `openPlayer` 详情页不显示专注状态/标签。

## 番茄奖励说明、下一级解锁与专注记录（2026-12-21）

110. **有效连续天数与倍率**：Worker `effectiveStreak(p, now)` 只在 `streak > 0` 且 `players.last_day` 是北京时间今天、昨天（或提前几秒结算跨到明天）时返回 `streak`，否则返回 0；原始 `players.streak` 仍保留在旧字段 `streak` 和响应 `streak` 里（升级/兼容用）。`profile()` / `/api/server/sync` 的 `streak_days/streak_mult/streak_next` 和 `/api/me` 用有效值，`streak_next` 在 ≥30 天时为 `null`；插件/网页遇到旧 Worker 缺字段时回退原始 `streak`（断签旧数据可能虚报，为了兼容旧接口可接受），新 Worker 明确 `streak_next:null` 时显示「已达最高档」。金币计算顺序固定为 `Math.round(minutes * COIN_PER_MIN * mult)` 后再在 `firstToday` 时 `gain *= 2`；`streak_bonus` 明确是乘数 1/1.1/1.2/1.3，插件解析兼容 0<x<1 当分数 1+x；前端/Java 百分比用 `Math.round((bonus - 1) * 100)`，显示倍率统一 `×M` 保留 1 位小数。
111. **空档等级与「下一级解锁」**：`rankHasReward` 故意不算每级都给的 `coins`，否则 Lv5/29/37 会被误判有奖励；当前空档正好是 Lv5、Lv29、Lv37，所以 `nextUnlockRank` 映射 Lv0→1、Lv4/5→6、Lv28→30、Lv36→38、Lv39→40、Lv40→`null`。不要把旧的 `next`（紧邻下一级）改成跳级：网页进度条和「还差 X 小时升级」仍按紧邻等级，空档仍会升级并给金币；只新增 `next_unlock`。`MenuGui.openLevels` 等级物品名必须保持 `Lv.X 名称`（03 号剧本按 `^Lv\.\d+` 数 40 条），只在 lore 加「下一级解锁」；信息物品放 `infoSlot = Math.max(40, slot)` 和 `infoSlot + 1`，且 `infoSlot + 1 < 49` 防未来等级数增加覆盖返回按钮/底部栏。
112. **`/api/history` 明细、标签和隐私**：接口仍只在登录 cookie 校验后处理，只查当前 `uuid`，不接受他人 uuid/查询参数，不进入 `/api/board`、`/api/status` 等公开接口。`focus` 只查 `status='done'`，最近 30 条，按 `COALESCE(finished,start) DESC, id DESC`，旧 done 行缺 `finished` 时回退 `start`，`minutes` 保留最多 2 位小数（测试版 0.1 分钟不被四舍五入成 0）；`tags` 用滚动近 7 天（`day(Date.now() - 6*86400000)` 的北京时间 0 点起算），SQL 读原始行、JS Map 里 trim 和聚合，避免 SQLite 默认 `trim` 不认全角空格。`label` 为空/NULL/纯空白统一「未填」（用户真输入「未填」会合并，可接受），前端所有标签用 `esc()` 防 XSS；旧 Worker 响应只有 `{ledger,days}` 时 `Array.isArray` 回退空数组并显示空态。加索引 `idx_focus_uuid_done ON focus(uuid,status,finished)`。
113. **旧事件/旧 Worker 兼容与测试边界**：队列里的旧 `focus` 事件没有 `first_today/streak/streak_bonus` 时，`focusEventText` 必须输出和原来逐字一致的 `&a完成一个 X 分钟的番茄，获得 &eT 个番茄、C 金币`（有复活则 `（今日复活还剩 L 次）`）；有新字段时备注顺序「今日首个双倍、连续 N 天金币 +P%、今日复活还剩 L 次」，复活备注务必最后放，兼容 19 号剧本的 `.*今日复活还剩 N 次` 正则。字段类型异常（字符串/JsonNull）按缺失处理，`tomatoes` 缺省仍是 1；`focusFinish` 响应和 sync 事件保留所有旧字段。测试侧不新增日期覆盖接口：跨日 3/7/30 天倍率用 11 号前端/Worker 纯函数自检和 18 号 Java 自检（streak 0/1/2/3/6/7/29/30/31 倍率/need、空档、旧事件/旧缓存回退）覆盖，真实跨天 E2E 未做，见下面未实测清单。

## 全项目性能优化（2026-12-22）

114. **空服扫描、重复实体查询与高频热路径**：`SiegeMobs.tick`/`MilitiaManager.tick` 在无人在线时直接返回，不再空转 2 秒一次的全量扫描；跟踪实体从「先遍历清理、再复制集合查一遍」合并成单次 `Bukkit.getEntity` 遍历；`scan()` 分别改用 `World#getEntitiesByClass(Enemy.class)` / `Villager.class`，只检查敌对怪/村民（攻城苦力怕无仇恨被原版点燃的熄火检查直接并入扫描那一轮）；民兵失效实体按跟踪 id 清 `states`，修复区块卸载/死亡时 `getEntity` 返回 null 导致状态残留在 Map 里的问题。`SiegeMobs.tickTool` 先判断拆块间隔 `nextBreak` 再找方块/查 GriefPrevention 领地，不再每 0.25 秒白做一次 raycast 和领地查询。`JiangHu.trails` 先查尾迹权限和开关，没开尾迹的玩家不再每 5 tick 复制坐标/算距离，关闭/无权限时顺手清掉 `lastLoc`；`LookPack` 复用一个 `HttpClient` 而不是每次上传新建。Worker：`/pack.zip` 支持 `If-None-Match`/`ETag` 返回 304（仍带哈希缓存头），商品购买用 `SHOP_BY_KEY` Map 代替每次线性 `find`，`/api/server/sync` 的 `ensurePlayer` 返回完整玩家行供同轮等级/资料计算复用，少查一次 `players`；`tests/scenarios/11-web.mjs` 补 `/pack.zip` ETag、304 和复用内存缓存再次下载一致性断言。验证：`node --check web/worker.js`、`node --check tests/scenarios/11-web.mjs`、本地 `sh scripts/test/run.sh quick 11 28` 通过（4 通过 / 0 失败，5.2 分钟，含插件/测试服编译与资源包/民兵/攻城回归）；未跑 full 真客户端。

## 文化村庄（2026-12-22）

115. **存档原子写与坏文件停写**：`villages.yml` / `village-players.yml` 由 `VillageStore` 统一读写：写同目录 `.tmp` 再 `ATOMIC_MOVE`（不支持时退回普通替换），5 tick 内的多次改动合并写一次；非主线程调用 `markDirty`/`saveNow` 经 `plugin.runMain` 回主线程。读取时文件不存在算空数据；读取失败、YAML 解析失败或「顶层不是映射」（例如被写成列表/标量，`getKeys(false)` 为空）都算损坏：原文件不动、复制一份 `<文件名>.bad`、打 SEVERE「文化村庄数据文件 X 损坏：…；已停止写入，请管理员检查」，之后所有村庄操作只提示不写盘。不要把「解析成功但没键」当空文件，否则会把损坏文件覆盖掉。
116. **箱子界面点击与 `MenuGui` 拦截**：`VillageGui.Holder` 是自己的 holder，`MenuGui`/`ShopGui` 的监听器只处理自己的 holder，互不干扰；但 `VillageGui.onClick` 必须**先 `e.setCancelled(true)` 再分派**。捐赠页允许点玩家背包（`rawSlot >= 顶部大小`）且只认左/右/Shift 点击，从 `rawSlot` 换算玩家背包索引是 `local < 27 ? local + 9 : local - 27`（下半格顺序是主背包 0..26、快捷栏 27..35，和玩家背包索引不同）；算错会移走/复制别的物品。交易/操作后统一下一 tick 重开当前页（`refreshIfOpen`），不要在点击回调里直接 `openInventory`（会打断后续事件）。所有可点格子都放 `actions` 里，没注册的格子点了无事发生。
117. **测试服覆盖 `warning-seconds` 依赖配置行原文**：`tests/server-overrides.txt` 用整行匹配把 `    warning-seconds: 10 # 预警倒计时` 换成 2 秒。覆盖行比对的是服务器上保存后的 `config.yml`（插件开服时 `saveDefaultConfig()` + `saveConfig()` 重写，`key: value # 注释` 之间归一成一个空格），所以改了仓库 `config.yml` 里这一行的默认数值或注释文字（或改了层级/键名），测试启动会报「测试配置改动没生效：找不到整行」，32 号剧本会等满 10 秒预警（甚至超时）。改 `village.siege.warning-seconds` 默认值/注释时同步改 `tests/server-overrides.txt`。
118. **`SiegeMobs` 必须排除村庄盗匪**：`SiegeMobs` 会给主世界「能捡装备的敌对怪」自动标记成工具怪、启用捡装备。守村战盗匪是带自然属性的僵尸/骷髅，不带排除就会被当成工具怪（拆墙、捡东西）；委托失物是掉落物。`SiegeMobs.isVillageEntity(e)` 用 `plugin.villages.roleOf(e)` 排除 `raider` 和 `lost_item`（`roleOf` 读 `miniworld:village_role`），`toolEligible` 和 `onPickup` 都会先跳过；新加村庄实体角色时要一起改这里。
119. **区块卸载与盗匪存活判定**：守村战在锚点区块卸载时不能按「找不到实体」判负——`tick` 发现区块未加载就把 `end` 顺延 1 秒并跳过判定，`aliveRaiders` 里未加载区块的盗匪按存活算（`raiderAlive(loaded, valid, dead)` 未加载返回 true）。重新加载后靠实体上的 `miniworld:village_id` + `village_role=raider` 找回；不属于任何进行中守村战的散落盗匪由 `EntitiesLoadEvent` 和 `recoverOrphans()` 懒清理，不在开服时全图扫描（省性能）。`EntityRemoveEvent` 只在非 `UNLOAD` 时从 `raiders` 移除；服务器停用/重启时 `VillageManager.shutdown()`/`recover()` 直接清掉进行中的盗匪并解除预警，不会重启后继续一场旧战斗。
120. **卖东西的待发金币必须先落盘再用 `rid` 发**：出售和委托奖励走 `VillageTrades` 的 `PendingReward`（存 `villages.yml` 的 `pending-rewards`）：先 `persistNow()` 写盘，再 POST `/api/server/grant`（带 `rid`）。旧版 Worker 的 grant 不返回 `rid` 字段，首个响应会把 `grantRidSupported` 置 false；此时不确定失败（网络中断/5xx）**不自动重试**，删掉记录并提示玩家截图联系管理员，否则旧 Worker 可能已经加过金币、重试会重复发。极端情况下（写盘前进程崩溃）可能丢一次奖励，写盘后崩溃用同一 `rid` 重试不会重复（新 Worker）。31 号剧本用本地测试 Worker 的新 `granted_rid` 幂等表验证；正式服要等 Actions 部署新 Worker（没配 `CF_API_TOKEN` 时手动部署）后重试才生效。
121. **`DialogMenus` 辅助方法改包内可见**：`VillageDialogs` 复用 `DialogMenus.line/button/later/chest/show`，原来它们是 `private`，改成包内可见（不加 `public`，避免扩大外部 API）。`DialogMenus.java` 在 Actions `FULL_PATHS` 里，改了它 push/PR 会自动跑 full（真客户端截图 12），别指望只跑 quick。`DialogMenus.openMain` 和 `MenuGui.open` 的「文化村庄」按钮都要保留（真客户端走 Dialog，机器人/旧客户端走箱子界面）。
122. **`village.*` 配置现读不缓存与静态自检**：`VillageManager` 每次用 `cfgInt/cfgDouble/cfgBool` 现读 `config.yml`（不缓存），改配置重启即生效；`reputation.tiers` 少于 4 项时回退默认 `[0,40,120,260]`。`/uitest village lint`（`VillageManager.debugLint`）合并 `VillageBlueprints.lintAll()`、`VillageGoods.lint()`、`VillageTrades.lintConfig()`、`VillageQuests.lintConfig()`/`lintStatic()`、`VillageSiege.lintConfig()`/`lintStatic()`；32 号剧本还用纯 Java `VillageCheck` 在服务端外跑一遍 `lintAll()`。改了文化/建筑/特产/委托/守村战常量要让它保持通过；村外标记和标记列不在保护区时 `lintStatic` 会报错，别把标记移出保护区。
123. **测试服 `arena()` 方块上限与 `BASE_VERSION`**：村庄外观测试（30、31 号）要放大面积平地和清空区域，`tests/scenarios/_lib.mjs` 的 `arena()` 填充命令按层拆分，避免超过原版单条 `fill` 32768 方块的限制；`resetWorld()` 增加了 `jh village removeall` 并删除 `villages.yml`/`village-players.yml`。改了 `tests/harness/server.mjs` 的测试服搭建内容要按注释递增 `BASE_VERSION`（本次因为新加的 `village:` 配置块要写进底包的 `config.yml`、覆盖行才对得上，把 `server-overrides.txt` 和新配置打进底包，版本从 4 改成 5），强制重建底包。

## 村民民兵装备外观（2026-12-22）

124. **民兵外观：隐形村民负责 AI，玩家外观 Mannequin 负责显示**：原版 `VillagerRenderer` 不渲染 `Villager#getEquipment()` 里的盔甲，但 26.3 的 `CrossedArmsItemLayer` 会在胸前画主手物品，而且客户端 `LivingEntityRenderer` 的 `shouldRenderLayers` 恒为 true——**只给村民 `setInvisible(true)` 仍会画出浮空的主手武器和铭牌**。现在村民本体只做 AI/战斗/拾取/掉落（装备、掉落、持久化都留在村民身上不变），客户端隐藏靠 `PlayerTrackEntityEvent` 取消跟踪 + 对已经跟踪的玩家 `Player#hideEntity`（`ensureVisual`/`tickVisuals` 补），`refreshName` 同时把村民 `customNameVisible` 设为 false；每只民兵配一个 `Mannequin`（PDC `miniworld:militia_visual` 存民兵 UUID，不持久化），每 tick 任务（`runTaskTimer(plugin, this::tickVisuals, 1L, 1L)`）只在位置/朝向超阈值时 `teleport`，铭牌和六格装备（HEAD/CHEST/LEGS/FEET/HAND/OFF_HAND）只在 `isSimilar` 不同或空/非空变化时 `setItem(..., true)` 发包；`shoot`/`melee` 同步 `swingMainHand()`，`onMilitiaHurt`（MONITOR）给 Mannequin 播受伤动画。**Mannequin 默认描述**：NMS `Mannequin` 自带 `DEFAULT_DESCRIPTION`，Paper API 的 `getDescription()/setDescription()` 去不掉默认描述和分隔线，必须反射调用 NMS 的 `setHideDescription(true)`（从 `CraftMannequin#getHandle()` 取；成功后 `getDescription()` 为 null，失败会打一次 warning）；不隐藏的话铭牌下面会多出人偶默认描述行。**不要设 `setInvulnerable(true)`**：`Entity.isInvulnerableToBase` 会让无敌实体在生存模式下不触发 `EntityDamageEvent`（只有创造玩家/穿无敌伤害类型例外），伤害转交会完全失效；正确做法是 Mannequin 非无敌、`onVisualHurt` 取消所有伤害，只在 `EntityDamageByEntityEvent` 且 `DamageCause` 为 `ENTITY_ATTACK`/`PROJECTILE` 时把 `v.damage(e.getDamage(), e.getDamageSource())` 转给后面的村民（跳过无来源、爆炸/环境伤害和双方互为来源，避免同位置村民被 AoE/环境伤害打两次）；交互（`PlayerInteractEntityEvent`/`PlayerInteractAtEntityEvent`）和怪物索敌（`EntityTargetLivingEntityEvent`）对 Mannequin 取消，`EntityDeathEvent` 清 Mannequin 掉落并清映射。Mannequin 用 `setPersistent(false)`、`setCollidable(false)`、`setGravity(false)`、`setSilent(true)`、`setImmovable(true)`、`setMainHand(MainHand.RIGHT)`；`registerLoaded`/`scan` 重建、`onDeath`/`tick`/`scan` 清孤儿和失效映射、`JiangHu.onDisable()` 调 `MilitiaManager.shutdown()` 移除所有视觉实体并取消任务；死亡必须直接 `remove()` Mannequin，否则会多掉一份装备。**测试坑**：`/kill` 直接移除实体不触发掉落，测死亡装备要用 `minecraft:damage ... by TestPlayer`；测转交伤害要用生存模式或 `minecraft:damage @e[type=minecraft:mannequin,...] 4 minecraft:player_attack by TestPlayer`（创造模式会绕过无敌，测不出无敌问题）；玩家离掉落太近会自动入包，测 `itemcount` 前先把玩家传走；1 tick 跟随有一帧滞后，测试阈值用 `dist<=0.5`、`dyaw<=25`；控制台 `minecraft:tp <玩家> x y z facing x y z` 的俯仰是从**脚底**不是眼睛算的，贴近拍生物会把镜头抬起来（把主体压到画面底部甚至出屏），截图对准生物用显式 `yaw/pitch`（眼高 1.62 到胸口）。

## 跑酷链接导入（2026-12-23）

125. **内置 3 张图的 `blackstone_bricks` 不是真实方块 id**：Paper 26.3 里没有 `minecraft:blackstone_bricks`（只有 `polished_blackstone_bricks`），`amethyst_corners`/`blackstone_gauntlet`/`night_fortress` 三张内置图 palette 里写着它。旧版 `ParkourMap.parse` 不校验方块、旧版 `place` 用 `Material.matchMaterial` 找不到就记日志跳过；`blackstone_bricks` 如果直接放进新的严格 `parse` 会让内置图少 3 张（33 号剧本的 20 张断言失败）。为保持「内置 20 张地图不变」，`ParkourMap.parseBuiltin` 仍宽松（无效 palette 记日志跳过），导入/外部 `maps/*.json` 仍走严格 `parse`（不存在方块直接中文报错）。以后若修内置图，改 `scripts/gen_parkour_maps.py` 重建并同步删掉这个宽松分支的依赖即可。
126. **导入的 JSON/方块文件校验必须在主线程且不能留洞**：`Bukkit.createBlockData` 只能主线程调用，所以下载、解压、NBT 解析、危险方块清理和调色板生成都在异步线程（纯 JDK/Gson/`ParkourNbt`），`applyJson`/`applyConverted`/`parkour mapedit/mapsave` 里的 `ParkourMap.blockData`、`validateBlocks`、放方块都在主线程。`ParkourFormats` 对危险方块（命令方块、结构方块、拼图、刷怪笼、试炼刷怪笼、宝库、活塞、TNT、重生锚、末影水晶、发射器/投掷器、传送门、火等）、液体、含水状态、`structure_void` 统一清成空气并计数警告；未知方块整个文件拒绝并最多列前 5 个，不能像旧版一样跳过留洞。gzip 解压上限 32 MiB、原始下载上限 8 MiB（流式读完多余字节就停）、Sponge/Litematic 总体积上限 8,000,000，防压缩炸弹和超大分配；NBT/varint 越界一律抛 `ImportError` 转中文错误，不能崩主线程。
127. **链接扫描与错误重试语义**：`links-state.yml` 存 links.txt 内容指纹（SHA-256）+ 每行状态，文件没变时自动扫描不会重试 error 行（避免每 10 秒打外网/给管理员刷失败提示）。手动 `/parkour linkscan`、GUI 底部按钮、点击失败链接或 `/parkour mapretry` 强制重试；改动 links.txt 任意内容会触发一次，且只重试 error 行，done/draft 行不重复下载。删除 links.txt 某行不会删除已导入地图/草稿；已导入地图只能通过管理员菜单/`mapdelete` 删除，删地图会清包围盒方块、原点、地图文件、内存地图和 `parkour.yml` 成绩，`mapInUse` 在有人单人/练习/竞速会话时拒绝。草稿的 `start/checkpoints/finish` 每次改动立刻写回 `drafts/<id>.json`，重启后 `loadDrafts` 恢复；`parkour/` 世界被删重建后 `placeDraftsOnFreshWorld` 按 `parkour-placed.yml` 的原点 `clearBox` 再重放草稿。
128. **编辑器与跑酷世界规则打架的地方**：编辑中的管理员要在跑酷世界临时飞行（`onToggleFlight` 放行、tick 禁飞段跳过 `editor.isEditing`），但掉虚空/低于 Y=40 仍用 `editor.teleportToEditSpot` 送回地图上方而不是普通会话的 `voidBack`；离开跑酷世界、关闭管理模式、下线、插件停用都要结束编辑并恢复物品/模式/飞行/时间（下线只清快捷栏 0–5 不传送）。恢复模式时若目标位置仍在跑酷世界要强制 `ADVENTURE`（`PlayerGameModeChangeEvent` 会拦截回生存）；恢复物品只覆盖快捷栏 0–5，其余背包不动。`onInteract` 先取消再分派右键，所以右键脚下不会是真正的放置/使用方块；快捷栏槽位 0–5 的含义不能改（命令 `/parkour mapset` 与 `onRightClick` 共用 `setMarker`）。保存已导入地图只改标记/名称/难度等 JSON，不重放方块；草稿保存才写 `maps/<id>.json` 并删草稿。
129. **测试坑（35 号）**：本地测试文件服务器监听 `127.0.0.1` 随机端口，插件允许本地/内网地址（生产也可自建文件服务，不要额外封 SSRF 把 127.0.0.1 拦了）。`minecraft:execute in minecraft:parkour if block ...` 在区块未加载时日志是 `System chat: That position is not loaded` 且不匹配 `Test passed/Test failed`，要先 `execute in minecraft:parkour run forceload add` 再轮询（见 `forceLoad`/`isBlock`）；测试 bot 走 `activateItem()` 触发 `RIGHT_CLICK_AIR`，真客户端右键脚下会是 `RIGHT_CLICK_BLOCK`，两者都走 `onInteract` 同一分支。测试用地图的检查点要离起点 >1.5 格（否则会话一直判定「还在起点」不开始计时）、终点离检查点 >2.5 格（否则踩到检查点同 tick 直接完赛，收不到「检查点」动作栏）。测试机器人开箱子确认框时 `h.click` 后要 `closeGui` 再发命令，别让残留界面挡住后续操作；测 GUI 触发的提示时 `mark()` 要在点击前记，`h.click()` 自己会等 400ms。

## 已知但没修的小问题（代码层面）

目前没有单独列出的代码层小问题（2026-12-21 原先列在这里的 `jh_ghost_cd` 与 `hpBoost` 缺省值两条已修，见 #99）。

> 2026-12-19 顺手修掉的（原先也列在这里）：`WebGui.sensitive()` 的死分支、`web/worker.js` 里 `findPlayer` 重复定义、`Gameplay` 顶部「怪物血 +20%」旧注释、`/jh admin` 帮助和 worker 403 里关于网页管理员的说法、`WebGui` 类注释里的页面路径。

## 未实测清单（截至 2026-12-19 晚，需要真客户端 / 真人确认；打勾的是自动测试已覆盖的）

部署与系统
- [ ] 管理模式（`7cd1fad`）：开/关、退出/重启自动关、控制台 op/deop 跟随、关后飞行和药水清理、全服提示。
- [x] MCGUI 菜单里的管理页 6 个标签在真客户端的**显示**（2026-12-19 full 截图：中文、排版、标签都正常）。
- [ ] 原生 Dialog 主菜单和确认框在真客户端里的**点击**（full 截图 12 只拍主菜单显示；服务端逻辑由箱子菜单和命令剧本覆盖）。
- [x] 合成资源包在真客户端：MCGUI 认合成包（主菜单和 16 个页面都正常）；62 件道具在背包里都是各自的图标，没有紫黑缺贴图（2026-12-19 full 截图）。
- [ ] 合成资源包：下载提示（测试里预设成自动接受，没看到真人会看到的确认框）、道具拿在手上的大小/朝向、弓拉弓动画、三叉戟手持。
- [ ] Cloudflare 质询是否拦部分玩家下载资源包。
- [ ] SkinsRestorer 皮肤是否显示（正版模式下直接显示正版皮肤；离线模式按名字拉皮肤）。
- [x] 白名单（离线模式测试服）：名单内能进、名单外被挡、`whitelist.json` 是离线 UUID（01 剧本）；`deploy.sh` 正版/离线分支（01 剧本轻量验证）。
- [x] 部署脚本加固（2026-12-21，01 剧本轻量验证）：properties 保留字面 `\u00a7`/`\t`；patches 的 `from` 按字面匹配（含 `\t`/`\`）、`to` 只把 `\n` 展开为多行且 CRLF 保留 `\r`；离线白名单合法旧文件保留控制台条目、`.deploy` 临时文件无残留，截断/损坏旧文件重建合法 JSON 且保留名单玩家；`start.sh`/`deploy.sh` 的 curl 带总超时（静态检查）与 `sh -n`。
- [ ] 部署脚本在面板真实环境：面板用的 awk 实现（mawk/gawk/busybox）、curl `--max-time`/`--retry-max-time` 在慢流下的表现、只有 wget 时的慢流（`-T` 不是总超时）；`start.sh` 本次加了总超时，**需要用户重新粘贴到面板启动脚本**才生效。
- [ ] 白名单：控制台 `whitelist add` 后几秒内能进（离线模式）；正版模式下控制台 `whitelist add` 直接按正版 UUID 记录。
- [x] 正版/离线 UUID 数据同步（2026-12-20）：21 号剧本用临时目录夹具自动验证双向同步（含 SimpleBackpack `.overflow.yml`）、备份、幂等、pending、双向 pending 目标侧后来更新保留（含正版→离线跳过与准确提示、`pending_since`/旧 state 退化）、普通 pending 复制前继续名单与中途中断续完（含预写入保留原 `pending_since`）、反向切换含 pending/rescue 保留、反向切换新失败按方向分开不混合、首次补救含成功 pair + 缺映射 pending 中断预写入 `pending_rescue=1` 及重试保留较新正版侧、目标游玩→反向保护→再切回正版完整切换保留较新目标（含 `pending_target_stamps` 基线快照与回退日期 mtime）、歧义跳过、`rescue_names` 无需同步清理、独立复核补：跨玩家共享领地指纹掩码、旧版 pending_continue_names 续完、旧版 -1 目标不存在同模式/完整切换、旧版 rescue_names 同模式与反向切换保护、mid-write 单文件写入检查点续完、`deploy.sh` 调用/失败不阻断/多版本 JDBC jar 按版本排序、SQLite/DuckDB 迁移及 SQLite `-journal` 伴随备份（`--no-mojang`，不连外网）；第七轮补：共享文件非本人改动保留 pending 且反向切换不覆盖待同步侧、旧版分号拼接多条 `pending_write` 逐条解析续完、旧版 0 哨兵完整切换时间兜底、32 位无连字符 UUID 掩码。
- [ ] 正版/离线 UUID 数据同步：真实服务器切换 `online-mode` 后正版账号进服看到旧数据、真实 Mojang 查询成功/失败（国内网络、超时 3s/4s、每次最多 3 个、总请求上限 12、`.deploy/uuid-sync-mojang-cache` 缓存命中与 5 分钟/24 小时过期）、大量玩家时的耗时；GSit/CoreProtect 只在夹具数据库验证过，未在真实插件运行中的库上切过；首次安全补救的时间比较只用夹具 mtime/真实 `timestamps.logout`/旧 `lastLogoff` 测过，未在线上真实存档上验证。
- [ ] 正版验证（线上 `online-mode=true`）：正版账号真实进服、正版模式下控制台 `whitelist add` 后直接能进（本地机器人是离线账号，测不了）。`WhitelistFix` 正版同步在临时正版模式测试服连 Mojang 手工验证过（2026-12-20：`whitelist.txt`/`admins.txt` 和旧离线 UUID 条目改成正版 UUID、控制台加的正版条目保留、查不到的名字警告一次且不写入、不写离线 UUID），失败后每分钟自动重试没有等满一分钟验证。

玩法
- [ ] 52 件月相道具逐件实际效果（尤其：浮空护腿与飞行券同时存在、搬运手套、抓宠球、不碎徽章、不死护符与 AxGraves 墓碑冲突、变身药水、回旋斧下线时归还）。
- [ ] 快马鞍：马死亡/区块卸载、插件停用/重载时属性修饰符的清理未自动化（26 号剧本验证了骑乘加成、下马清理、骑乘中拆鞍和重新装鞍再下马；这些路径靠 `tick10`/`shutdown` 的逻辑检查）。
- [ ] 月相凋零自然刷新、血量折算手感、掉落归属。
- [x] 死月拆墙和天亮复原（08 剧本：石头被拆、带数据的箱子保留、天亮后石头复原）。
- [x] 暮色世界：机器人建门、未解锁被弹开、解锁后进出（剧本 04）；三个首领的 BetterModel 模型在真客户端正确显示（静止、NoAI，2026-12-19 full 截图）。
- [ ] 暮色世界：真人建门、领地权限、首领手感（九头蛇体型大可能卡树）、模型随移动转向、待机/移动/攻击动画（截图时首领是定住的）。
- [ ] 传送请求提醒（双人）、领地飞行进出领地、飞行券到期落地。
- [ ] 商城：MCGUI 购买栏、背包满补发、网页下单后离线上线补发、对话框（设密码、搜索、写信、称号）。
- [ ] 打怪金币上限提示、Boss 击杀金币。
- [ ] 重生回床（EssentialsSpawn 覆盖修复）。
- [ ] 每日复活：真实北京时间 0 点整的自然刷新（自动化测试用 `/jh revive day` 模拟跨天，在线玩家跨点是每秒巡检提示）；真客户端被踢后的踢出画面/拒绝登录提示文案；正式 Worker 部署后的番茄档位与 `/api/server/revive`（本地 wrangler 测试版已覆盖）。
- [ ] 屏幕右侧记分板 HUD 在真客户端里的实际画面（文字宽度、右侧位置；机器人已能读到文字并验证月相/事件/番茄钟/复活番茄实时刷新）。
- [ ] 专注标签在真客户端里的显示：原生 Dialog 主菜单的专注行/在线摘要、在线玩家页好友状态 tooltip，以及记分板番茄钟行尾带 10 码点标签后的宽度（quick 只覆盖箱子回退界面和机器人读到的 BossBar/记分板文字；12 号 full 截图只拍无专注状态的主菜单/在线玩家页）。
- [ ] 连续 3/7/30 天金币加成、断签和多日跨日的真实 E2E 未跑：测试版没有日期覆盖接口，11 号只覆盖首日首番茄双倍/当前 ×1.0/下一档提示和纯函数边界，19 号只覆盖同日 25/45/60/90 分钟响应与聊天文案；跨日倍率/`effectiveStreak`（今天、昨天、提前几秒跨午夜、前天断签）由 11 号 Worker 纯函数自检、18 号 Java 自检和代码审查覆盖，真实北京时间 0 点附近跨午夜结算未实测。
- [ ] 原生 Dialog 主菜单新增的连续加成/下一级解锁行和网页「记录」新布局：原生 Dialog 靠 12 号 full 截图看（本次未跑 full）；quick 的 18 号验证箱子回退菜单，11 号验证网页记录页截图 `web-15-history` 但未人工逐张看图。菜单/等级页/网页的数值和文案有 E2E/纯函数断言，视觉排版和手机宽度未截图检查。
- [ ] 世界事件「战争」反击：猪/牛/羊在真客户端里转身、挥手、前扑和叫声的实际观感（四足模型不显示挥臂动画，靠转向+前扑+声音提示）；村民记仇结束后恢复交易/日常 AI 的完整表现。
- [x] 常态化攻城玩法（28 号剧本）：工具怪拆墙、领地保护、攻城苦力怕体型/仇恨触发/切创造取消/贴墙自爆、民兵转化/分散巡逻/装备切换/自动战斗与警报。
- [ ] 攻城怪与民兵的真客户端手感：工具怪拆不同材质方块的速率、苦力怕 1.7 倍体型及名字在真客户端的视觉、玩家躲墙后的实际压迫感；民兵外形是隐形村民 + 玩家外观 Mannequin 显示六格装备和铭牌（26.3 真客户端截图确认铁甲+一把铁剑、钻甲+一把弓正常显示，无露出的村民/第二份装备/默认描述行，生存模式左键 Mannequin 伤害转给隐形村民；12 号 full 剧本含同一段民兵截图，详见 docs/10 第 10 节），默认史蒂夫皮肤、专门模型/皮肤待用户后续替换；真实服务端高延迟下跟随手感未实测。
- [ ] 民兵模型/装备细节：弓箭手射箭轨迹与伤害手感、多个民兵围攻同一目标的站位、与玩家领地/其他插件 NPC 的交互冲突。

插件持久化与事件可靠性（2026-12-21，手工步骤见 docs/10 第 8 节）
- [x] 月相道具冷却写进玩家 PDC（09 剧本断言 `jh_cd_ore_finder` 是 30 秒后的毫秒时间戳）；[ ] 重启服务器后冷却仍在、冷却期内确实拦使用（quick 不重启）。
- [x] 事件立即确认与 `handled-events.txt` 落盘、无 `.tmp`（22/11 剧本）；[ ] `kill -9` 后重启不重复发货、关服 `flushAcksSync` 超时后下次开服只补确认（需手工停网页并 `kill -9`，见 docs/10）。
- [ ] 损坏的 `spirits.yml` 保留原文件/备份 `.bad`/拒绝写入后恢复；损坏的 `whitelist.json` 离线与正版 `checkOnline`/`applyOnline` 不覆盖并恢复（`readArray`/`writeAtomic` 纯逻辑由 24 剧本覆盖，真实文件与连 Mojang 手工验证）。
- [ ] 坏商店配置保留旧快照并告警具体商品；永久性坏 `give`/`levelup` 物品的事件只记日志并确认、不发货、不死循环（需手工改 `shop.json` 或造坏事件，见 docs/10）。
- [ ] `runMain` 调度失败时金币队列在 HTTP 线程释放 `inFlight`/`earningNow`、`ReviveManager` 异步登录线程与主线程并发写盘（代码审查保证，未做自动化竞态测试）。

文化村庄（2026-12-22）
- [x] 箱子界面全流程（30/31/32 号剧本）：放置/七文化外观与地标/保护/发现/捐赠/投票/奇观/修复重置删除/传送/商店/出售/行商/食物效果/声望上限/攻击惩罚/委托/编年史/守村战开战胜利失败中止自动预警/持久化与数据检查（32 号含纯 Java `lintAll`）。
- [ ] 原生 Dialog 的村庄页面（首页/文化档案/文化详情/村庄列表/村庄页/编年史/行商/说明）在真客户端的显示与点击：机器人经 ViaVersion 走箱子界面，Dialog 的文案/按钮逻辑没有自动化；12 号 full 截图没有新增村庄页面截图。
- [ ] 区块卸载与重启恢复：守村战进行中锚点区块卸载再加载（计时顺延、盗匪按存活算、重开后继续）、孤儿盗匪懒清理、服务器重启后 `recover()` 清掉进行中盗匪并恢复村长/守卫/告示牌/告示牌内容、损坏的 `villages.yml`/`village-players.yml` 保留原文件 + `.bad` + 停写（quick 不卸载区块也不重启，靠代码和纯逻辑检查）。
- [ ] 多人交互：多名玩家同时参与同一场守村战（参与者都记奖励）、参与者离线后靠 pending 发金币、委托奖励与出售在真实断网/超时/旧 Worker 下的重试与提示、多人同时买卖的并发（`trading` 只按玩家串行）；quick 只用机器人验证单人和正常网络。
- [ ] 正式服网络与性能：国内网络访问 Cloudflare `/api/server/charge`/`/api/server/grant` 的超时与重试；多村庄（7 文化 × 12 阶段）建造和 `alignVillage` 定时对齐在面板内存下的耗时；真客户端里 7 文化建筑外观、主题粒子、村长/守卫/盗匪的铭牌与装备观感（机器人只验方块数/地标/PDC/实体数）。

全面排错与性能优化（2026-12-23）
- [x] 跑酷新图校验（20 张全部 BFS 可达、检查点按序可达）、`ParkourMap.parse` 正反例、`/parkour list/info/coords` 与新增图 `sakura_steps` 基础断言（33 号）；[ ] 跑酷世界内交互/飞行/末影珍珠/紫颂果拦截、无会话掉虚空回大厅、竞速同 tick 距离排序、删除地图后原点不撞位。
- [x] 商店箱子确认点一次即关闭并清按钮、下单带 rid 幂等与在途锁、月相印记两阶段 rid/失败续办、`give` 超 36 格直接溢出掉落、`syncClaim` 命令失败重试、`jumpLegs` 跑酷世界禁飞（06/09/22/29 等剧本与编译）；[ ] 真实多人并发连点、真实网络超时/非 JSON 网关响应、旧 Worker 兼容路径、玩家 PDC 跨重启续办印记。
- [x] 网页注册 5 分钟窗口/IP 限流、`buy`/`grant` 全部 kind 的 rid 去重与冲突 409、前端结算退避重试/集中释放锁屏和全屏/购买防连点/过期页面回写丢弃、索引与 `last_sync` 60 秒刷库（11/29 号与 mock/VM 自检）；[ ] 真实 Cloudflare 部署、手机浏览器锁屏/全屏行为、长时间断网后的结算重试。
- [x] 村民守卫只对玩家攻击免疫（村长为设无敌；盗匪等非玩家可打伤守卫）、区块未加载不误判守卫死亡、区块加载清理孤儿/重复守卫、攻城工具怪不拆村庄保护方块、民兵外观 5 tick 同步、失物补刷 5 秒检查（28/30/31/32 号）；[ ] 真实高延迟下民兵外观跟随的观感（0.2 格传送阈值可能短暂滞后）。
- [x] 可复现 jar、首次部署写入 `properties.txt`、测试进程信号退出判定、`resolve.py` 复用旧 lock 同 URL sha、`build_assets.py` 本地缓存（离线编译与脚本自测）；[ ] GitHub Actions 的缓存复用仍需在 workflow 里加缓存步骤（本机 token 无 workflow 权限，未改 `.github/workflows/**`；`resolve.py` 同 URL 原地换文件的风险见脚本注释）。

跑酷链接导入（2026-12-23）
- [x] links.txt 模板/JSON 链接自动导入（重名 id 加后缀、名字难度覆盖、状态方块、TNT 清除、立刻可玩记 PB）、Sponge v3/v2、原版结构 `.nbt`、Litematica 多区域负尺寸跨 long 位打包变草稿并摆放（危险方块/液体/含水清除、梯子/脚手架显式状态保留、箱子物品丢弃）、草稿对玩家不可见、错误链接/坏 JSON/未知方块/超大/旧版 MCEdit/网页/zip/格式错误中文提示、文件不变不自动重试、手动 linkscan/mapretry、修复后重试成功、管理员 GUI 列表/草稿编辑/快捷栏右键设点/撤销/非法位置拒绝/保存、玩家通关记 PB、有人玩时拒绝删除、GUI 删除清方块/原点/文件/成绩且不影响相邻图、命令 mapedit/mapset/mapsave/mapdelete、编辑中关闭管理模式自动退出并恢复、命令与 GUI 取消导入并清方块/原点/草稿、非管理员拒绝、内置图不能编辑删除（35 号剧本）；33 号回归（20 张内置图、单人/练习/竞速）。
- [ ] 真实外部网络下载：连接超时/30 秒请求超时/重定向 0–5 次及超过 5 次/`Content-Encoding: gzip` 响应/8 MiB 上限边界、32 MiB 解压炸弹和 8,000,000 体积上限的实际拦截（quick 只用本地 HTTP 小文件，没测真外网和超大文件）。
- [ ] 重启后草稿、草稿起终点进度、原点、links-state 指纹恢复与不自动重试；`parkour/` 世界被删重建后草稿按原点重放；`maps/*.json` 启动加载时重复 id/文件名与 id 不一致/坏文件的跳过日志（quick 不重启）。
- [ ] 管理员编辑时离开跑酷世界/直接下线/插件停用（`onDisable`）的恢复路径；真客户端在跑酷世界里右键脚下方块（`RIGHT_CLICK_BLOCK`）和 GUI 原生 Dialog 确认框显示/点击（机器人走箱子确认框和右键空气）。
- [ ] 真实客户端里导入地图的方块状态观感（楼梯/梯子/脚手架朝向、危险方块已清）、多人同时编辑同一草稿/地图的拒绝提示、超大地图（接近 120×200×120）编辑与保存性能。
