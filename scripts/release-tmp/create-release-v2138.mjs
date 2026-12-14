/** v2.1.38 · 创建 GitHub Release（tag v2.1.38 · APK 资产 + versionCode 元数据行）
 * 前置：dist/adshield-v2.1.38.apk 已验证（签名/版本/SHA 三闸全过），cdn 分支已推。 */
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

const APK = "/home/z/skip-ad-repo/dist/adshield-v2.1.38.apk";
const sha = createHash("sha256").update(readFileSync(APK)).digest("hex");
const size = statSync(APK).size;
console.log("APK:", APK.split("/").pop(), size, "bytes");
console.log("SHA-256:", sha);

const notes = `## v2.1.38 · 能耗大减半 + 后台切回根治 + 版本提醒零丢弃版

versionCode: 97000

### 更新内容

- **能耗三阶治理（目标至少 -50%）**：①稳态扫描地板 800→1600ms（稳态扫描再砍半）②开屏保护窗外的突发内容事件按 100ms 合并（此前 10+ 事件/s 全部逐条处理——事件量大头；合并后固定 ≤10 事件/s）③节点缓存 TTL 回补实证值（单扫树读成本直接下降）。三红线不动：开屏/新窗口零延迟零合并、动作后 3s 验证窗全速
- **后台切回广告无法跳过根治**：应用放后台/息屏超过 10 秒再切回（引擎无任何前台观察的静默期）——此前规则消耗态跨会话残留（ActionLimitReached/冷却/MatchTimeout），切回后的新广告永不再点；现在静默 >10s 首个前台观察 = 会话重入，规则全量复位 + pageAge 归零——切回后开屏/弹窗与冷启动同口径全速跳过（顺带提速）
- **版本更新有时候不提示根治（双根因）**：①「知道了」关闭开屏提示后本会话弹窗永久搁浅的排队竞态修复②版本页前台/下载中场景的通知丢弃改为就地渲染 + 下载终态严格新版补弹
- **白名单「按跳过记录生成名单」下架（用户指令直接去掉）**：该功能生成名单后关闭「仅名单内生效」时，名单语义反转回默认让路——批量入单的应用全部静默失去广告防护且无从归因；入口整体移除，名单回归手动勾选所见即所选

### 兼容性

- v2.1.x / v8.x / v7.15.x 全系直接覆盖升级（versionCode 97000 大于全部存量）
- 签名证书不变，无障碍授权/自定义规则/白名单/订阅数据全保留

### 版本信息

- versionName：2.1.38 · versionCode：97000
- 签名证书 SHA-256：\`05ada6e3f7a4fc6bf77449611c24f51e1ef4caa0a91a5cdd02c4d877738e6f79\`（与历史全部正式版一致）

APK 校验：\`{SHA}\` · {SIZE} bytes`
  .replaceAll("{SHA}", sha)
  .replaceAll("{SIZE}", String(size));

// 1) create release
const r = await fetch(`${API}/releases`, {
  method: "POST",
  headers: { ...H, "Content-Type": "application/json" },
  body: JSON.stringify({
    tag_name: "v2.1.38",
    target_commitish: "main",
    name: "v2.1.38 · 能耗大减半 + 后台切回根治 + 版本提醒零丢弃版",
    body: notes,
    draft: false,
    prerelease: false,
  }),
});
const rel = await r.json();
console.log("release:", r.status, rel.id, rel.tag_name);
if (r.status !== 201) { console.log(JSON.stringify(rel).slice(0, 400)); process.exit(1); }

// 2) upload APK asset
const up = await fetch(`https://uploads.github.com/repos/xiaobaiba999/Skip-Ad/releases/${rel.id}/assets?name=adshield-v2.1.38.apk`, {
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
