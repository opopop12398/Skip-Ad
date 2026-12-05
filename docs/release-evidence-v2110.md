# v2.1.10 发布证据（日志提交令牌分离修复）

> 发布时间：2026-12-05 · tag `v2.1.10-build`（构建提交 58d60f7）· 前置 v2.1.9（90400，仍有效）。用户指令：「ghp_…（专用提交令牌交付），先把日志提交打通」

## 一、病灶定位（带实证）

- **v2.1.9 内置令牌 = 运维令牌同源共享**（沙箱解码 FeedbackUploader.kt L2 → 40 字符 `ghp_3R6F…`，与 `~/.config/skip-ad/gh-token` 运维令牌逐字符一致）：结构性风险实锤——12-03 事故形态下，设备日志洪水触发 GitHub 二级限流（单账号 issue 创建 ~800 条/天触线，P10/P11 档案）时被连坐封禁的是**运维令牌本体**，断流 ~24h 期间 push/Release API/发版救灾全断。v2.1.9 发布 30 分钟内用户即交付专用提交令牌（classic PAT，repo scope，/user 200 实测），指令「先把日志提交打通」= 落实分离。
- **发布预检盲区（顺带发现）**：check-release-readiness.mjs F 闸探的是**遗留 Net.java**（android-app/src/…，不参与 v2.x 构建——其 L2 解码为已死二代令牌 `ghp_…LPJe`，/user 实测 401 复核），真实构建面（GKD 基座 FeedbackUploader.kt）的令牌死活从未被预检覆盖——「死令牌入版」通道敞开。

## 二、修复实现

1. **内置令牌四代轮换 + 提交/运维分离**（FeedbackUploader.kt L2）：用户交付令牌经 `scripts/rotate-app-token.mjs` 轮换入（三硬闸全过：形态 ghp_ + [A-Za-z0-9] / /user 200 · xiaobaiba999 · x-oauth-scopes: repo / 磁盘回读解码互逆一致）。分离架构定案入 CLAUDE.md §三十四 + P11 档案：App 令牌只管设备提交三通道（createIssue / updateIssue / putDeviceLogFile），运维令牌永不入 App。
2. **发布前探针实测三通道（P11 铁律）**：POST `/repos/xiaobaiba999/Skip-Ad/issues` → **201**（探针 Issue #2152 即建即关，复刻 #2151 模式）· PATCH close → **200** · GET device-logs 分支 contents → **200**（分支在场，日志文件库 PUT 通道就绪——比 v2.1.9 探针的 404 更进一步）。
3. **预检盲区修复**：check-release-readiness.mjs F 闸改探 FeedbackUploader.kt（真实构建面）；遗留 rotate-token.mjs 头部加指引（仅管 Net.java 遗存）。
4. **README 顺手修复**：v2.1.9 下载表的 cdn 重复行（两行同链接）去重。

## 三、针对性测试

| 用户指令 | 测试 | 结果 |
| --- | --- | --- |
| 「先把日志提交打通」 | 探针三通道 201/200/200（§二.2）· APK 内 L2 解码 == 交付令牌（dex 提取回读）· readiness A-F 全绿（F 闸已修） | ✓ |
| 回归 | check-version-record.py 三方一致（2.1.10/90500/2026-12-05）· check-appjs.sh 符号闸 · secret-scan.sh 零泄漏（混淆 L2 通过）· test_update_manifest.py（夹具表补 2.1.10 行）· 发布预检 §5.3 | ✓（见 §六） |

## 四、构建与验签

- 环境：沙箱 SDK/JDK 链复用（local.properties 重建 sdk.dir=/home/z/android-sdk；JDK 21 installations.paths 注入既有）；构建期 Gradle daemon 一次 OOM 消失（4GB cgroup + 孤儿 daemon 占 1.6GB）——清孤儿后同参数续跑成功。
- 构建命令：§5.1（GKD_* 签名属性 + `:gkd-android:assembleGkdRelease -Dorg.gradle.workers.max=1` + Kotlin daemon 分离 `-Xmx1200m -XX:+UseSerialGC`）· BUILD SUCCESSFUL 8m9s
- 验签：v2 证书 SHA-256 `05ada6e3f7a4fc6bf77449611c24f51e1ef4caa0a91a5cdd02c4d877738e6f79` == 历史正式签名 ✓ · versionName `2.1.10` 无 git 后缀（tag `v2.1.10-build` 打在构建提交 58d60f7，`git describe --tags --exact-match` 命中）✓ · versionCode `90500` ✓ · APK 3683163 字节 · SHA-256 `3ef4db24ae59d3294d740716f54699d6d3dfe289be281b65f113711be896480e`
- **APK 内置令牌终验**：dex 提取 L2 → 双层解码 → 与 local-app-token 交付令牌**逐字符相等** ✓（ghp_ciw…3YOR · 40 字符）
- 产物归档：`android-app/dist/adshield-v2.1.10.apk`（与构建输出同字节）

## 五、提交链路状态交代（给观察哨/后续会话）

- 旧客户端（≤v2.1.8，内置二代死令牌）反馈/日志通道仍 401——**唯一修复路径 = 升级到 v2.1.10**（更新链已可发现本版）；v8.x 老版（8h 自动建 Issue 通道）不受影响（其令牌独立于本链）。
- v2.1.9 客户端（30 分钟窗口内下载的少数用户）内置三代令牌（= 运维令牌，当前活着）——可正常提交，但建议升级到 v2.1.10 获得分离架构。
- 提交令牌若再被风控吊销：走 rotate-app-token.mjs 轮换 + 抬码发新版（§5.5.1 禁止同名替换已发布字节）；运维通道不受牵连（这正是本版意义）。

## 六、发布核验

- [x] tag v2.1.10-build 命中（构建提交 58d60f70 · API 建 ref 201——git push 通道慢，改 API 等效创建）✓
- [x] 发布预检（§5.3）：update_manifest.py preflight exit 0 ✓（显式抬码 90400→90500 · 签名闸 ✓ · SHA/大小 ✓ · versionCode 行 ✓）· check-release-notes.py 正文契约 ✓ · check-appjs.sh ✓ · secret-scan.sh ✓ · test_update_manifest.py 52/52 ✓ · readiness A-F 全绿（F 闸已改探真实构建面）✓
- [x] main 推送 ✓（b69f345）· cdn 孤儿分支先行推送（998f45e→d581a5b forced）✓
- [x] GitHub Release v2.1.10（id 469987238，published 2026-12-05T03:31:10Z，非草稿非预发布）✓ + APK 资产 digest=sha256:3ef4db24… 与本地逐字节一致 · 3683163 字节一致 ✓
- [x] update-manifest 工作流 success（release 事件 03:31:12Z）→ 清单提交 ea80b88 ✓ · releases/latest 指向 v2.1.10 ✓
- [x] 远端清单核验：latest.json = 2.1.10/90500 · SHA/大小一致 · apkMirrors 8 条 ✓ · ghfast 代理 raw 源 = 2.1.10/90500 即时新鲜 ✓ · check-version-record.py 三方一致 ✓
- [x] 通道实测（发布后 ~3 分钟批次）：ghfast 206✓ZIP · gh-proxy 206✓ZIP · gcore@cdn 206✓ZIP · testingcf@cdn 206✓ZIP · cdn@jsdelivr 206✓ZIP · ghproxy.vip 404（新资产回填中——v2.1.9 发布时 gh-proxy 同形态，记分卡自适应 + 8 通道对冲，非故障；下次发布前巡检复核）
