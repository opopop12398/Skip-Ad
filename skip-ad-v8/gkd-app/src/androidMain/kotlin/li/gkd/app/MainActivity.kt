package li.gkd.app

import android.content.Intent
import android.graphics.Color
import android.os.Bundle
import android.util.Log
import android.view.View
import android.webkit.MimeTypeMap
import android.webkit.RenderProcessGoneDetail
import android.webkit.WebResourceError
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.viewModels
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.imePadding
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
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
import li.gkd.app.ui.webui.WebUiPush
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
    companion object {
        /** 原生页（规则 / 应用）请求 H5 直达某个功能子页的 Intent extra（页面 id）。 */
        const val EXTRA_OPEN_PAGE = "li.gkd.app.extra.OPEN_PAGE"

        /** 可选：直达某一条自定义规则的编辑器（"scope\u0001appId\u0001groupKey"，groupKey<0 = 新建）。 */
        const val EXTRA_OPEN_RULE = "li.gkd.app.extra.OPEN_RULE"
    }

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

    /* ═══ v2.1.16 侧边返回手势（全面屏习惯迁移）═══
     * 用户指令：全面屏手机都习惯侧边返回——此前侧滑/返回键直接退出卫士，
     * 必须点左上角 < 才能逐层返回。现协议：H5 功能子页栈有层 / 任一弹窗
     * 在场时（H5 经 AndroidApp.setH5CanBack 推送旗标），返回 = 逐层返回；
     * 根页时旗标 false，返回走系统默认（退出）。
     * 单例注册（onCreate 一次，跨 WebView 重建存续）：回调里实时取当前
     * webView 执行 __h5Back——旧实例重建后旗标由新页面 init 重同步，
     * 无双重拦截风险（v2.1.5 WebView 重建代际语义不变）。 */
    private val h5BackCallback =
        object : androidx.activity.OnBackPressedCallback(false) {
            override fun handleOnBackPressed() {
                webViewOrNull()?.let { wv ->
                    try {
                        wv.evaluateJavascript("window.__h5Back && window.__h5Back()", null)
                    } catch (_: Exception) {}
                }
            }
        }

    /** JS 桥入口（WebUiBridge.setH5CanBack）：H5 导航/弹窗状态变化时同步旗标 */
    fun h5BackFlag(can: Boolean) {
        h5BackCallback.isEnabled = can
    }

    /* ═══ v2.1.55 原生页 → H5 子页直达 ═══
     * 规则 / 应用原生页里的「拍屏选点创建」「编辑自定义规则」仍由 H5 的
     * 自定义规则页完成：原生页带 EXTRA_OPEN_PAGE 拉起本活动（singleTask →
     * onNewIntent），这里把页面 id 推给 H5（WebUiPush → window.__openPage）。
     * 双发（即时 + 800ms 重试）同拍屏回流：WebView 恰在重建窗口时首推可能
     * 被旧实例吞掉，H5 侧 __openPage 幂等。页面 id 只允许字母数字与 -_。 */
    private fun handleOpenPage(intent: Intent?) {
        val pageId = intent?.getStringExtra(EXTRA_OPEN_PAGE) ?: return
        try {
            intent.removeExtra(EXTRA_OPEN_PAGE)
        } catch (_: Throwable) {
        }
        val safe = pageId.filter { it.isLetterOrDigit() || it == '-' || it == '_' }
        val rule = intent.getStringExtra(EXTRA_OPEN_RULE)
        try {
            intent.removeExtra(EXTRA_OPEN_RULE)
        } catch (_: Throwable) {
        }
        // 三段都只放行字母数字与 . _ -（scope / 包名 / key），其余字符一律丢弃
        val ruleJs =
            rule?.split('\u0001')?.takeIf { it.size == 3 }?.let { parts ->
                val clean = parts.joinToString("','") { p -> p.filter { it.isLetterOrDigit() || it == '.' || it == '_' || it == '-' }.take(128) }
                "window.__editCustomRule && window.__editCustomRule('$clean');"
            }
        fun push() =
            try {
                WebUiPush.push("window.__openPage && window.__openPage('$safe');" + (ruleJs ?: ""))
            } catch (_: Throwable) {
            }
        if (safe.isNotEmpty()) push()
        android.os.Handler(mainLooper).postDelayed({ if (safe.isNotEmpty()) push() }, 800)
    }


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
        /* v2.1.16 侧边返回手势：单例注册（生命周期随 Activity，自动解绑）。
         * Manifest enableOnBackInvokedCallback=false（legacy 模式）——返回
         * 手势/按键均经 onBackPressed → dispatcher，旗标拦截与系统默认
         * （不拦截时退出）同源生效。 */
        onBackPressedDispatcher.addCallback(this, h5BackCallback)
        activityResultHost.bind(mainVm.androidState.activityResults)
        permissionRequestHost.bind(mainVm.androidState.permissionRequests)
        mainVm.registerCurrent()
        addOnNewIntentListener {
            if (!DesktopProfileExport.handle(this@MainActivity, it))
                mainVm.androidState.handleIntent(it)
            handleOpenPage(it) // v2.1.55 原生页直达 H5 子页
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
            /* v2.1.54 装后清理：私有更新目录里「已安装版本及更早版本」的
             * 安装包开机即清（不留垃圾；未安装的新包保留）。失败只记日志。 */
            try {
                li.gkd.app.platform.UpdateApkVerifier.cleanupInstalledApks(li.gkd.app.storage.appStorage().sharedCache)
            } catch (_: Throwable) {
            }
        }, "boot-warmup").start()
        setContent {
            // v8.0.8：首帧底色兑底（与 windowBackground / WebView 底色三色一致 #F2F7F3）——
            // WebView 首个合成帧异步就绪前，Compose 首帧即绘制品牌底色，窗口不再真空闪黑
            // v2.1.6：imePadding——edge-to-edge（DecorFitsSystemWindows=false）下
            // adjustResize 不再自动缩视图，键盘弹出时 WebView 必须由 Compose 让位。
            // 用户实锤 v2.1.5「手动填写也不能用」的病灶：底部抽屉被键盘整块盖住。
            Box(
                modifier =
                    androidx.compose.ui.Modifier
                        .fillMaxSize()
                        .imePadding()
                        .background(androidx.compose.ui.graphics.Color(0xFFF2F7F3)),
            ) {
                // v2.1.5 WebView 重建代际（「？」冻结终极自愈）：key 变化 → AndroidView
                // 整体重建（旧实例 onRelease 销毁、新实例 factory 重建）——与「退出重进」
                // 等效但零用户操作。挂后台渲染器被杀后 reload 救不活的僵尸态由它兜底。
                key(webViewGeneration.intValue) {
                // 7.15.14 WebView UI（绿色主题底色与 style.css --bg 对齐）
                AndroidView(
                    modifier = androidx.compose.ui.Modifier.fillMaxSize(),
                    factory = { ctx ->
                        WebView(ctx).apply {
                            // 建实例时复位一次全局定时器态（防御兜底，非主修复）。
                            //
                            // 历史：v8.0.9 的 onPause 调过 pauseTimers()，它是**进程级**全局
                            // 暂停；VPN 前台服务让进程常驻时，该暂停态被下一次启动继承 →
                            // JS 的 rAF/定时器全不走 → H5 首屏（在 rAF 里上屏）停在
                            // display:none 白屏，触摸驱动一帧后才出来。组合（factory）晚于
                            // Activity.onResume 执行，所以那时 onResume 里的
                            // webView?.resumeTimers() 因 webView 仍为 null 整句被跳过。
                            //
                            // 上游 v2.1.8 已根治：全局 pauseTimers/resumeTimers 全部移除
                            // （见 onResume/onPause 注释与 WebViewRelease.resumeIfPaused），
                            // 本进程内已无暂停源。这里保留一次幂等复位，只为兜住「未知来源
                            // 的残留暂停态」——与 WebViewRelease 的防御纵深口径一致。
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
                                /* v2.1.6「？」回前台冻结真根治（第 11+ 次复发）：挂后台期间
                                 * 渲染器进程被系统杀 → WebView 对象成僵尸（表面停在上
                                 * 一帧「？/检查中」，reload() 永远无效）。v2.1.5 的心跳
                                 * 阶梯走到重建要 ~41s——用户根本等不到，感知就是
                                 * 「又 ？ 了，必须退出重进」。本回调是 Chromium 渲染器
                                 * 死亡的权威信号（minSdk 26 全设备可用）：即刻隐藏死
                                 * 视图（兑底色接管，不再显示僵尸帧）+ post 整体重建
                                 * （回调内禁止直接 destroy——Chromium 约束，post 出去
                                 * 走既有 recreateWebView 协议）。返回 true = App 自行
                                 * 处理，系统不再杀 App。 */
                                override fun onRenderProcessGone(
                                    view: WebView,
                                    detail: RenderProcessGoneDetail,
                                ): Boolean {
                                    try {
                                        view.visibility = View.GONE
                                    } catch (_: Throwable) {
                                    }
                                    Log.w(
                                        "AdShield",
                                        "WebView renderer gone (crashed=" + detail.didCrash() +
                                            ", resumed=" + resumedNow + ") → " +
                                            (if (resumedNow) "recreate now" else "defer to next resume"),
                                    )
                                    /* v2.1.8：后台不重建——重建的新渲染器大概率再被杀
                                     * （白烧风暴预算，3 次烧完后续真死就永远搁浅）；
                                     * 死实例留 GONE 态（Compose 底色兜底），回前台
                                     * onResume 由 pendingRendererRebuild 立即重建。
                                     * 前台（用户正在看）仍即刻重建。 */
                                    view.post {
                                        if (resumedNow) {
                                            recreateWebView()
                                        } else {
                                            pendingRendererRebuild = true
                                        }
                                    }
                                    return true
                                }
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

                                // v2.1.21 字体服务（显示模块 · 字体管理）：
                                // @font-face 的 src=localfont/<file> 由本拦截器
                                // 映射 filesDir/fonts/<file>（文件名安全闸在
                                // FontStore.serve 内强制——H5 URL 输入绝不直接
                                // 拼路径）。仅拦截 www/localfont/* 子路径，其余
                                // file:///android_asset 请求走默认 asset 装载。
                                // shouldInterceptRequest 在 WebView 后台线程执行
                                // ——文件 IO 合法。
                                //
                                // v2.1.28 根因修复（用户实锤「应用了但卫士里的
                                // 字体并没有改变」）：页面 URL 是
                                // file:///android_asset/www/index.html（三斜杠），
                                // Android Uri 对空 authority 的 host 恒返回 null、
                                // pathSegments 首段是 "android_asset"——旧判别
                                // 「url.host == "android_asset" && segs.size == 3
                                // && segs[0] == "www"」从不命中 → @font-face 的
                                // localfont 请求全部 404 → 字体应用永远不生效
                                // （仅按钮状态翻转到「使用中」）。改为 path 前缀
                                // 判别（对 file://android_asset/... 双斜杠写法也
                                // 兼容），文件名段禁再含路径分隔符。
                                override fun shouldInterceptRequest(
                                    view: WebView,
                                    request: WebResourceRequest,
                                ): WebResourceResponse? {
                                    val url = request.url
                                    if (url.scheme == "file") {
                                        val path = url.path ?: ""
                                        val marker = "/www/localfont/"
                                        val idx = path.lastIndexOf(marker)
                                        if (idx >= 0) {
                                            val name = path.substring(idx + marker.length)
                                            if (name.isNotEmpty() && !name.contains('/')) {
                                                return li.gkd.app.font.FontStore.serve(name)
                                            }
                                        }
                                    }
                                    return null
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
                } // key(webViewGeneration) —— WebView 重建代际块闭合
            }
            LaunchedEffect(Unit) {
                MainActivityIntents.pending(intent)?.let {
                    if (!DesktopProfileExport.handle(this@MainActivity, it))
                        mainVm.androidState.handleIntent(it)
                    handleOpenPage(it) // v2.1.55 原生页直达 H5 子页（冷启动路径）
                    MainActivityIntents.consume(this@MainActivity)
                }
            }
        }
    }

    @Volatile private var resumedNow = false

    /** v2.1.5 WebView 重建代际（0 起单调递增——「？」僵尸态终极自愈）。 */
    private val webViewGeneration = mutableIntStateOf(0)

    /* v2.1.8：后台渲染器死亡 → 回前台第一时间重建的待办标记。
     * onRenderProcessGone 在后台触发时不再立即 recreateWebView——
     * 后台重建的实例大概率又被系统杀掉（白烧风暴预算），且用户看不见。
     * 标记后回 onResume 立即重建（见 onResume）。 */
    @Volatile private var pendingRendererRebuild = false

    override fun onResume() {
        resumedNow = true
        webView?.onResume()
        super.onResume()
        /* v2.1.8（「？」冻结第 12+ 次复发终局修复，用户实锤 v2.1.7「经常性
         * 出现？然后无法点击控制，只能退出重进」）：
         * ① 全局 pauseTimers()/resumeTimers() 彻底移除——pauseTimers 是进程级
         * 全局暂停，Activity.onPause 后 WebView 在暂停态被 destroy（后台
         * 渲染器被杀→重建链）会泄漏全局暂停态：此后新建的所有 WebView
         * JS 定时器/解析全部挂起（页面停在静态 HTML「v?」、点击零响应、
         * reload 与重建都救不回，只有进程重启能复位 = 用户被迫「退出重进」）。
         * 7.15.14 原版 MainActivity 从未用过 pauseTimers（仅 per-WebView 的
         * onPause/onResume，无全局语义、无泄漏面）——v8.0.9 所谓「对齐
         * MainActivity 语义」实际引入了原版没有的全局调用。本版回归原版：
         * 只保留 webView.onPause()/onResume()。后台 5s 轮询的功耗可忽略，
         * 且后台 JS 存活 = 心跳持续 = 回前台 healthy() 判定准确（无误判
         * 误 reload 的另一面收益）。
         * ② 后台渲染器死亡（pendingRendererRebuild）回前台立即重建；
         * ③ 「曾活过后冻死」的页面（bootOkAt>0 但心跳断流）回前台跳过
         * reload 阶梯直接重建——reload 对僵尸渲染器无效（v2.1.5 实锤），
         * 阶梯拖到 ~15-27s 就是用户感知的「？又出现了」。 */
        if (pendingRendererRebuild) {
            pendingRendererRebuild = false
            recreateWebView()
        } else {
            android.os.Handler(mainLooper).postDelayed({ watchdogCheck() }, 300)
        }
    }

    override fun onPause() {
        // 后台功耗：退后台暂停 WebView 布局与渲染（per-WebView 语义，无全局副作用）。
        // v8.2.3：同步标记退后台——看门狗仅在前台执法。
        // v2.1.8：移除 pauseTimers()（全局 JS 定时器冻结）——全局暂停态在
        // 「暂停中 destroy」场景泄漏，是「？」+点击无响应只能退出重进的
        // 结构性根因（详见 onResume ① 与 WebViewRelease.resumeIfPaused）。
        resumedNow = false
        webView?.onPause()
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

    /* v2.1.5→v2.1.6 升级阶梯：reload ≥12s 后仍无心跳 = reload 无效；1 发无效
     * 即放弃 reload、整体重建 WebView（recreateWebView）——v2.1.5 的 ×2/20s
     * 阶梯走到重建要 ~41s，用户实锤等不到（感知就是「又 ？ 了」）。主根治
     * 已由 onRenderProcessGone 携接（渲染器死亡即刻重建），本阶梯只兜
     * JS 冻死但回调未及的残余场景，越快越好。健康恢复（JS 心跳到场）计数清零。 */
    @Volatile private var ineffectiveReloads = 0
    @Volatile private var lastReloadEffectCheckAt = 0L

    /** 页面导航时刻登记（WebView 创建 / reload 前调用——看门狗的加载宽限基准）。
     *  v2.1.5：同点 [WebUiBoot.reset]——重载后旧心跳作废，新页面 JS 首次报到才判活
     *  （否则旧心跳还能“新鲜”最长 25s，拖慢冻死检测）。 */
    private fun markPageLoaded() {
        pageLoadedAt = System.currentTimeMillis()
        WebUiBoot.reset()
    }

    /** v2.1.5 WebView 整体重建（「？」僵尸态终极自愈）：与「退出重进」等效但零用户操作。
     *  reload ×N 仍不活时由看门狗升级路径调用；v2.1.6 主入口 = onRenderProcessGone
     *  （渲染器死亡权威信号，即刻调用）。UI 线程释放旧实例 + 代际 +1（key 变化 →
     *  AndroidView 销毁重建，factory 重新装载页面）。
     *  v2.1.6 风暴闸：10 分钟滑窗内最多 3 次——后台渲染器反复被杀时不再无限
     *  空转重建（闸满后交回回前台看门狗接管）。
     *  v2.1.8：限额 3→6 + 闸满转待办——后台死亡已改由 pendingRendererRebuild
     *  延迟到回前台重建（不再烧预算），闸内消耗只剩「用户在场」的重建，
     *  6 次覆盖重度前后台切换；闸满时置 pendingRendererRebuild，下一轮
     *  onResume（滑窗前移后）自动重试，死视图不再永久搁浅。 */
    private val rebuildHistory = java.util.ArrayDeque<Long>()
    private fun recreateWebView() {
        runOnUiThread {
            val now = System.currentTimeMillis()
            while (rebuildHistory.isNotEmpty() && now - rebuildHistory.first() > 600_000L) {
                rebuildHistory.removeFirst()
            }
            if (rebuildHistory.size >= 6) {
                Log.w("AdShield", "recreateWebView: storm guard hit (${rebuildHistory.size}/10min), defer")
                pendingRendererRebuild = true
                return@runOnUiThread
            }
            rebuildHistory.addLast(now)
            try {
                webView?.let { releaseWebViewSafely(it) }
            } catch (_: Throwable) {
            }
            // 新实例从零渲染，首帧提交前重新盖浮层（否则重建瞬间可能露出旧 buffer）
            webViewCovered.value = true
            webViewGeneration.intValue += 1
        }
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
            watchdogPending = false
            watchdogCheck()
            // 常驻周期执法（活动已销毁则链条终止防泄漏；WebView 已释放则
            // 条件全 false 自然空转，零开销）
            if (!isDestroyed && !isFinishing) {
                scheduleBootWatchdog(10_000L)
            }
        }, delayMs)
    }

    /** v2.1.5 抽出：看门狗单次体检（周期链与回前台快检共用同一判定）。
     *  v2.1.8 快路：回前台体检发现「曾活过后冻死」（bootOkAt>0 且心跳断流）
     *  时直接重建，跳过 reload 阶梯——reload 对僵尸渲染器无效（v2.1.5 实锤），
     *  阶梯耗时 15-27s 恰是用户反复实锤的「？又出现了」。仅「从未活过」
     *  （bootOkAt==0，启动加载卡住）保留 reload 优先（加载慢/首次桥阻塞，
     *  reload 代价小且多数有效）。 */
    private fun watchdogCheck() {
        // SAM(Runnable) lambda 内禁用 label return——条件链等价表达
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
            // v2.1.8 快路：「曾活过后冻死」直接重建（等效用户手动退出重进）
            if (WebUiBoot.bootOkAt > 0L) {
                lastReloadAt = now
                lastReloadEffectCheckAt = now
                reloadHistory.addLast(now)
                recreateWebView()
                return
            }
            /* v2.1.6 提速阶梯：reload 满 12s 仍无心跳 = 无效；1 发无效直接重建
             * （不再 ×2）——主根治已是 onRenderProcessGone，这里只兜残余。 */
            if (lastReloadAt > 0 && now - lastReloadAt >= 12_000L &&
                now - lastReloadEffectCheckAt >= 10_000L
            ) {
                lastReloadEffectCheckAt = now
                bootReloads++
                lastReloadAt = now
                reloadHistory.addLast(now)
                recreateWebView()
            } else {
                bootReloads++
                lastReloadAt = now
                reloadHistory.addLast(now)
                try {
                    markPageLoaded()
                    wv.reload()
                } catch (_: Throwable) {
                }
            }
        } else if (WebUiBoot.healthy()) {
            // v2.1.5：健康恢复 → reload 无效计数清零
            ineffectiveReloads = 0
        }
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
