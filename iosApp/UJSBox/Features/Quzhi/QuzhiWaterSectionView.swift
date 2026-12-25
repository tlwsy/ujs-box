import SwiftUI
@preconcurrency import UJSBoxShared

struct QuzhiWaterSectionView: View {
    let tab: UjsSession.AppTab
    @Environment(UjsSession.self) private var session
    @State private var uiState: WaterSessionUiState?
    @State private var accountState: QuzhiAccountState?
    @State private var bleScanResults: [BleAdvertisement] = []
    @State private var showLoginSheet = false
    @State private var showQrScanner = false
    @State private var showManualTools = false
    @State private var macInput = ""
    @State private var vendorOrderInput = ""
    @State private var vendorOrderSessionId: String?
    @State private var handledArchiveAlertOrderId: String?
    @State private var hapticCount = 0
    @State private var startDevice: String?
    @Namespace private var controls

    var body: some View {
        Group {
            if let current = uiState {
                switch onEnum(of: current) {
                case .loading:
                    UjsLoadingSkeletonView()
                case .maintenance(let m):
                    UjsMaintenanceStateView(notice: m.notice)
                case .error(let err):
                    VStack(spacing: UjsSpacing.md) {
                        UjsErrorStateView(error: err.error) {
                            hapticCount += 1
                            session.quzhiViewModel.onEvent(event: WaterSessionUiEventReconcile.shared)
                        }
                        if !isQuzhiSignedIn {
                            Button {
                                showLoginSheet = true
                            } label: {
                                Text("登录趣智账号")
                                    .frame(minHeight: UjsTouchTarget.minimum)
                            }
                            .buttonStyle(.bordered)
                            .buttonBorderShape(.capsule)
                        }
                    }
                case .idle(let idle):
                    QuzhiIdlePaneView(
                        devices: idle.devices,
                        accountState: accountState,
                        bleScanResults: bleScanResults,
                        showManualTools: $showManualTools,
                        macInput: $macInput,
                        onOpenLogin: { showLoginSheet = true },
                        onRefreshAccount: {
                            session.quzhiViewModel.onEvent(event: WaterSessionUiEventRefreshAccount.shared)
                        },
                        onSignOut: {
                            session.quzhiViewModel.onEvent(event: WaterSessionUiEventSignOut.shared)
                        },
                        onOpenQrScanner: { showQrScanner = true },
                        onLookupDeviceByMac: { mac in
                            session.quzhiViewModel.onEvent(event: WaterSessionUiEventLookupDeviceByMac(macAddress: mac))
                        },
                        onScanBleDevices: {
                            session.quzhiViewModel.onEvent(event: WaterSessionUiEventScanBleDevices.shared)
                        },
                        onRemoveSavedDevice: { deviceId in
                            session.quzhiViewModel.onEvent(event: WaterSessionUiEventRemoveSavedDevice(deviceId: deviceId))
                        },
                        onRequestStartDevice: { deviceId in
                            startDevice = deviceId
                        },
                        onHaptic: { hapticCount += 1 }
                    )

                case .starting(let starting):
                    QuzhiActiveWaterView(
                        session: starting.session,
                        title: "正在启动…",
                        note: "正在等待设备响应，也可直接按机身停止键结束。",
                        primaryTitle: "正在启动…",
                        primaryEnabled: false,
                        isStarting: true,
                        onPrimary: {},
                        onSyncDeviceStop: {
                            session.quzhiViewModel.onEvent(event: WaterSessionUiEventSyncDeviceStop.shared)
                        },
                        onSwitchBle: {
                            session.quzhiViewModel.onEvent(event: WaterSessionUiEventSwitchToBleFallback.shared)
                        }
                    )

                case .dispensing(let dispensing):
                    QuzhiActiveWaterView(
                        session: dispensing.session,
                        title: "正在出水",
                        note: "点击下方停水，或直接按机身停止键结束。",
                        primaryTitle: "停水",
                        primaryEnabled: true,
                        tickLiveDuration: true,
                        onPrimary: {
                            hapticCount += 1
                            session.quzhiViewModel.onEvent(event: WaterSessionUiEventStop.shared)
                        },
                        onSyncDeviceStop: {
                            hapticCount += 1
                            session.quzhiViewModel.onEvent(event: WaterSessionUiEventSyncDeviceStop.shared)
                        },
                        onSwitchBle: {
                            session.quzhiViewModel.onEvent(event: WaterSessionUiEventSwitchToBleFallback.shared)
                        }
                    )

                case .stoppingConfirming(let stopping):
                    QuzhiSettlingPaneView(
                        session: stopping.session,
                        onManualReconcile: {
                            hapticCount += 1
                            session.quzhiViewModel.onEvent(event: WaterSessionUiEventReconcile.shared)
                        }
                    )

                case .reconcilingUnsettled(let reconciling):
                    if reconciling.isAutoReconciling {
                        QuzhiSettlingPaneView(
                            session: reconciling.session,
                            onManualReconcile: {
                                hapticCount += 1
                                session.quzhiViewModel.onEvent(event: WaterSessionUiEventReconcile.shared)
                            }
                        )
                    } else {
                        QuzhiReconcilingPaneView(
                            reconciling: reconciling,
                            controls: controls,
                            vendorOrderInput: $vendorOrderInput,
                            onOpenLogin: { showLoginSheet = true },
                            onRequestArchive: { orderId in
                                session.quzhiViewModel.onEvent(
                                    event: WaterSessionUiEventRequestArchive(orderId: orderId)
                                )
                            },
                            onBindVendorOrder: { orderId, vendorOrderNo in
                                session.quzhiViewModel.onEvent(
                                    event: WaterSessionUiEventBindVendorOrder(
                                        orderId: orderId,
                                        vendorOrderNo: vendorOrderNo
                                    )
                                )
                            },
                            onSwitchBle: {
                                session.quzhiViewModel.onEvent(event: WaterSessionUiEventSwitchToBleFallback.shared)
                            },
                            onReconcile: {
                                session.quzhiViewModel.onEvent(event: WaterSessionUiEventReconcile.shared)
                            },
                            onHaptic: { hapticCount += 1 }
                        )
                    }

                case .blePermissionNeeded(let ble):
                    QuzhiBlePermissionPaneView(
                        waterSession: ble.session,
                        reason: ble.reason,
                        controls: controls,
                        onSwitchBle: {
                            session.quzhiViewModel.onEvent(event: WaterSessionUiEventSwitchToBleFallback.shared)
                        },
                        onReconcile: {
                            session.quzhiViewModel.onEvent(event: WaterSessionUiEventReconcile.shared)
                        },
                        onHaptic: { hapticCount += 1 }
                    )

                case .settled(let settled):
                    QuzhiSettledPaneView(
                        waterSession: settled.session,
                        controls: controls,
                        onRecheckBill: {
                            hapticCount += 1
                            session.quzhiViewModel.onEvent(event: WaterSessionUiEventReconcile.shared)
                        },
                        onReuseDevice: { deviceId in
                            startDevice = deviceId
                        },
                        onDismissSettled: {
                            session.quzhiViewModel.onEvent(event: WaterSessionUiEventDismissSettled.shared)
                        }
                    )
                }
            } else {
                UjsLoadingSkeletonView()
            }
        }
        .sheet(isPresented: Binding(get: { startDevice != nil }, set: { if !$0 { startDevice = nil } })) {
            if let device = startDevice {
                QuzhiStartConfirmationSheet(device: device) {
                    guard startDevice == device, let state = uiState else { return }
                    startDevice = nil
                    switch onEnum(of: state) {
                    case .idle(let value) where value.devices.contains(where: { $0.deviceId == device }): break
                    case .settled(let value) where value.session.deviceId == device: break
                    default: return
                    }
                    hapticCount += 1
                    session.quzhiViewModel.onEvent(event: WaterSessionUiEventStart(deviceId: device))
                }
            }
        }
        .task {
            for await next in session.quzhiViewModel.state {
                guard !Task.isCancelled else { return }
                uiState = next
                if tab == .today, session.selectedTab == tab, session.requestedScanner == .water {
                    session.requestedScanner = nil
                    if case .idle = onEnum(of: next) { showQrScanner = true }
                }
                switch onEnum(of: next) {
                case .idle, .settled:
                    vendorOrderInput = ""
                    vendorOrderSessionId = nil
                    handledArchiveAlertOrderId = nil
                case .reconcilingUnsettled(let reconciling):
                    startDevice = nil
                    showQrScanner = false
                    if vendorOrderSessionId != reconciling.session.orderId || !reconciling.canBindOrder {
                        vendorOrderSessionId = reconciling.session.orderId
                        vendorOrderInput = ""
                    }
                    if !reconciling.archiveConfirmationRequested {
                        handledArchiveAlertOrderId = nil
                    }
                default:
                    startDevice = nil
                    showQrScanner = false
                    vendorOrderInput = ""
                    vendorOrderSessionId = nil
                    handledArchiveAlertOrderId = nil
                }
            }
        }
        .task {
            for await nextAccount in session.quzhiViewModel.accountState {
                accountState = nextAccount
                if case .signedIn = onEnum(of: nextAccount) {
                    showLoginSheet = false
                }
            }
        }
        .task {
            for await results in session.quzhiViewModel.bleScanResults {
                bleScanResults = results
            }
        }
        .sheet(isPresented: $showLoginSheet) {
            QuzhiLoginSheetView(
                accountState: accountState,
                onRequestSmsCode: { phone in
                    session.quzhiViewModel.onEvent(event: WaterSessionUiEventRequestSmsCode(phone: phone))
                },
                onLoginWithSms: { phone, smsCode in
                    session.quzhiViewModel.onEvent(event: WaterSessionUiEventLoginWithSms(phone: phone, smsCode: smsCode))
                },
                onLoginWithPassword: { phone, password in
                    session.quzhiViewModel.onEvent(event: WaterSessionUiEventLogin(phone: phone, password: password))
                }
            )
        }
        .fullScreenCover(isPresented: $showQrScanner) {
            UjsQrScannerSheetView(
                title: "扫描饮水机二维码",
                hint: "请对准趣智饮水机机身二维码（支持 KLCXKJ-Water 水控贴纸或设备链接）。"
            ) { rawContent in
                session.quzhiViewModel.onEvent(event: WaterSessionUiEventBindDeviceByQr(qrContent: rawContent))
            }
        }
        .alert(
            "确认已在趣智小程序核实？",
            isPresented: Binding(
                get: { archivePendingSession != nil },
                set: { presented in
                    guard !presented, let pending = archivePendingSession else { return }
                    let orderId = pending.session.orderId
                    Task { @MainActor in
                        guard handledArchiveAlertOrderId != orderId,
                              archivePendingSession?.session.orderId == orderId else { return }
                        handledArchiveAlertOrderId = orderId
                        session.quzhiViewModel.onEvent(
                            event: WaterSessionUiEventConfirmArchive(
                                orderId: orderId,
                                officialVerified: false
                            )
                        )
                    }
                }
            ),
            presenting: archivePendingSession
        ) { pending in
            Button("已官方核实并归档", role: .destructive) {
                handledArchiveAlertOrderId = pending.session.orderId
                hapticCount += 1
                session.quzhiViewModel.onEvent(
                    event: WaterSessionUiEventConfirmArchive(
                        orderId: pending.session.orderId,
                        officialVerified: true
                    )
                )
            }
            Button("取消", role: .cancel) {
                handledArchiveAlertOrderId = pending.session.orderId
                session.quzhiViewModel.onEvent(
                    event: WaterSessionUiEventConfirmArchive(
                        orderId: pending.session.orderId,
                        officialVerified: false
                    )
                )
            }
        } message: { _ in
            Text("请确认您已在趣智官方小程序确认本次用水已结束且无未结费用。确认后将立即联网重查；若查到对应账单将自动完成结算，否则归档本次本地记录并返回设备列表。")
        }
        .onDisappear {
            vendorOrderInput = ""
        }
        .sensoryFeedback(.impact(weight: .medium), trigger: hapticCount)
    }

    private var archivePendingSession: WaterSessionUiStateReconcilingUnsettled? {
        guard let uiState,
              case .reconcilingUnsettled(let reconciling) = onEnum(of: uiState),
              !reconciling.isAutoReconciling,
              reconciling.canArchive,
              reconciling.archiveConfirmationRequested else {
            return nil
        }
        return reconciling
    }

    private var isQuzhiSignedIn: Bool {
        guard let accountState else { return false }
        if case .signedIn = onEnum(of: accountState) {
            return true
        }
        return false
    }
}
