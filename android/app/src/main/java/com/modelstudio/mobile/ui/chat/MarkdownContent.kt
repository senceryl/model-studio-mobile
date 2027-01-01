package com.modelstudio.mobile.ui.chat

import com.modelstudio.mobile.uiText

import android.graphics.BitmapFactory
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material3.*
import com.modelstudio.mobile.ui.theme.IdeIcons
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.LinkAnnotation
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextLinkStyles
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withLink
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.modelstudio.mobile.ui.theme.IdeSemanticColors
import kotlinx.coroutines.delay
import java.io.File

private sealed class MdBlock {
    data class Heading(val level: Int, val text: String) : MdBlock()
    data class CodeBlock(val language: String, val code: String) : MdBlock()
    data class ImageBlock(val alt: String, val src: String) : MdBlock()
    data class BulletItem(val marker: String, val text: String) : MdBlock()
    data class Quote(val text: String) : MdBlock()
    data object Divider : MdBlock()
    data class Paragraph(val text: String) : MdBlock()
}

@Composable
private fun headingStyle(level: Int) = when (level) {
    1 -> MaterialTheme.typography.titleLarge
    2 -> MaterialTheme.typography.titleMedium
    else -> MaterialTheme.typography.titleSmall
}

@Composable
fun MarkdownContent(
    markdown: String,
    modifier: Modifier = Modifier,
    textColor: Color = MaterialTheme.colorScheme.onSurface,
    workspacePath: String = "",
    onLinkClick: (String) -> Unit = {},
    onImageClick: (alt: String, resolvedPath: String) -> Unit = { _, path -> onLinkClick(path) },
) {
    val blocks = remember(markdown) { parseMarkdownBlocks(markdown) }
    val primaryColor = MaterialTheme.colorScheme.primary
    val inlineCodeBg = IdeSemanticColors.InlineCodeBg

    SelectionContainer {
        Column(
            modifier = modifier,
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            blocks.forEach { block ->
                when (block) {
                    is MdBlock.Heading -> {
                        val style = headingStyle(block.level)
                        Text(
                            text = parseInlineMarkdown(block.text, primaryColor, inlineCodeBg, onLinkClick),
                            style = style,
                            fontWeight = FontWeight.Bold,
                            color = textColor,
                            modifier = Modifier.padding(top = 4.dp),
                        )
                    }
                    is MdBlock.CodeBlock -> {
                        if (block.language.lowercase() in setOf("math", "latex", "tex")) LocalMath(block.code, textColor)
                        else CodeBlockCard(language = block.language, code = block.code)
                    }
                    is MdBlock.ImageBlock -> {
                        MarkdownInlineImageCard(
                            alt = block.alt,
                            src = block.src,
                            workspacePath = workspacePath,
                            onImageClick = onImageClick,
                            onFallbackLinkClick = onLinkClick,
                        )
                    }
                    is MdBlock.BulletItem -> {
                        Row(
                            modifier = Modifier.fillMaxWidth().padding(start = 4.dp),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            Text(
                                text = block.marker,
                                style = MaterialTheme.typography.bodyMedium,
                                fontWeight = FontWeight.Bold,
                                color = primaryColor,
                            )
                            Text(
                                text = parseInlineMarkdown(block.text, primaryColor, inlineCodeBg, onLinkClick),
                                style = MaterialTheme.typography.bodyMedium,
                                lineHeight = 22.sp,
                                color = textColor,
                                modifier = Modifier.weight(1f),
                            )
                        }
                    }
                    is MdBlock.Quote -> {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(8.dp))
                                .background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.5f))
                                .padding(horizontal = 10.dp, vertical = 8.dp),
                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                        ) {
                            Box(
                                modifier = Modifier
                                    .width(3.dp)
                                    .heightIn(min = 18.dp)
                                    .background(primaryColor, RoundedCornerShape(2.dp)),
                            )
                            Text(
                                text = parseInlineMarkdown(block.text, primaryColor, inlineCodeBg, onLinkClick),
                                style = MaterialTheme.typography.bodyMedium,
                                fontStyle = FontStyle.Italic,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.weight(1f),
                            )
                        }
                    }
                    is MdBlock.Divider -> {
                        HorizontalDivider(
                            color = MaterialTheme.colorScheme.outlineVariant,
                            modifier = Modifier.padding(vertical = 4.dp),
                        )
                    }
                    is MdBlock.Paragraph -> {
                        val action = standaloneLink(block.text)
                        if (action != null) {
                            androidx.compose.foundation.text.selection.DisableSelection {
                                FilledTonalButton(onClick={onLinkClick(action.target)},modifier=Modifier.heightIn(min=48.dp)) {
                                    Text(action.label)
                                }
                            }
                        } else if (hasInlineMath(block.text)) LocalMath(block.text, textColor, display = false)
                        else Text(
                            text = parseInlineMarkdown(block.text, primaryColor, inlineCodeBg, onLinkClick),
                            style = MaterialTheme.typography.bodyMedium,
                            lineHeight = 22.sp,
                            color = textColor,
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun MarkdownInlineImageCard(
    alt: String,
    src: String,
    workspacePath: String,
    onImageClick: (alt: String, resolvedPath: String) -> Unit,
    onFallbackLinkClick: (String) -> Unit,
) {
    val resolvedFile = remember(src, workspacePath) {
        val clean = src.trim().removePrefix("file:///").let {
            if (src.trim().startsWith("file:///")) "/$it" else src.trim().removePrefix("file://")
        }
        File(clean).takeIf { it.exists() && it.isFile }
            ?: workspacePath.takeIf { it.isNotBlank() }?.let { ws ->
                File(ws, clean).takeIf { it.exists() && it.isFile }
            }
    }
    val bmp = remember(resolvedFile?.absolutePath) {
        resolvedFile?.let { f ->
            runCatching {
                val opts = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                BitmapFactory.decodeFile(f.absolutePath, opts)
                val maxDim = maxOf(opts.outWidth, opts.outHeight)
                val sample = if (maxDim > 1440) (maxDim / 1440).coerceAtLeast(1) else 1
                val decOpts = BitmapFactory.Options().apply { inSampleSize = sample }
                BitmapFactory.decodeFile(f.absolutePath, decOpts)?.asImageBitmap()
            }.getOrNull()
        }
    }

    if (bmp != null && resolvedFile != null) {
        Surface(
            shape = RoundedCornerShape(14.dp),
            color = MaterialTheme.colorScheme.surfaceContainer,
            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
            modifier = Modifier
                .fillMaxWidth()
                .clickable { onImageClick(alt.ifBlank { resolvedFile.name }, resolvedFile.absolutePath) },
        ) {
            Column {
                Image(
                    bitmap = bmp,
                    contentDescription = alt.ifBlank { resolvedFile.name },
                    contentScale = ContentScale.FillWidth,
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(max = 280.dp),
                )
                Row(
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 10.dp, vertical = 6.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = alt.ifBlank { resolvedFile.name },
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f),
                    )
                    Text(
                        text = uiText("Büyüt"),
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.primary,
                        fontWeight = FontWeight.SemiBold,
                    )
                }
            }
        }
    } else {
        Surface(
            onClick = { onFallbackLinkClick(src) },
            shape = RoundedCornerShape(10.dp),
            color = MaterialTheme.colorScheme.surfaceContainerHigh,
            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
        ) {
            Row(
                modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                Icon(IdeIcons.Image, contentDescription = null, modifier = Modifier.size(15.dp), tint = MaterialTheme.colorScheme.primary)
                Text(
                    text = alt.ifBlank { src.substringAfterLast('/') },
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.primary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}

@Composable
private fun CodeBlockCard(language: String, code: String) {
    val clipboard = LocalClipboardManager.current
    var copied by remember { mutableStateOf(false) }

    LaunchedEffect(copied) {
        if (copied) {
            delay(1800)
            copied = false
        }
    }

    Surface(
        shape = RoundedCornerShape(12.dp),
        color = IdeSemanticColors.CodeSurface,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(IdeSemanticColors.CodeHeader)
                    .padding(horizontal = 12.dp, vertical = 6.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    modifier = Modifier.weight(1f),
                    maxLines = 1, overflow = TextOverflow.Ellipsis,
                    text = language.ifBlank { uiText("kod") }.lowercase(),
                    style = MaterialTheme.typography.labelSmall,
                    fontFamily = FontFamily.Monospace,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                com.modelstudio.mobile.ui.preview.PreviewButton(language, code)
                TextButton(
                    onClick = {
                        clipboard.setText(AnnotatedString(code))
                        copied = true
                    },
                    contentPadding = PaddingValues(horizontal = 8.dp, vertical = 0.dp),
                    modifier = Modifier.height(28.dp),
                ) {
                    Icon(
                        if (copied) Icons.Default.Check else IdeIcons.ContentCopy,
                        contentDescription = uiText("Kopyala"),
                        modifier = Modifier.size(14.dp),
                        tint = if (copied) IdeSemanticColors.QuotaHigh else MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Spacer(Modifier.width(4.dp))
                    Text(
                        text = if (copied) uiText("Kopyalandı") else uiText("Kopyala"),
                        style = MaterialTheme.typography.labelSmall,
                        color = if (copied) IdeSemanticColors.QuotaHigh else MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState())
                    .padding(12.dp),
            ) {
                Text(
                    text = code,
                    style = MaterialTheme.typography.bodySmall,
                    fontFamily = FontFamily.Monospace,
                    lineHeight = 19.sp,
                    color = Color(0xFFF6F4ED),
                )
            }
        }
    }
}

private fun parseMarkdownBlocks(input: String): List<MdBlock> {
    val lines = input.replace("\r\n", "\n").split("\n")
    val out = mutableListOf<MdBlock>()
    val para = mutableListOf<String>()

    fun flushPara() {
        if (para.isNotEmpty()) {
            out.add(MdBlock.Paragraph(para.joinToString("\n").trim()))
            para.clear()
        }
    }

    var i = 0
    while (i < lines.size) {
        val raw = lines[i]
        val trimmed = raw.trim()

        val delimiter = when {
            trimmed.startsWith("$$") -> "$$"
            trimmed.startsWith("\\[") -> "\\]"
            else -> null
        }
        if (delimiter != null) {
            val end = if (trimmed.length >= 4 && trimmed.endsWith(delimiter)) i
                else (i + 1 until minOf(i + 120, lines.size)).firstOrNull { lines[it].trimEnd().endsWith(delimiter) }
            if (end != null) {
                flushPara()
                val formula = lines.subList(i, end + 1).joinToString("\n").trim().drop(2).dropLast(2).trim()
                out.add(MdBlock.CodeBlock("math", formula))
                i = end + 1
                continue
            }
        }

        // Fenced code block (gracefully handles unclosed streaming blocks too)
        if (trimmed.startsWith("```")) {
            flushPara()
            val lang = trimmed.removePrefix("```").trim()
            val codeLines = mutableListOf<String>()
            i++
            while (i < lines.size && !lines[i].trim().startsWith("```")) {
                codeLines.add(lines[i])
                i++
            }
            if (i < lines.size && lines[i].trim().startsWith("```")) {
                i++
            }
            out.add(MdBlock.CodeBlock(lang, codeLines.joinToString("\n")))
            continue
        }

        if (trimmed.isEmpty()) {
            flushPara()
            i++
            continue
        }

        // Horizontal rule
        if (trimmed == "---" || trimmed == "***" || trimmed == "___") {
            flushPara()
            out.add(MdBlock.Divider)
            i++
            continue
        }

        // Heading
        val headingMatch = Regex("^(#{1,4})\\s+(.+)$").find(trimmed)
        if (headingMatch != null) {
            flushPara()
            out.add(MdBlock.Heading(headingMatch.groupValues[1].length, headingMatch.groupValues[2]))
            i++
            continue
        }

        // Markdown image: ![alt](src)
        val imgMatch = Regex("^!\\[(.*?)\\]\\((.+?)\\)$").find(trimmed)
        if (imgMatch != null) {
            flushPara()
            out.add(MdBlock.ImageBlock(imgMatch.groupValues[1].trim(), imgMatch.groupValues[2].trim()))
            i++
            continue
        }

        // Blockquote
        if (trimmed.startsWith("> ")) {
            flushPara()
            out.add(MdBlock.Quote(trimmed.removePrefix("> ")))
            i++
            continue
        }

        // Unordered bullet
        val bulletMatch = Regex("^[-*•]\\s+(.+)$").find(trimmed)
        if (bulletMatch != null) {
            flushPara()
            out.add(MdBlock.BulletItem("•", bulletMatch.groupValues[1]))
            i++
            continue
        }

        // Ordered list
        val numMatch = Regex("^(\\d+\\.)\\s+(.+)$").find(trimmed)
        if (numMatch != null) {
            flushPara()
            out.add(MdBlock.BulletItem(numMatch.groupValues[1], numMatch.groupValues[2]))
            i++
            continue
        }

        para.add(raw)
        i++
    }
    flushPara()
    return out
}

private fun parseInlineMarkdown(
    text: String,
    linkColor: Color,
    inlineCodeBg: Color,
    onLinkClick: (String) -> Unit,
): AnnotatedString = buildAnnotatedString {
    var i = 0
    val n = text.length
    fun link(label:String,target:String) {
        val annotation = LinkAnnotation.Clickable(target,TextLinkStyles(style=SpanStyle(
            color=linkColor,fontWeight=FontWeight.Medium,textDecoration=TextDecoration.Underline
        ))) { onLinkClick(target) }
        withLink(annotation) { append(label) }
    }
    while (i < n) {
        // Inline code: `code`
        if (text[i] == '`') {
            val end = text.indexOf('`', i + 1)
            if (end > i + 1) {
                val code = text.substring(i+1,end)
                if (fileMention.matches(code) || webLinkAt(code,0)==code) {
                    link(code,code)
                    i=end+1
                    continue
                }
                withStyle(
                    SpanStyle(
                        fontFamily = FontFamily.Monospace,
                        background = inlineCodeBg,
                        fontSize = 13.sp,
                    )
                ) {
                    append(" ${text.substring(i + 1, end)} ")
                }
                i = end + 1
                continue
            }
        }
        // Bold: **text**
        if (i + 1 < n && text[i] == '*' && text[i + 1] == '*') {
            val end = text.indexOf("**", i + 2)
            if (end > i + 2) {
                withStyle(SpanStyle(fontWeight = FontWeight.Bold)) {
                    append(parseInlineMarkdown(text.substring(i + 2, end),linkColor,inlineCodeBg,onLinkClick))
                }
                i = end + 2
                continue
            }
        }
        // Italic: *text*
        if (text[i] == '*' && (i + 1 < n && text[i + 1] != ' ')) {
            val end = text.indexOf('*', i + 1)
            if (end > i + 1) {
                withStyle(SpanStyle(fontStyle = FontStyle.Italic)) {
                    append(parseInlineMarkdown(text.substring(i + 1, end),linkColor,inlineCodeBg,onLinkClick))
                }
                i = end + 1
                continue
            }
        }
        if (text[i] == '[') {
            val value = messageLinkAt(text,i)
            if (value != null) {
                link(value.label,value.target)
                i=value.end
                continue
            }
        }
        if (i==0 || text[i-1].isWhitespace() || text[i-1] in "(<") {
            val url=webLinkAt(text,i)
            if (url!=null) {
                link(url,url)
                i+=url.length
                continue
            }
            val match=fileMention.matchAt(text,i)
            if (match!=null && (match.range.last+1==n || text[match.range.last+1] in ".,;:!? )>\n\t")) {
                link(match.value,match.value)
                i=match.range.last+1
                continue
            }
        }
        append(text[i])
        i++
    }
}
