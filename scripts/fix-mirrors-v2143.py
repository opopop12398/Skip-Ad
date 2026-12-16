#!/usr/bin/env python3
"""v2.1.43 下载链路修复（清单侧）：apkMirrors 首道从 gitee raw/cdn 改为
Gitee Release 附件直链。

根因（2026-12-16 通道实测）：
  · raw/cdn（branch ref）在 cdn 分支 force-push 后有 ~10 分钟 CDN 缓存窗
    ——窗口内 404（缓存仍指向旧 commit，旧 commit 无当版 APK）；
  · 每次发布都 force-push cdn 分支 → 每次发布都踩这个窗口，且窗口恰逢
    用户升级高峰；
  · Gitee Release 附件直链（releases/download/<tag>/<file>）无缓存问题
    ——发布即可用，实测 1.9MB/s 全速、SHA 逐字节一致（#1463951 实证）。

镜像序（新）：
  ① gitee Release 附件直链（大陆直连首选——稳定无缓存窗）
  ② gitee raw @cdn（缓存窗后恢复 206+ETag 续传能力，殿后备线）
  ③④⑤ gh-proxy / ghfast / gh.ddlc（GitHub Release 资产代理三连）
  ⑥⑦⑧ jsdelivr @cdn 三线（gcore/testingcf/cdn）
  官方 apkUrl 恒殿后（客户端侧拼接）。
"""
import json
import sys

FILES = [
    "/home/z/skip-ad-repo/update/latest.json",
    "/home/z/skip-ad-repo/dist/latest.json",
    "/home/z/skip-ad-repo/skip-ad-v8/update/latest.json",
]
OLD_FIRST = "https://gitee.com/zhao-zhao-lu123/skid-ad/raw/cdn/adshield-v2.1.43.apk"
NEW_FIRST = "https://gitee.com/zhao-zhao-lu123/skid-ad/releases/download/v2.1.43/adshield-v2.1.43.apk"

for path in FILES:
    with open(path, encoding="utf-8") as f:
        m = json.load(f)
    mirrors = m.get("apkMirrors", [])
    assert mirrors[0] == OLD_FIRST, f"{path}: 首道不是预期 raw/cdn——{mirrors[0]}"
    assert NEW_FIRST not in mirrors, f"{path}: 已含 Gitee Release 直链（防重复）"
    mirrors[0] = NEW_FIRST
    # 第二道补回 raw/cdn（备线——缓存窗外有 206+ETag）
    mirrors.insert(1, OLD_FIRST)
    m["apkMirrors"] = mirrors
    # 清单修订时间戳
    m["manifestUpdatedAt"] = "2026-12-16T15:30:00Z"
    with open(path, "w", encoding="utf-8") as f:
        json.dump(m, f, ensure_ascii=False, indent=2)
        f.write("\n")
    print(f"OK {path}")
    for i, u in enumerate(mirrors, 1):
        print(f"  {i}. {u}")
print("全部完成")
