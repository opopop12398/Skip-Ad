/** v2.1.28 · 创建 GitHub Release（tag v2.1.28 · APK 资产 + versionCode 元数据行） */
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

const APK = process.argv[2] || "/home/z/work/skip-ad-repo/skip-ad-v8/gkd-android/build/outputs/apk/gkd/release/gkd-android-gkd-release.apk";
const sha = createHash("sha256").update(readFileSync(APK)).digest("hex");
const size = statSync(APK).size;
console.log("APK:", APK.split("/").pop(), size, "bytes");
console.log("SHA-256:", sha);

const notes = `## v2.1.28 · 字体双根治 + 昼夜穹顶源码级重制

versionCode: 95000

### 根治（两项顽固问题）
- **字体应用不生效**：点了「使用」按钮翻了状态、但卫士界面字体纹丝不动——根因是 WebView 拦截器对 \`file:///android_asset\`（三斜杠）URL 的 host 判别永不命中，@font-face 的 localfont 请求全部 404。已改为 path 前缀判别——**点「使用」后全界面真换字体**
- **大字体下载失败**：下载通道里的 ghfast.top 对超过 12MB 的文件返回 200 + 截断内容（永远过不了完整性校验）＝静默毒源，已移除；超过 10MB 的四款大字体（思源宋体/汇文明朝体/霞鹜文楷 Lite/975 圆体）改走 **Gitee 附件直连新通道**（实测匿名全量下载 + 哈希校验一致，国内直连不再 403）

### 重制
- **昼夜穹顶开关 100% 源码级复刻**（对照 xiaxia-motion-library note-25 原片逐项移植，显示细节全部摊开不再堆叠）：
  - **14 颗四角辉光星**（原 7 颗圆点）——位置逐一对应原片，各自相位独立闪烁，入夜自上方垂落
  - **双层 10 团云**（原 3 团挤在球钮位）——远/近两层沿轨道底缘全宽散布，入夜整体沉降淡出，另有 7 秒慢漂移
  - **一次性流星**（原 5.2s 机械循环）——切到夜间 0.14s 后精准划过一次（原片同款时机），此后每 6.5s 环境复划
  - **晨昏光**——切换瞬间对角橙粉紫光闪现（两个方向都有，原片 sin 曲线中点峰值）
  - **月球 5 处陨石坑双圈暗斑**（原 3 处）——随月亮滚动滚入
  - 日月球钮三层径向渐变 + 三层同心环境光圈交叉淡化；按压朝行进方向轻探 + 球钮触点涟漪

### 新增
- **拍屏后直达规则页**（#2419）：音量键拍完快照，15 分钟内打开卫士自动落到「自定义规则」页并提示——不用再手动一层层点进去；保存规则成功后也停留在规则页（正在下载更新时自动让路不打断）
- **快照自动限量**（#2370）：本地最多保留最新 12 张，音量下键拍屏不再无上限累积

**建议全量升级（v2.1.25~27 用户务必升级——字体两项顽固问题根治）。**

APK 校验：\`${createHash("sha256").update(readFileSync(APK)).digest("hex")}\` · ${size} bytes`;

// 1) create release
const r = await fetch(`${API}/releases`, {
  method: "POST",
  headers: { ...H, "Content-Type": "application/json" },
  body: JSON.stringify({
    tag_name: "v2.1.28",
    target_commitish: "master",
    name: "v2.1.28 · 字体双根治 + 昼夜穹顶源码级重制",
    body: notes,
    draft: false,
    prerelease: false,
  }),
});
const rel = await r.json();
console.log("release:", r.status, rel.id, rel.tag_name);
if (r.status !== 201) { console.log(JSON.stringify(rel).slice(0, 400)); process.exit(1); }

// 2) upload APK asset
const up = await fetch(`https://uploads.github.com/repos/xiaobaiba999/Skip-Ad/releases/${rel.id}/assets?name=adshield-v2.1.28.apk`, {
  method: "POST",
  headers: { ...H, "Content-Type": "application/vnd.android.package-archive", "Content-Length": String(size) },
  body: readFileSync(APK),
});
const asset = await up.json();
console.log("asset:", up.status, asset.name, asset.size, asset.browser_download_url);
if (up.status !== 201) { console.log(JSON.stringify(asset).slice(0, 400)); process.exit(1); }
console.log("DONE");
