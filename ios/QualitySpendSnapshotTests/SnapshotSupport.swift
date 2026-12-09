import SnapshotTesting
import SwiftUI
import XCTest
@testable import QualitySpend

/// The three looks every screen is snapshotted in (Android Paparazzi: light, dark, 150% font). Large type here is
/// Dynamic Type AX1 (`accessibilityMedium`, ~1.65× at body), a little stricter than Android's 150%.
enum Look: String, CaseIterable {
    case light, dark, largeFont = "ax1"

    var traits: UITraitCollection {
        switch self {
        case .light: UITraitCollection(traitsFrom: [.init(userInterfaceStyle: .light), .init(preferredContentSizeCategory: .large)])
        case .dark: UITraitCollection(traitsFrom: [.init(userInterfaceStyle: .dark), .init(preferredContentSizeCategory: .large)])
        case .largeFont: UITraitCollection(traitsFrom: [.init(userInterfaceStyle: .light), .init(preferredContentSizeCategory: .accessibilityMedium)])
        }
    }
}

/// Record with `ios/dev/test.sh --record` (sets SNAPSHOT_RECORD=1). Snapshots are taken on one simulator
/// (see ios/dev/test.sh) so pixels match from run to run.
@MainActor
func snap<V: View>(
    _ view: V, named name: String, fullScreen: Bool = true, looks: [Look] = Look.allCases,
    file: StaticString = #filePath, testName: String = #function, line: UInt = #line
) {
    let record: SnapshotTestingConfiguration.Record = ProcessInfo.processInfo.environment["SNAPSHOT_RECORD"] == "1" ? .all : .missing
    withSnapshotTesting(record: record) {
        for look in looks {
            let content = view.environment(\.qsStaticVisuals, true)
            if fullScreen {
                let host = UIHostingController(rootView: content)
                assertSnapshot(
                    of: host, as: .image(on: .iPhone13, precision: 0.995, perceptualPrecision: 0.98, traits: look.traits),
                    named: "\(name)_\(look.rawValue)", file: file, testName: testName, line: line
                )
            } else {
                // Full height at the 390pt design width (sheets, the catalog).
                // `.sizeThatFits` measures without `traits`, so the type size is set on the view too: AX1 isn't cropped.
                let sized = content.environment(\.dynamicTypeSize, look == .largeFont ? .accessibility1 : .large)
                    .frame(width: 390).fixedSize(horizontal: false, vertical: true).background(QsColors.ground)
                assertSnapshot(
                    of: sized, as: .image(precision: 0.995, perceptualPrecision: 0.98, layout: .sizeThatFits, traits: look.traits),
                    named: "\(name)_\(look.rawValue)", file: file, testName: testName, line: line
                )
            }
        }
    }
}
