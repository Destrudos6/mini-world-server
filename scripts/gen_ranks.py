#!/usr/bin/env python3
"""
把 ranks.txt 生成为：
  server/plugins/LuckPerms/yaml-storage/groups/*.yml   LuckPerms 分组（每次启动覆盖）
  server/plugins/LuckPerms/yaml-storage/tracks/jianghu.yml  晋升线
  ranks.json                                             给桥接插件和网页用
"""
import json
import os
import re

GIFTS = {
    "新手礼包": [["stone_sword", 1], ["stone_pickaxe", 1], ["stone_axe", 1], ["stone_shovel", 1], ["bread", 16], ["torch", 32]],
    "专属纪念品": [["totem_of_undying", 1], ["enchanted_golden_apple", 2], ["firework_rocket", 64]],
}


def parse_reward(text, level):
    r = {"coins": level * 20, "claim": 0, "fly_claim": 0, "fly_global": 0, "discount": None, "limit_add": 0, "limit_double": False, "items": []}
    for m in re.finditer(r"领地 \+(\d+)", text):
        r["claim"] += int(m.group(1))
    m = re.search(r"领地飞行券×(\d+)", text)
    if m:
        r["fly_claim"] = int(m.group(1))
    m = re.search(r"全图飞行券×(\d+)", text)
    if m:
        r["fly_global"] = int(m.group(1))
    m = re.search(r"商店 (\d) 折", text)
    if m:
        r["discount"] = int(m.group(1)) / 10
    m = re.search(r"每日限购 \+(\d+)", text)
    if m:
        r["limit_add"] = int(m.group(1))
    if "每日限购翻倍" in text:
        r["limit_double"] = True
    for k, v in GIFTS.items():
        if k in text:
            r["items"] += v
    return r

ROOT = os.path.dirname(os.path.dirname(os.path.abspath(__file__)))
LP = os.path.join(ROOT, "server", "plugins", "LuckPerms", "yaml-storage")


def q(s):
    return "'" + s.replace("'", "''") + "'"


def group_name(n):
    return "default" if n == 0 else f"lv{n:02d}"


def main():
    ranks = []
    with open(os.path.join(ROOT, "ranks.txt"), encoding="utf-8") as f:
        for line in f:
            line = line.strip()
            if not line or line.startswith("#"):
                continue
            n, realm, name, color, hours, perms, reward = (line.split("|") + [""] * 7)[:7]
            ranks.append({
                "level": int(n), "realm": realm, "name": name, "color": color,
                "hours": float(hours), "group": group_name(int(n)),
                "perms": [p.strip() for p in perms.split(",") if p.strip()],
                "reward": reward, **parse_reward(reward, int(n)),
            })
    ranks.sort(key=lambda r: r["level"])
    assert [r["level"] for r in ranks] == list(range(len(ranks))), "编号必须从 0 连续"

    gdir = os.path.join(LP, "groups")
    os.makedirs(gdir, exist_ok=True)
    os.makedirs(os.path.join(LP, "tracks"), exist_ok=True)
    for old in os.listdir(gdir):
        if old == "default.yml" or (old.startswith("lv") and old.endswith(".yml")):
            os.remove(os.path.join(gdir, old))

    for i, r in enumerate(ranks):
        lines = [f"name: {r['group']}", "permissions:"]
        lines.append(f"- weight.{r['level']}")
        for p in r["perms"]:
            if p.startswith("-"):
                lines += [f"- {p[1:]}:", "    value: false"]
            else:
                lines.append(f"- {p}")
        if i > 0:
            lines += ["parents:", f"- {ranks[i - 1]['group']}"]
        lines += ["prefixes:", f"- {q(r['color'] + '[' + r['name'] + '] ')}:", f"    priority: {r['level']}"]
        lines += ["meta:", f"- jianghu-level:", f"    value: '{r['level']}'", f"- jianghu-realm:", f"    value: {q(r['realm'])}"]
        with open(os.path.join(gdir, r["group"] + ".yml"), "w", encoding="utf-8") as f:
            f.write("\n".join(lines) + "\n")

    with open(os.path.join(LP, "tracks", "jianghu.yml"), "w", encoding="utf-8") as f:
        f.write("name: jianghu\ngroups:\n" + "".join(f"- {r['group']}\n" for r in ranks))

    with open(os.path.join(ROOT, "ranks.json"), "w", encoding="utf-8") as f:
        json.dump([{k: v for k, v in r.items() if k != "perms"} for r in ranks], f, ensure_ascii=False, indent=1)
    print(f"已生成 {len(ranks)} 个境界")


if __name__ == "__main__":
    main()
