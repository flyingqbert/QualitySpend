package com.qualityspend.app.feature.family

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.qualityspend.app.R
import com.qualityspend.app.core.family.shareInvite
import com.qualityspend.app.feature.common.MessageEffect
import com.qualityspend.app.ui.designsystem.components.ErrorState
import com.qualityspend.app.ui.designsystem.components.InfoNote
import com.qualityspend.app.ui.designsystem.components.InlineErrorBanner
import com.qualityspend.app.ui.designsystem.components.NavigationRow
import com.qualityspend.app.ui.designsystem.components.QsButtonSize
import com.qualityspend.app.ui.designsystem.components.QsConfirmDialog
import com.qualityspend.app.ui.designsystem.components.QsListCard
import com.qualityspend.app.ui.designsystem.components.QsPrimaryButton
import com.qualityspend.app.ui.designsystem.components.QsSecondaryButton
import com.qualityspend.app.ui.designsystem.components.QsTopBar
import com.qualityspend.app.ui.designsystem.components.RoleChip
import com.qualityspend.app.ui.designsystem.components.SectionHeader
import com.qualityspend.app.ui.designsystem.components.SkeletonCard
import com.qualityspend.app.ui.designsystem.icons.QsIcons
import com.qualityspend.app.ui.designsystem.theme.QsTheme
import com.qualityspend.app.ui.designsystem.theme.QualitySpendTheme
import com.qualityspend.app.ui.designsystem.theme.isLargeFontScale
import com.qualityspend.shared.core.Loadable
import com.qualityspend.shared.fake.FakeQualitySpendData
import kotlinx.datetime.TimeZone
import org.koin.compose.viewmodel.koinViewModel

/** Stateful entry point: ViewModel, snackbar, the invite sheet, confirm dialogs and Share. */
@Composable
fun FamilyRoute(
    onBack: () -> Unit,
    /** Join a family: the shell's sheet. */
    onJoin: () -> Unit,
    /** Left the family: back to Overview, which reloads the fresh account. */
    onLeft: () -> Unit,
    vm: FamilyViewModel = koinViewModel(),
) {
    val state by vm.state.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val shareTitle = stringResource(R.string.family_invite_share_title)
    // Before the leave effect: the snackbar has to be on its way before this screen goes.
    MessageEffect(state.message, onShown = { vm.onAction(FamilyAction.MessageShown) })
    LaunchedEffect(state.left) { if (state.left) onLeft() }
    FamilyScreen(state, vm::onAction, onBack, onJoin)

    state.invite?.let { form ->
        InviteSheet(
            form, vm::onAction,
            onShare = { created ->
                context.shareInvite(context.getString(R.string.family_invite_share_text, created.joinUrl, created.code), shareTitle)
            },
        )
    }
    state.confirm?.let { FamilyConfirmDialog(it, vm::onAction) }
}

/** Remove a member / Leave family. Neither is "can't be undone" (they can be invited again), so no danger color. */
@Composable
fun FamilyConfirmDialog(confirm: FamilyConfirm, onAction: (FamilyAction) -> Unit, inline: Boolean = false) {
    when (confirm) {
        is FamilyConfirm.Remove -> QsConfirmDialog(
            title = stringResource(R.string.family_remove_title, confirm.name),
            body = stringResource(R.string.family_remove_body, confirm.name),
            confirmLabel = stringResource(R.string.family_remove),
            onConfirm = { onAction(FamilyAction.Confirm) },
            onDismiss = { onAction(FamilyAction.DismissConfirm) },
            inline = inline,
        )
        is FamilyConfirm.Leave -> QsConfirmDialog(
            title = stringResource(R.string.family_leave_title, confirm.ownerName),
            body = stringResource(R.string.family_leave_body, confirm.ownerName),
            confirmLabel = stringResource(R.string.family_leave_confirm),
            onConfirm = { onAction(FamilyAction.Confirm) },
            onDismiss = { onAction(FamilyAction.DismissConfirm) },
            inline = inline,
        )
    }
}

/** Accounts › Family. Stateless: previews and Paparazzi render this. */
@Composable
fun FamilyScreen(
    state: FamilyUiState,
    onAction: (FamilyAction) -> Unit,
    onBack: () -> Unit,
    onJoin: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Column(modifier.fillMaxSize()) {
        QsTopBar(stringResource(R.string.family_title), onBack = onBack)
        Column(
            Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(start = 16.dp, end = 16.dp, bottom = 24.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            when {
                state.loading -> SkeletonCard()
                state.error != null -> ErrorState(state.error, onRetry = { onAction(FamilyAction.Retry) })
                else -> {
                    state.staleError?.let { InlineErrorBanner(it, onRetry = { onAction(FamilyAction.Retry) }) }
                    SectionHeader(stringResource(R.string.family_people))
                    QsListCard(state.people) { p -> PersonRow(p, onRemove = { onAction(FamilyAction.RequestRemove(p.id)) }) }
                    if (state.invites.isNotEmpty()) {
                        SectionHeader(stringResource(R.string.family_invites), Modifier.padding(top = 4.dp))
                        QsListCard(state.invites) { i -> InviteRow(i, onWithdraw = { onAction(FamilyAction.WithdrawInvite(i.id)) }) }
                    }
                    if (state.canManageFamily) {
                        QsPrimaryButton(
                            stringResource(R.string.family_invite_someone), { onAction(FamilyAction.OpenInvite) }, Modifier.fillMaxWidth(),
                            icon = QsIcons.Plus, size = QsButtonSize.Medium,
                        )
                    }
                    InfoNote(
                        if (state.canManageFamily) stringResource(R.string.family_owner_note) else stringResource(R.string.family_member_note, state.ownerName),
                        QsIcons.People,
                    )
                    if (state.showJoin) {
                        QsListCard(Modifier.padding(top = 12.dp)) {
                            NavigationRow(
                                stringResource(R.string.family_join), onJoin, icon = QsIcons.QrCode,
                                subtitle = stringResource(R.string.family_join_subtitle),
                            )
                        }
                    }
                    if (state.canLeave) {
                        QsListCard(Modifier.padding(top = 12.dp)) {
                            NavigationRow(
                                stringResource(R.string.family_leave), { if (!state.leaving) onAction(FamilyAction.RequestLeave) },
                                icon = QsIcons.SignOut, showChevron = false,
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun PersonRow(p: FamilyPersonRow, onRemove: () -> Unit) {
    val c = QsTheme.colors
    val stacked = isLargeFontScale()
    val details = @Composable { m: Modifier ->
        Row(m, horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
            Icon(QsIcons.Person, contentDescription = null, tint = c.muted, modifier = Modifier.size(20.dp))
            Column(Modifier.weight(1f).semantics(mergeDescendants = true) {}, verticalArrangement = Arrangement.spacedBy(2.dp)) {
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(4.dp), itemVerticalAlignment = Alignment.CenterVertically) {
                    Text(p.name, style = QsTheme.type.bodyMedium, color = c.ink)
                    if (p.isYou) RoleChip(stringResource(R.string.family_you))
                    if (p.isOwner) RoleChip(stringResource(R.string.family_owner))
                }
                p.email?.let { Text(it, style = QsTheme.type.caption, color = c.muted) }
                p.joined?.let { Text(stringResource(R.string.family_joined, it), style = QsTheme.type.caption, color = c.muted) }
            }
        }
    }
    val remove = @Composable { m: Modifier ->
        QsSecondaryButton(
            stringResource(R.string.family_remove), onRemove, m, size = QsButtonSize.Small,
            accessibilityLabel = stringResource(R.string.family_remove_a11y, p.name),
        )
    }
    val padding = Modifier.fillMaxWidth().heightIn(min = 56.dp).padding(start = 16.dp, end = 12.dp, top = 10.dp, bottom = 10.dp)
    if (p.canRemove && stacked) {
        Column(padding, verticalArrangement = Arrangement.spacedBy(8.dp)) {
            details(Modifier.fillMaxWidth())
            remove(Modifier.padding(start = 32.dp))
        }
    } else {
        Row(padding, verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            details(Modifier.weight(1f))
            if (p.canRemove) remove(Modifier)
        }
    }
}

@Composable
private fun InviteRow(i: FamilyInviteRow, onWithdraw: () -> Unit) {
    val c = QsTheme.colors
    val stacked = isLargeFontScale()
    val details = @Composable { m: Modifier ->
        Row(m, horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
            Icon(QsIcons.Mail, contentDescription = null, tint = c.muted, modifier = Modifier.size(20.dp))
            Column(Modifier.weight(1f).semantics(mergeDescendants = true) {}, verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(i.email, style = QsTheme.type.bodyMedium, color = c.ink)
                Text(i.expiry, style = QsTheme.type.caption, color = c.muted)
            }
        }
    }
    val withdraw = @Composable { m: Modifier ->
        QsSecondaryButton(
            stringResource(R.string.family_withdraw), onWithdraw, m, size = QsButtonSize.Small,
            accessibilityLabel = stringResource(R.string.family_withdraw_a11y, i.email),
        )
    }
    val padding = Modifier.fillMaxWidth().heightIn(min = 56.dp).padding(start = 16.dp, end = 12.dp, top = 10.dp, bottom = 10.dp)
    if (stacked) {
        Column(padding, verticalArrangement = Arrangement.spacedBy(8.dp)) {
            details(Modifier.fillMaxWidth())
            withdraw(Modifier.padding(start = 32.dp))
        }
    } else {
        Row(padding, verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            details(Modifier.weight(1f))
            withdraw(Modifier)
        }
    }
}

/** Preview state from the shared fake data (Matt's view by default; [FakeQualitySpendData.memberFamily] is Kelly's). */
fun previewFamilyState(
    data: FakeQualitySpendData = FakeQualitySpendData(),
    family: com.qualityspend.shared.model.Family = data.family,
    local: FamilyUiState = FamilyUiState(),
): FamilyUiState = familyUiState(Loadable(family), data.now, TimeZone.of("America/Chicago"), local)

@Preview(showBackground = true, widthDp = 390, heightDp = 844)
@Composable
private fun FamilyPreview() {
    QualitySpendTheme { FamilyScreen(previewFamilyState(), {}, {}, {}) }
}

@Preview(showBackground = true, widthDp = 390, heightDp = 844)
@Composable
private fun FamilyMemberPreview() {
    val data = FakeQualitySpendData()
    QualitySpendTheme(darkTheme = true) { FamilyScreen(previewFamilyState(data, data.memberFamily), {}, {}, {}) }
}
