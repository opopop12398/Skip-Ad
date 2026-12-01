package li.gkd.app.subscription

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertTrue
import li.gkd.app.record.EngineRateGate

/**
 * v8.0.8 订阅补丁层专项（纯函数，无需数据库/应用环境）：
 * 汽水音乐开屏组修复（无锚点分支删除 / id 兜底 / actionMaximum 提升）、
 * 86 全局开屏组排除汽水、v8.1.8 符号关闭键补丁（667/86，用户反馈 #397/#420）、
 * 幂等性、非目标订阅零改动、有界节流闸。
 */
class SubscriptionPatchesTest {
    @Test
    fun lunaSplashGroupPatchRemovesAnchorlessBranchAndAddsIdFallback() {
        val sub667 =
            RawSubscriptionParser.parse(
                """
                {
                  id: 667, name: 'TestLin', version: 1, author: 't',
                  apps: [{
                    id: 'com.luna.music', name: '汽水音乐',
                    groups: [{
                      key: 0, name: '开屏广告', matchTime: 10000,
                      actionMaximum: 1, resetMatch: 'app', actionMaximumKey: 0, priorityTime: 10000,
                      rules: [
                        { key: 0, fastQuery: true, anyMatches: [
                          '@View[text=null][clickable=true][childCount=0][visibleToUser=true][width<200&&height<200] +(1,2) TextView[index=parent.childCount.minus(1)][childCount=0] <n FrameLayout[childCount>2][text=null][desc=null] >(n+6) [text*="第三方应用"||text*="扭动手机"][visibleToUser=true]',
                          'FrameLayout > FrameLayout[childCount>2][text=null][desc=null] > @View[text=null][clickable=true][childCount=0][visibleToUser=true][width<200&&height<200] +(1,2) TextView[index=parent.childCount.minus(1)][childCount=0][visibleToUser=true]'
                        ] },
                        { key: 1, fastQuery: true, matches: ['[text^="跳过"][text.length<10][visibleToUser=true]'] }
                      ]
                    }]
                  }]
                }
                """.trimIndent(),
            )
        val luna = sub667.apps.first { it.id == "com.luna.music" }
        val group = luna.groups.first { it.key == 0 }
        assertEquals(2, group.actionMaximum, "actionMaximum 提升 1→2（一因两果根治：误点耗尽配额→真跳过永不触发）")
        val r0 = group.rules.first { it.key == 0 }
        assertEquals(1, r0.anyMatches?.size, "r0 只保留带文本锚点分支（删除无锚点结构分支）")
        assertTrue(r0.anyMatches!!.first().contains("第三方应用"), "r0 保留锚点分支")
        val r1 = group.rules.first { it.key == 1 }
        assertEquals(null, r1.matches, "r1 matches 转 anyMatches")
        assertEquals(2, r1.anyMatches?.size, "r1 文本+id 兜底两分支")
        assertTrue(
            r1.anyMatches!!.any { it.contains("tt_splash_skip_btn") },
            "r1 增加穿山甲跳过键 id 兜底",
        )

        // 幂等：补丁后的序列化结果再进解析器，行为不变
        val reparsed = RawSubscriptionParser.parse(SubscriptionJson.toJson5String(sub667))
        val regroup = reparsed.apps.first { it.id == "com.luna.music" }.groups.first { it.key == 0 }
        assertEquals(2, regroup.actionMaximum)
        assertEquals(1, regroup.rules.first { it.key == 0 }.anyMatches?.size)
        assertEquals(2, regroup.rules.first { it.key == 1 }.anyMatches?.size)
    }

    @Test
    fun globalSplashGroupsExcludeLunaForAoguai() {
        for (subsId in listOf(86L)) {
            val sub =
                RawSubscriptionParser.parse(
                    """
                    {
                      id: $subsId, name: 'Global', version: 1,
                      globalGroups: [{
                        key: 0, name: '开屏广告', order: -10, matchRoot: true,
                        actionMaximum: 2, matchTime: 9000,
                        rules: [{ matches: '[text*="跳过"][text.length<10]' }],
                        apps: [{ id: 'com.tencent.mm', enable: false }]
                      }]
                    }
                    """.trimIndent(),
                )
            val global = sub.globalGroups.first { it.key == 0 }
            val excluded = global.apps.orEmpty().firstOrNull { it.id == "com.luna.music" }
            assertNotNull(excluded, "sub $subsId 全局开屏组排除汽水")
            assertEquals(false, excluded.enable, "排除项为禁用")
            val reSub = RawSubscriptionParser.parse(SubscriptionJson.toJson5String(sub))
            assertEquals(
                1,
                reSub.globalGroups.first().apps.orEmpty().count { it.id == "com.luna.music" },
                "sub $subsId 幂等（不重复追加）",
            )
        }
    }

    /** v8.1.8 补丁 3：667/86 全局开屏组 r0 追加符号关闭键（⊕ ✕ ✖ ⓧ ⊗ ╳ × X）。 */
    @Test
    fun globalSplashRuleGainsSymbolCloseKeySelector() {
        for (subsId in listOf(667L, 86L)) {
            val sub =
                RawSubscriptionParser.parse(
                    """
                    {
                      id: $subsId, name: 'Global', version: 1,
                      globalGroups: [{
                        key: 0, name: '开屏广告-全局', order: -10, matchTime: 10000,
                        resetMatch: 'app', actionMaximum: 2,
                        rules: [
                          { key: 0, anyMatches: ['[text*="跳过"][text.length<10][visibleToUser=true]'] },
                          { key: 1, matches: '[vid~=".*skip.*"]' }
                        ]
                      }]
                    }
                    """.trimIndent(),
                )
            val global = sub.globalGroups.first { it.key == 0 }
            val r0 = global.rules.first { it.key == 0 }
            assertEquals(2, r0.anyMatches?.size, "sub $subsId r0 追加符号关闭键分支")
            val symbol = r0.anyMatches!!.last()
            for (glyph in listOf("⊕", "✕", "✖", "ⓧ", "⊗", "╳", "×", "X")) {
                assertTrue(symbol.contains("\"$glyph\""), "符号 $glyph 在选择器中")
            }
            assertTrue(symbol.contains("desc=\"⊕\""), "desc 同族覆盖")
            assertTrue(symbol.contains("visibleToUser=true"), "可见约束")
            assertTrue(symbol.contains("width<200"), "小尺寸约束")
            // r1（matches-only）不动：避免改变匹配语义
            assertEquals(
                null,
                global.rules.first { it.key == 1 }.anyMatches,
                "matches-only 规则不追加",
            )
            // 幂等：重复应用不再追加
            val reSub = RawSubscriptionParser.parse(SubscriptionJson.toJson5String(sub))
            assertEquals(
                2,
                reSub.globalGroups.first().rules.first { it.key == 0 }.anyMatches?.size,
                "sub $subsId 符号补丁幂等",
            )
        }
    }

    @Test
    fun otherSubscriptionsPassThroughUnchanged() {
        val untouched =
            RawSubscriptionParser.parse(
                "{ id: 999, name: 'Other', version: 1, apps: [{ id: 'com.luna.music', name: '汽水音乐', groups: [{ key: 0, name: '开屏广告', actionMaximum: 1, rules: [{ key: 0, matches: '[text=\"x\"]' }] }] }] }",
            )
        assertEquals(1, untouched.apps.first().groups.first().actionMaximum, "非目标订阅零改动")
        assertEquals(null, untouched.apps.first().groups.first().rules.first().anyMatches)
    }

    @Test
    fun rateGateThrottlesPerKeyWithinInterval() {
        val key = "gate-${System.nanoTime()}"
        assertTrue(EngineRateGate.tryAcquire(key, 60_000), "首次放行")
        assertFalse(EngineRateGate.tryAcquire(key, 60_000), "窗口内节流")
        assertTrue(EngineRateGate.tryAcquire("$key-b", 60_000), "独立 key 不互相影响")
    }

    /**
     * v8.1.8：对内置 667（上游 Lin-arm v649）真实内容核对补丁 1/3 的适配与幂等。
     * v649 的 com.luna.music key=0 开屏组结构与 v646 同构（r0 双分支含「第三方应用/
     * 扭动手机」锚点分支与无锚点结构分支、r1 纯文本跳过规则、actionMaximum:1）；
     * 全局开屏组 r0（anyMatches 形态）追加符号关闭键分支。
     * v8.2.1：内置抬版 v650（叠加拷贝漫画卡片式广告组——规则移植自 GKD 官方
     * 订阅 v1.185，快照实证）；汽水/全局组内容与 v649 同构，补丁适配不变。
     */
    @Test
    fun lunaSplashPatchAppliesToBundledContent() {
        val sub = RawSubscriptionParser.parse(BundledSubscriptionAssets.read(667L))
        assertEquals(650, sub.version, "内置 667 应为 v8.2.1 抬版 v650（v649 + 拷贝漫画组）")
        val luna = sub.apps.first { it.id == "com.luna.music" }
        val group = luna.groups.first { it.key == 0 }
        assertTrue(group.name.startsWith("开屏"), "v649 汽水开屏组名不变：${group.name}")
        assertEquals(2, group.actionMaximum, "v649 内容 actionMaximum 1→2 仍生效")
        val r0 = group.rules.first { it.key == 0 }
        assertEquals(1, r0.anyMatches?.size, "v649 r0 只保留锚点分支")
        assertTrue(
            r0.anyMatches!!.first().let { it.contains("第三方应用") || it.contains("扭动手机") },
            "v649 r0 保留分支带广告文案锚点",
        )
        val r1 = group.rules.first { it.key == 1 }
        assertEquals(null, r1.matches, "v649 r1 matches 转 anyMatches")
        assertEquals(2, r1.anyMatches?.size, "v649 r1 文本 + 穿山甲 id 兜底两分支")
        assertTrue(
            r1.anyMatches!!.any { it.contains("tt_splash_skip_btn") },
            "v649 r1 保留穿山甲跳过键 id 兜底",
        )
        // v8.1.8 补丁 3：全局开屏组 r0 追加符号关闭键
        val global = sub.globalGroups.first { it.key == 0 && it.name.startsWith("开屏") }
        val gr0 = global.rules.first { it.key == 0 }
        assertTrue(
            gr0.anyMatches.orEmpty().any { it.contains("⊕") },
            "v649 全局开屏组 r0 含符号关闭键分支",
        )
        // v8.2.1：拷贝漫画卡片式广告组在场（#723 用户反馈——页内小视频广告，
        // GKD 官方订阅 v1.185 快照实证规则移植）
        val copymanga = sub.apps.first { it.id == "com.copymanga.app" }
        val cardGroup = copymanga.groups.first { it.name == "局部广告-看漫画卡片式广告" }
        assertEquals(3, cardGroup.rules.size, "拷贝漫画卡片组三条规则（快手×2 + 腾讯×1）")
        assertTrue(
            cardGroup.rules.any { it.matches.orEmpty().any { m -> m.contains("close_m_image_left_text_right") } },
            "含快手图左文右卡片广告关闭键规则",
        )
        // 幂等：补丁后序列化再解析，行为不变
        val reparsed = RawSubscriptionParser.parse(SubscriptionJson.toJson5String(sub))
        val regroup = reparsed.apps.first { it.id == "com.luna.music" }.groups.first { it.key == 0 }
        assertEquals(2, regroup.actionMaximum)
        assertEquals(1, regroup.rules.first { it.key == 0 }.anyMatches?.size)
        assertEquals(2, regroup.rules.first { it.key == 1 }.anyMatches?.size)
        assertEquals(
            gr0.anyMatches?.size,
            reparsed.globalGroups.first { it.key == 0 && it.name.startsWith("开屏") }
                .rules.first { it.key == 0 }.anyMatches?.size,
            "全局组符号分支幂等",
        )
    }
}
