versionCode: 91900

# 开屏卫士 v2.1.24 · 大字体下载通道修复

v2.1.23 发布核验时实锤的补充修复：**Gitee raw 匿名访问对超过 10MB 的文件要求登录**（403「large file require login」）——霞鹜文楷 Lite（13.9MB）与汇文明朝体·修正版（24.9MB）两款大字体在首选通道直接被拒，仅剩的 GitHub 直连兜底在大陆网络基本不可达。

## 修复

- **两款大字体下载失败**（霞鹜文楷 Lite / 汇文明朝体·修正版）：下载通道按体积分道——大字体改走 **gh-proxy / ghfast 代理链前置**（实测 206 断点续传全量可达）→ GitHub 直连 → Gitee 殿后
- 三款小字体（思源黑体 / 得意黑 / 霞鹜新晰黑，均 ≤10MB）**维持 Gitee 国内直连首道不变**（最快通道不动）
- 断点续传 / SHA-256 完整性校验语义零变化；字体清单与字节零变化（纯客户端通道序修复）

## 继承 v2.1.23 全部修复

- 字体下载全部失败修复（五款字体重新上线双通道）+ 新版本首次下载必失败双根因修复（健康通道误降权修正 + 6 秒自动重试轮）
- 字体示例预览文本 / 开屏提示免打扰 12→24 小时 / 开屏优先（关闭后立即弹版本提醒）
- 订阅「立即同步」按钮（#2363）/ 跳过提示「经典样式」开关（#2365）

## 下载

| 通道 | 链接 |
| --- | --- |
| **Gitee 镜像（大陆直连首选）** | https://gitee.com/zhao-zhao-lu123/skid-ad/raw/cdn/adshield-v2.1.24.apk |
| GitHub 直链 | https://github.com/xiaobaiba999/Skip-Ad/releases/download/v2.1.24/adshield-v2.1.24.apk |
| 加速镜像（大陆免 VPN） | https://gh-proxy.com/https://github.com/xiaobaiba999/Skip-Ad/releases/download/v2.1.24/adshield-v2.1.24.apk |
| CDN 通道 | https://gcore.jsdelivr.net/gh/xiaobaiba999/Skip-Ad@cdn/adshield-v2.1.24.apk |

- SHA-256：`447a07b6a0b85738b34b4aca9110b437f1f290541c71d0f3e8da578a17c30cdb`（3,721,312 字节）
- 任何在用版本（v7.x / v8.x / v2.1.x）**直接覆盖安装即升级**，签名证书与历史全部正式版一致；应用内下载八通道自动重试断点续传
