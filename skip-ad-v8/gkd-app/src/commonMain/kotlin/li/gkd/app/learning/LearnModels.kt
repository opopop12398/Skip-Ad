package li.gkd.app.learning

import kotlinx.serialization.Serializable
import li.gkd.selector.Selector

/** 规则分类。 */
enum class RuleCategory { SPLASH, POPUP, INAPP }

/** 规则来源。 */
enum class RuleSource { GKD, LTT, LEARNED, USER, TEXT }

/** 动作类型。 */
enum class ActionKind {
    CLICK,
    CLICK_CENTER,
    BACK,
    LONG_CLICK,
    LONG_CLICK_CENTER,
    GESTURE,
    SWIPE_LEFT,
    SWIPE_ARG,
    NONE,
    CLICK_NODE,
    LONG_CLICK_NODE;

    val isNodeOnly: Boolean get() = this == CLICK_NODE || this == LONG_CLICK_NODE
}

/** 自学习策略。 */
enum class LearnStrategy { AUTO, TEXT, TEXT_CONTAINS, VIEW_ID, REGION, STRUCTURE }

@Serializable
enum class TapRoute(val label: String) { AUTO("自动"), GESTURE("无障碍手势"), PRIVILEGED("特权输入") }

@Serializable
data class LearnedTap(val route: TapRoute = TapRoute.AUTO, val millis: Long = 120) {
    fun checked() = apply { require(millis in 1..499) { "点击时长应为 1 至 499 毫秒" } }
}

/** The selector describes a real view. Only a larger drawing surface needs a relative offset. */
@Serializable
data class MarkedRegion(val selector: String, val evidence: String, val activity: String,
    val x: Int? = null, val y: Int? = null) {
    fun position(): RulePosition? {
        if (x == null && y == null) return null
        require(x != null && y != null && x in 1..99999 && y in 1..99999) { "选点超出控件" }
        return RulePosition(left = "width * $x / 100000", top = "height * $y / 100000")
    }
}

/** 相对命中节点 rect 的落点算式（`width * 0.9` / `height/2`）。 */
data class RulePosition(
    val left: String? = null,
    val top: String? = null,
    val right: String? = null,
    val bottom: String? = null,
) {
    /** 把 `width * 0.9` / `height/2` 之类算式按命中节点宽高求值；不认识返回 null。 */
    fun eval(expr: String?, w: Int, h: Int): Float? {
        if (expr == null) return null
        val s = expr.replace(" ", "")
        val m = Regex("^(width|height)(?:\\*([-+]?[0-9]*\\.?[0-9]+)|/([0-9]*\\.?[0-9]+))?$")
            .find(s) ?: return null
        val base = if (m.groupValues[1] == "width") w.toFloat() else h.toFloat()
        val mul = m.groupValues[2]
        val div = m.groupValues[3]
        return when {
            mul.isNotEmpty() -> base * (mul.toFloatOrNull() ?: return null)
            div.isNotEmpty() -> {
                val d = div.toFloatOrNull() ?: return null
                if (d == 0f) null else base / d
            }
            else -> base
        }
    }
}

/** 自学习候选（用户手动点过、待确认的按钮）。 */
data class LearnCandidate(
    val pkg: String,
    val appName: String,
    val activity: String?,
    val text: String?,
    val viewId: String?,
    val vid: String?,
    val desc: String?,
    val className: String?,
    val bounds: IntArray,       // l,t,r,b 屏幕坐标
    val parentViewId: String?,
    val index: Int,
    val time: Long,
    var strategy: LearnStrategy = LearnStrategy.AUTO,
    /** 学到的这条属于哪一类。
     */
    val skipType: String = "splash",
    /** 确认这条规则时要执行的动作。 */
    var actionKind: ActionKind = ActionKind.CLICK,
    /** 录制学习里的第几步（0 = 手动候选，不参与顺序链）。 */
    val step: Int = 0,
    /** 录制轮次 id（= 录制开始时间戳），把不同轮次的步骤隔开。 */
    val batch: Long = 0L,
    val swipeDirection: String = "left",
    val matchSeconds: Long = -1L,
    val maximum: Int = 1,
    val delayMs: Long = 0L,
    val tap: LearnedTap = LearnedTap(),
    val region: MarkedRegion? = null,
    val conditions: List<String> = emptyList(),
    /** 限定当前快照目标，不作为独立页面标识。 */
    val targetQualifier: String = "",
) {
    internal fun sameSample(other: LearnCandidate): Boolean =
        batch > 0 && batch == other.batch && pkg == other.pkg && activity == other.activity &&
            className == other.className &&
            (if (viewId != null || other.viewId != null) viewId == other.viewId else vid == other.vid) &&
            text == other.text && desc == other.desc &&
            (actionKind == other.actionKind || actionKind in setOf(ActionKind.CLICK, ActionKind.CLICK_CENTER) &&
                other.actionKind in setOf(ActionKind.CLICK, ActionKind.CLICK_CENTER)) &&
            region == other.region && targetQualifier == other.targetQualifier &&
            (viewId != null || vid != null || text != null || desc != null || region != null)

    // StateFlow 会合并相等的列表；分类、匹配方式和动作都属于可编辑状态。
    override fun equals(other: Any?): Boolean = other is LearnCandidate && sameDraft(other) &&
        other.skipType == skipType && other.strategy == strategy && other.actionKind == actionKind &&
        other.text == text && other.viewId == viewId && other.vid == vid && other.desc == desc &&
        other.className == className && other.activity == activity && other.swipeDirection == swipeDirection &&
        other.appName == appName && other.bounds.contentEquals(bounds) &&
        other.parentViewId == parentViewId && other.index == index &&
        other.matchSeconds == matchSeconds && other.maximum == maximum && other.delayMs == delayMs &&
        other.tap == tap && other.region == region && other.conditions == conditions &&
        other.targetQualifier == targetQualifier && other.batch == batch && other.step == step &&
        other.time == time && other.pkg == pkg
    override fun hashCode(): Int = 31 * (31 * batch.hashCode() + time.hashCode()) + skipType.hashCode()
    internal fun sameDraft(other: LearnCandidate) = batch == other.batch && step == other.step &&
        time == other.time && pkg == other.pkg
}

/**
 * 一条学习/自定义规则（本模块使用的字段模型）。
 *
 * [nativeRuleJson]/[nativeGroupJson] 是无损的规则与组定义载荷（编辑与存储都用它），
 * [compiled] 是主选择器编译产物；运行时匹配由 GKD 原生订阅执行。
 */
data class LearnedRule(
    val id: String,
    val source: RuleSource,
    val category: RuleCategory,
    val pkg: String = "",
    val matchSelector: String,
    val appName: String = "",
    val groupName: String = "",
    val groupKey: Int = -1,
    val key: Int? = null,
    val preKeys: List<Int> = emptyList(),
    val activityIds: List<String>? = null,
    val skipType: String = "",
    val matchTimeMs: Long = 0,
    val matchDelayMs: Long = 0,
    val actionDelayMs: Long = 0,
    val actionKind: ActionKind = ActionKind.CLICK,
    val resetMatch: String = "activity",
    val fastQuery: Boolean = false,
    val swipeStartX: String = "",
    val swipeStartY: String = "",
    val swipeEndX: String = "",
    val swipeEndY: String = "",
    val swipeDurationMs: Long = 300,
    val note: String = "",
    val excludeAllMatches: List<String> = emptyList(),
    val position: RulePosition? = null,
    val contextSelectors: List<String> = emptyList(),
    val anyContextSelectors: List<String> = emptyList(),
    val nativeActionCdMs: Long? = null,
    val nativeActionMaximum: Int? = null,
    val matchRoot: Boolean? = null,
    val nativeMatchTimeMs: Long? = null,
    val learnedTap: LearnedTap? = null,
    val learnedRegion: Boolean = false,
    val createdAt: Long? = null,
    val nativeRuleJson: String? = null,
    val nativeGroupJson: String? = null,
    val nativeGroupIndex: Int? = null,
    val nativeRuleIndex: Int? = null,
) {
    val creationTime: Long? get() = createdAt?.takeIf { it > 0 }

    var compiled: Selector? = null
    var compiledContext: List<Selector> = emptyList()
    var compiledAnyContext: List<Selector> = emptyList()
    var compiledExcludeAll: List<Selector> = emptyList()
    var compileTried: Boolean = false
    var valid: Boolean = true

    fun compile() {
        if (compileTried) return
        compileTried = true
        compiled = if (matchSelector.isBlank()) null else SelectorCache.compile(matchSelector)
        compiledContext = compileConditions(contextSelectors)
        compiledAnyContext = compileConditions(anyContextSelectors)
        compiledExcludeAll = compileConditions(excludeAllMatches)
        if (compiled == null && actionKind != ActionKind.GESTURE) valid = false
    }

    private fun compileConditions(raw: List<String>): List<Selector> {
        val conditions = raw.mapNotNull { SelectorCache.compile(it) }
        // 条件不能编译时不执行，不能把无法判定的排除项当成未命中。
        if (conditions.size != raw.size) valid = false
        return conditions
    }

    override fun equals(other: Any?): Boolean = other is LearnedRule && other.id == id
    override fun hashCode(): Int = id.hashCode()
}
