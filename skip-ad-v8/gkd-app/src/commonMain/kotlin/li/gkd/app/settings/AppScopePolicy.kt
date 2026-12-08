package li.gkd.app.settings

object AppScopePolicy {
    fun blocksCompanion(
        settings: SettingsStore,
        companionScope: Set<String>,
        appId: String,
    ): Boolean = settings.useAutomation && appId in companionScope

    fun blockedA11y(
        settings: SettingsStore,
        blockedMatch: Set<String>,
        blockedA11y: Set<String>,
    ): Set<String> =
        // v2.1.19 仅名单内生效模式：「跟随匹配名单」无从跟随（同一份名单
        // 不可能既放行匹配又拦截无障碍）——此模式下只认显式 a11y 名单，
        // 否则名单内应用（恰是要匹配的）会被无障碍服务暂停（局部关闭）。
        if (settings.blockA11yAppListFollowMatch && !settings.matchAllowMode) blockedMatch else blockedA11y

    fun blocksMatch(
        settings: SettingsStore,
        blockedMatch: Set<String>,
        blockedA11y: Set<String>,
        appId: String,
    ): Boolean {
        // v2.1.19 仅名单内生效模式（反馈 #2242）：名单语义反转——名单内应用
        // 放行匹配，名单外一律拦截（consumeEvent 闸早退，不读树不评估）。
        // a11y 显式拦截名单最优先（局部关闭 > 一切：名单内应用被显式暂停
        // 时不得匹配）；「跟随匹配名单」在反转语义下无从跟随（同一份名单
        // 不可能既放行又拦截），此模式下只认显式 a11y 名单。
        if (settings.matchAllowMode) {
            if (settings.enableBlockA11yAppList && appId in blockedA11y) return true
            return appId !in blockedMatch
        }
        return appId in blockedMatch ||
            (settings.enableBlockA11yAppList &&
                appId in
                    blockedA11y(
                        settings,
                        blockedMatch,
                        blockedA11y,
                    ))
    }
}
