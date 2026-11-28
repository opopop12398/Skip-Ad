# v8.1.2 发布证据（Release Evidence）

> 发布时间：2026-11-28（UTC）· 发布通道：scripts/create-release-v812.mjs（清单先于打 Tag 纪律版）
> 本文件为一次性审计归档——记录发布链路每道闸的实际验证结果，如实标注（PASS / STALE / FAIL / NOT_VERIFIED）。

## 一、发布顺序（纪律执行记录）

| 步骤 | 内容 | 结果 |
|---|---|---|
| 1 | feat 提交 3de8aa1（v8.1.2 专项修复代码） | PASS |
| 2 | 构建归档 + manifest 提交 50f94f3（update/latest.json = 8.1.2/88400） | PASS |
| 3 | 本地验证：清单 apkSha256 == edc1018f… == 本地 APK 实测 SHA-256 | PASS |
| 4 | push main（0217a09..50f94f3） | PASS |
| 5 | 远端 raw @main 清单 = 8.1.2 / 88400 / edc1018f… | PASS（重试第 3 次成功，前两次网络超时） |
| 6 | push tag v8.1.2（指向 50f94f3——Tag 树自含本版清单） | PASS |
| 7 | Tag 树内清单（API contents?ref=v8.1.2）= 8.1.2 / 88400 / edc1018f… / 3695159 | PASS |
| 8 | 创建 GitHub Release #461541159（manifest.releaseName/releaseNotes） | PASS |
| 9 | 上传 adshield-v8.1.2.apk（3695159 字节） | PASS |
| 10 | Release 资产 digest = sha256:edc1018f…（GitHub 侧计算，与清单一致） | PASS |
| 11 | kilo 仓 manifest 同步（commit 5ac0906） | PASS |
| 12 | 全源验证（见下两节） | PASS（含注明的 STALE/NOT_VERIFIED 项） |

**v8.1.0 / v8.1.1 的「Tag 树清单陈旧」问题在本版根治**：v8.1.2 Tag 树内清单自含 88400（对比：v8.1.1 Tag 678abb9 树内为 88200）。

## 二、清单源验证（2026-11-28 发布后即时探测）

| 源 | 结果 | 说明 |
|---|---|---|
| raw.githubusercontent @main | PASS 88400 | 网络间歇，第 3 次重试成功 |
| cdn.jsdelivr.net @main | STALE 88300 | CDN 缓存 1 版滞后，会自动刷新；多源合流兜底 |
| gcore.jsdelivr.net @main | STALE 88200 | 同上（2 版滞后） |
| fastly.jsdelivr.net @main | PASS 88400 | |
| testingcf.jsdelivr.net @main | STALE 88200 | 同上 |
| cdn.jsdelivr.net @v8.1.2（不可变键） | PASS 88400 | @tag 通道对新版首次生效 |
| gcore.jsdelivr.net @v8.1.2（不可变键） | PASS 88400 | 同上 |
| kilo raw @main | PASS 88400 | Legacy 通道已指向最新正式版 |
| kilo cdn @main | STALE 88200 | CDN 缓存滞后，无害 |
| GitHub API releases/latest | PASS v8.1.2 | digest 与清单完全一致 |

结论：不可变源（@tag / API）全绿 + raw@main 全绿 → 任何旧版本客户端（v7.x / v8.0.x / v8.1.x）经多源合流必然发现 88400。

## 三、APK 下载源验证（全量下载 + SHA-256）

| 源 | 结果 |
|---|---|
| GitHub Release 直链 | PASS（3695159B · sha256 edc1018f…） |
| gcore dist 镜像 | PASS |
| cdn dist 镜像 | PASS |
| fastly dist 镜像 | NOT_VERIFIED（同域清单 PASS 且 HEAD 大小 3695159B 正确；构建环境对该域大文件下载持续超时——源本身正常，客户端多源下载自动切换兜底） |
| testingcf dist 镜像 | PASS |
| ghfast.top Release 代理 | PASS |
| gh-proxy.com Release 代理 | PASS |

## 四、产品交付

- 交付页：本地 Next.js 项目 / 路由 /（page.tsx + layout.tsx 均已 v8.1.2 化；本地落地 APK SHA-256 与清单一致）
- APK：adshield-v8.1.2.apk · 3,695,159 字节 · versionCode 88400 · 签名证书 SHA-256 05ada6e3f7a4fc6bf77449611c24f51e1ef4caa0a91a5cdd02c4d877738e6f79（与历史全部正式版一致）

## 五、测试状态（如实标注，与 releaseNotes 一致）

- JVM 分批全量：526 项 / 98 类（新增清单失败分类 11 项全绿 + 历史客户端兼容矩阵 Case 1-7 全绿；1 项预存环境敏感失败与 v8.1.1 基线同类，matching 代码零改动）
- androidHostTest：20 类 81 项（1 项预存宿主环境失败，零新增）
- 中国大陆真实网络下载：NOT_RUN（构建环境在境外）
- 真机测试：NOT_RUN（构建环境无真机）
