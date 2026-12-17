package li.gkd.app.matching.input

import kotlinx.serialization.Serializable

@Serializable
data class MatchTimingPolicy(
    val contentMergeMillis: Long = 100,
    val foregroundRetryMillis: Long = 100,
    val foregroundWaitMillis: Long = 3000,
    val rootWaitMillis: Long = 500,
    val followUpMillis: Long = 300,
    val followUpWindowMillis: Long = 3000,
    val pageSettleMillis: Long = 5000,
    val serviceHandoffMillis: Long = 1000,
    // v2.1.19 功耗治理（用户指令「功耗压一压」）：已稳态页面（pageAge>
    // pageSettleMillis 且距上次动作 > followUpWindowMillis——即纯浏览/信息流
    // 滚动场景）的内容事件扫描频率地板。5h 日志实证：#2250 OPPO 34454 事件
    // /16000 扫描（46% 扫描比，能耗 19.1mWh）、#2249 一加 57% 扫描比——
    // 信息流滚动的内容事件经 100ms 合并后仍可达 10 扫描/s，树读+规则评估
    // 全程空转（规则在场但持续不命中）。
    // 【v2.1.45 回滚 1600→800】对照 GKD v1.13.2 源码 + 12h 反馈延迟画像
    // （#2889 vivo V2408A 事件→动作 p50=383ms / p95=2028ms；快路径设备仅
    // 52~125ms）实锤：1600ms 地板把稳态页（微信已开>5s 再进小程序/信息流
    // 中后段）的检出延迟推到秒级，且被吞事件无补偿调度——突发尾部渲入 +
    // 页面静止 = 永不检出。回滚到 v2.1.34 值（800ms 全生命周期零召回）；
    // 「永不检出」由 v2.1.45 地板补偿扫描（AndroidMatchHost
    // scheduleFloorCompensation——被吞事件在地板到期时补一次全量扫描）
    // 根治，检出上限钉在地板值。开屏/新窗口/未稳态页/动作后 3s 验证窗
    // 零地板，跳过速度红线不动。
    val settledContentFloorMillis: Long = 800,
    // v2.1.45（forced 轮询与地板解耦）：稳态页 follow-up/forced 轮询节拍。
    // 此前 v2.1.20 起 = max(followUpMillis, settledContentFloorMillis)——随
    // v2.1.38 地板抬到 1600ms 后 forced 通道节拍也被压到 1600ms，#2889
    // p95=2028ms 的主因之一（667 订阅微信小程序组 forcedTime=10000 与本地
    // v9 组 forcedTime=30000 的 forced 窗口形同虚设——提速版按冷启动验收，
    // 漏掉「微信已开>5s」主场景）。GKD v1.13.2 上游语义：checkFutureStartJob
    // 恒 followUpMillis=300ms（无稳态分支）。本值取 v2.1.20 发布值 500ms
    // （「稳态页扫描 ≤2/s，无论触发源」设计目标，#2294/#2280 抖音能耗实证
    // 基线）：稳态 forced 检出 ≤500ms + 能耗回吐减半，非稳态仍 300ms
    // （与 GKD 上游一致）。
    val settledFollowUpMillis: Long = 500,
    // v2.1.38 能耗三阶配套：开屏零合并保护窗。窗内（pageAge ≤ 本值）的
    // 内容事件【绝不合并】——冷启动开屏广告露头即扫（速度红线）。
    // 【v2.1.45 语义收窄】突发合并已回滚为 GKD 上游语义（仅稳态页，见
    // MatchInputs.acceptEvent bursty 闸）——稳态判定本身要求 pageAge>
    // pageSettleMillis(5s)，开屏保护窗天然被覆盖；本字段保留仅为序列化
    // 兼容（诊断记录/旧快照解码），不再参与合并判定。
    val splashFastWindowMillis: Long = 1500,
) {
    init {
        require(contentMergeMillis in 0..5000)
        require(foregroundRetryMillis in 1..5000)
        require(foregroundWaitMillis in foregroundRetryMillis..30000)
        require(rootWaitMillis in 1..30000)
        require(followUpMillis in 1..30000)
        require(followUpWindowMillis in 0..60000)
        require(pageSettleMillis in 0..60000)
        require(serviceHandoffMillis in 0..10000)
        require(settledContentFloorMillis in 0..5000)
        require(settledFollowUpMillis in 0..60000)
        require(splashFastWindowMillis in 0..60000)
    }
}
