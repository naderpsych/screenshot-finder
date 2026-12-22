package com.nader.screenfinder.scan

import com.nader.screenfinder.data.CardShot
import com.nader.screenfinder.data.Db
import androidx.room.withTransaction

object Articles {
    const val KEY = "כתבות"
    const val TITLE = "מאמרים"
    const val OTHER = "פרסומים אחרים"
    fun title(value: String?) = if (value == KEY) TITLE else value
    fun key(value: String) = if (value == TITLE) KEY else value

    private val publishers = linkedMapOf(
        "הארץ" to listOf("haaretz", "הארץ"),
        "מאקו" to listOf("mako","מאקו"),
        "ynet" to listOf("ynet","וויינט"),
        "כאן חדשות" to listOf("kan.org.il","kan-news","כאן חדשות","kan news"),
        "מעריב" to listOf("maariv","מעריב"),
        "וואלה" to listOf("walla","וואלה"),
        "N12" to listOf("n12"),
        "גלובס" to listOf("globes","גלובס"),
        "כלכליסט" to listOf("calcalist","כלכליסט"),
        "דה מרקר" to listOf("themarker","דה מרקר"),
        "ישראל היום" to listOf("israelhayom","ישראל היום"),
        "טיים אאוט" to listOf("timeout","טיים אאוט"),
        "סרוגים" to listOf("srugim","סרוגים"),
        "כיכר השבת" to listOf("kikar","כיכר השבת"),
        "אל-ערביה" to listOf("alarabiya","אל-ערביה"),
        "אל-ג'זירה" to listOf("aljazeera","אל-ג'זירה")
    )
    private val names = publishers.flatMap { (name, aliases) -> aliases.map { it to name } }.toMap()
    private val publication = Regex("""(?i)(?<![a-z0-9])(?:${names.keys.filter { it.first() in 'a'..'z' }.joinToString("|") { Regex.escape(it) }})(?![a-z0-9])""")
    private val alerts = Regex("""(?i)notification settings|הגדרות התראות|clear all notifications|interested\s+not interested""")
    fun notification(text:String) = alerts.containsMatchIn(text)
    fun known(value:String?) = value != null && value in publishers.keys
    fun name(value:String?):String? {
        val v = value?.lowercase()?.trim()?.removePrefix("www.") ?: return null
        if (v=="kan.org") return "כאן חדשות"
        return names[v] ?: names[v.substringBefore('.')]
    }
    fun identify(text:String, app:String?):String? {
        if (notification(text)) return null
        name(app)?.let { return it }
        publication.find(text)?.let { return names[it.value.lowercase()] }
        for (line in text.lineSequence().take(6)) {
            val label = line.substringBefore('·').trim()
            if (label=="הארץ" && !text.contains("דקות קריאה") && !text.contains("פורסם") && text.lines().size<2) continue
            names[label]?.let { return it }
        }
        return null
    }
    // Reorganize stored labels only. Preserve scan progress, raw text and manual choices.
    suspend fun regroup(db:Db) {
        val dao = db.dao()
        val rules = dao.rules()
        var cursor = Long.MIN_VALUE
        while (true) {
            val batch = dao.legacyTopics(cursor)
            if (batch.isEmpty()) break
            val updates = batch.mapNotNull { row ->
                val before = row.category ?: return@mapNotNull null
                val text = row.norm ?: row.text.orEmpty()
                val (detected,src) = Categorizer.categorize(row.sourceApp,text,emptyList(),rules)
                val pub = name(src) ?: name(row.source) ?: name(before.substringAfter("כתבות · ",""))
                val topic = when {
                    notification(text) -> "התראות"
                    detected in listOf("דרושים","פסיכולוגיה") -> detected
                    pub!=null || before==KEY || before.startsWith("כתבות · ") -> KEY
                    else -> detected
                }
                val source = if (topic=="התראות") null else pub ?: src ?: row.source
                if (before==topic && source==row.source) null else Triple(row,topic,source)
            }
            if (updates.isNotEmpty()) db.withTransaction {
                for ((row,topic,source) in updates)
                    dao.regroup(row.id,checkNotNull(row.category),row.norm,topic,source)
            }
            cursor = batch.last().id
        }
    }
    fun sections(rows:List<CardShot>):Map<String,Set<Long>> {
        val groups = mutableMapOf<String,MutableSet<Long>>()
        for (row in rows) {
            if (row.category!=KEY && row.secondary!=KEY) continue
            val pub = name(row.source) ?: name(row.sourceApp) ?: OTHER
            groups.getOrPut(pub) { linkedSetOf() }.add(row.id)
        }
        return groups.entries.sortedWith(compareBy<Map.Entry<String,MutableSet<Long>>> { it.key==OTHER }
            .thenByDescending { it.value.size }.thenBy { it.key }).associate { it.key to it.value }
    }
}
