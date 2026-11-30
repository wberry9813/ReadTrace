package com.dmer.neoreaderrecords.collage

/** Tile area as a percentage of canvas area / actual cover count, not source-image pixels. */
internal data class CollageAreaLimits(val minPercent: Int, val maxPercent: Int) {
    init {
        require(minPercent in MIN_ALLOWED..100)
        require(maxPercent in 100..MAX_ALLOWED)
    }
    val minRatio get() = minPercent / 100.0
    val maxRatio get() = maxPercent / 100.0
    val isDefault get() = minPercent == DEFAULT_MIN && maxPercent == DEFAULT_MAX

    companion object {
        const val MIN_PREF = "cover_collage_min_area_percent"
        const val MAX_PREF = "cover_collage_max_area_percent"
        const val DEFAULT_MIN = 20
        const val DEFAULT_MAX = 400
        const val MIN_ALLOWED = 1
        const val MAX_ALLOWED = 6000
        val DEFAULT = from(DEFAULT_MIN, DEFAULT_MAX)
        // A full, non-overlapping canvas always has mean area 100%.
        fun from(min: Int, max: Int) = CollageAreaLimits(min.coerceIn(MIN_ALLOWED, 100), max.coerceIn(100, MAX_ALLOWED))
    }
}
