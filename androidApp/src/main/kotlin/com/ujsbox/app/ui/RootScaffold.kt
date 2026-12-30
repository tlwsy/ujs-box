package com.ujsbox.app.ui

import android.animation.ValueAnimator
import androidx.activity.compose.PredictiveBackHandler
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Badge
import androidx.compose.material3.BadgedBox
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import com.ujsbox.app.R
import com.ujsbox.app.design.LocalUjsSemanticColors
import com.ujsbox.app.design.UjsRadius
import com.ujsbox.app.design.UjsSpacing
import com.ujsbox.app.design.UjsTouchTarget
import com.ujsbox.app.design.tabularNumbers
import com.ujsbox.schoolauth.CampusAuthUiState
import com.ujsbox.schoolauth.CampusAutoLoginStatus
import kotlinx.coroutines.delay

private const val UNLOCK_TAP_TIMEOUT_MS = 1_500L

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun RootScaffold(
    tabs: List<RootTab>,
    selectedTab: RootTab,
    navigation: RootNavigation,
    access: CampusAccess,
    developerModeEnabled: Boolean,
    onUnlock: () -> Unit,
    onLogin: () -> Unit,
    hasUpdateBadge: Boolean = false,
    content: @Composable () -> Unit,
) {
    val page = navigation.page
    val navigateUp = { navigation.navigateUp(access.canViewRecords) }
    var titleUnlockTaps by remember(selectedTab, page) { mutableIntStateOf(0) }
    if (titleUnlockTaps > 0) {
        LaunchedEffect(titleUnlockTaps) {
            delay(UNLOCK_TAP_TIMEOUT_MS)
            titleUnlockTaps = 0
        }
    }

    var backProgress by remember { mutableFloatStateOf(0f) }
    PredictiveBackHandler(enabled = page != null) { events ->
        val startPage = navigation.page
        val animate = ValueAnimator.areAnimatorsEnabled()
        try {
            events.collect { event -> if (animate) backProgress = event.progress }
            if (navigation.page == startPage) navigateUp()
        } finally {
            backProgress = 0f
        }
    }

    Scaffold(
        modifier = Modifier.graphicsLayer {
            scaleX = 1f - 0.05f * backProgress
            scaleY = scaleX
        },
        contentWindowInsets = WindowInsets.safeDrawing,
        topBar = {
            if (page != ServicePage.BUS) TopAppBar(
                navigationIcon = {
                    if (page != null) {
                        IconButton(onClick = navigateUp, modifier = Modifier.size(UjsTouchTarget.minimum)) {
                            Icon(painterResource(R.drawable.ic_arrow_back), stringResource(R.string.cd_back))
                        }
                    }
                },
                title = {
                    Box(
                        modifier = Modifier
                            .defaultMinSize(minWidth = UjsTouchTarget.minimum, minHeight = UjsTouchTarget.minimum)
                            .clickable(enabled = !developerModeEnabled) {
                                val next = titleUnlockTaps + 1
                                if (next >= UNLOCK_TAPS) {
                                    titleUnlockTaps = 0
                                    onUnlock()
                                } else {
                                    titleUnlockTaps = next
                                }
                            },
                        contentAlignment = Alignment.CenterStart,
                    ) {
                        Text(stringResource(page?.titleRes ?: selectedTab.labelRes))
                    }
                },
                colors = TopAppBarDefaults.topAppBarColors(
                    containerColor = MaterialTheme.colorScheme.surface,
                    titleContentColor = MaterialTheme.colorScheme.onSurface,
                ),
                actions = {
                    if (page == null) selectedTab.actions(navigation)
                    if (page == ServicePage.WATER || page == ServicePage.LAUNDRY) {
                        val toLaundry = page == ServicePage.WATER
                        FilledTonalButton(
                            onClick = {
                                navigation.openNative(
                                    if (toLaundry) "laundry" else "water",
                                    access.canViewRecords,
                                )
                            },
                            modifier = Modifier.padding(end = UjsSpacing.sm).defaultMinSize(minHeight = UjsTouchTarget.minimum),
                        ) {
                            Icon(painterResource(if (toLaundry) R.drawable.ic_local_laundry_service else R.drawable.ic_water_drop),
                                null, Modifier.size(UjsSpacing.xl))
                            Text(if (toLaundry) "洗衣" else "饮水", Modifier.padding(start = UjsSpacing.sm))
                        }
                    }
                    val showTopAccountPill = when {
                        page == ServicePage.PORTAL || page == ServicePage.WEB -> true
                        access.offline && (page == ServicePage.MAIL || page == ServicePage.VOLUNTEER ||
                            page == ServicePage.STUDY || page == ServicePage.CARD) -> true
                        page == null && selectedTab.showAccount ->
                            !access.autoLogin.hasLoggedInBefore || !access.signedIn || access.offline
                        else -> false
                    }
                    if (showTopAccountPill) {
                        FilledTonalButton(
                            onClick = onLogin,
                            shape = UjsRadius.capsuleShape,
                            modifier = Modifier
                                .padding(end = UjsSpacing.xs)
                                .defaultMinSize(minHeight = UjsTouchTarget.minimum),
                        ) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(UjsSpacing.xs),
                            ) {
                                Icon(
                                    painter = painterResource(R.drawable.ic_person),
                                    contentDescription = stringResource(R.string.cd_campus_account),
                                    modifier = Modifier.size(UjsSpacing.lg),
                                )
                                Text(
                                    text = if (access.offline) "离线" else if (access.signedIn) "已连接"
                                        else authBadgeText(access.authState, access.autoLogin),
                                    style = MaterialTheme.typography.labelLarge.tabularNumbers(),
                                )
                            }
                        }
                    }
                },
            )
        },
        bottomBar = {
            if (page == null) NavigationBar(containerColor = MaterialTheme.colorScheme.surfaceContainer) {
                val semantic = LocalUjsSemanticColors.current
                tabs.forEach { destination ->
                    val label = stringResource(destination.labelRes)
                    val showBadge = destination.id == ME_TAB_ID && hasUpdateBadge
                    NavigationBarItem(
                        selected = selectedTab == destination,
                        onClick = { navigation.selectedId = destination.id },
                        icon = {
                            if (showBadge) {
                                BadgedBox(
                                    badge = {
                                        Badge(containerColor = semantic.onSuccessContainer)
                                    },
                                ) {
                                    Icon(
                                        painter = painterResource(destination.iconRes),
                                        contentDescription = null,
                                    )
                                }
                            } else {
                                Icon(
                                    painter = painterResource(destination.iconRes),
                                    contentDescription = null,
                                )
                            }
                        },
                        label = { Text(label) },
                    )
                }
            }
        },
    ) { innerPadding ->
        Box(
            if (page == ServicePage.BUS) Modifier.fillMaxSize()
            else Modifier.fillMaxSize().padding(innerPadding).consumeWindowInsets(innerPadding).imePadding(),
        ) {
            content()
        }
    }
}

private fun authBadgeText(state: CampusAuthUiState, autoLogin: CampusAutoLoginStatus): String {
    if (autoLogin.isAutoLoggingIn) return "重连中"
    return when (state) {
        is CampusAuthUiState.SignedOut -> if (autoLogin.hasLoggedInBefore) "重连" else "登录"
        is CampusAuthUiState.SigningIn -> if (autoLogin.hasLoggedInBefore) "重连中" else "登录中"
        is CampusAuthUiState.CaptchaRequired -> "验证"
        is CampusAuthUiState.SliderCaptchaRequired -> "验证"
        is CampusAuthUiState.WebLoginRequired -> "验证"
        is CampusAuthUiState.Authenticated -> "验证中"
        is CampusAuthUiState.VpnConflict -> "冲突"
        is CampusAuthUiState.Error -> "重连"
    }
}
