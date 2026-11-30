import { getGhToken } from "../gh-token.mjs";
import { readFileSync } from "node:fs";
const token = getGhToken();
const REPO = "xiaobaiba999/Skip-Ad";
const headers = { Authorization: `Bearer ${token}`, Accept: "application/vnd.github+json", "User-Agent": "skip-ad-release" };

// 1. Tag 树内清单核验（Tag 树必须自含本版清单）
const mfRes = await fetch(`https://api.github.com/repos/${REPO}/contents/update/latest.json?ref=v8.1.6`, { headers });
if (!mfRes.ok) { console.log("✗ Tag 树清单读取失败", mfRes.status); process.exit(1); }
const mfJson = JSON.parse(Buffer.from((await mfRes.json()).content, "base64").toString("utf-8"));
console.log(`Tag 树清单: ${mfJson.versionName} / ${mfJson.versionCode} / ${mfJson.releaseTag} / ${mfJson.apkSha256.slice(0, 12)}… / publishedAt=${mfJson.publishedAt}`);
if (mfJson.versionName !== "8.1.6" || mfJson.versionCode !== 88800 || mfJson.releaseTag !== "v8.1.6") {
  console.log("✗ Tag 树清单与目标版本不符"); process.exit(1);
}
console.log("✓ G1 Tag 树清单就绪");

// 2. 正文 = manifest.releaseNotes 同源（简约格式）
const manifest = JSON.parse(readFileSync("/home/z/skip-ad-repo/update/latest.json", "utf-8"));
const body = manifest.releaseNotes;
if (!body.split("\n").some(l => l.trim() === "versionCode: 88800")) {
  console.log("✗ 正文裸行 versionCode 契约不满足"); process.exit(1);
}
console.log("✓ G2 正文裸行契约满足（versionCode: 88800）");

// 3. APK 资产本地核验
const apk = readFileSync("/tmp/skip-ad-v8.1.6-release.apk");
console.log(`✓ G3 APK 本地 ${apk.length} 字节（期望 3704807）`);
if (apk.length !== 3704807) { console.log("✗ APK 大小不符"); process.exit(1); }

// 4. 创建 Release（正式发布，非草稿非预发布）
const r = await fetch(`https://api.github.com/repos/${REPO}/releases`, {
  method: "POST",
  headers: { ...headers, "Content-Type": "application/json" },
  body: JSON.stringify({
    tag_name: "v8.1.6",
    name: manifest.releaseName,
    body,
    draft: false,
    prerelease: false,
  }),
});
const rel = await r.json();
if (!r.ok) { console.log("✗ Release 创建失败", rel.message); process.exit(1); }
console.log(`✓ Release #${rel.id} ${rel.html_url} published_at=${rel.published_at}`);

// 5. 上传 APK 资产
const up = await fetch(`https://uploads.github.com/repos/${REPO}/releases/${rel.id}/assets?name=adshield-v8.1.6.apk`, {
  method: "POST",
  headers: { ...headers, "Content-Type": "application/vnd.android.package-archive", "Content-Length": String(apk.length) },
  body: new Uint8Array(apk),
});
const asset = await up.json();
if (!up.ok) { console.log("✗ APK 上传失败", asset.message); process.exit(1); }
console.log(`✓ 资产 ${asset.name} ${asset.size} 字节 digest=${(asset.digest || "").slice(0, 19)}…`);

// 6. 复验：releases/latest 指向 v8.1.6
const lat = await (await fetch(`https://api.github.com/repos/${REPO}/releases/latest`, { headers })).json();
console.log(`✓ releases/latest = ${lat.tag_name}（期望 v8.1.6）${lat.tag_name === "v8.1.6" ? "" : " ✗"}`);
