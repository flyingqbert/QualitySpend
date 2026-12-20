package com.qualityspend.shared

import com.qualityspend.shared.api.BillCardDto
import com.qualityspend.shared.api.BillLabelUseDto
import com.qualityspend.shared.api.BillMonthDto
import com.qualityspend.shared.api.BillSuggestionDto
import com.qualityspend.shared.api.CreatedBillTypeDto
import com.qualityspend.shared.api.MeResponse
import com.qualityspend.shared.api.QualitySpendJson
import com.qualityspend.shared.model.BillAddResult
import com.qualityspend.shared.model.BillMonth
import com.qualityspend.shared.model.Money
import com.qualityspend.shared.model.toDomain
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull

/** Apps from before Bills setup on the new server, and this one on the old server. */
class BillsOldAppTest {
    // Frozen copies of the DTOs and JSON settings before Bills setup (9825b55). Never update them.
    private val oldJson = Json { ignoreUnknownKeys = true; explicitNulls = true; encodeDefaults = true }

    @Serializable private data class OldMe(
        val userId: String, val email: String?, val displayName: String?, val deviceId: String, val role: String = "owner", val familyOwnerName: String? = null,
    )
    @Serializable private data class OldCard(
        val typeId: String, val name: String, val kind: String, val amountCents: Long? = null, val payee: String? = null,
        val paid: Boolean = false, val source: String? = null, val labelId: String? = null, val labelName: String? = null,
    ) {
        /** The old card's amount line. */
        val text get() = amountCents?.let { Money(it).format() } ?: "—"
    }
    @Serializable private data class OldMonth(
        val month: String, val cards: List<OldCard>, val balanceBeforeCents: Long? = null,
        val billsTotalCents: Long? = null, val withholdingTotalCents: Long? = null, val leftCents: Long? = null,
    )

    @Test fun `an old app reads the new answers and draws a card without an amount as a dash`() {
        val month = BillMonthDto(
            "2026-12",
            listOf(
                BillCardDto("a", "Gas", "bill", endMonth = "2027-01", labelId = "l", labelName = "L", labelFrom = "2026-12"),
                BillCardDto("b", "Phone", "bill", 100, source = "label"),
            ),
            billsTotalCents = 100, withholdingTotalCents = 0,
            suggestions = listOf(BillSuggestionDto("tv", "TV")), canRestoreSuggestions = true, labelUse = listOf(BillLabelUseDto("l", "a", "Gas", true)),
        )
        val old = oldJson.decodeFromString<OldMonth>(json(month))
        assertEquals(listOf("—", "$1.00"), old.cards.map { it.text })
        assertEquals(100L, old.billsTotalCents)
        assertEquals("u", oldJson.decodeFromString<OldMe>(json(MeResponse("u", null, null, "d", seenGuides = listOf("bills")))).userId)
    }

    @Test fun `this app reads an old server's answers`() {
        val month: BillMonth = QualitySpendJson.decodeFromString<BillMonthDto>(
            oldJson.encodeToString(OldMonth.serializer(), OldMonth("2026-12", listOf(OldCard("a", "Gas", "bill")))),
        ).toDomain()
        assertEquals(emptyList(), month.suggestions)
        assertEquals(emptyList(), month.labelUse)
        assertFalse(month.canRestoreSuggestions)
        assertNull(month.cards.single().endMonth)
        assertNull(month.cards.single().labelFrom)
        val me = QualitySpendJson.decodeFromString<MeResponse>(oldJson.encodeToString(OldMe.serializer(), OldMe("u", null, null, "d"))).toDomain()
        assertNull(me.seenGuides)
    }

    @Test fun `an unknown result counts as new`() {
        val sent = CreatedBillTypeDto("a", "merged", BillMonthDto("2026-12", emptyList()))
        assertEquals(BillAddResult.New, sent.toDomain().result)
        assertEquals(BillAddResult.Back, sent.copy(result = "back").toDomain().result)
    }
}
