package li.gkd.app.ui.module

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Text
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import li.gkd.app.learning.ActionKind
import li.gkd.app.learning.GkdRuleDocument
import li.gkd.app.learning.LearnedRule
import li.gkd.app.learning.SkipType

internal fun ruleActionLabel(kind: ActionKind): String = when (kind) {
    ActionKind.CLICK -> "点击"
    ActionKind.CLICK_NODE -> "节点点击"
    ActionKind.CLICK_CENTER -> "中心点击"
    ActionKind.LONG_CLICK -> "长按"
    ActionKind.LONG_CLICK_NODE -> "节点长按"
    ActionKind.LONG_CLICK_CENTER -> "中心长按"
    ActionKind.BACK -> "返回"
    ActionKind.SWIPE_LEFT, ActionKind.SWIPE_ARG -> "滑动"
    else -> "未支持"
}

/** 等宽可单选芯片（表单三列栅格用）。 */
@Composable
private fun FormChip(text: String, selected: Boolean, enabled: Boolean, modifier: Modifier, onClick: () -> Unit) {
    val c = mc
    val shape = RoundedCornerShape(16.dp)
    Box(
        modifier =
            modifier
                .clip(shape)
                .background(if (selected) c.actionPillBg else c.choicePillBg)
                .clickable(enabled = enabled, role = androidx.compose.ui.semantics.Role.RadioButton, onClick = onClick)
                .padding(vertical = 12.dp, horizontal = 8.dp),
        contentAlignment = androidx.compose.ui.Alignment.Center,
    ) {
        Text(
            text,
            fontSize = 13.sp,
            fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
            color = if (selected) c.accentText else c.choicePillText,
            maxLines = 1,
        )
    }
}

@Composable
internal fun RuleActionChoices(
    kind: ActionKind,
    direction: String,
    enabled: Boolean = true,
    onKind: (ActionKind) -> Unit,
    onDirection: (String) -> Unit,
    region: Boolean = false,
) {
    val actions = if (region) listOf(ActionKind.CLICK_CENTER, ActionKind.BACK)
        else listOf(ActionKind.CLICK, ActionKind.CLICK_NODE, ActionKind.CLICK_CENTER, ActionKind.LONG_CLICK,
            ActionKind.LONG_CLICK_NODE, ActionKind.LONG_CLICK_CENTER, ActionKind.BACK, ActionKind.SWIPE_ARG)
    actions.chunked(3).forEach { row ->
        Row(Modifier.fillMaxWidth().padding(bottom = 6.dp), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            row.forEach { action ->
                FormChip(ruleActionLabel(action), kind == action, enabled, Modifier.weight(1f)) { onKind(action) }
            }
        }
    }
    if (kind == ActionKind.SWIPE_ARG || kind == ActionKind.SWIPE_LEFT) {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            listOf("up" to "上滑", "down" to "下滑", "left" to "左滑", "right" to "右滑").forEach { (key, label) ->
                FormChip(label, direction == key, enabled, Modifier.weight(1f)) { onDirection(key) }
            }
        }
    }
}

/** 只转换旧版自动生成的备注，不改用户填写的内容或磁盘上的规则。 */
internal fun customRuleTitle(note: String): String {
    val type = SkipType.entries.firstOrNull { note == "演示学习 · ${it.label} · 用户确认" }
    return if (type == null) note else "${type.label} · 已确认"
}

/** 手动创建、快照确认和已保存规则编辑共用字段（全字段表单）。 */
@Composable
internal fun CustomRuleFields(original: LearnedRule, edit: GkdRuleDocument.CustomEdit, enabled: Boolean,
    allowCoordinate: Boolean = false, onChange: (GkdRuleDocument.CustomEdit) -> Unit) {
    val c = mc
    val saving = !enabled
    val targets = edit.targets
    val note = edit.note
    val delay = edit.delay
    val skipType = edit.skipType ?: original.skipType
    val excludeMatches = edit.excludeMatches.orEmpty()
    val excludeAllMatches = edit.excludeAllMatches.orEmpty()
    val activityIds = edit.activityIds.orEmpty()
    val matchTime = edit.matchTime.orEmpty()
    val matchDelay = edit.matchDelay.orEmpty()
    val actionMaximum = edit.actionMaximum.orEmpty()
    val actionCd = edit.actionCd.orEmpty()
    val actionName = edit.action.orEmpty()
    val swipeDirection = edit.swipeDirection ?: "left"
    val swipeDuration = edit.swipeDuration ?: "300"
    val resetMatch = edit.resetMatch ?: "activity"
    Column(verticalArrangement = Arrangement.spacedBy(ModuleSpace.rulesGap)) {
        val fieldColors = OutlinedTextFieldDefaults.colors(
            focusedBorderColor = c.accent,
            unfocusedBorderColor = c.accent.copy(alpha = .35f),
            focusedContainerColor = Color.Transparent,
            unfocusedContainerColor = Color.Transparent,
            cursorColor = c.accent
        )
        val fieldShape = RoundedCornerShape(14.dp)
        Text("规则信息", color = c.accentText, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
        OutlinedTextField(note, { onChange(edit.copy(note = it)) }, label = { Text("备注") }, shape = fieldShape, colors = fieldColors,
            modifier = Modifier.fillMaxWidth(), enabled = !saving, singleLine = true)

        Text("分类", color = c.accentText, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
        SkipType.entries.chunked(3).forEach { row ->
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                row.forEach { type ->
                    FormChip(type.label, skipType == type.key, enabled, Modifier.weight(1f)) {
                        onChange(GkdRuleDocument.changeType(edit, original.skipType, type))
                    }
                }
                repeat(3 - row.size) { androidx.compose.foundation.layout.Spacer(Modifier.weight(1f)) }
            }
        }

        Text("匹配条件", color = c.accentText, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
        val coordinateMode = allowCoordinate && (!edit.positionX.isNullOrBlank() || !edit.positionY.isNullOrBlank())
        OutlinedTextField(targets, { onChange(edit.copy(targets = it)) }, label = { Text("匹配目标（GKD 选择器）") },
            shape = fieldShape, colors = fieldColors, modifier = Modifier.fillMaxWidth(), minLines = 2, maxLines = 5,
            enabled = !saving, readOnly = original.learnedRegion || coordinateMode)
        Text(if (original.learnedRegion) {
            if (original.contextSelectors.isEmpty()) "快照已固定页面与屏幕坐标落点（不绑定素材文案，换开屏创意也会触发；默认延迟 300ms、最多 3 次重试）；次数与重置方式可在下方修改。"
            else "快照已固定页面、标识和目标；次数与重置方式可在下方修改。页面标识：${original.contextSelectors.joinToString()}"
        } else "备选目标每行一个。原有前置条件保留；只能编辑最终目标。", color = c.textSecondary, fontSize = 11.sp)
        OutlinedTextField(excludeMatches, { onChange(edit.copy(excludeMatches = it)) }, label = { Text("排除目标 excludeMatches（可选）") },
            shape = fieldShape, colors = fieldColors, modifier = Modifier.fillMaxWidth(), minLines = 1, maxLines = 3, enabled = !saving)
        OutlinedTextField(excludeAllMatches, { onChange(edit.copy(excludeAllMatches = it)) }, label = { Text("排除规则 excludeAllMatches（可选）") },
            shape = fieldShape, colors = fieldColors, modifier = Modifier.fillMaxWidth(), minLines = 1, maxLines = 3, enabled = !saving)
        OutlinedTextField(activityIds, { onChange(edit.copy(activityIds = it)) }, label = { Text(if (original.learnedRegion) "快照限定页面" else "限定页面 ActivityId（可选，每行一个）") },
            shape = fieldShape, colors = fieldColors, modifier = Modifier.fillMaxWidth(), minLines = 1, maxLines = 3, enabled = !saving, readOnly = original.learnedRegion)

        Text("执行动作", color = c.accentText, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
        val actionKind = when (actionName) {
            "clickNode" -> ActionKind.CLICK_NODE
            "clickCenter" -> ActionKind.CLICK_CENTER
            "longClick" -> ActionKind.LONG_CLICK
            "longClickNode" -> ActionKind.LONG_CLICK_NODE
            "longClickCenter" -> ActionKind.LONG_CLICK_CENTER
            "back" -> ActionKind.BACK
            "swipe" -> ActionKind.SWIPE_ARG
            else -> ActionKind.CLICK
        }
        RuleActionChoices(actionKind, swipeDirection, enabled, { kind ->
            if (enabled) onChange(edit.copy(action = when (kind) {
                ActionKind.CLICK -> "click"
                ActionKind.CLICK_NODE -> "clickNode"
                ActionKind.CLICK_CENTER -> "clickCenter"
                ActionKind.LONG_CLICK -> "longClick"
                ActionKind.LONG_CLICK_NODE -> "longClickNode"
                ActionKind.LONG_CLICK_CENTER -> "longClickCenter"
                ActionKind.BACK -> "back"
                ActionKind.SWIPE_ARG, ActionKind.SWIPE_LEFT -> "swipe"
                else -> actionName
            }))
        }, { if (enabled) onChange(edit.copy(swipeDirection = it)) }, region = original.learnedRegion)
        if (actionName == "swipe") {
            OutlinedTextField(swipeDuration, { onChange(edit.copy(swipeDuration = it.filter(Char::isDigit))) },
                label = { Text("滑动时长（毫秒）") }, shape = fieldShape, colors = fieldColors,
                modifier = Modifier.fillMaxWidth(), singleLine = true, enabled = !saving)
        }

        if (allowCoordinate) {
            val positionX = edit.positionX.orEmpty()
            val positionY = edit.positionY.orEmpty()
            fun updateCoordinate(x: String, y: String) {
                val hasCoordinate = x.isNotBlank() || y.isNotBlank()
                onChange(edit.copy(
                    positionX = x,
                    positionY = y,
                    action = if (hasCoordinate) "clickCenter" else edit.action,
                    actionMaximum = if (hasCoordinate && actionMaximum.isBlank()) "1" else edit.actionMaximum,
                    actionCd = if (hasCoordinate && actionCd.isBlank()) "1500" else edit.actionCd,
                    resetMatch = if (hasCoordinate) "activity" else edit.resetMatch,
                ))
            }
            Text("强制坐标点击（高级）", modifier = Modifier.padding(top = ModuleSpace.groupAfter),
                lineHeight = 18.sp, color = c.accentText, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(
                    positionX,
                    { raw -> updateCoordinate(raw.filter { it.isDigit() || it == '.' }.take(5), positionY) },
                    label = { Text("横坐标 %（0-100）") }, placeholder = { Text("留空关闭") },
                    shape = fieldShape, colors = fieldColors, modifier = Modifier.weight(1f),
                    singleLine = true, enabled = !saving,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                )
                OutlinedTextField(
                    positionY,
                    { raw -> updateCoordinate(positionX, raw.filter { it.isDigit() || it == '.' }.take(5)) },
                    label = { Text("纵坐标 %（0-100）") }, placeholder = { Text("留空关闭") },
                    shape = fieldShape, colors = fieldColors, modifier = Modifier.weight(1f),
                    singleLine = true, enabled = !saving,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                )
            }
            Text("留空 = 按上方匹配目标正常点击。填写后以屏幕根节点为基准固定点击屏幕百分比位置（例如 92 / 50 = 右侧中间），自动使用「中心点击」，默认最多次数 1、冷却 1500ms、页面切换重置；建议同时填写「限定页面 ActivityId」缩小作用范围，避免同应用其它页面误点。",
                color = c.textSecondary, fontSize = 11.sp, lineHeight = 16.sp)
        }

        Text("生效条件与次数", modifier = Modifier.padding(top = ModuleSpace.groupAfter),
            lineHeight = 18.sp, color = c.accentText, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedTextField(matchTime, { onChange(edit.copy(matchTime = it.filter(Char::isDigit))) },
                label = { Text("匹配窗口（毫秒）") }, placeholder = { Text("不限") }, shape = fieldShape, colors = fieldColors,
                modifier = Modifier.weight(1f), singleLine = true, enabled = !saving)
            OutlinedTextField(matchDelay, { onChange(edit.copy(matchDelay = it.filter(Char::isDigit))) },
                label = { Text("匹配延迟（毫秒）") }, placeholder = { Text("无") }, shape = fieldShape, colors = fieldColors,
                modifier = Modifier.weight(1f), singleLine = true, enabled = !saving)
        }
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedTextField(actionMaximum, { onChange(edit.copy(actionMaximum = it.filter(Char::isDigit))) },
                label = { Text("最多次数") }, placeholder = { Text("不限") }, shape = fieldShape, colors = fieldColors,
                modifier = Modifier.weight(1f), singleLine = true, enabled = !saving)
            OutlinedTextField(actionCd, { onChange(edit.copy(actionCd = it.filter(Char::isDigit))) },
                label = { Text("动作冷却（毫秒）") }, placeholder = { Text("默认") }, shape = fieldShape, colors = fieldColors,
                modifier = Modifier.weight(1f), singleLine = true, enabled = !saving)
        }
        OutlinedTextField(delay, { onChange(edit.copy(delay = it.filter(Char::isDigit))) }, label = { Text("动作延迟（毫秒）") },
            placeholder = { Text("继承") }, shape = fieldShape, colors = fieldColors,
            modifier = Modifier.fillMaxWidth(), singleLine = true, enabled = !saving)
        Text("次数重置", color = c.accentText, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            listOf("activity" to "页面切换", "app" to "应用重开", "match" to "重新匹配").forEach { (key, label) ->
                FormChip(label, resetMatch == key, !saving, Modifier.weight(1f)) { onChange(edit.copy(resetMatch = key)) }
            }
        }
        Text("同页弹窗会再次出现时，可清空「最多次数」以继承组设置（组也未限制则不限），并保留动作冷却；填 0 表示禁用。", color = c.textSecondary, fontSize = 11.sp)
        Text("页面切换：页面身份变化时重置；应用重开：重新进入应用时重置；重新匹配：规则退出适用范围后再次进入时重置，不是按钮消失后重现。", color = c.textSecondary, fontSize = 11.sp, lineHeight = 16.sp)
        Text("留空表示继承规则组设置；改动只写入当前规则，前置条件、组作用域及共享状态保持原样。", color = c.textSecondary, fontSize = 11.sp)
    }
}
