package li.gkd.app.learning

import android.accessibilityservice.AccessibilityService
import android.content.ComponentName
import android.graphics.Bitmap
import android.os.Build
import android.os.SystemClock
import android.util.DisplayMetrics
import android.util.LruCache
import android.view.Display
import android.view.WindowManager
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo
import android.view.accessibility.AccessibilityWindowInfo
import android.view.accessibility.AccessibilityWindowInfo.TYPE_APPLICATION
import kotlinx.coroutines.flow.MutableStateFlow
import li.gkd.app.matching.input.currentTopActivity
import li.gkd.app.matching.input.isInteractive
import li.gkd.app.service.A11yService
import li.gkd.app.settings.SettingsRepository
import li.gkd.app.util.AndroidTarget
import li.gkd.app.app
import li.gkd.app.logging.LogUtils
import li.gkd.app.util.monotonicTimeMillis
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicLong

/** Display coordinates stay fixed even if the target leaves its splash screen. */
internal data class LearningFrame(val tree: AiSnapshot, val savedAt: Long,
    val width: Int, val height: Int, val bitmap: Bitmap? = null)

/** 窗口状态事件的类名能不能当作「当前页面」（未登记的插件页 / 小程序容器 / SDK 动态广告页）。 */
internal object WindowPageClass {
    fun isPage(pkg: String, cls: String, declared: Boolean): Boolean {
        if (cls.startsWith("android.") || cls.startsWith("com.android.internal.")) return false
        if (declared) return true
        val simple = cls.substringAfterLast('.')
        val pageName = simple.endsWith("Activity") || simple.endsWith("UI") || simple.endsWith("Ui")
        val segments = cls.substringBeforeLast('.', "").split('.')
        if (!pageName && ("dialog" in segments || "widget" in segments)) return false
        return (cls.startsWith("$pkg.") &&
            (pageName || cls.contains(".ui.") || cls.contains("appbrand"))) ||
            (cls.endsWith("Activity") && !cls.contains("ActivityView"))
    }
}

/**
 * 快照学习会话：无障碍服务持有的会话（参考实现中服务层的学习职责：页面身份确认、
 * 事件喂入、页面代际、采集通道）。
 *
 * · 所有活节点读取只在 [lane]（单线程串行通道，相当于引擎线程）上执行；
 * · 节点采集与截屏并行，互不控制源应用；
 * · 会话期间引擎不再发起扫描（AndroidMatchHost.queryBlocked 读取 [LearningModule.active]）。
 */
internal class LearningSession(val service: A11yService) {
    private fun newLane(): ExecutorService = Executors.newSingleThreadExecutor { r ->
        Thread(r, "learning-lane").apply { isDaemon = true }
    }

    private val mainHandler = android.os.Handler(android.os.Looper.getMainLooper())
    @Volatile private var laneInstance = newLane()

    /** 串行采集通道；服务重建后按需重建（已关闭的实例不可复用）。 */
    val lane: java.util.concurrent.ExecutorService
        get() {
            val current = laneInstance
            if (!current.isShutdown) return current
            synchronized(this) {
                laneInstance.takeUnless { it.isShutdown }?.let { return it }
                return newLane().also { laneInstance = it }
            }
        }

    fun shutdown() {
        window = null
        laneInstance.shutdown()
    }

    @Volatile var connectionId = 0L
        private set
    private val generationCounter = AtomicLong(0L)

    /** 每个窗口最后一次被确认过的真实页面（跨会话保留——开启学习前已打开的页面也能确认身份）。 */
    val hint = SnapshotPageHint()

    @Volatile var window: SnapshotWindow? = null
        private set
    val active: Boolean get() = window != null

    /** 用户点「快照」时的页面代际：切页后未拍即作废（不拍别的页面）。 */
    @Volatile var snapshotPageGeneration = 0L
        private set
    /** 读取期间的页面代际：窗口切换/滚动使配对失效；同窗文案刷新不算。 */
    @Volatile var readPageGeneration = 0L
        private set

    private val activityCache = LruCache<String, Boolean>(256)
    private val lastRealActivity = HashMap<String, String>()

    private fun isWhitelisted(pkg: String): Boolean = pkg in SettingsRepository.blockMatchAppList.value
    fun whitelist(): Set<String> = SettingsRepository.blockMatchAppList.value

    private fun isLauncher(pkg: String): Boolean = pkg.isNotEmpty() && pkg == li.gkd.app.app.launcherAppIdFlow.value
    private fun screenWorkAllowed(): Boolean = isInteractive

    fun begin(includeImage: Boolean): SnapshotWindow {
        connectionId = generationCounter.incrementAndGet()
        val session = SnapshotWindow(includeImage)
        window = session
        // 会话证据的读写统一走串行通道（与事件观察同线程）
        lane.execute { session.attach(hint.current(), null) }
        return session
    }

    fun end() {
        window = null
    }

    /** A11yService.onAccessibilityEvent 入口（主线程）：只读取事件元数据，绝不读控件。 */
    fun onEvent(event: AccessibilityEvent) {
        val evPkg = event.packageName?.toString().orEmpty()
        val t = event.eventType
        val session = window
        val primary = !AndroidTarget.TIRAMISU || event.displayId == Display.DEFAULT_DISPLAY
        if (session != null && primary) {
            val markPageEvent = t == AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED ||
                t == AccessibilityEvent.TYPE_WINDOW_CONTENT_CHANGED ||
                t == AccessibilityEvent.TYPE_VIEW_SCROLLED
            if (markPageEvent && evPkg != service.packageName) {
                // Only a known, distinct backing window may refresh without invalidating the popup.
                // Window transitions always win, including a change back to the host Activity.
                val backingRefresh = t != AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED &&
                    session.backingChanged(event.windowId, evPkg)
                if (!backingRefresh && (t == AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED ||
                        t == AccessibilityEvent.TYPE_VIEW_SCROLLED)) snapshotPageGeneration++
                // 手动冻结不把同窗轮播、倒计时、布局刷新当切页；真实窗口切换仍使配对失效。
                val textRefresh = t == AccessibilityEvent.TYPE_WINDOW_CONTENT_CHANGED &&
                    session.allowsTextRefresh(event.windowId, evPkg)
                // 状态栏时钟 / 网速 / 输入法等其他窗口的内容刷新不改变目标页面，不作废配对。
                val foreignRefresh = t == AccessibilityEvent.TYPE_WINDOW_CONTENT_CHANGED &&
                    session.foreignRefresh(event.windowId, evPkg)
                if (!textRefresh && !backingRefresh && !foreignRefresh) readPageGeneration++
            }
        }
        if (!primary || t != AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED) return
        if (evPkg.isBlank() || evPkg == service.packageName) return
        val eventTime = event.eventTime
        val windowId = event.windowId
        val className = event.className?.toString()
        val launcher = isLauncher(evPkg)
        lane.execute {
            if (!screenWorkAllowed()) return@execute
            val activity = verifiedActivity(evPkg, className)
            hint.observe(windowId, evPkg, activity, eventTime, SystemClock.uptimeMillis())
            val learning = window
            if (learning != null)
                learning.observe(windowId, evPkg, activity, eventTime,
                    launcher = launcher || evPkg == "com.android.systemui")
        }
    }

    /**
     * 事件里的 className 到底是不是一个真实 Activity。
     *
     * 无障碍事件提供的 className 不可信：部分 ROM 在弹窗 / Toast 上会把控件类名
     * 当成窗口类名报上来。这里用 PackageManager 查一次（带缓存），确认是真实
     * Activity 才更新；不是的话沿用上一次确认过的那个。
     */
    private fun verifiedActivity(pkg: String, cls: String?): String? {
        if (pkg.isEmpty() || cls.isNullOrEmpty()) return null
        if (cls.startsWith("android.") || cls.startsWith("com.android.internal.")) {
            return lastRealActivity[pkg]
        }
        return if (WindowPageClass.isPage(pkg, cls, isDeclaredActivity(pkg, cls))) {
            lastRealActivity[pkg] = cls
            cls
        } else {
            lastRealActivity[pkg]
        }
    }

    private fun isDeclaredActivity(pkg: String, cls: String): Boolean {
        if (cls.isEmpty() || cls.startsWith("android.") || cls.startsWith("com.android.internal.")) return false
        val key = "$pkg/$cls"
        val cached = activityCache.get(key)
        if (cached != null) return cached
        val declared = try {
            service.packageManager.getActivityInfo(ComponentName(pkg, cls), 0)
            true
        } catch (_: Exception) {
            false
        }
        activityCache.put(key, declared)
        return declared
    }

    private class SnapshotSaveFailure(cause: Exception) : IllegalStateException(
        if (cause is IllegalArgumentException) "控件快照未通过安全或大小检查" else "控件快照写入失败，请检查本机存储", cause)

    private fun allowed(session: SnapshotWindow): Boolean =
        window === session && A11yService.instance === service && service.isConnectedForLearning

    @Suppress("DEPRECATION")
    private fun isFocusedWindow(id: Int): Boolean {
        val windows = service.windows
        return try {
            windows.any { it.id == id && it.type == TYPE_APPLICATION &&
                it.isActive && it.isFocused && (Build.VERSION.SDK_INT < 30 ||
                    it.displayId == Display.DEFAULT_DISPLAY) }
        } finally {
            windows.forEach { it.recycle() }
        }
    }

    /** 常规路径直接复用会话证据；窗口切换时由悬浮球侧再做一次合并复核。 */
    internal fun markedActivity(pkg: String, windowId: Int, session: SnapshotWindow): String? {
        require(!isWhitelisted(pkg) && session === window) { "目标窗口已变化，请重新录制" }
        fun focused(id: Int) = isFocusedWindow(id)
        val activity = session.confirm(pkg, windowId, ::focused) ?: hint.forWindow(pkg, windowId,
            monotonicTimeMillis())?.takeIf { focused(windowId) }?.activity
            ?: currentTopActivity.takeIf { it.appId == pkg && focused(windowId) }?.activityId
                ?.takeIf { SnapshotPages.learningPageAllowed(pkg, it) }
        if (activity == null) LogUtils.i("snapshot.page pkg=$pkg windowId=$windowId reason=${session.rejection}")
        // A focused app may supply controls without an Activity. This fallback never
        // supplies an executable page identity, including on financial pages.
        if (activity == null &&
            session.rejection in setOf("missing_activity", "previous_window_expired", "window_changed", "previous_window_mismatch") &&
            focused(windowId)) return null
        return checkNotNull(activity) {
            when (session.rejection) {
                "focus_unconfirmed" -> "目标窗口未获得焦点，请收起通知栏后再点快照"
                "window_changed", "previous_window_mismatch" -> "窗口已切换，请等当前页面稳定后再点快照"
                "activity_namespace" -> "无法确认页面归属（页面 Activity 不属于目标应用或为系统页），未采集——可改用「自定义规则 → 手动创建规则 / 强制坐标」"
                "previous_window_expired" -> "页面信息已过期，未采集"
                else -> "系统未提供可确认的页面信息，未采集"
            }
        }
    }

    /** One bounded, explicit capture of exposed same-app windows; no synthetic cross-window tree. */
    @Suppress("DEPRECATION")
    private fun snapshotWindows(pkg: String, selected: Int, tree: AiSnapshot,
        session: SnapshotWindow, current: () -> Boolean): List<SnapshotWindowLayer> {
        val live = service.windows
        val started = SystemClock.elapsedRealtime()
        var nodes = tree.nodes.size
        try {
            val candidates = live.filter { it.type == TYPE_APPLICATION &&
                (Build.VERSION.SDK_INT < 30 || it.displayId == Display.DEFAULT_DISPLAY) }.sortedByDescending { it.layer }
            check(candidates.singleOrNull { it.id == selected && it.isActive && it.isFocused } != null) { "前台窗口已变化" }
            require(candidates.size <= 32) { "当前窗口过多，请关闭部分窗口后重拍" }
            session.trackWindows(candidates.mapTo(mutableSetOf()) { it.id })
            fun bounds(window: AccessibilityWindowInfo) = android.graphics.Rect().let { rect ->
                window.getBoundsInScreen(rect)
                listOf(rect.left, rect.top, rect.right, rect.bottom)
            }
            fun signature(items: List<AccessibilityWindowInfo>) = items.filter {
                it.type == TYPE_APPLICATION &&
                    (Build.VERSION.SDK_INT < 30 || it.displayId == Display.DEFAULT_DISPLAY)
            }.map { listOf(it.id, it.layer, if (it.isActive) 1 else 0, if (it.isFocused) 1 else 0) + bounds(it) }.sortedBy { it.first() }
            val initialWindows = signature(live)
            val revisions = candidates.associate { it.id to session.revision(it.id) }
            val result = arrayListOf<SnapshotWindowLayer>()
            for (window in candidates) {
                if (window.id == selected) {
                    result.add(SnapshotWindowLayer(selected, window.layer, true, true, tree,
                        bounds = bounds(window)))
                    continue
                }
                // Enumerate application windows on this display, including nonfocused same-app overlays.
                // Unreadable roots are explicitly unconfirmed, never claimed as same-app content.
                val revision = session.revision(window.id)
                var root: AccessibilityNodeInfo? = runCatching { window.root }.getOrNull()
                try {
                    val owned = root
                    if (owned == null) {
                        result.add(SnapshotWindowLayer(window.id, window.layer,
                            window.isActive, window.isFocused, status = "归属未确认或系统未提供控件",
                            bounds = bounds(window)))
                        continue
                    }
                    if (owned.packageName?.toString() != pkg || owned.windowId != window.id) continue
                    val activity = hint.forWindow(pkg, window.id, monotonicTimeMillis())?.activity
                        ?: session.hostFor(pkg, window.id)?.activity
                    var reason = "captured"
                    val captured = runCatching {
                        check(current() && SystemClock.elapsedRealtime() - started < 2000 && nodes < 1800) { "采集预算不足" }
                        captureAiNodes(pkg, activity,
                            AndroidAiCaptureNode(owned).also { root = null },
                            { current() && session.revision(window.id) == revision &&
                                SystemClock.elapsedRealtime() - started < 2000 },
                            SystemClock::elapsedRealtimeNanos, maskSensitive = true)
                    }.onFailure { reason = "未完整读取，请单独重拍" }.getOrNull()
                    nodes += captured?.nodes?.size ?: 0
                    result.add(SnapshotWindowLayer(window.id, window.layer,
                        window.isActive, window.isFocused, captured, reason, bounds(window)))
                } finally { root?.recycle() }
            }
            check(current()) { "采集期间窗口已变化" }
            val finalWindows = service.windows
            try { check(signature(finalWindows) == initialWindows) { "采集期间窗口集合已变化，请重拍" }
            } finally { finalWindows.forEach { it.recycle() } }
            return result.map { entry ->
                if (entry.windowId != selected && entry.tree != null &&
                    session.revision(entry.windowId) != revisions[entry.windowId])
                    entry.copy(tree = null, status = "读取期间已刷新，请单独重拍") else entry
            }
        } finally { live.forEach { it.recycle() } }
    }

    /**
     * Explicit capture shared by the service-owned marker. No live node escapes the lane.
     * （参考实现 captureMarkedPage：读活动根 → 校验归属 → 确认页面身份 → 有界采集 →
     * 多窗口副本 → 落盘。）
     */
    internal fun captureMarkedPage(appId: String, width: Int, height: Int, savedAt: Long,
        onValidated: (() -> Unit)? = null, done: (Result<Pair<AiSnapshot, Int>>) -> Unit) {
        val session = window ?: return done(Result.failure(IllegalStateException("快照学习已结束")))
        val connection = connectionId
        val generation = readPageGeneration
        val learningWindow = session
        val ownPackage = service.packageName
        lane.execute {
            val result = runCatching {
                fun allowed() = this@LearningSession.allowed(session) && connectionId == connection &&
                    readPageGeneration == generation && screenWorkAllowed()
                check(allowed()) { "快照学习或页面状态已变化" }
                var owned: AccessibilityNodeInfo? = service.rootInActiveWindow
                try {
                    val root = checkNotNull(owned) { "目标区域无法读取，可能为自绘或无障碍受限" }
                    val targetApp = root.packageName?.toString() ?: error("无法识别当前应用")
                    require(targetApp != ownPackage && targetApp != "com.android.systemui" &&
                        (appId.isBlank() || targetApp == appId)) { "请切到目标应用页面" }
                    require(!isWhitelisted(targetApp)) { "白名单应用不参与录制" }
                    val window = root.windowId
                    val activity = markedActivity(targetApp, window, learningWindow)
                    val controlsOnly = activity == null
                    require(controlsOnly || SnapshotPages.learningPageAllowed(targetApp, activity)) { "无法确认页面所属应用" }
                    val captured = SystemClock.elapsedRealtime()
                    learningWindow.reading(window, targetApp)
                    if (onValidated != null) mainHandler.post { onValidated() }
                    fun targetAllowed() = allowed() && !isWhitelisted(targetApp)
                    val tree = captureAiNodes(targetApp, activity,
                        AndroidAiCaptureNode(root).also { owned = null }, ::targetAllowed,
                        SystemClock::elapsedRealtimeNanos, maskEmptySearch = true, maskSensitive = true)
                    // captureAiNodes checks targetAllowed after the last live read. Its validation
                    // and serialization operate on detached nodes, even if the ad ends meanwhile.
                    check(window >= 0 && !isWhitelisted(targetApp) && screenWorkAllowed()) {
                        "保护状态已变化，未保存快照"
                    }
                    try {
                        val windowLayers = snapshotWindows(targetApp, window, tree, learningWindow, ::targetAllowed)
                        LogUtils.i("snapshot.windows windowId=$window nodeCount=${windowLayers.sumOf { it.tree?.nodes?.size ?: 0 }}")
                        check(this.window === learningWindow && screenWorkAllowed() &&
                            !isWhitelisted(targetApp)) { "采集状态已变化" }
                        store().save(LearningSnapshot(tree,width,height,savedAt,
                            windows = windowLayers, selectedWindow = window))
                    } catch (e: Exception) {
                        throw SnapshotSaveFailure(e)
                    }
                    LogUtils.i("snapshot.saved windowId=$window route=controls nodeCount=${tree.nodes.size} durationMs=${SystemClock.elapsedRealtime() - captured}")
                    tree to window
                } finally {
                    if (onValidated == null) learningWindow.endRead()
                    @Suppress("DEPRECATION")
                    owned?.recycle()
                }
            }
            result.onFailure { failure ->
                LogUtils.w("snapshot.nodes_failure ${failure.message ?: failure.javaClass.simpleName}")
            }
            mainHandler.post { done(result) }
        }
    }

    /**
     * GKD captures nodes and pixels in parallel; neither branch controls the source application.
     * （参考实现 captureLearningFrame 同构：节点先落盘，截图并行请求，仅完整树才附加图片，
     * 图片失败只降级为控件布局。本库加固：总时限内对瞬态失败重试，失败原因写回快照供选点页说明。）
     */
    @androidx.annotation.RequiresApi(30)
    internal fun captureLearningFrame(appId: String, session: SnapshotWindow,
        done: (Result<LearningFrame>) -> Unit) {
        val metrics = DisplayMetrics()
        @Suppress("DEPRECATION")
        service.getSystemService(WindowManager::class.java).defaultDisplay.getRealMetrics(metrics)
        val savedAt = System.currentTimeMillis()
        // 取图期间页面代际必须保持不变（配对的是同一棵树，不配别的页面）。
        val generation = readPageGeneration
        var page: Pair<AiSnapshot, Int>? = null
        var bitmap: Bitmap? = null
        // 用户主动快照统一取当前画面；系统安全窗口仍由截图 API 拒绝。
        var imageReady = !session.includeImage
        var finished = false
        var imageReason = "unavailable"
        // 诊断明细：随原因写回快照，选点页据此说明「为什么没有图片」。
        var imageDetail = ""
        var attempts = 0
        var firstRequestAt = 0L
        lateinit var watchdog: Runnable
        fun complete() {
            val (tree, _) = page ?: return
            if (!imageReady || finished) return
            finished = true
            session.endRead()
            mainHandler.removeCallbacks(watchdog)
            val owned = bitmap
            bitmap = null
            // Only a paired image may be shown. Detached nodes are already durable if pixels failed.
            Thread {
                val result = runCatching {
                    val archive = store()
                    val saved = checkNotNull(archive.load(savedAt))
                    check(saved.savedAt == savedAt && saved.tree == tree && saved.width == metrics.widthPixels && saved.height == metrics.heightPixels) {
                        "快照已被替换，请重新打开"
                    }
                    var imageSaved = false
                    if (owned != null && !tree.complete) { imageReason = "incomplete_nodes"; imageDetail = "" }
                    if (owned != null && tree.complete) {
                        // 高分屏（1440×3200 等）照片 / 视频类画面转 PNG 可达 16MB 以上，超出快照内嵌图片上限；
                        // 统一改存有损 WebP（质量 90，约 1–3MB），仍超限则降质量重试一次。
                        fun encode(quality: Int) = java.io.ByteArrayOutputStream().use { out ->
                            check(owned.compress(IMAGE_FORMAT, quality, out))
                            out.toByteArray()
                        }
                        runCatching {
                            owned.setHasAlpha(false)
                            var bytes = encode(90)
                            if (bytes.size > MAX_IMAGE_BYTES) bytes = encode(70)
                            check(bytes.size <= MAX_IMAGE_BYTES) { "压缩后仍超过大小限制" }
                            archive.attachWebp(saved, bytes)
                            imageDetail = "图片=${bytes.size / 1024}KB"
                        }.onSuccess { imageSaved = true }.onFailure {
                            imageReason = "save_failed"
                            imageDetail = "图片=${owned.width}x${owned.height} · ${it.javaClass.simpleName}"
                            LogUtils.w("snapshot.image_failure reason=save_failed ${it.javaClass.simpleName}")
                            // A failed image must not turn a successfully committed node copy into a failed capture.
                            check(archive.load(savedAt) == saved) { "快照已被替换，请重新打开" }
                        }
                    }
                    val explanation = when (imageReason) {
                        "unknown_page" -> "未确认页面名，仅保留安全控件"
                        "page_changed" -> "取图时页面已变化"
                        "timeout" -> "等待系统截图超时"
                        "invalid_dimensions" -> "截图尺寸与控件坐标不一致"
                        "incomplete_nodes" -> "节点不完整，未保存图片"
                        "capture_failed" -> "截图数据无法读取"
                        "save_failed" -> "图片保存失败"
                        "system_${AccessibilityService.ERROR_TAKE_SCREENSHOT_SECURE_WINDOW}" -> "该画面禁止截取"
                        "system_${AccessibilityService.ERROR_TAKE_SCREENSHOT_NO_ACCESSIBILITY_ACCESS}" -> "系统未授权无障碍截屏"
                        "system_${AccessibilityService.ERROR_TAKE_SCREENSHOT_INTERVAL_TIME_SHORT}" -> "系统限制截屏间隔过短"
                        "system_${AccessibilityService.ERROR_TAKE_SCREENSHOT_INTERNAL_ERROR}" -> "系统截图返回内部错误"
                        else -> "未能取得截图"
                    }
                    // 先把原因写回快照再发通知（写入快照会清空通知）。
                    if (!imageSaved && session.includeImage) runCatching {
                        archive.load(savedAt)?.takeIf { it.imageReason == null }?.let { current ->
                            val detail = imageDetail.trim().takeIf { it.isNotEmpty() }?.let { " · $it" }.orEmpty()
                            archive.save(current.copy(imageReason = "$explanation（原因=$imageReason$detail）"))
                        }
                    }
                    LearningSnapshotStore.notice.value =
                        if (!imageSaved && session.includeImage) "节点已保存；$explanation，显示静态控件布局" else ""
                    LogUtils.i("snapshot.complete pkg=${tree.appId} route=${if (imageSaved) "image" else "controls"} reason=${if (imageSaved) "paired" else "$imageReason$imageDetail"}")
                    LearningFrame(tree, savedAt, metrics.widthPixels, metrics.heightPixels)
                }
                owned?.recycle()
                mainHandler.post { done(result) }
            }.apply { name = "snapshot-local-save" }.start()
        }
        watchdog = Runnable {
            if (!finished && !imageReady) {
                imageReady = true
                imageReason = "timeout"
                imageDetail = "等待 ${SystemClock.uptimeMillis() - firstRequestAt}ms 无回执 · 尝试=$attempts"
                complete()
            }
        }
        LogUtils.i("snapshot.request route=${if (session.includeImage) "image" else "controls"} metrics=${metrics.widthPixels}x${metrics.heightPixels} android=${Build.VERSION.SDK_INT}")
        fun requestScreenshot() {
            if (!session.includeImage || finished) return
            if (window !== session || readPageGeneration != generation) {
                imageReady = true
                imageReason = "page_changed"
                complete()
                return
            }
            if (attempts == 0) firstRequestAt = SystemClock.uptimeMillis()
            val remaining = IMAGE_DEADLINE_MS - (SystemClock.uptimeMillis() - firstRequestAt)
            mainHandler.removeCallbacks(watchdog)
            mainHandler.postDelayed(watchdog, minOf(2000L, remaining.coerceAtLeast(200L)))
            attempts++
            try {
                LogUtils.i("snapshot.image_request route=display attempt=$attempts")
                var seen = ""
                val callback = object : AccessibilityService.TakeScreenshotCallback {
                    override fun onSuccess(result: AccessibilityService.ScreenshotResult) {
                        val copyResult = runCatching {
                            result.hardwareBuffer.use { buffer ->
                                seen = "${buffer.width}x${buffer.height}"
                                check(!finished && !imageReady) { "capture_finished" }
                                check(window === session && readPageGeneration == generation) { "page_changed" }
                                require(buffer.width.toLong() * buffer.height <= 12_000_000L) { "invalid_dimensions" }
                                require(buffer.width == metrics.widthPixels && buffer.height == metrics.heightPixels) { "invalid_dimensions" }
                                val hardware = checkNotNull(Bitmap.wrapHardwareBuffer(buffer, result.colorSpace))
                                try {
                                    checkNotNull(hardware.copy(Bitmap.Config.ARGB_8888, false))
                                } finally { hardware.recycle() }
                            }
                        }
                        val copy = copyResult.getOrNull()
                        if (finished || imageReady) { copy?.recycle(); return }
                        bitmap = copy
                        if (copy == null) {
                            imageReason = when (copyResult.exceptionOrNull()?.message) {
                                "page_changed" -> "page_changed"
                                "invalid_dimensions" -> "invalid_dimensions"
                                else -> "capture_failed"
                            }
                            val failure = copyResult.exceptionOrNull()
                            imageDetail = when (imageReason) {
                                "invalid_dimensions" -> "截图=${seen.ifBlank { "未返回" }} · 控件=${metrics.widthPixels}x${metrics.heightPixels}"
                                else -> "截图=${seen.ifBlank { "未返回" }} · 耗时=${SystemClock.uptimeMillis() - firstRequestAt}ms" +
                                    (failure?.let { " · ${it.javaClass.simpleName}" } ?: "")
                            }
                        }
                        imageReady = true
                        complete()
                    }
                    override fun onFailure(errorCode: Int) {
                        if (finished || imageReady) return
                        LogUtils.w("snapshot.image_failure reason=system_$errorCode attempt=$attempts")
                        // 安全窗口 / 未授权 / 无效显示器：重试没有意义；
                        // 内部错误、截屏间隔过短等瞬态失败在总时限内重试（部分 ROM 首次请求会瞬态失败）。
                        val permanent = errorCode == AccessibilityService.ERROR_TAKE_SCREENSHOT_SECURE_WINDOW ||
                            errorCode == AccessibilityService.ERROR_TAKE_SCREENSHOT_NO_ACCESSIBILITY_ACCESS ||
                            errorCode == AccessibilityService.ERROR_TAKE_SCREENSHOT_INVALID_DISPLAY
                        val elapsed = SystemClock.uptimeMillis() - firstRequestAt
                        if (!permanent && attempts < IMAGE_MAX_ATTEMPTS && window === session &&
                            readPageGeneration == generation && elapsed + IMAGE_RETRY_MS < IMAGE_DEADLINE_MS) {
                            LogUtils.i("snapshot.image_retry code=$errorCode in=${IMAGE_RETRY_MS}ms")
                            mainHandler.removeCallbacks(watchdog)
                            mainHandler.postDelayed({ requestScreenshot() }, IMAGE_RETRY_MS)
                            return
                        }
                        imageReason = "system_$errorCode"
                        imageDetail = "尝试=$attempts · 耗时=${elapsed}ms"
                        imageReady = true
                        complete()
                    }
                }
                service.takeScreenshot(Display.DEFAULT_DISPLAY, service.mainExecutor, callback)
            } catch (error: Exception) {
                imageReason = error.javaClass.simpleName
                imageDetail = "调用截图接口异常 · ${error.message}"
                imageReady = true
                LogUtils.w("snapshot.image_failure reason=$imageReason")
                complete()
            }
        }
        captureMarkedPage(appId, metrics.widthPixels, metrics.heightPixels, savedAt, ::requestScreenshot) { result ->
            result.fold(onSuccess = {
                page = it
                // The detached tree is already committed. A later countdown tick must not
                // invalidate an image captured for that same page while its callback is queued.
                complete()
            }, onFailure = {
                if (!finished) {
                    finished = true
                    session.endRead()
                    mainHandler.removeCallbacks(watchdog)
                    bitmap?.recycle(); bitmap = null
                    done(Result.failure(it))
                }
            })
        }
    }

    /** Layout mode ends at the detached tree. Only explicit image mode and AI marking need pixels. */
    internal fun captureMarkedFrame(appId: String, done: (Result<LearningFrame>) -> Unit) {
        if (Build.VERSION.SDK_INT < 30) {
            done(Result.failure(IllegalStateException("当前系统不支持冻结录制画面（需要 Android 11 及以上）")))
            return
        }
        val session = window
        if (session != null) {
            captureLearningFrame(appId, session, done)
            return
        }
        done(Result.failure(IllegalStateException("快照学习已结束")))
    }

    private fun store() = LearningSnapshotStore(app.noBackupFilesDir)

    companion object {
        /** 取图总时限（自首次请求起算，短于悬浮球 5 秒总看门狗）。 */
        private const val IMAGE_DEADLINE_MS = 3500L
        /** 瞬态失败（内部错误 / 截屏间隔过短）最多尝试次数。 */
        private const val IMAGE_MAX_ATTEMPTS = 3
        private const val IMAGE_RETRY_MS = 300L
        /** 内嵌图片编码（API 30 起为有损 WebP；更低版本系统不支持冻结画面）。 */
        private val IMAGE_FORMAT: Bitmap.CompressFormat
            get() = if (Build.VERSION.SDK_INT >= 30) Bitmap.CompressFormat.WEBP_LOSSY
                else @Suppress("DEPRECATION") Bitmap.CompressFormat.WEBP
        private const val MAX_IMAGE_BYTES = 8 * 1024 * 1024
    }
}
