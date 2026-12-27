package com.ujsbox.feature.quzhi

import com.ujsbox.core.common.*
import kotlinx.serialization.Serializable

enum class WaterChannel { CLOUD_4G, BLE_FALLBACK }
enum class WaterStopTrigger { APP_BUTTON, DEVICE_PHYSICAL_BUTTON, UNKNOWN }
enum class WaterPhase { STARTING, DISPENSING, STOPPING, RECONCILING, SETTLED }
@Serializable data class WaterSessionSnapshot(
    val orderId: String, val deviceId: String, val channel: WaterChannel, val phase: WaterPhase,
    val stopTrigger: WaterStopTrigger, val elapsedSeconds: Long, val chargeFen: Long,
    val startedAtEpochMillis: Long = 0, val deviceName: String = ""
)
@Serializable data class WaterDeviceSummary(val deviceId: String, val name: String)
enum class WaterRecoveryReason(val message: String, val nextStep: String) {
    MISSING_BINDING("缺少趣智订单号，无法自动定位本次用水", "可输入趣智官方订单号核对。没有订单号时，请在趣智小程序确认本次用水已结束且无未结费用，再选择归档。"),
    BILL_NOT_FOUND("尚未找到本次用水的消费账单", "可稍后重试或输入趣智官方订单号。若已在趣智小程序确认本次用水已结束且无未结费用，可选择归档。"),
    AMBIGUOUS("同一时段有多笔可能的用水记录", "请按设备和时间核实后输入趣智官方订单号，或在趣智小程序确认本次用水已结束且无未结费用后选择归档。"),
    WAITING_BILL("趣智尚未确认最终费用", "请稍后重新核对，预扣金额和余额不能作为结算依据。"),
    ZERO_PENDING("费用暂为零，仍需确认是否扣费", "请至少等待 30 秒再核对，避免把延迟到账的消费误记为零。"),
    FIELD_MISMATCH("趣智回执与本次用水信息不符或字段不完整", "请核实原账号、设备和订单号后重试，仍有异常请联系趣智客服。"),
    ACTIVE_ORDER("设备仍在使用或订单归属未确认", "请检查设备是否停水，必要时按机身停止键，再重新核对。"),
    QUERY_FAILED("本次核对未完成", "请检查网络和趣智登录状态，使用原账号重试。"),
}

/** An unmatched local order can be archived. A known vendor charge still needs reconciliation. */
internal val WaterRecoveryReason?.allowsUnmatchedArchive: Boolean
    get() = this == WaterRecoveryReason.MISSING_BINDING || this == WaterRecoveryReason.BILL_NOT_FOUND ||
        this == WaterRecoveryReason.AMBIGUOUS

sealed interface WaterSessionUiState {
    data object Loading : WaterSessionUiState
    data class Idle(
        val devices: List<WaterDeviceSummary>,
        val focusedDevice: WaterDeviceSummary? = null,
        val isResolvingScan: Boolean = false,
    ) : WaterSessionUiState {
        constructor(devices: List<WaterDeviceSummary>) : this(devices, null, false)
    }
    data class Starting(val session: WaterSessionSnapshot) : WaterSessionUiState
    data class Dispensing(val session: WaterSessionSnapshot) : WaterSessionUiState
    data class StoppingConfirming(val session: WaterSessionSnapshot) : WaterSessionUiState
    data class ReconcilingUnsettled(
        val session: WaterSessionSnapshot, val error: DomainError?,
        val reason: WaterRecoveryReason? = null, val canBindOrder: Boolean = false,
        val canArchive: Boolean = false, val archiveConfirmationRequested: Boolean = false,
        val isAutoReconciling: Boolean = false
    ) : WaterSessionUiState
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
    data object ClearFocusedDevice : WaterSessionUiEvent
    data class LookupDeviceByMac(val macAddress: String) : WaterSessionUiEvent
    data class RemoveSavedDevice(val deviceId: String) : WaterSessionUiEvent
    data object ScanBleDevices : WaterSessionUiEvent
    data object DismissSettled : WaterSessionUiEvent
    data class Start(val deviceId: String) : WaterSessionUiEvent
    data object SwitchToBleFallback : WaterSessionUiEvent
    data object Stop : WaterSessionUiEvent
    data object SyncDeviceStop : WaterSessionUiEvent
    data object Reconcile : WaterSessionUiEvent
    class BindVendorOrder(val orderId: String, val vendorOrderNo: String) : WaterSessionUiEvent {
        override fun toString() = "BindVendorOrder([redacted])"
    }
    class RequestArchive(val orderId: String) : WaterSessionUiEvent
    /** Send false to cancel. True requires explicit verification of completion in the official mini program. */
    class ConfirmArchive(val orderId: String, val officialVerified: Boolean) : WaterSessionUiEvent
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
    data class Unconfirmed(
        val error: DomainError, val reason: WaterRecoveryReason? = null,
        val canBindOrder: Boolean = false, val canArchive: Boolean = false
    ) : WaterReply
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
