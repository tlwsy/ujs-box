package com.ujsbox.feature.portal

import kotlin.test.*

class AppUxPreferencesTest {
    private class Store {
        val values = mutableMapOf<String, String>()
        var failRead = false
        var failWrite = false
        var writes = 0

        fun open() = AppUxPreferencesViewModel(
            read = { key ->
                check(!failRead)
                values[key]
            },
            write = { key, value ->
                writes++
                check(!failWrite)
                values[key] = value
            },
        )
    }

    @Test fun defaultsAndRoundTripPersistAllPreferences() {
        val store = Store()
        val vm = store.open()
        assertEquals(AppUxPreferencesState(), vm.state.value)
        assertFalse(vm.state.value.onboardingDismissed)
        assertEquals(AppAppearanceMode.SYSTEM, vm.state.value.appearanceMode)
        assertFalse(vm.state.value.dndEnabled)
        assertEquals(23, vm.state.value.dndStartHour)
        assertEquals(7, vm.state.value.dndEndHour)
        assertEquals(0, store.writes)

        vm.dismissOnboarding()
        vm.setAppearanceMode(AppAppearanceMode.DARK)
        vm.setDndEnabled(true)
        vm.setDndWindow(22, 8)
        assertEquals(4, store.writes)

        val reopened = store.open()
        assertEquals(
            AppUxPreferencesState(
                onboardingDismissed = true,
                appearanceMode = AppAppearanceMode.DARK,
                dndEnabled = true,
                dndStartHour = 22,
                dndEndHour = 8,
            ),
            reopened.state.value,
        )

        reopened.resetOnboarding()
        assertFalse(store.open().state.value.onboardingDismissed)
    }

    @Test fun quietHoursHandleOvernightDaytimeAndDisabledEdgeCases() {
        val disabled = AppUxPreferencesState(dndEnabled = false, dndStartHour = 23, dndEndHour = 7)
        assertFalse(disabled.isQuietHour(0))
        assertFalse(disabled.isQuietHour(23))

        val overnight = AppUxPreferencesState(dndEnabled = true, dndStartHour = 23, dndEndHour = 7)
        assertFalse(overnight.isQuietHour(22))
        assertTrue(overnight.isQuietHour(23))
        assertTrue(overnight.isQuietHour(0))
        assertTrue(overnight.isQuietHour(6))
        assertFalse(overnight.isQuietHour(7))
        assertFalse(overnight.isQuietHour(12))

        val daytime = AppUxPreferencesState(dndEnabled = true, dndStartHour = 13, dndEndHour = 15)
        assertFalse(daytime.isQuietHour(12))
        assertTrue(daytime.isQuietHour(13))
        assertTrue(daytime.isQuietHour(14))
        assertFalse(daytime.isQuietHour(15))

        val zeroWidth = AppUxPreferencesState(dndEnabled = true, dndStartHour = 23, dndEndHour = 23)
        assertFalse(zeroWidth.isQuietHour(23))
        assertFalse(overnight.isQuietHour(-1))
        assertFalse(overnight.isQuietHour(24))
    }

    @Test fun corruptValuesFallbackSafelyAndFailuresDoNotOverwrite() {
        val store = Store()
        store.values["ux.preferences.v1"] = "onboarding=1;appearance=INVALID;dnd=1;dndStart=99;dndEnd=-3"
        val vm = store.open()
        assertEquals(
            AppUxPreferencesState(
                onboardingDismissed = true,
                appearanceMode = AppAppearanceMode.SYSTEM,
                dndEnabled = true,
                dndStartHour = 23,
                dndEndHour = 7,
            ),
            vm.state.value,
        )

        store.failRead = true
        val unreadable = store.open()
        assertTrue(unreadable.state.value.preferenceError)
        unreadable.setAppearanceMode(AppAppearanceMode.LIGHT)
        assertEquals(0, store.writes)

        store.failRead = false
        unreadable.setAppearanceMode(AppAppearanceMode.LIGHT)
        assertFalse(unreadable.state.value.preferenceError)
        assertEquals(AppAppearanceMode.LIGHT, unreadable.state.value.appearanceMode)

        store.failWrite = true
        unreadable.setDndEnabled(false)
        assertTrue(unreadable.state.value.preferenceError)
        assertTrue(unreadable.state.value.dndEnabled)
    }
}
