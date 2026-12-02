# Skip-Ad Issue Record Schema（v2）

> v8.2.7 起生效（2026-12-02，用户指令「让日志和反馈规范化、条例化、隔离化，
> 像数据库那样存取数据」）。本文件是 Issue 记录格式的**唯一权威规范**——
> 客户端写入（`FeedbackRecord.kt`）与 ETL 读取（`scripts/parse-feedback-reports.mjs`）
> 都以本文件为准；改字段必须双端同步 + 升 schema 号。

## 1. 设计原则（参照成熟实践）

| 原则 | 参照 | 落地 |
|---|---|---|
| 机器可读元数据块 | Sentry / Bugsnag 的 GitHub 集成（Issue 顶部 HTML 注释 JSON） | 记录头（§2）——ETL 零 Markdown 启发式 |
| 稳定字段名 + 固定段落 | GitHub Issue 模板 front-matter | 固定键序 + §0-6 恒定节序 |
| 数据库行语义 | DB row / 事务日志 | 每设备一 Issue = 一行；记录头 = 行身份；批次历史 = append-only 事务日志（容量 12） |
| 流隔离 | 类型白名单 | type ∈ { engine-log, feedback }；通知类**永不建 Issue**（§6 铁律） |

## 2. 机器区：记录头（正文第一行）

HTML 注释内单行 JSON——GitHub 页面渲染不可见，ETL 正则直读：

```
<!-- skip-ad-record:{"schema":2,"type":"engine-log","device":"9fffccf2","model":"Redmi 24069RA21C","android":"14","sdk":34,"ver":"8.2.7","code":89270,"ch":"72小时自动","at":"2026-12-02T06:00:00Z"} -->
```

### 字段表（键序恒定，追加字段只能放 `extra` 位之后）

| 键 | 类型 | 说明 |
|---|---|---|
| `schema` | int | 恒为 `2`；不匹配即忽略整个头（ETL 回落启发式） |
| `type` | string | `engine-log`（引擎日志）/ `feedback`（意见反馈）——隔离白名单 |
| `device` | string | 短设备号（UUID 前 8 位十六进制）——**主键**（同设备自动日志归并同一 Issue） |
| `model` | string | 厂商 + 型号（如 `Redmi 24069RA21C`） |
| `android` | string | Android 大版本（如 `14`） |
| `sdk` | int | SDK Int |
| `ver` | string | 应用版本名（如 `8.2.7`，无 v 前缀） |
| `code` | int | versionCode |
| `ch` | string | 通道：`72小时自动` / `手动上传` / `意见反馈` |
| `at` | string | 本批次时刻（UTC ISO-8601，秒精度） |
| *(extra)* | string | 通道专属键追加在 `ch` 与 `at` 之间：feedback 带 `fbType`（反馈类型）、可选 `app`（相关应用包名） |

## 3. 人类区：条例化分节

### 3.1 engine-log（自动通道，每设备一 Issue，PATCH 归并）

```
§0 批次历史（本设备上传事务日志，最近 N 次）   ← 表格：时间 | 版本 | 动作 | 确认消失 | 未命中 | 失败
§1 基本环境                                    ← 应用/设备/引擎状态/通道
§2 最新触发记录（≤30 条）                      ← 每条带结果徽标（eventId 关联）
§3 详细执行记录（≤120 条）                     ← 时间正序全量
§4 异常与失败                                  ← 警告/错误级 + 崩溃堆栈
§5 统计摘要                                    ← 四元计数 + 失败原因链 + 触发榜
§6 日志说明                                    ← 口径与脱敏声明
```

手动上传（每次新建 Issue）：记录头 + §1-6（无 §0——无归并语义）。

### 3.2 feedback

```
机器区记录头（type=feedback，含 fbType/app extra 键）
## 用户反馈（类型/标题）
## 问题描述
## 环境上下文（自动附加）
## 诊断日志（仅用户明确勾选时附加）
```

## 4. 事务日志（§0 批次历史）语义

- **append-only**：每次成功上传追加一行（时间/版本/四元计数）；PATCH 整体重写正文为最新行状态 + 完整历史。
- **容量上限 12**（`FeedbackRecord.HISTORY_CAP`）：最老行自然淘汰，Issue 正文长度恒有界。
- **只记成功批次**：上传失败不落历史（事务回滚语义）。
- 计数口径与 §5 同源（触发≠跳过，§三 铁律）。

## 5. ETL 读取规约

- `scripts/parse-feedback-reports.mjs` → `parseRecordHeader(body)`：
  - 正则 `<!--\s*skip-ad-record:\s*(\{[^>]*?\})\s*-->` → JSON.parse → schema==2 校验；
  - 头存在时：`ver`/`model`/`android`/`sdk`/`ch`（通道归一 manual/72h_auto）**优先**于标题/正文启发式；
  - 头缺失或解析失败：回落旧启发式（历史 Issue 兼容——诚实统计：不编造，回落原口径）。

## 6. 铁律（违反即事故级）

1. **通知类信息永不建 Issue**：v8.2.0~8.2.6 [新版本通知] 通道「每设备×每版本一条」
   12h 实测 100 条垃圾 Issue（占当期 35%）——v8.2.7 永久移除。Issue 流只承载
   engine-log / feedback 两类**记录**；通知走 App 内 UI/通知栏。
2. **schema 键序与字段名一经发布不可变更**：ETL 按键读取；新增字段只能追加，
   语义变更必须升 schema 号并同步本文档 + ETL + FeedbackRecord.kt 三处。
3. **type 白名单**：新增记录类型必须先扩本规范再写客户端。
4. **每设备一 Issue（自动通道）**：归并 PATCH 语义不变——新建即倒退回 v8.1.3 洪水。
