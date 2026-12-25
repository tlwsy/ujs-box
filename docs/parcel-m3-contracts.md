# Parcel M3 Contracts (Issue #11)

## 1. Scope Delivered
- **Home Dashboard Card & Badges** (`TodayDashboardScreen.kt`, `ServicesHubScreen.kt`, `DashboardDeviceCards.swift`, `DashboardSnapshot.swift`):
  - `ParcelHeadlineSnapshot` now exposes `inTransitCount` and `latestInTransit` alongside `pendingCount`, `overdueCount`, `latestParcel`, and `isMaintenance`.
  - Home dashboard card renders pending count + overdue warning + latest pickup code, in-transit summary when no pending parcels exist, and a 1-tap `淘宝身份码` jump action.
- **Desktop & Lock Screen Widgets** (`ParcelWidgetSnapshot.kt`, `ParcelWidgetStore.kt`, `ParcelPickupWidget.kt`, `ParcelWidgetBridge.swift`, `ParcelWidgets.swift`):
  - `ParcelViewModel.widgetSnapshot: StateFlow<ParcelWidgetSnapshot?>` emits a display-only schema v1 JSON snapshot (`ParcelWidgetSnapshotCodec`) capped at 6 pending + 3 in-transit items.
  - **Security invariant**: Zero cookies, MTOP tokens, dynamic identity code values, notes, or raw SMS text are ever serialized into widget snapshots.
  - Android Glance (`ParcelPickupWidget`, responsive 2×2 / 4×2 / 4×3) and iOS WidgetKit (`ParcelPickupWidget`, `systemSmall` / `systemMedium` / `accessoryRectangular` / `accessoryInline`) auto-recompute 48h/72h urgency transitions at deadline boundaries and support deep links `ujsbox://parcel` and `ujsbox://parcel?tab=identity`.
- **Local Overdue Retention Reminders** (`ParcelReminderPlanner.kt`, `ParcelAlarms.kt`, `ParcelNotifications.swift`):
  - Opt-in toggle (`ParcelUiState.Content.overdueReminderEnabled`, `ParcelUiEvent.SetOverdueReminderEnabled`) persisted in `StorageNamespace.PARCEL` (`reminder_settings.v1`).
  - `ParcelViewModel.reminderPlan: StateFlow<ParcelReminderPlan>` emits deterministic 48h (`soon:<id>`), 72h (`overdue:<id>`), and 96h (`urgent:<id>`) local notifications for `PENDING` parcels only; marking picked up or entering maintenance automatically cancels scheduled reminders.
  - Android uses isolated `ParcelAlarms` (channel `parcel.reminders`, prefs `parcel.alarms*`, boot/time restore via `ParcelBootReceiver`); iOS uses isolated `ParcelNotifications` (prefix `com.ujsbox.app.parcel.*`).
- **SMS Import Fallback Hardening** (`ParcelSmsParser.kt`, `ParcelRepository.kt`, `ParcelScreen.kt`, `ParcelView.swift`):
  - Supports campus segmented codes (`101-4-7005`, `12-23-5679`), rejects date strings (`2026-12-23`), extracts embedded courier waybill numbers into `ParsedParcelDraft.waybillNo`, and surfaces a one-tap `短信导入` fallback directly inside the official sync bar whenever sync errors or falls back.
