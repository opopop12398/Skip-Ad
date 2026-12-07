package li.gkd.app.settings

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class AppScopePolicyTest {
    @Test
    fun partialCloseStillBlocksMatchingInBothEngineModes() {
        for (mode in AutomatorMode.entries) {
            val settings =
                SettingsStore(
                    automatorMode = mode.value,
                    enableBlockA11yAppList = true,
                    blockA11yAppListFollowMatch = false,
                )
            val match = setOf("blocked.match")
            val a11y = setOf("blocked.partial")
            assertTrue(AppScopePolicy.blocksMatch(settings, match, a11y, "blocked.partial"))
            assertFalse(
                AppScopePolicy.blocksMatch(
                    settings.copy(enableBlockA11yAppList = false),
                    match,
                    a11y,
                    "blocked.partial",
                ),
            )
            assertTrue(AppScopePolicy.blocksMatch(settings, match, a11y, "blocked.match"))
        }
    }

    @Test
    fun matchingHonorsIndependentAndFollowedAccessibilityBlocks() {
        val settings =
            SettingsStore(enableBlockA11yAppList = true, blockA11yAppListFollowMatch = false)
        val match = setOf("blocked.match")
        val a11y = setOf("blocked.a11y")
        assertTrue(AppScopePolicy.blocksMatch(settings, match, a11y, "blocked.match"))
        assertTrue(AppScopePolicy.blocksMatch(settings, match, a11y, "blocked.a11y"))
        assertFalse(AppScopePolicy.blocksMatch(settings, match, a11y, "allowed"))
        assertFalse(
            AppScopePolicy.blocksMatch(
                settings.copy(blockA11yAppListFollowMatch = true),
                match,
                a11y,
                "blocked.a11y",
            ),
        )
        assertFalse(
            AppScopePolicy.blocksMatch(
                settings.copy(enableBlockA11yAppList = false),
                match,
                a11y,
                "blocked.a11y",
            ),
        )
        assertTrue(
            AppScopePolicy.blocksMatch(
                settings.copy(enableBlockA11yAppList = false),
                match,
                a11y,
                "blocked.match",
            ),
        )
    }

    // ══ v2.1.19 仅名单内生效模式（反馈 #2242「有广告的软件很少，只想针对特定
    // 软件跳过广告，其他软件忽略」）：名单语义反转——名单内放行匹配，名单外
    // 一律拦截（consumeEvent 闸早退，零树读零评估）。══
    @Test
    fun allowModeInvertsListSemantics() {
        val settings = SettingsStore(matchAllowMode = true)
        val list = setOf("app.ad")
        // 名单内应用放行匹配
        assertFalse(AppScopePolicy.blocksMatch(settings, list, emptySet(), "app.ad"))
        // 名单外一律拦截（不在名单 = 不参与匹配——功耗闸核心语义）
        assertTrue(AppScopePolicy.blocksMatch(settings, list, emptySet(), "app.clean"))
        assertTrue(AppScopePolicy.blocksMatch(settings, emptySet(), emptySet(), "app.any"))
    }

    @Test
    fun allowModeStillHonorsExplicitA11yBlocks() {
        // a11y 显式拦截名单叠加生效（局部关闭功能优先级最高）；
        // 「跟随匹配名单」在反转语义下无从跟随，只认显式名单。
        val settings =
            SettingsStore(
                matchAllowMode = true,
                enableBlockA11yAppList = true,
                blockA11yAppListFollowMatch = false,
            )
        val list = setOf("app.ad")
        val a11y = setOf("app.ad")
        // 名单内但被 a11y 显式拦截 → 仍拦截
        assertTrue(AppScopePolicy.blocksMatch(settings, list, a11y, "app.ad"))
        // a11y 拦截名单关闭 → 放行
        assertFalse(
            AppScopePolicy.blocksMatch(
                settings.copy(enableBlockA11yAppList = false),
                list,
                a11y,
                "app.ad",
            ),
        )
        // 名单外（无论 a11y 名单）→ 拦截
        assertTrue(AppScopePolicy.blocksMatch(settings, list, a11y, "app.clean"))
    }

    @Test
    fun allowModeDisablesA11yFollowOfMatchList() {
        // 反转语义下「跟随匹配名单」无从跟随（同一份名单不可能既放行匹配
        // 又被无障碍服务暂停）——只认显式 a11y 名单，防名单内应用（恰是
        // 要匹配的）被局部关闭。
        val followSettings = SettingsStore(blockA11yAppListFollowMatch = true)
        val match = setOf("app.ad")
        val a11y = setOf("app.partial")
        // 默认模式：跟随 → 匹配名单即 a11y 暂停名单（既有行为不变）
        assertEquals(match, AppScopePolicy.blockedA11y(followSettings, match, a11y))
        // 仅名单内生效模式：不跟随 → 只认显式名单
        val allowSettings = followSettings.copy(matchAllowMode = true)
        assertEquals(a11y, AppScopePolicy.blockedA11y(allowSettings, match, a11y))
    }
}
