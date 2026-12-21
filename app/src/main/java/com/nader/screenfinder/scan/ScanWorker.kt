package com.nader.screenfinder.scan

import androidx.room.withTransaction
import android.Manifest
import android.app.Notification
import android.content.Context
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.graphics.Bitmap
import android.os.Build
import android.os.Process
import androidx.work.CoroutineWorker
import androidx.work.ExistingWorkPolicy
import androidx.work.ForegroundInfo
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import com.nader.screenfinder.data.Db
import com.nader.screenfinder.data.Shot
import com.nader.screenfinder.data.ShotDao
import com.nader.screenfinder.data.UserRule
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.async
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import java.util.concurrent.Executors
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import java.util.concurrent.atomic.AtomicInteger

class ScanWorker(ctx: Context, params: WorkerParameters) : CoroutineWorker(ctx, params) {

    /**
     * How many screenshots are processed at the same time.
     * Default stays low and at background priority so the phone keeps feeling responsive.
     */
    private val turbo by lazy {
        applicationContext.getSharedPreferences("sf", Context.MODE_PRIVATE)
            .getBoolean("turbo", false)
    }
    private val lanes by lazy {
        val cores = Runtime.getRuntime().availableProcessors()
        if (turbo) (cores - 2).coerceIn(2, 4) else (cores / 4).coerceIn(1, 2)
    }
    private val gate by lazy { Semaphore(lanes) }

    /** low priority threads: the system hands the screen the cpu before it hands it to us */
    private val poolDelegate = lazy {
        Executors.newFixedThreadPool(lanes) { r ->
            Thread {
                Process.setThreadPriority(Process.THREAD_PRIORITY_BACKGROUND)
                r.run()
            }.apply { priority = Thread.MIN_PRIORITY }
        }.asCoroutineDispatcher()
    }

    private val pool by poolDelegate

    override suspend fun doWork(): Result = try {
        scan()
    } finally {
        if (poolDelegate.isInitialized()) pool.close()
    }

    private var sameSize = emptySet<Long>()
    private val cachedText = java.util.concurrent.ConcurrentHashMap<String, Posts.Read>()
    private val fingerprints = java.util.concurrent.ConcurrentHashMap<Long, String>()
    private val recognized = java.util.concurrent.ConcurrentHashMap<String, Long>()

    private fun fingerprint(c: Context, id: Long): String? {
        if (id !in sameSize) return null
        return fingerprints.getOrPut(id) {
            val digest = java.security.MessageDigest.getInstance("SHA-256")
            checkNotNull(c.contentResolver.openInputStream(Scanner.uri(id))).use { input ->
                val bytes = ByteArray(65536)
                while (true) {
                    val n = input.read(bytes)
                    if (n < 0) break
                    digest.update(bytes, 0, n)
                }
            }
            android.util.Base64.encodeToString(digest.digest(), android.util.Base64.NO_WRAP)
        }
    }

    private suspend fun scan(): Result {
        val c = applicationContext
        if (c.checkSelfPermission(perm) != PackageManager.PERMISSION_GRANTED) return Result.success()
        val dao = Db.get(c).dao()
        note("בודק שינויים...")
        try {
            Scanner.diff(c, dao) { rows ->
                val counts = rows.groupingBy { it.size }.eachCount()
                sameSize = rows.filter { it.size > 0 && counts.getValue(it.size) > 1 }.map { it.id }.toSet()
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            note("קריאת הגלריה נכשלה. הסריקה הקודמת נשמרה")
            return if (runAttemptCount < 2) Result.retry() else Result.failure()
        }

        val total = dao.countAll()
        val done = AtomicInteger(dao.countScanned())

        val prefs = c.getSharedPreferences("sf", Context.MODE_PRIVATE)
        val rules = dao.rules()
        val db = Db.get(c)
        if (prefs.getInt("topicRevision",0)<2) {
            var cursor = Long.MIN_VALUE
            while (true) {
                val rows = dao.oldTopics(cursor)
                if (rows.isEmpty()) break
                db.withTransaction {
                    for (row in rows) {
                        val body = row.text.orEmpty()
                        val publisher = Origins.publisher(body,row.sourceApp,row.source)
                        val (cat,src) = Categorizer.categorize(row.sourceApp,body,emptyList(),rules)
                        if (publisher!=null || cat=="גיימינג")
                            dao.updateTopic(row.id, if (publisher!=null) "כתבות" else cat, publisher ?: src)
                    }
                }
                cursor = rows.last().id
            }
            prefs.edit().putInt("topicRevision",2).apply()
        }
        repairRecipes(dao, rules)
        if (prefs.getInt("repairVersion",0)<2) prefs.edit().putInt("repairVersion",2).apply()
        var repairAfter = Long.MIN_VALUE
        suspend fun repairBatch(): Boolean {
            val rows = dao.oldTrays(repairAfter)
            if (rows.isEmpty()) return false
            repairAfter = rows.last().id
            for (s in rows) {
                try {
                    if (s.deepDone || s.heavyOcr) {
                        fullPass(c,dao,s,rules)
                    } else {
                        val read = readPreview(c,s)
                        val parts = Posts.regions(read)
                        val hit = Posts.classify(s.sourceApp,parts,rules)
                        dao.focusTray(s.id,Ocr.norm(Posts.searchable(read,parts,s.sourceApp)),
                            hit.source,hit.category,hit.other)
                    }
                } catch (e: CancellationException) { throw e }
                catch (_:Exception) { /* Retain unreadable entries for retry. */ }
            }
            return true
        }
        var repairing = true
        var sinceOrganize = 0
        while (true) {
            val urgent = dao.priority()
            if (urgent != null) {
                runParallel(listOf(urgent), dao) { fullPass(c, dao, it, rules) }
                done.set(dao.countScanned())
                continue
            }
            if (repairing) repairing = repairBatch()
            val batch = dao.unscanned(12 * lanes)
            if (batch.isEmpty()) {
                if (repairing) continue
                break
            }
            val writes = java.util.concurrent.ConcurrentLinkedQueue<suspend () -> Unit>()
            val completed = runParallel(batch, dao) { writes.add(quickPass(c, dao, it, rules)) }
            db.withTransaction { for (write in writes) write() }
            sinceOrganize += completed
            if (sinceOrganize >= 800) {
                for (src in dao.bigSources(5)) dao.refineArticles(src)
                sinceOrganize = 0
            }
            report(c, "טקסט לטיני: ${done.addAndGet(completed)} מתוך $total")
        }
        for (src in dao.bigSources(5)) dao.refineArticles(src)
        cachedText.clear()
        val deep = AtomicInteger(dao.countDeep())
        while (prefs.getBoolean("extended", false)) {
            val batch = dao.priority()?.let { listOf(it) } ?: dao.needDeep(2 * lanes)
            if (batch.isEmpty()) break
            val completed = runParallel(batch, dao) { fullPass(c, dao, it, rules) }
            report(c, "עברית, ערבית ותמונות: ${deep.addAndGet(completed)} מתוך $total")
        }
        if (!prefs.getBoolean("extended", false)) return Result.success()

        for (src in dao.bigSources(5)) dao.refineArticles(src)
        heal(c, dao)

        organize(dao)
        brainPass(c, dao)
        return Result.success()
    }

    private suspend fun organize(dao: ShotDao) {
        try {
            Learner.run(dao)
        } catch (e: Exception) {
        }
        try {
            Grouper.run(dao)
        } catch (e: Exception) {
        }
        autoOrganize(dao)
    }

    private suspend fun readPreview(c: Context, s: Shot): Posts.Read {
        val bmp = checkNotNull(Scanner.load(c, s.id, 1280))
        return try {
            val (text, blocks) = Ocr.latinBlocks(bmp)
            Posts.Read(text, blocks, bmp.height, Posts.cuts(bmp, s.sourceApp, text))
        } finally { bmp.recycle() }
    }

    private suspend fun repairRecipes(dao: ShotDao, rules: List<UserRule>) {
        var after = Long.MIN_VALUE
        while (true) {
            val rows = dao.oldRecipes(after)
            if (rows.isEmpty()) break
            Db.get(applicationContext).withTransaction {
                for (s in rows) {
                    after = s.id
                    val raw = s.text.orEmpty()
                    val (cat,src) = Categorizer.categorize(s.sourceApp,raw,emptyList(),rules)
                    val valid = Recipe.matches(raw)
                    val keep = listOfNotNull(s.category,s.secondary)
                        .filter { it!="מתכונים" || valid }
                    val edge = (s.sourceApp.equals("facebook", true) || raw.contains("facebook",true)) &&
                        !valid && cat=="כתבות" && !raw.contains("http",true)
                    val replacement = if (edge || cat=="מתכונים" && !valid) "לא מסווג" else cat
                    dao.fixRecipe(s.id, keep.firstOrNull() ?: replacement, keep.getOrNull(1),
                        if (edge) null else src)
                }
            }
        }
    }

    private suspend fun quickPass(c: Context, dao: ShotDao, s: Shot, rules: List<UserRule>): suspend () -> Unit {
        val key = fingerprint(c, s.id)
        val read = key?.let { cachedText[it] } ?: readPreview(c,s).also {
            if (key != null && cachedText.size < 500) cachedText[key] = it
        }
        val regions = Posts.regions(read)
        val hit = Posts.classify(s.sourceApp, regions, rules)
        val body = read.text
        val norm = Ocr.norm(Posts.searchable(read,regions,s.sourceApp))
        return { dao.saveQuick(s.id, body, norm, hit.category, hit.source, hit.other) }
    }

    /** everything a screenshot needs, in one go: latin + hebrew/arabic text, vision, category */
    private suspend fun fullPass(c: Context, dao: ShotDao, s: Shot, rules: List<UserRule>) {
        val key = if (s.ocrVersion == -1) null else fingerprint(c, s.id)
        val previous = key?.let { recognized[it] }?.let { dao.one(it) }
        if (previous != null && previous.deepDone && previous.sourceApp == s.sourceApp &&
            previous.userCat == null && (previous.ocrVersion == 1 ||
                !c.getSharedPreferences("sf", Context.MODE_PRIVATE).getBoolean("precise", false))) {
            dao.saveScan(previous.copy(id = s.id, name = s.name, date = s.date))
            return
        }
        val bmp = Meter.time(Meter.decode) { Scanner.load(c, s.id, 1200) }
        checkNotNull(bmp) { "Cannot decode screenshot" }
        try {
            val full = s.ocrVersion == -1 || c.getSharedPreferences("sf", Context.MODE_PRIVATE)
                .getBoolean("precise", false)
            val cached = s.text?.takeIf {
                !full && s.scanned && !s.heavyOcr && s.layoutVersion>=1 &&
                    Posts.reusable(s.sourceApp,it,s.secondary)
            }
            val (detected, blocks) = if (cached != null) {
                cached to emptyList<Ocr.Block>()
            } else if (full) {
                Meter.time(Meter.heavy) { Ocr.read(c, s.id, bmp.height) }
            } else Ocr.latinBlocks(bmp)
            val layout = Posts.Read(detected, blocks, bmp.height, Posts.cuts(bmp, s.sourceApp, detected))
            val regions = if (!cached.isNullOrEmpty())
                listOf(Posts.Region(0,bmp.height,cached)) else Posts.regions(layout)
            val localize = regions.size > 1 || layout.cuts.isNotEmpty() || regions.any { it.start>0 || it.end<bmp.height }
            val needsRtl = full || detected.length < 250 ||
                (localize && regions.firstOrNull()?.text.orEmpty().length < 100)
            val parts = regions.map { region ->
                val rtl = when {
                    !needsRtl || (!full && region.text.length >= 250) -> ""
                    full && !localize -> detected.lines().filter { line ->
                        line.any { it in '\u0590'..'\u06ff' }
                    }.joinToString("\n")
                    else -> {
                        val tile = Bitmap.createBitmap(bmp, 0, region.start, bmp.width, region.end-region.start)
                        try { Ocr.heavy(c, tile) } finally { if (tile !== bmp) tile.recycle() }
                    }
                }
                region.copy(text = (region.text + "\n" + rtl).trim())
            }
            val text = if (full) detected.ifBlank { s.text.orEmpty() } else
                (listOf(detected) + parts.map { part -> part.text.lines().filter { line ->
                    line.any { it in '\u0590'..'\u06ff' }
                }.joinToString("\n") }).joinToString("\n").trim()
            val focus = Focus.analyze(bmp.width, bmp.height, blocks)
            val primary = regions.firstOrNull()
            val picture = if (primary != null && localize)
                Focus.Box(0,primary.start,bmp.width,primary.end) else focus.crop

            // the visual model looks at the picture, not at the surrounding interface
            val view = picture?.let { r ->
                try {
                    val top = r.top.coerceIn(0, bmp.height - 8)
                    val h = r.height.coerceIn(8, bmp.height - top)
                    Bitmap.createBitmap(bmp, 0, top, bmp.width, h)
                } catch (e: Throwable) {
                    null
                }
            } ?: bmp
            val emb = Meter.time(Meter.clip) { Clip.embed(c, view) }
            val focused = Posts.focused(layout,parts,s.sourceApp)
            val searchText = if (focused) Posts.searchable(layout,parts,s.sourceApp) else text
            val mlLabels = if (text.length < 80 && (!focused || primary!=null)) Ocr.labels(view) else emptyList()
            if (view !== bmp) view.recycle()

            val visual = emb?.let { Clip.tagsFrom(it) }
            var labels = (mlLabels.joinToString(" ") + " " + (visual?.words ?: "")).trim()
            if (!focused && text.length < 80 && emb != null) {
                labels = (labels + " " + borrowContext(dao, s, emb)).trim()
            }
            val hit = Posts.classify(s.sourceApp, parts, rules)
            val cats = linkedSetOf<String>()
            for ((index, part) in parts.withIndex()) {
                val classified = Categorizer.categorize(s.sourceApp, part.text, emptyList(), rules).first
                if (classified != "לא מסווג") {
                    cats.add(classified)
                } else if (part.text.length < 80 && part.end - part.start >= bmp.height * 0.14) {
                    val fallback = if (index == 0) visual?.cat else {
                        val tile = Bitmap.createBitmap(bmp,0,part.start,bmp.width,part.end-part.start)
                        try { Clip.embed(c,tile)?.let { Clip.tagsFrom(it).cat } }
                        finally { if (tile !== bmp) tile.recycle() }
                    }
                    if (fallback != null && fallback != "מתכונים" && fallback != "לא מסווג") cats.add(fallback)
                }
            }
            val cat = if (!cached.isNullOrEmpty() && s.category != null && s.category != "לא מסווג")
                s.category else cats.firstOrNull() ?: "לא מסווג"
            val src = hit.source
            Meter.time(Meter.db) {
                dao.saveScan(
                    s.copy(
                        text = text,
                        norm = Ocr.norm(searchText),
                        labels = labels,
                        category = s.userCat ?: cat, secondary = cats.elementAtOrNull(1), layoutVersion = 3,
                        source = src,
                        scanned = true,
                        heavyOcr = needsRtl,
                        emb = emb?.let { Vec.pack(it) } ?: s.emb,
                        clipDone = emb != null,
                        failed = emb == null, ocrVersion = if (full) 1 else 0,
                        deepDone = emb != null
                    )
                )
            }
            checkNotNull(emb) { "Visual model unavailable" }
            if (key != null) recognized[key] = s.id
        } finally {
            bmp.recycle()
        }
    }

    private suspend fun runParallel(batch: List<Shot>, dao: ShotDao, block: suspend (Shot) -> Unit): Int = coroutineScope {
        val completed = AtomicInteger()
        batch.map { s ->
            async(pool) {
                try {
                    gate.withPermit { block(s) }
                    completed.incrementAndGet()
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    dao.markFailed(s.id)
                }
            }
        }.forEach { it.await() }
        // a short breath between batches keeps the phone usable while scanning
        delay(if (turbo) 10 else 45)
        completed.get()
    }


    /** shots taken within a couple of minutes AND visually alike are the same subject */
    private suspend fun borrowContext(dao: ShotDao, s: Shot, emb: FloatArray): String {
        return try {
            val packed = Vec.pack(emb)
            dao.neighbors(s.id, s.date - 120, s.date + 120)
                .filter { n -> n.emb != null && Vec.cos(packed, n.emb!!) > 0.72f }
                .joinToString(" ") { (it.norm ?: "").take(120) }
        } catch (e: Exception) {
            ""
        }
    }

    private suspend fun brainPass(c: Context, dao: ShotDao) {
        if (!Brain.available(c)) return
        var n = 0
        while (true) {
            val batch = dao.needBrain(10)
            if (batch.isEmpty()) break
            for (s in batch) {
                try {
                    val cat = Brain.classify(c, s.norm ?: "")?.takeUnless { it == "מתכונים" }
                    dao.finishBrain(s.id, cat, ((s.labels ?: "") + " 🧠").trim())
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    return
                }
                n++
                if (n % 10 == 0) note("סיווג חכם: $n")
            }
        }
        autoOrganize(dao)
    }

    /** undo damage done by older buggy rules */
    private suspend fun heal(c: Context, dao: ShotDao) {
        try {
            val rules = dao.rules()
            for (r in rules) {
                val kws = r.keywords.split(",").map { Ocr.norm(it.trim()) }.filter { it.isNotBlank() }
                for (s in dao.allInCategory(r.name)) {
                    if (s.userCat != null) continue
                    if (kws.none { Categorizer.wordMatch(s.norm ?: "", it) }) {
                        val (c2, src2) = Categorizer.categorize(
                            s.sourceApp, s.norm ?: "", (s.labels ?: "").split(" "), rules
                        )
                        dao.setAutoCat(s.id, c2)
                    }
                }
            }
            for (s in dao.allInCategory("קבלות וקניות")) {
                if (s.userCat != null) continue
                val (c2, src2) = Categorizer.categorize(
                    s.sourceApp, s.norm ?: "", (s.labels ?: "").split(" "), dao.rules()
                )
                if (c2 != s.category) dao.setAutoCat(s.id, c2)
            }
        } catch (e: Exception) {
        }
    }

    private suspend fun autoOrganize(dao: ShotDao) {
        try {
            for (src in dao.bigSources(20)) {
                dao.refineArticles(src)
                dao.adoptSource(src)
            }
            val counts = HashMap<String, Int>()
            for (l in dao.unclassifiedLabels()) {
                l.split(" ")
                    .filter { w -> w.isNotBlank() && w.any { it in 'א'..'ת' } }
                    .distinct()
                    .forEach { counts.merge(it, 1, Int::plus) }
            }
            counts.filterValues { it >= 15 }.keys.filter { it != "מתכונים" }.forEach { dao.adoptTag(it) }
        } catch (e: Exception) {
        }
    }

    private suspend fun note(msg: String) {
        try {
            setForeground(info(msg))
        } catch (e: Throwable) {
        }
    }

    /** progress + where the time actually goes, visible in the app and in the notification */
    private suspend fun report(c: Context, msg: String) {
        try {
            c.getSharedPreferences("sf", Context.MODE_PRIVATE).edit()
                .putString("progress", msg).putString("speed", Meter.summary()).apply()
        } catch (e: Throwable) {
        }
        note("$msg · ${Meter.summary()}")
    }

    private fun info(msg: String): ForegroundInfo {
        val n: Notification = Notification.Builder(applicationContext, "scan")
            .setContentTitle("Screenote")
            .setContentText(msg)
            .setSmallIcon(com.nader.screenfinder.R.drawable.ic_logo_fg)
            .setOngoing(true)
            .build()
        return if (Build.VERSION.SDK_INT >= 34) {
            ForegroundInfo(1, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC)
        } else {
            ForegroundInfo(1, n)
        }
    }

    companion object {
        val perm: String =
            if (Build.VERSION.SDK_INT >= 33) Manifest.permission.READ_MEDIA_IMAGES
            else Manifest.permission.READ_EXTERNAL_STORAGE

        fun restart(c: Context) {
            WorkManager.getInstance(c).enqueueUniqueWork(
                "scan", ExistingWorkPolicy.REPLACE, OneTimeWorkRequestBuilder<ScanWorker>().build()
            )
        }

        fun followUp(c: Context) {
            WorkManager.getInstance(c).enqueueUniqueWork(
                "scan", ExistingWorkPolicy.APPEND_OR_REPLACE,
                OneTimeWorkRequestBuilder<ScanWorker>().build()
            )
        }

        fun enqueue(c: Context) {
            WorkManager.getInstance(c).enqueueUniqueWork(
                "scan", ExistingWorkPolicy.KEEP,
                OneTimeWorkRequestBuilder<ScanWorker>().build()
            )
        }
    }
}
