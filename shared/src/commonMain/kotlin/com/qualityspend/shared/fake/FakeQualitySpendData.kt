package com.qualityspend.shared.fake

import com.qualityspend.shared.display.CategoryColors
import com.qualityspend.shared.model.Account
import com.qualityspend.shared.model.BudgetLine
import com.qualityspend.shared.model.BudgetMonth
import com.qualityspend.shared.model.Category
import com.qualityspend.shared.model.CategorySource
import com.qualityspend.shared.model.Connection
import com.qualityspend.shared.model.EntryKind
import com.qualityspend.shared.model.GoalStatus
import com.qualityspend.shared.model.ConnectionStatus
import com.qualityspend.shared.model.Device
import com.qualityspend.shared.model.Family
import com.qualityspend.shared.model.FamilyInvite
import com.qualityspend.shared.model.FamilyMember
import com.qualityspend.shared.model.FamilyPerson
import com.qualityspend.shared.model.FamilyRole
import com.qualityspend.shared.model.Label
import com.qualityspend.shared.model.Me
import com.qualityspend.shared.model.Money
import com.qualityspend.shared.model.Plan529
import com.qualityspend.shared.model.Retirement
import com.qualityspend.shared.model.RetirementAccount
import com.qualityspend.shared.model.RetirementBalanceSource
import com.qualityspend.shared.model.RetirementPauseReason
import com.qualityspend.shared.model.RetirementPaused
import com.qualityspend.shared.model.RetirementPerson
import com.qualityspend.shared.model.RetirementSettings
import com.qualityspend.shared.model.Rule
import com.qualityspend.shared.model.RuleField
import com.qualityspend.shared.model.RuleOp
import com.qualityspend.shared.model.SavingsEntry
import com.qualityspend.shared.model.SavingsGoal
import com.qualityspend.shared.model.PaycheckCandidate
import com.qualityspend.shared.model.Split
import com.qualityspend.shared.model.Transaction
import kotlinx.datetime.LocalDate
import kotlinx.datetime.YearMonth
import kotlin.time.Duration.Companion.days
import kotlin.time.Duration.Companion.hours
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Instant

/**
 * The November 2026 sample data from the design brief, as domain objects: previews, Paparazzi
 * screenshots and UI tests all render exactly what the approved wireframes show.
 *
 * "Today" is Saturday, Nov 28, 2026 (the wireframes show "Today · Sat, Nov 28" and "2 days left").
 */
class FakeQualitySpendData(
    /** The "Checking ••0000 · Sample bank" connection that needs re-auth (the wireframes' example state). */
    val includeReauthExample: Boolean = true,
    /** Adds "BCU Checking ••0921" to the BCU connection (one login, two accounts), for "Show in QualitySpend". */
    val includeBcuChecking: Boolean = false,
    /**
     * Adds a 529 connection (design/529-projection/projection.md §7.2): "Kids 529 ••5521" with a saved plan ($32,410,
     * Aug 2031, 4 years, 6%, $250/mo) and "Sam 529 ••7710" without one.
     */
    val include529Example: Boolean = false,
    /**
     * Adds a Vanguard connection holding [ACCOUNT_ROTH] ("Roth IRA ••0912") and [ACCOUNT_IRA] ("IRA ••5521"), the
     * retirement accounts in [retirementAccounts], so Accounts › account settings shows "Counts toward retirement".
     */
    val includeRetirementExample: Boolean = false,
    /**
     * The platform this app runs on: Android (the default) makes the Pixel 9 "This device"; iOS makes the iPhone it
     * (and the Pixel the one seen 3 hours ago), so iOS previews and snapshots read right.
     */
    val thisDevice: com.qualityspend.shared.auth.DevicePlatform = com.qualityspend.shared.auth.DevicePlatform.Android,
) {
    val today: LocalDate = LocalDate(2026, 11, 28)
    /** 3:00 pm in Minneapolis. */
    val now: Instant = Instant.parse("2026-11-28T21:00:00Z")
    val month: YearMonth = YearMonth(2026, 11)

    // ---------- Categories (7 + Uncategorized) ----------
    val groceries = Category(CAT_GROCERIES, "Groceries", 0, Money(90000), rollover = true, archived = false)
    val dining = Category(CAT_DINING, "Dining out", 1, Money(35000), rollover = false, archived = false)
    val gas = Category(CAT_GAS, "Gas & transit", 2, Money(25000), rollover = false, archived = false)
    val household = Category(CAT_HOUSEHOLD, "Household", 3, Money(30000), rollover = true, archived = false)
    val kids = Category(CAT_KIDS, "Kids & school", 4, Money(40000), rollover = true, archived = false)
    val entertainment = Category(CAT_ENTERTAINMENT, "Entertainment", 5, Money(15000), rollover = false, archived = false)
    val shopping = Category(CAT_SHOPPING, "Shopping", 6, Money(45000), rollover = false, archived = false)
    val categories: List<Category> = listOf(groceries, dining, gas, household, kids, entertainment, shopping)

    // ---------- Labels ----------
    val kidsLabel = Label(LABEL_KIDS, "Kids")
    val reimbursableLabel = Label(LABEL_REIMBURSABLE, "Reimbursable")
    val labels: List<Label> = listOf(kidsLabel, reimbursableLabel)

    // ---------- Connections ----------
    val bcuVisa = Account(
        ACCOUNT_BCU, "BCU Visa Signature", "4417", "credit", "credit card",
        balance = Money(41_238), available = Money(458_762), creditLimit = Money(500_000),
        // Every card starts at the server's default near-limit level (BalanceAlertLevels.CREDIT_DEFAULT).
        creditAlertPercent = com.qualityspend.shared.model.BalanceAlertLevels.CREDIT_DEFAULT,
    )
    val bcu = Connection(
        id = ITEM_BCU,
        institutionName = "Baxter Credit Union",
        status = ConnectionStatus.Connected,
        lastSyncedAt = now - 2.minutes,
        historyPending = false,
        accounts = if (includeBcuChecking) listOf(bcuVisa, Account(ACCOUNT_BCU_CHECKING, "BCU Checking", "0921", "depository", "checking", balance = Money(325_019), available = Money(325_019))) else listOf(bcuVisa),
        // Made-up institution ids: placeholder monogram logos in tests, never a real bank's mark.
        logoUrl = LOGO_BCU, brandColor = "#0B5FA5",
    )
    val sampleBank = Connection(
        id = ITEM_SAMPLE,
        institutionName = "Sample bank",
        status = ConnectionStatus.NeedsReauth,
        lastSyncedAt = now - 3.days,
        historyPending = false,
        accounts = listOf(Account(ACCOUNT_SAMPLE, "Checking", "0000", "depository", "checking", balance = Money(718_407), available = Money(713_407))),
        logoUrl = LOGO_SAMPLE, brandColor = "#1E7A4C",
    )
    val kids529Plan = Plan529(growthBp = 600, monthlyContributionCents = 25_000, drawStartMonth = YearMonth(2031, 8), drawYears = 4)
    val kids529 = Account(ACCOUNT_KIDS_529, "Kids 529", "5521", "investment", "529", balance = Money(3_241_000), plan529 = kids529Plan)
    val sam529 = Account(ACCOUNT_SAM_529, "Sam 529", "7710", "investment", "529", balance = Money(1_288_000))
    val plans529 = Connection(
        id = ITEM_529,
        institutionName = "Minnesota College Savings Plan",
        status = ConnectionStatus.Connected,
        lastSyncedAt = now - 2.hours,
        historyPending = false,
        accounts = listOf(kids529, sam529),
    )
    val vanguard = Connection(
        id = ITEM_VANGUARD,
        institutionName = "Vanguard",
        status = ConnectionStatus.Connected,
        lastSyncedAt = now - 3.hours,
        historyPending = false,
        accounts = listOf(
            Account(ACCOUNT_ROTH, "Roth IRA", "0912", "investment", "roth", balance = Money(39_530_046)),
            Account(ACCOUNT_IRA, "IRA", "5521", "investment", "ira", balance = Money(41_667_281)),
        ),
    )
    val connections: List<Connection> =
        (if (includeReauthExample) listOf(bcu, sampleBank) else listOf(bcu)) + (if (include529Example) listOf(plans529) else emptyList()) +
            (if (includeRetirementExample) listOf(vanguard) else emptyList())

    // ---------- Transactions ----------
    private fun txn(
        id: String, day: Int, merchant: String, cents: Long, categoryId: String?, source: CategorySource,
        pending: Boolean = false, needsReview: Boolean = false, labels: List<String> = emptyList(),
        splits: List<Split> = emptyList(), plaid: String? = null,
    ) = Transaction(
        id = id, accountId = ACCOUNT_BCU, date = LocalDate(2026, 11, day), merchant = merchant, amount = Money(cents),
        pending = pending, categoryId = categoryId, categorySource = source, plaidCategory = plaid, excluded = false,
        needsReview = needsReview, note = null, labelIds = labels, splits = splits,
    )

    /** The brief's 8 transactions, newest first. */
    val cubFoods = txn("txn-cub", 28, "Cub Foods", 8642, CAT_GROCERIES, CategorySource.Plaid, pending = true, plaid = "FOOD_AND_DRINK_GROCERIES")
    val holiday = txn("txn-holiday", 27, "Holiday Station", 4107, CAT_GAS, CategorySource.Rule, plaid = "TRANSPORTATION_GAS")
    val chipotle = txn("txn-chipotle", 27, "Chipotle", 2385, CAT_DINING, CategorySource.Plaid, needsReview = true, plaid = "FOOD_AND_DRINK_FAST_FOOD")
    val target = txn(
        "txn-target", 26, "Target", 6419, CAT_HOUSEHOLD, CategorySource.Manual, labels = listOf(LABEL_KIDS),
        splits = listOf(Split(CAT_HOUSEHOLD, Money(3820)), Split(CAT_KIDS, Money(2599))), plaid = "GENERAL_MERCHANDISE_SUPERSTORES",
    )
    val costco = txn("txn-costco", 25, "Costco", 21263, CAT_GROCERIES, CategorySource.Rule, plaid = "FOOD_AND_DRINK_GROCERIES")
    val amazon = txn("txn-amazon", 24, "Amazon", 3499, null, CategorySource.None, needsReview = true)
    val amc = txn("txn-amc", 23, "AMC Theatres", 4800, CAT_ENTERTAINMENT, CategorySource.Plaid, plaid = "ENTERTAINMENT_TV_AND_MOVIES")
    val wayzataSchools = txn("txn-wps", 22, "Wayzata Public Schools", 5500, CAT_KIDS, CategorySource.Rule, labels = listOf(LABEL_KIDS))

    /**
     * The other 4 of the "6 need review" ("The other 4 continue below, from earlier in November").
     * Not in the brief's list of 8; each has a bank-suggested category, so Uncategorized stays at 1.
     */
    val earlierReview: List<Transaction> = listOf(
        txn("txn-caribou", 21, "Caribou Coffee", 645, CAT_DINING, CategorySource.Plaid, needsReview = true, plaid = "FOOD_AND_DRINK_COFFEE"),
        txn("txn-walgreens", 20, "Walgreens", 1837, CAT_HOUSEHOLD, CategorySource.Plaid, needsReview = true, plaid = "MEDICAL_PHARMACIES_AND_SUPPLEMENTS"),
        txn("txn-speedway", 19, "Speedway", 3850, CAT_GAS, CategorySource.Plaid, needsReview = true, plaid = "TRANSPORTATION_GAS"),
        txn("txn-barnes", 18, "Barnes & Noble", 2794, CAT_SHOPPING, CategorySource.Plaid, needsReview = true, plaid = "GENERAL_MERCHANDISE_BOOKSTORES_AND_NEWSSTANDS"),
    )

    val briefTransactions: List<Transaction> = listOf(cubFoods, holiday, chipotle, target, costco, amazon, amc, wayzataSchools)
    val transactions: List<Transaction> = briefTransactions + earlierReview

    // ---------- Budgets (the brief's numbers, exactly) ----------
    private fun line(c: Category, spentCents: Long) = BudgetLine(
        categoryId = c.id, categoryName = c.name, budget = c.monthlyBudget, carryIn = Money.ZERO, spent = Money(spentCents),
        remaining = c.monthlyBudget?.let { Money(it.cents - spentCents) }, rollover = c.rollover,
    )
    val budget = BudgetMonth(
        month = month,
        lines = listOf(
            line(groceries, 74218), line(dining, 38940), line(gas, 16822), line(household, 21105),
            line(kids, 28690), line(entertainment, 9748), line(shopping, 28914),
        ).withColorSlots(),
        totalBudget = Money(280000),
        totalSpent = Money(221936),
        uncategorized = Money(3499),
    )

    // ---------- Rules ----------
    val rules: List<Rule> = listOf(
        Rule(RULE_HOLIDAY, RuleField.Merchant, RuleOp.Contains, "Holiday", CAT_GAS, emptyList(), 0, true),
        Rule(RULE_SCHOOLS, RuleField.Merchant, RuleOp.Is, "Wayzata Public Schools", CAT_KIDS, listOf(LABEL_KIDS), 1, true),
        Rule(RULE_COSTCO, RuleField.Merchant, RuleOp.Contains, "Costco", CAT_GROCERIES, emptyList(), 2, true),
    )

    // ---------- Savings goals (set aside in "Checking ••0000") ----------
    private fun entry(goal: String, n: Int, kind: EntryKind, cents: Long, date: LocalDate, note: String? = null) =
        SavingsEntry("$goal-e$n", goal, kind, Money(cents), date, note = note, createdAt = Instant.parse("${date}T14:00:00Z"))

    /** Couch: $200 on the 1st since June, plus a $500 bonus in August = $1,700 of $5,000. */
    val couchEntries: List<SavingsEntry> = (
        (6..11).map { m -> entry(GOAL_COUCH, m, EntryKind.Scheduled, 20000, LocalDate(2026, m, 1)) } +
            entry(GOAL_COUCH, 20, EntryKind.OneTime, 50000, LocalDate(2026, 8, 14), note = "Work bonus")
        ).sortedWith(compareByDescending<SavingsEntry> { it.onDate }.thenByDescending { it.createdAt })

    /** Summer trip: $250 on the 15th since February, plus $500 = the whole $3,000 (reached Nov 15). */
    val tripEntries: List<SavingsEntry> = (
        (2..11).map { m -> entry(GOAL_TRIP, m, EntryKind.Scheduled, 25000, LocalDate(2026, m, 15)) } +
            entry(GOAL_TRIP, 20, EntryKind.OneTime, 50000, LocalDate(2026, 4, 2), note = "Tax refund")
        ).sortedWith(compareByDescending<SavingsEntry> { it.onDate }.thenByDescending { it.createdAt })

    val couch = SavingsGoal(
        GOAL_COUCH, "Couch", 0, goal = Money(500_000), accountId = ACCOUNT_SAMPLE, contribution = Money(20000),
        scheduleDay = 1, status = GoalStatus.Active,
        saved = Money(couchEntries.sumOf { it.amount.cents }), scheduleStart = LocalDate(2026, 5, 20), scheduledThrough = LocalDate(2026, 11, 1),
    )
    val trip = SavingsGoal(
        GOAL_TRIP, "Summer trip", 1, goal = Money(300_000), accountId = ACCOUNT_SAMPLE, contribution = Money(25000),
        scheduleDay = 15, status = GoalStatus.Reached,
        saved = Money(tripEntries.sumOf { it.amount.cents }), scheduleStart = LocalDate(2026, 2, 1), scheduledThrough = LocalDate(2026, 11, 15),
    )
    val goals: List<SavingsGoal> = listOf(couch, trip)

    /** Repeating deposits into "Checking ••0000": a paycheck every 2 weeks, and an irregular Venmo payer. */
    val paycheckCandidates: Map<String, List<PaycheckCandidate>> = mapOf(
        ACCOUNT_SAMPLE to listOf(
            PaycheckCandidate(
                PAYER_ACME, "Acme Corp Payroll", 14,
                listOf(27, 13).map { PaycheckCandidate.Deposit(LocalDate(2026, 11, it), Money(215_000)) } +
                    listOf(30, 16).map { PaycheckCandidate.Deposit(LocalDate(2026, 10, it), Money(215_000)) },
            ),
            PaycheckCandidate(
                "venmo", "Venmo", null,
                listOf(PaycheckCandidate.Deposit(LocalDate(2026, 11, 3), Money(4_000)), PaycheckCandidate.Deposit(LocalDate(2026, 10, 12), Money(2_500))),
            ),
        ),
    )
    val goalEntries: Map<String, List<SavingsEntry>> = mapOf(GOAL_COUCH to couchEntries, GOAL_TRIP to tripEntries)

    // ---------- Retirement (the v4 fixture: Matt and Kelly, default returns 7% / 5%, tax 28%) ----------
    val retirementMatt = RetirementPerson(
        PERSON_MATT, 0, "Matt", birthMonth = YearMonth(1979, 9), salary = Money(18_219_900), contributionBp = 0, matchBp = 10_000,
        matchUpToBp = 0, pensionBp = 0, balance = Money(100_770_058), balanceUpdatedAt = Instant.parse("2026-11-03T18:00:00Z"),
        stopWorkMonth = YearMonth(2035, 9), withdrawalAge = 60, retirementYears = 40,
    )
    val retirementKelly = RetirementPerson(
        PERSON_KELLY, 1, "Kelly", birthMonth = YearMonth(1981, 7), salary = Money(10_294_800), contributionBp = 400, matchBp = 7_500,
        matchUpToBp = 400, pensionBp = 0, balance = Money(41_667_281), balanceUpdatedAt = Instant.parse("2026-11-03T18:00:00Z"),
        stopWorkMonth = YearMonth(2037, 7), withdrawalAge = 60, retirementYears = 40,
    )
    /**
     * Accounts that can count toward retirement (design/retirement-balances): Matt's Fidelity 401(k) and Vanguard Roth
     * IRA add up to his typed balance, Kelly's IRA to hers, and an Empower account isn't marked as retirement. None
     * linked in [retirement] (everyone typed, the accounts offered); [retirementLinked] has the synced states.
     */
    val retirementAccounts: List<RetirementAccount> = listOf(
        RetirementAccount(ACCOUNT_401K, "401(k)", "3318", "Fidelity", false, Money(61_240_012), now - 3.hours, false, null, ConnectionStatus.Connected),
        RetirementAccount(ACCOUNT_ROTH, "Roth IRA", "0912", "Vanguard", false, Money(39_530_046), Instant.parse("2026-11-27T15:00:00Z"), true, null, ConnectionStatus.Connected),
        RetirementAccount(ACCOUNT_IRA, "IRA", "5521", "Vanguard", false, Money(41_667_281), now - 3.hours, false, null, ConnectionStatus.Connected),
        RetirementAccount(ACCOUNT_EMPOWER, "Investment", "4402", "Empower", true, Money(2_811_500), now - 3.hours, false, null, ConnectionStatus.Connected),
    )
    val retirement = Retirement(RetirementSettings(), listOf(retirementMatt, retirementKelly), eligibleAccounts = retirementAccounts)

    /**
     * The synced states: Matt Linked to the 401(k) and Roth IRA (same total as typed, dated by the older one), Kelly
     * Paused on the IRA because Vanguard needs re-auth (her typed value is older, so the last synced total shows).
     */
    val retirementLinked: Retirement = run {
        val accounts = retirementAccounts.map {
            when (it.accountId) {
                ACCOUNT_401K, ACCOUNT_ROTH -> it.copy(personId = PERSON_MATT)
                ACCOUNT_IRA -> it.copy(personId = PERSON_KELLY, itemStatus = ConnectionStatus.NeedsReauth, balanceDate = Instant.parse("2026-11-20T15:00:00Z"))
                else -> it
            }
        }
        Retirement(
            RetirementSettings(),
            listOf(
                retirementMatt.copy(
                    balanceSource = RetirementBalanceSource.Linked, balanceUpdatedAt = Instant.parse("2026-11-27T15:00:00Z"),
                    growsFrom = Instant.parse("2026-11-27T15:00:00Z"),
                    accountIds = listOf(ACCOUNT_401K, ACCOUNT_ROTH),
                ),
                retirementKelly.copy(
                    balanceSource = RetirementBalanceSource.Paused, balanceUpdatedAt = Instant.parse("2026-11-20T15:00:00Z"),
                    growsFrom = Instant.parse("2026-11-20T15:00:00Z"),
                    paused = RetirementPaused(RetirementPauseReason.Reauth, ACCOUNT_IRA, ITEM_VANGUARD, "Vanguard", "IRA ••5521"),
                    accountIds = listOf(ACCOUNT_IRA),
                ),
            ),
            eligibleAccounts = accounts,
        )
    }

    // ---------- Account & devices (this app runs on the Pixel, or the iPhone with thisDevice = Ios) ----------
    private val onIos = thisDevice == com.qualityspend.shared.auth.DevicePlatform.Ios
    val me = Me(userId = "user-matt", email = "matt@example.com", displayName = "Matt", deviceId = if (onIos) DEVICE_IPHONE else DEVICE_PIXEL)
    val devices: List<Device> = listOf(
        Device(DEVICE_PIXEL, "Pixel 9", "android", if (onIos) now - 3.hours else now, current = !onIos),
        Device(DEVICE_IPHONE, "iPhone", "ios", if (onIos) now else now - 3.hours, current = onIos),
        Device(DEVICE_CHROME, "Chrome on Mac", "web", now - 1.minutes, current = false),
        // A pile of browsers (a cleared profile makes a new device) and a second Android: Signed-in devices groups them.
        Device(DEVICE_CHROME_OLD, "Chrome on Mac", "web", now - 12.days, current = false),
        Device(DEVICE_SAFARI, "Safari on iPhone", "web", now - 3.days, current = false),
        Device(DEVICE_FIREFOX, "Firefox on Windows", "web", now - 41.days, current = false),
        Device(DEVICE_TABLET, "Pixel Tablet", "android", now - 3.days, current = false),
    )

    // ---------- Family (Matt owns it; Kelly joined Nov 20; Sam's invite expires in 6 days) ----------
    private val kellyJoined = Instant.parse("2026-11-20T18:00:00Z")
    /** Matt's view (the default): owner, one member, one pending invite. */
    val family = Family(
        role = FamilyRole.Owner,
        owner = FamilyPerson(me.userId, "Matt", "matt@example.com", isYou = true),
        members = listOf(FamilyMember(FAMILY_KELLY, "Kelly", "kelly@example.com", kellyJoined, isYou = false)),
        invites = listOf(FamilyInvite(INVITE_SAM, "sam@example.com", now + 6.days + 5.hours)),
    )
    /** Kelly's view: a member of Matt's family (no invites shown to members). */
    val memberFamily = Family(
        role = FamilyRole.Member,
        owner = FamilyPerson(me.userId, "Matt", "matt@example.com", isYou = false),
        members = listOf(FamilyMember(FAMILY_KELLY, "Kelly", "kelly@example.com", kellyJoined, isYou = true)),
        invites = emptyList(),
    )
    /** Matt alone: nobody joined, nothing pending. */
    /** Upcoming (Overview card, Upcoming screen, series sheet): [FakeUpcoming]'s series as of [today]. */
    val upcoming: com.qualityspend.shared.model.UpcomingList by lazy { FakeUpcoming.list(today) }

    val soloFamily = Family(FamilyRole.Owner, FamilyPerson(me.userId, "Matt", "matt@example.com", isYou = true), emptyList(), emptyList())

    companion object {
        const val CAT_GROCERIES = "cat-groceries"
        const val CAT_DINING = "cat-dining"
        const val CAT_GAS = "cat-gas"
        const val CAT_HOUSEHOLD = "cat-household"
        const val CAT_KIDS = "cat-kids"
        const val CAT_ENTERTAINMENT = "cat-entertainment"
        const val CAT_SHOPPING = "cat-shopping"
        const val LABEL_KIDS = "label-kids"
        const val LABEL_REIMBURSABLE = "label-reimbursable"
        const val ITEM_BCU = "item-bcu"
        const val ITEM_SAMPLE = "item-sample"
        const val ACCOUNT_BCU = "acc-bcu-4417"
        const val ACCOUNT_SAMPLE = "acc-sample-0000"
        const val ITEM_529 = "item-529"
        const val ITEM_VANGUARD = "item-vanguard"
        /** Fake banks' logo URLs (BCU, Sample bank; the 529 plans have none). Snapshot tests preload placeholder monograms. */
        const val LOGO_BCU = "/v1/institutions/ins_900001/logo?v=5c1e0b7d9a2f4e60"
        const val LOGO_SAMPLE = "/v1/institutions/ins_900002/logo?v=a83d22c4f0b19e57"
        const val ACCOUNT_KIDS_529 = "acc-529-5521"
        const val ACCOUNT_SAM_529 = "acc-529-7710"
        const val ACCOUNT_BCU_CHECKING = "acc-bcu-checking-0921"
        const val GOAL_COUCH = "goal-couch"
        const val GOAL_TRIP = "goal-trip"
        const val PERSON_MATT = "person-matt"
        const val PERSON_KELLY = "person-kelly"
        const val ACCOUNT_401K = "acc-fidelity-401k"
        const val ACCOUNT_ROTH = "acc-vanguard-roth"
        const val ACCOUNT_IRA = "acc-vanguard-ira"
        const val ACCOUNT_EMPOWER = "acc-empower"
        const val PAYER_ACME = "acme corp payroll"
        const val RULE_HOLIDAY = "rule-holiday"
        const val RULE_SCHOOLS = "rule-schools"
        const val RULE_COSTCO = "rule-costco"
        const val DEVICE_PIXEL = "device-pixel"
        const val DEVICE_IPHONE = "device-iphone"
        const val DEVICE_CHROME = "device-chrome"
        const val DEVICE_CHROME_OLD = "device-chrome-old"
        const val DEVICE_SAFARI = "device-safari"
        const val DEVICE_FIREFOX = "device-firefox"
        const val DEVICE_TABLET = "device-tablet"
        const val FAMILY_KELLY = "user-kelly"
        const val INVITE_SAM = "invite-sam"
        /** Every invite the fake creates gets this code ("K7MP-2QXR"), so snapshots don't change. */
        const val INVITE_CODE = "K7MP2QXR"
    }
}

/** Sample color slots like the server's: the 6 biggest by spending (here, November's) get 0..5, the rest share "Other". */
internal fun List<BudgetLine>.withColorSlots(rank: List<BudgetLine> = this): List<BudgetLine> {
    val slots = rank.filter { it.spent.cents > 0 }.sortedByDescending { it.spent.cents }.take(CategoryColors.SLOTS)
        .withIndex().associate { (i, l) -> l.categoryId to i }
    return map { it.copy(colorSlot = slots[it.categoryId]) }
}

