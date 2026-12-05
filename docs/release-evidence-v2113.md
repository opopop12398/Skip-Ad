# v2.1.13 发布证据（检查更新一步直达 + 规则页重构 + 使用报告磁贴化）

> 用户指令（IM 三截图）：「能不能实现无论什么版本，检查更新直接可以下载最新版本」「规格模块的功能显示就很乱……能让用户使用效果更好，方便用户使用」「我的模块里的卫士使用报告重新构造显示，目标实现不用展开切过来直接看数据，可以用矩形做成一块一块的显示，具体怎么实现你去搜索学习借鉴，完成后再进行针对性测试再发布」。
> 定案档案：CLAUDE.md §三十七。

## 一、问题定位（以用户截图为准 · 不臆测）

### ① 检查更新「逐级爬升」病灶（代码链路实锤）

三张截图均为 v2.1.12 规则页；「无论什么版本检查更新直接下载最新版」指向 UpdateClient 两处「发现即返回」快路径：

| 快路径 | 位置 | 多步跳版后果 |
|---|---|---|
| 相间短路 | `resolveLatest`：`best.versionCode > currentVersionCode → return` | @tag 相探到 v2.1.9 即返回，@main 相的 v2.1.12 清单永不被咨询 |
| 相内提前 break | `probePhase`：任一通道 `> current → cancel 兄弟并 break` | @main 相内陈旧 CDN 先返回 v2.1.9 清单（90400>90300）即锁定，新鲜源的 v2.1.12 到场后无人采纳 |

组合后果：v2.1.8 存量用户 → v2.1.9 → v2.1.10 → v2.1.11 → v2.1.12 四连更（#2122「更新五六次才好」残留根因）。RESTART_LADDER 此前只到 v2.1.8/v2.2.0 档，旧阶梯硬编码于已发布客户端无法远程修改——存量用户的逐级爬升只能靠新客户端的合流语义终结（旧客户端探到中间版本升级一次后，新客户端一步直达）。

### ② 规则页「显示乱」病灶（截图逐区域转录）

| # | 截图病灶 | 修复 |
|---|---|---|
| 1 | 多订阅分类串行堆叠：上一订阅尾部灰暗条目直接接下一订阅标题（图1 顶部截断区） | 每订阅独立分组容器（.subs-grp 浅绿分组头 + 组内条目内聚） |
| 2 | 数字与状态挤一行截断（「72 组规则 · 48 款应用 · 作者默认…」） | 两行制：主行=分类名+状态徽标+开关，副行=纯数字 |
| 3 | 搜索框夹在分类卡中间、大段说明压底部（图2） | 「按应用精确开关」独立成卡；说明收进「使用说明」折叠 |
| 4 | 「恢复默认」按钮与开关并排拥挤 | 保留（仅覆写态出现）+ 状态徽标分流主视觉 |

### ③ 使用报告「展开才能看」病灶（用户指令直述）

v7.2.0 形态 = 饼图常驻 + 五段折叠明细（默认收起）——用户要「不用展开切过来直接看数据，矩形一块一块显示」→ 磁贴网格常驻重构。

## 二、修复实现

### ① Kotlin UpdateClient.kt（相间合流 + 相内全等）

- `resolveLatest`：三相全跑（@tag→@main→API），phaseBest 合流取 versionCode 最大者，去除 `> current 即 return` 短路。
- `probePhase`：等全部通道完成取最大（慢源/超时源降级失败记录不阻塞裁决）；`currentVersionCode` 形参移除（不再有相内取消源）。
- `RESTART_LADDER` 补 `v2.1.12` 档（跳过 v2.1.9-v2.1.11 中间档——落点只保留最新稳定版）。
- H5 `tagCandidatesOf` 同步补 v2.1.12 档（浏览器链与 Kotlin 同语义）。

### ② H5 规则页（index.html + app.js + style.css）

- 订阅分组容器 `.subs-grp/.subs-grp-hd/.subs-grp-bd`（浅绿背景条分组头：订阅名+版本 chip）。
- 状态徽标 `scBadge()`：作者默认关（灰绿）/ 作者默认开（绿）/ 已手动开（深绿）/ 已手动关（橙）。
- 「按应用精确开关」独立卡 `#subs-app-card`；应用搜索结果同样分组容器 + 两行制。
- 「使用说明」折叠 `#subs-guide`（默认收起）。

### ③ H5 使用报告（renderReport 重写）

- 磁贴：`reportTile(num, lbl)` 大数字（19px 粗体 tabular-nums）+ 小标签（10.5px）；两列 grid `.rp-tiles`。
- 分组：`reportSec(title)` 分组标题（拦截战绩 6 磁贴 / 订阅命中 2 磁贴+小字 / 应用战绩 Top5 排行条 / 能耗与设备 2 磁贴+一行）。
- 五段折叠明细退役（reportFold 从报告移除）；饼图保留（分布与各项互补）。数据源与桥调用零变化（零 Kotlin 改动）。

## 三、针对性测试（先测后推）

| 批次 | 结果 |
|---|---|
| UpdateClientResolutionTest（更新链专项） | **12/12 绿**：新增 4 项新语义（`phaseMergeProbesEveryPhaseAndPicksHighest` 三相全探测取最大 / `slowSiblingWithHigherVersionMustBeAwaited` 慢源携带更高版本必须等到并采纳 / `multiStepJumpResolvesToLatestVersion` v2.1.8→v2.1.12 一步直达〔核心场景〕/ `staleFastSourceDoesNotLockIntermediateVersion` 陈旧快源不锁死）+ 8 项既有回归（含毒清单免疫〔同分不覆盖新口径〕、已是最新全通道探测、通道级超时不炸相） |
| jvmTest 订阅+网络批 | **123/123 绿**（SubsCategoryControlsTest 7 项全过——桥接口零改动，H5 布局重构零 Kotlin 面） |
| check-appjs.sh | 四重语义闸 ✓（语法/执行/14 符号在场/JS 对话框禁令零调用） |
| agent-browser 视觉验证（test-mock.html mock 双订阅数据） | DOM 断言：2 分组头（奥怪 v89/id667 v654）/8 分类条目/徽标 8 枚全对（作者默认关×4、作者默认开×2、已手动开×1、已手动关×1）/恢复默认按钮 2（对应 2 覆写态）；使用报告：3 组磁贴 10 块/4 分组标题/Top5 排行 5 行/报告内折叠残留 0；控制台零错误零警告（新会话复核） |

## 四、构建与验签

- 构建：tag `v2.1.13-build` 打在构建提交 → `GKD_STORE_FILE=../../android-app/keystore/adshield.keystore … :gkd-android:assembleGkdRelease -Dorg.gradle.workers.max=1`（低内存配方）
- 验签：v2 证书 SHA-256 == 官方证书 `05ada6e3…6f79` ✓ · versionName `2.1.13` 无后缀 ✓ · versionCode `90800` ✓ · package `com.zai.adshield` ✓
- （构建后回填：APK 字节数 / SHA-256）

## 五、发布链路（github.com git 协议封锁期 · API 化）

沿 v2.1.11/v2.1.12 先例：L2 提取 gen4 提交令牌作会话凭据（repo scope · /user 200 · push=true）→ Git Data API 推送提交+tag → Release（正文带 `versionCode: 90800` 行）+ APK 资产 → update/latest.json 清单接管 → cdn 孤儿分支（发布前先推，镜像清单前两位不 404）→ 答复核验。（发布后回填各步状态码）
