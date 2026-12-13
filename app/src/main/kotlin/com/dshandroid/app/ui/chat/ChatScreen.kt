package com.dshandroid.app.ui.chat

import android.graphics.BitmapFactory
import android.util.Base64
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.dshandroid.app.data.ChatEvent
import com.dshandroid.app.data.ContentBlock
import com.dshandroid.app.data.ParsedBlock
import com.dshandroid.app.data.QuestionAnswer
import com.dshandroid.app.data.parseMessage
import com.dshandroid.app.ui.AppUiState
import com.dshandroid.app.ui.AppViewModel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ChatScreen(state: AppUiState, vm: AppViewModel, onBack: () -> Unit) {
    val sessionId = state.currentSessionId ?: return
    var menuOpen by remember { mutableStateOf(false) }
    var renameOpen by remember { mutableStateOf(false) }
    var modelsOpen by remember { mutableStateOf(false) }
    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(state.currentTitle.ifBlank { "Chat" }, maxLines = 1) },
                navigationIcon = { TextButton(onClick = onBack) { Text("‹") } },
                actions = {
                    Box {
                        IconButton(onClick = { menuOpen = true }) { Text("⋮") }
                        DropdownMenu(expanded = menuOpen, onDismissRequest = { menuOpen = false }) {
                            DropdownMenuItem(text = { Text("Rename") }, onClick = { menuOpen = false; renameOpen = true })
                            DropdownMenuItem(text = { Text("Models") }, onClick = { menuOpen = false; vm.loadModels(sessionId); modelsOpen = true })
                            DropdownMenuItem(text = { Text("Cancel turn") }, onClick = { menuOpen = false; vm.cancelTurn(sessionId) })
                        }
                    }
                },
            )
        },
    ) { padding ->
        Column(modifier = Modifier.fillMaxSize().padding(padding)) {
            if (state.chatError != null) {
                Text(state.chatError, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall, modifier = Modifier.padding(horizontal = 12.dp, vertical = 4.dp))
            }
            Box(modifier = Modifier.weight(1f)) {
                if (state.loadingHistory && state.events.isEmpty()) {
                    CircularProgressIndicator(modifier = Modifier.align(Alignment.Center))
                } else {
                    ChatList(state, vm, sessionId)
                }
            }
            // Pending approvals / questions (above composer, from most recent)
            state.pendingApprovals.values.filter { it.sessionId == sessionId }.forEach { approval ->
                ApprovalCard(
                    toolName = approval.toolName ?: "tool",
                    reason = approval.reason,
                    onAllow = { vm.decideApproval(approval.rpcId, sessionId, approval.approvalId, allowed = true) },
                    onReject = { vm.decideApproval(approval.rpcId, sessionId, approval.approvalId, allowed = false) },
                )
            }
            state.pendingQuestions.values.filter { it.sessionId == sessionId }.forEach { q ->
                QuestionCard(q = q, onSubmit = { answers -> vm.answerQuestion(q.rpcId, sessionId, answers) })
            }
            if (state.liveReasoning.isNotEmpty()) {
                Card(modifier = Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 4.dp), colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant)) {
                    Column(modifier = Modifier.padding(10.dp)) {
                        Text("Reasoning", style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.Bold)
                        Text(
                            text = state.liveReasoning.joinToString("") { it.text },
                            style = MaterialTheme.typography.bodySmall.copy(fontFamily = FontFamily.Monospace),
                            modifier = Modifier.padding(top = 4.dp),
                        )
                    }
                }
            }
            Composer(state = state, onSend = { text, attachments -> vm.send(sessionId, text, attachments) }, vm = vm, sessionId = sessionId)
        }
    }

    if (renameOpen) {
        var title by remember { mutableStateOf(state.currentTitle) }
        AlertDialog(
            onDismissRequest = { renameOpen = false },
            title = { Text("Rename session") },
            text = { OutlinedTextField(title, { title = it }, singleLine = true) },
            confirmButton = { TextButton(onClick = { vm.renameSession(sessionId, title.trim()); renameOpen = false }) { Text("Save") } },
            dismissButton = { TextButton(onClick = { renameOpen = false }) { Text("Cancel") } },
        )
    }
    if (modelsOpen) {
        AlertDialog(
            onDismissRequest = { modelsOpen = false },
            title = { Text("Models") },
            text = { Text(state.modelsJson?.toString()?.take(4000) ?: "Loading…") },
            confirmButton = { TextButton(onClick = { modelsOpen = false }) { Text("Close") } },
        )
    }
}

@Composable
private fun ChatList(state: AppUiState, vm: AppViewModel, sessionId: String) {
    val listState = rememberLazyListState()
    val itemCount = state.events.size + if (state.hasMoreHistory) 1 else 0
    LaunchedEffect(state.events.size) {
        if (state.events.isNotEmpty()) listState.animateScrollToItem(itemCount - 1)
    }
    LazyColumn(state = listState, modifier = Modifier.fillMaxSize(), contentPadding = androidx.compose.foundation.layout.PaddingValues(8.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        if (state.hasMoreHistory) {
            item(key = "older", contentType = "older") {
                OutlinedButton(onClick = { vm.loadOlder() }, modifier = Modifier.fillMaxWidth()) { Text("Load older messages") }
            }
        }
        items(state.events, key = { it.seq }, contentType = { it.type }) { event ->
            EventRow(event = event, state = state, vm = vm, sessionId = sessionId)
        }
    }
}

@Composable
private fun EventRow(event: ChatEvent, state: AppUiState, vm: AppViewModel, sessionId: String) {
    when (event.type) {
        "user/message", "assistant/message", "assistant/attempt" -> {
            val parsed = remember(event.seq) { event.parseMessage() } ?: return
            val isUser = parsed.role == "user" || event.type == "user/message"
            Card(
                colors = CardDefaults.cardColors(
                    containerColor = if (isUser) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surfaceVariant,
                ),
                modifier = Modifier.fillMaxWidth(),
            ) {
                Column(modifier = Modifier.padding(10.dp)) {
                    Text(if (isUser) "You" else "DSH", style = MaterialTheme.typography.labelSmall, fontWeight = FontWeight.Bold)
                    parsed.blocks.forEach { block -> BlockView(block, state, vm, sessionId) }
                }
            }
        }
        "tool/call" -> {
            val tc = remember(event.seq) { event.runCatching { parseToolCall(this) }.getOrNull() }
            ToolLine(name = tc?.first ?: "tool", body = tc?.second ?: "", isError = false)
        }
        "tool/result" -> {
            val tr = remember(event.seq) { event.runCatching { parseToolResult(this) }.getOrNull() }
            ToolLine(name = "result", body = tr?.first ?: "", isError = tr?.second ?: false)
        }
        "turn/end" -> {
            val reason = event.data["reason"]?.toString()?.trim('"') ?: ""
            if (reason.contains("error", ignoreCase = true)) {
                Text("Turn ended with error", color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
            }
        }
        "agent/error" -> Text(
            event.data["message"]?.toString()?.trim('"') ?: "Agent error",
            color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall,
        )
        else -> Unit // turn/start, usage, projections, etc. are not chat rows
    }
}

@Composable
private fun BlockView(block: ParsedBlock, state: AppUiState, vm: AppViewModel, sessionId: String) {
    when (block) {
        is ParsedBlock.Text -> MarkdownText(block.text)
        is ParsedBlock.Thinking -> {
            var expanded by remember(block.text.hashCode()) { mutableStateOf(false) }
            Column {
                TextButton(onClick = { expanded = !expanded }) { Text(if (expanded) "▾ Reasoning" else "▸ Reasoning") }
                if (expanded) Text(block.text, style = MaterialTheme.typography.bodySmall.copy(fontFamily = FontFamily.Monospace))
            }
        }
        is ParsedBlock.ImageInline -> Base64Image(block.base64)
        is ParsedBlock.ImageRef -> {
            val b64 = state.attachedImagesBase64[block.ref.attachmentId]
            if (b64 != null) Base64Image(b64)
            else {
                LaunchedEffect(block.ref.attachmentId) { vm.ensureAttachmentImage(sessionId, block.ref) }
                Text("[image: ${block.ref.name ?: "attachment"}]", style = MaterialTheme.typography.bodySmall)
            }
        }
        is ParsedBlock.FileRef -> Text("[file: ${block.name ?: block.ref.name ?: "attachment"}]", style = MaterialTheme.typography.bodySmall)
        is ParsedBlock.ToolCall -> ToolLine(name = block.name, body = block.argumentsJson, isError = false)
        is ParsedBlock.ToolResult -> ToolLine(name = "result", body = block.resultText, isError = block.isError)
    }
}

@Composable
private fun Base64Image(base64: String) {
    val bitmap = remember(base64) {
        try {
            val bytes = Base64.decode(base64, Base64.DEFAULT)
            BitmapFactory.decodeByteArray(bytes, 0, bytes.size)
        } catch (_: Exception) { null }
    }
    if (bitmap != null) {
        Image(bitmap = bitmap.asImageBitmap(), contentDescription = "image", contentScale = ContentScale.FillWidth, modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp))
    } else {
        Text("[image]", style = MaterialTheme.typography.bodySmall)
    }
}

@Composable
private fun ToolLine(name: String, body: String, isError: Boolean) {
    Card(colors = CardDefaults.cardColors(containerColor = if (isError) MaterialTheme.colorScheme.errorContainer else MaterialTheme.colorScheme.surface), modifier = Modifier.fillMaxWidth()) {
        Column(modifier = Modifier.padding(8.dp)) {
            Text(name, style = MaterialTheme.typography.labelSmall, fontWeight = FontWeight.Bold)
            if (body.isNotBlank()) Text(body.take(2000), style = MaterialTheme.typography.bodySmall.copy(fontFamily = FontFamily.Monospace))
        }
    }
}

private fun parseToolCall(event: ChatEvent): Pair<String, String>? {
    val parsed = event.parseMessage() ?: return null
    val tc = parsed.blocks.filterIsInstance<ParsedBlock.ToolCall>().firstOrNull() ?: return null
    return tc.name to tc.argumentsJson
}

private fun parseToolResult(event: ChatEvent): Pair<String, Boolean>? {
    val d = event.data
    val parsed = try { event.parseMessage() } catch (_: Exception) { null }
    val tr = parsed?.blocks?.filterIsInstance<ParsedBlock.ToolResult>()?.firstOrNull()
    if (tr != null) return tr.resultText to tr.isError
    val text = (d["result"] ?: d["output"] ?: d["text"] ?: d["content"])?.toString()?.trim('"') ?: ""
    val isError = d["ok"]?.toString() == "false" || d["isError"]?.toString() == "true"
    return text to isError
}

@Composable
private fun ApprovalCard(toolName: String, reason: String?, onAllow: () -> Unit, onReject: () -> Unit) {
    Card(modifier = Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 4.dp), colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.errorContainer)) {
        Column(modifier = Modifier.padding(10.dp)) {
            Text("Approval: $toolName", fontWeight = FontWeight.Bold)
            if (!reason.isNullOrBlank()) Text(reason, style = MaterialTheme.typography.bodySmall)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.padding(top = 8.dp)) {
                Button(onClick = onAllow) { Text("Allow once") }
                OutlinedButton(onClick = onReject) { Text("Reject") }
            }
        }
    }
}

@Composable
private fun QuestionCard(q: com.dshandroid.app.data.RealtimeFrame.QuestionRequested, onSubmit: (List<QuestionAnswer>) -> Unit) {
    var custom by remember(q.rpcId) { mutableStateOf("") }
    val selections = remember(q.rpcId) { mutableStateOf<Map<String, Set<String>>>(emptyMap()) }
    Card(modifier = Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 4.dp), colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.tertiaryContainer)) {
        Column(modifier = Modifier.padding(10.dp)) {
            Text("Question", fontWeight = FontWeight.Bold)
            q.questions.forEach { question ->
                Text(question.question, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.padding(top = 6.dp))
                val selected = selections.value[question.id] ?: emptySet()
                question.options.forEach { option ->
                    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth().clickable {
                        selections.value = selections.value + (question.id to if (question.multiSelect) {
                            if (option.label in selected) selected - option.label else selected + option.label
                        } else setOf(option.label))
                    }) {
                        if (question.multiSelect) Checkbox(checked = option.label in selected, onCheckedChange = null)
                        else RadioButton(selected = option.label in selected, onClick = null)
                        Column {
                            Text(option.label)
                            option.description?.let { Text(it, style = MaterialTheme.typography.bodySmall) }
                        }
                    }
                }
            }
            OutlinedTextField(value = custom, onValueChange = { custom = it }, label = { Text("Custom answer (optional)") }, modifier = Modifier.fillMaxWidth().padding(top = 6.dp))
            Button(
                onClick = {
                    val answers = q.questions.map { question ->
                        QuestionAnswer(id = question.id, selected = (selections.value[question.id] ?: emptySet()).toList(), custom = custom.trim())
                    }
                    onSubmit(answers)
                },
                modifier = Modifier.padding(top = 8.dp),
            ) { Text("Submit answer") }
        }
    }
}

@Composable
private fun Composer(state: AppUiState, vm: AppViewModel, sessionId: String, onSend: (String, List<ContentBlock>) -> Unit) {
    var text by remember(sessionId) { mutableStateOf("") }
    var attachments by remember(sessionId) { mutableStateOf<List<ContentBlock>>(emptyList()) }
    var preparing by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.GetContent()) { uri ->
        if (uri != null) {
            preparing = true
            scope.launch {
                val prepared = withContext(Dispatchers.IO) { vm.prepareAttachment(uri) }
                preparing = false
                if (prepared != null) attachments = attachments + prepared
            }
        }
    }
    Column(modifier = Modifier.fillMaxWidth().background(MaterialTheme.colorScheme.surface).padding(8.dp)) {
        if (attachments.isNotEmpty()) {
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                attachments.forEachIndexed { idx, att ->
                    val label = when (att) {
                        is ContentBlock.Image -> att.name ?: "image"
                        is ContentBlock.File -> "file"
                        is ContentBlock.Text -> "text"
                    }
                    TextButton(onClick = { attachments = attachments.toMutableList().also { it.removeAt(idx) } }) { Text("$label ✕") }
                }
            }
        }
        Row(verticalAlignment = Alignment.Bottom) {
            IconButton(onClick = { launcher.launch("*/*") }) { Text("＋") }
            OutlinedTextField(
                value = text, onValueChange = { text = it },
                placeholder = { Text("Message DSH…  (/ for commands)") },
                modifier = Modifier.weight(1f), maxLines = 6,
            )
            Button(
                onClick = {
                    val t = text; val a = attachments
                    if (t.isNotBlank() || a.isNotEmpty()) { onSend(t, a); text = ""; attachments = emptyList() }
                },
                enabled = !state.sending && !preparing,
                modifier = Modifier.padding(start = 8.dp),
            ) { Text(if (state.sending) "…" else "Send") }
        }
        if (preparing) Text("Preparing attachment…", style = MaterialTheme.typography.bodySmall)
    }
}
