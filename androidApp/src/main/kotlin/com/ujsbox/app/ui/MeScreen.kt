package com.ujsbox.app.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.KeyboardType
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.ujsbox.app.BuildConfig
import com.ujsbox.app.R
import com.ujsbox.app.design.LocalUjsSemanticColors
import com.ujsbox.app.design.UjsRadius
import com.ujsbox.app.design.UjsSpacing
import com.ujsbox.app.design.UjsTouchTarget
import com.ujsbox.app.design.tabularNumbers
import com.ujsbox.app.ui.academic.grades.formatGpaValue
import com.ujsbox.app.ui.academic.grades.formatGradeCredits
import com.ujsbox.app.ui.bath.formatBathYuanFromFen
import com.ujsbox.app.ui.card.formatYuanFromFen
import com.ujsbox.app.ui.dashboard.DashboardCustomizationSheet
import com.ujsbox.app.ui.parcel.ParcelWebSessionCoordinator
import com.ujsbox.app.ui.settings.AboutUjsBoxSheet
import com.ujsbox.app.ui.settings.AppearanceSettingsSheet
import com.ujsbox.app.ui.settings.DataAndCacheSheet
import com.ujsbox.app.ui.settings.NotificationCenterSheet
import com.ujsbox.app.ui.settings.OnboardingGuideSheet
import com.ujsbox.app.ui.settings.displayLabel
import com.ujsbox.feature.academic.AcademicUiState
import com.ujsbox.feature.academic.AcademicViewModel
import com.ujsbox.feature.card.CardUiState
import com.ujsbox.feature.card.CardViewModel
import com.ujsbox.feature.feedback.FeedbackViewModel
import com.ujsbox.feature.mail.MailViewModel
import com.ujsbox.feature.pangguai.PangguaiAuthState
import com.ujsbox.feature.pangguai.PangguaiUiEvent
import com.ujsbox.feature.pangguai.PangguaiViewModel
import com.ujsbox.feature.parcel.ParcelUiEvent
import com.ujsbox.feature.parcel.ParcelUiState
import com.ujsbox.feature.parcel.ParcelViewModel
import com.ujsbox.feature.portal.AppUxPreferencesViewModel
import com.ujsbox.feature.portal.CampusHubViewModel
import com.ujsbox.feature.quzhi.BathUiEvent
import com.ujsbox.feature.quzhi.BathViewModel
import com.ujsbox.feature.quzhi.QuzhiAccountState
import com.ujsbox.feature.quzhi.QuzhiViewModel
import com.ujsbox.feature.volunteer.VolunteerViewModel
import com.ujsbox.schoolauth.CampusAuthUiState
import com.ujsbox.schoolauth.CampusAutoLoginStatus
import com.ujsbox.shared.AppAccountManagementCoordinator
import com.ujsbox.shared.AppAccountService
import com.ujsbox.shared.AppDataWipeResult
import com.ujsbox.shared.AppSignOutResult
import com.ujsbox.shared.AppUpdateViewModel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.mapNotNull
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull

@Composable
internal fun MeScreen(
    hub: CampusHubViewModel,
    uxPrefs: AppUxPreferencesViewModel,
    auth: CampusAuthUiState,
    signedIn: Boolean,
    offline: Boolean,
    academic: AcademicViewModel,
    volunteer: VolunteerViewModel,
    mail: MailViewModel,
    card: CardViewModel,
    water: QuzhiViewModel,
    bath: BathViewModel,
    laundry: PangguaiViewModel,
    feedback: FeedbackViewModel,
    parcel: ParcelViewModel,
    dynamicColorEnabled: Boolean,
    onSetDynamicColor: (Boolean) -> Unit,
    onClearCaches: () -> Unit,
    appUpdate: AppUpdateViewModel,
    accountManagement: AppAccountManagementCoordinator,
    hasUnsettledWaterSession: () -> Boolean,
    onWipeAllData: suspend () -> AppDataWipeResult,
    onLogin: () -> Unit,
    onTimetable: () -> Unit,
    onGrades: () -> Unit,
    onNative: (String) -> Unit,
    onDiagnostics: (() -> Unit)?,
    autoLogin: CampusAutoLoginStatus = CampusAutoLoginStatus(),
    onTriggerAutoLogin: () -> Unit = onLogin,
) {
    val scope = rememberCoroutineScope()
    val semantic = LocalUjsSemanticColors.current
    val uxState by uxPrefs.state.collectAsStateWithLifecycle()
    val updateState by appUpdate.state.collectAsStateWithLifecycle()
    val hours by volunteer.state.collectAsStateWithLifecycle()
    val inbox by mail.headline.collectAsStateWithLifecycle()
    val classes by academic.state.collectAsStateWithLifecycle()
    val cardState by card.state.collectAsStateWithLifecycle()
    val cardHeadline by card.headline.collectAsStateWithLifecycle()
    val waterAccount by water.accountState.collectAsStateWithLifecycle()
    val bathHeadline by bath.headline.collectAsStateWithLifecycle()
    val laundryAccount by laundry.authState.collectAsStateWithLifecycle()
    val feedbackSummary by feedback.summaryState.collectAsStateWithLifecycle()
    val parcelHeadline by parcel.headline.collectAsStateWithLifecycle()
    val parcelState by parcel.state.collectAsStateWithLifecycle()
    val summary = hours.summary.takeIf { signedIn || offline }
    val grades = (classes as? AcademicUiState.Content)?.gradesState
    val metrics = grades?.autoSummary?.allCourses
    val student = (auth as? CampusAuthUiState.Authenticated)?.studentId?.takeIf { signedIn }
    var manageCards by remember { mutableStateOf(false) }
    var editGoal by remember(student, signedIn) { mutableStateOf(false) }
    var showAppearance by remember { mutableStateOf(false) }
    var showNotifications by remember { mutableStateOf(false) }
    var showDataCache by remember { mutableStateOf(false) }
    var showAbout by remember { mutableStateOf(false) }
    var showGuide by remember { mutableStateOf(false) }
    var confirmLogoutService by remember { mutableStateOf<AppAccountService?>(null) }
    var logoutBusy by remember { mutableStateOf(false) }
    var logoutBlockedMessage by remember { mutableStateOf<String?>(null) }
    var logoutFeedback by remember { mutableStateOf<String?>(null) }

    val parcelContent = parcelState as? ParcelUiState.Content
    val parcelHasOfficialSession = parcelContent != null &&
        (parcelContent.hasNativeSession || parcelContent.hasOfficialSessionHint)
    val campusNeedsRelogin = auth is CampusAuthUiState.Error ||
        auth is CampusAuthUiState.VpnConflict ||
        auth is CampusAuthUiState.CaptchaRequired ||
        auth is CampusAuthUiState.SliderCaptchaRequired ||
        auth is CampusAuthUiState.WebLoginRequired ||
        autoLogin.sessionKickedOut ||
        autoLogin.isAutoLoginPaused
    val signedOutNotice = (auth as? CampusAuthUiState.SignedOut)?.noticeMessage?.takeIf { it.isNotBlank() }
    val identity = when {
        offline -> "校园账号 · 离线缓存"
        autoLogin.isAutoLoggingIn -> "正在自动恢复校园连接…"
        auth is CampusAuthUiState.Authenticated -> student ?: "正在确认登录状态"
        auth is CampusAuthUiState.SignedOut && autoLogin.isAutoLoginPaused -> "自动登录已暂停"
        auth is CampusAuthUiState.SignedOut && autoLogin.sessionKickedOut -> "校园会话已下线"
        auth is CampusAuthUiState.SignedOut && autoLogin.hasLoggedInBefore -> "当前线路未连接"
        auth is CampusAuthUiState.SignedOut -> "登录校园账号"
        auth is CampusAuthUiState.SigningIn -> if (autoLogin.hasLoggedInBefore) "正在重新连接" else "正在登录"
        auth is CampusAuthUiState.CaptchaRequired ||
            auth is CampusAuthUiState.SliderCaptchaRequired ||
            auth is CampusAuthUiState.WebLoginRequired -> "待完成验证 · 点此继续"
        auth is CampusAuthUiState.Error -> "会话已下线或连接异常 · 点此恢复"
        auth is CampusAuthUiState.VpnConflict -> "疑似网络冲突 · 点此排查"
        else -> "登录校园账号"
    }
    val campusAccountDetail = when {
        autoLogin.isAutoLoggingIn -> "正在自动恢复校园连接…"
        signedIn -> when {
            autoLogin.isAutoLoginPaused -> "已连接 · 自动登录已暂停"
            autoLogin.autoLoginEnabled -> "已连接 · 已开启自动登录"
            autoLogin.hasSavedCredentials -> "已连接 · 已存密码（可一键重登）"
            else -> "已连接 · 切换网络或配置自动登录"
        }
        offline -> "离线缓存 · 恢复网络后自动同步"
        autoLogin.sessionKickedOut -> autoLogin.lastFailure?.userMessage
            ?: signedOutNotice
            ?: "可能因其他设备或网页登录下线，本地数据未丢失"
        autoLogin.hasLoggedInBefore -> autoLogin.lastFailure?.userMessage
            ?: signedOutNotice
            ?: "当前网络线路未连接，可切换线路或重新连接"
        else -> identity
    }
    val cardStatus = when {
        !signedIn && !offline -> "需先登录统一身份认证"
        cardState is CardUiState.CardAuthRequired -> "待授权或已过期 · 一键重连"
        cardState is CardUiState.Error -> "连接异常 · 点此重试"
        cardState is CardUiState.VpnConflict -> "疑似网络冲突 · 点此排查"
        cardHeadline.available -> listOfNotNull(
            cardHeadline.balanceFen?.let { "已连接 · ¥${formatYuanFromFen(it)}" } ?: "已连接",
            if (cardHeadline.fromCache) "缓存" else null,
        ).joinToString(" · ")
        else -> "点击授权或查看状态"
    }
    val bathStatus = when {
        bathHeadline.isMaintenance -> "维护中"
        bathHeadline.available -> {
            val fen = bathHeadline.logisticsBalanceFen ?: bathHeadline.campusBalanceFen
            if (fen != null) "已登录 · ${formatBathYuanFromFen(fen)}" else "已登录"
        }
        else -> "未登录 · 趣智后勤/校园"
    }
    val waterStatus = when (waterAccount) {
        is QuzhiAccountState.SignedIn -> "已登录 · 管理饮水设备"
        is QuzhiAccountState.SmsCodeSent -> "等待短信验证"
        is QuzhiAccountState.Error -> "登录已过期或异常 · 一键重登"
        QuzhiAccountState.SignedOut -> "未登录"
    }
    val laundryStatus = when (laundryAccount) {
        PangguaiAuthState.SignedIn -> "已登录 · 管理设备与提醒"
        PangguaiAuthState.CodeSent -> "等待短信验证"
        is PangguaiAuthState.Error -> "登录已过期或异常 · 一键重登"
        PangguaiAuthState.SignedOut -> "未登录"
    }
    val parcelStatus = when {
        parcelHeadline.isMaintenance -> "维护中"
        parcelHeadline.pendingCount > 0 -> "已连接 · ${parcelHeadline.pendingCount} 件待取"
        parcelHeadline.inTransitCount > 0 -> "已连接 · ${parcelHeadline.inTransitCount} 件在途"
        parcelHasOfficialSession -> "已授权 · 淘宝 / 菜鸟身份码"
        else -> "独立授权 · 淘宝 / 菜鸟身份码"
    }
    Column(
        modifier = Modifier.fillMaxSize().verticalScroll(rememberScrollState())
            .padding(start = UjsSpacing.lg, end = UjsSpacing.lg, bottom = UjsSpacing.xxl),
        verticalArrangement = Arrangement.spacedBy(UjsSpacing.md),
    ) {
        Surface(
            onClick = onLogin,
            shape = UjsRadius.cardShape,
            color = MaterialTheme.colorScheme.surfaceContainer,
            modifier = Modifier.fillMaxWidth(),
        ) {
            Row(Modifier.padding(UjsSpacing.lg), verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(UjsSpacing.md)) {
                Icon(painterResource(R.drawable.ic_person), null, Modifier.size(UjsSpacing.xxxl), tint = MaterialTheme.colorScheme.primary)
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(UjsSpacing.xs)) {
                    Text(identity, style = MaterialTheme.typography.titleLarge.tabularNumbers())
                    Text("江苏大学统一身份认证 · ${auth.activeNetworkMode().displayLabel()}",
                        style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    if (signedIn && inbox.available && inbox.accountAddress.isNotBlank()) {
                        Text(inbox.accountAddress, style = MaterialTheme.typography.bodyMedium)
                    } else if (!signedIn && !offline && autoLogin.hasLoggedInBefore) {
                        Text(
                            text = autoLogin.lastFailure?.userMessage
                                ?: signedOutNotice
                                ?: if (autoLogin.sessionKickedOut) {
                                    "可能因其他设备或网页登录下线，本地数据未丢失"
                                } else {
                                    "当前网络线路未连接，可切换线路或重新连接"
                                },
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
                val canQuickAutoLogin = autoLogin.hasSavedCredentials && !autoLogin.isAutoLoggingIn
                if (!signedIn && !offline && canQuickAutoLogin) {
                    FilledTonalButton(
                        onClick = onTriggerAutoLogin,
                        shape = UjsRadius.capsuleShape,
                        modifier = Modifier.heightIn(min = UjsTouchTarget.minimum),
                    ) {
                        Text("一键重登")
                    }
                } else {
                    Icon(painterResource(R.drawable.ic_chevron_right), "管理校园账号")
                }
            }
        }
        if (signedIn || offline) {
            Surface(shape = UjsRadius.cardShape, color = MaterialTheme.colorScheme.surfaceContainerLow) {
                BoxWithConstraints(Modifier.fillMaxWidth()) {
                    val wide = maxWidth >= UjsTouchTarget.minimum * 6 * LocalDensity.current.fontScale
                    FlowRow(Modifier.fillMaxWidth(), maxItemsInEachRow = if (wide) 3 else 1) {
                        Asset(Modifier.weight(1f), "志愿时长", summary?.let { "${it.totalHours} h" } ?: "—",
                            when {
                                hours.loading -> "同步中"
                                summary?.fromCache == true -> "本地缓存"
                                hours.error != null -> "查看详情"
                                else -> summary?.let { "${it.activityCount} 项活动" } ?: "暂无记录"
                            }) { onNative("volunteer") }
                        Asset(Modifier.weight(1f), "GPA", formatGpaValue(metrics?.gpa), when {
                            grades?.isLoading == true -> "同步中"
                            metrics == null || metrics.countedCourseCount == 0 -> "查看成绩"
                            else -> "${formatGradeCredits(metrics.totalCredits)} 学分" + if (grades.isOfflineCached) " · 缓存" else ""
                        }, onGrades)
                        Asset(Modifier.weight(1f), "未读邮件", if (inbox.available) inbox.totalUnread.toString() else "—",
                            if (inbox.fromCache) "本地缓存" else "收件箱") { onNative("mail") }
                    }
                }
            }
            if (grades != null && metrics != null && metrics.countedCourseCount > 0) {
                Text("成绩统计范围 · ${grades.selectedScopeLabel}", style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
        SettingsGroup("账号中心") {
            SettingsRow(
                icon = R.drawable.ic_school,
                title = "江苏大学统一身份认证",
                detail = campusAccountDetail,
                alert = campusNeedsRelogin,
                onSignOut = if (signedIn || offline || autoLogin.hasLoggedInBefore) ({ confirmLogoutService = AppAccountService.CAMPUS }) else null,
                onOpen = onLogin,
            )
            SettingsRow(
                icon = R.drawable.ic_credit_card,
                title = "校园一卡通",
                detail = cardStatus,
                alert = cardState is CardUiState.CardAuthRequired || cardState is CardUiState.Error || cardState is CardUiState.VpnConflict,
                onSignOut = if (cardHeadline.available) ({ confirmLogoutService = AppAccountService.CARD }) else null,
                onOpen = { onNative("card") },
            )
            SettingsRow(
                icon = R.drawable.ic_water_drop,
                title = "趣智饮水",
                detail = waterStatus,
                alert = waterAccount is QuzhiAccountState.Error,
                onSignOut = if (waterAccount is QuzhiAccountState.SignedIn) ({ confirmLogoutService = AppAccountService.QUZHI }) else null,
                onOpen = { onNative("water") },
            )
            SettingsRow(
                icon = R.drawable.ic_shower,
                title = "洗浴热水",
                detail = bathStatus,
                onSignOut = if (bathHeadline.available) ({ confirmLogoutService = AppAccountService.BATH }) else null,
                onOpen = { onNative("bath") },
            )
            SettingsRow(
                icon = R.drawable.ic_local_laundry_service,
                title = "胖乖生活",
                detail = laundryStatus,
                alert = laundryAccount is PangguaiAuthState.Error,
                onSignOut = if (laundryAccount == PangguaiAuthState.SignedIn) ({ confirmLogoutService = AppAccountService.PANGGUAI }) else null,
                onOpen = { onNative("laundry") },
            )
            SettingsRow(
                icon = R.drawable.ic_inventory_2,
                title = "驿站取件",
                detail = parcelStatus,
                onSignOut = if (parcelHasOfficialSession) ({ confirmLogoutService = AppAccountService.PARCEL }) else null,
                onOpen = { onNative("parcel") },
            )
        }
        logoutFeedback?.let { message ->
            Text(
                text = message,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.primary,
                modifier = Modifier.padding(horizontal = UjsSpacing.xs),
            )
        }
        SettingsGroup("个性化") {
            SettingsRow(R.drawable.ic_dashboard, "今日首页自定义", "调整快捷入口、卡片顺序与密度") { manageCards = true }
            SettingsRow(R.drawable.ic_volunteer_activism, "志愿服务目标", when {
                offline -> "重新连接后设置"
                !signedIn -> "登录后设置"
                summary != null -> "${summary.goalHours} 小时"
                hours.loading -> "正在同步"
                else -> "进入志愿服务同步后设置"
            }) {
                when {
                    !signedIn -> onLogin()
                    summary == null -> onNative("volunteer")
                    else -> editGoal = true
                }
            }
            if (signedIn && hours.error != null && summary != null) {
                Text("志愿数据或目标未能同步，请进入志愿服务核对。",
                    modifier = Modifier.padding(horizontal = UjsSpacing.lg, vertical = UjsSpacing.sm),
                    color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
            }
        }
        SettingsGroup("设置") {
            SettingsRow(
                icon = R.drawable.ic_visibility,
                title = "外观主题",
                detail = uxState.appearanceMode.displayLabel(),
            ) { showAppearance = true }
            SettingsRow(
                icon = R.drawable.ic_notifications,
                title = "通知与提醒",
                detail = if (uxState.dndEnabled) {
                    "免打扰 ${uxState.dndStartHour.toString().padStart(2, '0')}:00–${uxState.dndEndHour.toString().padStart(2, '0')}:00"
                } else {
                    "课表、出分、洗衣、取件与低余额提醒"
                },
            ) { showNotifications = true }
            SettingsRow(
                icon = R.drawable.ic_delete,
                title = "数据与缓存",
                detail = "清理缓存、布局重置与一键清除本地数据",
            ) { showDataCache = true }
            SettingsRow(
                icon = R.drawable.ic_school,
                title = "新手引导与账号说明",
                detail = "查看各服务登录方式与隐私边界",
            ) { showGuide = true }
            SettingsRow(
                icon = R.drawable.ic_tune,
                title = "关于 UJS Box",
                detail = if (updateState.hasUnreadUpdateBadge) {
                    "版本 ${BuildConfig.VERSION_NAME} · 有新版本"
                } else {
                    "版本 ${BuildConfig.VERSION_NAME}"
                },
                showBadgeDot = updateState.hasUnreadUpdateBadge,
                badgeDotColor = semantic.onSuccessContainer,
            ) { showAbout = true }
        }
        SettingsGroup("支持与反馈") {
            val feedbackDetail = when {
                feedbackSummary.unreadCount > 0 -> "${feedbackSummary.unreadCount} 条新回复"
                feedbackSummary.pendingOutboxCount > 0 -> "${feedbackSummary.pendingOutboxCount} 条待同步"
                feedbackSummary.activeTicketCount > 0 -> "${feedbackSummary.activeTicketCount} 条处理中"
                else -> ""
            }
            SettingsRow(R.drawable.ic_edit, "意见反馈", feedbackDetail) { onNative("feedback") }
        }
        if (onDiagnostics != null) {
            SettingsGroup("系统与诊断") {
                SettingsRow(R.drawable.ic_tune, if (BuildConfig.DEBUG) "开发者面板" else "运行诊断",
                    "校园会话诊断与运行日志", onOpen = onDiagnostics)
            }
        }
    }
    if (manageCards) DashboardCustomizationSheet(hub) { manageCards = false }
    if (showAppearance) {
        AppearanceSettingsSheet(
            uxPrefs = uxPrefs,
            dynamicColorEnabled = dynamicColorEnabled,
            onSetDynamicColor = onSetDynamicColor,
            onDismiss = { showAppearance = false },
        )
    }
    if (showNotifications) {
        NotificationCenterSheet(
            uxPrefs = uxPrefs,
            academic = academic,
            card = card,
            laundry = laundry,
            parcel = parcel,
            onOpenTimetable = onTimetable,
            onOpenGrades = onGrades,
            onOpenNative = onNative,
            onDismiss = { showNotifications = false },
        )
    }
    if (showDataCache) {
        DataAndCacheSheet(
            hasUnsettledWaterSession = hasUnsettledWaterSession,
            onClearCaches = onClearCaches,
            onResetDashboard = hub::resetDashboardPreferences,
            onReopenOnboarding = {
                uxPrefs.resetOnboarding()
                showGuide = true
            },
            onWipeAllData = onWipeAllData,
            onOpenWater = { onNative("water") },
            onDismiss = { showDataCache = false },
        )
    }
    if (showAbout) {
        AboutUjsBoxSheet(
            appUpdate = appUpdate,
            onOpenFeedback = { onNative("feedback") },
            onOpenGuide = { showGuide = true },
            onDismiss = { showAbout = false },
        )
    }
    if (showGuide) {
        OnboardingGuideSheet(
            campusStatus = if (signedIn) "已连接" else if (offline) "离线缓存" else "未登录",
            campusSignedIn = signedIn,
            waterStatus = when (waterAccount) {
                is QuzhiAccountState.SignedIn -> "已登录"
                is QuzhiAccountState.SmsCodeSent -> "待验证"
                is QuzhiAccountState.Error -> "需检查"
                QuzhiAccountState.SignedOut -> "未登录"
            },
            laundryStatus = when (laundryAccount) {
                PangguaiAuthState.SignedIn -> "已登录"
                PangguaiAuthState.CodeSent -> "待验证"
                is PangguaiAuthState.Error -> "需检查"
                PangguaiAuthState.SignedOut -> "未登录"
            },
            parcelStatus = parcelStatus,
            onLoginCampus = onLogin,
            onOpenService = onNative,
            onSkip = uxPrefs::dismissOnboarding,
            onDismiss = { showGuide = false },
        )
    }
    if (editGoal && signedIn && summary != null) {
        GoalPicker(summary.goalHours, onDismiss = { editGoal = false }) {
            volunteer.updateGoal(it)
            editGoal = false
        }
    }
    confirmLogoutService?.let { service ->
        AlertDialog(
            onDismissRequest = { if (!logoutBusy) confirmLogoutService = null },
            shape = UjsRadius.cardShape,
            title = { Text("退出${service.displayTitle()}？") },
            text = { Text(service.logoutHint()) },
            confirmButton = {
                TextButton(
                    enabled = !logoutBusy,
                    onClick = {
                        logoutBusy = true
                        scope.launch {
                            if (service == AppAccountService.PARCEL) {
                                logoutFeedback = performParcelTwoPhaseLogout(parcel)
                                logoutBusy = false
                                confirmLogoutService = null
                                return@launch
                            }
                            val result = accountManagement.signOut(service)
                            logoutBusy = false
                            confirmLogoutService = null
                            when (result) {
                                AppSignOutResult.Success -> {
                                    when (service) {
                                        AppAccountService.BATH -> bath.onEvent(BathUiEvent.Refresh)
                                        AppAccountService.PANGGUAI -> laundry.onEvent(PangguaiUiEvent.Refresh)
                                        AppAccountService.CARD,
                                        AppAccountService.CAMPUS,
                                        AppAccountService.QUZHI,
                                        AppAccountService.PARCEL -> Unit
                                    }
                                    logoutFeedback = "已退出${service.displayTitle()}"
                                }
                                is AppSignOutResult.BlockedByUnsettledWater -> {
                                    logoutBlockedMessage = result.message
                                }
                                is AppSignOutResult.Failed -> {
                                    logoutFeedback = result.message
                                }
                            }
                        }
                    },
                    modifier = Modifier.heightIn(min = UjsTouchTarget.minimum),
                ) {
                    Text(if (logoutBusy) "退出中…" else "退出登录", color = MaterialTheme.colorScheme.error)
                }
            },
            dismissButton = {
                TextButton(
                    enabled = !logoutBusy,
                    onClick = { confirmLogoutService = null },
                    modifier = Modifier.heightIn(min = UjsTouchTarget.minimum),
                ) {
                    Text("取消")
                }
            },
        )
    }
    logoutBlockedMessage?.let { message ->
        AlertDialog(
            onDismissRequest = { logoutBlockedMessage = null },
            shape = UjsRadius.cardShape,
            title = { Text("暂不可退出趣智饮水") },
            text = { Text(message) },
            confirmButton = {
                TextButton(
                    onClick = {
                        logoutBlockedMessage = null
                        onNative("water")
                    },
                    modifier = Modifier.heightIn(min = UjsTouchTarget.minimum),
                ) {
                    Text("前往趣智饮水核对")
                }
            },
            dismissButton = {
                TextButton(
                    onClick = { logoutBlockedMessage = null },
                    modifier = Modifier.heightIn(min = UjsTouchTarget.minimum),
                ) {
                    Text("知道了")
                }
            },
        )
    }
}

private suspend fun performParcelTwoPhaseLogout(parcel: ParcelViewModel): String {
    val current = parcel.state.value as? ParcelUiState.Content
    val token = if (current != null && current.isLoggingOutOfficialSession && current.logoutRequestToken != 0L) {
        current.logoutRequestToken
    } else {
        val previousToken = current?.logoutRequestToken ?: 0L
        parcel.onEvent(ParcelUiEvent.RequestLogoutOfficialSession)
        withTimeoutOrNull(4_000L) {
            parcel.state.mapNotNull { it as? ParcelUiState.Content }.first { content ->
                content.logoutRequestToken != 0L && content.logoutRequestToken != previousToken
            }
        }?.logoutRequestToken
    }
    return if (token == null) {
        "驿站账号退出请求未能启动，请进入驿站取件页重试"
    } else {
        ParcelWebSessionCoordinator.requestLogoutCleanup(parcel, token)
        val settled = withTimeoutOrNull(10_000L) {
            parcel.state.mapNotNull { it as? ParcelUiState.Content }.first { content ->
                content.logoutRequestToken == token && !content.isLoggingOutOfficialSession
            }
        }
        when {
            settled == null -> "清理驿站官方网页会话超时，请进入驿站取件页重试"
            !settled.inlineError.isNullOrBlank() -> settled.inlineError.orEmpty()
            !settled.hasNativeSession && !settled.hasOfficialSessionHint && parcel.confirmOfficialLogout(token) ->
                "已退出驿站取件"
            else -> "清理官方网页会话失败，请重试"
        }
    }
}

private fun AppAccountService.displayTitle(): String = when (this) {
    AppAccountService.CAMPUS -> "统一身份认证"
    AppAccountService.CARD -> "校园一卡通"
    AppAccountService.QUZHI -> "趣智饮水"
    AppAccountService.BATH -> "洗浴热水"
    AppAccountService.PANGGUAI -> "胖乖生活"
    AppAccountService.PARCEL -> "驿站取件"
}

private fun AppAccountService.logoutHint(): String = when (this) {
    AppAccountService.CAMPUS -> "将退出江苏大学统一身份认证及关联的校内与校园卡会话，不影响趣智、胖乖或驿站取件登录。"
    AppAccountService.CARD -> "仅清除校园一卡通授权与缓存，保留统一身份认证登录状态。"
    AppAccountService.QUZHI -> "将退出趣智饮水账号并清除本机饮水设备缓存；若存在未结算用水订单，系统将阻止退出。"
    AppAccountService.BATH -> "仅退出后勤洗浴账号，不影响趣智饮水与提醒设置。"
    AppAccountService.PANGGUAI -> "将退出胖乖生活账号，保留用于防重复下单的商户订单上下文。"
    AppAccountService.PARCEL -> "将清除淘宝/菜鸟官方网页会话与同步包裹，保留手动录入和短信导入的取件码。"
}

@Composable
private fun Asset(modifier: Modifier, title: String, value: String, detail: String, onOpen: () -> Unit) {
    Column(
        modifier = modifier.heightIn(min = UjsTouchTarget.minimum).clickable(role = Role.Button, onClick = onOpen)
            .padding(horizontal = UjsSpacing.xs, vertical = UjsSpacing.lg),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(UjsSpacing.xs),
    ) {
        Text(title, style = MaterialTheme.typography.labelMedium)
        Text(value, style = MaterialTheme.typography.titleLarge.tabularNumbers())
        Text(detail, style = MaterialTheme.typography.bodySmall.tabularNumbers(), color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

@Composable
private fun SettingsGroup(title: String, content: @Composable ColumnScope.() -> Unit) {
    Text(title, modifier = Modifier.padding(top = UjsSpacing.sm).semantics { heading() },
        style = MaterialTheme.typography.titleMedium)
    Surface(shape = UjsRadius.cardShape, color = MaterialTheme.colorScheme.surfaceContainerLow) {
        Column(content = content)
    }
}

@Composable
private fun SettingsRow(
    icon: Int,
    title: String,
    detail: String,
    alert: Boolean = false,
    showBadgeDot: Boolean = false,
    badgeDotColor: androidx.compose.ui.graphics.Color = MaterialTheme.colorScheme.primary,
    onSignOut: (() -> Unit)? = null,
    onOpen: () -> Unit,
) {
    Row(
        Modifier.fillMaxWidth().heightIn(min = UjsTouchTarget.minimum).clickable(role = Role.Button, onClick = onOpen)
            .padding(horizontal = UjsSpacing.lg, vertical = UjsSpacing.md),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(UjsSpacing.md),
    ) {
        Icon(
            painterResource(icon),
            null,
            tint = if (alert) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.primary,
        )
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(UjsSpacing.xs)) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(UjsSpacing.sm),
            ) {
                Text(title, style = MaterialTheme.typography.bodyLarge)
                if (showBadgeDot) {
                    Box(
                        modifier = Modifier
                            .size(UjsSpacing.sm)
                            .clip(CircleShape)
                            .background(badgeDotColor),
                    )
                }
            }
            if (detail.isNotBlank()) {
                Text(
                    detail,
                    style = MaterialTheme.typography.bodySmall.tabularNumbers(),
                    color = if (alert) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
        if (onSignOut != null) {
            IconButton(
                onClick = onSignOut,
                modifier = Modifier.size(UjsTouchTarget.minimum),
            ) {
                Icon(
                    painter = painterResource(R.drawable.ic_logout),
                    contentDescription = "退出$title",
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
        Icon(painterResource(R.drawable.ic_chevron_right), null)
    }
}

@Composable
private fun GoalPicker(current: String, onDismiss: () -> Unit, onSave: (String) -> Unit) {
    var hours by remember { mutableStateOf(current) }
    val valid = hours.toBigDecimalOrNull()?.movePointRight(2)?.let { it.signum() > 0 && it <= Int.MAX_VALUE.toBigDecimal() } == true
    AlertDialog(
        onDismissRequest = onDismiss,
        shape = UjsRadius.cardShape,
        title = { Text("志愿服务目标") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(UjsSpacing.sm)) {
                FlowRow(horizontalArrangement = Arrangement.spacedBy(UjsSpacing.sm)) {
                    listOf("20", "40", "60").forEach { choice ->
                        FilterChip(
                            selected = hours.toBigDecimalOrNull()?.compareTo(choice.toBigDecimal()) == 0,
                            onClick = { hours = choice },
                            label = { Text("$choice h", style = MaterialTheme.typography.labelLarge.tabularNumbers()) },
                            modifier = Modifier.heightIn(min = UjsTouchTarget.minimum),
                        )
                    }
                }
                OutlinedTextField(
                    value = hours,
                    onValueChange = { input ->
                        val decimal = input.replace(',', '.')
                        if (decimal.matches(Regex("[0-9]{0,8}(\\.[0-9]{0,2})?"))) hours = decimal
                    },
                    singleLine = true,
                    label = { Text("目标时长（小时）") },
                    supportingText = { Text(if (valid) "最多保留两位小数" else "请输入有效的正数") },
                    isError = !valid,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                )
            }
        },
        confirmButton = {
            TextButton(enabled = valid, onClick = { onSave(hours) }, modifier = Modifier.heightIn(min = UjsTouchTarget.minimum)) {
                Text("保存")
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss, modifier = Modifier.heightIn(min = UjsTouchTarget.minimum)) { Text("取消") }
        },
    )
}
