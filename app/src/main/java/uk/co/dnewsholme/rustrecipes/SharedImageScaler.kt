package uk.co.dnewsholme.rustrecipes

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import androidx.core.graphics.scale
import java.io.ByteArrayOutputStream
import kotlin.math.max

/**
 * Downscales large shared photos/screenshots before Base64-encoding them across the WebView
 * bridge so cookbook pages import quickly without risking OOM or JS evaluation limits.
 */
object SharedImageScaler {
    const val MAX_DIMENSION_PX = 1600
    const val MAX_RAW_BYTES = 1_500_000
    private const val JPEG_QUALITY = 85

    fun computeSampleSize(width: Int, height: Int, maxDim: Int = MAX_DIMENSION_PX): Int {
        if (width <= 0 || height <= 0 || maxDim <= 0) return 1
        var sample = 1
        var largest = max(width, height)
        while (largest / sample > maxDim) {
            sample *= 2
        }
        return sample
    }

    fun prepareForBridge(bytes: ByteArray, mimeType: String): Pair<ByteArray, String> {
        if (bytes.size <= MAX_RAW_BYTES) return bytes to mimeType
        return try {
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
            if (bounds.outWidth <= 0 || bounds.outHeight <= 0) {
                return bytes to mimeType
            }
            val decodeOpts = BitmapFactory.Options().apply {
                inSampleSize = computeSampleSize(bounds.outWidth, bounds.outHeight, MAX_DIMENSION_PX)
            }
            val decoded = BitmapFactory.decodeByteArray(bytes, 0, bytes.size, decodeOpts)
                ?: return bytes to mimeType

            val largest = max(decoded.width, decoded.height)
            val finalBitmap = if (largest > MAX_DIMENSION_PX) {
                val scale = MAX_DIMENSION_PX.toFloat() / largest.toFloat()
                val targetW = max(1, (decoded.width * scale).toInt())
                val targetH = max(1, (decoded.height * scale).toInt())
                decoded.scale(targetW, targetH).also {
                    if (it !== decoded) decoded.recycle()
                }
            } else {
                decoded
            }

            val out = ByteArrayOutputStream()
            val ok = finalBitmap.compress(Bitmap.CompressFormat.JPEG, JPEG_QUALITY, out)
            finalBitmap.recycle()
            if (ok && out.size() > 0) {
                out.toByteArray() to "image/jpeg"
            } else {
                bytes to mimeType
            }
        } catch (_: Exception) {
            bytes to mimeType
        }
    }
}
