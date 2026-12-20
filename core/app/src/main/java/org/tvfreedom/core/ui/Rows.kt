package org.tvfreedom.core.ui

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.tv.material3.Text

/** One row of a list page: what it is, a line about it, and its state on the right. A press does one thing. */
@Composable
fun ListRow(title: String, detail: String, status: String, modifier: Modifier = Modifier, warn: Boolean = false, onClick: () -> Unit) {
    FocusSurface(
        onClick = onClick,
        modifier = modifier.fillMaxWidth().height(64.dp),
        shape = RoundedCornerShape(Tokens.Radius.Card),
        color = Tokens.Colors.FillSubtle,
        activeColor = Tokens.Colors.Label,
        activeScale = 1.02f,
        ring = false,
    ) { active ->
        val primary = if (active) Tokens.Colors.Bg else Tokens.Colors.Label
        val secondary = when {
            active -> Tokens.Colors.Bg.copy(alpha = 0.62f)
            warn -> Tokens.Colors.Warning
            else -> Tokens.Colors.LabelSecondary
        }
        Row(Modifier.fillMaxSize().padding(horizontal = Tokens.Space.L), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(title, style = Tokens.Type.Headline.style(primary), maxLines = 1)
                if (detail.isNotEmpty()) Text(detail, style = Tokens.Type.Footnote.style(secondary), maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            Spacer(Modifier.width(Tokens.Space.L))
            AnimatedContent(
                targetState = status,
                transitionSpec = { fadeIn(ease(Tokens.Motion.StandardMs)) togetherWith fadeOut(ease(Tokens.Motion.FastMs)) },
                contentAlignment = Alignment.CenterEnd,
                label = "status",
            ) { Text(it, style = Tokens.Type.Callout.style(secondary), maxLines = 1, overflow = TextOverflow.Ellipsis) }
        }
    }
}
