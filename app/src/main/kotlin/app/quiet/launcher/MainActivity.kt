package app.quiet.launcher

import android.content.Intent
import android.os.Bundle
import android.view.KeyEvent
import androidx.activity.ComponentActivity
import androidx.activity.OnBackPressedCallback
import androidx.activity.compose.setContent
import androidx.lifecycle.lifecycleScope
import app.quiet.launcher.ui.QuietRoot

class MainActivity : ComponentActivity() {
    private lateinit var model: LauncherModel

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        model = (application as QuietApp).model(lifecycleScope)
        // Back is a key like any other here; Home ignores it (DESIGN §3). Never finish the launcher.
        onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) { override fun handleOnBackPressed() {} })
        setContent { QuietRoot(model) }
    }

    override fun onStart() { super.onStart(); model.start() }
    override fun onStop() { model.stop(); super.onStop() }
    override fun onResume() { super.onResume(); model.resume() }
    override fun onPause() { model.pause(); super.onPause() }
    override fun onWindowFocusChanged(hasFocus: Boolean) { super.onWindowFocusChanged(hasFocus); model.focusChanged(hasFocus) }

    /** Home pressed, in Quiet or in another app: go to Home, focus the first favourite. */
    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        if (intent.hasCategory(Intent.CATEGORY_HOME)) model.goHome(inFront = hasWindowFocus())
    }

    /** Every key goes through the model first, so dimming, screen-off and media keys work on any screen. */
    override fun dispatchKeyEvent(event: KeyEvent): Boolean =
        model.onKey(event) || super.dispatchKeyEvent(event)
}
