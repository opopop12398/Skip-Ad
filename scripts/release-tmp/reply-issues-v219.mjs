// v2.1.19 反馈回复（5h 扫描窗口驱动 issue：#2247/#2242/#2240+#2243/#2244/#2254）
// 口径：只答当轮驱动反馈（v2.1.17 起用户指令）；回复在 Release 发布后执行（正文带版本链接）。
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
    n: 2247,
    body: `感谢反馈「跳过太慢」！你上传的日志信息很完整，我们逐条分析了今日头条竖屏视频广告的完整执行链，结论如下：

**引擎本身不是瓶颈**——你日志里的匹配性能画像显示「事件到达→动作完成」全程 **39~87 毫秒**（动作执行仅 3~30ms），从广告出现到卫士出手几乎是瞬时的。

**慢的真正原因**：今日头条的竖屏视频广告需要两步——先点右上角[更多]，再在弹出的菜单里点[不感兴趣]。规则库（id667 订阅）确实有这两步规则，但你的日志显示**第二步在你这台设备的菜单上从未命中**（13:40:31~13:43:11 期间只执行了[更多]点击，[不感兴趣]一次都没触发）——不同品牌/系统版本的字节系菜单内部结构不同，上游选择器在你设备上匹配不上，导致只能反复点[更多]等广告自己播完（8~13.5 秒）。

**帮忙一步就能根治**：下次广告出现时——
1. 点一下广告右上角[**更多**]，让菜单弹出来；
2. 菜单在场时按【**音量下键**】拍一张快照（卫士的拍屏功能，音量不会真的减小；若没开启，规则页快照面板可一键开启）；
3. 回卫士上传一次日志（快照会一起带上）。

拿到菜单的节点结构后，我们就能为你这台设备写出精准的[不感兴趣]规则，广告弹出即秒关。

另外 v2.1.19 已发布（[下载](https://github.com/xiaobaiba999/Skip-Ad/releases/download/v2.1.19/adshield-v2.1.19.apk)），包含稳态页扫描省电优化（信息流滚动场景扫描降 80%+，开屏跳过速度零影响），建议一并升级。`,
  },
  {
    n: 2242,
    body: `感谢建议！「仅名单内生效」模式已在 **v2.1.19** 上线：功能 → 应用白名单 → 打开「仅名单内生效」开关——开启后**只有名单内的应用参与跳过广告，名单外一律不扫描、不点击**（更省电）。名单还是同一份，随时增删；关闭开关即恢复默认（名单内应用让路不扫描）。

升级方式：版本页检查更新，或直接[下载 v2.1.19](https://github.com/xiaobaiba999/Skip-Ad/releases/download/v2.1.19/adshield-v2.1.19.apk) 覆盖安装（签名一致，数据保留）。`,
  },
  {
    n: 2240,
    body: `感谢反馈！源码模式的作用域问题已在 **v2.1.19** 根治：备注和应用包名两个输入框现在**在表单/源码两种模式下都常显**——源码模式保存时，作用域跟着包名走：**填了包名 = 仅该应用生效，留空 = 所有应用**。之前新增规则在源码模式保存会无声落回「所有应用」，正是你说的「自己做的规则会自动变成所有应用都有」的病灶。

你在 #2244 里提到想写滑动规则：这版表单也直接支持了「上滑」动作（详情见那条回复），配合包名填写，你的「上滑继续观看短剧」场景不用进源码模式就能建，且只对指定应用生效。

升级方式：版本页检查更新，或直接[下载 v2.1.19](https://github.com/xiaobaiba999/Skip-Ad/releases/download/v2.1.19/adshield-v2.1.19.apk) 覆盖安装。`,
  },
  {
    n: 2243,
    body: `感谢建议！两件事都已在 **v2.1.19** 落地：

1. **滑动规则不用进源码模式了**：自定义规则表单的「动作」新增「上滑」档——填好要匹配的文字（如「上滑继续观看短剧」）、包名、选上滑，保存即生效。标准滑动参数（屏幕中间向上滑）自动生成；要更复杂的滑动（左右滑/自定义距离）再用源码模式写 swipeArg。
2. **源码模式作用域跟包名走**：源码模式下包名输入框常显，填了就是仅该应用生效——不再「默认所有 app 都生效」（详见 #2240 的回复）。

顺带发现你 #2244 里手写的滑动规则 JSON 少了 swipeArg 参数（引擎执行会报 swipe_arg_missing，等于永远不会生效）——v2.1.19 编辑这条规则时会自动补上标准滑动参数，重新保存一次即可。

升级方式：版本页检查更新，或直接[下载 v2.1.19](https://github.com/xiaobaiba999/Skip-Ad/releases/download/v2.1.19/adshield-v2.1.19.apk) 覆盖安装。`,
  },
  {
    n: 2244,
    body: `感谢反馈（还附了完整规则 JSON，非常有用）！「表单只能点击」已在 **v2.1.19** 解决：自定义规则表单的「动作」行现在三档可选——**自动点击 / 上滑 / 仅匹配不点击**，滑动场景不用再进源码模式。

你的用例直接可建：备注随意 → 包名填 com.phoenix.read → 按钮文字填「上滑继续观看短剧」（或「广告」做前置文字）→ 动作选「上滑」→ 保存。生成的就是标准滑动规则（屏幕中间向上滑 200ms，与订阅规则同款参数）。

另外你手写的这条 JSON 有个隐藏问题：action 写了 "swipe" 但**没有 swipeArg 参数**——引擎执行滑动时缺参数会直接失败（日志里表现为永不生效）。v2.1.19 打开这条规则编辑时会自动补上标准滑动参数，重新保存一次就能用了。

升级方式：版本页检查更新，或直接[下载 v2.1.19](https://github.com/xiaobaiba999/Skip-Ad/releases/download/v2.1.19/adshield-v2.1.19.apk) 覆盖安装。`,
  },
  {
    n: 2254,
    body: `感谢建议！快照一键删除已在 **v2.1.19** 上线：自定义规则页 → 从屏幕快照选按钮 → 底栏新增「**清空全部**」按钮——确认后所有快照一次清空（已按快照创建的规则不受影响）；单张清理仍可用左滑删除。

升级方式：版本页检查更新，或直接[下载 v2.1.19](https://github.com/xiaobaiba999/Skip-Ad/releases/download/v2.1.19/adshield-v2.1.19.apk) 覆盖安装。`,
  },
];

for (const r of replies) {
  const resp = await fetch(`https://api.github.com/repos/${REPO}/issues/${r.n}/comments`, {
    method: "POST",
    headers: { ...headers, "Content-Type": "application/json" },
    body: JSON.stringify({ body: r.body }),
  });
  console.log(`#${r.n}: ${resp.status}`);
  await new Promise((res) => setTimeout(res, 1500));
}
