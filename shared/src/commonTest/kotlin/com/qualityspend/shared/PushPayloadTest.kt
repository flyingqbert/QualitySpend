package com.qualityspend.shared

import com.qualityspend.shared.model.PushActionKind
import com.qualityspend.shared.model.PushPayload
import com.qualityspend.shared.model.PushRoute
import com.qualityspend.shared.model.PushType
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** The push data map (design/push-notifications/delivery.md §2.3, §9). */
class PushPayloadTest {
    private fun sample(type: PushType) = PushPayload(
        type = type, nid = "5c1e0b4e-4b1a-4c86-9a0e-1d3c1c7d2f11", to = "0e0a6f7e-8d55-4d0b-8a4e-6a3c0f1b2c3d",
        channel = when (type) {
            PushType.Reauth -> "bank_stopped"
            PushType.Upcoming, PushType.UpcomingMany -> "upcoming"
            PushType.ReviewDigest -> "review"
            PushType.CreditLimit -> "credit_limit"
            PushType.LowBalance -> "low_balance"
            else -> "over_budget"
        },
        title = "Title for ${type.wire}", body = "Body", publicTitle = "Public",
        publicBody = if (type == PushType.Reauth) "A bank needs re-auth." else null,
        lines = if (type == PushType.UpcomingMany) listOf("A, $1.00, today", "B, \"quoted\", today") else emptyList(),
        action = if (type == PushType.OverBudget) "Mute Groceries for this month" else null,
        actionKind = when (type) {
            PushType.OverBudget, PushType.BudgetWarn -> PushActionKind.Mute
            PushType.OverBudgetMany -> PushActionKind.MuteAll
            PushType.Reauth -> PushActionKind.Fix
            else -> null
        },
        categoryId = "c1".takeIf { type == PushType.OverBudget || type == PushType.BudgetWarn },
        categoryIds = if (type == PushType.OverBudgetMany) listOf("c1", "c2") else emptyList(),
        categoryName = "Groceries".takeIf { type == PushType.OverBudget },
        month = "2026-12".takeIf { type.wire.startsWith("over") || type == PushType.BudgetWarn },
        itemId = "i1".takeIf { type == PushType.Reauth },
        seriesId = "s_abc".takeIf { type == PushType.Upcoming },
        transactionId = "t1".takeIf { type == PushType.ReviewDigest },
        accountId = "a1".takeIf { type == PushType.CreditLimit || type == PushType.LowBalance },
        sentAt = 1_797_000_000_000,
    )

    @Test fun `every type round-trips`() {
        for (type in PushType.entries) {
            val p = sample(type)
            assertEquals(p, PushPayload.parse(p.build()), type.wire)
        }
    }

    @Test fun `the iOS routing map the server sends parses, for every type, and carries no text`() {
        for (type in PushType.entries) {
            val p = sample(type)
            val routing = p.routing() // exactly what FcmPushSender puts in an iOS message's data block
            assertTrue(PushPayload.ROUTING_KEYS.containsAll(routing.keys), type.wire)
            assertTrue(PushPayload.KEYS.containsAll(PushPayload.ROUTING_KEYS))
            for (k in listOf("title", "body", "lines", "publicTitle", "publicBody", "action", "channel", "sentAt")) {
                assertTrue(k !in routing, "${type.wire}: $k")
            }
            val expected = PushRoute(
                type = p.type, nid = p.nid, to = p.to, categoryId = p.categoryId, categoryIds = p.categoryIds,
                categoryName = p.categoryName, month = p.month, itemId = p.itemId, seriesId = p.seriesId,
                transactionId = p.transactionId, accountId = p.accountId,
            )
            assertEquals(expected, PushPayload.parseRouting(routing), type.wire)
            // FCM adds its own keys (gcm.message_id, aps) beside ours on iOS: ignored.
            assertEquals(expected, PushPayload.parseRouting(routing + ("gcm.message_id" to "1")), type.wire)
        }
        val routing = sample(PushType.OverBudget).routing()
        assertNull(PushPayload.parseRouting(routing + ("v" to "2")))
        assertNull(PushPayload.parseRouting(routing + ("type" to "balance_low")))
        assertNull(PushPayload.parseRouting(routing - "nid"))
        assertNull(PushPayload.parseRouting(routing - "to"))
    }

    @Test fun `unknown version or type, or a missing key, parses to null`() {
        val map = sample(PushType.OverBudget).build()
        assertNull(PushPayload.parse(map + ("v" to "2")))
        assertNull(PushPayload.parse(map + ("type" to "balance_low")))
        assertNull(PushPayload.parse(map - "nid"))
        assertNull(PushPayload.parse(map + ("channel" to "marketing")))
    }

    @Test fun `only allowlisted keys, and absent fields are left out`() {
        for (type in PushType.entries) assertTrue(PushPayload.KEYS.containsAll(sample(type).build().keys), type.wire)
        val digest = sample(PushType.ReviewDigest).build()
        assertEquals(setOf("v", "type", "nid", "to", "channel", "title", "body", "publicTitle", "transactionId", "sentAt"), digest.keys)
        // No balance-shaped key could ever slip in.
        assertTrue(PushPayload.KEYS.none { "balance" in it.lowercase() || "available" in it.lowercase() || "saved" in it.lowercase() })
    }

    @Test fun `balance alerts carry only their type and account id beyond the text`() {
        for (type in listOf(PushType.CreditLimit, PushType.LowBalance)) {
            val map = sample(type).build()
            assertEquals(setOf("v", "type", "nid", "to", "channel", "title", "body", "publicTitle", "accountId", "sentAt"), map.keys, type.wire)
            assertEquals(setOf("v", "type", "nid", "to", "accountId"), sample(type).routing().keys, type.wire)
        }
        assertEquals("credit_limit", PushType.CreditLimit.wire)
        assertEquals("LOW_BALANCE", PushType.LowBalance.iosCategory)
        assertTrue("credit_limit" in PushPayload.CHANNELS && "low_balance" in PushPayload.CHANNELS)
    }

    @Test fun `the worst case stays under 2 KB`() {
        val name = "M".repeat(64)
        val worst = sample(PushType.UpcomingMany).copy(
            title = "6 charges coming up",
            body = "$name, $name, $name and 3 more, about $99,999.99 in all.",
            publicTitle = "6 upcoming charges",
            lines = List(6) { "$name, about $9,999.99, Dec 30 to Jan 2" },
        )
        val bytes = worst.build().entries.sumOf { (k, v) -> k.encodeToByteArray().size + v.encodeToByteArray().size }
        assertTrue(bytes < PushPayload.MAX_BYTES, "$bytes bytes")
    }

    @Test fun `iOS metadata per type`() {
        assertEquals("OVER_BUDGET_MANY", PushType.OverBudgetMany.iosCategory)
        assertEquals("bank", PushType.Reauth.threadId)
        assertTrue(PushType.ReviewDigest.passive)
        assertTrue(PushType.entries.filter { it != PushType.ReviewDigest }.none { it.passive })
    }
}
