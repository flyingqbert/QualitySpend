package com.qualityspend.shared

import com.qualityspend.shared.display.upcomingCard
import com.qualityspend.shared.display.upcomingScreen
import com.qualityspend.shared.display.upcomingSheet

import com.qualityspend.shared.core.AppError
import com.qualityspend.shared.core.Loadable
import com.qualityspend.shared.fake.FakeQualitySpendData
import com.qualityspend.shared.fake.FakeUpcoming
import com.qualityspend.shared.model.UpcomingSection
import kotlinx.datetime.DatePeriod
import kotlinx.datetime.plus
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** Which parts of Upcoming's card, screen and sheet show in each state (`display/UpcomingViews.kt`). */
class UpcomingViewsTest {
    private val data = FakeQualitySpendData()
    private val list = data.upcoming
    private val today = data.today
    private val tomorrow = today.plus(DatePeriod(days = 1))

    @Test fun `card shows the server's card rows, Late first, and the total`() {
        val card = assertNotNull(upcomingCard(Loadable(list), today, isCurrentMonth = true))
        assertEquals(listOf("Spotify", "Little Sprouts Daycare", "Netflix", "Xcel Energy"), card.rows.map { it.merchant })
        assertEquals("Late · expected Nov 20", card.rows.first().subtitle)
        assertEquals("About \$2,356 in the next 30 days", card.total)
        assertNull(card.emptyText)
        assertNull(card.error)
    }

    @Test fun `card is hidden on a past month, while loading, and with nothing recurring`() {
        assertNull(upcomingCard(Loadable(list), today, isCurrentMonth = false))
        assertNull(upcomingCard(Loadable(loading = true), today, isCurrentMonth = true))
        assertNull(upcomingCard(null, today, isCurrentMonth = true))
        assertNull(upcomingCard(Loadable(list.copy(items = emptyList())), today, isCurrentMonth = true))
    }

    @Test fun `card load error with nothing cached shows the read message`() {
        val card = assertNotNull(upcomingCard(Loadable(error = AppError.Offline), today, isCurrentMonth = true))
        assertEquals(AppError.Offline.readMessage, card.error)
        assertTrue(card.rows.isEmpty())
    }

    @Test fun `a refresh error over today's list keeps the rows and says nothing`() {
        val card = assertNotNull(upcomingCard(Loadable(list, error = AppError.Offline), today, isCurrentMonth = true))
        assertEquals(4, card.rows.size)
        assertNull(card.error)
    }

    @Test fun `a list from yesterday being refetched shows a placeholder row, never an empty card`() {
        val card = assertNotNull(upcomingCard(Loadable(list, loading = true), tomorrow, isCurrentMonth = true))
        assertTrue(card.refetching)
        assertTrue(card.rows.isEmpty())
        assertNull(card.total)
        assertNull(card.error)
    }

    @Test fun `the stale rule is the repository's`() {
        assertTrue(list.isFreshFor(today))
        assertFalse(list.isFreshFor(tomorrow))
    }

    @Test fun `a list from yesterday hides the rows and the total until a refetch succeeds`() {
        val card = assertNotNull(upcomingCard(Loadable(list, error = AppError.Offline), tomorrow, isCurrentMonth = true))
        assertTrue(card.rows.isEmpty())
        assertNull(card.total)
        assertEquals(AppError.Offline.readMessage, card.error)
        assertFalse(card.refetching)
    }

    @Test fun `nothing due in 30 days keeps the Late row and says so`() {
        val only = list.copy(items = list.items.filterNot { it.section == UpcomingSection.Next30 })
        val card = assertNotNull(upcomingCard(Loadable(only), today, isCurrentMonth = true))
        assertEquals("Nothing due in the next 30 days.", card.emptyText)
    }

    @Test fun `screen sections in order with the next 30 days' total`() {
        val s = upcomingScreen(Loadable(list), today)
        assertEquals(listOf("Late", "Next 30 days · about \$2,356", "Later", "Date unknown"), s.sections.map { it.title })
        assertEquals("Expected Nov 20 · Monthly", s.sections.first().rows.single().subtitle)
        assertEquals(listOf("Venmo", "YMCA"), s.dismissed.map { it.merchant })
    }

    @Test fun `stale screen keeps rows with absolute dates, no total, and the banner`() {
        val s = upcomingScreen(Loadable(list, error = AppError.Offline), tomorrow)
        assertEquals("Next 30 days", s.sections[1].title)
        assertEquals("Sun, Nov 29 · Weekly", s.sections[1].rows.first().subtitle)
        assertEquals(AppError.Offline.readMessage, s.staleError)
    }

    @Test fun `screen loading, error and empty`() {
        assertTrue(upcomingScreen(Loadable(), today).loading)
        assertEquals(AppError.Offline.readMessage, upcomingScreen(Loadable(error = AppError.Offline), today).error)
        assertTrue(upcomingScreen(Loadable(list.copy(items = emptyList(), dismissed = emptyList())), today).empty)
    }

    @Test fun `sheet is null once its series left the list`() {
        val gone = list.copy(items = list.items.filterNot { it.id == FakeUpcoming.XCEL })
        assertNull(upcomingSheet(gone, FakeUpcoming.XCEL, today, Loadable(), { "" }, { null }))
        val sheet = assertNotNull(upcomingSheet(list, FakeUpcoming.XCEL, today, Loadable(), { "" }, { null }))
        assertTrue(sheet.chargesLoading)
        assertEquals("about \$84", sheet.summary.usually)
        val failed = assertNotNull(upcomingSheet(list, FakeUpcoming.XCEL, today, Loadable(error = AppError.Offline), { "" }, { null }))
        assertEquals(AppError.Offline.readMessage, failed.chargesError)
        val loaded = assertNotNull(upcomingSheet(list, FakeUpcoming.XCEL, today, Loadable(FakeUpcoming.charges.getValue(FakeUpcoming.XCEL)), { "Household" }, { null }))
        assertEquals(listOf("\$91.12", "\$71.40"), loaded.charges.take(2).map { it.amount })
        assertEquals("Household", loaded.charges.first().category)
    }
}
