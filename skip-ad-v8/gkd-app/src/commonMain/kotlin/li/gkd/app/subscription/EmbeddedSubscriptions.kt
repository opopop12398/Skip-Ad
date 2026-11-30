package li.gkd.app.subscription

/**
 * Bundled community subscriptions. Seeded into local storage on first launch (content read from
 * packaged assets) and afterwards kept current by the regular subscription update machinery.
 *
 * Selection: the three most starred gkd subscription sources that are still actively maintained
 * (checked 2026-11): Lin-arm/GKD_subscription 7.6k stars (daily updates), aoguai/subscription
 * 1.1k stars, ganlinte/GKD-subscription 0.9k stars.
 *
 * 2026-11-30 通道修正（12 小时日志反馈专项：订阅更新失败 SubscriptionUpdateUrlRequestFailed
 * 跨 7+ 设备复现，全部为中国大陆机型；境外实测三通道全部 200 OK）：
 *   · id=667 旧通道 gkd-subscription-667.pages.dev —— Cloudflare Pages 大陆多数运营商
 *     不可达；切 gcore.jsdelivr.net（jsDelivr 大陆优化接入点，本应用 latest.json 备用链
 *     同源，内容与上游 GitHub dist 一致——切换日版本 648 落后 pages.dev 649 一版，
 *     可达性换实时性，作者 push 后即同步）
 *   · id=86 旧通道 cdn.jsdelivr.net —— 大陆间歇污染；切 gcore.jsdelivr.net（与 cdn
 *     字节级一致，sha256 f6151dd6… 双通道实测相同）
 *   · id=233 保持 registry.npmmirror.com（阿里 CDN，大陆原生可达——12 小时日志中
 *     该通道零失败，即本修正的选型依据）
 */
object EmbeddedSubscriptions {
    data class Seed(
        val id: Long,
        val updateUrl: String,
        /** 本应用历史版本曾种入的 updateUrl 精确集合（迁移裁决用；用户自定义 URL 永不触碰） */
        val legacyUpdateUrls: Set<String> = emptySet(),
    )

    val seeds =
        listOf(
            Seed(
                id = 667L,
                updateUrl =
                    "https://gcore.jsdelivr.net/gh/Lin-arm/GKD_subscription@main/dist/gkd.json5",
                legacyUpdateUrls =
                    setOf(
                        // v8.0.5 – v8.1.3 种子通道（Cloudflare Pages，大陆多数运营商不可达）
                        "https://gkd-subscription-667.pages.dev/gkd.json5",
                    ),
            ),
            Seed(
                id = 86L,
                updateUrl =
                    "https://gcore.jsdelivr.net/gh/aoguai/subscription@custom/dist/aoguai_gkd.json5",
                legacyUpdateUrls =
                    setOf(
                        // v8.0.5 – V8.1.3 种子通道（cdn.jsdelivr.net，大陆间歇污染）
                        "https://cdn.jsdelivr.net/gh/aoguai/subscription@custom/dist/aoguai_gkd.json5",
                    ),
            ),
            Seed(
                id = 233L,
                updateUrl =
                    "https://registry.npmmirror.com/@ganlinte/gkd-subscription/latest/files/dist/ganlin_gkd.json5",
            ),
        )

    val ids: Set<Long> = seeds.mapTo(mutableSetOf()) { it.id }

    /**
     * 存量种子行 updateUrl 迁移裁决（纯函数，可单测）：
     * 仅当现行 URL 精确命中本应用历史种子 URL 时返回新通道 URL；
     * 用户自定义 URL / 已是最新 URL / 空值一律返回 null（不动）。
     */
    fun migratedUpdateUrl(
        seed: Seed,
        currentUrl: String?,
    ): String? {
        if (currentUrl == null || currentUrl == seed.updateUrl) return null
        return if (currentUrl in seed.legacyUpdateUrls) seed.updateUrl else null
    }
}
