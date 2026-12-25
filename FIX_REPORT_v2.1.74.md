# Skip-Ad v2.1.74 测试缺陷修复与复验记录

- 基线：`v2.1.73`（测试报告 `e:\skid-ad\v2.1.73-全量测试报告.md`）
- 修复版本：`2.1.74` / `versionCode 100600`
- 修复范围：D1（P1 深色模式跨端同步）、D2（P1/P2 特权页中英混排）、D3（P2 失败反馈误标成功）；不改业务/引擎/Bridge/Manifest/签名。

## D1 H5 深色模式同步到原生页面

- 根因：H5 `store.set` 用 `JSON.stringify` 写值，`webui_kv` 中 `uiDark` 实为带引号的 `"on"` / `"sys"`，`uiDarkFrom/uiDarkTo` 为 `"\"19:00\""`；原生 `resolveModuleDark()` 按裸值比较永不匹配，自定义时段解析同样失败。
- 修复：[ModuleUi.kt](skip-ad-v8/gkd-app/src/androidMain/kotlin/li/gkd/app/ui/module/ModuleUi.kt) 新增 `readKvString()`：对带引号值按 `org.json.JSONTokener` 解码，历史裸值原样兼容；`uiDark` 与起止时间统一走该解码。
- 复验：模拟器（API 33，英文系统）H5 设「夜晚」→ 进入规则页显示深色主题（截图 `fix-verification/13-h5-dark.png`、`14-rules-dark.png`）；测试后已恢复「跟随系统」。

## D2 特权服务页英文系统下中英混排

- 根因：priv-kit 的 Compose 文案由 Compose Resources 按 `Locale.current` / Activity 资源配置解析；`PrivilegeUi.setLocale()` 只影响其后台服务文案，不影响 Compose `stringResource`。
- 修复：[PrivilegeServiceActivity.kt](skip-ad-v8/gkd-app/src/androidMain/kotlin/li/gkd/app/ui/PrivilegeServiceActivity.kt)：
  1. `attachBaseContext` 以 zh-CN 创建配置上下文并保存本地化 `Resources/Configuration`，覆写 `getResources()` 让 Activity 资源查找命中中文；
  2. `setContent` 外层仅提供 zh-CN `LocalConfiguration`（不替换 `LocalContext`，保留 `LocalActivity`，避免 priv-kit `LocalActivity.current!!` 空指针）；
  3. `Locale.setDefault(zh-CN)` + `PrivilegeUi.setLocale(zh-CN)` 覆盖进程默认与 priv-kit 服务通知。
- 复验：英文系统模拟器进入特权服务页，UI 树全部为中文（未启动 / 就绪 / 根 / 手动 / 外部 / 保持后台连接 / 设备指纹 / 无线调试 / 配对 / 启动 / 静态端口 等，`fix-verification/10-privilege-zh.xml` 与截图 `10-privilege-zh.png`）。

## D3 失败反馈误标成功样式

- 根因：`PrivilegeFeedbackBanner` 仅匹配中文失败关键词；英文/非中文错误（`Root is not available`、`Startup failed`）被判为成功（品牌浅绿 + 对勾）。
- 修复：[PrivilegeServiceActivity.kt](skip-ad-v8/gkd-app/src/androidMain/kotlin/li/gkd/app/ui/PrivilegeServiceActivity.kt) 新增 `isPrivilegeFailureMessage()`，中文关键词补齐（不可用/不支持/未授权/无权限/未找到等），并补英文失败词（failed/failure/error/exception/not available/unavailable/denied/timeout/cannot/unable/refused/unsupported/invalid/not found/no permission/cancel 等，大小写不敏感）。
- 复验：Root Tab → 启动（无 root 模拟器）→ 反馈条显示警示色 + 警示图标「Root 权限不可用」，启动日志记录真实失败（`fix-verification/12-root-fail-banner.png`、`12-root-fail.xml`）。

## 构建与产物

- Release/Debug 任务构建成功（`gkd-android-gkd-release.apk`，versionName `2.1.74`，versionCode `100600`）
- 签名校验：`CN=AdShield`，证书 SHA-256 `05ada6e3f7a4fc6bf77449611c24f51e1ef4caa0a91a5cdd02c4d877738e6f79`
- APK SHA-256：见 `dist/adshield-v2.1.74.apk` 对应提交信息与交付说明
- 复验截图/UI 树：`e:\skid-ad\test-artifacts-v2.1.73\fix-verification\`

## 未处理项（保持记录）

- D4（H5 夜晚模式状态栏图标仍偏深）：复验仍存在（截图 `fix-verification/16-night-again.png`），本轮未改；建议后续在 H5 主题切换时通知原生刷新状态栏图标明暗。
- D5（启动日志 R8 混淆堆栈）、D6（版本记录旧文案）：内容/展示优化项，未在本轮修改范围。
- 上一轮 JVM 单测 `UpdateDownloaderSlowLaneTest.twoSlowSourcesKeepTheSurvivor` 为测试夹具共享假时钟的已知非确定失败，本轮未改下载逻辑，未重跑全量 JVM 单测（本轮仅 Android UI 代码改动，编译与 lintVital 通过）。
