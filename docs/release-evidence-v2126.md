# v2.1.26 发布归档(release-evidence)

**发布时间**:2026-12-10 12:49 UTC · tag v2.1.26 · versionCode 93000

## 发布链核验(全通)
- **APK**:adshield-v2.1.26.apk · 3,734,628 B · SHA-256 028b5bbdbeb5600dcedbdde79074296179c8a59ba22eba377ea20a7af4a85a98(与 GitHub 资产 digest 一致)
- **签名**:GKD_* 注入构建,验签 == 官方历史 05ada6e3f7a4fc6b...(v8.1.8 错签事故闸)
- **三元组**:com.zai.adshield / 2.1.26(无后缀,tag 后构建)/ 93000
- **jvmTest**:FontCatalogTest 全绿(17 款/七分类/4 款 >10MB 通道序)
- **E2E(agent-browser + e2e-www 注入服)**:七分类折叠/展开循环、17 行字体列表、示例预览、芯片点击切字体、双向滑杆 --za/--zb、反馈双 Tab(空建议守卫+双面板 payload)、昼夜穹顶(2/11 处、天蓝→夜空、深色联动)、开屏提示 tip-scope 琥珀金、提亮双模式全部断言通过
- **工作流**:update-manifest # SUCCESS(12:49:13)——latest.json 八通道自动生成
- **探活**:Gitee @cdn raw 200/206 · gcore/testingcf jsDelivr @cdn 206 · extras fonts/replies raw 200

## 内容变更面(v2.1.26 八面)
1. FontCatalog 7→17 款(google/fonts 完整版 7 + 朱雀仿宋 TrionesType/zhuque v0.212 + 缝合像素 fusion-pixel 12px zh_hans + 975 圆体 lxgw 400W;>10MB 走代理链)
2. 反馈双 Tab(fbTab/fbSwitchTab/fbActiveChip/fbPickChip/fbPickType 五函数补完——前会话中断遗留)
3. 开关统一(极简苹果全局 + 昼夜穹顶深色两处)
4. 滑杆 note-07 双向刻度(data-zero/--za/--zb)
5. 开屏提示 tip-scope 醒目条
6. 版本弹窗提速(60ms + .22s)
7. 整体提亮(浅色三变量 + 深色三档 + 38 处硬编码)
8. 字体芯片点击修复(v2.1.26 批次一)

## 事故与修复(本轮)
- **dbapi 误删**:push-master-dbapi 首版以「本地无」推断删除 → download/ 历史 APK 归档误删 43 项(compare 口径)→ 恢复 commit 0ed42f1c(blob sha 直引)→ 脚本保守化(远端独有一律跳过,删除走显式清单)
- **GitHub git 协议封锁**:push 大 POST Empty reply → 全链改 Git Data API(blob→tree→commit→ref);Gitee git 协议可达走直推
- **构建 OOM(4GB 容器)**:Kotlin daemon 残留 1.5GB + 双 JVM 叠加 → kill 残留 + in-process→分池调优(Xmx1200m + kotlin.daemon 2200m)+ 清 compile 产物重编,六次构建通过

## 反馈答复(12h 扫描)
#2415(萤石云视频跳过)· #2408(酷安开屏)· #2396(AI 漫剧广告)——三条已回复
