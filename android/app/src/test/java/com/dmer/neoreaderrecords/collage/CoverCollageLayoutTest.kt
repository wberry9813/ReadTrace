package com.dmer.neoreaderrecords.collage

import org.junit.Assert.*
import org.junit.Test
import kotlin.math.max

class CoverCollageLayoutTest {
    @Test fun customAreaBoundsRemainStrictForPrimeCountsAndExtremeCoverAspects() {
        for (count in listOf(2, 7, 20, 37, 60)) {
            val aspects = List(count) { listOf(.04f, .3f, .7f, 2f, 15f)[it % 5] }
            for ((min, max) in listOf(1 to 6000, 5 to 200, 40 to 800, 85 to 120, 100 to 100)) {
                val limits = CollageAreaLimits.from(min, max)
                val tiles = CoverCollageLayout.arrange(aspects, 1264, 1680, limits)
                assertEquals(count, tiles.size)
                assertEquals((0 until count).toSet(), tiles.map { it.index }.toSet())
                assertEquals((1264 * 1680).toDouble(), tiles.sumOf { it.box.area.toDouble() }, 30.0)
                tiles.forEach { tile ->
                    val relative = tile.box.area.toDouble() * count / (1264 * 1680)
                    assertTrue("$count covers $min..$max actual=$relative", relative >= limits.minRatio - .00001 && relative <= limits.maxRatio + .00001)
                    assertTrue(tile.box.left >= 0 && tile.box.top >= 0 && tile.box.right <= 1264.01 && tile.box.bottom <= 1680.01)
                    tiles.filter { it.index > tile.index }.forEach { other ->
                        val overlap = max(0f, minOf(tile.box.right, other.box.right) - maxOf(tile.box.left, other.box.left)) * max(0f, minOf(tile.box.bottom, other.box.bottom) - maxOf(tile.box.top, other.box.top))
                        assertTrue(overlap < .2f)
                    }
                }
                assertEquals(tiles, CoverCollageLayout.arrange(aspects, 1264, 1680, limits))
            }
        }
    }
    @Test fun oneCoverUsesTheWholeCanvas() {
        assertEquals(listOf(CoverCollageLayout.Tile(0, CollageBox(0f, 0f, 1404f, 1872f))), CoverCollageLayout.arrange(listOf(.7f), 1404, 1872))
    }
    @Test fun manyCoversIncludingNarrowEnglishColumnsAreAllIncludedWithoutOverlap() {
        for (count in listOf(20, 100, 257)) {
            val ratios = List(count) { listOf(.08f, .3f, .7f, 2f, 7f)[it % 5] }
            val tiles = CoverCollageLayout.arrange(ratios, 1404, 1872)
            assertEquals((0 until count).toSet(), tiles.map { it.index }.toSet())
            assertEquals(count, tiles.size)
            assertEquals((1404 * 1872).toDouble(), tiles.sumOf { it.box.area.toDouble() }, 30.0)
            tiles.forEach { tile ->
                val a = tile.box
                assertTrue(a.left >= 0 && a.top >= 0 && a.right <= 1404.01 && a.bottom <= 1872.01)
                assertTrue(a.width >= 1 && a.height >= 1)
                val relativeArea = a.area / (1404f * 1872f) * count
                assertTrue("cover ${tile.index} is too small: $relativeArea", relativeArea >= .19f)
                assertTrue("cover ${tile.index} dominates: $relativeArea", relativeArea <= 4.01f)
                tiles.filter { it.index > tile.index }.forEach { other ->
                    val b = other.box
                    val overlap = max(0f, minOf(a.right, b.right) - maxOf(a.left, b.left)) * max(0f, minOf(a.bottom, b.bottom) - maxOf(a.top, b.top))
                    assertTrue("tiles ${tile.index}/${other.index} overlap", overlap < .2f)
                }
            }
            assertEquals(tiles, CoverCollageLayout.arrange(ratios, 1404, 1872))
        }
    }
}
