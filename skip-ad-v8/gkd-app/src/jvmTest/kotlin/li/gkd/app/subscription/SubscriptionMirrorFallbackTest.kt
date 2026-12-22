package li.gkd.app.subscription

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * v2.1.56 订阅更新镜像回退链契约（#3377 实锤：SubscriptionUpdateUrlRequestFailed
 * 跨设备复现——主通道 gcore.jsdelivr 间歇不可达，订阅停在旧版 = 「规则不更新」）。
 */
class SubscriptionMirrorFallbackTest {
    @Test
    fun currentSeedUrlGetsMirrorChain() {
        val fallbacks = EmbeddedSubscriptions.updateFallbackUrls(
            "https://gcore.jsdelivr.net/gh/Lin-arm/GKD_subscription@main/dist/gkd.json5"
        )
        assertEquals(2, fallbacks.size, "667 现行 URL → cdn + testingcf 两镜像")
        assertTrue(fallbacks.any { it.startsWith("https://cdn.jsdelivr.net/") })
        assertTrue(fallbacks.any { it.startsWith("https://testingcf.jsdelivr.net/") })
    }

    @Test
    fun legacySeedUrlAlsoGetsChain() {
        val fallbacks = EmbeddedSubscriptions.updateFallbackUrls(
            "https://gkd-subscription-667.pages.dev/gkd.json5"
        )
        assertTrue(fallbacks.isNotEmpty(), "历史通道设备（迁移前）也享受回退链")
        assertTrue(fallbacks.any { it.contains("gcore.jsdelivr") })
    }

    @Test
    fun customUrlNeverGetsMirrors() {
        val custom = "https://example.com/my-own-subscription.json5"
        assertTrue(
            EmbeddedSubscriptions.updateFallbackUrls(custom).isEmpty(),
            "用户自定义 URL 永不替换（纪律）",
        )
        assertTrue(EmbeddedSubscriptions.updateFallbackUrls(null).isEmpty())
    }
}
