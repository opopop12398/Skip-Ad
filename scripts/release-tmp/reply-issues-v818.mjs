// v8.1.8 意见反馈回复（12h 第三窗口 6 条：#297 #346 #384 #397 #407 #420）
// 用法: bun scripts/release-tmp/reply-issues-v818.mjs
import { getGhToken } from "../gh-token.mjs";

const TOKEN = getGhToken();
const REPO = "xiaobaiba999/Skip-Ad";
const H = {
  Authorization: `token ${TOKEN}`,
  Accept: "application/vnd.github+json",
  "User-Agent": "skip-ad-reply-v818",
};

const replies = [
  {
    number: 397,
    body: `感谢反馈「⊕，X 这种都不能跳过」——问题确认：大量开屏广告的关闭键是纯符号按钮（无「跳过」文案），旧版规则只匹配文字/ID，符号键静默失败。

**v8.1.8 已修复**：全局开屏规则新增符号关闭键支持（⊕ ✕ ✖ ⓧ ⊗ ╳ × X 及无障碍描述同族），仅应用启动后前 10 秒生效（不会误点平时页面里的 X）。

升级方式：App 内「检查更新」或 [Releases 最新版](https://github.com/xiaobaiba999/Skip-Ad/releases/latest)（v8.1.8 · versionCode 89000）。升级后如仍有具体 App 跳不过，欢迎再反馈（会自动附跳过结果与设备号，定位更快）。`,
  },
  {
    number: 420,
    body: `感谢再次反馈（同设备 #397）——「⊕，X 这种不能跳过」已在 **v8.1.8** 修复：全局开屏规则新增 ⊕ ✕ ✖ ⓧ ⊗ ╳ × X 符号关闭键匹配（仅启动前 10 秒窗口内生效，防误触）。

直接覆盖升级即可：[v8.1.8](https://github.com/xiaobaiba999/Skip-Ad/releases/latest)。`,
  },
  {
    number: 407,
    body: `感谢反馈「所有权限开启了，还是出现自启动啥的」——这是旧版（v8.1.3）的已知问题：自启动/省电策略等厂商定制项系统不允许应用自动检测，旧版每次打开都会提示「去设置」。

**v8.1.6 起已修复**：点过一次直达入口即记住「已处理」，不再反复提示；「重新体检」可一键复位。

升级方式：[v8.1.8 最新版](https://github.com/xiaobaiba999/Skip-Ad/releases/latest)（本次还包含跳过结果徽标、订阅择优两个最优源、符号关闭键支持）。`,
  },
  {
    number: 384,
    body: `感谢反馈「微信公众号文章内广告去不掉」——说明一下定位与现状：

1. 开屏卫士的主战场是**开屏广告**（应用启动时的全屏广告）；公众号文章内的广告属于信息流/内容区广告，由订阅规则中的应用内广告组覆盖（默认关闭，需在订阅详情里按需开启）。
2. v8.1.8 已完成**订阅择优**：只保留两个持续维护的最优规则源（其中一个每日更新），微信相关规则覆盖更全、迭代更快。
3. v8.1.8 起**跳过记录会标注实际结果**（已确认消失/疑似未生效/未确认）——升级后如开启对应规则组仍有漏网，欢迎带日志再反馈。

升级方式：[v8.1.8](https://github.com/xiaobaiba999/Skip-Ad/releases/latest)。`,
  },
  {
    number: 346,
    body: `感谢反馈「翼支付开屏跳过太慢/有时不跳，App 内弹框不会跳」——处置情况：

1. **开屏慢/偶尔不跳**：翼支付的开屏规则由内置订阅源维护，v8.1.8 已择优收敛为两个持续维护的源（主力源每日更新），规则命中速度会随订阅迭代改善；v8.1.8 的跳过结果徽标也能看清「点了没生效」还是「根本没匹配」。
2. **App 内弹框**：属于应用内弹窗场景（非开屏），对应订阅组默认关闭，可在订阅详情中按需开启（注意开启过多规则可能增加耗电）。

升级方式：[v8.1.8](https://github.com/xiaobaiba999/Skip-Ad/releases/latest)。若升级后翼支付开屏仍慢，欢迎上传日志（会附跳过结果链），我们据此向订阅源反馈。`,
  },
  {
    number: 297,
    body: `感谢反馈「一键恢复无用」——抱歉带来困扰。目前反馈信息还不足以定位（不知道是恢复后开关状态不对、订阅没回来、还是按钮无反应）。

麻烦补充一下（任选）：
1. 操作「一键恢复」后，具体哪里没恢复（订阅列表？规则开关？触发记录？）
2. 恢复前是否更换过设备/重装过 App（备份文件与设备绑定关系）
3. 方便的话上传一次日志（我的页 → 意见反馈会自动附设备号与跳过历史）

有了这些信息我们就能精确定位。也建议先升级 [v8.1.8](https://github.com/xiaobaiba999/Skip-Ad/releases/latest)（含跳过结果徽标与日志归并改进，反馈定位更快）。`,
  },
];

for (const r of replies) {
  const res = await fetch(`https://api.github.com/repos/${REPO}/issues/${r.number}/comments`, {
    method: "POST",
    headers: { ...H, "Content-Type": "application/json" },
    body: JSON.stringify({ body: r.body }),
  });
  console.log(res.ok ? `✓ #${r.number} 已回复` : `✗ #${r.number} → ${res.status} ${(await res.text()).slice(0, 100)}`);
  await new Promise((resolve) => setTimeout(resolve, 400));
}
