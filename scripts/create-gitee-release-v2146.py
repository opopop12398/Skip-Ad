#!/usr/bin/env python3
"""v2.1.46 Gitee Release 创建（幂等）：tag 对应 Release + APK 附件直链。

Gitee Release 附件直链是镜像链首道（大陆直连首选、发布即可用无缓存窗）
——本脚本必须在 GitHub Release 创建后、清单上线前执行（发布流程铁律）。
实现与 v2.1.45 同模式（access_token 表单字段 + query、target_commitish=main）；
v2.1.46 路径修正：v2145 版引用旧工作区绝对路径 /home/skip-ad-repo——工作区
已迁移至 /home/z/my-project/Skip-Ad，改脚本相对定位仓库根。
"""
import json
import os
import sys
import urllib.request
import uuid

ROOT = os.path.abspath(os.path.join(os.path.dirname(__file__), ".."))
try:
    TOKEN = os.environ.get("GITEE_TOKEN") or open(os.path.expanduser("~/.gitee-token")).read().strip()
    if not TOKEN:
        raise RuntimeError("empty token")
except Exception:
    print("NO_TOKEN (BLOCKED)")
    sys.exit(2)
REPO = "zhao-zhao-lu123/skid-ad"
API = f"https://gitee.com/api/v5/repos/{REPO}"
TAG = "v2.1.46"
APK = os.path.join(ROOT, "dist", "adshield-v2.1.46.apk")
NAME = "v2.1.46 · 豆瓣误点根治·朋友圈默认开启版"
BODY = open(os.path.join(ROOT, "scripts", "release-tmp", "rel-v2146-body.md"), encoding="utf-8").read()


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
    have_apk = any(a.get("name") == "adshield-v2.1.46.apk" for a in rels.get("assets", []))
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
    f'--{boundary}\r\nContent-Disposition: form-data; name="file"; filename="adshield-v2.1.46.apk"\r\n'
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
    # v2.1.45 实测：attach_files 响应可能是 dict（含 browser_download_url）
    # 或 list（v2.1.44 形态）或纯字符串——三态兼容，仅影响打印不影响上传。
    if isinstance(resp, list):
        urls = [a.get("browser_download_url") for a in resp if isinstance(a, dict)]
    elif isinstance(resp, dict):
        urls = [resp.get("browser_download_url") or "（见 Release 页）"]
    else:
        urls = ["（响应非结构化，上传结果以 tags 查询为准）"]
    print(f"ASSET OK {r.status}", json.dumps(urls, ensure_ascii=False))
