# v2.1.34 发布证据归档（2026-12-13）

> 发布形态：v2.1.33（96400）→ v2.1.34（96600）· 官方签名 · 全量推送
> 特殊口径：tag v2.1.34 此前从未发布——本地 96500 手动测试构建（2026-12-12 15:32 UTC，沙箱回收前）从未上过渠道；本版为 v2.1.34 名下**公开首版**，96600 = 96500 + 100（码不复用），96400 与 96500 两条升级路径均被覆盖

## 〇、灾后源码恢复（本版工程前提）

- 沙箱在 9650 手动测试版构建后被回收：`/home/z/skip-ad-repo` 工作副本、`/home/z/android-sdk`、`~/.config/skip-ad/gh-token` 全失；`.gradle/caches`（924MB）幸存
- 恢复路径：GitHub clone（HEAD=448e4d1 v2.1.33 收尾）+ 已分发 v2.1.34 APK（沙箱 download/ 幸存）
- APK 内文件级对比实锚：与 v2.1.33 Release 仅 **5 文件**差异（AndroidManifest / baseline.prof / app.js / index.html / classes.dex）——H5 三资产字节级回拷（md5 与 APK 逐一一致）；Kotlin 四处按 APK notes + androguard 字符串级实锚重建（setStateBool 新增 a11yWhitelist 分支 → requestAutomatorRestart@AutomatorActions.android.kt:7 字符串在场实锚）
- 环境重建：SDK（dl.google.com 直连，cmdline-tools 13114758 + platforms;android-37.0 + build-tools;37.0.0 + platform-tools，496MB）· Temurin 21.0.13.1（清华 Adoptium 镜像，~/.jdks 符号链接接 toolchain 探测）· gradle 9.8.2（腾讯镜像，缓存幸存加速）· Maven Central 直连过慢（实测 26KB/s）→ ~/.gradle/init.gradle 阿里云公共镜像重排（仓库序：移除 MavenRepo → 阿里云 → 补回 MavenRepo 兜底；Google 仓库 dl.google.com 直连保持首位）
- 凭据链恢复：~/.config/skip-ad/gh-token（0600）+ ~/.gitee-token（0600）

## 一、构建证据（release-build.sh 四闸）

```
✓ 闸1：工作树干净
✓ 闸2：HEAD == tag v2.1.34（versionNameSuffix=null）
✓ 闸3：keystore 在位，注入 GKD_* 四属性
BUILD SUCCESSFUL in 1m 24s（147 tasks）
✓ 闸4：versionName=2.1.34（无后缀）· versionCode=96600（>96400）· 官方证书 ✓
✓ 产物：dist/adshield-v2.1.34.apk · 3776996 bytes
✓ SHA-256：af217efac2fa159c89f304f2f2b04fc35cfd0f6ee0d302069462782fdac465df
```

- 构建期 R8/打包 daemon OOM 一次（next-server 常驻 ~810MB）——按 §四十九.4 配方处置：SIGKILL next-server（SIGSTOP 不回收 RSS）腾内存 → 一次通过 → 构建完 dev server 立即重启（3000 端口 200 实测）
- 签名证书 SHA-256：`05ada6e3f7a4fc6bf77449611c24f51e1ef4caa0a91a5cdd02c4d877738e6f79`（官方基线，与历史全部正式版一致）
- tag 时序遵循 §5.5.5：本地 tag@构建提交（2cda39e）→ 构建 → cdn/Gitee 分支 → 发布树提交 → tag 移位至最终提交 → 一次性 push main + tag（tag 树自含本版清单 §5.2.3 ✓）

## 二、针对性测试证据（用户指令「进行针对性测试和发布推送」）

| 测试面 | 结果 |
| --- | --- |
| H5 E2E agent-browser（静态服务 8134 + 移动视口 412×915 + v2.1.34 桩桥） | 页面零错误零警告（errors/console 双零） |
| 首页暂停防护双写语义 | setMasterOn(false) 调用记录 ✓ · hero「已暂停 · 暂停期间不匹配不点击（全部规则停用）」✓ · state.popupShield 同步 false ✓ · 恢复往返 [false,true] ✓ |
| normalize 错位态收敛 | 人工制造错位（masterOn=false + match=true）→ heroNormalizeOnce 调 setMasterOn(false) + popupShield 拉齐 ✓ |
| 弹窗默认开 onboarding | 自动调 subsCategorySetAsync ×7（七类）+ kv v214PopOnboard 钉 ✓ · 入口描述「已开 7/10」✓ · 完成后重取数据同步描述 ✓ |
| 一键开启七类（确认流） | 确认框文案七类清单 ✓ → 结果「弹窗防护已开启（7 个分类）」✓ · 恢复默认 → 仅开屏 ✓ |
| 高级卡入口迁移 | #toggle-popup 元素移除 ✓ · 「去首页操作」按钮导航回首页 + hero 滚动定位 ✓ |
| 无障碍也让路开关 | toggle-a11y-wl 往返 setStateBool(a11yWhitelist true→false) 记录 ✓ |
| 版本三一致（页面内） | appVer/appCode/CURRENT_RELEASE = 2.1.34/96600 ✓ |
| 液态玻璃多次点击保持 | html.kb=false · data-glass=on · .card backdrop-filter blur(16px) 在场 ✓ |
| check-appjs.sh 语义闸 | ✓（语法/顶层执行/14 符号/JS 对话框禁令零调用） |
| check-version-record.py --expect-version 2.1.34 | 三方一致性通过（build/appjs 96600 · appCode 回落同步） |
| jvmTest matching.input.* + MatchDeadlinesTest | 47 用例 0 失败（MatchInputsTest 16/16——800ms 地板时间轴重排） |
| jvmTest network.* | 107 用例 0 失败（§六.5 基线） |
| test_update_manifest.py | 58/58 OK |
| secret-scan.sh | 零泄漏全过 |
| Kotlin 编译验证 | :gkd-android:compileGkdReleaseKotlin BUILD SUCCESSFUL（含 gkd-app:compileAndroidMain，compose opt-in 警告为预存基线） |

## 三、发布树清单

- dist 轮换：+`adshield-v2.1.34.apk` / −`adshield-v2.1.28.apk`（近 4 版 = 2.1.30/2.1.32/2.1.33/2.1.34）
- 清单三处：`update/latest.json` + `skip-ad-v8/update/latest.json` + `dist/latest.json`（versionName 2.1.34 · versionCode 96600 · apkSha256 af217efa… · 7 镜像 + 官方 apkUrl 殿后）
- README：badge v2.1.34 + 当前版本段 + 下载表 8 通道 + SHA-256 + 升级行（含 96500 手动测试版覆盖说明）+ 版本历史 v2.1.34 节
- CHANGELOG：v2.1.34 节（本文件前置提交已置顶）
- Release 正文：versionCode: 96600 行首元数据行 ✓（§5.3 预检 EXIT=0——显式抬码 24400→96600 闸过）

## 四、发布后核验（六通道抽检 2026-12-13T03:5xZ）

| 通道 | 结果 |
| --- | --- |
| GitHub Release 主源（API digest 核验） | ✓ digest=sha256:af217efa… · 3776996 bytes · asset 上传 digest match=true · releases/latest=v2.1.34（published 2026-12-13T03:50:24Z） |
| Gitee raw @cdn | ✓ 3776996 bytes SHA 一致 |
| gh-proxy.com | ✓ 3776996 bytes SHA 一致（转发官方 Release 字节 = 主源等价核验） |
| ghfast.top | ✓ 3776996 bytes SHA 一致 |
| gh.ddlc.top | 高峰 429 限流（已知形态，上版同源记录；客户端停滞闸/记分卡结构性免疫） |
| gcore.jsdelivr @cdn | ✓ 3776996 bytes SHA 一致 |
| testingcf.jsdelivr @cdn | ✓ 3776996 bytes SHA 一致 |
| cdn.jsdelivr @cdn | ✓ 3776996 bytes SHA 一致 |
| jsDelivr @tag 清单链（客户端探测链） | ✓ v2.1.34/96600（gcore/cdn/testingcf 三域一致） |
| update-manifest 工作流（run 49063559356） | ✓ exit 3 幂等 SKIP——「versionCode 96600 清单已在库（APK 同源且渠道面完整）」，预置清单与工作流输出字节级一致，main 无分叉 |

沙箱到 GitHub Release 直链下载超时（github.com:443 环境性抖动——同会话 cdn 分支推送/Release API 全通）——主源字节正确性由 ①asset 上传 digest match=true ②GitHub API digest 复核 ③gh-proxy/ghfast 代理转发字节 SHA 一致 三重闭环。

## 五、反馈答复（CLAUDE.md §六.9 纪律，2026-12-13 完成）

- ✓ #2640（首页暂停防护失效·v2.1.33 HONOR AAP-AN00）：根因（setMasterOn 只写 enableAutomator，引擎匹配管线零消费——P12 档案）+ 修复说明 + 验证步骤 + 升级指引——HTTP 201
- ✓ #2630（部分应用广告没跳过·v2.1.32 HONOR YAL-AL00）：分类默认关根因 + v2.1.34 默认开启改善 + 拍屏选点自救引导——HTTP 201
- 卫士内回复数据面：gen-replies-json（2661 条全库拉取 → 89 设备文件，cd16e0c2 含 6 条目）+ push-extras-branch（fonts-dist 字体 20 文件经 extras 分支字节级恢复后全量重建——沙箱回收致 fonts-dist 丢失，从 origin/extras 检出复原，v2.1.23 缺件即丢件铁律规避）；Gitee/GitHub raw 双源 200

## 六、发布链路备忘

- GitHub git 直推通道本会话可用（github.com:443 通——cdn 分支 force update 实测；foojay→github.com 资产仍封锁：JDK 走 ~/.jdks 本地探测规避）
- Gitee raw force-push 传播延迟 ~60s 实测复现（§四十八.3 已知形态：先 404 后 200，SHA 逐字节一致）
