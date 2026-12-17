import { getGhToken } from "./gh-token.mjs";
import { readFileSync } from "fs";
const token = getGhToken();
const REPO = "xiaobaiba999/Skip-Ad";
const TAG = "v2.1.45";
const headers = { Authorization: `Bearer ${token}`, Accept: "application/vnd.github+json", "User-Agent": "skip-ad-release" };

// 幂等闸：已存在则直接上传资产（若缺）
const ex = await fetch(`https://api.github.com/repos/${REPO}/releases/tags/${TAG}`, { headers });
if (ex.ok) {
  const old = await ex.json();
  const has = (old.assets || []).some(a => a.name === "adshield-v2.1.45.apk");
  console.log("已存在 Release #" + old.id + " 资产齐备=" + has);
  if (has) { console.log("NOOP"); process.exit(0); }
}

const body = readFileSync("/home/z/skip-ad-repo/scripts/release-tmp/rel-v2145-body.md", "utf8");
const r = await fetch(`https://api.github.com/repos/${REPO}/releases`, {
  method: "POST",
  headers: { ...headers, "Content-Type": "application/json" },
  body: JSON.stringify({
    tag_name: TAG,
    name: "v2.1.45 · 跳转延迟根治·检出归因版",
    body,
    draft: false,
    prerelease: false,
    make_latest: "true",
  }),
});
const rel = await r.json();
if (!r.ok) { console.log("RELEASE FAIL", rel.message, JSON.stringify(rel.errors || "")); process.exit(1); }
console.log("RELEASE OK #" + rel.id, rel.html_url);

const apk = readFileSync("/home/z/skip-ad-repo/dist/adshield-v2.1.45.apk");
const up = await fetch(`https://uploads.github.com/repos/${REPO}/releases/${rel.id}/assets?name=adshield-v2.1.45.apk`, {
  method: "POST",
  headers: { ...headers, "Content-Type": "application/octet-stream", "Content-Length": String(apk.length) },
  body: new Uint8Array(apk),
});
const asset = await up.json();
if (!up.ok) { console.log("ASSET FAIL", asset.message ?? up.status); process.exit(1); }
console.log("ASSET OK", asset.browser_download_url, asset.size + "B", "digest:" + (asset.digest || "无"));
