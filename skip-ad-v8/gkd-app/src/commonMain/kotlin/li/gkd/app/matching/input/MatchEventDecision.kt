package li.gkd.app.matching.input

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

@Serializable
enum class MatchEventDecision(val wireValue: String) {
    @SerialName("secondary_display") SecondaryDisplay("secondary_display"),
    @SerialName("screen_off_content") ScreenOffContent("screen_off_content"),
    @SerialName("input_method_event") InputMethodEvent("input_method_event"),
    @SerialName("own_app_event") OwnAppEvent("own_app_event"),
    // v2.1.45：地板吞并与 100ms 突发合并分流——前者必须补偿（稳态页
    // 「永不检出」根因：突发尾部渲入 + 页面静止后无任何触发源），后者
    // 无需补偿（距上次接受事件 ≤100ms，管线查询已在途）。宿主据本值
    // 决定是否 arm scheduleFloorCompensation（AndroidMatchHost）。
    @SerialName("content_floor_deferred")
    ContentFloorDeferred("content_floor_deferred"),
    @SerialName("content_merged") ContentMerged("content_merged"),
    @SerialName("stale_accessibility_event") StaleAccessibilityEvent("stale_accessibility_event"),
    @SerialName("event_accepted") EventAccepted("event_accepted"),
}
