package com.qualityspend.app.core.plaid

import com.qualityspend.app.feature.common.VmTest
import com.qualityspend.shared.fake.FakeBackend
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull

/** A Link token never opens Link over App lock. */
class PlaidLinkControllerTest : VmTest() {
    @Test fun `a token that arrives while locked waits, still preparing, then opens once`() = runVm {
        val open = MutableStateFlow(false)
        val plaid = PlaidLinkController(FakeBackend().connectionsRepo, backgroundScope, open)
        plaid.fix("item-1")
        assertNull(plaid.state.value.pending)
        // The shell still sees a fix under way, so Getting started doesn't open.
        assertEquals(LinkTarget.Fix("item-1"), plaid.state.value.preparing)
        open.value = true
        assertEquals("item-1", assertNotNull(plaid.state.value.pending).fixItemId)
        assertNull(plaid.state.value.preparing)
        open.value = false // locked again before the screen took it
        assertNull(plaid.state.value.pending)
        open.value = true
        assertNotNull(plaid.state.value.pending)
        plaid.launched()
        assertNull(plaid.state.value.pending)
        open.value = false
        open.value = true
        assertNull(plaid.state.value.pending)
    }
}
