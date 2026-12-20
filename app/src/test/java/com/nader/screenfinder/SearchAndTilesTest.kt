package com.nader.screenfinder

import com.nader.screenfinder.scan.Tiles
import org.junit.Assert.*
import org.junit.Test

class SearchAndTilesTest {
    @Test fun scriptsAndPunctuation() {
        assertNull(SearchTerms.build("… () **"))
        val q = SearchTerms.build("חתול, قطة!")!!
        assertTrue(q.contains("החתול*"))
        assertTrue(q.contains("القطة*"))
        assertTrue(q.contains(") AND ("))
        assertFalse(q.contains("!"))
    }

    @Test fun coversEveryPixel() {
        for (h in listOf(1, 2340, 2400, 2401, 5000, 10000, 60000)) {
            val ranges = Tiles.ranges(h)
            assertEquals(0, ranges.first().first)
            assertEquals(h - 1, ranges.last().last)
            assertTrue(ranges.all { it.count() <= 2400 })
            ranges.zipWithNext().forEach { (a,b) -> assertEquals(180, a.last - b.first + 1) }
        }
    }

    @Test fun mergeOnlyBoundaryOverlap() {
        assertEquals("a\nb\nc\na", Tiles.merge(listOf("a\nb\nc", "b\nc\na")))
    }
}
