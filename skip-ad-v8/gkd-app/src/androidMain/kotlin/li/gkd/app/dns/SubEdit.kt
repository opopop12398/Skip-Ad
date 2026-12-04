package li.gkd.app.dns

/**
 * 订阅编辑的纯逻辑，跟弹窗分开以便单测：
 * 地址校验、名称兜底、改地址时把已下载的规则计数清零。
 */
object SubEdit {

    /** 返回错误文案；null 表示地址可用。 */
    fun checkUrl(url: String): String? = when {
        url.isBlank() -> "地址不能为空"
        !url.startsWith("http://") && !url.startsWith("https://") -> "地址要以 http:// 或 https:// 开头"
        // targetSdk 34 默认禁止明文流量：http:// 订阅会静默下载失败，还很像"规则是空的"。
        // 与其让用户对着空规则页猜原因，不如在保存时就挡下来并说清楚。
        url.startsWith("http://") && !isLocal(url) -> "Android 默认禁止明文 HTTP，请改用 https://"
        url.length > 2048 -> "地址过长"
        else -> null
    }

    private fun isLocal(url: String): Boolean = runCatching {
        java.net.URI(url).host in setOf("localhost", "127.0.0.1", "::1")
    }.getOrDefault(false)

    /** 名称留空时用地址的 host 兜底，跟「添加订阅」保持同一套规则。 */
    fun nameFor(name: String, url: String): String =
        name.trim().ifBlank {
            runCatching { java.net.URI(url).host ?: "订阅" }.getOrDefault("订阅")
        }

    /**
     * 改一条订阅的名称 / 地址。
     * 地址变了就把 count 与 updatedAt 清零：旧规则属于旧地址，不能算在新地址头上；
     * 只改名时保留下载状态。返回新列表与「地址是否变了」，后者决定要不要立刻重下。
     */
    fun apply(
        list: List<SubEntry>,
        id: String,
        name: String,
        url: String
    ): Pair<List<SubEntry>, Boolean> {
        val old = list.firstOrNull { it.id == id } ?: return list to false
        val urlChanged = old.url != url
        val next = list.map {
            if (it.id != id) it
            else if (urlChanged) it.copy(name = name, url = url, count = 0, updatedAt = 0L)
            else it.copy(name = name)
        }
        return next to urlChanged
    }
}
