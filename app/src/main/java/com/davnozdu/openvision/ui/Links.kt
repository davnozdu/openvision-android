package com.davnozdu.openvision.ui

import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.LinkAnnotation
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextLinkStyles
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.withLink

private val link = Regex("\\[([^\\]]+)]\\((https?://[^)\\s]+)\\)")
private val look = TextLinkStyles(SpanStyle(textDecoration = TextDecoration.Underline))

/** «[title](address)», as the AI names its sources: only the title is seen, and a tap opens the page. */
fun linked(text: String): AnnotatedString = buildAnnotatedString {
    var from = 0
    for (m in link.findAll(text)) {
        append(text.substring(from, m.range.first))
        withLink(LinkAnnotation.Url(m.groupValues[2], look)) { append(m.groupValues[1]) }
        from = m.range.last + 1
    }
    append(text.substring(from))
}
