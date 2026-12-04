package li.gkd.app

import android.content.Intent
import android.graphics.Color
import android.os.Bundle
import android.webkit.MimeTypeMap
import android.webkit.WebResourceError
import android.webkit.WebResourceRequest
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.viewModels
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.content.FileProvider
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.viewmodel.initializer
import java.io.File
import kotlinx.coroutines.launch
import li.gkd.app.appScope
import li.gkd.app.development.DesktopProfileExport
import li.gkd.app.network.UpdateClient
import li.gkd.app.permission.PermissionRequests
import li.gkd.app.permission.PermissionStates
import li.gkd.app.platform.PlatformResult
import li.gkd.app.platform.lifecycle.onCreated
import li.gkd.app.platform.lifecycle.useLogLifecycle
import li.gkd.app.platform.lifecycle.useMainActivityLifecycle
import li.gkd.app.resources.*
import li.gkd.app.service.StatusService
import li.gkd.app.settings.SettingsRepository.settings
import li.gkd.app.storage.saveToDownloads
import li.gkd.app.ui.MainViewModel
import li.gkd.app.ui.androidState
import li.gkd.app.ui.component.LocalTopBarWindowInsets
import li.gkd.app.ui.createMainViewModel
import li.gkd.app.ui.share.ActivityImeController
import li.gkd.app.ui.share.ActivityResultRequests
import li.gkd.app.ui.theme.installThemedSplashScreen
import li.gkd.app.ui.webui.WebUiBoot
import li.gkd.app.ui.webui.WebUiBridge
import li.gkd.app.ui.webui.WebViewRelease
import li.gkd.app.ui.webui.WebUiState
import li.gkd.app.util.AndroidTarget
import li.gkd.app.util.ToastUtils
import li.gkd.app.util.mapState
import li.gkd.app.util.tryStartActivity
import org.jetbrains.compose.resources.getString

/**
 * 主界面（v8.0.5 · 7.15.14 UI 基座 × GKD 内核）
 * ─────────────────────────────────────────
 * · UI：WebView 装载离线页面 assets/www（7.15.14 原资产：首页/帮助/版本/我的）
 * · 桥接：AndroidApp JS 桥（WebUiBridge）对接 GKD 功能内核（订阅/规则/日志/更新）
 * · URL 白名单：仅放行 file:///android_asset 内页；http(s) 外链一律系统浏览器
 * · 权限/ActivityResult 宿主与 GKD 服务生命周期（StatusService.autoStart）全保留
 *
 * · v8.2.0 进卫士卡顿根治（用户实锤：偶发进入卫士「界面 v?、不能动、只能
 *   退出重进」）：①桥侧白名单/state 改零阻塞热缓存（WebUiState/见桥）；
 *   ②启动看门狗：JS 8 秒未亮 bootOk（桥阻塞/渲染异常）→ 自动 reload
 *   页面（最多 2 次）——「只能退出重进」由 App 代办；③预热线：state/
 *   白名单 memo 提前暖机（页面装载窗口内完成冷 IO，JS 首问即命中）。
 */
class MainActivity : ComponentActivity() {
    val mainVm by
        viewModels<MainViewModel> {
            androidx.lifecycle.viewmodel.viewModelFactory {
                initializer { createMainViewModel() }
            }
        }
    val imeController = ActivityImeController(this)
    private val activityResultHost = ActivityResultRequests.Host(this)
    private val permissionRequestHost = PermissionRequests.Host(this)

    /** 7.15.14 WebView UI 宿主：页面就绪后供 JS 桥回调（netCb/evaluateJavascript） */
    private var webView: WebView? = null

    fun webViewOrNull(): WebView? = webView

    init {
        useMainActivityLifecycle()
        useLogLifecycle()
        onCreated {
            lifecycleScope.launch {
                settings
                    .mapState(lifecycleScope) { s -> s.excludeFromRecents }
                    .collect {
                        app.activityManager.appTasks.forEach { task ->
                            task.setExcludeFromRecents(it)
                        }
                    }
            }
        }
    }

    fun shareFile(file: File, title: String) {
        val uri =
            FileProvider.getUriForFile(
                app,
                "${app.packageName}.provider",
                file,
            )
        val intent =
            Intent(Intent.ACTION_SEND).apply {
                putExtra(Intent.EXTRA_STREAM, uri)
                type = MimeTypeMap.getSingleton().getMimeTypeFromExtension(file.extension)
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
        tryStartActivity(Intent.createChooser(intent, title))
    }

    suspend fun saveFileToDownloads(file: File): PlatformResult<Boolean> {
        if (
            !mainVm.androidState.permissionRequests.ensurePermissions(
                PermissionStates.writeExternalStorage,
            )
        ) {
            return PlatformResult.Success(false)
        }
        val result = saveToDownloads(file)
        if (result !is PlatformResult.Success) {
            ToastUtils.show(getString(Res.string.platform_action_unsupported))
            return PlatformResult.Unsupported
        }
        val savedName = result.value
        ToastUtils.show(getString(Res.string.file_saved_to_downloads, savedName))
        return PlatformResult.Success(true)
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        installThemedSplashScreen()
        enableEdgeToEdge()
        fixTransparentNavigationBar()
        super.onCreate(savedInstanceState)
        activityResultHost.bind(mainVm.androidState.activityResults)
        permissionRequestHost.bind(mainVm.androidState.permissionRequests)
        mainVm.registerCurrent()
        addOnNewIntentListener {
            if (!DesktopProfileExport.handle(this@MainActivity, it))
                mainVm.androidState.handleIntent(it)
            MainActivityIntents.consume(this)
        }
        StatusService.autoStart()
        /* v8.2.0 预热线：state/白名单 memo 提前暖机——页面装载的 0.5~1.5s
         * 窗口内把冷 IO（DB 查询/排序/JSON 构建）做完，JS 首问即命中热缓存
         * （进入卫士首帧零阻塞的配套）。
         * v2.1.1 +更新检查预热（用户指令「优化提速版本更新后的版本弹窗」）：
         * 清单检查与 WebView 装载窗口重叠——JS 首问（netGetUpdateAsync）经
         * UpdateClient.fetchUpdateShared 直接加入在途请求，首见新版本横幅
         * 到场时间从「装载 + 网络」串行和压缩为二者重叠的 max。在途才共享，
         * 手动检查/失败重试永远全新发起（新鲜结论）。 */
        Thread({
            try {
                WebUiState.warmup()
            } catch (_: Throwable) {
            }
            try {
                UpdateClient.prewarm(appScope)
            } catch (_: Throwable) {
            }
        }, "boot-warmup").start()
        setContent {
            // v8.0.8：首帧底色兑底（与 windowBackground / WebView 底色三色一致 #F2F7F3）——
            // WebView 首个合成帧异步就绪前，Compose 首帧即绘制品牌底色，窗口不再真空闪黑
            Box(
                modifier =
                    androidx.compose.ui.Modifier
                        .fillMaxSize()
                        .background(androidx.compose.ui.graphics.Color(0xFFF2F7F3)),
            ) {
                // 7.15.14 WebView UI（绿色主题底色与 style.css --bg 对齐）
                AndroidView(
                    modifier = androidx.compose.ui.Modifier.fillMaxSize(),
                    factory = { ctx ->
                        WebView(ctx).apply {
                            // v8.2.5 关键修复：resumeTimers 必须在这里补一次。
                            // pauseTimers/resumeTimers 虽是实例方法，作用域却是整个进程；
                            // 组合（factory）晚于 Activity.onResume 执行，所以重进 app 时
                            // onResume 里那句 webView?.resumeTimers() 因为 webView 仍为 null
                            // 被整句跳过，上一次退出时打的「全进程暂停」就再没人解除。
                            // 后果：JS 的 rAF / 定时器全部不走，而 H5 首屏正是在 rAF 里上屏，
                            // 所有 .page 停在 display:none —— 白屏；触摸驱动出一帧后 rAF 才
                            // 执行，界面立刻出现（用户看到的就是「点一下就好」）。
                            // 只有「开过 DNS 过滤」才复现，因为 VPN 前台服务让进程常驻，
                            // 退出时的暂停才会被下一次启动继承。
                            if (this@MainActivity.resumedNow) {
                                resumeTimers()
                                onResume()
                            }
                            settings.javaScriptEnabled = true
                            settings.domStorageEnabled = true
                            settings.allowFileAccess = true
                            setBackgroundColor(0xFFF2F7F3.toInt())
                            // v8.2.4 首帧门控改为「浮层遮盖」：WebView 本身从创建起
                            // 完全可见（visibility 与 alpha 都不动），Chromium 因此从
                            // 第一帧起就正常渲染；上一会话残留的旧 buffer 由上层那块
                            // 不透明浮层遮住，onPageCommitVisible 时撤掉。前两版用
                            // INVISIBLE / alpha=0 隐藏 WebView 本体，都依赖「解除门控的
                            // 那一刻 Chromium 愿意重画一帧」——实测部分设备不肯重画，
                            // 窗口停在底色上等第一次触摸，就是「偶发白屏，点一下才好」。
                            addJavascriptInterface(WebUiBridge(this@MainActivity), "AndroidApp")
                            webViewClient = object : WebViewClient() {
                                // v8.0.8：主帧加载失败兑底：本地 asset 加载失败自动重试一次；
                                // 仍失败则展示可读错误页（广告跳过不受影响），不再永久空白
                                private var retried = false

                                override fun onReceivedError(
                                    view: WebView,
                                    request: WebResourceRequest,
                                    error: WebResourceError,
                                ) {
                                    if (!request.isForMainFrame) return
                                    if (!retried) {
                                        retried = true
                                        // v8.0.9：post 排队期间 WebView 可能已被销毁
                                        // （onRelease/退出）——仅当仍是当前存活实例时
                                        // 重试；destroy 后 loadUrl 会抛异常
                                        view.post {
                                            try {
                                                if (this@MainActivity.webViewOrNull() === view) {
                                                    view.loadUrl("file:///android_asset/www/index.html")
                                                }
                                            } catch (_: Throwable) {
                                            }
                                        }
                                        return
                                    }
                                    view.loadDataWithBaseURL(
                                        null,
                                        "<html><body style='background:#F2F7F3;color:#1B4332;" +
                                            "font-family:sans-serif;padding:32px;text-align:center;'>" +
                                            "<h3>页面加载失败</h3><p>卫士界面暂时不可用，广告跳过不受影响。<br/>" +
                                            "请完全退出后重开；若反复出现请上传日志反馈。</p></body></html>",
                                        "text/html",
                                        "utf-8",
                                        null,
                                    )
                                }

                                // 首帧门控解除：主帧首个合成帧已提交，此刻撤掉浮层
                                override fun onPageCommitVisible(view: WebView, url: String?) {
                                    revealWebView(view)
                                }

                                // 首帧门控兜底：个别 WebView 版本/错误页路径
                                // 不回调 onPageCommitVisible——加载完成仍未解除时
                                // 在此解除，防门控卡死
                                override fun onPageFinished(view: WebView, url: String?) {
                                    if (webViewCovered.value) revealWebView(view)
                                }

                                override fun shouldOverrideUrlLoading(
                                    view: WebView,
                                    request: WebResourceRequest,
                                ): Boolean {
                                    val url = request.url.toString()
                                    return when {
                                        // 内页：继续加载（唯一允许的本地来源）
                                        url.startsWith("file:///android_asset/") -> false
                                        // 外链：一律系统浏览器（JS 桥零远程暴露）
                                        url.startsWith("http://") || url.startsWith("https://") -> {
                                            try {
                                                app.tryStartActivity(
                                                    Intent(Intent.ACTION_VIEW, request.url)
                                                        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
                                                )
                                            } catch (_: Throwable) {
                                            }
                                            true
                                        }

                                        else -> true // 其他 scheme 一律拦截
                                    }
                                }
                            }
                            loadUrl("file:///android_asset/www/index.html")
                            this@MainActivity.webView = this
                            // 门控保险丝：页面连 onPageFinished 都没回调（资源损坏、
                            // 渲染进程崩溃重建）时，别让浮层永远盖着——那时用户看到
                            // 的就是纯底色白屏，比露出未完成内容更糟
                            postDelayed(
                                {
                                    if (webViewCovered.value) {
                                        this@MainActivity.revealWebView(this)
                                    }
                                },
                                3_000L,
                            )
                            // v8.2.0 启动看门狗：JS 线程卡死/启动未完成时自动重载页面
                            this@MainActivity.markPageLoaded()
                            this@MainActivity.scheduleBootWatchdog(8000)
                        }
                    },
                    onRelease = { view ->
                        // v8.0.9 销毁协议（组合离开时执行）：先 detach 再 destroy，
                        // 根治退出时 Surface 残留残影；与 onDestroy 兜底共用
                        // releaseWebViewSafely（幂等去重）
                        this@MainActivity.releaseWebViewSafely(view)
                    },
                )
                // v8.2.4 首帧门控浮层：WebView 全程可见，残影与真空帧都由这层
                // 不透明底色遮住（SurfaceView 默认 z-order 在窗口之下，窗口内容
                // 天然画在它上面）。onPageCommitVisible / onPageFinished / 3s
                // 保险丝三处任一到达即撤。浮层不拦截点击，覆盖期极短（首帧提交前）。
                if (webViewCovered.value) {
                    Box(
                        modifier =
                            androidx.compose.ui.Modifier
                                .fillMaxSize()
                                .background(androidx.compose.ui.graphics.Color(0xFFF2F7F3)),
                    )
                }
            }
            LaunchedEffect(Unit) {
                MainActivityIntents.pending(intent)?.let {
                    if (!DesktopProfileExport.handle(this@MainActivity, it))
                        mainVm.androidState.handleIntent(it)
                    MainActivityIntents.consume(this@MainActivity)
                }
            }
        }
    }

    @Volatile private var resumedNow = false

    override fun onResume() {
        resumedNow = true
        webView?.resumeTimers()
        webView?.onResume()
        super.onResume()
    }

    override fun onPause() {
        // 后台功耗：退后台暂停 WebView 布局与全局 JS 定时器（首页 5s/3s setInterval 不再唤醒 CPU）。
        // v8.2.3：同步标记退后台——看门狗仅在前台执法（后台 JS 定时器被冻结、
        // 心跳断流属预期，绝不误判误 reload）。
        resumedNow = false
        webView?.onPause()
        webView?.pauseTimers()
        super.onPause()
    }

    override fun onDestroy() {
        // v8.0.9 兜底销毁：主路径是 AndroidView.onRelease（组合 dispose 时执行
        // 完整销毁协议）；此处仅在真正退出（isFinishing）且 webView 仍存活
        // （onRelease 未跑——组合未及 dispose 的极端时序）时兜底执行同一协议。
        // 重建路径（非 isFinishing）不动 WebView：视树重建自然走 onRelease/
        // 新建 factory，过早 destroy 反而破坏恢复
        if (isFinishing) {
            webView?.let { releaseWebViewSafely(it) }
        }
        super.onDestroy()
    }

    /**
     * v8.0.9 WebView 释放入口（AndroidView.onRelease 主路径 + onDestroy 兜底共用）：
     * · 幂等去重：仅当 view 仍是当前注册实例（webView === view）时执行，
     *   两路径先后到达只释放一次；
     * · 顺序协议见 [WebViewRelease]（先 detach 再 destroy——destroy 时 WebView
     *   仍 attach 会致 Surface 注销时序错乱，退出残影）；
     * · 释放后置空 webView 字段（WebUiBridge.netCb 的存活校验依赖此语义）。
     */
    private fun releaseWebViewSafely(view: WebView) {
        if (webView !== view) return
        try {
            WebViewRelease.run(view, "AndroidApp")
        } catch (_: Throwable) {
        }
        webView = null
    }

    /* ═══ v8.2.0 启动看门狗 → v8.2.3 周期存活性看门狗（「界面冻死」全场景自愈）═══
     * 病理：JS 线程被同步桥调用阻塞（或渲染异常）→ 界面冻死点不动（顶栏停
     * 「v?」/首页停「检查中」/点击零响应）——历史上用户只能划掉重进。
     * v8.2.0 形态缺口（用户实锤「点暂停防护后整个界面动也不能动」）：看门狗
     * 仅在启动后 8s 检查一次、预算 2 次 reload——启动期健康过一次就永久退岗，
     * 运行中任意时刻的 JS 冻死（如暂停防护瞬间桥线程被拖住）无人接管。
     * v8.2.3 对策（与 app.js 心跳升级配套）：
     *  · JS 侧 bootOk 由「初始化一次」升级为持续心跳（初始化 + 5s 轮询 +
     *    visibilitychange 回前台），WebUiBoot.healthy() 语义随之升级为
     *    「JS 线程活着且在前 25s 内报到过」；
     *  · 本看门狗改为周期执法（每 10s 一检，常驻不停）：前台在岗 + 页面
     *    加载满 10s + 心跳断流（!healthy）→ 自动 reload（浏览器进程驱动，
     *    不受卡死的 JS 线程影响）；
     *  · 防抖三闸：两次 reload 至少隔 15s（页面重载需时间重新报到）；
     *    10 分钟滑窗内最多 5 次（病理性反复冻死也不会无限重启风暴）；
     *    仅前台执法（后台心跳断流属 pauseTimers 预期，不误判）。
     * 重载后 memo 已热，二次启动即快。（与 index.html 的 5s 保险丝文案
     * 「正在自动恢复」联动，用户零操作。） */
    private var bootReloads = 0
    private var watchdogPending = false
    private var lastReloadAt = 0L
    private var pageLoadedAt = 0L
    private val reloadHistory = java.util.ArrayDeque<Long>()

    /**
     * v8.2.4 首帧门控状态（Compose 状态驱动浮层显隐）：
     * true＝页面首帧还没提交，不透明底色浮层盖在 WebView 上面。
     */
    private val webViewCovered = androidx.compose.runtime.mutableStateOf(true)

    /** 页面导航时刻登记（WebView 创建 / reload 前调用——看门狗的加载宽限基准） */
    private fun markPageLoaded() {
        pageLoadedAt = System.currentTimeMillis()
    }

    /**
     * 解除 WebView 首帧门控：撤掉上层遮盖浮层。
     *
     * WebView 本体全程可见（v8.2.4 起不再动它的 visibility/alpha），所以这里
     * 不再需要强制重绘兜底——Chromium 从创建起就在持续产出帧，浮层一撤，
     * 最近一帧就在屏幕上。invalidate 保留一次无害调用，覆盖个别旧 WebView
     * 版本浮层移除当帧不重排的时序。
     */
    private fun revealWebView(view: WebView) {
        webViewCovered.value = false
        // 页面能提交首帧，说明确实在前台跑着；此时再确认一次定时器处于恢复态。
        // 只在 resumedNow 为真时调用——退后台期间保持暂停才算省电，别在这里破功。
        if (resumedNow) {
            runCatching { view.resumeTimers() }
        }
        view.invalidate()
    }

    private fun scheduleBootWatchdog(delayMs: Long) {
        if (watchdogPending) return
        watchdogPending = true
        android.os.Handler(android.os.Looper.getMainLooper()).postDelayed({
            // SAM(Runnable) lambda 内禁用 label return——条件链等价表达
            watchdogPending = false
            val stillAlive = !isDestroyed && !isFinishing
            val wv = if (stillAlive) webView else null
            val now = System.currentTimeMillis()
            // 加载宽限（与 v8.2.0 首检 8s 对齐）：页面刚导航过（创建/reload）
            // 给足 8s 重新报到，不误杀
            val pageAgeOk = pageLoadedAt == 0L || now - pageLoadedAt >= 8_000L
            // 防抖闸 1：两次 reload 至少隔 15s
            val reloadSpacingOk = now - lastReloadAt >= 15_000L
            // 防抖闸 2：10 分钟滑窗内最多 5 次（病理性反复冻死不致重启风暴）
            while (reloadHistory.isNotEmpty() && now - reloadHistory.first() > 600_000L) {
                reloadHistory.removeFirst()
            }
            val reloadBudgetOk = reloadHistory.size < 5
            if (wv != null && resumedNow && pageAgeOk &&
                !WebUiBoot.healthy() && reloadSpacingOk && reloadBudgetOk
            ) {
                bootReloads++
                lastReloadAt = now
                reloadHistory.addLast(now)
                try {
                    markPageLoaded()
                    wv.reload()
                } catch (_: Throwable) {
                }
            }
            // 常驻周期执法（活动已销毁则链条终止防泄漏；WebView 已释放则
            // 条件全 false 自然空转，零开销）
            if (stillAlive) {
                scheduleBootWatchdog(10_000L)
            }
        }, delayMs)
    }

    private fun fixTransparentNavigationBar() {
        // 修复在浅色主题下导航栏背景不透明的问题
        if (AndroidTarget.Q) {
            window.isNavigationBarContrastEnforced = false
        } else {
            @Suppress("DEPRECATION")
            window.navigationBarColor = Color.TRANSPARENT
        }
    }
}

private object MainActivityIntents {
    private val consumed = Intent()

    fun pending(intent: Intent?): Intent? = intent?.takeUnless { it === consumed }

    fun consume(activity: MainActivity) {
        activity.intent = consumed
    }
}
