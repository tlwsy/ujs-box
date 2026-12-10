package com.ujsbox.core.common

internal actual fun platformLog(message: String) { android.util.Log.i("UJSBox", message) }
