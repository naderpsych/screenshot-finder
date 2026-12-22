package com.nader.screenfinder.data

import android.content.Context
import android.net.Uri
import androidx.room.withTransaction
import com.nader.screenfinder.scan.Scanner
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.util.UUID

object Backup {
    const val SAVED="הגיבוי נשמר ואומת"
    const val RESTORED="השחזור הסתיים"
    // Never replace or close the live file. Room validates and migrates a disposable copy.
    private suspend fun temporary(c: Context, action: suspend (String) -> String): String =
        withContext(Dispatchers.IO) {
            val name = "transfer-" + UUID.randomUUID() + ".db"
            try {
                action(name)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                "הפעולה נכשלה. בדוק את הקובץ ואת המקום הפנוי. הנתונים באפליקציה נשמרו"
            } finally {
                c.deleteDatabase(name)
            }
        }

    private suspend fun batches(dao: ShotDao, process: suspend (List<Shot>) -> Unit) {
        var last = Long.MIN_VALUE
        while (true) {
            val rows = dao.batchAfter(last)
            if (rows.isEmpty()) return
            process(rows)
            last = rows.last().id
        }
    }

    suspend fun export(c: Context, target: Uri): String = temporary(c) { name ->
        val live = Db.get(c)
        val snapshot = Db.temporary(c, name)
        try {
            live.withTransaction {
                snapshot.withTransaction {
                    batches(live.dao()) { snapshot.dao().insertAll(it) }
                }
                for (rule in live.dao().rules()) snapshot.dao().addRule(rule)
                check(snapshot.dao().countAll() == live.dao().countAll())
            }
        } finally {
            snapshot.close()
        }
        val file = c.getDatabasePath(name)
        checkNotNull(c.contentResolver.openOutputStream(target, "wt")).use { out ->
            file.inputStream().use { check(it.copyTo(out) == file.length()) }
        }
        // Verify the saved copy before reporting success or retiring any prior copy.
        fun digest(input: java.io.InputStream):ByteArray = input.use {
            val md=java.security.MessageDigest.getInstance("SHA-256")
            val buf=ByteArray(65536)
            while (true) {
                val count=it.read(buf)
                if (count<0) break
                md.update(buf,0,count)
            }
            md.digest()
        }
        check(digest(file.inputStream()).contentEquals(digest(checkNotNull(c.contentResolver.openInputStream(target)))))
        SAVED
    }

    suspend fun import(c: Context, source: Uri): String = temporary(c) { name ->
        val file = c.getDatabasePath(name)
        file.parentFile?.mkdirs()
        checkNotNull(c.contentResolver.openInputStream(source)).use { input ->
            file.outputStream().use { input.copyTo(it) }
        }
        check(file.length() >= 4096)
        check(file.inputStream().use { it.readNBytesCompat(16) } == "SQLite format 3\u0000")
        val backup = Db.temporary(c, name)
        val live = Db.get(c)
        var applied = 0
        var skipped = 0
        try {
            backup.openHelper.writableDatabase.query("PRAGMA integrity_check").use {
                check(it.moveToFirst() && it.getString(0) == "ok")
            }
            val gallery = Scanner.list(c).groupBy { it.name }
            live.withTransaction {
                val dao = live.dao()
                val rules = dao.rules().map { it.name }.toMutableSet()
                for (rule in backup.dao().rules()) {
                    if (rules.add(rule.name)) dao.addRule(rule.copy(id = 0))
                }
                batches(backup.dao()) { rows ->
                    val additions=mutableListOf<Shot>()
                    for (row in rows) {
                        val candidates = gallery[row.name].orEmpty()
                        val match = candidates.firstOrNull { it.id == row.id && it.date == row.date }
                            ?: candidates.singleOrNull { it.date == row.date }
                        if (match == null) {
                            skipped++
                            continue
                        }
                        val old = dao.one(match.id)
                        if (old != null && (old.name != match.name || old.date != match.date)) {
                            skipped++
                            continue
                        }
                        val manual = old?.userCat ?: row.userCat
                        val base = when {
                            old==null || !old.scanned || old.failed -> row
                            row.deepDone && !row.failed && !old.deepDone -> row
                            else -> old
                        }
                        val merged = base.copy(id = match.id, userCat = manual,
                            category = manual ?: base.category, secondary = if (manual==null) base.secondary else null)
                        if (old == null) additions.add(merged) else dao.update(merged)
                        applied++
                    }
                    if (additions.isNotEmpty()) dao.insertAll(additions)
                }
            }
        } finally {
            backup.close()
        }
        "$RESTORED · הותאמו $applied · ללא התאמה $skipped"
    }

    private fun java.io.InputStream.readNBytesCompat(n: Int): String {
        val bytes = ByteArray(n)
        java.io.DataInputStream(this).readFully(bytes)
        return String(bytes, Charsets.US_ASCII)
    }
}
