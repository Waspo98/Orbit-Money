package app.overbay.orbit.ui.household

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import app.overbay.orbit.ui.components.heroScrollHost
import androidx.compose.ui.unit.dp
import app.overbay.orbit.OrbitNavKey
import app.overbay.orbit.domain.MoneyUtils
import app.overbay.orbit.ui.components.CanopyIconButton
import app.overbay.orbit.ui.components.CanopySettingsButton
import app.overbay.orbit.ui.components.CanopySurfacePill
import app.overbay.orbit.ui.components.MorphingPageHero
import app.overbay.orbit.ui.components.OrbitConfirmationDialog
import app.overbay.orbit.ui.components.OrbitFloatingActionButton
import app.overbay.orbit.ui.components.OrbitIcons
import app.overbay.orbit.ui.components.LocalFloatingBottomDockInset
import app.overbay.orbit.ui.components.OrbitMorphingSplitLayout
import app.overbay.orbit.ui.components.rememberHeroScrollState
import app.overbay.orbit.ui.components.rememberOrbitLazyListState
import app.overbay.orbit.ui.household.components.HouseholdIncomeHistoryCard
import app.overbay.orbit.ui.household.components.HouseholdInspectorPane
import app.overbay.orbit.ui.household.components.HouseholdMembersCard
import app.overbay.orbit.ui.household.components.HouseholdPlanningSignalsCard
import app.overbay.orbit.ui.household.dialogs.HouseholdMemberEditorSheet
import app.overbay.orbit.ui.settings.sections.PartnerSharingCard
import app.overbay.orbit.ui.settings.sheets.PartnerInviteSheet
import app.overbay.orbit.util.DevicePosture
import app.overbay.orbit.util.LocalDevicePosture

@Composable
fun HouseholdScreen(
    viewModel: HouseholdViewModel,
    posture: DevicePosture = LocalDevicePosture.current,
    onNavigate: (OrbitNavKey) -> Unit = {},
    modifier: Modifier = Modifier
) {
    val uiState by viewModel.uiState.collectAsState()
    val heroScrollState = rememberHeroScrollState()
    val snackbarHostState = remember { SnackbarHostState() }

    LaunchedEffect(uiState.statusMessage) {
        val msg = uiState.statusMessage ?: return@LaunchedEffect
        snackbarHostState.currentSnackbarData?.dismiss()
        snackbarHostState.showSnackbar(msg)
        viewModel.clearStatusMessage()
    }

    BoxWithConstraints(modifier = modifier.fillMaxSize()) {
        val isTwoPane = maxWidth >= 600.dp || posture.supportsTwoPane
        val isDetailOpen = isTwoPane && (
            uiState.inspectingMember != null ||
                uiState.showMemberEditor
            )

        Scaffold(
            modifier = Modifier.fillMaxSize(),
            snackbarHost = { SnackbarHost(snackbarHostState) },
            contentWindowInsets = WindowInsets(0, 0, 0, 0),
            floatingActionButton = {
                OrbitFloatingActionButton(
                    visible = heroScrollState.isFabVisible,
                    onClick = { viewModel.openMemberEditor(null) },
                    contentDescription = "New Member"
                )
            }
        ) { paddingValues ->
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(paddingValues)
                    .heroScrollHost(heroScrollState)
            ) {
                MorphingPageHero(
                    kicker = "INCOME AND BENEFITS",
                    title = "Household",
                    subtitle = "Manage household members, paychecks, benefits, and tax filing profile.",
                    scrollState = heroScrollState,
                    canopyBar = { _, isCompact, barHeight ->
                        val grossYearly = MoneyUtils.formatCents(uiState.totalHouseholdGrossIncomeCents, showCents = false)
                        CanopySurfacePill(
                            expandedText = "${uiState.members.size} Members · $grossYearly/yr Gross",
                            compactText = "$grossYearly/yr",
                            isCompact = isCompact,
                            leadingIcon = OrbitIcons.Household,
                            modifier = Modifier
                                .weight(1f)
                                .fillMaxHeight()
                        )

                        CanopyIconButton(
                            icon = Icons.Default.Add,
                            contentDescription = "New Member",
                            onClick = { viewModel.openMemberEditor(null) },
                            buttonSize = barHeight
                        )

                        CanopySettingsButton(
                            buttonSize = barHeight,
                            onClick = { onNavigate(OrbitNavKey.Settings()) }
                        )
                    }
                )

                val startPad = if (isTwoPane) 20.dp else 16.dp
                val endPad = if (isTwoPane) 0.dp else 16.dp
                val listState = rememberOrbitLazyListState()

                val masterList: @Composable () -> Unit = {
                    LazyColumn(
                        state = listState,
                        modifier = Modifier.fillMaxSize(),
                        contentPadding = PaddingValues(start = startPad, end = endPad, top = 12.dp, bottom = 16.dp + LocalFloatingBottomDockInset.current),
                        verticalArrangement = Arrangement.spacedBy(16.dp)
                    ) {
                            // 1. Planning Signals & KPI Tiles
                            item {
                                HouseholdPlanningSignalsCard(
                                    members = uiState.members,
                                    includeHsaInSavingsRate = uiState.includeHsaInRetirementRate,
                                    onToggleIncludeHsa = viewModel::setIncludeHsaInRetirementRate
                                )
                            }

                            // 2. Household Members List
                            item {
                                HouseholdMembersCard(
                                    members = uiState.members,
                                    totalGrossIncomeCents = uiState.totalHouseholdGrossIncomeCents,
                                    inspectingMemberId = if (isTwoPane) uiState.inspectingMemberId else null,
                                    onInspectMember = if (isTwoPane) {
                                        { member -> viewModel.selectMemberForInspect(member.id) }
                                    } else {
                                        null
                                    },
                                    onAddMember = { viewModel.openMemberEditor(null) },
                                    onEditMember = { viewModel.openMemberEditor(it) },
                                    onDeleteMember = viewModel::requestDeleteMember,
                                    includeHsaInRetirementRate = uiState.includeHsaInRetirementRate
                                )
                            }

                            // 3. Compensation & Raise Milestones History
                            item {
                                HouseholdIncomeHistoryCard(
                                    incomeRecords = uiState.incomeRecords,
                                    members = uiState.members,
                                    showAddDialog = uiState.showAddIncomeSnapshotDialog,
                                    onShowAddDialogChange = viewModel::setShowAddIncomeSnapshotDialog,
                                    onAddSnapshot = viewModel::addIncomeRecord
                                )
                            }

                            // 4. Household Sharing (Active Members & Pending Invitations)
                            item {
                                PartnerSharingCard(
                                    storageMode = uiState.storageMode,
                                    sharingState = uiState.householdSharing,
                                    isLoading = uiState.isLoadingSharing,
                                    onOpenInviteDialog = viewModel::openInviteDialog,
                                    onUpdateAccess = viewModel::updateShareAccess,
                                    onUpdateUserAccess = viewModel::updateUserAccess,
                                    onRequestRemoveUser = viewModel::requestRemoveUser,
                                    onRequestRevokeShare = viewModel::requestRevokeShare
                                )
                            }
                        }
                }

                if (isTwoPane) {
                    OrbitMorphingSplitLayout(
                        isDetailOpen = isDetailOpen,
                        onDismissDetail = viewModel::dismissInspectorPane,
                        masterWeightWhenOpen = 0.56f,
                        modifier = Modifier.fillMaxSize(),
                        masterContent = masterList,
                        detailContent = {
                            HouseholdInspectorPane(
                                state = uiState,
                                onOpenEditMember = { member -> viewModel.openMemberEditor(member) },
                                onSaveMember = viewModel::saveMember,
                                onCloseEditMember = viewModel::closeMemberEditor,
                                onDeleteMember = viewModel::requestDeleteMember,
                                onDismissPane = viewModel::dismissInspectorPane
                            )
                        }
                    )
                } else {
                    masterList()
                }
            }
        }

        if (uiState.showInviteDialog) {
            PartnerInviteSheet(
                isSending = uiState.isSendingInvite,
                errorMessage = uiState.inviteErrorMessage,
                onSendInvite = viewModel::invitePartner,
                onDismiss = viewModel::closeInviteDialog
            )
        }

        if (!isTwoPane && uiState.showMemberEditor) {
            HouseholdMemberEditorSheet(
                member = uiState.editingMember,
                availableAccounts = uiState.availableAccounts,
                onDismiss = viewModel::closeMemberEditor,
                onSave = viewModel::saveMember
            )
        }

        uiState.memberToDelete?.let { member ->
            OrbitConfirmationDialog(
                title = "Delete household member",
                message = "Delete ${member.name} and their income history?",
                confirmText = "Delete",
                dismissText = "Cancel",
                isDestructive = true,
                onConfirm = viewModel::confirmDeleteMember,
                onDismiss = viewModel::cancelDeleteMember
            )
        }

        uiState.userToRemove?.let { user ->
            val label = user.displayName.ifBlank { user.email ?: user.username ?: "this member" }
            OrbitConfirmationDialog(
                title = "Remove Household Member?",
                message = "Remove $label from this household? They will lose access immediately.",
                confirmText = "Remove",
                dismissText = "Cancel",
                isDestructive = true,
                onConfirm = viewModel::confirmRemoveUser,
                onDismiss = viewModel::cancelRemoveUser
            )
        }

        uiState.shareToRevoke?.let { share ->
            OrbitConfirmationDialog(
                title = "Revoke Invitation?",
                message = "Revoke the pending household invitation for ${share.invitedEmail}?",
                confirmText = "Revoke",
                dismissText = "Cancel",
                isDestructive = true,
                onConfirm = viewModel::confirmRevokeShare,
                onDismiss = viewModel::cancelRevokeShare
            )
        }
    }
}
