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
import com.ujsbox.app.ui.card.CardScreen
import com.ujsbox.app.ui.pangguai.PangguaiLaundryPane
import com.ujsbox.app.ui.parcel.ParcelScreen
import com.ujsbox.app.ui.quzhi.QuzhiWaterPane
import com.ujsbox.app.ui.quzhi.WaterOrderNotice
import com.ujsbox.app.ui.study.StudyScreen
import com.ujsbox.feature.academic.AcademicTab

@Composable
internal fun ServiceDestination(
    destination: ServicePage,
    models: RootModels,
    navigation: RootNavigation,
    access: CampusAccess,
    onLogin: () -> Unit,
) {
    when (destination) {
        ServicePage.WATER -> QuzhiWaterPane(models.quzhiViewModel, navigation.requestedScanner == ServicePage.WATER) {
            navigation.consumeScan()
        }
        ServicePage.BATH -> BathScreen(
            viewModel = models.bathViewModel,
            onOpenQuzhiWater = { navigation.page = ServicePage.WATER },
        )
        ServicePage.LAUNDRY -> Column(Modifier.fillMaxSize()) {
            WaterOrderNotice(models.quzhiViewModel) { navigation.page = ServicePage.WATER }
            Box(Modifier.weight(1f)) {
                PangguaiLaundryPane(models.pangguaiViewModel, navigation.requestedScanner == ServicePage.LAUNDRY) {
                    navigation.consumeScan()
                }
            }
        }
        ServicePage.BUS -> BusScreen(models.busViewModel, onBack = { navigation.navigateUp(access.canViewRecords) })
        ServicePage.STUDY -> StudyScreen(
            viewModel = models.emptyClassroomViewModel,
            canViewRecords = access.canViewRecords,
            onLogin = onLogin,
            onOpenTimetable = { navigation.openAcademic(AcademicTab.TIMETABLE) },
        )
        ServicePage.PARCEL -> ParcelScreen(models.parcelViewModel)
        ServicePage.CARD -> CardScreen(models.cardViewModel, onLogin, launchGuard = models.cardLaunchGuard)
        ServicePage.PORTAL, ServicePage.WEB -> PortalScreen(
            viewModel = models.portalViewModel,
            campusSessionClient = models.campusSessionClient,
            onDismissService = if (destination == ServicePage.WEB) ({ navigation.closePage(access.canViewRecords) }) else null,
            onOpenCard = { navigation.openNative("card") },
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
                MailScreen(models.mailViewModel, onLogin)
            } else {
                VolunteerScreen(models.volunteerViewModel, onLogin)
            }
        }
    }
}
