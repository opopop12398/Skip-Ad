# v2.1.48 发布证据档（订阅镜像回退·多窗口快照版）

> 发布日期：2026-12-22（UTC）· 基线：origin/main 63d75c8（v2.1.47）直进——无测试分叉合入
> 构建：四闸全过（干净树/tag@HEAD/GKD_* 官方签名注入/产物三验证）

## 版本与提交
- v2.1.48 · versionCode 98000（97900+100 单调递增）
- 修复提交 1146626（4 项修复 + 2 测试类）· dist 92cadc7/07449dc（SHA-256 df1b35ea）· 答复脚本 c36b2d1 · 清单/README 8c85668 · kilo f3b72ce
- 远端 main = tag v2.1.48 = f3b72ce（已核验）

## 产物
- dist/adshield-v2.1.48.apk · 4,324,281 bytes · SHA-256 df1b35ea36bbb22d766f700a0db6d67b264d741946fe2ab6cda57967ae500000
- 包名 com.zai.adshield · minSdk 26 · 证书 SHA-256 05ada6e3…8e6f79 == 官方基线 == 历史全部正式版

## 测试
- 订阅+数据+record+快照域 33 类 232/232 全绿（含镜像回退契约 3 + 多窗口 2 新用例）
- androidMain 编译 BUILD SUCCESSFUL · check-appjs ✓ · check-version-record --expect-version 2.1.48 ✓（发布完成态）· secret-scan ✓
- 订阅同步真实网络验证：jsDelivr 三域拉取 v668 全部成功（1,320,121 bytes 字节一致）
- 真机 BLOCKED（沙箱）

## 反馈闭环（近 5 天 445 条 Issue 扫描）
- 14 条未答复意见反馈全部针对性答复（14/14 HTTP 201）：#3394 修复通报 / 朋友圈+微信功能类 4 条快照引导（v13 规则在评估但新版微信结构不命中——规则内容缺口需快照）/ 快照截图不显示 2 条（FLAG_SECURE 系统级限制，文字清单可用）/ 误触 3 条止血+快照 / 规则缺口 4 条快照引导
- gen-replies-json 再生成（152 设备文件 · 244 含官方回复）→ extras 推送 0f34c64（fonts 字节一致）

## 发布后核验
- Release #492379127（make_latest · 资产 uploaded · 回验 SHA 一致）
- 四下载通道抽检 SHA-256 全一致（GitHub Release/gh-proxy/gcore@cdn/testingcf@cdn）
- 清单 @main：jsDelivr cdn/fastly 域已新鲜 2.1.48/98000（gcore/testingcf 12h 缓存窗自然过期——客户端多源合流不受阻）
- kilo 兜底源全域已同步 2.1.48（772920a）
- 升级判定：97900/97700/86400 全部触发更新提示 · 签名一致覆盖安装授权保留
- cdn 孤儿分支已推送 v2.1.48 APK

## Gitee 侧
- BLOCKED（沙箱无 ~/.gitee-token）：Gitee Release 附件与 raw@cdn 两镜像未更新。凭据恢复后执行 Gitee Release 创建 + cdn 分支推送即可（其余 4 道镜像全部就绪，用户更新不受阻）
