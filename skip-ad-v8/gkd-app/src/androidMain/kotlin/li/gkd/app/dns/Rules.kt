package li.gkd.app.dns

/**
 * 规则引擎：只吃 AdGuard/常见 hosts 列表里真正有用的那部分语法。
 *
 * 支持：
 *   ||example.com^        域名及所有子域拦截
 *   @@||good.example.com^ 例外（放行）
 *   example.com           裸域名
 *   0.0.0.0 example.com   hosts 格式
 * 另支持 * 通配（如 ||*-reading-ad.example.com^、||ads*.adcdn.com^）：
 *   含 * 的规则编译成正则匹配，与上面按标签截断的 HashSet 匹配并存。
 * 丢弃：注释（! 和 #）、## 外观规则、正则、带条件限定的 `$options`，以及所有带路径
 *   （`||a.com/ads`、`|http://a.com/b|`）或端口（`||a.com:8080^`）的规则 —— 后两类在
 *   DNS 层只能退化成「拦整个域」，宁可整条不生效，也不把影响面放大。
 * `$options` 不是一律忽略：`important` / `all` 不改变作用域，截断后继续用；
 * `denyallow=a.com|b.com` 也能表达（拦这个域、这几个子域除外，见 [RuleEngine.DenySet]）；
 * 其余带条件限定的整条丢弃（见 [RuleOptions]）。
 *
 * 分层：规则按来源分成若干层，从高优先级到低优先级判定。
 * 同一层内例外永远先于拦截；层与层之间，高优先级层先给结论 ——
 * 也就是「自定义规则 > 关键域名放行 > 内置策略 > 订阅（列表越靠上越高）」。
 * 内置策略在「过滤订阅」页是置顶且不可拖动的，所以它在引擎里也真的排在订阅之前，
 * 任何订阅都压不过它；订阅之间仍然按拖动顺序决定优先级。
 *
 * 匹配方式：把 QNAME 按标签逐级截断去查 HashSet，一次查询最多几次哈希，十万级规则也很轻。
 */
class RuleEngine {

    companion object {
        /** 自定义规则层的标识。 */
        const val TAG_CUSTOM = "custom"

        /** 内置策略层的标识。 */
        const val TAG_BUILTIN = "builtin"

        /**
         * 关键域名放行层。它只有例外、不会有拦截结论，
         * 所以永远不会成为某次拦截的归属层，只是分层时占一个位置。
         */
        const val TAG_CRITICAL = "critical"

        /**
         * 通配符匹配，`*` 匹配任意一串字符（含空串）。经典双指针贪心，线性时间、不回溯。
         * 遇到 `*` 时记住它和当时的 host 位置；后续失配就把 host 指针回退一格再试，
         * 直到 `*` 把剩余字符都吃掉。多个连续 `*` 也只会各自记一次，不会爆炸。
         */
        internal fun wildcardMatch(pattern: String, host: String): Boolean {
            var p = 0
            var h = 0
            var star = -1
            var retry = 0
            while (h < host.length) {
                if (p < pattern.length && pattern[p] == host[h]) {
                    p++
                    h++
                } else if (p < pattern.length && pattern[p] == '*') {
                    star = p++
                    retry = h
                } else if (star >= 0) {
                    p = star + 1
                    h = ++retry
                } else {
                    return false
                }
            }
            while (p < pattern.length && pattern[p] == '*') p++
            return p == pattern.length
        }
    }

    /**
     * 一层里的通配规则（含 `*` 的规则）。
     *
     * 通配只能逐条匹配。按 AdGuard DNS filter 的真实比例（19 万条里 405 条通配），
     * 全表扫一遍约 60µs，而 19 万条域名规则走 HashSet 只要 0.2µs ——
     * 一条未命中的普通网站查询，成本几乎全耗在这几百条通配规则上。
     *
     * `A*B` 形式的规则要求 host 以 B 结尾（`*` 可以匹配任意字符，包括空），
     * 所以按 B 建索引：查询时只对 host 的标签边界后缀查表，桶是空的就不用做匹配。
     * 上面那 405 条里 395 条的 B 以点开头，于是未命中时只剩 10 条要扫。
     *
     * 匹配用 [wildcardMatch] 的手写贪心算法，不用正则：把 `*` 翻成 `[a-z0-9._-]*`
     * 后，像 `*a*a*a*a*a*a*` 这种规则对不匹配的长域名会让 Java 正则指数级回溯，
     * 一条畸形订阅就足以把转发线程卡死。手写版是 O(规则长 × host 长)，无回溯。
     */
    internal class WildSet {
        /** 固定后缀（去掉前导点）→ 规则串。host 的某个标签边界后缀等于它才可能命中。 */
        private val bySuffix = HashMap<String, MutableList<String>>()

        /** 固定后缀不以点开头（如 ||ads*example.com^ 取到 example.com）：只能逐个做 endsWith 校验。 */
        private val byTail = ArrayList<Pair<String, String>>()

        /** 没有任何固定后缀（如 ||*-reading-ad.*^），只能逐条扫。 */
        private val general = ArrayList<String>()

        /** 规则条数，供 ruleCount 统计与 maxWild 上限判断。 */
        var size = 0
            private set

        fun add(rule: String) {
            size++
            val tail = rule.substringAfterLast('*')
            when {
                // 没有固定尾巴，或尾巴就是个孤零零的点（`||a.b*.^`）：既不能当标签边界后缀
                // （key 会退化成空串、永远查不到），走 endsWith(".") 也永远不成立
                // （host 不带尾点），只能放进逐条扫的那一堆，否则这条规则静默失效。
                tail.isEmpty() || tail == "." -> general.add(rule)
                tail.startsWith(".") -> bySuffix.getOrPut(tail.substring(1)) { ArrayList(2) }.add(rule)
                else -> byTail.add(tail to rule)
            }
        }

        /** 导出本层全部通配规则，供引擎合并成单表时重新登记优先级。 */
        fun allRules(): List<String> {
            if (size == 0) return emptyList()
            val out = ArrayList<String>(size)
            for (list in bySuffix.values) out.addAll(list)
            for ((_, r) in byTail) out.add(r)
            out.addAll(general)
            return out
        }

        fun matches(host: String): Boolean {
            // 与 matchSuffix 同样的逐级截断：一次查询最多几次哈希
            var i = 0
            while (true) {
                val list = bySuffix[host.substring(i)]
                if (list != null) {
                    for (r in list) if (wildcardMatch(r, host)) return true
                }
                val dot = host.indexOf('.', i)
                if (dot < 0) break
                i = dot + 1
                if (i >= host.length) break
            }
            for ((tail, r) in byTail) if (host.endsWith(tail) && wildcardMatch(r, host)) return true
            for (r in general) if (wildcardMatch(r, host)) return true
            return false
        }
    }

    /**
     * 带 `$denyallow=` 的条件规则：规则本身照常匹配基础域，但 QNAME 落在它自带的
     * 豁免名单里时，**这一条规则**不生效（其它规则、其它层照旧判定）。
     *
     * 不能等价成再加一条 `@@||x^`：全局例外会把别的规则的拦截一起放过，
     * 而 `$denyallow` 只豁免它自己这一条。所以这类规则不并入后缀表，单独按基础域
     * 建索引，命中时逐条看是否被豁免（名单通常只有一两个域名，一次后缀比较的事）。
     */
    internal class DenySet {
        private val byBase = HashMap<String, MutableList<DenyRule>>()
        private val general = ArrayList<DenyRule>()

        /** 规则条数（拦截 + 例外），供 ruleCount 统计与 maxWild 上限判断。 */
        var size = 0
            private set

        var blockedCount = 0
            private set

        var allowCount = 0
            private set

        /** [base] 含 `*` 时走逐条通配，其余按基础域（后缀）索引。 */
        fun add(base: String, allow: Boolean, deny: List<String>, wild: Boolean) {
            val rule = DenyRule(allow, base, deny)
            if (wild) general.add(rule) else byBase.getOrPut(base) { ArrayList(2) }.add(rule)
            size++
            if (allow) allowCount++ else blockedCount++
        }

        /** 导出本层全部条件规则，供引擎合并成单表时重新登记层号。 */
        fun allRules(): List<DenyRule> {
            if (size == 0) return emptyList()
            val out = ArrayList<DenyRule>(size)
            for (list in byBase.values) out.addAll(list)
            out.addAll(general)
            return out
        }
    }

    /** 一条条件规则：层号在合并成单表时才编进来，这里只有基础模式与豁免名单。 */
    internal class DenyRule(val allow: Boolean, val base: String, val deny: List<String>) {
        /** QNAME 是否落在这条规则自己的豁免名单里（域名本身或其子域）。 */
        fun exempt(host: String): Boolean {
            for (d in deny) {
                if (host == d) return true
                val n = host.length - d.length
                if (n > 0 && host[n - 1] == '.' && host.endsWith(d)) return true
            }
            return false
        }
    }

    internal class Layer(
        /** 这层规则是谁给的：订阅 id / [TAG_CUSTOM] / [TAG_BUILTIN]。命中计数按它归类。 */
        val tag: String,
        val blocked: Set<String>,
        val allowed: Set<String>,
        val wildBlocked: WildSet,
        val wildAllowed: WildSet,
        val deny: DenySet
    ) {
        /** 本层的规则条数（拦截 + 例外），供多处引擎各自累加。 */
        val blockedTotal: Int get() = blocked.size + wildBlocked.size + deny.blockedCount
        val allowTotal: Int get() = allowed.size + wildAllowed.size + deny.allowCount
    }

    /**
     * 一次解析、可被多个引擎共用的规则层。
     *
     * DNS 引擎与 SNI 引擎的层序只差一段内置规则，订阅与自定义段完全一致。
     * 共享同一批 [Layer] 实例后，十几万条订阅规则只解析一次、只在内存里存一份；
     * 两个引擎各自的层列表仍然独立（内置段不同），判定语义不变。
     * 构造器不公开，只能由 [prepare] 产出。
     */
    internal class SharedLayers internal constructor(
        internal val custom: Layer?,
        internal val critical: Layer,
        internal val subs: List<Layer>,
        internal val blockedTotal: Int,
        internal val allowTotal: Int
    )

    /**
     * 合并后的判定表。原来 [check] 每层扫一遍：4~5 层 × 每层两次逐级截断，
     * 一次查询要做二三十次 `substring` 和哈希；现在把层序编进值里，只扫一张表。
     *
     * 取值编码：`(层号 << 1) | 是否例外`。层号越小优先级越高；层号相同看低 1 位，
     * 「例外先于拦截」—— 这与原来逐层「先查 allow（含通配）再查 block（含通配）」等价：
     * 任何一层只要有一个放行命中，本层结论就是放行；否则有拦截命中就是拦截。
     */
    @Volatile
    private var table: Merged? = null

    /** 判定表：域名后缀表 + 通配索引 + 条件规则（`$denyallow`），全部按层序排好。构造完不再修改。 */
    internal class Merged(
        val layers: List<Layer>,
        val suffix: HashMap<String, Int>,
        val wildSuffix: HashMap<String, Array<WildRule>>,
        val wildTail: Array<WildRule>,
        val wildGeneral: Array<WildRule>,
        val denySuffix: HashMap<String, Array<DenyHit>>,
        val denyGeneral: Array<DenyHit>
    )

    /** 一条条件规则及其优先级（哪一层、是不是例外）。[base] 不含 `*` 时按后缀查表命中。 */
    internal class DenyHit(val layer: Int, val allow: Boolean, val base: String, val deny: List<String>) {
        fun exempt(host: String): Boolean {
            for (d in deny) {
                if (host == d) return true
                val n = host.length - d.length
                if (n > 0 && host[n - 1] == '.' && host.endsWith(d)) return true
            }
            return false
        }
    }

    /** 一条通配规则及其优先级（哪一层、是不是例外、固定尾是什么）。 */
    internal class WildRule(
        val layer: Int,
        val allow: Boolean,
        val rule: String,
        val tail: String
    )

    /**
     * 后缀查表的零分配视图。
     *
     * `HashMap<String, _>` 的 get 只要求传入对象的 hashCode/equals 与 key 等价，
     * 不必真是 String。[hashCode] 按 `String.hashCode` 的算法现算、[equals] 逐字符比，
     * 于是查表不需要 `host.substring(i)` 拷出子串 —— 一次查询从二三十个临时 String
     * 降到零。只在查表瞬间使用，不存进任何集合。
     */
    internal class SuffixView(private val host: String) : CharSequence {
        var start: Int = 0

        override val length: Int get() = host.length - start

        override fun get(index: Int): Char = host[start + index]

        override fun subSequence(startIndex: Int, endIndex: Int): CharSequence =
            host.substring(start + startIndex, start + endIndex)

        override fun hashCode(): Int {
            var h = 0
            for (i in start until host.length) h = 31 * h + host[i].code
            return h
        }

        override fun equals(other: Any?): Boolean {
            if (other !is String) return false
            val n = host.length - start
            if (other.length != n) return false
            for (i in 0 until n) if (other[i] != host[start + i]) return false
            return true
        }

        override fun toString(): String = host.substring(start)
    }

    /** [CriticalHosts] 解析出来的放行层，只解析一次。 */
    @Volatile
    private var criticalLayer: Layer? = null

    private val maxWild = 2000

    @Volatile
    var ruleCount: Int = 0
        private set

    @Volatile
    var blockedCount: Int = 0
        private set

    @Volatile
    var allowCount: Int = 0
        private set

    /**
     * 解析自定义层与订阅层，产出可被多个引擎共用的 [SharedLayers]。
     *
     * 这一步是纯 CPU 计算、不碰 [table]，所以可以在后台线程跑，
     * 所以 DNS 引擎与 SNI 引擎可以只解析同一份订阅文本一次。
     *
     * @param sources 订阅层，顺序即优先级（第一个最高）
     * @param custom  自定义规则，优先级最高
     * @param sourceTags 与 [sources] 按下标一一对应的来源标识（订阅 id），用来把命中次数归到具体订阅
     */
    internal fun prepare(
        sources: List<String>,
        custom: String = "",
        sourceTags: List<String> = emptyList()
    ): SharedLayers {
        val customLayer = if (custom.isNotBlank()) parseLayer(TAG_CUSTOM, custom) else null
        val subLayers = ArrayList<Layer>(sources.size)
        sources.forEachIndexed { i, text ->
            if (text.isNotBlank()) {
                subLayers.add(parseLayer(sourceTags.getOrNull(i) ?: "sub:$i", text))
            }
        }
        val critical = criticalLayer
            ?: parseLayer(TAG_CRITICAL, CriticalHosts.TEXT).also { criticalLayer = it }
        var b = customLayer?.blockedTotal ?: 0
        var a = customLayer?.allowTotal ?: 0
        subLayers.forEach { b += it.blockedTotal; a += it.allowTotal }
        return SharedLayers(customLayer, critical, subLayers, b, a)
    }

    /**
     * 用 [prepare] 的结果重建本引擎的层表。
     *
     * @param fallback 本引擎独有的内置策略（页面上置顶且不可拖动，因此引擎里排在所有订阅之前）。
     * DNS 引擎传内置 dns 段；SNI 引擎传「内置 dns 段 + 内置 sni 段」。
     *
     * 层序：自定义 → 关键域名放行（见 [CriticalHosts]）→ 内置 → 订阅。
     * 关键域名那层只有例外，作用是把所有来源的误伤挡下来；用户自定义仍能覆盖它。
     * 它属于内置兜底、不是用户可管理的规则，所以不计入 [ruleCount]。
     */
    internal fun use(shared: SharedLayers, fallback: List<String> = emptyList()) {
        val builtin = fallback.mapNotNull { if (it.isBlank()) null else parseLayer(TAG_BUILTIN, it) }
        val ordered = ArrayList<Layer>(shared.subs.size + builtin.size + 2)
        shared.custom?.let { ordered.add(it) }
        ordered.add(shared.critical)
        ordered.addAll(builtin)
        ordered.addAll(shared.subs)

        // 先把新表完整建好，再一次性换引用：读线程永远看到一份完整的表，
        // 不会落到「层表换了一半、索引还是旧的」这种中间态
        table = buildTable(ordered)
        var b = shared.blockedTotal
        var a = shared.allowTotal
        builtin.forEach { b += it.blockedTotal; a += it.allowTotal }
        blockedCount = b
        allowCount = a
        ruleCount = b + a
    }

    /** 单引擎的便捷入口：解析完立刻用上。 */
    fun rebuild(
        sources: List<String>,
        custom: String = "",
        fallback: List<String> = emptyList(),
        sourceTags: List<String> = emptyList()
    ) {
        use(prepare(sources, custom, sourceTags), fallback)
    }

    /**
     * 判定一条查询。命中拦截时返回**做出这个决定的层**的标识（订阅 id / [TAG_CUSTOM] / [TAG_BUILTIN]），
     * 未命中或命中例外返回 null。
     *
     * 相比返回值改成 Layer 对象，这里只回传已有的字符串引用：热路径上不多一次分配，
     * 也不比原来的布尔判定多走一轮循环。
     */
    fun check(host: String): String? {
        if (host.isEmpty()) return null
        val t = table ?: return null
        val d = decide(t, host)
        if (d < 0) return null
        // 结论编码：低 1 位 1=放行（返回 null），0=拦截（返回那层的 tag）
        if (d and 1 == 1) return null
        return t.layers[d ushr 1].tag
    }

    fun isBlocked(host: String): Boolean = check(host) != null

    /**
     * 这个域名是否被用户**显式放行**（白名单 / `@@` 例外命中）。
     *
     * 和 `check(host) == null` 不是一回事，两者差在「没命中任何规则」这种情形：
     *  - 干净域名 → check 返回 null，但没有哪条规则说要放行它；
     *  - 白名单命中 → check 返回 null，而且是用户明确表达过「这个我信任」。
     *
     * 别名链复检要区分这两者：干净域名的别名指向广告联盟，仍然该拦（这正是链复检的
     * 全部价值）；只有用户显式放行过的域名，才该让整条链一起跳过。用 check 的返回值
     * 代替这个判断，等于把链复检整个关掉。
     *
     * 遍历顺序逐字对齐 [check]（同层先 allow 后 block），否则「A 层放行、B 层拦」
     * 的域名会出现两个函数结论互相矛盾的情况。
     */
    fun isAllowed(host: String): Boolean {
        if (host.isEmpty()) return false
        val t = table ?: return false
        val d = decide(t, host)
        return d >= 0 && (d and 1) == 1
    }

    private fun parseLayer(tag: String, text: String): Layer {
        val bl = HashSet<String>()
        val al = HashSet<String>()
        val wb = WildSet()
        val wa = WildSet()
        val deny = DenySet()
        parseInto(text, bl, al, wb, wa, deny)
        return Layer(tag, bl, al, wb, wa, deny)
    }

    // ---------- 合并判定表 ----------

    private fun encode(layer: Int, allow: Boolean): Int = (layer shl 1) or (if (allow) 1 else 0)

    /** 两个候选结论里取优先级更高的那个；-1 表示没有命中。层号小的胜，同层放行胜。 */
    private fun better(a: Int, b: Int): Int {
        if (a < 0) return b
        if (b < 0) return a
        val la = a ushr 1
        val lb = b ushr 1
        if (la != lb) return if (la < lb) a else b
        return if (a and 1 == 1) a else b
    }

    private fun lookupInt(map: HashMap<String, Int>, view: SuffixView, start: Int): Int {
        view.start = start
        @Suppress("UNCHECKED_CAST")
        return (map as Map<Any, Int>)[view] ?: -1
    }

    private fun lookupWild(
        map: HashMap<String, Array<WildRule>>,
        view: SuffixView,
        start: Int
    ): Array<WildRule>? {
        view.start = start
        @Suppress("UNCHECKED_CAST")
        return (map as Map<Any, Array<WildRule>>)[view]
    }

    /**
     * 把分层规则压成一张表。
     *
     * 后缀：按层序 `putIfAbsent`，同一后缀只在最先提到它的那一层出现（层内先放行后拦截，
     * 所以同层同时出现时留下放行）。查询时把所有标签后缀都查一遍取最小层号即可 ——
     * 跨越不同后缀的「层优先」靠 [better] 合并，不需要遍历层。
     *
     * 通配：每条规则带上层号和是否放行，按「层号升序、同层放行在前」排好再分桶。
     * 桶内第一条匹配上的就是该桶最优，所以命中即 break。
     */
    private fun buildTable(layers: List<Layer>): Merged {
        var total = 0
        for (l in layers) total += l.blocked.size + l.allowed.size
        val suffix = HashMap<String, Int>((total * 4 / 3) + 16)
        layers.forEachIndexed { idx, l ->
            for (s in l.allowed) suffix.putIfAbsent(s, encode(idx, true))
            for (s in l.blocked) suffix.putIfAbsent(s, encode(idx, false))
        }

        val wild = ArrayList<WildRule>(32)
        layers.forEachIndexed { idx, l ->
            for (r in l.wildAllowed.allRules()) {
                wild.add(WildRule(idx, true, r, r.substringAfterLast('*')))
            }
            for (r in l.wildBlocked.allRules()) {
                wild.add(WildRule(idx, false, r, r.substringAfterLast('*')))
            }
        }
        wild.sortWith(compareBy<WildRule> { it.layer }.thenBy { if (it.allow) 0 else 1 })

        val bySuffix = HashMap<String, MutableList<WildRule>>()
        val byTail = ArrayList<WildRule>()
        val general = ArrayList<WildRule>()
        for (w in wild) {
            when {
                w.tail.isEmpty() || w.tail == "." -> general.add(w)
                w.tail.startsWith(".") ->
                    bySuffix.getOrPut(w.tail.substring(1)) { ArrayList(2) }.add(w)
                else -> byTail.add(w)
            }
        }
        val wildSuffix = HashMap<String, Array<WildRule>>(bySuffix.size * 2 + 1)
        for ((k, v) in bySuffix) wildSuffix[k] = v.toTypedArray()

        // 条件规则（$denyallow）：按层序列出来，再按基础模式分桶。
        // 桶内不取第一条就停 —— 同一基础域可能被多层各写一条，高优先级那条被豁免时
        // 低优先级规则仍要能生效，所以查询时要把桶里每条都算一遍再取最优。
        val denyAll = ArrayList<DenyHit>(16)
        layers.forEachIndexed { idx, l ->
            for (r in l.deny.allRules()) denyAll.add(DenyHit(idx, r.allow, r.base, r.deny))
        }
        val denyByBase = HashMap<String, MutableList<DenyHit>>()
        val denyGen = ArrayList<DenyHit>()
        for (d in denyAll) {
            if (d.base.contains('*')) denyGen.add(d)
            else denyByBase.getOrPut(d.base) { ArrayList(2) }.add(d)
        }
        val denySuffix = HashMap<String, Array<DenyHit>>(denyByBase.size * 2 + 1)
        for ((k, v) in denyByBase) denySuffix[k] = v.toTypedArray()

        return Merged(
            layers = layers,
            suffix = suffix,
            wildSuffix = wildSuffix,
            wildTail = byTail.toTypedArray(),
            wildGeneral = general.toTypedArray(),
            denySuffix = denySuffix,
            denyGeneral = denyGen.toTypedArray()
        )
    }

    /** 统一判定：后缀命中、通配命中、条件规则各给一个结论，取优先级更高的那个。 */
    private fun decide(t: Merged, host: String): Int {
        var d = suffixDecision(t, host)
        if (t.wildSuffix.isNotEmpty() || t.wildTail.isNotEmpty() || t.wildGeneral.isNotEmpty()) {
            d = better(d, wildDecision(t, host))
        }
        if (t.denySuffix.isNotEmpty() || t.denyGeneral.isNotEmpty()) {
            d = better(d, denyDecision(t, host))
        }
        return d
    }

    private fun suffixDecision(t: Merged, host: String): Int {
        val map = t.suffix
        if (map.isEmpty()) return -1
        val view = SuffixView(host)
        var best = -1
        var i = 0
        while (true) {
            val v = lookupInt(map, view, i)
            if (v >= 0) best = better(best, v)
            val dot = host.indexOf('.', i)
            if (dot < 0) break
            i = dot + 1
            if (i >= host.length) break
        }
        return best
    }

    private fun wildDecision(t: Merged, host: String): Int {
        var best = -1
        if (t.wildSuffix.isNotEmpty()) {
            val view = SuffixView(host)
            var i = 0
            while (true) {
                val bucket = lookupWild(t.wildSuffix, view, i)
                if (bucket != null) {
                    for (r in bucket) {
                        if (wildcardMatch(r.rule, host)) {
                            best = better(best, encode(r.layer, r.allow))
                            break
                        }
                    }
                }
                val dot = host.indexOf('.', i)
                if (dot < 0) break
                i = dot + 1
                if (i >= host.length) break
            }
        }
        for (r in t.wildTail) {
            if (host.endsWith(r.tail) && wildcardMatch(r.rule, host)) {
                best = better(best, encode(r.layer, r.allow))
                break
            }
        }
        for (r in t.wildGeneral) {
            if (wildcardMatch(r.rule, host)) {
                best = better(best, encode(r.layer, r.allow))
                break
            }
        }
        return best
    }

    /**
     * 条件规则的判定：命中基础域时看这条规则自己的豁免名单，没被豁免才给出结论。
     * 被豁免 = 这条规则「不命中」，不是「放行」—— 其它规则、其它层照旧。
     */
    private fun denyDecision(t: Merged, host: String): Int {
        var best = -1
        if (t.denySuffix.isNotEmpty()) {
            val view = SuffixView(host)
            var i = 0
            while (true) {
                view.start = i
                @Suppress("UNCHECKED_CAST")
                val bucket = (t.denySuffix as Map<Any, Array<DenyHit>>)[view]
                if (bucket != null) {
                    for (r in bucket) {
                        if (!r.exempt(host)) best = better(best, encode(r.layer, r.allow))
                    }
                }
                val dot = host.indexOf('.', i)
                if (dot < 0) break
                i = dot + 1
                if (i >= host.length) break
            }
        }
        for (r in t.denyGeneral) {
            if (wildcardMatch(r.base, host) && !r.exempt(host)) {
                best = better(best, encode(r.layer, r.allow))
            }
        }
        return best
    }

    private fun parseInto(
        text: String,
        bl: HashSet<String>,
        al: HashSet<String>,
        wildBlock: WildSet,
        wildAllow: WildSet,
        denySet: DenySet
    ) {
        text.lineSequence().forEach { raw ->
            val line = raw.trim()
            if (line.isEmpty()) return@forEach
            if (line.startsWith("!") || line.startsWith("#")) return@forEach
            if (line.contains("##") || line.contains("#@#") || line.contains("#?#")) return@forEach

            var rule = line
            var exception = false
            if (rule.startsWith("@@")) {
                exception = true
                rule = rule.substring(2).trim()
            }
            if (rule.isEmpty()) return@forEach
            // $options 只有不影响作用域时才能整段丢掉，否则整条规则作废（见 RuleOptions）。
            // $denyallow 额外带一份「这条规则自己的豁免名单」—— 截断后不能当普通规则，
            // 要连同名单一起交给 DenySet，命中时再判断是否被豁免。
            val dollar = rule.indexOf('$')
            var denyList: List<String>? = null
            if (dollar >= 0) {
                // 只解析一次：unsupported 非空 = 这条规则在 DNS 层表达不出来，整条丢；
                // 否则截断 `$` 之后继续，deny 非空就再挂上它自己的豁免名单。
                val opt = RuleOptions.parse(rule, dollar)
                if (opt.unsupported != null) return@forEach
                denyList = opt.deny
                rule = rule.substring(0, dollar)
            }
            if (rule.startsWith("@@")) return@forEach
            if (rule.startsWith("/")) return@forEach
            if (rule.contains("[")) return@forEach
            if (rule.startsWith("||")) rule = rule.substring(2)
            if (rule.startsWith("|")) rule = rule.substring(1)
            if (rule.endsWith("^")) rule = rule.dropLast(1)
            if (rule.endsWith("|")) rule = rule.dropLast(1)
            if (rule.isEmpty()) return@forEach

            // hosts 行：一个 IP 后面跟一个或多个域名。
            // 以前只认 "0.0.0.0 " / "127.0.0.1 " 这两个带空格的前缀，于是
            //   · 用 tab 分隔的行（hosts 文件里最常见）整条掉进「不是合法域名」被丢掉；
            //   · 一行写多个域名时，除第一个之外全丢；
            //   · `::` / `::1` / 其它 IP 前缀的行整条丢。
            // 结果是清单里明明有这几行，引擎却一条都没生效，界面上还看不出来。
            val hostsNames = hostLineDomains(rule)
            if (hostsNames != null) {
                // hosts 行没有「作用域」这一层，$denyallow 挂在它上面就是畸形写法，整条丢
                if (denyList != null) return@forEach
                val target = if (exception) al else bl
                for (name in hostsNames) canonicalDomain(name)?.let { target.add(it) }
                return@forEach
            }

            // 带路径（`||a.com/ads`、`|http://a.com/b|`）或端口（`||a.com:8080^`）的规则，
            // DNS 层表达不了：QNAME 里既没有路径也没有端口。
            //
            // 以前是把后缀截掉、只留域名，于是「只在某个路径下拦广告」被执行成
            // 「整个站拦掉」—— 影响面被放大，界面上还看不出原因。现在整条丢弃：
            // 少拦一条，好过拦错一个站。（hosts 行已经在上面处理掉了，那里没有路径。）
            if (rule.indexOf('/') >= 0 || rule.indexOf(':') >= 0) return@forEach

            // 统一小写要在通配分支之前：通配的索引 key 取自规则尾巴，
            // 而查询用的 host 一定是小写，混写大小写的规则会因为查不到 key 永远不命中。
            rule = rule.lowercase()

            if (rule.contains("*")) {
                if (denyList != null) {
                    // 基础模式带通配的 $denyallow 规则（少见），逐条 match 判定
                    if (denySet.size < maxWild && rule.length <= 200) {
                        denySet.add(rule, exception, denyList, wild = true)
                    }
                } else {
                    val target = if (exception) wildAllow else wildBlock
                    // 超长通配规则直接丢掉：正常域名不会这么长，留着只会拖慢每次查询。
                    if (target.size < maxWild && rule.length <= 200) target.add(rule)
                }
                return@forEach
            }

            if (denyList != null) {
                // 基础域同样归并 www.，与普通规则保持一致（规则写法语义是「该域及子域」）
                canonicalDomain(rule)?.let { denySet.add(it, exception, denyList, wild = false) }
                return@forEach
            }

            canonicalDomain(rule)?.let { if (exception) al.add(it) else bl.add(it) }
        }
    }

    /**
     * 把一行域名归一成引擎里存的形式：去协议前缀、去 `www.`、转小写。
     * 不合法（不像域名）返回 null。
     *
     * 带路径或端口的规则在 [parseInto] 里就已经整条丢弃了，这里遇到只可能是漏网的
     * 变体，一律判不合法 —— 绝不能退回去「截断后当整域用」。
     */
    private fun canonicalDomain(raw: String): String? {
        var s = raw.trim().lowercase()
        if (s.isEmpty()) return null
        val scheme = s.indexOf("://")
        if (scheme > 0) s = s.substring(scheme + 3)
        if (s.contains('/') || s.contains(':')) return null
        // 归并 www. 是为了「一条规则同时覆盖 www 与裸域」的旧行为，保持不变；
        // 代价见 README 的说明：`||www.a.com^` 会连带拦 a.com 的子域。
        if (s.startsWith("www.")) s = s.removePrefix("www.")
        return if (isDomainLike(s)) s else null
    }

    /**
     * 如果这行是 hosts 格式，返回后面那些域名；不是则返回 null。
     *
     * 只认「第一个 token 长得像 IP，且后面还有 token」。单看一个 `1.2.3.4` 无法区分
     * 它是 IP 还是域名，所以要求至少两段 —— 单个 token 一律按普通域名规则处理，
     * 免得把域名清单里的数字域名误当 hosts 行吃掉。
     */
    private fun hostLineDomains(line: String): List<String>? {
        val parts = line.split(' ', '\t').filter { it.isNotEmpty() }
        if (parts.size < 2) return null
        if (!looksLikeIp(parts[0])) return null
        return parts.drop(1)
    }

    private fun looksLikeIp(s: String): Boolean {
        if (s == "::") return true
        if (s.contains(':')) {
            // IPv6 及其简写。只做形状检查，不校验位数：这里只用来判断"这行是 hosts"。
            return s.all { it.isDigit() || it in 'a'..'f' || it in 'A'..'F' || it == ':' || it == '.' }
        }
        if (s.count { it == '.' } == 3) return s.all { it.isDigit() || it == '.' }
        return false
    }

    private fun isDomainLike(s: String): Boolean {
        if (s.length < 3 || s.length > 255) return false
        if (!s[0].isLetterOrDigit()) return false
        var dots = 0
        for (c in s) {
            when {
                c == '.' -> dots++
                c in 'a'..'z' || c in '0'..'9' || c == '-' || c == '_' || c == ':' || c == '/' -> {
                }
                else -> return false
            }
        }
        if (dots == 0) return false
        return true
    }
}

/**
 * AdGuard `$options` 在 DNS 层的可用性判定。
 *
 * DNS 查询报文里只有 QNAME —— 没有「谁发起的、是不是第三方、什么资源类型」这些信息，
 * 也改不了应答内容。所以 `$options` 分三类：
 *
 * - `important` / `all`：只影响优先级和资源范围，不改变作用域，截断后语义等价；
 * - `denyallow=a.com|b.com`：在 DNS 层**能**表达 —— 「拦这个域，但这几个子域例外」，
 *   本质是一份只作用于这条规则的豁免名单（见 [RuleEngine.DenySet]）。
 *   它可以和 `important` / `all` 共存，但带其它条件时整条作废；
 * - 其余（`domain=`、`third-party`、`app=`、`client=`、`dnsrewrite=`、`media` …）：
 *   都带条件。截断 `$` 之后留下裸域名，等于把「只在 tracking 站点的页面里拦 baidu.com」
 *   执行成「全网拦 baidu.com」—— 这是把影响面放大，不是忽略一个选项。
 *
 * 所以带条件的一律整条丢弃：少拦一条，好过把整个站打死。
 * 例外规则同理 —— 带条件的 `@@` 截断后会变成全局放行，同样是放大。
 */
internal object RuleOptions {

    /** 截断后语义不变、可以安全忽略的修饰符。 */
    private val HARMLESS = setOf("important", "all")

    /** 一次选项解析的结果：要么有第一个不支持的修饰符、要么没有（可能带 denyallow 名单）。 */
    internal data class Parsed(val unsupported: String?, val deny: List<String>?)

    /**
     * `$` 之后能否整段忽略。false = 这条规则在 DNS 层表达不出来（含 `$denyallow`，它要连带名单解析）。
     *
     * 主解析路径（[parseInto]）已经直接用 [parse] 一次拿结果，这个只是单条判定的便捷入口
     * （测试用得多），内部不做缓存也不改变语义。
     */
    fun ignorable(rule: String, dollar: Int): Boolean {
        val p = parse(rule, dollar)
        return p.unsupported == null && p.deny == null
    }

    /**
     * 解析 `$denyallow=` 的豁免名单（已规范化）；没有该选项或整条规则不可用时返回 null。
     * 与 [ignorable]、[firstUnsupported] 一样是对 [parse] 的薄封装，主路径不调它。
     */
    fun denyAllow(rule: String, dollar: Int): List<String>? = parse(rule, dollar).deny

    /**
     * 第一个让规则失效的修饰符名，全部支持时返回 null。
     * 只给规则体检的文案用，解析热路径不调这个分支。
     */
    fun firstUnsupported(rule: String, dollar: Int): String? = parse(rule, dollar).unsupported

    /** 只在加载规则时调用（[parseInto]），不在查询热路径上。 */
    internal fun parse(rule: String, dollar: Int): Parsed {
        // `$$` 是 uBO 的 HTML 过滤写法（example.com$$script[tag-content]），后面不是修饰符列表
        if (dollar + 1 < rule.length && rule[dollar + 1] == '$') return Parsed("$$", null)
        var unsupported: String? = null
        var deny: MutableList<String>? = null
        for (part in rule.substring(dollar + 1).split(',')) {
            val opt = part.trim()
            if (opt.isEmpty()) continue
            val rawName = opt.substringBefore('=').trim()
            val name = rawName.lowercase()
            if (name in HARMLESS && !rawName.startsWith("~")) continue
            if (name == "denyallow" && !rawName.startsWith("~")) {
                val values = denyValues(opt.substringAfter('=', ""))
                if (values == null) {
                    if (unsupported == null) unsupported = "denyallow"
                } else {
                    val list = deny
                    if (list == null) deny = ArrayList<String>(values.size + 2).apply { addAll(values) }
                    else list.addAll(values)
                }
                continue
            }
            if (unsupported == null) unsupported = rawName.removePrefix("~")
        }
        if (unsupported != null) return Parsed(unsupported, null)
        return Parsed(null, deny?.takeIf { it.isNotEmpty() })
    }

    /** 解析 `|` 分隔的域名列表，任一项非法就整个值判无效（保守：不猜它想豁免什么）。 */
    private fun denyValues(raw: String): List<String>? {
        val out = ArrayList<String>(2)
        for (p in raw.split('|')) {
            val s = p.trim().lowercase().trimEnd('.')
            if (s.isEmpty()) continue
            if (!validDenyDomain(s)) return null
            out.add(s)
        }
        return out.takeIf { it.isNotEmpty() }
    }

    /**
     * 豁免域名只做最严格的形状检查：不带协议、路径、端口、通配，至少一个点。
     * 刻意**不**归并 `www.` —— 主规则归并 `www.` 是为了「一条规则覆盖裸域与 www」，
     * 而豁免名单要的是精确范围，把 `www.a.com` 扩成 `a.com` 等于把不该放的也放了。
     */
    private fun validDenyDomain(s: String): Boolean {
        if (s.length !in 3..253) return false
        if (!s[0].isLetterOrDigit()) return false
        if (!s.contains('.')) return false
        if (s.contains("..")) return false
        return s.all { it in 'a'..'z' || it in '0'..'9' || it == '-' || it == '_' || it == '.' }
    }
}
