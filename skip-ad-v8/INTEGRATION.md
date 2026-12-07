# DNS 过滤集成说明（跟随上游 Skip-Ad 更新时看这篇）

本仓库 = 上游 [xiaobaiba999/Skip-Ad](https://github.com/xiaobaiba999/Skip-Ad) + DNS 过滤模块。
目标：上游发版后能用 `git merge` 跟进，而不是手工对文件。

---

## 一、结构：36 个新文件 + 6 处接入点

| 类别 | 路径 | 说明 |
|---|---|---|
| 业务层（新增） | `gkd-app/src/androidMain/kotlin/li/gkd/app/dns/` | 25 个文件：VPN 服务、过滤管线、规则引擎、上游转发、统计、备份等 |
| 页面层（新增） | `gkd-app/src/androidMain/kotlin/li/gkd/app/ui/dns/` | 7 个文件：DnsActivity 宿主 + 概览/订阅/规则/日志/设置 |
| 契约层（新增） | `gkd-app/src/commonMain/kotlin/li/gkd/app/ui/dns/DnsFilterPage.kt` | `expect` 声明；`jvmMain` 有空实现 |
| 接入点（改动） | 见下表 | 全部是几行级别的插入 |

上游没有 `dns/` 与 `ui/dns/` 这两个路径，**新增文件永不冲突**，这是这套集成方式的核心优势。

## 二、六处接入点（merge 冲突只会发生在这里）

| # | 文件 | 插入内容 | 冲突风险 |
|---|---|---|---|
| 1 | `commonMain/.../ui/navigation/AppRoute.kt` | `@Serializable data object DnsFilterRoute : AppRoute` | 低（但 `sealed interface` 必须在此声明，无法外置） |
| 2 | `commonMain/.../ui/navigation/GkAppNavigation.kt` | `import` + `when` 分支 `DnsFilterRoute -> DnsFilterPage(...)` | 低 |
| 3 | `commonMain/.../ui/home/SettingsPage.kt` | 一个 `GkSettingItem`（桌面端入口） | 低 |
| 4 | `androidMain/.../ui/webui/WebUiBridge.kt` | `webEntries()` / `openWebEntry(id)` / `openDnsFilter()` 兼容别名 | 中（上游常加桥方法） |
| 5 | `gkd-android/src/main/AndroidManifest.xml` | `DnsActivity` / `DnsFileProvider` / `DnsVpnService` 三个组件 | 中（上游也会改 Manifest） |
| 6 | `assets/www/index.html` | 一个空容器 `<div class="card links-card" id="app-entries"></div>` | 极低 |
| 7 | `assets/www/app.js` | 一段数据驱动渲染函数（`renderAppEntries`） | 低 |

**加新功能的正确姿势**：新建独立包 + 在 `WebUiBridge.webEntries()` 加一条、`openWebEntry()` 加一个分支。
不要再去改 `index.html` / `app.js` —— 它们是上游每版必改的高频区，少改一处就少一处冲突。

## 三、版本号与构建环境（必读）

- `build.gradle.kts` 的 `gkdVersionCode` **必然冲突**。每次 merge 后手工 +1，不要试图自动合并：

  ```bash
  sed -i 's/extra\["gkdVersionCode"\] = [0-9]*/extra["gkdVersionCode"] = 89508/' build.gradle.kts
  ```

- `settings.gradle.kts` 里注释掉 foojay 插件是**某台构建机专用**（取不到该插件），属于环境改动，
  不应进主干，否则别人 clone 下来编译失败，且每次 merge 都冲突。用：

  ```bash
  git update-index --assume-unchanged settings.gradle.kts
  ```

- 签名：与作者原版一致（SHA-256 `05ada6e3f7a4fc6bf77449611c24f51e1ef4caa0a91a5cdd02c4d877738e6f79`），
  保证可以覆盖安装。改签名会导致用户必须卸载重装、丢配置。

## 四、首次建立可 merge 的仓库（当前目录还不满足）

当前仓库只有一条 `vendor: upstream v2.1.0 baseline` 提交，与上游**没有共同祖先**，
直接 `git merge upstream/main` 会报 `refusing to merge unrelated histories`。一次性重建：

```bash
git clone https://github.com/xiaobaiba999/Skip-Ad.git shield-fork
cd shield-fork && git checkout -b dns-integration v2.1.0

rsync -a --exclude build --exclude .git --exclude .gradle --exclude local.properties \
  <当前工程目录>/ ./

git add -A && git commit -m "feat(dns): 集成 DNS 过滤（业务层 + 5 个页面 + 接入点）"
git remote add upstream https://github.com/xiaobaiba999/Skip-Ad.git
git push -u origin dns-integration
```

此后每次跟版：

```bash
git fetch upstream && git merge upstream/main
```

## 五、merge 之后的核对清单

冲突解完 ≠ 完事。下面每项都要过一遍，**顺序不能省**：

1. **编译**：`./gradlew :gkd-android:assembleGkdRelease`（配置见下）。
2. **入口还在**：`grep -c "app-entries" assets/www/index.html` 应为 1；真机进「我的」页看卡片是否出现。
3. **路由还在**：`grep -n "DnsFilterRoute" AppRoute.kt GkAppNavigation.kt` 各 1 处。
4. **Manifest 三个组件还在**：`DnsActivity` / `DnsFileProvider` / `DnsVpnService`。
5. **过滤能开**：概览页点开关 → 出现 VPN 钥匙图标 → 查询数开始增长。
6. **日志能出**：日志页有记录；单击看详情；长按能拦截/放行/复制域名。
7. **重进不白屏**：开过滤 → 退出 → 重进，界面直接可见（见下节第 1 条）。

构建命令（本机环境）：

```bash
ANDROID_HOME=/opt/android-sdk JAVA_HOME=<jdk21> \
GKD_STORE_FILE=../../android-app/keystore/adshield.keystore GKD_STORE_PASSWORD=adshield2026 \
GKD_KEY_ALIAS=adshield GKD_KEY_PASSWORD=adshield2026 \
./gradlew :gkd-android:assembleGkdRelease --no-daemon
```

## 六、已知陷阱（踩过的坑，别重复踩）

1. **`MainActivity` 有两处本地改动，每次 merge 都要确认还在**（上游这个文件每版都动，必冲突）：

   | 改动 | 为什么保留 |
   |---|---|
   | `factory` 里建实例时 `resumeTimers()`（`resumedNow` 为真才调） | **防御兜底，不再是主修复**。上游 v2.1.8 已把全局 `pauseTimers/resumeTimers` 全部删掉（`onResume`/`onPause` 只留 per-WebView 的 `onPause/onResume`），进程内已无暂停源；这里只兜「未知来源的残留暂停态」 |
   | 首帧门控用**浮层遮盖**（`webViewCovered` + 上层不透明 Box），而不是上游的 `visibility = INVISIBLE` | 上游仍用 INVISIBLE 让 WebView 不可见，解除时依赖「Chromium 恰好肯重画一帧」；实测部分设备不肯重画 → 白屏等触摸。浮层方案 WebView 全程可见，不依赖重画 |

   历史背景：v8.0.9 引入的 `pauseTimers()` 是**进程级**全局暂停，`onPause` 暂停后在后台被
   destroy 会泄漏该状态，此后新建 WebView 的 JS 定时器全部挂起 —— H5 首屏在
   `requestAnimationFrame` 里上屏，rAF 不跑就是白屏，触摸驱动出一帧才显示。

2. **浮层必须放在 `key(webViewGeneration.intValue) { ... }` 块内**（v2.1.5 起上游用 `key`
   包裹 `AndroidView` 做重建代际）。合并时这个 `key` 的闭合括号极易漏，漏了会一路
   报「Modifier 'private' is not applicable to 'local variable'」——那是类体被提前闭合的
   假象，不是修饰符问题。重建（`recreateWebView`）里要重新置 `webViewCovered = true`。

3. **`index.html` 绝对不能用 union 合并（2026-12-07 事故，已发出去的 91101 就是这么坏的）**

   上游 v2.1.14 把帮助页整体删除、内容并进「我的」页；我们唯一的改动是在同一位置
   开头插 `#app-entries` 容器。两者位置重合，一度用 `merge=htmlunion` 让两侧都保留，
   结果 **整个旧 `page-me` 被复制成第二份**：

   ```
   sections: ['page-features', 'page-version', 'page-me', 'page-me']   ← 重复
   重复 id: page-me, btn-report, real-log, link-repo …（共 10 个）
   ```

   浏览器只认第一个 `page-me`（上游那个，里面没有容器），第二份永不显示 →
   **编译通过、签名正确、包内字符串齐全，但 DNS 入口凭空消失**。当时的自检只 grep
   「关键字存在」，查不出重复。

   正确做法（工作流已固化）：

   | 环节 | 做法 |
   |---|---|
   | 冲突裁决 | `index.html` 整份取上游（`git checkout --theirs`） |
   | 合并后 | 「补 H5 原生入口容器」步骤幂等插入 `#app-entries`（已有则跳过，多份则去重） |
   | 自检 | 校验 `id="page-me"` 与 `id="app-entries"` 各出现**恰好 1 次** |

   `.gitattributes` 里的 `merge=htmlunion` 已删除，不要加回来。

4. **`GkSettingItem` 的 `suffix` 只在传了 `subtitle` 时才渲染**（suffix 拼在副标题行里）。
   只传 `suffix` 会得到「有标题、没数值」的空行。

5. **`Settings.ACTION_PRIVATE_DNS_SETTINGS` 在精简 android.jar 里编不过**，用的是公开 action 字符串值。

6. **`versionCode` 必冲突**，见第三节。

## 七、DNS 模块边界

- 本模块只负责 DNS/SNI 层拦截，**不碰跳过广告的引擎、无障碍服务、白名单匹配**。
- `Prefs` 是共享的 SharedPreferences：DNS 字段独立命名，新增字段时不要与上游字段重名。
- 备份格式 `schema = 1` 与 FuckAds 原版一致，多出的 `skip*` 字段导入时忽略。
  升级 schema 时两边都要能拒绝，不能硬写。
