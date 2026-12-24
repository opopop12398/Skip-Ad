package li.gkd.app.dns

import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicLong

/**
 * 按日累计的历史统计：近 N 天趋势。
 *
 * 为什么单独一份：[Stats] 里的 total / blocked 是「本次运行」的数，服务每次启动都要
 * [Stats.reset] 清零，用户看不到「昨天拦了多少」。这里按本地日期分桶，跨服务重启累计，
 * 只留最近 [KEEP_DAYS] 天，超出的按日期裁掉最旧的。
 *
 * 写入节流：每条查询只做一次内存自增 + 置脏标志，真正序列化写 SharedPreferences
 * 最多每 [FLUSH_MS] 一次（服务收尾时再强制刷一次）。进程被杀最坏丢最近十秒的计数，
 * 换来的是查询热路径上没有任何磁盘写入。
 *
 * 持久化通道由 [Prefs] 在启动时通过 [attach] 注入，本对象自身不依赖 Android；
 * JVM 单测里不注入就是一份纯内存实现。
 */
object DailyStats {

    /** 最多保留这么多天。7 天趋势用 14 天，是为了跨个周末还能看到上周同期。 */
    const val KEEP_DAYS = 14

    /** 两次写盘之间的最小间隔。 */
    internal const val FLUSH_MS = 10_000L

    /** 某一天的累计值；[blockRate] 方便界面直接用。 */
    data class Day(
        val date: LocalDate,
        val total: Long,
        val blocked: Long,
        val failed: Long
    ) {
        /** 当天拦截率（0~1）；当天没有查询时为 0。 */
        val blockRate: Float get() = if (total <= 0L) 0f else blocked.toFloat() / total
    }

    private class Bucket {
        val total = AtomicLong(0)
        val blocked = AtomicLong(0)
        val failed = AtomicLong(0)
    }

    private val buckets = ConcurrentHashMap<String, Bucket>()
    private val lock = Any()

    @Volatile
    private var loaded = false

    @Volatile
    private var dirty = false

    @Volatile
    private var lastFlush = 0L

    private var read: (() -> String)? = null
    private var write: ((String) -> Unit)? = null

    /** 时钟。单测里换成固定值来验证跨天切桶与写盘节流。 */
    internal var clock: () -> Long = { System.currentTimeMillis() }

    /**
     * 注入持久化通道（由 [Prefs.init] 调用）。
     *
     * 重复注入会丢弃内存里的旧内容并重新加载：测试里每个用例都会重新 `Prefs.init`，
     * 不能让上一个用例的计数漏进下一个。
     */
    fun attach(read: () -> String, write: (String) -> Unit) {
        synchronized(lock) {
            // 换通道前先把没落盘的脏数据写进旧通道：生产上 Prefs.init 只在进程启动调一次，
            // 但测试（以及任何重复初始化的场景）会再调一次，不清一下就会丢掉最后几秒里
            // 还没到节流间隔的计数 —— 表现就是「挂了两个查询，重载后只剩一个」
            if (dirty) this.write?.let { w -> runCatching { w(encode()) } }
            this.read = read
            this.write = write
            buckets.clear()
            loaded = false
            dirty = false
            lastFlush = 0L
            dayKey = ""
            dayStart = 0L
            dayEnd = 0L
        }
    }

    // ---- 当天日期键：缓存当天零点区间，命中时零分配 ----

    @Volatile
    private var dayKey: String = ""

    @Volatile
    private var dayStart: Long = 0L

    @Volatile
    private var dayEnd: Long = 0L

    private fun todayKey(): String {
        val now = clock()
        if (now >= dayStart && now < dayEnd) return dayKey
        val zone = ZoneId.systemDefault()
        val date = Instant.ofEpochMilli(now).atZone(zone).toLocalDate()
        // 先写区间再写键不合适（读线程可能拿到新键配旧区间），四个字段都 volatile，
        // 并发时最多两个线程各算一遍同样的值，结果一致，不需要额外同步
        dayKey = date.toString()
        dayStart = date.atStartOfDay(zone).toInstant().toEpochMilli()
        dayEnd = date.plusDays(1).atStartOfDay(zone).toInstant().toEpochMilli()
        return dayKey
    }

    /**
     * 记一次查询。与 [Stats.onQuery] 一一对应（在它最开头调用），所以两边口径一致：
     * 拦截、失败各自计数，其余算普通放行。
     */
    fun onQuery(blocked: Boolean, failed: Boolean) {
        ensureLoaded()
        val b = bucketFor(todayKey())
        b.total.incrementAndGet()
        if (blocked) b.blocked.incrementAndGet()
        if (failed) b.failed.incrementAndGet()
        dirty = true
        // 节流：绝大多数查询只走到这里就返回，只有离上次写盘超过 FLUSH_MS 才真的写
        if (clock() - lastFlush >= FLUSH_MS) flush(force = false)
    }

    private fun ensureLoaded() {
        if (loaded) return
        synchronized(lock) {
            if (loaded) return
            // 先置 loaded 再解析：read() 是读 SharedPreferences，不会回调到本对象，不会递归
            loaded = true
            val text = read?.invoke() ?: return
            for (d in parse(text)) {
                val b = Bucket()
                b.total.set(d.total)
                b.blocked.set(d.blocked)
                b.failed.set(d.failed)
                buckets[d.date.toString()] = b
            }
            pruneLocked()
        }
    }

    private fun bucketFor(key: String): Bucket {
        buckets[key]?.let { return it }
        synchronized(lock) {
            val existing = buckets[key]
            if (existing != null) return existing
            val b = Bucket()
            buckets[key] = b
            // 只有真的出现新的一天（或首次加载后）才可能超出保留天数
            pruneLocked()
            return b
        }
    }

    /** 调用方必须持有 [lock]。 */
    private fun pruneLocked() {
        if (buckets.size <= KEEP_DAYS) return
        val keys = buckets.keys.sorted()
        for (i in 0 until keys.size - KEEP_DAYS) buckets.remove(keys[i])
    }

    /**
     * 把内存里的计数写回 [write] 通道。
     *
     * [force] 为 false 时遵守 [FLUSH_MS] 节流（给定时刷新的调用方用）；
     * 收尾、退出前用默认的 true 强制落盘。没脏或没注入通道时什么都不做。
     */
    fun flush(force: Boolean = true) {
        val w = write ?: return
        synchronized(lock) {
            if (!dirty) return
            val now = clock()
            if (!force && now - lastFlush < FLUSH_MS) return
            runCatching { w(encode()) }
            dirty = false
            lastFlush = now
        }
    }

    /** 序列化成文本：每天一行 `yyyy-MM-dd,total,blocked,failed`，按日期升序。 */
    private fun encode(): String {
        val sb = StringBuilder()
        for (k in buckets.keys.sorted()) {
            val b = buckets[k] ?: continue
            sb.append(k).append(',')
                .append(b.total.get()).append(',')
                .append(b.blocked.get()).append(',')
                .append(b.failed.get()).append('\n')
        }
        return sb.toString()
    }

    /**
     * 解析 [encode] 的结果。
     *
     * 坏行（手改过、半截写入、字段数不对、日期不合法、负数）一律跳过而不是整份作废：
     * 丢掉一天的统计远好过把整段历史清零。
     */
    internal fun parse(text: String): List<Day> {
        if (text.isBlank()) return emptyList()
        val out = ArrayList<Day>()
        for (line in text.lineSequence()) {
            val s = line.trim()
            if (s.isEmpty()) continue
            val p = s.split(',')
            if (p.size != 4) continue
            val date = runCatching { LocalDate.parse(p[0].trim()) }.getOrNull() ?: continue
            val total = p[1].trim().toLongOrNull() ?: continue
            val blocked = p[2].trim().toLongOrNull() ?: continue
            val failed = p[3].trim().toLongOrNull() ?: continue
            if (total < 0 || blocked < 0 || failed < 0) continue
            out.add(Day(date, total, blocked, failed))
        }
        return out
    }

    /**
     * 今天的日期键（yyyy-MM-dd）。界面用它判断「跨零点了没有」：
     * 趋势卡只在查询数变化时重算，过了零点却还没新查询的话，最后一根柱子的「今天」会停在前一天。
     */
    fun todayKeySnapshot(): String = todayKey()

    /**
     * 最近 [days] 天（含今天）的逐日数据，按日期升序，最后一项固定是今天。
     *
     * 没有记录的那天补一条全零：趋势图需要固定 N 根柱子，缺天补零比跳过更好读
     * （否则「周三没数据」会被画成连续的，看起来像周二的数）。
     */
    fun snapshot(days: Int = 7): List<Day> {
        if (days <= 0) return emptyList()
        ensureLoaded()
        val today = LocalDate.parse(todayKey())
        val out = ArrayList<Day>(days)
        for (i in days - 1 downTo 0) {
            val d = today.minusDays(i.toLong())
            val b = buckets[d.toString()]
            out.add(
                if (b == null) Day(d, 0L, 0L, 0L)
                else Day(d, b.total.get(), b.blocked.get(), b.failed.get())
            )
        }
        return out
    }

    /** 清空全部历史并立刻落盘（测试与「重置」类操作用）。 */
    fun clear() {
        synchronized(lock) {
            buckets.clear()
            loaded = true
            dirty = true
        }
        flush(force = true)
    }
}
