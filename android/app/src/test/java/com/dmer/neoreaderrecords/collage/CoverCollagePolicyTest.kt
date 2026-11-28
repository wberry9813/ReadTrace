package com.dmer.neoreaderrecords.collage

import org.junit.Assert.*
import org.junit.Test

class CoverCollagePolicyTest {
    private fun book(source: String, id: String, title: String = "作品 卷01", author: String? = "作者") = CollageBook(source, id, title, author, 100) { null }
    @Test fun repeatedDailyRecordsAreDeduplicatedButTheirCoverFallbacksAreRetained() {
        var attempts = 0
        val books = List(8) { book("NEO", "/a.epub").copy(loadCover = { attempts++; null }) }
        val deduped = CoverCollagePolicy.deduplicate(books)
        assertEquals(1, deduped.size); assertNull(deduped.single().loadCover()); assertEquals(8, attempts)
    }
    @Test fun differentVolumesAndSameSourceEditionsStaySeparate() {
        val books = listOf(book("NEO", "one"), book("NEO", "two", "作品 卷02"), book("NEO", "another-edition"))
        assertEquals(3, CoverCollagePolicy.deduplicate(books).size)
    }
    @Test fun onlyUnambiguousCrossSourceTitleAndAuthorPairsMerge() {
        assertEquals(1, CoverCollagePolicy.deduplicate(listOf(book("NEO", "a"), book("WEREAD", "b"))).size)
        assertEquals(2, CoverCollagePolicy.deduplicate(listOf(book("NEO", "a"), book("WEREAD", "b", author = "另一作者"))).size)
        assertEquals(2, CoverCollagePolicy.deduplicate(listOf(book("NEO", "a", author = null), book("WEREAD", "b", author = null))).size)
        assertEquals(3, CoverCollagePolicy.deduplicate(listOf(book("NEO", "a"), book("NEO", "b"), book("WEREAD", "c"))).size)
    }
    @Test fun estimatedHistoryAndMonthlyRankingDoNotBecomeEvidenceForAShortPeriod() {
        assertFalse(CoverCollagePolicy.confirmedDaily("ESTIMATED"))
        assertFalse(CoverCollagePolicy.confirmedDaily("MONTHLY_RANKING"))
        assertTrue(CoverCollagePolicy.confirmedDaily("SNAPSHOT_DELTA"))
        assertTrue(CoverCollagePolicy.confirmedDaily("SHELF_EVENT"))
        assertTrue(CoverCollagePolicy.confirmedDaily("SHELF_HISTORY"))
    }
}
