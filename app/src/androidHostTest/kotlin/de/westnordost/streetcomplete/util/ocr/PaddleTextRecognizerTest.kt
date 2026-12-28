package de.westnordost.streetcomplete.util.ocr

import android.app.ActivityManager
import android.app.Application
import android.content.ComponentName
import de.westnordost.streetcomplete.util.ocr.TextRecognitionException.Reason
import kotlinx.coroutines.test.runTest
import kotlinx.io.files.Path
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNotNull

/** Only what happens before the native library is used, which can't be loaded here */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = Application::class)
class PaddleTextRecognizerTest {
    private val app = RuntimeEnvironment.getApplication()

    private val initializer = ComponentName(app, "ai.onnxruntime.TelemetryInitializer")

    @Test fun `refuses to start if telemetry has not been disabled`() {
        shadowOf(app.packageManager).removeProvider(initializer)
        val error = assertFailsWith<IllegalStateException> { OnnxRuntimePrivacy.getEnvironment(app) }
        assertEquals("Telemetry not disabled", error.message)
    }

    @Test fun `refuses to start if the telemetry initializer is present`() {
        // here, it is not removed because that is done in the manifest of the app
        assertNotNull(app.packageManager.getProviderInfo(initializer, 0))
        val error = assertFailsWith<IllegalStateException> { OnnxRuntimePrivacy.getEnvironment(app) }
        assertEquals("Telemetry initializer present", error.message)
    }

    @Test fun `refuses to start with too little memory`() = runTest {
        val manager = shadowOf(app.getSystemService(ActivityManager::class.java))
        for (memory in listOf(
            ActivityManager.MemoryInfo().apply { availMem = 399L * 1024 * 1024 },
            ActivityManager.MemoryInfo().apply { availMem = 4000L * 1024 * 1024; lowMemory = true },
        )) {
            manager.setMemoryInfo(memory)
            val error = assertFailsWith<TextRecognitionException> {
                PaddleTextRecognizer(app).recognize(Path("photo.jpg"))
            }
            assertEquals(Reason.NotEnoughMemory, error.reason)
        }
    }
}
