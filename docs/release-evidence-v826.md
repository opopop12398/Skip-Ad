# v8.2.6 发布证据归档（版本横幅直达收起）

> 发布时间：2026-12-02 05:20 UTC（预估）· tag `v8.2.6` · versionCode 89260 ·
> 本版为版本提醒顶部横幅的交互闭环轮——用户实锤「点击下载和查看弹窗都还在」。

## 一、根因链（用户实锤「现在是点击下载和查看弹窗都还在」）

逐行复核 `assets/www/app.js` 横幅事件链，实锤**双根因**：

### 根因甲：「立即更新」链漏写收起（v8.2.0 引入即缺失）

```javascript
// v8.2.5 旧代码（app.js ub-go 处理器）：
$("#ub-go").addEventListener("click", () => {
  latestRelease = d;
  startPageDownload(d);
  gotoPage("version");
  toast("已开始下载 v" + latest + "…");
  // ← 没有任何 dismissUpdateBanner 调用：下载启动、跳转版本页，
  //   但横幅继续挂在顶部不消失
});
```

### 根因乙：迟到检查重弹竞态（「查看详情」路径的收起被抵消）

「查看详情」路径 v8.2.0 起就有 `dismissUpdateBanner(true)`（链尾），但弱网下
存在时序竞态：

1. 进入卫士 → 零层缓存横幅秒弹（v8.2.4）；
2. 600ms 后 `silentUpdateCheck` 发起——弱网下网络返回可达数十秒；
3. 用户在检查在途时点击「查看详情」→ 横幅开始收起（`updBannerActive=false`）；
4. 检查迟到返回 → 旧代码 `!updBannerActive` 即 `showUpdateBanner` →
   **用户刚收起的横幅被重新弹出**。

```javascript
// v8.2.5 旧代码（silentUpdateCheck 尾部）：
} else if (!updBannerActive) {
  showUpdateBanner(d, latest);   // ← 不区分「从未弹过」与「用户刚收起」
}
```

用户感知：点了查看/下载，横幅还在——两条根因分别命中两个按钮。

## 二、修复（参考 Material Design Banner 规范 + VS Code 更新通知交互）

[Material Design Banner 规范](https://m3.material.io/components/banners/guidelines)：
「Banners disappear when the task is completed / user dismisses / navigates
away」——执行横幅推荐任务或关闭横幅后横幅消失；VS Code 更新通知点击
「Update Now」后通知即收起——业界一致交互。

1. **三按钮动作即收起（防御序）**：任一按钮 → 先钉 `updBannerActedVer`
   再收起，收起先于跳转/下载执行（后续任何 DOM 操作异常都吞不掉收起；
   旧版「查看详情」收起在链尾即漏收起隐患）；
2. **acted 版本钉堵竞态**：`silentUpdateCheck` 迟到返回时，同版本
   （`cmpVer(updBannerActedVer, latest) >= 0`）绝不重弹；仅发现比已处置
   更新的版本才重新提示；缓存照写（下会话零层秒弹 §九.1 不变式保持）；
3. **静默换新防降级**：换新分支 `updBannerVer !== latest` →
   `cmpVer(updBannerVer, latest) < 0`（CDN 陈旧回低版本不再把在弹横幅换旧）；
4. **文案修正**：「查看详情」落位提示「顶部横幅同步提示」（横幅已收起，
   语义失真）→「点下方按钮立即下载，覆盖安装即升级」。

## 三、测试证据（全部本轮真实执行）

### 浏览器 E2E（agent-browser · 真实 www 资产 · 桥 stub 弱网复刻）

环境：412×900 视口 · `stub-bridge.js` 复刻 WebUiBridge（kv 预置 updFound
v8.2.6 缓存 + 本机 8.2.5 → 零层秒弹路径；`netGetUpdateAsync` 挂起待测试
手动放行 = 弱网检查迟到复刻）。**stub 语义校准**：`__netCb` 回调以对象
字面量抵达（与 Kotlin `evaluateJavascript` 注入同形）——首版 stub 误传
JSON 字符串导致检查走失败路径，T6 换新不生效暴露后修正重测。

| # | 场景 | 结果 |
| --- | --- | --- |
| T1 | 零层秒弹（缓存直读，零网络） | ✓ 横幅即刻在场 v8.2.6 · 检查挂起 |
| T2 | 点「立即更新」 | ✓ 版本页激活 · 「下载中…」+进度区在场 · 三镜像下载链真实发起（startUpdateDownload 桥调用审计）· 440ms 后横幅完全移除 · toast 正确 |
| T3 | **核心竞态**：点「立即更新」后同版本迟到检查放行 | ✓ 横幅不重弹（缓存写入 v8.2.6 证明检查走成功分支——acted 钉真实受试；旧版此处必重弹）· 仍在版本页 |
| T4 | 点「查看详情」 | ✓ 横幅移除 · 版本页 · 「新版本功能」渲染 · 「下载 v8.2.6」按钮在场 · 新文案（旧「顶部横幅同步提示」已消失） |
| T4b | 点「查看详情」后同版本迟到检查 | ✓ 不重弹（缓存写入证明成功分支） |
| T5 | 点「✕ 关闭」 | ✓ 横幅移除 · 原 toast「稍后可在「版本」页手动检查更新」保留 |
| T5b | 点「关闭」后同版本迟到检查 | ✓ 不重弹 |
| T6 | 横幅在场时检查发现更新版本 v8.2.7 | ✓ 静默换新生效（横幅 v8.2.6→v8.2.7 · 缓存同步 v8.2.7）——cmpVer 改造不伤既有行为 |
| T6b | 已处置（关闭）v8.2.6 后检查发现 v8.2.7 | ✓ 重新提示 v8.2.7——acted 钉不过度拦截 |
| T7 | 全会话页面错误/控制台错误 | ✓ 零错误（10 次重载 + 全部交互） |

### 静态闸与 JVM 测试

| 项 | 结果 |
| --- | --- |
| `check-appjs.sh`（v8 资产路径） | ✓ 语法 + 顶层执行 + 11 关键符号在场 |
| `check-version-record.py --expect-version 8.2.6` | ✓ 三方一致（build.gradle.kts 8.2.6/89260 · CURRENT_RELEASE · appVer/appCode 回落） |
| `test_update_manifest.py` | 52/52 OK |
| `secret-scan.sh` | 零泄漏 PASS |
| `:gkd-app:jvmTest --tests "li.gkd.app.network.*"` | **71/71**（与 v8.2.5 基线一致） |
| `:gkd-app:jvmTest --tests "li.gkd.app.app.*"` | **7/7** |
| §5.3 本地预检 | exit 0（显式抬码 82600→89260 跨存量段 + 签名闸 05ada6e3 ✓） |
| §5.1 验签 `apk_cert.py` | v2 证书 `05ada6e3f7a4fc6bf77449611c24f51e1ef4caa0a91a5cdd02c4d877738e6f79` == 历史正式签名 ✓ |
| `apk_meta.py` | package com.zai.adshield · versionName **8.2.6（无 git 后缀）** · versionCode 89260 ✓ |

## 四、发布物

- APK：`android-app/dist/adshield-v8.2.6.apk` · **3,611,727 字节**
- SHA-256：`bccddddfb8525b59b142dd4160717caaed1625964bf46550a856760cf65226f3`
- 清单：`update/latest.json` + `skip-ad-v8/update/latest.json`（双处同字节）
- 镜像序（§一 通道定序铁律不变）：ghfast.top → gh-proxy → gcore(@tag) →
  cdn(@tag) → GitHub 官方殿后
- dist 纪律：移除 8.2.2，新增 8.2.6（基线 4 版 + 近 4 版 = 8 个）
- 横幅实测截图：`docs/evidence-v826-banner.png`

## 五、已知边界（非缺陷，记录备忘）

- 横幅滚动到 sticky 顶栏下方时「✕」按钮上半被顶栏（z-index 10 · 半透明
  毛玻璃）覆盖——Material Banner 标准行为（横幅随内容滚动），滚动回顶即
  完全可点；与本次修复无关，未改动。
- acted 版本钉为会话级（JS 变量）：跨会话（App 重启）后未安装更新时横幅
  依缓存重新提示——「提醒未完成的更新」语义正确。

## 六、推送与分发核验

- 时序（§5.5.5 铁律）：fix 提交 `532b825` → release 提交 `6bac926`（本地
  tag v8.2.6 先打于此）→ 构建 → dist 提交 `cb1bd14` → **tag 移至最终提交** →
  main + tag **一次性推送**（远端 main/tag SHA == 本地 `cb1bd14faca…` 核验）
- GitHub Release `465831443` 正文与 latest.json releaseNotes 同源（含行首
  `versionCode: 89260` 元数据行）；真实 published_at `2026-12-02T04:52:39Z`
  （清单声明值 05:20:00Z 同日同版，§6.8 四处同日不变式成立）
- 发布后六通道抽检（§5.5.6，2026-12-02 04:53–04:58Z 实测）：

| 通道 | 结果 |
| --- | --- |
| GitHub releases/latest API | ✓ tag v8.2.6 · digest sha256:bccddddf… == 本地 · versionCode: 89260 行首元数据在场 |
| ghfast.top | ✓ 全量下载 3,611,727B SHA-256 逐字节一致 |
| gh-proxy.com | ✓ 全量下载 SHA-256 逐字节一致 |
| gcore.jsdelivr.net @tag | ✓ 清单 8.2.6/89260 + APK 全量下载 SHA 一致（@tag 不可变链——客户端「发现更新」权威源） |
| cdn.jsdelivr.net @tag | ✓ APK 全量下载 SHA 一致 |
| update-manifest 工作流 | ✓ v8.2.6 run 46813002210（event=release）completed/success · 幂等零提交（远端 main 保持 cb1bd14——工作流生成物与库内清单内容一致） |

## 七、永久教训（CLAUDE.md §十一 已固化，此处存档要点）

- **通知类组件的「动作即收起」必须从引入时就是设计的一部分**：v8.2.0
  引入横幅时「立即更新」漏写收起存活 6 版——通知类组件的验收清单必须
  包含「每个按钮点击后通知是否消失」；
- **后台异步结果落地前必须检查「用户是否已就此话题动过手」**：迟到返回
  撞上用户已处置 = 最恶性打扰（acted 钉模式：会话级版本钉 + 严格更新
  才重弹 + 缓存照写不伤下次会话）。
