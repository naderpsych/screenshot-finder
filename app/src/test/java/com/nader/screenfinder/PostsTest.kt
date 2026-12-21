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
}
