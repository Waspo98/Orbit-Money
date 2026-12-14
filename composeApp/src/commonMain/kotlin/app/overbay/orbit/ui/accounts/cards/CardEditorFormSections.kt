package app.overbay.orbit.ui.accounts.cards

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Check
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.overbay.orbit.data.model.HouseholdMember
import app.overbay.orbit.theme.CardArtPalette
import app.overbay.orbit.theme.CardArtPreset
import app.overbay.orbit.theme.OrbitTheme
import app.overbay.orbit.ui.components.OrbitFieldLabel
import app.overbay.orbit.ui.components.OrbitOptionGrid
import app.overbay.orbit.ui.components.OrbitOptionTile
import app.overbay.orbit.ui.components.OrbitSectionCard
import app.overbay.orbit.ui.components.OrbitSegmentedTabRow
import app.overbay.orbit.ui.components.OrbitTextField
import app.overbay.orbit.ui.components.OrbitTextInputDialog
import app.overbay.orbit.util.LocalOrbitHaptics

private val NETWORKS = listOf("Visa", "Mastercard", "Amex", "Discover")

private sealed interface AuthorizedUserOption {
    val label: String
    val isSelected: Boolean
    data class Member(val member: HouseholdMember, override val isSelected: Boolean) : AuthorizedUserOption {
        override val label: String get() = member.name
    }
    data class Custom(val name: String) : AuthorizedUserOption {
        override val label: String get() = "$name \u00D7"
        override val isSelected: Boolean get() = true
    }
}

@Composable
fun CardEditorIdentityTab(
    draft: CardEditorDraft,
    controller: CardEditorController,
    householdMembers: List<HouseholdMember>,
    modifier: Modifier = Modifier
) {
    val haptics = LocalOrbitHaptics.current

    Column(
        modifier = modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        OrbitSectionCard(
            title = "Card Identity",
            subtitle = "Product name, issuing bank & payment network",
            showHeaderDivider = false
        ) {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                OrbitTextField(
                    value = draft.cardName,
                    onValueChange = { controller.updateDraft { d -> d.copy(cardName = it) } },
                    label = { Text("Card Product Name") },
                    placeholder = { Text("e.g. Sapphire Preferred, Freedom Unlimited") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    OrbitTextField(
                        value = draft.issuer,
                        onValueChange = { controller.updateDraft { d -> d.copy(issuer = it) } },
                        label = { Text("Card Issuer") },
                        placeholder = { Text("e.g. Chase, Amex") },
                        singleLine = true,
                        modifier = Modifier.weight(1f)
                    )
                    OrbitTextField(
                        value = draft.accountName,
                        onValueChange = { controller.updateDraft { d -> d.copy(accountName = it) } },
                        label = { Text("Account Label") },
                        placeholder = { Text("Wallet Name") },
                        singleLine = true,
                        modifier = Modifier.weight(1f)
                    )
                }

                Column {
                    OrbitFieldLabel("Payment Network")
                    OrbitSegmentedTabRow(
                        items = NETWORKS,
                        selected = NETWORKS.firstOrNull { it.equals(draft.network, ignoreCase = true) } ?: NETWORKS.first(),
                        onSelect = { net ->
                            controller.updateDraft { it.copy(network = net) }
                        },
                        label = { it }
                    )
                }
            }
        }

        OrbitSectionCard(
            title = "Cardholders",
            subtitle = "Primary account owner & authorized users",
            showHeaderDivider = false
        ) {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Column {
                    OrbitFieldLabel("Primary Cardholder")
                    val selectedMember = householdMembers.firstOrNull { m ->
                        draft.cardholderMemberId == m.id || draft.cardholder.equals(m.name, ignoreCase = true)
                    }
                    val isCustomSelected = draft.cardholderMemberId == null &&
                        !draft.cardholder.isNullOrBlank() &&
                        householdMembers.none { it.name.equals(draft.cardholder, ignoreCase = true) }
                    val customLabel = draft.cardholder?.takeIf { h ->
                        householdMembers.none { it.name.equals(h, ignoreCase = true) }
                    } ?: "Other\u2026"

                    OrbitOptionGrid(
                        items = householdMembers,
                        selected = selectedMember,
                        onSelect = { m ->
                            if (selectedMember?.id == m.id) controller.selectPrimaryCardholder(null, null)
                            else controller.selectPrimaryCardholder(m.id, m.name)
                        },
                        label = { it.name },
                        columns = 2,
                        trailingTile = { tileModifier ->
                            OrbitOptionTile(
                                label = customLabel,
                                selected = isCustomSelected,
                                onClick = { controller.updateDraft { it.copy(showCustomHolderDialog = true) } },
                                modifier = tileModifier
                            )
                        }
                    )
                }

                Column {
                    OrbitFieldLabel("Authorized Users")
                    val auOptions = buildList<AuthorizedUserOption> {
                        householdMembers
                            .filter { m -> m.id != draft.cardholderMemberId && !m.name.equals(draft.cardholder, ignoreCase = true) }
                            .forEach { m ->
                                val isAu = draft.authorizedUserMemberIds.contains(m.id) ||
                                    draft.authorizedUsers.any { it.equals(m.name, ignoreCase = true) }
                                add(AuthorizedUserOption.Member(m, isAu))
                            }
                        draft.authorizedUsers
                            .filter { custom -> householdMembers.none { it.name.equals(custom, ignoreCase = true) } }
                            .forEach { customName ->
                                add(AuthorizedUserOption.Custom(customName))
                            }
                    }

                    OrbitOptionGrid(
                        items = auOptions,
                        isSelected = { it.isSelected },
                        onSelect = { option ->
                            when (option) {
                                is AuthorizedUserOption.Member ->
                                    controller.toggleAuthorizedMember(option.member.id, option.member.name)
                                is AuthorizedUserOption.Custom ->
                                    controller.removeCustomAuthorizedUser(option.name)
                            }
                        },
                        label = { it.label },
                        columns = 2,
                        trailingTile = { tileModifier ->
                            OrbitOptionTile(
                                label = "Add Person",
                                selected = false,
                                leadingIcon = Icons.Default.Add,
                                showCheck = false,
                                onClick = { controller.updateDraft { it.copy(showCustomAuDialog = true) } },
                                modifier = tileModifier
                            )
                        }
                    )
                }
            }
        }

        // CRITICAL D4: Preset Card Art Swatches ONLY (NO artworkUrl text field)
        OrbitSectionCard(
            title = "Wallet Finish & Color",
            subtitle = if (!draft.artworkUrl.isNullOrBlank()) {
                "Official catalog card art active · choose backdrop accent"
            } else {
                "Select a physical card finish for your wallet"
            },
            showHeaderDivider = false
        ) {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                CardArtPalette.ALL.chunked(3).forEach { rowPresets ->
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        rowPresets.forEach { preset ->
                            val selected = draft.artKey == preset.key
                            CardArtSwatchTile(
                                preset = preset,
                                selected = selected,
                                onClick = {
                                    haptics.tick()
                                    controller.updateDraft { d ->
                                        d.copy(
                                            artKey = if (selected) null else preset.key,
                                            network = if (d.network.isBlank()) preset.defaultNetwork else d.network
                                        )
                                    }
                                },
                                modifier = Modifier.weight(1f)
                            )
                        }
                    }
                }
            }
        }
    }

    if (draft.showCustomHolderDialog) {
        OrbitTextInputDialog(
            title = "Cardholder Name",
            initialValue = draft.cardholder.orEmpty(),
            onConfirm = { name ->
                controller.updateDraft { it.copy(showCustomHolderDialog = false) }
                controller.selectPrimaryCardholder(null, name)
            },
            onDismiss = { controller.updateDraft { it.copy(showCustomHolderDialog = false) } }
        )
    }

    if (draft.showCustomAuDialog) {
        OrbitTextInputDialog(
            title = "Add Authorized User",
            initialValue = "",
            onConfirm = { name ->
                controller.updateDraft { it.copy(showCustomAuDialog = false) }
                controller.addCustomAuthorizedUser(name)
            },
            onDismiss = { controller.updateDraft { it.copy(showCustomAuDialog = false) } }
        )
    }
}

@Composable
private fun CardArtSwatchTile(
    preset: CardArtPreset,
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val borderColor = if (selected) MaterialTheme.colorScheme.primary else OrbitTheme.colors.cardBorder
    val borderWidth = if (selected) 1.75.dp else 1.dp
    val containerBg = if (selected) {
        MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.28f)
    } else {
        MaterialTheme.colorScheme.surfaceContainerLow
    }

    Surface(
        shape = RoundedCornerShape(12.dp),
        color = containerBg,
        border = BorderStroke(borderWidth, borderColor),
        modifier = modifier
            .clip(RoundedCornerShape(12.dp))
            .clickable(onClick = onClick)
    ) {
        Column(
            modifier = Modifier.padding(8.dp),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(28.dp)
                    .clip(RoundedCornerShape(7.dp))
                    .background(Brush.linearGradient(preset.gradientColors))
                    .padding(5.dp)
            ) {
                Box(
                    modifier = Modifier
                        .align(Alignment.CenterStart)
                        .size(width = 10.dp, height = 7.dp)
                        .clip(RoundedCornerShape(2.dp))
                        .background(preset.textColor.copy(alpha = 0.35f))
                )
                if (selected) {
                    Surface(
                        shape = CircleShape,
                        color = MaterialTheme.colorScheme.primary,
                        modifier = Modifier
                            .align(Alignment.CenterEnd)
                            .size(16.dp)
                    ) {
                        Box(contentAlignment = Alignment.Center) {
                            Icon(
                                imageVector = Icons.Default.Check,
                                contentDescription = "Selected",
                                tint = MaterialTheme.colorScheme.onPrimary,
                                modifier = Modifier.size(11.dp)
                            )
                        }
                    }
                }
            }
            Spacer(modifier = Modifier.height(5.dp))
            Text(
                text = preset.label.removePrefix("Sapphire ").let {
                    if (preset == CardArtPalette.SapphireBlue) "Sapphire" else preset.label
                },
                style = MaterialTheme.typography.labelSmall,
                fontSize = 11.sp,
                fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
                color = if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
    }
}
