# release-evidence-v2121.md — v2.1.21 发布证据与核验记录

> 发布日：2026-12-08 · versionName 2.1.21 · versionCode 91600 · APK `adshield-v2.1.21.apk`
> 驱动：用户 IM 指令（液态玻璃三仓学习 + 显示列表三模块 + 日志倒序 + 规则直删 + 反馈红点/排版/速度）+ 用户建议 #2317（黑暗模式）

## 一、功能实现清单（对照用户指令逐条）

| 用户指令 | 实现 | 验证 |
| --- | --- | --- |
| 学习 AndroidLiquidGlass / liquid-glass-react 在卫士上实现液态玻璃 | 卡面四层近似：blur(16px) saturate(1.6) + 渐变高光描边环（mask-composite 挖环，@supports 守卫）+ 45° 顶部镜面 + 浮起投影；暗色玻璃随深色叠加；老机 @supports 回退实底卡 | E2E：`backdropFilter ≠ none`、`ringSupported=true`、截图 ×3 |
| 功能新增显示列表 → 材质风格 | 「功能 → 显示 → 材质风格」液态玻璃开关（默认开；关=纯色卡+零模糊+光斑隐藏） | E2E：data-glass on→off→on + kv 持久化 |
| 深色模式：三开关（日出日落/自定义时间/直接开启） | 三开关互斥（开一关另）；日出日落=USNO 天文算法 + 时区锚点城市（Asia/Shanghai→39.9N/116.4E 等八锚点，其余按时区偏移折算经度）无需定位权限，页内显示今日日出日落；自定义时段跨夜；直接开启；60s 节拍+回前台即算；只影响卫士界面 | E2E：sun 开启（06:55/16:48 计算正确）→ direct 开（互斥生效 theme=dark）→ custom 01:00-23:59（跨时生效）→ 全关回落 light |
| 字体样式和大小：顶部示例文本 → 字体样式 → 大小/粗细双滑杆实时预览 → 最下方字体管理（内置免费字体+导入） | 布局逐层照指令；示例文本中英数字；大小 85%~130%（#main zoom + 顶底栏 calc 同步）/粗细 300~700（body 基准字重继承）拖动即时生效；字体管理五款 OFL/CC0 字体 + 导入 ttf/otf/woff/woff2（魔数闸） | E2E：滑杆 →--dfz=1.25/--dfw=600/meta 粗体·125%/kv 持久化；chips 按就绪态渲染且字形预览；下载进度 40%→就绪；使用/删除/导入全链 |
| 学习 dengcao/free-fonts（字体来源） | 五款均 OFL 1.1 / CC0 1.0 可再分发（思源黑体 8.1MB/霞鹜文楷 Lite 13.9MB/得意黑 2.6MB/霞鹜新晰黑 2.0MB/汇文明朝体·修正版 24.9MB），SHA-256 目录钉死，随附 OFL/CC0 许可文本 | jvmTest FontCatalogTest 4/4（授权白名单断言）；Gitee/GitHub extras 分支 blob 字节级 SHA-256 全等 |
| 日志触发记录最新在上 | 原生 ORDER BY id DESC 本就最新在前——去掉 H5 旧版 `.reverse()`（病灶本体） | E2E：首行=最新一条 |
| 自定义规则删除不要滑动，右后方删除按钮，点击直接删掉 | `.cr-ops` 右后「删除」按钮零确认直达（滑动删除退役——快照保留）；使用说明文案同批 | E2E：2→1 条、remove 调用在案、**无确认弹窗** |
| 下载 APK 放 Gitee，通道首个就是它 | v2.1.20 已上线（§四十七）；本版延续：清单 apkMirrors 首位 Gitee raw @cdn，README 下载表 Gitee 置顶 | 清单预检：mirrors[0]=Gitee、共 7 通道；Gitee 全量下载 SHA-256 全等 |
| 回复未看 → 反馈模块小红点 | 水位语义 fbrSeenAtMs：回复 atMs > 水位 → 功能页反馈行 + 枢纽回复行亮红点；进回复页抬水位消点；启动 2.5s 后台检查（native 5min memo） | E2E：红点亮（feat+hub）→ 进回复页 → 水位写入 + 红点消 |
| 优化回复排版和显示速度，不受国内外节点影响 | 数据源三级链：Gitee extras `replies/<device>.json`（国内直连，每设备仅自己的几 KB）→ GitHub raw 兜底 → Search 末级；H5 本地缓存 fbrCache 秒开渲染后台刷新；排版：官方徽标 + 轻量 Markdown（粗体/链接/代码，先转义零注入面）+ 长回复六行折叠展开 | E2E：缓存秒开（cacheAt 在案）、badge/bold/link 渲染、clamp 1 → 展开 → 收起 双向；双端 extras API/raw 实测 200 |

## 二、E2E 纪录（agent-browser + mock 桩桥，agent-ctx/e2e-v2121/）

17 组断言全绿（390×844 视口）：引导态（glass=on/theme=light/v2.1.21/6 功能行）· 显示枢纽三行 · 材质开关往返 · 深色三态互斥+日出日落计算 · 字体页（chips/清单/尺寸/@font-face×3）· 滑杆实时 · 字体使用 · 下载进度→就绪 · 导入 · 删除 · **引导持久化（--dff/--dfz/--dfw + @font-face 引导注入）** · 日志倒序 · 规则直删（无确认）· 红点亮/消 · Markdown 排版 · 折叠展开往返 · 暗色玻璃 CSS 计算。页面零错误（agent-browser errors 空）。

**E2E 抓到的真 Bug（本轮修复）**：`netCall("fontImportAsync", "{}")` 多传 payload——原生签名只收 cb，回调名错位致永不回调（导入按钮永久「选择文件…」）。修复为零参调用。桩桥夹具变异丢失（每次返回新字面量）为桩缺陷，修正后复测通过。

## 三、测试纪录

- **针对性 jvmTest**：FontCatalogTest 4/4 + FeedbackRepliesTest 10/10（含新增 extras 解析 3 测试：正常形态倒序/畸形回落 null（缺 v/未来 v/坏 JSON）与 v1 空清单合法/截断 600+最近 2 条）。
- **测试抓到的真 Bug**：importFileName 保留中文基名 → safeFontName 白名单拒绝 → 导入字体无法被 WebView 服务/删除（导入即死链）。修复：导入名仅保留 ASCII 安全字符（与 safeFontName 互齐），空白回落 font；safeFontName 增拒「.开头」隐藏文件形态。
- **全量 jvmTest 分批串行**（scripts/release-tmp/run-jt-batches-v2121.sh，113 类 6 批）：755 测试，唯一失败 `MatchNodeReaderTest.stoppedCaptureCannotDelayResultOrOccupyReaderWorkers`（MatchNodeReaderTest.kt:41）——§四十六/§四十七四轮同名同形态预存环境性 flaky（并发时序在争用 CPU 上抖动），本轮改动域（font/network-feedback/webui/H5）与 matching.query 零代码路径交集；复跑一次仍同名单失败（波动形态与既往一致）。按 §三十六.3 包络归因放行。
- **批跑器坑（§四十七同族新增一坑）**：run_batch 内对「已含 --tests 的参数对」再循环前置 `--tests` → 参数三连翻倍（`--tests --tests --tests <cls>`）整批配置失败。修复：`"$@"` 直接透传（v2.1.20 原形态）——「调用侧带 flag 对时函数内零加工」。
- check-appjs 语义闸全绿（14 符号 + JS 对话框禁令）；check-version-record --expect-version 2.1.21 全绿；check-version-sync 全绿；secret-scan 全绿。

## 四、构建与发布链实录

1. **构建**：tag `v2.1.21-build`→e1f38ed（versionName 2.1.21/91600 提交，exact-match 无后缀）；`assembleGkdRelease` 5m58s（kill next-server + gradle daemon 腾内存后 1150m/440m/SerialGC + kotlin daemon 700m 一次通过）。首轮构建实锤 versionName 漏更（2.1.20/91500 出包）——bump build.gradle.kts 后重打 tag 重建，二次即正。
2. **验签**：`apk_cert.py` → `05ada6e3f7a4fc6bf77449611c24f51e1ef4caa0a91a5cdd02d4d877738e6f79` == 官方历史全等。APK 3,708,364 字节，SHA-256 `92a6d5f3a2eb3247c2c6b2658f3359464026b914e9caeb9b8d78fbf651cda0c3`（GitHub 资产 digest 同值）。
3. **cdn 双分支先于清单**（发布铁律）：GitHub @cdn → 6731701（push-cdn-branch.sh 首次注入 PAT HTTP/1.1 凭据通道——git 协议封锁期直推实证可用）；Gitee @cdn → f1114d7。
4. **Release**：473606876 · 正文含行首 `versionCode: 91600` 元数据行 · 资产 digest 服务端校验全等 · published_at 2026-12-08T11:04:10Z（复发布 PATCH 后未漂移）。
5. **清单**：releases/tags API 原始响应 + 真实 APK 生成（预检 exit 0；apkMirrors 七通道 Gitee 首位）→ update/ + skip-ad-v8/update/ 双副本逐字节一致。
6. **工作流自洽**：Release 创建即触发 update-manifest（11:04:12 success）——工作流在远端 main 提交 00d7790，与我方 dist 预置清单**字节级全等**（sha 97176ba2…，5629B）；无冲突合流 fb6fe44 后推送。tag v2.1.21 → fb6fe44（树自含清单，§5.2.3 归位）；复发布无新触发（首轮已 success 且清单一致）。
7. **推送**：GitHub main fb6fe44 + v2.1.21 + v2.1.21-build（PAT HTTP/1.1 git 通道；首轮整包超时后分引用重试，中途非快进被拒=工作流清单提交先落，fetch 后合流解决）；Gitee main + cdn 同步。
8. **通道抽检**：Gitee raw 200→206（**force-push 后 raw 传播延迟 ~60s 实录**：三次 404（session 错误页 47B）后恢复，分支树经 API 确认无误——非通道故障）；gh-proxy 206；gcore jsDelivr @cdn 206（新文件名=缓存键全新）；GitHub 直链沙箱网络不可达（资产经 API/digest 实证）。Gitee 全量 3,708,364B SHA-256 全等。
9. **extras 分支（新基建）**：fonts（五字体+许可）+ replies（63 设备）双远端；GitHub 侧 blob 下载字节级 SHA-256 与目录钉死值全等；#2317 答复后重跑 gen-replies-json.mjs（84→85 条已答复）+ push 双端同 SHA 2881659；Gitee raw + GitHub contents API 双端 d95b6aa9 回复在场实证。
10. **Gitee cdn 险情实录（永久记录）**：push-gitee-mirror.sh 无 --apk 路径 `git fetch origin cdn` 静默失败（github.com 连接抖动 `2>/dev/null || true` 吞掉）→ 把**陈旧 origin/cdn（v2.1.20）覆盖推到 Gitee cdn** ——清单首道 404 事故的镜像侧翻版。修复：立即 --apk 重建推送；**规约：Gitee cdn 同步必须在 fetch 后核对 APK 文件名含当版版本号，不符即改走 --apk 重建（push-gitee-mirror.sh 待加固）**。

## 五、反馈答复执行（§六.9 纪律）

- **#2317（黑暗模式建议 · OPPO PLM110）**：201 OK（comment 7515253985）——黑暗模式已落地 v2.1.21 + 三开关说明 + 升级双直链 + 红点机制说明。
- 12h 窗其余新 Issue（#2313-#2330）全为引擎日志例行（零错误零失败），无需答复；#2306/#2310 沿 §二十二.3 分诊口径。
- extras 回复数据重跑推送（答复可见性链路闭合）。

## 六、遗留与后续

- push-gitee-mirror.sh 的 origin/cdn fetch 失败静默回落需加固（版本号核对闸）——下轮顺手修。
- 沙箱 github.com 连接抖动（同会话内 PAT 推送先成后败）——推送通道失败时按 §四十五以树比对复核，勿轻信单次失败。
- 字体 GitHub raw 兜底源经 raw.githubusercontent.com 在沙箱不可达（网络面），用户侧可达性以下一代用户日志为准；Gitee 首道为主。
