# 05 素材来源与授权

> 本仓库是**公开仓库**，资源包也会发给每个进服的玩家，所以用到的每一张图、每一个模型都要说得清来源和许可。拿不准的素材**不要用**，先问用户或换自绘。
> 本页的许可判断是 2026-12-19 查到的情况；许可会变（暮色森林就变过），每次引入新素材都要重新核对。

## 1. 现在用到了什么

| 素材 | 在仓库哪里 | 来源 | 许可 | 备注 |
|---|---|---|---|---|
| 三个首领模型（娜迦、巫妖、九头蛇） | `server/plugins/BetterModel/models/tw_*.bbmodel` | 暮色森林（The Twilight Forest，作者 Team Twilight）1.21.x 分支：几何取自模组 Java 代码，贴图取自 assets | 贴图 CC BY-NC-SA 4.0（该分支 `ASSET_LICENSE`）；代码 LGPL-2.1 | 本服转换格式、缩放、加动画 → 改编作品，按 **CC BY-NC-SA 4.0** 发布 |
| 大部分道具贴图 | `custom/jianghu/src/main/resources/pack/assets/jianghu/textures/item/` | 暮色森林 1.21.x 分支 `textures/item`、`textures/block` | CC BY-NC-SA 4.0 | 叠层/换色的标「改编」，同样 CC BY-NC-SA 4.0 |
| 自绘像素图（8 种箭、三枚月相印记、三叉戟、手套、马鞍、斗篷、王冠） | 同上 | 本仓库 `scripts/gen_item_looks.py` 里用代码画 | CC0 | |
| HUD 字体图标（口渴满/空、理智满/空 4 枚 16×16） | `custom/jianghu/src/main/resources/pack/assets/jianghu/font/hud.json`、`.../textures/font/hud_*.png` | 本仓库 `scripts/gen_item_looks.py` 的 `HUD_ICONS`/`draw_hud` 用代码画 | CC0 | 独立字体 `jianghu:hud`（不覆盖 `assets/minecraft/font/default.json`）；`credits.txt` 有「记分板 HUD 字体图标」一节 |
| 民兵徽章贴图 | `scripts/assets/militia_badge.png` → `pack/assets/jianghu/textures/item/militia_badge.png` | Emerald Coins v1.5，作者 MegaNoob，Modrinth `emerald-coins`（item/emerald.png 原样使用） | Apache-2.0（全文见 `scripts/assets/Apache-2.0.txt`） | 2026-12-21 下载核对；不是自绘 |
| 42 个原版物品定义 JSON 的改写版 | `pack/assets/minecraft/items/*.json` | 从 Minecraft 26.3 客户端 jar 读出后改写（加 select 分支） | Mojang 资产，按 Minecraft 使用条款随资源包分发（资源包修改原版定义是常规做法）；**不能把它们说成开放授权** | 不含 Mojang 贴图 |
| 商店物品图标 | **只在 `icons` 分支**，不在 main | Actions 从 Mojang 客户端 jar 渲染 | Mojang 资产 | 故意不放进 main，避免把 Mojang 贴图混进开放授权内容 |
| BetterModel | 插件 | https://github.com/toxicity188/BetterModel | MIT | |
| 村民民兵模型 | 暂未引入 | 暂用原版村民 + 名字/装备显示，后续替换 | — | PR 里已说明暂定 |

完整的「道具 → 贴图 → 许可」清单：`custom/jianghu/src/main/resources/pack/credits.txt`（**由 `gen_item_looks.py` 生成，也会进资源包**）。

## 2. 暮色森林：哪些能用，哪些不能

| 内容 | 能不能用 | 原因 |
|---|---|---|
| **1.21.x 分支**的贴图、模型（`src/main/resources/assets/twilightforest/`） | ✅ 能（非商业、署名、相同方式共享） | 该分支带 `ASSET_LICENSE`，CC BY-NC-SA 4.0。我们用的是 commit `2479136accd8d7e486ca9849123b9ab32c1a26ac` |
| 1.21.x 分支的 Java 代码（模型几何） | ✅ 能 | LGPL-2.1；我们只取了几何数据转格式 |
| **26.x 分支**（新版）的素材 | ❌ 不能 | 26.x 分支 README 已把素材改为「保留所有权利」 |
| 音效 | ❌ 不能 | 保留版权 |
| 建筑/结构（structure 文件） | ❌ 不能 | 保留版权 |
| JAPPA 风格的贴图包 | ❌ 不能 | 保留权利 |
| 模组名字、Logo 当作本服品牌 | ❌ 别用 | 我们叫「暮色世界」，只在署名里提「暮色森林」 |

取素材的命令（固定分支，最好固定 commit）：

```sh
git clone -b 1.21.x https://github.com/TeamTwilight/twilightforest.git /tmp/tf121
git -C /tmp/tf121 checkout 2479136accd8d7e486ca9849123b9ab32c1a26ac   # 和署名里的 commit 一致
cat /tmp/tf121/ASSET_LICENSE | head                                     # 每次都确认一下许可还在
```

> 换 commit 时，`scripts/gen_item_looks.py` 的 `TF_COMMIT`、README 和 credits 里的 commit 都要改成实际用的那个。

## 3. CC BY-NC-SA 4.0 带来的约束（必须遵守）

- **BY 署名**：署名写在三处——资源包里的 `credits.txt`（+ `pack.mcmeta` 描述）、`README.md`「素材署名和许可」一节、网页攻略页（`web/app.html` 里「暮色世界」那段末尾）。新增素材时三处都检查。
- **NC 非商业**：服务器**不能因为这些内容收任何真实货币**——不能卖带这些外观的道具、不能做付费会员/捐赠换特权。游戏内金币只来自专注和打怪，不涉及真钱。**如果以后用户想开任何收费项目，必须先把 NC 素材全部换掉**，Agent 要主动提醒。
- **SA 相同方式共享**：改编过的模型和贴图（`server/plugins/BetterModel/models/`、`custom/jianghu/src/main/resources/pack/`）也按 CC BY-NC-SA 4.0 发布。不要把它们混进别的许可声明里。
- 本仓库其他代码没有放 LICENSE 文件（默认保留权利，由用户决定），不要随手加开源许可证。

## 4. Mojang 原版素材

- 原版贴图、模型、声音是 Mojang 的，**不能改作开放授权**，也不能当成我们的素材再授权。
- 资源包里只放「原版物品定义 JSON 的改写版」（必要的覆盖），不放原版贴图。
- 商店图标渲染自原版贴图，只放在 `icons` 分支给网页显示。
- 想要「改一改原版凋零」这类外观：不能拿原版凋零贴图改了说是 CC，**只能从头画**（这就是月相凋零至今没换模型的原因）。

## 5. 免费素材去哪找、怎么核对

优先级：**自绘（CC0） > 明确 CC0 > CC BY > CC BY-SA > CC BY-NC-SA**。带 ND（禁止改编）的不能用（我们需要转格式、缩放）。

| 来源 | 说明 | 注意 |
|---|---|---|
| 自己画 | Blockbench（免费，https://www.blockbench.net/）做模型和贴图；16×16 像素图也可以像 `gen_item_looks.py` 的 `draw()` 那样用代码画 | 最干净，标 CC0 |
| Sketchfab | 搜索时筛选「可下载」+ 许可 CC（看每个模型的 License 字段） | 多为高面数模型，要能转成 Minecraft 方块风格才有用；CC BY 要署名 |
| OpenGameArt.org | 每个素材页有许可字段，可筛 CC0 | 风格未必像 Minecraft |
| Blockbench 社区（Discord、作者主页上分享的模型） | 逐个看作者写的许可 | 没写许可 = 不能用 |
| Modrinth / CurseForge / PlanetMinecraft 上的资源包、模组 | 看项目页的 License 字段和仓库里的 LICENSE 文件 | 很多是「All Rights Reserved」；模组的代码许可（如 LGPL/MIT）**不等于**素材许可，要看有没有单独的 ASSET_LICENSE |
| Kenney.nl | CC0 | 不是方块风格，适合 UI 图标 |

核对清单（每个素材都过一遍）：

1. 找到**原始出处**（作者自己的仓库/页面），不要用转载站的。
2. 找到**许可原文**：仓库里的 `LICENSE`/`ASSET_LICENSE`、页面 License 字段。代码许可和素材许可分开看。
3. 记下**版本/commit/下载日期**（许可可能以后变，以我们取用时的版本为准）。
4. 判断能不能：允许改编？允许非商业使用？要求署名的格式？要求相同方式共享？
5. 写进 `credits.txt`：道具/模型 → 来源 URL + 作者 + 版本 + 许可 + 是否改编。外观由 `gen_item_looks.py` 生成的，要在脚本里写（因为 `credits.txt` 会被重新生成覆盖）；BetterModel 模型的署名写在脚本生成的 credits 开头那段和 README。
6. 必要时在 README / 攻略页补一句署名。

## 6. credits.txt 维护规则

- 文件：`custom/jianghu/src/main/resources/pack/credits.txt`，随资源包发给玩家。
- **由 `scripts/gen_item_looks.py` 整份生成**：开头的总说明写在脚本的 `lines = [...]` 里，每个道具一行由 `LOOKS` 的种类自动写出。手改文件没用，下次生成会被覆盖——改脚本。
- 新增一种素材来源时：在脚本里加新的 kind，并在 credits 生成部分写出「来源 + 许可」。
- 首领模型的署名在脚本开头那段文字里（「首领模型（娜迦、巫妖、九头蛇）：几何取自模组 Java 代码（LGPL-2.1）……」）；新增首领模型时一并更新。
- HUD 字体图标由脚本里的 `HUD_ICONS`/`draw_hud` 生成，credits 的「记分板 HUD 字体图标」段固定输出，不经过 `LOOKS`；改图标只改脚本后重跑 `gen_item_looks.py`。
