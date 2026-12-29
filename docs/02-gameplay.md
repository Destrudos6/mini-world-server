# 02 玩法设计全集

每一项写清：规则 → 配置在哪 → 代码在哪。数值以代码/配置为准；本页数值抄自 2026-12-19 的代码（第 22 节文化村庄抄自 2026-12-22，第 23 节跑酷世界抄自 2026-12-23，第 24 节建筑魔杖抄自 2026-12-23）。
「config」指服务器上的 `plugins/MiniWorld/config.yml`（默认值在仓库 `custom/jianghu/src/main/resources/config.yml`，新加的项开服时会自动补进服务器的文件，**已存在的项不会被仓库默认值覆盖**——要改线上数值，改服务器上的文件或在代码里改默认值并让用户删掉那一项）。

---

## 1. 专注与等级（40 级）

### 规则

- 玩家只能在网页 https://mc.zefx.site 开番茄（5–120 分钟），游戏里只显示进度条（BossBar「专注中 · 标签 · 还剩 mm:ss」，无标签时「专注中 · 还剩 mm:ss」）。用户认为游戏里开专注不合理，已删掉，**不要再加回来**。
- 专注标签：网页开番茄时可填「在做什么」（可选）。Worker `cleanFocusLabel` 去掉 `§` 色码、控制字符、零宽/双向字符，空白压成一个空格，按 Unicode 码点最多 30 个后存库，并通过服务器密钥接口 `/api/server/sync` 的 `running_label` 下发（`/api/board`、`/api/status`、管理列表和事件都没有标签）。插件所有展示再清洗并最多 10 个码点（超过取前 9 个 + `…`），只用 `Component.text` 纯文本渲染；标签只给本人看：BossBar、原生 Dialog/箱子主菜单的专注行、记分板「番茄钟 还剩 MM:SS · 标签」行尾。主菜单另有「在线 N 人 · 专注中 M 人」摘要（含自己，在线玩家页不含自己）；在线玩家页只显示好友「专注中 · 剩 N 分钟」（Dialog 放按钮 tooltip、箱子放头颅 lore），按钮/头颅名称保持玩家名，不显示好友标签。
- 连续金币加成：连续专注 3 / 7 / 30 天，金币分别 ×1.1 / ×1.2 / ×1.3（基准为 0.4 金币/分钟）。只有 `last_day` 是今天、昨天（或提前几秒跨午夜结算到明天）时连续天数才算数，断签显示 0 天/×1.0；Worker `profile()` / sync 的 `streak_days`、`streak_mult`、`streak_next`（`{days,need,mult}` 或 `null`）是有效值，旧 `streak` 保留原始值。`streak_bonus` 是乘数（1/1.1/1.2/1.3），展示统一 `×M` / `+P%`；旧 Worker 缺新字段时插件/网页按原始 `streak` 回退计算。
- 下一级解锁：主菜单、等级奖励页和网页专注页除紧邻下一级「还差 X 小时升级」外，另显示「下一级解锁」——从当前等级之后找第一个**有奖励/内容**的等级（`reward` 非空、正权限、`items` 非空、`claim`/`fly_claim`/`fly_global`/`limit_add` > 0、`discount` 非空数字或 `limit_double` 为 true；故意不算每级都有的 `coins`）。当前数据里 Lv5、Lv29、Lv37 是空档，所以 Lv4/5→Lv6、Lv28→Lv30、Lv36→Lv38、Lv39→Lv40，Lv40 及以上无；空档等级仍照常升级并给金币。Worker/插件 `next_unlock` 为 `{level,name,hours,reward}` 或满级 `null`；满级显示「已满级，全部等级奖励已解锁」。网页「记录」页显示滚动近 7 天标签汇总和最近 30 条专注明细（空/纯空白标签归「未填」，标签经 `esc` 转义）。
- 累计专注小时数达到门槛就升级。共 41 档（Lv0–Lv40），10 个大境界 × 4 个小境界 + Lv0「初入书途」，最高 985 小时（呼应「985」，用户为 2027 考研自律）。
- 每升一级：送 `等级 × 20` 金币 + `ranks.txt` 奖励说明里能识别的奖励（见下表）；全服广播、标题、音效、烟花。
- 等级权限通过 LuckPerms 分组实现：`default`（Lv0）、`lv01`…`lv40`，每组继承前一组（晋升线 `jianghu`）。前缀 `&色[小境界名] ` 显示在聊天、Tab、头顶。
- 名称：界面上统一叫「专注」「专注等级」；`ranks.txt` 里的境界名使用学习主题（初入书途、略知一二……金榜题名），玩家可见文案统一避免历史旧称；内部代码、旧数据键和 LuckPerms 晋升线名保留 `jianghu` 仅作技术兼容。

### ranks.txt 奖励说明里会被自动识别的写法（`scripts/gen_ranks.py` 的 `parse_reward`）

| 写法 | 效果 |
|---|---|
| `领地 +N` | GriefPrevention 奖励领地格 +N（`adjustbonusclaimblocks`）；插件按 `config.yml` 的 `claim-rewards` 当前等级应得总数对账，老领地不回收，只扣未使用的格子 |
| `领地飞行券×N`、`全图飞行券×N` | 网页账户加券 |
| `商店 N 折` | 商店折扣（取已达到的最高一档） |
| `每日限购 +N`、`每日限购翻倍` | 每天可下单次数（基础 20 次） |
| `新手礼包` | 石剑、石镐、石斧、石锹、面包×16、火把×32 |
| `专属纪念品` | 不死图腾、附魔金苹果×2、烟花火箭×64 |

其他文字（如「/back、+1 家」）只是说明，实际效果靠同一行的**权限**列。

### 等级表（`ranks.txt` → `ranks.json`）

Lv0 基础权限：`essentials.spawn/home/sethome/delhome/renamehome/sethome.multiple/tpa/tpaccept/tpdeny/tpacancel/msg/reply/mail/mail.send/list/help/rules/motd/balance/balancetop/pay/afk/ignore/seen/near/depth/getpos`、`chestsort.use`；并显式禁止 `axgraves.allowgraves`、`GSit.*`、`simplebackpack.use`（这些在插件里默认是给所有人的，所以要先禁掉，到等级再开）。

| Lv | 大境界 · 小境界 | 累计专注（小时） | LuckPerms 组 | 本级新增权限 | 奖励说明（ranks.txt 原文） |
|---|---|---|---|---|---|
| 0 | 初入书途 · 初入书途 | 0 | default | （Lv0 基础权限，见 ranks.txt 第 0 行） | 1 个家、/tpa、/spawn |
| 1 | 略知一二 · 初开书卷 | 3 | lv01 | — | 新手礼包 |
| 2 | 略知一二 · 识文断字 | 6 | lv02 | GSit.Sit, GSit.SitClick, GSit.Lay, GSit.Crawl, GSit.PlayerSit | 坐下 /sit、躺下 /lay |
| 3 | 略知一二 · 粗通文墨 | 10 | lv03 | essentials.sethome.multiple.home2, axgraves.allowgraves | +1 家、死亡墓碑 |
| 4 | 略知一二 · 略知一二 | 15 | lv04 | essentials.back, essentials.back.ondeath, essentials.sethome.multiple.home3 | /back、+1 家 |
| 5 | 初学乍练 · 闻鸡起舞 | 21 | lv05 | — | — |
| 6 | 初学乍练 · 挑灯夜读 | 28 | lv06 | — | 领地飞行券×1 |
| 7 | 初学乍练 · 勤学苦练 | 36 | lv07 | simplebackpack.use | 随身背包 9 格（/bp） |
| 8 | 初学乍练 · 初学乍练 | 45 | lv08 | essentials.workbench | 随身工作台 /wb、领地 +100 |
| 9 | 初窥门径 · 叩门问道 | 55 | lv09 | — | 每日限购 +5 |
| 10 | 初窥门径 · 拾级而上 | 66 | lv10 | magnetic.ability.use | 掉落自动入包 |
| 11 | 初窥门径 · 渐入佳境 | 78 | lv11 | essentials.sethome.multiple.home4 | +1 家 |
| 12 | 初窥门径 · 初窥门径 | 90 | lv12 | timber.capitate | 一斧砍树 |
| 13 | 略有小成 · 学有所得 | 105 | lv13 | — | 领地飞行券×3 |
| 14 | 略有小成 · 小试牛刀 | 120 | lv14 | simplebackpack.size.18 | 背包 18 格 |
| 15 | 略有小成 · 崭露头角 | 135 | lv15 | essentials.nick, essentials.nick.color | 名字变色 /nick |
| 16 | 略有小成 · 略有小成 | 150 | lv16 | veinminer.use, essentials.enderchest | 连锁挖矿、随身末影箱 /ec、商店 9 折、领地 +150 |
| 17 | 登堂入室 · 穿堂过院 | 170 | lv17 | essentials.sethome.multiple.home5 | +1 家 |
| 18 | 登堂入室 · 升堂入室 | 190 | lv18 | jianghu.tpcd.75 | 传送冷却 -25% |
| 19 | 登堂入室 · 渐悟其要 | 210 | lv19 | simplebackpack.size.27 | 背包 27 格 |
| 20 | 登堂入室 · 登堂入室 | 230 | lv20 | jianghu.tpcd.50 | 传送冷却减半 |
| 21 | 炉火纯青 · 百炼成钢 | 255 | lv21 | essentials.anvil | 随身铁砧 /anvil |
| 22 | 炉火纯青 · 千锤百炼 | 280 | lv22 | — | 每日限购 +10 |
| 23 | 炉火纯青 · 火候渐足 | 305 | lv23 | — | 全图飞行券×1 |
| 24 | 炉火纯青 · 炉火纯青 | 330 | lv24 | essentials.keepxp, essentials.feed | 死亡不掉经验、/feed、领地 +200 |
| 25 | 融会贯通 · 触类旁通 | 360 | lv25 | simplebackpack.size.36 | 背包 36 格 |
| 26 | 融会贯通 · 举一反三 | 390 | lv26 | essentials.sethome.multiple.home7 | +2 家 |
| 27 | 融会贯通 · 贯通百家 | 420 | lv27 | jianghu.trail.basic | 粒子尾迹 |
| 28 | 融会贯通 · 融会贯通 | 450 | lv28 | essentials.repair | /repair 修手上装备、商店 8 折 |
| 29 | 登峰造极 · 一览众山 | 485 | lv29 | — | — |
| 30 | 登峰造极 · 凌云直上 | 520 | lv30 | simplebackpack.size.45 | 背包 45 格 |
| 31 | 登峰造极 · 独步当世 | 555 | lv31 | — | 全图飞行券×3 |
| 32 | 登峰造极 · 登峰造极 | 590 | lv32 | simplebackpack.size.54, essentials.keepinv | 背包 54 格、死亡不掉物品、领地 +300 |
| 33 | 返璞归真 · 大巧若拙 | 630 | lv33 | — | 每日限购翻倍 |
| 34 | 返璞归真 · 大道至简 | 670 | lv34 | jianghu.title | 自定义称号 |
| 35 | 返璞归真 · 万法归一 | 710 | lv35 | jianghu.trail.advanced | 高级粒子 |
| 36 | 返璞归真 · 返璞归真 | 750 | lv36 | essentials.heal | /heal、商店 7 折 |
| 37 | 金榜题名 · 蟾宫在望 | 805 | lv37 | — | — |
| 38 | 金榜题名 · 鱼跃龙门 | 865 | lv38 | — | 全图飞行券×5 |
| 39 | 金榜题名 · 金榜有名 | 925 | lv39 | — | 专属纪念品 |
| 40 | 金榜题名 · 金榜题名 | 985 | lv40 | jianghu.fly.claim | 永久领地飞行、金色头衔、领地 +400 |

### 相关代码/配置

- `ranks.txt`（改它）→ Actions 跑 `scripts/gen_ranks.py` → `ranks.json` + `server/plugins/LuckPerms/yaml-storage/`。
- 网页：`web/worker.js` 的 `levelFor`、`checkLevel`、`moveLevel`、`perks`。
- 插件：`JiangHu.handleEvent("levelup")`；`JiangHu.heal()`（删档重装后进服自动补回等级分组）；`JiangHu.syncClaim()`（按 `config.yml` 的 `claim-rewards` 对账领地方块，PDC 标记 `jianghu:claim_synced`，老玩家已圈好的地不回收，只扣未使用的多余格子）；`MenuGui.unlockLevel(perm)`（从 ranks 里找某权限在第几级解锁）；`JiangHu.unlocked()`（未解锁命令提示「Lv.X 解锁，还差 N 小时」；Essentials/GSit 别名先把命令归一成主名，`/eheal`、`/eworkbench` 等别名同样提示）。
- 家数量：`patches.txt` 把 Essentials `sethome-multiple` 改成 `default: 1`、`home2..home5`、`home7`，配合等级权限 `essentials.sethome.multiple.homeN`。
- 背包容量：`patches.txt` 把 SimpleBackpack 默认 9 格，`simplebackpack.size.18/27/36/45/54` 分档。

---

## 2. 金币

| 来源 / 去处 | 数值 | 位置 |
|---|---|---|
| 专注 | 0.4 金币/分钟（25 分钟 = 10）× 连续倍率（3/7/30 天 ×1.1/1.2/1.3）后四舍五入；当天第一个番茄整笔再 ×2（如 25 分钟首个 = 20，同日 45 分钟 = 18）；`streak_bonus` 为倍率 | `worker.js` `COIN_PER_MIN`、`STREAK_TIERS`、`streakMult`、`focusFinish` |
| 升级 | 等级 × 20 | `gen_ranks.py` `parse_reward` |
| 打怪 | 普通怪平均 0.2/只（末影人、女巫等 0.5，凋零骷髅 1，唤魔者/劫掠兽 2），小数按概率；血月 ×2、黑月 ×4、死月 ×10；刷怪笼的怪不给；**每天上限 20** | `Gameplay.MOB_COINS`、`onDeath`、`flushCoins`；`worker.js` `MOB_DAILY_CAP` |
| 原版 Boss | 远古守卫者 10、监守者 20、凋零 30、末影龙 50；不占普通上限，另有每日上限 100（接口返回 `cap: 100`） | 同上，`kind: boss`；`worker.js` `BOSS_DAILY_CAP` |
| 月相印记 | 三枚集齐兑换 3000 金币 + 称号「月相猎人」 | config `moon-mark-coins` |
| 修理 / 吃饱 / 回血 | 修理每 100 点耐久损耗 3 金币（最少 5）；吃饱 5；回血 10；**满级（Lv40）和 OP 免费**；Essentials 的回血冷却已改为 0；同一玩家扣费请求在途（含不确定重试）时连发只处理一次（提示「正在处理，稍等…」），死亡时（血量 ≤0）不收费；扣费成功但玩家已离线/死亡/命令未执行会退回金币并记日志；结果不确定时用同一请求编号 `rid` 退避重试（最多 2 次），仍失败则提示结果未知、不要重复使用并写告警 | config `costs.*`；`JiangHu.paidGate/utilityPrice/chargeResult/refundCharge`、`charging`；`worker.js` `/api/server/charge` |

参考换算（设计基准）：专注 1 小时 = 24 金币 ≈ 两组半原木。打怪只是零花，不能替代专注。

打怪/Boss 金币先记在插件内存队列，每 5 秒批量上报网页（单笔最多 5000，同一玩家一次只发一笔，mob/boss 串行）：网页明确失败（连不上、连接超时、TLS 握手失败/HTTPS 连到明文端口、4xx/5xx）会保留并退避重试（5 秒起、最多 60 秒）；请求已发出后的超时/响应中断/2xx 非 JSON 等不确定失败，用**同一 `rid`、同一已发送金额**退避重试（最多 20 次），网页按 `rid` 去重不会重复加币，成功入账才从队列扣掉（同一批在途期间新击杀继续累加，成功后再换新 `rid`）；超出重试上限才放弃并写 warning 日志。不带 `rid` 的旧插件仍按旧行为（网页兼容）。**Worker 需先于插件上线**（见 docs/06 第 71、96 条）。HTTP 回调经 `runMain` 回主线程，回主线程失败时在 HTTP 线程释放 `inFlight`/`earningNow`，不会卡住后续金币上报。

---

## 3. 商店

- 价格表 `shop.txt`：`分类|物品ID|每份数量|价格|最低等级|显示名`。
  - 标记行 `# ---- 以下由 scripts/gen_shop.py 自动生成 ... ----` 以上是手写区（特权券、常用建材矿物食物、稀有消耗品），以下由 `scripts/gen_shop.py` 按合成配方从原材料价推算（约 1470 件，含 126 本附魔书，ID 写作 `book:<附魔>:<等级>`）。
  - 稀有消耗品：附魔金苹果（`enchanted_golden_apple`，食物农牧，1 个 120 金币）、不死图腾（`totem_of_undying`，装备，1 个 360 金币），均 Lv0 可买，受每日下单次数限制。
  - 不卖：龙蛋、龙头、鞘翅、下界合金、信标、下界之星、潜影盒、三叉戟、重锤等 Boss/稀有战利品和创造专用方块；附魔书不卖诅咒；经验修补定价 150。
  - 特权券：`ticket:fly_claim`（领地飞行 1 小时，30 金币，Lv5 起）、`ticket:fly_global`（全图飞行 1 小时，80 金币，Lv13 起）。
  - 自定义道具：建筑魔杖（`build_wand`，工具功能，1 个 100 金币，Lv0 可买）；它是商店道具，不是月相道具，用法见第 24 节。
- 规则（`worker.js` `buy`）：一次 1–64 份；等级不够提示「需要 Lv.X」；每天下单次数 = 20 + 等级奖励（Lv9 +5、Lv22 +10，Lv33 翻倍）；折扣 Lv16 9 折、Lv28 8 折、Lv36 7 折（单价四舍五入、最低 1）。
- 发货：网页和游戏下单都走 `give` 事件；背包放不下就「先帮你存着」，空出位置后几秒内补发；玩家不在线的等上线再发。发货前先完整校验商品（附魔书 `book:<附魔>:<等级>` 必须 3 段、等级在 1..最大等级内且附魔存在；普通物品必须是存在的物品），配置里坏的物品 ID/附魔属于永久性错误：写警告日志（带事件 id 和物品，管理员核对后补发）、提示玩家「请联系管理员补发」并确认掉事件，不再每 5 秒重试；升级奖励里坏的一件只跳过该件，升级本身不重复执行。读网页配置时也校验商店商品（含 `ticket:fly_claim`/`ticket:fly_global` 的 key/id、附魔书 key/id 和价格字段），有问题的配置保留旧快照并告警具体商品 key/id。
- 界面：
  - 箱子商店（`ShopGui`）：第一排分类（超过 9 类时用最后一排左右两侧的「上一组分类/下一组分类」翻组）、中间四排商品、最后一排翻页和余额；右键商品用原生对话框选份数，也可以左键买 1 份、Shift+左键买 8 份；搜索框由 `ShopDialogs.openSearch` 打开。
  - 网页（`web/app.html`）：登录后底部切换「专注」「游戏」两页。专注页（默认）只有番茄钟、今日专注和等级进度；游戏页顶部标签是商店/排行/记录/等级/攻略/管理。商店有搜索框，有飞行券时顶部显示「用一张」，折扣写在商店底部说明里；网址用 `#game` 记住当前在哪页。
- 图标：`scripts/build_assets.py` 从客户端 jar 渲染，存 `icons` 分支，网页 `/icons/<id>.png` 代理（盾牌等 `minecraft:special` 模型由脚本投影渲染；床、旗帜、头颅、饰纹罐共 38 件仍缺图标，见 docs/06 第 89 条）；游戏内箱子使用原版物品图标。

---

## 4. 飞行券与飞行

| 种类 | 来源 | 效果 |
|---|---|---|
| 领地飞行券 | Lv6 ×1、Lv13 ×3；商店 30 金币 | 1 小时权限 `jianghu.fly.claim`（LuckPerms 临时权限，可叠加时长）；**只在自己的领地里**能飞，离开领地 3 秒后落地并给 20 秒缓降 |
| 全图飞行券 | Lv23 ×1、Lv31 ×3、Lv38 ×5；商店 80 金币；死月道具「飞行券包」给 3 张 | 1 小时 `essentials.fly`，输入 `/fly` 起飞，到期自动落地+缓降 |
| 永久领地飞行 | Lv40 | 永久 `jianghu.fly.claim` |

- 用券：网页、菜单「专注」栏、或 `/jh fly 领地|全图`。
- 飞行速度：Lv0 1 倍，每 10 级 +0.5 倍，满级 3 倍；菜单「飞行速度」按钮在 1 倍和上限之间轮换（PDC `jianghu:fly_speed`）。OP 不受控制（自己用 /speed）。
- 代码：`JiangHu.flyGuard()`（每 0.5 秒检查）、`inOwnClaim()`（反射调 GriefPrevention）、`Gameplay.cycleFly/applyFly`。
- 历史：曾用 ClaimFly 插件，它会拦掉全图飞行，已停用，改为自己实现。

---

## 5. 领地（GriefPrevention）

- 金铲右键两个对角圈地，木棍查看。新玩家初始 100 格，升级奖励大幅缩水并提高门槛：Lv8 +100、Lv16 +150、Lv24 +200、Lv32 +300、Lv40 +400，总上限约 1250 格。插件按当前等级对账，**老玩家已经圈好的领地不回收**，只收回旧规则多发且尚未使用的格子。
- 领地是绝对安全据点：除了防玩家破坏和爆炸，常态化攻城怪也不会拆/炸领地里的方块（见第 21 节）；文化村庄保护范围内同理（见第 19 节）。
- `patches.txt` 把 GriefPrevention 的 `AutomaticNewPlayerClaimsRadius` 改成 `-1`，**关掉了「没有领地的新玩家第一次放箱子就自动圈地」**（否则放箱子会莫名其妙变成领地）。之前已经被自动圈出来的领地，需要本人站进去在菜单「我的领地 → 放弃脚下这块」或 `/abandonclaim` 放弃。
- 菜单「我的领地」页：列出所有自己的领地及子领地（子领地会标出来，含世界、中心、宽×长、面积，改过名的显示名字）和剩余可圈格数；显示脚下领地状态；谁有权限（`trustlist`）、爆炸开关、信任/取消信任玩家（菜单要求站在自己的领地里，只作用于脚下这块；站在外面直接用 `/trust` 命令才会作用于所有领地）、重命名（原生 Dialog 点「重命名领地…」选一块；箱子菜单直接点领地那格；也可以在新名字对话框/旧客户端聊天栏输入，1–16 个字；名字按 GriefPrevention 领地 id 存在 `plugins/MiniWorld/claim-names.yml`，领地是子领地也能单独改）、放弃脚下这块（脚下的领地或子领地连同它下面的子领地，和命令一样先判断是否站在领地/是否自己的）、放弃全部领地（补 `confirm`）、「卡住了」传送出去。
- 菜单「我的家」页：列出 Essentials 所有家（数量上限直接取 Essentials 的 `getHomeLimit`，和游戏里 `/sethome` 一致；有 `essentials.sethome.multiple.unlimited` 时不限），可回家、在下一个空位新建家（home/home2/home3…）、把某个家改到脚下、重命名（走 Essentials `/renamehome`，Lv0 已有 `essentials.renamehome` 权限；名字先去首尾空格再转小写，只能用英文、数字和下划线——中文、连字符、点等其它字符直接拒绝并提示，避免 Essentials 悄悄转成下划线导致误改名或覆盖同名家；不能重名、不能是 `bed` 或纯数字）、删除家（新建/改到脚下/删除都二次确认，重命名输入新名字后保存即可）。
- 爆炸：`patches.txt` 关掉了 `BlockSurfaceCreeperExplosions` 和 `BlockSurfaceOtherExplosions`——**领地外**地表的苦力怕/TNT 爆炸像原版一样破坏方块；领地内仍受领地「爆炸开关」控制。
- 所有会改方块的自定义道具和功能都先发一个模拟的 `BlockBreakEvent`/`BlockPlaceEvent` 给领地插件判断（`MoonItems.canBreak/canPlace`），伤害实体先模拟 `EntityDamageByEntityEvent`（`MoonItems.mayHurt`）。**新功能必须沿用这个做法。**
- 领地内免疫常规玩家破坏和爆炸；攻城怪的逻辑另外显式检查 `MoonItems.inAnyClaim` 和文化村庄保护范围，不拆也不炸。

---

## 6. 月相（血月 / 黑月 / 死月）

只在主世界（`Bukkit.getWorlds().get(0)`）。入夜（时间 13000）时掷一次；连续两晚不会都是特殊月相。

| | 概率（config） | 效果 | 其他 |
|---|---|---|---|
| 平时 | — | 服务器难度困难；所有生物（敌对和友好，除玩家/盔甲架/Boss）血量 ×1.5（`mob-health-hostile`/`mob-health-friendly`）；自然生成的敌对怪攻击 ×1.15 | |
| 血月 | `blood-moon-chance` 0.14（约一周一次） | 怪 血×2、攻×1.5、速×1.2；25% 成群 | 打怪金币 ×2；不能睡觉；红色 BossBar |
| 黑月 | `black-moon-chance` 0.04（约 25 晚一次） | 体型×1.5、血×3、攻×2、速×1.25、击退抗性 0.6；40% 成群 | 金币 ×4；不能睡觉 |
| 死月 | `death-moon-chance` 0.015（约两个月一次） | 体型×2、血×10、攻×3、速×1.3、追踪距离×2、击退抗性 1、抗性 III、防火；30% 成群；**会拆挡路的方块**（不拆带数据的方块如箱子熔炉告示牌、黑曜石、基岩等） | 金币 ×10；天亮时死月怪化烟消失、拆掉的方块复原；不能睡觉 |

- 刷怪笼、刷怪蛋、命令、试炼刷怪笼生成的怪不加成；原版 Boss 不加成。月相开始时已经在外面的怪也一起加强。
- 打怪金币的月相倍率只在主世界生效：下界、末地、暮色世界的普通怪不吃当前月相倍率；带 `jianghu:blood` 标记（月相开始时被加强过）的怪在哪个维度都按标记的倍率算。
- 管理员可在菜单「管理 → 月相」开始/结束任一月相，或 `/jh bloodmoon|blackmoon|deathmoon`（需管理模式）。
- 一人睡觉即可跳过夜晚（游戏规则 `playersSleepingPercentage=1`），月相夜除外。
- 代码：`Gameplay.tick/startMoon/endMoon/empower/deathTick/cleanupDeath/hpBoost`；PDC `jianghu:blood`（字节：1/2/3 = 被哪个月相加强过）、`jianghu:hp_boost`（已乘过血量）。

---

## 7. 月相道具（共 62 个道具定义）

- 掉落：月相之夜，被玩家击杀的（被该月相加强过的或当前月相下的）主世界敌对怪，按击杀者计算概率：血月 `moon-item-chance-blood` 0.02、黑月 0.03、死月 0.05，再乘专注等级掉宝加成（Lv40 ×1.6）。从对应池子随机一件。血月只告诉本人，黑月/死月全服广播。
- 暮色世界的怪：1% 掉一件血月池道具、1% 掉首领信物（见第 10 节）。
- 月相凋零：必掉高一级池子的道具（见第 8 节）。
- 商店不卖。管理员在「管理 → 月相 → 月相道具 / 暮色 → 暮色道具」点一下给自己（这 4 页是给管理员测试用的，按设计只有文字格子：中文名 + 道具 id，没有图标），或 `/jh give <玩家> <道具id> [数量]`。
- 每件道具 = 原版物品 + PDC `jianghu:jh_item = <id>` + 名字/说明 + `custom_model_data` 字符串 `jianghu:<id>`（外观用，见 docs/05、docs/04）。部分道具是 `PAPER` 加 `item_model` 指向一个原版物品（如 `lodestone`），这样不可放置、不会被误用。死月及以上的道具有附魔光效。
- 数值和冷却都在 config（`ore-finder-*`、`grow-powder-radius`、`wind-sword-*`、`quake-*`、`soul-scythe-*` …，见 docs/03 配置表）。月相道具冷却存在玩家 PDC `jianghu:jh_cd_<道具id>`（LONG 到期毫秒时间戳），下线重登和服务器重启都不清零（幽灵外套用 `jianghu:jh_ghost_cd`）；到期时间过了就当作可用。传送冷却另存在内存里，规则见第 17 节。
- 所有道具效果都在 `MoonPowers`；首领奖励的属性和法杖在 `TwilightBoss.decorate/onUse`。

> 注：早期设计稿和提交说明写的是「50 件月相道具」，代码里实际是 **52 件月相之夜道具**（血月 16、黑月 24、死月 12，含三枚印记）+ 3 把死月凋零武器 + 3 个首领信物 + 4 件首领奖励 = 62 个定义；其中 61 件换了外观（死月头颅保持原版）。另外 `DEFS` 里还有池 7 的商店道具（`build_wand` 建筑魔杖，见第 24 节），不参与月相掉落，不计入这 62 个。

| id | 名字 | 来源池 | 原版物品 | 每次掉几个 | 效果（游戏内说明原文） | 外观覆盖的原版物品定义 | 外观来源（`gen_item_looks.py` LOOKS） |
|---|---|---|---|---|---|---|---|
| `thunder_arrow` | 雷击箭 | 血月 | ARROW | 6 | 射中的地方落雷，不用等雷雨 | `arrow` | ("draw", "arrow_thunder") |
| `blast_arrow` | 爆裂箭 | 血月 | ARROW | 6 | 射中处小范围爆炸，只伤怪，不炸方块 | `arrow` | ("draw", "arrow_blast") |
| `frost_arrow` | 寒霜箭 | 血月 | ARROW | 6 | 射中的生物 3 秒动不了 | `arrow` | ("draw", "arrow_frost") |
| `blood_potion` | 血瓶 | 血月 | POTION | 1 | 喝下立刻回满血 | `potion` | ("tf", "fiery_blood") |
| `blood_magnet` | 血月磁石 | 血月 | PAPER → item_model lodestone | 1 | 主世界夜里右键，直接开启血月（用后消失） | `lodestone` | ("tf", "ore_magnet") |
| `homing_arrow` | 追踪箭 | 血月 | ARROW | 6 | 飞行中自动拐向 20 格内最近的怪 | `arrow` | ("draw", "arrow_homing") |
| `hook_arrow` | 钩索箭 | 血月 | ARROW | 6 | 插在方块上把你拉过去，落地不摔伤 | `arrow` | ("draw", "arrow_hook") |
| `tp_arrow` | 传送箭 | 血月 | ARROW | 6 | 落在哪里就把你传到哪里，不伤人 | `arrow` | ("draw", "arrow_tp") |
| `light_arrow` | 光箭 | 血月 | ARROW | 8 | 落地处插一支火把 | `arrow` | ("draw", "arrow_light") |
| `pierce_arrow` | 穿透箭 | 血月 | ARROW | 8 | 一箭穿过 4 个敌人 | `arrow` | ("draw", "arrow_pierce") |
| `ore_finder` | 洞穴探测器 | 血月 | PAPER → item_model recovery_compass | 1 | 右键让周围 16 格的矿石发光 10 秒（只有你看得到） / 冷却 30 秒 | `recovery_compass` | ("tf", "ore_meter") |
| `grow_powder` | 催熟粉 | 血月 | BONE_MEAL | 8 | 右键地面，半径 4 格内的庄稼和树苗直接长成 | `bone_meal` | ("tf", "transformation_powder") |
| `morph_potion` | 变身药水 | 血月 | POTION | 1 | 喝下后 1 分钟变成一只随机动物 / 受伤或出手就变回来 | `potion` | ("tf_flask", (150, 70, 210)) |
| `firework_bow` | 烟花弹弓 | 血月 | BOW | 1 | 射出彩色烟花，不伤人 | `bow` | ("tf_bow", "ice_bow") |
| `horn` | 全服喇叭 | 血月 | PAPER → item_model goat_horn | 1 | 右键输入一句话，全服大字公告（用后消失） | `goat_horn` | ("tf", "crumble_horn") |
| `blood_mark` | 血月印记 | 血月 | PAPER → item_model red_dye | 1 | 集齐血、黑、死三枚印记后右键，换称号「月相猎人」和 3000 金币 | `red_dye` | ("draw", "mark_blood") |
| `thunder_bow` | 引雷弓 | 黑月 | BOW | 1 | 射出的箭命中处落雷 | `bow` | ("tf_bow", "ender_bow") |
| `multi_bow` | 连射弓 | 黑月 | BOW | 1 | 一次射三支箭，只花一支 | `bow` | ("tf_bow", "triple_bow") |
| `vampire_sword` | 吸血剑 | 黑月 | NETHERITE_SWORD | 1 | 造成伤害的 15% 回到自己身上 | `netherite_sword` | ("tf_tint", ["glass_sword_solid", "glass_sword_clear"], 0.98, 3.0, 0.85) |
| `tree_axe` | 连锁斧 | 黑月 | DIAMOND_AXE | 1 | 砍一块原木整棵树倒下（蹲下砍不触发） | `diamond_axe` | ("tf", "steeleaf_axe") |
| `area_pick` | 范围镐 | 黑月 | DIAMOND_PICKAXE | 1 | 一次挖 3×3，蹲下只挖一格 | `diamond_pickaxe` | ("tf", "mazebreaker_pickaxe") |
| `home_compass` | 归家罗盘 | 黑月 | COMPASS | 1 | 右键站着别动 3 秒，回到床边（没床回出生点） / 冷却 10 分钟 | `compass` | ("tf", "moon_dial") |
| `storm_trident` | 风暴三叉戟 | 黑月 | TRIDENT | 1 | 投出命中必落雷；蹲下右键向前冲刺（冷却 3 秒） | `trident` | ("draw", "trident") |
| `boomerang_axe` | 回旋斧 | 黑月 | IRON_AXE | 1 | 右键扔出去，砍中路上的怪再飞回手里 | `iron_axe` | ("tf", "knightmetal_axe") |
| `slow_sword` | 减速剑 | 黑月 | DIAMOND_SWORD | 1 | 打中的生物缓慢、跳不高 3 秒 | `diamond_sword` | ("tf_layers", ["ice_sword_solid", "ice_sword_clear"]) |
| `wind_sword` | 风刃剑 | 黑月 | DIAMOND_SWORD | 1 | 右键向前发一道剑气，8 格内的怪受伤 / 冷却 4 秒 | `diamond_sword` | ("tf", "steeleaf_sword") |
| `thorns_chest` | 反伤胸甲 | 黑月 | DIAMOND_CHESTPLATE | 1 | 被近战打中时 30% 伤害还给对方 | `diamond_chestplate` | ("tf", "knightmetal_chestplate") |
| `feather_boots` | 羽落靴 | 黑月 | DIAMOND_BOOTS | 1 | 穿上后不会摔伤 | `diamond_boots` | ("tf_layers", ["arctic_boots", "arctic_boots_overlay"]) |
| `water_helmet` | 水息头盔 | 黑月 | TURTLE_HELMET | 1 | 在水下能呼吸、看得清 | `turtle_helmet` | ("tf", "yeti_helmet") |
| `jump_legs` | 浮空护腿 | 黑月 | DIAMOND_LEGGINGS | 1 | 空中再按一次空格，二段跳 | `diamond_leggings` | ("tf", "steeleaf_leggings") |
| `smelt_pick` | 熔炉镐 | 黑月 | DIAMOND_PICKAXE | 1 | 挖矿直接掉锭，沙子变玻璃 | `diamond_pickaxe` | ("tf", "fiery_pickaxe") |
| `wide_hoe` | 广域锄头 | 黑月 | DIAMOND_HOE | 1 | 一次耕 5×5，顺手用背包里的种子种上 | `diamond_hoe` | ("tf", "steeleaf_hoe") |
| `carry_glove` | 搬运手套 | 黑月 | LEATHER | 1 | 蹲下右键箱子或木桶，连东西整个收走 / 再右键地面放下 | `leather` | ("draw", "glove") |
| `pet_ball` | 抓宠球 | 黑月 | HEART_OF_THE_SEA | 1 | 右键动物或村民收进球里，再右键地面放出来（和精灵结契成功时消耗 1 个） | `heart_of_the_sea` | ("tf", "ice_bomb") |
| `pocket_bench` | 便携工作台 | 黑月 | PAPER → item_model crafting_table | 1 | 右键工作台，蹲下右键铁砧，拿在副手右键附魔台 | `crafting_table` | ("tf_block", "uncrafting_table_top") |
| `xp_bottle` | 经验瓶 | 黑月 | PAPER → item_model experience_bottle | 1 | 右键存入全部经验，再右键全部取出 | `experience_bottle` | ("tf_flask", (120, 230, 60)) |
| `death_compass` | 返死点罗盘 | 黑月 | RECOVERY_COMPASS | 1 | 右键传送到上次死亡的地方（用后消失） | `recovery_compass` | ("tf", "pocket_watch") |
| `fast_saddle` | 快马鞍 | 黑月 | SADDLE | 1 | 装在马上：跑得快 60%，跳得高 40% | `saddle` | ("draw", "saddle") |
| `rein` | 骑怪缰绳 | 黑月 | PAPER → item_model lead | 1 | 右键大部分生物就能骑上去，蹲下下来 | `lead` | ("tf", "red_thread") |
| `black_mark` | 黑月印记 | 黑月 | PAPER → item_model purple_dye | 1 | 集齐血、黑、死三枚印记后右键，换称号「月相猎人」和 3000 金币 | `purple_dye` | ("draw", "mark_black") |
| `totem_charm` | 不死护符 | 死月 | PAPER → item_model totem_of_undying | 1 | 放在背包里，死亡时不掉东西不掉经验（用掉一个） | `totem_of_undying` | ("tf", "charm_of_keeping_3") |
| `shadow_cloak` | 月影斗篷 | 死月 | ELYTRA | 1 | 穿着时夜里看得清、走得快，怪离远了就不追你 | `elytra` | ("draw", "cloak") |
| `fly_pack` | 飞行券包 | 死月 | PAPER → item_model phantom_membrane | 1 | 右键得到 3 张全图飞行券 | `phantom_membrane` | ("tf", "raven_feather") |
| `unbreak_badge` | 不碎徽章 | 死月 | PAPER → item_model nether_star | 1 | 在铁砧上和工具、武器或盔甲合在一起，让它永不损坏 | `nether_star` | ("tf_layers", ["lich_shield_fill", "lich_shield_frame"]) |
| `death_skull` | 死月头颅 | 死月 | WITHER_SKELETON_SKULL | 1 | 死月之夜的战利品，可以摆放 | `wither_skeleton_skull` | None |
| `execute_sword` | 处决剑 | 死月 | NETHERITE_SWORD | 1 | 血量低于 20% 的怪一剑斩杀（Boss 除外） | `netherite_sword` | ("tf", "ironwood_sword") |
| `quake_mace` | 震地锤 | 死月 | MACE | 1 | 拿着从 3 格以上跳下，砸伤 5 格内的怪并击飞 / 自己不受这次摔伤 | `mace` | ("tf", "block_and_chain") |
| `soul_scythe` | 吸魂镰刀 | 死月 | NETHERITE_HOE | 1 | 每杀一只怪伤害 +0.05，最多 +10 | `netherite_hoe` | ("tf_tint", ["ironwood_hoe"], 0.5, 1.2, 1.1) |
| `thor_hammer` | 雷神锤 | 死月 | PAPER → item_model mace | 1 | 右键对准 40 格内的方块或生物落雷 / 冷却 5 秒 | `mace` | ("tf", "fortification_scepter") |
| `ghost_coat` | 幽灵外套 | 死月 | NETHERITE_CHESTPLATE | 1 | 受到致命伤害时免死，留 4 颗心并隐身加速 / 冷却 10 分钟 | `netherite_chestplate` | ("tf", "phantom_chestplate") |
| `team_beacon` | 队友信标 | 死月 | PAPER → item_model beacon | 1 | 右键请所有在线玩家传送到你身边（对方同意才传） / 冷却 5 分钟 | `beacon` | ("tf", "lamp_of_cinders") |
| `death_mark` | 死月印记 | 死月 | PAPER → item_model black_dye | 1 | 集齐血、黑、死三枚印记后右键，换称号「月相猎人」和 3000 金币 | `black_dye` | ("draw", "mark_death") |
| `eclipse_blade` | 月蚀之刃 | 死月凋零武器 | NETHERITE_SWORD | 1 | 斩杀血量低于 20% 的怪 · 吸血 20% / 右键发剑气（冷却 3 秒） / 死月凋零的遗物 | `netherite_sword` | ("tf_tint", ["knightmetal_sword"], 0.76, 1.6, 0.8) |
| `heaven_bow` | 天罚之弓 | 死月凋零武器 | BOW | 1 | 箭会追踪、命中落雷、穿透 4 个敌人 / 死月凋零的遗物 | `bow` | ("tf_bow", "seeker_bow") |
| `wither_staff` | 凋零之杖 | 死月凋零武器 | BLAZE_ROD | 1 | 右键发射凋零头颅，只伤怪（冷却 1 秒） / 死月凋零的遗物 | `blaze_rod` | ("tf", "lifedrain_scepter") |
| `naga_token` | 娜迦信物 | 暮色信物 | PAPER → item_model turtle_scute | 1 | 在暮色世界里右键，召唤首领「娜迦」 / 召唤后有冷却 | `turtle_scute` | ("tf", "naga_trophy") |
| `lich_token` | 巫妖信物 | 暮色信物 | PAPER → item_model skeleton_skull | 1 | 在暮色世界里右键，召唤首领「巫妖」 / 召唤后有冷却 | `skeleton_skull` | ("tf", "lich_trophy") |
| `hydra_token` | 九头蛇信物 | 暮色信物 | PAPER → item_model fire_charge | 1 | 在暮色世界里右键，召唤首领「九头蛇」 / 召唤后有冷却 | `fire_charge` | ("tf", "hydra_trophy") |
| `naga_scale` | 娜迦鳞甲 | 暮色首领奖励 | DIAMOND_CHESTPLATE | 1 | 护甲 9、韧性 3、击退抗性 +30% / 娜迦的遗物 | `diamond_chestplate` | ("tf", "naga_chestplate") |
| `lich_staff` | 巫妖法杖 | 暮色首领奖励 | STICK → item_model blaze_rod | 1 | 右键发火球，只伤怪、不点火（冷却 2 秒） / 巫妖的遗物 | `blaze_rod` | ("tf", "twilight_scepter") |
| `lich_crown` | 巫妖王冠 | 暮色首领奖励 | GOLDEN_HELMET | 1 | 护甲 4、生命 +2 颗心、不会损坏 / 巫妖的遗物 | `golden_helmet` | ("draw", "crown") |
| `hydra_fang` | 九头蛇之牙 | 暮色首领奖励 | NETHERITE_SWORD | 1 | 攻击 11、火焰附加 II / 九头蛇的遗物 | `netherite_sword` | ("tf", "fiery_sword") |

外观来源写法：`("tf", 名)` 暮色森林原图；`tf_layers` 多层叠成一张；`tf_tint` 换色；`tf_flask` 药瓶染色；`tf_bow` 弓（含拉弓三帧）；`tf_block` 暮色森林方块图；`("draw", 函数)` 本仓库自绘（CC0）；`None` 保持原版。

印记：血、黑、死三枚印记都在背包时，右键任一枚 → 消耗三枚，得 3000 金币和称号「月相猎人」（经网页 `/api/server/grant`）。

快马鞍：只给玩家正骑着的马加临时属性（速度 ×1.6、跳跃 ×1.4），下马、拆掉快马鞍或关服时移除，不会残留在马身上（`MoonPowers.tick10` 用 `saddleHorses` 记录加过属性的马，下马后下一次 10 tick 清理）。

---

## 8. 月相凋零

- 来源：①月相之夜玩家在主世界搭凋零，自动变成当晚月相的凋零；②月相开始后 1–3 分钟随机掷一次自然刷出：血月 `moon-wither-chance-blood` 0.15、黑月 0.35、死月 0.6，在随机一名主世界生存玩家 40–60 格外、不在领地里、不在水上的地表出现，全服广播方位和坐标；③管理员召唤（前方 15 格）。
- 强度（config `moon-wither.<blood|black|death>`）：血 ×3/×6/×20（基础 300 血），攻 ×1.5/×2/×3，体型 1/1.5/4；死月凋零还有抗性 II。名字和 Boss 血条：血月凋零（红）、黑月凋零（紫）、死月凋零（白）。
- **血量倍数是通过「受到的伤害 ÷ 倍数」实现的**，因为原版生命上限是 1024，直接改血会被截断（凋零 300×20 = 6000）。
- 爆炸在领地内不破坏方块。天亮不消失；64 格内 20 分钟（`moon-wither-idle-minutes`）没玩家就消散。
- 掉落（原版下界之星照掉）：血月凋零 2 件黑月池；黑月凋零 2 件死月池；死月凋零 1 件死月凋零武器（月蚀之刃/天罚之弓/凋零之杖）+ 1 件死月池。归属：造成伤害最多的在线玩家，否则最后一击。
- 外观：**没有换模型**（原版凋零没有开放授权的模型可用，要从头画，见 docs/09）。
- 代码：`MoonWither`；PDC `jianghu:moon_wither`（1/2/3）、`jianghu:moon_wither_seen`。

---

## 9. 专注等级属性加成

按网页专注等级给角色加属性（AttributeModifier，键 `jianghu:lv_health/lv_attack/lv_armor/lv_mining/lv_speed`）。创造/旁观模式不加。

| config `level-bonus.*` | 默认 | Lv40 时 |
|---|---|---|
| `health-per-5-levels` | 2（每 5 级 +1 颗心） | +16 生命 = 8 颗心 |
| `attack-percent-per-level` | 1 | +40% 攻击 |
| `armor-per-10-levels` | 1 | +4 护甲 |
| `mining-percent-per-level` | 1 | +40% 挖掘速度 |
| `speed-percent-per-level` | 0.25 | +10% 移速 |
| `drop-per-level` | 0.015 | 月相/暮色掉落 ×1.6 |
| `enabled` | true | 关掉就全部取消 |

代码：`LevelBonus`（进服、重生、换模式时刷新；同步发现网页数据变化或处理网页事件后刷新，管理面板直接改缓存后也立刻刷新）。

---

## 10. 暮色世界（仿「暮色森林」模组，不是模组）

- **世界**：独立世界 `world_twilight`（文件在 `world/dimensions/minecraft/world_twilight`，本地测试服观察所得），开服自动创建/加载。群系只有黑森林（主）、沼泽、蘑菇岛、原始松木针叶林、河流（`Twilight.Biomes`）。永远黄昏（`twilight.dusk-time` 12600）、永远晴天、床睡不着、怪不会被太阳晒。若和主世界共用时钟，就只给玩家显示黄昏（`setPlayerTime`），不改主世界时间。
- **建门**（主世界）：挖 2×2 水源；四周一圈 12 格种花，至少 `portal-min-flowers`（8）朵，其余可以是草/蕨（`portal-allow-grass`）；往水里扔一颗钻石 → 落雷特效 → 10 tick 后 4 格水变成末地传送门方块。建门准备期间重复扔进同一水坑的钻石直接拒绝（只收 1 颗、只建 1 扇门）；收钻石前和 10 tick 后都会重新检查开关、是不是已经有门、领地建造权限和水坑是否还是 2×2 水源，中途变化导致建不成会退回钻石并提示。暮色那头自动找平地生成回程门和一圈花。两头的连接存在 `plugins/MiniWorld/twilight-portals.yml`。门不怕活塞、水流、爆炸、怪物；只有管理员（管理模式 + 创造）能拆。花不够会提示还差几朵；别人领地里要有建造权限。原版末地传送被拦截。
- **进入条件**：全服解锁制——任意在线玩家达到 `twilight.min-level`（Lv20「登堂入室」，230 小时）后，所有人永久可进（记录在 `twilight-state.yml`，全服广播）。未解锁时走进门会被弹开并提示差多少；`/home`、`/tpa` 等方式也进不去。管理模式下不受限。`twilight.enabled: false` 时只有管理员能进（菜单可开关）。
- **怪物**：敌对怪 血×1.5、攻×1.5（`mob-health`、`mob-attack`，在全服 1.5 倍血量之上再乘）；原版掉落和经验 ×1.5（`loot-multiplier`，刷怪笼的不算）；1% 掉血月道具（`moon-item-chance`），1% 掉三种首领信物之一（`token-chance`），都乘等级掉宝加成。月相不影响暮色世界。
- **首领**（`TwilightBoss.TYPES`，用信物在暮色世界里右键，在前方 8 格召唤；同一人冷却 `summon-cooldown` 600 秒；48 格内 `boss-idle-minutes` 20 分钟没人就消失）：

| id | 名字 | 原版实体 | 血 / 攻 / 体型（config `twilight.bosses.*`） | 技能 | 奖励（随机一件） |
|---|---|---|---|---|---|
| naga | 娜迦 | 蠹虫 | 300 / 8 / 5 | 猛扑（落地近身咬+缠住减速）、召唤小蛇 | 娜迦鳞甲（护甲 9、韧性 3、击退抗性 +30%） |
| lich | 巫妖 | 骷髅（拿弓戴金盔） | 400 / 7 / 2.5 | 三连火球、召唤亡灵（亡灵在身边时减伤）、闪现 | 巫妖法杖（右键火球，只伤怪不点火，冷却 2 秒，伤害 7）或巫妖王冠（护甲 4、+2 颗心、不会损坏） |
| hydra | 九头蛇 | 劫掠兽 | 600 / 12 / 1.6 | 前方扇形 9 格喷火、周围 6 格震地击飞 | 九头蛇之牙（攻击 11、火焰附加 II） |

  血量低于一半时技能冷却 ×0.6（狂暴）。血量上限 1024（原版），体型上限 16。另掉 3–5 颗钻石和 300 经验；奖励归输出最多的人；小兵不掉东西。首领 PDC `jianghu:tw_boss = naga|lich|hydra`，`jianghu:hp_boost = 1.0`（不再乘全服血量倍数）。
- **模型**：装了服务器资源包的玩家看到暮色森林风格的 BetterModel 模型（娜迦：大头 + 5 节身体蛇行；巫妖：金冠、紫色斗篷和头后竖起的紫色高领（暮色森林原版 `LichModel` 的 `collar` 部件，侧面看像一根斜着的紫杆，不是多余的东西）、施法/挥手动画、手里没有法杖；九头蛇：3 个头轮流扑咬，头固定不各自追人）；没装包的人看到放大的原版生物。见 docs/04、docs/05。
- **菜单**：玩家菜单「常用 → 暮色世界」是说明页（没有直接传送，靠建门）；管理菜单「暮色」页：开关、管理员直达/回主世界、召唤三个首领、暮色道具。命令 `/jh 暮色`（说明）、`/jh twilight toggle|tp|back|summon <id>`（管理模式）。
- 代码：`Twilight`（世界、门、进出、怪物、掉落）、`TwilightBoss`（首领、技能、奖励）、`TwilightModels`（模型）。

---

## 11. 管理模式

- `admins.txt` 里的人（目前是用户本人）**平时是普通玩家**：不是 OP，特权、暮色门槛全按专注等级。用户原话：「我要自己玩呀，给那么多特权我还玩什么？」
- 开启：菜单「专注」那一排最后一格「管理模式：关」→ 点两次确认（或 `/jh adminmode` 后聊天里点确认）→ 成为 OP，菜单出现「管理」栏，全服广播「XX 开启了管理模式」。
- 关闭（菜单再点一下、退出游戏、服务器重启、或控制台 `deop`）：撤 OP、切回生存、关掉不是等级/券给的飞行（加缓降）、清掉管理期间新增或变强的药水效果、关掉 Essentials 隐身和无敌；全服广播。
- 控制台 `op` 了 admins.txt 里的人 = 当作开了管理模式；`deop` = 关掉。**插件不会自动把 OP 加回来**（用户明确要求 deop 后不能被加回）。开服时撤掉 admins.txt 里所有人的 OP。
- 不在 admins.txt 里、被控制台手动 op 的人：OP 就是管理员（照旧）。LuckPerms 单独给的 `jianghu.admin` 只对不在 admins.txt 里的人有效。
- 网页管理员：admins.txt 里的人**一直**是网页管理员（和游戏里的管理模式无关）；另外当前是 OP 的人也是。插件每轮同步把 `admins.txt` 名单上报给 Worker，改了名单重启服务器后几秒生效，不用重新部署网页；Worker 收到过的同步名单为准（允许清空），只有还没收到过名单时才回退构建 Worker 时打包的名单。
- 管理菜单 8 个标签：常用（生存/创造/旁观/飞行/隐身/回满血/吃饱/白天/晴天/查方块记录 `co i`/网页管理）、玩家（在线和不在线玩家 → 单个玩家页：传送、改数据、踢出、封禁、回滚、禁言等）、世界（白天/夜晚/晴天/下雨/清附近掉落物）、事件（开启/结束世界事件）、月相（三种月相、三种凋零、月相道具）、暮色、系统（保存世界、网页管理）、复活（在线玩家今日复活状态，重置单人/全部都要二次确认，重置全部清空所有已知记录含离线，和 `/jh revive reset all` 一致）。箱子界面同样 8 页。
- 代码：`AdminMode`（`active(p)` = 现在能不能用管理特权；`listed(name)` = 是否在 admins.txt）、`WhitelistFix.admins()` 读 `.deploy/src/admins.txt`。

---

## 12. 正版验证与白名单

- `properties.txt`：`online-mode=true`（必须用正版账号，防止冒名）、`white-list=true`、`enforce-whitelist=true`。用户说「有白名单就可以了」，**不要加登录插件**；白名单仍然启用，挡名单外的人。
- 正版模式下玩家 UUID 是 Mojang 正版 UUID。
- 加人：把游戏 ID 写进 `whitelist.txt`（一行一个），推送、重启；正版模式下 `deploy.sh` 不改 `whitelist.json`，由 `WhitelistFix` 在开服后异步按名字查 Mojang 正版 UUID，写入 `whitelist.json` 并重载白名单（`admins.txt` 里的人同样加进白名单）。查不到（名字写错或连不上 Mojang）时**不写离线 UUID**，日志警告并每分钟自动重试。也可在面板控制台 `whitelist add 名字`：正版模式下原版命令直接按正版 UUID 记录。
- 旧离线模式留下的 `whitelist.json` 条目（离线 UUID）：`WhitelistFix` 启动后按名字查正版 UUID 改掉，控制台加的正版条目原样保留。
- 测试服仍强制 `online-mode=false`（机器人是离线账号，测试副本的 `properties.txt` 由测试框架改成 false）。离线模式下 UUID = `UUID.nameUUIDFromBytes("OfflinePlayer:" + 名字)`（名字区分大小写）；`deploy.sh` 按名字算离线 UUID 合并进 `whitelist.json`，`WhitelistFix` 会把控制台 `whitelist add` 加的人改成离线 UUID，并在命令后 1/3/10 秒及每分钟检查、把 OP 记录换成离线 UUID。
- **正版/离线切换时自动双向同步玩家数据**：每次切换 `online-mode`，`deploy.sh` 在开服前调用插件 jar 里的独立命令行 `UuidSync`（`java -cp plugins/jianghu.jar site.zefx.jianghu.UuidSync ...`），按**切换前生效的 UUID → 切换后生效的 UUID** 同步（离线→正版、正版→离线都支持，可反复切换）。判断切换同时看 `server.properties` 里的旧 `online-mode` 和 `.deploy/uuid-sync.state` 的 `last_mode`：若旧模式读不到（`prev=unknown`）或上次同步中断，会按状态里的 `last_mode` 补完。**状态模型按玩家名前向记录**：`.deploy/uuid-sync.state` 的 `pending_records=` 是权威数据，每个名字单独记录来源侧、是否待重试 / 已决定补救 / 首次补救待映射、`pending_since`、是否已开始写入（started）以及目标侧基线时间戳和目标内容指纹（整文件/本人/共享三段）；旧格式 `pending_source/pending_names/pending_rescue/pending_continue_names/pending_target_stamps/rescue_names/pending_alt_*` 仍会兼容读取，并由新记录派生写回（旧 state 无 `pending_records` 时自动合成为按名字记录；旧版 `pending_continue_names`（无指纹的 started 记录）保留旧版中断续完语义一次，本次续完会记录新指纹，之后按指纹保护；旧 `rescue_names` 合成记录保留 `pending_since`/目标戳并参与目标检查）。完整切换在收集身份/查询 Mojang 等重 I/O **之前**先把 `last_mode` 写成旧侧未完成标记（写状态失败则中止并日志）；有要复制的玩家时先在复制前写检查点状态（`last_mode` 保持当前模式，避免同模式重试被当成完整切换全量覆盖）；每个目标文件原子替换前先把“写完成后的预期指纹”作为 `pending_write=` 写入状态（多条写检查点用 `;` 拼在一行，读取逐条校验，坏一条不影响其他条），写入后再更新该玩家目标侧内容指纹/时间并写状态；`Migrator` 每尝试一个模块（无论成功还是部分失败/异常）后也会更新检查点，因此写单个文件后被强杀时下次重试能认出自己的部分写入并续完。**目标侧基线/内容指纹保护**：指纹覆盖逐玩家文件（世界 `players/data`、`advancements`、`stats`、旧 `playerdata` 布局、Essentials、LuckPerms、GP PlayerData、SimpleBackpack 背包/溢出、AuraSkills）以及共享文件中的相关内容（`revives.yml`/`spirits.yml` 只取该玩家块，`world-events.yml`/`twilight-portals.yml`/`AxGraves/data.json`/`teams.yml`/`ClaimData` 取包含该 UUID 的整份文件内容，并把其他玩家 UUID（36 位带连字符或 32 位无连字符）掩码后再哈希；由于整份共享文件变化可能来自其他玩家/每日保存，指纹单独记录本人段和共享段：本人段变化说明目标侧玩家自己又改过，保留目标并移出名单；只有共享段变化（或旧记录只有整文件指纹、分不清来源）时保留目标并**保留 pending 冲突记录**，日志 `共享文件在待重试后已有变化…保留待重试记录…`，不会因其他玩家改共享文件误删 pending 导致反向切换用旧数据覆盖，也不会直接落回普通全量切换，需人工核对或 `--force-rescue` 处理。同模式 pending 重试（包括已确认继续的名字）、已决定补救重试、完整切换中来自本次源侧的旧 pending/rescue 名单，在复制前都比对当前目标指纹与检查点：本人指纹在自己写入之后又发生变化就保留目标侧并日志说明（完整切换日志 `完整切换保留…`，重试日志 `pending 重试保留…`），不再只看 mtime 或因为名字在继续名单/补救桶里就盲目覆盖。旧 state 没有指纹时按兼容规则处理：`pending_target_stamps=-1`（旧版记录的目标当时不存在）目标仍不存在时继续同步、目标出现则保留；`0`（旧版 shared-only 未知哨兵）在普通重试与完整切换都退回时间兜底；其余按 `pending_since`/基线时间或无基线时源/目标逐玩家可靠时间比较。共享文件-only 玩家也保存本人/共享内容指纹，不再用 0 当基线；DB-only 玩家（只有 GSit SQLite/CoreProtect DuckDB 数据）的指纹不读数据库，数据库变化不触发上述内容指纹保护，仍按时间/基线规则处理。**首次补救与普通 pending 分开按名字记录**：首次补救待映射 pending 保留 `pending_rescue=1` 的首次补救时间比较语义；普通待重试失败玩家不再被 OR 进补救桶；`rescue_names` 只表示已决定补救的名字。反向切换时，来源侧正好是本次目标侧的待重试/补救名字跳过并保留；来源侧是本次源侧的名单（包括 `rescue_names`）也按指纹/基线检查目标侧，较新保留；本次新失败名字按方向保留，不会混进旧方向。同模式启动只处理另一方向可重试名单、保留同侧名单等待下次切换。同步范围：世界玩家数据（`<世界>/players/data|advancements|stats`，兼容旧 `<世界>/playerdata|advancements|stats` 布局，含 `.dat_old` 等前缀临时文件）、Essentials `userdata`、LuckPerms `yaml-storage/users`、GriefPrevention `PlayerData` 和 `ClaimData`、SimpleBackpack 背包和溢出物品文件（`backpacks/<uuid>.yml`、`backpacks/<uuid>.overflow.yml`）及 `teams.yml`、AuraSkills `userdata`（内部 `uuid` 字段一并改，兼容 UTF-8 BOM）、MiniWorld `revives.yml`/`spirits.yml`（`players:` 下的玩家块改名，兼容 BOM 并保留其他玩家块）、`world-events.yml`、`twilight-portals.yml`、AxGraves `data.json`，以及（装了驱动时）GSit SQLite 和 CoreProtect DuckDB。名字大小写变体（如 Alice/alice）在离线侧有数据时按有数据的一侧消歧；同名对应多个正版 UUID 时警告并跳过。
- **首次升级/没有有效 state 时的安全补救**：没有 `.deploy/uuid-sync.state`（或 state 里没有有效 `last_mode`）且当前是正版模式、`prev=online/unknown`（同模式）时，不会无条件用离线旧数据覆盖正版侧。会按玩家比较两侧**逐玩家可靠时间**（世界玩家数据 `.dat`/`advancements`/`stats` 文件 mtime、Essentials `userdata` 文件 mtime 和真实 `timestamps.logout`/`timestamps.login` 毫秒时间戳（兼容旧格式顶层 `lastLogoff`）、LuckPerms 用户文件、GriefPrevention `PlayerData`、SimpleBackpack 背包和 `.overflow.yml`、AuraSkills `userdata` 文件 mtime）；`revives.yml`/`spirits.yml`、`world-events.yml`、`twilight-portals.yml`、AxGraves、`teams.yml`、`ClaimData` 等**全服共享文件只用来判断该侧有没有数据，不把整文件 mtime 算进时间比较**（避免其他玩家/每日保存刷新导致误判）；但共享文件中该玩家的内容会进入后续检查点指纹。时间按玩家聚合：取该玩家所有可靠逐玩家文件/时间戳里最新的一个作为该侧时间，**不是每个模块分别比较**。**只有离线侧有数据且（正版侧没有对应数据或离线侧更新）才同步**；正版侧较新、两边都有数据但无法取得可靠逐玩家时间、或无法判断时保留现状。一旦决定补救某个玩家，会在复制任何文件之前先写入按名字记录（旧字段 `rescue_names` 也会写出）并保存目标侧内容指纹基线；之后中断或某分类失败（如 Essentials 目录只读）重试时，先核对目标指纹：内容仍是上次自己写入的检查点（即使 mtime 变新）就继续补完，若玩家又玩过导致内容变化则保留较新目标并移出名单，避免覆盖新数据；无需同步或无法确定时也会明确日志并移出名单，不永久残留。确实需要强制把离线数据搬到正版时，先确认没有服务器进程在跑，再在服务器根目录手动执行（`JAVA_HOME` 可能没设、PATH 里也不保证有 `java`，优先用面板 JDK 绝对路径；`deploy.sh` 依次找 `/usr/bin/jdk/jdk-25*/bin/java`、`/usr/bin/jdk/jdk-2[1-9]*/bin/java`，最后才用 `java`）：
  ```sh
  JAVA_BIN=$(ls -d /usr/bin/jdk/jdk-25*/bin/java 2>/dev/null | head -n 1)
  [ -n "$JAVA_BIN" ] || JAVA_BIN=$(ls -d /usr/bin/jdk/jdk-2[1-9]*/bin/java 2>/dev/null | head -n 1)
  [ -n "$JAVA_BIN" ] || JAVA_BIN="${JAVA_HOME:+$JAVA_HOME/bin/java}"
  [ -n "$JAVA_BIN" ] || JAVA_BIN=java
  "$JAVA_BIN" -cp plugins/jianghu.jar site.zefx.jianghu.UuidSync --root . --src .deploy/src --prev online --mode online --force-rescue
  ```
  （需要同时迁移 GSit/CoreProtect 时把对应 JDBC 驱动 jar 加进 `-cp`，与 `deploy.sh` 相同；`--force-rescue` 会无视时间比较和 pending 目标侧更新保留，强制用离线侧覆盖正版侧并记录 `rescue_names` 直到补完）。
- **同模式重启 / pending / 备份恢复**：同一模式重启不改数据、不覆盖；缺 Mojang 正版 UUID 的名字记入 pending，下次开服（即使还是同一模式）自动重试。pending、首次补救待映射、已决定补救按名字分开保存和判断：普通 pending 重试先比对目标内容指纹/检查点，目标没变才继续复制并更新检查点；已决定补救名字同样在重试时核对目标内容（中断续完 vs 玩家又玩过边界）；首次补救待映射名字补齐映射后仍按逐玩家可靠时间比较，不会盲覆盖正版。每次开服最多成功在线解析 3 个名字；HTTP 404 表示明确无此正版账号，不占成功额度也不拖累后面的名字，并缓存 24 小时；已解析成功的正版映射缓存到 `.deploy/uuid-sync-mojang-cache`（命中不占成功额度，成功缓存同样 24 小时过期，缓存最多 500 条）；连接/读取超时、5xx 等暂时失败最多容忍 6 次，失败名字缓存 5 分钟避免下次启动又由前几个超时名占满额度，每次总 HTTP 请求上限 12；每次连接 3 秒、请求 4 秒超时，查不到不阻断开服；程序异常会打印醒目警告 `!!!!!!!! 同步过程出错…` 和堆栈，仍不阻断开服，修复后请先备份再同模式启动按检查点续完。完整切换与 `--force-rescue` 同开会打印忽略提示；两者都会把 state 里已有待重试/补救名字补进身份簿，不依赖 usercache/白名单。备份完成复制后才登记已备份，失败可重试；同内容文件不算迁移改动（AuraSkills 同内容也不触发 Essentials 缓存清理）。覆盖目标前先把目标原文件备份到 `.deploy/uuid-sync-backup/<时间>/`（按相对路径，**只备份原本就存在且会被覆盖/修改的文件**；目标侧原本没有、这次同步新建的文件不在备份目录里，如果所有改动都是新建目标则不产生备份目录）。注意**源数据并非所有模块都只读**：世界/单文件等大多保留旧 UUID 源文件，但 GP `ClaimData`、`world-events.yml`、`twilight-portals.yml`、AxGraves `data.json`、`teams.yml` 是原地替换文本（旧 UUID 从活动文件移除，备份里有原文）；MiniWorld `revives.yml`/`spirits.yml` 是把源玩家块改名到目标 UUID（旧键从活动文件移走，备份里有原文）；GSit SQLite/CoreProtect DuckDB 是原地 UPDATE/DELETE 行（先备份数据库；若停服时存在 `-wal`/`-shm`/`-journal`（SQLite 回滚日志）/`.wal` 伴随文件会一并备份，恢复时需和库文件一起拷回；正常停服通常已 checkpoint，不会有残留，切勿在服务器运行中回滚）；Essentials `usermap.bin`/`uuids.bin` 在有迁移时备份后删除，让 Essentials 重建。备份目录里还会保存回滚用状态快照 `uuid-sync.state.bak`（`last_mode` = 当前模式、清空 pending/rescue/pending_since）。恢复方法：**停服 → 把 `.deploy/uuid-sync-backup/<时间>/` 中除 `uuid-sync.state.bak` 外的文件（含数据库伴随文件）按原相对路径拷回服务器根目录 → 手动清理同步时在目标侧新建、原本不存在的文件 → `cp .deploy/uuid-sync-backup/<时间>/uuid-sync.state.bak .deploy/uuid-sync.state` → 重启**；恢复后同模式重启不会再自动同步/覆盖（如需重做切换，先停服再调整 `.deploy/uuid-sync.state` 或手动执行 `--force-rescue`）。
- **切换方法**：合并相关 PR 后要等 Actions 自动编译并更新 `plugins.lock`（新 `plugins/jianghu.jar` 才带 `UuidSync`）再切换；首次切换建议先停服确认 backup 目录情况。之后关服后改 `properties.txt` 里的 `online-mode`（`true` 正版 / `false` 离线），推送并重启一次。`deploy.sh` 会先记下 `server.properties` 里旧的 `online-mode`，再写入新值，并参考 `.deploy/uuid-sync.state` 的 `last_mode` 判断方向；不要直接改 `server.properties`（否则 deploy 读不到旧模式）。网页数据（专注时长、等级、金币）仍按名字自动迁移（`worker.js` `ensurePlayer`）；进服后插件 `heal()` 仍会按网页等级补回 LuckPerms 等级分组和升级送的领地格。

---

## 13. 皮肤

保留 SkinsRestorer：正版模式下直接显示正版皮肤；离线模式（测试服）下按名字拉正版皮肤。它的更新检查在国内会超时，日志警告可忽略。

---

## 14. 菜单与界面

- 打开方式：`/menu`（别名 `/菜单`、`/cd`）、**蹲下按 F（Shift+F）**、原版快捷操作键（默认 G）或 Esc 暂停菜单里的「菜单」对话框（数据包 `zhuanzhu-menu`）、进服 3 秒后聊天里的 [打开菜单]（后面还有可点的 [先看新手指南]，执行 `/menu guide`）。备用直达：`/menu guide`（新手指南）、`/menu revive`（今日复活）。
- 主菜单、子页和敏感操作确认使用 Paper 原生 Dialog（`DialogMenus`）：主菜单有专注/网页、新手指南、今日复活、商店、等级奖励、精灵伙伴、世界事件、我的家、我的领地、在线玩家、传送与回城、飞行与外观、随身工具、消息与设置、暮色世界（以及管理员开关/面板）；子页覆盖今日复活、新手指南、多个家、多块领地、在线玩家（tpa/tpahere/私聊/信任/取消信任）、飞行速度/飞行券/尾迹/称号、随身工具（含收费提示）、技能/看信/写信/网页密码。商品、精灵、等级、世界事件等密集列表和管理员页面继续使用原版箱子界面（`MenuGui`、`ShopGui`）；ViaVersion 后的旧客户端/测试机器人自动回退箱子菜单（同样有今日复活、新手指南、家/领地/玩家/消息设置子页）。输入类（设网页密码、搜索、写信、称号、改家名/领地名字、管理员改数值、选数量）使用原生输入对话框（`ShopDialogs`）；旧客户端/箱子菜单的家和领地改名在聊天栏输入新名字（30 秒内有效，输入「取消」放弃）。
- 今日复活与新手入口：原生 Dialog 主菜单正文和箱子主菜单槽 1 显示只读摘要「今日复活：剩 N 次 · 番茄 M 个」（锁定状态追加「（已用完锁定）」，箱子摘要变红且 lore 写明锁定规则）。「今日复活」页说明基础次数、番茄如何 +1、锁定后自动扣 1 个和每天北京时间 0 点刷新，按钮「打开专注网页」复用现有 `sendWeb`（聊天栏发链接和 [设置网页密码]；箱子菜单同样）。「新手指南」页 6 步（1 打开专注网页/设密码、2 设第一个家、3 看等级奖励、4 圈地并信任朋友、5 暮色门与 Lv.X 解锁、6 世界事件），每步都有直达按钮，复用对应现有页面/动作；箱子界面第 1 步通过聊天链接发专注网页和设置密码入口，其余跳到对应箱子页。管理员面板第 8 个标签「复活」列出在线玩家今日状态，点头像重置单人、点「重置全部今日复活」重置所有已知记录（含离线），都走二次确认。
- 确认：原生 Dialog 确认框或箱子确认页；打字的 `sethome/delhome/abandonclaim/trust/untrust/pay/kill/clear` 等在聊天里给 [确认][取消]（30 秒有效，`/jh ok|no`）；OP 打 ban/kick/op/deop/stop/restart/reload/whitelist/co/lp/difficulty/gamerule 也要确认；`/gamemode /time /weather` 不用确认。命令别名和带命名空间的写法（如 Essentials 的 `ehome/edelhome/remhome/eback/return/call/ewarp/espawn`、`essentials:home`，LuckPerms 的 `lp`）会按 Bukkit 命令表归一成主命令名后再判断，别名不会绕过确认、传送冷却或未解锁提示；确认后仍执行玩家原来输入的别名。
- 屏幕右侧原生记分板（`ScoreboardHud`）：进服自动显示标题「迷你世界」和当前信息——境界/等级、累计专注小时、金币、今日专注分钟、连续天数、今日复活剩余次数和今日番茄数（和每日复活联动）、下一境界还差多少小时（网页开番茄钟时这一行改为「番茄钟 还剩 MM:SS」，本人有专注标签时行尾追加「 · 标签」，不新增/重排行）、当前月相、世界事件（事件名和剩余天数；没有事件显示下次事件倒计时；`world-events.enabled: false` 时显示「已关闭」）。每秒刷新，同步发现网页数据变化（或处理了新事件）时立即刷新；`config.yml` 的 `hud.enabled: false` 可关掉。用 Paper 原生侧边栏记分板，不依赖 TAB 或 PlaceholderAPI；末尾额外显示口渴、理智两行（有资源包用独立字体图标，没装/拒绝资源包回退纯文字，见第 26 节），网页数据还没同步时也显示。
- 菜单里的专注信息：原生 Dialog 和箱子主菜单显示本人专注行（带标签，如「专注中 · 标签 · 还剩 N 分钟」）和「在线 N 人 · 专注中 M 人」（含自己）；在线玩家页好友只显示「专注中 · 剩 N 分钟」，不显示好友标签。
- 奖励说明与下一级解锁预告：原生 Dialog 主菜单正文、箱子主菜单玩家头 lore 显示「连续加成：金币 ×M（再连续 N 天到 ×M2 / 已达最高档）」和「下一级解锁：Lv.X 名称 · 奖励（还差 H 小时）」（满级「下一级解锁：已满级，全部等级奖励已解锁」），并保留紧邻下一级的「还差 X 小时升级」。箱子「等级奖励」页等级物品名称保持 `Lv.X 名称`（不改成「下一级解锁」），仅在当前下一级解锁那条的 lore 追加「下一级解锁」；空槽 40 放「连续专注 X 天」（lore：当前金币加成 ×M、再连续 N 天到 ×M2/已达最高档），槽 41 放「下一级解锁」（lore：Lv.X 名称 · 奖励、还差 H 小时/已达标；满级「已满级，全部等级奖励已解锁」）。网页专注页底部、等级页和等级表同步显示当前连续倍率/下一档、下一级解锁行和行内「下一级解锁」标记。
- 网页「记录」页：近 30 天柱状图、近 7 天标签汇总（次数 · 分钟 · 金币）、最近专注明细（北京时间 `YYYY-MM-DD HH:mm`、标签、分钟、金币）、金币流水；标签一律 `esc` 转义，空/纯空白标签显示「未填」；旧 Worker 缺 `focus`/`tags` 时显示各区块空态不报错。

---

## 15. 传送

- **所有玩家传送共用同一个冷却**（config `teleport-cooldown`，默认 10 秒）：`/home`（含 `/home 名字`）、`/spawn`、`/back`、`/tpa`、`/tpahere`、`/tpaccept`、`/warp`、`/trapped`、菜单里的回家/回城/卡住/接受传送等按钮，以及月相道具里的传送（传送箭 `tp_arrow`、返死点罗盘 `death_compass`、归家罗盘 `home_compass`、队友信标 `team_beacon` 发请求前）都用同一个冷却。完整命令列表在 `teleport-commands`（命令主名；`/ehome`、`/espawn`、`/call`、`/ewarp`、`/eback`、`/essentials:home` 等别名和命名空间写法由插件归一，不能绕过）。`/tpaccept` 按实际被传送的人算：`/tpa` 是请求发送者、`/tpahere` 是接受者。月相道具各自的专属冷却仍然保留。
- **冷却从成功传送后才开始计时**：没家、没权限、目标不存在、传送被取消（如暮色世界未解锁）等失败不消耗冷却；冷却中提示「传送冷却中，还要 X 秒（等级越高冷却越短）」。Lv18 ×0.75、Lv20 ×0.5；OP 或开启管理模式的 `admins.txt` 管理员无冷却（管理 `/tp` 等照常可用）。走传送门/下界门、重生点复活、控制台传送不算玩家传送，不受影响并照常重置 `/back` 位置。
- 传送冷却按玩家 UUID 记在内存：切换世界保留；下线重登不清零；服务器重启清零；过期记录由定时任务清理（月相道具自己的冷却存玩家 PDC，重启不丢，见第 6 节）。Essentials 自带的 `teleport-cooldown`、`teleport-delay` 保持 0，避免双重冷却/延迟（`patches.txt` 的管理见 docs/06 #88）。
- 收到传送请求时：对方屏幕弹标题 + 提示音 + 聊天里可点 [接受][拒绝]，开着菜单时菜单里也提示（`JiangHu.hookTpa/notifyTpa`，反射挂 Essentials 的 `TPARequestEvent`）。
- 发送失败时会关菜单让玩家看到 Essentials 的原因。

## 16. 重生

EssentialsSpawn 在 `respawn-at-home=false` 时会把所有人的重生点改到世界出生点。插件在 `PlayerRespawnEvent` LOWEST 记下床/重生锚位置，HIGHEST 再改回去（`Gameplay.onRespawnEarly/onRespawnLate`）。

- 口渴/理智值在死亡重生时回满（口渴、理智恢复上限，连续清醒时间清零）。生存/冒险模式死亡时额外记下饥饿 `foodLevel`/`saturation`/`exhaustion`，`PlayerRespawnEvent` 后下一 tick 原样恢复（原版重生流程会先把饥饿重置为满）；创造/旁观不记录也不改饥饿。玩家在死亡界面退出后重新进服再重生仍生效（快照按 UUID 留在内存，下线不清，超过 24 小时的条目由定时任务清理）；`ReviveManager` 今日复活为 0 时直接踢出，没有重生也就不恢复；跑酷世界死亡时饥饿本就是 20，照常恢复。`Vitals` 实现。

## 17. 其他小玩法

- 右键成熟作物（小麦、胡萝卜、马铃薯、甜菜、下界疣）：收割并自动补种（蹲下时不触发，手拿骨粉不触发，先过领地检查）。`Gameplay.onHarvest`。
- 粒子尾迹：Lv27 基础（开心村民粒子）、Lv35 高级（樱花+附魔）；`/jh trail` 或菜单开关（PDC `jianghu:trail`）。
- 称号：Lv34 解锁，最多 8 个字，只留文字/数字/空格/_-·（防注入），显示在名字后（LuckPerms 后缀优先级 50）。
- 第三方玩法插件（见 `plugins.txt`）：VeinMiner 连锁挖矿（Lv16，`veinminer.use`）、Timber 一斧砍树（Lv12，`timber.capitate`）、AxGraves 墓碑（Lv3）、GSit 坐/躺/爬（Lv2）、magnetic 自动入包（Lv10，玩家死亡掉落不吸，留给墓碑）、SimpleBackpack 随身背包（Lv7 起）、AuraSkills 技能等级（中文）、ChestSort 整理箱子、FarmProtect 耕地不被踩、mob-heads 怪物掉头、call-your-horse 吹羊角叫马、no-enderman-grief 末影人不搬方块、armor-stand-arms 盔甲架带手臂、clickvillagers 抱走村民、skippy-pearls 末影珍珠水面弹跳、lmd 捡了东西的怪也会消失、better-boat-movement 船爬台阶、CoreProtect 方块记录回滚、TAB/PlaceholderAPI/EssentialsXChat 显示前缀。

## 18. 精灵（6 种，专注解锁三阶技能）

- 定位：单人陪伴 + 轻度辅助 + 图鉴收集，不做抽卡、繁殖、随机词条，也不替代专注等级和装备。玩家可见统一叫「精灵」，代码/文档新增功能也统一用精灵；数据键放在 `miniworld:` 命名空间（旧 `jianghu:` 只留给旧道具/存档兼容）。
- 获取：用现有月相道具「抓宠球」右键收服猫、狼、鹦鹉、美西螈、狐狸、兔子之一，再拿球打开菜单「精灵」或 `/spirit` 点「结契」；结契成功后消耗 1 个抓宠球（堆叠减 1，最后一个清空手持槽；结契失败不消耗），一个抓宠球只能结契一只精灵。抓普通动物（含收进球里再放出来）仍可反复使用同一个抓宠球，不消耗。第一次打开精灵界面且没有精灵/抓宠球时赠送一个空抓宠球（config `spirit.starter-ball`）。每种精灵只能结契一次，共 6 只。
- 同时只召唤 1 只，自动跟随/远距离传送/跨世界跟随；精灵不会受伤、不会掉东西、不会被别人用抓宠球收走；退出游戏/server 关闭时自动收回，再上线自动召唤当前精灵。数据存 `plugins/MiniWorld/spirits.yml`（旧目录迁移后），保存先写同目录 `spirits.yml.tmp` 再原子替换；文件缺失当空数据，文件损坏时保留原文件并备份为 `spirits.yml.bad`、打严重告警，之后不再自动覆盖，需管理员修复原文件。`spirit.enabled: false` 时不召唤精灵，并会清掉已经召唤出来的伙伴和被动。
- 技能界面：`/spirit`（别名 `/精灵`）打开；主菜单的「精灵伙伴」按钮（按钮动作 `spirit:bind`、`spirit:summon:<id>`、`spirit:skill`、`spirit:recall`），没资源包时箱子菜单主菜单第 42 格「精灵」也有同样入口。命令备用：`/spirit bind`、`/spirit summon <id>`、`/spirit skill`、`/spirit recall`、`/spirit help`。
- 专注解锁：所有精灵共享累计专注时长的技能阶位——初始 1 阶；累计 10 小时（Lv.3）2 阶；累计 55 小时（Lv.9）3 阶。阶位提升时聊天提示并播放音效；只改技能范围/时长/冷却或护盾等级，不需要为每只精灵单独刷经验。

| 精灵 | id | 基础属性偏向 | 天生被动（召唤即生效） | 主动技能（随专注解锁 1→3 阶） |
|---|---|---|---|---|
| 猫 | `cat` | 速度 快 · 感知 中 | 玩家移动速度 +5%（`miniworld:spirit_speed` 属性修饰器） | 轻步：速度 II + 缓落 8/12/16 秒，冷却 60/50/40 秒 |
| 狼 | `wolf` | 速度 中 · 助战 高 | 对玩家攻击的生物追加 10% 伤害（不抢掉落） | 低吼：8/10/12 格内敌对怪物缓慢 II 5/7/9 秒，冷却 45/40/35 秒 |
| 鹦鹉 | `parrot` | 速度 快 · 感知 高 | 12 格内有敌对怪物时动作栏提醒（最多每 4 秒一次） | 盘旋：标记 12/16/20 格内敌对怪物发光 8/12/16 秒，冷却 60/50/40 秒 |
| 美西螈 | `axolotl` | 速度 慢 · 水域 强 | 在水下/水中不会溺水（补满空气值） | 泡泡护盾：吸收护盾（I/II/III）+ 水下呼吸 10/14/18 秒，冷却 60/50/40 秒 |
| 狐狸 | `fox` | 速度 快 · 感知 高 | 玩家受到的摔落伤害 -25% | 狐火：点燃 8/10/12 格内敌对怪物 4/6/8 秒并令其发光，冷却 45/40/35 秒 |
| 兔子 | `rabbit` | 速度 快 · 弹跳 高 | 玩家持续获得跳跃提升 I | 连跳：跳跃提升 II/III/IV + 速度 I 8/12/16 秒，冷却 60/50/40 秒 |

- 数值在 config `spirit.*`（`enabled`、`tier2-hours` 10、`tier3-hours` 55、`starter-ball` true、`cat-speed-percent` 5、`wolf-assist-percent` 10、`fox-fall-reduce-percent` 25、`parrot-warn-radius` 12）。
- 代码：`SpiritManager`（Species 枚举、抓宠球检查、YAML 存档、实体跟随/事件/技能/命令）；`MenuGui.openSpirits`；抓宠球监听 `MoonPowers.onUseEntity` 只在主手是抓宠球时阻止收走精灵实体并提示，空手或拿其它物品右键精灵是原版交互（如空手右键精灵狼坐下/站起）。测试剧本 `15-spirits`。

---

## 19. 世界事件（战争 / 饥荒 / 瘟疫 / 死亡）

主世界会周期出现四种全服事件，同一时间只会有一种。**这里的天是游戏内天数（20 分钟 = 1 天）**，按时间正常流逝累计，不受 `/time set` 把时间调回去影响。

### 周期规则

- 每次事件持续 **10–30 天**（随机，`world-events.min-days` / `max-days` 可调）。
- 事件结束后的**正常无事件日**持续 5–50 天（随机，`normal-min-days` / `normal-max-days` 可调）；`normal-max-days` 写超过 50 也按 **50 天** 封顶（无事件日单次最多持续 50 天）。
- 红月、黑月、死月**不会重置无事件日计时**（`Gameplay` 的月相逻辑不碰 `WorldEvents` 的计时）。
- 事件和下一次事件的倒计时存 `plugins/MiniWorld/world-events.yml`（`day`、`active`、`start-day`、`end-day`、`next-event-day`、`last-event`、`dead`），重启不丢；`world-events.enabled: false` 可整体关闭。
- 事件开始时全服标题 + 聊天说明 + 音效 + Boss 血条（显示事件名、还剩几天和简述）；事件结束时全服提示，并播报下次大约几天后。进服时也会提示当前事件或下一场倒计时。
- **天气固定**：事件期间主世界天气锁定并每秒检查（天气命令或自然变化都会被拉回来）：战争、饥荒固定**晴天**；瘟疫固定**阴雨**（下雨不打雷）；死亡固定**雷暴**。事件结束恢复自然天气。可在 `world-events.weather.<war|famine|plague|death>` 改成 `clear` / `rain` / `thunder`。

### 四个事件

| 事件 | 效果（默认数值见 config `world-events.*`） |
|---|---|
| **战争** `war` | 主世界所有生物（含猪、牛、羊、村民等被动生物）被玩家攻击后会记仇反击：被动生物额外获得速度 II，会转身追着攻击者跑（最多追 20 格、记仇 30 秒），但**只有贴近到原版近战距离（约 3 格内，按碰撞箱算，空手）才出手**：转向玩家、挥手/前扑/叫一声，同时造成 3 点伤害，两次出手至少间隔 1.5 秒；远处不会隔空掉血。`anger-radius` 只是追击/放弃距离，不是伤害距离。记仇到期、目标玩家下线或战争结束/直接切换到别的世界事件时，移除追击、清空目标、去掉速度 II 并恢复动物原本的 AI。敌对怪照旧只锁定攻击者，不改原版 AI（记仇到期或事件结束也不清它的目标、不停寻路）。任何非玩家生物死亡时，对击杀者造成 **4 点绝对伤害**（无视护甲、抗性和保护附魔；不死图腾、幽灵外套等保命效果照常生效，被幽灵外套挡下则不扣）。主世界自然刷新的敌对怪有 35% 概率变成苦力怕。精灵伙伴不参与。 |
| **饥荒** `famine` | 主世界玩家饱食度消耗（疲劳值 `EntityExhaustionEvent`）**×2**。主世界玩家每次实际掉血，获得 **30 秒饥饿 II**（amplifier 1）。 |
| **瘟疫** `plague` | 主世界自然刷新的敌对怪有 25% 概率变成女巫。每 90 秒对每个主世界玩家判定一次，40% 概率在 6–16 格内刷出 2–4 只**不怕阳光的僵尸村民**（`ZombieVillager#setShouldBurnInDay(false)`、持久化、带 `miniworld:plague_zombie` 标记、锁定该玩家；玩家 32 格内最多 12 只）；事件结束时清掉所有带标记的僵尸村民。 |
| **死亡** `death` | **全服生效（不限主世界）**：每个玩家只有一条命。不死图腾等保命道具正常生效；真正死亡后立刻踢出服务器，并记录阵亡名单，事件结束前登录会被挡在门外（提示还剩几天）。事件结束后清空名单，阵亡玩家可以重新进服。 |

### 管理入口

- 菜单：所有玩家的主菜单「世界事件」按钮（原生 Dialog 主菜单；箱子菜单主菜单第 40 格）会打开「世界事件」页，能看到当前事件、下一场倒计时和四个事件的规则。管理模式下，管理员页新增「事件」标签（第 4 个标签），可开启四种事件（随机 10–30 天，点两次确认）或立刻结束当前事件。
- 命令（管理员需开管理模式；控制台直接可用）：`/jh event` 查看状态；`/jh event war|famine|plague|death [天数]` 开启（不填天数随机 10–30 天，可填 1–365 天，方便测试）；`/jh event end` 立刻结束当前事件并重新排下一场倒计时（防止死亡事件把管理员锁在外面）。
- 代码：`WorldEvents`；测试剧本 `17-world-events`。

## 20. 每日复活与番茄时长奖励

- **每天基础 5 次复活**（`revive.daily-lives` 可调，默认 5）。真正死亡（触发 `PlayerDeathEvent`，不死图腾、幽灵外套等保命效果挡下的不算）消耗 1 次，聊天提示还剩几次；用完后再死会被**立刻踢出**并标记「已用完锁定」，没有番茄就进不了服（登录被拒，提示凌晨 0 点刷新或去网页专注）。
- **番茄按单次计时档位给**（网页番茄钟 25 / 45 / 60 / 90 分钟 = **1 / 2 / 3 / 4 个番茄**，其它时长按 ≥90→4、≥60→3、≥45→2、否则 1 算）。每得 1 个番茄，当天多 1 次复活；番茄数就是网页 `daily.sessions`（今日番茄数，旧数据照常算）。
- **被踢后专注换番茄再进服**：被锁定时完成番茄，登录时会自动扣 1 个番茄换 1 次复活并进服（提示「已自动用掉 1 个番茄换 1 次复活，今日还剩 N 次复活」）；还有剩余番茄时继续扣，扣完又说「已用完」。登录核对靠 `AsyncPlayerPreLoginEvent` 立刻请求 `/api/server/revive`，所以刚在网页拿到番茄马上重登也能进。
- **番茄完成提示**：`focusFinish` 响应保留 `firstToday`/`streak`/`coins` 等旧字段并增加 `first_today`、`streak_bonus`（乘数 1/1.1/1.2/1.3），`focus` 事件同时带新旧字段和 `minutes/coins/tomatoes/today_tomatoes/day/name`。插件提示基础文案「完成一个 X 分钟的番茄，获得 T 个番茄、C 金币」，有奖励时在末尾括号按顺序追加「今日首个双倍」「连续 N 天金币 +P%」「今日复活还剩 L 次」，复活备注永远放最后；收到缺少新字段的旧事件时输出逐字相同的旧文案（仅复活备注）；`streak_bonus` 若为 0<x<1 的分数按 1+x 兼容。网页完成 toast/Notification 同步说明首个双倍与连续加成；同日后续番茄不再误报双倍。
- **每天北京时间 0 点刷新**：用过的次数清零、没用的番茄作废，重新从基础 5 次开始（在线玩家整点收到提示；离线的在下次访问状态/登录时按当天日期重置）。
- **和世界事件「死亡」的关系**：死亡事件期间死亡不扣复活次数、也不踢出锁定，仍由死亡事件自己的一条命规则管；死亡事件锁住的人登录时不会被每日复活放行（也不会扣番茄）。先过死亡事件，再轮到每日复活。（菜单里的今日复活页和指南页不写这条例外。）
- **菜单入口**：主菜单显示只读摘要「今日复活：剩 N 次 · 番茄 M 个」，点「今日复活」看规则和「打开专注网页」；备用 `/menu revive`、`/menu guide`。管理面板第 8 个标签「复活」列出在线玩家今日剩余/番茄/已用/是否锁定，点玩家重置单人（确认框「重置 X 的今日复活状态？」），点「重置全部今日复活」清空所有已知记录含离线（确认框写明「包括离线记录」）；两项确认后才执行，执行路径复用 `/jh revive reset`（锁内只改内存和主线程写盘，消息由调用方发）。菜单摘要用只读快照（无记录或跨日按重置后数值返回，不建记录、不落盘）；跨日真正清零仍由定时/登录/同步负责。
- **管理命令**（管理员需开管理模式；控制台直接可用）：`/jh revive` 或 `/jh revive status [玩家]` 看今日剩余/基础/番茄/已用/是否锁定；`/jh revive reset <玩家|all>` 重置今日复活状态；`/jh revive day <yyyy-MM-dd|auto>` 模拟北京时间日期（测试跨天用，重启恢复真实日期）。玩家 `/jh info` 和 `/jh help` 也能看到复活状态/说明；`/jh help` 提示 `/menu guide` 和 `/menu revive`。
- 状态存 `plugins/MiniWorld/revives.yml`（每名玩家：`day`、`used`、`tomatoes`、`locked`），写盘用临时文件原子替换；一次同步里多个玩家的番茄变化合并成一次写盘；非主线程触发的跨日重置/番茄变更经 `plugin.runMain` 回主线程写盘，玩家表的读写与 `findUuid` 统一加锁。测试剧本 `19-revive`。代码 `ReviveManager`。


## 21. 常态化攻城怪物与村民民兵

### 带工具的主世界怪

- 主世界自然刷新的敌对怪里，本身能捡装备、带手槽的类型（僵尸、尸壳、溺尸、僵尸村民、骷髅、流浪者、沼骸、掠夺者、卫道士、幻术师、猪灵等，后续版本新加的只要原版能捡装备也自动接入）会启用捡装备，并标记为工具怪。
- 玩家在线时被它看到（约 20 格内、有视线）或打了它，它会记住玩家最后出现的位置；玩家躲到方块后面后，它仍会朝最后目击位置寻路，并用手里的工具拆挡路的方块（斧头偏快拆木门/木板/栅栏，镐拆石/砖/金属，锹拆土/沙，锄/剑拆植物类）。
- 拆够 `siege.break-limit`（默认 12 块）仍没重新看到玩家、或 `memory-seconds`（默认 20 秒）没再看到玩家、离开超过 32 格、玩家下线/死亡/换维度/传送远，都会清空仇恨。工具每拆一块消耗 `tool-damage`（默认 1）耐久。
- **不记录方块是谁放的，也不区分玩家建筑和自然地形**（避免全量方块追踪的性能消耗）。领地和文化村庄保护区内的方块是例外：不拆，并放弃这次仇恨。
- 只有手里拿着工具才会拆方块；空手工具怪只会正常追人。

### 攻城苦力怕

- 主世界自然刷新的普通苦力怕有 `siege.creeper-chance`（默认 22%）概率变成攻城苦力怕：体型约 1.7 倍（1.5–2 倍可调）、爆炸半径 5、头顶显示名字；普通苦力怕保持原版行为。
- 必须先直接看到在线玩家并取得仇恨，才会朝玩家/最后目击位置靠近，贴到玩家、最后目击点或挡路方块附近才开始点燃引信；玩家躲墙后仍会按记忆贴墙引爆拆墙。
- **没有玩家仇恨绝不会自爆**：原版自燃会被熄灭，`ExplosionPrimeEvent` 也兜底检查；玩家切创造/旁观、下线、死亡、走远、记忆过期或进入领地都会取消引信；服务器重启后未取得仇恨的攻城苦力怕也不会炸。领地内既不蓄力也不炸方块。

### 村民民兵与「民兵徽章」

- 新增合成道具 **民兵徽章**：1 绿宝石 + 2 铁锭 + 1 纸（工作台摆成上面一张纸、中间一行「铁锭 绿宝石 铁锭」）。右键成年村民把它变成民兵，消耗 1 个徽章；不设每个据点/每个玩家的人数硬上限，只受徽章成本和村民数量限制。
- 民兵本体仍是原版**村民**实体，负责 AI、战斗、拾取和掉落（不是僵尸或玩家），不再繁殖、不能被交易；会以附近钟为据点（没有钟找床，再没有用转化位置），空闲时按不同方位散开巡逻，不挤在一起。客户端看不到村民本体：除了 `setInvisible(true)`，还取消客户端对它的实体跟踪（`PlayerTrackEntityEvent`）并对已经看到它的玩家 `hideEntity`（只隐身时村民叠臂层仍会画出主手武器和铭牌），村民自己的名字也不显示。每只民兵配一个跟随的玩家外观 **Mannequin**（实体 PDC `miniworld:militia_visual` 存民兵 UUID）显示铭牌、六格装备和武器，原版所有材质、附魔和盔甲纹饰都按原版显示，不需要资源包；位置/朝向每 tick 同步（移动超过 0.01 格或转向超过 0.5° 才传送），铭牌和六格装备每 4 tick 比对一次、只在变化时发包；本体隐身每 20 tick 重新下发一次；攻击时同步挥手、村民受击时播放 Mannequin 受伤动画；Mannequin 默认描述文字/分隔线用 NMS `setHideDescription(true)` 隐藏。Mannequin 可见、不可碰撞、无重力、静音、静止、不持久化（区块重载/重启后按民兵重建），**不设无敌**（无敌实体在生存模式下不触发伤害事件）：所有伤害事件都取消，玩家近战/弹射物的单点伤害转给后面的隐形村民，爆炸/火焰等范围与环境伤害不转交（同位置村民已直接受到，避免双倍）；不参与交互、索敌、世界事件和掉落，不属于民兵本体。
- 只捡玩家主动丢出的武器和盔甲（普通掉落物不捡）：剑/斧/三叉戟/重锤 → 战士，弓/弩 → 弓箭手；盔甲会自动比较并换上更好的，换下来的旧装备掉在地上。不装备武器时也会空手近战。
- 索敌半径 18 格，优先攻击工具怪和攻城苦力怕；同一只怪最多由 `max-attackers-per-target`（默认 3）个民兵同时围攻，其余继续守外围。发现敌人时给附近玩家发动作栏提示，据点有钟会敲钟。
- 民兵可以正常死亡并掉落装备（装备掉落概率 100%），方便玩家收拾；死亡时跟随的 Mannequin 直接移除、不会多掉一份装备；平时不应被玩家右键交易或打开村民界面。

### 民兵号令：站岗、两点巡逻、集结跟随与号令号角

> 默认所有民兵都是「常态守卫（`GUARD`）」，和原来的行为、索敌范围、`民兵 · 战士 / 弓箭手` 铭牌完全一致；只有你下了命令才会切换模式。模式与驻守点/巡逻点写在民兵村民实体的 PDC 里（`miniworld:militia_order_mode`、`militia_prev_mode`、`militia_post`、`militia_patrol_b`），区块卸载重载和服务器重启后仍保留。

- **怎么下令**（只能指挥**你自己的民兵**；管理员开管理模式后也能指挥）：
  - **空手、拿号角或普通武器右键你的民兵**（点到的是它的人偶外观，服务端自动对应回民兵本体）：弹出这只民兵的「民兵指令」页（新版客户端走原生 Dialog，旧客户端自动走箱子界面），按钮有：驻守在他当前位置、驻守到我脚下、巡逻（从他这到你脚下，两点需相距至少 4 格）、跟随我（集结护卫）、结束集结 / 归位、恢复常态守卫、把据点设在我脚下。
  - **快捷驻守**：潜行（Shift）+ 空手右键你的民兵 → 立刻驻守到你当前脚下位置（不弹界面）；在同一个驻守点再潜行右键一次 → 取消驻守回到常态守卫。拿着「民兵徽章」等自写道具点民兵仍走原来的提示，不弹窗。
  - **号令号角 / 菜单批量下令**：`/menu militia` 或主菜单「民兵号令」打开总览页（原生 Dialog 与箱子页都有）：全体远程集结（当前世界所有已加载的你的民兵，不限距离）、吹响归位号（所有集结中的民兵回各自原岗位）、购买号令号角、以及附近最多 6～9 名民兵的单兵列表。
  - **命令**：`/jh militia buy`（买号角）、`/jh militia give <玩家> [数量]`（需管理模式发号角）；指挥自己 12 格内最近的民兵 `/jh militia order <guard|stand|stand_here|patrol|follow|unrally>`（玩家快捷模式按 `args[2]` 判断，不认识的模式会明确提示可用模式；`follow` 只能由主人在线且同世界时下令，管理员/非本人/跨世界会直接中文拒绝，不会先显示「已集结」再立刻归位）；管理员/控制台按选择器精确指挥 `/jh militia order <选择器或UUID> stand [x y z]`（不给坐标用民兵当前位置）、`order <选择器> patrol x1 y1 z1 x2 y2 z2`、`order <选择器> guard|follow|unrally`。
- **四种模式区别**：
  - **常态守卫（`GUARD`）**：围绕原据点 `home` 按黄金角方位分散巡逻，按原 `defend-radius` 索敌迎击，铭牌为 `民兵 · 战士/弓箭手`。
  - **驻守（`STAND`）**：铭牌带 `· 驻守`。有自己的驻守点 `post`（脚下命令时为你的当前位置中心，菜单「在他当前位置」时为民兵当前位置中心）：**弓箭手站在岗位原地不动**（在 22 格射程内朝看得见的敌人射箭，绝不追出去下墙/下塔）；**近战民兵只主动迎击岗位周边 `stand-engage-radius`（默认 7 格）内的敌人**，20 格以外的怪不会把它引走，打完回到岗位附近。
  - **两点巡逻（`PATROL`）**：铭牌带 `· 巡逻`。在 A 点（`post`）和 B 点（`patrolB`）之间来回走，到端点停 `patrol-dwell-seconds`（默认 3 秒）；路上在 `patrol-leash-radius`（默认 12 格）内遇到敌人会迎击，打完后回到巡逻路线；某端连续 3 次寻路失败会自动换向另一端走。
  - **集结跟随（`RALLY`）**：铭牌带 `· 集结`。临时护卫在主人身边：按黄金角围成一圈散开站位（`rally-target-radius` 默认 16 格内分圈），不挤成一团；离主人超过 32 格且卡住（寻路失败或 1.5 秒内无进展持续 3 秒）才在 `rally-max-distance` 内安全传送到主人附近追赶（避开玩家领地）；超过 `rally-max-distance` 不追传，交给 60 秒远离自动归位。主人**下线会立刻结束集结归位**（`onOwnerQuit`），主人切维度或距离主人超过 `rally-max-distance`（默认 120 格）持续 60 秒也会自动归位，不会在原地傻站着挨揍。
- **归位恢复什么**：从常态守卫/驻守/巡逻进入集结时，原模式会存进 `prevMode`（不会存成 RALLY）；吹归位号或点「结束集结 / 归位」会恢复各自原来的模式，并且驻守点 `post`、巡逻终点 `patrolB` 保持不变（驻守的继续驻守、巡逻的继续走原路线、常态守卫的回家守据点）。如果当前不是集结状态点「结束集结/归位」，则切回常态守卫。
- **号令号角（可重复使用，吹号不消耗）**：
  - 外观就是原版**山羊角**（指定乐器音色为普通号角 `CALL_GOAT_HORN`），自定义名称「号令号角」、最大堆叠 1、带 PDC `miniworld:militia_horn`，没装资源包也长这样。
  - 获取：工作台配方（`miniworld:militia_horn_recipe`，上左/上右皮革×2、正中铁锭×1、正下绿宝石×1），或花 `militia.horn-emerald-price`（默认 2）颗背包绿宝石购买。
  - **右键吹号**（取消原版长按吹奏）：第一次吹把**周围 `rally-radius`（默认 64 格）内你自己的民兵**全部拉进 `RALLY` 集结（全服广播号角声效与聊天提示）；再吹一次（只要名下还有正在集结跟随的民兵）就把它们**全体吹回归位**、恢复各自原来的命令。吹号冷却 `militia.horn-cooldown-seconds`（默认 2.0 秒）。主手/副手均可触发（主手已拿号角时副手不重复触发）；右键箱子/工作台等可交互方块不拦截；`militia.enabled: false` 时菜单/命令/配方/吹号均拒绝并提示未开启。
  - 配置键在 `config.yml` 的 `militia:` 下：`horn-emerald-price`、`horn-cooldown-seconds`、`stand-engage-radius`、`patrol-leash-radius`、`patrol-dwell-seconds`、`rally-radius`、`rally-target-radius`、`rally-max-distance`、`rally-follow-speed`（线上旧 config 没写新键时代码自带同样默认值，重启即生效）。

配置在 `config.yml` 的 `siege:` / `militia:` / `claim-rewards:`；代码 `SiegeMobs`、`MilitiaManager`；测试剧本 `28-siege-militia`。

---

## 22. 文化村庄

> 原创设计，受 Millénaire 玩法分类启发，未使用其代码、素材或文本。7 种文化、每村 4 个项目、特产与声望、委托任务和守村战。数值抄自 2026-12-22 的代码和仓库默认配置；完整配置表见 docs/03 第 4 节。

### 基本规则

- **放置**：管理员在主世界放置文化村庄。玩家开管理模式后用 `/jh village place <文化> [村名]`（弹确认框，确认后放在脚下）；控制台用 `/jh village place <文化> <玩家> [村名]`。村庄 id 形如 `norman-1`；村名最多 12 个码点，不填用该文化的默认村名。锚点之间至少隔 `village.place.min-distance`（默认 80）格，两个村庄的保护范围（|dx|≤38 且 |dz|≤49）不能重叠；只能放在主世界，也不能超出世界高度。
- **每个村庄固定有**：广场、告示牌、村南/村东/村西三处标记（石砖或圆石墙 + 灯笼）、村长（无敌、不动的命名村民，右键打开村庄面板）和 `place.guard-count`（默认 2）只「守村铁傀儡」；告示牌右键也打开村庄面板。村长、守卫和村内方块受保护（见下）。
- **入口**：主菜单「文化村庄」（原生 Dialog 和箱子主菜单都有；箱子主菜单槽 43），或 `/jh village`（别名 `/jh villages`、`/jh 村庄`、`/jh 文化村`）。首页显示已发现村庄数、今日行商和轮换倒计时，按钮有文化档案、已发现的村庄、行商、说明、返回。村庄页显示声望/称号、贡献、当前项目与缺料、守村战状态、委托和行商摘要、奇观折扣，按钮有捐赠材料、特产商店、委托任务、投票、编年史、传送（二次确认）、返回。没发现过的村庄不能看面板、不能传送。
- **界面**：现代客户端用原生 Dialog 页面（首页/文化档案/文化详情/村庄列表/村庄页/编年史/行商/说明）；ViaVersion 旧客户端和测试机器人自动走箱子界面（`VillageGui`，所有页 6 行，槽 49 返回）。操作类页面（捐赠、商店、出售、委托、投票、行商、管理）都在箱子界面里。

### 7 种文化

7 种文化全部原创（简介、建筑、特产、收购清单和每文化一套 4 档称号在游戏内「文化档案」里看）。

| 文化 (`id`) | 默认村名 | 建筑主题 | 特产（基础价 / 一份数量 / 食用效果） | 收购材料（单价） |
|---|---|---|---|---|
| 诺曼 `norman` | 橡木渡 | 木骨架 + 白灰墙 + 石基 + 彩窗 + 深色斜顶 | 苹果酒（8，速度 I 45 秒）、糖渍苹果（18，生命恢复 I 8 秒 + 伤害吸收 I 60 秒）、彩窗玻璃片（14 / 4 个，装饰，无食用效果） | 小麦 2、白羊毛 3、圆石 1 |
| 印度 `indian` | 莲井集 | 彩绘砖与彩色陶瓦 + 雕花砂岩 + 暖色布棚 + 灯笼 | 香料奶茶（8，生命恢复 I 8 秒 + 饱和度 +2）、芒果酥（18，伤害吸收 I 60 秒 + 饱和度 +4）、彩釉陶砖（20 / 2 个，装饰） | 甘蔗 2、砂岩 2、红砖 2 |
| 玛雅 `maya` | 石阶坪 | 层叠石砌 + 赭红门框 + 木与茅草 + 金饰 | 苦可可饮（10，速度 I 60 秒）、玉米烤饼（20，跳跃提升 I 45 秒 + 饱和度 +3）、金饰片（24 / 4 个，材料） | 可可豆 2、圆石 1、金粒 4 |
| 日本 `japanese` | 樱落社 | 朱红木构 + 白墙 + 深瓦 + 樱与灯笼 | 抹茶（9，生命恢复 I 6 秒 + 饱和度 +1）、樱饼（18，速度 I 45 秒 + 跳跃提升 I 30 秒）、和纸（14 / 4 个，材料） | 小麦 2、纸 2、云杉原木 2 |
| 拜占庭 `byzantine` | 金穹港 | 厚石墙 + 圆拱 + 砖砌圆顶 + 金蓝马赛克 + 柱廊 | 蜜酒（10，伤害吸收 I 90 秒）、芝麻环面包（20，饱和度 +4 + 生命恢复 I 8 秒）、马赛克陶片（22 / 2 个，装饰） | 砂岩 2、红砖 2、白羊毛 3 |
| 塞尔柱 `seljuk` | 香料驿 | 泥砖厚墙 + 平顶木梁 + 尖拱 + 绿松石 + 织毯 | 石榴汁（9，速度 I 45 秒 + 饱和度 +1）、果仁蜜饼（20，饱和度 +4 + 伤害吸收 I 60 秒）、手织毯（18 / 2 个，装饰） | 沙子 1、红羊毛 2、小麦 2 |
| 因纽特 `inuit` | 雪屋湾 | 雪与冰 + 云杉木 + 草皮 + 兽皮 + 暖灯 | 热鱼汤（12，抗火 I 30 秒（御寒）+ 饱和度 +2）、风干浆果（16，夜视 I 90 秒）、骨雕挂饰（14 / 2 个，材料） | 鳕鱼 3、骨头 2、云杉原木 2 |

- 前两种特产是食物/饮料（右键或按住右键食用触发效果），第三种是建筑装饰或材料，没有食用效果。特产购买价 = 基础价 × 声望档倍率 × 奇观折扣（四舍五入，最低 1）；卖回给本村回购价 = 基础价 × `trade.sell-ratio`（默认 0.4），最低 1。表里的价格是「一份」的价格（每份 `数量` 个），买入、出售和交付都按份。

### 项目、阶段与投票

- 每种文化固定 4 个项目：3 个普通项目 + 1 个奇观，各有 3 个阶段，对应村西/东/南/北 4 块固定地基；起始的当前项目是第 1 个普通项目。每完成 1 个阶段就在对应地基上把建筑向前垒一段（阶段越高越完整）。
- 当前阶段所需材料捐满自动完工：主题色粒子 + 附近提示音、全服广播、写编年史、重画告示牌。普通项目的第 3 阶段完工后按投票选下一个普通项目（票数最高；平票按固定顺序；普通项目都建完就轮到奇观），奇观第 3 阶段完工后 `current=done`（全部建成）。
- **投票**：声望达到「可靠」（`reputation.vote-tier` 默认 2，120 声望）才能在村庄页「投票」里投或改投任意未完工的普通项目；不够时显示「声望达到「可靠」后可投票（还差 N 声望）」。当前项目、已完工项目和奇观不能投；当前项目完工结算时清空票。
- **奇观加成**：奇观第 3 阶段落成后，该村特产永久 ×`trade.wonder-discount`（默认 0.9），每日库存再 +`trade.wonder-stock-bonus`（默认 2，仍受 `trade.max-stock` 限制）。

### 捐赠（建设）

- 站在村庄锚点 `donate.radius`（默认 32）格内，从村庄页打开「捐赠材料」。界面列出当前阶段还缺的材料和数量；点自己的背包物品：左键/右键捐 1 件，Shift+左键/右键捐整组（只收当前阶段需要且还没捐够的数量，多余的不动；不需要或不缺的材料提示原因）；槽 45「一键补齐」把背包里当前阶段缺的材料一次捐到阶段完工或材料用尽。
- 每捐 1 件累计 1 点贡献（`contrib`）；每捐满 `donate.items-per-rep`（默认 4）件 +1 声望，余数累计；每人每村每天靠捐赠最多 +`donate.rep-daily-cap`（默认 40）声望。达到上限仍可捐、仍会完工，只是不再涨声望。

### 声望与称号

- 每名玩家对每座村庄单独记声望：4 档门槛 `reputation.tiers` 默认 `[0, 40, 120, 260]`（陌生 / 熟悉 / 可靠 / 挚友），上限 `reputation.max` 默认 9999。每种文化对 4 档各有一套称号（如诺曼：过路人/村口熟人/木廊贵客/石堡挚友），村庄页显示当前称号和距下一档还差多少声望。
- 声望来源：首次发现 +5（每村一次）；捐赠；交易（买 1 次 +2、卖 1 次 +1，所有买卖共用每日上限 `trade.trade-rep-daily-cap` 默认 20；行商购买不加）；委托奖励；守村战胜利 +15。扣声望：攻击村长/守卫 −15（同玩家同村 `attack-penalty.cooldown-seconds` 默认 30 秒冷却，内不再扣），委托超时/放弃 −5；最低扣到 0。
- 档位用途：购买价倍率 `reputation.buy-multipliers` 默认 `[1.1, 1.0, 0.9, 0.8]`；「熟悉」起可出售（`trade.sell-min-tier` 默认 1）；「可靠」起可投票；「可靠」起每日委托多 1 个（`quests.bonus-offer-tier` 默认 2）。

### 发现、保护与传送

- **发现**：走进村庄锚点 `discover-radius`（默认 48）格内（三维距离）自动发现，聊天提示 + 音效，首次发现 +`discover-rep`（默认 5）声望；没发现的村庄在文化档案里只显示未发现，不能传送。
- **保护**：管理员（开管理模式）以外，村庄保护范围内（相对锚点 x∈[-19,19]、y∈[-2,23]、z∈[-27,22] 的外包方块，加广场/地基和村外标记列）禁止破坏/放置方块、点火、倒/装桶、活塞推拉、方块蔓延/燃烧/消退（`BlockSpreadEvent`/`BlockBurnEvent`/`BlockFadeEvent`）、实体改方块（`EntityChangeBlockEvent`）；爆炸方块表里的村庄方块会被移除（无论谁炸）；告示牌不能改写。村长和守卫只免疫玩家攻击（含箭等投射物）：攻击被取消并扣攻击者声望（提示「不要攻击村长！声望 -N」）；盗匪等非玩家伤害可以正常打伤守卫（村长本身设了无敌）。管理员（管理模式）可以破坏/放置方块、点火、倒/装桶，攻击村长/守卫也不扣声望；但爆炸过滤、活塞、蔓延/燃烧/消退、实体改方块、告示牌不能改写对所有人都一样。
- **传送**：已发现的村庄可在村庄页点「传送」（二次确认）或 `/jh village tp <id>` 到村口，和其他传送共用全局冷却（第 15 节）；没发现时提示先走近。管理模式不受冷却限制。

### 特产商店与食物

- 村庄页「特产商店」卖本村 3 种特产。第 1 种默认解锁；第 2 种需要完成任意 1 个普通项目且达到「熟悉」；第 3 种需要完成 3 个普通项目且达到「可靠」；没解锁的格子写明还差什么。
- 购买价 = `round(基础价 × 声望档倍率 × 奇观折扣)`，最低 1。每村每种特产的每日库存 = `min(trade.max-stock 12, trade.base-stock 6 + 已完成阶段数 × trade.stage-stock-bonus 1 + 奇观加成 trade.wonder-stock-bonus 2)`（阶段数含奇观，最多 12）；每天北京时间 0 点补满（按天数逐日补，离线/关服期间跨日也照常）。售罄提示明天 0 点补货。
- 购买走网页 `/api/server/charge`（带 `rid` 幂等，不确定失败用同一 `rid` 重试最多 2 次）；扣费成功后若刚好售罄/背包满/玩家下线，用 `/api/server/grant` 退款；每买 1 次 +`trade.trade-rep-buy`（默认 2）交易声望；提示「购买了 X，花 N 金币，还剩 M 金币」。
- 食物/饮料右键或按住右键食用触发上表效果并显示提示；装饰/材料类没有食用效果。
- 同一玩家上一笔交易/出售还在处理时再点会提示稍等，避免重复扣费。

### 出售与回购

- 在「特产商店 → 出售」页：声望达到「熟悉」（`trade.sell-min-tier` 默认 1，40 声望）才能卖，不够显示还差多少。
- 本村收购清单里的材料按上表单价收（左键 1 个，Shift 整组）；本村特产可以按回购价（基础价 × `trade.sell-ratio` 0.4，最低 1）卖回，只能按整份（每份 `数量` 个）卖，背包里不够一整份时提示。每卖 1 次 +`trade.trade-rep-sell`（默认 1）交易声望。
- 卖东西的金币走 `/api/server/grant`（带 `rid`，`vr-` 开头）：先把待发奖励写进 `villages.yml` 的 `pending-rewards` 并立即落盘，再发请求；成功后更新在线缓存金币并删掉记录。失败时：明确未执行/可重试的每 30 秒重试（最多 20 次，超过打 SEVERE 日志并停）；4xx 等永久失败删记录并告知玩家；**旧版 Worker 不返回 `rid` 字段时不自动重试**，提示玩家「金币奖励结果需要核对，请截图并联系管理员」（避免重复发币）。新 Worker 由 Actions 自动部署（没配 `CF_API_TOKEN` 时需手动部署，见 docs/09）。

### 行商

- 行商按固定文化顺序每 `hawker.rotate-days`（默认 3）天轮换一个文化（诺曼 → 印度 → 玛雅 → 日本 → 拜占庭 → 塞尔柱 → 因纽特 → 诺曼），每次轮换补满库存。价格 = `round(基础价 × hawker.price-multiplier 1.2)`，不吃声望和奇观折扣；不加声望。
- 每周期每种特产库存 `hawker.stock-per-good`（默认 4），每人每种限购 `hawker.per-player-limit`（默认 2），购买走和商店一样的扣费/退款流程。首页、商店页和行商页都能看到当前行商文化和剩余天数；行商页点「购买特产」打开行商货架。

### 委托任务

- 村庄页「委托任务」每天给 2 个候选委托（`quests.daily-offers`，限制在 1–3；声望达到 `quests.bonus-offer-tier` 默认 2「可靠」后多 1 个，最多 3 个），由当天日期、文化和村庄 id 确定（同一天看到的都一样）。最多同时接 `quests.max-active`（默认 3）个；同一模板每天只能接一次（完成后当天也不能再接同一个，明天才刷新）。
- 4 种类型（材料都取该文化收购清单的第 1 种材料）：

| 类型 | 做什么 | 时限（默认分钟） | 奖励（金币/声望/经验） |
|---|---|---|---|
| 交材料 `deliver` | 8 份材料，在委托页点交付（扣背包材料） | 60 | 18 / 10 / 80 |
| 限时送达 `courier` | 带 4 份材料到村南石标（走进 `quests.arrive-radius` 默认 4 格内自动完成并扣料） | 20 | 24 / 12 / 100 |
| 寻回失物 `fetch` | 到村西标记捡回本文化的失物（发光、不消失的生物掉落物）；只有接取者能捡（别人捡提示「这不是你丢的东西」）；失物丢失会自动补刷（最多约 5 秒检查一次） | 45 | 26 / 14 / 120 + 本村第 1 种特产 ×1 |
| 拜访地点 `visit` | 走到村东石灯 `arrive-radius` 格内自动完成 | 30 | 10 / 8 / 60 |

- 完成奖励的金币带 `rid`（接取时就生成并存在委托数据里）走 `/api/server/grant`，和出售共用 pending 重试/保护；声望和经验直接发（经验用原版给予）。超时自动失败，或在委托页点「放弃」（二次确认）失败，扣 `quests.fail-rep`（默认 5）声望（最低 0）并清掉失物；重复操作不会重复扣。
- 委托页槽位：候选 10–12、进行中 19–21、交付 28–30、放弃 37–39、返回 49。

### 守村战

- 每座村庄每 `siege.every-days`（默认 5）天到期一次（放置时下次 = 当天 + 5 天；胜利/失利/中止后重新排到当天 + 5 天）。到期后服务器每 5 秒检查一次：同世界有玩家在锚点水平 `siege.trigger-radius`（默认 64）格内，就全服红色广播「[文化村庄] 警报：盗匪将在 N 秒后袭击「村名」！」并在 128 格内播放掠夺号角；等 `siege.warning-seconds`（默认 10）秒后，若功能仍开启且锚点区块已加载就开战（否则这次不开战）。
- 开战时广播「盗匪开始袭击「村名」！」，在村外 4 个方向刷盗匪：数量 = `min(siege.max-raiders 10, siege.base-raiders 4 + 已完成的普通项目数 × siege.raiders-per-project 1)`；僵尸（木剑）和骷髅（弓）轮流，戴皮革头盔，名字红色「劫掠者」，持久存在、不捡东西，带 `miniworld:village_id` 和 `village_role=raider` 标记；开战时把存活守卫回满血。战斗时限 `siege.duration-seconds`（默认 180 秒）。
- **参与者**：战斗期间伤害过任意盗匪的玩家（含弓箭等投射物）。**胜利**：清完盗匪，每名参与者 +`siege.win-rep`（15）声望和 +`siege.win-coins`（15）金币（金币走 pending-safe 的 grant），在线参与者收到提示并广播「「村名」守住了！参与者：…」，写编年史。**失利**：超时还有盗匪，当前阶段已捐进度里每种材料扣掉 `ceil(已有 × siege.fail-progress-loss 0.2)`（非零至少扣 1），广播「「村名」守村战失利，建设进度受损！」，在线参与者收到提示，写编年史；失利不扣声望。
- **锚点区块卸载时暂停**：每次检查把结束时间顺延 1 秒，未加载区块里的盗匪按存活算，避免区块卸载被误判为清完；重开后继续。管理员可以用 `/jh village siege <id> start [秒]`（需要锚点区块已加载）、`end`（中止：清掉盗匪、无奖惩、重排下次）、`schedule <id> <天数>` 或管理面板按钮控制。服务器重启/停用时进行中的守村战会被中止（清掉盗匪、取消预警）。
- 散落在世界里的盗匪在被区块重新加载时（`EntitiesLoadEvent`）和定时清理里按「不属于任何进行中的守村战」补删。

### 命令

- 玩家：`/jh village`（打开菜单）、`/jh village help`、`/jh village panel <id>`、`/jh village tp <id>`；别名 `/jh villages`、`/jh 村庄`、`/jh 文化村`。`/jh help` 里有这一行。
- 管理员（需开管理模式；控制台直接可用）：`place <文化> [村名]`（玩家弹确认框；控制台写法 `place <文化> <玩家> [村名]`）、`remove <id>`（确认）、`removeall`（确认，清空全部村庄和玩家数据）、`reset <id>`（确认，清空建筑/进度/投票/编年史/库存和玩家对该村的数据并重铺场地）、`repair <id>`（重画外观，补齐村长/守卫/告示牌）、`advance <id>`（完成当前阶段 1 次）、`status <id>`（调试输出一行）、`setrep <玩家> <id> <声望>`（限制在 0..上限）、`rollover [N]`（前进 N 天：补货、清每日上限、行商轮换）、`hawker rotate [文化]`、`votes <id>`、`quest offer|list|expire <玩家> <id>`、`siege <id> start [秒]|end`、`schedule <id> <天数>`。
- 管理面板入口：箱子主菜单管理页「文化村庄管理」（槽 22），列出全部村庄和「跨日（1 天）」「行商轮换」；点村庄进管理页：传送到村庄、完成当前阶段、修复外观、重置村庄（确认）、删除村庄（确认）、开始守村战（确认）、结束守村战、计划明天守村战。

### 数据、配置与生效

- 数据存 `plugins/MiniWorld/villages.yml`（共享：村庄、建筑阶段/进度、当前项目、投票、库存、折扣、行商、编年史、守村战、待发奖励）和 `plugins/MiniWorld/village-players.yml`（按玩家 UUID：各处声望、贡献、发现标记、每日上限、委托、行商限购）。写盘用同目录 `.tmp` + 原子替换（不支持原子移动则普通替换），5 tick 内的多次改动合并写一次；非主线程触发会切回主线程写。文件损坏（读取失败、解析失败或顶层不是映射）时保留原文件、复制一份 `.bad`、打 SEVERE 日志「文化村庄数据文件 X 损坏：…；已停止写入，请管理员检查」并停写，所有村庄操作只提示不写盘。正版/离线 UUID 切换时 `UuidSync` 把 `village-players.yml` 当逐玩家文件迁移玩家块、把 `villages.yml` 当共享文件处理。
- 配置在 `config.yml` 的 `village.*`（默认值见仓库 `custom/jianghu/src/main/resources/config.yml`，逐项说明见 docs/03 第 4 节）：`enabled`（总开关）、`discover-radius` / `discover-rep`、`place.min-distance` / `guard-count`、`donate.radius` / `items-per-rep` / `rep-daily-cap`、`trade.*`（购买/出售声望、回购比例、库存、奇观折扣、出售门槛）、`reputation.tiers` / `vote-tier` / `buy-multipliers` / `max`、`hawker.*`、`quests.*`、`siege.*`、`attack-penalty.*`。新加的配置项开服会自动补进服务器 `config.yml`，已存在的项不会被覆盖。
- **生效**：插件改动要重启服务器 **1 次**。Worker 改动（`/api/server/grant` 支持可选 `rid` 幂等，新表 `granted_rid`）由 Actions 自动部署；旧 Worker 也能和插件一起工作（只是旧 Worker 不认 `rid`，出售/奖励失败时不会自动重试，会提示核对）。正式部署建议先让新 Worker 上线再开村子，或者直接一起上（新 Worker 向下兼容旧插件）。
- 测试剧本：`30-village-core`（放置/七文化外观/保护/发现/捐赠/投票/奇观/修复重置删除/传送）、`31-village-trade-quests`（商店/出售/行商/食物效果/声望上限/攻击惩罚/委托/编年史/文化档案）、`32-village-siege`（开战/胜利/失败扣进度/中止/自动预警/持久化/纯 Java 数据检查）。代码 `Village*`（见 docs/03）。

---

## 23. 跑酷世界

> 原创设计，只用原版方块，20 张内置原创地图（入门 6 / 进阶 9 / 高手 5），另外支持从链接导入服务器自己的地图（不写进仓库）。地图完整数据、校验规则和生成脚本见 [docs/parkour-maps.md](parkour-maps.md)。数值抄自 2026-12-23 的代码。

### 世界与规则

- **世界**：专用虚空世界 `parkour`（超平坦空气，无地形/结构/湖/植被），每次进入时给玩家固定显示白天（`setPlayerTime(6000)`，不改主世界的共享时钟）、无昼夜/天气循环、和平难度、不刷怪（也不生成流浪商人、巡逻队）、不燃烧、无随机刻（`RANDOM_TICK_SPEED` 0）、保留物品、无自然回血。大厅是原点处一块 7×7 石头平台（y=64，出生点 (0,65,0)），每次加载自动铺好。
- **冒险模式与限制**：进跑酷世界自动切成冒险模式，世界里不能换成其他模式（提示「跑酷世界里只能用冒险模式」）。跑酷世界里禁止破坏/放置方块、丢弃/捡起物品、掉饱食度、刷怪，所有伤害一律取消（`ParkourManager` 的对应事件监听器直接取消）；非 PHYSICAL 的交互（右键道具/方块、左键等）一律取消；禁止起飞 / 二段跳（`PlayerToggleFlightEvent` 取消并清 `allowFlight`/`flying`，tick 里每 tick 也会把跑酷世界玩家的 `allowFlight`/`flying` 清掉，浮空护腿等被动开不出来）；禁止末影珍珠和紫颂果传送（`PlayerTeleportEvent` 取消跑酷世界里的 `ENDER_PEARL`/`CHORUS_FRUIT`/`CONSUMABLE_EFFECT`）。
- **掉落**：脚掉到 Y < 地图原点 Y − 12 或 Y < 40 时自动传回上一个检查点（还没过检查点就回起点），清空落地距离和速度，提示「掉下去了，回到上一个检查点 / 起点」；完成或练习完后再掉下去回终点。没有会话的玩家（被外部传送进跑酷世界）掉到同样高度会被送回大厅 (0.5, 65, 0.5)，清空速度和落地距离。
- **进出**：`/parkour leave` 退出并传回进入前的位置，恢复原来的游戏模式和飞行状态（原世界不可用回主世界出生点，没有原位置记录回主世界出生点）。用其他方式离开跑酷世界也会结束会话并恢复原模式、清除玩家时间；进入时清掉飞行。在跑酷世界里下线会记住原位置（`parkour.yml` 的 `players.<uuid>.return.loc/mode`），服务器重启后重进会送回下线前的位置并恢复模式；没有这条记录的送回主世界出生点。死亡重生会送回进入前的位置，没有记录回主世界出生点（一般不会死亡，伤害都被取消）。
- **摆放**：每张图第一次被 `/parkour play`、`race`、`coords` 用到时摆到 `parkour` 世界：从地图 id 排序的序号（从 0 开始）起，按列号 `1 + 序号 % 5`、行号 `序号 / 5`、原点 `(128 + 列号×128, 64, 行号×128)` 找第一个没被 `parkour-placed.yml` 里任何已有原点占用的网格位置（网格 128 格，运行时上限 120×200×120，互不重叠；内置地图生成脚本仍是 48×40×48）；已有原点永不挪动，已删地图留下的原点也算占用。原点记在 `plugins/MiniWorld/parkour-placed.yml`（地图 id → `"x,y,z"`）。每 0.5 秒每个标记只要水平 48 格内有任意玩家就画一次粒子圈（多人不重复发）：起点绿色、检查点黄色、终点橙色。

### 20 张地图

| id | 名称 | 难度 | 限时 | 简介 |
|---|---|---|---:|---|
| `classic_steps` | 经典台阶 | 入门 | — | 石台和木板交替，一小步一小步往上跳，适合热身。 |
| `ice_slide` | 冰面滑行 | 进阶 | — | 在浮冰上助跑起跳，跨过四格空隙，落到石台上停下。 |
| `slime_bounce` | 史莱姆弹跳 | 进阶 | — | 踩上史莱姆块后按住跳跃键就能弹上高台，到顶再松一点。 |
| `honey_scaffold` | 蜂蜜脚手架 | 进阶 | — | 蜂蜜上跳不起来只能慢走，走到尽头钻进脚手架，按住跳跃往上爬。 |
| `ladder_climb` | 梯子高塔 | 入门 | — | 顺着墙上的梯子一层层往上爬，一共三层，爬到塔顶就到终点。 |
| `precision_hops` | 精准小跳 | 高手 | — | 一块块悬空的小石头，有的只隔一格，有的要斜着跳，看准再起跳。 |
| `spiral_tower` | 螺旋塔 | 进阶 | — | 顺着石柱盘旋而上，一格一格跳到塔顶。 |
| `sky_islands` | 浮空岛 | 进阶 | — | 在浮空岛之间跳来跳去，中间要借史莱姆弹上去、在冰上滑一段。 |
| `maze_branch` | 迷宫分支 | 进阶 | — | 平台之间有很多岔路，其中三条是死路，只有一条能走到终点。 |
| `speed_run_30s` | 三十秒竞速 | 入门 | 30 秒 | 一条平直的短跑道，三十秒内一直往前冲就能到终点。 |
| `long_challenge` | 长途挑战 | 高手 | — | 台阶、大空隙、冰面滑行、史莱姆弹跳、蜂蜜慢走和梯子都会遇到，全程一百多格。 |
| `two_lane_race` | 双人竞速 | 入门 | 60 秒 | 左右两条一模一样的跑道，起点和终点共用，可以和朋友同时开跑。 |
| `sakura_steps` | 樱花梯田 | 入门 | — | 踩着樱花木板和草地一阶阶往上，中间穿过一条矮矮的樱花走廊，最后爬梯子到花亭。 |
| `deepslate_hall` | 深板岩回廊 | 入门 | — | 钻过一盏盏海晶灯照亮的矮回廊，再顺着脚手架爬上深板岩高台。 |
| `amethyst_corners` | 紫晶转角 | 进阶 | — | 紫晶平台之间不停拐弯，单格落点一个接一个，最后从冰面上一跃而过。 |
| `frost_bridge` | 寒冰蜜桥 | 进阶 | — | 冰面助跑大跳、史莱姆弹上高台、蜂蜜上慢吞吞走过长桥，再爬脚手架登顶。 |
| `sakura_spire` | 樱花树塔 | 进阶 | — | 围着樱花树干往上爬：先走梯子，再钻脚手架，最后在树顶平台上敲钟。 |
| `blackstone_gauntlet` | 黑石试炼 | 高手 | 90 秒 | 黑石堡垒里的综合试炼：四格远跳、单格落点、矮回廊、史莱姆、梯子和冰面大跳。 |
| `sky_bridge_sprint` | 天桥冲刺 | 高手 | 120 秒 | 一路冲刺：四格远跳、拐弯、冰面五格大跳、史莱姆、矮棚和蜂蜜桥，最后爬梯子上终点。 |
| `night_fortress` | 夜石堡垒 | 高手 | 120 秒 | 从北门冲进夜石堡垒：矮回廊、斜角单格跳、史莱姆弹上城墙，再爬梯子和脚手架登顶。 |

### 三种玩法

- **单人计时**（默认，`/parkour play <id>` 或加 `solo`）：站到起点后离开起点开始计时（水平走出 1.5 格或高度偏离 0.3 格，有提示音），动作栏实时显示「用时 mm:ss.ss」。检查点必须按地图里的顺序经过（水平 2 格内、高度差 −1..+2，动作栏短暂显示「检查点 N/M」）；到终点（水平 2.5 格内、高度差 −1..+2）时还有检查点没过不算完成，每 2 秒提示「还差 N 个检查点（下一个是第 X 个），不算完成」。全部检查点过完到终点完成：标题「完成 mm:ss.ss」加音效，聊天提示用时和个人最佳，新纪录标题加「新纪录!」。成绩记进 `plugins/MiniWorld/parkour.yml`（按玩家 UUID + 地图 id 存最佳毫秒、通关次数），更慢的成绩不会覆盖个人最佳。有 `time_limit` 的图超过限时判定失败并传送回去（提示「超时！…本次未完成」）。
- **练习**（`/parkour play <id> practice`）：不限时、不显示计时、不记成绩（完成只提示「完成 / 练习不计成绩」）。
- **多人竞速**（`/parkour race <id>`）：每张图同时只能有一个竞速房。第一个人创建房间并成为房主，其他人加入等待中的房间（倒计时或比赛中的房间不能加入，提示等这场结束）；等待 5 分钟没人开始自动解散；等待中房主离开则房主顺延给下一位，没人了房间关闭。房主 `/parkour start` 后 3 秒倒计时（3、2、1、GO 标题，倒计时期间所有人固定在起点），`GO` 时同时起跑。名次先比用时，同一 tick 到达再比离终点中心的水平距离，再按名字、UUID 兜底（保证确定），即时广播「XX 第 N 名 用时 mm:ss.ss，获得冠军！」；同 tick 到达导致已广播名次变化时会补发「名次更正」；所有人完成、超时、退出或掉线后广播「竞速结束「地图名」」、名次和未完成名单。竞速不记个人最佳。超时判未完成；中途 `/parkour leave`、离开世界或掉线算退出；房主离开时房主顺延给下一位；没人了房间关闭。

### 菜单入口

- 主菜单：原生 Dialog 主菜单「跑酷世界」按钮（`DialogMenus.openMain`）；旧客户端箱子主菜单槽 44「跑酷世界」（钻石靴子图标，`MenuGui.open`）。两者都调 `ParkourManager.openMenu`，也可以用 `/parkour`（别名 `/pk`）。
- 现代客户端走原生 Dialog：列表页正文显示「共 N 张图，已通关 M 张」、已通关地图的个人最佳和操作说明；每页 6 张图，按钮写「名称 · 难度」（tooltip 写个人最佳和标签；入门绿、进阶金、高手红），下方有上一页/下一页/关闭。点一张图进单图子页：难度/标签、简介、限时和检查点数、个人最佳、前 3 名，按钮「单人计时」「练习」「竞速（开房 / 加入房间 / 比赛中）」「开始竞速」（房主且房间等待中才有）、「查看排行」「返回」。
- 旧客户端和测试机器人（`DialogMenus.supported(p)` 为 false）回退到聊天栏可点菜单：每张图一行，带可点的 [计时] [练习] [竞速] [详情] 和个人最佳；末尾提示 `/parkour leave`、`/parkour pb`、`/parkour start`。不是箱子界面。

### 命令（`/parkour`，别名 `/pk`，所有人可用，无等级门槛）

| 命令 | 作用 |
|---|---|
| `/parkour`、`/parkour menu`（`菜单`） | 玩家打开跑酷菜单；控制台显示帮助 |
| `/parkour list`（`列表`） | 列出全部地图的 id、名称、难度、个人最佳；有竞速房时标出「[竞速等待中 N 人]」/「[竞速中]」 |
| `/parkour play <地图id> [solo\|practice]`（`玩`） | 单人计时（默认，`solo`/`单人`/`计时`）或练习（`practice`/`练习`） |
| `/parkour race <地图id>`（`竞速`） | 开竞速房或加入等待中的房间 |
| `/parkour start`（`开始`） | 房主开始比赛（3 秒倒计时） |
| `/parkour leave`（`退出`） | 退出跑酷，回进入前的位置和模式 |
| `/parkour pb`（`最佳`） | 列出自己的各图最佳用时和通关次数 |
| `/parkour top <地图id>`（`排行`） | 该图最佳用时前 10 名 |
| `/parkour info <地图id>`（`信息`） | 难度/标签/简介/限时/检查点数、个人最佳、前 3 名 |
| `/parkour coords <地图id>`（`坐标`） | 调试用：一行输出 `coords <id> base x y z start x y z finish x y z checkpoints x y z;…`（没有检查点写 `-`）；也会让这张图摆好 |

地图 id 不存在时提示「找不到地图「id」。可用地图：…」。`play`、`race`、`start`、`leave`、`pb` 只能在游戏里用。

### 链接导入外部地图（2026-12-23，服务器配置，不改仓库）

- **链接文件**：`plugins/MiniWorld/parkour/links.txt`（插件启用时自动创建，UTF-8 中文注释模板）。每行一个地图文件的直接下载链接；空行和 `#` 开头的行忽略。可选写成 `链接 | 地图名字 | 难度`（用 `|` 或 `｜` 分隔；名字去掉颜色/控制字符后 1–16 字，留空或超长会报错；难度只能是 `入门`/`进阶`/`高手`，不写默认 `进阶`）。不写名字时从链接文件名取（URL 解码、去扩展名；取不到写「导入地图」）。只支持 `http://`/`https://`。本地/内网地址（如 `127.0.0.1`）允许，测试和自建文件服务可用。
- **自动扫描与下载**：插件启用后约 2 秒先扫一次，之后看 links.txt 的**内容指纹**（SHA-256，文件内容不变就不做事；正常 10 秒轮询也不会重新下载失败行或已删除/已取消的失效行）；启动不等网络。下载和格式解析在异步线程用 Java `HttpClient` 做：连接超时 15 秒；等响应头最多 30 秒；**响应体读取另有 30 秒硬截止**（看门狗到点关闭底层下载流，报「下载超时（30 秒）」，覆盖「响应头已发但 body 卡住」；测试可用系统属性 `miniworld.parkour.downloadTimeoutMs` 缩短）；最多跟随 5 次重定向；流式读取最多 8 MiB（超了报「文件太大（超过 8 MiB）」）；支持 `Content-Encoding: gzip`（流式解压也有上限）。同一行同一时间只下载一次，异常/超时/取消等所有路径都会清掉进行中标记，插件停用时关闭活动流并取消看门狗。失败的链接在 links.txt 内容没变时不会自动重试；改了 links.txt（哪怕只动其他行）或管理员点「重新检查链接文件」/`/parkour linkscan`/`/parkour mapretry` 才重试。已完成且地图还在的 done 行、草稿还在的 draft 行普通扫描会跳过，手动 `/parkour mapretry` 也会被挡回（「已经导入成功，不需要重试」/「已经有草稿在等待设置起终点，不需要重试」），不会重复下载；从 links.txt 删掉一行**不会**删除已导入的地图或草稿。地图被删除或草稿被取消后，对应链接状态会改成 error（`地图已删除（id），可点一下重新导入` / `草稿已取消（id），可点一下重新导入`）；links.txt 再改动或 `linkscan` 会重新下载这些失效行，正常 10 秒轮询不变时不会自动重下，也可以手动重试（GUI 里点一下或 `mapretry`）。
- **状态文件**：`plugins/MiniWorld/parkour/links-state.yml`（按行哈希记录，原子写）。每行记 `line`、`url`、`name`、`difficulty`、`status`（`done` 地图 / `draft` 草稿 / `error` 失败）、`mapId`、中文 `error` 或 `warning`、`time`；另存 links.txt 指纹，重启后文件没变也不会自动重试错误行。成功/失败在聊天栏通知在线管理员（`AdminMode.active` 或 `AdminMode.listed`，不在线的管理员进管理员菜单看状态和原因），同时记中文日志。
- **按内容识别格式**（不看扩展名）：
  - JSON（`{` 开头）→ 跑酷地图 JSON：**必须**带合法的 `palette`、`layers`、`start` 和 `finish`，缺了或起终点越界直接报格式错误（不会变成草稿）；校验后直接导入，id 冲突自动改成 `<id>_2`、`_3`…（同时改 JSON 里的 id），存 `plugins/MiniWorld/parkour/maps/<id>.json`，立刻出现在 `/parkour list`、可直接玩（不用重启）；链接里写的名字/难度覆盖 JSON 里的。外部 JSON 只校验起终点/检查点坐标在地图范围内，**不校验站立姿势**（脚下空气、下面实心、头顶空气），站得不合适要到编辑器里改。JSON 里的危险方块/液体/含水状态按下面规则清掉并给警告。JSON 字段类型不对（数字字段写成字符串等）报「JSON 字段格式不对」。
  - gzip NBT：Sponge v3（根 `Schematic` 或根 `Version=3` + `Blocks` 的 `Palette`/`Data`）、Sponge v2（根 `Version=2` + `Palette`/`BlockData`）、原版结构 `.nbt`（`size` + `palette`/`palettes` + `blocks`）、Litematica `.litematic`（`Regions` + `MinecraftDataVersion`/`Metadata`；位打包按 `bits = max(2, ceil(log2(palette 大小)))` 跨 long 小端读，多个区域按最小包围盒合并，支持负 `Size`）。
  - 其它：旧版 MCEdit `.schematic`、zip/整张世界、网页 HTML、坏 JSON、坏 NBT 等都给出中文原因，不崩溃；解压有 32 MiB 流式上限防压缩炸弹，NBT/体积有上限防超大分配。非法 `Content-Length` 报「下载失败：Content-Length 响应头格式不对」；异步未预期异常只给玩家「处理文件时出错（看服务器日志）」，堆栈写服务器日志，不把 `java.lang...` 类名发给玩家。
- **转换与方块状态**：统一转成跑酷地图 JSON：裁掉四周空边界（最小角移到 0），**再在顶部补一整层空气**（转换后高度 = 最高方块高度 + 1；原始高度已到 200 层（`MAX_SY`）时报「地图太高：最高方块已到第 200 层，顶部需要留一层空气，最高只能 199 层」，这样单层 1 格高平图也能在顶层设起点/终点）。palette 支持带状态方块字符串（如 `minecraft:oak_stairs[facing=east,half=bottom]`），用主线程 `Bukkit.createBlockData` 校验/创建，老的没写 `minecraft:` 的写法兼容补前缀。palette 字符从 BMP 非代理码点里分配（先 ASCII 33–126 去掉 `.`，再选其它可用字符），每个都是单个 Java `char` 且能写进 JSON；字符不够报「方块种类太多，无法分配字符」。Sponge varint 最多 5 个字节（`shift >= 35` 前拒绝），畸形数据报「方块数据损坏（数字太长）」；Litematica 的 `Position`/`Size` 用 `long` 读取，带坐标 ±3000 万、单区域/总体积 800 万上限检查，极端负数尺寸报中文「尺寸不合法/太大」，不会 `NegativeArraySizeException`/越界。`ParkourMap.parse` 严格校验：无效/未知方块列前 5 个报「不支持的方块：…」，不会静默留洞；超过 120×200×120 报「地图太大：sx×sy×sz，最大只能 120×200×120」；非空气方块超过 200000 报「方块太多：超过 200000 个」。梯子朝向/脚手架底部的自动修正只对 palette 里**没写**显式状态的条目做，写了 `[...]` 的保留原状态。内置 20 张地图全部通过同一套严格校验（原先 3 张图里误写的 `minecraft:blackstone_bricks` 已改为真实方块 `minecraft:polished_blackstone_bricks`）。
- **危险/不受信方块**：`structure_void` 变空气（不警告）；命令方块/连锁/循环命令方块、结构方块、拼图、刷怪笼、试炼刷怪笼、宝库、移动活塞、活塞、TNT、重生锚、末影水晶、发射器/投掷器、传送门、火等机构/爆炸物/刷怪方块转成空气并计数警告（「已移除 N 个危险/液体方块（tnt×1、…）」）；水/熔岩/流动水/流动熔岩/气泡柱转成空气并警告；`waterlogged=true` 去掉含水状态并计「已清除 M 处含水状态」。箱子/告示牌等只保留方块状态，方块实体数据（箱子物品、告示牌文字、NBT 里的 entities/block_entities）全部丢弃。
- **草稿（方块文件）**：id 为 `imp_<sha256(链接)前 8 位十六进制>`（冲突加 `_2`…），名字/难度取链接行或默认值，存 `plugins/MiniWorld/parkour/drafts/<id>.json`（元数据、palette、layers、sourceUrl、format、warning、origin，start/checkpoints/finish 可为空，spawn_yaw）。草稿对玩家完全不可见（菜单、`/parkour list/play/race/info/top/coords/pb` 都看不到）。下载后自动按现有 `freeOrigin` 在跑酷世界选一个网格原点、先清空自己包围盒再放方块，原点立刻写进 `parkour-placed.yml`（已有原点永不挪动）；`parkour/` 世界被删重建后启动时会把草稿重放到各自原点。起点/检查点/终点和撤销历史每改一次就写回草稿文件，重启不丢。
- **管理员设置起终点（编辑器）**：管理员菜单 → `世界` 标签 → 「跑酷地图…」按钮（槽 16）打开「跑酷地图管理」箱子界面：列出草稿（点进去可「开始设置起终点」/「取消导入」二次确认）、已导入的完成地图（「重新设置起终点」/「删除地图」二次确认；内置地图不列出）、每行链接状态和失败原因（可重试的失败行点一下重试）、底部「重新检查链接文件」按钮。普通玩家看不到（`AdminMode.active` 才打开）。
  - 进入编辑：`/parkour mapedit <草稿id 或 导入地图id>` 或 GUI 按钮。先校验目标存在、没被别的管理员编辑、权限够，再结束自己之前的编辑；管理员若正在玩这张/别的跑酷地图，先退出跑酷回到玩之前的位置，再记下编辑前的位置/模式/飞行状态/快捷栏 0–5 格物品和当前选中的快捷栏槽位；随后确保草稿已摆放并传送到地图中间上方。编辑期间保持冒险模式、允许临时飞行（不能破坏/放置），tick 的禁飞/掉虚空送回逻辑跳过正在编辑的管理员，其它跑酷限制照常。离开跑酷世界、下线、关闭管理模式、插件停用都会安全退出并恢复模式/飞行/快捷栏 0–5 格和选中槽位；在线退出（保存、取消、关闭管理模式等）会传回编辑前位置（先退出跑酷，所以是玩跑酷之前的位置）。**下线退出**不传送，只恢复模式/飞行/物品栏；下次进服仍按原有规则（跑酷世界没有会话和下线返回记录就送回主世界出生点，冒险改生存）。草稿保留。
  - 快捷栏 0–5 格替换成中文命名物品：0 绿染料「设起点（右键脚下）」、1 黄染料「加检查点（右键脚下）」、2 橙染料「设终点（右键脚下）」、3 书「撤销上一个」、4 绿宝石「保存地图」、5 屏障「取消导入」（编辑已导入地图时是「取消编辑」）。对着脚下右键：取脚所在方块坐标减原点为局部坐标，必须在 `0..sx-1 / 0..sy-1 / 0..sz-1` 内、脚下那格是空气、下面一格是实心方块、头顶那格是空气（头部超出地图高度算空气），否则中文报错。设起点同时记下当前 yaw 作为 `spawn_yaw`；检查点按顺序追加；撤销是栈式，撤销最近一次起点/检查点/终点（撤销起点会恢复上一个起点和朝向）。
  - 保存要求起点和终点都设好；校验后写 `plugins/MiniWorld/parkour/maps/<id>.json`，立刻加入内存地图可玩（不用重启）；新草稿保存会删草稿文件并把对应链接状态改成 done，已有导入地图「重新设置起终点」保存会保留原 `tags`/`description`/`time_limit` 并立刻替换内存地图；都保留方块和原点、重建粒子标记、结束编辑恢复管理员状态，中文提示成功。取消导入要确认（`jh ok` 或箱子确认框）：清空自己包围盒内方块、删原点（`origins`/`placedNow`/写回 `parkour-placed.yml`）、删草稿文件、把对应链接状态改成 error「草稿已取消（id）」；只结束正在编辑**这张草稿**的管理员，不踢正在编辑别的图的管理员。删除已导入地图：**先删地图文件**（删文件失败直接返回，不动世界/原点/内存/记录/标记），成功后再清空包围盒、删原点/内存地图/成绩记录、重建标记，并把对应链接状态改成 error「地图已删除（id）」；有人正在玩这张图（单人/练习/竞速会话或竞速房）时拒绝；内置地图不能编辑或删除。
- **管理员备用命令**（都要求 `AdminMode.active`；控制台带 `jianghu.admin` 也能用 `linkscan`/`mapretry`/`mapdelete`，`mapedit`/`mapset`/`mapsave`/`mapcancel` 仍要求游戏内玩家；普通玩家被拒绝并提示先开管理模式；普通 `/parkour` 命令行为不变）：
  | 命令 | 作用 |
  |---|---|
  | `/parkour linkscan`（`扫描链接`） | 立刻重扫 links.txt 并重试失败行 |
  | `/parkour mapretry <行号 或 链接>`（`重试链接`） | 重试某一行失败链接 |
  | `/parkour mapedit <id>`（`编辑地图`） | 进入草稿/导入地图起终点编辑 |
  | `/parkour mapset start\|cp\|finish`（`设置标记`） | 在当前脚下设起点/检查点/终点 |
  | `/parkour mapsave`（`保存地图`） | 保存编辑中的地图 |
  | `/parkour mapcancel [confirm]`（`取消导入`） | 取消导入草稿（不带 confirm 会先询问） |
  | `/parkour mapdelete <地图id>`（`删除地图`） | 删除已导入地图（命令直接执行；GUI 会先确认） |
- **数据文件**：`plugins/MiniWorld/parkour/links.txt`、`links-state.yml`、`maps/<id>.json`、`drafts/<id>.json`（都原子写 `.tmp`）；原点仍在 `plugins/MiniWorld/parkour-placed.yml`。导入的地图只存在服务器数据目录，不进公开仓库；**只导入自己做的或有授权的地图**，不要导入别人的版权地图。

### 数据与代码

- 数据：`plugins/MiniWorld/parkour.yml`（`players.<uuid>.name`、`players.<uuid>.maps.<地图id>.best` 毫秒、`.finishes` 通关次数；在跑酷里下线时另记 `players.<uuid>.return.loc/mode` 供重进时送回）；`plugins/MiniWorld/parkour-placed.yml`（地图 id → `"x,y,z"` 摆放原点）；`plugins/MiniWorld/parkour/` 下的 `links.txt`、`links-state.yml`、`maps/`、`drafts/`（链接导入，见上）。这些文件都先写同目录 `.tmp` 再原子替换。**不使用 PDC**；`config.yml` 里没有跑酷配置项。
- 代码：`ParkourManager`（世界、摆放、粒子、会话、计时、检查点、竞速、命令、菜单、事件）、`ParkourMap`（地图 JSON 解析；`ParkourMap.parse` 严格校验 `palette` 方块可用 `Bukkit.createBlockData` 创建、`size` 上限 120×200×120、非空气方块数上限 200000、`layers` 层数/行数/行长、起点/检查点/终点在地图范围内，不合格抛异常由 `loadMaps` 跳过并记日志；jar 内置地图和外部导入地图走同一套严格校验；外部导入同名 `id` 跳过；重复 `id` 只保留按文件名排序的第一张）、`ParkourFormats`（链接文件格式识别、Sponge v2/v3/原版结构/Litematica 解码、危险方块清理、裁剪、调色板/JSON 生成）、`ParkourNbt`（带解压上限的最小 NBT 读取）、`ParkourImporter`（links.txt 扫描/下载/状态/草稿/链接状态列表）、`ParkourEditor`（编辑起终点、快捷栏、撤销、保存/取消/删除地图）；地图生成与校验 `scripts/gen_parkour_maps.py`；测试剧本 `33-parkour`、`35-parkour-import`。详见 docs/03。

---

## 24. 建筑魔杖

- 商店道具（**不是月相道具**，不掉落）：`build_wand`，商店分类「工具功能」，1 个 100 金币，Lv0 可买。底层物品仍是火焰棒，资源包里是自绘的 16×16 魔杖贴图（`scripts/gen_item_looks.py` 的 `draw("build_wand")`，CC0，`handheld` 模型），用 `custom_model_data` 换成魔杖外观；没装资源包仍是原版火焰棒。网页商店或游戏内 `/shop` 购买，箱子商店用火焰棒图标显示；管理员 `/jh give <玩家> build_wand [数量]`（需开管理模式）也能拿到。
- 用法（选两个角铺面）：右键实心方块的面选**两个斜对角**，落点是点击方块面外侧相邻的那一格。第一次点提示「已选第一个角，再右键另一个角」，并记下先点方块的材质；第二次点后把两个落点确定的平面自动铺满（水平面如地面、竖直面如墙、同轴直线均可），材质用先点的那种方块。只替换空气/液体，不覆盖已有方块；已有方块和领地拒绝的格子跳过；右键空气不处理。
- 限制：一次最多 **64 块**（按所选矩形格数算，含已有方块），超过提示「这个面有 N 块，最多一次 64 块」；两个角要在同一世界、同一平面（共享至少一个坐标）且不能是同一位置，否则提示；待选 30 秒过期。黑名单/重力/非实心方块不能铺（提示「这个方块不能用魔杖铺」），技术方块和破坏性方块（末地传送门、基岩、命令方块、TNT、龙蛋等）与原来一致。
- 生存模式需要背包里有同种方块（没有提示「背包里没有这种方块」），按实际放置数量扣背包，不够就铺到用完为止；创造模式不需要也不消耗背包方块。所有格都放不了时提示「这个面没有能放的位置」，不扣背包并重置冷却；成功提示「已放置 N 块」。
- 每个放置位置都发模拟 `BlockPlaceEvent` 走领地和放置权限检查。冷却 0.5 秒。
- 代码：`BuildWand`（`MoonPowers.onUse` 分派）；购买走 `give` 事件（物品 `build_wand`），`JiangHu.give` 优先识别 `MoonItems.DEFS` 并调用 `MoonItems.give`。
- 测试剧本：`34-build-wand`（见 docs/10）。

---

## 25. 传闻奇遇（绿宝石传闻纸条与主世界小营地）

- **一句话玩法**：花背包里的绿宝石向行商买一张「传闻纸条」，上面不写精确坐标，只告诉你离某处野外营地的大致方向、距离区间和你该往哪边转；按线索翻山越岭找到主世界的小营地，打开原版箱子/木桶拿补给、读「行商手札」残页故事和纪念铜铃。
- **传闻纸条**：
  - 物品外观：原版纸（`Material.PAPER`），名称「传闻纸条 · 区域提示」类命名并带编号，最大堆叠 1，PDC `miniworld:rumor_note`（另存 `miniworld:rumor_note_camp` 营地 id 与 `miniworld:rumor_note_world`，**不存精确坐标**；读纸条按 id 查内存 `camps`，找不到时提示纸条已过时且不消耗，旧版 `rumor_note_pos` 仅兼容读取），Lore 写着「自出生点往「X」方向…」「右键纸条查看以你当前位置为准的路线」等提示（Lore 方向是相对**出生点**的大致方位，聊天里的实时线索才是相对**你当前站位**算的，更准）。
  - **哪里买**（价格默认 `rumors.price-emeralds` = **2 颗绿宝石物品**，自动从背包扣绿宝石，**不是网页金币**；先检查冷却/每日限购/绿宝石数量，绿宝石不够直接拒绝，不会先选址或生成营地；出生点方向提示固定按主世界出生点算）：
    1. 主菜单「传闻奇遇」→「购买传闻纸条」（原生 Dialog 与箱子页都有，`/menu rumor` 也可直达）；页里还有「阅读背包里的传闻纸条」按钮，不用翻背包右键也能读。
    2. 文化村庄 → 行商：行商箱子页固定 **slot 48**「传闻纸条（绿宝石×N）」（不动上面行商特产随机货架，特产库存/限购/价格完全照旧）；新版客户端行商原生 Dialog 页在「购买特产」后也有同名固定按钮。
    3. 命令 `/jh rumor buy`。
  - **限购与防坑规则**（`rumors:` 段可配）：
    - 每人每天最多买 `rumors.daily-buy-limit`（默认 4）张（按北京时间 0 点跨日重置）。
    - 防连点冷却 0.8 秒；**包里已经有全部未搜刮营地对应的纸条时，不再扣绿宝石也不发重复纸条**（直接提示你都已经各有一张了，先把没搜的找了再来买）。
    - 购买时优先从离你最近的 3 处未搜刮营地中挑一处**你背包里还没有对应纸条**的发给你；若整个服务器当前**一处未搜刮营地都没有**（全被搜完了），购买时会现场尝试在主世界生成一处新营地再给你线索（若实在找不到合适地形则不扣绿宝石并说明）。
  - **怎么看线索**：主手拿着纸条右键（或在「传闻奇遇」菜单点阅读）：聊天与动作栏给出 `传闻线索 (camp-N)：往 <八方位> 走，距离大约 X～Y 格（…；请往右转约 N°）`（主手或副手右键均可；右键箱子等可交互方块不拦截）（方向以**你当前坐标和当前朝向**计算：八方位正北/东北/正东/东南/正南/西南/正西/西北；距离按 50 格宽区间取整，64 格内提示非常近；转向角按你当前视角差四舍五入到 5° 整数倍，偏角 ≤20° 提示直走）。**绝不打印精确坐标**；若那处营地已经被人开过补给箱，线索末尾会提示「那处营地已经被人翻过，补给多半没了，换个传闻再试试吧」，并同步更新手上纸条 Lore 的「当前离你」提示行；若对应营地记录已被清理或主箱已损坏，提示「纸条已过时」并说明去找行商再买（纸条不消耗）。
- **主世界小营地奇遇**（配置 `rumors:`）：
  - **刷新节奏**：默认 `auto-spawn-enabled: true`、`auto-spawn-interval-hours: 36`（约 1.5 个现实日刷一批）、`first-spawn-delay-minutes: 15`（开服后首刷延迟 15 分钟），每批刷 1～2 处，全服未搜刮营地总数不超过 `max-active-camps`（默认 4）。后台每 20 秒只比对一次时间戳（平时 O(1)，基本零开销）；刷的时候随机围绕在线主世界玩家外围 `min-distance`（默认 450）～`max-distance`（默认 1050）格选址（玩家离刷新环太远也不会把营地永远刷在人够不到的地方——放在主世界玩家环带附近方便骑马去探索），只从**已加载区块**里选址（`allowNewChunks=false` 不生成也不加载新区块），随机候选点对齐到单个区块内；32 次都找不到才允许兜底生成，且每次 `spawnCamp` 最多生成 1 个新区块（强制 `spawnat` 最多 4 个），`getHighestBlockAt` 只在已加载区块上调用。`rumors.enabled: false` 时菜单/命令/购买/定时刷新都不执行并给出提示。
  - **选址保护**：避开任何玩家领地（整个营地占地含 1 格边距按 2 格网格逐点查 GriefPrevention `claimState`，反射异常保守视为领地内并告警一次）、文化村庄保护范围外 `village-safe-radius`（默认 96 格缓冲）、世界出生点 `spawn-safe-radius`（默认 96 格）、其他已存在营地 `min-camp-spacing`（默认 180 格）、世界边界（余量 24 格）。地形采样地面高度用 `HeightMap.MOTION_BLOCKING_NO_LEAVES`，只接受自然地表（草方块/泥土/沙子/沙砾/石头/泥土类，排除水、岩浆、冰、树干树叶和过高建筑），9 点采样最大高差不超过 `max-slope`（默认 3 格）的平缓地才搭营地。搭营地只覆盖空气/可替换方块/树叶、关闭物理更新（`setBlockData(..., false)`），不拆实心山体、不填水塘。营地占地内有已有容器或人工方块/建筑直接拒绝；主奖励箱和食物木桶只放**全新容器**，绝不复用玩家已有的箱子/木桶；装填前确认容器为空，`addItem` 失败会写日志告警。
  - **三种营地随机出**：
    - 流浪商队驿站：白羊毛顶篷货车（橡木围栏车轮、箱座）、橙色羊毛摊棚、燃烧营火与原木凳、干草堆、路灯和主奖励箱，食物木桶在旁。
    - 猎户歇脚点：棕色羊毛 A 字帐篷、制箭台、营火与原木凳、晒架装饰、奖励箱与食物桶。
    - 古哨站残迹：苔石/圆石半塌矮墙缺口、风化木瞭望台残柱与半塌木台、地面主奖励箱、熄灭的营火遗迹和食物桶。
  - **奖励（生成时直接放进原版箱子和木桶里，玩家自己到现场开箱拿）**：
    - 主奖励箱：随机 1 本安全池附魔书（经验修补、冰霜行者、水下呼吸、深海探索者、保护、锋利、力量、效率、时运、抢夺、无限、火矢等 12 种池随机，不超原版最高等级）、绿宝石 2～5、钻石 1～3、金苹果 ×1、铁锭 4～8，概率附赠鞍（55%）和指南针（45%）；另放 1 本可读的两页故事书 **「行商手札 · 残页（一）～（五）」**（讲远行商队一路走来的原创短篇，5 篇连起来是一个完整小故事；按营地序号 `(seq-1)%5` 发放——连续探索 5 处不同营地恰好能集齐五篇不同的残页，之后循环）和 1 个纪念品 **「商队铜铃」**（原版钟，可作装饰收藏品）。
    - 食物木桶：面包、熟牛肉、苹果（50% 多 1 颗绿宝石）。
  - **营地永不自动拆方块**：建好的营地地形方块**永不做过期清除**，不会过一段时间把方块拆了（也绝不误伤后来在这块地上盖房子的玩家）。开箱状态持久化在 `plugins/MiniWorld/rumors.yml`（原子写入 `.tmp` 再替换，不留临时文件）：首次有人打开主奖励箱时触发 `InventoryOpenEvent` 标记 `looted: true`（所有人读对应纸条都会知道这里被翻过了；只有主奖励箱算，打开食物木桶不算）。`tickWithMode` 每轮低频清理记录（不依赖自动刷新成功）：超过 `track-days`（默认 21 天）的营地不论是否搜刮都从 `rumors.yml` 剪掉；区块已加载时检测到主奖励箱被拆/消失也剪掉；非当日的 `buyers` 记录同步清理。世界方块仍原样留在那里当风景/遗迹，被清理记录对应的旧纸条会提示已过时。
  - **命令与管理**：`/jh rumor`（玩家默认打开传闻奇遇页；`/menu rumor` 同效）。管理员（管理模式）/控制台：`/jh rumor buy`（自己买）、`/jh rumor spawn <数量>`（立即随机生成 N 处营地）、`/jh rumor spawnat <x> <z> [0|1|2]`（在指定 x/z 按规则选址生成，kind 0 商队驿站 / 1 猎户歇脚点 / 2 古哨站残迹，省略随机；选址不符合规则会拒绝并说明，不硬搭）。
  - **代码与测试**：`RumorManager`（配置现读、周期调度、选址与搭建、容器索引与 `InventoryOpenEvent` 开箱标记、故事书与残页生成、纸条线索计算与 Lore 刷新、命令、原子存档），配置在 `config.yml` 顶层 `rumors:`；测试剧本 `37-rumor-expedition`（见 docs/10）。
---

## 26. 口渴值与理智值

- 模块 `Vitals`，`vitals.enabled` 默认开启；只对**生存/冒险模式**在线玩家生效，创造/旁观不掉口渴、不受口渴伤害、不触发头晕、不累计清醒时间；`vitals.enabled: false` 关闭口渴/理智的扣减、效果与 HUD 两行（死亡保留饥饿仍生效）。数值范围默认 0–100（`vitals.thirst.max`、`vitals.sanity.max`）。
- **口渴值**：生存/冒险在线每 60 秒 -1（`vitals.thirst.decay-interval-seconds` / `decay-amount`）。三种喝水方式，共用 1.5 秒冷却（`vitals.thirst.drink-cooldown-seconds`，冷却中提示「刚喝过水」并取消）：
  - 喝水瓶：走原版饮用事件，+30（`water-bottle-restore`）。
  - 水桶：右键空气或右键水源方块喝水（+40，`water-bucket-restore`），喝完整桶变空桶、不放出水；右键固体方块照常放水（不破坏原有玩法）。
  - 水边空手右键水源方块（5 格内，主手空）：+15（`water-edge-restore`），不消耗方块、不产生水桶、水保持不变。
  - 口渴已满（≥ 上限）时三种方式都不恢复，提示「你现在不渴，不用喝水」，水瓶/水桶都不消耗、水桶不变成空桶。
  - 口渴为 0 后每 4 秒扣 1 点血（`empty-damage-amount=1.0` / `empty-damage-interval-seconds=4`），喝水恢复后停止；这次自伤不扣理智。
- **理智值**：生存/冒险在线持续累计连续清醒时间；超过 2 小时（`awake-hours-threshold`）后每 60 秒理智 -1（`awake-decay-interval-seconds` / `awake-decay-amount`）。每次**实际**受伤理智 -4（`damage-loss`），2 秒冷却内连续受伤只算一次（`damage-cooldown-seconds`）；被取消/0 伤害、创造/旁观、领地预检等 `MoonItems.checking` 期间、口渴自伤都不扣。自然回血（仅 `REGEN`/`SATIATED`）在理智低于阈值时乘 0.5（`regen-multiplier`），不影响吃食物/药水/魔法/插件回血；同样尊重 `MoonItems.checking`。
- **头晕**：理智低于 30（`low-threshold`，严格小于）时每秒刷新反胃 I + 缓慢 I（默认 `nausea-amplifier=0`、`slowness-amplifier=0`，每次 2 秒，自动淡出画面），并发送一次聊天提示「你觉得头晕目眩，得找张床睡一觉了」；已有同级/更强同名药水效果时不覆盖，恢复后不手动删除、让效果自然过期。
- **睡觉**：`PlayerBedEnterEvent` 被月相/暮色等取消时不算睡觉。真正睡过一晚（夜晚跳夜）只对当时 `isSleeping()` 的在线玩家生效：理智 +100（默认回满，`sanity.restore-on-sleep`）、口渴 +20（`thirst.restore-on-sleep`）、清醒时间清零；被取消睡眠的玩家和服务器里其他没睡的玩家不变。监听 `ClockTimeSkipEvent`（Paper 26.3 默认发父类事件）且 `skipReason == NIGHT_SKIP`。
- **持久化**：状态缓存在内存，玩家 PDC 存 `miniworld:thirst`、`miniworld:sanity`、`miniworld:awake_seconds`（DOUBLE），进服读取，退出/关服/定时写回，不每 tick 读写 PDC。
- **HUD**：在屏幕右侧记分板末尾追加两行「口渴」「理智」，每行 10 个图标 + 数值（先满后空）。装了资源包（`LookPack.has`）用独立字体 `jianghu:hud` 的 4 个自绘 16×16 图标（`\uE100` 口渴满、`\uE101` 口渴空、`\uE102` 理智满、`\uE103` 理智空）；没装/拒绝资源包或包未加载时显示纯文字 `口渴 60/100`、`理智 72/100`，不发送私有区字形。网页缓存为空时侧边栏照常显示「正在同步网页数据…」和这两行。
- 状态命令（备用）：`/jh vitals`（别名 `/jh 口渴`、`/jh 理智`）显示当前口渴/理智、已连续清醒小时和喝水提示。

---

## 27. 匠造台（仿匠魂的工具锻造）

- 入口：命令 `/zao`（别名 `/匠造`）；主菜单「匠造台」（原生 Dialog 主菜单按钮，提示「用材料做部件，拼出自己属性的镐、剑、斧、锹」，点击转 `ToolForge.openHome`；箱子主菜单槽 45 匠造台图标，老客户端/机器人回退同效）。箱子 3 行「匠造台」主页：槽 11「做部件」、槽 13「组装工具」、槽 15「材料图鉴」、槽 22「返回主菜单」。
- **材料**（7 种，做部件/组装都从背包扣对应物品，不认来源）：
  | id | 名称 | 背包里算什么 | 耐久 | 挖掘 | 攻击 | 采集等级 | 耐久倍率 | 速度倍率 | 攻击倍率 | 特性 |
  |---|---|---|---|---|---|---|---|---|---|---|
  | `wood` | 木头 | 任意木板（`Tag.PLANKS`） | 30 | 1.0 | 2.0 | 1 | 1.0 | 1.0 | 1.0 | — |
  | `stone` | 石头 | 圆石、深板岩圆石或黑石 | 65 | 2.0 | 2.5 | 2 | 1.0 | 1.0 | 1.0 | — |
  | `copper` | 铜 | 铜锭 | 95 | 2.5 | 2.5 | 2 | 1.0 | 1.0 | 1.0 | — |
  | `iron` | 铁 | 铁锭 | 125 | 3.0 | 3.0 | 3 | 1.0 | 1.0 | 1.0 | 加固 I |
  | `gold` | 金 | 金锭 | 40 | 4.0 | 3.0 | 2 | 0.5 | 1.45 | 1.0 | — |
  | `diamond` | 钻石 | 钻石 | 780 | 4.0 | 3.5 | 4 | 1.0 | 1.0 | 1.0 | — |
  | `netherite` | 下界合金 | 下界合金锭 | 1015 | 4.5 | 4.0 | 4 | 1.0 | 1.0 | 1.0 | 防火 |
- **部件**（6 种，底座 `PHANTOM_MEMBRANE` 幻翼膜，外观 `tinkers_part_<part>_<mat>`，lore 写用途、材料数值和特性，PDC `tinkers_part`/`tinkers_mat`）：镐头 ×3、剑刃 ×2、斧头 ×3、锹头 ×1、手柄 ×1、绑定结 ×1（做一件消耗对应材料这么多格）。「做部件」页 6 行（每行一个部件）× 7 列（每种材料）：格子写「材料：X ×N（背包有 M）」，够了写「点击制作」，不够写「材料不够：需要 X ×N（还差 D）」且点下去只发红色聊天提示、不扣材料；做成后提示「已做出 铁镐头」并留在本页刷新数量。「材料图鉴」页列出 7 种材料的背包物品、数值、倍率、特性。
- **组装工具**：主页「组装工具」→ 选工具（镐/剑/斧/锹）→ 选头部件 → 选手柄 → 选绑定结（每页 7 种材料，背包里有的写「背包里有 N 个 / 点击选择」；没有的灰掉，点了提示「背包里没有 XX，先去「做部件」做一个」）→ 确认页（槽 4 成品预览、槽 11/12/13 三件部件、槽 20「确认组装」、槽 22「重新选」、槽 24「取消」）。确认时重新查背包并各扣 1 件；缺了提示「缺少部件：…，请重新选」并清掉选择回组装页；成功提示「已组装：铁镐（铁镐头 · 木手柄 · 铁绑定结）」（背包满掉脚下，末尾加「背包满了，工具掉在脚下」）并回主页。选择存在内存 `Map<UUID,Sel>`，打开主页/组装页、取消、下线都会清掉。
- **工具物品**：底座按头部材料取原版工具（木 `WOODEN_*`、石 `STONE_*`、铜 `COPPER_*`、铁 `IRON_*`、金 `GOLDEN_*`、钻石 `DIAMOND_*`、下界合金 `NETHERITE_*`），名称如「铁镐」「下界合金镐」；PDC `tinkers_tool`、`tinkers_head`、`tinkers_handle`、`tinkers_binding`；外观 `tinkers_tool_<tool>_<head>_<handle>`（资源包按工具、头材料、柄材料三层贴图拼，绑定结不上贴图）。用 Paper 数据组件写：`MAX_DAMAGE`（计算耐久）；`ATTRIBUTE_MODIFIERS`（主手 `minecraft:base_attack_damage` = 攻击伤害−1.0、`minecraft:base_attack_speed` = 攻击速度−4.0）；`TOOL`（镐/斧/锹把所有 speed 非 null 的规则改成计算挖掘速度，保留方块集合、掉落条件和 null 规则；剑保留原版规则不重写）；防火时 `ItemMeta.setFireResistant(true)`；最后用 `TOOLTIP_DISPLAY` 隐藏 `attribute_modifiers`，避免原版属性行和 lore 重复。采集等级取决于底座原版层级。lore：部件组合行、`耐久 X · 挖掘速度 Y`（剑只写 `耐久 X`）、`攻击伤害 A · 攻击速度 S`、有加固/防火时加「强化：加固 I」「强化：防火」。
- **公式**（head 头 / handle 柄 / binding 绑定结三件）：
  - 耐久 = floor(floor((头.耐久 + 0.5×柄.耐久 + 0.5×结.耐久) × (三件耐久倍率之和 ÷ 3)) × 1.25^加固级数)，至少 1（例：铁镐头 + 木手柄 + 铁绑定结 = floor(202.5)=202，加固 I ×1.25 = 252）。
  - 挖掘速度 = (头.挖掘 + 0.5×柄.挖掘 + 0.5×结.挖掘) × (三件速度倍率之和 ÷ 3)。
  - 攻击伤害（总伤害，含基础 1）= 工具攻击倍率 × (头.攻击 + 0.5×柄.攻击 + 0.5×结.攻击) × (三件攻击倍率之和 ÷ 3)。
  - 攻击速度 = 工具固定值。
  - 强化只取三件里**不重复的**材料特性：`iron` → 加固 I（每级耐久 ×1.25）、`netherite` → 防火；同一种材料出现多件只算一次。
- **工具倍率**：
  | 工具 | id | 头部件 | 攻击倍率 | 攻击速度 | 说明 |
  |---|---|---|---|---|---|
  | 镐 | `pickaxe` | 镐头 | 0.75 | 1.2 | 挖掘工具，重写 TOOL 速度 |
  | 剑 | `sword` | 剑刃 | 1.0 | 1.6 | 不重写 TOOL（保留原版蛛网规则） |
  | 斧 | `axe` | 斧头 | 1.25 | 0.9 | 挖掘工具，重写 TOOL 速度 |
  | 锹 | `shovel` | 锹头 | 0.75 | 1.0 | 挖掘工具，重写 TOOL 速度 |
- **界面**：箱子界面用自建 `InventoryHolder`；`InventoryClickEvent`/`InventoryDragEvent` 全部取消；灰色玻璃板补底；文字灰色、非斜体，中文朴素；数值 `%.1f`（3.75 显示 3.8）。
- **数据与代码**：没有新存档文件，工具/部件的信息全在物品 PDC 和数据组件里，重启不丢。材料表、部件消耗、工具倍率在 `ToolForge.java` 顶部（`MATS`/`PARTS`/`TOOLS`）；入口在 `DialogMenus.openMain`（匠造台按钮）、`MenuGui.open`（槽 45）和 `JiangHu` 命令 `zao`；测试探针 `/uitest tinkers hand|open|givepart|givetool`。测试剧本 `39-tinkers`；资源包 `10-resource-pack`；full 截图 `12-client-screens`（`c049-tinkers-items`、`c05b-tinkers-home`、`c05c-tinkers-parts`、`c05d-tinkers-assemble`）；主菜单按钮 `18-dialog-menus`。改图标要同步 `scripts/tinkers_looks.py` 并重跑 `scripts/gen_item_looks.py`（见 docs/04 第 10.9 节）。

## 28. 村公所（收集包、出货箱、每日求助）

- **入口**：命令 `/cun`（别名 `/村公所`）；主菜单「村公所」（原生 Dialog 主菜单按钮，绿色，提示「收集包、出货箱和村长的每日求助」，点击转 `VillageHall.openHome`；旧客户端/机器人箱子主菜单槽 46，讲台图标）。
- **主页**（3 行箱子，标题「村公所」）：槽 4 红色郁金香显示「村长的好感：X / 10（称谓）」；槽 11 箱子「收集包」（lore 含「已完成 X/5 包」）；槽 13 箱子「出货箱」（lore 含「今日已收购 X / 10 金币」）；槽 15 纸「每日求助」；槽 22 箭头「返回主菜单」。全部用原版物品图标和中文文字，不新增资源包文件。
- **收集包**（每人独立进度，列表页槽 11~15 五包，详情页槽 10~13 四项需求）：
  | id | 名称 | 图标 | 需求（每项单独提交） | 奖励 |
  |---|---|---|---|---|
  | `farmer` | 农夫包 | WHEAT | 小麦 ×16、胡萝卜 ×16、马铃薯 ×16、南瓜 ×8 | 20 金币 |
  | `fisher` | 渔夫包 | COD | 鳕鱼 ×4、鲑鱼 ×4、河豚 ×2、热带鱼 ×2 | 25 金币 |
  | `miner` | 矿工包 | IRON_PICKAXE | 煤炭 ×16、铁锭 ×8、金锭 ×4、红石 ×16 | 25 金币 |
  | `forager` | 采集包 | APPLE | 橡木原木 ×16、苹果 ×8、甜浆果 ×16、红蘑菇 ×4 | 15 金币 |
  | `cook` | 厨师包 | CAKE | 面包 ×4、曲奇 ×8、烤马铃薯 ×4、南瓜派 ×2 | 25 金币 |
  - 每项提交只按 Material 数背包里的材料（不认来源/PDC）：不够提示还差多少不扣东西；够了扣掉整项数量，记 `done`（键如 `farmer:wheat`）并刷新进度。4 项全部提交后该包完成（之后不能再交），好感 +1，发奖励金币，全服广播 `[村公所] 玩家名 完成了收集包「农夫包」`。
  - 已完成包再点需求只提示「这个收集包已经完成了」。
- **出货箱**（6 行箱子，标题「出货箱」）：槽 4 今日收购（今日已收购 X / 10 金币，每天 0 点刷新），20 项收购依次放在槽 10~16、19~25、28~34（剩一格灰玻璃），槽 49 返回。**每日上限 `SELL_DAILY_CAP = 10` 金币**，北京时间 0 点重置（`VillageManager.todayEpochDay()`）。
  | 材料 | 每份数量 | 每份金币 | 材料 | 每份数量 | 每份金币 |
  |---|---|---|---|---|---|
  | 小麦 | 16 | 1 | 鳕鱼 | 4 | 1 |
  | 胡萝卜 | 16 | 1 | 鲑鱼 | 4 | 1 |
  | 马铃薯 | 16 | 1 | 热带鱼 | 2 | 1 |
  | 甜菜根 | 16 | 1 | 河豚 | 2 | 1 |
  | 南瓜 | 8 | 1 | 面包 | 4 | 1 |
  | 西瓜（西瓜片） | 8 | 1 | 曲奇 | 8 | 1 |
  | 苹果 | 8 | 1 | 烤马铃薯 | 4 | 1 |
  | 甜浆果 | 16 | 1 | 南瓜派 | 2 | 2 |
  | 鸡蛋 | 8 | 1 | 蛋糕 | 1 | 2 |
  | 金胡萝卜 | 1 | 2 | 红蘑菇 | 4 | 1 |
  - 左键卖 1 份；Shift 点击卖 `min(背包够的份数, 剩余额度能买的份数)` 份；材料不够或额度不够给中文提示不扣东西。成功扣材料、`soldToday += 金币`、提示卖出数量和今日进度。
- **每日求助**（3 行箱子，标题「每日求助」）：池 8 项，按 `Math.floorMod(todayEpochDay(), 8)` 取当天项（全服一致，无随机状态）：小麦 8/2、胡萝卜 8/2、苹果 4/2、甜浆果 8/2、烤马铃薯 4/3、面包 4/3、鳕鱼 4/3、曲奇 4/3（材料/数量/金币）。每天每人一次，提交后 `helpDone=true`、好感 +1、发奖励金币；当天再点提示「今天已经帮过村长了，明天 0 点再来」。
- **好感**：0~10 上限；0「陌生」、1~2「面熟」、3~5「朋友」、6~8「好友」、9~10「挚友」。收集包完成和每日求助都调用 `addHeart(p, data, 1)`。好感满 10（`heart10` 未领）一次性回礼：50 金币 + 1 个金苹果（背包满掉脚下），提示「村长的好感满了（10 颗心）！收到回礼：50 金币和一个金苹果」。
- **数据文件**：`plugins/MiniWorld/villagehall.yml`（按玩家 UUID：`name`、`hearts`、`bundles`、`done`、`day`、`soldToday`、`helpDone`、`heart10`），读取容错（读不到/写坏按默认值），同目录 `.tmp` 原子替换；每次访问按北京时间 `todayEpochDay()` 跨天重置 `soldToday=0`/`helpDone=false`/`day=today`。**不使用 PDC**。
- **金币**：所有发币（收集包、出货箱、每日求助、10 心回礼）只调用 `plugin.villages.trades.grantCoins(...)`（持久化 pending + rid 幂等 + 异步回主线程），本地状态同步立即写盘；不自行发 HTTP。
- **代码**：`custom/jianghu/src/main/java/site/zefx/jianghu/VillageHall.java`（数值表在顶部常量/`BUNDLES`/`SELL_TABLE`/`HELP_POOL`），`JiangHu.villageHall`；物品中文名在 `VillageGui.label(Material)`。测试：`tests/scenarios/40-stardew.mjs`；调试命令 `/uitest stardew info|open|help|hearts|reset`。
