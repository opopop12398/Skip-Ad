# v8.2.8 发布证据归档（启动暂停按钮根治与弹窗免打扰）

> 发布时间：2026-12-02（UTC）· versionName 8.2.8 · versionCode 89280 · tag `v8.2.8`
> 本文件为发布证据快照；永久规则固化见 [CLAUDE.md](../CLAUDE.md) §十五。

## 一、变更清单（fix 提交 0876b80 + release 提交 e3e2a2b）

| # | 变更 | 驱动来源 |
|---|---|---|
| 1 | 桥线程冻结根因甲根治：kvGet("state") 冷路径 runBlocking DB 查询删除（三段式：memo 直返 / minimal 占位 + 后台补算 __stateCb 推送 / 下轮轮询命中） | 用户实锤「首页启动和暂停按钮经常使卫士卡死，存在很久修来修去还没修好」 |
| 2 | 桥线程冻结根因乙根治：a11yEnabledInSettings/isBatteryWhitelisted/notifPermGranted binder 调用全部 TTL 缓存化（BridgeBoolCache） | 同上（JavaBridge 线程零 binder 结构化保证） |
| 3 | 暂停/恢复按钮三层同步（乐观渲染 + WebUiSrvState 原生推送 __srvStateCb + 拉取兜底） | 用户实锤「点了暂停防护按钮没变，要切页或退出重进才变」 |
| 4 | 更新横幅只留「查看详情」（立即下载按钮移除，下载路径唯一化） | 用户指令「现在不要立即下载按钮了，就保留查看详情就行」 |
| 5 | 横幅/开屏提示自动弹出四闸（下载检测中 × 版本页前台 × 会话钉 × 安装级持久钉 updActedVer）+ 在途下载 reload 接续 | 用户实锤「不要一直弹，点击检测下载的过程中它又出现，打断了我的下载」 |
| 6 | hero 暂停态文案纠偏（v7 遗留「通知栏也可一键恢复」——v8 通知栏无该动作） | 本轮审查发现 |

## 二、根因分析（为什么修了四轮才修好）

- **症状 A（按钮不同步）与症状 B（卡死）同源**：hero 状态此前只能靠 5s 轮询拉取——`kvGet("state")` 在 AppInfoRepository 应用列表快照发射时被置空缓存（**每次进卫士必发生一次**），下一轮轮询/点击后的 150ms 回读随即撞上 `runBlocking` 冷路径；引擎日志写入争用 DB 时该查询阻塞数秒（`withTimeout` 的取消仅在挂起点生效——**已阻塞的同步 SQLite 调用取消不了**，IO 线程继续跑孤儿查询持续吃锁），JavaBridge 线程被拖死 = JS 线程冻死 = 整页动不了（v8.2.3 看门狗 25s reload 只是自愈缓解）。
- **历史修复为何无效**：v8.2.0 加 memo（没堵住置空后的冷路径）；v8.2.3 加 withTimeout(3s)（对阻塞中的同步 DB 调用无效 + 3s 冻结本身已是「卡死」体感）；v8.2.5~8.2.7 修的是更新链与横幅（未触及桥线程）。
- **本轮根治**：桥线程**结构上零 runBlocking、零 binder**（冷路径瞬时返 minimal 标记态 + 后台补算推送；系统查询 TTL 缓存 + 后台刷新）；按钮反馈不再依赖任何回读时序（乐观渲染 + 推送即时纠偏）。

## 三、构建与核验记录

- 构建命令：`GKD_* (官方 keystore) ./gradlew :gkd-android:assembleGkdRelease -Dorg.gradle.workers.max=1` → BUILD SUCCESSFUL（147 任务）。
- 验签（§5.1）：`apk_cert.py` → v2 证书 SHA-256 `05ada6e3f7a4fc6bf77449611c24f51e1ef4caa0a91a5cdd02c4d877738e6f79` == 历史正式签名 ✓。
- 版本元数据：`apk_meta.py` → package `com.zai.adshield` · versionName `8.2.8`（无 git 后缀，tag 打在构建提交 e3e2a2b）· versionCode `89280` ✓。
- APK SHA-256：`2362bcc1f52fdf9efb2500efed918857e6c6c70bc1a029815cbd353b1b703e76` · 3617403 字节。
- §5.3 预检：`update_manifest.py --release-json /tmp/rel-v828.json --apk … --repo-manifest …` exit 0（显式抬码 82800→89280 · 签名闸 ✓）。
- 版本一致性：`check-version-record.py --expect-version 8.2.8` 三方一致 ✓。
- jvmTest：network 71/71 + upload/settings/record/app 批全绿 + matching/rule/subscription 317 项（2 项预存基线失败，零新增）。
- `test_update_manifest` 52/52（v8.2.8 夹具换防：v8.0.7 dist 移除 → `test_v8_0_7_lifted_path_crosses_legacy_segment` 迁 v8.0.8 跨段抬码语义保持 + `test_stale_release_does_not_overwrite` 迁 v8.0.8/88100 + expect 表 8 项在场全量钉死）。
- `check-appjs` 11 符号 ✓ · `node --check` ✓ · `secret-scan` 零泄漏 ✓ · `:gkd-app:compileAndroidMain` 新桥层编译 ✓。
- dist 纪律：移除 8.0.7 → 在场 8 个（7.15.14 基线 + 8.0.8/8.0.9 + 8.2.4~8.2.8）。

## 四、发布时序（§5.5.5 一次性推到位）

fix 提交 0876b80 → release 提交 e3e2a2b（本地 tag v8.2.8@release 提交构建）→ dist/manifest/README/CHANGELOG 提交 → 本地 tag 移至最终提交 → 一次性 push main + tag → GitHub Release（正文 = latest.json releaseNotes 同源，含 `versionCode: 89280` 行首元数据行）→ 上传验签 APK → 六通道抽检。

## 五、发布后六通道核验（2026-12-02 07:2x UTC 实测回填）

| 通道 | 结果 | 证据 |
|---|---|---|
| GitHub Release 资产 | ✓ | releases/latest → v8.2.8 · 资产 digest（GitHub 服务端计算）`sha256:2362bcc1…` == 本地 APK 哈希逐字节一致 · 官方直下 3617403 字节 SHA 一致 |
| ghfast.top 镜像 | ✓ | 3617403 字节 · SHA-256 `2362bcc1…` 逐字节一致 |
| gh-proxy.com 镜像 | ✓ | 3617403 字节 · SHA-256 `2362bcc1…` 逐字节一致 |
| main 双清单（update/ + skip-ad-v8/update/） | ✓ | API 读回均 8.2.8/89280 · apkSha256 匹配（raw.githubusercontent.com 域被沙箱环境阻断，经 contents API 验证同源内容） |
| jsDelivr @v8.2.8 清单 | ✓ | 8.2.8/89280 · apkSha256 匹配（小文件通道健康；APK 镜像自 v8.2.7 永久死亡不列入，§一） |
| update-manifest 工作流 | ✓ | v8.2.8 run completed/success（07:06:38Z） |

## 六、12h Issue 侧治理（同轮）

- 12h 窗口 366 条：引擎日志 195 + [新版本通知] 162（v8.2.5/8.2.6 旧客户端存量——v8.2.7 起代码已移除，随升级自然消亡）+ 意见反馈 9。
- [新版本通知] 162 条旧客户端垃圾：`cleanup-update-notify-issues.mjs --apply` 批量归档（幂等）。
- 反馈闭环：#1502 酷安开屏没跳过（realme RMX3888 · 该设备历史无跳过记录——回复引导查服务状态）；#1444 梦游社广告（该设备日志实锤百度网盘开屏已确认消失——回复求具体应用名）。
