import SwiftUI

/// Unified iOS 26+ Liquid Glass encapsulation layer per AGENTS.md §1 and DESIGN.md §3.2.
/// All Liquid Glass APIs, OS fallbacks, and Reduce Transparency / Reduce Motion adaptations live here.
struct UjsGlassContainer<Content: View>: View {
    @Environment(\.accessibilityReduceTransparency) private var reduceTransparency
    @Environment(\.accessibilityReduceMotion) private var reduceMotion

    private let spacing: CGFloat
    private let content: Content

    init(
        spacing: CGFloat = UjsSpacing.md,
        @ViewBuilder content: () -> Content
    ) {
        self.spacing = spacing
        self.content = content()
    }

    var body: some View {
        if #available(iOS 26.0, *), !reduceTransparency {
            GlassEffectContainer(spacing: spacing) {
                content
            }
            .animation(reduceMotion ? nil : .snappy, value: reduceTransparency)
        } else {
            content
        }
    }
}

private struct UjsGlassSurfaceModifier: ViewModifier {
    @Environment(\.accessibilityReduceTransparency) private var reduceTransparency

    let cornerRadius: CGFloat?
    let interactive: Bool
    let tint: Color?

    @ViewBuilder
    func body(content: Content) -> some View {
        if let radius = cornerRadius {
            let rect = RoundedRectangle(cornerRadius: radius, style: .continuous)
            if reduceTransparency {
                content
                    .background(UjsSemanticColors.surfaceSecondary, in: rect)
            } else if #available(iOS 26.0, *) {
                content
                    .glassEffect(resolvedGlass, in: rect)
            } else {
                content
                    .background(.ultraThinMaterial, in: rect)
            }
        } else {
            if reduceTransparency {
                content
                    .background(UjsSemanticColors.surfaceSecondary, in: Capsule())
            } else if #available(iOS 26.0, *) {
                content
                    .glassEffect(resolvedGlass, in: Capsule())
            } else {
                content
                    .background(.ultraThinMaterial, in: Capsule())
            }
        }
    }

    @available(iOS 26.0, *)
    private var resolvedGlass: Glass {
        var base = Glass.regular
        if let tint {
            base = base.tint(tint)
        }
        return interactive ? base.interactive() : base
    }
}

private struct UjsGlassButtonModifier: ViewModifier {
    @Environment(\.accessibilityReduceTransparency) private var reduceTransparency

    let prominent: Bool
    let tint: Color?

    @ViewBuilder
    func body(content: Content) -> some View {
        if #available(iOS 26.0, *), !reduceTransparency {
            if prominent {
                if let tint {
                    content
                        .buttonStyle(.glassProminent)
                        .tint(tint)
                        .buttonBorderShape(.capsule)
                } else {
                    content
                        .buttonStyle(.glassProminent)
                        .buttonBorderShape(.capsule)
                }
            } else {
                content
                    .buttonStyle(.glass)
                    .buttonBorderShape(.capsule)
            }
        } else {
            if prominent {
                if let tint {
                    content
                        .buttonStyle(.borderedProminent)
                        .tint(tint)
                        .buttonBorderShape(.capsule)
                } else {
                    content
                        .buttonStyle(.borderedProminent)
                        .buttonBorderShape(.capsule)
                }
            } else {
                content
                    .buttonStyle(.bordered)
                    .buttonBorderShape(.capsule)
            }
        }
    }
}

private struct UjsBottomBarModifier<BarContent: View>: ViewModifier {
    let barContent: () -> BarContent

    @ViewBuilder
    func body(content: Content) -> some View {
        if #available(iOS 26.0, *) {
            content
                .safeAreaBar(edge: .bottom) {
                    barContent()
                }
        } else {
            content
                .safeAreaInset(edge: .bottom) {
                    barContent()
                }
        }
    }
}

private struct UjsGlassEffectIDModifier<ID: Hashable & Sendable>: ViewModifier {
    @Environment(\.accessibilityReduceTransparency) private var reduceTransparency
    @Environment(\.accessibilityReduceMotion) private var reduceMotion

    let id: ID
    let namespace: Namespace.ID

    @ViewBuilder
    func body(content: Content) -> some View {
        if #available(iOS 26.0, *), !reduceTransparency, !reduceMotion {
            content.glassEffectID(id, in: namespace)
        } else {
            content
        }
    }
}

extension View {
    /// Applies Liquid Glass on iOS 26+ and degrades to `.ultraThinMaterial` or opaque system surfaces.
    func ujsGlassSurface(
        cornerRadius: CGFloat? = nil,
        interactive: Bool = false,
        tint: Color? = nil
    ) -> some View {
        modifier(UjsGlassSurfaceModifier(
            cornerRadius: cornerRadius,
            interactive: interactive,
            tint: tint
        ))
    }

    /// Applies `.glassEffectID` on iOS 26+ when transparency and motion are enabled.
    func ujsGlassEffectID<ID: Hashable & Sendable>(
        _ id: ID,
        in namespace: Namespace.ID
    ) -> some View {
        modifier(UjsGlassEffectIDModifier(id: id, namespace: namespace))
    }

    /// Applies `.glass` / `.glassProminent` button styles on iOS 26+ with system fallbacks.
    func ujsGlassButton(prominent: Bool = false, tint: Color? = nil) -> some View {
        modifier(UjsGlassButtonModifier(prominent: prominent, tint: tint))
    }

    /// Anchors floating bottom controls using `.safeAreaBar` on iOS 26+ and `.safeAreaInset` earlier.
    func ujsBottomBar<BarContent: View>(@ViewBuilder content: @escaping () -> BarContent) -> some View {
        modifier(UjsBottomBarModifier(barContent: content))
    }
}
