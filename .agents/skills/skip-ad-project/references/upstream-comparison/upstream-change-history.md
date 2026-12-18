# 上游变更历史与检查记录（upstream-change-history.md）

> **定位**：GKD 上游（github.com/gkd-kit/gkd，默认分支 main）的演进追踪日志。每次维护会话执行一次 SHA 检查（至少每月一次），结果记入本文件；有新提交时按 `../gkd-snapshot/UPSTREAM-METADATA.md` §五规约处理。
> **基准**：`301e7e0a2aeb6ede954dcb93dbf53e56ae45a57d`（v1.13.2，2026-11-13）。**基准之后的每个新 commit 都是 D 类差异（上游已改未同步）候选。**

---

## 一、检查日志（追加制，新条目放最上）

| 检查日期 | 上游 main HEAD | 相对基准 | 处理 | 检查人/方式 |
|---|---|---|---|---|
| 2026-12-18 | `301e7e0a2aeb6ede954dcb93dbf53e56ae45a57d` | **零新提交**（= 基准；最后推送 2026-11-13T07:36:02Z，此后 35 天无提交） | 无需同步；建立固定快照（`../gkd-snapshot/`，1196 文件 SHA-256 全量校验通过） | 审计会话；GitHub API `GET /repos/gkd-kit/gkd/commits/main` + 本地浅克隆双确认 |

## 二、检查操作（一分钟，会话内手动执行——CLAUDE.md §七禁止定时任务）

```bash
# 方式一：API 查询（推荐）
curl -s https://api.github.com/repos/gkd-kit/gkd/commits/main | grep -m1 '"sha"'
# 期望（无更新时）：301e7e0a2aeb6ede954dcb93dbf53e56ae45a57d

# 方式二：本地克隆核对（已有快照时零成本）
git ls-remote https://github.com/gkd-kit/gkd.git refs/heads/main
```

SHA ≠ 基准 → 触发上游变化处理流程（第三节）。

## 三、发现上游更新后的处理流程

1. **拉取新版**：`git clone --depth 1 --single-branch https://github.com/gkd-kit/gkd.git /tmp/gkd-snap-new`（不动快照本体）。
2. **生成差异报告**：`diff -r --exclude=.git /tmp/gkd-snap-new <快照目录>`，输出存 `reports/upstream-diff-<日期>.md`（含每文件变更摘要）。
3. **模块分类**：将变更文件归入 module-mapping.md §一的域（matching / subscription / selector / db / android 壳 / 文档 / 其他）。
4. **影响评估（判据序）**：matching 引擎域修复 > 订阅解析兼容性修复 > selector 修复 > 其他。逐项回答：该文件 Skip-Ad 是否已改（查 module-mapping §三）？改动是否触及 Skip-Ad 已知痛点（查 CLAUDE.md/recurring-problems）？
5. **同步决策**：
   - 文件在暂不合并清单（UPSTREAM-METADATA §四，12 文件）→ **人工三方合并评审**，逐 hunk 决定；
   - 文件未改（A 类）→ 可直接引入，但必须过完整测试面（SKILL.md §十）+ matchingRegression（涉及时序/调度语义时）；
   - 无关紧要（文档/上游自身 CI）→ 记录即可。
6. **执行同步（获用户批准后）**：改 `skip-ad-v8/` 对应文件 → 跑测试 → 更新快照（全量替换 + 重新生成 SHA256SUMS.txt）→ 更新 UPSTREAM-METADATA §一/§二 → 在本文件追加条目 → module-mapping.md 重跑 diff 更新分类。
7. **禁止**：未走 1–5 直接覆盖 `skip-ad-v8/` 源码；自动化脚本执行同步；跳过差异报告。

## 四、已知上游演进画像（截至 2026-12-18）

- 上游处于成熟维护期（v1.13.x 节奏），基线后 35 天零提交；月检成本约一分钟。
- 历史参考：Skip-Ad 基线 v1.13.2 是上游最后一个 release；README 三处声明基线为 1.13.2。
- 若上游长期（>6 个月）无动静，本机制降级为"每次大版本发布前检查一次"，但**不得删除快照**（对照价值与基线无关）。
