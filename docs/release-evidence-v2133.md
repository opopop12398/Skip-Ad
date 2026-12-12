# v2.1.33 发布证据归档（2026-12-12）

> 发布形态：v2.1.32（96300）→ v2.1.33（96400）· 官方签名 · 全量推送
> 本版 = v2.1.33-test 线（白底根治/滚轮选择器/日出日落刷新/图标黑边/toast 冲突）+ 本轮（彩蛋移除/#2622 缺角/交互丝滑包）

## 一、构建证据（release-build.sh 四闸）

```
✓ 闸1：工作树干净
✓ 闸2：HEAD == tag v2.1.33（versionNameSuffix=null）
✓ 闸3：keystore 在位，注入 GKD_* 四属性
BUILD SUCCESSFUL in 6m 15s
✓ 闸4：versionName=2.1.33（无后缀）· versionCode=96400（>96300）· 官方证书 ✓
✓ 产物：dist/adshield-v2.1.33.apk · 3768192 bytes
✓ SHA-256：4379044763ca9c62ef3f8bce6d3791dc0a9933893029c961b0f8b5d6891fc2f7
```

- 构建入口：`scripts/release-build.sh 2.1.33`（CLAUDE.md §5.1 唯一入口，v2.1.31 事故机制化铁律）
- 签名证书 SHA-256：`05ada6e3f7a4fc6bf77449611c24f51e1ef4caa0a91a5cdd02c4d877738e6f79`（官方基线，与历史全部正式版一致）
- tag 时序遵循 §5.5.5：本地 tag@fix 提交（8378a30）→ 构建 → 发布树提交 → tag 移位至最终提交 → 一次性 push main + tag

## 二、针对性测试证据（用户指令「进行针对性测试再发布」，改动域 = 纯前端资产）

| 测试面 | 结果 |
| --- | --- |
| E2E agent-browser（静态服务 + 移动视口 412×915） | 页面零错误零警告；页面/控制台 errors 双零 |
| 彩蛋移除验证 | `.about-card/.about-mascot/#about-mascot/#about-ver` DOM 引用 = 0；`.links-card .link-row` = 2（GitHub/Gitee 文案完整） |
| #2621 白底回归三断言 | 开关点击后 html.kb=false · 滚动后 html.kb=false · data-glass=on + backdrop-filter 在场 ✓ |
| #2622 三层修复计算值 | `.sa-groups .cr-item` borderRadius=0px · overflow=visible · 父 padding-top=9px；对照普通 `.cr-item` 14px 保持（滑动删除裁切不受影响）✓ |
| stagger 动画 | `.page.active > .card` animationName=cardIn · 第 2 卡 delay=0.04s ✓ |
| toast 动画 | toast 函数在位 · 节点 transform=translateX(-50%) translateY(0px)（上滑进场完成态）✓ |
| 深色模式 | data-theme=dark · --lg-c1d 生效 · 卡面渐变 backgroundImage=rgba(24,35,29,.62) 系 ✓ |
| VLM 目检（截图双轮） | 链接卡完整两行 · 吉祥物品牌大卡已移除 · 文字无缺角无破损（第一轮「弹窗遮挡/截断」疑点复检为测试 Toast 残留 + 视口未滚到底，非缺陷）|
| check-version-record.py --expect-version 2.1.33 | 三方一致性通过（build / app.js / CURRENT_RELEASE · 96400）|
| test_update_manifest.py | 58/58 OK |
| secret-scan.sh | 零泄漏全过 |
| jvmTest :gkd-app:jvmTest network.* | 107 用例 0 失败（低内存配方 -Xmx1300m）|
| jvmTest ui.* + font.* | 49 用例 0 失败 |
| node --check app.js | 语法通过 |

## 三、发布树清单

- dist 轮换：+`adshield-v2.1.33.apk`（近 4 版 = 2.1.28/2.1.30/2.1.32/2.1.33，无删除项）
- 清单三处：`update/latest.json` + `skip-ad-v8/update/latest.json` + `dist/latest.json`（versionName 2.1.33 · versionCode 96400 · apkSha256 43790447… · 7 镜像 + 官方 apkUrl 殿后）
- README：badge + 当前版本段 + 下载表 8 通道 + SHA-256 + 升级行 + 版本历史 v2.1.33 节（含 v2.1.30 链接文本笔误修正）
- CHANGELOG：v2.1.33 节置顶
- Release 正文：versionCode: 96400 行首元数据行 ✓

## 四、发布后核验（六通道抽检，2026-12-12T12:00Z）

| 通道 | 结果 |
| --- | --- |
| GitHub Release 主源（API digest 核验） | ✓ digest=sha256:43790447… · 3768192 bytes · releases/latest=v2.1.33 |
| Gitee raw @cdn | ✓ 3768192 bytes SHA 一致 |
| gh-proxy.com | ✓ 3768192 bytes SHA 一致（转发官方 Release 字节 = 主源等价核验） |
| ghfast.top | ✓ 3768192 bytes SHA 一致 |
| gh.ddlc.top | 高峰 429 限流（已知形态，客户端停滞闸/记分卡结构性免疫；上版同源记录） |
| gcore.jsdelivr @cdn | ✓ 3768192 bytes SHA 一致 |
| cdn.jsdelivr @cdn | ✓ 3768192 bytes SHA 一致 |
| jsDelivr @tag 清单链（客户端探测链） | ✓ v2.1.33/96400 |

沙箱到 GitHub 直连超时（git push 同形态，环境性）——主源字节正确性由 ①asset 上传 digest match=true ②GitHub API digest 复核 ③gh-proxy/ghfast 代理转发字节 SHA 一致 三重闭环。

## 五、反馈答复（CLAUDE.md §六.9 纪律，2026-12-12 完成）

- ✓ #2621（液态玻璃失效/白底）：根因（kbAnyInputFocused 误判非文本控件）+ 修复说明 + v2.1.33 升级指引——已答复（HTTP 201）
- ✓ #2622（订阅规则展开首字缺角）：根因（列表行继承 14px 圆角裁切）+ 三层修复说明 + v2.1.33 升级指引——已答复（HTTP 201）
