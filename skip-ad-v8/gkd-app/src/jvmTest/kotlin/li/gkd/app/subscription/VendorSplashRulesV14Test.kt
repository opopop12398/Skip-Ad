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
    fun v15MomentsPopupWindowAndAdMarkerContract() {
        val app = assertNotNull(VendorSplashRules.parseApp(VendorSplashRules.V15_WECHAT_MOMENTS_JSON5))
        val group = app.groups.single()
        assertEquals("分段广告-朋友圈广告", group.name)
        assertEquals(true, group.enable)
        assertTrue(group.activityIds.isNullOrEmpty(), "组级不写死 Activity——PopupWindow 弹窗仍要能命中关闭规则")
        val rules = group.rules.associateBy { it.key!! }
        assertEquals(setOf(0, 1, 2, 3, 4), rules.keys)
        assertEquals(
            listOf(".plugin.sns.ui.SnsTimeLineUI", ".plugin.sns.ui.improve.ImproveSnsTimelineUI", ".plugin.profile.ui.ContactInfoUI"),
            rules.getValue(0).activityIds,
            "只有广告入口限定朋友圈三页，防其它页面误点",
        )
        assertEquals("clickCenter", rules.getValue(0).action)
        assertTrue(rules.getValue(1).matches!!.single().contains("text*=\"广告\""), "8.0.81 广告标记组合文本兜底")
        assertEquals(null, rules.getValue(2).activityIds, "关闭该广告弹窗不限 Activity（PopupWindow）")
        assertEquals(
            listOf("[text=\"关闭该广告的原因\"][visibleToUser=true]", "[text=\"直接关闭\"][visibleToUser=true]"),
            rules.getValue(3).matches,
            "第二层原因弹窗 AND 双条件，不限 Activity",
        )
        assertEquals(null, rules.getValue(3).activityIds)
    }

    @Test
    fun v15UpgradeAcceptsV14V13V6AndRespectsUserEdits() {
        for (baseline in listOf(
            VendorSplashRules.V6_WECHAT_MOMENTS_JSON5,
            VendorSplashRules.V13_WECHAT_MOMENTS_JSON5,
            VendorSplashRules.V14_WECHAT_MOMENTS_JSON5,
        )) {
            val sub = RawSubscription(id = SubscriptionIds.LOCAL, name = "本地订阅", version = 0)
                .editResult { mergeApp(VendorSplashRules.parseApp(baseline)!!) }
                .let { (it as SubscriptionEditResult.Success).value }
            assertEquals(
                VendorSplashRules.WechatMomentsUpgradeOutcome.Upgraded,
                VendorSplashRules.upgradeWechatMomentsToV15In(sub),
                "存量官方基线应可升级到 v15",
            )
        }
        // 历史存量：v6 组被用户手动开过（enable=true）→ 仍应可升级（v13 精确比对当年漏掉这类设备）
        val v6EnabledBase = RawSubscription(id = SubscriptionIds.LOCAL, name = "本地订阅", version = 0)
            .editResult { mergeApp(VendorSplashRules.parseApp(VendorSplashRules.V6_WECHAT_MOMENTS_JSON5)!!) }
            .let { (it as SubscriptionEditResult.Success).value }
        val v6Enabled = v6EnabledBase.editResult {
            val app = v6EnabledBase.apps.single { it.id == wechat }
            val g = app.groups.first { it.name == "分段广告-朋友圈广告" }
            replaceAppGroup(app, g.key, g, g.copy(enable = true))
        }.let { (it as SubscriptionEditResult.Success).value }
        assertEquals(
            VendorSplashRules.WechatMomentsUpgradeOutcome.Upgraded,
            VendorSplashRules.upgradeWechatMomentsToV15In(v6Enabled),
            "v6 手动开启态（enable=true）也应升级到 v15",
        )
        var modifiedSub = RawSubscription(id = SubscriptionIds.LOCAL, name = "本地订阅", version = 0)
            .editResult { mergeApp(VendorSplashRules.parseApp(VendorSplashRules.V14_WECHAT_MOMENTS_JSON5)!!) }
            .let { (it as SubscriptionEditResult.Success).value }
        modifiedSub = modifiedSub.editResult {
            val app = modifiedSub.apps.single { it.id == wechat }
            val g = app.groups.first { it.name == "分段广告-朋友圈广告" }
            replaceAppGroup(app, g.key, g, g.copy(desc = "用户自定义说明"))
        }.let { (it as SubscriptionEditResult.Success).value }
        assertEquals(
            VendorSplashRules.WechatMomentsUpgradeOutcome.GroupsModified,
            VendorSplashRules.upgradeWechatMomentsToV15In(modifiedSub),
            "用户改动过的组不覆盖",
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
            mergeApp(VendorSplashRules.parseApp(VendorSplashRules.WECHAT_MINIPROGRAM_V10_JSON5)!!)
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
            setOf(667L to "开屏广告-微信小程序"),
            writes.map { it.subsId to it.groupName }.toSet(),
            "只停用 667 系重复的开屏组；777 的「🧩小程序-开屏广告-跳过」是 #3637 中唯一确认成功的干净点击，保留兜底，不碰功能类与 x 掉组",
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

    @Test
    fun v10UpgradeAcceptsV7V9AndRespectsUserEdits() {
        var v7Sub = RawSubscription(id = SubscriptionIds.LOCAL, name = "本地订阅", version = 0)
        v7Sub = v7Sub.editResult { mergeApp(VendorSplashRules.parseApp(VendorSplashRules.V7_WECHAT_MINIPROGRAM_JSON5)!!) }
            .let { (it as SubscriptionEditResult.Success).value }
        assertEquals(
            VendorSplashRules.WechatMiniProgramUpgradeOutcome.Upgraded,
            VendorSplashRules.upgradeWechatMiniProgramToV10In(v7Sub),
            "v7 原样组可升级到 v10",
        )

        var v9Sub = RawSubscription(id = SubscriptionIds.LOCAL, name = "本地订阅", version = 0)
        v9Sub = v9Sub.editResult { mergeApp(VendorSplashRules.parseApp(VendorSplashRules.WECHAT_MINIPROGRAM_V9_JSON5)!!) }
            .let { (it as SubscriptionEditResult.Success).value }
        assertEquals(
            VendorSplashRules.WechatMiniProgramUpgradeOutcome.Upgraded,
            VendorSplashRules.upgradeWechatMiniProgramToV10In(v9Sub),
            "v9 原样组（v2.1.41+ 存量设备）可升级到 v10",
        )

        val alreadyV10 = RawSubscription(id = SubscriptionIds.LOCAL, name = "本地订阅", version = 0)
            .editResult { mergeApp(VendorSplashRules.parseApp(VendorSplashRules.WECHAT_MINIPROGRAM_V10_JSON5)!!) }
            .let { (it as SubscriptionEditResult.Success).value }
        assertEquals(
            VendorSplashRules.WechatMiniProgramUpgradeOutcome.GroupsModified,
            VendorSplashRules.upgradeWechatMiniProgramToV10In(alreadyV10),
            "已是 v10 不再判定升级（幂等）",
        )

        // 只改动一组 → 另一组仍可升级（部分升级，改动组尊重不覆盖）
        val oneModified = v9Sub.editResult {
            val app = v9Sub.apps.single { it.id == wechat }
            val g = app.groups.first { it.name == "全屏广告-小程序插屏广告" }
            replaceAppGroup(app, g.key, g, g.copy(desc = "用户自定义说明"))
        }.let { (it as SubscriptionEditResult.Success).value }
        assertEquals(
            VendorSplashRules.WechatMiniProgramUpgradeOutcome.Upgraded,
            VendorSplashRules.upgradeWechatMiniProgramToV10In(oneModified),
        )

        // 两组都被改动 → GroupsModified
        val bothModified = oneModified.editResult {
            val app = oneModified.apps.single { it.id == wechat }
            val g = app.groups.first { it.name == "全屏广告-小程序激励视频" }
            replaceAppGroup(app, g.key, g, g.copy(desc = "用户自定义说明"))
        }.let { (it as SubscriptionEditResult.Success).value }
        assertEquals(
            VendorSplashRules.WechatMiniProgramUpgradeOutcome.GroupsModified,
            VendorSplashRules.upgradeWechatMiniProgramToV10In(bothModified),
            "用户改动过的组不覆盖",
        )

        // 两组被删除 → GroupsAbsent（不重建）
        val deleted = v9Sub.editResult {
            removeAppGroups(wechat) { it.name == "全屏广告-小程序插屏广告" || it.name == "全屏广告-小程序激励视频" }
            SubscriptionEditResult.Success(Unit)
        }.let { (it as SubscriptionEditResult.Success).value }
        assertEquals(
            VendorSplashRules.WechatMiniProgramUpgradeOutcome.GroupsAbsent,
            VendorSplashRules.upgradeWechatMiniProgramToV10In(deleted),
        )
    }

    @Test
    fun v16MomentsRulesMatchReferenceShapeWithLocalPriority() {
        val app = assertNotNull(VendorSplashRules.parseApp(VendorSplashRules.V16_WECHAT_MOMENTS_JSON5))
        val group = app.groups.single()
        assertEquals("分段广告-朋友圈广告", group.name)
        assertEquals(true, group.enable)
        assertEquals(true, group.ignoreGlobalGroupMatch, "防全局规则抢点（参考实现同款）")
        assertTrue(group.activityIds.isNullOrEmpty(), "组级不写死 Activity（各规则各自限定）")
        val rules = group.rules.associateBy { it.key!! }
        assertEquals(setOf(0, 1, 2, 3), rules.keys, "广告入口 + 关闭该广告 + 直接关闭 + 原因弹窗")
        val snsPages = listOf(".plugin.sns.ui.SnsTimeLineUI", ".plugin.sns.ui.improve.ImproveSnsTimelineUI")
        assertEquals("[text=\"广告\"][visibleToUser=true]", rules.getValue(0).matches!!.single())
        assertEquals(snsPages, rules.getValue(0).activityIds)
        assertEquals("[text=\"关闭该广告\"][visibleToUser=true]", rules.getValue(1).matches!!.single())
        assertEquals(snsPages, rules.getValue(1).activityIds)
        assertEquals("[text=\"直接关闭\"][visibleToUser=true]", rules.getValue(2).matches!!.single())
        assertEquals(snsPages, rules.getValue(2).activityIds, "直接关闭朋友圈两页独立规则（覆盖两步/三步路径）")
        assertEquals(listOf(".ui.widget.dialog.f4"), rules.getValue(3).activityIds)
        assertEquals(
            listOf("[text=\"关闭该广告的原因\"][visibleToUser=true]", "[text=\"直接关闭\"][visibleToUser=true]"),
            rules.getValue(3).matches,
            "原因弹窗双条件同时在场才点",
        )
        assertTrue(rules.values.all { it.order == -1_000_000 }, "全部规则本地优先 order（先于厂商 priorityTime 慢规则）")
        assertTrue(rules.values.none { r -> r.matches.orEmpty().any { it.contains("广告\"][text.length<8") } },
            "不得保留与精确广告规则重叠的短文案兜底（会双击把刚弹出的菜单点掉）")
    }

    @Test
    fun v16UpgradeAcceptsV15AndOlderBaselinesAndRespectsEdits() {
        for (baseline in listOf(
            VendorSplashRules.V6_WECHAT_MOMENTS_JSON5,
            VendorSplashRules.V13_WECHAT_MOMENTS_JSON5,
            VendorSplashRules.V14_WECHAT_MOMENTS_JSON5,
            VendorSplashRules.V15_WECHAT_MOMENTS_JSON5,
        )) {
            val sub = RawSubscription(id = SubscriptionIds.LOCAL, name = "本地订阅", version = 0)
                .editResult { mergeApp(VendorSplashRules.parseApp(baseline)!!) }
                .let { (it as SubscriptionEditResult.Success).value }
            assertEquals(
                VendorSplashRules.WechatMomentsUpgradeOutcome.Upgraded,
                VendorSplashRules.upgradeWechatMomentsToV16In(sub),
                "存量官方基线应可升级到 v16",
            )
        }
        val v15 = RawSubscription(id = SubscriptionIds.LOCAL, name = "本地订阅", version = 0)
            .editResult { mergeApp(VendorSplashRules.parseApp(VendorSplashRules.V15_WECHAT_MOMENTS_JSON5)!!) }
            .let { (it as SubscriptionEditResult.Success).value }
        val modified = v15.editResult {
            val app = v15.apps.single { it.id == wechat }
            val g = app.groups.first { it.name == "分段广告-朋友圈广告" }
            replaceAppGroup(app, g.key, g, g.copy(desc = "用户自定义说明"))
        }.let { (it as SubscriptionEditResult.Success).value }
        assertEquals(
            VendorSplashRules.WechatMomentsUpgradeOutcome.GroupsModified,
            VendorSplashRules.upgradeWechatMomentsToV16In(modified),
            "用户改动过的组不覆盖",
        )
    }

    @Test
    fun v11MiniProgramSpeedupKeepsSkipSelectorsAndAddsLocalPriority() {
        val app = assertNotNull(VendorSplashRules.parseApp(VendorSplashRules.WECHAT_MINIPROGRAM_V11_JSON5))
        assertEquals(2, app.groups.size)
        val interstitial = app.groups.first { it.name == "全屏广告-小程序插屏广告" }
        assertEquals(true, interstitial.ignoreGlobalGroupMatch)
        assertEquals(2, interstitial.actionMaximum)
        val skip = interstitial.rules.first { it.key == 0 }
        assertTrue(skip.matches.isNullOrEmpty(), "跳过档继续使用 anyMatches OR 语义")
        assertTrue(skip.anyMatches.orEmpty().any { it.contains("text*=\"跳过\"") && it.contains("text.length<10") })
        assertEquals(300L, skip.actionCd, "首击失败 300ms 快速重试（组最多 2 次防连点）")
        assertEquals(-1_000_000, skip.order)
        assertEquals(100L, interstitial.rules.first { it.key == 2 }.actionDelay, "GDT X 钮 100ms 延迟保持")
        assertTrue(interstitial.rules.all { it.order == -1_000_000 }, "小程序规则本地优先评估（提速）")

        // v10 原样组可升级到 v11；v11 已是目标 → GroupsModified（幂等不覆盖）
        val v10 = RawSubscription(id = SubscriptionIds.LOCAL, name = "本地订阅", version = 0)
            .editResult { mergeApp(VendorSplashRules.parseApp(VendorSplashRules.WECHAT_MINIPROGRAM_V10_JSON5)!!) }
            .let { (it as SubscriptionEditResult.Success).value }
        assertEquals(
            VendorSplashRules.WechatMiniProgramUpgradeOutcome.Upgraded,
            VendorSplashRules.upgradeWechatMiniProgramToV11In(v10),
            "存量 v10 可升级到提速版 v11",
        )
        val alreadyV11 = RawSubscription(id = SubscriptionIds.LOCAL, name = "本地订阅", version = 0)
            .editResult { mergeApp(VendorSplashRules.parseApp(VendorSplashRules.WECHAT_MINIPROGRAM_V11_JSON5)!!) }
            .let { (it as SubscriptionEditResult.Success).value }
        assertEquals(
            VendorSplashRules.WechatMiniProgramUpgradeOutcome.GroupsModified,
            VendorSplashRules.upgradeWechatMiniProgramToV11In(alreadyV11),
            "已是 v11 不再重复升级",
        )
    }
}
