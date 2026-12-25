package com.ujsbox.app.ui

import com.ujsbox.app.ui.card.CardLaunchGuardViewModel
import com.ujsbox.core.common.DiagnosticLogStore
import com.ujsbox.core.common.RemoteConfigStore
import com.ujsbox.feature.academic.AcademicViewModel
import com.ujsbox.feature.academic.EmptyClassroomViewModel
import com.ujsbox.feature.bus.BusViewModel
import com.ujsbox.feature.card.CardViewModel
import com.ujsbox.feature.mail.MailViewModel
import com.ujsbox.feature.pangguai.PangguaiViewModel
import com.ujsbox.feature.parcel.ParcelViewModel
import com.ujsbox.feature.portal.CampusHubViewModel
import com.ujsbox.feature.portal.PortalViewModel
import com.ujsbox.feature.quzhi.BathViewModel
import com.ujsbox.feature.quzhi.QuzhiViewModel
import com.ujsbox.feature.volunteer.VolunteerViewModel
import com.ujsbox.schoolauth.CampusAuthViewModel
import com.ujsbox.schoolauth.CampusSessionClient

// Activity-owned instances are shared by tab entries, service pages and system bridges.
internal class RootModels(
    val diagnosticLogStore: DiagnosticLogStore,
    val remoteConfigStore: RemoteConfigStore,
    val campusSessionClient: CampusSessionClient,
    val campusAuthViewModel: CampusAuthViewModel,
    val academicViewModel: AcademicViewModel,
    val emptyClassroomViewModel: EmptyClassroomViewModel,
    val hubViewModel: CampusHubViewModel,
    val mailViewModel: MailViewModel,
    val volunteerViewModel: VolunteerViewModel,
    val portalViewModel: PortalViewModel,
    val pangguaiViewModel: PangguaiViewModel,
    val quzhiViewModel: QuzhiViewModel,
    val bathViewModel: BathViewModel,
    val busViewModel: BusViewModel,
    val parcelViewModel: ParcelViewModel,
    val cardViewModel: CardViewModel,
    val cardLaunchGuard: CardLaunchGuardViewModel = CardLaunchGuardViewModel(),
)
