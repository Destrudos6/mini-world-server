#!/usr/bin/env python3
"""
从 Minecraft 客户端里抽出商店要用的物品图标和中文名。
  python3 scripts/build_assets.py <输出目录>
输出：<目录>/<物品ID>.png（64x64）和 <目录>/names.json
贴图版权属于 Mojang，只生成到单独的 icons 分支，供网页显示。
需要：pip install pillow numpy
"""
import io
import json
import math
import os
import re
import sys
import urllib.request
import zipfile

import numpy as np
from PIL import Image

ROOT = os.path.dirname(os.path.dirname(os.path.abspath(__file__)))
CACHE = os.path.join(ROOT, "build-out", "cache")  # .gitignore 已忽略 build-out/
SIZE = 64
R = 4  # 先放大渲染再缩小，边缘更平滑
GRASS = (145, 189, 89)
FOLIAGE = (119, 171, 47)


def get(url):
    req = urllib.request.Request(url, headers={"User-Agent": "mini-world-server"})
    return urllib.request.urlopen(req, timeout=300).read()


def get_cached(url, name):
    """下载并缓存到 build-out/cache；已有非空文件就直接复用"""
    os.makedirs(CACHE, exist_ok=True)
    path = os.path.join(CACHE, name)
    if os.path.isfile(path) and os.path.getsize(path) > 0:
        with open(path, "rb") as f:
            return f.read()
    data = get(url)
    tmp = path + ".tmp"
    with open(tmp, "wb") as f:
        f.write(data)
    os.replace(tmp, path)
    return data


def read_conf():
    conf = {}
    for line in open(os.path.join(ROOT, "server.conf"), encoding="utf-8"):
        line = line.strip()
        if line and not line.startswith("#") and "=" in line:
            k, v = line.split("=", 1)
            conf[k.strip()] = v.strip()
    return conf


def wanted_items():
    ids = set()
    for line in open(os.path.join(ROOT, "shop.txt"), encoding="utf-8"):
        line = line.strip()
        if line and not line.startswith("#"):
            i = line.split("|")[1]
            ids.add("enchanted_book" if i.startswith("book:") else i)
    ranks = json.load(open(os.path.join(ROOT, "ranks.json"), encoding="utf-8"))
    for r in ranks:
        for it, _ in r.get("items", []):
            ids.add(it)
    return sorted(i for i in ids if ":" not in i)


class Assets:
    def __init__(self, jar):
        self.z = zipfile.ZipFile(io.BytesIO(jar))
        self.names = set(self.z.namelist())

    def json(self, path):
        return json.loads(self.z.read(path))

    def tex(self, ref):
        ref = ref.replace("minecraft:", "")
        p = f"assets/minecraft/textures/{ref}.png"
        if p not in self.names:
            return None
        im = Image.open(io.BytesIO(self.z.read(p))).convert("RGBA")
        if im.height > im.width:  # 动画贴图取第一帧
            im = im.crop((0, 0, im.width, im.width))
        return im

    def model(self, ref):
        """解析模型继承链，返回 (父链名字列表, textures, elements)"""
        chain, textures, elements = [], {}, None
        ref = ref.replace("minecraft:", "")
        while ref:
            chain.append(ref)
            p = f"assets/minecraft/models/{ref}.json"
            if p not in self.names:
                break
            m = self.json(p)
            for k, v in m.get("textures", {}).items():
                textures.setdefault(k, v)
            if elements is None and "elements" in m:
                elements = m["elements"]
            ref = m.get("parent", "").replace("minecraft:", "")
        return chain, textures, elements or []


def resolve(textures, key):
    if isinstance(key, dict):
        key = key.get("sprite", "")
    seen = 0
    while key.startswith("#") and seen < 10:
        key = textures.get(key[1:], "")
        if isinstance(key, dict):
            key = key.get("sprite", "")
        seen += 1
    return key or None


def find_model(node):
    if isinstance(node, dict):
        if node.get("type") in ("minecraft:model", "model") and "model" in node:
            return node["model"]
        if node.get("type") in ("minecraft:special", "special"):
            return ("special", node.get("base"), node.get("model", {}))
        for k in ("fallback", "on_false", "model"):
            if k in node:
                r = find_model(node[k])
                if r:
                    return r
        for k in ("cases", "entries", "models"):
            for c in node.get(k, []):
                r = find_model(c.get("model", c) if isinstance(c, dict) else c)
                if r:
                    return r
    return None


def tint(im, color):
    a = np.array(im).astype(float)
    a[..., :3] *= np.array(color) / 255.0
    return Image.fromarray(a.clip(0, 255).astype("uint8"), "RGBA")


def shade(im, f):
    a = np.array(im).astype(float)
    a[..., :3] *= f
    return Image.fromarray(a.clip(0, 255).astype("uint8"), "RGBA")


def affine_quad(canvas, tex, p0, p1, p2):
    """把贴图 tex 贴到平行四边形：p0=左上, p1=右上, p2=左下（屏幕坐标）"""
    w, h = tex.size
    # 屏幕 -> 贴图 的逆变换
    ax, ay = (p1[0] - p0[0]) / w, (p1[1] - p0[1]) / w
    bx, by = (p2[0] - p0[0]) / h, (p2[1] - p0[1]) / h
    det = ax * by - ay * bx
    if abs(det) < 1e-9:
        return
    ia, ib, ic, id_ = by / det, -bx / det, -ay / det, ax / det
    xs = [p0[0], p1[0], p2[0], p1[0] + p2[0] - p0[0]]
    ys = [p0[1], p1[1], p2[1], p1[1] + p2[1] - p0[1]]
    x0, x1 = max(int(math.floor(min(xs))), 0), min(int(math.ceil(max(xs))), canvas.width)
    y0, y1 = max(int(math.floor(min(ys))), 0), min(int(math.ceil(max(ys))), canvas.height)
    if x1 <= x0 or y1 <= y0:
        return
    region = (x1 - x0, y1 - y0)
    ox, oy = x0 - p0[0], y0 - p0[1]
    coeffs = (ia, ib, ia * ox + ib * oy, ic, id_, ic * ox + id_ * oy)
    warped = tex.transform(region, Image.AFFINE, coeffs, resample=Image.NEAREST)
    # 只保留平行四边形内部
    mask = Image.new("L", region, 0)
    yy, xx = np.mgrid[0:region[1], 0:region[0]]
    u = ia * (xx + ox) + ib * (yy + oy)
    v = ic * (xx + ox) + id_ * (yy + oy)
    inside = (u >= -0.01) & (u <= w + 0.01) & (v >= -0.01) & (v <= h + 0.01)
    mask = Image.fromarray((inside * 255).astype("uint8"), "L")
    alpha = Image.fromarray(np.minimum(np.array(warped)[..., 3], np.array(mask)), "L")
    warped.putalpha(alpha)
    canvas.alpha_composite(warped, (x0, y0))


def face_tex(assets, textures, face, default_uv):
    ref = resolve(textures, face.get("texture", ""))
    if not ref:
        return None
    im = assets.tex(ref)
    if im is None:
        return None
    s = im.width / 16
    u0, v0, u1, v1 = face.get("uv", default_uv)
    box = (int(min(u0, u1) * s), int(min(v0, v1) * s), int(max(u0, u1) * s), int(max(v0, v1) * s))
    if box[2] <= box[0] or box[3] <= box[1]:
        return None
    im = im.crop(box)
    if u0 > u1:
        im = im.transpose(Image.FLIP_LEFT_RIGHT)
    if v0 > v1:
        im = im.transpose(Image.FLIP_TOP_BOTTOM)
    if "tintindex" in face:
        im = tint(im, GRASS)
    return im


def render_block(assets, textures, elements):
    big = SIZE * R
    canvas = Image.new("RGBA", (big, big), (0, 0, 0, 0))
    s = big / 16 / 1.75
    cx, cy = big / 2, big / 2 + big * 0.02

    def P(x, y, z):  # 方块坐标 -> 屏幕
        x, y, z = x - 8, y - 8, z - 8
        return (cx + (x - z) * math.cos(math.radians(30)) * s,
                cy + ((x + z) * math.sin(math.radians(30)) - y) * s)

    els = sorted(elements, key=lambda e: (e["from"][1], -(e["to"][0] + e["to"][2])))
    els = sorted(els, key=lambda e: (e["from"][0] + e["from"][2]))
    for e in els:
        (x0, y0, z0), (x1, y1, z1) = e["from"], e["to"]
        faces = e.get("faces", {})
        # 顶面
        if "up" in faces:
            t = face_tex(assets, textures, faces["up"], [x0, z0, x1, z1])
            if t:
                affine_quad(canvas, t, P(x0, y1, z0), P(x1, y1, z0), P(x0, y1, z1))
        # 左前面（south，z=z1）
        if "south" in faces:
            t = face_tex(assets, textures, faces["south"], [x0, 16 - y1, x1, 16 - y0])
            if t:
                affine_quad(canvas, shade(t, 0.8), P(x0, y1, z1), P(x1, y1, z1), P(x0, y0, z1))
        # 右前面（east，x=x1）
        if "east" in faces:
            t = face_tex(assets, textures, faces["east"], [16 - z1, 16 - y1, 16 - z0, 16 - y0])
            if t:
                affine_quad(canvas, shade(t, 0.6), P(x1, y1, z1), P(x1, y1, z0), P(x1, y0, z1))
    return canvas.resize((SIZE, SIZE), Image.LANCZOS)


def render_flat(assets, textures):
    layers = []
    for i in range(4):
        ref = resolve(textures, textures.get(f"layer{i}", ""))
        if ref:
            im = assets.tex(ref)
            if im is not None:
                layers.append(im)
    if not layers:
        return None
    base = Image.new("RGBA", layers[0].size, (0, 0, 0, 0))
    for im in layers:
        base.alpha_composite(im.resize(base.size, Image.NEAREST))
    return base.resize((SIZE, SIZE), Image.NEAREST)


def render_chest(assets, kind):
    im = assets.tex(f"entity/chest/{kind}")
    if im is None:
        return None
    s = im.width / 64
    c = lambda x0, y0, x1, y1: im.crop((int(x0 * s), int(y0 * s), int(x1 * s), int(y1 * s)))
    top = c(14, 0, 28, 14).transpose(Image.FLIP_TOP_BOTTOM)
    front = Image.new("RGBA", (int(14 * s), int(14 * s)))
    front.paste(c(14, 14, 28, 19), (0, 0))
    front.paste(c(14, 33, 28, 43), (0, int(5 * s)))
    side = Image.new("RGBA", (int(14 * s), int(14 * s)))
    side.paste(c(0, 14, 14, 19), (0, 0))
    side.paste(c(0, 33, 14, 43), (0, int(5 * s)))
    big = SIZE * R
    canvas = Image.new("RGBA", (big, big), (0, 0, 0, 0))
    sc = big / 16 / 1.75
    cx, cy = big / 2, big / 2

    def P(x, y, z):
        x, y, z = x - 8, y - 8, z - 8
        return (cx + (x - z) * math.cos(math.radians(30)) * sc, cy + ((x + z) * math.sin(math.radians(30)) - y) * sc)

    affine_quad(canvas, top, P(1, 14, 1), P(15, 14, 1), P(1, 14, 15))
    affine_quad(canvas, shade(front, 0.8), P(1, 14, 15), P(15, 14, 15), P(1, 0, 15))
    affine_quad(canvas, shade(side, 0.6), P(15, 14, 15), P(15, 14, 1), P(15, 0, 15))
    return canvas.resize((SIZE, SIZE), Image.LANCZOS)


def rot(axis, deg):
    c, s = math.cos(math.radians(deg)), math.sin(math.radians(deg))
    if axis == "x":
        return [[1, 0, 0], [0, c, -s], [0, s, c]]
    if axis == "y":
        return [[c, 0, s], [0, 1, 0], [-s, 0, c]]
    return [[c, -s, 0], [s, c, 0], [0, 0, 1]]


def render_shield(assets):
    """盾牌是 special 模型（两块长方体 + 实体贴图），按物品栏显示角度投影渲染"""
    im = assets.tex("entity/shield/shield_base_nopattern")
    if im is None:
        return None
    s = im.width / 64
    # 物品栏显示旋转 [15, -25, -5]（x, y, z）
    rm = rot("z", -5)
    for axis, deg in (("y", -25), ("x", 15)):
        r = rot(axis, deg)
        rm = [[sum(rm[i][k] * r[k][j] for k in range(3)) for j in range(3)] for i in range(3)]
    boxes = [((-6, -11, -2), (6, 11, -1), (0, 0)), ((-1, -3, -1), (1, 3, 5), (26, 0))]
    faces, corners = [], []
    for (x0, y0, z0), (x1, y1, z1), (u, v) in boxes:
        dx, dy, dz = x1 - x0, y1 - y0, z1 - z0
        # 每面：三个模型顶点（左上、右上、左下）和贴图裁切框（标准盒式 UV 布局）
        sides = [
            (((x0, y0, z0), (x1, y0, z0), (x0, y1, z0)), (u + dz, v + dz, u + dz + dx, v + dz + dy)),
            (((x1, y0, z1), (x0, y0, z1), (x1, y1, z1)), (u + 2 * dz + dx, v + dz, u + 2 * dz + 2 * dx, v + dz + dy)),
            (((x0, y0, z0), (x0, y0, z1), (x0, y1, z0)), (u, v + dz, u + dz, v + dz + dy)),
            (((x1, y0, z1), (x1, y0, z0), (x1, y1, z1)), (u + dz + dx, v + dz, u + 2 * dz + dx, v + dz + dy)),
            (((x0, y0, z1), (x1, y0, z1), (x0, y0, z0)), (u + dz, v, u + dz + dx, v + dz)),
            (((x0, y1, z0), (x1, y1, z0), (x0, y1, z1)), (u + dz + dx, v + dy + dz, u + dz + 2 * dx, v + dy + 2 * dz)),
        ]
        for pts3, (tu0, tv0, tu1, tv1) in sides:
            p3 = [[sum(rm[i][k] * p[k] for k in range(3)) for i in range(3)] for p in pts3]
            # 屏幕 y 向下，用投影面积符号判断面是否朝前（相机在 -z）
            nz = (p3[1][0] - p3[0][0]) * (p3[2][1] - p3[0][1]) - (p3[1][1] - p3[0][1]) * (p3[2][0] - p3[0][0])
            if nz <= 0:
                continue
            crop = im.crop((int(tu0 * s), int(tv0 * s), int(tu1 * s), int(tv1 * s)))
            if crop.width <= 0 or crop.height <= 0:
                continue
            pts2 = [(p[0], p[1]) for p in p3]
            corners += pts2 + [(pts2[1][0] + pts2[2][0] - pts2[0][0], pts2[1][1] + pts2[2][1] - pts2[0][1])]
            faces.append((sum(p[2] for p in p3) / 3, crop, pts2))
    if not faces:
        return None
    minx, maxx = min(p[0] for p in corners), max(p[0] for p in corners)
    miny, maxy = min(p[1] for p in corners), max(p[1] for p in corners)
    big = SIZE * R
    margin = 3 * R  # 四周留 3 像素
    k = (big - 2 * margin) / max(maxx - minx, maxy - miny)
    ox = big / 2 - (minx + maxx) / 2 * k
    oy = big / 2 - (miny + maxy) / 2 * k
    canvas = Image.new("RGBA", (big, big), (0, 0, 0, 0))
    faces.sort(key=lambda f: -f[0])  # 先画远的（z 大）
    for _, crop, pts2 in faces:
        affine_quad(canvas, crop, *[(x * k + ox, y * k + oy) for x, y in pts2])
    return canvas.resize((SIZE, SIZE), Image.LANCZOS)


def render(assets, item):
    p = f"assets/minecraft/items/{item}.json"
    if p not in assets.names:
        return None
    m = find_model(assets.json(p)["model"])
    if isinstance(m, tuple):  # special：箱子、盾牌等
        kind = m[2].get("type", "")
        if kind.endswith("chest"):
            return render_chest(assets, m[2].get("texture", "").replace("minecraft:", "") or "normal")
        if kind.endswith("shield"):
            return render_shield(assets)
        m = m[1]
    if not m:
        return None
    chain, textures, elements = assets.model(m)
    if any(c.endswith("generated") or c.endswith("handheld") for c in chain) or not elements:
        return render_flat(assets, textures)
    return render_block(assets, textures, elements)


def glint(im):
    """附魔光效：在不透明的像素上叠一层斜条纹紫光（游戏里是动画，这里取一帧）"""
    a = np.asarray(im.convert("RGBA")).astype(np.float32)
    h, w = a.shape[:2]
    yy, xx = np.mgrid[0:h, 0:w]
    band = (np.sin((xx + yy) / w * math.pi * 3) + 1) / 2  # 0..1 斜条纹
    strength = (0.25 + 0.45 * band)[..., None]
    purple = np.array([168, 96, 255], dtype=np.float32)
    rgb = a[..., :3] + (purple - a[..., :3]) * strength * 0.6 + purple * strength * 0.15
    a[..., :3] = np.clip(rgb, 0, 255)
    return Image.fromarray(a.astype(np.uint8), "RGBA")


def main():
    out = sys.argv[1] if len(sys.argv) > 1 else os.path.join(ROOT, "build-out", "icons")
    os.makedirs(out, exist_ok=True)
    mc = read_conf().get("MC_VERSION", "26.3")
    manifest = json.loads(get("https://piston-meta.mojang.com/mc/game/version_manifest_v2.json"))
    ver = next(v for v in manifest["versions"] if v["id"] == mc)
    vj = json.loads(get(ver["url"]))
    client = vj["downloads"]["client"]
    assets = Assets(get_cached(client["url"], f"client-{client['sha1']}.jar"))
    index = json.loads(get(vj["assetIndex"]["url"]))
    h = index["objects"]["minecraft/lang/zh_cn.json"]["hash"]
    lang = json.loads(get_cached(f"https://resources.download.minecraft.net/{h[:2]}/{h}", f"lang-zh_cn-{h}.json"))

    names, missing = {}, []
    for item in wanted_items():
        names[item] = lang.get(f"item.minecraft.{item}") or lang.get(f"block.minecraft.{item}") or item
        try:
            im = render(assets, item)
        except Exception as e:  # noqa
            print("渲染出错", item, e)
            im = None
        if im is None:
            missing.append(item)
            continue
        if item in ("enchanted_book", "enchanted_golden_apple"):
            im = glint(im)
        im.save(os.path.join(out, f"{item}.png"))
    json.dump(names, open(os.path.join(out, "names.json"), "w", encoding="utf-8"), ensure_ascii=False, indent=0)
    print(f"图标 {len(names) - len(missing)} 个，缺 {len(missing)} 个：{missing}")


if __name__ == "__main__":
    main()
