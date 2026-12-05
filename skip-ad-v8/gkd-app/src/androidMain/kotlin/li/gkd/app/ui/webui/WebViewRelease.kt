package li.gkd.app.ui.webui

import android.view.ViewGroup
import android.webkit.WebView

/**
 * v8.0.9 WebView 销毁协议（进入/退出卫士界面残影根治）
 * ─────────────────────────────────────────
 * 根因：destroy() 在 WebView 仍 attach 到视图树时调用——Chromium 的
 * SurfaceView Surface 注销时序与窗口注销竞态，退出后 Surface 内容
 * 残留 → 「残影/重影/旧悬浮层」观感。
 * 协议（顺序敏感）：先从视图树 detach（removeView）→
 * removeJavascriptInterface → stopLoading → destroy。
 *
 * 抽象为纯接口（Target）使「先 detach 再 destroy」顺序可在
 * androidHostTest 单测校验（见 WebViewReleaseProtocolTest）；
 * WebView 适配重载供 MainActivity（onRelease 主路径 + onDestroy
 * 兜底）与 WebViewPage.android.kt 共用。
 *
 * v2.1.8 新增首步 resumeIfPaused：「？」冻结第 12+ 次复发（用户实锤
 * v2.1.7「经常性出现？然后无法点击控制，只能退出重进」）的病灶之一：
 * WebView.pauseTimers() 是**进程级全局**暂停（文档明示 global requests），
 * 曾在 Activity.onPause 调用后若 WebView 在暂停态被 destroy（后台渲染器
 * 被杀 → onRenderProcessGone → recreateWebView → releaseWebViewSafely），
 * 全局暂停状态随实例销毁而泄漏——此后本进程内**任何**新建 WebView 的
 * JS 定时器/解析全部挂起：页面停在静态 HTML「v?」、点击零响应，reload
 * 与整体重建都救不回（新实例同样被全局暂停钉死），只有进程重启（用户
 * 「退出重进」）能复位。本步骤在销毁前显式 onResume() + resumeTimers()
 * 复位全局暂停态，把该泄漏通道焊死（防御纵深：调用方已同步移除
 * pauseTimers 用法，此处为历史残留与未知来源的兜底）。
 */
object WebViewRelease {
    /** 销毁协议步骤的纯抽象（与 android.webkit 解耦，便于单测记录调用顺序） */
    interface Target {
        /** v2.1.8：销毁前复位暂停态（onResume + resumeTimers——全局暂停泄漏兜底） */
        fun resumeIfPaused()

        fun detachFromParent()

        fun removeJavascriptInterface(name: String)

        fun stopLoading()

        fun destroy()
    }

    /** 顺序敏感：resume（全局暂停复位）→ detach 必须先于 destroy（见文件头根因说明） */
    fun run(target: Target, jsInterfaceName: String) {
        target.resumeIfPaused()
        target.detachFromParent()
        target.removeJavascriptInterface(jsInterfaceName)
        target.stopLoading()
        target.destroy()
    }

    /** WebView 适配器（MainActivity "AndroidApp" / WebViewPage "gkd" 共用此协议） */
    fun run(view: WebView, jsInterfaceName: String) {
        run(
            object : Target {
                override fun resumeIfPaused() {
                    // 渲染器已死的实例上这些调用可能抛异常——复位是兜底语义，尽力而为
                    try {
                        view.onResume()
                    } catch (_: Throwable) {
                    }
                    try {
                        view.resumeTimers()
                    } catch (_: Throwable) {
                    }
                }

                override fun detachFromParent() {
                    (view.parent as? ViewGroup)?.removeView(view)
                }

                override fun removeJavascriptInterface(name: String) {
                    view.removeJavascriptInterface(name)
                }

                override fun stopLoading() {
                    view.stopLoading()
                }

                override fun destroy() {
                    view.destroy()
                }
            },
            jsInterfaceName,
        )
    }
}
