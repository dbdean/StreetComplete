package de.westnordost.streetcomplete.osm.opening_hours.sign

import de.westnordost.osm_opening_hours.parser.toOpeningHoursOrNull
import de.westnordost.streetcomplete.osm.opening_hours.sign.SignTestData.ExceptionReason.Kind
import de.westnordost.streetcomplete.osm.opening_hours.toHierarchicOpeningHours
import org.kotlincrypto.hash.sha2.SHA256
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotEquals
import kotlin.test.assertTrue
import kotlin.test.fail

/** The app must understand the same texts in the same way as the OsmOpeningHours browser tool */
class SharedCasesTest {

    private val cases = SignTestData.cases
    private val exceptions = SignTestData.exceptions

    @Test fun `copied test data has not been modified`() {
        val manifest = SignTestData.manifest
        assertTrue(Regex("[0-9a-f]{40}").matches(manifest.commit))
        assertEquals((SignTestData.caseFiles + "LICENSE").toSet(), manifest.sha256.keys)
        for ((file, sha) in manifest.sha256) {
            val actual = SHA256().digest(SignTestData.readShared(file).encodeToByteArray()).toHexString()
            assertEquals(sha, actual, file)
        }
    }

    @Test fun `all cases are there exactly once`() {
        assertEquals(234, cases.size)
        assertEquals(cases.size, cases.map { it.id }.toSet().size)
    }

    @Test fun `every exception has a reason and belongs to a case`() {
        val ids = cases.map { it.id }.toSet()
        for ((id, exception) in exceptions) {
            assertTrue(id in ids, id)
            assertTrue(exception.reason.length > 20, id)
        }
    }

    @Test fun `every exception is still necessary`() {
        for (case in cases) {
            val kind = exceptions[case.id]?.kind ?: continue
            if (kind == Kind.not_applicable) continue
            assertNotEquals(null, findDeviation(case), "${case.id} works, so the exception can be removed")
        }
    }

    @Test fun `understands the texts as specified`() {
        val deviations = cases
            .filter { it.id !in exceptions }
            .mapNotNull { case -> findDeviation(case)?.let { "${case.id}: $it" } }
        if (deviations.isNotEmpty()) fail(deviations.joinToString("\n"))
    }

    @Test fun `never returns a wrong value, not even in exceptions`() {
        for (case in cases) {
            val exception = exceptions[case.id]
            if (exception?.kind == Kind.not_applicable) continue
            val value = readSignText(case.input).value ?: continue
            assertEquals("value", case.expect.outcome, "${case.id} should not return a value but is $value")
            if (exception?.kind != Kind.other_notation) {
                assertTrue(value.meansTheSameAs(case.expect.value!!.trimEnd(';')), "${case.id}: $value")
            }
            assertNotEquals(Kind.no_value, exception?.kind, case.id)
        }
    }

    private fun findDeviation(case: SignTestData.Case): String? {
        val result = readSignText(case.input)
        val expect = case.expect
        val codes = result.issueCodes.map { it.id }
        val isExpectedIssue = codes.any { it in expect.issues || it in expect.orIssues }
        val isOk = when (expect.outcome) {
            "value" -> {
                val value = expect.value!!.trimEnd(';')
                when {
                    result.value != null -> result.value!!.meansTheSameAs(value)
                    canBeDisplayed(value) -> isExpectedIssue
                    // e.g. dates can't be displayed in the editor
                    else -> result is SignResult.Unclear
                }
            }
            "question", "blocked" -> isExpectedIssue
            "empty" -> result is SignResult.Empty
            "rejected" -> result is SignResult.NoHours
            else -> error("unknown outcome ${expect.outcome}")
        }
        return if (isOk) null else "expected $expect but was $result (${result.value})"
    }

    private fun canBeDisplayed(value: String): Boolean =
        value == "24/7" || value.toOpeningHoursOrNull(lenient = true)?.toHierarchicOpeningHours() != null
}
