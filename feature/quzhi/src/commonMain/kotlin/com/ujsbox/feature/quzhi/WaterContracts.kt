package com.ujsbox.feature.quzhi

import com.ujsbox.core.common.*
import kotlinx.serialization.Serializable

enum class WaterChannel { CLOUD_4G, BLE_FALLBACK }
enum class WaterStopTrigger { APP_BUTTON, DEVICE_PHYSICAL_BUTTON, UNKNOWN }
enum class WaterPhase { STARTING, DISPENSING, STOPPING, RECONCILING, SETTLED }
@Serializable data class WaterSessionSnapshot(
    val orderId: String, val deviceId: String, val channel: WaterChannel, val phase: WaterPhase,
    val stopTrigger: WaterStopTrigger, val elapsedSeconds: Long, val chargeFen: Long
)
@Serializable data class WaterDeviceSummary(val deviceId: String, val name: String)
sealed interface WaterSessionUiState {
    data object Loading : WaterSessionUiState
    data class Idle(val devices: List<WaterDeviceSummary>) : WaterSessionUiState
    data class Starting(val session: WaterSessionSnapshot) : WaterSessionUiState
    data class Dispensing(val session: WaterSessionSnapshot) : WaterSessionUiState
    data class StoppingConfirming(val session: WaterSessionSnapshot) : WaterSessionUiState
    data class ReconcilingUnsettled(val session: WaterSessionSnapshot, val error: DomainError?) : WaterSessionUiState
    data class Settled(val session: WaterSessionSnapshot) : WaterSessionUiState
    data class BlePermissionNeeded(val session: WaterSessionSnapshot, val reason: DomainError) : WaterSessionUiState
    data class Error(val error: DomainError) : WaterSessionUiState
    data class Maintenance(val notice: MaintenanceNotice) : WaterSessionUiState
}
enum class WaterPreset { LOADING, IDLE, STARTING, DISPENSING, STOPPING, RECONCILING, SETTLED, BLE_PERMISSION, ERROR, MAINTENANCE }

sealed interface QuzhiAccountState {
    data object SignedOut : QuzhiAccountState
    data class SmsCodeSent(val maskedPhone: String) : QuzhiAccountState
    data class SignedIn(val balanceText: String? = null) : QuzhiAccountState
    data class Error(val error: DomainError) : QuzhiAccountState
}
sealed interface WaterSessionUiEvent {
    class RequestSmsCode(val phone: String) : WaterSessionUiEvent { override fun toString() = "RequestSmsCode([redacted])" }
    class LoginWithSms(val phone: String, val smsCode: String) : WaterSessionUiEvent { override fun toString() = "LoginWithSms([redacted])" }
    class Login(val phone: String, val password: String) : WaterSessionUiEvent { override fun toString() = "Login([redacted])" }
    data object SignOut : WaterSessionUiEvent
    data object RefreshAccount : WaterSessionUiEvent
    data class BindDeviceByQr(val qrContent: String) : WaterSessionUiEvent { override fun toString() = "BindDeviceByQr([redacted])" }
    data class LookupDeviceByMac(val macAddress: String) : WaterSessionUiEvent
    data class RemoveSavedDevice(val deviceId: String) : WaterSessionUiEvent
    data object ScanBleDevices : WaterSessionUiEvent
    data object DismissSettled : WaterSessionUiEvent
    data class Start(val deviceId: String) : WaterSessionUiEvent
    data object SwitchToBleFallback : WaterSessionUiEvent
    data object Stop : WaterSessionUiEvent
    data object SyncDeviceStop : WaterSessionUiEvent
    data object Reconcile : WaterSessionUiEvent
    data class DebugSetState(val preset: WaterPreset) : WaterSessionUiEvent
}
class QuzhiModuleEntry(config: RemoteConfigStore) : CampusModuleEntry {
    override val id = ModuleId.QUZHI
    override val availability = config.availabilityFor(id)
}
/** Only an authoritative vendor receipt can complete settlement. Operations must be idempotent by orderId. */
sealed interface WaterReply {
    data class Dispensing(val orderId: String, val deviceId: String, val elapsedSeconds: Long, val chargeFen: Long) : WaterReply
    data class Settled(val orderId: String, val deviceId: String, val elapsedSeconds: Long, val chargeFen: Long, val trigger: WaterStopTrigger) : WaterReply
    data class Unconfirmed(val error: DomainError) : WaterReply
}
interface WaterGateway {
    suspend fun start(session: WaterSessionSnapshot): WaterReply
    suspend fun stop(session: WaterSessionSnapshot): WaterReply
    suspend fun lookup(session: WaterSessionSnapshot): WaterReply
}
object OfflineWaterGateway : WaterGateway {
    override suspend fun start(session: WaterSessionSnapshot) = WaterReply.Unconfirmed(DomainError.NetworkUnavailable)
    override suspend fun stop(session: WaterSessionSnapshot) = WaterReply.Unconfirmed(DomainError.NetworkUnavailable)
    override suspend fun lookup(session: WaterSessionSnapshot) = WaterReply.Unconfirmed(DomainError.NetworkUnavailable)
}
