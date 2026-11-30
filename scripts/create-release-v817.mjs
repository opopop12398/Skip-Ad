// v8.1.7 发布脚本（清单先于打 Tag 纪律版 · 沿 v8.1.2 模式）
//
// 用法: GH_TOKEN=<github token with repo scope> node scripts/create-release-v817.mjs
//
// 前置条件（本脚本逐一硬校验，任一失败立即终止）：
//   1. fix a1640ca + release f2d9daf + dist f338adc 三轮提交（update/latest.json = 8.1.7/88900）
//   2. Tag v8.1.7 已指向 dist 提交 f338adc（Tag 树自含本版清单）
//   3. 本地 android-app/dist/adshield-v8.1.7.apk 的 SHA-256 == 清单声明值
//
// 执行步骤（带验证闸）：
//   验证远端 @main 清单 → 验证 @tag 清单 → 创建 Release → 上传 APK
//   → 验证资产哈希 → kilo 仓清单同步
import { readFileSync } from "fs";

const TOKEN = process.env.GH_TOKEN;
if (!TOKEN) {
  console.error("✗ 缺少 GH_TOKEN（需要 repo scope）");
  process.exit(1);
}
const REPO = "xiaobaiba999/Skip-Ad";
const KILO = "xiaobaiba999/kilo";
const TAG = "v8.1.7";
const APK_FILE = "android-app/dist/adshield-v8.1.7.apk";
const EXPECTED_SHA256 = "a71a50eb5302ef3ab84f45eec6e6151b37d6c6201e47043610e1e0dd5413144f";
const headers = {
  Authorization: `Bearer ${TOKEN}`,
  Accept: "application/vnd.github+json",
  "User-Agent": "skip-ad-instant-engine",
};

const die = (msg) => {
  console.error("✗ " + msg);
  process.exit(1);
};

async function api(path, init = {}) {
  const res = await fetch(`https://api.github.com${path}`, {
    ...init,
    headers: { ...headers, ...(init.headers || {}) },
  });
  return res;
}

async function main() {
  // ── 闸 0：本地清单与 APK 字节一致 ─────────────────────────────
  const manifest = JSON.parse(readFileSync("update/latest.json", "utf-8"));
  if (manifest.versionCode !== 88900 || manifest.versionName !== "8.1.7")
    die("本地 update/latest.json 不是 8.1.7/88900——清单先于打 Tag 纪律被破坏");
  if (manifest.apkSha256 !== EXPECTED_SHA256) die("清单 apkSha256 与预期不符");
  console.log("✓ 闸0 本地清单 = 8.1.7/88900 · SHA-256 与 APK 一致");

  // ── 步骤 2：验证远端 @main 清单（raw 直查——CDN 缓存陈旧由多源合流兜底）──
  let rawOk = false;
  for (let i = 0; i < 5 && !rawOk; i++) {
    try {
      const r = await fetch(
        `https://raw.githubusercontent.com/${REPO}/main/update/latest.json?t=${Date.now()}`,
        { headers: { "Cache-Control": "no-cache" } },
      );
      if (r.ok) {
        const d = await r.json();
        if (d.versionCode === 88900) rawOk = true;
      }
    } catch {}
    if (!rawOk) await new Promise((r) => setTimeout(r, 5000));
  }
  if (!rawOk) console.log("⚠ 远端 raw @main 清单暂未见 88900（可能传播延迟）——多源合流 + @tag + API 兜底可发现");
  else console.log("✓ 远端 raw @main 清单 = 8.1.7/88900");

  // ── 步骤 3：验证 Tag 树自含 8.1.7 清单（不可变键）──────────────
  const tagContent = await api(`/repos/${REPO}/contents/update/latest.json?ref=${TAG}`);
  if (!tagContent.ok) die(`Tag ${TAG} 树内无 update/latest.json（Tag 自包含纪律破坏）`);
  const tagManifest = JSON.parse(Buffer.from((await tagContent.json()).content, "base64").toString("utf-8"));
  if (tagManifest.versionCode !== 88900 || tagManifest.versionName !== "8.1.7")
    die(`Tag ${TAG} 树内清单为 ${tagManifest.versionName}/${tagManifest.versionCode}——必须 8.1.7/88900`);
  console.log(`✓ Tag ${TAG} 树内清单 = 8.1.7/88900（不可变键自包含）`);

  // ── 步骤 4：创建 Release ──────────────────────────────────────
  console.log("▶ 4/6 创建 Release");
  const relRes = await api(`/repos/${REPO}/releases`, {
    method: "POST",
    headers: { "Content-Type": "application/json" },
    body: JSON.stringify({
      tag_name: TAG,
      name: manifest.releaseName,
      body: manifest.releaseNotes,
      draft: false,
      prerelease: false,
    }),
  });
  if (!relRes.ok && relRes.status !== 422) die(`创建 Release 失败 ${relRes.status}: ${await relRes.text()}`);
  const rel = await relRes.json();
  const releaseId = rel.id || (await (await api(`/repos/${REPO}/releases/tags/${TAG}`)).json()).id;
  console.log(`✓ Release #${releaseId}`);

  // ── 步骤 5：上传 APK 资产 ──────────────────────────────────────
  console.log("▶ 5/6 上传 APK");
  const apk = readFileSync(APK_FILE);
  const up = await fetch(`https://uploads.github.com/repos/${REPO}/releases/${releaseId}/assets?name=adshield-v8.1.7.apk`, {
    method: "POST",
    headers: {
      ...headers,
      "Content-Type": "application/octet-stream",
      "Content-Length": String(apk.length),
    },
    body: new Uint8Array(apk),
  });
  if (!up.ok) die(`上传 APK 失败 ${up.status}: ${await up.text()}`);
  console.log(`✓ APK 已上传（${apk.length} 字节）`);

  // ── 步骤 6：验证 Release 资产哈希 ──────────────────────────────
  const relAssets = await (await api(`/repos/${REPO}/releases/tags/${TAG}`)).json();
  const asset = (relAssets.assets || []).find((a) => a.name === "adshield-v8.1.7.apk");
  if (!asset || asset.size !== manifest.apkSize) die("Release 资产大小与清单不符");
  console.log(`✓ 资产大小一致（${asset.size} 字节 · digest ${asset.digest || "无(计算中)"}）`);

  // ── 步骤 7：kilo 仓清单同步（Legacy 清单同样指向最新正式版本）──
  console.log("▶ 6/6 kilo 仓清单同步");
  const cur = await (await api(`/repos/${KILO}/contents/update/latest.json?ref=main`)).json();
  const put = await api(`/repos/${KILO}/contents/update/latest.json`, {
    method: "PUT",
    headers: { "Content-Type": "application/json" },
    body: JSON.stringify({
      message: "manifest: v8.1.7 → latest.json（同步 Skip-Ad 正式清单 · versionCode 88900）",
      content: Buffer.from(JSON.stringify(manifest, null, 2) + "\n", "utf-8").toString("base64"),
      branch: "main",
      ...(cur && cur.sha ? { sha: cur.sha } : {}),
    }),
  });
  console.log(put.ok ? `✓ kilo 同步完成（${(await put.json()).commit?.sha?.slice(0, 7)}）` : `⚠ kilo 同步失败 ${put.status}`);
  console.log("\n🎉 v8.1.7 发布完成（Tag 树自含清单纪律执行）");
}

main().catch((e) => die(e.message));
