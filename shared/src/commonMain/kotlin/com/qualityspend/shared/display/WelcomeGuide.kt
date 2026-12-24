package com.qualityspend.shared.display

import com.qualityspend.shared.model.BillCard
import com.qualityspend.shared.model.BillKind
import com.qualityspend.shared.model.BudgetLine
import com.qualityspend.shared.model.Me
import com.qualityspend.shared.model.Money
import com.qualityspend.shared.model.PermissionStatus
import com.qualityspend.shared.model.Rule
import com.qualityspend.shared.model.RuleField
import com.qualityspend.shared.model.RuleOp
import kotlinx.datetime.YearMonth

// The first-run walkthrough "Getting started" (design/onboarding/plan.md): which pages, when it opens by itself, its
// header's Skip, its last page's buttons per permission state, and the words. Android, iOS and the web (golden
// web/test/golden/welcome.json) all read these.

/** Where it runs: Android and iOS show five pages ([Me.GUIDE_WELCOME]); the web four, without alerts ([Me.GUIDE_WELCOME_WEB]). */
enum class WelcomePlatform(val guide: String, val pageCount: Int) {
    Phone(Me.GUIDE_WELCOME, 5),
    Web(Me.GUIDE_WELCOME_WEB, 4),
    ;

    /** The last page's index (the alerts page on phones, Budgets and bills on the web). */
    val lastPage: Int get() = pageCount - 1
}

/** What a page's picture shows (each app draws it from [WelcomeGuideExample]). */
enum class WelcomePageKind { Bank, Review, Rules, BudgetsAndBills, Alerts }

/** One page of Getting started. [helper]: muted, under the text. */
data class WelcomePage(val kind: WelcomePageKind, val title: String, val text: String, val helper: String? = null)

/**
 * The pages, by what this person can do ([com.qualityspend.shared.model.FamilyCapabilities]; never the role):
 * [canManageBanks] false is a member (page 1 says the owner links the banks; alerts leave out re-auth).
 * [ownerName]: the member's family owner (`Me.familyOwnerName`); blank or null reads "The family owner".
 */
fun welcomePages(canManageBanks: Boolean, canJoinFamily: Boolean, ownerName: String?, platform: WelcomePlatform): List<WelcomePage> {
    val bank = if (canManageBanks) {
        WelcomePage(WelcomePageKind.Bank, WelcomeText.BANK_TITLE, WelcomeText.BANK_TEXT, WelcomeText.BANK_JOIN_HELPER.takeIf { canJoinFamily })
    } else {
        WelcomePage(WelcomePageKind.Bank, WelcomeText.memberBankTitle(ownerName), WelcomeText.MEMBER_BANK_TEXT)
    }
    val budgets = WelcomePage(
        WelcomePageKind.BudgetsAndBills, WelcomeText.BUDGETS_TITLE, WelcomeText.BUDGETS_TEXT,
        WelcomeText.WEB_ALERTS_HELPER.takeIf { platform == WelcomePlatform.Web },
    )
    val pages = listOf(
        bank,
        WelcomePage(WelcomePageKind.Review, WelcomeText.REVIEW_TITLE, WelcomeText.REVIEW_TEXT, WelcomeText.REVIEW_HELPER),
        WelcomePage(WelcomePageKind.Rules, WelcomeText.RULES_TITLE, WelcomeText.RULES_TEXT),
        budgets,
    )
    if (platform == WelcomePlatform.Web) return pages
    val alerts = if (canManageBanks) WelcomeText.ALERTS_TEXT_OWNER else WelcomeText.ALERTS_TEXT_MEMBER
    return pages + WelcomePage(WelcomePageKind.Alerts, WelcomeText.ALERTS_TITLE, alerts, WelcomeText.ALERTS_HELPER)
}

/**
 * Getting started opens by itself (§1.1): `me` has loaded with a `seenGuides` list (null: an older server, never),
 * this person hasn't seen it (phones: [Me.GUIDE_WELCOME]; web: neither id, since a phone finish covers the web but a
 * web finish never covers the phone), it isn't in this device's pending set ([pendingSeen], this person's
 * [com.qualityspend.shared.prefs.PendingGuidesStore] entries), and nothing above it in the shell is open or waiting
 * ([shellBusy]: [ShellSheetOrder.blocks]). Unknown guide strings are ignored.
 */
fun welcomeDue(me: Me?, platform: WelcomePlatform, pendingSeen: Set<String>, shellBusy: Boolean): Boolean {
    val seen = me?.seenGuides ?: return false
    if (shellBusy) return false
    val covering = when (platform) {
        WelcomePlatform.Phone -> setOf(Me.GUIDE_WELCOME)
        WelcomePlatform.Web -> setOf(Me.GUIDE_WELCOME, Me.GUIDE_WELCOME_WEB)
    }
    return covering.none { it in seen || it in pendingSeen }
}

/** The header's text button on a page before the last ([WelcomeSkip.jumpToPage] null: it closes). */
data class WelcomeSkip(val label: String, val spokenLabel: String, val jumpToPage: Int?)

/**
 * The header on [page] (0-based): "Skip to alerts" jumping to the alerts page on phones; plain "Skip" that closes on
 * the web and when notifications are already [PermissionStatus.Granted] (the last page would only say "you're set").
 * Null on the last page: the header shows × ([WelcomeText.CLOSE], spoken [WelcomeText.CLOSE_SPOKEN]), which acts as
 * Not now. [permission]: null when not known yet (reads as not granted).
 */
fun welcomeSkip(page: Int, permission: PermissionStatus?, platform: WelcomePlatform): WelcomeSkip? = when {
    page >= platform.lastPage -> null
    platform == WelcomePlatform.Web || permission == PermissionStatus.Granted ->
        WelcomeSkip(WelcomeText.SKIP, WelcomeText.SKIP_SPOKEN, jumpToPage = null)
    else -> WelcomeSkip(WelcomeText.SKIP_TO_ALERTS, WelcomeText.SKIP_TO_ALERTS, jumpToPage = platform.lastPage)
}

/** What the last page's primary button does. */
enum class WelcomeFinishAction {
    /** Write `requestedOnce` first, then show the OS prompt; close whatever the answer, with [WelcomeText.permissionResult]. */
    RequestPermission,
    /** Close, then open the app's notification settings. */
    OpenSettings,
    Close,
}

/** The last page's footer (§2.2). [note]: a sentence added under the page's text. [secondary]: "Not now", or none. */
data class WelcomeFinish(val note: String?, val primary: String, val action: WelcomeFinishAction, val secondary: String?)

/** The last page's footer for this device's [permission] (read on open and on resume). The web always ends with Got it. */
fun welcomeFinish(permission: PermissionStatus?, platform: WelcomePlatform = WelcomePlatform.Phone): WelcomeFinish = when {
    platform == WelcomePlatform.Web -> WelcomeFinish(null, WelcomeText.GOT_IT, WelcomeFinishAction.Close, null)
    else -> when (permission) {
        null, PermissionStatus.NotAsked, PermissionStatus.CanAskAgain ->
            WelcomeFinish(null, WelcomeText.TURN_ON, WelcomeFinishAction.RequestPermission, WelcomeText.NOT_NOW)
        PermissionStatus.Blocked -> WelcomeFinish(WelcomeText.BLOCKED_NOTE, WelcomeText.OPEN_SETTINGS, WelcomeFinishAction.OpenSettings, WelcomeText.NOT_NOW)
        PermissionStatus.Quiet -> WelcomeFinish(WelcomeText.QUIET_NOTE, WelcomeText.TURN_ON_ALERTS, WelcomeFinishAction.RequestPermission, WelcomeText.NOT_NOW)
        PermissionStatus.Granted -> WelcomeFinish(WelcomeText.GRANTED_NOTE, WelcomeText.DONE, WelcomeFinishAction.Close, null)
    }
}

/**
 * When Getting started counts as seen (§1.3): the first of the last page opening (by Next or Skip to alerts) or any
 * way of leaving (Skip that closes, ×, Not now, Done, Got it, swipe down, tap outside, Back, Esc). Later events don't
 * write again, and a replay (Accounts › Getting started, Developer options) never writes.
 */
object WelcomeSeen {
    /** Page [page] just opened: call `SessionRepository.markGuideSeen(platform.guide)` when true. */
    fun writesOnPage(page: Int, platform: WelcomePlatform, alreadyWritten: Boolean, replay: Boolean): Boolean =
        !replay && !alreadyWritten && page >= platform.lastPage

    /** The person moved to leave. */
    fun writesOnLeave(alreadyWritten: Boolean, replay: Boolean): Boolean = !replay && !alreadyWritten
}

/** Every word of Getting started (§4): the one source. Android's strings.xml is checked against it. */
object WelcomeText {
    const val TITLE = "Getting started"
    const val ACCOUNTS_ROW = "Getting started"

    const val SKIP_TO_ALERTS = "Skip to alerts"
    const val SKIP = "Skip"
    const val SKIP_SPOKEN = "Skip getting started"
    const val CLOSE = "Close"
    const val CLOSE_SPOKEN = "Close getting started"

    const val BANK_TITLE = "Link your bank once"
    const val BANK_TEXT = "Connect your card through Plaid. Purchases come in by themselves, on every device."
    const val BANK_JOIN_HELPER = "Joining someone's family? Tap Have an invite code? on Overview."
    const val OWNER_FALLBACK = "The family owner"
    const val MEMBER_BANK_TEXT = "Purchases from the family's banks come in by themselves, on every device. You review and budget them together."

    /** "Matt links the banks"; without a name, "The family owner links the banks". */
    fun memberBankTitle(ownerName: String?): String = "${ownerName?.trim()?.takeIf { it.isNotEmpty() } ?: OWNER_FALLBACK} links the banks"

    const val REVIEW_TITLE = "Review in three taps"
    const val REVIEW_TEXT = "Open a purchase, tap its category, then Mark reviewed. The next one opens by itself."
    const val REVIEW_HELPER = "A suggestion confirms in one tap."

    const val RULES_TITLE = "Rules do the rest"
    const val RULES_TEXT = "Write a rule once, like Hy-Vee is Groceries. Purchases that match are filed for you and skip review."

    const val BUDGETS_TITLE = "Budgets and bills"
    const val BUDGETS_TEXT = "Set a monthly budget for each category and see what's left as you spend. Bills shows what you owe this month and what's left after."
    const val WEB_ALERTS_HELPER = "Alerts come through the phone app."

    const val ALERTS_TITLE = "Get alerts"
    const val ALERTS_TEXT_OWNER = "QualitySpend can tell you when a category goes over budget, a charge is coming up, or a bank needs you to sign in again."
    const val ALERTS_TEXT_MEMBER = "QualitySpend can tell you when a category goes over budget or a charge is coming up."
    const val ALERTS_HELPER = "Change them any time in Accounts › Notifications."

    const val BLOCKED_NOTE = "Notifications are off for QualitySpend in this phone's settings."
    const val QUIET_NOTE = "Alerts arrive quietly right now."
    const val GRANTED_NOTE = "Notifications are already on."

    const val BACK = "Back"
    const val NEXT = "Next"
    const val GOT_IT = "Got it"
    const val TURN_ON = "Turn on notifications"
    const val TURN_ON_ALERTS = "Turn on alerts"
    const val OPEN_SETTINGS = "Open settings"
    const val NOT_NOW = "Not now"
    const val DONE = "Done"

    const val NOTIFICATIONS_ON = "Notifications are on. Change them in Accounts."
    const val NOTIFICATIONS_OFF = "Notifications are off. Turn them on in Accounts."

    /** The snackbar after the OS prompt (shown behind the sheet once it closes); a dismissed prompt counts as denied. */
    fun permissionResult(allowed: Boolean): String = if (allowed) NOTIFICATIONS_ON else NOTIFICATIONS_OFF
}

/**
 * The made-up household in Getting started's pictures (§2.1, §4): never real data, never a real bank logo, and every
 * budget under budget (no warning color in an example).
 */
object WelcomeGuideExample {
    // Page 1: the bank row (generic bank icon, "Connected") and two purchases just in.
    const val BANK_NAME = "Example Credit Union"
    val justIn: List<TransactionRowModel> = listOf(
        TransactionRowModel("example-hyvee", "Hy-Vee", Money(8_412).format(), "Uncategorized", uncategorized = true, needsReview = true),
        TransactionRowModel("example-coffee", "Example Coffee", Money(540).format(), "Dining out", needsReview = true),
    )

    // Page 2: the purchase to review, three categories (one picked, with a check), and Mark reviewed.
    val toReview: TransactionRowModel = justIn.first()
    val categories: List<String> = listOf("Groceries", "Dining out", "Household")
    const val PICKED = "Groceries"
    const val MARK_REVIEWED = "Mark reviewed"

    // Page 3: the rule, and the purchase it filed (no Needs review chip).
    val rule: RuleRowModel = Rule("example-rule", RuleField.Merchant, RuleOp.Contains, "HY-VEE", "example-groceries", emptyList(), 0, true)
        .let { RuleRowModel(it.id, 1, it.conditionText(), PICKED, emptyList(), it.enabled, canMoveUp = false, canMoveDown = false) }
    val filed: TransactionRowModel = toReview.copy(category = PICKED, uncategorized = false, needsReview = false)

    // Page 4: two budgets under budget, and one bill card.
    val budgets: List<BudgetRowModel> = listOf(
        BudgetLine("example-groceries", PICKED, Money(60_000), Money(0), Money(41_200), Money(18_800), rollover = false).toOverviewRow(),
        BudgetLine("example-dining", "Dining out", Money(25_000), Money(0), Money(9_600), Money(15_400), rollover = false).toOverviewRow(),
    )
    val bill: BillCardModel = BillCard(
        "example-internet", "Internet", BillKind.Bill, Money(7_000), "Example Net",
        paid = true, fromLabel = true, labelId = null, labelName = null,
    ).model()

    // Page 5: an example notification (E1, over budget), drawn as a card; no switches.
    val alert: NotificationText = NotificationCopy.overBudget("Dining out", 27_450, 25_000, YearMonth(2026, 12))
}
