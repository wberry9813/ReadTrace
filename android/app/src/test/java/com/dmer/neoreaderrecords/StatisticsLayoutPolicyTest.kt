package com.dmer.neoreaderrecords

import org.junit.Assert.*
import org.junit.Test

class StatisticsLayoutPolicyTest {
    @Test fun topNRetainsTheOldDefaultAndAllowsThirty() {
        assertEquals(5, StatisticsLayoutPolicy.DEFAULT_TOP_N)
        assertEquals(30, StatisticsLayoutPolicy.topN(30))
        assertEquals(30, StatisticsLayoutPolicy.topN(999))
        assertEquals(1, StatisticsLayoutPolicy.topN(0))
    }
    @Test fun fixedAxisClampsOverflowWithoutChangingInRangeValues() {
        val axis = 180 * 60_000f
        assertEquals(1f, StatisticsLayoutPolicy.chartFraction(600 * 60_000L, axis), 0f)
        assertEquals(.5f, StatisticsLayoutPolicy.chartFraction(90 * 60_000L, axis), 0f)
        assertEquals(0f, StatisticsLayoutPolicy.chartFraction(-60_000L, axis), 0f)
        assertEquals(0f, StatisticsLayoutPolicy.chartFraction(0L, 0f), 0f)
    }
}
