// v2.1.1 意见反馈回复（12h 窗口 6 条：#2108 #2107 #2105 #2092 #2020 #2122）
// 用法: bun scripts/release-tmp/reply-issues-v211.mjs
import { getGhToken } from "../gh-token.mjs";

const TOKEN = getGhToken();
const REPO = "xiaobaiba999/Skip-Ad";
const H = {
  Authorization: `token ${TOKEN}`,
  Accept: "application/vnd.github+json",
  "User-Agent": "skip-ad-reply-v211",
};

const honorReply = (name, pkg) => `感谢反馈「${name} 开屏广告无法跳过」——问题确认：${name} 是荣耀预装应用，两枚社区订阅（奥怪/id667 最新版）都还没有它的开屏规则，社区订阅的「全局开屏」组对厂商预装系统应用默认不生效，所以引擎无处发力。

**v2.1.1 已修复**：官方补充规则已内置（\`${pkg}\` 开屏跳过——文本/描述/ID 三档匹配），升级后自动合入本地订阅即可生效（可在订阅页查看或删除，不想要可关）。

升级方式：App 内「版本」页检查更新，或直接下载 [adshield-v2.1.1.apk](https://github.com/xiaobaiba999/Skip-Ad/releases/download/v2.1.1/adshield-v2.1.1.apk)（国内加速 [ghfast](https://ghfast.top/https://github.com/xiaobaiba999/Skip-Ad/releases/download/v2.1.1/adshield-v2.1.1.apk)）。覆盖安装即升级（数据与授权保留）。升级后如仍跳不过，欢迎再反馈（会自动附诊断日志）。`;

const replies = [
  {
    number: 2108,
    body: honorReply("荣耀音乐", "com.hihonor.cloudmusic"),
  },
  {
    number: 2107,
    body: honorReply("荣耀视频", "com.hihonor.youku.video"),
  },
  {
    number: 2105,
    body: honorReply("荣耀运动健康", "com.hihonor.health"),
  },
  {
    number: 2092,
    body: `感谢反馈「如何关闭已跳过广告的底部弹窗提示」——说明一下：跳过广告时底部弹的「开屏卫士 · 已跳过」提示是**卫士的触发通知**（默认开启，方便你确认卫士在工作），之前版本确实没给你关闭的入口，抱歉。

**v2.1.1 已加开关**：首页「开关」卡片新增「跳过触发提示」——一键关闭（关闭后跳过照常工作，只是不再弹提示）。

升级方式：App 内「版本」页检查更新，或直接下载 [adshield-v2.1.1.apk](https://github.com/xiaobaiba999/Skip-Ad/releases/download/v2.1.1/adshield-v2.1.1.apk)（国内加速 [ghfast](https://ghfast.top/https://github.com/xiaobaiba999/Skip-Ad/releases/download/v2.1.1/adshield-v2.1.1.apk)）。`,
  },
  {
    number: 2020,
    body: `感谢反馈「飞鸟听书无法跳过」——从你附的诊断日志看，引擎在 23:05 曾通过订阅兜底规则成功跳过一次（点击后广告已消失），但 23:29 那次没有命中：社区订阅对飞鸟听书的覆盖不稳定（最新版订阅已移除该应用条目）。

**v2.1.1 已修复**：飞鸟听书（\`cn.longniu.pages\`）官方补充规则已内置，升级后自动合入本地订阅，开屏稳定跳过。

升级方式：App 内「版本」页检查更新，或直接下载 [adshield-v2.1.1.apk](https://github.com/xiaobaiba999/Skip-Ad/releases/download/v2.1.1/adshield-v2.1.1.apk)（国内加速 [ghfast](https://ghfast.top/https://github.com/xiaobaiba999/Skip-Ad/releases/download/v2.1.1/adshield-v2.1.1.apk)）。`,
  },
  {
    number: 2122,
    body: `感谢反馈「更新太频繁，更新五六次才好」——你用的 v8.2.7 是旧版：当时的下载通道在部分网络下不稳定（要多次重试才成功），更新提示也因此反复出现。这个问题在后续版本已系统性修复：

- **v8.2.8+**：下载中断接续（不用从头再来）+ 下载中不再弹更新提示（不打断你）；
- **v8.2.9+**：弱网通道自动切换；
- **v2.1.1（最新）**：更新检查提速（进 App 即见，不用等）+ 大陆加速通道直连。

建议直接升到最新版 [adshield-v2.1.1.apk](https://github.com/xiaobaiba999/Skip-Ad/releases/download/v2.1.1/adshield-v2.1.1.apk)（国内加速 [ghfast](https://ghfast.top/https://github.com/xiaobaiba999/Skip-Ad/releases/download/v2.1.1/adshield-v2.1.1.apk)）——覆盖安装一次即可，之后更新会顺畅得多。版本迭代频率是根据用户反馈驱动的（有修复就发版），介意提示打扰可在通知设置里关闭更新提醒。`,
  },
];

for (const r of replies) {
  const res = await fetch(`https://api.github.com/repos/${REPO}/issues/${r.number}/comments`, {
    method: "POST",
    headers: { ...H, "Content-Type": "application/json" },
    body: JSON.stringify({ body: r.body }),
  });
  console.log(`#${r.number} → ${res.status}`);
  await new Promise((ok) => setTimeout(ok, 800));
}
