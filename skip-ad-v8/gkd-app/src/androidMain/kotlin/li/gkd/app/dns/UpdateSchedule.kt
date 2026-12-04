package li.gkd.app.dns

/**
 * 「距上次成功更新够不够久」这一条判断，DNS 订阅和跳过订阅共用。
 *
 * 单独拿出来是为了能测边界：24 小时整、从没更新过、以及时钟被往回调的情况。
 * 时钟回拨必须当作"到点"——否则用户把系统时间往前调一次，自动更新会停摆到
 * 时间重新追上那个未来时间戳为止。
 */
object UpdateSchedule {

    /** 默认间隔：24 小时。 */
    const val DAY_MS = 24L * 3600 * 1000

    /**
     * 「敲门」间隔：亮屏、切换网络这类事件可能连着来好几次，五分钟内只认真看一次表。
     * 这一层只是内存里的一次比较，和上面 24 小时的下载闸门是两回事 —— 放大到 5 分钟
     * 只是少做几次比较，真正到点最多晚五分钟被发现，对一天的周期没有影响。
     */
    const val PROBE_MS = 5 * 60_000L

    fun isDue(now: Long, last: Long, intervalMs: Long = DAY_MS): Boolean {
        if (last <= 0L) return true
        if (now < last) return true
        return now - last >= intervalMs
    }

    /** 距上次真正检查不足 [PROBE_MS] 时返回 false，用来挡掉五分钟内的重复敲门。 */
    fun shouldProbe(now: Long, gateUntil: Long): Boolean {
        // 时钟回拨时 gateUntil 会落在"未来"，同样视为可以检查，免得更新停摆
        if (now < gateUntil && gateUntil - now > PROBE_MS) return true
        return now >= gateUntil
    }
}
