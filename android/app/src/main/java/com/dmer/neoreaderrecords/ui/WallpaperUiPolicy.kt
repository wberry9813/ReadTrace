package com.dmer.neoreaderrecords.ui

/** Visibility only. Rendering, source capabilities and preference values stay in their existing pipelines. */
internal object WallpaperUiPolicy {
    data class Sections(
        val range: Boolean,
        val filters: Boolean,
        val includeUnread: Boolean,
        val neoDuration: Boolean,
        val statistics: Boolean,
        val calendar: Boolean,
        val calendarFeature: Boolean,
        val cover: Boolean,
        val collage: Boolean,
        val fonts: Boolean,
        val bookDisplay: Boolean,
        val bookNotes: Boolean,
        val chart: Boolean
    )

    fun sections(mode: String, source: String, template: String, calendarTemplate: String, editFallback: Boolean = false): Sections {
        val cover = mode == "COVER" || mode == "AUTO_COVER"
        val stats = mode == "STATS" || (mode == "AUTO_COVER" && editFallback)
        val calendar = mode == "CALENDAR"
        // Mixed current-cover selection also applies this filter to its KOReader candidates.
        val filters = stats || calendar || (cover && source == "MIXED")
        return Sections(
            range = stats || calendar || mode == "COLLAGE",
            filters = filters,
            includeUnread = (stats || calendar) && source != "KOREADER",
            neoDuration = (stats || calendar) && source in setOf("DURATION", "MIXED"),
            statistics = stats,
            calendar = calendar,
            calendarFeature = calendar && calendarTemplate == "ROUNDED_CARD",
            cover = cover,
            collage = mode == "COLLAGE",
            fonts = stats || calendar,
            bookDisplay = stats && template == "RECEIPT",
            bookNotes = stats && template in setOf("EXCERPT_MENU", "READING_MENU"),
            chart = stats && template != "EXCERPT_MENU"
        )
    }
}
