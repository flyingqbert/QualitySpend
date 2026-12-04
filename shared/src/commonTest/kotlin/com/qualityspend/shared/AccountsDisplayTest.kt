package com.qualityspend.shared

import com.qualityspend.shared.display.AccountsDisplay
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
}
