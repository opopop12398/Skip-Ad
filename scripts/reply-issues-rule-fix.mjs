#!/usr/bin/env node
/**
 * reply-issues-rule-fix.mjs — 2026-12-19 规则不生效专项答复轮（2 Issue）
 * （#3119 朋友圈规则开了没用 + #3120 oopz 开屏点击无效）
 *
 * 本轮修复（main 4012fc9，随下一版发布）：无效点击自愈补点——
 * EngineActionEffectTracker 判定「成功点击后广告仍在」时自动补点一次
 * （每窗口至多一次，配额/冷却照常校验）。#3119 实锤同窗口第二次点击
 * 即成功；#3120 的 🔁点击后广告疑似仍在 形态同族。
 *
 * 执行三步（凭据就位后）：
 *   1. node scripts/reply-issues-rule-fix.mjs
 *   2. node scripts/gen-replies-json.mjs
 *   3. bash scripts/push-extras-branch.sh --skip-fonts   # Gitee 侧需 ~/.gitee-token
 *
 * 凭据：经 scripts/gh-token.mjs（env / ~/.config/skip-ad/gh-token / 仓外回退）
 * ——令牌永不入脚本/仓库/APK（docs/SECURITY.md R1-2026-11-29）。
 */
import { getGhToken } from "./gh-token.mjs";

const token = getGhToken();
const REPO = "xiaobaiba999/Skip-Ad";
const headers = {
  Authorization: `Bearer ${token}`,
  Accept: "application/vnd.github+json",
  "User-Agent": "skip-ad-replies-rule-fix",
};

const NEXT_VER = `**将随下一版发布**：卫士「关于/版本」页会收到更新提示（或见 [GitHub Releases](https://github.com/xiaobaiba999/Skip-Ad/releases)）。`;

const replies = [
  // ═══ #3119 朋友圈规则开了没用（含小程序二次点击实证）═══
  [
    3119,
    `**您的日志帮我们抓到了一个真问题，已修复（${NEXT_VER}）**

先说您看到的现象：朋友圈/小程序规则**确实是开启并且在跑的**——您 02:31 的小程序开屏就是规则命中并点击了。问题是：**第一次点击「成功发出」但广告没关掉，5 秒后规则再次命中、第二次点击才把广告关掉**。您手动等的那 5 秒，就是缺陷本体。

**根因**：无障碍点击有个已知短板——点击手势「派发成功」不代表广告 App「认账」（部分广告 SDK 会忽略合成点击）。以前卫士点完一次就记「完成」了，哪怕广告还在。

**这版修复**：引擎现在会盯着点击结果——**如果点击后广告还在屏上（同规则仍命中），自动补点一次**（每屏至多一次、防连点；配额和冷却限制照常生效，不会乱点）。您这台设备上「第二次点击就成功」的实证说明：把那 5 秒从您手里接过来自动完成，就是正解。

**朋友圈说明**：朋友圈广告您这份日志里只有开启记录、没有命中记录——那是另一类问题（新版微信的朋友圈广告控件结构变了，规则够不着），需要您在朋友圈广告页面**按一下音量下键拍快照**发给我们，才能对着新版结构补精准规则。`,
  ],

  // ═══ #3120 oopz 开屏点击无效 ═══
  [
    3120,
    `**已定位 + 已修复（${NEXT_VER}）——您的日志把问题拍在了桌面上**

您 03:22 的 Oopz 开屏：规则**命中了、也点击了**（日志两次「执行动作 · 成功」），但紧接着两条「🔁点击后广告疑似仍在」——点击发出去了，广告 App 没理。这是无障碍合成点击的已知短板：部分广告 SDK 会忽略这类点击，尤其 Oopz 这类用 WebView 渲染开屏的应用。

**这版修复**：引擎新增点击结果自检——**点击后广告还在（同规则仍命中）就自动补点一次**。您日志里「点击成功→0 秒后仍在→再次命中」的形态正是它要治的：第一次没点动，第二次大概率就点动了（同场景用户实锤：微信小程序第二次点击即成功）。

**如果升级后仍不跳**：按一下**音量下键**拍个快照（广告在屏上时）通过意见反馈发我们——Oopz 的开屏结构我们需要真实快照才能补精准规则，不猜。`,
  ],
];

const only = process.argv[2] ? Number(process.argv[2]) : null;
let ok = 0, fail = 0;
for (const [number, body] of replies) {
  if (only !== null && number !== only) continue;
  try {
    const res = await fetch(`https://api.github.com/repos/${REPO}/issues/${number}/comments`, {
      method: "POST",
      headers: { ...headers, "Content-Type": "application/json" },
      body: JSON.stringify({ body }),
    });
    if (res.status === 201) {
      const data = await res.json();
      console.log(`✅ #${number} 已答复：${data.html_url}`);
      ok++;
    } else {
      const text = await res.text();
      console.error(`❌ #${number} 答复失败 HTTP ${res.status}：${text.slice(0, 200)}`);
      fail++;
    }
  } catch (e) {
    console.error(`❌ #${number} 网络异常：${e.message}`);
    fail++;
  }
}
console.log(`\\n完成：成功 ${ok} · 失败 ${fail}`);
if (fail > 0) process.exit(1);
