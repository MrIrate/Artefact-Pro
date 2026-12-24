package com.chethan616.clearpdf.ui

import android.content.ActivityNotFoundException
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.widget.Toast
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import com.chethan616.clearpdf.R
import com.chethan616.clearpdf.ui.glass.GlassDialog
import com.chethan616.clearpdf.ui.home.scannedWebLink
import com.chethan616.clearpdf.ui.theme.clear
import java.net.URI

internal fun previewAddress(text: String): String? = scannedWebLink(text)?.takeIf {
    URI(it).rawUserInfo == null && it.none { ch -> Character.getType(ch) == Character.FORMAT.toInt() }
}

private val webAddress = Regex("""\bhttps?://[^\s<>"“”]+""", RegexOption.IGNORE_CASE)

private data class MarkdownWebLink(val label: IntRange, val source: IntRange, val url: String)

internal fun noteWebLinks(text: String): List<Pair<IntRange, String>> {
    val markdownLinks = mutableListOf<MarkdownWebLink>()
    var at = 0
    // shortcut: plain single-line labels and unescaped destinations only; use a Markdown parser for richer syntax.
    while (at < text.length) {
        if (text[at] != '[') {
            at++
            continue
        }

        val start = at
        var closeLabel = at + 1
        while (closeLabel < text.length && text[closeLabel] != ']' &&
            text[closeLabel] != '[' && text[closeLabel] != '\n' && text[closeLabel] != '\r'
        ) closeLabel++
        if (closeLabel == text.length || text[closeLabel] == '[') {
            at = if (closeLabel < text.length) closeLabel else text.length
            continue
        }
        if (closeLabel == start + 1 || closeLabel + 2 >= text.length || text[closeLabel + 1] != '(') {
            at = closeLabel + 1
            continue
        }

        val destinationStart = closeLabel + 2
        if (!text.regionMatches(destinationStart, "http://", 0, 7, ignoreCase = true) &&
            !text.regionMatches(destinationStart, "https://", 0, 8, ignoreCase = true)
        ) {
            at = closeLabel + 1
            continue
        }

        var end = destinationStart
        var depth = 0
        while (end < text.length) {
            when (text[end]) {
                '(' -> depth++
                ')' -> if (depth == 0) break else depth--
                '[', '\n', '\r', '<', '>', ' ', '\t' -> break
            }
            end++
        }
        if (end == text.length || text[end] != ')' || depth != 0) {
            at = end
            continue
        }

        val candidate = text.substring(destinationStart, end)
        markdownLinks += MarkdownWebLink(
            label = (start + 1 until closeLabel),
            source = (start until end + 1),
            url = previewAddress(candidate).orEmpty(),
        )
        at = end + 1
    }

    val links = markdownLinks.filter { it.url.isNotEmpty() && (it.source.first == 0 || text[it.source.first - 1] != '!') }
        .map { it.label to it.url }.toMutableList()
    var markdownAt = 0
    webAddress.findAll(text).forEach { match ->
        while (markdownAt < markdownLinks.size && markdownLinks[markdownAt].source.last < match.range.first) markdownAt++
        if (markdownAt < markdownLinks.size && markdownLinks[markdownAt].source.first <= match.range.first) return@forEach
        var candidate = match.value.trimEnd('.', ',', ';', ':', '!', '?', '\'', '’')
        val unmatched = (candidate.count { it == ')' } - candidate.count { it == '(' }).coerceAtLeast(0)
        candidate = candidate.dropLast(minOf(unmatched, candidate.takeLastWhile { it == ')' }.length))
        previewAddress(candidate)?.let { links += (match.range.first until match.range.first + candidate.length) to it }
    }
    return links.sortedBy { it.first.first }
}

/** Open a previously validated web address through Android. */
internal fun openWebLink(context: Context, url: String, chooseApp: Boolean = false): Boolean {
    val intent = Intent(Intent.ACTION_VIEW, Uri.parse(url)).addCategory(Intent.CATEGORY_BROWSABLE)
    return try {
        context.startActivity(if (chooseApp) Intent.createChooser(intent, null) else intent)
        true
    } catch (_: ActivityNotFoundException) {
        Toast.makeText(context, R.string.web_no_browser, Toast.LENGTH_SHORT).show()
        false
    }
}

internal fun copyWebLink(context: Context, url: String) {
    context.getSystemService(ClipboardManager::class.java)?.setPrimaryClip(ClipData.newPlainText("URL", url))
}

@Composable
internal fun WebLinkPreview(url: String, close: () -> Unit) {
    val context = LocalContext.current
    GlassDialog(
        onDismiss = close, title = URI(url).host,
        confirm = stringResource(R.string.web_open),
        onConfirm = {
            if (openWebLink(context, url)) close()
        },
        dismiss = stringResource(R.string.web_copy),
        onDismissButton = {
            copyWebLink(context, url)
            close()
        },
    ) {
        Text(url, color = clear.ink)
    }
}
