package li.gkd.app.dns

import android.app.AppOpsManager
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.ServiceInfo
import android.content.res.Configuration
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.graphics.drawable.Icon
import android.net.ConnectivityManager
import android.net.LinkProperties
import android.net.Network
import android.net.NetworkCapabilities
import android.net.NetworkRequest
import android.net.VpnService
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.ParcelFileDescriptor
import android.os.PowerManager
import android.os.Process
import android.os.SystemClock
import android.provider.Settings
import android.view.View
import java.io.FileInputStream
import li.gkd.app.MainActivity
import java.io.FileOutputStream
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.Inet4Address
import java.net.Inet6Address
import java.net.InetAddress
import java.net.Socket
import java.util.concurrent.ArrayBlockingQueue
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong

/**
 * 本地 VPN 形式的 DNS 过滤：
 * 把虚拟接口地址（10.111.0.1/32）注册成系统 DNS，并给这个地址加路由；
 * 另外给国内几家公共解析器的地址（见 [DnsTakeover.V4]）也各加一条 /32 路由，
 * 好让「App 自己指定服务器、硬编码 223.5.5.5 / 114.114.114.114」的查询同样进 tun。
 * 除了这些 DNS 地址，其它流量完全不经过 VPN。
 *
 * 进 tun 的查询交给 DnsPipeline：命中规则就本地造 NXDOMAIN / 0.0.0.0 应答，
 * 没命中就经 protect() 的 socket 转发上游并把结果写回；TCP 由 TcpDnsProxy 负责封装。
 * 被接管地址上非 53 端口的流量（按 IP 直连的 DoH / DoT、探针连接）直接回 RST / 端口不可达，
 * 免得客户端干等超时（见 readLoop）。
 */
class DnsVpnService : VpnService() {

    companion object {
        const val ACTION_STOP = "li.gkd.app.dns.STOP"
        const val ACTION_RELOAD = "li.gkd.app.dns.RELOAD"

        private const val CHANNEL_ID = "shielddns"

        /**
         * 「防护已失效」用单独的渠道，重要级别 DEFAULT。
         *
         * 运行中那条挂在 LOW 渠道上没问题（前台服务通知本身不会被折叠），但失效提示如果
         * 也是 LOW/静默，MIUI 会把它收进「更多通知」——用户得点开才能看到，等于提醒失效。
         * DEFAULT + ongoing 之后它会作为一张独立卡片直接出现。
         */
        private const val STATUS_CHANNEL_ID = "shielddns_status"
        private const val NOTIF_ID = 1

        /** 关掉防护后留在通知栏的「已失效」提示，和运行中的那条分开，互不覆盖。 */
        private const val NOTIF_ID_OFF = 1002
        private const val VPN_ADDR = "10.111.0.2"

        /**
         * 注册给系统的 DNS 地址，也是 tun 自己在这一侧的地址。
         *
         * 公开出来是给界面用的：判断「系统当前下发的 DNS 是不是已经指过来了」，
         * 只能拿这个地址去比对，写死两份字符串迟早会漂。
         */
        const val DNS_ADDR = "10.111.0.1"

        /**
         * [DNS_ADDR] 的字节形式（ICMP echo 的目标地址判定用）。
         *
         * 从字符串推出来而不是手写四个字节：两边写岔了会导致「ping 10.111.0.1 又不通」，
         * 而且这种错单测也发现不了（测试会照着错的字节去测）。
         */
        internal val DNS_ADDR_BYTES: ByteArray =
            DNS_ADDR.split('.').map { it.toInt().toByte() }.toByteArray()

        private const val DEFAULT_ENHANCE_PKG = "com.phoenix.read"

        /**
         * 连续转发失败多少次就重采一次上游。
         *
         * 8 次是个折中：太敏感会在"某个域名本身就解析不了"时被误触发，太迟钝则
         * 一次切网要等几十个查询才恢复。单个查询最长 4 秒超时，8 次大致相当于
         * 十几秒的持续失败——已经是"确实不对"而不是"偶发丢包"。
         */
        private const val HEAL_AFTER_FAILS = 8

        /** 两次自愈之间的最小间隔，防"上游真的没救"时按查询速率反复采集。 */
        private const val HEAL_MIN_GAP_MS = 2_000L

        @Volatile
        private var alive = false

        /** 用户最后一次点「关闭」的时间，界面用它避免刚关又被告知「还在运行」。 */
        @Volatile
        var lastStopAt: Long = 0L

        /** 同进程单实例引用：关闭时直接调 teardownAll，不依赖 stopService 的时序。 */
        @Volatile
        private var instance: DnsVpnService? = null

        /** 服务与界面同进程，这个标志比查 VPN 传输类型更准（不会把别的 VPN 应用当成自己）。 */
        fun isRunning(): Boolean = alive

        /** 已经有一次 stop→start 在 1.5 秒的等待里，别再叠第二次。 */
        private val restartPending = java.util.concurrent.atomic.AtomicBoolean(false)

        /** 被撤销后等多久再判断：给系统清理刚掉的 VPN 网络留时间，否则会被自己坑。 */
        private const val AUTO_RECONNECT_DELAY_MS = 3_000L

        /** 防抖：60 秒内最多试 2 次，避免「被反复撤销」时陷入无限重连。 */
        private const val AUTO_RECONNECT_WINDOW_MS = 60_000L
        private const val AUTO_RECONNECT_MAX_TRIES = 2

        /** 探测「是否有别的 VPN」的间隔：残留网络一般 1-2 秒就消失。 */
        private const val FOREIGN_VPN_PROBE_MS = 1_500L

        /**
         * 判定前复查几次（0/1/2）。
         *
         * 别的 VPN 从 prepare 到 establish 有一两秒的空窗，这段时间它还没出现在网络列表里。
         * 我们在这空窗里 establish 会直接把它顶掉 —— 用户看到的就是「一开开屏卫士，别的 VPN 就断」。
         * 所以宁可晚 3 秒连回来，也要多探两次再落子。
         */
        private const val FOREIGN_PROBE_MAX = 2

        /** 让位后多久回看一眼对方走了没有。 */
        private const val YIELD_POLL_MS = 2_000L

        /** 让位的最长等待：超时就放弃自动恢复，留通知让用户手动开。 */
        private const val FOREIGN_WAIT_MAX_MS = 15 * 60_000L

        private var autoTries = 0
        private var autoWindowAt = 0L
        private var autoPending = false

        /**
         * 用户手动关过防护：不再自动连回去。
         *
         * 「关掉开关」和「被系统撤销」最终都走到 onRevoke/teardown，光看状态位分不清，
         * 所以由 [stop] 显式打标记，下一次真正启动时再清掉。
         */
        @Volatile
        private var userStopped = false

        /** 让位轮询的定时任务；非空表示正在等对方 VPN 退出。 */
        private var yieldTask: Runnable? = null
        private var yieldSince = 0L

        /**
         * VpnService.onRevoke 之后尝试自己连回去。
         *
         * 系统撤销 VPN 不会告诉我们原因，只能自己排：
         *  - 没有别的 VPN → 大概率是被系统/ROM 清掉，可以连回去；
         *  - 有别的 VPN（或它正在建立）→ 是用户在切别的 VPN，让位别抢。抢回来的代价是把
         *    对方那条直接顶掉，用户看到就是「别的 VPN 一开就被掐」，所以这里只挂监听，
         *    等对方那条 VPN 网络消失后再自动连回来；
         *  - VpnService.prepare() 不为 null → 授权被收回，必须用户自己点。
         *
         * Android 12+ 从后台起前台服务会被系统拒绝（ForegroundServiceStartNotAllowed），
         * 这里捕获后保留「已失效」通知，让用户手动开。
         */
        private fun scheduleAutoReconnect(ctx: Context) {
            if (!Prefs.autoReconnect) return
            if (userStopped) return
            if (autoPending) return
            val now = System.currentTimeMillis()
            if (now - autoWindowAt > AUTO_RECONNECT_WINDOW_MS) {
                autoWindowAt = now
                autoTries = 0
            }
            if (autoTries >= AUTO_RECONNECT_MAX_TRIES) return
            autoPending = true
            Handler(Looper.getMainLooper()).postDelayed({
                autoPending = false
                autoTries++
                tryAutoReconnect(ctx.applicationContext, 0)
            }, AUTO_RECONNECT_DELAY_MS)
        }

        private fun tryAutoReconnect(app: Context, probe: Int) {
            if (!Prefs.autoReconnect) return
            if (userStopped) {
                Stats.revokeDiag = revokeSnapshot(app, "abort:user_stopped")
                return
            }
            // 3 秒里用户自己点开了，或已经有人把它拉起来，就别再动
            if (alive || Stats.running) {
                Stats.revokeDiag = revokeSnapshot(app, "abort:already_running")
                return
            }
            if (hasForeignVpn(app)) {
                // 刚被撤销的连接可能还在网络列表里残留一两秒，多探两次再下定论；
                // 别的 VPN 会一直在，不会因为多等几秒就消失
                if (probe < FOREIGN_PROBE_MAX) {
                    Handler(Looper.getMainLooper()).postDelayed(
                        { tryAutoReconnect(app, probe + 1) }, FOREIGN_VPN_PROBE_MS
                    )
                } else {
                    // 有别的 VPN 占着：让位，等它退出再回来，期间绝不抢它的通道
                    Stats.revokeDiag = revokeSnapshot(app, "yield:foreign_vpn")
                    val held = instance?.startYieldForeground("已让位给其他 VPN，它断开后会自动恢复") ?: false
                    if (!held) postOffNotice(app, "已让位给其他 VPN，它断开后会自动恢复")
                    startYieldPolling(app)
                }
                return
            }
            // 没有 VPN 网络也不等于可以立刻连：别的 VPN 可能刚 prepare 还没 establish，
            // 这一两秒的空窗里我们抢进去就会把它顶掉，所以照样复查满再落子
            if (probe < FOREIGN_PROBE_MAX) {
                Handler(Looper.getMainLooper()).postDelayed(
                    { tryAutoReconnect(app, probe + 1) }, FOREIGN_VPN_PROBE_MS
                )
                return
            }
            val need = runCatching { VpnService.prepare(app) }.getOrNull()
            if (need != null) {
                // 授权被收回（系统/用户在设置里撤掉），自动重连需要重新确认，只能交给用户
                val snap = revokeSnapshot(app, "blocked:prepare_needs_consent")
                Stats.revokeDiag = snap
                Stats.lastError = "VPN 被系统撤销后没有自动恢复：系统要求重新授权（$snap）"
                giveUpReconnect(app, "VPN 授权已失效，点击重新开启")
                return
            }
            runCatching {
                val i = startIntent(app)
                if (Build.VERSION.SDK_INT >= 26) app.startForegroundService(i) else app.startService(i)
            }.onSuccess {
                Stats.revokeDiag = revokeSnapshot(app, "started")
            }.onFailure { e ->
                // 后台启动前台服务被系统拒绝时走到这里
                Stats.revokeDiag = revokeSnapshot(app, "failed:" + e.javaClass.simpleName)
                Stats.lastError = "自动重连失败：" + (e.message ?: e.javaClass.simpleName)
                giveUpReconnect(app, "VPN 权限被系统收回，点击重新开启")
            }
        }

        /**
         * 让位给别的 VPN，并隔一会儿回看一眼它走了没有。
         *
         * 上一版是拿 `TRANSPORT_VPN` 去 registerNetworkCallback 等 onLost：VPN 网络不走普通
         * 请求的匹配路径，这个回调在很多 ROM 上根本不触发，表现就是「提示已让位，然后再也不
         * 恢复」——死等一个永远不会来的回调。
         *
         * 现在换成轮询 `allNetworks`（一次几十微秒，2 秒一问），行为确定不依赖 ROM。
         * 另一个前提是进程不能死：撤销后服务退回前台待命（[startYieldForeground]），
         * 否则系统一收后台进程，定时器和重连逻辑全没了，同样是「等多久都不恢复」。
         */
        private fun startYieldPolling(app: Context) {
            if (yieldTask != null) return
            yieldSince = System.currentTimeMillis()
            val main = Handler(Looper.getMainLooper())
            val task = object : Runnable {
                override fun run() {
                    if (yieldTask !== this) return
                    if (!Prefs.autoReconnect || userStopped) {
                        stopYieldPolling()
                        giveUpReconnect(app, "已停止自动重连，点击重新开启")
                        return
                    }
                    if (alive || Stats.running) {
                        // 已经有人在连了（用户手动点开或系统拉起），没什么好等的
                        stopYieldPolling()
                        return
                    }
                    if (System.currentTimeMillis() - yieldSince > FOREIGN_WAIT_MAX_MS) {
                        stopYieldPolling()
                        Stats.revokeDiag = revokeSnapshot(app, "yield_timeout")
                        giveUpReconnect(app, "其他 VPN 一直在用，已停止自动重连，点击重新开启")
                        return
                    }
                    if (hasForeignVpn(app)) {
                        main.postDelayed(this, YIELD_POLL_MS)
                        return
                    }
                    stopYieldPolling()
                    // 对方刚走，别急着抢：走一遍完整判定（含复查），避开「它和另一条 VPN 交替」的空隙
                    autoTries = 0
                    autoWindowAt = 0L
                    Stats.revokeDiag = revokeSnapshot(app, "yield_released")
                    tryAutoReconnect(app, 0)
                }
            }
            yieldTask = task
            main.postDelayed(task, YIELD_POLL_MS)
        }

        private fun stopYieldPolling() {
            val t = yieldTask ?: return
            yieldTask = null
            runCatching { Handler(Looper.getMainLooper()).removeCallbacks(t) }
        }

        /** 放弃自动恢复：撤掉待命通知，留一条「已失效」提示，并让服务退出（不再占着前台）。 */
        private fun giveUpReconnect(app: Context, text: String) {
            postOffNotice(app, text)
            runCatching { app.stopService(Intent(app, DnsVpnService::class.java)) }
        }

        /**
         * 撤销现场的紧凑快照，进通知排查与诊断导出，复现一次就能定因：
         *  - `appop`：系统是否还认可本应用的「激活 VPN」授权（被 ROM/系统设置撤掉就是 ignored）；
         *  - `always_on`：系统「始终开启的 VPN」指向哪个包 —— 指向别家时 prepare 会直接拒绝我们；
         *  - `foreign`：那一刻网络里是否还有别的 VPN 在跑。
         */
        private fun revokeSnapshot(app: Context, stage: String): String {
            val appop = runCatching {
                val am = app.getSystemService(Context.APP_OPS_SERVICE) as AppOpsManager
                when (am.checkOpNoThrow("android:activate_vpn", Process.myUid(), app.packageName)) {
                    AppOpsManager.MODE_ALLOWED -> "allowed"
                    AppOpsManager.MODE_IGNORED -> "ignored"
                    AppOpsManager.MODE_ERRORED -> "errored"
                    AppOpsManager.MODE_DEFAULT -> "default"
                    else -> "other"
                }
            }.getOrElse { "err:" + it.javaClass.simpleName }
            val alwaysOn = runCatching {
                Settings.Secure.getString(app.contentResolver, "always_on_vpn_app") ?: "none"
            }.getOrElse { "err" }
            val ts = java.text.SimpleDateFormat("MM-dd HH:mm:ss", java.util.Locale.US)
                .format(java.util.Date())
            return "$ts stage=$stage appop_activate_vpn=$appop always_on_vpn=$alwaysOn " +
                "foreign_vpn=${hasForeignVpn(app)} tries=$autoTries"
        }

        /**
         * 系统「始终开启的 VPN」指向哪个包，没设返回 null。
         *
         * 光判断「是不是本应用」不够：这项只要指向任意一个包，别的 VPN 应用调
         * [VpnService.prepare] 就会拿到授权 Intent（系统认为你已经有常驻 VPN 了），
         * 表现就是「一开开屏卫士，别的 VPN 连不上」。所以设置页要能读出来提示用户关掉。
         */
        fun alwaysOnPackage(ctx: Context): String? = runCatching {
            Settings.Secure.getString(ctx.contentResolver, "always_on_vpn_app")
        }.getOrNull()?.takeIf { it.isNotBlank() }

        /** 本应用是否被设成了「始终开启的 VPN」。 */
        fun alwaysOnIsMine(ctx: Context): Boolean = alwaysOnPackage(ctx) == ctx.packageName

        /** 当前是否已有别的 VPN 占用（TRANSPORT_VPN）。自己刚掉的那条不算。 */
        private fun hasForeignVpn(app: Context): Boolean {
            val cm = app.getSystemService(ConnectivityManager::class.java) ?: return false
            val nets = runCatching { cm.allNetworks }.getOrNull() ?: return false
            for (n in nets) {
                val caps = runCatching { cm.getNetworkCapabilities(n) }.getOrNull() ?: continue
                if (caps.hasTransport(NetworkCapabilities.TRANSPORT_VPN)) return true
            }
            return false
        }

        /** 配置被外部改过（导入备份、恢复默认）时，让运行中的服务立刻重建规则表。 */
        fun reloadIfRunning(ctx: Context) {
            val inst = instance ?: return
            inst.main.post { inst.reloadRules() }
        }

        /**
         * 改了「只能重启才生效」的项之后调用：增强模式开关、上游接入方式、自定义上游地址。
         *
         * tun 的路由集合是在 startProxy 里一次性用 Builder 建好的，运行期改 Prefs
         * 不会动它 —— 恢复备份把增强模式打开后，规则表会重建，但 tun 仍然只路由
         * 10.111.0.1/32，443 的 TCP 根本进不来，用户看到的是「设置对了但就是不拦」。
         * 所以这里干脆停掉再起：状态一定一致，代价是约 1.5 秒的断网空窗。
         */
        fun restartIfRunning(ctx: Context) {
            if (!Stats.running) return
            // 连点两次「恢复备份」会在 1.5 秒里叠出两次 stop+start：第二次 start 很可能
            // 撞上「上一次连接还在撤销」，反而弹一个建立失败。这里把它折成一次。
            if (!restartPending.compareAndSet(false, true)) return
            stop(ctx, notifyOff = false)
            Handler(Looper.getMainLooper()).postDelayed({
                restartPending.set(false)
                // 用户在这 1.5 秒里自己点了关闭，就别再拉起来
                if (Stats.running) return@postDelayed
                runCatching {
                    val i = startIntent(ctx)
                    if (Build.VERSION.SDK_INT >= 26) ctx.startForegroundService(i) else ctx.startService(i)
                }
            }, 1500)
        }

        /**
         * 设置页改了上游地址后调用：让运行中的服务立刻按新配置重采上游。
         *
         * 和 [reloadIfRunning] 分开是因为两者管的是两份状态：那个只重建规则表，
         * 上游列表是独立维护的。以前改完上游没有任何人通知服务，只能等下一次
         * 网络变化顺手刷新，或者用户手动关开一次过滤（等于重启整个服务）才生效。
         */
        fun applyUpstreamsIfRunning() {
            val inst = instance ?: return
            // 没在跑就不用管：下次 startProxy 本来就会按新配置采集一遍。
            // 这里只认 Stats.running，不看 alive：点开开关到 tun 建好之间有几百毫秒，
            // 上游采集并不依赖 tun，这段窗口里改的地址也该立刻算数。
            if (!Stats.running) return
            // 采集要读 allNetworks / getLinkProperties，几个 Binder 调用，
            // 不压在主线程上；这条线程只跑一次，采完即退。
            Thread({ runCatching { inst.refreshUpstreams(force = true) } }, "upstream-reload").start()
        }

        /**
         * 缓存 TTL 下限改了之后调用：把已有缓存清掉，让新下限立刻生效。
         * 以前只写偏好不清表，旧条目还按旧下限活到过期（用户改成更短后半小时才生效）。
         * 只清缓存，不动熔断状态。
         */
        fun clearCacheIfRunning() {
            val inst = instance ?: return
            if (!Stats.running) return
            inst.main.post { inst.clearCacheOnly() }
        }

        fun startIntent(ctx: Context): Intent = Intent(ctx, DnsVpnService::class.java)

        fun stop(ctx: Context, notifyOff: Boolean = true) {
            // 用户自己关的：别在下一轮自动重连里又把 VPN 拉起来（撤销和手动关最终长得一样）
            userStopped = true
            stopYieldPolling()
            // 先把状态置为「已停止」，界面立刻有反馈。
            val wasRunning = alive || Stats.running
            Stats.running = false
            Stats.vpnUp = false
            lastStopAt = System.currentTimeMillis()
            // 用户主动关闭才留「已失效」提示；备份恢复引起的自动重启不能报失效
            if (notifyOff && wasRunning) postOffNotice(ctx)

            // 同进程直接调用实例收尾：绕开 stopService 的生命周期时序，
            // 关 tun、撤前台、取消通知一次做完，不会出现「开关关了但图标还在」。
            val inst = instance
            if (inst != null) {
                inst.main.post {
                    inst.teardownAll()
                    inst.stopSelf()
                }
                // 自检：1.2 秒后还没退（tun 仍活着），再补一刀直接停服务
                inst.main.postDelayed({
                    if (alive) {
                        runCatching {
                            ctx.stopService(Intent(ctx, DnsVpnService::class.java))
                        }
                    }
                }, 1200)
                return
            }
            // 实例还没建起来（或已销毁）时退回系统接口
            val stopped = runCatching {
                ctx.stopService(Intent(ctx, DnsVpnService::class.java))
            }.getOrDefault(false)
            if (!stopped) {
                runCatching {
                    ctx.startService(Intent(ctx, DnsVpnService::class.java).setAction(ACTION_STOP))
                }
            }
        }

        fun reload(ctx: Context) {
            runCatching {
                ctx.startService(Intent(ctx, DnsVpnService::class.java).setAction(ACTION_RELOAD))
            }
        }

        /**
         * 关掉防护后留在通知栏的红盾提示。
         *
         * 不复用运行中那条通知：那条是 ongoing 的前台通知，撤掉之后必须换成一条
         * 能划走的普通通知，否则用户会以为「还在防护」。点一下回首页，可以手动清掉。
         * 没有通知权限时 notify 会被系统静默丢弃，不会抛异常，所以这里不做额外判断。
         */
        fun postOffNotice(ctx: Context, text: String = "点击重新开启 DNS 过滤") {
            ensureChannel(ctx)
            val open = PendingIntent.getActivity(
                ctx, 2, Intent(ctx, MainActivity::class.java),
                PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
            )
            val n = notifBuilder(ctx, STATUS_CHANNEL_ID)
                .setSmallIcon(notifSmallIcon())
                .setColor(DnsColors.DANGER)
                .setContentTitle("DNS 防护已失效")
                .setContentText(text)
                // MIUI/HyperOS 的通知栏左图标固定用应用图标、改不了，所以红/绿只能靠右侧大图兜住
                .setLargeIcon(shieldLargeIcon(off = true))
                // ongoing：MIUI 不会把常驻通知折叠进「更多通知」，关掉防护后一眼就能看到
                .setOngoing(true)
                .setOnlyAlertOnce(true)
                .setCategory(Notification.CATEGORY_SERVICE)
                .setContentIntent(open)
                .setPriority(Notification.PRIORITY_LOW)
                .addAction(Notification.Action.Builder(notifSmallIcon(), "重新开启", open).build())
                .build()
            runCatching { ctx.getSystemService(NotificationManager::class.java).notify(NOTIF_ID_OFF, n) }
        }

        /** 通知构造器：API 26 起必须绑定渠道，26 以下只能用无渠道构造。 */
        internal fun notifBuilder(ctx: Context, channel: String): Notification.Builder {
            return if (Build.VERSION.SDK_INT >= 26) {
                Notification.Builder(ctx, channel)
            } else {
                @Suppress("DEPRECATION")
                Notification.Builder(ctx)
            }
        }

        /**
         * 建通知渠道（幂等）。服务启动时建一次；「已失效」提示可能在服务已经销毁后
         * 才发（比如系统撤销 VPN 授权），所以那条也自己建一遍，不然通知会被系统丢掉。
         */
        internal fun ensureChannel(ctx: Context) {
            if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return
            val ch = NotificationChannel(CHANNEL_ID, "DNS 防护", NotificationManager.IMPORTANCE_LOW)
            ch.setShowBadge(false)
            ch.enableVibration(false)
            ch.setSound(null, null)
            val status = NotificationChannel(
                STATUS_CHANNEL_ID, "防护状态", NotificationManager.IMPORTANCE_DEFAULT
            )
            status.setShowBadge(false)
            status.enableVibration(false)
            status.setSound(null, null)
            ctx.getSystemService(NotificationManager::class.java).createNotificationChannel(ch)
            ctx.getSystemService(NotificationManager::class.java).createNotificationChannel(status)
        }

        /**
         * 盾牌图形。
         *
         * 原来用 R.drawable 里的矢量图。改成注入式交付后不能带任何资源（宿主 APK 的
         * resources.arsc 一个字节都不动），所以直接 Canvas 画：小图标画纯白形状交给
         * 系统着色，大图标画绿/红圆底再叠一层白盾。
         */
        internal fun shieldBitmap(size: Int, color: Int): Bitmap {
            val bmp = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
            val c = Canvas(bmp)
            val w = size.toFloat()
            val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply { this.color = color }
            val path = Path().apply {
                moveTo(w * 0.50f, w * 0.08f)
                lineTo(w * 0.88f, w * 0.26f)
                lineTo(w * 0.88f, w * 0.52f)
                cubicTo(w * 0.88f, w * 0.76f, w * 0.70f, w * 0.90f, w * 0.50f, w * 0.96f)
                cubicTo(w * 0.30f, w * 0.90f, w * 0.12f, w * 0.76f, w * 0.12f, w * 0.52f)
                lineTo(w * 0.12f, w * 0.26f)
                close()
            }
            c.drawPath(path, paint)
            return bmp
        }

        /** 通知小图标：状态栏用，纯白由系统着色（setColor）。 */
        internal fun notifSmallIcon(): Icon =
            Icon.createWithBitmap(shieldBitmap(72, 0xFFFFFFFF.toInt()))

        /** 通知大图标：绿盾=防护中，红盾=已失效。 */
        internal fun shieldLargeIcon(off: Boolean): Icon {
            val size = 96
            val bmp = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
            val c = Canvas(bmp)
            c.drawCircle(
                size / 2f, size / 2f, size / 2f,
                Paint(Paint.ANTI_ALIAS_FLAG).apply { color = if (off) DnsColors.DANGER else DnsColors.ACCENT }
            )
            val inner = 56
            c.drawBitmap(
                shieldBitmap(inner, 0xFFFFFFFF.toInt()),
                (size - inner) / 2f, (size - inner) / 2f, null
            )
            return Icon.createWithBitmap(bmp)
        }

        /** 重新开启防护时把「已失效」那条撤掉，避免两条通知并存。 */
        fun cancelOffNotice(ctx: Context) {
            runCatching { ctx.getSystemService(NotificationManager::class.java).cancel(NOTIF_ID_OFF) }
        }
    }

    /** DNS 层规则：内置 dns 段 + 订阅 + 自定义 */
    private val engine = RuleEngine()

    /**
     * SNI 层规则：内置 dns 段 + 内置 sni 段 + 订阅 + 自定义。
     *
     * 只在开启增强模式时才建。默认配置下 [enhanceActive] 永远是 false，
     * `sniBlocks` 一次都不会被调用，建出来只是白占一份订阅规则的内存。
     * 订阅与自定义那部分与 [engine] 共享同一批层实例（[RuleEngine.prepare]），
     * 所以增强模式下多出来的也只是一批引用加一段几百条的内置规则。
     */
    // 在 ruleExec 线程重建、在 relay / 转发线程上判定，跨线程读写所以是 volatile。
    // 不加的话关闭增强模式后 relay 线程可能还在读旧引擎，继续按旧规则拦
    @Volatile
    private var sniEngine: RuleEngine? = null

    /**
     * 规则解析专用线程。解析十几万条规则要 100ms 左右，放在主线程会让界面卡一下；
     * 单线程还顺带把「启动重建」和「改规则重建」串行化，不会有两条线互相覆盖。
     */
    private val ruleExec = Executors.newSingleThreadExecutor { r ->
        Thread(r, "rule-rebuild").apply { priority = Thread.NORM_PRIORITY }
    }

    /**
     * 启动/停止的代次。后台的 [startProxy] 每过一个阶段就核对一次，
     * 一旦发现代次变了（用户点了关闭、或又点了一次开启）就立刻收手，
     * 避免「刚关掉又被旧任务建出 tun」这种 fd 泄漏。
     */
    @Volatile
    private var generation = 0

    /** 保护 tun / output 的「核对代次 + 赋值」与关闭动作，防止关闭与建立并发时漏关 fd。 */
    private val tunLock = Any()

    private lateinit var pipeline: DnsPipeline
    private lateinit var resolver: Resolver
    private lateinit var tcpProxy: TcpDnsProxy
    private lateinit var relay: TcpRelay

    /** QUIC（UDP:443）与接管地址上非 53 UDP → ICMP 端口不可达的限速，见 [IcmpLimiter]。 */
    private val icmpLimiter = IcmpLimiter()

    /**
     * 接管地址 / 虚拟 DNS 地址上的 ICMP echo 回显限速，和 [icmpLimiter] 分开一个实例：
     *  - key 空间不同（这边是 源地址+ICMP id，那边是 源地址+源端口），共用会互相挤掉名额；
     *  - 间隔 120ms：`ping -i 0.2` 的到达间隔在 200ms 上下抖动，200ms 的阈值会有一半被判超时，
     *    120ms 留足余量；`ping -f` 那种刷法仍被压到约 8 包/秒，不会把读线程和写队列打满。
     */
    private val echoLimiter = IcmpLimiter(minIntervalMs = 120L, maxFlows = 64)

    /** 本次 tun 是否真的挂上了白名单应用（establish 时确定，运行期只读）。 */
    @Volatile
    private var enhanceActive = false

    /** 在后台线程建、在主线程读，所以是 volatile；读写都在 [tunLock] 里对齐代次。 */
    @Volatile
    private var tun: ParcelFileDescriptor? = null

    @Volatile
    private var output: FileOutputStream? = null
    private var reader: Thread? = null

    /**
     * 写出队列与单写线程。
     *
     * 原来所有调用点（12 条转发线程、TCP 转发、tun 读线程自己）都抢同一把
     * `writeLock` 直接在 `output` 上阻塞写。tun 的内核队列一满，`write` 就会卡住，
     * 于是所有转发线程 + 读线程一起停 —— 连「读下一个包」都做不了。
     * 现在改为：写只用一条线程，调用方只往有界队列里 offer（不阻塞），队列满就丢弃，
     * 由客户端重传（DNS 自己的超时重试本来就兜得住）。
     */
    private val writeQueue = ArrayBlockingQueue<ByteArray>(WRITE_QUEUE)

    /**
     * 当前写线程的身份牌。用「每次启动一个新的 token 对象」而不是布尔开关：
     * 关掉马上又开（closeTun 紧接着 startProxy）时，旧线程如果正好落在两次判断之间，
     * 布尔开关会被新值改回 true，于是新旧两条写线程同时活着。token 比对则旧线程必然退出。
     */
    @Volatile
    private var writerToken: Any? = null
    private val writerLock = Any()

    @Volatile
    private var upstreams: List<InetAddress> = emptyList()

    /** 连续转发失败计数，成功一次就清零。攒够 [HEAL_AFTER_FAILS] 次主动重采上游。 */
    private val forwardFailStreak = AtomicInteger(0)

    /**
     * 上一次自愈重采的时刻。
     *
     * 上游真不可达时（公共 Wi-Fi 没认证、自定义地址写错），失败会持续发生，
     * 每 8 次触发一次就等于按查询速率做 Binder 采集。加这道闸把最坏情况压到
     * 每 [HEAL_MIN_GAP_MS] 一次——恢复晚一两秒没感觉，风暴是有代价的。
     */
    private val lastHealAt = AtomicLong(0L)

    private val main = Handler(Looper.getMainLooper())
    private var netCallback: ConnectivityManager.NetworkCallback? = null

    override fun onCreate() {
        super.onCreate()
        Prefs.init(this)
        // 服务可能被系统单独拉起（进程被杀后 stopWithTask=false 会重建），
        // 那时 Activity 没跑过，版本号还没读到，诊断导出会显示 "?"
        DnsInfo.init(this)
        createChannel()
        resolver = Resolver(
            protectUdp = { socket: DatagramSocket -> protect(socket) },
            protectTcp = { socket: Socket -> protect(socket) }
        )
        tcpProxy = TcpDnsProxy(deliver = { packet -> writeOut(packet) })
        pipeline = DnsPipeline(
            engine = engine,
            forward = { raw, viaTcp ->
                val resp = if (viaTcp) resolver.queryTcp(raw, upstreams, 6000)
                else resolver.query(raw, upstreams, 4000, 53)
                // 只有「真拿到了答案」才算这次上游是好的。SERVFAIL / REFUSED 也是非 null，
                // 原来一律清零 streak 的话，管线紧接着记的那次失败永远凑不满
                // HEAL_AFTER_FAILS —— 上游全挂时自愈反而被这段清零卡住，一次都不会触发。
                if (resp != null && !DnsPackets.isUpstreamFailure(resp)) forwardFailStreak.set(0)
                resp
            },
            blockMode = { Prefs.blockMode },
            cacheEnabled = { Prefs.cacheEnabled },
            onQuery = { host, blocked, tcp, cached, rule, failed, stale ->
                Stats.onQuery(host, blocked, tcp, cached, rule, failed, stale)
            },
            onCached = { Stats.cached.incrementAndGet() },
            onMerged = { Stats.merged.incrementAndGet() },
            // 熔断打开/延长时给截止时间，复位给 0；每次都把当前状态同步到 Stats，
            // 诊断包导出时按那一刻换算 closed / open / half
            onBreaker = { until ->
                Stats.breakerUntil = until
                if (until != 0L) Stats.breakerTrips.incrementAndGet()
            },
            onBreakerBlocked = { Stats.breakerBlocked.incrementAndGet() },
            onQueueDrop = { Stats.queueDrop.incrementAndGet() },
            // 熔断与缓存过期都走单调时钟：墙钟被校时/手动改时间回拨时，
            // 「now < breakerUntil」会长期成立，熔断被钉死、缓存寿命也乱套
            nowMs = { SystemClock.elapsedRealtime() },
            onForwardFailed = {
                // 只记「上游尝试失败次数」，不再动 Stats.failed：
                // failed 由 Stats.onQuery 按用户真的拿到 SERVFAIL 的查询计一次
                Stats.upstreamFails.incrementAndGet()
                // 连着失败通常意味着「手上这份上游已经不是当前网络的了」——切了网但
                // 没收到 NetworkCallback 的 ROM 上会这样，表现出来就是网页打不开。
                // 等 ticker 兜底最长要五分钟，这里攒够 8 次就自己重采一次
                // （force 会绕过 refreshUpstreams 里的 500ms 节流，所以另设 2 秒闸门）。
                if (forwardFailStreak.incrementAndGet() >= HEAL_AFTER_FAILS) {
                    forwardFailStreak.set(0)
                    val now = SystemClock.elapsedRealtime()
                    val last = lastHealAt.get()
                    if (now - last >= HEAL_MIN_GAP_MS && lastHealAt.compareAndSet(last, now)) {
                        runCatching {
                            ruleExec.execute { runCatching { refreshUpstreams(force = true) } }
                        }
                    }
                }
            },
            deliver = { packet -> writeOut(packet) },
            sniBlocks = { host -> if (enhanceActive) sniMatchTag(host) else null },
            chainBlocks = { targets -> chainMatchTag(targets) },
            minTtl = { Prefs.dnsMinTtl },
            staleFallback = { Prefs.staleFallback },
            onStale = { Stats.staleServed.incrementAndGet() }
        )
        tcpProxy.onMessage = { msg, respond -> pipeline.onDnsMessage(msg, true, respond) }
        relay = TcpRelay(
            protect = { socket: Socket -> protect(socket) },
            deliver = { packet -> writeOut(packet) }
        )
        relay.onSni = { host, ech -> Stats.onSni(host, ech) }
        relay.onConnect = { ok -> Stats.onTcpConnect(ok) }
        relay.onRelayError = { target, reason -> Stats.onRelayError(target, reason) }
        relay.blockPolicy = { host -> shouldBlockSni(host) }
        relay.onBlock = { host -> Stats.onSniBlock(host) }
        instance = this
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_STOP -> {
                userStopped = true
                stopYieldPolling()
                teardownAll()
                postOffNotice(this)
                stopSelf()
                return START_NOT_STICKY
            }
            ACTION_RELOAD -> {
                if (tun != null) reloadRules()
                return START_NOT_STICKY
            }
        }

        // intent == null：系统按 START_STICKY 重新拉起一个占位实例。
        // 不能借这个时机替用户把 VPN 重新建起来，否则「关掉后图标又回来」。
        if (intent == null) {
            if (tun == null) {
                Stats.running = false
                Stats.vpnUp = false
                // 正在让位待命时别把服务收了：还等着对方 VPN 退出后自动连回来
                if (!onYieldHold) stopSelf()
            }
            return START_NOT_STICKY
        }

        if (tun != null) {
            // 已经有一套连接：真正在跑就只重载规则；处在「刚 stop 还没销毁」的中间态则先清掉重建
            if (Stats.running && alive) {
                reloadRules()
                return START_NOT_STICKY
            }
            closeTun()
        }

        // 主线程只做「置状态位 + 起前台通知」，耗时的规则解析与 tun 建立都丢给后台线程：
        // 解析十几万条约 100ms，以前这段时间主线程是卡住的，开关点下去界面会顿一下。
        // startForeground 已经在前面调过，所以挪到后台不会踩 5 秒 ANR 红线。
        Stats.reset()
        Stats.running = true
        Stats.vpnUp = false
        // 真的要把 VPN 建起来了：清掉「用户手动关过」的标记，也让位待命到此为止
        userStopped = false
        onYieldHold = false
        stopYieldPolling()
        // 前台通知起不来（缺特殊用途权限 / 被系统限制）时，服务必须在 onStartCommand 里
        // 自己退出：硬撑下去 5 秒后系统会带着异常杀掉进程，界面只会看到「点了没反应」。
        val fgErr = runCatching { beginForeground() }.exceptionOrNull()
        if (fgErr != null) {
            val detail = fgErr.message?.takeIf { it.isNotBlank() }
            Stats.lastError =
                buildString {
                    append("无法启动前台服务：")
                    append(fgErr.javaClass.simpleName)
                    if (detail != null) append(" · ").append(detail)
                }
            Stats.running = false
            Stats.vpnUp = false
            stopSelf()
            return START_NOT_STICKY
        }
        val gen = ++generation
        ruleExec.execute { startProxy(gen) }
        return START_NOT_STICKY
    }

    private fun createChannel() = ensureChannel(this)

    private fun buildNotification(): Notification {
        val open = PendingIntent.getActivity(
            this, 0, Intent(this, MainActivity::class.java),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )
        val stop = PendingIntent.getService(
            this, 1, Intent(this, DnsVpnService::class.java).setAction(ACTION_STOP),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )
        val text = buildString {
            append("${Stats.networkText} · 拦截 ${Stats.blocked.get()} / 查询 ${Stats.total.get()}")
        }
        return notifBuilder(this, CHANNEL_ID)
            // 小图标是代码画的纯白盾，由 setColor 染成品牌绿；透明背景，不会缩成一圈黑
            .setSmallIcon(notifSmallIcon())
            .setLargeIcon(shieldLargeIcon(off = false))
            .setColor(DnsColors.ACCENT)
            .setContentTitle("DNS 防护中")
            .setContentText(text)
            .setStyle(Notification.BigTextStyle().bigText(text))
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setContentIntent(open)
            .addAction(0, "暂停防护", stop)
            .setPriority(Notification.PRIORITY_LOW)
            .build()
    }

    private fun beginForeground() {
        cancelOffNotice(this)
        val type = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE
        } else 0
        val n = buildNotification()
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            startForeground(NOTIF_ID, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE)
        } else {
            startForeground(NOTIF_ID, n)
        }
    }

    /** 撤前台状态 + 取消通知：关开关、被系统撤销权限时都要走这里，否则图标会挂在通知栏。 */
    private fun removeNotification() {
        runCatching { stopForeground(STOP_FOREGROUND_REMOVE) }
        runCatching { getSystemService(NotificationManager::class.java).cancel(NOTIF_ID) }
    }

    /** 处于「让位待命」态：服务留着但没建 tun，别把它当普通空实例收掉。 */
    @Volatile
    private var onYieldHold = false

    /**
     * 撤销后让服务留在前台待命，返回是否成功。
     *
     * 必须留住进程：等待对方 VPN 退出靠的是内存里的定时器，服务一退、进程被系统回收，
     * 就再也没人回头看「对方走了没有」——上一版「提示已让位但等了很久不恢复」的根因之一是它。
     * 这里不调 stopSelf，也不 stopForeground，只是把通知文案换成「待命」，FGS 状态一直在。
     */
    private fun startYieldForeground(text: String): Boolean {
        cancelOffNotice(this)
        val open = PendingIntent.getActivity(
            this, 2, Intent(this, MainActivity::class.java),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )
        val n = notifBuilder(this, CHANNEL_ID)
            .setSmallIcon(notifSmallIcon())
            .setColor(DnsColors.ACCENT)
            .setContentTitle("DNS 防护待命")
            .setContentText(text)
            .setLargeIcon(shieldLargeIcon(off = true))
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setCategory(Notification.CATEGORY_SERVICE)
            .setContentIntent(open)
            .addAction(Notification.Action.Builder(notifSmallIcon(), "立即恢复", open).build())
            .setPriority(Notification.PRIORITY_LOW)
            .build()
        onYieldHold = true
        val ok = runCatching {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
                startForeground(NOTIF_ID, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE)
            } else {
                startForeground(NOTIF_ID, n)
            }
        }.isSuccess
        if (!ok) onYieldHold = false
        return ok
    }

    private var lastInteractive = true

    /**
     * 亮屏刷新间隔。拦截计数不是秒表，5 分钟足够——用户真要看实时数字会打开概览页，
     * 那里的读数是直接的，不经过通知栏。
     */
    private val gapAwake = 5 * 60_000L

    /** 息屏刷新间隔。看不到，比亮屏再慢一倍，够维持「没失联」的观感。 */
    private val gapAsleep = 10 * 60_000L

    /**
     * 通知 ticker。
     *
     * 原来是每秒一次：即使拦截数一个都没变，也要新建两个 PendingIntent、组一个 Notification
     * 再走一趟 Binder 到 system_server，一天一万七千多次。现在亮屏 5 分钟、息屏 10 分钟
     * 各刷一次，息屏 8 小时的唤醒次数从 28800 降到 48。
     *
     * 换挡时（[screenReceiver]）会立刻补刷一次，所以解锁瞬间看到的仍然是最新计数，
     * 不必等下一个 5 分钟。
     */
    private val notifTicker = object : Runnable {
        override fun run() {
            if (!Stats.running) return
            main.postDelayed(this, tickNotification())
        }
    }

    /**
     * 屏幕开关广播：状态一变立刻换挡。
     *
     * 只靠 ticker 自己查的话，降档要等一个亮屏周期（5 分钟），升档要等一个息屏周期
     * （10 分钟）——解锁瞬间看到的就是十分钟前的计数。所以状态一变就立刻换挡并补刷。
     */
    private val screenReceiver = object : BroadcastReceiver() {
        override fun onReceive(ctx: Context?, intent: Intent?) {
            val on = intent?.action == Intent.ACTION_SCREEN_ON
            if (on == lastInteractive) return
            lastInteractive = on
            // 亮屏＝用户拿起手机，顺手看一眼订阅该不该更新。
            // 内部有 24 小时闸门和五分钟敲门闸门，绝大多数亮屏只是一次内存比较。
            if (on) maybeAutoUpdate()
            if (!Stats.running) return
            // 换挡立刻补刷一次，人已经看着屏幕了，不该再等下一个整点
            main.removeCallbacks(notifTicker)
            main.post(notifTicker)
        }
    }

    /**
     * 刷新一次通知，返回下一次该隔多久再来。
     *
     * 节奏已经压到分钟级，每个 tick 都刷一次即可；再叠一层「数字没变就跳过」省不下什么，
     * 反而让"上次刷于何时"变得难以解释。构造 Notification 加一次 Binder 依旧不便宜，
     * 但 5 分钟才一次，这个代价换的是通知栏里那几个数字始终说得清是几点的。
     */
    private fun tickNotification(): Long {
        // 兜底：系统没给网络回调时，跟着这个节奏重算上游与网络类型（内部还有 500ms 节流）
        refreshUpstreams()
        // 按日统计的落盘兜底：查询停了之后内存里可能还剩最后几秒的脏数据，
        // 靠这个 tick 在内部节流（FLUSH_MS）下刷一次，不必等下一次查询或关防护
        DailyStats.flush(force = false)
        runCatching {
            getSystemService(NotificationManager::class.java)
                .notify(NOTIF_ID, buildNotification())
        }
        return if (lastInteractive) gapAwake else gapAsleep
    }

    private fun watchScreen() {
        if (screenOn) return
        val filter = IntentFilter().apply {
            addAction(Intent.ACTION_SCREEN_ON)
            addAction(Intent.ACTION_SCREEN_OFF)
        }
        // 系统广播不受 NOT_EXPORTED 影响；targetSdk 33+ 动态注册必须显式给标志
        runCatching {
            if (Build.VERSION.SDK_INT >= 33) {
                registerReceiver(screenReceiver, filter, Context.RECEIVER_NOT_EXPORTED)
            } else {
                registerReceiver(screenReceiver, filter)
            }
        }.onSuccess { screenOn = true }
    }

    private fun unwatchScreen() {
        if (!screenOn) return
        runCatching { unregisterReceiver(screenReceiver) }
        screenOn = false
    }

    private var screenOn = false

    /**
     * 建连接。跑在 [ruleExec] 的后台线程上，[g] 是本轮的代次。
     *
     * 每个可能拖时间的阶段之后都核对一次代次：只要用户点了关闭（或又点了一次开启），
     * 立刻放弃并把已经拿到的资源还回去，绝不让上一轮把 tun 建出来之后没人管。
     */
    private fun startProxy(g: Int) {
        // Stats 的初始状态已在主线程置好（reset + running=true），这里只做重活
        Stats.notice = ""
        reloadRulesNow()
        if (g != generation) return

        val nets = underlayNetworks()
        // 和 refreshUpstreams 抢同一份状态：用户在服务建立的这几十毫秒里改上游时，
        // 不加锁就可能让这边算出的旧结果盖掉刚生效的新配置
        synchronized(upstreamLock) {
            upstreams = collectUpstreams(nets)
            lastNetSig = netSignature(nets)
            Stats.upstreamText = upstreamText()
            Stats.networkText = currentNetworkText(nets)
        }

        val pfd = establishTun()
        if (pfd == null) {
            if (g == generation) {
                val reason =
                    if (lastEstablishError.isNotBlank()) "（$lastEstablishError）" else ""
                Stats.lastError =
                    "无法建立本地 VPN$reason：系统没给授权，或另一个 VPN / 代理正占用连接。" +
                        "请先关掉其它 VPN，等一两秒再开；仍失败就重启手机。"
                Stats.running = false
                Stats.vpnUp = false
                removeNotification()
                stopSelf()
            }
            return
        }
        // 建立期间用户可能已经点了关闭：这一代作废，直接把 fd 关掉
        if (!bindTun(g, pfd)) {
            runCatching { pfd.close() }
            return
        }
        alive = true
        startWriter()
        Stats.vpnUp = true
        Stats.enhanceMode = enhanceActive
        Stats.listenText = when {
            enhanceActive -> "$DNS_ADDR:53（DNS）+ 白名单应用全部 TCP（SNI 增强）"
            // 接管关掉时不再显示 0/9：那个数字会让人以为路由加失败了
            Stats.takeoverRoutes > 0 ->
                "$DNS_ADDR:53 + ${Stats.takeoverRoutes}/${DnsTakeover.V4.size} 公共解析器（UDP + TCP，本地 VPN）"
            else -> "$DNS_ADDR:53（UDP + TCP，本地 VPN）"
        }
        Stats.running = true
        Stats.lastError = ""
        Stats.startedAt = System.currentTimeMillis()

        watchNetworks()
        watchScreen()

        reader = Thread({ readLoop(pfd) }, "dns-reader").apply {
            priority = Thread.NORM_PRIORITY + 1
            start()
        }

        // 校一次真实屏幕状态再让 ticker 跑起来。服务有可能是在息屏状态下起来的
        // （系统按占位实例重新拉起、锁屏时点到开关），这时永远等不到 SCREEN_ON/OFF，
        // lastInteractive 会一直停在初始值 true，整夜按亮屏的间隔唤醒。
        main.post {
            lastInteractive = runCatching {
                getSystemService(PowerManager::class.java)?.isInteractive ?: true
            }.getOrDefault(true)
        }
        main.post(notifTicker)

        maybeAutoUpdate()
        runSelfTest(g)
    }

    /**
     * 启动自检：从本进程向 tun 自己的 53 端口发一条探针查询，看它能不能从 tun 原路回来。
     *
     * 为什么需要它：tun 建好不等于系统已经把 DNS 指过来，中间可能要等一次「网络重评」
     * （「锁屏再解锁才出现日志」就是这一类）。用户点完开关看不到查询，会以为开关没生效。
     * 自检至少能把话说清楚：探针回得来＝本机这一侧（收包、规则、上游、回包）全通；
     * 一条报文都没有＝过滤器这一侧没建立成功。
     *
     * 探针 socket 故意不 protect：不 protect 才会走 tun，protect 反而绕开自己。
     * 最多试三回，结论只写进 [Stats]，不参与任何过滤判定。
     */
    private fun runSelfTest(g: Int) {
        // 增强模式只把目标应用放进 tun，本进程的探针根本进不去，发出去只会白等 3 秒后
        // 得出「未接管」的错误结论。这种情况直接说明「以应用流量为准」。
        if (enhanceActive) {
            Stats.selftest = "增强模式 · 以目标应用流量为准"
            Stats.selftestOk = true
            Stats.selftestAt = System.currentTimeMillis()
            return
        }
        Thread({
            var rx = 0L
            var replied = false
            for (attempt in 0 until 3) {
                if (g != generation || !Stats.running) return@Thread
                // 系统切 DNS 是异步的，头一两次可能刚好赶在切换之前
                if (attempt > 0) runCatching { Thread.sleep(1200L * attempt) }
                if (g != generation || !Stats.running) return@Thread
                val before = Stats.tunRx.get()
                replied = probeOnce()
                rx = Stats.tunRx.get() - before
                if (replied || rx > 0) break
            }
            if (g != generation) return@Thread
            Stats.selftest =
                when {
                    replied -> "通过 · 探针已从 tun 返回"
                    rx > 0 -> "通过 · tun 已在收包"
                    else -> "异常 · tun 没收到任何报文"
                }
            Stats.selftestOk = replied || rx > 0
            Stats.selftestAt = System.currentTimeMillis()
        }, "dns-selftest").start()
    }

    /** 发一条探针查询并等回包；3 秒没等到就算失败。探针不进统计、不进日志。 */
    private fun probeOnce(): Boolean {
        val id = (System.nanoTime() and 0xFFFF).toInt()
        val name = "probe-" + id.toString(16) + DnsPackets.SELFTEST_SUFFIX
        val query = DnsPackets.buildQuery(name, id)
        return runCatching {
            DatagramSocket().use { s ->
                s.soTimeout = 3000
                s.send(DatagramPacket(query, query.size, InetAddress.getByName(DNS_ADDR), 53))
                val buf = ByteArray(1500)
                val pkt = DatagramPacket(buf, buf.size)
                s.receive(pkt)
                val rid = ((buf[0].toInt() and 0xFF) shl 8) or (buf[1].toInt() and 0xFF)
                // ID 和 QR 位都要对：自检端口上可能同时收到别的应答
                pkt.length >= 12 && rid == id && (buf[2].toInt() and 0x80) != 0
            }
        }.getOrDefault(false)
    }

    /**
     * 核对代次后把 tun / output 落进字段。返回 false 表示这一代已经被取消，
     * 由调用方负责关掉 pfd —— 这样「关闭」与「建立」并发时不会漏掉一个 fd。
     */
    private fun bindTun(g: Int, pfd: ParcelFileDescriptor): Boolean {
        synchronized(tunLock) {
            if (g != generation) return false
            val out = runCatching { FileOutputStream(pfd.fileDescriptor) }.getOrNull() ?: return false
            tun = pfd
            output = out
            return true
        }
    }

    /** establish 在上一次连接刚撤销时偶尔会返回 null，短重试两次再判定失败。 */
    /** 上一次 establish() 抛出的原因，用来把「建不起来」说得具体些，而不是笼统提示。 */
    @Volatile
    private var lastEstablishError: String = ""

    private fun establishTun(): ParcelFileDescriptor? {
        repeat(3) { i ->
            val enhance = Prefs.enhanceEnabled
            val builder = Builder()
                .setSession(if (enhance) "DNS 过滤+SNI" else "DNS 过滤")
                .setMtu(1500)
                .addAddress(VPN_ADDR, 32)
                .addDnsServer(DNS_ADDR)
                .setBlocking(true)

            enhanceActive = false
            // 诊断用：这一轮建隧道实际接管了几个公共解析器（增强模式为 0：0.0.0.0/0 已全量覆盖）
            Stats.takeoverRoutes = 0
            // 诊断用：配置了几个、实际生效几个（见 Diagnostics 的 # bypass 行）
            val bypass = Prefs.bypassPackages
            Stats.bypassConfigured = bypass.size
            Stats.bypassApplied = 0
            if (enhance) {
                // 增强模式：只让目标应用进 tun，再把全部流量路由进来，这样它的
                // TCP:443 都能被我们看见；其它应用不受影响（它们的包根本不过 VPN）。
                val pkg = Prefs.enhancePackage.ifBlank { DEFAULT_ENHANCE_PKG }
                val added = runCatching { builder.addAllowedApplication(pkg) }.isSuccess
                if (added) {
                    builder.addRoute("0.0.0.0", 0)
                    enhanceActive = true
                } else {
                    // 包名不存在/已卸载：退回普通模式，别让整条链路起不来
                    Stats.notice = "增强模式：找不到应用 $pkg，已按普通模式启动"
                }
            }
            if (!enhanceActive) {
                builder.addRoute(DNS_ADDR, 32)
                // 接管国内公共解析器：有的 App / SDK 不走系统解析器、自己把服务器写死
                // （223.5.5.5、114.114.114.114…），那些包本来根本不进 tun、规则全落空。
                // 给这些地址各加一条 /32 路由，让它们也进隧道；非 53 端口由 readLoop 快速回绝。
                //
                // 可在设置页关掉（[Prefs.dnsTakeover]）：路由按目的 IP 生效，关不掉
                // 单个 App，遇到「某个 App 网络异常」时先整批退回上一版的行为再定位。
                Stats.takeoverMode = DnsTakeover.mode(Prefs.dnsTakeover, false)
                if (Prefs.dnsTakeover) {
                    for (ip in DnsTakeover.V4) {
                        val ok = runCatching { builder.addRoute(ip, 32) }.isSuccess
                        if (ok) Stats.takeoverRoutes++
                        else if (Stats.notice.isEmpty()) {
                            Stats.notice = "公共解析器 $ip 路由添加失败，该地址的查询不会被过滤"
                        }
                    }
                }
                // 按应用排除：这些应用的流量完全不进 tun。和增强模式互斥 ——
                // 增强模式只放一个应用进来，那时其它应用本来就在隧道外，再加排除没有意义，
                // 而且 addAllowedApplication 与 addDisallowedApplication 混用语义容易绕晕
                Stats.bypassApplied = BypassApps.applyTo(builder, bypass)
            } else {
                // 增强模式：0.0.0.0/0 已覆盖这些地址，模式写 enhance 让诊断能区分
                Stats.takeoverMode = DnsTakeover.mode(Prefs.dnsTakeover, true)
            }

            val pfd =
                runCatching { builder.establish() }
                    .onFailure { lastEstablishError = "${it.javaClass.simpleName}${it.message?.let { m -> " · " + m } ?: ""}" }
                    .getOrNull()
            if (pfd != null) return pfd
            if (i < 2) runCatching { Thread.sleep(400) }
        }
        return null
    }

    /** 只关连接，不动通知；重复开启时先清掉上一次残留的 tun。 */
    private fun closeTun() {
        // 先把代次推进一格：还在后台跑的 startProxy 会在下一个检查点自动放弃
        generation++
        alive = false
        Stats.vpnUp = false
        // 停掉旧的刷新循环：这条路径之后会重新 startProxy 再 post 一个，
        // 不清的话两个循环会一起跑，从此每次重开都多一条
        main.removeCallbacks(notifTicker)
        unwatchScreen()
        runCatching { reader?.interrupt() }
        reader = null
        stopWriter()
        synchronized(tunLock) {
            runCatching { tun?.close() }
            tun = null
            runCatching { output?.close() }
            output = null
        }
        enhanceActive = false
        if (::relay.isInitialized) relay.clear()
        stopWatchingNetworks()
        if (::pipeline.isInitialized) {
            pipeline.clearCache()
            // 关隧道后重新开是一次新会话，上一轮的熔断状态不该带过去
            pipeline.resetBreakerState()
        }
    }

    /** 只清 DNS 缓存（TTL 下限改了之后用）；熔断状态不动。 */
    private fun clearCacheOnly() {
        if (::pipeline.isInitialized) pipeline.clearCache()
    }

    /** 完整收尾：置状态、关 tun、停 ticker、撤前台与通知。停止与撤销权限都走这里。 */
    private fun teardownAll(keepForeground: Boolean = false) {
        Stats.running = false
        onYieldHold = false
        closeTun()
        // 关防护之前把当天的累计数落盘：只靠 10 秒节流的话，最后那几秒的计数会跟着进程一起走
        DailyStats.flush()
        if (::tcpProxy.isInitialized) tcpProxy.clear()
        if (::relay.isInitialized) relay.clear()
        Stats.startedAt = 0L
        // 只停刷新循环，不要 removeCallbacksAndMessages(null)：
        // [stop] 里那条「1.2 秒后还没退就直接 stopService」的兜底也挂在这个 Handler 上，
        // 一刀全清会把兜底一起清掉，正好在最需要它的时候失效
        runCatching { main.removeCallbacks(notifTicker) }
        unwatchScreen()
        // 被系统撤销且要自动恢复时不能撤前台：一撤 FGS 状态就没了，再想进前台在后台会被
        // Android 12+ 拦下，进程也随时可能被收走。通知文案由 startYieldForeground 直接换掉。
        if (!keepForeground) removeNotification()
    }

    // ---------- 网络变化 ----------

    /**
     * 监听 WLAN / 蜂窝的变化。
     *
     * 注意别用 registerDefaultNetworkCallback：VPN 一旦建立起，默认网络就是本应用的 VPN，
     * 那个回调只会跟自己的 VPN 走，底层切网根本收不到（v1/v2 只显示开服务那一刻网络的根因）。
     * 这里注册「所有具备 INTERNET 能力」的网络，回调里再统一过滤掉 VPN。
     */
    private fun watchNetworks() {
        if (netCallback != null) return
        val cm = getSystemService(ConnectivityManager::class.java)
        val req = NetworkRequest.Builder()
            .addCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
            .build()
        val cb = object : ConnectivityManager.NetworkCallback() {
            override fun onAvailable(network: Network) {
                refreshUpstreams()
                // 换到新网络是「马上要开始上网」的信号，顺便看一眼订阅。
                // 只在有网时检查：断网时下载必然失败，白白记一次失败。
                maybeAutoUpdate()
            }

            override fun onLost(network: Network) {
                refreshUpstreams()
            }

            override fun onLinkPropertiesChanged(network: Network, lp: LinkProperties) {
                refreshUpstreams()
            }
        }
        runCatching { cm.registerNetworkCallback(req, cb) }.onSuccess { netCallback = cb }
    }

    private fun stopWatchingNetworks() {
        val cb = netCallback ?: return
        netCallback = null
        runCatching { getSystemService(ConnectivityManager::class.java).unregisterNetworkCallback(cb) }
    }

    /** 串行化上游采集：网络回调与设置页的手动刷新会从不同线程进来。 */
    private val upstreamLock = Any()

    @Volatile
    private var lastRefreshAt = 0L

    /** 上一次 [collectUpstreams] 的实际来源：custom / system / fallback，用来区分「填了但没生效」。 */
    @Volatile
    private var upstreamSource = "system"

    /** 上一次 [collectUpstreams] 时底层网络的指纹，用来识别「换网但 DNS 地址没变」。 */
    @Volatile
    private var lastNetSig = ""

    /**
     * 当前底层网络集合的指纹（按 networkHandle 排序拼接）。
     *
     * 用句柄而不是「DNS 地址列表」：同一个公共 DNS（114/223 那几家）换网前后地址完全一样，
     * 只比地址就认不出换网；而换网后 CDN 的就近节点、内网域名、运营商缓存都是两套结果，
     * 沿用上一张网的缓存轻则慢、重则连不上。
     */
    private fun netSignature(nets: List<Network>): String {
        if (nets.isEmpty()) return ""
        return nets.map { it.networkHandle.toString() }.sorted().joinToString(",")
    }

    private fun refreshUpstreams(force: Boolean = false) {
        // 网络回调在 Binder 线程、手动改配置在另一条线程，两个入口会撞上，
        // 而采集和写回是「读-改-写」，不加锁就可能一次旧结果盖掉新结果
        synchronized(upstreamLock) {
            if (!Stats.running) return
            // 网络清单只扫一次：两个文案、换网指纹都要用它
            val nets = underlayNetworks()
            val sig = netSignature(nets)
            // 回调可能被各类网络事件连着触发，500ms 内同一张网只算一次。
            // 但「换了一张网」必须立刻处理 —— 否则刚切过去的这段时间上游和缓存还是旧的。
            // force 也要穿过去：人的操作只发生一次，被前面某个回调挡掉就等于「改了没生效」。
            val now = SystemClock.elapsedRealtime()
            if (!force && sig == lastNetSig && now - lastRefreshAt < 500) return
            lastRefreshAt = now

            val fresh = collectUpstreams(nets)
            Stats.networkText = currentNetworkText(nets)
            if (fresh == upstreams && sig == lastNetSig) {
                Stats.upstreamText = upstreamText()
                // 地址与网络指纹都没变：不清缓存、更不复位熔断。
                // 这里以前在 force=true 时也 clearCache()，而自愈链路（连续 8 次失败）正好
                // 用 force=true 调进来 —— 结果上游一抖，过期缓存的兜底值被自己清掉、
                // 熔断状态也被复位，用户断网时直接拿到 SERVFAIL 而不是旧 IP。
                // 手改配置若真的改了地址，会走下面的分支清缓存，不需要在这里兜。
                return
            }
            upstreams = fresh
            lastNetSig = sig
            Stats.upstreamText = upstreamText()
            // 上游地址变了、或者换了网络（哪怕 DNS 地址一模一样）：缓存清掉，
            // 并把上一张网留下的熔断状态一起复位（两步现在分开，见 clearCache 注释）
            if (::pipeline.isInitialized) {
                pipeline.clearCache()
                pipeline.resetBreakerState()
            }
        }
    }

    /**
     * 收集上游：只看「底层网络」（排除我们自己的 VPN 网络），有线上网优先，WLAN 次之，蜂窝兜底。
     *
     * 关键点：VPN 建起来后 activeNetwork 往往就是我们的 VPN，它的 dnsServers 是 10.111.0.1 自己，
     * 拿它当上游会绕回自己形成回环；所以必须按 transport 过滤。
     */
    private fun collectUpstreams(nets: List<Network>): List<InetAddress> {
        if (Prefs.upstreamMode == "custom") {
            val list = Upstreams.parseCustom(Prefs.customUpstream)
                // 只认写到位的 IP 字面量。
                //
                // `InetAddress.getByName` 拿到不是 IP 的字符串会**真发一次 DNS 查询**：
                // 而这个函数会在主线程上被调用（通知 ticker、亮屏补刷都走 main），
                // VPN 已经起来时那次查询还要绕回自己再转发出去 —— 慢的时候卡几秒，
                // 期间上游锁一直被占着，用户看到的就是「进 App 白屏一阵」。
                // 半截输入（`223.5.5`）、被备份带进来的主机名，都会踩这一条。
                .filter { Upstreams.isIpLiteral(it) }
                .mapNotNull { runCatching { InetAddress.getByName(it) }.getOrNull() }
                // IPv6 上游也认：以前只留 Inet4Address，用户填了 IPv6 地址会被静默丢掉，
                // 然后界面显示「已回退系统」。过滤规则与系统 DNS 一致（见 Upstreams.usableServer）
                .filter { Upstreams.usableServer(it) }
                // 文本层去过重了，这里再按地址去一次：'223.5.5.5' 和 '223.000.005.005'
                // 是两条不同字符串、同一个地址，重复占位会白等一轮 stagger
                .distinct()
            if (list.isNotEmpty()) {
                upstreamSource = "custom"
                return list
            }
            // 填了却一个合法地址都没有（写错、填了自己的地址）：继续往后走系统 DNS，
            // 但把来源记成 system，界面才能显示「已回退」而不是骗人的「自定义」
            upstreamSource = "system"
        } else {
            upstreamSource = "system"
        }

        val cm = getSystemService(ConnectivityManager::class.java)
        // 先收 IPv4、再收 IPv6：双栈网络上 v4 那条通常更快也更稳（与旧行为一致，v4 仍排前面）；
        // 但纯 v6 网络（只有 DHCPv6 / RA 下发的 v6 DNS）以前一个都收不到，会掉到下面那份
        // 写死的 IPv4 兜底地址，在没开 CLAT 的网络里根本不可达 —— 现在 v6 也能收进来。
        val v4 = LinkedHashSet<InetAddress>()
        val v6 = LinkedHashSet<InetAddress>()
        for (n in nets) {
            runCatching {
                val dns = cm.getLinkProperties(n)?.dnsServers ?: return@runCatching
                for (d in dns) {
                    if (!Upstreams.usableServer(d)) continue
                    if (d is Inet6Address) v6.add(d) else v4.add(d)
                }
            }
        }
        val out = LinkedHashSet<InetAddress>(v4.size + v6.size)
        out.addAll(v4)
        out.addAll(v6)
        if (out.isNotEmpty()) return out.toList()
        upstreamSource = "fallback"
        return listOf(
            runCatching { InetAddress.getByName("223.5.5.5") }.getOrThrow(),
            runCatching { InetAddress.getByName("8.8.8.8") }.getOrThrow()
        )
    }

    /** 10.111.0.0/30 是本应用自己的 tun 地址段，永远不能当上游。 */
    private fun isOwnDns(addr: InetAddress): Boolean {
        val b = addr.address
        return b.size == 4 && b[0] == 10.toByte() && b[1] == 111.toByte() &&
            b[2] == 0.toByte() && (b[3] == 1.toByte() || b[3] == 2.toByte())
    }

    /** 底层网络（排除 VPN），按「有线上网 > WLAN > 蜂窝 > 其它」排序。 */
    private fun underlayNetworks(): List<Network> {
        val cm = getSystemService(ConnectivityManager::class.java)
        val nets = runCatching { cm.allNetworks.toList() }.getOrDefault(emptyList())
        return nets.filter { n ->
            val caps = cm.getNetworkCapabilities(n) ?: return@filter false
            !caps.hasTransport(NetworkCapabilities.TRANSPORT_VPN)
        }.sortedBy { n ->
            val caps = cm.getNetworkCapabilities(n)
            when {
                caps?.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET) == true -> 0
                caps?.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) == true -> 1
                caps?.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR) == true -> 2
                else -> 3
            }
        }
    }

    private fun upstreamText(): String {
        if (upstreams.isEmpty()) return "未获取"
        // 模式名放在这里，页面不要再拼一次，否则会出现「自定义 · 自定义」
        val head = when {
            Prefs.upstreamMode != "custom" -> "跟随系统"
            upstreamSource == "custom" -> "自定义"
            else -> "自定义地址无效，已回退系统"
        }
        return "$head · ${upstreams.size} 个（${upstreams.joinToString(", ") { it.hostAddress ?: "?" }}）"
    }

    /** 当前参与上游的底层网络类型（已排除自己的 VPN 网络）。 */
    private fun currentNetworkText(nets: List<Network>): String {
        val cm = getSystemService(ConnectivityManager::class.java)
        // 只认「有互联网能力」的网络：双卡和 IMS/MMS 专用 APN 在 allNetworks 里各算一个，
        // 全算进来会得到「蜂窝+蜂窝+蜂窝」。全都过滤空时退回不过滤的结果，避免误报无网络。
        fun kinds(internetOnly: Boolean): List<String> = nets.mapNotNull { n ->
            val caps = cm.getNetworkCapabilities(n) ?: return@mapNotNull null
            if (internetOnly && !caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)) {
                return@mapNotNull null
            }
            when {
                caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) -> "WLAN"
                caps.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR) -> "蜂窝"
                caps.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET) -> "有线"
                else -> null
            }
        }
        return Upstreams.joinKinds(kinds(true).ifEmpty { kinds(false) })
    }

    /** 自动更新的并发闸门。写入发生在 sub-refresh 线程，读在主线程与网络回调线程。 */
    @Volatile
    private var autoBusy = false

    /** 上一次「认真看表」的时刻，用来挡掉亮屏、切网连着来的重复敲门。只做内存比较，不读盘。 */
    private val autoGateAt = AtomicLong(0L)

    /**
     * 到期规则：从没更新过、或距上次成功更新满 24 小时。
     *
     * 不装定时器，也不在运行期轮询 —— 只在三个「本来就会发生的时刻」顺带看一眼：
     * VPN 建立（[startProxy] 末尾）、屏幕亮起、切换网络。平时这里只花一次内存里的
     * 长整型比较，不读配置、不联网、不新增任何唤醒；真过了 24 小时才走一次下载。
     * 想立刻更新还是去概览页点「更新全部」。
     */
    private fun maybeAutoUpdate() {
        val now = System.currentTimeMillis()
        // 先过敲门闸门，再碰配置：五分钟内的重复调用连 SharedPreferences 都不读。
        // 用 CAS 抢占而不是先读后写，跨线程同时进来时只有一个能把这个窗口推开。
        val gate = autoGateAt.get()
        if (!UpdateSchedule.shouldProbe(now, gate)) return
        if (!autoGateAt.compareAndSet(gate, now + UpdateSchedule.PROBE_MS)) return

        if (autoBusy || !Prefs.autoUpdate) return
        // 失败也算试过一次：只看「上次成功」的话，地址填错就会变成每次亮屏都白拉一遍
        val lastTry = maxOf(Prefs.lastUpdateAll, Prefs.lastAutoTry)
        if (!UpdateSchedule.isDue(now, lastTry)) return
        autoBusy = true
        // loadSubs 要解析订阅 JSON，不能占着主线程（亮屏广播、网络回调都在别人线程上）做
        runCatching { ruleExec.execute { autoRefreshSubs() } }
            .onFailure { autoBusy = false }
    }

    private fun autoRefreshSubs() {
        val subs = Prefs.loadSubs()
        if (subs.isEmpty()) {
            autoBusy = false
            return
        }
        SubStore.refreshAll(this, subs, { _ -> }, { changed, _, _ ->
            autoBusy = false
            // 退避标记在真的跑完之后才写：进程中途被杀时不算「试过」，
            // 下次亮屏还能接着试，不会被一次中断冻住一整天
            Prefs.lastAutoTry = System.currentTimeMillis()
            // 后台自动更新一跑就是几十秒，期间用户可能正在改订阅列表；
            // 按最新配置合并，避免把新增/删除覆盖掉
            Prefs.saveSubs(SubStore.mergeInto(Prefs.loadSubs(), subs))
            if (changed > 0) reloadRules()
        })
    }

    /** 把规则重建排进后台线程：调用方（界面、服务回调）立刻返回，不阻塞主线程。 */
    private fun reloadRules() {
        // 服务销毁后 executor 已关闭，这时收到重建请求直接丢弃即可
        runCatching { ruleExec.execute { reloadRulesNow() } }
    }

    /**
     * 真正干活的版本，只在 [ruleExec] 线程上跑。
     *
     * 订阅文本只解析一次（[RuleEngine.prepare]），DNS 与 SNI 两个引擎共用同一批层实例：
     * 十几万条规则的内存和解析时间都省一半；SNI 引擎多出来的只有几百条内置规则。
     */
    private fun reloadRulesNow() {
        // 只有启用的订阅参与，顺序就是用户拖出来的优先级
        val subs = Prefs.loadSubs().filter { it.enabled }
        // 标签跟着正文一起走：缺缓存的订阅会被跳过，按下标对标签会错位
        val loaded = SubStore.loadTagged(this, subs)
        val sources = loaded.map { it.second }
        val sourceTags = loaded.map { it.first.id }
        val disabled = Prefs.builtinDisabled
        val on = Prefs.builtinEnabled
        val builtinDns = if (on) BuiltinRules.text(this, BuiltinRules.SCOPE_DNS, disabled) else ""

        // 层序：自定义（最高）> 关键域名放行 > 内置 > 订阅（按列表顺序）
        val shared = engine.prepare(sources, Prefs.customRules, sourceTags)
        engine.use(shared, listOf(builtinDns))
        Stats.rules = engine.ruleCount

        // 增强模式没开时 sniBlocks 一次都不会被调用，不留这份内存
        if (Prefs.enhanceEnabled) {
            val builtinSni = if (on) BuiltinRules.text(this, BuiltinRules.SCOPE_SNI, disabled) else ""
            val sni = sniEngine ?: RuleEngine().also { sniEngine = it }
            sni.use(shared, listOf(builtinDns, builtinSni))
            Stats.sniRules = sni.ruleCount
        } else {
            sniEngine = null
            Stats.sniRules = 0
        }
        if (::pipeline.isInitialized) pipeline.clearCache()
    }

    /** SNI 层判定：直播 CDN 特判 + 规则引擎（例外永远先于拦截）。 */
    private fun shouldBlockSni(host: String): Boolean = sniMatchTag(host) != null

    /** 同一次判定，但回传命中的规则来源，用来把拦截次数归到具体规则上。 */
    private fun sniMatchTag(host: String): String? {
        if (!Prefs.sniBlockEnabled) return null
        val sni = sniEngine ?: return null
        return SniRules.matchTag(sni, host, Prefs.blockLiveCdn)
    }

    /**
     * 应答别名链的判定（CNAME / DNAME / SVCB / HTTPS 的 target）。
     *
     * 判的是 [engine]（DNS 层规则），**不看「增强模式」**：它和「这条规则有没有把
     * cdn.adnet.net 收进来」是同一件事，跟 SNI 拦不拦无关。用户装了订阅就是想让
     * 它生效，不该因为没开增强模式就少拦一半。
     *
     * 命中归属用规则自己的层 tag，不拼域名：`Stats.ruleHits` 是按 tag 建表的，
     * 每条新域名都塞一个新 key 进去，等于给内存开了个无底洞。
     * 「有多少次是链拦的」单独记在 [Stats.cnameBlocked] 里。
     */
    private fun chainMatchTag(targets: List<String>): String? {
        if (!Prefs.cnameBlock) return null
        // 白名单短路不在这里做，在 DnsPipeline.chainLayer 里 —— 那边是纯逻辑代码，
        // 能写单测钉住；这里只负责命中了以后归到哪一层、以及计数。
        for (t in targets) {
            val tag = engine.check(t)
            if (tag != null) {
                Stats.cnameBlocked.incrementAndGet()
                return tag
            }
        }
        return null
    }

    private fun readLoop(pfd: ParcelFileDescriptor) {
        val input = FileInputStream(pfd.fileDescriptor)
        val buf = ByteArray(32767)
        while (Stats.running) {
            val n = try {
                input.read(buf)
            } catch (_: Exception) {
                break
            }
            // -1 是 EOF：tun 已经不在了，继续读只会立刻再返回 -1，把整个核跑满。
            // 以前这里写的是 n <= 0 就 continue，等于给自己埋了个死循环。
            if (n < 0) break
            if (n == 0) continue
            // 连 IPv4 头都不够的碎片直接丢：下面要按偏移读协议号、端口、目的地址
            if (n < 20) continue
            // 隧道只配了 IPv4 地址，正常不会有别的版本；真收到也按格式不对丢掉，
            // 免得下面按 IPv4 偏移读出来的是一堆垃圾（协议号/端口/目的地址全错）
            if (((buf[0].toInt() shr 4) and 0x0F) != 4) continue
            Stats.tunRx.incrementAndGet()
            // 6 = TCP，17 = UDP
            val proto = buf[9].toInt() and 0xFF
            if (proto == 6) {
                val seg = runCatching { DnsPackets.parseTcp(buf, n) }.getOrNull()
                if (seg != null && seg.dstPort == 53) {
                    runCatching { tcpProxy.onPacket(buf, n) }
                } else if (enhanceActive) {
                    // 增强模式：非 53 的 TCP 全部交给转发层（443 顺便取 SNI）
                    runCatching { relay.onPacket(buf, n) }
                } else if (seg != null && DnsTakeover.isRoutedV4(buf, n)) {
                    // 被接管的公共解析器地址：这里只服务 53 端口。发往它们的其它 TCP
                    // （按 IP 直连的 DoH 443、DoT 853、拿它们当连通性探针的连接）不能静默丢，
                    // 否则客户端要等到自己的超时；回 RST 让它立刻断开、回退。
                    val rst = runCatching { DnsPackets.wrapTcpReset(buf, n) }.getOrNull()
                    if (rst != null) {
                        Stats.takeoverRst.incrementAndGet()
                        writeOut(rst)
                    }
                }
            } else if (proto == 17) {
                val port = DnsPackets.udpDstPort(buf, n)
                if (port == 53) {
                    runCatching { pipeline.onPacket(buf, n) }
                } else if (enhanceActive && port == 443) {
                    // 增强模式：tun 收走了目标应用的全部 UDP，而这里只转发 DNS。
                    // QUIC 用的 UDP:443 不能只是静默丢 —— 那样它要等自己的退避超时
                    // （几百毫秒到数秒）才回退 TCP，用户看到的是「第一下点不出图、再点一下才好」。
                    // 回一条 ICMP 端口不可达，内核会立刻把这个 socket 判失败，客户端快速降级。
                    //
                    // 只针对 443：其它 UDP（语音、视频 RTP、mDNS）故意保持「静默丢弃」，
                    // 对它们来说「丢包」是可以容忍的语义，而 ECONNREFUSED 往往会直接判死。
                    // 按 socket 限速：QUIC 重试一秒能发几十个包，每个都回 ICMP 会把读线程打满。
                    val srcKey = DnsPackets.udpSrcKey(buf, n)
                    if (icmpLimiter.allow(srcKey)) {
                        runCatching { DnsPackets.wrapIcmpPortUnreachable(buf, n) }.getOrNull()
                            ?.let { writeOut(it) }
                    }
                } else if (!enhanceActive && port > 0 && DnsTakeover.isRoutedV4(buf, n)) {
                    // 被接管地址上非 53 的 UDP：同上不能静默丢（QUIC 会等几百毫秒到数秒）。
                    // 同样按 socket 限速，避免连这些地址的重试风暴把读线程打满。
                    val srcKey = DnsPackets.udpSrcKey(buf, n)
                    if (icmpLimiter.allow(srcKey)) {
                        val icmp = runCatching { DnsPackets.wrapIcmpPortUnreachable(buf, n) }.getOrNull()
                        if (icmp != null) {
                            Stats.takeoverIcmp.incrementAndGet()
                            writeOut(icmp)
                        }
                    }
                }
            } else if (proto == 1) {
                // 被接管地址上的 ICMP：`ping 223.5.5.5` 会进 tun。回一条 echo reply
                // 让「通不通」有个正常回答 —— 本机代答，延迟不可信（见 DnsPackets.wrapIcmpEchoReply）。
                // 虚拟 DNS 地址 10.111.0.1 也要一起回（见 DnsTakeover.isEchoTarget）：
                // 它不是本机接口地址、只是 /32 路由进 tun，不回的话 ping 它就是静默丢。
                // 增强模式下 0.0.0.0/0 已经把全部流量收进来，不在这条分支的职责范围里（维持丢弃）。
                if (!enhanceActive && DnsTakeover.isEchoTarget(buf, n, DNS_ADDR_BYTES)) {
                    val reply = runCatching { DnsPackets.wrapIcmpEchoReply(buf, n) }.getOrNull()
                    // 不符合条件（分片、非 echo request）返回 null，不占限速名额、不计数
                    if (reply != null && echoLimiter.allow(DnsPackets.icmpSrcKey(buf, n))) {
                        Stats.takeoverEcho.incrementAndGet()
                        writeOut(reply)
                    }
                }
            }
        }
        runCatching { input.close() }
    }

    /** 起单写线程。tun 建立成功、[output] 落定后调用；[closeTun] 里对称停掉。 */
    private fun startWriter() {
        synchronized(writerLock) {
            if (writerToken != null) return
            writeQueue.clear()
            val token = Any()
            writerToken = token
            val t = Thread({
                while (writerToken === token) {
                    val pkt = try {
                        writeQueue.poll(200L, TimeUnit.MILLISECONDS)
                    } catch (_: InterruptedException) {
                        break
                    } ?: continue
                    val out = output ?: continue
                    runCatching { out.write(pkt) }
                }
            }, "dns-writer")
            t.priority = Thread.NORM_PRIORITY + 1
            t.isDaemon = true
            t.start()
        }
    }

    private fun stopWriter() {
        synchronized(writerLock) {
            writerToken = null
            writeQueue.clear()
        }
    }

    /**
     * 把包交给写线程。**绝不阻塞调用方**：队列满就丢弃（[Stats.txDrop] 计数），
     * 队列还没起来（tun 刚建好的极短窗口）才退回同步写一次。
     */
    private fun writeOut(packet: ByteArray) {
        if (writerToken != null) {
            if (!writeQueue.offer(packet)) Stats.txDrop.incrementAndGet()
            return
        }
        // 关掉之后还可能会有最后几个包走到这里：直接丢弃，绝不在调用方线程上阻塞写
        if (!alive) return
        val out = output ?: return
        runCatching { out.write(packet) }
    }

    override fun onRevoke() {
        // 撤销十有八九是用户在连别的 VPN 或系统在省电清理，先按「会自己恢复」处理：
        // 保留前台状态、让服务待命，等后面的判定决定是连回去还是让位。
        val canRetry = Prefs.autoReconnect && !userStopped
        teardownAll(keepForeground = canRetry)
        super.onRevoke()
        // 先把撤销那一刻的现场落一份，后面的判定会覆盖成更具体的 stage
        Stats.revokeDiag = revokeSnapshot(applicationContext, "revoked")
        if (!canRetry) {
            postOffNotice(this, "VPN 权限被系统收回，点击重新开启")
            stopSelf()
            return
        }
        // 关键：不 stopSelf，转成前台待命。进程被系统收走 = 没人再去等对方 VPN 退出
        if (!startYieldForeground("VPN 被系统断开，正在尝试恢复…")) {
            postOffNotice(this, "VPN 权限被系统收回，点击重新开启")
            stopSelf()
            return
        }
        scheduleAutoReconnect(applicationContext)
    }

    override fun onDestroy() {
        teardownAll()
        if (instance === this) instance = null
        if (::pipeline.isInitialized) pipeline.shutdown()
        // 服务销毁后不该再有解析任务在跑：直接中断，进程内也不会留着旧规则表
        ruleExec.shutdownNow()
        super.onDestroy()
    }
}

/** 写出队列长度：512 个包约 0.7MB 上限，够扛一次网页打开的突发，又不至于占内存。 */
private const val WRITE_QUEUE = 512
