package app.quiet.launcher.media

import android.app.Application
import android.app.NotificationManager
import android.content.ComponentName
import android.graphics.Bitmap
import android.media.MediaMetadata
import android.media.session.MediaController
import android.media.session.MediaSession
import android.media.session.MediaSessionManager
import android.media.session.PlaybackState
import android.os.Looper
import androidx.test.core.app.ApplicationProvider
import app.quiet.launcher.LauncherModel
import app.quiet.launcher.controls.formatMediaTime
import app.quiet.launcher.data.NowPlaying
import kotlinx.coroutines.MainScope
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.Implementation
import org.robolectric.annotation.Implements
import org.robolectric.annotation.RealObject

/** Fake sessions -> LauncherModel.nowPlaying, and the media hooks -> the right session. */
@RunWith(RobolectricTestRunner::class)
@Config(shadows = [MediaTest.RecordingTransportControls::class])
class MediaTest {
    private val ctx: Application = ApplicationProvider.getApplicationContext()
    private val sessions = shadowOf(ctx.getSystemService(MediaSessionManager::class.java))
    private lateinit var m: LauncherModel

    @Before fun setUp() {
        RecordingTransportControls.calls.clear()
        m = LauncherModel(ctx, MainScope())
    }

    @After fun tearDown() = m.stop()

    /** Controller callbacks arrive through the main looper. */
    private fun idle() = shadowOf(Looper.getMainLooper()).idle()

    private fun grant(on: Boolean) = shadowOf(ctx.getSystemService(NotificationManager::class.java))
        .setNotificationListenerAccessGranted(ComponentName(ctx, MediaListener::class.java), on)

    private fun metadata(title: String?, artist: String? = "Vesper Hall", durationMs: Long = 252_000, art: Bitmap? = null) =
        MediaMetadata.Builder().apply {
            title?.let { putString(MediaMetadata.METADATA_KEY_TITLE, it) }
            artist?.let { putString(MediaMetadata.METADATA_KEY_ARTIST, it) }
            putLong(MediaMetadata.METADATA_KEY_DURATION, durationMs)
            art?.let { putBitmap(MediaMetadata.METADATA_KEY_ALBUM_ART, it) }
        }.build()

    private fun state(s: Int, position: Long = 108_000, speed: Float = 1f) =
        PlaybackState.Builder().setState(s, position, speed).build()

    /** A session of [pkg] as the system would hand it to us. */
    private fun controller(pkg: String, title: String, s: Int): MediaController {
        val c = MediaController(ctx, MediaSession(ctx, pkg).sessionToken)
        shadowOf(c).setPackageName(pkg)
        shadowOf(c).setMetadata(metadata(title))
        shadowOf(c).setPlaybackState(state(s))
        return c
    }

    // ---- mapping ----

    @Test fun mapsMetadataAndState() {
        val art = Bitmap.createBitmap(4, 4, Bitmap.Config.ARGB_8888)
        val st = state(PlaybackState.STATE_PLAYING, position = 108_000, speed = 1f)
        val p = nowPlayingOf("Spotify", metadata("Ashen Light", art = art), st)!!
        assertEquals("Spotify", p.sourceApp)
        assertEquals("Ashen Light", p.title)
        assertEquals("Vesper Hall", p.artist)
        assertTrue(p.isPlaying)
        assertEquals(108_000, p.positionMs)
        assertEquals(252_000, p.durationMs)
        assertSame(art, p.artwork)
        assertEquals(st.lastPositionUpdateTime, p.readAt)
        assertEquals(1f, p.speed)
    }

    @Test fun pausedIsShownButNotPlaying() {
        val p = nowPlayingOf("Spotify", metadata("Ashen Light"), state(PlaybackState.STATE_PAUSED))!!
        assertFalse(p.isPlaying)
        assertEquals(0f, p.speed)
    }

    @Test fun bufferingOffersPauseButHoldsPosition() {
        val p = nowPlayingOf("Spotify", metadata("Ashen Light"), state(PlaybackState.STATE_BUFFERING))!!
        assertTrue(p.isPlaying)
        assertEquals(0f, p.speed)
    }

    @Test fun nothingToShowWhenStoppedUntitledOrMissing() {
        assertNull(nowPlayingOf("A", metadata("T"), state(PlaybackState.STATE_STOPPED)))
        assertNull(nowPlayingOf("A", metadata("T"), state(PlaybackState.STATE_NONE)))
        assertNull(nowPlayingOf("A", metadata("T"), state(PlaybackState.STATE_ERROR)))
        assertNull(nowPlayingOf("A", metadata(" "), state(PlaybackState.STATE_PLAYING)))
        assertNull(nowPlayingOf("A", null, state(PlaybackState.STATE_PLAYING)))
        assertNull(nowPlayingOf("A", metadata("T"), null))
    }

    @Test fun artistFallsBackToSubtitleOrEmpty() {
        val md = MediaMetadata.Builder()
            .putString(MediaMetadata.METADATA_KEY_DISPLAY_TITLE, "Episode 4")
            .putString(MediaMetadata.METADATA_KEY_DISPLAY_SUBTITLE, "The Long Winter")
            .build()
        val p = nowPlayingOf("Netflix", md, state(PlaybackState.STATE_PLAYING))!!
        assertEquals("Episode 4", p.title)
        assertEquals("The Long Winter", p.artist)
        assertEquals(0, p.durationMs) // unknown: no progress bar
        assertEquals("", nowPlayingOf("A", metadata("T", artist = null), state(PlaybackState.STATE_PLAYING))!!.artist)
    }

    @Test fun unknownPositionDoesNotAdvance() {
        val p = nowPlayingOf("A", metadata("T"), state(PlaybackState.STATE_PLAYING, position = PlaybackState.PLAYBACK_POSITION_UNKNOWN))!!
        assertEquals(0, p.positionMs)
        assertEquals(0, p.readAt)
        assertEquals(0, p.positionAt(p.readAt + 60_000))
    }

    @Test fun positionAdvancesOnlyWhilePlayingAndStaysInTrack() {
        val p = NowPlaying("A", "T", "", isPlaying = true, positionMs = 100_000, durationMs = 252_000, readAt = 5_000, speed = 1f)
        assertEquals(103_000, p.positionAt(8_000))
        assertEquals(100_000, p.positionAt(4_000)) // a clock read before the state: no going back
        assertEquals(252_000, p.positionAt(1_000_000))
        assertEquals(106_000, p.copy(speed = 2f).positionAt(8_000))
        assertEquals(100_000, p.copy(isPlaying = false).positionAt(8_000))
        assertEquals(100_000, p.copy(readAt = 0).positionAt(8_000))
    }

    @Test fun formatsTimes() {
        assertEquals("0:00", formatMediaTime(0))
        assertEquals("1:48", formatMediaTime(108_999))
        assertEquals("4:12", formatMediaTime(252_000))
        assertEquals("1:02:03", formatMediaTime(3_723_000))
    }

    // ---- sessions ----

    @Test fun withoutAccessNothingShowsAndNowPlayingSaysSo() {
        grant(false)
        sessions.addController(controller("pkg.spotify", "Ashen Light", PlaybackState.STATE_PLAYING))
        m.start()
        assertFalse(m.mediaAccess.value)
        assertNull(m.nowPlaying.value)
    }

    @Test fun prefersThePlayingSession() {
        grant(true)
        val paused = controller("pkg.youtube", "Paused video", PlaybackState.STATE_PAUSED)
        val playing = controller("pkg.spotify", "Ashen Light", PlaybackState.STATE_PLAYING)
        sessions.addController(paused)
        sessions.addController(playing)
        m.start()
        assertTrue(m.mediaAccess.value)
        assertEquals("Ashen Light", m.nowPlaying.value?.title)
        assertEquals("pkg.spotify", m.nowPlaying.value?.sourceApp) // no such app installed: the package name

        // It stops: the paused one is what's left to show.
        shadowOf(playing).executeOnPlaybackStateChanged(state(PlaybackState.STATE_STOPPED)); idle()
        assertEquals("Paused video", m.nowPlaying.value?.title)
        assertFalse(m.nowPlaying.value!!.isPlaying)
    }

    @Test fun followsTheSessionsCallbacks() {
        grant(true)
        m.start()
        assertNull(m.nowPlaying.value)

        val c = controller("pkg.spotify", "Ashen Light", PlaybackState.STATE_PLAYING)
        sessions.addController(c) // the system tells us the active sessions changed
        assertEquals("Ashen Light", m.nowPlaying.value?.title)

        shadowOf(c).executeOnMetadataChanged(metadata("Next Song", artist = "Someone")); idle()
        assertEquals("Next Song", m.nowPlaying.value?.title)
        assertEquals("Someone", m.nowPlaying.value?.artist)

        shadowOf(c).executeOnPlaybackStateChanged(state(PlaybackState.STATE_PAUSED)); idle()
        assertFalse(m.nowPlaying.value!!.isPlaying)

        shadowOf(c).executeOnSessionDestroyed(); idle()
        assertNull(m.nowPlaying.value)
    }

    @Test fun stopForgetsSessions() {
        grant(true)
        val c = controller("pkg.spotify", "Ashen Light", PlaybackState.STATE_PLAYING)
        sessions.addController(c)
        m.start()
        assertEquals(1, shadowOf(c).callbacks.size)
        m.stop()
        assertNull(m.nowPlaying.value)
        assertTrue(shadowOf(c).callbacks.isEmpty())
    }

    @Test fun hooksDriveTheActiveSession() {
        grant(true)
        val paused = controller("pkg.youtube", "Paused video", PlaybackState.STATE_PAUSED)
        val playing = controller("pkg.spotify", "Ashen Light", PlaybackState.STATE_PLAYING)
        sessions.addController(paused)
        sessions.addController(playing)
        m.start()

        m.playPause(); m.skipNext(); m.skipPrevious()
        assertEquals(
            listOf("pause", "next", "previous").map { playing.transportControls to it },
            RecordingTransportControls.calls,
        )

        RecordingTransportControls.calls.clear()
        shadowOf(playing).executeOnPlaybackStateChanged(state(PlaybackState.STATE_PAUSED)); idle()
        m.playPause() // both paused: the most recent one (listed first) resumes
        assertEquals(listOf(paused.transportControls to "play"), RecordingTransportControls.calls)
    }

    @Test fun hooksDoNothingWithoutASession() {
        grant(true)
        m.start()
        m.playPause(); m.skipNext(); m.skipPrevious()
        assertTrue(RecordingTransportControls.calls.isEmpty())
    }

    /** Robolectric's sessions don't deliver transport controls; record them instead. */
    @Implements(MediaController.TransportControls::class)
    class RecordingTransportControls {
        @field:RealObject lateinit var real: MediaController.TransportControls

        @Implementation fun play() { calls += real to "play" }
        @Implementation fun pause() { calls += real to "pause" }
        @Implementation fun skipToNext() { calls += real to "next" }
        @Implementation fun skipToPrevious() { calls += real to "previous" }

        companion object { val calls = mutableListOf<Pair<MediaController.TransportControls, String>>() }
    }
}
