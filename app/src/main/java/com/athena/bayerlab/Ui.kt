package com.athena.bayerlab

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/** One UI style page header: round back button and a large title. */
@Composable
fun PageHeader(title: String, onBack: () -> Unit) {
    Column(Modifier.fillMaxWidth().statusBarsPadding().padding(top = 10.dp, bottom = 18.dp)) {
        Box(
            Modifier
                .size(42.dp)
                .clip(CircleShape)
                .background(OneUi.Card)
                .clickable { onBack() },
            contentAlignment = Alignment.Center
        ) {
            Icon(Icons.Back, contentDescription = "Back", tint = OneUi.Text, modifier = Modifier.size(22.dp))
        }
        Spacer(Modifier.size(12.dp))
        Text(
            title,
            color = OneUi.Text,
            fontSize = 30.sp,
            fontWeight = FontWeight.Bold,
            letterSpacing = (-0.5).sp
        )
    }
}

/** Grouped card for settings rows. */
@Composable
fun GroupCard(content: @Composable () -> Unit) {
    Surface(
        color = OneUi.Card,
        shape = RoundedCornerShape(28.dp),
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(Modifier.fillMaxWidth()) { content() }
    }
}

/** One row inside a group card. */
@Composable
fun UiRow(
    icon: ImageVector,
    tint: Color,
    title: String,
    subtitle: String = "",
    onClick: (() -> Unit)? = null,
    trailing: (@Composable () -> Unit)? = null
) {
    Row(
        Modifier
            .fillMaxWidth()
            .then(if (onClick != null) Modifier.clickable { onClick() } else Modifier)
            .padding(horizontal = 16.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Box(
            Modifier
                .size(42.dp)
                .clip(RoundedCornerShape(14.dp))
                .background(tint.copy(alpha = 0.18f)),
            contentAlignment = Alignment.Center
        ) {
            Icon(icon, contentDescription = null, tint = tint, modifier = Modifier.size(22.dp))
        }
        Spacer(Modifier.width(14.dp))
        Column(Modifier.weight(1f)) {
            Text(title, color = OneUi.Text, fontSize = 16.sp, fontWeight = FontWeight.Medium)
            if (subtitle.isNotBlank()) {
                Text(subtitle, color = OneUi.Sub, fontSize = 13.sp)
            }
        }
        if (trailing != null) {
            trailing()
        } else if (onClick != null) {
            Icon(
                Icons.Next,
                contentDescription = null,
                tint = OneUi.Sub,
                modifier = Modifier.size(20.dp)
            )
        }
    }
}

/** Thin line between rows of a group card. */
@Composable
fun RowLine(start: Int = 72) {
    Box(
        Modifier
            .padding(start = start.dp)
            .fillMaxWidth()
            .size(width = 1.dp, height = 1.dp)
            .background(OneUi.Line)
    )
}

/** Small pill label. */
@Composable
fun PillButton(text: String, onClick: () -> Unit) {
    Surface(
        color = OneUi.CardHigh,
        shape = RoundedCornerShape(24.dp),
        modifier = Modifier.clickable { onClick() }
    ) {
        Text(
            text,
            color = OneUi.Text,
            fontSize = 15.sp,
            fontWeight = FontWeight.Medium,
            modifier = Modifier.padding(horizontal = 20.dp, vertical = 12.dp)
        )
    }
}

@Composable
fun SectionTitle(text: String) {
    Text(
        text,
        color = OneUi.Sub,
        fontSize = 13.sp,
        fontWeight = FontWeight.Medium,
        modifier = Modifier.padding(start = 8.dp, top = 8.dp, bottom = 6.dp)
    )
}

@Composable
fun HintText(text: String) {
    Text(
        text,
        color = OneUi.Sub,
        fontSize = 13.sp,
        lineHeight = 19.sp,
        modifier = Modifier.padding(horizontal = 8.dp)
    )
}

@Composable
fun SubText(text: String) {
    Text(text, color = OneUi.Sub, style = MaterialTheme.typography.bodyMedium)
}

/** Short feedback text with a color that matches its meaning. */
@Composable
fun FeedbackText(text: String, modifier: Modifier = Modifier, fontSize: androidx.compose.ui.unit.TextUnit = 13.sp) {
    val color = when {
        text.contains("fail", ignoreCase = true) ||
            text.contains("denied", ignoreCase = true) ||
            text.contains("not ready", ignoreCase = true) ||
            text.contains("no camera", ignoreCase = true) -> Color(0xFFFF453A)
        text.contains("saved", ignoreCase = true) ||
            text.contains("captured", ignoreCase = true) ||
            text.contains("decoded", ignoreCase = true) -> OneUi.Green
        text.contains("preparing", ignoreCase = true) ||
            text.contains("working", ignoreCase = true) ||
            text.contains("scanning", ignoreCase = true) ||
            text.contains("starting", ignoreCase = true) -> OneUi.Amber
        else -> OneUi.Sub
    }
    Text(text, color = color, fontSize = fontSize, modifier = modifier)
}
