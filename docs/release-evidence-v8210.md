# v8.2.10 发布证据归档（通知进总日志与反馈简化）

> 发布时间：2026-12-02（UTC）· versionName 8.2.10 · versionCode 89300 · tag `v8.2.10`
> 永久规则固化见 [CLAUDE.md](../CLAUDE.md) §十六（通知归属与反馈上下文铁律）。

## 一、变更清单（fix 提交 + release 提交，见 git log）

| # | 变更 | 驱动来源 |
|---|---|---|
| 1 | [新版本通知] 并入总日志：`logUpdateFoundOnce`（引擎事件日志，每版本每安装一次 kv updLogVer 钉） | 用户指令「把[新版本通知]放到每个用户的总日志去」 |
| 2 | 存量 23 条 [新版本通知] 合并进 7 个设备总日志 + 8 条孤儿归档（`merge-nvn-issues.mjs` 幂等，open 归零复核） | 同上（存量治理） |
| 3 | 反馈固定附带诊断日志：复选框退役 → 静态徽标；JS 恒传 true + Kotlin 默认 true 双保险 | 用户指令「固定把附带诊断日志一并提交，不需要用户选择」 |
| 4 | 误触类反馈一键止损引导（白名单指引） | 参考主流反馈实践（提交后行动建议）；承接 #1542/#1303 上游排除类问题 |
| 5 | 版本弹窗再提速：检查 300→120ms · 动画 .26→.2s/.18→.14s · 回交 460→400ms | 用户指令「优化提速版本更新后的版本弹窗」 |
| 6 | 迭代承诺复发纠偏：index.html「迭代节奏」卡「每周至少迭代一次」→「日志和反馈直接驱动下一次版本的迭代与修复」 | v8.2.7 既有令（复发——§十六.四全文检索纪律固化） |

## 二、8h Issue 扫描与处置（2026-12-02 07:5x UTC）

- 窗口 371 条：[新版本通知] 185（v8.2.4/8.2.5 旧客户端为主——通道 v8.2.7 已移除，随升级消亡）+ 引擎日志 176 + 意见反馈 10。
- 10 条反馈处置（按用户指令不回复 Issue）：#1542 workbuddy 任务提问被误跳 + #1303 商店装机被阻 = 订阅上游排除类（667/86 订阅均无 workbuddy/wandoujija 规则；产品侧以误触止损引导承接）；#1346/#1329/#1256 后台隐藏（v8.2.7 已实现）；#1227 页内安装（v8.2.4 已修复）；#1502/#1396 服务未在岗类（设备日志实锤 0 事件）；#1444/#1269 规则覆盖类（上游）。
- 存量治理：merge-nvn-issues --apply（15 条合并 + 8 条归档，失败 0，幂等复核 open=0）+ issue-gardener --apply（归并 8 条重复引擎日志）。

## 三、浏览器 E2E（agent-browser · 持久化桥 stub + submitFeedbackAsync 受控点）

| # | 场景 | 结果 |
|---|---|---|
| F1 | 迭代节奏卡 | ✓ 「你上传的日志和反馈直接驱动下一次版本的迭代与修复」· 零「每周」命中 |
| F2 | 反馈页结构 | ✓ #fb-logs 零在场 · .fb-auto-log 徽标+文案在场 · 隐私说明新文案 |
| F3 | 误触类提交 | ✓ payload includeLogs:true（桥审计实锤）· 成功文案含止损引导（workbuddy.app 短名）· 表单清空 |
| F4 | 非误触类型 | ✓ 无止损引导 · 含「自动附带」明示 |
| F5 | 检查提速 | ✓ 400ms 观测窗内 netGetUpdateAsync 已发起 · 横幅到场 |
| F6 | 动画时长 | ✓ computed `height .2s cubic-bezier(.22,1.18,.36,1), opacity .14s, transform .2s` |
| F7 | 全场错误审计 | ✓ 0 页面错误 · 0 控制台错误 |

## 四、构建与核验记录

- 构建：`GKD_*（官方 keystore）./gradlew :gkd-android:assembleGkdRelease -Dorg.gradle.workers.max=1` → BUILD SUCCESSFUL。
- 验签（§5.1）：v2 证书 SHA-256 `05ada6e3f7a4fc6bf77449611c24f51e1ef4caa0a91a5cdd02c4d877738e6f79` == 历史正式签名 ✓。
- 版本元数据：`com.zai.adshield` · versionName `8.2.10`（无 git 后缀，tag 打在 release 提交）· versionCode `89300` ✓。
- APK SHA-256：`976727a2bf072b0754d1b98824f2f443d449534036f1632119053e5c84534a30` · 3618703 字节。
- §5.3 预检 exit 0（显式抬码 83000→89300 · 签名闸 ✓）· `check-version-record --expect-version 8.2.10` 三方一致 ✓。
- `test_update_manifest` 52/52（8.2.6 dist 移除夹具同步）· `check-appjs` 11 符号 ✓ · upload jvmTest 批全绿 ✓ · secret-scan 零泄漏 ✓。
- dist 纪律：移除 8.2.6（非夹具最旧）→ 在场 8 个（7.15.14 + 8.0.8/8.0.9 + 8.2.5 + 8.2.7~8.2.10）。

## 五、发布时序（§5.5.5 一次性推到位）

fix 提交 → release 提交（本地 tag v8.2.10@release 提交构建）→ dist/manifest/README/CHANGELOG/CLAUDE.md 提交 → 本地 tag 移至最终提交 → 一次性 push main + tag → GitHub Release（正文 = latest.json releaseNotes 同源，含 `versionCode: 89300` 行首元数据行）→ 上传验签 APK → 六通道抽检。

## 六、发布后六通道核验（发布后回填）

| 通道 | 结果 | 证据 |
|---|---|---|
| GitHub Release 资产 | ✓ | releases/latest → v8.2.10 · 资产 digest（服务端计算）`sha256:976727a2…` == 本地逐字节一致 · 官方直下 3618703 字节 SHA 一致 |
| ghfast.top 镜像 | ✓ | 3618703 字节 · SHA-256 `976727a2…` 逐字节一致 |
| gh-proxy.com 镜像 | ✓ | 3618703 字节 · SHA-256 `976727a2…` 逐字节一致 |
| main 双清单 | ✓ | API 读回均 8.2.10/89300 · apkSha256 匹配 |
| jsDelivr @v8.2.10 清单 | ✓ | 8.2.10/89300 · apkSha256 匹配 |
| update-manifest 工作流 | ✓ | v8.2.10 run completed/success |
