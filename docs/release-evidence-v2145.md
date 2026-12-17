# v2.1.45 发布证据档（跳转延迟根治·检出归因版）

> 发布时间：2026-12-17 · versionName 2.1.45 · versionCode 97700 · tag v2.1.45
> 本档为发布核验记录（CLAUDE.md §五十五 规约），全链路真实执行留痕。

## 一、背景（本轮触发）

用户指令：「根据45版本已修复的问题结合最新的反馈和日志再结合GKD源码再次测试确认
是否修复反馈中的问题，如果需要可以优化日志详情为后续迭代做准备，没有问题就直接
推送发布」。输入：v2.1.44 发布后 12h 的 12 条新反馈（#2958~#2969）+ v2.1.45
五项时序修复（8116e74，上轮已提交推送）+ GKD v1.13.2 源码对照。

## 二、反馈验证（12 条分诊全录 · reports/latency-v2145-fix/VERIFY.md）

- **#2961**（Xiaomi/小程序开屏「还是去不掉」）：日志实锤 AppBrandLaunchProxyUI
  229 轮 not_matched×205 + node_unavailable×5——扫描在跑、对陈旧树评估。时序根因
  （稳态地板 1600ms + TTL 1.5s/3s 遮蔽），v2.1.45 五项修复直接覆盖。
- **#2967/#2969**（HUAWEI/朋友圈中英文都不跳）：朋友圈页面零朋友圈组评估——
  组默认关（#2302 误触治理）。引导开官方组。
- **#2960**（HONOR/微信广告）：ImproveSnsTimelineUI 70 轮 not_matched
  （样本「①点击[广告」）——上游 667 选择器与当前微信版本不匹配。引导官方组+快照。
- **#2965**（HONOR/微信功能类全废）：1291 轮 not_matched×1072——组在场、扫描
  充分、选择器不匹配。规则内容层，需快照迭代。
- **#2964**（OnePlus/PixelOS「无法启动」）：服务连接 3 秒即被杀（00:51:22→
  00:51:25），此后引擎未运行。ROM 保活引导三步。
- **#2962** 等 6 条引擎日志：node_unavailable/query_child_unavailable 签名归档
  ——TTL 回滚修复对象。
- **结论**：7/12 时序修复覆盖；4 条配置/规则内容/ROM 保活引导；1 条快照迭代。
  无一反馈指向 v2.1.45 未修复的引擎缺陷面。

## 三、修复效果复验

- sim_before_after.py 复跑与修复报告一致：A 896→468ms（p95 1684→715）；
  B 永不检出 35%→0%；C 1070→670ms；D 1231→524ms。
- `:gkd-android:compileGkdDebugKotlin`（签名铁闸注入）BUILD SUCCESSFUL 0 错误。
- record/upload jvmTest 52/52 绿（7 类）。
- GKD v1.13.2 对照复核：上游匹配层零运行时日志——日志优化按我方诊断缺口设计。

## 四、构建（四闸全过 · release-build.sh）

| 闸 | 结果 |
|---|---|
| 闸1 干净树 | ✓ |
| 闸2 HEAD==tag v2.1.45（versionNameSuffix=null） | ✓ |
| 闸3 官方 keystore 四属性注入 | ✓ |
| 闸4a versionName=2.1.45 无后缀 | ✓ |
| 闸4b 证书 SHA-256 = 05ada6e3f7a4fc6bf77449611c24f51e1ef4caa0a91a5cdd02c4d877738e6f79 | ✓ |
| 闸4c versionCode 97700 > dist 历史 97600 | ✓ |

**产物**：`dist/adshield-v2.1.45.apk` · 4,314,873 字节 · SHA-256
`f7cbcfe284efcff0d51f931ed3cf79931ae51afe34b8ccbdb5ad5ef0434923ba`

## 五、日志详情优化（为后续迭代准备）

三缺口（通道归因/页态归因/事件→首扫）全部补齐——实现清单见
reports/latency-v2145-fix/VERIFY.md §三；触发行格式示例：
`⚡ 执行动作（app · 组 · 规则）：clickNode · 成功 · 检出:event/settled/52ms`。

## 六、发布序列（铁律遵从）

1. 功能提交 8116e74（v2.1.45 五项时序修复 + 版本 bump 97700）——上轮已推送
2. 日志优化提交 6be0edd（归因三缺口 + app.js/CHANGELOG v2.1.45 化 + 发布脚本）
3. tag v2.1.45 → 6be0edd（临时位）→ 四闸构建
4. dist 归档提交 eabb023（dist + 清单 + README）→ 本证据档提交 → tag 移终位
5. 推送 GitHub main + tag → push-cdn-branch.sh → push-gitee-mirror.sh --apk
6. GitHub Release（create-release-v2145.mjs）→ Gitee Release
   （create-gitee-release-v2145.py）
7. 通道复测（六通道 SHA 一致性）→ 12 条反馈答复（reply-issues-v2145.mjs --apply）

## 七、模拟器实测说明

本沙箱磁盘物理上限（上轮 android-cli 实测：emulator 引擎 + system image 解压
后可用 ~2.4G < 需求 ~2.5G+，且新版模拟器启动另需 ~7.2G）——模拟器 E2E 不可行，
如实报告。替代验证：四闸产物验证（§四）+ 编译/测试（§三）+ 仿真复跑（§三）+
与历史正式版同证书同包名。真机复验协议：发布后按 §二 分诊结论回访——#2961 类
设备升级后触发记录应显示「检出:*·稳态」归因行 + 事件→首扫回落 ≤500ms。

## 八、执行回执（全链路真实留痕）

- 推送：main 8116e74→301cb69 + tag v2.1.45（GitHub）；Gitee 镜像 main + cdn 同步。
- @cdn 孤儿分支：c75331e（树内仅当版 APK，pack ~4MB）。
- GitHub Release：#485811588 · https://github.com/xiaobaiba999/Skip-Ad/releases/tag/v2.1.45
  · 资产 digest=sha256:f7cbcfe2…（官方 API 值与本地一致）。
- Gitee Release：#1466062 · 附件 adshield-v2.1.45.apk 直链（create-gitee-release-v2145.py
  尾部响应解析三态兼容修订——上传本身成功，实测 tags 查询复核）。
- **七通道抽检**（发清单后立即，SHA-256 全数一致 4,314,873B）：Gitee Release
  直链 ✓ · Gitee raw @cdn ✓（无缓存窗）· gh-proxy ✓ · jsDelivr gcore/testingcf/cdn
  三线 ✓ · GitHub 官方 ✓。
- kilo 清单同步：46c9e9a（v8.0.x 客户端兜底通道）。
- Issue 答复：12/12 全部 201 OK（#2958~#2969——#2961 修复归因 / #2967/#2969/#2960
  朋友圈组引导 / #2965 快照请求 / #2964 PixelOS 保活三步 / 引擎日志归并）。
- 运维修复随发：git-askpass.sh 补执行位（gh-proxy 推送凭据链 Permission denied
  实测修复）；create-gitee-release-v2145.py attach_files 响应三态兼容。
