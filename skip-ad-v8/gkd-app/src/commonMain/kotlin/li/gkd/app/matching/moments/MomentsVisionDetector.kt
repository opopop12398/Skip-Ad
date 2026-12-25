package li.gkd.app.matching.moments

/** 屏幕像素坐标框（右/下开区间，与 Android Rect 语义一致）。 */
data class VisionBox(val left: Int, val top: Int, val right: Int, val bottom: Int) {
    val width: Int get() = right - left
    val height: Int get() = bottom - top
    val centerX: Int get() = (left + right) / 2
    val centerY: Int get() = (top + bottom) / 2
}

/**
 * 弹层目标：card 为弹层卡片框，target 为本次要点的按钮框。
 */
data class MomentsPopupTarget(val card: VisionBox, val target: VisionBox, val chipCount: Int)

/**
 * 微信朋友圈（8.0.81 ImproveSnsTimelineUI）对无障碍只暴露一个空根节点（实测
 * 子节点数 0、bounds [0,0][0,0]），「广告 ⌄」卡片上的任何文字选择器都无法命中。
 * 这里做纯像素识别（无 OCR，全部基于几何 + 灰度结构，浅色主题）：
 *
 * 1. [findAdLabel]：在页面右缘留白带找「广告 ⌄」胶囊——微信固定把该标记画在
 *    卡片头部右侧：浅灰圆角底（比页面白底暗 8 级左右）+ 2 个汉字字形 + 右侧
 *    小箭头，宽高比约 2.1–2.3，右缘留白约 12dp。
 * 2. [findPopupTarget]：点开标记后页面被压暗（实测白底 255→127），弹层是一个
 *    白色大卡片，锚在胶囊正下方，右缘与胶囊对齐；卡片内按钮/选项块为浅灰
 *    圆角块。「关闭该广告」在弹层第一行右侧（同行左侧是「还不错」，绝不点）；
 *    第二层「直接关闭」在第一行唯一一块（右上）。两层的共同安全目标 = 第一行
 *    最右侧那块（[MomentsPopupTarget.target]）。
 *
 * 实测样本（1440x3200 小米 2410DPN6CC · 微信 8.0.81）：胶囊 187x86（右缘留白
 * 44px）、压暗弹层卡片 1152 宽、关闭该广告块 497x145、直接关闭块 346x145；
 * 全部历史截图（150 张）回归零误报。
 */
object MomentsVisionDetector {
    /** 浅色主题且未被弹层压暗的页面：左缘留白带平均亮度须达到该值（压暗后约 127）。 */
    const val LIGHT_PAGE_MIN_LUMINANCE = 235

    /** 弹层压暗判定区间：页面左缘留白带平均亮度落在此区间即视为「有弹层遮罩」。 */
    val DIMMED_PAGE_LUMINANCE = 80..205

    private const val NEUTRAL_SPREAD = 5

    /**
     * 页面左缘留白带亮度（中位数）：白底浅色主题≈255，弹层遮罩下≈127，深色主题≈20。
     * 取中位数而非均值——朋友圈顶部的全幅封面图会占掉左缘上段（实测 y≈960–1300），
     * 均值会被它拉低误判成「非浅色页面」。
     */
    fun pageBackgroundLuminance(width: Int, height: Int, pixels: IntArray): Int {
        if (width <= 0 || height <= 0 || pixels.size < width * height) return 0
        val xEnd = minOf(24, width * 3 / 100)
        if (xEnd < 4) return 0
        val xCount = (xEnd - 4) / 4 + 1
        val yCount = (height * 78 / 100) / 16 + 1
        val samples = IntArray(xCount * yCount)
        var count = 0
        var y = height * 12 / 100
        val yEnd = height * 90 / 100
        while (y < yEnd) {
            var x = 4
            while (x <= xEnd) {
                samples[count++] = luminance(pixels[y * width + x])
                x += 4
            }
            y += 16
        }
        if (count == 0) return 0
        samples.sort(0, count)
        return samples[count / 2]
    }

    /**
     * 在浅色主题朋友圈页面里找「广告 ⌄」胶囊；返回胶囊框（不含右上角弹层/遮罩
     * 状态——页面被压暗或深色主题一律返回 null，宁可不点不误点）。
     */
    fun findAdLabel(width: Int, height: Int, pixels: IntArray): VisionBox? {
        if (width <= 0 || height <= 0 || pixels.size < width * height) return null
        if (pageBackgroundLuminance(width, height, pixels) < LIGHT_PAGE_MIN_LUMINANCE) return null
        val x0 = width * 70 / 100
        val x1 = width - 1
        val y0 = height * 12 / 100
        val y1 = height * 88 / 100 - 1
        if (x1 - x0 < 8 || y1 - y0 < 8) return null
        val minHeight = height * 12 / 1000
        val maxHeight = height * 55 / 1000
        val minWidth = width * 75 / 1000
        val maxWidth = width * 260 / 1000
        val minMargin = width * 8 / 1000
        val maxMargin = width * 120 / 1000
        var best: VisionBox? = null
        var bestArea = 0
        forEachComponent(
            width,
            height,
            pixels,
            x0,
            y0,
            x1,
            y1,
            { pixel -> isPillBackground(pixel) },
        ) label@{ l, t, r, b, area ->
            // 贴扫描区边界的连通块几乎都是被裁切的大色块（状态栏/横幅/图片），不是胶囊。
            if (l == x0 || r == x1 || t == y0 || b == y1) return@label
            val bw = r - l + 1
            val bh = b - t + 1
            if (bh < minHeight || bh > maxHeight) return@label
            if (bw < minWidth || bw > maxWidth) return@label
            if (bw * 100 < bh * 185 || bw * 100 > bh * 330) return@label
            if (area * 100 < bw * bh * 55) return@label
            val margin = width - 1 - r
            if (margin < minMargin || margin > maxMargin) return@label
            if (!hasAdLabelGlyphs(width, pixels, l, t, r, b)) return@label
            if (area > bestArea) {
                bestArea = area
                best = VisionBox(l, t, r + 1, b + 1)
            }
        }
        return best
    }

    /**
     * 在弹层遮罩画面里找锚定在 [pill] 下方的弹层卡片，并返回第一行最右侧按钮框。
     * 没有压暗遮罩 / 没有锚定卡片 / 卡片里没有按钮块 → null（绝不盲点页面元素）。
     */
    fun findPopupTarget(
        width: Int,
        height: Int,
        pixels: IntArray,
        pill: VisionBox,
    ): MomentsPopupTarget? {
        if (width <= 0 || height <= 0 || pixels.size < width * height) return null
        val pageLum = pageBackgroundLuminance(width, height, pixels)
        if (pageLum >= LIGHT_PAGE_MIN_LUMINANCE || pageLum !in DIMMED_PAGE_LUMINANCE) return null
        val x0 = width * 5 / 100
        val x1 = width - 1
        val y0 = maxOf(0, pill.top - height * 10 / 100)
        val y1 = height - 1
        if (x1 - x0 < 16 || y1 - y0 < 16) return null
        val cards = ArrayList<CardCandidate>()
        forEachComponent(width, height, pixels, x0, y0, x1, y1, { pixel -> isPopupCard(pixel) })
            card@{ l, t, r, b, area ->
                if (l == x0 || r == x1 || t == y0 || b == y1) return@card
                if (area >= width * height / 30) cards.add(CardCandidate(l, t, r, b, area))
            }
        cards.sortByDescending { it.area }
        val minCardWidth = width * 55 / 100
        val maxCardWidth = width * 96 / 100
        val minCardHeight = height * 12 / 100
        val maxRightDelta = width * 6 / 100
        val pillBottom = pill.bottom - 1
        for (card in cards.take(3)) {
            val bw = card.r - card.l + 1
            val bh = card.b - card.t + 1
            if (bw < minCardWidth || bw > maxCardWidth) continue
            if (bh < minCardHeight) continue
            if (kotlin.math.abs(card.r - (pill.right - 1)) > maxRightDelta) continue
            if (card.t < pill.top) continue
            val gap = card.t - pillBottom
            if (gap < -height * 5 / 100 || gap > height * 40 / 100) continue
            val chips = ArrayList<VisionBox>()
            forEachComponent(
                width,
                height,
                pixels,
                card.l + 2,
                card.t + 2,
                card.r - 2,
                card.b - 2,
                { pixel -> isChipBackground(pixel) },
            ) chip@{ l, t, r, b, area ->
                val cw = r - l + 1
                val ch = b - t + 1
                if (cw < width * 6 / 100) return@chip
                if (ch < height * 25 / 1000 || ch > height * 85 / 1000) return@chip
                if (area * 100 < cw * ch * 50) return@chip
                if (cw * 10 < ch * 8) return@chip
                chips.add(VisionBox(l, t, r + 1, b + 1))
            }
            if (chips.isEmpty()) continue
            val target = topRowRightmost(chips) ?: continue
            return MomentsPopupTarget(
                card = VisionBox(card.l, card.t, card.r + 1, card.b + 1),
                target = target,
                chipCount = chips.size,
            )
        }
        return null
    }

    /** 第一行（按 top 排序后纵向重叠成行）里最右侧的按钮块。 */
    private fun topRowRightmost(chips: List<VisionBox>): VisionBox? {
        val sorted = chips.sortedWith(compareBy({ it.top }, { it.left }))
        val first = sorted.first()
        var rowTop = first.top
        var rowBottom = first.bottom
        var rightmost = first
        for (i in 1 until sorted.size) {
            val chip = sorted[i]
            val overlap = minOf(rowBottom, chip.bottom) - maxOf(rowTop, chip.top)
            if (overlap > chip.height * 4 / 10) {
                if (chip.centerX > rightmost.centerX) rightmost = chip
            } else {
                break
            }
        }
        return rightmost
    }

    private class CardCandidate(val l: Int, val t: Int, val r: Int, val b: Int, val area: Int)

    /** 胶囊底色：中性灰、浅色主题下比白色页面暗几级（实测 247）。 */
    private fun isPillBackground(pixel: Int): Boolean {
        if (!isNeutral(pixel)) return false
        val lum = luminance(pixel)
        return lum in 228..252
    }

    /** 弹层卡片底：遮罩下页面整体被压暗（≤~130），弹层白卡仍是亮白。 */
    private fun isPopupCard(pixel: Int): Boolean {
        if (!isNeutral(pixel)) return false
        return luminance(pixel) >= 246
    }

    /** 弹层内按钮/选项块底色：与胶囊同级的浅灰（实测 247），比分隔白底暗。 */
    private fun isChipBackground(pixel: Int): Boolean {
        if (!isNeutral(pixel)) return false
        val lum = luminance(pixel)
        return lum in 232..251
    }

    /**
     * 胶囊内字形校验：左侧「广告」两个汉字字形 + 右侧窄小箭头，且箭头与前一个字
     * 之间有明显空隙——用来排除「··」「∨ 展开」等同样浅灰的圆角按钮与图片色块。
     */
    private fun hasAdLabelGlyphs(
        width: Int,
        pixels: IntArray,
        l: Int,
        t: Int,
        r: Int,
        b: Int,
    ): Boolean {
        val bw = r - l + 1
        val bh = b - t + 1
        val cy = (t + b) / 2
        val leftX = l + maxOf(3, bw / 12)
        val rightX = r - maxOf(3, bw / 12)
        val pillLum = minOf(luminance(pixels[cy * width + leftX]), luminance(pixels[cy * width + rightX]))
        val cols = IntArray(bw)
        val inkRows = BooleanArray(bh)
        var ink = 0
        for (y in t..b) {
            val rowBase = y * width
            for (x in l..r) {
                if (kotlin.math.abs(luminance(pixels[rowBase + x]) - pillLum) >= 35) {
                    ink++
                    cols[x - l]++
                    inkRows[y - t] = true
                }
            }
        }
        if (ink * 100 < bw * bh * 3 || ink * 100 > bw * bh * 30) return false
        val clusters = ArrayList<IntArray>()
        var start = -1
        var gap = 0
        for (i in 0 until bw) {
            if (cols[i] > 0) {
                if (start < 0) start = i
                gap = 0
            } else if (start >= 0) {
                gap++
                if (gap >= 2) {
                    clusters.add(intArrayOf(start, i - gap))
                    start = -1
                    gap = 0
                }
            }
        }
        if (start >= 0) clusters.add(intArrayOf(start, bw - 1 - gap))
        if (clusters.size < 3 || clusters.size > 16) return false
        val last = clusters[clusters.size - 1]
        val prev = clusters[clusters.size - 2]
        val chevronWidth = last[1] - last[0] + 1
        if (chevronWidth * 100 < bw * 5 || chevronWidth * 100 > bw * 18) return false
        if (last[0] - prev[1] - 1 < bw * 5 / 100) return false
        val inkRowCount = inkRows.count { it }
        if (inkRowCount * 10 < bh * 2 || inkRowCount * 10 > bh * 9) return false
        return true
    }

    private fun luminance(pixel: Int): Int {
        val r = (pixel ushr 16) and 0xFF
        val g = (pixel ushr 8) and 0xFF
        val b = pixel and 0xFF
        return (r * 77 + g * 150 + b * 29) ushr 8
    }

    private fun isNeutral(pixel: Int): Boolean {
        val r = (pixel ushr 16) and 0xFF
        val g = (pixel ushr 8) and 0xFF
        val b = pixel and 0xFF
        val max = maxOf(r, g, b)
        val min = minOf(r, g, b)
        return max - min <= NEUTRAL_SPREAD
    }

    /**
     * 4 连通扫描 [x0..x1] × [y0..y1]（闭区间）内的 [accept] 像素块，逐块回调
     * 外接框（闭区间）与面积。单次分配 seen + 可增长栈，避免在 4K 内存上抖动。
     */
    private inline fun forEachComponent(
        width: Int,
        height: Int,
        pixels: IntArray,
        x0: Int,
        y0: Int,
        x1: Int,
        y1: Int,
        crossinline accept: (Int) -> Boolean,
        crossinline onComponent: (l: Int, t: Int, r: Int, b: Int, area: Int) -> Unit,
    ) {
        val regionW = x1 - x0 + 1
        val regionH = y1 - y0 + 1
        if (regionW <= 0 || regionH <= 0) return
        val seen = BooleanArray(regionW * regionH)
        val stack = IntStack()
        for (y in y0..y1) {
            val frameRow = y * width
            for (x in x0..x1) {
                val idx = (y - y0) * regionW + (x - x0)
                if (seen[idx]) continue
                if (!accept(pixels[frameRow + x])) continue
                seen[idx] = true
                stack.push((x - x0) + (y - y0) * regionW)
                var minX = x
                var maxX = x
                var minY = y
                var maxY = y
                var area = 0
                while (stack.isNotEmpty()) {
                    val pos = stack.pop()
                    val cx = pos % regionW + x0
                    val cy = pos / regionW + y0
                    area++
                    if (cx < minX) minX = cx
                    if (cx > maxX) maxX = cx
                    if (cy < minY) minY = cy
                    if (cy > maxY) maxY = cy
                    // 上下左右四邻居
                    if (cx + 1 <= x1) {
                        val nidx = pos + 1
                        if (!seen[nidx] && accept(pixels[cy * width + cx + 1])) {
                            seen[nidx] = true
                            stack.push(nidx)
                        }
                    }
                    if (cx - 1 >= x0) {
                        val nidx = pos - 1
                        if (!seen[nidx] && accept(pixels[cy * width + cx - 1])) {
                            seen[nidx] = true
                            stack.push(nidx)
                        }
                    }
                    if (cy + 1 <= y1) {
                        val nidx = pos + regionW
                        if (!seen[nidx] && accept(pixels[(cy + 1) * width + cx])) {
                            seen[nidx] = true
                            stack.push(nidx)
                        }
                    }
                    if (cy - 1 >= y0) {
                        val nidx = pos - regionW
                        if (!seen[nidx] && accept(pixels[(cy - 1) * width + cx])) {
                            seen[nidx] = true
                            stack.push(nidx)
                        }
                    }
                }
                onComponent(minX, minY, maxX, maxY, area)
            }
        }
    }

    private class IntStack {
        private var data = IntArray(1024)
        private var size = 0

        fun push(value: Int) {
            if (size == data.size) data = data.copyOf(size * 2)
            data[size++] = value
        }

        fun pop(): Int = data[--size]

        fun isNotEmpty(): Boolean = size > 0
    }
}
