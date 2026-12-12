package com.qualityspend.shared.display

import com.qualityspend.shared.core.Loadable
import com.qualityspend.shared.model.Transaction
import com.qualityspend.shared.model.UpcomingCharge
import com.qualityspend.shared.model.UpcomingList
import com.qualityspend.shared.model.UpcomingSection
import kotlinx.datetime.LocalDate

/*
 * What Upcoming's card, screen and series sheet show in each state (design/upcoming-expenses/plan.md §3, §4, §2.6), for
 * Android and iOS. The server decides statuses, sections, card rows and totals; `UpcomingDisplay` words them; these
 * functions only pick which parts apply: card hidden unless it's the current month and something recurs, a stale list
 * (`UpcomingList.isFreshFor`) shows no card rows and no totals, loading / error / staleError / empty for the screen, and
 * the sheet's charges. Platforms add only their own bits (Sync now, the open "Not recurring" group, snackbars).
 */

/** One series row (card or screen): merchant, "{date} · {cadence}", amount, and the one spoken sentence. */
data class UpcomingRowModel(
    val id: String,
    val merchant: String,
    val subtitle: String,
    val amount: String,
    val accessibilityText: String,
)

fun UpcomingCharge.upcomingRow(today: LocalDate, fresh: Boolean, onCard: Boolean) = UpcomingRowModel(
    id = id,
    merchant = merchant,
    subtitle = UpcomingDisplay.subtitle(this, today, fresh, onCard),
    amount = UpcomingDisplay.amountText(this),
    accessibilityText = UpcomingDisplay.accessibilityText(this, today, fresh),
)

/**
 * Overview › Upcoming. [rows] are the server's card rows; empty when the list is stale or failed to load.
 * [refetching]: a stale list is being refetched (no rows yet): draw one placeholder row, never an empty card.
 * [error]: the load error with "Try again" (nothing cached, or a stale list whose refetch failed).
 */
data class UpcomingCardModel(
    /** "About $2,356 in the next 30 days"; null when stale or nothing is counted. */
    val total: String? = null,
    val rows: List<UpcomingRowModel> = emptyList(),
    /** "Nothing due in the next 30 days." */
    val emptyText: String? = null,
    val refetching: Boolean = false,
    /** `AppError.readMessage`. */
    val error: String? = null,
)

/**
 * The card, or null (no card): not the current month, still loading with nothing cached, or nothing is recurring.
 * A refresh that fails over a fresh list keeps the rows and says nothing (Overview's own banner covers sync errors).
 * [localToday] is the device's date (the date ticker's).
 */
fun upcomingCard(source: Loadable<UpcomingList>?, localToday: LocalDate, isCurrentMonth: Boolean): UpcomingCardModel? {
    if (!isCurrentMonth || source == null) return null
    val list = source.value
        ?: return source.error?.let { UpcomingCardModel(error = it.readMessage) }
    if (list.items.isEmpty()) return null
    if (!list.isFreshFor(localToday)) {
        val error = source.error?.readMessage
        return UpcomingCardModel(refetching = error == null, error = error)
    }
    return UpcomingCardModel(
        total = UpcomingDisplay.totalText(list, fresh = true),
        rows = list.cardItems.map { it.upcomingRow(localToday, fresh = true, onCard = true) },
        emptyText = UpcomingDisplay.cardEmptyText(list),
    )
}

data class UpcomingSectionModel(val section: UpcomingSection, val title: String, val rows: List<UpcomingRowModel>)

/** A merchant hidden with "Not recurring": "Bring back" restores it. */
data class DismissedRowModel(val id: String, val merchant: String)

/** The Upcoming screen's content. */
data class UpcomingScreenModel(
    /** Nothing cached yet: skeleton rows. */
    val loading: Boolean = false,
    /** Nothing cached and the load failed: the full error with "Try again". */
    val error: String? = null,
    /** Cached rows shown and the last fetch failed (offline, or stale after midnight): the banner above them. */
    val staleError: String? = null,
    /** Loaded with no series at all: the empty state. */
    val empty: Boolean = false,
    /** Non-empty sections only, in the server's order; a stale list has absolute dates and no total. */
    val sections: List<UpcomingSectionModel> = emptyList(),
    val dismissed: List<DismissedRowModel> = emptyList(),
)

fun upcomingScreen(source: Loadable<UpcomingList>, localToday: LocalDate): UpcomingScreenModel {
    val list = source.value
    val base = UpcomingScreenModel(
        loading = list == null && source.error == null,
        error = if (list == null) source.error?.readMessage else null,
        staleError = if (list != null) source.error?.readMessage else null,
    )
    list ?: return base
    val fresh = list.isFreshFor(localToday)
    return base.copy(
        empty = list.items.isEmpty(),
        sections = UpcomingDisplay.sections(list).map { s ->
            UpcomingSectionModel(s, UpcomingDisplay.sectionTitle(s, list, fresh), list.section(s).map { it.upcomingRow(localToday, fresh, onCard = false) })
        },
        dismissed = list.dismissed.map { DismissedRowModel(it.id, it.merchant) },
    )
}

/** The series sheet: the summary (from the list) and its newest charges (fetched when it opens). */
data class UpcomingSheetView(
    val id: String,
    val summary: UpcomingDisplay.SheetModel,
    val charges: List<TransactionRowModel> = emptyList(),
    val chargesLoading: Boolean = false,
    /** `AppError.readMessage`, with "Try again". */
    val chargesError: String? = null,
)

/** Null when the series isn't in the list any more (hidden, or gone after a refetch): close the sheet. */
fun upcomingSheet(
    list: UpcomingList?,
    id: String,
    localToday: LocalDate,
    charges: Loadable<List<Transaction>>,
    categoryName: (String?) -> String,
    labelName: (String) -> String?,
): UpcomingSheetView? {
    val item = list?.item(id) ?: return null
    val rows = charges.value
    return UpcomingSheetView(
        id = id,
        summary = UpcomingDisplay.sheetModel(item, localToday, list.isFreshFor(localToday)),
        charges = rows.orEmpty().map { it.toRowModel(categoryName, labelName) },
        chargesLoading = rows == null && charges.error == null,
        chargesError = if (rows == null) charges.error?.readMessage else null,
    )
}
