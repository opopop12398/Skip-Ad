#!/usr/bin/env bash
# push-extras-branch.sh — extras 孤儿分支构建与双远端发布（v2.1.21）
# ══════════════════════════════════════════════════════════════════════════
# 用法：scripts/push-extras-branch.sh [--skip-fonts]
#   凭据：GITEE_TOKEN 环境变量或 ~/.gitee-token（Gitee）；
#         GitHub 走 origin 既有凭据（git 协议或失败时提示走 push-dbapi.py）。
#
# extras 分支内容（font/replies 数据面——与 cdn 分支（仅 APK）分离，
# 互不干扰：cdn 分支 pack 保持 ~4MB 不越 jsDelivr 50MB 上限）：
#   fonts/<五款免费字体>.ttf + fonts/LICENSE-* + fonts/README.md
#   replies/<device>.json（gen-replies-json.mjs 生成）
#
# 发布铁律（CLAUDE.md §四十八）：
#   · 每轮答复用户 Issue 后：gen-replies-json.mjs → 本脚本（--skip-fonts 可跳过字体扫描）；
#   · 客户端 FeedbackReplies 三级链依赖 Gitee extras 在线——分支必须先于
#     客户端版本发布之前就位（v2.1.21 发布前置步骤）。
#   · 字体目录（FontCatalog.kt）钉死的 SHA-256 与本分支字节必须一致——
#     换字体文件必须同步改目录与测试（fonts-dist/ 为唯一 staging，gitignore）。
set -euo pipefail

SKIP_FONTS=""
while [ $# -gt 0 ]; do
  case "$1" in
    --skip-fonts) SKIP_FONTS="1"; shift ;;
    *) echo "未知参数：$1" >&2; exit 2 ;;
  esac
done

REPO_ROOT="$(cd "$(dirname "$0")/.." && pwd)"
cd "$REPO_ROOT"
FONTS_DIST="$REPO_ROOT/fonts-dist"
EXTRAS_SRC="$FONTS_DIST/extras"

# ── 数据面就绪检查 ──
if [ ! -d "$EXTRAS_SRC/replies" ] || [ -z "$(ls -A "$EXTRAS_SRC/replies" 2>/dev/null)" ]; then
  echo "▶ replies/ 为空或缺失——先跑 scripts/gen-replies-json.mjs" >&2
  exit 3
fi
if [ -z "$SKIP_FONTS" ]; then
  for f in SourceHanSans-CN.ttf LXGWWenKaiLite-Regular.ttf SmileySans-Oblique.ttf LXGWNeoXiHei.ttf HuiwenMingchao-Improved.ttf; do
    [ -f "$FONTS_DIST/fonts/$f" ] || { echo "✗ 字体缺失：fonts-dist/fonts/$f" >&2; exit 3; }
  done
fi

# ── Gitee 凭据（仅经环境变量/仓库外文件注入，绝不入库）──
TOKEN="${GITEE_TOKEN:-}"
if [ -z "$TOKEN" ] && [ -f "$HOME/.gitee-token" ]; then
  TOKEN="$(tr -d '[:space:]' < "$HOME/.gitee-token")"
fi
if [ -z "$TOKEN" ]; then
  echo "✗ 缺 Gitee 凭据：设 GITEE_TOKEN 或写单行 token 到 ~/.gitee-token" >&2
  exit 2
fi
CRED_FILE="$(mktemp)"
GH_CRED_FILE="$(mktemp)"
GITEE_PUSH=()
GH_PUSH=()
trap 'rm -f "$CRED_FILE" "$GH_CRED_FILE"' EXIT
printf 'https://zhao-zhao-lu123:%s@gitee.com\n' "$TOKEN" > "$CRED_FILE"
chmod 600 "$CRED_FILE"
# GitHub PAT 凭据（§四十七 实证：origin 匿名 fetch 被 HTTP2 framing 封锁，
# PAT 认证通道 HTTP/1.1 可用——凭据经仓库外临时文件注入，绝不入库/入 URL）
GH_TOKEN="$(cat ~/.config/skip-ad/gh-token 2>/dev/null | tr -d '[:space:]' || true)"
if [ -n "$GH_TOKEN" ]; then
  printf 'https://xiaobaiba999:%s@github.com\n' "$GH_TOKEN" > "$GH_CRED_FILE"
  chmod 600 "$GH_CRED_FILE"
  GH_PUSH=(git -c "credential.helper=store --file=$GH_CRED_FILE" -c "http.version=HTTP/1.1" push origin)
fi
if git remote | grep -qx gitee; then
  GITEE_PUSH=(git -c "credential.helper=store --file=$CRED_FILE" push gitee)
else
  git remote add gitee "https://gitee.com/zhao-zhao-lu123/skid-ad.git"
  GITEE_PUSH=(git -c "credential.helper=store --file=$CRED_FILE" push gitee)
fi

# ── 孤儿分支构建（worktree 现场，不污染工作区）──
WORK="$(mktemp -d)"
trap 'rm -rf "$WORK" "$CRED_FILE" "$GH_CRED_FILE"' EXIT
git worktree add --detach "$WORK" HEAD -q
cd "$WORK"
git checkout --orphan extras-build -q
git rm -rf -q . 2>/dev/null || true
mkdir -p fonts replies
if [ -z "$SKIP_FONTS" ]; then
  cp -r "$FONTS_DIST/fonts/." fonts/
fi
cp -r "$EXTRAS_SRC/replies/." replies/
git add -A
git -c user.name="release-bot" -c user.email="release@local" commit -q -m "extras: fonts + replies 数据面（$(ls replies | wc -l) 设备回复文件）"
EXTRA_SHA="$(git rev-parse HEAD)"

echo "▶ 推送 extras → GitHub（origin · PAT HTTP/1.1 通道）…"
if [ ${#GH_PUSH[@]} -gt 0 ]; then
  "${GH_PUSH[@]}" -f HEAD:extras || echo "⚠ GitHub 直推失败——走 scripts/push-extras-dbapi.py（Git Data API 通道）" >&2
else
  echo "⚠ 缺 GitHub PAT（~/.config/skip-ad/gh-token）——跳过 GitHub 侧，走 scripts/push-extras-dbapi.py" >&2
fi

echo "▶ 推送 extras → Gitee …"
"${GITEE_PUSH[@]}" -f HEAD:extras

cd "$REPO_ROOT"
git worktree remove --force "$WORK" 2>/dev/null || true

# ── 匿名可达性核验（客户端首道 = Gitee）──
FAIL=0
PROBE_DEV="$(ls "$EXTRAS_SRC/replies" | head -1)"
for URL in \
  "https://gitee.com/zhao-zhao-lu123/skid-ad/raw/extras/replies/$PROBE_DEV" \
  "https://raw.githubusercontent.com/xiaobaiba999/Skip-Ad/extras/replies/$PROBE_DEV"; do
  CODE="$(curl -s -o /dev/null -w '%{http_code}' -L --max-time 20 "$URL" || echo 000)"
  if [ "$CODE" = "200" ]; then
    echo "OK: $URL（HTTP 200）"
  else
    echo "⚠ $URL（HTTP $CODE）——镜像同步延迟或推送失败" >&2
    FAIL=1
  fi
done
if [ -z "$SKIP_FONTS" ]; then
  CODE="$(curl -s -o /dev/null -w '%{http_code}' -L --max-time 30 -r 0-0 'https://gitee.com/zhao-zhao-lu123/skid-ad/raw/extras/fonts/SmileySans-Oblique.ttf' || echo 000)"
  if [ "$CODE" = "206" ] || [ "$CODE" = "200" ]; then
    echo "OK: Gitee 字体通道（HTTP $CODE · Range 探测）"
  else
    echo "⚠ Gitee 字体通道异常（HTTP $CODE）" >&2
    FAIL=1
  fi
fi
exit "$FAIL"
