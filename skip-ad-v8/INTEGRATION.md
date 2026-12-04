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

1. **`WebView.pauseTimers()` 是全进程生效**。`onPause` 里暂停后，如果下一次 `onResume` 时
   `webView` 还没创建（Compose 组合晚于 onResume），`webView?.resumeTimers()` 会被整句跳过，
   暂停状态跨会话残留 —— H5 首屏在 `requestAnimationFrame` 里上屏，rAF 不跑就是白屏，
   触摸驱动出一帧才显示。修复点在 `MainActivity` 的 `AndroidView.factory`。
   若上游重构这段，**这个补丁要一起带过去**。

2. **上游改 H5 版式可能让入口静默消失**：合并无冲突、编译通过，但用户在「我的」页找不到入口。
   现在入口是数据驱动（`#app-entries` 容器 + 桥返回列表），比硬编码稳，但仍需人工看一眼。

3. **`GkSettingItem` 的 `suffix` 只在传了 `subtitle` 时才渲染**（suffix 拼在副标题行里）。
   只传 `suffix` 会得到「有标题、没数值」的空行。

4. **`Settings.ACTION_PRIVATE_DNS_SETTINGS` 在精简 android.jar 里编不过**，用的是公开 action 字符串值。

5. **`versionCode` 必冲突**，见第三节。

## 七、DNS 模块边界

- 本模块只负责 DNS/SNI 层拦截，**不碰跳过广告的引擎、无障碍服务、白名单匹配**。
- `Prefs` 是共享的 SharedPreferences：DNS 字段独立命名，新增字段时不要与上游字段重名。
- 备份格式 `schema = 1` 与 FuckAds 原版一致，多出的 `skip*` 字段导入时忽略。
  升级 schema 时两边都要能拒绝，不能硬写。
