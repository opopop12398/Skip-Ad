/** v2.1.34 · 创建 GitHub Release（tag v2.1.34 · APK 资产 + versionCode 元数据行）
 * 前置：scripts/release-build.sh 2.1.34 已产出 dist/adshield-v2.1.34.apk（四闸全过）；
 * tag v2.1.34 已随发布树一次性推送（tag 树自含本版清单 §5.2.3）。
 * 正文字节源：scripts/release-tmp/rel-v2134-body.md（与 rel-v2134.json 构造同源——
 * update_manifest.py 幂等比对与工作流输出字节级一致的前提）。 */
import { getGhToken } from "./gh-token.mjs";
import { readFileSync, statSync } from "fs";
import { createHash } from "node:crypto";

const TOKEN = getGhToken();
const API = `https://api.github.com/repos/xiaobaiba999/Skip-Ad`;
const H = {
  Authorization: `Bearer ${TOKEN}`,
  Accept: "application/vnd.github+json",
  "User-Agent": "skip-ad-instant-engine",
};

const APK = "/home/z/skip-ad-repo/dist/adshield-v2.1.34.apk";
const sha = createHash("sha256").update(readFileSync(APK)).digest("hex");
const size = statSync(APK).size;
console.log("APK:", APK.split("/").pop(), size, "bytes");
console.log("SHA-256:", sha);

const notes = readFileSync("/home/z/skip-ad-repo/scripts/release-tmp/rel-v2134-body.md", "utf-8")
  .replaceAll("{SHA}", sha)
  .replaceAll("{SIZE}", String(size));

// 1) create release（tag v2.1.34 已在远端——target_commitish 仅作记录）
const r = await fetch(`${API}/releases`, {
  method: "POST",
  headers: { ...H, "Content-Type": "application/json" },
  body: JSON.stringify({
    tag_name: "v2.1.34",
    name: "v2.1.34 · 首页总闸 + 弹窗插屏默认防护版",
    body: notes,
    draft: false,
    prerelease: false,
  }),
});
const rel = await r.json();
console.log("release:", r.status, rel.id, rel.tag_name);
if (r.status !== 201) { console.log(JSON.stringify(rel).slice(0, 400)); process.exit(1); }

// 2) upload APK asset
const up = await fetch(`https://uploads.github.com/repos/xiaobaiba999/Skip-Ad/releases/${rel.id}/assets?name=adshield-v2.1.34.apk`, {
  method: "POST",
  headers: { ...H, "Content-Type": "application/vnd.android.package-archive", "Content-Length": String(size) },
  body: readFileSync(APK),
});
const asset = await up.json();
console.log("asset:", up.status, asset.name, asset.size, asset.browser_download_url);
if (up.status !== 201) { console.log(JSON.stringify(asset).slice(0, 400)); process.exit(1); }

// 3) digest 一致核验
console.log("digest match:", asset.digest === `sha256:${sha}`);
console.log("DONE release_id:", rel.id);
