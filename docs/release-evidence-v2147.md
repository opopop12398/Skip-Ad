# v2.1.47 发布证据档（订阅删除入口·孤儿订阅自救版）

> 发布日期：2026-12-18（UTC）· 发布执行：AI 会话（任务书授权「正式启动 Skip-Ad 版本更新与发布任务」）
> 本档为 §5.5/§5.6 发布纪律的证据记录，终报见 reports/feedback/RELEASE-v2.1.47-REPORT.md

## 一、版本与提交链

| 项 | 值 |
|---|---|
| 版本 | v2.1.47 · versionCode 97900（97800 + 100，单调递增） |
| 功能主提交 | 3aa139e（#2913 订阅删除入口全链）· 892c47f（治理自愈/单向门/文案纠偏）· f5e1b42（诊断增强） |
| 版本三件套提交 | bc9f84e（build.gradle + CURRENT_RELEASE + CHANGELOG） |
| dist 归档提交 | 99d716e（tag v2.1.47 指向此提交） |
| 清单提交 | c45b6f5（CI update-manifest 工作流自动）+ 98cb334（README 版本三件/下载表/SHA）+ 44a90d6（kilo 同步脚本） |
| 远端 main HEAD | 44a90d6（发布后核验） |

## 二、构建证据（四闸全过 · 真实执行）

```
$ ANDROID_HOME=/home/z/android-sdk bash scripts/release-build.sh 2.1.47 dist/adshield-v2.1.47.apk
✓ 闸1：工作树干净
✓ 闸2：HEAD == tag v2.1.47（versionNameSuffix=null）
✓ 闸3：keystore 在位，注入 GKD_* 四属性
BUILD SUCCESSFUL in 3m 58s（150 tasks）
✓ 闸4：versionName=2.1.47（无后缀）· versionCode=97900（>97800）· 官方证书 ✓
✓ 产物：dist/adshield-v2.1.47.apk · 4322537 bytes
✓ SHA-256：f0c54ecacba6977480e6d2f999dd2c338c03e814134a6d1dcf46e5759dc1b387
```

构建环境：沙箱 Android SDK 实装（commandline-tools + platforms;android-37.0 + build-tools;37.0.0 + platform-tools，licenses 全接受）；JDK 21.0.13（openjdk）；Gradle 9.8.2；AGP 9.5.0。低内存配方（workers=1 · in-process · -Xmx1300m/MaxMetaspace=640m）——默认配方 Compose 编译器 OOM（kotlin daemon 堆耗尽），配方切换后 1m38s 通过。

## 三、产物独立核验

| 项 | 结果 |
|---|---|
| aapt badging | package: name='com.zai.adshield' versionCode='97900' versionName='2.1.47' · minSdk 26 · targetSdk 37 ✓ |
| apksigner 证书 | V2 · SHA-256 `05ada6e3f7a4fc6bf77449611c24f51e1ef4caa0a91a5cdd02c4d877738e6f79` == 官方基线 == v2.1.46 历史版（逐字节一致）✓ |
| 签名方案 | v1(JAR)=false · v2=true · v3/v3.1=false（与 v2.1.46 同形态——AGP 默认，覆盖安装兼容）|
| 功能在包验证 | dex 含 `subsRemoveAsync`（桥方法）；assets/www/app.js 含 `data-sub-del`（按钮）×2 + `subsRemoveAsync` 调用 ×4 + removable 逻辑 ×4 ✓ |
| Release 资产回验 | 下载 Release 资产与本地构建 `cmp` 字节一致 ✓ |

## 四、测试与门禁（全部真实执行）

| 门禁 | 结果 |
|---|---|
| 订阅域 jvmTest | 21 测试类 **159/159 全绿**（157 存量 + 2 新增：isUserRemovableSubscription 保护裁决全矩阵 / removable 字段三态）|
| androidMain 编译 | `:gkd-android:compileGkdReleaseKotlin` BUILD SUCCESSFUL（低内存配方——上两轮 BLOCKED 随 SDK 实装解除）|
| check-appjs | ✓（语法 + 14 关键符号 + JS 对话框禁令零调用）|
| check-version-record --expect-version 2.1.47 | ✓（三方一致 · 发布完成态：记录日期 2026-12-18 == 清单 publishedAt UTC 日期）|
| secret-scan | ✓（金库零容忍/引用面/泄露扫描三面通过）|
| update_manifest 九重闸 | exit 0（显式抬码 25700→97900 跨段 + 签名闸 + 同码幂等）|
| test_update_manifest.py | 58 用例 3 失败——**历史预存基线**（v2.1.46 发布提交 747e1f1 同 3 败：测试期望 v8.2.5 时代七通道结构，未随 v2.1.44 镜像链调整更新；零新增失败，实证在案）|
| 真机验证 | **BLOCKED**（沙箱无真机——删除确认弹窗/页面刷新/重启恢复待真机解锁；自动化覆盖：保护裁决/幂等/JSON 形态均经 jvmTest）|

## 五、发布后核验（发布 ≠ 上传成功）

| 项 | 结果 |
|---|---|
| GitHub Release | #488204187 · v2.1.47 · prerelease=False · make_latest ✓ · 正文含行首 `versionCode: 97900`（API 兜底解析依赖）✓ |
| 资产 | adshield-v2.1.47.apk · 4,322,537 B · state=uploaded ✓ |
| 下载通道抽检（五道） | GitHub Release ✓ · gh-proxy ✓ · gcore@cdn ✓ · testingcf@cdn ✓ · cdn.jsdelivr@cdn ✓——全部 SHA-256 一致 |
| 更新清单 | jsDelivr@main：2.1.47/97900 ✓（cdn/fastly 域已新鲜；gcore/testingcf 陈旧 97800——jsDelivr 分支缓存 12h 自然过期窗口，客户端多源合流不受阻）|
| 客户端升级模拟 | 97900>97800（v2.1.46）/>97700（v2.1.45）/>86400（v7.15.14）全部触发更新提示 ✓ · 签名一致覆盖安装授权保留 ✓ |
| kilo 兜底源 | v2.1.47 清单已同步（kilo 仓 c1edd08——scripts/sync-kilo-manifest-v2147.mjs）✓ |
| cdn 孤儿分支 | c422fa6（树内仅本版 APK）✓ |
| extras 分支 | 无新答复，维持 74b8272（fonts 20 件 + replies 141 设备文件）✓ |

## 六、已知偏差与如实记录

1. **tag 树清单为上一版（2.1.46/97800）**：tag v2.1.47 指向 dist 归档提交 99d716e（不含 v2.1.47 清单——清单由 CI 在 tag 推送后生成）。与 v2.1.46 发布形态完全一致（其 tag 树清单=2.1.45）。影响：客户端 @tag 相拿到旧清单（versionCode 97800 < 97900 → 该相不返回，继续 @main 相拿到新版）——**无卡死风险，仅相邻版本引导略慢**。不移动已发布 tag（skill §11 将 tag 移动列为高风险：Release 变 draft + published_at 刷新 + 边缘缓存回放；且 CLAUDE.md §四十六对两段式推送有明确事故档案）。改进项记入待办：下版发布按「本地 tag@release 提交（不推）→ 构建 → dist/manifest 提交 → 删 tag 重打最终提交 → 一次性推 main+tag」的正确时序执行。
2. **Gitee 双通道未同步（BLOCKED）**：沙箱无 ~/.gitee-token——Gitee Release 附件直链与 raw@cdn 镜像两道未更新（Gitee raw 实测 404）。客户端影响有限（清单 6 道镜像中其余 5 道全部就绪；Gitee 首道失败自动落 gh-proxy/CDN）。凭据恢复后执行：Gitee Release 创建 + Gitee cdn 分支推送（scripts/push-gitee-mirror.sh 家族）。
3. **真机验证 BLOCKED**：见 §四。

## 七、回滚方案

- 代码回滚：revert 3aa139e/892c47f（删除入口与治理自愈独立可回退）
- 发布回滚（如需）：Release 置 prerelease + make_latest=false → 清单 `git show 747e1f1:update/latest.json` 字节级恢复 → README 直链切 v2.1.46——versionCode 97800 < 97900 满足「旧码 ≥ 新码不覆盖」客户端守卫（用户已装 97900 不被降级）
- 无数据回滚需求（v2.1.47 无 schema/设置键变更）
