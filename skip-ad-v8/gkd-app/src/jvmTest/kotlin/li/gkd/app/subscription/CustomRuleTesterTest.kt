package li.gkd.app.subscription

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import li.gkd.app.model.AttrInfo
import li.gkd.app.model.ComplexSnapshot
import li.gkd.app.model.DeviceInfo
import li.gkd.app.model.NodeInfo

/**
 * v2.1.11 自定义规则「试一试」验证（#2156 实锤驱动——「自定义规则保存后未生效，
 * 没有点击我需要点击的文字」）。
 *
 * 钉死四件事（与 H5 表单生成形态逐字一致——所见即所测）：
 *   ① 完全一致新形态（v2.1.11 锚定 trim 正则）对「带首尾空白的按钮文字」必命中
 *      ——旧形态 [text="…"] 在同一棵树上必须不命中（病灶存在性证明，防回退）；
 *   ② 前置条件锁死指认：前置 miss + 主规则 hit → locked=true + advice 点名前置
 *      （Redmi 用户 4 次改规则全 not_matched 的最可能根因——PrerequisitePending
 *      在引擎日志里，用户侧此前完全不可见）；
 *   ③ desc 图标按钮命中（v2.1.7 主线不回退）；
 *   ④ 解析失败 → 可读错误（与保存同一校验链，试一试拦住的错保存也会拦）。
 */
class CustomRuleTesterTest {
    /* ── 合成快照（#2156 现场：商汇宝更新弹窗 + 带空白的「以后再说」按钮）── */
    private fun node(
        id: Int,
        pid: Int,
        text: String? = null,
        desc: String? = null,
        clickable: Boolean = false,
        visibleToUser: Boolean = true,
        name: String = "android.widget.TextView",
        vid: String? = null,
    ): NodeInfo =
        NodeInfo(
            id = id,
            pid = pid,
            idQf = null,
            textQf = null,
            attr =
                AttrInfo(
                    id = vid?.let { "com.daofeng.shanghubao:id/$it" },
                    vid = vid,
                    name = name,
                    text = text,
                    desc = desc,
                    clickable = clickable,
                    focusable = clickable,
                    checkable = false,
                    checked = null,
                    editable = false,
                    longClickable = false,
                    visibleToUser = visibleToUser,
                    left = 100,
                    top = 100 + id * 60,
                    right = 400,
                    bottom = 140 + id * 60,
                    width = 300,
                    height = 40,
                    childCount = 0,
                    index = id,
                    depth = 2,
                ),
        )

    private fun snapshotOf(vararg nodes: NodeInfo): ComplexSnapshot =
        ComplexSnapshot(
            id = 1_796_440_000_000,
            appId = "com.daofeng.shanghubao",
            activityId = "com.daofengfun.MainActivity",
            screenHeight = 2400,
            screenWidth = 1080,
            isLandscape = false,
            appInfo = null,
            gkdAppInfo = null,
            device =
                DeviceInfo(
                    device = "zorn",
                    model = "24117RK2CC",
                    manufacturer = "Xiaomi",
                    brand = "Redmi",
                    sdkInt = 36,
                    release = "16",
                ),
            nodes = nodes.toList(),
        )

    /** 弹窗现场：标题 + 「以后再说」按钮（text 带首尾空白——#2156 最可能死因）。 */
    private fun updateDialogSnapshot(): ComplexSnapshot =
        snapshotOf(
            node(0, pid = -1, text = "发现新版本", name = "android.widget.FrameLayout"),
            node(1, pid = 0, text = "  以后再说  ", clickable = true, name = "android.widget.Button"),
            node(2, pid = 0, text = "立即更新", clickable = true, name = "android.widget.Button"),
        )

    /* ── H5 表单 v2.1.11 生成形态（crBuildGroupJson5 原样——锚定 trim 正则 + fastQuery=false）── */
    private val exactForm =
        """
        {
          "name": "点「以后再说」",
          "enable": true,
          "actionCd": 2000,
          "actionMaximum": 6,
          "fastQuery": false,
          "matchAnyApp": true,
          "rules": [
            { "key": 0, "name": "点击", "action": "click", "matches": ["[text~=\"^[\\\\s\\\\u3000\\\\u00A0]*以后再说[\\\\s\\\\u3000\\\\u00A0]*${'$'}\"][visibleToUser=true]"] }
          ]
        }
        """.trimIndent()

    private val preForm =
        """
        {
          "name": "点「以后再说」",
          "enable": true,
          "actionCd": 2000,
          "actionMaximum": 6,
          "fastQuery": false,
          "matchAnyApp": true,
          "rules": [
            { "key": 0, "name": "前置", "action": "none", "matches": ["[text~=\"^[\\\\s\\\\u3000\\\\u00A0]*即将离开微信[\\\\s\\\\u3000\\\\u00A0]*${'$'}\"][visibleToUser=true]"] },
            { "key": 1, "name": "点击", "action": "click", "preKeys": [0], "matches": ["[text~=\"^[\\\\s\\\\u3000\\\\u00A0]*以后再说[\\\\s\\\\u3000\\\\u00A0]*${'$'}\"][visibleToUser=true]"] }
          ]
        }
        """.trimIndent()

    /* ── 旧形态对照（v2.1.10 及以前的完全一致）── */
    private val legacyExactForm =
        """
        {
          "name": "点「以后再说」",
          "enable": true,
          "actionCd": 2000,
          "actionMaximum": 6,
          "fastQuery": true,
          "matchAnyApp": true,
          "rules": [
            { "key": 0, "name": "点击", "action": "click", "matches": ["[text=\"以后再说\"][visibleToUser=true]"] }
          ]
        }
        """.trimIndent()

    @Test
    fun exactTrimRegexFormMatchesPaddedButtonText() {
        val json = CustomRuleTester.testGroupJson5("global", "", exactForm, updateDialogSnapshot())
        assertTrue(json.contains("\"ok\":true"), "解析+求值成功: $json")
        assertTrue(json.contains("\"hit\":true"), "锚定 trim 正则必须命中带空白的「  以后再说  」: $json")
        assertTrue(json.contains("以后再说"), "命中节点文字随行: $json")
    }

    @Test
    fun legacyExactFormIsProvenDeadOnPaddedText() {
        // 病灶存在性证明：同一棵树（按钮 text 带首尾空白），旧形态永不命中——
        // 这就是 #2156 用户「保存成功但点了没反应」的一种实锤形态。
        val json = CustomRuleTester.testGroupJson5("global", "", legacyExactForm, updateDialogSnapshot())
        assertTrue(json.contains("\"hit\":false"), "旧 [text=\"…\"] 在空白按钮上必须不命中（防回退）: $json")
        assertTrue(json.contains("找不到"), "advice 指认文字找不到: $json")
    }

    @Test
    fun anchorSemanticsStillRejectLongerText() {
        // 锚定语义不放松：「以后再说」不得命中「以后再说吧」（防误点同前缀按钮）
        val snap =
            snapshotOf(
                node(0, pid = -1, text = "更新", name = "android.widget.FrameLayout"),
                node(1, pid = 0, text = "以后再说吧", clickable = true, name = "android.widget.Button"),
            )
        val json = CustomRuleTester.testGroupJson5("global", "", exactForm, snap)
        assertTrue(json.contains("\"hit\":false"), "锚定 ^$ 语义：不得命中「以后再说吧」: $json")
    }

    @Test
    fun preconditionLockIsDiagnosedExplicitly() {
        // #2156 最可能根因：前置写了屏幕上不存在的字 → 主规则 PrerequisitePending
        // 锁死（引擎日志侧证据），用户侧此前零反馈。试一试必须把锁摊开。
        val json = CustomRuleTester.testGroupJson5("global", "", preForm, updateDialogSnapshot())
        assertTrue(json.contains("\"ok\":true"), "解析成功: $json")
        assertTrue(json.contains("\"locked\":true"), "主规则命中但被前置锁住——locked=true: $json")
        assertTrue(json.contains("前置"), "advice 点名前置: $json")
        assertTrue(json.contains("清空"), "advice 给出可操作出路（清空前置）: $json")
    }

    @Test
    fun descIconButtonStillMatches() {
        // v2.1.7 desc 主线在「试一试」链上不回退（快照选点图标按钮 → [desc=…]）。
        val form =
            """
            {
              "name": "点「关闭」",
              "enable": true,
              "actionCd": 2000,
              "actionMaximum": 6,
              "fastQuery": false,
              "matchAnyApp": true,
              "rules": [
                { "key": 0, "name": "点击", "action": "click", "matches": ["[desc~=\"^[\\\\s\\\\u3000\\\\u00A0]*关闭[\\\\s\\\\u3000\\\\u00A0]*${'$'}\"][visibleToUser=true]"] }
              ]
            }
            """.trimIndent()
        val snap =
            snapshotOf(
                node(0, pid = -1, name = "android.widget.FrameLayout"),
                node(1, pid = 0, desc = "关闭", clickable = true, name = "android.widget.ImageView"),
            )
        val json = CustomRuleTester.testGroupJson5("global", "", form, snap)
        assertTrue(json.contains("\"hit\":true"), "desc 图标按钮命中: $json")
    }

    @Test
    fun parseFailureReturnsReadableError() {
        val json = CustomRuleTester.testGroupJson5("global", "", "{ not json5 ", updateDialogSnapshot())
        assertTrue(json.contains("\"ok\":false"), "解析失败必须如实报告: $json")
        assertTrue(json.contains("规则无效"), "错误文案与保存同链: $json")
    }

    @Test
    fun formGeneratesFastQueryFalseAndClampKeepsIt() {
        // v2.1.11：表单生成的组 fastQuery=false（全树遍历，杜绝 ROM 快路径漏配）
        // ——钳制链不得把它改回 true。
        val (_, parsed) =
            CustomRules.parseAndClamp(
                CustomRules.UpsertInput(scope = "global", appId = "", groupKey = null, json5 = exactForm),
                emptyList(),
                null,
            )
        assertEquals(false, parsed.global?.fastQuery, "fastQuery=false 必须原样保留（全遍历确定性）")
    }
}
