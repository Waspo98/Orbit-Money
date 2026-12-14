package app.overbay.orbit.ui.household

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import app.overbay.orbit.data.*
import app.overbay.orbit.data.OrbitRepository
import app.overbay.orbit.data.model.HouseholdIncomeRecord
import app.overbay.orbit.data.model.HouseholdMember
import app.overbay.orbit.data.model.HouseholdShare
import app.overbay.orbit.data.model.HouseholdUserAccess
import app.overbay.orbit.data.model.StorageMode
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.plus

class HouseholdViewModel(
    private val repository: OrbitRepository,
    customScope: CoroutineScope? = null
) : ViewModel() {

    private val scope: CoroutineScope = customScope ?: (viewModelScope + Dispatchers.Default)

    private val _uiState = MutableStateFlow(HouseholdUiState())
    val uiState: StateFlow<HouseholdUiState> = _uiState.asStateFlow()

    init {
        scope.launch {
            repository.snapshot.collect { snapshot ->
                val totalIncome = snapshot.members.sumOf { it.grossIncomeAnnualCents }
                _uiState.update { current ->
                    current.copy(
                        householdInfo = snapshot.household,
                        members = snapshot.members,
                        shares = snapshot.shares,
                        incomeRecords = snapshot.incomeRecords,
                        includeHsaInRetirementRate = snapshot.preferences.includeHsaInRetirementRate,
                        totalHouseholdGrossIncomeCents = totalIncome,
                        isLoading = false
                    )
                }
            }
        }
        scope.launch {
            repository.accounts.collect { accounts ->
                _uiState.update { it.copy(availableAccounts = accounts) }
            }
        }
        scope.launch {
            repository.storageMode.collect { mode ->
                _uiState.update { it.copy(storageMode = mode) }
                if (mode == StorageMode.SELF_HOSTED) {
                    loadHouseholdSharing()
                } else {
                    _uiState.update { it.copy(householdSharing = null, isLoadingSharing = false) }
                }
            }
        }
    }

    fun setShowAddIncomeSnapshotDialog(show: Boolean) {
        _uiState.update { it.copy(showAddIncomeSnapshotDialog = show) }
    }

    fun loadHouseholdSharing(showLoading: Boolean = _uiState.value.householdSharing == null) {
        if (showLoading) {
            _uiState.update { it.copy(isLoadingSharing = true) }
        }
        scope.launch {
            val res = repository.fetchHouseholdSharing()
            _uiState.update {
                it.copy(
                    householdSharing = res.getOrNull() ?: it.householdSharing,
                    isLoadingSharing = false
                )
            }
        }
    }

    fun saveMember(member: HouseholdMember, effectiveDate: String? = null) {
        scope.launch {
            repository.saveHouseholdMember(member, effectiveDate)
        }
        closeMemberEditor()
    }

    fun addIncomeRecord(record: HouseholdIncomeRecord) {
        scope.launch {
            repository.addHouseholdIncomeRecord(record)
        }
    }

    fun setIncludeHsaInRetirementRate(include: Boolean) {
        val updated = repository.preferences.value.copy(includeHsaInRetirementRate = include)
        _uiState.update { it.copy(includeHsaInRetirementRate = include) }
        scope.launch {
            repository.updatePreferences(updated)
        }
    }

    fun requestDeleteMember(member: HouseholdMember) {
        _uiState.update { it.copy(memberToDelete = member) }
    }

    fun cancelDeleteMember() {
        _uiState.update { it.copy(memberToDelete = null) }
    }

    fun confirmDeleteMember() {
        val member = _uiState.value.memberToDelete ?: return
        _uiState.update { it.copy(memberToDelete = null) }
        deleteMember(member.id)
    }

    fun deleteMember(id: Long) {
        scope.launch {
            repository.deleteHouseholdMember(id)
        }
        _uiState.update { current ->
            if (current.inspectingMemberId == id) {
                current.copy(inspectingMemberId = null, showMemberEditor = false, editingMember = null)
            } else {
                current
            }
        }
    }

    fun selectMemberForInspect(id: Long?) {
        _uiState.update { current ->
            val nextId = if (current.inspectingMemberId == id) null else id
            current.copy(
                inspectingMemberId = nextId,
                showMemberEditor = if (nextId != null && current.editingMember?.id != nextId) false else current.showMemberEditor,
                showInviteDialog = false
            )
        }
    }

    fun dismissInspectorPane() {
        _uiState.update {
            it.copy(
                inspectingMemberId = null,
                showMemberEditor = false,
                editingMember = null,
                showInviteDialog = false
            )
        }
    }

    fun invitePartner(email: String, role: String = "member", accessLevel: String = "write") {
        if (_uiState.value.isSendingInvite) return
        val trimmedEmail = email.trim()
        _uiState.update { it.copy(isSendingInvite = true, inviteErrorMessage = null) }
        scope.launch {
            val res = repository.inviteHouseholdPartner(email = trimmedEmail, role = role, accessLevel = accessLevel)
            if (res.isSuccess) {
                _uiState.update {
                    it.copy(
                        showInviteDialog = false,
                        isSendingInvite = false,
                        inviteErrorMessage = null,
                        statusMessage = "Invitation sent to $trimmedEmail"
                    )
                }
                if (_uiState.value.storageMode == StorageMode.SELF_HOSTED) {
                    loadHouseholdSharing(showLoading = false)
                }
            } else {
                val err = res.exceptionOrNull()?.message ?: "Unknown error"
                _uiState.update {
                    it.copy(
                        isSendingInvite = false,
                        inviteErrorMessage = "Invite failed: $err"
                    )
                }
            }
        }
    }

    fun updateShareAccess(shareId: Long, accessLevel: String) {
        scope.launch {
            val res = repository.updatePartnerShareAccess(shareId, accessLevel)
            if (res.isSuccess) {
                _uiState.update { it.copy(statusMessage = "Invitation permissions updated") }
                loadHouseholdSharing(showLoading = false)
            } else {
                val err = res.exceptionOrNull()?.message ?: "Unknown error"
                _uiState.update { it.copy(statusMessage = "Failed to update access: $err") }
            }
        }
    }

    fun updateUserAccess(userId: Long, accessLevel: String) {
        scope.launch {
            val res = repository.updateHouseholdMemberUserAccess(userId, accessLevel)
            if (res.isSuccess) {
                _uiState.update { it.copy(statusMessage = "Member permissions updated") }
                loadHouseholdSharing(showLoading = false)
            } else {
                val err = res.exceptionOrNull()?.message ?: "Unknown error"
                _uiState.update { it.copy(statusMessage = "Failed to update permissions: $err") }
            }
        }
    }

    fun requestRemoveUser(user: HouseholdUserAccess) {
        _uiState.update { it.copy(userToRemove = user) }
    }

    fun cancelRemoveUser() {
        _uiState.update { it.copy(userToRemove = null) }
    }

    fun confirmRemoveUser() {
        val user = _uiState.value.userToRemove ?: return
        _uiState.update { it.copy(userToRemove = null) }
        scope.launch {
            val res = repository.removeHouseholdMemberUser(user.id)
            if (res.isSuccess) {
                val label = user.displayName.ifBlank { user.email ?: user.username ?: "Member" }
                _uiState.update { it.copy(statusMessage = "$label removed from household") }
                loadHouseholdSharing(showLoading = false)
            } else {
                val err = res.exceptionOrNull()?.message ?: "Unknown error"
                _uiState.update { it.copy(statusMessage = "Failed to remove member: $err") }
            }
        }
    }

    fun requestRevokeShare(share: HouseholdShare) {
        _uiState.update { it.copy(shareToRevoke = share) }
    }

    fun cancelRevokeShare() {
        _uiState.update { it.copy(shareToRevoke = null) }
    }

    fun confirmRevokeShare() {
        val share = _uiState.value.shareToRevoke ?: return
        _uiState.update { it.copy(shareToRevoke = null) }
        revokeInvite(share.id)
    }

    fun revokeInvite(shareId: Long) {
        _uiState.update { current ->
            current.copy(shares = current.shares.filterNot { it.id == shareId })
        }
        scope.launch {
            val res = repository.revokePartnerShare(shareId)
            if (res.isSuccess) {
                _uiState.update { it.copy(statusMessage = "Invitation revoked") }
                if (_uiState.value.storageMode == StorageMode.SELF_HOSTED) {
                    loadHouseholdSharing(showLoading = false)
                }
            } else {
                val err = res.exceptionOrNull()?.message ?: "Unknown error"
                _uiState.update { it.copy(statusMessage = "Failed to revoke invitation: $err") }
            }
        }
    }

    fun clearStatusMessage() {
        _uiState.update { it.copy(statusMessage = null) }
    }

    fun openInviteDialog() {
        _uiState.update {
            it.copy(
                showInviteDialog = true,
                isSendingInvite = false,
                inviteErrorMessage = null
            )
        }
    }

    fun closeInviteDialog() {
        _uiState.update { it.copy(showInviteDialog = false, isSendingInvite = false, inviteErrorMessage = null) }
    }

    fun openMemberEditor(member: HouseholdMember? = null) {
        _uiState.update {
            it.copy(
                inspectingMemberId = member?.id ?: it.inspectingMemberId,
                showMemberEditor = true,
                editingMember = member,
                showInviteDialog = false
            )
        }
    }

    fun closeMemberEditor() {
        _uiState.update { it.copy(showMemberEditor = false, editingMember = null) }
    }
}
