package com.dmer.neoreaderrecords.collage

import org.junit.Assert.*
import org.junit.Test
import kotlin.math.max

class CoverCollageLayoutTest {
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
