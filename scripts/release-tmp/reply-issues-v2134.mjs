/** v2.1.34 公开版 · 反馈答复（#2640 首页暂停防护失效 / #2630 部分应用跳不过）
 * CLAUDE.md §六.9：每轮按反馈实现修复后必须在对应 Issue 答复（根因 + 修复 + 获取方式）。 */
import { getGhToken } from "../gh-token.mjs";

const TOKEN = getGhToken();
const API = `https://api.github.com/repos/xiaobaiba999/Skip-Ad`;
const H = {
  Authorization: `Bearer ${TOKEN}`,
  Accept: "application/vnd.github+json",
  "User-Agent": "skip-ad-instant-engine",
  "Content-Type": "application/json",
};

const replies = [
  {
    issue: 2640,
    body: `小卫士收到！这个反馈直击要害——**「暂停防护」点了跟没点一样**，已定位并根治 🛡️

**根因（源码级）**：首页「暂停防护」此前只写了一个「不执行点击」的设置，但引擎的规则匹配管线**根本不读这个设置**——暂停后服务照跑、规则照评、广告照跳，按钮看起来毫无作用。您在联通 App 里看到的正是这个：点了暂停，开屏照样被跳。

**修复（v2.1.34 已发布）**：暂停按钮升级为**真总闸**——暂停时同时关闭「规则匹配」与「自动点击」：不匹配、不点击、不评估，暂停期间近零耗电；恢复时一键全开。启动时还会自动把历史遗留的错位状态拉齐（老版本升级上来也不会再出现"暂停了还跳"）。

**升级后可直接验证**：点首页「暂停防护」→ 打开任一有开屏广告的应用，广告**不再被跳过**；点「恢复防护」→ 即刻恢复跳过。

**获取方式**：App 内「版本」页 → 检查更新 → 直接升级（v2.1.34 · versionCode 96600）。`,
  },
  {
    issue: 2630,
    body: `小卫士收到！「某些应用有时候跳不过」主要有两个原因，都有对应解法 🛡️

**原因①**：订阅规则库对个别应用（尤其华为浏览器这类厂商内置应用）覆盖不全，或规则组被订阅作者默认关停（规则在库里但没启用）。
**原因②**：个别广告窗口出现极快，规则还没来得及命中。

**v2.1.34 的改善**：弹窗/插屏类规则改为**默认开启**（全屏、局部、更新、评价、青少年、通知、权限七大常用分类在升级时自动开启），并新增「无障碍也让路」（名单内应用前台时无障碍服务自动让路，防银行类检测）。

**仍跳不过的应用，推荐自救两步**：
1. 升级到 v2.1.34（App 内「版本」页 → 检查更新）；
2. 用**拍屏选点**生成专属规则：功能 → 自定义规则 → 从屏幕快照选 → 进入广告界面按**音量下键**拍屏 → 点选广告上的关闭按钮，10 秒生成规则（对浏览器开屏同样有效）。

**获取方式**：App 内「版本」页 → 检查更新 → 直接升级（v2.1.34 · versionCode 96600）。`,
  },
];

for (const r of replies) {
  const res = await fetch(`${API}/issues/${r.issue}/comments`, {
    method: "POST",
    headers: H,
    body: JSON.stringify({ body: r.body }),
  });
  const out = await res.json();
  console.log(`#${r.issue}: ${res.status} ${res.status === 201 ? "✓ 已答复" : JSON.stringify(out).slice(0, 200)}`);
}
console.log("DONE");
