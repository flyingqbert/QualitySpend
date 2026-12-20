package com.qualityspend

import com.qualityspend.shared.api.BillMonthDto
import com.qualityspend.shared.api.BillSuggestionsRequest
import com.qualityspend.shared.api.BillTypePreviousDto
import com.qualityspend.shared.api.BillTypeUpdate
import com.qualityspend.shared.api.BillCardDto
import com.qualityspend.shared.api.CreateInviteRequest
import com.qualityspend.shared.api.CreateLabelRequest
import com.qualityspend.shared.api.CreatedBillTypeDto
import com.qualityspend.shared.api.CreatedInviteDto
import com.qualityspend.shared.api.JoinFamilyRequest
import com.qualityspend.shared.api.MeResponse
import com.qualityspend.shared.api.RemovedBillTypeDto
import com.qualityspend.support.BillsLab
import com.qualityspend.support.BillsLab.Companion.billsLab
import com.qualityspend.support.TestClock
import com.qualityspend.support.apiTest
import com.qualityspend.support.clientFor
import com.qualityspend.support.words
import io.ktor.client.call.body
import io.ktor.client.request.delete
import io.ktor.client.request.get
import io.ktor.client.request.patch
import io.ktor.client.request.post
import io.ktor.client.request.put
import io.ktor.client.request.setBody
import io.ktor.client.statement.HttpResponse
import io.ktor.http.HttpStatusCode
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import java.util.UUID
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** design/bills-setup/plan.md §2 and §9, except charts (BillsChartTest), the migration and the import script. Today: Dec 20, 2026. */
class BillsSetupTest {
    private val clock = TestClock().apply { set("2026-12-20T18:00:00Z") }

    private fun lab(block: suspend BillsLab.() -> Unit) = apiTest(clock = clock) { s -> billsLab(s).block() }

    /** From [from] on, a labeled transaction counts on at most one card a month. */
    private suspend fun BillsLab.oneCardPerLabel(from: String, to: String) {
        for (v in views(from, to)) {
            val labels = month(v.month).cards.filter { it.source == "label" }.map { it.labelId }
            assertEquals(labels.distinct(), labels, "a label counts twice in ${v.month}")
        }
    }

    // ---------- Visibility

    @Test fun `a bill shows from its start until its end, with or without an amount`() = lab {
        val gym = card("Gym", start = "2026-10", end = "2027-01")
        entry(gym, "2026-11", 5_000)
        assertEquals(
            listOf(emptyList(), listOf("Gym —"), listOf("Gym 5000"), listOf("Gym —"), emptyList(), emptyList()),
            listOf("2026-09", "2026-10", "2026-11", "2026-12", "2027-01", "2027-02").map { month(it).words() },
        )
        assertEquals("2027-01", month("2026-12").cards.single().endMonth)
        // An old import: only in a month with an amount, or the one after. Its amount in its end month doesn't count.
        val old = card("Old", position = 1, end = "2026-09")
        entry(old, "2026-07", 100); entry(old, "2026-09", 900)
        assertEquals(
            listOf(emptyList(), listOf("Old 100"), listOf("Old —"), emptyList()),
            listOf("2026-06", "2026-07", "2026-08", "2026-09").map { month(it).words() },
        )
        assertEquals(0, month("2026-09").billsTotalCents)
    }

    @Test fun `withholding added in November isn't in October's own set, and an end can fall inside a carried set`() = lab {
        val minimum = card("Minimum", "withholding")
        entry(minimum, "2026-10", 20_000)
        added("2026-11", "Mortgage", "withholding", 85_000)
        assertEquals(listOf("Minimum 20000"), month("2026-10").words())
        assertEquals(listOf("Minimum 20000", "Mortgage 85000"), month("2026-11").words())
        assertEquals(listOf("entry", "entry"), month("2026-11").cards.map { it.source })
        assertEquals(listOf("carried", "carried"), month("2027-03").cards.map { it.source })
        removed(minimum, "2027-02")
        assertEquals(listOf(105_000L, 85_000L), listOf("2027-01", "2027-02").map { month(it).withholdingTotalCents })
        assertEquals(listOf("Mortgage 85000"), month("2027-02").words())
    }

    @Test fun `totals and Left after a removal`() = lab {
        val a = card("A", start = "2026-10"); val b = card("B", position = 1, start = "2026-10")
        for (m in listOf("2026-11", "2026-12")) { entry(a, m, 1_000); entry(b, m, 2_000); balance(m, 10_000) }
        removed(b, "2026-12")
        assertEquals(listOf<Long?>(3_000, 7_000), month("2026-11").let { listOf(it.billsTotalCents, it.leftCents) })
        assertEquals(listOf<Long?>(1_000, 9_000), month("2026-12").let { listOf(it.billsTotalCents, it.leftCents) })
        // A labeled charge that posts later still doesn't count on it, and its amount can't be typed.
        refused(amount(b, "2026-12", 5), 404, "not_found")
        assertEquals(HttpStatusCode.NotFound, http.delete("/v1/bills/2026-12/types/$b").status)
        ok<BillMonthDto>(amount(b, "2026-11", 2_500))
    }

    // ---------- Adding and renaming (§2.3)

    @Test fun `adding - each cell of the name table`() = lab {
        // Removed, ending after M.
        card("Gas", end = "2027-01")
        refused(create("2026-12", " gas "), 409, "name_until", "Gas is on your bills until January 2027. Add it again from that month on.", "name")
        assertEquals("new", ok<CreatedBillTypeDto>(create("2027-01", "Gas"), 201).result)
        // Shown in M (permanent, or just with an amount the month before), or of the other kind.
        card("Electricity", position = 5, start = "2026-01")
        refused(create("2026-12", "ELECTRICITY"), 409, "duplicate_name", "You already have a card called Electricity.", "name")
        entry(card("Water", position = 6), "2026-11", 1)
        refused(create("2026-12", "Water"), 409, "duplicate_name")
        card("Mortgage", "withholding", position = 7)
        refused(create("2026-12", "Mortgage"), 409, "duplicate_name", "You already have a card called Mortgage.")
        // A hidden old import comes back with its label and history.
        val l = label("Bill: Trash")
        val trash = card("Trash", position = 8, label = l)
        entry(trash, "2026-03", 700)
        val back = ok<CreatedBillTypeDto>(create("2026-12", "trash"), 201)
        assertEquals(trash.toString() to "back", back.typeId to back.result)
        assertEquals(listOf("2026-12", null, l.toString(), null), stored(trash))
        assertEquals("Trash —", back.month.words().last { it.startsWith("Trash") })
        assertEquals(listOf("Electricity —", "Trash 700"), month("2026-03").words())
        // Only removed cards, ended by M: a new one, last in order.
        card("TV", position = 9, end = "2026-12")
        val tv = ok<CreatedBillTypeDto>(create("2026-12", "TV"), 201)
        assertEquals("new", tv.result)
        val bills = tv.month.cards.filter { it.kind == "bill" }
        assertEquals(tv.typeId, bills.last().typeId)
        assertEquals(listOf("2026-12", null, null, null), stored(UUID.fromString(tv.typeId)))
    }

    @Test fun `renaming - each cell of the name table, and the card's own name in another case`() = lab {
        val card = card("Power", start = "2026-01")
        card("Gas", position = 1, end = "2027-01")
        refused(patch(card, BillTypeUpdate(name = "Gas", month = "2026-12")), 409, "name_until", "Gas is on your bills until January 2027. Pick another name.", "name")
        card("Phone", position = 2, start = "2026-01")
        refused(patch(card, BillTypeUpdate(name = "phone", month = "2026-12")), 409, "duplicate_name", "You already have a card called Phone.", "name")
        card("Mortgage", "withholding", position = 3)
        refused(patch(card, BillTypeUpdate(name = "Mortgage", month = "2026-12")), 409, "duplicate_name", "You already have a card called Mortgage.")
        card("Electricity", position = 4)
        refused(
            patch(card, BillTypeUpdate(name = "electricity", month = "2026-12")), 409, "duplicate_name",
            "An older card is called Electricity. Pick another name, or add Electricity to bring it back.",
        )
        card("TV", position = 5, end = "2026-12")
        assertEquals("TV", ok<BillCardDto>(patch(card, BillTypeUpdate(name = " TV ", month = "2026-12"))).name)
        assertEquals("tv", ok<BillCardDto>(patch(card, BillTypeUpdate(name = "tv", month = "2026-12"))).name)
        assertEquals("tv —", month("2026-05").words().first()) // in every month
        refused(patch(card, BillTypeUpdate(name = "  ", month = "2026-12")), 400, "bad_request", "Enter a name, up to 60 characters.", "name")
        refused(patch(card, BillTypeUpdate(name = "x".repeat(61))), 400, "bad_request", field = "name")
    }

    @Test fun `bill_name_key ignores case and spaces, in any script`() = lab {
        BILL_NAME_KEYS.forEach { (name, key) ->
            assertEquals(key, s.db.txBlocking { one("SELECT bill_name_key(?) AS k", name) { it.getString("k") } }, "key of '$name'")
        }
    }

    @Test fun `what adding needs - kind, name, and an amount for withholding only`() = lab {
        refused(create("2026-12", "X", "savings"), 400, "bad_request", field = "kind")
        refused(create("2026-12", " \u00A0 "), 400, "bad_request", field = "name")
        refused(create("2026-12", "X", cents = 5), 400, "bad_request", field = "amountCents")
        refused(create("2026-12", "X", "withholding"), 400, "bad_request", field = "amountCents")
        refused(create("2026-12", "X", "withholding", -1), 400, "bad_request", field = "amountCents")
        refused(create("2026-12", "X", suggestion = "rent"), 400, "bad_request", field = "suggestionKey")
        refused(create("2026-12", "X", createId = "nope"), 400, "bad_request", field = "createId")
        assertEquals(listOf("X 0"), ok<CreatedBillTypeDto>(create("2026-12", "X", "withholding", 0), 201).month.words())
    }

    @Test fun `the same createId changes nothing - a new card, a removed one, an old import, withholding`() = lab {
        val id = UUID.randomUUID().toString()
        val first = ok<CreatedBillTypeDto>(create("2026-12", "Gym", createId = id), 201)
        assertEquals(first, ok<CreatedBillTypeDto>(create("2026-12", "Gym", createId = id)))
        refused(create("2026-12", "Gym"), 409, "duplicate_name")

        val old = card("Old", position = 9)
        entry(old, "2026-02", 100)
        val backId = UUID.randomUUID().toString()
        assertEquals("back", ok<CreatedBillTypeDto>(create("2026-12", "Old", createId = backId), 201).result)
        ok<CreatedBillTypeDto>(create("2026-12", "Old", createId = backId)).let { assertEquals(old.toString() to "back", it.typeId to it.result) }

        val held = UUID.randomUUID().toString()
        val mortgage = ok<CreatedBillTypeDto>(create("2026-12", "Mortgage", "withholding", 85_000, createId = held), 201)
        ok<BillMonthDto>(amount(mortgage.typeId, "2026-12", 90_000))
        val again = ok<CreatedBillTypeDto>(create("2026-12", "Mortgage", "withholding", 85_000, createId = held))
        assertEquals("new", again.result)
        assertEquals(90_000L, again.month.withholdingTotalCents) // the amount isn't written again
    }

    @Test fun `a late retry still says new or back, whatever was edited since`() = lab {
        // New withholding: the next month's edit copies its amount (a row nobody typed), and another is typed before its start.
        val w = UUID.randomUUID().toString()
        val held = ok<CreatedBillTypeDto>(create("2026-11", "Held", "withholding", 100, createId = w), 201).typeId
        ok<BillMonthDto>(amount(added("2026-12", "Other", "withholding", 5), "2026-12", 6))
        ok<BillMonthDto>(amount(held, "2026-10", 50))
        assertEquals("new", ok<CreatedBillTypeDto>(create("2026-11", "Held", "withholding", 100, createId = w)).result)
        // An old import with only a typed amount, cleared since.
        val old = card("Old", position = 9)
        entry(old, "2026-02", 100, typed = true)
        val b = UUID.randomUUID().toString()
        assertEquals("back", ok<CreatedBillTypeDto>(create("2026-12", "Old", createId = b), 201).result)
        ok<BillMonthDto>(http.delete("/v1/bills/2026-02/types/$old"))
        assertEquals("back", ok<CreatedBillTypeDto>(create("2026-12", "Old", createId = b)).result)
    }

    @Test fun `withholding removed and added again - the worked example, month by month`() = lab {
        val mortgage = card("Mortgage", "withholding"); val minimum = card("Minimum balance", "withholding", position = 1)
        entry(mortgage, "2026-01", 85_000); entry(minimum, "2026-01", 20_000)
        removed(mortgage, "2026-04")
        ok<BillMonthDto>(amount(minimum, "2026-06", 25_000))
        val again = added("2026-08", "Mortgage", "withholding", 90_000)
        val totals = views("2026-01", "2026-10").map { it.totals[1]!! / 100 }
        assertEquals(listOf<Long>(1050, 1050, 1050, 200, 200, 250, 250, 1150, 1150, 1150), totals)
        val chart = chart(again, "2026-12").points.filter { it.amountCents != null }
        assertEquals(listOf("2026-08", "2026-09", "2026-10", "2026-11", "2026-12"), chart.map { it.month })
    }

    @Test fun `a new item in a month whose next one has its own set shows a dash there`() = lab {
        val a = card("A", "withholding")
        entry(a, "2026-10", 100); entry(a, "2026-12", 300)
        added("2026-11", "B", "withholding", 200)
        assertEquals(listOf("A 100", "B 200"), month("2026-11").words())
        assertEquals(listOf("A 300", "B —"), month("2026-12").words())
    }

    // ---------- Labels (§2.4)

    @Test fun `a label on a card you can see can't be picked, and a removed card's can`() = lab {
        val l = label("Bill: Phone")
        val phone = card("Phone", label = l, start = "2026-01"); val b = card("Mobile", position = 1, start = "2026-01")
        refused(pick(b, l, "2026-12"), 409, "label_in_use", "\"Bill: Phone\" already fills in Phone. Pick another label.")
        // Shown only in a later month than the one picked in: still in use.
        val later = label("Later")
        entry(card("Imported", position = 2, label = later), "2026-12", 5)
        refused(pick(b, later, "2026-03"), 409, "label_in_use")
        // A posted charge last month keeps an old import on this month's screen; one before that doesn't.
        val posted = label("Posted")
        card("Posted", position = 3, label = posted); txn(posted, "2026-11-30", 5)
        refused(pick(b, posted, "2026-12"), 409, "label_in_use")
        assertEquals(listOf(true, true, true), month("2026-12").labelUse.map { it.inUse })

        removed(phone, "2026-12")
        assertEquals("Phone" to false, month("2026-12").labelUse.single { it.labelId == l.toString() }.let { it.cardName to it.inUse })
        assertEquals("2026-12", picked(b, l, "2026-12").labelFrom)
        assertEquals("Mobile" to true, month("2026-12").labelUse.single { it.labelId == l.toString() }.let { it.cardName to it.inUse })
    }

    @Test fun `a hidden import holding the label ends as it moves, and adding its name again is a new card`() = lab {
        val l = label("Bill: Cable")
        val cable = card("Cable", label = l); entry(cable, "2026-02", 8_000); txn(l, "2026-03-05", 8_100)
        val tv = added("2026-12", "TV")
        val before = views("2026-01", "2026-11")
        assertEquals("2026-12", picked(tv, l, "2026-12").labelFrom)
        assertEquals(listOf(null, "2026-12", l.toString(), null), stored(cable))
        assertEquals(before, views("2026-01", "2026-11"))
        ok<CreatedBillTypeDto>(create("2026-12", "Cable"), 201).let { assertEquals("new", it.result); assertTrue(it.typeId != cable.toString()) }
        // One that hadn't started counting the label by then just loses it. With no ended card, it counts from the start.
        val l2 = label("Other")
        val h = card("Hidden", position = 8, label = l2, labelFrom = "2027-03")
        assertNull(picked(tv, l2, "2026-12").labelFrom)
        assertEquals(listOf(null, null, null, null), stored(h))
    }

    @Test fun `A ends holding L, C takes and clears it, B picks it - months stay whose they were`() = lab {
        val l = label("L")
        val a = card("A", label = l, start = "2026-01")
        val c = card("C", position = 1, start = "2026-01"); val b = card("B", position = 2, start = "2026-01")
        for (m in 1..9) txn(l, "2026-%02d-10".format(m), 100L + m)
        removed(a, "2026-03")
        picked(c, l, "2026-04")
        assertEquals(listOf("C 104", "B —"), month("2026-04").words())
        ok<BillCardDto>(patch(c, BillTypeUpdate(clearLabel = true, month = "2026-06")))
        assertEquals(listOf("C —", "B —"), month("2026-04").words())
        assertEquals("2026-07", picked(b, l, "2026-07").labelFrom)
        assertEquals(
            listOf(listOf("A 102", "C —", "B —"), listOf("C —", "B —"), listOf("C —", "B —"), listOf("C —", "B 107")),
            listOf("2026-02", "2026-03", "2026-06", "2026-07").map { month(it).words() },
        )
    }

    @Test fun `picked in a month before the old card's end, it counts from that end`() = lab {
        val l = label("L")
        val a = card("A", label = l, start = "2026-01"); val b = card("B", position = 1, start = "2026-01")
        txn(l, "2026-09-10", 100); txn(l, "2026-10-10", 200)
        removed(a, "2026-10")
        assertEquals("2026-10", picked(b, l, "2026-08").labelFrom)
        assertEquals(listOf("A 100", "B —"), month("2026-09").words())
        assertEquals(listOf("B 200"), month("2026-10").words())
        // The same label again (a retry) changes nothing.
        assertEquals("2026-10", picked(b, l, "2026-12").labelFrom)
    }

    @Test fun `labels already shared still count on both, imports beat labels, and changing a label changes earlier months`() = lab {
        val l = label("L"); val other = label("Other")
        val a = card("A", label = l, start = "2026-01"); card("B", position = 1, label = l, start = "2026-01")
        txn(l, "2026-10-10", 100); txn(l, "2026-11-10", 200); txn(other, "2026-10-12", 900)
        entry(a, "2026-11", 5_000)
        assertEquals(listOf("A 100", "B 100"), month("2026-10").words())
        assertEquals(listOf("A 5000", "B 200"), month("2026-11").words())
        assertNull(picked(a, other, "2026-12").labelFrom)
        assertEquals(listOf("A 900", "B 100"), month("2026-10").words())
    }

    @Test fun `a new label is made and tied in one step, reused by name, and not left behind by a refusal`() = lab {
        suspend fun labels() = http.get("/v1/labels").body<List<com.qualityspend.shared.api.LabelDto>>().map { it.name }
        val start = labels().size
        val e = added("2026-12", "Electricity")
        val card = ok<BillCardDto>(patch(e, BillTypeUpdate(newLabelName = " Bill:  Electricity ", month = "2026-12")))
        assertEquals("Bill: Electricity" to null, card.labelName to card.labelFrom)
        val b = added("2026-12", "Power")
        refused(patch(b, BillTypeUpdate(newLabelName = "bill: electricity", month = "2026-12")), 409, "label_in_use")
        ok<BillCardDto>(patch(e, BillTypeUpdate(clearLabel = true)))
        assertEquals("Bill: Electricity", ok<BillCardDto>(patch(b, BillTypeUpdate(newLabelName = "bill: electricity"))).labelName)
        assertEquals(start + 1, labels().size)
        // The rename is refused, so the label isn't made either.
        refused(patch(e, BillTypeUpdate(name = "Power", newLabelName = "Stray")), 409, "duplicate_name")
        refused(patch(e, BillTypeUpdate(newLabelName = "x".repeat(41))), 400, "bad_request", field = "newLabelName")
        refused(patch(e, BillTypeUpdate(newLabelName = "Both", clearLabel = true)), 400, "bad_request")
        val w = added("2026-12", "Set aside", "withholding", 1)
        refused(patch(w, BillTypeUpdate(newLabelName = "Stray")), 400, "bad_request")
        assertEquals(start + 1, labels().size)
    }

    // ---------- Remove and Undo (§2.1)

    @Test fun `Undo puts everything back, also after another withholding item was edited that month`() = lab {
        val l = label("L")
        val bill = card("Bill", start = "2026-05", label = l, labelFrom = "2026-06"); txn(l, "2026-12-02", 400)
        val a = card("A", "withholding", start = "2026-01"); val b = card("B", "withholding", position = 1, start = "2026-01")
        entry(a, "2026-11", 100); entry(b, "2026-11", 200)
        val before = views("2026-01", "2027-02")
        val storedBefore = stored(bill)
        val p = removed(bill, "2026-12")
        assertEquals(BillTypePreviousDto("2026-05", l.toString(), "2026-06"), p)
        assertEquals(before, ok<BillMonthDto>(restore(bill, "2026-12", p)).let { views("2026-01", "2027-02") })
        assertEquals(storedBefore, stored(bill))

        val held = removed(a, "2026-12")
        ok<BillMonthDto>(amount(b, "2026-12", 250))
        assertEquals(listOf("B 250"), month("2026-12").cards.filter { it.kind == "withholding" }.map { "${it.name} ${it.amountCents}" })
        assertEquals(350L, ok<BillMonthDto>(restore(a, "2026-12", held)).withholdingTotalCents)
        assertEquals(350L, month("2027-01").withholdingTotalCents)
    }

    @Test fun `repeats are safe, another month is refused, and a removed card can't be changed`() = lab {
        val l = label("L")
        val card = card("Gym", start = "2026-01", label = l)
        val p = removed(card, "2026-12")
        assertNull(ok<RemovedBillTypeDto>(remove(card, "2026-12")).previous)
        refused(remove(card, "2026-11"), 409, "card_removed", "This card was removed, so it can't be changed.")
        for (change in listOf(BillTypeUpdate(name = "Gym 2"), BillTypeUpdate(clearLabel = true), BillTypeUpdate(labelId = l.toString()), BillTypeUpdate(newLabelName = "N"))) {
            refused(patch(card, change), 409, "card_removed")
        }
        refused(restore(card, "2026-11", p), 409, "undo_changed", "Can't undo. Gym has changed since.")
        ok<BillMonthDto>(restore(card, "2026-12", p))
        ok<BillMonthDto>(restore(card, "2026-12", p))
        assertEquals(listOf("2026-01", null, l.toString(), null), stored(card))
        // Again after the label was deleted: nothing left to do, so still fine. Not yet undone, it's a 404.
        http.delete("/v1/labels/$l")
        ok<BillMonthDto>(restore(card, "2026-12", p))
        removed(card, "2026-12")
        refused(restore(card, "2026-12", p), 404, "not_found")
    }

    @Test fun `Undo is refused once the name or the label is taken`() = lab {
        val l = label("Bill: Electricity")
        val card = card("Electricity", start = "2026-01", label = l)
        val p = removed(card, "2026-12")
        val again = added("2026-12", "electricity")
        refused(restore(card, "2026-12", p), 409, "undo_name_taken", "Can't undo. electricity is on your bills again.")
        ok<BillCardDto>(patch(again, BillTypeUpdate(name = "Power")))
        picked(again, l, "2026-12")
        refused(restore(card, "2026-12", p), 409, "undo_label_taken", "Can't undo. \"Bill: Electricity\" now fills in Power.")
        assertEquals(listOf("2026-01", "2026-12", l.toString(), null), stored(card))

        // The remove cleared the label (it counted from that month or later), and another card has picked it since.
        val m = label("M")
        val late = card("Late", position = 5, start = "2026-01", label = m, labelFrom = "2026-12")
        val lateBefore = removed(late, "2026-12")
        assertEquals(listOf("2026-01", "2026-12", null, null), stored(late))
        val taker = added("2026-12", "Taker")
        assertNull(picked(taker, m, "2026-12").labelFrom)
        refused(restore(late, "2026-12", lateBefore), 409, "undo_label_taken")
    }

    @Test fun `Undo isn't refused for a label two cards already shared`() = lab {
        val l = label("L")
        val a = card("A", start = "2026-01", label = l); card("B", position = 1, start = "2026-01", label = l)
        val p = removed(a, "2026-12")
        assertEquals(listOf("A —", "B —"), ok<BillMonthDto>(restore(a, "2026-12", p)).words())
    }

    @Test fun `restore checks what it's sent`() = lab {
        val card = card("Gym", start = "2026-01")
        removed(card, "2026-12")
        val ana = app.clientFor("ana")
        val theirs = ana.post("/v1/labels") { setBody(CreateLabelRequest("Mine")) }.body<com.qualityspend.shared.api.LabelDto>().id
        refused(restore(card, "2026-12", BillTypePreviousDto(labelId = theirs)), 404, "not_found")
        refused(restore(card, "2026-12", BillTypePreviousDto(startMonth = "2026-01-15")), 400, "bad_request", field = "startMonth")
        refused(restore(card, "2026-12", BillTypePreviousDto(labelFrom = "soon")), 400, "bad_request", field = "labelFrom")
        refused(restore(card, "December", BillTypePreviousDto()), 400, "bad_request", field = "month")
        // At or after the old end is fine: restoring clears it.
        ok<BillMonthDto>(restore(card, "2026-12", BillTypePreviousDto(startMonth = "2027-02")))
        assertEquals(listOf("2027-02", null, null, null), stored(card))
    }

    @Test fun `removing in and before the start and the label's first month, then Undo`() = lab {
        val l = label("L")
        txn(l, "2026-11-10", 100)
        for ((i, month) in listOf("2026-12", "2026-10", "2026-08").withIndex()) {
            val card = card("Card $i", position = i, start = "2026-10", label = l, labelFrom = "2026-10")
            val stored = stored(card)
            val before = views("2026-06", month).dropLast(1)
            val p = removed(card, month)
            assertEquals(if (month == "2026-12") listOf("2026-10", month, l.toString(), "2026-10") else listOf(null, month, null, null), stored(card))
            assertEquals(before, views("2026-06", month).dropLast(1))
            ok<BillMonthDto>(restore(card, month, p))
            assertEquals(stored, stored(card))
            removed(card, "2026-01") // out of the next round's way
        }
        // A label deleted on a card leaves label_from behind: it means nothing and can't break a remove.
        val gone = label("Gone")
        val card = card("Deleted label", position = 9, start = "2026-01", label = gone, labelFrom = "2026-11")
        http.delete("/v1/labels/$gone")
        assertEquals(BillTypePreviousDto("2026-01", null, null), removed(card, "2026-10"))
    }

    // ---------- The invariant: no month before M changes

    @Test fun `no month before M changes, whatever happens in M, and late charges stay with the old card`() = lab {
        for ((i, m) in listOf("2026-12", "2026-09").withIndex()) { // this month, and an unlocked past one
            val l = label("L$i")
            val old = card("Old $i", position = 10 * i, label = l, start = "2026-01")
            val w = card("Held $i", "withholding", position = 10 * i + 1, start = "2026-01"); val w2 = card("Other $i", "withholding", position = 10 * i + 2, start = "2026-01")
            entry(w, "2026-02", 1_000); entry(w2, "2026-02", 2_000)
            for (k in 3..12) txn(l, "2026-%02d-05".format(k), 100L + k)
            val plain = txn(null, "2026-05-06", 7)
            balance("2026-0${4 + i}", 50_000)
            val last = java.time.YearMonth.parse(m).minusMonths(1).toString()
            var before = views("2026-01", last)
            suspend fun unchanged(what: String) = assertEquals(before, views("2026-01", last), "$what in $m")

            val p = removed(old, m); unchanged("remove")
            ok<BillMonthDto>(restore(old, m, p)); unchanged("Undo")
            removed(old, m)
            val new = added(m, "Old $i"); unchanged("adding the name again")
            picked(new, l, m); unchanged("moving the label")
            oneCardPerLabel(m, "2027-01")
            val held = removed(w, m); unchanged("removing withholding")
            ok<BillMonthDto>(amount(w2, m, 2_500)); unchanged("editing withholding")
            added(m, "Held $i", "withholding", 1_500); unchanged("adding withholding again")
            refused(restore(w, m, held), 409, "undo_name_taken"); unchanged("a refused Undo")

            // A charge posts late before M, and another is relabeled there: both count on the old card.
            txn(l, "2026-05-20", 40)
            relabel(plain, l)
            val may = month("2026-05").cards.filter { it.source == "label" && it.labelId == l.toString() }
            assertEquals(listOf(old.toString() to 105L + 40 + 7), may.map { it.typeId to it.amountCents })
            before = views("2026-01", last)
            removed(new, "2027-01"); unchanged("a later remove")
            oneCardPerLabel("2026-01", "2027-02")
        }
    }

    // ---------- Clock and suggestions

    @Test fun `this month is Chicago's when the client doesn't say`() {
        val late = TestClock().apply { set("2027-01-01T05:30:00Z") } // 11:30 pm on Dec 31 in Chicago
        apiTest(clock = late) { s ->
            val lab = billsLab(s)
            with(lab) {
                val l = label("L")
                removed(card("A", label = l, start = "2026-01"), "2026-11")
                for ((i, today) in listOf("", "?today=soon", "?today=2027-01-04").withIndex()) {
                    val b = card("B$i", position = i + 1, start = "2026-01")
                    val r = http.patch("/v1/bill-types/$b$today") { setBody(BillTypeUpdate(labelId = l.toString())) }
                    assertEquals("2026-12", ok<BillCardDto>(r).labelFrom, "today: $today")
                    ok<BillCardDto>(patch(b, BillTypeUpdate(clearLabel = true)))
                    val months = listOf("2026-11", "2026-12", "2027-01", "2027-02").map { m ->
                        ok<BillMonthDto>(http.get("/v1/bills/$m$today")).suggestions.isNotEmpty()
                    }
                    assertEquals(listOf(false, true, true, false), months, "today: $today")
                }
                // A plausible one is used: the client is already in January.
                assertEquals(listOf(false, true, true), listOf("2026-12", "2027-01", "2027-02").map { month(it, "2027-01-01").suggestions.isNotEmpty() })
            }
        }
    }

    @Test fun `suggestions - the list, whole-word matching, hiding, and showing again`() = lab {
        suspend fun keys(m: String = "2026-12") = month(m).suggestions.map { it.key }
        val all = listOf("electricity", "water", "gas", "internet", "tv", "phone", "trash", "insurance")
        assertEquals(all, keys())
        assertEquals(listOf("Electricity", "Water/Sewer", "Gas", "Internet", "TV", "Phone", "Trash", "Insurance"), month("2027-01").suggestions.map { it.name })
        assertEquals(emptyList(), keys("2026-11")); assertEquals(emptyList(), keys("2027-02"))
        assertFalse(month("2026-12").canRestoreSuggestions)

        added("2026-12", "Electric"); added("2026-12", "Gasoline"); added("2026-12", "City SEWER bill")
        assertEquals(all - "electricity" - "water", keys())
        card("Internet", position = 20) // hidden: not on the screen for good, so still suggested
        // Added from a suggestion, it's hidden: removing the card doesn't bring it back.
        val phone = ok<CreatedBillTypeDto>(create("2026-12", "Phone", suggestion = "phone"), 201)
        assertEquals(listOf("gas", "internet", "tv", "trash", "insurance"), phone.month.suggestions.map { it.key })
        assertFalse(month("2026-12").canRestoreSuggestions) // the only hidden one is covered by its card
        removed(phone.typeId, "2026-12")
        assertFalse("phone" in keys())
        assertTrue(month("2026-12").canRestoreSuggestions)
        assertFalse(month("2026-11").canRestoreSuggestions)

        suspend fun dismiss(r: BillSuggestionsRequest) = http.post("/v1/bill-suggestions/dismiss") { setBody(r) }.status
        suspend fun show(r: BillSuggestionsRequest) = http.post("/v1/bill-suggestions/restore") { setBody(r) }.status
        repeat(2) { assertEquals(HttpStatusCode.NoContent, dismiss(BillSuggestionsRequest(listOf("tv", "tv")))) }
        assertEquals(listOf("gas", "internet", "trash", "insurance"), keys())
        assertEquals(HttpStatusCode.NoContent, dismiss(BillSuggestionsRequest(all = true)))
        assertEquals(emptyList(), keys())
        // Undo shows just what was on screen; "Show suggestions" shows them all.
        repeat(2) { assertEquals(HttpStatusCode.NoContent, show(BillSuggestionsRequest(listOf("gas", "trash")))) }
        assertEquals(listOf("gas", "trash"), keys())
        assertEquals(HttpStatusCode.NoContent, show(BillSuggestionsRequest(all = true)))
        assertEquals(listOf("gas", "internet", "tv", "phone", "trash", "insurance"), keys())
        for (bad in listOf("{}", """{"keys":[]}""", """{"keys":["rent"]}""", """{"keys":["gas"],"all":true}""", """{"all":false}""")) {
            for (path in listOf("dismiss", "restore")) {
                refused(http.post("/v1/bill-suggestions/$path") { setBody(io.ktor.http.content.TextContent(bad, io.ktor.http.ContentType.Application.Json)) }, 400, "bad_request", field = "keys")
            }
        }
    }

    // ---------- Guides and access

    @Test fun `a guide is seen once per person, and an unknown one is refused`() = lab {
        assertEquals(emptyList(), http.get("/v1/me").body<MeResponse>().seenGuides)
        refused(http.put("/v1/me/guides/budgets"), 400, "bad_request", field = "guide")
        repeat(2) { assertEquals(HttpStatusCode.NoContent, http.put("/v1/me/guides/bills").status) }
        assertEquals(listOf("bills"), http.get("/v1/me").body<MeResponse>().seenGuides)
        assertEquals(emptyList(), app.clientFor("ana").get("/v1/me").body<MeResponse>().seenGuides)
    }

    @Test fun `joining drops the joiner's Bills and keeps the owner's, and a member can do everything`() = apiTest(clock = clock) { s ->
        val matt = billsLab(s); val kelly = billsLab(s, "kelly")
        val gym = matt.added("2026-12", "Gym")
        matt.http.post("/v1/bill-suggestions/dismiss") { setBody(BillSuggestionsRequest(listOf("gas"))) }
        kelly.added("2026-12", "Gym"); kelly.setBalance("2026-12", 5)
        kelly.http.post("/v1/bill-suggestions/dismiss") { setBody(BillSuggestionsRequest(listOf("tv"))) }
        kelly.http.put("/v1/me/guides/bills")
        val before = matt.month("2026-12")
        val code = matt.http.post("/v1/family/invites") { setBody(CreateInviteRequest("kelly@example.dev")) }
        assertEquals(HttpStatusCode.Created, code.status)
        assertEquals(HttpStatusCode.OK, kelly.http.post("/v1/family/join") { setBody(JoinFamilyRequest(code.body<CreatedInviteDto>().code)) }.status)

        assertEquals(before, matt.month("2026-12"))
        assertEquals(before, kelly.month("2026-12"))
        val left = s.db.tx { listOf("bill_types WHERE user_id", "bill_months WHERE user_id", "bill_suggestion_dismissals WHERE owner_id").map { t -> one("SELECT count(*) AS n FROM $t = ?", kelly.userId) { it.getInt("n") } } }
        assertEquals(listOf<Int?>(0, 0, 0), left)
        assertEquals(listOf("bills"), kelly.http.get("/v1/me").body<MeResponse>().seenGuides)
        assertEquals(emptyList(), matt.http.get("/v1/me").body<MeResponse>().seenGuides)

        val tv = kelly.added("2026-12", "TV")
        kelly.ok<BillCardDto>(kelly.patch(tv, BillTypeUpdate(name = "Streaming", newLabelName = "Bill: TV")))
        kelly.ok<BillMonthDto>(kelly.restore(gym, "2026-12", kelly.removed(gym, "2026-12")))
        assertEquals(listOf("Gym —", "Streaming —"), matt.month("2026-12").words())
    }

    @Test fun `other households get 404 on every card route`() = apiTest(clock = clock) { s ->
        val matt = billsLab(s); val ana = billsLab(s, "ana")
        val card = matt.added("2026-12", "Gym")
        val before = matt.month("2026-12")
        val tries: List<suspend () -> HttpResponse> = listOf(
            { ana.patch(card, BillTypeUpdate(name = "Mine")) }, { ana.patch(card, BillTypeUpdate(newLabelName = "Mine")) },
            { ana.remove(card, "2026-12") }, { ana.restore(card, "2026-12", BillTypePreviousDto()) },
            { ana.amount(card, "2026-12", 1) }, { ana.http.delete("/v1/bills/2026-12/types/$card") },
            { ana.http.get("/v1/bill-types/$card/chart?month=2026-12") }, { ana.http.get("/v1/bill-types/$card/history?month=2026-12") },
        )
        tries.forEach { ana.refused(it(), 404, "not_found") }
        assertEquals(before, matt.month("2026-12"))
        ana.added("2026-12", "Gym") // the same name is free for them
    }

    // ---------- Races

    private suspend fun together(vararg calls: suspend () -> HttpResponse): List<Int> =
        coroutineScope { calls.map { c -> async(kotlinx.coroutines.Dispatchers.IO) { c().status.value } }.awaitAll() }

    @Test fun `calls at the same moment end in one valid state`() = lab {
        repeat(6) { i ->
            assertEquals(listOf(201, 409), together({ create("2026-12", "Card $i") }, { create("2026-12", "card $i") }).sorted())
            val same = UUID.randomUUID().toString()
            assertEquals(listOf(200, 201), together({ create("2026-12", "Same $i", createId = same) }, { create("2026-12", "Same $i", createId = same) }).sorted())

            val l = label("Label $i"); val a = added("2026-12", "A $i"); val b = added("2026-12", "B $i")
            assertEquals(listOf(200, 409), together({ pick(a, l, "2026-12") }, { pick(b, l, "2026-12") }).sorted())

            val renamed = together({ patch(a, BillTypeUpdate(name = "R $i")) }, { create("2026-12", "r $i") })
            assertTrue(renamed == listOf(200, 409) || renamed == listOf(409, 201), "$renamed")

            val gone = together({ remove(b, "2026-12") }, { create("2026-12", "B $i") })
            assertTrue(gone == listOf(200, 201) || gone == listOf(200, 409), "$gone")
            assertTrue(month("2026-12").cards.count { it.name == "B $i" } <= 1)

            val c = added("2026-12", "C $i")
            val made = together(
                { patch(c, BillTypeUpdate(newLabelName = "New $i")) },
                { http.post("/v1/labels") { setBody(CreateLabelRequest("New $i")) } },
            )
            assertEquals(200, made[0])
            assertTrue(made[1] == 201 || made[1] == 409, "$made")
            assertNotNull(month("2026-12").cards.single { it.name == "C $i" }.labelId)
        }
        val names = month("2026-12").cards.map { it.name.lowercase() }
        assertEquals(names.distinct(), names)
    }
}

/** Names and their `bill_name_key`: also in bills-rules.json, for the clients' copies. */
internal val BILL_NAME_KEYS = listOf(
    "Electricity" to "electricity", "eLeCtRiC  Co" to "electric co", "\tGas\tBill " to "gas bill", "  Water / Sewer  " to "water / sewer",
    "Café ÉCLAIR" to "café éclair", "Straße" to "straße", "İstanbul" to "i\u0307stanbul", "Car\u00A0Loan" to "car loan",
    "\u00A0Phone\u00A0" to "phone", "TV \u00A0 Cable" to "tv cable", "Line\nBreak" to "line break", "AT&T" to "at&t",
)
