package de.westnordost.streetcomplete.osm.opening_hours.sign

import de.westnordost.streetcomplete.util.ocr.RecognizedText
import kotlin.math.abs
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min

/** From pieces of text somewhere in the photo to rows of text, from top to bottom.
 *
 *  Text recognition usually returns the days and the times in a table separately, so which time is for
 *  which day depends solely on the position. Signs are usually photographed at a slight angle. */
fun List<RecognizedText>.toSignRows(vocabulary: Vocabulary): List<SignRow> {
    val boxes = filter { it.text.isNotBlank() && it.quad.size == 4 }.map { Box(it) }
    if (boxes.isEmpty()) return emptyList()
    val direction = TextDirection.of(boxes)

    val rows = formRows(boxes, direction)
        .map { row -> row to row.map { direction.level(it) }.average() }
        .sortedBy { it.second }

    val uncertain = findUncertainBoxes(rows, direction)
    val signRows = rows.map { (row, _) ->
        SignRow(row.map { box ->
            val center = direction.horizontal(box)
            SignCell(
                text = box.text.text,
                left = center - box.width / 2,
                right = center + box.width / 2,
                isUncertain = box.text.confidence < MIN_CONFIDENCE,
                isMisplaced = box in uncertain
            )
        })
    }
    return SignColumns(vocabulary).arrange(signRows)
}

/** If the recognition is less confident than this, something relevant may have been misread */
private const val MIN_CONFIDENCE = 0.8f

private class Box(val text: RecognizedText) {
    val x: Float = text.quad.map { it.x }.average().toFloat()
    val y: Float = text.quad.map { it.y }.average().toFloat()
    val width: Float
    val height: Float
    /** slope of the text line */
    val slope: Float
    /** by how much the left edge is slanted */
    val slant: Float

    init {
        val (topLeft, topRight, _, bottomLeft) = text.quad
        width = hypot(topRight.x - topLeft.x, topRight.y - topLeft.y)
        height = max(hypot(bottomLeft.x - topLeft.x, bottomLeft.y - topLeft.y), 1f)
        val dx = topRight.x - topLeft.x
        slope = if (dx > 0) (topRight.y - topLeft.y) / dx else Float.NaN
        val dy = bottomLeft.y - topLeft.y
        slant = if (dy > 0) (bottomLeft.x - topLeft.x) / dy else 0f
    }
}

/** The direction in which the text runs. Because of the perspective, it is not the same everywhere in
 *  the photo: slope(x, y) = a + b * x + c * y + d * x * y (lines that are parallel in reality meet in a
 *  vanishing point), estimated from the direction of all text lines */
private class TextDirection(
    private val coefficients: DoubleArray,
    private val centerX: Double, private val centerY: Double, private val scale: Double,
    private val slant: Float
) {
    fun slopeAt(x: Float, y: Float): Double =
        terms((x - centerX) / scale, (y - centerY) / scale).dot(coefficients)

    /** vertical position if the photo was taken straight on */
    fun level(box: Box): Double =
        box.y - slopeAt(((box.x + centerX) / 2).toFloat(), box.y) * (box.x - centerX)

    /** horizontal position if the photo was taken straight on */
    fun horizontal(box: Box): Float =
        box.x - slant * (box.y - centerY.toFloat())

    companion object {
        private fun terms(x: Double, y: Double) = doubleArrayOf(1.0, x, y, x * y)

        private fun DoubleArray.dot(other: DoubleArray): Double = indices.sumOf { this[it] * other[it] }

        /** ridge regression that ignores outliers */
        fun of(boxes: List<Box>): TextDirection {
            val slant = boxes.map { it.slant }.sorted().let { it[it.size / 2] }
            // short texts don't have a reliable direction
            val usable = boxes.filter { it.width > 2 * it.height && !it.slope.isNaN() && abs(it.slope) < 0.7f }
            val weights = usable.map { (it.width / it.height).toDouble().let { ratio -> ratio * ratio } }
            val centerX = (usable.ifEmpty { boxes }).map { it.x.toDouble() }.average()
            val centerY = (usable.ifEmpty { boxes }).map { it.y.toDouble() }.average()
            if (usable.size < 3) {
                val sum = weights.sum()
                val slope = if (sum > 0) usable.indices.sumOf { usable[it].slope * weights[it] } / sum else 0.0
                return TextDirection(doubleArrayOf(slope, 0.0, 0.0, 0.0), centerX, centerY, 1.0, slant)
            }
            val scale = maxOf(
                usable.maxOf { it.x } - usable.minOf { it.x },
                usable.maxOf { it.y } - usable.minOf { it.y },
                1f
            ).toDouble()
            val points = usable.map { terms((it.x - centerX) / scale, (it.y - centerY) / scale) }
            val totalWeight = weights.sum()
            var currentWeights = weights.map { it / totalWeight }
            var result = DoubleArray(4)
            repeat(5) {
                val matrix = Array(4) { DoubleArray(5) }
                for (i in usable.indices) {
                    for (row in 0..3) {
                        for (col in 0..3) matrix[row][col] += currentWeights[i] * points[i][row] * points[i][col]
                        matrix[row][4] += currentWeights[i] * points[i][row] * usable[i].slope
                    }
                }
                for (row in 1..3) matrix[row][row] += RIDGE
                result = solve(matrix)
                currentWeights = usable.indices.map { i ->
                    val error = abs(points[i].dot(result) - usable[i].slope) / 0.02
                    weights[i] / totalWeight / (1 + error * error)
                }
            }
            return TextDirection(result, centerX, centerY, scale, slant)
        }

        /** Keeps the direction the same everywhere unless there is evidence that it isn't */
        private const val RIDGE = 0.001

        /** Gaussian elimination */
        private fun solve(m: Array<DoubleArray>): DoubleArray {
            for (i in 0..3) {
                val pivot = (i..3).maxBy { abs(m[it][i]) }
                val swap = m[i]
                m[i] = m[pivot]
                m[pivot] = swap
                if (abs(m[i][i]) < 1e-12) return DoubleArray(4)
                for (row in 0..3) {
                    if (row == i) continue
                    val factor = m[row][i] / m[i][i]
                    for (col in i..4) m[row][col] -= factor * m[i][col]
                }
            }
            return DoubleArray(4) { m[it][4] / m[it][it] }
        }
    }
}

/** by how much b is lower than the row on which a is */
private fun TextDirection.offset(a: Box, b: Box): Float =
    ((b.y - a.y) - slopeAt((a.x + b.x) / 2, (a.y + b.y) / 2) * (b.x - a.x)).toFloat()

/** Join texts which are next to each other on the same level, the closest first. */
private fun formRows(boxes: List<Box>, direction: TextDirection): List<List<Box>> {
    class Pair(val a: Int, val b: Int, val cost: Float)

    val pairs = ArrayList<Pair>()
    for (i in boxes.indices) for (j in i + 1 until boxes.size) {
        val a = boxes[i]
        val b = boxes[j]
        val offset = abs(direction.offset(a, b))
        val height = min(a.height, b.height)
        val gap = abs(b.x - a.x) - (a.width + b.width) / 2
        if (offset < 0.6f * height && gap > -0.3f * min(a.width, b.width) && max(a.height, b.height) < 2.2f * height) {
            pairs.add(Pair(i, j, offset / height + 0.1f * gap / maxOf(a.width, b.width, 1f)))
        }
    }
    val rowOf = Array(boxes.size) { mutableListOf(it) }
    for (pair in pairs.sortedBy { it.cost }) {
        val row = rowOf[pair.a]
        val other = rowOf[pair.b]
        if (row === other) continue
        // never put two texts that are above each other into one row
        val isAboveEachOther = row.any { p ->
            other.any { q -> abs(boxes[p].x - boxes[q].x) < 0.5f * min(boxes[p].width, boxes[q].width) }
        }
        if (isAboveEachOther) continue
        row.addAll(other)
        for (index in other) rowOf[index] = row
    }
    return rowOf.distinctBy { it.first() }.map { row -> row.map { boxes[it] }.sortedBy { direction.horizontal(it) } }
}

/** Find texts that would fit almost as well into another row */
private fun findUncertainBoxes(rows: List<kotlin.Pair<List<Box>, Double>>, direction: TextDirection): Set<Box> {
    val result = HashSet<Box>()
    for ((i, rowAndLevel) in rows.withIndex()) {
        val row = rowAndLevel.first
        if (row.size < 2) continue
        for (box in row) {
            val own = row.filter { it !== box }.minOf { abs(direction.offset(box, it)) } / box.height
            if (own < 0.3f) continue
            val others = listOfNotNull(rows.getOrNull(i - 1)?.first, rows.getOrNull(i + 1)?.first).flatten()
                .filter { abs(it.x - box.x) > (it.width + box.width) / 2 }
            val other = others.minOfOrNull { abs(direction.offset(box, it)) }?.div(box.height) ?: continue
            if (other < 2 * own) result.add(box)
        }
    }
    return result
}

/** Rearranges tables that can't be read row by row */
private class SignColumns(vocabulary: Vocabulary) {
    private val tokenizer = Tokenizer(vocabulary)

    private enum class Content { Days, Times, DaysAndTimes, Connector, Text }

    private val contents = HashMap<String, Content>()

    private fun contentOf(cell: SignCell): Content = contents.getOrPut(cell.text) {
        val tokens = tokenizer.tokenize(listOf(SignRow(listOf(cell))))
        val phrases = PhraseParser(tokens).parse()
        val hasDays = phrases.any { it is DaysPhrase }
        val hasTimes = phrases.any { phrase ->
            phrase is TimesPhrase && phrase.times.any { !it.isPoint } || phrase is TermPhrase && phrase.kind == TermKind.Closed
        }
        val hasWords = phrases.any { it is OtherPhrase && it.token is WordToken }
        val lastToken = tokens.lastOrNull { it !is RowBreak }
        val firstToken = tokens.firstOrNull()
        when {
            hasDays && hasTimes -> Content.DaysAndTimes
            hasDays && !hasWords && !lastToken.isConnector() && !firstToken.isConnector() -> Content.Days
            hasTimes && !hasWords -> Content.Times
            lastToken.isConnector() -> Content.Connector
            else -> Content.Text
        }
    }

    private fun Token?.isConnector(): Boolean =
        this is SymbolToken && char in "-,/&+" || this is TermToken && (kind == TermKind.And || kind == TermKind.Until)

    fun arrange(rows: List<SignRow>): List<SignRow> {
        val columns = split(rows)
        return columns.flatMapIndexed { i, column -> transpose(column).map { it.copy(column = i) } }
    }

    /** Split where two tables are next to each other, that is, both sides have days and times */
    private fun split(rows: List<SignRow>): List<List<SignRow>> {
        val withContent = rows.indices.filter { i -> rows[i].cells.any { contentOf(it) != Content.Text } }
        if (withContent.isEmpty()) return listOf(rows)
        val table = rows.subList(withContent.first(), withContent.last() + 1)

        val edges = table.flatMap { row -> row.cells.map { it.left } }.sorted().distinct()
        val gap = edges.firstOrNull { edge ->
            val x = edge - 1f
            table.all { row -> row.cells.none { it.left < x && it.right > x } } &&
                table.map { it.leftOf(x) }.isTable() && table.map { it.rightOf(x) }.isTable()
        }?.minus(1f) ?: return listOf(rows)

        fun part(select: SignRow.(Float) -> SignRow): List<SignRow> = rows.mapNotNull { row ->
            val isAcross = row.cells.any { it.left < gap && it.right > gap }
            (if (isAcross) row else row.select(gap)).takeIf { it.cells.isNotEmpty() }
        }
        return listOf(part { leftOf(it) }) + split(part { rightOf(it) })
    }

    private fun SignRow.leftOf(x: Float) = copy(cells = cells.filter { (it.left + it.right) / 2 < x })
    private fun SignRow.rightOf(x: Float) = copy(cells = cells.filter { (it.left + it.right) / 2 >= x })

    private fun List<SignRow>.isTable(): Boolean =
        count { row ->
            val contents = row.cells.map { contentOf(it) }
            Content.DaysAndTimes in contents || Content.Days in contents && Content.Times in contents
        } >= 2

    /** Turn around tables in which the days are the columns. If there is any other text in it, e.g.
     *  "Kitchen" in front of the times, it is not certain what applies to what. */
    private fun transpose(rows: List<SignRow>): List<SignRow> {
        val result = ArrayList<SignRow>()
        var i = 0
        while (i < rows.size) {
            val days = rows[i].cells.filter { contentOf(it) == Content.Days }
            val others = rows[i].cells.size - days.size
            var end = i + 1
            while (end < rows.size && rows[end].cells.count { contentOf(it) == Content.Times } >= rows[end].cells.size - 1 &&
                rows[end].cells.any { contentOf(it) == Content.Times }) end++
            val times = rows.subList(i + 1, end).map { row -> row.cells.filter { contentOf(it) == Content.Times } }
            val table = rows.subList(i, end)
            val isTransposed = days.size >= 2 && others <= 1 && times.any { it.size >= 2 }
            val hasOtherText = others > 0 || table.drop(1).any { row -> row.cells.any { contentOf(it) != Content.Times } }
            if (isTransposed && hasOtherText) {
                result.addAll(table.map { row -> row.copy(cells = row.cells.map { it.copy(isMisplaced = true) }) })
                i = end
            } else if (isTransposed) {
                val columns = days.map { mutableListOf(it) }
                val spacing = days.zipWithNext { a, b -> b.center - a.center }.min()
                for (cell in times.flatten()) {
                    val index = days.indices.minBy { abs(days[it].center - cell.center) }
                    val isFar = abs(days[index].center - cell.center) > 0.4f * spacing
                    columns[index].add(cell.copy(isMisplaced = cell.isMisplaced || isFar))
                }
                result.addAll(columns.map { SignRow(it) })
                i = end
            } else {
                result.add(rows[i])
                i++
            }
        }
        return result
    }

    private val SignCell.center: Float get() = (left + right) / 2
}
