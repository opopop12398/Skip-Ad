package li.gkd.app.subscription

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue
import li.gkd.db.SubscriptionIds

/**
 * v2.1.4 用户自定义规则测试——GKD 源码路线（用户指令「自定义规则模块的实现
 * 按GKD源码来，不要自己独创」）。
 *
 * 契约（CustomRules 头注释 v2.1.4 表）：
 *   · 解析：H5 提交的组 JSON5 走 SubscriptionInputParser（GKD 解析器——
 *     JSON5 语法 + 选择器编译 + 键填充全链校验），非法输入 → 可读拒绝理由；
 *   · 保险丝：GKD 组级字段默认 2000ms/6，钳制 500ms-60s / 1-50；
 *   · 组名：前缀 + 作用域内避让；更新未改名沿用现名；
 *   · 增改合入走 GKD 编辑器 DSL（mergeApp/appendGlobalGroup）；
 *     更新走 replaceAppGroup/replaceGlobalGroup（expectedGroup 冲突裁决）；
 *   · 旧 v2.1.3 desc 紧凑 JSON 仅作备注回显兼容。
 */
class CustomRulesTest {
    private fun upsertInput(
        scope: String = "global",
        appId: String = "",
        groupKey: Int? = null,
        json5: String,
    ) = CustomRules.UpsertInput(scope, appId, groupKey, json5)

    /* ───────── GKD 解析与钳制 ───────── */

    @Test
    fun parsesGlobalGroupJson5ThroughGkdParser() {
        val json5 = """
            {
              name: '微信外链',
              desc: '备注',
              enable: true,
              matchAnyApp: true,
              actionCd: 3000,
              actionMaximum: 4,
              fastQuery: true,
              rules: [
                { key: 0, name: '前置', action: 'none', matches: ['[text*="即将离开微信"][visibleToUser=true]'] },
                { key: 1, name: '点击', preKeys: [0], matches: ['[text="允许"][visibleToUser=true]'] }
              ]
            }
        """.trimIndent()
        val (name, parsed) = CustomRules.parseAndClamp(upsertInput(json5 = json5), emptyList(), null)
        assertEquals(CustomRules.GROUP_PREFIX + "微信外链", name)
        val g = parsed.global!!
        assertNull(parsed.app)
        assertEquals(CustomRules.GROUP_PREFIX + "微信外链", g.name)
        assertEquals(true, g.matchAnyApp)
        assertEquals(3000L, g.actionCd, "显式 3s 保留（区间内）")
        assertEquals(4, g.actionMaximum)
        assertEquals(true, g.enable)
        assertEquals(true, g.fastQuery)
        assertEquals(2, g.rules.size)
        assertEquals("none", g.rules[0].action)
        assertEquals(listOf(0), g.rules[1].preKeys)
        assertTrue(g.valid, "选择器必须过真实编译")
    }

    @Test
    fun parsesAppGroupJson5AndValidatesAppIdMatch() {
        val json5 = """
            { name: '运动健康开屏', rules: [ { matches: ['[text="跳过"][visibleToUser=true]'] } ] }
        """.trimIndent()
        val (_, parsed) =
            CustomRules.parseAndClamp(
                upsertInput(scope = "app", appId = "com.hihonor.health", json5 = json5),
                emptyList(),
                null,
            )
        val g = parsed.app!!
        assertNull(parsed.global)
        assertEquals(1, g.rules.size)
        assertTrue(g.valid)
        // 应用 id 不一致 → GKD 解析器拒绝（RuleAppIdMismatch）
        val idJson5 = """{ id: 'com.other.app', groups: [ { name: 'x', rules: [ { matches: ['[text="跳过"]'] } ] } ] }"""
        val rejected = assertFailsWith<IllegalArgumentException> {
            CustomRules.parseAndClamp(
                upsertInput(scope = "app", appId = "com.hihonor.health", json5 = idJson5),
                emptyList(),
                null,
            )
        }
        assertTrue(rejected.message.orEmpty().contains("不一致"), rejected.message)
    }

    @Test
    fun fuseClampsAppliedOnParse() {
        // 未给 actionCd/actionMaximum → 默认 2000/6；超界 → 钳制
        val (n1, p1) = CustomRules.parseAndClamp(
            upsertInput(json5 = """{ name: '默认', rules: [ { matches: ['[text="允许"]'] } ] }"""),
            emptyList(),
            null,
        )
        assertEquals(2000L, p1.global!!.actionCd)
        assertEquals(6, p1.global!!.actionMaximum)
        val (_, p2) = CustomRules.parseAndClamp(
            upsertInput(json5 = """{ name: '越界', actionCd: 10, actionMaximum: 999, rules: [ { matches: ['[text="允许"]'] } ] }"""),
            emptyList(),
            null,
        )
        assertEquals(CustomRules.MIN_ACTION_CD, p2.global!!.actionCd, "10ms → 钳到下限 500ms")
        assertEquals(CustomRules.MAX_ACTION_MAXIMUM, p2.global!!.actionMaximum, "999 → 钳到上限 50")
        val (_, p3) = CustomRules.parseAndClamp(
            upsertInput(json5 = """{ name: '超上限', actionCd: 999999, rules: [ { matches: ['[text="允许"]'] } ] }"""),
            emptyList(),
            null,
        )
        assertEquals(CustomRules.MAX_ACTION_CD, p3.global!!.actionCd)
        assertEquals(n1, n1) // 名称不变量（防编译器未用警告式断言）
    }

    @Test
    fun invalidJson5GivesReadableReason() {
        val e1 = assertFailsWith<IllegalArgumentException> {
            CustomRules.parseAndClamp(upsertInput(json5 = "{ not json5 "), emptyList(), null)
        }
        assertTrue(e1.message.orEmpty().contains("JSON5"), e1.message)
        val e2 = assertFailsWith<IllegalArgumentException> {
            CustomRules.parseAndClamp(upsertInput(json5 = """{ rules: [] }"""), emptyList(), null)
        }
        // GKD 解析器裁决（缺 name → RuleInvalidDetail → 可读解析失败）
        assertTrue(e2.message.orEmpty().contains("解析失败"), e2.message)
        val e3 = assertFailsWith<IllegalArgumentException> {
            CustomRules.parseAndClamp(
                upsertInput(json5 = """{ name: 'x', rules: [ { matches: ['[text='] } ] }"""),
                emptyList(),
                null,
            )
        }
        assertTrue(e3.message.orEmpty().contains("选择器"), e3.message)
    }

    @Test
    fun appScopeWithoutPackageIsRejected() {
        val e = assertFailsWith<IllegalArgumentException> {
            CustomRules.parseAndClamp(
                upsertInput(scope = "app", appId = " ", json5 = """{ name: 'x', rules: [ { matches: ['[text="允许"]'] } ] }"""),
                emptyList(),
                null,
            )
        }
        assertTrue(e.message.orEmpty().contains("包名"), e.message)
    }

    /* ───────── 组名避让（含更新沿用现名）───────── */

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
    fun updateKeepsOwnNameWhenUnchanged() {
        val self = CustomRules.GROUP_PREFIX + "微信外链 2"
        val others = listOf(CustomRules.GROUP_PREFIX + "微信外链")
        // 未改名（基础名与现名同源）且现名无冲突 → 沿用现名（保留原序号）
        assertEquals(
            self,
            CustomRules.uniqueGroupName(others, "微信外链", selfName = self, isAdd = false),
        )
        // 新增语义下同名冲突 → 避让
        assertEquals(
            CustomRules.GROUP_PREFIX + "微信外链 2",
            CustomRules.uniqueGroupName(others, "微信外链"),
        )
    }

    /* ───────── 编辑器链路（增/改——GKD DSL）───────── */

    @Test
    fun mergeIntoLocalSubscriptionAddsAppGroupWithNormalizedKey() {
        var current: RawSubscription = RawSubscription(id = SubscriptionIds.LOCAL, name = "本地订阅", version = 0)
        // 既有键 0 在场（厂商官方补充规则）→ 自定义组键规范化让位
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
        val (_, parsed) = CustomRules.parseAndClamp(
            upsertInput(
                scope = "app",
                appId = "com.hihonor.health",
                json5 = """{ name: '运动健康开屏', rules: [ { matches: ['[text="跳过"][visibleToUser=true]'] } ] }""",
            ),
            current.getApp("com.hihonor.health").groups.map { it.name },
            null,
        )
        val result =
            current.editResult {
                mergeApp(RawSubscription.RawApp(id = "com.hihonor.health", name = null, groups = listOf(parsed.app!!)))
            }
        assertIs<SubscriptionEditResult.Success<RawSubscription>>(result, "合入必须成功")
        val merged = result.value
        val target = merged.apps.first { it.id == "com.hihonor.health" }
        assertEquals(2, target.groups.size)
        val custom = target.groups.first { it.name.startsWith(CustomRules.GROUP_PREFIX) }
        assertEquals(1, custom.key, "既有键 0 在场 → 规范化分配新键 1")
        assertTrue(custom.valid)
        // 删除走 removeAppGroups（官方组仍在 → 应用保留）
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
    fun replacePathUpdatesGroupThroughEditorDsl() {
        var current: RawSubscription = RawSubscription(id = SubscriptionIds.LOCAL, name = "本地订阅", version = 0)
        // 先合入一条
        val (name, first) = CustomRules.parseAndClamp(
            upsertInput(json5 = """{ name: '全局允许', rules: [ { matches: ['[text="允许"]'] } ] }"""),
            emptyList(),
            null,
        )
        current =
            assertIs<SubscriptionEditResult.Success<RawSubscription>>(
                current.editResult { appendGlobalGroup(first.global!!) },
            ).value
        val existing = current.globalGroups.first { it.name == name }
        // 更新：改名 + 换保险丝（key 沿用）
        val (newName, second) = CustomRules.parseAndClamp(
            upsertInput(json5 = """{ name: '全局确定', actionCd: 5000, actionMaximum: 3, rules: [ { matches: ['[text="确定"]'] } ] }"""),
            current.globalGroups.map { it.name }.filter { it != name },
            name,
        )
        val updated =
            current.editResult {
                replaceGlobalGroup(existing.key, existing, second.global!!.copy(key = existing.key))
            }
        assertIs<SubscriptionEditResult.Success<RawSubscription>>(updated)
        val group = updated.value.globalGroups.first { it.name == newName }
        assertEquals(existing.key, group.key, "更新沿用自己的 key")
        assertEquals(5000L, group.actionCd)
        assertEquals(3, group.actionMaximum)
        assertEquals(1, updated.value.globalGroups.size, "原组被替换（非追加）")
        // 同名冲突（与其他组）→ 编辑器拒绝
        val clash =
            current.editResult {
                appendGlobalGroup(second.global!!.copy(name = name, key = 90))
            }
        assertIs<SubscriptionEditResult.Rejected>(clash, "同名组必须被拒绝而非覆盖")
        assertEquals(SubscriptionFailureReason.RuleNameDuplicate, clash.reason)
    }

    @Test
    fun removeLastCustomGroupRemovesEmptyApp() {
        var current: RawSubscription = RawSubscription(id = SubscriptionIds.LOCAL, name = "本地订阅", version = 0)
        val (_, parsed) = CustomRules.parseAndClamp(
            upsertInput(scope = "app", appId = "com.example.app", json5 = """{ name: '独占应用', rules: [ { matches: ['[text="允许"]'] } ] }"""),
            emptyList(),
            null,
        )
        current =
            assertIs<SubscriptionEditResult.Success<RawSubscription>>(
                current.editResult {
                    mergeApp(RawSubscription.RawApp(id = "com.example.app", name = null, groups = listOf(parsed.app!!)))
                },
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
        val (name, parsed) = CustomRules.parseAndClamp(
            upsertInput(json5 = """{ name: '全局允许', matchAnyApp: true, rules: [ { matches: ['[text="允许"]'] } ] }"""),
            current.globalGroups.map { it.name },
            null,
        )
        current =
            assertIs<SubscriptionEditResult.Success<RawSubscription>>(
                current.editResult { appendGlobalGroup(parsed.global!!) },
            ).value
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

    /* ───────── 旧 desc 紧凑 JSON 备注回显兼容（v2.1.3 存量）───────── */

    @Test
    fun legacyRemarkFallbackForV213Desc() {
        // v2.1.3 旧 desc 紧凑 JSON → 取 remark（btn 兜底）
        val legacy = """{"v":1,"remark":"外链","pre":"即将离开微信","btn":"允许","exact":true}"""
        assertEquals("外链", CustomRules.remarkOf(legacy, CustomRules.GROUP_PREFIX + "外链"))
        val legacyNoRemark = """{"v":1,"remark":"","pre":"","btn":"允许打开","exact":true}"""
        assertEquals("点击「允许打开」", CustomRules.remarkOf(legacyNoRemark, CustomRules.GROUP_PREFIX + "x"))
        // v2.1.4 普通 desc → 原文
        assertEquals("备注原文", CustomRules.remarkOf("备注原文", CustomRules.GROUP_PREFIX + "x"))
        // 无 desc → 组名去前缀
        assertEquals("组名", CustomRules.remarkOf(null, CustomRules.GROUP_PREFIX + "组名"))
        // 坏 JSON（非 v2 标记）→ 当作普通 desc
        assertEquals("{broken", CustomRules.remarkOf("{broken", CustomRules.GROUP_PREFIX + "x"))
    }

    @Test
    fun readableReasonMapsGkdRejections() {
        val r = SubscriptionEditResult.Rejected(SubscriptionFailureReason.SelectorInvalidDetail, listOf("[text=", "语法错"))
        assertTrue(CustomRulesTestReasons.readable(r).contains("选择器"))
        val r2 = SubscriptionEditResult.Rejected(SubscriptionFailureReason.RuleEditConflict)
        assertTrue(CustomRulesTestReasons.readable(r2).contains("其他操作"))
    }
}

/** 可读理由映射的测试出口（包内 internal 扩展的调用桥）。 */
internal object CustomRulesTestReasons {
    fun readable(r: SubscriptionEditResult.Rejected): String = r.readableReason()
}
