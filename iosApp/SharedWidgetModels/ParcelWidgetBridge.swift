import Foundation

/// Wire-compatible DTOs matching KMP `ParcelWidgetSnapshot` JSON v1.
/// Compiled into both `UJSBox` and `UJSBoxWidgets` without linking `UJSBoxShared`.
/// Never contains cookies, tokens, dynamic identity code values, or raw SMS text.
struct ParcelWidgetItemDTO: Codable, Hashable, Sendable, Identifiable {
    let id: String
    let pickupCode: String
    let stationName: String
    let courier: String
    let shelfOrLocker: String
    let arrivedAtEpochMillis: Int64
    let isInTransit: Bool
    let transitStatusLabel: String
}

struct ParcelWidgetSnapshotDTO: Codable, Hashable, Sendable {
    let schemaVersion: Int
    let generatedAtEpochMillis: Int64
    let pendingCount: Int
    let inTransitCount: Int
    let soonCount: Int
    let overdueCount: Int
    let isMaintenance: Bool
    let pendingItems: [ParcelWidgetItemDTO]
    let inTransitItems: [ParcelWidgetItemDTO]
}

enum ParcelWidgetItemUrgency: Sendable, Equatable {
    case normal
    case soon
    case overdue
}

struct ParcelWidgetResolvedItem: Sendable, Equatable, Identifiable {
    let item: ParcelWidgetItemDTO
    let urgency: ParcelWidgetItemUrgency
    var id: String { item.id }
}

struct ParcelWidgetResolution: Sendable, Equatable {
    let isMaintenance: Bool
    let pendingCount: Int
    let inTransitCount: Int
    let soonCount: Int
    let overdueCount: Int
    let pendingItems: [ParcelWidgetResolvedItem]
    let inTransitItems: [ParcelWidgetItemDTO]
}

/// SideStore/AltStore-aware shared container bridge for non-secret parcel widget snapshots.
enum ParcelWidgetBridge {
    static let pickupWidgetKind = "UJSBoxParcelPickupWidget"

    private static let snapshotFileName = "ujsbox_parcel_widget_v1.json"
    private static let soonMillis: Int64 = 48 * 3_600_000
    private static let overdueMillis: Int64 = 72 * 3_600_000

    private static func snapshotFileURL(in baseDirectory: URL) -> URL {
        baseDirectory
            .appendingPathComponent("Library", isDirectory: true)
            .appendingPathComponent("Caches", isDirectory: true)
            .appendingPathComponent(snapshotFileName, isDirectory: false)
    }

    #if !UJSBOX_WIDGET_EXTENSION
    private static func hostAppFallbackURL() -> URL? {
        FileManager.default.urls(for: .cachesDirectory, in: .userDomainMask).first?
            .appendingPathComponent(snapshotFileName, isDirectory: false)
    }
    #endif

    @discardableResult
    static func saveSnapshotJson(_ rawJson: String) -> Bool {
        guard let data = rawJson.data(using: .utf8),
              decodeSnapshot(from: data) != nil else {
            return false
        }
        var changed = false
        if let containerUrl = TimetableWidgetBridge.resolveContainer().url {
            let fileUrl = snapshotFileURL(in: containerUrl)
            changed = writeIfChanged(data, to: fileUrl) || changed
        }
        #if !UJSBOX_WIDGET_EXTENSION
        if let fallbackUrl = hostAppFallbackURL() {
            changed = writeIfChanged(data, to: fallbackUrl) || changed
        }
        #endif
        return changed
    }

    @discardableResult
    static func clearSnapshot() -> Bool {
        let fm = FileManager.default
        var removed = false
        if let containerUrl = TimetableWidgetBridge.resolveContainer().url {
            let fileUrl = snapshotFileURL(in: containerUrl)
            if fm.fileExists(atPath: fileUrl.path) {
                try? fm.removeItem(at: fileUrl)
                removed = true
            }
        }
        #if !UJSBOX_WIDGET_EXTENSION
        if let fallbackUrl = hostAppFallbackURL(), fm.fileExists(atPath: fallbackUrl.path) {
            try? fm.removeItem(at: fallbackUrl)
            removed = true
        }
        #endif
        return removed
    }

    static func loadSnapshot() -> ParcelWidgetSnapshotDTO? {
        if let containerUrl = TimetableWidgetBridge.resolveContainer().url {
            let fileUrl = snapshotFileURL(in: containerUrl)
            if let data = try? Data(contentsOf: fileUrl),
               let decoded = decodeSnapshot(from: data) {
                return decoded
            }
        }
        #if !UJSBOX_WIDGET_EXTENSION
        if let fallbackUrl = hostAppFallbackURL(),
           let data = try? Data(contentsOf: fallbackUrl),
           let decoded = decodeSnapshot(from: data) {
            return decoded
        }
        #endif
        return nil
    }

    static func decodeSnapshot(from data: Data) -> ParcelWidgetSnapshotDTO? {
        guard !data.isEmpty else { return nil }
        guard let snapshot = try? JSONDecoder().decode(ParcelWidgetSnapshotDTO.self, from: data),
              snapshot.schemaVersion == 1 else {
            return nil
        }
        return snapshot
    }

    private static func writeIfChanged(_ data: Data, to fileUrl: URL) -> Bool {
        let fm = FileManager.default
        if let existing = try? Data(contentsOf: fileUrl), existing == data {
            return false
        }
        let parent = fileUrl.deletingLastPathComponent()
        try? fm.createDirectory(at: parent, withIntermediateDirectories: true)
        do {
            try data.write(to: fileUrl, options: [.atomic])
            return true
        } catch {
            return false
        }
    }

    static func resolve(snapshot: ParcelWidgetSnapshotDTO, at date: Date) -> ParcelWidgetResolution {
        if snapshot.isMaintenance {
            return ParcelWidgetResolution(
                isMaintenance: true,
                pendingCount: 0,
                inTransitCount: 0,
                soonCount: 0,
                overdueCount: 0,
                pendingItems: [],
                inTransitItems: []
            )
        }
        let nowMs = Int64(date.timeIntervalSince1970 * 1_000)
        let evaluated = snapshot.pendingItems.map { item -> ParcelWidgetResolvedItem in
            let age = item.arrivedAtEpochMillis > 0 ? nowMs - item.arrivedAtEpochMillis : 0
            let urgency: ParcelWidgetItemUrgency
            if age >= overdueMillis {
                urgency = .overdue
            } else if age >= soonMillis {
                urgency = .soon
            } else {
                urgency = .normal
            }
            return ParcelWidgetResolvedItem(item: item, urgency: urgency)
        }.sorted { lhs, rhs in
            if lhs.urgency != rhs.urgency {
                return urgencyRank(lhs.urgency) > urgencyRank(rhs.urgency)
            }
            return lhs.item.arrivedAtEpochMillis > rhs.item.arrivedAtEpochMillis
        }
        let overdueCount = max(snapshot.overdueCount, evaluated.filter { $0.urgency == .overdue }.count)
        let soonCount = max(snapshot.soonCount, evaluated.filter { $0.urgency == .soon }.count)
        return ParcelWidgetResolution(
            isMaintenance: false,
            pendingCount: snapshot.pendingCount,
            inTransitCount: snapshot.inTransitCount,
            soonCount: soonCount,
            overdueCount: overdueCount,
            pendingItems: evaluated,
            inTransitItems: snapshot.inTransitItems
        )
    }

    static func timelineTransitionDates(for snapshot: ParcelWidgetSnapshotDTO, startingAt now: Date) -> [Date] {
        let nowMs = Int64(now.timeIntervalSince1970 * 1_000)
        var timestamps = Set<Int64>()
        if !snapshot.isMaintenance {
            for item in snapshot.pendingItems where item.arrivedAtEpochMillis > 0 {
                let soonAt = item.arrivedAtEpochMillis + soonMillis + 2_000
                let overdueAt = item.arrivedAtEpochMillis + overdueMillis + 2_000
                if soonAt > nowMs { timestamps.insert(soonAt) }
                if overdueAt > nowMs { timestamps.insert(overdueAt) }
            }
        }
        return [now] + timestamps.sorted().prefix(12).map { Date(timeIntervalSince1970: TimeInterval($0) / 1_000) }
    }

    private static func urgencyRank(_ urgency: ParcelWidgetItemUrgency) -> Int {
        switch urgency {
        case .overdue: return 2
        case .soon: return 1
        case .normal: return 0
        }
    }
}
