package com.qualityspend.shared

import com.qualityspend.shared.api.RetirementDto
import com.qualityspend.shared.api.RetirementPersonDto
import com.qualityspend.shared.api.RetirementSettingsDto
import com.qualityspend.shared.fake.FakeQualitySpendData
import com.qualityspend.shared.model.Money
import com.qualityspend.shared.model.RetirementMath
import com.qualityspend.shared.model.RetirementSettings
import com.qualityspend.shared.model.projectionDto
import com.qualityspend.shared.model.toDomain
import kotlinx.datetime.YearMonth
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertSame

/** The server's projection is read back exactly and used only while it matches the answers on screen. */
class RetirementOutlookTest {
    private val today = YearMonth(2026, 12)
    private val data = FakeQualitySpendData()
    private val people = listOf(data.retirementMatt, data.retirementKelly)
    private val settings = RetirementSettings()

    private fun dto(projection: Boolean = true) = RetirementDto(
        RetirementSettingsDto(settings.roiBeforeBp, settings.roiAfterBp, settings.taxRateBp),
        people.map {
            RetirementPersonDto(
                it.id, it.position, it.name, it.birthMonth.toString(), it.salary.cents, it.contributionBp, it.matchBp, it.matchUpToBp,
                it.pensionBp, it.balance.cents, it.balanceUpdatedAt.toString(), it.stopWorkMonth.toString(), it.withdrawalAge, it.retirementYears,
            )
        },
        if (projection) RetirementMath.projectionDto(people, settings, today) else null,
    )

    @Test fun `the server's projection round-trips exactly`() {
        val r = dto().toDomain()
        val outlook = assertNotNull(r.outlook)
        assertEquals(RetirementMath.household(people, settings, today), outlook.household)
        assertEquals(RetirementMath.chart(people, settings, today), outlook.chart)
    }

    @Test fun `the server's values are used while the answers match`() {
        val r = dto().toDomain()
        assertSame(r.outlook!!.household, r.household(today))
        assertSame(r.outlook!!.chart, r.chart(today))
    }

    @Test fun `an edit, a slider preview or a new month falls back to the same math on the device`() {
        val r = dto().toDomain()
        val edited = r.copy(people = listOf(people[0].copy(balance = Money(1)), people[1]))
        assertEquals(RetirementMath.household(edited.people, settings, today), edited.household(today))
        val preview = settings.copy(roiBeforeBp = 900)
        assertEquals(RetirementMath.household(people, preview, today), r.household(today, preview))
        val next = YearMonth(2027, 1)
        assertEquals(RetirementMath.chart(people, settings, next), r.chart(next))
    }

    @Test fun `nobody means no projection`() {
        assertNull(RetirementMath.projectionDto(emptyList(), settings, today))
        assertNull(dto(projection = false).toDomain().outlook)
    }
}
