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
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import li.gkd.app.MainActivity
import li.gkd.app.app
import li.gkd.app.appScope
import li.gkd.app.error.displayMessage
import li.gkd.app.logging.LogUtils
import li.gkd.app.matching.input.currentTopActivity
import li.gkd.app.settings.SettingsRepository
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
                /* v2.1.30 拍屏自动回流（用户指令「拍照成功之后自动切回卫士的
                 * 新增规则这里，且 30 秒后自动把音量下键拍照关闭」）：
                 * ①拉回卫士并直达自定义规则页（拍屏时卫士必在后台——
                 * isSelfForeground 放行闸保证）；②30 秒窗口自动关闸
                 *（v2.1.31 由 60s 收紧为 30s——防忘记窗口更短，音量键
                 * 更快恢复正常）。 */
                try {
                    VolumeCaptureFlow.onCaptured()
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    LogUtils.e("拍屏自动回流处理失败", e)
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                LogUtils.e("快照触发失败（$source）", e)
                ToastUtils.show("拍屏失败：${e.displayMessage()}", forced = true)
            }
        }
    }
}

/* ═══ v2.1.30 拍屏自动回流 + 30 秒自动关（v2.1.31 由 60s 收紧） ═══
 * 用户指令：音量下键拍照成功之后——①自动切回卫士的「新增规则」；
 * ②30 秒后自动把音量下键拍照关闭（防用户忘记导致无法正常减音量）。
 *  · 回流：拉起 MainActivity（singleTask → onNewIntent）带
 *    EXTRA_SNAP_TO_RULES → MainActivity 推 window.__snapToRules 给 H5
 *    （幂等导航自定义规则页 + 自动展开快照选择器）。
 *    后台启动限制：本应用无障碍服务为系统绑定服务（BAL 豁免清单内），
 *    绝大多数 ROM 可直接拉起；个别 ROM 拒绝时快照已保存 + 系统通知
 *    （snapshotSaved）在场指路，toast 兜底。
 *  · 自动关：每次拍屏成功重置 30s 窗口；到点仍开启（未被用户手动关闭、
 *    无更新拍屏）→ 写设置关闭 + toast 说明（音量键即刻恢复正常）。
 *  · v2.1.43（#2904 用户实锤「快照这个30s太短了，最好把原来的常开加
 *    回来，默认30s关，但是有时候需要长期开快照而没有办法」+ owner 指令
 *    「开启后30秒自动关闭加个按钮，默认30秒可以点击按钮关闭」）：
 *    ① 常开模式（captureVolumeKeepOn=true）不排自动关任务（长期拍屏
 *       场景——H5 面板一键切换，拍完记得手动关，面板同屏有立即关闭钮）；
 *    ② 「开启即计时」：开启拍屏开关本身也起一个 30s 窗口（此前只在拍
 *       屏成功后才计时——开启后迟迟不拍会一直占着音量下键）；
 *    ③ autoOffDeadline() 暴露截止时刻给 H5 实时倒计时（常开/未开启
 *       返回 0）。 */
object VolumeCaptureFlow {
    const val EXTRA_SNAP_TO_RULES = "snap_to_rules_at"
    /* v2.1.31：60s → 30s（用户指令「30 秒不触发音量减键就自动关闭，
     * 以防忘记关闭影响正常减音量」——窗口更短恢复更快） */
    private const val AUTO_OFF_MS = 30_000L

    @Volatile private var lastCaptureAt = 0L
    private var autoOffJob: Job? = null

    /** v2.1.43：自动关截止时刻（epoch ms；0 = 无计时窗口——未开启/常开）。 */
    @Volatile private var autoOffAt: Long = 0L

    /** v2.1.43：H5 倒计时查询（常开或未开启返回 0）。 */
    fun autoOffDeadline(): Long = autoOffAt

    /** v2.1.43：开启即计时——拍屏开关翻开时起 30s 窗口（常开模式不起）。 */
    fun onEnabled() {
        if (!settings.value.captureVolumeChange) return
        if (settings.value.captureVolumeKeepOn) {
            cancelAutoOff()
            return
        }
        armAutoOff()
    }

    /** v2.1.43：开关关闭/常开切换常开时清窗（避免幽灵倒计时把开关拉回）。 */
    fun cancelAutoOff() {
        autoOffJob?.cancel()
        autoOffJob = null
        autoOffAt = 0L
    }

    private fun armAutoOff() {
        val deadline = System.currentTimeMillis() + AUTO_OFF_MS
        autoOffAt = deadline
        autoOffJob?.cancel()
        autoOffJob =
            appScope.launch {
                delay(AUTO_OFF_MS)
                /* 窗口内又有新拍屏/重新开启（job 已被 cancel——防御性复核） */
                if (System.currentTimeMillis() < autoOffAt - 200) return@launch
                autoOffAt = 0L
                if (!settings.value.captureVolumeChange) return@launch
                if (settings.value.captureVolumeKeepOn) return@launch
                try {
                    SettingsRepository.updateSettings { it.copy(captureVolumeChange = false) }
                    ToastUtils.show("音量下键拍屏已自动关闭（30 秒未再拍照，音量键恢复正常）", forced = true)
                    LogUtils.i("音量下键拍屏 30s 自动关闭（防忘记——音量键恢复）")
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    LogUtils.e("音量下键拍屏自动关闭失败", e)
                }
            }
    }

    fun onCaptured() {
        val at = System.currentTimeMillis()
        lastCaptureAt = at
        if (settings.value.captureVolumeKeepOn) {
            /* 常开：只回流不开闸（音量键长期由用户自主管理） */
            returnAfterCapture(at)
            return
        }
        armAutoOff()
        returnAfterCapture(at)
    }

    /**
     * v2.1.44（#2927「截图之后马上跳转到 App 里，想连拍另一张都不行」）：
     * 拍后回流改设置门控——默认留原地（快照已保存 + toast 指路，连拍场景
     * 不被打断）；captureAutoReturn=true 时保留 v2.1.30 自动回卫士直达
     * 规则页的原语义（单张拍完即建规则的节奏）。快照面板提供一键切换。
     */
    private fun returnAfterCapture(at: Long) {
        if (!settings.value.captureAutoReturn) {
            ToastUtils.show("快照已拍好（留在当前应用）——打开卫士即可选按钮建规则", forced = true)
            LogUtils.i("拍屏成功：captureAutoReturn=false 留原地（#2927）")
            return
        }
        bringShieldToFront(at)
    }

    /** v2.1.46（#3011 快照点选可发现性回归）：留原地模式下（captureAutoReturn=
     * false，v2.1.44 #2927 默认）用户按 toast 指引「打开卫士即可选按钮建规则」
     * 手动打开卫士时，MainActivity 用本判断决定是否直达快照点选流。窗口 60s
     * 与 H5 __snapToRules 内「仅 60s 内新快照直达展开」一致；下载让路由
     * H5 侧 updDlActive 闸兜底。 */
    fun isRecentCaptureWithin(windowMillis: Long): Boolean {
        val capturedAt = lastCaptureAt
        if (capturedAt <= 0) return false
        val elapsed = System.currentTimeMillis() - capturedAt
        return elapsed in 0..windowMillis
    }

    private fun bringShieldToFront(at: Long) {
        try {
            val intent =
                Intent(app, MainActivity::class.java)
                    .addFlags(
                        Intent.FLAG_ACTIVITY_NEW_TASK or
                            Intent.FLAG_ACTIVITY_SINGLE_TOP or
                            Intent.FLAG_ACTIVITY_CLEAR_TOP,
                    ).putExtra(EXTRA_SNAP_TO_RULES, at)
            app.startActivity(intent)
        } catch (e: Exception) {
            LogUtils.w("拍屏后拉起卫士失败（快照已保存，系统通知在场指路）", e)
            ToastUtils.show("快照已拍好——打开卫士即可选按钮建规则", forced = true)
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
    /* v2.1.43：拍屏开关翻转联动自动关计时窗——翻开即计时（owner 指令
     * 「开启后30秒自动关闭」），关闭/常开即清窗（不再只在拍屏成功后才
     * 计时——开启后一直不拍的场景音量键被长期占用）。 */
    appScope.launch(Dispatchers.IO) {
        var lastOn = settings.value.captureVolumeChange
        settings.mapState(appScope) { s -> s.captureVolumeChange }.collect { on ->
            if (on != lastOn) {
                lastOn = on
                if (on) VolumeCaptureFlow.onEnabled() else VolumeCaptureFlow.cancelAutoOff()
            }
        }
    }
    /* v2.1.43：常开切换联动——常开启用即清既有计时窗（H5 常开按钮按下、
     * 或设置页直改）；常开关闭时若拍屏仍在开启态则重新起窗。 */
    appScope.launch(Dispatchers.IO) {
        var lastKeepOn = settings.value.captureVolumeKeepOn
        settings.mapState(appScope) { s -> s.captureVolumeKeepOn }.collect { keepOn ->
            if (keepOn != lastKeepOn) {
                lastKeepOn = keepOn
                if (keepOn) {
                    VolumeCaptureFlow.cancelAutoOff()
                } else if (settings.value.captureVolumeChange) {
                    VolumeCaptureFlow.onEnabled()
                }
            }
        }
    }
}
