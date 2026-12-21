package com.nader.screenfinder.scan

object Recipe {
    private val title = Regex("(?<!\\p{L})(recipe|recette|מתכון|למתכון|وصفة)(?!\\p{L})")
    private val heading = Regex("ingredients|ingrédients|מצרכים|المكونات|المقادير|אופן ההכנה|אופן הכנה|طريقة التحضير")
    private val unit = Regex("(?:[0-9٠-٩]+(?:[./][0-9]+)?|[¼½¾])\\s*(?:tbsp|tsp|cups?|oz|kg|g|ml|grams?|כפות|כפיות|כוסות|כוס|גרם|ביצים|ملعقة|غرام|كوب|بيض)(?!\\p{L})")
    private val cooking = Regex("preheat|whisk|bake|simmer|mix well|אופים|מערבבים|מחממים|מוסיפים|מבשלים|نخلط|نضيف|four à|mélangez")
    private val food = Regex("flour|butter|sugar|eggs?|onion|chicken|bread|cake|soup|chocolate|potato|tart|plum|banana|crumpet|pizza|pasta|quiche|קמח|חמאה|שמן|סוכר|ביצים|עוגת|עוגה|שוקולד|פיצה|עוף|מרק|طحين|دقيق|سكر|زبدة|بيض|دجاج|farine|beurre|sucre|chocolat")
    private val promo = Regex("(?i)recipe\\s+in\\s+caption|comment.{0,30}for (?:the )?recipe|yummy food recipes|easy recipes hub|recipes?\\s+group|מתכון להצלחה")
    fun matches(text: String): Boolean {
        val n = promo.replace(text.lowercase().replace(Regex("\\s+")," "), " ")
        val quantities = unit.findAll(n).take(2).count()
        val foods = food.findAll(n).map { it.value }.distinct().take(2).count()
        val steps = cooking.findAll(n).map { it.value }.distinct().take(2).count()
        return (heading.containsMatchIn(n) && (quantities>0 || foods>=2 || steps>0 || title.containsMatchIn(n))) ||
            (quantities>=2 && (foods>0 || steps>0)) ||
            (steps>=2 && foods>0) ||
            (title.containsMatchIn(n) && (foods>0 || quantities>0 || steps>0 ||
                "nyt cooking" in n || "recipe of the day" in n))
    }
}
