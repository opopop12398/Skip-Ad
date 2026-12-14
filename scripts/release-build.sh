#!/usr/bin/env bash
# release-build.sh — 官方签名发布构建唯一入口（v2.1.31 召回事故根治层）
# ══════════════════════════════════════════════════════════════════════════
# 事故档案（永久记录 · 2026-12-10 v2.1.31 召回）：
#   GKD_STORE_FILE 构建属性缺失时 GkdSigning.resolveSigningConfig 静默回退
#   debug keystore → v2.1.31 以 CN=Android Debug 签名发布（versionName 还带
#   脏树后缀 2.1.31-7b632e7）→ 全体用户覆盖安装
#   INSTALL_FAILED_UPDATE_INCOMPATIBLE(-7) 被迫召回。v8.1.8 同型事故第 2 次
#   复发——人工纪律不可靠，本脚本 + gkd-android 签名铁闸双层硬化。
#
# 本脚本四道闸（缺一构建失败）：
#   闸1 干净树：git 工作树必须 clean——脏树构建 versionName 会带 -hash 后缀；
#   闸2 精确tag：HEAD 必须 exact-match 一个 tag（versionNameSuffix=null 消后缀）；
#   闸3 官方签名：-PGKD_* 四属性注入（keystore=android-app/keystore/adshield.keystore）；
#   闸4 产物验证：编译后 apksigner 证书 SHA-256 必须等于官方证书基线
#        05ada6e3f7a4fc6bf77449611c24f51e1ef4caa0a91a5cdd02c4d877738e6f79
#        + versionName 无 '-' 后缀 + versionCode 大于 dist 历史最大。
#
# 用法：scripts/release-build.sh <期望versionName> [输出路径.apk]
#   例：scripts/release-build.sh 2.1.32 dist/adshield-v2.1.32.apk
# 流程铁律：先 commit 发布树（清单/dist/README 全就位）→ 打 tag 在该提交 →
#   本脚本构建 → GitHub Release 上传 → cdn/extras 推送。顺序不可倒置。
set -euo pipefail

ROOT="$(cd "$(dirname "$0")/.." && pwd)"
cd "$ROOT/skip-ad-v8"
BT="${ANDROID_BUILD_TOOLS:-/home/z/android-sdk/build-tools/37.0.0}"
AAPT="$BT/aapt"; APKSIGNER="$BT/apksigner"
EXPECT_VER="${1:?用法: release-build.sh <期望versionName> [输出.apk]}"
OUT="${2:-$ROOT/dist/adshield-v$EXPECT_VER.apk}"
case "$OUT" in /*) ;; *) OUT="$ROOT/$OUT";; esac  # v2.1.32 修复：OUT 一律锚定仓库根（相对路径曾被解析进 skip-ad-v8/dist/）
OFFICIAL_CERT="05ada6e3f7a4fc6bf77449611c24f51e1ef4caa0a91a5cdd02c4d877738e6f79"
KS="$ROOT/android-app/keystore/adshield.keystore"

# ── 闸1：干净树 ──
if [ -n "$(git status --porcelain)" ]; then
  echo "✗ 闸1（干净树）：工作树有未提交内容——脏树构建 versionName 会带 -hash 后缀"
  echo "  （v2.1.31 事故形态之二：2.1.31-7b632e7）。先提交或暂存全部改动再构建。"
  git status --short | head -10; exit 1
fi
echo "✓ 闸1：工作树干净"

# ── 闸2：HEAD 精确命中 tag（Git.kt versionNameSuffix 仅在 exact-match 时为 null）──
TAG="$(git describe --tags --exact-match 2>/dev/null || true)"
if [ -z "$TAG" ]; then
  echo "✗ 闸2（精确tag）：HEAD 未命中任何 tag——versionName 将带 -hash 后缀"
  echo "  （v2.1.31 事故形态之二）。先 commit 发布树并打 tag 在该提交："
  echo "  git tag -f v$EXPECT_VER && git push origin v$EXPECT_VER --force"
  exit 1
fi
echo "✓ 闸2：HEAD == tag $TAG（versionNameSuffix=null）"

# ── 闸3：官方签名注入（gkd-android 签名铁闸同源校验）──
[ -f "$KS" ] || { echo "✗ 闸3：官方 keystore 缺失：$KS"; exit 1; }
echo "✓ 闸3：keystore 在位，注入 GKD_* 四属性"

# ── 构建（低内存配方 · keystore 相对路径基准 = gkd-android/，与历史发布一致）──
# v2.1.32 调优：daemon -Xmx1300m（1500m 在 4GB 沙箱 OOM 实测）；构建前清
# 残留 daemon 保干净内存面（同配方历史上限实测 1300-1400m 稳定）。
# v2.1.40 调优：Metaspace 400m → 640m（全模块 AGP+Kotlin 编译符号量实测
# 爆 Metaspace：daemon "running out of JVM Metaspace" 中途消失——堆不动
# 只抬元空间；下一次出现 OOM 再评估整体降配。
pkill -9 -f "GradleDaemon|KotlinCompileDaemon" 2>/dev/null || true
sleep 2
mkdir -p "$(dirname "$OUT")"
./gradlew :gkd-android:assembleGkdRelease -Dorg.gradle.workers.max=1 \
  "-Dkotlin.compiler.execution.strategy=in-process" \
  "-Dorg.gradle.jvmargs=-Xmx1300m -XX:MaxMetaspaceSize=640m" \
  -PGKD_STORE_FILE=../../android-app/keystore/adshield.keystore \
  -PGKD_STORE_PASSWORD=adshield2026 \
  -PGKD_KEY_ALIAS=adshield \
  -PGKD_KEY_PASSWORD=adshield2026 \
  --console=plain | tail -3
cp gkd-android/build/outputs/apk/gkd/release/gkd-android-gkd-release.apk "$OUT"

# ── 闸4：产物三验证 ──
BADGE="$($AAPT dump badging "$OUT" 2>/dev/null)"
GOT_VER="$(echo "$BADGE" | grep -o "versionName='[^']*'" | head -1 | sed "s/versionName='//;s/'$//")"
GOT_CODE="$(echo "$BADGE" | grep -o "versionCode='[0-9]*'" | head -1 | grep -o '[0-9]*')"
CERT="$($APKSIGNER verify --print-certs "$OUT" 2>/dev/null | grep -o "SHA-256 digest: [0-9a-f]*" | head -1 | sed 's/SHA-256 digest: //')"

# 4a versionName 无后缀且等于期望
if [ "$GOT_VER" != "$EXPECT_VER" ]; then
  echo "✗ 闸4a：versionName='$GOT_VER' ≠ 期望 '$EXPECT_VER'（脏树后缀或版本错配）"; exit 1
fi
# 4b 官方证书
if [ "$CERT" != "$OFFICIAL_CERT" ]; then
  echo "✗ 闸4b：证书 SHA-256=$CERT ≠ 官方基线 $OFFICIAL_CERT（debug 签名/错 keystore）"; exit 1
fi
# 4c versionCode 严格大于 dist 历史
LAST_CODE=0; LAST_REF=""
for prev in "$ROOT"/dist/*.apk; do
  [ -f "$prev" ] || continue
  [ "$prev" = "$OUT" ] && continue
  pc="$($AAPT dump badging "$prev" 2>/dev/null | grep -o "versionCode='[0-9]*'" | head -1 | grep -o '[0-9]*')"
  [ -n "$pc" ] || continue
  if [ "$pc" -gt "$LAST_CODE" ]; then LAST_CODE="$pc"; LAST_REF="$(basename "$prev")"; fi
done
if [ -n "$LAST_CODE" ] && [ "$GOT_CODE" -le "$LAST_CODE" ]; then
  echo "✗ 闸4c：versionCode=$GOT_CODE ≤ dist 历史最大 $LAST_CODE（$LAST_REF）"; exit 1
fi

SHA256="$(sha256sum "$OUT" | cut -d' ' -f1)"
SIZE="$(stat -c%s "$OUT")"
echo "✓ 闸4：versionName=$GOT_VER（无后缀）· versionCode=$GOT_CODE（>$LAST_CODE）· 官方证书 ✓"
echo "✓ 产物：$OUT · $SIZE bytes"
echo "✓ SHA-256：$SHA256"
echo "DONE —— 记得随后：GitHub Release 上传 → cdn 孤儿分支 → extras（如本轮有新答复）→ README/清单提交"
