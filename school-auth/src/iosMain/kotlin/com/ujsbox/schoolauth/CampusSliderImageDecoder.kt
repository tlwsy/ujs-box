package com.ujsbox.schoolauth

import kotlinx.cinterop.BetaInteropApi
import kotlinx.cinterop.ExperimentalForeignApi
import kotlinx.cinterop.addressOf
import kotlinx.cinterop.usePinned
import platform.CoreGraphics.CGBitmapContextCreate
import platform.CoreGraphics.CGColorSpaceCreateDeviceRGB
import platform.CoreGraphics.CGColorSpaceRelease
import platform.CoreGraphics.CGContextDrawImage
import platform.CoreGraphics.CGContextRelease
import platform.CoreGraphics.CGImageAlphaInfo
import platform.CoreGraphics.CGImageGetHeight
import platform.CoreGraphics.CGImageGetWidth
import platform.CoreGraphics.CGImageRef
import platform.CoreGraphics.CGRectMake
import platform.Foundation.NSData
import platform.Foundation.create
import platform.UIKit.UIImage

@OptIn(ExperimentalForeignApi::class, BetaInteropApi::class)
internal actual fun decodeCampusSliderImage(bytes: ByteArray): CampusSliderImage? {
    if (bytes.isEmpty()) return null
    val data = bytes.usePinned {
        NSData.create(bytes = it.addressOf(0), length = bytes.size.toULong())
    }
    return UIImage.imageWithData(data)?.CGImage?.let { decodeImage(it) }
}

@OptIn(ExperimentalForeignApi::class)
private fun decodeImage(image: CGImageRef): CampusSliderImage? {
    val width = CGImageGetWidth(image).toInt()
    val height = CGImageGetHeight(image).toInt()
    if (width !in 1..2_048 || height !in 1..2_048) return null

    // Keep the backing bytes pinned until the context has been released.
    val rgba = ByteArray(width * height * 4)
    return rgba.usePinned { pinned ->
        val space = CGColorSpaceCreateDeviceRGB() ?: return@usePinned null
        val context = try {
            CGBitmapContextCreate(
                data = pinned.addressOf(0),
                width = width.toULong(),
                height = height.toULong(),
                bitsPerComponent = 8uL,
                bytesPerRow = (width * 4).toULong(),
                space = space,
                bitmapInfo = CGImageAlphaInfo.kCGImageAlphaPremultipliedLast.value,
            )
        } finally {
            CGColorSpaceRelease(space)
        }
        context?.let {
            try {
                CGContextDrawImage(it, CGRectMake(0.0, 0.0, width.toDouble(), height.toDouble()), image)
            } finally {
                CGContextRelease(it)
            }
            straightArgb(width, height, rgba)
        }
    }
}

// Convert premultiplied RGBA back to straight ARGB to match Android.
private fun straightArgb(width: Int, height: Int, rgba: ByteArray): CampusSliderImage {
    val pixels = IntArray(width * height)
    for (index in pixels.indices) {
        val offset = index * 4
        val alpha = rgba[offset + 3].toInt() and 0xff
        fun channel(channelOffset: Int): Int {
            val value = rgba[offset + channelOffset].toInt() and 0xff
            return if (alpha == 0) 0 else ((value * 255 + alpha / 2) / alpha).coerceAtMost(255)
        }
        pixels[index] = (alpha shl 24) or (channel(0) shl 16) or (channel(1) shl 8) or channel(2)
    }
    return CampusSliderImage(width, height, pixels)
}
