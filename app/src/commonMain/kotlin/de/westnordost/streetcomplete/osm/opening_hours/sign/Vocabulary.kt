package de.westnordost.streetcomplete.osm.opening_hours.sign

import de.westnordost.osm_opening_hours.model.Month
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/** The words of which it is known what they mean on an opening hours sign.
 *
 *  The word lists are data, so that they can be shared with other implementations and extended for
 *  further languages. They contain only words, no patterns. */
class Vocabulary(supported: List<String>, unsupported: List<String>) {
    /** Terms by their (folded) words */
    private val terms = HashMap<List<String>, Term>()
    private val maxWords: Int

    /** Long words for which it is suspicious if a very similar one is on the sign, because it could
     *  be one of these but with a misread letter */
    private val distinctiveWords: Set<String>

    init {
        for (json in supported) addAll(Json.decodeFromString<WordList>(json), isSupported = true)
        distinctiveWords = terms.entries
            .filter { (words, term) -> words.size == 1 && words[0].length >= 6 && term.kind in distinctiveKinds }
            .mapTo(HashSet()) { it.key[0] }
        // words from supported languages take precedence
        for (json in unsupported) addAll(Json.decodeFromString<WordList>(json), isSupported = false)
        maxWords = terms.keys.maxOf { it.size }
    }

    private fun addAll(list: WordList, isSupported: Boolean) {
        fun add(texts: List<String>, term: Term) {
            for (text in texts) terms.getOrPut(text.toWords()) { term }
        }
        for ((day, texts) in list.days) {
            add(texts, Term(if (isSupported) TermKind.Day else TermKind.ForeignDay, day.toSignDay().ordinal))
        }
        for ((day, texts) in list.shortDays) {
            for (text in texts) {
                add(listOf(text), Term(
                    kind = if (isSupported) TermKind.ShortDay else TermKind.ShortForeignDay,
                    value = day.toSignDay().ordinal,
                    isAmbiguous = text in list.ambiguousShortDays
                ))
            }
        }
        for ((part, texts) in list.dayParts) {
            val dayPart = if (part == "late") DayPart.Late else DayPart.Early
            add(texts, Term(TermKind.PartOfDay, dayPart = dayPart))
            // compounds such as "Montagabend"
            for ((day, dayTexts) in list.days) {
                add(dayTexts.flatMap { d -> texts.map { d + it } }, Term(TermKind.Day, day.toSignDay().ordinal, dayPart = dayPart))
            }
        }
        for ((month, texts) in list.months) add(texts, Term(TermKind.Month, month.toInt() - 1))
        for ((n, texts) in list.ordinals) add(texts, Term(TermKind.Ordinal, n.toInt()))
        for ((name, texts) in list.terms) {
            val kind = TermKind.entries.first { it.name.equals(name, ignoreCase = true) }
            add(texts, Term(kind))
        }
    }

    /** Find the longest term that starts at the given index of the (folded) words */
    internal fun find(words: List<String>, index: Int): Pair<Term, Int>? {
        for (count in minOf(maxWords, words.size - index) downTo 1) {
            val term = terms[words.subList(index, index + count)]
            if (term != null) return term to count
        }
        return null
    }

    /** Whether this unknown (folded) word is probably a misread important word */
    internal fun isSuspiciouslySimilarToImportantWord(word: String): Boolean =
        word.length >= 5 && distinctiveWords.any { known ->
            // "montagbis"
            if (word.length > known.length && word.startsWith(known)) return true
            val maxDistance = if (known.length >= 9) 2 else 1
            kotlin.math.abs(known.length - word.length) <= maxDistance && isWithinDistance(word, known, maxDistance)
        }

    companion object {
        private val distinctiveKinds = setOf(TermKind.Day, TermKind.Closed, TermKind.ClosedPeriod, TermKind.Daily, TermKind.Break, TermKind.Month)

        /** Lower case and without diacritics, so that it doesn't matter if any of them are lost */
        internal fun fold(word: String): String {
            val sb = StringBuilder(word.length)
            for (c in word.lowercase()) {
                when (c) {
                    'ä', 'à', 'á', 'â', 'ã', 'å' -> sb.append('a')
                    'ö', 'ò', 'ó', 'ô', 'õ', 'ø' -> sb.append('o')
                    'ü', 'ù', 'ú', 'û' -> sb.append('u')
                    'è', 'é', 'ê', 'ë', 'ě' -> sb.append('e')
                    'ì', 'í', 'î', 'ï' -> sb.append('i')
                    'ç', 'č', 'ć' -> sb.append('c')
                    'ñ', 'ń' -> sb.append('n')
                    'š', 'ś' -> sb.append('s')
                    'ř' -> sb.append('r')
                    'ž', 'ż', 'ź' -> sb.append('z')
                    'ý' -> sb.append('y')
                    'ł' -> sb.append('l')
                    'ą' -> sb.append('a')
                    'ę' -> sb.append('e')
                    'ß' -> sb.append("ss")
                    // "ae" for "ä" etc.
                    'e' -> if (sb.lastOrNull() !in setOf('a', 'o', 'u')) sb.append('e')
                    else -> sb.append(c)
                }
            }
            return sb.toString()
        }

        private val wordRegex = Regex("[\\p{L}\\d]+")

        private fun String.toWords(): List<String> =
            wordRegex.findAll(this).map { fold(it.value) }.toList()

        private fun String.toSignDay(): SignDay =
            SignDay.entries[listOf("Mo", "Tu", "We", "Th", "Fr", "Sa", "Su", "PH").indexOf(this)]
    }

    @Serializable
    private class WordList(
        val language: String? = null,
        val days: Map<String, List<String>> = emptyMap(),
        val shortDays: Map<String, List<String>> = emptyMap(),
        val ambiguousShortDays: List<String> = emptyList(),
        val dayParts: Map<String, List<String>> = emptyMap(),
        val months: Map<String, List<String>> = emptyMap(),
        val ordinals: Map<String, List<String>> = emptyMap(),
        val terms: Map<String, List<String>> = emptyMap(),
    )
}

/** @param value ordinal of the [SignDay] or [Month] or the number of the ordinal
 *  @param dayPart for e.g. "Monday evening"
 *  @param isAmbiguous whether the abbreviation is also an ordinary word */
internal data class Term(
    val kind: TermKind,
    val value: Int = 0,
    val dayPart: DayPart? = null,
    val isAmbiguous: Boolean = false
)

internal enum class DayPart { Early, Late }

internal enum class TermKind {
    Day, ShortDay, ForeignDay, ShortForeignDay, Daily, Weekend, Workdays, WorkdaysAmbiguous,
    SchoolHoliday, FixedDay, Today, PartOfDay,
    Month, PartialMonth, MonthEnd, Season, Ordinal, InMonth, EveryOther, Week,
    Closed, ClosedPeriod, Open, Break, Add, Only, Except,
    From, Since, Until, And, Preposition,
    Clock, Noon, Midnight, Half, OpenEnd, AlwaysOpen,
    Appointment, Condition, Temporary, Approximately, Unsupported,
    Main, Department, Side, OtherPurpose, Lunch,
    Unit, Phone, Address, Ignored, ForeignTerm
}

/** Whether at most [max] letters need to be replaced, inserted or removed to get from a to b */
private fun isWithinDistance(a: String, b: String, max: Int): Boolean {
    var previous = IntArray(b.length + 1) { it }
    for (i in 1..a.length) {
        val current = IntArray(b.length + 1)
        current[0] = i
        for (j in 1..b.length) {
            current[j] = minOf(
                previous[j] + 1,
                current[j - 1] + 1,
                previous[j - 1] + if (a[i - 1] == b[j - 1]) 0 else 1
            )
        }
        if (current.min() > max) return false
        previous = current
    }
    return previous[b.length] <= max
}
