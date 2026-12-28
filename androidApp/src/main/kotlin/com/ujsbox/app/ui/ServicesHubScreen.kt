package com.ujsbox.app.ui

import androidx.activity.compose.BackHandler
import androidx.annotation.DrawableRes
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.IconToggleButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TextField
import androidx.compose.material3.TextFieldDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.ujsbox.app.R
import com.ujsbox.app.design.UjsEmptyStateView
import com.ujsbox.app.design.UjsRadius
import com.ujsbox.app.design.UjsSpacing
import com.ujsbox.app.design.UjsTouchTarget
import com.ujsbox.app.design.tabularNumbers
import com.ujsbox.app.ui.bath.formatBathYuanFromFen
import com.ujsbox.app.ui.card.formatKwh
import com.ujsbox.app.ui.card.formatYuanFromFen
import com.ujsbox.app.ui.study.formatStudyRelativeDateLabel
import com.ujsbox.feature.academic.EmptyClassroomUiState
import com.ujsbox.feature.academic.EmptyClassroomViewModel
import com.ujsbox.feature.card.CardViewModel
import com.ujsbox.feature.mail.MailViewModel
import com.ujsbox.feature.pangguai.PangguaiAuthState
import com.ujsbox.feature.pangguai.PangguaiUiState
import com.ujsbox.feature.pangguai.PangguaiViewModel
import com.ujsbox.feature.parcel.ParcelViewModel
import com.ujsbox.feature.portal.CampusActionTarget
import com.ujsbox.feature.portal.CampusHubViewModel
import com.ujsbox.feature.portal.CampusQuickAction
import com.ujsbox.feature.portal.CampusService
import com.ujsbox.feature.quzhi.BathViewModel
import com.ujsbox.feature.quzhi.QuzhiViewModel
import com.ujsbox.feature.quzhi.WaterSessionUiState
import com.ujsbox.feature.volunteer.VolunteerViewModel

@Composable
internal fun serviceBadges(
    canViewRecords: Boolean,
    volunteer: VolunteerViewModel,
    mail: MailViewModel,
    water: QuzhiViewModel,
    laundry: PangguaiViewModel,
    study: EmptyClassroomViewModel? = null,
    parcel: ParcelViewModel? = null,
    card: CardViewModel? = null,
    bath: BathViewModel? = null,
): Map<String, String> {
    val hours by volunteer.headline.collectAsStateWithLifecycle()
    val inbox by mail.headline.collectAsStateWithLifecycle()
    val cardHeadline = card?.headline?.collectAsStateWithLifecycle()?.value
    val session by water.state.collectAsStateWithLifecycle()
    val devices by laundry.state.collectAsStateWithLifecycle()
    val laundryAuth by laundry.authState.collectAsStateWithLifecycle()
    val studyHeadline = study?.headline?.collectAsStateWithLifecycle()?.value
    val studyState = study?.state?.collectAsStateWithLifecycle()?.value
    val parcelHeadline = parcel?.headline?.collectAsStateWithLifecycle()?.value
    val bathHeadline = bath?.headline?.collectAsStateWithLifecycle()?.value
    return buildMap {
        if (canViewRecords) {
            hours.summary?.let { put("volunteer", "${it.totalHours} h" + if (it.fromCache) " · 缓存" else "") }
            if (inbox.available) put("mail", "${inbox.totalUnread} 未读" + if (inbox.fromCache) " · 缓存" else "")
            val availableRooms = studyHeadline?.takeIf { it.available }?.availableCount
            if (availableRooms != null) {
                val filter = when (studyState) {
                    is EmptyClassroomUiState.Content -> studyState.filter
                    is EmptyClassroomUiState.Empty -> studyState.filter
                    else -> null
                }
                val todayIso = java.time.LocalDate.now(java.time.ZoneId.of("Asia/Shanghai")).toString()
                val isCurrentSlot = filter != null &&
                    filter.selectedDateIso == todayIso &&
                    filter.activePresetId == "now"
                val prefix = when {
                    isCurrentSlot -> ""
                    filter != null && filter.selectedDateIso != todayIso ->
                        "${formatStudyRelativeDateLabel(filter.selectedDateIso)} "
                    studyHeadline.periodSummary.isNotBlank() -> "${studyHeadline.periodSummary} "
                    else -> ""
                }
                val cacheTag = if (studyHeadline.fromCache) " · 缓存" else ""
                put("study", "$prefix$availableRooms 间空闲$cacheTag")
            }
            if (cardHeadline != null && cardHeadline.available) {
                val badge = when {
                    cardHeadline.isLowBalance && cardHeadline.balanceFen != null ->
                        "低余额 ¥${formatYuanFromFen(cardHeadline.balanceFen!!)}"
                    cardHeadline.isLowElectricity && cardHeadline.remainingKwh != null ->
                        "低电量 ${formatKwh(cardHeadline.remainingKwh!!)}度"
                    cardHeadline.balanceFen != null ->
                        "¥${formatYuanFromFen(cardHeadline.balanceFen!!)}" + if (cardHeadline.fromCache) " · 缓存" else ""
                    else -> null
                }
                if (badge != null) put("card", badge)
            }
        }
        when (val currentWater = session) {
            is WaterSessionUiState.Starting -> put("water", "启动中")
            is WaterSessionUiState.Dispensing -> put("water", "出水中")
            is WaterSessionUiState.StoppingConfirming -> put("water", "结算中")
            is WaterSessionUiState.ReconcilingUnsettled -> put("water", if (currentWater.isAutoReconciling) "结算中" else "待核对")
            is WaterSessionUiState.BlePermissionNeeded -> put("water", "检查蓝牙")
            is WaterSessionUiState.Maintenance -> put("water", "维护中")
            else -> Unit
        }
        when (val current = devices) {
            is PangguaiUiState.Content -> if (laundryAuth == PangguaiAuthState.SignedIn &&
                current.devices.any { it.reminder != null || it.canFollow }) {
                put("laundry", "计时中")
            }
            is PangguaiUiState.Maintenance -> put("laundry", "维护中")
            else -> Unit
        }
        if (parcelHeadline != null) {
            when {
                parcelHeadline.isMaintenance -> put("parcel", "维护中")
                parcelHeadline.pendingCount > 0 -> put("parcel", "${parcelHeadline.pendingCount} 件待取")
                parcelHeadline.inTransitCount > 0 -> put("parcel", "${parcelHeadline.inTransitCount} 件在途")
            }
        }
        if (bathHeadline != null) {
            when {
                bathHeadline.isMaintenance -> put("bath", "维护中")
                bathHeadline.isLowBalance -> {
                    val lowFen = listOfNotNull(bathHeadline.logisticsBalanceFen, bathHeadline.campusBalanceFen).minOrNull()
                    put("bath", if (lowFen != null) "低余额 ${formatBathYuanFromFen(lowFen)}" else "低余额")
                }
                bathHeadline.available -> {
                    val displayFen = bathHeadline.logisticsBalanceFen ?: bathHeadline.campusBalanceFen
                    if (displayFen != null) {
                        val suffix = if (bathHeadline.isFromCache) " · 缓存" else ""
                        put("bath", "${formatBathYuanFromFen(displayFen)}$suffix")
                    }
                }
            }
        }
    }
}

@Composable
internal fun ServicesHubScreen(
    hub: CampusHubViewModel,
    badges: Map<String, String>,
    onOpen: (CampusService) -> Unit,
    onPortal: () -> Unit,
    onQuickAction: (CampusQuickAction) -> Unit = {},
) {
    val state by hub.state.collectAsStateWithLifecycle()
    val focus = LocalFocusManager.current
    val browsing = state.query.isBlank()
    val directoryPosition = rememberLazyListState()
    val position = if (browsing) directoryPosition else key(state.query) { rememberLazyListState() }
    fun clearSearch() {
        focus.clearFocus()
        hub.search("")
    }
    BackHandler(enabled = state.query.isNotEmpty(), onBack = ::clearSearch)

    Column(Modifier.fillMaxSize()) {
        TextField(
            value = state.query,
            onValueChange = hub::search,
            modifier = Modifier.fillMaxWidth().padding(horizontal = UjsSpacing.lg, vertical = UjsSpacing.xs),
            singleLine = true,
            placeholder = { Text("搜索校园服务或功能（如电费、付款码、成绩）") },
            leadingIcon = { Icon(painterResource(R.drawable.ic_search), null) },
            trailingIcon = {
                if (state.query.isNotEmpty()) {
                    IconButton(onClick = ::clearSearch, modifier = Modifier.size(UjsTouchTarget.minimum)) {
                        Icon(painterResource(R.drawable.ic_close), stringResource(R.string.cd_clear_search))
                    }
                }
            },
            shape = UjsRadius.capsuleShape,
            colors = TextFieldDefaults.colors(
                focusedContainerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
                unfocusedContainerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
                focusedIndicatorColor = Color.Transparent,
                unfocusedIndicatorColor = Color.Transparent,
            ),
            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
            keyboardActions = KeyboardActions(onSearch = { focus.clearFocus() }),
        )
        BoxWithConstraints(Modifier.weight(1f).fillMaxWidth().padding(horizontal = UjsSpacing.lg)) {
            // Keep full titles and touch targets when the device is narrow or system text is large.
            val minimumCardWidth = UjsTouchTarget.minimum * 3 * LocalDensity.current.fontScale.coerceAtLeast(1f)
            val columns = if (maxWidth >= minimumCardWidth * 2 + UjsSpacing.md) 2 else 1
            LazyColumn(
                modifier = Modifier.fillMaxSize(),
                state = position,
                contentPadding = PaddingValues(top = UjsSpacing.lg, bottom = UjsSpacing.xxl),
                verticalArrangement = Arrangement.spacedBy(UjsSpacing.xxl),
            ) {
                if (state.preferenceError) {
                    item(key = "preferences") {
                        Text(
                            "暂时无法读写本机偏好设置，请稍后重试置顶操作。",
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.error,
                        )
                    }
                }
                if (browsing && state.pinned.isNotEmpty()) {
                    item(key = "pinned") {
                        Column(verticalArrangement = Arrangement.spacedBy(UjsSpacing.md)) {
                            SectionHeading("常用置顶")
                            ServiceShortcuts(state.pinned, onOpen, badges, onUnpin = hub::togglePin)
                        }
                    }
                }
                if (!browsing && state.quickActions.isNotEmpty()) {
                    item(key = "quick_actions") {
                        Column(verticalArrangement = Arrangement.spacedBy(UjsSpacing.md)) {
                            SectionHeading("直达功能")
                            Surface(
                                shape = UjsRadius.cardShape,
                                color = MaterialTheme.colorScheme.surfaceContainerLow,
                            ) {
                                Column {
                                    state.quickActions.forEachIndexed { index, action ->
                                        if (index > 0) {
                                            HorizontalDivider(
                                                modifier = Modifier.padding(horizontal = UjsSpacing.lg),
                                                color = MaterialTheme.colorScheme.surfaceContainerHigh,
                                            )
                                        }
                                        QuickActionRow(action = action, onOpen = { onQuickAction(action) })
                                    }
                                }
                            }
                        }
                    }
                }
                if (state.groups.isEmpty() && state.quickActions.isEmpty()) {
                    item(key = "empty") {
                        UjsEmptyStateView(
                            iconRes = R.drawable.ic_search,
                            title = "没有匹配的服务或功能",
                            description = "试试“电费”“付款码”“成绩”或“控水”。",
                            actionLabel = "查看全部服务",
                            onAction = ::clearSearch,
                        )
                    }
                }
                items(state.groups, key = { it.title }) { group ->
                    val (web, native) = group.services.partition { it.web }
                    Column(verticalArrangement = Arrangement.spacedBy(UjsSpacing.md)) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            SectionHeading(group.title, Modifier.weight(1f))
                            if (browsing && web.isNotEmpty()) {
                                TextButton(onClick = onPortal, modifier = Modifier.heightIn(min = UjsTouchTarget.minimum)) {
                                    Text("校内门户")
                                    Icon(painterResource(R.drawable.ic_chevron_right), null, Modifier.size(UjsSpacing.xl))
                                }
                            }
                        }
                        native.chunked(columns).forEach { services ->
                            Row(
                                modifier = Modifier.fillMaxWidth().height(IntrinsicSize.Min),
                                horizontalArrangement = Arrangement.spacedBy(UjsSpacing.md),
                            ) {
                                services.forEach { service ->
                                    Surface(
                                        modifier = Modifier.weight(1f).fillMaxHeight(),
                                        shape = UjsRadius.cardShape,
                                        color = MaterialTheme.colorScheme.surfaceContainerLow,
                                    ) {
                                        ServiceEntry(service, service in state.pinned, badges[service.key], onOpen, hub::togglePin)
                                    }
                                }
                            }
                        }
                        if (web.isNotEmpty()) {
                            Surface(shape = UjsRadius.cardShape, color = MaterialTheme.colorScheme.surfaceContainerLow) {
                                Column {
                                    web.forEachIndexed { index, service ->
                                        if (index > 0) {
                                            HorizontalDivider(
                                                modifier = Modifier.padding(horizontal = UjsSpacing.lg),
                                                color = MaterialTheme.colorScheme.surfaceContainerHigh,
                                            )
                                        }
                                        ServiceEntry(service, service in state.pinned, badges[service.key], onOpen, hub::togglePin)
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun SectionHeading(title: String, modifier: Modifier = Modifier) {
    Text(title, modifier.semantics { heading() }, style = MaterialTheme.typography.titleLarge)
}

@Composable
private fun ServiceEntry(
    service: CampusService,
    pinned: Boolean,
    badge: String?,
    onOpen: (CampusService) -> Unit,
    onTogglePin: (String) -> Unit,
) {
    val pinLabel = if (pinned) "取消置顶${service.title}" else "置顶${service.title}到今日快捷栏"
    val entry = Modifier.fillMaxWidth().combinedClickable(
        role = Role.Button,
        onClick = { onOpen(service) },
        onLongClickLabel = pinLabel,
        onLongClick = { onTogglePin(service.key) },
    )
    val pin: @Composable () -> Unit = {
        IconToggleButton(
            checked = pinned,
            onCheckedChange = { onTogglePin(service.key) },
            colors = IconButtonDefaults.iconToggleButtonColors(
                checkedContainerColor = MaterialTheme.colorScheme.primaryContainer,
                checkedContentColor = MaterialTheme.colorScheme.onPrimaryContainer,
            ),
            modifier = Modifier.size(UjsTouchTarget.minimum),
        ) {
            Icon(
                painterResource(if (pinned) R.drawable.ic_star else R.drawable.ic_star_outline),
                contentDescription = pinLabel,
            )
        }
    }
    if (service.web) {
        Row(
            modifier = entry.padding(start = UjsSpacing.lg, end = UjsSpacing.xs, top = UjsSpacing.xs, bottom = UjsSpacing.xs),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            ServiceIcon(service)
            Text(
                service.title,
                modifier = Modifier.weight(1f).padding(horizontal = UjsSpacing.md),
                style = MaterialTheme.typography.bodyLarge,
            )
            Icon(
                painterResource(R.drawable.ic_open_in_new), "校内网页", Modifier.size(UjsSpacing.xl),
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            pin()
        }
    } else {
        Column(
            modifier = entry.fillMaxHeight().padding(
                start = UjsSpacing.lg, end = UjsSpacing.xs, top = UjsSpacing.xs, bottom = UjsSpacing.lg,
            ),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                ServiceIcon(service)
                Spacer(Modifier.weight(1f))
                pin()
            }
            androidx.compose.foundation.layout.FlowRow(
                modifier = Modifier.padding(end = UjsSpacing.md),
                horizontalArrangement = Arrangement.spacedBy(UjsSpacing.sm),
                verticalArrangement = Arrangement.spacedBy(UjsSpacing.xs),
            ) {
                Text(service.title, style = MaterialTheme.typography.titleMedium)
                if (badge != null) ServiceBadge(badge)
            }
            Text(
                service.subtitle,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(top = UjsSpacing.xs, end = UjsSpacing.md),
            )
        }
    }
}

@Composable
internal fun ServiceShortcuts(
    services: List<CampusService>,
    onOpen: (CampusService) -> Unit,
    badges: Map<String, String>,
    onUnpin: ((String) -> Unit)? = null,
) {
    LazyRow(horizontalArrangement = Arrangement.spacedBy(UjsSpacing.sm)) {
        items(services, key = { it.key }) { service ->
            Surface(shape = UjsRadius.capsuleShape, color = MaterialTheme.colorScheme.surfaceContainer) {
                Row(
                    modifier = Modifier.heightIn(min = UjsTouchTarget.minimum).combinedClickable(
                        role = Role.Button,
                        onClick = { onOpen(service) },
                        onLongClickLabel = if (onUnpin == null) null else "取消置顶",
                        onLongClick = onUnpin?.let { remove -> { remove(service.key) } },
                    ).padding(horizontal = UjsSpacing.lg, vertical = UjsSpacing.sm),
                    horizontalArrangement = Arrangement.spacedBy(UjsSpacing.sm),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    ServiceIcon(service)
                    Text(service.title, style = MaterialTheme.typography.labelLarge)
                    badges[service.key]?.let { ServiceBadge(it) }
                    if (service.web) Icon(painterResource(R.drawable.ic_open_in_new), "校内网页", Modifier.size(UjsSpacing.lg))
                }
            }
        }
    }
}

@Composable
private fun ServiceBadge(label: String) {
    Surface(shape = UjsRadius.capsuleShape, color = MaterialTheme.colorScheme.primaryContainer) {
        Text(
            label,
            modifier = Modifier.padding(horizontal = UjsSpacing.sm, vertical = UjsSpacing.xs),
            style = MaterialTheme.typography.labelSmall.tabularNumbers(),
        )
    }
}

@Composable
private fun ServiceIcon(service: CampusService) {
    Icon(painterResource(serviceIconRes(service.key)), null, tint = MaterialTheme.colorScheme.primary)
}

@DrawableRes
internal fun serviceIconRes(key: String): Int = when (key) {
    "mail" -> R.drawable.ic_mail
    "volunteer" -> R.drawable.ic_volunteer_activism
    "water" -> R.drawable.ic_water_drop
    "bath" -> R.drawable.ic_shower
    "laundry" -> R.drawable.ic_local_laundry_service
    "parcel" -> R.drawable.ic_inventory_2
    "card" -> R.drawable.ic_credit_card
    "bus" -> R.drawable.ic_directions_bus
    "study" -> R.drawable.ic_local_library
    else -> portalServiceIconRes(key)
}

@Composable
private fun QuickActionRow(
    action: CampusQuickAction,
    onOpen: () -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = UjsTouchTarget.minimum)
            .combinedClickable(role = Role.Button, onClick = onOpen)
            .padding(horizontal = UjsSpacing.lg, vertical = UjsSpacing.md),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(UjsSpacing.md),
    ) {
        Icon(
            painter = painterResource(quickActionIconRes(action.target)),
            contentDescription = null,
            tint = MaterialTheme.colorScheme.primary,
            modifier = Modifier.size(UjsSpacing.xl),
        )
        Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(UjsSpacing.xs)) {
            Text(action.title, style = MaterialTheme.typography.bodyLarge)
            Text(action.subtitle, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        Icon(painterResource(R.drawable.ic_chevron_right), null, modifier = Modifier.size(UjsSpacing.xl))
    }
}

@DrawableRes
private fun quickActionIconRes(target: CampusActionTarget): Int = when (target) {
    CampusActionTarget.SCAN -> R.drawable.ic_qr_code_scanner
    CampusActionTarget.CARD_PAYMENT_CODE -> R.drawable.ic_qr_code
    CampusActionTarget.CARD_ELECTRICITY -> R.drawable.ic_bolt
    CampusActionTarget.CARD_BILLS -> R.drawable.ic_credit_card
    CampusActionTarget.PARCEL_IDENTITY_CODE -> R.drawable.ic_qr_code
    CampusActionTarget.PARCEL_PICKUP_CODES -> R.drawable.ic_inventory_2
    CampusActionTarget.ACADEMIC_TIMETABLE, CampusActionTarget.ACADEMIC_EXAMS -> R.drawable.ic_calendar_today
    CampusActionTarget.ACADEMIC_GRADES -> R.drawable.ic_school
    CampusActionTarget.WATER_CONTROL -> R.drawable.ic_water_drop
    CampusActionTarget.BATH_CODE -> R.drawable.ic_shower
    CampusActionTarget.LAUNDRY_REMINDER -> R.drawable.ic_local_laundry_service
    CampusActionTarget.STUDY_CLASSROOM -> R.drawable.ic_local_library
    CampusActionTarget.BUS_MAP -> R.drawable.ic_directions_bus
    CampusActionTarget.MAIL_INBOX -> R.drawable.ic_mail
    CampusActionTarget.VOLUNTEER_HOURS -> R.drawable.ic_volunteer_activism
    CampusActionTarget.ACCOUNT_CENTER -> R.drawable.ic_person
    CampusActionTarget.SETTINGS -> R.drawable.ic_tune
}
