# Skip-Ad 诊断剧本库（references/diagnosis-playbooks.md）

> 5 个高频真实场景的完整诊断流程演练，是 `skip-ad-project` SKILL.md §七的落地文件。每个剧本基于**当前源码**（2026-12-17 HEAD `93441311` 核实全部路径与日志字面量）+ **真实历史事故**构建；2026-12-18 升级：每剧本插入"上游对照"步骤（对照资产：`gkd-snapshot/` 固定基准 301e7e0a + `upstream-comparison/` 映射与差异表，均位于本 references/ 目录内）。
> **性质声明**：这是"接到该类问题时照单执行"的流程剧本。剧本中的"已知根因模式"全部来自已归档的真实事故（标注出处），但**每次实际诊断必须重新取证建立当前证据链，不得把历史结论直接冒充当前根因**。剧本本身没有编造任何当前不存在的故障或未经验证的修复结果。
> **验证状态**：五条剧本的诊断路径（文件存在性、方法签名、日志字面量、测试入口）已逐项对照当前源码核实；演练中不可执行的步骤（需真机/用户日志）标注 PLAYBOOK-ONLY。

## 剧本 1：AccessibilityService 无法正常工作

**典型用户输入**："开启无障碍后还是无法识别控件" / "更新后无法正常跳过广告" / "无障碍开关老是自动关闭"

### 1.1 现象转译（一句话 → 可调查技术现象）

| 用户说法 | 技术现象候选 | 首查证据 |
|---|---|---|
| "开了无障碍还是不跳" | ① 服务根本没连上 ② 连上但引擎闸门拦截 ③ 连上但无规则/规则被停用 | `service_connected` 是否在场 → `扫描未执行（$reason）` → `已停用组[` |
| "开关自己关了" | ① 系统回收/ROM 省电 ② 用户/系统关闭未复活 ③ H5 显示陈旧（实际在跑） | `service_disconnected` 原因括号 → `BridgeBoolCache` |
| "开启时提示失败" | 写安全设置被拒 / 绑定超时 | `a11y_enable_failed` / `a11y_settings_write_failed` |

### 1.2 信息采集（最少必要）

卫士版本页截图（版本+无障碍开关显示态）、系统设置中无障碍页实际状态、用户导出日志（卫士"日志"页导出，含文件日志全量）、品牌+Android 版本。**已提供日志则直接进 1.3，不再追问**（工作模式 B）。

### 1.3 日志检查清单（按序 grep 用户日志）

1. `service_connected` → 建立连接时间线；**没有此行 = 服务从未连上**（转 1.4-A）。
2. `service_disconnected` → 看原因括号："系统回收/手动关闭" vs "切换自动化模式"。
3. `a11y_start_timeout` / `a11y_enable_failed` / `a11y_settings_write_failed` → 启动失败三信号。
4. 服务在场则 grep（转剧本 4 共用面）：`扫描未执行` / `已停用组[` / `app_no_rules`。
5. Toast 文案核对（用户截图口径）：`无障碍启动超时，请尝试关闭重启` / `开启无障碍失败` / `添加无障碍保活失败`（strings.xml a11y_* 键）。

### 1.4 源码定位

- **A. 服务连接链**：`service/A11yService.kt`（onServiceConnected :232-261，模式不符 → shutdownForReplacement；init 3s 超时 :151-160）→ `service/AutomatorServiceSwitching.kt`（enableA11yService :73-108 / startA11yService :110-122，`awaitA11yBinding` 2s）→ `A11ySettingsWriteFailure`（:57-61）。
- **B. 声明面**：`gkd-android/src/main/res/xml/a11y_info_standard.xml`（canRequestFilterKeyEvents）+ `AndroidManifest.xml` L157-198 三个 service 声明——**grep 确认声明未被重构删除**（#1227 同型事故先例：v8 重写丢失 REQUEST_INSTALL_PACKAGES，无报错存活以月计）。
- **C. 显示链**：`WebUiBridge.a11yEnabledInSettings`（BridgeBoolCache TTL 2s，WebUiBridge.kt:119-124/:375）。

### 1.5 上游对照（GKD 基准 301e7e0a，SKILL.md §三.7）

- **对照对象**：`service/A11yService.kt`——上游 268 行 / 本地 294 行，差异分类 **B**（diff 26 行：连接编排细化、EngineEventLogWriter/flush 钩子）；映射见 module-mapping.md M18。
- **必辨真伪**：本地独有 `override fun onKeyEvent`（本地 :112，**上游无此方法**）是 **E 类有意设计**（v2.1.7 定案：按键消费制超越上游广播方案）——不是偏离 Bug，禁止"对齐上游"删除。
- **结构事实**：service/ 24 文件两侧全保留无裁剪，Manifest 注册一致（Skip-Ad 仅多 PrivilegeServiceActivity 产品组件）——不要按旧说法找"被裁剪的磁贴"。
- 上游快照路径：`gkd-snapshot/gkd-app/src/androidMain/kotlin/li/gkd/app/service/A11yService.kt`（本 references/ 目录内）。

### 1.6 官方 Android Skills 参与

- **无 AccessibilityService 专门官方 Skill**（官方 44 个 skills 无此领域）——缺口由本剧本 + 模块1 索引 + AOSP 文档补位：`android docs search "accessibility service lifecycle"`（android-cli 文档检索通道）。
- 服务/组件声明审计：`android-permissions-security`（manifest 中 accessibility service 的 exported/BIND_ACCESSIBILITY_SERVICE 声明面）——辅助性，不改变主诊断路线。
- 不为调用而调用：纯 OEM 省电问题不适用任何官方 Skill，如实标注"官方 Skill 未参与"。

### 1.7 根因判断（证据链 + 历史事故库）

| 证据组合 | 根因判定 | 置信度 |
|---|---|---|
| 无 `service_connected` + `a11y_start_timeout` | 系统/ROM 拒绑或组件注册异常 | 高 |
| `a11y_settings_write_failed` | 无 WRITE_SECURE_SETTINGS / ROM 限制写设置 | 高 |
| `service_disconnected（系统回收）` 频繁且无复活 | OEM 省电策略杀服务（历史常态型，KeepAlive/伴生服务是否在场见 `Companion connected`） | 高 |
| 服务在场 + `已停用组[` 命中 | **不是服务问题**——转剧本 4（订阅面） | 高 |
| 历史事故库：无障碍标志被瘦身删除（CLAUDE.md §5.6） | 若 grep 声明缺失 → 同型事故复发 | — |

### 1.8 修复设计（若根因为代码缺陷）

- 最小修改：恢复被删声明/标志（对齐上游 + VendorSplashRulesTest 型静态断言补防线）；勿另造保活机制（KeepAlive/`AutomatorServiceSwitching` 三修复函数已在场）。
- **禁止**：把 `onKeyEvent` 消费制改成广播方案（广播投递无契约，永不当主路）；给服务连接加 runBlocking 等待（§5.8 桥线程红线）。
- 兼容七问 + 回滚：见 SKILL.md §12.1；修复后过 `matchingRegression` + a11y_info XML 静态断言。

### 1.9 验证与成功判据

- 测试面：`DesktopServiceSimulationTest`、`MatchDiagnosticLifetimeTest`、`AccessibilitySettingRecordTest`（JVM 可跑）；真机：开关无障碍 → `service_connected` 在触发记录页在场 → 实际跳过一条开屏广告并出现 `splash_dismissed`。
- BLOCKED 说明：真机验证在无真机环境标 BLOCKED，附解锁条件（真机/模拟器 + `android emulator` 系命令）。

## 剧本 2：更新下载或安装失败

**典型用户输入**："更新下载一直卡住" / "下载到 99% 失败" / "点立即安装没反应" / "装的时候说包不兼容"

### 2.1 现象转译

| 用户说法 | 技术现象候选 |
|---|---|
| "一直卡在正在连接/下载中" | 看门狗 30s 咬下 / 停滞闸 / 死道 / 会话重试耗尽 |
| "下载到一半失败重试无限循环" | 会话中毒 / 段转投失败 / 慢速道切换 |
| "点安装没反应" | needPerm 未授权 / 文件不存在 / tryStartActivitySafe 吞异常 |
| "安装报包不兼容(-7)" | 签名不一致（错签发布） |
| "校验失败" | 镜像字节不可信 / 清单 digest 缺失链 |

### 2.2 日志检查清单

1. `watchdog` / `connecting stalled` → 30s 无连接进度被看门狗取消（WebUiBridge.kt:2424）。
2. `download_route_order` / `download_route_demoted` / `download_route_dropped` → 线路质量与投毒检测。
3. `download_session_retry` / `download_parallel_fallback` → 多源重试与兜底轨迹。
4. `SHA-256 校验失败` / `文件大小不符` / `字节不可信` → 完整性闸。
5. `needPerm` → 安装授权缺失（WebUiBridge.installUpdate :2030）。
6. `update_signature_mismatch` / `-7` / `INSTALL_FAILED_UPDATE_INCOMPATIBLE` → 签名面（历史事故：v8.1.8、v2.1.31 debug 错签全量召回）。
7. `Update channel failed` / `Update check failed (${kind})` → 若连检查都失败先转模块5。

### 2.3 源码定位

- 下载状态机：`WebUiBridge.UpdateDownload`（:2239-2491：看门狗 :2266/:2444-2457、cancel 三态、两轮重试 :2320-2402）。
- 下载器：`network/UpdateDownloader.kt`（`verify()` :1316-1349——**CONFIRMED：`expectedSha256` 空/blank 静默跳过、`expectedSize<=0` 跳过大小闸**；`preserveFrontier` 断点保留；`probeRace` :907-1006）。
- 安装：`WebUiBridge.installUpdate`（:2020-2040）/ `openInstallPerm`（:2042-2066）/ Compose `UpdateStatus.install`（:225-288，verifyApkSignature :236）/ `PackageInstall.android.kt:249-292`。
- 清单链：`update/latest.json` 的 `apkMirrors`/`apkSha256`/`apkSize` 是否完整（v2.1.24 召回 = 预置清单缺 apkMirrors）。

### 2.4 上游对照（GKD 基准 301e7e0a，SKILL.md §三.7）

- **对照不适用域**：`UpdateDownloader.kt`/`MirrorRoutePlanner.kt`/`FeedbackUploader.kt`/`FeedbackReplies.kt` 为差异分类 **C**（Skip-Ad 自建体系，上游走系统组件/无对应）——诊断走自有体系，不以上游为参照。
- **可对照域**：`UpdateClient.kt`（B 类：三相探测/@tag 不可变键/RESTART_LADDER 均为本地叠加）；`NewVersion.kt`/`NetworkClients.kt`（B 类通道定制）——清单类问题可 diff 上游版本分离"继承面"与"定制面"。
- 映射见 module-mapping.md M6/§3.7；上游快照 `gkd-snapshot/gkd-app/src/commonMain/kotlin/li/gkd/app/network/`。

### 2.5 官方 Android Skills 参与

- `android-permissions-security`：审计 `REQUEST_INSTALL_PACKAGES` + `canRequestPackageInstalls()` 预检 + FileProvider 导出面（安装授权类根因的官方审计框架）。
- `android-intent-security`：审计 ACTION_VIEW 安装 Intent 的组件配置（manifest intent-filter 面）。
- `android-cli`：`android docs search` 查各 OEM 安装器差异、构建产物检查（`android info`/build artifact inspection）。
- 下载器本体（自建多源竞速/断点续传）：**官方无对应 Skill**——靠模块6 索引；不得用官方模板替换自建下载器（项目规则优先）。

### 2.6 根因判断

| 证据组合 | 根因 | 置信度 |
|---|---|---|
| `watchdog` 反复 + `download_route_demoted` 集中某 host | 该镜像/网络死道（对照当前清单镜像是否已除名） | 高 |
| `SHA-256 校验失败` + 清单 digest 在场 | 镜像字节损坏/投毒 → 已被闸拦截（闸工作正常，走除名流程） | 高 |
| 校验**从未出现** + 下载成功 + 清单 digest 为空 | **CONFIRMED 空哈希旁路触发**（属已批准整改对象，不是新发现） | 高 |
| `needPerm` 反复出现 | 用户未授权 or ROM 授权页无本应用开关（manifest 声明缺失时必现，#1227 型） | 高 |
| `-7`/签名不一致 | 发布链错签 → **立即停止一切发布动作，按 CLAUDE.md §5.1 召回纪律处置** | 高 |

### 2.7 修复设计

- 用户侧引导修复（授权/网络）→ 不改代码，走 needPerm 引导文案。
- 镜像问题 → 运维面：死道复活须 12h 内三次 206 探活实证 + 随新版 tag 调序（禁止改已发布清单字节）。
- 代码缺陷（如新增镜像未过记分卡回写）→ 最小 diff + `UpdateDownloaderTest` 系用例 + 分批串行跑。
- 签名事故 → 独立应急处置（reference：CLAUDE.md §5.1 + 本地应急处置方案），不与普通修复混批。

### 2.8 验证

network 域回归（`--tests "li.gkd.app.network.*"` 107 @Test 分批）+ `python3 scripts/test_update_manifest.py` + 发布类修复必须过 release-build.sh 四闸与六通道抽检；真机：下载→安装→覆盖升级全链（无真机标 BLOCKED）。

## 剧本 3：Android 某个版本出现兼容性问题

**典型用户输入**："升级到 Android 15 后不能用了" / "小米/华为手机不行，别的手机可以" / "Android 8 的旧平板装不上"

### 3.1 现象转译

"某系统版本不行"先拆三面：**行为差异**（新 API 限制/废弃行为）、**OEM 差异**（省电策略/安装器/无障碍白名单）、**存量旧系统**（minSdk 边界）。信息采集必须含：品牌+型号+Android 版本+ROM 版本+卫士版本+具体故障表现（哪种"不行"）。

### 3.2 检查清单（版本行为差异核对法）

1. 把用户 Android 版本映射到本项目已知敏感 API 面（SKILL.md §九.6）：
   - API 26（minSdk 底线）：`REQUEST_INSTALL_PACKAGES` manifest 声明 + `canRequestPackageInstalls()` 预检 + `verifyApkSignature` 走 deprecated `signatures` 分支（PackageInstall.android.kt:249-292）。
   - API 26+：`onRenderProcessGone`（MainActivity.kt:274-301）。
   - Android 14+：音量广播限投 → 拍屏兜底收窄（A11ySnapshotTriggers.kt:327-360）。
   - compileSdk 37 平台行为以真机为准。
2. OEM 面（SKILL.md §九.7）：省电策略杀后台（`service_disconnected` 频次）、厂商预装应用规则盲区（VendorSplashRules 批次）、hidden API 广播投递无契约。
3. grep 用户日志定位到具体失败模式（无障碍/安装/下载/引擎之一），再进对应模块剧本。

### 3.3 源码定位与官方 Skills

- 版本分支点全量清单：`grep -rn "Build.VERSION.SDK_INT" skip-ad-v8/gkd-app/src/`（各分支即版本敏感面）。
- **官方 Skills**：`android-cli`（`android docs search "<API> behavior changes <version>"`——官方版本行为变更文档检索是本剧本主参与方）；`android-permissions-security`（新版本权限收紧审计）；性能面（省电策略误杀后的扫描补偿风暴）可引 `android-profiler`（需真机）。
- 官方文档是主要外部知识源（developer.android.com 行为变更页），官方 Skill 只是加速器。

### 3.4 上游对照（GKD 基准 301e7e0a，SKILL.md §三.7）

- **对照对象**：`res/xml/a11y_info_*.xml`（B 类品牌化改造，能力位与上游一致性在 v2.1.45 已复核——a11y 能力位/服务配置与 GKD v1.13.2 一致）；`A11yQueryContext.kt` 节点读取（B 类）；上游对 ROM/API 差异的处理方式（快照 `docs/` + 上游 AGENTS.md 工程约束）。
- **已知三处真 ROM 差异**（历史修复保持，非 Bug）：短手势 ≥150ms 下限（#2921）/ 特权 tap 三态回退（#2870）/ 静默重入复位 10s——上游无这三面，属分类 B/C 叠加（behavior-differences.md D5/D8/D9）。
- OEM 类问题（省电杀服务/安装器差异）上游同样存在——查上游 GitHub issues 可佐证"非本项目回归"。

### 3.5 根因判断与修复

- 历史模式库：#1227（HONOR Android 10 安装权限，v8 重写丢 manifest 声明——"某手机能装某手机不能装"的已归档根因）；Android 14 广播限投（拍屏兜底收窄修复）；OEM 省电杀服务（KeepAlive 体系，非 bug）。
- 版本行为差异修复必须：新 API 分支 + 旧版本回退路径同批改（如 `verifyApkSignature` 的 API 28+/26-27 双分支模式）；真机矩阵验证（无真机矩阵时——**这类修复不允许仅凭代码审查上线**，标 BLOCKED）。
- 升级兼容七问必答（改动可能只影响新系统版本用户？旧系统回退路径完整？）。

### 3.6 验证

版本分支类改动：JVM 单测覆盖双分支（参考 `UpdateStatus` 签名预检测试模式）+ 真机矩阵（BLOCKED 时给解锁条件）；发布走标准门禁。

## 剧本 4：规则匹配异常

**典型用户输入**："某个视频应用突然失效" / "跳过了但广告还在" / "我升级后好多 App 都不跳了"

### 4.1 现象转译

| 用户说法 | 技术现象候选 |
|---|---|
| "某应用突然失效" | ① 订阅远端更新后该应用组被停用 ② 应用版本更新控件结构变了（规则过期）③ 该组编译失败被剔除 |
| "点了但广告还在" | action_no_effect（点击未生效，规则/锚定问题） |
| "升级卫士后全不跳" | 订阅未加载/载体订阅 enable=false/规则摘要为 0（升级态事故） |
| "误点别的按钮" | 误触（"关闭"裸匹配类，红线面） |

### 4.2 日志检查清单（SKILL.md §5.9 铁律：先查订阅内容再怀疑引擎）

1. `已停用组[` → **最常见根因**（作者默认只启用"开屏广告"分类，多台设备实证 59/36/30/20/10 组不等停用）。
2. `不兼容组[` → 组编译失败被静默剔除（选择器语法错；`SelectorSyntaxException` 消息格式 `Expected X, got Y at index N`）。
3. `match_miss`（`❓ 规则未命中（$appId）`）→ 引擎在扫不命中 → 控件结构变了，需快照取证补规则。
4. `app_no_rules` → 该应用无规则 → 覆盖盲区。
5. `action_no_effect`（`🔁 点击后广告疑似仍在`）→ 点击成功但目标仍在（区分 `action_no_effect_fn` 功能类正常态）。
6. 升级态三查：`subscription_state`（"规则源为空"）→ `rule_state_self_heal`（自愈是否介入）→ `GlobalRuleAudit`（全局组缺席 #2709 型）。
7. `vendor_rules_merged`（批次合入结果：merged/skipped/rejected）。

### 4.3 源码定位

- 订阅加载链全图：模块4 §4.2（种子面/加载链/远端刷新/VendorSplashRules 批次/自定义规则保险丝）。
- 引擎消费闸：`rule/RuleGroupSources.kt:29` `usedSubscriptions`（`item.enable && hasRule`）——**"合入成功 ≠ 生效"的五步链**。
- 规则内容面：`assets/subscriptions/667.json5`（1.4MB 单行，曾发生 954KB 截断事故，`BundledSubscriptionAssetsTest` 钉死）。

### 4.4 上游对照（GKD 基准 301e7e0a，SKILL.md §三.7）——本剧本对照价值最高

- **选择器语义**：`gkd-selector/` 38 文件与上游**逐字节一致**——选择器语义仲裁时本地源码即上游真身，无需外部对照；官方语义说明书在快照 `docs/rule-expressions.md`（离线可读）。
- **订阅解析**：`SubscriptionInputParser.kt`/`SubscriptionEditor.kt` 与上游**逐字节一致**（md5 相同）——解析/合并不可能是本地回归；`不兼容组[` 选择器编译失败类问题在两侧同源。
- **引擎差异面**：matching 域 10 文件 B 类差异按 behavior-differences.md D1–D10 判定（稳态地板/合并窗/补偿扫描/自应用闸均为有意叠加）；"跳过太慢"类根因几乎在订阅内容而非引擎（引擎链路 p50 ~50ms）。
- 映射见 module-mapping.md M1/M13/M14 + §3.2/§3.3/§3.5。

### 4.5 官方 Android Skills 参与

- **无 GKD 选择器/订阅规则专门 Skill**（官方不覆盖）——靠模块4 索引 + `gkd-selector` 源码语义（CLAUDE.md §四十三.1：`A < B` 直接子节点、`A > B` 父节点、`<<n` 偏移）。
- `testing-setup`：为规则类修复设计回归面（VendorSplashRulesTest 契约断言模式、"试一试" CustomRuleTester 闭环）。
- 误触类问题：`VendorSplashRulesTest.kt:604-627` 静态断言是红线检查面（"关闭"必须广告锚定 + 胶囊排除 + 尺寸闸）。

### 4.6 根因判断

| 证据组合 | 根因 | 置信度 |
|---|---|---|
| `已停用组[X]` 且 X 是该应用唯一组 | 用户/作者停用 → 引导开启，非代码修复 | 高 |
| `不兼容组[` + 该组选择器编译失败 | 规则内容缺陷 → 修规则（VendorSplashRules 批次或上游订阅 PR） | 高 |
| `match_miss` 持续 + 快照显示控件结构变化 | 应用更新导致选择器过期 → 无快照不猜结构，先取快照 | 高 |
| 全应用零规则 + `规则源为空` | 升级态加载失败（历史 v2.1.35/36 召回型）→ 查 RuleStateSelfHeal 日志 | 高 |
| NEED_MORE_EVIDENCE：无快照无日志 | 引导用户上传日志 + 触发记录 | — |

### 4.7 修复设计与验证

- 规则内容修复：走 VendorSplashRules 批次（抬 RULES_VERSION + 每条带反馈编号 + 键保号替换）或上游订阅；**不改引擎时序来"适配"规则**。
- 修复后：subscription 批回归（24 测试类）+ `CustomRuleTester` 试一试闭环 + 真实日志验证五步链（合入→enable 默认→开关入口→引擎过滤→日志验证）。
- 历史教训引用：v2.1.1 官方补充规则从未生效（五步链由来）；微信小程序组覆盖用户同名组（键保号替换）；667 截断。

## 剧本 5：应用出现 ANR 或崩溃

**典型用户输入**："应用卡死无响应，系统提示关闭" / "一打开就闪退" / "页面变成 '?' 不能点"

### 5.1 现象转译

| 用户说法 | 技术现象候选 |
|---|---|
| "卡死无响应（ANR）" | 主线程阻塞：JavaBridge 桥方法阻塞 / Input 事件超时 / 广播超时 |
| "闪退" | Fatal Exception（JVM/Kotlin）或 native crash；release 混淆需反混淆 |
| "页面变 ? 不能点" | WebView 渲染器死亡（onRenderProcessGone 重建路径） |
| "设置页点了没反应" | UI 线程被冷数据读取拖死（BridgeBoolCache 缺位形态） |

### 5.2 日志/堆栈分析（SKILL.md §三.3 规范执行）

1. ANR trace：提取主线程状态 + held mutexes + waiting on——对照本剧本高危面（5.3）。
2. 崩溃堆栈：`FATAL EXCEPTION` 最早帧 → 项目代码帧（`li.gkd.*`）→ 若已混淆，`r8-analyzer` + 构建产物 mapping.txt（丢失则标注 BLOCKED）。
3. "?" 冻结：grep logcat TAG `AdShield` 的 `WebView renderer gone (crashed=…)`（MainActivity.kt:282-287——在场即自动重建；无此日志 = 钩子被移除，历史事故形态）。
4. 崩溃重启历史：TAG `SkipGuard`（App.kt:271-291 crash report / restart history）。

### 5.3 本项目 ANR/卡死高危面（源码级）

| 高危面 | 位置 | 纪律 |
|---|---|---|
| `@JavascriptInterface` 桥方法做 binder/DB IO/锁等待 | WebUiBridge.kt:111-118 头注释；runBridge 3s 上界 :194-205 | §5.8 零阻塞红线——**新增同步桥方法先自查** |
| 裸 `runBlocking`（无界阻塞） | androidMain 中唯一合法形态是 `runBridge` 限时包裹（WebUiBridge.kt:200 `runBlocking { withTimeout(timeoutMs) { block() } }`；实测分布：WebUiBridge.kt×5 / WebUiState.kt×3 / WebViewPage.android.kt×1，均应经 runBridge 或已治理） | 禁止新增任何无界 runBlocking；DB 冷读走三段式 |
| `kvGet("state")` 冷读竞态（历史主病灶） | WebUiBridge.kt:222-232 注释：旧路径 runBlocking+DB 查询跑在 JavaBridge → 冻死螺旋；**v8.2.8 三段式根治**（memo 命中直返 / 缺失返 MINIMAL_STATE 占位 + 后台补读推送） | 修复同类问题照抄三段式，勿回退 |
| 手势回调等待 | A11yGestures.kt:52-57（10s 兜底，协程侧非主线程） | 改动勿把等待挪回主线程 |
| 服务重绑期阻塞 | A11yService 生命周期 + ServiceControl 互斥 | §5.8 |

### 5.4 上游对照（GKD 基准 301e7e0a，SKILL.md §三.7）

- **对照不适用域**：`WebUiBridge.kt`（2541 行 JS 桥）为分类 **C**——上游无 H5 桥（纯 Compose UI），桥阻塞类 ANR 是 Skip-Ad 产品层独有风险面，走自有红线（§5.8）。
- **可对照域**：`A11yGestures.kt` 手势回调 10s 兜底为 B 类叠加（上游无此超时语义）；`MatchNodeReader` 并发 flaky 基线位于**双方共同实现**（分类 A）——该 flaky 可能同样存在于上游环境，归因时是新证据点（可佐证"非本地回归"）。
- 映射见 module-mapping.md §3.2/§3.3 与 M22。

### 5.5 官方 Android Skills 参与（本剧本核心参与方）

- **`anr-audit-and-fix`**（主）：读其 SKILL.md + `references/`（`trace_analysis_guide.md` 分析 ANR trace、`risk_analysis_guide.md` 扫描代码库 ANR 风险）——对 5.3 高危面跑风险扫描模式，对用户 ANR trace 跑 trace 分析模式。
- **`r8-analyzer`**（release 崩溃）：`references/CONFIGURATION.md`、`INSPECT-RULES.md`——混淆堆栈还原 + keep 规则审计（本项目 release 有混淆时才适用；keep 规则演进注意与 GKD 引擎反射面的兼容）。
- **`android-profiler`**（性能退化类）：Perfetto/heap 工作流（真机；沙箱标 PLAYBOOK-ONLY/BLOCKED）。
- **`android-cli`**：`adb`/`android device` 侧日志拉取与复现（有真机时）。

### 5.6 根因判断

| 证据组合 | 根因 | 置信度 |
|---|---|---|
| ANR trace 主线程 blocked 在 `JavaBridge` 桥方法 | 某同步桥方法做了 IO/锁等待（历史实证：v8.2.0~8.2.7 四轮未根治的 `kvGet("state")` 冻死螺旋——用户实锤「点暂停防护后整个界面动也不能动」，v8.2.8 三段式根治；新报先 diff 最近提交找新桥方法） | 高 |
| 主线程 waiting on binder + 无障碍事件风暴 | 事件消费链在主线程同步化（回归形态） | 中 |
| 崩溃堆栈 `SelectorSyntaxException`/`IllegalStateException` | 规则/订阅数据异常形态 | 按堆栈 |
| "?" 冻结 + 无 `renderer gone` 日志 | onRenderProcessGone 钩子缺失/失效 | 高 |

### 5.7 修复设计与验证

- 桥阻塞类：把 IO 移到 `Dispatchers.IO` + 冷数据走"占位 + `__stateCb` 推送"（现成模式，勿发明新机制）；`runBridge` 3s 上界保持。
- 渲染器死亡类：恢复/加固 `onRenderProcessGone`（重建语义：后台死亡延至回前台——v2.1.8 行为，勿改回立即重建）。
- 修复后：相关域 jvmTest（webui 面 check-appjs.sh + e2e-www 桩桥）+ **真机必测**（卡死类尤其；无真机标 BLOCKED 附解锁条件）；ANR 修复必须复跑 anr-audit-and-fix 风险扫描确认无残留高危面。

---

## 附：剧本库验证记录（2026-12-17 演练）

| 验证项 | 结果 |
|---|---|
| 五个剧本引用的源码路径/方法名/行号 | 全部经六路源码调查 + 人工抽查（A11yService.onKeyEvent、verify() 空哈希、RESTART_LADDER、RULES_VERSION=11、SelectToSpeakService 继承、e2e-www 桩桥）核实存在 |
| 日志关键词字面量 | 全部为源码真实字符串（grep 表见 module-diagnostics.md） |
| 历史事故引用 | 全部来自 CLAUDE.md/docs/代码注释的已归档事故（#1227、v8.1.8/v2.1.31 错签、v2.1.24 召回、v2.1.1 载体订阅、#2250 系、v7.6.1） |
| 官方 Skill 路由 | 按各 Skill 官方 description 核对适用性；官方无 AccessibilityService/更新链/订阅规则/GKD 选择器/Issue 工单专门 Skill 的缺口已声明 |
| 未验证项（如实标注） | 真机操作类步骤（真机矩阵、Perfetto 实录、adb 复现）在当前沙箱 BLOCKED；R8 反混淆依赖 mapping.txt 在场；五剧本为流程演练（PLAYBOOK-ONLY），非当前真实故障的闭环 |
