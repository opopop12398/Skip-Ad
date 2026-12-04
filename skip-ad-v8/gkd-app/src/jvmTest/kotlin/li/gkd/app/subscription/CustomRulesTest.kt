package li.gkd.app.subscription

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import li.gkd.db.SubscriptionIds

/**
 * v2.1.3 用户自定义规则测试（反馈 #2148「希望增加自定义规则入口」）。
 *
 * 契约（CustomRules 头注释）：
 *   · validate：按钮文字必填≤30、包名形如 com.xx、前置/备注限长、控制字符拒绝
 *   · 选择器转义：用户文字含引号/反斜杠时选择器仍合法（group.valid == true）
 *   · 结构：前置文字 = preKeys 前置规则（action none，绝不点击）；
 *     完全一致 = text 精确等值（「允许」≠「不允许」）；包含 = text*；
 *     保险丝 = 组级 actionCd 2000 / actionMaximum 6 / fastQuery
 *   · 包名留空 = 全局组（matchAnyApp）；包名指定 = 应用组
 *   · 同名避让：`自定义·x` → `自定义·x 2`（组名作用域内唯一）
 *   · 合入/删除走标准编辑器链（组键规范化 / removeAppIfEmpty 语义）
 */
class CustomRulesTest {
    private fun spec(
        remark: String = "",
        appId: String = "",
        preText: String = "",
        buttonText: String = "允许",
        exactMatch: Boolean = true,
    ) = CustomRules.Spec(remark, appId, preText, buttonText, exactMatch)

    /* ───────── validate ───────── */

    @Test
    fun validateAcceptsCanonicalSpec() {
        assertNull(
            CustomRules.validate(
                spec(remark = "微信外链", appId = "com.tencent.mm", preText = "即将离开微信", buttonText = "允许"),
            ),
        )
        assertNull(CustomRules.validate(spec(buttonText = "跳过广告 5")))
        assertNull(CustomRules.validate(spec(buttonText = "允许", exactMatch = false)))
    }

    @Test
    fun validateRejectsBadInput() {
        assertTrue(CustomRules.validate(spec(buttonText = ""))!!.contains("按钮文字"))
        assertTrue(CustomRules.validate(spec(buttonText = "a".repeat(31)))!!.contains("30"))
        assertTrue(CustomRules.validate(spec(preText = "b".repeat(31)))!!.contains("30"))
        assertTrue(CustomRules.validate(spec(remark = "c".repeat(21)))!!.contains("20"))
        assertTrue(CustomRules.validate(spec(appId = "不是包名"))!!.contains("包名"))
        assertTrue(CustomRules.validate(spec(appId = "com.tencent.mm")) == null)
        assertTrue(CustomRules.validate(spec(buttonText = "带\n换行"))!!.contains("控制字符"))
    }

    @Test
    fun parseSpecRoundTripsPayload() {
        val payload = """{"remark":"外链","appId":"com.tencent.mm","preText":"即将离开微信","buttonText":"允许","exactMatch":false}"""
        val parsed = CustomRules.parseSpec(payload)!!
        assertEquals("外链", parsed.remark)
        assertEquals("com.tencent.mm", parsed.appId)
        assertEquals("即将离开微信", parsed.preText)
        assertEquals("允许", parsed.buttonText)
        assertEquals(false, parsed.exactMatch)
        // 未知字段容错（H5 前向兼容）
        assertEquals("允许", CustomRules.parseSpec("""{"buttonText":"允许","futureField":1}""")!!.buttonText)
        // 坏载荷 → null（桥侧转「表单内容解析失败」）
        assertEquals(null, CustomRules.parseSpec("not-json"))
    }

    /* ───────── 选择器构造与转义 ───────── */

    @Test
    fun buttonSelectorExactVsContains() {
        assertEquals("""[text="允许"][visibleToUser=true]""", CustomRules.buttonSelector("允许", exact = true))
        assertEquals("""[text*="允许"][visibleToUser=true]""", CustomRules.buttonSelector("允许", exact = false))
    }

    @Test
    fun selectorLiteralEscapesQuotesAndBackslashes() {
        assertEquals("\"允许\"", CustomRules.selectorLiteral("允许"))
        assertEquals("\"说\\\"是\\\"的\"", CustomRules.selectorLiteral("说\"是\"的"))
        assertEquals("\"C:\\\\Path\"", CustomRules.selectorLiteral("C:\\Path"))
        // 控制字符走 \u 转义（选择器字符串字面量语法禁止裸控制字符）
        assertEquals("\"a\\u0009b\"", CustomRules.selectorLiteral("a\tb"))
    }

    @Test
    fun builtGroupsCompileThroughRealSelectorEngine() {
        // 含引号/反斜杠的极端文字也必须通过真实选择器编译（group.valid）
        val tricky = spec(buttonText = "说\"是\"的", preText = "C:\\Path 提示")
        assertTrue(
            CustomRules.buildApp(tricky, CustomRules.GROUP_PREFIX + "棘手").groups.single().valid,
            "应用组选择器必须可编译",
        )
        assertTrue(
            CustomRules.buildGlobalGroup(tricky, CustomRules.GROUP_PREFIX + "棘手").valid,
            "全局组选择器必须可编译",
        )
    }

    /* ───────── 结构契约 ───────── */

    @Test
    fun appGroupStructureWithoutPreText() {
        val group = CustomRules.buildApp(spec(buttonText = "我知道了"), CustomRules.GROUP_PREFIX + "x").groups.single()
        assertEquals(1, group.rules.size, "无前置 → 单规则")
        val rule = group.rules.single()
        assertEquals(0, rule.key)
        assertEquals(null, rule.action, "默认动作 = click（智能：可点则点节点，不可点坐标兜底）")
        assertEquals(listOf("""[text="我知道了"][visibleToUser=true]"""), rule.matches)
        assertEquals(null, rule.preKeys)
        // 保险丝（组级，规则级继承）
        assertEquals(CustomRules.GROUP_ACTION_CD, group.actionCd)
        assertEquals(CustomRules.GROUP_ACTION_MAXIMUM, group.actionMaximum)
        assertEquals(true, group.fastQuery)
        assertEquals(true, group.enable)
    }

    @Test
    fun appGroupStructureWithPreText() {
        val group =
            CustomRules
                .buildApp(spec(preText = "即将离开微信", buttonText = "允许"), CustomRules.GROUP_PREFIX + "x")
                .groups
                .single()
        assertEquals(2, group.rules.size, "前置文字 → 前置 + 点击两规则")
        val pre = group.rules.first { it.key == 0 }
        val click = group.rules.first { it.key == 1 }
        assertEquals("none", pre.action, "前置规则绝不点击")
        assertEquals(listOf("""[text*="即将离开微信"][visibleToUser=true]"""), pre.matches, "前置用包含匹配")
        assertEquals(listOf(0), click.preKeys, "点击规则挂前置")
        assertEquals("""[text="允许"][visibleToUser=true]""", click.matches!!.single())
        assertEquals(null, click.action)
    }

    @Test
    fun containsMatchIsUsedWhenExactDisabled() {
        val group =
            CustomRules
                .buildApp(spec(buttonText = "允许（3s）", exactMatch = false), CustomRules.GROUP_PREFIX + "x")
                .groups
                .single()
        assertEquals("""[text*="允许（3s）"][visibleToUser=true]""", group.rules.single().matches!!.single())
    }

    @Test
    fun globalGroupMatchesAnyAppAndCarriesSameRules() {
        val group = CustomRules.buildGlobalGroup(spec(buttonText = "允许"), CustomRules.GROUP_PREFIX + "x")
        assertEquals(true, group.matchAnyApp, "包名留空 = 全局组对所有应用生效")
        assertEquals(CustomRules.GROUP_ACTION_CD, group.actionCd)
        assertEquals(CustomRules.GROUP_ACTION_MAXIMUM, group.actionMaximum)
        assertEquals(true, group.fastQuery)
        assertEquals(1, group.rules.size)
        assertEquals("""[text="允许"][visibleToUser=true]""", group.rules.single().matches!!.single())
    }

    /* ───────── 名称与 desc 载荷 ───────── */

    @Test
    fun displayNameFallsBackToButtonText() {
        assertEquals("微信外链", CustomRules.displayName(spec(remark = "微信外链")))
        val fallback = CustomRules.displayName(spec(buttonText = "允许打开"))
        assertTrue(fallback.contains("允许"), "留空备注时用按钮文字生成: $fallback")
    }

    @Test
    fun uniqueGroupNameAvoidsCollisions() {
        val existing = listOf(CustomRules.GROUP_PREFIX + "同一备注", "开屏广告")
        assertEquals(CustomRules.GROUP_PREFIX + "另一备注", CustomRules.uniqueGroupName(existing, "另一备注"))
        assertEquals(
            CustomRules.GROUP_PREFIX + "同一备注 2",
            CustomRules.uniqueGroupName(existing, "同一备注"),
        )
        assertEquals(
            CustomRules.GROUP_PREFIX + "同一备注 3",
            CustomRules.uniqueGroupName(existing + (CustomRules.GROUP_PREFIX + "同一备注 2"), "同一备注"),
        )
    }

    @Test
    fun specDescCarriesFormFieldsAsCompactJson() {
        val desc = CustomRules.specDesc(spec(remark = "外链", preText = "即将离开微信", buttonText = "允许", exactMatch = false))
        val obj = Json.parseToJsonElement(desc).jsonObject
        assertEquals(1, obj["v"]!!.jsonPrimitive.content.toInt())
        assertEquals("外链", obj["remark"]!!.jsonPrimitive.content)
        assertEquals("即将离开微信", obj["pre"]!!.jsonPrimitive.content)
        assertEquals("允许", obj["btn"]!!.jsonPrimitive.content)
        assertEquals(false, obj["exact"]!!.jsonPrimitive.content.toBoolean())
    }

    /* ───────── 编辑器链路（合入/删除——标准校验与键规范化）───────── */

    @Test
    fun mergeIntoEmptyLocalSubscriptionAddsAppGroupWithNormalizedKey() {
        var current: RawSubscription = RawSubscription(id = SubscriptionIds.LOCAL, name = "本地订阅", version = 0)
        // 既有键 0 在场（如厂商官方补充规则）→ 自定义组键规范化让位
        current =
            current.edit {
                update {
                    copy(
                        apps =
                            listOf(
                                RawSubscription.RawApp(
                                    id = "com.hihonor.health",
                                    name = null,
                                    groups =
                                        listOf(
                                            RawSubscription.RawAppGroup(
                                                key = 0,
                                                name = "开屏广告",
                                                desc = null,
                                                enable = null,
                                                scopeKeys = null,
                                                actionCdKey = null,
                                                actionMaximumKey = null,
                                                actionCd = null,
                                                actionDelay = null,
                                                fastQuery = null,
                                                matchRoot = null,
                                                actionMaximum = null,
                                                priorityTime = null,
                                                priorityActionMaximum = null,
                                                order = null,
                                                forcedTime = null,
                                                matchDelay = null,
                                                matchTime = null,
                                                resetMatch = null,
                                                snapshotUrls = null,
                                                excludeSnapshotUrls = null,
                                                exampleUrls = null,
                                                activityIds = null,
                                                excludeActivityIds = null,
                                                rules = emptyList(),
                                                versionCode = null,
                                                versionName = null,
                                                ignoreGlobalGroupMatch = null,
                                            ),
                                        ),
                                ),
                            ),
                    )
                }
            }
        val name = CustomRules.uniqueGroupName(current.getApp("com.hihonor.health").groups.map { it.name }, "运动健康开屏")
        val app = CustomRules.buildApp(spec(appId = "com.hihonor.health", buttonText = "跳过"), name)
        val result = current.editResult { mergeApp(app) }
        assertIs<SubscriptionEditResult.Success<RawSubscription>>(result, "合入必须成功")
        val merged = result.value
        val target = merged.apps.first { it.id == "com.hihonor.health" }
        assertEquals(2, target.groups.size)
        val custom = target.groups.first { it.name == name }
        assertEquals(1, custom.key, "既有键 0 在场 → 规范化分配新键 1")
        assertTrue(custom.valid)
        // 删除走 removeAppGroups（removeAppIfEmpty=false：厂商组仍在，应用保留）
        val afterRemove =
            merged.editResult {
                val removed = removeAppGroups("com.hihonor.health") { it.key == custom.key && it.name.startsWith(CustomRules.GROUP_PREFIX) }
                if (removed.isEmpty()) {
                    SubscriptionEditResult.Rejected(SubscriptionFailureReason.RuleMissing)
                } else {
                    SubscriptionEditResult.Success(true)
                }
            }
        assertIs<SubscriptionEditResult.Success<RawSubscription>>(afterRemove)
        assertEquals(1, afterRemove.value.apps.first { it.id == "com.hihonor.health" }.groups.size, "只删自定义组，官方组保留")
    }

    @Test
    fun removeLastCustomGroupRemovesEmptyApp() {
        var current: RawSubscription = RawSubscription(id = SubscriptionIds.LOCAL, name = "本地订阅", version = 0)
        val name = CustomRules.uniqueGroupName(emptyList(), "独占应用")
        current =
            assertIs<SubscriptionEditResult.Success<RawSubscription>>(
                current.editResult { mergeApp(CustomRules.buildApp(spec(appId = "com.example.app", buttonText = "允许"), name)) },
            ).value
        assertEquals(1, current.apps.size)
        val afterRemove =
            current.editResult {
                val removed =
                    removeAppGroups("com.example.app", removeAppIfEmpty = true) {
                        it.name.startsWith(CustomRules.GROUP_PREFIX)
                    }
                if (removed.isEmpty()) {
                    SubscriptionEditResult.Rejected(SubscriptionFailureReason.RuleMissing)
                } else {
                    SubscriptionEditResult.Success(true)
                }
            }
        assertIs<SubscriptionEditResult.Success<RawSubscription>>(afterRemove)
        assertTrue(afterRemove.value.apps.isEmpty(), "组删空后应用行一并清理")
    }

    @Test
    fun globalGroupAppendsAndRemovesThroughEditor() {
        var current: RawSubscription = RawSubscription(id = SubscriptionIds.LOCAL, name = "本地订阅", version = 0)
        val name = CustomRules.uniqueGroupName(current.globalGroups.map { it.name }, "全局允许")
        val group = CustomRules.buildGlobalGroup(spec(buttonText = "允许"), name)
        current = assertIs<SubscriptionEditResult.Success<RawSubscription>>(current.editResult { appendGlobalGroup(group) }).value
        assertEquals(1, current.globalGroups.size)
        assertTrue(current.globalGroups.single().valid)
        assertEquals(name, current.globalGroups.single().name)
        val afterRemove =
            current.editResult {
                val removed = removeGlobalGroups { it.name.startsWith(CustomRules.GROUP_PREFIX) }
                if (removed.isEmpty()) {
                    SubscriptionEditResult.Rejected(SubscriptionFailureReason.RuleMissing)
                } else {
                    SubscriptionEditResult.Success(true)
                }
            }
        assertIs<SubscriptionEditResult.Success<RawSubscription>>(afterRemove)
        assertTrue(afterRemove.value.globalGroups.isEmpty())
    }

    @Test
    fun duplicateGroupNameIsRejectedSoUniqueNamingMatters() {
        // 直接同名合入会被编辑器拒绝（RuleNameDuplicate）——add() 先 uniqueGroupName 避让
        var current: RawSubscription = RawSubscription(id = SubscriptionIds.LOCAL, name = "本地订阅", version = 0)
        current =
            assertIs<SubscriptionEditResult.Success<RawSubscription>>(
                current.editResult {
                    mergeApp(CustomRules.buildApp(spec(appId = "com.example.app", remark = "同名", buttonText = "允许"), CustomRules.GROUP_PREFIX + "同名"))
                },
            ).value
        val dup =
            current.editResult {
                mergeApp(CustomRules.buildApp(spec(appId = "com.example.app", remark = "同名", buttonText = "确定"), CustomRules.GROUP_PREFIX + "同名"))
            }
        assertIs<SubscriptionEditResult.Rejected>(dup, "同名组必须被拒绝而非覆盖")
        assertEquals(SubscriptionFailureReason.RuleNameDuplicate, dup.reason)
    }
}
