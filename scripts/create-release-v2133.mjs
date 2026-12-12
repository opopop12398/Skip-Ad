/** v2.1.33 · 创建 GitHub Release（tag v2.1.33 · APK 资产 + versionCode 元数据行）
 * 前置：scripts/release-build.sh 2.1.33 已产出 dist/adshield-v2.1.33.apk（四闸全过）。 */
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

const APK = "/home/z/skip-ad-repo/dist/adshield-v2.1.33.apk";
const sha = createHash("sha256").update(readFileSync(APK)).digest("hex");
const size = statSync(APK).size;
console.log("APK:", APK.split("/").pop(), size, "bytes");
console.log("SHA-256:", sha);

const notes = `## v2.1.33 · 白底根治 + 交互丝滑大修版

versionCode: 96400

### 更新内容

- **按钮点击后白底根治**——任何按钮点击后液态玻璃全程在场，不再退化纯白（#2621）
- 订阅规则展开行**首字左上角缺角修复**（#2622）
- 自定义时间弃用原生选择器——**液态玻璃双列滚轮**（宽度溢出一并修复）
- 深色模式日出日落**手动刷新钮 + 每日自动同步位置**
- App 图标一加平板黑边修复（#2519）
- 交互丝滑包：页面卡片依次进场 / 列表展开渐现 / toast 上滑 / 滚动条统一
- 我的页彩蛋模块移除（仓库链接保留）

### 说明

- 官方证书 SHA-256：\`05ada6e3f7a4fc6bf77449611c24f51e1ef4caa0a91a5cdd02c4d877738e6f79\`（与历史全部正式版一致，直接覆盖安装）。

APK 校验：\`{SHA}\` · {SIZE} bytes`
  .replaceAll("{SHA}", sha)
  .replaceAll("{SIZE}", String(size));

// 1) create release（tag v2.1.33 已在远端——target_commitish 仅作记录）
const r = await fetch(`${API}/releases`, {
  method: "POST",
  headers: { ...H, "Content-Type": "application/json" },
  body: JSON.stringify({
    tag_name: "v2.1.33",
    name: "v2.1.33 · 白底根治 + 交互丝滑大修版",
    body: notes,
    draft: false,
    prerelease: false,
  }),
});
const rel = await r.json();
console.log("release:", r.status, rel.id, rel.tag_name);
if (r.status !== 201) { console.log(JSON.stringify(rel).slice(0, 400)); process.exit(1); }

// 2) upload APK asset
const up = await fetch(`https://uploads.github.com/repos/xiaobaiba999/Skip-Ad/releases/${rel.id}/assets?name=adshield-v2.1.33.apk`, {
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
