#!/usr/bin/env python3
"""
读取 server.conf 和 plugins.txt，找出 Paper 和每个插件的最新稳定版，
下载算出 sha256，写进 plugins.lock。由 GitHub Actions 每天运行。

plugins.lock 每行：目标路径|下载地址|sha256|版本|类型
"""
import hashlib
import json
import os
import sys
import urllib.parse
import urllib.request

UA = "mini-world-server/1.0 (github.com/Destrudos6/mini-world-server)"
ROOT = os.path.dirname(os.path.dirname(os.path.abspath(__file__)))
REPO = os.environ.get("GITHUB_REPOSITORY", "Destrudos6/mini-world-server")
CUSTOM_TAG = "custom-latest"


def http(url, binary=False):
    req = urllib.request.Request(url, headers={"User-Agent": UA})
    with urllib.request.urlopen(req, timeout=120) as r:
        data = r.read()
    return data if binary else data.decode("utf-8")


def sha256_of_url(url):
    h = hashlib.sha256()
    req = urllib.request.Request(url, headers={"User-Agent": UA})
    with urllib.request.urlopen(req, timeout=300) as r:
        while True:
            chunk = r.read(1 << 20)
            if not chunk:
                break
            h.update(chunk)
    return h.hexdigest()


def read_conf():
    conf = {}
    with open(os.path.join(ROOT, "server.conf"), encoding="utf-8") as f:
        for line in f:
            line = line.strip()
            if line and not line.startswith("#") and "=" in line:
                k, v = line.split("=", 1)
                conf[k.strip()] = v.strip()
    return conf


def paper(mc):
    d = json.loads(http(f"https://fill.papermc.io/v3/projects/paper/versions/{mc}/builds"))
    stable = [b for b in d if b.get("channel") == "STABLE"]
    pick = stable[0] if stable else d[0]
    dl = pick["downloads"]["server:default"]
    kind = "stable" if stable else pick.get("channel", "?").lower()
    return ("paper.jar", dl["url"], dl["checksums"]["sha256"], f"{mc}-{pick['id']}", kind)


def modrinth(slug, mc):
    q = urllib.parse.urlencode({"loaders": '["paper"]', "game_versions": f'["{mc}"]'})
    vers = json.loads(http(f"https://api.modrinth.com/v2/project/{slug}/version?{q}"))
    if not vers:
        return None
    rel = [v for v in vers if v["version_type"] == "release"]
    v = rel[0] if rel else vers[0]
    f = next((x for x in v["files"] if x.get("primary")), v["files"][0])
    return (f"plugins/{slug}.jar", f["url"], None, v["version_number"], v["version_type"])


def hangar(slug, mc):
    vers = json.loads(http(f"https://hangar.papermc.io/api/v1/projects/{slug}/versions?limit=25&platform=PAPER"))["result"]
    ok = [v for v in vers if mc in v.get("platformDependencies", {}).get("PAPER", [])]
    if not ok:
        return None
    rel = [v for v in ok if v["channel"]["name"].lower() == "release"]
    v = rel[0] if rel else ok[0]
    d = v["downloads"]["PAPER"]
    return (f"plugins/{slug.lower()}.jar", d["downloadUrl"], d["fileInfo"]["sha256Hash"], v["name"],
            "release" if rel else v["channel"]["name"].lower())


JENKINS = "https://ci.ender.zone/job/EssentialsX/lastSuccessfulBuild"
_jenkins_cache = None


def jenkins(name):
    global _jenkins_cache
    if _jenkins_cache is None:
        _jenkins_cache = json.loads(http(f"{JENKINS}/api/json?tree=number,artifacts[relativePath]"))
    for a in _jenkins_cache["artifacts"]:
        base = a["relativePath"].split("/")[-1]
        if base.startswith(name + "-") and base[len(name) + 1 : len(name) + 2].isdigit():
            ver = base[len(name) + 1 : -4]
            num = _jenkins_cache["number"]
            url = f"https://ci.ender.zone/job/EssentialsX/{num}/artifact/{a['relativePath']}"
            return (f"plugins/{name}.jar", url, None, ver, "dev")
    return None


def custom(name):
    path = os.path.join(ROOT, "build-out", f"{name}.jar")
    if not os.path.exists(path):
        return None
    h = hashlib.sha256(open(path, "rb").read()).hexdigest()
    url = f"https://github.com/{REPO}/releases/download/{CUSTOM_TAG}/{name}.jar"
    return (f"plugins/{name}.jar", url, h, h[:8], "custom")


def main():
    conf = read_conf()
    mc = conf.get("MC_VERSION", "26.3")
    rows, problems = [paper(mc)], []
    with open(os.path.join(ROOT, "plugins.txt"), encoding="utf-8") as f:
        names = [l.strip() for l in f if l.strip() and not l.strip().startswith("#")]
    for n in names:
        try:
            if n.startswith("jenkins:"):
                r = jenkins(n[8:])
            elif n.startswith("hangar:"):
                r = hangar(n[7:], mc)
            elif n.startswith("custom:"):
                r = custom(n[7:])
            else:
                r = modrinth(n, mc)
        except Exception as e:  # noqa
            r, err = None, str(e)
        else:
            err = "没有支持这个版本的文件"
        if r is None:
            problems.append(f"{n}: {err}")
            continue
        rows.append(r)

    out = []
    for path, url, sha, ver, kind in rows:
        if not sha:
            sha = sha256_of_url(url)
        out.append("|".join([path, url, sha, ver, kind]))
        print(f"{path:32} {ver:28} {kind}")

    header = [
        "# 自动生成，别手改。改 plugins.txt 或 server.conf，Actions 会重新生成",
        f"# MC_VERSION={mc}",
        "# 目标路径|下载地址|sha256|版本|类型",
    ]
    with open(os.path.join(ROOT, "plugins.lock"), "w", encoding="utf-8") as f:
        f.write("\n".join(header + out) + "\n")

    if problems:
        print("\n以下插件没找到，已跳过：")
        for p in problems:
            print("  " + p)
        os.makedirs(os.path.join(ROOT, "build-out"), exist_ok=True)
        with open(os.path.join(ROOT, "build-out", "problems.txt"), "w", encoding="utf-8") as f:
            f.write("\n".join(problems) + "\n")


if __name__ == "__main__":
    sys.exit(main())
