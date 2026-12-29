# 03 自写插件 MiniWorld（custom/jianghu）代码地图

- 路径：`custom/jianghu/`，Gradle Kotlin DSL，`compileOnly("io.papermc.paper:paper-api:26.3.build.277-stable")`，Java 25（`options.release = 25`），产物固定叫 `jianghu.jar`。
- `plugin.yml`：`name: MiniWorld`（数据目录 `plugins/MiniWorld`，旧目录 `plugins/JiangHu` 由 `deploy.sh` 自动迁移；jar 仍叫 `jianghu.jar`，权限节点仍是 `jianghu.*`）、`main: site.zefx.jianghu.JiangHu`、`api-version: '26.3'`、`softdepend: [LuckPerms, GriefPrevention, Essentials]`。
- 命令：`/web`、`/menu`（别名 `菜单`、`cd`）、`/jh`、`/shop`（别名 `商店`）、`/spirit`（别名 `精灵`，精灵图鉴/结契/召唤/技能）、`/parkour`（别名 `pk`，跑酷世界菜单与游戏）、`/zao`（别名 `匠造`，打开匠造台箱子界面）、`/cun`（别名 `/村公所`，打开村公所箱子界面）。
- 权限：`jianghu.use`（默认所有人）、`jianghu.admin`（默认 OP）、`jianghu.tpcd.75`、`jianghu.tpcd.50`、`jianghu.trail.basic`、`jianghu.trail.advanced`、`jianghu.fly.claim`、`jianghu.title`（都默认 false，由等级分组给）。
- 资源：`config.yml`、`pack/`（道具外观，`files.txt` 是清单，`credits.txt` 是署名）、`parkour/maps/*.json`（跑酷地图，由 `scripts/gen_parkour_maps.py` 生成，格式见 docs/parkour-maps.md）。
- **对其他插件一律用反射**（GriefPrevention、Essentials、BetterModel），不加编译依赖；对方没装或接口变了就降级（打一行警告，不报错退出）。改这些地方时保持这个风格。

## 1. 类一览

| 类 | 职责 | 关键方法 |
|---|---|---|
| `JiangHu` | 主类。开服初始化、生成/注册密钥、每 5 秒同步网页、处理网页事件、命令、进度条、飞行守卫、粒子尾迹、传送冷却、收费命令、未解锁提示、聊天确认、TPA 提醒、进服提示（[打开菜单] + [先看新手指南]）、家和领地数据/改名、异步回调主线程调度与网页配置快照 | `onEnable`、`runMain`（所有异步 HTTP 回调统一切回主线程，插件停用/调度失败只警告一次并返回 false）、`sync`/`requestSync`（`sendSync` 发送（body 含 `admins` 管理员名单）；`requestSync` 管理操作后补拉一轮，进行中则用 `resyncRequested` 完成后补跑一次）、`handleSync`（仅数据变化或处理事件时刷新加成、精灵、HUD；复活对账每轮保留；单条事件异常隔离；已处理 id 落盘、重复 id 只补确认；处理完立即 `flushAcks`）、`loadConfig`（按 ranks.json/shop 结构校验必需字段后深拷贝，主线程再校验商店物品/附魔/飞行券并整对发布 `ranks`/`shop` 快照，坏配置保留旧快照并告警具体商品 key/id）、`handleEvent`、`parseGive`（附魔书 3 段/等级合法、Material 存在且是物品；`MoonItems.DEFS` 里的自定义道具如 `build_wand` 也接受）、`canFit`、`give`（返回 boolean；优先识别 `MoonItems.DEFS` 自定义道具并调用 `MoonItems.give`，否则按普通物品发货）、`flushAcks`/`flushAcksSync`/`loadHandled`/`saveHandled`（`handled-events.txt` 原子写，最多 2000 条；关服同步补确认）、`heal`、`focusLabel`/`sanitizeFocusLabel`/`runningEnd`/`focusRemainingMinutes`/`focusStatus`（专注标签清洗：去 `§` 色码/控制与零宽双向字符、空白压成单空格、按码点最多 10 个（超过取前 9 个 + `…`）；只读 `running_label` 字符串，缺失/异常类型返回空串；`running` 安全解析）、`streakMult`/`nextStreakTier`/`normalizeStreakBonus`/`rankHasReward`/`nextUnlockRank`/`nextUnlockOf`/`streakDays`/`streakMultOf`/`streakNextOf`/`streakLine`/`nextUnlockLine`/`nextUnlockWhenText`/`focusEventText`（连续 3/7/30 天倍率；空档等级顺延；`next_unlock`/`streak_next` 缺字段时按 `streak` 和 `ranks` 回退、明确 `null` 时尊重最高档/满级；`focus` 事件备注顺序「今日首个双倍、连续 N 天金币 +P%、今日复活还剩 L 次」，旧事件缺新字段时输出逐字相同的旧文案；`streak_bonus` 兼容 0<x<1 分数）、`onlineSummary`（「在线 N 人 · 专注中 M 人」，含自己）、`tickBars`（本人 BossBar 标题：有标签「专注中 · 标签 · 还剩 mm:ss」，无标签旧格式；纯 `Component.text`）、`flyGuard`、`inOwnClaim`、`trails`、`onCommand(PlayerCommandPreprocessEvent)`、`canonicalLabel`（命令别名/命名空间归一到 Bukkit 命令主名）、`riskyCommand`、`askConfirm`/`doConfirm`、`unlocked`、`paidGate`/`utilityPrice`/`sendCharge`/`chargeResult`/`retryCharge`/`paid`/`refundCharge`（`charging` 覆盖重试全程的在途扣费保护、死亡不收费、不确定时同一 `rid` 退避重试、未执行/离线/死亡用 `/api/server/grant` 退款并限频告警）、`tpGate`/`tpReady`/`tpMark`/`tpAcceptMover`（共享传送冷却，成功后计时）、`onTpCheck`/`onTpDone`（`PlayerTeleportEvent` 校验/记录）、`hookTpa`/`notifyTpa`、`openMenu`（page 以 `guide`/`revive` 开头直达新手指南/今日复活，`village*` 打开文化村庄首页，其余回主菜单）、`menuPage`（`/menu guide|revive` 及中文别名解析）、`run`（菜单按钮执行命令，走同样的检查）、`renameHome`、`renameClaim`、`jh()`（/jh 子命令，`village|villages|村庄|文化村` 转给 `villages.command`，控制台和补全同）、`villages`（`VillageManager` 字段，`onEnable` 构造并 `enable()`、`onDisable` 调 `shutdown()`） |
| `Api` | 和网页通信（`java.net.http`），请求头 `x-server-key`、UA `JiangHu-Bridge/1.0`；`post`/`get` 统一给正常返回加 `_status`，解析失败/空响应/HTTP ≥400 缺 `error`/网络异常返回 `{error, _status}`（网络异常 `_status` 为 0，并带 `_not_sent`/`_why` 给金币队列判断能否安全重试） | `post`、`get`、`parse`、`failed`、`notSent`、`failureReason`、`base`、`key` |
| `Gameplay` | 月相（血/黑/死月）、全生物血量倍数、打怪金币、飞行速度、右键收割、重生回床、一人睡觉 | `tick`、`startMoon`、`endMoon`、`empower`、`deathTick`、`cleanupDeath`、`hpBoost`（敌对和友好缺省都 1.5）、`onDeath`、`queueCoins`、`flushCoins`/`coinResult`/`earned`/`retryLater`/`retryUncertain`/`giveUp`（HTTP 回调走 `runMain`，调度失败时在 HTTP 线程释放 `inFlight`/`earningNow`；金币队列：同一玩家串行、成功才扣、明确未入账退避重试；`PendingCoins` 记 `rid`/`sent`，不确定失败用同一 `rid` 和金额退避重试，最多 `MAX_UNCERTAIN_FAILURES` 次才放弃）、`cycleFly`、`maxFlyMultiplier`、`onHarvest`、`onRespawnEarly/Late` |
| `LevelBonus` | 专注等级属性加成、掉宝倍数 | `values(lv)`、`dropMultiplier`、`refresh`、`summary` |
| `MoonItems` | 道具表 `DEFS`（池 1–6 为月相/暮色/首领，7 = 商店道具如 `build_wand`（底层火焰棒，资源包自绘贴图），不参与掉落）、生成道具、外观标记、掉落、印记兑换、领地/伤害预检工具、冷却工具（存玩家 PDC `jh_cd_<道具id>`，重启不丢）、`/jh give` | `create`、`look`、`refreshLook(s)`、`id`、`is`、`give`、`consume`、`takeOne`、`cooldown`/`ready`/`resetCooldown`、`canBreak`/`canPlace`/`mayHurt`/`hurt`、`inAnyClaim`、`claimState`（三态领地查询，反射异常告警一次并返回 null，选址保守按领地内处理）、`randomFrom(pool)`、`onKill`、`redeemMarks`（两阶段 rid 存玩家 PDC，先发金币再发称号，全部成功后扣三枚印记，可续办）、`grant`/`grantRetry`（带 rid，不确定时同 rid 重试，HTTP 回调走 `runMain`） |
| `MoonPowers` | 所有月相道具的效果（1660 行，按道具分段，段标题 `// ---------- 名字 ----------`） | `onShoot`、`onHit`（箭）、`onMelee`/`onMeleeAfter`、`onUse`（右键分发，`build_wand` 转 `BuildWand`）、`onUseEntity`（抓宠球、缰绳）、`onBreak`（范围镐/熔炉镐/连锁斧）、`onHoe`、`onDrink`、`onHurt`/`onLethal`（幽灵外套等）、`onToggleFly`（二段跳）、`onTarget`（月影斗篷）、`onDeath`（不死护符）、`onAnvil`（不碎徽章）、`doubleJump`/`releaseDoubleJump`、`tick10`（穿戴效果、快马鞍：`saddleHorses` 记录加过属性的马，下马/马消失/关服时 `unmodSaddle` 清理）、`shutdown` |
| `BuildWand` | 建筑魔杖（商店道具 `build_wand`，底层火焰棒 + 资源包自绘贴图）：右键实心方块面选两个斜对角落点（点击面外侧相邻一格），第一次记住落点和材质并提示「已选第一个角，再右键另一个角」，第二次把两落点确定的平面（水平面、竖直墙、同轴直线）铺满，材质取先点的那种方块；`PENDING` 按玩家记待选第一角，30 秒过期，右键空气不处理；一次最多 64 块（按所选矩形格数算，含已有方块），超过提示「这个面有 N 块，最多一次 64 块」；两角须同一世界、同一平面（共享至少一个坐标）且不同位置，否则提示；只替换空气/液体、不覆盖已有方块，跳过已有方块和领地拒绝的格子（每格发模拟 `BlockPlaceEvent` 走 `canPlace` 检查）；黑名单/重力/非实心方块不能铺（提示「这个方块不能用魔杖铺」），技术/破坏性方块黑名单不变；生存需背包有同种方块（没有提示「背包里没有这种方块」），按实际放置数扣背包、不够铺到用完为止，创造不消耗；按固定顺序铺（水平面先 X 后 Z，竖直面先水平轴、Y 从下往上，同轴直线按坐标递增）；所有格都放不了提示「这个面没有能放的位置」并重置冷却；成功提示「已放置 N 块」；冷却 0.5 秒 | `use`（由 `MoonPowers.onUse` 分派） |
| `SpiritManager` | 精灵系统：6 种精灵（猫/狼/鹦鹉/美西螈/狐狸/兔子）、抓宠球结契（成功后消耗 1 个主手抓宠球，失败不消耗；普通动物收放不消耗）、`spirits.yml` 持久化（缺失当空；损坏时保留原文件、备份 `spirits.yml.bad`、严重告警并停止写盘，避免覆盖原数据；正常保存同目录 `.tmp` + 原子替换，失败删 `.tmp` 并告警）、实体跟随、专注 10/55 小时解锁三阶技能、被动事件与主动技能、`/spirit` 命令 | `Species`、`bindFromHand`（写盘并清掉球内数据用 `MoonItems.consume` 扣主手 1 个，最后一个清空手持槽）、`handBallSpecies`、`maybeStarter`、`summon`、`recall`、`useSkill`、`tier`/`hours`、`tick`、`onSync`、`save`、`quit`/`shutdown`、`command`、`tab`、`onJoin`/`onQuit`/`onRespawn`/`onChangedWorld`、`onTarget`/`onSpiritDamage`/`onSpiritAssist`/`onSpiritDeath` |
| `MoonWither` | 月相凋零 | `setup`、`onMoonStart`、`naturalSpawn`、`adminSummon`、`onBuild`、`onHurt`（血量倍数折算）、`onAttack`、`onExplode`、`onDeath`、`idleCheck` |
| `WorldTune` | 给主世界以外的世界收紧性能：视距/模拟距离、刷怪上限、怪物刷新间隔、可选世界边界；新世界 5 秒内自动套用 | `start`、`stop`、`tuneAll`、`tune` |
| `WorldEvents` | 主世界世界事件：战争/饥荒/瘟疫/死亡，按游戏内天数（20 分钟 = 1 天）调度，持续 10–30 天，无事件日 5–50 天（最多 50 天），事件期间固定天气，`world-events.yml` 持久化，管理员命令/菜单 | `Event`、`start`、`end`、`tick`、`command`/`status`/`tab`、`absoluteDamage`（绝对伤害，尊重取消/图腾/幽灵外套）、`onAttack`/`tickRage`/`onDeath`、`RetaliateGoal`（Paper `MobGoals` 自定义 Goal，优先级 0、MOVE+LOOK，盖过动物逃跑的 `PanicGoal`；用 `Pathfinder.moveTo` 追人，`inMeleeReach` 按原版近战距离判定，`warStrike` 同步做转向/挥手/前扑/叫声和伤害）、`rageTarget`/`attachWarGoal`/`removeRage`/`removeSpeedBoost`/`clearRage`/`clearSpeedBoosts`（GoalKey `miniworld:war_retaliate`；只清理非 `Enemy`，敌对怪记仇到期/事件结束不动目标与寻路；`tickRage` 兜底清残留加速）、`writeState`（`.tmp` 原子写）、`onExhaustion`/`onHurtForFamine`、`onCreatureSpawn`/`tickPlague`/`spawnPlagueGroup`/`cleanupPlague`/`enforcePlagueLoaded`、`onPlayerDeath`/`onLogin`、`applyWeather`/`releaseWeather`、`ruleLines`/`remainingDays`/`nextEventDays`、`shutdown` |
| `SiegeMobs` | 常态化攻城怪：主世界带工具敌对怪自动标记并启用捡装备；按「玩家 UUID + 最后目击点」记忆仇恨，沿视线找挡路方块并按工具类型拆（斧/镐/锹/锄/剑，硬度上限，领地内不拆），拆够上限/记忆过期/玩家离线死亡换维度远距清仇；自然刷新苦力怕按概率转 1.5–2 倍攻城苦力怕，先见在线玩家才靠近，贴墙/贴身/到目击点蓄力，无有效仇恨或进领地/创造/离线取消引信并在 `ExplosionPrimeEvent` 兜底；村庄实体（`village_role` 为 `raider`/`lost_item`）不当工具怪 | `toolEligible`、`isVillageEntity`、`markToolMob`、`markSiegeCreeper`、`tick`/`scan`、`onSpawn`/`onEntitiesLoad`/`onPickup`/`onTarget`/`onDamagedByPlayer`、`acquire`/`valid`/`clearAggro`/`forgetPlayer`、`findBlocker`/`breakBlock`、`tickCreeper`/`onPrime`/`onExplode`、`cfg` |
| `MilitiaManager` | 村民民兵：注册「民兵徽章」3×2 配方（纸 + 两铁锭 + 绿宝石），右键成年村民转化（设有主人/据点/序号、禁繁殖交易、加血、持久化）；只捡玩家主动丢出并带标记的武器/盔甲，剑斧→战士、弓弩→弓箭手，盔甲按材质升级并掉回旧装备；按黄金角方位分散巡逻、索敌优先攻城怪/工具怪、同一目标最多 N 人围攻、近战/射箭与警报音效；民兵本体是隐形村民（对客户端取消实体跟踪并 `hideEntity`，村民不显示名字，只负责 AI/战斗/拾取/掉落），每只民兵配一个玩家外观 Mannequin（PDC `militia_visual` 存民兵 UUID，可见/不可碰撞/静音/无重力/静止/非无敌/不持久化）每 tick 同步位置、朝向、铭牌和六格装备（HAND/OFF_HAND/HEAD/CHEST/LEGS/FEET，只有变化时才 teleport/`setItem(...,true)` 发包），攻击时 Mannequin 挥手、村民受击时播受伤动画，默认描述用 NMS `setHideDescription(true)` 隐藏；所有伤害事件取消，玩家近战/弹射物单点伤害转给后面的村民（爆炸/环境伤害不转交防双倍），交互/索敌/死亡掉落兜底；死亡、失效、区块扫描和 `shutdown` 时 `remove()` 清理，绝不让 Mannequin 掉装备 | `registerRecipe`、`onPrepareCraft`、`onInteract`、`onPlayerDrop`/`onPickup`/`onOpen`、`convert`/`applyTraits`/`registerLoaded`、`tick`/`tryPickup`/`updateCombat`、`equip`/`dropOld`、`findTarget`/`countAttackers`、`idlePatrol`/`groundNear`、`shoot`/`melee`、`alarm`、`onVisualHurt`/`onVisualInteract`/`onVisualInteractAt`/`onVisualTarget`/`onMilitiaHurt`/`onTrack`、`ensureVisual`/`removeVisual`/`tickVisuals`/`syncVisual`/`hideVillager`/`hideDescription`/`isVisualEntity`/`shutdown`、`command`/`knownOrderAction`/`applyOrderAction`/`followBlockReason`/`followOwner`/`safeCatchupTeleport`/`onHornUse`/`isHorn`/`isInteractiveBlock`/`blowHorn`/`enterRally`/`restoreFromRally`/`menuEndRally`/`rallyRemote`/`enabled`/`isEnabled`（玩家 `/jh militia order` 用 `args[2]`，未知模式明确拒绝；`follow` 仅主人在线且同世界、管理员/非本人拒绝；`followOwner` 卡住/无进展才追传且受 `rally-max-distance` 限制并避开领地；号角主副手防双触发、可交互方块放行；菜单/命令/配方/吹号统一 `enabled()` 检查） |
| `RumorManager` | 传闻奇遇（绿宝石买模糊传闻纸条 → 主世界野外三类小营地探索）：`rumors.yml` 记录 `camps`（id/类型/kind/坐标/箱子坐标/`looted`/`seq`/时间）与每日限购计数，原子写 `.tmp`；周期每 20 秒检查 `nextSpawnAt`（O(1)），按 `auto-spawn-interval-hours` 与 `max-active-camps` 在主世界在线玩家外环带随机生成 1～2 处营地（只选已加载区块（`allowNewChunks=false` 不加载/生成；随机候选对齐单区块，兜底 `spawnCamp` 每次最多生成 1 块，`spawnat` 最多 4 块），`HeightMap.MOTION_BLOCKING_NO_LEAVES` 9 点高差与自然地表筛选，拒绝占地内含已有容器/人工方块；排除水/岩浆/树干树叶/陡坡/世界边界，用 `moonItems.claimState` 对占地含边距的 2 格网格逐点检查并保守处理反射异常、`plugin.villages` 文化村庄与出生点保护半径、其他营地间距）；三种固定原型小建筑 `buildCamp`（`setBlockData(..., false)` 不触发物理，只覆盖空气/可替换物/树叶），主奖励直接放原版 `Chest`（只放全新容器并校验为空，`addItem` 失败告警；`fillLoot`/`fillInto`/`ensureContainer`/`isEmptyInventory`）（附魔书/绿宝石/钻石/金苹果/铁锭/概率鞍或指南针 + `makeStoryPage` 按 `(seq-1)%5` 的 5 篇「行商手札 · 残页」`WRITTEN_BOOK` + 命名「商队铜铃」`BELL`），食物放 `Barrel`；**永不做过期删方块**；`tickWithMode` 每轮独立调用 `pruneOldRecords`：超过 `track-days` 不论是否 `looted` 都剪、已加载区块中主箱缺失（`chestMissing`）也剪、非当日 `buyers` 清理。`buyNote` 先查冷却/每日限 `daily-buy-limit`/绿宝石数量（不足直接拒绝，不选址不生成营地）再扣绿宝石物品；全服无未搜刮营地时现场兜底 `spawnCamp`，非主世界提示按主世界出生点算，固定入口在 `MenuGui.openRumors`/`DialogMenus.openRumors`、主菜单与 `VillageGui.openHawker` slot 48 / `VillageDialogs.openHawker` 固定按钮；`readNote` 按玩家当前位置算八方位、50 格宽距离区间和朝向差（含左转/右转角度），不输出精确坐标并刷新 Lore；纸条 PDC 只存 `rumor_note_camp`（id）/`rumor_note_world`，不存精确坐标，读时查 live `camps`，旧 `rumor_note_pos` 兼容回退，记录失效提示已过时；`InventoryOpenEvent` 查内存 `containerIndex` 首次开主箱置 `looted=true`（开木桶不置 `looted`） | `enable`/`shutdown`、`tick`/`debugScheduledRun`、`checkSite`/`buildCamp`/`spawnCamp`、`buyNote`/`readNote`/`readFirstNote`/`createNote`、`onInteract`（主/副手防双触发、可交互方块放行）/`onInventoryOpen`、`openRumorsUi`、`command`/`pruneOldRecords`/`chestMissing`/`hasArtificialBlock`/`isArtificialBlock`/`fillLoot`/`fillInto`/`debugSummary`/`debugCamp`/`debugLoot`/`debugNoteCamp`/`debugNotePdc`/`debugAgeCamp`/`debugPrune`/`debugOpenBarrel` |
| `ReviveManager` | 每日复活：基础 5 次/天 + 网页番茄（25/45/60/90 分钟 = 1/2/3/4 个）各加 1 次；用完后再死踢出并锁定，拿到新番茄重登自动扣 1 个进服；北京时间 0 点刷新；`revives.yml` 持久化（`.tmp` 原子写，`onSync` 合并一次写盘；非主线程触发的状态变更经 `plugin.runMain` 回主线程写盘，`findUuid` 同步并统一锁 `players`），`/jh revive` 命令（reset 单人/全部走 `resetOne`/`resetAll`，锁内只改内存和主线程写盘，消息在锁外由调用方发）；`hudCounts`/`snapshot` 是只读快照（跨日按重置后数值返回，不建记录、不写盘） | `today`、`dailyLives`、`remaining`、`state`、`record Snapshot`、`snapshot`、`applyTomatoes`、`onSync`、`onFocus`、`checkDayRollover`、`onPreLogin`/`onLogin`/`onJoin`/`onQuit`、`onDeath`、`statusLine`、`hudCounts`、`resetAll`、`resetOne`、`command`/`tab`、`shutdown` |
| `ScoreboardHud` | 屏幕右侧记分板 HUD：每玩家独立 Scoreboard/侧边栏 Objective，隐藏红字分数；显示境界/等级、累计专注、金币、今日专注、连续天数、今日复活/番茄、下一境界或番茄钟倒计时（本人有专注标签时在番茄钟行尾追加 ` · 标签`，不增删/重排行）、月相、世界事件（关闭时显示「已关闭」）；末尾追加口渴/理智两行（`Vitals.hudLines`：有资源包用独立字体 `jianghu:hud` 的 10 格图标，没包回退纯文字 `口渴 60/100`、`理智 72/100`；网页缓存为空显示「正在同步网页数据…」时也显示）；缓存境界行/固定行，缓存字段缺失或类型异常时用默认值/跳过，单玩家刷新异常隔离并限频日志 | `tickAll`、`refresh`、`tick`、`lines`、`rankLine`、`onJoin`/`onQuit`、`shutdown` |
| `Vitals` | 口渴值与理智值（见 docs/02 第 26 节）：生存/冒险在线口渴缓慢下降（0 时周期自伤，自伤不扣理智）；水瓶/水桶/水边空手喝水共用冷却（水桶喝完变空桶、不误放水）；连续清醒超阈值掉理智、实际受伤扣理智（2 秒冷却，尊重取消/`MoonItems.checking`/自身口渴伤害/创造旁观）、头晕时刷新反胃+缓慢并使 `REGEN`/`SATIATED` 回血乘倍率（不手动删玩家已有同名效果）；真正睡过一晚恢复理智+少量口渴并清零清醒；死亡重生回满口渴/理智并清零清醒，下一 tick 恢复死亡时饥饿三值（快照内存 Map 24 小时 TTL，下线不清，创造旁观不动，跑酷/每日复活兼容）；状态存玩家 PDC、内存缓存；HUD 两行图标/纯文字回退（独立字体 `jianghu:hud`，PUA `\uE100`–`\uE103`） | `hudLines`、`command`、`tickAll`/`tick`、`onJoin`/`onQuit`/`onDeath`/`onRespawn`/`onTimeSkip`/`onDamage`/`onRegain`/`onConsume`/`onInteract`、`shutdown`、测试辅助 `debug*` |
| `ToolForge` | 匠造台（仿匠魂的工具锻造，见 docs/02 第 27 节）：7 种材料（木/石/铜/铁/金/钻石/下界合金）、6 种部件（镐头/剑刃/斧头/锹头/手柄/绑定结，消耗 3/2/3/1/1/1）、4 种工具（镐/剑/斧/锹）；按公式算耐久/挖掘速度/攻击伤害/攻击速度和不重复材料特性（加固 I、防火），生成部件/工具物品并写数据组件；箱子界面主页、做部件（6 行 × 7 材料列）、材料图鉴、选工具→选头→选柄→选绑定结→确认组装；`/uitest tinkers` 测试辅助 | `stats`、`createPart`、`createTool`、`openHome`、`openParts`、`openMaterials`、`openAssemble`、`openHead`/`openHandle`/`openBinding`、`openConfirm`、`craft`、`confirmAssemble`、`onClick`/`onDrag`/`onQuit`、`debugHand`/`debugOpen`/`debugGivePart`/`debugGiveTool` |
| `VillageHall` | 村公所（星露谷风格，见 docs/02 第 28 节）：按玩家存 `villagehall.yml`（`name`/`hearts`/`bundles`/`done`/`day`/`soldToday`/`helpDone`/`heart10`，读取容错、`.tmp` 原子写、每次访问按北京时间 `todayEpochDay()` 跨天重置）；5 个收集包（农夫/渔夫/矿工/采集/厨师，4 项材料逐项提交，完成发金币+好感+全服广播）、出货箱 20 项收购（左键 1 份/Shift 全部，每日 10 金币上限）、每日求助 8 项池按日期取当天项、好感 0~10 五档称谓与 10 心回礼（50 金币+金苹果）；所有发币只调 `VillageTrades.grantCoins`；箱子界面（Holder 取消点击/拖拽，全原版图标和中文文字，无资源包、无 PDC）；`/uitest stardew` 测试辅助 | `openHome`、`openBundles`、`openBundle`、`openShip`、`openHelp`、`submitReq`、`sell`、`submitHelp`、`addHeart`、`onClick`/`onDrag`、`load`/`save`、`debugInfo`/`debugHelp`/`debugHearts`/`debugReset`/`debugOpen` |
| `ParkourManager` | 跑酷世界：专用虚空世界 `parkour`（超平坦空气、固定白天/和平、不刷怪/不燃烧/无随机刻、无伤害、冒险模式、大厅 7×7 石台）+ jar 里的 `parkour/maps/*.json` 地图（首次用到时从地图 id 排序序号起找第一个没被已有原点占用的 128 格网格位置，原点 `(128 + 列号×128, 64, 行号×128)`，已有原点永不挪动，记在 `parkour-placed.yml`）；起点/检查点/终点粒子圈（每 0.5 秒、每个标记附近 48 格内有玩家时画一次）；禁止非 PHYSICAL 交互、禁止飞行/二段跳、禁止末影珍珠/紫颂果传送（`onInteract`/`onToggleFlight`/`onTeleport`），tick 每 tick 清跑酷世界玩家 `allowFlight`/`flying` 并把没有会话掉出地图的玩家送回大厅；竞速名次按用时→离终点水平距离→名字/UUID 确定（`compareFinish`/`assignRanks`）；三种模式 SOLO/PRACTICE/RACE（离开起点计时、检查点按顺序、终点判定、限时超时、掉虚空回上一检查点；竞速每图一房、5 分钟无开始解散、房主 `/parkour start` 3 秒倒计时、名次广播、不记 PB）；`parkour.yml` 存 PB 和通关次数（`.tmp` 原子写）；无 `config.yml` 项、**不用 PDC**；原生 Dialog 列表/单图页 + 旧客户端聊天可点菜单；`/parkour`（别名 `/pk`）命令：无参数/`menu`、`list`、`play`、`race`、`start`、`leave`、`pb`、`top`、`info`、`coords`（及中文别名），控制台可用 `list/top/info/coords`；管理员命令 `linkscan`、`mapedit`、`mapset`、`mapsave`、`mapcancel`、`mapdelete`、`mapretry`（都要求 `AdminMode.active(sender)`，控制台带 `jianghu.admin` 可用 `linkscan`/`mapretry`/`mapdelete`，`mapedit`/`mapset`/`mapsave`/`mapcancel` 仍要求游戏内玩家）。另有链接导入/编辑器接入：构造时创建 `ParkourImporter`/`ParkourEditor` 并注册编辑器监听器、`importer.start()`；启动 `loadMaps()` 除 jar 内置 20 张外还加载 `plugins/MiniWorld/parkour/maps/*.json`（`importedIds`/`importedFiles` 跟踪，内置优先，重复/无效跳过并记日志）；`world()` 新建世界时 `placeDraftsOnFreshWorld` 重放草稿；`placeLayers` 支持带状态 BlockData、显式状态不覆盖自动修正；`clearBox`/`allocateOrigin`/`setOrigin`/`removeOrigin`/`registerImportedMap`/`replaceImportedMap`/`removeImportedMapMemory`/`markPlaced`/`rebuildMarkersNow`/`removeRecordsForMap`/`mapInUse`；tick/交互/换世界/下线对编辑中的管理员特殊处理 | `WORLD`、`Mode`、`Session`、`Racer`、`Race`/`RacePhase`、`loadMaps`、`loadData`/`saveData`、`loadPlaced`/`savePlaced`、`world`/`worldIfLoaded`、`setupRules`、`buildLobby`、`ensurePlaced`/`freeOrigin`、`place`/`placeLayers`/`clearBox`、`addMarkers`/`rebuildMarkers`/`rebuildMarkersNow`/`particles`、`rememberOrigin`、`enterParkour`、`newSession`、`dropCurrent`、`play`、`leave`、`voidBack`、`complete`、`recordSolo`/`bestOf`、`raceJoin`、`raceStart`、`tickRaces`、`dropFromRace`、`raceTimeout`、`raceFinish`/`compareFinish`/`assignRanks`、`checkRaceEnd`/`finishRace`/`disbandRoom`、`tick`、`fmt`、`command`、`openMenu`、`openDialog`、`openMapDialog`、`chatMenu`、`importer`/`editor`、`mapById`/`hasMap`/`isImportedMap`/`importedFile`/`importedMaps`/`originOf`/`allocateOrigin`/`setOrigin`/`removeOrigin`/`registerImportedMap`/`replaceImportedMap`/`removeImportedMapMemory`/`markPlaced`/`removeRecordsForMap`/`mapInUse`、`shutdown`、事件 `onBreak`/`onPlace`/`onDamage`/`onFood`/`onDrop`/`onPickup`/`onCreatureSpawn`/`onInteract`/`onToggleFlight`/`onTeleport`/`onGameModeChange`/`onChangedWorld`/`onJoin`/`onQuit`/`onRespawn` |
| `ParkourMap` | 单张跑酷地图的数据模型：从 `parkour/maps/*.json` 解析 id、名称、难度、tags、description、palette、layers、start、checkpoints、finish、spawn_yaw、time_limit（局部方块坐标）。`MAX_SX=120`、`MAX_SY=200`、`MAX_SZ=120`、`MAX_BLOCKS=200000`；`blockData(raw)` 用 `Bukkit.createBlockData` 校验/创建带状态的 BlockData（补 `minecraft:` 前缀，必须是方块）；`parse` 严格校验 palette 方块（最多列前 5 个不支持）、layers 形状/字符、非空气方块数、尺寸（中文报错）、start/checkpoints/finish 在范围内；失败抛 `IllegalArgumentException`，格式/校验见 docs/parkour-maps.md | `MAX_SX/MAX_SY/MAX_SZ/MAX_BLOCKS`、`blockData`、`parse`、`checkBounds` |
| `ParkourFormats` | 链接文件的下载/格式识别/转换（纯 JDK+Gson，异步线程调用；Bukkit 校验在 ParkourImporter 主线程做）：`prepare(byte[])` 按内容识别跑酷地图 JSON、Sponge v3/v2、原版结构 `.nbt`、Litematica `.litematic`（坏 JSON/旧 MCEdit/zip/HTML 等给中文 `ImportError`）；`normalizeBlock` 统一小写/补前缀/排序属性，去掉 `waterlogged`；危险方块表（`DANGEROUS`：命令方块系列/结构方块/拼图/刷怪笼/试炼刷怪笼/宝库/活塞/TNT/重生锚/末影水晶/发射器/投掷器/传送门/火等）、液体表、空气表；`convert(CellSource)` 裁剪空边界、算包围盒/方块数/尺寸上限、**顶部自动补一整层空气**（原始高度到 200 层报「地图太高…最高只能 199 层」）、分配 BMP 单 char 调色板（ASCII 33–126 去 `.` 再选其它，耗尽报中文错误）、生成 palette/layers、汇总「已移除 N 个危险/液体方块（…）」「已清除 M 处含水状态」警告；Sponge varint 第 6 字节前（`shift >= 35`）拒绝「数字太长」，Litematica Position/Size 用 long 读取并做 ±3000 万坐标/800 万体积检查（极端负尺寸中文报错）；`prepareJson` 对 JSON 里的危险方块/液体/含水同样清成空气并计数；`validateBlocks` 主线程校验 palette；`buildMapJson` 输出地图 JSON | `MAX_DOWNLOAD`、`ImportError`、`Kind`、`Norm`、`Converted`、`Prepared`、`prepare`、`prepareJson`、`normalizeBlock`、`cleanText`、`sanitizeMapId`、`normalizeDifficulty`、`baseOf`、`warning`、`validateBlocks`、`buildMapJson` |
| `ParkourNbt` | 最小 NBT 读取器（无第三方依赖）：大端读取 TAG_Compound/List/各种数组/数值/字符串，转成 `Map`/`List`/`byte[]`/`int[]`/`long[]`/`String`/`Number`；`parseGzip` 流式解压上限 32 MiB 防压缩炸弹、检查嵌套深度和长度防超大分配；静态小工具 `map`/`list`/`bytes`/`longs`/`ints`/`string`/`isNumber`/`dbl`/`i32` | `parseGzip`、`parse`、`map`/`list`/… |
| `ParkourImporter` | 链接导入管理器：构造时建 `parkour/`、`maps/`、`drafts/` 目录和 `links.txt` 中文注释模板，读 `links-state.yml` 和 `drafts/*.json`；`start()` 定时（启用 2 秒后首扫，之后每 10 秒）`scan(false)` 检查 links.txt **内容指纹（SHA-256）**变化，解析每行 `链接 \| 名字 \| 难度`（只 http/https、名字 1–16 字、难度入门/进阶/高手、默认进阶/文件名，`displayName` 回退原行/「第 N 行」不显示 null），新行启动异步下载；done 且地图在 / draft 且草稿在的行跳过，删除地图/取消草稿时状态置 error「地图已删除（id）/草稿已取消（id）」；文件不变时普通轮询不重下失败/失效行，文件变化或 force 时重试/重下，手动 `retryLine`/`retryArg` 对 done/draft 有保护（「已经导入成功，不需要重试」/「已经有草稿在等待设置起终点，不需要重试」）；`fetch` 用 Java `HttpClient` 手动重定向最多 5 次、连接 15 秒/等响应头 30 秒、**响应体读取另有 30 秒看门狗硬截止**（`miniworld.parkour.downloadTimeoutMs` 测试可调，到点关流报「下载超时（N 秒）」，所有异常路径移出 `inflight`）、流式上限 8 MiB、支持 gzip 响应、非法 Content-Length 中文报错（catch `firstValueAsLong`/send 内 `IllegalArgumentException`）；`shutdown` 关闭活动流并取消看门狗；主线程 `applyJson`（id 冲突 `_2`/`_3`，写 `maps/<id>.json`，`ParkourMap.parse` 校验后 `registerImportedMap`，状态 done）或 `applyConverted`（校验 palette，分配网格原点 `allocateOrigin`，`clearBox` + `placeLayers`，写 `drafts/<id>.json`，状态 draft）；失败写中文 error；通知在线管理员（`AdminMode.active`/`listed`）并记日志；`Draft`/`State`/`LinkStatus` 数据类；`rescanNow`、`retryLine`、`retryArg`、`retryLine`；`linkStatuses` 给 GUI；`mapFile`/`writeMapFile`/`draft`/`drafts`/`removeDraft`/`markDraftSaved`/`ensureDraftPlaced`/`placeDraftsOnFreshWorld`/`shutdown` | `start`/`shutdown`、`scan`/`rescanNow`、`parseLinks`/`parseOne`、`fetch`、`applyJson`/`applyConverted`/`fail`、`notifyAdmins`、`linkStatuses`、`retryLine`/`retryArg`、`Draft`、`LinkStatus`、`ensureDraftPlaced`、`placeDraftsOnFreshWorld`、`removeDraft`、`markDraftSaved`、`writeMapFile`、`sha256Hex` |
| `ParkourEditor` | 跑酷地图起终点编辑器 + 已导入地图删除：`Listener`；`startEdit(p,id)`（草稿/导入地图；先校验目标存在/未被别的管理员编辑/权限，再结束自己的旧编辑；若在玩跑酷先 `pk.leave(p,true)` 回玩之前位置再记录进入前位置/模式/飞行/快捷栏 0–5 物品和选中槽位；传送到地图中间上方、切冒险、临时允许飞行、发快捷栏工具）、`endEditing`/`restore`（恢复物品/选中槽位/模式/位置/时间/飞行，下线时不传送只恢复状态，下次进服按原规则回主世界出生点）、`teleportToEditSpot`、`setMarker(p,kind)`（局部坐标范围、脚下空气/下方实心/头顶空气校验，起点记 yaw，检查点追加，写回草稿）、`undo`（栈式，恢复上次值/朝向）、`save`（要求起点终点，`buildMapJson`+`ParkourMap.parse` 校验，写 `maps/<id>.json`，注册/替换内存地图，删除草稿或更新已导入地图，状态 done，重建标记，恢复管理员），`requestCancel`/`commandCancel`/`cancelDraft`（二次确认；清包围盒、删原点/草稿/状态），`deleteImportedMap`（内置拒绝、`mapInUse` 拒绝、清包围盒/文件/原点/内存/成绩/标记）；右键快捷栏 0–5 处理方法 `onRightClick`；事件 `InventoryClickEvent`/`InventoryDragEvent`/`PlayerSwapHandItemsEvent`/`PlayerDropItemEvent`（编辑时锁住，防止拿走工具/动背包） | `startEdit`、`endEditing`、`setMarker`、`undo`、`save`、`requestCancel`/`commandCancel`/`cancelDraft`、`deleteImportedMap`、`onRightClick`、`isEditing`、`hotbarItems`、`shutdown` |
| `VillageManager` | 文化村庄总控：经 `VillageStore` 读写存档、放置/修复/重置/删除、捐赠与阶段完工/投票/奇观加成、发现/传送/攻击惩罚、每秒 tick（跨日补货与行商轮换、发现、委托与守村战、每 30 秒对齐村庄和重试待发奖励）、菜单路由、`/jh village` 命令与补全、调试输出 | `enable`、`shutdown`、`place`、`prepareSite`、`alignVillage`、`repair`、`reset`、`remove`/`removeAll`、`donate`、`fillAll`、`checkComplete`、`completeStage`、`settleVotes`、`advance`、`voteCandidates`/`voteLockLine`/`castVote`、`discoverNow`/`tryDiscoverNear`、`attackPenalty`、`teleport`、`tick`、`rolloverTo`/`rollover`、`protects`/`boardAt`/`villageIdOf`/`roleOf`、`openHome` 等 `open*`、`homeSummary`、`command`/`tab`、`debugInfo`/`debugCount`/`debugLandmarks`/`debugProtects`/`debugPlayer`/`debugEffects`/`debugConsume`/`debugStock`/`debugHawker`/`debugEntities`/`debugLint` |
| `VillageStore` | `villages.yml`（共享）+ `village-players.yml`（逐玩家）存档：同目录 `.tmp` + 原子替换（不支持则普通替换）；5 tick 合并写盘；非主线程触发经 `plugin.runMain` 回主线程；损坏保护（读/解析失败或顶层不是映射时原文件不动、复制 `.bad`、SEVERE 日志并停写） | `loadVillages`、`loadPlayers`、`broken`、`markDirty`、`flush`、`saveNow`、`shutdown` |
| `VillageCulture` | 7 种文化静态数据（`norman`/`indian`/`maya`/`japanese`/`byzantine`/`seljuk`/`inuit`）：默认村名、图标/粒子色、简介/主题、4 档称号、3 种特产（材料/数量/基础价/效果/是否可食用）、3 种收购材料、4 个项目 id 顺序、广场地面方块 | `byId`、`allIds`、`goods`、`title`、`accepts`、`plazaAt` |
| `VillageBlueprints` | 7 文化 × 4 项目（3 普通 + 1 奇观） × 3 阶段建筑生成：固定地块（西/东/南/北）、广场/告示牌/村外标记坐标、保护区判定；`generate` 返回方块表与地标，静态自检 | `generate`、`landmarks`、`protectsRelative`、`inEnvelope`、`lintAll`、`PROJECTS`、`ProjectDef`（`req`/`stageName`/`plot`）、`MARK_SOUTH`/`MARK_EAST`/`MARK_WEST`、`BOARD_DY`/`BOARD_DZ` |
| `VillageBuildKit` | 建筑方块表：按世界坐标收集方块/朝向/状态，`flush` 一次写入世界 | `set`/`stairs`/`slab`/`snow`/`box`/`hollow`/`line`/`pillar`/`walls`、`flush` |
| `Village`（模型类） | 存档数据模型：`RepTier`（4 档）、`Village`（坐标/文化/村长与守卫 UUID/告示牌/项目 `ProjectState`/当前项目/投票/库存/折扣/编年史/`SiegeState`）、`PlayerVillageData`（名字、各村庄 `PlayerVillage`、行商周期/已购）、`PlayerVillage`（声望/贡献/发现/每日上限/委托模板/`QuestState`）、`HawkerState`、`PendingReward` | `write`/`read` |
| `VillageGui` | 箱子界面（旧客户端/机器人回退）：6 行箱子，`Holder` 记录页面和按钮回调；首页、文化档案、文化详情、村庄列表/村庄页、捐赠（点背包物品）、委托、投票、编年史、特产商店、出售、行商、说明、管理列表、村庄管理页；交易/打开后刷新已打开的商店/出售/行商/委托页 | `onClick`、`onDrag`、`refreshIfOpen`、`openHome`、`openCultures`、`openCulture`、`openVillages`、`openVillage`、`openDonate`、`openQuests`、`openVote`、`openChronicle`、`openShop`、`openSell`、`openHawker`、`openHelp`、`openAdmin`、`openAdminVillage`、`label` |
| `VillageDialogs` | 原生 Dialog 页面（现代客户端）：首页、文化档案、文化详情、村庄列表、村庄页（捐赠/商店/委托/投票按钮转箱子界面；传送经 `MenuGui.confirm` 二次确认）、编年史（最近 12 条）、行商、说明；复用 `DialogMenus` 包内方法 `line`/`button`/`later`/`chest`/`show` | `openHome`、`openCultures`、`openCulture`、`openVillages`、`openVillage`、`openChronicle`、`openHawker`、`openHelp` |
| `VillageGoods` | 特产物品生成（写 `miniworld:village_good`、中文名和 lore）与右键食用效果监听（速度、生命恢复、伤害吸收、饱和度、跳跃提升、抗火、夜视） | `stack`、`def`、`onConsume`、`lint` |
| `VillageTrades` | 特产商店/出售回购/行商：解锁条件与缺项提示、买价/回购价/行商价、库存、`/api/server/charge` 扣费（带 `rid`，不确定失败同一 `rid` 重试最多 2 次，成功后售罄/背包满/下线退款）、`PendingReward` 发币（先落盘再 `/api/server/grant`；旧 Worker 不返回 `rid` 时停止重试并提示核对；重试最多 20 次；4xx 永久失败删记录）、交易声望每日上限、`lintConfig` | `buyPrice`、`hawkerPrice`、`sellPrice`、`unlockLacks`、`sellLockLine`、`buyVillage`、`buyHawker`、`sellMaterial`、`sellGood`、`grantCoins`、`grantCoinsWithRid`、`retryPending`、`newRid`、`lintConfig` |
| `VillageQuests` | 委托：4 种模板（`deliver`/`courier`/`fetch`/`visit`）、每日候选（按日期/文化/村庄确定性）、接取/交付/放弃/超时、失物实体（`quest_id`/`quest_owner`，只有接取者能捡，丢失补刷、登录/加载清理）、奖励（金币带 `rewardRid`）、`lintConfig`/`lintStatic` | `offersFor`、`accept`、`deliver`、`abandon`、`complete`、`fail`、`expireExpired`、`expireFor`、`tick`、`recoverLostItems`、`onPickup`/`onEntitiesLoad`/`onDespawn`/`onItemDamage`/`onMerge`、`sendOffers`/`sendActive`、`lintConfig`/`lintStatic` |
| `VillageSiege` | 守村战：到期预警（5 秒检查、预警广播与号角）、盗匪生成（数量随普通项目增加，僵尸/骷髅交替）、参与者记录、胜利（声望+金币）/超时失败（扣当前阶段进度）、中止/日程、锚点区块卸载时暂停计时、启动恢复与孤儿盗匪清理 | `tick`、`manualStart`、`startBattle`、`abort`、`schedule`、`statusLine`、`plannedRaiders`、`spawnRaider`、`raiderAlive`、`aliveRaiders`、`win`/`fail`、`onDamage`/`onDeath`/`onRemove`/`onEntitiesLoad`、`recoverOrphans`、`lintConfig`/`lintStatic` |
| `VillageProtection` | 村庄保护与交互：破坏/放置/点火/倒装桶对非管理员拦截（活塞推拉、方块蔓延燃烧消退、实体改方块、告示牌改写对所有人生效），爆炸过滤村庄方块；右键告示牌/村长打开村庄面板；村长和守卫免伤，攻击者（非管理员）扣声望 | `onBreak`、`onPlace`、`onEntityExplode`、`onBlockExplode`、`onPistonExtend`/`onPistonRetract`、`onEntityChangeBlock`、`onIgnite`、`onSpread`、`onBurn`、`onFade`、`onBucketEmpty`/`onBucketFill`、`onInteract`、`onSignChange`、`onInteractEntity`、`onPreAttack`、`onDamage` |
| `Twilight` | 暮色世界：建世界、锁黄昏、群系、建门仪式、进出门、门保护、怪物强化、掉落、全服解锁、管理开关 | `start`、`Biomes`（BiomeProvider）、`checkUnlock`、`onDrop`→`ritual`、`enter`、`canEnter`、`onTeleport`、`onBreak`、`onSpawn`、`onDeath`、`toggle`、`adminTp`/`adminBack`、`sendGuide`、`is(world)` |
| `TwilightBoss` | 三个首领：生成、Boss 血条、技能、奖励、小兵、闲置消失、首领奖励属性、法杖 | `TYPES`、`spawn`、`skills`、`tick`、`onDeath`、`decorate`、`onUse`（信物、法杖）、`adminSummon`、`attachAll` |
| `TwilightModels` | 反射调用 BetterModel，把 `tw_<id>` 模型套到首领上，**只给装了资源包的玩家显示** | `attach`、`attack`（攻击动画）、`packLoaded`、`packGone`、`has` |
| `LookPack` | 资源包：合成（BetterModel 包 + 道具外观，不再含已移除的 MCGUI 菜单界面）、上传网页、下发、记录谁装好了 | `check`（每 30 秒）、`build`、`merge`（atlases 合并 sources）、`upload`、`send`、`onStatus`、`has(p)` |
| `DialogMenus` | Paper 原生 Dialog 主菜单、子页和二次确认：今日复活（只读快照、规则、打开专注网页走 `sendWeb`）、新手指南（6 步说明 + 每步直达按钮：打开网页/设密码、设第一个家、等级奖励、领地、暮色、世界事件）、我的家（多 home：回家/新建/改名/删除）、我的领地（多块及子领地列表/重命名/信任/爆炸开关/放弃脚下或全部/卡住）、在线玩家（tpa/tpahere/私聊/信任）、传送回城、飞行与外观、随身工具、消息与设置；`openMain` 正文显示本人专注行（带本人标签，最多 10 码点）、「今日复活：剩 N 次 · 番茄 M 个」（锁定追加「（已用完锁定）」）、「在线 N 人 · 专注中 M 人」（含自己）、「连续加成：金币 ×M（再连续 N 天到 ×M2 / 已达最高档）」和「下一级解锁：Lv.X 名称 · 奖励（还差 H 小时）/已满级，全部等级奖励已解锁」，并保留紧邻下一级的「距「名称」还差 X 小时」，按钮有「新手指南」「今日复活」；`openPlayers` 按钮名称保持玩家名，好友专注状态 `专注中 · 剩 N 分钟` 只放在按钮 tooltip，不读好友 `running_label`；旧客户端/Via 测试环境由 `MenuGui` 箱子界面兜底；主菜单加「文化村庄」按钮（调 `villages.openHome`），`line`/`button`/`later`/`chest`/`show` 改为包内可见供 `VillageDialogs` 复用 | `supported`、`openMain`、`openRevive`、`openGuide`、`openHomes`、`openHomeManage`、`openHomeDetail`、`openClaims`、`openClaimRename`、`openPlayers`、`openPlayer`、`openTravel`、`openStyle`、`openTools`、`openMisc`、`confirm` |
| `MenuGui` | 箱子界面菜单（主菜单、等级、今日复活、新手指南、我的家、我的领地、在线玩家/单个玩家、传送、消息与设置、世界事件、管理 8 标签、道具列表、单个玩家管理）、通用确认页；`open` 的时钟物品名带本人标签，槽 1「今日复活」摘要、槽 2「新手指南」，本人头像 lore 追加「在线 N 人 · 专注中 M 人」（含自己）、连续加成和下一级解锁（保留紧邻下一级还差小时）；`openRevive`/`openGuide` 只读展示并可跳「打开专注网页」（`sendWeb`）和现有页面；`openLevels` 等级物品名保持 `Lv.X 名称`，当前下一级解锁条目 lore 追加「下一级解锁」，槽 40 放「连续专注 X 天」（当前金币加成/下一档）、槽 41 放「下一级解锁」（Lv.X 名称 · 奖励、还差 H 小时/已达标或满级提示）；管理标签新增第 8 个「复活」（`openAdmin("revive")`）：在线玩家头颅显示剩余/番茄/已用/锁定，单人/全部都走确认后 `resetRevive` 调 `ReviveManager.command(reset)`（与 `/jh revive reset` 一致，全部含离线）；`openPlayers` 头颅名称保持玩家名，好友专注状态只加在 lore（不读好友 `running_label`）；`admin` 的 HTTP 回调经 `plugin.runMain` 回主线程，直接改缓存后立刻刷新该玩家属性加成/精灵/HUD，并 `requestSync()` 补拉完整派生字段；主菜单槽 43「文化村庄」打开 `villages.openHome`，管理页槽 22「文化村庄管理」打开 `villages.openAdmin`；管理页「世界」标签槽 16「跑酷地图…」打开跑酷地图管理：`openAdminParkour(p,page)`（6 行箱子页，43 条/页：草稿、导入地图、链接状态与失败原因/警告；失败行可点击重试；底部槽 49「重新检查链接文件」、翻页/返回）、`openAdminParkourDraft(p,id)`（「开始设置起终点」进编辑器 /「取消导入」二次确认）、`openAdminParkourMap(p,id)`（「重新设置起终点」/「删除地图」二次确认），仅 `AdminMode.active` 可打开 | `open`、`openRevive`、`openGuide`、`openHomes`、`openClaims`、`openPlayers`、`openPlayer`、`openMisc`、`openLevels`、`openTpa`、`openEvents`、`openAdmin(tab)`、`resetRevive`、`openAdminItems`、`openAdminPlayer`、`openAdminParkour`、`openAdminParkourDraft`、`openAdminParkourMap`、`confirm`（文化村庄的放置/删除/重置/传送复用）、`admin`、`unlockLevel`、`feature` |
| `ShopGui` | 箱子界面商店（下单 HTTP 回调经 `plugin.runMain` 回主线程并检查玩家在线；订单带 `buy-` rid 幂等、按玩家在途锁，不确定结果同 rid 重试最多 2 次；确认后重新打开商店；`iconOf` 支持 `MoonItems.DEFS` 自定义道具，用 `Def.mat()` 显示图标） | `open(cat,page)`、`buy`、`iconOf` |
| `ShopDialogs` | 原版对话框（Dialog）：设网页密码（HTTP 回调经 `plugin.runMain` 回主线程）、商店搜索、写信、称号、管理员改数值、选购买数量、家和领地改名；箱子/旧客户端改名在聊天栏等输入（30 秒，`AsyncChatEvent` 回调切主线程） | `openWebPassword`、`openSearch`、`openMail`、`openTitle`、`openAdminData`、`openBuy`、`openRenameHome`、`openRenameClaim`、`promptRenameHome`、`promptRenameClaim`、`onChat` |
| `AdminMode` | 管理模式（见 docs/02 第 11 节） | `active(p)`、`listed(name)`、`enable`、`disable`、`toggle`、`cleanup`、`tick`（每秒跟随 OP 状态）、`revokeAll`（开服） |
| `UuidSync` | **独立命令行类（不被 Bukkit 加载）**：部署开服前由 `deploy.sh` 调用，按 `online-mode` 切换方向双向同步正版/离线 UUID 玩家数据（世界存档、Essentials、LuckPerms、GP、SimpleBackpack 背包和 `.overflow.yml`、AuraSkills、MiniWorld yml、AxGraves、GSit SQLite、CoreProtect DuckDB），备份（含 `uuid-sync.state.bak` 和数据库 WAL/SHM/`-journal` 伴随文件）、幂等。**按玩家名前向记录**：`PendingRecord`（名字/来源侧/pending/已决定补救/首次补救待映射/started/since/stamp/目标整文件/本人/共享三段内容指纹/未提交写入标记）、`SyncState.read`（优先读 `pending_records=` 和可选的 `pending_write=`（多条写检查点用 `;` 分隔，逐条校验解析，坏一条不影响其他条），无 `pending_records` 时兼容读旧 `pending_*`/`pending_alt_*`/`rescue_names` 并合成记录，旧 rescue 保留 `pending_since`/目标戳）、`stateContent`（从记录派生旧格式字段并写回 `pending_records=` 和 `;` 分隔的多条 `pending_write=`，保持旧 state 格式兼容），`LegacyBucket` 只作旧格式解析 DTO。完整切换标记、按名字预写入、`SyncProgress`（每个目标文件原子替换前写 `pending_write=` 预期指纹、写入后 `captureBaseline` 并写状态，`Migrator` 每模块尝试后再检查一次）、`PendingTargetGuard`/`pendingTargetShouldSkip`（指纹优先并接受 `pending_write` 匹配自己中断前的写入；指纹分整文件/本人/共享三段，本人段（逐玩家文件 + revives/spirits/village-players 玩家块）变化才按“玩家又改过”保留目标并移出名单，只有共享段变化或旧记录分不出改动来源时保留目标且**保留 pending 记录**（共享文件冲突，需人工核对或 `--force-rescue`），不落回普通全量切换；旧状态按兼容规则：旧 continue 记录续完一次、`-1` 目标不存在哨兵、`0` 在普通重试与完整切换都退回时间兜底、旧 rescue 用 `pending_since`；完整切换与普通重试均日志说明保留），`targetFingerprintParts`/`targetFingerprint`（逐玩家文件内容哈希 + `revives.yml`/`spirits.yml`/`village-players.yml` 玩家块哈希归入本人段，共享文本文件含 UUID 内容哈希 + ClaimData 相关内容哈希归入共享段，分别存整文件/本人/共享指纹；共享文件哈希前 `maskOtherUuids` 把其他玩家 36 位带连字符或 32 位无连字符 UUID 统一替换为 `<uuid>`，保留本人 UUID 任一写法；支持 `overridePath/overrideData` 计算写入后的预期指纹；`playerBlockText`；文件字节哈希、共享文本读取和按玩家掩码哈希按 path+mtime+size+fileKey 缓存在内存，写入时失效；SQLite/DuckDB 数据库不计入内容指纹），`dataStat`（逐玩家文件 mtime + Essentials `timestamps.login/logout`/旧 `lastLogoff`；共享文件只标 found；首次时间比较按玩家取最新聚合），`resolvePair`（首次补救/普通 pending/完整切换同源名单共用 guard 与按名字 rescue/普通语义，双向检查目标侧），`MojangLookup`（成功额度与暂时失败分开、404 单列、成功/404 缓存 24 小时、暂时失败 5 分钟、缓存最多 500 条、总请求上限 12），`Migrator`（含 SimpleBackpack 溢出物品文件、`village-players.yml` 玩家块迁移和 `villages.yml` 共享文本整文件替换；`SyncProgress` 每文件写入前/后检查点与 `mid-write` 测试钩子；SQLite/DuckDB 的 `changes` 在 commit 成功后计数；AuraSkills 同内容不置 `migratedAny`）、`PlayerBlocks`、`Backup`（数据库伴随文件含 `-journal` 一并备份）、`writeAtomic` | `main`、`run`、`SyncState`/`PendingRecord`、`collectIdentities`、`resolvePair`、`PendingTargetGuard`/`pendingTargetShouldSkip`、`targetFingerprint`/`captureBaseline`、`dataStat`/`seeEssentialsTimes`、`ResolveOutcome`、`MojangLookup`、`Migrator`、`PlayerBlocks`、`Backup`、`writeAtomic` |
| `WhitelistFix` | 白名单/OP 的 UUID 修正：离线模式改离线 UUID；正版模式按 Mojang 正版 UUID 异步同步白名单；读 `whitelist.txt`/`admins.txt`（`JiangHu.sendSync()` 每轮上报 `admins()`）；`whitelist.json` 写盘先写同目录 `.tmp` 再原子替换；存在但读不出来/不是 JSON 数组时返回 `null`、告警并跳过本轮，原文件保持不动 | `whitelisted()`/`admins()`、`offline(name)`、`readArray`、`writeAtomic`、`fixOps`（离线每分钟）、`check`（离线改 whitelist.json 并 reload）、`checkOnline`/`mojangLookup`/`applyOnline`/`mergeOnline`（正版异步查询：Paper 档案缓存的离线/坏 UUID 不收，直接问 Mojang；主线程写 whitelist.json 并 reload，失败每分钟重试）、`deopAll`、`onConsole`/`onPlayerCmd` |

### 启动顺序（`JiangHu.onEnable`）

`saveDefaultConfig` + 补新配置项 → 生成/读取密钥 → `new Api` → `loadHandled()`（读 `handled-events.txt`）→ 各模块构造（`ShopDialogs`、`DialogMenus`、`ShopGui`、`MenuGui`、`Gameplay`、`LevelBonus`、`MoonItems`、`SpiritManager`、`MoonPowers`、`MoonWither`、`TwilightBoss`、`Twilight.start()`、`WorldTune.start()`、`new WorldEvents`、`new ReviveManager`、`new ParkourManager`（注册监听器）、`new Vitals`（注册监听器）、`new ScoreboardHud`（注册监听器）、`new VillageManager` + `villages.enable()`、`toolForge = new ToolForge`（注册监听器）、`villageHall = new VillageHall`（注册监听器））→ 新密钥就 `register` → 注册监听器 → `WhitelistFix.start`、`AdminMode.start`、`new LookPack` → 下一 tick：`new TwilightModels` + `attachAll`（BetterModel 比本插件晚启用）、`hookTpa` → 定时任务：同步（`sync-seconds`）、进度条（1 秒）、记分板 HUD（1 秒）、飞行守卫（0.5 秒）、粒子（0.25 秒）、精灵（0.5 秒）、世界事件（1 秒，含天数计时/天气/Boss 血条/战争记仇/瘟疫刷村民）、读网页配置（30 分钟）。`onDisable` 先 `saveHandled()`、`flushAcksSync()`（最多等 1.5 秒把未确认事件 id 发出去），再 `villages.shutdown()`（停定时任务、清掉进行中的守村战盗匪、取消预警并保存村庄数据）、`WorldEvents.shutdown()` 保存状态、解除天气锁定、隐藏血条，`ReviveManager.shutdown()` 保存 `revives.yml`，`ParkourManager.shutdown()` 停掉会话/粒子定时任务、`importer.shutdown()`（停止扫描/HttpClient）、`editor.shutdown()`（退出在线编辑并恢复）并保存 `parkour.yml`，`Vitals.shutdown()` 停掉定时任务并保存在线玩家口渴/理智/清醒时间到 PDC；`ParkourManager` 构造时启动链接导入定时器。

### 模块之间的引用

所有模块都持有 `JiangHu plugin`，通过 `plugin.cache`（在线玩家的网页数据）、`plugin.ranks`、`plugin.shop`、`plugin.api`、`plugin.gameplay.moon()`、`plugin.twilight.is(world)`、`plugin.levelBonus.dropMultiplier(p)`、`plugin.lookPack.has(p)`等互相访问。文化村庄的子模块（`VillageGui`/`VillageDialogs`/`VillageGoods`/`VillageTrades`/`VillageQuests`/`VillageSiege`/`VillageProtection`）由 `VillageManager` 构造并持有，复用 `plugin.tpReady/tpMark`（共享传送冷却）、`plugin.menuGui.confirm`（确认框）、`plugin.api` 和 `plugin.cache` 金币缓存；`SiegeMobs.isVillageEntity` 通过 `plugin.villages.roleOf` 排除村庄盗匪和失物。`plugin.cache` 的字段：`coins, level, hours, today, streak（原始连续天数）, streak_days（有效连续天数，旧 Worker 缺字段时回退 `streak`）, streak_mult, streak_next{days,need,mult}|null, next_unlock{level,name,hours,reward}|null, fly_claim, fly_global, running（结束时间戳）, running_total, running_label（专注标签，清洗后最多 30 码点，旧 Worker 没有此字段时按空串处理）, next{name,hours}, discount, limit, orders, claim_given`。

**线程与配置快照约定**：`java.net.http` 的 `sendAsync` 回调跑在 HTTP 线程；`JiangHu`/`ShopGui`/`ShopDialogs`/`MenuGui`/`Gameplay`/`MoonItems`/`Twilight`/`VillageTrades` 中会碰 Bukkit/玩家/背包/缓存/配置的逻辑都用 `plugin.runMain(...)` 切回主线程（`runMain` 返回是否调度成功；在插件停用/调度器不可用时丢弃回调并只警告一次，金币队列因此在 HTTP 线程放回 `inFlight`/`earningNow`），并在操作玩家前检查 `p.isOnline()`；`ReviveManager` 的跨日重置等非主线程写盘走 `plugin.runMain(this::save)`，`VillageStore.markDirty`/`saveNow` 非主线程调用时也经 `plugin.runMain` 回主线程，`onPreLogin` 是异步登录线程同步 `.get(4s)`，不碰 Bukkit API。`plugin.ranks`/`plugin.shop` 是 `volatile` 的只读快照：HTTP 线程只解析、校验结构和深拷贝，主线程再校验商店物品（`parseGive` 要查 `Material`/`Registry`）后整对替换（不原地修改）；坏/空配置告警限频 60 秒并沿用旧配置。`handleSync` 里 `levelBonus.refreshAll()`、`spirits.onSync()`、`hud.tickAll()` 只在玩家数据变化或处理了新事件时调用；`revives.onSync(r)` 每轮都要跑（跨日/改日期对账）。`MenuGui.admin` 直接改 `plugin.cache` 后立即刷新属性/精灵/HUD 并调用 `plugin.requestSync()` 补拉 `next/discount/limit/orders` 等派生字段；如果新增直接改 `plugin.cache` 的路径，改完等级/时长要自己刷新对应模块。

## 2. 事件监听汇总

| 类 | 监听的事件 |
|---|---|
| JiangHu | `PlayerCommandPreprocessEvent`(LOW)、`PlayerJoinEvent`、`PlayerSwapHandItemsEvent`（蹲下按 F 开菜单）、`PlayerQuitEvent`、`PlayerTeleportEvent`（HIGHEST 冷却校验、MONITOR 成功后计时）；反射注册 Essentials `TPARequestEvent`(MONITOR) |
| Gameplay | `PlayerJoinEvent`、`CreatureSpawnEvent`（月相加成；LOW 血量倍数）、`EntitiesLoadEvent`、`PlayerRespawnEvent`(LOWEST/HIGHEST)、`PlayerBedEnterEvent`、`EntityDeathEvent`(MONITOR 打怪金币)、`PlayerInteractEvent`（收割） |
| LevelBonus | `PlayerJoinEvent`、`PlayerRespawnEvent`、`PlayerGameModeChangeEvent` |
| MoonItems | `PlayerJoinEvent`/`InventoryOpenEvent`/`EntityPickupItemEvent`（补外观标记）、`EntityDeathEvent`(HIGH 掉道具) |
| MoonPowers | 见上表；另有雷电只伤该伤的（`EntityDamageByEntityEvent` LOW、`EntityCombustByEntityEvent`、`BlockIgniteEvent`、`EntityTransformEvent`）、`ExplosionPrimeEvent`（凋零之杖头颅不炸方块）、`PlayerChangedWorldEvent` |
| MoonWither | `CreatureSpawnEvent`(BUILD_WITHER)、`EntitiesLoadEvent`、`EntityDamageEvent`、`EntityDamageByEntityEvent`、`EntityExplodeEvent`、`EntityChangeBlockEvent`、`EntityDeathEvent` |
| Twilight | `PlayerChangedWorldEvent`、`PlayerJoinEvent`、`PlayerTeleportEvent`、`PlayerDropItemEvent`（扔钻石）、`EntityInsideBlockEvent`、`PlayerMoveEvent`、`PlayerPortalEvent`/`EntityPortalEvent`/`EntityPortalEnterEvent`（拦原版末地传送）、门保护（`BlockBreakEvent`、活塞、`BlockFromToEvent`、两种爆炸、`EntityChangeBlockEvent`）、`CreatureSpawnEvent`、`EntityCombustEvent`、`EntityDeathEvent`、`PlayerBedEnterEvent` |
| TwilightBoss | `PlayerInteractEvent`、`ProjectileHitEvent`、`EntityDamageByEntityEvent`（多处）、`EntitiesLoadEvent`、`EntityDeathEvent`、`PlayerQuitEvent` |
| WorldEvents | `CreatureSpawnEvent`(LOWEST 战争变苦力怕/瘟疫变女巫，跳过 CUSTOM 等非自然刷新)、`EntityDamageByEntityEvent`(MONITOR 战争记仇：给被动生物挂 `RetaliateGoal`)、`EntityDeathEvent`(MONITOR 战争反噬)、`EntityExhaustionEvent`(HIGH 饥荒疲劳 ×2)、`EntityDamageEvent`(MONITOR 饥荒掉血挂饥饿 + 绝对伤害检测)、`EntityResurrectEvent`(MONITOR 绝对伤害时识别图腾)、`PlayerDeathEvent`(MONITOR 死亡事件记录并踢出)、`PlayerLoginEvent`(HIGHEST 死亡事件挡住阵亡玩家)、`PlayerJoinEvent`、`EntitiesLoadEvent`（瘟疫僵尸村民恢复不怕太阳/清理残留）。监听器不碰月相计时 |
| SiegeMobs | `CreatureSpawnEvent`(HIGH 标记工具怪/按概率转攻城苦力怕，跳过自定义/刷怪笼/刷怪蛋及暮色、精灵、首领、村庄实体)、`EntitiesLoadEvent`（补标记已加载实体）、`EntityPickupItemEvent`(怪物捡工具后补标记)、`EntityTargetEvent`/`EntityDamageByEntityEvent`(MONITOR 建立/刷新仇恨)、`EntityDeathEvent`、`PlayerQuitEvent`/`PlayerDeathEvent`/`PlayerChangedWorldEvent`/`PlayerTeleportEvent`（清仇）、`ExplosionPrimeEvent`(HIGHEST 再验证仇恨与领地，取消并熄灭引信)、`EntityExplodeEvent`(LOWEST 从爆炸方块表移除领地内方块) |
| MilitiaManager | 新增：右键 Mannequin/村民本体 `PlayerInteractAtEntityEvent`/`PlayerInteractEntityEvent` 非徽章路径与 `onVisualInteract` 走 `handleMilitiaInteract`（`EquipmentSlot.HAND` + 350ms 防抖，潜行驻守/取消驻守，空手/号角打开单兵指令页 `DialogMenus.openMilitia` 或 `MenuGui.openMilitia`），`PlayerInteractEvent` 识别 `miniworld:militia_horn` 号角吹号集结/归位（取消原版长按；主/副手防双触发、右键可交互方块放行），`PlayerQuitEvent` 主人下线立即结束 RALLY 民兵跟随归位；原事件：`PrepareItemCraftEvent`(按配方键强制徽章与号角配方结果；`militia.enabled=false` 时返回 null)、`PlayerInteractEntityEvent`(LOWEST 主/副手徽章右键成年村民转化，已转化取消交互/交易；另有处理器取消对视觉 Mannequin 的交互)、`PlayerInteractAtEntityEvent`(同样取消视觉 Mannequin 交互)、`PlayerTrackEntityEvent`(取消客户端跟踪民兵村民本体)、`InventoryOpenEvent`(禁止打开民兵交易界面)、`PlayerDropItemEvent`(标记玩家丢出的装备)、`EntityPickupItemEvent`(取消民兵普通拾取，由 `tick` 手动拾取带标记装备)、`EntityDamageEvent`(取消对视觉 Mannequin 的伤害；`EntityDamageByEntityEvent` 的 ENTITY_ATTACK/PROJECTILE 单点伤害转给村民；MONITOR 村民受击时让 Mannequin 播受伤动画)、`EntityTargetLivingEntityEvent`(取消怪物把视觉 Mannequin 当目标)、`EntityDeathEvent`(民兵死亡清理状态并删除视觉 Mannequin；视觉 Mannequin 万一死亡清空掉落)、`EntitiesLoadEvent`（恢复民兵属性与锚点并重建视觉 Mannequin） |
| VillageProtection | `BlockBreakEvent`、`BlockPlaceEvent`（非管理员拦保护范围）、`EntityExplodeEvent`/`BlockExplodeEvent`（移除保护范围内的爆炸方块）、`BlockPistonExtendEvent`/`BlockPistonRetractEvent`、`EntityChangeBlockEvent`、`BlockIgniteEvent`、`BlockSpreadEvent`、`BlockBurnEvent`、`BlockFadeEvent`、`PlayerBucketEmptyEvent`/`PlayerBucketFillEvent`、`PlayerInteractEvent`(LOW 右键告示牌开村庄页)、`SignChangeEvent`、`PlayerInteractEntityEvent`（右键村长开村庄页）、`PrePlayerAttackEntityEvent`/`EntityDamageByEntityEvent`（村长/守卫免伤并扣攻击者声望） |
| VillageGoods | `PlayerItemConsumeEvent`（特产食物/饮料效果） |
| RumorManager | `PlayerInteractEvent`（主/副手传闻纸条右键阅读线索，副手在主手已有纸条时不重复触发，右键可交互方块不拦截）、`InventoryOpenEvent`（MONITOR，首次打开营地主奖励箱标记 `looted=true` 并保存 `rumors.yml`） |
| VillageGui | `InventoryClickEvent`、`InventoryDragEvent`（holder 是 `VillageGui.Holder` 才处理） |
| VillageQuests | `EntitiesLoadEvent`（清理无主失物）、`EntityPickupItemEvent`（只有接取者能捡失物）、`ItemDespawnEvent`、`EntityDamageEvent`、`ItemMergeEvent`（失物不消失/不损坏/不合并） |
| VillageSiege | `EntityDamageByEntityEvent`(MONITOR 记录伤害过盗匪的参与者)、`EntityDeathEvent`、`EntityRemoveEvent`（非 UNLOAD 移除盗匪记录）、`EntitiesLoadEvent`（清理不属于进行中守村战的孤儿盗匪） |
| ReviveManager | `AsyncPlayerPreLoginEvent`(NORMAL，锁定时立刻查 `/api/server/revive` 番茄数)、`PlayerLoginEvent`(HIGH，锁定有番茄自动扣 1 个放行/没有就拒绝)、`PlayerJoinEvent`(MONITOR，进服提示)、`PlayerQuitEvent`、`PlayerDeathEvent`(MONITOR，跳过世界事件「死亡」进行时；扣复活次数/用完再死踢出并锁定) |
| ParkourManager、ParkourEditor | `BlockBreakEvent`、`BlockPlaceEvent`、`EntityDamageEvent`、`FoodLevelChangeEvent`、`PlayerDropItemEvent`、`EntityPickupItemEvent`、`CreatureSpawnEvent`（跑酷世界里取消）、`PlayerInteractEvent`（跑酷世界非 PHYSICAL 交互 LOWEST 取消；编辑中的管理员右键触发快捷栏设点/撤销/保存/取消）、`PlayerToggleFlightEvent`（跑酷世界取消并清飞行 LOWEST；编辑中放行）、`PlayerTeleportEvent`（跑酷世界取消 `ENDER_PEARL`/`CHORUS_FRUIT`/`CONSUMABLE_EFFECT` 传送 LOWEST）、`PlayerGameModeChangeEvent`（跑酷世界里只能冒险模式）、`PlayerChangedWorldEvent`（离开跑酷清理会话/竞速并按原模式恢复；编辑中的管理员离开跑酷结束编辑；外部进入切冒险、没有会话/原位置记录时记来源世界出生点）、`PlayerJoinEvent`（重启后无会话时按 `parkour.yml` 的 `return` 记录送回下线前位置，没有记录送回主世界出生点）、`PlayerQuitEvent`（记下原位置 `return.loc/mode`；编辑中退出编辑但不传送）、`PlayerRespawnEvent`（跑酷世界内重生送回原位置或主世界出生点）；ParkourEditor 另有 `InventoryClickEvent`/`InventoryDragEvent`/`PlayerSwapHandItemsEvent`/`PlayerDropItemEvent`（编辑中锁住快捷栏工具） |
| LookPack | `PlayerJoinEvent`、`PlayerQuitEvent`、`PlayerResourcePackStatusEvent` |
| SpiritManager | `PlayerJoinEvent`、`PlayerQuitEvent`、`PlayerChangedWorldEvent`、`PlayerRespawnEvent`、`EntityTargetLivingEntityEvent`、`EntityDamageEvent`(HIGH，精灵免伤/狐狸减摔伤)、`EntityDamageByEntityEvent`(HIGH，狼助战)、`EntityDeathEvent`(MONITOR 清掉落) |
| MenuGui / ShopGui | `InventoryClickEvent`、`InventoryDragEvent`（holder 是自己的 `Gui`/`Holder` 才处理） |
| ToolForge | `InventoryClickEvent`、`InventoryDragEvent`（holder 是 `ToolForge.Holder` 才处理，全部取消）、`PlayerQuitEvent`（清掉该玩家的组装选择 `selections`） |
| VillageHall | `InventoryClickEvent`、`InventoryDragEvent`（holder 是 `VillageHall.Holder` 才处理，全部取消；只有上箱槽位触发 actions，背包内点击不触发） |
| ShopDialogs | `AsyncChatEvent`（箱子/旧客户端改名输入，有等待输入时才取消聊天）、`PlayerQuitEvent`（清掉等待输入） |
| AdminMode | `PlayerJoinEvent`(LOWEST)、`PlayerQuitEvent`(MONITOR) |
| ScoreboardHud | `PlayerJoinEvent`、`PlayerQuitEvent`（维护每玩家的侧边栏记分板） |
| Vitals | `PlayerJoinEvent`、`PlayerQuitEvent`（加载/保存 PDC 状态）、`PlayerDeathEvent`(MONITOR，生存/冒险记录饥饿快照)、`PlayerRespawnEvent`(MONITOR，死亡重生回满口渴/理智/清零清醒，下一 tick 恢复饥饿)、`ClockTimeSkipEvent`(MONITOR，NIGHT_SKIP 且正在睡觉的在线玩家恢复/清零)、`EntityDamageEvent`(MONITOR，实际受伤扣理智，尊重取消/`MoonItems.checking`/自身口渴伤害/冷却/创造旁观)、`EntityRegainHealthEvent`(HIGH，头晕时 REGEN/SATIATED 回血乘倍率)、`PlayerItemConsumeEvent`(HIGH，水瓶)、`PlayerInteractEvent`(HIGH，水桶喝/水边空手喝，错开固体放水与跑酷等其它玩法) |
| WhitelistFix | `ServerCommandEvent`、`PlayerCommandPreprocessEvent`(MONITOR) |

**约定**：插件自己发出的「模拟事件」（领地预检）期间 `MoonItems.checking = true`，自己的监听器看到它要直接 return（见 `MoonWither.onHurt` 等）。新写的伤害/方块监听器也要加这个判断。

## 3. PDC 键（命名空间固定为 `jianghu:`，用 `JiangHu.key(...)` 构造；改插件显示名也不能变，否则旧存档不认）

| 键 | 挂在 | 类型 | 含义 |
|---|---|---|---|
| `jh_item` | 物品 | STRING | 道具 id（判断是不是我们的道具，**唯一依据**） |
| `jh_uses` | 物品 | INTEGER | 剩余次数（洞穴探测器） |
| `jh_xp` | 物品 | INTEGER | 经验瓶存的经验 |
| `jh_glove_items` / `jh_glove_block` | 物品 | BYTE_ARRAY / — | 搬运手套里的箱子内容和方块 |
| `jh_ball` / `jh_ball_name` | 物品 | — | 抓宠球里的生物数据和名字 |
| `jh_souls` | 物品 | INTEGER | 吸魂镰刀击杀数 |
| `jh_ghost_cd` | 玩家 | LONG | 幽灵外套免死冷却的到期毫秒时间戳（`MoonPowers` 用） |
| `jh_cd_<道具id>` | 玩家 | LONG | 月相道具冷却的到期毫秒时间戳（`MoonItems.cooldown` 写，`ready`/`resetCooldown` 读写，重启不清零） |
| `fast_saddle_speed` / `fast_saddle_jump` | 属性修饰器键 | — | 快马鞍给马加的临时属性（骑乘时加，下马/拆鞍/关服时移除，不残留） |
| `slow_sword`、`frost` | 属性修饰器键 | — | 减速剑、寒霜箭的减速 |
| `jh_proj` | 投射物 | STRING | 这支箭/投射物带哪些效果（逗号分隔的标签，如 `nodmg`、`staff`） |
| `morph` | 实体 | BYTE | 变身药水生成的替身 |
| `blood` | 实体 | BYTE | 被哪个月相加强过（1 血、2 黑、3 死） |
| `hp_boost` | 实体 | DOUBLE | 已乘过全服血量倍数（首领写 1.0 表示不乘） |
| `moon_wither` / `moon_wither_seen` | 凋零 | INTEGER / LONG | 月相凋零种类、最后有人靠近的时间 |
| `tw_mob` | 实体 | BYTE | 暮色世界的怪已强化 |
| `tw_minion` | 实体 | — | 首领召唤的小兵 |
| `tw_boss` | 实体 | STRING | 首领种类 `naga`/`lich`/`hydra`（BetterModel 也按它套模型） |
| `tw_boss_of` | 实体 | — | 小兵属于哪个首领 |
| `tw_boss_seen` | 首领 | LONG | 最后有人靠近的时间 |
| `tw_fire` | 投射物 | STRING | 巫妖法杖火球（`staff`）等 |
| `tw_naga_armor`、`tw_lich_hp`、`tw_hydra_dmg` 等 | 属性修饰器键 | — | 首领奖励的属性 |
| `lv_health/lv_attack/lv_armor/lv_mining/lv_speed` | 玩家属性修饰器键 | — | 等级加成 |
| `fly_speed` | 玩家 | DOUBLE | 选的飞行速度倍数 |
| `trail` | 玩家 | BYTE | 粒子尾迹开关 |
| `claim_synced` | 玩家 | INTEGER | 已补发的升级领地格（删档重装后补发用） |

**外观标记不是 PDC**：是物品组件 `minecraft:custom_model_data` 的 `strings` 列表，值为 `["jianghu:<道具id>"]`（`MoonItems.look`）。资源包按它选择模型。

**新功能命名**：从精灵系统开始，新增 PDC 键一律用插件命名空间 `miniworld:`（`new NamespacedKey(plugin, ...)`，插件显示名 MiniWorld），例如 `miniworld:spirit_owner`（精灵实体上的主人 UUID）、`miniworld:spirit_type`（精灵种类 id）、`miniworld:spirit_speed`（猫被动属性修饰器）、`miniworld:plague_zombie`（瘟疫事件刷出的僵尸村民，BYTE 1）。上表的 `jianghu:*` 旧键只保留兼容，不再新增。

**本次新增键（均用 `new NamespacedKey(plugin, ...)` → `miniworld:`）**：`miniworld:siege_tool`（带工具敌对怪，BYTE 1）、`miniworld:siege_creeper`（攻城苦力怕，BYTE 1）、`miniworld:militia`（已转化民兵，BYTE 1）、`miniworld:militia_owner`（转化者 UUID，STRING）、`miniworld:militia_home`（据点 `world;x;y;z`，STRING）、`miniworld:militia_slot`（巡逻方位序号，INTEGER）、`miniworld:militia_drop`（玩家主动丢出的可拾取装备，BYTE 1）、`miniworld:militia_visual`（跟随民兵的玩家外观 Mannequin 上存民兵 UUID，STRING，不带 `militia` 键以免被误认成民兵）；配方键 `miniworld:militia_badge_recipe`。民兵/传闻新增键：`miniworld:militia_horn`、`miniworld:militia_horn_recipe`、`miniworld:militia_order_mode`、`miniworld:militia_prev_mode`、`miniworld:militia_post`、`miniworld:militia_patrol_b`、`miniworld:rumor_note`、`miniworld:rumor_note_camp`（只存营地 id，不存精确坐标）、`miniworld:rumor_note_world`、`miniworld:rumor_story_page`（旧的 `rumor_note_pos` 仅兼容读取）。旧的 `jianghu:claim_synced` 继续保留用于领地格对账兼容。

**文化村庄键（同样 `new NamespacedKey(plugin, ...)` → `miniworld:`）**：`miniworld:village_id`（实体，STRING：所属村庄 id，挂在村长/守卫/盗匪/失物上）、`miniworld:village_role`（实体，STRING：`elder` 村长、`guard` 守村铁傀儡、`raider` 守村战盗匪、`lost_item` 委托失物）、`miniworld:village_good`（物品，STRING：特产物品的特产 id）、`miniworld:quest_id`（失物，STRING：对应委托 id）、`miniworld:quest_owner`（失物，STRING：接取者 UUID）。

**口渴/理智键（`miniworld:`，玩家 PDC，DOUBLE，`Vitals`）**：`miniworld:thirst`（口渴）、`miniworld:sanity`（理智）、`miniworld:awake_seconds`（连续清醒秒数）；进服读入内存，退出/关服以及每 60 秒批量保存（只写 dirty），不在每 tick 读写 PDC。死亡时饥饿快照只存内存（按 UUID 记 `food/saturation/exhaustion`，24 小时 TTL，退出不清）。

**匠造台键（`miniworld:`，物品 PDC，STRING，`ToolForge`）**：`miniworld:tinkers_part`/`miniworld:tinkers_mat`（部件：部件 id、材料 id）；`miniworld:tinkers_tool`/`miniworld:tinkers_head`/`miniworld:tinkers_handle`/`miniworld:tinkers_binding`（工具：工具 id 和头/柄/绑定结材料 id）。外观 `tinkers_part_<part>_<mat>` 与 `tinkers_tool_<tool>_<head>_<handle>` 走 `MoonItems.look`；数值写数据组件（`MAX_DAMAGE`、`ATTRIBUTE_MODIFIERS`、`TOOL`、防火 `fireproof`、隐藏属性修饰符的 `TOOLTIP_DISPLAY`），没有新存档文件。

**村公所不使用 PDC**：进度和好感存 `plugins/MiniWorld/villagehall.yml`（按玩家 UUID；键 `name`/`hearts`/`bundles`/`done`/`day`/`soldToday`/`helpDone`/`heart10`；需求键 `done` 形如 `farmer:wheat`）。

**跑酷世界不使用 PDC**：PB 和通关次数存 `plugins/MiniWorld/parkour.yml`（按玩家 UUID + 地图 id 的 `best`/`finishes`），地图摆放原点存 `plugins/MiniWorld/parkour-placed.yml`（地图 id → `"x,y,z"`）。

## 4. config.yml 全部配置项

（仓库默认值：`custom/jianghu/src/main/resources/config.yml`；线上：服务器 `plugins/MiniWorld/config.yml`。）

| 键 | 默认 | 含义 |
|---|---|---|
| `api` | `https://mc.zefx.site` | 网页地址 |
| `key` | 空 | 服务器密钥，首次启动自动生成。**绝不进仓库** |
| `sync-seconds` | 5 | 同步间隔（最少 2） |
| `native-dialog` | true | 现代客户端使用 Paper 原生 Dialog 菜单；旧客户端/测试机器人回退箱子界面 |
| `hud.enabled` | true | 屏幕右侧记分板 HUD 开关 |
| `vitals.enabled` | true | 口渴/理智系统开关（关闭时不扣不显示；死亡保留饥饿仍生效） |
| `vitals.thirst.max` | 100 | 口渴上限 |
| `vitals.thirst.decay-interval-seconds` / `decay-amount` | 60 / 1 | 生存/冒险在线口渴下降间隔（秒）/每次量 |
| `vitals.thirst.water-bottle-restore` / `water-bucket-restore` / `water-edge-restore` | 30 / 40 / 15 | 水瓶 / 水桶 / 水边空手喝水恢复口渴 |
| `vitals.thirst.drink-cooldown-seconds` | 1.5 | 喝水共用冷却（秒） |
| `vitals.thirst.empty-damage-amount` / `empty-damage-interval-seconds` | 1.0 / 4 | 口渴为 0 时周期扣血量 / 间隔（秒） |
| `vitals.thirst.restore-on-sleep` | 20 | 真正睡过一晚口渴恢复量 |
| `vitals.sanity.max` | 100 | 理智上限 |
| `vitals.sanity.damage-loss` / `damage-cooldown-seconds` | 4 / 2 | 每次实际受伤理智扣减 / 冷却（秒） |
| `vitals.sanity.awake-hours-threshold` / `awake-decay-interval-seconds` / `awake-decay-amount` | 2 / 60 / 1 | 连续清醒超过阈值（小时）后理智下降间隔（秒）/每次量 |
| `vitals.sanity.restore-on-sleep` | 100 | 真正睡过一晚理智恢复量（默认回满） |
| `vitals.sanity.low-threshold` / `nausea-amplifier` / `slowness-amplifier` / `regen-multiplier` | 30 / 0 / 0 / 0.5 | 头晕阈值 / 反胃等级 / 缓慢等级 / REGEN 与 SATIATED 回血倍率 |
| `teleport-cooldown` | 10 | 所有玩家传送共享的基础冷却（秒，成功传送后才计时；0 = 关闭；Lv18 ×0.75、Lv20 ×0.5；OP/管理模式无冷却） |
| `teleport-commands` | home, back, spawn, tpa, tpahere, tpaccept, warp, jump, top, bottom, tpr, trapped, tp, tphere, tpo, tpohere, tppos, tpall, tpaall, tpoffline, togglejail | 受共享冷却的命令主名（别名由 `canonicalLabel` 归一） |
| `costs.repair-per-100` / `repair-min` / `feed` / `heal` | 3 / 5 / 5 / 10 | 收费功能价格 |
| `blood-moon-chance` / `black-moon-chance` / `death-moon-chance` | 0.14 / 0.04 / 0.015 | 每晚月相概率 |
| `mob-health-hostile` / `mob-health-friendly` | 1.5 / 1.5 | 全生物血量倍数 |
| `moon-item-chance-blood/black/death` | 0.02 / 0.03 / 0.05 | 月相道具掉率 |
| `moon-mark-coins` | 3000 | 三枚印记兑换金币 |
| `lightning-fire` | false | 道具召来的雷是否点火 |
| `ore-finder-cooldown` | 30 | 洞穴探测器冷却 |
| `home-compass-cooldown` | 600 | 归家罗盘冷却 |
| `storm-dash-cooldown` | 3 | 风暴三叉戟冲刺冷却 |
| `wind-sword-cooldown` | 4 | 风刃剑冷却 |
| `eclipse-wave-cooldown` | 3 | 月蚀之刃剑气冷却 |
| `thor-hammer-cooldown` | 5 | 雷神锤冷却 |
| `team-beacon-cooldown` | 300 | 队友信标冷却 |
| `wither-staff-cooldown` | 1 | 凋零之杖冷却 |
| `ghost-coat-cooldown` | 600 | 幽灵外套冷却 |
| `ore-finder-radius` / `-seconds` / `-uses` | 16 / 10 / 20 | 洞穴探测器 |
| `grow-powder-radius` | 4 | 催熟粉半径 |
| `wide-hoe-radius` | 2 | 广域锄头（2 = 5×5） |
| `frost-seconds` | 3 | 寒霜箭冻住秒数 |
| `blast-arrow-radius` / `-damage` | 3 / 6 | 爆裂箭 |
| `morph-seconds` | 60 | 变身药水 |
| `vampire-ratio` / `eclipse-vampire-ratio` | 0.15 / 0.2 | 吸血比例 |
| `execute-threshold` | 0.2 | 处决血量比例 |
| `thorns-ratio` | 0.3 | 反伤比例 |
| `wind-sword-damage` / `eclipse-wave-damage` / `boomerang-damage` | 6 / 8 / 7 | 伤害 |
| `storm-dash-speed` | 2.0 | 冲刺速度 |
| `double-jump-power` | 0.9 | 二段跳高度 |
| `fast-saddle-speed` / `-jump` | 1.6 / 1.4 | 快马鞍 |
| `tree-axe-max` | 128 | 连锁斧最多砍几块 |
| `quake-damage-per-block` / `quake-max-damage` / `quake-radius` | 2 / 60 / 5 | 震地锤 |
| `soul-scythe-per-kill` / `-max` | 0.05 / 10 | 吸魂镰刀 |
| `ghost-coat-health` | 8 | 幽灵外套免死后留血 |
| `wither-staff-damage` / `-splash` | 8 / 4 | 凋零之杖 |
| `unbreak-badge-levels` | 5 | 不碎徽章铁砧经验 |
| `fly-pack-tickets` | 3 | 飞行券包张数 |
| `moon-wither-chance-blood/black/death` | 0.15 / 0.35 / 0.6 | 自然刷月相凋零概率 |
| `moon-wither-idle-minutes` | 20 | 无人消散时间 |
| `moon-wither.<blood\|black\|death>.health/attack/scale` | 3,1.5,1 / 6,2,1.5 / 20,3,4 | 月相凋零强度 |
| `level-bonus.*` | 见 docs/02 第 9 节 | 等级属性加成 |
| `performance.enabled` | true | 附加世界性能自动优化总开关 |
| `performance.excluded-worlds` | `[world_nether, world_the_end]` | 不套用附加世界限制的世界名 |
| `performance.extra-view-distance` / `extra-simulation-distance` | 8 / 6 | 附加世界视距 / 模拟距离上限（只往低调；有效范围 2~32，范围外跳过并警告） |
| `performance.extra-limit-spawns` | true | 是否限制附加世界刷怪 |
| `performance.extra-monster-limit` / `extra-animal-limit` / `extra-water-animal-limit` / `extra-ambient-limit` | 30 / 8 / 3 / 5 | 附加世界各类生物同时上限（只往低调） |
| `performance.extra-ticks-per-monster-spawn` | 2 | 附加世界怪物刷新尝试间隔（tick，只往大调；世界设为 0 关闭刷怪时保持关闭） |
| `performance.extra-border-radius` | 0 | 附加世界边界半径（格，0 = 不改；新世界建议设 3000；直径须在 [1, 边界最大尺寸] 内，范围外跳过并警告） |
| `twilight.enabled` | true | 暮色世界开关（菜单开关会写回这个文件） |
| `twilight.min-level` | 20 | 全服解锁等级 |
| `twilight.dusk-time` | 12600 | 锁定时间 |
| `twilight.portal-min-flowers` / `portal-allow-grass` | 8 / true | 建门条件 |
| `twilight.mob-health` / `mob-attack` / `loot-multiplier` | 1.5 / 1.5 / 1.5 | 暮色怪 |
| `twilight.moon-item-chance` / `token-chance` | 0.01 / 0.01 | 暮色掉落 |
| `twilight.summon-cooldown` | 600 | 召唤首领冷却（秒，每人） |
| `twilight.boss-idle-minutes` | 20 | 首领闲置消失 |
| `twilight.lich-staff-cooldown` / `lich-staff-damage` | 2 / 7 | 巫妖法杖 |
| `twilight.bosses.<naga\|lich\|hydra>.health/attack/scale` | 300,8,5 / 400,7,2.5 / 600,12,1.6 | 首领（血 ≤1024、体型 ≤16） |
| `resource-pack.enabled` / `required` / `prompt` | true / false / 「暮色世界和特殊道具的外观，需要下载」 | 资源包（老配置里的旧提示「菜单界面、……」开服时自动改成新提示） |
| `spirit.enabled` | true | 精灵功能开关 |
| `spirit.tier2-hours` / `tier3-hours` | 10 / 55 | 累计专注满多少小时解锁精灵 2/3 阶技能 |
| `spirit.starter-ball` | true | 首次打开精灵界面且无精灵/抓宠球时赠送空抓宠球 |
| `spirit.cat-speed-percent` / `wolf-assist-percent` / `fox-fall-reduce-percent` / `parrot-warn-radius` | 5 / 10 / 25 / 12 | 猫移动速度加成、狼助战伤害加成、狐狸摔落减伤、鹦鹉警戒半径 |
| `world-events.enabled` | true | 世界事件总开关 |
| `world-events.min-days` / `max-days` | 10 / 30 | 每次事件持续的游戏内天数（随机，20 分钟 = 1 天） |
| `world-events.normal-min-days` / `normal-max-days` | 5 / 50 | 事件之间的无事件日天数；`normal-max-days` 最多按 50 算 |
| `world-events.weather.<war\|famine\|plague\|death>` | clear / clear / rain / thunder | 各事件期间主世界固定天气（clear 晴天 / rain 阴雨 / thunder 雷暴） |
| `world-events.war.retaliate-damage` / `retaliate-interval-seconds` / `anger-seconds` / `anger-radius` | 3.0 / 1.5 / 30 / 20 | 被激怒的生物贴近后每次近战反击的伤害、两次近战反击的最短间隔（秒）、记仇时长（秒）、离开攻击者多远就放弃追击（只限追击距离，不是伤害距离） |
| `world-events.war.death-damage` | 4.0 | 生物死亡对击杀者的绝对伤害（无视护甲/抗性/保护附魔） |
| `world-events.war.creeper-replace-chance` | 0.35 | 主世界自然刷新敌对怪变苦力怕的概率 |
| `world-events.famine.exhaustion-multiplier` / `hunger-seconds` / `hunger-amplifier` | 2.0 / 30 / 1 | 疲劳值倍数、掉血后饥饿时长（秒）、饥饿等级 |
| `world-events.plague.witch-replace-chance` | 0.25 | 主世界自然刷新敌对怪变女巫的概率 |
| `world-events.plague.group-interval-seconds` / `group-chance` / `group-min` / `group-max` / `group-radius` / `max-nearby` | 90 / 0.4 / 2 / 4 / 16 / 12 | 僵尸村民群判定间隔、触发概率、每次数量、刷新半径、玩家附近上限（32 格内） |

| `revive.daily-lives` | 5 | 每日基础复活次数（≥0；网页番茄当天每个再 +1） |
| `claim-rewards.8/16/24/32/40` | 100/150/200/300/400 | 新领地奖励表，按当前等级应得总数与 PDC 对账；老领地不回收，只扣未使用的格子（初始 100 格由 GP `InitialBlocks` 控制） |
| `siege.enabled` | true | 攻城怪功能总开关 |
| `siege.sight-range` / `lose-range` / `memory-seconds` | 20 / 32 / 20 | 工具怪视野、丢失距离、仇恨记忆时长（秒） |
| `siege.break-limit` / `break-interval-ticks` / `tool-damage` / `break-drops` | 12 / 24 / 1 / false | 拆块上限、每次拆块间隔 tick、每块耗工具耐久、是否掉方块 |
| `siege.creeper-chance` / `creeper-scale` / `creeper-explosion-radius` | 0.22 / 1.7 / 5 | 自然苦力怕转攻城苦力怕概率、体型（限制 1.5–2）、爆炸半径（限制 3–8） |
| `siege.creeper-fuse-ticks` / `creeper-sight-range` / `creeper-trigger-distance` / `creeper-memory-seconds` / `creeper-lose-range` | 50 / 20 / 4 / 20 / 32 | 攻城苦力怕引信 tick、视野、贴墙/贴身触发距离、记忆时长、丢失距离 |
| `militia.enabled` | true | 民兵功能总开关 |
| `militia.pickup-distance` / `patrol-radius` / `defend-radius` / `target-radius` / `max-attackers-per-target` | 3 / 7 / 18 / 18 / 3 | 拾取半径、巡逻半径、守卫/索敌半径、同一目标同时围攻上限 |
| `militia.melee-damage-base` / `ranged-cooldown-ticks` / `alarm-radius` / `alarm-cooldown-seconds` | 2.5 / 24 / 30 / 8 | 民兵空手/持剑近战基础伤害、弓箭冷却、警报半径和冷却 |
| `village.enabled` | true | 文化村庄总开关 |
| `village.discover-radius` | 48 | 走进锚点多少格内自动发现（三维距离） |
| `village.discover-rep` | 5 | 首次发现加的声望（每村一次） |
| `village.place.min-distance` | 80 | 两村锚点最小水平距离（格） |
| `village.place.guard-count` | 2 | 每村守村铁傀儡数量（限制 0–6） |
| `village.donate.radius` | 32 | 离锚点多近才能打开/使用捐赠 |
| `village.donate.items-per-rep` | 4 | 每捐满多少件 +1 声望（余数累计） |
| `village.donate.rep-daily-cap` | 40 | 每人每村每天捐赠声望上限 |
| `village.trade.trade-rep-buy` | 2 | 每次购买 +声望 |
| `village.trade.trade-rep-sell` | 1 | 每次出售 +声望 |
| `village.trade.trade-rep-daily-cap` | 20 | 每人每村每天交易声望上限（买 + 卖合计） |
| `village.trade.sell-ratio` | 0.4 | 特产回购价 = 基础买价 × 此比例（最低 1） |
| `village.trade.base-stock` | 6 | 每种特产每日基础库存 |
| `village.trade.stage-stock-bonus` | 1 | 每完成一个建筑阶段（共 12 个），每日库存 +1 |
| `village.trade.max-stock` | 12 | 每日库存上限 |
| `village.trade.wonder-stock-bonus` | 2 | 奇观建成后每日库存额外 +2（仍受 `max-stock` 限制） |
| `village.trade.wonder-discount` | 0.9 | 奇观建成后该村特产购买价倍率 |
| `village.trade.sell-min-tier` | 1 | 从第几档（0 起算，1 = 熟悉）可以出售 |
| `village.reputation.tiers` | `[0, 40, 120, 260]` | 四档门槛（陌生/熟悉/可靠/挚友） |
| `village.reputation.vote-tier` | 2 | 从第几档可以投票（2 = 可靠） |
| `village.reputation.buy-multipliers` | `[1.1, 1.0, 0.9, 0.8]` | 各档购买价倍率 |
| `village.reputation.max` | 9999 | 声望上限 |
| `village.hawker.rotate-days` | 3 | 行商每几天轮换一个文化 |
| `village.hawker.stock-per-good` | 4 | 行商每周期每种特产库存 |
| `village.hawker.per-player-limit` | 2 | 行商每周期每人每种限购 |
| `village.hawker.price-multiplier` | 1.2 | 行商价格 = 基础买价 × 此倍率（不吃声望/奇观折扣） |
| `village.quests.daily-offers` | 2 | 每日基础候选委托数（限制 1–3） |
| `village.quests.bonus-offer-tier` | 2 | 达到该声望档位后每日候选 +1（仍最多 3 个） |
| `village.quests.max-active` | 3 | 同时最多进行几个委托 |
| `village.quests.deliver-minutes` | 60 | 交材料委托时限（分钟） |
| `village.quests.courier-minutes` | 20 | 限时送达时限 |
| `village.quests.fetch-minutes` | 45 | 寻回失物时限 |
| `village.quests.visit-minutes` | 30 | 拜访地点时限 |
| `village.quests.fail-rep` | 5 | 委托失败/放弃扣的声望 |
| `village.quests.arrive-radius` | 4 | 送达/拜访算到达的半径（格） |
| `village.siege.enabled` | true | 守村战开关 |
| `village.siege.every-days` | 5 | 每隔几天到期一次 |
| `village.siege.trigger-radius` | 64 | 到期后有玩家进村多少格内触发预警 |
| `village.siege.warning-seconds` | 10 | 预警倒计时（秒；测试服在 `tests/server-overrides.txt` 改成 2） |
| `village.siege.duration-seconds` | 180 | 战斗时限（秒） |
| `village.siege.base-raiders` | 4 | 基础盗匪数量 |
| `village.siege.raiders-per-project` | 1 | 每完成一个普通项目（阶段 3）多几只盗匪 |
| `village.siege.max-raiders` | 10 | 盗匪数量上限 |
| `village.siege.win-rep` | 15 | 参与者胜利声望 |
| `village.siege.win-coins` | 15 | 参与者胜利金币 |
| `village.siege.fail-progress-loss` | 0.2 | 失利扣除当前阶段已捐进度的比例 |
| `village.attack-penalty.rep` | 15 | 攻击村长/守卫扣的声望 |
| `village.attack-penalty.cooldown-seconds` | 30 | 同玩家同村扣声望冷却（秒） |


## 5. 菜单动作

现代客户端的主菜单、子页和确认框由 `DialogMenus` 用 Paper Dialog API 构建：按钮回调直接调用既有命令或 `MenuGui`/`ShopGui` 页面。主菜单入口：专注/网页、新手指南、今日复活、商店、等级奖励、精灵伙伴、世界事件、我的家、我的领地、在线玩家、传送与回城、飞行与外观、随身工具、消息与设置、暮色世界，以及管理模式/管理员面板。商品、精灵、等级、世界事件和管理员页面继续使用箱子界面；ViaVersion 后的旧协议客户端和自动化机器人自动走 `MenuGui` 箱子界面（主菜单同样有今日复活/新手指南/我的家/我的领地/在线玩家/消息设置入口，以及多 home、多领地及子领地、玩家操作子页）。`/menu guide`、`/menu revive` 在两个界面下都直达对应页；进服 3 秒提示在 [打开菜单] 后加可点 [先看新手指南]。
家数量上限走 Essentials `getHomeLimit` 反射（与 `/sethome` 一致，`unlimited` 显示不限）；菜单信任/取消信任通过 `JiangHu.trustAtFoot` 要求站在自己的领地里，避免 GriefPrevention 站在外面时把权限改到所有领地。

家/领地/玩家数据在 `JiangHu` 共用：`homes(p)`/`homeNames(p)`（反射读 Essentials 所有家并按 home/home2… 排序）、`maxHomes(p)`（按 `essentials.sethome.multiple.homeN` 权限）、`nextHomeName(p)`（下一个空位）、`renameHome(p, old, new)`（校验后调用 Essentials `/renamehome`）、`claimOverview(p)`（反射读 GriefPrevention `PlayerData.getClaims()`/`getRemainingClaimBlocks()`，返回 `ClaimInfo` 列表，含领地 id 和自定义名字）、`claimStatus(p)`、`renameClaim(p, id, new)`（校验归属后存 `claim-names.yml`，按 GP 领地 id 存，子领地也可单独改；放弃领地时顺手清掉名字）、`abandonClaim(p, all)`（先判断是否在领地/是否自己的/带子领地用 `abandontoplevelclaim`，全部用 `abandonallclaims confirm`，返回中文结果）。菜单里的敏感操作（新建/覆盖/删除家、放弃领地、信任/取消信任、爆炸开关、管理模式）都先走 `MenuGui.confirm` 二次确认；改名通过对话框/聊天输入新名字，非破坏性操作不额外二次确认。

输入类表单（网页密码、商店搜索、写信、称号、管理员数值、购买数量）在 `ShopDialogs`。需要新增菜单按钮时，Dialog 在 `DialogMenus.openMain` 和对应子页加，箱子兜底在 `MenuGui.open` 和对应子页加；权限未解锁时沿用 `MenuGui.unlockLevel` 显示等级/还差多少小时提示。

世界事件页在 `MenuGui.openEvents`（原生 Dialog 主菜单和箱子菜单都有入口），管理员在 `MenuGui.openAdmin("events")` 开启/结束（确认框二次确认）。

跑酷世界入口：原生 Dialog 主菜单「跑酷世界」按钮（`DialogMenus.openMain`）和箱子主菜单槽 44「跑酷世界」（`MenuGui.open`，钻石靴子）都调 `ParkourManager.openMenu`，`/parkour`（别名 `/pk`）同样。`openMenu` 在 `DialogMenus.supported(p)` 为 true 时走 `openDialog`（列表页每页 6 张图 + 单图子页 `openMapDialog`），否则走 `chatMenu` 聊天栏可点菜单（旧客户端/测试机器人，不是箱子界面）。

文化村庄入口：原生 Dialog 主菜单和箱子主菜单槽 43「文化村庄」打开首页（`VillageManager.openHome`，现代客户端走 `VillageDialogs`，旧客户端/机器人走 `VillageGui`）；箱子管理页槽 22「文化村庄管理」打开 `villages.openAdmin`（`VillageGui.openAdmin` / `openAdminVillage`：跨日、行商轮换、传送/推进/修复/重置/删除/守村战）。捐赠、特产商店、出售、委托、投票、行商和说明页在 `VillageGui`（原生 Dialog 的按钮也转到这些箱子页；传送和放置/删除/重置/守村战复用 `MenuGui.confirm`）；`/jh village`（别名 `/jh villages`、`/jh 村庄`、`/jh 文化村`）与 `/uitest village`（`info <id>`、`count <id> <project>`、`landmark <id> <project> <stage>`、`protects <world> <x> <y> <z>`、`trybreak <player> <world> <x> <y> <z>`、`player <name> <id>`、`stock <id>`、`hawker`、`effects <player>`、`consume <player>`、`entities <id>`、`lint`）命令详见 docs/02 第 22 节和 docs/10 第 2 节。

今日复活页在 `DialogMenus.openRevive` / `MenuGui.openRevive`，新手指南页在 `DialogMenus.openGuide` / `MenuGui.openGuide`；数据只读用 `ReviveManager.snapshot(uuid)`（跨日按重置值返回，不写盘），「打开专注网页」复用 `JiangHu.sendWeb`。管理员「复活」标签在 `MenuGui.openAdmin("revive")`，单人和「重置全部今日复活」确认后都调用 `ReviveManager.command` 的 reset 路径（`resetOne`/`resetAll`，全部清空所有已知记录含离线）。

匠造台入口：原生 Dialog 主菜单「匠造台」按钮（`DialogMenus.openMain`，提示「用材料做部件，拼出自己属性的镐、剑、斧、锹」，点击走 `DialogMenus.chest(p, plugin.toolForge::openHome)`）和箱子主菜单槽 45「匠造台」（`MenuGui.open`，`SMITHING_TABLE`，`plugin.toolForge.openHome`）；`/zao`（别名 `/匠造`）直接打开。页面都在 `ToolForge`（自建 `Holder` 箱子界面）：`openHome`（槽 11 做部件/13 组装工具/15 材料图鉴/22 返回主菜单）、`openParts`（6 行部件 × 7 材料列，点格子 `craft` 扣材料给部件）、`openMaterials`、`openAssemble`（`openHead`→`openHandle`→`openBinding`→`openConfirm`，槽 20 `confirmAssemble` 扣三件部件给工具，槽 22 重新选，槽 24 取消；选择存 `Map<UUID,Sel>`，`PlayerQuitEvent` 清理）；测试辅助 `debugHand`/`debugOpen`/`debugGivePart`/`debugGiveTool` 供 `/uitest tinkers` 反射调用。

村公所入口：原生 Dialog 主菜单「村公所」按钮（`DialogMenus.openMain`，提示「收集包、出货箱和村长的每日求助」，点击走 `DialogMenus.chest(p, plugin.villageHall::openHome)`）和箱子主菜单槽 46「村公所」（`MenuGui.open`，`LECTERN` 讲台图标），`/cun`（别名 `/村公所`）同样打开 `VillageHall.openHome`；主页返回主菜单走 `JiangHu.openMenu(p, "menu")`。

## 6. 网页 Worker 代码（`web/worker.js`）

- 顶部常量：`TZ`（北京时间）、`COIN_PER_MIN`、`BASE_DAILY_LIMIT`、`SESSION_DAYS`、`SCALE`（测试环境把专注时长放大 2000 倍）、`RID_KEEP_MS`；底部：`PACK_CHUNK`、`PACK_MAX`、`MOB_DAILY_CAP`、`BOSS_DAILY_CAP`（100）；`parseRid()` 校验可选请求编号（1–64 位字母数字 `_` `-`）；`cleanFocusLabel(v, max = 30)` 只接受字符串，去 `§x` 十六进制/`§[0-9a-fk-or]`/残留 `§`，把 Cc/Cf/Zl/Zp 替换为空格，Unicode 空白压成一个空格并 trim，按 Unicode 码点截断到 `max`；`STREAK_TIERS = [[3,1.1],[7,1.2],[30,1.3]]`、`streakMult`、`nextStreakTier`（`{days,need,mult}` 或 `null`）、`effectiveStreak(p, now)`（仅 `last_day` 为今天/昨天/提前结算的明天时返回 `streak`，否则 0）、`rankHasReward`（不算 `coins`；当前 Lv5/29/37 为空档）、`nextUnlockRank(level)`（返回 `{level,name,hours,reward}` 或 `null`）、`historyLabel`（空/纯空白归「未填」）。
- `class Hub extends DurableObject`：`constructor` 建表（新列用 `ALTER TABLE ... ADD COLUMN` 包 try，向后兼容，**加字段照这个写法，不要删表**；幂等表 `earned_rid(rid, uuid, kind, granted, created)`、`charged_rid(rid, uuid, amount, created)`、`granted_rid(rid, uuid, amount, created, kind, extra)`、`bought_rid(rid, uuid, item, qty, result, created)`），并建索引 `idx_events_unacked`（`events(id) WHERE acked = 0`）、`idx_events_acked`（`events(created) WHERE acked = 1`）、`idx_focus_running`、`idx_focus_uuid_done`（`focus(uuid, status, finished)`，供历史明细/近 7 天标签聚合）、`idx_focus_done_at`（`focus(uuid, status, COALESCE(finished, start) DESC, id DESC)`）、`idx_sessions_uuid`、`idx_sessions_expires`、`idx_pw_pending_uuid`、`idx_pw_pending_expires`、`idx_login_fail_until`、`idx_ledger_uuid`、`idx_daily_day`、`idx_earned_rid_created`、`idx_charged_rid_created`、`idx_granted_rid_created`、`idx_bought_rid_created`；`last_sync` 先更新内存、名单/OP 变化或每 60 秒才写库；`/api/server/register` 仅建库/重置密钥后 5 分钟窗口内开放并按 IP 限制失败次数；`/api/server/buy` 和 `/api/server/grant`（coins/title/fly_* 全部 kind）支持可选 rid 去重与 409 冲突；`admins()`/`isWebAdmin()`（有 meta `admins` 同步记录时以同步名单为准，允许清空；无记录回退 `DATA.admins`；实例内缓存 `_adminsVal`/`_adminsRaw`，`sync` 写 meta 处同步刷新；`profile().admin` 和 `/api/admin` 鉴权用 `isWebAdmin()`，OP 的 `players.admin` 照旧并集）、`admin()`、`moveLevel()`、`ensurePlayer()`（存在时只在名字变了才 UPDATE，同名迁移 UUID）、`profile()`（`withClaim` 才带 `claim_given`；第 4 参可选传预取 `{today, running}` 供 `sync` 批量复用，不传照旧单查；保留旧 `streak`/`next`，新增 `streak_days`/`streak_mult`/`streak_next`/`next_unlock`，`/api/me` 能拿到这些派生字段）、`focusStart/Cancel/Finish()`（`focusStart` 用 `cleanFocusLabel(label, 30)` 清洗后存库；`tomatoesFor(minutes)`：≥90→4、≥60→3、≥45→2、否则 1；完成时 `gain = round(minutes × COIN_PER_MIN × streakMult(streak))`，今日首个番茄再 ×2，`daily.sessions` 累加番茄数，`focus.coins` 存最终金币，账本 reason 附「今日首个双倍 / 连续 N 天金币 +P%」；事件 `focus` 带 `minutes/coins/tomatoes/today_tomatoes/day/name/first_today/streak/streak_bonus`，响应同时保留 `firstToday` 并新增 `first_today`/`streak_bonus`；测试版可提前结算）、`checkLevel()`（可传已读出的玩家行，避免重复查）、`buy()`、`useTicket()`、`setTitle()`、`board()`（`focusing` 只含 `start + minutes*60000 > now` 的未到期会话）、`tx(fn)`（包 `ctx.storage.transactionSync`，带重入标记 `_inTx` 供内部嵌套调用；多步写入 `focusFinish/buy/earn/moveLevel/admin/sync/pack 上传/setpw/pwconfirm/...` 都在里面，事务内不做 await/网络）、`maintain()`（最多每小时一次，实例内 `_maintainedAt` 未过期直接返回；清理 7 天前已确认的 `events`、7 天前的 `earned_rid`/`charged_rid`/`granted_rid`、过期的 `login_fail`/`sessions`/`pw_pending`，不删专注/账本等玩家可见历史）、`ackEvents(rawIds)`（过滤正安全整数、去重，按 500 个分片用 `json_each` 一条 UPDATE 批量确认，`/api/server/ack` 与 `/api/server/sync` 共用）、`authLimited(ip)`（`cf-connecting-ip` 内存固定窗口，每 IP 每分钟登录+注册最多 30 次，超了 429）、`packMeta()`（内存缓存资源包元数据）和 `/pack.zip` 整包内存缓存（上传后失效）、`fetch()`（路由；`/api/server/sync` 返回顶层 `day` 和每个玩家的 `today_tomatoes`、`running_label`（`profile().running.label` 经 `cleanFocusLabel(..., 30)` 清洗；无进行中/空/非字符串为空串；`board()`、`/api/status`、管理列表和事件不带标签）以及 `streak_days`/`streak_mult`/`streak_next`/`next_unlock`（同时保留旧 `streak`/`next`），在线玩家的事件全发且优先、离线只发 `focus`/`setlevel`/`claim`/`title`，`ORDER BY ... LIMIT 100`，`data` 仍是 JSON 对象；`/api/server/earn` 的 `today` 是该类（打怪/Boss）当日累计、`cap` 按 `kind` 返回 20/100，带 `rid` 时同事务写 `earned_rid`，同 rid 重放（同 uuid/kind）返回原 `granted` 和当前 `today`/`coins`/`cap`；`/api/server/charge` 带 `rid` 时同事务写 `charged_rid`，同 rid 重放返回 `{ok:true, coins: 当前}`，业务失败不记；`/api/server/grant` 的 coins 分支支持可选 `rid`（`parseRid`，1–64 位字母数字 `_` `-`，非法 400）：同事务写入 `granted_rid`，同 rid + uuid + amount 重放返回 `{ok:true, coins: 当前, rid:true}` 不再加币，同 rid 换玩家或金额返回 409，不带 rid 保持旧行为（`rid:false`），飞行券/称号分支不变；`/api/server/sync` 把 `body.admins` 清洗（字符串、trim、小写、`[a-z0-9_]{2,16}`、去重、最多 200）存 meta `admins`，空数组也覆盖；`/api/server/revive` 返回 `{ok, day, today_tomatoes}` 给插件登录时核对；`/api/history` 需登录，返回 `{ledger, days, focus, tags}`：`focus` 查本人 `status='done'` 最近 30 条按 `COALESCE(finished,start) DESC, id DESC`，字段 `{start,finished,minutes,label,coins}`（空标签归「未填」）；`tags` 汇总 `COALESCE(finished,start) >= 北京时间近 7 天起点` 的 done 记录为 `{label,sessions,minutes,coins}`，按分钟降序/标签码点升序；不进入公开接口）。
- 默认导出 `fetch`：`/` 返回 HTML，`/api/config`，`/map` 跳转，`/icons/*`，其余 `/api/*` 和 `/pack.*` 转给 Durable Object。
- `web/app.html`：单页两个视图，底部固定按钮切换：`focus`（专注，默认：番茄钟、今日专注，底部等级进度/累计小时/连续天数、当前连续加成/下一档和下一级解锁行；`finishFocus` 的 toast/Notification 附「今日首个双倍 / 连续 N 天金币 +P%」说明）、`game`（游戏：标签 `shop` 商店、`board` 排行、`history` 记录、`levels` 等级、`guide` 攻略、`admin` 管理员可见；`history` 页有近 30 天柱状图、近 7 天标签汇总、最近专注明细（时间/标签/分钟/金币）和金币流水，旧响应缺 `focus`/`tags` 时显示空态，所有标签文本经 `esc` 转义；`levels` 页显示连续倍率、下一级解锁行和行内「下一级解锁」标记；商店顶部显示飞行券「用一张」，底部显示今日下单次数和商店折扣）。`view` 由网址 hash 决定（`#game` 为游戏，其余为专注），`setView()` 改 hash，`hashchange` 监听切视图并关闭弹窗，刷新和浏览器前进后退都停在当前视图；登录默认回 `focus` 并清掉 hash，退出清 `page`/`shopQ`。专注沉浸模式（大倒计时、Wake Lock、点两下放弃）、103 句励志语录。`__BUILD__` 会被替换成配置哈希，防缓存。前端缓存与按需刷新：`/api/config` 每次页面加载只拉一次（`CFG` 非空就不再拉，`__BUILD__` 变了整页刷新自然重取）；`api()` 捕获 fetch 异常/非 JSON 返回 `{error}`，`configOk()`/`meOk()` 校验结构（配置为空、缺 ranks/shop 数组或带 error 都算失败），配置失败时 `CFG=null`，`render()` 在访问 `CFG.*` 前显示「配置加载失败」+「重试」按钮（登录页和已登录页都有，登录表单仍显示、不白屏），点重试重新调用 `load()`；前端纯函数 `STREAK_TIERS`/`streakMult`/`nextStreakTier`/`rankHasReward`/`nextUnlockRank`/`bonusInfo` 在旧 `/api/me` 缺新字段时按 `streak`/`level` 和 `CFG.ranks` 回退，新接口明确返回 `null` 时尊重 `null`；`labelText`/`bjTime`/`fmtMin`/`focusRewardNote` 负责空标签「未填」、北京时间、分钟和奖励备注；`/api/board` 只在点「排行」标签时拉，60 秒轮询只在页面可见且停在排行页时刷新并重绘；商店搜索输入防抖 150ms（切标签/退出清掉定时器）；离开专注或退出登录清掉语录/计时器。

## 7. 脚本（`scripts/`）

| 脚本 | 输入 → 输出 | 谁跑 |
|---|---|---|
| `resolve.py` | `server.conf` + `plugins.txt` + `build-out/*.jar` → `plugins.lock`、`build-out/problems.txt` | Actions |
| `gen_ranks.py` | `ranks.txt` → `ranks.json` + LuckPerms yaml 分组/晋升线 | Actions（本地也可跑） |
| `build_assets.py <输出目录>` | Mojang 客户端 jar + `shop.txt` + `ranks.json` → 物品图标 png + `names.json` | Actions（需 pillow、numpy） |
| `build_worker.py [names.json]` | `web/worker.js` + `app.html` + ranks + shop + admins + names → `build-out/worker.js`、`build-out/shop.json` | Actions / 手动 |
| `deploy_worker.py` | `build-out/worker.js` → Cloudflare（环境变量 `CF_API_TOKEN`、可选 `CF_ACCOUNT_ID`、`CF_WORKER_NAME`、`CF_NEW=1`） | Actions（有 Secret 时）/ 手动 |
| `gen_shop.py <数据目录>` | 客户端物品列表、中文语言文件、服务端配方/标签/附魔数据 → 重写 `shop.txt` 标记行以下 | 手动 |
| `gen_item_looks.py <暮色森林 1.21.x 仓库> <26.3 client.jar>` | `MoonItems.java` 的 `def(...)` + `LOOKS` 表（以及 `tinkers_looks.py` 的匠造台 42 个部件图标和 196 个工具模型）→ `custom/jianghu/src/main/resources/pack/`（贴图、模型、原版物品定义覆盖、`credits.txt`、`files.txt`）；同时生成 HUD 独立字体 `assets/jianghu/font/hud.json` 和 4 张图标 `assets/jianghu/textures/font/hud_*.png`（`HUD_ICONS`/`draw_hud`，不碰默认字体 `default.json`） | 手动 |
| `tinkers_looks.py` | 匠造台图标/模型（由 `gen_item_looks.py` 调用）：7 材料色板、6 部件 × 7 材料的 42 张 16×16 部件贴图、4 工具 × 7 头材料 × 7 柄材料的 196 个三层 handheld 模型；`credits.txt`/`files.txt` 的匠造台条目也由它提供（CC0 自绘） | `gen_item_looks.py` 自动调用 |
| `gen_tw_models.py <暮色森林 1.21.x 仓库>` | 模组 Java 里的模型几何 + 贴图 → `server/plugins/BetterModel/models/tw_*.bbmodel`（加 idle/walk/attack 动画） | 手动 |
| `gen_parkour_maps.py` | 无输入 → 重写 `custom/jianghu/src/main/resources/parkour/maps/*.json`（删掉不在 `MAP_BUILDERS` 里的旧 JSON）并逐张做连通性校验（只用 Python 标准库、无随机数） | 手动 |
