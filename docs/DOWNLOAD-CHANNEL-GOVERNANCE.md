# 下载通道治理永久档案

> 定案：2026-12-22 · 用户指令「国内不开vpn就无法正常下载，一直中断，彻底解决，并永久记录」
> 本文档与 CLAUDE.md §一永久记录条目互为索引；执行机制已代码化（update_manifest.py gitee_mirrors_ready）。

## 事故档案：v2.1.46–v2.1.48 大陆下载中断（三版未察觉）

| 项 | 内容 |
|---|---|
| 用户现象 | 国内不开 VPN 无法正常下载，一直中断 |
| 直接根因 | 清单镜像链前两道（Gitee Release 直链 + Gitee raw@cdn）连续三版 404——Gitee 镜像仓停在 v2.1.45，发布管道缺 `~/.gitee-token` 无法推送 |
| 放大机制 | 大陆用户每次下载先撞两道死道 → 实际流量全压 gh-proxy.com + jsDelivr（境外中转，高峰劣化/断流）→ 会话重试 2 次耗尽 → 落入 30s 连接看门狗单流循环 →「一直中断」 |
| 未察觉原因 | 发布核验网络（沙箱可直连 GitHub）与用户网络（大陆）画像完全不同；404 通道在探测竞速中被静默降权，不报错 |

## 永久规则（五条，任何未来发布必须遵守）

1. **Gitee 通道进清单的前提 = Gitee 仓当版 APK 确认推到位**（Release 附件 + cdn 分支双推）。凭据缺失时 `update_manifest.py` 的 `gitee_mirrors_ready()` 自动把 Gitee 两道降至链尾——**绝不允许带着 404 占首道发布**。
2. **发布后核验必含 Gitee 通道实测**（Gitee Release 直链 + raw@cdn 各 curl 一次；200/206 才算就绪；404 如实记录）。
3. **凭据恢复后补推三步**：push-gitee-mirror.sh（cdn）→ create-gitee-release（附件）→ 重新生成清单（Gitee 自动回首位）。
4. **通道画像 2026-12-22 实测**：gh-proxy.com 3.2s/4.3MB ✓ · gcore@cdn 3.0s ✓ · ghproxy.net 慢+断流（不收录）· ghfast.top/gh.ddlc.top 死道（v2.1.44 已剪）。
5. **沙箱≠用户网络**：下载类改动的发布核验必须在清单的每个镜像 URL 上做真实 206/全量抽检，不能只测其一。

## v2.1.48 热修复（服务端立即生效）

- 清单通道序重排（同码同 SHA 仅 apkMirrors 变更——清单自愈语义）：
  `gh-proxy.com → gcore@cdn → testingcf@cdn → cdn.jsdelivr@cdn → gitee Release（链尾）→ gitee raw@cdn（链尾）`
- **对全部存量客户端立即生效**（v2.1.46/47/48 检查更新时拉取本清单即得新序）
- 客户端 v2.1.49 起：会话重试 2→3 次、退避 1.2s→0.8s（随下版 APK）
