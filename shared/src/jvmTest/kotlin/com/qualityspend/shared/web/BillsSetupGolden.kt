package com.qualityspend.shared.web

import com.qualityspend.shared.BillsEditTable
import com.qualityspend.shared.api.BillCardDto
import com.qualityspend.shared.api.BillContinuesOnDto
import com.qualityspend.shared.api.BillLabelUseDto
import com.qualityspend.shared.api.BillMonthDto
import com.qualityspend.shared.api.BillPointDto
import com.qualityspend.shared.api.LabelDto
import com.qualityspend.shared.api.QualitySpendJson
import com.qualityspend.shared.display.BILL_LABEL_MAX
import com.qualityspend.shared.display.BILL_NAME_MAX
import com.qualityspend.shared.display.BillCardModel
import com.qualityspend.shared.display.BillsEditButton
import com.qualityspend.shared.display.BillsEditing
import com.qualityspend.shared.display.BillsEditingEvent
import com.qualityspend.shared.display.BillsGuideExample
import com.qualityspend.shared.display.BillsHint
import com.qualityspend.shared.display.BillsText
import com.qualityspend.shared.display.accessibilityText
import com.qualityspend.shared.display.actions
import com.qualityspend.shared.display.billNameInput
import com.qualityspend.shared.display.caption
import com.qualityspend.shared.display.cardDividers
import com.qualityspend.shared.display.continuesLine
import com.qualityspend.shared.display.earlierCardsLine
import com.qualityspend.shared.display.labelChoices
import com.qualityspend.shared.display.spokenCaption
import com.qualityspend.shared.display.subtitle
import com.qualityspend.shared.display.suggestedLabelName
import com.qualityspend.shared.model.BillAddResult
import com.qualityspend.shared.model.BillKind
import com.qualityspend.shared.model.BillRemoval
import com.qualityspend.shared.model.BillSuggestion
import com.qualityspend.shared.model.HiddenBillSuggestions
import com.qualityspend.shared.model.Label
import com.qualityspend.shared.model.NewBillCard
import com.qualityspend.shared.model.toDomain
import com.qualityspend.shared.model.toHistoryDto
import kotlinx.datetime.YearMonth
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonObjectBuilder
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.encodeToJsonElement
import kotlinx.serialization.json.put

/** Bills setup's words for the web (phase B4): what `:shared` BillsDisplay says for the same wire data. */
internal object BillsSetupGolden {
    private inline fun <reified T> wire(v: T): JsonElement = QualitySpendJson.encodeToJsonElement(v)
    private fun <T> list(items: List<T>, f: (T) -> JsonElement) = JsonArray(items.map(f))

    private val dec = YearMonth(2026, 12)

    /** Edit mode (design/bills-setup/edit-mode.md): every row of §3's tables, §4's events and §5's words. */
    private fun JsonObjectBuilder.editMode() {
        fun kinds(sections: Set<BillKind>) = list(BillKind.entries.filter { it in sections }) { JsonPrimitive(it.wire) }
        fun button(b: BillsEditButton?) = b?.name?.lowercase()
        put("sections", list(BillsEditTable.rows) { row ->
            buildJsonObject {
                put("row", row.name)
                put("cases", list(row.cases.filter { c -> c.editing.sections.all { it == row.kind } }) { c ->
                    val shown = c.shown()
                    buildJsonObject {
                        // The section's own cards: none or one. [pending]: that one waits for the server's answer, and counts.
                        put("loaded", c.month != null); put("locked", c.locked)
                        put("cards", c.month?.cards?.isNotEmpty()); put("pending", c.month?.cards?.any { it.pending }); put("suggestions", c.month?.suggestions?.isNotEmpty()); put("canRestore", c.month?.canRestoreSuggestions)
                        put("editing", c.editing.isEditing(row.kind))
                        put("shows", buildJsonObject {
                            when (row.kind) {
                                BillKind.Bill -> shown.bills.let { b ->
                                    put("button", button(b.button)); put("suggestions", b.suggestions); put("addBill", b.addBill); put("showSuggestions", b.showSuggestions)
                                    put("empty", b.empty?.let { e -> buildJsonObject { put("addBill", e.addBill); put("showSuggestions", e.showSuggestions) } } ?: JsonNull)
                                    put("tapACard", b.tapACard)
                                    put("hintShowSuggestions", shown.hintShowSuggestions)
                                }
                                BillKind.Withholding -> shown.withholding.let { w ->
                                    put("shown", w.shown); put("button", button(w.button)); put("whatItIs", w.whatItIs); put("add", w.add); put("tapACard", w.tapACard)
                                }
                            }
                        })
                    }
                })
            }
        })
        put("editing", list(BillsEditTable.sequences) { (name, events) ->
            var mode = BillsEditing(BillsEditTable.month)
            buildJsonObject {
                put("name", name); put("month", mode.month.toString())
                put("steps", list(events) { e ->
                    mode = mode.on(e)
                    buildJsonObject {
                        when (e) {
                            is BillsEditingEvent.Toggled -> { put("event", "toggled"); put("kind", e.kind.wire) }
                            is BillsEditingEvent.AddStarted -> { put("event", "addStarted"); put("kind", e.kind.wire); put("eventMonth", e.month.toString()) }
                            is BillsEditingEvent.SuggestionsShown -> { put("event", "suggestionsShown"); put("eventMonth", e.month.toString()) }
                            is BillsEditingEvent.HideUndone -> { put("event", "hideUndone"); put("eventMonth", e.month.toString()) }
                            is BillsEditingEvent.MonthChanged -> { put("event", "monthChanged"); put("eventMonth", e.month.toString()) }
                            BillsEditingEvent.Locked -> put("event", "locked")
                            BillsEditingEvent.LeftBills -> put("event", "leftBills")
                        }
                        put("month", mode.month.toString()); put("sections", kinds(mode.sections))
                    }
                })
            }
        })
        put("editText", buildJsonObject {
            put("tapACard", BillsText.TAP_A_CARD)
            BillsEditButton.entries.forEach { put(it.name.lowercase(), BillsText.edit(it)) }
            BillKind.entries.forEach { kind ->
                put(kind.wire, buildJsonObject {
                    put("edit", BillsText.editSpoken(kind, BillsEditButton.Edit)); put("done", BillsText.editSpoken(kind, BillsEditButton.Done))
                    put("editing", BillsText.editAnnounced(kind, editing = true)); put("finished", BillsText.editAnnounced(kind, editing = false))
                })
            }
        })
    }

    fun build(): JsonObject = buildJsonObject {
        val phone = BillCardDto("phone", "Phone", "bill", 100, paid = true, source = "label", labelId = "l-phone", labelName = "Bill: Phone")
        val tv = BillCardDto("tv", "TV", "bill")
        val cards = listOf(
            phone,
            tv,
            tv.copy(labelId = "l-cable", labelName = "Bill: Cable", labelFrom = "2026-12"),
            tv.copy(amountCents = 200, source = "manual"),
            BillCardDto("gas", "Gas", "bill", endMonth = "2027-01"),
            BillCardDto("mortgage", "Mortgage", "withholding"),
        )
        put("cards", list(cards) { dto ->
            val c = dto.toDomain()
            buildJsonObject {
                put("card", wire(dto)); put("subtitle", c.subtitle); put("accessibilityText", c.accessibilityText); put("until", BillsText.until(c))
                listOf("open" to false, "locked" to true).forEach { (name, locked) ->
                    put(name, c.actions(locked).let { a -> buildJsonObject { put("amount", a.amount); put("nameAndLabel", a.nameAndLabel); put("remove", a.remove) } })
                }
                put("removeHelp", BillsText.removeHelp(c.kind, dec))
                put("labelSaved", list(listOf(true to true, true to false, false to true, false to false)) { (justAdded, created) ->
                    buildJsonObject { put("justAdded", justAdded); put("created", created); put("text", BillsText.labelSaved(c, justAdded, created)) }
                })
            }
        })
        put("limits", buildJsonObject {
            put("nameMax", BILL_NAME_MAX); put("labelMax", BILL_LABEL_MAX)
            put("pendingPrefix", NewBillCard(dec, BillKind.Bill, "TV", null, null, createId = "").pendingId)
        })
        put("labelNames", list(listOf("Electricity", "x".repeat(34), "x".repeat(60), "x".repeat(33) + " y", "x".repeat(33) + "\uD83D\uDCA1")) {
            buildJsonObject { put("cardName", it); put("label", suggestedLabelName(it)) }
        })
        put("nameInputs", list(listOf("  Lawn   care ", "  ", "x".repeat(60), "x".repeat(61))) { buildJsonObject { put("text", it); put("name", billNameInput(it)) } })

        val month = BillMonthDto(
            "2026-12", listOf(phone, tv),
            labelUse = listOf(BillLabelUseDto("l-phone", "phone", "Phone", true), BillLabelUseDto("l-cable", "cable", "Cable", false)),
        )
        val labels = listOf(LabelDto("l-cable", "Bill: Cable"), LabelDto("l-phone", "Bill: Phone"), LabelDto("l-water", "bill: water"), LabelDto("l-kids", "Kids"))
        put("labelChoices", buildJsonObject {
            put("bills", wire(month)); put("labels", wire(labels))
            put("cases", list(listOf("tv" to "TV", "tv" to "Cable", "tv" to "Phone", "tv" to "Water", "phone" to "Phone")) { (id, name) ->
                val choices = month.toDomain().labelChoices(id, name, labels.map { Label(it.id, it.name) })
                buildJsonObject {
                    put("typeId", id); put("cardName", name)
                    put("suggested", choices.suggested?.let { s -> buildJsonObject { put("name", s.name); put("labelId", s.labelId); put("button", s.button); put("helper", s.helper) } } ?: JsonNull)
                    put("options", list(choices.options) { o ->
                        buildJsonObject {
                            put("labelId", o.labelId); put("name", o.name); put("subtitle", o.subtitle); put("inUse", o.inUse); put("current", o.current); put("accessibilityText", o.accessibilityText)
                        }
                    })
                }
            })
        })

        // Charts up to December 2026: month → the card its amount is from ("": the chart's own).
        val charts = listOf(
            Triple("own months only", mapOf(10 to "", 11 to ""), null),
            Triple("one old card", mapOf(10 to "Cable", 11 to "Cable", 12 to ""), null),
            Triple("a chain with a gap", mapOf(2 to "Dish", 3 to "Dish", 5 to "Cable", 6 to "Cable", 11 to ""), null),
            Triple("three old cards", mapOf(1 to "Dish", 2 to "Satellite", 3 to "Cable", 12 to ""), null),
            Triple("nothing of its own yet", mapOf(11 to "Cable"), null),
            Triple("an old card in the last month", mapOf(11 to "Cable", 12 to "Cable"), null),
            Triple("an old card's chart", mapOf(3 to "Dish", 4 to ""), BillContinuesOnDto("Phone", "2026-12")),
            Triple("an old card with the same name", mapOf(4 to ""), BillContinuesOnDto("tv", "2026-12")),
            Triple("no amounts", emptyMap(), null),
        )
        put("charts", list(charts) { (name, from, next) ->
            val dto = (1..12).map { m ->
                val card = from[m]
                BillPointDto("2026-" + m.toString().padStart(2, '0'), card?.let { 8_900 }, card?.let { "Metro Media" }, card?.takeIf { it.isNotEmpty() })
            }.toHistoryDto().copy(continuesOn = next)
            val h = dto.toDomain()
            buildJsonObject {
                put("name", name); put("cardName", "TV"); put("chart", wire(dto)); put("hasAmounts", h.hasAmounts)
                put("captions", list(h.points) { JsonPrimitive(it.caption()) })
                put("spoken", list(h.points.indices.toList()) { JsonPrimitive(h.points.spokenCaption(it, "TV")) })
                put("dividersAfter", list(h.points.cardDividers()) { JsonPrimitive(it) })
                put("earlierCardsLine", h.points.earlierCardsLine()); put("continuesLine", h.continuesLine("TV"))
            }
        })

        put("december", buildJsonObject {
            val tvSuggestion = BillSuggestion("tv", "TV")
            put("emptyPastMonth", BillsText.emptyPastMonth(dec)); put("amountField", BillsText.amountField(dec)); put("removeTitle", BillsText.removeTitle(dec))
            put("removed", BillsText.removed(BillRemoval("a", "Electricity", dec, null)))
            put("renameTitle", BillsText.renameTitle("Electricity")); put("suggestionSpoken", BillsText.suggestionSpoken("Electricity"))
            put("suggestionHidden", BillsText.suggestionsHidden(HiddenBillSuggestions(listOf(tvSuggestion), all = false)))
            put("allHidden", BillsText.suggestionsHidden(HiddenBillSuggestions(listOf(tvSuggestion), all = true)))
        })
        put("added", buildJsonObject {
            listOf("new", "back", "something else").forEach { put(it, BillsText.added(BillAddResult.parse(it))) }
        })

        put("guide", buildJsonObject {
            put("title", BillsText.GUIDE_TITLE)
            put("pages", list(BillsText.guide) { p -> buildJsonObject { put("title", p.title); put("text", p.text); put("helper", p.helper) } })
            val e = BillsGuideExample
            fun card(c: BillCardModel) = buildJsonObject { put("name", c.name); put("amount", c.amount); put("subtitle", c.payee); put("paid", c.paid) }
            put("example", buildJsonObject {
                put("suggestionKey", e.suggestion.key); put("suggestionName", e.suggestion.name); put("added", card(e.added))
                put("payee", e.PAYEE); put("category", e.CATEGORY); put("label", e.label); put("amount", e.amount); put("filledIn", card(e.filledIn))
                put("typedCaption", e.TYPED_CAPTION); put("typed", card(e.typed)); put("postedCaption", e.POSTED_CAPTION); put("posted", card(e.posted))
                put("balanceBefore", e.balanceBefore); put("bills", e.bills); put("withholding", e.withholding); put("left", e.left)
            })
        })
        editMode()
        put("hints", buildJsonObject {
            BillsHint.entries.forEach { about ->
                val h = BillsText.hint(about)
                put(about.name.lowercase(), buildJsonObject { put("title", h.title); put("paragraphs", list(h.paragraphs) { JsonPrimitive(it) }) })
            }
        })
    }
}
