package com.dmer.neoreaderrecords

internal object StatisticsLayoutPolicy {
    const val DEFAULT_TOP_N = 5
    const val MAX_TOP_N = 30
    fun topN(value: Int) = value.coerceIn(1, MAX_TOP_N)

    /** Fixed axes may be lower than a data point; keep its drawing inside the chart. */
    fun chartFraction(value: Long, axisMaximum: Float): Float =
        (value / axisMaximum.coerceAtLeast(1f)).coerceIn(0f, 1f)

}
