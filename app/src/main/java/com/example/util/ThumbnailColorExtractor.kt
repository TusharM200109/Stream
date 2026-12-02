package com.example.util

import android.content.Context
import android.graphics.Bitmap
import android.graphics.drawable.BitmapDrawable
import android.util.LruCache
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.toArgb
import coil.imageLoader
import coil.request.ImageRequest
import coil.request.SuccessResult
import coil.size.Scale
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sin

data class SongDynamicPalette(
    val sourceUrl: String,
    val dominantHue: Float,
    val accentColor: Color,
    val onAccentColor: Color,
    val primaryContainerDark: Color,
    val onPrimaryContainerDark: Color,
    val backdropTopDark: Color,
    val backdropMidDark: Color,
    val backdropBottomDark: Color,
    val surfaceDark: Color,
    val surfaceContainerLowDark: Color,
    val surfaceContainerDark: Color,
    val surfaceContainerHighDark: Color,
    val surfaceContainerHighestDark: Color,
    val outlineDark: Color,
    val accentColorLight: Color,
    val primaryContainerLight: Color,
    val onPrimaryContainerLight: Color,
    val backgroundLight: Color,
    val surfaceLight: Color,
    val surfaceContainerLowLight: Color,
    val surfaceContainerLight: Color,
    val surfaceContainerHighLight: Color,
    val outlineLight: Color
)

object ThumbnailColorExtractor {

    private val cache = LruCache<String, SongDynamicPalette>(48)

    suspend fun extractPalette(context: Context, imageUrl: String): SongDynamicPalette? {
        val cleanUrl = imageUrl.trim()
        if (cleanUrl.isBlank()) return null
        cache.get(cleanUrl)?.let { return it }

        return withContext(Dispatchers.IO) {
            val loadedBitmap = runCatching {
                val request = ImageRequest.Builder(context.applicationContext)
                    .data(cleanUrl)
                    .size(72, 72)
                    .scale(Scale.FILL)
                    .allowHardware(false)
                    .build()
                val result = context.applicationContext.imageLoader.execute(request)
                val drawable = (result as? SuccessResult)?.drawable
                (drawable as? BitmapDrawable)?.bitmap
            }.getOrNull() ?: return@withContext null

            val swBitmap = if (loadedBitmap.config == Bitmap.Config.ARGB_8888) {
                loadedBitmap
            } else {
                runCatching { loadedBitmap.copy(Bitmap.Config.ARGB_8888, false) }.getOrNull()
                    ?: return@withContext null
            }

            val width = swBitmap.width.coerceAtLeast(1)
            val height = swBitmap.height.coerceAtLeast(1)
            val pixels = IntArray(width * height)
            swBitmap.getPixels(pixels, 0, width, 0, 0, width, height)

            val palette = extractPaletteFromPixels(cleanUrl, pixels)
            if (palette != null) {
                cache.put(cleanUrl, palette)
            }
            palette
        }
    }

    internal fun extractPaletteFromPixels(sourceUrl: String, pixels: IntArray): SongDynamicPalette? {
        if (pixels.isEmpty()) return null

        val bucketCount = 36
        val hueWeights = FloatArray(bucketCount)
        val satSums = FloatArray(bucketCount)
        val valSums = FloatArray(bucketCount)
        val counts = IntArray(bucketCount)

        var totalR = 0L
        var totalG = 0L
        var totalB = 0L
        var visibleCount = 0

        for (px in pixels) {
            val alpha = (px ushr 24) and 0xFF
            if (alpha < 128) continue
            val r = (px ushr 16) and 0xFF
            val g = (px ushr 8) and 0xFF
            val b = px and 0xFF

            totalR += r
            totalG += g
            totalB += b
            visibleCount++

            val hsv = rgbToHsv(r, g, b)
            val h = hsv[0]
            val s = hsv[1]
            val v = hsv[2]

            if (v < 0.08f || (v > 0.96f && s < 0.10f)) continue

            val bucket = ((h / 10f).toInt()).coerceIn(0, bucketCount - 1)
            val vibranceWeight = 0.28f + s * 1.15f
            val brightnessWeight = if (v in 0.18f..0.88f) 1.0f else 0.55f
            val weight = vibranceWeight * brightnessWeight

            hueWeights[bucket] += weight
            satSums[bucket] += s * weight
            valSums[bucket] += v * weight
            counts[bucket] += 1
        }

        if (visibleCount == 0) return null

        var bestBucket = -1
        var bestWeight = -1f
        for (i in 0 until bucketCount) {
            if (hueWeights[i] > bestWeight) {
                bestWeight = hueWeights[i]
                bestBucket = i
            }
        }

        val (winningHue, winningSat) = if (bestBucket >= 0 && bestWeight > 0f) {
            // Circular blend with adjacent buckets for smooth hue extraction
            var sinSum = 0.0
            var cosSum = 0.0
            var wSum = 0f
            var sWeightedSum = 0f
            for (delta in -1..1) {
                val bIdx = (bestBucket + delta + bucketCount) % bucketCount
                val w = hueWeights[bIdx]
                if (w > 0f) {
                    val angle = Math.toRadians((bIdx * 10f + 5f).toDouble())
                    sinSum += sin(angle) * w
                    cosSum += cos(angle) * w
                    wSum += w
                    sWeightedSum += satSums[bIdx]
                }
            }
            val blendedDeg = ((Math.toDegrees(kotlin.math.atan2(sinSum, cosSum)) + 360.0) % 360.0).toFloat()
            val avgSat = if (wSum > 0f) (sWeightedSum / wSum) else 0.35f
            blendedDeg to avgSat
        } else {
            val avgR = (totalR / visibleCount).toInt()
            val avgG = (totalG / visibleCount).toInt()
            val avgB = (totalB / visibleCount).toInt()
            val fallbackHsv = rgbToHsv(avgR, avgG, avgB)
            fallbackHsv[0] to fallbackHsv[1]
        }

        val tintedSat = winningSat.coerceIn(0.16f, 0.56f)
        val backdropSat = winningSat.coerceIn(0.14f, 0.40f)

        // Rich atmospheric dark surfaces inspired by Music player album-art tinting
        val backdropTopDark = hsvColor(winningHue, backdropSat, 0.30f)
        val backdropMidDark = hsvColor(winningHue, backdropSat * 0.92f, 0.21f)
        val backdropBottomDark = hsvColor(winningHue, backdropSat * 0.85f, 0.13f)

        val surfaceDark = hsvColor(winningHue, backdropSat * 0.85f, 0.16f)
        val surfaceContainerLowDark = hsvColor(winningHue, backdropSat * 0.85f, 0.18f)
        val surfaceContainerDark = hsvColor(winningHue, backdropSat * 0.90f, 0.24f)
        val surfaceContainerHighDark = hsvColor(winningHue, backdropSat * 0.92f, 0.30f)
        val surfaceContainerHighestDark = hsvColor(winningHue, backdropSat * 0.95f, 0.37f)
        val outlineDark = hsvColor(winningHue, backdropSat * 0.65f, 0.44f)

        val accentDark = hsvColor(
            hue = winningHue,
            sat = max(tintedSat, 0.48f).coerceAtMost(0.84f),
            value = 0.90f
        )
        val onAccentDark = if (accentDark.luminance() > 0.42f) Color(0xFF0E1416) else Color.White
        val primaryContainerDark = hsvColor(winningHue, backdropSat.coerceAtLeast(0.28f), 0.34f)
        val onPrimaryContainerDark = hsvColor(winningHue, 0.20f, 0.96f)

        // Cohesive Light theme synced to the same song thumbnail hue
        val lightBg = hsvColor(winningHue, (backdropSat * 0.22f).coerceIn(0.05f, 0.12f), 0.97f)
        val lightSurface = hsvColor(winningHue, (backdropSat * 0.16f).coerceIn(0.03f, 0.09f), 0.99f)
        val lightContainerLow = hsvColor(winningHue, (backdropSat * 0.24f).coerceIn(0.06f, 0.13f), 0.95f)
        val lightContainer = hsvColor(winningHue, (backdropSat * 0.30f).coerceIn(0.08f, 0.16f), 0.91f)
        val lightContainerHigh = hsvColor(winningHue, (backdropSat * 0.35f).coerceIn(0.10f, 0.20f), 0.86f)
        val outlineLight = hsvColor(winningHue, (backdropSat * 0.35f).coerceIn(0.10f, 0.22f), 0.72f)
        val accentLight = hsvColor(
            hue = winningHue,
            sat = max(tintedSat, 0.52f).coerceAtMost(0.88f),
            value = 0.56f
        )
        val primaryContainerLight = hsvColor(winningHue, (tintedSat * 0.55f).coerceIn(0.18f, 0.36f), 0.88f)
        val onPrimaryContainerLight = hsvColor(winningHue, 0.50f, 0.22f)

        return SongDynamicPalette(
            sourceUrl = sourceUrl,
            dominantHue = winningHue,
            accentColor = accentDark,
            onAccentColor = onAccentDark,
            primaryContainerDark = primaryContainerDark,
            onPrimaryContainerDark = onPrimaryContainerDark,
            backdropTopDark = backdropTopDark,
            backdropMidDark = backdropMidDark,
            backdropBottomDark = backdropBottomDark,
            surfaceDark = surfaceDark,
            surfaceContainerLowDark = surfaceContainerLowDark,
            surfaceContainerDark = surfaceContainerDark,
            surfaceContainerHighDark = surfaceContainerHighDark,
            surfaceContainerHighestDark = surfaceContainerHighestDark,
            outlineDark = outlineDark,
            accentColorLight = accentLight,
            primaryContainerLight = primaryContainerLight,
            onPrimaryContainerLight = onPrimaryContainerLight,
            backgroundLight = lightBg,
            surfaceLight = lightSurface,
            surfaceContainerLowLight = lightContainerLow,
            surfaceContainerLight = lightContainer,
            surfaceContainerHighLight = lightContainerHigh,
            outlineLight = outlineLight
        )
    }

    internal fun rgbToHsv(r: Int, g: Int, b: Int): FloatArray {
        val rf = r / 255f
        val gf = g / 255f
        val bf = b / 255f
        val maxC = max(rf, max(gf, bf))
        val minC = min(rf, min(gf, bf))
        val delta = maxC - minC

        val hue = when {
            delta < 1e-5f -> 0f
            maxC == rf -> 60f * (((gf - bf) / delta) % 6f)
            maxC == gf -> 60f * (((bf - rf) / delta) + 2f)
            else -> 60f * (((rf - gf) / delta) + 4f)
        }.let { if (it < 0f) it + 360f else it }

        val sat = if (maxC < 1e-5f) 0f else (delta / maxC)
        return floatArrayOf(hue, sat, maxC)
    }

    internal fun hsvColor(hue: Float, sat: Float, value: Float): Color {
        val h = ((hue % 360f) + 360f) % 360f
        val s = sat.coerceIn(0f, 1f)
        val v = value.coerceIn(0f, 1f)
        val c = v * s
        val x = c * (1f - kotlin.math.abs((h / 60f) % 2f - 1f))
        val m = v - c

        val (r1, g1, b1) = when {
            h < 60f -> Triple(c, x, 0f)
            h < 120f -> Triple(x, c, 0f)
            h < 180f -> Triple(0f, c, x)
            h < 240f -> Triple(0f, x, c)
            h < 300f -> Triple(x, 0f, c)
            else -> Triple(c, 0f, x)
        }
        val r = ((r1 + m) * 255f).roundToInt().coerceIn(0, 255)
        val g = ((g1 + m) * 255f).roundToInt().coerceIn(0, 255)
        val b = ((b1 + m) * 255f).roundToInt().coerceIn(0, 255)
        return Color(
            red = r / 255f,
            green = g / 255f,
            blue = b / 255f,
            alpha = 1f
        )
    }

    fun toArgbInt(color: Color): Int = color.toArgb()
}
