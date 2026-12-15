package com.dshandroid.app.ui.chat

import androidx.compose.ui.res.stringResource
import com.dshandroid.app.R

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import kotlinx.serialization.json.contentOrNull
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
                Text(stringResource(R.string.i18n_copy_code))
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
            Text(stringResource(R.string.i18n_dsh_ui_read_only), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.primary)
            GenUiRoot(spec, fg, depth = 0, budget = intArrayOf(0))
        }
    }
}

@Composable
private fun GenUiRoot(spec: kotlinx.serialization.json.JsonElement, fg: Color, depth: Int, budget: IntArray) {
    when (spec) {
        is kotlinx.serialization.json.JsonArray -> spec.forEach { GenUiNode(it, fg, depth, budget) }
        is kotlinx.serialization.json.JsonObject -> {
            if (spec.containsKey("type")) {
                GenUiNode(spec, fg, depth, budget)
            } else {
                spec.gStr("title")?.let { Text(it, style = MaterialTheme.typography.titleSmall, color = fg) }
                spec.gArr("items").forEach { GenUiNode(it, fg, depth, budget) }
            }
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
        Text(stringResource(R.string.i18n_unsupported_block), color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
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
            val types = n.gArr("types").map { it.toString().trim('"') }
            Column {
                if (columns.isNotEmpty()) Text(columns.joinToString(" | "), fontWeight = FontWeight.Bold, color = fg, style = MaterialTheme.typography.bodySmall.copy(fontFamily = FontFamily.Monospace))
                rows.take(50).forEachIndexed { rowIdx, row ->
                    val cells = (row as? kotlinx.serialization.json.JsonArray)?.toList() ?: emptyList()
                    Row(horizontalArrangement = androidx.compose.foundation.layout.Arrangement.spacedBy(8.dp)) {
                        cells.forEachIndexed { colIdx, cell ->
                            GenUiTableCell(cell, types.getOrNull(colIdx), rowIdx, fg)
                        }
                    }
                }
                if (n.gStr("total") != null || (n["total"] as? kotlinx.serialization.json.JsonPrimitive)?.contentOrNull == "true") {
                    val totals = columns.indices.map { j ->
                        if (j == 0) "Total" else {
                            val sum = rows.sumOf { r ->
                                ((r as? kotlinx.serialization.json.JsonArray)?.getOrNull(j) as? kotlinx.serialization.json.JsonPrimitive)
                                    ?.let { it.doubleOrNull ?: it.content.replace(",", "").trim().toDoubleOrNull() } ?: 0.0
                            }
                            if (sum == 0.0) "" else sum.toString()
                        }
                    }
                    Text(totals.joinToString(" | "), fontWeight = FontWeight.Bold, color = fg, style = MaterialTheme.typography.bodySmall.copy(fontFamily = FontFamily.Monospace))
                }
            }
        }
        "tabs" -> {
            val tabs = n.gArr("tabs")
            var selected by remember(n.toString()) { mutableStateOf(0) }
            Column {
                Row(horizontalArrangement = androidx.compose.foundation.layout.Arrangement.spacedBy(4.dp)) {
                    tabs.forEachIndexed { i, tabEl ->
                        val tab = tabEl as? kotlinx.serialization.json.JsonObject
                        val label = tab?.gStr("label") ?: "Tab ${i + 1}"
                        TextButton(onClick = { selected = i }) { Text(if (i == selected) "● $label" else label) }
                    }
                }
                val current = tabs.getOrNull(selected) as? kotlinx.serialization.json.JsonObject
                val content = current?.gArr("items")?.ifEmpty { current.gArr("content") } ?: emptyList()
                content.forEach { GenUiNode(it, fg, depth + 1, budget) }
            }
        }
        "accordion" -> {
            var expanded by remember(n.toString()) { mutableStateOf<Set<Int>>(setOf(0)) }
            Column {
                n.gArr("items").take(30).forEachIndexed { i, itemEl ->
                    val item = itemEl as? kotlinx.serialization.json.JsonObject
                    val title = item?.gStr("title") ?: "Section ${i + 1}"
                    TextButton(onClick = { expanded = if (i in expanded) expanded - i else expanded + i }) {
                        Text(if (i in expanded) "▾ $title" else "▸ $title")
                    }
                    if (i in expanded) {
                        item?.gArr("items")?.forEach { GenUiNode(it, fg, depth + 1, budget) }
                    }
                }
            }
        }
        "compare" -> {
            Column {
                n.gStr("title")?.let { Text(it, fontWeight = FontWeight.Bold, color = fg) }
                listOf("before" to R.string.i18n_before_word, "after" to R.string.i18n_after_word).forEach { (key, labelRes) ->
                    val panel = n[key] as? kotlinx.serialization.json.JsonObject
                    val label = panel?.gStr("label") ?: stringResource(labelRes)
                    Text(stringResource(R.string.i18n_arg_image_unavailable_in_preview, label), color = fg, style = MaterialTheme.typography.bodySmall)
                    panel?.gStr("caption")?.let { Text(it, color = fg, style = MaterialTheme.typography.bodySmall) }
                }
            }
        }
        "chart", "bar", "bars", "line", "donut", "line-chart", "bar-chart" -> GenUiChart(
            n, fg,
            kindHint = when (n.gStr("type")) {
                "line", "line-chart" -> "line"
                "donut" -> "donut"
                else -> null
            },
        )
        "code", "json" -> CodeBlock(n.gStr("code") ?: n.toString(), fg)
        "image" -> Text(stringResource(R.string.i18n_image_unavailable_in_preview), color = fg, style = MaterialTheme.typography.bodySmall)
        "row", "col", "grid", "card" -> Column {
            (n.gStr("title") ?: n.gStr("label"))?.let { Text(it, fontWeight = FontWeight.Bold, color = fg) }
            val items = n.gArr("items").ifEmpty { n.gArr("content") }.ifEmpty { n.gArr("body") }
            items.forEach { GenUiNode(it, fg, depth + 1, budget) }
        }
        else -> {
            val dataRows = n.gArr("data").mapNotNull { el ->
                val o = el as? kotlinx.serialization.json.JsonObject ?: return@mapNotNull null
                val label = o.gStr("label", "name") ?: return@mapNotNull null
                val value = o.gNum("value") ?: return@mapNotNull null
                "$label: $value"
            }
            val fallback = n.gStr("title", "label", "content", "text", "value")
            if (fallback != null) Text(fallback, color = fg, style = MaterialTheme.typography.bodyMedium)
            if (dataRows.isNotEmpty()) {
                Column {
                    dataRows.forEach { Text(it, color = fg, style = MaterialTheme.typography.bodySmall.copy(fontFamily = FontFamily.Monospace)) }
                }
            } else if (fallback == null) {
                Text(stringResource(R.string.i18n_unsupported_block_type, n.gStr("type") ?: "block"), color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
            }
        }
    }
}

@Composable
private fun GenUiTableCell(cell: kotlinx.serialization.json.JsonElement, type: String?, index: Int, fg: Color) {
    val raw = cell.toString().trim('"')
    val num = (cell as? kotlinx.serialization.json.JsonPrimitive)?.let {
        it.doubleOrNull ?: it.content.trim().removeSuffix("%").replace(",", "").toDoubleOrNull()
    }
    when (type) {
        "index" -> Text("${index + 1}", color = fg, style = MaterialTheme.typography.bodySmall.copy(fontFamily = FontFamily.Monospace))
        "spark" -> {
            val values = raw.split(Regex("[\\s,;]+")).mapNotNull { it.toDoubleOrNull() }
            if (values.size >= 2) {
                val minV = values.min()
                val maxV = values.max().takeIf { it > minV } ?: (minV + 1.0)
                androidx.compose.foundation.Canvas(modifier = Modifier.width(72.dp).height(24.dp)) {
                    val stepX = size.width / (values.size - 1).coerceAtLeast(1)
                    val path = androidx.compose.ui.graphics.Path()
                    values.forEachIndexed { i, v ->
                        val x = i * stepX
                        val y = size.height - ((v - minV) / (maxV - minV) * size.height).toFloat()
                        if (i == 0) path.moveTo(x, y) else path.lineTo(x, y)
                    }
                    drawPath(path, color = androidx.compose.ui.graphics.Color(0xFF2563EB), style = androidx.compose.ui.graphics.drawscope.Stroke(width = 4f))
                }
            } else Text(raw, color = fg, style = MaterialTheme.typography.bodySmall)
        }
        "ring" -> if (num != null) {
            Row(verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
                androidx.compose.material3.CircularProgressIndicator(
                    progress = { (num.coerceIn(0.0, 100.0) / 100).toFloat() },
                    modifier = Modifier.width(28.dp).height(28.dp),
                )
                Text(raw, color = fg, style = MaterialTheme.typography.bodySmall)
            }
        } else Text(raw, color = fg, style = MaterialTheme.typography.bodySmall)
        "bar" -> if (num != null) {
            Column {
                Text(raw, color = fg, style = MaterialTheme.typography.bodySmall)
                androidx.compose.material3.LinearProgressIndicator(
                    progress = { (num.coerceIn(0.0, 100.0) / 100).toFloat() },
                    modifier = Modifier.width(72.dp),
                )
            }
        } else Text(raw, color = fg, style = MaterialTheme.typography.bodySmall)
        "badge" -> Text(raw, color = MaterialTheme.colorScheme.primary, style = MaterialTheme.typography.labelSmall)
        "delta" -> Text(
            raw,
            color = when {
                num != null && num > 0 -> MaterialTheme.colorScheme.primary
                num != null && num < 0 -> MaterialTheme.colorScheme.error
                else -> fg
            },
            style = MaterialTheme.typography.bodySmall,
        )
        else -> Text(raw, color = fg, style = MaterialTheme.typography.bodySmall.copy(fontFamily = FontFamily.Monospace))
    }
}

@Composable
private fun GenUiChart(n: kotlinx.serialization.json.JsonObject, fg: Color, kindHint: String? = null) {
    val kind = n.gStr("kind") ?: kindHint ?: "bars"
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
            Text(stringResource(R.string.i18n_no_chart_data), color = fg, style = MaterialTheme.typography.bodySmall)
            return@Column
        }
        val palette = listOf(0xFF2563EB, 0xFF059669, 0xFFD97706, 0xFFDB2777, 0xFF7C3AED, 0xFF0891B2)
            .map { androidx.compose.ui.graphics.Color(it) }
        when (kind) {
            "line" -> {
                val minV = data.minOf { it.second }
                val maxV = data.maxOf { it.second }.takeIf { it > minV } ?: (minV + 1.0)
                androidx.compose.foundation.Canvas(modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp).height(120.dp)) {
                    val stepX = size.width / (data.size - 1).coerceAtLeast(1)
                    val path = androidx.compose.ui.graphics.Path()
                    data.forEachIndexed { i, (_, v) ->
                        val x = i * stepX
                        val y = size.height - ((v - minV) / (maxV - minV) * size.height).toFloat()
                        if (i == 0) path.moveTo(x, y) else path.lineTo(x, y)
                    }
                    drawPath(path, color = palette[0], style = androidx.compose.ui.graphics.drawscope.Stroke(width = 5f))
                    data.forEachIndexed { i, (_, v) ->
                        val x = i * stepX
                        val y = size.height - ((v - minV) / (maxV - minV) * size.height).toFloat()
                        drawCircle(palette[0], radius = 6f, center = androidx.compose.ui.geometry.Offset(x, y))
                    }
                }
            }
            "donut" -> {
                val total = data.sumOf { kotlin.math.abs(it.second) }.takeIf { it > 0 } ?: 1.0
                androidx.compose.foundation.Canvas(modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp).height(160.dp)) {
                    var start = -90f
                    val d = minOf(size.width, size.height) * 0.9f
                    val topLeft = androidx.compose.ui.geometry.Offset((size.width - d) / 2, (size.height - d) / 2)
                    data.forEachIndexed { i, (_, v) ->
                        val sweep = (kotlin.math.abs(v) / total * 360).toFloat()
                        drawArc(
                            color = palette[i % palette.size],
                            startAngle = start,
                            sweepAngle = sweep,
                            useCenter = false,
                            topLeft = topLeft,
                            size = androidx.compose.ui.geometry.Size(d, d),
                            style = androidx.compose.ui.graphics.drawscope.Stroke(width = 36f),
                        )
                        start += sweep
                    }
                }
                Text(stringResource(R.string.i18n_total_arg, data.sumOf { it.second }), color = fg, style = MaterialTheme.typography.bodySmall)
            }
            else -> {
                val maxV = data.maxOf { kotlin.math.abs(it.second) }.takeIf { it > 0 } ?: 1.0
                androidx.compose.foundation.Canvas(modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp).height(120.dp)) {
                    val barW = size.width / data.size.coerceAtLeast(1)
                    data.forEachIndexed { i, (_, v) ->
                        val h = (kotlin.math.abs(v) / maxV * size.height).toFloat()
                        drawRect(palette[0], topLeft = androidx.compose.ui.geometry.Offset(i * barW + 2f, size.height - h), size = androidx.compose.ui.geometry.Size(barW - 4f, h))
                    }
                }
            }
        }
        data.forEach { (label, value) ->
            Text("$label: $value", color = fg, style = MaterialTheme.typography.bodySmall.copy(fontFamily = FontFamily.Monospace))
        }
    }
}
