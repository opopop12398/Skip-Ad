package li.gkd.app.learning

import li.gkd.app.logging.LogUtils
import li.gkd.selector.Selector
import li.gkd.selector.SelectorCompileResult

/** 选择器编译缓存：对外是 GKD 官方编译产物，失败返回 null（与上游语义一致）。 */
object SelectorCache {
    private val cache = HashMap<String, Selector?>()

    fun compile(raw: String): Selector? {
        val key = raw.trim()
        if (key.isEmpty()) return null
        synchronized(cache) {
            if (cache.containsKey(key)) return cache[key]
            val result = try {
                when (val r = Selector.compile(key)) {
                    is SelectorCompileResult.Success -> r.value
                    is SelectorCompileResult.Failure -> {
                        LogUtils.i("PARSE_ERR: ${r.error.message} | $key")
                        null
                    }
                }
            } catch (e: Exception) {
                LogUtils.i("PARSE_EX: ${e.message} | $key")
                null
            }
            cache[key] = result
            return result
        }
    }
}
