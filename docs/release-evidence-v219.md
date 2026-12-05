# v2.1.9 发布证据（大陆免 VPN 下载 + 401 令牌轮换）

> 发布时间：2026-12-05 · tag `v2.1.9-build`（构建提交 8a7cdf2）· 前置 v2.1.8（90300，仍有效）。用户指令：「优化下载问题，国内必须开vpn才可以正常下载,搜索学习怎么解决，并且根据日志出现的401问题我要创建什么token只用于提交」

## 一、病灶定位（两项全部带实证）

### 病灶① 大陆免 VPN 无法下载（用户原话「国内必须开vpn才可以正常下载」）

- v2.1.8 通道结构 `[gcore @cdn, testingcf @cdn, ghfast.top]` + GitHub 官方殿后——大陆裸连全覆没：jsDelivr 双域 DNS 污染间歇不可达（v6.1.0 起反复实证的同源病灶）+ ghfast 单代理一旦劣化即无路可走 + github.com/objects.githubusercontent.com 直连被墙。用户唯一可行路径 = 开 VPN（等于通道链在大陆形同虚设）。
- **检索取证（2026-12-05）**：2026 年国内镜像现状（腾讯云/CSDN/知乎/Alaya 文档/冲浪笔记 9 镜像横评）——gh-proxy.com 为多源推荐主系；ghproxy.net 域从海外不可达；ghproxy.vip/gh.ddlc.top 为新兴可用代理；github.moeyu.xyz 为国内向公益镜像。
- **实测取证（沙箱 512KB 正文流测试，2026-12-05 批次）**：

| 候选通道 | 探测 | 512KB 正文实测 | 结论 |
| --- | --- | --- | --- |
| ghfast.top | 206 | 2.08s · 252KB/s | 收编（固定首选，维持 §一） |
| gh-proxy.com | 206 | 1.46s · 359KB/s | **复活收编**（v2.1.8 期 25s 零字节半死态已愈） |
| ghproxy.vip | 206 | 1.59s · 330KB/s | 收编（新增） |
| gh.ddlc.top | 206 | 1.53s · 342KB/s | 收编（新增） |
| github.moeyu.xyz | 000（连接快失败 0.13s） | 不可达（国内向镜像的预期形态） | 收编殿后（快失败不吃停滞预算） |
| ghproxy.net | 000（12s 超时） | — | 不收 |
| ghproxy.homeboyc.cn | 403（bloc…） | — | 不收（无法验证 URL 契约） |
| github.akams.cn | 404 | — | 不收 |
| gh.llkk.cc / gh.zwy.one | 000 | — | 不收 |
| gcore.jsdelivr.net @cdn | 206 | 1.51s · 347KB/s | 收编（CDN 主线，维持） |
| testingcf.jsdelivr.net @cdn | 206 | 1.49s · 351KB/s | 收编（CDN 备线，维持） |
| cdn.jsdelivr.net @cdn | 206 | 2.34s · 224KB/s | 收编（CDN 三线，新增） |
| fastly.jsdelivr.net @cdn | **301 异常** | 0B | **不收** |

- gh-proxy 复活依据详录：v2.1.8 除名证据 =「Range 探测 206 应答但正文 25s 零字节（黑洞半死态）」（2026-12-04 批次）；本轮 512KB 正文 1.46s / 359KB/s 全速（2026-12-05 批次）。**半死态是瞬态属性，除名是永久裁决——两者矛盾时选「收编 + 停滞闸 15s 免疫」**（v2.1.9 已无预探测，收编风险只剩 15s 停滞窗；记分卡连续 2 败还会 24h 冷却降序）。

### 病灶② 内置令牌 401（用户截图「内置令牌无效（401）——请到 GitHub 仓库 Issues 手动反馈」）

- 沙箱解码 APK 内 L2 常量（双层 XOR+Base64 逆推）→ 40 字符 `ghp_…LPJe` → `GET /user` 实测 **401 Bad credentials**——二代内置令牌（v7.15.3 轮换入）已被 GitHub 吊销。与沙箱工作令牌（`ghp_3R6F…`，/user 200）**非同一枚**，工作令牌无辜。
- 三个消费通道全部断流：`createIssue`（手动反馈）、`updateIssue`（72h 自动日志归并 PATCH）、`putDeviceLogFile`（设备日志文件库 PUT）——401 在三处各自如实报错（用户截图所示为其中之一）。

## 二、修复实现

1. **下载通道 3→8 条**（`scripts/update_manifest.py` apkMirrors + `app.js` manifestToPage / GitHub API 兜底双侧同步；§一四层结构不动——静态序零探测、记分卡、停滞闸/慢速换道/断点续传全部沿用）：
   `ghfast.top`（固定首选）→ `gh-proxy.com` → `ghproxy.vip` → `gh.ddlc.top` → `github.moeyu.xyz`（Release 资产代理五连）→ `gcore` / `testingcf` / `cdn.jsdelivr.net` `@cdn` 孤儿分支（CDN 三线）→ GitHub 官方（apkUrl 恒殿后，客户端拼接）。
   - jsDelivr APK 直链禁令维持（主仓 git pack 91.43MiB 超 50MB，v8.2.7 裁决）；@cdn 孤儿分支例外（树内仅当版 APK ~4MB，v2.1.8 开先例）。
   - 浏览器预览清单链补 ghfast/gh-proxy 代理 raw 源（与 Kotlin `AppLinks.StableUpdateGhfast/GhProxy` 同语义——App 内清单检查链 v8.2.4 起已具备，本版补齐 JS 侧）。
2. **内置令牌三代轮换**（`FeedbackUploader.kt` L2 常量）：同构编码器生成（token → xor("SkipAd::2026::obf::k1") → b64 → xor("KipShield") → b64）+ roundtrip 自校验 + **发布前探针实测**：`POST /repos/…/issues` → **201**（探针 Issue #2151 即建即关）· `PATCH close` → **200** · `GET contents`（device-logs 面）→ 404（可达，非 401/403）。repo scope 覆盖三通道全部所需（Issues 写 / Contents 写 / Refs 写）。
3. **永久档案**：P11（内置令牌属易损件——每次发布前实测 Issues 通道，401=先轮换再发版；架构演进方向 = 最小权限 fine-grained PAT 收窄爆炸半径）；P2 病程补 v2.1.9（复发 7 次，「大陆可达性无法从海外测点预测」教训）；§0 防复发清单增第 11/12 条。
4. **测试夹具同步**：`test_update_manifest.py` 期望表——v2.1.1 已于 a44ad638（v2.1.5 dist 轮换）移除出 dist 但表未同步（预存病灶，52 项中 1 error 的根因）；本轮修正（删 2.1.1 行 + 补在场 2.1.5-2.1.8 + 本版 2.1.9）。

## 三、针对性测试（按用户描述逐条）

| 用户描述 | 测试 | 结果 |
| --- | --- | --- |
| 国内必须开vpn才可以正常下载 | 镜像实测表（§一：4 代理正文健康 252-359KB/s + @cdn 三线 206+Range）；引擎对通道数零假设核验（UpdateClient buildList + MirrorRoutePlanner.order 纯排序）；network 套件 97/97（含 MirrorRoutePlannerTest 18 项、UpdateDownloader 停滞闸/慢速换道/断点续传全套） | ✓（沙箱视角全绿；大陆真实可达性以通道广度对冲——8 条全灭概率 << 3 条） |
| 401 问题（建什么 token） | 源码 L2 解码 → 探针三通道实测（201/200/404-可达）；upload+record 套件 51/51（FeedbackUploader 消费方全覆盖） | ✓（三代令牌实测有效；最小权限 fine-grained PAT 方案已答用户——见下方「四」） |
| 回归 | check-version-record.py 三方一致（2.1.9/90400/2026-12-05）· check-appjs.sh 14 符号 + JS 对话框禁令零调用 · secret-scan.sh 零泄漏（混淆 L2 通过）· test_update_manifest.py 52/52 · 发布预检 §5.3 exit 0 | ✓ |

验证边界（§三十二.3 惯例）：沙箱单流 ~250-350KB/s 为出口属性；大陆各通道真实可达性无法从海外测点逐一预测（P2 教训入档）——本版策略即为此设计（通道广度 + 15s 停滞闸快换道 + host 记分卡跨版本累积）。

## 四、给 -owner 的最小权限令牌指引（「只用于提交」的 token）

用户问「根据日志出现的401问题我要创建什么token只用于提交」。**推荐 Fine-grained Personal Access Token**（GitHub → Settings → Developer settings → Personal access tokens → Fine-grained tokens → Generate new token）：

1. **Repository access**：Only select repositories → 仅 `xiaobaiba999/Skip-Ad`；
2. **Permissions**：`Issues: Read and write`（反馈 Issue + 自动日志归并）+ `Contents: Read and write`（device-logs 分支文件库）——其余全不勾（无 Workflows/无 Actions/无 Secrets/无 Webhooks）；
3. Expiration 建议 1 年（到期轮换）；生成后仅交给维护会话轮换入 L2（明文永不入 git/文档/聊天记录）。

爆炸半径对比：现行内置令牌为 classic PAT（repo scope = 全仓读写含工作流）；fine-grained 版即使泄漏，最多被建垃圾 Issue / 推普通文件（无 Workflows 权限——推送 .github/workflows 改动会被 GitHub 拒绝），且可随时吊销。长期终局 = 服务端中转（Cloudflare Worker + GitHub App，客户端零凭据——log-upload-staging 备份已备，凭据面阻塞中）。

## 五、构建与验签

- 环境：沙箱重置后全新构建链重建（Android SDK cmdline-tools 17093898 + platforms;android-37 + build-tools;37.0.0 经 dl.google.com；Eclipse Temurin 21.0.12.1 JDK 工具链经 ghfast.top 镜像下载——`org.gradle.java.installations.paths` 注入）
- 构建命令：§5.1（GKD_* 签名属性 + `:gkd-android:assembleGkdRelease -Dorg.gradle.workers.max=1`，低内存参数 `-Xmx1500m -XX:+UseSerialGC`；首次 lintVitalAnalyze 瞬时失败复跑即过——增量续跑）
- 验签：v2 证书 SHA-256 `05ada6e3f7a4fc6bf77449611c24f51e1ef4caa0a91a5cdd02c4d877738e6f79` == 历史正式签名 ✓（apksigner 复核 v2 方案 true，与 v2.1.8 正式版口径一致）· versionName `2.1.9` 无 git 后缀（tag `v2.1.9-build` 打在构建提交 8a7cdf2，`git describe --tags --exact-match` 命中）✓ · versionCode `90400` ✓ · APK 3683403 字节 · SHA-256 `8f3ad3c439e0f0285628be133ad3ff501b9eb9027f0fdd736c29e3a64003948d`
- 产物归档：`android-app/dist/adshield-v2.1.9.apk`（与构建输出同字节）

## 六、发布核验

- [x] tag v2.1.9-build 推送（构建提交 8a7cdf2）✓ + Release API 建 tag v2.1.9（target=fe2cfa50 全 SHA）✓
- [x] `cdn` 孤儿分支先行推送（6cc97a1→998f45e forced）✓ + 三线实测 206+Range 1MB 正文（gcore 302KB/s · testingcf 394KB/s · cdn 346KB/s，ZIP 魔数正确）✓
- [x] GitHub Release v2.1.9（id 469964741，published 2026-12-05T02:49:09Z，非草稿非预发布，releases/latest 已指本版）✓ + APK 资产 digest=sha256:8f3ad3c4… 与本地逐字节一致 · 3683403 字节一致 ✓
- [x] update-manifest 工作流 success（release 事件）→ 清单提交 7eed01c ✓
- [x] 远端清单核验：raw 主源（ghfast 代理 raw）= 2.1.9/90400 · apkMirrors 8 条 ✓；gcore @main 暂显 2.1.8 为 jsDelivr 分支解析层缓存（§5.4 已知，12h 自愈；客户端 ghfast/gh-proxy 代理 raw + @tag + API 三相即时新鲜，发布即刻可发现）
- [x] 发布预检（§5.3）：exit 0 ✓（显式抬码 21900→90400 · 签名闸 ✓ · SHA/大小 ✓）
- [x] 8 通道对真实 v2.1.9 APK 实测：ghfast 206/190KB/s · gh-proxy 206（新资产回填中，记分卡自适应）· ghproxy.vip 206/286KB/s · gh.ddlc.top 206/316KB/s · moeyu 沙箱不可达（国内向预期形态）· @cdn 三线 206（302-394KB/s）——全部 ZIP 魔数正确
