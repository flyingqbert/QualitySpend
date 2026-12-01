package com.qualityspend

import com.qualityspend.crypto.AesGcmTokenCipher
import com.qualityspend.plaid.plaidDollarsToCents
import com.qualityspend.service.BudgetMath
import com.qualityspend.service.Rule
import com.qualityspend.service.RuleEngine
import com.qualityspend.service.RuleFacts
import com.qualityspend.service.StarterCategories
import com.qualityspend.service.StarterCategories.Mapping
import java.time.YearMonth
import java.util.UUID
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class RuleEngineTest {
    private val facts = RuleFacts("Holiday Station", 4107, "BCU Visa Signature", "4417", "TRANSPORTATION", "TRANSPORTATION_GAS")

    private fun rule(field: String, op: String, value: String, position: Int = 0, enabled: Boolean = true) =
        Rule(UUID.randomUUID(), field, op, value, UUID.randomUUID(), emptyList(), position, enabled)

    @Test fun `merchant matching ignores case`() {
        assertTrue(RuleEngine.matches(rule("merchant", "contains", "holiday"), facts))
        assertTrue(RuleEngine.matches(rule("merchant", "is", "HOLIDAY STATION"), facts))
        assertTrue(RuleEngine.matches(rule("merchant", "starts_with", "Holi"), facts))
        assertFalse(RuleEngine.matches(rule("merchant", "starts_with", "Station"), facts))
    }

    @Test fun `amount rules compare in cents`() {
        assertTrue(RuleEngine.matches(rule("amount", "gt", "41.00"), facts))
        assertFalse(RuleEngine.matches(rule("amount", "lt", "41.07"), facts))
        assertTrue(RuleEngine.matches(rule("amount", "is", "$41.07"), facts))
    }

    @Test fun `account and plaid category rules`() {
        assertTrue(RuleEngine.matches(rule("account", "is", "4417"), facts))
        assertTrue(RuleEngine.matches(rule("plaid_category", "is", "transportation_gas"), facts))
    }

    @Test fun `first enabled match wins by position`() {
        val second = rule("merchant", "contains", "station", position = 2)
        val disabled = rule("merchant", "contains", "holiday", position = 0, enabled = false)
        val first = rule("merchant", "contains", "holiday", position = 1)
        assertEquals(first.id, RuleEngine.firstMatch(listOf(second, disabled, first), facts)?.id)
        assertNull(RuleEngine.firstMatch(listOf(disabled), facts))
    }

    @Test fun `validation rejects nonsense`() {
        assertFailsWith<ApiException> { RuleEngine.validate("amount", "contains", "5") }
        assertFailsWith<ApiException> { RuleEngine.validate("merchant", "gt", "x") }
        assertFailsWith<ApiException> { RuleEngine.validate("merchant", "contains", "x".repeat(201)) }
        assertFailsWith<ApiException> { RuleEngine.validate("amount", "gt", "12.345") }
        assertFailsWith<ApiException> { RuleEngine.validate("nickname", "is", "x") }
        assertEquals("Costco", RuleEngine.validate("merchant", "contains", "  Costco "))
    }
}

class BudgetMathTest {
    private val sep = YearMonth.of(2026, 9)
    private val nov = YearMonth.of(2026, 11)

    @Test fun `unused budget carries forward and overspending takes it back`() {
        // Sep: 900 budget, 800 spent → +100. Oct: 900 budget, 1,050 spent → 100 + 900 − 1,050 = −50.
        val spent = mapOf(sep to 80_000L, sep.plusMonths(1) to 105_000L)
        val carry = BudgetMath.carryIn(true, sep, nov, { 90_000L }, { spent[it] ?: 0 })
        assertEquals(-5_000L, carry)
    }

    @Test fun `no rollover means no carry`() {
        assertEquals(0, BudgetMath.carryIn(false, sep, nov, { 90_000L }, { 0 }))
    }

    @Test fun `a month with no budget resets the carry`() {
        val carry = BudgetMath.carryIn(true, sep, nov, { if (it == sep) 90_000L else null }, { 0 })
        assertEquals(0, carry)
    }
}

class TokenCipherTest {
    private val cipher = AesGcmTokenCipher(ByteArray(32) { 7 })

    @Test fun `round trips and never stores plaintext`() {
        val enc = cipher.encrypt("access-sandbox-abc")
        assertFalse(String(enc, Charsets.ISO_8859_1).contains("access-sandbox"))
        assertEquals("access-sandbox-abc", cipher.decrypt(enc))
    }

    @Test fun `tampering is detected`() {
        val enc = cipher.encrypt("access-sandbox-abc")
        enc[enc.size - 1] = (enc[enc.size - 1] + 1).toByte()
        assertFailsWith<Exception> { cipher.decrypt(enc) }
    }

    @Test fun `a different key can't decrypt`() {
        val enc = cipher.encrypt("x")
        assertFailsWith<Exception> { AesGcmTokenCipher(ByteArray(32) { 8 }).decrypt(enc) }
    }
}

class StarterCategoriesTest {
    @Test fun `plaid categories map onto starters`() {
        assertEquals(Mapping.Starter("groceries"), StarterCategories.map("FOOD_AND_DRINK", "FOOD_AND_DRINK_GROCERIES"))
        assertEquals(Mapping.Starter("dining"), StarterCategories.map("FOOD_AND_DRINK", "FOOD_AND_DRINK_FAST_FOOD"))
        assertEquals(Mapping.Excluded, StarterCategories.map("LOAN_PAYMENTS", "LOAN_PAYMENTS_CREDIT_CARD_PAYMENT"))
        assertEquals(Mapping.Unmapped, StarterCategories.map("MEDICAL", "MEDICAL_PHARMACIES_AND_SUPPLEMENTS"))
    }

    @Test fun `plaid amounts become exact cents`() {
        assertEquals(6419L, plaidDollarsToCents(64.19))
        assertEquals(-3499L, plaidDollarsToCents(-34.99))
        assertEquals(2385L, plaidDollarsToCents(23.85))
    }
}
