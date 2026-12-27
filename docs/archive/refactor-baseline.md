# Refactoring Baseline (P0–P5)

Recorded at commit `82f0684` (2026-12-22) prior to production code refactoring under Issues #1–#6.

## 1. CI & Verification Status

| Check | Status | Notes |
| --- | --- | --- |
| GitHub Actions `UJS Box CI` (`master`, run `#50834195456`) | Pass | `Shared Tests & Android Debug Build` and `iOS SwiftUI & SKIE Build Check` both green |
| `./gradlew verifyModuleBoundaries testAndroidHostTest :androidApp:assembleDebug` | Pass | All shared & feature host tests + module boundary checks + Android Debug APK pass locally |
| `./gradlew check` (local Windows) | Blocked on lint network fetch | `:core:ble:generateAndroidHostTestLintModel` requires downloading uncached lint artifacts from `dl.google.com` (unavailable in local offline/restricted DNS); all non-lint verification tasks pass |

## 2. Target Large File Line Counts (Pre-Refactor)

### P1 — Academic Dual-Platform UI
| Platform | File | Lines |
| --- | --- | ---: |
| Android | `androidApp/src/main/kotlin/com/ujsbox/app/ui/AcademicScreen.kt` | 1,758 |
| Android | `androidApp/src/main/kotlin/com/ujsbox/app/ui/AcademicSheets.kt` | 1,679 |
| Android | `androidApp/src/main/kotlin/com/ujsbox/app/ui/AcademicEditors.kt` | 1,669 |
| Android | `androidApp/src/main/kotlin/com/ujsbox/app/ui/AcademicShareSheet.kt` | 1,472 |
| Android | `androidApp/src/main/kotlin/com/ujsbox/app/ui/GradesPane.kt` | 1,233 |
| iOS | `iosApp/UJSBox/Features/AcademicTabView.swift` | 1,569 |
| iOS | `iosApp/UJSBox/Features/AcademicEditorSheets.swift` | 1,075 |
| iOS | `iosApp/UJSBox/Features/AcademicSheetsView.swift` | 1,029 |
| iOS | `iosApp/UJSBox/Features/AcademicShareSheet.swift` | 865 |
| iOS | `iosApp/UJSBox/Features/AcademicGradesView.swift` | 823 |

### P2 — Academic Shared Contracts
| Module | File | Lines |
| --- | --- | ---: |
| `:feature:academic` | `feature/academic/src/commonMain/kotlin/com/ujsbox/feature/academic/AcademicContracts.kt` | 1,011 |

### P3 — Pangguai Shared Repository
| Module | File | Lines |
| --- | --- | ---: |
| `:feature:pangguai` | `feature/pangguai/src/commonMain/kotlin/com/ujsbox/feature/pangguai/PangguaiRepository.kt` | 1,037 |

### P5 — Root Navigation Shells
| Platform | File | Lines |
| --- | --- | ---: |
| Android | `androidApp/src/main/kotlin/com/ujsbox/app/ui/UjsBoxRootScreen.kt` | 847 |
| iOS | `iosApp/UJSBox/App/RootTabView.swift` | 911 |

## 3. P0 Safety Net Coverage Added

- `feature/pangguai/src/androidHostTest/kotlin/com/ujsbox/feature/pangguai/PangguaiCharacterizationTest.kt`
  - Alipay checkout success: order settlement, `/order/sync`, auto pickup countdown, journal cleanup.
  - Payment cancellation & code `3122` already-closed race reconciliation, allowing subsequent checkout.
  - Post-payment `/order/sync` failure and post-payment `/goods/normal/details` failure both still settle as `PAID` and start fallback countdown.
  - Refresh failure (timeout) preserves previously loaded devices, balance, timers, and signed-in session.
  - Automatic post-payment timer survives simulated process death and offline restart.
- `feature/academic/src/commonTest/kotlin/com/ujsbox/feature/academic/AcademicCharacterizationTest.kt`
  - Timetable load main path: cached snapshot -> live projection -> widget snapshot.
  - Grades lazy load: deferred until switching to `GRADES`, cached across tab switches, refreshed on explicit `RefreshGrades`.
  - Edit & save main path: custom course, course override, and holiday swap persisted and immediately reflected in `renderedWeek` and widget output.
  - Share & export main path: share-code encode -> friend import round-trip and ICS calendar export from ViewModel state.
