package li.gkd.app.notif

/* Res.string.<key> 为扩展属性——必须星号导入（仅 import Res 类不带扩展，
 * NotificationCatalog 同款写法） */
import li.gkd.app.resources.*
import java.io.File

/**
 * v2.1.22 版本更新下载通知（AutoUpdateProject 式版本通知提醒的 native 半边）。
 * ─────────────────────────────────────────────────────────────────────
 * 用户指令（2026-12-08）：「根据 https://github.com/MZCretin/AutoUpdateProject
 * 实现我们开屏卫士的版本通知提醒」——对照该库的核心体验：
 *   ① App 内更新弹窗（H5 侧 #upd-dialog：版本徽标 + 更新内容 ≤5 条 +
 *      [立即更新] [以后再说]）；
 *   ② 下载期间系统通知栏实时进度（本类：百分比 + 速度 + 通道来源，
 *      ongoing 不可滑除）；
 *   ③ 下载完成通知点击直接安装（NotificationDispatcher installApk
 *      PendingIntent——与页内 installUpdate 同一 FileProvider 授权链）。
 *
 * 设计要点：
 * · **节流**：进度事件由下载引擎高频回调（每 64KB 块）——本类内部节流
 *   （≥900ms 或整 5% 台阶才重发通知），NotificationManager 压力与
 *   通知栏闪烁双控；
 * · **免打扰**：IMPORTANCE_LOW 通道（无声）；Android 13+ 未授通知权限时
 *   Dispatcher.post 静默跳过（页内进度不受影响——双通道互为冗余）；
 * · **收场完备**：用户取消/失败/看门狗取消 → clear() 移除进度通知；
 *   重新开始下载 → start() 清掉上一轮的完成通知（防陈旧安装入口）。
 */
object UpdateDownloadNotifier {
    private val PROGRESS_ID = PostedNotificationKey.UpdateProgress.id
    private val DONE_ID = PostedNotificationKey.UpdateDone.id

    /** 进度重发的最小间隔（ms）——高频 64KB 块回调下的通知栏节流 */
    private const val MIN_INTERVAL_MS = 900L

    /** 台阶重发粒度（%）——即使未到时间间隔，跨 5% 台阶也重发（进度感连续） */
    private const val STEP_PERCENT = 5

    @Volatile private var lastPostAt = 0L
    @Volatile private var lastPercent = -1
    @Volatile private var lastPhase = "" // connecting/running/verifying（阶段切换必发一次）

    /** 下载开始：清掉上一轮的进度/完成通知（防陈旧安装入口混入新任务） */
    fun start() {
        lastPostAt = 0L
        lastPercent = -1
        lastPhase = ""
        NotificationDispatcher.cancel(PROGRESS_ID)
        NotificationDispatcher.cancel(DONE_ID)
    }

    /** 连接期：不确定进度（旋转态）+ 源位置可见 */
    fun connecting(
        sourceIndex: Int,
        sourceCount: Int,
    ) {
        val phase = "connecting"
        if (phase == lastPhase && System.currentTimeMillis() - lastPostAt < MIN_INTERVAL_MS * 3) return
        lastPhase = phase
        lastPostAt = System.currentTimeMillis()
        NotificationDispatcher.post(
            NotificationCatalog.updateProgress(
                percent = 0,
                text = "正在连接下载源（$sourceIndex/$sourceCount）",
                indeterminate = true,
            ),
        )
    }

    /** 下载中：百分比 + 速度（节流：≥900ms 或跨 5% 台阶） */
    fun running(
        percent: Int,
        speedKbps: Long,
        sourceLabel: String,
    ) {
        val phase = "running"
        val now = System.currentTimeMillis()
        val pct = percent.coerceIn(0, 100)
        val crossedStep = lastPercent >= 0 && pct / STEP_PERCENT != lastPercent / STEP_PERCENT
        if (phase == lastPhase && pct == lastPercent) return
        if (phase == lastPhase && !crossedStep && now - lastPostAt < MIN_INTERVAL_MS) return
        lastPhase = phase
        lastPercent = pct
        lastPostAt = now
        val speedText = if (speedKbps >= 1024) {
            String.format(java.util.Locale.US, "%.1f MB/s", speedKbps / 1024.0)
        } else {
            "${speedKbps}KB/s"
        }
        NotificationDispatcher.post(
            NotificationCatalog.updateProgress(
                percent = pct,
                text = "$pct% · $speedText" + (sourceLabel.takeIf { it.isNotBlank() }?.let { " · $it" } ?: ""),
            ),
        )
    }

    /** 校验期：不确定进度 + 校验文案 */
    fun verifying() {
        val phase = "verifying"
        if (phase == lastPhase) return
        lastPhase = phase
        lastPostAt = System.currentTimeMillis()
        NotificationDispatcher.post(
            NotificationCatalog.updateProgress(
                percent = 100,
                text = Res.string.update_download_verifying.getSync(),
                indeterminate = true,
            ),
        )
    }

    /** 下载完成：进度通知收场 + 完成通知（点击直接安装） */
    fun done(apk: File) {
        NotificationDispatcher.cancel(PROGRESS_ID)
        lastPhase = "done"
        lastPercent = 100
        NotificationDispatcher.post(NotificationCatalog.updateDone(apk))
    }

    /** 取消/失败：进度通知收场（完成通知不动——已完成任务不受新任务取消影响） */
    fun clear() {
        NotificationDispatcher.cancel(PROGRESS_ID)
        lastPhase = ""
        lastPercent = -1
        lastPostAt = 0L
    }
}
