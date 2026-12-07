#!/usr/bin/env python3
"""v2.1.12 推送：base_tree 增量重放（只推本会话的变更文件）。用法：GHT=… python3 release_v2112_api.py <stage>

stages: chain（重放提交+tag）/ cdn（孤儿分支 APK）/ release（发布+资产）
与 v2.1.11 同链路（github.com git 协议封锁期 · api.github.com Git Data API）。"""
import base64
import json
import os
import subprocess
import sys
import urllib.request

TOKEN = os.environ["GHT"]
REPO = "xiaobaiba999/Skip-Ad"
API = f"https://api.github.com/repos/{REPO}"
UPLOADS = f"https://uploads.github.com/repos/{REPO}"
REPO_DIR = "/home/z/skip-ad-repo"
APK = f"{REPO_DIR}/android-app/dist/adshield-v2.1.12.apk"
# 本地基线：远端 main 当前内容等价树（af1d2fa = v2.1.11 推送后的本地镜像）
BASE = "af1d2fa"


def gh(method, url, body=None, raw=None, ctype="application/json", allow_404=False):
    req = urllib.request.Request(url, method=method)
    req.add_header("Authorization", f"token {TOKEN}")
    req.add_header("Accept", "application/vnd.github+json")
    req.add_header("User-Agent", "skip-ad-push-v2112")
    if raw is not None:
        req.add_header("Content-Type", ctype)
        data = raw
    elif body is not None:
        data = json.dumps(body).encode()
    else:
        data = None
    try:
        with urllib.request.urlopen(req, data=data, timeout=300) as r:
            payload = r.read()
            ct = r.headers.get("Content-Type") or ""
            return r.status, (json.loads(payload) if payload and ct.startswith("application/json") else payload)
    except urllib.error.HTTPError as e:
        try:
            parsed = json.loads(e.read() or b"{}")
        except Exception:
            parsed = {}
        if allow_404 and e.code == 404:
            return 404, parsed
        print(f"HTTP {e.code}: {json.dumps(parsed)[:400]}", file=sys.stderr)
        sys.exit(1)


def git(*args):
    return subprocess.run(
        ["git", "-C", REPO_DIR, "-c", "core.quotepath=false"] + list(args),
        capture_output=True, text=True, check=True,
    ).stdout.strip()


def is_binary(path):
    with open(path, "rb") as f:
        return b"\x00" in f.read(8192)


def tree_entries_for(base, commit):
    """base→commit 的变更 → trees API 条目（文本内联 content，二进制先建 blob）。"""
    entries = []
    out = git("diff", "--name-status", base, commit)
    for line in out.splitlines():
        status, path = line.split("\t", 1)
        full = os.path.join(REPO_DIR, path)
        if status == "D":
            entries.append({"path": path, "mode": "100644", "type": "blob", "sha": None})
            continue
        if is_binary(full):
            code, blob = gh("POST", f"{API}/git/blobs", {
                "content": base64.b64encode(open(full, "rb").read()).decode(),
                "encoding": "base64",
            })
            entries.append({"path": path, "mode": "100644", "type": "blob", "sha": blob["sha"]})
        else:
            entries.append({
                "path": path, "mode": "100644", "type": "blob",
                "content": open(full, encoding="utf-8").read(),
            })
    return entries


def push_chain():
    head = git("rev-parse", "HEAD")
    code, ref = gh("GET", f"{API}/git/ref/heads/main")
    remote_head = ref["object"]["sha"]
    code, rc = gh("GET", f"{API}/git/commits/{remote_head}")
    base_tree = rc["tree"]["sha"]
    print(f"remote main = {remote_head[:12]}（base_tree {base_tree[:10]}）")
    entries = tree_entries_for(BASE, head)
    changed = git("diff", "--name-status", BASE, head)
    print(f"本地 {BASE[:7]} → {head[:7]}：{len(entries)} 文件")
    code, tree = gh("POST", f"{API}/git/trees", {"base_tree": base_tree, "tree": entries})
    fmt = "%an%x00%ae%x00%aI%x00%cn%x00%ce%x00%cI"
    an, ae, ad, cn, ce, cd = git("log", "-1", f"--format={fmt}", head).split("\x00")
    message = subprocess.run(
        ["git", "-C", REPO_DIR, "log", "-1", "--format=%B", head],
        capture_output=True, text=True, check=True,
    ).stdout
    code, commit = gh("POST", f"{API}/git/commits", {
        "message": message, "tree": tree["sha"], "parents": [remote_head],
        "author": {"name": an, "email": ae, "date": ad},
        "committer": {"name": cn, "email": ce, "date": cd},
    })
    gh("PATCH", f"{API}/git/refs/heads/main", {"sha": commit["sha"], "force": False})
    print(f"main → {commit['sha'][:12]}（单提交重放：{len(entries)} 文件）")
    return commit["sha"]


def push_tag(name, sha):
    code, ref = gh("GET", f"{API}/git/ref/tags/{name}", allow_404=True)
    if code == 200:
        if ref["object"]["sha"] == sha:
            print(f"tag {name} 已在 {sha[:12]}（幂等）")
            return
        gh("PATCH", f"{API}/git/refs/tags/{name}", {"sha": sha, "force": True})
    else:
        gh("POST", f"{API}/git/refs", {"ref": f"refs/tags/{name}", "sha": sha})
    print(f"tag {name} → {sha[:12]}")


def push_cdn():
    raw = open(APK, "rb").read()
    name = os.path.basename(APK)
    code, blob = gh("POST", f"{API}/git/blobs",
                    {"content": base64.b64encode(raw).decode(), "encoding": "base64"})
    code, tree = gh("POST", f"{API}/git/trees", {"tree": [
        {"path": name, "mode": "100644", "type": "blob", "sha": blob["sha"]}
    ]})
    code, commit = gh("POST", f"{API}/git/commits", {
        "message": f"cdn: {name}（jsDelivr @cdn 孤儿分支通道）",
        "tree": tree["sha"], "parents": [],
        "author": {"name": "release-bot", "email": "release@local"},
    })
    code, _ = gh("PATCH", f"{API}/git/refs/heads/cdn", {"sha": commit["sha"], "force": True})
    print(f"cdn → {commit['sha'][:12]}（{len(raw)} 字节）")


RELEASE_BODY = """versionCode: 90700

# 开屏卫士 v2.1.12 · 订阅规则分类开关

今日反馈全量扫描（#2157-#2168 + 设备日志 56 台）定位统一根因：社区订阅作者默认只启用「开屏广告」分类——朋友圈广告、应用内弹窗、自动功能等分类规则其实都在库里，只是没有开关入口。本版把 GKD 原生的分类/规则组开关体系接进来。

## 更新内容

- 新增「订阅规则分类」开关（规则页顶部）：朋友圈广告（分段广告）、应用内弹窗（全屏/局部广告）、更新提示、功能类等分类一键开启/关闭/恢复作者默认
- 新增按应用精确开关：搜索应用名即可只开某一组规则，或整类开启后停用某个易误触的组（组级最高优先级）
- 开关保存即生效（引擎实时响应，无需重启）
- 既有开关状态全部保留——是否开启由你决定，我们不批量代开

## 版本信息

versionCode: 90700

覆盖安装即升级（versionCode 持续递增）；签名证书与历史正式版一致。详版记录见仓库 docs/release-evidence-v2112.md 与 CLAUDE.md §三十六。
"""


def release(main_sha):
    code, existing = gh("GET", f"{API}/releases/tags/v2.1.12", allow_404=True)
    if code == 200:
        rel_id = existing["id"]
        if existing.get("draft"):
            gh("PATCH", f"{API}/releases/{rel_id}", {"draft": False, "prerelease": False})
            print("release: draft v2.1.12 转正式")
        else:
            print("release: v2.1.12 已正式（幂等）")
    else:
        code, rel = gh("POST", f"{API}/releases", {
            "tag_name": "v2.1.12",
            "target_commitish": main_sha,
            "name": "开屏卫士 v2.1.12 · 订阅规则分类开关",
            "body": RELEASE_BODY,
            "draft": False, "prerelease": False,
        })
        rel_id = rel["id"]
        print(f"release: v2.1.12 已发布（id {rel_id}）")
    code, assets = gh("GET", f"{API}/releases/{rel_id}/assets")
    name = os.path.basename(APK)
    if any(a["name"] == name for a in assets):
        print(f"release: 资产 {name} 已在（幂等）")
        return
    raw = open(APK, "rb").read()
    code, asset = gh("POST", f"{UPLOADS}/releases/{rel_id}/assets?name={name}",
                     raw=raw, ctype="application/vnd.android.package-archive")
    print(f"release: 资产 {name} 上传完成（{len(raw)} 字节，state={asset.get('state')}）")


if __name__ == "__main__":
    stage = sys.argv[1]
    if stage == "chain":
        sha = push_chain()
        push_tag("v2.1.12-build", sha)
    elif stage == "cdn":
        push_cdn()
    elif stage == "release":
        code, ref = gh("GET", f"{API}/git/ref/heads/main")
        release(ref["object"]["sha"])
