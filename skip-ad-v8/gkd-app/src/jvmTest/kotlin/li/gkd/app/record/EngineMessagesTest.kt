package li.gkd.app.record

import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * v8.2.0 引擎诊断消息整改回归（v8.1.9 后 12h 日志分析三项）：
 *
 * 1. rules_not_alive 消息文本带 appId——2988 条/12h 此前无法从报告正文归因
 *    （appId 只入 DB 列，issue 镜像只有 message）；
 * 2. app_no_rules 系统界面静默清单——android ×113 · systemui ×32 ·
 *    fingerprintui ×56 合计 201 行/12h 纯噪音；有广告面的系统组件（负一屏/
 *    侧边栏/安全中心/权限弹窗）绝不静默；
 * 3. match_miss detail JSON 的 activityId 前置——页面归因（开屏 vs 页内）
 *    可从截断的镜像正文直接读取。
 */
class EngineMessagesTest {
    @AfterTest
    fun reset() {
        EngineMatchMissRecorder.resetForTest()
        EngineMatchMissRecorder.sinkForTest = null
    }

    // ---------- rules_not_alive：appId 入正文 ----------

    @Test
    fun rulesNotAliveEmbedsAppIdInMessage() {
        val msg = EngineMessages.rulesNotAlive("com.ss.android.ugc.aweme")
        assertTrue(msg.contains("rules_not_alive · com.ss.android.ugc.aweme"), "appId 可见: $msg")
        assertTrue(msg.contains("扫描未执行"), "保留「扫描未执行」前缀（历史脚本兼容）: $msg")
        assertTrue(msg.contains("页面切换后自动恢复"), "恢复语义保留: $msg")
    }

    @Test
    fun rulesNotAliveKeepsKeywordForLegacyParsers() {
        // 历史分析脚本：line.includes("rules_not_alive") 与（rules_not_alive）正则
        val msg = EngineMessages.rulesNotAlive("com.xunmeng.pinduoduo")
        assertTrue(msg.contains("rules_not_alive"))
        assertTrue(Regex("""（rules_not_alive · ([\w.]+)）""").containsMatchIn(msg), "括号结构保留")
    }

    // ---------- app_no_rules：系统界面静默清单 ----------

    @Test
    fun quietListCoversNonAdSystemUi() {
        assertTrue(EngineMessages.shouldQuietNoRules("android"), "窗口切换动画/Toast 容器")
        assertTrue(EngineMessages.shouldQuietNoRules("com.android.systemui"), "状态栏/通知栏")
        assertTrue(EngineMessages.shouldQuietNoRules("com.vivo.fingerprintui"), "指纹覆盖层")
        assertTrue(EngineMessages.shouldQuietNoRules("com.android.incallui"), "来电界面")
    }

    @Test
    fun adCapableSystemComponentsAreNeverQuiet() {
        // 有广告面或已有规则界面的 12h 实测高频上报——静默清单绝不扩大到它们
        for (appId in
            listOf(
                "com.vivo.upslide", // vivo 侧边栏推荐卡片（160 行/12h，但可写规则）
                "com.miui.personalassistant", // 负一屏内容卡片
                "com.miui.securitycenter", // 更新弹窗（功能类规则目标）
                "miui.systemui.plugin", // 通知栏推荐位
                "com.android.permissioncontroller", // 权限提示全局组目标
                "com.android.quicksearchbox", // 搜索页推荐流
                "com.ss.android.ugc.aweme", // 普通应用
            )
        ) {
            assertFalse(EngineMessages.shouldQuietNoRules(appId), "$appId 不得静默")
        }
    }

    @Test
    fun appNoRulesMessageTemplateUnchanged() {
        // v8.0.8 起的正文模板逐字保留（历史解析兼容）
        val msg = EngineMessages.appNoRules("com.miui.securitycenter")
        assertEquals(
            "🧭 应用暂无规则（com.miui.securitycenter）：引擎不对其执行扫描（若遇广告未跳过，请上传日志帮助补规则）",
            msg,
        )
    }

    // ---------- match_miss：activityId 前置防截断 ----------

    @Test
    fun matchMissDetailLeadsWithActivityId() {
        val details = mutableListOf<String>()
        EngineMatchMissRecorder.sinkForTest = { kind, _, _, _, detail ->
            if (kind == "match_miss" && detail != null) details.add(detail)
        }
        EngineMatchMissRecorder.record(
            1L,
            "开屏",
            "app.activity.first",
            "not_matched",
            false,
            ruleIdentity = 1,
            nowMs = 0L,
            activityId = "com.app.SplashActivity",
        )
        EngineMatchMissRecorder.flushAll()
        assertEquals(1, details.size, "一个 8s 窗口一条汇总")
        val d = details.first()
        assertTrue(
            d.startsWith("""{"activityId":"com.app.SplashActivity""""),
            "activityId 为 JSON 首键（截断保活）: $d",
        )
        assertTrue(d.contains(""""windowStartMs":0"""), "既有字段保留")
        assertTrue(d.contains(""""scans":1"""), "轮次统计保留")
    }

    @Test
    fun matchMissDetailOmitsNullActivityIdForBackwardCompat() {
        val details = mutableListOf<String>()
        EngineMatchMissRecorder.sinkForTest = { kind, _, _, _, detail ->
            if (kind == "match_miss" && detail != null) details.add(detail)
        }
        EngineMatchMissRecorder.record(
            1L,
            "开屏",
            "app.activity.null",
            "not_matched",
            false,
            ruleIdentity = 1,
            nowMs = 0L,
            activityId = null,
        )
        EngineMatchMissRecorder.flushAll()
        val d = details.first()
        assertFalse(d.contains("activityId"), "null 时整体省略（encodeDefaults=false）: $d")
        assertTrue(d.startsWith("""{"windowStartMs":"""), "回到 v8.1.x 原字段序: $d")
    }

    @Test
    fun matchMissMessageKeepsVisibleFormat() {
        val messages = mutableListOf<String>()
        EngineMatchMissRecorder.sinkForTest = { kind, message, _, _, _ ->
            if (kind == "match_miss") messages.add(message)
        }
        EngineMatchMissRecorder.record(
            1L,
            "开屏",
            "app.activity.msg",
            "not_matched",
            false,
            sampleRuleName = "跳过",
            sampleSelector = """[text="跳过"]""",
            ruleIdentity = 2,
            nowMs = 0L,
            activityId = "com.app.Main",
        )
        EngineMatchMissRecorder.flushAll()
        val m = messages.first()
        assertTrue(m.startsWith("❓ 规则未命中（app.activity.msg）：1 轮评估未命中"), "正文模板不变: $m")
        assertTrue(m.contains("样本[跳过]"), "样本保留: $m")
    }

    /** 过期/冷却/次数用尽不是「未命中」：纯 MatchTimeout 窗口不得产生误导反馈日志。 */
    @Test
    fun matchTimeoutOnlyRoundsDoNotEmitMatchMiss() {
        val messages = mutableListOf<String>()
        EngineMatchMissRecorder.sinkForTest = { kind, message, _, _, _ ->
            if (kind == "match_miss") messages.add(message)
        }
        for (i in 0 until 30) {
            EngineMatchMissRecorder.record(
                1L, "开屏", "com.app.timeout", "MatchTimeout", false,
                ruleIdentity = i, nowMs = i * 100L, activityId = "com.app.MainActivity",
            )
        }
        for (i in 0 until 5) {
            EngineMatchMissRecorder.record(
                1L, "开屏", "com.app.timeout", "Cooldown", false,
                ruleIdentity = 100 + i, nowMs = 3_100L + i, activityId = "com.app.MainActivity",
            )
        }
        EngineMatchMissRecorder.flushAll()
        assertTrue(messages.isEmpty(), "非评估失败状态不计入未命中、不落反馈: $messages")
    }

    /** 未命中按页面分窗：过滤非未命中状态，且本地学习规则样本优先于厂商规则。 */
    @Test
    fun matchMissFiltersNonMissStatusesSeparatesActivitiesAndPrefersLocalSample() {
        val messages = mutableListOf<String>()
        val details = mutableListOf<String>()
        EngineMatchMissRecorder.sinkForTest = { kind, message, _, _, detail ->
            if (kind == "match_miss") {
                messages.add(message)
                detail?.let(details::add)
            }
        }
        // 开屏页：1 条 MatchTimeout（不计）+ 厂商未命中 + 本地学习规则未命中（样本优先）
        EngineMatchMissRecorder.record(
            1L, "开屏广告", "com.app.pages", "MatchTimeout", false,
            ruleIdentity = 1, nowMs = 0L, activityId = "com.app.SplashActivity",
        )
        EngineMatchMissRecorder.record(
            1L, "开屏广告", "com.app.pages", "not_matched", false,
            sampleRuleName = "规则0", sampleSelector = """[text="青少年模式"]""",
            ruleIdentity = 2, nowMs = 10L, activityId = "com.app.SplashActivity",
        )
        EngineMatchMissRecorder.record(
            -2L, "开屏广告 · 已确认", "com.app.pages", "not_matched", false,
            sampleRuleName = "开屏广告 · 已确认", sampleSelector = "[parent=null]",
            ruleIdentity = 3, nowMs = 20L, activityId = "com.app.SplashActivity",
        )
        // 首页：独立窗口，不与开屏页混算
        EngineMatchMissRecorder.record(
            1L, "更新提示", "com.app.pages", "not_matched", false,
            sampleRuleName = "升级弹窗", sampleSelector = """[text="立即更新"]""",
            ruleIdentity = 4, nowMs = 30L, activityId = "com.app.MainActivity",
        )
        EngineMatchMissRecorder.flushAll()
        assertEquals(2, messages.size, "开屏页与首页分窗: $messages")
        val splash = messages.single { it.contains("2 轮评估未命中") }
        assertTrue(splash.contains("not_matched×2"), "MatchTimeout 被过滤: $splash")
        assertFalse(splash.contains("MatchTimeout"), "正文不含超时噪音: $splash")
        assertTrue(splash.contains("样本[开屏广告 · 已确认]"), "本地学习规则样本优先: $splash")
        assertTrue(details.any { it.startsWith("""{"activityId":"com.app.SplashActivity"""") }, "开屏窗口 activityId 正确")
        val main = messages.single { it.contains("1 轮评估未命中") }
        assertTrue(main.contains("样本[升级弹窗]"))
        assertTrue(details.any { it.startsWith("""{"activityId":"com.app.MainActivity"""") }, "首页窗口独立归因")
    }

    // ---------- v2.1.1 match_miss 同款跨窗口节流 ----------

    /** 同款窗口连发：前 3 个逐窗落库，其后静默累积（10 分钟内无汇总）。 */
    @Test
    fun matchMissSameShapeThrottlesAfterLoudWindows() {
        val messages = mutableListOf<String>()
        EngineMatchMissRecorder.sinkForTest = { kind, message, _, _, _ ->
            if (kind == "match_miss") messages.add(message)
        }
        // 6 次评估调用 @ 8s 间隔 → 滚动出 5 个窗口 + 1 个在途窗
        for (i in 0..5L) {
            EngineMatchMissRecorder.record(
                1L, "开屏", "com.app.browse", "not_matched", false,
                ruleIdentity = 1, nowMs = i * 8_000L, activityId = "com.app.Main",
            )
        }
        assertEquals(3, messages.size, "前 3 窗逐窗落库，第 4/5 窗静默累积（未到 10 分钟无汇总）: ${messages.size}")
        assertTrue(messages.all { !it.contains("节流汇总") }, "静默期无汇总条")
    }

    /** 静默期满落【节流汇总】：解析器兼容前缀保留，N 为节流期累计轮次。 */
    @Test
    fun matchMissSummaryEmitsAfterQuietPeriodWithParserCompatiblePrefix() {
        val messages = mutableListOf<String>()
        EngineMatchMissRecorder.sinkForTest = { kind, message, _, _, _ ->
            if (kind == "match_miss") messages.add(message)
        }
        // t=0..32s（5 调用 → W1/2/3 逐窗落库，W4 静默累积）→ t=640s（W5 静默）
        // → t=800s（W6 静默且距上次落库 624s ≥ 600s → 汇总条：3 窗口共 3 轮）
        for (t in listOf(0L, 8_000L, 16_000L, 24_000L, 32_000L, 640_000L, 800_000L)) {
            EngineMatchMissRecorder.record(
                1L, "开屏", "com.app.browse", "not_matched", false,
                ruleIdentity = 1, nowMs = t, activityId = "com.app.Main",
            )
        }
        assertEquals(4, messages.size, "3 逐窗 + 1 汇总: ${messages.size}")
        val summary = messages.last()
        assertTrue(summary.contains("节流汇总"), "汇总标记在场: $summary")
        // parse-feedback-reports.mjs 兼容前缀：规则未命中（pkg）：N 轮评估未命中
        assertTrue(
            Regex("""规则未命中（com\.app\.browse）：(\d+) 轮评估未命中""").containsMatchIn(summary),
            "解析器兼容前缀保留: $summary",
        )
        assertTrue(summary.contains("节流汇总：3 窗口同款"), "窗口数入正文: $summary")
        assertTrue(summary.contains("：3 轮评估未命中"), "累计轮次入前缀: $summary")
    }

    /** 组集变化（新信息）→ 立即恢复逐窗落库（streak 归零）。 */
    @Test
    fun matchMissShapeChangeResetsStreakToLoud() {
        val messages = mutableListOf<String>()
        EngineMatchMissRecorder.sinkForTest = { kind, message, _, _, _ ->
            if (kind == "match_miss") messages.add(message)
        }
        // 2 窗组 A（loud 2）→ 2 窗组 B（形态变化 streak 归零 → 仍 loud）
        // t=0..32s（5 调用：W1/W2=开屏、W3/W4=插屏——W2 含 t=8s 的开屏记录）
        for (i in 0..4L) {
            val group = if (i < 2) "开屏" else "插屏"
            EngineMatchMissRecorder.record(
                1L, group, "com.app.mix", "not_matched", false,
                ruleIdentity = if (i < 2) 1 else 2, nowMs = i * 8_000L, activityId = "com.app.Main",
            )
        }
        assertEquals(4, messages.size, "形态变化后照常逐窗（新信息不节流）: ${messages.size}")
        assertTrue(messages.take(2).all { it.contains("开屏") }, "前两窗组 A")
        assertTrue(messages.drop(2).all { it.contains("插屏") }, "后两窗组 B")
    }

    /** 命中成功 → 节流状态整体清零，后续未命中重新从 loud 开始。 */
    @Test
    fun matchMissMatchedClearsQuietState() {
        val messages = mutableListOf<String>()
        EngineMatchMissRecorder.sinkForTest = { kind, message, _, _, _ ->
            if (kind == "match_miss") messages.add(message)
        }
        // 4 窗同款（3 loud + 1 静默累积）→ 命中 → 2 窗同款（重新 loud）
        for (i in 0..3L) {
            EngineMatchMissRecorder.record(
                1L, "开屏", "com.app.cycle", "not_matched", false,
                ruleIdentity = 1, nowMs = i * 8_000L, activityId = "com.app.Main",
            )
        }
        EngineMatchMissRecorder.record(
            1L, "开屏", "com.app.cycle", "not_matched", true,
            ruleIdentity = 1, nowMs = 32_000L, activityId = "com.app.Main",
        )
        for (i in 0..1L) {
            EngineMatchMissRecorder.record(
                1L, "开屏", "com.app.cycle", "not_matched", false,
                ruleIdentity = 1, nowMs = 40_000L + i * 8_000L, activityId = "com.app.Main",
            )
        }
        EngineMatchMissRecorder.flushAll()
        // 3 loud（首段）+ 0 汇总（命中清零丢弃在途窗）+ 2 loud（次段 streak 1→2 均逐窗）
        assertEquals(5, messages.size, "命中清零后重新逐窗: ${messages.size}")
        assertTrue(messages[3].startsWith("❓ 规则未命中（com.app.cycle）：1 轮评估未命中"), "命中后第 1 窗回到逐窗模板: ${messages[3]}")
        assertTrue(messages.none { it.contains("节流汇总") }, "命中清零 + 新段 streak<3 → 无汇总条")
    }

    /** flushAll 强制落库静默期在途汇总——上传前绝不丢数据。 */
    @Test
    fun flushAllForcesPendingSummary() {
        val messages = mutableListOf<String>()
        EngineMatchMissRecorder.sinkForTest = { kind, message, _, _, _ ->
            if (kind == "match_miss") messages.add(message)
        }
        for (i in 0..4L) {
            EngineMatchMissRecorder.record(
                1L, "开屏", "com.app.upload", "not_matched", false,
                ruleIdentity = 1, nowMs = i * 8_000L, activityId = "com.app.Main",
            )
        }
        assertEquals(3, messages.size, "flushAll 前 3 逐窗")
        EngineMatchMissRecorder.flushAll()
        assertEquals(4, messages.size, "flushAll 强制落库 1 条汇总（含在途窗）: ${messages.size}")
        val summary = messages.last()
        assertTrue(summary.contains("节流汇总：2 窗口同款"), "第 4 窗 + 在途窗并入汇总: $summary")
        assertTrue(summary.contains("：2 轮评估未命中"), "累计轮次入前缀: $summary")
    }
}
