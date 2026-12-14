/** v2.1.39 · 创建 GitHub Release（tag v2.1.39 · APK 资产 + versionCode 元数据行）
 * 前置：dist/adshield-v2.1.39.apk 已验证（release-build.sh 四闸全过），cdn 分支已双端推。 */
import { getGhToken } from "../gh-token.mjs";
import { readFileSync, statSync } from "fs";
import { createHash } from "node:crypto";

const TOKEN = getGhToken();
const API = `https://api.github.com/repos/xiaobaiba999/Skip-Ad`;
const H = {
  Authorization: `Bearer ${TOKEN}`,
  Accept: "application/vnd.github+json",
  "User-Agent": "skip-ad-instant-engine",
};

const APK = "/home/z/skip-ad-repo/dist/adshield-v2.1.39.apk";
const sha = createHash("sha256").update(readFileSync(APK)).digest("hex");
const size = statSync(APK).size;
console.log("APK:", APK.split("/").pop(), size, "bytes");
console.log("SHA-256:", sha);

const notes = `## v2.1.39 · 微信小程序广告关闭版

versionCode: 97100

### 更新内容

- **微信小程序广告自动关闭（用户实锤「打开微信小程序有广告不能去掉」）**：官方补充规则批次 v7 升级自动合入——①「小程序插屏广告」组（默认开启）：打开小程序时的插屏/弹层广告，跳过文案 + 关闭广告文案 + 广告标记锚定的 X 钮三档全覆盖；②「小程序激励视频」组（默认开启）：激励视频倒计时结束出现的关闭钮自动点击（倒计时中无钮可点不会误触）
- **误触安全红线**：绝不匹配裸「关闭」按钮（右上角胶囊关闭钮绝不触碰——点它会被退出小程序）；所有关闭动作必须「关闭广告/跳过广告」显式文案或广告标记结构锚定
- 可在「规则 → 本地订阅 → 微信」查看或停用两组规则；如遇到点不到的关闭钮，音量下键拍快照反馈即可补规则
- v2.1.38 全量继承（能耗三阶治理 ≥-50% + 后台切回根治 + 版本提醒零丢弃 + 名单生成下架）

### 兼容性

- v2.1.x / v8.x / v7.15.x 全系直接覆盖升级（versionCode 97100 大于全部存量）
- 签名证书不变，无障碍授权/自定义规则/白名单/订阅数据全保留

### 版本信息

- versionName：2.1.39 · versionCode：97100
- 签名证书 SHA-256：\`05ada6e3f7a4fc6bf77449611c24f51e1ef4caa0a91a5cdd02c4d877738e6f79\`（与历史全部正式版一致）

APK 校验：\`{SHA}\` · {SIZE} bytes`
  .replaceAll("{SHA}", sha)
  .replaceAll("{SIZE}", String(size));

// 1) create release
const r = await fetch(`${API}/releases`, {
  method: "POST",
  headers: { ...H, "Content-Type": "application/json" },
  body: JSON.stringify({
    tag_name: "v2.1.39",
    target_commitish: "main",
    name: "v2.1.39 · 微信小程序广告关闭版",
    body: notes,
    draft: false,
    prerelease: false,
  }),
});
const rel = await r.json();
console.log("release:", r.status, rel.id, rel.tag_name);
if (r.status !== 201) { console.log(JSON.stringify(rel).slice(0, 400)); process.exit(1); }

// 2) upload APK asset
const up = await fetch(`https://uploads.github.com/repos/xiaobaiba999/Skip-Ad/releases/${rel.id}/assets?name=adshield-v2.1.39.apk`, {
  method: "POST",
  headers: { ...H, "Content-Type": "application/vnd.android.package-archive", "Content-Length": String(size) },
  body: readFileSync(APK),
});
const asset = await up.json();
console.log("asset:", up.status, asset.name, asset.size, asset.browser_download_url);
if (up.status !== 201) { console.log(JSON.stringify(asset).slice(0, 400)); process.exit(1); }

// 3) digest 一致核验
console.log("digest match:", asset.digest === `sha256:${sha}`);
console.log("DONE");
