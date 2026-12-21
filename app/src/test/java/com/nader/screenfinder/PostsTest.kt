package com.nader.screenfinder

import com.nader.screenfinder.scan.*
import org.junit.Assert.*
import org.junit.Test

class PostsTest {
    private fun classify(cuts: List<Int>, vararg b: Ocr.Block): Posts.Match {
        val r = Posts.Read(b.joinToString("\n") { it.text }, b.toList(),1000,cuts)
        return Posts.classify("Facebook", Posts.regions(r), emptyList())
    }

    @Test fun unrelatedStories() {
        val cases = listOf("Recipe in Caption" to "דרושים מטפלים",
            "Comment YUM for the recipe pizza" to "פסיכולוגים ופסיכולוגיות",
            "Yummy Food Recipes" to "Kingdom Come Deliverance 2")
        for ((story,post) in cases) {
            val hit = classify(listOf(300,820), Ocr.Block(story,110,170),
                Ocr.Block(post,400,600), Ocr.Block("mako",851,890))
            assertNotEquals("מתכונים",hit.category)
            assertNull(hit.other)
            assertNull(hit.source)
        }
    }

    @Test fun evidence() {
        for (n in listOf("Easy Recipes Hub\nJoin Remove", "Recipe in Caption", "Yummy Food Recipes",
            "מתכון להצלחה", "ingredients", "pizza comment yum for the recipe"))
            assertFalse(n,Recipe.matches(n))
        for (n in listOf("רשימת מצרכים כוס קמח 2 ביצים", "recette de quiche lorraine",
            "Chocolate cake recipe", "المكونات 2 كوب دقيق", "NYT cooking the most requested recipe"))
            assertTrue(n,Recipe.matches(n))
    }

    @Test fun twoSubjects() {
        val hit = classify(listOf(500), Ocr.Block("now hiring",140,360),
            Ocr.Block("Chocolate cake recipe",660,800))
        assertEquals(setOf("דרושים","מתכונים"),setOf(hit.category,hit.other))
    }

    @Test fun smallCompletePostAndLargeImage() {
        val r = Posts.Read("facebook",listOf(Ocr.Block("now hiring",810,870)),1000,listOf(780,930))
        val parts = Posts.regions(r)
        assertEquals(2, parts.size)
        assertEquals("",parts.first().text)
        assertEquals("now hiring",parts.last().text)
    }

    @Test fun sourcesSurviveMissingTopic() {
        assertEquals("פייסבוק",Origins.group(Scanner.sourceApp("Screenshot_20251031_125959_Facebook.jpg")))
        assertEquals("אתרי אינטרנט",Origins.group(Scanner.sourceApp("Screenshot_20251031_125959_Chrome.png")))
        val cards = listOf(com.nader.screenfinder.data.CardShot(1,"לא מסווג","כאן חדשות",sourceApp="Facebook"),
            com.nader.screenfinder.data.CardShot(2,null,null,sourceApp="Chrome"))
        val groups = Origins.buckets(cards)
        assertEquals(setOf(1L),groups["פייסבוק"])
        assertEquals(groups["פייסבוק"],groups["כאן חדשות"])
        assertEquals(setOf(2L),groups["אתרי אינטרנט"])
        val news = classify(emptyList(), Ocr.Block("https://www.kan.org.il/content/kan-news",260,290))
        assertEquals("כתבות", news.category)
        assertEquals("כאן חדשות",news.source)
        assertEquals("גיימינג",classify(emptyList(), Ocr.Block("Grand Theft Auto 2 Prince of Persia",360,520)).category)
    }
    @Test fun largeStoryAndClippedNews() {
        val hit = classify(listOf(375,805),Ocr.Block("facebook",70,95),
            Ocr.Block("pizza recipe",280,350),Ocr.Block("פסיכולוגים ופסיכולוגיות",440,640),
            Ocr.Block("mako",845,885))
        assertEquals("פסיכולוגיה",hit.category)
        assertNull(hit.other)
        assertNull(hit.source)
        assertFalse(Recipe.matches("Find new recipes Chocolate Lava Cake Find a recipe"))
        assertFalse(Recipe.matches("The chocolate recipe has not changed"))
        assertFalse(Recipe.matches("Comment YUM for the recipe pizza breakfast this recipe"))
    }

    @Test fun reuseOnlyWhenPositionsAreDispensable() {
        val text = "An article with enough text. ".repeat(15)
        assertTrue(Posts.reusable("Chrome",text,null))
        assertTrue(Posts.reusable("Chrome","",null))
        assertFalse(Posts.reusable("Facebook",text,null))
        assertFalse(Posts.reusable("Chrome",text,"B"))
        assertFalse(Posts.reusable("Chrome","Short text",null))
    }
}
