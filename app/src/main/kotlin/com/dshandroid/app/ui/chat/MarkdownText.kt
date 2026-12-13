package com.dshandroid.app.ui.chat

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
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
            val codeAndRest = if (nl >= 0) afterFence.substring(nl + 1) else ""
            val fenceEnd = codeAndRest.indexOf("```")
            if (fenceEnd < 0) {
                // still streaming
                CodeBlock(codeAndRest, color)
                break
            }
            CodeBlock(codeAndRest.substring(0, fenceEnd), color)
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
