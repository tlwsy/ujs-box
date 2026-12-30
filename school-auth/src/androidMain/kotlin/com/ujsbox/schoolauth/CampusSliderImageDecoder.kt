package com.ujsbox.schoolauth

import android.graphics.Bitmap
import android.graphics.BitmapFactory

internal actual fun decodeCampusSliderImage(bytes: ByteArray): CampusSliderImage? {
    val bitmap = try {
        BitmapFactory.decodeByteArray(bytes, 0, bytes.size, BitmapFactory.Options().apply {
            inPreferredConfig = Bitmap.Config.ARGB_8888
        })
    } catch (_: RuntimeException) {
        null
    }
    return bitmap?.let { readPixels(it) }
}

private fun readPixels(bitmap: Bitmap): CampusSliderImage? {
    return try {
        if (bitmap.width !in 1..2_048 || bitmap.height !in 1..2_048) return null
        val pixels = IntArray(bitmap.width * bitmap.height)
        bitmap.getPixels(pixels, 0, bitmap.width, 0, 0, bitmap.width, bitmap.height)
        CampusSliderImage(bitmap.width, bitmap.height, pixels)
    } catch (_: RuntimeException) {
        null
    } finally {
        bitmap.recycle()
    }
}
