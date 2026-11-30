// v8.1.3 Release 重发布（draft → publish 触发全新 release.published 事件）
// ═══════════════════════════════════════════════════════════════════
// 背景（2026-11-30 用户反馈）：Actions 历史里 v8.1.3 的 release 触发运行
// （run 46265799933 / #36）是红叉失败（当时正文版本行误带列表符，抬码闸
// exit 2），后续补救的 dispatch 重跑（#37）虽成功但标题只是「update-manifest
// Manually run」无版本标识——与 v8.1.2 / v8.1.1 的「绿勾 + Release 版本文案」
// 形态不一致。直接 re-run #36 不可行：release 事件运行使用触发时刻冻结的
// 事件负载（.github/workflows/update-manifest.yml 解析步骤 jq '.release'
// $EVENT_PATH），正文修复（PATCH）晚于事件快照，重跑仍会读到旧坏正文。
//
// 唯一正解：draft → publish 重发布——发布全新 published 事件（负载取当前
// 已修正正文），新运行读裸行 versionCode: 88500 → 全闸通过 → 陈旧守卫幂等
// SKIP（清单已在库）→ 绿勾 + 「Release v8.1.3 published」+ 版本名标题。
//
// 四道前置闸（任一不过即中止，防重演）：
//   G1 Release 形态：tag=v8.1.3 · 非 draft · 非 prerelease · 资产在位
//   G2 正文契约：裸行「versionCode: 88500」存在（无列表符前缀）
//   G3 仓库清单：update/latest.json 已是 8.1.3/88500（重发布后新运行必走
//      幂等 SKIP——不重写清单、不动 manifest）
//   G4 published_at 变化如实归档：重发布会刷新 published_at（原
//      2026-11-29T13:07:33Z）——证据文档口径以本脚本输出为准
//
// 用法：bun scripts/republish-release-v813.mjs [--yes]
//   默认 dry-run（只跑四道闸并打印计划）；--yes 才真正执行 draft 切换。
import { getGhToken } from "/home/z/skip-ad-repo/scripts/gh-token.mjs";

const token = getGhToken();
if (!token) {
    console.error("✗ 无 GitHub 凭据（SKIPAD_GH_TOKEN / ~/.config/skip-ad/gh-token / local-gh-token 三级链全空）");
    process.exit(1);
}
const REPO = "xiaobaiba999/Skip-Ad";
const TAG = "v8.1.3";
const EXPECT_VC = 88500;
const EXPECT_ASSET = "adshield-v8.1.3.apk";
const EXPECT_ASSET_SIZE = 3697363;
const headers = {
    Authorization: `Bearer ${token}`,
    Accept: "application/vnd.github+json",
    "User-Agent": "skip-ad-release-chain",
};

const yes = process.argv.includes("--yes");
let failed = 0;
const gate = (name, ok, detail) => {
    console.log((ok ? "✓" : "✗") + " " + name + (detail ? " —— " + detail : ""));
    if (!ok) failed++;
};

// ── G1 Release 形态 ──
const relRes = await fetch(`https://api.github.com/repos/${REPO}/releases/tags/${TAG}`, { headers });
if (!relRes.ok) {
    console.error("✗ G1 取 Release 失败：" + relRes.status);
    process.exit(1);
}
const rel = await relRes.json();
const asset = (rel.assets || []).find((a) => a.name === EXPECT_ASSET);
gate(
    "G1 Release 形态",
    rel.tag_name === TAG && !rel.draft && !rel.prerelease && asset && asset.size === EXPECT_ASSET_SIZE,
    `id=${rel.id} · draft=${rel.draft} · prerelease=${rel.prerelease} · 资产 ${asset ? asset.name + " " + asset.size + "B" : "缺失"}`,
);

// ── G2 正文裸行契约 ──
const body = rel.body || "";
const bareLine = body.includes("\nversionCode: " + EXPECT_VC + "\n") || body.endsWith("\nversionCode: " + EXPECT_VC);
const listLine = body.includes("\n- versionCode: " + EXPECT_VC);
gate("G2 正文裸行契约", bareLine && !listLine, `裸行 versionCode: ${EXPECT_VC} ${bareLine ? "存在" : "缺失"} · 列表符形态 ${listLine ? "存在（事故形态！）" : "无"}`);

// ── G3 仓库清单（重发布后新运行走幂等 SKIP 的前提）──
// raw 主源 + jsDelivr @main 镜像双通道（两者应同字节——镜像即仓库清单的 CDN 分发）
let manifest = null;
for (const url of [
    `https://raw.githubusercontent.com/${REPO}/main/update/latest.json`,
    `https://cdn.jsdelivr.net/gh/${REPO}@main/update/latest.json`,
    `https://fastly.jsdelivr.net/gh/${REPO}@main/update/latest.json`,
]) {
    try {
        const r = await fetch(url);
        if (r.ok) {
            manifest = await r.json();
            break;
        }
    } catch {
        // 通道不可达（如构建沙箱对 raw.githubusercontent 的出口限制）——试下一通道
    }
}
gate(
    "G3 仓库清单已就绪",
    manifest && manifest.versionName === "8.1.3" && manifest.versionCode === EXPECT_VC && manifest.releaseTag === TAG,
    manifest ? `${manifest.versionName}/${manifest.versionCode} · ${manifest.apkSha256.slice(0, 16)}…` : "raw 与 jsDelivr 镜像均不可达",
);

if (failed > 0) {
    console.error(`\n前置闸 ${failed} 项未过——中止（不执行重发布）`);
    process.exit(2);
}

console.log(`\n四道前置闸全过。原 published_at=${rel.published_at}`);
if (!yes) {
    console.log("DRY-RUN：加 --yes 执行 draft→publish 重发布（触发全新 release.published 运行）");
    process.exit(0);
}

// ── 执行：draft → publish ──
const toDraft = await fetch(`https://api.github.com/repos/${REPO}/releases/${rel.id}`, {
    method: "PATCH",
    headers: { ...headers, "Content-Type": "application/json" },
    body: JSON.stringify({ draft: true }),
});
if (!toDraft.ok) {
    console.error("✗ 转 draft 失败：" + toDraft.status + " " + (await toDraft.text()).slice(0, 200));
    process.exit(3);
}
console.log("✓ 已转 draft（release 事件不触发 published）—— 等待 3s ……");
await new Promise((r) => setTimeout(r, 3000));

const toPublish = await fetch(`https://api.github.com/repos/${REPO}/releases/${rel.id}`, {
    method: "PATCH",
    headers: { ...headers, "Content-Type": "application/json" },
    body: JSON.stringify({ draft: false }),
});
if (!toPublish.ok) {
    console.error("✗ 重新发布失败：" + toPublish.status + " " + (await toPublish.text()).slice(0, 200));
    process.exit(4);
}
const published = await toPublish.json();
console.log(`✓ 已重新发布：published_at ${rel.published_at} → ${published.published_at}`);

// ── 复验：新 Actions 运行应已排队 ──
await new Promise((r) => setTimeout(r, 8000));
const runsRes = await fetch(`https://api.github.com/repos/${REPO}/actions/runs?event=release&per_page=3`, { headers });
if (runsRes.ok) {
    const runs = (await runsRes.json()).workflow_runs || [];
    const newest = runs[0];
    if (newest) {
        console.log(`新 release 事件运行：#${newest.run_number} · id=${newest.id} · ${newest.status}/${newest.conclusion || "运行中"} · ${newest.html_url}`);
        console.log("预期结论：success（陈旧守卫幂等 SKIP——清单已在库，正文契约 G2 已过）");
    }
} else {
    console.log("⚠ 运行列表查询失败（" + runsRes.status + "）——请手动核对 https://github.com/" + REPO + "/actions");
}
console.log("\n后续核对清单：");
console.log("  1. Actions：新运行绿勾 + 标题为「开屏卫士 v8.1.3 · 脱敏对齐与发布核验版（…）」");
console.log("  2. releases/latest 仍指向 v8.1.3（draft 窗口约 3s，客户端多源重试无感）");
console.log("  3. 证据文档补记 published_at 变化（G4）");
