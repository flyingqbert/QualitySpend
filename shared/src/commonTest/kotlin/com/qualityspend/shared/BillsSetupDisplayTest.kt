package com.qualityspend.shared

import com.qualityspend.shared.core.AppError
import com.qualityspend.shared.core.Loadable
import com.qualityspend.shared.display.BillIcon
import com.qualityspend.shared.display.BillsGuideExample
import com.qualityspend.shared.display.BillsHint
import com.qualityspend.shared.display.BillsText
import com.qualityspend.shared.display.accessibilityText
import com.qualityspend.shared.display.actions
import com.qualityspend.shared.display.billNameInput
import com.qualityspend.shared.display.billsWalkthroughDue
import com.qualityspend.shared.display.caption
import com.qualityspend.shared.display.cardDividers
import com.qualityspend.shared.display.continuesLine
import com.qualityspend.shared.display.earlierCardsLine
import com.qualityspend.shared.display.icon
import com.qualityspend.shared.display.labelChoices
import com.qualityspend.shared.display.spokenCaption
import com.qualityspend.shared.display.subtitle
import com.qualityspend.shared.display.suggestedLabelName
import com.qualityspend.shared.fake.FakeBillsServer
import com.qualityspend.shared.model.BillAddResult
import com.qualityspend.shared.model.BillCard
import com.qualityspend.shared.model.BillContinuesOn
import com.qualityspend.shared.model.BillHistory
import com.qualityspend.shared.model.BillKind
import com.qualityspend.shared.model.BillLabelUse
import com.qualityspend.shared.model.BillMonth
import com.qualityspend.shared.model.BillPoint
import com.qualityspend.shared.model.BillRemoval
import com.qualityspend.shared.model.BillSuggestion
import com.qualityspend.shared.model.HiddenBillSuggestions
import com.qualityspend.shared.model.Label
import com.qualityspend.shared.model.Me
import com.qualityspend.shared.model.Money
import kotlinx.datetime.YearMonth
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue

class BillsSetupDisplayTest {
    private val dec = YearMonth(2026, 12)

    private fun card(
        name: String = "Electricity", cents: Long? = null, label: String? = null, kind: BillKind = BillKind.Bill, labelFrom: YearMonth? = null, end: YearMonth? = null, id: String = "a",
    ) = BillCard(id, name, kind, cents?.let(::Money), null, false, false, label?.let { "l-$it" }, label, endMonth = end, labelFrom = labelFrom)

    /** A 12-month chart ending December 2026: month number → amount's card (null: the chart's own). */
    private fun chart(vararg months: Pair<Int, String?>) = months.toMap().let { by ->
        (1..12).map { BillPoint(YearMonth(2026, it), if (it in by) Money(8900) else null, if (it in by) "Metro Media" else null, by[it]) }
    }

    @Test fun `a bill without an amount says whether it has a label`() {
        assertEquals("No label yet", card().subtitle)
        assertEquals("Nothing posted", card(label = "Bill: Electricity").subtitle)
        assertEquals("Not posted yet", card(cents = 100).copy(manual = true).subtitle)
        assertNull(card(kind = BillKind.Withholding).subtitle)
        assertEquals("Electricity, No label yet, no amount this month", card().accessibilityText)
    }

    @Test fun `the suggested label is cut at 40`() {
        assertEquals("Bill: Electricity", suggestedLabelName("Electricity"))
        assertEquals("Bill: " + "x".repeat(34), suggestedLabelName("x".repeat(34)))
        assertEquals("Bill: " + "x".repeat(34), suggestedLabelName("x".repeat(60)))
        assertEquals("Bill: " + "x".repeat(33), suggestedLabelName("x".repeat(33) + " y")) // no space at the end
        assertEquals("Bill: " + "x".repeat(33), suggestedLabelName("x".repeat(33) + "\uD83D\uDCA1")) // no half emoji
    }

    @Test fun `names are cleaned and limited as the server does`() {
        assertEquals("Lawn care", billNameInput("  Lawn   care "))
        assertNull(billNameInput("  "))
        assertNull(billNameInput("x".repeat(61)))
        assertEquals(60, billNameInput("x".repeat(60))!!.length)
    }

    @Test fun `create and use and the label list`() {
        val phone = Label("1", "Bill: Phone"); val cable = Label("2", "Bill: Cable"); val kids = Label("3", "Kids")
        val month = BillMonth(
            dec, listOf(card("TV", id = "tv"), card("Phone", id = "p").copy(labelId = "1")), null,
            labelUse = listOf(BillLabelUse("1", "p", "Phone", true), BillLabelUse("2", "old", "Cable", false)),
        )
        val tv = month.labelChoices("tv", "TV", listOf(phone, cable, kids))
        assertEquals("Create \"Bill: TV\"", tv.suggested!!.button)
        assertNull(tv.suggested.labelId)
        assertEquals(listOf("From your old Cable card. TV's chart will show its past amounts.", null, "Fills in Phone"), tv.options.map { it.subtitle })
        assertEquals(listOf(false, false, true), tv.options.map { it.inUse })
        assertEquals("Bill: Phone, in use, fills in Phone", tv.options.last().accessibilityText)
        // Its own label: current, not "in use", and nothing to create.
        val own = month.labelChoices("p", "Phone", listOf(phone))
        assertNull(own.suggested)
        assertTrue(own.options[0].current && !own.options[0].inUse)
        // It exists: Use, in any case. In use by another card: no button.
        val use = month.labelChoices("tv", "TV", listOf(Label("9", "bill: tv"))).suggested!!
        assertEquals(listOf("9", "Use \"bill: tv\"", "You already have this label."), listOf(use.labelId, use.button, use.helper))
        assertEquals("From your old Cable card. Cable's chart will show its past amounts.", month.labelChoices("tv", "Cable", listOf(cable)).suggested!!.helper)
        assertNull(month.labelChoices("tv", "Phone", listOf(phone)).suggested)
    }

    @Test fun `the label list has the card's own first and the ones in use last`() {
        val month = BillMonth(
            dec, listOf(card("TV", label = "TV", id = "tv")), balanceBefore = null,
            labelUse = listOf("a", "c").map { BillLabelUse(it, "card-$it", "Card $it", inUse = true) } +
                BillLabelUse("d", "old", "Old", inUse = false) + BillLabelUse("l-TV", "tv", "TV", inUse = true),
        )
        val labels = listOf("a", "b", "c", "d", "l-TV", "z").map { Label(it, it) }
        assertEquals(listOf("l-TV", "b", "d", "z", "a", "c"), month.labelChoices("tv", "TV", labels).options.map { it.labelId })
        // Each group keeps the order it came in.
        assertEquals(listOf("l-TV", "z", "d", "b", "c", "a"), month.labelChoices("tv", "TV", labels.reversed()).options.map { it.labelId })
    }

    @Test fun `the walkthrough's example adds up and shows each state of a card`() {
        val e = BillsGuideExample
        assertEquals(listOf("No label yet", "Example Net", "Not posted yet", "Example Net"), listOf(e.added, e.filledIn, e.typed, e.posted).map { it.payee })
        assertEquals(listOf("—", e.amount, e.amount, "$52.00"), listOf(e.added, e.filledIn, e.typed, e.posted).map { it.amount })
        assertEquals(listOf(false, true, false, true), listOf(e.added, e.filledIn, e.typed, e.posted).map { it.paid })
        val (before, bills, withholding, left) = listOf(e.balanceBefore, e.bills, e.withholding, e.left).map { Money.parse(it)!!.cents }
        assertEquals(left, before - bills - withholding)
        assertEquals("Bill: Internet", e.label)
        assertEquals(4, BillsText.guide.size)
        // Help for later is on the last page only.
        assertEquals(listOf(true, true, true, false), BillsText.guide.map { it.helper == null })
        assertEquals(listOf("Bill cards", "Withholding", "Balance before"), BillsHint.entries.map { BillsText.hint(it).title })
    }

    @Test fun `snackbars and month strings`() {
        val utilities = card(label = "Utilities")
        assertEquals("Electricity added. Now put \"Utilities\" on its transactions.", BillsText.labelSaved(utilities, justAdded = true, created = true))
        listOf(true to false, false to true, false to false).forEach { (justAdded, created) ->
            assertEquals("Electricity now fills in from \"Utilities\".", BillsText.labelSaved(utilities, justAdded, created))
        }
        assertEquals("TV fills in from \"Bill: Cable\", starting December 2026.", BillsText.labelSaved(card("TV", label = "Bill: Cable", labelFrom = dec), justAdded = true, created = false))
        assertNull(BillsText.labelSaved(card(), justAdded = false, created = false))
        val tv = BillSuggestion("tv", "TV")
        assertEquals("TV suggestion hidden.", BillsText.suggestionsHidden(HiddenBillSuggestions(listOf(tv), all = false)))
        assertEquals("Suggestions hidden.", BillsText.suggestionsHidden(HiddenBillSuggestions(listOf(tv), all = true)))
        assertEquals("Electricity removed from December 2026 on.", BillsText.removed(BillRemoval("a", "Electricity", dec, null)))
        assertEquals("Remove from December 2026 on", BillsText.removeTitle(dec))
        assertEquals("Earlier months stay. Charges from December 2026 on won't count here.", BillsText.removeHelp(BillKind.Bill, dec))
        assertEquals("Earlier months stay.", BillsText.removeHelp(BillKind.Withholding, dec))
        assertEquals("On your bills until December 2026", BillsText.until(card(end = dec)))
        assertNull(BillsText.until(card()))
        assertEquals("Amount for December 2026", BillsText.amountField(dec))
        assertEquals("No bills in October 2026", BillsText.emptyPastMonth(YearMonth(2026, 10)))
        assertEquals(listOf("Added to your bills", "Back, with its earlier months"), BillAddResult.entries.map(BillsText::added))
    }

    @Test fun `captions and the old cards' line with none, one, two and three names`() {
        assertEquals("Nov 2026 · $89.00 · Metro Media · Cable card", chart(11 to "Cable")[10].caption())
        assertEquals("Nov 2026 · $89.00 · Metro Media", chart(11 to null)[10].caption())
        assertNull(chart(11 to null).earlierCardsLine())
        assertEquals("Includes earlier amounts from Cable.", chart(10 to "Cable", 11 to "Cable", 12 to null).earlierCardsLine())
        assertEquals("Includes earlier amounts from Satellite and Cable.", chart(2 to "Satellite", 3 to "Cable", 12 to null).earlierCardsLine())
        assertEquals("Includes earlier amounts from Dish, Satellite and Cable.", chart(1 to "Dish", 2 to "Satellite", 3 to "Cable").earlierCardsLine())
    }

    @Test fun `dividers for one old card, a chain, a gap, the same name and no later amounts`() {
        assertEquals(emptyList(), chart(10 to null, 11 to null).cardDividers()) // also an older server, or an old card with the same name
        assertEquals(listOf(10), chart(10 to "Cable", 11 to "Cable", 12 to null).cardDividers())
        assertEquals(listOf(2, 5), chart(2 to "Dish", 3 to "Dish", 5 to "Cable", 6 to "Cable", 11 to null).cardDividers()) // gaps: after the last amount
        assertEquals(listOf(10), chart(10 to "Cable", 11 to "Cable").cardDividers()) // nothing of its own yet
        assertEquals(emptyList(), chart(11 to "Cable", 12 to "CABLE").cardDividers())
        assertEquals(emptyList(), chart().cardDividers())
        val tv = chart(10 to "Cable", 11 to "Cable", 12 to null)
        assertEquals("Nov 2026, $89.00, Metro Media, last month from Cable", tv.spokenCaption(10, "TV"))
        assertEquals("Oct 2026, $89.00, Metro Media, Cable card", tv.spokenCaption(9, "TV"))
        assertEquals("Dec 2026, $89.00, Metro Media", tv.spokenCaption(11, "TV"))
        assertEquals("Jan 2026, no amount", tv.spokenCaption(0, "TV"))
    }

    @Test fun `where an old card's label went`() {
        fun line(next: String?) = BillHistory(chart(11 to null), continuesOn = next?.let { BillContinuesOn(it, dec) }).continuesLine("Cable")
        assertEquals("Continues on TV from December 2026.", line("TV"))
        assertEquals("Continues on your new Cable card from December 2026.", line("Cable"))
        assertNull(line(null))
        assertFalse(BillHistory(chart()).hasAmounts)
        assertTrue(BillHistory(chart(1 to null)).hasAmounts)
    }

    @Test fun `what a card's sheet offers`() {
        fun c(b: BillCard, locked: Boolean) = b.actions(locked).let { listOf(it.amount, it.nameAndLabel, it.remove) }
        assertEquals(listOf(true, true, true), c(card(), false))
        assertEquals(listOf(false, true, false), c(card(), true))
        assertEquals(listOf(true, false, false), c(card(end = dec), false))
        assertEquals(listOf(false, true, true), c(card(cents = 1).copy(fromLabel = true), false))
        assertEquals(listOf(false, true, true), c(card(id = "pending-1"), false))
    }

    @Test fun `every suggestion has its own icon`() {
        val icons = FakeBillsServer.SUGGESTION_KEYS.map { BillSuggestion(it, it).icon }
        assertEquals(BillIcon.entries.toSet(), icons.toSet())
        assertEquals(BillIcon.Tv, BillSuggestion("tv", "TV").icon)
        assertNull(BillSuggestion("sewer", "Sewer").icon)
    }

    @Test fun `when the walkthrough opens by itself`() {
        val month = Loadable(BillMonth(dec, emptyList(), null))
        val me = Me("u", null, null, "d", seenGuides = emptyList())
        assertTrue(billsWalkthroughDue(month, me, sheetOpen = false))
        assertFalse(billsWalkthroughDue(month, me, sheetOpen = true))
        assertFalse(billsWalkthroughDue(Loadable(error = AppError.Offline), me, false))
        assertFalse(billsWalkthroughDue(month, null, false))
        assertFalse(billsWalkthroughDue(month, me.copy(seenGuides = null), false))
        assertFalse(billsWalkthroughDue(month, me.copy(seenGuides = listOf("bills")), false))
    }

    @Test fun `the new refusals carry the server's sentence`() {
        listOf("name_until", "label_in_use", "card_removed", "undo_name_taken", "undo_label_taken", "undo_changed").forEach {
            assertEquals("Why.", assertIs<AppError.Validation>(AppError.fromCode(409, it, "Why.")).message)
        }
        assertEquals("name", (AppError.fromCode(409, "name_until", null) as AppError.Validation).field)
    }
}
