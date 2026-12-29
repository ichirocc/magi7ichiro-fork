package com.magi.app.ui

import org.json.JSONException
import org.json.JSONObject

/** 公開済みの新しい版。[sha256] は GitHub が添付ファイルごとに返す値（小文字の 16 進）。 */
data class AppRelease(val version: String, val fileName: String, val url: String, val sha256: String, val size: Long)

internal const val UPDATE_LATEST_URL = "https://api.github.com/repos/ichirocc/magi7ichiro-fork/releases/latest"
private const val UPDATE_DOWNLOAD_PREFIX = "https://github.com/ichirocc/magi7ichiro-fork/releases/download/"
private const val UPDATE_MAX_BYTES = 500L * 1024 * 1024

/** 添付の名前（release-build.yml の publish-release と同じ形）。 */
internal fun updateApkName(version: String) = "MagiShiftOptimizer-$version.apk"

/** releases/latest の応答から、入れられる版を読む。タグ・添付・照合の値のどれかが約束の形でなければ null。 */
internal fun parseLatestRelease(json: String): AppRelease? = try {
    val root = JSONObject(json)
    val version = Regex("^v(\\d{1,5}\\.\\d{1,5}\\.\\d{1,5})$").find(root.getString("tag_name"))?.groupValues?.get(1)
    val assets = root.getJSONArray("assets")
    val asset = version?.let { v -> (0 until assets.length()).map { assets.getJSONObject(it) }.firstOrNull { it.getString("name") == updateApkName(v) } }
    val sha = asset?.let { Regex("^sha256:([0-9a-fA-F]{64})$").find(it.optString("digest"))?.groupValues?.get(1)?.lowercase() }
    val url = asset?.getString("browser_download_url").orEmpty()
    val size = asset?.getLong("size") ?: 0L
    if (version == null || sha == null || !url.startsWith(UPDATE_DOWNLOAD_PREFIX) || size !in 1..UPDATE_MAX_BYTES) null
    else AppRelease(version, updateApkName(version), url, sha, size)
} catch (_: JSONException) { null }

/** [latest] が [current] より新しいか（数の組で比べる。読めない版は新しいと見ない）。 */
internal fun isNewerVersion(latest: String, current: String): Boolean {
    fun parts(v: String) = v.split('.').map { it.toIntOrNull() }.takeIf { null !in it }?.filterNotNull()
    val a = parts(latest) ?: return false
    val b = parts(current) ?: return false
    for (i in 0 until maxOf(a.size, b.size)) {
        val d = a.getOrElse(i) { 0 }.compareTo(b.getOrElse(i) { 0 })
        if (d != 0) return d > 0
    }
    return false
}
