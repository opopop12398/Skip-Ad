package li.gkd.app.rule

import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import li.gkd.app.META
import li.gkd.app.model.AppInfo
import li.gkd.app.subscription.RawSubscriptionParser
import li.gkd.db.SubsGlobalGroupConfig
import li.gkd.db.SubsItem

/**
 * v8.1.8 自触发防护回归：全局组永不在开屏卫士自身界面生效。
 *
 * 事故（2026-11-30 12h 日志窗口实锤，issue-parse-v818）：社区订阅 667/86 的
 * 全局「开屏广告」组在开屏卫士自身 UI 命中「跳过」文案按钮并执行点击
 * （com.zai.adshield · action_no_effect ×14）——既污染触发统计与战绩，
 * 也存在误触自家功能按钮的风险。
 *
 * 契约：matchActivity 是执行闸门——对 META.appId 恒 false（优先级高于一切
 * 作用域策略/排除数据）；其他应用的匹配行为不受任何影响。
 */
class GlobalSelfExclusionTest {
    private fun buildRule(appId: String): GlobalRule {
        val sub =
            RawSubscriptionParser.parse(
                "{id:667,name:'S',version:1,globalGroups:[{key:0,name:'开屏广告-全局'," +
                    "matchAnyApp:true,rules:[{matches:'[text*=\"跳过\"]'}]}]}",
            )
        val group = sub.globalGroups.single()
        val item = SubsItem(667, order = 0, enable = true)
        val resolved = ResolvedGlobalGroup(group, sub, item, SubsGlobalGroupConfig(667, 0))
        val info = AppInfo(appId, "App", 10, "1.0", false, 1, false, 0)
        return GlobalRule(group.rules.single(), resolved, mapOf(appId to info), RuleRuntime())
    }

    @Test
    fun globalRulesNeverMatchInsideGuardianItself() {
        val rule = buildRule(META.appId)
        assertFalse(
            rule.matchActivity(META.appId, "${META.appId}.MainActivity"),
            "全局规则不得在开屏卫士自身界面生效（自触发防护）",
        )
        assertFalse(
            rule.matchActivity(META.appId, null),
            "自身界面无 activityId 同样不生效",
        )
    }

    @Test
    fun otherAppsStillMatchNormally() {
        val rule = buildRule("com.other.app")
        assertTrue(
            rule.matchActivity("com.other.app", "com.other.app.MainActivity"),
            "其他应用的匹配不受自触发防护影响",
        )
    }
}
