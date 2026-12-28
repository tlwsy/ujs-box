package com.ujsbox.app.ui

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.view.View
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.captureToImage
import java.io.File
import kotlin.math.abs
import kotlin.math.roundToInt

/**
 * Deterministic JVM Compose screenshot baseline recorder and verifier powered by Robolectric Native Graphics.
 *
 * - Set `-Dujsbox.recordSnapshots=true` to generate or update golden PNGs under `androidApp/src/test/snapshots/`.
 * - On verification failure (or missing baseline), writes `actual`, `expected`, and `diff` PNGs under
 *   `androidApp/build/reports/ui-snapshots/` for CI artifact inspection.
 */
internal object ComposeScreenshotVerifier {
    private val recordMode: Boolean
        get() = System.getProperty("ujsbox.recordSnapshots")?.equals("true", ignoreCase = true) == true

    private val snapshotDir: File
        get() = File(System.getProperty("ujsbox.snapshotDir") ?: "src/test/snapshots")

    private val reportDir: File
        get() = File(System.getProperty("ujsbox.snapshotReportDir") ?: "build/reports/ui-snapshots")

    fun assertMatchesSnapshot(
        node: SemanticsNodeInteraction,
        name: String,
        maxChannelDelta: Int = 12,
        maxDiffPixelRatio: Double = 0.005,
    ) {
        val actual = captureBitmap(node)
        val baselineFile = File(snapshotDir, "$name.png")

        if (recordMode) {
            baselineFile.parentFile?.mkdirs()
            baselineFile.outputStream().use { actual.compress(Bitmap.CompressFormat.PNG, 100, it) }
            return
        }

        if (!baselineFile.exists()) {
            writeFailureArtifacts(name, actual, expected = null, diff = null)
            throw AssertionError(
                "Missing screenshot baseline '${baselineFile.absolutePath}'. " +
                    "Actual image saved to '${File(reportDir, "$name.actual.png").absolutePath}'. " +
                    "Run with -Dujsbox.recordSnapshots=true to record baselines.",
            )
        }

        val expected = BitmapFactory.decodeFile(baselineFile.absolutePath)
            ?: throw AssertionError("Failed to decode baseline PNG '${baselineFile.absolutePath}'.")

        if (actual.width != expected.width || actual.height != expected.height) {
            writeFailureArtifacts(name, actual, expected, diff = null)
            throw AssertionError(
                "Snapshot '$name' dimensions mismatch: expected ${expected.width}x${expected.height}, " +
                    "actual ${actual.width}x${actual.height}. Artifacts saved to '${reportDir.absolutePath}'.",
            )
        }

        val width = actual.width
        val height = actual.height
        val totalPixels = width * height
        val actualPixels = IntArray(totalPixels)
        val expectedPixels = IntArray(totalPixels)
        val diffPixels = IntArray(totalPixels)
        actual.getPixels(actualPixels, 0, width, 0, 0, width, height)
        expected.getPixels(expectedPixels, 0, width, 0, 0, width, height)

        var mismatched = 0
        for (i in 0 until totalPixels) {
            val a = actualPixels[i]
            val e = expectedPixels[i]
            val dr = abs(Color.red(a) - Color.red(e))
            val dg = abs(Color.green(a) - Color.green(e))
            val db = abs(Color.blue(a) - Color.blue(e))
            val da = abs(Color.alpha(a) - Color.alpha(e))
            if (dr > maxChannelDelta || dg > maxChannelDelta || db > maxChannelDelta || da > maxChannelDelta) {
                mismatched++
                diffPixels[i] = Color.argb(255, 255, 45, 85)
            } else {
                // Dim matching pixels so diffs stand out clearly in CI artifacts.
                val lum = (Color.red(a) * 3 + Color.green(a) * 6 + Color.blue(a)) / 10
                diffPixels[i] = Color.argb(255, lum / 2, lum / 2, lum / 2)
            }
        }

        val ratio = mismatched.toDouble() / totalPixels.coerceAtLeast(1)
        if (ratio > maxDiffPixelRatio) {
            val diffBitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888).apply {
                setPixels(diffPixels, 0, width, 0, 0, width, height)
            }
            writeFailureArtifacts(name, actual, expected, diffBitmap)
            throw AssertionError(
                "Snapshot '$name' exceeded diff threshold: ${"%.2f".format(ratio * 100)}% pixels differed " +
                    "(limit ${"%.2f".format(maxDiffPixelRatio * 100)}%, channel tolerance $maxChannelDelta). " +
                    "Artifacts written to '${reportDir.absolutePath}'.",
            )
        }
    }

    private fun captureBitmap(node: SemanticsNodeInteraction): Bitmap {
        val semanticsNode = node.fetchSemanticsNode()
        val rootView = semanticsNode.root as? View ?: return node.captureToImage().asAndroidBitmap()
        val bounds = semanticsNode.boundsInRoot
        val viewWidth = rootView.width
        val viewHeight = rootView.height
        require(viewWidth > 0 && viewHeight > 0) {
            "Root view has invalid dimensions ${viewWidth}x${viewHeight} during snapshot capture."
        }
        val fullBitmap = Bitmap.createBitmap(viewWidth, viewHeight, Bitmap.Config.ARGB_8888)
        rootView.draw(Canvas(fullBitmap))

        val left = bounds.left.roundToInt().coerceIn(0, viewWidth - 1)
        val top = bounds.top.roundToInt().coerceIn(0, viewHeight - 1)
        val right = bounds.right.roundToInt().coerceIn(left + 1, viewWidth)
        val bottom = bounds.bottom.roundToInt().coerceIn(top + 1, viewHeight)
        val cropWidth = right - left
        val cropHeight = bottom - top
        if (left == 0 && top == 0 && cropWidth == viewWidth && cropHeight == viewHeight) {
            return fullBitmap
        }
        return Bitmap.createBitmap(fullBitmap, left, top, cropWidth, cropHeight).also {
            fullBitmap.recycle()
        }
    }

    private fun writeFailureArtifacts(name: String, actual: Bitmap, expected: Bitmap?, diff: Bitmap?) {
        reportDir.mkdirs()
        File(reportDir, "$name.actual.png").outputStream().use { actual.compress(Bitmap.CompressFormat.PNG, 100, it) }
        expected?.let { bmp ->
            File(reportDir, "$name.expected.png").outputStream().use { bmp.compress(Bitmap.CompressFormat.PNG, 100, it) }
        }
        diff?.let { bmp ->
            File(reportDir, "$name.diff.png").outputStream().use { bmp.compress(Bitmap.CompressFormat.PNG, 100, it) }
        }
    }
}
