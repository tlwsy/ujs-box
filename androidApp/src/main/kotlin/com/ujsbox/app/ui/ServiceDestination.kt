package com.ujsbox.app.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import com.ujsbox.app.R
import com.ujsbox.app.design.UjsEmptyStateView
import com.ujsbox.app.ui.bath.BathScreen
import com.ujsbox.app.ui.bus.BusScreen
import com.ujsbox.app.ui.card.CardLaunchGuardViewModel
import com.ujsbox.app.ui.card.CardScreen
import com.ujsbox.app.ui.feedback.FeedbackScreen
import com.ujsbox.app.ui.mail.MailScreen
import com.ujsbox.app.ui.pangguai.PangguaiLaundryPane
import com.ujsbox.app.ui.parcel.ParcelScreen
import com.ujsbox.app.ui.quzhi.QuzhiWaterPane
import com.ujsbox.app.ui.quzhi.WaterOrderNotice
import com.ujsbox.app.ui.study.StudyScreen
import com.ujsbox.feature.academic.AcademicTab
import com.ujsbox.feature.academic.EmptyClassroomViewModel
import com.ujsbox.feature.bus.BusViewModel
import com.ujsbox.feature.card.CardViewModel
import com.ujsbox.feature.feedback.FeedbackViewModel
import com.ujsbox.feature.mail.MailViewModel
import com.ujsbox.feature.pangguai.PangguaiViewModel
import com.ujsbox.feature.parcel.ParcelViewModel
import com.ujsbox.feature.portal.PortalViewModel
import com.ujsbox.feature.quzhi.BathViewModel
import com.ujsbox.feature.quzhi.QuzhiViewModel
import com.ujsbox.feature.volunteer.VolunteerViewModel

@Composable
internal fun ServiceDestination(
    destination: ServicePage,
    models: RootModels,
    navigation: RootNavigation,
    access: CampusAccess,
    onLogin: () -> Unit,
) {
    when (destination) {
        ServicePage.WATER -> QuzhiWaterPane(
            viewModel = models.viewModel<QuzhiViewModel>(),
            scanOnEntry = navigation.requestedScanner == ServicePage.WATER,
            promptLoginOnEntry = navigation.pendingLoginPromptPage == ServicePage.WATER,
            onLoginPromptConsumed = navigation::consumeLoginPrompt,
        ) {
            navigation.consumeScan()
        }
        ServicePage.BATH -> BathScreen(
            viewModel = models.viewModel<BathViewModel>(),
            onOpenQuzhiWater = { navigation.openNative("water", access.canViewRecords) },
        )
        ServicePage.LAUNDRY -> Column(Modifier.fillMaxSize()) {
            WaterOrderNotice(models.viewModel<QuzhiViewModel>()) {
                navigation.openNative("water", access.canViewRecords)
            }
            Box(Modifier.weight(1f)) {
                PangguaiLaundryPane(
                    viewModel = models.viewModel<PangguaiViewModel>(),
                    scanOnEntry = navigation.requestedScanner == ServicePage.LAUNDRY,
                    promptLoginOnEntry = navigation.pendingLoginPromptPage == ServicePage.LAUNDRY,
                    onLoginPromptConsumed = navigation::consumeLoginPrompt,
                ) {
                    navigation.consumeScan()
                }
            }
        }
        ServicePage.BUS -> BusScreen(
            viewModel = models.viewModel<BusViewModel>(),
            onBack = { navigation.navigateUp(access.canViewRecords) },
        )
        ServicePage.STUDY -> StudyScreen(
            viewModel = models.viewModel<EmptyClassroomViewModel>(),
            canViewRecords = access.canViewRecords,
            onLogin = onLogin,
            onOpenTimetable = { navigation.openAcademic(AcademicTab.TIMETABLE, access.canViewRecords) },
        )
        ServicePage.PARCEL -> ParcelScreen(models.viewModel<ParcelViewModel>())
        ServicePage.CARD -> CardScreen(
            viewModel = models.viewModel<CardViewModel>(),
            onLogin = onLogin,
            openPaymentCodeOnEntry = navigation.pendingCardPaymentCode,
            onPaymentCodeEntryConsumed = navigation::consumeCardPaymentCode,
            launchGuard = models.viewModel<CardLaunchGuardViewModel>(),
        )
        ServicePage.FEEDBACK -> FeedbackScreen(models.viewModel<FeedbackViewModel>())
        ServicePage.PORTAL, ServicePage.WEB -> PortalScreen(
            viewModel = models.viewModel<PortalViewModel>(),
            campusSessionClient = models.campusSessionClient,
            onDismissService = if (destination == ServicePage.WEB) ({ navigation.closePage(access.canViewRecords) }) else null,
            onOpenCard = { navigation.openNative("card", access.canViewRecords) },
            onLogin = onLogin,
        )
        ServicePage.MAIL, ServicePage.VOLUNTEER -> {
            if (!access.canViewRecords) {
                UjsEmptyStateView(
                    iconRes = R.drawable.ic_person,
                    title = "登录江苏大学统一身份认证",
                    description = "登录后即可使用校园邮箱和志愿服务。",
                    actionLabel = "去登录",
                    onAction = onLogin,
                )
            } else if (destination == ServicePage.MAIL) {
                MailScreen(models.viewModel<MailViewModel>(), onLogin)
            } else {
                VolunteerScreen(models.viewModel<VolunteerViewModel>(), onLogin)
            }
        }
    }
}
