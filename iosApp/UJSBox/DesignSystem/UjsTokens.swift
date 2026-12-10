import SwiftUI

/// Spacing scale strictly matching DESIGN.md §2 (4 / 8 / 12 / 16 / 20 / 24 / 32 pt).
enum UjsSpacing {
    static let xs: CGFloat = 4
    static let sm: CGFloat = 8
    static let md: CGFloat = 12
    static let lg: CGFloat = 16
    static let xl: CGFloat = 20
    static let xxl: CGFloat = 24
    static let xxxl: CGFloat = 32
}

/// Continuous corner radius scale matching DESIGN.md §2.
enum UjsRadius {
    static let small: CGFloat = 8
    static let card: CGFloat = 16
    static let sheet: CGFloat = 20
}

/// Accessibility and wet-hand touch targets matching DESIGN.md §1 and §5.2.
enum UjsTouchTarget {
    static let minimum: CGFloat = 44
    static let waterPrimary: CGFloat = 56
}

/// System semantic palettes with light/dark mode support (zero hardcoded hex literals).
enum UjsSemanticColors {
    static let surfaceSecondary = Color(.secondarySystemBackground)
    static let surfaceTertiary = Color(.tertiarySystemBackground)
    static let surfaceGrouped = Color(.systemGroupedBackground)

    static let warningTint = Color.orange
    static let dangerTint = Color.red
    static let successTint = Color.green

    static let courseTones: [Color] = [
        Color.blue.opacity(0.14),
        Color.teal.opacity(0.14),
        Color.indigo.opacity(0.14),
        Color.mint.opacity(0.16),
    ]
}
