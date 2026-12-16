#!/usr/bin/env python3
"""v2.1.43 Gitee Release 创建（幂等）：tag 对应 Release + APK 附件直链。

背景：Gitee raw @cdn 在 cdn 分支 force-push 后 CDN 缓存指向旧 commit →
新 APK 404（v2.1.43 实测 404、v2.1.42 当时同理）——Release 附件直链
（releases/download/<tag>/<file>）无此问题：无缓存、支持大文件、实测
1.7MB/s 全速。本脚本创建 Release 并上传 APK 附件，产出稳定直链。
"""
import json
import os
import sys
import urllib.request
import uuid

TOKEN = os.environ.get("GITEE_TOKEN") or open(os.path.expanduser("~/.gitee-token")).read().strip()
REPO = "zhao-zhao-lu123/skid-ad"
API = f"https://gitee.com/api/v5/repos/{REPO}"
TAG = "v2.1.43"
APK = "/home/z/skip-ad-repo/dist/adshield-v2.1.43.apk"
NAME = "v2.1.43 · 快照常开·点击失败根治版"
BODY = open("/home/z/skip-ad-repo/rel-v2143-body.md", encoding="utf-8").read()


def api(method, url, payload=None):
    data = json.dumps(payload).encode() if payload is not None else None
    req = urllib.request.Request(url, method=method, data=data)
    req.add_header("Content-Type", "application/json")
    if data:
        req.add_header("Content-Length", str(len(data)))
    try:
        with urllib.request.urlopen(req, timeout=60) as r:
            body = r.read()
            return r.status, (json.loads(body) if body else {})
    except urllib.error.HTTPError as e:
        try:
            return e.code, json.loads(e.read() or b"{}")
        except Exception:
            return e.code, {}


# 1) 幂等闸：tag 已有 Release？（Gitee 无该 tag Release 时返回 200 + null）
code, rels = api("GET", f"{API}/releases/tags/{TAG}?access_token={TOKEN}")
if code == 200 and rels:
    rel_id = rels["id"]
    have_apk = any(a.get("name") == "adshield-v2.1.43.apk" for a in rels.get("assets", []))
    print(f"已存在 Release #{rel_id}（附件齐备={have_apk}）")
    if have_apk:
        print("NOOP")
        sys.exit(0)
else:
    # 2) 创建 Release
    code, rel = api("POST", f"{API}/releases?access_token={TOKEN}", {
        "tag_name": TAG,
        "name": NAME,
        "body": BODY,
        "target_commitish": "main",
        "prerelease": False,
    })
    if code not in (200, 201):
        print("RELEASE FAIL", code, rel)
        sys.exit(1)
    rel_id = rel["id"]
    print(f"RELEASE OK #{rel_id} {rel.get('html_url','')}")

# 3) 上传 APK 附件（multipart/form-data）
boundary = uuid.uuid4().hex
with open(APK, "rb") as f:
    apk_bytes = f.read()
parts = []
parts.append(f'--{boundary}\r\nContent-Disposition: form-data; name="access_token"\r\n\r\n{TOKEN}\r\n'.encode())
parts.append(
    f'--{boundary}\r\nContent-Disposition: form-data; name="file"; filename="adshield-v2.1.43.apk"\r\n'
    f'Content-Type: application/vnd.android.package-archive\r\n\r\n'.encode()
)
parts.append(apk_bytes)
parts.append(f'\r\n--{boundary}--\r\n'.encode())
body = b"".join(parts)

req = urllib.request.Request(f"{API}/releases/{rel_id}/attach_files", method="POST", data=body)
req.add_header("Content-Type", f"multipart/form-data; boundary={boundary}")
req.add_header("Content-Length", str(len(body)))
with urllib.request.urlopen(req, timeout=300) as r:
    resp = json.loads(r.read())
    print(f"ASSET OK {r.status}", json.dumps([a.get("browser_download_url") for a in resp], ensure_ascii=False))
