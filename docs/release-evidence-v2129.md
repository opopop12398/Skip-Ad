# v2.1.29 发布归档(release-evidence)——按应用管规则 + 触摸优化(特权服务)

**发布时间**:2026-12-10 03:02 UTC · tag v2.1.29 · versionCode 96000
**定位**:12h 反馈扫描三连修(#2431 按应用列表 / #2434 大麦触摸优化 / #2449 自定义规则排查)

## 前置:v2.1.28 发布树回流(仓库回归修复)

- 沙箱重置后重建克隆发现 GitHub main 停留 v2.1.27/94000 而清单已 v2.1.28/95000——
  check-version-record 实锤「清单领先于构建」仓库回归(上一会话发布树只进了 Gitee)。
- Gitee main(f8e27ea/24f359a/e4c0480)树 == v2.1.28 发布树:与已发布 APK 的 H5 资产
  逐字节比对相等(cmp app.js/style.css vs APK assets);回流合并 5135304(11 文件 +
  dist APK + 证据归档 + 清理对齐,GitHub 工作流产物清单保留)。

## 发布链核验(全通)

- **APK**:adshield-v2.1.29.apk · 4,188,457 B · SHA-256 38253d95e26fda1c3a005e426cdc1f63512378529eec18758b8778e5ac8d9490
- **签名**:GKD_* 注入构建(tag v2.1.29-build 后构建,versionName 无后缀),验签 == 官方 05ada6e3f7a4fc6bf77449611c24f51e1ef4caa0a91a5cdd02c4d877738e6f79
- **三元组**:com.zai.adshield / 2.1.29(无后缀) / 96000
- **构建**:`GKD_STORE_FILE=… :gkd-android:assembleGkdRelease`(低内存配方 -Xmx1150m/440m + kotlin daemon 600m + workers 2,BUILD SUCCESSFUL 11m12s;沙箱 4GB,next-server 全量让路)
- **GitHub Release**:476112316 · APK 资产 4,188,457B uploaded · digest == 本地 SHA;releases/latest → v2.1.29
- **update-manifest 工作流**:03:02:42Z success(清单 2.1.29/96000/38253d95… 七通道);v8 副本同步 6f10915
- **七通道实测(全 206)**:Gitee @cdn / gh-proxy / ghfast / gh.ddlc / gcore / testingcf / cdn.jsdelivr(秒级新鲜——cdn 孤儿分支 c92a5160 推送后即刻命中)
- **Gitee 同步**:main 合流 7dc24a9(148 冲突全取 GitHub 侧,§五十.4 纪律)+ cdn 孤儿分支 2e3b70d;Gitee main 清单实测 2.1.29/96000
- **反馈答复**:#2431/#2434/#2449 三发全 201(scripts/reply-issues-v2129.ts)

## 三面修复

1. **#2431 按应用列表 + 应用级总开关**(HONOR AAP-AN00 原话「按照类别打开,全部软件
   都会打开,又要一个一个软件去搜索关闭——能不能分出来一个按应用列表」):
   - SubsCategoryControls.appListJson——分页浏览(每页 30,应用名码元稳定序,effective
     计数直调 RuleGroupPolicy.getGroupEnabled 与组视图同源;纯函数核心 buildAppListJson)
   - setAppJson——GKD 原生 RuleSwitchTarget.App 应用级覆写(off=整应用退出引擎评估
     压过一切分类/组开关;on=未装也生效;follow=清覆写)
   - H5 双视图(搜索/全部应用 tab)+ 应用级总开关(停用徽标/行置灰/恢复默认)+ 点行
   展开逐组精调(复用 sgSet 写入链)+ 暗色适配
2. **#2434 触摸优化·特权服务**(大麦开屏实锤:clickCenter 成功但「点击后广告疑似仍在」
   ——App 忽略无障碍注入手势;GKD 同场景需特权服务 shell 身份 InputManager.tap):
   - PrivilegeServiceActivity(新)——priv-kit PrivilegeScaffold 0.20.0 全套连接 UI
     (ADB 无线配对/Shizuku/脚本三通道,与 GKD「特权服务」页同组件)
   - 桥 privilegeStatusJson(privilegeServiceStatusFlow 三态)/openPrivilegeService;
     功能页第 7 行进页亮牌 + 已连接点亮(priv-on)
   - 引擎 ClickCenter 特权优先链原样(privilege.tap→a11y dispatchGesture 回退)——
     连接即生效,规则零改动
3. **#2449 自定义规则排查指引**(规则绑定应用核对/试一试/拍快照三步自查;其日志显示
   中国移动开屏亦有点击不跳信号——特权通道对症;已回复)

## 测试记录(全部实测)

- **定向**:SubsAppListTest 7/7(排序/空组/effective 同源/分类覆写/组覆写压分类/
  应用覆写三态/分页钳制跨页稳定/同名包名兜底)——首轮 5/7 失败为测试自身中文码元序
  误设(抖 U+6296 > 微 U+5FAE),修正断言后全绿;SubsCategoryControlsTest/
  CustomRulesTest/FontCatalogTest 回归全绿
- **全量分批(6 批串行,§四十三纪律)**:5 批全绿;matching 批 MatchNodeReaderTest
  stoppedCapture 1-2 失败——**干净基线对照实证环境性**(git stash 后 pristine 树同参
  复跑 2/2 失败一致;§四十六/四十七预存 flaky,本轮改动域零交集)
- **compileAndroidMain**:BUILD SUCCESSFUL(PrivilegeServiceActivity/WebUiBridge/
  清单合并/strings 资源实编译)
- **agent-browser E2E(e2e-v2129 harness——v2.1.21 桩扩展 v2.1.29 五桥 + 35 应用
  fixture)**:特权卡默认文案/点击拉起(subsAppSetAsync 无关的 __privCalls 断言)/
  connected 三态亮牌/浏览分页 30+加载更多 35/总开关 off→on(action=off→follow 双
  断言)/徽标与行置灰回显/展开组渲染+组开关写入/跨刷新展开保持/搜索视图回归(桩语义
  对齐原生:appId+appName 双匹配)/全场 0 页面错误(截图 shots/v2129-e2e-*.png ×3)
- **test_update_manifest**:42/42(夹具翻新——原 v7.9.9 夹具 Release 已被远端删除,
  换用 v2.1.28 真实 Release;S3f/S4c 断言文案对齐 §五十.2 同码闸真实输出——生成器
  行为逐案手工复核正确;S6m 翻转:net-verify.yml 已随 log-relay Worker 上游断裂退役
  (HANDOFF v1.3.1),断言改为不在场为预期)
- **check-version-record / check-version-sync / check-appjs / check-release-readiness**:全绿

## 遗留与跟进

- #2434 大麦真机回访:用户连接特权服务后再开大麦验证(回复已请其反馈效果)
- #2449 商护宝自定义规则:等用户按三步自查后再反馈(需其规则定义/快照才能精准定位)
- gcore @cdn 新鲜度已秒级命中(无需 12h TTL 兜底——本轮实测即时间接证实孤儿分支
  通道缓存行为健康)
- jsDelivr @tag 清单镜像(Pages 备用链)新鲜度:发布后常规滞后,非阻塞
