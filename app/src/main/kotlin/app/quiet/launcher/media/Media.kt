package app.quiet.launcher.media

import android.app.NotificationManager
import android.content.ComponentName
import android.media.MediaMetadata
import android.media.session.MediaController
import android.media.session.MediaSessionManager
import android.media.session.PlaybackState
import android.os.Handler
import android.os.Looper
import app.quiet.launcher.LauncherModel
import app.quiet.launcher.data.NowPlaying

/**
 * The active media session (DESIGN §6.1 mini player, §6.2 Now playing, §3.1 play/pause key): mirrors it into
 * [LauncherModel.nowPlaying] and drives it from [LauncherModel.playPause], [LauncherModel.skipNext] and
 * [LauncherModel.skipPrevious]. Prefers a session that is playing, else the most recent paused one.
 *
 * Reading other apps' sessions needs [MediaListener] to be an enabled notification listener; without it
 * [LauncherModel.mediaAccess] is false and nothing is shown (DESIGN §10).
 */
class Media(private val m: LauncherModel) {
    private val context = m.context
    private val sessionManager = context.getSystemService(MediaSessionManager::class.java)
    private val listener = ComponentName(context, MediaListener::class.java)
    private val main = Handler(Looper.getMainLooper())
    private var sessions: List<Session> = emptyList()
    private var started = false

    /** A session's controller and what to show for it, kept current by its callbacks (no call into the app per read). */
    private inner class Session(val controller: MediaController) : MediaController.Callback() {
        private var metadata: MediaMetadata? = null
        private var state: PlaybackState? = null
        var shown: NowPlaying? = null

        init {
            // Listen first, then read: a change in between arrives later on the main thread and wins.
            controller.registerCallback(this, main)
            metadata = controller.metadata
            state = controller.playbackState
            shown = read()
        }

        private fun read() = nowPlayingOf(label(controller.packageName), metadata, state)
        override fun onMetadataChanged(md: MediaMetadata?) { metadata = md; shown = read(); publish() }
        override fun onPlaybackStateChanged(s: PlaybackState?) { state = s; shown = read(); publish() }
        override fun onSessionDestroyed() { state = null; shown = null; publish() }
    }

    private val sessionsChanged = MediaSessionManager.OnActiveSessionsChangedListener { track(it.orEmpty()) }

    init {
        m.playPause = {
            active()?.let { s ->
                val t = s.controller.transportControls
                if (s.shown?.isPlaying == true) t.pause() else t.play()
            }
        }
        m.skipNext = { active()?.controller?.transportControls?.skipToNext() }
        m.skipPrevious = { active()?.controller?.transportControls?.skipToPrevious() }
    }

    fun start() {
        if (started) return
        started = true
        // Access granted or revoked while we run (install.sh): start over with the new answer.
        MediaListener.onAccessChanged = { main.post { if (started) { stop(); start() } } }
        val granted = runCatching {
            context.getSystemService(NotificationManager::class.java).isNotificationListenerAccessGranted(listener)
        }.getOrDefault(false)
        val controllers = if (!granted) null else runCatching {
            sessionManager.addOnActiveSessionsChangedListener(sessionsChanged, listener, main)
            sessionManager.getActiveSessions(listener)
        }.getOrNull()
        m.mediaAccess.value = controllers != null
        track(controllers.orEmpty())
    }

    fun stop() {
        if (!started) return
        started = false
        MediaListener.onAccessChanged = {}
        runCatching { sessionManager.removeOnActiveSessionsChangedListener(sessionsChanged) }
        track(emptyList())
    }

    private fun track(controllers: List<MediaController>) {
        sessions.forEach { it.controller.unregisterCallback(it) }
        sessions = controllers.filter { it.packageName != context.packageName }
            .map(::Session)
        publish()
    }

    /** The system lists sessions most recent first. */
    private fun active(): Session? =
        sessions.firstOrNull { it.shown?.isPlaying == true } ?: sessions.firstOrNull { it.shown != null }

    private fun publish() { m.nowPlaying.value = active()?.shown }

    /** The name the Apps screen shows for [pkg], else the system's. */
    private fun label(pkg: String): String =
        m.apps.apps.value.firstOrNull { it.packageName == pkg }?.label
            ?: runCatching {
                val pm = context.packageManager
                pm.getApplicationLabel(pm.getApplicationInfo(pkg, 0)).toString()
            }.getOrDefault(pkg)
}

/** States in which a session has nothing to show. */
private val GONE = setOf(PlaybackState.STATE_NONE, PlaybackState.STATE_STOPPED, PlaybackState.STATE_ERROR)

/** States whose position moves on its own. */
private val ADVANCING = setOf(PlaybackState.STATE_PLAYING, PlaybackState.STATE_FAST_FORWARDING, PlaybackState.STATE_REWINDING)

/**
 * What the launcher shows for a session from [app], or null when there's nothing to show: no title, or stopped.
 * Every live state but paused counts as playing, so buffering still offers Pause.
 */
fun nowPlayingOf(app: String, md: MediaMetadata?, st: PlaybackState?): NowPlaying? {
    if (md == null || st == null || st.state in GONE) return null
    val title = md.text(MediaMetadata.METADATA_KEY_TITLE, MediaMetadata.METADATA_KEY_DISPLAY_TITLE) ?: return null
    val known = st.position >= 0 // PlaybackState.PLAYBACK_POSITION_UNKNOWN is -1
    return NowPlaying(
        sourceApp = app,
        title = title,
        artist = md.text(
            MediaMetadata.METADATA_KEY_ARTIST,
            MediaMetadata.METADATA_KEY_ALBUM_ARTIST,
            MediaMetadata.METADATA_KEY_DISPLAY_SUBTITLE,
        ).orEmpty(),
        isPlaying = st.state != PlaybackState.STATE_PAUSED,
        positionMs = if (known) st.position else 0,
        durationMs = md.getLong(MediaMetadata.METADATA_KEY_DURATION).coerceAtLeast(0),
        artwork = md.getBitmap(MediaMetadata.METADATA_KEY_ART)
            ?: md.getBitmap(MediaMetadata.METADATA_KEY_ALBUM_ART)
            ?: md.getBitmap(MediaMetadata.METADATA_KEY_DISPLAY_ICON),
        readAt = if (known) st.lastPositionUpdateTime else 0,
        speed = if (st.state in ADVANCING) st.playbackSpeed else 0f,
    )
}

private fun MediaMetadata.text(vararg keys: String): String? =
    keys.firstNotNullOfOrNull { getString(it)?.trim()?.takeIf(String::isNotEmpty) }
