#!/usr/bin/env python3
# -*- coding: utf-8 -*-
"""git database API 通用推送（github.com:443 不可达、api.github.com 可达时的推送通道）。

流程：本地待推提交 → 逐文件 POST blob → POST tree（base=远程 head 树）→
POST commit（parent=远程 head）→ PATCH refs/heads/main → 树 SHA 逐字节核验。

硬闸：
  - 远程 main 必须恰好等于本地待推提交的父级（不覆盖他人提交）；
  - 每步非 2xx 立即中止（绝不半提交）；
  - 完成后远程 commit 的树 SHA 必须等于本地树 SHA（内容逐字节一致）；
  - 不打印令牌。

用法：python3 scripts/push-dbapi.py <local-commit-sha>   （仓库根运行）
"""
import json
import subprocess
import sys
import time
import urllib.request

REPO_API = "https://api.github.com/repos/xiaobaiba999/Skip-Ad"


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


def api(path, method="GET", body=None, retries=3):
    for i in range(retries):
        try:
            req = urllib.request.Request(
                f"{REPO_API}{path}",
                data=json.dumps(body).encode() if body is not None else None,
                headers=HDRS,
                method=method,
            )
            with urllib.request.urlopen(req, timeout=60) as r:
                return r.status, json.loads(r.read() or b"{}")
        except urllib.error.HTTPError as e:
            return e.code, json.loads(e.read() or b"{}")
        except Exception as e:
            if i == retries - 1:
                raise
            print(f"  网络重试 {i+1}: {e}")
            time.sleep(3)
    raise RuntimeError("unreachable")


def git(*args):
    return subprocess.run(["git", *args], capture_output=True, text=True, check=True).stdout.strip()


def main():
    local_sha = sys.argv[1]
    parent = git("rev-parse", f"{local_sha}^")
    local_tree = git("rev-parse", f"{local_sha}^{{tree}}")

    # 0) 远程 head 校验：①恰等于本地父级（常规）；②或与本地父级同树
    #    （内容等价分叉——如本脚本历史推送的提交 sha 因时间戳精度与本地
    #    不同：树相同即可安全作基，用远程 head 作 parent/base 续推）
    st, ref = api("/git/ref/heads/main")
    assert st == 200, f"ref 读取失败 {st}"
    remote_head = ref["object"]["sha"]
    st, base_commit = api(f"/git/commits/{remote_head}")
    base_tree = base_commit["tree"]["sha"]
    parent_tree = git("rev-parse", f"{parent}^{{tree}}")
    if remote_head != parent:
        if base_tree == parent_tree:
            print(f"ℹ 远程 {remote_head[:8]} 与本地父级 {parent[:8]} 同树（内容等价分叉）——以远程为基续推")
            parent = remote_head
        else:
            print(f"✗ 远程 main {remote_head[:8]} ≠ 本地父级 {parent[:8]} 且树不同——真实分叉，中止")
            sys.exit(2)

    # 1) 变更文件清单（含新增/修改；本脚本不处理删除——如需删文件先扩展）
    files = []
    for line in git("diff-tree", "-r", "--no-commit-id", "--name-status", "-M", local_sha).splitlines():
        parts = line.split("\t")
        status, path = parts[0], parts[-1]
        if status.startswith("R") or status.startswith("C"):
            files.append(("D", parts[1]))  # 旧路径删除
            files.append(("A", parts[2]))  # 新路径添加
        elif status == "D":
            files.append(("D", path))
        else:
            files.append(("A", path))

    # 2) 逐文件 blob（一律 base64 字节传输——text 模式的 CRLF→LF 翻译
    #    曾致 61 文件字节变形，git blob sha 对原始字节敏感）
    #    v2.1.20 #2305 轮修复：mode 从本地 ls-tree 实读（原硬编码 100644
    #    把 100755 可执行位抹掉——run-jt-batches-v2120.sh 实锤树 SHA 不一致，
    #    且差异会沿 base_tree 链永久传播）
    import base64 as _b64
    def _mode(path):
        out = subprocess.run(["git", "ls-tree", local_sha, "--", path],
                             capture_output=True, text=True).stdout.strip()
        # ls-tree 对非 ASCII 路径带引号转义——用 -z 模式按 NUL 分割取真实路径
        outz = subprocess.run(["git", "ls-tree", "-z", local_sha, "--", path],
                              capture_output=True).stdout
        for rec in outz.split(b"\0"):
            if not rec:
                continue
            meta, _, p = rec.partition(b"\t")
            if p.decode("utf-8", "surrogateescape") == path:
                return meta.split()[0].decode()
        return out.split()[0] if out else "100644"
    entries = []
    n_add = 0
    for status, path in files:
        if status == "D":
            # tree API 的删除：以 sha=null 表达
            entries.append({"path": path, "mode": "100644", "type": "blob", "sha": None})
            continue
        raw = subprocess.run(["git", "show", f"{local_sha}:{path}"], capture_output=True).stdout
        body = {"content": _b64.b64encode(raw).decode(), "encoding": "base64"}
        st, b = api("/git/blobs", "POST", body)
        assert st == 201, f"blob 失败 {path} → {st} {b}"
        # 传输完整性自检：blob sha 必须等于本地 blob sha
        local_blob = subprocess.run(["git", "rev-parse", f"{local_sha}:{path}"],
                                    capture_output=True, text=True).stdout.strip()
        assert b["sha"] == local_blob, f"blob sha 不一致 {path}：远程 {b['sha'][:12]} ≠ 本地 {local_blob[:12]}（内容传输变形）"
        entries.append({"path": path, "mode": _mode(path), "type": "blob", "sha": b["sha"]})
        n_add += 1
        if n_add % 40 == 0:
            print(f"  已上传 {n_add} blob…")

    # 3) tree（base_tree 保证未列路径原样保留）
    st, tree = api("/git/trees", "POST", {"base_tree": base_tree, "tree": entries})
    assert st == 201, f"tree 失败 {st} {tree}"

    # 4) commit（message 用本地原文）
    msg = git("log", "-1", "--format=%B", local_sha)
    author_name = git("log", "-1", "--format=%an", local_sha)
    author_email = git("log", "-1", "--format=%ae", local_sha)
    st, commit = api("/git/commits", "POST", {
        "message": msg,
        "tree": tree["sha"],
        "parents": [remote_head],
        "author": {"name": author_name, "email": author_email},
    })
    assert st == 201, f"commit 失败 {st} {commit}"

    # 5) 前移 main（非强推——远程再移动即失败）
    st, updated = api("/git/refs/heads/main", "PATCH", {"sha": commit["sha"], "force": False})
    if st != 200:
        print(f"✗ ref 前移失败 {st} {updated}——远端已变化或权限不足")
        sys.exit(3)

    # 6) 核验：远程树 == 本地树
    st, verify = api(f"/git/commits/{commit['sha']}")
    ok = verify["tree"]["sha"] == local_tree
    print(f"远程 main → {commit['sha'][:12]} · 树比对 {'✓ 逐字节一致' if ok else '✗ 不一致！'}")
    print(f"本地树 {local_tree[:12]} · 远程树 {verify['tree']['sha'][:12]}")
    sys.exit(0 if ok else 4)


if __name__ == "__main__":
    main()
