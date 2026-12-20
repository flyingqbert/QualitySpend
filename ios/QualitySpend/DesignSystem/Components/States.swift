import SwiftUI

/// A muted note with a leading icon ("The link can be used once…"). Android `InfoNote`.
struct InfoNote: View {
    let text: String
    let icon: QsIcon

    var body: some View {
        HStack(alignment: .top, spacing: 6) {
            QsIconView(icon, size: 16).padding(.top, 1)
            Text(text).qsStyle(QsType.caption).fixedSize(horizontal: false, vertical: true)
        }
        .foregroundStyle(QsColors.muted)
        .accessibilityElement(children: .combine)
    }
}

/// Empty state inside a card: icon in an accent-soft circle, title, body, optional action and a quieter second one under
/// it ("Show suggestions").
struct EmptyState: View {
    let title: String
    let message: String
    var icon: QsIcon = .checkCircle
    var actionLabel: String? = nil
    var onAction: (() -> Void)? = nil
    var secondActionLabel: String? = nil
    var onSecondAction: (() -> Void)? = nil

    var body: some View {
        QsCard {
            VStack(spacing: QsSpacing.s) {
                IconTile(size: 48, circle: true, background: QsColors.accentSoft, border: nil) {
                    QsIconView(icon, size: 24).foregroundStyle(QsColors.accent)
                }
                Text(title).qsStyle(QsType.bodyStrong).foregroundStyle(QsColors.ink)
                Text(message).qsStyle(QsType.caption).foregroundStyle(QsColors.muted)
                if let actionLabel, let onAction {
                    QsSecondaryButton(text: actionLabel, emphasis: true, action: onAction).fixedSize().padding(.top, QsSpacing.xs)
                }
                if let secondActionLabel, let onSecondAction {
                    QsTextButton(text: secondActionLabel, action: onSecondAction).fixedSize()
                }
            }
            .multilineTextAlignment(.center)
            .frame(maxWidth: .infinity)
            .padding(.vertical, QsSpacing.l)
        }
    }
}

/// Full error state when nothing cached can be shown: message + "Try again". With cached data, use `InlineErrorBanner`.
struct ErrorState: View {
    let message: String
    var title = "Couldn't load this"
    var icon: QsIcon = .offline
    let onRetry: () -> Void

    var body: some View {
        QsCard {
            VStack(spacing: QsSpacing.s) {
                IconTile(size: 48, circle: true) { QsIconView(icon, size: 24).foregroundStyle(QsColors.ink) }
                Text(title).qsStyle(QsType.bodyStrong).foregroundStyle(QsColors.ink)
                Text(message).qsStyle(QsType.caption).foregroundStyle(QsColors.muted)
                QsSecondaryButton(text: "Try again", icon: .sync, action: onRetry).fixedSize().padding(.top, QsSpacing.xs)
            }
            .multilineTextAlignment(.center)
            .frame(maxWidth: .infinity)
            .padding(.vertical, QsSpacing.l)
        }
    }
}

/// Compact one-line error above cached content ("You're offline. Try again."), optional retry.
struct InlineErrorBanner: View {
    let message: String
    var icon: QsIcon = .offline
    var onRetry: (() -> Void)? = nil

    var body: some View {
        QsCard(padding: EdgeInsets(top: QsSpacing.xs, leading: QsSpacing.l, bottom: QsSpacing.xs, trailing: QsSpacing.xs)) {
            HStack(spacing: QsSpacing.s) {
                QsIconView(icon, size: 18).foregroundStyle(QsColors.ink)
                Text(message).qsStyle(QsType.small).foregroundStyle(QsColors.ink)
                    .frame(maxWidth: .infinity, alignment: .leading)
                    .padding(.vertical, QsSpacing.m)
                if let onRetry {
                    QsTextButton(text: "Try again", action: onRetry).fixedSize()
                }
            }
        }
    }
}

/// First-load placeholder rows shaped like transaction rows. Announced as "Loading".
struct SkeletonList: View {
    var rows = 5

    var body: some View {
        QsListCard {
            ForEach(0..<rows, id: \.self) { i in
                HStack {
                    VStack(alignment: .leading, spacing: QsSpacing.s) {
                        Capsule().fill(QsColors.hairline).frame(width: i % 2 == 0 ? 140 : 104, height: 12)
                        Capsule().fill(QsColors.ground).frame(width: 80, height: 18)
                    }
                    Spacer()
                    Capsule().fill(QsColors.hairline).frame(width: 56, height: 12)
                }
                .padding(.horizontal, QsSpacing.l)
                .padding(.vertical, 14)
                if i < rows - 1 { QsDivider() }
            }
        }
        .accessibilityElement(children: .ignore)
        .accessibilityLabel("Loading")
    }
}
