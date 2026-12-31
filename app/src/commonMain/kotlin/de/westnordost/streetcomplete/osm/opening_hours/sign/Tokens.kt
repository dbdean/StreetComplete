package de.westnordost.streetcomplete.osm.opening_hours.sign

/** A row of text on the sign, consisting of one or more pieces of text next to each other */
data class SignRow(val cells: List<SignCell>, val column: Int = 0) {
    val text: String get() = cells.joinToString(" ") { it.text }
}

/** A piece of text on the sign.
 *
 *  @param left horizontal position of the left edge, only relevant in relation to other cells
 *  @param right horizontal position of the right edge
 *  @param isUncertain whether it is not certain that this has been read correctly
 *  @param isMisplaced whether it is not certain that this belongs to this row */
data class SignCell(
    val text: String,
    val left: Float = 0f,
    val right: Float = 0f,
    val isUncertain: Boolean = false,
    val isMisplaced: Boolean = false
)

internal sealed interface Token {
    /** index of the row */
    val row: Int
}

internal data class TermToken(override val row: Int, val term: Term, val isCapitalized: Boolean) : Token {
    val kind: TermKind get() = term.kind
}

/** An unknown word */
internal data class WordToken(override val row: Int, val text: String) : Token

/** Something that is certainly meant to be a time
 *
 *  @param minutes minutes since midnight or null if it is not valid, like 25:00
 *  @param hasMinutes whether the minutes were given, e.g. true for "9:00", false for "9 Uhr"
 *  @param isPm true for pm, false for am, null if neither
 *  @param isExplicit whether it can't be anything else, e.g. "9:00" or "9 Uhr" while "9.30" may be a price
 *  @param isPadded whether an hour smaller than 10 was written with leading zero, null if n/a
 *  @param isSuspect whether some of it has probably not been read correctly, e.g. "O8:00" */
internal data class TimeToken(
    override val row: Int,
    val minutes: Int?,
    val hasMinutes: Boolean,
    val isPm: Boolean? = null,
    val isExplicit: Boolean = true,
    val isPadded: Boolean? = null,
    val isSuspect: Boolean = false,
    val isUnusual: Boolean = false,
) : Token

/** A number that may be a time, depending on the context */
internal data class NumberToken(override val row: Int, val digits: String, val isOrdinal: Boolean = false) : Token

/** A date or year */
internal data class DateToken(override val row: Int, val year: Int?, val month: Int?, val day: Int?) : Token

internal data class SymbolToken(override val row: Int, val char: Char) : Token

/** Open 24 hours or, if [isDaily], 24/7 */
internal data class AlwaysToken(override val row: Int, val isDaily: Boolean) : Token

/** Something that contains digits but is certainly not a time: a phone number, price, ... */
internal data class OtherNumberToken(override val row: Int) : Token

internal data class CellBreak(override val row: Int) : Token
internal data class RowBreak(override val row: Int) : Token

/** Whether an hour smaller than 10 is written with leading zero, null if n/a */
internal fun isPadded(hour: String): Boolean? = when {
    hour.toInt() > 9 -> null
    // 00:00 is also common if it is usually written 9:00
    hour.toInt() == 0 && hour.length == 2 -> null
    else -> hour.length == 2
}

/** Split the text on the sign into the parts that are relevant for the interpretation. */
internal class Tokenizer(private val vocabulary: Vocabulary) {

    fun tokenize(rows: List<SignRow>): List<Token> {
        val tokens = ArrayList<Token>()
        for ((i, row) in rows.withIndex()) {
            for ((j, cell) in row.cells.withIndex()) {
                if (j > 0) tokens.add(CellBreak(i))
                tokenize(normalize(cell.text), i, tokens)
            }
            tokens.add(RowBreak(i))
        }
        return tokens.withTerms().withoutOtherNumbers().withDates()
    }

    private sealed interface Raw : Token
    private data class RawWord(override val row: Int, val text: String) : Raw

    //region characters to raw tokens

    private fun tokenize(text: String, row: Int, tokens: MutableList<Token>) {
        var i = 0
        while (i < text.length) {
            val c = text[i]
            val match = if (c.isDigit() || c in "+(€$£OolI|") matchNumber(text, i, row) else null
            when {
                match != null -> {
                    match.first?.let { tokens.add(it) }
                    i = match.second
                }
                c == CELL_SEPARATOR -> {
                    tokens.add(CellBreak(row))
                    i++
                }
                c.isLetterOrDigit() -> {
                    var end = i + 1
                    while (end < text.length && text[end].isLetterOrDigit()) end++
                    tokens.add(RawWord(row, text.substring(i, end)))
                    i = end
                }
                c in "-,/&+;:()=" -> {
                    tokens.add(SymbolToken(row, c))
                    i++
                }
                else -> i++
            }
        }
    }

    private fun matchNumber(text: String, index: Int, row: Int): Pair<Token?, Int>? {
        val isInWord = index > 0 && text[index - 1].isLetterOrDigit()
        if (isInWord) return null

        fun Regex.at(): MatchResult? = matchAt(text, index)

        alwaysRegex.at()?.let { return AlwaysToken(row, isDaily = true) to it.range.last + 1 }
        always24Regex.at()?.let {
            // "0 - 24 h" is the end of a time span
            val isEnd = text.substring(0, index).trimEnd().let { s -> s.endsWith('-') || s.endsWith("bis") || s.endsWith("to") }
            if (!isEnd) return AlwaysToken(row, isDaily = false) to it.range.last + 1
        }
        compactRangeRegex.at()?.let { m ->
            // only consume the first one
            return NumberToken(row, m.groupValues[1]) to index + 4
        }
        priceRegex.at()?.let { return OtherNumberToken(row) to it.range.last + 1 }
        phoneRegex.at()?.let { m ->
            if (m.value.count { it.isDigit() } >= 7 && timeStartRegex.matchAt(text, index) == null) {
                return OtherNumberToken(row) to m.range.last + 1
            }
        }
        dateRegex.at()?.let { m ->
            val (day, month, longYear, shortYear) = m.destructured
            val year = longYear.ifEmpty { shortYear }
            val isValid = day.toInt() in 1..31 && month.toInt() in 1..12
            // "8.30-12.10." at the end of a sentence
            val isEndOfTimeSpan = year.isEmpty() && month.length == 2 && timeBeforeRegex.containsMatchIn(text.substring(0, index))
            if (isValid && !isEndOfTimeSpan) {
                val y = year.toIntOrNull()?.let { if (it < 100) it + 2000 else it }
                return DateToken(row, y, month.toInt(), day.toInt()) to m.range.last + 1
            }
        }
        ordinalRegex.at()?.let { return RawWord(row, it.value) to it.range.last + 1 }
        timeRegex.at()?.let { m ->
            val (hour, colon, otherSeparator, minute, suffix) = m.destructured
            val separator = colon.ifEmpty { otherSeparator }
            val isPm = suffix.toIsPm()
            val hasSuffix = suffix.isNotBlank()
            return TimeToken(
                row = row,
                minutes = toMinutes(hour, minute),
                hasMinutes = true,
                isPm = isPm,
                isExplicit = separator == ":" || hasSuffix,
                isPadded = isPadded(hour),
                isSuspect = separator == ";" || separator == "·"
            ) to m.range.last + 1
        }
        unusualTimeRegex.at()?.let { m ->
            val (hour, separator, minute) = m.destructured
            // a hyphen or comma instead of a colon, but only if used on both sides of a time span
            val end = m.range.last + 1
            val isStart = Regex("\\s*(?:-|bis)\\s*\\d{1,2}$separator(?:00|15|30|45)(?!\\d)").matchAt(text, end) != null
            val isEnd = Regex("\\d$separator(?:00|15|30|45)\\s*(?:-|bis)\\s*$").containsMatchIn(text.substring(0, index))
            if (isStart || isEnd) {
                return TimeToken(row, toMinutes(hour, minute), hasMinutes = true, isUnusual = true) to end
            }
        }
        decimalRegex.at()?.let { return OtherNumberToken(row) to it.range.last + 1 }
        misreadTimeRegex.at()?.let { m ->
            if (m.value.any { it.isDigit() } && m.value.any { it.isLetter() || it == '|' }) {
                return TimeToken(row, null, hasMinutes = true, isSuspect = true) to m.range.last + 1
            }
        }
        if (!text[index].isDigit()) return null

        hourMinuteRegex.at()?.let { m ->
            val (hour, minute) = m.destructured
            return TimeToken(row, toMinutes(hour, minute), hasMinutes = true, isPadded = isPadded(hour)) to m.range.last + 1
        }
        hourRegex.at()?.let { m ->
            val (hour, suffix) = m.destructured
            return TimeToken(row, toMinutes(hour, "0"), hasMinutes = false, isPm = suffix.toIsPm(), isPadded = isPadded(hour)) to m.range.last + 1
        }
        compactTimeRegex.at()?.let { m ->
            val digits = m.groupValues[1]
            return TimeToken(row, toMinutes(digits.dropLast(2), digits.takeLast(2)), hasMinutes = true) to m.range.last + 1
        }
        numberRegex.at()?.let { m ->
            val (digits, dot) = m.destructured
            return NumberToken(row, digits, isOrdinal = dot.isNotEmpty()) to m.range.last + 1
        }
        otherNumberRegex.at()?.let { m ->
            return NumberToken(row, m.value.filter { it.isDigit() }.take(9)) to m.range.last + 1
        }
        return null
    }

    private fun toMinutes(hour: String, minute: String): Int? {
        val h = hour.toInt()
        val m = minute.toInt()
        return if (h in 0..23 && m in 0..59 || h == 24 && m == 0) h * 60 + m else null
    }

    private fun String.toIsPm(): Boolean? = when (trim().firstOrNull()?.lowercaseChar()) {
        'a' -> false
        'p' -> true
        else -> null
    }

    //endregion

    //region words to terms

    private fun List<Token>.withTerms(): List<Token> {
        val result = ArrayList<Token>(size)
        var i = 0
        while (i < size) {
            val token = get(i)
            if (token !is RawWord && !(token is NumberToken && getOrNull(i + 1) is RawWord)) {
                result.add(token)
                i++
                continue
            }
            // words that follow each other, "check-in" counts as two words
            val words = ArrayList<String>()
            val ends = ArrayList<Int>()
            var j = i
            while (j < size && words.size < 6) {
                val t = get(j)
                if (t is RawWord) {
                    words.add(Vocabulary.fold(t.text))
                    ends.add(j + 1)
                } else if (t is NumberToken && !t.isOrdinal) {
                    words.add(t.digits)
                    ends.add(j + 1)
                } else if (!(t is SymbolToken && t.char == '-' && getOrNull(j + 1) is RawWord)) {
                    break
                }
                j++
            }
            val found = vocabulary.find(words, 0)
            if (found != null) {
                val (term, count) = found
                result.add(TermToken(token.row, term, (token as? RawWord)?.text?.first()?.isUpperCase() == true))
                i = ends[count - 1]
            } else if (token is NumberToken) {
                result.add(token)
                i++
            } else {
                result.add(WordToken(token.row, words[0]))
                i++
            }
        }
        return result
    }

    //endregion

    //region numbers and dates

    /** Sort out numbers with units, telephone numbers and house numbers */
    private fun List<Token>.withoutOtherNumbers(): List<Token> {
        val result = toMutableList()
        fun isNumber(i: Int) = result.getOrNull(i) is NumberToken || (result.getOrNull(i) as? TimeToken)?.isExplicit == false
        fun discard(i: Int) { result[i] = OtherNumberToken(result[i].row) }

        var phoneRow = -1
        for (i in result.indices) {
            val token = result[i]
            if (token is TermToken && token.kind == TermKind.Phone) phoneRow = token.row
            if (token is TermToken && token.kind == TermKind.Unit) {
                var j = i - 1
                while (result.getOrNull(j) is CellBreak) j--
                if (isNumber(j)) {
                    discard(j)
                    if ((result.getOrNull(j - 1) as? SymbolToken)?.char == '-' && isNumber(j - 2)) discard(j - 2)
                }
            }
            if (token is TermToken && token.kind == TermKind.Address || token is WordToken && isStreet(token.text)) {
                if (isNumber(i + 1)) discard(i + 1)
            }
            if (token.row == phoneRow && token is NumberToken) discard(i)
        }
        return result
    }

    private fun isStreet(word: String) =
        word.length > 6 && streetSuffixes.any { word.endsWith(it) }

    private fun List<Token>.withDates(): List<Token> {
        val result = ArrayList<Token>(size)
        var i = 0
        while (i < size) {
            val token = get(i)
            val next = getOrNull(i + 1)
            val month = ((next as? TermToken)?.takeIf { it.kind == TermKind.Month })?.term?.value?.plus(1)
            if (token is NumberToken && month != null && token.digits.length <= 2 && token.digits.toInt() in 1..31) {
                // "24. Dezember 2026", "24 December"
                val year = getOrNull(i + 2)?.toYear()
                result.add(DateToken(token.row, year, month, token.digits.toInt()))
                i += if (year != null) 3 else 2
            } else if (token is TermToken && token.kind == TermKind.Month && next != null) {
                val year = next.toYear()
                val day = (next as? NumberToken)?.takeIf { it.digits.length <= 2 && it.digits.toInt() in 1..31 }?.digits?.toInt()
                val afterDay = getOrNull(i + 2)
                val isTimeSpan = afterDay is SymbolToken && afterDay.char == '-' && (getOrNull(i + 3) is NumberToken || getOrNull(i + 3) is TimeToken)
                if (year != null) {
                    // "August 2026"
                    result.add(DateToken(token.row, year, token.term.value + 1, null))
                    i += 2
                } else if (day != null && !isTimeSpan) {
                    // "December 24"
                    val yearAfterDay = afterDay?.toYear()
                    result.add(DateToken(token.row, yearAfterDay, token.term.value + 1, day))
                    i += if (yearAfterDay != null) 3 else 2
                } else {
                    result.add(token)
                    i++
                }
            } else {
                result.add(token)
                i++
            }
        }
        return result
    }

    private fun Token.toYear(): Int? =
        (this as? NumberToken)?.digits?.takeIf { it.length == 4 && (it.startsWith("19") || it.startsWith("20")) }?.toInt()

    //endregion

    companion object {
        private const val CELL_SEPARATOR = '\u0001'
        private const val SUFFIX = "(\\s*(?:uhr|h|hrs|am|pm|a\\.m\\.?|p\\.m\\.?)(?![\\p{L}]))?"

        private val alwaysRegex = Regex("24\\s*(?:h|std\\.?|stunden|hours)?\\s*/\\s*(?:7(?!\\d)|sieben)(?:\\s*(?:tage|days))?", RegexOption.IGNORE_CASE)
        private val always24Regex = Regex("24\\s*-?\\s*(?:stunden|std|hours|hrs|h)(?![\\p{L}\\d])", RegexOption.IGNORE_CASE)
        private val compactRangeRegex = Regex("((?:[01]\\d|2[0-4])[0-5]\\d)(?=\\s*(?:-|bis|to)\\s*(?:[01]\\d|2[0-4])[0-5]\\d(?!\\d))", RegexOption.IGNORE_CASE)
        private val priceRegex = Regex("[€$£]\\s*\\d+(?:[.,]\\d+)?|\\d+(?:[.,]\\d{1,2})?\\s*(?:€|eur(?![\\p{L}])|euro|cent|ct(?![\\p{L}])|chf|%)|\\d+[.,]-(?!\\d)", RegexOption.IGNORE_CASE)
        private val phoneRegex = Regex("(?:\\+|\\(?0)[\\d\\s/().\\-]*\\d")
        private val dateRegex = Regex("(\\d{1,2})\\.\\s?(\\d{1,2})\\.(?:\\s?((?:19|20)\\d{2})(?!\\d)|(\\d{2})(?![\\d:.]))?(?!\\d)")
        private val timeBeforeRegex = Regex("\\d[.:]\\d{2}\\s*(?:uhr)?\\s*(?:-|bis)\\s*$", RegexOption.IGNORE_CASE)
        private val timeRegex = Regex("(\\d{1,2})(?:\\s?(:)\\s?|([.;·]))(\\d{2})(?!\\d)$SUFFIX", RegexOption.IGNORE_CASE)
        private val unusualTimeRegex = Regex("(\\d{1,2})([-,])(00|15|30|45)(?!\\d)")
        private val decimalRegex = Regex("\\d+,\\d+")
        private val timeStartRegex = Regex("\\d{1,2}\\.\\d{2}(?!\\d)|\\d{1,2}\\s*-\\s*\\d{1,2}(?!\\d)")
        private val ordinalRegex = Regex("\\d{1,2}(?:st|nd|rd|th)(?![\\p{L}])", RegexOption.IGNORE_CASE)
        private val misreadTimeRegex = Regex("[\\dOolI|]{1,2}[:.;][\\dOolI|]{2}(?![\\p{L}\\d])")
        private val hourMinuteRegex = Regex("(\\d{1,2})\\s*(?:uhr|h)\\s*([0-5]\\d)(?!\\d)(?!\\s*(?:uhr|h|[:.]\\d))", RegexOption.IGNORE_CASE)
        private val hourRegex = Regex("(\\d{1,2})\\s*(uhr|h|am|pm|a\\.m\\.?|p\\.m\\.?|hrs)(?![\\p{L}])", RegexOption.IGNORE_CASE)
        private val compactTimeRegex = Regex("(\\d{3,4})\\s*(?:uhr)(?![\\p{L}])", RegexOption.IGNORE_CASE)
        private val numberRegex = Regex("(\\d+)(\\.(?!\\d))?(?![\\p{L}\\d]|[.,:]\\d)")
        private val otherNumberRegex = Regex("\\d[\\d.,:]*")

        private val streetSuffixes = listOf("strasse", "str", "weg", "platz", "gasse", "allee")

        private val dashes = "–—−‐‑‒―~˗".toSet()
        private const val SUPERSCRIPTS = "⁰¹²³⁴⁵⁶⁷⁸⁹"
        private val superscriptMinutesRegex = Regex("(\\d{1,2})\\s?([$SUPERSCRIPTS°]{2})")
        private val leadersRegex = Regex("[.·…_]{2,}|…|\\t| {3,}|\\s\\|\\s")

        /** Only unifies different characters for the same thing, does not correct anything */
        internal fun normalize(text: String): String {
            val sb = StringBuilder(text.length)
            for (c in text) {
                sb.append(when {
                    c in dashes -> '-'
                    c == '\u00a0' || c in '\u2000'..'\u200b' || c == '\u202f' -> ' '
                    c == '：' || c == '∶' -> ':'
                    c == '’' || c == '\'' || c == '`' -> ' '
                    else -> c
                })
            }
            return sb.toString()
                .replace(superscriptMinutesRegex) { m ->
                    val minutes = m.groupValues[2].map { if (it == '°') 0 else SUPERSCRIPTS.indexOf(it) }.joinToString("")
                    m.groupValues[1] + ":" + minutes
                }
                .replace(leadersRegex, " $CELL_SEPARATOR ")
        }
    }
}
