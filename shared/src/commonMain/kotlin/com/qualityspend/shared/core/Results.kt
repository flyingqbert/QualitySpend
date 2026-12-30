package com.qualityspend.shared.core

/** The outcome of every call that can fail. Nothing in `:shared` throws to the UI. */
sealed interface ApiResult<out T> {
    data class Ok<T>(val value: T) : ApiResult<T>
    data class Err(val error: AppError) : ApiResult<Nothing>
}

fun <T> ApiResult<T>.getOrNull(): T? = (this as? ApiResult.Ok)?.value
fun <T> ApiResult<T>.errorOrNull(): AppError? = (this as? ApiResult.Err)?.error
val ApiResult<*>.isOk: Boolean get() = this is ApiResult.Ok

inline fun <T, R> ApiResult<T>.map(f: (T) -> R): ApiResult<R> = when (this) {
    is ApiResult.Ok -> ApiResult.Ok(f(value))
    is ApiResult.Err -> this
}

inline fun <T> ApiResult<T>.onOk(f: (T) -> Unit): ApiResult<T> = also { if (it is ApiResult.Ok) f(it.value) }
inline fun <T> ApiResult<T>.onErr(f: (AppError) -> Unit): ApiResult<T> = also { if (it is ApiResult.Err) f(it.error) }

/**
 * Errors the app can act on. All text is user-facing, sentence case:
 * - [readMessage] when loading or refreshing failed (screen error state, pull-to-refresh, Sync now);
 * - [writeMessage] when an edit failed (snackbar after a rollback);
 * - [message] is the same as [writeMessage], kept so existing callers work.
 */
sealed interface AppError {
    val message: String
    val writeMessage: String get() = message
    val readMessage: String get() = message

    data object Offline : AppError {
        override val message = "You're offline. Changes weren't saved."
        override val readMessage = "You're offline. Try again."
    }
    data object Unauthorized : AppError {
        override val message = "Sign in again to continue."
    }
    data object DeviceSignedOut : AppError {
        override val message = "This device was signed out. Sign in again."
    }
    /** The account was deleted (here or on another device); signing in again starts a new one. */
    data object AccountDeleted : AppError {
        override val message = "Your account was deleted. Sign in to start a new one."
    }
    /** 403 `not_invited`: sign-up is invite-only and this account's email isn't on the list. Ends the session. */
    data object NotInvited : AppError {
        override val message = "This account isn't invited yet. QualitySpend is invite-only for now."
    }
    data class NeedsReauth(val itemId: String? = null) : AppError {
        override val message = "The bank needs you to sign in again."
    }
    data class DuplicateName(override val message: String = "That name is already used.") : AppError
    /** A rule with the same condition (field, operator, value) already exists. */
    data class DuplicateRule(override val message: String = "You already have a rule for that. Edit it instead.") : AppError
    data class SplitMismatch(override val message: String) : AppError
    data class AlreadyLinked(override val message: String = "This bank login is already linked.") : AppError
    data class NotFound(override val message: String = "It's no longer there.") : AppError
    /** [field]: the request field the server said it's about ("goalCents", "name"), when it said. */
    data class Validation(override val message: String, val field: String? = null) : AppError
    /**
     * 409 `count_changed`: a change to "all 214 matching" found a different number, so nothing was changed. [message] is
     * the server's sentence with both numbers. Reload the list and ask for the count again.
     */
    data class CountChanged(override val message: String = "The list changed. Check it and try again.") : AppError
    /** 426 `upgrade_required`: this build is older than the server's minimum; nothing works until it's updated. */
    data object UpgradeRequired : AppError {
        override val message = "This version of QualitySpend is out of date. Update the app to keep going."
    }
    data class Plaid(override val message: String = "The bank connection had a problem. Try again.") : AppError
    /** 403 `owner_only`: a family member tried something only the family's owner may do (banks, account settings, family). */
    data class OwnerOnly(override val message: String = "Only the family's owner can do this.") : AppError
    /** 404 `invalid_code`: a family invite code that's wrong, expired, used, or for another email. */
    data class InvalidCode(override val message: String = "This code isn't valid for your email, or it has expired.") : AppError
    /** 409 `has_banks`: joining a family needs no linked banks; unlink them first. */
    data class HasBanks(override val message: String = "Remove your linked banks before joining a family.") : AppError
    /** 409 `already_member`: inviting someone already in the family, or joining while already in one. */
    data class AlreadyMember(override val message: String = "Already in a family.") : AppError
    data class Server(val code: String, override val message: String = "Something went wrong. Try again.") : AppError {
        override val readMessage: String get() = "Couldn't load. Try again."
    }

    companion object {
        /** Maps the backend's ErrorResponse code (and HTTP status) to a typed error. */
        fun fromCode(status: Int, code: String?, message: String?, itemId: String? = null, field: String? = null): AppError = when (code) {
            "unauthorized" -> Unauthorized
            "device_signed_out" -> DeviceSignedOut
            "account_deleted" -> AccountDeleted
            "not_invited" -> NotInvited
            "needs_reauth" -> NeedsReauth(itemId)
            "duplicate_name" -> DuplicateName(message ?: "That name is already used.")
            "duplicate_rule" -> DuplicateRule(message ?: "You already have a rule for that. Edit it instead.")
            "split_mismatch" -> SplitMismatch(message ?: "Split lines must add up to the total.")
            "already_linked" -> AlreadyLinked(message ?: "This bank login is already linked.")
            "not_found" -> NotFound(message ?: "It's no longer there.")
            "plaid_error" -> Plaid()
            "upgrade_required" -> UpgradeRequired
            "bad_request", "missing_device" -> Validation(message ?: "Check what you entered.", field)
            "goal_closed" -> Validation(message ?: "This goal is complete. Reopen it to change its history.")
            "already_paid" -> Validation(message ?: "That purchase is already paid from a goal.")
            "count_changed" -> CountChanged(message ?: "The list changed. Check it and try again.")
            "owner_only" -> OwnerOnly(message ?: "Only the family's owner can do this.")
            "invalid_code" -> InvalidCode(message ?: "This code isn't valid for your email, or it has expired.")
            "has_banks" -> HasBanks(message ?: "Remove your linked banks before joining a family.")
            "already_member" -> AlreadyMember(message ?: "Already in a family.")
            "has_members" -> Validation(message ?: "People have joined your family. Remove them first.")
            "not_member" -> Validation(message ?: "You aren't in someone else's family.")
            "rate_limited" -> Validation(message ?: "Too many tries. Wait a moment and try again.")
            // Retirement balances from Plaid: the server's sentence is fine to show (shared RetirementLinks.kt has them).
            "balance_linked" -> Validation(message ?: com.qualityspend.shared.model.BALANCE_LINKED_MESSAGE)
            "account_taken" -> Validation(message ?: "This account was just linked to someone else.")
            "not_retirement" -> Validation(message ?: com.qualityspend.shared.model.NOT_RETIREMENT_MESSAGE)
            // Bills setup: the server's sentence names the card, label or month.
            "name_until" -> Validation(message ?: "That name is still on your bills.", field ?: "name")
            "label_in_use" -> Validation(message ?: "Another card already uses that label. Pick another label.")
            "card_removed" -> Validation(message ?: "This card was removed, so it can't be changed.")
            "undo_name_taken", "undo_label_taken", "undo_changed" -> Validation(message ?: "Can't undo. The card has changed since.")
            // A value out of range (529 plan, balance alert levels) and an alert on the wrong kind of account: the server's
            // sentence is shared (Plan529Math, BalanceAlertLevels.Errors), so it's fine to show.
            "invalid" -> Validation(message ?: "Check what you entered.", field)
            "not_credit" -> Validation(message ?: com.qualityspend.shared.model.BalanceAlertLevels.Errors.NOT_CREDIT, field)
            "not_depository" -> Validation(message ?: com.qualityspend.shared.model.BalanceAlertLevels.Errors.NOT_DEPOSITORY, field)
            // An alert amount that isn't less than the card's limit, or a card with no limit yet (custom-amounts.md §5.2).
            "above_limit" -> Validation(message ?: "Enter an amount less than the limit.", field)
            "no_limit" -> Validation(message ?: com.qualityspend.shared.model.BalanceAlertLevels.Errors.NO_LIMIT, field)
            else -> when (status) {
                401 -> Unauthorized
                404 -> NotFound()
                426 -> UpgradeRequired
                else -> Server(code ?: "http_$status")
            }
        }
    }
}

/** What a screen renders: the last value (kept while refreshing), whether a load is running, and the last error. */
data class Loadable<out T>(val value: T? = null, val loading: Boolean = false, val error: AppError? = null) {
    companion object {
        fun <T> loaded(value: T) = Loadable(value)
    }
}
