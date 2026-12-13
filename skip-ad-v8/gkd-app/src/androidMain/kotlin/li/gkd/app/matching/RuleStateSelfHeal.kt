package li.gkd.app.matching

import kotlinx.coroutines.delay
import li.gkd.app.appScope
import li.gkd.app.data.subscription.SubscriptionState
import li.gkd.app.record.EngineEventLogWriter
import li.gkd.app.settings.SettingsRepository
import li.gkd.app.state.Loadable
import li.gkd.app.subscription.SubscriptionRepository
import li.gkd.app.subscription.SubscriptionResult
import li.gkd.app.util.launchLogged
import li.gkd.db.SubscriptionIds

/**
 * v2.1.37（v2.1.35/v2.1.36 双召回终局新增）：规则状态自愈哨兵。
 *
 * 背景（#2709 · Xiaomi 2410DPN6CC · v2.1.35/v2.1.36）：更新后「无障碍事件
 * 270 · 规则扫描 0」——规则摘要就绪但全局规则组整体缺席（订阅667·开屏
 * 广告-全局 等未参与命中），同设备更新前（v2.1.34）同订阅正常评估；对照
 * 组 #2710（OPPO · v2.1.35）引擎正常——状态相关故障，非全量性代码崩溃。
 * v35/v36 的引擎前置闸门已随本版整体回退（AndroidMatchHost 回源
 * v33/v34 语义，假阳性自锁风险面归零）；本模块负责把「升级后状态异常」
 * 这一类设备侧残留（订阅内容损坏/解析失败/行丢失/设置错位）自动治愈，
 * 而不是等用户手动反馈。
 *
 * 职责（轮询 5s，全部幂等 + 限频）：
 * ① 设置归一：enableMatch := enableAutomator（与 H5 heroNormalizeOnce
 *    同向同义——v2.1.34 起两设置由首页总闸双写，独立写入口已全部退役，
 *    任何错位态都是历史遗留/状态损坏，一律拉齐；仅错位时写入）；
 * ② 规则源体检：摘要 Ready 且「全局规则 + 应用规则」合计为 0（= 引擎
 *    将对全部应用记「应用暂无规则」——「广告全不拦截」型）持续 ≥20s：
 *    - 订阅加载失败（loadErrors）/ 启用的远程订阅行在解析映射中缺失 /
 *      解析出的订阅内容 hasRule=false（内容被写坏）→ 自动拉起
 *      SubscriptionRepository.refresh() 从远程重建（限频 10 分钟一次，
 *      失败下轮自然重试；启动期的 ensureEmbeddedSubscriptions 补行/补
 *      文件职责不变）；
 *    - 订阅解析正常含规则但摘要为 0（分类/规则组被停用——用户显式操作
 *      面）→ 只 WARNING 落库给自救指引，绝不代替用户翻开关；
 * ③ 恢复播报：broken→healthy 翻转时落 INFO（自愈成功/用户自行恢复均
 *    可见），判定翻转才落库，绝不刷库。
 *
 * 与 GlobalRuleAudit（v2.1.36）的关系：Audit 是「看见」（全局组缺席即
 * WARNING，显性化），SelfHeal 是「行动」（能自动修的自动修，不能修的
 * 讲清楚）；两者互补，均为纯观察者——绝不触碰引擎热路径。
 */
object RuleStateSelfHeal {
    @Volatile private var started = false

    /** 体检轮询间隔。 */
    private const val CHECK_INTERVAL_MILLIS = 5_000L

    /** 「摘要就绪但零规则」需持续该时长才升级为故障（吸收启动期装载窗口）。 */
    private const val BROKEN_SUSTAIN_MILLIS = 20_000L

    /** 自动 refresh 限频（网络重建是重操作，失败也下轮再试）。 */
    private const val HEAL_REFRESH_INTERVAL_MILLIS = 10 * 60_000L

    /** 最近一次判定：null=尚未判定/健康；非 null=零规则态持续的起点（墙钟）。 */
    @Volatile private var brokenSince: Long = 0L

    @Volatile private var lastHealRefreshAt: Long = 0L

    @Volatile private var wasBroken = false

    fun start() {
        if (started) return
        synchronized(this) {
            if (started) return
            started = true
        }
        appScope.launchLogged {
            while (true) {
                runCatching { tick() }
                delay(CHECK_INTERVAL_MILLIS)
            }
        }
    }

    private suspend fun tick() {
        normalizeMasterSettings()
        val diagnosis = diagnose()
        val now = System.currentTimeMillis()
        if (diagnosis == null) {
            if (wasBroken) {
                wasBroken = false
                brokenSince = 0L
                EngineEventLogWriter.log(
                    kind = "rule_state_self_heal",
                    message = "✅ 规则状态已恢复健康（此前「零规则」态已消除）——引擎恢复对全部应用评估订阅规则",
                )
            }
            return
        }
        if (brokenSince == 0L) {
            brokenSince = now
            wasBroken = true
            // 立刻落一条 WARNING（判定翻转），行动与限频在持续期处理
            EngineEventLogWriter.log(kind = "rule_state_self_heal", message = diagnosis.warning, level = 1)
        }
        if (now - brokenSince < BROKEN_SUSTAIN_MILLIS) return
        if (diagnosis.refreshable && now - lastHealRefreshAt >= HEAL_REFRESH_INTERVAL_MILLIS) {
            lastHealRefreshAt = now
            EngineEventLogWriter.log(
                kind = "rule_state_self_heal",
                message = "🔧 规则状态自愈：检测到 ${diagnosis.cause}——正在从订阅源自动重建（约需数秒，期间规则引擎保持监听）",
                level = 1,
            )
            when (val result = SubscriptionRepository.refresh()) {
                is SubscriptionResult.Failure ->
                    EngineEventLogWriter.log(
                        kind = "rule_state_self_heal",
                        message = "⚠️ 自愈重建未完成（${result.reason}）——下轮自动重试；若长期如此请上传日志反馈",
                        level = 1,
                    )
                else -> Unit
            }
        }
    }

    /** 与 H5 heroNormalizeOnce 同义：总闸（enableAutomator）为锚拉齐 enableMatch。 */
    private fun normalizeMasterSettings() {
        val s = SettingsRepository.settings.value
        if (s.enableAutomator != s.enableMatch) {
            SettingsRepository.updateSettings { it.copy(enableMatch = it.enableAutomator) }
            EngineEventLogWriter.log(
                kind = "rule_state_self_heal",
                message =
                    "🔧 设置归一：匹配开关与总闸错位态已自动拉齐" +
                        "（enableMatch := ${s.enableAutomator}，与首页「暂停防护」按钮语义一致）",
                level = 1,
            )
        }
    }

    private data class Diagnosis(
        val cause: String,
        val refreshable: Boolean,
        val warning: String,
    )

    /**
     * 规则源体检（纯读）：
     * 返回 null = 健康（或仍在装载——Loading/Failure 由订阅层自身日志负责）；
     * 返回 Diagnosis = 摘要已就绪但零规则，附带根因与处置面。
     */
    private suspend fun diagnose(): Diagnosis? {
        val summary =
            (SubscriptionState.ruleSummaryFlow.value as? Loadable.Ready)?.value ?: return null
        val totalRules = summary.globalRules.size + summary.appIdToRules.values.sumOf { it.size }
        if (totalRules > 0) return null
        val snapshot = SubscriptionRepository.snapshotFlow.value.value
        val parsed = snapshot?.subscriptions.orEmpty()
        val loadErrors = snapshot?.loadErrors.orEmpty()
        val items =
            try {
                li.gkd.db.Db.subsItemDao.queryAll()
            } catch (_: Exception) {
                emptyList()
            }
        val enabledRemote = items.filter { it.enable && SubscriptionIds.isRemote(it.id) }
        val base = "规则摘要就绪但规则数为 0（引擎将对全部应用记「应用暂无规则」——表现为广告全不拦截）"
        return when {
            loadErrors.isNotEmpty() ->
                Diagnosis(
                    cause = "订阅内容解析失败（${loadErrors.keys.joinToString()}）",
                    refreshable = true,
                    warning = "⚠️ $base：订阅内容解析失败（${loadErrors.keys.joinToString()}）——自愈将自动从订阅源重建",
                )
            enabledRemote.any { parsed[it.id] == null } -> {
                val missing = enabledRemote.filter { parsed[it.id] == null }.map { it.id }
                Diagnosis(
                    cause = "启用中的订阅在解析映射中缺失（$missing）",
                    refreshable = true,
                    warning = "⚠️ $base：启用中的订阅行（$missing）未能装载——自愈将自动从订阅源重建",
                )
            }
            enabledRemote.any { parsed[it.id]?.hasRule == false } -> {
                val empty = enabledRemote.mapNotNull { parsed[it.id]?.takeIf { s -> !s.hasRule }?.id }
                Diagnosis(
                    cause = "订阅内容为空壳（$empty）",
                    refreshable = true,
                    warning = "⚠️ $base：订阅内容被写坏为空壳（$empty）——自愈将自动从订阅源重建",
                )
            }
            enabledRemote.isEmpty() ->
                Diagnosis(
                    cause = "无启用中的远程订阅",
                    refreshable = false,
                    warning =
                        "⚠️ $base：当前没有任何启用中的订阅——请到 规则 → 订阅 开启订阅源" +
                        "（本应用内置 id667 订阅；重启应用可自动补种缺失的内置订阅行）",
                )
            else ->
                Diagnosis(
                    cause = "订阅规则全部被停用（分类/规则组开关）",
                    refreshable = false,
                    warning =
                        "⚠️ $base：订阅 ${enabledRemote.joinToString { it.id.toString() }} 解析正常但全部规则组未启用" +
                        "——请到 规则 → 订阅规则分类 重新开启「开屏广告」等分类；若开关已开仍见此行请上传日志反馈",
                )
        }
    }
}
