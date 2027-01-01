package com.beenm.bnm.ui.components

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.ArrowForward
import androidx.compose.material.icons.filled.Info
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.beenm.bnm.ui.customization.LocalBnmUiCustomization
import com.beenm.bnm.core.BnmOverrides

@Composable
fun BnmScreenScaffold(
    title: String,
    compactTitle: Boolean = false,
    navigationLabel: String? = null,
    onNavigation: (() -> Unit)? = null,
    actionLabel: String? = null,
    onAction: (() -> Unit)? = null,
    bottomBar: (@Composable () -> Unit)? = null,
    content: @Composable ColumnScope.() -> Unit
) {
    val colors = MaterialTheme.colorScheme
    Box(modifier = Modifier.fillMaxSize().background(colors.background)) {
        Scaffold(
            containerColor = colors.background,
            contentColor = colors.onBackground,
            topBar = {
                Surface(
                    modifier = Modifier
                        .fillMaxWidth()
                        .statusBarsPadding(),
                    color = colors.background,
                    tonalElevation = 0.dp,
                    shadowElevation = 0.dp
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(48.dp)
                            .padding(horizontal = 8.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        if (navigationLabel != null && onNavigation != null) {
                            IconButton(
                                onClick = onNavigation,
                                modifier = Modifier.size(40.dp)
                            ) {
                                Icon(
                                    imageVector = Icons.AutoMirrored.Filled.ArrowBack,
                                    contentDescription = BnmOverrides.textOr(LocalContext.current, navigationLabel),
                                    tint = colors.onSurface
                                )
                            }
                        } else {
                            Spacer(modifier = Modifier.width(8.dp))
                        }
                        BnmText(
                            text = BnmOverrides.textOr(LocalContext.current, title),
                            modifier = Modifier
                                .weight(1f)
                                .padding(horizontal = 6.dp),
                            style = if (compactTitle) {
                                MaterialTheme.typography.titleSmall
                            } else {
                                MaterialTheme.typography.titleMedium
                            },
                            fontWeight = FontWeight.SemiBold,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        if (actionLabel != null && onAction != null) {
                            TextButton(onClick = onAction) {
                                BnmText(BnmOverrides.textOr(LocalContext.current, actionLabel))
                            }
                        }
                    }
                }
            },
            bottomBar = { if (bottomBar != null) bottomBar() },
        ) { innerPadding ->
            BoxWithConstraints(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(innerPadding)
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .widthIn(max = 720.dp)
                        .align(Alignment.TopCenter)
                        .verticalScroll(rememberScrollState())

                        .padding(horizontal = 16.dp, vertical = 12.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                    content = content
                )
            }
        }
    }
}

@Composable
fun BnmSectionTitle(
    text: String,
    modifier: Modifier = Modifier
) {
    BnmText(
        text = BnmOverrides.textOr(LocalContext.current, text),
        modifier = modifier.padding(start = 4.dp, top = 8.dp, bottom = 2.dp),
        style = MaterialTheme.typography.labelMedium,
        fontWeight = FontWeight.Medium,
        color = MaterialTheme.colorScheme.onSurfaceVariant
    )
}

@Composable
fun BnmPageIntro(
    eyebrow: String,
    title: String,
    subtitle: String? = null,
    statusText: String? = null,
    statusActive: Boolean = true,
    trailing: (@Composable () -> Unit)? = null
) {
    val colors = MaterialTheme.colorScheme
    Column(
        modifier = Modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(4.dp)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.Top
        ) {
            Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(3.dp)
            ) {
                BnmText(
                    text = BnmOverrides.textOr(LocalContext.current, title),
                    style = MaterialTheme.typography.titleLarge,
                    fontWeight = FontWeight.SemiBold
                )
                if (!subtitle.isNullOrBlank()) {
                    BnmText(
                        text = BnmOverrides.textOr(LocalContext.current, subtitle),
                        style = MaterialTheme.typography.bodySmall,
                        color = colors.onSurfaceVariant
                    )
                }
            }
            if (trailing != null) {
                Spacer(modifier = Modifier.width(12.dp))
                trailing()
            }
        }
        if (statusText != null) {
            BnmStatusBadge(text = BnmOverrides.textOr(LocalContext.current, statusText), active = statusActive)
        }
    }
}

@Composable
fun BnmMetricStrip(
    items: List<Pair<String, String>>
) {
    val colors = MaterialTheme.colorScheme
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .horizontalScroll(rememberScrollState()),
        horizontalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        items.forEach { (label, value) ->
            Surface(
                shape = MaterialTheme.shapes.small,
                color = colors.surface,
                border = BorderStroke(1.dp, colors.outline.copy(alpha = 0.55f))
            ) {
                Column(
                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    BnmText(
                        text = BnmOverrides.textOr(LocalContext.current, label),
                        style = MaterialTheme.typography.labelMedium,
                        color = colors.onSurfaceVariant
                    )
                    BnmText(
                        text = value,
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.SemiBold
                    )
                }
            }
        }
    }
}

@Composable
fun BnmPanelCard(
    modifier: Modifier = Modifier,
    eyebrow: String? = null,
    title: String? = null,
    subtitle: String? = null,
    contentPadding: PaddingValues = PaddingValues(horizontal = 12.dp, vertical = 10.dp),
    content: @Composable ColumnScope.() -> Unit
) {
    val colors = MaterialTheme.colorScheme
    val customStyle = LocalBnmUiCustomization.current.componentStyles["app.card"]?.takeIf { it.enabled }
    val effectivePadding = customStyle?.paddingDp?.let { PaddingValues(it.coerceIn(0f, 48f).dp) } ?: contentPadding
    Surface(
        modifier = modifier.fillMaxWidth(),
        color = customStyle?.fillColor.toBnmColorOr(colors.surface),
        tonalElevation = 0.dp,
        shadowElevation = customStyle?.shadowRadiusDp?.coerceIn(0f, 18f)?.dp ?: 0.dp,
        shape = customStyle?.radiusDp?.let { RoundedCornerShape(it.coerceIn(0f, 48f).dp) } ?: RoundedCornerShape(10.dp),
        border = customStyle?.strokeColor?.let {
            BorderStroke((customStyle.strokeWidthDp ?: 1f).coerceIn(0f, 6f).dp, it.toBnmColorOr(colors.outline))
        } ?: BorderStroke(1.dp, colors.outline)
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(effectivePadding)
                .alpha(((customStyle?.alphaPercent ?: 100) / 100f).coerceIn(0.2f, 1f)),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            if (!title.isNullOrBlank() || !subtitle.isNullOrBlank()) {
                Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    if (!title.isNullOrBlank()) {
                        BnmText(
                            text = BnmOverrides.textOr(LocalContext.current, title),
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.SemiBold
                        )
                    }
                    if (!subtitle.isNullOrBlank()) {
                        BnmText(
                            text = BnmOverrides.textOr(LocalContext.current, subtitle),
                            style = MaterialTheme.typography.bodySmall,
                            color = colors.onSurfaceVariant
                        )
                    }
                }
            }
            content()
        }
    }
}

@Composable
fun BnmSettingRow(
    title: String,
    subtitle: String? = null,
    onClick: (() -> Unit)? = null,
    trailing: @Composable () -> Unit
) {
    val colors = MaterialTheme.colorScheme
    val customStyle = LocalBnmUiCustomization.current.componentStyles["app.card"]?.takeIf { it.enabled }
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .then(
                if (onClick != null) {
                    Modifier.clickable(onClick = onClick)
                } else {
                    Modifier
                }
            ),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .background(
                    customStyle?.fillColor.toBnmColorOr(Color.Transparent),
                    customStyle?.radiusDp?.let { RoundedCornerShape(it.coerceIn(0f, 48f).dp) } ?: RoundedCornerShape(0.dp)
                )
                .alpha(((customStyle?.alphaPercent ?: 100) / 100f).coerceIn(0.2f, 1f))
                .padding(horizontal = 4.dp, vertical = 13.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column(
                modifier = Modifier
                    .weight(1f)
                    .padding(end = 10.dp),
                verticalArrangement = Arrangement.spacedBy(3.dp)
            ) {
                    BnmText(title, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold, color = customStyle?.textColor.toBnmColorOr(colors.onSurface))
                if (!subtitle.isNullOrBlank()) {
                    BnmText(
                        text = BnmOverrides.textOr(LocalContext.current, subtitle),
                        style = MaterialTheme.typography.bodySmall,
                        color = customStyle?.secondaryTextColor.toBnmColorOr(colors.onSurfaceVariant)
                    )
                }
            }
            Spacer(modifier = Modifier.width(8.dp))
            trailing()
        }
        Box(modifier = Modifier.fillMaxWidth().height(1.dp).background(colors.outline.copy(alpha = 0.28f)))
    }
}

@Composable
fun BnmNavigationRow(
    title: String,
    subtitle: String? = null,
    detail: String? = null,
    leadingIcon: ImageVector? = null,
    onClick: () -> Unit
) {
    val colors = MaterialTheme.colorScheme
    val customStyle = LocalBnmUiCustomization.current.componentStyles["app.card"]?.takeIf { it.enabled }
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .background(
                    customStyle?.fillColor.toBnmColorOr(Color.Transparent),
                    customStyle?.radiusDp?.let { RoundedCornerShape(it.coerceIn(0f, 48f).dp) } ?: RoundedCornerShape(0.dp)
                )
                .alpha(((customStyle?.alphaPercent ?: 100) / 100f).coerceIn(0.2f, 1f))
                .padding(horizontal = 4.dp, vertical = 14.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            if (leadingIcon != null) {
                Surface(
                    shape = RoundedCornerShape(12.dp),
                    color = colors.surfaceVariant,
                    tonalElevation = 0.dp,
                    shadowElevation = 0.dp
                ) {
                    Icon(
                        imageVector = leadingIcon,
                        contentDescription = null,
                        modifier = Modifier.padding(10.dp).size(20.dp),
                        tint = colors.primary
                    )
                }
                Spacer(modifier = Modifier.width(12.dp))
            }
            Column(
                modifier = Modifier
                    .weight(1f)
                    .padding(end = 10.dp),
                verticalArrangement = Arrangement.spacedBy(3.dp)
            ) {
                BnmText(title, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold, color = customStyle?.textColor.toBnmColorOr(colors.onSurface))
                if (!subtitle.isNullOrBlank()) {
                    BnmText(
                        text = BnmOverrides.textOr(LocalContext.current, subtitle),
                        style = MaterialTheme.typography.bodySmall,
                        color = customStyle?.secondaryTextColor.toBnmColorOr(colors.onSurfaceVariant)
                    )
                }
            }
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                if (!detail.isNullOrBlank()) {
                    BnmText(
                        text = BnmOverrides.textOr(LocalContext.current, detail),
                        style = MaterialTheme.typography.labelMedium,
                        color = colors.onSurfaceVariant
                    )
                }
                Icon(
                    imageVector = Icons.AutoMirrored.Filled.ArrowForward,
                    contentDescription = null,
                    modifier = Modifier.size(14.dp),
                    tint = colors.onSurfaceVariant.copy(alpha = 0.72f)
                )
            }
        }
        Box(modifier = Modifier.fillMaxWidth().height(1.dp).background(colors.outline.copy(alpha = 0.28f)))
    }
}

internal fun String?.toBnmColorOr(fallback: Color): Color {
    val raw = this?.trim()?.removePrefix("#") ?: return fallback
    return runCatching {
        val value = raw.toLong(16)
        when (raw.length) {
            6 -> Color(
                red = ((value shr 16) and 0xFF) / 255f,
                green = ((value shr 8) and 0xFF) / 255f,
                blue = (value and 0xFF) / 255f,
                alpha = 1f
            )
            8 -> Color(
                alpha = ((value shr 24) and 0xFF) / 255f,
                red = ((value shr 16) and 0xFF) / 255f,
                green = ((value shr 8) and 0xFF) / 255f,
                blue = (value and 0xFF) / 255f
            )
            else -> fallback
        }
    }.getOrDefault(fallback)
}

@Composable
fun BnmListDivider() {
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .height(1.dp)
            .background(MaterialTheme.colorScheme.outline.copy(alpha = 0.7f))
    )
}

@Composable
fun BnmListGroup(
    modifier: Modifier = Modifier,
    content: @Composable ColumnScope.() -> Unit
) {
    Column(
        modifier = modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(0.dp),
        content = content
    )
}

@Composable
fun BnmChoiceChipRow(
    options: List<Pair<String, String>>,
    selectedKey: String,
    onSelect: (String) -> Unit
) {
    val rowModifier = if (options.size <= 2) {
        Modifier.fillMaxWidth()
    } else {
        Modifier
            .fillMaxWidth()
            .horizontalScroll(rememberScrollState())
    }
    Row(modifier = rowModifier, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        options.forEach { (key, label) ->
            FilterChip(
                modifier = (if (options.size <= 2) Modifier.weight(1f) else Modifier).heightIn(min = 34.dp),
                selected = selectedKey == key,
                onClick = { onSelect(key) },
                label = { BnmText(label, style = MaterialTheme.typography.labelMedium) },
                shape = CircleShape,
                colors = FilterChipDefaults.filterChipColors(
                    selectedContainerColor = MaterialTheme.colorScheme.primary.copy(alpha = 0.14f),
                    selectedLabelColor = MaterialTheme.colorScheme.primary,
                    containerColor = MaterialTheme.colorScheme.surfaceVariant,
                    labelColor = MaterialTheme.colorScheme.onSurfaceVariant
                ),
                border = null
            )
        }
    }
}

@Composable
fun BnmStatusBadge(
    text: String,
    active: Boolean
) {
    val colors = MaterialTheme.colorScheme
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp)
    ) {
        Box(
            modifier = Modifier
                .size(5.dp)
                .background(if (active) colors.primary else colors.error, CircleShape)
        )
        BnmText(
            text = BnmOverrides.textOr(LocalContext.current, text),
            style = MaterialTheme.typography.labelMedium,
            color = if (active) colors.primary else colors.error
        )
    }
}

@Composable
fun BnmSubtleButton(
    text: String,
    onClick: () -> Unit
) {
    OutlinedButton(onClick = onClick) {
        BnmText(text)
    }
}

@Composable
fun BnmPrimaryButton(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    icon: ImageVector? = null,
    enabled: Boolean = true
) {
    Button(
        onClick = onClick,
        modifier = modifier.fillMaxWidth(),
        enabled = enabled,
        shape = MaterialTheme.shapes.medium
    ) {
        if (icon != null) {
            Icon(imageVector = icon, contentDescription = null, modifier = Modifier.size(18.dp))
            Spacer(modifier = Modifier.width(8.dp))
        }
        BnmText(text = BnmOverrides.textOr(LocalContext.current, text), style = MaterialTheme.typography.labelLarge)
    }
}

@Composable
fun BnmSecondaryButton(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    icon: ImageVector? = null,
    enabled: Boolean = true
) {
    OutlinedButton(
        onClick = onClick,
        modifier = modifier.fillMaxWidth(),
        enabled = enabled,
        shape = MaterialTheme.shapes.medium,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline)
    ) {
        if (icon != null) {
            Icon(imageVector = icon, contentDescription = null, modifier = Modifier.size(18.dp))
            Spacer(modifier = Modifier.width(8.dp))
        }
        BnmText(text = BnmOverrides.textOr(LocalContext.current, text), style = MaterialTheme.typography.labelLarge)
    }
}

@Composable
fun BnmDangerButton(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true
) {
    Button(
        onClick = onClick,
        modifier = modifier.fillMaxWidth(),
        enabled = enabled,
        shape = MaterialTheme.shapes.medium,
        colors = ButtonDefaults.buttonColors(
            containerColor = MaterialTheme.colorScheme.error,
            contentColor = MaterialTheme.colorScheme.onError
        )
    ) {
        BnmText(text = BnmOverrides.textOr(LocalContext.current, text), style = MaterialTheme.typography.labelLarge)
    }
}

@Composable
fun BnmEmptyState(
    title: String,
    subtitle: String,
    modifier: Modifier = Modifier,
    icon: ImageVector? = null
) {
    Column(
        modifier = modifier
            .fillMaxWidth()
            .padding(vertical = 48.dp, horizontal = 24.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center
    ) {
        if (icon != null) {
            Icon(
                imageVector = icon,
                contentDescription = null,
                modifier = Modifier.size(64.dp),
                tint = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.38f)
            )
            Spacer(modifier = Modifier.height(16.dp))
        }
        BnmText(
            text = BnmOverrides.textOr(LocalContext.current, title),
            style = MaterialTheme.typography.titleMedium,
            color = MaterialTheme.colorScheme.onSurface,
            textAlign = TextAlign.Center
        )
        Spacer(modifier = Modifier.height(8.dp))
        BnmText(
            text = BnmOverrides.textOr(LocalContext.current, subtitle),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            textAlign = TextAlign.Center
        )
    }
}

@Composable
fun BnmLoadingState(
    text: String = "加载中...",
    modifier: Modifier = Modifier
) {
    Column(
        modifier = modifier
            .fillMaxWidth()
            .padding(vertical = 48.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center
    ) {
        CircularProgressIndicator(
            modifier = Modifier.size(36.dp),
            color = MaterialTheme.colorScheme.primary,
            strokeWidth = 3.dp
        )
        Spacer(modifier = Modifier.height(16.dp))
        BnmText(
            text = BnmOverrides.textOr(LocalContext.current, text),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
    }
}

enum class BnmBannerType {
    INFO, SUCCESS, WARNING, ERROR
}

@Composable
fun BnmInfoBanner(
    text: String,
    type: BnmBannerType = BnmBannerType.INFO,
    modifier: Modifier = Modifier
) {
    val colors = MaterialTheme.colorScheme
    val (containerColor, contentColor, icon) = when (type) {
        BnmBannerType.INFO -> Triple(colors.primaryContainer, colors.onPrimaryContainer, Icons.Default.Info)
        BnmBannerType.SUCCESS -> Triple(Color(0xFFE7F6EC), Color(0xFF1B4D36), Icons.Default.Info)
        BnmBannerType.WARNING -> Triple(Color(0xFFFFF7E6), Color(0xFF664D00), Icons.Default.Info)
        BnmBannerType.ERROR -> Triple(colors.errorContainer, colors.onErrorContainer, Icons.Default.Info)
    }

    Surface(
        modifier = modifier.fillMaxWidth(),
        shape = MaterialTheme.shapes.small,
        color = containerColor
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Icon(
                imageVector = icon,
                contentDescription = null,
                modifier = Modifier.size(20.dp),
                tint = contentColor
            )
            Spacer(modifier = Modifier.width(10.dp))
            BnmText(
                text = BnmOverrides.textOr(LocalContext.current, text),
                style = MaterialTheme.typography.bodyMedium,
                color = contentColor
            )
        }
    }
}

