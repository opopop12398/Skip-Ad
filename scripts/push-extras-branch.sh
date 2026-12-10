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
# v2.1.23 事故铁律（用户实锤「字体管理下载字体全部失败」根因）：孤儿分支每次
# 全量重建——某轮以 --skip-fonts（且 fonts-dist 因沙箱重置缺失）重建推送后，
# fonts/ 目录整体从双远端消失，五款字体全 404（v2.1.21 上线 → 2881659 丢失）。
# 修正：--skip-fonts 语义收紧为「字体文件已在远端分支且本地核验在位」的快速
# 通道；fonts-dist 缺失时一律拒绝发布（先恢复 fonts-dist 再跑——恢复配方：
# git fetch gitee 17e8f61 → git cat-file blob 提取五件 + LICENSE×2 + README）。
# v2.1.26：目录扩容 7→17 款（FontCatalog 钉死清单——七分类黑体/圆体/宋体/
# 楷体/手写/标题/特色；任何一款缺位 = 该款字体 APK 内 404，全量核验）。
FONTS_REQUIRED="SourceHanSans-CN.ttf LXGWNeoXiHei.ttf SourceHanSerifCN-Bold.ttf HuiwenMingchao-Improved.ttf LXGWWenKaiLite-Regular.ttf SmileySans-Oblique.ttf SourceHanSansCN-Heavy.otf ZhuqueFangsong-Regular.ttf ZCOOLXiaoWei-Regular.ttf LXGW975YuanSC-400W.ttf MaShanZheng-Regular.ttf LongCang-Regular.ttf ZhiMangXing-Regular.ttf LiuJianMaoCao-Regular.ttf ZCOOLQingKeHuangYou-Regular.ttf ZCOOLKuaiLe-Regular.ttf FusionPixel-12px.ttf LICENSE-CC0.txt LICENSE-OFL.txt README.md"
if [ -z "$SKIP_FONTS" ]; then
  for f in $FONTS_REQUIRED; do
    [ -f "$FONTS_DIST/fonts/$f" ] || { echo "✗ 字体缺失：fonts-dist/fonts/$f" >&2; exit 3; }
  done
else
  # --skip-fonts 快速通道仍要求本地五件在位（防「跳过扫描」被误用成「跳过携带」）
  for f in $FONTS_REQUIRED; do
    [ -f "$FONTS_DIST/fonts/$f" ] || { echo "✗ --skip-fonts 但 fonts-dist/fonts/$f 缺失——extras 为全量重建孤儿分支，缺件即丢件（v2.1.23 事故根因）；先恢复 fonts-dist 再发布" >&2; exit 3; }
  done
  echo "▶ --skip-fonts：fonts-dist 八件在位，孤儿分支将携带 fonts/（快速通道仅跳过哈希复核）"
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
# v2.1.23 铁律：fonts 无条件携带（入口闸已确保八件在位）——孤儿分支全量
# 重建，任何「条件性跳过」都是丢件事故的温床（2881659 教训）。
mkdir -p fonts replies
cp -r "$FONTS_DIST/fonts/." fonts/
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

# ── v2.1.28 Gitee release 附件同步（fonts-store 大字体根治通道）──
# >10MB 字体在 Gitee raw 匿名 403（login wall），FontCatalog 通道序以
# release 附件（releases/download/fonts-store/<file>）为首道。附件与
# extras 分支同源同哈希——本节把 fonts-dist/fonts 的 ttf/otf 全量对账：
# 缺的补传（POST attach_files），多余的非目录件报警（人工核对，不自动删
# ——防误删）。RELEASE_ID 与 tag 名单见 FontCatalog.GiteeReleaseBase。
GITEE_RELEASE_ID="${GITEE_RELEASE_ID:-1429688}"
GITEE_RELEASE_TAG="fonts-store"
if [ -n "$SKIP_FONTS" ]; then
  echo "▶ --skip-fonts：跳过 release 附件对账（快速通道）"
else
  echo "▶ Gitee release（$GITEE_RELEASE_TAG · id=$GITEE_RELEASE_ID）附件对账 …"
  ATT_JSON="$(mktemp)"
  curl -sf --max-time 30 "https://gitee.com/api/v5/repos/zhao-zhao-lu123/skid-ad/releases/$GITEE_RELEASE_ID/attach_files?access_token=$TOKEN" -o "$ATT_JSON" \
    || { echo "⚠ release 附件清单拉取失败——跳过对账（不阻断主流程）" >&2; ATT_JSON=""; }
  if [ -n "$ATT_JSON" ]; then
    for f in "$FONTS_DIST"/fonts/*.ttf "$FONTS_DIST"/fonts/*.otf; do
      [ -f "$f" ] || continue
      BASE="$(basename "$f")"
      # 同名同大小即在位（字体 SHA 由 FontCatalog 钉死，extras 分支核验链覆盖）
      PRESENT="$(bun -e "
        try { const a = JSON.parse(require('fs').readFileSync(process.argv[1], 'utf8')); const sz = require('fs').statSync(process.argv[2]).size; console.log(a.some(x => x.name === process.argv[3] && x.size === sz) ? '1' : '0'); }
        catch (e) { console.log('0'); }
      " "$ATT_JSON" "$f" "$BASE" 2>/dev/null || echo 0)"
      if [ "$PRESENT" = "1" ]; then
        echo "  · $BASE 在位"
      else
        echo "  ↑ 补传 $BASE …"
        curl -s -X POST --max-time 300 "https://gitee.com/api/v5/repos/zhao-zhao-lu123/skid-ad/releases/$GITEE_RELEASE_ID/attach_files" \
          -F "access_token=$TOKEN" -F "file=@$f" | head -c 200; echo
      fi
    done
    rm -f "$ATT_JSON"
  fi
fi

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
CODE="$(curl -s -o /dev/null -w '%{http_code}' -L --max-time 30 -r 0-0 'https://gitee.com/zhao-zhao-lu123/skid-ad/raw/extras/fonts/SmileySans-Oblique.ttf' || echo 000)"
if [ "$CODE" = "206" ] || [ "$CODE" = "200" ]; then
  echo "OK: Gitee 字体通道（HTTP $CODE · Range 探测）"
else
  echo "⚠ Gitee 字体通道异常（HTTP $CODE）" >&2
  FAIL=1
fi
# v2.1.23：GitHub raw 兜底通道字体探活（双远端都要在位——FontStore 兜底源）
CODE="$(curl -s -o /dev/null -w '%{http_code}' -L --max-time 30 -r 0-0 'https://raw.githubusercontent.com/xiaobaiba999/Skip-Ad/extras/fonts/SmileySans-Oblique.ttf' || echo 000)"
if [ "$CODE" = "206" ] || [ "$CODE" = "200" ]; then
  echo "OK: GitHub 字体通道（HTTP $CODE · Range 探测）"
else
  echo "⚠ GitHub 字体通道异常（HTTP $CODE）" >&2
  FAIL=1
fi
# v2.1.28：Gitee release 附件通道探活（大字体首道——匿名全量 + SHA 闸上游）
CODE="$(curl -s -o /dev/null -w '%{http_code} %{size_download}' -L --max-time 90 'https://gitee.com/zhao-zhao-lu123/skid-ad/releases/download/fonts-store/LXGWWenKaiLite-Regular.ttf' || echo '000 0')"
if [ "${CODE%% *}" = "200" ] && [ "${CODE##* }" = "13949472" ]; then
  echo "OK: Gitee release 字体通道（HTTP 200 · 全量 13949472B）"
else
  echo "⚠ Gitee release 字体通道异常（$CODE）" >&2
  FAIL=1
fi
exit "$FAIL"

