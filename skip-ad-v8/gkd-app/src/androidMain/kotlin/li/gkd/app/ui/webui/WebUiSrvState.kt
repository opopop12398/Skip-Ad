package li.gkd.app.ui.webui

import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import li.gkd.app.appScope
import li.gkd.app.logging.LogUtils
import li.gkd.app.service.A11yService
import li.gkd.app.settings.SettingsRepository

/**
 * v8.2.8 服务状态推送层（首页 hero 按钮「点了不变/要切页才变」根治的另一半）
 * ─────────────────────────────────────────────
 * 病理：hero 按钮状态（守护中/已暂停/待恢复/未开启）此前只能靠 JS 5s 轮询
 * 拉取——点击「暂停防护」后 150ms 的回读若被桥线程瞬时不畅拖住（或撞上
 * minimal 兜底），hero 就停在旧态，直到切页/重进才由下一次轮询纠正。
 *
 * 对策（推送 + 拉取 + 乐观渲染三层）：
 * · 本 watcher 常驻收集 [A11yService.isRunning] × settings.enableAutomator，
 *   任一变化（150ms 防抖合流）即推 `window.__srvStateCb({running,masterOn})`
 *   到当前 WebView——用户点击 setMasterOn 后原生侧 StateFlow 变化 → 推送
 *   到达 → JS 即时重渲染，不再依赖轮询时序；
 * · 推送经 [WebUiPush] 单一出口（最新 bridge 实例注册 sink；Activity 重建
 *   后旧 sink 被 WeakReference 自然失效，零泄漏）；
 * · JS 侧另有乐观渲染（点击瞬间先行呈现目标态），推送负责纠偏确认。
 *
 * 线程安全：started 幂等闸；三个 @Volatile 快照供桥同步读兜底。
 */
object WebUiPush {
    @Volatile internal var sink: ((String) -> Unit)? = null

    fun push(js: String) {
        sink?.invoke(js)
    }
}

object WebUiSrvState {
    @Volatile private var started = false

    /** 最近一次推送的快照（桥同步读兜底用；推送才是主通道） */
    @Volatile var running: Boolean = false
    @Volatile var masterOn: Boolean = false

    fun start() {
        if (started) return
        synchronized(this) {
            if (started) return
            started = true
        }
        appScope.launch {
            try {
                combine(
                    A11yService.isRunning,
                    SettingsRepository.settings
                        .map { it.enableAutomator }
                        .distinctUntilChanged(),
                ) { running, masterOn -> running to masterOn }
                    .debounce(150L)
                    .collect { (running, masterOn) ->
                        this@WebUiSrvState.running = running
                        this@WebUiSrvState.masterOn = masterOn
                        WebUiPush.push(
                            "window.__srvStateCb && window.__srvStateCb(" +
                                "{\"running\":$running,\"masterOn\":$masterOn})"
                        )
                    }
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: Throwable) {
                LogUtils.w("srv state watcher stopped", e)
            }
        }
    }
}
