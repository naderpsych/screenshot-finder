package com.nader.screenfinder

object SearchTerms {
    private val bridge = mapOf(
        "אוכל" to "food", "עוגה" to "cake", "קינוח" to "dessert", "כלב" to "dog",
        "חתול" to "cat", "מפה" to "map", "רכב" to "car", "חוף" to "beach",
        "ים" to "beach", "פרח" to "flower", "בגדים" to "clothing", "צמח" to "plant",
        "قط" to "cat", "قطة" to "cat", "كلب" to "dog", "طعام" to "food",
        "سيارة" to "car", "بحر" to "beach", "خريطة" to "map", "زهرة" to "flower"
    )

    private val token = Regex("[\\p{L}\\p{N}]+")
    private val hebrew = Regex("[א-ת]{3,}")
    private val arabic = Regex("[ء-ي]{2,}")

    fun build(normalized: String): String? {
        val words = token.findAll(normalized.lowercase()).map { it.value }.distinct().take(12).toList()
        if (words.isEmpty()) return null
        return words.joinToString(" AND ") { word ->
            val forms = linkedSetOf(word)
            if (hebrew.matches(word)) {
                for (prefix in listOf("ה","ו","ב","ל","מ","ש","כ","וה","של","מה","בה")) forms.add(prefix + word)
            }
            if (arabic.matches(word)) {
                for (prefix in listOf("ال","وال","بال","و","لل")) forms.add(prefix + word)
            }
            bridge[word]?.let { forms.add(it) }
            forms.joinToString(" OR ", "(", ")") { "$it*" }
        }
    }

    fun visual(raw: String): String = bridge[raw.trim()] ?: raw
}
