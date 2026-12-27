# Phase 1 handoff for Neon

## Verification on December 10, 2026

Windows PowerShell used `JAVA_HOME=C:\Program Files\Java\jdk-21.0.10`. The independent final runs reported the following.

| Command | Result | Elapsed |
|---|---|---:|
| `.\gradlew.bat verifyModuleBoundaries` | BUILD SUCCESSFUL, exit 0 | 2 s |
| `.\gradlew.bat testAndroidHostTest` | BUILD SUCCESSFUL, exit 0 | 5 s |
| `.\gradlew.bat :androidApp:compileDebugKotlin` | BUILD SUCCESSFUL, exit 0 | 3 s |
| `.\gradlew.bat :androidApp:assembleDebug` | BUILD SUCCESSFUL, exit 0 | 3 s |

The XML reports record nine tests and zero failures or errors across common (3), network (1), storage (2), Quzhi (1), and umbrella (2). The negative guard check used an external init script to add `:feature:bus → :school-auth` and received the expected `GradleException`. The Debug APK is `androidApp/build/outputs/apk/debug/androidApp-debug.apk`.

AGP 9.1.0 issued its compile SDK 37.0 advisory (tested through 36.1). The iOS framework and generated Swift names still require macOS compilation. The scaffold uses an offline water gateway, stubbed school data and an explicitly unavailable secure store until native/vendor adapters are injected. The course calendar fixture uses week 1. DataStore and Tink are catalog entries for Phase 2.

## Versions

Gradle wrapper 9.4.0, JVM toolchain 21, compile SDK 37, target SDK 36, minimum SDK 26. Compose BOM resolves Material 3 to 1.5.0. The version catalog contains these pins.

```toml
kotlin = "2.4.21"
skie = "0.10.16"
agp = "9.1.0"
ktor = "3.6.2"
sqldelight = "2.4.1"
kable = "0.46.0"
lifecycle = "2.10.0"
coroutines = "1.11.0"
serialization = "1.12.0"
datetime = "0.8.0"
composeBom = "2026.11.01"
activity = "1.13.0"
datastore = "1.2.1"
tink = "1.24.0"
```

## Native entry point

Framework `UJSBoxShared` exposes `com.ujsbox.shared`. Construct one container per running application. It owns its clients and cache driver. The short `PlatformDependencies` constructor installs Phase 1 dependencies. Android passes `DatabaseDriverFactory(applicationContext)` and `NetworkPlatformContext(applicationContext)`. iOS uses the corresponding no-argument platform constructors. These signatures use Kotlin source spelling.

```kotlin
class PlatformDependencies(
    val cache: NamespacedCacheStore,
    val secureStorage: SecureStorage,
    val networkSignalProvider: PlatformNetworkSignalProvider,
    val bleClient: BleClient,
    val waterGateway: WaterGateway
) {
    constructor(database: DatabaseDriverFactory, network: NetworkPlatformContext)
}
class AppContainer(platformDependencies: PlatformDependencies) {
    val remoteConfigDataSource: RemoteConfigDataSource
    val remoteConfigStore: RemoteConfigStore
    val moduleEntries: List<CampusModuleEntry>
    fun httpClientIdentityMap(): Map<NetworkNamespace, Int>
    fun makeAcademicViewModel(): AcademicViewModel
    fun makePortalViewModel(): PortalViewModel
    fun makePangguaiViewModel(): PangguaiViewModel
    fun makeQuzhiViewModel(): QuzhiViewModel
    fun makeBusViewModel(): BusViewModel
    fun close()
}
```

## Feature contracts

Each module entry exposes `val id: ModuleId` and `val availability: StateFlow<ModuleAvailability>`. Each view model exposes `val state: StateFlow<…>` and `fun onEvent(event: …)`. The declarations below show the concrete types and payloads. Use `MaintenanceNotice(title: String, message: String, originalServiceUrl: String?)` for maintenance rendering.

### `com.ujsbox.feature.academic`

```kotlin
data class CourseBlockSummary(val courseId: String, val title: String, val room: String, val weekday: Int, val firstPeriod: Int, val periodCount: Int)
class AcademicModuleEntry(config: RemoteConfigStore) : CampusModuleEntry {
    override val id = ModuleId.ACADEMIC
    override val availability = config.availabilityFor(id)
}
sealed interface AcademicUiState {
    data object Loading : AcademicUiState
    data object Empty : AcademicUiState
    data class Error(val error: DomainError) : AcademicUiState
    data class VpnConflict(val error: DomainError.VpnConflict) : AcademicUiState
    data class Content(val selectedWeek: Int, val courses: List<CourseBlockSummary>) : AcademicUiState
}
enum class AcademicPreset { LOADING, EMPTY, ERROR, VPN_CONFLICT, CONTENT }
sealed interface AcademicUiEvent {
    data object Refresh : AcademicUiEvent
    data class DebugSetState(val preset: AcademicPreset) : AcademicUiEvent
    data object RetryAfterVpnConflict : AcademicUiEvent
    data object IgnoreVpnConflictAndRetry : AcademicUiEvent
    data class SelectWeek(val week: Int) : AcademicUiEvent
    data object JumpToToday : AcademicUiEvent
}
class AcademicViewModel() : ViewModel() {
    val state: StateFlow<AcademicUiState>
    fun onEvent(event: AcademicUiEvent)
}
```

### `com.ujsbox.feature.portal`

```kotlin
data class PortalServiceEntry(val serviceId: String, val title: String, val subtitle: String)
class PortalModuleEntry(config: RemoteConfigStore) : CampusModuleEntry {
    override val id = ModuleId.PORTAL
    override val availability = config.availabilityFor(id)
}
sealed interface PortalUiState {
    data object Loading : PortalUiState
    data object Empty : PortalUiState
    data class Error(val error: DomainError) : PortalUiState
    data class VpnConflict(val error: DomainError.VpnConflict) : PortalUiState
    data class Content(val services: List<PortalServiceEntry>) : PortalUiState
}
enum class PortalPreset { LOADING, EMPTY, ERROR, VPN_CONFLICT, CONTENT }
sealed interface PortalUiEvent {
    data object Refresh : PortalUiEvent
    data class DebugSetState(val preset: PortalPreset) : PortalUiEvent
    data object RetryAfterVpnConflict : PortalUiEvent
    data object IgnoreVpnConflictAndRetry : PortalUiEvent
}
class PortalViewModel() : ViewModel() {
    val state: StateFlow<PortalUiState>
    fun onEvent(event: PortalUiEvent)
}
```

### `com.ujsbox.feature.pangguai`

```kotlin
data class LaundryDeviceSummary(val deviceId: String, val name: String, val available: Boolean, val remainingMinutes: Int?)
class PangguaiModuleEntry(config: RemoteConfigStore) : CampusModuleEntry {
    override val id = ModuleId.PANGGUAI
    override val availability = config.availabilityFor(id)
}
sealed interface PangguaiUiState {
    data object Loading : PangguaiUiState
    data object Empty : PangguaiUiState
    data class Error(val error: DomainError) : PangguaiUiState
    data class Maintenance(val notice: MaintenanceNotice) : PangguaiUiState
    data class Content(val devices: List<LaundryDeviceSummary>) : PangguaiUiState
}
enum class PangguaiPreset { LOADING, EMPTY, ERROR, MAINTENANCE, CONTENT }
sealed interface PangguaiUiEvent {
    data object Refresh : PangguaiUiEvent
    data class DebugSetState(val preset: PangguaiPreset) : PangguaiUiEvent
}
class PangguaiViewModel(entry: PangguaiModuleEntry) : ViewModel() {
    val state: StateFlow<PangguaiUiState>
    fun onEvent(event: PangguaiUiEvent)
}
```

### `com.ujsbox.feature.bus`

```kotlin
data class BusLineSummary(val lineId: String, val lineNumber: String, val directionLabel: String, val stopsAway: Int?, val etaMinutes: Int?, val nearestVehicleLocation: GeoPoint?)
class BusModuleEntry(config: RemoteConfigStore) : CampusModuleEntry {
    override val id = ModuleId.BUS
    override val availability = config.availabilityFor(id)
}
sealed interface BusUiState {
    data object Loading : BusUiState
    data object Empty : BusUiState
    data class Error(val error: DomainError) : BusUiState
    data class Maintenance(val notice: MaintenanceNotice) : BusUiState
    data class Content(val lines: List<BusLineSummary>) : BusUiState
}
enum class BusPreset { LOADING, EMPTY, ERROR, MAINTENANCE, CONTENT }
sealed interface BusUiEvent {
    data object Refresh : BusUiEvent
    data class DebugSetState(val preset: BusPreset) : BusUiEvent
}
class BusViewModel(entry: BusModuleEntry) : ViewModel() {
    val state: StateFlow<BusUiState>
    fun onEvent(event: BusUiEvent)
}
```

### `com.ujsbox.feature.quzhi`

```kotlin
enum class WaterChannel { CLOUD_4G, BLE_FALLBACK }
enum class WaterStopTrigger { APP_BUTTON, DEVICE_PHYSICAL_BUTTON, UNKNOWN }
enum class WaterPhase { STARTING, DISPENSING, STOPPING, RECONCILING, SETTLED }
@Serializable data class WaterSessionSnapshot(
    val orderId: String, val deviceId: String, val channel: WaterChannel, val phase: WaterPhase,
    val stopTrigger: WaterStopTrigger, val elapsedSeconds: Long, val chargeFen: Long
)
data class WaterDeviceSummary(val deviceId: String, val name: String)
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
sealed interface WaterSessionUiEvent {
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
object OfflineWaterGateway : WaterGateway
class WaterSessionController(cache: NamespacedCacheStore, entry: QuzhiModuleEntry, ble: BleClient, gateway: WaterGateway, scope: CoroutineScope)
class QuzhiViewModel(controller: WaterSessionController, entry: QuzhiModuleEntry) : ViewModel() {
    val state: StateFlow<WaterSessionUiState>
    fun onEvent(event: WaterSessionUiEvent)
}
```

`Stop` waits for vendor confirmation. `SyncDeviceStop` and `Reconcile` query the persisted order. Both channel changes and restarts retain the order context. A matching authoritative receipt moves the session to `Settled`. Debug presets use synthetic view-only state and cannot settle a live order.
