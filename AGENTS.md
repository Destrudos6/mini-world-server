# AGENTS.md —— 接手本仓库的 Agent 先读这一页

> 本仓库：`Destrudos6/mini-world-server`（**公开仓库**）。
> 写于 2026-12-19，对应提交 `7cd1fad` 之后的代码。文档和代码不一致时，**以代码为准**，并顺手把文档改对。

## 1. 项目是什么

「迷你世界」是用户和几个朋友一起玩的 Minecraft Java 版生存服：

- **服务端**：Paper 26.3，跑在简幻欢面板（play.simpfun.cn，游戏端口 43057）。面板只开放游戏端口，**不能新开端口**。
- **一键部署**：面板「启动脚本」里只粘贴 `start.sh`。每次开服它从 GitHub 拉本仓库最新版，交给 `deploy.sh` 铺配置、装插件、开服。**仓库就是服务器的全部配置**（世界存档和玩家数据除外）。
- **专注系统**：网页番茄钟 https://mc.zefx.site （Cloudflare Worker `mc-jianghu`，代码在 `web/`），专注时长换「专注等级」（40 级）和金币，金币在商店换游戏物品。
- **自写插件 MiniWorld**（`plugin.yml` 显示名；模块目录 `custom/jianghu`，包名 `site.zefx.jianghu`，旧版数据目录 `plugins/JiangHu` 由部署脚本自动迁到 `plugins/MiniWorld`；另含独立命令行 `UuidSync`，部署开服前做正版/离线 UUID 玩家数据同步）：把网页和游戏连起来，并实现了绝大部分自定义玩法：等级特权、商店、飞行券、月相（血月/黑月/死月）、月相道具和月相凋零、精灵伙伴、暮色世界和三个首领、原生 Dialog 菜单与箱子界面、管理模式、资源包合成下发、文化村庄（7 种文化，见 docs/02 第 22 节）等。
- **用户**：中文用户，英文弱，偏好 GUI（菜单点选）而不是命令；为 2027 年考研自律而做专注系统（满级 985 小时）。

## 2. 文件地图

| 路径 | 作用 | 谁改 |
|---|---|---|
| `start.sh` | 粘贴到面板的启动脚本，只负责拉仓库（POSIX sh） | 很少改；改了要让用户重新粘贴 |
| `deploy.sh` | 真正干活：铺 `server/`、`server-init/`、改 `server.properties`、打补丁、合并白名单（离线模式；正版模式交给插件按正版 UUID 同步）、按 lock 装插件、调用 `UuidSync` 按 `online-mode` 切换自动同步正版/离线 UUID 玩家数据、开服 | 人 |
| `server.conf` | `MC_VERSION`、`RESERVE`（给面板留的内存 MB）、`AUTO_UPDATE` | 人 |
| `plugins.txt` | 插件清单（Modrinth slug / `jenkins:` / `hangar:` / `custom:`） | 人 |
| `plugins.lock` | 每个插件的下载地址 + sha256 | **Actions 自动生成，别手改** |
| `patches.txt` | 修补插件自己生成的配置（整行替换） | 人 |
| `properties.txt` | 每次开服强制写进 `server.properties` 的项 | 人 |
| `ranks.txt` | 40 级专注等级表（名称、颜色、门槛小时、权限、奖励） | 人 |
| `ranks.json`、`server/plugins/LuckPerms/yaml-storage/**` | 由 `ranks.txt` 生成 | **Actions 自动生成** |
| `shop.txt` | 金币商店价格表（标记行以下由 `scripts/gen_shop.py` 生成） | 人 + 脚本 |
| `admins.txt` | 管理员游戏 ID（平时不是 OP，开「管理模式」才是） | 人 |
| `whitelist.txt` | 白名单游戏 ID（正版模式按 Mojang 正版 UUID；测试服离线模式按名字算离线 UUID） | 人 |
| `server/` | 每次开服**覆盖**到服务器根目录（BetterModel 配置、首领模型、LuckPerms 分组、菜单数据包） | 人 / 脚本 |
| `server-init/` | 服务器上**没有**这个文件时才放一次 | 人 |
| `custom/jianghu/` | 自写插件（Gradle 项目，Java 25） | 人 |
| `custom/jianghu/src/main/java/site/zefx/jianghu/Village*.java` | 文化村庄（`VillageManager`、`VillageStore`、`VillageCulture`、`VillageBlueprints`、`VillageGui`、`VillageDialogs`、`VillageTrades`、`VillageQuests`、`VillageSiege`、`VillageProtection` 等）；数据存服务器 `plugins/MiniWorld/villages.yml`、`village-players.yml`，配置 `village.*`，测试剧本 30/31/32（见 docs/02 第 22 节、docs/03） | 人 |
| `custom/jianghu/src/main/resources/pack/` | 道具外观资源（由 `scripts/gen_item_looks.py` 生成） | 脚本 |
| `web/worker.js`、`web/app.html` | 网页后端（Worker + Durable Object）和前端单页 | 人 |
| `scripts/` | 生成/构建脚本（见 docs/03、docs/04） | 人 |
| `scripts/test/run.sh`、`tests/` | 自动测试：一键入口、测试框架（`tests/harness/`）、剧本（`tests/scenarios/`）、只给测试服的插件/配置（见 docs/10） | 人 |
| `.github/workflows/test.yml` | 自动测试：push/PR 先看改动文件，改到外观（模型、资源包、截图剧本，清单见 docs/10 第 7 节）跑 full（含真客户端截图），否则 quick；每天 05:30（北京时间）+ 手动跑 full | 人 |
| `.github/workflows/update.yml` | 每天 04:00（北京时间）+ 推送时：编译 custom 插件、更新 lock、生成分组、生成网页图标、（有密钥时）部署网页 | 人 |
| `docs/` | 本套文档 | 人 |

## 3. 动手前必读（顺序）

1. 本页。
2. [`docs/07-user-preferences.md`](docs/07-user-preferences.md) —— 用户偏好和协作约定（**不读会做错方向**）。
3. [`docs/01-architecture.md`](docs/01-architecture.md) —— 部署链路和数据流。
4. 按任务挑：改玩法看 [02](docs/02-gameplay.md) + [03](docs/03-plugin-code-map.md)；具体操作看 [04](docs/04-howto.md)；换材质看 [05](docs/05-assets-and-licenses.md)。
5. [`docs/06-pitfalls.md`](docs/06-pitfalls.md) —— 已经踩过的坑，别再踩一遍。
6. [`docs/10-testing.md`](docs/10-testing.md) —— 自动测试怎么跑、怎么加剧本（改完功能要用）。

## 4. 黄金规则

1. **公开仓库**：绝不提交密钥、令牌、密码、`plugins/MiniWorld/config.yml` 里的 `key`、`ops.json`、玩家数据（`usercache.json`、`playerdata/`、LuckPerms `users/` 等）、世界存档。编译产物（`build/`、`.gradle/`、`build-out/`）、测试报告和截图（`test-report*/`）、测试缓存、Minecraft 客户端/服务端 jar、原版贴图也不提交（见 `.gitignore`）。
2. **脚本必须是 POSIX sh**：面板用 dash 跑脚本，`[[ ]]`、数组、`echo -e` 都会出错。用 `[ ]`、`case`、`printf`。
3. **几乎所有改动都要重启服务器才生效**（面板只在开服时拉仓库）。网页（Worker）改动不需要重启服务器，但需要部署 Worker。每次改完都要告诉用户「要不要重启、要重启几次」。
4. **不擅自开端口、不删云实例、不花钱、不注册付费服务**。面板只有游戏端口 43057。
5. **GUI 优先**：新功能先做进菜单（原生 Dialog；密集列表和旧客户端用箱子界面），命令只作备用。可能误操作的按钮要「点两次确认」。未解锁的功能要提示「Lv.X 解锁，还差 N 小时」，不要只说「没有权限」。
6. **克制**：只做用户要求的东西，不顺手加系统、不起花哨名字，中文朴素。
7. **验证再报告**：能编译的要编译通过；能在本地 Paper 测试服跑的要跑；做不到的（多人真实交互、面板国内网络等）在汇报里**列出未实测项**。
8. **改功能必须加/改剧本并跑通 quick**：改了玩法、菜单、命令、网页、部署脚本或配置，就在 `tests/scenarios/` 加或改对应剧本，`sh scripts/test/run.sh` 全部通过再提交（推送后 Actions 也会跑一遍，看结果）。**外观改动**（资源包、首领模型、道具图标）还要过 full（推送/PR 改到外观路径时 Actions 会自动跑 full，清单见 docs/10 第 7 节；也可本地 `sh scripts/test/run.sh full` 或手动跑「自动测试」选 full），**下载 screenshots 逐张看截图**，在汇报里写看图结论。详见 [docs/10](docs/10-testing.md)。
9. **提交身份**：`git -c user.name=Hark -c user.email=hark@users.noreply.github.com commit ...`（或其他 Agent 用自己的身份，但要统一、可辨认）。推送前 `git pull --rebase`，Actions 会自动往 main 推 lock 提交，经常冲突。
10. **素材授权**：只用开放授权且允许本服使用方式的素材，署名写进 `credits.txt`。暮色森林只能用 1.21.x 分支（CC BY-NC-SA 4.0），26.x 分支已改为保留所有权利。详见 docs/05。
11. **改了 `MoonItems` 的道具表**就要同时改 `scripts/gen_item_looks.py` 的 `LOOKS`（脚本会 assert 检查）并重新生成 `pack/`。

## 5. 文档索引

| 文档 | 内容 |
|---|---|
| [docs/01-architecture.md](docs/01-architecture.md) | 总览与架构：面板、start.sh→deploy.sh、server/ 与 server-init/、Actions、Worker、数据流 |
| [docs/02-gameplay.md](docs/02-gameplay.md) | 玩法设计全集：40 级表、金币商店、飞行券、领地、月相、62 件道具、月相凋零、等级加成、暮色世界、管理模式、白名单、皮肤、重生、文化村庄 |
| [docs/03-plugin-code-map.md](docs/03-plugin-code-map.md) | MiniWorld 插件（`custom/jianghu`）代码地图：每个类、关键方法、事件、PDC 键、config.yml 每一项、网页接口 |
| [docs/04-howto.md](docs/04-howto.md) | 操作手册：改配置、加删插件、加道具、加首领/模型、换材质、资源包、部署网页、白名单、管理员、重启换种子删世界、本地测试服 |
| [docs/05-assets-and-licenses.md](docs/05-assets-and-licenses.md) | 素材来源与授权：能用什么、怎么核对、怎么署名 |
| [docs/06-pitfalls.md](docs/06-pitfalls.md) | 踩坑与经验 + 未实测清单 |
| [docs/07-user-preferences.md](docs/07-user-preferences.md) | 用户偏好与协作约定 |
| [docs/08-changelog.md](docs/08-changelog.md) | 变更日志（按提交） |
| [docs/09-roadmap.md](docs/09-roadmap.md) | 待办与路线图 |
| [docs/10-testing.md](docs/10-testing.md) | 自动测试：一条命令、原理、写剧本、读报告与截图、Actions、局限、故障排查 |

## 6. 最常见的三件事（速查）

- **加白名单**：在 `whitelist.txt` 末尾加一行游戏 ID（必须正版账号）→ 提交推送 → 重启服务器。（或让用户在面板控制台 `whitelist add 名字`；线上正版模式原版命令直接按正版 UUID 记录，离线测试服由插件改成离线 UUID。）
- **加/删插件**：改 `plugins.txt` → 推送 → 等 Actions「更新插件版本」跑完（它会改 `plugins.lock`）→ 重启。新插件生成配置后若要打补丁，还要再重启一次。
- **改插件代码**：改 `custom/jianghu/**` → 本地 `gradle build -x test` 通过 → 加/改剧本，`sh scripts/test/run.sh` 全过 → 推送 → Actions 编译并更新 lock → 重启。
