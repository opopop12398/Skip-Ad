package li.gkd.app.subscription

import li.gkd.app.learning.GkdRuleDocument
import li.gkd.app.subscription.RawSubscription.RawAppGroup
import li.gkd.app.subscription.RawSubscription.RawGlobalApp
import li.gkd.app.subscription.RawSubscription.RawGlobalGroup
import li.gkd.db.SubscriptionIds

/**
 * v8.0.8：订阅内容补丁层（产品层规则治理，引擎语义零改动）。
 *
 * 为什么需要：订阅源由三家社区各自维护、每日远程更新，直接改种子文件会被
 * 下一次同步覆盖。补丁层挂在 RawSubscriptionParser.parse 统一出口——种子加载、
 * 远程更新、用户导入全部经过同一入口，补丁因此跨更新持久生效，且幂等。
 *
 * 补丁 1（订阅 667 · 汽水音乐 · 开屏广告组）：
 * · r0 第二分支是「无文本锚点」的结构匹配（任意小可点击 View），在普通开屏里
 *   会命中广告创意区域（穿山甲互动广告），配合全组共享 actionMaximum:1 直接
 *   耗尽配额 → 真「跳过」文本规则 r1 永不触发（= 无法跳过 + 误点广告区域，
 *   跳转美团投放的落地页）——一因两果，对应本轮用户反馈。
 *   处理：删除 r0 无锚点分支（保留带「第三方应用/扭动手机」文本锚点的分支），
 *   actionMaximum 1→2（即使第一击未生效仍留给 r1 一次机会）。
 * · r1 只匹配 text^="跳过"——穿山甲新形态跳过键常为纯 id 按钮（tt_splash_skip_btn），
 *   无文案时整组无匹配（静默失败）。处理：matches 转 anyMatches，追加该 id 兜底。
 *
 * 补丁 2（订阅 86 · 全局开屏组排除汽水音乐；v8.1.8 起 233 已移除不再处理）：
 * 全局组对汽水默认生效且 actionMaximum:2，其 text*="跳过" 家族可命中
 * 「跳过领券」类广告文案节点造成二次误触。667 作者已在自家全局组显式禁用
 * 汽水（存在专用应用组）；对齐该意图，跨源同样禁用。
 * 补丁 2/3（v8.1.8 · 667/86 全局开屏组 · 符号关闭键，用户反馈 #397/#420）：
 * 「⊕，X，这种不能跳过」——大量开屏广告的关闭键是纯符号按钮（无「跳过」文案），
 * 两家全局组的 r0 只匹配文案/vid/id，符号键静默失败。追加符号选择器
 * （⊕ ✕ ✖ ⓧ ⊗ ╳ × X + desc 同族，visibleToUser + 小尺寸约束）；
 * 组级 matchTime（9–10s）+ resetMatch:app 保证仅在开屏窗口内生效，误触面可控。
 */
object SubscriptionPatches {
    private const val LUNA_PKG = "com.luna.music"
    private const val PANGLE_SKIP_ID = "tt_splash_skip_btn"

    /** v8.1.8 补丁 3：符号关闭键选择器（单字符图形符号 + 小尺寸 + 可见约束）。 */
    private const val SYMBOL_CLOSE_SELECTOR =
        "[(text=\"⊕\" || text=\"✕\" || text=\"✖\" || text=\"ⓧ\" || text=\"⊗\" || " +
            "text=\"╳\" || text=\"×\" || text=\"X\" || desc=\"⊕\" || desc=\"✕\" || " +
            "desc=\"✖\" || desc=\"ⓧ\" || desc=\"⊗\" || desc=\"╳\" || desc=\"×\")]" +
            "[visibleToUser=true][width<200 && height<200]"

    fun applyTo(subscription: RawSubscription): RawSubscription =
        when (subscription.id) {
            667L -> patchGlobalSplash(patch667(subscription))
            86L -> patchGlobalSplash(subscription)
            SubscriptionIds.LOCAL -> patchLocalLearnedOrder(subscription)
            else -> subscription
        }

    /**
     * 补丁 4（本地订阅 · 历史学习/自定义规则）：为旧版落库、缺 order 的规则补齐
     * [GkdRuleDocument.LEARNED_RULE_ORDER]（幂等）。学习规则默认 order 0 排在队尾，
     * 厂商慢规则单轮评估超过根节点 1s 有效期后永远轮不到 matchRoot/坐标落点规则。
     * 仅按规则 name（学习规则 id：`learned:`/`manual:` 前缀）识别，不动本地订阅里的
     * 厂商合入规则与用户自填 order。
     */
    /** 本地官方补充规则中必须优先评估的微信组（朋友圈/小程序广告生命周期短，且微信厂商 priorityTime 规则极多）。 */
    private val OFFICIAL_PRIORITY_GROUPS = setOf(
        "分段广告-朋友圈广告",
        "全屏广告-小程序插屏广告",
        "全屏广告-小程序激励视频",
    )

    private fun patchLocalLearnedOrder(subscription: RawSubscription): RawSubscription {
        fun isLegacyPriority(rule: RawSubscription.RawRuleProps, groupName: String): Boolean {
            if (rule.order != null) return false
            val name = rule.name.orEmpty()
            return name.startsWith("learned:") || name.startsWith("manual:") ||
                groupName.startsWith(CustomRules.GROUP_PREFIX) ||
                groupName in OFFICIAL_PRIORITY_GROUPS
        }
        var changed = false
        val apps =
            subscription.apps.map { app ->
                val groups =
                    app.groups.map { group ->
                        val rules =
                            group.rules.map { rule ->
                                if (isLegacyPriority(rule, group.name)) {
                                    changed = true
                                    rule.copy(order = GkdRuleDocument.LEARNED_RULE_ORDER)
                                } else {
                                    rule
                                }
                            }
                        if (rules == group.rules) group else group.copy(rules = rules)
                    }
                if (groups == app.groups) app else app.copy(groups = groups)
            }
        val globalGroups =
            subscription.globalGroups.map { group ->
                val rules =
                    group.rules.map { rule ->
                        if (isLegacyPriority(rule, group.name)) {
                            changed = true
                            rule.copy(order = GkdRuleDocument.LEARNED_RULE_ORDER)
                        } else {
                            rule
                        }
                    }
                if (rules == group.rules) group else group.copy(rules = rules)
            }
        if (!changed) return subscription
        return subscription.copy(apps = apps, globalGroups = globalGroups)
    }

    /** 补丁 1：订阅 667 汽水音乐开屏组（id 锚定 + 组名「开屏广告」+ key=0 双重校验）。 */
    private fun patch667(subscription: RawSubscription): RawSubscription {
        val apps =
            subscription.apps.map { app ->
                if (app.id != LUNA_PKG) {
                    app
                } else {
                    app.copy(
                        groups =
                            app.groups.map { group ->
                                if (group.key == 0 && group.name.startsWith("开屏")) {
                                    patchLunaSplashGroup(group)
                                } else {
                                    group
                                }
                            },
                    )
                }
            }
        if (apps == subscription.apps) return subscription
        return subscription.copy(apps = apps)
    }

    private fun patchLunaSplashGroup(group: RawAppGroup): RawAppGroup {
        var changed = false
        val rules =
            group.rules.map { rule ->
                when (rule.key) {
                    0 -> {
                        // r0：只保留带广告文案锚点的分支（删除无锚点结构分支）
                        val anchored =
                            rule.anyMatches?.filter { it.contains("第三方应用") || it.contains("扭动手机") }
                        if (anchored != null && anchored.isNotEmpty() && anchored.size < (rule.anyMatches?.size ?: 0)) {
                            changed = true
                            rule.copy(anyMatches = anchored)
                        } else {
                            rule
                        }
                    }
                    1 -> {
                        // r1：文本规则 → anyMatches + 穿山甲跳过键 id 兜底
                        val idFallback = "[id$=\"$PANGLE_SKIP_ID\"][visibleToUser=true]"
                        val hasFallback = rule.anyMatches?.any { it.contains(PANGLE_SKIP_ID) } == true
                        val textMatches = rule.matches.orEmpty()
                        if (!hasFallback && textMatches.isNotEmpty()) {
                            changed = true
                            rule.copy(
                                matches = null,
                                anyMatches = textMatches + idFallback,
                            )
                        } else {
                            rule
                        }
                    }
                    else -> rule
                }
            }
        // actionMaximum 1→2：r0 互动广告跳过与 r1 文本跳过共享配额，两次内仍可完成跳过
        val actionMaximum = group.actionMaximum ?: 1
        if (actionMaximum < 2) {
            return group.copy(actionMaximum = 2, rules = rules).also { changed = true }
        }
        if (!changed) return group
        return group.copy(rules = rules)
    }

    /** 补丁 2/3：全局开屏组（key=0 且名字含「开屏」）——符号关闭键追加 + 汽水排除（均幂等）。 */
    private fun patchGlobalSplash(subscription: RawSubscription): RawSubscription {
        val globalGroups =
            subscription.globalGroups.map { group ->
                if (group.key == 0 && group.name.startsWith("开屏")) {
                    val symbolPatched = appendSymbolCloseKey(group)
                    val excluded =
                        symbolPatched.apps.orEmpty().any { it.id == LUNA_PKG && it.enable == false }
                    if (excluded) {
                        symbolPatched
                    } else {
                        symbolPatched.copy(
                            apps =
                                (group.apps ?: emptyList()) +
                                    RawGlobalApp(
                                        id = LUNA_PKG,
                                        enable = false,
                                        activityIds = null,
                                        excludeActivityIds = null,
                                        versionCode = null,
                                        versionName = null,
                                    ),
                        )
                    }
                } else {
                    group
                }
            }
        if (globalGroups == subscription.globalGroups) return subscription
        return subscription.copy(globalGroups = globalGroups)
    }

    /**
     * v8.1.8 补丁 3：全局开屏组 r0（key=0）的 anyMatches 追加符号关闭键选择器。
     * 幂等锚点：任一已有分支含「⊕」即视为已打补丁。仅当 r0 存在 anyMatches
     * 时追加（两家源均满足）；matches-only 规则不动（避免改变匹配语义）。
     */
    private fun appendSymbolCloseKey(group: RawGlobalGroup): RawGlobalGroup {
        val rules =
            group.rules.map { rule ->
                if (rule.key != 0) {
                    rule
                } else {
                    val anyMatches = rule.anyMatches ?: return@map rule
                    if (anyMatches.any { it.contains("⊕") }) {
                        rule
                    } else {
                        rule.copy(anyMatches = anyMatches + SYMBOL_CLOSE_SELECTOR)
                    }
                }
            }
        if (rules == group.rules) return group
        return group.copy(rules = rules)
    }
}
