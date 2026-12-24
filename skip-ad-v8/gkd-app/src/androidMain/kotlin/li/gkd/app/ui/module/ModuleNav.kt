package li.gkd.app.ui.module

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import kotlin.math.roundToInt

/**
 * 页内切页容器（v2.1.67）。
 *
 * 规则 / 应用 / 白名单模块的主页与子页此前是 `when(page)` 直接替换——内容一帧跳变，
 * 没有方向感（用户实锤「进入退出有顿挫感」）。这里统一成短时滑移 + 淡入淡出：
 * 进更深的页时新页从右侧滑入、旧页向左让位；返回时反向。只动位移与透明度
 * （合成层属性），时长有界（进场 260ms / 退场 170ms），无常驻动画。
 */
@Composable
fun <T : Any> ModulePager(
    page: T,
    depth: (T) -> Int,
    modifier: Modifier = Modifier,
    content: @Composable (T) -> Unit,
) {
    AnimatedContent(
        targetState = page,
        modifier = modifier,
        transitionSpec = {
            val forward = depth(targetState) >= depth(initialState)
            val shiftIn = { full: Int -> (full * 0.14f).roundToInt() }
            val shiftOut = { full: Int -> (full * 0.08f).roundToInt() }
            val sign = if (forward) 1 else -1
            (
                slideInHorizontally(animationSpec = tween(ModuleMotion.pageEnter, easing = ModuleMotion.fluid)) { full -> sign * shiftIn(full) } +
                    fadeIn(animationSpec = tween(ModuleMotion.pageEnter - 40))
                ) togetherWith (
                slideOutHorizontally(animationSpec = tween(ModuleMotion.pageExit, easing = ModuleMotion.emphasized)) { full -> -sign * shiftOut(full) } +
                    fadeOut(animationSpec = tween(ModuleMotion.pageExit))
                )
        },
        label = "modulePager",
    ) { current -> content(current) }
}
