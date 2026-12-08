#!/usr/bin/env bash
# push-gitee-mirror.sh — 同步 GitHub 主仓到 Gitee 官方镜像仓（v2.1.21 下载根治通道）
# ═══════════════════════════════════════════════════════════════════════
# 用法：scripts/push-gitee-mirror.sh [--apk <apk路径>]
#   凭据：GITEE_TOKEN 环境变量，或 token 文件（默认 ~/.gitee-token，仓库外——
#         绝不硬编码/入库；格式为单行纯 token 文本）。
#
# 背景（用户指令 2026-12-08「下载一直很慢然后失败，不断循环失败重试，
# 能不能把下载放到我的gitee上」）：
#   · GitHub Release 资产在大陆裸连下全线慢/失败（三代理 + jsDelivr 六通道
#     全境外中转，高峰期集体劣化——用户实锤循环失败重试）；
#   · Gitee 官方镜像仓（gitee.com/zhao-zhao-lu123/skid-ad · 公开）raw 直出：
#     2026-12-08 实测 206 Range + ETag（git blob SHA）+ 2.2MB/s + SHA-256 与
#     Release 资产逐字节全等——断点续传/并行分段/记分卡全兼容；
#   · raw URL 302 → raw.giteeusercontent.com 签名链，OkHttp/Ktor 跟随重定向
#     时保留 Range 头（实测 206）。
#
# 发布流程铁律（与 push-cdn-branch.sh 同源）：清单上线 Gitee 首道【之前】
# 必须先运行本脚本——清单 apkMirrors 首位即 Gitee raw @cdn 直链，APK 不在
# Gitee cdn 分支 = 新用户下载「全部通道失败」的镜像侧翻版。
#
# 同步内容：main 分支（源码 + update/latest.json 清单）+ cdn 分支（当版 APK
# 孤儿分支——与 GitHub cdn 分支同树）。镜像仓 main 与 GitHub main 逐提交
# 对应（SHA 可分叉——推送通道不同；以树内容为准）。
#
# ⚠ Gitee 私人令牌权限红线：令牌只经环境变量/仓库外文件注入本脚本，
#   绝不写入仓库文件 / 远程 URL / .git 配置 / 日志（与 GitHub PAT 同规约）。
set -euo pipefail

APK=""
while [ $# -gt 0 ]; do
  case "$1" in
    --apk) APK="$2"; shift 2 ;;
    *) echo "未知参数：$1" >&2; exit 2 ;;
  esac
done

REPO_ROOT="$(cd "$(dirname "$0")/.." && pwd)"
cd "$REPO_ROOT"

GITEE_REMOTE="https://gitee.com/zhao-zhao-lu123/skid-ad.git"
GITEE_OWNER="zhao-zhao-lu123"

# ── 凭据解析（env 优先，其次仓库外 token 文件；绝不入库）──
TOKEN="${GITEE_TOKEN:-}"
if [ -z "$TOKEN" ] && [ -f "$HOME/.gitee-token" ]; then
  TOKEN="$(tr -d '[:space:]' < "$HOME/.gitee-token")"
fi
if [ -z "$TOKEN" ]; then
  echo "✗ 缺 Gitee 凭据：设 GITEE_TOKEN 环境变量，或写单行 token 到 ~/.gitee-token（仓库外）" >&2
  exit 2
fi
CRED_FILE="$(mktemp)"
trap 'rm -f "$CRED_FILE"' EXIT
printf 'https://%s:%s@gitee.com\n' "$GITEE_OWNER" "$TOKEN" > "$CRED_FILE"
chmod 600 "$CRED_FILE"
PUSH_GITEE=(git -c "credential.helper=store --file=$CRED_FILE" push gitee)

# ── 远程在位（一次性配置；URL 不含凭据）──
if ! git remote | grep -qx gitee; then
  git remote add gitee "$GITEE_REMOTE"
fi

# ── 1. 同步 main（源码 + 清单）──
echo "▶ 同步 main → Gitee …"
git push -f gitee main:main 2>/dev/null || "${PUSH_GITEE[@]}" main:main

# ── 2. 同步 cdn（当版 APK 孤儿分支——GitHub cdn 为源；--apk 指定时现场重建）──
echo "▶ 同步 cdn → Gitee …"
if [ -n "$APK" ] && [ -f "$APK" ]; then
  # 现场重建孤儿分支（与 push-cdn-branch.sh 同形态——本地直推双远端）
  WORK="$(mktemp -d)"
  trap 'rm -rf "$WORK" "$CRED_FILE"' EXIT
  git worktree add --detach "$WORK" HEAD -q
  cd "$WORK"
  git checkout --orphan cdn-gitee -q
  git rm -rf -q . 2>/dev/null || true
  cp "$REPO_ROOT/$APK" . 2>/dev/null || cp "$APK" .
  git add "$(basename "$APK")"
  git -c user.name="release-bot" -c user.email="release@local" commit -q -m "cdn: $(basename "$APK")（Gitee 镜像 @cdn 通道）"
  git -c "credential.helper=store --file=$CRED_FILE" push -f gitee HEAD:cdn
  cd "$REPO_ROOT"
  git worktree remove --force "$WORK" 2>/dev/null || true
else
  # 从 GitHub origin 同步既有 cdn 分支（要求本地已 fetch 或 origin 可达）。
  # v2.1.21 险情加固（release-evidence-v2121 §四.10）：fetch 失败曾被静默吞掉，
  # 把陈旧 origin/cdn（旧版 APK）覆盖推到 Gitee cdn——清单首道 404 的镜像侧
  # 翻版。现两道闸：①fetch 必须成功（失败即改 --apk 重建，绝不静默回落）；
  # ②fetch 后核对 origin/cdn 树内 APK 文件名与 update/latest.json 的
  # versionName 一致（陈旧即改 --apk 重建）。
  # v2.1.21 坑四：origin 的 fetch refspec 仅配 main（历史会话精简）——
  # `git fetch origin cdn` 只进 FETCH_HEAD 不更新 refs/remotes/origin/cdn
  # （版本核对闸会看到冻结的陈旧引用）。显式 refspec 强制更新。
  if ! git fetch origin +refs/heads/cdn:refs/remotes/origin/cdn; then
    echo "⚠ fetch origin/cdn 失败——绝不推陈旧分支，改用 --apk <apk路径> 重建（发布铁律）" >&2
    exit 3
  fi
  if git rev-parse --verify -q origin/cdn >/dev/null; then
    CDN_APK="$(git ls-tree origin/cdn | awk '{print $4}' | grep '\.apk$' | head -1)"
    WANT_VER="$(python3 -c "import json;print(json.load(open('update/latest.json'))['versionName'])" 2>/dev/null || echo '')"
    if [ -z "$CDN_APK" ] || [ -z "$WANT_VER" ] || ! echo "$CDN_APK" | grep -q "v${WANT_VER}"; then
      echo "⚠ origin/cdn 陈旧（树内 $CDN_APK ≠ 当版 v${WANT_VER}）——绝不覆盖，改用 --apk <apk路径> 重建" >&2
      exit 3
    fi
    "${PUSH_GITEE[@]}" -f origin/cdn:refs/heads/cdn
  else
    echo "⚠ 取不到 origin/cdn——若本版清单 apkMirrors 含 Gitee 通道，必须用 --apk <apk路径> 重建（发布铁律）" >&2
    exit 3
  fi
fi

# ── 3. 匿名可达性核验（公开仓 raw 无凭据可下载 = 通道健康）──
APK_NAME="$(git ls-tree origin/cdn 2>/dev/null | awk '{print $4}' | grep '\.apk$' | head -1)"
if [ -z "$APK_NAME" ] && [ -n "$APK" ]; then APK_NAME="$(basename "$APK")"; fi
# v2.1.21：探活文件名必须对齐当版 versionName（陈旧 origin/cdn 会探旧版
# 文件名——v2.1.20 假通过实录：清单已是 2.1.21 而探活显示 2.1.20 仍 206）
WANT_VER_PROBE="$(python3 -c "import json;print(json.load(open('update/latest.json'))['versionName'])" 2>/dev/null || echo '')"
if [ -n "$WANT_VER_PROBE" ]; then APK_NAME="adshield-v${WANT_VER_PROBE}.apk"; fi
if [ -n "$APK_NAME" ]; then
  URL="https://gitee.com/${GITEE_OWNER}/skid-ad/raw/cdn/${APK_NAME}"
  CODE="$(curl -s -o /dev/null -w '%{http_code}' -L --max-time 30 -r 0-0 "$URL" || echo 000)"
  if [ "$CODE" = "206" ] || [ "$CODE" = "200" ]; then
    echo "OK: Gitee 镜像已同步（main + cdn）"
    echo "通道：$URL（HTTP $CODE · Range 探测通过）"
  else
    echo "⚠ Gitee raw 探测异常（HTTP $CODE）——核对镜像仓公开状态与 cdn 分支内容" >&2
    exit 4
  fi
else
  echo "OK: Gitee 镜像已同步（main + cdn）——未探测 APK（无 origin/cdn 且未传 --apk）"
fi
