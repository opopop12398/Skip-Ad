package li.gkd.app.subscription

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * 内嵌订阅更新通道迁移裁决测试（2026-11-30 12 小时日志反馈专项回归）。
 *
 * 事故背景：v8.0.5 – v8.1.3 种子 updateUrl 指向大陆不可达/间歇污染通道
 * （id=667 gkd-subscription-667.pages.dev = Cloudflare Pages 大陆多数运营商
 * 不可达；id=86 cdn.jsdelivr.net = 大陆间歇污染）。12 小时窗口引擎日志中
 * 订阅更新失败 SubscriptionUpdateUrlRequestFailed 跨 7+ 大陆设备复现
 * （#303 POCO / #309 POCO / #311 meizu / #326 OnePlus / #339 vivo / #342 Xiaomi /
 * #347 nubia），而 id=233（registry.npmmirror.com，阿里 CDN）零失败。
 *
 * 契约：
 *   · 精确命中历史种子 URL → 返回新通道 URL（迁移）
 *   · 用户自定义 URL / 空值 / 已是最新 URL → null（永不触碰）
 *   · 新通道域白名单（gcore.jsdelivr.net / registry.npmmirror.com——12 小时
 *     日志实测零失败的通道族）；旧通道域（pages.dev / cdn.jsdelivr.net）
 *     不得再作为现行 updateUrl
 */
class EmbeddedSubscriptionsTest {
    /* v2.1.59 八源契约：667 保持严格白名单（gcore/npmmirror）；辅助七源
     * 内容离线随包（assets/subscriptions），URL 仅作后续刷新通道——网络
     * 不可达不再致命（内容已在本地），故白名单放宽为 jsDelivr 家 +
     * npmmirror + 777 官方 pages.dev。 */
    private val reachableHosts =
        setOf(
            "gcore.jsdelivr.net",
            "registry.npmmirror.com",
            "fastly.jsdelivr.net",
            "cdn.jsdelivr.net",
            "testingcf.jsdelivr.net",
            "gkd-rules-777.pages.dev",
        )

    private fun hostOf(url: String): String = url.substringAfter("https://").substringBefore('/')

    @Test
    fun legacySeedUrlsMigrateToReachableChannels() {
        for (seed in EmbeddedSubscriptions.seeds) {
            for (legacy in seed.legacyUpdateUrls) {
                val migrated = EmbeddedSubscriptions.migratedUpdateUrl(seed, legacy)
                assertNotNull(migrated, "legacy url of seed ${seed.id} must migrate")
                assertEquals(seed.updateUrl, migrated, "migration target = current seed url")
                assertTrue(
                    hostOf(migrated) in reachableHosts,
                    "migrated url host must be in reachable allowlist: $migrated",
                )
            }
        }
    }

    @Test
    fun everySeedUrlUsesReachableHost() {
        for (seed in EmbeddedSubscriptions.seeds) {
            assertTrue(
                hostOf(seed.updateUrl) in reachableHosts,
                "seed ${seed.id} updateUrl host must be reachable in CN: ${seed.updateUrl}",
            )
            assertFalse(
                seed.updateUrl in seed.legacyUpdateUrls,
                "current url must not be listed as legacy: seed ${seed.id}",
            )
        }
    }

    @Test
    fun userCustomUrlsAreNeverTouched() {
        val custom =
            listOf(
                // 用户自定义镜像 / 自建源 / 官方原始通道的变体——一律不动
                "https://example.com/my-own-gkd.json5",
                "https://gcore.jsdelivr.net/gh/Lin-arm/GKD_subscription@v649/dist/gkd.json5",
                "https://cdn.jsdelivr.net/gh/other/subscription@main/dist/other.json5",
                // 与历史种子同 id 但 URL 有任何差异 = 用户或旧版本改动过的行
                "https://gkd-subscription-667.pages.dev/gkd.json5.bak",
                "http://gkd-subscription-667.pages.dev/gkd.json5",
            )
        for (seed in EmbeddedSubscriptions.seeds) {
            for (url in custom) {
                assertNull(
                    EmbeddedSubscriptions.migratedUpdateUrl(seed, url),
                    "custom url must never be migrated (seed=${seed.id}): $url",
                )
            }
        }
    }

    @Test
    fun currentAndNullUrlsAreNoOps() {
        for (seed in EmbeddedSubscriptions.seeds) {
            assertNull(EmbeddedSubscriptions.migratedUpdateUrl(seed, null), "null url → no-op")
            assertNull(
                EmbeddedSubscriptions.migratedUpdateUrl(seed, seed.updateUrl),
                "already-current url → no-op (idempotent)",
            )
        }
    }

    @Test
    fun seedsKeepStableRemoteIdsAndHttpsOnly() {
        // v8.1.8 择优收敛（用户指令：最多保留两个）：667 Lin-arm（每日迭代主力）+
        // 86 aoguai（快速查询兑底）；233 已移入 removedSeeds。
        // v2.1.14 单源化（用户指令「若 id667 覆盖奥怪则只保留 id667」——实测
        // 82 款中 81 款被覆盖，唯一例外智联招聘已移植官方本地补充）：仅 667。
        assertEquals(
            setOf(667L, 557L, 777L, 1L, 233L, 825L, 666L, 5506L),
            EmbeddedSubscriptions.ids,
            "seed ids are a public contract（v2.1.59 八源：667 主 + 辅助七源离线内置）",
        )
        for (seed in EmbeddedSubscriptions.seeds) {
            assertTrue(seed.id >= 0, "seed id must be remote (>=0): ${seed.id}")
            assertTrue(
                seed.updateUrl.startsWith("https://"),
                "seed urls must be https: ${seed.updateUrl}",
            )
            // 事故回归：667 的 pages.dev 官方通道不得作为现行 URL 回归
            //（大陆不可达——多设备日志实锤）
            assertNotEquals(
                "https://gkd-subscription-667.pages.dev/gkd.json5",
                EmbeddedSubscriptions.seeds.first { it.id == 667L }.updateUrl,
            )
        }
    }

    /** v8.1.8 / v2.1.14 淘汰种子移除裁决：精确命中历史种子 URL 才移除，其余永不动。 */
    @Test
    fun removedSeedDecisions() {
        assertEquals(
            listOf(86L),
            EmbeddedSubscriptions.removedSeeds.map { it.id },
            "移除清单：v2.1.14 单源化移 86（奥怪）；233 已随 v2.1.59 八源指令回归内置",
        )
        // 移除清单与现行种子不得重叠（防自我打架）
        assertTrue(
            EmbeddedSubscriptions.removedSeeds.map { it.id }.toSet()
                .intersect(EmbeddedSubscriptions.ids).isEmpty(),
            "removed seeds must not overlap current seeds",
        )
        for (removed in EmbeddedSubscriptions.removedSeeds) {
            // 历史种子 URL → 移除
            for (url in removed.knownUpdateUrls) {
                assertTrue(
                    EmbeddedSubscriptions.shouldRemoveLegacySeed(removed, url),
                    "known seed url must be removed: $url",
                )
            }
            // 用户自定义 / 空 → 保留
            assertFalse(EmbeddedSubscriptions.shouldRemoveLegacySeed(removed, null), "null → keep")
            assertFalse(
                EmbeddedSubscriptions.shouldRemoveLegacySeed(removed, "https://example.com/custom.json5"),
                "custom url must be kept",
            )
            assertFalse(
                EmbeddedSubscriptions.shouldRemoveLegacySeed(removed, ""),
                "empty url → keep (empty = never seeded by us)",
            )
        }
    }

    /* ───────── v2.1.47（#2913 后续轮）：用户可删除订阅裁决 ───────── */

    @Test
    fun userRemovableSubscriptionDecisions() {
        // 现行种子（667）不可删——产品唯一规则源，误删 = 全部规则清零
        EmbeddedSubscriptions.seeds.forEach { seed ->
            assertFalse(
                EmbeddedSubscriptions.isUserRemovableSubscription(seed.id),
                "current seed ${seed.id} must be protected from user removal",
            )
        }
        // 本地订阅（#−2）与本地 HTTP（#−1）不可删——自定义规则与官方补充规则载体
        assertFalse(EmbeddedSubscriptions.isUserRemovableSubscription(-2L), "local #−2 protected")
        assertFalse(EmbeddedSubscriptions.isUserRemovableSubscription(-1L), "local http #−1 protected")
        // 历史孤儿（86/233——removedSeeds 漏网行）可删——#2913 病灶的自救路径
        EmbeddedSubscriptions.removedSeeds.forEach { removed ->
            assertTrue(
                EmbeddedSubscriptions.isUserRemovableSubscription(removed.id),
                "orphan removed-seed ${removed.id} must be user-removable",
            )
        }
        // 其余任意远端 id 可删（未来孤儿兜底）
        assertTrue(EmbeddedSubscriptions.isUserRemovableSubscription(12345L), "arbitrary remote removable")
    }
}
