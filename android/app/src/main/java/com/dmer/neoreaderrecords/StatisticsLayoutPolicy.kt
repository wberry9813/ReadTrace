package com.dmer.neoreaderrecords

internal object StatisticsLayoutPolicy {
    const val DEFAULT_TOP_N = 5
    const val MAX_TOP_N = 30
    fun topN(value: Int) = value.coerceIn(1, MAX_TOP_N)

    /** Fixed axes may be lower than a data point; keep its drawing inside the chart. */
    fun chartFraction(value: Long, axisMaximum: Float): Float =
        (value / axisMaximum.coerceAtLeast(1f)).coerceIn(0f, 1f)

    /** Keep existing 1–5-book output; larger lists must fit instead of hitting the old 52% floor. */
    fun scale(contentHeight: Float, outputHeight: Int, bookCount: Int, fixedFooterHeight: Float): Float {
        val fit = (outputHeight - 40f) / contentHeight
        return if (bookCount <= DEFAULT_TOP_N) fit.coerceIn(.52f, 1f)
        else ((outputHeight - 40f - fixedFooterHeight) / contentHeight).coerceIn(.001f, 1f)
    }
}
