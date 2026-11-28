package com.dmer.neoreaderrecords

import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class WeReadBookStatusTest {
    @Test fun manualFinishDoesNotRequireFullProgress() {
        for (percent in listOf(null, 0, 1, 80, 100)) {
            val state = WeReadBookStatusPolicy.resolve(true, percent)
            assertEquals(2, state.status)
            assertEquals(percent, state.progressPercent)
        }
    }

    @Test fun cancellingFinishWinsOverStaleFullProgressAndCachedFinish() {
        val previous = WeReadBookStatusPolicy.resolve(true, 100)
        val state = WeReadBookStatusPolicy.resolve(false, 100, previous)
        assertEquals(1, state.status)
        assertEquals(false, state.finishReading)
        assertEquals(100, state.progressPercent)
        assertEquals(1, WeReadBookStatusPolicy.resolve(null, 100, state).status)
    }

    @Test fun missingFlagUsesProgressButFailureDoesNotInventReading() {
        assertEquals(2, WeReadBookStatusPolicy.resolve(null, 100).status)
        assertEquals(1, WeReadBookStatusPolicy.resolve(null, 80).status)
        assertEquals(0, WeReadBookStatusPolicy.resolve(null, 0).status)
        assertEquals(-1, WeReadBookStatusPolicy.resolve(null, null, hasReadingEvidence = true).status)
        assertEquals(-1, WeReadBookStatusPolicy.resolve(null, 101).status)
    }

    @Test fun failureKeepsLastConfirmedStatusAndIndependentProgress() {
        val previous = WeReadBookStatusPolicy.resolve(true, 80)
        assertEquals(previous, WeReadBookStatusPolicy.resolve(null, null, previous))
        val state = WeReadBookStatusPolicy.resolve(null, 85, previous)
        assertEquals(2, state.status)
        assertEquals(85, state.progressPercent)
    }

    @Test fun absentInvalidOrAlbumFinishIsNotExplicitUserFlag() {
        listOf("{}", """{"finishReading":null}""", """{"finishReading":9}""",
            """{"finishReading":"invalid"}""", """{"finish":1}""").forEach {
            assertNull(WeReadBookStatusPolicy.finishReading(JSONObject(it)))
        }
        assertEquals(true, WeReadBookStatusPolicy.finishReading(JSONObject("""{"finishReading":1}""")))
        assertEquals(false, WeReadBookStatusPolicy.finishReading(JSONObject("""{"finishReading":"0"}""")))
    }

    @Test fun sessionLoadsShelfOnceMatchesByIdAndUsesSameStateAcrossTemplates() {
        var calls = 0
        val session = WeReadBookStatusSession({ calls++; mapOf("a" to true, "b" to false) })
        val stats = session.resolve("a", 80)
        val calendar = session.resolve("a", hasReadingEvidence = true)
        assertEquals(stats, calendar)
        assertEquals(1, session.resolve("b", 100).status)
        assertEquals(-1, session.resolve("not-on-shelf").status)
        assertEquals(1, calls)
    }

    @Test fun eachNewSessionSeesStatusChangeWithoutAnyReadTimeChange() {
        val known = linkedMapOf<String, WeReadBookStatus>()
        assertEquals(2, WeReadBookStatusSession({ mapOf("a" to true) }, known).resolve("a", 80).status)
        assertEquals(1, WeReadBookStatusSession({ mapOf("a" to false) }, known).resolve("a", 80).status)
        assertEquals(1, WeReadBookStatusSession({ null }, known).resolve("a").status)
    }

    @Test fun filtersDoNotIncludeUnknownOrManuallyFinishedAsReading() {
        for (includeUnread in listOf(false, true)) {
            assertFalse(WeReadBookStatusPolicy.matches(2, includeUnread, "READING_ONLY"))
            assertTrue(WeReadBookStatusPolicy.matches(2, includeUnread, "FINISHED_ONLY"))
            assertTrue(WeReadBookStatusPolicy.matches(1, includeUnread, "READING_ONLY"))
            assertFalse(WeReadBookStatusPolicy.matches(1, includeUnread, "FINISHED_ONLY"))
            assertFalse(WeReadBookStatusPolicy.matches(-1, includeUnread, "READING_ONLY"))
            assertFalse(WeReadBookStatusPolicy.matches(-1, includeUnread, "FINISHED_ONLY"))
            assertTrue(WeReadBookStatusPolicy.matches(-1, includeUnread, "ALL"))
        }
    }

    @Test fun labelsKeepUnknownDistinctInBothTemplates() {
        assertEquals("已读完", WeReadBookStatusPolicy.label(2))
        assertEquals("读完", WeReadBookStatusPolicy.label(2, compact = true))
        assertEquals("阅读中", WeReadBookStatusPolicy.label(1))
        assertEquals("在读", WeReadBookStatusPolicy.label(1, compact = true))
        assertEquals("状态未知", WeReadBookStatusPolicy.label(-1))
        assertEquals("状态未知", WeReadBookStatusPolicy.label(-1, compact = true))
    }
}
