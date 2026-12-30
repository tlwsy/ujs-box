package com.ujsbox.schoolauth

import kotlinx.cinterop.ByteVar
import kotlinx.cinterop.CPointer
import kotlinx.cinterop.ExperimentalForeignApi
import kotlinx.cinterop.addressOf
import kotlinx.cinterop.usePinned
import platform.CoreGraphics.CGBitmapContextCreate
import platform.CoreGraphics.CGColorSpaceCreateDeviceRGB
import platform.CoreGraphics.CGContextDrawImage
import platform.CoreGraphics.CGImageAlphaInfo
import platform.CoreGraphics.CGImageGetHeight
import platform.CoreGraphics.CGImageGetWidth
import platform.CoreGraphics.CGRectMake
import platform.Foundation.NSData
import platform.UIKit.UIImage

@OptIn(ExperimentalForeignApi::class)
internal actual fun decodeCampusSliderImage(bytes: ByteArray): CampusSliderImage? {
    if (bytes.isEmpty()) return null
    val data = bytes.usePinned {
        NSData.create(bytes = it.addressOf(0), length = bytes.size.toULong())
    }
    val image = UIImage.imageWithData(data)?.CGImage ?: return null
    val width = CGImageGetWidth(image).toInt()
    val height = CGImageGetHeight(image).toInt()
    if (width !in 1..2_048 || height !in 1..2_048 || width * height > 4_194_304) return null

    // Premultiplied RGBA is supported by CGBitmapContext on every target iOS version. Convert
    // back to straight ARGB below so transparent-edge matching matches Android exactly.
    val rgba = ByteArray(width * height * 4)
    rgba.usePinned { pinned ->
        val context = CGBitmapContextCreate(
            data = pinned.addressOf(0),
            width = width.toULong(),
            height = height.toULong(),
            bitsPerComponent = 8u,
            bytesPerRow = (width * 4).toULong(),
            space = CGColorSpaceCreateDeviceRGB(),
            bitmapInfo = CGImageAlphaInfo.kCGImageAlphaPremultipliedLast.rawValue,
        ) ?: return null
        CGContextDrawImage(context, CGRectMake(0.0, 0.0, width.toDouble(), height.toDouble()), image)
    }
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
