package com.dmer.neoreaderrecords.collage

import org.junit.Assert.*
import org.junit.Test

class CoverCollagePolicyTest {
    @Test fun areaLimitsPreserveDefaultsAndAllowChangesInBothDirections() {
        assertEquals(20, CollageAreaLimits.DEFAULT.minPercent)
        assertEquals(400, CollageAreaLimits.DEFAULT.maxPercent)
        assertEquals(CollageAreaLimits.from(5, 200), CollageRequest("DURATION", 0, 1, 1264, 1680).copy(areaLimits = CollageAreaLimits.from(5, 200)).areaLimits)
        assertEquals(80, CollageAreaLimits.from(80, 800).minPercent)
        assertEquals(800, CollageAreaLimits.from(80, 800).maxPercent)
        assertEquals(1, CollageAreaLimits.from(-1, 0).minPercent)
        assertEquals(100, CollageAreaLimits.from(-1, 0).maxPercent)
        assertEquals(100, CollageAreaLimits.from(999, 99999).minPercent)
        assertEquals(6000, CollageAreaLimits.from(999, 99999).maxPercent)
    }

    @Test fun customBoundsInvalidateRenderIdentityWhileDefaultsRetainTheExistingKey() {
        val request = CollageRequest("DURATION", 0, 100, 1264, 1680)
        assertEquals("collage-render-v1|1264|1680|20|", request.renderKey)
        assertNotEquals(request.renderKey, request.copy(areaLimits = CollageAreaLimits.from(10, 400)).renderKey)
        assertNotEquals(request.renderKey, request.copy(areaLimits = CollageAreaLimits.from(20, 800)).renderKey)
    }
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
    @Test fun countHasAnIndependentDefaultAndSafeBounds() {
        assertEquals(20, CollageRequest("DURATION", 0, 100, 1264, 1680).maxBooks)
        assertEquals(1, CoverCollagePolicy.count(0))
        assertEquals(60, CoverCollagePolicy.count(999))
    }
    @Test fun mostRecentAvailableCoversFillTheQuotaWithoutPreparingOlderExtras() {
        val books = (1..30).map { book("NEO", "$it", "作品$it").copy(lastReadAt = 1000L - it) }.reversed()
        val attempted = mutableListOf<Int>()
        val positions = mutableListOf<Int>()
        val selected = CoverCollagePolicy.prepareNewest(books, 20) { b, position ->
            val id = b.id.toInt(); attempted += id
            if (id <= 3) null else { positions += position; id }
        }
        assertEquals((4..23).toList(), selected.covers)
        assertEquals((1..23).toList(), attempted)
        assertEquals((0..19).toList(), positions)
        assertEquals(23, selected.attempted)
    }
    @Test fun fewerAvailableCoversOrAllMissingReturnOnlyActualPreparedImages() {
        val books = (1..5).map { book("NEO", "$it", "作品$it") }
        val few = CoverCollagePolicy.prepareNewest(books, 20) { b, _ -> b.id.takeIf { it.toInt() <= 2 } }
        assertEquals(listOf("1", "2"), few.covers)
        assertEquals(5, few.attempted)
        val none = CoverCollagePolicy.prepareNewest<String>(books, 20) { _, _ -> null }
        assertTrue(none.covers.isEmpty()); assertEquals(5, none.attempted)
    }
    @Test fun tiedReadTimesUseStableSourceAndIdentityOrdering() {
        val books = listOf(book("WEREAD", "a"), book("NEO", "b"), book("NEO", "a"))
        fun selected(input: List<CollageBook>) = CoverCollagePolicy.prepareNewest(input, 2) { b, _ -> "${b.source}:${b.id}" }.covers
        assertEquals(listOf("NEO:a", "NEO:b"), selected(books))
        assertEquals(selected(books), selected(books.reversed()))
    }
    @Test fun latestRepeatedOrCrossSourceReadTimeSurvivesDeduplication() {
        val sameBook = listOf(book("NEO", "a").copy(lastReadAt = 100), book("NEO", "a").copy(lastReadAt = 500), book("WEREAD", "b").copy(lastReadAt = 700))
        assertEquals(700L, CoverCollagePolicy.deduplicate(sameBook).single().lastReadAt)
    }
    @Test fun estimatedHistoryAndMonthlyRankingDoNotBecomeEvidenceForAShortPeriod() {
        assertFalse(CoverCollagePolicy.confirmedDaily("ESTIMATED"))
        assertFalse(CoverCollagePolicy.confirmedDaily("MONTHLY_RANKING"))
        assertTrue(CoverCollagePolicy.confirmedDaily("SNAPSHOT_DELTA"))
        assertTrue(CoverCollagePolicy.confirmedDaily("SHELF_EVENT"))
        assertTrue(CoverCollagePolicy.confirmedDaily("SHELF_HISTORY"))
    }
}
