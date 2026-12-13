package li.gkd.app.matching

import kotlinx.coroutines.launch
import li.gkd.app.appScope
import li.gkd.app.data.subscription.SubscriptionState
import li.gkd.app.record.EngineEventLogWriter
import li.gkd.app.state.Loadable

/**
 * v2.1.36（v2.1.35 召回排障新增）：全局规则组健康审计。
 *
 * 背景（#2709 · Xiaomi 2410DPN6CC · v2.1.35）：更新后「无障碍事件 270 ·
 * 规则扫描 0」，普通应用（com.v2ray.ang / com.xiaomi.market 等）被记
 * 「应用暂无规则」——全局规则组（订阅667·开屏广告-全局 等）未参与命中，
 * 而同设备更新前（v2.1.34）同订阅正常评估。consumeEvent 的无规则闸门
 * （v8.0.8 起）本就会对无规则应用跳过扫描——一旦全局规则组因状态异常
 * （分类/组被停用、订阅配置未就绪）整体缺席，症状就是「广告全没有拦截：
 * 事件到达、引擎零扫描、日志只有 app_no_rules」。旧版对此完全静默，
 * 排障只能靠人肉对拍 19:55 与 22:43 两段日志。
 *
 * 本审计在服务连接与每次规则摘要变化时复核：启用中的远程订阅 > 0 而
 * 全局规则为空 → 落 WARNING 一条（引擎日志 level=1，反馈报告「异常与
 * 失败」段可见），并给出用户侧自救路径；恢复健康时落 INFO 一条。
 * 判定去重（只在状态翻转时落库），绝不刷库。
 *
 * v2.1.37 协同：状态可自动修复面（解析失败/行丢失/空壳）由本版新增的
 * RuleStateSelfHeal 自动 refresh 重建；本审计继续负责「看见」——用户
 * 开关面（分类/组停用）的告警与自救指引不变。
 */
object GlobalRuleAudit {
    @Volatile private var started = false

    /** 最近一次判定：null=尚未判定；true=健康；false=全局规则缺席。 */
    @Volatile private var lastHealthy: Boolean? = null

    fun start() {
        if (started) return
        synchronized(this) {
            if (started) return
            started = true
        }
        appScope.launch {
            SubscriptionState.ruleSummaryFlow.collect { loadable ->
                audit((loadable as? Loadable.Ready)?.value ?: return@collect)
            }
        }
    }

    private fun audit(summary: li.gkd.app.rule.RuleSummary) {
        val globalRules = summary.globalRules.size
        val enabledGroups = summary.globalGroups.size
        val healthy = globalRules > 0
        if (lastHealthy != null && lastHealthy == healthy) return // 状态未翻转不重复落库
        lastHealthy = healthy
        if (healthy) {
            EngineEventLogWriter.log(
                kind = "global_rule_audit",
                message =
                    "✅ 全局规则组审计：$enabledGroups 组启用、全局规则 $globalRules 条" +
                        "——开屏广告-全局链路健康（普通应用由全局组兜底命中）",
                level = 0,
            )
        } else {
            EngineEventLogWriter.log(
                kind = "global_rule_audit",
                message =
                    "⚠️ 全局规则组审计：启用组 0 / 全局规则 0 条——全局组整体缺席，" +
                        "引擎将对全部普通应用记「应用暂无规则」并跳过扫描" +
                        "（表现为：事件到达但零扫描、开屏广告全不拦截 #2709 型）。" +
                        "自救：规则 → 订阅规则分类 重新开启「开屏」等分类；" +
                        "若开关已开仍见此行，请上传日志（本异常自动入报告，" +
                        "可修复状态将由规则状态自愈自动重建）",
                level = 1,
            )
        }
    }
}
