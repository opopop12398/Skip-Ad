// #346 意见反馈回复（跳过太慢 · 翼支付 · HONOR PCT-AL10）
// 用法：bun scripts/reply-issue-346.mjs [--yes]（默认 dry-run 打印正文）
// 依据：#346 反馈正文 + #348 同设备手动上传引擎日志（2026-11-30 01:2x UTC）
import { getGhToken } from "./gh-token.mjs";

const token = getGhToken();
const REPO = "xiaobaiba999/Skip-Ad";
const ISSUE = 346;
const headers = {
    Authorization: `Bearer ${token}`,
    Accept: "application/vnd.github+json",
    "User-Agent": "skip-ad-feedback",
};
const yes = process.argv.includes("--yes");

const body = `## 日志已分析（v8.1.3 · HONOR PCT-AL10）——开屏跳过在工作；「APP 内弹框不跳」是订阅规则组默认停用，开启即生效

感谢反馈！你同时手动上传的引擎日志（#348）信息量很大，逐条回应：

### 1️⃣ 翼支付开屏广告：跳过在工作（日志实锤）

| 日志证据 | 结论 |
|---|---|
| 23:25:40 执行动作（翼支付 · 开屏广告-全局）：clickNode · **成功，耗时 53ms** | 开屏命中订阅规则并出手 |
| 23:40:19 / 09:24:07 同规则再次 clickNode · **成功（41~63ms）** | 每次冷启动都正常跳过 |
| 跳过结果确认：目标消失 + 页面切换 · 25s 内取得证据 | 跳过闭环完成 |

**「有时还不会跳」**：日志中未命中的场景（如华为应用市场开屏 122 轮未命中）属于**该 App 的规则未覆盖**——不同 App 接入的开屏 SDK 不同，遇到时在「我的 → 意见反馈」选「广告没跳过」并附日志，我们按日志补规则。

### 2️⃣ 「APP 内的弹框不会跳」——根因已定位：弹窗规则组默认停用（可自行开启）

你的日志里这行是关键：

> 🧱 规则未参与评估（com.chinatelecom.bestpayclient）：**已停用组[更新提示 / 全屏广告-弹窗广告 / 局部广告-悬浮窗小广告 / 全屏广告-年底积分活动弹窗 / 功能类-自动签到 等 9 组]**

翼支付的弹窗类规则**在你的订阅里是关着的**——这是订阅作者的保守默认（弹窗类规则容易误触正常弹窗，所以默认只开「开屏广告」类）。开启方法：

**应用页 → 翼支付 → 打开「全屏广告-弹窗广告」「局部广告-悬浮窗小广告」等组**（应用页顶部可切换所属订阅，各组带具体规则说明，可按需逐组开启）

开启后 App 内弹框即可自动处理。

### 3️⃣ 「开屏跳过太慢」——与本机规则量相关，已在优化清单

你的设备同时启用 3 个订阅共 **1695 款应用**的规则，Android 10 机型上评估轮次出现较多匹配超时（日志中翼支付页面 459 轮评估 408 轮超时）。这是已知的性能优化项（v8.1.2 轮已做过一轮热路径提速，仍在继续）；如果更在意速度，可精简订阅（如只保留覆盖面最广的 id667，关闭重复订阅）——同 SDK 的 App 多个订阅会重复评估。

### 已跟进的修复（下一版本生效）

本轮 12 小时日志扫描发现你日志中的「订阅更新失败」在多台大陆设备复现（订阅源 pages.dev / cdn.jsdelivr 通道在部分运营商网络不可达）——**已切换为大陆可靠通道并加入自动迁移**（现有安装下次启动自动切换，无需重装）。

再次感谢详细的环境信息与日志！`;

if (!yes) {
    console.log(body);
    console.log("\n── DRY-RUN（--yes 发布）──");
    process.exit(0);
}
const r = await fetch(`https://api.github.com/repos/${REPO}/issues/${ISSUE}/comments`, {
    method: "POST",
    headers: { ...headers, "Content-Type": "application/json" },
    body: JSON.stringify({ body }),
});
console.log(r.ok ? "✓ 已回复 #" + ISSUE : "✗ 失败 " + r.status + " " + (await r.text()).slice(0, 300));
