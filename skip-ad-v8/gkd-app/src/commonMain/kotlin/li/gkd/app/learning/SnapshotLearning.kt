package li.gkd.app.learning

import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonPrimitive
import li.gkd.app.META
import li.gkd.app.matching.input.ForegroundDecision
import li.gkd.app.matching.input.ForegroundIdentity
import li.gkd.app.matching.input.ForegroundSource
import li.gkd.app.matching.input.ForegroundWindowTracker
import li.gkd.app.matching.input.MatchInput
import li.gkd.app.matching.input.MatchInputStream
import li.gkd.app.matching.input.MatchTimingPolicy
import li.gkd.app.util.monotonicTimeMillis

/** 页面身份与归属判定：手动采集允许金融页，仍不把 View 类当 Activity。 */
object SnapshotPages {
    fun learningPageAllowed(pkg: String, activity: String?, ownPackage: String = META.appId): Boolean {
        if (pkg == ownPackage || activity.isNullOrBlank()) return false
        if (activity.startsWith("$pkg.")) return true
        return !activity.startsWith("android.") &&
            !activity.startsWith("com.android.") && '.' in activity &&
            (activity.endsWith("Activity") || activity.endsWith("Fragment"))
    }
}

/** Metadata only. The previous root is not proof that its window is still on screen. */
internal data class SnapshotRoot(val pkg: String, val window: Int, val activity: String, val at: Long,
    val hostWindow: Int = window)

/** Keep only the last declared page and its current dialog, never UI content. */
internal class SnapshotPageHint {
    private var last: SnapshotRoot? = null
    private var lastEvent = Long.MIN_VALUE
    private var windowObservedAt = Long.MIN_VALUE
    private val known = linkedMapOf<Int, SnapshotRoot>()

    @Synchronized fun forWindow(pkg: String, window: Int, now: Long): SnapshotRoot? =
        known[window]?.takeIf { it.pkg == pkg && now - it.at in 0L..120_000L }

    @Synchronized fun observe(window: Int, pkg: String, activity: String?, time: Long, observedAt: Long = time) {
        if (time < lastEvent || pkg.isBlank() || window < 0) return
        lastEvent = time
        windowObservedAt = observedAt
        val old = last
        last = when {
            activity != null && SnapshotPages.learningPageAllowed(pkg, activity) ->
                SnapshotRoot(pkg, window, activity, observedAt)
            activity == null && old?.pkg == pkg ->
                old.copy(window = window)
            else -> null
        }
        val next = last
        if (next == null || old?.pkg != next.pkg || old.activity != next.activity) known.clear()
        if (next != null) {
            known[window] = next
            while (known.size > 8) known.remove(known.keys.first())
        }
    }

    @Synchronized fun current(confirmed: SnapshotRoot? = null): SnapshotRoot? {
        val hint = last ?: return confirmed
        return if (confirmed == null || windowObservedAt > confirmed.at) hint else confirmed
    }
    @Synchronized fun clear() { last = null; known.clear() }
}

/**
 * 页面/窗口准入边界的快照学习子集：只保留会话证据（窗口归属与前台确认），
 * 不做规则查询、节点读取或动作。
 */
internal class LearningWindowInput(
    initial: ForegroundIdentity = ForegroundIdentity("com.android.systemui"),
    private val now: () -> Long = ::monotonicTimeMillis,
) {
    val inputs = MatchInputStream(initial, now)
    private var windows = ForegroundWindowTracker()
    var page: Any = Any()
        private set
    var latestState: Any = Any()
        private set
    private var latestStateTime: Long? = null
    val foreground: ForegroundDecision get() = inputs.foregroundSnapshot()

    private fun invalidatePage() { page = Any() }

    private fun observe(source: ForegroundSource, identity: ForegroundIdentity,
        windowId: Int, policy: MatchTimingPolicy, sourceTime: Long? = null): ForegroundDecision {
        val result = inputs.accept(MatchInput.Foreground(source, identity, windowId), policy, sourceTime)
        return checkNotNull(result.foreground)
    }

    fun windowState(windowId: Int, appId: String, activity: String?, sourceTime: Long,
        policy: MatchTimingPolicy) {
        latestState = Any()
        latestStateTime = sourceTime
        val foreground = foreground
        val identity = activity?.let { ForegroundIdentity(appId, it) }
            ?: windows.knownIdentity(windowId, appId)
            ?: foreground.pending?.takeIf { it.appId == appId }
            ?: foreground.confirmed.takeIf { it.appId == appId }
            ?: ForegroundIdentity(appId)
        val windowChanged = windows.observeState(windowId, identity)
        if (windowChanged) invalidatePage()
        if (activity != null) observe(ForegroundSource.Accessibility, identity, windowId, policy, sourceTime)
    }

    fun isStale(sourceTime: Long): Boolean = latestStateTime?.let { sourceTime < it } == true

    val windowKnown: Boolean get() = windows.identity != null

    fun isCurrentWindow(windowId: Int, appId: String?): Boolean =
        windows.isCurrentKnownWindow(windowId, appId)

    /** Recording uses the confirmed window, never a remembered Activity. */
    fun captureActivity(appId: String, windowId: Int): String? =
        foreground.takeIf { it.pending == null && it.confirmed.appId == appId &&
            isCurrentWindow(windowId, appId) }?.confirmed?.activityId

    fun acceptRoot(expectedPage: Any, windowId: Int, appId: String,
        policy: MatchTimingPolicy): Boolean {
        if (page !== expectedPage) return false
        if (windows.observeRoot(windowId, appId, foreground.confirmed)) invalidatePage()
        val identity = windows.identity ?: return false
        val decision = observe(ForegroundSource.Nodes, identity, windowId, policy)
        return decision.pending == null && decision.confirmed.appId == appId
    }

    /** Pause drops node/page ownership and evidence about already observed windows. */
    fun pause() {
        invalidatePage()
        latestState = Any()
        windows = ForegroundWindowTracker()
    }
}

/** Session-local window evidence. No rule queries, node reads or actions on window events. */
internal class SnapshotWindow(val includeImage: Boolean = false,
    private val now: () -> Long = { monotonicTimeMillis() }) {
    private val input = LearningWindowInput(now = now)
    private val policy = MatchTimingPolicy()
    @Volatile private var previous: SnapshotRoot? = null
    // A declared page and its dialog are two different windows. Keep both even when
    // Android repeats the host event after the dialog has already taken focus.
    private var host: SnapshotRoot? = null
    private var dialog: Int? = null

    fun hostFor(pkg: String, window: Int): SnapshotRoot? = host?.takeIf {
        it.pkg == pkg && (window == it.window || window == dialog)
    }

    fun hostWindow(pkg: String): Int? = host?.takeIf { it.pkg == pkg }?.window
    private data class Reading(val id: Int, val pkg: String, val backing: Int?)
    @Volatile private var readingWindow: Reading? = null
    @Volatile var backingRevision = 0L
        private set

    fun reading(id: Int, pkg: String) {
        readingWindow = Reading(id, pkg, hostFor(pkg, id)?.window?.takeIf { it != id })
    }
    private var readingWindows = emptySet<Int>()
    private val windowRevisions = hashMapOf<Int, Long>()
    @Synchronized fun trackWindows(ids: Set<Int>) { readingWindows = ids; windowRevisions.clear() }
    @Synchronized fun revision(id: Int) = windowRevisions[id] ?: 0L
    @Synchronized fun endRead() { readingWindow = null; readingWindows = emptySet(); windowRevisions.clear() }
    // Main thread: invalidate each detached backing layer, not the focused popup.
    @Synchronized fun backingChanged(id: Int, pkg: String?): Boolean {
        val source = readingWindow ?: return false
        if (id == source.id || pkg != source.pkg || (id != source.backing && id !in readingWindows)) return false
        backingRevision++
        windowRevisions[id] = (windowRevisions[id] ?: 0L) + 1
        return true
    }
    fun allowsTextRefresh(id: Int, pkg: String?): Boolean {
        val source = readingWindow ?: return false
        return id >= 0 && source.id == id && source.pkg == pkg
    }

    /**
     * 读取期间，目标应用以外的窗口内容刷新（状态栏时钟 / 网速 / 输入法等）不改变目标页面，
     * 不应使「节点树 ↔ 截图」的配对失效；真实切页仍由窗口切换事件判定。
     */
    fun foreignRefresh(id: Int, pkg: String?): Boolean {
        val source = readingWindow ?: return false
        return pkg != source.pkg && id != source.backing && id !in readingWindows
    }

    fun attach(root: SnapshotRoot?, declared: SnapshotRoot? = null) {
        previous = root
        host = declared?.takeIf { it.pkg == root?.pkg && it.activity == root.activity &&
            now() - it.at in 0L..120_000L &&
            SnapshotPages.learningPageAllowed(it.pkg, it.activity) }?.let { it.copy(window = it.hostWindow) }
        dialog = root?.window?.takeIf { host != null && it != host?.window }
    }

    var rejection: String? = null
        private set

    fun observe(window: Int, pkg: String, activity: String?, time: Long, launcher: Boolean = false) {
        if (window < 0 || pkg.isBlank() || input.isStale(time)) return
        if (!launcher && pkg != "com.android.systemui") {
            if (activity != null || host?.pkg != pkg) {
                val next = activity?.takeIf { SnapshotPages.learningPageAllowed(pkg, it) }
                if (host?.window != window || host?.activity != next || host?.pkg != pkg) dialog = null
                host = next?.let { SnapshotRoot(pkg, window, it, now()) }
            } else if (window != host?.window) dialog = window
        } else if (window == host?.window || window == dialog) {
            host = null
            dialog = null
        }
        // Recents can be the last reported window before the previous dialog regains focus.
        // Keep the hint for the same underlying Activity, never for a different page or reused ID.
        previous?.let { old ->
            val compatible = if (pkg == old.pkg) {
                if (activity != null) activity == old.activity else window == old.window
            } else window != old.window && (launcher || pkg == "com.android.systemui")
            if (!compatible) previous = null
        }
        input.windowState(window, pkg, activity, time, policy)
    }

    /** Only the root already obtained by the user's snapshot can confirm this window. */
    fun confirm(pkg: String, window: Int, focused: (Int) -> Boolean = { false }): String? {
        rejection = null
        fun reject(reason: String): String? { rejection = reason; return null }
        if (window < 0 || pkg.isBlank()) return reject("invalid_window")
        val current = input.isCurrentWindow(window, pkg)
        if (current && input.acceptRoot(input.page, window, pkg, policy)) {
            val activity = input.captureActivity(pkg, window)
            if (activity != null) return if (SnapshotPages.learningPageAllowed(pkg, activity)) activity else reject("activity_namespace")
        }
        hostFor(pkg, window)?.let { page ->
            return if (focused(window)) page.activity else reject("focus_unconfirmed")
        }
        // A restored dialog may emit only its View class, or no state event at all.
        // Do not write the handoff back as a new event or let it seed another window.
        val old = previous ?: return reject(if (input.windowKnown && !current) "window_changed" else "missing_activity")
        if (old.pkg != pkg || old.window != window) return reject("previous_window_mismatch")
        if (!SnapshotPages.learningPageAllowed(pkg, old.activity)) return reject("activity_namespace")
        if (now() - old.at !in 0L..120_000L) return reject("previous_window_expired")
        if (!focused(window)) return reject("focus_unconfirmed")
        return old.activity
    }
}

internal object SnapshotLearning {
    private fun AiSnapshotNode.value(key: String) = attr[key]?.jsonPrimitive?.contentOrNull?.takeIf { it.isNotBlank() && it.length <= 200 }
    private fun AiSnapshotNode.usable() = value("visibleToUser") == "true" && value("enabled") == "true" &&
        value("editable") != "true" && attr.int("width") > 0 && attr.int("height") > 0
    /**
     * v2.1.76：点选命中面放宽——部分自定义控件/旧快照缺 enabled 或 visibleToUser 字段，
     * 或瞬时不可用（enabled=false）却仍接收触摸（如开屏跳过钮）；它们依旧应该能被选中，
     * 按「可用 > 不可用」排序即可，不再一律判为「这里没有可定位的页面区域」。
     */
    private fun AiSnapshotNode.laidOut() = value("visibleToUser") != "false" && value("editable") != "true" &&
        attr.int("width") > 0 && attr.int("height") > 0
    private fun AiSnapshotNode.enabledNode() = value("enabled") != "false"
    private fun AiSnapshotNode.small(w: Int, h: Int) = attr.int("width") <= w * .42 && attr.int("height") <= h * .18
    private val genericIds = setOf("root", "content", "container", "contentview", "image", "imageview",
        "button", "button1", "button2", "button3", "text1", "text2", "title", "message")
    private val closeId = Regex("(?:^|_)(?:close|dismiss|cancel)(?:_|$)", RegexOption.IGNORE_CASE)
    private fun AiSnapshotNode.controlId(): String? = LearnedRuleFactory.stableVid(
        value("id")?.substringAfterLast('/') ?: value("vid"))?.takeUnless { it.lowercase() in genericIds }

    /**
     * 可作规则目标/页面标识的语义控件：排除全屏窗口容器、WebView/SurfaceView、无特征包装层；
     * 纯广告容器 id 只有可点击时才当按钮（参考实现同口径，避免把整块广告位当作可点目标）。
     */
    private fun AiSnapshotNode.stable(root: AiSnapshotNode): Boolean {
        if (pid < 0 || (attr.int("left") <= root.attr.int("left") && attr.int("top") <= root.attr.int("top") &&
                attr.int("right") >= root.attr.int("right") && attr.int("bottom") >= root.attr.int("bottom") &&
                value("name")?.endsWith("Button") != true && value("name")?.endsWith("TextView") != true)) return false
        val name = value("name").orEmpty()
        if (name.endsWith("WebView") || name.endsWith("SurfaceView")) return false
        val label = value("text") != null || value("desc") != null
        val id = controlId()
        if (id != null && closeId.containsMatchIn(id)) return true
        if (id != null && (id.endsWith("_container", true) || id.endsWith("_layout", true) ||
                id.equals("popup_dialog", true) || id.equals("adcontainer", true))) return false
        if (attr.int("childCount") > 0 && !label && value("clickable") != "true") return false
        return label || id != null && (!adId.containsMatchIn(id) || value("clickable") == "true")
    }
    /** 与 `[visibleToUser=true]` 选择器口径一致：只数运行时真正会命中的节点。 */
    private fun AiSnapshot.countVisible(key: String, match: (String) -> Boolean) =
        nodes.count { it.value("visibleToUser") == "true" && it.value(key)?.let(match) == true }
    private val adId = Regex("(?i)(?:^|_)(?:ad|ads|advert|splash|interstitial|promotion)(?:_|$)|splashad|adcontainer|adlayout")
    private val updateHeading = Regex("""^(发现新版本|检测到新版本|有新版本|版本更新|更新提示|版本升级|升级提示|检查到更新)[\s:：]*[vV]?\s*\d+(?:\.\d+)+(?:[-_+][a-zA-Z0-9.]+)?\s*$""")

    /** 只有已识别的「发现新版本 3.2.1」类标题允许退化成前缀匹配，避免把版本号写死进规则。 */
    private fun markerSelector(key: String, value: String, nodes: List<AiSnapshotNode>): String? {
        val prefix = if (key == "text" || key == "desc") updateHeading.matchEntire(value)?.groupValues?.get(1) else null
        if (prefix == null) return "[$key=${JsonPrimitive(value)}][visibleToUser=true]"
        if (nodes.count { it.value("visibleToUser") == "true" &&
                it.attr[key]?.jsonPrimitive?.contentOrNull?.startsWith(prefix) == true } != 1) return null
        return "[$key^=${JsonPrimitive(prefix)}][visibleToUser=true]"
    }
    private val clues = listOf("扭一扭", "扭动手机", "摇一摇", "点击或上滑", "第三方应用", "跳过广告", "滑动查看详情", "广告剩余", "Shake")
    /**
     * v2.1.76：创意专属互动文案——只描述当前这一帧广告素材（换素材就不存在）。
     * 旧行为把它们写进 rules 的页面标识硬条件（如 [text*="摇一摇"]），换一个开屏
     * 创意整条规则就不触发（用户反馈：易校园快照「规则生成了不触发」）。现在只用
     * 它们判定「这是开屏广告」，不再作为硬性条件。
     */
    private val creativeClues = setOf("扭一扭", "扭动手机", "摇一摇", "点击或上滑", "滑动查看详情", "Shake")
    private val prompts = listOf(
        SkipType.UPDATE to Regex("发现新版本|检测到新版本|有新版本|版本更新|更新提示|版本升级|立即更新|立即升级|检查到更新|升级提示"),
        SkipType.REVIEW to Regex("去评价|去评分|给个好评|给我们评分|给我们评价|评价一下|满意度调查|邀请您评价"),
        SkipType.FEATURE to Regex("完善身份|补充身份|完善个人信息|完善资料|稍后认证|立即认证"),
        SkipType.NOTIFY to Regex("公告|重要通知|开启通知|消息提醒|通知权限"),
        SkipType.OTHER to Regex("促销|限时优惠|限时折扣|限时活动|新人专享|新人礼包|领取优惠券|福利来袭"),
        SkipType.TEEN to Regex("青少年模式|未成年人模式"),
        SkipType.PERMISSION to Regex("权限申请|申请权限|权限说明"),
        SkipType.LOCATION to Regex("开启定位|获取位置")
    )
    private val promptIds = listOf(
        SkipType.UPDATE to Regex("upgrade|update|new_version"), SkipType.REVIEW to Regex("review|rating|rate_us"),
        SkipType.FEATURE to Regex("identity|complete_profile"), SkipType.NOTIFY to Regex("notice|announcement"),
        SkipType.OTHER to Regex("promotion|coupon|campaign|poster|benefit")
    )
    // Inline dialogs share a window with the home page. Keep evidence inside the nearest panel,
    // but still check uniqueness against the entire window that GKD will query.
    private fun panelNodes(tree: AiSnapshot, target: AiSnapshotNode): List<AiSnapshotNode> {
        val byId = tree.nodes.associateBy { it.id }
        fun ancestors(node: AiSnapshotNode) = generateSequence(node) { byId[it.pid] }.take(32)
        val panel = ancestors(target).drop(1).firstOrNull { node ->
            val name = node.value("vid").orEmpty() + " " + node.value("name").orEmpty()
            name.contains("dialog", true) || name.contains("popup", true) || name.contains("bottom_sheet", true)
        } ?: return tree.nodes
        return tree.nodes.filter { node -> ancestors(node).any { it.id == panel.id } }
    }
    private fun prompt(tree: AiSnapshot, target: AiSnapshotNode, panel: List<AiSnapshotNode>): Pair<String, SkipType>? {
        val visible = tree.nodes.filter { it.value("visibleToUser") == "true" }
        for (key in listOf("text", "desc", "vid")) {
            val hits = panel.mapNotNull { node ->
                if (node.id == target.id || !node.usable()) return@mapNotNull null
                val value = node.value(key)?.takeIf { it.length in 2..60 } ?: return@mapNotNull null
                val type = if (key == "vid") {
                    val id = LearnedRuleFactory.stableVid(value)?.lowercase() ?: return@mapNotNull null
                    if (listOf("dialog", "popup", "title", "prompt", "poster").none(id::contains)) return@mapNotNull null
                    promptIds.firstOrNull { it.second.containsMatchIn(id) }?.first
                } else prompts.firstOrNull { it.second.containsMatchIn(value) }?.first ?: SkipType.OTHER.takeIf {
                    val id = node.value("vid").orEmpty().lowercase()
                    "title" in id && ("dialog" in id || "popup" in id || panel.size < tree.nodes.size) &&
                        node.value("clickable") != "true" && value.length >= 4 && !value.all(Char::isDigit)
                }
                if (type == null || visible.count { it.value(key) == value } != 1) return@mapNotNull null
                val marker = markerSelector(key, value, visible) ?: return@mapNotNull null
                node to (marker to type)
            }
            // Prefer siblings in the same panel, then a heading rather than another action.
            hits.minWithOrNull(compareBy({ it.first.pid != target.pid }, { it.first.value("clickable") == "true" }))
                ?.let { return it.second }
        }
        return null
    }
    /** marker=可写进规则的通用页面标识（null=没有不绑定素材的标识）；splash=判定为开屏广告。 */
    private data class AdEvidence(val marker: String?, val splash: Boolean)

    private fun evidence(tree: AiSnapshot, excluding: Int, panel: List<AiSnapshotNode>): AdEvidence? {
        val visible = panel.filter { it.id != excluding && it.usable() }
        for (node in visible) for (key in listOf("text", "desc")) {
            val text = node.value(key) ?: continue
            if (text == "广告" && tree.countVisible(key) { it == text } == 1)
                return AdEvidence("[$key=${JsonPrimitive(text)}][visibleToUser=true]", false)
        }
        for (node in visible) {
            val id = node.value("vid") ?: continue
            if (adId.containsMatchIn(id) && tree.countVisible("vid") { it == id } == 1)
                return AdEvidence("[vid=${JsonPrimitive(id)}][visibleToUser=true]",
                    id.contains("splash", true) || tree.activityId.orEmpty().contains("splash", true))
        }
        for (node in visible) for (key in listOf("text", "desc")) {
            val text = node.value(key) ?: continue
            val clue = clues.firstOrNull { it in text } ?: continue
            if (tree.countVisible(key) { it.contains(clue) } == 1) {
                val marker = if (clue in creativeClues) null else "[$key*=${JsonPrimitive(clue)}][visibleToUser=true]"
                return AdEvidence(marker, true)
            }
        }
        return null
    }

    fun pick(tree: AiSnapshot, x: Int, y: Int, w: Int, h: Int, pointOnly: Boolean,
        within: Set<Int>? = null): AiSnapshotNode? {
        if (x !in 0 until w || y !in 0 until h) return null
        fun contains(n: AiSnapshotNode) = x in n.attr.int("left") until n.attr.int("right") &&
            y in n.attr.int("top") until n.attr.int("bottom")
        if (tree.nodes.any { it.value("editable") == "true" && contains(it) }) return null
        val root = tree.nodes.first()
        // 可见且布局有效即可参与点选（含瞬时 enabled=false / 缺字段的自绘按钮），
        // 排序：小控件 > 大容器、可用 > 暂不可用；同面积时优先有文字/ID/clickable 的节点，
        // 最后才按层级取最深——避免选到同边界里没有特征的包装子节点。
        val hits = tree.nodes.filter { n -> (within == null || n.id in within) && n.laidOut() && contains(n) }
        return hits.minWithOrNull(compareBy<AiSnapshotNode> {
            val small = it.small(w, h)
            when {
                !pointOnly && small && it.enabledNode() && it.stable(root) -> 0
                small && it.enabledNode() -> 1
                small -> 2
                it.enabledNode() && it.stable(root) -> 3
                else -> 4
            }
        }.thenBy { it.attr.int("width").toLong() * it.attr.int("height") }
            .thenBy { if (it.stable(root)) 0 else 1 }
            .thenBy { if (it.value("clickable") == "true") 0 else 1 }
            .thenByDescending { it.attr.int("depth") })
    }

    fun anchor(tree: AiSnapshot, x: Int, y: Int, w: Int, h: Int, targetId: Int? = null): String {
        val target = targetId?.let { id -> tree.nodes.firstOrNull { it.id == id } }
        val panel = target?.let { panelNodes(tree, it) }
        val within = panel?.takeIf { it.size < tree.nodes.size }?.mapTo(hashSetOf()) { it.id }
        val node = pick(tree, x, y, w, h, false, within) ?: error("请选择弹窗或页面内可辨认的标题或标识")
        require(node.id != targetId) { "标识须独立于操作目标，请另选标题或控件" }
        val key = listOf("text", "desc", "vid").firstOrNull { key ->
            val value = node.value(key) ?: return@firstOrNull false
            value.length in 2..60 && value !in setOf("关闭", "确定", "取消", "返回", "首页", "搜索", "content") &&
                !value.all(Char::isDigit) && tree.countVisible(key) { it == value } == 1
        } ?: error("标识为空、太常见或有重复，请另选独有标题或控件")
        return markerSelector(key, checkNotNull(node.value(key)), tree.nodes)
            ?: error("更新标题有重复，请另选独有标识")
    }

    /** Replay the generated native document against detached nodes, never the live application. */
    fun verify(tree: AiSnapshot, targetId: Int, candidate: LearnCandidate) {
        require(tree.appId == candidate.pkg && tree.activityId == candidate.activity) { "快照页面与草稿不一致" }
        verify(tree, targetId, LearnedRuleFactory.create(candidate))
    }

    fun verify(tree: AiSnapshot, targetId: Int, rule: LearnedRule) {
        require(tree.appId == rule.pkg && rule.activityIds == listOf(tree.activityId)) { "请保留快照限定页面" }
        require(tree.complete) { "控件树不完整，请重新采集" }
        val adapter = AiSnapshotAdapter(tree)
        // v2.1.76：开屏区域规则以屏幕根节点 + 百分比坐标定位（不写死素材几何），
        // 回放时目标即根节点；其它规则仍要求命中选中的那个控件。
        val rootAnchored = rule.learnedRegion && rule.matchSelector == SCREEN_ROOT_SELECTOR &&
            SkipType.of(rule.skipType) == SkipType.SPLASH
        if (rule.contextSelectors.isEmpty() && !rootAnchored) {
            val target = tree.nodes.singleOrNull { it.id == targetId }
                ?: error("目标控件不存在")
            require(!rule.learnedRegion && rule.position == null && target.stable(tree.nodes.first()) &&
                (LearnedRuleFactory.stableVid(target.value("vid")) != null ||
                    target.value("id")?.let { LearnedRuleFactory.stableVid(it.substringAfterLast('/')) } != null ||
                    listOfNotNull(target.value("text"), target.value("desc")).any(LearnedRuleFactory::isDefaultLabel) ||
                    SkipType.of(rule.skipType) != SkipType.SPLASH &&
                        listOfNotNull(target.value("text"), target.value("desc")).isNotEmpty()) &&
                target.usable() &&
                rule.actionKind in setOf(ActionKind.CLICK, ActionKind.CLICK_NODE, ActionKind.CLICK_CENTER) &&
                listOf("vid", "id", "text", "desc").any { key ->
                    val value = target.value(key) ?: return@any false
                    val selector = SelectorCache.compile("[$key=${JsonPrimitive(value)}]") ?: return@any false
                    // A target identity must actually be part of the saved selector, not just the captured node.
                    rule.matchSelector.orEmpty().contains("[$key=${JsonPrimitive(value)}]") &&
                        selector.match(target, adapter) != null
                }) { "区域、通用目标或非点击动作仍须独立页面标识" }
        }
        val document = GkdRuleDocument.fromModels(listOf(rule))
        val hit = reviewAiCandidate(
            tree,
            setOf(if (rootAnchored) adapter.root.id else targetId),
            document.toString(),
            requireUniqueLearningTarget = true,
        ).single()
        require(hit.selected && !hit.incomplete) { "规则没有完整且唯一地命中选定目标，请重选或重拍" }
    }

    fun draft(tree: AiSnapshot, x: Int, y: Int, w: Int, h: Int, pointOnly: Boolean, now: Long,
        controlsOnly: Boolean = false): LearnCandidate {
        val node = pick(tree,x,y,w,h,pointOnly) ?: error("这里没有可定位的页面区域，请重新选择")
        val a = node.attr
        val activity = tree.activityId?.takeIf { SnapshotPages.learningPageAllowed(tree.appId, it) }
            ?: error("页面受保护或缺少页面身份，请重新录制；无法确认归属时可改用手动创建规则 / 强制坐标")
        val bounds = intArrayOf(a.int("left"), a.int("top"), a.int("right"), a.int("bottom"))
        val small = node.small(w,h)
        val semantic = !pointOnly && node.stable(tree.nodes.first())
        require(!controlsOnly || (!pointOnly && (small || semantic))) {
            "这里没有独立可辨认控件，请另选目标或改用画面定格"
        }
        val panel = panelNodes(tree, node)
        val prompt = prompt(tree, node, panel)
        val ad = if (prompt == null) evidence(tree, node.id, panel) else null
        val marker = prompt?.first ?: ad?.marker
        val adInSkipCorner = ad != null && y < h / 5 && x > w / 2
        val fallback = when {
            activity.contains("splash",true) || ad?.splash == true || adInSkipCorner -> SkipType.SPLASH.key
            ad != null -> SkipType.FULL_AD.key
            else -> SkipType.OTHER.key
        }
        val id = node.value("id")
        val text = node.value("text")
        val desc = node.value("desc")
        val parent = tree.nodes.find { it.id == node.pid }
        // Bare "跳过" is also used by onboarding. A genuine countdown still needs the
        // variable-digit selector so two simultaneous timers cannot look artificially unique.
        val countdown = listOfNotNull(text, desc).any { it.any(Char::isDigit) && LearnedRuleFactory.isDefaultLabel(it) }
        val base = LearnCandidate(tree.appId, tree.appId, activity, text, id, node.value("vid"), desc,
            node.value("name"), bounds, parent?.value("id"), a.int("index"), now,
            skipType = prompt?.second?.key ?: LearnedRuleFactory.guessType(text,id,desc,fallback).let {
                if (it == SkipType.SPLASH.key && fallback == SkipType.OTHER.key && !countdown) fallback else it
            },
            actionKind = if (node.value("clickable") == "true") ActionKind.CLICK else ActionKind.CLICK_CENTER,
            step = 1, batch = now, conditions = listOfNotNull(marker))

        // Replay only detached nodes. Even disabled duplicates count because GKD does not filter enabled.
        val adapter = AiSnapshotAdapter(tree)
        fun unique(selector: li.gkd.selector.Selector): Boolean = selector.match(node,adapter)?.id == node.id &&
            tree.nodes.none { it.id != node.id && selector.match(it,adapter) != null }
        var predicate: String? = null
        if (semantic) {
            // 优先收敛到最简单的唯一身份（控件 ID → 文案 → 描述），比「所有特征 AND 在一起」
            // 更耐版本变化：下次同类界面文案/结构稍有变化仍能命中（参考实现同口径）。
            if (listOfNotNull(text, desc).none(LearnedRuleFactory::isDefaultLabel)) {
                fun uniqueCandidate(item: LearnCandidate) =
                    unique(checkNotNull(LearnedRuleFactory.create(item).compiled))
                if (node.controlId() != null) {
                    val byId = base.copy(strategy = LearnStrategy.VIEW_ID)
                    if (uniqueCandidate(byId)) return byId
                }
                if (text != null && !text.all(Char::isDigit) && updateHeading.matchEntire(text) == null) {
                    val byText = base.copy(strategy = LearnStrategy.TEXT)
                    if (uniqueCandidate(byText)) return byText
                }
                if (desc != null && !desc.all(Char::isDigit) && updateHeading.matchEntire(desc) == null) {
                    val byDesc = base.copy(text = null, viewId = null, vid = null)
                    if (uniqueCandidate(byDesc)) return byDesc
                }
            }
            val initial = LearnedRuleFactory.create(base)
            if (unique(checkNotNull(initial.compiled))) return base
            val qualifiers = buildList {
                a["clickable"]?.jsonPrimitive?.booleanOrNull?.let { add("[clickable=$it]") }
                a["depth"]?.jsonPrimitive?.intOrNull?.let { add("[depth=$it]") }
                LearnedRuleFactory.stableVid(parent?.value("vid"))?.let { add("[parent.vid=${JsonPrimitive(it)}]") }
                add("[index=${base.index}]")
            }
            var suffix = ""
            for (field in qualifiers) {
                suffix += field
                val selector = checkNotNull(SelectorCache.compile(initial.matchSelector + suffix)) { "目标条件无效，请重新选点" }
                if (unique(selector)) return base.copy(targetQualifier = suffix)
            }
            // Geometry must narrow the last structural match, not reintroduce excluded nodes.
            predicate = initial.matchSelector + suffix
        }
        val region = run {
            require(!controlsOnly || small) { "未找到唯一控件，请另选目标或改用画面定格" }
            require(tree.complete) { "控件树不完整，无法核对区域，请重拍或选择有文字的控件" }
            require(bounds[0] >= 0 && bounds[1] >= 0 && bounds[2] <= w && bounds[3] <= h) { "区域超出画面，请重新选择" }
            val name = node.value("name") ?: error("缺少控件类型")
            // A splash activity and the target's own dimensions are not independent ad evidence.
            val guard = marker.orEmpty()
            fun fraction(v: Int, start: Int, size: Int) = ((v-start)*100000L/size).toInt().coerceIn(1,99999)
            // 稳定的控件或其直接父容器可在尺寸变化后仍定位到同一落点；动作目标不变。
            val relative = when {
                pointOnly && node.stable(tree.nodes.first()) && node.controlId() != null ->
                    LearnedRuleFactory.create(base.copy(strategy = LearnStrategy.VIEW_ID)).matchSelector
                predicate == null && parent != null && parent.pid >= 0 && parent.controlId() != null &&
                    LearnedRuleFactory.stableVid(parent.value("vid")) != null ->
                    "[name=${JsonPrimitive(name)}][visibleToUser=true][parent.vid=${JsonPrimitive(parent.value("vid"))}][index=${base.index}]"
                else -> null
            }?.takeIf { unique(checkNotNull(SelectorCache.compile(it))) }
            if (base.skipType == SkipType.SPLASH.key) {
                // v2.1.76：开屏区域规则改为「屏幕根节点 + 屏幕百分比坐标」——不写死这一帧素材的
                // 控件几何（旧规则把 [left=…][width=…][childCount=…] 抄进选择器：换一个广告
                // 创意 / 分辨率就永远匹配不上，规则形同不存在）。
                val root = adapter.root
                val rootLeft = root.attr.int("left")
                val rootTop = root.attr.int("top")
                val rootWidth = root.attr.int("width")
                val rootHeight = root.attr.int("height")
                require(rootWidth > 0 && rootHeight > 0) { "屏幕根节点尺寸无效，请重新拍摄" }
                MarkedRegion("[parent=null]", guard, activity,
                    fraction(x, rootLeft, rootWidth), fraction(y, rootTop, rootHeight))
            } else {
                val selector = relative ?: buildString {
                    // enabled is available during capture, not in GKD's native selector schema.
                    append(predicate ?: "[name=${JsonPrimitive(name)}][visibleToUser=true]")
                    if (predicate == null) LearnedRuleFactory.stableVid(node.value("vid"))?.let { append("[vid=${JsonPrimitive(it)}]") }
                    for (key in listOf("left", "top", "width", "height", "childCount")) append("[$key=${a.int(key)}]")
                    if (predicate == null) append("[index=${base.index}]")
                }
                if (small && !pointOnly) MarkedRegion(selector, guard, activity)
                else MarkedRegion(selector, guard, activity, fraction(x,bounds[0],a.int("width")), fraction(y,bounds[1],a.int("height")))
            }
        }
        // 根节点定位的开屏区域规则只依赖整棵树唯一的屏幕根，不再对选中节点做几何唯一性回放。
        if (region.selector != SCREEN_ROOT_SELECTOR) {
            require(unique(checkNotNull(SelectorCache.compile(region.selector)))) {
                "多个控件的特征和区域重叠，无法区分。请在快照上重新选点或重新采集"
            }
        }
        val result = base.copy(strategy = LearnStrategy.REGION, actionKind = ActionKind.CLICK_CENTER,
            region = region, conditions = emptyList())
        // 开屏落点规则以屏幕根节点定位：页面一出现就命中，此时广告素材/跳过钮可能尚未渲染完成。
        // 一次性点击太早命中会烧掉配额（用户看到「规则不生效」）；默认 300ms 延迟 + 最多 3 次重试，
        // 覆盖异步加载的广告素材（每次冷却 1000ms，整体仍在 matchTime 10s 内）。
        return if (region.selector == SCREEN_ROOT_SELECTOR && base.skipType == SkipType.SPLASH.key)
            result.copy(delayMs = maxOf(result.delayMs, 300L), maximum = maxOf(result.maximum, 3))
        else result
    }

    /** 开屏区域定位的根节点选择器（与「手动创建规则 → 强制坐标」同一基准）。 */
    internal const val SCREEN_ROOT_SELECTOR = "[parent=null]"
}
