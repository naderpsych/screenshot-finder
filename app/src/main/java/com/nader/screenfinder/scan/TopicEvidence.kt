package com.nader.screenfinder.scan

import com.nader.screenfinder.data.UserRule

object TopicEvidence {
    private val signals = mapOf(
        "ספורט" to Regex("""כדורגל|כדורסל|ליגת האלופות|ליגת העל|كرة القدم|\b(football match|basketball|champions league|soccer)\b"""),
        "רכב" to Regex("""רישיון רכב|ביטוח רכב|מכונית|מכוניות|רכב חשמלי|سيارة|\b(car insurance|electric vehicles?|automobiles?|car dealership)\b"""),
        "מסמכים וגרפים" to Regex("""תרשים עוגה|תרשים עמודות|טופס מספר|\b(bar chart|pie chart|scatter plot|line graph|application form)\b"""),
        "מקומות" to Regex("""שעות פתיחה|הוראות הגעה|\b(opening hours|get directions|street view)\b"""),
        "אמנות" to Regex("""תערוכת אמנות|גלריה לאמנות|\b(art gallery|oil on canvas|art exhibition)\b"""),
        "טבע וחיות" to Regex("""חיות בר|שמורת טבע|\b(wildlife|nature reserve)\b"""),
        "גיימינג" to Regex("""משחק צוללות|\b(battleship game|sea battle 2|battle of warships)\b"""),
        "תעופה" to Regex("""\b(flydubai|aircraft|airline|flight number)\b|חברת תעופה|טיסות"""),
        "אדריכלות" to Regex("""אדריכלות|\b(architecture|architectural design)\b"""),
        "אוכל" to Regex("""פסטיבל האוכל|\b(food festival|nyt cooking|pumpkin spice latte)\b"""),
        "זיכרונות" to Regex("""check again soon for more memories|on this day\s+\d+ years ago""")
    )
    val guesses = listOf("ספורט","רכב","מסמכים וגרפים","מקומות","אמנות","טבע וחיות")
    fun supported(text:String) = signals.filterValues { it.containsMatchIn(text) }.keys

    fun correct(primary:String?,secondary:String?,body:String,app:String?,rules:List<UserRule>):Pair<String,String?> {
        val valid = supported(body)
        val keep = listOfNotNull(primary,secondary).filter {
            it!=Topics.UNKNOWN && (it !in guesses || it in valid || rules.any { rule -> rule.name==it })
        }
        val found = Categorizer.categorize(app,body,emptyList(),rules).first
        val result = (keep + found + valid).filter { it!=Topics.UNKNOWN }.distinct()
        return (result.firstOrNull() ?: Topics.UNKNOWN) to result.getOrNull(1)
    }
}
