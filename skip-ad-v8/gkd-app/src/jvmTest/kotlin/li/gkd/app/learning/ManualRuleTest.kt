package li.gkd.app.learning

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

class ManualRuleTest {
    private fun edit(
        targets: String = "[text=\"跳过\"]",
        positionX: String? = null,
        positionY: String? = null,
        action: String = "click",
    ) = GkdRuleDocument.CustomEdit(
        targets = targets, note = "手动规则", delay = "", skipType = SkipType.OTHER.key,
        action = action, actionMaximum = "1", actionCd = "1000", resetMatch = "activity",
        positionX = positionX, positionY = positionY,
    )

    @Test
    fun manualSelectorRuleCreatesEditableNativeRule() {
        val rule = GkdRuleDocument.newManualRule("com.example.app", "示例应用", edit(targets = "[text=\"跳过\"]"), 1000L)
        assertEquals("manual:com.example.app:1000", rule.id)
        assertEquals(RuleSource.USER, rule.source)
        assertEquals(RuleCategory.INAPP, rule.category)
        assertEquals(RuleSource.USER, rule.source)
        assertTrue(rule.nativeRuleJson!!.contains("[text=\\\"跳过\\\"]"), "原生规则应写入用户填写选择器")
        assertTrue(rule.nativeRuleJson!!.contains("\"click\""))
        assertTrue(rule.valid, "选择器应可编译")
        val loaded = GkdRuleDocument.load(GkdRuleDocument.fromModels(listOf(rule))).models.single()
        assertEquals(rule.matchSelector, loaded.matchSelector)
        assertEquals("手动规则", loaded.note)
    }

    @Test
    fun forceCoordinateRuleBuildsConstrainedCenterClickAtPercentage() {
        val rule = GkdRuleDocument.newManualRule(
            "com.example.app", "示例应用",
            edit(targets = "", positionX = "92", positionY = "50", action = "clickCenter"), 2000L,
        )
        assertEquals(ActionKind.CLICK_CENTER, rule.actionKind)
        assertEquals("width * 0.92", rule.position?.left)
        assertEquals("height * 0.5", rule.position?.top)
        assertEquals(1, rule.nativeActionMaximum)
        assertEquals(1000L, rule.nativeActionCdMs)
        assertTrue(rule.nativeRuleJson!!.contains("[parent=null]"), "强制坐标以屏幕根节点为定位基准")
        assertEquals(true, rule.matchRoot)
        val back = GkdRuleDocument.customEdit(rule)
        assertEquals("92", back.positionX)
        assertEquals("50", back.positionY)
    }

    @Test
    fun forceCoordinateRequiresCenterClickAndValidPercent() {
        assertFailsWith<IllegalArgumentException> {
            GkdRuleDocument.newManualRule(
                "com.example.app", "示例应用",
                edit(targets = "[text=\"跳过\"]", positionX = "120", positionY = "50", action = "clickCenter"), 3000L,
            )
        }
        assertFailsWith<IllegalArgumentException> {
            GkdRuleDocument.newManualRule(
                "com.example.app", "示例应用",
                edit(targets = "[text=\"跳过\"]", positionX = "92", positionY = "50", action = "click"), 3000L,
            )
        }
    }
}
