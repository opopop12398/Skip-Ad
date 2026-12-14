// v2.1.38 反馈答复（12h 能耗画像三例：#2732 / #2714 / #2737）
// 用法: node scripts/release-tmp/reply-issues-v2138.mjs
import { getGhToken } from "../gh-token.mjs";

const TOKEN = getGhToken();
const REPO = "xiaobaiba999/Skip-Ad";
const H = {
  Authorization: `token ${TOKEN}`,
  Accept: "application/vnd.github+json",
  "User-Agent": "skip-ad-reply-v2138",
};

const replies = [
  {
    number: 2732,
    body: `感谢上传引擎日志（Samsung SM-S9380 · v2.1.37）——这份日志是本轮能耗优化的重要画像之一（本次开机无障碍事件 8811 · 规则扫描 2490，估算约 3730µWh）。

**v2.1.38 已发布「能耗三阶治理」（目标至少 -50%）**：
1. 稳态扫描地板 800→1600ms——页面稳定后的持续观察频率再砍半；
2. 开屏保护窗外的突发内容事件按 100ms 合并——此前滚动/动画类页面的高频内容事件全部逐条处理（事件量大头），合并后固定 ≤10 事件/s；
3. 节点缓存 TTL 回补——单次扫描的树读取成本直接下降。

跳过速度三红线不动：开屏/新窗口零延迟零合并、应用启动开屏窗内全速、点击后 3 秒验证窗全速。本版同时修复「应用长期在后台切回后广告不跳」（规则消耗态跨会话残留）与「版本更新有时不提示」两个问题。

升级方式：App 内「检查更新」或 [v2.1.38](https://github.com/xiaobaiba999/Skip-Ad/releases/tag/v2.1.38)（versionCode 97000，直接覆盖安装）。升级后如能耗仍偏高，欢迎再上传日志（会自动附事件/扫描计数，对比更直观）。`,
  },
  {
    number: 2714,
    body: `感谢反馈「广告没跳过」并附诊断日志（Xiaomi 23046RP50C · v2.1.27 · com.kylin.read）——两个发现：

1. **该应用暂无规则**：日志显示快看阅读（com.kylin.read）的开屏窗 69 轮评估未命中——订阅规则库暂未覆盖此应用。可以长按音量下键拍屏快照自建规则（点一下要跳的按钮即建，详见 App 内「帮助」），或等订阅源后续收录。
2. **能耗画像极端样本**：这份日志同时暴露了能耗问题（本次开机无障碍事件 86936 · 扫描 10175，估算约 26451µWh）——是本轮优化的头号实证。

**v2.1.38 已发布**：能耗三阶治理（目标至少 -50%：稳态扫描地板翻倍 + 突发内容事件 100ms 合并 + 节点缓存回补），并根治「应用长期后台切回后广告不跳」与「版本更新有时不提示」。

升级方式：App 内「检查更新」或 [v2.1.38](https://github.com/xiaobaiba999/Skip-Ad/releases/tag/v2.1.38)（versionCode 97000，直接覆盖安装）。`,
  },
  {
    number: 2737,
    body: `感谢上传引擎日志（realme RMX8899 · v2.1.37 · 拦截累计 469 次）——防护运行正常，这份日志同时作为本轮能耗画像之一（事件 2780 · 扫描 2025，估算约 2069µWh）。

**v2.1.38 已发布「能耗三阶治理」（目标至少 -50%）**：稳态扫描地板 800→1600ms、开屏保护窗外突发内容事件 100ms 合并（事件量大头）、节点缓存 TTL 回补——跳过速度三红线不动（开屏/新窗口零延迟零合并、启动窗内全速、点击后 3s 验证窗全速）。同时修复「长期后台切回广告不跳」与「版本更新有时不提示」。

升级方式：App 内「检查更新」或 [v2.1.38](https://github.com/xiaobaiba999/Skip-Ad/releases/tag/v2.1.38)（versionCode 97000，直接覆盖安装）。`,
  },
];

let ok = 0, fail = 0;
for (const r of replies) {
  const res = await fetch(`https://api.github.com/repos/${REPO}/issues/${r.number}/comments`, {
    method: "POST",
    headers: { ...H, "Content-Type": "application/json" },
    body: JSON.stringify({ body: r.body }),
  });
  const j = await res.json().catch(() => ({}));
  console.log(`#${r.number}: ${res.status} ${res.status === 201 ? "OK" : JSON.stringify(j).slice(0, 200)}`);
  if (res.status === 201) ok++; else fail++;
}
console.log(`DONE ok=${ok} fail=${fail}`);
if (fail > 0) process.exit(1);
