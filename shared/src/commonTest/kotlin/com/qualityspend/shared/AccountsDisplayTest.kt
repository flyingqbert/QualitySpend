package com.qualityspend.shared

import com.qualityspend.shared.display.AccountGroup
import com.qualityspend.shared.display.AccountsDisplay
import com.qualityspend.shared.display.accountGroups
import com.qualityspend.shared.display.group
import com.qualityspend.shared.display.BankLogoModel
import com.qualityspend.shared.display.BanksTone
import com.qualityspend.shared.display.PinnedBank
import com.qualityspend.shared.model.Account
import com.qualityspend.shared.model.Connection
import com.qualityspend.shared.model.ConnectionStatus
import com.qualityspend.shared.prefs.BanksExpandedStore
import com.qualityspend.shared.prefs.BanksScreen
import com.qualityspend.shared.prefs.MemoryBanksExpandedStore
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.days
import kotlin.time.Duration.Companion.hours
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Instant

/** Accounts' sentences (Android's AccountsUiState labels, web Accounts; iOS later). */
class AccountsDisplayTest {
    @Test fun `active summary and manage name count accounts`() {
        assertEquals("1 of 1 account active", AccountsDisplay.activeSummary(1, 1))
        assertEquals("4 of 9 accounts active", AccountsDisplay.activeSummary(4, 9))
        assertEquals("Manage Plaid accounts, 4 of 9 active", AccountsDisplay.manageLabel(4, 9))
    }

    @Test fun `plaid link results`() {
        assertEquals("Linked Baxter Credit Union. Transactions appear here and on your other devices within a few minutes.", AccountsDisplay.linked("Baxter Credit Union"))
        assertEquals("Linked your bank. Transactions appear here and on your other devices within a few minutes.", AccountsDisplay.linked(null))
    }

    @Test fun `row and control names`() {
        assertEquals("Sync now: check BCU Visa Signature ••4417 for new transactions", AccountsDisplay.syncLabel("BCU Visa Signature ••4417"))
        assertEquals("Show Checking ••0000 in QualitySpend", AccountsDisplay.showLabel("Checking ••0000"))
        assertEquals("Credit card · Not in Overview", AccountsDisplay.notInOverview("Credit card"))
        assertEquals("Your bank reports $5,000.00. Enter a different limit to use yours instead.", AccountsDisplay.creditLimitHelp("$5,000.00"))
        assertEquals("Your bank doesn't report a limit. Enter it to see how much credit is left.", AccountsDisplay.creditLimitHelp(null))
    }

    private fun acc(id: String, type: String, subtype: String?) = Account(id, id, null, type, subtype)

    @Test fun `version line names the version and the build`() {
        assertEquals("Version 0.1.0 (292)", AccountsDisplay.versionText("0.1.0", "292"))
        assertEquals("Version 0.1.0 (02754a6)", AccountsDisplay.versionText("0.1.0", "02754a6"))
        assertEquals("Version 0.1.0", AccountsDisplay.versionText("0.1.0", null))
        assertEquals("Version 0.1.0", AccountsDisplay.versionText("0.1.0", " "))
    }

    @Test fun `each account type lands in its group`() {
        assertEquals(AccountGroup.CardsAndLoans, acc("a", "credit", "credit card").group)
        assertEquals(AccountGroup.CardsAndLoans, acc("a", "loan", "auto").group)
        assertEquals(AccountGroup.CardsAndLoans, acc("a", "loan", "mortgage").group)
        assertEquals(AccountGroup.CheckingAndSavings, acc("a", "depository", "checking").group)
        assertEquals(AccountGroup.CheckingAndSavings, acc("a", "depository", "Savings").group)
        assertEquals(AccountGroup.CheckingAndSavings, acc("a", "depository", "money market").group)
        assertEquals(AccountGroup.CheckingAndSavings, acc("a", "depository", null).group)
        assertEquals(AccountGroup.Plans529, acc("a", "investment", "529").group)
        assertEquals(AccountGroup.Other, acc("a", "depository", "hsa").group)
        assertEquals(AccountGroup.Other, acc("a", "investment", "brokerage").group)
        assertEquals(AccountGroup.Retirement, acc("a", "investment", "401k").group)
        assertEquals(AccountGroup.Retirement, acc("a", "investment", "Roth").group)
        assertEquals(AccountGroup.Retirement, acc("a", "brokerage", "ira").group)
        assertEquals(AccountGroup.Other, acc("a", "investment", "other").group)
        assertEquals(AccountGroup.Other, acc("a", "investment", null).group)
    }

    @Test fun `groups come in screen order, keep row order and skip empty groups`() {
        val list = listOf(acc("chk", "depository", "checking"), acc("visa", "credit", "credit card"), acc("sav", "depository", "savings"), acc("hsa", "depository", "hsa"))
        val groups = accountGroups(list) { it }!!
        assertEquals(listOf(AccountGroup.CardsAndLoans, AccountGroup.CheckingAndSavings, AccountGroup.Other), groups.map { it.group })
        assertEquals(listOf("chk", "sav"), groups[1].items.map { it.id })
        assertEquals(listOf("1 account", "2 accounts", "1 account"), groups.map { it.countText })
    }

    @Test fun `one group only shows no headings`() {
        assertEquals(null, accountGroups(listOf(acc("a", "depository", "checking"), acc("b", "depository", "savings"))) { it })
        assertEquals(null, accountGroups(emptyList<Account>()) { it })
    }

    // ---------- Connected banks summary (2+ connections) ----------

    private val now = Instant.parse("2026-12-07T15:00:00Z")

    private fun bank(
        id: String,
        status: ConnectionStatus = ConnectionStatus.Connected,
        syncedAgo: kotlin.time.Duration? = 5.minutes,
        historyPending: Boolean = false,
    ) = Connection(id, "Bank $id", status, syncedAgo?.let { now - it }, historyPending, listOf(Account("acc-$id", "Card $id", id.takeLast(4), "credit", "credit card")))

    private fun summary(vararg c: Connection, owner: Boolean = true, syncing: Boolean = false) =
        AccountsDisplay.banksSummary(c.toList(), owner, syncing, now)

    @Test fun `titles and attention counts`() {
        assertEquals("2 banks connected", AccountsDisplay.banksTitle(2))
        assertEquals("3 banks connected", AccountsDisplay.banksTitle(3))
        assertEquals("1 of 3 needs attention", AccountsDisplay.banksAttention(1, 3))
        assertEquals("2 of 3 need attention", AccountsDisplay.banksAttention(2, 3))
        assertEquals("3 of 3 need attention", AccountsDisplay.banksAttention(3, 3))
    }

    @Test fun `no summary for 0 or 1 bank`() {
        assertNull(summary())
        assertNull(summary(bank("a")))
        assertNull(summary(bank("a", ConnectionStatus.NeedsReauth)))
    }

    @Test fun `two banks all fine`() {
        val s = summary(bank("a"), bank("b"))!!
        assertEquals("2 banks connected", s.title)
        assertEquals(BanksTone.Connected, s.tone)
        assertEquals("Connected", s.status)
        assertEquals("synced 5 min ago", s.detail)
        assertEquals("2 banks connected. Connected, synced 5 min ago", s.accessibilityLabel)
        assertEquals(emptyList(), s.pinned)
        assertTrue(s.showFix)
        assertEquals(0, s.ownerNoteCount)
        assertTrue(s.showSyncAll)
        assertTrue(summary(bank("a"), bank("b", ConnectionStatus.NeedsReauth), owner = false)!!.showSyncAll)
        assertFalse(summary(bank("a", ConnectionStatus.NeedsReauth), bank("b", ConnectionStatus.NeedsReauth))!!.showSyncAll)
    }

    @Test fun `the oldest sync wins`() {
        val s = summary(bank("a", syncedAgo = 5.minutes), bank("b", syncedAgo = 3.hours), bank("c", syncedAgo = 1.minutes))!!
        assertEquals("3 banks connected", s.title)
        assertEquals("synced 3 hours ago", s.detail)
        assertEquals("3 banks connected. Connected, synced 3 hours ago", s.accessibilityLabel)
    }

    @Test fun `the oldest Plaid check wins once every bank has one`() {
        val a = bank("a").copy(bankCheckedAt = now - 2.hours)
        val b = bank("b").copy(bankCheckedAt = now - 13.hours)
        assertEquals("updated 13 hours ago", summary(a, b)!!.detail)
        assertEquals("2 banks connected. Connected, updated 13 hours ago", summary(a, b)!!.accessibilityLabel)
        assertEquals("synced 5 min ago", summary(a, bank("c"))!!.detail) // one without: our own sync times
        assertEquals("updated 2 hours ago", summary(a, b.copy(status = ConnectionStatus.NeedsReauth))!!.detail)
    }

    @Test fun `a never synced bank doesn't hide behind a fresh or stale one`() {
        assertEquals("not synced yet", summary(bank("a", syncedAgo = 1.minutes), bank("b", syncedAgo = null))!!.detail)
        assertEquals("not synced yet", summary(bank("a", syncedAgo = 3.days), bank("b", syncedAgo = null))!!.detail)
    }

    @Test fun `history pending beats not synced yet and a sync time`() {
        assertEquals("syncing history…", summary(bank("a", syncedAgo = null), bank("b", historyPending = true))!!.detail)
        assertEquals("syncing history…", summary(bank("a"), bank("b", historyPending = true))!!.detail)
    }

    @Test fun `re-auth banks are ignored in the detail`() {
        val s = summary(bank("a", syncedAgo = 2.hours), bank("b", ConnectionStatus.NeedsReauth, syncedAgo = null, historyPending = true))!!
        assertEquals("synced 2 hours ago", s.detail)
        assertEquals("synced 2 hours ago", summary(bank("a", syncedAgo = 2.hours), bank("b", ConnectionStatus.NeedsReauth, syncedAgo = 9.days))!!.detail)
    }

    @Test fun `one of three needs re-auth, owner`() {
        val s = summary(bank("a"), bank("b", ConnectionStatus.NeedsReauth), bank("c"))!!
        assertEquals(BanksTone.Attention, s.tone)
        assertEquals("1 of 3 needs attention", s.status)
        assertEquals("synced 5 min ago", s.detail)
        assertEquals("3 banks connected. 1 of 3 needs attention, synced 5 min ago", s.accessibilityLabel)
        assertEquals(listOf(PinnedBank("b", "Card b ••b", "Fix connection for Card b ••b")), s.pinned)
        assertTrue(s.showFix)
        assertEquals(0, s.ownerNoteCount)
    }

    @Test fun `two of three need re-auth, member, pinned in order`() {
        val s = summary(bank("a", ConnectionStatus.NeedsReauth), bank("b"), bank("c", ConnectionStatus.NeedsReauth), owner = false)!!
        assertEquals("2 of 3 need attention", s.status)
        assertEquals(listOf("a", "c"), s.pinned.map { it.id })
        assertFalse(s.showFix)
        assertEquals(2, s.ownerNoteCount)
        assertEquals(1, summary(bank("a", ConnectionStatus.NeedsReauth), bank("b"), owner = false)!!.ownerNoteCount)
    }

    @Test fun `syncing never hides re-auth`() {
        val s = summary(bank("a"), bank("b", ConnectionStatus.NeedsReauth), bank("c", syncedAgo = null), syncing = true)!!
        assertEquals(BanksTone.Attention, s.tone)
        assertEquals("1 of 3 needs attention", s.status)
        assertEquals("syncing…", s.detail)
        assertEquals("3 banks connected. 1 of 3 needs attention, syncing…", s.accessibilityLabel)
        val fine = summary(bank("a"), bank("b", historyPending = true), syncing = true)!!
        assertEquals("Connected", fine.status)
        assertEquals("syncing…", fine.detail)
    }

    @Test fun `every bank needs re-auth leaves no detail`() {
        val s = summary(bank("a", ConnectionStatus.NeedsReauth), bank("b", ConnectionStatus.NeedsReauth), bank("c", ConnectionStatus.NeedsReauth))!!
        assertEquals("3 of 3 need attention", s.status)
        assertNull(s.detail)
        assertEquals("3 banks connected. 3 of 3 need attention", s.accessibilityLabel)
        assertEquals(3, s.pinned.size)
    }

    @Test fun `banks expanded store defaults to collapsed and keeps screens apart`() = runTest {
        assertEquals("banks_expanded", BanksExpandedStore.PREF_KEY)
        assertEquals(listOf("overview", "accounts"), BanksScreen.entries.map { it.id })
        val store = MemoryBanksExpandedStore()
        assertFalse(store.isExpanded(BanksScreen.Overview).first())
        assertFalse(store.isExpanded(BanksScreen.Accounts).first())
        store.setExpanded(BanksScreen.Accounts, true)
        assertTrue(store.isExpanded(BanksScreen.Accounts).first())
        assertFalse(store.isExpanded(BanksScreen.Overview).first())
        store.setExpanded(BanksScreen.Accounts, false)
        assertFalse(store.isExpanded(BanksScreen.Accounts).first())
        assertTrue(MemoryBanksExpandedStore(setOf(BanksScreen.Overview)).isExpanded(BanksScreen.Overview).first())
    }

    @Test fun sortConnectionsPutsReauthFirstAndBanksSummarySortsItself() {
        val now = kotlin.time.Instant.parse("2026-11-28T21:00:00Z")
        fun c(id: String, reauth: Boolean) = Connection(id, id, if (reauth) ConnectionStatus.NeedsReauth else ConnectionStatus.Connected, now, false, emptyList())
        val list = listOf(c("a", false), c("b", true), c("c", false), c("d", true))
        assertEquals(listOf("b", "d", "a", "c"), AccountsDisplay.sortConnections(list).map { it.id })
        // Unsorted in, same summary as sorted in.
        assertEquals(
            AccountsDisplay.banksSummary(AccountsDisplay.sortConnections(list), true, false, now),
            AccountsDisplay.banksSummary(list, true, false, now),
        )
        assertEquals(listOf("d", "b"), AccountsDisplay.banksSummary(list.reversed(), true, false, now)!!.pinned.map { it.id })
    }

    private fun logo(brandColor: String?, logoUrl: String? = "/v1/institutions/ins_1/logo?v=abc") =
        AccountsDisplay.bankLogo(Connection("i", "Bank", ConnectionStatus.Connected, null, false, emptyList(), logoUrl = logoUrl, brandColor = brandColor))

    @Test fun `no logo url means no logo tile, whatever the color`() {
        assertNull(logo(null, logoUrl = null))
        assertNull(logo("#0B5FA5", logoUrl = null))
    }

    @Test fun `brand color at 12 percent over white, rounded per channel`() {
        assertEquals(BankLogoModel("/v1/institutions/ins_1/logo?v=abc", 0xFFE2ECF4, hairline = false), logo("#0B5FA5"))
        assertEquals("#E2ECF4", logo("#0b5fa5")!!.tileHex)
        assertEquals("#E0E0E0", logo("#000000")!!.tileHex)
        assertEquals("#FFFFFF", logo("#FFFFFF")!!.tileHex)
        // 254.52 → 255, 254.4 → 254, 253.8 → 254 (no exact halves exist: 0.12 × d is never x.5).
        assertEquals("#FFFEFE", logo("#FBFAF9")!!.tileHex)
        // 252.48 → 252, 239.76 → 240.
        assertEquals("#FCF0FF", logo("#EA80FF")!!.tileHex)
    }

    @Test fun `a near-white plate (every channel at least F8) gets the hairline, anything darker doesn't`() {
        assertTrue(logo("#FFFFFF")!!.hairline)
        assertTrue(logo("#FBFAF9")!!.hairline)
        assertEquals(BankLogoModel("/v1/institutions/ins_1/logo?v=abc", 0xFFF8F8F8, hairline = true), logo("#C1C1C1"))
        // One channel at F7 is enough to show the plate's edge without it.
        assertEquals(BankLogoModel("/v1/institutions/ins_1/logo?v=abc", 0xFFF7F8F8, hairline = false), logo("#C0C1C1"))
        assertFalse(logo("#0B5FA5")!!.hairline)
        assertFalse(logo("#EA80FF")!!.hairline)
    }

    @Test fun `no or malformed brand color gives a white plate with a hairline`() {
        val white = BankLogoModel("/v1/institutions/ins_1/logo?v=abc", 0xFFFFFFFF, hairline = true)
        assertEquals(white, logo(null))
        listOf("", "0B5FA5", "#0B5FA", "#0B5FA5FF", "#GGGGGG", "#fff").forEach { assertEquals(white, logo(it), it) }
    }

    @Test fun `pinned re-auth banks carry their logo`() {
        val now = Instant.parse("2026-11-28T21:00:00Z")
        val withLogo = Connection("b", "B", ConnectionStatus.NeedsReauth, now, false, emptyList(), logoUrl = "/v1/institutions/ins_2/logo?v=1", brandColor = "#000000")
        val plain = Connection("a", "A", ConnectionStatus.Connected, now, false, emptyList())
        val pinned = AccountsDisplay.banksSummary(listOf(plain, withLogo), true, false, now)!!.pinned.single()
        assertEquals(AccountsDisplay.bankLogo(withLogo), pinned.logo)
        assertEquals("#E0E0E0", pinned.logo!!.tileHex)
    }
}
