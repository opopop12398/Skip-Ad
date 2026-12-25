package li.gkd.app.subscription

import li.gkd.db.SubscriptionIds

/**
 * Bundled community subscriptions. Seeded into local storage on first launch (content read from
 * packaged assets) and afterwards kept current by the regular subscription update machinery.
 *
 * ## v8.1.8 择优收敛（用户指令 2026-11-30：「寻找最优的规则订阅……卫士最多只保留两个订阅规则」）
 *
 * 选型标准（用户原话）：规则健全 · 范围设计广 · 会更新迭代。数据依据：
 * - 12h 日志实证（176 份，reports/issue-parse-v818/subs-performance.md）：
 *   按订阅统计动作产出与未命中窗口参与（评估负载）；
 * - 生态活跃度核查（2026-11-30）：GitHub stars / dist 最后提交 / npm 最后发布。
 *
 * | 订阅 | 动作/12h | 评估负载 | App 覆盖 | dist 更新 | 结论 |
 * |---|---|---|---|---|---|
 * | Lin-arm (667) | 391 | 11561 | 1265 | 当日 v649（每日迭代） | ✅ 保留（主力） |
 * | aoguai (86) | 148 | 5992 | 78 + 独有快速查询兜底 | 2026-09-26（仓库 3 周前仍活跃） | ✅ 保留（兜底/冗余） |
 * | ganlinte (233) | 100 | 12216（最高） | 722 | npm 2026-09-24（两个月停更） | ❌ 移除 |
 *
 * 已排除候选：AIsouler（12.2k 星但订阅自名「已停止维护」，2026-02 后停更）、
 * gkd 官方订阅（gkd-kit/subscription 仓库 2024-05 已归档）、其余高更新小仓库（≤2 星，不可信源）。
 *
 * ## v2.1.14 单源化（用户指令 2026-12-06：「把 id667 订阅放在奥怪上面，若 id667
 * 订阅范围覆盖奥怪范围，只保留 id667、删除奥怪」——功耗与开启的订阅挂钩，按需开启）
 *
 * 覆盖范围实测（当日最新版字节级比对）：667 v654 共 1325 款应用；86 v89 共 82 款；
 * 重叠 81 款，86 独有仅 com.zhaopin.social（智联招聘，其两组规则在 86 内作者默认关
 * enable:false——从未默认生效），已移植入官方本地补充规则（VendorSplashRules v3）。
 * 结论：667 覆盖 86 的有效范围 → 只保留 667（单源 = 更少评估负载与同步流量 = 更低
 * 功耗）；86 移入 removedSeeds（升级设备自动移除；用户自定义 URL 永不触碰）。
 *
 * ## 通道历史（2026-11-30 v8.1.7 修正）
 *
 * SubscriptionUpdateUrlRequestFailed 跨 7+ 大陆机型复现；境外三通道 200 OK：
 *   · id=667 旧通道 gkd-subscription-667.pages.dev —— Cloudflare Pages 大陆多数运营商
 *     不可达；切 gcore.jsdelivr.net（jsDelivr 大陆优化接入点）
 *   · id=86 旧通道 cdn.jsdelivr.net —— 大陆间歇污染；切 gcore.jsdelivr.net（字节级一致）
 *   · id=233 保持 registry.npmmirror.com（阿里 CDN，大陆原生可达——12 小时日志中零失败）
 */
object EmbeddedSubscriptions {
    data class Seed(
        val id: Long,
        val updateUrl: String,
        /** 本应用历史版本曾种入的 updateUrl 精确集合（迁移裁决用；用户自定义 URL 永不触碰） */
        val legacyUpdateUrls: Set<String> = emptySet(),
        /**
         * v2.1.56（#3377 实锤·订阅自动同步可靠性）：更新镜像回退链——
         * 主 updateUrl（gcore.jsdelivr）间歇不可达时（大陆运营商 DNS 污染/
         * 节点故障，SubscriptionUpdateUrlRequestFailed 跨设备复现）按序回退。
         * 仅对【现行种子 URL 精确命中】的行生效（用户自定义 URL 永不替换
         * ——与迁移/移除裁决同一纪律）；镜像与主 URL 同仓库同文件（字节
         * 一致，jsDelivr 三域等价）。checkUpdateUrl 相对解析在镜像 URL 上
         * 同样成立（./gkd.version.json5）。
         */
        val updateUrlMirrors: List<String> = emptyList(),
    )

    /** v8.1.8 起淘汰的种子（升级设备上自动移除；仅当 updateUrl 命中历史种子 URL）。 */
    data class RemovedSeed(
        val id: Long,
        /** 本应用历史版本种入过的全部 updateUrl（含现行 URL）——用户自定义 URL 不在其中，永不动 */
        val knownUpdateUrls: Set<String>,
    )

    val seeds =
        listOf(
            Seed(
                id = 667L,
                updateUrl =
                    "https://gcore.jsdelivr.net/gh/Lin-arm/GKD_subscription@main/dist/gkd.json5",
                legacyUpdateUrls =
                    setOf(
                        // v8.0.5 – v8.1.3 种子通道（Cloudflare Pages，大陆多数运营商不可达）
                        "https://gkd-subscription-667.pages.dev/gkd.json5",
                    ),
                updateUrlMirrors =
                    listOf(
                        // jsDelivr 三域等价（同仓库同文件——gcore 主 + cdn/testingcf 回退）
                        "https://cdn.jsdelivr.net/gh/Lin-arm/GKD_subscription@main/dist/gkd.json5",
                        "https://testingcf.jsdelivr.net/gh/Lin-arm/GKD_subscription@main/dist/gkd.json5",
                    ),
            ),
            /* v2.1.59 辅助订阅离线内置（七源 · 内容随包分发，开箱即用）：
             * 旧方案首启仅种 URL、内容全靠联网同步——网络不可达的设备上
             * 「辅助订阅源没有任何内容」。现与参考实现同路线：包内即带
             * 规则内容（assets/subscriptions/<id>.json5），首启种子直接
             * 离线入库；网络同步降级为后续可选刷新（失败保留内置内容）。
             * URL 与 AUX_SEED_SOURCES 一致（按 id upsert 收敛，无双行）。 */
            Seed(
                id = 557L,
                updateUrl = "https://fastly.jsdelivr.net/gh/VolcanoSAhrimp/gkd-rule@main/dist/gkd.json5",
                updateUrlMirrors = listOf(
                    "https://cdn.jsdelivr.net/gh/VolcanoSAhrimp/gkd-rule@main/dist/gkd.json5",
                ),
            ),
            Seed(
                id = 777L,
                updateUrl = "https://gkd-rules-777.pages.dev/gkd.json5",
                updateUrlMirrors = listOf(
                    "https://fastly.jsdelivr.net/gh/Lin-arm/gkd-Rules@main/dist/gkd.json5",
                ),
            ),
            Seed(
                id = 1L,
                updateUrl = "https://registry.npmmirror.com/gkd-subscription/latest/files/dist/gkd.json5",
            ),
            Seed(
                id = 233L,
                updateUrl = "https://cdn.jsdelivr.net/gh/ganlinte/GKD-subscription@main/dist/ganlin_gkd.json5",
                legacyUpdateUrls = setOf(
                    // v8.1.8 时代旧通道（存量行迁移到现行通道）
                    "https://registry.npmmirror.com/@ganlinte/gkd-subscription/latest/files/dist/ganlin_gkd.json5",
                ),
            ),
            Seed(
                id = 825L,
                updateUrl = "https://cdn.jsdelivr.net/gh/Adpro-Team/GKD_subscription@main/dist/Adpro_gkd.json5",
            ),
            Seed(
                id = 666L,
                updateUrl = "https://cdn.jsdelivr.net/gh/AIsouler/GKD_subscription@main/dist/AIsouler_gkd.json5",
            ),
            Seed(
                id = 5506L,
                // v2.1.68：上游把发布文件从 dist/gkd.json5 改名为 dist/cky-gkd-rules.json
                // （旧地址 404，订阅源同步恒失败；内容与随包内置的 v26 相同）。旧地址进
                // legacyUpdateUrls，存量行由迁移裁决自动换到新地址。
                updateUrl = "https://cdn.jsdelivr.net/gh/CKylinMC/gkd-rule-extras@main/dist/cky-gkd-rules.json",
                legacyUpdateUrls =
                    setOf(
                        "https://cdn.jsdelivr.net/gh/CKylinMC/gkd-rule-extras@main/dist/gkd.json5",
                    ),
            ),
        )

    /**
     * v8.1.8 移除清单：订阅 233（ganlinte）——npm 侧 2026-09-24 起停更两个月，
     * 12h 日志实证其评估负载最高（12216 次未命中窗口参与）而动作产出最低，
     * 且 53 个长尾独有 App 使用率低。用户指令「最多保留两个」。
     *
     * v2.1.14 移除清单：订阅 86（aoguai/奥怪）——用户指令「若 id667 订阅范围
     * 覆盖奥怪范围，只保留 id667、删除奥怪」。覆盖实测（2026-12-06 当日最新版
     * 字节级比对）：82 款应用中 81 款被 667 v654（1325 款）覆盖，唯一例外
     * com.zhaopin.social（智联招聘）已移植入官方本地补充规则
     * （VendorSplashRules v3，作者默认关语义原样保留）。单源 = 更低评估
     * 负载与同步流量 = 更低功耗（功耗与开启的订阅挂钩）。仅当 updateUrl
     * 精确命中历史种子 URL 才移除；用户自定义 URL 的同 id 行永不动。
     */
    val removedSeeds =
        listOf(
            // v2.1.59：233 移除条目下架（按最新指令回归内置七源；其存量行
            // 由上方 233 Seed 的 legacyUpdateUrls 迁移到现行通道）。
            RemovedSeed(
                id = 86L,
                knownUpdateUrls =
                    setOf(
                        // v8.1.4 – v2.1.13 现行通道
                        "https://gcore.jsdelivr.net/gh/aoguai/subscription@custom/dist/aoguai_gkd.json5",
                        // v8.0.5 – v8.1.3 旧通道（cdn.jsdelivr.net，大陆间歇污染）
                        "https://cdn.jsdelivr.net/gh/aoguai/subscription@custom/dist/aoguai_gkd.json5",
                    ),
            ),
        )

    val ids: Set<Long> = seeds.mapTo(mutableSetOf()) { it.id }

    /**
     * 存量种子行 updateUrl 迁移裁决（纯函数，可单测）：
     * 仅当现行 URL 精确命中本应用历史种子 URL 时返回新通道 URL；
     * 用户自定义 URL / 已是最新 URL / 空值一律返回 null（不动）。
     */
    fun migratedUpdateUrl(
        seed: Seed,
        currentUrl: String?,
    ): String? {
        if (currentUrl == null || currentUrl == seed.updateUrl) return null
        return if (currentUrl in seed.legacyUpdateUrls) seed.updateUrl else null
    }

    /**
     * v2.1.56：订阅更新镜像回退链（纯函数，可单测）。
     * 主 URL 在列（现行种子或历史种子——迁移前设备也享受回退）时返回
     * [url] 之外的全部可用地址（主 + 镜像去重，主失败按序回退）；
     * 用户自定义 URL 返回空（永不替换）。
     */
    fun updateFallbackUrls(url: String?): List<String> {
        if (url == null) return emptyList()
        val urls = mutableSetOf(url)
        seeds.forEach { seed ->
            if (url == seed.updateUrl || url in seed.legacyUpdateUrls) {
                urls += seed.updateUrl
                urls += seed.updateUrlMirrors
            }
        }
        return urls.filter { it != url }.ifEmpty {
            // 历史通道设备：返回现行主+镜像（迁移裁决在 ensure 阶段已另行处理）
            seeds.firstOrNull { url in it.legacyUpdateUrls }?.let { seed ->
                (listOf(seed.updateUrl) + seed.updateUrlMirrors).filter { it != url }
            } ?: emptyList()
        }
    }

    /**
     * v8.1.8 淘汰种子移除裁决（纯函数，可单测）：
     * 仅当行 updateUrl 精确命中本应用历史种子 URL 时移除；
     * 用户自定义 URL（自行添加/改写过）一律保留不动。
     */
    fun shouldRemoveLegacySeed(
        removed: RemovedSeed,
        currentUrl: String?,
    ): Boolean = currentUrl != null && currentUrl in removed.knownUpdateUrls

    /**
     * v2.1.47（#2913 后续轮）：用户可删除订阅裁决（纯函数，可单测）。
     *
     * 病灶：H5 桥 87 个方法中没有任何订阅行删除入口（addOrModifyRemote 也
     * 无生产调用方）——removedSeeds 漏网的孤儿订阅行（#2913 HONOR WKL-AN20
     * 的 86/233：URL 不在 knownUpdateUrls，自动移除不命中）**永久卡死**：
     * 更新每日失败、规则照常参与评估（多耗电）、用户无任何自救路径。
     * （fb200 轮的引导文案「可在订阅管理中删除」指向不存在的入口——同缺陷。）
     *
     * 删除保护规则（保守面）：
     * · 现行种子（667）不可删——产品唯一规则源，误删 = 全部规则清零；
     * · 本地订阅（#−2）与本地 HTTP（#−1）不可删——自定义规则与官方补充
     *   规则的载体（VendorSplashRules 批次合入目标），删除等同自毁；
     * · 其余远端订阅（历史孤儿 86/233、未来任何非种子远端行）可删——
     *   删除 = SubscriptionPersistence.delete（文件 + 行 + 级联配置）。
     */
    fun isUserRemovableSubscription(subsId: Long): Boolean =
        SubscriptionIds.isRemote(subsId) && subsId !in ids
}
