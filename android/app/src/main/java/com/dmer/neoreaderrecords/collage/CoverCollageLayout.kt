package com.dmer.neoreaderrecords.collage

import kotlin.math.abs
import kotlin.math.ln
import kotlin.math.max
import kotlin.random.Random

internal data class CollageBox(val left: Float, val top: Float, val right: Float, val bottom: Float) {
    val width get() = right - left
    val height get() = bottom - top
    val area get() = max(0f, width) * max(0f, height)
    fun union(other: CollageBox) = CollageBox(minOf(left, other.left), minOf(top, other.top), maxOf(right, other.right), maxOf(bottom, other.bottom))
    companion object { val FULL = CollageBox(0f, 0f, 1f, 1f) }
}

/** Deterministic slicing floorplan: every input gets exactly one tile, without stretching text. */
internal object CoverCollageLayout {
    data class Tile(val index: Int, val box: CollageBox)
    private data class Node(val ratio: Double, val index: Int = -1, val vertical: Boolean = false, val first: Node? = null, val second: Node? = null, val count: Int = 1)

    fun arrange(aspects: List<Float>, width: Int, height: Int): List<Tile> {
        require(width > 0 && height > 0)
        if (aspects.isEmpty()) return emptyList()
        require(aspects.all { it.isFinite() && it > 0 })
        if (aspects.size == 1) return listOf(Tile(0, CollageBox(0f, 0f, width.toFloat(), height.toFloat())))
        val random = Random(20261128)
        val leaves = aspects.mapIndexed { index, ratio -> Node(ratio.toDouble().coerceIn(.02, 50.0), index) }
        var best: List<Tile>? = null
        var bestScore = Double.POSITIVE_INFINITY
        fun walk(node: Node, box: CollageBox, out: MutableList<Tile>) {
            if (node.index >= 0) { out += Tile(node.index, box); return }
            val a = node.first!!; val b = node.second!!
            if (node.vertical) {
                val cut = box.left + box.width * (a.ratio / (a.ratio + b.ratio)).toFloat()
                walk(a, box.copy(right = cut), out); walk(b, box.copy(left = cut), out)
            } else {
                val cut = box.top + box.height * (b.ratio / (a.ratio + b.ratio)).toFloat()
                walk(a, box.copy(bottom = cut), out); walk(b, box.copy(top = cut), out)
            }
        }
        repeat((20000 / aspects.size).coerceIn(200, 2000)) {
            val pool = leaves.toMutableList()
            while (pool.size > 1) {
                val a = pool.removeAt(random.nextInt(pool.size))
                var partner = 0
                var vertical = false
                var pairScore = Double.POSITIVE_INFINITY
                // Pair groups at a similar per-book scale, instead of creating tiny random subtrees.
                repeat(minOf(pool.size * 2, 16)) {
                    val candidate = random.nextInt(pool.size)
                    val b = pool[candidate]
                    val sideBySide = random.nextBoolean()
                    val share = if (sideBySide) a.ratio / (a.ratio + b.ratio) else b.ratio / (a.ratio + b.ratio)
                    val score = abs(ln(share / (1 - share) * b.count / a.count)) + random.nextDouble() * .5
                    if (score < pairScore) { pairScore = score; partner = candidate; vertical = sideBySide }
                }
                val b = pool.removeAt(partner)
                val ratio = if (vertical) a.ratio + b.ratio else a.ratio * b.ratio / (a.ratio + b.ratio)
                pool += Node(ratio, vertical = vertical, first = a, second = b, count = a.count + b.count)
            }
            val root = pool.single()
            val distortion = abs(ln(root.ratio / (width.toDouble() / height)))
            if (distortion > 1) return@repeat
            val tiles = mutableListOf<Tile>()
            walk(root, CollageBox(0f, 0f, width.toFloat(), height.toFloat()), tiles)
            val relativeAreas = tiles.map { it.box.area / (width.toDouble() * height) * aspects.size }
            if (tiles.any { it.box.width < 1 || it.box.height < 1 } || relativeAreas.any { it < .2 || it > 4 }) return@repeat
            val score = distortion * 6 + relativeAreas.sumOf { ln(it) * ln(it) } / aspects.size * 4
            if (score < bestScore) { bestScore = score; best = tiles }
        }
        return best ?: run {
            val columns = kotlin.math.ceil(kotlin.math.sqrt(aspects.size * width.toDouble() / height)).toInt().coerceAtLeast(1)
            val rows = (aspects.size + columns - 1) / columns
            var index = 0
            (0 until rows).flatMap { row ->
                val count = aspects.size / rows + if (row < aspects.size % rows) 1 else 0
                (0 until count).map { col ->
                    Tile(index++, CollageBox(col * width.toFloat() / count, row * height.toFloat() / rows, (col + 1) * width.toFloat() / count, (row + 1) * height.toFloat() / rows))
                }
            }
        }
    }
}
