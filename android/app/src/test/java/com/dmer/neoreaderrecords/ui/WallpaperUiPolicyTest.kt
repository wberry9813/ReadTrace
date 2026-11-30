package com.dmer.neoreaderrecords.ui

import org.junit.Assert.*
import org.junit.Test

class WallpaperUiPolicyTest {
    @Test fun collageDoesNotInheritStatisticsOrCalendarControls() {
        val s = WallpaperUiPolicy.sections("COLLAGE", "MIXED", "READING_MENU", "ROUNDED_CARD")
        assertTrue(s.collage)
        assertTrue(s.range)
        assertFalse(s.filters)
        assertFalse(s.fonts)
        assertFalse(s.statistics)
        assertFalse(s.chart)
        assertFalse(s.calendar)
    }

    @Test fun calendarUsesFontsAndOwnFeatureRulesWithoutReceiptFormatting() {
        val rounded = WallpaperUiPolicy.sections("CALENDAR", "WEREAD", "RECEIPT", "ROUNDED_CARD")
        assertTrue(rounded.fonts)
        assertTrue(rounded.filters)
        assertTrue(rounded.calendarFeature)
        assertFalse(rounded.statistics)
        assertFalse(rounded.chart)
        assertFalse(rounded.neoDuration)
        assertFalse(WallpaperUiPolicy.sections("CALENDAR", "WEREAD", "RECEIPT", "CLASSIC").calendarFeature)
    }

    @Test fun receiptAndMenusKeepTheirDifferentSupportedControls() {
        val receipt = WallpaperUiPolicy.sections("STATS", "DURATION", "RECEIPT", "CLASSIC")
        assertTrue(receipt.bookDisplay)
        assertTrue(receipt.chart)
        assertTrue(receipt.neoDuration)
        assertFalse(receipt.bookNotes)
        val excerpt = WallpaperUiPolicy.sections("STATS", "WEREAD", "EXCERPT_MENU", "CLASSIC")
        assertTrue(excerpt.bookNotes)
        assertFalse(excerpt.bookDisplay)
        assertFalse(excerpt.chart)
        assertTrue(WallpaperUiPolicy.sections("STATS", "WEREAD", "READING_MENU", "CLASSIC").chart)
    }

    @Test fun editingFallbackShowsStatisticsWithoutChangingActiveMode() {
        val normal = WallpaperUiPolicy.sections("AUTO_COVER", "DURATION", "RECEIPT", "CLASSIC")
        val edit = WallpaperUiPolicy.sections("AUTO_COVER", "DURATION", "RECEIPT", "CLASSIC", true)
        assertTrue(normal.cover)
        assertFalse(normal.statistics)
        assertTrue(edit.cover)
        assertTrue(edit.statistics)
        assertTrue(edit.fonts)
    }

    @Test fun koReaderKeepsItsOwnFiltersAndMixedCoverKeepsKoReaderSelectionFilter() {
        val ko = WallpaperUiPolicy.sections("STATS", "KOREADER", "RECEIPT", "CLASSIC")
        assertTrue(ko.filters)
        assertFalse(ko.includeUnread)
        assertFalse(ko.neoDuration)
        assertTrue(WallpaperUiPolicy.sections("COVER", "MIXED", "RECEIPT", "CLASSIC").filters)
        assertFalse(WallpaperUiPolicy.sections("COVER", "WEREAD", "RECEIPT", "CLASSIC").filters)
    }
}
