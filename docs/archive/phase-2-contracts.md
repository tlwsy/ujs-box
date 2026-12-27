# Phase 2 campus authentication handoff

## Native entry point

Both native shells use the existing two-argument `PlatformDependencies(database, network)` constructor. The container owns one school-auth repository and cookie jar. Create one auth view model per login flow. Send `RefreshSession` once at launch to load the saved account and check any stored session with CAS. Collect `state` for updates.

```kotlin
// com.ujsbox.shared.AppContainer
val campusAuthRepository: CampusAuthRepository
fun makeCampusAuthViewModel(): CampusAuthViewModel
```

## Public Kotlin contract

These types belong to `com.ujsbox.schoolauth`. `DomainError` belongs to `com.ujsbox.core.common`.

```kotlin
enum class CampusNetworkMode { AUTO, CAMPUS_DIRECT, WEBVPN }
sealed interface CampusAuthUiState {
    data class SignedOut(val savedStudentId: String, val networkMode: CampusNetworkMode, val noticeMessage: String?) : CampusAuthUiState
    data class SigningIn(val studentId: String, val networkMode: CampusNetworkMode) : CampusAuthUiState
    data class CaptchaRequired(val studentId: String, val networkMode: CampusNetworkMode, val captchaImageUrl: String?, val message: String) : CampusAuthUiState
    data class Authenticated(val studentId: String, val networkMode: CampusNetworkMode) : CampusAuthUiState
    data class VpnConflict(val error: DomainError.VpnConflict, val networkMode: CampusNetworkMode) : CampusAuthUiState
    data class Error(val error: DomainError, val networkMode: CampusNetworkMode) : CampusAuthUiState
}
enum class CampusAuthPreset { SIGNED_OUT, SIGNING_IN, CAPTCHA_REQUIRED, AUTHENTICATED, VPN_CONFLICT, ERROR }
sealed interface CampusAuthUiEvent {
    class SubmitLogin(val studentId: String, val password: String, val rememberAccount: Boolean, val captchaCode: String?) : CampusAuthUiEvent
    data class SelectNetworkMode(val mode: CampusNetworkMode) : CampusAuthUiEvent
    data object RetryAfterVpnConflict : CampusAuthUiEvent
    data object IgnoreVpnConflictAndRetry : CampusAuthUiEvent
    data object SignOut : CampusAuthUiEvent
    data object RefreshSession : CampusAuthUiEvent
    data class DebugSetState(val preset: CampusAuthPreset) : CampusAuthUiEvent
}
class CampusAuthViewModel(repository: CampusAuthRepository) : ViewModel() {
    val state: StateFlow<CampusAuthUiState>
    fun onEvent(event: CampusAuthUiEvent)
    suspend fun loadCaptchaImage(): ByteArray?
}
```

## Swift / SKIE integration

`UJSBoxShared` exports the factory as `makeCampusAuthViewModel() -> CampusAuthViewModel`. The following source spellings follow the existing Phase 1 SKIE bridge. Confirm the generated framework interface in the macOS build.

```swift
let vm = container.makeCampusAuthViewModel()
vm.onEvent(event: CampusAuthUiEventRefreshSession.shared)
for await state in vm.state {
    switch onEnum(of: state) {
    case .signedOut(let value):       renderSignedOut(value)
    case .signingIn(let value):       renderSigningIn(value)
    case .captchaRequired(let value): renderChallenge(value)
    case .authenticated(let value):   renderSession(value)
    case .vpnConflict(let value):     renderConflict(value)
    case .error(let value):           renderError(value)
    }
}
```

The `render…` functions represent native UI handlers. Use `CampusAuthUiEventSubmitLogin(studentId:password:rememberAccount:captchaCode:)`, `CampusAuthUiEventSelectNetworkMode(mode:)`, and `CampusAuthUiEventDebugSetState(preset:)` for payload-bearing events. The other events use `CampusAuthUiEventRetryAfterVpnConflict.shared`, `CampusAuthUiEventIgnoreVpnConflictAndRetry.shared`, `CampusAuthUiEventSignOut.shared`, and `CampusAuthUiEventRefreshSession.shared`. Mode cases are `.auto`, `.campusDirect`, and `.webvpn`. Preset cases are `.signedOut`, `.signingIn`, `.captchaRequired`, `.authenticated`, `.vpnConflict`, and `.error`.

## Interaction and persistence

- On `CaptchaRequired`, fetch `loadCaptchaImage()` through the view model. This uses the same CAS cookies and route that created the challenge. Decode the returned bytes on the device. Collect the code from the user and resubmit `SubmitLogin` with the same account. A new submission without a code starts a fresh challenge. Surface any image-load error from `state`.
- `AUTO` tries the direct route on the initial GET and retries through WebVPN on transport failure. The credential POST stays on the route that issued the execution token. `VpnConflict` requires both failed reachability and a platform VPN or proxy signal. Ignore applies to one retry.
- `rememberAccount` controls account-field prefill. The encrypted session record separately identifies the active account during session validation. Credentials live in the school-auth namespace. Only cookies with an expiry survive process death. `SignOut` clears this namespace, including account prefill and cookies.
- Debug presets change only the view model's displayed state. Use the repository's session state for authenticated business operations.
- The Android adapter checks the Keystore master key's hardware security before using the encrypted DataStore. The iOS adapter scopes Keychain operations by service and uses device-only accessibility after first unlock.

## Verification

Windows PowerShell used JDK 21.0.10 on December 10, 2026. `verifyModuleBoundaries`, `testAndroidHostTest --rerun-tasks`, and `:androidApp:assembleDebug` all passed. The 15 JUnit XML reports contain 36 tests with zero failures, errors, or skips. The tests use synthetic data, Ktor MockEngine, and a real Tink AEAD primitive. Device-backed Keystore, Keychain, and a live UJS login require device validation. The iOS framework and Swift bridge require a macOS build.
