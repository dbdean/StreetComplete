package de.westnordost.streetcomplete

import android.app.Application
import android.content.pm.PackageManager
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

/** Libraries can add components and permissions to the app unnoticed */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = Application::class)
class MergedManifestTest {
    private val app = RuntimeEnvironment.getApplication()

    /** The ONNX Runtime would send usage data to Microsoft, see OnnxRuntimePrivacy */
    @Test fun noComponentsOfOnnxRuntime() {
        val info = app.packageManager.getPackageInfo(
            app.packageName,
            PackageManager.GET_PROVIDERS or PackageManager.GET_SERVICES or PackageManager.GET_RECEIVERS or PackageManager.GET_ACTIVITIES
        )
        val components = info.providers.orEmpty().map { it.name } + info.services.orEmpty().map { it.name } +
            info.receivers.orEmpty().map { it.name } + info.activities.orEmpty().map { it.name }
        assertTrue(components.isNotEmpty())
        assertEquals(emptyList<String>(), components.filter { it.contains("onnx") || it.contains("telemetry", true) })
    }

    @Test fun onlyKnownPermissions() {
        val info = app.packageManager.getPackageInfo(app.packageName, PackageManager.GET_PERMISSIONS)
        assertEquals(
            setOf(
                "android.permission.INTERNET",
                "android.permission.ACCESS_NETWORK_STATE",
                "android.permission.ACCESS_FINE_LOCATION",
                "android.permission.ACCESS_COARSE_LOCATION",
                "android.permission.FOREGROUND_SERVICE",
                "android.permission.FOREGROUND_SERVICE_DATA_SYNC",
                "android.permission.FOREGROUND_SERVICE_LOCATION",
                "android.permission.ACCESS_BACKGROUND_LOCATION",
                "android.permission.POST_NOTIFICATIONS",
                "android.permission.WAKE_LOCK",
                "android.permission.RECEIVE_BOOT_COMPLETED",
                app.packageName + ".DYNAMIC_RECEIVER_NOT_EXPORTED_PERMISSION",
            ),
            info.requestedPermissions.orEmpty().toSet()
        )
    }
}
