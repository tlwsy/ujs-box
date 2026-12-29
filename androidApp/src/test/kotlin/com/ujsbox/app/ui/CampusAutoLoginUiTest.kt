package com.ujsbox.app.ui

import android.app.Application
import android.provider.Settings
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextReplacement
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.ujsbox.app.design.UjsBoxTheme
import com.ujsbox.core.common.DomainError
import com.ujsbox.schoolauth.AutoLoginFailureInfo
import com.ujsbox.schoolauth.AutoLoginFailureReason
import com.ujsbox.schoolauth.CampusAuthUiState
import com.ujsbox.schoolauth.CampusAutoLoginStatus
import com.ujsbox.schoolauth.CampusNetworkMode
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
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
class CampusAutoLoginUiTest {
    @get:Rule
    val composeRule = createComposeRule()

    @Before
    fun disableSystemAnimations() {
        val context = ApplicationProvider.getApplicationContext<Application>()
        Settings.Global.putFloat(context.contentResolver, Settings.Global.ANIMATOR_DURATION_SCALE, 0f)
    }

    @Test
    fun autoLoginPromptRequiresThreeSecondCountdownBeforeDismiss() {
        composeRule.mainClock.autoAdvance = false
        var dismissed = 0

        composeRule.setContent {
            UjsBoxTheme(darkTheme = false, dynamicColor = false) {
                CampusAutoLoginPromptDialog(
                    prefillStudentId = "",
                    isAuthenticated = true,
                    isBusy = false,
                    onSaveCredentials = { _, _, _, _ -> },
                    onDismissPrompt = { dismissed++ },
                )
            }
        }
        composeRule.mainClock.advanceTimeByFrame()

        composeRule.onNodeWithText("开启自动登录，避免被踢下线").assertIsDisplayed()
        composeRule.onNodeWithText("单端登录", substring = true).assertIsDisplayed()
        composeRule.onNodeWithText("暂不开启 (3s)").assertIsDisplayed().assertIsNotEnabled()

        composeRule.mainClock.advanceTimeBy(1_000L)
        composeRule.onNodeWithText("暂不开启 (2s)").assertIsDisplayed().assertIsNotEnabled()

        composeRule.mainClock.advanceTimeBy(1_000L)
        composeRule.onNodeWithText("暂不开启 (1s)").assertIsDisplayed().assertIsNotEnabled()

        composeRule.mainClock.advanceTimeBy(1_000L)
        composeRule.onNodeWithText("暂不开启").assertIsDisplayed().assertIsEnabled().performClick()
        assertEquals(1, dismissed)
    }

    @Test
    fun autoLoginPromptSavesCredentialsAndTriggersLoginWhenUnauthenticated() {
        composeRule.mainClock.autoAdvance = false
        var savedId = ""
        var savedPassword = ""
        var savedEnable = false
        var savedTrigger = false

        composeRule.setContent {
            UjsBoxTheme(darkTheme = false, dynamicColor = false) {
                CampusAutoLoginPromptDialog(
                    prefillStudentId = "",
                    isAuthenticated = false,
                    isBusy = false,
                    onSaveCredentials = { id, pwd, enable, trigger ->
                        savedId = id
                        savedPassword = pwd
                        savedEnable = enable
                        savedTrigger = trigger
                    },
                    onDismissPrompt = {},
                    countdownSeconds = 0,
                )
            }
        }
        composeRule.mainClock.advanceTimeByFrame()

        composeRule.onNodeWithText("保存密码并开启").performClick()
        composeRule.mainClock.advanceTimeByFrame()
        composeRule.onNodeWithText("学号 / 统一认证账号").performTextReplacement(" 3210001234 ")
        composeRule.mainClock.advanceTimeByFrame()
        composeRule.onNodeWithText("统一身份认证密码").performTextReplacement("demo-secret")
        composeRule.mainClock.advanceTimeByFrame()
        composeRule.onNodeWithText("保存并开启").assertIsEnabled().performClick()
        composeRule.mainClock.advanceTimeByFrame()

        assertEquals("3210001234", savedId)
        assertEquals("demo-secret", savedPassword)
        assertTrue(savedEnable)
        assertTrue(savedTrigger)
    }

    @Test
    fun sessionRecoveryCardShowsKickCauseAndOneTapAutoLogin() {
        var autoLoginClicks = 0
        var manualLoginClicks = 0
        val status = CampusAutoLoginStatus(
            hasLoggedInBefore = true,
            hasSavedCredentials = true,
            savedStudentIdHint = "****1234",
            autoLoginEnabled = false,
            isAutoLoggingIn = false,
            shouldPromptSetup = false,
            sessionKickedOut = true,
            isAutoLoginPaused = false,
            lastFailure = null,
        )

        composeRule.setContent {
            UjsBoxTheme(darkTheme = false, dynamicColor = false) {
                TodayCampusSessionRecoveryCard(
                    autoLogin = status,
                    onTriggerAutoLogin = { autoLoginClicks++ },
                    onLogin = { manualLoginClicks++ },
                )
            }
        }
        composeRule.waitForIdle()

        composeRule.onNodeWithText("校园会话已下线").assertIsDisplayed()
        composeRule.onNodeWithText("本地数据未丢失", substring = true).assertIsDisplayed()
        composeRule.onNodeWithText("一键自动登录").assertIsDisplayed().performClick()
        composeRule.onNodeWithText("手动登录").assertIsDisplayed().performClick()
        assertEquals(1, autoLoginClicks)
        assertEquals(1, manualLoginClicks)
    }

    @Test
    fun settingsCardShowsPausedBannerSeparatelyAndConfirmsCredentialDeletion() {
        var cleared = 0
        val status = CampusAutoLoginStatus(
            hasLoggedInBefore = true,
            hasSavedCredentials = true,
            savedStudentIdHint = "****5678",
            autoLoginEnabled = true,
            isAutoLoggingIn = false,
            shouldPromptSetup = false,
            sessionKickedOut = false,
            isAutoLoginPaused = true,
            lastFailure = AutoLoginFailureInfo(
                reason = AutoLoginFailureReason.INVALID_CREDENTIALS,
                userMessage = "学号或密码错误，已暂停自动登录。请更新密码或手动登录。",
            ),
        )

        composeRule.setContent {
            UjsBoxTheme(darkTheme = false, dynamicColor = false) {
                CampusAutoLoginSettingsCard(
                    autoLogin = status,
                    showFailureBanner = false,
                    onSetAutoLoginEnabled = {},
                    onOpenCredentialEditor = {},
                    onClearCredentials = { cleared++ },
                )
            }
        }
        composeRule.waitForIdle()

        composeRule.onNodeWithText("已加密保存账号：****5678").assertIsDisplayed()
        composeRule.onNodeWithText("后台自动重试已暂停").assertIsDisplayed()
        composeRule.onNodeWithText("学号或密码错误", substring = true).assertIsDisplayed()
        composeRule.onNodeWithText("删除已存密码").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithText("删除已保存的密码？").assertIsDisplayed()
        composeRule.onNodeWithText("删除密码").performClick()
        composeRule.waitForIdle()
        assertEquals(1, cleared)
    }

    @Test
    fun promptEligibilitySuppressesOverlapWithInteractiveChallenges() {
        val pending = CampusAutoLoginStatus(hasLoggedInBefore = true, shouldPromptSetup = true)
        assertTrue(
            shouldPresentAutoLoginPrompt(
                CampusAuthUiState.Authenticated("3210001234", CampusNetworkMode.AUTO),
                pending,
            ),
        )
        assertFalse(
            shouldPresentAutoLoginPrompt(
                CampusAuthUiState.SigningIn("3210001234", CampusNetworkMode.AUTO),
                pending,
            ),
        )
        assertFalse(
            shouldPresentAutoLoginPrompt(
                CampusAuthUiState.WebLoginRequired("", CampusNetworkMode.AUTO, "https://pass.ujs.edu.cn/cas/login", false, ""),
                pending,
            ),
        )
        assertFalse(
            shouldPresentAutoLoginPrompt(
                CampusAuthUiState.CaptchaRequired("3210001234", CampusNetworkMode.AUTO, null, ""),
                pending,
            ),
        )
        assertFalse(
            shouldPresentAutoLoginPrompt(
                CampusAuthUiState.Authenticated("3210001234", CampusNetworkMode.AUTO),
                pending.copy(isAutoLoggingIn = true),
            ),
        )
        assertEquals("", resolvePrefillStudentId(CampusAuthUiState.Authenticated("校内已认证账号", CampusNetworkMode.AUTO)))
        assertEquals("3210001234", resolvePrefillStudentId(CampusAuthUiState.Authenticated("3210001234", CampusNetworkMode.AUTO)))
        assertEquals(
            "web:https://pass.ujs.edu.cn/cas/login:false",
            interactiveChallengeKey(
                CampusAuthUiState.WebLoginRequired("", CampusNetworkMode.AUTO, "https://pass.ujs.edu.cn/cas/login", false, ""),
            ),
        )
        assertEquals(
            "captcha:3210001234:",
            interactiveChallengeKey(
                CampusAuthUiState.CaptchaRequired("3210001234", CampusNetworkMode.AUTO, null, ""),
            ),
        )
        assertEquals(null, interactiveChallengeKey(CampusAuthUiState.Authenticated("3210001234", CampusNetworkMode.AUTO)))
    }

    @Test
    fun recoveryCardDistinguishesRouteDisconnectedFromSessionKickedOut() {
        val routeDisconnected = CampusAutoLoginStatus(
            hasLoggedInBefore = true,
            hasSavedCredentials = false,
            sessionKickedOut = false,
        )

        composeRule.setContent {
            UjsBoxTheme(darkTheme = false, dynamicColor = false) {
                TodayCampusSessionRecoveryCard(
                    autoLogin = routeDisconnected,
                    signedOutNotice = "当前线路未登录，可切回自动模式重新校验",
                    onTriggerAutoLogin = {},
                    onLogin = {},
                )
            }
        }
        composeRule.waitForIdle()

        composeRule.onNodeWithText("当前线路未连接").assertIsDisplayed()
        composeRule.onNodeWithText("当前线路未登录，可切回自动模式重新校验").assertIsDisplayed()
        composeRule.onNodeWithText("校园会话已下线").assertDoesNotExist()
    }

    @Test
    fun autoLoginPromptRecoversAfterConsecutiveIdenticalStorageErrors() {
        composeRule.mainClock.autoAdvance = false
        val sameError = DomainError.Unknown("认证或安全存储暂不可用")
        val currentError = mutableStateOf<DomainError?>(null)
        var saveAttempts = 0
        var dismissed = 0

        composeRule.setContent {
            UjsBoxTheme(darkTheme = false, dynamicColor = false) {
                CampusAutoLoginPromptDialog(
                    prefillStudentId = "3210001234",
                    isAuthenticated = true,
                    isBusy = false,
                    authError = currentError.value,
                    onSaveCredentials = { _, _, _, _ ->
                        saveAttempts++
                        currentError.value = sameError
                    },
                    onDismissPrompt = { dismissed++ },
                    countdownSeconds = 0,
                )
            }
        }
        composeRule.mainClock.advanceTimeByFrame()

        composeRule.onNodeWithText("保存密码并开启").performClick()
        composeRule.mainClock.advanceTimeByFrame()

        // First failed save.
        composeRule.onNodeWithText("统一身份认证密码").performTextReplacement("first-try")
        composeRule.mainClock.advanceTimeByFrame()
        composeRule.onNodeWithText("保存并开启").assertIsEnabled().performClick()
        composeRule.mainClock.advanceTimeBy(400L)
        assertEquals(1, saveAttempts)
        composeRule.onNodeWithText("认证或安全存储暂不可用").assertIsDisplayed()
        composeRule.onNodeWithText("返回").assertIsEnabled()

        // Second consecutive failed save with identical Error object must not deadlock the dialog.
        composeRule.onNodeWithText("统一身份认证密码").performTextReplacement("second-try")
        composeRule.mainClock.advanceTimeByFrame()
        composeRule.onNodeWithText("保存并开启").assertIsEnabled().performClick()
        composeRule.mainClock.advanceTimeBy(400L)
        assertEquals(2, saveAttempts)
        composeRule.onNodeWithText("认证或安全存储暂不可用").assertIsDisplayed()
        composeRule.onNodeWithText("返回").assertIsEnabled().performClick()
        composeRule.mainClock.advanceTimeByFrame()
        composeRule.onNodeWithText("暂不开启").assertIsEnabled().performClick()
        composeRule.mainClock.advanceTimeByFrame()
        assertEquals(1, dismissed)
    }
}
