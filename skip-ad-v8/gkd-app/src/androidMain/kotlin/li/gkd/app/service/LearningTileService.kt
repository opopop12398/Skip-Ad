package li.gkd.app.service

import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import li.gkd.app.learning.LearningOverlay
import li.gkd.app.util.ToastUtils

/**
 * v2.1.57 快照学习磁贴：一键开/关「快照」悬浮球（下拉通知栏快速抓取——
 * 遇到需要自定义规则的场景时不必先进应用）。与快照页的「快照」磁贴
 * （GKD 快照模块：拍屏存档供检查/分享）互不影响，本磁贴只服务于建规则。
 */
class LearningTileService : BaseTileService() {
    override val activeFlow: Flow<Boolean> =
        flow {
            emit(LearningOverlay.active.value)
        }

    override fun onTileClick() {
        if (LearningOverlay.active.value) {
            LearningOverlay.stop("已退出快照学习")
        } else {
            LearningOverlay.start()?.let { ToastUtils.show(it) }
        }
    }
}
