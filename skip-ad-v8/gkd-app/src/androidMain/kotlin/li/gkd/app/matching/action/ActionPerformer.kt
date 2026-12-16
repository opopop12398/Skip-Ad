package li.gkd.app.matching.action

import android.accessibilityservice.GestureDescription
import android.graphics.Path
import android.graphics.Rect
import android.view.ViewConfiguration
import android.view.accessibility.AccessibilityNodeInfo
import kotlin.time.Duration.Companion.milliseconds
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import li.gkd.app.data.calc
import li.gkd.app.logging.LogUtils
import li.gkd.app.matching.diagnostics.MatchActionOperation
import li.gkd.app.matching.diagnostics.MatchActionTarget
import li.gkd.app.matching.diagnostics.MatchStage
import li.gkd.app.matching.diagnostics.diagnosticText
import li.gkd.app.matching.diagnostics.observeActionOperation
import li.gkd.app.model.ActionResult
import li.gkd.app.priv.privilegeContextFlow
import li.gkd.app.priv.toHidden
import li.gkd.app.service.A11yService
import li.gkd.app.service.TrackService
import li.gkd.app.settings.SettingsRepository
import li.gkd.app.subscription.PositionCalculationException
import li.gkd.app.subscription.PositionError
import li.gkd.app.subscription.RawSubscription
import li.gkd.app.util.ScreenUtils

private fun a11yGestureFallback(): A11yService? =
    if (SettingsRepository.settings.value.useA11y) A11yService.instance else null

/**
 * v2.1.44：可靠点击手势时长（#2921 第三重根因——短手势不注册）。
 *
 * ViewConfiguration.getTapTimeout() 在多数设备返回 100ms——Xiaomi
 * Android 17（HyperOS 2）实测该时长无障碍手势派发后系统不注册为点击
 * （快照在案：坐标已命中跳过钮位置却零效果，多轮 not_triggered_after_click
 * 形态）。GKD 上游同款问题的社区结论一致：GestureDescription 单点 stroke
 * 时长过短在新 ROM 手势识别器上被丢弃。150ms 下限对齐 GKD 隐性默认与
 * 长按阈值的舒适区间——点击语义不变（<500ms 均为单击），仅抬高最短时长
 * 保证注册率。特权通道（Shizuku/ROOT）不受影响（tap 走 input 命令，
 * duration 仅透传长按语义）。
 */
private fun reliableTapDurationMillis(): Long =
    maxOf(ViewConfiguration.getTapTimeout().toLong(), 150L)

/**
 * v2.1.43：特权输入「尝试过但失败」不再直接判负——回退无障碍手势补发
 * （#2870/#2915 实锤根因：微信小程序弹窗/公众号文章内广告多次
 * clickCenter action_failed——特权通道在场（Shizuku 授权设备）时
 * privilege.tap 抳 IOException 返回 false，旧实现 `privilege?.tap() ?:
 * gesture` 的 elvis 只在 null（无权限未尝试）时走手势，false 直接判负、
 * 点击失败广告不跳——「无障碍也开了、Shizuku 也授权了、也不在白名单
 * 还是不跳」的引擎侧病灶）。
 *
 * 语义（与 PrivilegeContext.injectInputIfPermitted 三态对齐）：
 * · true  = 特权注入成功，直接成功；
 * · null  = 无注入权限（未尝试）——走无障碍手势（旧语义）；
 * · false = 尝试过但失败（Shizuku 进程僵死/SELinux 拒绝/瞬态 IO）——
 *           【新增】降级无障碍手势补一发，仍失败才判负。
 * 手势回退同守 useA11y 开关与 A11yService.instance 在场性。 */
private suspend fun privilegedTapOrGesture(
    x: Float,
    y: Float,
    durationMillis: Long,
): Boolean {
    val privilege = privilegeContextFlow.value
    val privileged =
        privilege?.let {
            observeActionOperation("PrivilegedTap") {
                it.tap(x, y, durationMillis)
            }
        }
    if (privileged == true) return true
    if (privileged == false) {
        LogUtils.w("特权 tap 失败（Shizuku 通道 IO 异常）——回退无障碍手势补发")
    }
    return a11yGestureFallback()?.let { service ->
        val gestureDescription =
            GestureDescription.Builder()
                .addStroke(
                    GestureDescription.StrokeDescription(
                        Path().apply { moveTo(x, y) },
                        0,
                        durationMillis,
                    ),
                )
                .build()
        service.awaitGesture(gestureDescription)
    } ?: false
}

sealed class ActionPerformer(val action: String) {
    suspend fun perform(
        node: AccessibilityNodeInfo,
        locationProps: RawSubscription.LocationProps,
        captureInputs: Boolean = false,
    ): ActionResult =
        try {
            currentCoroutineContext()[MatchActionOperation]?.let { context ->
                val bounds = Rect()
                node.getBoundsInScreen(bounds)
                context.diagnostics.record(
                    context.operation.runId,
                    MatchStage.Action,
                    "action_target",
                    rule = context.operation.rule,
                    sessionId = context.operation.sessionId,
                    actionTarget =
                        MatchActionTarget(
                            node.windowId,
                            node.packageName?.toString(),
                            node.viewIdResourceName,
                            bounds.left,
                            bounds.top,
                            bounds.right,
                            bounds.bottom,
                            node.isVisibleToUser,
                            text = node.text.diagnosticText(),
                        ),
                )
            }
            performAction(node, locationProps, captureInputs)
        } catch (error: PositionCalculationException) {
            ActionResult(action, false, coordinateError = error.error)
        }

    protected abstract suspend fun performAction(
        node: AccessibilityNodeInfo,
        locationProps: RawSubscription.LocationProps,
        captureInputs: Boolean,
    ): ActionResult

    data object ClickNode : ActionPerformer("clickNode") {
        override suspend fun performAction(
            node: AccessibilityNodeInfo,
            locationProps: RawSubscription.LocationProps,
            captureInputs: Boolean,
        ): ActionResult {
            TrackService.addA11yNodePosition(node)
            return ActionResult(
                action = action,
                result =
                    observeActionOperation("AccessibilityNodeInfo.performAction:CLICK") {
                        node.performAction(AccessibilityNodeInfo.ACTION_CLICK)
                    },
                // v8.1.0：节点拒绝点击（不可点击/已失效）——类 8/10 细分
                failureKind = "node_action_rejected",
            )
        }
    }

    data object ClickCenter : ActionPerformer("clickCenter") {
        override suspend fun performAction(
            node: AccessibilityNodeInfo,
            locationProps: RawSubscription.LocationProps,
            captureInputs: Boolean,
        ): ActionResult {
            val position = calculateActionPosition(node, locationProps, captureInputs)
            val (x, y) = position
            coordinateBoundsFailure(action, position, "position")?.let {
                return it
            }
            // v8.0.8：坐标点击前目标校验——节点在匹配与执行之间可能被回收/不可见
            // （陈旧 bounds 会点到屏幕其他区域）。宁可失败不误点（失败会落库 action_failed）。
            // 位于坐标计算/越界检查之后：纯计算无副作用，拦截点在真正派发前。
            if (!node.isVisibleToUser) {
                return ActionResult(action = action, result = false, failureKind = "node_invisible")
            }
            TrackService.addXyPosition(x, y)
            // v2.1.44：reliableTapDurationMillis——≥150ms 防 Xiaomi Android 17
            // 短手势不注册（#2921 第三重根因；此前 getTapTimeout()=100ms）
            val durationMillis = reliableTapDurationMillis()
            // v2.1.43：特权 tap 失败回退无障碍手势（见 privilegedTapOrGesture
            // 头注释——#2870/#2915 action_failed 根治）
            val privilegeAbsent = privilegeContextFlow.value == null
            val gestureService = a11yGestureFallback()
            return ActionResult(
                action = action,
                result = privilegedTapOrGesture(x, y, durationMillis),
                position = x to y,
                // v8.1.0：无特权通道且无障碍手势回退缺失——类 10 细分
                failureKind =
                    if (privilegeAbsent && gestureService == null) "gesture_unavailable" else null,
            )
        }
    }

    data object Click : ActionPerformer("click") {
        override suspend fun performAction(
            node: AccessibilityNodeInfo,
            locationProps: RawSubscription.LocationProps,
            captureInputs: Boolean,
        ): ActionResult {
            if (node.isClickable) {
                val result = ClickNode.perform(node, locationProps, captureInputs)
                if (result.result) {
                    return result
                }
            }
            return ClickCenter.perform(node, locationProps, captureInputs)
        }
    }

    data object LongClickNode : ActionPerformer("longClickNode") {
        override suspend fun performAction(
            node: AccessibilityNodeInfo,
            locationProps: RawSubscription.LocationProps,
            captureInputs: Boolean,
        ): ActionResult {
            TrackService.addA11yNodePosition(node)
            return ActionResult(
                action = action,
                result =
                    observeActionOperation("AccessibilityNodeInfo.performAction:LONG_CLICK") {
                            node.performAction(AccessibilityNodeInfo.ACTION_LONG_CLICK)
                        }
                        .apply {
                            if (this) {
                                delay(LongClickCenter.LONG_DURATION.milliseconds)
                            }
                        },
                // v8.1.0：节点拒绝长按（不可长按/已失效）——类 8/10 细分
                failureKind = "node_action_rejected",
            )
        }
    }

    data object LongClickCenter : ActionPerformer("longClickCenter") {
        const val LONG_DURATION = 500L

        override suspend fun performAction(
            node: AccessibilityNodeInfo,
            locationProps: RawSubscription.LocationProps,
            captureInputs: Boolean,
        ): ActionResult {
            val position = calculateActionPosition(node, locationProps, captureInputs)
            val (x, y) = position
            // 某些系统的 ViewConfiguration.getLongPressTimeout() 返回 300 , 这将导致触发普通的 click 事件
            coordinateBoundsFailure(action, position, "position")?.let {
                return it
            }
            // v8.0.8：同 ClickCenter 的目标可见性校验（位于派发前，坐标错误路径优先）
            if (!node.isVisibleToUser) {
                return ActionResult(action = action, result = false, failureKind = "node_invisible")
            }
            TrackService.addXyPosition(x, y)
            // v2.1.43：长按同享特权失败回退（tap(x,y,LONG_DURATION) 的
            // IOException 面与单击同源——不再直接判负）
            val privilege = privilegeContextFlow.value
            val gestureService = a11yGestureFallback()
            val privileged =
                privilege?.let { p ->
                    observeActionOperation("PrivilegedLongPress") {
                        p.tap(x, y, LONG_DURATION)
                    }
                }
            if (privileged == false) {
                LogUtils.w("特权长按失败（Shizuku 通道 IO 异常）——回退无障碍手势补发")
            }
            val result =
                when (privileged) {
                    true -> true
                    false, null -> gestureService?.awaitSwipe(x, y, x, y, LONG_DURATION) == true
                }
            return ActionResult(
                action = action,
                result = result,
                position = x to y,
                // v8.1.0：无特权通道且无障碍手势回退缺失——类 10 细分
                failureKind =
                    if (privilege == null && gestureService == null) "gesture_unavailable" else null,
            )
        }
    }

    data object LongClick : ActionPerformer("longClick") {
        override suspend fun performAction(
            node: AccessibilityNodeInfo,
            locationProps: RawSubscription.LocationProps,
            captureInputs: Boolean,
        ): ActionResult {
            if (node.isLongClickable) {
                val result = LongClickNode.perform(node, locationProps, captureInputs)
                if (result.result) {
                    return result
                }
            }
            return LongClickCenter.perform(node, locationProps, captureInputs)
        }
    }

    data object Back : ActionPerformer("back") {
        override suspend fun performAction(
            node: AccessibilityNodeInfo,
            locationProps: RawSubscription.LocationProps,
            captureInputs: Boolean,
        ): ActionResult {
            return ActionResult(
                action = action,
                result = performActionBack(),
            )
        }
    }

    data object None : ActionPerformer("none") {
        override suspend fun performAction(
            node: AccessibilityNodeInfo,
            locationProps: RawSubscription.LocationProps,
            captureInputs: Boolean,
        ): ActionResult {
            return ActionResult(
                action = action,
                result = true,
            )
        }
    }

    data object Swipe : ActionPerformer("swipe") {
        override suspend fun performAction(
            node: AccessibilityNodeInfo,
            locationProps: RawSubscription.LocationProps,
            captureInputs: Boolean,
        ): ActionResult {
            val rect = node.toHidden.boundsInScreen
            val swipeArg =
                locationProps.swipeArg
                    ?: return ActionResult(
                        action = action,
                        result = false,
                        failureKind = "swipe_arg_missing",
                    )
            val screenSize = ScreenUtils.getSize()
            val startP = swipeArg.start.calc(rect, "swipeArg.start", captureInputs, screenSize)
            val endP = swipeArg.end?.calc(rect, "swipeArg.end", captureInputs, screenSize) ?: startP
            val startX = startP.first
            val startY = startP.second
            val endX = endP.first
            val endY = endP.second
            coordinateBoundsFailure(action, startP, "swipeArg.start", endP)?.let {
                return it
            }
            coordinateBoundsFailure(action, endP, "swipeArg.end")?.let {
                return it
            }
            TrackService.addSwipePosition(startX, startY, endX, endY, swipeArg.duration)
            val injected =
                privilegeContextFlow.value?.let { privilege ->
                    observeActionOperation("PrivilegedSwipe") {
                        privilege.swipe(startX, startY, endX, endY, swipeArg.duration)
                    }
                }
            // v2.1.43：滑动同享特权失败回退（injected=false 不再直接判负）
            if (injected == false) {
                LogUtils.w("特权滑动失败（Shizuku 通道 IO 异常）——回退无障碍手势补发")
            }
            return if (injected == true) {
                ActionResult(
                    action = action,
                    result = true,
                    shell = true,
                    position = endX to endY,
                )
            } else {
                ActionResult(
                    action = action,
                    result =
                        a11yGestureFallback()
                            ?.awaitSwipe(
                                startX,
                                startY,
                                endX,
                                endY,
                                swipeArg.duration,
                            ) == true,
                    position = endX to endY,
                )
            }
        }
    }

    companion object {
        private val allSubObjects by lazy {
            arrayOf(
                ClickNode,
                ClickCenter,
                Click,
                LongClickNode,
                LongClickCenter,
                LongClick,
                Back,
                None,
                Swipe,
            )
        }

        fun getAction(action: String?): ActionPerformer {
            return allSubObjects.find { it.action == action } ?: Click
        }
    }
}

private fun calculateActionPosition(
    node: AccessibilityNodeInfo,
    locationProps: RawSubscription.LocationProps,
    captureInputs: Boolean,
): Pair<Float, Float> {
    val rect = node.toHidden.boundsInScreen
    return locationProps.position?.calc(rect, captureInputs = captureInputs)
        ?: (((rect.right + rect.left) / 2f) to ((rect.bottom + rect.top) / 2f))
}

private fun coordinateBoundsFailure(
    action: String,
    position: Pair<Float, Float>,
    field: String,
    resultPosition: Pair<Float, Float> = position,
): ActionResult? =
    if (ScreenUtils.contains(position.first, position.second)) null
    else
        ActionResult(
            action = action,
            result = false,
            position = resultPosition,
            coordinateError = PositionError(field, "COORDINATE_OUT_OF_BOUNDS"),
        )
