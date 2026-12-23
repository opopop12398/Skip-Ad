package li.gkd.app.snapshot

import android.view.accessibility.AccessibilityEvent
import li.gkd.app.util.launchLogged
import li.gkd.app.appScope
import li.gkd.app.settings.SettingsRepository.settings
import li.gkd.selector.MatchOptions
import li.gkd.selector.NodeAdapter
import li.gkd.selector.Selector
import li.gkd.selector.SelectorCompileResult

private var tempEventSelector = "" to (null as Selector?)

private fun AccessibilityEvent.getEventAttr(name: String): Any? =
    when (name) {
        "name" -> className
        "desc" -> contentDescription
        "text" -> text
        else -> null
    }

private object A11yEventNodeAdapter : NodeAdapter<AccessibilityEvent>() {
    override fun getAttr(target: Any, name: String): Any? =
        when (target) {
            is AccessibilityEvent -> target.getEventAttr(name)
            is List<*> ->
                when (name) {
                    "size" -> target.size
                    else -> null
                }

            else -> null
        }

    override fun getInvoke(target: Any, name: String, args: List<Any>): Any? =
        when (target) {
            is List<*> ->
                when (name) {
                    "get" -> (args.singleOrNull() as? Int)?.let(target::getOrNull)
                    else -> null
                }

            else -> null
        }

    override fun getName(node: AccessibilityEvent): String? = node.className?.toString()

    override fun getChildCount(node: AccessibilityEvent): Int = 0

    override fun getChild(node: AccessibilityEvent, index: Int): AccessibilityEvent? = null

    override fun getParent(node: AccessibilityEvent): AccessibilityEvent? = null

    override fun getNodeKey(node: AccessibilityEvent): Any = node
}

/**
 * 事件驱动截图（GKD 引擎同款诊断能力：全局组 captureScreenshot——规则命中
 * 指定应用/事件选择器时自动落一张快照，供排查/分享）。与快照学习的采集
 * 通道（LearningOverlay → SnapshotCaptureHost）互不影响。
 */
fun captureScreenshotOnEvent(event: AccessibilityEvent) {
    if (!settings.value.captureScreenshot) return
    if (SnapshotCaptureHost.isCapturing) return
    if (event.packageName != settings.value.screenshotTargetAppId) return
    if (tempEventSelector.first != settings.value.screenshotEventSelector) {
        val result = Selector.compile(settings.value.screenshotEventSelector)
        tempEventSelector =
            settings.value.screenshotEventSelector to
                (result as? SelectorCompileResult.Success)?.value
    }
    val selector = tempEventSelector.second ?: return
    selector.match(event, A11yEventNodeAdapter, MatchOptions(fastQuery = false)).let {
        if (it == null) return
    }
    appScope.launchLogged {
        SnapshotCaptureHost.capture()
    }
}
