package li.gkd.app.learning

/**
 * 跳过类型体系：每一项对应 GKD 订阅顶层 `categories` 里的一个分类，按中文名一一对应。
 *
 * GKD 的分类编号在不同订阅之间并不一致，编号只能当参考，认名字才靠谱。
 * 这一套是常见订阅分类的并集（12 类）。
 *
 * [key] 是本地存储用的短名；[label] 是界面上的中文名。
 */
enum class SkipType(val key: String, val label: String, val icon: String) {
    SPLASH("splash", "开屏广告", "⏭"),
    TEEN("teen", "青少年模式", "🌿"),
    UPDATE("update", "更新提示", "⬆"),
    REVIEW("review", "评价提示", "★"),
    NOTIFY("notify", "通知提示", "🔔"),
    LOCATION("location", "定位提示", "📍"),
    PERMISSION("permission", "权限提示", "🔐"),
    LOCAL_AD("local_ad", "局部广告", "▤"),
    FULL_AD("full_ad", "全屏广告", "▣"),
    SEGMENT_AD("segment_ad", "分段广告", "◫"),
    FEATURE("feature", "功能类", "⚙"),
    OTHER("other", "其他", "⋯");

    companion object {
        /** 老版本写过磁盘的类型 key，读出来先归一到新 key 再用。 */
        private val LEGACY = mapOf(
            "popup" to FULL_AD.key,
            "gesture" to FEATURE.key,
            "countdown" to SPLASH.key,
            "ad" to LOCAL_AD.key,
        )

        /** GKD 分类中文名 -> 本地类型。 */
        private val BY_GKD_NAME = mapOf(
            "开屏广告" to SPLASH,
            "青少年模式" to TEEN,
            "更新提示" to UPDATE,
            "评价提示" to REVIEW,
            "通知提示" to NOTIFY,
            "定位提示" to LOCATION,
            "权限提示" to PERMISSION,
            "局部广告" to LOCAL_AD,
            "全屏广告" to FULL_AD,
            "分段广告" to SEGMENT_AD,
            "功能类" to FEATURE,
            "其他" to OTHER,
        )

        fun normalize(key: String): String = LEGACY[key] ?: key

        fun of(key: String): SkipType? {
            val k = normalize(key)
            return entries.firstOrNull { it.key == k }
        }

        /** 按 GKD 分类名（中文）取类型；不是已知分类返回 null。 */
        fun byGkdName(name: String): SkipType? {
            val n = name.trim()
            if (n.isEmpty()) return null
            BY_GKD_NAME[n]?.let { return it }
            val head = n.substringBefore('-').trim()
            return BY_GKD_NAME[head]
        }
    }
}
