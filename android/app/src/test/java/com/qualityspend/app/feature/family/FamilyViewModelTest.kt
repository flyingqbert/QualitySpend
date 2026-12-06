package com.qualityspend.app.feature.family

import com.qualityspend.app.R
import com.qualityspend.app.core.family.FamilyJoinRequests
import com.qualityspend.app.core.family.QrScanOutcome
import com.qualityspend.app.feature.common.UiText
import com.qualityspend.app.feature.common.VmTest
import com.qualityspend.shared.core.AppError
import com.qualityspend.shared.fake.FakeBackend
import com.qualityspend.shared.fake.FakeQualitySpendData
import com.qualityspend.shared.model.FamilyRole
import kotlinx.datetime.TimeZone
import org.junit.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class FamilyViewModelTest : VmTest() {
    private val backend = FakeBackend()
    private fun vm() = FamilyViewModel(backend.family, backend.clock, TimeZone.of("America/Chicago"))

    @Test fun `owner sees people, invites and owner controls`() = runVm {
        val vm = vm(); collect(vm.state)
        val s = vm.state.value
        assertEquals(listOf("Matt", "Kelly"), s.people.map { it.name })
        assertTrue(s.people[0].isOwner && s.people[0].isYou)
        assertEquals("Nov 20", s.people[1].joined)
        assertTrue(s.people[1].canRemove)
        assertEquals(listOf("sam@example.com"), s.invites.map { it.email })
        assertEquals("Expires in 6 days", s.invites.single().expiry)
        assertTrue(s.canManageFamily)
        assertFalse(s.canLeave)
        // Members joined: the server would refuse a join.
        assertFalse(s.showJoin)
    }

    @Test fun `member sees the owner and Leave, no owner controls`() = runVm {
        backend.setFamily(backend.data.memberFamily)
        val vm = vm(); collect(vm.state)
        val s = vm.state.value
        assertFalse(s.canManageFamily)
        assertTrue(s.canLeave)
        assertTrue(s.people.none { it.canRemove })
        assertEquals("Matt", s.ownerName)
        assertTrue(s.invites.isEmpty())
    }

    @Test fun `solo owner may join a family`() = runVm {
        backend.setFamily(backend.data.soloFamily)
        val vm = vm(); collect(vm.state)
        assertTrue(vm.state.value.showJoin)
    }

    @Test fun `invite shows the code once and lists the invite`() = runVm {
        val vm = vm(); collect(vm.state)
        vm.onAction(FamilyAction.OpenInvite)
        vm.onAction(FamilyAction.CreateInvite)
        assertEquals(UiText.res(R.string.family_invite_email_required), vm.state.value.invite?.error)
        vm.onAction(FamilyAction.EditInviteEmail("alex@example.com"))
        vm.onAction(FamilyAction.CreateInvite)
        val created = assertNotNull(vm.state.value.invite?.created)
        assertEquals("K7MP-2QXR", created.code)
        assertEquals("https://qualityspend.web.app/join?code=K7MP2QXR", created.joinUrl)
        assertEquals("Expires in 7 days", created.expiry)
        assertTrue(vm.state.value.invites.any { it.email == "alex@example.com" })
        vm.onAction(FamilyAction.CloseInvite)
        assertNull(vm.state.value.invite)
    }

    @Test fun `invite errors stay in the sheet in the server's words`() = runVm {
        val vm = vm(); collect(vm.state)
        vm.onAction(FamilyAction.OpenInvite)
        vm.onAction(FamilyAction.EditInviteEmail("kelly@example.com"))
        vm.onAction(FamilyAction.CreateInvite)
        val form = assertNotNull(vm.state.value.invite)
        assertNull(form.created)
        assertEquals(UiText.Plain("kelly@example.com is already in your family"), form.error)
    }

    @Test fun `remove asks first, then removes`() = runVm {
        val vm = vm(); collect(vm.state)
        vm.onAction(FamilyAction.RequestRemove(FakeQualitySpendData.FAMILY_KELLY))
        assertEquals(FamilyConfirm.Remove(FakeQualitySpendData.FAMILY_KELLY, "Kelly"), vm.state.value.confirm)
        vm.onAction(FamilyAction.Confirm)
        assertNull(vm.state.value.confirm)
        assertEquals(listOf("Matt"), vm.state.value.people.map { it.name })
        assertEquals(UiText.res(R.string.family_removed, "Kelly"), vm.state.value.message?.text)
    }

    @Test fun `a failed remove is rolled back and says why`() = runVm {
        val vm = vm(); collect(vm.state)
        vm.onAction(FamilyAction.RequestRemove(FakeQualitySpendData.FAMILY_KELLY))
        backend.failNext = AppError.Offline
        vm.onAction(FamilyAction.Confirm)
        assertEquals(listOf("Matt", "Kelly"), vm.state.value.people.map { it.name })
        assertEquals(UiText.Plain(AppError.Offline.message), vm.state.value.message?.text)
    }

    @Test fun `withdraw drops the invite`() = runVm {
        val vm = vm(); collect(vm.state)
        vm.onAction(FamilyAction.WithdrawInvite(FakeQualitySpendData.INVITE_SAM))
        assertTrue(vm.state.value.invites.isEmpty())
        assertEquals(UiText.res(R.string.family_withdrawn, "sam@example.com"), vm.state.value.message?.text)
    }

    @Test fun `leave confirms, then reports left`() = runVm {
        backend.setFamily(backend.data.memberFamily)
        val vm = vm(); collect(vm.state)
        vm.onAction(FamilyAction.RequestLeave)
        assertEquals(FamilyConfirm.Leave("Matt"), vm.state.value.confirm)
        vm.onAction(FamilyAction.Confirm)
        assertTrue(vm.state.value.left)
        assertEquals(FamilyRole.Owner, backend.session.me.value.value?.role)
    }

    @Test fun `a failed leave stays in the family and says why`() = runVm {
        backend.setFamily(backend.data.memberFamily)
        val vm = vm(); collect(vm.state)
        vm.onAction(FamilyAction.RequestLeave)
        backend.failNext = AppError.Offline
        vm.onAction(FamilyAction.Confirm)
        val s = vm.state.value
        assertFalse(s.left)
        assertFalse(s.leaving)
        assertEquals(UiText.Plain(AppError.Offline.message), s.message?.text)
        assertTrue(s.canLeave)
    }
}

class JoinFamilyViewModelTest : VmTest() {
    private val backend = FakeBackend()

    @Test fun `typing formats the code and Continue needs all 8`() = runVm {
        val vm = JoinFamilyViewModel(backend.family)
        vm.onAction(JoinFamilyAction.Open(null))
        vm.onAction(JoinFamilyAction.EditCode("k7mp2q"))
        assertEquals("K7MP-2Q", vm.state.value.code)
        assertFalse(vm.state.value.codeComplete)
        vm.onAction(JoinFamilyAction.EditCode("k7mp2qxr"))
        vm.onAction(JoinFamilyAction.Continue)
        assertEquals(JoinStep.Confirm, vm.state.value.step)
    }

    @Test fun `a link prefills the code`() = runVm {
        val vm = JoinFamilyViewModel(backend.family)
        vm.onAction(JoinFamilyAction.Open("K7MP2QXR"))
        assertTrue(vm.state.value.open)
        assertEquals("K7MP-2QXR", vm.state.value.code)
        assertEquals(JoinStep.Enter, vm.state.value.step)
    }

    @Test fun `a scanned invite goes straight to confirm, anything else says why`() = runVm {
        val vm = JoinFamilyViewModel(backend.family)
        vm.onAction(JoinFamilyAction.Open(null))
        vm.onAction(JoinFamilyAction.Scanned(QrScanOutcome.Scanned("https://example.com/menu")))
        assertEquals(UiText.res(R.string.family_join_scan_not_invite), vm.state.value.error)
        vm.onAction(JoinFamilyAction.Scanned(QrScanOutcome.Scanned("https://qualityspend.web.app/join?code=K7MP2QXR")))
        assertEquals(JoinStep.Confirm, vm.state.value.step)
        assertEquals("K7MP-2QXR", vm.state.value.code)
        assertNull(vm.state.value.error)
    }

    @Test fun `a solo owner without banks joins and hears whose family it is`() = runVm {
        backend.setFamily(backend.data.soloFamily)
        backend.data.connections.forEach { backend.connectionsRepo.remove(it.id) }
        val vm = JoinFamilyViewModel(backend.family)
        vm.onAction(JoinFamilyAction.Open("K7MP2QXR"))
        vm.onAction(JoinFamilyAction.Continue)
        vm.onAction(JoinFamilyAction.Join)
        val s = vm.state.value
        assertTrue(s.joined)
        assertFalse(s.open)
        assertFalse(s.joining)
        assertEquals(UiText.res(R.string.family_joined_message, "Alex"), s.message?.text)
        assertEquals(FamilyRole.Member, backend.session.me.value.value?.role)
        vm.onAction(JoinFamilyAction.JoinHandled)
        assertFalse(vm.state.value.joined)
    }

    @Test fun `joining with banks linked says to unlink them`() = runVm {
        backend.setFamily(backend.data.soloFamily)
        val vm = JoinFamilyViewModel(backend.family)
        vm.onAction(JoinFamilyAction.Open("K7MP2QXR"))
        vm.onAction(JoinFamilyAction.Continue)
        vm.onAction(JoinFamilyAction.Join)
        assertEquals(UiText.res(R.string.family_join_has_banks), vm.state.value.error)
        assertFalse(vm.state.value.joining)
        assertFalse(vm.state.value.joined)
    }

    @Test fun `an invalid code goes back to the code field`() = runVm {
        backend.setFamily(backend.data.soloFamily)
        val vm = JoinFamilyViewModel(backend.family)
        vm.onAction(JoinFamilyAction.Open("K7MP2QXR"))
        vm.onAction(JoinFamilyAction.Continue)
        backend.failNext = AppError.InvalidCode()
        vm.onAction(JoinFamilyAction.Join)
        assertEquals(JoinStep.Enter, vm.state.value.step)
        assertEquals(UiText.res(R.string.family_join_invalid), vm.state.value.error)
    }

    @Test fun `a member is told they're already in a family`() = runVm {
        backend.setFamily(backend.data.memberFamily)
        val vm = JoinFamilyViewModel(backend.family)
        vm.onAction(JoinFamilyAction.Open("K7MP2QXR"))
        vm.onAction(JoinFamilyAction.Continue)
        vm.onAction(JoinFamilyAction.Join)
        assertEquals(UiText.res(R.string.family_join_already_member), vm.state.value.error)
    }
}

class FamilyJoinRequestsTest {
    @Test fun `invite links open the sheet prefilled, other links don't`() {
        val r = FamilyJoinRequests()
        assertTrue(r.openLink("https://qualityspend.web.app/join?code=K7MP2QXR"))
        assertEquals("K7MP2QXR", r.pending.value?.code)
        r.consumed()
        assertTrue(r.openLink("https://qualityspend.web.app/join/?code=bad"))
        assertNull(r.pending.value?.code)
        r.consumed()
        assertFalse(r.openLink("https://qualityspend.firebaseapp.com/__/auth/links?oobCode=x"))
        assertFalse(r.openLink("https://qualityspend.web.app/joinus?code=K7MP2QXR"))
        assertNull(r.pending.value)
    }
}
