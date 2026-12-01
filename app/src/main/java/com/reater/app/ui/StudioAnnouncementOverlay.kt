package com.reater.app.ui

import android.content.Intent
import android.net.Uri
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.OpenInNew
import androidx.compose.material.icons.filled.Campaign
import androidx.compose.material.icons.filled.Close
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.LinkAnnotation
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextLinkStyles
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.zIndex
import com.reater.app.R
import com.reater.app.data.remote.StudioAnnouncement

@Composable
fun StudioAnnouncementOverlay(
    announcement: StudioAnnouncement,
    onDismiss: () -> Unit
) {
    val context = LocalContext.current
    val scheme = MaterialTheme.colorScheme
    val hasCta = announcement.cta_text.isNotBlank() && isAllowedAnnouncementUrl(announcement.cta_url)

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(scheme.background)
            .zIndex(9998f)
            .clickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = null,
                onClick = {}
            )
            .systemBarsPadding()
            .displayCutoutPadding()
            .padding(horizontal = 20.dp, vertical = 16.dp)
    ) {
        Column(
            modifier = Modifier.fillMaxSize(),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
        // Top bar
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Surface(
                color = scheme.primaryContainer.copy(alpha = 0.85f),
                shape = RoundedCornerShape(8.dp)
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    Icon(
                        imageVector = Icons.Default.Campaign,
                        contentDescription = null,
                        tint = scheme.onPrimaryContainer,
                        modifier = Modifier.size(15.dp)
                    )
                    Text(
                        text = announcement.tag.ifBlank { stringResource(R.string.studio_announcement_default_tag) },
                        color = scheme.onPrimaryContainer,
                        fontSize = 12.sp,
                        fontWeight = FontWeight.SemiBold
                    )
                }
            }

            if (announcement.dismissible) {
                IconButton(onClick = onDismiss) {
                    Icon(
                        imageVector = Icons.Default.Close,
                        contentDescription = stringResource(R.string.close),
                        tint = scheme.onSurfaceVariant
                    )
                }
            }
        }

        // Main card
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .weight(1f),
            contentAlignment = Alignment.Center
        ) {
        Card(
            modifier = Modifier.fillMaxWidth(),
            shape = RoundedCornerShape(18.dp),
            colors = CardDefaults.cardColors(containerColor = scheme.surface),
            border = BorderStroke(1.dp, scheme.outlineVariant),
            elevation = CardDefaults.cardElevation(defaultElevation = 3.dp)
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(22.dp)
            ) {
                if (announcement.title.isNotBlank()) {
                    val titleAnnotated = remember(announcement.title, scheme) {
                        buildAnnouncementAnnotatedString(
                            raw = announcement.title,
                            baseColor = scheme.onSurface,
                            strongColor = scheme.onSurface,
                            linkColor = scheme.primary
                        )
                    }
                    Text(
                        text = titleAnnotated,
                        color = scheme.onSurface,
                        fontSize = 21.sp,
                        fontWeight = FontWeight.Bold,
                        lineHeight = 28.sp
                    )
                }

                if (announcement.message.isNotBlank()) {
                    Spacer(modifier = Modifier.height(12.dp))
                    val blocks = remember(announcement.message) {
                        parseAnnouncementBlocks(announcement.message)
                    }
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .weight(1f, fill = false)
                            .heightIn(max = 320.dp)
                            .verticalScroll(rememberScrollState()),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        blocks.forEach { block ->
                            when (block) {
                                is AnnouncementRichBlock.Hr -> {
                                    HorizontalDivider(
                                        color = scheme.outlineVariant,
                                        modifier = Modifier.padding(vertical = 4.dp)
                                    )
                                }
                                is AnnouncementRichBlock.Code -> {
                                    Box(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .clip(RoundedCornerShape(10.dp))
                                            .background(scheme.surfaceVariant.copy(alpha = 0.6f))
                                            .border(1.dp, scheme.outlineVariant, RoundedCornerShape(10.dp))
                                            .padding(10.dp)
                                    ) {
                                        Text(
                                            text = block.content,
                                            color = scheme.onSurface,
                                            fontFamily = FontFamily.Monospace,
                                            fontSize = 12.5.sp,
                                            lineHeight = 19.sp
                                        )
                                    }
                                }
                                is AnnouncementRichBlock.Heading -> {
                                    val fontSize = when (block.level) {
                                        1 -> 18.sp
                                        2 -> 16.5.sp
                                        else -> 15.5.sp
                                    }
                                    Text(
                                        text = buildAnnouncementAnnotatedString(
                                            raw = block.raw,
                                            baseColor = scheme.onSurface,
                                            strongColor = scheme.onSurface,
                                            linkColor = scheme.primary
                                        ),
                                        color = scheme.onSurface,
                                        fontSize = fontSize,
                                        fontWeight = FontWeight.Bold,
                                        lineHeight = fontSize * 1.38f,
                                        textAlign = block.align
                                    )
                                }
                                is AnnouncementRichBlock.Quote -> {
                                    Row(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .clip(RoundedCornerShape(8.dp))
                                            .background(scheme.primary.copy(alpha = 0.1f))
                                            .padding(horizontal = 10.dp, vertical = 6.dp)
                                    ) {
                                        Box(
                                            modifier = Modifier
                                                .width(3.dp)
                                                .height(20.dp)
                                                .background(scheme.primary, RoundedCornerShape(2.dp))
                                        )
                                        Spacer(modifier = Modifier.width(8.dp))
                                        Text(
                                            text = buildAnnouncementAnnotatedString(
                                                raw = block.raw,
                                                baseColor = scheme.onSurface,
                                                strongColor = scheme.onSurface,
                                                linkColor = scheme.primary
                                            ),
                                            color = scheme.onSurface,
                                            fontSize = 14.5.sp,
                                            lineHeight = 22.sp,
                                            modifier = Modifier.weight(1f)
                                        )
                                    }
                                }
                                is AnnouncementRichBlock.ListBlock -> {
                                    Column(
                                        verticalArrangement = Arrangement.spacedBy(4.dp),
                                        modifier = Modifier.padding(start = 4.dp)
                                    ) {
                                        block.items.forEachIndexed { idx, itemRaw ->
                                            Row(modifier = Modifier.fillMaxWidth()) {
                                                Text(
                                                    text = if (block.ordered) "${idx + 1}. " else "• ",
                                                    color = scheme.onSurfaceVariant,
                                                    fontSize = 15.sp,
                                                    lineHeight = 23.sp
                                                )
                                                Text(
                                                    text = buildAnnouncementAnnotatedString(
                                                        raw = itemRaw,
                                                        baseColor = scheme.onSurfaceVariant,
                                                        strongColor = scheme.onSurface,
                                                        linkColor = scheme.primary
                                                    ),
                                                    color = scheme.onSurfaceVariant,
                                                    fontSize = 15.sp,
                                                    lineHeight = 23.sp,
                                                    modifier = Modifier.weight(1f)
                                                )
                                            }
                                        }
                                    }
                                }
                                is AnnouncementRichBlock.Paragraph -> {
                                    Text(
                                        text = buildAnnouncementAnnotatedString(
                                            raw = block.raw,
                                            baseColor = scheme.onSurfaceVariant,
                                            strongColor = scheme.onSurface,
                                            linkColor = scheme.primary
                                        ),
                                        color = scheme.onSurfaceVariant,
                                        fontSize = 15.sp,
                                        lineHeight = 23.sp,
                                        textAlign = block.align,
                                        modifier = Modifier.fillMaxWidth()
                                    )
                                }
                            }
                        }
                    }
                }

                Spacer(modifier = Modifier.height(22.dp))

                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    if (hasCta) {
                        Button(
                            onClick = {
                                runCatching {
                                    val intent = Intent(Intent.ACTION_VIEW, Uri.parse(announcement.cta_url.trim()))
                                    context.startActivity(intent)
                                }
                                if (announcement.dismissible) onDismiss()
                            },
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(48.dp),
                            shape = RoundedCornerShape(12.dp)
                        ) {
                            Text(
                                text = announcement.cta_text,
                                fontWeight = FontWeight.SemiBold,
                                fontSize = 15.sp
                            )
                            Spacer(modifier = Modifier.width(6.dp))
                            Icon(
                                imageVector = Icons.AutoMirrored.Filled.OpenInNew,
                                contentDescription = null,
                                modifier = Modifier.size(16.dp)
                            )
                        }
                    }

                    if (announcement.dismissible) {
                        if (hasCta) {
                            OutlinedButton(
                                onClick = onDismiss,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .height(46.dp),
                                shape = RoundedCornerShape(12.dp)
                            ) {
                                Text(
                                    text = stringResource(R.string.ok),
                                    fontWeight = FontWeight.Medium,
                                    fontSize = 14.sp
                                )
                            }
                        } else {
                            Button(
                                onClick = onDismiss,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .height(48.dp),
                                shape = RoundedCornerShape(12.dp)
                            ) {
                                Text(
                                    text = stringResource(R.string.ok),
                                    fontWeight = FontWeight.SemiBold,
                                    fontSize = 15.sp
                                )
                            }
                        }
                    }
                }
            }
        }
        }

        // Studio signature
        Text(
            text = "yesolve studio",
            color = scheme.outline.copy(alpha = 0.7f),
            fontSize = 11.sp,
            fontFamily = FontFamily.Monospace,
            modifier = Modifier.align(Alignment.CenterHorizontally)
        )
        }
    }
}

private fun isAllowedAnnouncementUrl(raw: String): Boolean {
    val uri = runCatching { Uri.parse(raw.trim()) }.getOrNull() ?: return false
    val scheme = uri.scheme?.lowercase() ?: return false
    return scheme == "https" || scheme == "http"
}

private sealed class AnnouncementRichBlock {
    data class Heading(val level: Int, val raw: String, val align: TextAlign? = null) : AnnouncementRichBlock()
    data class Paragraph(val raw: String, val align: TextAlign? = null) : AnnouncementRichBlock()
    data class Quote(val raw: String) : AnnouncementRichBlock()
    data class ListBlock(val ordered: Boolean, val items: List<String>) : AnnouncementRichBlock()
    data class Code(val content: String) : AnnouncementRichBlock()
    data object Hr : AnnouncementRichBlock()
}

private fun decodeAnnouncementEntities(text: String): String = text
    .replace("&nbsp;", " ", ignoreCase = true)
    .replace("&amp;", "&", ignoreCase = true)
    .replace("&lt;", "<", ignoreCase = true)
    .replace("&gt;", ">", ignoreCase = true)
    .replace("&quot;", "\"", ignoreCase = true)
    .replace("&#39;", "'", ignoreCase = true)

private fun parseCssColor(raw: String?): Color? {
    val value = raw?.trim()?.lowercase() ?: return null
    if (value.contains("url(") || value.contains("javascript:")) return null
    val named = when (value) {
        "white" -> "#ffffff"
        "black" -> "#000000"
        "red" -> "#ef4444"
        "green" -> "#22c55e"
        "blue" -> "#3b82f6"
        "yellow", "gold" -> "#fbbf24"
        "orange" -> "#f97316"
        "gray", "grey" -> "#94a3b8"
        else -> value
    }
    if (named.startsWith("#")) {
        val hex = named.removePrefix("#")
        val normalized = when (hex.length) {
            3 -> "FF${hex[0]}${hex[0]}${hex[1]}${hex[1]}${hex[2]}${hex[2]}"
            6 -> "FF$hex"
            8 -> hex
            else -> return null
        }
        return runCatching { Color(normalized.toLong(16)) }.getOrNull()
    }
    return null
}

private fun parseAnnouncementBlocks(raw: String): List<AnnouncementRichBlock> {
    val cleaned = raw
        .replace("\r\n", "\n")
        .replace(Regex("<script[\\s\\S]*?</script>", RegexOption.IGNORE_CASE), "")
        .replace(Regex("<style[\\s\\S]*?</style>", RegexOption.IGNORE_CASE), "")
        .replace(Regex("</(p|div|h[1-4]|li|blockquote|ul|ol|pre)>", RegexOption.IGNORE_CASE), "\n</$1>\n")
        .replace(Regex("<hr\\s*/?>", RegexOption.IGNORE_CASE), "\n---\n")

    val codeBlocks = mutableListOf<String>()
    var withCode = Regex("```[\\w-]*\\n([\\s\\S]*?)```").replace(cleaned) { m ->
        val idx = codeBlocks.size
        codeBlocks.add(m.groupValues[1].trimEnd('\n'))
        "\n\u0000CODE${idx}\u0000\n"
    }
    withCode = Regex("<pre[^>]*>([\\s\\S]*?)</pre>", RegexOption.IGNORE_CASE).replace(withCode) { m ->
        val idx = codeBlocks.size
        val inner = m.groupValues[1].replace(Regex("</?code[^>]*>", RegexOption.IGNORE_CASE), "")
        codeBlocks.add(decodeAnnouncementEntities(inner).trim())
        "\n\u0000CODE${idx}\u0000\n"
    }

    val blocks = mutableListOf<AnnouncementRichBlock>()
    val paraLines = mutableListOf<String>()
    var listOrdered: Boolean? = null
    val listItems = mutableListOf<String>()

    fun flushPara() {
        if (paraLines.isEmpty()) return
        val joined = paraLines.joinToString("\n").trim()
        paraLines.clear()
        if (joined.isBlank()) return
        val alignMatch = Regex("text-align\\s*:\\s*(center|right|left)", RegexOption.IGNORE_CASE).find(joined)
        val align = when (alignMatch?.groupValues?.get(1)?.lowercase()) {
            "center" -> TextAlign.Center
            "right" -> TextAlign.End
            "left" -> TextAlign.Start
            else -> null
        }
        val unwrapped = joined
            .replace(Regex("^</?(p|div)[^>]*>", RegexOption.IGNORE_CASE), "")
            .replace(Regex("</(p|div)>$", RegexOption.IGNORE_CASE), "")
            .trim()
        if (unwrapped.isNotBlank()) {
            blocks.add(AnnouncementRichBlock.Paragraph(unwrapped, align))
        }
    }

    fun flushList() {
        val ordered = listOrdered ?: return
        if (listItems.isNotEmpty()) {
            blocks.add(AnnouncementRichBlock.ListBlock(ordered, listItems.toList()))
            listItems.clear()
        }
        listOrdered = null
    }

    val codeRegex = Regex("^\\u0000CODE(\\d+)\\u0000$")
    val hrRegex = Regex("^(-{3,}|\\*{3,}|_{3,})$")
    val htmlHeadingRegex = Regex("^<h([1-4])[^>]*>([\\s\\S]*?)(?:</h\\1>)?$", RegexOption.IGNORE_CASE)
    val mdHeadingRegex = Regex("^(#{1,4})\\s+(.+)$")
    val htmlQuoteRegex = Regex("^<blockquote[^>]*>([\\s\\S]*?)(?:</blockquote>)?$", RegexOption.IGNORE_CASE)
    val mdQuoteRegex = Regex("^>\\s?(.*)$")
    val htmlLiRegex = Regex("^<li[^>]*>([\\s\\S]*?)(?:</li>)?$", RegexOption.IGNORE_CASE)
    val ulRegex = Regex("^[-*•]\\s+(.+)$")
    val olRegex = Regex("^\\d+\\.\\s+(.+)$")
    val structuralTagOnly = Regex("^</?(ul|ol|p|div|blockquote|h[1-4]|li)>$", RegexOption.IGNORE_CASE)

    for (line in withCode.split("\n")) {
        val trimmed = line.trim()
        if (trimmed.isEmpty() || structuralTagOnly.matches(trimmed)) {
            if (trimmed.isEmpty()) { flushPara(); flushList() }
            continue
        }
        codeRegex.matchEntire(trimmed)?.let { m ->
            flushPara(); flushList()
            blocks.add(AnnouncementRichBlock.Code(codeBlocks.getOrElse(m.groupValues[1].toInt()) { "" }))
            continue
        }
        if (hrRegex.matches(trimmed)) {
            flushPara(); flushList()
            blocks.add(AnnouncementRichBlock.Hr)
            continue
        }
        htmlHeadingRegex.matchEntire(trimmed)?.let { m ->
            flushPara(); flushList()
            blocks.add(AnnouncementRichBlock.Heading(m.groupValues[1].toInt(), m.groupValues[2]))
            continue
        }
        mdHeadingRegex.matchEntire(trimmed)?.let { m ->
            flushPara(); flushList()
            blocks.add(AnnouncementRichBlock.Heading(m.groupValues[1].length, m.groupValues[2]))
            continue
        }
        htmlQuoteRegex.matchEntire(trimmed)?.let { m ->
            flushPara(); flushList()
            blocks.add(AnnouncementRichBlock.Quote(m.groupValues[1]))
            continue
        }
        mdQuoteRegex.matchEntire(trimmed)?.let { m ->
            flushPara(); flushList()
            blocks.add(AnnouncementRichBlock.Quote(m.groupValues[1]))
            continue
        }
        htmlLiRegex.matchEntire(trimmed)?.let { m ->
            flushPara()
            if (listOrdered == null) listOrdered = false
            listItems.add(m.groupValues[1])
            continue
        }
        ulRegex.matchEntire(trimmed)?.let { m ->
            flushPara()
            if (listOrdered == true) flushList()
            listOrdered = false
            listItems.add(m.groupValues[1])
            continue
        }
        olRegex.matchEntire(trimmed)?.let { m ->
            flushPara()
            if (listOrdered == false) flushList()
            listOrdered = true
            listItems.add(m.groupValues[1])
            continue
        }
        flushList()
        paraLines.add(line)
    }
    flushPara()
    flushList()
    return blocks
}

private data class InlineFrame(
    val tag: String,
    val bold: Boolean = false,
    val italic: Boolean = false,
    val underline: Boolean = false,
    val strike: Boolean = false,
    val code: Boolean = false,
    val mark: Boolean = false,
    val color: Color? = null,
    val background: Color? = null,
    val href: String? = null
)

private fun normalizeInlineMarkdown(raw: String): String {
    val htmlTokens = mutableListOf<String>()
    val masked = Regex("</?[a-zA-Z][^>]*>").replace(raw) { m ->
        val idx = htmlTokens.size
        htmlTokens.add(m.value)
        "\u0000T${idx}\u0000"
    }
    var out = masked
        .replace(Regex("`([^`\\n]+)`"), "<code>$1</code>")
        .replace(Regex("\\[([^\\]]+)\\]\\((https?://[^\\s)]+)\\)"), "<a href=\"$2\">$1</a>")
        .replace(Regex("\\*\\*([^*]+)\\*\\*"), "<strong>$1</strong>")
        .replace(Regex("__([^_]+)__"), "<strong>$1</strong>")
        .replace(Regex("~~([^~]+)~~"), "<del>$1</del>")
        .replace(Regex("==([^=]+)=="), "<mark>$1</mark>")
        .replace(Regex("(^|[^*])\\*([^*\\n]+)\\*(?!\\*)"), "$1<em>$2</em>")
    out = Regex("\\u0000T(\\d+)\\u0000").replace(out) { m ->
        htmlTokens.getOrElse(m.groupValues[1].toInt()) { "" }
    }
    return out
}

private fun buildAnnouncementAnnotatedString(
    raw: String,
    baseColor: Color,
    strongColor: Color,
    linkColor: Color
): AnnotatedString {
    val html = normalizeInlineMarkdown(raw)
        .replace(Regex("<script[\\s\\S]*?</script>", RegexOption.IGNORE_CASE), "")
        .replace(Regex("<style[\\s\\S]*?</style>", RegexOption.IGNORE_CASE), "")
        .replace(Regex("<br\\s*/?>", RegexOption.IGNORE_CASE), "\n")

    val stack = mutableListOf<InlineFrame>()
    val tokenRegex = Regex("<(/?)([a-zA-Z0-9]+)([^>]*)>|([^<]+)")
    val styleRegex = Regex("style\\s*=\\s*[\"']([^\"']+)[\"']", RegexOption.IGNORE_CASE)
    val hrefRegex = Regex("href\\s*=\\s*[\"']([^\"']+)[\"']", RegexOption.IGNORE_CASE)
    val colorAttrRegex = Regex("\\bcolor\\s*=\\s*[\"']([^\"']+)[\"']", RegexOption.IGNORE_CASE)

    return buildAnnotatedString {
        for (m in tokenRegex.findAll(html)) {
            val textPart = m.groupValues[4]
            if (textPart.isNotEmpty()) {
                val decoded = decodeAnnouncementEntities(textPart)
                val bold = stack.any { it.bold }
                val italic = stack.any { it.italic }
                val underline = stack.any { it.underline }
                val strike = stack.any { it.strike }
                val code = stack.any { it.code }
                val mark = stack.any { it.mark }
                val customColor = stack.lastOrNull { it.color != null }?.color
                val customBg = stack.lastOrNull { it.background != null }?.background
                val href = stack.lastOrNull { it.href != null }?.href

                val deco = when {
                    underline && strike -> TextDecoration.combine(listOf(TextDecoration.Underline, TextDecoration.LineThrough))
                    underline -> TextDecoration.Underline
                    strike -> TextDecoration.LineThrough
                    else -> null
                }
                val finalColor = customColor
                    ?: if (href != null) linkColor
                    else if (mark) Color(0xFFFDE68A)
                    else if (bold) strongColor
                    else baseColor
                val finalBg = customBg
                    ?: if (mark) Color(0x3DFBBF24)
                    else if (code) Color(0x2E94A3B8)
                    else Color.Unspecified

                val spanStyle = SpanStyle(
                    color = finalColor,
                    background = finalBg,
                    fontWeight = if (bold) FontWeight.Bold else null,
                    fontStyle = if (italic) FontStyle.Italic else null,
                    fontFamily = if (code) FontFamily.Monospace else null,
                    textDecoration = deco
                )

                val start = length
                append(decoded)
                val end = length
                if (href != null) {
                    addLink(
                        url = LinkAnnotation.Url(
                            url = href,
                            styles = TextLinkStyles(style = spanStyle)
                        ),
                        start = start,
                        end = end
                    )
                } else {
                    addStyle(spanStyle, start, end)
                }
                continue
            }

            val isClosing = m.groupValues[1] == "/"
            val tag = m.groupValues[2].lowercase()
            val attrs = m.groupValues[3]
            if (isClosing) {
                val idx = stack.indexOfLast { it.tag == tag }
                if (idx >= 0) stack.removeAt(idx)
                continue
            }
            if (attrs.trim().endsWith("/")) continue

            var textColor: Color? = null
            var bgColor: Color? = null
            styleRegex.find(attrs)?.groupValues?.get(1)?.split(";")?.forEach { decl ->
                val colon = decl.indexOf(':')
                if (colon > 0) {
                    val prop = decl.substring(0, colon).trim().lowercase()
                    val v = decl.substring(colon + 1).trim()
                    if (prop == "color") textColor = parseCssColor(v)
                    if (prop == "background" || prop == "background-color") bgColor = parseCssColor(v)
                }
            }
            if (textColor == null) {
                colorAttrRegex.find(attrs)?.groupValues?.get(1)?.let { textColor = parseCssColor(it) }
            }
            val href = if (tag == "a") {
                hrefRegex.find(attrs)?.groupValues?.get(1)?.trim()?.takeIf { isAllowedAnnouncementUrl(it) }
            } else null

            stack.add(
                InlineFrame(
                    tag = tag,
                    bold = tag == "b" || tag == "strong",
                    italic = tag == "i" || tag == "em",
                    underline = tag == "u" || href != null,
                    strike = tag == "s" || tag == "del",
                    code = tag == "code",
                    mark = tag == "mark",
                    color = textColor,
                    background = bgColor,
                    href = href
                )
            )
        }
    }
}
