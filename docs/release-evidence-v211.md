# v2.1.1 发布证据 · 反馈驱动：弹窗提速 + 荣耀规则 + 提示开关（versionCode 89600）

> 发布时间：2026-12-03 · tag `v2.1.1` · 前置 v2.1.0（89500）。用户指令：「扫描日志优化12小时内最新的反馈和日志，尽量修复用户的反馈问题，优化提速版本更新后的版本弹窗，遇到经常出现且你还出错的问题你就永久记录下来。」

## 一、12h 扫描画像（2026-12-02T16:32Z 起 · 222 Issue）

| 维度 | 数据 |
| --- | --- |
| 通道分布 | 8小时自动 121 · 72小时自动 39 · 非日志类 32 · 手动 23 · 意见反馈 6 |
| 版本分布 | v8.1.3 ×92（41%——旧版噪声：订阅更新失败已在 v8.1.7 修复）· v8.1.2 ×30 · v2.1.0 ×29 · v8.3.0 ×14 · v8.2.10 ×10 |
| 意见反馈 | #2108/#2107/#2105 荣耀三件套不跳过 · #2092 想关跳过提示 · #2020 飞鸟听书不跳过 · #2122 更新太频繁 |
| 引擎信号 | 订阅更新失败 ×32（全部旧版）· 点击后仍在 ×41 · 无障碍断开 ×7 |

## 二、修复与依据

1. **版本横幅提速三件套**（72c30d8，本版落码）：启动预热在途共享 + @tag 相加速通道（实测双代理 200 · 0.7-0.93s · 缺 tag 404 快失败）+ 回前台 30 分钟周期再检查。E2E T1-T6 全过（首见横幅 1 次网络调用即弹 / 30 分钟内回前台零重查 / +31min 再检查触发 / 处置钉不重弹 / 零层缓存秒弹 / 0 页面错误）。
2. **荣耀三件套 + 飞鸟听书官方补充规则**（b566880）：远端订阅最新版（v89/v652）实测不含 com.hihonor.cloudmusic / com.hihonor.youku.video / com.hihonor.health / cn.longniu.pages 应用条目；667 全局组 matchSystemApp=false 对预装系统应用不生效。VendorSplashRules 批次 v1 合入本地订阅，jvmTest 5 项契约（可解析/参数对齐/空订阅合入/二次合入拒绝/用户同名组永不覆盖）全绿。
3. **「跳过触发提示」开关**（b566880）：toastWhenClick 此前无 H5 入口（#2092 实锤「设置有但无入口」反模式）。三件套接线：setStateBool actionToast + subState actionToast 键 + 首页开关卡片。
4. **match_miss 跨窗口节流**（1889577，本版落码）：同款 3 窗静默 + 10 分钟 1 条汇总，jvmTest record 批含节流回归 5 项全绿。

## 三、构建与核验

- 构建：`GKD_*（官方 keystore）./gradlew :gkd-android:assembleGkdRelease -Dorg.gradle.workers.max=1`（沙箱 4GB 生存参数：`-Dorg.gradle.jvmargs="-Xmx1150m -XX:MaxMetaspaceSize=440m"`——1000m 编译期 Java heap OOM / 1300m 内核 OOM-kill，1150m 实测通过）→ BUILD SUCCESSFUL。
- 验签（§5.1）：v2 证书 SHA-256 `05ada6e3f7a4fc6bf77449611c24f51e1ef4caa0a91a5cdd02c4d877738e6f79` ✓（== 历史正式签名）。
- 版本元数据：package `com.zai.adshield` · versionName `2.1.1`（无 git 后缀，tag `v2.1.1-build` 打在构建提交 7a43f81）· versionCode `89600` ✓。
- APK：SHA-256 `ab9ea319cce18dbbdca800f1cb76cd3a9d42e31d4b77ac40c69e6e4baabffeb6` · 3626123 字节。
- §5.3 预检（update_manifest.py 签名闸 + 显式抬码 21100→89600 跨存量段）exit 0 ✓ · `check-version-record --expect-version 2.1.1` 三方一致 ✓ · `test_update_manifest` 52/52（夹具同步：移除 8.2.9 新增 2.1.1）✓ · `check-appjs` 11 符号 ✓ · secret-scan 零泄漏 ✓。
- dist 纪律：移除 8.2.9（非夹具最旧），新增 2.1.1（在场 8 个全量钉死）。

## 四、发布后核验（六通道）

- [x] main 推送（f06f526..17fafd3）+ tag v2.1.1 → 17fafd3（dist 提交，树自含本版清单）
- [x] GitHub Release `v2.1.1` id=467298316（正文含行首 `versionCode: 89600` 元数据行）+ APK 上传（digest `sha256:ab9ea319…bffeb6` == 本地 ✓）
- [x] 官方直链 + ghfast.top + gh-proxy.com 三源字节级一致（SHA-256 `ab9ea319…bffeb6` 复核 ✓）
- [x] jsDelivr @tag 清单三域（fastly/gcore/testingcf）@v2.1.1 → 2.1.1/89600/ab9ea319… 全新鲜 ✓
- [x] `releases/latest` API = v2.1.1（资产 adshield-v2.1.1.apk）✓
- [x] update-manifest 工作流（run 2026-12-03T05:32:00Z）success ✓

## 六、反馈回复台账

6 条意见反馈全部回复（HTTP 201）：#2108 / #2107 / #2105（荣耀三件套——v2.1.1 官方补充规则 + 升级引导）· #2092（跳过提示开关路径）· #2020（飞鸟听书补规则）· #2122（旧版下载通道问题升级引导）。回复脚本 scripts/release-tmp/reply-issues-v211.mjs。

## 五、反馈处置台账（6 条意见反馈）

| Issue | 类型 | 处置 |
| --- | --- | --- |
| #2108 荣耀音乐 / #2107 荣耀视频 / #2105 荣耀运动健康 | 广告没跳过 | 本版官方补充规则（自动合入本地订阅）+ issue 回复引导升级 |
| #2092 想关「已跳过」底部提示 | 功能建议 | 本版首页「跳过触发提示」开关 + issue 回复操作路径 |
| #2020 飞鸟听书 | 广告没跳过 | 本版官方补充规则 + issue 回复 |
| #2122 更新太频繁/五六次才成功 | 更新下载问题 | v8.2.7 旧版无固定通道修复（8.2.9 起在途接续 + 2.1.1 提速）；issue 回复引导升级 |
