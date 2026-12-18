#!/usr/bin/env python3
"""
把 build-out/worker.js 部署到 Cloudflare（Worker 名 mc-jianghu，自定义域名 mc.zefx.site）
需要环境变量：CF_ACCOUNT_ID，CF_API_TOKEN（Workers 编辑权限）
"""
import json
import os
import urllib.request
import uuid

ACCOUNT = os.environ.get("CF_ACCOUNT_ID", "e6994b8d2f05cc2635043ef8e7fc8e9a")
TOKEN = os.environ.get("CF_API_TOKEN", "")
NAME = os.environ.get("CF_WORKER_NAME", "mc-jianghu")
ROOT = os.path.dirname(os.path.dirname(os.path.abspath(__file__)))

meta = {
    "main_module": "worker.js",
    "compatibility_date": "2026-12-01",
    "bindings": [{"type": "durable_object_namespace", "name": "HUB", "class_name": "Hub"}],
}
# 第一次部署（Worker 不存在时）需要建 Durable Object：CF_NEW=1
if os.environ.get("CF_NEW") == "1":
    meta["migrations"] = {"new_tag": "v1", "new_sqlite_classes": ["Hub"]}


def main():
    code = open(os.path.join(ROOT, "build-out", "worker.js"), "rb").read()
    b = uuid.uuid4().hex
    parts = [
        (f'--{b}\r\nContent-Disposition: form-data; name="metadata"; filename="metadata.json"\r\n'
         "Content-Type: application/json\r\n\r\n").encode() + json.dumps(meta).encode(),
        (f'--{b}\r\nContent-Disposition: form-data; name="worker.js"; filename="worker.js"\r\n'
         "Content-Type: application/javascript+module\r\n\r\n").encode() + code,
    ]
    body = b"\r\n".join(parts) + f"\r\n--{b}--\r\n".encode()
    headers = {"Content-Type": f"multipart/form-data; boundary={b}"}
    if TOKEN:
        headers["Authorization"] = f"Bearer {TOKEN}"
    req = urllib.request.Request(
        f"https://api.cloudflare.com/client/v4/accounts/{ACCOUNT}/workers/scripts/{NAME}",
        data=body, method="PUT", headers=headers)
    try:
        res = json.loads(urllib.request.urlopen(req, timeout=120).read())
    except urllib.error.HTTPError as e:
        res = json.loads(e.read())
    print("部署成功" if res.get("success") else f"部署失败：{res.get('errors')}")
    if not res.get("success"):
        raise SystemExit(1)


if __name__ == "__main__":
    main()
