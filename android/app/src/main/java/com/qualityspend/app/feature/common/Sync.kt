package com.qualityspend.app.feature.common

import com.qualityspend.app.R
import com.qualityspend.shared.core.ApiResult
import com.qualityspend.shared.core.AppError
import com.qualityspend.shared.model.SyncResult

/** Snackbar text after pull-to-refresh (= Sync now). */
fun ApiResult<SyncResult>.syncMessage(): UiMessage = when (this) {
    is ApiResult.Ok -> UiMessage(
        if (value.added == 0) UiText.res(R.string.common_sync_up_to_date)
        else UiText.Plural(R.plurals.common_sync_new, value.added),
    )
    is ApiResult.Err -> UiMessage(
        if (error is AppError.NeedsReauth) UiText.res(R.string.common_sync_fix) else UiText.Plain(error.readMessage),
    )
}
