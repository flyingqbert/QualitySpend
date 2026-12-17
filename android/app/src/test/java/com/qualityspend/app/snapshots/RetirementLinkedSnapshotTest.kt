package com.qualityspend.app.snapshots

import androidx.compose.runtime.Composable
import com.qualityspend.app.feature.retirement.RetirementAccess
import com.qualityspend.app.feature.retirement.RetirementLocal
import com.qualityspend.app.feature.retirement.RetirementScreen
import com.qualityspend.app.feature.retirement.RetirementSheetContent
import com.qualityspend.app.feature.retirement.RetirementUiState
import com.qualityspend.app.feature.retirement.retirementUiState
import com.qualityspend.app.feature.retirement.wizard.AddPersonLocal
import com.qualityspend.app.feature.retirement.wizard.AddRetirementPersonScreen
import com.qualityspend.app.feature.retirement.wizard.addRetirementPersonUiState
import com.qualityspend.shared.core.Loadable
import com.qualityspend.shared.display.RetirementSheet
import com.qualityspend.shared.fake.FakeQualitySpendData
import com.qualityspend.shared.fake.FakeQualitySpendData.Companion.ACCOUNT_401K
import com.qualityspend.shared.fake.FakeQualitySpendData.Companion.ACCOUNT_IRA
import com.qualityspend.shared.fake.FakeQualitySpendData.Companion.ACCOUNT_ROTH
import com.qualityspend.shared.fake.FakeQualitySpendData.Companion.ITEM_VANGUARD
import com.qualityspend.shared.fake.FakeQualitySpendData.Companion.PERSON_KELLY
import com.qualityspend.shared.fake.FakeQualitySpendData.Companion.PERSON_MATT
import com.qualityspend.shared.model.Retirement
import com.qualityspend.shared.model.RetirementBalanceSource
import com.qualityspend.shared.model.RetirementInput
import com.qualityspend.shared.model.RetirementPauseReason
import com.qualityspend.shared.model.RetirementPaused
import com.qualityspend.shared.model.RetirementReleaseKind
import com.qualityspend.shared.model.RetirementReleased
import com.qualityspend.shared.model.RetirementSettings
import com.qualityspend.shared.model.RetirementWizardAnswers
import com.qualityspend.shared.model.RetirementWizardStep
import com.qualityspend.shared.model.withLink
import kotlinx.datetime.TimeZone
import kotlinx.datetime.YearMonth
import org.junit.Rule
import org.junit.Test

/**
 * Retirement balances from Plaid (design/retirement-balances, frames A–S): the Balance sheet in every state (typed
 * field-first with accounts, released accounts-first, linked with Kelly's account, paused re-auth for the owner and a
 * member, paused hidden, Kelly after a move took her last account, nothing to offer, a member's linked sheet), the person
 * cards linked and paused (and with Hide balances), person settings' suffix and wizard step 3. Now is the fake data's
 * (Sat, Nov 28 2026, 3 pm Minneapolis).
 */
class RetirementLinkedSnapshotTest {
    @get:Rule val paparazzi = phonePaparazzi()
    private val data = FakeQualitySpendData()
    private val today = YearMonth(2026, 12)
    private val zone = TimeZone.UTC
    private val linked = data.retirementLinked
    private val owner = RetirementAccess(canEdit = true, ownerName = "Matt")
    private val member = RetirementAccess(canEdit = false, ownerName = "Matt")

    /** Tall enough that a long sheet shows whole (it sits at the bottom, under the scrim). */
    private val sheetPhone = Phone.copy(screenHeight = 3600)

    private fun state(r: Retirement, local: RetirementLocal = RetirementLocal(), access: RetirementAccess = owner, hide: Boolean = false): RetirementUiState =
        retirementUiState(Loadable(r), today, zone, local, hideBalances = hide, access = access, now = data.now)

    private fun allLooks(name: String, device: app.cash.paparazzi.DeviceConfig = Phone, content: @Composable () -> Unit) {
        Look.entries.forEach { paparazzi.snap(name, it, device, content) }
    }

    private fun balance(name: String, r: Retirement, personId: String, access: RetirementAccess = owner) {
        val p = r.person(personId)!!
        val s = state(r, RetirementLocal(sheet = RetirementSheet.Balance(personId, RetirementInput.amountText(p.balance), fromSettings = false)), access)
        allLooks(name, sheetPhone) { SheetFrame { RetirementSheetContent(s.sheet!!, {}, asSheet = false, balance = s.balance) } }
    }

    private fun Retirement.withPerson(id: String, f: (com.qualityspend.shared.model.RetirementPerson) -> com.qualityspend.shared.model.RetirementPerson) =
        copy(people = people.map { if (it.id == id) f(it) else it })

    // ---------- The Balance sheet (§3.2) ----------

    /** C: typed, the field first (focused), then the accounts to tick and the unmarked one; Save. */
    @Test fun typedWithAccounts() = balance("retirement_balance_typed_accounts", data.retirement, PERSON_MATT)

    /** G: Fidelity was unlinked: the note, the accounts first, then "Or type it in". */
    @Test fun released() = balance(
        "retirement_balance_released",
        data.retirement.withPerson(PERSON_MATT) { it.copy(released = RetirementReleased(data.now, RetirementReleaseKind.Unlinked, "Fidelity")) },
        PERSON_MATT,
    )

    /** D: linked: the total, both accounts ticked, Kelly's ("counted for Kelly") and the unmarked one; no Save. */
    @Test fun linked() = balance("retirement_balance_linked", linked, PERSON_MATT)

    /** E: Vanguard needs re-auth: the warning line, Fix Vanguard, the prefilled field and "A newer sync replaces this." */
    @Test fun pausedReauth() = balance("retirement_balance_paused_reauth", linked, PERSON_KELLY)

    /** I (bottom): the same for a member: "Ask Matt to fix it in Accounts.", no Fix, plain rows. */
    @Test fun pausedReauthMember() = balance("retirement_balance_paused_reauth_member", linked, PERSON_KELLY, member)

    /** F: the Roth is hidden in Accounts: one muted note (EyeOff), its row still ticked with no amount. */
    @Test fun pausedHidden() {
        val r = linked.copy(eligibleAccounts = linked.eligibleAccounts.filterNot { it.accountId == ACCOUNT_ROTH })
            .withPerson(PERSON_MATT) {
                it.copy(
                    balanceSource = RetirementBalanceSource.Paused,
                    paused = RetirementPaused(RetirementPauseReason.Hidden, ACCOUNT_ROTH, ITEM_VANGUARD, "Vanguard", "Roth IRA ••0912"),
                )
            }
        balance("retirement_balance_paused_hidden", r, PERSON_MATT)
    }

    /** S: Matt ticked Kelly's IRA, her last account: her sheet afterwards (note, accounts first, field). */
    @Test fun movedRelease() = balance("retirement_balance_moved_release", linked.withLink(PERSON_MATT, ACCOUNT_IRA, data.now)!!.retirement, PERSON_KELLY)

    /** H: nothing to offer: today's sheet plus the hint to link the bank in Accounts. */
    @Test fun noAccounts() = balance("retirement_balance_no_accounts", data.retirement.copy(eligibleAccounts = emptyList()), PERSON_KELLY)

    /** I: a member's linked sheet: the total, the ticked accounts as plain rows, "Only Matt can change synced accounts." */
    @Test fun memberLinked() = balance("retirement_balance_member_linked", linked, PERSON_MATT, member)

    // ---------- Person cards (§3.1), settings (§3.4) ----------

    /** A: Matt synced ("Synced yesterday · 2 accounts"), Kelly paused ("Vanguard needs re-auth"). */
    @Test fun cards() = allLooks("retirement_linked_cards", TallPhone) {
        RetirementScreen(state(linked), onBack = {}, onAction = {}, sheetsInline = true)
    }

    /** Q: Hide balances: amounts masked, the captions stay. */
    @Test fun cardsHidden() = allLooks("retirement_linked_cards_hidden", TallPhone) {
        RetirementScreen(state(linked, hide = true), onBack = {}, onAction = {}, sheetsInline = true)
    }

    /** B: "$1,007,700.58 · synced yesterday". */
    @Test fun settings() {
        val s = state(linked, RetirementLocal(sheet = RetirementSheet.Settings(PERSON_MATT)))
        allLooks("retirement_linked_settings") { SheetFrame { RetirementSheetContent(s.sheet!!, {}, asSheet = false) } }
    }

    // ---------- Wizard step 3 (§3.3) ----------

    private val kelly = RetirementWizardAnswers(
        step = RetirementWizardStep.Balance,
        name = "Kelly",
        birth = YearMonth(1981, 7),
        pay = RetirementWizardAnswers.DEFAULT_PAY.copy(salaryText = "102,948"),
        stop = YearMonth(2037, 7),
    )
    private val oneMatt = Retirement(RetirementSettings(), listOf(data.retirementMatt), eligibleAccounts = data.retirementAccounts)

    private fun wizard(name: String, answers: RetirementWizardAnswers) = allLooks(name) {
        AddRetirementPersonScreen(addRetirementPersonUiState(AddPersonLocal(answers), RetirementSettings(), today, oneMatt, canLink = true, now = data.now, zone = zone), {})
    }

    /** Nothing ticked: the accounts first, then "Or type it in" (keyboard down). */
    @Test fun wizardAccounts() = wizard("retirement_wizard_balance_accounts", kelly)

    /** J: two ticked: the field becomes the read-only total. */
    @Test fun wizardTicked() = wizard(
        "retirement_wizard_balance_ticked",
        kelly.copy(accountIds = listOf(ACCOUNT_401K, ACCOUNT_ROTH)),
    )
}
