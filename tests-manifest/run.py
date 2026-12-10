#!/usr/bin/env python3
# -*- coding: utf-8 -*-
"""update-manifest 工作流生成器本地测试（v7.9.8 更新检查架构改造）。

用真实数据 + 变体夹具在本地验证 GitHub Actions 工作流
（.github/workflows/update-manifest.yml）的核心逻辑——
scripts/update_manifest.py + scripts/apk_meta.py：

  S1 真实 v7.9.7 Release JSON + 真实 APK 资产 → 生成清单全字段断言
     （与仓库 update/latest.json 同源生成——真实数据零虚构）。
  S2 apk_meta：真实 APK 元数据解析（aapt 基准真值）。
  S3 校验链拒绝面：Draft / Pre-release / 无 APK 资产 / 包名不匹配 /
     versionName≠tag / versionCode≠tag 公式 / 正文 versionCode 不一致 /
     SHA256 不符 / 大小不符。
  S4 陈旧守卫：仓库清单更新（versionCode 更高）→ SKIP；同码同内容 →
     幂等 SKIP；同码不同内容 → versionCode 冲突 FAIL。
  S5 幂等重跑：同输入两次生成 → 输出完全一致（manifestUpdatedAt 来自
     Release published_at——确定性输出，不引入生成时刻时间戳）。
  S6 workflow YAML 结构断言（触发/权限/并发闸在场）。

运行：python3 tests-manifest/run.py   （exit 0 = 全绿）
"""
import json
import os
import subprocess
import sys
import tempfile

ROOT = os.path.dirname(os.path.dirname(os.path.abspath(__file__)))
GEN = os.path.join(ROOT, "scripts", "update_manifest.py")
META = os.path.join(ROOT, "scripts", "apk_meta.py")

PASS = 0
FAIL = 0


def A(name, cond):
    global PASS, FAIL
    if cond:
        PASS += 1
        print("  ✓ " + name)
    else:
        FAIL += 1
        print("  ✗ " + name)


def run_gen(release, apk, repo_manifest=None, out=None, expect_pkg="com.zai.adshield"):
    cmd = [sys.executable, GEN, "--release-json", release, "--apk", apk,
           "--expect-package", expect_pkg]
    if repo_manifest:
        cmd += ["--repo-manifest", repo_manifest]
    if out:
        cmd += ["--out", out]
    r = subprocess.run(cmd, capture_output=True, text=True)
    return r.returncode, r.stdout + r.stderr


def real_release():
    """真实 v2.1.28 正式 Release JSON（资产 digest 与工作流核验一致）。

    v2.1.29 轮（2026-12-10）：原 v7.9.9 夹具 Release 已被远端删除（资产
    404，探活实证）——换用当前在库真实 Release v2.1.28（dist/
    adshield-v2.1.28.apk 与 update/latest.json 同源双在库），生成器逻辑
    覆盖面不变。"""
    return {
        "tag_name": "v2.1.28",
        "name": "v2.1.28 · 字体双根治 + 昼夜穹顶源码级重制",
        "draft": False,
        "prerelease": False,
        "published_at": "2026-12-09T15:09:34Z",
        "body": "versionCode: 95000\n\n## v2.1.28 · 字体双根治 + 昼夜穹顶源码级重制",
        "assets": [{
            "name": "adshield-v2.1.28.apk",
            "size": 3744608,
            "digest": "sha256:fa533ed9ea592d3d60345c9f6eacb2b0c2557c6ec943b1c8a4b3b5c3b6a27ca6",
            "browser_download_url": "https://github.com/xiaobaiba999/Skip-Ad/releases/download/v2.1.28/adshield-v2.1.28.apk",
        }],
    }


REAL_APK = os.path.join(ROOT, "dist/adshield-v2.1.28.apk")  # 真实 Release 资产（dist 归档与 Release 同字节同源）


def write_json(obj, path):
    with open(path, "w", encoding="utf-8") as f:
        json.dump(obj, f, ensure_ascii=False)


def main():
    if not os.path.isfile(REAL_APK):
        print("✗ 缺真实 APK 夹具 %s（先下载 Release 资产）" % REAL_APK)
        return 2
    tmp = tempfile.mkdtemp(prefix="upd-manifest-test-")
    rel_path = os.path.join(tmp, "rel.json")
    out_path = os.path.join(tmp, "latest.json")
    write_json(real_release(), rel_path)

    print("═══ S1 真实 Release + 真实 APK → 清单生成 ═══")
    rc, out = run_gen(rel_path, REAL_APK, out=out_path)
    A("S1a 生成成功（exit 0）", rc == 0)
    A("S1b 输出含真实 versionName/versionCode", "versionName 2.1.28" in out and "versionCode 95000" in out)
    with open(out_path, encoding="utf-8") as f:
        m = json.load(f)
    repo_manifest = json.load(open(os.path.join(ROOT, "update/latest.json"), encoding="utf-8"))
    A("S1c schemaVersion=1", m["schemaVersion"] == 1)
    A("S1d 真实字段：tag/publishedAt/apkUrl", m["releaseTag"] == "v2.1.28"
      and m["publishedAt"] == "2026-12-09T15:09:34Z"
      and m["apkUrl"].endswith("/v2.1.28/adshield-v2.1.28.apk"))
    A("S1e 真实 SHA256（实算=API digest）",
      m["apkSha256"] == "fa533ed9ea592d3d60345c9f6eacb2b0c2557c6ec943b1c8a4b3b5c3b6a27ca6")
    A("S1f 真实大小 3744608", m["apkSize"] == 3744608)
    A("S1g packageName 真实", m["packageName"] == "com.zai.adshield")
    A("S1h mandatoryUpdate=false / minSupported=0", m["mandatoryUpdate"] is False and m["minSupportedVersionCode"] == 0)
    A("S1i 与仓库 update/latest.json 同源一致（versionCode/SHA/URL）",
      m["versionCode"] == repo_manifest["versionCode"] and m["apkSha256"] == repo_manifest["apkSha256"]
      and m["apkUrl"] == repo_manifest["apkUrl"])

    print("═══ S2 apk_meta（aapt 基准真值）═══")
    r = subprocess.run([sys.executable, META, "--json", REAL_APK], capture_output=True, text=True)
    meta = json.loads(r.stdout)
    A("S2a 包名", meta.get("package") == "com.zai.adshield")
    A("S2b versionName", meta.get("versionName") == "2.1.28")
    A("S2c versionCode", meta.get("versionCode") == 95000)

    print("═══ S3 校验链拒绝面 ═══")

    def bad_release(mutate):
        rel = real_release()
        mutate(rel)
        p = os.path.join(tmp, "rel_bad.json")
        write_json(rel, p)
        return p

    p = bad_release(lambda r: r.update(draft=True))
    rc, out = run_gen(p, REAL_APK)
    A("S3a Draft → 拒绝(2)", rc == 2 and "Draft" in out)

    p = bad_release(lambda r: r.update(prerelease=True))
    rc, out = run_gen(p, REAL_APK)
    A("S3b Pre-release → 拒绝(2)", rc == 2 and "Pre-release" in out)

    p = bad_release(lambda r: r.update(assets=[]))
    rc, out = run_gen(p, REAL_APK)
    A("S3c 无 APK 资产 → 拒绝(2)", rc == 2 and "无 .apk" in out)

    rc, out = run_gen(rel_path, REAL_APK, expect_pkg="com.other.app")
    A("S3d 包名闸（expect-package 错配 → 拒绝）", rc == 2 and "包名" in out)

    p = bad_release(lambda r: r.update(tag_name="v8.0.0"))
    rc, out = run_gen(p, REAL_APK)
    A("S3e tag≠APK versionName/公式 → 拒绝", rc == 2 and ("versionName" in out or "versionCode" in out))

    p = bad_release(lambda r: r.update(body="versionCode: 94900\n正文"))
    rc, out = run_gen(p, REAL_APK)
    A("S3f 正文 versionCode 不一致 → 拒绝（抬码路径文案）", rc == 2 and "元数据行" in out and "94900" in out)

    # v7.10.0 统一规则：非三段 tag（历史 plus 系）一律硬失败——绝不从正文
    # versionCode 元数据行回退定码（客户端侧同名回退链已删，两面同步）
    p = bad_release(lambda r: r.update(tag_name="v7.9.6plus"))
    rc, out = run_gen(p, REAL_APK)
    A("S3i 非三段 tag（plus 系）→ 硬失败拒绝（v7.10.0 统一规则）",
      rc == 2 and "非三段 tag" in out)
    p = bad_release(lambda r: r.update(tag_name="v7.9.6.1"))
    rc, out = run_gen(p, REAL_APK)
    A("S3i2 四段式 tag → 同样硬失败（三段式 vX.Y.Z 红线）", rc == 2 and "非三段 tag" in out)
    p = bad_release(lambda r: r.update(tag_name="v8"))
    rc, out = run_gen(p, REAL_APK)
    A("S3i3 单段 tag → 同样硬失败（非三段形态一律拒绝）", rc == 2 and "非三段 tag" in out)

    p = bad_release(lambda r: r["assets"][0].update(digest="sha256:" + "0" * 64))
    rc, out = run_gen(p, REAL_APK)
    A("S3g SHA256 实算≠资产 digest → 拒绝", rc == 2 and "SHA256" in out)

    p = bad_release(lambda r: r["assets"][0].update(size=123))
    rc, out = run_gen(p, REAL_APK)
    A("S3h 大小实测≠资产 size → 拒绝", rc == 2 and "大小" in out)

    print("═══ S4 陈旧守卫 ═══")
    newer_repo = os.path.join(tmp, "repo_newer.json")
    write_json({"schemaVersion": 1, "versionName": "2.1.29", "versionCode": 96000,
                "apkSha256": "0" * 64}, newer_repo)
    rc, out = run_gen(rel_path, REAL_APK, repo_manifest=newer_repo)
    A("S4a 旧 Release 不覆盖新清单 → SKIP(3)", rc == 3 and "不覆盖" in out)

    same_repo = os.path.join(tmp, "repo_same.json")
    write_json(m, same_repo)
    rc, out = run_gen(rel_path, REAL_APK, repo_manifest=same_repo)
    A("S4b 同码同内容 → 幂等 SKIP(3)", rc == 3 and "幂等" in out)

    conflict_repo = os.path.join(tmp, "repo_conflict.json")
    bad = dict(m)
    bad["apkSha256"] = "9" * 64
    write_json(bad, conflict_repo)
    rc, out = run_gen(rel_path, REAL_APK, repo_manifest=conflict_repo)
    A("S4c 同码不同 APK → versionCode 复用拒绝(4)（§五十.2 新文案）", rc == 4 and "不得复用" in out)

    older_repo = os.path.join(tmp, "repo_older.json")
    write_json({"schemaVersion": 1, "versionName": "7.9.6", "versionCode": 79600,
                "apkSha256": "0" * 64}, older_repo)
    out2 = os.path.join(tmp, "latest2.json")
    rc, out = run_gen(rel_path, REAL_APK, repo_manifest=older_repo, out=out2)
    A("S4d 新 Release 覆盖旧清单 → 正常生成", rc == 0)

    print("═══ S5 幂等重跑 ═══")
    out3 = os.path.join(tmp, "latest3.json")
    rc1, _ = run_gen(rel_path, REAL_APK, out=out3)
    first = open(out3, encoding="utf-8").read()
    rc2, _ = run_gen(rel_path, REAL_APK, out=out3)
    second = open(out3, encoding="utf-8").read()
    A("S5 同输入两次生成 → 字节级一致（确定性输出）", rc1 == 0 and rc2 == 0 and first == second)

    print("═══ S6 工作流结构 ═══")
    yml = open(os.path.join(ROOT, ".github/workflows/update-manifest.yml"), encoding="utf-8").read()
    A("S6a release.published 触发", "types: [published]" in yml)
    A("S6b workflow_dispatch 手动重生成入口", "workflow_dispatch:" in yml)
    A("S6c contents:write（清单提交）", "contents: write" in yml)
    A("S6d 并发闸（防重复生成竞态）", "concurrency:" in yml and "update-manifest" in yml)
    A("S6e GITHUB_TOKEN（零 PAT 红线）", "secrets.GITHUB_TOKEN" in yml and "github_pat" not in yml)
    A("S6f 线上核验步骤（不伪造部署成功）", "线上核验" in yml)
    # 上线实测踩坑回归闸：GitHub Actions 以 bash -e 执行 run 脚本——python 非零
    # 退出必须「|| RC=$?」捕获，裸调用后取 $? 永不执行（幂等 SKIP exit 3 曾被
    # 误报为步骤失败，run 45014027351）。禁止回到裸调用形态。
    A("S6g 生成清单步骤 errexit 安全（|| RC=$? 捕获，防 bash -e 误报 SKIP 失败）",
      "|| RC=$?" in yml and "RC=$?" not in yml.replace("|| RC=$?", ""))
    # run 45015963257 实锤：release.published 触发先于 APK 资产上传完成（先创建
    # 正式 Release 再传资产的竞态），事件快照 assets 为空 → 下载步骤直接失败。
    # 修复闸：下载步骤必须含资产轮询等待（无 .apk 时轮询 API 刷新 rel.json）。
    A("S6h 资产上传竞态等待（事件快照空 assets → 轮询 API 等待资产到位）",
      "轮询 API 等待" in yml and "releases/tags/" in yml and "seq 1 20" in yml)
    # run 45016268114 实锤：git pull --rebase 要求 index 干净——「git add 后未
    # commit 即 rebase」exit 128。提交步骤必须先 commit 再 pull --rebase。
    # （行首正则匹配实际命令行——排除注释行中的同名引用）
    import re as _re
    _commit_m = _re.search(r"^[ \t]*git commit -m", yml, _re.M)
    _rebase_m = _re.search(r"^[ \t]*git pull --rebase", yml, _re.M)
    A("S6i 提交步骤顺序正确（先 commit 后 pull --rebase，index 不净时 rebase 会 128）",
      bool(_commit_m and _rebase_m and _commit_m.start() < _rebase_m.start()))
    # run 45016437502 实锤：Pages 未启用时 gh api 返回 404 且 body 非空
    # （{"message":"Not Found"}）——「非空即启用」误判 → configure-pages 失败。
    # 判定必须基于 source.type 字段在场（真实 Pages 配置）。
    A("S6j Pages 状态判定基于 source.type 字段（404 body 非空不再误判为启用）",
      ".source.type // empty" in yml and 'if [ -z "$SRC_TYPE" ]' in yml)
    # v7.9.9 网络专项：客户端备用链改 jsDelivr 四接入点——@main 分支缓存
    # 12h，发布后必须 purge（否则国内用户最长 12h 看不到热修复版本）。
    A("S6k jsDelivr 缓存 purge 步骤（四接入点热修复即时生效）",
      "purge.jsdelivr.net" in yml and "Purge jsDelivr" in yml)
    A("S6k2 purge 失败不阻塞主链路（raw 主源已提交——软失败语义）",
      "不阻塞" in yml and "PURGE_FAIL" in yml)
    # 线上核验必须覆盖 jsDelivr 备用链（软核验——如实报告不伪造）
    A("S6l 线上核验覆盖 jsDelivr 备用链（软核验如实报告）",
      "jsDelivr 备用链" in yml and "JSDELIVR_OK" in yml)
    # 网络链路 E2E 验证工作流在场（清单五源 + Worker /healthz + 真实上传
    # + batchId 幂等 + Issue 核验清理——真实 HTTP 请求记录状态码/耗时）
    # v2.1.29 轮：net-verify.yml 已退役（log-relay Worker 上游凭据链断裂——
    # GitHub App 已删、真实上传持续 503，工作流三连败后移除；恢复条件见
    # my-project/HANDOFF-V8.0-WORKER.md）。断言翻转为「不在场」，防误加回。
    nv_path = os.path.join(ROOT, ".github/workflows/net-verify.yml")
    A("S6m net-verify 工作流已退役（Worker 上游断裂期——在场反而异常）",
      not os.path.isfile(nv_path))
    if os.path.isfile(nv_path):
        nv = open(nv_path, encoding="utf-8").read()
        A("S6m2 net-verify 含 /healthz 健康检查", "/healthz" in nv)
        A("S6m3 net-verify 含真实 POST /api/logs/receive（九键契约）",
          "/api/logs/receive" in nv and "X-Skip-Ad-Client" in nv and "privacyFilterVersion" in nv)
        A("S6m4 net-verify 含同 batchId 幂等重试验证（不二建）",
          "payload-retry.json" in nv and "绝不二建" in nv)
        A("S6m5 net-verify 含测试 Issue 清理（关闭+备注——公开仓整洁）",
          "gh issue close" in nv and "issues: write" in nv)
        A("S6m6 net-verify 零 PAT 红线（仅 GITHUB_TOKEN）",
          "secrets.GITHUB_TOKEN" in nv and "github_pat" not in nv)

    print()
    print("══════════════════════════")
    print("  通过 %d · 失败 %d" % (PASS, FAIL))
    print("══════════════════════════")
    return 0 if FAIL == 0 else 1


if __name__ == "__main__":
    sys.exit(main())
