package com.ujsbox.app.ui.feedback

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream
import kotlin.math.max
import kotlin.math.roundToInt

private const val MAX_ATTACHMENT_BYTES = 295 * 1024
private const val INITIAL_MAX_DIMENSION = 1600
private const val MIN_DIMENSION = 480

internal data class PreparedFeedbackAttachment(
    val bytes: ByteArray,
    val contentType: String = "image/jpeg",
)

internal class FeedbackAttachmentException(val userMessage: String) : Exception(userMessage)

/**
 * Decodes and re-encodes a picked image to JPEG so all EXIF/GPS metadata is stripped
 * and the resulting payload stays strictly within the relay D1 300 KiB limit.
 */
internal suspend fun prepareFeedbackScreenshot(
    context: Context,
    uri: Uri,
): Result<PreparedFeedbackAttachment> = withContext(Dispatchers.IO) {
    runCatching {
        val resolver = context.contentResolver
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        val boundsStream = resolver.openInputStream(uri)
            ?: throw FeedbackAttachmentException("无法读取所选图片")
        boundsStream.use { stream ->
            // inJustDecodeBounds = true intentionally returns null while populating outWidth/outHeight.
            BitmapFactory.decodeStream(stream, null, bounds)
        }

        if (bounds.outWidth <= 0 || bounds.outHeight <= 0) {
            throw FeedbackAttachmentException("所选文件不是有效图片")
        }

        val sampleSize = computeInSampleSize(bounds.outWidth, bounds.outHeight, INITIAL_MAX_DIMENSION)
        val decodeOptions = BitmapFactory.Options().apply {
            inSampleSize = sampleSize
            inPreferredConfig = Bitmap.Config.ARGB_8888
        }
        val decodeStream = resolver.openInputStream(uri)
            ?: throw FeedbackAttachmentException("无法读取所选图片")
        val decoded = decodeStream.use { stream ->
            BitmapFactory.decodeStream(stream, null, decodeOptions)
        } ?: throw FeedbackAttachmentException("无法解码所选图片")

        try {
            val encoded = compressWithinBudget(decoded, MAX_ATTACHMENT_BYTES)
                ?: throw FeedbackAttachmentException("图片压缩后仍超过 300 KB，请裁剪后重试")
            PreparedFeedbackAttachment(bytes = encoded, contentType = "image/jpeg")
        } finally {
            if (!decoded.isRecycled) decoded.recycle()
        }
    }
}

private fun computeInSampleSize(width: Int, height: Int, maxDim: Int): Int {
    var sample = 1
    var longest = max(width, height)
    while (longest / 2 >= maxDim) {
        longest /= 2
        sample *= 2
    }
    return sample
}

private fun compressWithinBudget(source: Bitmap, maxBytes: Int): ByteArray? {
    var current = scaleDownIfNeeded(source, INITIAL_MAX_DIMENSION)
    try {
        while (true) {
            var quality = 82
            while (quality >= 38) {
                val out = ByteArrayOutputStream()
                current.compress(Bitmap.CompressFormat.JPEG, quality, out)
                val bytes = out.toByteArray()
                if (bytes.size <= maxBytes) return bytes
                quality -= 10
            }
            val longest = max(current.width, current.height)
            if (longest <= MIN_DIMENSION) {
                val out = ByteArrayOutputStream()
                current.compress(Bitmap.CompressFormat.JPEG, 32, out)
                return out.toByteArray().takeIf { it.size <= maxBytes }
            }
            val nextTarget = (longest * 0.72f).roundToInt().coerceAtLeast(MIN_DIMENSION)
            val resized = scaleDownIfNeeded(current, nextTarget)
            if (resized === current) return null
            if (current !== source && !current.isRecycled) current.recycle()
            current = resized
        }
    } finally {
        if (current !== source && !current.isRecycled) current.recycle()
    }
}

private fun scaleDownIfNeeded(bitmap: Bitmap, maxDimension: Int): Bitmap {
    val longest = max(bitmap.width, bitmap.height)
    if (longest <= maxDimension) return bitmap
    val ratio = maxDimension.toFloat() / longest.toFloat()
    val targetW = (bitmap.width * ratio).roundToInt().coerceAtLeast(1)
    val targetH = (bitmap.height * ratio).roundToInt().coerceAtLeast(1)
    return Bitmap.createScaledBitmap(bitmap, targetW, targetH, true)
}
