package com.nader.screenfinder.scan

import com.nader.screenfinder.data.UserRule

object Categorizer {
    private val chatApps = setOf("whatsapp", "telegram", "messenger", "messages")
    private val foodLabels = setOf("food", "dessert", "cake", "dish", "cuisine", "baked goods", "fast food", "snack")

    fun source(text: String): String? {
        val lower = text.lowercase()
        Articles.identify(lower,null)?.let { return it }
        val m = Regex("([a-z0-9-]{3,})\\.(co\\.il|org\\.il|com|net|org|fr)").find(lower)
        return m?.value
    }

    // evidence weights per category: strong signals worth more, weak ambiguous words worth little
    private val evidence = mapOf(
        "לימודים" to listOf(
            3 to listOf("אוניברסיטה", "סילבוס", "סמסטר", "התמחות"),
            2 to listOf("תואר", "פסיכולוג", "סטודנט", "מטלה", "קורס", "מרצה", "בחינה")
        ),
        "קבלות וקניות" to listOf(
            3 to listOf("חשבונית", "סהכ לתשלום", "אישור תשלום", "אישור הזמנה", "receipt", "invoice"),
            1 to listOf("קבלה", "שח", "₪", "לתשלום", "משלוח")
        ),
        "כתבות" to listOf(
            2 to listOf("כתבה", "דקות קריאה"),
            1 to listOf("חדשות", "עיתון")
        )
    )

    // whole-word match: "פצי" must not match inside "פציעה"
    fun wordMatch(text: String, kw: String): Boolean =
        Regex("(?<!\\p{L})" + Regex.escape(kw) + "(?!\\p{L})").containsMatchIn(text)

    // returns (category, detected source)
    fun categorize(fileApp: String?, text: String, labels: List<String>, rules: List<UserRule>): Pair<String, String?> {
        val n = Ocr.norm(text)
        val src = Articles.identify(text,fileApp) ?: source(text)
        for (r in rules) {
            if (r.keywords.split(",").any {
                    val k = Ocr.norm(it.trim())
                    k.isNotEmpty() && wordMatch(n, k)
                }) {
                return r.name to src
            }
        }
        // mini-brain: every category collects weighted evidence, best supported wins
        val score = HashMap<String, Int>()
        fun add(cat: String, pts: Int) {
            score.merge(cat, pts, Int::plus)
        }
        if (Articles.notification(text)) return "התראות" to null
        if (Recipe.matches(text)) add("מתכונים", 6)
        for (name in TopicEvidence.supported(n)) add(name, 3)
        if (listOf("דרושים", "דרושות", "מגייסים", "מגייס ", "we are hiring", "now hiring", "משרה פנויה", "אפשרות להשתלב בעבודה", "מחפשים עובדים", "הצעת עבודה").any { it in n })
            add("דרושים", 7)
        if ("קבלה לתואר" in n || "תנאי קבלה" in n) add("לימודים", 5)
        if (listOf("פסיכולוגים ופסיכולוגיות", "פסיכותרפיה", "פסיכואנליזה", "התמחות בפסיכולוגיה", "בפסיכולוגיה קלינית", "פסיכולוגיה קלינית", "תואר שני בפסיכולוגיה", "אבחון פסיכולוגי", "אבחון פסיכודיאגנוסטי").any { it in n })
            add("פסיכולוגיה", 5)
        if (listOf("גיימרים", "rdr2", "kingdom come deliverance", "playstation", "xbox", "grand theft auto", "prince of persia", "the lost vikings", "rayman", "diablo ii", "retro games", "video games").any { it in n })
            add("גיימינג", 4)
        if (fileApp != null && chatApps.any { fileApp.lowercase().contains(it) }) add("שיחות", 4)
        for ((cat, groups) in evidence) {
            for ((w, words) in groups) {
                for (word in words) if (n.contains(word)) add(cat, w)
            }
        }
        if (Articles.known(src)) add("כתבות", 3)
        if (listOf("restaurant", "מסעדה", "הזמנת שולחן", "مطعم", "book a table").any { it in n }) {
            val city = when {
                listOf("תל אביב", "תל-אביב", "tel aviv", "تل أبيب").any { it in n } -> "תל אביב"
                listOf("וינה", "vienna", "wien", "فيينا").any { it in n } -> "וינה"
                listOf("פריז", "paris", "باريس").any { it in n } -> "פריז"
                else -> null
            }
            add(if (city == null) "מסעדות" else "מסעדות · $city", 5)
        }
        val lbl = labels.map { it.lowercase() }
        if (n.length < 60 && lbl.any { it in foodLabels }) add("אוכל", 3)

        val best = score.entries.maxByOrNull { it.value }
        if (best != null && best.value >= 3) {
            return best.key to src
        }
        return "לא מסווג" to src
    }
}
