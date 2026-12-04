package li.gkd.app.snapshot

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.media.AudioManager
import android.view.KeyEvent
import android.view.accessibility.AccessibilityEvent
import androidx.core.content.ContextCompat
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import li.gkd.app.app
import li.gkd.app.appScope
import li.gkd.app.error.displayMessage
import li.gkd.app.logging.LogUtils
import li.gkd.app.matching.input.currentTopActivity
import li.gkd.app.settings.SettingsRepository.settings
import li.gkd.app.util.ScreenUtils
import li.gkd.app.util.ToastUtils
import li.gkd.app.util.launchLogged
import li.gkd.app.util.mapState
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

private const val volumeChangedAction = "android.media.VOLUME_CHANGED_ACTION"

/* v2.1.7：音量下键拍快照真拦截（无障碍 onKeyEvent 消费按键）。
 *
 * 病灶（用户实锤 v2.1.6「你设置的音量下键触发不了，还是直接减音量了，
 * 没有实现拍快照」）：v2.1.5/2.1.6 沿用 GKD 上游的 VOLUME_CHANGED_ACTION
 * 隐式广播方案，两个结构性缺陷：
 *   ① 广播在音量已变化后才发——拦不住系统，音量必然先减小；
 *   ② Android 14+ 及部分国产 ROM（HyperOS/ColorOS 等）对该隐式广播限投/不投，
 *     按了根本收不到——两路叠加 = 用户实测「只减音量，不拍屏」。
 *
 * 修复路线（超越上游）：无障碍服务声明 canRequestFilterKeyEvents +
 * flagRequestFilterKeyEvents（a11y_info_standard/privileged.xml，静态声明
 * 本服务无 setServiceInfo 调用不会被覆写）→ A11yService.onKeyEvent 装载本闸 →
 * 拍屏模式开启时音量下键被消费（return true——音量不再变化）并触发快照。
 * 广播方案保留为兜底：仅个别 ROM 按键过滤失效时（音量变化→广播仍会发），
 * 由广播路径补拍；两路互斥不双拍（按键被消费则音量不变→广播不触发）。
 *
 * 放行清单（返回 false——音量行为完全正常）：非音量下键 · 拍屏模式关 ·
 * 锁屏 · 通话/响铃/VOIP 中（不劫持通话音量键）· 本应用自身在前台
 * （拍自己无意义，且应用内要能正常调音量）。
 */
object VolumeKeySnapshotTrigger {
    /** 拍屏触发防抖（连按/长按重复只拍一张）。 */
    private const val TRIGGER_DEBOUNCE_MS = 1500L

    @Volatile private var lastTriggerTime = -1L

    private val audioManager: AudioManager? by lazy {
        try {
            app.getSystemService(Context.AUDIO_SERVICE) as? AudioManager
        } catch (e: Exception) {
            null
        }
    }

    /** 本应用自身是否在前台（拍自己无意义 + 应用内音量键应正常）。 */
    private fun isSelfForeground(): Boolean = try {
        currentTopActivity.appId == app.packageName
    } catch (e: Exception) {
        false
    }

    /** 通话/响铃/VOIP 通信中（音量键正在控制通话音量，不劫持）。 */
    private fun isInCommunication(): Boolean {
        val am = audioManager ?: return false
        return when (am.mode) {
            AudioManager.MODE_IN_CALL,
            AudioManager.MODE_IN_COMMUNICATION,
            AudioManager.MODE_RINGTONE,
            -> true

            else -> false
        }
    }

    /**
     * 无障碍按键裁决（A11yService.onKeyEvent 主线程回调，必须快速返回）。
     *
     * @return true = 消费该按键（音量不变化）；false = 放行（正常音量行为）。
     */
    fun handleKeyEvent(event: KeyEvent): Boolean {
        if (event.keyCode != KeyEvent.KEYCODE_VOLUME_DOWN) return false
        if (!settings.value.captureVolumeChange) return false
        if (ScreenUtils.isLocked()) return false
        if (isInCommunication()) return false
        if (isSelfForeground()) return false
        return when (event.action) {
            KeyEvent.ACTION_DOWN -> {
                // 长按重复帧只消费不重拍（首帧 repeatCount==0 触发）
                if (event.repeatCount == 0) triggerCapture("volume_down_key")
                true
            }

            KeyEvent.ACTION_UP -> true
            else -> false // ACTION_CANCEL 等奇异帧放行
        }
    }

    internal fun triggerCapture(source: String) {
        val t = System.currentTimeMillis()
        if (t - lastTriggerTime < TRIGGER_DEBOUNCE_MS) return
        lastTriggerTime = t
        appScope.launchLogged {
            try {
                SnapshotCaptureHost.capture()
                LogUtils.i("快照触发成功（$source）")
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                LogUtils.e("快照触发失败（$source）", e)
                ToastUtils.show("拍屏失败：${e.displayMessage()}", forced = true)
            }
        }
    }
}

private fun createVolumeReceiver() =
    object : BroadcastReceiver() {
        var lastVolumeTriggerTime = -1L

        override fun onReceive(context: Context, intent: Intent) {
            if (intent.action == volumeChangedAction) {
                val t = System.currentTimeMillis()
                if (t - lastVolumeTriggerTime > 3000 && !ScreenUtils.isLocked()) {
                    lastVolumeTriggerTime = t
                    /* v2.1.7 兜底路径收严（与按键拦截路径同语义）：
                     * ① 仅音量减小方向（新值 < 旧值）才兜底拍屏——「音量下键=拍快照」
                     *   的语义不再被音量上键误触；隐式 extra 读不到时保持 GKD
                     *   原行为（任意音量变化均触发——个别 ROM 不带 extra）。
                     * ② 本应用自身在前台时不拍（拍自己无意义）。 */
                    val newVolume =
                        intent.getIntExtra("android.media.EXTRA_VOLUME_STREAM_VALUE", Int.MIN_VALUE)
                    val oldVolume =
                        intent.getIntExtra("android.media.EXTRA_PREV_VOLUME_STREAM_VALUE", Int.MIN_VALUE)
                    val directionDown =
                        newVolume == Int.MIN_VALUE ||
                            oldVolume == Int.MIN_VALUE ||
                            newVolume < oldVolume
                    val selfForeground = try {
                        currentTopActivity.appId == app.packageName
                    } catch (e: Exception) {
                        false
                    }
                    if (directionDown && !selfForeground) {
                        VolumeKeySnapshotTrigger.triggerCapture("volume_broadcast_fallback")
                    }
                }
            }
        }
    }

fun initVolumeSnapshotTrigger() {
    var captureVolumeReceiver: BroadcastReceiver? = null
    val changeRegister: (Boolean) -> Unit = {
        captureVolumeReceiver?.let(app::unregisterReceiver)
        captureVolumeReceiver =
            if (it) {
                createVolumeReceiver().apply {
                    ContextCompat.registerReceiver(
                        app,
                        this,
                        IntentFilter(volumeChangedAction),
                        ContextCompat.RECEIVER_EXPORTED,
                    )
                }
            } else {
                null
            }
    }
    appScope.launch(Dispatchers.IO) {
        settings.mapState(appScope) { s -> s.captureVolumeChange }.collect(changeRegister)
    }
}
