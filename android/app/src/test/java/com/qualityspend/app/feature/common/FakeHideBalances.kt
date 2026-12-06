package com.qualityspend.app.feature.common

import com.qualityspend.app.core.settings.HideBalancesStore
import kotlinx.coroutines.flow.MutableStateFlow

/** In-memory Hide balances pref: [value] null = not read yet. */
class FakeHideBalances(initial: Boolean?) : HideBalancesStore {
    val value = MutableStateFlow(initial)
    override val hideBalances = value
    override suspend fun setHideBalances(hide: Boolean) { value.value = hide }
}
