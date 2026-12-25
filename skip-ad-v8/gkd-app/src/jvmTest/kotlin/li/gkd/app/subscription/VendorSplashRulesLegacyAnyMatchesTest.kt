package li.gkd.app.subscription

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import li.gkd.app.matching.query.matchRuleSelectorsUsing
import li.gkd.db.SubscriptionIds
import li.gkd.selector.NodeAdapter
import li.gkd.selector.Selector
import li.gkd.selector.SelectorCompileResult

/**
 * v2.1.75 六档/八档模板 anyMatches 迁移回归测试。
 *
 * 覆盖：
 * · 旧基线（LEGACY_SPLASH_MATCHES_JSON5，10 款）→ 新版 anyMatches 的纯函数迁移：
 *   10 款全部升级、旧 matches 组被替换、幂等（二次迁移无改动）、
 *   用户改过 desc / 删除组一律不覆盖不重建、新装 anyMatches 订阅无需迁移；
 * · 合成节点实测：荣耀音乐 text-only「跳过」/ desc-only「跳过」命中、长正文不误吃；
 *   今日油价 text「关闭」/ desc「关闭」任一命中；豆瓣 key0 安全面 text/desc 任一命中。
 */
class VendorSplashRulesLegacyAnyMatchesTest {
    private class N(
        val name: String = "View",
        val attrs: Map<String, Any?> = emptyMap(),
        children: List<N> = emptyList(),
    ) {
        var parent: N? = null
        val children: List<N> = children.onEach { it.parent = this }

        fun attr(name: String): Any? =
            when (name) {
                "parent" -> parent
                "childCount" -> children.size
                "index" -> parent?.children?.indexOf(this) ?: 0
                else -> attrs[name]
            }
    }

    private class Adapter(private val root: N) : NodeAdapter<N>() {
        override fun getAttr(target: Any, name: String): Any? = (target as N).attr(name)

        override fun getInvoke(target: Any, name: String, args: List<Any>): Any? =
            when (name) {
                "getChild" -> (target as N).children.getOrNull(args.first() as Int)
                else -> null
            }

        override fun getName(node: N): String? = node.name

        override fun getChildCount(node: N): Int = node.children.size

        override fun getChild(node: N, index: Int): N? = node.children.getOrNull(index)

        override fun getParent(node: N): N? = node.parent

        override fun getNodeKey(node: N): Any = node

        override fun getDescendants(node: N): Sequence<N> {
            val visited = mutableSetOf<N>(node)
            val stack = node.children.toMutableList().asReversed()
            return sequence {
                while (stack.isNotEmpty()) {
                    val top = stack.removeAt(stack.lastIndex)
                    if (!visited.add(top)) continue
                    yield(top)
                    top.children.asReversed().forEach { stack.add(it) }
                }
            }
        }
    }

    private fun compile(selector: String): Selector =
        when (val result = Selector.compile(selector)) {
            is SelectorCompileResult.Success -> result.value
            is SelectorCompileResult.Failure ->
                error("选择器编译失败: $selector\n${result.error.message}")
        }

    private fun matchRule(rule: RawSubscription.RawRuleProps, root: N): N? =
        matchRuleSelectorsUsing(
            matchRoot = false,
            anyMatches = rule.anyMatches.orEmpty().map(::compile),
            matches = rule.matches.orEmpty().map(::compile),
            excludeMatches = rule.excludeMatches.orEmpty().map(::compile),
            excludeAllMatches = rule.excludeAllMatches.orEmpty().map(::compile),
            node = root,
            root = { root },
            query = { target, selector, _, _ -> Adapter(root).querySelector(target, selector) },
            explain = null,
        )

    private fun leaf(
        name: String = "TextView",
        text: String? = null,
        desc: String? = null,
        visible: Boolean = true,
        clickable: Boolean = true,
    ): N = N(
        name = name,
        attrs = mapOf(
            "text" to text,
            "desc" to desc,
            "visibleToUser" to visible,
            "clickable" to clickable,
            "width" to 120,
            "height" to 60,
        ),
    )

    private fun tree(vararg children: N): N = N(name = "FrameLayout", children = children.toList())

    private val targetApps: Map<String, RawSubscription.RawApp> =
        VendorSplashRules.APPS_JSON5.mapNotNull { VendorSplashRules.parseApp(it) }.associateBy { it.id }

    private fun legacySubscription(): RawSubscription {
        var sub = RawSubscription(id = SubscriptionIds.LOCAL, name = "本地订阅", version = 0)
        for (source in VendorSplashRules.LEGACY_SPLASH_MATCHES_JSON5) {
            val app = assertNotNull(VendorSplashRules.parseApp(source))
            sub = sub.editResult { mergeApp(app) }
                .let { (it as SubscriptionEditResult.Success).value }
        }
        return sub
    }

    @Test
    fun legacyTenRulesMigrateToAnyMatchesIdempotently() {
        val legacy = legacySubscription()
        assertEquals(10, legacy.apps.size, "基线 10 款")
        for (app in legacy.apps) {
            val rule = app.groups.single().rules.first()
            assertTrue(!rule.matches.isNullOrEmpty() && rule.anyMatches == null, "旧基线应是 matches 多档：${app.id}")
        }

        val (upgraded, next) = VendorSplashRules.migrateSplashMatchesToAnyMatchesIn(legacy)
        assertEquals(
            setOf(
                "com.hihonor.cloudmusic", "com.hihonor.youku.video", "com.hihonor.health",
                "cn.longniu.pages", "com.chuange.youjia", "com.yxl.medicinemanager",
                "com.douban.frodo", "com.eg.android.AlipayGphone", "cn.com.yunma.school.app",
                "com.ximalaya.ting.android",
            ),
            upgraded.toSet(),
            "10 款旧基线全部升级",
        )
        val migrated = assertNotNull(next)
        for (appId in upgraded) {
            val app = migrated.apps.single { it.id == appId }
            val rule0 = app.groups.single().rules.first { it.key == null || it.key == 0 }
            assertTrue(rule0.matches.isNullOrEmpty(), "$appId 旧 matches 必须清空")
            assertTrue(!rule0.anyMatches.isNullOrEmpty(), "$appId 必须落入 anyMatches")
            assertEquals(
                targetApps.getValue(appId).groups.single().rules.first { it.key == null || it.key == 0 }.anyMatches,
                rule0.anyMatches,
                "$appId anyMatches 与 APPS_JSON5 目标一致",
            )
        }
        // 豆瓣 key1/key2 保持单选择器 matches 原样
        val doubanRules = migrated.apps.single { it.id == "com.douban.frodo" }.groups.single().rules
        assertEquals(3, doubanRules.size)
        assertTrue(doubanRules.single { it.key == 1 }.matches?.single()?.startsWith("@[clickable=true] >2") == true)
        assertTrue(doubanRules.single { it.key == 2 }.matches?.single()?.contains("扭动手机") == true)

        // 幂等：已是 anyMatches 的订阅不再迁移
        val (again, nextAgain) = VendorSplashRules.migrateSplashMatchesToAnyMatchesIn(migrated)
        assertTrue(again.isEmpty(), "已是 anyMatches 不再迁移")
        assertNull(nextAgain, "无改动不产生新订阅")
    }

    @Test
    fun migrationRespectsUserEditedAndDeletedGroups() {
        val legacy = legacySubscription()
        val editedAndDeleted = legacy.editResult {
            // 用户改了今日油价 desc（视为已自行处置）→ 不覆盖
            val app1 = legacy.apps.single { it.id == "com.chuange.youjia" }
            val g1 = app1.groups.single()
            replaceAppGroup(app1, g1.key, g1, g1.copy(desc = "用户自定义说明"))
            // 用户删除荣耀音乐组 → 不重建
            removeAppGroups("com.hihonor.cloudmusic") { it.name == "开屏广告" }
            SubscriptionEditResult.Success(Unit)
        }.let { (it as SubscriptionEditResult.Success).value }

        val (upgraded, next) = VendorSplashRules.migrateSplashMatchesToAnyMatchesIn(editedAndDeleted)
        assertEquals(8, upgraded.size, "仅其余 8 款升级")
        assertTrue("com.chuange.youjia" !in upgraded, "用户改过的组不覆盖")
        assertTrue("com.hihonor.cloudmusic" !in upgraded, "用户删除的组不重建")
        val migrated = assertNotNull(next)
        val editedGroup = migrated.apps.single { it.id == "com.chuange.youjia" }.groups.single()
        assertEquals("用户自定义说明", editedGroup.desc, "用户改动保留")
        assertTrue(editedGroup.rules.single().anyMatches == null, "用户改动组保持旧内容")
        val deletedApp = migrated.apps.find { it.id == "com.hihonor.cloudmusic" }
        assertTrue(deletedApp == null || deletedApp.groups.isEmpty(), "删除的应用组不重建")
    }

    @Test
    fun freshAnyMatchesSubscriptionNeedsNoMigration() {
        var fresh = RawSubscription(id = SubscriptionIds.LOCAL, name = "本地订阅", version = 0)
        for (source in VendorSplashRules.APPS_JSON5) {
            val app = assertNotNull(VendorSplashRules.parseApp(source))
            fresh = fresh.editResult { mergeApp(app) }.let { (it as SubscriptionEditResult.Success).value }
        }
        val (upgraded, next) = VendorSplashRules.migrateSplashMatchesToAnyMatchesIn(fresh)
        assertTrue(upgraded.isEmpty(), "全新安装 anyMatches 订阅无需迁移")
        assertNull(next)
    }

    @Test
    fun sixTierAnyMatchesHitTextOnlyDescOnlyAndRespectLengthGate() {
        // 荣耀音乐：3 档 anyMatches
        val honor = targetApps.getValue("com.hihonor.cloudmusic").groups.single().rules.single()
        assertTrue(honor.matches.isNullOrEmpty(), "荣耀音乐不得再使用 matches 多档")
        assertNotNull(
            matchRule(honor, tree(leaf(text = "跳过", desc = null))),
            "text-only「跳过」必须命中（旧 matches AND 在此失配）",
        )
        assertNotNull(
            matchRule(honor, tree(leaf(name = "View", text = null, desc = "跳过"))),
            "desc-only「跳过」必须命中",
        )
        assertNull(
            matchRule(honor, tree(leaf(text = "点击这里可以跳过全部内容"))),
            "长度 >=10 的正文不得被跳过档误吃",
        )

        // 今日油价：6 档 anyMatches（含裸「关闭」显式档）
        val youjia = targetApps.getValue("com.chuange.youjia").groups.single().rules.single()
        assertTrue(youjia.matches.isNullOrEmpty())
        assertNotNull(matchRule(youjia, tree(leaf(text = "跳过 3"))), "跳过 3 命中")
        assertNotNull(matchRule(youjia, tree(leaf(text = "关闭", desc = null))), "text 关闭全等档命中")
        assertNotNull(matchRule(youjia, tree(leaf(name = "View", text = null, desc = "关闭"))), "desc*关闭（长度<6）命中")
        assertNull(matchRule(youjia, tree(leaf(text = "关闭广告详情页说明文字"))), "精确「关闭」档不吃长句")

        // 豆瓣 key0 安全面：8 档 anyMatches
        val douban = targetApps.getValue("com.douban.frodo").groups.single()
        val safeRule = douban.rules.single { it.key == 0 }
        assertTrue(safeRule.matches.isNullOrEmpty())
        assertEquals(8, safeRule.anyMatches?.size)
        assertNotNull(matchRule(safeRule, tree(leaf(text = "跳过"))), "豆瓣安全面 text-only「跳过」命中")
        assertNotNull(matchRule(safeRule, tree(leaf(name = "View", text = null, desc = "跳过 3"))), "豆瓣安全面 desc-only 命中")
    }
}
