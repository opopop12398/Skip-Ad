# v8.2.9 发布证据归档（重进下载接续免打扰收尾）

> 发布时间：2026-12-02（UTC）· versionName 8.2.9 · versionCode 89290 · tag `v8.2.9`
> v8.2.8 的快速收尾版：E2E 回归发现 init 时序缺陷，按 §5.5.1 铁律（禁止同名替换已发布字节）抬码发新版。

## 一、缺陷与修复

- **缺陷（v8.2.8 E2E T8 补验实锤）**：init 中「在途下载接续恢复」（updateProgress 探测 → 置位 updDlActive）排在「零层缓存直弹」（0ms updCacheRead → updAutoAllowed 过闸）**之后**——看门狗 reload / 退出重进（下载进行中）场景下，直弹在恢复置位前过闸弹出横幅，「下载中绝不弹」闸被架空。
- **修复**：恢复块移至直弹之前（fix 提交 7ade4e2）；顺序铁律入代码注释。
- **为何抬码而非替换资产**：§5.5.1 铁律——已发布字节同名替换为 CDN 缓存毒化源（v8.1.9 事故）；且清单 SHA 钉死旧字节，替换后客户端完整性闸会拒绝下载。抬码 = 全网全新缓存键，天然免疫。

## 二、浏览器 E2E 回归（agent-browser · 真实 www 资产 + 持久化桥 stub）

环境：412×900 视口 · `stub-bridge.js` 复刻 WebUiBridge（KV/进度状态以 localStorage 持久支撑——复刻 SharedPreferences/原生下载引擎的跨 reload 语义；setMasterOn 150ms 后推 __srvStateCb 复刻 WebUiSrvState 防抖推送形态）。

| # | 场景 | 结果 |
|---|---|---|
| T1 | 乐观暂停：点击暂停防护，**同一 JS 事务内**读 hero（推送物理上不可能到达） | ✓ 已暂停 + 恢复防护即时在场（桥审计 setMasterOn:false） |
| T2 | 乐观恢复 + 推送核实 | ✓ 即时守护中 + 暂停防护回归；推送与回读后状态稳定无翻动 |
| T3 | 纯推送纠偏（无任何点击，__srvStateCb 直注） | ✓ hero 即变「服务待恢复」+ 一键恢复——推送层独立于轮询生效 |
| T4 | 横幅按钮结构 | ✓ 立即更新按钮零在场 · 仅查看详情 · v8.2.9 + 3.61MB 标题正确 |
| T5 | 查看详情 → 钉持久化 → reload | ✓ 横幅收起（320ms 动画后移除）· 版本页激活 · 下载按钮就绪 · kv updActedVer="8.2.9" 跨 reload 存活 · **重载后横幅不再自动弹** |
| T6 | 下载中闸（版本页发起下载 → 迟到检查放行；回首页再放行一次） | ✓ 双场景横幅均不弹（updDlActive 闸独立生效） |
| T7a | 同版本迟到检查（用户已处置后） | ✓ 不重弹（缓存写入证明走成功分支——钉真实受试） |
| T8 | 重载接续（原生侧下载进行中 reload） | ✓ dlActive 恢复 true · 进度区续播（52%/60% 实测）· **0ms 直弹被正确拦截**（修复前此处必弹——缺陷实锤场景）· 迟到检查亦不弹 |
| T8b | 防过度拦截（无钉无下载新版本首见） | ✓ 横幅正常弹出 v8.2.9——首通知语义保持，四闸不过度拦截 |
| T9 | 全场错误审计（多次 reload + 全部交互） | ✓ 0 页面错误 · 0 控制台错误 |

## 三、构建与核验记录

- 构建命令：`GKD_* (官方 keystore) ./gradlew :gkd-android:assembleGkdRelease -Dorg.gradle.workers.max=1` → BUILD SUCCESSFUL（5m10s）。
- 验签（§5.1）：v2 证书 SHA-256 `05ada6e3f7a4fc6bf77449611c24f51e1ef4caa0a91a5cdd02c4d877738e6f79` == 历史正式签名 ✓。
- 版本元数据：package `com.zai.adshield` · versionName `8.2.9`（无 git 后缀，tag 打在构建提交 b9d8b96）· versionCode `89290` ✓。
- APK SHA-256：`01b4aa4bf11beb38e4fd7f6e22973d147910840a0d7cfae9d1db6103a371bf1d` · 3617527 字节。
- §5.3 预检 exit 0（显式抬码 82900→89290 · 签名闸 ✓）。
- `check-version-record --expect-version 8.2.9` 三方一致 ✓ · `test_update_manifest` 52/52（夹具换防 8.2.4→8.2.5）· `check-appjs` 11 符号 ✓ · jvmTest 基线不变（network 71/71 本轮未改动网络层）。
- dist 纪律：移除 8.2.4 → 在场 8 个（7.15.14 + 8.0.8/8.0.9 + 8.2.5~8.2.9）。

## 四、发布时序（§5.5.5 一次性推到位）

fix 提交 7ade4e2 → release 提交 b9d8b96（本地 tag v8.2.9@release 提交构建）→ dist/manifest/README/CHANGELOG 提交 → 本地 tag 移至最终提交 → 一次性 push main + tag → GitHub Release（正文与 latest.json releaseNotes 同源，含 `versionCode: 89290` 行首元数据行）→ 上传验签 APK → 六通道抽检。

## 五、发布后六通道核验（发布后回填）

| 通道 | 结果 | 证据 |
|---|---|---|
| GitHub Release 资产 | ✓ | releases/latest → v8.2.9 · 资产 digest（服务端计算）`sha256:01b4aa4b…` == 本地逐字节一致 · 官方直下 3617527 字节 SHA 一致 |
| ghfast.top 镜像 | ✓ | 3617527 字节 · SHA-256 `01b4aa4b…` 逐字节一致 |
| gh-proxy.com 镜像 | ✓ | 3617527 字节 · SHA-256 `01b4aa4b…` 逐字节一致 |
| main 双清单 | ✓ | API 读回均 8.2.9/89290 · apkSha256 匹配（raw @main 边缘缓存短暂滞后——客户端 @tag 前置链不受影响，§5.5.3） |
| jsDelivr @v8.2.9 清单 | ✓ | 8.2.9/89290 · apkSha256 匹配 |
| update-manifest 工作流 | ✓ | v8.2.9 run completed/success |
