package app.geoshift.ui.components

import android.content.Intent
import android.provider.Settings as AndroidSettings
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.verticalScroll
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import app.geoshift.ui.theme.palette
import app.geoshift.data.VisualStyle
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.lerp
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.KeyboardArrowRight
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.ContentCopy
import androidx.compose.material.icons.rounded.WarningAmber
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.scale
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalHapticFeedback
import app.geoshift.data.ConsistencyKind
import app.geoshift.data.ConsistencyWarning
import androidx.compose.ui.res.colorResource
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.geoshift.R
import app.geoshift.ui.theme.Danger
import app.geoshift.ui.theme.Success
import app.geoshift.ui.theme.Warning
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap

@Composable
fun GeoshiftLogo(modifier: Modifier = Modifier) {
    Icon(
        painter = painterResource(R.drawable.ic_launcher_foreground),
        contentDescription = null,
        tint = Color.Unspecified,
        modifier = modifier.clip(RoundedCornerShape(percent = 23))
            .background(colorResource(R.color.geoshift_icon_background))
            .scale(1.5f),
    )
}

/** Inset grouped card: rounded, subtle border, on the background. */
@Composable
fun PortalCard(modifier: Modifier = Modifier, onClick: (() -> Unit)? = null, content: @Composable ColumnScope.() -> Unit) {
    val shape = MaterialTheme.shapes.large
    Surface(
        modifier = modifier.fillMaxWidth().clip(shape).let { if (onClick != null) it.clickable(onClick = onClick) else it },
        shape = shape,
        border = BorderStroke(0.6.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f)),
        color = MaterialTheme.colorScheme.surface,
    ) {
        Column(Modifier.padding(horizontal = 14.dp, vertical = 12.dp), content = content)
    }
}

/** Large title, as at the top of iOS system apps, with optional actions on the right. */
@Composable
fun PageHeader(title: String, subtitle: String? = null, actions: @Composable RowScope.() -> Unit = {}) {
    Row(
        Modifier.fillMaxWidth().statusBarsPadding().padding(start = 20.dp, end = 10.dp, top = 10.dp, bottom = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.headlineLarge)
            if (subtitle != null) Text(subtitle, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        actions()
    }
}

/** Section header above a grouped list. */
@Composable
fun SectionTitle(text: String, modifier: Modifier = Modifier) {
    Text(text, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = modifier.padding(start = 22.dp, end = 22.dp, top = 15.dp, bottom = 6.dp))
}

/** Footer text under a grouped list. */
@Composable
fun SectionFooter(text: String, modifier: Modifier = Modifier) {
    Text(text, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = modifier.padding(start = 22.dp, end = 22.dp, top = 6.dp))
}

/** Assign colour by function, independent of list order or translated labels. */
@Composable
private fun iconColor(icon: ImageVector): Color {
    val p = palette
    return when (icon.name.substringAfterLast('.')) {
        "LocationOn", "MyLocation", "Tune", "Build" -> p.blue
        "Radar", "Wifi", "Download", "CloudDownload" -> if (p.style == VisualStyle.SUNSET) Color(0xFFCE3664) else Color(0xFF087FC4)
        "CellTower", "Layers", "BatterySaver", "Route" -> Color(0xFF0A916B)
        "SportsEsports", "Timer", "Key", "School" -> Color(0xFFE36A27)
        "Palette", "SatelliteAlt", "BlurOn" -> if (p.style == VisualStyle.FOREST) p.accent else Color(0xFF8551D7)
        "VerifiedUser", "Vibration", "Favorite" -> Color(0xFFD43F6D)
        "ContentCopy", "Settings" -> Color(0xFF65758E)
        else -> p.blue
    }
}

@Composable
fun IconBadge(icon: ImageVector, tint: Color = iconColor(icon), size: Int = 30) {
    val p = palette
    val shape = when (p.style) {
        VisualStyle.FOREST -> CircleShape
        VisualStyle.ORBIT -> RoundedCornerShape(6.dp)
        else -> RoundedCornerShape((size * .27f).dp)
    }
    val subtle = p.style == VisualStyle.ORBIT || p.style == VisualStyle.FOREST
    val ink = if (p.dark) lerp(tint, Color.White, .38f) else lerp(tint, Color.Black, .17f)
    val base = Modifier.size(size.dp).clip(shape)
    val tile = when {
        subtle -> base.background(tint.copy(alpha = if (p.dark) .23f else .12f))
        p.lowPower -> base.background(lerp(tint, Color.Black, .12f))
        else -> base.background(Brush.verticalGradient(listOf(lerp(tint, Color.White, .16f), lerp(tint, Color.Black, .13f))))
    }
    Box(tile, contentAlignment = Alignment.Center) {
        Icon(icon, null, tint = if (subtle) ink else Color.White, modifier = Modifier.size((size * .66f).dp))
    }
}

/** iOS-style switch: green capsule track, white knob. */
@Composable
fun IosSwitch(checked: Boolean, onCheckedChange: ((Boolean) -> Unit)?, modifier: Modifier = Modifier, enabled: Boolean = true) {
    val p = palette
    val haptic = LocalHapticFeedback.current
    val active = if (p.style == VisualStyle.AURORA) Color(0xFF19B35E) else if (p.dark) lerp(p.blue, Color.Black, .26f) else p.blue
    val target = if (checked) active else if (p.dark) Color(0xFF484853) else Color(0xFFDCDDE4)
    val track = if (p.lowPower) target else animateColorAsState(target, label = "track").value
    val knob = if (checked) 20.dp else 0.dp
    val offset = if (p.lowPower) knob else animateDpAsState(knob, label = "knob").value
    val switchShape = if (p.style == VisualStyle.ORBIT) RoundedCornerShape(10.dp) else CircleShape
    Box(
        modifier.size(51.dp, 31.dp).clip(switchShape).background(track)
            .let {
                if (onCheckedChange != null && enabled) {
                    it.toggleable(checked, onValueChange = { next ->
                        haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                        onCheckedChange(next)
                    })
                } else it
            }
            .alpha(if (enabled) 1f else 0.5f).padding(2.dp),
    ) {
        Box(Modifier.offset { IntOffset(offset.roundToPx(), 0) }.size(27.dp).let { if (p.lowPower) it else it.shadow(2.dp, switchShape) }.clip(switchShape).background(Color.White))
    }
}

/** iOS segmented control: a capsule track with a raised pill segment (DESIGN.md §3). */
@Composable
fun Segmented(options: List<String>, selected: Int, modifier: Modifier = Modifier, onSelect: (Int) -> Unit) {
    val p = palette
    val haptic = LocalHapticFeedback.current
    val activeBg = if (p.dark) MaterialTheme.colorScheme.primaryContainer else Color.White
    Row(
        modifier.fillMaxWidth().height(34.dp).clip(CircleShape).background(p.fill).padding(2.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        options.forEachIndexed { i, label ->
            val on = i == selected
            val target = if (on) activeBg else Color.Transparent
            val bg = if (p.lowPower) target else animateColorAsState(target, label = "seg").value
            Box(
                Modifier.weight(1f).fillMaxHeight()
                    .let { if (on && !p.lowPower) it.shadow(1.5.dp, CircleShape) else it }
                    .clip(CircleShape)
                    .background(bg)
                    .clickable {
                        if (i != selected) haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                        onSelect(i)
                    },
                contentAlignment = Alignment.Center,
            ) {
                Text(label, style = MaterialTheme.typography.bodySmall, fontWeight = if (on) FontWeight.SemiBold else FontWeight.Medium,
                    maxLines = 1, color = MaterialTheme.colorScheme.onSurface)
            }
        }
    }
}

/**
 * Solid floating surface for controls sitting on the map (DESIGN.md §4, Level 1): opaque fill,
 * a hairline rim and a short shadow. Page cards stay flat and never use this.
 */
fun Modifier.glass(shape: Shape, fill: Color, edge: Color, elevation: Dp = 4.dp): Modifier =
    this.shadow(elevation, shape, ambientColor = Color.Black.copy(alpha = 0.16f), spotColor = Color.Black.copy(alpha = 0.16f))
        .clip(shape).background(fill).border(0.6.dp, edge, shape)

@Composable
fun Modifier.glass(shape: Shape = CircleShape, elevation: Dp = 4.dp): Modifier {
    val p = palette
    return glass(shape, p.glass, p.glassEdge, if (p.lowPower) 0.dp else elevation)
}

/** Settings-style row: icon tile, title, subtitle, and a trailing value / chevron / switch. */
@Composable
fun SettingRow(
    title: String,
    subtitle: String? = null,
    icon: ImageVector? = null,
    value: String? = null,
    checked: Boolean? = null,
    enabled: Boolean = true,
    onCheckedChange: ((Boolean) -> Unit)? = null,
    onClick: (() -> Unit)? = null,
    tint: Color? = null,
) {
    val haptic = LocalHapticFeedback.current
    val click = onClick ?: if (checked != null && onCheckedChange != null) ({
        haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
        onCheckedChange(!checked)
    }) else null
    Row(
        Modifier.fillMaxWidth().heightIn(min = 49.dp).let { if (click != null && enabled) it.clickable(onClick = click) else it }
            .padding(horizontal = 14.dp, vertical = 7.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (icon != null) {
            Box(Modifier.alpha(if (enabled) 1f else 0.45f)) { IconBadge(icon, tint ?: iconColor(icon), size = 29) }
            Spacer(Modifier.width(11.dp))
        }
        Column(Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.bodyLarge,
                color = if (enabled) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.onSurfaceVariant)
            if (!subtitle.isNullOrEmpty()) Text(subtitle, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        if (value != null) {
            Text(value, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(start = 8.dp).widthIn(max = 132.dp))
        }
        when {
            checked != null -> IosSwitch(checked, onCheckedChange, Modifier.padding(start = 10.dp), enabled = enabled)
            onClick != null -> Icon(Icons.AutoMirrored.Rounded.KeyboardArrowRight, null, tint = MaterialTheme.colorScheme.outline,
                modifier = Modifier.padding(start = 4.dp).size(22.dp))
        }
    }
}

/** Inset grouped list of [SettingRow]s. */
@Composable
fun SettingGroup(content: @Composable ColumnScope.() -> Unit) {
    val shape = MaterialTheme.shapes.large
    Surface(
        Modifier.fillMaxWidth().padding(horizontal = 16.dp),
        shape = shape,
        border = BorderStroke(0.6.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f)),
        color = MaterialTheme.colorScheme.surface,
    ) {
        Column(content = content)
    }
}

/** Hairline between rows of a grouped list, starting where the row text starts. */
@Composable
fun RowDivider(icon: Boolean = true) =
    HorizontalDivider(Modifier.padding(start = if (icon) 53.dp else 14.dp), thickness = 0.5.dp, color = palette.separator)

/**
 * Control Center-style tile: icon, title and state. When on, the icon disc fills with the tint.
 */
@Composable
fun ToggleTile(
    icon: ImageVector,
    title: String,
    state: String,
    on: Boolean,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    hasSubpage: Boolean = false,
    onClick: () -> Unit,
) {
    val p = palette
    val accent = p.green
    val shape = MaterialTheme.shapes.large
    val haptic = LocalHapticFeedback.current
    val tint = iconColor(icon)
    val surface = MaterialTheme.colorScheme.surface
    val fill = when {
        on -> lerp(surface, accent, if (p.dark) .16f else .09f)
        p.style == VisualStyle.SUNSET -> lerp(surface, tint, .065f)
        else -> surface
    }
    val stacked = p.style == VisualStyle.SUNSET
    Surface(
        modifier = modifier.clip(shape).clickable(enabled = enabled) {
            haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
            onClick()
        },
        shape = shape,
        border = BorderStroke(.7.dp, if (on) accent.copy(alpha = .4f) else p.separator),
        color = fill,
    ) {
        val label: @Composable () -> Unit = {
            Text(title, style = MaterialTheme.typography.titleSmall, maxLines = 1,
                color = if (enabled) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.onSurfaceVariant)
            Text(state, style = MaterialTheme.typography.bodySmall, maxLines = if (icon.name.endsWith(".SatelliteAlt")) 2 else 1,
                overflow = TextOverflow.Ellipsis, color = if (on) accent else MaterialTheme.colorScheme.onSurfaceVariant)
        }
        val indicator: @Composable () -> Unit = {
            if (hasSubpage) Icon(Icons.AutoMirrored.Rounded.KeyboardArrowRight, null,
                tint = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.size(18.dp))
            else if (on) Box(Modifier.size(8.dp).background(accent, CircleShape))
        }
        if (p.style == VisualStyle.FOREST) {
            Column(Modifier.padding(13.dp, 11.dp)) {
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    IconBadge(icon, tint, 28)
                    Spacer(Modifier.width(8.dp))
                    Text(title, style = MaterialTheme.typography.titleSmall, modifier = Modifier.weight(1f))
                    indicator()
                }
                Spacer(Modifier.height(6.dp))
                Text(state, style = MaterialTheme.typography.bodySmall, maxLines = 2,
                    overflow = TextOverflow.Ellipsis, color = if (on) accent else MaterialTheme.colorScheme.onSurfaceVariant)
            }
        } else if (stacked) {
            Column(Modifier.padding(14.dp, 10.dp)) {
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween) {
                    IconBadge(icon, tint)
                    indicator()
                }
                Spacer(Modifier.height(6.dp))
                label()
            }
        } else {
            Row(Modifier.padding(11.dp, 12.dp), verticalAlignment = Alignment.CenterVertically) {
                IconBadge(icon, tint, 32)
                Spacer(Modifier.width(10.dp))
                Column(Modifier.weight(1f)) { label() }
                indicator()
            }
        }
    }
}

/** Semantic tones for [StatusPill] (Supabase-inspired compact status badges, DESIGN.md §6). */
enum class StatusTone { Live, Info, Warn, Error, Muted }

/** Compact capsule status badge with a leading indicator dot and subtle hairline border. */
@Composable
fun StatusPill(
    text: String,
    modifier: Modifier = Modifier,
    tone: StatusTone = StatusTone.Muted,
    dot: Boolean = true,
) {
    val p = palette
    val accent = when (tone) {
        StatusTone.Live -> p.green
        StatusTone.Info -> p.blue
        StatusTone.Warn -> p.orange
        StatusTone.Error -> p.red
        StatusTone.Muted -> MaterialTheme.colorScheme.onSurfaceVariant
    }
    val bgAlpha = if (tone == StatusTone.Muted) 0.10f else if (p.dark) 0.18f else 0.12f
    val borderAlpha = if (tone == StatusTone.Muted) 0.22f else 0.34f
    Row(
        modifier
            .clip(CircleShape)
            .background(accent.copy(alpha = bgAlpha))
            .border(0.6.dp, accent.copy(alpha = borderAlpha), CircleShape)
            .padding(horizontal = 8.dp, vertical = 3.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(5.dp),
    ) {
        if (dot) Box(Modifier.size(6.dp).clip(CircleShape).background(accent))
        Text(
            text,
            style = MaterialTheme.typography.labelSmall.copy(
                fontWeight = FontWeight.Medium,
                fontFeatureSettings = "tnum",
            ),
            color = accent,
            maxLines = 1,
        )
    }
}

/** Clickable coordinate row with monospace telemetry digits, haptic feedback and tap-to-copy. */
@Composable
fun CoordinateRow(
    lat: Double,
    lon: Double,
    modifier: Modifier = Modifier,
    style: TextStyle = MaterialTheme.typography.titleMedium,
    color: Color = Color.Unspecified,
    onCopied: (() -> Unit)? = null,
) {
    val clipboard = LocalClipboardManager.current
    val haptic = LocalHapticFeedback.current
    val text = formatCoord(lat, lon)
    Row(
        modifier = modifier
            .clip(MaterialTheme.shapes.extraSmall)
            .clickable {
                clipboard.setText(AnnotatedString(text))
                haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                onCopied?.invoke()
            }
            .padding(vertical = 1.dp, horizontal = 2.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Text(text, style = style.copy(fontFamily = FontFamily.Monospace, fontWeight = FontWeight.Medium, fontFeatureSettings = "tnum"), color = color)
        Icon(
            Icons.Rounded.ContentCopy,
            contentDescription = "复制坐标",
            tint = if (color != Color.Unspecified) color.copy(alpha = 0.7f) else MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.size(15.dp),
        )
    }
}

@Composable
fun EmptyState(icon: ImageVector, title: String, detail: String, modifier: Modifier = Modifier) {
    Column(modifier.fillMaxWidth().padding(vertical = 56.dp, horizontal = 32.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        Icon(icon, null, tint = MaterialTheme.colorScheme.outline, modifier = Modifier.size(64.dp))
        Spacer(Modifier.size(16.dp))
        Text(title, style = MaterialTheme.typography.titleMedium)
        Spacer(Modifier.size(6.dp))
        Text(detail, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant,
            textAlign = androidx.compose.ui.text.style.TextAlign.Center)
    }
}

@Composable
fun ConfirmDialog(title: String, text: String, confirm: String = "确认", danger: Boolean = false, onDismiss: () -> Unit, onConfirm: () -> Unit) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = { Text(text) },
        confirmButton = {
            TextButton(onClick = { onConfirm(); onDismiss() }) {
                Text(confirm, color = if (danger) Danger else MaterialTheme.colorScheme.primary)
            }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("取消") } },
    )
}

/** Single text / number input dialog with end-of-text cursor init, multi-line wrapping for long names, and optional hint. */
@Composable
fun InputDialog(
    title: String,
    initial: String,
    label: String = "",
    hint: String? = null,
    number: Boolean = false,
    singleLine: Boolean = true,
    onDismiss: () -> Unit,
    onConfirm: (String) -> Unit,
) {
    var fieldValue by remember(initial) {
        mutableStateOf(TextFieldValue(text = initial, selection = TextRange(initial.length)))
    }
    val submit = { onConfirm(fieldValue.text.trim()); onDismiss() }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(
                    value = fieldValue,
                    onValueChange = { next ->
                        fieldValue = if (singleLine) {
                            val clean = next.text.replace("\r", "").replace("\n", "")
                            next.copy(
                                text = clean,
                                selection = TextRange(
                                    next.selection.start.coerceIn(0, clean.length),
                                    next.selection.end.coerceIn(0, clean.length),
                                ),
                            )
                        } else {
                            next
                        }
                    },
                    label = { if (label.isNotEmpty()) Text(label) },
                    trailingIcon = {
                        if (fieldValue.text.isNotEmpty()) {
                            IconButton(onClick = { fieldValue = TextFieldValue("") }) {
                                Icon(Icons.Rounded.Close, "清空")
                            }
                        }
                    },
                    singleLine = singleLine,
                    minLines = if (singleLine) 1 else 3,
                    maxLines = if (singleLine) 1 else 6,
                    keyboardOptions = KeyboardOptions(
                        keyboardType = if (number) KeyboardType.Decimal else KeyboardType.Text,
                        imeAction = if (singleLine) ImeAction.Done else ImeAction.Default,
                    ),
                    keyboardActions = KeyboardActions(onDone = { if (singleLine) submit() }),
                    modifier = Modifier.fillMaxWidth(),
                )
                if (hint != null) Text(hint, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        },
        confirmButton = { TextButton(onClick = submit) { Text("确定") } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("取消") } },
    )
}

/** Pre-simulation warning dialog alerting the user when 4G/5G cellular RAT or Wi-Fi power state mismatches simulated data. */
@Composable
fun ConsistencyWarningDialog(
    warnings: List<ConsistencyWarning>,
    onDismiss: () -> Unit,
    onContinue: () -> Unit,
) {
    val context = LocalContext.current
    fun openAction(action: String, fallback: String? = null) {
        val started = runCatching {
            context.startActivity(Intent(action).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        }.isSuccess
        if (!started && fallback != null) {
            runCatching {
                context.startActivity(Intent(fallback).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            }
        }
    }
    AlertDialog(
        onDismissRequest = onDismiss,
        icon = { Icon(Icons.Rounded.WarningAmber, null, tint = Danger) },
        title = { Text("环境状态一致性提示") },
        text = {
            Column(
                Modifier.heightIn(max = 360.dp).verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                warnings.forEach { w ->
                    Column(
                        Modifier.fillMaxWidth()
                            .clip(MaterialTheme.shapes.medium)
                            .background(Danger.copy(alpha = 0.12f))
                            .padding(12.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp),
                    ) {
                        Text(w.title, color = Danger, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
                        Text(w.detail, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurface)
                        Text(w.suggestion, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        when (w.kind) {
                            ConsistencyKind.WIFI_DISABLED -> TextButton(
                                onClick = { openAction(AndroidSettings.ACTION_WIFI_SETTINGS) },
                                contentPadding = androidx.compose.foundation.layout.PaddingValues(horizontal = 4.dp, vertical = 2.dp),
                            ) { Text("打开系统 Wi-Fi 设置") }
                            ConsistencyKind.NETWORK_GENERATION, ConsistencyKind.OPERATOR -> TextButton(
                                onClick = {
                                    openAction(
                                        AndroidSettings.ACTION_NETWORK_OPERATOR_SETTINGS,
                                        AndroidSettings.ACTION_WIRELESS_SETTINGS,
                                    )
                                },
                                contentPadding = androidx.compose.foundation.layout.PaddingValues(horizontal = 4.dp, vertical = 2.dp),
                            ) { Text("打开移动网络设置") }
                        }
                    }
                }
            }
        },
        confirmButton = {
            Button(onClick = onContinue, shape = CircleShape) { Text("仍要继续模拟") }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("取消") }
        },
    )
}

private val timeFormatters = ConcurrentHashMap<String, DateTimeFormatter>()

fun formatTime(time: Long, pattern: String = "yyyy-MM-dd HH:mm"): String {
    if (time <= 0) return ""
    val fmt = timeFormatters.getOrPut(pattern) { DateTimeFormatter.ofPattern(pattern, Locale.CHINA) }
    return Instant.ofEpochMilli(time).atZone(ZoneId.systemDefault()).format(fmt)
}

fun formatCoord(lat: Double, lon: Double) = String.format(Locale.ROOT, "%.6f, %.6f", lat, lon)

fun formatDistance(metres: Double): String =
    if (metres < 1000) String.format(Locale.ROOT, "%.0f 米", metres) else String.format(Locale.ROOT, "%.2f 公里", metres / 1000)

fun formatNumber(n: Double): String = if (n == Math.floor(n) && !n.isInfinite()) n.toLong().toString() else n.toString()

/** Formats a readable monospace summary of an [app.geoshift.data.EnvironmentRecord] for detail dialogs. */
fun formatEnvironmentDetails(e: app.geoshift.data.EnvironmentRecord): String = buildString {
    appendLine(e.name)
    if (e.folder.isNotBlank()) appendLine("文件夹：${e.folder}${if (e.autoCaptured) "（自动采集）" else ""}")
    else if (e.autoCaptured) appendLine("来源：自动采集")
    appendLine("坐标 ${formatCoord(e.position.lat, e.position.lon)}")
    e.deviceDistance?.let { appendLine("采集时设备距此 ${formatDistance(it)}") }
    if (e.note.isNotEmpty()) appendLine(e.note)
    appendLine()
    appendLine("卫星特征")
    val gnss = e.gnss
    append("· ${gnss?.let { app.geoshift.data.formatGnssSummary(it) } ?: "未采集"}")
    if (gnss != null && gnss.visibleSatellites > 0 && gnss.maxCn0 > 0.0) {
        append(" · 峰值 ${String.format(Locale.ROOT, "%.1f", gnss.maxCn0)} dB-Hz")
    }
    appendLine()
    appendLine()
    appendLine("基站 ${e.cells.size} 个")
    e.cells.forEach { c ->
        val metrics = app.geoshift.data.formatCellMetrics(c.type, c.mcc, c.mnc, c.area, c.cid, c.pci, c.channel, c.measuredDbm,
            registered = c.registered, bandwidthKhz = c.bandwidthKhz, timingAdvance = c.timingAdvance, quality = c.quality)
        appendLine("· ${c.type} · $metrics${if (c.registered) " · 已注册" else " · 邻区"}")
        if (c.subscriptionLabel.isNotEmpty()) appendLine("  ${c.subscriptionLabel}")
    }
    appendLine()
    appendLine("Wi-Fi ${e.wifi.size} 个")
    e.wifi.forEach { w -> appendLine("· ${w.ssid.ifEmpty { "隐藏网络" }} ${w.bssid} ${w.summary()}") }
}
