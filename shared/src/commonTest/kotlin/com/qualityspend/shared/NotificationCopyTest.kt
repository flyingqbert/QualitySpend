package com.qualityspend.shared

import com.qualityspend.shared.display.NotificationCopy
import com.qualityspend.shared.display.NotificationCopy.ReviewEntry
import com.qualityspend.shared.display.NotificationCopy.UpcomingEntry
import com.qualityspend.shared.display.NotificationText
import com.qualityspend.shared.model.UpcomingDateKind
import kotlinx.datetime.LocalDate
import kotlinx.datetime.YearMonth
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** Every notification string (design/push-notifications/events.md §2, §11; delivery.md §5). */
class NotificationCopyTest {
    private val december = YearMonth(2026, 12)
    private val dec16 = LocalDate(2026, 12, 16)

    @Test fun `over budget`() {
        val t = NotificationCopy.overBudget("Groceries", 64218, 60000, december)
        assertEquals("Groceries is over by $42.18", t.title)
        assertEquals("$642.18 spent of $600.00 in December.", t.body)
        assertEquals("Over budget", t.publicTitle)
        assertNull(t.publicBody)
        assertEquals("Mute Groceries for this month", t.action)
    }

    @Test fun `the warning counts the days left, and says so on the last day`() {
        val t = NotificationCopy.budgetWarn("Groceries", 82, 10840, december, dec16)
        assertEquals("Groceries is at 82% of its budget", t.title)
        assertEquals("$108.40 left for December, 15 days to go.", t.body)
        assertEquals("Budget warning", t.publicTitle)
        assertEquals("$108.40 left for December, 1 day to go.", NotificationCopy.budgetWarn("G", 82, 10840, december, LocalDate(2026, 12, 30)).body)
        assertEquals("$108.40 left for December. Last day of the month.", NotificationCopy.budgetWarn("G", 82, 10840, december, LocalDate(2026, 12, 31)).body)
    }

    @Test fun `combined E1 for 2, 3, 4 and 5 or more names`() {
        val two = NotificationCopy.budgetMany(listOf("Groceries", "Dining out"), anyWarn = false)
        assertEquals("2 categories went over budget", two.title)
        assertEquals("Groceries and Dining out.", two.body)
        assertEquals("Mute all for this month", two.action)
        assertEquals("Groceries, Dining out and Gas.", NotificationCopy.budgetMany(listOf("Groceries", "Dining out", "Gas"), false).body)
        assertEquals("A, B, C and D.", NotificationCopy.budgetMany(listOf("A", "B", "C", "D"), false).body)
        val five = NotificationCopy.budgetMany(listOf("Groceries", "Dining out", "Gas", "Fun", "Home"), anyWarn = true)
        assertEquals("5 categories went over or near budget", five.title)
        assertEquals("Groceries, Dining out, Gas and 2 more.", five.body)
    }

    @Test fun `the mute label at 14 and 15 characters, and the iOS labels`() {
        assertEquals("Mute Fourteen chars for this month", NotificationCopy.muteAction("Fourteen chars"))
        assertEquals("Mute for this month", NotificationCopy.muteAction("Fifteen chars!!"))
        assertEquals("Mute for this month", NotificationCopy.muteActionIos(many = false))
        assertEquals("Mute all for this month", NotificationCopy.muteActionIos(many = true))
    }

    @Test fun `mute confirmation, failure and progress strings`() {
        assertEquals("Groceries muted for December" to "No more Groceries budget alerts this month.", NotificationCopy.muteDone("Groceries", december))
        assertEquals("3 categories muted for December" to "No more budget alerts for them this month.", NotificationCopy.muteAllDone(3, december))
        assertEquals("Couldn't mute Groceries", NotificationCopy.muteFailed("Groceries"))
        assertEquals("Couldn't mute 3 categories", NotificationCopy.muteAllFailed(3))
        assertEquals("Muting Groceries…", NotificationCopy.muting("Groceries"))
        assertEquals("Muting 3 categories…", NotificationCopy.mutingAll(3))
        assertEquals("Unmuting Groceries…", NotificationCopy.unmuting("Groceries"))
        assertEquals("Couldn't undo the mute", NotificationCopy.UNDO_FAILED)
    }

    @Test fun `re-auth, soon, and two connections at one bank`() {
        val t = NotificationCopy.reauth("BCU", null, soon = false)
        assertEquals("BCU needs re-auth", t.title)
        assertEquals("Sign in to your bank again so purchases keep syncing.", t.body)
        assertEquals("Bank connection", t.publicTitle)
        assertEquals("A bank needs re-auth.", t.publicBody)
        assertEquals("Fix connection", t.action)
        val soon = NotificationCopy.reauth("BCU", NotificationCopy.endingIn("4417", card = true), soon = true)
        assertEquals("BCU, card ending in 4417 needs re-auth soon", soon.title)
        assertEquals("Sign in to your bank again before it stops syncing.", soon.body)
        assertEquals("account ending in 0000", NotificationCopy.endingIn("0000", card = false))
    }

    private fun entry(
        merchant: String, cents: Long, varies: Boolean = false, kind: UpcomingDateKind = UpcomingDateKind.Single,
        expected: LocalDate? = null, earliest: LocalDate? = expected, latest: LocalDate? = expected,
    ) = UpcomingEntry(merchant, cents, varies, kind, expected, earliest, latest)

    @Test fun `one upcoming charge, for each date kind`() {
        val netflix = NotificationCopy.upcoming(listOf(entry("Netflix", 1549, expected = LocalDate(2026, 12, 17))), dec16)
        assertEquals("Netflix, $15.49", netflix.title)
        assertEquals("Expected Thursday, Dec 17.", netflix.body)
        assertEquals("Upcoming charge", netflix.publicTitle)
        assertNull(netflix.action)

        fun body(e: UpcomingEntry) = NotificationCopy.upcoming(listOf(e), dec16).body
        val range = entry("Xcel Energy", 8400, true, UpcomingDateKind.Range, LocalDate(2026, 12, 18), LocalDate(2026, 12, 16), LocalDate(2026, 12, 19))
        assertEquals("Xcel Energy, about $84.00", NotificationCopy.upcoming(listOf(range), dec16).title)
        assertEquals("Expected Dec 16 to 19.", body(range))
        assertEquals("Expected Dec 30 to Jan 2.", body(range.copy(earliest = LocalDate(2026, 12, 30), latest = LocalDate(2027, 1, 2))))
        assertEquals("Expected around Dec 18.", body(range.copy(dateKind = UpcomingDateKind.Around)))
        assertEquals("Expected by Dec 19.", body(range.copy(dateKind = UpcomingDateKind.By)))
        assertEquals("Expected today.", body(entry("X", 100, expected = dec16)))
    }

    @Test fun `several upcoming charges collapse into one, with a line each`() {
        val t = NotificationCopy.upcoming(
            listOf(
                entry("Xcel Energy", 8400, true, UpcomingDateKind.Range, LocalDate(2026, 12, 18), LocalDate(2026, 12, 16), LocalDate(2026, 12, 19)),
                entry("Netflix", 1549, expected = LocalDate(2026, 12, 17)),
                entry("AT&T", 12000, expected = LocalDate(2026, 12, 18)),
            ),
            dec16,
        )
        assertEquals("3 charges coming up", t.title)
        assertEquals("Xcel Energy, Netflix and AT&T, about $219.49 in all.", t.body)
        assertEquals("3 upcoming charges", t.publicTitle)
        assertEquals(
            listOf("Xcel Energy, about $84.00, Dec 16 to 19", "Netflix, $15.49, Thursday, Dec 17", "AT&T, $120.00, Friday, Dec 18"),
            t.lines,
        )
        val fixed = NotificationCopy.upcoming(listOf(entry("A", 100, expected = dec16), entry("B", 200, expected = dec16)), dec16)
        assertEquals("A and B, $3.00 in all.", fixed.body)
        val many = NotificationCopy.upcoming((1..8).map { entry("M$it", 100, expected = dec16) }, dec16)
        assertEquals(6, many.lines.size)
    }

    @Test fun `review digest for 1, 2 and more`() {
        val tj = ReviewEntry("Trader Joe's", 4218)
        val shell = ReviewEntry("Shell", 3800)
        assertEquals(NotificationText("1 purchase to review", "Trader Joe's, $42.18.", "Purchases to review"), NotificationCopy.reviewDigest(1, listOf(tj)))
        assertEquals("Trader Joe's, $42.18, and Shell, $38.00.", NotificationCopy.reviewDigest(2, listOf(tj, shell)).body)
        val five = NotificationCopy.reviewDigest(5, listOf(tj, shell))
        assertEquals("5 purchases to review", five.title)
        assertEquals("Newest: Trader Joe's, $42.18, and Shell, $38.00, and 3 more.", five.body)
    }

    @Test fun `channels and iOS categories`() {
        assertEquals(
            listOf("over_budget", "bank_stopped", "bank_soon", "credit_limit", "low_balance", "upcoming", "review"),
            NotificationCopy.channelNames.keys.toList(),
        )
        assertEquals("Near credit limit", NotificationCopy.channelNames["credit_limit"])
        assertEquals("Low balance", NotificationCopy.channelNames["low_balance"])
        assertEquals("When a card passes the alert level set for it.", NotificationCopy.channelDescriptions["credit_limit"])
        assertEquals("When a checking or savings account drops below the level set for it.", NotificationCopy.channelDescriptions["low_balance"])
        assertEquals("Card alert" to "%u card alerts", NotificationCopy.iosCategories["CREDIT_LIMIT"])
        assertEquals("Balance alert" to "%u balance alerts", NotificationCopy.iosCategories["LOW_BALANCE"])
        assertEquals("Bank stopped syncing", NotificationCopy.channelNames["bank_stopped"])
        assertEquals("Budget alert" to "%u budget alerts", NotificationCopy.iosCategories["OVER_BUDGET"])
        assertEquals("Purchases to review" to "%u reminders", NotificationCopy.iosCategories["REVIEW"])
    }

    @Test fun `nothing reads badly aloud`() {
        val all = buildList {
            add(NotificationCopy.overBudget("Groceries", 64218, 60000, december))
            add(NotificationCopy.budgetWarn("Groceries", 82, 10840, december, dec16))
            add(NotificationCopy.budgetMany(listOf("A", "B", "C", "D", "E"), true))
            add(NotificationCopy.reauth("BCU", NotificationCopy.endingIn("4417", true), true))
            add(NotificationCopy.upcoming(listOf(entry("A", 1, true, UpcomingDateKind.Range, dec16, dec16, LocalDate(2027, 1, 2)), entry("B", 2, expected = dec16)), dec16))
            add(NotificationCopy.reviewDigest(4, listOf(ReviewEntry("A", 1), ReviewEntry("B", 2))))
            add(NotificationCopy.nearLimit(NotificationCopy.accountName("BCU", "credit", "credit card", "4417", "BCU Visa"), 50_000, atLimit = false))
            add(NotificationCopy.nearLimit("BCU Visa", 50_000, atLimit = true))
            add(NotificationCopy.lowBalance(NotificationCopy.accountName("BCU", "depository", "checking", "0000", "Checking"), 50000, isOwner = false))
        }
        val words = all.flatMap { listOfNotNull(it.title, it.body, it.publicTitle, it.publicBody, it.action) + it.lines } +
            NotificationCopy.channelNames.values + NotificationCopy.iosCategories.values.flatMap { it.toList() }
        for (w in words) {
            assertFalse("••" in w || "·" in w || "–" in w, w)
        }
    }

    // ---------- E5 / E6 (design/balance-alerts/plan.md §5)

    @Test fun `near credit limit, and at its limit at send time`() {
        assertEquals(
            NotificationText("BCU card ending in 4417 is near its limit", "It has $500 or less of credit left.", "Card alert", "A card is near its limit."),
            NotificationCopy.nearLimit("BCU card ending in 4417", 50_000, atLimit = false),
        )
        assertEquals(
            NotificationText("BCU card ending in 4417 is at its limit", "New charges may be declined.", "Card alert", "A card is near its limit."),
            NotificationCopy.nearLimit("BCU card ending in 4417", 50_000, atLimit = true),
        )
        assertEquals("It has $300.50 or less of credit left.", NotificationCopy.nearLimit("X", 30_050, atLimit = false).body)
    }

    @Test fun `low balance names the level, with the member's wording`() {
        assertEquals(
            NotificationText(
                "BCU checking ending in 0000 is below $500", "A sync brought it under the alert level you set.", "Balance alert",
                "An account is running low.",
            ),
            NotificationCopy.lowBalance("BCU checking ending in 0000", 50_000, isOwner = true),
        )
        assertEquals("A sync brought it under the alert level set for it.", NotificationCopy.lowBalance("X", 50_000, isOwner = false).body)
        assertEquals("X is below $2,500", NotificationCopy.lowBalance("X", 250_000, isOwner = true).title)
        assertEquals("X is below $300.50", NotificationCopy.lowBalance("X", 30_050, isOwner = true).title)
    }

    @Test fun `account names read aloud, and without a mask use the account's name`() {
        assertEquals("BCU card ending in 4417", NotificationCopy.accountName("BCU", "credit", "credit card", "4417", "BCU Visa Signature"))
        assertEquals("BCU checking ending in 0000", NotificationCopy.accountName("BCU", "depository", "checking", "0000", "Checking"))
        assertEquals("BCU savings ending in 1234", NotificationCopy.accountName("BCU", "depository", "savings", "1234", "Savings"))
        assertEquals("BCU account ending in 9", NotificationCopy.accountName("BCU", "depository", "money market", "9", "MM"))
        assertEquals("BCU account ending in 7", NotificationCopy.accountName("BCU", "loan", "home equity", "7", "HELOC"))
        assertEquals("Card ending in 4417", NotificationCopy.accountName(null, "credit", null, "4417", "Visa"))
        assertEquals("BCU Visa Signature", NotificationCopy.accountName("BCU", "credit", "credit card", null, "BCU Visa Signature"))
        assertEquals("Checking", NotificationCopy.accountName("BCU", "depository", "checking", "", "Checking"))
    }

    @Test fun `balance alert copy takes a level and a flag, never a balance`() {
        // The inputs are names, the amounts the owner set (in cents) and flags (events.md §7: alert levels may appear,
        // balances never). A balance would have to come in as one of these; the server passes the account's amount fields only.
        val near = NotificationCopy.nearLimit("A", 75_000, atLimit = false)
        assertTrue("$750" in near.body)
        val low = NotificationCopy.lowBalance("A", 10_000, isOwner = true)
        assertTrue(low.title.endsWith("below $100"))
        // Lock screens show neither a name nor an amount.
        for (t in listOf(near, low)) {
            assertFalse("A" == t.publicTitle || "$" in t.publicTitle || "$" in t.publicBody.orEmpty() || "%" in t.publicBody.orEmpty(), t.publicTitle)
        }
    }
}
