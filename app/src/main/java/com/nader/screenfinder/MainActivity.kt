package com.nader.screenfinder

import android.Manifest
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.HorizontalDivider
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.itemsIndexed
import androidx.compose.foundation.lazy.items as rowItems
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.AssistChip
import androidx.compose.foundation.layout.height
import androidx.compose.material3.FilterChip
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.draw.clip
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil.compose.AsyncImage
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.size
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import com.nader.screenfinder.data.Backup
import com.nader.screenfinder.data.LocalBackup
import com.nader.screenfinder.data.CatCount
import com.nader.screenfinder.data.Db
import com.nader.screenfinder.data.CardShot
import com.nader.screenfinder.scan.Origins
import com.nader.screenfinder.scan.Articles
import com.nader.screenfinder.scan.Topics
import com.nader.screenfinder.data.UserRule
import com.nader.screenfinder.scan.Brain
import com.nader.screenfinder.scan.Categorizer
import com.nader.screenfinder.scan.Ocr
import com.nader.screenfinder.scan.ScanWorker
import com.nader.screenfinder.scan.Scanner
import com.nader.screenfinder.scan.TextVec
import com.nader.screenfinder.scan.Vec
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private val Bg = Color(0xFF0E1116)
private val Card = Color(0xFF1A1F27)
private val Accent = Color(0xFF6CB4EE)

class MainActivity : ComponentActivity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent {
            MaterialTheme(
                colorScheme = darkColorScheme(primary = Accent, background = Bg, surface = Card)
            ) { Main() }
        }
    }

    private fun hasPerm(): Boolean =
        checkSelfPermission(ScanWorker.perm) == PackageManager.PERMISSION_GRANTED

    private fun perms(): Array<String> =
        if (Build.VERSION.SDK_INT >= 33)
            arrayOf(Manifest.permission.READ_MEDIA_IMAGES, Manifest.permission.POST_NOTIFICATIONS)
        else arrayOf(Manifest.permission.READ_EXTERNAL_STORAGE)

    @Composable
    private fun Ring(pct: Float, label: String, active: Boolean) {
        val ring = if (active) Accent else Color(0xFF3A4252)
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            Box(contentAlignment = Alignment.Center) {
                Canvas(Modifier.size(38.dp)) {
                    val stroke = Stroke(width = 5.dp.toPx(), cap = StrokeCap.Round)
                    drawArc(
                        color = Color(0xFF262D3A), startAngle = -90f, sweepAngle = 360f,
                        useCenter = false, style = stroke
                    )
                    if (pct > 0f) drawArc(
                        color = ring, startAngle = -90f, sweepAngle = 360f * pct.coerceIn(0f, 1f),
                        useCenter = false, style = stroke
                    )
                }
                Text(
                    if (pct > 0 && pct < 0.01f) "<1%" else "${(pct * 100).toInt()}%",
                    fontSize = 10.sp,
                    color = if (active) Color.White else Color(0xFF6B7383)
                )
            }
            Text(
                label, fontSize = 9.sp,
                color = if (active) Accent else Color(0xFF6B7383)
            )
        }
    }

    @OptIn(ExperimentalFoundationApi::class)
    @Composable
    fun Main() {
        var granted by remember { mutableStateOf(hasPerm()) }
        val launcher = rememberLauncherForActivityResult(
            ActivityResultContracts.RequestMultiplePermissions()
        ) {
            granted = hasPerm()

        }
        LaunchedEffect(Unit) {
            if (!granted) launcher.launch(perms())
            withContext(Dispatchers.IO) { Updates.recordCleanup(applicationContext) }
        }
        if (!granted) {
            Text(
                "האפליקציה צריכה הרשאת גישה לכל התמונות.\nהגדרות > אפליקציות > Screenote > הרשאות",
                Modifier.padding(24.dp), color = Color.White
            )
            return
        }

        val dao = remember { Db.get(this).dao() }
        val scope = rememberCoroutineScope()
        var query by remember { mutableStateOf("") }
        var bySource by remember { mutableStateOf(false) }
        var publication by remember { mutableStateOf<String?>(null) }
        var index by remember { mutableStateOf<Topics.Index?>(null) }
        val topicCache = remember { Topics.Cache() }
        var origin by remember { mutableStateOf<String?>(null) }
        var groups by remember { mutableStateOf<Map<String,Set<Long>>>(emptyMap()) }
        var cat by remember { mutableStateOf<String?>(null) }
        val sections = index?.children?.get(cat.orEmpty()).orEmpty()
        var shots by remember { mutableStateOf(listOf<CardShot>()) }
        var cats by remember { mutableStateOf(listOf<CatCount>()) }
        var emptyCats by remember { mutableStateOf(listOf<String>()) }
        var fast by remember { mutableStateOf(0 to 0) }
        var deep by remember { mutableStateOf(0) }
        var organized by remember { mutableStateOf(0) }
        var failed by remember { mutableStateOf(0) }
        var searching by remember { mutableStateOf(false) }
        var searchError by remember { mutableStateOf(false) }
        var visualIds by remember { mutableStateOf(emptySet<Long>()) }
        val prefs = remember { getSharedPreferences("sf", MODE_PRIVATE) }
        var extended by remember { mutableStateOf(prefs.getBoolean("extended", false)) }
        var precise by remember { mutableStateOf(prefs.getBoolean("precise", false)) }
        var quickFailed by remember { mutableStateOf(0) }
        var workerStatus by remember { mutableStateOf("בודק מצב סריקה…") }
        LaunchedEffect(Unit) {
            androidx.work.WorkManager.getInstance(this@MainActivity).getWorkInfosForUniqueWorkFlow("scan").collect { jobs ->
                workerStatus = when {
                    jobs.any { it.state==androidx.work.WorkInfo.State.RUNNING } -> ""
                    jobs.any { !it.state.isFinished } -> "הסריקה ממתינה במערכת"
                    else -> "אין סריקה פעילה"
                }
            }
        }
        var rate by remember { mutableStateOf("") }
        var showRule by remember { mutableStateOf(false) }
        var showSettings by remember { mutableStateOf(false) }
        var assign by remember { mutableStateOf<CardShot?>(null) }
        var infoId by remember { mutableStateOf<Long?>(null) }
        var inspect by remember { mutableStateOf<Long?>(null) }
        var viewer by remember { mutableStateOf<Int?>(null) }
        var tick by remember { mutableStateOf(0) }
        var brainReady by remember { mutableStateOf(Brain.available(this)) }
        var brainProgress by remember { mutableStateOf<Int?>(null) }

        var chooseStart by remember { mutableStateOf(false) }
        var transferring by remember { mutableStateOf(false) }
        var transferResult by remember { mutableStateOf("") }
        fun startScanning() {
            prefs.edit().putBoolean("startChosen",true).apply()
            chooseStart=false
            ScanWorker.enqueue(this@MainActivity)
        }
        LaunchedEffect(dao) {
            if (prefs.getBoolean("startChosen",false) || dao.countAll()>0) startScanning()
            else chooseStart=true
        }

        // backup and restore of the scanning work (the pictures themselves stay untouched)
        val exporter = rememberLauncherForActivityResult(
            ActivityResultContracts.CreateDocument("application/octet-stream")
        ) { uri ->
            if (uri != null) scope.launch {
                transferring=true
                val msg = Backup.export(this@MainActivity, uri)
                transferResult=msg
                transferring=false
                Toast.makeText(this@MainActivity, msg, Toast.LENGTH_LONG).show()
            }
        }
        val importer = rememberLauncherForActivityResult(
            ActivityResultContracts.OpenDocument()
        ) { uri ->
            if (uri != null) scope.launch {
                transferring=true
                val msg = Backup.import(this@MainActivity, uri)
                transferResult=msg
                if (msg.startsWith(Backup.RESTORED)) {
                    withContext(Dispatchers.Default) { Articles.regroup(Db.get(this@MainActivity)) }
                    prefs.edit().putBoolean("startChosen",true).apply()
                    chooseStart=false
                    ScanWorker.followUp(this@MainActivity)
                    tick++
                }
                transferring=false
                Toast.makeText(this@MainActivity, msg, Toast.LENGTH_LONG).show()
            }
        }

        LaunchedEffect(Unit) {
            if (!prefs.getBoolean("groupArticles206",false)) {
                withContext(Dispatchers.Default) { Articles.regroup(Db.get(this@MainActivity)) }
                prefs.edit().putBoolean("groupArticles206",true).apply()
                tick++
            }
            var start = android.os.SystemClock.elapsedRealtime()
            var baseline = -1
            var wasDeep = false
            var lastRepair = prefs.getInt("repairVersion",0)
            while (true) {
                val metrics = dao.stats()
                val repair = prefs.getInt("repairVersion",0)
                if (lastRepair != repair) { lastRepair = repair; tick++ }
                fast = metrics.done to metrics.total
                deep = metrics.deep
                organized = index?.classified ?: metrics.topics
                failed = metrics.failed
                quickFailed = metrics.pendingFailures
                val now = android.os.SystemClock.elapsedRealtime()
                val second = fast.first + quickFailed >= fast.second && extended
                val n = if (second) deep else fast.first
                if (workerStatus.isNotEmpty() || baseline < 0 || second != wasDeep || n < baseline || fast.second == 0) {
                    baseline = n
                    start = now
                    wasDeep = second
                    rate = ""
                } else if (now - start >= 15000) {
                    val speed = (n - baseline) * 60000L / (now - start)
                    rate = if (speed > 0) "$speed לדקה · כ-${(fast.second - n).coerceAtLeast(0) / speed + 1} דק׳" else ""
                    if (now - start >= 60000) { baseline = n; start = now }
                }
                val current = index
                cats = if (current==null) dao.cats() else current.parents.map { CatCount(it.key,it.value.size) }.sortedByDescending { it.cnt }
                val filled = cats.mapNotNull { it.category }.toSet()
                emptyCats = dao.rules().map { it.name }.distinct().filter { it !in filled }
                delay(3000)
            }
        }
        LaunchedEffect(fast.second, tick, fast.first == fast.second, deep == fast.second, bySource) {
            do {
                groups = withContext(Dispatchers.Default) { Origins.buckets(dao.browse(null)) }
                delay(30000)
            } while (bySource)
        }
        LaunchedEffect(tick) {
            var first = true
            while (true) {
                val updated = withContext(Dispatchers.Default) { topicCache.refresh(dao,first && tick>0) }
                index = updated
                cats = updated.parents.map { CatCount(it.key,it.value.size) }.sortedByDescending { it.cnt }
                organized = updated.classified
                first=false
                delay(20000)
            }
        }
        val selectedPub = publication?.takeIf { it in sections }
        val allowed = selectedPub?.let { sections[it] } ?: origin?.let { groups[it].orEmpty() }
            ?: cat?.let { index?.parents?.get(it) }
        val dbCat = if (allowed==null) cat else null
        val liveSearch = query.isNotBlank() || cat != null
        LaunchedEffect(query, cat, allowed, tick, organized == 0, fast.second, if (liveSearch) fast.first else 0,
            if (liveSearch) deep else 0, if (liveSearch) cats else null, viewer != null, fast.first == fast.second, deep == fast.second) {
            if (viewer != null) return@LaunchedEffect
            searching = true
            searchError = false
            try {
                if (query.isBlank()) {
                    shots = withContext(Dispatchers.Default) {
                        dao.browse(dbCat).let { rows -> if (allowed==null) rows else rows.filter { it.id in allowed } }
                    }
                    visualIds = emptySet()
                    return@LaunchedEffect
                }
                delay(275)
                val terms = SearchTerms.build(Ocr.norm(query))
                val textHits = if (terms == null) emptyList() else dao.search(terms, dbCat)
                val qv = withContext(Dispatchers.IO) {
                    TextVec.embed(this@MainActivity, SearchTerms.visual(query))
                }
                val ids = if (qv == null) emptyList() else withContext(Dispatchers.Default) {
                    val packed = Vec.pack(qv)
                    val seen = textHits.mapTo(HashSet()) { it.id }
                    val selected = allowed ?: cat?.let { dao.browse(it).mapTo(HashSet()) { card -> card.id } }
                    val scores = dao.allEmb().mapNotNull { e ->
                        if (e.id in seen || (selected != null && e.id !in selected)) null
                        else e.emb?.let { e.id to Vec.cos(packed, it) }?.takeIf { it.second >= 0.26f }
                    }
                    val best = scores.maxOfOrNull { it.second } ?: 0f
                    scores.filter { it.second >= best - 0.035f }.sortedByDescending { it.second }.map { it.first }
                }
                val cards = ids.chunked(400).flatMap { dao.visualCards(it, dbCat) }.associateBy { it.id }
                visualIds = cards.keys
                shots = textHits.filter { allowed==null || it.id in allowed } + ids.mapNotNull { cards[it] }
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: Exception) {
                searchError = true
                shots = emptyList()
            } finally {
                searching = false
            }
        }

        Box(Modifier.fillMaxSize().background(Bg)) {
            Column(Modifier.fillMaxSize().padding(horizontal = 10.dp)) {
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        "Screenote Fast", modifier = Modifier.weight(1f),
                        fontSize = 22.sp, fontWeight = FontWeight.Bold, color = Color.White
                    )
                    IconButton(onClick = { showSettings = true }, modifier = Modifier.size(48.dp)) {
                        Icon(Icons.Filled.Settings, contentDescription = "הגדרות",
                            modifier = Modifier.size(24.dp), tint = Color.White)
                    }
                }
                if (chooseStart || transferring) {
                    Column(Modifier.fillMaxWidth().padding(vertical=20.dp)) {
                        if (transferring) {
                            Text("מעביר את נתוני הסריקה…")
                            LinearProgressIndicator(Modifier.fillMaxWidth())
                        } else {
                            Text("יש לך גיבוי מסריקה קודמת?",fontSize=18.sp)
                            Text("אפשר לשחזר לפני הסריקה. בחר את הקובץ העדכני ב־Download/Screenote או במקום שבו שמרת אותו.")
                            Button(onClick={ importer.launch(arrayOf("*/*")) }) { Text("שחזור מגיבוי") }
                            TextButton(onClick={ startScanning() }) { Text("התחל ללא גיבוי") }
                            if (transferResult.isNotBlank()) Text(transferResult)
                        }
                    }
                    return@Column
                }
                OutlinedTextField(
                    value = query,
                    onValueChange = { query = it },
                    modifier = Modifier.fillMaxWidth(),
                    placeholder = { Text((selectedPub ?: origin ?: Articles.title(cat))?.let { "חיפוש בתוך $it" } ?: "חיפוש בכל הסקרינשוטים...") },
                    singleLine = true,
                    shape = RoundedCornerShape(24.dp)
                )
                // compact progress: one ring per stage
                val total = fast.second
                val second = fast.first + quickFailed >= total && extended
                val doneCount = if (second) deep else fast.first
                val pct = if (total > 0) doneCount.toFloat() / total else 0f
                val scanning = total > 0 && doneCount + (if (second) failed else quickFailed) < total
                Row(
                    Modifier
                        .fillMaxWidth()
                        .padding(vertical = 4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Ring(pct, if (second) "מורחבת" else "לטינית", active = scanning || pct >= 1f)
                    Ring(
                        if (total > 0) organized.toFloat() / total else 0f,
                        "נושאים", active = organized > 0
                    )
                    Column(Modifier.weight(1f)) {
                        Text(
                            if (total == 0) "מחפש סקרינשוטים..."
                            else if (failed > 0) "$doneCount מתוך $total · $failed נכשלו"
                            else if (scanning) "$doneCount מתוך $total"
                            else if (second) "הסריקה הסתיימה · $total" else "סריקה לטינית הושלמה · $total",
                            fontSize = 12.sp, color = Color.White
                        )
                        if (scanning && workerStatus.isNotEmpty()) {
                            Text(workerStatus, fontSize=11.sp, color=Accent)
                        } else if (scanning && rate.isNotBlank()) {
                            Text(rate, fontSize = 11.sp, color = Color(0xFFADB9C9))
                        }
                    }
                }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(if (extended) "הרחבת טקסט בעברית ובערבית" else "טקסט לטיני בלבד",
                        color = Accent, fontSize = 12.sp, modifier = Modifier.weight(1f))
                    TextButton(onClick = {
                        extended = !extended
                        prefs.edit().putBoolean("extended", extended).apply()
                        if (extended) ScanWorker.followUp(this@MainActivity)
                    }) { Text(if (extended) "עצור הרחבה" else "הפעל הרחבה") }
                }
                LazyRow(
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    modifier = Modifier.padding(vertical = 6.dp)
                ) {
                    item {
                        AssistChip(onClick = {
                            bySource = !bySource
                            publication = null
                            origin = null
                            cat = null
                        }, label = { Text(if (bySource) "לפי נושא" else "לפי מקור") })
                    }
                    item {
                        FilterChip(
                            selected = origin == null && cat == null && query.isBlank(),
                            onClick = { publication = null; origin = null; cat = null; query = "" },
                            label = { Text("הכל") })
                    }
                    if (bySource) {
                        rowItems(groups.keys.toList()) { name ->
                            FilterChip(selected = origin == name, onClick = { origin = name; query = "" },
                                label = { Text("$name (${groups[name]?.size ?: 0})") })
                        }
                    } else {
                    rowItems(cats.filter { it.category != null }.sortedBy { if (it.category==Articles.KEY) 0 else 1 }) { cc ->
                        FilterChip(
                            selected = cat == cc.category,
                            onClick = { publication = null; cat = cc.category; query = "" },
                            label = { Text("${Articles.title(cc.category)} (${cc.cnt})") })
                    }
                    // categories the user created that have no matches yet still deserve a place
                    rowItems(emptyCats) { name ->
                        FilterChip(
                            selected = cat == name,
                            onClick = { publication = null; cat = name; query = "" },
                            label = { Text("$name (0)") })
                    }
                    item {
                        AssistChip(onClick = { showRule = true }, label = { Text("+ קטגוריה") })
                    }
                    }
                }
                if (!bySource && cat != null && sections.isNotEmpty()) {
                    LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        item {
                            FilterChip(selected = selectedPub == null, onClick = { publication = null },
                                label = { Text(if (cat==Articles.KEY) "כל המאמרים" else "הכל") })
                        }
                        rowItems(sections.keys.toList()) { name ->
                            FilterChip(selected = selectedPub == name, onClick = { publication = name },
                                label = { Text("$name (${sections[name]?.size ?: 0})") })
                        }
                    }
                }
                if (query.isNotBlank()) {
                    Text(when {
                        searchError -> "החיפוש נכשל. נסה שוב"
                        searching -> "מחפש…"
                        shots.isEmpty() -> "לא נמצאו תוצאות"
                        else -> "טקסט ותגיות · ${shots.size - visualIds.size}    דמיון חזותי · ${visualIds.size}"
                    }, color = Accent, fontSize = 13.sp)
                }
                LazyVerticalGrid(columns = GridCells.Fixed(3)) {
                    itemsIndexed(shots, key = { _, s -> s.id }) { idx, s ->
                        AsyncImage(
                            model = Scanner.uri(s.id),
                            contentDescription = s.category,
                            contentScale = ContentScale.Crop,
                            modifier = Modifier
                                .padding(2.dp)
                                .aspectRatio(0.55f)
                                .clickable { viewer = idx }
                        )
                    }
                }
            }

            val vi = viewer
            if (vi != null && shots.isNotEmpty()) {
                var zoom by remember { mutableStateOf(Zoom()) }
                BackHandler { if (zoom.scale>1f) zoom=Zoom() else viewer = null }
                val pager = rememberPagerState(initialPage = vi.coerceIn(0, shots.size - 1)) { shots.size }
                Box(Modifier.fillMaxSize().background(Color.Black)) {
                    HorizontalPager(state = pager, userScrollEnabled = zoom.scale==1f, modifier = Modifier.fillMaxSize()) { page ->
                        val s = shots[page]
                        Column(Modifier.fillMaxSize()) {
                            PhotoViewer(id=s.id, zoom=if (page==pager.currentPage) zoom else Zoom(),
                                change={ if (page==pager.currentPage) zoom=it },
                                info={ infoId=s.id },modifier=Modifier.weight(1f).fillMaxWidth())
                            Row(
                                Modifier.fillMaxWidth().padding(10.dp),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Text(
                                    listOfNotNull(s.sourceApp?.let { Origins.group(it) }, Articles.title(cat), selectedPub, Articles.title(s.category)?.takeUnless { it == "לא מסווג" }, Articles.title(s.secondary), s.source?.let { if (Articles.known(it)) it else "קישור: $it" }, if (s.id in visualIds) "דמיון חזותי" else null).distinct().joinToString(" · ").ifBlank { "לא מסווג" },
                                    color = Color.White, fontSize = 13.sp, modifier = Modifier.weight(1f)
                                )
                                TextButton(onClick = { inspect = s.id }) { Text("טקסט") }
                                TextButton(onClick = { assign = s }) { Text("שנה קטגוריה") }
                            }
                        }
                    }
                    Text(
                        "✕",
                        color = Color.White, fontSize = 26.sp,
                        modifier = Modifier.align(Alignment.TopEnd).padding(16.dp)
                            .clickable { viewer = null }
                    )
                }
            }
        }

        infoId?.let { id ->
            PhotoInfo(id,index?.parents?.filterValues { id in it }?.keys?.toList().orEmpty()) {
                infoId=null
            }
        }

        inspect?.let { id ->
            var detail by remember(id) { mutableStateOf("טוען…") }
            LaunchedEffect(id) {
                val row = dao.one(id)
                detail = listOfNotNull(
                    if (row?.failed == true) "הסריקה לא הסתיימה בהצלחה" else null,
                    row?.text?.takeIf { it.isNotBlank() } ?: "לא זוהה טקסט"
                ).joinToString("\n\n")
            }
            AlertDialog(
                onDismissRequest = { inspect = null },
                title = { Text("טקסט מהצילום") },
                text = {
                    SelectionContainer {
                        Text(detail, Modifier.heightIn(max = 400.dp).verticalScroll(rememberScrollState()))
                    }
                },
                confirmButton = {
                    TextButton(onClick = {
                        scope.launch {
                            dao.retryOne(id)
                            ScanWorker.followUp(this@MainActivity)
                            Toast.makeText(this@MainActivity, "הצילום נוסף לתור הסריקה", Toast.LENGTH_SHORT).show()
                        }
                        inspect = null
                    }) { Text("סרוק צילום זה מחדש") }
                },
                dismissButton = { TextButton(onClick = { inspect = null }) { Text("סגור") } }
            )
        }

        // assign a shot to a category - and teach the app from it
        val target = assign
        if (target != null) {
            var custom by remember { mutableStateOf("") }
            fun apply(name: String) {
                if (name.isBlank()) return
                scope.launch {
                    dao.setUserCat(target.id, Articles.key(name.trim()))
                    shots = shots.map { if (it.id == target.id) it.copy(category = Articles.key(name.trim()), secondary = null) else it }
                    Toast.makeText(
                        this@MainActivity,
                        "נשמר. הסיווג יעזור בזיהוי תמונות שטרם סווגו",
                        Toast.LENGTH_SHORT
                    ).show()
                    ScanWorker.enqueue(this@MainActivity)
                    tick++
                }
                assign = null
            }
            AlertDialog(
                onDismissRequest = { assign = null },
                title = { Text("לאיזו קטגוריה זה שייך?") },
                text = {
                    Column {
                        LazyColumn(Modifier.heightIn(max = 260.dp)) {
                            rowItems(
                                (emptyCats + Articles.TITLE + cats.mapNotNull { Articles.title(it.category) })
                                    .filter { it != "לא מסווג" }.distinct()
                            ) { name ->
                                Text(
                                    name, color = Color.White, fontSize = 16.sp,
                                    modifier = Modifier.fillMaxWidth().clickable { apply(name) }
                                        .padding(vertical = 10.dp)
                                )
                            }
                        }
                        OutlinedTextField(
                            custom, { custom = it },
                            placeholder = { Text("או קטגוריה חדשה") }, singleLine = true
                        )
                    }
                },
                confirmButton = { TextButton(onClick = { apply(custom) }) { Text("שמור") } },
                dismissButton = { TextButton(onClick = { assign = null }) { Text("ביטול") } }
            )
        }

        if (showSettings) {
            var aboutExpanded by remember { mutableStateOf(false) }
            AlertDialog(
                onDismissRequest = { showSettings = false },
                title = { Text("הגדרות") },
                text = {
                    Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState())) {
                        Text("Screenote Fast · גרסה ${BuildConfig.VERSION_NAME}", color = Color.White,
                            fontWeight = FontWeight.SemiBold)
                        UpdateButton()
                        InstallerStatus()
                        TextButton(onClick = { aboutExpanded = !aboutExpanded }) {
                            Text(if (aboutExpanded) "הסתר מידע" else "אודות האפליקציה")
                        }
                        if (aboutExpanded) {
                            Text(
                                "מוצא סקרינשוטים לפי מה שכתוב בהם ולפי מה שרואים בהם. " +
                                    "הכל קורה בטלפון - שום תמונה לא נשלחת לשום מקום, וגם לא נמחקת או משתנה: " +
                                    "הגישה לצילומי המסך היא לקריאה בלבד.\n\n" +

                                    "הסריקה הראשונית קוראת טקסט לטיני בתצוגה מוקטנת. " +
                                    "ההרחבה הסלקטיבית קוראת עברית וערבית כשאין מספיק טקסט לטיני. " +
                                    "דיוק מלא קורא גם צילומים עשירים בטקסט ומצריך יותר זמן. " +
                                    "לצילום בודד בחר טקסט ואז סרוק מחדש.\n\n" +
                                    "הנושאים נקבעים לפי טקסט, מקור וכללים אישיים. " +
                                    "חיפוש חזותי זמין לתמונות שכבר נשמר עבורן מידע חזותי.\n\n" +

                                    "מוח AI (רשות)\n" +
                                    "קובץ בנפח כ-520MB שמוריד מודל שפה קטן לטלפון. הוא קורא טקסטים שהכללים " +
                                    "לא הצליחו לסווג ומחליט לפי הבנה. אפשר להוריד, לבטל באמצע, ולמחוק בכל רגע.\n\n" +

                                    "גיבוי ושחזור\n" +
                                    "\"גבה\" שומר קובץ עם כל תוצאות הסריקה - הטקסטים, הקטגוריות והזיהוי " +
                                    "הוויזואלי. השחזור ממזג רשומות לפי שם ותאריך ומעדיף סיווגים ידניים קיימים. " +
                                    "הגיבוי כולל טקסט גלוי ללא התמונות. שמור אותו במקום פרטי.\n\n" +

                                    "מצב סריקה\n" +
                                    "חסכוני (ברירת מחדל): הסריקה איטית יותר אבל הטלפון נשאר זמין לשימוש. " +
                                    "מהיר: מנצל יותר ליבות, כדאי כשהטלפון בטעינה ולא בשימוש.\n\n" +

                                    "סקרינשוט חדש נסרק אוטומטית. סקרינשוט שנמחק מהטלפון נעלם גם מכאן.",
                                fontSize = 13.sp, color = Color.White
                            )
                        }
                        HorizontalDivider()
                        Text("סריקה", color = Accent, fontWeight = FontWeight.Bold,
                            modifier = Modifier.padding(vertical = 8.dp))
                            Text("טקסט לטיני ${fast.first} · מורחבת $deep · כשלו $failed", color = Accent)
                            prefs.getString("foregroundError",null)?.let {
                                Text("אנדרואיד לא אישר סריקה בחזית · $it",color=Accent)
                            }
                            TextButton(onClick = {
                                precise = !precise
                                prefs.edit().putBoolean("precise", precise).apply()
                            }) { Text(if (precise) "דיוק מלא פעיל · עבור לסלקטיבי" else "זיהוי סלקטיבי · עבור לדיוק מלא") }
                        Row {
                            TextButton(onClick = {
                                val on = !prefs.getBoolean("turbo", false)
                                prefs.edit().putBoolean("turbo", on).apply()
                                ScanWorker.restart(this@MainActivity)
                                Toast.makeText(
                                    this@MainActivity,
                                    if (on) "מצב מהיר - הטלפון עלול להיות איטי בזמן סריקה"
                                    else "מצב חסכוני - סריקה איטית יותר, הטלפון נשאר זמין",
                                    Toast.LENGTH_LONG
                                ).show()
                                showSettings = false
                            }) {
                                Text(if (prefs.getBoolean("turbo", false)) "עבור למצב חסכוני" else "עבור למצב מהיר")
                            }
                            TextButton(onClick = {
                                ScanWorker.enqueue(this@MainActivity)
                                Toast.makeText(this@MainActivity, "הסריקה הופעלה", Toast.LENGTH_SHORT).show()
                                showSettings = false
                            }) { Text("הפעל סריקה") }
                        }
                        Row {
                            if (failed > 0) TextButton(onClick = {
                                scope.launch {
                                    dao.retryFailed()
                                    ScanWorker.followUp(this@MainActivity)
                                }
                                showSettings = false
                            }) { Text("נסה שוב ($failed)") }
                            TextButton(onClick = {
                                scope.launch {
                                    precise = true
                                    extended = true
                                    prefs.edit().putBoolean("extended", true).putBoolean("precise", true).apply()
                                    dao.upgradeOcr()
                                    ScanWorker.followUp(this@MainActivity)
                                }
                                showSettings = false
                            }) { Text("סריקה מלאה לכל הישנים") }
                        }
                        HorizontalDivider()
                        Text("גיבוי ושחזור", color = Accent, fontWeight = FontWeight.Bold,
                            modifier = Modifier.padding(top = 8.dp))
                        Text("הגיבוי נשאר גם אחרי הסרה ומכיל טקסט גלוי וקטגוריות, ללא התמונות. לפני הסרה יש לוודא שהגיבוי נשמר ואומת.",fontSize=13.sp)
                        if (Build.VERSION.SDK_INT>=29) LocalCopyControls()
                        Row {
                            TextButton(enabled=!transferring,onClick = { exporter.launch("screenote-backup.db") }) { Text("ייצוא למיקום אחר") }
                            TextButton(enabled=!transferring,onClick = { importer.launch(arrayOf("*/*")) }) { Text("שחזר") }
                        }
                        if (transferring) LinearProgressIndicator(Modifier.fillMaxWidth())
                        if (transferResult.isNotBlank()) Text(transferResult,color=Accent)
                        when {
                                brainProgress != null -> TextButton(onClick = { Brain.cancel() }) {
                                    Text("בטל הורדה $brainProgress%")
                                }
                                brainReady -> TextButton(onClick = {
                                    Brain.remove(this@MainActivity)
                                    brainReady = Brain.available(this@MainActivity)
                                    Toast.makeText(this@MainActivity, "המוח נמחק והשטח פונה", Toast.LENGTH_SHORT).show()
                                }) { Text("מחק מוח") }
                                else -> TextButton(onClick = {
                                    brainProgress = 0
                                    scope.launch {
                                        val ok = Brain.download(this@MainActivity) { p -> brainProgress = p }
                                        brainProgress = null
                                        brainReady = Brain.available(this@MainActivity)
                                        Toast.makeText(
                                            this@MainActivity,
                                            if (ok) "המוח הותקן" else "ההורדה נכשלה, נסה שוב על WiFi",
                                            Toast.LENGTH_LONG
                                        ).show()
                                        if (ok) ScanWorker.enqueue(this@MainActivity)
                                    }
                                }) { Text("הורד מוח 520MB") }
                            }
                    }
                },
                confirmButton = { TextButton(onClick = { showSettings = false }) { Text("סגור") } }
            )
        }

        if (showRule) {
            var name by remember { mutableStateOf("") }
            var kw by remember { mutableStateOf("") }
            AlertDialog(
                onDismissRequest = { showRule = false },
                title = { Text("קטגוריה חדשה") },
                text = {
                    Column {
                        OutlinedTextField(name, { name = it }, placeholder = { Text("שם הקטגוריה") })
                        OutlinedTextField(
                            kw, { kw = it },
                            placeholder = { Text("מילות מפתח (לא חובה)") })
                        Text(
                            "אפשר ליצור קטגוריה ריקה ולשייך אליה תמונות ידנית",
                            fontSize = 11.sp, color = Color(0xFF8A94A6)
                        )
                    }
                },
                confirmButton = {
                    TextButton(onClick = {
                        if (name.isNotBlank()) {
                            scope.launch {
                                dao.addRule(UserRule(name = name.trim(), keywords = kw))
                                var moved = 0
                                for (k in kw.split(",").map { Ocr.norm(it.trim()) }.filter { it.isNotBlank() }) {
                                    for (s in dao.candidates(k)) {
                                        if (s.userCat == null && Categorizer.wordMatch(s.norm ?: "", k) && s.category != name.trim()) {
                                            dao.setAutoCat(s.id, name.trim())
                                            moved++
                                        }
                                    }
                                }
                                Toast.makeText(
                                    this@MainActivity,
                                    if (moved > 0) "סווגו $moved תמונות לקטגוריה \"${name.trim()}\""
                                    else "הקטגוריה \"${name.trim()}\" נוצרה וממתינה - אפשר לשייך אליה תמונות מהצפייה",
                                    Toast.LENGTH_LONG
                                ).show()
                                ScanWorker.enqueue(this@MainActivity)
                                tick++
                            }
                        }
                        showRule = false
                    }) { Text("שמור") }
                },
                dismissButton = { TextButton(onClick = { showRule = false }) { Text("ביטול") } }
            )
        }
    }

    @Composable
    private fun UpdateButton() {
        val prefs = remember { getSharedPreferences("installers", MODE_PRIVATE) }
        val key = "result" + BuildConfig.VERSION_CODE
        var result by remember { mutableStateOf(prefs.getString(key, "").orEmpty()) }
        androidx.compose.runtime.DisposableEffect(prefs) {
            val watcher = android.content.SharedPreferences.OnSharedPreferenceChangeListener { p, k ->
                if (k == key) result = p.getString(key, "").orEmpty()
            }
            prefs.registerOnSharedPreferenceChangeListener(watcher)
            onDispose { prefs.unregisterOnSharedPreferenceChangeListener(watcher) }
        }
        val scope = rememberCoroutineScope()
        var busy by remember { mutableStateOf(false) }
        var note by remember { mutableStateOf("") }
        var release by remember { mutableStateOf<Updates.Release?>(null) }
        var file by remember { mutableStateOf<java.io.File?>(null) }
        Column {
            Button(modifier = Modifier.fillMaxWidth(), enabled = !busy, onClick = {
                scope.launch {
                    busy = true
                    try {
                        val next = release
                        if (next == null) {
                            note = "בודק…"
                            release = withContext(Dispatchers.IO) { Updates.checkLatest() }
                            note = release?.let { "עדכון זמין · ${it.size / 1000000} MB" } ?: "הגרסה מעודכנת"
                        } else {
                            val apk = file?.takeIf { it.exists() } ?: Updates.fetch(this@MainActivity, next) {
                                note = "מוריד עדכון $it%"
                            }
                            file = apk
                            note = "מכין התקנה…"
                            note = if (Updates.install(this@MainActivity, apk)) "אשר את ההתקנה במסך של אנדרואיד"
                                else "אפשר התקנה ממקור זה, חזור ולחץ על התקן"
                        }
                    } catch (e: kotlinx.coroutines.CancellationException) {
                        throw e
                    } catch (e: Exception) {
                        note = "העדכון לא הושלם · ${e.javaClass.simpleName} · ${e.message.orEmpty().take(200)}"
                    } finally { busy = false }
                }
            }) { Text(if (file != null) "התקן" else if (release != null) "הורד והתקן" else "בדוק עדכונים") }
            if (note.isNotEmpty() && (result.isBlank() || !note.startsWith("אשר את"))) Text(note, color = Accent, fontSize = 13.sp)
            if (result.isNotBlank()) androidx.compose.foundation.text.selection.SelectionContainer {
                Text("ניסיון ההתקנה האחרון · $result", color = Accent, fontSize = 14.sp)
            }
        }
    }
}
