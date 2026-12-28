package com.ujsbox.app.ui

import android.app.Application
import android.provider.Settings
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.ujsbox.app.BuildConfig
import com.ujsbox.app.design.UjsBoxTheme
import com.ujsbox.app.ui.settings.AboutUjsBoxSheet
import com.ujsbox.app.ui.settings.AppUpdateDialog
import com.ujsbox.app.ui.settings.DataAndCacheSheet
import com.ujsbox.core.common.AppContentCatalog
import com.ujsbox.shared.AppContainer
import com.ujsbox.shared.AppDataWipeResult
import com.ujsbox.shared.AppReleaseInfo
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(application = Application::class, sdk = [35], qualifiers = "w411dp-h891dp-xxhdpi")
class ReleasePagesUiTest {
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
    fun aboutSheetOpensOfflinePrivacyTermsAndLicenses() {
        composeRule.setContent {
            UjsBoxTheme(darkTheme = false, dynamicColor = false) {
                AboutUjsBoxSheet(
                    appUpdate = container.appUpdateViewModel,
                    onOpenFeedback = {},
                    onOpenGuide = {},
                    onDismiss = {},
                )
            }
        }
        composeRule.waitForIdle()

        composeRule.onNodeWithText(AppContentCatalog.about.name).assertIsDisplayed()
        composeRule.onNodeWithText("版本 ${BuildConfig.VERSION_NAME} (${BuildConfig.VERSION_CODE}) · @tlwsy")
            .assertIsDisplayed()
        composeRule.onNodeWithText("检查更新").assertIsDisplayed()

        // Privacy Policy offline sheet
        composeRule.onNodeWithText(AppContentCatalog.privacyPolicy.title).performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithText("登录与本地数据").assertIsDisplayed()
        composeRule.onAllNodesWithText("关闭").onFirst().performClick()
        composeRule.waitForIdle()

        // Terms of Service offline sheet
        composeRule.onNodeWithText(AppContentCatalog.termsOfService.title).performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithText("服务性质").assertIsDisplayed()
        composeRule.onAllNodesWithText("关闭").onFirst().performClick()
        composeRule.waitForIdle()

        // Open-Source Licenses offline sheet
        composeRule.onNodeWithText(AppContentCatalog.openSourceLicenses.title).performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithText("GNU GPL 第 3 版").assertIsDisplayed()
        composeRule.onNodeWithText("LICENSE 原文").performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithText("Kotlin stdlib").performScrollTo().assertIsDisplayed()
    }

    @Test
    fun updateDialogShowsMirrorsAndIgnoreAction() {
        val release = AppReleaseInfo(
            version = "0.6.0",
            versionCode = 2,
            publishedAt = "2026-12-30",
            releaseNotes = "新增离线合规页与发布流水线",
            githubReleaseUrl = "https://github.com/tlwsy/ujs-box/releases/tag/v0.6.0",
            giteeReleaseUrl = "https://gitee.com/tlwsy/ujs-box/releases/tag/v0.6.0",
            androidDownloadUrl = "https://github.com/tlwsy/ujs-box/releases/download/v0.6.0/UJSBox.apk",
            iosDownloadUrl = null,
            sha256SummaryUrl = "https://github.com/tlwsy/ujs-box/releases/download/v0.6.0/SHA256SUMS.txt",
            minRecommendedVersion = null,
        )
        var ignoredVersion: String? = null
        var dismissed = false

        composeRule.setContent {
            UjsBoxTheme(darkTheme = false, dynamicColor = false) {
                AppUpdateDialog(
                    release = release,
                    currentVersion = "0.5.0",
                    onIgnore = { ignoredVersion = it },
                    onDismiss = { dismissed = true },
                )
            }
        }
        composeRule.waitForIdle()

        composeRule.onNodeWithText("发现新版本 v0.6.0").assertIsDisplayed()
        composeRule.onNodeWithText("下载 Android 新版").assertIsDisplayed()
        composeRule.onNodeWithText("Gitee 国内镜像下载").assertIsDisplayed()
        composeRule.onNodeWithText("查看 SHA-256 校验值").assertIsDisplayed()
        composeRule.onNodeWithText("忽略此版本").performClick()
        composeRule.waitForIdle()

        assertEquals("0.6.0", ignoredVersion)
        assertTrue(dismissed)
    }

    @Test
    fun dataAndCacheSheetBlocksWipeWhenWaterOrderUnsettled() {
        var openedWater = false
        composeRule.setContent {
            UjsBoxTheme(darkTheme = false, dynamicColor = false) {
                DataAndCacheSheet(
                    hasUnsettledWaterSession = { true },
                    onClearCaches = {},
                    onResetDashboard = {},
                    onReopenOnboarding = {},
                    onWipeAllData = {
                        AppDataWipeResult.BlockedByUnsettledWater(
                            orderId = null,
                            message = "当前存在未结算的趣智用水订单，请先核对结算后再清除数据。",
                        )
                    },
                    onOpenWater = { openedWater = true },
                    onDismiss = {},
                )
            }
        }
        composeRule.waitForIdle()

        composeRule.onNodeWithText("清除全部本地数据（重置应用）").performScrollTo().performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithText("确认清除全部本地数据？").assertIsDisplayed()
        composeRule.onNodeWithText("确认清除").performClick()
        composeRule.waitForIdle()

        composeRule.onNodeWithText("暂不可清除数据").assertIsDisplayed()
        composeRule.onNodeWithText("前往趣智饮水核对").performClick()
        composeRule.waitForIdle()

        assertTrue(openedWater)
    }
}
