#!/usr/bin/env python3
# -*- coding: utf-8 -*-
"""push-extras-dbapi.py — extras 分支经 Git Data API 推 GitHub（git 协议封锁期通道）。

流程：fonts-dist/（fonts/* + extras/replies/*）→ 逐文件 POST blob（base64）→
POST tree（无 base——孤儿分支，树路径 fonts/* 与 replies/*，与 Gitee extras
分支同构）→ POST commit（无 parent）→ force PATCH refs/heads/extras →
匿名 raw 探活核验。

与 push-extras-branch.sh（本地 git 直推 Gitee 主通道）配套：本脚本只负责
GitHub 侧（raw.githubusercontent.com 兜底源）。

用法：python3 scripts/push-extras-dbapi.py [--skip-fonts]（仓库根运行）
"""
import base64
import json
import os
import sys
import time
import urllib.error
import urllib.request

REPO_API = "https://api.github.com/repos/xiaobaiba999/Skip-Ad"
RAW_BASE = "https://raw.githubusercontent.com/xiaobaiba999/Skip-Ad/extras"


def read_token():
    try:
        return open("/home/z/.config/skip-ad/gh-token").read().strip()
    except Exception:
        return None


TOKEN = read_token()
if not TOKEN:
    print("NO TOKEN")
    sys.exit(1)
HDRS = {
    "Authorization": f"token {TOKEN}",
    "Accept": "application/vnd.github+json",
    "User-Agent": "skip-ad-dbapi-push",
}


def api(path, method="GET", body=None, retries=3, timeout=300):
    for i in range(retries):
        try:
            req = urllib.request.Request(
                f"{REPO_API}{path}",
                data=json.dumps(body).encode() if body is not None else None,
                headers=HDRS,
                method=method,
            )
            with urllib.request.urlopen(req, timeout=timeout) as r:
                return r.status, json.loads(r.read() or b"{}")
        except urllib.error.HTTPError as e:
            return e.code, json.loads(e.read() or b"{}")
        except Exception as e:
            if i == retries - 1:
                raise
            print(f"  网络重试 {i+1}: {e}")
            time.sleep(3)


def collect_files(skip_fonts):
    """fonts-dist → [(分支路径, 本地全路径)]。分支树：fonts/* + replies/*（根级）。"""
    out = []
    replies_dir = os.path.join("fonts-dist", "extras", "replies")
    for n in sorted(os.listdir(replies_dir)):
        if n.endswith(".json"):
            out.append((f"replies/{n}", os.path.join(replies_dir, n)))
    if not skip_fonts:
        fonts_dir = os.path.join("fonts-dist", "fonts")
        for dirpath, _, names in sorted(os.walk(fonts_dir)):
            for n in sorted(names):
                full = os.path.join(dirpath, n)
                rel = os.path.relpath(full, fonts_dir)
                out.append((f"fonts/{rel}", full))
    return out


def main():
    skip_fonts = "--skip-fonts" in sys.argv
    files = collect_files(skip_fonts)
    if not files:
        print("✗ 无文件——先跑 scripts/gen-replies-json.mjs")
        sys.exit(3)
    total = sum(os.path.getsize(f) for _, f in files)
    print(f"▶ {len(files)} 文件 / {total/1048576:.1f} MB → 逐文件 blob…")

    tree_items = []
    done_bytes = 0
    for path, full in files:
        with open(full, "rb") as fh:
            data = fh.read()
        done_bytes += len(data)
        status, resp = api(
            "/git/blobs", "POST",
            {"content": base64.b64encode(data).decode(), "encoding": "base64"},
        )
        if status not in (200, 201):
            print(f"✗ blob 失败 {path}: {status} {json.dumps(resp)[:200]}")
            sys.exit(1)
        tree_items.append({"path": path, "mode": "100644", "type": "blob", "sha": resp["sha"]})
        print(f"  ✓ {path}（{len(data)} B · {done_bytes*100//total}%）", flush=True)

    print("▶ tree…")
    status, tree = api("/git/trees", "POST", {"tree": tree_items})
    if status not in (200, 201):
        print(f"✗ tree 失败: {status} {json.dumps(tree)[:200]}")
        sys.exit(1)
    print(f"  tree {tree['sha']}")

    status, commit = api(
        "/git/commits", "POST",
        {"message": "extras: fonts + replies 数据面（dbapi 通道）", "tree": tree["sha"], "parents": []},
    )
    if status not in (200, 201):
        print(f"✗ commit 失败: {status} {json.dumps(commit)[:200]}")
        sys.exit(1)
    print(f"  commit {commit['sha']}（orphan）")

    status, ref = api("/git/refs/heads/extras", "PATCH", {"sha": commit["sha"], "force": True})
    if status not in (200, 201):
        status, ref = api("/git/refs", "POST", {"ref": "refs/heads/extras", "sha": commit["sha"]})
        if status not in (200, 201):
            print(f"✗ ref 失败: {status} {json.dumps(ref)[:200]}")
            sys.exit(1)
    print(f"✓ extras → GitHub（{commit['sha']}）")

    # ── 匿名 raw 探活（CDN 同步延迟容忍：重试 3 次）──
    probe = next((p for p, _ in files if p.startswith("replies/")), None)
    if probe:
        url = f"{RAW_BASE}/{probe}"
        for i in range(3):
            try:
                with urllib.request.urlopen(url, timeout=20) as r:
                    print(f"OK: raw 探活 {probe}（HTTP {r.status}）")
                    break
            except urllib.error.HTTPError as e:
                if e.code == 404:
                    print(f"  raw 同步延迟（404），{5*(i+1)}s 后重试…")
                    time.sleep(5 * (i + 1))
                    continue
                raise
        else:
            print("⚠ raw 探活未通过（CDN 延迟）——稍后手动复核")


if __name__ == "__main__":
    main()
