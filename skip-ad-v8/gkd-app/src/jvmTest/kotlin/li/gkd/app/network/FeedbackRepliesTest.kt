package li.gkd.app.network

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/**
 * v2.1.20 反馈回复拉取——纯函数直测（#2309 用户指令：回复在卫士内可见）。
 *
 * 覆盖四层：
 * · [FeedbackReplies.filterIssues]——feedback 全收 / engine-log 仅评论>0 /
 *   PR 与白名单外类型丢弃 / number 倒序 / 上限 6；
 * · fbType 提取——「误触误跳」等展示类型来自机器区（缺失回落「意见反馈」）；
 * · [FeedbackReplies.pickOfficialReplies]——OWNER/COLLABORATOR/MEMBER 才是
 *   官方回复（NONE=社区用户不算），最近 2 条旧→新；
 * · [FeedbackReplies.okJson]——H5 消费字段（n/t/ty/atMs/url/replies）齐备。
 *
 * fixture 取自真实 #2309（vivo V2338A 误触误跳反馈 + 同机日志 #2308）与
 * #2283（豆瓣反馈，已被我们回复）形态——机器区 schema 2 原样。
 */
class FeedbackRepliesTest {

    private fun body(type: String, fbType: String? = null, device: String = "cd74b23b"): String {
        val fb = fbType?.let { ",\"fbType\":\"$it\"" } ?: ""
        return "<!-- skip-ad-record:{\"schema\":2,\"type\":\"$type\",\"device\":\"$device\"" +
            ",\"model\":\"vivo V2338A\",\"android\":\"17\",\"sdk\":37,\"ver\":\"2.1.19\",\"code\":91400" +
            ",\"ch\":\"意见反馈\"$fb,\"at\":\"2026-12-08T04:30:31Z\"} -->\n\n## 用户反馈\n…"
    }

    private fun searchResult(vararg issues: String): String =
        "{\"total_count\":${issues.size},\"items\":[${issues.joinToString(",")}]}"

    private fun issue(
        number: Int,
        title: String,
        body: String,
        comments: Int = 0,
        createdAt: String = "2026-12-08T04:30:31Z",
        isPr: Boolean = false,
    ): String {
        val pr = if (isPr) ",\"pull_request\":{}" else ""
        return "{\"number\":$number,\"title\":\"$title\",\"body\":${jsonStr(body)}," +
            "\"comments\":$comments,\"created_at\":\"$createdAt\"," +
            "\"html_url\":\"https://github.com/xiaobaiba999/Skip-Ad/issues/$number\"$pr}"
    }

    private val jsonStr: (String) -> String = { raw ->
        val b = StringBuilder(raw.length + 8)
        b.append('"')
        raw.forEach { c ->
            when (c) {
                '"' -> b.append("\\\"")
                '\\' -> b.append("\\\\")
                '\n' -> b.append("\\n")
                else -> b.append(c)
            }
        }
        b.append('"').toString()
    }

    @Test
    fun `feedback 全收 engine-log 仅评论过才收`() {
        val r = searchResult(
            // #2309：误触误跳反馈（0 评论也必须收——用户要看「已收到」状态）
            issue(2309, "[意见反馈][v2.1.19] 误触误跳（vivo V2338A）", body("feedback", "误触误跳"), comments = 0),
            // #2308：同机引擎日志，0 评论 → 丢弃（纯噪声）
            issue(2308, "[引擎日志][v2.1.19] vivo V2338A（手动上传）", body("engine-log"), comments = 0),
            // #2283：豆瓣反馈，1 条官方回复 → 收
            issue(2283, "[意见反馈][v2.1.19] 广告没跳过 · 豆瓣（Xiaomi 23127PN0CC）", body("feedback", "广告没跳过"), comments = 1, createdAt = "2026-12-07T16:14:09Z"),
            // #2282：日志 1 评论（我们回复过）→ 收
            issue(2282, "[引擎日志][v2.1.19] Xiaomi 23127PN0CC（手动上传）", body("engine-log"), comments = 1, createdAt = "2026-12-07T16:12:33Z"),
        )
        val items = FeedbackReplies.filterIssues(r)
        assertEquals(listOf(2309, 2283, 2282), items.map { it.number }, "number 倒序 + engine-log 零评论丢弃")
        assertEquals("误触误跳", items[0].type, "fbType 提取为展示类型")
        assertEquals("广告没跳过", items[1].type)
        assertEquals("engine-log", items[2].type, "日志条目类型原样（H5 侧映射「日志」章）")
    }

    @Test
    fun `PR 与白名单外类型丢弃 fbType 缺失回落`() {
        val r = searchResult(
            issue(9999, "PR: some refactor", body("feedback", "功能建议"), isPr = true),
            issue(2306, "未知记录类型", "<!-- skip-ad-record:{\"schema\":2,\"type\":\"notify\",\"device\":\"cd74b23b\"} -->"),
            issue(2304, "无机器区的普通 issue", "普通正文，无 marker"),
            issue(2293, "fbType 缺失的反馈", body("feedback"), comments = 0),
        )
        val items = FeedbackReplies.filterIssues(r)
        assertEquals(listOf(2293), items.map { it.number }, "PR/notify/无 marker 全丢")
        assertEquals("意见反馈", items[0].type, "fbType 缺失回落「意见反馈」")
    }

    @Test
    fun `上限 6 条 number 倒序`() {
        val issues = (1..10).map { n ->
            issue(2200 + n, "反馈 #$n", body("feedback", "其他"))
        }
        val items = FeedbackReplies.filterIssues(searchResult(*issues.toTypedArray()))
        assertEquals(6, items.size, "上限 6")
        assertEquals(2210, items.first().number, "新在前")
        assertEquals(2205, items.last().number)
    }

    @Test
    fun `官方回复过滤与最近两条`() {
        val comments = """
            [
              {"author_association":"NONE","user":{"login":"路人"},"created_at":"2026-12-08T05:00:00Z","body":"我也遇到"},
              {"author_association":"OWNER","user":{"login":"owner"},"created_at":"2026-12-08T06:00:00Z","body":"已定位：订阅#667 知乎信息流规则误报，v2.1.20 起日志页可一键禁用"},
              {"author_association":"MEMBER","user":{"login":"dev"},"created_at":"2026-12-08T07:00:00Z","body":"修复将随 v2.1.20 发布"},
              {"author_association":"COLLABORATOR","user":{"login":"collab"},"created_at":"2026-12-08T08:00:00Z","body":"已修复，将随下个版本发布"}
            ]
        """.trimIndent()
        val replies = FeedbackReplies.pickOfficialReplies(comments)
        assertEquals(2, replies.size, "NONE 过滤 + 最近 2 条")
        assertEquals("修复将随 v2.1.20 发布", replies[0].body, "旧→新展示序")
        assertEquals("已修复，将随下个版本发布", replies[1].body)
        assertEquals("官方", replies[0].by)
        // 社区用户评论（NONE）绝不算官方答复
        assertTrue(replies.none { it.body == "我也遇到" })
    }

    @Test
    fun `epochMs 解析与坏值回落`() {
        assertEquals(
            java.time.Instant.parse("2026-12-08T04:30:31Z").toEpochMilli(),
            FeedbackReplies.epochMs("2026-12-08T04:30:31Z"),
        )
        assertEquals(0L, FeedbackReplies.epochMs("not-a-date"))
        assertEquals(0L, FeedbackReplies.epochMs(""))
    }

    @Test
    fun `okJson 字段齐备（H5 消费契约）`() {
        val item = FeedbackReplies.ReplyItem(
            number = 2309,
            title = "误触误跳 · 用的订阅",
            type = "误触误跳",
            comments = 1,
            createdAt = "2026-12-08T04:30:31Z",
            url = "https://github.com/xiaobaiba999/Skip-Ad/issues/2309",
            replies = listOf(
                FeedbackReplies.OfficialReply("官方", "2026-12-08T06:00:00Z", "已修复，将随下个版本发布"),
            ),
        )
        val json = FeedbackReplies.okJson("cd74b23b", listOf(item))
        assertTrue(json.startsWith("{\"ok\":true,\"device\":\"cd74b23b\",\"items\":["), "头部")
        assertTrue(json.contains("\"n\":2309"), "条目号")
        assertTrue(json.contains("\"t\":\"误触误跳 · 用的订阅\""), "标题")
        assertTrue(json.contains("\"ty\":\"误触误跳\""), "展示类型")
        assertTrue(json.contains("\"atMs\":"), "epoch 毫秒排序键在场")
        assertTrue(json.contains("\"url\":\"https://github.com/xiaobaiba999/Skip-Ad/issues/2309\""), "原文链接")
        assertTrue(json.contains("\"body\":\"已修复，将随下个版本发布\""), "回复正文")
        assertNotNull(runCatching { kotlinx.serialization.json.Json.parseToJsonElement(json) }.getOrNull(), "合法 JSON")
    }

    // ══════════ v2.1.21：extras 分文件解析（Gitee/GitHub 数据源 · 纯函数）══════════

    @Test
    fun `extras 分文件解析 - 正常形态与倒序`() {
        val text = """
            {"v":1,"updated":"2026-12-08T09:30:00Z","items":[
              {"n":2309,"t":"误触误跳 · 用的订阅","ty":"误触误跳","at":"2026-12-08T04:30:31Z",
               "r":[{"b":"已修复，将随下个版本发布","a":"2026-12-08T06:00:00Z"}]},
              {"n":2283,"t":"广告没跳过 · 豆瓣","ty":"广告没跳过","at":"2026-12-07T16:14:09Z",
               "r":[]}
            ]}
        """.trimIndent()
        val items = FeedbackReplies.parseDeviceReplies(text)
        assertNotNull(items)
        assertEquals(listOf(2309, 2283), items.map { it.number }, "number 倒序")
        assertEquals("误触误跳", items[0].type)
        assertEquals(1, items[0].replies.size)
        assertEquals("已修复，将随下个版本发布", items[0].replies[0].body)
        assertEquals("官方", items[0].replies[0].by)
        assertTrue(items[1].replies.isEmpty(), "空回复 = H5 侧显示「已收到，暂无回复」")
    }

    @Test
    fun `extras 分文件解析 - 畸形输入回落 null（绝不半截当结论）`() {
        assertEquals(null, FeedbackReplies.parseDeviceReplies("not json"))
        assertEquals(null, FeedbackReplies.parseDeviceReplies("{\"items\":[]}"), "缺 v 字段 = null（未知格式）")
        assertEquals(null, FeedbackReplies.parseDeviceReplies("{\"v\":2,\"items\":[]}"), "未来版本 = null → 走 Search 兜底")
        // v=1 + 空 items = 合法（该设备确无记录）
        val empty = FeedbackReplies.parseDeviceReplies("{\"v\":1,\"items\":[]}")
        assertNotNull(empty, "v1 空清单合法（Gitee 404 的等价结论）")
        assertTrue(empty!!.isEmpty())
    }

    @Test
    fun `extras 分文件解析 - 回复截断与上限`() {
        // 超长正文单条：截到 600（可读性上限）
        val long = "x".repeat(800)
        val one = "{\"v\":1,\"items\":[{\"n\":1,\"t\":\"t\",\"ty\":\"意见反馈\",\"at\":\"2026-12-08T04:30:31Z\"," +
            "\"r\":[{\"b\":\"$long\",\"a\":\"2026-12-08T06:00:00Z\"}]}]}"
        val oneItems = FeedbackReplies.parseDeviceReplies(one)
        assertNotNull(oneItems)
        assertEquals(1, oneItems[0].replies.size)
        assertEquals(600, oneItems[0].replies[0].body.length, "超长正文截到 600")
        // 多条回复取最近 2 条（旧→新）
        val r3 = (1..3).joinToString(",") { i ->
            "{\"b\":\"回复$i\",\"a\":\"2026-12-08T0$i:00:00Z\"}"
        }
        val many = "{\"v\":1,\"items\":[{\"n\":2,\"t\":\"t\",\"ty\":\"意见反馈\",\"at\":\"2026-12-08T04:30:31Z\"," +
            "\"r\":[$r3]}]}"
        val manyItems = FeedbackReplies.parseDeviceReplies(many)
        assertNotNull(manyItems)
        assertEquals(2, manyItems[0].replies.size, "每条最近 2 条回复")
        assertEquals("回复3", manyItems[0].replies[1].body, "最新在尾")
    }
}
