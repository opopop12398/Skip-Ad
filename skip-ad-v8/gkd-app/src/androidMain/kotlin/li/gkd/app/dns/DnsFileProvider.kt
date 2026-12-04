package li.gkd.app.dns

import android.content.ContentProvider
import android.content.ContentValues
import android.content.Context
import android.database.Cursor
import android.database.MatrixCursor
import android.net.Uri
import android.os.ParcelFileDescriptor
import android.provider.OpenableColumns
import java.io.File
import java.io.FileNotFoundException

/**
 * 极简 FileProvider。
 *
 * 原版用的是 `androidx.core.content.FileProvider`，本项目不带 AndroidX（保持底座的
 * 零依赖构建），所以自己实现一份：把 cacheDir 下的文件用 `content://` 暴露给分享面板，
 * 接收方拿到的是可读句柄，不会暴露 file:// 路径（Android 7+ 已禁止）。
 *
 * 安全边界：只放行 cacheDir 之内的文件。URI 里带的是绝对路径参数，收到请求先做
 * canonicalPath 前缀校验，`../` 穿越和指向别处的路径一律 SecurityException。
 */
class DnsFileProvider : ContentProvider() {

    companion object {
        const val AUTHORITY_SUFFIX = ".dnsfileprovider"

        fun authority(ctx: Context) = ctx.packageName + AUTHORITY_SUFFIX

        /** 把 cacheDir 内的文件包成 content:// URI。 */
        fun uriFor(ctx: Context, file: File): Uri =
            Uri.Builder()
                .scheme("content")
                .authority(authority(ctx))
                .appendPath("f")
                .appendQueryParameter("p", file.absolutePath)
                .build()
    }

    override fun onCreate(): Boolean = true

    private fun resolve(uri: Uri): File {
        val ctx = context ?: throw FileNotFoundException("no context")
        val raw = uri.getQueryParameter("p") ?: throw FileNotFoundException("缺少路径参数")
        val f = File(Uri.decode(raw)).canonicalFile
        val base = ctx.cacheDir.canonicalPath + File.separator
        if (!f.path.startsWith(base)) throw SecurityException("拒绝访问 cacheDir 之外的文件")
        if (!f.isFile) throw FileNotFoundException(f.path)
        return f
    }

    override fun openFile(uri: Uri, mode: String): ParcelFileDescriptor =
        ParcelFileDescriptor.open(resolve(uri), ParcelFileDescriptor.MODE_READ_ONLY)

    override fun getType(uri: Uri): String = when (resolve(uri).extension.lowercase()) {
        "json" -> "application/json"
        "csv" -> "text/csv"
        "txt", "log" -> "text/plain"
        else -> "application/octet-stream"
    }

    /**
     * 分享面板和一部分接收方会读 `_display_name` 来显示文件名；不给的话它们只能显示
     * 一串哈希。这里只回这两列，够用且不泄露目录结构。
     */
    override fun query(
        uri: Uri,
        projection: Array<out String>?,
        selection: String?,
        selectionArgs: Array<out String>?,
        sortOrder: String?
    ): Cursor {
        val f = resolve(uri)
        val cols = arrayOf(OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE)
        return MatrixCursor(cols, 1).apply {
            addRow(arrayOf<Any>(f.name, f.length()))
        }
    }

    override fun insert(uri: Uri, values: ContentValues?): Uri? = null

    override fun delete(uri: Uri, selection: String?, selectionArgs: Array<out String>?): Int = 0

    override fun update(
        uri: Uri,
        values: ContentValues?,
        selection: String?,
        selectionArgs: Array<out String>?
    ): Int = 0
}
