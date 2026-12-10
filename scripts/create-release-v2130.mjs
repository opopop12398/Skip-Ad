/** v2.1.30 · 创建 GitHub Release（tag v2.1.30 · APK 资产 + versionCode 元数据行） */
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

const APK = "/home/z/my-project/skip-ad-repo/dist/adshield-v2.1.30.apk";
const sha = createHash("sha256").update(readFileSync(APK)).digest("hex");
const size = statSync(APK).size;
console.log("APK:", APK.split("/").pop(), size, "bytes");
console.log("SHA-256:", sha);

const notes = `## v2.1.30 · 召回修复 + 拍屏直达 + 全面流畅优化

versionCode: 96100

> v2.1.29 已召回——该版「触摸优化（特权服务）」模块按用户指令取消，请 v2.1.29 用户立即升级本版（覆盖安装即可）。

### 更新内容

- 音量下键拍屏成功后**自动切回卫士「新增规则」页**并展开快照选择器——点一下要跳的按钮即建规则，不用再手动层层点进去
- 音量下键拍屏 **1 分钟未再拍自动关闭**（防忘记导致无法正常减音量）
- 取消「触摸优化（特权服务）」模块（v2.1.29 引入，本版下架）
- 弹出消息框整体提亮（暗色弹窗不再发黑发暗）
- 输入框点击后**键盘弹出/底栏掉帧根治**
- 两个昼夜按钮**点击顿挫根治**（辉光静态化 + 快起曲线，切换即跟手）
- 日出日落**按你的实际位置精算**（深色设置页可一键授权定位；不授权仍按时区估算，每日动态）
- 版本通知经常不弹出的双根因修复（弱网重试 + 排队保底释放）

### 说明

- 定位授权仅在你主动点击「使用我的位置精算」时弹出，只读取系统最近一次位置（不发起定位、不后台耗电）。
- v2.1.28 及以下用户建议全量升级（v2.1.28 字体双根治与本版叠加生效）。

**建议 v2.1.29 用户立即升级。**

APK 校验：\`${sha}\` · ${size} bytes`;

// 1) create release
const r = await fetch(`${API}/releases`, {
  method: "POST",
  headers: { ...H, "Content-Type": "application/json" },
  body: JSON.stringify({
    tag_name: "v2.1.30",
    target_commitish: "main",
    name: "v2.1.30 · 召回修复 + 拍屏直达 + 全面流畅优化",
    body: notes,
    draft: false,
    prerelease: false,
  }),
});
const rel = await r.json();
console.log("release:", r.status, rel.id, rel.tag_name);
if (r.status !== 201) { console.log(JSON.stringify(rel).slice(0, 400)); process.exit(1); }

// 2) upload APK asset
const up = await fetch(`https://uploads.github.com/repos/xiaobaiba999/Skip-Ad/releases/${rel.id}/assets?name=adshield-v2.1.30.apk`, {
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
