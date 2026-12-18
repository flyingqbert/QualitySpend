package com.qualityspend.shared

import com.qualityspend.shared.repo.addPersonAndLink
import com.qualityspend.shared.display.AmountVisibility
import com.qualityspend.shared.display.RetirementBalanceCaption
import com.qualityspend.shared.display.RetirementBalanceDisplay as D
import com.qualityspend.shared.display.RetirementBalanceOrder
import com.qualityspend.shared.fake.FakeQualitySpendData
import com.qualityspend.shared.fake.FakeQualitySpendData.Companion.ACCOUNT_401K
import com.qualityspend.shared.fake.FakeQualitySpendData.Companion.ACCOUNT_EMPOWER
import com.qualityspend.shared.fake.FakeQualitySpendData.Companion.ACCOUNT_IRA
import com.qualityspend.shared.fake.FakeQualitySpendData.Companion.ACCOUNT_ROTH
import com.qualityspend.shared.fake.FakeQualitySpendData.Companion.PERSON_KELLY
import com.qualityspend.shared.fake.FakeQualitySpendData.Companion.PERSON_MATT
import com.qualityspend.shared.model.ConnectionStatus
import com.qualityspend.shared.model.Money
import com.qualityspend.shared.model.Retirement
import com.qualityspend.shared.model.RetirementBalanceSource
import com.qualityspend.shared.model.RetirementLinkChange
import com.qualityspend.shared.model.RetirementLinkOutcome
import com.qualityspend.shared.model.RetirementLinkStep
import com.qualityspend.shared.model.RetirementPick
import com.qualityspend.shared.model.RetirementUndo
import com.qualityspend.shared.model.RetirementPauseReason
import com.qualityspend.shared.model.RetirementPaused
import com.qualityspend.shared.model.RetirementReleaseKind
import com.qualityspend.shared.model.RetirementReleased
import com.qualityspend.shared.model.withLink
import com.qualityspend.shared.model.withoutLink
import kotlinx.datetime.TimeZone
import kotlin.time.Instant
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** Retirement balances from Plaid: the shared words (design/retirement-balances/plan.md §3, §5, §6). */
class RetirementBalanceDisplayTest {
    private val data = FakeQualitySpendData()
    /** Sat, Nov 28, 2026, 21:00 UTC (the fake data's now). */
    private val now = data.now
    private val zone = TimeZone.UTC
    private val typed = data.retirement
    private val linked = data.retirementLinked

    private fun Retirement.matt() = person(PERSON_MATT)!!
    private fun Retirement.kelly() = person(PERSON_KELLY)!!

    // ---------- dates ----------

    @Test fun `dates say synced unless Plaid gave its own as-of time`() {
        assertEquals("Synced just now", D.syncedText(now, false, now, zone))
        assertEquals("Synced 3 hours ago", D.syncedText(Instant.parse("2026-11-28T18:00:00Z"), false, now, zone))
        assertEquals("Synced yesterday", D.syncedText(Instant.parse("2026-11-27T15:00:00Z"), false, now, zone))
        assertEquals("Synced Nov 2", D.syncedText(Instant.parse("2026-11-02T15:00:00Z"), false, now, zone))
        assertEquals("Balance as of Nov 27", D.syncedText(Instant.parse("2026-11-27T15:00:00Z"), true, now, zone))
        assertEquals("balance as of Nov 27", D.syncedPhrase(Instant.parse("2026-11-27T15:00:00Z"), true, now, zone))
    }

    @Test fun `amounts keep their sign and the ticked total never goes below zero`() {
        assertEquals("−$120.00", D.amount(Money(-12_000)))
        assertEquals("$612,400.12", D.amount(Money(61_240_012)))
        val accounts = typed.eligibleAccounts.map { if (it.accountId == ACCOUNT_401K) it.copy(balance = Money(-12_000)) else it }
        assertEquals(Money.ZERO, D.tickedTotal(accounts, listOf(ACCOUNT_401K)))
        assertEquals(Money(39_530_046 - 12_000), D.tickedTotal(accounts, listOf(ACCOUNT_401K, ACCOUNT_ROTH)))
    }

    // ---------- the Balance sheet ----------

    @Test fun `typed with accounts to offer - the field first with the keyboard up, then the accounts by group`() {
        val s = D.sheet(typed, PERSON_MATT, canEdit = true, ownerName = "Matt", now = now, zone = zone)!!
        assertEquals("Matt's balance", s.title)
        assertEquals("Updated Nov 3, 2026", s.subtitle)
        assertEquals(RetirementBalanceOrder.FieldFirst, s.order)
        assertTrue(s.focusField)
        assertEquals("All retirement accounts, today", s.fieldLabel)
        assertNull(s.fieldHelper)
        assertNull(s.note)
        assertNull(s.total)
        assertTrue(s.showSave)
        assertEquals(listOf("Sync from your accounts", "Not marked as retirement"), s.sections.map { it.header })
        val rows = s.sections.flatMap { it.rows }
        assertEquals(listOf("401(k) ••3318", "Roth IRA ••0912", "IRA ••5521", "Investment ••4402"), rows.map { it.title })
        assertEquals(listOf("Fidelity", "Vanguard", "Vanguard", "Empower"), rows.map { it.subtitle })
        assertEquals("$612,400.12", rows[0].amount)
        assertTrue(rows.none { it.checked } && rows.all { it.checkable })
        assertEquals("401(k) ••3318, Fidelity, $612,400.12", rows[0].spoken)
        assertEquals("Ticked accounts sync this balance. Contributions stay as you typed them.", s.helper)
    }

    @Test fun `typed with nothing to offer - the owner gets the hint, a member today's sheet`() {
        val none = typed.copy(eligibleAccounts = emptyList())
        val owner = D.sheet(none, PERSON_MATT, true, "Matt", now, zone)!!
        assertEquals("Link the bank that holds your 401(k) or IRA in Accounts, and this fills in by itself.", owner.fieldHelper)
        assertTrue(owner.sections.isEmpty())
        assertNull(owner.helper)
        for (r in listOf(none, typed)) {
            val member = D.sheet(r, PERSON_MATT, false, "Matt", now, zone)!!
            assertNull(member.fieldHelper)
            assertTrue(member.sections.isEmpty())
            assertNull(member.helper)
            assertTrue(member.focusField && member.showSave)
        }
    }

    @Test fun `released - the note first, then the accounts above the field, keyboard down`() {
        val unlinked = typed.copy(people = typed.people.map {
            if (it.id == PERSON_MATT) {
                it.copy(balanceUpdatedAt = Instant.parse("2026-11-14T12:00:00Z"), released = RetirementReleased(now, RetirementReleaseKind.Unlinked, "Fidelity"))
            } else it
        })
        val s = D.sheet(unlinked, PERSON_MATT, true, "Matt", now, zone)!!
        assertEquals("Fidelity was unlinked, so this balance is typed in again. It's the last synced balance, from Nov 14.", s.note)
        assertEquals(RetirementBalanceOrder.AccountsFirst, s.order)
        assertFalse(s.focusField)
        assertNull(D.caption(unlinked, unlinked.matt(), now, zone), "no caption once typed")

        val moved = linked.withLink(PERSON_MATT, ACCOUNT_IRA, Instant.parse("2026-11-28T20:00:00Z"))!!.retirement
        assertEquals(
            "IRA ••5521 moved to Matt, so this balance is typed in again. It's the last synced balance, from Nov 20.",
            D.sheet(moved, PERSON_KELLY, true, "Matt", now, zone)!!.note,
        )
        // A member can't tick, so the field stays first.
        assertEquals(RetirementBalanceOrder.FieldFirst, D.sheet(unlinked, PERSON_MATT, false, "Matt", now, zone)!!.order)
    }

    @Test fun `linked - the total, the ticked accounts and Kelly's, no field and no Save`() {
        val s = D.sheet(linked, PERSON_MATT, true, "Matt", now, zone)!!
        assertEquals("Synced yesterday", s.subtitle, "the 401(k) has no as-of time")
        assertEquals(RetirementBalanceSource.Linked, s.source)
        assertNull(s.fieldLabel)
        assertFalse(s.showSave || s.focusField)
        assertEquals("Balance today", s.total!!.label)
        assertEquals("From 2 accounts", s.total!!.detail)
        assertEquals("$1,007,700.58", s.total!!.amount)
        assertEquals("Balance today, $1,007,700.58, from 2 accounts", s.total!!.spoken)
        assertEquals(listOf("Synced accounts", "Not marked as retirement"), s.sections.map { it.header })
        val rows = s.sections.first().rows
        assertEquals(listOf(true, true, false), rows.map { it.checked })
        assertEquals("Fidelity · synced 3 hours ago", rows[0].subtitle)
        assertEquals("Vanguard · balance as of Nov 27", rows[1].subtitle)
        assertEquals("Vanguard · counted for Kelly", rows[2].subtitle)
        assertEquals("IRA ••5521, Vanguard, $416,672.81, counted for Kelly", rows[2].spoken)
        assertEquals("Move to Matt", rows[2].moveAction)
        assertNull(rows[0].moveAction)
        assertEquals("Banks can report investment balances up to a day late. Contributions stay as you typed them.", s.helper)

        // One account: the total names it.
        val one = linked.withoutLink(PERSON_MATT, ACCOUNT_ROTH)!!.retirement
        assertEquals("From 401(k) ••3318", D.sheet(one, PERSON_MATT, true, "Matt", now, zone)!!.total!!.detail)
        assertEquals("Synced 3 hours ago", D.sheet(one, PERSON_MATT, true, "Matt", now, zone)!!.subtitle)
    }

    @Test fun `linked for a member - only the ticked accounts, as plain rows, and who can change them`() {
        val s = D.sheet(linked, PERSON_MATT, false, "Matt", now, zone)!!
        val rows = s.sections.flatMap { it.rows }
        assertEquals(listOf(ACCOUNT_401K, ACCOUNT_ROTH), rows.map { it.accountId })
        assertTrue(rows.none { it.checkable || it.moveAction != null })
        assertEquals("Only Matt can change synced accounts.", s.helper)
    }

    @Test fun `paused on re-auth - the status line, Fix for the owner, Ask the owner for a member, and the prefilled field`() {
        val owner = D.sheet(linked, PERSON_KELLY, true, "Matt", now, zone)!!
        assertEquals("Last synced Nov 20", owner.subtitle)
        assertEquals(RetirementBalanceSource.Paused, owner.source)
        assertEquals(RetirementBalanceOrder.FieldFirst, owner.order)
        assertFalse(owner.focusField)
        assertTrue(owner.showSave)
        assertEquals("Balance until it syncs again", owner.fieldLabel)
        assertEquals("A newer sync replaces this.", owner.fieldHelper)
        val p = owner.paused!!
        assertTrue(p.isReauth)
        assertEquals("Vanguard needs re-auth", p.title)
        assertEquals("Showing the balance from Nov 20. It syncs again once Vanguard is fixed.", p.body)
        assertEquals("Fix Vanguard", p.fixLabel)
        assertEquals("item-vanguard", p.itemId)
        val ira = owner.sections.first().rows.single { it.accountId == ACCOUNT_IRA }
        assertEquals("Vanguard · needs re-auth", ira.subtitle)
        assertTrue(ira.checked)

        val member = D.sheet(linked, PERSON_KELLY, false, "Matt", now, zone)!!
        assertNull(member.paused!!.fixLabel)
        assertEquals("Showing the balance from Nov 20. It syncs again once Vanguard is fixed. Ask Matt to fix it in Accounts.", member.paused!!.body)
        assertTrue(member.showSave, "members can still type a balance")
    }

    @Test fun `paused for the other reasons - one note each, and a hidden account still shows as ticked`() {
        fun pausedAs(reason: RetirementPauseReason, label: String, accounts: (Retirement) -> Retirement = { it }) = accounts(
            linked.copy(people = linked.people.map {
                if (it.id == PERSON_MATT) {
                    it.copy(balanceSource = RetirementBalanceSource.Paused, paused = RetirementPaused(reason, ACCOUNT_ROTH, "item-vanguard", "Vanguard", label))
                } else it
            }),
        )
        val hidden = pausedAs(RetirementPauseReason.Hidden, "Roth IRA ••0912") { r -> r.copy(eligibleAccounts = r.eligibleAccounts.filterNot { it.accountId == ACCOUNT_ROTH }) }
        val h = D.sheet(hidden, PERSON_MATT, true, "Matt", now, zone)!!
        assertEquals("Roth IRA ••0912 is hidden in Accounts. Show it there to sync again.", h.paused!!.title)
        assertTrue(h.paused!!.hiddenIcon && !h.paused!!.isReauth)
        val row = h.sections.first().rows.single { it.accountId == ACCOUNT_ROTH }
        assertEquals("Vanguard · hidden in Accounts", row.subtitle)
        assertTrue(row.checked)
        assertNull(row.amount)

        assertEquals(
            "Vanguard stopped sending Roth IRA ••0912. It syncs again if it comes back.",
            D.sheet(pausedAs(RetirementPauseReason.Missing, "Roth IRA ••0912"), PERSON_MATT, true, "Matt", now, zone)!!.paused!!.title,
        )
        val noBalance = D.sheet(pausedAs(RetirementPauseReason.NoBalance, "Roth IRA ••0912"), PERSON_MATT, true, "Matt", now, zone)!!
        assertEquals("Vanguard didn't send a balance for Roth IRA ••0912. It syncs again when it does.", noBalance.paused!!.title)
        assertEquals("Vanguard · not syncing", noBalance.sections.first().rows.single { it.accountId == ACCOUNT_ROTH }.subtitle)
    }

    // ---------- card caption, settings suffix, TalkBack ----------

    @Test fun `captions, settings suffixes and TalkBack per state, never an amount while masked`() {
        assertNull(D.caption(typed, typed.matt(), now, zone))
        assertNull(D.settingsSuffix(typed.matt(), now, zone))
        assertEquals(RetirementBalanceCaption("Synced yesterday · 2 accounts", false), D.caption(linked, linked.matt(), now, zone))
        val one = linked.withoutLink(PERSON_MATT, ACCOUNT_ROTH)!!.retirement
        assertEquals(RetirementBalanceCaption("Synced 3 hours ago · 401(k) ••3318", false), D.caption(one, one.matt(), now, zone))
        assertEquals(RetirementBalanceCaption("Vanguard needs re-auth", true), D.caption(linked, linked.kelly(), now, zone))
        val asOf = linked.withoutLink(PERSON_MATT, ACCOUNT_401K)!!.retirement
        assertEquals(RetirementBalanceCaption("Balance as of Nov 27 · Roth IRA ••0912", false), D.caption(asOf, asOf.matt(), now, zone))
        assertEquals("Balance as of Nov 27", D.sheet(asOf, PERSON_MATT, true, "Matt", now, zone)!!.subtitle)
        val otherPause = linked.copy(people = linked.people.map {
            if (it.id == PERSON_KELLY) it.copy(paused = it.paused!!.copy(reason = RetirementPauseReason.Missing)) else it
        })
        assertEquals(RetirementBalanceCaption("Not syncing · last synced Nov 20", false), D.caption(otherPause, otherPause.kelly(), now, zone))

        assertEquals("synced yesterday", D.settingsSuffix(linked.matt(), now, zone))
        assertEquals("synced 3 hours ago", D.settingsSuffix(one.matt(), now, zone))
        assertEquals("Vanguard needs re-auth", D.settingsSuffix(linked.kelly(), now, zone))
        assertEquals("not syncing", D.settingsSuffix(otherPause.kelly(), now, zone))

        assertEquals(
            "Matt's balance today $612,400.12, synced 3 hours ago from 401(k) ••3318. Open",
            D.cardDescription(one, one.matt(), now, zone, AmountVisibility.Shown),
        )
        assertEquals(
            "Matt's balance today hidden, synced yesterday from 2 accounts. Open",
            D.cardDescription(linked, linked.matt(), now, zone, AmountVisibility.Hidden),
        )
        assertEquals(
            "Kelly's balance today $416,672.81, Vanguard needs re-auth, last synced Nov 20. Update",
            D.cardDescription(linked, linked.kelly(), now, zone, AmountVisibility.Shown),
        )
        assertEquals(
            "Matt's balance today hidden, updated Nov 3, 2026. Update",
            D.cardDescription(typed, typed.matt(), now, zone, AmountVisibility.Hidden),
        )
        for (r in listOf(typed, linked, one, otherPause)) for (p in r.people) {
            val text = D.cardDescription(r, p, now, zone, AmountVisibility.Hidden) + D.caption(r, p, now, zone)?.text + D.settingsSuffix(p, now, zone)
            assertFalse("$" in text, text)
        }
    }

    // ---------- snackbars ----------

    @Test fun `snackbars name both people on a move, and say when a balance is typed in again`() {
        // A move that takes Kelly's last account.
        val move = linked.withLink(PERSON_MATT, ACCOUNT_IRA, now)!!
        assertEquals(RetirementLinkChange(PERSON_KELLY, PERSON_KELLY), move.change)
        assertEquals("IRA ••5521 moved to Matt. Kelly's balance is typed in again.", D.snackbar(move.retirement, PERSON_MATT, ACCOUNT_IRA, move.change))
        // Kelly keeps another account: only the move.
        val twoForKelly = linked.withLink(PERSON_KELLY, ACCOUNT_EMPOWER, now)!!.retirement
        val keep = twoForKelly.withLink(PERSON_MATT, ACCOUNT_IRA, now)!!
        assertEquals(RetirementLinkChange(PERSON_KELLY, null), keep.change)
        assertEquals("IRA ••5521 moved to Matt.", D.snackbar(keep.retirement, PERSON_MATT, ACCOUNT_IRA, keep.change))
        // Unticking the last account.
        val one = linked.withoutLink(PERSON_MATT, ACCOUNT_ROTH)!!.retirement
        val off = one.withoutLink(PERSON_MATT, ACCOUNT_401K)!!
        assertEquals("Matt's balance is typed in again.", D.snackbar(off.retirement, PERSON_MATT, ACCOUNT_401K, off.change))
        assertEquals(RetirementBalanceSource.Typed, off.retirement.matt().balanceSource)
        assertNull(off.retirement.matt().released, "unticking leaves no note")
        assertEquals(Money(61_240_012), off.retirement.matt().balance)
        // A plain tick says nothing.
        val tick = typed.withLink(PERSON_MATT, ACCOUNT_401K, now)!!
        assertNull(D.snackbar(tick.retirement, PERSON_MATT, ACCOUNT_401K, tick.change))
    }

    @Test fun `the optimistic link works the totals out like the server`() {
        val r = typed.withLink(PERSON_MATT, ACCOUNT_401K, now)!!.retirement.withLink(PERSON_MATT, ACCOUNT_ROTH, now)!!.retirement
        val m = r.matt()
        assertEquals(RetirementBalanceSource.Linked, m.balanceSource)
        assertEquals(Money(100_770_058), m.balance)
        assertEquals(Instant.parse("2026-11-27T15:00:00Z"), m.balanceUpdatedAt, "the oldest snapshot")
        assertFalse(m.balanceAsOf, "one of them has no as-of time")
        assertNull(r.outlook)
        // A bank needing re-auth pauses it.
        val reauth = typed.copy(eligibleAccounts = typed.eligibleAccounts.map { if (it.accountId == ACCOUNT_IRA) it.copy(itemStatus = ConnectionStatus.NeedsReauth) else it })
        val k = reauth.withLink(PERSON_KELLY, ACCOUNT_IRA, now)!!.retirement.kelly()
        assertEquals(RetirementBalanceSource.Paused, k.balanceSource)
        assertEquals(RetirementPauseReason.Reauth, k.paused!!.reason)
        // Already theirs, unknown account or person: nothing to do.
        assertNull(r.withLink(PERSON_MATT, ACCOUNT_401K, now))
        assertNull(typed.withLink(PERSON_MATT, "nope", now))
        assertNull(typed.withoutLink(PERSON_MATT, ACCOUNT_401K))
    }

    @Test fun `link errors carry the server's sentence`() {
        for ((status, code, msg) in listOf(
            Triple(409, "balance_linked", "This balance syncs from linked accounts."),
            Triple(409, "account_taken", "This account was just linked to Kelly."),
            Triple(400, "not_retirement", "This account can't count toward retirement."),
        )) {
            val e = com.qualityspend.shared.core.AppError.fromCode(status, code, msg)
            assertTrue(e is com.qualityspend.shared.core.AppError.Validation, code)
            assertEquals(msg, e.message)
        }
    }

    // ---------- wizard, account settings ----------

    @Test fun `wizard step 3 ticks accounts and reviews their total`() {
        assertEquals("Tick the accounts to sync, or type the total.", D.WIZARD_BODY)
        assertEquals("$1,007,700.58 · synced from 2 accounts", D.wizardReview(typed, listOf(ACCOUNT_401K, ACCOUNT_ROTH)))
        assertEquals("$612,400.12 · synced from 401(k) ••3318", D.wizardReview(typed, listOf(ACCOUNT_401K)))
        val rows = D.wizardSections(linked, "Sam", listOf(ACCOUNT_EMPOWER), now, zone).flatMap { it.rows }
        assertEquals(listOf(false, false, false, true), rows.map { it.checked })
        assertEquals("Fidelity · counted for Matt", rows[0].subtitle)
        assertEquals("Move to Sam", rows[0].moveAction)
    }

    @Test fun `counts toward retirement names the person, offers plain names and Not counted`() {
        val row = D.countsToward(linked, ACCOUNT_401K, canEdit = true)!!
        assertEquals("Counts toward retirement", row.title)
        assertEquals("Matt", row.subtitle)
        assertEquals("Its balance syncs into that person's retirement balance.", row.sheetSubtitle)
        assertEquals(listOf("Matt" to true, "Kelly" to false, "Not counted" to false), row.options.map { it.label to it.selected })
        assertEquals("No", D.countsToward(linked, ACCOUNT_EMPOWER, true)!!.subtitle)
        assertFalse(D.countsToward(linked, ACCOUNT_EMPOWER, false)!!.canChange)
        assertNull(D.countsToward(linked, "acc-bcu", true), "not eligible")
        assertNull(D.countsToward(linked.copy(people = emptyList()), ACCOUNT_401K, true), "nobody in Retirement")
    }

    @Test fun `a released person's field reads Or type it in, under the accounts`() {
        val released = typed.copy(people = typed.people.map {
            if (it.id == PERSON_MATT) it.copy(released = RetirementReleased(now, RetirementReleaseKind.Unlinked, "Fidelity")) else it
        })
        assertEquals("Or type it in", D.sheet(released, PERSON_MATT, true, "Matt", now, zone)!!.fieldLabel)
        // A member gets the field first, with today's label.
        assertEquals("All retirement accounts, today", D.sheet(released, PERSON_MATT, false, "Matt", now, zone)!!.fieldLabel)
    }

    @Test fun `person settings add the suffix to Balance today, after the (masked) amount`() {
        val p = linked.matt()
        val settings = com.qualityspend.shared.display.retirementSheetUi(
            com.qualityspend.shared.display.RetirementSheet.Settings(PERSON_MATT), linked, linked.settings, kotlinx.datetime.YearMonth(2026, 12), zone, hideBalances = true,
        ) as com.qualityspend.shared.display.RetirementSheetUi.Settings
        val row = D.settingsWithSuffix(settings, p, now, zone).rows.first()
        assertEquals("${com.qualityspend.shared.display.HiddenAmounts.TEXT} · synced yesterday", row.value)
        assertEquals("hidden, synced yesterday", row.spokenValue)
        val paused = D.settingsWithSuffix(settings, linked.kelly(), now, zone).rows.first()
        assertTrue(paused.value.endsWith(" · Vanguard needs re-auth"))
        val typedSettings = com.qualityspend.shared.display.retirementSheetUi(
            com.qualityspend.shared.display.RetirementSheet.Settings(PERSON_MATT), typed, typed.settings, kotlinx.datetime.YearMonth(2026, 12), zone, hideBalances = false,
        ) as com.qualityspend.shared.display.RetirementSheetUi.Settings
        assertEquals(typedSettings, D.settingsWithSuffix(typedSettings, typed.matt(), now, zone), "typed: no suffix")
    }

    @Test fun `the wizard's total names the one account, or counts them`() {
        assertNull(D.wizardTotal(typed, emptyList()))
        assertEquals("From 401(k) ••3318", D.wizardTotal(typed, listOf(ACCOUNT_401K))!!.detail)
        val two = D.wizardTotal(typed, listOf(ACCOUNT_401K, ACCOUNT_ROTH))!!
        assertEquals("From 2 accounts", two.detail)
        assertEquals("$1,007,700.58", two.amount)
        assertEquals("Balance today, $1,007,700.58, from 2 accounts", two.spoken)
    }

    @Test fun `link outcomes - a move undoes back to its old person, an untick that typed a balance in links it again`() {
        val move = linked.withLink(PERSON_MATT, ACCOUNT_IRA, now)!!
        val o = D.linkOutcome(move.retirement, PERSON_MATT, ACCOUNT_IRA, linked = true, change = move.change)!!
        assertEquals("IRA ••5521 moved to Matt. Kelly's balance is typed in again.", o.text)
        assertEquals(com.qualityspend.shared.model.RetirementUndo(PERSON_KELLY, ACCOUNT_IRA), o.undo)
        val last = linked.withoutLink(PERSON_KELLY, ACCOUNT_IRA, now)!!
        val untick = D.linkOutcome(last.retirement, PERSON_KELLY, ACCOUNT_IRA, linked = false, change = last.change)!!
        assertEquals("Kelly's balance is typed in again.", untick.text)
        assertEquals(com.qualityspend.shared.model.RetirementUndo(PERSON_KELLY, ACCOUNT_IRA), untick.undo)
        val plain = typed.withLink(PERSON_MATT, ACCOUNT_401K, now)!!
        assertNull(D.linkOutcome(plain.retirement, PERSON_MATT, ACCOUNT_401K, true, plain.change), "a plain tick says nothing")
    }

    @Test fun `add person and link - links after create, keeps going past a failure and reports the first`() = kotlinx.coroutines.test.runTest {
        val b = com.qualityspend.shared.fake.FakeBackend()
        b.setRetirement(Retirement(typed.settings, listOf(linked.matt()), eligibleAccounts = linked.eligibleAccounts))
        val draft = data.retirementKelly.copy(name = "Kelly").let {
            com.qualityspend.shared.model.RetirementPersonDraft(
                it.name, it.birthMonth, it.salary, balance = Money(41_667_281 + 2_811_500), stopWorkMonth = it.stopWorkMonth,
                accountIds = listOf(ACCOUNT_IRA, ACCOUNT_401K),
            )
        }
        // ACCOUNT_401K counts for Matt: moving it is the notice, with Undo back to him.
        val added = (b.retirement.addPersonAndLink(draft) as com.qualityspend.shared.core.ApiResult.Ok).value
        assertEquals(listOf(ACCOUNT_IRA, ACCOUNT_401K), added.person.accountIds)
        assertEquals(com.qualityspend.shared.model.RetirementUndo(PERSON_MATT, ACCOUNT_401K), added.notice!!.undo)
        assertTrue(added.notice!!.text.startsWith("401(k) ••3318 moved to Kelly."))

        // A failing link: the others still go through, the first error is the notice, no Undo.
        val b2 = com.qualityspend.shared.fake.FakeBackend()
        b2.setRetirement(Retirement(typed.settings, listOf(data.retirementMatt), eligibleAccounts = typed.eligibleAccounts))
        val failing = object : com.qualityspend.shared.repo.RetirementRepository by b2.retirement {
            override suspend fun link(personId: String, accountId: String) =
                if (accountId == ACCOUNT_IRA) com.qualityspend.shared.core.ApiResult.Err(com.qualityspend.shared.core.AppError.Offline) else b2.retirement.link(personId, accountId)
        }
        val partial = (failing.addPersonAndLink(draft) as com.qualityspend.shared.core.ApiResult.Ok).value
        assertEquals(listOf(ACCOUNT_401K), partial.person.accountIds)
        assertEquals(com.qualityspend.shared.model.RetirementLinkOutcome(com.qualityspend.shared.core.AppError.Offline.message, null), partial.notice)
    }

    @Test
    fun pickTargetIsOneRuleForEveryClient() {
        // Linked: the Roth IRA counts for Matt.
        assertNull(D.pickTarget(linked, ACCOUNT_ROTH, PERSON_MATT))
        assertEquals(RetirementPick(PERSON_MATT, linked = false), D.pickTarget(linked, ACCOUNT_ROTH, null))
        assertEquals(RetirementPick(PERSON_KELLY, linked = true), D.pickTarget(linked, ACCOUNT_ROTH, PERSON_KELLY))
        // Nobody has the Empower account: Not counted is no change; a person links it.
        assertNull(D.pickTarget(linked, ACCOUNT_EMPOWER, null))
        assertEquals(RetirementPick(PERSON_KELLY, linked = true), D.pickTarget(linked, ACCOUNT_EMPOWER, PERSON_KELLY))
        // An account that can't count, or someone not in the plan: nothing.
        assertNull(D.pickTarget(linked, "acc-bcu-4417", PERSON_MATT))
        assertNull(D.pickTarget(linked, ACCOUNT_ROTH, "person-gone"))
        // Still pointing at a deleted person: it counts for nobody.
        val ownerGone = linked.copy(people = linked.people.filterNot { it.id == PERSON_MATT })
        assertNull(D.pickTarget(ownerGone, ACCOUNT_ROTH, null))
        assertEquals(RetirementPick(PERSON_KELLY, linked = true), D.pickTarget(ownerGone, ACCOUNT_ROTH, PERSON_KELLY))
    }

    @Test
    fun addedNoticeIsTheFirstFailureElseTheLastMove() {
        val m1 = RetirementLinkOutcome("401(k) ••3318 moved to Kelly.", RetirementUndo(PERSON_MATT, ACCOUNT_401K))
        val m2 = RetirementLinkOutcome("Roth IRA ••0912 moved to Kelly. Matt's balance is typed in again.", RetirementUndo(PERSON_MATT, ACCOUNT_ROTH))
        assertNull(D.addedNotice(emptyList()))
        assertNull(D.addedNotice(listOf(RetirementLinkStep(null, null), RetirementLinkStep(null, null))))
        assertEquals(m2, D.addedNotice(listOf(RetirementLinkStep(null, m1), RetirementLinkStep(null, null), RetirementLinkStep(null, m2))))
        assertEquals(RetirementLinkOutcome("Offline", null), D.addedNotice(listOf(RetirementLinkStep("Offline", null), RetirementLinkStep(null, m1))))
        assertEquals(RetirementLinkOutcome("Taken", null), D.addedNotice(listOf(RetirementLinkStep(null, m1), RetirementLinkStep("Taken", null), RetirementLinkStep("Later", null))))
    }
}
