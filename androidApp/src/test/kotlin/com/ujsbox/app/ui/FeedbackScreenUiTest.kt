package com.ujsbox.app.ui

import android.app.Application
import android.graphics.Bitmap
import android.graphics.Color
import android.net.Uri
import android.provider.Settings
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.ujsbox.app.design.UjsBoxTheme
import com.ujsbox.app.ui.feedback.FeedbackScreen
import com.ujsbox.app.ui.feedback.prepareFeedbackScreenshot
import com.ujsbox.core.common.MaintenanceNotice
import com.ujsbox.core.common.ModuleAvailability
import com.ujsbox.core.common.ModuleId
import com.ujsbox.feature.feedback.FeedbackCategory
import com.ujsbox.feature.feedback.FeedbackUiEvent
import com.ujsbox.shared.AppContainer
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.ByteArrayOutputStream
import java.io.File

@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(application = Application::class, sdk = [35], qualifiers = "w411dp-h891dp-xxhdpi")
class FeedbackScreenUiTest {
    @get:Rule
    val composeRule = createComposeRule()

    private lateinit var container: AppContainer

    @Before
    fun setUp() {
        val context = ApplicationProvider.getApplicationContext<Application>()
        Settings.Global.putFloat(context.contentResolver, Settings.Global.ANIMATOR_DURATION_SCALE, 0f)
        container = TestUiFixtures.createInMemoryContainer()
    }

    @After
    fun tearDown() {
        container.close()
    }

    @Test
    fun feedbackScreenHandlesOfflineOutboxFollowUpAndMaintenance() {
        val viewModel = container.makeFeedbackViewModel()
        composeRule.setContent {
            UjsBoxTheme(darkTheme = false, dynamicColor = false) {
                FeedbackScreen(viewModel = viewModel)
            }
        }
        composeRule.waitUntil(timeoutMillis = 5_000L) {
            composeRule.onAllNodesWithText("暂无反馈记录").fetchSemanticsNodes().isNotEmpty()
        }
        composeRule.onNodeWithText("暂无反馈记录").assertIsDisplayed()
        composeRule.onNodeWithText("前往 GitHub").assertIsDisplayed()

        // Enqueue an offline feedback ticket while relay is unconfigured.
        composeRule.runOnIdle {
            viewModel.onEvent(FeedbackUiEvent.SetCategory(FeedbackCategory.SUGGESTION))
            viewModel.onEvent(FeedbackUiEvent.SetTitle("课表导出建议"))
            viewModel.onEvent(FeedbackUiEvent.SetDescription("希望支持导出下一学期课表"))
            viewModel.onEvent(FeedbackUiEvent.SetIncludeDeviceInfo(false))
            viewModel.onEvent(FeedbackUiEvent.Submit)
        }
        composeRule.waitUntil(timeoutMillis = 5_000L) {
            composeRule.onAllNodesWithText("课表导出建议").fetchSemanticsNodes().isNotEmpty()
        }
        composeRule.onNodeWithText("课表导出建议").assertIsDisplayed()
        composeRule.onAllNodesWithText("待发送").onFirst().assertIsDisplayed()
        composeRule.onNodeWithText("待同步 1 项").assertIsDisplayed()

        // Open detail and queue an offline follow-up comment.
        composeRule.onNodeWithText("课表导出建议").performClick()
        composeRule.waitUntil(timeoutMillis = 5_000L) {
            composeRule.onAllNodesWithText("希望支持导出下一学期课表").fetchSemanticsNodes().isNotEmpty()
        }
        composeRule.runOnIdle {
            viewModel.onEvent(FeedbackUiEvent.SetFollowUpText("补充：支持 iOS 日历更好"))
            viewModel.onEvent(FeedbackUiEvent.SendFollowUpComment)
        }
        composeRule.waitUntil(timeoutMillis = 5_000L) {
            composeRule.onAllNodesWithText("补充：支持 iOS 日历更好").fetchSemanticsNodes().isNotEmpty()
        }
        composeRule.onNodeWithText("补充：支持 iOS 日历更好").assertIsDisplayed()

        // Keep detail open and verify Maintenance override immediately takes precedence over detail view.
        composeRule.runOnIdle {
            container.remoteConfigStore.setModuleAvailabilityOverride(
                ModuleId.FEEDBACK,
                ModuleAvailability.Maintenance(
                    MaintenanceNotice(
                        title = "意见反馈维护中",
                        message = "中继服务升级中，请暂时前往 GitHub 提交。",
                        originalServiceUrl = "https://github.com/tlwsy/ujs-box/issues/new/choose",
                    ),
                ),
            )
        }
        composeRule.waitUntil(timeoutMillis = 5_000L) {
            composeRule.onAllNodesWithText("意见反馈维护中").fetchSemanticsNodes().isNotEmpty()
        }
        composeRule.onNodeWithText("意见反馈维护中").assertIsDisplayed()
        composeRule.onNodeWithText("前往原版服务").assertIsDisplayed()
    }

    @Test
    fun prepareFeedbackScreenshotHandlesPngAndStripsExifGpsFromJpeg() = runBlocking {
        val context = ApplicationProvider.getApplicationContext<Application>()
        val bitmap = Bitmap.createBitmap(120, 90, Bitmap.Config.ARGB_8888).apply {
            eraseColor(Color.rgb(32, 96, 160))
        }
        val pngFile = File.createTempFile("feedback_sample_", ".png", context.cacheDir)
        val jpegFile = File.createTempFile("feedback_exif_", ".jpg", context.cacheDir)
        try {
            pngFile.outputStream().use { out ->
                assertTrue(bitmap.compress(Bitmap.CompressFormat.PNG, 100, out))
            }
            val pngPrepared = prepareFeedbackScreenshot(context, Uri.fromFile(pngFile)).getOrThrow()
            assertEquals("image/jpeg", pngPrepared.contentType)
            assertTrue(pngPrepared.bytes.size in 1..(300 * 1024))
            assertEquals(0xFF.toByte(), pngPrepared.bytes[0])
            assertEquals(0xD8.toByte(), pngPrepared.bytes[1])

            // Build a valid JPEG with an injected APP1 Exif + GPS marker payload.
            val rawJpeg = ByteArrayOutputStream().apply {
                assertTrue(bitmap.compress(Bitmap.CompressFormat.JPEG, 90, this))
            }.toByteArray()
            val marker = "Exif\u0000\u0000GPS_SECRET_32.2019N_119.5123E".toByteArray(Charsets.US_ASCII)
            val app1Length = marker.size + 2
            val jpegWithExif = ByteArrayOutputStream().apply {
                write(rawJpeg, 0, 2) // SOI (FF D8)
                write(0xFF)
                write(0xE1) // APP1
                write((app1Length shr 8) and 0xFF)
                write(app1Length and 0xFF)
                write(marker)
                write(rawJpeg, 2, rawJpeg.size - 2)
            }.toByteArray()
            jpegFile.writeBytes(jpegWithExif)

            val jpegPrepared = prepareFeedbackScreenshot(context, Uri.fromFile(jpegFile)).getOrThrow()
            assertEquals("image/jpeg", jpegPrepared.contentType)
            assertTrue(jpegPrepared.bytes.size in 1..(300 * 1024))
            val encodedAscii = String(jpegPrepared.bytes, Charsets.ISO_8859_1)
            assertFalse(encodedAscii.contains("GPS_SECRET_"))
        } finally {
            bitmap.recycle()
            pngFile.delete()
            jpegFile.delete()
        }
    }

    @Test
    fun feedbackDeepLinkResolvesToMeTabAndFeedbackPage() {
        val route = resolveRootRoute("feedback")
        assertEquals(ME_TAB_ID, route?.tab?.id)
        assertEquals(ServicePage.FEEDBACK, route?.page)
    }
}
