package org.cipherdeck.android.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.ClickableText
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material3.Checkbox
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

internal sealed class MdBlock {
    data class Paragraph(val text: String) : MdBlock()
    data class Heading(val level: Int, val text: String) : MdBlock()
    data object Rule : MdBlock()
    data class Code(val lang: String, val text: String) : MdBlock()
    data class Quote(val lines: List<String>) : MdBlock()
    data class TaskItem(val index: Int, val checked: Boolean, val text: String) : MdBlock()
    data class Bullet(val items: List<String>) : MdBlock()
    data class Table(val rows: List<List<String>>) : MdBlock()
}

private fun highlightPalette(dark: Boolean): HighlightPalette = if (dark) {
    HighlightPalette(
        plain = Color(0xFFE6E1E5),
        keyword = Color(0xFFC9B6F5),
        string = Color(0xFFA6E6A0),
        comment = Color(0xFF938F99),
        number = Color(0xFFF4BE86),
        function = Color(0xFFA8C7FA),
        type = Color(0xFF9DE0D2),
        tag = Color(0xFFF2A6A0),
        attribute = Color(0xFFF2D06B),
        punctuation = Color(0xFFCAC4D0),
    )
} else {
    HighlightPalette(
        plain = Color(0xFF1A1B20),
        keyword = Color(0xFF7B2CBF),
        string = Color(0xFF2E7D32),
        comment = Color(0xFF6E7781),
        number = Color(0xFFD95F02),
        function = Color(0xFF1C71D8),
        type = Color(0xFF00796B),
        tag = Color(0xFFC62828),
        attribute = Color(0xFF9C6500),
        punctuation = Color(0xFF57606A),
    )
}

@Composable
fun CipherMarkdownText(
    text: String,
    modifier: Modifier = Modifier,
    onCopyCode: (String, String) -> Unit = { _, _ -> },
    onToggleTask: ((Int, Boolean) -> Unit)? = null,
    onCardLinkClick: ((String) -> Unit)? = null,
) {
    if (text.isBlank()) {
        Text(
            "Nothing to preview.",
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = modifier,
        )
        return
    }
    val blocks = remember(text) { parseMdBlocks(text) }
    val dark = MaterialTheme.colorScheme.background.luminance() < 0.5f
    val palette = remember(dark) { highlightPalette(dark) }

    Column(modifier) {
        for (b in blocks) {
            when (b) {
                is MdBlock.Code -> {
                    val code = b.text.trimEnd()
                    val highlighted = remember(code, b.lang, dark) { highlightCode(code, b.lang, palette) }
                    val language = b.lang.trim().substringBefore(' ').substringBefore('{').ifBlank { "code" }
                    Surface(
                        color = if (dark) Color(0xFF1A1721) else Color(0xFFEBEBF2),
                        shape = RoundedCornerShape(12.dp),
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(vertical = 4.dp),
                    ) {
                        Column(
                            Modifier
                                .fillMaxWidth()
                                .padding(start = 12.dp, end = 4.dp, top = 2.dp, bottom = 8.dp),
                        ) {
                            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                                Text(
                                    language.uppercase(),
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    modifier = Modifier.weight(1f),
                                )
                                IconButton(
                                    onClick = { onCopyCode("Code block", code) },
                                    modifier = Modifier.size(34.dp),
                                ) {
                                    Icon(
                                        Icons.Filled.ContentCopy,
                                        contentDescription = "Copy code",
                                        modifier = Modifier.size(16.dp),
                                    )
                                }
                            }
                            Text(
                                highlighted,
                                fontFamily = FontFamily.Monospace,
                                fontSize = 13.sp,
                                lineHeight = 18.sp,
                                color = palette.plain,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(end = 8.dp),
                            )
                        }
                    }
                }

                is MdBlock.Quote -> {
                    Surface(
                        color = MaterialTheme.colorScheme.primary.copy(alpha = 0.08f),
                        shape = RoundedCornerShape(topEnd = 10.dp, bottomEnd = 10.dp),
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(vertical = 4.dp),
                    ) {
                        Row(Modifier.fillMaxWidth()) {
                            Box(
                                Modifier
                                    .width(4.dp)
                                    .height(24.dp)
                                    .align(Alignment.CenterVertically)
                                    .background(MaterialTheme.colorScheme.primary),
                            )
                            Column(Modifier.padding(horizontal = 10.dp, vertical = 8.dp)) {
                                b.lines.forEach { line ->
                                    InlineMdText(
                                        text = line,
                                        style = MaterialTheme.typography.bodyMedium.copy(
                                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                                            fontStyle = FontStyle.Italic,
                                        ),
                                        onCopyCode = onCopyCode,
                                        onCardLinkClick = onCardLinkClick,
                                    )
                                }
                            }
                        }
                    }
                }

                is MdBlock.TaskItem -> {
                    Row(
                        Modifier
                            .fillMaxWidth()
                            .clickable(enabled = onToggleTask != null) {
                                onToggleTask?.invoke(b.index, !b.checked)
                            }
                            .padding(vertical = 2.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Checkbox(
                            checked = b.checked,
                            onCheckedChange = { checked -> onToggleTask?.invoke(b.index, checked) },
                            modifier = Modifier.size(32.dp),
                        )
                        Spacer(Modifier.width(6.dp))
                        InlineMdText(
                            text = b.text,
                            style = MaterialTheme.typography.bodyMedium.copy(
                                color = if (b.checked) MaterialTheme.colorScheme.onSurfaceVariant else MaterialTheme.colorScheme.onSurface,
                                textDecoration = if (b.checked) TextDecoration.LineThrough else TextDecoration.None,
                            ),
                            onCopyCode = onCopyCode,
                            onCardLinkClick = onCardLinkClick,
                            modifier = Modifier.weight(1f),
                        )
                    }
                }

                is MdBlock.Bullet -> Column(Modifier.padding(vertical = 2.dp)) {
                    b.items.forEach { item ->
                        Row(Modifier.padding(vertical = 1.dp)) {
                            Text(
                                "•  ",
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.primary,
                            )
                            InlineMdText(
                                text = item,
                                style = MaterialTheme.typography.bodyMedium.copy(color = MaterialTheme.colorScheme.onSurface),
                                onCopyCode = onCopyCode,
                                onCardLinkClick = onCardLinkClick,
                                modifier = Modifier.weight(1f),
                            )
                        }
                    }
                }

                is MdBlock.Table -> Column(Modifier.padding(vertical = 4.dp)) {
                    b.rows.forEachIndexed { i, row ->
                        Row(Modifier.fillMaxWidth()) {
                            row.forEach { cell ->
                                Text(
                                    cell,
                                    modifier = Modifier
                                        .weight(1f)
                                        .padding(4.dp),
                                    fontWeight = if (i == 0) FontWeight.Bold else FontWeight.Normal,
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurface,
                                )
                            }
                        }
                        if (i == 0) HorizontalDivider(color = dividerColor())
                    }
                }

                is MdBlock.Rule -> HorizontalDivider(
                    Modifier.padding(vertical = 8.dp),
                    color = dividerColor(),
                )

                is MdBlock.Heading -> {
                    val style = when (b.level) {
                        1 -> MaterialTheme.typography.headlineSmall
                        2 -> MaterialTheme.typography.titleLarge
                        3 -> MaterialTheme.typography.titleMedium
                        else -> MaterialTheme.typography.titleSmall
                    }
                    InlineMdText(
                        text = b.text,
                        style = style.copy(color = MaterialTheme.colorScheme.onSurface),
                        onCopyCode = onCopyCode,
                        onCardLinkClick = onCardLinkClick,
                        modifier = Modifier.padding(top = if (b.level == 1) 8.dp else 6.dp, bottom = 2.dp),
                    )
                }

                is MdBlock.Paragraph -> {
                    if (b.text.isNotBlank()) {
                        InlineMdText(
                            text = b.text,
                            style = MaterialTheme.typography.bodyMedium.copy(color = MaterialTheme.colorScheme.onSurface),
                            onCopyCode = onCopyCode,
                            onCardLinkClick = onCardLinkClick,
                            modifier = Modifier.padding(vertical = 2.dp),
                        )
                    }
                }
            }
        }
    }
}

@Suppress("DEPRECATION")
@Composable
private fun InlineMdText(
    text: String,
    style: TextStyle,
    onCopyCode: (String, String) -> Unit,
    onCardLinkClick: ((String) -> Unit)?,
    modifier: Modifier = Modifier,
) {
    val uriHandler = LocalUriHandler.current
    val dark = MaterialTheme.colorScheme.background.luminance() < 0.5f
    val codeBg = if (dark) Color(0xFF3B3B44) else Color(0xFFE4E4EC)
    val codeFg = if (dark) Color(0xFFF2F2F7) else Color(0xFF1F1F26)
    val linkColor = MaterialTheme.colorScheme.primary
    val cardLinkBg = linkColor.copy(alpha = 0.14f)

    val annotated = remember(text, dark, linkColor) {
        buildInlineMarkdown(text, codeFg, codeBg, linkColor, cardLinkBg)
    }

    ClickableText(
        text = annotated,
        style = style,
        modifier = modifier,
        onClick = { offset ->
            annotated.getStringAnnotations("COPY_CODE", offset, offset).firstOrNull()?.let {
                onCopyCode("Inline code", it.item)
                return@ClickableText
            }
            annotated.getStringAnnotations("CARD_LINK", offset, offset).firstOrNull()?.let {
                onCardLinkClick?.invoke(it.item)
                return@ClickableText
            }
            annotated.getStringAnnotations("URL", offset, offset).firstOrNull()?.let {
                try {
                    uriHandler.openUri(it.item)
                } catch (_: Exception) {
                }
            }
        },
    )
}

private fun buildInlineMarkdown(
    src: String,
    codeFg: Color,
    codeBg: Color,
    linkColor: Color,
    cardLinkBg: Color,
): AnnotatedString = buildAnnotatedString {
    var i = 0
    while (i < src.length) {
        // [[Card Link]]
        if (src.startsWith("[[", i)) {
            val end = src.indexOf("]]", i + 2)
            if (end != -1) {
                val target = src.substring(i + 2, end).trim()
                if (target.isNotEmpty()) {
                    pushStringAnnotation("CARD_LINK", target)
                    pushStyle(SpanStyle(color = linkColor, background = cardLinkBg, fontWeight = FontWeight.Medium))
                    append(" $target ")
                    pop()
                    pop()
                    i = end + 2
                    continue
                }
            }
        }
        // `inline code`
        if (src[i] == '`') {
            val end = src.indexOf('`', i + 1)
            if (end != -1) {
                val code = src.substring(i + 1, end)
                pushStringAnnotation("COPY_CODE", code)
                pushStyle(
                    SpanStyle(
                        fontFamily = FontFamily.Monospace,
                        fontSize = 13.sp,
                        color = codeFg,
                        background = codeBg,
                    ),
                )
                append("\u2009$code\u2009")
                pop()
                pop()
                i = end + 1
                continue
            }
        }
        // [label](url)
        if (src[i] == '[') {
            val closeBracket = src.indexOf(']', i + 1)
            if (closeBracket != -1 && closeBracket + 1 < src.length && src[closeBracket + 1] == '(') {
                val closeParen = src.indexOf(')', closeBracket + 2)
                if (closeParen != -1) {
                    val label = src.substring(i + 1, closeBracket)
                    val url = src.substring(closeBracket + 2, closeParen)
                    pushStringAnnotation("URL", url)
                    pushStyle(SpanStyle(color = linkColor, textDecoration = TextDecoration.Underline))
                    append(label)
                    pop()
                    pop()
                    i = closeParen + 1
                    continue
                }
            }
        }
        // **bold**
        if (src.startsWith("**", i)) {
            val end = src.indexOf("**", i + 2)
            if (end != -1) {
                pushStyle(SpanStyle(fontWeight = FontWeight.Bold))
                append(src.substring(i + 2, end))
                pop()
                i = end + 2
                continue
            }
        }
        // ~~strike~~
        if (src.startsWith("~~", i)) {
            val end = src.indexOf("~~", i + 2)
            if (end != -1) {
                pushStyle(SpanStyle(textDecoration = TextDecoration.LineThrough))
                append(src.substring(i + 2, end))
                pop()
                i = end + 2
                continue
            }
        }
        // *italic*
        if (src[i] == '*' && (i + 1 < src.length && src[i + 1] != ' ')) {
            val end = src.indexOf('*', i + 1)
            if (end != -1) {
                pushStyle(SpanStyle(fontStyle = FontStyle.Italic))
                append(src.substring(i + 1, end))
                pop()
                i = end + 1
                continue
            }
        }
        append(src[i])
        i++
    }
}

private val HEADING_REGEX = Regex("^(#{1,6})\\s+(.+)$")
private val TASK_REGEX = Regex("^[-*]\\s+\\[([ xX])]\\s*(.*)$")
private val TASK_CHECK_REGEX = Regex("^[-*]\\s+\\[([ xX])]")

internal fun parseMdBlocks(md: String): List<MdBlock> {
    val lines = md.replace("\r\n", "\n").split('\n')
    val out = mutableListOf<MdBlock>()
    var i = 0
    var taskIdx = 0

    while (i < lines.size) {
        val line = lines[i]
        val trimmed = line.trim()

        if (trimmed.startsWith("```")) {
            val lang = trimmed.removePrefix("```").trim()
            val sb = StringBuilder()
            i++
            while (i < lines.size && !lines[i].trim().startsWith("```")) {
                sb.append(lines[i]).append('\n')
                i++
            }
            if (i < lines.size) i++
            out += MdBlock.Code(lang, sb.toString())
            continue
        }

        if (trimmed.isEmpty()) {
            i++
            continue
        }

        if (trimmed == "---" || trimmed == "***" || trimmed == "___") {
            out += MdBlock.Rule
            i++
            continue
        }

        val headingMatch = HEADING_REGEX.find(trimmed)
        if (headingMatch != null) {
            out += MdBlock.Heading(headingMatch.groupValues[1].length, headingMatch.groupValues[2])
            i++
            continue
        }

        if (trimmed.startsWith(">")) {
            val qLines = mutableListOf<String>()
            while (i < lines.size && lines[i].trim().startsWith(">")) {
                qLines += lines[i].trim().removePrefix(">").trimStart()
                i++
            }
            out += MdBlock.Quote(qLines)
            continue
        }

        val taskMatch = TASK_REGEX.find(trimmed)
        if (taskMatch != null) {
            val checked = taskMatch.groupValues[1].equals("x", ignoreCase = true)
            out += MdBlock.TaskItem(taskIdx++, checked, taskMatch.groupValues[2])
            i++
            continue
        }

        if (trimmed.startsWith("- ") || trimmed.startsWith("* ")) {
            val items = mutableListOf<String>()
            while (i < lines.size) {
                val t = lines[i].trim()
                if (TASK_CHECK_REGEX.containsMatchIn(t)) break
                if (t.startsWith("- ") || t.startsWith("* ")) {
                    items += t.drop(2)
                    i++
                } else break
            }
            out += MdBlock.Bullet(items)
            continue
        }

        if (trimmed.startsWith("|") && trimmed.endsWith("|")) {
            val rows = mutableListOf<List<String>>()
            while (i < lines.size && lines[i].trim().startsWith("|")) {
                val rowLine = lines[i].trim()
                val cells = rowLine.trim('|').split('|').map { it.trim() }
                val isSep = cells.all { it.all { ch -> ch == '-' || ch == ':' || ch == ' ' } }
                if (!isSep) rows += cells
                i++
            }
            if (rows.isNotEmpty()) out += MdBlock.Table(rows)
            continue
        }

        val para = mutableListOf<String>()
        while (i < lines.size) {
            val t = lines[i].trim()
            if (para.isNotEmpty() && (
                t.isEmpty() || t.startsWith("```") || t.startsWith(">") ||
                    HEADING_REGEX.matches(t) || t.startsWith("- ") || t.startsWith("* ") ||
                    t == "---" || t == "***" || t == "___" || (t.startsWith("|") && t.endsWith("|"))
                )
            ) break
            para += lines[i]
            i++
        }
        out += MdBlock.Paragraph(para.joinToString("\n"))
    }
    return out
}

fun toggleMarkdownTaskAtIndex(md: String, targetIdx: Int, checked: Boolean): String {
    val regex = Regex("(^|\\n)([ \\t]*[-*]\\s+\\[)([ xX])(\\])")
    var idx = 0
    val replacement = if (checked) "x" else " "
    return regex.replace(md) { m ->
        if (idx++ == targetIdx) {
            "${m.groupValues[1]}${m.groupValues[2]}$replacement${m.groupValues[4]}"
        } else {
            m.value
        }
    }
}

fun extractCardLinks(md: String): List<String> {
    val links = mutableListOf<String>()
    val regex = Regex("\\[\\[([^\\]]+)]]")
    for (m in regex.findAll(md)) {
        val t = m.groupValues[1].trim()
        if (t.isNotEmpty() && t !in links) links += t
    }
    return links
}
