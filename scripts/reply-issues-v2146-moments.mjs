#!/usr/bin/env node
/**
 * reply-issues-v2146-moments.mjs — 2026-12-18 朋友圈诊断轮答复
 * （#3030/#2969/#2967 朋友圈不跳 + #3028 vivo 无障碍/特权引导，4 Issue）
 *
 * 本轮修复本体：VendorSplashRules 批次 v13（RULES_VERSION 12→13）——
 * 微信朋友圈精准组默认开启（enable:false→true）+ 存量设备
 * upgradeWechatMomentsGroupToV13 按组名精确替换（用户改动/删除/手动
 * 开过一概尊重不覆盖），随 v2.1.46 发布。
 *
 * 根因（证据链）：三位用户（vivo V2408A · Android 17 · v2.1.45 /
 * HUAWEI PLA-AL10 · Android 12 · v2.1.44 ×2）引擎日志均为
 * 「已停用组[分段广告-朋友圈广告/…等43-46组]」——v2.1.20 #2302 治理时
 * 上游组因误触停用 + 官方精准版设计为 opt-in（enable:false，订阅页手动
 * 开），普通用户不知道入口 → 组停用 → 引擎不评估 → 朋友圈广告无人管。
 * PLA-AL10 设备其他应用拦截正常（累计 464），排除引擎/环境因素；
 * #2302 治理后全库无一条朋友圈误触反馈 vs 4 条不跳实锤 → opt-in
 * 语义与用户预期错位，v13 终局翻转默认开。
 *
 * 执行状态（本轮）：运维令牌 ~/.config/skip-ad/gh-token 与 Gitee 令牌
 * ~/.gitee-token 在本轮沙箱缺失，答复与卫士内回复推送均 BLOCKED——
 * 凭据恢复后按下方三步执行即可（v2146 同款惯例）。
 *
 * 执行三步（凭据恢复后）：
 *   1. node scripts/reply-issues-v2146-moments.mjs
 *   2. node scripts/gen-replies-json.mjs
 *   3. bash scripts/push-extras-branch.sh        # 卫士内回复红点（Gitee extras）
 *
 * 凭据：经 scripts/gh-token.mjs（env / ~/.config/skip-ad/gh-token / 仓外回退）。
 */
import { getGhToken } from "./gh-token.mjs";

const token = getGhToken();
const REPO = "xiaobaiba999/Skip-Ad";
const headers = { Authorization: `Bearer ${token}`, Accept: "application/vnd.github+json", "User-Agent": "skip-ad-replies-v2146-moments" };

const DL2145 = `\n\n---\n**当前版本直链（v2.1.45）**：[Gitee 直链（免 VPN）](https://gitee.com/zhao-zhao-lu123/skid-ad/releases/download/v2.1.45/adshield-v2.1.45.apk) · [全部下载通道见 README](https://github.com/xiaobaisha999/Skip-Ad#%EF%B8%8F-%E4%B8%8B%E8%BD%BD%E4%B8%8E%E5%AE%89%E8%A3%85)（同签名覆盖安装，授权与数据全保留）`;
const V2146 = `**v2.1.46 发布后**：卫士「关于/版本」页会收到更新提示，或见 [GitHub Releases](https://github.com/xiaobaisha999/Skip-Ad/releases) 与 [Gitee 发布页](https://gitee.com/zhao-zhao-lu123/skid-ad/releases)（大陆直连）`;

const replies = [
  // ═══ 朋友圈广告不跳（#3030/#2969/#2967）——本批修复本体（批次 v13）═══
  [3030, `**已定位 + 修复将随 v2.1.46 发布——这次不是让您去找开关，我们把开关装成默认开**

您这份日志把根因钉死了：朋友圈广告规则组在您的订阅里处于**停用**状态（日志「已停用组[分段广告-朋友圈广告 等46组]」）——引擎在扫、别的应用也正常，唯独朋友圈这个组没人让它开工，所以广告一直没人管。

为什么停用：这是 v2.1.20 治理朋友圈「误触」时留下的保守设计——当时上游规则确实会误点普通动态，我们做了精准安全版但设计成「需要到订阅规则页手动开启」。普通用户根本不知道有这个开关，结果就是像您一样「装了、开了无障碍、还是不跳」。

**v2.1.46 的修复**：官方精准版朋友圈规则组**默认开启**（精准版自上线以来零误触反馈——文字/结构点击 + 广告标记锚定坐标限 3 次 + 返回键只救广告落地页，误触面已结构性剪除）。升级后无需任何操作；**不想跳朋友圈广告的话**，订阅规则页搜「微信」可随时停用该组。${V2146}${DL2145}`],

  [2969, `**已定位 + 修复将随 v2.1.46 发布——根因找到了：不是识别不了，是这个规则组压根没上班**

您的日志非常关键：设备引擎整体是好的（其他应用的广告都正常拦截，累计 464 次），唯独朋友圈——日志里「已停用组[分段广告-朋友圈广告 等43组]」，即朋友圈规则组处于停用状态，引擎对朋友圈页面不做任何处理。中英文广告都不跳的原因在这里：**组停用与广告语言无关**。

这个停用是 v2.1.20 治理误触时的保守设计（安全精准版要求去订阅规则页手动开启——这个入口对普通用户太隐蔽了）。v2.1.46 起官方精准版**默认开启**（该版自上线以来零误触反馈，误触面已结构性剪除），升级即生效、无需任何操作。不想跳朋友圈广告可在订阅规则页搜「微信」停用该组。${V2146}${DL2145}`],

  [2967, `**同您 7 分钟前那条（#2969）——根因一致：朋友圈规则组处于停用状态，v2.1.46 起默认开启**

您的日志证实引擎与无障碍都正常（其他应用拦截累计 464），唯独朋友圈规则组被停用（v2.1.20 治理误触时的保守设计——精准版需手动开启，入口太隐蔽）。v2.1.46 起官方精准版朋友圈组**默认开启**，升级即生效。详见 #2969 的答复。${V2146}${DL2145}`],

  // ═══ #3028 无障碍/特权服务打不开（vivo Android 17）——引导 ═══
  [3028, `**已收到 + 日志已读——分两件事说：先开无障碍（它是引擎的眼睛），特权服务开不了不耽误跳广告**

1. **无障碍打不开**（vivo · Android 17）：请走系统设置 → 快捷与辅助（或「更多设置」）→ 无障碍 → 找到「开屏卫士」→ 开启。vivo/Android 17 上常见拦路虎：
   - 如果开关点了弹回：回到 设置 → 应用 → 应用管理 → 开屏卫士 → 应用详情里找「**受限的设置**」→ 改为允许，再回去开无障碍；
   - 开了又自动关：应用详情 → 省电策略 → 允许后台高耗电/无限制，并在最近任务里锁定开屏卫士。
2. **特权服务**：它和无障碍是配合关系不是二选一——无障碍是引擎的眼睛和手（必须开），特权是更高权限的点击执行方式。**无障碍开了广告就能跳**，特权连不上不影响主功能。

另外从您的日志看，开卫士后点一下首页的总开关（「暂停防护」若是暂停状态，规则会整体不执行——日志里它还是暂停态）。开好无障碍 + 总开关后，朋友圈广告从 v2.1.46 起默认会跳（本轮已把朋友圈规则组改为默认开启，见 #3030 答复）。${V2146}${DL2145}`],
];

if (!token) {
  console.error("✗ 缺少 GitHub 凭据：设 GITHUB_TOKEN / SKIPAD_GH_TOKEN 或写 ~/.config/skip-ad/gh-token（本轮 BLOCKED，凭据恢复后重跑）");
  process.exit(2);
}

let ok = 0, fail = 0;
for (const [n, body] of replies) {
  const r = await fetch(`https://api.github.com/repos/${REPO}/issues/${n}/comments`, {
    method: "POST",
    headers: { ...headers, "Content-Type": "application/json" },
    body: JSON.stringify({ body }),
  });
  const j = await r.json().catch(() => ({}));
  if (r.ok) { ok++; console.log(`✓ #${n} 已回复 ${j.html_url}`); }
  else { fail++; console.log(`✗ #${n} 失败 ${r.status} ${j.message || ""}`); }
  await new Promise((res) => setTimeout(res, 600));
}
console.log(`完成：${ok} 成功 / ${fail} 失败`);
console.log(`后续两步（卫士内回复红点）：node scripts/gen-replies-json.mjs && bash scripts/push-extras-branch.sh`);
if (fail > 0) process.exit(1);
