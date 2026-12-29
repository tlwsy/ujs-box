package com.ujsbox.app.ui

import android.webkit.CookieManager
import android.webkit.WebStorage
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.ujsbox.schoolauth.CampusAuthSessionState
import com.ujsbox.schoolauth.CampusAuthUiEvent
import com.ujsbox.schoolauth.CampusAuthUiState
import com.ujsbox.schoolauth.CampusAuthViewModel
import com.ujsbox.schoolauth.CampusAutoLoginStatus
import com.ujsbox.schoolauth.CampusSessionClient
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

internal data class CampusAccess(
    val authState: CampusAuthUiState,
    val hasLocalCampusScope: Boolean,
    val signedIn: Boolean,
    val offline: Boolean,
    val autoLogin: CampusAutoLoginStatus = CampusAutoLoginStatus(),
) {
    val canViewRecords: Boolean get() = signedIn || offline
}

@Composable
internal fun observeCampusAccess(
    campusAuthViewModel: CampusAuthViewModel,
    campusSessionClient: CampusSessionClient,
): CampusAccess {
    var hasLocalCampusScope by remember { mutableStateOf(false) }
    val authState by campusAuthViewModel.state.collectAsStateWithLifecycle()
    val autoLogin by campusAuthViewModel.autoLoginStatus.collectAsStateWithLifecycle()
    val session by campusSessionClient.sessionState.collectAsStateWithLifecycle()
    val offlineAccess by campusSessionClient.offlineAccess.collectAsStateWithLifecycle()
    val signedIn = hasLocalCampusScope && session == CampusAuthSessionState.Authenticated &&
        authState is CampusAuthUiState.Authenticated && !offlineAccess
    // A retained timetable profile alone does not authorize access to private campus records.
    val offline = offlineAccess && session != CampusAuthSessionState.Expired

    LaunchedEffect(Unit) {
        campusAuthViewModel.onEvent(CampusAuthUiEvent.RefreshSession)
    }

    LifecycleResumeEffect(campusAuthViewModel) {
        campusAuthViewModel.setForeground(true)
        onPauseOrDispose { campusAuthViewModel.setForeground(false) }
    }

    LaunchedEffect(campusSessionClient) {
        var observed = false
        var previousScope: String? = null
        try {
            withContext(Dispatchers.Default) { campusSessionClient.cacheScope }.collect { nextScope ->
                hasLocalCampusScope = nextScope != null
                val scopeChanged = observed && previousScope != nextScope
                val signedOutAtLaunch = !observed && nextScope == null
                if (scopeChanged || signedOutAtLaunch) {
                    clearAndroidCampusWebViewSession()
                }
                observed = true
                previousScope = nextScope
            }
        } catch (cancel: CancellationException) {
            throw cancel
        } catch (_: Exception) {
            hasLocalCampusScope = false
            clearAndroidCampusWebViewSession()
        }
    }

    return CampusAccess(authState, hasLocalCampusScope, signedIn, offline, autoLogin)
}

private fun clearAndroidCampusWebViewSession() {
    runCatching {
        val cookieManager = CookieManager.getInstance()
        cookieManager.removeAllCookies(null)
        cookieManager.flush()
        WebStorage.getInstance().deleteAllData()
    }
}
