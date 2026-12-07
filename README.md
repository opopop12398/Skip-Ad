# Skip-Ad · DNS 过滤版（个人定制）

> **本项目是 [xiaobaiba999/Skip-Ad](https://github.com/xiaobaiba999/Skip-Ad) 的第三方 fork**，在上游基础上集成了 DNS 层广告拦截。
> 不是上游官方版本，不代表上游作者立场，遇到问题请先看[免责声明](#-免责声明)。

<div align="center">

| 项目 | 说明 |
|---|---|
| 当前版本 | **v2.1.16 · versionCode 91101**（以 [Releases](../../releases/latest) 最新 tag 为准） |
| 上游基线 | Skip-Ad v2.1.16（versionCode 91100），随上游自动同步推进 |
| 系统要求 | Android 8.0+（minSdk 26） |
| APK 大小 | 约 3.9 MB |
| 签名 | 与上游原版一致，可**直接覆盖安装** |
| 许可 | GPL-3.0（随上游） |

</div>

---

## ⚠️ 免责声明

> **请在使用前完整阅读以下内容，下载或安装即视为你已理解并接受。**

1. **个人定制，非官方发布。** 本项目由个人基于上游源码修改构建，与上游作者 `xiaobaiba999` 无任何关联，未经其审核或背书。上游作者不对本版本的任何行为负责。
2. **不提供任何担保。** 软件按「现状」提供，不保证可用性、稳定性、安全性或适用于任何特定用途。使用风险完全由你自行承担。
3. **可能影响正常上网。** DNS 过滤通过本地 VPN 接管域名解析，误拦规则、上游 DNS 不可用、规则订阅异常都可能导致部分应用或网站无法访问。请在能自行排查网络问题的前提下使用。
4. **仅限个人学习与研究。** 请勿用于商业用途、二次分发牟利，或任何违反当地法律法规的用途。
5. **合法性自负。** 不同地区对网络代理、广告拦截的监管要求不同，请自行确认在你所在地区的合规性。
6. **数据与隐私。** 本版本不新增任何上报通道：DNS 查询日志仅存内存（上限 2000 条，进程结束即失）、不落盘、不上传；备份与诊断导出都由你手动触发，文件留在本机。
7. **GPL-3.0 继承。** 上游基于 [GKD](https://github.com/gkd-kit/gkd)（GPL-3.0）开发，本项目同样以 GPL-3.0 发布，源码公开可查。

---

## 📌 这是什么

上游 Skip-Ad 用无障碍服务代点应用自带的「跳过 / 关闭」键，解决**开屏、弹窗、信息流广告**。

本项目在上游基础上，额外集成了 **DNS 层拦截**：在域名解析阶段就把广告、统计、追踪域名解析掉，与跳过广告**互不影响、可单独开关**。

两层拦截的分工：

| 层 | 拦什么 | 依赖 |
|---|---|---|
| 跳过广告（上游原有） | 屏幕上看得见的开屏 / 弹窗 / 信息流广告 | 无障碍服务 + GKD 规则订阅 |
| **DNS 过滤（本项目新增）** | 广告域名的解析请求（含 SDK 上报、部分应用内广告） | 本地 VPN + 域名规则 |

只想要原来的跳过广告：**不开 DNS 开关即可**，行为与上游完全一致。

---

## 🔧 我改了什么

### 1. DNS 过滤模块（新增，36 个文件）

来源是 ShieldDNS / FuckAds（`com.shielddns.android`）的 DNS 过滤实现，按上游代码结构重新落位：

| 组成 | 内容 |
|---|---|
| 过滤管线 | `DnsPipeline` 逐条查询判定：白名单 → 自定义规则 → 内置规则 → 订阅规则 → SNI 兜底 |
| 三种拦截响应 | `NXDOMAIN` / `0.0.0.0`（`zero`）/ `NOERROR + SOA` 空应答（最隐蔽，应用侧最难察觉被拦） |
| 传输层 | UDP 直通 + TCP DNS 代理 + TCP 中继（大响应、DoT 降级场景） |
| 规则体系 | 内置规则、自定义规则（拦截/例外）、订阅规则、规则语法检查 `RuleLint`、生效校验 `RuleVerify` |
| 增强模式 | 只接管指定应用的流量，配合 SNI 域名识别，用于「全局开着但个别应用不想拦」 |
| 省电 | 息屏暂停、网络切换重建、ICMP 限速、连接空闲回收，沿用上游 ShieldDNS 的策略 |
| 数据 | 统计 `Stats`、偏好 `Prefs`、订阅存储 `SubStore`、备份 `Backup`、诊断导出 `Diagnostics` |

与 ShieldDNS 原版的 18 个核心文件做过逐行核对（归一化包名后一致），服务层差异仅在通知渲染、AndroidX 替换与文案，**不碰过滤与省电逻辑**。

### 2. UI：5 个页面用 Compose 重写

上游 Android 端界面是 H5（WebView），DNS 页做成独立原生 Activity，风格跟随底座：

| 页面 | 内容 |
|---|---|
| 概览 | 开关、查询/拦截统计、上游 DNS、当前网络、链路自检、生效规则数、运行时长 |
| 订阅 | 规则订阅增删改、启用、更新、条数 |
| 规则 | 自定义拦截/例外规则、内置策略开关、规则语法提示 |
| 日志 | 查询明细、**全部 / 仅拦截 / 仅放行** 筛选、单击看详情、长按拦截/放行/复制域名、清空 |
| 设置 | 拦截响应形态、上游方式、缓存、自动更新、增强模式、SNI、备份与诊断 |

入口位置：**「我的」页顶部**（不是原生设置页——Android 端真实界面是 H5，挂错地方会找不到）。

### 3. H5 入口改成数据驱动

原来加入口要同时改 `index.html`（写卡片）和 `app.js`（写绑定），这两个是上游每版必改的高频文件。现在改成桥给数据、JS 只渲染：

```
WebUiBridge.webEntries()   → 返回入口清单 JSON
WebUiBridge.openWebEntry() → 按 id 分发到原生页面
index.html                 → 只留一个空容器 #app-entries
```

以后加原生功能只改桥，H5 两个文件完全不动，也少两处跟上游 merge 的冲突。

### 4. 启动白屏修复

上游 v8.0.9 的 `onPause` 调了 `WebView.pauseTimers()`——它是**进程级**全局暂停，VPN 前台服务让进程常驻时该暂停态被下次启动继承，H5 首屏（在 `requestAnimationFrame` 里上屏）就不显示，表现为「打开白屏、点一下才出来」。

处理方式：

- 首帧门控从 `visibility = INVISIBLE` 改为**上层不透明浮层遮盖**（WebView 全程可见，不依赖 Chromium 在解除门控时重画）；
- 建实例时补一次幂等 `resumeTimers()` 作防御兜底。

上游 **v2.1.8 已从源头根治**（全局移除 `pauseTimers`、销毁协议加 `resumeIfPaused`），本项目已同步；上面两处仅作防御保留。

### 5. 日志与诊断

- 日志只在内存：`ConcurrentLinkedDeque`，上限 2000 条（超限一次裁到 1750，避免每条都遍历）
- 四种空态原因提示：日志开关关闭 / 私人 DNS 接管 / 系统未把 DNS 指向本机 / 只是暂无新解析
- 链路自检：向自己的 tun 发探针查询，判定「已接管 / tun 在收包 / 完全没通」
- 私人 DNS 检测：能识别 DoT（853 端口）绕过并一键跳系统设置

### 6. 备份互通

备份格式与 ShieldDNS 原版一致（`schema = 1`），可直接把原版导出的 JSON 粘到剪贴板后恢复；多出的 `skip*` 字段会被忽略。备份不含日志和规则正文，恢复后后台自动重拉。

### 7. 没动的部分

跳过广告引擎、无障碍服务、GKD 选择器与订阅体系、白名单匹配、下载与更新逻辑——**全部保持上游原样**，只在接入点加了路由、桥方法、Manifest 组件和 H5 入口容器。

---

## 🔄 与上游同步

本仓库保留了上游完整 git 历史，`upstream` 已登记：

```bash
git fetch upstream && git merge upstream/main
```

冲突集中在少数接入点（`AppRoute` / `GkAppNavigation` / `SettingsPage` / `WebUiBridge` / `MainActivity` / `AndroidManifest.xml` / `index.html` / `app.js` / 版本号），
`gkd-app/.../dns/` 与 `ui/dns/` 下的新文件上游没有，永不冲突。

合并后核对清单、已知陷阱（含 `pauseTimers`、浮层必须放在 `key(webViewGeneration)` 内、`GkSettingItem` 的 `suffix` 依赖 `subtitle`）都写在 **[INTEGRATION.md](INTEGRATION.md)**。

分支说明：

| 分支 | 内容 |
|---|---|
| `dns-integration` | 集成版源码（默认分支） |
| `main` | 上游原样镜像，仅用于对比与 merge 基线 |

---

## ⬇️ 下载

> ### ⚠️ 请关闭应用内自动更新
>
> 本 fork 保留了上游的「检查更新」逻辑，而它的更新清单指向**上游官方仓库**，不是本 fork。
> 一旦上游发布新版本（versionCode 高于本版），app 会提示更新，装下来的是**上游原版 APK**——
> 覆盖安装后 **DNS 过滤功能会消失**（规则、订阅、日志设置等数据仍在，但功能没了）。
>
> **处理办法**：忽略应用内的更新提示，需要新版时回到本页手动下载安装。本页链接恒指最新版。

**Release 页面**：<https://github.com/opopop12398/Skip-Ad/releases/latest>

下方所有链接都指向最新一版，**发新版后无需改本页**，始终能下到当前最新版。

### 直连

```
https://github.com/opopop12398/Skip-Ad/releases/latest/download/adshield-latest.apk
```

### 镜像加速（三个都实测可用，支持断点续传）

| 镜像 | 加速地址 |
|---|---|
| ghfast.top | `https://ghfast.top/https://github.com/opopop12398/Skip-Ad/releases/latest/download/adshield-latest.apk` |
| gh-proxy.com | `https://gh-proxy.com/https://github.com/opopop12398/Skip-Ad/releases/latest/download/adshield-latest.apk` |
| ghproxy.vip | `https://ghproxy.vip/https://github.com/opopop12398/Skip-Ad/releases/latest/download/adshield-latest.apk` |

用法：把 `https://ghfast.top/` 拼在原 GitHub 链接前面即可。下载后用任意文件管理器打开安装。

当前版本：`v2.1.16-dns-91101`。资产有两个，内容完全相同：`adshield-latest.apk`（固定名，链接恒指最新）与 `adshield-v<版本>-dns-<code>.apk`（带号存档，用于校验）。版本号随上游自动同步推进，以后发新版无需改动本页。

### 安装说明

- **签名与上游一致**（SHA-256 `05ada6e3f7a4fc6bf77449611c24f51e1ef4caa0a91a5cdd02c4d877738e6f79`），装过上游版本的可以直接覆盖，数据保留
- 版本号规则：本版 = 上游 versionCode + 1（当前 `91101 = 91100 + 1`），保证系统认作升级
- 首次开启 DNS 过滤需要授权 VPN（系统弹窗，选「确定」）
- **不要用应用内的「检查更新」升级**，原因见上方警告

---

## 💡 使用提示

1. **开启后查询数一直是 0**：系统把 DNS 指向 VPN 需要一次网络重评。锁屏再解锁、或切换一次飞行模式，可强制重新下发。概览页「链路自检」会直接告诉你卡在哪一步。
2. **网页打不开 / 部分应用异常**：先看是否系统「私人 DNS」开着——它走 853 端口加密直达，不经过本机过滤器。概览页检测到会给出跳转入口。
3. **误拦了域名**：日志长按该条 → 「放行此域名（例外）」，立即生效，不用重开开关。
4. **`NOERROR + SOA` 是什么**：返回「这个域名不存在记录」的空应答，比 NXDOMAIN 更隐蔽，应用侧更难判定被拦截。三个选项中它的兼容性最好，但排查问题时也最难看出被拦。
5. **本版本不解决**：应用内自建 DoH/DoT 的绕过、系统级私人 DNS 已启用的情况——这是 DNS 层拦截的固有限制。

---

## 🛠 构建

```bash
ANDROID_HOME=<android-sdk> JAVA_HOME=<jdk21> \
GKD_STORE_FILE=<keystore> GKD_STORE_PASSWORD=<pw> \
GKD_KEY_ALIAS=<alias> GKD_KEY_PASSWORD=<pw> \
./gradlew :gkd-android:assembleGkdRelease --no-daemon
```

产物：`gkd-android/build/outputs/apk/gkd/release/gkd-android-gkd-release.apk`

仓库不含任何密钥，签名配置通过环境变量注入。

---

## 🙏 致谢与许可

| 项目 | 说明 |
|---|---|
| [xiaobaiba999/Skip-Ad](https://github.com/xiaobaiba999/Skip-Ad) | 本项目底座，跳过广告引擎、GKD 内核集成、H5 产品层均来自上游 |
| [gkd-kit/gkd](https://github.com/gkd-kit/gkd) | 选择器引擎与无障碍框架（GPL-3.0） |
| ShieldDNS / FuckAds（`com.shielddns.android`） | DNS 过滤业务逻辑来源（过滤管线、规则引擎、省电策略） |

本项目以 **GPL-3.0** 发布，与上游保持一致。修改与分发请遵守 GPL-3.0 条款（保留版权声明、公开源码）。

---

<div align="center">

**再次提醒**：这是个人 fork，不是上游官方版本。上游更新、issue、反馈请走[上游仓库](https://github.com/xiaobaiba999/Skip-Ad)。

</div>
