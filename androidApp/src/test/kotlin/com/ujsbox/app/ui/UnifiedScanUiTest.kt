package com.ujsbox.app.ui

import android.app.Application
import android.provider.Settings
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.ujsbox.app.design.UjsBoxTheme
import com.ujsbox.app.ui.scan.UnifiedScanPresentation
import com.ujsbox.app.ui.scan.UnifiedScanTimetableSheet
import com.ujsbox.app.ui.scan.UnifiedScanUnknownSheet
import com.ujsbox.app.ui.scan.dispatchUnifiedScan
import com.ujsbox.feature.academic.AcademicTerm
import com.ujsbox.feature.academic.CourseBlockSummary
import com.ujsbox.feature.academic.SharePrivacyMode
import com.ujsbox.feature.academic.TimetableShareCodec
import com.ujsbox.feature.academic.UjsAcademicCalendar
import com.ujsbox.shared.AppContainer
import com.ujsbox.shared.ScanRoute
import com.ujsbox.shared.UnknownQrKind
import org.junit.After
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
class UnifiedScanUiTest {
    @get:Rule
    val composeRule = createComposeRule()

    private lateinit var context: Application
    private lateinit var container: AppContainer

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        Settings.Global.putFloat(context.contentResolver, Settings.Global.ANIMATOR_DURATION_SCALE, 0f)
        container = TestUiFixtures.createInMemoryContainer()
    }

    @After
    fun tearDown() {
        container.close()
    }

    @Test
    fun dispatchUnifiedScanRoutesAllCategoriesAndSilentlyLaunchesBikeHandoff() {
        val models = RootModels.forContainer(container)
        val nav = RootNavigation(models)
        var presented: UnifiedScanPresentation? = null
        var launchedHandoff: ScanRoute.ExternalAppHandoff? = null

        // 1. Pangguai sticker -> navigates straight to Laundry
        nav.openUnifiedScanner()
        dispatchUnifiedScan(
            rawContent = "https://h5.qiekj.com/skip?NQT=11111111-2222-3333-4444-555555555555",
            context = context,
            models = models,
            navigation = nav,
            canViewRecords = false,
            onPresent = { presented = it },
            externalLauncher = { _, handoff -> launchedHandoff = handoff; true },
        )
        assertFalse(nav.showUnifiedScanner)
        assertEquals(ServicePage.LAUNDRY, nav.page)
        assertNull(presented)
        assertNull(launchedHandoff)

        // 2. Quzhi water -> navigates straight to Water
        dispatchUnifiedScan(
            rawContent = "KLCXKJ-Water,M,A1B2C3D4E5F6",
            context = context,
            models = models,
            navigation = nav,
            canViewRecords = false,
            onPresent = { presented = it },
            externalLauncher = { _, handoff -> launchedHandoff = handoff; true },
        )
        assertEquals(ServicePage.WATER, nav.page)
        assertNull(presented)
        assertNull(launchedHandoff)

        // 3. Quzhi bath -> navigates straight to Bath
        dispatchUnifiedScan(
            rawContent = "https://qzhq.china-qzxy.cn/bath/123",
            context = context,
            models = models,
            navigation = nav,
            canViewRecords = false,
            onPresent = { presented = it },
            externalLauncher = { _, handoff -> launchedHandoff = handoff; true },
        )
        assertEquals(ServicePage.BATH, nav.page)
        assertNull(presented)

        // 4. Bike QR -> silently triggers third-party launcher without any UI sheet
        dispatchUnifiedScan(
            rawContent = "http://www.mobike.com/download/app.html?b=0123456789_1",
            context = context,
            models = models,
            navigation = nav,
            canViewRecords = false,
            onPresent = { presented = it },
            externalLauncher = { _, handoff -> launchedHandoff = handoff; true },
        )
        assertNull(presented)
        assertEquals("com.sankuai.meituan", launchedHandoff?.androidPackage)
        assertEquals("https://www.mobike.com/download/app.html?b=0123456789_1", launchedHandoff?.universalUrl)

        // 5. Timetable share -> presents import sheet
        val term = AcademicTerm.forSemester(2026, "3")
        val shareCode = TimetableShareCodec.encode(
            nickname = "小明",
            term = term,
            termLabel = term.displayLabel,
            courses = listOf(
                CourseBlockSummary(
                    courseId = "math-1",
                    title = "高等数学",
                    room = "三江楼 101",
                    weekday = 1,
                    firstPeriod = 1,
                    periodCount = 2,
                    teacher = "张老师",
                    weeks = listOf(1, 2),
                )
            ),
            termConfig = UjsAcademicCalendar.defaultConfigFor(term),
            privacyMode = SharePrivacyMode.BUSY_ONLY,
        )
        dispatchUnifiedScan(
            rawContent = shareCode,
            context = context,
            models = models,
            navigation = nav,
            canViewRecords = false,
            onPresent = { presented = it },
            externalLauncher = { _, _ -> true },
        )
        assertTrue(presented is UnifiedScanPresentation.TimetableImport)

        // 6. Unknown safe HTTP URL -> presents UnknownResult(HTTP_URL)
        dispatchUnifiedScan(
            rawContent = "https://www.ujs.edu.cn/",
            context = context,
            models = models,
            navigation = nav,
            canViewRecords = false,
            onPresent = { presented = it },
            externalLauncher = { _, _ -> true },
        )
        val unknownUrl = presented as UnifiedScanPresentation.UnknownResult
        assertEquals(UnknownQrKind.HTTP_URL, unknownUrl.route.kind)
        assertEquals("https://www.ujs.edu.cn/", unknownUrl.route.safeUrl)

        // 7. Unknown dangerous scheme -> downgraded to TEXT with null safeUrl
        dispatchUnifiedScan(
            rawContent = "javascript:alert(1)",
            context = context,
            models = models,
            navigation = nav,
            canViewRecords = false,
            onPresent = { presented = it },
            externalLauncher = { _, _ -> true },
        )
        val unknownJs = presented as UnifiedScanPresentation.UnknownResult
        assertEquals(UnknownQrKind.TEXT, unknownJs.route.kind)
        assertNull(unknownJs.route.safeUrl)
    }

    @Test
    fun unknownAndTimetableSheetsRenderMinimalActions() {
        var importedNickname: String? = null
        val term = AcademicTerm.forSemester(2026, "3")
        val shareCode = TimetableShareCodec.encode(
            nickname = "阿杰",
            term = term,
            termLabel = term.displayLabel,
            courses = listOf(
                CourseBlockSummary(
                    courseId = "phy-1",
                    title = "大学物理",
                    room = "三山楼 202",
                    weekday = 2,
                    firstPeriod = 3,
                    periodCount = 2,
                    teacher = "李老师",
                    weeks = listOf(1),
                )
            ),
            termConfig = UjsAcademicCalendar.defaultConfigFor(term),
            privacyMode = SharePrivacyMode.BUSY_ONLY,
        )
        val route = container.scanRouter.route(shareCode) as ScanRoute.TimetableShare

        composeRule.setContent {
            UjsBoxTheme(darkTheme = false, dynamicColor = false) {
                UnifiedScanTimetableSheet(
                    route = route,
                    onImport = { importedNickname = it },
                    onDismiss = {},
                )
            }
        }
        composeRule.waitForIdle()
        composeRule.onNodeWithText("导入课表").assertIsDisplayed().performClick()
        assertEquals("阿杰", importedNickname)
    }

    @Test
    fun unknownTextSheetDoesNotShowOpenButton() {
        val route = ScanRoute.Unknown("javascript:alert(1)", UnknownQrKind.TEXT, null)
        composeRule.setContent {
            UjsBoxTheme(darkTheme = false, dynamicColor = false) {
                UnifiedScanUnknownSheet(
                    route = route,
                    onRescan = {},
                    onDismiss = {},
                )
            }
        }
        composeRule.waitForIdle()
        composeRule.onNodeWithText("复制").assertIsDisplayed()
        composeRule.onNodeWithText("打开").assertDoesNotExist()
        composeRule.onNodeWithText("继续扫码").assertIsDisplayed()
    }

    @Test
    fun unifiedScannerNotPersistedAcrossRestoreAndServicesTabExposesScanAction() {
        val models = RootModels.forContainer(container)
        val nav = RootNavigation(models)
        nav.openUnifiedScanner()
        assertTrue(nav.showUnifiedScanner)

        val saver = RootNavigation.saver(models)
        val saved = with(saver) { androidx.compose.runtime.saveable.SaverScope { true }.save(nav) }
        val restored = checkNotNull(saver.restore(checkNotNull(saved)))
        assertFalse(restored.showUnifiedScanner)

        composeRule.setContent {
            UjsBoxTheme(darkTheme = false, dynamicColor = false) {
                UjsBoxRootScreen(models = models, initialRouteHost = "services")
            }
        }
        composeRule.waitForIdle()
        composeRule.onNodeWithContentDescription("扫一扫").assertIsDisplayed()
    }
}
