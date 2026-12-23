import SwiftUI

/// The wireframes' stroke icons (24×24, 1.75 stroke), generated from Android's `QsIcons.kt` by
/// `ios/dev/export-icons.py` into `Assets.xcassets/Icons`. Decorative by default: hide them from VoiceOver unless
/// the icon is a control's only label (then the control gets an `accessibilityLabel`).
enum QsIcon: String, CaseIterable, Sendable {
    case overview = "Overview", transactions = "Transactions", budgets = "Budgets", accounts = "Accounts"
    case chevronRight = "ChevronRight", chevronLeft = "ChevronLeft", chevronDown = "ChevronDown", chevronUp = "ChevronUp"
    case arrowRight = "ArrowRight", check = "Check", pause = "Pause", play = "Play", checkCircle = "CheckCircle"
    case calendar = "Calendar", clock = "Clock", warning = "Warning", split = "Split", tag = "Tag", savings = "Savings"
    case plus = "Plus", minus = "Minus", settings = "Settings", person = "Person", people = "People", qrCode = "QrCode"
    case share = "Share", search = "Search", sync = "Sync", devices = "Devices", signOut = "SignOut", rules = "Rules"
    case mail = "Mail", trash = "Trash", edit = "Edit", close = "Close", categories = "Categories", offline = "Offline"
    case archive = "Archive", merge = "Merge", note = "Note", arrowLeftRight = "ArrowLeftRight", lock = "Lock"
    case unlock = "Unlock", eye = "Eye", eyeOff = "EyeOff", bell = "Bell", bellOff = "BellOff", bank = "Bank", info = "Info"
    case bolt = "Bolt", flame = "Flame", wifi = "Wifi", phone = "Phone", droplet = "Droplet", shield = "Shield", home = "Home", card = "Card", tv = "Tv"

    var image: Image { Image("Icons/\(rawValue)").renderingMode(.template) }
}

/// An icon at a size (default 20pt), tinted with the foreground style, hidden from VoiceOver.
struct QsIconView: View {
    let icon: QsIcon
    var size: CGFloat = 20

    init(_ icon: QsIcon, size: CGFloat = 20) {
        self.icon = icon
        self.size = size
    }

    var body: some View {
        icon.image.resizable().scaledToFit().frame(width: size, height: size).accessibilityHidden(true)
    }
}
