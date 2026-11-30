package li.gkd.app.rule

import li.gkd.app.META
import li.gkd.app.model.AppInfo
import li.gkd.app.subscription.RawSubscription

class GlobalRule(
    rawRule: RawSubscription.RawGlobalRule,
    g: ResolvedGlobalGroup,
    appInfoCache: Map<String, AppInfo>,
    runtime: RuleRuntime,
) :
    ResolvedRule(
        rule = rawRule,
        g = g,
        runtime = runtime,
    ) {
    val groupExcludeAppIds = g.groupExcludeAppIds
    val group = g.group
    private val matchAnyApp = g.matchAnyApp
    private val groupAppIds = group.apps.orEmpty().mapTo(mutableSetOf()) { it.id }
    private val apps =
        (groupAppIds + rawRule.apps.orEmpty().map { it.id })
            // Only installed apps can supply runtime activity events (issue #619).
            .filter { appInfoCache.isEmpty() || it in appInfoCache }
            .associateWith { id ->
                RuleScopePolicy.globalScope(
                    checkNotNull(RuleScopePolicy.globalApp(group, rawRule, id)),
                    appInfoCache[id],
                    id in groupAppIds,
                )
            }

    override val type = "global"

    override fun sameScope(other: ResolvedRule): Boolean =
        other is GlobalRule &&
            apps == other.apps &&
            groupExcludeAppIds == other.groupExcludeAppIds &&
            matchAnyApp == other.matchAnyApp &&
            group.matchAnyApp == other.group.matchAnyApp &&
            group.matchSystemApp == other.group.matchSystemApp &&
            group.matchLauncher == other.group.matchLauncher

    override fun matchActivity(appId: String, activityId: String?): Boolean {
        // v8.1.8 自触发防护：全局组永不在开屏卫士自身界面生效。
        // 12h 日志实锤（2026-11-30 窗口）：社区全局「开屏广告」组在自家 UI 命中
        // 「跳过」文案按钮并执行点击（action_no_effect ×14）——既污染触发统计，
        // 也存在误触自家功能按钮的风险。应用级显式规则不受影响（当前无订阅为
        // 本应用定义应用组；本地订阅用户自建规则仍可正常工作）。
        if (appId == META.appId) return false
        val environment = runtime.environment()
        return RuleScopePolicy.matchGlobalActivity(
            apps[appId],
            RuleScopePolicy.globalDefaultOffReason(
                group,
                appId,
                environment.launcherAppId,
                environment.systemAppIds,
                matchAnyApp,
                explicitlyIncluded = apps[appId]?.explicitlyIncluded == true,
            ) == null,
            appId,
            activityId,
            appId in groupExcludeAppIds,
            excludeData,
        )
    }
}
