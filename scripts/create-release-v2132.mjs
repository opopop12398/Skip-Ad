/** v2.1.32 · 创建 GitHub Release（tag v2.1.32 · APK 资产 + versionCode 元数据行）
 * 前置：scripts/release-build.sh 2.1.32 已产出 dist/adshield-v2.1.32.apk（四闸全过）。 */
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

const APK = "/home/z/skip-ad-repo/dist/adshield-v2.1.32.apk";
const sha = createHash("sha256").update(readFileSync(APK)).digest("hex");
const size = statSync(APK).size;
console.log("APK:", APK.split("/").pop(), size, "bytes");
console.log("SHA-256:", sha);

const notes = `## v2.1.32 · 官方签名修复版（v2.1.31 召回重发）

versionCode: 96300

> **v2.1.31 已召回**：该版 APK 误用 debug 签名且版本号带构建后缀，覆盖安装会提示「与已安装应用签名不同」(-7)。
> 误装过 v2.1.31 的用户：**先卸载 v2.1.31 再安装本版**（卸载会清配置）；其他用户直接覆盖安装。

### 更新内容（v2.1.31 功能全量保留 + 签名链根治）

- 构建链三层硬闸（签名铁闸 / 唯一发布构建入口 / 官方证书基线比对）——签名事故永久防复发
- 反馈回复页**刷新按钮失效根治**（双根因：extras 数据面未随答复轮同步 + 网络调用挂死无超时）——App 内即时看到我们的答复（#2465）
- 订阅规则应用列表**默认只看本机已安装应用**（#2466）——关闭「只看本机应用」开关显示全部
- 自定义规则类弹窗**灰白混杂偏暗根治**——卡面提亮至均匀亮白（三套材质风格全生效）
- **键盘弹出/底栏/打字滚动掉帧二次根治**（页面卡片纳入键盘在场降载）
- 音量下键拍屏自动关闭由 60 秒**收紧为 30 秒**

### 说明

- 官方证书 SHA-256：\`05ada6e3f7a4fc6bf77449611c24f51e1ef4caa0a91a5cdd02c4d877738e6f79\`（与 v2.1.30 及之前全部版本一致，可覆盖升级）。
- 事故档案：docs/release-evidence-v2131.md（永久记录）。

APK 校验：\`{SHA}\` · {SIZE} bytes`
  .replaceAll("{SHA}", sha)
  .replaceAll("{SIZE}", String(size));

// 1) create release
const r = await fetch(`${API}/releases`, {
  method: "POST",
  headers: { ...H, "Content-Type": "application/json" },
  body: JSON.stringify({
    tag_name: "v2.1.32",
    target_commitish: "main",
    name: "v2.1.32 · 官方签名修复版（v2.1.31 召回重发）",
    body: notes,
    draft: false,
    prerelease: false,
  }),
});
const rel = await r.json();
console.log("release:", r.status, rel.id, rel.tag_name);
if (r.status !== 201) { console.log(JSON.stringify(rel).slice(0, 400)); process.exit(1); }

// 2) upload APK asset
const up = await fetch(`https://uploads.github.com/repos/xiaobaiba999/Skip-Ad/releases/${rel.id}/assets?name=adshield-v2.1.32.apk`, {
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