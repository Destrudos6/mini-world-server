# 迷你世界 Minecraft 服一键部署

和朋友一起玩的 Paper 26.3 生存服。仓库里放着服务器需要的一切（插件清单、配置、自写插件、网页），
任何面板粘贴一个启动脚本就能还原。世界存档和玩家数据不在仓库里。

- 专注网页（番茄钟、专注等级、金币商店、攻略）：https://mc.zefx.site
- **详细文档在 [`docs/`](docs/)，接手开发先读 [`AGENTS.md`](AGENTS.md)。**

## 怎么用

1. 打开 [`start.sh`](start.sh)，复制全部内容
2. 粘贴到面板的「启动脚本」里，保存
3. 启动服务器

每次启动都会自动：拉取本仓库最新版 → 铺配置 → 安装/更新 Paper 和插件 → 开服。

## 日常操作速查

| 想做的事 | 怎么做 | 详见 |
|---|---|---|
| 加白名单 | `whitelist.txt` 加一行游戏 ID，提交，重启 | [docs/04 §9](docs/04-howto.md) |
| 加管理员 | `admins.txt` 加一行，提交，重启，并重新部署网页 | [docs/04 §9](docs/04-howto.md) |
| 加 / 删插件 | 改 `plugins.txt`，提交，等 Actions 更新 lock，重启（新插件可能要重启两次） | [docs/04 §2](docs/04-howto.md) |
| 升级插件 | 不用管：Actions 每天 04:00 查最新稳定版，重启就用上 | [docs/01](docs/01-architecture.md) |
| 改等级、权限、奖励 | 改 `ranks.txt` | [docs/02 §1](docs/02-gameplay.md) |
| 改商店价格 | 改 `shop.txt`，重新部署网页 | [docs/02 §3](docs/02-gameplay.md) |
| 改服务器设置 | `properties.txt`、`patches.txt`、`server/`、`server-init/` | [docs/04 §1](docs/04-howto.md) |
| 加道具 / 换材质 / 加首领 | 见操作手册 | [docs/04 §3–5](docs/04-howto.md) |
| 换种子 / 删档 | 见操作手册 | [docs/04 §11](docs/04-howto.md) |

## 文档

| 文档 | 内容 |
|---|---|
| [AGENTS.md](AGENTS.md) | 入口：项目是什么、文件地图、黄金规则 |
| [docs/01-architecture.md](docs/01-architecture.md) | 总览与架构 |
| [docs/02-gameplay.md](docs/02-gameplay.md) | 玩法设计全集 |
| [docs/03-plugin-code-map.md](docs/03-plugin-code-map.md) | 自写插件代码地图 |
| [docs/04-howto.md](docs/04-howto.md) | 操作手册 |
| [docs/05-assets-and-licenses.md](docs/05-assets-and-licenses.md) | 素材来源与授权 |
| [docs/06-pitfalls.md](docs/06-pitfalls.md) | 踩坑与经验、未实测清单 |
| [docs/07-user-preferences.md](docs/07-user-preferences.md) | 用户偏好与协作约定 |
| [docs/08-changelog.md](docs/08-changelog.md) | 变更日志 |
| [docs/09-roadmap.md](docs/09-roadmap.md) | 待办与路线图 |

## 素材署名和许可

- 首领模型（娜迦、巫妖、九头蛇）和大部分道具贴图来自 **暮色森林（The Twilight Forest）**，作者 Team Twilight，
  <https://github.com/TeamTwilight/twilightforest>（1.21.x 分支，commit `2479136`）。
  该分支的美术素材按 **CC BY-NC-SA 4.0** 授权（见其 `ASSET_LICENSE`）；模型几何取自它的 Java 代码（LGPL-2.1）。
  注意：暮色森林 26.x 分支的 README 已把素材改为「保留所有权利」，所以这里只用 1.21.x 分支里按 CC BY-NC-SA 4.0 发布的版本
- 本服改编过的模型（转换格式、缩放、加动画）和贴图（叠层、换色）同样按 CC BY-NC-SA 4.0 发布：
  `server/plugins/BetterModel/models/`、`custom/jianghu/src/main/resources/pack/`
- 没有使用暮色森林的音效和建筑（保留版权）
- 标注「自绘」的像素图（几种箭、三枚月相印记、三叉戟、手套、马鞍、斗篷、王冠）是本仓库自己画的，CC0
- 民兵徽章贴图原样取自 **Emerald Coins v1.5**（作者 MegaNoob，Modrinth `emerald-coins`，Apache-2.0，许可全文见 `scripts/assets/Apache-2.0.txt`）
- 每件道具用了哪张图，见 `custom/jianghu/src/main/resources/pack/credits.txt`（也在资源包里）
- 服务器不因此收取任何真实货币费用（游戏内只有专注换来的金币）
- 模型引擎 BetterModel（MIT），<https://github.com/toxicity188/BetterModel>；游戏内菜单使用 Paper 原生 Dialog 与原版箱子界面
- 村民民兵暂用原版村民模型 + 名字/装备显示，新模型尚未引入，后续可替换

## 注意

- 服务器开启正版验证（`online-mode=true`，进服需要正版账号），白名单仍然启用；本地测试服保持离线模式
- 仓库是公开的，**不要提交密码、密钥、ops.json、玩家数据、世界存档**
- 国内面板连 GitHub 慢时，脚本会自动尝试加速地址；都失败就用上次拉到的版本开服
- 世界存档不在仓库里，请用面板的备份功能
