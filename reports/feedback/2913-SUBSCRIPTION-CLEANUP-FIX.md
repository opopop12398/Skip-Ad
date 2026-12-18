# #2913 订阅清理异常——修复报告

> 生成：2026-12-19 · 执行依据：skip-ad-project skill §三（诊断）/§3.7（上游对照）/§5.7（反馈闭环）/§八/§十/§十二
> 基线：远程 main `b61f550`（fb200 治理轮后）· 修复提交：**`3aa139e`**（已推送）

## 1. 根因是否真正查明——分层结论

**已查明（二进制考古 + 源码穷尽，高置信）**：

| 证据链 | 结论 |
|---|---|
| git 历史 4 提交穷尽（灾难恢复截断） | EmbeddedSubscriptions 历史仅 3 个种子 URL（86 双通道 / 233 单通道），全部已在 knownUpdateUrls |
| v8.0.7 / v8.1.4 / v8.1.8 三个历史 APK（GitHub Releases 下载）dex 静态字符串提取 | **全部已发布版本**种入的种子 URL 与当前清单完全一致——任何经我们 APK 植入的 86/233 行都会被自动移除命中 |
| aoguai 社区 README | 官方分发 3 通道（cdn.jsdelivr ✅在清单 / raw.githubusercontent ❌ / raw.gitmirror ❌） |
| 本应用订阅添加路径审计 | `addOrModifyRemote` **零生产调用方**——H5 无任何订阅添加入口，用户自行导入路径不存在 |
| kilo 仓（v8.0.x 兜底源） | 上游 GKD 结构，无种子定义 |
| v8.0.5/v8.0.6 | 无 GitHub Release 资产、无任何二进制档案——**唯二无法验证的版本** |

**未能定案（证据缺口，如实）**：设备 WKL-AN20 上 86/233 行的确切 URL。触发记录详情被报告截断（`"subsVe…`），上轮部署的诊断日志（带 URL）尚未随任何版本发布、设备未再上传。候选解释收敛为：v8.0.5/6 时代（无档案）植入的未知 URL 变体。**按任务红线：不猜测、不批量删除、不将任何非清单 URL 纳入自动清理。**

**本轮定案的确定性缺陷（并已修复）**：全桥 87 方法**无任何订阅行删除入口**——removedSeeds 漏网的孤儿行永久卡死（每日更新失败 + 规则照常评估耗电 + 用户零自救路径）；且 fb200 轮的引导文案「可在订阅管理中删除」及 #2913 答复指向**不存在的入口**（本缺陷链的一部分）。

## 2. 实际修改（提交 3aa139e，7 文件 +206/−1）

| 文件 | 修改 | 解决什么 |
|---|---|---|
| `EmbeddedSubscriptions.kt` | 新增纯函数 `isUserRemovableSubscription(subsId)` | 删除保护裁决单一事实源：现行种子 667 / 本地 #−2 / #−1 不可删；86/233 等远端孤儿可删 |
| `SubsCategoryControls.kt` | 新增 `removeSubscriptionJson`（存在性核验 → `SubscriptionPersistence.delete` → 快照同步 → `subscription_user_removed` 事件）；`buildSubscriptionEntry` 输出增 `removable` 字段 | 用户删除的完整执行链（与 removedSeeds 自动移除同一持久化链路） |
| `SubscriptionRepository.kt` | 新增 `removeFromSnapshot(subsId)`（状态所有者方法）；kept-日志文案纠偏（指向真实入口「功能 → 规则 → 订阅规则分类」） | snapshotFlow backing-field 对外只读——外部不可越权赋值；修正 fb200 轮错误指引 |
| `WebUiBridge.kt` | 新增 `subsRemoveAsync`（payload `{subsId}`，与邻接 subs* 桥逐字同构） | H5 → 原生删除通道 |
| `app.js` | 订阅规则分类卡片组头新增「删除订阅」按钮（removable 驱动渲染）+ uiConfirm 确认弹窗 + 防抖 + 删除后整卡刷新 | 用户真实可达的删除入口（禁 window.confirm，符合 H5 纪律） |
| `EmbeddedSubscriptionsTest.kt` / `SubsCategoryControlsTest.kt` | +2 用例 | 保护裁决全矩阵 / removable 字段三态回归钉 |

## 3. 修复性质定论

**诊断增强 + 真实自救路径，非自动清理**：86/233 行不会被自动删除（URL 未知，红线禁止猜测）——删除权交还用户（新入口 + 双重原生保护）。上一轮的诊断日志（`subscription_removed_seed_kept` 带 URL + `subscription_update_failed` 带 URL）保持不变，随下一版发布后该设备任何一次反馈即可拿到确切 URL，届时可评估是否补入 knownUpdateUrls 完成自动收敛。

**自定义订阅保护**：
- `shouldRemoveLegacySeed` 裁决零改动（既有单测原样通过）——非清单 URL 永不自动删除；
- 新删除入口三层防护：纯函数裁决（种子/本地不可删）→ 桥层参数校验 → H5 按原生 `removable` 字段渲染（不识别则不渲染，旧 H5 天然兼容）；
- 删除幂等（重复删除返回「订阅不存在」友好错误，`SubscriptionPersistence.delete` 对缺失行静默成功）。

## 4. 测试与构建（真实执行结果）

```
$ ./gradlew :gkd-app:jvmTest --tests "li.gkd.app.subscription.*"
BUILD SUCCESSFUL — 订阅域 21 测试类 159 用例，0 failures 0 errors
（157 存量全绿 + 2 新增全绿；结果时间戳 00:02，真实执行非缓存）

$ bash scripts/check-appjs.sh
✓ 页面资产符号校验（语法 + 关键符号 14 项 + JS 对话框禁令零调用）

$ bash scripts/secret-scan.sh
✓ 金库零容忍 / 金库引用面 / 密钥泄露扫描全部通过
```

**BLOCKED（如实）**：androidMain 编译验证（沙箱无 Android SDK——WebUiBridge 新方法与邻接 `subsCategorySetAsync` 逐字同构，commonMain 符号已经 jvmTest 编译执行验证）；真机验证（H5 删除按钮 + 确认弹窗为表单/弹窗类改动，按 §十纪律真机必测，待解锁）；E2E 桩桥（桩未提供 subsCategoriesJson，订阅面在桩模式渲染空态，删除按钮不可达——无需改桩，现有 E2E 断言面不受影响）。

## 5. GKD 上游对照（§3.7）

| 文件 | 映射分类 | 结论 |
|---|---|---|
| EmbeddedSubscriptions / SubsCategoryControls | **C 类**（Skip-Ad 新增——上游无内嵌订阅体系） | 产品层自有域，上游无参考 |
| SubscriptionRepository | **B 类**（module-mapping M21 产品层订阅仓库，diff 178 行自有修改） | 本轮仅 +1 方法与 1 行文案，零上游语义触碰 |
| WebUiBridge / app.js | **C 类**（H5 产品界面） | 同上 |

引擎 / matching / 规则匹配域零触碰——无需 matchingRegression。

## 6. GitHub 交付

| 项 | 值 |
|---|---|
| 基于远程 main | `b61f550` |
| 修复提交 | `3aa139e`（快进推送 `b61f550..3aa139e`，无 force push） |
| 远端 HEAD | `3aa139e86f8b0f5f9b2c482f99ebf19d926807b5`（== 本地，已核验） |
| extras 推送 | `ecb30ff...74b8272`（孤儿分支全量重建：fonts 20 件字节级一致 + replies 141 设备文件；首次推送遇网络瞬断，提交对象恢复后重试成功） |
| extras 可达性 | GitHub API + jsDelivr 双通道 200 核验通过（78de2d10.json 含 #2913 双答复） |
| APK 发布 | **不发布**——按任务要求不为完成任务强行抬版本；修复随仓主例行版本节奏（v2.1.47）发布 |
| Gitee | 未动（无凭据，不伪造；extras 的 Gitee 侧待 `~/.gitee-token` 恢复后 `bash scripts/push-extras-branch.sh --skip-fonts` 单命令补推） |

## 7. 反馈闭环（§5.7）

- **#2913 已答复**（[issuecomment-7846041037](https://github.com/xiaobaiba999/Skip-Ad/issues/2913#issuecomment-7846041037)）：如实纠错（上轮指引的「订阅管理」入口不存在）+ 修复说明（下一版提供删除入口，不承诺未发布功能已生效）+ 保留路径
- gen-replies-json 重跑（141 设备文件 · 227 含官方回复 Issue）+ 78de2d10.json 验证含双答复
- extras 推送 + 双通道可达性核验 ✓

## 8. 安全与兼容性

- 密钥扫描 ✓（secret-scan 三面通过；令牌仅存 `~/.config/skip-ad/gh-token` 0600 仓外；提交内容零凭据）
- 升级链：v7 Java 线零触碰；v8/v2.1.x 纯增量（无 schema/设置键/manifest 改动；JSON 增量字段旧端不识别则忽略；桥方法增量；删除操作幂等）
- Rust 实验分支：零触碰
- 误删风险审查：种子 667 与本地订阅受纯函数保护（测试钉死）；H5 删除需二次确认弹窗；删除范围仅限远端非种子行——与「自定义 URL 永不自动删除」纪律正交（自动清理裁决零改动）

## 9. 未解决问题与证据缺口

| 问题 | 缺口 | 下一步 |
|---|---|---|
| 设备 86/233 行确切 URL | 触发记录被截断；诊断日志未随版本发布（设备 v2.1.42 不含） | 下一版发布后该设备任意一次反馈即带出 URL（`subscription_removed_seed_kept` / `subscription_update_failed` 均含源地址）→ 评估补入 knownUpdateUrls 或确认为用户侧来源 |
| v8.0.5/6 种子 URL 档案 | 无任何二进制/源码档案（GitHub Releases 自 v8.0.7 起） | 不可恢复——接受为永久盲区；该盲区已被新删除入口兜底（无论 URL 是什么，用户都可删） |
| Gitee extras 同步 | 沙箱无 `~/.gitee-token` | 凭据恢复后单命令补推 |
