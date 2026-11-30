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
    @Test fun denseListsFitInsideCommonOutputHeightsIncludingTheMinimumBarcode() {
        for (height in listOf(300, 1024, 1680, 1872, 3200)) for (footer in listOf(0f, 72f, 120f)) {
            val contentHeight = 7000f
            val scale = StatisticsLayoutPolicy.scale(contentHeight, height, 30, footer)
            assertTrue(scale > 0f)
            assertTrue(contentHeight * scale + footer <= height - 40f + .01f)
        }
        assertEquals(.52f, StatisticsLayoutPolicy.scale(7000f, 1680, 5, 120f), .0001f)
    }
    @Test fun fixedAxisClampsOverflowWithoutChangingInRangeValues() {
        val axis = 180 * 60_000f
        assertEquals(1f, StatisticsLayoutPolicy.chartFraction(600 * 60_000L, axis), 0f)
        assertEquals(.5f, StatisticsLayoutPolicy.chartFraction(90 * 60_000L, axis), 0f)
        assertEquals(0f, StatisticsLayoutPolicy.chartFraction(-60_000L, axis), 0f)
        assertEquals(0f, StatisticsLayoutPolicy.chartFraction(0L, 0f), 0f)
    }
}
