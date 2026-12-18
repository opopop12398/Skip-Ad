import { getGhToken } from "./gh-token.mjs";
import { readFileSync } from "fs";
import { dirname, join } from "path";

// v2.1.46 Release 创建（幂等）：tag 对应 Release + APK 附件直链。
// 路径修正（v2.1.46）：v2145 版引用旧工作区绝对路径 /home/skip-ad-repo——
// 工作区已迁移至 /home/z/my-project/Skip-Ad，改脚本相对定位仓库根。
const ROOT = join(dirname(new URL(import.meta.url).pathname), "..");
const token = getGhToken();
if (!token) { console.log("NO_TOKEN (BLOCKED)"); process.exit(2); }
const REPO = "xiaobaiba999/Skip-Ad";
const TAG = "v2.1.46";
const NAME = "v2.1.46 · 豆瓣误点根治·朋友圈默认开启版";
const APK = "adshield-v2.1.46.apk";
const headers = { Authorization: `Bearer ${token}`, Accept: "application/vnd.github+json", "User-Agent": "skip-ad-release" };

// 幂等闸：已存在则直接上传资产（若缺）
const ex = await fetch(`https://api.github.com/repos/${REPO}/releases/tags/${TAG}`, { headers });
let relId = null;
if (ex.ok) {
  const old = await ex.json();
  const has = (old.assets || []).some(a => a.name === APK);
  console.log("已存在 Release #" + old.id + " 资产齐备=" + has);
  if (has) { console.log("NOOP"); process.exit(0); }
  relId = old.id;
}

const body = readFileSync(join(ROOT, "scripts/release-tmp/rel-v2146-body.md"), "utf8");
if (relId == null) {
  const r = await fetch(`https://api.github.com/repos/${REPO}/releases`, {
    method: "POST",
    headers: { ...headers, "Content-Type": "application/json" },
    body: JSON.stringify({
      tag_name: TAG,
      name: NAME,
      body,
      draft: false,
      prerelease: false,
      make_latest: "true",
    }),
  });
  const rel = await r.json();
  if (!r.ok) { console.log("RELEASE FAIL", rel.message, JSON.stringify(rel.errors || "")); process.exit(1); }
  relId = rel.id;
  console.log("RELEASE OK #" + rel.id, rel.html_url);
}

const apk = readFileSync(join(ROOT, "dist", APK));
const up = await fetch(`https://uploads.github.com/repos/${REPO}/releases/${relId}/assets?name=${APK}`, {
  method: "POST",
  headers: { ...headers, "Content-Type": "application/octet-stream", "Content-Length": String(apk.length) },
  body: new Uint8Array(apk),
});
const asset = await up.json();
if (!up.ok) { console.log("ASSET FAIL", asset.message ?? up.status); process.exit(1); }
console.log("ASSET OK", asset.browser_download_url, asset.size + "B", "digest:" + (asset.digest || "无"));
