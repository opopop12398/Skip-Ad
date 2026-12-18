#!/usr/bin/env node
/**
 * reply-issues-fb200.mjs — 2026-12-18 最新 200 条反馈专项治理答复轮（2 Issue）
 * （#2982 未答复的功能建议 + #2913 漏网种子行设备的清理引导）
 *
 * 背景（fb200 专项）：200 条反馈中 32 条意见反馈 31 条已有官方答复，本轮补齐
 * 剩余 1 条（#2982）；另 #2913 引擎日志实证该设备订阅 86/233 漏网（removedSeeds
 * 未命中其 updateUrl）导致三订阅并行评估 + 更新持续失败——代码侧已加诊断
 * 日志（subscription_removed_seed_kept / subscription_update_failed 带 URL），
 * 用户侧给出手动清理指引（订阅管理删除两个失效源）。
 *
 * 执行三步（凭据就位后）：
 *   1. node scripts/reply-issues-fb200.mjs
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
  "User-Agent": "skip-ad-replies-fb200",
};

const replies = [
  // ═══ #2982 功能建议：坐标/智慧岛式兜底 ═══
  [
    2982,
    `**建议已收到，感谢——这个想法我们认真评估过，说下结论与原因**

您想要的是类似智慧岛的「手动指定坐标点掉」能力，用来兜住规则识别不到的广告。这个需求真实存在（部分广告就是没有可识别的控件，只有画面），但我们暂时不做成首页常驻功能，原因有二：

1. **安全红线**：纯坐标点击没有控件校验，广告位一旦换布局（换机、App 改版、横竖屏）就会点进广告本体——这恰恰是我们在豆瓣规则上付出过惨痛代价的形态（用户被直接拉起淘宝/京东，最后全量剪除了盲坐标规则，定案「宁可不跳，绝不点进广告」）。
2. **已有更稳的替代**：您现在就能用的两条路——
   - **自定义规则**：功能 → 规则 → 自定义规则，广告出现时**按一下音量下键拍快照**，在快照里点选广告上的关闭按钮即可生成规则（比纯坐标多了控件锚定，换机不失效）；
   - **规则缺口直接报给我们**：遇到识别不到的广告，音量下键拍快照 + 意见反馈发来，我们补进订阅规则，所有用户一起受益。

坐标兜底已记入需求池；若后续做，形态也会是「快照锚定 + 相对坐标」而非裸坐标，不会单独上线首页。再次感谢建议——这类「怎么兜底」的思路正是我们迭代的方向。`,
  ],

  // ═══ #2913 漏网种子行：手动清理引导 ═══
  [
    2913,
    `**从您这份日志里发现了一个该清理没清理掉的问题，先谢过这份上传**

您的设备上同时跑着**三个订阅源**（667 + 86 + 233）——后两个早已停止维护，本该在升级时自动移除，但它们的历史地址没被认出来（我们这边的移除清单不全），所以一直留着：不仅每次更新都失败刷「订阅更新失败」日志，三个源的规则一起评估还会白白多耗电。

**一步清理（30 秒）**：卫士 → 订阅管理 → 把 **#86** 和 **#233** 两个订阅删掉（保留 #667 与本地订阅即可——667 已完整覆盖这两个源的有效规则）。删完后「订阅更新失败」会消失，扫描耗电也会降一截。

我们已经改进了下一版的日志（订阅失败会直接带上源地址）——之后再有类似漏网，一次反馈就能定位补全。如果删掉后还有什么异常，欢迎再反馈。`,
  ],
];

// ─── 执行 ───
const only = process.argv[2] ? Number(process.argv[2]) : null;
let ok = 0;
let fail = 0;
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
console.log(`\\n完成：成功 ${ok} · 失败 ${fail}${only !== null ? `（仅 #${only}）` : "（全部）"}`);
if (fail > 0) process.exit(1);
