package com.ujsbox.shared

import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.ViewModelStore
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory

/** Main-thread disposal for models created directly by Swift, without an Android owner. */
object AppViewModelLifetime {
    fun clear(model: ViewModel?) {
        if (model == null) return
        // Adopt the existing instance through the public lifecycle API. Clearing the store
        // cancels its scope, closes resources and runs the feature's onCleared callback.
        val store = ViewModelStore()
        val factory = viewModelFactory { initializer<ViewModel> { model } }
        ViewModelProvider.create(store, factory)[ViewModel::class]
        store.clear()
    }
}
