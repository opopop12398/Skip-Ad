#!/usr/bin/env python3
"""v2.1.11 推送终版：base_tree 增量重放（只推本会话的变更文件，绝不触碰
export-ignore 遗产——.env/download 开屏卫士APK 等远端合法文件）。"""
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
APK = f"{REPO_DIR}/android-app/dist/adshield-v2.1.11.apk"
SNAPSHOT = "47212361c11ca39a3671b3e1bc342e1c100606fb"


def gh(method, url, body=None, raw=None, ctype="application/json", allow_404=False):
    req = urllib.request.Request(url, method=method)
    req.add_header("Authorization", f"token {TOKEN}")
    req.add_header("Accept", "application/vnd.github+json")
    req.add_header("User-Agent", "skip-ad-push-v2111")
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


def tree_entries_for(commit):
    """snapshot→commit 的变更 → trees API 条目（文本内联 content，二进制先建 blob）。"""
    entries = []
    out = git("diff", "--name-status", SNAPSHOT, commit)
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
    commits = ["89d9d6b", "14bfddb", "cb9d63b"]
    code, ref = gh("GET", f"{API}/git/ref/heads/main")
    remote_head = ref["object"]["sha"]
    code, rc = gh("GET", f"{API}/git/commits/{remote_head}")
    base_tree = rc["tree"]["sha"]
    print(f"remote main = {remote_head[:12]}（base_tree {base_tree[:10]}）")
    parent = remote_head
    replayed = {}
    for c in commits:
        entries = tree_entries_for(c)
        code, tree = gh("POST", f"{API}/git/trees", {"base_tree": base_tree, "tree": entries})
        base_tree = tree["sha"]  # 链式：下一提交以上一提交的树为基
        full = git("rev-parse", c)
        fmt = "%an%x00%ae%x00%aI%x00%cn%x00%ce%x00%cI"
        an, ae, ad, cn, ce, cd = git("log", "-1", f"--format={fmt}", full).split("\x00")
        message = subprocess.run(
            ["git", "-C", REPO_DIR, "log", "-1", "--format=%B", full],
            capture_output=True, text=True, check=True,
        ).stdout
        code, commit = gh("POST", f"{API}/git/commits", {
            "message": message, "tree": base_tree, "parents": [parent],
            "author": {"name": an, "email": ae, "date": ad},
            "committer": {"name": cn, "email": ce, "date": cd},
        })
        parent = commit["sha"]
        replayed[c] = parent
        print(f"replayed {c[:7]} → {parent[:12]}（{len(entries)} 文件）")
    gh("PATCH", f"{API}/git/refs/heads/main", {"sha": parent, "force": False})
    print(f"main → {parent[:12]}")
    return replayed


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
        "message": f"cdn: {name}（jsDelivr @cdn 孤儿分支通道——见 scripts/update_manifest.py v2.1.8 修订）",
        "tree": tree["sha"], "parents": [],
        "author": {"name": "release-bot", "email": "release@local"},
    })
    code, _ = gh("PATCH", f"{API}/git/refs/heads/cdn", {"sha": commit["sha"], "force": True})
    print(f"cdn → {commit['sha'][:12]}（{len(raw)} 字节）")


RELEASE_BODY = """versionCode: 90600

# 开屏卫士 v2.1.11 · 自定义规则试金石 + 今日油价/正气官方规则

今日反馈四连修（#2153-#2156）——自定义规则「保存后不生效」三件套修复 + 两款应用规则缺口官方补位。

## 更新内容

- 自定义规则新增「试一试」：对着最近快照直接测——命中/没命中/被前置锁住一眼看穿（去广告页按音量下键拍一张，回来点试一试）
- 「完全一致」匹配不再被看不见的空格杀死（含全角空格）——手敲按钮文字照常生效
- 手动填写的规则改全树遍历匹配，杜绝个别手机系统的快路径漏配
- 新增「今日油价」专属规则：左下角图标关闭钮形态在内，六层匹配
- 新增「正气」专属开屏规则（此前无任何订阅覆盖）
- 滑动类功能规则的确认话术修正：不再误报「广告疑似仍在」（滑完仍在直播间属正常）

## 版本信息

versionCode: 90600

覆盖安装即升级（versionCode 持续递增）；签名证书与历史正式版一致。详版记录见仓库 docs/release-evidence-v2111.md 与 docs/recurring-problems.md（永久问题档案 P8）。
"""


def release(main_sha):
    code, existing = gh("GET", f"{API}/releases/tags/v2.1.11", allow_404=True)
    if code == 200:
        rel_id = existing["id"]
        if existing.get("draft"):
            gh("PATCH", f"{API}/releases/{rel_id}", {"draft": False, "prerelease": False})
            print("release: draft v2.1.11 转正式")
        else:
            print("release: v2.1.11 已正式（幂等）")
    else:
        code, rel = gh("POST", f"{API}/releases", {
            "tag_name": "v2.1.11",
            "target_commitish": main_sha,
            "name": "开屏卫士 v2.1.11 · 自定义规则试金石 + 今日油价/正气官方规则",
            "body": RELEASE_BODY,
            "draft": False, "prerelease": False,
        })
        rel_id = rel["id"]
        print(f"release: v2.1.11 已发布（id {rel_id}）")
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
        replayed = push_chain()
        push_tag("v2.1.11-build", replayed["14bfddb"])
    elif stage == "cdn":
        push_cdn()
    elif stage == "release":
        code, ref = gh("GET", f"{API}/git/ref/heads/main")
        release(ref["object"]["sha"])
