// v2.1.20 反馈回复（12h 扫描窗口驱动 issue：#2283 豆瓣跳不过 / #2293 后台权限自掉）
// 口径：只答当轮驱动反馈；回复在 Release 发布后执行（正文带版本链接）。
// ⚠️ 本轮状态：凭据缺失 BLOCKED——脚本已就绪，token 恢复后随发布执行。
import { readFileSync } from "fs";
import { homedir } from "os";
import { join } from "path";

function getGhToken() {
  const env = process.env.SKIPAD_GH_TOKEN || process.env.GH_TOKEN || process.env.GITHUB_TOKEN;
  if (env && env.trim()) return env.trim();
  for (const p of [join(homedir(), ".config/skip-ad/gh-token"), "local-gh-token"]) {
    try {
      const t = readFileSync(p, "utf-8").trim();
      if (t.length > 20) return t;
    } catch {}
  }
  throw new Error("no token");
}

const token = getGhToken();
const REPO = "xiaobaiba999/Skip-Ad";
const headers = { Authorization: `Bearer ${token}`, Accept: "application/vnd.github+json", "User-Agent": "skip-ad-release" };

const replies = [
  {
    n: 2283,
    body: `感谢反馈「豆瓣开屏广告无法跳过，更新 v2.1.19 之后每次都跳不过」！你上传的三批日志信息非常完整，根因已经完全定位并修复：

**根因（两层同时失效）**：
1. 你这台设备的豆瓣开屏是「图标式跳过按钮」——按钮上没有任何文字和控件标识，此前版本的文字/按钮类安全规则完全够不着（日志里 63~97 轮扫描全部未命中）；
2. v2.1.19 的误触治理把规则库里旧的「连点式坐标规则」停用了（那种规则在部分荣耀设备上会点错位置打开广告页）——停掉是对的，但停掉后你的设备就没有任何规则能跳过豆瓣了。

**修复（v2.1.20）**：我们对比了两家社区规则库的快照数据，找到了安全的坐标方案——**按屏幕宽度分档、每档只点一个校准位置**（你的设备是 1200 宽档），不再像旧规则那样连点四个位置乱试。既恢复跳过能力，又不会误触打开广告页。同时保留了全部文字/按钮类安全规则和互动广告（扭一摇类）的关闭规则。

升级方式：版本页检查更新，或直接[下载 v2.1.20](https://github.com/xiaobaiba999/Skip-Ad/releases/download/v2.1.20/adshield-v2.1.20.apk) 覆盖安装（签名一致，数据保留）。升级后打开豆瓣会看到「豆瓣开屏规则已升级至 v5」的日志记录。如果仍有跳不过的情况，请再上传一次日志——如按钮位置仍有偏差，按【音量下键】拍一张开屏快照一起上传，我们按你的实际屏幕精准校准。`,
  },
  {
    n: 2293,
    body: `感谢反馈「后台权限自己会掉」！

这个现象的根源是**厂商系统的省电策略**：华为/荣耀（你的 HBN-AL10）会在「锁屏后台清理」「智能省电」等机制下回收无障碍服务，卫士作为无障碍应用无法从内部阻止系统回收——这也是所有同类应用（GKD、李跳跳等）共同面临的系统限制。

**最大程度保活的设置路径**（建议逐项确认）：
1. 设置 → 电池 → 更多电池设置 → 关闭「休眠时始终保持网络连接」限制；更多启动管理 → 找到开屏卫士 → 手动管理，允许后台活动/关联启动/后台弹窗三项全开；
2. 设置 → 应用 → 开屏卫士 → 电池 → 选择「不受限」；
3. 最近任务卡片下拉加锁（防止一键清理误杀）。

设置后如果仍出现服务掉线，请上传一次日志（掉线时间点附近），我们会分析是否还有卫士侧可以补偿的恢复机制（例如服务掉线检测提醒，已在规划中）。`,
  },
];

for (const r of replies) {
  const res = await fetch(`https://api.github.com/repos/${REPO}/issues/${r.n}/comments`, {
    method: "POST",
    headers,
    body: JSON.stringify({ body: r.body }),
  });
  console.log(`#${r.n} -> ${res.status} ${res.ok ? "OK" : (await res.text()).slice(0, 200)}`);
}
