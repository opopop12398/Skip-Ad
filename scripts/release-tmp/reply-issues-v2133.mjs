/** v2.1.33 · 反馈答复（#2621 液态玻璃失效 / #2622 订阅展开首字缺角）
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
    issue: 2621,
    body: `小卫士收到！这个问题已经定位并**根治**了 🛡️

**根因**：卫士的「液态玻璃」材质在键盘弹出时会临时切换为实底模式（防止打字掉帧）——但判定条件有个 bug：**点击开关、滑杆这类不弹键盘的控件也会被误判成「键盘在场」**，于是玻璃效果被永久钉死成白色实底。您开关「隐藏后台」时正好触发了它，界面就突兀变白了。

**修复（v2.1.33 已发布）**：判定条件收紧为只认真正弹出输入法的文本框——点任何按钮/开关，液态玻璃全程保持，不再变白。

**获取方式**：App 内「版本」页 → 检查更新 → 直接升级（v2.1.33 · versionCode 96400）。

另关于**特权模式**：因系统限制与稳定性考虑暂时下架了，相关能力已由「触摸优化」的常规无障碍链路承接，后续视系统开放情况再评估——感谢关注！`,
  },
  {
    issue: 2622,
    body: `小卫士收到！这个细节抓得非常准 🛡️

**根因**：「全部应用」里展开的规则组行，复用了「自定义规则卡片」的圆角裁切样式（14px 圆角 + 裁切容器，原本是给左滑删除手势用的）——但展开的列表行没有内边距，**组名首字贴着容器左上角，正好被圆角弧线切掉一角**。

**修复（v2.1.33 已发布）**：展开的规则组行改为平直列表行样式（圆角归零），并加深了顶部内衬双保险——首字完整显示，不再缺角。顺带把展开动画也做了丝滑处理（渐现下滑进场）。

**获取方式**：App 内「版本」页 → 检查更新 → 直接升级（v2.1.33 · versionCode 96400）。`,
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
