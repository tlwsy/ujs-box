package com.ujsbox.app.ui

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue

internal class CampusAuthDraftState {
    var studentId by mutableStateOf("")
    var password by mutableStateOf("")
        private set
    var passwordOwner by mutableStateOf("")
        private set
    var passwordVisible by mutableStateOf(false)

    fun clearPassword() {
        password = ""
        passwordOwner = ""
        passwordVisible = false
    }

    fun clearAll() {
        studentId = ""
        clearPassword()
    }

    fun updateStudentId(next: String) {
        val previousOwner = studentId.trim()
        val nextOwner = next.trim()
        if (nextOwner != previousOwner) {
            passwordVisible = false
        }
        if (password.isNotEmpty() && passwordOwner != nextOwner) {
            clearPassword()
        }
        studentId = next
    }

    fun updatePassword(ownerStudentId: String, next: String) {
        password = next
        passwordOwner = if (next.isEmpty()) "" else ownerStudentId.trim()
        if (next.isEmpty()) {
            passwordVisible = false
        }
    }

    fun togglePasswordVisible(ownerStudentId: String) {
        val owner = ownerStudentId.trim()
        passwordVisible = if (owner.isNotEmpty() && passwordOwner == owner && password.isNotEmpty()) {
            !passwordVisible
        } else {
            false
        }
    }

    fun boundPasswordFor(ownerStudentId: String): String =
        if (passwordOwner == ownerStudentId.trim()) password else ""

    fun isPasswordVisibleFor(ownerStudentId: String): Boolean =
        boundPasswordFor(ownerStudentId).isNotEmpty() && passwordVisible

    fun matchesBoundPassword(ownerStudentId: String, secret: String): Boolean =
        passwordOwner == ownerStudentId && secret == password
}
