package de.westnordost.streetcomplete.data.quest

import de.westnordost.streetcomplete.Prefs
import de.westnordost.streetcomplete.data.UnsyncedChangesCountSource
import de.westnordost.streetcomplete.data.connection.ActiveNetworkConnection
import de.westnordost.streetcomplete.data.connection.NetworkCapabilities
import de.westnordost.streetcomplete.data.download.DownloadController
import de.westnordost.streetcomplete.data.download.DownloadProgressSource
import de.westnordost.streetcomplete.data.download.strategy.MobileDataAutoDownloadStrategy
import de.westnordost.streetcomplete.data.download.strategy.WifiAutoDownloadStrategy
import de.westnordost.streetcomplete.data.download.tiles.DownloadedTilesController
import de.westnordost.streetcomplete.data.download.tiles.DownloadedTilesDao
import de.westnordost.streetcomplete.data.edithistory.EditHistorySource
import de.westnordost.streetcomplete.data.osm.edits.ElementEditsSource
import de.westnordost.streetcomplete.data.osm.mapdata.LatLon
import de.westnordost.streetcomplete.data.osm.mapdata.MapDataSource
import de.westnordost.streetcomplete.data.osmnotes.edits.NoteEditsSource
import de.westnordost.streetcomplete.data.preferences.Autosync
import de.westnordost.streetcomplete.data.preferences.Preferences
import de.westnordost.streetcomplete.data.upload.UploadController
import de.westnordost.streetcomplete.data.user.UserLoginSource
import de.westnordost.streetcomplete.data.visiblequests.TeamModeQuestFilterSource
import de.westnordost.streetcomplete.testutils.SnapshotMapSettings
import dev.mokkery.MockMode
import dev.mokkery.answering.returns
import dev.mokkery.every
import dev.mokkery.matcher.any
import dev.mokkery.mock
import dev.mokkery.verify
import dev.mokkery.verify.VerifyMode
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withContext
import org.maplibre.compose.location.LocationProvider
import kotlin.test.Test
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds
import kotlin.time.TimeSource

class AutoSyncerTest {

    private fun createAutoSyncer(
        downloadController: DownloadController = mock(MockMode.autofill),
        activeNetworkConnection: ActiveNetworkConnection = mock {
            every { capabilities } returns emptyFlow()
            every { snapshotCapabilities() } returns NetworkCapabilities(hasInternet = true, isMetered = false)
        },
        downloadedTilesDao: DownloadedTilesDao = mock(MockMode.autofill) {
            every { contains(any(), any()) } returns false
        },
        prefs: Preferences = Preferences(SnapshotMapSettings()).apply {
            autosync = Autosync.OFF
        },
    ): AutoSyncer {
        val mapDataSource = mock<MapDataSource>()
        val downloadedTilesController = DownloadedTilesController(downloadedTilesDao)
        val elementEditsSource = mock<ElementEditsSource>(MockMode.autofill)
        val noteEditsSource = mock<NoteEditsSource>(MockMode.autofill)
        val unsyncedChangesCountSource = UnsyncedChangesCountSource(noteEditsSource, elementEditsSource)
        val downloadProgressSource = mock<DownloadProgressSource>(MockMode.autofill) {
            every { isDownloadInProgress } returns false
        }
        val userLoginSource = mock<UserLoginSource> {
            every { isLoggedIn } returns false
        }
        val teamModeQuestFilterSource = mock<TeamModeQuestFilterSource>(MockMode.autofill)
        val locationProvider = mock<LocationProvider> {
            every { updates(any()) } returns emptyFlow()
        }
        return AutoSyncer(
            downloadController = downloadController,
            uploadController = mock<UploadController>(MockMode.autofill),
            mobileDataDownloadStrategy = MobileDataAutoDownloadStrategy(mapDataSource, downloadedTilesController),
            wifiDownloadStrategy = WifiAutoDownloadStrategy(mapDataSource, downloadedTilesController),
            locationProvider = locationProvider,
            activeNetworkConnection = activeNetworkConnection,
            unsyncedChangesCountSource = unsyncedChangesCountSource,
            downloadProgressSource = downloadProgressSource,
            userLoginSource = userLoginSource,
            prefs = prefs,
            teamModeQuestFilterSource = teamModeQuestFilterSource,
            downloadedTilesController = downloadedTilesController,
        )
    }

    @Test fun `onLocationUpdate triggers download using network snapshot even when locationProvider does not emit`() = runTest {
        val downloadController = mock<DownloadController>(MockMode.autofill)
        val autoSyncer = createAutoSyncer(downloadController = downloadController)

        autoSyncer.onLocationUpdate(LatLon(52.52, 13.40))

        withContext(Dispatchers.Default) {
            val deadline = TimeSource.Monotonic.markNow() + 3.seconds
            while (deadline.hasNotPassedNow()) {
                try {
                    verify(VerifyMode.exactly(1)) { downloadController.download(any(), any(), any()) }
                    return@withContext
                } catch (_: AssertionError) {
                    delay(20.milliseconds)
                }
            }
            verify(VerifyMode.exactly(1)) { downloadController.download(any(), any(), any()) }
        }
    }

    @Test fun `onLocationUpdate throttles nearby updates within interval`() = runTest {
        val downloadController = mock<DownloadController>(MockMode.autofill)
        val autoSyncer = createAutoSyncer(downloadController = downloadController)

        autoSyncer.onLocationUpdate(LatLon(52.52, 13.40))
        // Second update at the exact same position immediately after should be throttled
        autoSyncer.onLocationUpdate(LatLon(52.52, 13.40))
        withContext(Dispatchers.Default) {
            val deadline = TimeSource.Monotonic.markNow() + 3.seconds
            while (deadline.hasNotPassedNow()) {
                try {
                    verify(VerifyMode.exactly(1)) { downloadController.download(any(), any(), any()) }
                    return@withContext
                } catch (_: AssertionError) {
                    delay(20.milliseconds)
                }
            }
            verify(VerifyMode.exactly(1)) { downloadController.download(any(), any(), any()) }
        }
    }
}
