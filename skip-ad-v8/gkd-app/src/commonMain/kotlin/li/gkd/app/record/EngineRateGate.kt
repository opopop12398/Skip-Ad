package li.gkd.app.record

/**
 * v8.0.8：有界节流闸（按 key 记录上次放行时间）。
 *
 * 用途：低频诊断日志（如「应用无规则」）的速率限制——同一 key 在 intervalMs 内只放行
 * 一次，避免高频事件路径把详细日志通道刷爆。追踪 key 数有界，超出淘汰，内存占用恒定。
 *
 * v8.2.1 淘汰策略修复（12h 日志实锤）：原实现按【插入序】淘汰最旧——活跃设备前台
 * 应用高频轮换（systemui/launcher/微信/桌面来回切），64 槽很快被新 key 挤满，常用 key
 * （如 rule_filtered:com.android.systemui）被挤出后立即重插，节流窗被拦腰截断——实测
 * 同一 App 的「规则未参与评估」3.5 分钟就重发（设计值 10 分钟）。改为【访问序 LRU】
 * （LinkedHashMap accessOrder=true，读+写均刷新位置）+ 容量 64→256：最近用过的 key
 * 稳居热区，真正久未使用的 key 才被淘汰（其节流窗大概率早已过期，淘汰无损）。
 * 内存上界恒定（256 × 短字符串 ≈ 数 KB）。
 */
object EngineRateGate {
    private const val MAX_KEYS = 256

    /** accessOrder=true：get/put 都把条目移到尾部 → keys.first() 恒为最久未访问（真 LRU）。 */
    private val lastAt = LinkedHashMap<String, Long>(16, 0.75f, true)

    fun tryAcquire(
        key: String,
        intervalMs: Long,
        now: Long = System.currentTimeMillis(),
    ): Boolean =
        synchronized(this) {
            val last = lastAt[key]
            if (last != null && now - last < intervalMs) return false
            if (last == null && lastAt.size >= MAX_KEYS) {
                lastAt.remove(lastAt.keys.first())
            }
            lastAt[key] = now
            true
        }
}
