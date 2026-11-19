package org.cipherdeck.android.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Description
import androidx.compose.material.icons.filled.Key
import androidx.compose.material3.FilledIconButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Snackbar
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import org.cipherdeck.android.core.CardKind
import org.cipherdeck.android.core.PasswordGen
import kotlin.math.abs

@Composable
fun panelColor(): Color = if (MaterialTheme.colorScheme.background.luminance() < 0.5f) {
    MaterialTheme.colorScheme.surfaceContainer
} else {
    MaterialTheme.colorScheme.surfaceContainerLow
}

@Composable
fun dividerColor(): Color = if (MaterialTheme.colorScheme.background.luminance() < 0.5f) {
    MaterialTheme.colorScheme.background
} else {
    MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.45f)
}

object PastelTiles {
    val blue = Color(0xFFA8C7FA)
    val cyan = Color(0xFF9DDDEB)
    val green = Color(0xFFA6E6A0)
    val yellow = Color(0xFFF2D06B)
    val orange = Color(0xFFF4BE86)
    val pink = Color(0xFFF2A7C3)
    val purple = Color(0xFFC9B6F5)
    val red = Color(0xFFF2A6A0)
    val teal = Color(0xFF9DE0D2)
    val grey = Color(0xFFCAC4D0)
}

val CardColorPalette = listOf(
    "blue" to Color(0xFF3584E4),
    "teal" to Color(0xFF2190A4),
    "green" to Color(0xFF2EC27E),
    "amber" to Color(0xFFE5A50A),
    "orange" to Color(0xFFE66100),
    "red" to Color(0xFFE01B24),
    "purple" to Color(0xFF9141AC),
    "pink" to Color(0xFFD56199),
    "slate" to Color(0xFF5E5C64),
)

fun cardBadgeColor(colorKey: String, seed: String): Color {
    val key = colorKey.trim().lowercase()
    CardColorPalette.firstOrNull { it.first == key }?.let { return it.second }
    val idx = abs(seed.hashCode()) % CardColorPalette.size
    return CardColorPalette[idx].second
}

@Composable
fun CardBadge(kind: CardKind, colorKey: String, title: String, size: Int = 44) {
    val bg = cardBadgeColor(colorKey, title)
    val shape = RoundedCornerShape((size * 0.30f).dp)
    Box(
        Modifier
            .size(size.dp)
            .clip(shape)
            .background(bg),
        contentAlignment = Alignment.Center,
    ) {
        Icon(
            imageVector = if (kind == CardKind.Login) Icons.Filled.Key else Icons.Filled.Description,
            contentDescription = null,
            tint = Color.White,
            modifier = Modifier.size((size * 0.50f).dp),
        )
    }
}

@Composable
fun SettingsIconTile(icon: ImageVector, color: Color, size: Int = 40) {
    Box(
        Modifier
            .size(size.dp)
            .clip(CircleShape)
            .background(color),
        contentAlignment = Alignment.Center,
    ) {
        Icon(icon, null, Modifier.size((size * 0.54f).dp), tint = Color(0xFF1C1B1F))
    }
}

@Composable
fun CipherBackButton(onClick: () -> Unit) {
    FilledIconButton(
        onClick = onClick,
        shape = CircleShape,
        colors = IconButtonDefaults.filledIconButtonColors(
            containerColor = panelColor(),
            contentColor = MaterialTheme.colorScheme.onSurface,
        ),
    ) {
        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back")
    }
}

@Composable
fun SettingsGroup(
    title: String? = null,
    supporting: String? = null,
    content: @Composable ColumnScope.() -> Unit,
) {
    Column(
        Modifier
            .fillMaxWidth()
            .padding(horizontal = 12.dp, vertical = 7.dp),
    ) {
        if (title != null) {
            Column(Modifier.padding(start = 14.dp, end = 14.dp, top = 8.dp, bottom = 8.dp)) {
                Text(
                    title,
                    style = MaterialTheme.typography.titleSmall,
                    color = MaterialTheme.colorScheme.primary,
                )
                if (supporting != null) {
                    Text(
                        supporting,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(top = 2.dp),
                    )
                }
            }
        }
        Surface(
            shape = MaterialTheme.shapes.large,
            color = panelColor(),
            tonalElevation = 0.dp,
        ) {
            Column(Modifier.fillMaxWidth(), content = content)
        }
    }
}

@Composable
fun SettingsDivider(startIndent: Int = 0) {
    HorizontalDivider(
        modifier = Modifier.padding(start = startIndent.dp),
        thickness = 1.dp,
        color = dividerColor(),
    )
}

@Composable
fun SettingsRow(
    icon: ImageVector,
    tileColor: Color,
    title: String,
    subtitle: String? = null,
    onClick: (() -> Unit)? = null,
    trailing: (@Composable () -> Unit)? = null,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .then(if (onClick != null) Modifier.clickable(onClick = onClick) else Modifier)
            .padding(horizontal = 16.dp, vertical = 14.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        SettingsIconTile(icon, tileColor)
        Spacer(Modifier.width(14.dp))
        Column(Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.bodyLarge, fontWeight = FontWeight.Medium)
            if (!subtitle.isNullOrBlank()) {
                Text(
                    subtitle,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
        if (trailing != null) {
            Spacer(Modifier.width(10.dp))
            trailing()
        }
    }
}

@Composable
fun CipherSnackbarHost(state: SnackbarHostState, modifier: Modifier = Modifier) {
    SnackbarHost(state, modifier = modifier) { data ->
        Snackbar(
            snackbarData = data,
            shape = RoundedCornerShape(18.dp),
            containerColor = MaterialTheme.colorScheme.inverseSurface,
            contentColor = MaterialTheme.colorScheme.inverseOnSurface,
            actionColor = MaterialTheme.colorScheme.inversePrimary,
            dismissActionContentColor = MaterialTheme.colorScheme.inverseOnSurface.copy(alpha = 0.7f),
        )
    }
}

@Composable
fun StrengthBadge(strength: PasswordGen.StrengthLevel, entropyBits: Double? = null) {
    val bg = when (strength) {
        PasswordGen.StrengthLevel.Weak -> Color(0xFFE01B24)
        PasswordGen.StrengthLevel.Fair -> Color(0xFFE66100)
        PasswordGen.StrengthLevel.Good -> Color(0xFFC88800)
        PasswordGen.StrengthLevel.Strong -> Color(0xFF2EC27E)
        PasswordGen.StrengthLevel.VeryStrong -> Color(0xFF3584E4)
    }
    val text = if (entropyBits != null) "${strength.label} • ${entropyBits.toInt()} bits" else strength.label
    Surface(
        shape = RoundedCornerShape(999.dp),
        color = bg.copy(alpha = 0.18f),
    ) {
        Text(
            text = text,
            color = bg,
            fontSize = 11.sp,
            fontWeight = FontWeight.SemiBold,
            modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp),
        )
    }
}
