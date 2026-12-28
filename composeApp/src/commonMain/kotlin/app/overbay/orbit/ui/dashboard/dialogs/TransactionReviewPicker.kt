package app.overbay.orbit.ui.dashboard.dialogs

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items as gridItems
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import app.overbay.orbit.data.model.Category
import app.overbay.orbit.data.model.CategoryEmojiMapper
import app.overbay.orbit.data.model.RuleAction
import app.overbay.orbit.data.model.RuleActionType
import app.overbay.orbit.data.model.RuleCondition
import app.overbay.orbit.data.model.RuleConditionField
import app.overbay.orbit.data.model.RuleOperator
import app.overbay.orbit.data.model.TransactionRule
import app.overbay.orbit.domain.ReviewQueueCandidate
import app.overbay.orbit.theme.OrbitTheme
import app.overbay.orbit.theme.toComposeColor
import app.overbay.orbit.ui.components.OrbitBadge
import app.overbay.orbit.ui.components.OrbitTabletopSplitLayout
import app.overbay.orbit.ui.components.SelectableListRow
import app.overbay.orbit.ui.dashboard.CategorizeReviewState
import app.overbay.orbit.util.LocalDevicePosture
import app.overbay.orbit.util.LocalOrbitHaptics

internal enum class ReviewSheetStage(val headerTitle: String) {
    ALL_DONE("All Caught Up"),
    BATCH_COMPLETE("Stack Complete"),
    CATEGORY_PICKER("Select Category"),
    SWIPE_STAGE("Is this category correct?")
}

internal fun resolveReviewSheetStage(state: CategorizeReviewState): ReviewSheetStage = when {
    state.allDone -> ReviewSheetStage.ALL_DONE
    state.isBatchComplete -> ReviewSheetStage.BATCH_COMPLETE
    state.currentTxn != null && state.isCategoryPickerOpen -> ReviewSheetStage.CATEGORY_PICKER
    else -> ReviewSheetStage.SWIPE_STAGE
}

/**
 * Empty state shown when all transactions are categorized (`allDone`) or when a 10-card stack completes (`batchComplete`).
 */
@Composable
internal fun ReviewEmptyStateContent(
    badgeText: String,
    title: String,
    subtitle: String,
    primaryButtonText: String,
    secondaryButtonText: String,
    onPrimaryClick: () -> Unit,
    onSecondaryClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val haptics = LocalOrbitHaptics.current
    Column(
        modifier = modifier
            .fillMaxWidth()
            .defaultMinSize(minHeight = 360.dp)
            .padding(vertical = 24.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center
    ) {
        Surface(
            shape = RoundedCornerShape(14.dp),
            color = MaterialTheme.colorScheme.primary.copy(alpha = 0.14f),
            modifier = Modifier.size(42.dp)
        ) {
            Box(contentAlignment = Alignment.Center, modifier = Modifier.fillMaxSize()) {
                Text(
                    text = badgeText,
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.ExtraBold,
                    color = MaterialTheme.colorScheme.primary
                )
            }
        }
        Spacer(modifier = Modifier.height(14.dp))
        Text(
            text = title,
            style = MaterialTheme.typography.titleLarge,
            fontWeight = FontWeight.Bold,
            color = MaterialTheme.colorScheme.onSurface,
            textAlign = TextAlign.Center
        )
        Spacer(modifier = Modifier.height(8.dp))
        Text(
            text = subtitle,
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            textAlign = TextAlign.Center
        )
        Spacer(modifier = Modifier.height(20.dp))
        Button(
            onClick = {
                haptics.confirm()
                onPrimaryClick()
            },
            shape = RoundedCornerShape(12.dp),
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(min = 48.dp)
        ) {
            Text(text = primaryButtonText, fontWeight = FontWeight.Bold)
        }
        Spacer(modifier = Modifier.height(10.dp))
        OutlinedButton(
            onClick = {
                haptics.tick()
                onSecondaryClick()
            },
            shape = RoundedCornerShape(12.dp),
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(min = 48.dp)
        ) {
            Text(text = secondaryButtonText, fontWeight = FontWeight.SemiBold)
        }
    }
}

/**
 * Category picker view opened when the user swipes left ("No" / Change) on a review card.
 */
@Composable
internal fun CategoryReviewPickerContent(
    txn: ReviewQueueCandidate,
    categories: List<Category>,
    onChooseCategory: (Long) -> Unit,
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
    isTabletop: Boolean = false
) {
    val haptics = LocalOrbitHaptics.current
    val posture = LocalDevicePosture.current
    val primaryColor = MaterialTheme.colorScheme.primary
    val primaryContainerColor = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.5f)
    val currentCategory = remember(categories, txn.categoryId) {
        categories.find { it.id == txn.categoryId }
    }
    val orderedCategories = remember(categories, txn.suggestedCategoryId) {
        categories.sortedWith(
            compareBy<Category> { it.id != txn.suggestedCategoryId }
                .thenBy { it.name.lowercase() }
        )
    }

    val categoryTile: @Composable (Category) -> Unit = { category ->
        val isCurrent = category.id == txn.categoryId
        val isSuggested = category.id == txn.suggestedCategoryId
        val catColor = category.color.toComposeColor(primaryColor)
        SelectableListRow(
            title = category.name,
            subtitle = if (isSuggested) "Usual category for this merchant" else null,
            isSelected = isCurrent,
            onClick = {
                haptics.tick()
                onChooseCategory(category.id)
            },
            leadingContent = {
                Surface(
                    shape = RoundedCornerShape(14.dp),
                    color = catColor.copy(alpha = 0.18f),
                    modifier = Modifier.size(38.dp)
                ) {
                    Box(contentAlignment = Alignment.Center, modifier = Modifier.fillMaxSize()) {
                        Text(
                            text = CategoryEmojiMapper.resolveEmoji(category.icon) ?: "$",
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.ExtraBold,
                            color = catColor
                        )
                    }
                }
            },
            trailingContent = if (isCurrent) {
                {
                    OrbitBadge(
                        text = "Current",
                        containerColor = primaryContainerColor,
                        contentColor = primaryColor
                    )
                }
            } else null
        )
    }

    if (isTabletop) {
        OrbitTabletopSplitLayout(
            posture = posture,
            modifier = modifier,
            fallbackTopWeight = 0.44f,
            topContent = {
                Box(modifier = Modifier.fillMaxSize().padding(bottom = 8.dp), contentAlignment = Alignment.Center) {
                    ReviewTransactionCardContent(
                        txn = txn,
                        category = currentCategory,
                        cardTone = ""
                    )
                }
            },
            bottomContent = {
                Column(modifier = Modifier.fillMaxSize()) {
                    Row(
                        modifier = Modifier.fillMaxWidth().padding(bottom = 8.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        OutlinedButton(
                            onClick = { haptics.tick(); onBack() },
                            shape = RoundedCornerShape(10.dp)
                        ) { Text("Back", fontWeight = FontWeight.SemiBold) }
                        Text(
                            text = "Pick the right category",
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.Bold,
                            color = MaterialTheme.colorScheme.onSurface
                        )
                    }
                    LazyVerticalGrid(
                        columns = GridCells.Fixed(2),
                        modifier = Modifier.weight(1f).fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        gridItems(orderedCategories, key = { it.id }) { category ->
                            categoryTile(category)
                        }
                    }
                }
            }
        )
        return
    }

    Column(modifier = modifier.fillMaxWidth()) {
        OutlinedButton(
            onClick = {
                haptics.tick()
                onBack()
            },
            shape = RoundedCornerShape(10.dp)
        ) {
            Text("Back", fontWeight = FontWeight.SemiBold)
        }
        Spacer(modifier = Modifier.height(12.dp))
        Text(
            text = txn.merchant,
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        Text(
            text = "Pick the right category",
            style = MaterialTheme.typography.titleMedium,
            fontWeight = FontWeight.Bold,
            color = MaterialTheme.colorScheme.onSurface
        )
        Text(
            text = "Currently ${currentCategory?.name ?: txn.categoryName ?: "Uncategorized"}",
            style = MaterialTheme.typography.bodySmall,
            fontStyle = FontStyle.Italic,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        Spacer(modifier = Modifier.height(12.dp))

        LazyColumn(
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(max = 360.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            items(
                items = orderedCategories,
                key = { it.id },
                contentType = { "review_category" }
            ) { category ->
                categoryTile(category)
            }
        }
    }
}

internal fun makeReviewRuleDraft(
    txn: ReviewQueueCandidate,
    categories: List<Category>
): TransactionRule {
    val categoryId = txn.categoryId ?: txn.suggestedCategoryId ?: categories.firstOrNull()?.id
    val merchantValue = txn.merchant.ifBlank { txn.originalMerchant }
    val defaultName = txn.originalMerchant.ifBlank { merchantValue }.trim()
    return TransactionRule(
        id = 0L,
        name = defaultName,
        priority = 10,
        conditions = listOf(
            RuleCondition(
                field = RuleConditionField.MERCHANT,
                operator = RuleOperator.CONTAINS,
                value = merchantValue
            )
        ),
        actions = if (categoryId != null) {
            listOf(
                RuleAction(
                    type = RuleActionType.CATEGORIZE,
                    value = categoryId.toString(),
                    targetCategoryId = categoryId
                )
            )
        } else {
            listOf(
                RuleAction(
                    type = RuleActionType.RENAME,
                    value = merchantValue,
                    textValue = merchantValue
                )
            )
        },
        enabled = true
    )
}
