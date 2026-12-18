package app.quiet.launcher

import android.app.Application
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.MainScope

class QuietApp : Application() {
    /** One model per process, so focus and data survive activity re-creation. */
    private var model: LauncherModel? = null
    val appScope: CoroutineScope = MainScope()

    @Suppress("UNUSED_PARAMETER")
    fun model(scope: CoroutineScope): LauncherModel = model ?: LauncherModel(this, appScope).also { model = it }
}
