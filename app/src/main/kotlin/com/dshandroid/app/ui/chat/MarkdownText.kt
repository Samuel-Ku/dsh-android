package com.dshandroid.app.ui.chat

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import kotlinx.serialization.json.doubleOrNull
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp

/**
 * Lightweight, streaming-safe Markdown for chat bubbles.
 * Handles fenced code blocks, headings, bold/italic and inline code.
 * Deliberately NOT a full CommonMark engine: text is never interpreted as
 * HTML, so there is no markup-injection surface. Unclosed fences (mid-stream)
 * render as a code block that grows — no flicker between parses.
 */
@Composable
fun MarkdownText(text: String, modifier: Modifier = Modifier, color: Color = MaterialTheme.colorScheme.onSurface) {
    Column(modifier = modifier) {
        var rest = text
        var guard = 0
        while (rest.isNotEmpty() && guard++ < 200) {
            val fenceStart = rest.indexOf("```")
            if (fenceStart < 0) {
                Text(inlineMarkdown(expandHeadings(rest)), color = color, style = MaterialTheme.typography.bodyMedium)
                break
            }
            if (fenceStart > 0) {
                Text(inlineMarkdown(expandHeadings(rest.substring(0, fenceStart))), color = color, style = MaterialTheme.typography.bodyMedium)
            }
            val afterFence = rest.substring(fenceStart + 3)
            val nl = afterFence.indexOf('\n')
            val lang = if (nl >= 0) afterFence.substring(0, nl).trim() else ""
            val codeAndRest = if (nl >= 0) afterFence.substring(nl + 1) else ""
            val fenceEnd = codeAndRest.indexOf("```")
            if (fenceEnd < 0) {
                // still streaming
                CodeBlock(codeAndRest, color)
                break
            }
            val blockText = codeAndRest.substring(0, fenceEnd)
            if (lang == "dsh-ui") {
                GenUiBlock(blockText, color)
            } else {
                CodeBlock(blockText, color)
            }
            rest = codeAndRest.substring(fenceEnd + 3)
        }
    }
}

@Composable
private fun CodeBlock(code: String, fg: Color) {
    val clipboard = androidx.compose.ui.platform.LocalClipboardManager.current
    val trimmed = code.trimEnd('\n')
    Column {
        Text(
            text = trimmed,
            color = fg,
            style = MaterialTheme.typography.bodySmall.copy(fontFamily = FontFamily.Monospace),
            modifier = Modifier.padding(vertical = 4.dp),
        )
        if (trimmed.isNotBlank()) {
            androidx.compose.material3.TextButton(onClick = { clipboard.setText(AnnotatedString(trimmed)) }) {
                Text("Copy code")
            }
        }
    }
}

private fun expandHeadings(s: String): String {
    val sb = StringBuilder(s.length)
    for (line in s.split('\n')) {
        val trimmed = line.trimStart()
        val hashes = trimmed.takeWhile { it == '#' }.length
        if (hashes in 1..6 && trimmed.length > hashes && trimmed[hashes] == ' ') {
            sb.append(trimmed.substring(hashes + 1)).append('\n')
        } else {
            sb.append(line).append('\n')
        }
    }
    return sb.toString().trimEnd('\n')
}

private fun inlineMarkdown(s: String): AnnotatedString = buildAnnotatedString {
    var i = 0
    while (i < s.length) {
        when {
            s.startsWith("**", i) -> {
                val end = s.indexOf("**", i + 2)
                if (end > i + 2) {
                    withStyle(SpanStyle(fontWeight = FontWeight.Bold)) { append(s.substring(i + 2, end)) }
                    i = end + 2
                } else { append('*'); i++ }
            }
            s.startsWith("__", i) -> {
                val end = s.indexOf("__", i + 2)
                if (end > i + 2) {
                    withStyle(SpanStyle(fontWeight = FontWeight.Bold)) { append(s.substring(i + 2, end)) }
                    i = end + 2
                } else { append('_'); i++ }
            }
            s[i] == '`' -> {
                val end = s.indexOf('`', i + 1)
                if (end > i + 1) {
                    withStyle(SpanStyle(fontFamily = FontFamily.Monospace)) { append(s.substring(i + 1, end)) }
                    i = end + 1
                } else { append('`'); i++ }
            }
            s[i] == '*' && i + 1 < s.length && s[i + 1] != ' ' -> {
                val end = s.indexOf('*', i + 1)
                if (end > i + 1) {
                    withStyle(SpanStyle(fontStyle = androidx.compose.ui.text.font.FontStyle.Italic)) { append(s.substring(i + 1, end)) }
                    i = end + 1
                } else { append('*'); i++ }
            }
            else -> { append(s[i]); i++ }
        }
    }
}

// ---- GenUI safe subset (model-emitted dsh-ui fences; render-only, never executes/fetches) ----

private fun kotlinx.serialization.json.JsonObject.gStr(vararg names: String): String? =
    names.firstNotNullOfOrNull { n ->
        (this[n] as? kotlinx.serialization.json.JsonPrimitive)?.takeIf { it.isString }?.content?.takeIf { it.isNotBlank() }
    }

private fun kotlinx.serialization.json.JsonObject.gNum(vararg names: String): Double? =
    names.firstNotNullOfOrNull { n ->
        val el = this[n] as? kotlinx.serialization.json.JsonPrimitive ?: return@firstNotNullOfOrNull null
        el.doubleOrNull ?: el.content.trim().removeSuffix("%").replace(",", "").toDoubleOrNull()
    }

private fun kotlinx.serialization.json.JsonObject.gArr(name: String): List<kotlinx.serialization.json.JsonElement> =
    (this[name] as? kotlinx.serialization.json.JsonArray)?.toList() ?: emptyList()

@Composable
private fun GenUiBlock(source: String, fg: Color) {
    val spec = remember(source) {
        runCatching {
            val json = kotlinx.serialization.json.Json { ignoreUnknownKeys = true }
            json.parseToJsonElement(source.trim())
        }.getOrNull()
    }
    if (spec == null) {
        CodeBlock(source, fg)
        return
    }
    androidx.compose.material3.Card(modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp)) {
        Column(modifier = Modifier.padding(10.dp), verticalArrangement = androidx.compose.foundation.layout.Arrangement.spacedBy(6.dp)) {
            Text("DSH UI · read-only", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.primary)
            GenUiRoot(spec, fg, depth = 0, budget = intArrayOf(240))
        }
    }
}

@Composable
private fun GenUiRoot(spec: kotlinx.serialization.json.JsonElement, fg: Color, depth: Int, budget: IntArray) {
    when (spec) {
        is kotlinx.serialization.json.JsonArray -> spec.forEach { GenUiNode(it, fg, depth, budget) }
        is kotlinx.serialization.json.JsonObject -> {
            spec.gStr("title")?.let { Text(it, style = MaterialTheme.typography.titleSmall, color = fg) }
            if (spec.containsKey("type")) GenUiNode(spec, fg, depth, budget)
            else spec.gArr("items").forEach { GenUiNode(it, fg, depth, budget) }
        }
        else -> Text(spec.toString(), color = fg)
    }
}

@Composable
private fun GenUiNode(el: kotlinx.serialization.json.JsonElement, fg: Color, depth: Int, budget: IntArray) {
    if (depth > 6 || ++budget[0] > 240) {
        Text("…", color = fg)
        return
    }
    val n = el as? kotlinx.serialization.json.JsonObject
    if (n == null) {
        val s = el.toString().trim('"')
        if (s.isNotBlank()) Text(s, color = fg, style = MaterialTheme.typography.bodyMedium)
        return
    }
    if (n.containsKey("when") || n.containsKey("filter") || n.containsKey("sortField")) {
        Text("Unsupported block", color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
        return
    }
    when (n.gStr("type")) {
        "text" -> Text(n.gStr("content", "text") ?: "", color = fg, style = MaterialTheme.typography.bodyMedium)
        "stat", "hero" -> Column {
            n.gStr("label")?.let { Text(it, style = MaterialTheme.typography.labelSmall, color = fg) }
            n.gStr("value")?.let { Text(it, style = MaterialTheme.typography.titleMedium, color = fg) }
            n.gStr("title")?.let { Text(it, style = MaterialTheme.typography.bodyMedium, color = fg) }
            n.gStr("delta", "subtitle")?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = fg) }
        }
        "badge" -> Text(n.gStr("label", "name") ?: "", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.primary)
        "divider" -> androidx.compose.material3.HorizontalDivider()
        "callout" -> Column {
            n.gStr("title")?.let { Text(it, fontWeight = FontWeight.Bold, color = fg) }
            n.gStr("content", "text")?.let { Text(it, color = fg, style = MaterialTheme.typography.bodyMedium) }
        }
        "progress" -> {
            val v = (n.gNum("value") ?: 0.0).coerceIn(0.0, 100.0)
            n.gStr("label")?.let { Text(it, color = fg, style = MaterialTheme.typography.bodySmall) }
            androidx.compose.material3.LinearProgressIndicator(progress = { (v / 100).toFloat() }, modifier = Modifier.fillMaxWidth())
            Text(n.gStr("valueLabel") ?: "${v.toInt()}%", color = fg, style = MaterialTheme.typography.bodySmall)
        }
        "list", "timeline", "steps" -> {
            val items = n.gArr("items").ifEmpty { n.gArr("steps") }
            Column {
                items.take(100).forEach { item ->
                    val o = item as? kotlinx.serialization.json.JsonObject
                    if (o != null && o.containsKey("type")) GenUiNode(item, fg, depth + 1, budget)
                    else if (o != null) {
                        val line = listOfNotNull(o.gStr("title"), o.gStr("desc", "description"), o.gStr("time")).joinToString(" ")
                        Text("• $line", color = fg, style = MaterialTheme.typography.bodyMedium)
                    } else Text("• " + item.toString().trim('"'), color = fg, style = MaterialTheme.typography.bodyMedium)
                }
            }
        }
        "keyvalue" -> Column {
            n.gArr("pairs").take(100).forEach { pairEl ->
                val o = pairEl as? kotlinx.serialization.json.JsonObject
                val k = o?.gStr("key") ?: ""
                val v = o?.gStr("value") ?: pairEl.toString().trim('"')
                Text("$k: $v", color = fg, style = MaterialTheme.typography.bodyMedium)
            }
        }
        "table" -> {
            val columns = n.gArr("columns").ifEmpty { n.gArr("headers") }.map { it.toString().trim('"') }
            val rows = n.gArr("rows").ifEmpty { n.gArr("data") }
            Column {
                if (columns.isNotEmpty()) Text(columns.joinToString(" | "), fontWeight = FontWeight.Bold, color = fg, style = MaterialTheme.typography.bodySmall.copy(fontFamily = FontFamily.Monospace))
                rows.take(50).forEach { row ->
                    val cells = (row as? kotlinx.serialization.json.JsonArray)?.toList()
                        ?.joinToString(" | ") { it.toString().trim('"') } ?: row.toString().trim('"')
                    Text(cells, color = fg, style = MaterialTheme.typography.bodySmall.copy(fontFamily = FontFamily.Monospace))
                }
            }
        }
        "chart" -> GenUiChart(n, fg)
        "code", "json" -> CodeBlock(n.gStr("code") ?: n.toString(), fg)
        "image" -> Text("[image unavailable in preview]", color = fg, style = MaterialTheme.typography.bodySmall)
        "row", "col", "grid", "card" -> Column {
            (n.gStr("title") ?: n.gStr("label"))?.let { Text(it, fontWeight = FontWeight.Bold, color = fg) }
            val items = n.gArr("items").ifEmpty { n.gArr("content") }.ifEmpty { n.gArr("body") }
            items.forEach { GenUiNode(it, fg, depth + 1, budget) }
        }
        else -> {
            val fallback = n.gStr("title", "label", "content", "text", "value")
            if (fallback != null) Text(fallback, color = fg, style = MaterialTheme.typography.bodyMedium)
            else Text("Unsupported: ${n.gStr("type") ?: "block"}", color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
        }
    }
}

@Composable
private fun GenUiChart(n: kotlinx.serialization.json.JsonObject, fg: Color) {
    val kind = n.gStr("kind") ?: "bars"
    var data: List<Pair<String, Double>> = emptyList()
    val series = n.gArr("series")
    val sourceArr = if (series.isNotEmpty()) {
        (series.firstOrNull() as? kotlinx.serialization.json.JsonObject)?.gArr("data") ?: emptyList()
    } else n.gArr("data")
    data = sourceArr.mapNotNull { el ->
        val o = el as? kotlinx.serialization.json.JsonObject ?: return@mapNotNull null
        val label = o.gStr("label", "name") ?: return@mapNotNull null
        val value = o.gNum("value") ?: return@mapNotNull null
        label to value
    }.take(100)
    Column(verticalArrangement = androidx.compose.foundation.layout.Arrangement.spacedBy(4.dp)) {
        n.gStr("title")?.let { Text(it, fontWeight = FontWeight.Bold, color = fg) }
        if (data.isEmpty()) {
            Text("No chart data", color = fg, style = MaterialTheme.typography.bodySmall)
            return@Column
        }
        if (kind == "bars") {
            val maxV = data.maxOf { kotlin.math.abs(it.second) }.takeIf { it > 0 } ?: 1.0
            androidx.compose.foundation.Canvas(modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp).height(120.dp)) {
                val barW = size.width / data.size.coerceAtLeast(1)
                val primary = androidx.compose.ui.graphics.Color(0xFF2563EB)
                data.forEachIndexed { i, (_, v) ->
                    val h = (kotlin.math.abs(v) / maxV * size.height).toFloat()
                    drawRect(primary, topLeft = androidx.compose.ui.geometry.Offset(i * barW + 2f, size.height - h), size = androidx.compose.ui.geometry.Size(barW - 4f, h))
                }
            }
        }
        data.forEach { (label, value) ->
            Text("$label: $value", color = fg, style = MaterialTheme.typography.bodySmall.copy(fontFamily = FontFamily.Monospace))
        }
    }
}
