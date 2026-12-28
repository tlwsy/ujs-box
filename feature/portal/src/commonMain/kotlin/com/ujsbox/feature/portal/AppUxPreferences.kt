package com.ujsbox.feature.portal

import androidx.lifecycle.ViewModel
import com.ujsbox.core.storage.NamespacedCacheStore
import com.ujsbox.core.storage.StorageNamespace
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

enum class AppAppearanceMode {
    SYSTEM,
    LIGHT,
    DARK,
}

data class AppUxPreferencesState(
    val onboardingDismissed: Boolean = false,
    val appearanceMode: AppAppearanceMode = AppAppearanceMode.SYSTEM,
    val dndEnabled: Boolean = false,
    val dndStartHour: Int = 23,
    val dndEndHour: Int = 7,
    val preferenceError: Boolean = false,
) {
    /**
     * Returns true when [hourOfDay] (0..23) falls inside the configured quiet-hour window.
     * Supports overnight spans (e.g. 23 -> 7) as well as daytime spans (e.g. 13 -> 15).
     */
    fun isQuietHour(hourOfDay: Int): Boolean {
        if (!dndEnabled || hourOfDay !in 0..23 || dndStartHour == dndEndHour) return false
        return if (dndStartHour < dndEndHour) {
            hourOfDay in dndStartHour until dndEndHour
        } else {
            hourOfDay >= dndStartHour || hourOfDay < dndEndHour
        }
    }
}

private const val UX_PREFERENCES_KEY = "ux.preferences.v1"

internal object AppUxPreferencesCodec {
    fun encode(state: AppUxPreferencesState): String = buildString {
        append("onboarding=").append(if (state.onboardingDismissed) "1" else "0")
        append(";appearance=").append(state.appearanceMode.name)
        append(";dnd=").append(if (state.dndEnabled) "1" else "0")
        append(";dndStart=").append(state.dndStartHour.coerceIn(0, 23))
        append(";dndEnd=").append(state.dndEndHour.coerceIn(0, 23))
    }

    fun decode(raw: String): AppUxPreferencesState {
        val entries = raw.split(';')
            .mapNotNull { token ->
                val idx = token.indexOf('=')
                if (idx <= 0) null else token.substring(0, idx).trim() to token.substring(idx + 1).trim()
            }
            .toMap()
        val onboardingDismissed = entries["onboarding"] == "1"
        val appearanceMode = entries["appearance"]?.let { name ->
            AppAppearanceMode.entries.firstOrNull { it.name == name }
        } ?: AppAppearanceMode.SYSTEM
        val dndEnabled = entries["dnd"] == "1"
        val dndStartHour = entries["dndStart"]?.toIntOrNull()?.takeIf { it in 0..23 } ?: 23
        val dndEndHour = entries["dndEnd"]?.toIntOrNull()?.takeIf { it in 0..23 } ?: 7
        return AppUxPreferencesState(
            onboardingDismissed = onboardingDismissed,
            appearanceMode = appearanceMode,
            dndEnabled = dndEnabled,
            dndStartHour = dndStartHour,
            dndEndHour = dndEndHour,
        )
    }
}

object AppUxPreferencesStore {
    fun read(cache: NamespacedCacheStore): AppUxPreferencesState = try {
        val raw = cache.read(StorageNamespace.PORTAL, UX_PREFERENCES_KEY)
        if (raw.isNullOrBlank()) AppUxPreferencesState() else AppUxPreferencesCodec.decode(raw)
    } catch (_: Exception) {
        AppUxPreferencesState(preferenceError = true)
    }
}

class AppUxPreferencesViewModel internal constructor(
    private val read: (String) -> String?,
    private val write: (String, String) -> Unit,
) : ViewModel() {
    constructor(cache: NamespacedCacheStore) : this(
        { key -> cache.read(StorageNamespace.PORTAL, key) },
        { key, value -> cache.write(StorageNamespace.PORTAL, key, value) },
    )

    private var readFailed = false
    private val _state = MutableStateFlow(load())
    val state: StateFlow<AppUxPreferencesState> = _state.asStateFlow()

    fun dismissOnboarding() = edit { it.copy(onboardingDismissed = true) }

    fun resetOnboarding() = edit { it.copy(onboardingDismissed = false) }

    fun setAppearanceMode(mode: AppAppearanceMode) = edit { it.copy(appearanceMode = mode) }

    fun setDndEnabled(enabled: Boolean) = edit { it.copy(dndEnabled = enabled) }

    fun setDndWindow(startHour: Int, endHour: Int) = edit {
        it.copy(
            dndStartHour = startHour.coerceIn(0, 23),
            dndEndHour = endHour.coerceIn(0, 23),
        )
    }

    private fun load(): AppUxPreferencesState = try {
        val raw = read(UX_PREFERENCES_KEY)
        if (raw.isNullOrBlank()) AppUxPreferencesState() else AppUxPreferencesCodec.decode(raw)
    } catch (_: Exception) {
        readFailed = true
        AppUxPreferencesState(preferenceError = true)
    }

    private fun edit(change: (AppUxPreferencesState) -> AppUxPreferencesState) {
        if (readFailed) {
            readFailed = false
            val restored = load()
            if (readFailed) return
            _state.value = restored
        }
        val old = _state.value
        val next = change(old).copy(preferenceError = false)
        if (next == old) return
        _state.value = try {
            write(UX_PREFERENCES_KEY, AppUxPreferencesCodec.encode(next))
            next
        } catch (_: Exception) {
            old.copy(preferenceError = true)
        }
    }
}
