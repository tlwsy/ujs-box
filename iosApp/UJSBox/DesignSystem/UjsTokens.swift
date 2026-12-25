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

/// Timetable period row heights composed strictly from UjsSpacing tokens.
enum UjsTimetableMetrics {
    static let rowCompact: CGFloat = UjsSpacing.xxxl + UjsSpacing.xl
    static let rowStandard: CGFloat = UjsSpacing.xxxl * 2
    static let rowComfortable: CGFloat = UjsSpacing.xxxl * 2 + UjsSpacing.md
    static let gutterWidth: CGFloat = UjsTouchTarget.minimum
}

/// System semantic palettes with light/dark mode support (zero hardcoded hex literals).
enum UjsSemanticColors {
    static let surfaceSecondary = Color(.secondarySystemBackground)
    static let surfaceTertiary = Color(.tertiarySystemBackground)
    static let surfaceGrouped = Color(.systemGroupedBackground)

    static let warningTint = Color.orange
    static let dangerTint = Color.red
    static let successTint = Color.green
    static let examTint = Color.red
    static let currentTimeTint = Color.red

    /// Distinct, adaptive campus bus line semantic colors decoupled from warning/error states.
    static let busLineBoxue = Color.blue
    static let busLineQiushi = Color.teal
    static let busLineMingde = Color.indigo
    static let busLineGeneric = Color.accentColor
    static let busRouteCasing = Color(.systemBackground)

    /// Optical high-speed scanner canvas requires pure white paper and pure black bars in both light and dark modes.
    static let scanSurfaceBackground = Color.white
    static let scanSurfaceInk = Color.black

    /// High-contrast optical scan surface (pure black modules on pure white quiet zone in all appearances).
    static let scanCodeBackground = Color.white
    static let scanCodeForeground = Color.black

    /// 8-slot low-saturation adaptive system palette matching KMP `CourseTitleFormatter.stableToneIndex(paletteSize = 8)`.
    static let courseTones: [Color] = [
        Color.blue.opacity(0.14),
        Color.teal.opacity(0.15),
        Color.indigo.opacity(0.14),
        Color.orange.opacity(0.14),
        Color.pink.opacity(0.14),
        Color.green.opacity(0.14),
        Color.purple.opacity(0.14),
        Color.cyan.opacity(0.15),
    ]

    static let courseAccents: [Color] = [
        Color.blue,
        Color.teal,
        Color.indigo,
        Color.orange,
        Color.pink,
        Color.green,
        Color.purple,
        Color.cyan,
    ]
}
