# 跑酷地图数据（parkour/maps）

原创跑酷地图的生成脚本和 JSON 数据（共 20 张：原有 12 张 + 新增 8 张）。插件 `ParkourManager` 会从 jar 里的 `parkour/maps/*.json` 读取这些地图，摆放到专用跑酷世界 `parkour` 里（玩法和命令见 docs/02 第 23 节，操作见 docs/04 第 10.8 节）。

- 生成脚本：`scripts/gen_parkour_maps.py`（Python 3 标准库，无随机数）
- 地图目录：`custom/jianghu/src/main/resources/parkour/maps/<id>.json`
- 重新生成：`python3 scripts/gen_parkour_maps.py`（会重写全部地图并重新校验，重复运行结果完全一致）

## 地图 JSON 格式

```json
{
  "id": "map_id_snake",
  "name": "中文名",
  "difficulty": "入门",
  "tags": ["经典", "跳跃"],
  "description": "一句中文简介",
  "size": [sx, sy, sz],
  "palette": {"字符": "minecraft:block_id"},
  "layers": [["row_z0", "row_z1"]],
  "start": [x, y, z],
  "checkpoints": [[x, y, z]],
  "finish": [x, y, z],
  "spawn_yaw": 0,
  "time_limit": 0
}
```

- `difficulty`：`入门` / `进阶` / `高手`；`tags`：2-4 个中文标签。
- `size`：`sx <= 48`，`sz <= 48`，`sy <= 40`。
- `palette`：键必须是单个字符（运行时也校验）；`'.'` 表示空气，不写进 palette；地图里出现的非空气字符都要在 palette 里。
- `layers[y]`：从下到上的第 y 层，共 `sy` 层；每层 `sz` 行（z 从 0 到 `sz-1`）；每行 `sx` 个字符（x 从 0 到 `sx-1`）。
- `start` / `checkpoints` / `finish`：玩家**脚**所在的位置。脚这一格和上一格必须是空气，下面一格必须是实体方块。
- `spawn_yaw`：可选，出生朝向，按 Minecraft yaw（0 朝 +z，-90 朝 +x，90 朝 -x）。
- `time_limit`：可选，限时秒数；0 或不写表示不限时。
- 所有方块都是原版方块 id（stone、oak_planks、packed_ice、slime_block、honey_block、ladder、scaffolding 等）。`BLOCK_CHARS` 里新增 6 种原版实心方块：`cherry_planks`、`cherry_log`、`deepslate_bricks`、`blackstone_bricks`、`amethyst_block`、`sea_lantern`（都按普通实心方块算，没有重力/液体/特殊碰撞）。

## 运行时怎么加载和摆放

- 插件启动时 `ParkourManager.loadMaps()` 从 jar 里的 `parkour/maps/*.json` 读取全部地图（开发环境从输出目录读），`ParkourMap.parse` 解析后按 `id` 排序。`parse` 校验：`palette` 键必须是单个字符；有 `size` 时校验 `layers` 层数/每层行数/每行长度与 `size` 一致且 `sx<=48`、`sy<=40`、`sz<=48`（没有 `size` 时按 layers 推出尺寸并校验各行一致）；`start`/`checkpoints`/`finish` 必须在地图范围内。不合格的图抛 `IllegalArgumentException`，由 `loadMaps` 按文件跳过并记警告日志；重复 `id` 只保留按文件名排序的第一张（也记警告）。
- 地图不进世界存档，每张图第一次被用到（`/parkour play`、`race`、`coords`）时才摆：从地图 id 排序的序号（从 0 开始）起，按列号 `1 + 序号 % 5`、行号 `序号 / 5`、原点 `(128 + 列号×128, 64, 行号×128)` 找第一个没被 `parkour-placed.yml` 里任何已有原点占用的网格位置；已有原点（包括已删地图留下的）永不挪动，新图跳过被占用的位置。原点记进 `plugins/MiniWorld/parkour-placed.yml`。`layers[y][z]` 的每个字符按 `palette` 写到世界坐标 `(原点 x + x, 原点 y + y, 原点 z + z)`，`.` 和空格跳过。
- 起点、检查点和终点用粒子圈提示：每 0.5 秒每个标记只要水平 48 格内有任意玩家就画一次（起点绿色、检查点黄色、终点橙色；多人不重复发），位置取 `start` / `checkpoints` / `finish` 的脚坐标。
- 摆好的图（`parkour-placed.yml` 里有记录）重启后不会按新 JSON 自动重摆；改了地图数据要删掉对应摆放记录或删 `parkour/` 世界，见 docs/04 第 10.8 节。

## 地图列表

| id | 名称 | 难度 | 标签 | 方块数 | 尺寸 | 起终点直线 | 最短路线 | 说明 |
|---|---|---|---|---:|---|---:|---:|---|
| classic_steps | 经典台阶 | 入门 | 经典,台阶 | 192 | 46x7x19 | 44.8 | 47.5 | 石台和木板交替，基础跳 |
| ice_slide | 冰面滑行 | 进阶 | 冰面,滑行 | 335 | 42x5x24 | 36.1 | 61.4 | 浮冰助跑跨 4 格空隙，折返四段 |
| slime_bounce | 史莱姆弹跳 | 进阶 | 史莱姆,弹跳 | 133 | 19x15x21 | 17.6 | 43.5 | 按住跳跃弹上高台，逐级往上 |
| honey_scaffold | 蜂蜜脚手架 | 进阶 | 蜂蜜,攀爬 | 175 | 41x19x5 | 39.4 | 50.9 | 蜂蜜只能慢走，脚手架往上爬 |
| ladder_climb | 梯子高塔 | 入门 | 梯子,攀爬 | 251 | 8x21x7 | 18.1 | 29.0 | 三层楼，每层靠梯子上去 |
| precision_hops | 精准小跳 | 高手 | 精准,小平台 | 43 | 47x6x16 | 44.2 | 53.3 | 悬空小石头，斜跳和精准落点 |
| spiral_tower | 螺旋塔 | 进阶 | 螺旋,高塔 | 253 | 10x26x5 | 24.2 | 34.7 | 绕石柱螺旋上升 24 级 |
| sky_islands | 浮空岛 | 进阶 | 浮空岛,综合 | 205 | 47x6x13 | 42.9 | 45.3 | 岛间跳跃 + 史莱姆 + 冰面 |
| maze_branch | 迷宫分支 | 进阶 | 迷宫,分支 | 304 | 22x3x18 | 25.6 | 33.4 | 16 个平台连成树，3 条死路 |
| speed_run_30s | 三十秒竞速 | 入门 | 竞速,短图 | 97 | 47x5x4 | 44.0 | 44.6 | 直线短跑道，限时 30 秒 |
| long_challenge | 长途挑战 | 高手 | 长图,综合 | 399 | 47x13x33 | 29.7 | 111.6 | 台阶、冰、史莱姆、蜂蜜、梯子全都有 |
| two_lane_race | 双人竞速 | 入门 | 双人,竞速 | 224 | 47x4x10 | 42.0 | 43.4 | 左右两条一样的跑道，限时 60 秒 |
| sakura_steps | 樱花梯田 | 入门 | 樱花,台阶 | 214 | 47x12x5 | 42.0 | 52.9 | 樱花木板台阶 + 矮走廊 + 梯子花亭 |
| deepslate_hall | 深板岩回廊 | 入门 | 回廊,低矮通道 | 187 | 42x10x5 | 39.6 | 43.9 | 海晶灯矮回廊 + 脚手架高台 |
| amethyst_corners | 紫晶转角 | 进阶 | 转角,精准 | 121 | 37x11x18 | 15.0 | 78.9 | 拐弯平台、单格斜跳、最后冰面跳 |
| frost_bridge | 寒冰蜜桥 | 进阶 | 冰面,蜂蜜,组合 | 143 | 40x14x16 | 37.1 | 52.5 | 冰面 5 格跳 + 史莱姆 + 蜂蜜长桥 + 脚手架 |
| sakura_spire | 樱花树塔 | 进阶 | 高塔,梯子,脚手架 | 430 | 11x26x13 | 23.3 | 39.1 | 绕樱花树干三层爬升（梯子→脚手架→梯子） |
| blackstone_gauntlet | 黑石试炼 | 高手 | 长图,综合,精准 | 242 | 45x14x25 | 35.2 | 77.9 | 四格远跳、单格落点、矮回廊、史莱姆、梯子、冰面（限时 90 秒） |
| sky_bridge_sprint | 天桥冲刺 | 高手 | 长图,冲刺,综合 | 322 | 44x16x33 | 36.9 | 99.8 | 长距离冲刺：冰面 5 格跳、史莱姆、矮棚、蜂蜜桥、梯子（限时 120 秒） |
| night_fortress | 夜石堡垒 | 高手 | 堡垒,低矮通道,梯子 | 196 | 28x19x38 | 41.2 | 69.6 | 朝北起跑（yaw 180）：矮回廊、斜角单格、史莱姆、梯子、脚手架（限时 120 秒） |

“最短路线”是校验脚本按下面规则算出的最短路径长度（格），含拐弯和上下；“起终点直线”是起终点三维直线距离。

## 校验器怎么判断“能跳过去”

`scripts/gen_parkour_maps.py` 里内置了按原版移动物理做的**保守近似**，生成后会把 JSON 从磁盘读回来逐张跑一遍：

- 普通方块：平地最远跳到 4 格远（中间 3 格空气）；向上 1 格最远 3 格远（中间 2 格空气）；向下 1/2 格最远 3 格远；再往下最多 4 格远。
- 冰（`ice` / `packed_ice` / `blue_ice`）：平地最远 5 格远（中间 4 格空气），要求从冰面助跑起跳。
- 史莱姆块：按住跳跃可弹起约 4.5 格高，允许跳上高 2 格（水平最多 3 格）或高 3 格（水平最多 2 格）；在史莱姆上走得慢，平地只算 2.5 格。
- 蜂蜜块：跳高只有 3/16 格，跳不上 1 格高，只能相邻慢走或向下掉。
- 梯子 / 脚手架：脚在梯子或脚手架格子里可以上下爬；脚手架顶上能站人；能从梯子/脚手架侧向跨 1 格走上平台。所有梯子必须贴着一个实体方块。
- 路径中间有方块挡路、向上跳时头顶没空间、落点正上方被挡，都判为跳不过去。
- 起点能到终点；每个检查点从起点能到，并且从该检查点能到终点；检查点还必须按地图里的顺序能依次走到（起点 → 检查点 1 → … → 终点），顺序不对会报错。
- 低矮通道（脚和头两格空气、头顶再封一层，也就是 2 格高）：校验器只在向上跳（dy≥1）时检查头顶，所以通道里的平地跳仍按平地算；实际游戏里在里面向上跳会碰头，但通道本身是平的，走过去/平跳即可。

参考（原版跳跃与这些方块的机制）：
- [Jumping - Minecraft Wiki](https://minecraft.wiki/w/Jumping)
- [Slime Block - Minecraft Wiki](https://minecraft.wiki/w/Slime_Block)
- [Slime Block - Minecraft Fandom](https://minecraft.fandom.com/wiki/Slime_Block)

## 联网检索与来源说明

- 新增的 8 张图是**原创设计**。在线检索过 Modrinth、GitHub、Planet Minecraft 等站点的现成跑酷地图，没有找到能直接用的开放授权整张地图：MIT / CC-BY 的整合包大多依赖风弹（wind charge）模组、模组方块、巨大世界，或来源/授权不清，不适合本服「原版方块 + 48×40×48 JSON」的格式。
- 新图只借鉴公开的社区跑酷机制（四格远跳、斜角/转角跳、单格落点、2 格高矮通道、梯子/脚手架、史莱姆/蜂蜜/冰面组合、多段检查点），方块摆放和路线全部原创，没有使用或转载任何现有的地图文件、素材或文本。
- 授权规则：只用允许本服使用方式的开放授权（CC0、CC-BY 等），不用保留所有权利（All Rights Reserved）的素材；本仓库自己的原创地图不需要署名，也不写进 `credits.txt`。
- 机制参考（Minecraft Wiki）：
  - [Jumping - Minecraft Wiki](https://minecraft.wiki/w/Jumping)
  - [Sprinting - Minecraft Wiki](https://minecraft.wiki/w/Sprinting)
  - [Player - Minecraft Wiki](https://minecraft.wiki/w/Player)
  - [Sneaking - Minecraft Wiki](https://minecraft.wiki/w/Sneaking)

## 注意

- 校验只是按数值模型算出来的“可达”，还没有在真实客户端里逐张试跳（共 20 张）。史莱姆弹跳需要按住跳跃键并踩在史莱姆块上，冰面大跳需要提前在冰上助跑；实际手感（尤其是精准小跳、长途挑战里的 2 格空隙上跳，以及新增 8 张图里的单格落点、矮通道和 5 格冰跳）还没在真实客户端里逐张试跳，需要实测微调。
- 改地图直接改 `scripts/gen_parkour_maps.py` 里对应的 `map_*` 函数，再运行脚本；不要手改 JSON。
