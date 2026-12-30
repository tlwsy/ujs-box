package com.ujsbox.schoolauth

import kotlin.math.roundToInt
import kotlin.test.Test
import kotlin.test.assertNull
import kotlin.test.assertTrue

class CampusSliderCaptchaTest {
    @Test fun findsOffsetUsingNativeShapeAndOfficialCoordinateScaling() {
        val target = 150
        val (background, piece) = syntheticChallenge(target)

        val offset = findSliderOffset(background, piece)

        assertTrue(offset != null && kotlin.math.abs(offset - target) <= 1, "expected $target, got $offset")
    }

    @Test fun doesNotConfuseInitialPiecePositionWithTarget() {
        val target = 197
        val (background, piece) = syntheticChallenge(target)

        val offset = findSliderOffset(background, piece)

        assertTrue(offset != null && offset > 180, "expected offset near $target, got $offset")
    }

    @Test fun rejectsChallengeWithoutEnoughVisiblePiecePixels() {
        val (background, _) = syntheticChallenge(120)
        val blank = CampusSliderImage(93, 332, IntArray(93 * 332))

        assertNull(findSliderOffset(background, blank))
    }

    @Test fun rejectsInvalidImageGeometry() {
        val background = CampusSliderImage(1_000, 20, IntArray(20_000) { 0xff808080.toInt() })
        val tinyPiece = CampusSliderImage(2, 2, IntArray(4) { 0xff808080.toInt() })

        assertNull(findSliderOffset(background, tinyPiece))
    }

    private fun pieceMask(pieceWidth: Int, height: Int): BooleanArray {
        val mask = BooleanArray(pieceWidth * height)
        for (y in 0 until height) {
            for (x in 0 until pieceWidth) {
                val centerX = pieceWidth / 2.0
                val centerY = 165.0
                val inBody = kotlin.math.abs(x - centerX) < 35 && kotlin.math.abs(y - centerY) < 42
                val inTopTab = (x - centerX) * (x - centerX) +
                    (y - (centerY - 42)) * (y - (centerY - 42)) < 324
                val inBottomTab = (x - centerX) * (x - centerX) +
                    (y - (centerY + 42)) * (y - (centerY + 42)) < 324
                mask[y * pieceWidth + x] = inBody || inTopTab || inBottomTab
            }
        }
        return mask
    }

    private fun syntheticChallenge(target: Int): Pair<CampusSliderImage, CampusSliderImage> {
        val backgroundWidth = 500
        val height = 332
        val pieceWidth = 93
        val nativeTarget = (target * backgroundWidth / 280.0).roundToInt()
        fun canvasPixel(x: Int, y: Int): Int {
            val safeX = x.coerceIn(0, backgroundWidth - 1)
            val safeY = y.coerceIn(0, height - 1)
            val red = (safeX * 3 + safeY * 5 + 30) and 0xff
            val green = (safeX * safeX / 17 + safeY * 2 + 70) and 0xff
            val blue = (safeX * 7 + safeY * safeY / 23 + 20) and 0xff
            return (0xff shl 24) or (red shl 16) or (green shl 8) or blue
        }

        val mask = pieceMask(pieceWidth, height)
        fun masked(x: Int, y: Int) = mask[y * pieceWidth + x]
        fun isEdge(x: Int, y: Int) = masked(x, y) && listOf(
            x - 1 to y, x + 1 to y, x to y - 1, x to y + 1,
        ).any { (nx, ny) -> nx < 0 || nx >= pieceWidth || ny < 0 || ny >= height || !masked(nx, ny) }

        val background = IntArray(backgroundWidth * height) { index ->
            canvasPixel(index % backgroundWidth, index / backgroundWidth)
        }
        val piece = IntArray(pieceWidth * height)
        for (y in 0 until height) {
            for (x in 0 until pieceWidth) {
                if (!masked(x, y)) continue
                val targetIndex = y * backgroundWidth + nativeTarget + x
                piece[y * pieceWidth + x] = canvasPixel(nativeTarget + x, y)
                background[targetIndex] = if (isEdge(x, y)) 0xffffffff.toInt() else {
                    val original = background[targetIndex]
                    val red = ((original ushr 16) and 0xff) / 3
                    val green = ((original ushr 8) and 0xff) / 3
                    val blue = (original and 0xff) / 3
                    (0xff shl 24) or (red shl 16) or (green shl 8) or blue
                }
            }
        }
        return CampusSliderImage(backgroundWidth, height, background) to CampusSliderImage(pieceWidth, height, piece)
    }
}
