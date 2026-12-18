package app.quiet.launcher

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.net.Uri
import android.os.ParcelFileDescriptor
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.core.graphics.ColorUtils
import androidx.test.core.app.ApplicationProvider
import app.quiet.launcher.data.GlowArt
import app.quiet.launcher.data.extractColour
import app.quiet.launcher.data.loadArtwork
import app.quiet.launcher.ui.Dpad
import app.quiet.launcher.ui.GLOW_X_CONTROLS
import app.quiet.launcher.ui.QuietRoot
import app.quiet.launcher.ui.clampGlow
import app.quiet.launcher.ui.glowSource
import app.quiet.launcher.ui.textContrastOver
import kotlinx.coroutines.MainScope
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import kotlin.coroutines.EmptyCoroutineContext
import kotlin.math.abs

/** Colour from what's on (DESIGN §8). */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(qualifiers = "w960dp-h540dp-land-xhdpi", sdk = [35])
class GlowTest {
    @get:Rule val rule = createComposeRule()

    private fun hsl(rgb: Int) = FloatArray(3).also { ColorUtils.colorToHSL(rgb, it) }
    private fun rgb(r: Int, g: Int, b: Int) = (0xFF shl 24) or (r shl 16) or (g shl 8) or b
    private fun hueDistance(a: Float, b: Float) = abs(a - b).let { minOf(it, 360 - it) }

    /** Every hue, from dull to vivid and from dark to light. */
    private val inputs = (0 until 360 step 5).flatMap { h ->
        listOf(0.2f, 0.5f, 1f).flatMap { s -> listOf(0.1f, 0.35f, 0.5f, 0.75f, 0.9f).map { l -> ColorUtils.HSLToColor(floatArrayOf(h.toFloat(), s, l)) } }
    }

    // ---------- Clamp ----------

    @Test fun darkGlowsStayInTheirRangeAndKeepTextReadable() {
        for (c in inputs) {
            val out = clampGlow(c, dark = true) ?: continue
            val (h0, s, l) = hsl(out)
            assertTrue("S of ${hex(c)} → ${hex(out)}", s >= 0.45f - 0.01f)
            assertTrue("L of ${hex(c)} → ${hex(out)}", l in 0.30f - 0.01f..0.45f + 0.01f)
            assertTrue("contrast of ${hex(c)} → ${hex(out)}", textContrastOver(out, dark = true) >= 4.5)
            assertTrue("hue of ${hex(c)}", hueDistance(h0, hsl(c)[0]) < 3f)
        }
    }

    @Test fun lightGlowsStayLightAndKeepTextReadable() {
        for (c in inputs) {
            val out = clampGlow(c, dark = false) ?: continue
            val (h0, s, l) = hsl(out)
            assertTrue("S of ${hex(c)} → ${hex(out)}", s >= 0.60f - 0.01f)
            assertTrue("L of ${hex(c)} → ${hex(out)}", l in 0.72f - 0.01f..0.82f + 0.01f)
            assertTrue("contrast of ${hex(c)} → ${hex(out)}", textContrastOver(out, dark = false) >= 4.5)
            assertTrue("hue of ${hex(c)}", hueDistance(h0, hsl(c)[0]) < 3f)
        }
    }

    @Test fun theMocksDarkColoursPassUnchanged() {
        val red = rgb(160, 32, 40) // tokens.json → glow → dark → netflixRed
        assertEquals(hex(red), hex(clampGlow(red, dark = true)!!))
    }

    @Test fun clampsIntoTheRange() {
        // Too light and dull for Dark: down to L 45 %, up to S 45 %.
        val (_, s, l) = hsl(clampGlow(rgb(200, 170, 170), dark = true)!!)
        assertEquals(0.45f, s, 0.01f); assertTrue(l <= 0.45f + 0.005f)
        // Dark red in Light: lifted to L ≥ 72 %, never left dark.
        val (_, s2, l2) = hsl(clampGlow(rgb(160, 32, 40), dark = false)!!)
        assertTrue(s2 >= 0.6f - 0.01f); assertTrue(l2 >= 0.72f - 0.005f)
    }

    @Test fun movesWithinTheRangeWhenTextWouldBeHardToRead() {
        // Pure yellow at Dark's L 45 % / pure blue at Light's L 72 % would leave text.secondary under 4.5:1.
        val yellow = ColorUtils.HSLToColor(floatArrayOf(60f, 1f, 0.45f))
        assertTrue(textContrastOver(yellow, dark = true) < 4.5)
        val y = clampGlow(yellow, dark = true)!!
        assertTrue(textContrastOver(y, dark = true) >= 4.5)
        assertTrue(hsl(y)[2] < 0.45f)
        val blue = ColorUtils.HSLToColor(floatArrayOf(240f, 1f, 0.72f))
        assertTrue(textContrastOver(blue, dark = false) < 4.5)
        val b = clampGlow(blue, dark = false)!!
        assertTrue(textContrastOver(b, dark = false) >= 4.5)
        assertTrue(hsl(b)[2] > 0.72f)
    }

    @Test fun greysHaveNoGlow() {
        for (c in listOf(rgb(128, 128, 128), rgb(16, 16, 16), rgb(240, 240, 240), rgb(40, 40, 52))) {
            assertNull(hex(c), clampGlow(c, dark = true))
            assertNull(hex(c), clampGlow(c, dark = false))
        }
    }

    // ---------- Extraction ----------

    @Test fun takesTheVibrantColourOverTheDominantOne() {
        // Mostly a dull grey-blue, with a vivid red patch.
        val b = Bitmap.createBitmap(100, 100, Bitmap.Config.ARGB_8888)
        Canvas(b).apply {
            drawColor(rgb(70, 74, 84))
            drawRect(0f, 0f, 30f, 30f, Paint().apply { color = rgb(220, 30, 40) })
        }
        val out = extractColour(b)!!
        assertTrue(hex(out), hueDistance(hsl(out)[0], 357f) < 10f && hsl(out)[1] > 0.6f)
    }

    @Test fun fallsBackToTheDominantColour() {
        val out = extractColour(Fixtures.art(rgb(120, 104, 96)))!! // muted brown: not vibrant
        assertTrue(hex(out), abs(hsl(out)[2] - hsl(rgb(120, 104, 96))[2]) < 0.05f)
    }

    @Test fun keepsAmberAndOrange() {
        // Palette's default filter drops skin tones, and Plex's amber with them.
        val out = extractColour(Fixtures.art(rgb(204, 140, 40)))
        assertNotNull(out)
        assertTrue(hueDistance(hsl(out!!)[0], 37f) < 6f)
    }

    @Test fun blackAndWhiteHasNoColour() {
        val b = Bitmap.createBitmap(100, 100, Bitmap.Config.ARGB_8888)
        Canvas(b).apply { drawColor(rgb(0, 0, 0)); drawRect(0f, 0f, 50f, 100f, Paint().apply { color = rgb(255, 255, 255) }) }
        assertNull(extractColour(b))
    }

    @Test fun appColoursAreExtractedOncePerPackage() {
        val m = LauncherModel(ApplicationProvider.getApplicationContext(), MainScope())
        var loads = 0
        m.glow.colours.appArt = { pkg -> loads++; Fixtures.bannerColours[pkg]?.let(Fixtures::art) }
        val netflix = m.glow.colours.of(GlowArt.App("pkg.netflix"))
        assertNotNull(netflix)
        assertEquals(netflix, m.glow.colours.of(GlowArt.App("pkg.netflix")))
        assertEquals(1, loads)
        // No banner isn't remembered (the app may be mid-update): asked again next time.
        assertNull(m.glow.colours.of(GlowArt.App("pkg.unknown")))
        assertNull(m.glow.colours.of(GlowArt.App("pkg.unknown")))
        assertEquals(3, loads)
        // An app that changed is read again.
        m.glow.colours.forget("pkg.netflix")
        m.glow.colours.of(GlowArt.App("pkg.netflix"))
        assertEquals(4, loads)
    }

    @Test fun continueArtworkColoursAreExtractedOncePerLink() {
        val m = LauncherModel(ApplicationProvider.getApplicationContext(), MainScope())
        var loads = 0
        var reachable = false
        m.glow.colours.linkArt = { loads++; if (reachable) Fixtures.art(rgb(30, 90, 160)) else null }
        // Couldn't be loaded (the network was down, say): not remembered, asked again next time.
        val poster = GlowArt.Link("https://img.example/poster.jpg")
        assertNull(m.glow.colours.of(poster))
        reachable = true
        val blue = m.glow.colours.of(poster)
        assertNotNull(blue)
        assertEquals(blue, m.glow.colours.of(poster))
        assertEquals(2, loads)
    }

    @Test fun loadsContinueArtworkSmall() {
        val ctx = ApplicationProvider.getApplicationContext<android.content.Context>()
        val big = Bitmap.createBitmap(1280, 720, Bitmap.Config.ARGB_8888).apply { eraseColor(rgb(30, 90, 160)) }
        val file = java.io.File(ctx.cacheDir, "poster.png")
        file.outputStream().use { big.compress(Bitmap.CompressFormat.PNG, 100, it) }
        ArtProvider.file = file
        Robolectric.setupContentProvider(ArtProvider::class.java, "test.art")
        val b = loadArtwork(ctx, "content://test.art/poster.png")!!
        assertEquals(160, b.width); assertEquals(90, b.height)
        assertTrue(hueDistance(hsl(extractColour(b)!!)[0], hsl(rgb(30, 90, 160))[0]) < 3f)
        // Only what an app can hand over safely: no plain http, no files.
        assertNull(loadArtwork(ctx, "http://img.example/poster.png"))
        assertNull(loadArtwork(ctx, Uri.fromFile(file).toString()))
        assertNull(loadArtwork(ctx, "content://test.art/missing.png"))
    }

    /** Serves [file] for any path but "missing.png", as an app's artwork provider would. */
    class ArtProvider : android.content.ContentProvider() {
        companion object { lateinit var file: java.io.File }
        override fun openFile(uri: Uri, mode: String): ParcelFileDescriptor =
            if (uri.lastPathSegment == "missing.png") throw java.io.FileNotFoundException()
            else ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_ONLY)
        override fun onCreate() = true
        override fun query(u: Uri, p: Array<String>?, s: String?, a: Array<String>?, o: String?): android.database.Cursor? = null
        override fun getType(uri: Uri) = "image/png"
        override fun insert(uri: Uri, values: android.content.ContentValues?): Uri? = null
        override fun delete(uri: Uri, s: String?, a: Array<String>?) = 0
        override fun update(uri: Uri, v: android.content.ContentValues?, s: String?, a: Array<String>?) = 0
    }

    @Test fun anUnreadableArtworkHasNoColour() {
        val b = Fixtures.art(Fixtures.ALBUM_VIOLET).apply { recycle() }
        assertNull(extractColour(b))
    }

    // ---------- Source ----------

    @Test fun theSourceFollowsFocus() {
        val m = LauncherModel(ApplicationProvider.getApplicationContext(), MainScope())
        Fixtures.fill(m)
        assertEquals(GlowArt.App("pkg.netflix"), glowSource(m)!!.art)
        m.dispatch(Dpad.Right)
        assertEquals(GlowArt.App("pkg.youtube"), glowSource(m)!!.art)
        // Continue watching: the item's artwork, else its app's banner.
        m.dispatch(Dpad.Down)
        assertEquals(GlowArt.App("pkg.netflix"), glowSource(m)!!.art)
        val poster = "content://pkg.netflix.art/poster/1"
        m.continueWatching.value = Fixtures.cont.mapIndexed { i, c -> if (i == 0) c.copy(artworkUri = poster) else c }
        assertEquals(GlowArt.Link(poster), glowSource(m)!!.art)
        // Mini player: the now-playing artwork, none without one.
        repeat(4) { m.dispatch(Dpad.Right) }
        assertNull(glowSource(m))
        val album = Fixtures.art(Fixtures.ALBUM_VIOLET)
        m.nowPlaying.value = Fixtures.playing.copy(artwork = album)
        assertEquals(GlowArt.Image(album), glowSource(m)!!.art)
        // Apps: the focused app.
        m.dispatch(Dpad.Down)
        m.appsScreen.index = 13
        assertEquals(GlowArt.App("pkg.plex"), glowSource(m)!!.art)
        // Controls: the now-playing artwork, else no glow.
        m.dispatch(Dpad.Back); m.dispatch(Dpad.Up); m.dispatch(Dpad.Up)
        assertEquals(Screen.Controls, m.screen.value)
        assertEquals(GlowArt.Image(album), glowSource(m)!!.art)
        m.nowPlaying.value = null
        assertNull(glowSource(m))
    }

    @Test fun theSourceFollowsAShorterFavouritesRow() {
        val m = LauncherModel(ApplicationProvider.getApplicationContext(), MainScope())
        Fixtures.fill(m)
        repeat(5) { m.dispatch(Dpad.Right) } // the last favourite, Max
        assertEquals(GlowArt.App(Fixtures.favourites[5]), glowSource(m)!!.art)
        m.prefs.toggleFavourite(Fixtures.favourites[5]) // removed in Apps: Home's focus falls back to Prime Video
        assertEquals(GlowArt.App(Fixtures.favourites[4]), glowSource(m)!!.art)
    }

    // ---------- Layer ----------

    private fun showing(): LauncherModel {
        val m = LauncherModel(ApplicationProvider.getApplicationContext(), MainScope())
        Fixtures.fill(m)
        m.nowPlaying.value = Fixtures.playing.copy(artwork = Fixtures.art(Fixtures.ALBUM_VIOLET))
        m.prefs.update { it.copy(theme = app.quiet.launcher.data.ThemeMode.Dark, colourFromWhatsOn = true) }
        m.glow.work = EmptyCoroutineContext
        m.glow.colours.appArt = { pkg -> Fixtures.bannerColours[pkg]?.let(Fixtures::art) }
        rule.mainClock.autoAdvance = false
        rule.setContent { QuietRoot(m) }
        return m
    }

    private fun expected(pkg: String) = clampGlow(extractColour(Fixtures.art(Fixtures.bannerColours.getValue(pkg)))!!, dark = true)

    @Test fun changesOnlyOnceFocusRests() {
        val m = showing()
        rule.mainClock.advanceTimeBy(300)
        assertEquals(expected("pkg.netflix"), m.glow.shown?.rgb)
        // Scrolling along the row: each move restarts the 250 ms wait.
        m.dispatch(Dpad.Right); rule.mainClock.advanceTimeBy(200)
        m.dispatch(Dpad.Right); rule.mainClock.advanceTimeBy(200)
        assertEquals(expected("pkg.netflix"), m.glow.shown?.rgb)
        rule.mainClock.advanceTimeBy(100)
        assertEquals(expected("pkg.plex"), m.glow.shown?.rgb)
    }

    @Test fun sitsUnderTheFocusedItem() {
        val m = showing()
        rule.mainClock.advanceTimeBy(300)
        assertEquals(0.15f, m.glow.shown!!.x, 0.001f) // Netflix, at the left margin: clamped
        m.dispatch(Dpad.Right); m.dispatch(Dpad.Right); m.dispatch(Dpad.Right) // Spotify
        rule.mainClock.advanceTimeBy(400)
        val spotify = rule.onNodeWithText("Spotify").fetchSemanticsNode().boundsInRoot
        assertEquals(spotify.center.x / 1920f, m.glow.shown!!.x, 0.005f)
        // Controls: on the right, from the album.
        m.dispatch(Dpad.Up)
        rule.mainClock.advanceTimeBy(400)
        assertEquals(GLOW_X_CONTROLS, m.glow.shown!!.x)
    }

    @Test fun offMeansNoGlow() {
        val m = showing()
        rule.mainClock.advanceTimeBy(300)
        assertNotNull(m.glow.shown)
        m.prefs.update { it.copy(colourFromWhatsOn = false) }
        rule.mainClock.advanceTimeBy(300)
        assertNull(m.glow.shown)
    }

    private fun hex(c: Int) = "#%06X".format(c and 0xFFFFFF)
}
