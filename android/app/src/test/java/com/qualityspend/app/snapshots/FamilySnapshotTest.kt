package com.qualityspend.app.snapshots

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.qualityspend.app.R
import com.qualityspend.app.feature.accounts.AccountsScreen
import com.qualityspend.app.feature.accounts.DeleteAccountForm
import com.qualityspend.app.feature.accounts.DeleteAccountSheet
import com.qualityspend.app.feature.accounts.accountsUiState
import com.qualityspend.app.feature.common.UiText
import com.qualityspend.app.feature.family.FamilyConfirm
import com.qualityspend.app.feature.family.FamilyConfirmDialog
import com.qualityspend.app.feature.family.FamilyScreen
import com.qualityspend.app.feature.family.InviteForm
import com.qualityspend.app.feature.family.InviteSheet
import com.qualityspend.app.feature.family.JoinFamilySheet
import com.qualityspend.app.feature.family.JoinFamilyUiState
import com.qualityspend.app.feature.family.JoinStep
import com.qualityspend.app.feature.family.previewFamilyState
import com.qualityspend.app.feature.family.toModel
import com.qualityspend.app.feature.overview.OverviewScreen
import com.qualityspend.app.feature.overview.previewOverviewState
import com.qualityspend.shared.core.Loadable
import com.qualityspend.shared.display.InviteCodes
import com.qualityspend.shared.fake.FakeQualitySpendData
import com.qualityspend.shared.model.CreatedInvite
import org.junit.Rule
import org.junit.Test
import kotlin.time.Duration.Companion.days

/** Family accounts: the Family screen, invite and join sheets, confirms, and how a member's Accounts/Overview read. */
class FamilySnapshotTest {
    @get:Rule val paparazzi = phonePaparazzi()
    private val data = FakeQualitySpendData()

    /** Matt's view: Kelly joined, Sam's invite pending. */
    @Test fun owner() {
        for (look in Look.entries) paparazzi.snap("family_owner", look) { FamilyScreen(previewFamilyState(data), {}, {}, {}) }
    }

    /** Kelly's view: Matt owns it; Leave family. */
    @Test fun member() {
        for (look in Look.entries) paparazzi.snap("family_member", look) { FamilyScreen(previewFamilyState(data, data.memberFamily), {}, {}, {}) }
    }

    /** Matt alone: Invite someone and Join a family. */
    @Test fun solo() {
        for (look in listOf(Look.Light, Look.LargeFont)) paparazzi.snap("family_solo", look) { FamilyScreen(previewFamilyState(data, data.soloFamily), {}, {}, {}) }
    }

    @Test fun inviteEmail() {
        for (look in Look.entries) paparazzi.snap("family_invite_email", look) {
            SheetFrame { InviteSheet(InviteForm(email = "sam@example.com"), {}, {}, asSheet = false) }
        }
        paparazzi.snap("family_invite_email_error") {
            SheetFrame { InviteSheet(InviteForm(email = "kelly@example.com", error = UiText.Plain("kelly@example.com is already in your family")), {}, {}, asSheet = false) }
        }
    }

    @Test fun inviteReady() {
        val code = FakeQualitySpendData.INVITE_CODE
        val created = CreatedInvite("i", "sam@example.com", code, InviteCodes.JOIN_URL + code, data.now + 7.days).toModel(data.now)
        for (look in Look.entries) paparazzi.snap("family_invite_ready", look) {
            SheetFrame { InviteSheet(InviteForm(email = "sam@example.com", created = created), {}, {}, asSheet = false) }
        }
    }

    @Test fun joinEnter() {
        for (look in Look.entries) paparazzi.snap("family_join_enter", look) {
            SheetFrame { JoinFamilySheet(JoinFamilyUiState(open = true, code = "K7MP-2Q"), {}, {}, asSheet = false) }
        }
        for (look in listOf(Look.Light, Look.LargeFont)) paparazzi.snap("family_join_invalid", look) {
            SheetFrame {
                JoinFamilySheet(JoinFamilyUiState(open = true, code = "K7MP-2QXR", error = UiText.res(R.string.family_join_invalid)), {}, {}, asSheet = false)
            }
        }
    }

    @Test fun joinConfirm() {
        for (look in Look.entries) paparazzi.snap("family_join_confirm", look) {
            SheetFrame { JoinFamilySheet(JoinFamilyUiState(open = true, step = JoinStep.Confirm, code = "K7MP-2QXR"), {}, {}, asSheet = false) }
        }
        for (look in listOf(Look.Light, Look.LargeFont)) paparazzi.snap("family_join_has_banks", look) {
            SheetFrame {
                JoinFamilySheet(
                    JoinFamilyUiState(open = true, step = JoinStep.Confirm, code = "K7MP-2QXR", error = UiText.res(R.string.family_join_has_banks)),
                    {}, {}, asSheet = false,
                )
            }
        }
    }

    @Test fun confirms() {
        for (look in Look.entries) {
            paparazzi.snap("family_remove_confirm", look) { Dialog { FamilyConfirmDialog(FamilyConfirm.Remove("k", "Kelly"), {}, inline = true) } }
            paparazzi.snap("family_leave_confirm", look) { Dialog { FamilyConfirmDialog(FamilyConfirm.Leave("Matt"), {}, inline = true) } }
        }
    }

    /** Delete account: an owner with members (the family's data goes too), and a member. */
    @Test fun deleteAccount() {
        for (look in Look.entries) {
            paparazzi.snap("family_delete_owner", look) { SheetFrame { DeleteAccountSheet(DeleteAccountForm(deletesFamilyData = true), {}, asSheet = false) } }
            paparazzi.snap("family_delete_member", look) { SheetFrame { DeleteAccountSheet(DeleteAccountForm(memberOf = "Matt"), {}, asSheet = false) } }
        }
    }

    /** Kelly on Accounts: no Link, Fix, Manage or account settings; the owner's name says who does them. */
    @Test fun accountsMember() {
        val state = accountsUiState(Loadable(data.connections), Loadable(data.devices), Loadable(data.rules), Loadable(data.categories), data.now, hideBalances = false)
            .copy(canManageBanks = false, canEditAccountSettings = false, isMember = true, familyOwnerName = "Matt", familyPeople = 2)
        for (look in Look.entries) paparazzi.snap("family_accounts_member", look, TallPhone) { AccountsScreen(state, {}, {}, {}) }
    }

    @Test fun accountsMemberNoBank() {
        val state = accountsUiState(Loadable(emptyList()), Loadable(data.devices), Loadable(emptyList()), Loadable(data.categories), data.now, hideBalances = false)
            .copy(canManageBanks = false, canEditAccountSettings = false, isMember = true, familyOwnerName = "Matt")
        for (look in listOf(Look.Light, Look.LargeFont)) paparazzi.snap("family_accounts_member_empty", look) { AccountsScreen(state, {}, {}, {}) }
    }

    /** A new owner with no bank: Link your bank, and "Have an invite code?" for a spouse. */
    @Test fun overviewNoBank() {
        val state = previewOverviewState().copy(connections = emptyList(), canJoinFamily = true)
        for (look in Look.entries) paparazzi.snap("family_overview_no_bank", look) { OverviewScreen(state, {}, {}, {}, {}, {}) }
    }

    /** A member: the owner links banks / reconnects them. */
    @Test fun overviewMember() {
        val empty = previewOverviewState().copy(connections = emptyList(), canManageBanks = false, isMember = true, familyOwnerName = "Matt")
        for (look in listOf(Look.Light, Look.LargeFont)) paparazzi.snap("family_overview_member_empty", look) { OverviewScreen(empty, {}, {}, {}, {}, {}) }
        val reauth = previewOverviewState(FakeQualitySpendData()).copy(canManageBanks = false, isMember = true, familyOwnerName = "Matt")
        for (look in Look.entries) paparazzi.snap("family_overview_member_reauth", look) { OverviewScreen(reauth, {}, {}, {}, {}, {}) }
    }

    @androidx.compose.runtime.Composable
    private fun Dialog(content: @androidx.compose.runtime.Composable () -> Unit) {
        Box(Modifier.fillMaxSize().padding(24.dp), contentAlignment = Alignment.Center) { content() }
    }
}
