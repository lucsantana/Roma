// SPDX-License-Identifier: GPL-3.0-or-later
package org.roma.messenger

import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.TextFieldValue
import java.util.regex.Pattern

object MessageParts {
    private val grapheme = Pattern.compile("\\X")
    fun bytes(text: String) = text.encodeToByteArray().size

    fun split(text: String, limit: Int, multiple: Boolean): List<String>? {
        if ('\u0000' in text || limit <= 0) return null
        if (bytes(text) <= limit) return listOf(text)
        val capacity = limit - 4 // All supported indices and totals are single digits.
        if (!multiple || capacity <= 0 || bytes(text) > 5 * capacity) return null
        val matches = grapheme.matcher(text)
        val parts = mutableListOf<String>()
        var start = 0
        var size = 0
        while (matches.find()) {
            val count = bytes(matches.group()!!)
            if (count > capacity) return null
            if (size + count > capacity) {
                parts.add(text.substring(start, matches.start()))
                start = matches.start()
                size = 0
            }
            size += count
        }
        parts.add(text.substring(start))
        if (parts.size > 5) return null
        return parts.mapIndexed { i, part -> "${i + 1}/${parts.size} $part" }
    }

    fun fitsEdit(text: String, replacing: String, limit: Int, multiple: Boolean): Boolean =
        split(text, limit, multiple) != null ||
            (bytes(text) < bytes(replacing) && split(replacing, limit, multiple) == null)

    fun counter(text: String, limit: Int, multiple: Boolean): String {
        val count = bytes(text)
        if (limit <= 0) return "$count bytes · Bluetooth indisponível"
        if (!multiple) return "$count/$limit bytes"
        val parts = split(text, limit, true) ?: return "$count bytes · excede o limite"
        return "$count bytes · ${parts.size}/5 partes"
    }
}

@Composable
fun LimitedMessageField(
    text: String, onChange: (String) -> Unit, limit: Int, multiple: Boolean,
    modifier: Modifier = Modifier, enabled: Boolean = true
) {
    var editor by remember { mutableStateOf(TextFieldValue(text, TextRange(text.length))) }
    val committed = if (editor.composition == null && editor.text != text) TextFieldValue(text, TextRange(text.length)) else editor
    OutlinedTextField(
        value = committed,
        onValueChange = { next ->
            if (next.composition != null || MessageParts.fitsEdit(next.text, text, limit, multiple)) {
                editor = next
                if (next.composition == null) onChange(next.text)
            } else if (editor.composition != null) {
                editor = TextFieldValue(text, TextRange(next.selection.end.coerceAtMost(text.length)))
            }
        },
        modifier = modifier,
        enabled = enabled,
        placeholder = { Text("Mensagem") },
        supportingText = { Text(MessageParts.counter(text, limit, multiple)) },
        isError = MessageParts.split(text, limit, multiple) == null && text.isNotEmpty(),
        maxLines = 4
    )
}
