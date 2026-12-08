#!/usr/bin/env bash
# push-cdn-branch.sh — 把当版 APK 推到 `cdn` 孤儿分支（v2.1.8 下载加速通道）
# ═══════════════════════════════════════════════════════════════════════
# 用法：scripts/push-cdn-branch.sh <apk路径>   （如 android-app/dist/adshield-v2.1.8.apk）
#
# 背景（CLAUDE.md §一 / scripts/update_manifest.py v2.1.8 修订）：
#   · jsDelivr @tag APK 通道因主仓 git pack 91MB 超 50MB 上限永久死亡（v8.2.7 裁决）；
#   · 本通道用 `cdn` 孤儿分支绕开：树内仅当版 APK（无主仓历史），pack ~4MB；
#   · jsDelivr @branch 逐文件 API 路径单文件上限 20MB（APK ~3.6MB ✓），
#     2026-12-06 实测 gcore/testingcf 均 206 + Range 支持；
#   · 每版 APK 文件名不同 → 新 URL 首请求缓存 MISS，无 12h 陈旧缓存风险。
#
# 发布流程铁律：本脚本必须在 Release 发布【之前】运行——清单先上线而 CDN
# 通道 404 = 新版本「全部通道失败」。工作流 update-manifest 生成的
# apkMirrors 前两位即 gcore/testingcf @cdn 直链。
#
# 分支形态：孤儿 commit（--orphan，无父历史），树内仅 APK 一文件；
# 每版本整体替换（分支尖端始终只有当版 APK，历史不累积——pack 恒 ~4MB）。
set -euo pipefail

APK="$1"
if [ -z "$APK" ] || [ ! -f "$APK" ]; then
  echo "用法：$0 <apk路径>" >&2
  exit 2
fi

REPO_ROOT="$(cd "$(dirname "$0")/.." && pwd)"
cd "$REPO_ROOT"
WORK="$(mktemp -d)"
trap 'rm -rf "$WORK"' EXIT

git worktree add --detach "$WORK" origin/main -q
cd "$WORK"
git checkout --orphan cdn -q
git rm -rf -q . 2>/dev/null || true
cp "$REPO_ROOT/$APK" . 2>/dev/null || cp "$APK" .
git add "$(basename "$APK")"
git -c user.name="release-bot" -c user.email="release@local" commit -q -m "cdn: $(basename "$APK")（jsDelivr @cdn 孤儿分支通道——见 scripts/update_manifest.py v2.1.8 修订）"
# v2.1.21：PAT 凭据注入（git 协议封锁期 HTTP/1.1 通道——与 push-extras-branch.sh 同规约，凭据绝不入库/入 URL）
GH_CRED_FILE="$(mktemp)"
trap 'rm -f "$GH_CRED_FILE"' EXIT
GH_TOKEN_VAL="$(cat ~/.config/skip-ad/gh-token 2>/dev/null | tr -d '[:space:]' || true)"
if [ -n "$GH_TOKEN_VAL" ]; then
  printf 'https://xiaobaiba999:%s@github.com\n' "$GH_TOKEN_VAL" > "$GH_CRED_FILE"
  chmod 600 "$GH_CRED_FILE"
  git -c "credential.helper=store --file=$GH_CRED_FILE" -c "http.version=HTTP/1.1" push origin HEAD:cdn -f
else
  git push origin HEAD:cdn -f
fi
echo "OK: cdn 分支已更新 → $(basename "$APK")"
echo "通道：https://gcore.jsdelivr.net/gh/xiaobaiba999/Skip-Ad@cdn/$(basename "$APK")"
