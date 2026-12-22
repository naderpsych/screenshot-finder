package com.nader.screenfinder

import android.app.Activity
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.provider.Settings
import androidx.core.content.FileProvider
import java.io.File
import java.net.URL
import java.security.MessageDigest
import javax.net.ssl.HttpsURLConnection
import kotlinx.coroutines.*
import org.json.JSONArray

object Updates {
    // Remove only installers from our own cache, never files in Downloads.
    internal fun cleanup(cache: File, installed: Int):List<String> {
        val result=mutableListOf<String>()
        val pattern=Regex("""Screenote-([0-9]+)\.apk""")
        val expired=System.currentTimeMillis()-86400000L
        File(cache,"updates").listFiles()?.forEach { file ->
            val code=pattern.matchEntire(file.name)?.groupValues?.get(1)?.toIntOrNull()
            if (file.isFile && ((code!=null && code<=installed) ||
                (file.name.startsWith("download") && file.extension=="apk" && file.lastModified()<expired)))
                result.add(file.name+" · "+if (file.delete()) "נמחק" else "לא נמחק")
        }
        return result
    }

    internal fun recordCleanup(c:android.content.Context) {
        val prefs=c.getSharedPreferences("installers",android.content.Context.MODE_PRIVATE)
        val removed=cleanup(c.cacheDir,BuildConfig.VERSION_CODE)
        if (removed.isNotEmpty() || prefs.getInt("version",0)!=BuildConfig.VERSION_CODE) {
            val details=removed.joinToString("\n").ifBlank { "בפתיחה הראשונה לא נמצאו קובצי התקנה ישנים לניקוי" }
            prefs.edit().putInt("version",BuildConfig.VERSION_CODE).putString("report",details).apply()
        }
    }

    private const val repo = "naderpsych/screenshot-finder"
    private const val api = "https://api.github.com/repos/$repo/releases?per_page=50"
    data class Release(val version: Int, val size: Long, val digest: String) {
        val url get() = "https://github.com/$repo/releases/download/fast-$version/Screenote-Fast.apk"
    }

    fun parse(json: String): Release? {
        val rows = JSONArray(json)
        var best: Release? = null
        for (i in 0 until rows.length()) {
            val item = rows.getJSONObject(i)
            if (item.optBoolean("draft")) continue
            val version = Regex("fast-([0-9]+)").matchEntire(item.optString("tag_name"))
                ?.groupValues?.get(1)?.toIntOrNull() ?: continue
            if (version <= (best?.version ?: BuildConfig.VERSION_CODE)) continue
            val assets = item.getJSONArray("assets")
            for (j in 0 until assets.length()) {
                val asset = assets.getJSONObject(j)
                if (asset.optString("name") != "Screenote-Fast.apk") continue
                val digest = asset.optString("digest").removePrefix("sha256:")
                val size = asset.getLong("size")
                require(size in 1L..800000000L && digest.matches(Regex("[a-f0-9]{64}")))
                best = Release(version, size, digest)
            }
        }
        return best
    }

    private fun connect(url: String) = (URL(url).openConnection() as HttpsURLConnection).apply {
        connectTimeout = 15000
        readTimeout = 45000
        setRequestProperty("User-Agent", "Screenote-Fast")
    }

    suspend fun checkLatest() = withContext(Dispatchers.IO) {
        val request = connect(api)
        try {
            parse(request.inputStream.bufferedReader().use { it.readText() })
        } finally { request.disconnect() }
    }

    @Suppress("DEPRECATION")
    suspend fun fetch(a: Activity, r: Release, progress: (Int) -> Unit): File = withContext(Dispatchers.IO) {
        val dir = File(a.cacheDir, "updates").apply { mkdirs() }
        val apk = File(dir, "Screenote-${r.version}.apk")
        val tmp = File.createTempFile("download", ".apk", dir)
        val request = connect(r.url)
        try {
            val hash = MessageDigest.getInstance("SHA-256")
            var count = 0L
            var shown = -1
            request.inputStream.use { input ->
                tmp.outputStream().use { out ->
                    val buf = ByteArray(65536)
                    while (true) {
                        ensureActive()
                        val n = input.read(buf)
                        if (n < 0) break
                        count += n
                        require(count <= r.size)
                        hash.update(buf, 0, n)
                        out.write(buf, 0, n)
                        val pct = (count * 100 / r.size).toInt()
                        if (pct != shown) {
                            shown = pct
                            withContext(Dispatchers.Main) { progress(pct) }
                        }
                    }
                }
            }
            require(count == r.size && hash.digest().joinToString("") { "%02x".format(it) } == r.digest)
            val pm = a.packageManager
            val next = checkNotNull(pm.getPackageArchiveInfo(tmp.path, PackageManager.GET_SIGNATURES))
            val installed = pm.getPackageInfo(a.packageName, PackageManager.GET_SIGNATURES)
            require(next.packageName == a.packageName && next.versionCode == r.version)
            require(!next.signatures.isNullOrEmpty() && next.signatures.contentEquals(installed.signatures))
            check(tmp.renameTo(apk))
            a.getSharedPreferences("installers",android.content.Context.MODE_PRIVATE).edit()
                .putString("download",apk.absolutePath).apply()
            apk
        } finally {
            request.disconnect()
            tmp.delete()
        }
    }

    fun install(a: Activity, file: File): Boolean {
        if (!a.packageManager.canRequestPackageInstalls()) {
            a.startActivity(Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:" + a.packageName)))
            return false
        }
        val uri = FileProvider.getUriForFile(a, a.packageName + ".updates", file)
        a.startActivity(Intent(Intent.ACTION_VIEW).setDataAndType(uri, "application/vnd.android.package-archive")
            .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION))
        return true
    }
}
