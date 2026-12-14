# Phase 3B shared contracts

The two native shells continue to construct `PlatformDependencies(database, network)`. The five-argument test constructor takes `cache`, `secureStorage`, `networkSignalProvider`, `bleClient`, and `waterGateway`. The extended constructor also accepts `busEndpoint`, `laundrySigner`, and `settlementPort`. The app container creates and owns a separate HTTP client for each vendor. Its three vendor clients disable redirects and discard cookies. Quzhi and Pangguai send account credentials directly to their respective HTTPS origins.

## Native entry points

| Container factory | View model | Observable properties |
| --- | --- | --- |
| `makeQuzhiViewModel()` | `QuzhiViewModel` | `state: StateFlow<WaterSessionUiState>`, `accountState: StateFlow<QuzhiAccountState>`, `bleScanResults: StateFlow<List<BleAdvertisement>>` |
| `makePangguaiViewModel()` | `PangguaiViewModel` | `state: StateFlow<PangguaiUiState>`, `authState: StateFlow<PangguaiAuthState>` |
| `makeBusViewModel()` | `BusViewModel` | `state: StateFlow<BusUiState>` |

Each view model accepts `fun onEvent(event: T)` for its own event type. For Swift, import `UJSBoxShared`, call `onEvent(event:)`, iterate flows with `for await`, and match sealed states with `switch onEnum(of:)`. The Swift spellings below follow the existing shell's generated naming convention. The Apple framework must be regenerated on macOS to confirm the complete exported interface.

| New Kotlin events | Expected Swift expressions |
| --- | --- |
| `WaterSessionUiEvent.Login(phone: String, password: String)` | `WaterSessionUiEventLogin(phone: phone, password: password)` |
| `SignOut`, `RefreshAccount`, `ScanBleDevices`, `DismissSettled` | `WaterSessionUiEventSignOut.shared`, `WaterSessionUiEventRefreshAccount.shared`, `WaterSessionUiEventScanBleDevices.shared`, `WaterSessionUiEventDismissSettled.shared` |
| `LookupDeviceByMac(macAddress: String)`, `RemoveSavedDevice(deviceId: String)` | `WaterSessionUiEventLookupDeviceByMac(macAddress: mac)`, `WaterSessionUiEventRemoveSavedDevice(deviceId: id)` |
| `PangguaiUiEvent.SendSmsCode(phone: String)`, `VerifySmsLogin(phone: String, code: String)`, `SignOut` | `PangguaiUiEventSendSmsCode(phone: phone)`, `PangguaiUiEventVerifySmsLogin(phone: phone, code: code)`, `PangguaiUiEventSignOut.shared` |
| `BusUiEvent.UpdateQuery(query: String)`, `SelectLine(lineId: String?)` | `BusUiEventUpdateQuery(query: text)`, `BusUiEventSelectLine(lineId: id)` |

`QuzhiAccountState` exposes `SignedOut`, `SignedIn(balanceText: String?)`, and `Error(error: DomainError)`. `PangguaiAuthState` exposes `SignedOut`, `CodeSent`, `SignedIn`, and `Error(error: DomainError)`. The existing primary state variants and one-argument laundry and bus preview view models are preserved.

```swift
let water = container.makeQuzhiViewModel()
water.onEvent(event: WaterSessionUiEventScanBleDevices.shared)
for await devices in water.bleScanResults {
    // Each BleAdvertisement has identifier: String, name: String?, rssi: Int32.
    updateScanner(devices)
}
```

`LaundryDeviceSummary` adds `locationLabel: String = ""` and `categoryLabel: String = ""`. `PangguaiUiState.Content` adds `balanceText: String? = null`, `isOfflineCached: Boolean = false`, and `inlineNotice: String? = null`. The phone number and token use `StorageNamespace.PANGGUAI` secure storage; the SMS code is not persisted. The stock bootstrap uses the `qiekj-android` token flow. Supplying `QiekjRequestSigner` selects the signed protocol without retrying rejected requests in another mode. Device and balance reads refresh independently. Non-authentication failures preserve `SignedIn` and surface via `inlineNotice`.

## Bus

`BusStopSummary(stopId: String, name: String, location: GeoPoint?)` carries the coordinate system in the point. `BusLineSummary` adds `stops: List<BusStopSummary> = emptyList()`, `serviceHours: String = ""`, and `isLiveTelemetry: Boolean = false`. `BusUiState.Content` adds `query: String`, `selectedLineId: String?`, `isLiveTelemetry: Boolean`, `isOfflineCached: Boolean`, and `inlineNotice: String?`. Swift uses `String`, optional strings, `Bool`, and arrays. A query filters line numbers, directions and stops. An empty filtered result retains the query.

The default directory includes D1 as a historical listing and includes 201, 202, 208 and 218. The directory publishes stop coordinates and keeps estimates empty. Configure `BusRealtimeEndpointConfig(url: String)` with a read-only HTTPS feed to receive telemetry. Example JSON for a synthetic feed follows.

```json
{"lines":[{"lineId":"fixture","lineNumber":"202","directionLabel":"Fixture","stopsAway":2,"etaMinutes":4,"nearestVehicleLocation":{"latitude":32.19,"longitude":119.52,"coordinateSystem":"WGS84"}}]}
```

`coordinateSystem` accepts `GCJ02` or `WGS84`. The offline view marks cached coordinates as historical and removes ETA and stops-away estimates. With a missing feed or snapshot the repository returns the static directory and a notice. `Maintenance` takes precedence for both bus and laundry.

## BLE and water recovery

```kotlin
interface BleClient {
    val state: StateFlow<BleState>
    suspend fun refreshState(): BleState
    fun scan(namePrefix: String? = null): Flow<BleAdvertisement>
    suspend fun connect(identifier: String): BleGattSession
}
interface BleGattSession {
    suspend fun write(serviceUuid: String, characteristicUuid: String, data: ByteArray, withResponse: Boolean = true)
    fun observe(serviceUuid: String, characteristicUuid: String): Flow<ByteArray>
    suspend fun disconnect()
}
```

Prefer the view-model scan event for Swift. The expected low-level SKIE call labels are `refreshState()`, `scan(namePrefix:)`, `connect(identifier:)`, `write(serviceUuid:characteristicUuid:data:withResponse:)`, `observe(serviceUuid:characteristicUuid:)`, and `disconnect()`. Suspend functions use `try await`. The scanner retains a bounded set of advertisements. Connect using the platform identifier from the scan. On iOS this identifier is distinct from the registered meter MAC used by `LookupDeviceByMac`.

Android BLE uses runtime scan/connect permissions on API 31+ and fine location on API 26–30. On iOS the shell must provide `NSBluetoothAlwaysUsageDescription` and a user-initiated permission flow. The adapter checks the usage description and authorization before it creates a central manager. The two-argument bootstrap and 4G paths leave Bluetooth alone. `ScanBleDevices` reports permission errors through `accountState`. An order's explicit fallback request reports denied/off states as `BlePermissionNeeded` and retains the snapshot.

The controller persists the local order before start, serializes order/account operations, and preserves the order across timeout, sign-out attempts, process restart, and maintenance. A cloud close response triggers reconciliation. Device-initiated stops use the same order/bill lookup. Direct consumption results and account bills use different units. `Unknown` leaves the order pending. A provisional zero also stays pending until an explicitly final, matching zero bill corroborates the result. Deployment must confirm terminal-zero evidence and amount units for its project. The last settled snapshot survives until the user dismisses it or starts a new order.

`WaterSettlementOutbox` persists an order/device-bound record before upload and the upload acknowledgment before device acknowledgment. Its injected `WaterSettlementPort` must implement idempotent upload and acknowledgment across process restarts. The stock bootstrap includes the Kable transport, read-only meter query decoding, and 4G gateway. A production meter adapter for authorized BLE dispense, stop, collect and clear remains outstanding. The bundled reference identifies the ISSC write and notify characteristics and discovers their containing service at runtime. The hardware service UUID and the receipt-authorized clear operation require device validation. If the adapter is missing, a fallback request preserves the cloud recovery path and displays an actionable notice.

## Verification on December 10, 2026

Windows, JDK 21.0.10. `verifyModuleBoundaries` passed. `testAndroidHostTest --rerun-tasks` passed with 23 JUnit XML files, 62 tests, 0 failures, 0 errors and 0 skipped. The rerun emitted two existing Tink deprecation warnings in `core/storage` host test code. `:androidApp:assembleDebug` passed with 0 Kotlin compiler warnings. AGP reported its existing compatibility advisory for compile SDK 37.

MockEngine exercises SMS authentication, signed reads, cloud start, physical stop and bill confirmation. SQLite fixtures cover namespace isolation, sign-out blocking, bus and laundry cache fallback, journal ordering, and upload/acknowledgment retries. The container test exercises the three production view-model factories. macOS XcodeGen, SKIE framework and Swift compilation, physical BLE devices, live vendor accounts, and a live Zhenjiang telemetry feed remain outside this Windows validation.
