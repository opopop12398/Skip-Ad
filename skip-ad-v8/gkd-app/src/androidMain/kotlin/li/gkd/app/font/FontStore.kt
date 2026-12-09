package li.gkd.app.font

import android.content.Context
import android.net.Uri
import android.webkit.WebResourceResponse
import io.ktor.client.request.header
import io.ktor.client.request.prepareGet
import io.ktor.client.statement.bodyAsChannel
import io.ktor.utils.io.readAvailable
import java.io.File
import java.io.FileInputStream
import java.security.MessageDigest
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import li.gkd.app.app
import li.gkd.app.network.NetworkClients

/**
 * v2.1.21 字体仓库（androidMain：文件/网络/ContentResolver）。
 *
 * ───────── 数据面 ─────────
 * · 内置目录 = [FontCatalog]（五款 OFL/CC0 免费字体，Gitee extras 分支托管）；
 * · 本机字体 = filesDir/fonts/（下载/导入统一落盘；导入名前缀 imported-）；
 * · H5 消费 = fontListJson（清单+就绪态+进度）/ fontDownloadAsync /
 *   fontProgressJson / fontImportAsync / fontDeleteAsync；@font-face 的
 *   src=localfont/<file> 由 MainActivity.shouldInterceptRequest 映射本目录
 *   （[serve]，文件名安全闸 [FontCatalog.safeFontName] 强制）。
 *
 * ───────── 下载纪律（§一/§三十.2 同族规约的字体版）─────────
 * · 静态序双源：Gitee raw（国内直连首选）→ GitHub raw（兜底）——无预探测、
 *   点击即下（用户明令「下载直接开始，不要每次测速判断」的字体版语义）；
 * · 断点续传：.part + Range（bytes=<已下载>-）；206 续传 / 200 重来；
 * · 完整性闸：SHA-256 == 目录钉死值才落正式名（与 APK 更新链同纪律——
 *   「同代缓存毒字节」对字体同样致命：错字节字体装进 WebView 渲染崩溃）；
 * · 单任务串行：同一时刻至多一个下载（字体非紧急资源，排队语义清晰），
 *   进度经 [progressJson] 由 H5 轮询（0.7s——与更新下载进度轮询同口径）；
 * · 失败保留 .part（下次续传），用户可重试；取消如实上抛不重试。
 */
object FontStore {

    fun fontsDir(): File = File(app.filesDir, "fonts").apply { mkdirs() }

    /* ───────── 下载状态（H5 轮询面）───────── */

    @Volatile private var activeId: String? = null
    @Volatile private var activeProgress: Int = 0
    @Volatile private var activeError: String? = null

    fun progressJson(): String {
        val id = activeId ?: return "{\"active\":false}"
        val err = activeError?.let { ",\"error\":\"${escape(it)}\"" } ?: ""
        return "{\"active\":true,\"id\":\"${escape(id)}\",\"progress\":$activeProgress$err}"
    }

    /* ───────── 清单（目录 + 本机合并）───────── */

    fun listJson(): String {
        val dir = fontsDir()
        val onDisk = dir.listFiles()?.associate { it.name to it.length() } ?: emptyMap()
        val sb = StringBuilder(512)
        sb.append("{\"ok\":true,\"items\":[")
        var first = true
        for (e in FontCatalog.FONTS) {
            if (!first) sb.append(',')
            first = false
            val ready = onDisk.containsKey(e.file)
            val downloading = activeId == e.id
            sb.append("{\"id\":\"").append(e.id)
                .append("\",\"name\":\"").append(escape(e.name))
                .append("\",\"desc\":\"").append(escape(e.desc))
                /* v2.1.26：分类透传（H5 折叠分组——用户指令「列表可以折叠
                 * 可以收起」）；导入字体独立「导入字体」组。 */
                .append("\",\"category\":\"").append(escape(e.category))
                .append("\",\"file\":\"").append(e.file)
                .append("\",\"size\":").append(e.size)
                .append(",\"license\":\"").append(escape(e.license))
                .append("\",\"state\":\"").append(
                    when {
                        downloading -> "downloading"
                        ready -> "ready"
                        else -> "none"
                    },
                )
                .append("\",\"progress\":").append(if (downloading) activeProgress else 0)
                .append(",\"imported\":false}")
        }
        // 导入字体（imported- 前缀，按时间倒序）
        val imports = dir.listFiles()
            ?.filter { it.name.startsWith("imported-") }
            ?.sortedByDescending { it.name }
            .orEmpty()
        for (f in imports) {
            if (!FontCatalog.safeFontName(f.name)) continue
            sb.append(",{\"id\":\"").append(escape(f.name))
                .append("\",\"name\":\"").append(escape(displayImportName(f.name)))
                .append("\",\"desc\":\"已导入\",\"category\":\"导入字体\",\"file\":\"").append(escape(f.name))
                .append("\",\"size\":").append(f.length())
                .append(",\"license\":\"本机导入\",\"state\":\"ready\",\"progress\":0,\"imported\":true}")
        }
        sb.append("]}")
        return sb.toString()
    }

    private fun displayImportName(fileName: String): String {
        // imported-<ms>-<base>.<ext> → <base>.<ext>
        val rest = fileName.removePrefix("imported-")
        val cut = rest.indexOf('-', rest.takeWhile { it.isDigit() }.length.coerceAtMost(rest.length))
        return if (cut in 0 until rest.length - 1) rest.substring(cut + 1) else rest
    }

    /* ───────── 下载（Gitee 首道 → GitHub 兜底；Range 续传；SHA-256 闸）───────── */

    suspend fun downloadAsync(id: String): String = withContext(Dispatchers.IO) {
        val entry = FontCatalog.byId(id)
            ?: return@withContext "{\"ok\":false,\"error\":\"未知字体\"}"
        if (activeId != null) {
            return@withContext "{\"ok\":false,\"error\":\"已有字体在下载（排队中），稍候\"}"
        }
        val dir = fontsDir()
        if (File(dir, entry.file).isFile) {
            return@withContext "{\"ok\":true,\"already\":true}"
        }
        synchronized(this@FontStore) { activeId = id; activeProgress = 0; activeError = null }
        try {
            /* v2.1.24：通道序由目录按体积分道（大字体 Gitee raw 匿名 10MB
             * login wall 规避——代理链前置；小字体 Gitee 首道不变）。任一
             * 通道成功即止，失败保留 .part 续传语义不变。 */
            var done = false
            for (url in entry.channels) {
                if (downloadOne(url, entry)) { done = true; break }
            }
            if (done && File(dir, entry.file).isFile) {
                "{\"ok\":true}"
            } else {
                "{\"ok\":false,\"error\":\"${escape(activeError ?: "下载失败，稍后重试（已保留断点）")}\"}"
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Throwable) {
            "{\"ok\":false,\"error\":\"${escape(e.message ?: "下载异常")}\"}"
        } finally {
            synchronized(this@FontStore) {
                // 进度面板收尾：保留最后一次进度 800ms 供 H5 轮询终态
                activeId = null
            }
        }
    }

    /** 单源下载；返回 true=成功。失败保留 .part（断点；跨通道续传由
     *  200-重来/206-续写的状态码分派天然安全——见 downloadOne 内 when 分支）。 */
    private suspend fun downloadOne(url: String, entry: FontCatalog.Entry): Boolean {
        val dir = fontsDir()
        val part = File(dir, entry.file + ".part")
        val start = if (part.isFile) part.length() else 0L
        try {
            NetworkClients.downloadClient.prepareGet(url) {
                if (start > 0) header("Range", "bytes=$start-")
            }.execute { resp ->
                val status = resp.status.value
                when {
                    status == 206 -> {
                        // 续传：追加（.part 续写）
                    }
                    status == 200 -> {
                        // 服务端不支持 Range（或 start=0）——整文件重下
                        part.delete()
                    }
                    status == 404 -> {
                        activeError = "源上没有这个字体（404）"
                        return@execute false
                    }
                    status == 429 || status == 403 -> {
                        activeError = "源限流（$status）"
                        return@execute false
                    }
                    else -> {
                        activeError = "源返回 $status"
                        return@execute false
                    }
                }
                val totalHeader = resp.headers["Content-Range"]
                    ?.substringAfter('/', "")
                    ?.toLongOrNull()
                    ?: resp.headers["Content-Length"]?.toLongOrNull()?.plus(start)
                    ?: entry.size
                val expectTotal = if (start in 1 until entry.size) start + (totalHeader ?: 0L) else totalHeader
                val channel = resp.bodyAsChannel()
                val raf = java.io.RandomAccessFile(part, "rw")
                var written = start
                try {
                    raf.seek(start)
                    val buf = ByteArray(64 * 1024)
                    while (true) {
                        val n = channel.readAvailable(buf, 0, buf.size)
                        if (n < 0) break
                        if (n == 0) continue
                        raf.write(buf, 0, n)
                        written += n
                        val total = if (expectTotal > 0) expectTotal else entry.size
                        activeProgress = ((written * 100) / total).toInt().coerceIn(0, 99)
                    }
                } finally {
                    raf.close()
                }
                if (written != entry.size) {
                    activeError = "下载不完整（$written/${entry.size}）——已保留断点，稍后重试"
                    return@execute false
                }
                // SHA-256 完整性闸（错字节字体绝不上墙——与 APK 同纪律）
                val sha = sha256Of(part)
                if (!sha.equals(entry.sha256, ignoreCase = true)) {
                    part.delete()
                    activeError = "校验失败（SHA-256 不符）——已重新下载起点"
                    return@execute false
                }
                val dest = File(dir, entry.file)
                if (dest.isFile) dest.delete()
                if (!part.renameTo(dest)) {
                    part.copyTo(dest, overwrite = true)
                    part.delete()
                }
                activeProgress = 100
                return@execute true
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Throwable) {
            activeError = e.message ?: "网络异常"
            return false
        }
        return false
    }

    private fun sha256Of(f: File): String {
        val md = MessageDigest.getInstance("SHA-256")
        FileInputStream(f).use { ins ->
            val buf = ByteArray(64 * 1024)
            while (true) {
                val n = ins.read(buf)
                if (n < 0) break
                md.update(buf, 0, n)
            }
        }
        return md.digest().joinToString("") { "%02x".format(it) }
    }

    /* ───────── 导入（系统文件选择器 URI → 本机落盘）───────── */

    suspend fun importAsync(uri: Uri, resolver: android.content.ContentResolver): String =
        withContext(Dispatchers.IO) {
            try {
                val display = queryDisplayName(uri, resolver) ?: uri.lastPathSegment ?: "font.ttf"
                val name = FontCatalog.importFileName(display, System.currentTimeMillis())
                    ?: return@withContext "{\"ok\":false,\"error\":\"仅支持 .ttf / .otf / .woff / .woff2 字体文件\"}"
                val dir = fontsDir()
                val tmp = File(dir, name + ".part")
                resolver.openInputStream(uri)?.use { ins ->
                    File(tmp.path).outputStream().use { outs -> ins.copyTo(outs) }
                } ?: return@withContext "{\"ok\":false,\"error\":\"无法读取所选文件\"}"
                // 魔数闸：ttf/otf/woff/woff2 起始字节四选一（防误选可执行/图片等）
                FileInputStream(tmp).use { ins ->
                    val head = ByteArray(4)
                    val n = ins.read(head)
                    val ok = n == 4 && (
                        head.contentEquals(byteArrayOf(0, 1, 0, 0)) ||
                            String(head) == "OTTO" || String(head) == "true" ||
                            String(head) == "wOFF" || String(head, 0, 3) == "wOF"
                        )
                    if (!ok) {
                        tmp.delete()
                        return@withContext "{\"ok\":false,\"error\":\"不是有效的字体文件（校验失败）\"}"
                    }
                }
                val dest = File(dir, name)
                if (!tmp.renameTo(dest)) {
                    tmp.copyTo(dest, overwrite = true)
                    tmp.delete()
                }
                "{\"ok\":true,\"name\":\"${escape(stripExt(display))}\",\"file\":\"${escape(name)}\"}"
            } catch (e: CancellationException) {
                throw e
            } catch (e: Throwable) {
                "{\"ok\":false,\"error\":\"${escape(e.message ?: "导入失败")}\"}"
            }
        }

    private fun queryDisplayName(uri: Uri, resolver: android.content.ContentResolver): String? =
        try {
            resolver.query(uri, null, null, null, null)?.use { c ->
                val idx = c.getColumnIndex(android.provider.OpenableColumns.DISPLAY_NAME)
                if (idx >= 0 && c.moveToFirst()) c.getString(idx) else null
            }
        } catch (_: Throwable) {
            null
        }

    private fun stripExt(name: String): String = name.substringBeforeLast('.')

    /* ───────── 删除（正在使用的字体由 H5 先改回默认字族再删）───────── */

    fun delete(file: String): String {
        if (!FontCatalog.safeFontName(file)) return "{\"ok\":false,\"error\":\"非法文件名\"}"
        val f = File(fontsDir(), file)
        if (!f.isFile) return "{\"ok\":false,\"error\":\"文件不存在\"}"
        f.delete()
        File(fontsDir(), file + ".part").delete()
        return "{\"ok\":true}"
    }

    /* ───────── WebView 服务（shouldInterceptRequest 映射）───────── */

    fun serve(fileName: String): WebResourceResponse? {
        if (!FontCatalog.safeFontName(fileName)) return null
        val f = File(fontsDir(), fileName)
        if (!f.isFile) return null
        return try {
            WebResourceResponse(
                FontCatalog.fontMime(fileName),
                null,
                FileInputStream(f),
            )
        } catch (_: Throwable) {
            null
        }
    }

    private fun escape(s: String): String {
        val b = StringBuilder(s.length + 8)
        for (c in s) {
            when {
                c == '"' -> b.append("\\\"")
                c == '\\' -> b.append("\\\\")
                c == '\n' -> b.append("\\n")
                c == '\r' -> b.append("\\r")
                c == '\t' -> b.append("\\t")
                c < ' ' -> b.append(String.format("\\u%04x", c.code))
                else -> b.append(c)
            }
        }
        return b.toString()
    }
}
