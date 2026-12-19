# 迷你世界 Minecraft 服一键部署

和朋友一起玩的 Paper 生存服。仓库里放着服务器需要的一切（插件清单、配置、自定义插件），
任何面板、任何服务商，粘贴一个启动脚本就能还原。

## 怎么用

1. 打开 [`start.sh`](start.sh)，复制全部内容
2. 粘贴到面板的「启动脚本」里，保存
3. 启动服务器

每次启动都会自动：拉取本仓库最新版 → 铺配置 → 安装/更新 Paper 和插件 → 开服。
世界存档和玩家数据不会被动。

## 日常操作

| 想做的事 | 怎么做 |
|---|---|
| 加 / 删插件 | 改 `plugins.txt`，提交；重启服务器 |
| 升级插件 | 什么都不用做。Actions 每天凌晨 4 点查最新稳定版，重启就用上 |
| 马上查新版本 | Actions → 更新插件版本 → Run workflow |
| 换游戏版本 | 改 `server.conf` 里的 `MC_VERSION`，提交（新版本插件可能还没适配） |
| 固定版本不升级 | `server.conf` 里 `AUTO_UPDATE=0` |
| 改境界名称、门槛、权限 | 改 `ranks.txt`，提交；重启生效 |
| 给玩家升级（桥接插件做好前） | 控制台 `lp user 玩家名 promote jianghu`，或 `lp user 玩家名 parent set lv05` |
| 改服务器简介 | 改 `properties.txt` 里的 `motd` |
| 改插件配置 | 把配置文件放进 `server/` 对应路径（每次启动覆盖），或 `server-init/`（只在没有时放一次） |

## 文件说明

| 文件 | 作用 |
|---|---|
| `start.sh` | 粘贴到面板的启动脚本，只负责拉仓库 |
| `deploy.sh` | 真正干活的脚本：铺配置、装插件、开服 |
| `server.conf` | 游戏版本、内存预留、是否自动升级 |
| `plugins.txt` | 插件清单（你改这个） |
| `plugins.lock` | 每个插件的具体版本和下载地址（Actions 自动生成，别手改） |
| `ranks.txt` | 40 级江湖境界：名称、颜色、专注门槛、每级权限 |
| `ranks.json` | 由 ranks.txt 生成，给桥接插件和网页用 |
| `properties.txt` | 强制写进 `server.properties` 的项 |
| `patches.txt` | 修补插件自动生成的配置（比如 LuckPerms 改成文本存储） |
| `server/` | 每次启动覆盖到服务器根目录的文件 |
| `server-init/` | 只在服务器上没有时才放的文件 |
| `custom/` | 自己写的插件，每个一个文件夹（Gradle 项目），Actions 自动编译 |
| `server/plugins/BetterModel/` | BetterModel 配置和暮色首领模型（`tw_naga/tw_lich/tw_hydra.bbmodel`），每次开服覆盖 |
| `scripts/gen_tw_models.py`、`scripts/gen_item_looks.py` | 生成首领模型和道具外观的脚本（见「资源包」） |

## 专注（网页计时 + 等级 + 金币商店）

- 网页：https://mc.zefx.site （番茄钟、境界进度、金币商城、排行榜）
- 游戏里：`/web` 拿登录链接，`/menu` 打开菜单（专注、商店、飞行券、管理员都在里面），`/shop` 商店，`/jh help` 看全部用法
- 管理员（`admins.txt`）平时是普通玩家：不是 OP，砍树、连锁挖矿、背包、领地、飞行、暮色世界等全按专注等级走。要管服时在菜单里点「管理模式」（MCGUI 菜单在「专注」那一排最后一格，箱子菜单在右下角拉杆；也可以 `/jh adminmode`），确认后成为 OP、出现「管理」栏，全服提示一次；关闭时撤 OP、切回生存、关掉不是等级给的飞行、清掉管理期间的药水效果和隐身/无敌。退出游戏、重启都会自动关。控制台 `deop` 之后不会被加回来。网页上的管理页不受影响（admins.txt 里的人一直是网页管理员）
- 专注每分钟 0.4 金币（25 分钟 = 10），每天第一个番茄双倍，连续 3/7/30 天再加 10%/20%/30%
- 每升一级送 等级×20 金币，以及 `ranks.txt` 里写的奖励
- 商品和价格在 `shop.txt`，境界在 `ranks.txt`
- 网页代码在 `web/`（Cloudflare Worker + Durable Object）。想让 Actions 自动部署网页，在仓库 Settings → Secrets 加 `CF_API_TOKEN`
- 桥接插件在 `custom/jianghu`，第一次启动自动生成密钥并向网页注册（密钥只存在服务器的 `plugins/JiangHu/config.yml`，不进仓库）

## 暮色世界

- 独立世界 `world_twilight`，开服自动创建/加载（只有阴暗群系，永远黄昏）
- 建门：主世界挖 2×2 水源，四周 12 格种花（至少 8 朵），往水里扔一颗钻石；走进去就到暮色世界，那边自动生成回程门
- 服务器里有一位玩家达到 Lv.20 后全服解锁，所有人都能进（解锁记录在 `plugins/JiangHu/twilight-state.yml`）；门的连接存在服务器 `plugins/JiangHu/twilight-portals.yml`
- 等级门槛、怪物强度、首领血量等都在 `plugins/JiangHu/config.yml` 的 `twilight:` 下；菜单「管理」里能开关、直达

## 资源包（菜单界面 + 首领模型 + 道具外观）

玩家进服时会弹窗「菜单界面、暮色世界和特殊道具的外观，需要下载」：
点「是」就能看到 MCGUI 菜单、暮色森林样子的首领、月相道具和首领奖励的专门图标；
点「否」也能正常玩（可选，不强制），菜单换成箱子界面，首领和道具显示原版样子。

- 开服时江湖插件把三份合成一个包：MCGUI 的菜单包（`plugins/MCGUI/pack.zip`）、
  BetterModel 按 `plugins/BetterModel/models/*.bbmodel` 生成的首领模型包、插件 jar 里的道具外观
  （`custom/jianghu/src/main/resources/pack/`）。合成结果在服务器 `plugins/JiangHu/pack.zip`
- 合成后用服务器已有的密钥（`plugins/JiangHu/config.yml` 的 `key`，网页只存它的哈希）传到网页，
  玩家从 `https://mc.zefx.site/pack.zip?v=<sha1>` 下载（国内能连）。网页把包分块存在 Durable Object 里，最多 20 MB
- 包变了（升级插件、改模型、BetterModel 重载）哈希就变，在线玩家会收到新包，客户端自动重新下载；没变就不重复下载
- MCGUI 配成 `external` + `public-url` 留空：它不自己发包，玩家装好合成包就算装了它的包
- 开关和提示文字：`plugins/JiangHu/config.yml` 的 `resource-pack:`（`required: false` 是可选）

道具外观的做法：道具仍是原版物品，只多一个 `custom_model_data` 字符串 `jianghu:<道具id>`；
包里覆盖相关原版物品的定义（`assets/minecraft/items/*.json`），遇到这个字符串用我们的模型，否则原样。
所以没装包的人看到原版样子（不会是紫黑方块），原版物品不受影响。以前发出去的道具在进服、开箱子、捡起时自动补上标记。
盔甲类（娜迦鳞甲、巫妖王冠、反伤胸甲等）只换了背包里的图标，穿在身上还是原版盔甲的样子（换穿戴外观的话，没装包的人会看到隐形盔甲）。

改外观：
- 首领模型：`python3 scripts/gen_tw_models.py <暮色森林仓库>` 重新生成 `server/plugins/BetterModel/models/tw_*.bbmodel`（也可以用 Blockbench 直接改这几个文件）
- 道具贴图：改 `scripts/gen_item_looks.py` 里的 `LOOKS` 表，`python3 scripts/gen_item_looks.py <暮色森林仓库> <26.3 客户端 jar>`
- 暮色森林仓库用 1.21.x 分支：`git clone -b 1.21.x --depth 1 https://github.com/TeamTwilight/twilightforest.git`

## 素材署名和许可

- 首领模型（娜迦、巫妖、九头蛇）和大部分道具贴图来自 **暮色森林（The Twilight Forest）**，作者 Team Twilight，
  <https://github.com/TeamTwilight/twilightforest>（1.21.x 分支，commit `2479136`）。
  该分支的美术素材按 **CC BY-NC-SA 4.0** 授权（见其 `ASSET_LICENSE`）；模型几何取自它的 Java 代码（LGPL-2.1）。
  注意：暮色森林 26.x 分支的 README 已把素材改为「保留所有权利」，所以这里只用 1.21.x 分支里按 CC BY-NC-SA 4.0 发布的版本
- 本服改编过的模型（转换格式、缩放、加动画）和贴图（叠层、换色）同样按 CC BY-NC-SA 4.0 发布：
  `server/plugins/BetterModel/models/`、`custom/jianghu/src/main/resources/pack/`
- 没有使用暮色森林的音效和建筑（保留版权）
- 标注「自绘」的像素图（几种箭、三枚月相印记、三叉戟、手套、马鞍、斗篷、王冠）是本仓库自己画的，CC0
- 每件道具用了哪张图，见 `custom/jianghu/src/main/resources/pack/credits.txt`（也在资源包里）
- 服务器不因此收取任何真实货币费用（游戏内只有专注换来的金币）
- 模型引擎 BetterModel（MIT），<https://github.com/toxicity188/BetterModel>

## 自定义插件

在 `custom/` 下建一个文件夹，比如 `custom/pomodoro/`，放一个能 `gradle build` 的 Paper 插件项目，
再在 `plugins.txt` 加一行 `custom:pomodoro`。提交后 Actions 会编译它，发布到 Release，服务器重启就装上。

## 注意

- 仓库是公开的，**不要提交密码、密钥、ops.json、玩家数据**
- 国内面板连 GitHub 慢时，脚本会自动尝试加速地址；都失败就用上次拉到的版本开服
- 世界存档不在仓库里，请用面板的备份功能
