package com.qualityspend.shared

import com.qualityspend.shared.api.AccountUpdate
import com.qualityspend.shared.core.ApiResult
import com.qualityspend.shared.core.AppError
import com.qualityspend.shared.display.BalanceAlertKind
import com.qualityspend.shared.display.ClosingSaves
import com.qualityspend.shared.display.saveClosingFields
import com.qualityspend.shared.fake.FakeBackend
import com.qualityspend.shared.fake.FakeQualitySpendData
import kotlinx.coroutines.async
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals

/** The account settings sheet closing with both fields typed (custom-amounts.md §3.3): limit first, then the amount. */
class ClosingSavesTest {
    private val backend = FakeBackend()
    private val visa = FakeQualitySpendData.ACCOUNT_BCU

    @Test fun `the limit is queued before the amount, which is checked against it`() = runTest {
        backend.connectionsRepo.refresh()
        backend.holdSettingsSaves()
        val r = async { backend.connectionsRepo.saveClosingFields(visa, true, 800_000, BalanceAlertKind.NearLimit, 600_000) }
        backend.releaseSettingsSaves()
        assertEquals(ClosingSaves(ApiResult.Ok(Unit), ApiResult.Ok(Unit)), r.await())
        assertEquals(listOf(AccountUpdate(creditLimitCents = 800_000), AccountUpdate(creditAlertLeftCents = 600_000)), backend.settingsSent)
    }

    @Test fun `only what was typed is saved, and a failure reports for its own field`() = runTest {
        backend.connectionsRepo.refresh()
        backend.failNext = AppError.Offline
        val r = backend.connectionsRepo.saveClosingFields(visa, false, null, BalanceAlertKind.NearLimit, 30_000)
        assertEquals(ClosingSaves(null, ApiResult.Err(AppError.Offline)), r)
        assertEquals(emptyList(), backend.settingsSent)
    }

    @Test fun `a limit-only close saves just the limit`() = runTest {
        backend.connectionsRepo.refresh()
        val r = backend.connectionsRepo.saveClosingFields(visa, true, 300_000, null, null)
        assertEquals(ClosingSaves(ApiResult.Ok(Unit), null), r)
        assertEquals(listOf(AccountUpdate(creditLimitCents = 300_000)), backend.settingsSent)
    }

    @Test fun `a failed limit doesn't stop the amount, and each reports for itself`() = runTest {
        backend.connectionsRepo.refresh()
        backend.holdSettingsSaves()
        val r = async { backend.connectionsRepo.saveClosingFields(visa, true, 800_000, BalanceAlertKind.NearLimit, 30_000) }
        backend.failNext = AppError.Offline
        backend.releaseSettingsSaves()
        assertEquals(ClosingSaves(ApiResult.Err(AppError.Offline), ApiResult.Ok(Unit)), r.await())
        assertEquals(listOf(AccountUpdate(creditAlertLeftCents = 30_000)), backend.settingsSent)
    }
}
