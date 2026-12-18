# v2.1.47 正式发布报告（RELEASE REPORT）

> 发布完成时间：2026-12-18（UTC）· 发布执行依据：skip-ad-project skill §5.4-§5.7 + 任务书八节
> 证据档：docs/release-evidence-v2147.md（本报告为顶层汇总）

## 1. 版本

- 原版本：v2.1.46 · versionCode 97800（2026-12-18 发布）
- 新版本：**v2.1.47 · versionCode 97900**（订阅删除入口·孤儿订阅自救版）

## 2. 本次发布包含的提交

| 提交 | 内容 |
|---|---|
| 3aa139e | #2913 订阅删除入口全链（保护裁决/删除链/快照同步/桥/H5 按钮） |
| 892c47f | 上游误触组治理自愈（#3075）+ 本地单向门补全 + 开屏文案纠偏 |
| f5e1b42 | 漏网种子行/更新失败日志带源地址（诊断增强） |
| b61f550 / 24b809b | fb200 治理报告 + #2913 修复轮报告与答复脚本 |
| bc9f84e | 版本三件套 2.1.47/97900 + CHANGELOG |
| 99d716e | dist 四闸产物归档（tag v2.1.47 指向） |
| c45b6f5 | CI update-manifest 工作流自动清单 |
| 98cb334 | README 版本三件/下载表/SHA-256 |
| 44a90d6 | kilo 兜底源同步脚本（kilo 仓 c1edd08 已同步 2.1.47 清单） |

## 3. 编译/测试/构建真实结果

- Android SDK 37.0 + build-tools 37.0.0 沙箱实装（会话内完成，licenses 全接受）
- androidMain `compileGkdReleaseKotlin`：**BUILD SUCCESSFUL**（低内存配方；默认配方 Compose 编译器 OOM 已定位并绕开）
- 订阅域 jvmTest：**21 类 159/159 全绿**（含 2 个删除链路新用例）
- 正式构建 `release-build.sh`：**四闸全过**（干净树/精确 tag/官方签名注入/产物三验证）
- check-appjs ✓ · check-version-record --expect-version 2.1.47 ✓ · secret-scan ✓ · update_manifest 九重闸 exit 0
- test_update_manifest.py 3 败 = 历史预存基线（v2.1.46 发布提交同 3 败，实证在案；零新增）

## 4. APK 产物

- 文件：`adshield-v2.1.47.apk` · **4,322,537 bytes**
- SHA-256：`f0c54ecacba6977480e6d2f999dd2c338c03e814134a6d1dcf46e5759dc1b387`
- 包名 com.zai.adshield · minSdk 26 · targetSdk 37
- 功能在包验证：dex 含 subsRemoveAsync 桥 + H5 含 data-sub-del 删除按钮/确认弹窗/防抖
- 下载地址（全通道）：https://github.com/xiaobaiba999/Skip-Ad/releases/download/v2.1.47/adshield-v2.1.47.apk （及 README 下载表 7 通道）

## 5. 签名证书比对

- v2.1.47 证书 SHA-256：`05ada6e3f7a4fc6bf77449611c24f51e1ef4caa0a91a5cdd02c4d877738e6f79`
- == 官方基线 == v2.1.46（历史比对逐字节一致）→ 覆盖安装兼容，授权与数据保留

## 6. GitHub Release 与 Tag

- Release：https://github.com/xiaobaiba999/Skip-Ad/releases/tag/v2.1.47 （#488204187 · make_latest · prerelease=False）
- Tag：v2.1.47 → 99d716e（dist 归档提交）
- 正文含行首 `versionCode: 97900` 元数据行（API 兜底解析依赖）✓

## 7. 分发渠道同步

| 渠道 | 状态 |
|---|---|
| GitHub Release + 资产 | ✓（资产回验字节一致） |
| cdn 孤儿分支（jsDelivr 三线 @cdn） | ✓ c422fa6（五通道抽检 SHA 全一致） |
| 更新清单 latest.json @main | ✓ 2.1.47/97900（jsDelivr cdn/fastly 新鲜；gcore/testingcf 12h 缓存窗自然过期） |
| kilo 兜底源 | ✓ 已同步（c1edd08） |
| extras 分支 | 无新答复，维持 74b8272（未破坏） |
| **Gitee 镜像（Release 附件 + raw@cdn）** | **BLOCKED**——沙箱无 ~/.gitee-token；恢复后按 push-gitee-mirror 流程补推（清单其余 5 道全部就绪，用户更新不受阻） |

## 8. 真机验证与覆盖升级验证

- **真机验证 BLOCKED**（沙箱无真机/模拟器）——删除确认弹窗、删除入口渲染、页面刷新、重启恢复未做真机实测；自动化已覆盖：保护裁决矩阵（667/本地不可删、86/233 可删）、幂等、JSON removable 三态（jvmTest 159 用例）
- 覆盖升级验证（静态链）：签名一致 + versionCode 单调 + 无 schema 变更 + APK 同包名——升级链完整；实际覆盖安装待真机/用户反馈

## 9. 发布后更新链验证

- 清单 @main → 2.1.47/97900 ✓；升级判定模拟：v2.1.46(97800)/v2.1.45(97700)/v7.15.14(86400) 全部正确触发更新提示
- 下载通道五道实测 SHA 一致 ✓
- #2913 用户路径：升级后 功能 → 规则 → 订阅规则分类 → 订阅卡片「删除订阅」按钮（667/本地无此按钮=保护生效；86/233 有按钮可删）

## 10. 未完成事项、风险与回滚

- 未完成：Gitee 双通道（凭据缺失）；真机验证（环境缺失）；gcore/testingcf 清单缓存 12h 窗（自然过期）；tag 树清单为上一版（与 v2.1.46 同形态，无卡死风险——下版按正确时序改进）
- 风险：删除功能未经真机实测（自动化覆盖核心逻辑；如遇反馈按 §5.7 闭环处理）
- 回滚：Release 置 prerelease + 清单字节级恢复 + README 切直链（versionCode 97800<97900 满足客户端不降级守卫）；代码 revert 3aa139e/892c47f 独立可回退
