# v2.1.27 发布归档(release-evidence)——召回修复版

**发布时间**:2026-12-09 13:24 UTC · tag v2.1.27 · versionCode 94000
**召回对象**:v2.1.26(用户实锤三图:字体页巨箭头/穹顶未复刻/期望效果图)

## 发布链核验(全通)
- **APK**:adshield-v2.1.27.apk · 3,739,544 B · SHA-256 5e6a1ceb0f9ae798c6c28fa33f3df36ab58e3383c111500807da942bd70c6fcf
- **签名**:GKD_* 注入构建,验签 == 官方 05ada6e3f7a4...(v8.1.8 错签闸)
- **三元组**:com.zai.adshield / 2.1.27(无后缀,tag 后构建)/ 94000
- **E2E 四件套**:字体页(箭头 18px/七分类/17 行/计数徽标)、穹顶(月 26px 位移/夜空层 opacity1/7 星 skyTwinkle/流星 skyMeteor/深色联动/日还原)、气象源(算法 06:51→Open-Meteo 07:56/17:48+缓存+标注)、反馈下钻(3 行入口/picker 6 项/选中返回/值联动/payload 正确)——页面错误 0
- **工作流**:update-manifest SUCCESS 13:24:37——清单 2.1.27/94000 七通道
- **cdn 探活**:gcore 206 / testingcf 206 / Gitee 200

## 召回五修(用户指令 2026-12-10)
1. **字体页重大 bug**:.df-cat 六件套样式整体缺失(组头 svg 无约束渲染 234×234px 巨箭头)→补全 flex 组头/18px 箭头 collapsed 旋转/名称/描述/计数徽标/深色
2. **昼夜穹顶 100% 重制**:太阳三层径向+双层暖金光晕;月亮冷色+三陨石坑+双层冷蓝光晕;白天三团白云;夜晚 7 星独立闪烁(--t 1.7~2.8s/--d 相位)+流星 5.2s 一轮;checked translateX(26px);云层沉降 18px 淡出/星空 0.55s 淡入(display:none 容器 transition 冻结为测试环境特性——非 bug,可见态验证 matrix(1,0,0,1,26,0))
3. **极简苹果触点涟漪**:.sw-fx 44px 环 .55→1.5 扩散渐隐,中心跟随球钮 14px/34px
4. **日出日落气象源**:Open-Meteo 免费无 key(含大气折射修正),当日 kv 缓存次日失效重取,USNO 兜底,in-flight 去重,dfSyncDarkNote 亮数据源
5. **反馈二级下钻**:fb-dig 三行入口 → #page-fb-picker 通用选择页单选 → featBack 自动返回;fbPickState 三键+旧 API 兼容(提交链零改)
