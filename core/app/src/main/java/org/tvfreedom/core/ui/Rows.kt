package org.tvfreedom.core.ui

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.KeyboardArrowRight
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.tv.material3.Text

/** One row of a list page: what it is, a line about it, and its state on the right. A press does one thing. */
@Composable
fun ListRow(title: String, detail: String, status: String, modifier: Modifier = Modifier, warn: Boolean = false, onClick: () -> Unit) {
    FocusSurface(
        onClick = onClick,
        modifier = modifier.fillMaxWidth().heightIn(min = 64.dp.forText),
        shape = RoundedCornerShape(Tokens.Radius.Card),
        color = Tokens.Colors.FillSubtle,
        activeColor = Tokens.Colors.Highlight,
        activeScale = 1.02f,
        ring = false,
    ) { active ->
        val primary = if (active) Tokens.Colors.OnHighlight else Tokens.Colors.Label
        val secondary = when {
            active -> Tokens.Colors.OnHighlightSecondary
            warn -> Tokens.Colors.Warning
            else -> Tokens.Colors.LabelSecondary
        }
        Row(Modifier.fillMaxWidth().align(Alignment.Center).padding(horizontal = Tokens.Space.L, vertical = Tokens.Space.Xs), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(title, style = Tokens.Type.Headline.style(primary), maxLines = 1)
                if (detail.isNotEmpty()) Text(detail, style = Tokens.Type.Footnote.style(secondary), maxLines = oneLine(), overflow = TextOverflow.Ellipsis)
            }
            Spacer(Modifier.width(Tokens.Space.L))
            Swap(status, contentAlignment = Alignment.CenterEnd) { Text(it, style = Tokens.Type.Callout.style(secondary), maxLines = 1, overflow = TextOverflow.Ellipsis) }
        }
    }
}

/** The arrow at the end of a row that opens a page of its own. */
@Composable
fun Opens(tint: Color) = TvfIcon(Icons.AutoMirrored.Rounded.KeyboardArrowRight, tint, 24.dp)
