package com.ujsbox.app.ui

import android.app.Application
import android.provider.Settings
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextReplacement
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.ujsbox.app.design.UjsBoxTheme
import com.ujsbox.core.common.DomainError
import com.ujsbox.schoolauth.AutoLoginFailureInfo
import com.ujsbox.schoolauth.AutoLoginFailureReason
import com.ujsbox.schoolauth.CampusAuthRepository
import com.ujsbox.schoolauth.CampusAuthSessionState
import com.ujsbox.schoolauth.CampusAuthUiState
import com.ujsbox.schoolauth.CampusAuthViewModel
import com.ujsbox.schoolauth.CampusAutoLoginStatus
import com.ujsbox.schoolauth.CampusNetworkMode
import com.ujsbox.schoolauth.CampusResponse
import com.ujsbox.schoolauth.CampusSessionClient
import com.ujsbox.schoolauth.CampusSliderCaptchaImages
import com.ujsbox.schoolauth.PendingAutoLoginSave
import com.ujsbox.schoolauth.SyncedWebCookie
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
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
                CampusAuthUiState.SliderCaptchaRequired("3210001234", CampusNetworkMode.AUTO, "ch-1", ""),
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
        assertEquals(
            "slider:ch-1",
            interactiveChallengeKey(
                CampusAuthUiState.SliderCaptchaRequired("3210001234", CampusNetworkMode.AUTO, "ch-1", ""),
            ),
        )
        assertEquals(null, interactiveChallengeKey(CampusAuthUiState.Authenticated("3210001234", CampusNetworkMode.AUTO)))
    }

    @Test
    fun sliderMoveLengthScalesDisplayOffsetToOfficial280CanvasAndClamps() {
        assertEquals(0, computeSliderMoveLength(0f, 350f))
        assertEquals(150, computeSliderMoveLength(187.5f, 350f))
        assertEquals(220, computeSliderMoveLength(275f, 350f))
        assertEquals(278, computeSliderMoveLength(350f, 350f))
        assertEquals(0, computeSliderMoveLength(-10f, 350f))
        assertEquals(0, computeSliderMoveLength(100f, 0f))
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

    @Test
    fun pendingCredentialSaveEligibilityIsMutuallyExclusiveAndRequiresAuthenticatedState() {
        val pendingSave = PendingAutoLoginSave(
            studentIdHint = "****1234",
            isUpdate = false,
            promptId = "prompt-1",
        )
        val status = CampusAutoLoginStatus(
            hasLoggedInBefore = true,
            shouldPromptSetup = true,
            pendingCredentialSave = pendingSave,
        )

        assertEquals(
            pendingSave,
            resolvePendingCredentialSave(
                CampusAuthUiState.Authenticated("3210001234", CampusNetworkMode.AUTO),
                status,
            ),
        )
        assertNull(
            resolvePendingCredentialSave(
                CampusAuthUiState.SignedOut("", CampusNetworkMode.AUTO, null),
                status,
            ),
        )
        assertNull(
            resolvePendingCredentialSave(
                CampusAuthUiState.Authenticated("3210001234", CampusNetworkMode.AUTO),
                status.copy(isAutoLoggingIn = true),
            ),
        )
        assertFalse(
            shouldPresentAutoLoginPrompt(
                CampusAuthUiState.Authenticated("3210001234", CampusNetworkMode.AUTO),
                status,
            ),
        )
    }

    @Test
    fun pendingCredentialSaveDialogConfirmsOneTapWithoutReenteringPassword() {
        composeRule.mainClock.autoAdvance = false
        var confirmedId = ""
        var confirmedEnable = false
        var confirmCalls = 0
        var discardCalls = 0

        composeRule.setContent {
            UjsBoxTheme(darkTheme = false, dynamicColor = false) {
                CampusPendingCredentialSaveDialog(
                    pending = PendingAutoLoginSave(
                        studentIdHint = "****1234",
                        isUpdate = false,
                        promptId = "prompt-save-1",
                    ),
                    isBusy = false,
                    onConfirm = { promptId, enable ->
                        confirmCalls++
                        confirmedId = promptId
                        confirmedEnable = enable
                    },
                    onDiscard = { discardCalls++ },
                )
            }
        }
        composeRule.mainClock.advanceTimeByFrame()

        composeRule.onNodeWithText("保存自动登录密码").assertIsDisplayed()
        composeRule.onNodeWithText("****1234").assertIsDisplayed()
        composeRule.onNodeWithText("••••••••").assertIsDisplayed()
        composeRule.onNodeWithText("暂不保存 (3s)").assertIsDisplayed().assertIsNotEnabled()
        composeRule.onNodeWithText("保存并开启").assertIsDisplayed().assertIsEnabled().performClick()
        composeRule.mainClock.advanceTimeByFrame()

        assertEquals(1, confirmCalls)
        assertEquals("prompt-save-1", confirmedId)
        assertTrue(confirmedEnable)
        assertEquals(0, discardCalls)
    }

    @Test
    fun pendingCredentialSaveDialogRequiresThreeSecondCountdownBeforeDiscard() {
        composeRule.mainClock.autoAdvance = false
        var discardedId = ""
        var discardCalls = 0

        composeRule.setContent {
            UjsBoxTheme(darkTheme = false, dynamicColor = false) {
                CampusPendingCredentialSaveDialog(
                    pending = PendingAutoLoginSave(
                        studentIdHint = "****5678",
                        isUpdate = true,
                        promptId = "prompt-update-2",
                    ),
                    isBusy = false,
                    onConfirm = { _, _ -> },
                    onDiscard = { promptId ->
                        discardCalls++
                        discardedId = promptId
                    },
                )
            }
        }
        composeRule.mainClock.advanceTimeByFrame()

        composeRule.onNodeWithText("更新自动登录密码").assertIsDisplayed()
        composeRule.onNodeWithText("****5678").assertIsDisplayed()
        composeRule.onNodeWithText("更新并开启").assertIsDisplayed().assertIsEnabled()
        composeRule.onNodeWithText("暂不保存 (3s)").assertIsDisplayed().assertIsNotEnabled()

        composeRule.mainClock.advanceTimeBy(2_000L)
        composeRule.onNodeWithText("暂不保存 (1s)").assertIsDisplayed().assertIsNotEnabled()

        composeRule.mainClock.advanceTimeBy(1_000L)
        composeRule.onNodeWithText("暂不保存").assertIsDisplayed().assertIsEnabled().performClick()
        composeRule.mainClock.advanceTimeByFrame()

        assertEquals(1, discardCalls)
        assertEquals("prompt-update-2", discardedId)
    }

    @Test
    fun authSheetPreservesDraftCredentialsAcrossFailureAndClearsOnAuthenticated() {
        val submitted = mutableListOf<Pair<String, String>>()
        val uiState = MutableStateFlow<CampusAuthUiState>(
            CampusAuthUiState.SignedOut("", CampusNetworkMode.AUTO, null),
        )
        val autoStatus = MutableStateFlow(CampusAutoLoginStatus())
        val repo = object : CampusAuthRepository {
            override val state: StateFlow<CampusAuthSessionState> =
                MutableStateFlow(CampusAuthSessionState.SignedOut)
            override val cacheScope: StateFlow<String?> = MutableStateFlow(null)
            override val authUiState: StateFlow<CampusAuthUiState> = uiState
            override val autoLoginStatus: StateFlow<CampusAutoLoginStatus> = autoStatus
            override val networkMode: StateFlow<CampusNetworkMode> = MutableStateFlow(CampusNetworkMode.AUTO)
            override suspend fun saveAutoLoginCredentials(studentId: String, password: String, enableAutoLogin: Boolean, triggerLoginIfNeeded: Boolean) = Unit
            override suspend fun confirmPendingAutoLoginSave(promptId: String, enableAutoLogin: Boolean) = Unit
            override suspend fun discardPendingAutoLoginSave(promptId: String) = Unit
            override suspend fun setAutoLoginEnabled(enabled: Boolean) = Unit
            override suspend fun clearSavedAutoLoginCredentials() = Unit
            override suspend fun triggerAutoLogin(ignoreVpnConflict: Boolean) = Unit
            override suspend fun dismissAutoLoginPrompt() = Unit
            override suspend fun revalidateSession(expectedScope: String, expectedMode: CampusNetworkMode, ignoreVpnConflict: Boolean) = Unit
            override suspend fun setNetworkMode(mode: CampusNetworkMode) = Unit
            override suspend fun savedStudentId(): String = ""
            override suspend fun login(studentId: String, password: String, rememberAccount: Boolean, captchaCode: String?, ignoreVpnConflict: Boolean) {
                submitted += studentId to password
                uiState.value = CampusAuthUiState.SigningIn(studentId, CampusNetworkMode.AUTO)
            }
            override suspend fun openWebLogin(studentId: String, rememberAccount: Boolean, ignoreVpnConflict: Boolean) = Unit
            override suspend fun completeWebLogin(
                studentId: String,
                rememberAccount: Boolean,
                viaWebVpn: Boolean,
                landingUrl: String,
                capturedCookies: List<SyncedWebCookie>,
                ignoreVpnConflict: Boolean,
            ) = Unit
            override suspend fun cancelWebLogin() = Unit
            override suspend fun restoreSession() = Unit
            override suspend fun restoreSessionIgnoringVpnConflict() = Unit
            override suspend fun loadCaptchaImage(): ByteArray? = null
            override suspend fun loadSliderCaptchaImages(): CampusSliderCaptchaImages? = null
            override suspend fun submitSliderCaptcha(challengeId: String, moveLength: Int, ignoreVpnConflict: Boolean) = Unit
            override suspend fun refreshSliderCaptcha(ignoreVpnConflict: Boolean) = Unit
            override suspend fun cancelSliderCaptcha() = Unit
            override suspend fun signOut() = Unit
        }
        val fakeClient = object : CampusSessionClient {
            override val sessionState: StateFlow<CampusAuthSessionState> = repo.state
            override val networkMode: StateFlow<CampusNetworkMode> = repo.networkMode
            override val cacheScope: StateFlow<String?> = repo.cacheScope
            override suspend fun revalidateSession(expectedScope: String, expectedMode: CampusNetworkMode, ignoreVpnConflict: Boolean) = Unit
            override suspend fun get(campusUrl: String, ignoreVpnConflict: Boolean): CampusResponse = error("unused")
            override suspend fun postForm(campusUrl: String, formParams: Map<String, String>, ignoreVpnConflict: Boolean): CampusResponse = error("unused")
            override fun resolveTargetUrl(campusUrl: String): String = campusUrl
            override suspend fun exportCookiesForUrl(targetUrl: String): List<SyncedWebCookie> = emptyList()
        }
        val viewModel = CampusAuthViewModel(repo)

        composeRule.setContent {
            UjsBoxTheme(darkTheme = false, dynamicColor = false) {
                CampusAuthSheet(
                    viewModel = viewModel,
                    campusSessionClient = fakeClient,
                )
            }
        }
        composeRule.waitForIdle()

        composeRule.onNodeWithText("学号 / 统一认证账号").performTextReplacement("3210001234")
        composeRule.onNodeWithText("统一身份认证密码").performTextReplacement("secret-pass")
        composeRule.waitForIdle()
        composeRule.onNodeWithText("登录").assertIsEnabled().performClick()
        composeRule.waitUntil(3_000) { submitted.size == 1 }

        // Transition through slider challenge into an error state.
        val sliderState = CampusAuthUiState.SliderCaptchaRequired("3210001234", CampusNetworkMode.AUTO, "ch-1", "请拖动滑块")
        uiState.value = sliderState
        composeRule.waitUntil(3_000) { viewModel.state.value == sliderState }
        composeRule.waitForIdle()
        val errorState = CampusAuthUiState.Error(DomainError.AuthExpired("学号或密码错误，或认证未通过"), CampusNetworkMode.AUTO)
        uiState.value = errorState
        composeRule.waitUntil(3_000) { viewModel.state.value == errorState }
        composeRule.waitForIdle()

        composeRule.onNodeWithText("学号或密码错误，或认证未通过").assertIsDisplayed()
        composeRule.onNodeWithText("重试会话检查").assertDoesNotExist()
        composeRule.onNodeWithText("3210001234").assertIsDisplayed()
        composeRule.onNodeWithText("登录").assertIsEnabled().performClick()
        composeRule.waitUntil(3_000) { submitted.size == 2 }
        assertEquals("3210001234" to "secret-pass", submitted[1])

        // Once authenticated, the volatile draft password must be cleared.
        val authenticatedState = CampusAuthUiState.Authenticated("3210001234", CampusNetworkMode.AUTO)
        uiState.value = authenticatedState
        composeRule.waitUntil(3_000) { viewModel.state.value == authenticatedState }
        composeRule.waitForIdle()
        val signedOutState = CampusAuthUiState.SignedOut("3210001234", CampusNetworkMode.AUTO, null)
        uiState.value = signedOutState
        composeRule.waitUntil(3_000) { viewModel.state.value == signedOutState }
        composeRule.waitForIdle()

        composeRule.onNodeWithText("3210001234").assertIsDisplayed()
        composeRule.onNodeWithText("登录").assertIsNotEnabled()
    }

    @Test
    fun authSheetClearsDraftPasswordWhenSwitchingStudentIdOrMismatchedCaptchaAccount() {
        val submitted = mutableListOf<Triple<String, String, String?>>()
        val uiState = MutableStateFlow<CampusAuthUiState>(
            CampusAuthUiState.SignedOut("", CampusNetworkMode.AUTO, null),
        )
        val autoStatus = MutableStateFlow(CampusAutoLoginStatus())
        val repo = object : CampusAuthRepository {
            override val state: StateFlow<CampusAuthSessionState> =
                MutableStateFlow(CampusAuthSessionState.SignedOut)
            override val cacheScope: StateFlow<String?> = MutableStateFlow(null)
            override val authUiState: StateFlow<CampusAuthUiState> = uiState
            override val autoLoginStatus: StateFlow<CampusAutoLoginStatus> = autoStatus
            override val networkMode: StateFlow<CampusNetworkMode> = MutableStateFlow(CampusNetworkMode.AUTO)
            override suspend fun saveAutoLoginCredentials(studentId: String, password: String, enableAutoLogin: Boolean, triggerLoginIfNeeded: Boolean) = Unit
            override suspend fun confirmPendingAutoLoginSave(promptId: String, enableAutoLogin: Boolean) = Unit
            override suspend fun discardPendingAutoLoginSave(promptId: String) = Unit
            override suspend fun setAutoLoginEnabled(enabled: Boolean) = Unit
            override suspend fun clearSavedAutoLoginCredentials() = Unit
            override suspend fun triggerAutoLogin(ignoreVpnConflict: Boolean) = Unit
            override suspend fun dismissAutoLoginPrompt() = Unit
            override suspend fun revalidateSession(expectedScope: String, expectedMode: CampusNetworkMode, ignoreVpnConflict: Boolean) = Unit
            override suspend fun setNetworkMode(mode: CampusNetworkMode) = Unit
            override suspend fun savedStudentId(): String = ""
            override suspend fun login(studentId: String, password: String, rememberAccount: Boolean, captchaCode: String?, ignoreVpnConflict: Boolean) {
                submitted += Triple(studentId, password, captchaCode)
            }
            override suspend fun openWebLogin(studentId: String, rememberAccount: Boolean, ignoreVpnConflict: Boolean) = Unit
            override suspend fun completeWebLogin(
                studentId: String,
                rememberAccount: Boolean,
                viaWebVpn: Boolean,
                landingUrl: String,
                capturedCookies: List<SyncedWebCookie>,
                ignoreVpnConflict: Boolean,
            ) = Unit
            override suspend fun cancelWebLogin() = Unit
            override suspend fun restoreSession() = Unit
            override suspend fun restoreSessionIgnoringVpnConflict() = Unit
            override suspend fun loadCaptchaImage(): ByteArray? = null
            override suspend fun loadSliderCaptchaImages(): CampusSliderCaptchaImages? = null
            override suspend fun submitSliderCaptcha(challengeId: String, moveLength: Int, ignoreVpnConflict: Boolean) = Unit
            override suspend fun refreshSliderCaptcha(ignoreVpnConflict: Boolean) = Unit
            override suspend fun cancelSliderCaptcha() = Unit
            override suspend fun signOut() = Unit
        }
        val fakeClient = object : CampusSessionClient {
            override val sessionState: StateFlow<CampusAuthSessionState> = repo.state
            override val networkMode: StateFlow<CampusNetworkMode> = repo.networkMode
            override val cacheScope: StateFlow<String?> = repo.cacheScope
            override suspend fun revalidateSession(expectedScope: String, expectedMode: CampusNetworkMode, ignoreVpnConflict: Boolean) = Unit
            override suspend fun get(campusUrl: String, ignoreVpnConflict: Boolean): CampusResponse = error("unused")
            override suspend fun postForm(campusUrl: String, formParams: Map<String, String>, ignoreVpnConflict: Boolean): CampusResponse = error("unused")
            override fun resolveTargetUrl(campusUrl: String): String = campusUrl
            override suspend fun exportCookiesForUrl(targetUrl: String): List<SyncedWebCookie> = emptyList()
        }
        val viewModel = CampusAuthViewModel(repo)

        composeRule.setContent {
            UjsBoxTheme(darkTheme = false, dynamicColor = false) {
                CampusAuthSheet(
                    viewModel = viewModel,
                    campusSessionClient = fakeClient,
                )
            }
        }
        composeRule.waitForIdle()

        // 1. Editing the student ID clears the bound password draft and resets visibility.
        composeRule.onNodeWithText("学号 / 统一认证账号").performTextReplacement("3210001111")
        composeRule.onNodeWithText("统一身份认证密码").performTextReplacement("secret-A")
        composeRule.onNodeWithContentDescription("显示密码").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithContentDescription("隐藏密码").assertIsDisplayed()
        composeRule.onNodeWithText("登录").assertIsEnabled()

        composeRule.onNodeWithText("学号 / 统一认证账号").performTextReplacement("3210002222")
        composeRule.waitForIdle()
        composeRule.onNodeWithText("secret-A").assertDoesNotExist()
        composeRule.onNodeWithText("登录").assertIsNotEnabled()
        composeRule.onNodeWithContentDescription("显示密码").assertIsDisplayed()
        composeRule.onNodeWithContentDescription("隐藏密码").assertDoesNotExist()

        // 1b. Tapping visibility while password is empty must not reveal a subsequent password after switching account.
        composeRule.onNodeWithContentDescription("显示密码").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithText("学号 / 统一认证账号").performTextReplacement("3210003333")
        composeRule.onNodeWithText("统一身份认证密码").performTextReplacement("secret-C")
        composeRule.waitForIdle()
        composeRule.onNodeWithContentDescription("显示密码").assertIsDisplayed()
        composeRule.onNodeWithContentDescription("隐藏密码").assertDoesNotExist()

        // 2. Typing account A's password then hitting a CaptchaRequired for account B must clear A's password.
        composeRule.onNodeWithText("学号 / 统一认证账号").performTextReplacement("3210001111")
        composeRule.onNodeWithText("统一身份认证密码").performTextReplacement("secret-A2")
        composeRule.waitForIdle()

        val captchaState = CampusAuthUiState.CaptchaRequired("3210009999", CampusNetworkMode.AUTO, null, "请输入验证码")
        uiState.value = captchaState
        composeRule.waitUntil(3_000) { viewModel.state.value == captchaState }
        composeRule.waitForIdle()
        composeRule.onNodeWithText("图形验证码").performTextReplacement("ABCD")
        composeRule.waitForIdle()
        composeRule.onNodeWithText("提交验证码登录").assertIsNotEnabled()
        assertTrue(submitted.isEmpty())

        // Entering B's own password submits under B cleanly.
        composeRule.onNodeWithText("统一身份认证密码").performTextReplacement("secret-B")
        composeRule.waitForIdle()
        composeRule.onNodeWithText("提交验证码登录").assertIsEnabled().performClick()
        composeRule.waitUntil(3_000) { submitted.size == 1 }
        assertEquals(Triple("3210009999", "secret-B", "ABCD"), submitted[0])
    }
}
