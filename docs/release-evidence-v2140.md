# v2.1.40 发布证据归档（2026-12-15）

## 构建四闸（release-build.sh 全绿）
- 闸1 干净树 ✓ · 闸2 HEAD==tag v2.1.40 ✓ · 闸3 官方 keystore ✓ · 闸4 产物三验证 ✓
- versionName=2.1.40（无后缀）· versionCode=97200（>97100）· 官方证书 SHA-256 `05ada6e3…738e6f79` ✓
- 独立验签（apk_cert.py）：v2 `05ada6e3f7a4fc6bf77449611c24f51e1ef4caa0a91a5cdd02c4d877738e6f79` ✓
- 产物 `dist/adshield-v2.1.40.apk` · 3,863,344 bytes · SHA-256 `040dbd936857bbb1027994e977eebddc9d9d2f067b423f22a5426cfb32768457`（实算复核一致）

## 针对性测试（jvmTest 24/24 全绿）
- SnapshotRulePicksTest 8/8（含 v2.1.40 图标候选 4 新用例：形态闸五连/vid 去重/殿后排序/无标识不推）
- SnapshotTreeRenderTest 3/3（树形态/子节点上限+more 标记/不可见跳过）
- VendorSplashRulesTest 13/13（含 v8 契约：云马校园六档 + 拼多多安全版绝无 back 断言 + RULES_VERSION=8）

## GitHub Release
- Release ID 482312414 · tag v2.1.40（force 移位至 011aad3a 发布树终提交）· asset 881796520
- Actions update-manifest 自动提交 1036f7a3（latest.json 权威版——rebase 采纳）

## 五通道抽检（Range 206/302）
| 通道 | 状态 |
|---|---|
| GitHub Releases | 302（重定向正常） |
| gh-proxy.com | 206 ✓ |
| ghfast.top | 206 ✓ |
| Gitee cdn raw | 302（重定向正常） |
| gcore jsDelivr @cdn | 206 ✓ |

## 推送拓扑
- GitHub main：1036f7a3 → 011aad3a（4 提交：v2.1.40 主树 + WebUiBridge 全限定 fix + build 配方 Metaspace 调优 + dist/双清单归档）
- tag v2.1.40：force 0d528d6b → 011aad3a（一次性推送铁律遵守）
- cdn 孤儿分支：78aa33cd → e95380fa（单文件模式·每版新文件名）
- Gitee 双分支：main 0d528d6b→011aad3a + cdn 78aa33cd→e95380fa

## 用户反馈回复
- #2804（拼多多 back 误触）：comment 7715618166（根因解释 + v2.1.40 治理方案 + 重开指引）
- #2808（Root/ADB 激活建议）：comment 7715621778（收录排期 + 图标钮增强替代路径 + 统计窗口说明）
