package app.quiet.launcher.media

import android.service.notification.NotificationListenerService

/**
 * Exists only so the system lets this app read other apps' media sessions: `MediaSessionManager.getActiveSessions`
 * needs an enabled notification listener. Notifications themselves are ignored.
 *
 * TVs hide the setting for it, so `install.sh` grants it:
 * `cmd notification allow_listener app.quiet.launcher/app.quiet.launcher.media.MediaListener` (keep the class name).
 */
class MediaListener : NotificationListenerService() {
    /** The system binds us once access is granted (or re-granted): start reading sessions without a restart. */
    override fun onListenerConnected() = onAccessChanged()

    override fun onListenerDisconnected() = onAccessChanged()

    companion object {
        /** Set by [Media] while it runs. Called on the main thread. */
        var onAccessChanged: () -> Unit = {}
    }
}
