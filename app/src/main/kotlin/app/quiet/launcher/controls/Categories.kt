package app.quiet.launcher.controls

import app.quiet.launcher.LauncherModel
import app.quiet.launcher.ui.Category

/**
 * The Controls categories, top to bottom (DESIGN §6.2). Each lives in its own file so features can be built
 * independently. A category builder must be cheap: it runs on every recomposition of Controls, so read cached
 * state, never do I/O here.
 */
fun allCategories(m: LauncherModel): List<Category> = listOfNotNull(
    soundAndPicture(m),
    watchFrom(m),
    livingRoom(m),
    nowPlaying(m),
    appearance(m),
    update(m),
)
