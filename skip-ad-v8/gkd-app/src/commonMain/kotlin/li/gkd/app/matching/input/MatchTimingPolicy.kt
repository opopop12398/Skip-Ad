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
    // 全程空转（规则在场但持续不命中）。地板把稳态期内容扫描压到 ≤2/s
    // （滚动期间最多延迟一个地板窗 ≤800ms 检出，开屏/新窗口（WindowState
    // /未稳态页）不受影响——跳过速度红线不动），动作后 3s 验证窗照常全速。
    // v2.1.34 功耗二阶治理：500→800ms（约 1.25 扫/s）——弹窗类规则默认
    // 开启（弹窗防护页）后规则总量上升，配合 A11yQueryContext 缓存延长
    // （text 1s→1.5s / 无 text 2s→3s）对冲；开屏/新窗口路径不受地板
    // 影响，跳过速度红线不动。
    // v2.1.38 功耗三阶（用户指令「能耗优化至少 -50%」）：800→1600ms
    // （稳态扫描 1.25→0.625 扫/s，稳态扫描量再砍半）。12h 反馈实证能耗
    // 画像：#2732 Samsung 8811 事件/2490 扫描=3730µWh、#2714 小米
    // 86936 事件/10175 扫描=26451µWh——扫描系数（0.72µWh/扫）是能耗
    // 主项，稳态地板是主刀。三红线不动：开屏/新窗口（WindowState）/
    // 未稳态页/动作后 3s 验证窗零地板；稳态信息流的检出延迟上限从
    // 0.8s 放宽到 1.6s（信息流卡片类广告跳过略晚，开屏跳过速度不受影响）。
    val settledContentFloorMillis: Long = 1600,
    // v2.1.38 能耗三阶配套：开屏零合并保护窗。窗内（pageAge ≤ 本值）的
    // 内容事件【绝不合并】——冷启动开屏广告露头即扫（速度红线）；窗外
    // （页面已确立 >1.5s）的未稳态突发内容事件按 contentMergeMillis
    // （100ms）合并（见 MatchInputs.acceptEvent bursty 闸——信息流动画
    // /滑动突发实测 10+ 事件/s 全进管线，合并后接受率降一个数量级）。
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
        require(splashFastWindowMillis in 0..60000)
    }
}
