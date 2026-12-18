#!/usr/bin/env node
/**
 * reply-issues-2913-fix.mjs — 2026-12-19 #2913 修复轮答复（纠错 + 修复说明）
 *
 * 本轮修复（main 3aa139e，随下一版发布）：孤儿订阅删除入口——
 * 全桥 87 方法此前无任何订阅行删除入口，漏网的 86/233 行永久卡死。
 * 新增「订阅规则分类」卡片删除按钮（原生保护规则：现行种子 667 与
 * 本地订阅不可删；86/233 等远端孤儿可删）。
 *
 * 本答复同时纠错：fb200 轮答复引导的「卫士 → 订阅管理」入口不存在
 * （当时全 App 无任何订阅删除入口）——如实承认并给出正确路径。
 *
 * 执行三步（凭据就位后）：
 *   1. node scripts/reply-issues-2913-fix.mjs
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
  "User-Agent": "skip-ad-replies-2913-fix",
};

const body = `**先纠错，再说进展——上次让您去「订阅管理」删订阅，是我们指错了路**

复查代码后确认：当时整个卫士**没有任何订阅删除入口**（我们查了全部 87 个原生桥方法，一个删订阅的都没有）——上一条答复里说的「卫士 → 订阅管理 → 删除」这个页面不存在，抱歉给您添了折腾。

**这轮我们把这个入口真正做出来了（将随下一版发布）**：升级后在 **功能 → 规则 → 订阅规则分类** 页面，每个订阅卡片的标题行会有「删除订阅」按钮——您设备上那两个不停报「订阅更新失败」的旧订阅（#86 / #233）点一下、确认，即删干净：规则组立刻退出评估，「订阅更新失败」日志随之消失，扫描耗电也会降一点。主订阅和本地自定义规则有保护、删不掉，不会误伤。

**为什么要等下一版**：您的日志帮我们确认了这两个订阅是老版本时期遗留下来的（它们的源地址已经失效停更），我们翻遍了所有历史版本的安装包和档案，确认所有官方渠道下发的地址都已在自动清理名单里——您这两个的地址来源已无法考证，自动清理够不着，所以把删除权直接交还给您最稳妥。新版本发布后您会收到更新提示，也可以随时在版本页手动检查。`;

const res = await fetch(`https://api.github.com/repos/${REPO}/issues/2913/comments`, {
  method: "POST",
  headers: { ...headers, "Content-Type": "application/json" },
  body: JSON.stringify({ body }),
});
if (res.status === 201) {
  const data = await res.json();
  console.log(`✅ #2913 已答复：${data.html_url}`);
} else {
  const text = await res.text();
  console.error(`❌ #2913 答复失败 HTTP ${res.status}：${text.slice(0, 300)}`);
  process.exit(1);
}
