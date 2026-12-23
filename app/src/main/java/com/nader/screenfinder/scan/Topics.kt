package com.nader.screenfinder.scan

import com.nader.screenfinder.data.*

/** A view of existing OCR. No bitmap reads, no writes and no changes to scan queues. */
object Topics {
    const val MIN = 4
    const val UNKNOWN = "לא מסווג"
    const val COMMUNITIES = "קבוצות"
    private const val PSY = "פסיכולוגיה"
    private const val JOB = "דרושים"
    data class Index(
        val parents:Map<String,Set<Long>> = emptyMap(),
        val children:Map<String,Map<String,Set<Long>>> = emptyMap(),
        val classified:Int = 0
    )
    data class Entry(val stamp:TopicStamp, val tags:Set<String>, val group:String?)
    private val fields = mapOf(
        PSY to Regex("""פסיכולוג|פסיכותרפ|פסיכודיאגנוסט|פסיכואנליז|psycholog(?:y|ist|ical)|psychotherap|علم النفس|أخصائي نفسي"""),
        JOB to Regex("""דרוש(?:ים|ות|ה)\b|מגייס(?:ים|ות)|משרה פנויה|הצעת עבודה|אפשרות להשתלב בעבודה|מחפשים עובדים|שליחת קורות חיים|\b(?:hiring|job openings?|job vacancies|apply for this position)\b|مطلوب موظف|فرص عمل"""),
        "לימודים" to Regex("""סילבוס|תואר (?:ראשון|שני)|סמסטר|מבחני קבלה|קורסים|university admissions|scholarships?"""),
        "גיימינג" to Regex("""גיימינג|גיימרים|video games?|game developers?|playstation|xbox"""),
        "מסעדות" to Regex("""מסעדות|מסעדה|הזמנת שולחן|\brestaurants?\b|مطعم"""),
        "טכנולוגיה" to Regex("""פיתוח תוכנה|הנדסת תוכנה|מתכנתים|software (?:engineer|developer)|web development"""),
        "רפואה" to Regex("""רופאים|רופאות|סיעוד|אחים ואחיות|nursing|registered nurse|تمريض"""),
        "טיולים" to Regex("""טיולים|מטיילים|מסלול טיול|travel guide|itinerary""")
    )
    private val pci = Regex("""(?<![\p{L}])פצ[״"׳']?י(?![\p{L}])|פסיכולוגים (?:ופסיכולוגיות )?צעירים""")
    private val explicit = Regex("""^(?:קבוצת |קבוצה[: ]+|group[: ]+|مجموعة )(.{3,55})$""")
    private val time = Regex("""(?:[·•]|\s)\s*(?:\d+\s*(?:h|m|d|שעות|דקות)\b|[hmd]\s*\d+\b|אתמול|yesterday)""")
    private val ignore = Regex("""facebook|create story|sponsored|ממומן|suggested for you|https?://|www\.|like comment|reels|notification settings|^follow$|^עקוב$|^הצג עוד$""")
    private val spaces = Regex("""\s+""")
    private fun community(app:String?, text:String):String? {
        if (Origins.group(app)!="פייסבוק" && "facebook" !in text.take(120)) return null
        val lines = text.lineSequence().take(9).map { it.trim().replace(spaces," ") }
            .filter { it.isNotEmpty() && !ignore.containsMatchIn(it) }.take(5).toList()
        if (lines.take(2).any { it.length<=70 && pci.containsMatchIn(it) }) return "פצ״י"
        for ((i,line) in lines.take(3).withIndex()) {
            val name = explicit.matchEntire(line)?.groupValues?.get(1)
                ?: if (time.containsMatchIn(lines.getOrNull(i+1).orEmpty()) &&
                    !time.containsMatchIn(line) && line.contains(" ")) line else continue
            val clean = name.trim(' ','.','·','•','…')
            if (clean.length in 4..55 && clean.none { it in "@?!:/" } &&
                clean.count(Char::isLetter)>=4) return clean
        }
        return null
    }
    fun entry(s:TopicStamp, body:String, rules:List<Pair<String,Regex>> = emptyList()):Entry {
        if (s.userCat!=null) return Entry(s,setOf(s.userCat),null)
        val tags = listOfNotNull(s.category,s.secondary).filter { it!=UNKNOWN }.toMutableSet()
        val supported=TopicEvidence.supported(body)
        tags.removeAll { it in TopicEvidence.guesses && it !in supported }
        tags.addAll(supported)
        if (s.category in TopicEvidence.guesses || s.secondary in TopicEvidence.guesses) {
            val recovered = Categorizer.categorize(s.sourceApp,body,emptyList(),emptyList()).first
            if (recovered!=UNKNOWN) tags.add(recovered)
        }
        if ("התראות" in tags || Articles.notification(body)) return Entry(s,setOf("התראות"),null)
        val group = community(s.sourceApp,body)
        if (group=="פצ״י") tags.add(PSY)
        for ((name,regex) in fields) if (regex.containsMatchIn(body)) tags.add(name)
        for ((name,regex) in rules) if (regex.containsMatchIn(body)) tags.add(name)
        if ("מתכונים" in tags) tags.add("אוכל")
        val cities = tags.filter { it.startsWith("מסעדות · ") }
        if (cities.isNotEmpty()) tags.add("מסעדות")
        return Entry(s,tags,group)
    }
    fun build(entries:Collection<Entry>):Index {
        val parents = mutableMapOf<String,MutableSet<Long>>()
        val sub = mutableMapOf<String,MutableMap<String,MutableSet<Long>>>()
        val groups = entries.filter { it.group!=null }.groupBy { it.group!! }
            .filterValues { rows -> rows.distinctBy { it.stamp.id }.size>=MIN }
        val common = groups.mapValues { (_,rows) ->
            rows.flatMap { it.tags }.groupingBy { it }.eachCount().filterValues { it*10>=rows.size*7 }.keys
        }
        fun add(parent:String,child:String,id:Long) {
            sub.getOrPut(parent) { mutableMapOf() }.getOrPut(child) { linkedSetOf() }.add(id)
        }
        var classified=0
        for ((s,original,group) in entries) {
            val tags = original.toMutableSet()
            if (group!=null && group in groups) {
                if (tags.isEmpty()) tags.addAll(common[group].orEmpty().filterNot { it in TopicEvidence.guesses })
                tags.add(COMMUNITIES)
            }
            if (tags.isEmpty()) tags.add(UNKNOWN) else classified++
            for (parent in tags) {
                parents.getOrPut(parent) { linkedSetOf() }.add(s.id)
                if (parent==Articles.KEY) {
                    val pub=Articles.name(s.source) ?: Articles.name(s.sourceApp) ?: Articles.OTHER
                    add(parent,pub,s.id)
                }
                if (group!=null && group in groups) add(parent,"קבוצה · $group",s.id)
                if (parent!=COMMUNITIES) for (other in tags) {
                    if (other!=parent && other!=COMMUNITIES)
                        add(parent,"נושא · "+Articles.title(other),s.id)
                }
            }
        }
        val children = sub.mapValues { (parent,map) ->
            map.entries.filter { (name,ids) ->
                (parent==Articles.KEY && !name.startsWith("נושא · ") && !name.startsWith("קבוצה · ")) ||
                    ids.size>=MIN
            }.sortedWith(compareBy<Map.Entry<String,MutableSet<Long>>> { it.key.startsWith("נושא · ") }
                .thenByDescending { it.value.size }.thenBy { it.key }).associate { it.key to it.value }
        }
        return Index(parents,children,classified)
    }

    class Cache {
        private val saved = mutableMapOf<Long,Entry>()
        private var previous = emptyList<UserRule>()
        suspend fun refresh(dao:ShotDao,reset:Boolean):Index {
            val rules = dao.rules()
            if (reset || rules!=previous) saved.clear()
            previous=rules
            val patterns = rules.flatMap { r -> r.keywords.split(",").map { Ocr.norm(it.trim()) }
                .filter { it.isNotBlank() }.map { r.name to Regex("""(?<!\p{L})"""+Regex.escape(it)+"""(?!\p{L})""") } }
            val stamps=dao.topicStamps().associateBy { it.id }
            saved.keys.retainAll(stamps.keys)
            val changed=stamps.values.filter { saved[it.id]?.stamp!=it }
            if (changed.isEmpty() && !reset && lastSize==saved.size) return last
            for (batch in changed.chunked(250)) {
                for (row in dao.topicTexts(batch.map { it.id })) {
                    saved[row.id]=entry(stamps.getValue(row.id),row.body,patterns)
                }
            }
            lastSize=saved.size
            last=build(saved.values)
            return last
        }
        private var lastSize = -1
        private var last = Index()
    }
}
