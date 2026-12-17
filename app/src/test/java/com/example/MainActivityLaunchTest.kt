package com.example

import android.content.pm.PackageManager
import android.os.Looper
import android.util.Log
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.test.pressKey
import androidx.test.core.app.ApplicationProvider
import com.example.data.AppDatabase
import com.example.data.MediaHistoryEntity
import com.example.data.SubtitlePrefsRepository
import com.example.model.AspectRatioMode
import com.example.model.SubtitleBgPreset
import com.example.model.SubtitleColorPreset
import com.example.model.SubtitleHorizontalAlign
import com.example.model.SubtitlePositionPreset
import com.example.model.SubtitleTextSize
import com.example.player.NetworkTransportMode
import com.example.player.PrivateDnsMode
import com.example.player.VideoDecoderMode
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowLog
import java.util.concurrent.CopyOnWriteArrayList

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class MainActivityLaunchTest {

    @get:Rule
    val composeRule = createAndroidComposeRule<MainActivity>()

    private var previousExceptionHandler: Thread.UncaughtExceptionHandler? = null
    private val uncaughtThreadErrors = CopyOnWriteArrayList<Pair<String, Throwable>>()

    @Before
    fun installUncaughtHandler() {
        uncaughtThreadErrors.clear()
        ShadowLog.clear()
        previousExceptionHandler = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { thread, throwable ->
            uncaughtThreadErrors.add(thread.name to throwable)
        }
    }

    @After
    fun restoreUncaughtHandler() {
        Thread.setDefaultUncaughtExceptionHandler(previousExceptionHandler)
    }

    private fun drainAsyncStartupAndAssertClean() {
        composeRule.waitForIdle()
        shadowOf(Looper.getMainLooper()).idle()
        Thread.sleep(1_200L)
        shadowOf(Looper.getMainLooper()).idle()
        composeRule.waitForIdle()

        val crashReport = uncaughtThreadErrors.joinToString("\n") { (t, err) ->
            "Thread[$t]: ${err.javaClass.name}: ${err.message}\n${err.stackTraceToString().take(1200)}"
        }
        assertTrue("Uncaught background thread exception(s) on launch:\n$crashReport", uncaughtThreadErrors.isEmpty())

        val fatalLogs = ShadowLog.getLogs().filter { it.type >= Log.ERROR && it.throwable != null }
        val nonBenignFatalLogs = fatalLogs.filterNot { item ->
            val msg = "${item.tag}: ${item.msg} ${item.throwable?.message}"
            // Expected on JVM without native .so / GMS / internet
            msg.contains("Cronet", ignoreCase = true) ||
                msg.contains("Ffmpeg", ignoreCase = true) ||
                msg.contains("GooglePlayServices", ignoreCase = true) ||
                msg.contains("UnknownHost", ignoreCase = true)
        }
        assertTrue(
            "Unexpected ERROR logs with exceptions during launch:\n" +
                nonBenignFatalLogs.joinToString("\n") { "${it.tag}: ${it.msg} -> ${it.throwable}" },
            nonBenignFatalLogs.isEmpty()
        )
    }

    @Test
    fun rejectedStreamCanBeClearedOrEditedWithoutLosingHome() {
        val input = composeRule.onNodeWithTag("stream_url_input")
        val error = composeRule.onNodeWithText("Link must start with http://, https://, or content://", useUnmergedTree = true)
        for (clear in listOf(true, false)) {
            input.performScrollTo().performTextReplacement("badlink")
            composeRule.onNodeWithTag("play_stream_button").performScrollTo().performClick()
            error.assertExists()
            if (clear) composeRule.onNodeWithTag("clear_url_button").performScrollTo().performClick()
            else input.performTextReplacement("https://media.example/movie.mp4")
            error.assertDoesNotExist()
            input.assertExists()
        }
    }

    @Test
    @OptIn(ExperimentalTestApi::class)
    fun hardwareEnterOnRejectedStreamDoesNotActivateAnotherHomeAction() {
        val input = composeRule.onNodeWithTag("stream_url_input")
        input.performScrollTo().performClick().performTextReplacement("badlink")
        input.performKeyInput { pressKey(Key.Enter) }
        composeRule.onNodeWithText(
            "Link must start with http://, https://, or content://", useUnmergedTree = true
        ).assertExists()
        composeRule.onNodeWithText("DNS & VPN").assertDoesNotExist()
    }

    @Test
    fun coldLaunch_phoneApi36_rendersHomeScreenAndAsyncStartupCleanly() {
        drainAsyncStartupAndAssertClean()
        composeRule.onNodeWithTag("stream_url_input").assertExists()
        composeRule.onNodeWithTag("play_stream_button").assertExists()
    }

    @Test
    @Config(sdk = [28])
    fun coldLaunch_android9PhoneOrNonLeanbackBox_launchesCleanlyWithAsyncDrain() {
        drainAsyncStartupAndAssertClean()
        assertFalse(composeRule.activity.isFinishing)
        composeRule.onNodeWithTag("stream_url_input").assertExists()
    }

    @Test
    @Config(sdk = [28])
    fun coldLaunch_android9LeanbackTv_withPersistedV46State_launchesCleanly() {
        val app = ApplicationProvider.getApplicationContext<CineStreamApplication>()
        shadowOf(app.packageManager).setSystemFeature(PackageManager.FEATURE_LEANBACK, true)

        // Seed persisted v46 DataStore + Room v4 records to simulate a real v46 -> v48 upgrade
        runBlocking {
            val prefs = SubtitlePrefsRepository(app)
            prefs.updateTextSize(SubtitleTextSize.LARGE)
            prefs.updateColorPreset(SubtitleColorPreset.YELLOW)
            prefs.updateBgPreset(SubtitleBgPreset.TRANSLUCENT)
            prefs.updateSubtitlePositionPreset(SubtitlePositionPreset.TOP_CENTER)
            prefs.updateSubtitlePositionXY(45, 82)
            prefs.updateSubtitleHorizontalAlign(SubtitleHorizontalAlign.LEFT)
            prefs.updateSubtitleTextOpacity(85)
            prefs.updateSubtitleBgOpacity(60)
            prefs.updateAspectRatio(AspectRatioMode.FIT)
            prefs.updateVideoDecoderMode(VideoDecoderMode.AUTO)
            prefs.updateNetworkTransportMode(NetworkTransportMode.AUTO)
            prefs.updatePrivateDnsMode(PrivateDnsMode.SYSTEM)
            prefs.updateStatsForNerdsEnabled(true)

            AppDatabase.getInstance(app).mediaHistoryDao().upsert(
                MediaHistoryEntity(
                    sourceUri = "https://cdn.example.com/movie/master.m3u8",
                    title = "Sample V46 Movie",
                    formatName = "HLS",
                    lastPositionMs = 120_000L,
                    durationMs = 7_200_000L
                )
            )
        }

        val controller = Robolectric.buildActivity(MainActivity::class.java).setup()
        shadowOf(Looper.getMainLooper()).idle()
        Thread.sleep(1_200L)
        shadowOf(Looper.getMainLooper()).idle()
        assertFalse(controller.get().isFinishing)
        controller.pause().stop().destroy()

        val crashReport = uncaughtThreadErrors.joinToString("\n") { (t, err) ->
            "Thread[$t]: ${err.javaClass.name}: ${err.message}\n${err.stackTraceToString().take(1200)}"
        }
        assertTrue("Uncaught thread exception on TV v46->v48 upgrade:\n$crashReport", uncaughtThreadErrors.isEmpty())
    }

    @Test
    @Config(sdk = [24])
    fun coldLaunch_android7MinSdk_launchesCleanly() {
        drainAsyncStartupAndAssertClean()
        assertFalse(composeRule.activity.isFinishing)
        composeRule.onNodeWithTag("stream_url_input").assertExists()
    }
}
