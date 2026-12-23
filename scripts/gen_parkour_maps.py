#!/usr/bin/env python3
"""生成「跑酷世界」的原创地图数据（只用原版方块），并做连通性校验。

用法：
  python3 scripts/gen_parkour_maps.py

输出到 custom/jianghu/src/main/resources/parkour/maps/<id>.json，每张图一个文件。
脚本只用标准库，不含随机数，重复运行结果完全一样。

地图 JSON 约定（插件按此加载）：
  id          小写英文、数字、下划线，和文件名一致
  name        中文名
  difficulty  "入门" / "进阶" / "高手"
  tags        2-4 个中文标签
  description 一句中文简介
  size        [sx, sy, sz]
  palette     {"字符": "minecraft:方块id"}；'.' 表示空气（不写进 palette）
  layers      layers[y] 是第 y 层（从下到上，共 sy 层）；每层是 sz 行字符串
              （z 从 0 到 sz-1）；每行长度 sx（x 从 0 到 sx-1）
  start       玩家脚站的位置 [x, y, z]：该格和上一格是空气，下面有实体方块
  checkpoints 中途检查点（脚的位置），可为空数组
  finish      终点脚的位置，规则同 start
  spawn_yaw   可选，出生朝向（Minecraft 的 yaw：0=+z，-90=+x，90=-x，180=-z）
  time_limit  可选，限时秒数，0 表示不限时

校验规则（按原版移动物理做了保守近似，通过校验只代表按这些规则可达）：
  - 普通方块：平地最远跳 4 格（中间 3 格空气，对应 hneed<=3.3），
    向上 1 格最远 3 格（中间 2 格空气，hneed<=2.0），
    向下 1/2 格最远 3 格（hneed<=2.3 / 2.6），再往下最多 4 格（hneed<=3.5）
  - 冰（ice / packed_ice / blue_ice）：平地最远 5 格（hneed<=4.2），
    用来做助跑后的大跳
  - 史莱姆块：原地按住跳跃能弹起 4-5 格高，允许向上 2 格（hneed<=2.0）
    或向上 3 格（hneed<=1.5）；史莱姆上移动慢，平地只算 2.5
  - 蜂蜜块：跳高只有 3/16 格，跳不上 1 格高；只能相邻慢走或往下掉
  - 梯子 / 脚手架：脚在梯子或脚手架格子里可以上下爬；脚手架顶上可以站人；
    可以从梯子/脚手架侧向跨 1 格（上下 1 格）走上平台
  - 中途有墙挡路、落点上方有方块、向上跳头顶没空间都会判为不可跳
  - 所有梯子必须贴着一个实体方块
  - 起点 / 终点 / 检查点：脚和头是空气、下面是实体方块；起点能到终点，
    每个检查点从起点能到、且从检查点能到终点，并且检查点必须按地图里的顺序
    能依次走到（起点 → 检查点 1 → … → 终点）
  - 尺寸 sx, sz <= 48，sy <= 40
"""
import heapq
import json
import math
import os
import re
import sys
from collections import defaultdict, deque

ROOT = os.path.dirname(os.path.dirname(os.path.abspath(__file__)))
OUT_DIR = os.path.join(ROOT, "custom/jianghu/src/main/resources/parkour/maps")

MAX_SX, MAX_SZ, MAX_SY = 48, 48, 40
DIFFICULTIES = ("入门", "进阶", "高手")

# 方块 id -> 地图里的单个字符。只用原版方块。
BLOCK_CHARS = {
    "minecraft:stone": "#",
    "minecraft:cobblestone": "c",
    "minecraft:stone_bricks": "b",
    "minecraft:mossy_cobblestone": "m",
    "minecraft:grass_block": "G",
    "minecraft:oak_planks": "o",
    "minecraft:spruce_planks": "p",
    "minecraft:dark_oak_planks": "d",
    "minecraft:oak_log": "w",
    "minecraft:sandstone": "S",
    "minecraft:red_sandstone": "R",
    "minecraft:quartz_block": "q",
    "minecraft:prismarine": "P",
    "minecraft:dark_prismarine": "D",
    "minecraft:ice": "i",
    "minecraft:packed_ice": "I",
    "minecraft:blue_ice": "X",
    "minecraft:slime_block": "Z",
    "minecraft:honey_block": "H",
    "minecraft:ladder": "L",
    "minecraft:scaffolding": "C",
    "minecraft:glowstone": "g",
    "minecraft:terracotta": "t",
    "minecraft:red_terracotta": "r",
    "minecraft:end_stone": "e",
    "minecraft:purpur_block": "u",
    "minecraft:obsidian": "K",
    "minecraft:nether_bricks": "n",
    "minecraft:white_wool": "W",
    "minecraft:cherry_planks": "j",
    "minecraft:cherry_log": "y",
    "minecraft:deepslate_bricks": "E",
    "minecraft:polished_blackstone_bricks": "B",
    "minecraft:amethyst_block": "A",
    "minecraft:sea_lantern": "l",
}
assert len(set(BLOCK_CHARS.values())) == len(BLOCK_CHARS)
assert "." not in BLOCK_CHARS.values() and " " not in BLOCK_CHARS.values()

CLIMBABLE = {"minecraft:ladder", "minecraft:scaffolding"}
ICE_BLOCKS = {"minecraft:ice", "minecraft:packed_ice", "minecraft:blue_ice"}
SLIME_BLOCK = "minecraft:slime_block"
HONEY_BLOCK = "minecraft:honey_block"
SCAFFOLDING = "minecraft:scaffolding"
LADDER = "minecraft:ladder"

STONE = "minecraft:stone"
STONE_BRICKS = "minecraft:stone_bricks"
MOSSY = "minecraft:mossy_cobblestone"
GRASS = "minecraft:grass_block"
OAK_PLANKS = "minecraft:oak_planks"
OAK_LOG = "minecraft:oak_log"
SANDSTONE = "minecraft:sandstone"
QUARTZ = "minecraft:quartz_block"
PRISMARINE = "minecraft:prismarine"
PACKED_ICE = "minecraft:packed_ice"
LADDER_BLOCK = "minecraft:ladder"
SCAFFOLDING_BLOCK = "minecraft:scaffolding"
CHERRY_PLANKS = "minecraft:cherry_planks"
CHERRY_LOG = "minecraft:cherry_log"
DEEPSLATE_BRICKS = "minecraft:deepslate_bricks"
BLACKSTONE_BRICKS = "minecraft:polished_blackstone_bricks"
AMETHYST_BLOCK = "minecraft:amethyst_block"
SEA_LANTERN = "minecraft:sea_lantern"
OBSIDIAN = "minecraft:obsidian"


# ---------------------------------------------------------------------------
# 移动规则（生成器和校验器共用）
# ---------------------------------------------------------------------------

def is_passable(block):
    return block is None or block in CLIMBABLE


def is_solid(block):
    return block is not None and block not in CLIMBABLE


def is_climbing(grid, pos):
    return grid.get(pos) in CLIMBABLE


def is_standable(grid, pos):
    x, y, z = pos
    feet = grid.get(pos)
    head = grid.get((x, y + 1, z))
    if not is_passable(feet) or not is_passable(head):
        return False
    if feet in CLIMBABLE:
        return True
    below = grid.get((x, y - 1, z))
    return below == SCAFFOLDING or is_solid(below)


def hneed(dx, dz):
    """从起点格边缘跳到落点格边缘至少要飞过的水平距离（格）。"""
    return math.hypot(max(0, abs(dx) - 1), max(0, abs(dz) - 1))


def hlimit(kind, dy):
    if kind == "normal":
        if dy > 1:
            return None
        if dy in (1, 0, -1, -2):
            return {1: 2.0, 0: 3.3, -1: 2.3, -2: 2.6}[dy]
        return 3.5 if dy <= -3 else None
    if kind == "ice":
        if dy > 1:
            return None
        if dy in (1, 0, -1, -2):
            return {1: 2.0, 0: 4.2, -1: 3.0, -2: 3.2}[dy]
        return 3.8 if dy <= -3 else None
    if kind == "slime":
        if dy > 3:
            return None
        table = {3: 1.5, 2: 2.0, 1: 2.4, 0: 2.5, -1: 2.6, -2: 2.8, -3: 3.0}
        if dy in table:
            return table[dy]
        return 3.2 if dy <= -4 else None
    if kind == "honey":
        if dy > 0:
            return None
        if dy == 0:
            return 0.5
        if dy == -1:
            return 0.5
        return 1.0
    raise ValueError(kind)


def clear_for_jump(grid, a, b, kind):
    """路径上不能有方块挡着（保守：中间列的方块都算挡路）。"""
    ax, ay, az = a
    bx, by, bz = b
    dx, dy, dz = bx - ax, by - ay, bz - az
    # 向上：起跳点头顶要有空间；史莱姆弹得高，检查得更高
    if dy >= 1:
        top = ay + 2 + (dy if kind == "slime" else 0)
        for yy in range(ay + 2, top + 1):
            if not is_passable(grid.get((ax, yy, az))):
                return False
    # 向下：落点正上方到起跳高度之间必须是空的
    if dy < 0:
        for yy in range(by + 2, ay + 2):
            if not is_passable(grid.get((bx, yy, bz))):
                return False
    # 中间列：按直线采样
    n = max(abs(dx), abs(dz))
    if n >= 2:
        lo = min(ay, by)
        hi = max(ay, by) + 1
        for k in range(1, n):
            cx = ax + round(dx * k / n)
            cz = az + round(dz * k / n)
            if (cx, cz) == (ax, az) or (cx, cz) == (bx, bz):
                continue
            for yy in range(lo, hi + 1):
                if not is_passable(grid.get((cx, yy, cz))):
                    return False
    return True


def can_jump(grid, a, b):
    if a == b:
        return False
    if not is_standable(grid, a) or not is_standable(grid, b):
        return False
    ax, ay, az = a
    bx, by, bz = b
    dx, dy, dz = bx - ax, by - ay, bz - az
    h = hneed(dx, dz)
    if is_climbing(grid, a):
        # 沿梯子/脚手架上下
        if dx == 0 and dz == 0 and abs(dy) == 1:
            return True
        # 侧向跨一步走上/走下平台
        if max(abs(dx), abs(dz)) <= 1 and abs(dy) <= 1:
            if dy == 1:
                return clear_for_jump(grid, a, b, "normal")
            return True
        # 从梯子/脚手架往外跳下
        if -6 <= dy <= 0 and h <= 1.0:
            return clear_for_jump(grid, a, b, "normal")
        return False
    if dx == 0 and dz == 0:
        return False
    below = grid.get((ax, ay - 1, az))
    if below in ICE_BLOCKS:
        kind = "ice"
    elif below == SLIME_BLOCK:
        kind = "slime"
    elif below == HONEY_BLOCK:
        kind = "honey"
    else:
        kind = "normal"
    lim = hlimit(kind, dy)
    if lim is None or h > lim + 1e-9:
        return False
    return clear_for_jump(grid, a, b, kind)


def build_columns(grid, size):
    sx, sy, sz = size
    cols = defaultdict(list)
    for x in range(sx):
        for z in range(sz):
            for y in range(0, sy + 1):
                if is_standable(grid, (x, y, z)):
                    cols[(x, z)].append(y)
    return cols


def neighbors(grid, cols, size, a):
    sx, sy, sz = size
    ax, ay, az = a
    out = []
    for dx in range(-5, 6):
        tx = ax + dx
        if tx < 0 or tx >= sx:
            continue
        for dz in range(-5, 6):
            tz = az + dz
            if tz < 0 or tz >= sz:
                continue
            ys = cols.get((tx, tz))
            if not ys:
                continue
            for ty in ys:
                if tx == ax and tz == az and ty == ay:
                    continue
                if ty - ay > 3:
                    continue
                b = (tx, ty, tz)
                if can_jump(grid, a, b):
                    out.append(b)
    return out


def reverse_neighbors(grid, cols, size, b):
    """能一步跳到 b 的所有位置。"""
    sx, sy, sz = size
    bx, by, bz = b
    out = []
    for dx in range(-5, 6):
        ax = bx + dx
        if ax < 0 or ax >= sx:
            continue
        for dz in range(-5, 6):
            az = bz + dz
            if az < 0 or az >= sz:
                continue
            ys = cols.get((ax, az))
            if not ys:
                continue
            for ay in ys:
                if ay == by and dx == 0 and dz == 0:
                    continue
                a = (ax, ay, az)
                if can_jump(grid, a, b):
                    out.append(a)
    return out


def search_from(grid, cols, size, src):
    """Dijkstra：返回 {位置: 最短路线长度} 和路径前驱。"""
    dist = {src: 0.0}
    prev = {}
    pq = [(0.0, src)]
    while pq:
        d, cur = heapq.heappop(pq)
        if d > dist.get(cur, float("inf")):
            continue
        for nxt in neighbors(grid, cols, size, cur):
            nd = d + math.dist(cur, nxt)
            if nd < dist.get(nxt, float("inf")):
                dist[nxt] = nd
                prev[nxt] = cur
                heapq.heappush(pq, (nd, nxt))
    return dist, prev


def reach_to(grid, cols, size, dst):
    """从哪些位置可以跳到 dst（反向搜索）。"""
    seen = {dst}
    q = deque([dst])
    while q:
        cur = q.popleft()
        for prv in reverse_neighbors(grid, cols, size, cur):
            if prv not in seen:
                seen.add(prv)
                q.append(prv)
    return seen


# ---------------------------------------------------------------------------
# 地图构建器
# ---------------------------------------------------------------------------

class Course:
    def __init__(self, mid, name, difficulty, tags, description, time_limit=0):
        self.id = mid
        self.name = name
        self.difficulty = difficulty
        self.tags = list(tags)
        self.description = description
        self.time_limit = time_limit
        self.blocks = {}
        self.start = None
        self.checkpoints = []
        self.finish = None
        self.spawn_yaw = 0

    # 坐标约定：top 是这一层方块的 y；人站在 top+1
    def pad(self, x0, x1, z0, z1, top, block):
        for x in range(x0, x1 + 1):
            for z in range(z0, z1 + 1):
                self.blocks[(x, top, z)] = block

    def one(self, x, top, z, block):
        self.blocks[(x, top, z)] = block

    def box(self, x0, x1, y0, y1, z0, z1, block):
        for x in range(x0, x1 + 1):
            for y in range(y0, y1 + 1):
                for z in range(z0, z1 + 1):
                    self.blocks[(x, y, z)] = block

    def to_dict(self):
        if self.start is None or self.finish is None:
            raise ValueError("%s 缺少起点或终点" % self.id)
        points = [self.start, self.finish] + list(self.checkpoints)
        xs = [x for (x, _, _) in self.blocks] + [p[0] for p in points]
        zs = [z for (_, _, z) in self.blocks] + [p[2] for p in points]
        ys = [y for (_, y, _) in self.blocks] + [p[1] for p in points]
        minx, maxx = min(xs), max(xs)
        minz, maxz = min(zs), max(zs)
        miny = min(ys)
        maxy = max(max(ys), max(p[1] + 1 for p in points))
        sx, sy, sz = maxx - minx + 1, maxy - miny + 1, maxz - minz + 1
        if sx > MAX_SX or sz > MAX_SZ or sy > MAX_SY:
            raise ValueError("%s 尺寸超限: %dx%dx%d" % (self.id, sx, sy, sz))
        used = sorted({b for b in self.blocks.values()})
        palette = {}
        for block in sorted(used, key=lambda b: BLOCK_CHARS[b]):
            palette[BLOCK_CHARS[block]] = block
        layers = []
        for y in range(miny, maxy + 1):
            layer = []
            for z in range(minz, maxz + 1):
                row = []
                for x in range(minx, maxx + 1):
                    b = self.blocks.get((x, y, z))
                    row.append(BLOCK_CHARS[b] if b else ".")
                layer.append("".join(row))
            layers.append(layer)

        def local(p):
            return [p[0] - minx, p[1] - miny, p[2] - minz]

        return {
            "id": self.id,
            "name": self.name,
            "difficulty": self.difficulty,
            "tags": self.tags,
            "description": self.description,
            "size": [sx, sy, sz],
            "palette": palette,
            "layers": layers,
            "start": local(self.start),
            "checkpoints": [local(p) for p in self.checkpoints],
            "finish": local(self.finish),
            "spawn_yaw": self.spawn_yaw,
            "time_limit": self.time_limit,
        }


def map_classic_steps():
    c = Course("classic_steps", "经典台阶", "入门", ["经典", "台阶"],
               "石台和木板交替，一小步一小步往上跳，适合热身。")
    c.pad(0, 3, 0, 3, 1, STONE)
    c.pad(5, 8, 0, 3, 1, OAK_PLANKS)
    c.pad(11, 14, 0, 3, 1, STONE_BRICKS)
    c.pad(16, 19, 0, 3, 2, OAK_PLANKS)
    c.pad(22, 25, 0, 3, 2, STONE_BRICKS)
    c.pad(27, 30, 0, 3, 3, OAK_PLANKS)
    c.pad(27, 30, 5, 8, 3, STONE)
    c.pad(27, 30, 10, 13, 4, STONE_BRICKS)
    c.pad(32, 35, 10, 13, 4, OAK_PLANKS)
    c.pad(37, 40, 10, 13, 5, STONE_BRICKS)
    c.pad(37, 40, 15, 18, 5, STONE)
    c.pad(42, 45, 15, 18, 5, STONE_BRICKS)
    c.start = (1, 2, 1)
    c.checkpoints = [(16, 3, 1), (33, 5, 11)]
    c.finish = (43, 6, 16)
    c.spawn_yaw = -90
    return c


def map_ice_slide():
    c = Course("ice_slide", "冰面滑行", "进阶", ["冰面", "滑行"],
               "在浮冰上助跑起跳，跨过四格空隙，落到石台上停下。")
    c.pad(0, 4, 0, 4, 1, STONE)
    c.pad(5, 13, 0, 4, 1, PACKED_ICE)
    c.pad(18, 23, 0, 4, 1, STONE_BRICKS)
    c.pad(18, 22, 5, 13, 1, PACKED_ICE)
    c.pad(18, 22, 18, 23, 1, STONE_BRICKS)
    c.pad(23, 31, 18, 22, 2, PACKED_ICE)
    c.pad(36, 41, 18, 22, 2, STONE_BRICKS)
    c.pad(36, 40, 9, 17, 3, PACKED_ICE)
    c.pad(34, 41, 0, 4, 3, STONE_BRICKS)
    c.start = (1, 2, 1)
    c.checkpoints = [(19, 2, 1), (19, 2, 19), (37, 3, 19)]
    c.finish = (37, 4, 2)
    c.spawn_yaw = -90
    return c


def map_slime_bounce():
    c = Course("slime_bounce", "史莱姆弹跳", "进阶", ["史莱姆", "弹跳"],
               "踩上史莱姆块后按住跳跃键就能弹上高台，到顶再松一点。")
    c.pad(0, 4, 0, 4, 1, STONE_BRICKS)
    c.pad(7, 9, 1, 3, 1, SLIME_BLOCK)
    c.pad(11, 13, 1, 3, 4, MOSSY)
    c.pad(16, 18, 1, 3, 4, SLIME_BLOCK)
    c.pad(16, 18, 5, 7, 7, MOSSY)
    c.pad(16, 18, 10, 12, 7, SLIME_BLOCK)
    c.pad(13, 15, 10, 12, 10, MOSSY)
    c.pad(13, 15, 15, 17, 10, SLIME_BLOCK)
    c.pad(9, 11, 15, 17, 13, STONE_BRICKS)
    c.pad(2, 7, 15, 20, 10, QUARTZ)
    c.start = (2, 2, 2)
    c.checkpoints = [(12, 5, 2), (14, 11, 11), (10, 14, 16)]
    c.finish = (4, 11, 17)
    c.spawn_yaw = -90
    return c


def map_honey_scaffold():
    c = Course("honey_scaffold", "蜂蜜脚手架", "进阶", ["蜂蜜", "攀爬"],
               "蜂蜜上跳不起来只能慢走，走到尽头钻进脚手架，按住跳跃往上爬。")
    c.pad(0, 4, 0, 4, 1, STONE_BRICKS)
    c.pad(5, 14, 1, 2, 1, HONEY_BLOCK)
    c.pad(15, 19, 0, 3, 1, SANDSTONE)
    c.box(18, 18, 2, 11, 1, 1, SCAFFOLDING_BLOCK)
    c.pad(19, 23, 0, 4, 10, SANDSTONE)
    c.pad(24, 31, 1, 2, 10, HONEY_BLOCK)
    c.pad(32, 36, 0, 4, 9, SANDSTONE)
    c.box(35, 35, 10, 18, 1, 1, SCAFFOLDING_BLOCK)
    c.pad(36, 40, 0, 4, 17, QUARTZ)
    c.start = (2, 2, 2)
    c.checkpoints = [(17, 2, 2), (21, 11, 2), (34, 10, 2)]
    c.finish = (38, 18, 2)
    c.spawn_yaw = -90
    return c


def map_ladder_climb():
    c = Course("ladder_climb", "梯子高塔", "入门", ["梯子", "攀爬"],
               "顺着墙上的梯子一层层往上爬，一共三层，爬到塔顶就到终点。")
    c.pad(0, 6, 0, 6, 1, OAK_PLANKS)
    c.box(6, 6, 1, 8, 2, 4, OAK_LOG)
    c.box(5, 5, 2, 7, 3, 3, LADDER_BLOCK)
    c.pad(0, 4, 0, 6, 6, OAK_PLANKS)
    c.box(1, 2, 6, 14, 5, 5, OAK_LOG)
    c.box(2, 2, 7, 13, 4, 4, LADDER_BLOCK)
    c.pad(3, 7, 0, 6, 12, OAK_PLANKS)
    c.box(7, 7, 12, 20, 2, 4, OAK_LOG)
    c.box(6, 6, 13, 19, 3, 3, LADDER_BLOCK)
    c.pad(0, 5, 0, 6, 18, OAK_PLANKS)
    c.pad(0, 2, 0, 2, 19, QUARTZ)
    c.start = (2, 2, 2)
    c.checkpoints = [(2, 7, 2), (5, 13, 2), (4, 19, 2)]
    c.finish = (1, 20, 1)
    c.spawn_yaw = -90
    return c


def map_precision_hops():
    c = Course("precision_hops", "精准小跳", "高手", ["精准", "小平台"],
               "一块块悬空的小石头，有的只隔一格，有的要斜着跳，看准再起跳。")
    c.pad(0, 2, 0, 2, 1, STONE_BRICKS)
    c.one(4, 1, 1, QUARTZ)
    c.one(7, 1, 2, QUARTZ)
    c.one(10, 1, 4, PRISMARINE)
    c.pad(12, 13, 5, 6, 2, QUARTZ)
    c.one(16, 2, 5, STONE_BRICKS)
    c.one(18, 3, 7, PRISMARINE)
    c.one(21, 3, 8, QUARTZ)
    c.one(23, 4, 10, STONE_BRICKS)
    c.pad(25, 26, 11, 12, 4, QUARTZ)
    c.one(29, 4, 13, STONE_BRICKS)
    c.one(31, 5, 15, PRISMARINE)
    c.one(34, 5, 14, STONE_BRICKS)
    c.one(36, 4, 12, QUARTZ)
    c.one(38, 3, 10, QUARTZ)
    c.pad(40, 41, 8, 9, 3, STONE_BRICKS)
    c.one(43, 2, 6, QUARTZ)
    c.pad(44, 46, 4, 6, 1, QUARTZ)
    c.start = (1, 2, 1)
    c.checkpoints = [(13, 3, 6), (26, 5, 12), (41, 4, 8)]
    c.finish = (45, 2, 5)
    c.spawn_yaw = -90
    return c


def map_spiral_tower():
    c = Course("spiral_tower", "螺旋塔", "进阶", ["螺旋", "高塔"],
               "顺着石柱盘旋而上，一格一格跳到塔顶。")
    ring = [(2, 2), (3, 2), (4, 2), (5, 2), (6, 2), (6, 3), (6, 4), (6, 5),
            (6, 6), (5, 6), (4, 6), (3, 6), (2, 6), (2, 5), (2, 4), (2, 3)]
    for i in range(24):
        x, z = ring[i % 16]
        block = OAK_PLANKS if i % 4 < 2 else STONE_BRICKS
        c.one(x, 1 + i, z, block)
    c.box(3, 5, 1, 24, 3, 5, STONE_BRICKS)
    c.pad(0, 1, 2, 3, 1, STONE_BRICKS)
    c.pad(7, 9, 4, 6, 24, QUARTZ)
    c.start = (1, 2, 2)
    c.checkpoints = [(6, 10, 6), (2, 14, 6), (2, 18, 2)]
    c.finish = (8, 25, 5)
    c.spawn_yaw = -90
    return c


def map_sky_islands():
    c = Course("sky_islands", "浮空岛", "进阶", ["浮空岛", "综合"],
               "在浮空岛之间跳来跳去，中间要借史莱姆弹上去、在冰上滑一段。")
    c.pad(0, 4, 0, 4, 1, GRASS)
    c.pad(7, 11, 0, 4, 1, STONE)
    c.pad(13, 17, 1, 5, 2, GRASS)
    c.pad(18, 20, 2, 4, 2, SLIME_BLOCK)
    c.pad(22, 26, 1, 5, 4, STONE_BRICKS)
    c.pad(21, 25, 8, 12, 3, GRASS)
    c.pad(26, 32, 9, 11, 3, PACKED_ICE)
    c.pad(36, 41, 8, 12, 3, GRASS)
    c.pad(43, 46, 8, 12, 4, QUARTZ)
    c.start = (2, 2, 2)
    c.checkpoints = [(9, 2, 2), (15, 3, 3), (24, 5, 3), (23, 4, 10), (38, 4, 10)]
    c.finish = (44, 5, 10)
    c.spawn_yaw = -90
    return c


def map_maze_branch():
    c = Course("maze_branch", "迷宫分支", "进阶", ["迷宫", "分支"],
               "平台之间有很多岔路，其中三条是死路，只有一条能走到终点。")
    pads = [(0, 0), (1, 0), (2, 0), (3, 0), (3, 1), (3, 2), (4, 2), (5, 2),
            (5, 3), (5, 4),
            (1, 1), (1, 2), (4, 0), (5, 0), (3, 3), (3, 4)]
    for i, j in pads:
        c.pad(4 * i, 4 * i + 1, 4 * j, 4 * j + 1, 1, STONE_BRICKS)
    for i in range(5):
        for j in range(4):
            c.box(4 * i + 2, 4 * i + 3, 1, 3, 4 * j + 2, 4 * j + 3, OAK_LOG)
    c.start = (1, 2, 1)
    c.checkpoints = [(13, 2, 1), (13, 2, 9), (21, 2, 13)]
    c.finish = (21, 2, 17)
    c.spawn_yaw = -90
    return c


def map_speed_run_30s():
    c = Course("speed_run_30s", "三十秒竞速", "入门", ["竞速", "短图"],
               "一条平直的短跑道，三十秒内一直往前冲就能到终点。",
               time_limit=30)
    c.pad(0, 2, 0, 2, 1, STONE)
    c.pad(5, 7, 0, 2, 1, OAK_PLANKS)
    c.pad(10, 12, 1, 3, 1, STONE_BRICKS)
    c.pad(14, 16, 1, 3, 2, SANDSTONE)
    c.pad(19, 21, 1, 3, 2, STONE_BRICKS)
    c.pad(24, 26, 0, 2, 2, OAK_PLANKS)
    c.pad(28, 30, 0, 2, 3, STONE)
    c.pad(33, 35, 0, 2, 3, STONE_BRICKS)
    c.pad(38, 40, 0, 2, 2, OAK_PLANKS)
    c.pad(43, 46, 0, 3, 2, QUARTZ)
    c.start = (1, 2, 1)
    c.checkpoints = [(20, 3, 2), (34, 4, 1)]
    c.finish = (45, 3, 2)
    c.spawn_yaw = -90
    return c


def map_long_challenge():
    c = Course("long_challenge", "长途挑战", "高手", ["长图", "综合"],
               "台阶、大空隙、冰面滑行、史莱姆弹跳、蜂蜜慢走和梯子都会遇到，全程一百多格。")
    # A：起步，石阶和平地跳（往 +x）
    c.pad(1, 4, 2, 5, 1, STONE)
    c.pad(7, 9, 2, 5, 1, STONE_BRICKS)
    c.pad(12, 14, 2, 5, 2, OAK_PLANKS)
    c.pad(17, 19, 2, 5, 2, OAK_PLANKS)
    c.pad(22, 24, 2, 5, 3, STONE_BRICKS)
    c.pad(27, 29, 2, 5, 3, STONE_BRICKS)
    c.pad(30, 38, 2, 5, 3, PACKED_ICE)
    c.pad(43, 46, 2, 8, 3, STONE_BRICKS)
    # B：往 +z，台阶 + 史莱姆上高台
    c.pad(43, 45, 11, 13, 3, STONE_BRICKS)
    c.pad(43, 45, 16, 18, 4, OAK_PLANKS)
    c.pad(43, 45, 21, 23, 4, SLIME_BLOCK)
    c.pad(43, 45, 25, 27, 7, STONE_BRICKS)
    # C：往 -x，蜂蜜桥 + 下坡
    c.pad(38, 41, 25, 28, 7, STONE_BRICKS)
    c.pad(30, 37, 26, 28, 7, HONEY_BLOCK)
    c.pad(25, 29, 25, 28, 7, STONE_BRICKS)
    c.pad(20, 22, 25, 28, 6, STONE_BRICKS)
    c.pad(16, 18, 25, 28, 5, OAK_PLANKS)
    c.pad(12, 14, 25, 28, 4, OAK_PLANKS)
    c.pad(7, 10, 24, 28, 3, STONE_BRICKS)
    # D：梯子上高台，再走到终点
    c.pad(7, 10, 30, 33, 3, OAK_PLANKS)
    c.box(7, 9, 3, 13, 34, 34, OAK_LOG)
    c.box(8, 8, 4, 12, 33, 33, LADDER_BLOCK)
    c.pad(5, 10, 29, 32, 11, STONE_BRICKS)
    c.pad(0, 4, 29, 33, 11, QUARTZ)
    c.start = (2, 2, 3)
    c.checkpoints = [(28, 4, 3), (45, 4, 5), (44, 8, 26), (9, 4, 26), (8, 12, 30)]
    c.finish = (2, 12, 31)
    c.spawn_yaw = -90
    return c


def map_two_lane_race():
    c = Course("two_lane_race", "双人竞速", "入门", ["双人", "竞速"],
               "左右两条一模一样的跑道，起点和终点共用，可以和朋友同时开跑。",
               time_limit=60)
    c.pad(0, 3, 0, 9, 1, STONE)
    lanes = [
        (6, 8, 1, OAK_PLANKS),
        (10, 12, 2, STONE_BRICKS),
        (15, 17, 2, OAK_PLANKS),
        (20, 22, 2, STONE_BRICKS),
        (23, 25, 3, OAK_PLANKS),
        (28, 30, 3, STONE_BRICKS),
        (33, 35, 2, OAK_PLANKS),
        (38, 40, 2, STONE_BRICKS),
    ]
    for x0, x1, top, block in lanes:
        c.pad(x0, x1, 0, 2, top, block)
        c.pad(x0, x1, 7, 9, top, block)
    c.pad(43, 46, 0, 9, 2, QUARTZ)
    c.start = (2, 2, 4)
    # 两条跑道互不相通，检查点没法按单条顺序共用；只靠终点和 60 秒限时判定
    c.checkpoints = []
    c.finish = (44, 3, 4)
    c.spawn_yaw = -90
    return c


def map_sakura_steps():
    c = Course("sakura_steps", "樱花梯田", "入门", ["樱花", "台阶"],
               "踩着樱花木板和草地一阶阶往上，中间穿过一条矮矮的樱花走廊，最后爬梯子到花亭。")
    c.pad(0, 3, 0, 4, 1, CHERRY_PLANKS)
    c.pad(6, 9, 0, 4, 1, GRASS)
    c.pad(11, 14, 0, 4, 2, CHERRY_PLANKS)
    c.pad(17, 20, 0, 4, 2, CHERRY_LOG)
    c.pad(22, 31, 1, 3, 2, CHERRY_PLANKS)
    c.box(22, 30, 5, 5, 1, 3, CHERRY_LOG)
    c.pad(35, 38, 0, 4, 2, CHERRY_PLANKS)
    c.pad(41, 44, 0, 3, 3, CHERRY_PLANKS)
    c.box(46, 46, 3, 11, 1, 2, CHERRY_LOG)
    c.box(45, 45, 4, 11, 1, 1, LADDER_BLOCK)
    c.pad(40, 44, 0, 2, 10, CHERRY_PLANKS)
    c.start = (1, 2, 1)
    c.checkpoints = [(26, 3, 2), (42, 4, 1)]
    c.finish = (42, 11, 1)
    c.spawn_yaw = -90
    return c


def map_deepslate_hall():
    c = Course("deepslate_hall", "深板岩回廊", "入门", ["回廊", "低矮通道"],
               "钻过一盏盏海晶灯照亮的矮回廊，再顺着脚手架爬上深板岩高台。")
    c.pad(0, 3, 0, 4, 1, DEEPSLATE_BRICKS)
    c.pad(6, 9, 0, 4, 1, DEEPSLATE_BRICKS)
    c.pad(12, 15, 0, 4, 2, AMETHYST_BLOCK)
    c.pad(18, 27, 1, 3, 2, DEEPSLATE_BRICKS)
    c.box(18, 27, 5, 5, 1, 3, DEEPSLATE_BRICKS)
    c.one(20, 5, 1, SEA_LANTERN)
    c.one(23, 5, 3, SEA_LANTERN)
    c.one(26, 5, 1, SEA_LANTERN)
    c.pad(30, 33, 0, 4, 2, AMETHYST_BLOCK)
    c.box(33, 33, 3, 9, 1, 1, SCAFFOLDING_BLOCK)
    c.pad(34, 41, 0, 4, 8, DEEPSLATE_BRICKS)
    c.start = (1, 2, 1)
    c.checkpoints = [(22, 3, 2), (37, 9, 2)]
    c.finish = (40, 9, 2)
    c.spawn_yaw = -90
    return c


def map_amethyst_corners():
    c = Course("amethyst_corners", "紫晶转角", "进阶", ["转角", "精准"],
               "紫晶平台之间不停拐弯，单格落点一个接一个，最后从冰面上一跃而过。")
    c.pad(0, 3, 0, 3, 1, BLACKSTONE_BRICKS)
    c.pad(7, 9, 1, 3, 1, AMETHYST_BLOCK)
    c.pad(7, 9, 6, 8, 1, SEA_LANTERN)
    c.pad(12, 14, 6, 8, 2, BLACKSTONE_BRICKS)
    c.one(17, 2, 10, AMETHYST_BLOCK)
    c.one(20, 2, 8, AMETHYST_BLOCK)
    c.one(22, 3, 10, SEA_LANTERN)
    c.one(25, 3, 12, AMETHYST_BLOCK)
    c.pad(25, 27, 15, 17, 3, SEA_LANTERN)
    c.pad(30, 32, 15, 17, 4, BLACKSTONE_BRICKS)
    c.one(35, 4, 13, AMETHYST_BLOCK)
    c.one(36, 5, 10, SEA_LANTERN)
    c.one(34, 6, 8, BLACKSTONE_BRICKS)
    c.one(31, 6, 10, AMETHYST_BLOCK)
    c.one(29, 7, 12, SEA_LANTERN)
    c.pad(24, 26, 12, 14, 7, AMETHYST_BLOCK)
    c.pad(21, 23, 12, 14, 7, PACKED_ICE)
    c.pad(13, 16, 12, 14, 7, SEA_LANTERN)
    c.pad(9, 11, 12, 14, 8, BLACKSTONE_BRICKS)
    c.pad(4, 7, 12, 14, 9, AMETHYST_BLOCK)
    c.start = (1, 2, 1)
    c.checkpoints = [(13, 3, 7), (26, 4, 16), (25, 8, 13)]
    c.finish = (5, 10, 13)
    c.spawn_yaw = -90
    return c


def map_frost_bridge():
    c = Course("frost_bridge", "寒冰蜜桥", "进阶", ["冰面", "蜂蜜", "组合"],
               "冰面助跑大跳、史莱姆弹上高台、蜂蜜上慢吞吞走过长桥，再爬脚手架登顶。")
    c.pad(0, 3, 0, 4, 1, DEEPSLATE_BRICKS)
    c.pad(4, 10, 1, 3, 1, PACKED_ICE)
    c.pad(15, 18, 1, 3, 1, SEA_LANTERN)
    c.pad(21, 24, 1, 3, 2, DEEPSLATE_BRICKS)
    c.pad(26, 28, 1, 3, 2, SLIME_BLOCK)
    c.pad(26, 28, 6, 8, 4, DEEPSLATE_BRICKS)
    c.pad(26, 28, 9, 10, 4, HONEY_BLOCK)
    c.pad(29, 35, 9, 10, 4, HONEY_BLOCK)
    c.pad(36, 39, 9, 10, 4, SEA_LANTERN)
    c.pad(36, 39, 13, 15, 5, DEEPSLATE_BRICKS)
    c.box(37, 37, 6, 13, 14, 14, SCAFFOLDING_BLOCK)
    c.pad(33, 36, 13, 15, 12, AMETHYST_BLOCK)
    c.start = (1, 2, 1)
    c.checkpoints = [(22, 3, 2), (27, 5, 7), (35, 13, 14)]
    c.finish = (34, 13, 14)
    c.spawn_yaw = -90
    return c


def map_sakura_spire():
    c = Course("sakura_spire", "樱花树塔", "进阶", ["高塔", "梯子", "脚手架"],
               "围着樱花树干往上爬：先走梯子，再钻脚手架，最后在树顶平台上敲钟。")
    c.pad(0, 10, 0, 10, 1, CHERRY_PLANKS)
    c.box(8, 10, 2, 20, 8, 10, CHERRY_LOG)
    c.box(7, 7, 2, 8, 9, 9, LADDER_BLOCK)
    c.pad(2, 6, 6, 12, 7, CHERRY_PLANKS)
    c.box(3, 3, 8, 16, 6, 6, SCAFFOLDING_BLOCK)
    c.pad(0, 6, 1, 5, 15, CHERRY_PLANKS)
    c.box(5, 5, 16, 25, 4, 4, CHERRY_LOG)
    c.box(4, 4, 16, 24, 4, 4, LADDER_BLOCK)
    c.pad(0, 3, 1, 6, 23, CHERRY_PLANKS)
    c.pad(0, 2, 4, 6, 24, AMETHYST_BLOCK)
    c.start = (1, 2, 1)
    c.checkpoints = [(4, 8, 9), (3, 16, 3), (2, 24, 3)]
    c.finish = (1, 25, 5)
    c.spawn_yaw = -45
    return c


def map_blackstone_gauntlet():
    c = Course("blackstone_gauntlet", "黑石试炼", "高手", ["长图", "综合", "精准"],
               "黑石堡垒里的综合试炼：四格远跳、单格落点、矮回廊、史莱姆、梯子和冰面大跳。",
               time_limit=90)
    c.pad(0, 3, 0, 3, 1, BLACKSTONE_BRICKS)
    c.pad(7, 10, 0, 3, 1, OBSIDIAN)
    c.one(14, 1, 2, SEA_LANTERN)
    c.one(18, 1, 4, BLACKSTONE_BRICKS)
    c.one(18, 1, 8, OBSIDIAN)
    c.one(20, 2, 10, SEA_LANTERN)
    c.pad(20, 23, 12, 14, 2, BLACKSTONE_BRICKS)
    c.pad(26, 36, 12, 14, 2, BLACKSTONE_BRICKS)
    c.box(26, 35, 5, 5, 12, 14, BLACKSTONE_BRICKS)
    c.one(30, 5, 13, SEA_LANTERN)
    c.pad(39, 42, 12, 14, 1, BLACKSTONE_BRICKS)
    c.pad(39, 42, 17, 19, 1, SLIME_BLOCK)
    c.pad(39, 42, 21, 24, 4, BLACKSTONE_BRICKS)
    c.box(44, 44, 5, 14, 21, 23, OBSIDIAN)
    c.box(43, 43, 5, 13, 22, 22, LADDER_BLOCK)
    c.pad(38, 42, 21, 24, 12, AMETHYST_BLOCK)
    c.pad(34, 37, 21, 24, 12, PACKED_ICE)
    c.pad(26, 29, 21, 24, 12, QUARTZ)
    c.start = (1, 2, 1)
    c.checkpoints = [(21, 3, 13), (31, 3, 13), (40, 5, 22), (41, 13, 22)]
    c.finish = (27, 13, 22)
    c.spawn_yaw = -90
    return c


def map_sky_bridge_sprint():
    c = Course("sky_bridge_sprint", "天桥冲刺", "高手", ["长图", "冲刺", "综合"],
               "一路冲刺：四格远跳、拐弯、冰面五格大跳、史莱姆、矮棚和蜂蜜桥，最后爬梯子上终点。",
               time_limit=120)
    c.pad(0, 3, 0, 3, 1, GRASS)
    c.pad(7, 9, 0, 3, 1, OAK_PLANKS)
    c.pad(13, 15, 0, 3, 1, STONE_BRICKS)
    c.pad(13, 15, 7, 10, 1, OAK_PLANKS)
    c.pad(19, 22, 7, 9, 1, GRASS)
    c.pad(25, 28, 7, 9, 2, QUARTZ)
    c.pad(29, 35, 7, 9, 2, PACKED_ICE)
    c.pad(40, 43, 7, 9, 2, SEA_LANTERN)
    c.pad(40, 43, 13, 16, 2, STONE_BRICKS)
    c.pad(40, 43, 19, 22, 3, OAK_PLANKS)
    c.pad(40, 43, 24, 26, 3, SLIME_BLOCK)
    c.pad(40, 43, 29, 32, 5, GRASS)
    c.pad(32, 39, 30, 32, 5, STONE_BRICKS)
    c.box(33, 38, 8, 8, 30, 32, OAK_LOG)
    c.pad(26, 29, 30, 32, 4, SANDSTONE)
    c.pad(20, 25, 30, 32, 4, HONEY_BLOCK)
    c.pad(15, 19, 30, 32, 4, QUARTZ)
    c.box(14, 14, 4, 16, 30, 32, OAK_LOG)
    c.box(15, 15, 5, 16, 31, 31, LADDER_BLOCK)
    c.pad(16, 20, 30, 32, 14, AMETHYST_BLOCK)
    c.start = (1, 2, 1)
    c.checkpoints = [(20, 2, 8), (41, 4, 21), (36, 6, 31), (17, 5, 31)]
    c.finish = (18, 15, 31)
    c.spawn_yaw = -90
    return c


def map_night_fortress():
    c = Course("night_fortress", "夜石堡垒", "高手", ["堡垒", "低矮通道", "梯子"],
               "从北门冲进夜石堡垒：矮回廊、斜角单格跳、史莱姆弹上城墙，再爬梯子和脚手架登顶。",
               time_limit=120)
    c.pad(0, 3, 34, 38, 1, BLACKSTONE_BRICKS)
    c.pad(0, 3, 27, 30, 1, DEEPSLATE_BRICKS)
    c.pad(0, 3, 22, 24, 2, BLACKSTONE_BRICKS)
    c.pad(0, 2, 14, 19, 2, DEEPSLATE_BRICKS)
    c.box(0, 2, 5, 5, 14, 18, BLACKSTONE_BRICKS)
    c.one(1, 5, 16, SEA_LANTERN)
    c.pad(0, 2, 9, 11, 2, AMETHYST_BLOCK)
    c.pad(6, 8, 9, 11, 2, BLACKSTONE_BRICKS)
    c.one(11, 2, 6, SEA_LANTERN)
    c.one(14, 3, 5, BLACKSTONE_BRICKS)
    c.pad(13, 15, 1, 3, 3, SEA_LANTERN)
    c.pad(18, 20, 1, 3, 3, SLIME_BLOCK)
    c.pad(23, 26, 1, 3, 5, AMETHYST_BLOCK)
    c.box(27, 27, 5, 12, 1, 3, OBSIDIAN)
    c.box(26, 26, 6, 12, 2, 2, LADDER_BLOCK)
    c.pad(22, 25, 1, 3, 11, BLACKSTONE_BRICKS)
    c.box(22, 22, 12, 18, 2, 2, SCAFFOLDING_BLOCK)
    c.pad(17, 21, 1, 3, 17, SEA_LANTERN)
    c.start = (1, 2, 36)
    c.checkpoints = [(1, 3, 16), (14, 4, 2), (24, 6, 2), (24, 12, 2)]
    c.finish = (18, 18, 2)
    c.spawn_yaw = 180
    return c


MAP_BUILDERS = [
    map_classic_steps,
    map_ice_slide,
    map_slime_bounce,
    map_honey_scaffold,
    map_ladder_climb,
    map_precision_hops,
    map_spiral_tower,
    map_sky_islands,
    map_maze_branch,
    map_speed_run_30s,
    map_long_challenge,
    map_two_lane_race,
    map_sakura_steps,
    map_deepslate_hall,
    map_amethyst_corners,
    map_frost_bridge,
    map_sakura_spire,
    map_blackstone_gauntlet,
    map_sky_bridge_sprint,
    map_night_fortress,
]


# ---------------------------------------------------------------------------
# JSON 读写
# ---------------------------------------------------------------------------

def dump_map(data):
    j = lambda v: json.dumps(v, ensure_ascii=False)
    out = ["{"]
    out.append('  "id": %s,' % j(data["id"]))
    out.append('  "name": %s,' % j(data["name"]))
    out.append('  "difficulty": %s,' % j(data["difficulty"]))
    out.append('  "tags": %s,' % j(data["tags"]))
    out.append('  "description": %s,' % j(data["description"]))
    out.append('  "size": [%d, %d, %d],' % tuple(data["size"]))
    pal = ", ".join("%s: %s" % (j(k), j(v))
                    for k, v in data["palette"].items())
    out.append('  "palette": {%s},' % pal)
    out.append('  "layers": [')
    layers = data["layers"]
    for yi, layer in enumerate(layers):
        out.append("    [")
        for zi, row in enumerate(layer):
            comma = "," if zi < len(layer) - 1 else ""
            out.append("      %s%s" % (j(row), comma))
        comma = "," if yi < len(layers) - 1 else ""
        out.append("    ]%s" % comma)
    out.append("  ],")
    out.append('  "start": %s,' % j(data["start"]))
    cps = data["checkpoints"]
    if cps:
        out.append('  "checkpoints": [')
        for i, cp in enumerate(cps):
            out.append("    %s%s" % (j(cp), "," if i < len(cps) - 1 else ""))
        out.append("  ],")
    else:
        out.append('  "checkpoints": [],')
    out.append('  "finish": %s,' % j(data["finish"]))
    out.append('  "spawn_yaw": %s,' % j(data["spawn_yaw"]))
    out.append('  "time_limit": %s' % j(data["time_limit"]))
    out.append("}")
    text = "\n".join(out) + "\n"
    json.loads(text)
    return text


def load_map(path):
    with open(path, "r", encoding="utf-8") as f:
        return json.load(f)


# ---------------------------------------------------------------------------
# 校验
# ---------------------------------------------------------------------------

def grid_from_data(data):
    sx, sy, sz = data["size"]
    pal = data["palette"]
    grid = {}
    for y, layer in enumerate(data["layers"]):
        for z, row in enumerate(layer):
            for x, ch in enumerate(row):
                if ch in (".", " "):
                    continue
                grid[(x, y, z)] = pal[ch]
    return grid


def validate_map(data, filename):
    errors = []
    e = errors.append

    expected = {"id", "name", "difficulty", "tags", "description", "size",
                "palette", "layers", "start", "checkpoints", "finish"}
    missing = expected - set(data)
    if missing:
        e("缺少字段: %s" % sorted(missing))
        return errors, None

    mid = data.get("id")
    if not isinstance(mid, str) or not re.fullmatch(r"[a-z][a-z0-9_]{2,30}", mid):
        e("id 不合法: %r" % (mid,))
    elif filename != mid + ".json":
        e("文件名 %s 和 id %s 不一致" % (filename, mid))
    if not isinstance(data.get("name"), str) or not data["name"].strip():
        e("name 为空")
    if data.get("difficulty") not in DIFFICULTIES:
        e("difficulty 不对: %r" % (data.get("difficulty"),))
    tags = data.get("tags")
    if (not isinstance(tags, list) or not (2 <= len(tags) <= 4)
            or any(not isinstance(t, str) or not t.strip() for t in tags)
            or len(set(tags)) != len(tags)):
        e("tags 需要 2-4 个不重复的非空字符串: %r" % (tags,))
    if not isinstance(data.get("description"), str) or not data["description"].strip():
        e("description 为空")

    size = data.get("size")
    if (not isinstance(size, list) or len(size) != 3
            or any(not isinstance(v, int) or v <= 0 for v in size)):
        e("size 不合法: %r" % (size,))
        return errors, None
    sx, sy, sz = size
    if sx > MAX_SX or sz > MAX_SZ or sy > MAX_SY:
        e("尺寸超限: %dx%dx%d（上限 %dx%dx%d）" % (sx, sy, sz, MAX_SX, MAX_SY, MAX_SZ))

    pal = data.get("palette")
    if not isinstance(pal, dict) or not pal:
        e("palette 为空或不是对象")
        return errors, None
    for ch, block in pal.items():
        if not isinstance(ch, str) or len(ch) != 1 or ch in (".", " "):
            e("palette 字符不合法: %r" % (ch,))
        if block not in BLOCK_CHARS:
            e("palette 里有不在原版白名单的方块: %r" % (block,))
    if len(set(pal.values())) != len(pal):
        e("palette 里有重复方块")

    layers = data.get("layers")
    if not isinstance(layers, list):
        e("layers 不是数组")
        return errors, None
    if len(layers) != sy:
        e("layers 层数 %d != sy %d" % (len(layers), sy))
    used_chars = set()
    for y, layer in enumerate(layers):
        if not isinstance(layer, list) or len(layer) != sz:
            e("第 %d 层行数不对（应为 %d）" % (y, sz))
            continue
        for z, row in enumerate(layer):
            if not isinstance(row, str) or len(row) != sx:
                e("第 %d 层第 %d 行长度不对（应为 %d）" % (y, z, sx))
                continue
            for ch in row:
                if ch in (".", " "):
                    continue
                if ch not in pal:
                    e("第 %d 层第 %d 行出现 palette 之外的字符 %r" % (y, z, ch))
                used_chars.add(ch)
    unused = set(pal) - used_chars
    if unused:
        e("palette 里有没有用到的字符: %s" % sorted(unused))

    def check_point(name, p, allow_same=None):
        if (not isinstance(p, list) or len(p) != 3
                or any(not isinstance(v, int) for v in p)):
            e("%s 坐标格式不对: %r" % (name, p))
            return None
        x, y, z = p
        if not (0 <= x < sx and 0 <= y < sy and 0 <= z < sz):
            e("%s 超出地图范围: %r" % (name, p))
            return None
        return (x, y, z)

    if errors:
        return errors, None

    # 所有层维度正确后再解析方块
    grid = grid_from_data(data)

    # 梯子要贴着实体方块
    for (x, y, z), block in grid.items():
        if block == LADDER:
            ok = any(is_solid(grid.get((x + dx, y, z + dz)))
                     for dx, dz in ((1, 0), (-1, 0), (0, 1), (0, -1)))
            if not ok:
                e("梯子在 %s 没有贴着实体方块" % ((x, y, z),))

    start = check_point("start", data["start"])
    finish = check_point("finish", data["finish"])
    raw_cps = data["checkpoints"]
    if not isinstance(raw_cps, list):
        e("checkpoints 不是数组")
        raw_cps = []
    cps = []
    for i, cp in enumerate(raw_cps):
        p = check_point("checkpoints[%d]" % i, cp)
        if p is not None:
            cps.append(p)
    if start is None or finish is None:
        return errors, None

    for label, p in [("start", start), ("finish", finish)] + \
            [("checkpoint %d" % i, p) for i, p in enumerate(cps)]:
        x, y, z = p
        if grid.get(p) is not None:
            e("%s 脚的位置不是空气: %s" % (label, p))
        if grid.get((x, y + 1, z)) is not None:
            e("%s 头顶不是空气: %s" % (label, p))
        if not is_solid(grid.get((x, y - 1, z))):
            e("%s 下面不是实体方块: %s" % (label, p))

    if start == finish:
        e("起点和终点是同一个位置")
    if len(set(cps)) != len(cps):
        e("检查点有重复")
    for i, p in enumerate(cps):
        if p == start or p == finish:
            e("检查点 %d 和起点/终点重合" % i)

    yaw = data.get("spawn_yaw", 0)
    if not isinstance(yaw, (int, float)):
        e("spawn_yaw 不是数字")
    tl = data.get("time_limit", 0)
    if not isinstance(tl, int) or tl < 0:
        e("time_limit 不合法: %r" % (tl,))

    if errors:
        return errors, None

    cols = build_columns(grid, (sx, sy, sz))
    dist, prev = search_from(grid, cols, (sx, sy, sz), start)
    reach_back = reach_to(grid, cols, (sx, sy, sz), finish)

    if finish not in dist:
        e("从起点跳不到终点")
    for i, p in enumerate(cps):
        if p not in dist:
            e("检查点 %d 从起点到不了: %s" % (i, p))
        if p not in reach_back:
            e("检查点 %d 到不了终点: %s" % (i, p))

    # 检查点必须按地图里的顺序能依次走到：起点 → 检查点 1 → ... → 终点
    route = [start] + cps + [finish]

    def route_label(i):
        if i == 0:
            return "起点"
        if i == len(route) - 1:
            return "终点"
        return "检查点 %d" % i

    for i in range(len(route) - 1):
        a, b = route[i], route[i + 1]
        if i == 0:
            ok = b in dist
        else:
            ok = a in reach_to(grid, cols, (sx, sy, sz), b)
        if not ok:
            e("%s 不能按顺序走到 %s: %s -> %s" % (
                route_label(i), route_label(i + 1), a, b))

    route_len = dist.get(finish)
    stats = {
        "id": mid,
        "name": data["name"],
        "difficulty": data["difficulty"],
        "tags": data["tags"],
        "blocks": len(grid),
        "size": (sx, sy, sz),
        "straight": math.dist(start, finish),
        "route": route_len,
        "hops": None,
        "checkpoints": len(cps),
        "reachable": len(dist),
        "standable": sum(len(v) for v in cols.values()),
    }
    if route_len is not None:
        hops = 0
        cur = finish
        while cur != start and cur in prev:
            cur = prev[cur]
            hops += 1
        stats["hops"] = hops
    return errors, stats


# ---------------------------------------------------------------------------
# 主流程
# ---------------------------------------------------------------------------

def main():
    os.makedirs(OUT_DIR, exist_ok=True)
    written = []
    for builder in MAP_BUILDERS:
        course = builder()
        data = course.to_dict()
        path = os.path.join(OUT_DIR, course.id + ".json")
        text = dump_map(data)
        with open(path, "w", encoding="utf-8", newline="\n") as f:
            f.write(text)
        written.append(path)

    # 清理目录里已经不存在的旧地图文件（避免残留）
    expected = {os.path.basename(p) for p in written}
    for fn in sorted(os.listdir(OUT_DIR)):
        if fn.endswith(".json") and fn not in expected:
            os.remove(os.path.join(OUT_DIR, fn))

    all_ok = True
    stats_list = []
    for path in written:
        fn = os.path.basename(path)
        try:
            data = load_map(path)
        except Exception as exc:  # noqa: BLE001
            print("FAIL %s: JSON 读不了: %s" % (fn, exc))
            all_ok = False
            continue
        errors, stats = validate_map(data, fn)
        if errors:
            all_ok = False
            print("FAIL %s" % fn)
            for err in errors:
                print("  - %s" % err)
        else:
            stats_list.append(stats)

    width = max([len(s["id"]) for s in stats_list] + [4])
    print("%-*s  %-8s %-4s %-16s %-7s %-12s %-8s %-9s %s" % (
        width, "id", "名称", "难度", "标签", "方块数", "尺寸(sx,sy,sz)",
        "起终点直线", "最短路线", "检查点"))
    for s in stats_list:
        sx, sy, sz = s["size"]
        print("%-*s  %-8s %-4s %-16s %-7d %-12s %-8.1f %-9.1f %d" % (
            width, s["id"], s["name"], s["difficulty"],
            ",".join(s["tags"]), s["blocks"],
            "%dx%dx%d" % (sx, sy, sz), s["straight"], s["route"],
            s["checkpoints"]))
    if all_ok:
        print("\n全部 %d 张地图校验通过，输出目录: %s" % (
            len(stats_list), os.path.relpath(OUT_DIR, ROOT)))
        return 0
    print("\n有地图校验失败")
    return 1


if __name__ == "__main__":
    sys.exit(main())
