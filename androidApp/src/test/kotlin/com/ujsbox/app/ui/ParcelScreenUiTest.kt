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
import com.ujsbox.app.design.UjsBoxTheme
import com.ujsbox.app.ui.parcel.ParcelScreen
import com.ujsbox.core.common.MaintenanceNotice
import com.ujsbox.core.common.ModuleAvailability
import com.ujsbox.core.common.ModuleId
import com.ujsbox.feature.parcel.ParcelUiEvent
import com.ujsbox.shared.AppContainer
import org.junit.After
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(application = Application::class, sdk = [35], qualifiers = "w411dp-h891dp-xxhdpi")
class ParcelScreenUiTest {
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
    fun parcelScreenSwitchesTabsImportsPickupCodeAndHandlesMaintenance() {
        val viewModel = container.makeParcelViewModel()
        composeRule.setContent {
            UjsBoxTheme(darkTheme = false, dynamicColor = false) {
                ParcelScreen(viewModel = viewModel)
            }
        }
        composeRule.waitForIdle()

        composeRule.onNodeWithText("输入运单号").assertIsDisplayed()
        composeRule.onNodeWithText("暂无待取件").assertIsDisplayed()
        composeRule.onNodeWithText("超时提醒").performScrollTo().assertIsDisplayed()

        composeRule.onNodeWithText("身份码").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithText("淘宝身份码").assertIsDisplayed()
        composeRule.onNodeWithText("登录淘宝").assertIsDisplayed()

        composeRule.onNodeWithText("取件码").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithText("暂无待取件").assertIsDisplayed()

        composeRule.runOnIdle {
            viewModel.onEvent(
                ParcelUiEvent.ImportFromText("【菜鸟驿站】您的京东快递已到江苏大学西山菜鸟驿站，取件码 3-2-1048"),
            )
        }
        composeRule.waitForIdle()

        composeRule.onNodeWithText("3-2-1048").assertIsDisplayed()
        composeRule.onAllNodesWithText("西山菜鸟驿站", substring = true).onFirst().assertIsDisplayed()

        composeRule.onNodeWithText("标记已取").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithText("暂无待取件").assertIsDisplayed()
        composeRule.onNodeWithText("已取历史 (1)").assertIsDisplayed()

        composeRule.runOnIdle {
            viewModel.onEvent(ParcelUiEvent.SetIdentityForegroundActive(false))
        }
        composeRule.waitForIdle()

        composeRule.runOnIdle {
            container.remoteConfigStore.setModuleAvailabilityOverride(
                ModuleId.PARCEL,
                ModuleAvailability.Maintenance(
                    MaintenanceNotice("驿站取件维护中", "临时维护，请稍后再试", null),
                ),
            )
        }
        composeRule.waitForIdle()
        composeRule.onNodeWithText("驿站取件维护中").assertIsDisplayed()
        composeRule.onNodeWithText("在隔离网页中打开官方页面").assertIsDisplayed()
    }

    @Test
    fun parcelScreenRendersNativeBarcodeCountdownAndSyncedJdParcel() {
        val now = System.currentTimeMillis()
        val gateway = object : com.ujsbox.feature.parcel.ParcelNativeGateway {
            override suspend fun hasSession(): Boolean = true
            override suspend fun importSessionCookies(cookies: List<com.ujsbox.feature.parcel.ParcelSessionCookie>) = true
            override suspend fun clearSession() = Unit
            override suspend fun fetchIdentityCode() = com.ujsbox.feature.parcel.ParcelMtopResult.Success(
                com.ujsbox.feature.parcel.NativeIdentityPayload("CN-TEST-987654321", now, now + 60_000L, 60),
            )
            override suspend fun fetchPendingParcels() = com.ujsbox.feature.parcel.ParcelMtopResult.Success(
                listOf(
                    com.ujsbox.feature.parcel.OfficialParcelItem(
                        externalId = "ord-jd-ui-1",
                        pickupCode = "5-2-9901",
                        waybillNo = "JD1234567890",
                        stationName = "江苏大学西山菜鸟驿站",
                        courier = "京东物流",
                        shelfOrLocker = "5号架",
                        arrivedAtEpochMillis = now,
                    ),
                ),
            )
            override suspend fun searchWaybill(waybillNo: String) = com.ujsbox.feature.parcel.ParcelMtopResult.Success(
                com.ujsbox.feature.parcel.WaybillSearchResult(
                    waybillNo = waybillNo,
                    courier = "京东物流",
                    statusLabel = "派送中",
                    autoTrackOnArrival = true,
                    traces = listOf(
                        com.ujsbox.feature.parcel.WaybillTraceNode(
                            actionDesc = "派送中",
                            formatTime = "12-23 15:00",
                            detail = "快递员正在派送至江苏大学西山驿站",
                        ),
                    ),
                ),
            )
        }
        val entry = com.ujsbox.feature.parcel.ParcelModuleEntry(container.remoteConfigStore)
        val driver = app.cash.sqldelight.driver.jdbc.sqlite.JdbcSqliteDriver(
            app.cash.sqldelight.driver.jdbc.sqlite.JdbcSqliteDriver.IN_MEMORY,
        )
        com.ujsbox.core.storage.db.UjsBoxCache.Schema.create(driver)
        val cache = com.ujsbox.core.storage.NamespacedCacheStore(driver)
        val repo = com.ujsbox.feature.parcel.ParcelRepository(cache)
        val viewModel = com.ujsbox.feature.parcel.ParcelViewModel(entry, repo, gateway)

        try {
            composeRule.setContent {
                UjsBoxTheme(darkTheme = false, dynamicColor = false) {
                    ParcelScreen(viewModel = viewModel)
                }
            }
            composeRule.waitForIdle()

            composeRule.onNodeWithText("5-2-9901").assertIsDisplayed()
            composeRule.onNodeWithText("官方同步").assertIsDisplayed()
            composeRule.onAllNodesWithText("京东物流", substring = true).onFirst().assertIsDisplayed()

            composeRule.runOnIdle {
                viewModel.onEvent(ParcelUiEvent.SearchWaybill("JD9988776655"))
            }
            composeRule.waitForIdle()
            composeRule.onNodeWithText("在途快递").assertIsDisplayed()
            composeRule.onAllNodesWithText("派送中", substring = true).onFirst().assertIsDisplayed()

            composeRule.onNodeWithText("身份码").performClick()
            composeRule.waitForIdle()
            composeRule.onNodeWithText("淘宝身份码").assertIsDisplayed()
            composeRule.onNodeWithText("横屏放大").assertIsDisplayed()
        } finally {
            cache.close()
        }
    }
}
