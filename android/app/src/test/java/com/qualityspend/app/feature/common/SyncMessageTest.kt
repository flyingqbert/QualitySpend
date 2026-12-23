package com.qualityspend.app.feature.common

import com.qualityspend.app.R
import com.qualityspend.shared.core.ApiResult
import com.qualityspend.shared.model.SyncResult
import kotlin.test.assertEquals
import org.junit.Test

class SyncMessageTest {
    private fun ok(added: Int, refreshing: Boolean) =
        ApiResult.Ok(SyncResult(added = added, modified = 0, removed = 0, refreshing = refreshing)).syncMessage().text

    @Test fun nothingNewWhileTheBankChecksSaysSo() =
        assertEquals(UiText.res(R.string.common_sync_checking_bank), ok(0, refreshing = true))

    @Test fun nothingNewAndNoCheckIsUpToDate() =
        assertEquals(UiText.res(R.string.common_sync_up_to_date), ok(0, refreshing = false))

    @Test fun newTransactionsWinOverRefreshing() =
        assertEquals(UiText.Plural(R.plurals.common_sync_new, 3), ok(3, refreshing = true))
}
