package com.mtrupiano.musicka.ui.components

import androidx.compose.animation.animateColorAsState
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.platform.LocalContext
import coil3.SingletonImageLoader
import coil3.request.CachePolicy
import coil3.request.ImageRequest
import coil3.request.allowHardware
import coil3.toBitmap
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlin.math.abs

/** The colour a cover is mostly made of, as a hue in degrees and a saturation from 0 to 1. */
data class CoverColor(val hue: Float, val saturation: Float) {
    companion object {
        private const val BUCKETS = 24
        private const val MIN_COLORFULNESS = 0.06f

        /** The most prominent colour among ARGB [pixels], or null if they're all more or less grey. */
        fun of(pixels: IntArray): CoverColor? {
            if (pixels.isEmpty()) return null
            // Pixels are grouped by hue, and count for more the more colourful they are.
            val weights = FloatArray(BUCKETS)
            val sums = Array(BUCKETS) { FloatArray(3) }
            for (p in pixels) {
                val r = (p shr 16 and 0xFF) / 255f
                val g = (p shr 8 and 0xFF) / 255f
                val b = (p and 0xFF) / 255f
                val chroma = maxOf(r, g, b) - minOf(r, g, b)
                if (chroma == 0f) continue
                val bucket = (hue(r, g, b) / 360f * BUCKETS).toInt().coerceIn(0, BUCKETS - 1)
                weights[bucket] += chroma
                sums[bucket][0] += r * chroma
                sums[bucket][1] += g * chroma
                sums[bucket][2] += b * chroma
            }
            if (weights.sum() / pixels.size < MIN_COLORFULNESS) return null
            val best = weights.indices.maxBy { weights[it] }
            val (r, g, b) = sums[best].map { it / weights[best] }
            val max = maxOf(r, g, b)
            val min = minOf(r, g, b)
            val saturation = (max - min) / (1f - abs(max + min - 1f)).coerceAtLeast(0.001f)
            return CoverColor(hue(r, g, b), saturation.coerceIn(0f, 1f))
        }

        private fun hue(r: Float, g: Float, b: Float): Float {
            val max = maxOf(r, g, b)
            val chroma = max - minOf(r, g, b)
            if (chroma == 0f) return 0f
            val sector = when (max) {
                r -> (g - b) / chroma
                g -> (b - r) / chroma + 2f
                else -> (r - g) / chroma + 4f
            }
            return (sector * 60f + 360f) % 360f
        }
    }
}

internal fun contrast(a: Color, b: Color): Float {
    val (dark, light) = listOf(a.luminance(), b.luminance()).sorted()
    return (light + 0.05f) / (dark + 0.05f)
}

/** Colours for a screen about one cover: [scheme] with its accents replaced, and a [tint] for the header's background. */
data class CoverColors(val scheme: ColorScheme, val tint: Color)

/** [cover]'s colours fitted to [base]: as light or dark as it takes for text in and on them to be readable. */
fun coverColors(base: ColorScheme, cover: CoverColor?): CoverColors {
    if (cover == null) return CoverColors(base, base.background)
    val saturation = cover.saturation.coerceIn(0.2f, 0.75f)
    fun shade(lightness: Float) = Color.hsl(cover.hue, saturation, lightness)
    val tint = lerp(base.background, shade(0.5f), 0.25f)
    val darkTheme = base.background.luminance() < 0.5f
    val onAccent = if (darkTheme) shade(0.1f) else Color.White
    val lightnesses = if (darkTheme) 70..95 else 45 downTo 10
    val accent = lightnesses.asSequence().map { shade(it / 100f) }
        .firstOrNull { contrast(it, tint) >= 4.5f && contrast(it, onAccent) >= 4.5f } ?: shade(lightnesses.last / 100f)
    return CoverColors(
        base.copy(primary = accent, onPrimary = onAccent, secondaryContainer = tint, onSecondaryContainer = base.onSurface),
        tint,
    )
}

/** The current theme recoloured to suit the cover at [uri]. Fades in, as the cover has to be read first. */
@Composable
fun rememberCoverColors(uri: String?): CoverColors {
    val context = LocalContext.current
    val cover by produceState<CoverColor?>(null, uri) {
        value = uri?.let {
            // A small copy is plenty. Not cached, so that it's never shown in place of the real thing.
            val request = ImageRequest.Builder(context).data(it).size(64).allowHardware(false).memoryCachePolicy(CachePolicy.DISABLED).build()
            val image = SingletonImageLoader.get(context).execute(request).image ?: return@let null
            withContext(Dispatchers.Default) {
                val bitmap = image.toBitmap()
                val pixels = IntArray(bitmap.width * bitmap.height)
                bitmap.getPixels(pixels, 0, bitmap.width, 0, 0, bitmap.width, bitmap.height)
                CoverColor.of(pixels)
            }
        }
    }
    val target = coverColors(MaterialTheme.colorScheme, cover)
    val primary by animateColorAsState(target.scheme.primary, label = "cover accent")
    val onPrimary by animateColorAsState(target.scheme.onPrimary, label = "on cover accent")
    val container by animateColorAsState(target.scheme.secondaryContainer, label = "cover container")
    val tint by animateColorAsState(target.tint, label = "cover tint")
    return CoverColors(target.scheme.copy(primary = primary, onPrimary = onPrimary, secondaryContainer = container), tint)
}
