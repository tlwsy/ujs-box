package com.ujsbox.schoolauth

import com.ujsbox.core.common.DomainError
import com.ujsbox.core.storage.SecureStorage
import com.ujsbox.core.storage.StorageNamespace
import kotlin.time.Duration
import kotlin.time.Duration.Companion.minutes
import kotlin.time.TimeMark
import kotlin.time.TimeSource
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.json.*

const val CAMPUS_SESSION_EXPIRED_NOTICE =
    "校内认证已过期，可能是你在其他设备或网页登录后，学校让本设备下线。本地数据未丢失，请重新认证。"

enum class AutoLoginFailureReason {
    INVALID_CREDENTIALS, ACCOUNT_LOCKED, WEB_VERIFICATION, IMAGE_CAPTCHA, NETWORK, TIMEOUT, VPN_CONFLICT, SERVICE,
}

data class AutoLoginFailureInfo(val reason: AutoLoginFailureReason, val userMessage: String)

data class PendingAutoLoginSave(val studentIdHint: String, val isUpdate: Boolean, val promptId: String)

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
    val pendingCredentialSave: PendingAutoLoginSave? = null,
) {
    // Existing Swift callers construct an empty status without Kotlin default arguments.
    constructor(
        hasLoggedInBefore: Boolean, hasSavedCredentials: Boolean, savedStudentIdHint: String,
        autoLoginEnabled: Boolean, isAutoLoggingIn: Boolean, shouldPromptSetup: Boolean,
        sessionKickedOut: Boolean, isAutoLoginPaused: Boolean, lastFailure: AutoLoginFailureInfo?,
    ) : this(hasLoggedInBefore, hasSavedCredentials, savedStudentIdHint, autoLoginEnabled, isAutoLoggingIn,
        shouldPromptSetup, sessionKickedOut, isAutoLoginPaused, lastFailure, null)
}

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

/** After hydration, all access including timeout cleanup is serialized by the repository's auth lock. */
internal class CampusAutoLoginStore(
    private val storage: SecureStorage,
    authLock: Mutex,
    promptLifetime: Duration = 2.minutes,
) {
    private val ns = StorageNamespace.SCHOOL_AUTH
    private val mutable = MutableStateFlow(CampusAutoLoginStatus())
    val status = mutable.asStateFlow()
    private var dismissed = false
    private val current get() = mutable.value
    val prompts = CampusLoginPrompts(authLock, promptLifetime, mutable)
    val attempts = CampusLoginAttempts(storage, mutable)

    suspend fun confirmPending(promptId: String, enable: Boolean) {
        val login = prompts.consume(promptId) ?: return
        save(login.id, login.password, enable)
    }

    suspend fun discardPending(promptId: String) {
        if (prompts.consume(promptId) == null || current.hasSavedCredentials || dismissed) return
        // Suppress a second, manual prompt this run even if remembering the choice fails.
        dismissed = true
        withContext(NonCancellable) { dismiss() }
    }

    suspend fun credentials(): SavedCampusLogin? {
        val encoded = storage.read(ns, "autoLoginCredentials") ?: return null
        // JSON decoding exceptions can embed the input. Never propagate one through a feature call.
        val fields = try {
            Json.parseToJsonElement(encoded) as? JsonObject
        } catch (_: IllegalArgumentException) {
            null
        }
        return fields?.let { savedLogin(it) }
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
                else -> attempts.interruptedSubmission()
            },
        )
    }

    suspend fun save(id: String, password: String, enable: Boolean) {
        prompts.clear()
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
            attempts.resetFailure()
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
        prompts.clear()
        storage.delete(ns, "autoLoginCredentials")
        mutable.value = current.copy(hasSavedCredentials = false, savedStudentIdHint = "", autoLoginEnabled = false,
            isAutoLoginPaused = false, lastFailure = null)
        storage.delete(ns, "autoLoginEnabled")
        storage.delete(ns, "autoLoginPaused")
    }

    suspend fun expired() {
        prompts.clear()
        // A legacy session may have no profile or owner record. Keep its history after removing the ID.
        storage.write(ns, "hasLoggedInBefore", "true")
        mutable.value = current.copy(hasLoggedInBefore = true, sessionKickedOut = true,
            shouldPromptSetup = !current.hasSavedCredentials && !dismissed)
    }

    fun authenticated(offer: SavedCampusLogin? = null, isUpdate: Boolean = false) {
        val prompt = if (offer != null) prompts.offer(offer, isUpdate) else current.pendingCredentialSave
        mutable.value = current.copy(hasLoggedInBefore = true, sessionKickedOut = false,
            lastFailure = current.lastFailure.takeIf { current.isAutoLoginPaused },
            pendingCredentialSave = prompt,
            shouldPromptSetup = prompt == null && !current.hasSavedCredentials && !dismissed)
    }

    fun signedOut() {
        prompts.clear()
        dismissed = false
        mutable.value = CampusAutoLoginStatus()
    }
}

private fun savedLogin(fields: JsonObject): SavedCampusLogin? {
    fun field(name: String) = (fields[name] as? JsonPrimitive)?.takeIf { it.isString }?.content
    val id = field("studentId")
    val password = field("password")
    return if (id.isNullOrBlank() || password.isNullOrEmpty()) null else SavedCampusLogin(id, password)
}

/** In-memory, single-use offers. Expiry and consumption share the repository lock. */
internal class CampusLoginPrompts(
    private val authLock: Mutex,
    private val promptLifetime: Duration,
    private val mutable: MutableStateFlow<CampusAutoLoginStatus>,
) {
    private val current get() = mutable.value
    private var pending: SavedCampusLogin? = null
    private var deadline: TimeMark? = null
    private var expiry: Job? = null

    fun clear(hideSetup: Boolean = false) {
        pending = null
        deadline = null
        expiry?.cancel()
        expiry = null
        mutable.value = current.copy(pendingCredentialSave = null, shouldPromptSetup = !hideSetup && current.shouldPromptSetup)
    }

    // The timer captures only the prompt identifier, never the submitted login.
    private fun scheduleExpiry(promptId: String) {
        deadline = TimeSource.Monotonic.markNow() + promptLifetime
        expiry = CoroutineScope(Dispatchers.Default).launch {
            delay(promptLifetime)
            authLock.withLock {
                if (current.pendingCredentialSave?.promptId == promptId) clear()
            }
        }
    }

    fun consume(promptId: String): SavedCampusLogin? {
        if (current.pendingCredentialSave?.promptId != promptId) return null
        val login = pending.takeIf { deadline?.hasPassedNow() == false }
        clear()
        return login
    }

    fun offer(login: SavedCampusLogin, isUpdate: Boolean): PendingAutoLoginSave {
        val id = secureRandomBytes(16).toHexString()
        pending = login
        scheduleExpiry(id)
        return PendingAutoLoginSave(studentHint(login.id), isUpdate, id)
    }
}

/** Keeps the persisted retry guard in sync with the current submission. */
internal class CampusLoginAttempts(
    private val storage: SecureStorage,
    private val mutable: MutableStateFlow<CampusAutoLoginStatus>,
) {
    private val ns = StorageNamespace.SCHOOL_AUTH
    private val current get() = mutable.value
    private var submissionPending = false

    fun running(value: Boolean) { mutable.value = current.copy(isAutoLoggingIn = value) }

    // An interrupted POST may have counted against the school's lockout threshold. Arm before I/O
    // so process death or a failed storage write after a rejection cannot turn into a retry loop.
    suspend fun beforeSubmission() {
        if (!current.isAutoLoginPaused) withContext(NonCancellable) {
            storage.write(ns, "autoLoginPaused", "pending")
            submissionPending = true
        }
    }

    fun interruptedSubmission() = AutoLoginFailureInfo(AutoLoginFailureReason.SERVICE,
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
}
