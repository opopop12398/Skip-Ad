package li.gkd.app.dns

/**
 * DNS 模块内部用色。
 *
 * 服务在后台构建通知（盾牌染色、状态色）时拿不到 Compose 的 [androidx.compose.material3.MaterialTheme]，
 * 因此这里保存一份与宿主主题一致的品牌色基线，避免两边色值漂移。
 */
internal object DnsColors {
    /** 品牌绿：防护中 / 强调色，与宿主 primary 一致。 */
    const val ACCENT = 0xFF059669.toInt()

    /** 危险红：防护失效 / 错误提示。 */
    const val DANGER = 0xFFDC2626.toInt()
}
