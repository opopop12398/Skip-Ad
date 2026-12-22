import { getGhToken } from "./gh-token.mjs";
import { readFileSync } from "fs";
import { dirname, join } from "path";
const ROOT = join(dirname(new URL(import.meta.url).pathname), "..");
const token = getGhToken();
if (!token) { console.log("NO_TOKEN"); process.exit(2); }
const REPO = "xiaobaiba999/Skip-Ad";
const TAG = "v2.1.48";
const NAME = "v2.1.48 · 订阅镜像回退·多窗口快照版";
const APK = "adshield-v2.1.48.apk";
const headers = { Authorization: `Bearer ${token}`, Accept: "application/vnd.github+json", "User-Agent": "skip-ad-release" };
const ex = await fetch(`https://api.github.com/repos/${REPO}/releases/tags/${TAG}`, { headers });
let relId = null;
if (ex.ok) {
  const old = await ex.json();
  const has = (old.assets || []).some(a => a.name === APK);
  console.log("已存在 Release #" + old.id + " 资产齐备=" + has);
  if (has) { console.log("NOOP"); process.exit(0); }
  relId = old.id;
}
const body = readFileSync(join(ROOT, "scripts/release-tmp/rel-v2148-body.md"), "utf8");
if (relId == null) {
  const r = await fetch(`https://api.github.com/repos/${REPO}/releases`, {
    method: "POST",
    headers: { ...headers, "Content-Type": "application/json" },
    body: JSON.stringify({ tag_name: TAG, name: NAME, body, draft: false, prerelease: false, make_latest: "true" }),
  });
  const rel = await r.json();
  if (!r.ok) { console.log("RELEASE FAIL", rel.message, JSON.stringify(rel.errors || "")); process.exit(1); }
  relId = rel.id;
  console.log("RELEASE OK #" + rel.id, rel.html_url);
}
const apk = readFileSync(join(ROOT, "dist", APK));
const up = await fetch(`https://uploads.github.com/repos/${REPO}/releases/${relId}/assets?name=${APK}`, {
  method: "POST",
  headers: { ...headers, "Content-Type": "application/vnd.android.package-archive" },
  body: new Uint8Array(apk),
});
if (!up.ok) { const t = await up.text(); console.log("UPLOAD FAIL", up.status, t.slice(0, 200)); process.exit(1); }
const asset = await up.json();
console.log("UPLOAD OK", asset.browser_download_url, asset.size, "bytes");
