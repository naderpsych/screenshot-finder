package com.nader.screenfinder.scan

import android.content.ContentUris
import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import android.provider.MediaStore
import com.nader.screenfinder.data.Shot
import com.nader.screenfinder.data.ShotDao

object Scanner {
    data class Meta(val id: Long, val name: String, val date: Long, val size: Long = 0)

    fun list(c: Context): List<Meta> {
        val out = ArrayList<Meta>()
        c.contentResolver.query(
                MediaStore.Images.Media.EXTERNAL_CONTENT_URI,
                arrayOf(
                    MediaStore.Images.Media._ID,
                    MediaStore.Images.Media.DISPLAY_NAME,
                    MediaStore.Images.Media.DATE_ADDED,
                    MediaStore.Images.Media.SIZE
                ),
                "${MediaStore.Images.Media.BUCKET_DISPLAY_NAME}=?",
                arrayOf("Screenshots"),
                "${MediaStore.Images.Media.DATE_ADDED} DESC"
            )?.use { cur ->
                val iId = cur.getColumnIndexOrThrow(MediaStore.Images.Media._ID)
                val iName = cur.getColumnIndexOrThrow(MediaStore.Images.Media.DISPLAY_NAME)
                val iDate = cur.getColumnIndexOrThrow(MediaStore.Images.Media.DATE_ADDED)
                while (cur.moveToNext()) {
                    out.add(Meta(cur.getLong(iId), cur.getString(iName) ?: "", cur.getLong(iDate), cur.getLong(3)))
                }
            } ?: error("Gallery unavailable")
        return out
    }

    // Screenshot_20240115_143022_Chrome.jpg -> Chrome
    fun sourceApp(name: String): String? {
        Origins.app(name)?.let { return it }
        val base = name.substringBeforeLast('.')
        val parts = base.split('_')
        if (parts.size >= 4 && parts[0].startsWith("Screenshot", true)) {
            val app = parts.subList(3, parts.size).joinToString("_")
            if (app.isNotBlank() && !app[0].isDigit()) return app
        }
        return null
    }

    /** instant first sorting, straight from the file name - replaced later by real understanding */
    private val appNames = mapOf(
        "facebook" to "פייסבוק", "instagram" to "אינסטגרם", "whatsapp" to "וואטסאפ",
        "telegram" to "טלגרם", "messenger" to "מסנג'ר", "chrome" to "דפדפן",
        "gmail" to "מייל", "youtube" to "יוטיוב", "maps" to "מפות", "gallery" to "גלריה",
        "photos" to "גלריה", "phone" to "טלפון", "play store" to "חנות אפליקציות",
        "pdf viewer" to "מסמכים", "one ui home" to "מסך הבית", "tiktok" to "טיקטוק",
        "linkedin" to "לינקדאין", "twitter" to "טוויטר", "x" to "טוויטר"
    )

    fun provisional(app: String?): String {
        val a = app?.lowercase()?.trim() ?: return "ממתין לסריקה"
        for ((k, v) in appNames) if (a == k || (k.length > 1 && a.contains(k))) return v
        return app
    }

    suspend fun diff(c: Context, dao: ShotDao, onList: (List<Meta>) -> Unit = {}) {
        val cur = list(c)
        onList(cur)
        val known = dao.allIds().toHashSet()
        val newOnes = cur.filter { it.id !in known }
            .map {
                val app = sourceApp(it.name)
                Shot(
                    id = it.id, name = it.name, date = it.date, sourceApp = app,
                    category = provisional(app)
                )
            }
        if (newOnes.isNotEmpty()) dao.insertAll(newOnes)
        val curIds = cur.map { it.id }.toHashSet()
        val gone = known.filter { it !in curIds }
        // A partial media grant or a temporarily empty provider is not proof of deletion.
        if (gone.isEmpty()) {
            c.getSharedPreferences("sf", Context.MODE_PRIVATE).edit().remove("missingBatch").apply()
            return
        }
        if (android.os.Build.VERSION.SDK_INT >= 34 &&
            c.checkSelfPermission(android.Manifest.permission.READ_MEDIA_IMAGES) !=
            android.content.pm.PackageManager.PERMISSION_GRANTED) return
        val prefs = c.getSharedPreferences("sf", Context.MODE_PRIVATE)
        val suspect = known.size > 1 && (cur.isEmpty() || gone.size * 4 > known.size)
        val signature = gone.sorted().hashCode().toString()
        if (suspect && prefs.getString("missingBatch", null) != signature) {
            prefs.edit().putString("missingBatch", signature).apply()
            return
        }
        val absent = gone.filter { id ->
            c.contentResolver.query(uri(id), arrayOf(MediaStore.Images.Media._ID), null, null, null)
                ?.use { !it.moveToFirst() } ?: error("Gallery unavailable")
        }
        absent.chunked(500).forEach { dao.delete(it) }
        prefs.edit().remove("missingBatch").apply()
    }

    fun uri(id: Long): Uri = ContentUris.withAppendedId(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, id)

    fun load(c: Context, id: Long, maxDim: Int): Bitmap? {
        return try {
            val u = uri(id)
            c.contentResolver.openFileDescriptor(u, "r")?.use { fd ->
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeFileDescriptor(fd.fileDescriptor, null, bounds)
            var sample = 1
            while (maxOf(bounds.outWidth, bounds.outHeight) / sample > maxDim) sample *= 2
            val opts = BitmapFactory.Options().apply { inSampleSize = sample }
            BitmapFactory.decodeFileDescriptor(fd.fileDescriptor, null, opts)
            }
        } catch (e: Exception) {
            null
        }
    }
}
