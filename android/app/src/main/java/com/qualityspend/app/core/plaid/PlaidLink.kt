package com.qualityspend.app.core.plaid

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.platform.LocalContext
import com.plaid.link.OpenPlaidLink
import com.plaid.link.Plaid
import com.plaid.link.configuration.LinkTokenConfiguration
import com.plaid.link.result.LinkExit
import com.plaid.link.result.LinkSuccess
import com.qualityspend.shared.api.LinkedAccountDto

/** What came back from Plaid Link. */
sealed interface PlaidLinkOutcome {
    /** Hand [publicToken] to the backend (`ConnectionsRepository.exchange`, or `reauthComplete` in update mode). */
    data class Success(
        val publicToken: String,
        val institutionId: String?,
        val institutionName: String?,
        /** The accounts picked in Link (last four, type, subtype): the server checks them for a login that's already linked. */
        val accounts: List<LinkedAccountDto> = emptyList(),
    ) : PlaidLinkOutcome

    /** The person closed Link ([errorMessage] null) or Link failed ([errorMessage] is Plaid's display message). */
    data class Exited(val errorMessage: String?) : PlaidLinkOutcome
}

/**
 * Plaid Link via the Activity Result API. Returns a launcher: call it with a `link_token` from
 * `POST /v1/plaid/link-token` (with `itemId` for update mode / "Fix connection").
 *
 * The device only ever sees the short-lived `public_token`; the backend exchanges it for the
 * access token and keeps that server-side, so linking once works on every device.
 */
@Composable
fun rememberPlaidLinkLauncher(onResult: (PlaidLinkOutcome) -> Unit): (linkToken: String) -> Unit {
    val context = LocalContext.current
    val callback by rememberUpdatedState(onResult)
    val launcher = rememberLauncherForActivityResult(OpenPlaidLink()) { result ->
        callback(
            when (result) {
                is LinkSuccess -> PlaidLinkOutcome.Success(
                    publicToken = result.publicToken,
                    institutionId = result.metadata.institution?.id,
                    institutionName = result.metadata.institution?.name,
                    accounts = result.metadata.accounts.map { a ->
                        LinkedAccountDto(a.mask, a.subtype.accountType.json, a.subtype.json)
                    },
                )
                is LinkExit -> PlaidLinkOutcome.Exited(result.error?.displayMessage ?: result.error?.errorMessage)
            },
        )
    }
    return remember(launcher, context) {
        { token: String ->
            val config = LinkTokenConfiguration.Builder().token(token).build()
            launcher.launch(Plaid.createPlaidLinkSession(context.applicationContext, config))
        }
    }
}
