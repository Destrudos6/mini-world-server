#!/usr/bin/env python3
"""
读取 server.conf 和 plugins.txt，找出 Paper 和每个插件的最新稳定版，
下载算出 sha256，写进 plugins.lock。由 GitHub Actions 每天运行。

plugins.lock 每行：目标路径|下载地址|sha256|版本|类型

查询失败（限流、网络异常、暂时没有支持当前版本的版本）时沿用旧 plugins.lock 里的那一行并告警，
避免下次开服时 deploy.sh 删掉已装的插件；只有 plugins.txt 里删掉的插件才会从 lock 移除。
自测（不联网）：python3 scripts/resolve.py --self-test
"""
import hashlib
import json
import os
import sys
import tempfile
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


def read_conf(root=ROOT):
    conf = {}
    with open(os.path.join(root, "server.conf"), encoding="utf-8") as f:
        for line in f:
            line = line.strip()
            if line and not line.startswith("#") and "=" in line:
                k, v = line.split("=", 1)
                conf[k.strip()] = v.strip()
    return conf


def paper(mc):
    d = json.loads(http(f"https://fill.papermc.io/v3/projects/paper/versions/{mc}/builds"))
    if not d:
        raise LookupError(f"Paper {mc} 没有构建")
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


def custom(name, root=ROOT):
    path = os.path.join(root, "build-out", f"{name}.jar")
    if not os.path.exists(path):
        raise LookupError(f"build-out/{name}.jar 不存在")
    with open(path, "rb") as f:
        h = hashlib.sha256(f.read()).hexdigest()
    url = f"https://github.com/{REPO}/releases/download/{CUSTOM_TAG}/{name}.jar"
    return (f"plugins/{name}.jar", url, h, h[:8], "custom")


def lookup(entry, mc, root=ROOT):
    if entry == "paper":
        return paper(mc)
    if entry.startswith("jenkins:"):
        r = jenkins(entry[8:])
    elif entry.startswith("hangar:"):
        r = hangar(entry[7:], mc)
    elif entry.startswith("custom:"):
        r = custom(entry[7:], root)
    else:
        r = modrinth(entry, mc)
    if r is None:
        raise LookupError(f"没有支持 {mc} 的文件")
    return r


def lock_path_of(entry):
    """plugins.txt 的一行（或 paper）在 plugins.lock 里的目标路径。"""
    if entry == "paper":
        return "paper.jar"
    if entry.startswith("jenkins:"):
        return f"plugins/{entry[8:]}.jar"
    if entry.startswith("hangar:"):
        return f"plugins/{entry[7:].lower()}.jar"
    if entry.startswith("custom:"):
        return f"plugins/{entry[7:]}.jar"
    return f"plugins/{entry}.jar"


def read_old_lock(path):
    """旧 lock 按目标路径索引；文件不存在或行损坏只告警，不抛异常。"""
    rows = {}
    try:
        with open(path, encoding="utf-8") as f:
            lines = f.readlines()
    except FileNotFoundError:
        return rows
    except OSError as e:
        print(f"警告：读不了旧 plugins.lock（{e}），本次不会沿用旧行", file=sys.stderr)
        return rows
    for line in lines:
        line = line.strip()
        if not line or line.startswith("#"):
            continue
        parts = line.split("|", 4)
        if len(parts) < 5 or not parts[0] or not parts[1] or not parts[2]:
            print(f"警告：旧 plugins.lock 这一行不完整，已忽略：{line}", file=sys.stderr)
            continue
        rows[parts[0]] = tuple(parts)
    return rows


def write_atomic(path, text):
    d = os.path.dirname(path) or "."
    os.makedirs(d, exist_ok=True)
    fd, tmp = tempfile.mkstemp(prefix="." + os.path.basename(path) + ".", suffix=".tmp", dir=d)
    try:
        with os.fdopen(fd, "w", encoding="utf-8") as f:
            f.write(text)
        os.chmod(tmp, 0o644)
        os.replace(tmp, path)
    except BaseException:
        try:
            os.unlink(tmp)
        except OSError:
            pass
        raise


def run(root=ROOT, lookup_fn=lookup, hasher=sha256_of_url):
    conf = read_conf(root)
    mc = conf.get("MC_VERSION", "26.3")
    lock_file = os.path.join(root, "plugins.lock")
    old_rows = read_old_lock(lock_file)
    with open(os.path.join(root, "plugins.txt"), encoding="utf-8") as f:
        names = [l.strip() for l in f if l.strip() and not l.strip().startswith("#")]

    rows, problems = [], []
    for entry in ["paper"] + names:
        old = old_rows.get(lock_path_of(entry))
        try:
            path, url, sha, ver, kind = lookup_fn(entry, mc, root)
            # 地址没变且旧 lock 里有 sha：直接沿用，不必重新下载整个文件
            if not sha and old is not None and old[1] == url and old[2]:
                sha = old[2]
            if not sha:
                sha = hasher(url)
            if not path or not url or not sha:
                raise ValueError(f"返回的数据不完整：{path!r} {url!r} {sha!r}")
            rows.append((path, url, sha, ver, kind))
            continue
        except Exception as e:  # noqa
            err = str(e) or e.__class__.__name__

        if old is not None:
            rows.append(old)
            msg = f"{entry}: 暂时查询失败，沿用旧 lock 里的 {old[0]} {old[3]}（{err}）"
            problems.append(msg)
            print(f"警告：{msg}", file=sys.stderr)
        elif entry == "paper":
            print(f"错误：查询 Paper 失败，旧 lock 里也没有 paper.jar，plugins.lock 保持不变（{err}）", file=sys.stderr)
            return 1
        else:
            msg = f"{entry}: 暂时查询失败，旧 lock 里没有记录，已跳过（{err}）"
            problems.append(msg)
            print(f"警告：{msg}", file=sys.stderr)

    if not rows:
        print("错误：没有任何可以写入的行，plugins.lock 保持不变", file=sys.stderr)
        return 1

    out = []
    for path, url, sha, ver, kind in rows:
        out.append("|".join([path, url, sha, ver, kind]))
        print(f"{path:32} {ver:28} {kind}")

    header = [
        "# 自动生成，别手改。改 plugins.txt 或 server.conf，Actions 会重新生成",
        f"# MC_VERSION={mc}",
        "# 目标路径|下载地址|sha256|版本|类型",
    ]
    write_atomic(lock_file, "\n".join(header + out) + "\n")

    problems_file = os.path.join(root, "build-out", "problems.txt")
    if problems:
        print("\n以下插件查询失败（旧 lock 里有的已沿用旧行，没有的已跳过）：")
        for p in problems:
            print("  " + p)
        write_atomic(problems_file, "\n".join(problems) + "\n")
    else:
        try:
            os.remove(problems_file)
        except FileNotFoundError:
            pass
    return 0


def self_test():
    """离线自测：不访问网络、不碰仓库文件。"""
    import contextlib
    import io

    PAPER = ("paper.jar", "https://paper.example/1.jar", "a" * 64, "26.3-1", "stable")
    LP_OLD = ("plugins/luckperms.jar", "https://modrinth.example/old.jar", "b" * 64, "v1", "release")
    LP_NEW = ("plugins/luckperms.jar", "https://modrinth.example/new.jar", "c" * 64, "v2", "release")

    def make_root(tmp, name, plugins_txt, lock_rows=None):
        root = os.path.join(tmp, name)
        os.makedirs(root, exist_ok=True)
        with open(os.path.join(root, "server.conf"), "w", encoding="utf-8") as f:
            f.write("MC_VERSION=26.3\n")
        with open(os.path.join(root, "plugins.txt"), "w", encoding="utf-8") as f:
            f.write(plugins_txt)
        if lock_rows is not None:
            with open(os.path.join(root, "plugins.lock"), "w", encoding="utf-8") as f:
                f.write("# 旧 lock\n# MC_VERSION=26.3\n# 目标路径|下载地址|sha256|版本|类型\n")
                f.write("\n".join("|".join(r) for r in lock_rows) + "\n")
        return root

    def lock_lines(root):
        with open(os.path.join(root, "plugins.lock"), encoding="utf-8") as f:
            return [l for l in f.read().splitlines() if l and not l.startswith("#")]

    def call(root, fake, hasher=lambda url: "d" * 64):
        out, err = io.StringIO(), io.StringIO()
        with contextlib.redirect_stdout(out), contextlib.redirect_stderr(err):
            rc = run(root=root, lookup_fn=fake, hasher=hasher)
        return rc, out.getvalue(), err.getvalue()

    def no_temp_files(root):
        return not [f for f in os.listdir(root) if f.endswith(".tmp")]

    with tempfile.TemporaryDirectory() as tmp:
        # 1. 查询失败：保留旧行并告警；全新插件没有旧行时跳过，lock 仍然完整
        root = make_root(tmp, "fallback", "luckperms\nnewplugin\n", [PAPER, LP_OLD])

        def fail_new(entry, mc, r):
            if entry == "paper":
                return PAPER
            if entry == "luckperms":
                raise RuntimeError("429 Too Many Requests")
            raise OSError("timed out")

        rc, out, err = call(root, fail_new)
        assert rc == 0, rc
        assert lock_lines(root) == ["|".join(PAPER), "|".join(LP_OLD)], lock_lines(root)
        assert "luckperms" in err and "沿用旧 lock" in err, err
        assert "newplugin" in err and "已跳过" in err, err
        with open(os.path.join(root, "build-out", "problems.txt"), encoding="utf-8") as f:
            problems = f.read()
        assert "luckperms" in problems and "newplugin" in problems, problems
        assert no_temp_files(root)

        # 2. 正常更新替换；地址变了且远端缺 sha 时下载计算
        root = make_root(tmp, "update", "luckperms\n", [PAPER, LP_OLD])

        def update(entry, mc, r):
            if entry == "paper":
                return PAPER
            return ("plugins/luckperms.jar", LP_NEW[1], None, LP_NEW[3], LP_NEW[4])

        hashed = []

        def hasher(url):
            hashed.append(url)
            return LP_NEW[2]

        rc, out, err = call(root, update, hasher)
        assert rc == 0, rc
        got = lock_lines(root)
        assert "|".join(LP_NEW) in got and "|".join(LP_OLD) not in got, got
        assert hashed == [LP_NEW[1]], hashed
        assert not os.path.exists(os.path.join(root, "build-out", "problems.txt"))
        assert no_temp_files(root)

        # 2b. 下载计算 sha 失败也沿用旧行
        root = make_root(tmp, "hashfail", "luckperms\n", [PAPER, LP_OLD])

        def hasher_fail(url):
            raise OSError("download failed")

        rc, out, err = call(root, update, hasher_fail)
        assert rc == 0, rc
        assert lock_lines(root) == ["|".join(PAPER), "|".join(LP_OLD)], lock_lines(root)
        assert "沿用旧 lock" in err, err

        # 2c. 地址没变且旧行有 sha：直接沿用旧 sha，不再下载
        root = make_root(tmp, "reuse-sha", "luckperms\n", [PAPER, LP_OLD])

        def same_url(entry, mc, r):
            if entry == "paper":
                return PAPER
            return ("plugins/luckperms.jar", LP_OLD[1], None, LP_OLD[3], LP_OLD[4])

        def hasher_unexpected(url):
            raise AssertionError("地址没变不该重新下载：" + url)

        rc, out, err = call(root, same_url, hasher_unexpected)
        assert rc == 0, rc
        assert lock_lines(root) == ["|".join(PAPER), "|".join(LP_OLD)], lock_lines(root)
        assert no_temp_files(root)

        # 3. 没有旧 lock 且 Paper 都查不到：不写空/坏文件，返回非 0
        root = make_root(tmp, "no-lock", "luckperms\n", None)

        def all_fail(entry, mc, r):
            raise OSError("no network")

        rc, out, err = call(root, all_fail)
        assert rc == 1, rc
        assert not os.path.exists(os.path.join(root, "plugins.lock"))
        assert "保持不变" in err, err

        # 4. plugins.txt 里删掉的插件才从新 lock 移除
        removed = ("plugins/removed.jar", "https://modrinth.example/removed.jar", "e" * 64, "1.0", "release")
        root = make_root(tmp, "removed", "luckperms\n", [PAPER, LP_OLD, removed])

        def keep(entry, mc, r):
            if entry == "paper":
                return PAPER
            if entry == "luckperms":
                return LP_NEW
            raise AssertionError("不该查询已删除的插件：" + entry)

        rc, out, err = call(root, keep)
        assert rc == 0, rc
        got = lock_lines(root)
        assert "|".join(LP_NEW) in got and "|".join(removed) not in got, got

    print("resolve.py 自测通过")


def main(argv=None):
    argv = sys.argv[1:] if argv is None else argv
    if argv == ["--self-test"]:
        self_test()
        return 0
    if argv:
        print("用法：python3 scripts/resolve.py [--self-test]", file=sys.stderr)
        return 2
    return run()


if __name__ == "__main__":
    sys.exit(main())
