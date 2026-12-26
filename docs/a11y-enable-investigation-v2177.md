# v2.1.77 无障碍开启问题排查与修复（更新后「开启不了」）

> 排查日期：2026-12-26 · 分支：`test/v2.1.77-iteration`（未发版、未改版本号）
> 触发反馈：
> - #3793 `[意见反馈][v2.1.76] 其他 · 无法开启（Redmi M511CD · Android 17）`
> - #3801 `[意见反馈][v2.1.76] 其他 · 一直开不了无故障，小米手机OS4系统，按教程也不行（Xiaomi 23116PN5BC · Android 17）`

---

## 一、线上证据（反馈 #3801 引擎日志）

#3801 的诊断日志里出现稳定的失败序列：

```
[12-26 10:22:08] 🔌 无障碍服务已连接（SelectToSpeakService）· 引擎开始监听
[12-26 10:22:08] 🔧 设置归一：enableMatch := true
[12-26 10:22:08] 🧱 规则未参与评估（com.android.settings）…
[12-26 10:22:09] ⚠️ 无障碍服务已断开（系统回收/手动关闭）
[12-26 10:22:13] 🔧 设置归一：enableMatch := false
```

10:22:31、10:24:51、11:10:18、14:25:58、14:26:24 每次手动开启都重复同一序列：
**连上 → 约 1 秒后断开 → 总闸/匹配被置 false（「防护已暂停」）→ 之后再开依旧弹回**。
#3793（Redmi · Android 17）诊断为「引擎状态：无障碍服务未运行」，多次尝试未成功。
两台设备此前均正常跳过（12-25 日志有大量成功动作），更新到 v2.1.76 后先后失效；
同时段其它机型（含同型号 Xiaomi Android 17 的 #3739）v2.1.76 正常工作，说明不是全量崩溃。

---

## 二、三方源码对照（参考实现 / GKD 上游 / 我们 v2.1.76）

> 参考实现 = 内部对照源码；GKD 上游 = `gkd-kit/gkd` 当前 `main`（我们的基线即其移植）。
> 我们的 `AutomatorServiceSwitching.kt` 与上游逐字一致，`A11yService.kt` 只多出产品层逻辑。

| 面 | 参考实现 | GKD 上游 | 我们 v2.1.76 | 判定 |
| --- | --- | --- | --- | --- |
| 服务连接时模式/组件不符 | 按实际组件继续运行；内部组件受控显隐 | `onServiceConnected` 直接 `shutdownForReplacement()`（`!useA11y` 或组件≠首选即自禁用） | v2.1.76 已改为自动切回无障碍模式 + 采纳实际组件（`service_mode_adapted` / `service_component_adopted`） | ✅ 已对齐参考实现 |
| 断开事件的语义 | 持久化意图台账：`last_known_on` / `explicit_off` / `system_event` 分开记账；系统事件与用户显式关闭绝不混用 | 任何 `onDestroyed` 都 `updateEnableAutomator(false)`，无意图账本 | 同上游：任何非 replacement 断开都关总闸并提示「已停止」 | ❌ **系统回收被误判成用户关闭** |
| 受控重启（移除→延时→补回） | 单一写替，不制造假 OFF 边；失败回滚；重试有预算 | `enableA11yService`：移除→写设置→`delay(1000)`→`canContinueA11yRequest(automatic=true)`（要求 `enableAutomator` 为真） | 同上游 | ❌ **自噬竞态**：移除触发的 `onDestroyed` 把总闸关成 false → 延时后判定中止 → 组件留在系统登记之外，服务再也开不起来（与 #3801 日志的 1 秒断开+设置归一完全吻合） |
| 系统回收后自动重绑 | `A11yRestore.recover`：按事件窗口 + 次数预算重写系统登记；无权限时不伪造 | 无（只依赖系统自动重绑 + 前台 H5 轮询） | H5 只做 15s 轮询等待；原生无重绑触发、无限频记录 | ❌ 系统回收后只能干等 |
| 覆盖安装 / 开机恢复 | `BootReceiver` 同时监听 `BOOT_COMPLETED` + `MY_PACKAGE_REPLACED` + `USER_UNLOCKED` → `markSystemEvent` → 自动写回登记；尊重 `explicit_off` | `BootReceiver` 只监听 `BOOT_COMPLETED` → `fixRestartAutomatorService()` | 同上游（仅 `BOOT_COMPLETED`）；**没有 `MY_PACKAGE_REPLACED`**，更新后 ROM 若清掉登记不会自愈 | ❌ 更新后恢复缺口 |
| 内部无障碍组件 | 触摸优化 / 伴生服务清单 `android:enabled="false"`，仅系统登记引用时 `setComponentEnabledSetting` 动态启用并等系统重新注册；系统列表只显示一个入口 | 三个服务全部默认启用、全部出现在系统无障碍列表 | 同上游；伴生服务无请求时 `onConnected` **立即 `disableSelf()`**——用户误开「开屏卫士伴生服务（请勿手动开启）」就是「点开马上弹回/无法开启」 | ❌ 误开内部条目体感无法开启 |
| 连接后状态恢复 | `recordBind` 记确认态；界面按真实授权呈现 | 服务连上只写 `enableAutomator=true` | 同上游：`enableMatch` 仍为 false，靠 `RuleStateSelfHeal` 5 秒轮询拉齐——开启后最长 5 秒处于 `matching_disabled`，日志反复出现「设置归一」/「防护已暂停/已恢复」 | ❌ 开启后短暂假暂停 |
| 受限设置 / 安装来源引导 | FAQ 明示：按钮能点但开不起来时，用系统文件管理器走系统安装器覆盖安装；ColorOS 另有无障碍豁免名单与无障碍快捷方式 | 无 | H5 帮助已有「允许受限的设置」步骤，缺「系统安装器覆盖安装」一条 | ⚠️ 补齐引导 |

---

## 三、根因结论

**代码级确定缺陷（本仓库自身，已复现于模拟测试）**

1. **受控重启自噬竞态（最可能直接造成 #3801 的「连接→1s 断开→暂停」循环）**
   `fixA11yService` / `startA11yService` 调用 `enableA11yService(restartIfEnabled=true)` 时，
   先从 `ENABLED_ACCESSIBILITY_SERVICES` 移除本组件 → 系统解除绑定触发 `onDestroyed` →
   旧 `onDestroyed` 认为「非切换/非临时 = 用户关闭」→ `updateEnableAutomator(false)`；
   1000ms 后 `canContinueA11yRequest(component, automatic=true)` 读到
   `enableAutomator == false` → 判「用户已取消」直接 return，**组件没有补回**。
   结果：用户看到开关弹回、总闸被关成「已暂停」，再点开启又可能再次撞上同一竞态。
2. **系统回收被误判为用户关闭**：同一 `onDestroyed` 逻辑把 ROM 回收/重绑（组件仍在系统登记）
   也关总闸、弹「已停止」，并在 5 秒内把 `enableMatch` 归一成 false（`防护已暂停`）。
   而「已暂停」态在旧代码里又是重启判定的中止条件，两者叠加形成无法恢复的死循环。
3. **覆盖安装后无自愈入口**：没有 `MY_PACKAGE_REPLACED` 接收器、没有用户意图台账，
   ROM 在更新后清掉无障碍登记时，应用不会再写回（即使持有 `WRITE_SECURE_SETTINGS`）。
4. **内部组件暴露**：三个无障碍服务全在系统列表；误开「伴生服务（请勿手动开启）」会
   立即 `disableSelf()`，体感就是「无法开启」；而 #3793 的日志里正是「从未连上主服务 + 服务未运行」。
5. **开启后 `enableMatch` 恢复滞后**：连上后最长 5 秒 `matching_disabled`，日志出现
   「设置归一」「防护已暂停/已恢复」反复横跳，用户以为没开成功。

**外因（如实说明）**
两台反馈机均为 Xiaomi/Redmi · Android 17（HyperOS 4）。ROM 自身会在后台/更新/重绑时回收
第三方无障碍服务；若应用没有写安全设置权限，原生无法绕过系统拒写（这是系统安全边界，不是本应用能单方面突破的）。
参考实现的应对是：意图台账 + 权限在场时自动写回 + 内部组件隐藏 + 准确引导；
本次按同一思路把可代码修复的 5 项全部补齐。

---

## 四、修复清单（本分支提交）

| 文件 | 变更 |
| --- | --- |
| `gkd-app/src/commonMain/kotlin/li/gkd/app/service/A11yEnablePolicy.kt`（新增） | 纯决策表：断开是否关总闸（`shouldClearMasterOnDisconnect`）、受控重启续行（`shouldContinueRestart`，只看模式/首选组件，不看总闸）、自动重绑条件与限频（`shouldAutoRebind`）、系统事件恢复动作（`systemEventRecovery`：`NONE/REBIND/REENABLE`）、连接后主状态（`restoredMasterState`）、内部组件显隐（`internalComponentNeeded`） |
| `gkd-app/src/androidMain/kotlin/li/gkd/app/service/A11yRecovery.kt`（新增） | 用户意图台账（`last_known_on` / `explicit_off`）、`controlledRestart` 标志、内部组件按登记对账显隐与动态启用（`ensureComponentReady`：`setComponentEnabledSetting(DONT_KILL_APP)` + 等无障碍框架重新注册，超时 2.5s） |
| `gkd-app/src/androidMain/kotlin/li/gkd/app/service/A11yService.kt` | 连接：`markUserEnabled()` + 总闸与匹配一起恢复为开；断开：识别受控重启/临时关闭/系统回收；系统回收不关总闸，经 1200ms 复核后「登记已无本组件 = 用户关闭」才关总闸并记显式关闭；登记仍在则按限频触发自动重绑（`a11y_auto_rebind` 日志）；新增 `companionComponent` |
| `gkd-app/src/androidMain/kotlin/li/gkd/app/service/AutomatorServiceSwitching.kt` | `enableA11yService`：已绑定直接成功（不再误拆刚连上的服务）；内部组件先 `ensureComponentReady`；重启段 `controlledRestart` 全程置位 + `finally` 复位 + `clearExplicitOff`；续行改用 `canContinueRestart`（不再被自关的总闸中止）；`switchAutomatorService` 关闭分支记 `markUserDisabled`；`fixA11yService` 登记在场时清历史显式关闭标记；新增 `recoverA11yAfterSystemEvent(event)`（覆盖安装/开机恢复 + 日志 `a11y_system_recovery`） |
| `gkd-app/src/androidMain/kotlin/li/gkd/app/service/CompanionServiceController.kt` | 写入伴生组件前先 `ensureComponentReady`（隐藏组件未启用时系统不会绑定）；写入后同步内部组件显隐 |
| `gkd-app/src/androidMain/kotlin/li/gkd/app/App.kt` | 启动 IO 块对账一次内部组件显隐（旧用户升级后也能隐藏未使用的内部条目） |
| `gkd-app/src/androidMain/kotlin/li/gkd/app/receiver/BootReceiver.kt` | 同时处理 `BOOT_COMPLETED` 与 `MY_PACKAGE_REPLACED`：`goAsync` + 独立线程 `runBlocking { recoverA11yAfterSystemEvent(event) }`（避免广播返回后进程被回收） |
| `gkd-android/src/main/AndroidManifest.xml` | `BootReceiver` 增 `MY_PACKAGE_REPLACED`；`SelectToSpeakServicePrivileged` / `SelectToSpeakServiceCompanion` 增 `android:enabled="false"`（系统列表只留「开屏卫士」入口） |
| `gkd-android/src/main/assets/www/app.js` | 无障碍帮助「通用排查」补一条：开关能点但马上弹回时，用文件管理器走系统安装器覆盖安装 |
| `gkd-app/src/jvmTest/kotlin/li/gkd/app/service/A11yEnableFlowSimulationTest.kt`（新增） | 纯 JVM 状态机模拟测试（13 项，见 §五） |

### 行为变化（自查）

- 用户主动在应用内关闭 / 系统设置关闭：仍会关总闸并写 `explicit_off`，覆盖安装/开机**不会**擅自复活。
- 系统回收（登记仍在）：不再把总闸关成「已暂停」；有 `WRITE_SECURE_SETTINGS` 时限频自动重绑，无权限时只记录日志（不伪造恢复）。
- 覆盖安装（`MY_PACKAGE_REPLACED`）：此前开过、非显式关闭、有写安全设置权限 → 登记被 ROM 清掉则重写登记并置 `ACCESSIBILITY_ENABLED=1`；登记仍在则只确认绑定；无权限落 `a11y_system_recovery` level=1 提示用户手动开启。
- 内部组件默认隐藏；自动化/特权会话需要时动态启用并等系统注册后再写登记。

---

## 五、模拟测试（`A11yEnableFlowSimulationTest`，13/13 通过）

| 用例 | 覆盖 |
| --- | --- |
| `legacyRestartRace_reproducesCannotEnable` | 复刻 v2.1.76 病灶：移除触发的断开关总闸 → 续行判定失败 → 组件未补回（证明模拟与线上日志同构） |
| `controlledRestart_survivesRemovalDisconnect_andReAddsComponent` | 修复后：受控重启期间断开关不掉总闸、不记显式关闭、组件补回并重新绑定、标志复位 |
| `delayedBindArrivesDuringRestartWindow_doesNotAbortRestart` | 重启窗口内迟到绑定再断开，不中止重启 |
| `manualEnable_restoresMasterAndMatchTogether` | 系统设置手动开启后总闸+匹配同时恢复（无 5 秒假暂停窗口） |
| `systemRecycle_keepsMasterOn_andSchedulesThrottledRebind` | 系统回收保持总闸；自动重绑触发；10 秒限频（窗口内不重复、超窗可再试） |
| `userDisablesInSystemSettings_turnsMasterOffOnlyAfterFollowUpConfirms` | 用户关闭：复核确认后关总闸并记显式关闭 |
| `disconnectWithStaleRegistration_thenUserOffConfirmedAtFollowUp` | 断开回调先于登记删除：复核时登记已消失 → 关总闸；仍在则走重绑 |
| `packageReplaced_recoveryDecisionMatrix` | 覆盖安装恢复决策矩阵（清登记→REENABLE；登记+总开关在→REBIND；无权限→NONE；显式关闭→NONE；从未开启→NONE） |
| `packageReplaced_reEnableRestoresServiceEndToEnd` | 覆盖安装后重写登记 → 绑定 → 状态恢复闭环 |
| `restartAbortedWhenUserSwitchesToAutomationMode_isIntended` | 重启中用户切自动化模式：中止且复位标志，组件不补回（预期） |
| `internalComponents_hiddenUntilReferenced` | 内部组件默认隐藏、登记引用才启用、移除后重新隐藏；系统可见条目只剩「开屏卫士」 |
| `autoRebindGuards` | 自动重绑 6 个前置条件逐项否决 |
| `clearMasterTruthTable` | 断开关总闸真值表（替换/受控重启/临时关闭/仍在登记 均不关） |

执行记录（真实）：

- `.\gradlew.bat :gkd-app:jvmTest --tests "li.gkd.app.service.A11yEnableFlowSimulationTest" --console=plain`
  → `A11yEnableFlowSimulationTest[jvm] tests="13" skipped="0" failures="0" errors="0"`
- `.\gradlew.bat "-Dorg.gradle.jvmargs=-Xmx2g -XX:MaxMetaspaceSize=768m -Dfile.encoding=UTF-8" "-Dorg.gradle.workers.max=1" "-Dkotlin.compiler.execution.strategy=in-process" :gkd-app:compileAndroidMain --console=plain --no-configuration-cache`
  （`ANDROID_HOME` 指向本机 Android SDK）→ `BUILD SUCCESSFUL in 4m 5s`

---

## 六、未完成 / 遗留（如实记录）

- **未做真机复测**：反馈机型（Xiaomi 23116PN5BC / Redmi M511CD · Android 17）本环境不可用；以上为源码对照 + JVM 模拟验证，真机仍需复测：手动开关无障碍、切模式后手动开、覆盖安装后 ROM 清登记场景。
- **无 `WRITE_SECURE_SETTINGS` 的设备**：ROM 若持续撤销无障碍，原生只能提示与引导（系统边界）；可引导用户用参考实现同款「ADB/Shizuku 授权」或「允许受限的设置 / 系统安装器覆盖安装」。本次未新增 ADB/Shizuku 一键授权入口（超出本轮范围）。
- **参考实现还有、本轮未做**：ColorOS 无障碍豁免名单写入（本应用已有对应思路但未接入）、系统无障碍快捷方式（音量键）目标写入、进程退出/任务移除后的 JobScheduler 级恢复。这些针对 ColorOS / 强清后台场景，可留待后续版本。
- **Android 17 / HyperOS 的截屏策略**：v2.1.76 新增的微信朋友圈截图识别循环（900ms 轮询）与第三方无障碍被系统回收是否存在因果关系，本环境无法实证；如后续真机复现，可优先排查该路径的音量/耗电/隐私策略影响。
