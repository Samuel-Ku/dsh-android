package com.dshandroid.app.ui.chat

import androidx.compose.ui.res.stringResource
import com.dshandroid.app.R

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Card
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlin.math.roundToInt

/** UI-ready todo row. The caller maps its data-layer todo model onto this. */
data class TodoItemUi(
    val text: String,
    val done: Boolean,
)

/**
 * Compact session cards shown above/inside the chat surface: the active goal,
 * the todo list, a tappable plan summary, and context-window pressure.
 *
 * Renders nothing at all when there is nothing to show (no goal text/phase, no
 * todos, no plan title/steps, and no positive [contextPressure]), so it is safe
 * to place unconditionally in a chat column.
 *
 * [contextPressure] is a fraction in `0.0..1.0` (values outside are clamped);
 * `null` or `0.0` hides the pressure card. The bar/label turn amber at >= 70%
 * and red (theme error color) at >= 90%.
 *
 * [onOpenPlan] fires when the plan card is tapped; the caller typically
 * presents [PlanReviewSheet] in response. [onOpenContext] (ticket #18) fires
 * when the context card is tapped; null leaves the context card inert.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun GoalPlanCards(
    goalText: String?,
    goalPhase: String?,
    todos: List<TodoItemUi>,
    planTitle: String?,
    planSteps: List<String>,
    contextPressure: Double?,
    onOpenPlan: () -> Unit,
    onOpenContext: (() -> Unit)? = null,
    modifier: Modifier = Modifier,
    onGoalAction: ((String) -> Unit)? = null,
) {
    val hasGoal = !goalText.isNullOrBlank() || !goalPhase.isNullOrBlank()
    val hasPlan = !planTitle.isNullOrBlank() || planSteps.isNotEmpty()
    val pressure = contextPressure?.takeIf { it > 0.0 }

    if (!hasGoal && todos.isEmpty() && !hasPlan && pressure == null) return

    Column(
        modifier = modifier,
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        if (hasGoal) {
            GoalCard(goalText = goalText, goalPhase = goalPhase, onGoalAction = onGoalAction)
        }
        if (todos.isNotEmpty()) {
            TodosCard(todos = todos)
        }
        if (hasPlan) {
            PlanSummaryCard(
                title = planTitle?.takeIf { it.isNotBlank() },
                stepCount = planSteps.size,
                onOpenPlan = onOpenPlan,
            )
        }
        pressure?.let { ContextPressureCard(pressure = it, onOpenContext = onOpenContext) }
    }
}

@Composable
private fun GoalCard(goalText: String?, goalPhase: String?, onGoalAction: ((String) -> Unit)? = null) {
    Card(modifier = Modifier.fillMaxWidth()) {
        Column(
            modifier = Modifier.padding(12.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(text = stringResource(R.string.i18n_goal),
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.primary,
                    fontWeight = FontWeight.SemiBold,
                )
                Spacer(modifier = Modifier.weight(1f))
                goalPhase?.takeIf { it.isNotBlank() }?.let { PhaseChip(phase = it) }
            }
            goalText?.takeIf { it.isNotBlank() }?.let { text ->
                Text(text = text, style = MaterialTheme.typography.bodyMedium)
            }
            if (onGoalAction != null && goalPhase != null) {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    if (goalPhase.equals("active", ignoreCase = true)) {
                        TextButton(onClick = { onGoalAction("pause") }) { Text(stringResource(R.string.i18n_pause)) }
                    } else if (goalPhase.equals("paused", ignoreCase = true)) {
                        TextButton(onClick = { onGoalAction("resume") }) { Text(stringResource(R.string.i18n_resume)) }
                    }
                    if (!goalPhase.equals("complete", ignoreCase = true) && !goalPhase.equals("completed", ignoreCase = true)) {
                        TextButton(onClick = { onGoalAction("complete") }) { Text(stringResource(R.string.i18n_complete)) }
                    }
                }
            }
        }
    }
}

@Composable
private fun PhaseChip(phase: String) {
    val colors = MaterialTheme.colorScheme
    val (container, content) = when (phase.lowercase()) {
        "active" -> colors.primaryContainer to colors.onPrimaryContainer
        "paused" -> colors.tertiaryContainer to colors.onTertiaryContainer
        "blocked" -> colors.errorContainer to colors.onErrorContainer
        "complete", "completed" -> colors.secondaryContainer to colors.onSecondaryContainer
        else -> colors.surfaceVariant to colors.onSurfaceVariant
    }
    Box(
        modifier = Modifier
            .background(container, CircleShape)
            .padding(horizontal = 8.dp, vertical = 2.dp),
    ) {
        Text(
            text = phase.replaceFirstChar { it.uppercase() },
            style = MaterialTheme.typography.labelSmall,
            color = content,
            fontWeight = FontWeight.Medium,
            maxLines = 1,
        )
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun TodosCard(todos: List<TodoItemUi>) {
    var expanded by remember { mutableStateOf(false) }
    val doneCount = remember(todos) { todos.count { it.done } }
    val expandedText = stringResource(R.string.i18n_expanded)
    val collapsedText = stringResource(R.string.i18n_collapsed)

    Card(modifier = Modifier.fillMaxWidth()) {
        Column(modifier = Modifier.padding(vertical = 4.dp)) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable(role = Role.Button) { expanded = !expanded }
                    .semantics {
                        stateDescription = if (expanded) expandedText else collapsedText
                    }
                    .padding(horizontal = 12.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(text = stringResource(R.string.i18n_tasks),
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.SemiBold,
                )
                Spacer(modifier = Modifier.width(8.dp))
                Text(
                    text = "$doneCount/${todos.size}",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Spacer(modifier = Modifier.weight(1f))
                Text(
                    text = if (expanded) "▾" else "▸",
                    style = MaterialTheme.typography.bodyLarge,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            AnimatedVisibility(
                visible = expanded,
                enter = expandVertically() + fadeIn(),
                exit = shrinkVertically() + fadeOut(),
            ) {
                Column(
                    modifier = Modifier.padding(
                        start = 12.dp,
                        end = 12.dp,
                        bottom = 8.dp,
                    ),
                    verticalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    todos.forEach { todo -> TodoRow(todo = todo) }
                }
            }
        }
    }
}

@Composable
private fun TodoRow(todo: TodoItemUi) {
    val colors = MaterialTheme.colorScheme
    Row(verticalAlignment = Alignment.CenterVertically) {
        Box(
            modifier = if (todo.done) {
                Modifier
                    .size(20.dp)
                    .background(colors.primary, CircleShape)
            } else {
                Modifier
                    .size(20.dp)
                    .border(1.dp, colors.outlineVariant, CircleShape)
            },
            contentAlignment = Alignment.Center,
        ) {
            if (todo.done) {
                Text(
                    text = "✓",
                    color = colors.onPrimary,
                    fontSize = 12.sp,
                    lineHeight = 12.sp,
                    fontWeight = FontWeight.Bold,
                )
            }
        }
        Spacer(modifier = Modifier.width(8.dp))
        Text(
            text = todo.text,
            style = MaterialTheme.typography.bodyMedium,
            color = if (todo.done) colors.onSurfaceVariant else colors.onSurface,
            textDecoration = if (todo.done) TextDecoration.LineThrough else TextDecoration.None,
        )
    }
}

@Composable
private fun PlanSummaryCard(
    title: String?,
    stepCount: Int,
    onOpenPlan: () -> Unit,
) {
    Card(
        onClick = onOpenPlan,
        modifier = Modifier.fillMaxWidth(),
    ) {
        Row(
            modifier = Modifier.padding(12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = title ?: stringResource(R.string.i18n_plan_word),
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                if (stepCount > 0) {
                    Text(
                        text = if (stepCount == 1) stringResource(R.string.i18n_one_step) else stringResource(R.string.i18n_steps_count, stepCount),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
            Spacer(modifier = Modifier.width(8.dp))
            Text(
                text = "›",
                style = MaterialTheme.typography.titleLarge,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

private val PressureAmber = Color(0xFFFB8C00)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun ContextPressureCard(pressure: Double, onOpenContext: (() -> Unit)? = null) {
    val fraction = remember(pressure) { pressure.toFloat().coerceIn(0f, 1f) }
    val percent = remember(pressure) { (pressure.coerceIn(0.0, 1.0) * 100).roundToInt() }
    val barColor = when {
        fraction >= 0.9f -> MaterialTheme.colorScheme.error
        fraction >= 0.7f -> PressureAmber
        else -> MaterialTheme.colorScheme.primary
    }

    Card(
        modifier = Modifier.fillMaxWidth().then(
            if (onOpenContext != null) Modifier.clickable(role = Role.Button) { onOpenContext() } else Modifier,
        ),
    ) {
        Column(
            modifier = Modifier.padding(12.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(text = stringResource(R.string.i18n_context),
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.SemiBold,
                )
                Spacer(modifier = Modifier.weight(1f))
                Text(
                    text = "$percent%",
                    style = MaterialTheme.typography.bodySmall,
                    color = barColor,
                    fontWeight = FontWeight.SemiBold,
                )
            }
            LinearProgressIndicator(
                progress = { fraction },
                color = barColor,
                trackColor = MaterialTheme.colorScheme.surfaceVariant,
                modifier = Modifier
                    .fillMaxWidth()
                    .height(6.dp),
            )
        }
    }
}

/**
 * Full plan text in a modal bottom sheet. [bodyText] is shown verbatim in a
 * vertically scrollable area; swipe-down, the ✕ button, and [onDismiss]
 * wiring (back press included by the sheet) all close it via [onDismiss].
 * A null/blank [title] falls back to "Plan".
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun PlanReviewSheet(
    title: String?,
    bodyText: String,
    onDismiss: () -> Unit,
) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .navigationBarsPadding()
                .padding(horizontal = 24.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = title?.takeIf { it.isNotBlank() } ?: stringResource(R.string.i18n_plan_word),
                    style = MaterialTheme.typography.titleLarge,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f),
                )
                IconButton(onClick = onDismiss) {
                    Text(
                        text = "✕",
                        style = MaterialTheme.typography.bodyLarge,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
            val noPlanContentText = stringResource(R.string.i18n_no_plan_content)
            Text(
                text = bodyText.ifBlank { noPlanContentText },
                style = MaterialTheme.typography.bodyMedium,
                color = if (bodyText.isBlank()) {
                    MaterialTheme.colorScheme.onSurfaceVariant
                } else {
                    MaterialTheme.colorScheme.onSurface
                },
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(max = 560.dp)
                    .verticalScroll(rememberScrollState())
                    .padding(vertical = 12.dp),
            )
            TextButton(
                onClick = onDismiss,
                modifier = Modifier
                    .align(Alignment.End)
                    .padding(bottom = 8.dp),
            ) {
                Text(text = stringResource(R.string.common_close))
            }
        }
    }
}

@Preview(showBackground = true)
@Composable
private fun GoalPlanCardsPreview() {
    MaterialTheme {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            GoalPlanCards(
                goalText = "Ship the Android goal/todo/plan cards",
                goalPhase = "active",
                todos = listOf(
                    TodoItemUi(text = "Read the desktop reference", done = true),
                    TodoItemUi(text = "Write the Compose cards", done = false),
                    TodoItemUi(text = "Integrate into ChatScreen", done = false),
                ),
                planTitle = "Rollout plan",
                planSteps = listOf("Draft", "Review", "Integrate"),
                contextPressure = 0.72,
                onOpenPlan = {},
            )
        }
    }
}
