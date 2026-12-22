package com.nader.screenfinder

import android.app.Activity
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.provider.Settings
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.pm.PackageInstaller
import android.os.Build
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
    data class Release(val version: Int, val size: Long, val digest: String, val arm: Boolean = false) {
        val url get() = "https://github.com/$repo/releases/download/fast-$version/Screenote-Fast${if (arm) "-arm64" else ""}.apk"
    }

    fun parse(json: String, arm64: Boolean = "arm64-v8a" in Build.SUPPORTED_ABIS): Release? {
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
                val name = asset.optString("name")
                val arm = arm64 && name == "Screenote-Fast-arm64.apk"
                if (!arm && name != "Screenote-Fast.apk") continue
                val digest = asset.optString("digest").removePrefix("sha256:")
                val size = asset.getLong("size")
                require(size in 1L..800000000L && digest.matches(Regex("[a-f0-9]{64}")))
                best = Release(version, size, digest, arm)
                if (arm) break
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
            require(count == r.size && hash.digest().joinToString("") { "%02x".format(it) } == r.digest) { "ההורדה חלקית או פגומה" }
            val pm = a.packageManager
            val next = checkNotNull(pm.getPackageArchiveInfo(tmp.path, PackageManager.GET_SIGNATURES))
            val installed = pm.getPackageInfo(a.packageName, PackageManager.GET_SIGNATURES)
            require(next.packageName == a.packageName && next.versionCode == r.version) { "גרסה או מזהה יישום שגויים" }
            require(!next.signatures.isNullOrEmpty() && next.signatures.contentEquals(installed.signatures)) { "חתימת העדכון שונה מהחתימה המותקנת" }
            check(tmp.renameTo(apk))
            a.getSharedPreferences("installers",android.content.Context.MODE_PRIVATE).edit()
                .putString("download",apk.absolutePath).apply()
            apk
        } finally {
            request.disconnect()
            tmp.delete()
        }
    }

    suspend fun install(a: Activity, file: File): Boolean {
        if (!a.packageManager.canRequestPackageInstalls()) {
            a.startActivity(Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:" + a.packageName)))
            return false
        }
        withContext(Dispatchers.IO) {
            val installer = a.packageManager.packageInstaller
            val params = PackageInstaller.SessionParams(PackageInstaller.SessionParams.MODE_FULL_INSTALL).apply {
                setAppPackageName(a.packageName)
                setSize(file.length())
                if (Build.VERSION.SDK_INT >= 31) setRequireUserAction(PackageInstaller.SessionParams.USER_ACTION_REQUIRED)
            }
            val id = installer.createSession(params)
            try {
                installer.openSession(id).use { session ->
                    session.openWrite("base.apk", 0, file.length()).use { out ->
                        file.inputStream().use { it.copyTo(out, 65536) }
                        session.fsync(out)
                    }
                    val flags = PendingIntent.FLAG_UPDATE_CURRENT or
                        (if (Build.VERSION.SDK_INT >= 31) PendingIntent.FLAG_MUTABLE else 0)
                    val callback = PendingIntent.getBroadcast(a, id, Intent(a, InstallResult::class.java), flags)
                    InstallResult.save(a, "")
                    session.commit(callback.intentSender)
                }
            } catch (e: Exception) {
                runCatching { installer.abandonSession(id) }
                throw e
            }
        }
        return true
    }
}

class InstallResult : BroadcastReceiver() {
    companion object {
        fun save(c: Context, msg: String) {
            c.getSharedPreferences("installers", Context.MODE_PRIVATE).edit()
                .putString("result" + BuildConfig.VERSION_CODE, msg).apply()
        }

        fun explain(status: Int): String = when (status) {
            PackageInstaller.STATUS_FAILURE_BLOCKED -> "המערכת חסמה את ההתקנה"
            PackageInstaller.STATUS_FAILURE_ABORTED -> "ההתקנה בוטלה או הופסקה"
            PackageInstaller.STATUS_FAILURE_INVALID -> "אנדרואיד דחה את קובץ ההתקנה"
            PackageInstaller.STATUS_FAILURE_CONFLICT -> "התנגשות עם חבילה מותקנת"
            PackageInstaller.STATUS_FAILURE_STORAGE -> "בעיית אחסון בזמן ההתקנה"
            PackageInstaller.STATUS_FAILURE_INCOMPATIBLE -> "העדכון אינו תואם למכשיר"
            else -> "ההתקנה נכשלה"
        }
    }

    @Suppress("DEPRECATION")
    override fun onReceive(c: Context, i: Intent) {
        val status = i.getIntExtra(PackageInstaller.EXTRA_STATUS, PackageInstaller.STATUS_FAILURE)
        when (status) {
            PackageInstaller.STATUS_PENDING_USER_ACTION -> try {
                val prompt = checkNotNull(i.getParcelableExtra<Intent>(Intent.EXTRA_INTENT))
                c.startActivity(prompt.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            } catch (e: Exception) {
                save(c, "לא ניתן לפתוח את אישור ההתקנה · " + e.javaClass.simpleName)
            }
            PackageInstaller.STATUS_SUCCESS -> save(c, "")
            else -> {
                val detail = i.getStringExtra(PackageInstaller.EXTRA_STATUS_MESSAGE).orEmpty().take(450)
                save(c, "${explain(status)} ($status)\n$detail")
            }
        }
    }
}
