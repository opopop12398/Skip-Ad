# 快照来源声明（README-SOURCE.md）

本目录（`gkd-snapshot/`）是 **GKD 上游源码的固定 commit 快照**，作为 Skip-Ad 项目 Skill 的离线参考资料，随本仓库分发。

## 来源信息

| 项 | 值 |
|---|---|
| 上游仓库 | https://github.com/gkd-kit/gkd |
| commit | `301e7e0a2aeb6ede954dcb93dbf53e56ae45a57d`（默认分支 main 的 HEAD） |
| 上游版本 | v1.13.2（commit message: "chore: prepare v1.13.2 release"，2026-11-13） |
| git tree hash | `19739a90b616f1fa37ab7662953238c3fa506fbc` |
| 获取日期 | 2026-12-18 |
| 获取方式 | `git clone --depth 1 --single-branch https://github.com/gkd-kit/gkd.git` 后复制工作区（排除 `.git` 目录） |
| 获取时磁盘占用 | 9.8 MB / 1196 文件（纯源码树，无构建产物） |

## 本地修改声明

**零修改**：除下列三个本地新增文件外，本目录全部内容与上游 `301e7e0a` 工作区**逐字节一致**（2026-12-18 经 `diff -r` 全量比对与 `sha256sum -c` 1196/1196 校验通过）。

本地新增文件（**非上游内容**，属 Skip-Ad Skill 维护资料）：

1. `UPSTREAM-METADATA.md` —— 上游版本记录与同步规约
2. `README-SOURCE.md` —— 本声明
3. `SHA256SUMS.txt` —— 全量完整性校验清单

## 许可证与版权

- 上游许可证为 **GPL-3.0**，全文见本目录 `LICENSE`（原样保留，未做任何改动）。
- 本快照属于对 GPL-3.0 源码的再分发：来源（仓库地址 + commit + 获取日期）与本声明即为此目的而设。
- Skip-Ad 项目本身同为 GPL-3.0（`skip-ad-v8/LICENSE` 与上游 LICENSE 逐字节一致，md5 `e49f4652534af377a713df3d9dec60cb`），在同一许可证下再分发不引入新的许可证冲突。
- 上游 `gkd-selector`、`gkd-app` 等各模块源码中的版权声明（文件头注释）原样保留。
- 本快照仅作参考对照用途，**不参与 Skip-Ad 的任何构建**；不得改变上游许可证、不得移除来源标注。

## 验证方法（任何人任何时间可复核）

```bash
# 方法一：SHA-256 清单校验（本目录内执行）
cd .agents/skills/skip-ad-project/references/gkd-snapshot
sha256sum -c SHA256SUMS.txt        # 期望：1196 行全部 OK

# 方法二：与上游重新克隆比对（需网络，约 1 分钟）
git clone --depth 1 --single-branch https://github.com/gkd-kit/gkd.git /tmp/gkd-verify
git -C /tmp/gkd-verify log -1 --format=%H   # 期望：301e7e0a2aeb6ede954dcb93dbf53e56ae45a57d
diff -r --exclude=.git --exclude=UPSTREAM-METADATA.md \
     --exclude=README-SOURCE.md --exclude=SHA256SUMS.txt \
     /tmp/gkd-verify .              # 期望：无任何输出
```

## 使用说明

- 诊断与修改 Skip-Ad 引擎域代码时的上游对照基准：用法见 `../../SKILL.md` §三.7 与 `../upstream-comparison/module-mapping.md`。
- 目录结构与上游一致（`gkd-app/`、`gkd-android/`、`gkd-selector/`、`gkd-db/`、`gkd-aidl/`、`gkd-hidden-api/`、`gkd-a11y-fixture/`、`docs/`、`AGENTS.md`…），与 `skip-ad-v8/` 同构，可直接 `diff -r` 按目录对照。
- 上游自带的 `docs/`（architecture / matching-engine-debugging / matching-regression / rule-expressions / local-development）是引擎的官方说明书，`AGENTS.md` 是上游工程规范——均已随快照离线可用。
