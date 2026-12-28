#!/usr/bin/env python3
"""
生成道具外观（资源包的一部分），写进江湖插件的 resources/pack/，开服时和 BetterModel 的包合成一个包。

做法：道具本身仍是原版物品（item_model 不变），另外带一个 custom_model_data 字符串 "jianghu:<道具id>"；
包里覆盖这些原版物品的「物品定义」（assets/minecraft/items/<物品>.json）：
custom_model_data 是我们的道具 → 用我们的模型；否则 → 原版定义原样不动。
这样：装了包的玩家看到新外观；没装包的玩家看到原版外观（不会变成紫黑方块）；原版物品不受影响。

用法：
  git clone -b 1.21.x --depth 1 https://github.com/TeamTwilight/twilightforest.git /tmp/tf121
  （客户端 jar：https://piston-meta.mojang.com 里 26.3 的 client.jar，只读原版物品定义 JSON）
  python3 scripts/gen_item_looks.py /tmp/tf121 /tmp/client-26.3.jar

贴图来源和许可写在 resources/pack/credits.txt（也会进资源包）。
"""
import colorsys
import io
import json
import os
import re
import shutil
import sys
import zipfile

from PIL import Image

import tinkers_looks

ROOT = os.path.dirname(os.path.dirname(os.path.abspath(__file__)))
PREFIX = "jianghu:"  # custom_model_data 字符串前缀，也是资源命名空间
JAVA = os.path.join(ROOT, "custom/jianghu/src/main/java/site/zefx/jianghu/MoonItems.java")
OUT = os.path.join(ROOT, "custom/jianghu/src/main/resources/pack")
TF_COMMIT = "2479136accd8d7e486ca9849123b9ab32c1a26ac"  # 1.21.x 分支，带 ASSET_LICENSE（CC BY-NC-SA 4.0）
TF_SRC = f"https://github.com/TeamTwilight/twilightforest/tree/{TF_COMMIT}/src/main/resources/assets/twilightforest/textures"

HANDHELD = {"sword", "axe", "pickaxe", "hoe", "staff", "scythe", "hammer", "mace", "trident", "blade", "fang", "wand"}

# 道具 → 外观来源
#   ("tf", 文件名)          暮色森林物品贴图，原样
#   ("tf_layers", [a, b])   暮色森林的多层贴图叠在一起（模组里本来就是这样叠的）
#   ("tf_tint", 文件名, 色相, 饱和度倍数, 亮度倍数)   暮色森林贴图换色（改编）
#   ("tf_flask", RGB)       暮色森林药瓶 + 染色的液体层（改编）
#   ("tf_bow", 名字前缀)    暮色森林的弓，带拉弓三帧
#   ("tf_block", 文件名)    暮色森林方块贴图
#   ("draw", 函数名)        本仓库自己画的像素图
#   None                    保持原版外观
LOOKS = {
    # 血月
    "thunder_arrow": ("draw", "arrow_thunder"),
    "blast_arrow": ("draw", "arrow_blast"),
    "frost_arrow": ("draw", "arrow_frost"),
    "homing_arrow": ("draw", "arrow_homing"),
    "hook_arrow": ("draw", "arrow_hook"),
    "tp_arrow": ("draw", "arrow_tp"),
    "light_arrow": ("draw", "arrow_light"),
    "pierce_arrow": ("draw", "arrow_pierce"),
    "blood_potion": ("tf", "fiery_blood"),
    "blood_magnet": ("tf", "ore_magnet"),
    "ore_finder": ("tf", "ore_meter"),
    "grow_powder": ("tf", "transformation_powder"),
    "morph_potion": ("tf_flask", (150, 70, 210)),
    "firework_bow": ("tf_bow", "ice_bow"),
    "horn": ("tf", "crumble_horn"),
    "blood_mark": ("draw", "mark_blood"),
    # 黑月
    "thunder_bow": ("tf_bow", "ender_bow"),
    "multi_bow": ("tf_bow", "triple_bow"),
    "vampire_sword": ("tf_tint", ["glass_sword_solid", "glass_sword_clear"], 0.98, 3.0, 0.85),
    "tree_axe": ("tf", "steeleaf_axe"),
    "area_pick": ("tf", "mazebreaker_pickaxe"),
    "home_compass": ("tf", "moon_dial"),
    "storm_trident": ("draw", "trident"),
    "boomerang_axe": ("tf", "knightmetal_axe"),
    "slow_sword": ("tf_layers", ["ice_sword_solid", "ice_sword_clear"]),
    "wind_sword": ("tf", "steeleaf_sword"),
    "thorns_chest": ("tf", "knightmetal_chestplate"),
    "feather_boots": ("tf_layers", ["arctic_boots", "arctic_boots_overlay"]),
    "water_helmet": ("tf", "yeti_helmet"),
    "jump_legs": ("tf", "steeleaf_leggings"),
    "smelt_pick": ("tf", "fiery_pickaxe"),
    "wide_hoe": ("tf", "steeleaf_hoe"),
    "carry_glove": ("draw", "glove"),
    "pet_ball": ("tf", "ice_bomb"),
    "pocket_bench": ("tf_block", "uncrafting_table_top"),
    "xp_bottle": ("tf_flask", (120, 230, 60)),
    "death_compass": ("tf", "pocket_watch"),
    "fast_saddle": ("draw", "saddle"),
    "rein": ("tf", "red_thread"),
    "black_mark": ("draw", "mark_black"),
    # 死月
    "totem_charm": ("tf", "charm_of_keeping_3"),
    "shadow_cloak": ("draw", "cloak"),
    "fly_pack": ("tf", "raven_feather"),
    "unbreak_badge": ("tf_layers", ["lich_shield_fill", "lich_shield_frame"]),
    "death_skull": None,  # 能放在地上的头颅方块：放下后还是原版样子，图标也保持原版，免得前后不一样
    "execute_sword": ("tf", "ironwood_sword"),
    "quake_mace": ("tf", "block_and_chain"),
    "soul_scythe": ("tf_tint", ["ironwood_hoe"], 0.5, 1.2, 1.1),
    "thor_hammer": ("tf", "fortification_scepter"),
    "ghost_coat": ("tf", "phantom_chestplate"),
    "team_beacon": ("tf", "lamp_of_cinders"),
    "death_mark": ("draw", "mark_death"),
    # 死月凋零武器
    "eclipse_blade": ("tf_tint", ["knightmetal_sword"], 0.76, 1.6, 0.8),
    "heaven_bow": ("tf_bow", "seeker_bow"),
    "wither_staff": ("tf", "lifedrain_scepter"),
    # 暮色世界
    "naga_token": ("tf", "naga_trophy"),
    "lich_token": ("tf", "lich_trophy"),
    "hydra_token": ("tf", "hydra_trophy"),
    "naga_scale": ("tf", "naga_chestplate"),
    "lich_staff": ("tf", "twilight_scepter"),
    "lich_crown": ("draw", "crown"),
    "hydra_fang": ("tf", "fiery_sword"),
    # 合成道具（外部开放许可素材，见 scripts/assets/）
    "militia_badge": ("copy", "assets/militia_badge.png"),
    # 商店道具
    "build_wand": ("draw", "build_wand"),
}


# ---------------------------------------------------------------- 自己画的像素图（16×16）
def canvas():
    return Image.new("RGBA", (16, 16), (0, 0, 0, 0))


def put(im, pts, c):
    for x, y in pts:
        if 0 <= x < 16 and 0 <= y < 16:
            im.putpixel((x, y), c + (255,) if len(c) == 3 else c)


def arrow(head, accent=None, extra=None):
    im = canvas()
    shaft = [(i, 15 - i) for i in range(3, 12)]
    put(im, shaft, (110, 78, 42))
    put(im, [(x + 1, y) for x, y in shaft[1:-1]], (78, 54, 30))
    # 尾羽
    put(im, [(1, 12), (2, 12), (2, 13), (3, 13), (3, 14), (4, 14), (1, 11), (2, 11), (3, 12)], (225, 225, 225))
    put(im, [(1, 13), (2, 14), (1, 14)], (180, 180, 180))
    # 箭头
    put(im, [(12, 3), (13, 2), (14, 1), (12, 2), (13, 3), (11, 3), (12, 4), (13, 1), (14, 2)], head)
    put(im, [(11, 2), (12, 1), (13, 4), (14, 3)], tuple(max(0, c - 60) for c in head))
    if accent:
        put(im, accent[0], accent[1])
    if extra:
        extra(im)
    return im


def draw(name):
    if name == "arrow_thunder":
        return arrow((250, 220, 60), ([(9, 9), (10, 8), (9, 8), (8, 10)], (255, 255, 160)))
    if name == "arrow_blast":
        return arrow((230, 70, 40), ([(12, 0), (15, 3), (15, 0)], (255, 160, 40)))
    if name == "arrow_frost":
        return arrow((130, 220, 250), ([(10, 1), (15, 5), (14, 0)], (220, 250, 255)))
    if name == "arrow_homing":
        return arrow((170, 90, 230), ([(15, 0), (11, 0)], (220, 170, 255)))
    if name == "arrow_hook":
        im = arrow((150, 150, 160))
        put(im, [(15, 2), (15, 3), (15, 4), (14, 5)], (120, 120, 130))
        return im
    if name == "arrow_tp":
        return arrow((40, 170, 140), ([(10, 1), (15, 4)], (120, 240, 200)))
    if name == "arrow_light":
        return arrow((255, 240, 170), ([(11, 0), (15, 0), (15, 4), (10, 2)], (255, 255, 220)))
    if name == "arrow_pierce":
        im = arrow((210, 215, 225))
        put(im, [(15, 0)], (240, 240, 250))
        return im
    if name.startswith("mark_"):
        # 一枚圆牌，上面一弯月牙
        col = {"mark_blood": (200, 30, 45), "mark_black": (120, 55, 185), "mark_death": (150, 150, 165)}[name]
        disc = {"mark_blood": (70, 12, 18), "mark_black": (40, 18, 64), "mark_death": (28, 28, 34)}[name]
        im = canvas()
        for y in range(16):
            for x in range(16):
                d = ((x - 7.5) ** 2 + (y - 7.5) ** 2) ** 0.5
                if d > 7.2:
                    continue
                c = (190, 150, 60) if d > 6.2 else disc  # 金边
                moon = ((x - 7.0) ** 2 + (y - 7.5) ** 2) ** 0.5 < 4.6 and ((x - 9.2) ** 2 + (y - 6.4) ** 2) ** 0.5 >= 3.9
                if moon:
                    c = col
                im.putpixel((x, y), c + (255,))
        put(im, [(4, 6), (4, 7)], tuple(min(255, v + 70) for v in col))
        return im
    if name == "trident":
        im = canvas()
        shaft = [(i, 15 - i) for i in range(1, 11)]
        put(im, shaft, (60, 140, 150))
        put(im, [(x + 1, y) for x, y in shaft[:-1]], (40, 100, 110))
        put(im, [(10, 5), (11, 4), (12, 3), (13, 2), (14, 1)], (120, 220, 220))  # 中齿
        put(im, [(9, 4), (9, 3), (9, 2), (8, 2)], (120, 220, 220))  # 左齿
        put(im, [(11, 6), (12, 6), (13, 6), (13, 7)], (120, 220, 220))  # 右齿
        put(im, [(10, 4), (11, 5)], (250, 230, 90))
        return im
    if name == "glove":
        im = canvas()
        body = [(x, y) for x in range(4, 12) for y in range(6, 14)]
        put(im, body, (150, 100, 55))
        for fx in (4, 6, 8, 10):
            put(im, [(fx, y) for y in range(2, 6)] + [(fx + 1, y) for y in range(2, 6)], (165, 112, 62))
            put(im, [(fx + 1, y) for y in range(3, 6)], (130, 85, 45))
        put(im, [(12, 8), (13, 7), (13, 8), (12, 9), (14, 6)], (165, 112, 62))  # 大拇指
        put(im, [(x, 13) for x in range(4, 12)] + [(x, 14) for x in range(4, 12)], (200, 170, 90))  # 袖口
        return im
    if name == "saddle":
        im = canvas()
        put(im, [(x, y) for x in range(2, 14) for y in range(5, 9)], (125, 70, 35))
        put(im, [(x, 4) for x in range(3, 13)], (150, 90, 45))
        put(im, [(2, 4), (3, 3), (13, 4), (12, 3)], (100, 55, 28))
        put(im, [(x, 9) for x in range(3, 13)], (95, 52, 25))
        put(im, [(7, y) for y in range(9, 13)] + [(8, y) for y in range(9, 13)], (90, 90, 95))
        put(im, [(6, 13), (7, 13), (8, 13), (9, 13), (6, 12), (9, 12)], (215, 185, 60))  # 金马镫
        put(im, [(x, 6) for x in range(4, 12, 2)], (175, 115, 60))
        return im
    if name == "cloak":
        im = canvas()
        dark, mid, light = (45, 25, 70), (78, 44, 120), (150, 110, 210)
        for y in range(2, 15):
            half = 2 + (y - 2) * 5 // 12 if y > 5 else 3
            for x in range(8 - half - 1, 8 + half + 1):
                put(im, [(x, y)], mid if (x + y) % 5 else dark)
        put(im, [(6, 3), (7, 3), (8, 3), (9, 3), (6, 4), (9, 4), (5, 5), (10, 5)], dark)  # 兜帽
        put(im, [(7, 4), (8, 4), (7, 5), (8, 5)], (15, 10, 25))
        put(im, [(x, 14) for x in range(2, 14)], light)  # 下摆
        put(im, [(7, y) for y in range(6, 14)], dark)
        put(im, [(6, 6), (9, 6)], (220, 190, 90))  # 扣子
        return im
    if name == "crown":
        im = canvas()
        gold, dark = (235, 195, 60), (170, 125, 30)
        put(im, [(x, y) for x in range(2, 14) for y in range(9, 13)], gold)
        put(im, [(x, 12) for x in range(2, 14)], dark)
        for px in (2, 7, 13):
            put(im, [(px, y) for y in range(4, 9)], gold)
        put(im, [(8, y) for y in range(4, 9)] + [(3, 6), (3, 7), (3, 8), (12, 6), (12, 7), (12, 8)], gold)
        put(im, [(4, 8), (11, 8), (5, 7)], gold)
        put(im, [(7, 3), (8, 3), (2, 3), (13, 3)], (255, 235, 140))
        put(im, [(7, 10), (8, 10), (7, 11), (8, 11)], (150, 60, 200))  # 紫宝石
        put(im, [(4, 10), (11, 10)], (90, 200, 120))
        return im
    if name == "build_wand":
        im = canvas()
        # 斜向木柄（下侧深色）+ 金箍 + 青蓝水晶杖头
        for i in range(1, 8):
            put(im, [(i, 15 - i)], (128, 88, 48))
            put(im, [(i + 1, 15 - i)], (88, 58, 32))
        put(im, [(2, 13), (3, 12), (4, 11), (5, 10), (6, 9)], (156, 112, 64))
        put(im, [(7, 7), (8, 6)], (255, 234, 146))  # 金箍高光
        put(im, [(7, 8), (8, 7), (9, 6)], (246, 206, 74))
        put(im, [(8, 8), (9, 7), (9, 5)], (178, 130, 36))
        edge, deep, mid, lite, white = (22, 88, 126), (30, 128, 168), (54, 188, 220), (132, 233, 247), (236, 253, 255)
        rows = {1: (11, 12), 2: (10, 13), 3: (9, 14), 4: (9, 14), 5: (10, 13), 6: (11, 12)}
        for y, (a, b) in rows.items():
            for x in range(a, b + 1):
                if y in (1, 6) or x in (a, b):
                    c = edge
                elif x <= 11 and y <= 3:
                    c = lite
                elif x >= 12 and y >= 4:
                    c = deep
                else:
                    c = mid
                im.putpixel((x, y), c + (255,))
        put(im, [(11, 2), (11, 3)], white)
        put(im, [(10, 4), (10, 5)], lite)
        put(im, [(14, 0), (15, 1)], (200, 247, 255))  # 杖头闪光
        put(im, [(14, 1)], white)
        return im
    raise ValueError(name)


# ---------------------------------------------------------------- HUD 字体图标（16×16，本仓库自绘 CC0）
HUD_ICONS = [
    ("hud_thirst_full", "\ue100", "口渴满"),
    ("hud_thirst_empty", "\ue101", "口渴空"),
    ("hud_sanity_full", "\ue102", "理智满"),
    ("hud_sanity_empty", "\ue103", "理智空"),
]


def draw_hud(name):
    im = canvas()
    if name.startswith("hud_thirst_"):
        full = name.endswith("_full")
        outline = (18, 86, 145, 255) if full else (110, 122, 136, 255)
        body = (58, 166, 236, 255) if full else (70, 80, 94, 110)
        highlight = (196, 238, 255, 255) if full else (150, 158, 170, 90)
        rows = {
            1: (7, 8), 2: (7, 8), 3: (6, 9), 4: (6, 9), 5: (5, 10),
            6: (4, 11), 7: (4, 11), 8: (3, 12), 9: (3, 12), 10: (3, 12),
            11: (3, 12), 12: (4, 11), 13: (4, 11), 14: (5, 10),
        }
        for y, (a, b) in rows.items():
            for x in range(a, b + 1):
                edge = y == 1 or x == a or x == b or y == 14
                c = outline if edge else body
                if full and not edge and x <= 6 and y <= 8:
                    c = highlight
                im.putpixel((x, y), c)
        if full:
            put(im, [(5, 9), (5, 10)], (230, 250, 255, 255))
        return im
    full = name.endswith("_full")
    outline = (100, 48, 122, 255) if full else (108, 108, 118, 255)
    body = (214, 124, 204, 255) if full else (72, 72, 82, 110)
    fold = (126, 62, 146, 255) if full else (80, 80, 90, 170)
    rows = {
        3: (6, 9), 4: (4, 11), 5: (3, 12), 6: (2, 13), 7: (2, 13),
        8: (2, 13), 9: (2, 13), 10: (3, 12), 11: (3, 12), 12: (4, 11), 13: (6, 9),
    }
    for y, (a, b) in rows.items():
        for x in range(a, b + 1):
            edge = x == a or x == b or y in (3, 13)
            im.putpixel((x, y), outline if edge else body)
    # 脑回
    for x, y in [(6, 5), (7, 5), (6, 6), (5, 7), (6, 7), (9, 6), (10, 6), (9, 7),
                 (8, 8), (8, 9), (7, 9), (8, 10), (8, 11), (4, 9), (5, 9), (11, 9), (10, 10)]:
        im.putpixel((x, y), fold)
    if full:
        put(im, [(5, 5), (5, 6), (11, 5), (11, 6)], (245, 205, 240, 255))
    return im


# ---------------------------------------------------------------- 暮色森林贴图
def tf_path(tf, name, folder="item"):
    return os.path.join(tf, "src/main/resources/assets/twilightforest/textures", folder, name + ".png")


def layers(tf, names):
    base = None
    for n in names:
        im = Image.open(tf_path(tf, n)).convert("RGBA")
        base = im if base is None else Image.alpha_composite(base, im)
    return base


def tint(im, hue, sat, val, alpha=1.0):
    out = im.copy()
    px = out.load()
    for y in range(out.height):
        for x in range(out.width):
            r, g, b, a = px[x, y]
            if a == 0:
                continue
            h, s, v = colorsys.rgb_to_hsv(r / 255, g / 255, b / 255)
            s = min(1, max(s, 0.25) * sat)
            v = min(1, v * val)
            r2, g2, b2 = colorsys.hsv_to_rgb(hue, s, v)
            px[x, y] = (int(r2 * 255), int(g2 * 255), int(b2 * 255), min(255, int(a * alpha)))
    return out


def flask(tf, rgb):
    liquid = Image.open(tf_path(tf, "greater_potion_flask_3")).convert("RGBA")
    px = liquid.load()
    for y in range(16):
        for x in range(16):
            r, g, b, a = px[x, y]
            if a:
                k = r / 255
                px[x, y] = (int(rgb[0] * k), int(rgb[1] * k), int(rgb[2] * k), a)
    bottle = Image.open(tf_path(tf, "greater_potion_flask")).convert("RGBA")
    return Image.alpha_composite(liquid, bottle)


# ---------------------------------------------------------------- 主流程
def parse_defs():
    src = open(JAVA, encoding="utf-8").read()
    out = {}
    for m in re.finditer(r'def\("(\w+)",\s*(\d+),\s*Material\.(\w+),\s*(null|"(\w+)")', src):
        out[m.group(1)] = {"mat": m.group(3).lower(), "model": m.group(5)}
    return out


def main():
    tf = sys.argv[1] if len(sys.argv) > 1 else "/tmp/tf121"
    client = sys.argv[2] if len(sys.argv) > 2 else "/tmp/client-26.3.jar"
    defs = parse_defs()
    missing = set(defs) - set(LOOKS)
    assert not missing, f"MoonItems 里有道具没写外观：{missing}"
    if os.path.exists(OUT):
        shutil.rmtree(OUT)
    tex_dir = os.path.join(OUT, "assets/jianghu/textures/item")
    mdl_dir = os.path.join(OUT, "assets/jianghu/models/item")
    itm_dir = os.path.join(OUT, "assets/minecraft/items")
    font_tex_dir = os.path.join(OUT, "assets/jianghu/textures/font")
    font_dir = os.path.join(OUT, "assets/jianghu/font")
    for d in (tex_dir, mdl_dir, itm_dir, font_tex_dir, font_dir):
        os.makedirs(d, exist_ok=True)
    cz = zipfile.ZipFile(client)
    credits = []
    cases = {}  # 原版物品 → [(道具id, 模型对象)]

    def save_tex(name, im, mcmeta=None):
        im.save(os.path.join(tex_dir, name + ".png"), optimize=True)
        if mcmeta and os.path.exists(mcmeta):
            shutil.copy(mcmeta, os.path.join(tex_dir, name + ".png.mcmeta"))

    def save_model(name, parent):
        json.dump({"parent": parent, "textures": {"layer0": f"jianghu:item/{name}"}},
                  open(os.path.join(mdl_dir, name + ".json"), "w"), indent=1)

    for iid, d in defs.items():
        look = LOOKS[iid]
        if look is None:
            credits.append((iid, "原版外观（不改）", "-"))
            continue
        kind = look[0]
        handheld = any(iid.endswith(s) or ("_" + s + "_") in iid for s in HANDHELD) or d["mat"].endswith(("_sword", "_axe", "_pickaxe", "_hoe"))
        parent = "minecraft:item/handheld" if handheld else "minecraft:item/generated"
        model = {"type": "minecraft:model", "model": f"jianghu:item/{iid}"}
        if kind == "tf":
            save_tex(iid, Image.open(tf_path(tf, look[1])).convert("RGBA"), tf_path(tf, look[1]) + ".mcmeta")
            credits.append((iid, f"暮色森林 item/{look[1]}.png", "CC BY-NC-SA 4.0"))
        elif kind == "tf_layers":
            save_tex(iid, layers(tf, look[1]))
            credits.append((iid, "暮色森林 " + " + ".join(f"item/{n}.png" for n in look[1]) + "（叠成一张）", "CC BY-NC-SA 4.0（改编）"))
        elif kind == "tf_tint":
            alpha = look[5] if len(look) > 5 else 1.0
            save_tex(iid, tint(layers(tf, look[1]), look[2], look[3], look[4], alpha))
            credits.append((iid, "暮色森林 " + " + ".join(f"item/{n}.png" for n in look[1]) + "（换色）", "CC BY-NC-SA 4.0（改编）"))
        elif kind == "tf_flask":
            save_tex(iid, flask(tf, look[1]))
            credits.append((iid, "暮色森林 item/greater_potion_flask.png + greater_potion_flask_3.png（液体染色）", "CC BY-NC-SA 4.0（改编）"))
        elif kind == "tf_block":
            save_tex(iid, Image.open(tf_path(tf, look[1], "block")).convert("RGBA"))
            credits.append((iid, f"暮色森林 block/{look[1]}.png", "CC BY-NC-SA 4.0"))
        elif kind == "tf_bow":
            pre = look[1]
            if pre == "ice_bow":
                frames = [layers(tf, ["ice_bow_solid", "ice_bow_clear"])] + \
                         [layers(tf, [f"ice_bow_solid_pulling_{i}", f"ice_bow_clear_pulling_{i}"]) for i in range(3)]
            else:
                frames = [Image.open(tf_path(tf, pre)).convert("RGBA")] + \
                         [Image.open(tf_path(tf, f"{pre}_pulling_{i}")).convert("RGBA") for i in range(3)]
            names = [iid] + [f"{iid}_pulling_{i}" for i in range(3)]
            for n, im in zip(names, frames):
                save_tex(n, im)
                save_model(n, "minecraft:item/bow")
            model = {"type": "minecraft:condition", "property": "minecraft:using_item",
                     "on_false": {"type": "minecraft:model", "model": f"jianghu:item/{iid}"},
                     "on_true": {"type": "minecraft:range_dispatch", "property": "minecraft:use_duration", "scale": 0.05,
                                 "entries": [{"threshold": 0.65, "model": {"type": "minecraft:model", "model": f"jianghu:item/{iid}_pulling_1"}},
                                             {"threshold": 0.9, "model": {"type": "minecraft:model", "model": f"jianghu:item/{iid}_pulling_2"}}],
                                 "fallback": {"type": "minecraft:model", "model": f"jianghu:item/{iid}_pulling_0"}}}
            credits.append((iid, f"暮色森林 item/{pre}*.png（弓和拉弓三帧" + ("，两层叠成一张" if pre == "ice_bow" else "") + "）",
                            "CC BY-NC-SA 4.0" + ("（改编）" if pre == "ice_bow" else "")))
        elif kind == "draw":
            save_tex(iid, draw(look[1]))
            credits.append((iid, f"本仓库自绘像素图（{look[1]}）", "CC0（可随意使用）"))
        elif kind == "copy":
            src = os.path.join(ROOT, "scripts", look[1])
            save_tex(iid, Image.open(src).convert("RGBA"))
            credits.append((iid, "Emerald Coins v1.5 by MegaNoob（Modrinth project emerald-coins，item/emerald.png 原样；https://modrinth.com/resourcepack/emerald-coins）", "Apache-2.0（许可全文见 scripts/assets/Apache-2.0.txt）"))
        if kind != "tf_bow":
            save_model(iid, parent)
        base = d["model"] or d["mat"]
        cases.setdefault(base, []).append((iid, model))

    # 匠造台（Tinkers 风格）部件和工具：自绘贴图 + 分层模型
    tinkers = tinkers_looks.generate(PREFIX, tex_dir, mdl_dir, cases)

    # 覆盖原版物品定义：我们的道具走自己的模型，其余原样
    for base, lst in sorted(cases.items()):
        vanilla = json.loads(cz.read(f"assets/minecraft/items/{base}.json"))
        ours = vanilla.copy()
        fallback = vanilla["model"]
        if base == "trident":
            # 三叉戟：只换背包/地上/展示框里的图标，拿在手里还是原版的立体三叉戟
            def swap(m, iid):
                m = json.loads(json.dumps(m))
                m["cases"][0]["model"] = {"type": "minecraft:model", "model": f"jianghu:item/{iid}"}
                return m
            lst = [(iid, swap(fallback, iid)) for iid, _ in lst]
        ours["model"] = {"type": "minecraft:select", "property": "minecraft:custom_model_data", "index": 0,
                         "cases": [{"when": f"jianghu:{iid}", "model": m} for iid, m in lst],
                         "fallback": fallback}
        json.dump(ours, open(os.path.join(itm_dir, base + ".json"), "w"), ensure_ascii=False, separators=(",", ":"))

    # 记分板 HUD 字体：4 个自绘 16×16 图标 + 独立字体 jianghu:hud（不改原版 default.json）
    providers = []
    for fname, ch, desc in HUD_ICONS:
        draw_hud(fname).save(os.path.join(font_tex_dir, fname + ".png"), optimize=True)
        providers.append({
            "type": "bitmap",
            "file": f"jianghu:font/{fname}.png",
            "height": 8,
            "ascent": 7,
            "chars": [ch],
        })
    with open(os.path.join(font_dir, "hud.json"), "w", encoding="utf-8") as f:
        json.dump({"providers": providers}, f, ensure_ascii=False, indent=1)

    # 署名和许可
    lines = [
        "迷你世界服务器资源包 · 署名与许可",
        "",
        "本包由服务器自动合成：BetterModel 生成的暮色首领模型、江湖插件的道具外观。",
        "服务器不因此收取任何真实货币费用。",
        "",
        "【暮色森林（The Twilight Forest）素材】",
        "  作者：Team Twilight（https://github.com/TeamTwilight/twilightforest）",
        f"  来源：1.21.x 分支 commit {TF_COMMIT}",
        "  许可：CC BY-NC-SA 4.0（该分支 ASSET_LICENSE：https://creativecommons.org/licenses/by-nc-sa/4.0/）",
        "  首领模型（娜迦、巫妖、九头蛇）：几何取自模组 Java 代码（LGPL-2.1），贴图取自上述素材，",
        "  由本服转换为 BetterModel 模型并加了动画、缩放了尺寸——改编作品，同样按 CC BY-NC-SA 4.0 发布。",
        "  标注「改编」的道具贴图经过叠层/换色，同样按 CC BY-NC-SA 4.0 发布。",
        "  未使用暮色森林的音效和建筑（保留版权）。",
        "",
        "【本服自绘】标注「自绘」的像素图：CC0。",
        "",
        "【道具 → 贴图】",
    ]
    for iid, src, lic in credits:
        lines.append(f"  {iid}: {src} —— {lic}")
    lines.append("")
    lines.append("【记分板 HUD 字体图标 → 贴图】assets/jianghu/font/hud.json")
    for fname, _, desc in HUD_ICONS:
        lines.append(f"  {fname}.png: 本仓库自绘像素图（{desc}） —— CC0（可随意使用）")
    lines.append("")
    lines.append("【匠造台部件与工具图标 → 贴图】")
    lines.append(f"  tinkers_part_*（{tinkers['parts']} 个部件图标）与 tinkers_tool_*"
                 f"（{tinkers['tool_textures']} 张分层贴图、{tinkers['tool_models']} 个工具模型）："
                 "本仓库自绘像素图（scripts/tinkers_looks.py） —— CC0（可随意使用）")
    open(os.path.join(OUT, "credits.txt"), "w", encoding="utf-8").write("\n".join(lines) + "\n")

    # 文件清单（插件从 jar 里按清单读）
    files = []
    for dp, _, fs in os.walk(OUT):
        for fn in fs:
            p = os.path.relpath(os.path.join(dp, fn), OUT)
            if p != "files.txt":
                files.append(p.replace(os.sep, "/"))
    open(os.path.join(OUT, "files.txt"), "w").write("\n".join(sorted(files)) + "\n")
    print(f"{len(defs)} 件道具，换了外观 {sum(1 for v in LOOKS.values() if v)} 件，覆盖原版物品定义 {len(cases)} 个，文件 {len(files)} 个"
          f"（含匠造台部件 {tinkers['parts']} 个、工具模型 {tinkers['tool_models']} 个）")


if __name__ == "__main__":
    main()
