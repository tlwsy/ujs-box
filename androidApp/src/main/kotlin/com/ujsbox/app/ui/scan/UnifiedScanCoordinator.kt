package com.ujsbox.app.ui.scan

import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.net.Uri
import com.ujsbox.app.ui.RootModels
import com.ujsbox.app.ui.RootNavigation
import com.ujsbox.app.ui.ServicePage
import com.ujsbox.feature.pangguai.PangguaiAuthState
import com.ujsbox.feature.pangguai.PangguaiUiEvent
import com.ujsbox.feature.pangguai.PangguaiViewModel
import com.ujsbox.feature.quzhi.QuzhiAccountState
import com.ujsbox.feature.quzhi.QuzhiViewModel
import com.ujsbox.feature.quzhi.WaterSessionUiEvent
import com.ujsbox.shared.ScanRoute

internal sealed interface UnifiedScanPresentation {
    data class TimetableImport(val route: ScanRoute.TimetableShare) : UnifiedScanPresentation
    data class UnknownResult(val route: ScanRoute.Unknown) : UnifiedScanPresentation
}

internal fun dispatchUnifiedScan(
    rawContent: String,
    context: Context,
    models: RootModels,
    navigation: RootNavigation,
    canViewRecords: Boolean,
    onPresent: (UnifiedScanPresentation) -> Unit,
    externalLauncher: (Context, ScanRoute.ExternalAppHandoff) -> Boolean = ::launchExternalAppHandoff,
) {
    navigation.dismissUnifiedScanner()
    when (val route = models.scanRouter.route(rawContent)) {
        is ScanRoute.Pangguai -> {
            val laundry = models.viewModel<PangguaiViewModel>()
            laundry.onEvent(PangguaiUiEvent.BindDeviceByQr(route.rawContent))
            navigation.openServiceFromScan(
                target = ServicePage.LAUNDRY,
                needsLoginPrompt = laundry.authState.value !is PangguaiAuthState.SignedIn,
                canViewRecords = canViewRecords,
            )
        }
        is ScanRoute.QuzhiWater -> {
            val water = models.viewModel<QuzhiViewModel>()
            water.onEvent(WaterSessionUiEvent.BindDeviceByQr(route.rawContent))
            navigation.openServiceFromScan(
                target = ServicePage.WATER,
                needsLoginPrompt = water.accountState.value !is QuzhiAccountState.SignedIn,
                canViewRecords = canViewRecords,
            )
        }
        is ScanRoute.QuzhiBath -> {
            navigation.openServiceFromScan(
                target = ServicePage.BATH,
                needsLoginPrompt = false,
                canViewRecords = canViewRecords,
            )
        }
        is ScanRoute.TimetableShare -> {
            onPresent(UnifiedScanPresentation.TimetableImport(route))
        }
        is ScanRoute.ExternalAppHandoff -> {
            externalLauncher(context, route)
        }
        is ScanRoute.Unknown -> {
            onPresent(UnifiedScanPresentation.UnknownResult(route))
        }
    }
}

internal fun launchExternalAppHandoff(
    context: Context,
    handoff: ScanRoute.ExternalAppHandoff,
): Boolean {
    val candidates = buildList {
        if (handoff.androidPackage.isNotBlank()) {
            add(handoff.universalUrl to handoff.androidPackage)
            handoff.appLaunchUris.forEach { uri -> add(uri to handoff.androidPackage) }
        }
        add(handoff.universalUrl to null)
    }
    for ((rawUri, packageName) in candidates) {
        val parsed = runCatching { Uri.parse(rawUri) }.getOrNull() ?: continue
        val intent = Intent(Intent.ACTION_VIEW, parsed).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            if (packageName != null) setPackage(packageName)
        }
        val launched = try {
            context.startActivity(intent)
            true
        } catch (_: ActivityNotFoundException) {
            false
        } catch (_: SecurityException) {
            false
        }
        if (launched) return true
    }
    return false
}
