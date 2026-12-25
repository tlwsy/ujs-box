import SwiftUI
@preconcurrency import UJSBoxShared

enum BusDrawerDetent: CaseIterable {
    case collapsed
    case medium
    case expanded

    func height(in totalHeight: CGFloat) -> CGFloat {
        switch self {
        case .collapsed: return min(totalHeight * 0.60, max(UjsSpacing.xxxl * 6, totalHeight * 0.24))
        case .medium: return min(totalHeight * 0.78, max(UjsSpacing.xxxl * 8, totalHeight * 0.5))
        case .expanded: return totalHeight * 0.9
        }
    }

    func nextHigher() -> BusDrawerDetent {
        switch self {
        case .collapsed: return .medium
        case .medium: return .expanded
        case .expanded: return .expanded
        }
    }

    func nextLower() -> BusDrawerDetent {
        switch self {
        case .collapsed: return .collapsed
        case .medium: return .collapsed
        case .expanded: return .medium
        }
    }
}

struct BusDrawerSheet: View {
    @FocusState private var searching: Bool
    let uiState: BusUiState?
    @Binding var detent: BusDrawerDetent
    @Binding var searchText: String
    let drawerHeight: CGFloat
    let reduceMotion: Bool
    let trackedBusLineId: String?
    let liveActivityNotice: String?
    let alertArmedLineId: String?
    let onRefresh: () -> Void
    let onClearSearch: () -> Void
    let onToggleSelectLine: (String?) -> Void
    let onSelectBoardingStop: (String?) -> Void
    let onFocusVehicle: (String) -> Void
    let onToggleArrivalAlert: (String) -> Void
    let onLocate: () -> Void
    let onToggleLiveActivity: (BusLineSummary, String?) -> Void
    let onLoadSample: () -> Void

    var body: some View {
        VStack(spacing: UjsSpacing.sm) {
            VStack(spacing: UjsSpacing.xs) {
                Capsule()
                    .fill(Color.secondary.opacity(0.4))
                    .frame(width: UjsSpacing.xxxl, height: UjsSpacing.xs)
                    .padding(.top, UjsSpacing.sm)

                HStack(spacing: UjsSpacing.sm) {
                    if let uiState, case .content(let content) = onEnum(of: uiState), !content.boardingStops.isEmpty {
                        Menu {
                            Button(content.nearby.automatic ? "关闭自动选站，仅看车辆位置" : "仅看车辆位置") {
                                onSelectBoardingStop(nil)
                            }
                            ForEach(content.boardingStops, id: \.self) { name in
                                Button { onSelectBoardingStop(name) } label: {
                                    if name == content.boardingStop { Label(name, systemImage: "checkmark") }
                                    else { Text(name) }
                                }
                            }
                        } label: {
                            Label(content.boardingStop ?? "选择候车站", systemImage: "mappin.and.ellipse")
                                .font(.headline).lineLimit(2)
                                .frame(minHeight: UjsTouchTarget.minimum)
                        }
                        .accessibilityHint("选择本站或仅查看车辆位置")
                        Spacer(minLength: 0)
                        Button(action: onLocate) {
                            let title = content.nearby.automatic ? "重新定位" : "自动选站"
                            ViewThatFits(in: .horizontal) {
                                Label(title, systemImage: "location.fill").fixedSize()
                                Image(systemName: "location.fill").accessibilityLabel(title)
                            }
                            .font(.subheadline)
                            .frame(minWidth: UjsTouchTarget.minimum, minHeight: UjsTouchTarget.minimum)
                        }
                        .disabled(content.nearby.request != nil)
                    } else {
                        Text("校内公交").font(.headline)
                        Spacer()
                    }
                    Button { changeHeight(detent == .expanded ? .collapsed : detent.nextHigher()) } label: {
                        Image(systemName: detent == .expanded ? "chevron.down" : "chevron.up")
                            .frame(minWidth: UjsTouchTarget.minimum, minHeight: UjsTouchTarget.minimum)
                    }
                    .accessibilityLabel(detent == .expanded ? "收起公交面板" : "展开公交面板")
                    .accessibilityAdjustableAction { direction in
                        switch direction {
                        case .increment: changeHeight(detent.nextHigher())
                        case .decrement: changeHeight(detent.nextLower())
                        @unknown default: break
                        }
                    }
                }
                .padding(.horizontal, UjsSpacing.lg)
            }
            .contentShape(Rectangle())
            .gesture(
                DragGesture(minimumDistance: UjsSpacing.xl)
                    .onEnded { value in
                        let vertical = value.translation.height
                        guard abs(vertical) > UjsSpacing.xxxl else { return }
                        changeHeight(vertical < 0 ? detent.nextHigher() : detent.nextLower())
                    }
            )

            Group {
                if let current = uiState {
                    switch onEnum(of: current) {
                    case .loading:
                        UjsLoadingSkeletonView(count: 2)
                    case .empty:
                        VStack(spacing: UjsSpacing.md) {
                            UjsEmptyStateView(
                                systemImage: "bus",
                                title: "暂无校内公交数据",
                                description: "仅展示江苏大学校内专线（博学线、求是线、明德线），可刷新加载校内线路目录。",
                                actionTitle: "刷新校内公交",
                                onAction: onRefresh
                            )
                            #if DEBUG
                            Button(action: onLoadSample) {
                                Text("加载校内示例线路")
                                    .frame(minHeight: UjsTouchTarget.minimum)
                            }
                            .buttonStyle(.bordered)
                            .buttonBorderShape(.capsule)
                            #endif
                        }
                    case .error(let err):
                        ScrollView { UjsErrorStateView(error: err.error, onRetry: onRefresh) }
                    case .maintenance(let m):
                        ScrollView { UjsMaintenanceStateView(notice: m.notice) }
                    case .content(let content):
                        ScrollView {
                            VStack(spacing: UjsSpacing.sm) {
                                if let liveActivityNotice {
                                    Text(liveActivityNotice).font(.footnote)
                                        .foregroundStyle(UjsSemanticColors.warningTint)
                                        .padding(.horizontal, UjsSpacing.lg)
                                }
                                if detent == .collapsed, let line = content.mapLines.first {
                                    compactLine(line, content: content)
                                    collapsedNotices(content)
                                }
                                drawerControls(content)
                                if detent != .collapsed || content.lines.isEmpty { lineList(content) }
                                if !content.isCustomCatalog, !content.mapGeometry.paths.isEmpty {
                                    Text("线路路网 © OpenStreetMap · ODbL").font(.caption).foregroundStyle(.secondary)
                                }
                            }
                        }
                        .scrollDismissesKeyboard(.interactively)
                    }
                } else {
                    UjsLoadingSkeletonView(count: 2)
                }
            }
            .frame(maxWidth: .infinity, maxHeight: .infinity)
        }
        .frame(height: drawerHeight)
        .frame(maxWidth: .infinity)
        .background(
            UjsSemanticColors.surfaceSecondary,
            in: RoundedRectangle(cornerRadius: UjsRadius.sheet, style: .continuous)
        )
        .padding(.horizontal, UjsSpacing.sm)
        .padding(.bottom, UjsSpacing.sm)
    }

    private func changeHeight(_ target: BusDrawerDetent) {
        if target == .collapsed { searching = false }
        withAnimation(reduceMotion ? nil : .snappy) { detent = target }
    }

    private func compactLine(_ line: BusLineSummary, content: BusUiStateContent) -> some View {
        Button {
            if content.selectedLineId != line.lineId { onToggleSelectLine(line.lineId) }
            changeHeight(.medium)
        } label: {
            BusLineHeader(line: line, cached: content.isOfflineCached, expanded: false)
                .frame(minHeight: UjsTouchTarget.minimum).contentShape(Rectangle())
        }
        .buttonStyle(.plain)
        .padding(.horizontal, UjsSpacing.lg)
    }

    private func collapsedNotices(_ content: BusUiStateContent) -> some View {
        ForEach(content.mapLines, id: \.lineId) { line in
            if let notice = line.positionNotice {
                Text("\(line.lineNumber) · \(notice)")
                    .font(.footnote)
                    .monospacedDigit()
                    .frame(maxWidth: .infinity, alignment: .leading)
                    .padding(.horizontal, UjsSpacing.lg)
            }
        }
    }

    @ViewBuilder
    private func drawerControls(_ content: BusUiStateContent) -> some View {
        if let notice = content.nearby.notice {
            Text(notice)
                .font(.footnote)
                .monospacedDigit()
                .foregroundStyle(.secondary)
                .frame(maxWidth: .infinity, alignment: .leading)
                .padding(.horizontal, UjsSpacing.lg)
        }
        HStack(spacing: UjsSpacing.sm) {
            Image(systemName: "magnifyingglass")
                .foregroundStyle(.secondary)
            TextField("搜索线路或校内站点", text: $searchText)
                .focused($searching)
                .onChange(of: searching) { _, focused in
                    if focused { changeHeight(.expanded) }
                }
                .textInputAutocapitalization(.never)
                .autocorrectionDisabled()
            if !searchText.isEmpty {
                Button(action: onClearSearch) {
                    Image(systemName: "xmark")
                        .frame(minWidth: UjsTouchTarget.minimum, minHeight: UjsTouchTarget.minimum)
                }
                .accessibilityLabel("清空搜索")
            }
        }
        .padding(.horizontal, UjsSpacing.md)
        .frame(minHeight: UjsTouchTarget.minimum)
        .background(
            UjsSemanticColors.surfaceTertiary,
            in: RoundedRectangle(cornerRadius: UjsRadius.card, style: .continuous)
        )
        .padding(.horizontal, UjsSpacing.lg)

        if content.isCustomCatalog || content.isOfflineCached || !(content.inlineNotice ?? "").isEmpty {
            HStack(spacing: UjsSpacing.sm) {
                if content.isCustomCatalog {
                    Text("自定义标注")
                        .font(.caption.weight(.semibold))
                        .foregroundStyle(.tint)
                }
                if content.isOfflineCached {
                    Text("历史缓存")
                        .font(.caption.weight(.semibold))
                        .foregroundStyle(UjsSemanticColors.warningTint)
                }
                Text(content.inlineNotice.flatMap { $0.isEmpty ? nil : $0 } ?? "正在显示江苏大学校内公交线路。")
                    .font(.footnote)
                    .foregroundStyle(.secondary)
                Spacer()
            }
            .padding(.horizontal, UjsSpacing.lg)
        }
    }

    @ViewBuilder
    private func lineList(_ content: BusUiStateContent) -> some View {
        if content.lines.isEmpty {
            UjsEmptyStateView(
                systemImage: "bus",
                title: content.query.isEmpty ? "暂无可用校内线路" : "未找到匹配「\(content.query)」的校内线路",
                description: "可尝试搜索博学线、求是线、明德线或“六食堂”“图书馆”“三山楼”。",
                actionTitle: content.query.isEmpty ? "刷新" : "清空搜索",
                onAction: content.query.isEmpty ? onRefresh : onClearSearch
            )
        } else {
            LazyVStack(spacing: UjsSpacing.md) {
                ForEach(content.lines, id: \.lineId) { line in
                    let isExpanded = content.selectedLineId == line.lineId
                    BusLineRowCard(
                        line: line,
                        isExpanded: isExpanded,
                        cached: content.isOfflineCached,
                        boardingStop: content.boardingStop,
                        isTrackedOnLiveActivity: trackedBusLineId == line.lineId,
                        isAlertArmed: alertArmedLineId == line.lineId,
                        onTap: {
                            onToggleSelectLine(isExpanded ? nil : line.lineId)
                        },
                        onFocusVehicle: onFocusVehicle,
                        onSelectStop: { stopName in
                            if content.boardingStops.contains(stopName) {
                                onSelectBoardingStop(stopName)
                            }
                        },
                        onToggleArrivalAlert: {
                            onToggleArrivalAlert(line.lineId)
                        },
                        onToggleLiveActivity: {
                            onToggleLiveActivity(line, content.boardingStop)
                        }
                    )
                }
            }
            .padding(.horizontal, UjsSpacing.lg)
            .padding(.bottom, UjsSpacing.lg)
        }
    }
}
