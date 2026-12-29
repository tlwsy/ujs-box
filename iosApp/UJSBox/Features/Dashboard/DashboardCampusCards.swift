import SwiftUI
@preconcurrency import UJSBoxShared

struct DashboardMetricCard: View {
    @Environment(UjsSession.self) private var session
    @Environment(DashboardSnapshot.self) private var dashboard
    let route: UjsSession.ServiceRoute
    let title: String
    var density: DashboardCardDensity = .detailed
    let onLogin: () -> Void

    private var isMail: Bool { route == .mail }
    private var load: DashboardSnapshot.Load { isMail ? dashboard.mailLoad : dashboard.volunteerLoad }

    var body: some View {
        VStack(alignment: .leading, spacing: UjsSpacing.sm) {
            NavigationLink(value: route) {
                VStack(alignment: .leading, spacing: UjsSpacing.sm) {
                    Label(title, systemImage: isMail ? "envelope" : "heart")
                        .font(.subheadline.weight(.semibold)).foregroundStyle(.tint)
                    if isMail, let mail = dashboard.mail {
                        mailSummary(mail)
                    } else if !isMail, let volunteer = dashboard.volunteer, let summary = volunteer.summary {
                        volunteerSummary(summary, latest: volunteer.latestActivity)
                    } else if load.busy {
                        UjsLoadingSkeletonView(count: 1)
                    } else if load.error == nil && !dashboard.offline {
                        Label(isMail ? "暂无邮件" : "暂无志愿记录", systemImage: "tray")
                    }
                    if load.refreshing { Text("更新中…").font(.caption).foregroundStyle(.secondary) }
                }
                .frame(maxWidth: .infinity, minHeight: UjsTouchTarget.minimum, alignment: .leading)
                .contentShape(Rectangle())
            }
            .buttonStyle(.plain)
            if let error = load.error, !dashboard.offline {
                DashboardIssue(error: error, onLogin: onLogin) { ignore in
                    if !isMail {
                        session.volunteerViewModel.refresh(ignore: ignore)
                    } else if ignore {
                        session.mailViewModel.retryHeadlineIgnoringVpn()
                    } else {
                        session.mailViewModel.refreshHeadline()
                    }
                }
            } else if dashboard.offline && (isMail ? dashboard.mail == nil : dashboard.volunteer?.summary == nil) {
                Text("暂无离线缓存").font(.footnote).foregroundStyle(.secondary)
            }
        }
        .monospacedDigit()
        .privacySensitive()
        .dashboardCard()
    }

    @ViewBuilder private func mailSummary(_ mail: MailHeadlineSnapshot) -> some View {
        metric(String(mail.totalUnread), unit: "封未读")
        if density == .detailed {
            if mail.latestMessages.isEmpty {
                Text("暂无近期邮件").font(.footnote).foregroundStyle(.secondary)
            } else {
                ForEach(mail.latestMessages.prefix(2), id: \.mailId) { message in
                    VStack(alignment: .leading, spacing: UjsSpacing.xs) {
                        Text(message.senderName.isEmpty ? "未署名" : message.senderName)
                            .font(.footnote.weight(.medium)).lineLimit(1)
                        Text(message.subject.isEmpty ? "无主题" : message.subject)
                            .font(.caption).foregroundStyle(.secondary).lineLimit(1)
                    }
                }
            }
        }
        if mail.fromCache || dashboard.offline { cacheNotice }
    }

    @ViewBuilder private func volunteerSummary(_ summary: VolunteerSummary, latest: VolunteerActivity?) -> some View {
        metric(summary.totalHours, unit: "小时")
        ProgressView(value: min(max(summary.progress, 0), 1))
            .accessibilityLabel("志愿目标进度")
            .accessibilityValue(Double(summary.progress).formatted(.percent.precision(.fractionLength(0))))
        Text("目标 \(summary.goalHours) 小时 · \(summary.activityCount) 项")
            .font(.footnote).foregroundStyle(.secondary)
        if density == .detailed {
            if let latest {
                Text(latest.title).font(.footnote).lineLimit(2)
            } else if summary.activityCount == 0 {
                Text("暂无志愿记录").font(.footnote).foregroundStyle(.secondary)
            }
            if summary.unparsedCount > 0 {
                Text("\(summary.unparsedCount) 项时长待核对").font(.caption).foregroundStyle(UjsSemanticColors.warningTint)
            }
        }
        if summary.fromCache { cacheNotice }
    }

    private func metric(_ value: String, unit: String) -> some View {
        HStack(alignment: .firstTextBaseline, spacing: UjsSpacing.xs) {
            Text(value).font(.title.bold())
            Text(unit).font(.footnote)
        }
    }

    private var cacheNotice: some View {
        Label("离线缓存", systemImage: "clock").font(.caption).foregroundStyle(.secondary)
    }
}

struct DashboardIssue: View {
    let error: DomainError
    let onLogin: () -> Void
    let retry: (Bool) -> Void

    var body: some View {
        VStack(alignment: .leading, spacing: UjsSpacing.xs) {
            switch onEnum(of: error) {
            case .authExpired(let auth):
                Text(auth.userMessage.isEmpty ? "校内登录已过期，可能在其他设备或网页登录后下线，本地数据未丢失。" : auth.userMessage)
                Button(action: onLogin) { action("重新登录") }
            case .vpnConflict(let conflict):
                Text("校内服务暂不可达，请检查 VPN 或代理。")
                Button { retry(false) } label: { action("重试") }
                if conflict.canIgnore {
                    Button { retry(true) } label: { action("忽略并继续尝试") }
                }
            default:
                Text(domainErrorMessage(error))
                Button { retry(false) } label: { action("重试") }
            }
        }
        .font(.footnote)
        .foregroundStyle(.secondary)
        .buttonStyle(.borderless)
    }

    private func action(_ text: String) -> some View {
        Text(text).foregroundStyle(.tint)
            .frame(minWidth: UjsTouchTarget.minimum, minHeight: UjsTouchTarget.minimum)
    }
}

struct DashboardCourseCard: View {
    @Environment(UjsSession.self) private var session
    @Environment(DashboardSnapshot.self) private var dashboard
    var density: DashboardCardDensity = .compact
    let onLogin: () -> Void

    var body: some View {
        VStack(alignment: .leading, spacing: UjsSpacing.sm) {
            if let state = dashboard.academic {
                switch onEnum(of: state) {
                case .loading: UjsLoadingSkeletonView(count: 1)
                case .empty:
                    Button { session.open(.academic) } label: {
                        Label("暂无课表 · 前往教务", systemImage: "calendar")
                            .frame(minHeight: UjsTouchTarget.minimum)
                    }
                case .error(let value):
                    Label("今日课程", systemImage: "calendar").font(.headline)
                    DashboardIssue(error: value.error, onLogin: onLogin) { _ in
                        session.academicViewModel.onEvent(event: AcademicUiEventRefresh.shared)
                    }
                case .vpnConflict(let value):
                    UjsVpnConflictStateView(error: value.error, onRetry: {
                        session.academicViewModel.onEvent(event: AcademicUiEventRetryAfterVpnConflict.shared)
                    }, onIgnoreAndContinue: {
                        session.academicViewModel.onEvent(event: AcademicUiEventIgnoreVpnConflictAndRetry.shared)
                    })
                case .content(let content):
                    Button {
                        session.open(.academic)
                        session.academicViewModel.onEvent(event: AcademicUiEventJumpToToday.shared)
                    } label: {
                        course(content)
                    }
                    .buttonStyle(.plain)
                    if let snapshot = dashboard.examSnapshot,
                       let nextExam = ExamCountdownPresenter.shared.nextExam(
                           snapshot: snapshot,
                           nowEpochSeconds: Int64(Date().timeIntervalSince1970)
                       ),
                       !(content.todaySummary?.isExam == true &&
                         content.todaySummary?.phase != .noClassToday &&
                         content.todaySummary?.phase != .finished) {
                        Divider()
                        Button {
                            session.open(.academic)
                            session.academicViewModel.onEvent(event: AcademicUiEventSelectTab(tab: .exams))
                        } label: {
                            HStack(spacing: UjsSpacing.sm) {
                                VStack(alignment: .leading, spacing: UjsSpacing.xs) {
                                    Text("下一场考试 · \(nextExam.countdownText)")
                                        .font(.caption)
                                        .monospacedDigit()
                                        .foregroundStyle(.secondary)
                                    let examMeta = [
                                        nextExam.exam.courseName.isEmpty ? nil : nextExam.exam.courseName,
                                        nextExam.exam.location.isEmpty ? nil : nextExam.exam.location,
                                    ].compactMap { $0 }.joined(separator: " · ")
                                    Text(examMeta)
                                        .font(.subheadline.weight(.medium))
                                        .lineLimit(1)
                                }
                                Spacer(minLength: 0)
                                Image(systemName: "chevron.forward")
                                    .font(.caption)
                                    .foregroundStyle(.secondary)
                            }
                            .frame(minHeight: UjsTouchTarget.minimum)
                            .contentShape(Rectangle())
                        }
                        .buttonStyle(.plain)
                    }
                    if content.needsReauth {
                        Button(action: onLogin) { Text("重新登录").frame(minHeight: UjsTouchTarget.minimum) }
                    }
                }
            } else {
                UjsLoadingSkeletonView(count: 1)
            }
        }
        .monospacedDigit()
        .privacySensitive()
        .dashboardCard()
    }

    private func course(_ content: AcademicUiStateContent) -> some View {
        VStack(alignment: .leading, spacing: UjsSpacing.sm) {
            HStack {
                Label("今日课程", systemImage: "calendar").font(.headline).foregroundStyle(.tint)
                Spacer()
                if let week = content.currentRealWeek { Text("第 \(week.intValue) 周").font(.subheadline) }
                Image(systemName: "chevron.forward").font(.caption).foregroundStyle(.secondary)
            }
            if let summary = content.todaySummary {
                if summary.phase == .finished {
                    Text("今日 \(summary.totalCountToday) 项日程已结束").font(.title3.bold())
                } else if let item = summary.course, summary.phase != .noClassToday {
                    Text(summary.displayTitle.isEmpty ? item.title : summary.displayTitle).font(.title2.bold())
                    if let slot = summary.clockSlot {
                        Text("\(slot.startText) – \(slot.endText)  \(item.room)").font(.subheadline)
                    } else if !item.room.isEmpty {
                        Text(item.room).font(.subheadline)
                    }
                    if let window = summary.liveWindow {
                        let ongoing = summary.phase == .ongoing
                        let end = Date(timeIntervalSince1970: TimeInterval(ongoing ? window.endEpochSeconds : window.startEpochSeconds))
                        TimelineView(.everyMinute) { context in
                            let minutes = max(0, Int(ceil(end.timeIntervalSince(context.date) / 60)))
                            Text(ongoing ? "进行中 · 还有 \(minutes) 分钟结束" : "下一项 · \(minutes) 分钟后开始")
                                .font(.subheadline.weight(.medium)).foregroundStyle(.tint)
                        }
                        .task(id: end) {
                            let delay = end.timeIntervalSinceNow
                            if delay > 0 {
                                do { try await Task.sleep(for: .seconds(delay)) } catch { return }
                            }
                            guard !Task.isCancelled else { return }
                            session.academicViewModel.onEvent(event: AcademicUiEventRefreshTimeOutputs.shared)
                        }
                    }
                } else {
                    Label("今天没有课程", systemImage: "sun.max").font(.title3)
                }
                if density == .detailed && !summary.todayItems.isEmpty {
                    Divider()
                    VStack(alignment: .leading, spacing: UjsSpacing.sm) {
                        Text("今日共 \(summary.todayItems.count) 项安排")
                            .font(.caption)
                            .foregroundStyle(.secondary)
                        ForEach(Array(summary.todayItems.enumerated()), id: \.offset) { _, item in
                            let isFocused = summary.renderedItem == item
                            HStack(alignment: .firstTextBaseline, spacing: UjsSpacing.sm) {
                                Text(item.clockSlot.map { "\($0.startText)–\($0.endText)" } ?? "全天")
                                    .font(.caption.weight(isFocused ? .semibold : .regular))
                                    .foregroundStyle(isFocused ? Color.accentColor : Color.secondary)
                                    .monospacedDigit()
                                VStack(alignment: .leading, spacing: UjsSpacing.xs) {
                                    let title = item.displayTitle.isEmpty ? item.course.title : item.displayTitle
                                    Text(item.kind == .exam ? "考试 · \(title)" : title)
                                        .font(isFocused ? .subheadline.weight(.medium) : .footnote)
                                        .foregroundStyle(isFocused ? .primary : .secondary)
                                        .lineLimit(1)
                                    let meta = [
                                        item.course.room.isEmpty ? nil : item.course.room,
                                        item.staggerBadge,
                                    ].compactMap { $0 }.joined(separator: " · ")
                                    if !meta.isEmpty {
                                        Text(meta)
                                            .font(.caption2)
                                            .foregroundStyle(.secondary)
                                            .lineLimit(1)
                                    }
                                }
                                Spacer(minLength: 0)
                            }
                        }
                    }
                }
            } else {
                Text("暂无今日日程").foregroundStyle(.secondary)
            }
            if content.isRefreshing { Text("正在同步课表…").font(.caption) }
            else if content.isOfflineCached {
                let synced = ujsFormatCacheFreshness(content.cachedAtEpochMillis?.int64Value)
                let label = ["离线课表", synced].compactMap { $0 }.joined(separator: " · ")
                Text(label).font(.caption).monospacedDigit().foregroundStyle(.secondary)
            }
            if let notice = content.inlineNotice, !notice.isEmpty {
                Text(notice).font(.footnote).foregroundStyle(.secondary)
            }
        }
        .frame(maxWidth: .infinity, minHeight: UjsTouchTarget.minimum, alignment: .leading)
        .contentShape(Rectangle())
    }
}

struct DashboardStudyCard: View {
    @Environment(UjsSession.self) private var session
    @Environment(DashboardSnapshot.self) private var dashboard
    @Environment(\.scenePhase) private var scenePhase
    var density: DashboardCardDensity = .detailed
    let onLogin: () -> Void

    private var periodSuffix: String {
        guard dashboard.hasCampusAccess,
              let summary = dashboard.studyHeadline?.periodSummary,
              !summary.isEmpty else { return "" }
        return " · \(summary)"
    }

    var body: some View {
        VStack(alignment: .leading, spacing: UjsSpacing.sm) {
            NavigationLink(value: UjsSession.ServiceRoute.study) {
                HStack {
                    Label("去哪自习\(periodSuffix)", systemImage: "studentdesk")
                        .font(.headline)
                        .foregroundStyle(.tint)
                    Spacer()
                    Image(systemName: "chevron.forward")
                        .font(.caption)
                        .foregroundStyle(.secondary)
                }
                .frame(minHeight: UjsTouchTarget.minimum)
                .contentShape(Rectangle())
            }
            .buttonStyle(.plain)

            if dashboard.hasCampusAccess {
                if let state = dashboard.study {
                    switch onEnum(of: state) {
                    case .loading:
                        UjsLoadingSkeletonView(count: 1)
                    case .empty(let value):
                        Text(value.title).font(.subheadline.weight(.medium))
                        if density == .detailed {
                            if let rec = value.recommendation, !rec.suggestedPeriods.isEmpty {
                                Text(rec.title)
                                    .font(.footnote.weight(.medium))
                                    .foregroundStyle(.tint)
                            }
                            Text(value.message).font(.footnote).foregroundStyle(.secondary)
                        }
                        let emptyCaption = emptyMetaCaption(value)
                        if !emptyCaption.isEmpty {
                            Text(emptyCaption)
                                .font(.caption)
                                .foregroundStyle(.secondary)
                        }
                    case .error(let value):
                        DashboardIssue(error: value.error, onLogin: onLogin) { _ in
                            session.emptyClassroomViewModel.onEvent(event: EmptyClassroomUiEventRetry.shared)
                        }
                    case .vpnConflict(let value):
                        DashboardIssue(error: value.error, onLogin: onLogin) { ignore in
                            session.emptyClassroomViewModel.onEvent(
                                event: ignore
                                    ? EmptyClassroomUiEventIgnoreVpnConflictAndRetry.shared
                                    : EmptyClassroomUiEventRetryAfterVpnConflict.shared
                            )
                        }
                    case .content(let value):
                        NavigationLink(value: UjsSession.ServiceRoute.study) {
                            VStack(alignment: .leading, spacing: UjsSpacing.xs) {
                                let count = dashboard.studyHeadline?.availableCount?.intValue ?? Int(value.totalMatchedCount)
                                Text("\(count) 间空闲教室")
                                    .font(.title2.bold())
                                if density == .detailed {
                                    if let recHint = dashboard.studyHeadline?.recommendationHint, !recHint.isEmpty {
                                        Text(recHint)
                                            .font(.subheadline)
                                            .foregroundStyle(.tint)
                                    } else if let hint = dashboard.studyHeadline?.topBuildingHint, !hint.isEmpty {
                                        Text(hint)
                                            .font(.subheadline)
                                    }
                                }
                                Text(metaCaption(value))
                                    .font(.caption)
                                    .foregroundStyle(.secondary)
                            }
                            .frame(maxWidth: .infinity, alignment: .leading)
                            .contentShape(Rectangle())
                        }
                        .buttonStyle(.plain)
                    }
                } else {
                    UjsLoadingSkeletonView(count: 1)
                }
            } else {
                Text("登录校内账号后可查询各教学楼空闲教室。")
                    .font(.footnote)
                    .foregroundStyle(.secondary)
            }
        }
        .monospacedDigit()
        .privacySensitive()
        .dashboardCard()
        .task(id: dashboard.activeScope) {
            guard dashboard.hasCampusAccess else { return }
            session.emptyClassroomViewModel.onEvent(event: EmptyClassroomUiEventLoadInitial.shared)
            syncStudyDateIfStale()
        }
        .onChange(of: scenePhase) { _, phase in
            if phase == .active { syncStudyDateIfStale() }
        }
    }

    private func syncStudyDateIfStale() {
        guard dashboard.connected, let state = dashboard.study else { return }
        let filter: EmptyClassroomFilterState? = {
            switch onEnum(of: state) {
            case .content(let value): return value.filter
            case .empty(let value): return value.filter
            default: return nil
            }
        }()
        guard let filter else { return }
        let todayIso = StudyDateFormatting.todayIso()
        if filter.selectedDateIso < todayIso {
            session.emptyClassroomViewModel.onEvent(event: EmptyClassroomUiEventSelectQuickDay(dayOffset: 0))
        } else if filter.selectedDateIso == todayIso && filter.activePresetId == "now" {
            session.emptyClassroomViewModel.onEvent(event: EmptyClassroomUiEventSelectPreset(presetId: "now"))
        }
    }

    private func emptyMetaCaption(_ value: EmptyClassroomUiStateEmpty) -> String {
        let parts: [String] = [
            StudyDateFormatting.relativeDateLabel(value.filter.selectedDateIso),
            density == .detailed ? StudyDateFormatting.updatedClock(value.updatedAtEpochMillis).map { "更新于 \($0)" } : nil,
            value.fromCache ? "离线缓存" : nil
        ].compactMap { $0 }
        return parts.joined(separator: " · ")
    }

    private func metaCaption(_ value: EmptyClassroomUiStateContent) -> String {
        let dateLabel = StudyDateFormatting.relativeDateLabel(value.filter.selectedDateIso)
        let parts: [String] = [
            dateLabel,
            density == .detailed ? StudyDateFormatting.updatedClock(value.updatedAtEpochMillis).map { "更新于 \($0)" } : nil,
            value.fromCache ? "离线缓存" : nil,
            value.isRefreshing ? "正在更新" : nil
        ].compactMap { $0 }
        return parts.joined(separator: " · ")
    }
}

struct DashboardCardOverview: View {
    @Environment(UjsSession.self) private var session
    @Environment(DashboardSnapshot.self) private var dashboard
    var density: DashboardCardDensity = .detailed
    let onLogin: () -> Void

    var body: some View {
        let isWarning = dashboard.card?.available == true &&
            (dashboard.card?.isLowBalance == true || dashboard.card?.isLowElectricity == true)
        VStack(alignment: .leading, spacing: UjsSpacing.sm) {
            NavigationLink(value: UjsSession.ServiceRoute.card) {
                VStack(alignment: .leading, spacing: UjsSpacing.sm) {
                    HStack {
                        Label("校园卡", systemImage: "creditcard")
                            .font(.headline)
                            .foregroundStyle(isWarning ? UjsSemanticColors.warningTint : Color.accentColor)
                        Spacer()
                        Image(systemName: "chevron.forward")
                            .font(.caption)
                            .foregroundStyle(.secondary)
                    }
                    if let headline = dashboard.card, headline.available {
                        let lastSyncedMillis: Int64? = {
                            if let state = dashboard.cardState, case .content(let value) = onEnum(of: state) {
                                return value.lastSyncedEpochMillis?.int64Value
                            }
                            return nil
                        }()
                        Text(headline.balanceFen.map { "¥ \(cardFormatYuan($0.int64Value))" } ?? "—")
                            .font(.title2.bold())
                            .monospacedDigit()
                            .privacySensitive()
                        let cacheTag: String? = headline.fromCache
                            ? ["离线缓存", ujsFormatCacheFreshness(lastSyncedMillis)].compactMap { $0 }.joined(separator: " · ")
                            : nil
                        let details = [
                            headline.isLowBalance ? "余额偏低" : nil,
                            (density == .detailed || headline.isLowElectricity)
                                ? headline.remainingKwh.map { kwh in
                                    let dorm = headline.boundDormTitle?.components(separatedBy: " · ").last ?? "宿舍电费"
                                    return "\(dorm) \(cardFormatKwh(kwh.doubleValue)) kWh" + (headline.isLowElectricity ? " · 偏低" : "")
                                }
                                : nil,
                            cacheTag
                        ].compactMap { $0 }.joined(separator: " · ")
                        if !details.isEmpty {
                            Text(details)
                                .font(.footnote)
                                .monospacedDigit()
                                .foregroundStyle(isWarning ? UjsSemanticColors.warningTint : .secondary)
                        }
                    } else if let state = dashboard.cardState {
                        switch onEnum(of: state) {
                        case .loading:
                            UjsLoadingSkeletonView(count: 1)
                        case .cardAuthRequired:
                            Text("点击进入授权连接校园一卡通")
                                .font(.footnote)
                                .foregroundStyle(.secondary)
                        case .empty(let empty):
                            Text(empty.message.isEmpty ? "当前账号下暂无可用校园卡" : empty.message)
                                .font(.footnote)
                                .foregroundStyle(.secondary)
                        default:
                            Text("点击查看付款码、账单与宿舍电费")
                                .font(.footnote)
                                .foregroundStyle(.secondary)
                        }
                    } else {
                        Text("点击查看付款码、账单与宿舍电费")
                            .font(.footnote)
                            .foregroundStyle(.secondary)
                    }
                }
                .frame(maxWidth: .infinity, minHeight: UjsTouchTarget.minimum, alignment: .leading)
                .contentShape(Rectangle())
            }
            .buttonStyle(.plain)

            if dashboard.card?.available == true {
                Button {
                    session.openCardPaymentCode()
                } label: {
                    Label("付款码", systemImage: "qrcode")
                        .frame(minHeight: UjsTouchTarget.minimum)
                }
                .ujsGlassButton(prominent: false)
            }

            if let state = dashboard.cardState {
                switch onEnum(of: state) {
                case .error(let err):
                    DashboardIssue(error: err.error, onLogin: onLogin) { _ in
                        session.cardViewModel.onEvent(event: CardUiEventRefresh.shared)
                    }
                case .vpnConflict(let conflict):
                    DashboardIssue(error: conflict.error, onLogin: onLogin) { ignore in
                        session.cardViewModel.onEvent(
                            event: ignore
                                ? CardUiEventIgnoreVpnConflictAndRetry.shared
                                : CardUiEventRetryAfterVpnConflict.shared
                        )
                    }
                default:
                    EmptyView()
                }
            }
        }
        .monospacedDigit()
        .privacySensitive()
        .dashboardCard()
    }
}
