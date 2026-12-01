package li.gkd.app.record

/**
 * v8.2.0：引擎诊断消息集中构建（v8.1.9 发布后 12h 日志分析三项整改，见
 * docs/v820-log-analysis-20261201.md）。
 *
 * 1. rules_not_alive 消息文本带 appId——此前 appId 只入 DB 列，报告正文与
 *    issue 镜像无法归因（12h 窗口 2988 条「扫描未执行」只能靠上下文行猜测，
 *    归因抖音 834 / 头条 153 / 番茄 121 全是推断值）；
 * 2. app_no_rules 系统界面静默清单——窗口期 android ×113 · com.android.systemui
 *    ×32 · com.vivo.fingerprintui ×56（合计 201 行/12h 纯噪音）。这些界面既无
 *    广告面也永不写规则，上报行只会稀释「补规则候选」信号；
 * 3. 消息模板集中一处，jvmTest 可断言（EngineMessagesTest）。
 *
 * 注意：静默只影响诊断日志落库，不影响引擎任何匹配/扫描行为。
 */
object EngineMessages {
    /**
     * 永不上报「应用暂无规则」的系统界面。
     *
     * 收录标准（缺一不可）：
     * · 系统级 UI 容器（无广告位）；
     * · 两家内置订阅（667/86）当前与可预见未来都不会为其写规则；
     * · 12h 窗口实测高频上报。
     *
     * 明确不收录（有广告面或存在规则，继续上报）：
     * miui.systemui.plugin（通知栏推荐位）· com.miui.securitycenter（更新弹窗，
     * 已有功能类规则）· com.miui.personalassistant（负一屏卡片）·
     * com.vivo.upslide（侧边栏推荐卡片）· com.android.permissioncontroller
     * （权限提示全局组的目标界面）。
     */
    val NO_RULES_QUIET_APPS: Set<String> =
        setOf(
            "android", // 窗口切换动画/Toast 容器
            "com.android.systemui", // 状态栏/通知栏/最近任务
            "com.vivo.fingerprintui", // 指纹识别覆盖层
            "com.android.incallui", // 来电界面
        )

    fun shouldQuietNoRules(appId: String): Boolean = appId in NO_RULES_QUIET_APPS

    /** 「应用暂无规则」——文案与 v8.0.8 起完全一致（兼容历史解析）。 */
    fun appNoRules(appId: String): String =
        "🧭 应用暂无规则（$appId）：引擎不对其执行扫描（若遇广告未跳过，请上传日志帮助补规则）"

    /**
     * 「扫描未执行」——v8.2.0 起 appId 入正文（此前仅 DB 列）。
     * 保留「rules_not_alive」原词与括号结构前缀，历史脚本
     * `line.includes('rules_not_alive')` 与（rules_not_alive）正则均兼容。
     */
    fun rulesNotAlive(appId: String): String =
        "⏸️ 扫描未执行（rules_not_alive · $appId）——全部规则已超时/限次，广告不会被处理（页面切换后自动恢复）"
}
