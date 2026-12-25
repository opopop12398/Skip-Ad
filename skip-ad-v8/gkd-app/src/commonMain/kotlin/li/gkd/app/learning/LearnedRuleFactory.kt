package li.gkd.app.learning

import kotlinx.serialization.json.JsonPrimitive

/** Demonstrations stay independent unless the user explicitly confirms a native multi-step group. */
internal object LearnedRuleFactory {
    internal fun swipeCoordinates(direction: String): List<String> = when (direction) {
        "up" -> listOf("width / 2", "height * 0.8", "width / 2", "height * 0.2")
        "down" -> listOf("width / 2", "height * 0.2", "width / 2", "height * 0.8")
        "right" -> listOf("width * 0.2", "height / 2", "width * 0.8", "height / 2")
        else -> listOf("width * 0.8", "height / 2", "width * 0.2", "height / 2")
    }

    internal fun guessType(text: String?, id: String?, desc: String?, fallback: String): String {
        val value = listOfNotNull(text, id, desc).joinToString(" ").lowercase()
        return when {
            "青少年" in value || "teen" in value -> SkipType.TEEN.key
            "更新" in value || "upgrade" in value -> SkipType.UPDATE.key
            "评价" in value || "评分" in value -> SkipType.REVIEW.key
            "通知" in value || "notification" in value -> SkipType.NOTIFY.key
            "定位" in value || "location" in value -> SkipType.LOCATION.key
            "权限" in value || "permission" in value -> SkipType.PERMISSION.key
            "不感兴趣" in value || "不感興趣" in value ||
                id?.substringAfterLast('/') in setOf("feedbackHotClick", "feedbackTag", "ad_not_interest") -> SkipType.SEGMENT_AD.key
            "跳过" in value || "skip" in value || "splash" in value -> SkipType.SPLASH.key
            else -> fallback
        }
    }

    private const val DISMISS = "(?:跳[过過](?:广告|廣告)?|关闭广告|關閉廣告|skip)"
    private const val COUNTDOWN = "[0-9]{1,2}\\s*(?:s|秒)?"
    private const val SEPARATOR = "\\s*[|｜]?\\s*"
    /** 默认跳过文案（「跳过」「跳过广告」「跳过 5」「5s 跳过」等组合）。 */
    private val skipLabel = Regex(
        "(?:$DISMISS(?:$SEPARATOR$COUNTDOWN)?|$COUNTDOWN$SEPARATOR$DISMISS)",
        RegexOption.IGNORE_CASE
    )

    fun isDefaultLabel(input: String): Boolean = skipLabel.matches(input.trim())

    fun fromSnapshot(candidate: LearnCandidate, savedAt: Long, background: Boolean = false,
        windowId: Int? = null): LearnedRule {
        require(savedAt > 0)
        // Keep the original foreground key. Saving the backing page must not replace the popup.
        val layer = if (windowId != null) ":window:$windowId" else if (background) ":underlay" else ""
        return create(candidate).copy(id = "learned:${candidate.pkg}:snapshot:$savedAt$layer")
    }

    fun stableVid(value: String?) = value?.takeIf {
        it.length in 3..200 && it.isNotBlank() && !it.all(Char::isDigit) && !it.contains("0_resource_name")
    }

    fun create(candidate: LearnCandidate): LearnedRule {
        require(candidate.pkg.isNotBlank() && candidate.batch > 0 && candidate.step > 0) { "缺少主动录制证据" }
        val activity = candidate.activity?.takeIf { SnapshotPages.learningPageAllowed(candidate.pkg, it) }
            ?: error("缺少可确认的页面身份，请重新录制")
        fun field(name: String, value: String?) = value?.takeIf { it.isNotBlank() && it.length <= 200 }
            ?.let { "[$name=${JsonPrimitive(it)}]" }
        fun automaticLabel(name: String, value: String?): String? {
            if (value == null || value.length > 200 || candidate.skipType != SkipType.SPLASH.key ||
                !isDefaultLabel(value)) return field(name, value)
            // Keep the literal label, separators and unit. Only a known skip countdown may vary.
            val digits = Regex("[0-9]{1,2}").find(value) ?: return field(name, value)
            val pattern = "^" + Regex.escape(value.substring(0, digits.range.first)) + "[0-9]{1,2}" +
                Regex.escape(value.substring(digits.range.last + 1)) + "$"
            return "[$name~=${JsonPrimitive(pattern)}]"
        }
        val resourceId = candidate.viewId?.takeIf {
            it.length <= 200 && stableVid(it.substringAfterLast('/')) != null
        }
        // GKD vid is valid only for an ID that belongs to this package; plain Android IDs
        // must use exact native `id` matching instead of a vid that can never be extracted.
        val qualifiedVid = resourceId?.takeIf { it.startsWith("${candidate.pkg}:id/") }
            ?.substringAfter(":id/")?.let(::stableVid)
        val id = qualifiedVid ?: if (resourceId == null) stableVid(candidate.vid) else null
        val exactId = resourceId?.takeIf { id == null }
        val type = SkipType.of(candidate.skipType) ?: error("请选择规则分类")
        val region = candidate.region
        if (region != null) {
            require(candidate.strategy == LearnStrategy.REGION) { "区域规则不能移除页面标识或选点" }
            require(region.activity == activity && region.selector.isNotEmpty()) {
                "请补选页面或弹窗独有的标识，不能只凭坐标点击"
            }
            // v2.1.76：开屏区域规则以「屏幕根节点 + 屏幕百分比坐标」定位，页面由 Activity
            // 限定（matchTime 10s）——不要求再绑定某一帧素材的标识文案。
            val screenRoot = region.selector == SnapshotLearning.SCREEN_ROOT_SELECTOR
            val splashRoot = screenRoot && type == SkipType.SPLASH
            require(region.evidence.isNotEmpty() || splashRoot) {
                "请补选页面或弹窗独有的标识，不能只凭坐标点击"
            }
            // 开屏落点在页面根节点出现即命中（素材可能异步渲染）：允许 1~3 次重试；其它区域规则仍只执行一次。
            require(if (splashRoot) candidate.maximum in 1..3 else candidate.maximum == 1) {
                if (splashRoot) "开屏落点最多重试 3 次" else "区域规则每次只允许执行一次"
            }
            require(candidate.actionKind == ActionKind.CLICK_CENTER || candidate.actionKind == ActionKind.BACK) {
                "区域请使用坐标点击或返回，不要点击整个容器"
            }
        }
        val selector = region?.selector ?: when (candidate.strategy) {
            LearnStrategy.VIEW_ID -> field("vid", id) ?: field("id", exactId)
                ?: error("控件ID不稳定，请选择文案精确")
            LearnStrategy.TEXT -> field("text", candidate.text) ?: error("缺少文案")
            LearnStrategy.AUTO -> listOfNotNull(field("vid", id), field("id", exactId),
                automaticLabel("text", candidate.text), automaticLabel("desc", candidate.desc))
                .joinToString("").ifEmpty { error("没有稳定特征，请补充页面样本") }
            LearnStrategy.REGION -> error(if (candidate.text.isNullOrBlank() && candidate.vid.isNullOrBlank() && candidate.desc.isNullOrBlank())
                "只录到了位置。请重录，尽量点按钮上的文字或图标。"
                else "请选择下方的匹配方式，仅凭位置不能保存规则。")
            else -> error("请改用精确文案或控件 ID 匹配")
        } + field("name", candidate.className).orEmpty() + "[visibleToUser=true]" + candidate.targetQualifier
        require(candidate.actionKind in setOf(ActionKind.CLICK, ActionKind.CLICK_NODE, ActionKind.CLICK_CENTER,
            ActionKind.LONG_CLICK, ActionKind.LONG_CLICK_NODE, ActionKind.LONG_CLICK_CENTER,
            ActionKind.BACK, ActionKind.SWIPE_LEFT, ActionKind.SWIPE_ARG)) {
            "动作缺少演示证据，未生成规则"
        }
        require(candidate.maximum >= 0 && candidate.delayMs >= 0 && candidate.matchSeconds >= -1) { "次数和延迟不能为负数" }
        val swipe = swipeCoordinates(candidate.swipeDirection)
        return LearnedRule(
            id = "learned:${candidate.pkg}:${candidate.time}", source = RuleSource.LEARNED,
            pkg = candidate.pkg, appName = candidate.appName, activityIds = listOf(activity),
            category = when (type) {
                SkipType.SPLASH -> RuleCategory.SPLASH
                SkipType.LOCAL_AD, SkipType.SEGMENT_AD, SkipType.FEATURE, SkipType.OTHER -> RuleCategory.INAPP
                else -> RuleCategory.POPUP
            },
            skipType = type.key, matchSelector = selector, actionKind = candidate.actionKind,
            contextSelectors = (candidate.conditions + listOfNotNull(region?.evidence?.takeIf { it.isNotEmpty() })).distinct(),
            // Keep a chosen offset even when switching to Back and later editing back to tap.
            position = region?.position(),
            matchRoot = if (region != null) true else null,
            learnedRegion = region != null,
            resetMatch = if (region != null) "app" else "activity",
            learnedTap = candidate.tap.checked(),
            nativeActionMaximum = candidate.maximum.takeIf { it > 0 }, nativeActionCdMs = 1000,
            matchTimeMs = if (candidate.matchSeconds >= 0) candidate.matchSeconds.coerceAtMost(86400) * 1000
                else if (type == SkipType.SPLASH) 10000 else 0,
            actionDelayMs = candidate.delayMs,
            swipeStartX = swipe[0], swipeStartY = swipe[1], swipeEndX = swipe[2], swipeEndY = swipe[3],
            note = "${type.label} · 已确认"
        ).also { it.compile(); require(it.valid) { "规则编译失败，候选已保留" } }
    }
}
