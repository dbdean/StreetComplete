package de.westnordost.streetcomplete.util.ocr

import android.content.Context
import android.system.Os
import ai.onnxruntime.OrtEnvironment

/** ONNX Runtime sends usage data to Microsoft since v1.29, unless prevented. This must not happen.
 *
 *  There are two safeguards that are independent of each other:
 *  1. The content provider that creates the HTTP client is removed in the AndroidManifest.xml
 *  2. An environment variable disables it irrevocably before the runtime is even loaded
 *
 *  Whenever the version of the runtime is updated, check if this is still how it works. */
object OnnxRuntimePrivacy {
    private const val DISABLE_TELEMETRY = "ORT_DISABLE_TELEMETRY"

    /** Must be called as early as possible, i.e. in Application.attachBaseContext, because that is
     *  called before any content providers are created. */
    fun disableTelemetry() {
        Os.setenv(DISABLE_TELEMETRY, "1", true)
    }

    /** The only place where the environment is accessed, so that it is never used unprotected.
     *
     *  @throws IllegalStateException if any of the safeguards is not in place */
    internal fun getEnvironment(context: Context): OrtEnvironment {
        check(!hasTelemetryInitializer(context)) { "Telemetry initializer present" }
        check(Os.getenv(DISABLE_TELEMETRY) == "1") { "Telemetry not disabled" }
        return OrtEnvironment.getEnvironment().apply { setTelemetry(false) }
    }

    private fun hasTelemetryInitializer(context: Context): Boolean =
        context.packageManager.resolveContentProvider(
            context.packageName + ".onnxruntime_telemetry_initializer", 0
        ) != null
}
