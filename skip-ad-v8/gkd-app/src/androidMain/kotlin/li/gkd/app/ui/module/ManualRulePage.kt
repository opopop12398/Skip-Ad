package li.gkd.app.ui.module

import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import li.gkd.app.learning.ActionKind
import li.gkd.app.learning.GkdRuleDocument
import li.gkd.app.learning.LearnedRule
import li.gkd.app.learning.LearningRuleStore
import li.gkd.app.learning.RuleCategory
import li.gkd.app.learning.RuleSource
import li.gkd.app.learning.SkipType

/**
 * 手动创建自定义规则（v2.1.75 #3631/#3633）。
 *
 * 与参考实现 v2.6.192「创建规则」页对齐：不依赖快照采集，用户可直接填写
 * GKD 选择器 / 文案 / 控件 ID；也可用「强制坐标点击」填写屏幕百分比
 * （0-100），自动转成中心点击 + 最多次数 1 + 冷却 1500ms，仍要求匹配目标
 * 或页面 Activity 作为触发条件。
 */
@Composable
internal fun ManualRulePage(
    pkg: String,
    appName: String,
    onBack: () -> Unit,
    onSaved: () -> Unit,
) {
    val c = mc
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val label = remember(pkg, appName) {
        appName.ifBlank {
            runCatching {
                val pm = context.packageManager
                pm.getApplicationLabel(pm.getApplicationInfo(pkg, 0)).toString()
            }.getOrDefault(pkg)
        }
    }
    val original = remember(pkg) {
        LearnedRule(
            id = "manual:$pkg:draft", source = RuleSource.USER, category = RuleCategory.INAPP,
            pkg = pkg, appName = label, matchSelector = "", skipType = SkipType.OTHER.key,
            note = "", actionKind = ActionKind.CLICK, resetMatch = "activity",
        )
    }
    var edit by remember(pkg) {
        mutableStateOf(
            GkdRuleDocument.CustomEdit(
                targets = "", note = "", delay = "", skipType = SkipType.OTHER.key,
                action = "click", actionMaximum = "1", actionCd = "1000", resetMatch = "activity",
            )
        )
    }
    var saving by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    val scroll = rememberLazyListState()
    BackHandler(enabled = !saving) { onBack() }
    fun save() {
        if (saving) return
        val x = edit.positionX.orEmpty().trim()
        val y = edit.positionY.orEmpty().trim()
        val hasCoordinate = x.isNotBlank() || y.isNotBlank()
        if (!hasCoordinate && edit.targets.isBlank()) {
            error = "请填写匹配目标（GKD 选择器），或填写强制坐标百分比"
            return
        }
        if (hasCoordinate && (x.isBlank() || y.isBlank())) {
            error = "强制坐标点击需同时填写横坐标和纵坐标"
            return
        }
        saving = true
        error = null
        scope.launch {
            try {
                LearningRuleStore.createManual(pkg, label, edit)
                Toast.makeText(context, "已保存；请确认该规则开关已开启", Toast.LENGTH_LONG).show()
                onSaved()
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (e: Exception) {
                error = e.message ?: "保存失败，请检查规则"
            } finally {
                saving = false
            }
        }
    }
    Column(Modifier.fillMaxSize().navigationBarsPadding().imePadding()) {
        SubpageBar("手动创建规则", onBack = { if (!saving) onBack() })
        LazyColumn(
            Modifier.fillMaxSize(),
            state = scroll,
            contentPadding = PaddingValues(start = ModuleSpace.page, end = ModuleSpace.page, top = ModuleSpace.card, bottom = ModuleSpace.card),
            verticalArrangement = Arrangement.spacedBy(ModuleSpace.rulesGap),
        ) {
            item(key = "app") {
                LSCard {
                    Text(label, fontSize = 16.sp, fontWeight = FontWeight.SemiBold, color = c.textHeading)
                    Spacer(Modifier.height(2.dp))
                    Text(pkg, fontSize = 12.sp, color = c.textTertiary)
                    Spacer(Modifier.height(ModuleSpace.item))
                    SubpageIntro("快照无法确认页面归属时的备用入口：可直接填写 GKD 选择器 / 文案 / 控件 ID，或填写强制坐标百分比（0-100）。保存后立即生效；优先使用快照学习生成更精准的规则。")
                }
            }
            item(key = "form") {
                LSCard {
                    CustomRuleFields(original, edit, !saving, allowCoordinate = true) { edit = it }
                }
            }
            error?.let { message ->
                item(key = "error") {
                    Text(message, color = c.warn, fontSize = 13.sp, lineHeight = 18.sp)
                }
            }
        }
        Row(
            Modifier.fillMaxWidth().padding(horizontal = ModuleSpace.page, vertical = ModuleSpace.item),
            horizontalArrangement = Arrangement.spacedBy(10.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            ModuleButton(text = "取消", enabled = !saving, modifier = Modifier.weight(1f)) { onBack() }
            ModuleButton(
                text = if (saving) "正在保存…" else "确认保存",
                primary = true,
                enabled = !saving,
                modifier = Modifier.weight(1f),
            ) { save() }
        }
    }
}
