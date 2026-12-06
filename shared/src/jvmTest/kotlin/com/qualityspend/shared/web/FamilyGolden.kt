package com.qualityspend.shared.web

import com.qualityspend.shared.api.CreatedInviteDto
import com.qualityspend.shared.api.FamilyDto
import com.qualityspend.shared.api.FamilyInviteDto
import com.qualityspend.shared.api.FamilyMemberDto
import com.qualityspend.shared.api.FamilyPersonDto
import com.qualityspend.shared.api.MeResponse
import com.qualityspend.shared.api.QualitySpendJson
import com.qualityspend.shared.display.FamilyDisplay
import com.qualityspend.shared.display.Formatters
import com.qualityspend.shared.display.InviteCodes
import com.qualityspend.shared.fake.FakeQualitySpendData
import com.qualityspend.shared.model.Family
import com.qualityspend.shared.model.FamilyCapabilities
import com.qualityspend.shared.model.FamilyMember
import com.qualityspend.shared.model.FamilyPerson
import com.qualityspend.shared.model.FamilyRole
import kotlinx.datetime.TimeZone
import kotlinx.datetime.toLocalDateTime
import kotlinx.serialization.ExperimentalSerializationApi
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.encodeToJsonElement
import kotlinx.serialization.json.put
import kotlin.time.Duration.Companion.days
import kotlin.time.Duration.Companion.hours
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds
import kotlin.time.Instant

/**
 * Family accounts' golden file (web phase 4) and fixtures: `InviteCodes` (normalize, format, typed, fromPayload,
 * joinUrl), `FamilyDisplay.expiryText`, `FamilyRole.from` + capabilities (and `FamilyCapabilities.of(null)`), display
 * names, `deleteAccountDeletesFamilyData`, a member's "Joined Nov 20", plus `FakeQualitySpendData`'s three family views and
 * Kelly's `/me` as wire JSON. [WebGolden.files] includes [files].
 */
object FamilyGolden {
    private val data = FakeQualitySpendData()
    private val zone = TimeZone.of("America/Chicago")

    fun files(): Map<String, String> = linkedMapOf(
        "web/test/golden/family.json" to pretty(family()),
        "web/test/fixtures/family.json" to pretty(QualitySpendJson.encodeToJsonElement(data.family.toWire())),
        "web/test/fixtures/family-member.json" to pretty(QualitySpendJson.encodeToJsonElement(data.memberFamily.toWire())),
        "web/test/fixtures/family-solo.json" to pretty(QualitySpendJson.encodeToJsonElement(data.soloFamily.toWire())),
        "web/test/fixtures/me-member.json" to pretty(
            QualitySpendJson.encodeToJsonElement(
                MeResponse("user-kelly", "kelly@example.com", "Kelly", FakeQualitySpendData.DEVICE_CHROME, role = "member", familyOwnerName = "Matt"),
            ),
        ),
        "web/test/fixtures/family-invite.json" to pretty(
            QualitySpendJson.encodeToJsonElement(
                CreatedInviteDto(
                    "invite-new", "alex@example.com", FakeQualitySpendData.INVITE_CODE,
                    InviteCodes.joinUrl(FakeQualitySpendData.INVITE_CODE)!!, (data.now + 7.days).toString(),
                ),
            ),
        ),
    )

    private fun family(): JsonObject = buildJsonObject {
        val inputs = listOf(
            "K7MP2QXR", "k7mp-2qxr", " K7MP 2QXR ", "K7MP-2QX", "K7MP2QXRA", "K0MP2QXR", "KOMP2QXR", "K1MP2QXR", "KIMP2QXR",
            "KLMP2QXR", "", "abcde", "abcd-efgh-jk", "a-b c_d!e", "kol1i23", "https://qualityspend.web.app/join?code=K7MP2QXR",
            "https://qualityspend.web.app/join/?code=k7mp-2qxr", "http://localhost:3000/join?x=1&code=K7MP2QXR#top",
            "qualityspend.web.app/join?code=K7MP%2D2QXR", "https://qualityspend.web.app/join?code=K7MP+2QXR",
            "https://qualityspend.web.app/other?code=K7MP2QXR", "https://qualityspend.web.app/join?code=K0MP2QXR",
            "https://qualityspend.web.app/join", "https://example.com/a/join?code=K7MP2QXR", "/join?code=K7MP2QXR",
            "join?code=K7MP2QXR", "https://qualityspend.web.app/join?codes=K7MP2QXR",
        )
        put("alphabet", InviteCodes.ALPHABET)
        put("joinUrlPrefix", InviteCodes.JOIN_URL)
        put("codes", buildJsonArray {
            inputs.forEach { raw ->
                add(buildJsonObject {
                    put("raw", raw)
                    put("normalize", InviteCodes.normalize(raw))
                    put("format", InviteCodes.format(raw))
                    put("typed", InviteCodes.typed(raw))
                    put("fromPayload", InviteCodes.fromPayload(raw))
                    put("joinUrl", InviteCodes.joinUrl(raw))
                })
            }
        })
        val now = data.now
        val lefts = listOf(
            7.days, 6.days + 5.hours, 2.days, 1.days + 23.hours, 1.days, 23.hours + 59.minutes, 5.hours, 1.hours, 59.minutes,
            12.minutes, 30.seconds, 1.seconds, 0.seconds, (-1).seconds, (-3).days,
        )
        put("now", now.toString())
        put("expiry", buildJsonArray {
            lefts.forEach { d ->
                val at = now + d
                add(buildJsonObject { put("expiresAt", at.toString()); put("text", FamilyDisplay.expiryText(at, now)) })
            }
        })
        put("roles", buildJsonArray {
            listOf(null, "owner", "member", "admin", "").forEach { wire ->
                val role = FamilyRole.from(wire)
                add(buildJsonObject { put("wire", wire); put("role", role.wire); put("capabilities", caps(role.capabilities)) })
            }
        })
        put("noMe", caps(FamilyCapabilities.of(null)))
        put("names", buildJsonArray {
            listOf("Kelly" to "kelly@example.com", null to "kelly@example.com", "  " to " kelly@example.com ", null to null, " " to "", " Sam " to null)
                .forEach { (name, email) ->
                    add(buildJsonObject { put("name", name); put("email", email); put("displayName", FamilyPerson("x", name, email, false).displayName) })
                }
        })
        put("families", buildJsonArray {
            listOf("owner" to data.family, "member" to data.memberFamily, "solo" to data.soloFamily).forEach { (name, f) ->
                add(buildJsonObject {
                    put("name", name)
                    put("deleteAccountDeletesFamilyData", f.deleteAccountDeletesFamilyData)
                    put("ownerName", f.owner.displayName)
                    put("joined", buildJsonArray {
                        f.members.forEach { m -> add(buildJsonObject { put("id", m.id); put("text", joined(m)) }) }
                    })
                })
            }
        })
    }

    /** "Nov 20", in the web's test time zone (America/Chicago). */
    private fun joined(m: FamilyMember): String = Formatters.shortDate(m.joinedAt.toLocalDateTime(zone).date)

    private fun caps(c: FamilyCapabilities) = buildJsonObject {
        put("canManageBanks", c.canManageBanks)
        put("canEditAccountSettings", c.canEditAccountSettings)
        put("canManageFamily", c.canManageFamily)
        put("canJoinFamily", c.canJoinFamily)
        put("canLeaveFamily", c.canLeaveFamily)
    }

    private fun Family.toWire() = FamilyDto(
        role = role.wire,
        owner = FamilyPersonDto(owner.id, owner.name, owner.email, owner.isYou),
        members = members.map { FamilyMemberDto(it.id, it.name, it.email, it.joinedAt.toString(), it.isYou) },
        invites = invites.map { FamilyInviteDto(it.id, it.email, it.expiresAt.toString()) },
    )

    @OptIn(ExperimentalSerializationApi::class)
    private val prettyJson = Json { prettyPrint = true; prettyPrintIndent = "  " }

    private fun pretty(e: JsonElement): String = prettyJson.encodeToString(JsonElement.serializer(), e) + "\n"
}
