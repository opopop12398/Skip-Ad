package li.gkd.app.ui.util

import org.junit.Assert.assertEquals
import org.junit.Test

class ActionToastTemplateTest {
    @Test
    fun repeatedVariablesAndMultilineTextRenderForPreviewAndActualToast() {
        assertEquals(
            "子规则 / 规则组\n2147483648 · 子规则",
            ActionToastTemplate.render(
                $$"${1} / ${2}\n${3} · ${1}",
                "子规则",
                "规则组",
                2147483648L,
            ),
        )
    }

    // ═══ v2.1.17 多条随机选取（#2195 追加「一次添加多个，每次随机显示」）═══

    @Test
    fun pickReturnsOneOfTheNonEmptyTrimmedLines() {
        val template = "第一条\n\n  第二条  \n第三条"
        val candidates = setOf("第一条", "第二条", "第三条")
        // 50 次抽样：每次结果必属非空行集合（随机性本身不做确定断言）
        repeat(50) {
            val picked = ActionToastTemplate.pick(template)
            check(picked in candidates) { "unexpected pick: $picked" }
        }
        // 两条非空行都应被采到过（50 次全命中同一条的概率 < 2^-49，可忽略）
        val seen = (1..50).map { ActionToastTemplate.pick(template) }.toSet()
        check(seen.size > 1) { "pick never varied across 50 draws" }
    }

    @Test
    fun pickKeepsSingleLineAndBlankTemplatesAsIs() {
        assertEquals("单行格言", ActionToastTemplate.pick("单行格言"))
        assertEquals("开屏卫士", ActionToastTemplate.pick("开屏卫士"))
        assertEquals("", ActionToastTemplate.pick(""))
        assertEquals("   ", ActionToastTemplate.pick("   "))
        // 多行但仅一条非空 = 单行语义（原样返回由调用方兜底）
        assertEquals("\n  只有一条  \n", ActionToastTemplate.pick("\n  只有一条  \n"))
    }

    @Test
    fun pickThenRenderExpandsVariablesOnThePickedLine() {
        repeat(20) {
            val out =
                ActionToastTemplate.render(
                    ActionToastTemplate.pick("第${'$'}{1}条\n第${'$'}{1}条"),
                    "规则",
                    "分组",
                    7L,
                )
            check(out == "第规则条") { "unexpected render: $out" }
        }
    }

    @Test
    fun plainTextAndUnknownVariablesArePreserved() {
        assertEquals(
            $$"GKD ${unknown}",
            ActionToastTemplate.render($$"GKD ${unknown}", "子规则", "规则组", 3L),
        )
    }
}
