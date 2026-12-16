package li.gkd.app.settings

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import li.gkd.app.app.AppGroupFlags
import li.gkd.app.app.AppSort
import li.gkd.app.rule.RuleDisplayMode
import li.gkd.app.rule.RuleSort
import li.gkd.app.snapshot.SnapshotDisplayMode

@Serializable
data class SettingsStore(
    val enableAutomator: Boolean = false,
    val automatorMode: Int = AutomatorMode.A11y.value,
    val enableMatch: Boolean = true,
    val enableStatusService: Boolean = false,
    val enableStatusOverlay: Boolean = true,
    val excludeFromRecents: Boolean = false,
    val captureScreenshot: Boolean = false,
    val screenshotTargetAppId: String = "",
    val screenshotEventSelector: String = "",
    val httpServerPort: Int = 8888,
    val updateSubsInterval: Long = SubscriptionUpdateInterval.Daily,
    val captureVolumeChange: Boolean = false,
    // v2.1.43 快照常开模式（#2904 用户实锤「快照这个30s太短了，最好把原来
    // 的常开加回来，默认30s关，但是有时候需要长期开快照而没有办法」）：
    // true = 音量下键拍屏不自动关闭（常开——连续拍多张建规则的场景）；
    // false（默认）= 开启后/每次拍屏 30 秒无新拍屏自动关闭（v2.1.31 防忘记
    // 语义原样保留 + v2.1.43 起「开启即计时」——owner 指令「开启后30秒自动
    // 关闭，默认30秒可以点击按钮关闭」）。H5 快照面板配常开开关、实时
    // 倒计时与立即关闭按钮。
    val captureVolumeKeepOn: Boolean = false,
    // v2.1.44 拍后回流开关（#2927 用户实锤「截图之后马上跳转到 App 里，
    // 想连拍另一张都不行」——v2.1.30 owner 指令「拍完自动回卫士」在连拍
    // 场景反客为主）：true = 拍屏成功后自动拉回卫士直达规则页（v2.1.30
    // 原语义，单张拍完即建规则的节奏）；false（默认）= 拍后留在当前应用
    // （快照已存 + toast 指路，连拍不受打断——需要回流在快照面板一键开）。
    val captureAutoReturn: Boolean = false,
    val toastWhenClick: Boolean = true,
    val actionToast: String = "开屏卫士",
    // v2.1.15 精简触发提示（反馈 #2195「做小一点」）：true=单行小气泡（自定义
    // 文案），false=默认卫士玻璃大卡（logo+标题+副标题）——默认保留默认样式。
    val actionToastCompact: Boolean = false,
    // v2.1.23 经典提示样式（反馈 #2365「跳过弹窗没以前的那种好看了……能不能
    // 加个开关自主选择」）：true=触发提示（大卡与小气泡同步）弃用液态玻璃
    // 材质、回经典纯色底；false=玻璃材质（默认——保持现观感）。
    val actionToastClassic: Boolean = false,
    val autoClearMemorySubs: Boolean = false,
    val hideSnapshotStatusBar: Boolean = false,
    val autoSaveSnapshotToDownloads: Boolean = false,
    val enableDarkTheme: Boolean? = null,
    val languageTag: String? = null,
    val enableDynamicColor: Boolean = true,
    val useSystemToast: Boolean = false,
    val useCustomNotifText: Boolean = false,
    val useCustomNotifSubtitle: Boolean = false,
    val customNotifTitle: String = "开屏卫士",
    val customNotifText: String = "",
    val updateChannel: Int = UpdateChannel.Stable.value,
    // v7.15.14 behavior: periodic sanitized report upload (3 times / 24h) is on by default.
    val enableAutoLogUpload: Boolean = true,
    val appSort: Int = AppSort.ByUsedTime.value,
    val showBlockApp: Boolean = true,
    val appRuleSort: Int = RuleSort.ByDefault.value,
    val appRuleSummaryDisplayMode: Int = RuleDisplayMode.Flat.value,
    val subsAppRuleDisplayMode: Int = RuleDisplayMode.Flat.value,
    val subsAppSort: Int = AppSort.ByUsedTime.value,
    val subsCategorySort: Int = AppSort.ByUsedTime.value,
    val subsAppShowUninstall: Boolean = false,
    val subsAppGroupType: Int = AppGroupFlags.Installed,
    val subsCategoryGroupType: Int = AppGroupFlags.Installed,
    val subsAppShowBlock: Boolean = false,
    val subsCategoryShowBlock: Boolean = false,
    val subsExcludeSort: Int = AppSort.ByUsedTime.value,
    val subsExcludeShowBlockApp: Boolean = true,
    val subsExcludeShowInnerDisabledApp: Boolean = true,
    val subsPowerWarn: Boolean = true,
    val enableBlockA11yAppList: Boolean = false,
    val blockA11yAppListFollowMatch: Boolean = true,
    // v2.1.19 应用生效范围模式（反馈 #2242「能否支持黑名单模式？因为有广告的
    // 软件很少，所以我想只针对特定的软件跳过广告，其他软件忽略」）：
    // false（默认）= 名单内应用不匹配（既有「应用白名单」页语义不变）；
    // true = 仅名单内应用参与匹配，名单外一律不扫描不点击（兼功耗治理——
    // 少数有广告应用之外的全部事件在 consumeEvent 闸即早退，零树读零评估）。
    // 同一 storage（blockMatchAppList）两种模式共用一份名单，切模式不清名单。
    val matchAllowMode: Boolean = false,
    @SerialName("a11yAppSort") val serviceScopeAppSort: Int = AppSort.ByUsedTime.value,
    val appGroupType: Int = AppGroupFlags.Installed,
    @SerialName("a11yAppGroupType") val serviceScopeAppGroupType: Int = appGroupType,
    val subsExcludeAppGroupType: Int = appGroupType,
    val showDisabledRule: Boolean = true,
    val snapshotDisplayMode: Int = SnapshotDisplayMode.ByTime.value,
) {
    val useA11y
        get() = automatorMode == AutomatorMode.A11y.value

    val useAutomation
        get() = automatorMode == AutomatorMode.Automation.value
}
