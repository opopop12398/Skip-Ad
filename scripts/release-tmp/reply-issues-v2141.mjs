#!/usr/bin/env bun
/**
 * v2.1.41 反馈答复脚本（CLAUDE.md §五.9 反馈答复纪律——PAT 恢复后执行）。
 * 目标：#2816 / #2817 / #2823 三条 24h 内反馈（引擎日志类由 gardener 归并处理）。
 * 凭据链：SKIPAD_GH_TOKEN / GH_TOKEN / GITHUB_TOKEN 环境变量 → ~/.config/skip-ad/gh-token
 * → 仓库根 local-gh-token（scripts/gh-token.mjs 三级链）。
 * 用法：bun run scripts/release-tmp/reply-issues-v2141.mjs [--apply]
 *   （默认 dry-run 只打印；--apply 实际提交评论）
 */
import { getGhToken } from "../gh-token.mjs";

const REPO = "xiaobaiba999/Skip-Ad";
const VERSION = "2.1.41";

const REPLIES = [
  {
    issue: 2816,
    body: `**已修复，随 v2.1.41 发布** ✅

**根因**：v2.1.39 为微信小程序广告新增的规则组里，插屏广告的「点击[跳过]」规则带了 800ms 点击延迟（当时为防误触加的）——跳过按钮已经找到了却要等 0.8 秒才点，加上调度就成了您看到的「5秒开屏2秒后才跳过」。

**修复**：命中即点（延迟归零），恢复「开屏就跳」；同时把结构关闭钮的延迟 300ms→100ms。存量设备升级 v2.1.41 后规则自动替换为提速版。

**获取**：应用内「版本页 → 检查更新」直接更新，或[直链下载](https://gitee.com/zhao-zhao-lu123/skid-ad/raw/cdn/adshield-v2.1.41.apk)（大陆直连）覆盖安装。

如果您说的是拼多多 App 内的商品详情页视频讲解窗口（日志里该规则工作正常），那是局部广告规则按设计在点关闭——如误触请再反馈，附一句「点到了什么」。`,
  },
  {
    issue: 2817,
    body: `**已修复，随 v2.1.41 发布** ✅

**根因**：您设备上的小程序广告关闭钮不是标准 GDT 容器结构（v2.1.39 的结构规则匹配不到），且网页类小程序（WebView 容器）不在规则的活动页清单里——所以零触发。

**修复**：①新增「vid 关闭钮」变体档（按控件 id 匹配关闭钮，≤130px 小钮闸防误触）；②网页小程序（WebViewUI）纳入两组规则的射程。

**配合**：v2.1.41 同时把小程序跳过提速（#2816 的 800ms 延迟根治——开屏就跳）。

**获取**：应用内检查更新，或[直链下载](https://gitee.com/zhao-zhao-lu123/skid-ad/raw/cdn/adshield-v2.1.41.apk)覆盖安装。

如果升级后仍有不跳的小程序广告：广告页面按**音量下键**拍一张快照，到「功能 → 规则 → 自定义规则」里对着截图点一下那个按钮就能自建规则（新版的截图点选——任何看得见的按钮都能选）；也可以直接反馈截图给我们补规则。`,
  },
  {
    issue: 2823,
    body: `**已修复，随 v2.1.41 发布** ✅

**根因**：订阅源对支付宝是应用级整体禁用状态（上游作者默认关闭了支付宝的全部规则组——您的日志里支付宝零触发正是这个原因），而官方补充规则此前没有覆盖支付宝。

**修复**：v2.1.41 官方补充规则合入支付宝开屏广告组（跳过文案 + 关闭文案 + 控件 id + 图标 X 结构四路匹配；仅冷启动 10 秒窗口内生效，首页/支付页零打扰）。

**获取**：应用内检查更新，或[直链下载](https://gitee.com/zhao-zhao-lu123/skid-ad/raw/cdn/adshield-v2.1.41.apk)覆盖安装。

如果升级后支付宝开屏仍不跳：广告页面按**音量下键**拍快照反馈给我们，或用新版「截图点选」自己点一下那个按钮建规则。`,
  },
];

const token = getGhToken();
if (!token) {
  console.error("✗ 无可用 GitHub 令牌（三级凭据链全空）——PAT 恢复后重跑本脚本补答（CLAUDE.md §五.9 BLOCKED 纪律）");
  process.exit(1);
}
const apply = process.argv.includes("--apply");
for (const r of REPLIES) {
  if (apply) {
    const res = await fetch(`https://api.github.com/repos/${REPO}/issues/${r.issue}/comments`, {
      method: "POST",
      headers: {
        Authorization: `token ${token}`,
        Accept: "application/vnd.github+json",
        "Content-Type": "application/json",
      },
      body: JSON.stringify({ body: r.body }),
    });
    console.log(`#${r.issue}: ${res.status} ${res.ok ? "OK" : await res.text()}`);
  } else {
    console.log(`[dry-run] #${r.issue} → ${r.body.length} 字答复就绪`);
  }
}
