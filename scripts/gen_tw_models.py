#!/usr/bin/env python3
"""
把暮色森林模组（TeamTwilight/twilightforest）的 娜迦、巫妖、九头蛇 模型转成 BetterModel 用的 .bbmodel。

模组的模型写在 Java 代码里（LayerDefinition：addOrReplaceChild + addBox），这里解析那几行，
按 Minecraft 实体模型的约定换成 Blockbench 坐标（x 取反、y = 24 - y，z 不变），贴图直接嵌进文件，
再加上简单的 待机 idle / 移动 walk / 攻击 attack 动画。

用法：
  git clone -b 1.21.x --depth 1 https://github.com/TeamTwilight/twilightforest.git /tmp/tf121
  python3 scripts/gen_tw_models.py /tmp/tf121
输出到 server/plugins/BetterModel/models/tw_*.bbmodel（部署时铺到服务器的 plugins/BetterModel/models）。

许可：几何数据来自模组 src/main/java（LGPL-2.1），贴图来自 1.21.x 分支 assets（CC BY-NC-SA 4.0，见 ASSET_LICENSE）。
生成的 .bbmodel 是改编作品，按 CC BY-NC-SA 4.0 发布，不得用于收费。
"""
import base64
import json
import math
import os
import re
import sys
import uuid

ROOT = os.path.dirname(os.path.dirname(os.path.abspath(__file__)))
OUT = os.path.join(ROOT, "server", "plugins", "BetterModel", "models")
NS = uuid.UUID("6f1c2d3e-0000-4000-8000-6a69616e6768")  # 固定命名空间：同样的输入生成同样的文件


def uid(*parts):
    return str(uuid.uuid5(NS, "/".join(str(p) for p in parts)))


# ---------------------------------------------------------------- 解析 Java
NUM = r"-?[0-9.]+F?"


def f(s):
    return float(s.rstrip("Ff"))


def parse_layer(java_path):
    """返回 {name: part}，part = {parent, offset, rot, boxes:[(u,v,x,y,z,w,h,d,inflate,mirror)]}"""
    src = open(java_path, encoding="utf-8").read()
    body = src[src.index("create()"):]
    body = body[:body.index("LayerDefinition.create")]
    vars_ = {"partdefinition": None, "root": None}
    parts = {}
    # 每条 addOrReplaceChild 语句
    for m in re.finditer(r"(?:(?:PartDefinition|var)\s+(\w+)\s*=\s*)?(\w+)\.addOrReplaceChild\(\s*\"(\w+)\"(.*?)\);", body, re.S):
        var, parent_var, name, rest = m.groups()
        parent = vars_.get(parent_var)
        mirror = False
        boxes = []
        u = v = 0
        for tok in re.finditer(r"\.mirror\(\)|\.texOffs\((\d+),\s*(\d+)\)|\.addBox\(([^;]*?)\)(?=\s*[.,\n])", rest):
            t = tok.group(0)
            if t.startswith(".mirror"):
                mirror = True
            elif t.startswith(".texOffs"):
                u, v = int(tok.group(1)), int(tok.group(2))
            else:
                args = tok.group(3)
                nums = re.findall(NUM, args.split("new CubeDeformation")[0].split("CubeDeformation.NONE")[0])
                x, y, z, w, h, d = [f(n) for n in nums[:6]]
                infl = 0.0
                cd = re.search(r"new CubeDeformation\((" + NUM + r")\)", args)
                if cd:
                    infl = f(cd.group(1))
                boxes.append((u, v, x, y, z, w, h, d, infl, mirror))
        pose = re.search(r"PartPose\.(ZERO|offset|offsetAndRotation)\(([^)]*)\)", rest)
        off, rot = (0, 0, 0), (0, 0, 0)
        if pose and pose.group(1) != "ZERO":
            n = [f(x) for x in re.findall(NUM, pose.group(2))]
            off = tuple(n[:3])
            if pose.group(1) == "offsetAndRotation":
                rot = tuple(n[3:6])
        parts[name] = {"parent": parent, "offset": off, "rot": rot, "boxes": boxes}
        if var:
            vars_[var] = name
    return parts


# ---------------------------------------------------------------- 构建 bbmodel
class Model:
    def __init__(self, name, tex_w, tex_h):
        self.name = name
        self.tex_w, self.tex_h = tex_w, tex_h
        self.textures = []
        self.elements = []
        self.groups = {}  # name -> dict
        self.children = {}  # group name -> [("g", name) | ("e", uuid)]
        self.roots = []
        self.anims = []

    def texture(self, path, name):
        from PIL import Image
        im = Image.open(path)
        data = base64.b64encode(open(path, "rb").read()).decode()
        idx = len(self.textures)
        self.textures.append({
            "name": name, "path": "", "folder": "", "namespace": "", "id": str(idx), "group": "", "scope": 0,
            "width": im.width, "height": im.height, "uv_width": im.width, "uv_height": im.height,
            "particle": idx == 0, "use_as_default": False, "layers_enabled": False, "sync_to_project": "",
            "file_format": "png", "render_mode": "default", "render_sides": "auto", "wrap_mode": "limited",
            "pbr_channel": "color", "fps": 7, "force_translucent": False, "frame_time": 1, "frame_order_type": "loop",
            "frame_order": "", "frame_interpolate": False, "visible": True, "internal": True, "saved": False,
            "uuid": uid(self.name, "tex", name), "source": "data:image/png;base64," + data,
        })
        return idx

    def group(self, name, origin, rotation=(0, 0, 0), parent=None):
        g = {"name": name, "uuid": uid(self.name, "g", name), "export": True, "locked": False, "scope": 0,
             "selected": False, "visibility": True, "_static": {"properties": {}, "temp_data": {}},
             "origin": [round(c, 4) for c in origin], "rotation": [round(c, 4) for c in rotation], "color": 0,
             "children": [], "reset": False, "shade": True, "mirror_uv": False, "autouv": 0, "isOpen": True,
             "primary_selected": False}
        self.groups[name] = g
        self.children[name] = []
        (self.children[parent] if parent else self.roots).append(("g", name))
        return g

    def box(self, group, frm, to, uv, tex, inflate=0.0, mirror=False, label="cube"):
        """uv = (u, v, w, h, d)：Minecraft 方块 UV 布局"""
        u, v, w, h, d = uv
        faces = {
            "north": [u + d, v + d, u + d + w, v + d + h],
            "east": [u, v + d, u + d, v + d + h],
            "south": [u + 2 * d + w, v + d, u + 2 * d + 2 * w, v + d + h],
            "west": [u + d + w, v + d, u + 2 * d + w, v + d + h],
            "up": [u + d + w, v + d, u + d, v],
            "down": [u + d + 2 * w, v, u + d + w, v + d],
        }
        if mirror:
            faces = {k: [x[2], x[1], x[0], x[3]] for k, x in faces.items()}
            faces["east"], faces["west"] = faces["west"], faces["east"]
        eid = uid(self.name, "e", group, len(self.elements))
        g = self.groups[group]
        self.elements.append({
            "name": label, "box_uv": False, "render_order": "default", "locked": False, "export": True, "scope": 0,
            "allow_mirror_modeling": True, "from": [round(c, 4) for c in frm], "to": [round(c, 4) for c in to],
            "autouv": 0, "color": 0, "inflate": round(inflate, 4), "origin": list(g["origin"]),
            "faces": {k: {"uv": [float(c) for c in x], "texture": tex} for k, x in faces.items()},
            "type": "cube", "uuid": eid,
        })
        self.children[group].append(("e", eid))

    def anim(self, name, length, loop, tracks):
        """tracks = {group: {"rotation"|"position": [(t, x, y, z), ...]}}"""
        animators = {}
        for gname, chans in tracks.items():
            g = self.groups[gname]
            kfs = []
            for ch, pts in chans.items():
                for i, (t, x, y, z) in enumerate(pts):
                    kfs.append({"channel": ch, "data_points": [{"x": f"{x:.3f}", "y": f"{y:.3f}", "z": f"{z:.3f}"}],
                                "uuid": uid(self.name, name, gname, ch, i), "time": round(t, 4), "color": -1,
                                "interpolation": "catmullrom"})
            animators[g["uuid"]] = {"name": gname, "type": "bone", "rotation_global": False,
                                    "quaternion_interpolation": False, "keyframes": kfs}
        self.anims.append({"uuid": uid(self.name, "anim", name), "name": name, "loop": loop, "override": False,
                           "length": length, "snapping": 20, "selected": False, "group_name": "", "scope": 0,
                           "anim_time_update": "", "blend_weight": "", "start_delay": "", "loop_delay": "",
                           "animators": animators})

    def outline(self, items):
        out = []
        for kind, x in items:
            if kind == "e":
                out.append(x)
            else:
                out.append({"uuid": self.groups[x]["uuid"], "isOpen": True, "children": self.outline(self.children[x])})
        return out

    def save(self, path):
        doc = {
            "meta": {"format_version": "5.0", "model_format": "free", "box_uv": False},
            "name": self.name, "model_identifier": "", "visible_box": [1, 1, 0], "variable_placeholders": "",
            "multi_file_ruleset": "", "variable_placeholder_buttons": [], "timeline_setups": [], "unhandled_root_fields": {},
            "resolution": {"width": self.tex_w, "height": self.tex_h},
            "elements": self.elements, "groups": list(self.groups.values()), "outliner": self.outline(self.roots),
            "textures": self.textures, "animations": self.anims,
        }
        with open(path, "w", encoding="utf-8") as fp:
            json.dump(doc, fp, ensure_ascii=False, separators=(",", ":"))
        print(f"{os.path.relpath(path, ROOT)}: {len(self.elements)} 个方块, {len(self.groups)} 个骨骼, "
              f"动画 {[a['name'] for a in self.anims]}, {os.path.getsize(path) // 1024} KB")


def add_parts(m, parts, tex, k, lift=0.0, prefix=None):
    """把解析出的部件按层级放进模型。k = 缩放（几何放大缩小，UV 不变），lift = 整体抬高（模型像素）"""
    abs_pivot = {}

    def pivot(name):
        if name in abs_pivot:
            return abs_pivot[name]
        p = parts[name]
        base = pivot(p["parent"]) if p["parent"] else (0.0, 0.0, 0.0)
        r = (base[0] + p["offset"][0], base[1] + p["offset"][1], base[2] + p["offset"][2])
        abs_pivot[name] = r
        return r

    def bb(x, y, z):  # Minecraft 模型坐标 → Blockbench（y 向上，地面在 0）
        return (-x * k, (24 - y) * k + lift, z * k)

    for name, p in parts.items():  # 字典保持了代码里的顺序，父部件一定在前
        P = pivot(name)
        gname = (prefix or {}).get(name, name)
        parent = (prefix or {}).get(p["parent"], p["parent"]) if p["parent"] else None
        rx, ry, rz = p["rot"]
        m.group(gname, bb(*P), (-math.degrees(rx), -math.degrees(ry), math.degrees(rz)), parent)
        for (u, v, x, y, z, w, h, d, infl, mir) in p["boxes"]:
            a = bb(P[0] + x + w, P[1] + y + h, P[2] + z)
            b = bb(P[0] + x, P[1] + y, P[2] + z + d)
            m.box(gname, a, b, (u, v, int(w), int(h), int(d)), tex, infl * k, mir, name)


def sine(length, amp, axis, phase=0.0, steps=8, base=(0, 0, 0)):
    """一个周期的正弦关键帧：axis 0/1/2 = x/y/z"""
    pts = []
    for i in range(steps + 1):
        t = length * i / steps
        val = amp * math.sin(2 * math.pi * i / steps + phase)
        xyz = list(base)
        xyz[axis] += val
        pts.append((t, *xyz))
    return pts


def hold(length, x, y, z):
    return [(0, x, y, z), (length, x, y, z)]


# ---------------------------------------------------------------- 三个首领
def naga(tf):
    tex_dir = os.path.join(tf, "src/main/resources/assets/twilightforest/textures/entity")
    parts = parse_layer(os.path.join(tf, "src/main/java/twilightforest/client/model/entity/NagaModel.java"))
    head = parts["head"]["boxes"][0]  # 16×16×16，64×32 贴图
    m = Model("tw_naga", 64, 32)
    t_head = m.texture(os.path.join(tex_dir, "nagahead.png"), "nagahead.png")
    t_seg = m.texture(os.path.join(tex_dir, "nagasegment.png"), "nagasegment.png")
    k = 2.0  # 模组里娜迦按 2 倍画；这里直接放大几何
    u, v = head[0], head[1]
    # 头：贴地，正面朝 -Z
    m.group("head", (0, 8 * k, 0))
    m.box("head", (-8 * k, 0, -8 * k), (8 * k, 16 * k, 8 * k), (u, v, 16, 16, 16), t_head, 0, False, "head")
    # 身体：一节接一节（父子链，摆动会一路传下去），越往后越细
    segs = 5
    parent = None
    for i in range(segs):
        zf = (8 + 14 * i) * k  # 这一节的前端
        name = f"body_{i + 1}"
        m.group(name, (0, 8 * k, zf), (0, 0, 0), parent)
        infl = -1.0 * (i + 1) * 0.6 * k
        m.box(name, (-8 * k, 0, zf), (8 * k, 16 * k, zf + 16 * k), (0, 0, 16, 16, 16), t_seg, infl, False, name)
        parent = name
    # 待机：头轻轻点、身体微摆
    m.anim("idle", 3.0, "loop", {
        "head": {"rotation": sine(3.0, 4, 0)},
        **{f"body_{i + 1}": {"rotation": sine(3.0, 4, 1, -i * 0.8)} for i in range(segs)},
    })
    # 移动：蛇行
    m.anim("walk", 1.2, "loop", {
        "head": {"rotation": sine(1.2, 10, 1)},
        **{f"body_{i + 1}": {"rotation": sine(1.2, 18, 1, -(i + 1) * 0.9)} for i in range(segs)},
    })
    # 攻击：头往前一探、抬起再咬下
    m.anim("attack", 0.6, "once", {
        "head": {"position": [(0, 0, 0, 0), (0.2, 0, 2, -10), (0.35, 0, 0, -14), (0.6, 0, 0, 0)],
                 "rotation": [(0, 0, 0, 0), (0.2, 20, 0, 0), (0.35, -15, 0, 0), (0.6, 0, 0, 0)]},
    })
    return m


def lich(tf):
    tex_dir = os.path.join(tf, "src/main/resources/assets/twilightforest/textures/entity")
    parts = parse_layer(os.path.join(tf, "src/main/java/twilightforest/client/model/entity/LichModel.java"))
    m = Model("tw_lich", 64, 64)
    tex = m.texture(os.path.join(tex_dir, "twilightlich64.png"), "twilightlich64.png")
    k = 2.2  # 骷髅放大 2.5 倍 ≈ 5 格高；模组巫妖原本约 2.3 格
    add_parts(m, parts, tex, k)
    # 模组里左手一直举过头顶施法，右手平举持杖
    up = (180 - 5, 0, 28)   # 左臂朝上（模组 xRot=-π, zRot=0.5）
    fwd = (90, 0, 0)        # 右臂向前
    m.anim("idle", 3.2, "loop", {
        "left_arm": {"rotation": [(t, up[0] + 6 * math.sin(i * math.pi / 2), 0, up[2] + 6 * math.cos(i * math.pi / 2))
                                  for i, t in enumerate([0, 0.8, 1.6, 2.4, 3.2])]},
        "right_arm": {"rotation": sine(3.2, 5, 0, 0, 4, fwd)},
        "cloak": {"rotation": sine(3.2, 4, 0, 0, 4, (-4, 0, 0))},
        "head": {"rotation": sine(3.2, 3, 0, 1.0, 4)},
    })
    m.anim("walk", 1.0, "loop", {
        "left_arm": {"rotation": hold(1.0, *up)},
        "right_arm": {"rotation": sine(1.0, 10, 0, 0, 4, fwd)},
        "right_leg": {"rotation": sine(1.0, 25, 0, 0, 4)},
        "left_leg": {"rotation": sine(1.0, 25, 0, math.pi, 4)},
        "cloak": {"rotation": sine(1.0, 6, 0, 0, 4, (-10, 0, 0))},
    })
    # 攻击：右手（持杖）举起再挥下
    m.anim("attack", 0.7, "once", {
        "right_arm": {"rotation": [(0, *fwd), (0.25, 160, 0, -10), (0.45, 60, 0, 0), (0.7, *fwd)]},
        "left_arm": {"rotation": [(0, *up), (0.35, up[0] - 20, 0, up[2] + 10), (0.7, *up)]},
    })
    return m


def hydra(tf):
    tex_dir = os.path.join(tf, "src/main/resources/assets/twilightforest/textures/entity")
    parts = parse_layer(os.path.join(tf, "src/main/java/twilightforest/client/model/entity/HydraModel.java"))
    m = Model("tw_hydra", 512, 256)
    tex = m.texture(os.path.join(tex_dir, "hydra4.png"), "hydra4.png")
    k = 0.5  # 模组九头蛇有十几格大；这里缩到约 6 格宽、6 格高
    add_parts(m, parts, tex, k)
    heads = ["head_1", "head_2", "head_3"]
    jaws = ["jaw_1", "jaw_2", "jaw_3"]
    idle = {}
    for i, h in enumerate(heads):
        idle[h] = {"rotation": sine(4.0, 6, 0, i * 2.1), "position": sine(4.0, 1.5, 1, i * 2.1)}
        idle[jaws[i]] = {"rotation": [(0, 0, 0, 0), (2.0, -12, 0, 0), (4.0, 0, 0, 0)]}
    idle["tail_1"] = {"rotation": sine(4.0, 5, 1)}
    m.anim("idle", 4.0, "loop", idle)
    walk = {
        "right_leg": {"rotation": sine(1.6, 18, 0)},
        "left_leg": {"rotation": sine(1.6, 18, 0, math.pi)},
        "tail_1": {"rotation": sine(1.6, 10, 1)},
        "tail_2": {"rotation": sine(1.6, 8, 1, -0.8)},
    }
    for i, h in enumerate(heads):
        walk[h] = {"rotation": sine(1.6, 5, 0, i * 2.1)}
    m.anim("walk", 1.6, "loop", walk)
    atk = {}
    for i, h in enumerate(heads):
        d = i * 0.08
        atk[h] = {"rotation": [(0, 0, 0, 0), (0.25 + d, -20, 0, 0), (0.5 + d, 30, 0, 0), (0.9, 0, 0, 0)],
                  "position": [(0, 0, 0, 0), (0.5 + d, 0, -4, -10), (0.9, 0, 0, 0)]}
        atk[jaws[i]] = {"rotation": [(0, 0, 0, 0), (0.3 + d, -35, 0, 0), (0.55 + d, 0, 0, 0), (0.9, 0, 0, 0)]}
    m.anim("attack", 0.9, "once", atk)
    return m


def main():
    tf = sys.argv[1] if len(sys.argv) > 1 else "/tmp/tf121"
    os.makedirs(OUT, exist_ok=True)
    for build in (naga, lich, hydra):
        m = build(tf)
        m.save(os.path.join(OUT, m.name + ".bbmodel"))


if __name__ == "__main__":
    main()
