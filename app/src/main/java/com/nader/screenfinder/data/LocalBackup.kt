package com.nader.screenfinder.data

import android.content.ContentValues
import android.content.Context
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.MediaStore.Downloads
import androidx.work.*
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.TimeUnit

class LocalBackup(context: Context, params: WorkerParameters): CoroutineWorker(context,params) {
    override suspend fun doWork():Result {
        val c=applicationContext
        if (Build.VERSION.SDK_INT<29 || !prefs(c).getBoolean("automatic",false)) return Result.success()
        return if (save(c,true)!=null || runAttemptCount>=2) Result.success() else Result.retry()
    }

    companion object {
        private const val WORK="screenote-local-copy"
        private val lock=Mutex()
        fun prefs(c:Context)=c.getSharedPreferences("localBackups",Context.MODE_PRIVATE)
        fun enable(c:Context,on:Boolean) {
            prefs(c).edit().putBoolean("automatic",on).apply()
            val manager=WorkManager.getInstance(c)
            if (!on) manager.cancelUniqueWork(WORK)
            else manager.enqueueUniquePeriodicWork(WORK,ExistingPeriodicWorkPolicy.KEEP,
                PeriodicWorkRequestBuilder<LocalBackup>(12,TimeUnit.HOURS)
                    .setInitialDelay(12,TimeUnit.HOURS)
                    .setConstraints(Constraints.Builder().setRequiresStorageNotLow(true).build()).build())
        }

        @androidx.annotation.RequiresApi(29)
        suspend fun save(c:Context,automatic:Boolean):Uri? = withContext(Dispatchers.IO) {
            lock.withLock {
                val p=prefs(c)
                val dao=Db.get(c).dao()
                if (dao.countScanned()==0) {
                    p.edit().putString("error","אין עדיין תוצאות סריקה לגיבוי").apply()
                    return@withLock null
                }
                val cr=c.contentResolver
                val stamp=SimpleDateFormat("yyyy-MM-dd_HH-mm-ss",Locale.US).format(Date())
                val file="Screenote-"+(if (automatic) "Auto-" else "")+stamp+".db"
                var pending:Uri?=null
                var published=false
                try {
                    val uri=checkNotNull(cr.insert(Downloads.EXTERNAL_CONTENT_URI,ContentValues().apply {
                        put(Downloads.DISPLAY_NAME,file)
                        put(Downloads.MIME_TYPE,"application/octet-stream")
                        put(Downloads.RELATIVE_PATH,Environment.DIRECTORY_DOWNLOADS+"/Screenote/")
                        put(Downloads.IS_PENDING,1)
                    }))
                    pending=uri
                    check(Backup.export(c,uri)==Backup.SAVED)
                    check(cr.update(uri,ContentValues().apply { put(Downloads.IS_PENDING,0) },null,null)==1)
                    published=true
                    val old=p.getString("older",null)
                    val edit=p.edit().putString("latest",file).remove("error")
                    if (automatic) edit.putString("older",p.getString("current",null)).putString("current",uri.toString())
                    val saved=edit.commit()
                    // Only rotate our own recorded automatic copies. Never traverse the user's files.
                    if (saved && automatic && old!=null) runCatching {
                        val prior=Uri.parse(old)
                        if (prior!=uri && prior.toString().startsWith(Downloads.EXTERNAL_CONTENT_URI.toString()+"/")) {
                            val own=cr.query(prior,arrayOf(Downloads.DISPLAY_NAME,Downloads.OWNER_PACKAGE_NAME,Downloads.RELATIVE_PATH),
                                null,null,null)?.use {
                                it.moveToFirst() && it.getString(0).startsWith("Screenote-Auto-") &&
                                    it.getString(1)==c.packageName && it.getString(2)==Environment.DIRECTORY_DOWNLOADS+"/Screenote/"
                            }
                            if (own==true) cr.delete(prior,null,null)
                        }
                    }
                    uri
                } catch (e:CancellationException) { throw e }
                catch (_:Exception) {
                    p.edit().putString("error","הגיבוי לא הושלם. בדוק מקום פנוי ונסה שוב").apply()
                    null
                } finally {
                    if (!published) pending?.let { runCatching { cr.delete(it,null,null) } }
                }
            }
        }
    }
}
