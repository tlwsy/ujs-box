package com.ujsbox.shared

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.launch
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class AppViewModelLifetimeTest {
    private class SessionModel : ViewModel() {
        var clearCount = 0
        val observer = viewModelScope.launch(start = CoroutineStart.UNDISPATCHED) { awaitCancellation() }

        override fun onCleared() {
            clearCount++
        }
    }

    @Test fun retiringOneSessionCancelsItsObserverWithoutTouchingAnotherSession() {
        val old = SessionModel()
        val fresh = SessionModel()
        try {
            AppViewModelLifetime.clear(null)
            assertTrue(old.observer.isActive)
            AppViewModelLifetime.clear(old)
            assertTrue(old.observer.isCancelled)
            assertEquals(1, old.clearCount)
            assertFalse(fresh.observer.isCancelled)
            assertEquals(0, fresh.clearCount)
        } finally {
            AppViewModelLifetime.clear(fresh)
        }
    }
}
