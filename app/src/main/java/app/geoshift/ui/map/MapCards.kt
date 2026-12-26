package app.geoshift.ui.map

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.spring
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.gestures.detectDragGesturesAfterLongPress
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.Undo
import androidx.compose.material.icons.automirrored.rounded.Redo
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.Bookmark
import androidx.compose.material.icons.rounded.BookmarkAdd
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.DeleteSweep
import androidx.compose.material.icons.rounded.Directions
import androidx.compose.material.icons.rounded.DragHandle
import androidx.compose.material.icons.rounded.ExpandLess
import androidx.compose.material.icons.rounded.ExpandMore
import androidx.compose.material.icons.rounded.Info
import androidx.compose.material.icons.rounded.NearMe
import androidx.compose.material.icons.rounded.Pause
import androidx.compose.material.icons.rounded.PinDrop
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Radar
import androidx.compose.material.icons.rounded.Replay
import androidx.compose.material.icons.rounded.Stop
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.*
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.zIndex
import app.geoshift.core.LatLon
import app.geoshift.core.primaryCell
import app.geoshift.data.EnvironmentRecord
import app.geoshift.data.buildSimCells
import app.geoshift.data.RoadProfile
import app.geoshift.ui.AppState
import app.geoshift.ui.components.CoordinateRow
import app.geoshift.ui.components.formatCoord
import app.geoshift.ui.components.formatDistance
import app.geoshift.ui.components.formatTime
import app.geoshift.ui.components.glass
import app.geoshift.ui.theme.Danger
import app.geoshift.ui.theme.palette
import androidx.compose.ui.graphics.Brush
import app.geoshift.ui.theme.Warning
import kotlin.math.roundToInt

@Composable
internal fun BottomCard(modifier: Modifier = Modifier, animate: Boolean = true, content: @Composable () -> Unit) {
    Column(
        modifier.fillMaxWidth()
            .let { if (animate) it.animateContentSize() else it }
            .glass(MaterialTheme.shapes.extraLarge, elevation = 8.dp)
            .padding(horizontal = 14.dp, vertical = 11.dp),
    ) { content() }
}

/** Idle / running panel: state and position on the left, one round start-stop button on the right. */
@Composable
internal fun StatusCard(
    s: AppState,
    address: String,
    animate: Boolean = true,
    onToggle: () -> Unit,
    onPause: () -> Unit,
    onClearRoute: () -> Unit,
    onClearPoint: () -> Unit,
    onOpenSetup: () -> Unit,
    onCopyCoord: () -> Unit,
    confirmation: @Composable () -> Unit,
) {
    val r = s.runtime
    val haptic = LocalHapticFeedback.current
    val ready = s.settings.privacyAccepted && s.caps.preciseLocation &&
        (if (s.settings.xposed) s.caps.hookActive else s.caps.mockSelected)
    val live = MaterialTheme.colorScheme.tertiary
    var expanded by remember { mutableStateOf(false) }
    val threshold = with(androidx.compose.ui.platform.LocalDensity.current) { 24.dp.toPx() }
    BottomCard(animate = animate, modifier = Modifier.pointerInput(threshold) {
        var distance = 0f
        detectVerticalDragGestures(onDragStart = { distance = 0f }, onDragEnd = {
            if (kotlin.math.abs(distance) > threshold) expanded = distance < 0
        }) { _, dy -> distance += dy }
    }) {
        Box(Modifier.fillMaxWidth().clickable(onClickLabel = if (expanded) "收起状态" else "展开状态") { expanded = !expanded }.padding(bottom = 6.dp), contentAlignment = Alignment.Center) {
            Box(Modifier.size(36.dp, 4.dp).clip(CircleShape).background(MaterialTheme.colorScheme.outlineVariant))
        }
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Box(
                        Modifier.size(8.dp).clip(CircleShape).background(
                            when {
                                r.enabled && r.paused -> Warning
                                r.enabled -> live
                                r.error.isNotEmpty() -> Danger
                                else -> MaterialTheme.colorScheme.outline
                            },
                        ),
                    )
                    Spacer(Modifier.width(8.dp))
                    Text(
                        when {
                            r.enabled && r.routeFinished -> "路线已走完"
                            r.enabled && r.paused -> "路线已暂停"
                            r.enabled && r.routeMode -> "路线模拟中"
                            r.enabled -> "正在模拟"
                            r.error.isNotEmpty() -> "模拟启动失败"
                            else -> "未在模拟"
                        },
                        style = MaterialTheme.typography.labelLarge,
                        color = if (r.enabled) live else MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    if (r.enabled) {
                        Spacer(Modifier.width(10.dp))
                        app.geoshift.ui.components.SessionClock(r.simulationStartedAt)
                    }
                    if (s.currentRoute.size >= 2 && !r.enabled) {
                        Spacer(Modifier.width(8.dp))
                        Surface(
                            onClick = onClearRoute,
                            shape = CircleShape,
                            color = MaterialTheme.colorScheme.surfaceContainerHighest,
                        ) {
                            Row(
                                Modifier.padding(horizontal = 8.dp, vertical = 2.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Icon(Icons.Rounded.Close, "清除路线", Modifier.size(13.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
                                Spacer(Modifier.width(2.dp))
                                Text("清除路线", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                        }
                    } else if (!r.enabled && r.positionSet) {
                        Spacer(Modifier.width(8.dp))
                        Surface(
                            onClick = onClearPoint,
                            shape = CircleShape,
                            color = MaterialTheme.colorScheme.surfaceContainerHighest,
                        ) {
                            Row(
                                Modifier.padding(horizontal = 8.dp, vertical = 2.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Icon(Icons.Rounded.Close, "清除模拟点", Modifier.size(13.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
                                Spacer(Modifier.width(2.dp))
                                Text("清除模拟点", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                        }
                    }
                }
                Spacer(Modifier.size(4.dp))
                val hasPin = r.enabled || r.positionSet
                val name = if (hasPin) s.positionName.ifBlank { if (r.routeMode) "" else address } else ""
                if (name.isNotEmpty()) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(Icons.Rounded.Bookmark, null, Modifier.size(18.dp), tint = if (r.enabled) live else MaterialTheme.colorScheme.primary)
                        Spacer(Modifier.width(4.dp))
                        Text(
                            name, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold,
                            maxLines = 1, overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
                if (hasPin) {
                    CoordinateRow(
                        r.position.lat, r.position.lon,
                        style = if (name.isNotEmpty()) MaterialTheme.typography.bodyMedium else MaterialTheme.typography.titleMedium,
                        onCopied = onCopyCoord,
                    )
                } else {
                    Text("未设置模拟点", style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                if (name.isEmpty() || r.routeMode || (expanded && hasPin && address.isNotEmpty() && address != name)) Text(
                    when {
                        r.enabled && r.routeMode -> String.format(
                            java.util.Locale.ROOT, "%s · %.0f km/h · %d%%",
                            r.routeName.ifEmpty { "未命名路线" }, r.speed * 3.6, (r.progress * 100).toInt(),
                        )
                        !hasPin -> "点地图选点，或从收藏中选择位置 / 路线"
                        address.isNotEmpty() -> address
                        r.enabled -> "所有定位来源都在这个点"
                        else -> "轻点地图更换位置"
                    },
                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1, overflow = TextOverflow.Ellipsis,
                )
            }
            if (r.enabled && r.routeMode) {
                Surface(
                    onClick = {
                        haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                        onPause()
                    },
                    shape = CircleShape, color = MaterialTheme.colorScheme.secondaryContainer,
                    modifier = Modifier.size(48.dp),
                ) {
                    Box(contentAlignment = Alignment.Center) {
                        Icon(
                            when {
                                r.routeFinished -> Icons.Rounded.Replay
                                r.paused -> Icons.Rounded.PlayArrow
                                else -> Icons.Rounded.Pause
                            },
                            when {
                                r.routeFinished -> "重新开始"
                                r.paused -> "继续"
                                else -> "暂停"
                            },
                        )
                    }
                }
                Spacer(Modifier.width(10.dp))
            }
            PointToggle(r.enabled, onToggle = onToggle)
        }
        if (r.enabled && !r.routeMode && r.positionSet) confirmation()
        if (expanded) {
            if (r.enabled && s.currentRoute.size >= 2) TextButton(onClick = onClearRoute) { Text("清除路线") }
            app.geoshift.ui.components.SignalSummary(s)
            Text(if (s.settings.xposed) "Xposed · 系统级模拟" else "Android · 标准模拟",
                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        if (r.enabled && r.routeMode) {
            Spacer(Modifier.size(12.dp))
            LinearProgressIndicator(
                progress = { r.progress.toFloat() },
                modifier = Modifier.fillMaxWidth().clip(CircleShape),
                color = live, drawStopIndicator = {},
            )
        }
        if (r.error.isNotEmpty() && !r.enabled) {
            Spacer(Modifier.size(8.dp))
            Text(r.error, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
        }
        if (!ready) {
            Spacer(Modifier.size(12.dp))
            Row(
                Modifier.fillMaxWidth().clip(MaterialTheme.shapes.medium).background(MaterialTheme.colorScheme.primaryContainer)
                    .clickable(onClick = onOpenSetup).padding(horizontal = 12.dp, vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    "定位设置待完成", style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onPrimaryContainer, modifier = Modifier.weight(1f),
                )
                Text("去设置", style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.primary)
            }
        }
    }
}

@Composable
internal fun PreviewCard(
    point: LatLon,
    address: String,
    addressLoading: Boolean,
    onRetryAddress: (() -> Unit)?,
    onSetupKey: (() -> Unit)?,
    distance: Double,
    running: Boolean,
    animate: Boolean = true,
    onClose: () -> Unit,
    onSetVirtual: () -> Unit,
    onBorrow: () -> Unit,
    onStart: () -> Unit,
    onRouteTo: () -> Unit,
    onSave: () -> Unit,
    onCopyCoord: () -> Unit,
) {
    BottomCard(animate = animate) {
        Row(verticalAlignment = Alignment.Top) {
            Column(Modifier.weight(1f)) {
                Text("选中位置 · 距模拟位置 ${formatDistance(distance)}", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.primary)
                Text(
                    when {
                        address.isNotEmpty() -> address
                        addressLoading -> "正在获取地址…"
                        onRetryAddress != null -> "暂未获取到地址，可直接使用坐标"
                        else -> "未知地址"
                    },
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.SemiBold,
                    color = if (address.isEmpty() && addressLoading) MaterialTheme.colorScheme.onSurfaceVariant else MaterialTheme.colorScheme.onSurface,
                    maxLines = 2, overflow = TextOverflow.Ellipsis,
                )
                Spacer(Modifier.size(4.dp))
                CoordinateRow(point.lat, point.lon, style = MaterialTheme.typography.bodySmall, onCopied = onCopyCoord)
                if (address.isBlank() && !addressLoading && onRetryAddress != null) {
                    Row {
                        TextButton(onClick = onRetryAddress) { Text("重试") }
                        if (onSetupKey != null) TextButton(onClick = onSetupKey) { Text("设置高德 Key") }
                    }
                }
            }
            IconButton(onClick = onClose) { Icon(Icons.Rounded.Close, "关闭") }
        }
        Spacer(Modifier.size(14.dp))
        // One clear main action, then the secondary ones as equal labelled tiles.
        StartHereButton(running, onClick = if (running) onSetVirtual else onStart)
        Spacer(Modifier.size(10.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            if (!running) ActionTile(Icons.Rounded.PinDrop, "设为模拟点", Modifier.weight(1f), onSetVirtual)
            ActionTile(Icons.Rounded.Radar, "借用环境", Modifier.weight(1f), onBorrow)
            ActionTile(Icons.Rounded.Directions, "规划路线", Modifier.weight(1f), onRouteTo)
            ActionTile(Icons.Rounded.BookmarkAdd, "收藏", Modifier.weight(1f), onSave)
        }
    }
}

@Composable
internal fun EnvironmentPreviewCard(
    env: EnvironmentRecord,
    distance: Double,
    running: Boolean,
    animate: Boolean = true,
    onClose: () -> Unit,
    onApply: () -> Unit,
    onDelete: () -> Unit,
    onMultiSelect: () -> Unit,
    onDetail: () -> Unit,
    onMoveHere: () -> Unit,
    onCopyCoord: () -> Unit,
) {
    val primaryCell = remember(env.cells) { buildSimCells(env.cells, android.os.Build.VERSION.SDK_INT).primaryCell() }
    val radioLine = buildString {
        append("基站 ${env.cells.size}")
        primaryCell?.let { append("（主 ${it.type}）") }
        append(" · Wi-Fi ${env.wifi.size}")
        env.gnss?.let { append(" · 卫星 ${it.visibleSatellites} 颗") }
    }
    BottomCard(animate = animate) {
        Row(verticalAlignment = Alignment.Top) {
            Column(Modifier.weight(1f)) {
                val badge = buildString {
                    append(if (env.autoCaptured) "自动采集点" else "环境记录")
                    if (env.folder.isNotBlank()) append(" · ${env.folder}")
                }
                Text(badge, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.primary)
                Text(
                    env.name,
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
                Spacer(Modifier.size(4.dp))
                Row(verticalAlignment = Alignment.CenterVertically) {
                    CoordinateRow(env.position.lat, env.position.lon, style = MaterialTheme.typography.bodySmall, onCopied = onCopyCoord)
                    Text(
                        " · 距当前 ${formatDistance(distance)}",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f, fill = false),
                    )
                }
                Spacer(Modifier.size(2.dp))
                Text(
                    "$radioLine · ${formatTime(env.createdAt, "MM-dd HH:mm")}",
                    style = MaterialTheme.typography.labelSmall.copy(fontFamily = FontFamily.Monospace, fontFeatureSettings = "tnum"),
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            IconButton(onClick = onClose) { Icon(Icons.Rounded.Close, "关闭") }
        }
        Spacer(Modifier.size(14.dp))
        Button(
            onClick = onApply,
            modifier = Modifier.fillMaxWidth().heightIn(min = 50.dp),
            shape = MaterialTheme.shapes.large,
        ) {
            Icon(Icons.Rounded.PlayArrow, null, Modifier.size(20.dp))
            Spacer(Modifier.width(8.dp))
            Text("载入并开始模拟此环境", style = MaterialTheme.typography.titleSmall, maxLines = 1)
        }
        Spacer(Modifier.size(10.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            ActionTile(Icons.Rounded.Info, "详情", Modifier.weight(1f), onDetail)
            ActionTile(Icons.Rounded.Check, "多选", Modifier.weight(1f), onMultiSelect)
            ActionTile(Icons.Rounded.DeleteSweep, "删除", Modifier.weight(1f), onDelete)
            ActionTile(if (running) Icons.Rounded.NearMe else Icons.Rounded.PinDrop, if (running) "移到这里" else "设为位置", Modifier.weight(1f), onMoveHere)
        }
    }
}

/** Secondary action of the selection card: icon over a short label, never truncated. */
@Composable
private fun ActionTile(icon: ImageVector, label: String, modifier: Modifier, onClick: () -> Unit) {
    Surface(
        onClick = onClick,
        modifier = modifier.heightIn(min = 60.dp),
        shape = MaterialTheme.shapes.large,
        color = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.7f),
        contentColor = MaterialTheme.colorScheme.onPrimaryContainer,
    ) {
        Column(
            Modifier.padding(vertical = 9.dp, horizontal = 4.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.Center,
        ) {
            Icon(icon, null, Modifier.size(22.dp), tint = MaterialTheme.colorScheme.primary)
            Spacer(Modifier.size(4.dp))
            Text(label, style = MaterialTheme.typography.labelMedium, maxLines = 1)
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun RouteEditorCard(
    editingName: String,
    nodes: List<LatLon>,
    showNodes: Boolean,
    length: Double,
    profile: RoadProfile,
    roadStatus: String?,
    roadFailed: Boolean,
    canUndo: Boolean,
    startEnabled: Boolean,
    starting: Boolean,
    canRedo: Boolean,
    onRedo: () -> Unit,
    animate: Boolean = true,
    onToggleNodes: () -> Unit,
    onFocusNode: (LatLon) -> Unit,
    onInsertAfterNode: (Int) -> Unit,
    onRemoveNode: (Int) -> Unit,
    onMoveNode: (from: Int, to: Int) -> Unit,
    onProfile: (RoadProfile) -> Unit,
    onUndo: () -> Unit,
    onClear: () -> Unit,
    onSave: () -> Unit,
    onStart: () -> Unit,
    onClose: () -> Unit,
) {
    val count = nodes.size
    BottomCard(animate = animate) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(
                    if (editingName.isNotEmpty()) "编辑路线 · $editingName" else "路线编辑",
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.primary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Text("$count 个点位 · ${formatDistance(length)}", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
            }
            if (count > 0) {
                TextButton(onClick = onToggleNodes, contentPadding = PaddingValues(horizontal = 8.dp, vertical = 4.dp)) {
                    Text("节点", maxLines = 1)
                    Icon(if (showNodes) Icons.Rounded.ExpandLess else Icons.Rounded.ExpandMore, null, Modifier.size(18.dp))
                }
            }
            IconButton(onClick = onClose) { Icon(Icons.Rounded.Close, "退出编辑") }
        }
        AnimatedVisibility(showNodes && nodes.isNotEmpty()) {
            val haptic = LocalHapticFeedback.current
            val fallbackRowPx = with(LocalDensity.current) { 44.dp.toPx() }
            var dragFrom by remember { mutableStateOf<Int?>(null) }
            var dragTo by remember { mutableStateOf<Int?>(null) }
            var dragOffset by remember { mutableFloatStateOf(0f) }
            var rowHeightPx by remember { mutableFloatStateOf(0f) }
            // Stable per-point keys: duplicate coordinates get an occurrence suffix.
            val nodeKeys = remember(nodes) {
                val seen = HashMap<LatLon, Int>()
                nodes.map { p ->
                    val n = (seen[p] ?: 0) + 1
                    seen[p] = n
                    "${p.lat}:${p.lon}#$n"
                }
            }
            LaunchedEffect(nodes.size) {
                if (dragFrom != null && dragFrom !in nodes.indices) {
                    dragFrom = null
                    dragTo = null
                    dragOffset = 0f
                }
            }
            Column {
                Text(
                    "长按点位拖动排序",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(start = 12.dp, top = 2.dp, bottom = 2.dp),
                )
                LazyColumn(
                    Modifier.fillMaxWidth().padding(vertical = 2.dp).heightIn(max = 176.dp)
                        .clip(MaterialTheme.shapes.medium)
                        .background(MaterialTheme.colorScheme.surfaceContainerLow),
                ) {
                    itemsIndexed(nodes, key = { i, _ -> nodeKeys[i] }) { index, p ->
                        val tag = when {
                            index == 0 -> "起点"
                            index == nodes.lastIndex && nodes.size > 1 -> "终点"
                            else -> "#${index + 1}"
                        }
                        val tagColor = when {
                            index == 0 -> MaterialTheme.colorScheme.tertiary
                            index == nodes.lastIndex && nodes.size > 1 -> Danger
                            else -> MaterialTheme.colorScheme.primary
                        }
                        val dragging = dragFrom == index
                        val step = rowHeightPx.takeIf { it > 0f } ?: fallbackRowPx
                        val from = dragFrom
                        val to = dragTo
                        val shiftTarget = when {
                            from == null || to == null || index == from -> 0f
                            from < to && index in (from + 1)..to -> -step
                            from > to && index in to until from -> step
                            else -> 0f
                        }
                        val shift by animateFloatAsState(
                            targetValue = shiftTarget,
                            animationSpec = if (animate && from != null) spring(dampingRatio = 0.8f, stiffness = 500f) else snap(),
                            label = "nodeShift",
                        )
                        val rowOffset = if (dragging) dragOffset else shift
                        Column(
                            Modifier
                                .zIndex(if (dragging) 1f else 0f)
                                .offset { IntOffset(0, rowOffset.roundToInt()) }
                                .onSizeChanged { if (rowHeightPx <= 0f) rowHeightPx = it.height.toFloat() },
                        ) {
                        Row(
                            Modifier.fillMaxWidth()
                                .shadow(if (dragging) 6.dp else 0.dp, MaterialTheme.shapes.small)
                                .background(
                                    if (dragging) MaterialTheme.colorScheme.surfaceContainerHigh else Color.Transparent,
                                    MaterialTheme.shapes.small,
                                )
                                .padding(start = 12.dp, end = 4.dp, top = 4.dp, bottom = 4.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            // Drag only from the label/coordinate area so the + / x buttons keep their taps.
                            Row(
                                Modifier.weight(1f).height(32.dp)
                                    .clickable(onClickLabel = "定位到该节点") { onFocusNode(p) }
                                    .semantics {
                                        val actions = buildList {
                                            if (index > 0) add(CustomAccessibilityAction("上移") { onMoveNode(index, index - 1); true })
                                            if (index < nodes.lastIndex) add(CustomAccessibilityAction("下移") { onMoveNode(index, index + 1); true })
                                        }
                                        if (actions.isNotEmpty()) customActions = actions
                                    }
                                    .pointerInput(index, nodes.size) {
                                        detectDragGesturesAfterLongPress(
                                            onDragStart = {
                                                dragFrom = index
                                                dragTo = index
                                                dragOffset = 0f
                                                haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                                            },
                                            onDrag = { change, dragAmount ->
                                                change.consume()
                                                val liveStep = rowHeightPx.takeIf { it > 0f } ?: fallbackRowPx
                                                dragOffset = (dragOffset + dragAmount.y)
                                                    .coerceIn(-liveStep * index, liveStep * (nodes.lastIndex - index))
                                                val target = (index + (dragOffset / liveStep).roundToInt())
                                                    .coerceIn(0, nodes.lastIndex)
                                                if (target != dragTo) dragTo = target
                                            },
                                            onDragEnd = {
                                                val start = dragFrom
                                                val target = dragTo
                                                dragFrom = null
                                                dragTo = null
                                                dragOffset = 0f
                                                if (start != null && target != null && start != target) onMoveNode(start, target)
                                            },
                                            onDragCancel = {
                                                dragFrom = null
                                                dragTo = null
                                                dragOffset = 0f
                                            },
                                        )
                                    },
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Text(
                                    tag,
                                    style = MaterialTheme.typography.labelMedium,
                                    fontWeight = FontWeight.SemiBold,
                                    color = tagColor,
                                    modifier = Modifier.width(36.dp),
                                )
                                Text(
                                    formatCoord(p.lat, p.lon),
                                    style = MaterialTheme.typography.bodySmall.copy(fontFamily = FontFamily.Monospace, fontFeatureSettings = "tnum"),
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                    modifier = Modifier.weight(1f),
                                )
                                Icon(
                                    Icons.Rounded.DragHandle,
                                    null,
                                    tint = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.7f),
                                    modifier = Modifier.size(16.dp),
                                )
                            }
                            if (index < nodes.lastIndex) {
                                IconButton(onClick = { onInsertAfterNode(index) }, modifier = Modifier.size(32.dp)) {
                                    Icon(Icons.Rounded.Add, "在 $tag 后插入中点", tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(16.dp))
                                }
                            }
                            IconButton(onClick = { onRemoveNode(index) }, modifier = Modifier.size(32.dp)) {
                                Icon(Icons.Rounded.Close, "删除节点 $tag", tint = Danger, modifier = Modifier.size(16.dp))
                            }
                        }
                        if (index < nodes.lastIndex) HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f))
                        }
                    }
                }
            }
        }
        val modes = RoadProfile.entries
        val largeText = LocalDensity.current.fontScale > 1.3f
        val modeLayout = if (largeText) Modifier.horizontalScroll(rememberScrollState()).width(420.dp)
            else Modifier.fillMaxWidth()
        app.geoshift.ui.components.Segmented(modes.map { it.label }, modes.indexOf(profile), modeLayout) { i ->
            if (!starting) onProfile(modes[i])
        }
        Spacer(Modifier.size(5.dp))
        if (roadStatus != null) Text(
            roadStatus, style = MaterialTheme.typography.bodySmall,
            color = if (roadFailed) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant,
            maxLines = 2, overflow = TextOverflow.Ellipsis,
        )
        Spacer(Modifier.size(8.dp))
        val compact = PaddingValues(horizontal = 4.dp, vertical = 9.dp)
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            IconButton(onClick = onUndo, enabled = canUndo && !starting) {
                Icon(Icons.AutoMirrored.Rounded.Undo, "撤销", Modifier.size(20.dp))
            }
            IconButton(onClick = onRedo, enabled = canRedo && !starting) {
                Icon(Icons.AutoMirrored.Rounded.Redo, "重做", Modifier.size(20.dp))
            }
            IconButton(onClick = onClear, enabled = count > 0 && !starting) {
                Icon(Icons.Rounded.DeleteSweep, "清空", Modifier.size(20.dp))
            }
            androidx.compose.material3.FilledTonalButton(
                onClick = onSave, enabled = startEnabled, modifier = Modifier.weight(1f), contentPadding = compact,
            ) { Text("保存", maxLines = 1) }
            Spacer(Modifier.width(8.dp))
            Button(onClick = onStart, enabled = startEnabled, modifier = Modifier.weight(1f), contentPadding = compact) {
                if (starting) androidx.compose.material3.CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp)
                else Text("开始", maxLines = 1)
            }
        }
    }
}


@Composable
internal fun ConfirmPointRow(s: AppState, vm: app.geoshift.ui.AppViewModel) {
    val r = s.runtime
    val target = app.geoshift.data.PointConfirmation(r.position, r.noiseSeed, s.settings.backend)
    var checking by remember(target) { mutableStateOf(false) }
    var result by remember(target) { mutableStateOf<String?>(null) }
    Row(Modifier.fillMaxWidth().padding(top = 4.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(
            text = if (checking) "正在重新发送并核对…" else result ?: "重新发送并核对当前坐标",
            modifier = Modifier.weight(1f).padding(end = 8.dp),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        ConfirmLocationButton(checking) {
            checking = true
            vm.run<String>(
                onDone = { result = it; checking = false },
                onError = { result = "位置未确认，请重试"; checking = false },
            ) { confirmPoint(target) }
        }
    }
}

@Composable
internal fun PointToggle(running: Boolean, modifier: Modifier = Modifier, onToggle: () -> Unit) {
    val haptic = LocalHapticFeedback.current
    Surface(
        onClick = {
            haptic.performHapticFeedback(HapticFeedbackType.LongPress)
            onToggle()
        },
        shape = CircleShape, shadowElevation = 2.dp,
        color = if (running) Danger else MaterialTheme.colorScheme.primary,
        contentColor = Color.White, modifier = modifier.size(54.dp),
    ) {
        Box(contentAlignment = Alignment.Center) {
            Icon(
                if (running) Icons.Rounded.Stop else Icons.Rounded.PlayArrow,
                if (running) "停止模拟" else "开始模拟",
                Modifier.size(30.dp),
            )
        }
    }
}

@Composable
internal fun StartHereButton(running: Boolean, modifier: Modifier = Modifier, onClick: () -> Unit) {
    val p = palette
    val shape = if (p.style == app.geoshift.data.VisualStyle.FOREST) CircleShape else MaterialTheme.shapes.large
    val gradient = if (p.lowPower) Modifier else Modifier.background(Brush.horizontalGradient(listOf(p.blue, p.accent)), shape)
    Button(
        onClick = onClick,
        modifier = modifier.fillMaxWidth().heightIn(min = 50.dp).then(gradient),
        colors = androidx.compose.material3.ButtonDefaults.buttonColors(
            containerColor = if (p.lowPower) p.blue else androidx.compose.ui.graphics.Color.Transparent,
            contentColor = MaterialTheme.colorScheme.onPrimary),
        shape = shape,
    ) {
        Icon(if (running) Icons.Rounded.NearMe else Icons.Rounded.PlayArrow, null, Modifier.size(20.dp))
        Spacer(Modifier.width(8.dp))
        Text(if (running) "移到这里" else "从这里开始模拟", style = MaterialTheme.typography.titleSmall, maxLines = 1)
    }
}

@Composable
internal fun ConfirmLocationButton(checking: Boolean, modifier: Modifier = Modifier, onClick: () -> Unit) {
    OutlinedButton(
        modifier = modifier,
        enabled = !checking,
        onClick = onClick,
        contentPadding = PaddingValues(horizontal = 14.dp, vertical = 6.dp),
    ) { Text(if (checking) "确认中…" else "确认位置") }
}
