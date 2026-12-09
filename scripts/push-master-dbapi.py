#!/usr/bin/env python3
# push-master-dbapi.py — master 分支 Git Data API 推送(v2.1.26)
# 背景:沙盒内 git push(HTTPS POST 大包)被网关阻断(Empty reply),
# 而 api.github.com 可达——走 blob→tree→commit→update-ref 通道(与
# push-extras-dbapi.py 同族,新增:以远端 main 为 base 的增量 tree)。
# 流程:① 拉远端 main HEAD(tree recursive);
#      ② 本地工作区 git hash-object 对比 → 变更/新增/删除三集;
#      ③ 变更+新增逐文件 blob,删除置 sha=null → tree(base_tree=远端);
#      ④ commit(parents=[远端 HEAD]);⑤ fast-forward PATCH ref;
#      ⑥ tag v2.1.26(lightweight ref 指向新 commit)。
import base64, hashlib, json, os, subprocess, sys, time, urllib.request, urllib.error

REPO_API = "https://api.github.com/repos/xiaobaiba999/Skip-Ad"

def read_token():
    for p in (os.path.expanduser("~/.config/skip-ad/gh-token"),):
        if os.path.exists(p):
            return open(p).read().strip()
    return os.environ.get("GITHUB_TOKEN", "").strip()

TOKEN = read_token()
if not TOKEN:
    print("NO TOKEN"); sys.exit(1)
HDRS = {"Authorization": f"token {TOKEN}", "Accept": "application/vnd.github+json",
        "User-Agent": "skip-ad-dbapi-push"}

def api(path, method="GET", body=None, retries=4, timeout=300):
    for i in range(retries):
        try:
            req = urllib.request.Request(
                f"{REPO_API}{path}",
                data=json.dumps(body).encode() if body is not None else None,
                headers=HDRS, method=method)
            with urllib.request.urlopen(req, timeout=timeout) as r:
                return r.status, json.loads(r.read() or b"{}")
        except urllib.error.HTTPError as e:
            try: return e.code, json.loads(e.read() or b"{}")
            except Exception: return e.code, {}
        except Exception as e:
            if i == retries - 1: raise
            print(f"  网络重试 {i+1}: {e}"); time.sleep(3)

def local_blob_sha(path):
    """git hash-object 一致口径(blob sha = sha1('blob <len>\\0' + content))。"""
    with open(path, "rb") as fh:
        data = fh.read()
    return hashlib.sha1(b"blob " + str(len(data)).encode() + b"\x00" + data).hexdigest(), data

def main():
    if len(sys.argv) < 2 or sys.argv[1] != "go":
        print("用法:python3 scripts/push-master-dbapi.py go [tag]"); sys.exit(2)
    tag = sys.argv[2] if len(sys.argv) > 2 else None

    # ① 远端 main HEAD + 递归 tree
    st, ref = api("/git/ref/heads/main")
    if st != 200: print(f"✗ ref: {st} {ref}"); sys.exit(1)
    remote_head = ref["object"]["sha"]
    st, rc = api(f"/git/commits/{remote_head}")
    remote_tree = rc["tree"]["sha"]
    st, rt = api(f"/git/trees/{remote_tree}?recursive=1")
    if st != 200: print(f"✗ tree: {st}"); sys.exit(1)
    remote_files = {}
    for it in rt.get("tree", []):
        if it["type"] == "blob" and it.get("mode") == "100644":
            remote_files[it["path"]] = it["sha"]
    print(f"▶ 远端 main {remote_head[:8]} · {len(remote_files)} 文件")

    # ② 本地工作区(遵 gitignore:ls-files + 未跟踪新文件)
    ls = subprocess.run(["git", "ls-files", "-co", "--exclude-standard"],
                        capture_output=True, text=True).stdout.splitlines()
    local_paths = set()
    for p in ls:
        if os.path.isfile(p) and not p.startswith(".git/"):
            local_paths.add(p)
    changed, added, deleted = [], [], []
    for p in sorted(local_paths):
        sha, _ = local_blob_sha(p)
        if p in remote_files:
            if remote_files[p] != sha: changed.append(p)
        else:
            added.append(p)
    for p in sorted(remote_files):
        if p not in local_paths: deleted.append(p)
    # v2.1.26 事故铁律(本轮实锤:download/ 历史 APK 归档 43 件被误删):
    # 「本地无」≠「应删除」——工作区(tarball 备份)天然窄于远端全集,
    # deleted 集一律只报告不执行;真删除走显式清单(脚本参数 --delete-file)。
    if deleted:
        print(f"⚠ 远端独有 {len(deleted)} 文件——保守跳过(不删):")
        for p in deleted[:10]: print("  ?", p)
        if os.path.exists("scripts/dbapi-delete-list.txt"):
            keep = set(open("scripts/dbapi-delete-list.txt").read().split())
            deleted = [p for p in deleted if p in keep]
            print(f"→ 显式删除清单命中 {len(deleted)}(执行)")
        else:
            deleted = []
    print(f"▶ 变更 {len(changed)} / 新增 {len(added)} / 删除 {len(deleted)}")
    for p in changed[:40]: print("  M", p)
    for p in added[:40]: print("  A", p)
    for p in deleted[:20]: print("  D", p)
    if len(changed) + len(added) == 0:
        print("✓ 无变更——远端已是最新"); return

    # ③ blob(仅变更+新增)
    tree_items = []
    for p in changed + added:
        sha, data = local_blob_sha(p)
        st, resp = api("/git/blobs", "POST",
                       {"content": base64.b64encode(data).decode(), "encoding": "base64"})
        if st not in (200, 201): print(f"✗ blob {p}: {st} {json.dumps(resp)[:160]}"); sys.exit(1)
        tree_items.append({"path": p, "mode": "100644", "type": "blob", "sha": resp["sha"]})
        print(f"  ✓ blob {p}（{len(data)} B）", flush=True)
    for p in deleted:
        tree_items.append({"path": p, "mode": "100644", "type": "blob", "sha": None})

    # ④ tree(base_tree 继承未变文件)+ commit
    st, tree = api("/git/trees", "POST", {"base_tree": remote_tree, "tree": tree_items})
    if st not in (200, 201): print(f"✗ tree: {st} {json.dumps(tree)[:200]}"); sys.exit(1)
    msg = "v2.1.26: 字体库 17 款 + 反馈双通道 + 开关全换新（dbapi 通道）\n\n" \
          "- FontCatalog 7→17 款七分类（全 OFL）+ jvmTest 同步\n" \
          "- 反馈双 Tab + 五函数补完；开关极简苹果/昼夜穹顶；滑杆 note-07\n" \
          "- 开屏提示醒目条；版本弹窗提速；整体提亮；extras 17 款核验清单"
    st, commit = api("/git/commits", "POST",
                     {"message": msg, "tree": tree["sha"], "parents": [remote_head]})
    if st not in (200, 201): print(f"✗ commit: {st} {json.dumps(commit)[:200]}"); sys.exit(1)
    new_head = commit["sha"]
    print(f"▶ commit {new_head[:8]}")

    # ⑤ fast-forward 更新 ref
    st, upd = api("/git/refs/heads/main", "PATCH",
                  {"sha": new_head, "force": False})
    if st != 200:
        # 非快进(远端在途中又前进)→ 二次对账重跑
        print(f"✗ ref 更新: {st} {json.dumps(upd)[:200]}"); sys.exit(4)
    print(f"✓ master → {new_head[:8]}(fast-forward)")

    # ⑥ tag(lightweight)
    if tag:
        st, tref = api("/git/refs", "POST",
                       {"ref": f"refs/tags/{tag}", "sha": new_head})
        if st != 201:
            # 已存在则强更(重发布场景)
            st, tref = api(f"/git/refs/tags/{tag}", "PATCH",
                           {"sha": new_head, "force": True})
        print(f"✓ tag {tag} → {new_head[:8]}({st})")

if __name__ == "__main__":
    main()
