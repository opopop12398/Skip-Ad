package li.gkd.app.subscription

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue
import li.gkd.db.SubscriptionIds

class VendorSplashRulesV14Test {
    private val wechat = "com.tencent.mm"

    @Test
    fun v14WechatMomentsContractMatchesWeChat8081TextAnchors() {
        val app = assertNotNull(VendorSplashRules.parseApp(VendorSplashRules.V14_WECHAT_MOMENTS_JSON5))
        val group = app.groups.single()
        assertEquals("分段广告-朋友圈广告", group.name)
        assertEquals(true, group.enable, "默认开启（v14 延续 v13）")
        assertEquals(6, group.actionMaximum, "同页最多 6 次，防止循环")
        assertTrue(group.activityIds.orEmpty().contains(".ui.widget.dialog.f4"), "关闭原因弹窗容器必须放行")
        val rules = group.rules.associateBy { it.key!! }
        assertEquals(setOf(0, 1, 2, 3, 4), rules.keys)
        assertEquals(
            "[text=\"广告\" || text=\"廣告\" || text=\"Sponsored\"][visibleToUser=true]",
            rules.getValue(0).matches!!.single(),
            "广告入口改为文案直点（不再绑定 LinearLayout[clickable=true] 父容器）",
        )
        assertEquals("clickCenter", rules.getValue(0).action, "文案节点统一中心点击")
        assertEquals("[text=\"关闭该广告\"][visibleToUser=true]", rules.getValue(1).matches!!.single())
        assertEquals("[text=\"直接关闭\"][visibleToUser=true]", rules.getValue(2).matches!!.single())
        assertEquals(listOf(".ui.widget.dialog.f4"), rules.getValue(3).activityIds)
        assertEquals(
            listOf("[text=\"关闭该广告的原因\"][visibleToUser=true]", "[text=\"直接关闭\"][visibleToUser=true]"),
            rules.getValue(3).matches,
            "关闭原因弹窗必须两者同时在场才点，防同名按钮误触",
        )
    }

    @Test
    fun v14UpgradeFromV13AndV6RespectsUserEdits() {
        var sub = RawSubscription(id = SubscriptionIds.LOCAL, name = "本地订阅", version = 0)
        sub = sub.editResult { mergeApp(VendorSplashRules.parseApp(VendorSplashRules.V6_WECHAT_MOMENTS_JSON5)!!) }
            .let { (it as SubscriptionEditResult.Success).value }
        sub = sub.editResult { mergeApp(VendorSplashRules.parseApp(VendorSplashRules.V7_WECHAT_MINIPROGRAM_JSON5)!!) }
            .let { (it as SubscriptionEditResult.Success).value }
        assertEquals(
            VendorSplashRules.WechatMomentsUpgradeOutcome.Upgraded,
            VendorSplashRules.upgradeWechatMomentsToV14In(sub),
            "v6 原样组可升级到 v14",
        )
        // v13 原样组同样可升级（v2.1.74 用户的真实落库态）
        var v13Sub = RawSubscription(id = SubscriptionIds.LOCAL, name = "本地订阅", version = 0)
        v13Sub = v13Sub.editResult { mergeApp(VendorSplashRules.parseApp(VendorSplashRules.V13_WECHAT_MOMENTS_JSON5)!!) }
            .let { (it as SubscriptionEditResult.Success).value }
        assertEquals(
            VendorSplashRules.WechatMomentsUpgradeOutcome.Upgraded,
            VendorSplashRules.upgradeWechatMomentsToV14In(v13Sub),
        )
        // 用户改过（例如手停）→ 不覆盖
        val modified = sub.editResult {
            val app = sub.apps.single { it.id == wechat }
            val g = app.groups.first { it.name == "分段广告-朋友圈广告" }
            replaceAppGroup(app, g.key, g, g.copy(desc = "用户自定义说明"))
        }.let { (it as SubscriptionEditResult.Success).value }
        assertEquals(
            VendorSplashRules.WechatMomentsUpgradeOutcome.GroupsModified,
            VendorSplashRules.upgradeWechatMomentsToV14In(modified),
        )
        // 用户删除 → 不重建
        val deleted = sub.editResult {
            removeAppGroups(wechat) { it.name == "分段广告-朋友圈广告" }
            SubscriptionEditResult.Success(Unit)
        }.let { (it as SubscriptionEditResult.Success).value }
        assertEquals(
            VendorSplashRules.WechatMomentsUpgradeOutcome.GroupsAbsent,
            VendorSplashRules.upgradeWechatMomentsToV14In(deleted),
        )
        assertEquals(
            VendorSplashRules.WechatMomentsUpgradeOutcome.AppAbsent,
            VendorSplashRules.upgradeWechatMomentsToV14In(RawSubscription(id = SubscriptionIds.LOCAL, name = "本地订阅", version = 0)),
        )
    }

    @Test
    fun miniProgramGovernanceDisablesOnlyDuplicateUpstreamGroupsWhenLocalMiniRulesPresent() {
        val local = RawSubscription(id = SubscriptionIds.LOCAL, name = "本地订阅", version = 0).editResult {
            mergeApp(VendorSplashRules.parseApp(VendorSplashRules.WECHAT_MINIPROGRAM_V9_JSON5)!!)
        }.let { (it as SubscriptionEditResult.Success).value }
        val upstream667 = RawSubscription(id = 667L, name = "667", version = 0).editResult {
            mergeApp(
                VendorSplashRules.parseApp(
                    """
                    { id: 'com.tencent.mm', name: '微信', groups: [
                      { key: 10, name: '开屏广告-微信小程序', rules: [{ matches: '[text="跳过"]' }] },
                      { key: 11, name: '功能类-网页版文件传输助手扫码自动授权', rules: [{ matches: '[text="打开"]' }] }
                    ] }
                    """.trimIndent(),
                )!!
            )
        }.let { (it as SubscriptionEditResult.Success).value }
        val upstream777 = RawSubscription(id = 777L, name = "777", version = 0).editResult {
            mergeApp(
                VendorSplashRules.parseApp(
                    """
                    { id: 'com.tencent.mm', name: '微信', groups: [
                      { key: 1, name: '🧩小程序-开屏广告-跳过', rules: [{ matches: '[text="跳过"]' }] },
                      { key: 2, name: '🧩小程序-广告弹窗-x掉', rules: [{ matches: '[text="x"]' }] }
                    ] }
                    """.trimIndent(),
                )!!
            )
        }.let { (it as SubscriptionEditResult.Success).value }
        val snapshot = mapOf(SubscriptionIds.LOCAL to local, 667L to upstream667, 777L to upstream777)
        val writes = VendorSplashRules.wechatMiniProgramGovernanceWrites(snapshot, emptyList())
        assertEquals(
            setOf(667L to "开屏广告-微信小程序", 777L to "🧩小程序-开屏广告-跳过"),
            writes.map { it.subsId to it.groupName }.toSet(),
            "只停用重复的开屏/跳过组，不碰功能类与 x 掉组",
        )
        val existing = writes.map {
            li.gkd.db.SubsAppGroupConfig(
                subsId = it.subsId, appId = it.appId, groupKey = it.groupKey, enable = true,
            )
        }
        assertTrue(
            VendorSplashRules.wechatMiniProgramGovernanceWrites(snapshot, existing).isEmpty(),
            "已有组覆写行（含用户显式开启）一律尊重不重写",
        )
        val localWithoutMini = RawSubscription(id = SubscriptionIds.LOCAL, name = "本地订阅", version = 0)
        assertTrue(
            VendorSplashRules.wechatMiniProgramGovernanceWrites(
                mapOf(SubscriptionIds.LOCAL to localWithoutMini, 667L to upstream667), emptyList(),
            ).isEmpty(),
            "本地没有微信小程序官方组时不停用上游（避免用户失去全部规则）",
        )
    }
}
