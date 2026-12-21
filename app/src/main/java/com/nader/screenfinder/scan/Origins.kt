package com.nader.screenfinder.scan

import com.nader.screenfinder.data.CardShot

/** Source labels never replace a topic or a manual assignment. */
object Origins {
    const val UNKNOWN = "מקור לא ידוע"
    private val samsung = Regex("""(?i)^screenshot[_ -]+\d{4}[-_]?\d{2}[-_]?\d{2}[_ -]+\d{2}[-_:]?\d{2}[-_:]?\d{2}(?:[._-]\d{1,6})?[_ -]+(.+)$""")
    private val label = Regex("""(?i)^screenshot[_ -]+([^\d].*?)[_ -]+\d{8}[_ -]+\d{6}$""")
    private val suffix = Regex("""\s*\(\d+\)$""")
    fun app(name: String): String? {
        val base = name.substringBeforeLast('.').replace(suffix,"")
        val part = (samsung.matchEntire(base) ?: label.matchEntire(base))?.groupValues?.get(1)
        return part?.trim()?.takeIf { it.any(Char::isLetter) }
    }
    fun group(app: String?): String {
        val a = app?.trim()?.takeIf { it.isNotEmpty() } ?: return UNKNOWN
        return when {
            a.contains("facebook",true) || "פייסבוק" in a || "فيسبوك" in a -> "פייסבוק"
            listOf("chrome","firefox","samsung internet","browser","edge","opera","brave","דפדפן","אינטרנט של סמסונג").any { a.contains(it,true) } -> "אתרי אינטרנט"
            a.contains("haaretz",true) || a == "הארץ" -> "הארץ"
            a.contains("kan news",true) || a == "כאן חדשות" -> "כאן חדשות"
            else -> Scanner.provisional(a)
        }
    }

    fun publisher(text: String, app: String?, previous: String? = null): String? {
        val lower = text.lowercase()
        return when {
            "kan.org.il" in lower || "kan-news" in lower || previous == "kan.org" ||
                "כאן חדשות" in lower || app == "כאן חדשות" -> "כאן חדשות"
            "haaretz.co.il" in lower || "haaretz.com" in lower ||
                app.equals("haaretz",true) || app == "הארץ" -> "הארץ"
            else -> null
        }
    }

    fun buckets(rows: List<CardShot>): Map<String, Set<Long>> {
        val result = mutableMapOf<String,MutableSet<Long>>()
        val byName = mutableMapOf<String?,String>()
        for (row in rows) {
            val app = row.sourceApp ?: Origins.app(row.name)
            val origin = byName.getOrPut(app) { group(app) }
            val source = row.source?.takeIf { it.isNotBlank() }
            if (origin != UNKNOWN || source == null)
                result.getOrPut(origin) { HashSet() }.add(row.id)
            if (source != null && source != origin)
                result.getOrPut(source) { HashSet() }.add(row.id)
        }
        return result.entries.sortedByDescending { it.value.size }.associate { it.key to it.value }
    }
}
