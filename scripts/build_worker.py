#!/usr/bin/env python3
"""
打包网页 Worker：把 ranks.json、shop.txt、物品中文名、网页 HTML 塞进 web/worker.js
  python3 scripts/build_worker.py [names.json 路径]
输出 build-out/worker.js
"""
import json
import os
import sys
import urllib.request

ROOT = os.path.dirname(os.path.dirname(os.path.abspath(__file__)))
REPO = os.environ.get("GITHUB_REPOSITORY", "Destrudos6/mini-world-server")


def load_names(path):
    if path and os.path.exists(path):
        return json.load(open(path, encoding="utf-8"))
    url = f"https://raw.githubusercontent.com/{REPO}/icons/names.json"
    return json.loads(urllib.request.urlopen(url, timeout=60).read())


def main():
    names = load_names(sys.argv[1] if len(sys.argv) > 1 else os.path.join(ROOT, "build-out", "icons", "names.json"))
    ranks = json.load(open(os.path.join(ROOT, "ranks.json"), encoding="utf-8"))
    shop = []
    for line in open(os.path.join(ROOT, "shop.txt"), encoding="utf-8"):
        line = line.strip()
        if not line or line.startswith("#"):
            continue
        parts = (line.split("|") + [""] * 6)[:6]
        cat, item, amount, price, min_level, name = [p.strip() for p in parts]
        shop.append({
            "key": item, "id": "enchanted_book" if item.startswith("book:") else item, "cat": cat, "amount": int(amount), "price": int(price),
            "min_level": int(min_level or 0), "name": name or names.get(item, item),
        })
    keys = [s["key"] for s in shop]
    assert len(keys) == len(set(keys)), "shop.txt 有重复物品"
    data = {"ranks": ranks, "shop": shop, "names": {}, "repo": REPO, "test": os.environ.get("JH_TEST") == "1",
        "admins": [l.strip().lower() for l in open(os.path.join(ROOT, "admins.txt"), encoding="utf-8") if l.strip() and not l.startswith("#")] if os.path.exists(os.path.join(ROOT, "admins.txt")) else []}
    src = open(os.path.join(ROOT, "web", "worker.js"), encoding="utf-8").read()
    html = open(os.path.join(ROOT, "web", "app.html"), encoding="utf-8").read()
    import hashlib  # 配置变了就换地址，浏览器不会用旧缓存
    html = html.replace("__BUILD__", hashlib.sha1(json.dumps([ranks, shop], ensure_ascii=False).encode()).hexdigest()[:10])
    src = src.replace('/*__DATA__*/ { ranks: [], shop: [], names: {}, repo: "" }', json.dumps(data, ensure_ascii=False), 1)
    src = src.replace('/*__HTML__*/ ""', json.dumps(html, ensure_ascii=False), 1)
    os.makedirs(os.path.join(ROOT, "build-out"), exist_ok=True)
    open(os.path.join(ROOT, "build-out", "worker.js"), "w", encoding="utf-8").write(src)
    # 给桥接插件用的商店表
    json.dump(shop, open(os.path.join(ROOT, "build-out", "shop.json"), "w", encoding="utf-8"), ensure_ascii=False)
    print(f"打包完成：{len(ranks)} 个境界，{len(shop)} 件商品")


if __name__ == "__main__":
    main()
