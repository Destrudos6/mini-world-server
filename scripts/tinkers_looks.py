#!/usr/bin/env python3
"""
匠造台（Tinkers 风格工具锻造）的部件和工具图标：全部本仓库自绘 16×16 像素图（CC0）。

由 scripts/gen_item_looks.py 调用，生成到资源包 pack/：
- tinkers_part_<部件>_<材料>：6 种部件 × 7 种材料 = 42 张图标（底座原版 phantom_membrane）
- tinkers_tool_<工具>_<头材料>_<柄材料>：4 种工具 × 7 头材料 × 7 柄材料 = 196 个三层模型
  （layer0 手柄、layer1 头部、layer2 绑带，叠在同一个 handheld 模型里）
所有贴图用材料的三档颜色（暗=轮廓，中=主体，浅=高光）重上色，图案是本文件里手画的。
"""
import json
import os

from PIL import Image

# 7 种材料：(浅/高光, 中, 深/轮廓)，配色取自 Dynamic Tools 的材料色板（只用颜色值）
MATERIALS = {
    "wood": ((194, 157, 98), (137, 103, 39), (61, 43, 18)),        # #c29d62 / #896727 / #3d2b12
    "stone": ((166, 166, 166), (110, 110, 110), (44, 44, 44)),     # #a6a6a6 / #6e6e6e / #2c2c2c
    "copper": ((252, 191, 156), (200, 107, 69), (90, 42, 23)),     # #fcbf9c / #c86b45 / #5a2a17
    "iron": ((230, 230, 230), (201, 201, 201), (74, 74, 74)),      # #e6e6e6 / #c9c9c9 / #4a4a4a
    "gold": ((255, 251, 168), (245, 196, 58), (138, 90, 18)),      # #fffba8 / #f5c43a / #8a5a12
    "diamond": ((216, 255, 247), (51, 235, 203), (14, 75, 64)),    # #d8fff7 / #33ebcb / #0e4b40
    "netherite": ((122, 110, 120), (74, 63, 74), (29, 22, 28)),    # #7a6e78 / #4a3f4a / #1d161c
}
# 工具上的绑带固定用皮革棕色（不随材料变）
LEATHER = ((205, 146, 100), (160, 95, 52), (66, 38, 20))

PARTS = ["pickaxe_head", "sword_blade", "axe_head", "shovel_head", "handle", "binding"]
TOOLS = ["pickaxe", "sword", "axe", "shovel"]
# 头材料 → 原版工具的物品名前缀
BASE_PREFIX = {"wood": "wooden", "stone": "stone", "copper": "copper", "iron": "iron",
               "gold": "golden", "diamond": "diamond", "netherite": "netherite"}
# 每种工具：手柄末端（也接头部）、绑带中心（都落在手柄斜线 x+y=16 上）
JOINTS = {"pickaxe": (9, 7, 8, 8), "sword": (5, 11, 5, 11), "axe": (9, 7, 8, 8), "shovel": (9, 7, 8, 8)}


def _blank():
    return Image.new("RGBA", (16, 16), (0, 0, 0, 0))


def _put(im, x, y, col):
    if 0 <= x < 16 and 0 <= y < 16:
        im.putpixel((x, y), col + (255,))


def _role(rows, pal):
    """按字符画角色表上色：d=深（轮廓）, m=中, l=浅"""
    assert len(rows) == 16, len(rows)
    im = _blank()
    for y, row in enumerate(rows):
        assert len(row) == 16, (y, len(row), row)
        for x, c in enumerate(row):
            if c != ".":
                _put(im, x, y, pal[{"d": 2, "m": 1, "l": 0}[c]])
    return im


# ---------------------------------------------------------------- 手绘图案（d=轮廓 m=主体 l=高光）
PICKAXE_HEAD_PART = [
    "................",
    "......dddd......",
    "....ddllmmdd....",
    "...dlllmmmmmd...",
    "..dllmmmmmmmmd..",
    ".ddlmmmmmmmmmmd.",
    ".dlmmmmddddmmmd.",
    ".dmmmd.....dmmd.",
    ".dmmd.......dmd.",
    "..dmd.......dmd.",
    "..dmd.......dmd.",
    "..dmd.......dmd.",
    "..dmd........d..",
    "..dd............",
    "................",
    "................",
]
AXE_HEAD_PART = [
    "................",
    "......dddd......",
    ".....dlllmd.....",
    "....dlllmmmd....",
    "...dlllmmmmdd...",
    "..ddlllmmmmmmd..",
    "..dlllmmmmmmdd..",
    "..dlllmmmmmmd...",
    "..ddlllmmmmmd...",
    "...ddlllmmmmdd..",
    "....ddlllmmmdd..",
    ".....dddlmmmd...",
    "......dddddd....",
    "................",
    "................",
    "................",
]
SHOVEL_HEAD_PART = [
    "................",
    "............dddd",
    "..........ddllmd",
    ".........dlllmmd",
    "........dlmmmmmd",
    ".......dlmmmmmmd",
    ".......dlmmmmmmd",
    ".......dlmmmmmd.",
    ".......dlmmmmd..",
    ".......dmmmmd...",
    "......ddmmmd....",
    ".....ddmdd......",
    "....ddd.........",
    "...dd...........",
    "................",
    "................",
]
BINDING_PART = [
    "................",
    "..ddd....ddd....",
    ".dllmd..dlmmd...",
    ".dlmmdd.dlmmd...",
    "..dlmmddlmmd....",
    "...ddllmmmdd....",
    "..dllmmmmmmd....",
    "..dmmddddmmd....",
    "..dmmllmmmdd....",
    ".dlmmd.dlmmd....",
    ".dlmd...dlmd....",
    ".ddd.....ddd....",
    "................",
    "................",
    "................",
    "................",
]
PICKAXE_HEAD_TOOL = [
    "................",
    "....dddd........",
    "..ddlllmd.......",
    ".dlllmmmmdd.....",
    ".dlmmmmmmmd.....",
    "..dmmmmddmmmd...",
    "...ddd...dlmmd..",
    "..........dlmd..",
    "..........dlmd..",
    "..........dlmd..",
    "..........dlmd..",
    "..........dlmd..",
    "..........dlmd..",
    "..........dddd..",
    "................",
    "................",
]
AXE_HEAD_TOOL = [
    "................",
    ".......dddd.....",
    "......dlllmd....",
    ".....dllmmmd....",
    "....dlllmmmmdd..",
    "...ddlllmmmmmmd.",
    "...dlllmmmmmmdd.",
    "...dlllmmmmmdd..",
    "...ddlllmmmmd...",
    "....ddlllmmmdd..",
    ".....dddlmmmd...",
    "......dddddd....",
    "................",
    "................",
    "................",
    "................",
]
SHOVEL_HEAD_TOOL = [
    "................",
    "...........ddd..",
    ".........ddllmd.",
    "........dlllmmd.",
    "........dllmmmd.",
    "........dllmmmd.",
    ".........dlmmd..",
    ".........dlmmd..",
    ".........dmmmd..",
    "..........dmd...",
    "..........dmd...",
    "...........d....",
    "................",
    "................",
    "................",
    "................",
]


def _stick(end_x, end_y, pal, x0=2, y0=14):
    """斜着的手柄/木棍：从 (x0,y0) 往右上到 (end_x,end_y)，浅/中/深三档"""
    im = _blank()
    light, mid, dark = pal
    n = end_x - x0
    for t in range(n + 1):
        cx, cy = x0 + t, y0 - t
        _put(im, cx, cy, mid)
        if t < n:
            _put(im, cx, cy - 1, light)
        if t > 0:
            _put(im, cx + 1, cy, dark)
    _put(im, x0, y0 - 1, light)
    return im


def _binding(cx, cy, pal):
    """绕在手柄上的绑带：垂直于手柄的 2 像素宽斜带"""
    im = _blank()
    light, mid, dark = pal
    for k in range(-2, 3):
        x, y = cx + k, cy + k
        c1 = dark if k in (-2, 2) else (light if k < 0 else mid)
        c2 = dark if k in (-2, 2) else (light if k <= 0 else mid)
        _put(im, x, y, c1)
        _put(im, x - 1, y + 1, c2)
    return im


def _blade(pal, s0, tmin, tmax, guard, glen):
    """斜向右上的剑刃（x+y 决定宽度带，x-y 决定沿刃长度）+ 垂直护手"""
    im = _blank()
    for y in range(16):
        for x in range(16):
            s, t = x + y, x - y
            if t < tmin or t > tmax:
                continue
            if t >= tmax - 1:
                role = {s0: "l", s0 + 1: "m"}.get(s)
            elif t >= tmax - 3:
                role = {s0 - 1: "d", s0: "l", s0 + 1: "m"}.get(s)
            else:
                role = {s0 - 1: "d", s0: "l", s0 + 1: "m", s0 + 2: "d"}.get(s)
            if role:
                _put(im, x, y, pal[{"d": 2, "m": 1, "l": 0}[role]])
    gx, gy = guard
    for k in range(-glen, glen + 1):
        x, y = gx + k, gy + k
        _put(im, x, y, pal[0] if k <= 0 else pal[1])
        _put(im, x, y - 1, pal[1] if k <= 0 else pal[2])
        if k in (-glen, glen):
            _put(im, x, y - 1, pal[2])
    _put(im, gx - glen - 1, gy - glen, pal[2])
    _put(im, gx + glen + 1, gy + glen - 1, pal[2])
    return im


def _part_icon(part, pal):
    if part == "pickaxe_head":
        return _role(PICKAXE_HEAD_PART, pal)
    if part == "sword_blade":
        return _blade(pal, 15, -10, 11, (4, 11), 3)
    if part == "axe_head":
        return _role(AXE_HEAD_PART, pal)
    if part == "shovel_head":
        return _role(SHOVEL_HEAD_PART, pal)
    if part == "handle":
        return _stick(14, 2, pal)
    if part == "binding":
        return _role(BINDING_PART, pal)
    raise ValueError(part)


def _tool_handle(tool, pal):
    return _stick(JOINTS[tool][0], JOINTS[tool][1], pal)


def _tool_head(tool, pal):
    if tool == "pickaxe":
        return _role(PICKAXE_HEAD_TOOL, pal)
    if tool == "sword":
        return _blade(pal, 15, -2, 12, (6, 10), 2)
    if tool == "axe":
        return _role(AXE_HEAD_TOOL, pal)
    if tool == "shovel":
        return _role(SHOVEL_HEAD_TOOL, pal)
    raise ValueError(tool)


def _tool_binding(tool):
    return _binding(JOINTS[tool][2], JOINTS[tool][3], LEATHER)


def generate(prefix, tex_dir, mdl_dir, cases):
    """把匠造台部件/工具的贴图、模型写进 pack，并往 cases（原版物品 → [(id, 模型)]）里加 item definition case。"""
    def save_tex(name, im):
        im.save(os.path.join(tex_dir, name + ".png"), optimize=True)

    def save_model(name, parent, layers):
        textures = {f"layer{i}": f"{prefix}item/{tex}" for i, tex in enumerate(layers)}
        with open(os.path.join(mdl_dir, name + ".json"), "w") as f:
            json.dump({"parent": parent, "textures": textures}, f, indent=1)

    def model_case(iid):
        return {"type": "minecraft:model", "model": f"{prefix}item/{iid}"}

    # 部件图标：底座 phantom_membrane
    for part in PARTS:
        for mat, pal in MATERIALS.items():
            iid = f"tinkers_part_{part}_{mat}"
            save_tex(iid, _part_icon(part, pal))
            save_model(iid, "minecraft:item/generated", [iid])
            cases.setdefault("phantom_membrane", []).append((iid, model_case(iid)))

    # 工具：3 层贴图（每种工具 7 张手柄 + 7 张头部 + 1 张绑带），4×7×7 个模型
    for tool in TOOLS:
        binding_name = f"tinkers_tool_{tool}_binding"
        save_tex(binding_name, _tool_binding(tool))
        for mat, pal in MATERIALS.items():
            save_tex(f"tinkers_tool_{tool}_handle_{mat}", _tool_handle(tool, pal))
            save_tex(f"tinkers_tool_{tool}_head_{mat}", _tool_head(tool, pal))
        for head_mat, hpal in MATERIALS.items():
            base = f"{BASE_PREFIX[head_mat]}_{tool}"
            for handle_mat in MATERIALS:
                iid = f"tinkers_tool_{tool}_{head_mat}_{handle_mat}"
                save_model(iid, "minecraft:item/handheld", [
                    f"tinkers_tool_{tool}_handle_{handle_mat}",
                    f"tinkers_tool_{tool}_head_{head_mat}",
                    binding_name,
                ])
                cases.setdefault(base, []).append((iid, model_case(iid)))

    return {
        "parts": len(PARTS) * len(MATERIALS),
        "tool_textures": len(TOOLS) * (len(MATERIALS) * 2 + 1),
        "tool_models": len(TOOLS) * len(MATERIALS) * len(MATERIALS),
    }
