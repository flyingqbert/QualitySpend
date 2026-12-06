package com.qualityspend.shared

import com.qualityspend.shared.api.CreatedInviteDto
import com.qualityspend.shared.api.FamilyDto
import com.qualityspend.shared.api.FamilyInviteDto
import com.qualityspend.shared.api.FamilyMemberDto
import com.qualityspend.shared.api.FamilyPersonDto
import com.qualityspend.shared.api.LabelDto
import com.qualityspend.shared.api.MeResponse
import com.qualityspend.shared.core.ApiResult
import com.qualityspend.shared.core.AppError
import com.qualityspend.shared.core.Loadable
import com.qualityspend.shared.display.FamilyDisplay
import com.qualityspend.shared.display.InviteCodes
import com.qualityspend.shared.fake.FakeBackend
import com.qualityspend.shared.fake.FakeQualitySpendData
import com.qualityspend.shared.model.FamilyCapabilities
import com.qualityspend.shared.model.FamilyRole
import com.qualityspend.shared.repo.CacheCoordinator
import com.qualityspend.shared.repo.FamilyRepositoryImpl
import com.qualityspend.shared.repo.LabelsRepositoryImpl
import com.qualityspend.shared.repo.SessionEvents
import com.qualityspend.shared.repo.SessionRepositoryImpl
import io.ktor.http.HttpStatusCode
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.async
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.yield
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.days
import kotlin.time.Duration.Companion.hours
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds
import kotlin.time.Instant

class FamilyTest {

    // ---------- Codes ----------

    @Test fun normalizeAcceptsAnyCaseDashesAndSpaces() {
        assertEquals("ABCDEFGH", InviteCodes.normalize("abcd-efgh"))
        assertEquals("ABCDEFGH", InviteCodes.normalize(" ABCD EFGH "))
        assertEquals("K7MP2QXR", InviteCodes.normalize("k7-mp-2q-xr"))
    }

    @Test fun normalizeRejectsWrongLengthAndAmbiguousCharacters() {
        assertNull(InviteCodes.normalize("ABCD-EFG"))
        assertNull(InviteCodes.normalize("ABCD-EFGHJ"))
        assertNull(InviteCodes.normalize("ABCD-EFG0")) // zero isn't in the alphabet
        assertNull(InviteCodes.normalize("ABCD-EFGI"))
        assertNull(InviteCodes.normalize(""))
    }

    @Test fun formatShowsTheDash() {
        assertEquals("ABCD-EFGH", InviteCodes.format("abcdefgh"))
        assertEquals("K7MP-2QXR", InviteCodes.format("K7MP-2QXR"))
        assertNull(InviteCodes.format("nope"))
    }

    @Test fun typedFormatsAsYouType() {
        assertEquals("", InviteCodes.typed(""))
        assertEquals("ABCD", InviteCodes.typed("abcd"))
        assertEquals("ABCD-E", InviteCodes.typed("abcde"))
        assertEquals("ABCD-EFGH", InviteCodes.typed("abcd-efgh-jk"))
        assertEquals("ABCD-EF", InviteCodes.typed("ab cd--e0f")) // 0 dropped
    }

    @Test fun payloadFromTheQrLink() {
        assertEquals("K7MP2QXR", InviteCodes.fromPayload("https://qualityspend.web.app/join?code=K7MP2QXR"))
        assertEquals("K7MP2QXR", InviteCodes.fromPayload("https://qualityspend.web.app/join/?utm=x&code=k7mp-2qxr#top"))
        assertEquals("K7MP2QXR", InviteCodes.fromPayload("http://localhost:3000/join?code=K7MP%2D2QXR"))
        assertEquals("K7MP2QXR", InviteCodes.fromPayload("qualityspend.web.app/join?code=K7MP2QXR"))
        assertEquals("K7MP2QXR", InviteCodes.fromPayload("  k7mp-2qxr\n"))
    }

    @Test fun payloadWithoutAValidCodeIsNull() {
        assertNull(InviteCodes.fromPayload("https://qualityspend.web.app/join?code=SHORT"))
        assertNull(InviteCodes.fromPayload("https://qualityspend.web.app/join"))
        assertNull(InviteCodes.fromPayload("https://qualityspend.web.app/other?code=K7MP2QXR"))
        assertNull(InviteCodes.fromPayload("https://qualityspend.web.app/join?xcode=K7MP2QXR"))
        assertNull(InviteCodes.fromPayload("hello"))
    }

    @Test fun joinUrlRoundTrips() {
        val url = InviteCodes.joinUrl("k7mp-2qxr")
        assertEquals("https://qualityspend.web.app/join?code=K7MP2QXR", url)
        assertEquals("K7MP2QXR", InviteCodes.fromPayload(url!!))
    }

    // ---------- Expiry ----------

    private val now = Instant.parse("2026-11-28T21:00:00Z")

    @Test fun expiryRoundsDown() {
        assertEquals("Expires in 6 days", FamilyDisplay.expiryText(now + 7.days - 1.seconds, now))
        assertEquals("Expires in 6 days", FamilyDisplay.expiryText(now + 6.days + 5.hours, now))
        assertEquals("Expires in 1 day", FamilyDisplay.expiryText(now + 1.days + 23.hours, now))
        assertEquals("Expires in 23 hours", FamilyDisplay.expiryText(now + 1.days - 1.seconds, now))
        assertEquals("Expires in 1 hour", FamilyDisplay.expiryText(now + 1.hours, now))
        assertEquals("Expires in 59 min", FamilyDisplay.expiryText(now + 1.hours - 1.seconds, now))
        assertEquals("Expires in 1 min", FamilyDisplay.expiryText(now + 10.seconds, now))
        assertEquals("Expired", FamilyDisplay.expiryText(now, now))
        assertEquals("Expired", FamilyDisplay.expiryText(now - 3.minutes, now))
    }

    // ---------- Roles ----------

    @Test fun capabilitiesByRole() {
        val owner = FamilyRole.Owner.capabilities
        assertTrue(owner.canManageBanks && owner.canEditAccountSettings && owner.canManageFamily && owner.canJoinFamily)
        assertFalse(owner.canLeaveFamily)
        val member = FamilyRole.Member.capabilities
        assertFalse(member.canManageBanks || member.canEditAccountSettings || member.canManageFamily || member.canJoinFamily)
        assertTrue(member.canLeaveFamily)
    }

    @Test fun roleParsesLeniently() {
        assertEquals(FamilyRole.Owner, FamilyRole.from("owner"))
        assertEquals(FamilyRole.Member, FamilyRole.from("member"))
        assertEquals(FamilyRole.Owner, FamilyRole.from(null))
        assertEquals(FamilyRole.Member, FamilyRole.from("admin")) // unknown: the fewer capabilities
    }

    @Test fun deleteWarningOnlyForAnOwnerWithMembers() {
        val d = FakeQualitySpendData()
        assertTrue(d.family.deleteAccountDeletesFamilyData)
        assertFalse(d.soloFamily.deleteAccountDeletesFamilyData)
        assertFalse(d.memberFamily.deleteAccountDeletesFamilyData)
    }

    @Test fun errorCodesMap() {
        assertIs<AppError.OwnerOnly>(AppError.fromCode(403, "owner_only", "Only the family's owner can do this"))
        assertIs<AppError.InvalidCode>(AppError.fromCode(404, "invalid_code", null))
        assertIs<AppError.HasBanks>(AppError.fromCode(409, "has_banks", null))
        val already = AppError.fromCode(409, "already_member", "kelly@example.com is already in your family")
        assertEquals("kelly@example.com is already in your family", assertIs<AppError.AlreadyMember>(already).message)
        assertIs<AppError.Validation>(AppError.fromCode(409, "has_members", null))
        assertIs<AppError.Validation>(AppError.fromCode(409, "not_member", null))
        assertEquals("Too many tries. Wait a moment and try again.", AppError.fromCode(429, "rate_limited", null).message)
    }

    // ---------- Real repository ----------

    private fun familyDto(role: String = "owner") = FamilyDto(
        role = role,
        owner = FamilyPersonDto("u-matt", "Matt", "matt@example.com", isYou = role == "owner"),
        members = listOf(FamilyMemberDto("u-kelly", "Kelly", "kelly@example.com", "2026-11-20T18:00:00Z", isYou = role == "member")),
        invites = if (role == "owner") listOf(
            FamilyInviteDto("inv-1", "sam@example.com", "2026-12-04T18:00:00Z"),
            FamilyInviteDto("inv-2", "pat@example.com", "2026-12-05T18:00:00Z"),
        ) else emptyList(),
    )

    private class Env {
        val server = FakeServer()
        val api = testApi(server)
        val coordinator = CacheCoordinator()
        val session = SessionRepositoryImpl(api, coordinator, SessionEvents())
        val repo = FamilyRepositoryImpl(api, session, coordinator)
    }

    @Test fun refreshMapsTheFamily() = runTest {
        val env = Env()
        env.server.on("GET /v1/family") { ok(json(familyDto())) }
        val f = assertIs<ApiResult.Ok<com.qualityspend.shared.model.Family>>(env.repo.refresh()).value
        assertEquals(FamilyRole.Owner, f.role)
        assertEquals("Kelly", f.members.single().displayName)
        assertEquals(Instant.parse("2026-11-20T18:00:00Z"), f.members.single().joinedAt)
        assertEquals(listOf("inv-1", "inv-2"), f.invites.map { it.id })
        assertEquals(f, env.repo.family.value.value)
    }

    @Test fun meCarriesRoleAndOwnerName() = runTest {
        val env = Env()
        env.server.on("GET /v1/me") { ok(json(MeResponse("u-kelly", "kelly@example.com", "Kelly", "dev-1234", "member", "Matt"))) }
        val me = env.session.refreshMe().let { assertIs<ApiResult.Ok<com.qualityspend.shared.model.Me>>(it).value }
        assertEquals(FamilyRole.Member, me.role)
        assertEquals("Matt", me.familyOwnerName)
        assertFalse(me.role.capabilities.canManageBanks)
    }

    @Test fun inviteTrimsAndReplacesThePendingInviteForThatEmail() = runTest {
        val env = Env()
        env.server.on("GET /v1/family") { ok(json(familyDto())) }
        env.server.on("POST /v1/family/invites") {
            ok(json(CreatedInviteDto("inv-3", "sam@example.com", "K7MP-2QXR", "https://qualityspend.web.app/join?code=K7MP2QXR", "2026-12-05T21:00:00Z")), HttpStatusCode.Created)
        }
        env.repo.refresh()
        val created = assertIs<ApiResult.Ok<com.qualityspend.shared.model.CreatedInvite>>(env.repo.invite("  sam@example.com ")).value
        assertEquals("K7MP2QXR", created.code)
        assertEquals("K7MP-2QXR", InviteCodes.format(created.code))
        assertTrue(env.server.bodyOf(env.server.requests.last()).contains("\"email\":\"sam@example.com\""))
        assertEquals(listOf("inv-2", "inv-3"), env.repo.family.value.value!!.invites.map { it.id })
    }

    @Test fun inviteErrorsKeepTheList() = runTest {
        val env = Env()
        env.server.on("GET /v1/family") { ok(json(familyDto())) }
        env.server.on("POST /v1/family/invites") { error(HttpStatusCode.Conflict, "already_member", "kelly@example.com is already in your family") }
        env.repo.refresh()
        val r = env.repo.invite("kelly@example.com")
        assertIs<AppError.AlreadyMember>(assertIs<ApiResult.Err>(r).error)
        assertEquals(2, env.repo.family.value.value!!.invites.size)
    }

    @Test fun cancelInviteIsOptimisticAndRollsBackInPlace() = runTest {
        val env = Env()
        env.server.on("GET /v1/family") { ok(json(familyDto())) }
        env.server.on("DELETE /v1/family/invites/inv-1") { error(HttpStatusCode.InternalServerError, "internal") }
        env.repo.refresh()
        assertIs<ApiResult.Err>(env.repo.cancelInvite("inv-1"))
        assertEquals(listOf("inv-1", "inv-2"), env.repo.family.value.value!!.invites.map { it.id })

        env.server.on("DELETE /v1/family/invites/inv-1") { ok("", HttpStatusCode.NoContent) }
        assertIs<ApiResult.Ok<Unit>>(env.repo.cancelInvite("inv-1"))
        assertEquals(listOf("inv-2"), env.repo.family.value.value!!.invites.map { it.id })
    }

    @Test fun cancelInviteAlreadyGoneStaysGone() = runTest {
        val env = Env()
        env.server.on("GET /v1/family") { ok(json(familyDto())) }
        env.server.on("DELETE /v1/family/invites/inv-1") { error(HttpStatusCode.NotFound, "not_found") }
        env.repo.refresh()
        assertIs<ApiResult.Err>(env.repo.cancelInvite("inv-1"))
        assertEquals(listOf("inv-2"), env.repo.family.value.value!!.invites.map { it.id })
    }

    @Test fun removeMemberRollsBackOnOwnerOnly() = runTest {
        val env = Env()
        env.server.on("GET /v1/family") { ok(json(familyDto())) }
        env.server.on("DELETE /v1/family/members/u-kelly") { error(HttpStatusCode.Forbidden, "owner_only", "Only the family's owner can do this") }
        env.repo.refresh()
        val r = env.repo.removeMember("u-kelly")
        assertIs<AppError.OwnerOnly>(assertIs<ApiResult.Err>(r).error)
        assertEquals(listOf("u-kelly"), env.repo.family.value.value!!.members.map { it.id })
    }

    @Test fun joinWithAMalformedCodeSendsNothing() = runTest {
        val env = Env()
        val r = env.repo.join("ABCD-EF0H")
        assertIs<AppError.InvalidCode>(assertIs<ApiResult.Err>(r).error)
        assertTrue(env.server.requests.isEmpty())
    }

    @Test fun joinSendsTheNormalizedCodeDropsCachesAndReloadsMe() = runTest {
        val env = Env()
        val labels = LabelsRepositoryImpl(env.api, env.coordinator)
        env.server.on("GET /v1/labels") { ok(json(listOf(LabelDto("l-1", "Kids")))) }
        env.server.on("POST /v1/family/join") { ok(json(familyDto("member"))) }
        env.server.on("GET /v1/me") { ok(json(MeResponse("u-kelly", "kelly@example.com", "Kelly", "dev-1234", "member", "Matt"))) }
        labels.refresh()
        assertEquals(1, labels.labels.value.value?.size)

        val f = assertIs<ApiResult.Ok<com.qualityspend.shared.model.Family>>(env.repo.join(" k7mp 2qxr ")).value
        assertTrue(env.server.bodyOf(env.server.requests.first { it.url.encodedPath == "/v1/family/join" }).contains("\"code\":\"K7MP2QXR\""))
        assertEquals(FamilyRole.Member, f.role)
        assertEquals(Loadable(), labels.labels.value) // the old owner's data is gone
        assertEquals(f, env.repo.family.value.value)
        assertEquals("Matt", env.session.me.value.value?.familyOwnerName)
    }

    @Test fun aLoadStillInFlightWhenAJoinClearsTheCachesDoesNotWriteOldDataBack() = runTest {
        val env = Env()
        val labels = LabelsRepositoryImpl(env.api, env.coordinator)
        val release = CompletableDeferred<Unit>()
        env.server.on("GET /v1/labels") { release.await(); ok(json(listOf(LabelDto("l-1", "Old owner's label")))) }
        env.server.on("POST /v1/family/join") { ok(json(familyDto("member"))) }
        env.server.on("GET /v1/me") { ok(json(MeResponse("u-kelly", "kelly@example.com", "Kelly", "dev-1234", "member", "Matt"))) }

        val inFlight = async { labels.refresh() }
        yield()
        assertTrue(labels.labels.value.loading)
        env.repo.join("K7MP2QXR")
        release.complete(Unit)
        inFlight.await()

        assertEquals(Loadable(), labels.labels.value) // still cleared, not the old owner's labels
    }

    @Test fun joinWithFailingMeStaysOkAndGrantsNoOwnerControls() = runTest {
        val env = Env()
        env.server.on("POST /v1/family/join") { ok(json(familyDto("member"))) }
        env.server.on("GET /v1/me") { error(HttpStatusCode.InternalServerError, "internal") }

        assertIs<ApiResult.Ok<com.qualityspend.shared.model.Family>>(env.repo.join("K7MP-2QXR"))
        assertEquals(2, env.server.requests.count { it.url.encodedPath == "/v1/me" }) // retried once
        val me = env.session.me.value
        assertNull(me.value)
        assertIs<AppError.Server>(me.error)
        assertEquals(FamilyCapabilities.None, FamilyCapabilities.of(me.value))
        assertFalse(FamilyCapabilities.None.let { it.canManageBanks || it.canEditAccountSettings || it.canManageFamily || it.canJoinFamily || it.canLeaveFamily })
    }

    @Test fun joinRetriesMeOnceAndRecovers() = runTest {
        val env = Env()
        var calls = 0
        env.server.on("POST /v1/family/join") { ok(json(familyDto("member"))) }
        env.server.on("GET /v1/me") {
            if (calls++ == 0) error(HttpStatusCode.InternalServerError, "internal")
            else ok(json(MeResponse("u-kelly", "kelly@example.com", "Kelly", "dev-1234", "member", "Matt")))
        }
        assertIs<ApiResult.Ok<com.qualityspend.shared.model.Family>>(env.repo.join("K7MP-2QXR"))
        assertEquals(FamilyRole.Member, env.session.me.value.value?.role)
        assertEquals(FamilyRole.Member.capabilities, FamilyCapabilities.of(env.session.me.value.value))
    }

    @Test fun joinHasBanksKeepsEverything() = runTest {
        val env = Env()
        env.server.on("GET /v1/family") { ok(json(familyDto())) }
        env.server.on("POST /v1/family/join") { error(HttpStatusCode.Conflict, "has_banks", "Remove your linked banks before joining a family.") }
        env.repo.refresh()
        val r = env.repo.join("K7MP-2QXR")
        assertIs<AppError.HasBanks>(assertIs<ApiResult.Err>(r).error)
        assertEquals(FamilyRole.Owner, env.repo.family.value.value?.role)
    }

    @Test fun leaveDropsCachesAndReloadsMe() = runTest {
        val env = Env()
        env.server.on("GET /v1/family") { ok(json(familyDto("member"))) }
        env.server.on("POST /v1/family/leave") { ok("", HttpStatusCode.NoContent) }
        env.server.on("GET /v1/me") { ok(json(MeResponse("u-kelly", "kelly@example.com", "Kelly", "dev-1234"))) }
        env.repo.refresh()
        assertIs<ApiResult.Ok<Unit>>(env.repo.leave())
        assertNull(env.repo.family.value.value)
        assertEquals(FamilyRole.Owner, env.session.me.value.value?.role)
    }

    // ---------- Fake ----------

    @Test fun fakeFamilyDefaultsToMattAsOwner() = runTest {
        val b = FakeBackend()
        assertEquals(FamilyRole.Owner, b.family.family.value.value?.role)
        assertEquals("Expires in 6 days", FamilyDisplay.expiryText(b.family.family.value.value!!.invites.single().expiresAt, b.data.now))
        val created = assertIs<ApiResult.Ok<com.qualityspend.shared.model.CreatedInvite>>(b.family.invite("Pat@Example.com")).value
        assertEquals("K7MP-2QXR", InviteCodes.format(created.code))
        assertEquals(2, b.family.family.value.value!!.invites.size)
        assertIs<AppError.HasBanks>(assertIs<ApiResult.Err>(FakeBackend().apply { setFamily(data.soloFamily) }.family.join("K7MP2QXR")).error)
    }

    @Test fun fakeMemberViewFollowsSetFamily() = runTest {
        val b = FakeBackend()
        b.setFamily(b.data.memberFamily)
        val me = b.session.me.value.value!!
        assertEquals(FamilyRole.Member, me.role)
        assertEquals("Matt", me.familyOwnerName)
        assertIs<AppError.OwnerOnly>(assertIs<ApiResult.Err>(b.family.invite("sam@example.com")).error)
        b.failNext = AppError.Offline
        assertIs<AppError.Offline>(assertIs<ApiResult.Err>(b.family.leave()).error)
        assertIs<ApiResult.Ok<Unit>>(b.family.leave())
        assertEquals(FamilyRole.Owner, b.session.me.value.value!!.role)
    }
}
