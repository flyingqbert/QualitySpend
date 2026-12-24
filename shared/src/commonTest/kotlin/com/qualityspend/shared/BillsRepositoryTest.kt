package com.qualityspend.shared

import com.qualityspend.shared.api.BillCardDto
import com.qualityspend.shared.api.BillMonthDto
import com.qualityspend.shared.api.BillSuggestionDto
import com.qualityspend.shared.api.BillTypePreviousDto
import com.qualityspend.shared.api.CreateBillTypeRequest
import com.qualityspend.shared.api.CreatedBillTypeDto
import com.qualityspend.shared.api.LabelDto
import com.qualityspend.shared.api.MeResponse
import com.qualityspend.shared.api.QualitySpendJson
import com.qualityspend.shared.api.RemovedBillTypeDto
import com.qualityspend.shared.core.ApiResult
import com.qualityspend.shared.core.AppError
import com.qualityspend.shared.core.getOrNull
import com.qualityspend.shared.model.BillAddResult
import com.qualityspend.shared.model.BillKind
import com.qualityspend.shared.model.BillMonth
import com.qualityspend.shared.model.Money
import com.qualityspend.shared.repo.AppClock
import com.qualityspend.shared.repo.BillsRepositoryImpl
import com.qualityspend.shared.repo.CacheCoordinator
import com.qualityspend.shared.repo.LabelsRepositoryImpl
import com.qualityspend.shared.repo.SeenGuides
import com.qualityspend.shared.prefs.MemoryPendingGuidesStore
import com.qualityspend.shared.repo.ServerBillsApi
import com.qualityspend.shared.repo.SessionEvents
import com.qualityspend.shared.repo.SessionRepositoryImpl
import io.ktor.http.HttpStatusCode
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import kotlinx.datetime.LocalDate
import kotlinx.datetime.YearMonth
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNotEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Instant

class BillsRepositoryTest {
    private val dec = YearMonth(2026, 12)
    private val jan = YearMonth(2027, 1)
    private val nov = YearMonth(2026, 11)
    private val tv = BillSuggestionDto("tv", "TV")
    private val gas = BillSuggestionDto("gas", "Gas")
    private val phone = BillCardDto("p", "Phone", "bill", 100)
    private val rent = BillCardDto("r", "Rent holdout", "withholding", 500)

    private object Clock : AppClock {
        override fun now(): Instant = Instant.parse("2026-12-20T18:00:00Z")
        override fun today(): LocalDate = LocalDate(2026, 12, 20)
    }

    /** A server whose months a test changes between calls, and the repository over it. */
    private inner class Env(scope: CoroutineScope) {
        val server = FakeServer()
        val coordinator = CacheCoordinator()
        val guides = SeenGuides(coordinator)
        val pending = MemoryPendingGuidesStore()
        private val api = testApi(server)
        val labels = LabelsRepositoryImpl(api, coordinator)
        val session = SessionRepositoryImpl(api, coordinator, SessionEvents(), guides, pending)
        val repo = BillsRepositoryImpl(ServerBillsApi(api, Clock), coordinator, scope, labels, session)

        fun serve(m: YearMonth, cards: List<BillCardDto> = listOf(phone, rent), suggestions: List<BillSuggestionDto> = listOf(gas, tv)) =
            BillMonthDto(m.toString(), cards, suggestions = suggestions).also { dto -> server.on("GET /v1/bills/$m") { ok(json(dto)) } }

        fun shown(m: YearMonth): BillMonth = repo.month(m).value.value!!
        fun names(m: YearMonth) = shown(m).cards.map { it.name }
        fun keys(m: YearMonth) = shown(m).suggestions.map { it.key }
        fun count(call: String) = server.requests.count { "${it.method.value} ${it.url.encodedPath}" == call }
        fun gets(m: YearMonth) = count("GET /v1/bills/$m")
        fun createIds() = server.requests.filter { it.url.encodedPath.endsWith("/types") }
            .map { QualitySpendJson.decodeFromString<CreateBillTypeRequest>(server.bodyOf(it)).createId }

        /** Until the background refetches are done, and no more came. */
        suspend fun settle(done: () -> Boolean) {
            withTimeout(5_000) { while (!done()) delay(5) }
            delay(60)
            assertTrue(done(), "more happened: ${server.requests.map { it.method.value + " " + it.url }}")
        }
    }

    /** Real threads, as in the app: Ktor's mock engine answers on its own. */
    private fun test(block: suspend Env.(CoroutineScope) -> Unit) = runTest {
        withContext(Dispatchers.Default) {
            val scope = CoroutineScope(coroutineContext + kotlinx.coroutines.SupervisorJob())
            try { Env(scope).block(this) } finally { scope.coroutineContext[kotlinx.coroutines.Job]!!.cancelAndJoin() }
        }
    }

    private fun Env.suggested(month: YearMonth = dec) = repo.newCard(month, BillKind.Bill, "TV", suggestionKey = "tv")

    @Test fun `a suggestion shows at once and survives a refetch then the server's card takes over and months refetch once`() = test { scope ->
        serve(nov); serve(dec); serve(jan)
        listOf(nov, dec, jan).forEach { repo.refresh(it) }
        val gate = CompletableDeferred<Unit>()
        val real = BillCardDto("t1", "TV", "bill")
        server.on("POST /v1/bills/2026-12/types") {
            gate.await()
            ok(json(CreatedBillTypeDto("t1", "new", BillMonthDto("2026-12", listOf(phone, real, rent), suggestions = listOf(gas)))), HttpStatusCode.Created)
        }
        val card = suggested()
        val add = scope.async(start = CoroutineStart.UNDISPATCHED) { repo.add(card) }
        fun pendingShown(m: YearMonth) {
            assertEquals(listOf("Phone", "TV", "Rent holdout"), names(m))
            assertEquals(card.pendingId, shown(m).cards[1].typeId)
            assertTrue(shown(m).cards[1].pending)
            assertEquals(listOf("gas"), keys(m))
        }
        pendingShown(dec); pendingShown(jan)
        assertEquals(listOf("Phone", "Rent holdout"), names(nov))
        // A refetch without the saved card, then one with it.
        repo.refresh(dec); pendingShown(dec)
        serve(dec, listOf(phone, real, rent))
        repo.refresh(dec)
        assertEquals(listOf("p", "t1", "r"), shown(dec).cards.map { it.typeId })
        assertEquals(listOf("gas"), keys(dec))
        serve(dec, listOf(phone, real, rent), listOf(gas)); serve(jan, listOf(phone, real, rent), listOf(gas))
        val before = listOf(nov, dec, jan).map(::gets)
        gate.complete(Unit)
        val added = assertIs<ApiResult.Ok<com.qualityspend.shared.model.AddedBillCard>>(add.await()).value
        assertEquals("t1" to BillAddResult.New, added.typeId to added.result)
        assertEquals(listOf("p", "t1", "r"), shown(dec).cards.map { it.typeId })
        assertEquals("t1", shown(jan).cards[1].typeId)
        settle { listOf(nov, dec, jan).map(::gets) == before.map { it + 1 } }
        assertEquals(1, createIds().size)
        assertTrue(server.requests.filter { "/types" in it.url.encodedPath || "/bills/" in it.url.encodedPath }.all { it.url.parameters["today"] == "2026-12-20" })
    }

    @Test fun `a saved card's id is known by the time its month lists it also next to one with the same name`() = test { scope ->
        serve(dec)
        repo.refresh(dec)
        // A bill and a withholding item called TV, both under way; the withholding one is saved first.
        val bill = suggested()
        val held = repo.newCard(dec, BillKind.Withholding, "TV", amount = com.qualityspend.shared.model.Money(500))
        val gates = mapOf(bill.createId to CompletableDeferred<Unit>(), held.createId to CompletableDeferred())
        val realBill = BillCardDto("b1", "TV", "bill")
        val realHeld = BillCardDto("w1", "TV", "withholding", 500)
        server.on("POST /v1/bills/2026-12/types") {
            val id = QualitySpendJson.decodeFromString<CreateBillTypeRequest>(server.bodyOf(it)).createId
            gates.getValue(id).await()
            val (new, cards) = if (id == held.createId) "w1" to listOf(phone, rent, realHeld) else "b1" to listOf(phone, realBill, rent, realHeld)
            serve(dec, cards)
            ok(json(CreatedBillTypeDto(new, "new", BillMonthDto("2026-12", cards))), HttpStatusCode.Created)
        }
        val listed = mutableMapOf<String, String?>()
        val watching = scope.launch(Dispatchers.Unconfined) {
            repo.month(dec).collect { m ->
                m.value?.cards?.forEach { c ->
                    if (c.typeId == "b1") listed.getOrPut("b1") { repo.savedCardId(bill.pendingId) }
                    if (c.typeId == "w1") listed.getOrPut("w1") { repo.savedCardId(held.pendingId) }
                }
            }
        }
        val adds = listOf(bill, held).map { scope.async(start = CoroutineStart.UNDISPATCHED) { repo.add(it) } }
        assertNull(repo.savedCardId(bill.pendingId))
        gates.getValue(held.createId).complete(Unit)
        adds[1].await()
        assertEquals(null to "w1", repo.savedCardId(bill.pendingId) to repo.savedCardId(held.pendingId))
        gates.getValue(bill.createId).complete(Unit)
        adds[0].await()
        assertEquals("b1" to "w1", repo.savedCardId(bill.pendingId) to repo.savedCardId(held.pendingId))
        assertEquals(mapOf<String, String?>("w1" to "w1", "b1" to "b1"), listed.toMap())
        watching.cancelAndJoin()
        coordinator.clearAll()
        assertNull(repo.savedCardId(bill.pendingId))
    }

    @Test fun `no answer is retried once with the same createId then rolls back and the next tap reuses it`() = test { _ ->
        serve(dec)
        repo.refresh(dec)
        server.on("POST /v1/bills/2026-12/types") { throw kotlinx.io.IOException("no network") }
        val card = suggested()
        assertEquals(AppError.Offline, (repo.add(card) as ApiResult.Err).error)
        assertEquals(listOf(card.createId, card.createId), createIds())
        assertEquals(listOf("Phone", "Rent holdout"), names(dec))
        assertEquals(listOf("gas", "tv"), keys(dec))
        settle { gets(dec) == 2 }
        assertEquals(card, suggested())
        assertNotEquals(card.createId, suggested(jan).createId)
        // A clear answer ends it.
        server.on("POST /v1/bills/2026-12/types") { error(HttpStatusCode.Conflict, "duplicate_name", "You already have a card called TV.") }
        repo.add(suggested())
        assertNotEquals(card.createId, suggested().createId)
    }

    @Test fun `a card whose add got no answer then removed is added again with a new createId`() = test { _ ->
        listOf(false, true).forEach { removeLost ->
            val lawn = BillCardDto("t1", "Lawn care", "bill")
            serve(dec)
            repo.refresh(dec)
            // The server saves it, but no answer comes.
            server.on("POST /v1/bills/2026-12/types") { serve(dec, listOf(phone, lawn, rent)); throw kotlinx.io.IOException("lost") }
            val card = repo.newCard(dec, BillKind.Bill, "Lawn care")
            assertEquals(AppError.Offline, (repo.add(card) as ApiResult.Err).error)
            settle { "Lawn care" in names(dec) }
            assertEquals(card.createId, repo.newCard(dec, BillKind.Bill, "Lawn care").createId)
            server.on("POST /v1/bill-types/t1/remove") {
                val without = serve(dec)
                if (removeLost) throw kotlinx.io.IOException("lost")
                ok(json(RemovedBillTypeDto(without, BillTypePreviousDto("2026-12", null, null))))
            }
            assertEquals(!removeLost, repo.remove("t1", dec) is ApiResult.Ok)
            settle { "Lawn care" !in names(dec) }
            server.on("POST /v1/bills/2026-12/types") { ok(json(CreatedBillTypeDto("t2", "new", serve(dec, listOf(phone, lawn.copy(typeId = "t2"), rent)))), HttpStatusCode.Created) }
            assertIs<ApiResult.Ok<*>>(repo.add(repo.newCard(dec, BillKind.Bill, "Lawn care")))
            assertNotEquals(card.createId, createIds().last())
            assertEquals(listOf("p", "t2", "r"), shown(dec).cards.map { it.typeId })
        }
    }

    @Test fun `the retry can succeed`() = test { _ ->
        serve(dec)
        repo.refresh(dec)
        var tries = 0
        server.on("POST /v1/bills/2026-12/types") {
            if (++tries == 1) throw kotlinx.io.IOException("lost")
            ok(json(CreatedBillTypeDto("t1", "back", BillMonthDto("2026-12", listOf(phone)))))
        }
        assertEquals(BillAddResult.Back, repo.add(suggested()).getOrNull()!!.result)
        assertEquals(2, tries)
    }

    @Test fun `a name a removed card keeps until later rolls the add back`() = test { _ ->
        // The card is removed from January on, so December still lists it: nothing is drawn twice.
        serve(dec, listOf(phone, BillCardDto("old", "tv", "bill", endMonth = "2027-01")))
        serve(jan)
        repo.refresh(dec); repo.refresh(jan)
        val gate = CompletableDeferred<Unit>()
        server.on("POST /v1/bills/2026-12/types") { gate.await(); error(HttpStatusCode.Conflict, "name_until", "TV is on your bills until January 2027.") }
        coroutineScope {
            val add = async(start = CoroutineStart.UNDISPATCHED) { repo.add(suggested()) }
            assertEquals(listOf("Phone", "tv"), names(dec))
            assertEquals(listOf("gas"), keys(dec))
            assertEquals(listOf("Phone", "TV", "Rent holdout"), names(jan))
            gate.complete(Unit)
            assertEquals(AppError.Validation("TV is on your bills until January 2027.", "name"), (add.await() as ApiResult.Err).error)
        }
        assertEquals(listOf("gas", "tv"), keys(dec))
        assertEquals(listOf("Phone", "Rent holdout"), names(jan))
        settle { gets(dec) == 2 && gets(jan) == 2 }
    }

    @Test fun `a screen that goes away during an add leaves no pending card`() = test { scope ->
        serve(dec)
        repo.refresh(dec)
        server.on("POST /v1/bills/2026-12/types") { CompletableDeferred<Unit>().await(); ok("") }
        val card = suggested()
        val add = scope.async(start = CoroutineStart.UNDISPATCHED) { repo.add(card) }
        assertEquals(3, shown(dec).cards.size)
        add.cancelAndJoin()
        assertEquals(listOf("Phone", "Rent holdout"), names(dec))
        assertEquals(card.createId, suggested().createId)
        settle { gets(dec) == 2 }
    }

    @Test fun `a typed add shows only once saved`() = test { scope ->
        serve(dec)
        repo.refresh(dec)
        val gate = CompletableDeferred<Unit>()
        server.on("POST /v1/bills/2026-12/types") { gate.await(); ok(json(CreatedBillTypeDto("w", "new", BillMonthDto("2026-12", listOf(phone, rent, BillCardDto("w", "Mortgage", "withholding", 900)))))) }
        val add = scope.async(start = CoroutineStart.UNDISPATCHED) { repo.add(repo.newCard(dec, BillKind.Withholding, "Mortgage", Money(900))) }
        assertEquals(listOf("Phone", "Rent holdout"), names(dec))
        gate.complete(Unit)
        add.await()
        assertEquals(listOf("Phone", "Rent holdout", "Mortgage"), names(dec))
        assertTrue(server.requests.any { "\"amountCents\":900" in server.bodyOf(it) && "\"kind\":\"withholding\"" in server.bodyOf(it) })
    }

    @Test fun `remove shows at once from its month on and Undo puts the card back in place`() = test { scope ->
        serve(nov); serve(dec); serve(jan)
        listOf(nov, dec, jan).forEach { repo.refresh(it) }
        val gate = CompletableDeferred<Unit>()
        val previous = BillTypePreviousDto("2026-01", "l", null)
        server.on("POST /v1/bill-types/p/remove") { gate.await(); ok(json(RemovedBillTypeDto(BillMonthDto("2026-12", listOf(rent)), previous))) }
        val remove = scope.async(start = CoroutineStart.UNDISPATCHED) { repo.remove("p", dec) }
        assertEquals(listOf("Rent holdout"), names(dec))
        assertEquals(Money(0), shown(dec).billsTotal)
        repo.refresh(dec) // still lists it
        assertEquals(listOf("Rent holdout"), names(dec))
        assertEquals(listOf("Rent holdout"), names(jan))
        assertEquals(listOf("Phone", "Rent holdout"), names(nov))
        serve(dec, listOf(rent)); serve(jan, listOf(rent))
        gate.complete(Unit)
        val removal = remove.await().getOrNull()!!
        assertTrue(removal.canUndo)
        assertEquals("Phone" to dec, removal.cardName to removal.month)
        assertEquals(listOf("Rent holdout"), names(jan))
        settle { gets(dec) == 3 && gets(jan) == 2 && gets(nov) == 2 }

        val undoGate = CompletableDeferred<Unit>()
        server.on("POST /v1/bill-types/p/restore") { undoGate.await(); error(HttpStatusCode.Conflict, "undo_label_taken", "Can't undo.") }
        val undo = scope.async(start = CoroutineStart.UNDISPATCHED) { repo.undoRemove(removal) }
        assertEquals(listOf("Phone", "Rent holdout"), names(dec))
        assertEquals(listOf("Phone", "Rent holdout"), names(jan))
        undoGate.complete(Unit)
        assertEquals("Can't undo.", (undo.await() as ApiResult.Err).error.message)
        assertEquals(listOf("Rent holdout"), names(dec))
        settle { gets(dec) == 4 }
        val sent = server.requests.last { it.url.encodedPath.endsWith("/restore") }
        assertEquals("""{"month":"2026-12","previous":{"startMonth":"2026-01","labelId":"l","labelFrom":null}}""", server.bodyOf(sent))

        val back = serve(dec)
        server.on("POST /v1/bill-types/p/restore") { ok(json(back)) }
        assertIs<ApiResult.Ok<Unit>>(repo.undoRemove(removal))
        assertEquals(listOf("Phone", "Rent holdout"), names(dec))
    }

    @Test fun `a failed remove puts the card back and a repeated one has no Undo`() = test { _ ->
        serve(dec)
        repo.refresh(dec)
        server.on("POST /v1/bill-types/p/remove") { throw kotlinx.io.IOException("no network") }
        assertEquals("You're offline. Changes weren't saved.", (repo.remove("p", dec) as ApiResult.Err).error.message)
        assertEquals(listOf("Phone", "Rent holdout"), names(dec))
        server.on("POST /v1/bill-types/p/remove") { ok(json(RemovedBillTypeDto(BillMonthDto("2026-12", listOf(rent))))) }
        val again = repo.remove("p", dec).getOrNull()!!
        assertFalse(again.canUndo)
        assertIs<ApiResult.Err>(repo.undoRemove(again))
        assertEquals(0, count("POST /v1/bill-types/p/restore"))
    }

    @Test fun `hiding one and all with Undo in the old order and Show suggestions`() = test { scope ->
        val water = BillSuggestionDto("water", "Water/Sewer")
        serve(dec, suggestions = listOf(water, gas, tv))
        repo.refresh(dec)
        val gate = CompletableDeferred<Unit>()
        server.on("POST /v1/bill-suggestions/dismiss") { gate.await(); ok("", HttpStatusCode.NoContent) }
        server.on("POST /v1/bill-suggestions/restore") { ok("", HttpStatusCode.NoContent) }
        val hide = scope.async(start = CoroutineStart.UNDISPATCHED) { repo.hideSuggestions(dec, "gas") }
        repo.refresh(dec)
        assertEquals(listOf("water", "tv"), keys(dec))
        assertTrue(shown(dec).canRestoreSuggestions)
        serve(dec, suggestions = listOf(water, tv))
        gate.complete(Unit)
        val hidden = hide.await().getOrNull()!!
        assertEquals(listOf("gas"), hidden.suggestions.map { it.key })
        assertEquals(listOf("water", "tv"), keys(dec))
        settle { gets(dec) == 3 }
        serve(dec, suggestions = listOf(water, gas, tv))
        repo.restoreSuggestions(hidden)
        assertEquals(listOf("water", "gas", "tv"), keys(dec))
        settle { gets(dec) == 4 }

        serve(dec, suggestions = emptyList())
        val all = repo.hideSuggestions(dec, null).getOrNull()!!
        assertEquals(emptyList(), keys(dec))
        repo.restoreSuggestions(all)
        repo.restoreSuggestions(null)
        val bodies = server.requests.filter { "bill-suggestions" in it.url.encodedPath }.map(server::bodyOf)
        assertEquals(
            listOf("""{"keys":["gas"],"all":false}""", """{"keys":["gas"],"all":false}""", """{"keys":null,"all":true}""", """{"keys":["water","gas","tv"],"all":false}""", """{"keys":null,"all":true}"""),
            bodies,
        )
    }

    @Test fun `a hide that fails shows it again`() = test { _ ->
        serve(dec)
        repo.refresh(dec)
        server.on("POST /v1/bill-suggestions/dismiss") { error(HttpStatusCode.InternalServerError, "oops") }
        assertIs<ApiResult.Err>(repo.hideSuggestions(dec, "tv"))
        assertEquals(listOf("gas", "tv"), keys(dec))
    }

    @Test fun `rename and labels send the month and show in every loaded month`() = test { _ ->
        serve(nov); serve(dec)
        repo.refresh(nov); repo.refresh(dec)
        server.on("GET /v1/labels") { ok(json(listOf(LabelDto("l", "Bill: Mobile")))) }
        labels.refresh()
        val gate = CompletableDeferred<Unit>() // the refetches wait, so what shows is the repository's own
        listOf(nov, dec).forEach { m -> server.on("GET /v1/bills/$m") { gate.await(); ok(json(BillMonthDto(m.toString(), emptyList()))) } }
        server.on("PATCH /v1/bill-types/p") { ok(json(phone.copy(name = "Mobile", amountCents = null))) }
        assertEquals("Mobile", repo.rename("p", "Mobile", dec).getOrNull()!!.name)
        assertEquals(listOf("Mobile", "Mobile"), listOf(nov, dec).map { names(it).first() })
        assertEquals(Money(100), shown(dec).cards.first().amount)

        server.on("PATCH /v1/bill-types/p") { ok(json(phone.copy(name = "Mobile", labelId = "l", labelName = "Bill: Mobile", labelFrom = "2026-12"))) }
        assertEquals(dec, repo.createLabel("p", "Bill: Mobile", dec).getOrNull()!!.labelFrom)
        assertEquals("Bill: Mobile", shown(nov).cards.first().labelName)
        repo.setLabel("p", null, nov)
        val sent = server.requests.filter { it.method.value == "PATCH" }
        assertEquals(listOf("today=2026-12-20"), sent.map { it.url.encodedQuery }.distinct())
        assertTrue("\"newLabelName\":\"Bill: Mobile\"" in server.bodyOf(sent[1]) && "\"month\":\"2026-12\"" in server.bodyOf(sent[1]))
        assertTrue("\"clearLabel\":true" in server.bodyOf(sent[2]) && "\"month\":\"2026-11\"" in server.bodyOf(sent[2]))
        gate.complete(Unit)
        settle { count("GET /v1/labels") == 2 && names(dec).isEmpty() && names(nov).isEmpty() }
    }

    @Test fun `a fetch older than a saved change is asked again`() = test { scope ->
        serve(dec)
        repo.refresh(dec)
        val gate = CompletableDeferred<Unit>()
        server.on("GET /v1/bills/2026-12") { gate.await(); ok(json(BillMonthDto("2026-12", listOf(phone)))) }
        val refresh = scope.async(start = CoroutineStart.UNDISPATCHED) { repo.refresh(dec) }
        settle { gets(dec) == 2 }
        val saved = BillMonthDto("2026-12", listOf(phone.copy(amountCents = 900, source = "manual")))
        server.on("PUT /v1/bills/2026-12/types/p") { ok(json(saved)) }
        assertEquals(Money(900), repo.setAmount("p", dec, Money(900)).getOrNull()!!.billsTotal)
        server.on("GET /v1/bills/2026-12") { ok(json(saved)) }
        gate.complete(Unit)
        refresh.await()
        assertEquals(Money(900), shown(dec).billsTotal)
        assertFalse(repo.month(dec).value.loading)
        settle { gets(dec) == 3 }
    }

    @Test fun `signing out during an add leaves nothing behind`() = test { scope ->
        serve(dec)
        repo.refresh(dec)
        val gate = CompletableDeferred<Unit>()
        server.on("POST /v1/bills/2026-12/types") { gate.await(); ok(json(CreatedBillTypeDto("t1", "new", BillMonthDto("2026-12", listOf(phone))))) }
        val add = scope.async(start = CoroutineStart.UNDISPATCHED) { repo.add(suggested()) }
        coordinator.clearAll()
        assertNull(repo.month(dec).value.value)
        gate.complete(Unit)
        add.await()
        assertNull(repo.month(dec).value.value)
        settle { gets(dec) == 1 }
    }

    // ---------- Writes on a card whose add has no answer yet

    private val realTv = BillCardDto("t1", "TV", "bill")
    private fun created() = json(CreatedBillTypeDto("t1", "new", BillMonthDto("2026-12", listOf(phone, realTv, rent), suggestions = listOf(gas))))
    private fun Env.typeCalls() = server.requests.map { it.method.value + " " + it.url.encodedPath }.filter { "/v1/bill-types/" in it }

    @Test fun `a label and a name picked before the add returns go out with the real id`() = test { scope ->
        serve(dec)
        repo.refresh(dec)
        val gate = CompletableDeferred<Unit>()
        server.on("POST /v1/bills/2026-12/types") { gate.await(); ok(created(), HttpStatusCode.Created) }
        server.on("PATCH /v1/bill-types/t1") { ok(json(realTv.copy(labelId = "l", labelName = "Bill: TV"))) }
        val card = suggested()
        val add = scope.async(start = CoroutineStart.UNDISPATCHED) { repo.add(card) }
        val writes = listOf<suspend () -> ApiResult<com.qualityspend.shared.model.BillCard>>(
            { repo.setLabel(card.pendingId, "l", dec) }, { repo.createLabel(card.pendingId, "Bill: TV", dec) }, { repo.rename(card.pendingId, "TV", dec) },
        ).map { scope.async(start = CoroutineStart.UNDISPATCHED) { it() } }
        delay(50)
        assertEquals(emptyList(), typeCalls())
        serve(dec, listOf(phone, realTv.copy(labelId = "l", labelName = "Bill: TV"), rent), listOf(gas))
        gate.complete(Unit)
        assertIs<ApiResult.Ok<*>>(add.await())
        writes.forEach { assertEquals("t1" to "Bill: TV", it.await().getOrNull()!!.let { c -> c.typeId to c.labelName }) }
        assertEquals("Bill: TV", shown(dec).cards[1].labelName)
        assertEquals(List(3) { "PATCH /v1/bill-types/t1" }, typeCalls())
        // A sheet that still has the old id.
        assertIs<ApiResult.Ok<*>>(repo.setLabel(card.pendingId, "l", dec))
        assertEquals(4, typeCalls().size)
    }

    @Test fun `a label picked before the add even starts waits for it too`() = test { scope ->
        serve(dec)
        repo.refresh(dec)
        server.on("POST /v1/bills/2026-12/types") { ok(created(), HttpStatusCode.Created) }
        server.on("PATCH /v1/bill-types/t1") { ok(json(realTv.copy(labelId = "l", labelName = "Bill: TV"))) }
        val card = suggested()
        val label = scope.async(start = CoroutineStart.UNDISPATCHED) { repo.setLabel(card.pendingId, "l", dec) }
        assertEquals(false, label.isCompleted)
        assertIs<ApiResult.Ok<*>>(repo.add(card))
        assertEquals("t1", withTimeout(5_000) { label.await() }.getOrNull()!!.typeId)
    }

    @Test fun `removing a pending card shows at once and Undo knows the real card`() = test { scope ->
        serve(dec); serve(jan)
        repo.refresh(dec); repo.refresh(jan)
        val gate = CompletableDeferred<Unit>()
        val removeGate = CompletableDeferred<Unit>()
        server.on("POST /v1/bills/2026-12/types") { gate.await(); ok(created(), HttpStatusCode.Created) }
        server.on("POST /v1/bill-types/t1/remove") { removeGate.await(); ok(json(RemovedBillTypeDto(BillMonthDto("2026-12", listOf(phone, rent)), BillTypePreviousDto("2026-12", null, null)))) }
        val card = suggested()
        val add = scope.async(start = CoroutineStart.UNDISPATCHED) { repo.add(card) }
        val remove = scope.async(start = CoroutineStart.UNDISPATCHED) { repo.remove(card.pendingId, dec) }
        val without = listOf("Phone", "Rent holdout")
        fun gone() = assertEquals(listOf(without, without), listOf(names(dec), names(jan)))
        gone()
        // The saved card arrives in a refetch first, then with the add's answer.
        serve(dec, listOf(phone, realTv, rent)); serve(jan, listOf(phone, realTv, rent))
        repo.refresh(dec); gone()
        gate.complete(Unit)
        add.await(); gone()
        settle { count("POST /v1/bill-types/t1/remove") == 1 }
        gone()
        serve(dec); serve(jan)
        removeGate.complete(Unit)
        val removal = remove.await().getOrNull()!!
        assertEquals("t1" to "TV", removal.typeId to removal.cardName)
        gone()
        server.on("POST /v1/bill-types/t1/restore") { CompletableDeferred<Unit>().await(); ok("") }
        val undo = scope.async(start = CoroutineStart.UNDISPATCHED) { repo.undoRemove(removal) }
        assertEquals(listOf("p", "t1", "r"), shown(dec).cards.map { it.typeId })
        undo.cancelAndJoin()
    }

    @Test fun `an add that fails fails the writes waiting for it and they send nothing`() = test { scope ->
        serve(dec)
        repo.refresh(dec)
        val gate = CompletableDeferred<Unit>()
        server.on("POST /v1/bills/2026-12/types") { gate.await(); error(HttpStatusCode.Conflict, "duplicate_name", "You already have a card called TV.") }
        val card = suggested()
        val add = scope.async(start = CoroutineStart.UNDISPATCHED) { repo.add(card) }
        val label = scope.async(start = CoroutineStart.UNDISPATCHED) { repo.setLabel(card.pendingId, "l", dec) }
        val remove = scope.async(start = CoroutineStart.UNDISPATCHED) { repo.remove(card.pendingId, dec) }
        gate.complete(Unit)
        val error = (add.await() as ApiResult.Err).error
        assertEquals("You already have a card called TV.", error.message)
        assertEquals(listOf(error, error), listOf((label.await() as ApiResult.Err).error, (remove.await() as ApiResult.Err).error))
        assertEquals(error, (repo.rename(card.pendingId, "Cable", dec) as ApiResult.Err).error)
        assertEquals(listOf("Phone", "Rent holdout"), names(dec))
        settle { gets(dec) == 2 }
        assertEquals(emptyList(), typeCalls())
    }

    @Test fun `signing out ends the wait`() = test { scope ->
        serve(dec)
        repo.refresh(dec)
        val gate = CompletableDeferred<Unit>()
        server.on("POST /v1/bills/2026-12/types") { gate.await(); ok(created(), HttpStatusCode.Created) }
        val card = suggested()
        val add = scope.async(start = CoroutineStart.UNDISPATCHED) { repo.add(card) }
        val label = scope.async(start = CoroutineStart.UNDISPATCHED) { repo.setLabel(card.pendingId, "l", dec) }
        val remove = scope.async(start = CoroutineStart.UNDISPATCHED) { repo.remove(card.pendingId, dec) }
        coordinator.clearAll()
        // The add is still held.
        withTimeout(5_000) { assertEquals(AppError.Unauthorized, (label.await() as ApiResult.Err).error); assertIs<ApiResult.Err>(remove.await()) }
        gate.complete(Unit)
        add.await()
        assertIs<ApiResult.Err>(repo.setLabel(card.pendingId, "l", dec))
        assertNull(repo.month(dec).value.value)
        assertEquals(emptyList(), typeCalls())
    }

    // ---------- Overlapping writes

    @Test fun `a write that fails after a later one saved keeps the later one`() = test { scope ->
        serve(dec)
        repo.refresh(dec)
        val first = CompletableDeferred<Unit>()
        val refetch = CompletableDeferred<Unit>()
        server.on("POST /v1/bill-types/p/remove") { first.await(); error(HttpStatusCode.InternalServerError, "oops") }
        server.on("POST /v1/bill-types/r/remove") { ok(json(RemovedBillTypeDto(BillMonthDto("2026-12", listOf(phone))))) }
        val remove = scope.async(start = CoroutineStart.UNDISPATCHED) { repo.remove("p", dec) }
        // The refetches wait, so what shows is the repository's own.
        server.on("GET /v1/bills/2026-12") { refetch.await(); ok(json(BillMonthDto("2026-12", listOf(phone)))) }
        assertIs<ApiResult.Ok<*>>(repo.remove("r", dec))
        assertEquals(emptyList(), names(dec))
        first.complete(Unit)
        assertIs<ApiResult.Err>(remove.await())
        assertEquals(listOf("Phone"), names(dec))
        refetch.complete(Unit)
        settle { !repo.month(dec).value.loading }
        assertEquals(listOf("Phone"), names(dec))
    }

    @Test fun `a write that fails keeps a later one that is still under way`() = test { scope ->
        serve(dec)
        repo.refresh(dec)
        val first = CompletableDeferred<Unit>()
        val second = CompletableDeferred<Unit>()
        server.on("POST /v1/bill-types/p/remove") { first.await(); error(HttpStatusCode.InternalServerError, "oops") }
        server.on("POST /v1/bill-types/r/remove") { second.await(); ok(json(RemovedBillTypeDto(BillMonthDto("2026-12", listOf(phone))))) }
        val a = scope.async(start = CoroutineStart.UNDISPATCHED) { repo.remove("p", dec) }
        val b = scope.async(start = CoroutineStart.UNDISPATCHED) { repo.remove("r", dec) }
        first.complete(Unit)
        a.await()
        settle { gets(dec) == 2 && !repo.month(dec).value.loading }
        assertEquals(listOf("Phone"), names(dec))
        serve(dec, listOf(phone))
        second.complete(Unit)
        b.await()
        assertEquals(listOf("Phone"), names(dec))
    }

    @Test fun `a write in one month while another loads shows in both`() = test { scope ->
        serve(dec)
        repo.refresh(dec)
        val first = CompletableDeferred<Unit>()
        val load = CompletableDeferred<Unit>()
        server.on("POST /v1/bill-types/p/remove") { first.await(); error(HttpStatusCode.InternalServerError, "oops") }
        server.on("POST /v1/bill-types/r/remove") { ok(json(RemovedBillTypeDto(BillMonthDto("2026-12", listOf(phone))))) }
        // January was read before the second remove.
        server.on("GET /v1/bills/2027-01") { load.await(); ok(json(BillMonthDto("2027-01", listOf(phone, rent)))) }
        val january = scope.async(start = CoroutineStart.UNDISPATCHED) { repo.refresh(jan) }
        settle { gets(jan) == 1 }
        val remove = scope.async(start = CoroutineStart.UNDISPATCHED) { repo.remove("p", dec) }
        serve(dec, listOf(phone))
        assertIs<ApiResult.Ok<*>>(repo.remove("r", dec))
        first.complete(Unit)
        assertIs<ApiResult.Err>(remove.await())
        assertEquals(listOf("Phone"), names(dec))
        serve(jan, listOf(phone))
        load.complete(Unit)
        // The old answer isn't stored: it's asked again.
        assertEquals(listOf("Phone"), january.await().getOrNull()!!.cards.map { it.name })
        assertEquals(listOf("Phone"), names(jan))
        settle { gets(jan) == 2 && !repo.month(jan).value.loading }
    }

    @Test fun `a load that is cancelled stops loading and keeps the month and a change it missed is fetched`() = test { scope ->
        serve(dec)
        repo.refresh(dec)
        server.on("GET /v1/bills/2026-12") { CompletableDeferred<Unit>().await(); ok("") }
        val plain = scope.async(start = CoroutineStart.UNDISPATCHED) { repo.refresh(dec) }
        assertTrue(repo.month(dec).value.loading)
        plain.cancelAndJoin()
        assertFalse(repo.month(dec).value.loading)
        assertEquals(listOf("Phone", "Rent holdout"), names(dec))
        val missed = scope.async(start = CoroutineStart.UNDISPATCHED) { repo.refresh(dec) }
        delay(60)
        server.on("POST /v1/bill-types/r/remove") { ok(json(RemovedBillTypeDto(BillMonthDto("2026-12", listOf(phone))))) }
        assertIs<ApiResult.Ok<*>>(repo.remove("r", dec))
        val before = gets(dec)
        serve(dec, listOf(phone.copy(amountCents = 700)))
        missed.cancelAndJoin()
        settle { gets(dec) == before + 1 && !repo.month(dec).value.loading }
        assertEquals(Money(700), shown(dec).billsTotal)
    }

    @Test fun `a walkthrough save that fails after a sign-out isn't sent for the next person`() = test { scope ->
        serve(dec)
        server.on("GET /v1/me") { ok(json(MeResponse("u", null, null, "d", seenGuides = emptyList()))) }
        session.refreshMe()
        val gate = CompletableDeferred<Unit>()
        server.on("PUT /v1/me/guides/bills") { gate.await(); error(HttpStatusCode.InternalServerError, "oops") }
        val seen = scope.async(start = CoroutineStart.UNDISPATCHED) { repo.markWalkthroughSeen() }
        settle { count("PUT /v1/me/guides/bills") == 1 }
        coordinator.clearAll()
        gate.complete(Unit)
        assertIs<ApiResult.Err>(seen.await())
        // Someone else signs in on this device: u's pending guide isn't theirs to send.
        server.on("GET /v1/me") { ok(json(MeResponse("v", null, null, "d", seenGuides = emptyList()))) }
        session.refreshMe()
        assertEquals(emptyList(), session.me.value.value!!.seenGuides)
        settle { count("PUT /v1/me/guides/bills") == 1 }
        // u comes back: sent again, and cleared once it lands.
        server.on("PUT /v1/me/guides/bills") { ok("", HttpStatusCode.NoContent) }
        coordinator.clearAll()
        server.on("GET /v1/me") { ok(json(MeResponse("u", null, null, "d", seenGuides = emptyList()))) }
        session.refreshMe()
        assertEquals(2, count("PUT /v1/me/guides/bills"))
        assertEquals(emptyMap(), pending.all.value)
    }

    @Test fun `the walkthrough is seen at once and a failed save is sent again after the next me load`() = test { _ ->
        serve(dec)
        server.on("GET /v1/me") { ok(json(MeResponse("u", null, null, "d", seenGuides = emptyList()))) }
        session.refreshMe()
        server.on("PUT /v1/me/guides/bills") { error(HttpStatusCode.InternalServerError, "oops") }
        assertIs<ApiResult.Err>(repo.markWalkthroughSeen())
        assertEquals(listOf("bills"), session.me.value.value!!.seenGuides)
        assertEquals(mapOf("u" to setOf("bills")), pending.all.value)
        repo.refresh(dec) // a month loading no longer sends it
        assertEquals(1, count("PUT /v1/me/guides/bills"))
        session.refreshMe() // the server doesn't know yet: still seen here, and sent again
        assertEquals(listOf("bills"), session.me.value.value!!.seenGuides)
        assertEquals(2, count("PUT /v1/me/guides/bills"))
        server.on("PUT /v1/me/guides/bills") { ok("", HttpStatusCode.NoContent) }
        session.refreshMe()
        assertEquals(3, count("PUT /v1/me/guides/bills"))
        assertEquals(emptyMap(), pending.all.value)
        session.refreshMe()
        assertEquals(3, count("PUT /v1/me/guides/bills"))
    }
}
