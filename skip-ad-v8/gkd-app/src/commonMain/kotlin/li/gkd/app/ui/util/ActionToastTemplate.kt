package li.gkd.app.ui.util

object ActionToastTemplate {
    fun render(template: String, ruleName: String, groupName: String, count: Long): String =
        template
            .replace($$"${1}", ruleName)
            .replace($$"${2}", groupName)
            .replace($$"${3}", count.toString())

    /**
     * v2.1.17 多条随机选取（用户反馈 #2195 追加「一次添加多个，每次随机显示」）：
     * 模板按行拆分（\n 分隔，每行一条自定义文案），随机返回其中一条非空行。
     * 单行模板（v2.1.16 及以前的存量数据）恒返回原值——完全向后兼容；
     * 全空白模板原样返回（调用方按默认文案兜底）。
     */
    fun pick(template: String): String {
        val lines = template.split('\n').map { it.trim() }.filter { it.isNotEmpty() }
        if (lines.size <= 1) return template
        return lines[kotlin.random.Random.nextInt(lines.size)]
    }
}
