package com.qualityspend.shared

import com.qualityspend.shared.core.Loadable
import com.qualityspend.shared.display.NotificationCopy
import com.qualityspend.shared.fake.FakeBackend
import com.qualityspend.shared.fake.FakeQualitySpendData
import com.qualityspend.shared.fake.FakeUpcoming
import com.qualityspend.shared.model.FamilyRole
import com.qualityspend.shared.repo.FixConnectionOutcome
import com.qualityspend.shared.repo.AccountOpenOutcome
import com.qualityspend.shared.display.AccountGroup
import com.qualityspend.shared.repo.NotificationOpening
import com.qualityspend.shared.repo.SeriesOpenOutcome
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals

/** Opening Accounts (Fix connection) and Upcoming (one series) from a notification (events.md §2.2, §2.3). */
class NotificationOpeningTest {
    private val backend = FakeBackend()
    private val conns get() = backend.connectionsRepo.connections.value.value

    @Test fun `fix connection - a broken bank launches, a fixed one says so, a gone one is ignored`() = runTest {
        backend.connectionsRepo.refresh()
        assertEquals(FixConnectionOutcome.Launch(FakeQualitySpendData.ITEM_SAMPLE),
            NotificationOpening.fixConnection(FakeQualitySpendData.ITEM_SAMPLE, conns, backend.session))
        assertEquals(FixConnectionOutcome.AlreadyConnected(NotificationCopy.reconnected("Baxter Credit Union")),
            NotificationOpening.fixConnection(FakeQualitySpendData.ITEM_BCU, conns, backend.session))
        assertEquals(FixConnectionOutcome.Ignore, NotificationOpening.fixConnection("gone", conns, backend.session))
        assertEquals(FixConnectionOutcome.Ignore, NotificationOpening.fixConnection(FakeQualitySpendData.ITEM_SAMPLE, null, backend.session))
    }

    @Test fun `balance alert - reveals a shown account in its group, says a gone or hidden one is gone`() = runTest {
        backend.connectionsRepo.refresh()
        assertEquals(AccountOpenOutcome.Reveal(FakeQualitySpendData.ACCOUNT_BCU, AccountGroup.CardsAndLoans.key),
            NotificationOpening.account(FakeQualitySpendData.ACCOUNT_BCU, conns))
        assertEquals(AccountOpenOutcome.Reveal(FakeQualitySpendData.ACCOUNT_SAMPLE, AccountGroup.CheckingAndSavings.key),
            NotificationOpening.account(FakeQualitySpendData.ACCOUNT_SAMPLE, conns))
        assertEquals(AccountOpenOutcome.Gone("That account isn't in QualitySpend anymore."), NotificationOpening.account("gone", conns))
        val hidden = conns!!.map { c -> c.copy(accounts = c.accounts.map { if (it.id == FakeQualitySpendData.ACCOUNT_BCU) it.copy(shown = false) else it }) }
        assertEquals(AccountOpenOutcome.Gone(), NotificationOpening.account(FakeQualitySpendData.ACCOUNT_BCU, hidden))
        assertEquals(AccountOpenOutcome.Ignore, NotificationOpening.account(FakeQualitySpendData.ACCOUNT_BCU, null))
    }

    @Test fun `fix connection - a member never gets Link`() = runTest {
        backend.connectionsRepo.refresh()
        backend.meState.value = Loadable(backend.meState.value.value!!.copy(role = FamilyRole.Member))
        assertEquals(FixConnectionOutcome.Ignore, NotificationOpening.fixConnection(FakeQualitySpendData.ITEM_SAMPLE, conns, backend.session))
    }

    @Test fun `fix connection - waits for me on a cold start, and gives up after the wait`() = runTest {
        backend.connectionsRepo.refresh()
        val me = backend.meState.value.value!!
        backend.meState.value = Loadable(loading = true)
        launch { delay(500); backend.meState.value = Loadable(me) }
        assertEquals(FixConnectionOutcome.Launch(FakeQualitySpendData.ITEM_SAMPLE),
            NotificationOpening.fixConnection(FakeQualitySpendData.ITEM_SAMPLE, conns, backend.session))

        backend.meState.value = Loadable(loading = true)
        assertEquals(FixConnectionOutcome.Ignore,
            NotificationOpening.fixConnection(FakeQualitySpendData.ITEM_SAMPLE, conns, backend.session, meWaitMs = 1_000))
    }

    @Test fun `series - open when listed, gone with the hidden merchant's name, or without one`() = runTest {
        assertEquals(SeriesOpenOutcome.Open(FakeUpcoming.XCEL), NotificationOpening.series(backend.upcoming, FakeUpcoming.XCEL))
        val hidden = NotificationOpening.series(backend.upcoming, FakeUpcoming.VENMO)
        assertEquals(SeriesOpenOutcome.Gone("Venmo"), hidden)
        assertEquals("Venmo isn't coming up anymore.", (hidden as SeriesOpenOutcome.Gone).message)
        assertEquals(SeriesOpenOutcome.Gone(null), NotificationOpening.series(backend.upcoming, "gone"))
    }
}
