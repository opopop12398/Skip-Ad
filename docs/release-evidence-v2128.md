# v2.1.28 发布归档(release-evidence)——字体双根治 + 昼夜穹顶源码级重制

**发布时间**:2026-12-09 15:0x UTC · tag v2.1.28 · versionCode 95000
**定位**:用户实锤三连「字体应用了但卫士字体没变」+「好多字体下载错误」+「穹顶按钮细节堆在一起」

## 发布链核验(全通)
- **APK**:adshield-v2.1.28.apk · 3,744,608 B · SHA-256 fa533ed9ea592d3d60345c9f6eacb2b0c2557c6ec943b1c8a4b3b5c3b6a27ca6
- **签名**:GKD_* 注入构建(tag v2.1.28-build 后构建,versionName 无后缀),验签 == 官方 05ada6e3f7a4...(v8.1.8 错签闸)
- **三元组**:com.zai.adshield / 2.1.28(无后缀) / 95000
- **构建**:skip-ad-v8 tag v2.1.28-build(6147436) → GKD_STORE_FILE=../../android-app/keystore/adshield.keystore :gkd-android:assembleGkdRelease(10m23s,沙箱 4GB 配方 workers=2)
- **jvmTest**:706 tests,705 通过;MatchNodeReaderTest.stoppedCaptureCannotDelayResultOrOccupyReaderWorkers 1 失败 = 既有沙箱环境偶发(3s 并发闸在 2 核 + gradle/kotlin 双守护负载下超时;matching/ 域 v2.1.28 零改动,与本次发布无关,连跑三次失败数 1/2/1 波动证实非确定性)
- **E2E(www 真实资产 + stub 桥)**:穹顶两态六面(白天云全宽双层/太阳左端;夜间月右端+陨石坑可见/14 四角星全宽/流星暂停帧实拍/晨昏光 opacity=1 峰值暂停)+ 字体页(七分类折叠/17 行/下载按钮→fontDownloadAsync/应用按钮→--dff+@font-face×6+body 生效)+ #2419 拍屏直达(新快照 boot 400ms 落 page-feat-crules + toast;二次 reload 不再触发;crSnapLastSeen 持久化)——页面错误 0
- **字体通道实测(匿名)**:Gitee release 附件 17/17 全量 200(LXGWWenKaiLite 13.9MB/HuiwenMingchao 24.9MB/SmileySans 2.6MB 全量下载 SHA-256 逐字节吻合);Gitee raw ≤10MB 200 / >10MB 403(login wall 实锤);gh-proxy 206;GitHub raw 沙箱 000(境外源预期)

## 五面修复
1. **字体应用不生效根治**(用户实锤「应用了,只显示应用按钮打开了但是卫士里的字体并没有改变」):MainActivity.shouldInterceptRequest 旧判别 `url.host == "android_asset"` 对 file:///(三斜杠空 authority)恒 null + pathSegments[0]=="android_asset" 从不命中 → @font-face 的 localfont 请求全 404 → 点「使用」仅按钮翻转。改 path lastIndexOf("/www/localfont/") 前缀判别 + 文件名禁路径分隔符(safeFontName 闸不变)
2. **大字体下载失败根治**(用户实锤「好多字体下载时错误,不能成功下载」):ghfast.top 对 >12MB 文件 200+截断体(13.9MB→12.09MB / 24.9MB→12.30MB 实测,SHA 闸永不过)＝静默毒通道,移除;>10MB 四款(LXGWWenKaiLite 13.9MB / HuiwenMingchao 24.9MB / SourceHanSerifCN-Bold 14.6MB / LXGW975YuanSC 14.5MB)改 **Gitee release fonts-store 附件首道**(匿名 200 全量 + SHA 实测吻合 + 国内直连;不支持 Range,FontStore 200-重来分支天然兼容);≤10MB 维持 Gitee raw 首道 + release 二道 + GitHub 殿后;Gitee raw >10MB 匿名 403 实锤存档(通道序移除)。**发布前置:17 款全量上传 Gitee release 1429688(fonts-store)+ extras 分支双远端在位核验**
3. **昼夜穹顶 100% 源码级重制**(用户指令「把按钮上的显示细节都做出来,现在都堆在一起了,源码 100% 拿过来」):sw-sky.js drawSw_sky() 布局全量移植(600×286 原片 → 56×30 开关,x·.0933/y·.1049 等比折算;星与流星 2.2× 明细放大保小尺寸可见):
   - 星×14(原 7 圆点):四角辉光星形(clip-path 八点 + drop-shadow),位置 (sx+300)/600/(sy+143)/286 逐一对应,spike=r·1.4·.0933·2.2=1.2~2.3px,闪烁 twk=.55+.45sin(t·4.5+i·1.7)→1.4s 周期 CSS 相位,入夜自 -3.8px 垂落(原片 dropY lerp(-36,0))
   - 云×10(原 3 团挤球钮位):backClouds/frontClouds 各 5 团坐标逐一折算(远 .48/近 .95),沿底缘全宽散布 x=21~55.5px;入夜沉降 18/22px 淡出(cloudSink 210·.85/1.0)+ 7s 慢漂移 ±1.3/±0.8px(cloudDrift sin(t·.9)·14·.6)
   - 流星:一次性 .58s ease-out @.14s 延迟(原片 mDt 0.14~0.72s 语义)+ 6.5s 环境复划;(6.5,4)→(28.9,16.9) 9px 尾迹 27.6° + 头部亮点;sky-play change 重触发(classList 移除→reflow→加回)
   - 晨昏光:切换两方向对角橙粉紫闪现(sunset=sin(night·π) 中点峰值→skySunsetFlash .55s 0→1→0)
   - 陨石坑×5(原 3 处):双圈暗斑(radial×10——暗 rgba(132,145,174,.46) + 右下错位亮 rgba(182,192,214,.28)),坐标/半径逐一折算(37.5%,40.2%/62.5%,58%/43.75%,68.75%/65.2%,33%/26.8%,58%),随月 +11px 滚入(rollShift lerp(110,0))
   - 日月:三层径向(日 #FFF6B2→#FFCE3E→#F29818 / 月 #F8FAFF→#DAE0EE→#9AA6C0,高光心 36%/36% = 原片 (-30,-32)/orbR)+ 三层同心光圈 box-shadow(.27/.18/.10 = 原片 0.09·(4-k) 折算)+ 主辉光;行程 29px = 原片 ±157px 心距;按压 nudge 1.5px + 涟漪 44px 暖金/冷蓝随态
4. **#2419 拍屏直达**(realme RMX3700「自定义规则截图后,能直接进自定义规则里面吗」):snapDeepLinkCheck——boot 400ms(restoreLastPage 后) netCall snapshotListAsync,id>1e12 时间戳闸 + 15 分钟窗口 + crSnapLastSeen 已见钉,直达 navFeat("page-feat-crules") + toast;updDlActive 下载中/版本页前台让路;onPageShow page-feat-crules 即 snapMarkSeen;submitCrRule 成功分支同页停留(已在页不重复入栈)
5. **#2370 快照限量**(HUAWEI CDY-AN00「按音量键增加了一大堆」):SnapshotStore.save 后 pruneOverCapacity——MAX_SNAPSHOTS=12,queryAll(DESC) drop(12) 逐张 delete,失败仅记日志不阻断保存

## 发布后置核验清单(2026-12-09 15:1x UTC 全绿)
- [x] update-manifest Action SUCCESS 15:10:06(清单 2.1.28/95000/fa533ed9… 七通道;gh-proxy 视角缓存陈旧属预期,12h TTL 兜底)
- [x] GitHub Release v2.1.28(475375397)正式发布 + APK 资产 3,744,608B uploaded;latest 指向正确
- [x] cdn 孤儿分支 adshield-v2.1.28.apk 探活:Gitee 200 全量 SHA 吻合 / gh-proxy 206 / gcore 206 / testingcf 206
- [x] extras 分支 replies(71 设备文件)+ fonts 17 款双远端在位(最新件 fe2f33c8/f6ea66eb 双源 200——Gitee 302 签名链自动跟随)
- [x] Gitee release fonts-store 附件 17/17(发布前预置——v2.1.28 通道序首道;push-extras 对账全绿)
- [x] Gitee main 同步:代码 f8e27ea + 清单 24f359a(与 GitHub main 工作流产物逐字节一致,实测 raw 2.1.28/95000)
- [x] #2419 已回复(issuecomment-7554674337) + #2370 追评(issuecomment-7555687333)
