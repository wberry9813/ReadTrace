package com.dmer.neoreaderrecords.collage

import java.text.Normalizer
import java.util.Locale
import kotlin.math.ln
import kotlin.math.max
import kotlin.math.sqrt

/** Geometry and title selection are independent of ML Kit, so multilingual regressions are testable. */
internal object CoverTitleLocator {
    data class Line(val text: String, val box: CollageBox, val model: Int, val rotation: Int)
    data class Result(val box: CollageBox, val cropped: Boolean)
    private data class Node(val raw: String, val text: String, val box: CollageBox, val glyph: Float, val model: Int)
    private data class Candidate(val nodes: List<Node>, val box: CollageBox, val glyph: Float, val coverage: Float, val score: Double, val foreign: Boolean)
    private val excluded = listOf("collector", "edition", "isbn", "shonenmagazine", "koxmoe", "kmoexyz", "起点中文网", "起点读书", "全球销量", "全球銷量", "出版社", "publisher", "copyright", "volume", "中文出版", "正式授權", "正式授权", "繁體中文", "繁体中文")
    private val domain = Regex("""(?i)(?:https?://|www\.|[a-z0-9-]+\s*\.\s*(?:com|net|org|cn|xyz|moe|io|cc)\b)""")
    private fun normalize(text: String) = Normalizer.normalize(text, Normalizer.Form.NFKC).lowercase(Locale.ROOT).filter { it.isLetterOrDigit() }
    private fun authorNames(author: String?, key: String): List<String> = Normalizer.normalize(author.orEmpty(), Normalizer.Form.NFKC)
        .replace(Regex("""[\[\]【】（）()]"""), "/")
        .split(Regex("[,，、;；/]"))
        .map(::normalize).filter { it.length >= 2 && it !in key }.distinct()
    private fun foldName(text: String): String = Normalizer.normalize(text, Normalizer.Form.NFD)
        .filter { Character.getType(it) != Character.NON_SPACING_MARK.toInt() }
        .map { if (it in '\u30a1'..'\u30f6') (it.code - 0x60).toChar() else it }.joinToString("")
    private fun authorMatches(author: String, text: String): Boolean {
        val name = foldName(author)
        val recognized = foldName(text)
        if (recognized.length >= 2 && (name in recognized || recognized in name)) return true
        // A Han name may be followed by kana in metadata and romaji on the cover.
        val authorHan = author.filter { it in '\u3400'..'\u9fff' }
        val textHan = text.filter { it in '\u3400'..'\u9fff' }
        if (authorHan.length >= 3 && textHan.length in 2..(authorHan.length + 1) &&
            (textHan.startsWith(authorHan.take(2)) || (textHan.length == 2 && textHan in authorHan))) return true
        // Real OCR drops leading characters and confuses voiced kana; require substantial overlap on both sides.
        if (name.length !in 3..80 || recognized.length !in 3..80 || kotlin.math.abs(name.length - recognized.length) > 3) return false
        val shared = lcs(name, recognized)
        return shared >= 3 && shared.toFloat() / recognized.length >= .75f && shared.toFloat() / name.length >= .6f
    }
    private fun kana(text: String) = text.count { it in '\u3040'..'\u30ff' } >= 2
    private fun latin(text: String) = text.count { it in 'a'..'z' }.toFloat() / text.length.coerceAtLeast(1) > .6f
    private fun lcs(a: String, b: String): Int {
        var previous = IntArray(b.length + 1)
        a.forEach { ca ->
            val next = IntArray(b.length + 1)
            b.forEachIndexed { j, cb -> next[j + 1] = if (ca == cb) previous[j] + 1 else max(previous[j + 1], next[j]) }
            previous = next
        }
        return previous.last()
    }
    private fun coverage(key: String, text: String) = lcs(key, text).toFloat() / key.length.coerceAtLeast(1)
    private fun overlap(a: CollageBox, b: CollageBox, vertical: Boolean) = if (vertical) max(0f, minOf(a.bottom, b.bottom) - maxOf(a.top, b.top)) else max(0f, minOf(a.right, b.right) - maxOf(a.left, b.left))
    private fun gap(a: CollageBox, b: CollageBox, vertical: Boolean) = if (vertical) max(0f, maxOf(a.top, b.top) - minOf(a.bottom, b.bottom)) else max(0f, maxOf(a.left, b.left) - minOf(a.right, b.right))
    private fun combined(nodes: List<Node>) = nodes.map { it.box }.reduce(CollageBox::union)

    fun find(title: String, author: String?, width: Int, height: Int, input: List<Line>): Result {
        require(width > 0 && height > 0)
        val key = normalize(title.replace(Regex("^【[^】]*】"), "").split(Regex("""[_：:（(【]|\s[-－]\s""")).first())
        val authors = authorNames(author, key)
        val authorRegions = input.filter { line ->
            val text = normalize(line.text)
            text.length in 2..200 && line.box.width > 0 && line.box.height > 0 && coverage(key, text) < .5f && authors.any { authorMatches(it, text) }
        }.map { it.box }
        val candidates = mutableListOf<Candidate>()
        val all = mutableListOf<Node>()
        val editions = mutableListOf<Node>()
        input.groupBy { it.model to it.rotation }.values.forEach { lines ->
            val nodes = lines.mapNotNull { line ->
                val text = normalize(line.text)
                if (text.isEmpty() || text.length > 200 || line.box.width <= 0 || line.box.height <= 0) return@mapNotNull null
                val glyph = sqrt(line.box.area / text.length) * if (latin(text)) 1.4f else 1f
                val node = Node(line.text, text, line.box, glyph, line.model)
                if (text.length >= 6 && ("collector" in text || "edition" in text)) editions += node
                if (text.all(Char::isDigit) && text.length <= 3 && text != key) return@mapNotNull null
                if (excluded.any { it in text } || domain.containsMatchIn(line.text) || Regex("^(?:kox|kmoe)[a-z]{0,6}$").matches(text)) return@mapNotNull null
                if (line.box.top > height * .8 && Regex("(?:kox|kmoe|koxpage|kos).*").matches(text)) return@mapNotNull null
                val cov = coverage(key, text)
                if (text.last() in listOf('著', '編', '编') && cov < .6) return@mapNotNull null
                if (listOf("原作", "漫画", "漫畫", "编著", "編著", "著者", "作者").any(text::startsWith)) return@mapNotNull null
                if (cov < .5 && (authors.any { authorMatches(it, text) } || authorRegions.any { region ->
                        overlap(line.box, region, false) * overlap(line.box, region, true) / line.box.area.coerceAtLeast(1f) >= .55f
                    })) return@mapNotNull null
                if ('《' in line.text && '》' in line.text && line.box.top > height * .72) return@mapNotNull null
                if (text.length == 1 && !(text in key && glyph / maxOf(width, height) > .045)) return@mapNotNull null
                node
            }
            all += nodes
            nodes.forEach { seed ->
                val members = mutableListOf(seed)
                repeat(4) {
                    val box = combined(members)
                    val glyph = members.map { it.glyph }.average().toFloat()
                    val orders = listOf(members, members.sortedWith(compareBy<Node> { it.box.top }.thenBy { it.box.left }), members.sortedWith(compareBy<Node> { it.box.left }.thenBy { it.box.top }), members.sortedWith(compareByDescending<Node> { it.box.left }.thenBy { it.box.top }))
                    val text = orders.map { order -> order.joinToString("") { it.text } }.maxBy { lcs(key, it) }
                    val cov = coverage(key, text)
                    val foreign = kana(members.joinToString("") { it.raw }) || (latin(text) && text.length >= 6 && glyph / minOf(width, height) >= .065)
                    val relative = glyph / maxOf(width, height)
                    if (cov >= .55 || (foreign && relative >= .025) || relative >= .10) {
                        val thin = minOf(box.width / width, box.height / height)
                        val score = 2.4 * ln(max(.005, relative.toDouble())) + .8 * cov - .25 * (members.size - 1) - (if (thin < .05) 1.3 else 0.0) - (if (text.length <= 2 && text != key) .8 else 0.0)
                        candidates += Candidate(members.toList(), box, glyph, cov, score, foreign)
                    }
                    if (members.size >= 3) return@repeat
                    val next = nodes.filter { it !in members && it.glyph / glyph in .45f..2.2f }.mapNotNull { node ->
                        val near = members.minOf { (gap(node.box, it.box, false) + gap(node.box, it.box, true)) / glyph }
                        if (near > 2) return@mapNotNull null
                        val sameKey = node.text.any { it in key } && text.any { it in key }
                        val sameForeign = (kana(members.joinToString("") { it.raw }) && kana(node.raw)) || (latin(text) && latin(node.text))
                        if (!sameKey && !sameForeign) return@mapNotNull null
                        val growth = (box.union(node.box).area - box.area) / (width.toFloat() * height)
                        node to -(near + growth * 3)
                    }.maxByOrNull { it.second }?.first
                    if (next != null) members += next
                }
            }
        }
        val safe = candidates.filter { candidate ->
            candidate.coverage >= .55 || candidate.foreign || candidates.any { other ->
                other.nodes.first().model != candidate.nodes.first().model && kana(other.nodes.joinToString("") { it.raw }) &&
                    overlap(candidate.box, other.box, false) * overlap(candidate.box, other.box, true) / minOf(candidate.box.area, other.box.area).coerceAtLeast(1f) > .6
            }
        }
        val best = safe.maxByOrNull { it.score } ?: return Result(CollageBox.FULL, false)
        if (best.coverage < .55f && safe.any { other ->
                val intersection = overlap(best.box, other.box, false) * overlap(best.box, other.box, true)
                val verticalContinuation = best.box.height > best.box.width * 2.5 && other.box.height > other.box.width * 2.5 &&
                    overlap(best.box, other.box, false) / minOf(best.box.width, other.box.width).coerceAtLeast(1f) >= .55 &&
                    gap(best.box, other.box, true) <= maxOf(best.glyph, other.glyph) * 1.4
                other.coverage < .55f && best.score - other.score < .8 && other.glyph / best.glyph in .7f..1.4f &&
                    intersection / minOf(best.box.area, other.box.area).coerceAtLeast(1f) < .1 && !verticalContinuation
            }) return Result(CollageBox.FULL, false)
        var box = best.box
        val glyph = best.glyph
        candidates.filter { other ->
            val intersection = overlap(box, other.box, false) * overlap(box, other.box, true)
            other.nodes.first().model != best.nodes.first().model && intersection / (box.area + other.box.area - intersection).coerceAtLeast(1f) > .55 && other.box.area < box.area * 2
        }.forEach { box = box.union(it.box) }
        if (best.coverage in .55f..<.98f) {
            val retained = best.nodes.toMutableList()
            fun matched(nodes: List<Node>): Int = listOf(nodes, nodes.sortedWith(compareBy<Node> { it.box.top }.thenBy { it.box.left }), nodes.sortedWith(compareBy<Node> { it.box.left }.thenBy { it.box.top }))
                .maxOf { order -> lcs(key, order.joinToString("") { it.text }) }
            repeat(3) {
                val previous = matched(retained)
                all.filter { node ->
                    val shared = lcs(key, node.text)
                    val aligned = overlap(box, node.box, false) / minOf(box.width, node.box.width).coerceAtLeast(1f) >= .35 ||
                        overlap(box, node.box, true) / minOf(box.height, node.box.height).coerceAtLeast(1f) >= .35
                    node !in retained && node.glyph / glyph in .35f..1.8f && shared >= 2 && shared.toFloat() / node.text.length >= .5 &&
                        aligned && (gap(box, node.box, false) + gap(box, node.box, true)) <= glyph * 1.6 && matched(retained + node) > previous
                }.maxByOrNull { matched(retained + it) }?.let { retained += it; box = box.union(it.box) }
            }
        }
        if (box.height / box.width > 2.5) repeat(3) {
            all.filter { node ->
                overlap(box, node.box, false) / minOf(box.width, node.box.width).coerceAtLeast(1f) >= .55 &&
                    node.glyph / glyph in .5f..1.8f && gap(box, node.box, true) <= glyph * 1.4
            }.forEach { box = box.union(it.box) }
        }
        val vertical = box.height > box.width * 2.5
        val horizontal = box.width > box.height * 2.5
        val companions = editions.filter { node ->
            val parallel = if (vertical) node.box.height > node.box.width * 2.5 else horizontal && node.box.width > node.box.height * 2.5
            val length = if (vertical) maxOf(box.height, node.box.height) else maxOf(box.width, node.box.width)
            parallel && node.glyph / glyph in .6f..1.6f && overlap(box, node.box, vertical) / length >= .65 && gap(box, node.box, !vertical) <= maxOf(glyph, node.glyph) * .65
        }
        companions.forEach { box = box.union(it.box) }
        val extra = if (best.coverage in .55f..<.9f && !kana(best.nodes.joinToString("") { it.raw })) .8f else .42f
        val px = if (companions.isNotEmpty()) { if (vertical) glyph * .18f else 0f } else max(glyph * extra, box.width * .035f)
        val py = if (companions.isNotEmpty()) { if (vertical) 0f else glyph * .18f } else max(glyph * extra, box.height * .035f)
        val normalized = CollageBox(((box.left - px) / width).coerceIn(0f, 1f), ((box.top - py) / height).coerceIn(0f, 1f), ((box.right + px) / width).coerceIn(0f, 1f), ((box.bottom + py) / height).coerceIn(0f, 1f))
        return if (normalized.width > 0 && normalized.height > 0) Result(normalized, true) else Result(CollageBox.FULL, false)
    }
}
