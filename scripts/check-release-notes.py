#!/usr/bin/env python3
# -*- coding: utf-8 -*-
"""发布正文契约预检（Release Notes 裸行 versionCode 契约）——发布流程前置闸。

背景（v8.1.3 · Actions run 46265799933 实锤）：发布脚本以 update/latest.json
的 releaseNotes 作为 Release 正文；正文版本信息段误用列表符格式
（- versionCode: 88500）导致 update_manifest.py 抬码闸读到 0（实为 0）exit 2
——工作流在正文事后修正（PATCH 为裸行）之前已消费发布时刻快照失败。
同类格式偏差同时会破坏客户端 GitHub API 兜底通道（按 ^versionCode: N$ 裸行
提取 versionCode）。本脚本把同一契约【前置到创建 Release 之前】：

  1. releaseNotes 含裸行「versionCode: N」（strip 后以 versionCode: 开头
     ——复用 update_manifest.version_code_of_notes 同一解析，零漂移）；
  2. N == skip-ad-v8/build.gradle.kts 的 gkdVersionCode（真实版本配置，
     杜绝手填错码 / 清单忘改）；
  3. releaseTag == "v" + gkdVersionName（三段式同名同码）；
  4. releaseNotes 文本提及 versionName（弱校验）。

用法（创建 GitHub Release 之前必跑；发布脚本硬闸化）：
  python3 scripts/check-release-notes.py [--manifest update/latest.json] \
      [--gradle skip-ad-v8/build.gradle.kts]

exit 0 = 契约满足；1 = 违反（发布必须中止——先修清单正文再创建 Release）。
"""
import argparse
import json
import os
import re
import sys

HERE = os.path.dirname(os.path.abspath(__file__))
ROOT = os.path.dirname(HERE)
sys.path.insert(0, HERE)
from update_manifest import version_code_of_notes  # noqa: E402  同一解析，零漂移


def fail(msg):
    print("✗ %s" % msg)
    sys.exit(1)


def gradle_versions(path):
    """从 v8 构建配置解析真实版本（gkdVersionName / gkdVersionCode 唯一源）。"""
    try:
        with open(path, "r", encoding="utf-8") as f:
            text = f.read()
    except OSError as e:
        fail("无法读取构建配置 %s: %s" % (path, e))
    m1 = re.search(r'extra\["gkdVersionName"\]\s*=\s*"([^"]+)"', text)
    m2 = re.search(r'extra\["gkdVersionCode"\]\s*=\s*(\d+)', text)
    if not m1 or not m2:
        fail("无法从 %s 解析 gkdVersionName/gkdVersionCode（extra[...] 行被改动？）" % path)
    return m1.group(1), int(m2.group(1))


def main(argv):
    ap = argparse.ArgumentParser(description="Release 正文裸行 versionCode 契约预检")
    ap.add_argument("--manifest", default=os.path.join(ROOT, "update", "latest.json"),
                    help="发布清单（releaseNotes/releaseTag 来源）")
    ap.add_argument("--gradle", default=os.path.join(ROOT, "skip-ad-v8", "build.gradle.kts"),
                    help="v8 构建配置（真实版本唯一源）")
    args = ap.parse_args(argv)

    if not os.path.isfile(args.manifest):
        fail("清单不存在: %s" % args.manifest)
    try:
        with open(args.manifest, "r", encoding="utf-8") as f:
            m = json.load(f)
    except (OSError, ValueError) as e:
        fail("清单不可读/非法 JSON %s: %s" % (args.manifest, e))

    vn_cfg, vc_cfg = gradle_versions(args.gradle)

    tag = m.get("releaseTag") or ""
    if tag != "v" + vn_cfg:
        fail("releaseTag %r != v + 构建配置 versionName %r（清单与版本源不同步）"
             % (tag, vn_cfg))

    notes = m.get("releaseNotes") or ""
    if not notes.strip():
        fail("releaseNotes 为空——正式 Release 必须携带正文")

    line_vc = version_code_of_notes(notes)
    if line_vc != vc_cfg:
        actual = [l for l in notes.split("\n") if "versionCode" in l]
        fail("releaseNotes 未满足裸行契约「versionCode: %d」（解析得 %r）。"
             "正文含 versionCode 字样的行: %r —— 列表符（- versionCode:）/引用/"
             "缩进变体不被 update_manifest.py 抬码闸与客户端 API 兜底通道认可，"
             "必须为行首裸行（v8.1.1/v8.1.2 同款「## 版本信息」末尾格式）。"
             % (vc_cfg, line_vc, actual[:3]))

    if vn_cfg not in notes:
        fail("releaseNotes 未提及 versionName %r" % vn_cfg)

    print("OK: 正文契约满足——裸行 versionCode: %d == 构建配置 gkdVersionCode %d · "
          "releaseTag %s · versionName %s"
          % (line_vc, vc_cfg, tag, vn_cfg))
    return 0


if __name__ == "__main__":
    sys.exit(main(sys.argv[1:]))
