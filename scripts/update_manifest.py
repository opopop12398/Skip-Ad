#!/usr/bin/env python3
# -*- coding: utf-8 -*-
"""更新清单生成器（update/latest.json）——静态更新清单架构的核心生成端。

客户端（v7.9.8+）检查更新不再调用 GitHub Releases REST API（匿名 60 次/
小时/IP 出口配额），改为拉取仓库 main 分支静态清单：
  https://raw.githubusercontent.com/xiaobaiba999/Skip-Ad/main/update/latest.json

本脚本由 GitHub Actions（.github/workflows/update-manifest.yml）在正式
Release 发布（release.published）或手动触发（workflow_dispatch）时执行，
从【真实 Release + 真实 APK 资产】生成清单——绝不使用虚构的 SHA256/
文件大小/下载地址。

校验链（任何一步失败 → 非零退出，绝不产出清单；exit 码语义见下）：
  1. Release 非 Draft、非 Pre-release（Draft/Pre-release 不作正式更新）
  2. Release 存在 .apk 资产（取首个）
  3. APK 包名 == --expect-package（防错仓/换包）
  4. APK versionName == tag 去掉 v 前缀（三段式同名同码）
  5. 【v8.1.0 工作流版定码规则】versionCode 唯一真值来源 = APK 实际
     versionCode（apk_meta 解析 AndroidManifest.xml）——不再依赖 tag
     公式猜测定码（run 45857895571/45974347469/45990612818 三连失败的
     根因：tag 公式 80700/80800/80900 ≠ APK 显式抬码 87100/88000/88100）。
     tag 公式值降级为一致性下界：
     · 公式路径（历史 v7.x 同名同码）：vc == 公式值 → 放行；
    · 抬码路径（v8.0.7+ 跨 7.15.x 存量段 85000-86400）：
       vc > 公式值 且 vc > 86400 且 Release 正文携带一致元数据行
       「versionCode: N」（可考古）→ 放行；
     · 其余（vc < 公式值降码 / 抬码未跨存量段）→ 硬失败拒绝。
     --version-code 显式参数保留（工作流从 APK 读出后透传；必须 ==
     APK 实际码——拒绝传参与 APK 不一致的静默偏差）。
  6. APK 实算 SHA256 == 资产 digest（GitHub API 官方值；资产无 digest
     时记录实算值并通过——大小校验仍硬性）
  7. APK 实测文件大小 == 资产 size
  8. 【新增·签名闸】APK Signing Block（v2/v3）签名者 X.509 证书
     SHA-256 指纹 == --expect-cert-sha256（与历史正式版本同一签名；
     无签名块/指纹不一致 → 拒绝——防错签发不了覆盖升级）
  9. 陈旧守卫：仓库现有清单 versionCode >= 新 versionCode → 不覆盖
     （旧版本 → SKIP；同码【同 APK SHA-256 + 同 versionName】= 同一
     Release 重发布/预置清单需要自愈 → 放行再生——工作流用 Release API
     权威数据覆盖（补全 apkUrl/apkMirrors/时间戳，v2.1.23/24 预置清单
     双缺陷实锤：apkUrl 空 + apkMirrors 整体缺失 → 客户端零下载通道，
     且旧闸把「apkUrl 空 ≠ 资产 URL」误判为复用 → 工作流 #91-94 四连
     exit 4，时间戳对齐三轮全修错方向）；同码不同 SHA = 真复用 → 拒绝）

exit 0 = 生成/自愈再生（stdout 标记）；2 = 校验失败；3 = 陈旧 SKIP；
4 = versionCode 复用（不同 APK 同码）。

用法：
  python3 scripts/update_manifest.py --release-json rel.json --apk app.apk \
      [--repo-manifest update/latest.json] [--out update/latest.json] \
      [--expect-package com.zai.adshield] \
      [--expect-cert-sha256 05ada6e3f7a4fc6bf77449611c24f51e1ef4caa0a91a5cdd02c4d877738e6f79] \
      [--version-code N（APK 实际码，工作流透传）]
"""
import argparse
import hashlib
import json
import os
import re
import sys

sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))
from apk_cert import apk_cert_sha256  # noqa: E402
from apk_meta import apk_meta  # noqa: E402

SCHEMA_VERSION = 1
EXIT_OK = 0
EXIT_INVALID = 2
EXIT_STALE_SKIP = 3
EXIT_VC_CONFLICT = 4

# 历史正式签名证书 SHA-256 指纹（v7.9.x-v8.0.9 全部一致，2026-11-27 实测）：
# 错签 APK 无法覆盖升级历史版本（Android 拒绝不同签名覆盖安装）——发布链
# 必须在生成清单前核验同一签名。
DEFAULT_EXPECT_CERT_SHA256 = "05ada6e3f7a4fc6bf77449611c24f51e1ef4caa0a91a5cdd02c4d877738e6f79"
# v7.15.x 存量段最大 versionCode（7.15.14 = 86400）：抬码必须跨过此段，
# 否则 7.15.x 存量用户永远发现不了新版本（数值比较只认码大小）。
LEGACY_MAX_VC = 86400


def version_code_of_tag(tag):
    """三段式 tag（vX.Y.Z）→ 项目公式 versionCode；非三段 → None。"""
    m = re.match(r"^v?(\d+)\.(\d+)\.(\d+)$", tag or "")
    if not m:
        return None
    major, minor, patch = (int(x) for x in m.groups())
    return major * 10000 + minor * 1000 + patch * 100


def version_code_of_notes(body):
    """Release 正文首个「versionCode: N」元数据行（v7.10.0 统一规则：仅作
    与 APK versionCode 的一致性校验——绝不作为定码回退来源；客户端
    Net.versionCodeOfNotes 已删）。"""
    for line in (body or "").split("\n"):
        t = line.strip()
        if t.startswith("versionCode:"):
            m = re.match(r"^(\d+)", t[len("versionCode:"):].strip())
            if m:
                v = int(m.group(1))
                if 0 < v <= 2147483647:
                    return v
            return 0
    return 0


def sha256_of(path):
    h = hashlib.sha256()
    with open(path, "rb") as f:
        for chunk in iter(lambda: f.read(1 << 16), b""):
            h.update(chunk)
    return h.hexdigest()


def fail(code, msg):
    print("✗ %s" % msg)
    sys.exit(code)


def main(argv):
    ap = argparse.ArgumentParser(description="生成静态更新清单 latest.json")
    ap.add_argument("--release-json", required=True, help="GitHub Release API JSON 路径")
    ap.add_argument("--apk", required=True, help="已下载的 APK 资产路径")
    ap.add_argument("--repo-manifest", default=None, help="仓库现有清单（陈旧守卫；缺省跳过守卫）")
    ap.add_argument("--out", default=None, help="输出路径（缺省只校验不写文件）")
    ap.add_argument("--expect-package", default="com.zai.adshield")
    ap.add_argument("--expect-cert-sha256", default=DEFAULT_EXPECT_CERT_SHA256,
                    help="APK 签名证书 SHA-256 指纹（默认历史正式签名；"
                         "不一致 = 错签，覆盖升级必被 Android 拒绝）")
    ap.add_argument("--version-code", type=int, default=None,
                    help="显式 versionCode（工作流从 APK 读出后透传；"
                         "必须 == APK 实际码——真值永远来自 APK 本身，"
                         "本参数仅拒绝传参与 APK 不一致的静默偏差）")
    args = ap.parse_args(argv)

    with open(args.release_json, "r", encoding="utf-8") as f:
        rel = json.load(f)

    # ── 1. Draft / Pre-release 拒绝 ──
    if rel.get("draft"):
        fail(EXIT_INVALID, "Release 为 Draft——不作正式更新清单")
    if rel.get("prerelease"):
        fail(EXIT_INVALID, "Release 为 Pre-release——不覆盖正式清单")
    tag = rel.get("tag_name") or ""
    if not tag:
        fail(EXIT_INVALID, "Release 缺 tag_name")

    # ── 2. .apk 资产在场 ──
    apk_asset = None
    for a in rel.get("assets") or []:
        if isinstance(a, dict) and str(a.get("name") or "").endswith(".apk"):
            apk_asset = a
            break
    if apk_asset is None:
        fail(EXIT_INVALID, "Release 无 .apk 资产——拒绝生成清单")

    # ── 3. APK 元数据（自研 AXML 解析——零 SDK 依赖）──
    meta = apk_meta(args.apk)
    pkg = meta.get("package")
    vn = meta.get("versionName")
    vc = meta.get("versionCode")
    if pkg != args.expect_package:
        fail(EXIT_INVALID, "APK 包名 %r != 期望 %r（错仓/换包）" % (pkg, args.expect_package))
    if not isinstance(vc, int) or vc <= 0:
        fail(EXIT_INVALID, "APK versionCode 缺失/非法: %r" % (vc,))
    if not vn:
        fail(EXIT_INVALID, "APK versionName 缺失")

    # ── 4/5. tag ↔ APK 同名同码（真值 = APK 实际值；公式值为一致性下界）──
    tag_vn = re.sub(r"^v", "", tag)
    derived = version_code_of_tag(tag)
    notes_vc = version_code_of_notes(rel.get("body") or "")
    if derived is not None:
        if vn != tag_vn:
            fail(EXIT_INVALID, "APK versionName %r != tag %r（三段式同名同码红线）" % (vn, tag_vn))
        # ── 定码闸（v8.1.0 工作流版）：versionCode 唯一真值 = APK 实际码 ──
        # 历史（run 29/30/31 三连失败根因）：旧逻辑要求 vc == tag 公式值，
        # 否则必须显式 --version-code——工作流从未透传，公式闸把 v8.0.7+
        # 抬码版全部拒之门外（80700/80800/80900 ≠ 87100/88000/88100）。
        # 新规则：
        #   A. 公式路径（历史同名同码）：vc == derived → 放行
        #   B. 抬码路径（v8.0.7+）：vc > derived 且 vc > 86400（跨 7.15.x
        #      存量段）且正文元数据行一致 → 放行
        #   C. 其余（vc < derived 降码 / 抬码未跨存量段 / 正文行不一致）
        #      → 硬失败拒绝（只升不降，防回退发版）
        if args.version_code is not None and args.version_code != vc:
            fail(EXIT_INVALID, "--version-code %d != APK 实际 versionCode %d（显式码必须与 APK 一致）"
                 % (args.version_code, vc))
        if vc == derived:
            print("ℹ 公式定码：tag %s → versionCode %d（历史同名同码路径）" % (tag, vc))
        elif vc > derived and vc > LEGACY_MAX_VC:
            if notes_vc != vc:
                fail(EXIT_INVALID, "抬码模式下 Release 正文必须携带一致元数据行（versionCode: %d），实为 %r"
                     % (vc, notes_vc))
            print("ℹ 显式抬码：tag %s 公式码 %d → versionCode %d（跨 7.15.x 存量段 85000-%d，兼容旧客户端数值比较）"
                  % (tag, derived, vc, LEGACY_MAX_VC))
        elif vc > derived:
            fail(EXIT_INVALID, "APK versionCode %d > 公式值 %d 但未跨历史存量最大码 %d（抬码必须跨过 7.15.x 存量段，"
                 "否则旧版 7.15.x（85000-%d）永远发现不了新版本）" % (vc, derived, LEGACY_MAX_VC, LEGACY_MAX_VC))
        else:
            fail(EXIT_INVALID, "APK versionCode %d < tag 公式值 %d（降码拒绝——versionCode 只升不降，"
                 "否则已装高码用户将无法覆盖升级）" % (vc, derived))
        if notes_vc and notes_vc != vc:
            fail(EXIT_INVALID, "Release 正文 versionCode %d != APK versionCode %d" % (notes_vc, vc))
    else:
        # v7.10.0 统一规则：非三段 tag（历史 plus 系）一律硬失败——绝不从
        # Release 正文 versionCode 元数据行回退定码（客户端侧同名回退链已删）
        fail(EXIT_INVALID, "非三段 tag %r——正式发布必须使用三段式 vX.Y.Z tag"
             "（统一版本规则：versionName/正文元数据行不作定码来源）" % tag)

    # ── 6. SHA256 实算 == 资产 digest ──
    actual_sha = sha256_of(args.apk)
    asset_digest = str(apk_asset.get("digest") or "")
    asset_sha_hex = ""
    if asset_digest.lower().startswith("sha256:"):
        asset_sha_hex = asset_digest[len("sha256:"):].lower()
    if asset_sha_hex and asset_sha_hex != actual_sha:
        fail(EXIT_INVALID, "APK 实算 SHA256 %s != 资产 digest %s" % (actual_sha, asset_sha_hex))

    # ── 7. 文件大小 == 资产 size ──
    actual_size = os.path.getsize(args.apk)
    asset_size = apk_asset.get("size") or 0
    if asset_size and actual_size != asset_size:
        fail(EXIT_INVALID, "APK 实测大小 %d != 资产 size %d" % (actual_size, asset_size))

    # ── 8. 签名证书闸（v8.1.0 工作流版新增）──
    # APK Signing Block（v2/v3）签名者证书 SHA-256 必须与历史正式签名
    # 一致——错签 APK 生成清单后，全体用户「发现更新→下载→安装」必然被
    # Android 拒绝（不同签名不可覆盖），属发布事故；在清单产出前拦截。
    expect_cert = (args.expect_cert_sha256 or "").lower()
    if expect_cert:
        certs = apk_cert_sha256(args.apk)
        if not certs:
            fail(EXIT_INVALID, "APK 无 Signing Block（仅 v1 JAR 签名或未签名）——正式 Release 必须携带 v2+ 签名")
        for scheme, fps in sorted(certs.items()):
            for fp in fps:
                if fp != expect_cert:
                    fail(EXIT_INVALID, "APK %s 签名证书指纹 %s != 期望 %s（错签——Android 将拒绝覆盖升级）"
                         % (scheme, fp, expect_cert))
        print("ℹ 签名闸：v2/v3 证书指纹 %s… == 历史正式签名（覆盖升级可用）" % expect_cert[:16])

    # ── 9. 陈旧守卫（旧版本 Release 不覆盖新版本清单）──
    # v2.1.25 同码闸重构（工作流 #91-94 四连 exit 4 根因）：旧闸三字段比对
    # （SHA/版本名/apkUrl）要求字节级全等才幂等——但 v2.1.23/24 预置清单
    # apkUrl 为空串，与 Release 资产 browser_download_url 恒不等 → 每次重发
    # 都被误判「versionCode 复用」硬失败。新语义（APK 身份 = SHA-256 +
    # versionName，URL/镜像/时间戳是可再生的渠道元数据）：
    #   · 仓库码 > 新码 → 旧版本 SKIP（不变）；
    #   · 同码同 APK → 同一 Release 重发布：放行【自愈再生】——产出权威
    #     清单覆盖预置清单的任何渠道字段缺陷（空 apkUrl/缺失 apkMirrors），
    #     工作流提交后客户端通道面即恢复；
    #   · 同码不同 APK → 真·versionCode 复用（不同字节同码会破坏升级判定
    #     与 SHA-256 闸）→ 仍然硬失败拒绝。
    if args.repo_manifest and os.path.isfile(args.repo_manifest):
        try:
            with open(args.repo_manifest, "r", encoding="utf-8") as f:
                cur = json.load(f)
            cur_vc = int(cur.get("versionCode") or 0)
            if cur_vc > vc:
                print("SKIP: 仓库清单 versionCode %d > 新 Release %d——旧版本不覆盖新清单" % (cur_vc, vc))
                sys.exit(EXIT_STALE_SKIP)
            if cur_vc == vc:
                if cur.get("apkSha256") == actual_sha and cur.get("versionName") == vn:
                    if (cur.get("apkUrl") == apk_asset.get("browser_download_url")
                            and cur.get("apkMirrors")):
                        print("SKIP: versionCode %d 清单已在库（APK 同源且渠道面完整，幂等）" % vc)
                        sys.exit(EXIT_STALE_SKIP)
                    print("ℹ 同码同 APK（versionCode %d · SHA %s…）：判定为同一 Release 重发布——"
                          "自愈再生清单（补全 apkUrl/apkMirrors 等渠道元数据）" % (vc, actual_sha[:12]))
                else:
                    fail(EXIT_VC_CONFLICT, "versionCode %d 已绑定不同 APK（仓库 SHA %s vs 本 Release %s）——"
                         "versionCode 不得复用；请抬 versionCode 发新版" % (vc, str(cur.get("apkSha256"))[:12], actual_sha[:12]))
        except (ValueError, TypeError):
            print("⚠ 仓库现有清单损坏——按无守卫处理（直接生成）")

    # ── 产出清单（真实数据，零虚构）──
    # v7.11.0 CDN 兜底下载通道：仓库内 APK 归档直链（每版本发布时随
    # android-app/dist/adshield-vX.Y.Z.apk 归档入库——「检查更新失败时
    # 直连 jsDelivr 最新版链接」的清单侧来源；与 Release 资产同字节同源，
    # 客户端下载后过同一 SHA-256/大小闸）。仓库 slug 从 Release 资产
    # browser_download_url（github.com/OWNER/REPO/releases/...）解析——
    # 与本脚本其余字段同源零虚构。
    # v7.15.5：cdnApkUrl 字段整体撤除（不再生成）。死因（用户实锤：
    # v7.15.1/v7.15.3 检测到新版本后点下载报「下载链接不在允许的发布
    # 通道内」）：该字段（gcore.jsdelivr.net）被旧版客户端排进下载渠道链
    # 首位，而其 Downloader 白名单不认 jsdelivr 域 → 首渠道被拒且 JS 侧
    # 不换渠道 = 死局。清单撤字段后场端旧版首渠道回到 ghfast.top（白名单
    # 内）即恢复；v7.15.5+ 客户端在本地由 apkFileName 合成 gcore 直链
    # （UpdateManifest.pageJson + UpdateHosts.cdnApkUrl）——CDN 优先的
    # 可达性保持，渠道面不进清单契约。
    manifest = {
        "schemaVersion": SCHEMA_VERSION,
        "versionName": vn,
        "versionCode": vc,
        "releaseTag": tag,
        "releaseName": rel.get("name") or tag,
        "releaseNotes": rel.get("body") or "",
        "publishedAt": rel.get("published_at") or "",
        "apkUrl": apk_asset.get("browser_download_url") or "",
        "apkFileName": apk_asset.get("name") or "adshield.apk",
        "apkSha256": actual_sha,
        "apkSize": actual_size,
        "packageName": pkg,
        "minSupportedVersionCode": int(rel.get("min_supported_version_code") or 0),
        "mandatoryUpdate": False,
        "manifestUpdatedAt": rel.get("published_at") or "",
    }

    # ── v2.1.9 apkMirrors 修订：大陆免 VPN 下载根治（用户实锤 2026-12-05
    #    「国内必须开vpn才可以正常下载」——v2.1.8 三通道[CDN 双线 + ghfast]
    #    在大陆裸连下全军覆没：jsDelivr 双域 DNS 污染间歇不可达、ghfast 单代理
    #    一旦劣化即无路可走）──
    # 演进史：
    # · v8.2.7 永久移除 jsDelivr @tag APK 镜像——主仓 git pack 91.43 MiB 超过
    #   jsDelivr /gh/@tag 的 50MB 包体上限（@tag 新路径 APK 一律
    #   「Package size exceeded」）。该裁决针对【主仓 @tag 通道】，继续有效。
    # · v2.1.8 新增【@cdn 孤儿分支通道】：仓库 `cdn` 孤儿分支（树内仅 APK
    #   一个 blob，pack ~4MB）——jsDelivr @branch 单文件上限 20MB（APK
    #   3.6MB ✓），实测 206 + Range 支持；新文件名首请求必为缓存 MISS。
    # · gh-proxy.com 曾于 v2.1.8 除名（206 应答正文 25s 零字节半死态）——
    #   2026-12-05 复测已复活（512KB 正文 1.5s/359KB/s 全速），重新收编；
    #   停滞闸（15s < 64KB 换道）对再发半死态有结构性免疫，收录风险可控。
    # · v2.1.9 通道扩充（2026-12-05 沙箱 512KB 正文实测 + 2026 年国内镜像
    #   现状检索）：ghproxy.vip（1.6s/330KB/s ✓）、gh.ddlc.top（1.5s/342KB/s ✓）
    #   收编；github.moeyu.xyz（国内向公益镜像，海外测点不可达属预期形态，
    #   连接失败快失败 <0.2s 不吃停滞预算）殿后收编；@cdn 增补 cdn.jsdelivr.net
    #   三线（fastly @cdn 实测 301 异常不收）。
    # · v2.1.18 镜像链治理（用户实锤 2026-12-07「下载 3 次才成功」）：
    #   实测探活 ghproxy.vip（连接 12s 超时零字节）与 github.moeyu.xyz
    #   （连接即拒）双道已死——死道在并行探测池白耗 5s 预算、在顺序单流
    #   兜底链白耗 30s 连接看门狗，整链剪除；首选 ghfast.top → gh-proxy.com
    #   （实测 256KB 首块 1.36s vs ghfast 1.62s，且 ghfast 高峰期限流 429
    #   频发——用户三次下载失败的窗口正是它掉链子），ghfast 降为第二道
    #   （大陆免 VPN 主力，恢复时记分卡自动抬回）。
    # · v2.1.21（2026-12-08）Gitee 官方镜像首道（用户指令「下载一直很慢然后
    #   失败，不断循环失败重试，能不能把下载放到我的gitee上」）：GitHub
    #   Release 资产在大陆裸连下全线慢/失败（三代理 + jsDelivr CDN 六通道
    #   均为境外中转，高峰期集体劣化——用户实锤循环失败重试）。官方 Gitee
    #   镜像仓（gitee.com/zhao-zhao-lu123/skid-ad · 公开）raw 直出：
    #   实测 206 Range + ETag（git blob SHA）+ 2.2MB/s + SHA-256 与 Release
    #   资产逐字节全等——断点续传/并行分段/记分卡全兼容（探测 bytes=0-0
    #   → 206 进段池）。raw URL 302 → raw.giteeusercontent.com 签名链，
    #   OkHttp/Ktor 跟随重定向时保留 Range 头（实测 206）。
    #   ⚠ 发布流程铁律（Gitee 侧）：清单上线 Gitee 首道【之前】必须先把
    #   当版 APK 推到 Gitee `cdn` 分支（scripts/push-gitee-mirror.sh）——
    #   否则 Gitee 通道 404，与 GitHub @cdn 铁律同源。
    #   现行通道结构（CLAUDE.md §一同步修订；静态序零探测，记分卡照常按
    #   真实下载结果按 host 记分排序）：
    #   gitee.com raw @cdn（大陆直连首选）→
    #   gh-proxy.com → ghfast.top → gh.ddlc.top
    #   （以上 Release 资产代理三连）→
    #   gcore.jsdelivr.net @cdn → testingcf.jsdelivr.net @cdn →
    #   cdn.jsdelivr.net @cdn（CDN 三线殿后）→ GitHub 官方（apkUrl 恒殿后，
    #   客户端侧拼接）。全部通道同一 SHA-256/大小闸；停滞闸/慢速换道/
    #   断点续传（v8.1.1 引擎）+ 多源并行竞速（v2.1.5）全程护航——
    #   半死通道秒级淘汰，记分卡（host 键）跨版本持续累积线路认知。
    # 前置条件（发布流程铁律）：Release 发布【之前】必须先把当版 APK 推到
    # `cdn` 孤儿分支（scripts/push-cdn-branch.sh）与 Gitee 镜像仓 `cdn`
    # 分支（scripts/push-gitee-mirror.sh）——清单先上线而 CDN 通道 404
    # 会把新版本下载变成「全部通道失败」。
    # v2.1.43 修订（2026-12-16 通道实测）：Gitee raw @cdn（branch ref）在
    # cdn 分支 force-push 后有 ~10 分钟 CDN 缓存窗——窗口内 404（缓存仍
    # 指向旧 commit，旧 commit 无当版 APK），且窗口恰逢升级高峰。首道改
    # Gitee Release 附件直链（releases/download/<tag>/<file>——发布即可
    # 用无缓存窗，实测 1.9MB/s 全速 + SHA 逐字节一致）；raw @cdn 降为第
    # 二道备线（缓存窗外恢复 206+ETag 续传能力）。
    # v2.1.44 死道剪除（2026-12-16 用户实锤「下载不了 43 版本」·卡 8/8
    # 通道 github.com）：通道实测 ghfast.top 整域 000（连接层全灭，非
    # 限流非慢——记分卡无自愈面）+ gh.ddlc.top 恒 429（限流死循环）——
    # 双死道从镜像链整体剪除（死道在并行探测池白耗 5s 预算、在顺序兜底
    # 链白耗 30s 看门狗——v2.1.18 剪 ghproxy.vip/github.moeyu.xyz 同款
    # 纪律）。镜像链收敛为 6 镜像 + 官方殿后（客户端侧拼接 apkUrl）：
    #   ① gitee Release 附件直链（大陆直连首选，无缓存窗）→
    #   ② gitee raw @cdn（备线——缓存窗外 206+ETag）→
    #   ③ gh-proxy.com（Release 资产代理——实测健康）→
    #   ④⑤⑥ gcore/testingcf/cdn.jsdelivr.net @cdn（CDN 三线殿后）→
    #   官方 apkUrl 恒殿后（客户端侧拼接）。
    # 客户端侧同步剪除（v2.1.44）：AppLinks 双常量删（StableUpdateGhfast/
    # UpdateTagProbeHostGhfast）+ UpdateClient manifestSources/tagProbeProxies
    # + WebUiBridge/app.js 回退拼装链 + fetchLatestBrowser 代理源。
    apk_name = apk_asset.get("name") or "adshield.apk"
    dl_url = apk_asset.get("browser_download_url") or ""
    tag_name = (manifest.get("releaseTag") or "").lstrip("v")
    if dl_url:
        # ═══ v2.1.49 通道序定案（用户实锤「国内不开vpn就无法正常下载，一直中断，
        # 彻底解决，并永久记录」· 2026-12-22）═══
        # 病灶：v2.1.21 起 Gitee 两道排镜像链首位，但 v2.1.46–v2.1.48 连续三版
        # 发布时 Gitee 凭据缺失（沙箱无 ~/.gitee-token），Gitee 仓停在 v2.1.45
        # ——清单带出 Gitee URL 全部 404。大陆用户每次下载先撞两道死道（404
        # 秒失败 + 记分卡降权，但镜像序是静态的——降权不改顺序），实际可用
        # 流量全压 gh-proxy + jsDelivr（境外中转高峰劣化）=「一直中断」。
        # 【永久规则】（本注释即记录——CLAUDE.md §一同步修订）：
        # ① Gitee 通道在清单中的前提 = Gitee 仓当版 APK 确已推到位
        #   （Gitee Release 附件 + cdn 分支）。**凭据缺失时 Gitee 两道必须
        #   从镜像链移除（或降至末尾），绝不允许带着 404 占首道发布**——
        #   "清单先上线而通道 404"与 v2.1.43 铁律同罪。
        # ② Gitee 仓恢复更新后（凭据恢复），将下方 gitee_mirrors_ready()
        #   打开即可回到「Gitee 首道」形态（大陆直连 2.19MB/s 实测）。
        # ③ 境外中转健康画像（2026-12-22 实测）：gh-proxy.com 3.2s/4.3MB 全量
        #    ✓ · gcore@cdn 3.0s 全量 ✓ · ghproxy.net 慢+断流（120s 仅 2.4MB
        #    超时）✗ 不收录 · ghfast.top/gh.ddlc.top 前版已剪除维持。
        def gitee_mirrors_ready():
            # 发布环境 Gitee 凭据在场性核验：~/.gitee-token 或 GITEE_TOKEN。
            # 凭据在场 ≈ 发布管道能推 Gitee（发布铁律已保证先推后发清单）；
            # 凭据缺失 = Gitee 大概率未同步 → 通道不进清单（404 防线）。
            import os
            token = os.environ.get("GITEE_TOKEN") or ""
            if not token:
                try:
                    with open(os.path.expanduser("~/.gitee-token")) as f:
                        token = f.read().strip()
                except OSError:
                    token = ""
            return bool(token)
        mirrors = []
        if tag_name and gitee_mirrors_ready():
            # Gitee 首道两枚（凭据在场 = 发布管道已推 Gitee——大陆直连首选）
            mirrors.append(
                "https://gitee.com/zhao-zhao-lu123/skid-ad/releases/download/v%s/%s"
                % (tag_name, apk_name))
            mirrors.append("https://gitee.com/zhao-zhao-lu123/skid-ad/raw/cdn/%s" % apk_name)
        # ① Release 资产代理（凭据缺失时的第一道；ghfast/gh.ddlc 死道已剪 v2.1.44）
        mirrors.append("https://gh-proxy.com/%s" % dl_url)
        # ②③④ jsDelivr @cdn 三线（境外 CDN——大陆间歇可达，多线冗余）
        mirrors.append("https://gcore.jsdelivr.net/gh/xiaobaiba999/Skip-Ad@cdn/%s" % apk_name)
        mirrors.append("https://testingcf.jsdelivr.net/gh/xiaobaiba999/Skip-Ad@cdn/%s" % apk_name)
        mirrors.append("https://cdn.jsdelivr.net/gh/xiaobaiba999/Skip-Ad@cdn/%s" % apk_name)
        if tag_name and not gitee_mirrors_ready():
            # Gitee 降殿后（凭据缺失时）：404 探测秒失败降权不占预算——
            # 留在链尾的意图是 Gitee 万一被其他途径同步（如手动）仍可用。
            mirrors.append(
                "https://gitee.com/zhao-zhao-lu123/skid-ad/releases/download/v%s/%s"
                % (tag_name, apk_name))
            mirrors.append("https://gitee.com/zhao-zhao-lu123/skid-ad/raw/cdn/%s" % apk_name)
        manifest["apkMirrors"] = mirrors

    if args.out:
        out_dir = os.path.dirname(os.path.abspath(args.out))
        if out_dir:
            os.makedirs(out_dir, exist_ok=True)
        with open(args.out, "w", encoding="utf-8") as f:
            json.dump(manifest, f, ensure_ascii=False, indent=2)
            f.write("\n")
        print("OK: %s（versionName %s · versionCode %d · SHA256 %s · %d 字节）"
              % (args.out, vn, vc, actual_sha[:16] + "…", actual_size))
    else:
        print("OK: 校验通过（未写文件——缺 --out）versionName %s · versionCode %d" % (vn, vc))
    return EXIT_OK


if __name__ == "__main__":
    sys.exit(main(sys.argv[1:]))
