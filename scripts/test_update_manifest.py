#!/usr/bin/env python3
# -*- coding: utf-8 -*-
"""update_manifest.py 校验闸自动化测试（发布链质量闸 · 真实实体矩阵）。

测试实体全部真实（不造假数据）：
  · APK：仓库 android-app/dist/ 历史归档（apk_meta 实测 package/versionName/
    versionCode；apk_cert 实测签名证书指纹）
  · Release JSON：scripts/testdata/release-<tag>.json（GitHub Releases API
    原文固化；assets[].digest/size 与本地 APK 逐字节核验匹配）
  · 篡改用例：仅程序化修改 fixture JSON 字段模拟非法发布场景（tag 错误/
    digest 错误/无资产/Draft/Pre-release 等）——APK 永远真实。

矩阵（对应用户验收要求）：
  合法（应通过/幂等）：
    v7.15.14 → 86400 公式路径（Release 正文无 versionCode 行——公式路径不要求）
    v8.0.7  → 87100 抬码路径（跨 7.15.x 存量段 85000-86400）
    v8.0.8  → 88000 抬码路径
    v8.0.9  → 88100 抬码路径
    v8.1.3  → 88500 抬码路径 + 幂等重跑（dispatch 重跑即绿验证）
    幂等重跑 v8.0.9（线上清单已是 v8.0.9）→ exit 3 SKIP
    --version-code 透传 == APK 实际码（工作流新链路）→ 通过
  非法（应拒绝 exit 2）：
    非三段 tag（v8.0 / 8.0.9-rc1）
    APK versionName != tag（v8.0.10 tag 配 8.0.9 APK）
    APK SHA-256 != 资产 digest
    Release 无 .apk 资产
    Draft / Pre-release
    抬码但正文无 versionCode 元数据行
    v8.1.3 事故回归（run 46265799933）：正文版本行列表符格式
    （- versionCode: 88500）→ 抬码闸读到 0 拒绝——APK 正确也必须拒绝
    --version-code 传参 != APK 实际码
    --expect-cert-sha256 错误指纹（签名闸）
  裸行契约单元矩阵（TestNotesLineContract）：
    version_code_of_notes 只认行首裸行——列表符/引用/行中提及/缺行/
    非数/越界 → 0；裸行/缩进裸行 → N；首行命中即停
  发布前置闸（TestReleaseNotesPreflight · scripts/check-release-notes.py）：
    合规正文（裸行 == 构建配置码）→ exit 0；列表符/错码/tag 不同步 → exit 1
  工作流幂等路径契约（TestWorkflowPurgeVerifyOnIdempotentSkip）：
    run 46269840351 事故回归——幂等 SKIP（gen.skipped=true）不得跳过
    CDN purge 与线上核验；purge 口径必须如实（CF/FY 可刷·gcore/testingcf
    自然过期）；核验步骤必须有仓库清单基准回退
  守卫语义：
    旧 Release 不覆盖新清单（v8.0.7 vs 88000 线上）→ exit 3 SKIP（非失败）
    同码不同 APK（versionCode 复用）→ exit 4 冲突；同码同 APK 渠道面
    不完整 → 自愈再生 exit 0（v2.1.25 新语义）
  无真实实体的分支（如实标注，不造假）：
    纯降码（vn 一致且 vc < 公式值）：历史不存在此实体——由 versionName
    闸 + 单元断言 version_code_of_tag 覆盖下界逻辑；标注 NOT_APPLICABLE
    v8.1.0 完整合法链路：待真实 v8.1.0 APK 存在后自动可跑（与 v8.0.7/8/9
    同一代码路径）；单元断言公式下界 version_code_of_tag('v8.1.0')==81000

运行：python3 scripts/test_update_manifest.py（unittest，零第三方依赖）
"""
import copy
import json
import os
import re
import subprocess
import sys
import tempfile
import unittest

HERE = os.path.dirname(os.path.abspath(__file__))
ROOT = os.path.dirname(HERE)
DIST = os.path.join(ROOT, "android-app", "dist")
TESTDATA = os.path.join(HERE, "testdata")
SCRIPT = os.path.join(HERE, "update_manifest.py")

# 实测值（apk_meta/apk_cert 于 2026-11-27 核验；测试内会再断言）
HISTORICAL_CERT = "05ada6e3f7a4fc6bf77449611c24f51e1ef4caa0a91a5cdd02c4d877738e6f79"
LEGACY_MAX_VC = 86400  # v7.15.14（公式路径终点 / 抬码必须跨过的存量段上界）

EXIT_OK, EXIT_INVALID, EXIT_STALE_SKIP, EXIT_VC_CONFLICT = 0, 2, 3, 4


def apk_path(name):
    p = os.path.join(DIST, name)
    if not os.path.isfile(p):
        raise FileNotFoundError(p)
    return p


def load_release(tag):
    p = os.path.join(TESTDATA, "release-%s.json" % tag)
    if not os.path.isfile(p):
        raise FileNotFoundError(p)
    with open(p, "r", encoding="utf-8") as f:
        return json.load(f)


def write_json(obj, path):
    with open(path, "w", encoding="utf-8") as f:
        json.dump(obj, f, ensure_ascii=False)


def make_repo_manifest(version_code, version_name="8.0.8", sha="0" * 64, url="x"):
    """构造 --repo-manifest 输入（模拟某时点的线上清单基线）。
    v2.1.25：补 apkMirrors（真实线上清单恒携带七通道；旧极简形态在新同码闸
    下会被判为渠道面不完整而走自愈再生——幂等用例必须用完整清单）。"""
    return {
        "schemaVersion": 1, "versionName": version_name, "versionCode": version_code,
        "releaseTag": "v" + version_name, "releaseName": version_name,
        "releaseNotes": "", "publishedAt": "", "apkUrl": url,
        "apkFileName": "adshield-%s.apk" % version_name, "apkSha256": sha,
        "apkSize": 0, "packageName": "com.zai.adshield",
        "apkMirrors": ["https://gitee.com/zhao-zhao-lu123/skid-ad/raw/cdn/adshield-%s.apk" % version_name],
        "manifestUpdatedAt": "",
    }


class BaseCase(unittest.TestCase):
    def setUp(self):
        self.tmp = tempfile.mkdtemp(prefix="um-test-")
        self.addCleanup(lambda: __import__("shutil").rmtree(self.tmp, True))

    def run_gen(self, release, apk, repo_manifest=None, extra_args=None, out=None):
        """跑真实 scripts/update_manifest.py，返回 (exit, stdout)。"""
        rel_path = os.path.join(self.tmp, "rel.json")
        write_json(release, rel_path)
        out_path = out or os.path.join(self.tmp, "latest.json")
        rm_path = None
        if repo_manifest is not None:
            rm_path = os.path.join(self.tmp, "repo-latest.json")
            write_json(repo_manifest, rm_path)
        cmd = [sys.executable, SCRIPT,
               "--release-json", rel_path, "--apk", apk, "--out", out_path]
        if rm_path:
            cmd += ["--repo-manifest", rm_path]
        cmd += (extra_args or [])
        r = subprocess.run(cmd, capture_output=True, text=True)
        return r.returncode, (r.stdout + r.stderr)


class TestLegitimateVersions(BaseCase):
    """合法版本：真实 APK + 真实 Release → 生成通过，产出与资产一致。"""

    def _assert_manifest_fields(self, out_path, rel, expect_vc, expect_vn, apk):
        self.assertTrue(os.path.isfile(out_path), "应产出清单文件")
        with open(out_path, encoding="utf-8") as f:
            m = json.load(f)
        asset = [a for a in rel["assets"] if a["name"].endswith(".apk")][0]
        self.assertEqual(m["versionCode"], expect_vc)
        self.assertEqual(m["versionName"], expect_vn)
        self.assertEqual(m["releaseTag"], rel["tag_name"])
        self.assertEqual(m["apkSha256"], asset["digest"].split(":", 1)[1])
        self.assertEqual(m["apkSize"], asset["size"])
        self.assertEqual(m["apkUrl"], asset["browser_download_url"])
        self.assertEqual(m["packageName"], "com.zai.adshield")

    def test_v7_15_14_formula_path(self):
        """v7.15.14 → 86400：公式路径（vc==公式值；正文无 versionCode 行也放行）。"""
        rel, apk = load_release("v7.15.14"), apk_path("adshield-v7.15.14.apk")
        out = os.path.join(self.tmp, "out-715.json")
        rc, log = self.run_gen(rel, apk, repo_manifest=make_repo_manifest(85000, "7.15.9"), out=out)
        self.assertEqual(rc, EXIT_OK, log)
        self.assertIn("公式定码", log)
        self._assert_manifest_fields(out, rel, 86400, "7.15.14", apk)

    def test_v8_0_8_lifted_path_crosses_legacy_segment(self):
        """v8.0.8 → 88000：抬码跨 7.15.x 存量段（vs 86400 线上基线）。
        夹具换防史：v8.0.7（87100）→ v8.2.8 dist 纪律轮换移除后换 v8.0.8
        （同为跨存量段抬码，断言语义不变——显式抬码闸仍被覆盖）。"""
        rel, apk = load_release("v8.0.8"), apk_path("adshield-v8.0.8.apk")
        out = os.path.join(self.tmp, "out-808x.json")
        rc, log = self.run_gen(rel, apk, repo_manifest=make_repo_manifest(LEGACY_MAX_VC, "7.15.14"), out=out)
        self.assertEqual(rc, EXIT_OK, log)
        self.assertIn("显式抬码", log)
        self._assert_manifest_fields(out, rel, 88000, "8.0.8", apk)

    def test_v8_0_8_lifted_path(self):
        """v8.0.8 → 88000：抬码路径（vs 87100 线上基线）。"""
        rel, apk = load_release("v8.0.8"), apk_path("adshield-v8.0.8.apk")
        out = os.path.join(self.tmp, "out-808.json")
        rc, log = self.run_gen(rel, apk, repo_manifest=make_repo_manifest(87100, "8.0.7"), out=out)
        self.assertEqual(rc, EXIT_OK, log)
        self._assert_manifest_fields(out, rel, 88000, "8.0.8", apk)

    def test_v8_0_9_lifted_path(self):
        """v8.0.9 → 88100：抬码路径（vs 88000 线上基线）——run 31 失败场景根治复验。"""
        rel, apk = load_release("v8.0.9"), apk_path("adshield-v8.0.9.apk")
        out = os.path.join(self.tmp, "out-809.json")
        rc, log = self.run_gen(rel, apk, repo_manifest=make_repo_manifest(88000, "8.0.8"), out=out)
        self.assertEqual(rc, EXIT_OK, log)
        self.assertIn("显式抬码", log)
        self.assertIn("签名闸", log)
        self._assert_manifest_fields(out, rel, 88100, "8.0.9", apk)

    def test_v8_1_3_lifted_path(self):
        """抬码路径（v8.2.5 → 89250，vs 89240 线上基线）——run 36 失败场景根治复验（逐版夹具换防）。"""
        rel, apk = load_release("v8.2.5"), apk_path("adshield-v8.2.5.apk")
        out = os.path.join(self.tmp, "out-813.json")
        rc, log = self.run_gen(rel, apk, repo_manifest=make_repo_manifest(89240, "8.2.4"), out=out)
        self.assertEqual(rc, EXIT_OK, log)
        self.assertIn("显式抬码", log)
        self.assertIn("签名闸", log)
        self._assert_manifest_fields(out, rel, 89250, "8.2.5", apk)

    def test_v8_1_3_idempotent_current_state(self):
        """幂等（v8.2.5 当前线上态）：同码同内容 → exit 3 SKIP（dispatch 重跑即绿）。"""
        rel, apk = load_release("v8.2.5"), apk_path("adshield-v8.2.5.apk")
        asset = [a for a in rel["assets"] if a["name"].endswith(".apk")][0]
        same = make_repo_manifest(89250, "8.2.5",
                                  sha=asset["digest"].split(":", 1)[1],
                                  url=asset["browser_download_url"])
        rc, log = self.run_gen(rel, apk, repo_manifest=same)
        self.assertEqual(rc, EXIT_STALE_SKIP, log)
        self.assertIn("幂等", log)

    def test_v8_0_9_with_explicit_version_code_passthrough(self):
        """工作流新链路：apk_meta 读码 --version-code 显式透传（==APK 实际码）。"""
        rel, apk = load_release("v8.0.9"), apk_path("adshield-v8.0.9.apk")
        meta = json.loads(subprocess.run(
            [sys.executable, os.path.join(HERE, "apk_meta.py"), "--json", apk],
            capture_output=True, text=True, check=True).stdout)
        self.assertEqual(meta["versionCode"], 88100)
        out = os.path.join(self.tmp, "out-passthrough.json")
        rc, log = self.run_gen(rel, apk, repo_manifest=make_repo_manifest(88000, "8.0.8"),
                               extra_args=["--version-code", str(meta["versionCode"])], out=out)
        self.assertEqual(rc, EXIT_OK, log)

    def test_idempotent_rerun_same_version_skips(self):
        """幂等：线上已是 v8.0.9（同码同内容）→ exit 3 SKIP 而非失败。"""
        rel, apk = load_release("v8.0.9"), apk_path("adshield-v8.0.9.apk")
        asset = [a for a in rel["assets"] if a["name"].endswith(".apk")][0]
        same = make_repo_manifest(88100, "8.0.9",
                                  sha=asset["digest"].split(":", 1)[1],
                                  url=asset["browser_download_url"])
        rc, log = self.run_gen(rel, apk, repo_manifest=same)
        self.assertEqual(rc, EXIT_STALE_SKIP, log)
        self.assertIn("幂等", log)


class TestMirrorChain(BaseCase):
    """apkMirrors 下载镜像链结构闸（v2.1.21 Gitee 官方镜像首道）。

    背景（用户指令 2026-12-08「下载一直很慢然后失败，不断循环失败重试，
    能不能把下载放到我的gitee上」）：GitHub 六通道（三代理 + jsDelivr 三线）
    全境外中转，高峰期集体劣化。Gitee 官方镜像仓（gitee.com/
    zhao-zhao-lu123/skid-ad · 公开 · raw @cdn 直出）实测 206 Range + ETag +
    2.2MB/s + SHA-256 与 Release 资产逐字节全等——收编为首道。

    铁律（与 GitHub @cdn 同源）：清单上线 Gitee 首道【之前】当版 APK 必须
    已在 Gitee `cdn` 分支——本测试只锁生成器结构（URL 形态/顺序/https 全
    https），线上 APK 在位由发布流程 push-gitee-mirror.sh 保证。
    """

    GITEE_MIRROR = "https://gitee.com/zhao-zhao-lu123/skid-ad/raw/cdn/"

    def _gen_and_read_mirrors(self, tag):
        rel, apk = load_release(tag), apk_path("adshield-%s.apk" % tag)
        out = os.path.join(self.tmp, "mirror-%s.json" % tag)
        rc, log = self.run_gen(rel, apk, repo_manifest=make_repo_manifest(0), out=out)
        self.assertEqual(rc, EXIT_OK, log)
        with open(out, encoding="utf-8") as f:
            m = json.load(f)
        return m, rel

    def _gitee_credential_present(self):
        """测试环境 Gitee 凭据在场性（与生成器 gitee_mirrors_ready 同口径）。"""
        import os
        if os.environ.get("GITEE_TOKEN"):
            return True
        try:
            with open(os.path.expanduser("~/.gitee-token")) as f:
                return bool(f.read().strip())
        except OSError:
            return False

    def test_gitee_position_matches_credential(self):
        """v2.1.49 凭据感知通道序（大陆下载中断事故定案）：
        凭据在场 → Gitee 两道首位（大陆直连首选）；
        凭据缺失 → Gitee 两道殿后（404 不占首道——绝不带死道发布），
        gh-proxy.com 升首道。"""
        m, rel = self._gen_and_read_mirrors("v8.2.5")
        asset = [a for a in rel["assets"] if a["name"].endswith(".apk")][0]
        name = asset["name"]
        self.assertTrue(m["apkMirrors"], "apkMirrors 不应为空")
        if self._gitee_credential_present():
            self.assertTrue(m["apkMirrors"][0].startswith("https://gitee.com/"),
                            "凭据在场：Gitee 必须首位")
        else:
            self.assertTrue(m["apkMirrors"][0].startswith("https://gh-proxy.com/"),
                            "凭据缺失：gh-proxy.com 必须首道（Gitee 404 不得占首）")
            self.assertTrue(m["apkMirrors"][-2].startswith("https://gitee.com/"),
                            "凭据缺失：Gitee 两道降至链尾（探测秒失败降权不占预算）")

    def test_mirror_chain_structure_six_channels_no_creds(self):
        """v2.1.49 无凭据形态六主通道 + Gitee 链尾两道：
        gh-proxy → jsDelivr 三线 → gitee Release → gitee raw（官方 apkUrl 客户端拼接）。"""
        m, rel = self._gen_and_read_mirrors("v8.2.5")
        if self._gitee_credential_present():
            self.skipTest("凭据在场形态由 test_gitee_position_matches_credential 覆盖")
        asset = [a for a in rel["assets"] if a["name"].endswith(".apk")][0]
        dl = asset["browser_download_url"]
        name = asset["name"]
        self.assertEqual(m["apkMirrors"][:4], [
            "https://gh-proxy.com/%s" % dl,
            "https://gcore.jsdelivr.net/gh/xiaobaiba999/Skip-Ad@cdn/%s" % name,
            "https://testingcf.jsdelivr.net/gh/xiaobaiba999/Skip-Ad@cdn/%s" % name,
            "https://cdn.jsdelivr.net/gh/xiaobaiba999/Skip-Ad@cdn/%s" % name,
        ], "主通道（前四道）顺序与构成必须与 CLAUDE.md §一 v2.1.49 现行结构一致")

    def test_all_mirrors_https_and_official_apkurl_not_in_mirrors(self):
        """全部镜像 https；官方 apkUrl 恒殿后由客户端拼接（不进 apkMirrors）。"""
        m, rel = self._gen_and_read_mirrors("v8.2.5")
        asset = [a for a in rel["assets"] if a["name"].endswith(".apk")][0]
        for u in m["apkMirrors"]:
            self.assertTrue(u.startswith("https://"), "镜像必须 https: %s" % u)
        self.assertNotIn(asset["browser_download_url"], m["apkMirrors"],
                         "官方 apkUrl 由客户端侧殿后拼接，不得重复进 apkMirrors")

    def test_no_mirror_when_asset_url_missing(self):
        """资产缺 browser_download_url → 整个 apkMirrors 字段不产出（d7c4145
        事故回归：手工裁剪 rel.json 缺该键曾致清单 apkUrl 空 + 镜像链缺失）。"""
        rel, apk = load_release("v8.0.9"), apk_path("adshield-v8.0.9.apk")
        for a in rel["assets"]:
            if a["name"].endswith(".apk"):
                a["browser_download_url"] = ""
        out = os.path.join(self.tmp, "no-mirror.json")
        rc, log = self.run_gen(rel, apk, repo_manifest=make_repo_manifest(0), out=out)
        self.assertEqual(rc, EXIT_OK, log)
        with open(out, encoding="utf-8") as f:
            m = json.load(f)
        self.assertNotIn("apkMirrors", m, "apkUrl 缺失时不得产出镜像链")

    def test_gitee_url_uses_asset_name_only(self):
        """Gitee URL 只内嵌资产文件名（防资产名携带路径构造——与 @cdn 三线同闸）。"""
        m, rel = self._gen_and_read_mirrors("v8.2.5")
        asset = [a for a in rel["assets"] if a["name"].endswith(".apk")][0]
        self.assertNotIn("/", asset["name"].replace("adshield-", "").replace(".apk", ""),
                         "夹具资产名应为纯文件名（夹具自洽断言）")
        gitee = [u for u in m["apkMirrors"] if u.startswith(self.GITEE_MIRROR)][0] \
            if any(u.startswith(self.GITEE_MIRROR) for u in m["apkMirrors"]) else None
        if gitee is None:
            self.skipTest("无 Gitee 凭据形态（v2.1.49）——Gitee 道仍在链尾，本断言仅核形态")
        self.assertIn(asset["name"], gitee)
        self.assertTrue(gitee.startswith(self.GITEE_MIRROR))


class TestIllegalRejections(BaseCase):
    """非法发布：真实 APK + 篡改 fixture → 全部拒绝（exit 2）。"""

    def test_non_three_segment_tag(self):
        """非三段 tag（v8.0 两段 / 8.0.9-rc1 预发布式）→ 拒绝。"""
        for bad in ("v8.0", "8.0.9-rc1"):
            rel = load_release("v8.0.9")
            rel["tag_name"] = bad
            rc, log = self.run_gen(rel, apk_path("adshield-v8.0.9.apk"))
            self.assertEqual(rc, EXIT_INVALID, "tag=%s 应拒绝：%s" % (bad, log))

    def test_version_name_tag_mismatch(self):
        """APK versionName != tag（tag v8.0.10 配 8.0.9 APK）→ 拒绝。"""
        rel = load_release("v8.0.9")
        rel["tag_name"] = "v8.0.10"
        rc, log = self.run_gen(rel, apk_path("adshield-v8.0.9.apk"))
        self.assertEqual(rc, EXIT_INVALID, log)
        self.assertIn("versionName", log)

    def test_sha256_digest_mismatch(self):
        """APK 实算 SHA-256 != 资产 digest → 拒绝。"""
        rel = load_release("v8.0.9")
        for a in rel["assets"]:
            if a["name"].endswith(".apk"):
                a["digest"] = "sha256:" + "ab" * 32
        rc, log = self.run_gen(rel, apk_path("adshield-v8.0.9.apk"))
        self.assertEqual(rc, EXIT_INVALID, log)
        self.assertIn("SHA256", log)

    def test_size_mismatch(self):
        """APK 实测大小 != 资产 size → 拒绝。"""
        rel = load_release("v8.0.9")
        for a in rel["assets"]:
            if a["name"].endswith(".apk"):
                a["size"] = a["size"] + 1
        rc, log = self.run_gen(rel, apk_path("adshield-v8.0.9.apk"))
        self.assertEqual(rc, EXIT_INVALID, log)
        self.assertIn("大小", log)

    def test_no_apk_asset(self):
        """Release 无 .apk 资产 → 拒绝。"""
        rel = load_release("v8.0.9")
        rel["assets"] = []
        rc, log = self.run_gen(rel, apk_path("adshield-v8.0.9.apk"))
        self.assertEqual(rc, EXIT_INVALID, log)
        self.assertIn("无 .apk 资产", log)

    def test_draft_release(self):
        """Draft Release → 拒绝。"""
        rel = load_release("v8.0.9")
        rel["draft"] = True
        rc, log = self.run_gen(rel, apk_path("adshield-v8.0.9.apk"))
        self.assertEqual(rc, EXIT_INVALID, log)
        self.assertIn("Draft", log)

    def test_prerelease(self):
        """Pre-release → 拒绝（不覆盖正式清单）。"""
        rel = load_release("v8.0.9")
        rel["prerelease"] = True
        rc, log = self.run_gen(rel, apk_path("adshield-v8.0.9.apk"))
        self.assertEqual(rc, EXIT_INVALID, log)
        self.assertIn("Pre-release", log)

    def test_lifted_without_notes_metadata_line(self):
        """抬码但 Release 正文无 versionCode 元数据行 → 拒绝（可考古红线）。"""
        rel = load_release("v8.0.9")
        rel["body"] = "\n".join(
            line for line in (rel.get("body") or "").split("\n")
            if not line.strip().startswith("versionCode:"))
        self.assertNotIn("versionCode:", rel["body"])
        rc, log = self.run_gen(rel, apk_path("adshield-v8.0.9.apk"))
        self.assertEqual(rc, EXIT_INVALID, log)
        self.assertIn("元数据行", log)

    def test_v8_1_3_incident_list_marker_notes_line(self):
        """v8.1.3 事故回归（Actions run 46265799933）：正文版本行列表符格式
        （- versionCode: 88500）→ 抬码闸读到 0 拒绝——APK 本身正确也必须拒绝。
        夹具换防史：8.1.3 → v8.2.2（dist 纪律轮换）→ v8.2.7 起换 v8.2.4 →
        v8.2.9 起换 v8.2.5（8.2.4 已按 dist 纪律移除；同构改造，断言语义
        不变——**每轮 dist 轮换后必须同步本夹具**（v8.2.6 发布树里本测试
        实际是坏的——证据文件 52/52 声称不可复现，教训：跑测试必须在 dist
        提交之后、或轮换时同步改夹具）。"""
        rel = load_release("v8.2.5")
        rel["body"] = (rel.get("body") or "").replace(
            "\nversionCode: 89250", "\n- versionCode: 89250")
        self.assertIn("- versionCode: 89250", rel["body"])
        rc, log = self.run_gen(rel, apk_path("adshield-v8.2.5.apk"))
        self.assertEqual(rc, EXIT_INVALID, log)
        self.assertIn("元数据行", log)
        self.assertIn("实为 0", log)

    def test_explicit_version_code_mismatch(self):
        """--version-code 传参 != APK 实际码 → 拒绝（防静默偏差）。"""
        rel, apk = load_release("v8.0.9"), apk_path("adshield-v8.0.9.apk")
        rc, log = self.run_gen(rel, apk, extra_args=["--version-code", "88101"])
        self.assertEqual(rc, EXIT_INVALID, log)
        self.assertIn("显式码必须与 APK 一致", log)

    def test_wrong_signature(self):
        """签名证书指纹 != 历史正式签名 → 拒绝（错签覆盖升级必被拒）。"""
        rel, apk = load_release("v8.0.9"), apk_path("adshield-v8.0.9.apk")
        rc, log = self.run_gen(rel, apk, extra_args=["--expect-cert-sha256", "cd" * 32])
        self.assertEqual(rc, EXIT_INVALID, log)
        self.assertIn("签名证书指纹", log)

    def test_wrong_package(self):
        """APK 包名 != 期望包名 → 拒绝。"""
        rel, apk = load_release("v8.0.9"), apk_path("adshield-v8.0.9.apk")
        rc, log = self.run_gen(rel, apk, extra_args=["--expect-package", "com.other.app"])
        self.assertEqual(rc, EXIT_INVALID, log)
        self.assertIn("包名", log)


class TestGuardSemantics(BaseCase):
    """守卫语义：陈旧 SKIP（3）与 versionCode 复用冲突（4）。"""

    def test_stale_release_does_not_overwrite(self):
        """旧 Release（v8.0.8/88000）不覆盖新清单（88100）→ exit 3 SKIP。
        夹具换防史：v8.0.7（87100）→ v8.2.8 dist 纪律轮换移除后换 v8.0.8。"""
        rel, apk = load_release("v8.0.8"), apk_path("adshield-v8.0.8.apk")
        rc, log = self.run_gen(rel, apk, repo_manifest=make_repo_manifest(88100, "8.0.9"))
        self.assertEqual(rc, EXIT_STALE_SKIP, log)
        self.assertIn("不覆盖", log)

    def test_version_code_reuse_conflict(self):
        """同 versionCode 不同 APK（88100 复用 + 不同 SHA）→ exit 4 冲突。"""
        rel, apk = load_release("v8.0.9"), apk_path("adshield-v8.0.9.apk")
        rc, log = self.run_gen(rel, apk, repo_manifest=make_repo_manifest(88100, "8.0.9", sha="ee" * 32))
        self.assertEqual(rc, EXIT_VC_CONFLICT, log)
        self.assertIn("不得复用", log)

    def test_same_release_repush_self_heals_channels(self):
        """同码同 APK 重发布（v2.1.23/24 预置清单缺陷同款场景）→ 自愈再生 exit 0。
        根因（工作流 #91-94 四连 exit 4 实锤）：旧闸三字段比对要求 apkUrl
        字节级全等才幂等——预置清单 apkUrl 空串 + apkMirrors 缺失 → 与资产
        URL 恒不等 → 同码即误判复用硬失败。新语义：APK 身份（SHA-256 +
        versionName）相同 = 同一 Release 重发布 → 放行再生，用 Release API
        权威数据补全渠道面（apkUrl + apkMirrors 七通道）。"""
        rel, apk = load_release("v8.0.9"), apk_path("adshield-v8.0.9.apk")
        asset = [a for a in rel["assets"] if a["name"].endswith(".apk")][0]
        real_sha = asset["digest"].split(":", 1)[1]
        out = os.path.join(self.tmp, "out-heal.json")
        # 缺陷清单：同码同 SHA 但 apkUrl 空 + 无 apkMirrors（v2.1.23/24 同款）
        defective = make_repo_manifest(88100, "8.0.9", sha=real_sha, url="")
        del defective["apkMirrors"]
        rc, log = self.run_gen(rel, apk, repo_manifest=defective, out=out)
        self.assertEqual(rc, EXIT_OK, log)
        self.assertIn("自愈", log)
        m = json.load(open(out, encoding="utf-8"))
        self.assertTrue(m.get("apkMirrors"), "再生清单应携带镜像通道")
        self.assertTrue(m.get("apkUrl", "").startswith("https://"), "再生清单应补全 apkUrl")
        # v2.1.49 凭据感知：无凭据形态 Gitee 在链尾（不再恒首位）
        self.assertTrue(
            any("gitee.com" in u for u in m["apkMirrors"]) or m["apkMirrors"][0].startswith("https://gh-proxy.com/"),
            "再生清单镜像通道在场（Gitee 位次随凭据形态）")


class TestUnitLevelBounds(unittest.TestCase):
    """单元级下界断言（无真实实体的分支如实覆盖逻辑，不造数据）。"""

    def test_formula_lower_bounds(self):
        sys.path.insert(0, HERE)
        import update_manifest as um
        self.assertEqual(um.version_code_of_tag("v8.1.0"), 81000)  # 未来版公式下界
        self.assertEqual(um.version_code_of_tag("v8.0.9"), 80900)
        self.assertEqual(um.version_code_of_tag("v7.15.14"), 86400)
        self.assertIsNone(um.version_code_of_tag("v8.0"))  # 非三段 → None → 拒绝
        # 抬码闸关键常数（跨 7.15.x 存量段）
        self.assertEqual(um.LEGACY_MAX_VC, 86400)

    def test_historical_cert_constant(self):
        sys.path.insert(0, HERE)
        import update_manifest as um
        self.assertEqual(um.DEFAULT_EXPECT_CERT_SHA256, HISTORICAL_CERT)


class TestRealApkMetadata(unittest.TestCase):
    """真实 APK 元数据/签名批量断言（发布链基准真值固化）。"""

    def test_dist_apks_metadata_and_signature(self):
        sys.path.insert(0, HERE)
        from apk_meta import apk_meta
        from apk_cert import apk_cert_sha256
        expect = {
            "adshield-v7.15.14.apk": ("7.15.14", 86400),
            "adshield-v8.0.8.apk": ("8.0.8", 88000),
            "adshield-v8.0.9.apk": ("8.0.9", 88100),
            # v2.1.4 dist 纪律（基线 + 夹具版 + 近四版）：2.1.0（非夹具最旧）
            # 移除；8.2.5 事故夹具钉住不动；在场全量元数据钉死（每轮 dist
            # 轮换必须同步本表——同名替换/错签在此全量拦截）。
            # v2.1.9 表同步（2026-12-05）：v2.1.1 已于 a44ad638（v2.1.5 dist
            # 轮换）移除出 dist 但当时未同步本表（预存病灶，本轮修正）——
            # 表=在场全量：删 2.1.1 行；补 2.1.5/2.1.6/2.1.7（在场而表缺）
            # 与 2.1.9（本版）。
            "adshield-v8.2.5.apk": ("8.2.5", 89250),
            "adshield-v2.1.2.apk": ("2.1.2", 89700),
            "adshield-v2.1.3.apk": ("2.1.3", 89800),
            "adshield-v2.1.4.apk": ("2.1.4", 89900),
            "adshield-v2.1.5.apk": ("2.1.5", 90000),
            "adshield-v2.1.6.apk": ("2.1.6", 90100),
            "adshield-v2.1.7.apk": ("2.1.7", 90200),
            "adshield-v2.1.8.apk": ("2.1.8", 90300),
            "adshield-v2.1.9.apk": ("2.1.9", 90400),
            "adshield-v2.1.10.apk": ("2.1.10", 90500),
            # v2.1.20 表同步（2026-12-08）：表=在场全量修复——v2.1.11~2.1.19
            # 六轮 dist 轮换未同步本表（预存失同步病灶，apk_cert/apk_meta 实测
            # 全过，本轮按 §六.5「dist 轮换必须同步测试夹具」修正）+ 本版 2.1.20。
            "adshield-v2.1.11.apk": ("2.1.11", 90600),
            "adshield-v2.1.12.apk": ("2.1.12", 90700),
            "adshield-v2.1.15.apk": ("2.1.15", 91000),
            "adshield-v2.1.16.apk": ("2.1.16", 91100),
            "adshield-v2.1.17.apk": ("2.1.17", 91200),
            "adshield-v2.1.19.apk": ("2.1.19", 91400),
            # v2.1.22 表同步（2026-12-08）：补 v2.1.21 行（上轮 dist 轮换漏同步
            # 本表——预存失同步病灶同款，apk_cert/apk_meta 实测过）+ 本版 2.1.22。
            "adshield-v2.1.21.apk": ("2.1.21", 91600),
            "adshield-v2.1.22.apk": ("2.1.22", 91700),
            # v2.1.23 表同步（2026-12-09）。
            "adshield-v2.1.23.apk": ("2.1.23", 91800),
            # v2.1.24 表同步（2026-12-09 接续发布；同日召回——APK 本体无缺陷，
            # 缺陷在预置清单 apkUrl/apkMirrors，归档保留）。
            "adshield-v2.1.24.apk": ("2.1.24", 91900),
            # v2.1.25 表同步（2026-12-09）：dist 轮换移除 v2.1.20（近版序列
            # 一进一出）+ 本版 2.1.25 行。
            "adshield-v2.1.25.apk": ("2.1.25", 92000),
        }
        for name, (vn, vc) in expect.items():
            p = apk_path(name)
            m = apk_meta(p)
            self.assertEqual(m["package"], "com.zai.adshield", name)
            self.assertEqual(m["versionName"], vn, name)
            self.assertEqual(m["versionCode"], vc, name)
            certs = apk_cert_sha256(p)
            self.assertTrue(certs, "%s 应有 v2+ 签名块" % name)
            for scheme, fps in certs.items():
                for fp in fps:
                    self.assertEqual(fp, HISTORICAL_CERT,
                                     "%s %s 签名与历史不一致" % (name, scheme))


class TestNotesLineContract(unittest.TestCase):
    """version_code_of_notes 裸行契约单元矩阵（v8.1.3 事故根因钉死）。"""

    def setUp(self):
        sys.path.insert(0, HERE)
        import update_manifest as um
        self.um = um

    def test_bare_line(self):
        self.assertEqual(self.um.version_code_of_notes("x\nversionCode: 88500\ny"), 88500)

    def test_indented_bare_line(self):
        self.assertEqual(self.um.version_code_of_notes("  versionCode: 88500"), 88500)

    def test_list_marker_line_rejected(self):
        # v8.1.3 事故形态（run 46265799933）：列表符前缀 → 不以 versionCode: 开头 → 0
        self.assertEqual(self.um.version_code_of_notes("- versionCode: 88500"), 0)

    def test_quote_marker_line_rejected(self):
        self.assertEqual(self.um.version_code_of_notes("> versionCode: 88500"), 0)

    def test_inline_mention_not_a_line(self):
        # 行中提及（非行首）不构成元数据行
        self.assertEqual(self.um.version_code_of_notes("升级需 versionCode: 88500 以上"), 0)

    def test_missing_line(self):
        self.assertEqual(self.um.version_code_of_notes("没有任何版本行"), 0)
        self.assertEqual(self.um.version_code_of_notes(""), 0)
        self.assertEqual(self.um.version_code_of_notes(None), 0)

    def test_malformed_value(self):
        self.assertEqual(self.um.version_code_of_notes("versionCode: abc"), 0)

    def test_out_of_range_value(self):
        self.assertEqual(self.um.version_code_of_notes("versionCode: 0"), 0)
        self.assertEqual(self.um.version_code_of_notes("versionCode: 99999999999"), 0)

    def test_first_matching_line_wins(self):
        self.assertEqual(
            self.um.version_code_of_notes("versionCode: 88500\nversionCode: 99999"), 88500)


class TestReleaseNotesPreflight(BaseCase):
    """scripts/check-release-notes.py 发布前置闸（v8.1.3 事故防复发）。

    合成清单针对【当前构建配置】的真实 versionName/versionCode——与仓库
    update/latest.json 状态解耦（版本升格提交与清单更新提交之间的窗口期
    不误伤无关测试运行）。
    """

    GRADLE = os.path.join(ROOT, "skip-ad-v8", "build.gradle.kts")
    PREFLIGHT = os.path.join(HERE, "check-release-notes.py")

    def _gradle_versions(self):
        import re
        with open(self.GRADLE, encoding="utf-8") as f:
            text = f.read()
        vn = re.search(r'extra\["gkdVersionName"\]\s*=\s*"([^"]+)"', text).group(1)
        vc = int(re.search(r'extra\["gkdVersionCode"\]\s*=\s*(\d+)', text).group(1))
        return vn, vc

    def run_preflight(self, manifest):
        p = os.path.join(self.tmp, "m.json")
        write_json(manifest, p)
        r = subprocess.run(
            [sys.executable, self.PREFLIGHT, "--manifest", p, "--gradle", self.GRADLE],
            capture_output=True, text=True)
        return r.returncode, (r.stdout + r.stderr)

    def _manifest(self, tag, notes):
        return {"releaseTag": tag, "releaseNotes": notes,
                "versionName": tag.lstrip("v"), "versionCode": 0}

    def test_conforming_notes_pass(self):
        vn, vc = self._gradle_versions()
        notes = "## 版本信息\n\n- versionName：%s\nversionCode: %d\n" % (vn, vc)
        rc, log = self.run_preflight(self._manifest("v" + vn, notes))
        self.assertEqual(rc, 0, log)
        self.assertIn("契约满足", log)

    def test_list_marker_body_rejected(self):
        # v8.1.3 事故形态：列表符版本行 → 前置闸在【发布前】拦截（而非发布后）
        vn, vc = self._gradle_versions()
        notes = "## 版本信息\n\n- versionName：%s\n- versionCode: %d\n" % (vn, vc)
        rc, log = self.run_preflight(self._manifest("v" + vn, notes))
        self.assertEqual(rc, 1, log)
        self.assertIn("裸行契约", log)

    def test_wrong_code_rejected(self):
        vn, vc = self._gradle_versions()
        notes = "## 版本信息\n\n- versionName：%s\nversionCode: %d\n" % (vn, vc - 100)
        rc, log = self.run_preflight(self._manifest("v" + vn, notes))
        self.assertEqual(rc, 1, log)
        self.assertIn("裸行契约", log)

    def test_tag_mismatch_rejected(self):
        vn, vc = self._gradle_versions()
        notes = "## 版本信息\n\n- versionName：%s\nversionCode: %d\n" % (vn, vc)
        rc, log = self.run_preflight(self._manifest("v0.0.1", notes))
        self.assertEqual(rc, 1, log)
        self.assertIn("releaseTag", log)


class TestVersionRecordGate(BaseCase):
    """scripts/check-version-record.py 版本记录三方一致性闸（v8.1.3/v8.1.4 事故防复发）。

    事故形态（用户实锤「版本界面，版本记录明显不对」）：版本页版本号取
    appVer()（APK 实时值 8.1.4），记录日期/标题/功能却取 app.js 内置
    CURRENT_RELEASE——两版发布均停留 v8.1.2 文案（2026-11-28）。本闸把
    「构建版本 · 页面记录 · 更新清单」三方同名同码 + 时间戳对应前置为
    硬闸。夹具针对【当前构建配置】合成（与仓库清单状态解耦——版本升格
    提交与清单更新提交之间的窗口期不误伤）。
    """

    GRADLE = os.path.join(ROOT, "skip-ad-v8", "build.gradle.kts")
    GATE = os.path.join(HERE, "check-version-record.py")
    REAL_APPJS = os.path.join(ROOT, "skip-ad-v8", "gkd-android", "src", "main", "assets", "www", "app.js")

    def _gradle_versions(self):
        import re
        with open(self.GRADLE, encoding="utf-8") as f:
            text = f.read()
        vn = re.search(r'extra\["gkdVersionName"\]\s*=\s*"([^"]+)"', text).group(1)
        vc = int(re.search(r'extra\["gkdVersionCode"\]\s*=\s*(\d+)', text).group(1))
        return vn, vc

    def _appjs_for(self, version, code, date):
        """以真实 app.js 为底版，替换 CURRENT_RELEASE 三要素 + 浏览器回落值。"""
        import re
        with open(self.REAL_APPJS, encoding="utf-8") as f:
            text = f.read()
        cur_vn, cur_vc = self._gradle_versions()
        cur_date = re.search(r'\bdate\s*:\s*"(\d{4}-\d{2}-\d{2})"', text).group(1)
        text = text.replace(
            'version: "%s",\n  versionCode: %d,\n  date: "%s",' % (cur_vn, cur_vc, cur_date),
            'version: "%s",\n  versionCode: %d,\n  date: "%s",' % (version, code, date), 1)
        text = text.replace('return "%s"; }' % cur_vn, 'return "%s"; }' % version, 1)
        text = text.replace('return "%d"; }' % cur_vc, 'return "%d"; }' % code, 1)
        p = os.path.join(self.tmp, "appjs-%s-%s.js" % (version, date))
        with open(p, "w", encoding="utf-8") as f:
            f.write(text)
        return p

    def _gradle_for(self, version, code):
        """以真实 build.gradle.kts 为底版，替换版本两行（mid-release 夹具用）。"""
        import re
        with open(self.GRADLE, encoding="utf-8") as f:
            text = f.read()
        cur_vn, cur_vc = self._gradle_versions()
        text = text.replace('extra["gkdVersionName"] = "%s"' % cur_vn,
                            'extra["gkdVersionName"] = "%s"' % version, 1)
        text = text.replace('extra["gkdVersionCode"] = %d' % cur_vc,
                            'extra["gkdVersionCode"] = %d' % code, 1)
        p = os.path.join(self.tmp, "gradle-%s.kts" % version)
        with open(p, "w", encoding="utf-8") as f:
            f.write(text)
        return p

    def _manifest_for(self, version, code, published_at):
        m = {"versionName": version, "versionCode": code,
             "releaseTag": "v" + version, "publishedAt": published_at}
        p = os.path.join(self.tmp, "mf-%s-%s.json" % (version, published_at))
        write_json(m, p)
        return p

    def run_gate(self, appjs=None, manifest=None, expect=None, gradle=None):
        cmd = [sys.executable, self.GATE]
        if appjs:
            cmd += ["--appjs", appjs]
        if manifest:
            cmd += ["--manifest", manifest]
        if expect:
            cmd += ["--expect-version", expect]
        if gradle:
            cmd += ["--gradle", gradle]
        r = subprocess.run(cmd, capture_output=True, text=True)
        return r.returncode, (r.stdout + r.stderr)

    def test_repo_truth_passes(self):
        # 真实仓库三方一致（发布完成态：build == appjs == manifest + 时间戳对应）
        rc, log = self.run_gate()
        self.assertEqual(rc, 0, log)
        self.assertIn("三方一致性通过", log)

    def test_v814_incident_replay_rejected(self):
        # v8.1.3/v8.1.4 事故复现：记录停留 v8.1.2（2026-11-28 旧文案形态）
        vn, vc = self._gradle_versions()
        appjs = self._appjs_for("8.1.2", vc - 200, "2026-11-28")
        rc, log = self.run_gate(appjs=appjs)
        self.assertEqual(rc, 1, log)
        self.assertIn("版本混版", log)

    def test_date_manifest_mismatch_rejected(self):
        # 版本同名同码但记录日期 != 清单 publishedAt 日期（时间戳对应——用户强调项）
        vn, vc = self._gradle_versions()
        appjs = self._appjs_for(vn, vc, "2026-11-28")
        manifest = self._manifest_for(vn, vc, "2026-11-30T04:14:07Z")
        rc, log = self.run_gate(appjs=appjs, manifest=manifest)
        self.assertEqual(rc, 1, log)
        self.assertIn("时间戳与版本记录不对应", log)

    def test_published_state_full_correspondence(self):
        # 发布完成态：同名同码 + releaseTag + 日期 == publishedAt → 通过
        vn, vc = self._gradle_versions()
        appjs = self._appjs_for(vn, vc, "2026-11-30")
        manifest = self._manifest_for(vn, vc, "2026-11-30T09:00:00Z")
        rc, log = self.run_gate(appjs=appjs, manifest=manifest)
        self.assertEqual(rc, 0, log)
        self.assertIn("时间戳与版本一一对应", log)

    def test_fallback_divergence_rejected(self):
        # appVer() 浏览器回落值与构建版本分叉（同一死因的预演形态）
        vn, vc = self._gradle_versions()
        appjs = self._appjs_for(vn, vc, "2026-11-30")
        with open(appjs, encoding="utf-8") as f:
            text = f.read()
        text = text.replace('return "%s"; }' % vn, 'return "8.1.2"; }', 1)
        with open(appjs, "w", encoding="utf-8") as f:
            f.write(text)
        rc, log = self.run_gate(appjs=appjs)
        self.assertEqual(rc, 1, log)
        self.assertIn("回落", log)

    def test_manifest_ahead_of_build_rejected(self):
        # 清单领先于构建 = 仓库回归（旧构建配新清单）
        vn, vc = self._gradle_versions()
        ahead = self._manifest_for("9.9.9", 99900, "2026-11-30T09:00:00Z")
        rc, log = self.run_gate(manifest=ahead)
        self.assertEqual(rc, 1, log)
        self.assertIn("清单领先于构建", log)

    def test_mid_release_state_warns_not_fails(self):
        # bump → dist 窗口期：build 与 appjs 同步 bump、清单尚待更新 → 警告不拒
        vn, vc = self._gradle_versions()
        parts = vn.split(".")
        next_vn = "%s.%s.%d" % (parts[0], parts[1], int(parts[2]) + 1)
        gradle = self._gradle_for(next_vn, vc + 100)
        appjs = self._appjs_for(next_vn, vc + 100, "2026-11-30")
        older = self._manifest_for(vn, vc, "2026-11-30T04:14:07Z")
        rc, log = self.run_gate(appjs=appjs, manifest=older, gradle=gradle)
        self.assertEqual(rc, 0, log)
        self.assertIn("发布中状态", log)

    def test_expect_version_ready_passes(self):
        # 发布轮：目标版本就绪（build 与 appjs 均已 bump）→ 通过
        vn, vc = self._gradle_versions()
        parts = vn.split(".")
        next_vn = "%s.%s.%d" % (parts[0], parts[1], int(parts[2]) + 1)
        gradle = self._gradle_for(next_vn, vc + 100)
        appjs = self._appjs_for(next_vn, vc + 100, "2026-11-30")
        rc, log = self.run_gate(appjs=appjs, gradle=gradle, expect=next_vn)
        self.assertEqual(rc, 0, log)
        self.assertIn("目标版本 v%s 就绪" % next_vn, log)

    def test_future_date_rejected(self):
        vn, vc = self._gradle_versions()
        appjs = self._appjs_for(vn, vc, "2099-01-01")
        rc, log = self.run_gate(appjs=appjs)
        self.assertEqual(rc, 1, log)
        self.assertIn("面向未来", log)

    def test_expect_version_not_ready_rejected(self):
        vn, vc = self._gradle_versions()
        rc, log = self.run_gate(expect="9.9.9")
        self.assertEqual(rc, 1, log)
        self.assertIn("目标版本", log)


class TestWorkflowPurgeVerifyOnIdempotentSkip(unittest.TestCase):
    """run 46269840351 事故回归：幂等路径（gen.skipped=true）不得跳过 CDN purge 与线上核验。

    事故形态（2026-11-29）：v8.1.3 清单先手工提交（e8300b6）→ dispatch
    重跑命中陈旧守卫幂等 SKIP（gen.skipped=true）→ purge 与线上核验的
    if 条件均含 skipped != 'true' → 双双跳过 → gcore/testingcf 边缘缓存
    留存 v8.1.2 旧清单（用户实锤：推送 8.1.3 但 CDN 记录是之前的）。

    契约对象：docs/ci-workflows/update-manifest.yml（部署源·当前 PAT 可
    推送）；.github/workflows/* 需 workflow scope 令牌或网页端部署，
    暂存分支 ci/workflow-hardening 保持等价改动。
    """

    WF = os.path.join(ROOT, "docs", "ci-workflows", "update-manifest.yml")

    @classmethod
    def setUpClass(cls):
        with open(cls.WF, encoding="utf-8") as f:
            cls.text = f.read()
        cls.blocks = {}
        for block in re.split(r"\n(?=      - name: )", cls.text):
            m = re.match(r"      - name: (.+)", block)
            if m:
                cls.blocks[m.group(1).strip()] = block

    def _step(self, key):
        for name, block in self.blocks.items():
            if key in name:
                return block
        self.fail("工作流缺少步骤：%s" % key)

    def _if_line(self, block):
        m = re.search(r"^        if: (.+)$", block, re.M)
        return m.group(1).strip() if m else ""

    def test_purge_runs_on_idempotent_skip(self):
        cond = self._if_line(self._step("Purge"))
        self.assertIn("COMMITTED == 'true'", cond)
        self.assertIn("steps.gen.outputs.skipped == 'true'", cond,
                      "幂等路径（清单已在库）必须触发 purge——run 46269840351 事故回归")
        self.assertNotIn("skipped != 'true'", cond,
                         "purge 不得被幂等 SKIP 排除（清单已在库恰是 CDN 可能滞后的场景）")

    def test_purge_reports_provider_reality(self):
        # 「四接入点共享生效」为不实口径：purge 响应 providers 仅 CF/FY；
        # gcore/testingcf 不支持程序化 purge（s-maxage=43200 ≤ 12h 自然回源）
        block = self._step("Purge")
        self.assertNotIn("四接入点共享生效", block)
        self.assertIn("gcore/testingcf", block)

    def test_verify_runs_on_idempotent_skip(self):
        cond = self._if_line(self._step("线上核验"))
        self.assertNotIn("skipped != 'true'", cond,
                         "线上核验不得被幂等 SKIP 排除——它是唯一如实报告各源新鲜度的闸")
        self.assertIn("prerelease != 'true'", cond)

    def test_verify_has_repo_manifest_fallback(self):
        # skip 路径 /tmp/latest.json 未写出（exit 3 早于 --out 写盘）
        # ——必须有仓库清单回退，否则核验步骤读到空基准
        block = self._step("线上核验")
        self.assertIn("cp update/latest.json /tmp/latest.json", block)


if __name__ == "__main__":
    unittest.main(verbosity=2)
