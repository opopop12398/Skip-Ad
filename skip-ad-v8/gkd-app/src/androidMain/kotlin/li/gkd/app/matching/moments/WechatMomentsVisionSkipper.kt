package li.gkd.app.matching.moments

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.GestureDescription
import android.graphics.Bitmap
import android.graphics.Path
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.view.Display
import android.view.ViewConfiguration
import kotlin.coroutines.resume
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import li.gkd.app.learning.LearningModule
import li.gkd.app.logging.LogUtils
import li.gkd.app.matching.action.awaitGesture
import li.gkd.app.matching.input.foregroundRulesFlow
import li.gkd.app.matching.input.isInteractive
import li.gkd.app.priv.privilegeContextFlow
import li.gkd.app.record.EngineEventLogWriter
import li.gkd.app.service.A11yService
import li.gkd.app.settings.SettingsRepository
import li.gkd.app.util.AndroidTarget

/** 截屏帧（ARGB 像素 + 页面左缘留白亮度）。 */
private class VisionFrame(
    val width: Int,
    val height: Int,
    val pixels: IntArray,
    val pageLuminance: Int,
)

/**
 * 微信朋友圈「广告 ⌄」截图识别跳过（v2.1.76）。
 *
 * 根因：微信 8.0.81 的 ImproveSnsTimelineUI 对无障碍只暴露空根节点（子节点 0、
 * bounds [0,0][0,0]；同版本 LauncherUI 亦同），任何 text/desc 选择器都无法
 * 命中「广告」「关闭该广告」「直接关闭」——v13–v15 规则在真机全部落空。
 *
 * 本类以 900ms 轮询（仅当前台是微信朋友圈且规则组启用时）截屏 → 像素识别：
 * ① [MomentsVisionDetector.findAdLabel] 找到「广告 ⌄」胶囊 → 点它；
 * ② 页面被压暗 + 弹层白卡锚在胶囊下方 → 第一行最右侧按钮块（「关闭该广告」/
 *    第二层「直接关闭」）→ 点它；最多 3 轮；
 * ③ 结束时复核弹层已收起才记成功；未出现弹层绝不点页面其他元素，同位置
 *    退避 2.5s，单页最多 8 次尝试，切页/学习/停用/锁屏一律中止。
 */
internal class WechatMomentsVisionSkipper(private val service: A11yService) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private var job: Job? = null

    /** 上次截屏成功时刻（单调钟），用于避开系统 takeScreenshot 限频。 */
    @Volatile private var lastCaptureAt = 0L

    fun start() {
        if (job?.isActive == true) return
        job = scope.launch { runLoop() }
    }

    fun stop() {
        job?.cancel()
        job = null
    }

    private suspend fun runLoop() {
        var cooldownUntil = 0L
        var lastHandledPill: VisionBox? = null
        var lastHandledAt = 0L
        var failedPill: VisionBox? = null
        var failedAt = 0L
        var attemptsOnPage = 0
        var pageSession: String? = null
        var darkNoted = false
        while (currentCoroutineContext().isActive) {
            delay(POLL_INTERVAL_MS)
            try {
                val session = momentsPageSession()
                if (session == null) {
                    attemptsOnPage = 0
                    pageSession = null
                    failedPill = null
                    lastHandledPill = null
                    darkNoted = false
                    continue
                }
                if (session != pageSession) {
                    pageSession = session
                    attemptsOnPage = 0
                    failedPill = null
                    LogUtils.i("moments_vision session_start activity=$session")
                }
                if (attemptsOnPage >= MAX_ATTEMPTS_PER_PAGE) continue
                val now = SystemClock.elapsedRealtime()
                if (now < cooldownUntil) continue
                val frame = captureFrame() ?: continue
                val pageLum = frame.pageLuminance
                if (pageLum < MomentsVisionDetector.LIGHT_PAGE_MIN_LUMINANCE) {
                    if (pageLum in MomentsVisionDetector.DIMMED_PAGE_LUMINANCE) {
                        // 弹层已出现（可能上一步截屏没赶上弹出动画）：用最近一次点过的
                        // 胶囊做锚点续接，绝不盲点无锚弹层。
                        val anchor = lastHandledPill
                        if (anchor != null && now - lastHandledAt <= POPUP_RESUME_WINDOW_MS) {
                            lastHandledAt = now
                            attemptsOnPage++
                            cooldownUntil = SystemClock.elapsedRealtime() + SUCCESS_COOLDOWN_MS
                            drivePopup(anchor)
                        }
                    } else if (!darkNoted) {
                        darkNoted = true
                        LogUtils.i("moments_vision unsupported_page_lum=$pageLum（深色主题暂不支持）")
                    }
                    continue
                }
                darkNoted = false
                val pill = MomentsVisionDetector.findAdLabel(frame.width, frame.height, frame.pixels)
                    ?: continue
                val failed = failedPill
                if (failed != null && now - failedAt < FAIL_RETRY_MS && samePill(pill, failed)) continue
                val handled = lastHandledPill
                if (handled != null && now - lastHandledAt < SAME_PILL_COOLDOWN_MS && samePill(pill, handled)) continue
                lastHandledPill = pill
                lastHandledAt = now
                attemptsOnPage++
                val tapped = tapAt(pill.centerX.toFloat(), pill.centerY.toFloat())
                if (!tapped) {
                    logEvent("⚠️ 朋友圈截图识别点击失败（手势/特权通道不可用）", level = 1, detail = "pill=$pill")
                    failedPill = pill
                    failedAt = SystemClock.elapsedRealtime()
                    cooldownUntil = failedAt + FAIL_RETRY_MS
                    continue
                }
                LogUtils.i("moments_vision tap_pill box=$pill center=(${pill.centerX},${pill.centerY})")
                delay(POPUP_WAIT_MS)
                val ok = drivePopup(pill)
                val doneAt = SystemClock.elapsedRealtime()
                if (ok) {
                    failedPill = null
                    cooldownUntil = doneAt + SUCCESS_COOLDOWN_MS
                } else {
                    failedPill = pill
                    failedAt = doneAt
                    cooldownUntil = doneAt + FAIL_RETRY_MS
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                LogUtils.w("moments_vision loop error", e)
                delay(1200)
            }
        }
    }

    /**
     * 弹层处理：在遮罩里找锚定 [pill] 的弹层卡片 → 点第一行最右侧按钮块 →
     * 再截屏复查（第一层点完会换成第二层）。返回 true 表示最终弹层已收起。
     */
    private suspend fun drivePopup(pill: VisionBox): Boolean {
        var rounds = 0
        var popupSeen = false
        while (rounds < MAX_POPUP_ROUNDS) {
            if (!flowStillValid()) {
                LogUtils.i("moments_vision aborted（前台/开关已变化）")
                return false
            }
            val frame = captureFrame() ?: return false
            val popup = MomentsVisionDetector.findPopupTarget(
                frame.width,
                frame.height,
                frame.pixels,
                pill,
            ) ?: break
            popupSeen = true
            val target = popup.target
            if (!withinScreen(target.centerX, target.centerY, frame.width, frame.height)) return false
            val tapped = tapAt(target.centerX.toFloat(), target.centerY.toFloat())
            rounds++
            LogUtils.i(
                "moments_vision tap_popup round=$rounds target=$target center=(${target.centerX},${target.centerY}) " +
                    "chips=${popup.chipCount}",
            )
            if (!tapped) break
            delay(POPUP_WAIT_MS)
        }
        val finalFrame = captureFrame()
        if (finalFrame == null) {
            logEvent(
                "⚠️ 朋友圈关闭弹层结果复核失败（截屏不可用，本轮不判定成功、不继续点击）",
                level = 1,
                detail = "pill=$pill rounds=$rounds popupSeen=$popupSeen",
            )
            return false
        }
        val stillPopup = MomentsVisionDetector.findPopupTarget(
            finalFrame.width,
            finalFrame.height,
            finalFrame.pixels,
            pill,
        )
        val pageClear = finalFrame.pageLuminance >= MomentsVisionDetector.LIGHT_PAGE_MIN_LUMINANCE
        if (popupSeen && stillPopup == null && pageClear) {
            logEvent(
                "🎯 微信朋友圈广告已跳过（截图识别：「广告 ⌄」→ 关闭该广告 → 直接关闭）",
                detail = "pill=$pill rounds=$rounds",
            )
            return true
        }
        if (stillPopup != null) {
            // 兜底：弹层停在屏幕上会挡住用户——发一次返回键收起（有遮罩时返回键先关弹层）。
            runCatching { service.performGlobalAction(AccessibilityService.GLOBAL_ACTION_BACK) }
            logEvent(
                "⚠️ 朋友圈关闭弹层未能自动收起（已发返回键兜底，不再自动点击）",
                level = 1,
                detail = "pill=$pill rounds=$rounds target=${stillPopup.target}",
            )
            return false
        }
        logEvent(
            "⚠️ 朋友圈「广告 ⌄」已点击但未出现关闭弹层——不执行后续点击（已退避）",
            level = 1,
            detail = "pill=$pill rounds=$rounds",
        )
        return false
    }

    /** 当前前台是微信朋友圈且允许接管时返回页面会话键（activityId），否则 null。 */
    private fun momentsPageSession(): String? {
        if (A11yService.instance !== service) return null
        if (!AndroidTarget.R) return null
        val settings = SettingsRepository.settings.value
        if (!settings.enableMatch) return null
        if (!isInteractive) return null
        if (LearningModule.active.value || service.learning.active) return null
        val snapshot = foregroundRulesFlow.value
        val top = snapshot.topActivity
        if (top.appId != WECHAT_PACKAGE) return null
        val activity = top.activityId ?: return null
        if (!isMomentsActivity(activity)) return null
        if (SettingsRepository.checkAppBlockMatch(WECHAT_PACKAGE)) return null
        // 尊重「订阅规则页停用朋友圈组」：组停用后已解析规则里不再有朋友圈组，本功能随之停用。
        if (snapshot.currentRules.none { it.g.group.name.contains("朋友圈") }) return null
        return activity
    }

    /** 弹层步骤中间的前台复核：仍停在微信（非聊天列表）且未被锁屏/学习/停用打断。 */
    private fun flowStillValid(): Boolean {
        if (A11yService.instance !== service) return false
        if (!isInteractive) return false
        if (LearningModule.active.value || service.learning.active) return false
        if (!SettingsRepository.settings.value.enableMatch) return false
        val top = foregroundRulesFlow.value.topActivity
        if (top.appId != WECHAT_PACKAGE) return false
        val activity = top.activityId
        if (activity != null && activity.endsWith("LauncherUI")) return false
        return true
    }

    private fun isMomentsActivity(activity: String): Boolean =
        activity.endsWith("ImproveSnsTimelineUI") || activity.endsWith("SnsTimeLineUI")

    private fun samePill(a: VisionBox, b: VisionBox): Boolean =
        kotlin.math.abs(a.centerX - b.centerX) <= 40 && kotlin.math.abs(a.centerY - b.centerY) <= 40

    private fun withinScreen(x: Int, y: Int, width: Int, height: Int): Boolean =
        x in 1 until width - 1 && y in 1 until height - 1

    private suspend fun tapAt(x: Float, y: Float): Boolean {
        val duration = maxOf(ViewConfiguration.getTapTimeout().toLong(), 150L)
        val privilege = privilegeContextFlow.value
        val privileged = privilege?.let { context ->
            try {
                context.tap(x, y, duration)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                LogUtils.w("moments_vision privileged tap error", e)
                false
            }
        }
        if (privileged == true) return true
        val gesture = GestureDescription.Builder()
            .addStroke(
                GestureDescription.StrokeDescription(
                    Path().apply { moveTo(x, y) },
                    0,
                    duration,
                ),
            )
            .build()
        return try {
            service.awaitGesture(gesture)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            LogUtils.w("moments_vision gesture error", e)
            false
        }
    }

    /**
     * 截屏取帧。无障碍 takeScreenshot 有系统限频（本机实测间隔 <1s 直接失败），
     * 点胶囊/点弹层后的下一帧若离上一帧太近会被系统拒绝（v2.1.76 真机实测：
     * 700ms 后取帧失败 → 弹层步骤只能靠 v15 规则兜底）；这里统一保证两次截屏
     * 至少间隔 [MIN_CAPTURE_GAP_MS]，失败重试放宽到 400ms。
     */
    private suspend fun captureFrame(): VisionFrame? {
        val wait = lastCaptureAt + MIN_CAPTURE_GAP_MS - SystemClock.elapsedRealtime()
        if (wait > 0) delay(wait)
        return captureFrameNow()
    }

    private suspend fun captureFrameNow(): VisionFrame? =
        suspendCancellableCoroutine { cont ->
            if (!AndroidTarget.R) {
                cont.resume(null)
                return@suspendCancellableCoroutine
            }
            val handler = Handler(Looper.getMainLooper())
            var attempts = 0
            fun attempt() {
                if (!cont.isActive) return
                attempts++
                try {
                    service.takeScreenshot(
                        Display.DEFAULT_DISPLAY,
                        service.mainExecutor,
                        object : AccessibilityService.TakeScreenshotCallback {
                            override fun onSuccess(screenshot: AccessibilityService.ScreenshotResult) {
                                lastCaptureAt = SystemClock.elapsedRealtime()
                                val frame = runCatching {
                                    screenshot.hardwareBuffer.use { buffer ->
                                        val w = buffer.width
                                        val h = buffer.height
                                        require(w > 0 && h > 0 && w.toLong() * h <= MAX_CAPTURE_PIXELS) { "invalid_size" }
                                        val hardware = checkNotNull(Bitmap.wrapHardwareBuffer(buffer, screenshot.colorSpace))
                                        try {
                                            val software = checkNotNull(
                                                hardware.copy(Bitmap.Config.ARGB_8888, false),
                                            )
                                            try {
                                                val pixels = IntArray(w * h)
                                                software.getPixels(pixels, 0, w, 0, 0, w, h)
                                                VisionFrame(
                                                    w,
                                                    h,
                                                    pixels,
                                                    MomentsVisionDetector.pageBackgroundLuminance(w, h, pixels),
                                                )
                                            } finally {
                                                software.recycle()
                                            }
                                        } finally {
                                            hardware.recycle()
                                        }
                                    }
                                }.getOrNull()
                                if (cont.isActive) cont.resume(frame)
                            }

                            override fun onFailure(errorCode: Int) {
                                val permanent =
                                    errorCode == AccessibilityService.ERROR_TAKE_SCREENSHOT_SECURE_WINDOW ||
                                        errorCode == AccessibilityService.ERROR_TAKE_SCREENSHOT_INVALID_DISPLAY ||
                                        errorCode == AccessibilityService.ERROR_TAKE_SCREENSHOT_NO_ACCESSIBILITY_ACCESS
                                LogUtils.w("moments_vision capture_failed code=$errorCode attempt=$attempts")
                                if (cont.isActive && !permanent && attempts < 2) {
                                    handler.postDelayed({ attempt() }, 400L)
                                } else if (cont.isActive) {
                                    cont.resume(null)
                                }
                            }
                        },
                    )
                } catch (e: Exception) {
                    LogUtils.w("moments_vision capture exception", e)
                    if (cont.isActive) cont.resume(null)
                }
            }
            // takeScreenshot 由主线程发起（与系统无障碍服务交互口径一致，避开后台线程 binder 限制）。
            handler.post { attempt() }
        }

    private fun logEvent(message: String, level: Int = 0, detail: String? = null) {
        LogUtils.i("moments_vision $message${detail?.let { " [$it" + "]" }.orEmpty()}")
        EngineEventLogWriter.log(
            kind = "wechat_moments_vision",
            message = message,
            level = level,
            appId = WECHAT_PACKAGE,
            detail = detail,
        )
    }

    private companion object {
        const val WECHAT_PACKAGE = "com.tencent.mm"
        const val POLL_INTERVAL_MS = 900L
        const val POPUP_WAIT_MS = 700L
        const val MAX_POPUP_ROUNDS = 3
        const val SUCCESS_COOLDOWN_MS = 2500L
        const val FAIL_RETRY_MS = 2500L
        const val POPUP_RESUME_WINDOW_MS = 8000L
        const val SAME_PILL_COOLDOWN_MS = 4000L
        const val MAX_ATTEMPTS_PER_PAGE = 8
        const val MAX_CAPTURE_PIXELS = 12_000_000L

        /** 两次成功截屏的最小间隔（>1s 的 takeScreenshot 系统限频，实测 700ms 被拒）。 */
        const val MIN_CAPTURE_GAP_MS = 1100L
    }
}
