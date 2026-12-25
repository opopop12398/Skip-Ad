package li.gkd.app.matching.query

import li.gkd.app.matching.ForegroundRuleSnapshot
import li.gkd.app.matching.MatchWork
import li.gkd.app.matching.diagnostics.MatchStage
import li.gkd.app.model.ActionResult
import li.gkd.app.rule.AppRule
import li.gkd.app.rule.ResolvedRule
import li.gkd.app.rule.RuleDelayKind
import li.gkd.app.rule.RuleStatus

/** Platform operations for a single query; N is the original node, never a wrapper tree. */
interface RuleQueryNodes<N : Any> {
    suspend fun root(): N?

    fun appId(node: N): String?

    suspend fun refresh(node: N): N?

    suspend fun match(rule: ResolvedRule, node: N): N?

    suspend fun perform(rule: ResolvedRule, node: N): ActionResult
}

/** Shared production rule traversal, also used by simulated nodes. */
suspend fun <N : Any> queryRules(
    work: MatchWork,
    activity: ForegroundRuleSnapshot,
    nodes: RuleQueryNodes<N>,
    source: N?,
    forced: Boolean,
    isCurrent: () -> Boolean,
    schedule: (ResolvedRule, RuleDelayKind, Long) -> Unit,
    correctApp: (String) -> Unit,
    completed: (ResolvedRule, N, ActionResult) -> Unit,
    execute: Boolean = true,
    observed: ((ResolvedRule, String, Boolean, ActionResult?) -> Unit)? = null,
) {
    for (rule in activity.currentRules) {
        if (rule.status == RuleStatus.MatchDelay) {
            schedule(rule, RuleDelayKind.Match, rule.matchDelay)
        }
    }
    if (activity.skipMatch) {
        work.trace(MatchStage.Rule, "no_eligible_rules")
        activity.currentRules.forEach {
            work.trace(MatchStage.Rule, it.status.name, it)
            observed?.invoke(it, it.status.name, false, null)
        }
        return
    }
    var sourceNode = source
    /* v2.1.36（v2.1.35 召回复盘）：恢复 v2.1.34 语义——从第二条规则起
     * 每规则 refresh source。v2.1.35 的「动作后脏标记」刷新【回退】：
     * 规则评估的树新鲜度是开屏命中率的直接变量（广告节点常在首批事件
     * 后才渲染、且部分广告 SDK 不再派发后续内容事件——v34 的每规则
     * refresh 正是这批场景的兜底）；无设备复现条件下无法排除 #2709
     * （270 事件 0 扫描）风险面。刷新的 binder 成本由 childCache 吸收
     * （同批同页子树命中），性能优化以带回归测试分批重上。 */
    var sourceUsed = false

    for (rule in activity.priorityRules) {
        work.selectRule(rule)
        if (!isCurrent()) {
            work.trace(MatchStage.Rule, "query_context_changed", rule)
            return
        }
        val status = rule.status
        if (status != RuleStatus.Ready) {
            work.trace(MatchStage.Rule, status.name, rule)
            observed?.invoke(rule, status.name, false, null)
            continue
        }
        if (forced && !rule.checkForced()) {
            work.trace(MatchStage.Rule, "forced_window_expired", rule)
            continue
        }
        sourceNode?.let { if (sourceUsed) sourceNode = nodes.refresh(it) }
        sourceUsed = true
        work.trace(MatchStage.Root, "reading_node", rule)
        val node = sourceNode ?: nodes.root()
        work.ensureCurrent()
        if (node == null) {
            work.trace(MatchStage.Root, "node_unavailable", rule)
            observed?.invoke(rule, "node_unavailable", false, null)
            continue
        }
        val appId =
            nodes.appId(node)
                ?: run {
                    work.trace(MatchStage.Root, "node_package_unavailable", rule)
                    return
                }
        val matchesApp = rule.matchActivity(appId)
        if (activity.topActivity.appId != appId || (!matchesApp && rule is AppRule)) {
            work.trace(MatchStage.Root, "foreground_conflict", rule)
            observed?.invoke(rule, "foreground_conflict", false, null)
            correctApp(appId)
            return
        }
        if (!matchesApp) {
            work.trace(MatchStage.Rule, "app_scope_excluded", rule)
            continue
        }
        work.trace(MatchStage.Selector, "matching", rule)
        val target =
            try {
                work.match(rule) { nodes.match(rule, node) }
            } catch (error: MatchQueryIncomplete) {
                work.ensureCurrent()
                work.trace(MatchStage.Selector, error.reason.wireValue, rule)
                observed?.invoke(rule, error.reason.wireValue, false, null)
                if (error.reason == MatchQueryIncompleteReason.RootUnavailable) {
                    // 根节点过期/缺失时主动触发一次根读取：source 非空时循环不会走
                    // nodes.root()，matchRoot/坐标落点规则会静默跳过且无人补读根节点。
                    nodes.root()
                }
                continue
            }
        work.ensureCurrent()
        if (target == null) {
            work.trace(MatchStage.Selector, "not_matched", rule)
            observed?.invoke(rule, "not_matched", false, null)
            continue
        }
        work.trace(MatchStage.Selector, "matched", rule)
        if (!execute) {
            observed?.invoke(rule, "matched_without_execution", true, null)
            continue
        }
        if (rule.checkDelay()) {
            work.trace(MatchStage.Rule, "action_delay", rule)
            schedule(rule, RuleDelayKind.Action, rule.actionDelay)
            continue
        }
        if (rule.status != RuleStatus.Ready || !isCurrent()) {
            work.trace(MatchStage.Rule, "action_precondition_changed", rule)
            return
        }
        work.ensureCurrent()
        work.trace(MatchStage.Action, "action_started", rule)
        val result = work.performAction(rule) { nodes.perform(rule, target) }
        work.trace(MatchStage.Action, result.outcomeReason, rule, action = result)
        observed?.invoke(
            rule,
            if (result.coordinateError != null) result.outcomeReason else "action_finished",
            true,
            result,
        )
        // Preserve an acknowledged physical result even if it caused a page transition.
        // The host commits counters only while holding its activity-state lock.
        if (result.result) {
            completed(rule, target, result)
            // 一轮评估只提交一个成功动作（对照参考实现 / GKD）：动作成功后界面可能已切换，
            // 继续拿同一棵旧树评估后续重叠规则会二次点击（微信朋友圈/小程序多规则同屏
            // 重叠时「点两下」的根因）。后续步骤交给下一轮事件/跟随扫描。
            return
        }
        work.ensureCurrent()
    }
}
