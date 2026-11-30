package li.gkd.app.network

import kotlinx.serialization.Serializable

/**
 * Update manifest (update/latest.json) maintained by the update-manifest workflow of the source
 * repository. Field layout follows the Skip-Ad Guardian manifest schema.
 */
@Serializable
data class NewVersion(
    val versionName: String = "",
    val versionCode: Int = 0,
    val releaseTag: String? = null,
    val releaseNotes: String? = null,
    // v8.1.5：发布时间透传（版本页记录自愈用——检查更新确认「已是最新」时
    // 以本版清单重绘记录，发布日期来自本字段）。清单渠道读 update/latest.json
    // 的 publishedAt；GitHub API 渠道读 releases 的 published_at；旧清单/旧
    // API 无此字段 → 空串（向前向后兼容，ignoreUnknownKeys 反向不适用——
    // 缺字段取默认值）。
    val publishedAt: String = "",
    val apkUrl: String = "",
    // v8.0.9：下载镜像链（首源失败按序回退；全部走同一 SHA-256 校验）。
    // 旧清单无此字段 → 空列表（解析默认值，向前向后兼容）。
    val apkMirrors: List<String> = emptyList(),
    val apkSha256: String? = null,
    val apkSize: Long = 0,
    val packageName: String? = null,
) {
    /**
     * Guards against broken or poisoned manifests before anything is offered to the user: positive
     * version code, non-empty name, HTTPS download URL, and matching package identity.
     */
    fun validated(packageName: String): NewVersion {
        require(versionCode > 0) { "invalid versionCode: $versionCode" }
        require(versionName.isNotEmpty()) { "missing versionName" }
        require(apkUrl.startsWith("https://")) { "apkUrl is not https: $apkUrl" }
        if (!this.packageName.isNullOrEmpty() && this.packageName != packageName) {
            throw IllegalArgumentException("manifest package mismatch: ${this.packageName}")
        }
        return this
    }
}
