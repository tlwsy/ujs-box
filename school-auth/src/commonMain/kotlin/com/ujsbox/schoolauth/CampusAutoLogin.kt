package com.ujsbox.schoolauth

import com.ujsbox.core.common.DomainError
import com.ujsbox.core.storage.SecureStorage
import com.ujsbox.core.storage.StorageNamespace
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.*

const val CAMPUS_SESSION_EXPIRED_NOTICE =
    "校内认证已过期，可能是你在其他设备或网页登录后，学校让本设备下线。本地数据未丢失，请重新认证。"

enum class AutoLoginFailureReason {
    INVALID_CREDENTIALS, ACCOUNT_LOCKED, WEB_VERIFICATION, IMAGE_CAPTCHA, NETWORK, TIMEOUT, VPN_CONFLICT, SERVICE,
}

data class AutoLoginFailureInfo(val reason: AutoLoginFailureReason, val userMessage: String)

data class CampusAutoLoginStatus(
    val hasLoggedInBefore: Boolean = false,
    val hasSavedCredentials: Boolean = false,
    val savedStudentIdHint: String = "",
    val autoLoginEnabled: Boolean = false,
    val isAutoLoggingIn: Boolean = false,
    val shouldPromptSetup: Boolean = false,
    val sessionKickedOut: Boolean = false,
    val isAutoLoginPaused: Boolean = false,
    val lastFailure: AutoLoginFailureInfo? = null,
)

internal fun AutoLoginFailureReason.info() = AutoLoginFailureInfo(this, when (this) {
    AutoLoginFailureReason.INVALID_CREDENTIALS -> "学号或密码错误，已暂停自动登录。请更新密码或手动登录。"
    AutoLoginFailureReason.ACCOUNT_LOCKED -> "账号已锁定或触发学校风控，已暂停自动登录。请稍后手动登录或联系学校。"
    AutoLoginFailureReason.WEB_VERIFICATION -> "学校要求滑动或网页验证，请在学校官方页面手动登录。"
    AutoLoginFailureReason.IMAGE_CAPTCHA -> "学校要求图形验证码，请输入验证码手动登录。"
    AutoLoginFailureReason.NETWORK -> "网络不可用，自动登录失败。请检查网络后重试或手动登录。"
    AutoLoginFailureReason.TIMEOUT -> "自动登录超时，请稍后重试或手动登录。"
    AutoLoginFailureReason.VPN_CONFLICT -> "VPN 或代理可能影响自动登录，请检查后重试或手动登录。"
    AutoLoginFailureReason.SERVICE -> "学校认证服务异常，自动登录失败。请稍后重试或手动登录。"
})

internal class SavedCampusLogin(val id: String, val password: String) {
    override fun toString() = "SavedCampusLogin([REDACTED])"
}

internal fun studentHint(id: String) = if (id.length <= 4) "****" else "****" + id.takeLast(4)

/** Serialized by the auth lock after hydration. Never keep a password in a flow or repository field. */
internal class CampusAutoLoginStore(private val storage: SecureStorage) {
    private val ns = StorageNamespace.SCHOOL_AUTH
    private val mutable = MutableStateFlow(CampusAutoLoginStatus())
    val status = mutable.asStateFlow()
    private var dismissed = false
    private var submissionPending = false
    private val current get() = mutable.value

    suspend fun credentials(): SavedCampusLogin? {
        val encoded = storage.read(ns, "autoLoginCredentials") ?: return null
        // JSON decoding exceptions can embed the input. Never propagate one through a feature call.
        val fields = try {
            Json.parseToJsonElement(encoded) as? JsonObject
        } catch (_: IllegalArgumentException) {
            null
        } ?: return null
        fun field(name: String) = (fields[name] as? JsonPrimitive)?.takeIf { it.isString }?.content
        val id = field("studentId") ?: return null
        val password = field("password") ?: return null
        return if (id.isBlank() || password.isEmpty()) null else SavedCampusLogin(id, password)
    }

    suspend fun hydrate(profile: String?) {
        val login = credentials()
        val session = storage.read(ns, "sessionStudentId")
        val history = !profile.isNullOrBlank() || !session.isNullOrBlank() ||
            !storage.read(ns, "lastScopeStudentId").isNullOrBlank() || storage.read(ns, "hasLoggedInBefore") == "true"
        dismissed = storage.read(ns, "autoLoginPromptDismissed") == "true"
        val pause = storage.read(ns, "autoLoginPaused")
        val reason = AutoLoginFailureReason.entries.firstOrNull { it.name == pause }
        mutable.value = CampusAutoLoginStatus(
            hasLoggedInBefore = history,
            hasSavedCredentials = login != null,
            savedStudentIdHint = login?.let { studentHint(it.id) }.orEmpty(),
            autoLoginEnabled = login != null && storage.read(ns, "autoLoginEnabled") == "true",
            shouldPromptSetup = history && login == null && !dismissed,
            sessionKickedOut = history && session.isNullOrBlank(),
            isAutoLoginPaused = login != null && pause != null,
            lastFailure = when {
                login == null || pause == null -> null
                reason != null -> reason.info()
                else -> interruptedSubmission()
            },
        )
    }

    suspend fun save(id: String, password: String, enable: Boolean) {
        if (id.isBlank() || password.isEmpty()) throw CampusFailure(DomainError.AuthExpired("请输入学号和密码"))
        // Replace the pair atomically. An interrupted update must never enable a new secret by accident.
        withContext(NonCancellable) {
            setEnabled(false)
            storage.write(ns, "autoLoginCredentials", Json.encodeToString(buildJsonObject {
                put("studentId", id)
                put("password", password)
            }))
            mutable.value = current.copy(hasSavedCredentials = true, savedStudentIdHint = studentHint(id), shouldPromptSetup = false)
            dismiss()
            resetFailure()
            setEnabled(enable)
        }
    }

    suspend fun setEnabled(enabled: Boolean) {
        if (enabled && !current.hasSavedCredentials) throw CampusFailure(DomainError.AuthExpired("请先保存自动登录凭据"))
        storage.write(ns, "autoLoginEnabled", enabled.toString())
        mutable.value = current.copy(autoLoginEnabled = enabled)
    }

    suspend fun dismiss() {
        storage.write(ns, "autoLoginPromptDismissed", "true")
        dismissed = true
        mutable.value = current.copy(shouldPromptSetup = false)
    }

    suspend fun clear() {
        storage.delete(ns, "autoLoginCredentials")
        mutable.value = current.copy(hasSavedCredentials = false, savedStudentIdHint = "", autoLoginEnabled = false,
            isAutoLoginPaused = false, lastFailure = null)
        storage.delete(ns, "autoLoginEnabled")
        storage.delete(ns, "autoLoginPaused")
    }

    suspend fun expired() {
        // A legacy session may have no profile or owner record. Keep its history after removing the ID.
        storage.write(ns, "hasLoggedInBefore", "true")
        mutable.value = current.copy(hasLoggedInBefore = true, sessionKickedOut = true,
            shouldPromptSetup = !current.hasSavedCredentials && !dismissed)
    }

    fun authenticated() {
        mutable.value = current.copy(hasLoggedInBefore = true, sessionKickedOut = false,
            lastFailure = current.lastFailure.takeIf { current.isAutoLoginPaused },
            shouldPromptSetup = !current.hasSavedCredentials && !dismissed)
    }

    fun running(value: Boolean) { mutable.value = current.copy(isAutoLoggingIn = value) }

    // An interrupted POST may have counted against the school's lockout threshold. Arm before I/O
    // so process death or a failed storage write after a rejection cannot turn into a retry loop.
    suspend fun beforeSubmission() {
        if (!current.isAutoLoginPaused) withContext(NonCancellable) {
            storage.write(ns, "autoLoginPaused", "pending")
            submissionPending = true
        }
    }

    private fun interruptedSubmission() = AutoLoginFailureInfo(AutoLoginFailureReason.SERVICE,
        "上次登录结果未确认，已暂停自动登录。请手动登录或更新密码。")

    fun finishAttempt() {
        if (submissionPending) {
            mutable.value = current.copy(isAutoLoginPaused = true, lastFailure = interruptedSubmission())
            submissionPending = false
        }
        running(false)
    }

    suspend fun resetFailure() {
        if (current.isAutoLoginPaused || submissionPending) storage.delete(ns, "autoLoginPaused")
        submissionPending = false
        mutable.value = current.copy(lastFailure = null, isAutoLoginPaused = false)
    }

    suspend fun fail(reason: AutoLoginFailureReason) {
        val pause = reason == AutoLoginFailureReason.INVALID_CREDENTIALS || reason == AutoLoginFailureReason.ACCOUNT_LOCKED
        mutable.value = current.copy(lastFailure = reason.info(), isAutoLoginPaused = current.isAutoLoginPaused || pause)
        if (pause) {
            submissionPending = false
            storage.write(ns, "autoLoginPaused", reason.name)
        } else if (submissionPending) {
            storage.delete(ns, "autoLoginPaused")
            submissionPending = false
        }
    }

    fun signedOut() {
        dismissed = false
        mutable.value = CampusAutoLoginStatus()
    }
}
