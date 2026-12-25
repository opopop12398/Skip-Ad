package li.gkd.app.learning

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import li.gkd.app.META
import java.io.File
import java.io.FileOutputStream
import java.nio.ByteBuffer
import kotlin.io.encoding.Base64
import kotlin.io.encoding.ExperimentalEncodingApi

/** 单张内嵌图片（base64 前）的体积上限。 */
private const val MAX_WEBP_BYTES = 8 * 1024 * 1024

/** Each Android window owns its detached tree; missing trees remain visible in the inventory. */
@Serializable
internal data class SnapshotWindowLayer(val windowId: Int, val z: Int, val active: Boolean,
    val focused: Boolean, val tree: AiSnapshot? = null, val status: String = "captured",
    val bounds: List<Int> = emptyList(), val displayId: Int = 0)

/** Detached nodes and an optional, explicitly requested local image. No live service references. */
@Serializable
internal data class LearningSnapshot(val tree: AiSnapshot, val width: Int, val height: Int, val savedAt: Long,
    /** 旧格式：base64 内嵌的 PNG（只读兼容）。 */
    val screenshotPng: String? = null, val underlay: AiSnapshot? = null,
    val windows: List<SnapshotWindowLayer> = emptyList(), val selectedWindow: Int? = null,
    val windowRequiresAnchor: Boolean = false,
    /** 未保存图片的原因（仅图片失败时写入；选点页据此说明并提供诊断）。 */
    val imageReason: String? = null,
    /**
     * 新格式：base64 内嵌的有损 WebP。高分屏（如 1440×3200）上照片 / 视频类画面转 PNG
     * 会超过 16MB 的快照上限而保存失败，有损 WebP 只有约 1–3MB。与 [screenshotPng] 二选一。
     */
    val screenshotWebp: String? = null) {
    val hasPicture: Boolean get() = screenshotPng != null || screenshotWebp != null

    // Never replay a rule against a synthetic tree spanning Android windows.
    fun layer(background: Boolean) = if (!background) this else
        copy(tree = checkNotNull(underlay), screenshotPng = null, screenshotWebp = null, underlay = null,
            windows = emptyList(), selectedWindow = null, windowRequiresAnchor = true)

    fun windowLayer(index: Int): LearningSnapshot {
        if (index == 0) return this
        if (windows.isEmpty()) { require(index == 1); return layer(true) }
        val entry = windows.filter { it.windowId != selectedWindow }.getOrNull(index - 1)
            ?: error("窗口不存在")
        return copy(tree = checkNotNull(entry.tree) { "该窗口控件不可读取：${entry.status}" }, screenshotPng = null,
            screenshotWebp = null, underlay = null, windows = emptyList(), selectedWindow = entry.windowId,
            windowRequiresAnchor = true)
    }

    fun windowLabels(): List<String> = if (windows.isEmpty())
        listOf("前台窗口") + if (underlay != null) listOf("底页") else emptyList()
        else listOf("前台窗口") + windows.filter { it.windowId != selectedWindow }.map {
            "窗口 ${it.windowId} · 层级 ${it.z}" + if (it.tree == null) " · ${it.status}" else ""
        }

    /** 快照里保存的图片字节（旧版 PNG 或新版 WebP），逐项做格式与大小校验。 */
    @OptIn(ExperimentalEncodingApi::class)
    fun screenshotBytes(): ByteArray? = screenshotPng?.let {
        Base64.decode(it).also(::validateScreenshot)
    } ?: screenshotWebp?.let { Base64.decode(it).also(::validateWebp) }

    /**
     * 新格式只校验容器签名与大小：WebP 有 VP8 / VP8L / VP8X 多种编码分支，像素尺寸不在这里
     * 解析头部，而是在选点页解码后与控件坐标核对（不匹配则退回控件布局并提示）。
     */
    private fun validateWebp(bytes: ByteArray) {
        fun tag(index: Int, word: String) = (0 until 4).all { bytes[index + it] == word[it].code.toByte() }
        require(bytes.size > 12 && bytes.size <= MAX_WEBP_BYTES && tag(0, "RIFF") && tag(8, "WEBP")) {
            "快照图片格式或大小无效"
        }
    }

    private fun validateScreenshot(bytes: ByteArray) {
        require(bytes.size in 33..16 * 1024 * 1024 &&
            bytes.take(8) == listOf(137,80,71,13,10,26,10).map(Int::toByte) &&
            bytes.sliceArray(12..15).contentEquals(byteArrayOf(73,72,68,82))) { "快照图片格式或大小无效" }
        val header = ByteBuffer.wrap(bytes,16,8)
        require(header.int == width && header.int == height && width.toLong() * height <= 12_000_000L) {
            "图片与节点尺寸不一致"
        }
    }
    fun validate() {
        tree.validate()
        require(width in 1..32768 && height in 1..32768 && savedAt > 0) { "快照尺寸或时间无效" }
        require(screenshotPng == null || tree.complete) { "节点不完整，不能保存图片" }
        require(screenshotWebp == null || tree.complete) { "节点不完整，不能保存图片" }
        require(screenshotPng == null || screenshotWebp == null) { "快照只能保存一张图片" }
        require(Json.encodeToString(AiSnapshot.serializer(),tree).encodeToByteArray().size <= 2 * 1024 * 1024) { "节点超过大小限制" }
        screenshotBytes()
        val pkg = tree.appId
        require(windows.size <= 32 && windows.map { it.windowId }.distinct().size == windows.size) { "窗口数量或身份无效" }
        if (windows.isNotEmpty()) {
            val selected = windows.singleOrNull { it.windowId == selectedWindow }
            require(selected?.tree == tree) { "前台窗口与控件不一致" }
            for (entry in windows) {
                require(entry.windowId >= 0 && entry.status.length <= 64 && entry.displayId >= 0)
                require(entry.bounds.isEmpty() || entry.bounds.size == 4 &&
                    entry.bounds[2] >= entry.bounds[0] && entry.bounds[3] >= entry.bounds[1]) { "窗口区域无效" }
                entry.tree?.let { page ->
                    require(page.appId == pkg) { "不能混入其他应用窗口" }
                    copy(tree = page, screenshotPng = null, screenshotWebp = null, underlay = null,
                        windows = emptyList(), selectedWindow = null).validate()
                }
            }
            require(windows.sumOf { it.tree?.nodes?.size ?: 0 } <= 2400) { "多窗口节点超过上限" }
        }
        underlay?.let { page ->
            require(tree.activityId != null && page.appId == pkg &&
                page.activityId == tree.activityId) {
                "底页与前台窗口归属不一致"
            }
            require(page.complete) { "底页控件不完整" }
            layer(true).validate()
        }
        require(pkg != META.appId && pkg != "com.android.systemui" &&
            (SnapshotPages.learningPageAllowed(pkg, tree.activityId) ||
                tree.activityId == null)) {
            "该页面不能用于快照学习"
        }
        for (node in tree.nodes) {
            val a = node.attr
            require(a["password"].toString() != "true" && (a["editable"].toString() != "true" ||
                (a["visibleToUser"].toString() == "false" && a["enabled"].toString() == "false" &&
                    a.keys.all { it in maskedKeys }))) { "包含敏感控件，无法保存" }
        }
    }

    fun sourcePoint(x: Float, y: Float, viewWidth: Int, viewHeight: Int): Pair<Int, Int> {
        require(x >= 0 && y >= 0 && x < viewWidth && y < viewHeight)
        return (x * width / viewWidth).toInt() to (y * height / viewHeight).toInt()
    }

    /**
     * 规则实际点击落点（快照像素坐标，与快照画布同坐标系）：
     * 开屏区域规则 = 屏幕根节点 + 百分比；其它区域规则 = 命中节点/根节点百分比；
     * 无坐标落点（直接点控件中心）返回 null，由选中高亮框表达。
     */
    fun clickPoint(selectedId: Int, item: LearnCandidate): Pair<Float, Float>? {
        val region = item.region ?: return null
        val node = tree.nodes.firstOrNull { it.id == selectedId } ?: return null
        val x = region.x
        val y = region.y
        if (x == null || y == null) {
            return ((node.attr.int("left") + node.attr.int("right")) / 2f) to
                ((node.attr.int("top") + node.attr.int("bottom")) / 2f)
        }
        val base = if (region.selector == SnapshotLearning.SCREEN_ROOT_SELECTOR) tree.nodes.first() else node
        val width = base.attr.int("width")
        val height = base.attr.int("height")
        if (width <= 0 || height <= 0) return null
        return (base.attr.int("left") + width * x / 100000f) to
            (base.attr.int("top") + height * y / 100000f)
    }

    fun select(x: Int, y: Int, now: Long): Pair<Int, LearnCandidate> {
        val candidate = SnapshotLearning.draft(tree,x,y,width,height,false,now,controlsOnly = !hasPicture)
        val id = checkNotNull(SnapshotLearning.pick(tree,x,y,width,height,false)).id
        if (candidate.conditions.isNotEmpty() || !candidate.region?.evidence.isNullOrEmpty()) {
            SnapshotLearning.verify(tree,id,candidate)
        }
        return id to candidate
    }

    fun verify(targetId: Int, rule: LearnedRule) {
        SnapshotLearning.verify(tree, targetId, rule)
    }

    fun verify(targetId: Int, candidate: LearnCandidate) = verify(targetId, LearnedRuleFactory.create(candidate))

    fun withAnchor(targetId: Int, item: LearnCandidate, x: Int, y: Int): LearnCandidate {
        val guard = SnapshotLearning.anchor(tree,x,y,width,height,targetId)
        val updated = if (item.region != null) item.copy(region = item.region.copy(evidence = guard))
            else item.copy(conditions = listOf(guard))
        SnapshotLearning.verify(tree,targetId,updated)
        return updated
    }

    companion object {
        private val maskedKeys = setOf("left","top","right","bottom","width","height","editable","enabled","visibleToUser","childCount","index","depth")
    }
}

/** Independent local snapshots. */
internal class LearningSnapshotStore(private val dir: File) {
    private val staging = File(dir,"learning-snapshots.new")
    data class Entry(val savedAt: Long, val appId: String, val nodeCount: Int, val complete: Boolean,
        val imageReason: String? = null)
    private fun file(savedAt: Long) = File(dir,"learning-snapshots-$savedAt.json")
    private fun files() = dir.listFiles().orEmpty().filter {
        it.isFile && it.name.matches(Regex("learning-snapshots-[0-9]+\\.json"))
    }
    private fun read(file: File): LearningSnapshot {
        require(file.length() in 1L..MAX_BYTES.toLong()) { "快照大小异常" }
        return Json.decodeFromString(LearningSnapshot.serializer(),file.readText()).also { it.validate() }
    }
    fun list(): List<Entry> = synchronized(lock) {
        files().map { read(it).let { frame -> Entry(frame.savedAt, frame.tree.appId,
            if (frame.windows.isEmpty()) frame.tree.nodes.size + (frame.underlay?.nodes?.size ?: 0)
            else frame.windows.sumOf { it.tree?.nodes?.size ?: 0 },
            frame.tree.complete && frame.windows.all { it.tree?.complete == true },
            if (!frame.hasPicture) frame.imageReason ?: "未保存" else null) } }
            .distinctBy { it.savedAt }.sortedByDescending { it.savedAt }
    }

    fun save(snapshot: LearningSnapshot) = synchronized(lock) {
        snapshot.validate()
        val bytes = Json.encodeToString(LearningSnapshot.serializer(),snapshot).encodeToByteArray()
        require(bytes.size <= MAX_BYTES) { "快照超过大小限制" }
        try {
            FileOutputStream(staging).use { it.write(bytes); it.fd.sync() }
            java.nio.file.Files.move(staging.toPath(),file(snapshot.savedAt).toPath(),
                java.nio.file.StandardCopyOption.ATOMIC_MOVE, java.nio.file.StandardCopyOption.REPLACE_EXISTING)
        } finally {
            if (staging.isFile) staging.delete()
        }
        notice.value = ""
        revision.value += 1
    }

    @OptIn(ExperimentalEncodingApi::class)
    fun attachScreenshot(snapshot: LearningSnapshot, png: ByteArray) = synchronized(lock) {
        check(load(snapshot.savedAt) == snapshot) { "快照已替换或删除，不附加旧图片" }
        save(snapshot.copy(screenshotPng = Base64.encode(png)))
    }

    /** 附加有损 WebP（新格式）。 */
    @OptIn(ExperimentalEncodingApi::class)
    fun attachWebp(snapshot: LearningSnapshot, image: ByteArray) = synchronized(lock) {
        check(load(snapshot.savedAt) == snapshot) { "快照已替换或删除，不附加旧图片" }
        save(snapshot.copy(screenshotWebp = Base64.encode(image)))
    }

    fun load(savedAt: Long? = null): LearningSnapshot? = synchronized(lock) {
        if (staging.isFile) staging.delete()
        if (savedAt == null) return@synchronized list().firstOrNull()?.let { load(it.savedAt) }
        val current = file(savedAt)
        if (current.isFile) return@synchronized read(current)
        null
    }

    fun verifyCurrent(snapshot: LearningSnapshot, id: Int, candidate: LearnCandidate, background: Boolean = false,
        blocked: (String) -> Boolean) {
        check(load(snapshot.savedAt) == snapshot) { "快照已替换或删除，请重新打开" }
        require(!blocked(snapshot.tree.appId)) { "白名单应用不能学习" }
        snapshot.layer(background).verify(id,candidate)
    }

    fun verifyWindow(snapshot: LearningSnapshot, index: Int, id: Int, candidate: LearnCandidate,
        blocked: (String) -> Boolean) {
        check(load(snapshot.savedAt) == snapshot) { "快照已替换或删除，请重新打开" }
        require(!blocked(snapshot.tree.appId)) { "白名单应用不能学习" }
        snapshot.windowLayer(index).verify(id,candidate)
    }

    fun delete(savedAt: Long) = synchronized(lock) {
        val current = file(savedAt)
        check(!current.exists() || current.delete()) { "未能删除快照" }
        notice.value = ""
        revision.value += 1
    }

    companion object {
        private val lock = Any()
        val revision = MutableStateFlow(0L)
        val notice = MutableStateFlow("")
        private const val MAX_BYTES = 25 * 1024 * 1024

        /** 供用户回传的诊断文本（只含版本、机型、尺寸与失败原因，不含页面内容）。 */
        fun diagnostic(frame: LearningSnapshot): String = buildString {
            append("【快照诊断】\n")
            append("版本：").append(li.gkd.app.META.versionName).append('(').append(li.gkd.app.META.versionCode).append(")\n")
            append("设备：").append(android.os.Build.MANUFACTURER).append(' ').append(android.os.Build.MODEL)
                .append(" · Android ").append(android.os.Build.VERSION.RELEASE)
                .append(" (API ").append(android.os.Build.VERSION.SDK_INT).append(")\n")
            append("快照：节点 ").append(frame.tree.nodes.size)
                .append(if (frame.tree.complete) " · 控件树完整" else " · 控件树不完整")
                .append(" · 画布 ").append(frame.width).append('x').append(frame.height)
                .append(if (frame.windows.isEmpty()) "" else " · 同应用窗口 ${frame.windows.size} 个").append('\n')
            append("图片：").append(when {
                frame.hasPicture -> "已保存"
                frame.imageReason != null -> "未保存 · ${frame.imageReason}"
                else -> "未保存 · 此快照未记录原因（旧版快照）"
            })
        }
    }
}
