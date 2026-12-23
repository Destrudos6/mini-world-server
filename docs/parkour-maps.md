# 跑酷地图数据（parkour/maps）

原创跑酷地图的生成脚本和 JSON 数据。插件 `ParkourManager` 会从 jar 里的 `parkour/maps/*.json` 读取这些地图，摆放到专用跑酷世界 `parkour` 里（玩法和命令见 docs/02 第 23 节，操作见 docs/04 第 10.8 节）。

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
- `palette`：`'.'` 表示空气，不写进 palette；地图里出现的非空气字符都要在 palette 里。
- `layers[y]`：从下到上的第 y 层，共 `sy` 层；每层 `sz` 行（z 从 0 到 `sz-1`）；每行 `sx` 个字符（x 从 0 到 `sx-1`）。
- `start` / `checkpoints` / `finish`：玩家**脚**所在的位置。脚这一格和上一格必须是空气，下面一格必须是实体方块。
- `spawn_yaw`：可选，出生朝向，按 Minecraft yaw（0 朝 +z，-90 朝 +x，90 朝 -x）。
- `time_limit`：可选，限时秒数；0 或不写表示不限时。
- 所有方块都是原版方块 id（stone、oak_planks、packed_ice、slime_block、honey_block、ladder、scaffolding 等）。

## 运行时怎么加载和摆放

- 插件启动时 `ParkourManager.loadMaps()` 从 jar 里的 `parkour/maps/*.json` 读取全部地图（开发环境从输出目录读），`ParkourMap.parse` 解析后按 `id` 排序。
- 地图不进世界存档，每张图第一次被用到（`/parkour play`、`race`、`coords`）时才摆：按 id 排序的序号（从 0 开始）算网格位置，列号 `1 + 序号 % 5`、行号 `序号 / 5`，原点 `(128 + 列号×128, 64, 行号×128)`；原点记进 `plugins/MiniWorld/parkour-placed.yml`。`layers[y][z]` 的每个字符按 `palette` 写到世界坐标 `(原点 x + x, 原点 y + y, 原点 z + z)`，`.` 和空格跳过。
- 起点、检查点和终点用粒子圈提示：每 0.5 秒给水平 48 格内的玩家画（起点绿色、检查点黄色、终点橙色），位置取 `start` / `checkpoints` / `finish` 的脚坐标。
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

“最短路线”是校验脚本按下面规则算出的最短路径长度（格），含拐弯和上下；“起终点直线”是起终点三维直线距离。

## 校验器怎么判断“能跳过去”

`scripts/gen_parkour_maps.py` 里内置了按原版移动物理做的**保守近似**，生成后会把 JSON 从磁盘读回来逐张跑一遍：

- 普通方块：平地最远跳到 4 格远（中间 3 格空气）；向上 1 格最远 3 格远（中间 2 格空气）；向下 1/2 格最远 3 格远；再往下最多 4 格远。
- 冰（`ice` / `packed_ice` / `blue_ice`）：平地最远 5 格远（中间 4 格空气），要求从冰面助跑起跳。
- 史莱姆块：按住跳跃可弹起约 4.5 格高，允许跳上高 2 格（水平最多 3 格）或高 3 格（水平最多 2 格）；在史莱姆上走得慢，平地只算 2.5 格。
- 蜂蜜块：跳高只有 3/16 格，跳不上 1 格高，只能相邻慢走或向下掉。
- 梯子 / 脚手架：脚在梯子或脚手架格子里可以上下爬；脚手架顶上能站人；能从梯子/脚手架侧向跨 1 格走上平台。所有梯子必须贴着一个实体方块。
- 路径中间有方块挡路、向上跳时头顶没空间、落点正上方被挡，都判为跳不过去。
- 起点能到终点；每个检查点从起点能到，并且从该检查点能到终点。

参考（原版跳跃与这些方块的机制）：
- [Jumping - Minecraft Wiki](https://minecraft.wiki/w/Jumping)
- [Slime Block - Minecraft Wiki](https://minecraft.wiki/w/Slime_Block)
- [Slime Block - Minecraft Fandom](https://minecraft.fandom.com/wiki/Slime_Block)

## 注意

- 校验只是按数值模型算出来的“可达”，还没有在真实客户端里逐张试跳。史莱姆弹跳需要按住跳跃键并踩在史莱姆块上，冰面大跳需要提前在冰上助跑；实际手感（尤其是精准小跳和长途挑战里的 2 格空隙上跳）还没在真实客户端里逐张试跳，需要实测微调。
- 改地图直接改 `scripts/gen_parkour_maps.py` 里对应的 `map_*` 函数，再运行脚本；不要手改 JSON。
