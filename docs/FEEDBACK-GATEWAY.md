# APK 反馈/日志网关（/api/v1 · 后端第一阶段）

> 本文档是「APK GitHub Token 完全脱离」专项第一阶段（服务端反馈网关）的
> 契约与部署文档。Android 侧迁移（第二/三阶段）另见文末灰度计划。
> 背景：docs/SECURITY.md R1-2026-11-29 —— 令牌自 v7.15.3 起以同源密文
> 内嵌于 APK 随每个公开发布版本分发，本轮起建后端中转链路。

## 一、目标架构（双链路迁移期）

```text
                ┌──────────────────────────┐
                │ GLM / 开发维护环境       │
                │ ~/.config/skip-ad/gh-token（维护凭据，仓库与 APK 之外） │
                └────────────┬─────────────┘
                             │ git push / Tag / Release
                             ▼
                         GitHub API
                             ▲
                             │ 专属服务凭据（仅 issues:write 细粒度 PAT）
                    ┌────────┴─────────────┐
┌──────────────┐    │ 本网关（仓库 src/ 的   │
│ Skip-Ad APK  │ ──►│ /api/v1/feedback      │──► xiaobaiba999/Skip-Ad
│ 零 GitHub 凭据│HTTPS│ /api/v1/log          │      Issues
└──────────────┘    │ /api/v1/status        │
                    └──────────────────────┘
```

两条凭据完全分离：

| 凭据 | 用途 | 存放位置 | 权限 |
| --- | --- | --- | --- |
| GLM 维护凭据 | git push / Tag / Release / API 管理 | `~/.config/skip-ad/gh-token` 或环境变量（仓库与 APK 之外） | classic PAT（现状） |
| 网关服务凭据 | 仅为用户创建反馈/日志 Issue | **部署环境 Secret：`SKIPAD_FEEDBACK_GH_TOKEN`** | **仅 issues:write 的 fine-grained PAT（生产硬要求）** |

红线（docs/SECURITY.md）：任何令牌形态不得进入 Git 仓库 / Android APK /
前端 JS / 构建产物；网关只读 `SKIPAD_FEEDBACK_GH_TOKEN` 环境变量，
没有任何代码级回退链。

## 二、API 契约（GATEWAY_VERSION=1）

### POST /api/v1/feedback —— 意见反馈

请求体（JSON，白名单 12 键，未知键一律 400）：

| 键 | 类型 | 必填 | 上限 | 说明 |
| --- | --- | --- | --- | --- |
| requestId | string(UUID v4) | 是 | 64 | 逻辑提交键——自动重试保持不变（幂等） |
| installId | string(UUID v4) | 是 | 64 | 匿名安装标识（首次安装生成，永不变更） |
| type | 枚举 | 是 | — | 功能建议/广告没跳过/跳过太慢/误触误跳/更新下载问题/界面问题/其他（与 v8 线 7 类一字不差） |
| title | string | 是 | 128 | 反馈标题（非空） |
| description | string | 否 | 4000 | 问题描述 |
| appPackage | string | 否 | 120 | 相关应用包名（Java 包名形态校验） |
| appVersion | string | 是 | 32 | 应用版本名（如 8.1.3） |
| versionCode | int | 是 | 1~99999999 | 应用版本号 |
| androidVersion | string | 否 | 32 | 系统 Android 版本 |
| deviceModel | string | 否 | 64 | 设备型号 |
| includeDiagnosticLogs | bool | 否 | — | 隐私闸：默认 false |
| diagnosticLogs | string | 条件 | 24000 | 仅 includeDiagnosticLogs=true 时可携带 |

响应（200）：

```json
{ "ok": true, "number": 123, "url": "https://github.com/...", "version": 1, "duplicate": false }
```

- `duplicate: true` —— 同 requestId 重复提交，返回原 Issue（不二建）。

### POST /api/v1/log —— 引擎日志（手动 + 8 小时自动）

请求体（白名单 10 键）：`requestId`（逻辑提交键）+ `batchId`（批次键，
客户端冻结批次重试复用同值——v7.9 中转契约原样继承）+ `installId` +
`channel`（manual/auto）+ `appVersion`/`versionCode`/`androidVersion`/
`deviceModel` + `signature`（可选 64 位 hex 报告内容签名）+ `body`
（1~24000 字，客户端预构建的 Markdown 报告）。

双幂等键：requestId 与 batchId 任一命中已接受请求 → 返回原 Issue。

### GET /api/v1/status —— 健康与观测（无秘密）

```json
{ "ok": true, "service": "skip-ad-feedback-gateway", "version": 1,
  "credentialMode": "dedicated", "daily": { "acceptedIssueCount": 3, "globalIssuesPerDay": 500, ... } }
```

`credentialMode: "unconfigured"` = 未注入 `SKIPAD_FEEDBACK_GH_TOKEN`（生产
部署前必须注入，否则全部转发请求 502 UPSTREAM_REJECTED）。

### 错误码（稳定契约，客户端按 code 分类）

| code | HTTP | 语义 | 客户端动作 |
| --- | --- | --- | --- |
| INVALID_REQUEST | 400 | 契约违规（含未知键/隐私闸） | 终态——修正后重发（换 requestId） |
| PAYLOAD_TOO_LARGE | 413 | 原始请求体 > 64KB | 终态 |
| IDEMPOTENCY_CONFLICT | 409 | 同幂等键变内容 | 终态——换新 requestId |
| REQUEST_IN_FLIGHT | 409 | 同键请求处理中 | 稍候重试（原键原内容） |
| RATE_LIMITED | 429 | 限流（含 retryAfterSec） | 按 retryAfterSec 退避 |
| UPSTREAM_UNAVAILABLE | 502 | 上游网络层失败/超时 | 携原 requestId/batchId 重试（绝不二建） |
| UPSTREAM_REJECTED | 502 | 上游业务拒绝（如 401/403/422） | 稍后重试（服务端已留痕可接管） |
| INTERNAL | 500 | 网关内部错误 | 携原键重试 |

## 三、服务端防线（反「匿名 POST 当 Issue 生成器」）

1. **大小限制**：原始请求体 64KB 硬上限（Content-Length + 实读双闸）；
   字段级上限（title 128 / description 4000 / body 24000 / 诊断 24000）。
2. **字段白名单**：未知键一律 400（契约从严，扩展走 GATEWAY_VERSION）。
3. **脱敏双层**：客户端第一层（沿用 Android 端 maskSensitive 四规则）；
   服务端第二层 `maskSensitiveServer`（四规则 + ghp_/github_pat_/
   Bearer/Authorization/Cookie 形态过滤——网关侧最后防线）。
   服务端身份证规则修正为真实 18 位（3+11+4；Android 端历史正则为
   3+12+4=19 位差一错误，真实 18 位永不命中——第二阶段 Android 修复项）。
4. **限流**（持久化于 GatewayRequest 表，跨重启；只数 accepted +
   upstream_failed 行——同键重试复用原行不消耗额度）：
   - feedback：每 installId 6/小时 + 15/日；每 IP 20/小时 + 60/日；
   - log：每 installId 4/10 分钟 + 8/日；每 IP 40/日；
   - 全局硬闸：accepted Issue 500/日（反垃圾 Issue 生成器）。
5. **幂等**：requestId/batchId 唯一约束 + payloadHash 一致性校验；
   同键同内容 → 原 Issue 复用；同键变内容 → 409 终态。
6. **匿名标识**：installId（客户端生成 UUID v4，无账号体系、无个人信息、
   不可直接关联用户身份——v7.9 契约复用）。
7. **隐私红线**（长期不变）：不上传手机号/账号密码/联系人/精确位置；
   诊断日志默认不带，用户勾选才附带；服务端二次脱敏兜底。

## 四、Issue 结构（与现网直发链兼容）

- 反馈标题：`[意见反馈][v{appVersion}] {type} · {title截40}（{device}）`
- 日志标题：`[引擎日志][v{appVersion}] {device}（手动上传|8小时自动）`
- 标签：`["用户反馈","APK网关"]` / `["引擎日志","APK网关"]`（422 时无标签降级）
- 正文：保留现网六节结构 + 尾部网关溯源行（「APK 不持有任何 GitHub 凭据」）

## 五、GitHub 转发口径

- 超时 20s/次（可经 SKIPAD_GH_TIMEOUT_MS 运维调整），瞬时网络故障重试
  ×2（600ms 间隔）——继承 v7.9.8 教训（上游建 Issue 尾延迟可超 15s）；
- HTTP 业务错误（401/403/422）不重试，如实分类透出；
- 客户端建议读超时 ≥ 45s（覆盖服务端最坏 2×20s+600ms）。

## 六、部署（仓库所有者执行）

1. 平台选择：任意可运行 Next.js（App Router）的环境（自有服务器/
   云主机均可）。**国内可达性是硬约束**——历史教训：v7.7~v7.14 的
   Cloudflare workers.dev 端点在国内网络 DNS 污染/TCP 阻断间歇超时，
   被用户实锤后 v7.15.0 回归直发（本网关立项的前提之一）。部署后必须
   以真实国内网络（移动/电信/联通）验证 HTTPS/DNS/TLS/超时。
2. 环境变量：
   - `SKIPAD_FEEDBACK_GH_TOKEN` —— **仅 issues:write 的 fine-grained PAT**
     （GitHub → Settings → Developer settings → Fine-grained tokens →
     Repository access 仅 xiaobaiba999/Skip-Ad → Permissions 仅
     Issues: Read and write）。绝不复用 GLM 维护凭据。
   - `DATABASE_URL` —— SQLite 文件路径。
3. 初始化：`bun install && bun x prisma generate && bun x prisma db push`。
4. 验收：`SKIPAD_FEEDBACK_GH_TOKEN=<令牌> bun scripts/verify-feedback-gateway.mjs`
   （15/15 PASS 基线；测试 Issue 自动注释关闭，保留历史）。

## 七、灰度迁移计划（Android 侧，后续阶段）

1. **第一阶段（本轮已完成）**：网关上线 + 全矩阵验证。Android 不切换。
2. **第二阶段**：v8 客户端加 API Client（先走网关，保留 GitHub 直发
   旧链路兜底）；新链路验证期旧链路不删（双链路）。
3. **第三阶段**：真机验证（手动反馈/手动日志/自动日志/24h/3 次成功/
   失败重试/断网容错）全 PASS 后发布带网关链路的版本。
4. **第四阶段**：观察期后移除 APK 内置 GitHub 令牌（APK 安全扫描：
   DEX/strings/resources/BuildConfig 全查 ghp_/github_pat_/Bearer）。
5. **第五阶段**：旧 repo PAT 由所有者手动撤销（撤销前须评估存量旧版
   APK 的反馈/日志功能影响——v7.x~v8.1.2 全部使用直发链）。

Android 侧产品语义保持不变：8 小时周期 + 成功才计时（24h 最多 3 次
成功自动上传）+ 息屏/服务停止不传 + 失败不消耗成功额度 + batchId
幂等防重复 Issue。

## 八、本轮验证记录（2026-11-29）

- 纯函数自测：8/8 PASS（脱敏四形态/凭据过滤/白名单 23 负例/哈希稳定/
  标题同构/正文溯源）。
- 端到端矩阵（最终定稿产物）：23/23 PASS（真实 Issue #223/#224 创建+
  匿名核实+注释关闭；黑洞上游真实超时 6669ms；真实 GitHub 401 拒绝路径；
  限流预置计数零 Issue 消耗；重启幂等持久化；数据完整性）。
- secret-scan 全绿（含新增文件入索引后复验）；ESLint 零告警。
- 测试 Issue #219~#224 已全部注释归档并关闭（保留历史，绝不删除）。
- 中国大陆真实网络验证：NOT_AVAILABLE（验证环境在境外；部署后由
  所有者以真实国内网络复验——第六节第 1 条）。
