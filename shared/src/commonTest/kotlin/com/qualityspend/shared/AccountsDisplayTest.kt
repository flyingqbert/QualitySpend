package com.qualityspend.shared

import com.qualityspend.shared.display.AccountGroup
import com.qualityspend.shared.display.AccountsDisplay
import com.qualityspend.shared.display.accountGroups
import com.qualityspend.shared.display.group
import com.qualityspend.shared.model.Account
import kotlin.test.Test
import kotlin.test.assertEquals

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
}
