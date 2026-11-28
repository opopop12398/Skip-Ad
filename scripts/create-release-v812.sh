#!/usr/bin/env bash
# v8.1.2 发布脚本（清单先于打 Tag 纪律版）
#
# 用法: GH_TOKEN=<token> bash scripts/create-release-v812.mjs.sh 2>/dev/null || node scripts/create-release-v812.mjs
# 本脚本由两段组成：本 shell 头仅为纪律说明；实际逻辑用 node 执行下方 JS。
# 纪律（v8.1.2 起新执行——修复 v8.1.0/v8.1.1 Tag 树清单陈旧问题）：
#
#   代码修改(feat 提交)
#     ↓
#   构建 APK（临时 tag 下构建获得干净 versionName）
#     ↓
#   写入 update/latest.json（v8.1.2/88400 + APK SHA-256/大小 + 六镜像）
#     ↓
#   dist 归档提交（manifest + android-app/dist/adshield-v8.1.2.apk）
#     ↓
#   【验证】本地 main 的 update/latest.json == 8.1.2/88400
#     ↓
#   push origin main
#     ↓
#   【验证】远端 raw @main 清单 == 8.1.2/88400（CDN 陈旧由多源合流兜底）
#     ↓
#   创建 Tag v8.1.2（指向 manifest 提交——Tag 树自含本版清单）
#     ↓
#   【验证】Tag 树内 update/latest.json == 8.1.2/88400（不可变键自包含）
#     ↓
#   push Tag → 创建 Release → 上传 APK
#     ↓
#   【验证】Release 资产 SHA-256 == edc1018f…（与清单一致）
#     ↓
#   kilo 仓清单同步（Legacy 清单同样指向 v8.1.2/88400）
#     ↓
#   【验证】所有主要更新源（@main 各域 / @tag / API / kilo）
#
# 任何一步验证失败立即终止——绝不带病发布。
set -euo pipefail
echo "本文件为可执行说明——实际逻辑见 scripts/create-release-v812.mjs"
exit 0
