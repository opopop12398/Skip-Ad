#!/usr/bin/env python3
# -*- coding: utf-8 -*-
"""版本记录三方一致性发布闸——版本页记录与实际版本强制同源。

背景（v8.1.3 / v8.1.4 双发实锤 · 用户原话「版本界面，版本记录明显不对」）：
版本页的版本号取 appVer()（APK 实时值），而「版本记录」的日期/标题/功能
列表取 app.js 内置 CURRENT_RELEASE 硬编码对象——v8.1.3、v8.1.4 两版发布时
该对象均未随版本迭代，停留在 v8.1.2 文案（2026-11-28）：
  用户看到的 = v8.1.4（版本号·真） · 2026-11-28（日期·假） · v8.1.2 专项修复版（文案·假）
既有闸（check-appjs.sh）只断言 CURRENT_RELEASE 符号【在场】（防注释吞掉），
不断言其【内容与发布版本对应】——本闸补上这一层：

  三方核对（缺一即拒）：
    ① 构建版本   skip-ad-v8/build.gradle.kts   gkdVersionName / gkdVersionCode
    ② 页面记录   gkd-android assets/www/app.js CURRENT_RELEASE version/versionCode/date
       + appVer()/appCode() 浏览器回落值（同源防分叉）
    ③ 更新清单   update/latest.json            versionName / versionCode / releaseTag / publishedAt

  时间戳对应（用户强调项「推送更新时……每次都要确定时间戳，并确认记录是
  当前版本对应的版本记录，别搞混了」的机械执行）：
    - 清单与构建同版（发布完成态）→ CURRENT_RELEASE.date 必须等于清单
      publishedAt 的 UTC 日期（YYYY-MM-DD）——日期与版本不对应即拒；
    - 清单落后于构建（bump→dist 发布中状态）→ 警告不拒（dist 提交时更新清单）；
    - 清单领先于构建 → 拒（仓库回归：配旧构建新清单）。
    - date 面向未来 → 拒。

用法：
  python3 scripts/check-version-record.py                    # 常规（build ↔ appjs 硬闸 + 清单状态感知）
  python3 scripts/check-version-record.py --expect-version 8.1.5   # 发布轮（额外要求两处都已是目标版本）

exit 0 = 一致；1 = 违反（发布必须中止）。
"""
import argparse
import datetime
import json
import os
import re
import sys

HERE = os.path.dirname(os.path.abspath(__file__))
ROOT = os.path.dirname(HERE)

DEF_GRADLE = os.path.join(ROOT, "skip-ad-v8", "build.gradle.kts")
DEF_APPJS = os.path.join(ROOT, "skip-ad-v8", "gkd-android", "src", "main", "assets", "www", "app.js")
DEF_MANIFEST = os.path.join(ROOT, "update", "latest.json")


def fail(msg):
    print("✗ %s" % msg)
    sys.exit(1)


def read_text(path):
    try:
        with open(path, "r", encoding="utf-8") as f:
            return f.read()
    except OSError as e:
        fail("无法读取 %s: %s" % (path, e))


def parse_gradle(path):
    """v8 构建配置：gkdVersionName / gkdVersionCode（真实版本唯一源）。"""
    text = read_text(path)
    m1 = re.search(r'extra\["gkdVersionName"\]\s*=\s*"([^"]+)"', text)
    m2 = re.search(r'extra\["gkdVersionCode"\]\s*=\s*(\d+)', text)
    if not m1 or not m2:
        fail("无法从 %s 解析 gkdVersionName/gkdVersionCode（extra[...] 行被改动？）" % path)
    return m1.group(1), int(m2.group(1))


def parse_appjs(path):
    """页面记录：CURRENT_RELEASE 对象 + appVer/appCode 浏览器回落值。"""
    text = read_text(path)
    m = re.search(r"const CURRENT_RELEASE\s*=\s*\{", text)
    if not m:
        fail("%s 缺少 const CURRENT_RELEASE 声明（v7.6.1 死因类：被注释吞掉？）" % path)
    end = text.find("\n};", m.start())
    if end < 0:
        fail("%s CURRENT_RELEASE 对象未闭合" % path)
    block = text[m.start():end]

    def field_str(name):
        fm = re.search(r'\b%s\s*:\s*"([^"]*)"' % name, block)
        return fm.group(1) if fm else None

    fm = re.search(r"\bversionCode\s*:\s*(\d+)", block)
    version_code = int(fm.group(1)) if fm else None
    version = field_str("version")
    date = field_str("date")
    title = field_str("title")

    fx = re.search(r"features\s*:\s*\[", block)
    feats = []
    if fx:
        span = block[fx.end():block.find("]", fx.end())]
        feats = re.findall(r'^\s*"([^"]*)",?\s*$', span, re.M)

    av = re.search(r'function appVer\(\)[^\n]*?return "([^"]+)"', text)
    ac = re.search(r'function appCode\(\)[^\n]*?return "(\d+)"', text)
    return {
        "version": version,
        "versionCode": version_code,
        "date": date,
        "title": title,
        "features": feats,
        "fallbackVersion": av.group(1) if av else None,
        "fallbackCode": int(ac.group(1)) if ac else None,
    }


def ver_tuple(v):
    try:
        return tuple(int(x) for x in str(v).split("."))
    except ValueError:
        return None


def main(argv):
    ap = argparse.ArgumentParser(description="版本记录三方一致性发布闸（build · appjs · manifest）")
    ap.add_argument("--gradle", default=DEF_GRADLE)
    ap.add_argument("--appjs", default=DEF_APPJS)
    ap.add_argument("--manifest", default=DEF_MANIFEST)
    ap.add_argument("--expect-version", default=None, help="发布轮目标版本（x.y.z）——build 与 appjs 都必须已是该版本")
    args = ap.parse_args(argv)

    g_ver, g_code = parse_gradle(args.gradle)
    rec = parse_appjs(args.appjs)
    print("▶ 构建配置：v%s / %d" % (g_ver, g_code))
    print("▶ 页面记录：v%s / %s · %s · %s · 功能 %d 条" % (
        rec["version"], rec["versionCode"], rec["date"], (rec["title"] or "")[:24] + ("…" if rec["title"] and len(rec["title"]) > 24 else ""), len(rec["features"])))

    # ── 硬闸 1：build ↔ appjs 同名同码（v8.1.3/v8.1.4 事故的直接死因）──
    if rec["version"] != g_ver:
        fail("版本混版：build.gradle=%s 但 app.js CURRENT_RELEASE=%s——版本页将显示「%s 版本号 + %s 记录」（v8.1.3/v8.1.4 事故同类，先同步 CURRENT_RELEASE 再发布）"
             % (g_ver, rec["version"], g_ver, rec["version"]))
    print("  ✓ 构建版本与页面记录同名（v%s）" % g_ver)
    if rec["versionCode"] != g_code:
        fail("versionCode 混版：build.gradle=%d 但 app.js=%s" % (g_code, rec["versionCode"]))
    print("  ✓ versionCode 一致（%d）" % g_code)

    # 浏览器回落值同源（appVer/appCode 无桥回落——分叉即同一死因的预演）
    if rec["fallbackVersion"] != g_ver:
        fail("appVer() 浏览器回落=%s 与构建版本=%s 不一致（分叉形态：桥真回落假）" % (rec["fallbackVersion"], g_ver))
    if rec["fallbackCode"] != g_code:
        fail("appCode() 浏览器回落=%s 与构建 versionCode=%d 不一致" % (rec["fallbackCode"], g_code))
    print("  ✓ appVer/appCode 浏览器回落同源（v%s / %d）" % (g_ver, g_code))

    # ── 硬闸 2：记录形态完整 ──
    if not rec["title"]:
        fail("CURRENT_RELEASE.title 为空")
    if not (1 <= len(rec["features"]) <= 5):
        fail("CURRENT_RELEASE.features 应为 1-5 条，当前 %d 条" % len(rec["features"]))
    if not rec["date"] or not re.match(r"^\d{4}-\d{2}-\d{2}$", rec["date"]):
        fail("CURRENT_RELEASE.date 非法（应为 YYYY-MM-DD）：%r" % rec["date"])
    today = datetime.datetime.now(datetime.timezone.utc).date()
    if rec["date"] > str(today):
        fail("CURRENT_RELEASE.date=%s 面向未来（今日 UTC=%s）——日期与版本不对应" % (rec["date"], today))
    print("  ✓ 记录形态完整（标题 1 · 功能 %d 条 · 日期 %s ≤ 今日 UTC）" % (len(rec["features"]), rec["date"]))

    # ── 闸 3：清单状态感知（时间戳对应——用户强调项）──
    if os.path.isfile(args.manifest):
        try:
            with open(args.manifest, "r", encoding="utf-8") as f:
                mf = json.load(f)
        except (OSError, ValueError) as e:
            fail("清单不可读/非法 JSON %s: %s" % (args.manifest, e))
        m_ver = str(mf.get("versionName", ""))
        m_code = mf.get("versionCode", 0)
        m_tag = mf.get("releaseTag", "")
        m_pub = str(mf.get("publishedAt", ""))
        gt, mt = ver_tuple(g_ver), ver_tuple(m_ver)
        if gt is None or mt is None:
            fail("版本号非三段式：build=%r manifest=%r" % (g_ver, m_ver))
        # v2.1.0 版本号重启（CLAUDE.md §十八）：清单元数据状态一律 versionCode 优先
        # 判序——versionName 8.3.0 vs 2.1.0 的元组比较会误判「清单领先」
        # （重启线两侧字符串/元组序与码序不一致，与 app.js 码优先双轨制同规则）。
        manifest_ahead = (m_code > g_code) if m_code != g_code else (mt > gt)
        if manifest_ahead:
            fail("清单领先于构建：manifest=v%s(%d) > build=v%s(%d)——仓库回归（旧构建配新清单），先回正再发布" % (m_ver, m_code, g_ver, g_code))
        same_version = (m_code == g_code) if m_code != 0 and g_code != 0 else (mt == gt)
        if same_version:
            if m_code != g_code:
                fail("清单与构建同名不同码：manifest=%d build=%d" % (m_code, g_code))
            if m_ver != g_ver:
                fail("清单与构建同码不同名：manifest=v%s build=v%s（versionCode 重启线两侧唯一对应）" % (m_ver, g_ver))
            if m_tag != "v" + g_ver:
                fail("清单 releaseTag=%r != v%s" % (m_tag, g_ver))
            m_date = m_pub[:10]
            if rec["date"] != m_date:
                fail("时间戳与版本记录不对应：CURRENT_RELEASE.date=%s 但清单 publishedAt 日期=%s（版本 v%s）——记录日期必须来自本版清单时间戳" % (rec["date"], m_date, g_ver))
            print("  ✓ 发布完成态：清单 v%s/%d · releaseTag=%s · 记录日期 %s == 清单 publishedAt %s（时间戳与版本一一对应，无混版）"
                  % (m_ver, m_code, m_tag, rec["date"], m_pub))
        else:
            print("  ⚠ 发布中状态：清单 v%s(%d) 落后于构建 v%s(%d)——dist 提交时更新清单后本闸转为发布完成态核验" % (m_ver, m_code, g_ver, g_code))
    else:
        print("  ⚠ 无更新清单（%s）——仅执行 build ↔ appjs 双方核对" % args.manifest)

    # ── 闸 4：发布轮目标版本（可选）──
    if args.expect_version:
        ev = args.expect_version.lstrip("v")
        if g_ver != ev or rec["version"] != ev:
            fail("目标版本 v%s 未就绪：build=v%s · appjs=v%s（先完成 release bump 两处同步）" % (ev, g_ver, rec["version"]))
        print("  ✓ 目标版本 v%s 就绪（build 与 appjs 均已同步）" % ev)

    print("✅ 版本记录三方一致性通过（版本号 · versionCode · 时间戳与版本记录对应）")
    sys.exit(0)


if __name__ == "__main__":
    main(sys.argv[1:])
