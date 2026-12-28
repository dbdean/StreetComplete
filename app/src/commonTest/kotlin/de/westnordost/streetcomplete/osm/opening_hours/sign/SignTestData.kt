package de.westnordost.streetcomplete.osm.opening_hours.sign

import de.westnordost.streetcomplete.osm.opening_hours.toOpeningHours
import kotlinx.datetime.LocalDate
import kotlinx.io.buffered
import kotlinx.io.files.Path
import kotlinx.io.files.SystemFileSystem
import kotlinx.io.readString
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/** Test cases shared with the OsmOpeningHours browser tool, copied from there with
 *  scripts/Sync-OpeningHoursTestdata.ps1 (tests run with the app module as working directory) */
object SignTestData {
    private const val DIR = "src/commonTest/resources/opening_hours_shared"
    private const val WORDS_DIR = "src/commonMain/composeResources/files/opening_hours_sign"

    private val json = Json { ignoreUnknownKeys = true }

    val vocabulary: Vocabulary by lazy {
        Vocabulary(
            supported = listOf("de", "en").map { readTextLf("$WORDS_DIR/$it.json") },
            unsupported = listOf(readTextLf("$WORDS_DIR/unsupported.json"))
        )
    }

    /** Any fixed day, so that the results don't depend on when the tests are executed */
    val today = LocalDate(2026, 12, 1)

    val manifest: Manifest by lazy { json.decodeFromString(readShared("manifest.json")) }
    val caseFiles = listOf("cases.json", "supplement.json", "ocr-cases.json")
    val cases: List<Case> by lazy { caseFiles.flatMap { json.decodeFromString<List<Case>>(readShared(it)) } }
    val exceptions: Map<String, ExceptionReason> by lazy { json.decodeFromString(readShared("exceptions.json")) }

    fun readShared(name: String): String = readTextLf("$DIR/$name")

    private fun readTextLf(path: String): String =
        SystemFileSystem.source(Path(path)).buffered().use { it.readString() }.replace("\r\n", "\n")

    @Serializable
    data class Manifest(val version: String, val source: String, val commit: String, val sha256: Map<String, String>)

    @Serializable
    data class Case(val id: String, val input: String, val expect: Expectation)

    @Serializable
    data class Expectation(
        val outcome: String,
        val value: String? = null,
        val issues: List<String> = emptyList(),
        val orIssues: List<String> = emptyList()
    )

    /** Why the app does not do the same as the browser tool */
    @Serializable
    data class ExceptionReason(val kind: Kind, val reason: String) {
        @Suppress("EnumEntryName")
        enum class Kind {
            /** something that does not exist in the app */
            not_applicable,
            /** the app fills in nothing */
            no_value,
            /** the app writes the same meaning differently */
            other_notation
        }
    }
}

/** Rows of text as if they were recognized as one piece of text each */
fun String.toTextRows(): List<SignRow> = split("\n").map { SignRow(listOf(SignCell(it))) }

fun readSignText(text: String): SignResult =
    readSignRows(text.toTextRows(), SignTestData.vocabulary, SignTestData.today)

/** The value that would be written into the tag or null if none */
val SignResult.value: String? get() = when (this) {
    is SignResult.Hours -> hours.toOpeningHours().toString()
    is SignResult.AlwaysOpen -> "24/7"
    else -> null
}

val SignResult.issueCodes: List<SignIssue.Code> get() =
    (this as? SignResult.Unclear)?.issues.orEmpty().map { it.code }

val SignResult.notes: List<SignNote> get() = when (this) {
    is SignResult.Hours -> notes
    is SignResult.AlwaysOpen -> notes
    else -> emptyList()
}
