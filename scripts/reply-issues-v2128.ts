/** v2.1.28 · 回复 #2419（界面问题：自定义规则截图后直达规则页）+ #2370 追评（快照自动限量已修） */
import { getGhToken } from "./gh-token.mjs";

const TOKEN = getGhToken();
const API = `https://api.github.com/repos/xiaobaiba999/Skip-Ad`;
const H: Record<string, string> = {
  Authorization: `Bearer ${TOKEN}`,
  Accept: "application/vnd.github+json",
  "User-Agent": "skip-ad-instant-engine",
};

const body2419 = `收到，已实现 🎯

**「自定义规则截图后直接进自定义规则里面」——v2.1.28 已上线**：现在快照选按钮 → 保存成功的那一刻，页面会**自动跳进自定义规则页**，刚保存的规则就在列表最上面（名字、目标按钮、开关状态一目了然），不用再手动一层层点进去了。

顺手说明这条链路现在的完整形态：
- 广告页按**音量下键**拍快照（开启拍屏后音量不会减小）→ 回卫士 → 选快照 → 点要自动点掉的按钮 → 表单已自动填好包名和按钮文字 → 保存即生效 + **直达规则页**；
- 规则页里每条规则可「试一试」（对着刚才那张快照验证规则能不能命中）——命中/未命中/前置锁死一眼看穿，保存完顺手测一下最稳。

升级方式：App 内「版本」页检查更新，或 [v2.1.28 APK 直接下载](https://github.com/xiaobaiba999/Skip-Ad/releases/download/v2.1.28/adshield-v2.1.28.apk)（同签名覆盖安装，数据与授权保留）。同版还根治了「字体点了使用但界面字体没变」和「大字体下载失败」两个大问题，建议一并升级。`;

const body2370 = `**跟进：这个问题的根治版本来啦** ✅

v2.1.28 给快照加了**自动限量**：本地最多保留**最新 12 张**快照，更早的会在每次拍屏后自动清理（日志上传到 GitHub 的存量记录不受影响）。之前「按一次音量下键落一张、无上限累积」的行为已封顶——不会再越攒越多。

同时保留的语义（与 GKD 一致）：
- **音量下键 = 拍快照**（开启「音量下键拍屏」后，音量不会减小，长按连拍有 1.5s 防抖）；
- 通话中 / 锁屏 / 卫士自己前台时，音量键行为完全正常（不劫持）；
- 不想用了：功能 → 从屏幕快照选按钮 → 关闭「音量下键拍屏」，音量键立刻恢复原样。

如果你说的是别的现象（比如按音量键弹出了别的东西），欢迎再传一份日志，我们逐帧对一下。升级方式：App 内检查更新，或 [v2.1.28 APK](https://github.com/xiaobaiba999/Skip-Ad/releases/download/v2.1.28/adshield-v2.1.28.apk)（覆盖安装）。`;

async function reply(n: number, body: string) {
  const r = await fetch(`${API}/issues/${n}/comments`, {
    method: "POST",
    headers: { ...H, "Content-Type": "application/json" },
    body: JSON.stringify({ body }),
  });
  console.log(`#${n}: HTTP ${r.status}`);
  if (r.status !== 201) console.log(await r.text());
}

await reply(2419, body2419);
await reply(2370, body2370);
