package li.gkd.app.ui.home

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.expandVertically
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextOverflow
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import li.gkd.app.META
import li.gkd.app.notif.formatNotificationTemplate
import li.gkd.app.resources.*
import li.gkd.app.rule.ruleGroupState
import li.gkd.app.settings.SettingsRepository
import li.gkd.app.state.Loadable
import li.gkd.app.ui.MainViewModel
import li.gkd.app.ui.component.GkPageBottomSpace
import li.gkd.app.ui.component.GkSettingItem
import li.gkd.app.ui.component.GkTextSwitch
import li.gkd.app.ui.component.GkTopAppBar
import li.gkd.app.ui.component.gkTopAppBarScroll
import li.gkd.app.ui.component.rememberColumnScrollState
import li.gkd.app.ui.navigation.AboutRoute
import li.gkd.app.ui.navigation.ActionToastRoute
import li.gkd.app.ui.navigation.AdvancedPageRoute
import li.gkd.app.ui.navigation.BlockA11yAppListRoute
import li.gkd.app.ui.navigation.BlockA11ySetupRoute
import li.gkd.app.ui.navigation.HelpCenterRoute
import li.gkd.app.ui.navigation.InterfaceSettingsRoute
import li.gkd.app.ui.navigation.DnsFilterRoute
import li.gkd.app.ui.navigation.KeepAliveRoute
import li.gkd.app.ui.navigation.NotificationTextRoute
import li.gkd.app.ui.navigation.TouchOptimizationRoute
import li.gkd.app.ui.page.BackupDialog
import li.gkd.app.ui.page.GkBackupDialogs
import li.gkd.app.ui.platform.LocalUiHost
import li.gkd.app.ui.share.launchUi
import li.gkd.app.ui.style.titleItemPadding
import org.jetbrains.compose.resources.getString
import org.jetbrains.compose.resources.stringResource

@Composable
fun settingsPage(
    vm: HomeViewModel,
): ScaffoldExt {
    val host = LocalUiHost.current
    val mainVm = MainViewModel.requireCurrent()
    val scope = rememberCoroutineScope()
    val appName = META.appName
    val store by SettingsRepository.settings.collectAsStateWithLifecycle()
    val backupDialog by vm.backupDialog.collectAsStateWithLifecycle()
    GkBackupDialogs(
        dialog = backupDialog,
        onDismiss = { vm.setBackupDialog(null) },
        onExport = { vm.setBackupDialog(BackupDialog.Export) },
        onImport = host::importAppBackup,
        onShare = host::shareAppBackup,
        onSaveDownloads = host::saveAppBackup,
    )
    fun setExcludeFromRecents(enabled: Boolean) {
        scope.launchUi {
            if (
                !enabled ||
                    mainVm.dialogRequests.confirm(
                        title = getString(Res.string.hide_from_recents),
                        text =
                            getString(Res.string.hide_from_recents_description) +
                                "\n\n" +
                                getString(Res.string.hide_from_recents_warning),
                        confirmText = getString(Res.string.action_continue),
                    )
            )
                SettingsRepository.updateSettings { it.copy(excludeFromRecents = enabled) }
        }
    }
    val scroll = rememberColumnScrollState()
    ResetPageScrollOnRequest(vm.homeState, BottomNavItem.Settings, scroll::resetScrollAndAwait)
    return ScaffoldExt(
        BottomNavItem.Settings,
        modifier = Modifier.gkTopAppBarScroll(scroll.scrollBehavior),
        topBar = {
            GkTopAppBar(
                scrollBehavior = scroll.scrollBehavior,
                title = { Text(BottomNavItem.Settings.label) },
            )
        },
        content = { padding ->
            Column(modifier = Modifier.padding(padding).verticalScroll(scroll.scrollState)) {
                Text(
                    text = stringResource(Res.string.settings_general),
                    modifier = Modifier.titleItemPadding(showTop = false),
                    style = MaterialTheme.typography.titleSmall,
                    color = MaterialTheme.colorScheme.primary,
                )
                GkSettingItem(
                    title = stringResource(Res.string.action_toast),
                    subtitle =
                        listOf(
                                if (!store.toastWhenClick) stringResource(Res.string.turned_off)
                                else if (store.useSystemToast)
                                    stringResource(Res.string.action_toast_style_system)
                                else "",
                                store.actionToast.lineSequence().joinToString(" ").trim(),
                            )
                            .filter { it.isNotEmpty() }
                            .joinToString(" · "),
                    subtitleMaxLines = 1,
                    subtitleOverflow = TextOverflow.Ellipsis,
                    onClick = { mainVm.navigator.navigate(ActionToastRoute) },
                )

                val rules by ruleGroupState.collectAsStateWithLifecycle()
                val count by SettingsRepository.actionCount.collectAsStateWithLifecycle()
                val groups = rules.value?.groups
                val summary =
                    when (val state = rules) {
                        Loadable.Loading -> null
                        is Loadable.Failure -> stringResource(Res.string.data_load_failed)
                        is Loadable.Ready -> {
                            val ruleSummary =
                                dashboardSummary(state.value.groups)
                                    ?: stringResource(Res.string.rules_empty)
                            if (count > 0)
                                stringResource(
                                    Res.string.action_count_summary,
                                    ruleSummary,
                                    count.toString(),
                                )
                            else ruleSummary
                        }
                    }
                fun format(text: String) =
                    formatNotificationTemplate(
                        text,
                        groups?.globalGroups?.size,
                        groups?.appSize,
                        groups?.appGroupSize,
                        count,
                    )

                val title =
                    if (store.useCustomNotifText) format(store.customNotifTitle) else appName
                val text =
                    if (store.useCustomNotifSubtitle) format(store.customNotifText) else summary
                GkSettingItem(
                    stringResource(Res.string.notification_text),
                    subtitle =
                        listOfNotNull(title, text)
                            .map {
                                it.lineSequence().joinToString(" ").trim()
                            }
                            .filter { it.isNotEmpty() }
                            .joinToString(" · "),
                    subtitleMaxLines = 1,
                    subtitleOverflow = TextOverflow.Ellipsis,
                    onClick = { mainVm.navigator.navigate(NotificationTextRoute) },
                )

                GkTextSwitch(
                    title = stringResource(Res.string.hide_from_recents),
                    checked = store.excludeFromRecents,
                    onCheckedChange = ::setExcludeFromRecents,
                )

                GkSettingItem(
                    title = stringResource(Res.string.keep_alive_strategy),
                    onClick = { mainVm.navigator.navigate(KeepAliveRoute) },
                )

                // DNS 过滤：Android 端入口在 H5「我的」页；这里是桌面端入口
                GkSettingItem(
                    title = "DNS 过滤",
                    subtitle = "按规则在 DNS 层拦截广告域名",
                    onClick = { mainVm.navigator.navigate(DnsFilterRoute) },
                )

                val gestureServices by mainVm.gestureServices.collectAsStateWithLifecycle()
                val gestureServiceState = gestureServices
                if (gestureServiceState is Loadable.Ready) {
                    AnimatedVisibility(
                        visible = gestureServiceState.value.isNotEmpty(),
                        enter = expandVertically(expandFrom = Alignment.Top),
                        exit = shrinkVertically(shrinkTowards = Alignment.Top),
                    ) {
                        GkSettingItem(
                            title = stringResource(Res.string.touch_optimization_title),
                            onClick = { mainVm.navigator.navigate(TouchOptimizationRoute) },
                        )
                    }
                }

                AnimatedVisibility(visible = store.enableBlockA11yAppList) {
                    Text(
                        text = stringResource(Res.string.a11y_label),
                        modifier = Modifier.titleItemPadding(),
                        style = MaterialTheme.typography.titleSmall,
                        color = MaterialTheme.colorScheme.primary,
                    )
                }
                GkTextSwitch(
                    title = stringResource(Res.string.service_partial_disable),
                    checked = store.enableBlockA11yAppList,
                    onCheckedChange = {
                        if (it) {
                            mainVm.navigator.navigate(BlockA11ySetupRoute)
                        } else {
                            SettingsRepository.setBlockA11yAppListEnabled(false)
                        }
                    },
                )
                AnimatedVisibility(visible = store.enableBlockA11yAppList) {
                    GkSettingItem(
                        title = stringResource(Res.string.whitelist_title),
                        onClickLabel = stringResource(Res.string.a11y_whitelist_open),
                        onClick = {
                            mainVm.navigator.navigate(BlockA11yAppListRoute)
                        },
                    )
                }

                Text(
                    text = stringResource(Res.string.settings_reports),
                    modifier = Modifier.titleItemPadding(),
                    style = MaterialTheme.typography.titleSmall,
                    color = MaterialTheme.colorScheme.primary,
                )
                val uploading by mainVm.feedbackUpload.uploadingFlow.collectAsStateWithLifecycle()
                GkSettingItem(
                    title = stringResource(Res.string.upload_feedback),
                    subtitle =
                        stringResource(
                            if (uploading) Res.string.upload_feedback_in_progress
                            else Res.string.upload_feedback_manual_subtitle
                        ),
                    onClick = {
                        scope.launchUi {
                            val confirmed =
                                mainVm.dialogRequests.confirm(
                                    title = getString(Res.string.upload_feedback_confirm_title),
                                    text = getString(Res.string.upload_feedback_confirm_text),
                                    confirmText = getString(Res.string.action_continue),
                                )
                            if (confirmed) {
                                mainVm.feedbackUpload.upload("手动日志")
                            }
                        }
                    },
                )
                GkTextSwitch(
                    title = stringResource(Res.string.upload_feedback_auto),
                    subtitle = stringResource(Res.string.upload_feedback_auto_subtitle),
                    checked = store.enableAutoLogUpload,
                    onCheckedChange = {
                        scope.launchUi {
                            SettingsRepository.updateSettings { s ->
                                s.copy(enableAutoLogUpload = it)
                            }
                        }
                    },
                )

                Text(
                    text = stringResource(Res.string.settings_other),
                    modifier = Modifier.titleItemPadding(),
                    style = MaterialTheme.typography.titleSmall,
                    color = MaterialTheme.colorScheme.primary,
                )

                GkSettingItem(
                    title = stringResource(Res.string.settings_interface),
                    onClick = { mainVm.navigator.navigate(InterfaceSettingsRoute) },
                )
                GkSettingItem(
                    title = stringResource(Res.string.backup_restore),
                    onClick = {
                        vm.setBackupDialog(BackupDialog.Main)
                    },
                )
                GkSettingItem(
                    title = stringResource(Res.string.advanced_settings),
                    onClick = {
                        mainVm.navigator.navigate(AdvancedPageRoute)
                    },
                )
                GkSettingItem(
                    title = stringResource(Res.string.help_center_title),
                    subtitle = stringResource(Res.string.help_center_subtitle),
                    onClick = { mainVm.navigator.navigate(HelpCenterRoute) },
                )
                GkSettingItem(
                    title = stringResource(Res.string.about_title),
                    onClick = {
                        mainVm.navigator.navigate(AboutRoute)
                    },
                )

                GkPageBottomSpace()
            }
        },
    )
}
