package com.nader.screenfinder.scan

object Recipe {
    private val heading = Regex("ingredients|ingrédients|מצרכים|المكونات|المقادير|אופן ההכנה|אופן הכנה|طريقة التحضير")
    private val unit = Regex("""(?:[0-9٠-٩]+(?:[./][0-9]+)?|[¼½¾])\s*(?:tbsp|tsp|cups?|oz|kg|g|ml|grams?|כפות|כפיות|כוסות|כוס|גרם|ביצים|ملعقة|غرام|كوب|بيض)(?!\p{L})""")
    private val cooking = Regex("""(?<!\p{L})(?:preheat|whisk|bake|simmer|mix well|stir|roast|אופים|מערבבים|מחממים|מוסיפים|מבשלים|نخلط|نضيف|four à|mélangez)(?!\p{L})""")
    private val food = Regex("""(?<!\p{L})(?:flour|butter|sugar|eggs?|onion|chicken|bread|cake|soup|chocolate|potato|tart|plum|banana|crumpet|pizza|pasta|quiche|קמח|חמאה|שמן|סוכר|ביצים|עוגת|עוגה|שוקולד|פיצה|עוף|מרק|طحين|دقيق|سكر|زبدة|بيض|دجاج|farine|beurre|sucre|chocolat)(?!\p{L})""")
    private val title = Regex("""(?<!\p{L})(recipe|recette|מתכון|למתכון|وصفة)(?!\p{L})""")
    private val pitch = Regex("""comment.{0,45}recipe|recipe in caption|for the recipe|find (?:new |a )?recipes?|recipe (?:has|hasnt|hasn't) not|מתכון להצלחה|recipe for success""")
    fun matches(text: String): Boolean {
        val raw = text.lowercase()
        if (!heading.containsMatchIn(raw) && !title.containsMatchIn(raw) &&
            !unit.containsMatchIn(raw) && !cooking.containsMatchIn(raw)) return false
        val n = raw.replace(Regex("\\s+")," ")
        val quantities = unit.findAll(n).take(2).count()
        val foods = food.findAll(n).map { it.value }.distinct().take(2).count()
        val steps = cooking.findAll(n).map { it.value }.distinct().take(2).count()
        if (heading.containsMatchIn(n) && (quantities>0 || foods>=2 || steps>0) ||
            quantities>=2 && (foods>0 || steps>0 || "instructions" in n) ||
            steps>=2 && (foods>0 || quantities>0)) return true
        if (pitch.containsMatchIn(n)) return false
        if ("nyt cooking" in n && title.containsMatchIn(n)) return true
        return raw.lineSequence().map { it.trim() }.any { line ->
            line.length <= 65 && title.containsMatchIn(line) && food.containsMatchIn(line) &&
                (line.endsWith(" recipe") || line.startsWith("recipe:") || line.startsWith("recette ") ||
                    line.startsWith("מתכון ") || line.startsWith("وصفة "))
        }
    }
}
