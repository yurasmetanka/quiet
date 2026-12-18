package app.quiet.launcher.data

import android.content.Context
import android.graphics.Bitmap
import android.graphics.ImageDecoder
import android.net.Uri
import android.util.LruCache
import androidx.core.graphics.drawable.toBitmap
import androidx.palette.graphics.Palette
import java.io.ByteArrayOutputStream
import java.net.HttpURLConnection
import java.net.URL
import java.nio.ByteBuffer
import java.util.Collections
import java.util.WeakHashMap

/* Colour from what's on (DESIGN §8): where the glow's colour comes from. The theme clamp is in ui/Glow.kt. */

/** What the glow takes its colour from: an app (its TV banner, else its icon) or an artwork. */
sealed interface GlowArt {
    data class App(val pkg: String) : GlowArt
    /** Compared by identity: a session keeps the same bitmap until the track changes. */
    data class Image(val bitmap: Bitmap) : GlowArt
    /** A Continue item's poster or thumbnail, as its app wrote it (content:// or https://); loaded only for the glow. */
    data class Link(val uri: String) : GlowArt
}

/**
 * The colour of each [GlowArt], extracted once: per package for apps (until the app changes), per link for Continue
 * artworks, per bitmap for now-playing artworks (dropped with the bitmap). [of] reads the package manager, the content
 * resolver or the network, and the pixels, so call it off the main thread.
 */
class GlowColours(private val context: Context) {
    private val apps = LruCache<String, Int>(64)
    private val links = LruCache<String, Int>(64)
    private val images = Collections.synchronizedMap(WeakHashMap<Bitmap, Int>())

    /** An app's banner or icon as a small bitmap; tests replace it. */
    var appArt: (String) -> Bitmap? = { appBanner(context, it) }
    /** A Continue item's artwork as a small bitmap; tests replace it. */
    var linkArt: (String) -> Bitmap? = { loadArtwork(context, it) }

    /** The art's colour (opaque RGB), or null when it has none: no banner or icon, or nothing but black and white. */
    fun of(art: GlowArt): Int? {
        val c = when (art) {
            is GlowArt.App -> apps.colourOf(art.pkg, appArt) ?: return null
            is GlowArt.Link -> links.colourOf(art.uri, linkArt) ?: return null
            is GlowArt.Image -> images[art.bitmap] ?: (extractColour(art.bitmap) ?: NONE).also { images[art.bitmap] = it }
        }
        return c.takeIf { it != NONE }
    }

    /**
     * The cached colour for [key], else [load]'s, remembered. Art that can't be loaded (an app mid-update, the network
     * down) isn't remembered: the next look tries again.
     */
    private fun LruCache<String, Int>.colourOf(key: String, load: (String) -> Bitmap?): Int? =
        get(key) ?: load(key)?.let { b -> (extractColour(b) ?: NONE).also { put(key, it) } }

    /** [pkg] was installed, updated or removed: its banner may have changed. */
    fun forget(pkg: String) { apps.remove(pkg) }

    private companion object { const val NONE = 0 } // every real result is opaque
}

/**
 * The image's vibrant colour, else its dominant one (androidx.palette), ignoring near-black and near-white. Null when
 * it has neither, or can't be read (recycled under us, out of memory): the launcher is the home screen, it never
 * crashes over a glow.
 */
fun extractColour(b: Bitmap): Int? = runCatching {
    if (b.isRecycled) return null
    // Palette reads pixels, which hardware bitmaps don't allow.
    val src = if (b.config == Bitmap.Config.HARDWARE) b.copy(Bitmap.Config.ARGB_8888, false) ?: return null else b
    // Not Palette's default filter: it also drops skin tones, and with them amber and orange banners.
    val p = Palette.from(src).clearFilters().addFilter { _, hsl -> hsl[2] in 0.05f..0.95f }.generate()
    (p.vibrantSwatch ?: p.dominantSwatch)?.rgb
}.getOrNull()

/** The app's TV banner (its launcher activity's, else the app's), else its icon, at most 160 px wide. */
fun appBanner(context: Context, pkg: String): Bitmap? = runCatching {
    val pm = context.packageManager
    val component = (pm.getLeanbackLaunchIntentForPackage(pkg) ?: pm.getLaunchIntentForPackage(pkg))?.component
    val d = component?.let { pm.getActivityBanner(it) ?: pm.getActivityIcon(it) } ?: pm.getApplicationIcon(pkg)
    val w = d.intrinsicWidth.takeIf { it > 0 } ?: 160
    val h = d.intrinsicHeight.takeIf { it > 0 } ?: 90
    val scale = minOf(1f, 160f / maxOf(w, h))
    d.toBitmap((w * scale).toInt().coerceAtLeast(1), (h * scale).toInt().coerceAtLeast(1), Bitmap.Config.ARGB_8888)
}.getOrNull()

/** Longest side of the bitmaps colours are taken from: plenty for a palette, cheap to decode. */
private const val ART_PX = 160
/** A poster bigger than this isn't downloaded for a glow. */
private const val MAX_DOWNLOAD = 4 shl 20

/**
 * A Continue item's artwork (content://, android.resource:// or https://), decoded at most [ART_PX] on its longer side.
 * Null when it can't be read or isn't one of those.
 */
fun loadArtwork(context: Context, uri: String): Bitmap? = runCatching {
    val u = Uri.parse(uri)
    val source = when (u.scheme) {
        "content", "android.resource" -> ImageDecoder.createSource(context.contentResolver, u)
        "https" -> ImageDecoder.createSource(ByteBuffer.wrap(download(uri) ?: return null))
        else -> return null
    }
    ImageDecoder.decodeBitmap(source) { decoder, info, _ ->
        val scale = minOf(1f, ART_PX.toFloat() / maxOf(info.size.width, info.size.height))
        decoder.setTargetSize((info.size.width * scale).toInt().coerceAtLeast(1), (info.size.height * scale).toInt().coerceAtLeast(1))
        decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE // Palette reads the pixels
    }
}.getOrNull()

/** The body of an HTTP 200 at [url], or null: another status, or more than [MAX_DOWNLOAD] bytes. */
private fun download(url: String): ByteArray? {
    val c = URL(url).openConnection() as HttpURLConnection
    try {
        c.connectTimeout = 10_000
        c.readTimeout = 10_000
        if (c.responseCode != HttpURLConnection.HTTP_OK || c.contentLengthLong > MAX_DOWNLOAD) return null
        val out = ByteArrayOutputStream()
        c.inputStream.use { input ->
            val buf = ByteArray(16 shl 10)
            while (true) {
                val n = input.read(buf)
                if (n < 0) break
                out.write(buf, 0, n)
                if (out.size() > MAX_DOWNLOAD) return null
            }
        }
        return out.toByteArray()
    } finally {
        c.disconnect()
    }
}
