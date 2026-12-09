# v2.1.25 发布证据链（召回修复 + 提速降耗 + 同步按钮重设计）

> 发布时刻：2026-12-09 04:53 UTC · tag v2.1.25 → 5b44c76（Git Data API 单提交，树=本地 5e33c8c）· Release 474699739

## 一、召回链（v2.1.24）

| 步骤 | 证据 |
| --- | --- |
| Release 删除 | DELETE /releases/474665764 → 204 |
| tag 删除 | DELETE /git/refs/tags/v2.1.24 → 204 |
| 主清单回退自愈 | v2.1.23（91800·SHA b6b57965）+ apkUrl + apkMirrors 七通道补全（update_manifest.py 再生，Gitee/GitHub main 双端 + API 验证） |
| cdn 双分支补齐 | GitHub @cdn d3f2715→(v2.1.23)→40139af(v2.1.25)；Gitee @cdn c86561b→e771e81（探活 200+Range） |

## 二、同码闸修复三路径本地实测（scripts/update_manifest.py 新语义）

| 场景 | 期望 | 实测 |
| --- | --- | --- |
| 同码同 APK + 缺陷清单（apkUrl 空/无镜像） | exit 0 自愈再生 | ✅ 7 通道补全，Gitee 首道 |
| 同码同 APK + 完整清单 | exit 3 幂等 SKIP | ✅ |
| 同码不同 APK（SHA 不符） | exit 4 复用拒绝 | ✅ |

## 三、构建与七链一致性

- APK adshield-v2.1.25.apk · 3,723,268 字节 · SHA-256 `e3e54ab509399db6d1f70b10732e1725bfe68485a2f0e78e18370194b87b5d4c`
- 签名：v2 `05ada6e3f7a4fc6b…86f79`（==历史全部正式版）· versionName 2.1.25 无后缀（tag exact-match）· versionCode 92000（抬码 23500→92000）
- 七链：APK == build.gradle == app.js CURRENT_RELEASE == appVer/appCode 回落 == manifest 双处 == Release 正文 versionCode 行 == README/CHANGELOG（check-version-record 发布完成态全绿）
- 测试：test_update_manifest 58/58（含新增自愈用例）· check-version-sync · check-appjs · check-release-readiness F 闸（/user 200 · push=true · 内置令牌活）· E2E agent-browser（按钮样式 computed + 点击回退 toast + 脏检查两拍零写入 + syncing 旋转 + 深色变体 + 零页面错误）· VLM 视觉评审（渐变/图标/对比度/对齐/主题一致）

## 四、发布时序（铁律执行）

1. cdn 先行：GitHub @cdn 40139af + Gitee @cdn e771e81（探活 200）
2. main 后行：Git Data API → 5b44c76（github.com git 端口封锁期；二进制 blob base64 + 删除文件 sha:null）
3. Release 474699739（target_commitish=5b44c76 → tag 树自含清单）+ APK 资产（digest sha256:e3e54ab5… == 本地）
4. **工作流 #95：SUCCESS**（幂等 SKIP 路径——「versionCode 92000 清单已在库（APK 同源且渠道面完整，幂等）」；四连败 #91-94 终结）

## 五、六通道抽检（发清单后）

| 通道 | 结果 |
| --- | --- |
| GitHub Release 资产 | digest e3e54ab5 ✅ |
| Gitee raw @cdn APK | 全量下载 SHA 全等 ✅ |
| Gitee raw main 清单 | v2.1.25/92000/7 通道 ✅ |
| gh-proxy.com | 206 Range 64KB ✅ |
| ghfast.top | 206 Range 64KB ✅ |
| gh.ddlc.top | 429（临时限流，服务在线）⚠️ 备线容错 |
| jsDelivr @cdn（gcore） | purge 200 + 206 Range ✅（testingcf/cdn purge 200） |
| jsDelivr @main 清单 | purge 200 ✅ |
| GitHub main 清单（API） | v2.1.25/92000/7 通道 ✅ |
| @v2.1.25 tag 树清单 | v2.1.25/92000 ✅（七链一致） |
| 大字体代理通道（继承面） | gh-proxy/ghfast × 文楷 Lite/汇文明朝体首兆 206 ✅ |

## 六、反馈面

- #2391（vivo V2417A「后台占用再小一点」）→ 已回复 7540833850（v2.1.25 轮询脏检查正对其诉求）
- #2377/#2375/#2370 已在上轮回复；12h 引擎日志抽检（#2392/#2389）零错误零失败，例行分诊无需答复

## 七、遗留与后续

- github.com git 端口恢复后：`git fetch origin && git reset --hard origin/main`（本地/远端树等价，SHA 谱系对齐）
- gh.ddlc.top 429 为临时限流；客户端记分卡天然容错，下轮发布前探活复核
