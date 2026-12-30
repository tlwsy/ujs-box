package com.ujsbox.schoolauth

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

class CampusSliderCaptchaImages(
    val challengeId: String,
    val backgroundPng: ByteArray,
    val piecePng: ByteArray,
) {
    override fun toString() = "CampusSliderCaptchaImages(challengeId=$challengeId)"
}

internal class PendingSliderChallenge(
    val login: SavedCampusLogin,
    val rememberAccount: Boolean,
    val page: CampusResponse,
    val form: CasLoginForm,
    val images: SliderChallenge,
) {
    val challengeId = secureRandomBytes(16).toHexString()
    var needsRefresh = false
    override fun toString() = "[REDACTED]"
}

/** Access only under the repository's auth mutex. No password or image bytes in observable state. */
internal class CampusManualSlider(
    private val http: CampusHttpExecutor,
    private val mode: StateFlow<CampusNetworkMode>,
    private val ui: MutableStateFlow<CampusAuthUiState>,
    private val onDismiss: suspend () -> Unit,
) {
    private var pending: PendingSliderChallenge? = null

    fun clear(): Boolean {
        val hadChallenge = pending != null
        pending = null
        return hadChallenge
    }

    fun images(): CampusSliderCaptchaImages? {
        val current = pending ?: return null
        val shown = ui.value as? CampusAuthUiState.SliderCaptchaRequired
        return if (shown?.challengeId == current.challengeId && !shown.isVerifying) {
            CampusSliderCaptchaImages(current.challengeId, current.images.background.copyOf(), current.images.piece.copyOf())
        } else null
    }

    suspend fun start(login: SavedCampusLogin, rememberAccount: Boolean, page: CampusResponse, form: CasLoginForm,
        ignore: Boolean, refreshing: Boolean = false, message: String = "请拖动滑块完成验证") {
        val lifetime = currentCoroutineContext()[CampusLoginLifetime]
        if (lifetime?.dismissed == true) return onDismiss()
        val images = try {
            val response = http.sliderChallenge(page, ignore)
            if (response.statusCode in 200..299 && response.finalUrl == response.requestUrl)
                CampusSliderResponses.parseChallenge(response.body) else null
        } catch (cancel: CancellationException) {
            throw cancel
        } catch (conflict: VpnConflictException) {
            if (refreshing) throw conflict
            null
        } catch (_: CampusFailure) {
            null
        }
        currentCoroutineContext().ensureActive()
        if (lifetime?.dismissed == true) return onDismiss()
        if (images == null || form.execution.isBlank() || form.pwdEncryptSalt.encodeToByteArray().size != 16) {
            fallback(page)
        } else {
            val next = PendingSliderChallenge(login, rememberAccount, page, form, images)
            pending = next
            ui.value = CampusAuthUiState.SliderCaptchaRequired(login.id, mode.value, next.challengeId, message)
        }
    }

    private fun fallback(page: CampusResponse) {
        clear()
        ui.value = CampusAuthUiState.WebLoginRequired("", mode.value,
            if (page.viaWebVpn) WEBVPN_LOGIN_URL else page.finalUrl, page.viaWebVpn,
            "无法加载滑块验证，请在学校官方页面完成登录。")
    }

    suspend fun interact(challengeId: String?, moveLength: Int?, ignore: Boolean,
        submit: suspend (PendingSliderChallenge, String) -> Unit) {
        val current = pending ?: return
        if (moveLength != null && (challengeId != current.challengeId || moveLength !in 0..278)) return
        ui.value = CampusAuthUiState.SliderCaptchaRequired(current.login.id, mode.value, current.challengeId,
            if (moveLength == null) "正在刷新滑块" else "正在验证滑块", isVerifying = true)
        var retainChallenge = false
        try {
            if (moveLength == null || current.needsRefresh) {
                refresh(current, ignore, "请拖动滑块完成验证")
            } else {
                verify(current, moveLength, ignore, submit)
            }
            retainChallenge = true
        } catch (conflict: VpnConflictException) {
            retainChallenge = true
            throw conflict
        } finally {
            if (!retainChallenge) clear()
        }
    }

    private suspend fun verify(current: PendingSliderChallenge, moveLength: Int, ignore: Boolean,
        submit: suspend (PendingSliderChallenge, String) -> Unit) {
        val response = http.verifySlider(current.page, moveLength, ignore)
        currentCoroutineContext().ensureActive()
        val result = if (response.statusCode in 200..299 && response.finalUrl == response.requestUrl &&
            response.body.length <= 65_536) CampusSliderResponses.parseVerification(response.body) else null
        when {
            result == null -> fallback(current.page)
            result.code != 0 -> refresh(current, ignore, "滑块未对齐，请重新拖动")
            result.sign.isNullOrBlank() || result.sign.any(Char::isWhitespace) -> fallback(current.page)
            else -> {
                // Never keep a signature for replay, even after a VPN conflict during the password POST.
                current.needsRefresh = true
                submit(current, result.sign)
            }
        }
    }

    private suspend fun refresh(current: PendingSliderChallenge, ignore: Boolean, message: String) {
        current.needsRefresh = true
        start(current.login, current.rememberAccount, current.page, current.form, ignore, refreshing = true, message = message)
    }
}
