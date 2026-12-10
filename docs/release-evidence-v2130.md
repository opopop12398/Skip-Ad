# v2.1.30 发布归档(release-evidence)——召回修复 + 拍屏直达 + 全面流畅优化

**发布时间**:2026-12-10 04:27 UTC · tag v2.1.30 · versionCode 96100
**定位**:v2.1.29 召回 + 用户八项指令(拍屏回流/特权模块取消/弹窗提亮/键盘底栏掉帧/昼夜顿挫/日出日落按实际位置/版本通知可靠性/整体流畅)

## 召回 v2.1.29(用户指令「召回29版本,取消触摸优化特权模块」)

- **GitHub Release 476112316 删除**(204)· release 视角 404 ✓ · tag v2.1.29 / v2.1.29-build 远端删除(204/204)· tag 视角 404 ✓——@tag 探测链对 v2.1.28 客户端即 404 快失败,更新裁决交给 @main 清单(v2.1.30/96100)
- **cdn 孤儿分支整体替换**(93e0694):v2.1.29 APK 不再在树内——@cdn 直链旧文件名 404
- **dist 轮换**:+adshield-v2.1.30.apk / -adshield-v2.1.29.apk(召回) - adshield-v2.1.26.apk(保留 27/28/30 三近版)
- v2.1.29 引入的「按应用浏览/应用级总开关」(#2431)为独立修复,**保留并入本版继续发布**;被召回面仅「触摸优化(特权服务)」模块

## 发布链核验

- **APK**:adshield-v2.1.30.apk · 3,759,760 B · SHA-256 `ef292ec5ddbb633a7ee0fe75236c76780ecc1fa603e599fe160581ac897317e5`
- **签名**:GKD_* 注入构建(tag v2.1.30-build 树上,versionName 无后缀「2.1.30」),验签 == 官方 05ada6e3f7a4fc6bf77449611c24f51e1ef4caa0a91a5cdd02c4d877738e6f79(与 android-app/keystore/adshield.keystore 同源)
- **三元组**:com.zai.adshield / 2.1.30(无后缀) / 96100
- **构建**:`GKD_STORE_FILE=… :gkd-android:assembleGkdRelease`(低内存配方 -Xmx1150m/440m + kotlin daemon 600m + workers 2,BUILD SUCCESSFUL 5m22s;沙箱 4GB,next-server 让路)
- **体积**:4,188,457 → 3,759,760 B(**-428KB**——priv-kit 特权服务 UI 模块下架的直接收益)
- **GitHub Release**:476172340 · APK 资产 3,759,760B uploaded · digest == 本地 SHA ✓
- **update-manifest 工作流**:04:27Z 触发 · completed success(清单 2.1.30/96100 七通道)
- **七通道实测**:gh-proxy/ghfast/gcore@test ingcf/cdn @cdn APK 全 200·3,759,760B ✓;gh.ddlc 429(瞬时限流,恒殿后备线);Gitee @cdn 待镜像推送(下述)
- **jsDelivr purge**:purge-jsdelivr.mjs 2 轮——fastly 清单已 96100 ✓;gcore/testingcf @main 清单陈旧(已知 ≤12h 分支解析缓存机制,版本化 APK 直链新文件名首取即新鲜,purge 巡更自愈)
- **check-release-readiness**:A-F 全绿(令牌活/金库零容忍/权限在位/App 内置令牌活)

## 八面修复(用户指令逐字落地)

1. **拍屏自动回流 + 60s 自动关**(指令「拍照成功之后,自动切回卫士的新增规则这里,且1分钟后自动把音量下键拍照关闭防止用户忘记」):
   - VolumeCaptureFlow.onCaptured(音量键拍屏成功唯一入口,按键+广播兜底两路共用)→ 拉起 MainActivity(singleTask→onNewIntent,EXTRA_SNAP_TO_RULES)→ WebUiPush 推 `window.__snapToRules()` → H5 幂等导航「自定义规则」页 + 260ms 后自动展开快照选择器 + toast 指引;原生 800ms 双发防 WebView 重建窗口丢推,H5 幂等闸(featStack 栈顶判重)保证不叠导航栈
   - 后台启动限制:无障碍服务为系统绑定服务(BAL 豁免清单)直接拉起;极端 ROM 拒绝时快照已存 + snapshotSaved 系统通知在场指路 + toast 兜底
   - 60s 自动关:每次拍屏重置窗口;到点仍开启→写设置关闭+toast「音量键恢复正常」;用户手动关闭/期间再拍均不误伤
2. **取消触摸优化特权模块**(指令「取消触摸优化特权模块」):PrivilegeServiceActivity(删)/AndroidManifest 注册(删)/strings privilege_service_page 中英(删)/桥 privilegeStatusJson+openPrivilegeService(删)/H5 feat-privilege-row+syncPrivilegeCard(删)/.priv-on 样式(删)——引擎 ClickCenter 特权优先链为 v2.1.29 之前既有基础设施,原样保留
3. **弹出消息框提亮**(指令「部分弹出的消息框都比较暗」):暗色 dlg-card 渐变基色 26,38,32→40,56,47(--lg-dlgd)/第二停 18,27,22→34,48,41;dlg-foot 18,27,22→33,47,40;tip-card #1a2620→#26332c;glass-off 暗色 22,32,27→34,48,41;@supports 兜底同步;toast #0c2015→#0f5c45(深翠绿,白字对比 ≥7:1)
4. **键盘/底栏掉帧**(指令「部分输入框点击后从底部弹出键盘和底栏会掉帧」):
   - 根因①:dlgFitToViewport 在 vv resize/scroll(键盘动画期每帧连发)同步读 offsetTop/offsetLeft(强制布局)+写四样式=每帧布局抖动 → rAF 批处理+四值变更检测(相同零写入)
   - 根因②:顶/底栏/弹窗卡 backdrop-filter 在 WebView 内逐帧重算 backdrop 模糊(GPU 大头) → html.kb 类(焦点/vv 双守卫):键盘在场三面暂时实底(同色系,视觉差近无),收起即恢复玻璃
5. **昼夜按钮顿挫**(指令「那两个昼夜按钮点击会有顿挫感」):旧三病灶——box-shadow 四层辉光随 .55s 逐帧重绘(非合成器属性)+慢起步曲线(前 40% 几乎不动)+按压 nudge 中途重定向。修复:辉光固化 .orb-sun/.orb-moon 静态阴影随 opacity 交叉淡化(合成器层零重绘)/球钮纯 transform translate3d+will-change 独占合成层/快起曲线 cubic-bezier(.32,.94,.35,1)(.5s)/按压 nudge 退役(触点涟漪独扛反馈);星辉 14 颗 drop-shadow filter 退役(夜间常驻动画逐帧重绘源)改 .sky-star 静态径向柔光
6. **日出日落按用户实际位置**(指令「实现识别到每个用户日出日落模式具体时间,现在这个时间还是定死的」):旧实现同时区统一锚点(Asia/Shanghai=北京),喀什与哈尔滨差 2h+。新三层:①lastLocationJson(已授权时读系统最近已知位置——零请求零耗电,网络/passive/GPS 三 provider 取最新);②requestLocationPermission(仅用户点「使用我的位置精算」才弹授权,Activity.requestPermissions 直连;拒绝不骚扰);③未授权回时区锚点照旧。dkSunLoc 当日缓存;dkSunApi 气象缓存带坐标(位移>0.25°≈25km 自动重取);深色页就地亮「已定位·气象源动态同步」/「时区估算·…」;ACCESS_COARSE_LOCATION 清单声明(粗略 3km 级,天文计算足够)
7. **版本通知可靠性**(指令「版本通知经常性的不弹出提醒」)双根因:
   - 根因①(排队悬死):updShowOrDefer 排队后只靠 closeSplashTip 释放——开屏被让路闸拦下(下载中/版本页)或未弹时,排队弹窗悬死内存本会话永不弹 → 排队即挂 1.6s 保底定时器(开屏不在场且不再占用→重过四闸立即弹;开屏在场/仍将弹→继续等,开屏优先语义不变)
   - 根因②(冷启动弱网):检查失败后只能等回前台重试(≤3),用户常驻前台则永久错过 → 会话内 12s/30s 退避重试(不占前台配额)+前台配额 3→5
8. **整体流畅**:键盘/开关/弹窗三处帧预算重分配(上述④⑤的纯合成器化改造),page 零新增常驻定时器(定位轮询仅授权弹窗期 2s×15 上限)

## 测试记录(全部实测)

- **assembleGkdRelease**(两次):未签名(debug 签名)BUILD SUCCESSFUL 4m48s(R8 首跑 -Xmx900m OOM→1500m 过;platform-tools 补装)· 签名构建 BUILD SUCCESSFUL 5m22s
- **APK 元数据**:aapt2 badging versionCode=96100 versionName=2.1.30(无后缀)· ACCESS_COARSE_LOCATION 在列 · apksigner V2 == 官方 05ada6e3…
- **agent-browser E2E(e2e-www harness·真实 www 资产+stub 桥,9 场景)**:T1 拍屏回流(__snapToRules→#page-feat-crules.active+快照选择器自动展开)/T2 幂等(双调用 featStack 恒 1)/T3 昼夜(主题切换 light→dark·球钮 transform-only 过渡+will-change+translate3d 29px·orbwrap 阴影 none·orb-sun 静态辉光在场·星辉 filter none·28 星=14×2 开关)/T4 版本通知(版本页场景排队保底释放+banner 让路正确;主链路开屏在场→排队→「知道了」→banner 即弹 v9.9.9)/T5 键盘类(聚焦 input→html.kb+tabbar backdropFilter none→blur→60ms 后恢复 blur(16px))/T6 toast rgb(15,92,69)/T7 暗色弹窗(渐变 40,56,47→34,48,41·foot 33,47,40·--lg-dlgd 40,56,47)/T8 定位链(注入上海坐标→dkSunLoc 当日缓存→dfResolveCoords src=loc→气象缓存直读 note 已定位·气象源动态同步→定位按钮自动隐藏)/T9 全场 0 页面错误 0 控制台错误(截图 shots/v2130-e2e-*.png ×3,VLM 复审:暗色弹窗「深绿非死黑可读」合格)
- **jvmTest**:network 批 107/107(本版 commonMain 零改动,保险回归)
- **check-version-record**:三方一致(2.1.30/96100/2026-12-10·appVer/appCode 浏览器回落同步)✓;check-release-readiness A-F ✓;check-version-sync ✓

## 遗留与跟进

- gh.ddlc.top 瞬时 429(备线,非阻塞)
- jsDelivr gcore/testingcf @main 清单陈旧(已知 ≤12h 机制,purge 巡更自愈;@tag/@cdn/raw/代理全新鲜)
- Gitee @cdn 镜像分支随本轮 Gitee 同步推送(发布树合流)
- 大麦类顽固开屏(原 #2434 场景)随特权模块取消回到无障碍手势方案——后续按反馈数据再议
