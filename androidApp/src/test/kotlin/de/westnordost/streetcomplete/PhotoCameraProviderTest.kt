package de.westnordost.streetcomplete

import android.app.Application
import androidx.core.content.FileProvider
import de.westnordost.streetcomplete.ui.util.photo.PhotoCameraSession
import de.westnordost.streetcomplete.ui.opening_hours_photo.OpeningHoursPhotoFiles
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import java.io.File

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = Application::class)
class PhotoCameraProviderTest {
    // AndroidX FileProvider appends a literal '/' to each root. On Windows Robolectric
    // returns native canonical paths, so adapt only the boundary before the file name.
    private fun androidFile(file: File): File =
        if (File.separatorChar == '/') file else object : File(file.path) {
            override fun getCanonicalPath(): String = file.parentFile.canonicalPath + "/" + file.name
        }

    @Test fun cameraUriUsesOnlyDedicatedCacheDirectory() {
        val app = RuntimeEnvironment.getApplication()
        val authority = app.packageName + ".fileprovider"
        PhotoCameraSession(app.cacheDir).use { session ->
            val file = session.start()
            val uri = FileProvider.getUriForFile(app, authority, androidFile(file))
            assertEquals("/poi_photo_ai/" + file.name, uri.path)
            assertThrows(IllegalArgumentException::class.java) {
                FileProvider.getUriForFile(app, authority, androidFile(File(app.cacheDir, "other.jpg")))
            }
        }
        // in the same test because FileProvider caches the directories
        val sign = OpeningHoursPhotoFiles(app.cacheDir).create()
        assertEquals("/opening_hours_photo/" + sign.name, FileProvider.getUriForFile(app, authority, androidFile(sign)).path)
        sign.delete()
    }
}
