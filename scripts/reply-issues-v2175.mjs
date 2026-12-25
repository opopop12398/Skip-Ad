import { getGhToken } from "./gh-token.mjs";

const token = getGhToken();
const REPO = "xiaobaiba999/Skip-Ad";
const headers = { Authorization: `Bearer ${token}`, Accept: "application/vnd.github+json", "User-Agent": "skip-ad-replies-v2175" };

const DL = `\n\n---\n**升级下载（v2.1.75 · 正式版）**：卫士「版本」页检查更新即可（同签名覆盖安装，无障碍授权与本地数据全保留）；也可直接下载 [adshield-v2.1.75.apk（GitHub Release）](https://github.com/xiaobaiba999/Skip-Ad/releases/download/v2.1.75/adshield-v2.1.75.apk)。`;

const replies = [
  [3631, `**已支持：v2.1.75 新增了「手动创建规则 + 强制坐标」——不用拍快照也能建规则**

您遇到的「快照提示页面不能采集 / 无法确认归属」正是这次整改的重点：v2.1.75 在「规则 → 自定义规则 → 手动创建规则」（或应用详情右下角「+」）新增了备用入口：
- 可直接填写 **GKD 选择器**、**按钮文案** 或 **控件 ID**；
- 也可直接填写 **屏幕百分比强制坐标**（横坐标/纵坐标 0-100），填完保存即生效——快照拿不到图或认不出归属时，按按钮在屏幕上的大致位置算个百分比就能点。

用法：进入广告页记住跳过/关闭按钮的位置 → 规则 → 自定义规则 → 新建手动规则 → 选「强制坐标」→ 按屏幕比例填横/纵坐标（如右上角约 90/8）→ 保存后回到广告页即自动点击。${DL}`],

  [3633, `**自定义规则入口保留，并且 v2.1.75 补了不用快照的手动写法**

不会把自定义规则关掉：快照学习仍在，但不再是唯一入口。v2.1.75 在「规则 → 自定义规则 → 手动创建规则」（或应用详情右下角「+」）新增原生表单：
- 简单规则可直接写 **GKD 选择器 / 按钮文案 / 控件 ID**；
- 不想写选择器也可用 **强制坐标**（屏幕百分比 0-100，横/纵坐标）；
- 保存后立即生效，可随时在自定义规则列表启停、编辑或删除。

快照只是「自动取节点」的便利路径，页面不能采集或提示无法确认归属时，用这个手动入口即可。${DL}`],

  [3636, `**已定位并修复（与 #3637 为同一次反馈的重复提交）**

您的日志显示：「AppBrandUI00」 上 667/666/557/825 的「开屏广告-微信小程序」与 777「🧩小程序-开屏广告-跳过」同时命中——777 已确认跳过成功，但 667 带 800ms 延迟又连点了 3 次，造成「疑似仍在/异常跳转」；同时本地 v9 的跳过档把多个 OR 变体写进 「matches」（引擎按 AND 判定），真实跳过钮只有 text 或只有 desc 时会静默失配。

v2.1.75 已修复：
1. 本地小程序规则升级 v10：跳过/关闭广告档改为 「anyMatches」（text / desc / vid skip 任一命中即点），并补「跳过此广告 / 关闭此广告」等变体；
2. 重复组治理只停用 667 系「开屏广告-微信小程序」，保留 777「🧩小程序-开屏广告-跳过」兜底，消除并发连点；
3. 同内容 60 秒内重复反馈自动去重（所以 #3636/#3637 这次重复提交也在本版一起修了）。

升级后无需手动设置；如还有某个小程序不跳，音量下键拍快照后意见反馈即可。${DL}`],

  [3637, `**已定位并修复（与 #3636 为同一次反馈的重复提交）**

您的日志显示：「AppBrandUI00」 上 667/666/557/825 的「开屏广告-微信小程序」与 777「🧩小程序-开屏广告-跳过」同时命中——777 已确认跳过成功，但 667 带 800ms 延迟又连点了 3 次，造成「疑似仍在/异常跳转」；同时本地 v9 的跳过档把多个 OR 变体写进 「matches」（引擎按 AND 判定），真实跳过钮只有 text 或只有 desc 时会静默失配。

v2.1.75 已修复：
1. 本地小程序规则升级 v10：跳过/关闭广告档改为 「anyMatches」（text / desc / vid skip 任一命中即点），并补「跳过此广告 / 关闭此广告」等变体；
2. 重复组治理只停用 667 系「开屏广告-微信小程序」，保留 777「🧩小程序-开屏广告-跳过」兜底，消除并发连点；
3. 同内容 60 秒内重复反馈自动去重（#3636/#3637 这次重复提交已合并处理）。

升级后无需手动设置；如还有某个小程序不跳，音量下键拍快照后意见反馈即可。${DL}`],

  [3644, `**微信 8.0.81 朋友圈广告已在 v2.1.75 适配并真机验证**

收到您的反馈（微信 8.0.81 朋友圈广告无法关闭）。真机复现确认了两处变化：
- 点「广告 ⌄」后第一层菜单与「关闭该广告的原因」弹窗是 PopupWindow 窗口、并非旧版 「.ui.widget.dialog.f4」，旧规则限定 Activity 后够不着弹窗；
- 「广告 ⌄」标记在部分卡片上是组合文本，精确匹配 「text="广告"」 可能漏掉。

v2.1.75 的 v15 规则已修正：
1. 广告入口限定朋友圈三页，并加「短文案（含广告、长度<8）+ 小尺寸」兜底；
2. 「关闭该广告」「直接关闭」弹窗规则不再限定 Activity（PopupWindow 下可执行）；
3. 「关闭该广告的原因」+「直接关闭」用双条件确认后再点，避免误点；兼容 v6/v13/v14 存量规则自动升级。

该链路已在小米 Android 16 + 微信 8.0.81 真机走通（广告 → 关闭该广告 → 关闭原因弹窗 → 直接关闭）。升级后请确认「分段广告-朋友圈广告」组为开启（默认开）；若仍有某张广告卡不跳，出现时按音量下键拍快照后意见反馈。${DL}`],
];

const only = process.argv[2] ? Number(process.argv[2]) : null;
let ok = 0, fail = 0, skipped = 0;
for (const [number, body] of replies) {
  if (only !== null && number !== only) continue;
  try {
    const ex = await fetch(`https://api.github.com/repos/${REPO}/issues/${number}/comments?per_page=100`, { headers });
    const comments = await ex.json();
    const hasOfficial = Array.isArray(comments) && comments.some(c => c.author_association === "OWNER" || c.author_association === "COLLABORATOR");
    if (hasOfficial) { console.log(`↷ #${number} 已有官方答复，跳过`); skipped++; continue; }
  } catch (e) { /* 检查失败不阻断回复 */ }
  try {
    const res = await fetch(`https://api.github.com/repos/${REPO}/issues/${number}/comments`, {
      method: "POST",
      headers: { ...headers, "Content-Type": "application/json" },
      body: JSON.stringify({ body }),
    });
    if (res.status === 201) {
      const data = await res.json();
      console.log(`✅ #${number}：${data.html_url}`);
      ok++;
    } else {
      console.error(`❌ #${number} HTTP ${res.status}`);
      fail++;
    }
  } catch (e) {
    console.error(`❌ #${number} ${e instanceof Error ? e.message : String(e)}`);
    fail++;
  }
}
console.log(`完成：${ok} 成功 / ${fail} 失败 / ${skipped} 跳过`);
if (fail > 0) process.exit(1);
