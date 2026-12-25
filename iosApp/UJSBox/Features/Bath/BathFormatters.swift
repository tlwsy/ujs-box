import Foundation
@preconcurrency import UJSBoxShared

enum BathPresentation {
    private static let campusTimeZone = TimeZone(identifier: "Asia/Shanghai") ?? .current

    static func formatYuan(_ fen: Int64?) -> String {
        guard let fen, fen != Int64.min else { return "—" }
        let absValue = abs(fen)
        let yuan = absValue / 100
        let cents = absValue % 100
        let sign = fen < 0 ? "-" : ""
        return "\(sign)¥\(yuan).\(String(format: "%02lld", cents))"
    }

    static func formatSignedAmount(_ fen: Int64?) -> String {
        guard let fen, fen != Int64.min else { return "—" }
        let absValue = abs(fen)
        let yuan = absValue / 100
        let cents = absValue % 100
        let sign: String = if fen > 0 { "+" } else if fen < 0 { "-" } else { "" }
        return "\(sign)¥\(yuan).\(String(format: "%02lld", cents))"
    }

    static func formatCodeGrouped(_ code: String) -> String {
        let trimmed = code.trimmingCharacters(in: .whitespacesAndNewlines)
        guard trimmed.count == 8 else { return trimmed }
        let splitIndex = trimmed.index(trimmed.startIndex, offsetBy: 5)
        return "\(trimmed[..<splitIndex]) \(trimmed[splitIndex...])"
    }

    static func formatSyncedTime(_ epochMillis: Int64?) -> String? {
        guard let epochMillis, epochMillis > 0 else { return nil }
        let date = Date(timeIntervalSince1970: TimeInterval(epochMillis) / 1000.0)
        let formatter = DateFormatter()
        formatter.locale = Locale(identifier: "zh_CN")
        formatter.timeZone = campusTimeZone
        formatter.dateFormat = "MM-dd HH:mm"
        return formatter.string(from: date)
    }

    static func balanceSourceLabel(_ source: BathBalanceSource?) -> String {
        switch source {
        case .wallet: "账户余额"
        case .lastTransaction: "最近流水余额"
        case nil: "账户余额"
        }
    }

    static func sourceLabel(_ source: BathSource) -> String {
        switch source {
        case .logistics: "趣智后勤"
        case .campus: "趣智校园"
        }
    }

    static func billKindLabel(_ kind: BathBillKind) -> String {
        switch kind {
        case .bath: "洗浴"
        case .dryer: "吹风机"
        case .waterHeater: "热水器"
        case .recharge: "充值"
        case .refund: "退款"
        case .other: "其他"
        }
    }

    static func accountStatusLabel(_ status: BathAccountStatus) -> String {
        switch status {
        case .signedIn: "已登录"
        case .signedOut: "未登录"
        case .expired: "登录已失效"
        }
    }

    static func isFreshDisplayableCode(account: BathAccountStatus, code: BathCode, busy: Bool) -> Bool {
        account == .signedIn &&
            !busy &&
            code.status == .enabled &&
            !code.isFromCache &&
            !(code.fullCode?.isEmpty ?? true)
    }

    static func validatePrefix(_ prefix: String, confirm: String? = nil) -> String? {
        guard prefix.count == 5 else { return "请输入 5 位数字" }
        guard prefix.allSatisfy({ $0 >= "0" && $0 <= "9" }) else { return "仅支持 0–9 半角数字" }
        if let confirm, prefix != confirm {
            return "两次输入的 5 位前缀不一致"
        }
        if !BathCodePolicy.shared.validPrefix(prefix: prefix) {
            return "不能包含 3 位连续相同、递增或递减数字（如 111、123、321）"
        }
        return nil
    }

    static func formatBillTime(_ raw: String?) -> String {
        let text = (raw ?? "").trimmingCharacters(in: .whitespacesAndNewlines)
        guard !text.isEmpty else { return "时间未知" }
        if text.count == 14 && text.allSatisfy({ $0 >= "0" && $0 <= "9" }) {
            let chars = Array(text)
            let y = String(chars[0..<4])
            let m = String(chars[4..<6])
            let d = String(chars[6..<8])
            let h = String(chars[8..<10])
            let min = String(chars[10..<12])
            return "\(y)-\(m)-\(d) \(h):\(min)"
        }
        return String(text.prefix(16))
    }
}
