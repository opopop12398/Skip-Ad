# v2.1.22 发布证据归档（液态玻璃可调 + 版本通知提醒 + 未读徽标）

> 用户 IM 指令驱动（2026-12-08）：「关于材质风格液态玻璃，关闭的话还是保留之前那个风格而不是纯色实底卡片样式……根据 you-want/liquid-glass 和 Apple Liquid Glass 文档优化实现……可以自己调节通透度磨砂感，底栏同步进行优化，并且根据 MZCretin/AutoUpdateProject 实现我们开屏卫士的版本通知提醒，字体大小和字体粗细的调节按钮要优化一下，然后还增加一键还原默认按钮，把反馈通知的小红点改为未读……针对性测试通过后再推送发布」

## 一、实现清单

1. **液态玻璃可调体系**（you-want/liquid-glass + Apple Liquid Glass 文档四要素）
   - CSS 变量化：`--lg-blur`（磨砂 4~30px）/`--lg-a`（通透基数 .20~.85）+ 卡面浅色/暗色渐变三停与顶栏/底栏/弹窗底色共 12 个派生变量——JS 由滑杆值算**字面量 rgba**（零 color-mix 依赖，老 WebView 全兼容）；默认 55/16px 与 v2.1.21 观感逐值一致（.58/.30/.46 三停）
   - 材质风格页「玻璃质感调节」卡双滑杆（通透度 20~85 / 磨砂感 4~30px）：拖动即时生效 + kv `uiGlassTint`/`uiGlassFrost` 持久化（KEY_SHAPE 通配正则免改原生白名单）；调节卡随玻璃开关显隐
   - **关闭态 = v2.1.20 经典毛玻璃回退**（用户指令核心诉求）：`.62` 半透白 + `blur(14px) saturate(1.35)` + 光斑层照常透出（v2.1.21 的纯色实底/光斑隐藏退役）；off×dark 经典暗色毛玻璃
   - 老机 `@supports not` 实底兜底**文件尾级联收口**：玻璃态选择器在级联中晚于旧兜底块（v2.1.21 遗留隐患一并修——同/更高优先级重申实底）
   - Apple 丝滑四件（全部 transform/opacity 合成器动画 + prefers-reduced-motion 守卫）：卡片/Tab 按压弹簧回弹（cubic-bezier(.34,1.56,.64,1)）、弹窗弹入过冲（dlgIn translateY18+scale.93）、Tab 激活图标弹跳（tabPop）、滑杆触点弹性放大
   - **底栏悬浮胶囊**：离底 10px+安全区、26px 圆角、`--lg-tab`/`--lg-blur` 随滑杆联动、`#main` padding 96px
2. **版本通知提醒（AutoUpdateProject 式）**
   - H5 弹窗：横幅退役 → 居中弹窗（版本徽标 + 大小 + 更新内容 ≤5 条带序号 + [立即更新][以后再说]）；立即更新 = 处置钉 → 版本页就地渲染 → 直达下载（复用版本页全链状态机；**用户明令即 §十七「直达下载按钮需用户明令」的解锁指令**）；以后再说 = 钉 + 指路；四闸/处置钉/缓存 0ms 直弹/迟到不重弹语义全沿用（§九/§十一/§十七）
   - 原生通知栏：`AppNotificationChannel.Update`（id "2"·IMPORTANCE_LOW）+ `PostedNotificationKey.UpdateProgress(111)/UpdateDone(112)` + `NotificationDispatcher` 扩展（progressPercent/progressIndeterminate/installApk 三可选字段——完成通知 PendingIntent = ACTION_VIEW FileProvider APK 同页内授权链）+ `UpdateDownloadNotifier`（节流 ≥900ms/整 5% 台阶；connecting 不确定态/running 百分比+速度+通道来源/verifying 校验文案；start 清旧完成通知；取消/失败 clear）挂进 `WebUiBridge.UpdateDownload` 状态机（progress 回调/done/CancellationException/Throwable 四钩）
3. **字体滑杆升级 + 一键还原默认**：`dfBindStepSlider` 通用组件（± 步进按钮 380ms 长按连发 + 边界置灰 + 轨道填充 `--fill` + 22px 大触点）；`dfResetFontPrefs` 一键复位字族/大小/粗细三件（零确认——用户直捷偏好）
4. **反馈未读升格**：`fbrUnreadCount`（有回复 atMs > 水位的条数）→「未读 N」计数脉冲徽标（unreadPulse 2.2s 呼吸）+ 底栏功能 Tab 角标（tabDotPulse）两级通知动线；进回复页抬水位消点（水位语义与 v2.1.21 一致）
5. 显示枢纽行文案同步（§十六.4 全文检索纪律：「关闭换纯色卡片」→「通透度与磨砂感可调」）

## 二、测试与验证

- **E2E（agent-browser + v2.1.22 桩桥，390×844）**：13 项断言全绿——①更新弹窗弹出（v2.1.22·3.53MB·5 条更新内容·双按钮）②以后再说钉住（91700/2.1.22 双写）+ reload 不重弹 ③立即更新全链（版本页直达 + startUpdateDownload 2 通道+digest+size + 进度可见 + 5 条功能渲染 + 终态「立即安装」+ 通知栏提示文案）④材质页默认（玻璃开/调节卡可见/55·16·适中/16px/fill 54%）⑤双滑杆派生（tint 80 → --lg-a 0.8/c1 0.83/c2 0.44/瓷实 + kv；frost 24 → --lg-blur 24px + computed 卡面渐变生效）⑥玻璃关闭（computed .62 + blur(14px) saturate(1.35) + 光斑可见 + 调节卡隐藏 + toast）⑦深色玻璃（暗色三停派生 capped .8/.608 + blur24 联动）⑧字体步进（105%/中黑即时生效 + kv + fill）⑨一键还原（三件复位 + 芯片回「默认」+ --dff 清除）⑩未读徽标（「未读 2」+ Tab 角标亮 → 进回复页消点 + 水位持久化）⑪底栏浮仓（computed 26px 圆角/bottom 10px/366px 宽/blur 联动/main padding 96px）⑫枢纽文案 ⑬规则直删回归 + **零页面错误/零 console 错误**
- **Kotlin**：`:gkd-app:compileAndroidMain` 编译过（坑：`Res.string.<key>` 是**扩展属性**——仅 import Res 类不带扩展，必须星号导入 `li.gkd.app.resources.*`）
- **全量 jvmTest 6 批**（run-jt-batches-v2122.sh）：批 2/3/4/5 rc=0 全绿；批 1/6 唯一失败类 `MatchNodeReaderTest`（stoppedCapture 3/3 + pressureCaptures 2/3）——**干净基线归因（§三十六.3）**：v2.1.21 tag worktree 同参复跑同样失败（本轮改动域 notif/androidMain/H5 与 matching.query 零代码路径交集）；当日容器内存压力高于 v2.1.21 发布窗口（flaky 敏感面扩大），零新增
- **闸门**：check-appjs 语义闸全绿（14 符号在场 + JS 对话框禁令）· check-version-record --expect-version 2.1.22 全绿 · check-version-sync · secret-scan · test_update_manifest **57/57**（dist 夹具补 v2.1.21 漏行 + 2.1.22 行——上轮 dist 轮换漏同步本表病灶同款修正）· §5.3 预检 exit 0
- **构建**：GKD_* 签名属性注入（R8 阶段 daemon OOM 一次——SIGKILL next-server 825MB 腾内存 + `-Xmx1150m -XX:+UseSerialGC` 重跑过，v2.1.20 同款处置；构建完 dev server 即重启 200）；`apk_cert` = `05ada6e3…86f79`（官方历史一致）· versionName 2.1.22 无后缀（tag 精确命中构建提交）· 91700

## 三、发布链

- **APK**：`adshield-v2.1.22.apk` 3,716,400 字节 · SHA-256 `f30e6f0b22658c658ba32af0219acb8b6d6132f1403c0ab223df64176b21e1ec`
- **cdn 双分支先于清单上线**（§四十七铁律）：GitHub @cdn 6731701→**7774cd7**（本地残留 cdn 分支 + v2.1.21 临时 worktree 占用 `checkout --orphan` 失败一次——清理后过）→ Gitee main 0a7e2ed..9a5d241 + @cdn 6731701→**369b19f**（--apk 现场重建；首探 raw 404 = force-push 传播延迟 §四十八.3，复探 200+Range 过）；dist 推送后 gitee 再同步（main 500ea97 + cdn 369b19f→7774cd7 同树，raw 探活 200·Range 通过）
- **Release 473791743**：publishedAt 2026-12-08T13:39:52Z · 正文 `versionCode: 91700` 行首元数据行 · APK 资产 digest sha256:f30e6f0b…（API 实证）
- **工作流自洽**：Release 创建即触发 update-manifest（13:39:55 success）——工作流在远端 main 提交 e7e1c93，与我方 dist 预置清单**字节级全等**；无冲突合流 500ea97 后推送；tag v2.1.22 → 500ea97（树自含清单 §5.2.3 归位；强制移位后 Release 转 draft → PATCH draft:false 复发布，published_at 不变，无新工作流触发）
- **推送**：GitHub main e7e1c93..500ea97 + v2.1.22（PAT HTTP/1.1 git 通道，tag 首推被拒 already exists → +force 归位）；Gitee main + cdn 同步
- **通道抽检**：Gitee raw 全量 3,716,400B SHA-256 全等；gh-proxy 206 首兆全等；gcore jsDelivr @cdn 206 首兆全等（新文件名=缓存键全新）；GitHub 直链经资产 API digest 实证
- **extras 分支**：本轮无新增 Issue 答复（#2332 为 v2.1.21 例行零错误日志），回复数据无需重跑（§四十八.2 铁律只在答复后触发）

## 四、本轮新增坑（永久记录 → CLAUDE.md §四十九）

1. **Res.string 扩展属性导入坑**：compose resources 生成的 `Res.string.<key>` 是扩展属性——`import li.gkd.app.resources.Res` 只导入类不带扩展，必须 `import li.gkd.app.resources.*`（或显式导入扩展名）；FQN 访问扩展属性不可行。
2. **CSS 级联兜底块位置坑**：新增主题态选择器若晚于文件中部 `@supports not` 兜底块，同/低优先级下会盖掉兜底——实底兜底必须**文件尾重申**（同 selector 前缀 + 同/更高优先级）。
3. **push-cdn-branch.sh 残留态坑**：上轮 mktemp worktree 未清 + 本地 cdn 分支残留 → `checkout --orphan cdn` 报 "branch already exists"；发布前先 `git worktree prune` + 清本地 cdn 系分支。
4. **GITEE_TOKEN 形态**：凭据文件若为整条 URL（`https://user:token@gitee.com`）不可直接当 GITEE_TOKEN 注入——脚本要求裸 token（~/.gitee-token 单行或环境变量）。
5. **R8 daemon OOM 复发**：next-server 常驻 825MB + R8 高峰 → daemon 消失；处置同 v2.1.20（SIGKILL next-server + 1150m/SerialGC + 构建完即重启 dev server）。

## 五、反馈分诊

- v2.1.21 发布后新增 Issue（#2318-#2334）全为引擎日志例行；**#2332（v2.1.21 · meizu MEIZU 20 Pro · Android 16 · 手动上传）**：零错误零失败，玻璃/显示模块无异常（唯一 ⚠️ 为用户自定义规则「大师兄影视·我知道了」点击后广告疑似仍在——信息级，非 v2.1.21 回归）——例行分诊无需答复。
- 本轮功能迭代无 Issue 驱动修复 → 无需新增答复；extras 回复数据不变。
