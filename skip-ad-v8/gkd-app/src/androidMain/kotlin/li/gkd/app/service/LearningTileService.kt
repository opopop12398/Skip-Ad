package li.gkd.app.service

import kotlinx.coroutines.flow.Flow
import li.gkd.app.learning.LearningModule
import li.gkd.app.util.ToastUtils

/**
 * 快照学习磁贴：一键开/关「快照」悬浮球（下拉通知栏快速抓取——
 * 遇到需要自定义规则的场景时不必先进应用）。与快照页的「快照」磁贴
 * （GKD 快照模块：拍屏存档供检查/分享）互不影响，本磁贴只服务于建规则。
 */
class LearningTileService : BaseTileService() {
    override val activeFlow: Flow<Boolean> = LearningModule.active

    override fun onTileClick() {
        // 关闭优先，不因模式已变化或权限已收回而挡住退出。
        if (LearningModule.active.value) {
            LearningModule.stop("已退出快照学习")
            LearningModule.forceClear()
            return
        }
        LearningModule.gate()?.let { ToastUtils.show(it); return }
        LearningModule.start()?.let { ToastUtils.show(it) }
    }
}
