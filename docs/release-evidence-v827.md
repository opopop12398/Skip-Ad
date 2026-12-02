# v8.2.7 发布证据归档（日志反馈规范化与后台隐藏）

> 发布时间：2026-12-02（UTC）· versionName 8.2.7 · versionCode 89270 · tag `v8.2.7`
> 本文件为发布证据快照；Issue 记录格式权威规范另见 [ISSUE-SCHEMA.md](ISSUE-SCHEMA.md)。

## 一、变更清单（fix 提交 ffad4a4 + release 提交 7224391）

| # | 变更 | 驱动来源 |
|---|---|---|
| 1 | Issue Record Schema v2（机器区记录头 + §0 批次历史 + 类型隔离白名单） | 用户指令「规范化、条例化、隔离化、像数据库那样存取数据」 |
| 2 | [新版本通知] 垃圾 Issue 通道永久移除 + 存量 161 条归档 | 12h 扫描实锤（100 条/12h，占 35%） |
| 3 | 后台隐藏开关（excludeFromRecents 接线 H5） | 12h 反馈 #1346/#1329/#1256（三位用户同名请求） |
| 4 | 开屏提醒观闸 5s→3s + 弹出时机 1600ms→800ms | 用户指令 |
| 5 | 迭代承诺文案改写（去周期承诺，只强调日志反馈直接驱动下一版） | 用户指令 |
| 6 | 版本更新弹窗提速（检查 600→300ms + 动画 .42→.26s） | 用户指令 |
| 7 | ETL parseRecordHeader 优先解析（v2 头 > 旧启发式） | 「像数据库那样存取」检索侧 |

## 二、12h 反馈与日志扫描结论（2026-12-02 05:16 UTC 扫描）

- 窗口总量 285 条：引擎日志 178（v8.1.2/8.1.3 存量 8h 节奏 134 条为主）+ [新版本通知] 100（垃圾）+ 意见反馈 8（真实诉求）。
- 8 条反馈逐条处置：#1346/#1329/#1256 后台隐藏（本版实现）；#1396 小蚁摄像机（设备日志实锤无障碍服务未运行——0 事件 0 扫描；小蚁规则 667 订阅已覆盖，反馈页回复引导）；#1303 商店装机被阻（日志窗口无实锤，回复求补充 + 白名单指引）；#1269 无法屏蔽（该设备引擎正常，多应用 ✅已确认消失，回复求应用名）；#1227/#1126 已在 v8.2.4 修复（页内安装权限 + 桥回调超时兜底）。

## 三、构建与核验记录

- 构建命令：`GKD_* (官方 keystore) ./gradlew :gkd-android:assembleGkdRelease -Dorg.gradle.workers.max=1` → BUILD SUCCESSFUL。
- 验签（§5.1）：`apk_cert.py` → v2 证书 SHA-256 `05ada6e3f7a4fc6bf77449611c24f51e1ef4caa0a91a5cdd02c4d877738e6f79` == 历史正式签名 ✓。
- 版本元数据：`apk_meta.py` → package `com.zai.adshield` · versionName `8.2.7`（无 git 后缀，tag 打在构建提交）· versionCode `89270` ✓。
- APK SHA-256：`f6c48c9ca1efd64f6550972d8b925c31b80fdaca34d80d4aa5cce6c884383283` · 3612855 字节。
- §5.3 预检：`update_manifest.py --release-json /tmp/rel.json --apk … --repo-manifest …` exit 0（显式抬码 82700→89270 · 签名闸 · 4 镜像 @tag 锁定）✓。
- 版本一致性：`check-version-record.py --expect-version 8.2.7` 三方一致 ✓（build.gradle / app.js CURRENT_RELEASE / appVer-appCode 回落）。
- jvmTest：network 71/71 + upload 13/13 全绿 ✓（零新增失败）。
- app.js：`node --check` 语法 ✓；HTML 结构平衡 ✓。
- 存量治理：cleanup-update-notify-issues --apply 三轮收敛（117+40+4=161 关闭，幂等复核 0 残留）；issue-gardener --apply 归并 26 条。
- dist 纪律：移除 8.2.3 → 基线 4 版（7.15.14/8.0.7/8.0.8/8.0.9）+ 近 4 版（8.2.4~8.2.7）= 8 个。

## 四、发布时序（§5.5.5 一次性推到位）

fix 提交 ffad4a4 → release 提交 7224391（本地 tag v8.2.7@release 提交构建）→ dist/manifest/README/CHANGELOG 提交 → 本地 tag 移至最终提交 → 一次性 push main + tag → GitHub Release（正文 = latest.json releaseNotes 同源，含 `versionCode: 89270` 行首元数据行）→ 上传验签 APK → 六通道抽检。

## 五、发布后六通道核验（2026-12-02 06:0x UTC 实测回填）

| 通道 | 结果 | 证据 |
|---|---|---|
| GitHub Release 资产 | ✓ | releases/latest API 资产 digest（GitHub 服务端计算）`sha256:f6c48c9c…` == 本地 APK 哈希逐字节一致 + ghfast 镜像同源复核 + update-manifest 工作流 success（沙箱直连 github.com 下载被环境阻断，非服务端问题） |
| ghfast.top 镜像 | ✓ | SHA-256 `f6c48c9c…` 逐字节一致 |
| gh-proxy.com 镜像 | ✓ | SHA-256 `f6c48c9c…` 逐字节一致 |
| gcore.jsdelivr.net @v8.2.7 APK | ✗ 永久死亡 | `Package size exceeded the configured limit of 50 MB`——仓库 git pack 91.43MiB（GitHub API 实测）越 jsDelivr /gh/ 包体上限；git 历史只增不减（不 force push 铁律）→ 不可恢复 |
| cdn.jsdelivr.net @v8.2.7 APK | ✗ 永久死亡 | 同上 |
| update-manifest 工作流 | ✓ | v8.2.7 run completed/success（幂等零提交） |

**jsDelivr 通道死亡的影响面与处置（如实归档）**：

- **@tag/@main 清单链不受影响**：jsDelivr 小文本文件照常服务（@v8.2.7/update/latest.json 实测 200 + 新鲜 8.2.7 内容；@v8.2.6 及更早 tag APK 沿旧缓存照常可下）——客户端更新检查链零改动。
- **v8.2.7 清单含 2 个死 APK 镜像（gcore/cdn @v8.2.7 dist）**：客户端行为 = 连接秒失败（HTTP 403 快速错误，非挂死）→ 记分卡记失败 → 换道；ghfast（首位）/gh-proxy 健康可达，GitHub 官方恒殿后兜底——用户下载路径实际无感。**不抬码重发**：APK 字节完全正确，抬码重发违反 §七「只修真实问题」。
- **永久修复（v8.2.8 起生效）**：`update_manifest.py` apkMirrors 生成块已改为 ghfast → gh-proxy 双镜像（jsDelivr APK 镜像永久移除）；CLAUDE.md §一/§5.5.7 同步修订——任何未来会话不得把 jsDelivr APK 镜像加回。

## 六、发布终态（2026-12-02 06:1x UTC 复核）

- releases/latest = v8.2.7（published_at 2026-12-02T06:01:19Z · 正文含 `versionCode: 89270` 行首元数据行 ✓）
- 8 条 12h 反馈全部回复闭环（#1346/#1329/#1256 功能已实现 · #1396/#1303/#1269 诊断+指引 · #1227/#1126 指向 v8.2.4 修复）
- main HEAD = 3647a70（jsDelivr 镜像永久移除 + 通道文档定案）；tag v8.2.7 树自含本版清单
