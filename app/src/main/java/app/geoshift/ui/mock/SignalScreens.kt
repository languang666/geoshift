package app.geoshift.ui.mock

import android.os.Build
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBackIos
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.CellTower
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.Delete
import androidx.compose.material.icons.rounded.Edit
import androidx.compose.material.icons.rounded.Wifi
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ListItem
import androidx.compose.material3.ListItemDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import android.os.SystemClock
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.mutableLongStateOf
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import app.geoshift.core.RadioSignal
import kotlinx.coroutines.delay
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.geoshift.core.CellSignalSample
import app.geoshift.core.CellSpec
import app.geoshift.core.CellType
import app.geoshift.data.CellPreset
import app.geoshift.data.CellDraft
import app.geoshift.core.radioAt
import app.geoshift.core.mhz
import app.geoshift.core.playbackBandwidth
import app.geoshift.core.primaryCell
import app.geoshift.data.ConsistencyWarning
import app.geoshift.data.Geoshift
import app.geoshift.data.RecordKind
import app.geoshift.data.Record
import app.geoshift.data.UserError
import app.geoshift.data.modeLabel
import app.geoshift.data.cellGroup
import app.geoshift.data.withRegistration
import app.geoshift.data.wifiGroup
import app.geoshift.data.ScanRow
import app.geoshift.data.ScannedCell
import app.geoshift.data.ScannedWifi
import app.geoshift.data.WifiPreset
import app.geoshift.data.buildSimCells
import app.geoshift.data.buildSimWifiScan
import app.geoshift.data.cellCidLabel
import app.geoshift.data.cellPciLabel
import app.geoshift.data.formatCellMetrics
import app.geoshift.data.cellMeasurements
import app.geoshift.ui.AppState
import app.geoshift.ui.AppViewModel
import app.geoshift.ui.components.ConfirmDialog
import app.geoshift.ui.components.ConsistencyWarningDialog
import app.geoshift.ui.components.EmptyState
import app.geoshift.ui.components.IconBadge
import app.geoshift.ui.components.IosSwitch
import app.geoshift.ui.components.PortalCard
import app.geoshift.ui.components.RowDivider
import app.geoshift.ui.components.SectionTitle
import app.geoshift.ui.components.SettingGroup
import app.geoshift.ui.components.SettingRow
import app.geoshift.ui.components.StatusPill
import app.geoshift.ui.components.StatusTone
import app.geoshift.ui.theme.Success

@Composable
private fun rememberSignalTime(enabled: Boolean, lowPower: Boolean): androidx.compose.runtime.LongState {
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    val clock = remember { mutableLongStateOf(SystemClock.elapsedRealtime()) }
    LaunchedEffect(lifecycle, enabled, lowPower) {
        if (enabled) lifecycle.repeatOnLifecycle(Lifecycle.State.RESUMED) {
            while (true) {
                clock.longValue = SystemClock.elapsedRealtime()
                delay(if (lowPower) 5000L else 1000L)
            }
        }
    }
    return clock
}

/** Shared page skeleton for the Wi-Fi and cell simulation screens. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun SignalPage(
    title: String,
    onBack: () -> Unit,
    onScan: () -> Unit,
    addLabel: String,
    onAdd: () -> Unit,
    content: androidx.compose.foundation.lazy.LazyListScope.() -> Unit,
) {
    Scaffold(
        topBar = {
            // iOS navigation bar: blue back button with the previous page's name, centred title, text action.
            Box(Modifier.fillMaxWidth().statusBarsPadding().height(52.dp).padding(horizontal = 4.dp)) {
                TextButton(onClick = onBack, modifier = Modifier.align(Alignment.CenterStart), contentPadding = PaddingValues(horizontal = 6.dp)) {
                    Icon(Icons.AutoMirrored.Rounded.ArrowBackIos, "返回", Modifier.size(20.dp)); Text("控制台", style = MaterialTheme.typography.bodyLarge)
                }
                Text(title, style = MaterialTheme.typography.titleMedium, modifier = Modifier.align(Alignment.Center))
                TextButton(onClick = onScan, modifier = Modifier.align(Alignment.CenterEnd)) { Text("扫描", style = MaterialTheme.typography.bodyLarge) }
            }
        },
        floatingActionButton = {
            androidx.compose.material3.Surface(
                onClick = onAdd,
                shape = CircleShape,
                color = MaterialTheme.colorScheme.primary,
                contentColor = MaterialTheme.colorScheme.onPrimary,
            ) {
                Row(Modifier.padding(horizontal = 20.dp, vertical = 14.dp), verticalAlignment = Alignment.CenterVertically) {
                    Icon(Icons.Rounded.Add, null, modifier = Modifier.size(22.dp))
                    Spacer(Modifier.width(6.dp))
                    Text(addLabel, style = MaterialTheme.typography.labelLarge)
                }
            }
        },
        containerColor = MaterialTheme.colorScheme.background,
    ) { padding ->
        LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(top = padding.calculateTopPadding(), bottom = padding.calculateBottomPadding() + 96.dp), content = content)
    }
}

@Composable
private fun SwitchCard(title: String, description: String, checked: Boolean, current: String?, status: String?, statusOk: Boolean, onToggle: (Boolean) -> Unit) {
    PortalCard(Modifier.padding(horizontal = 16.dp, vertical = 4.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(title, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                Text(description, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            Spacer(Modifier.width(8.dp))
            IosSwitch(checked, onToggle)
        }
        if (current != null) {
            Spacer(Modifier.size(10.dp))
            Text(
                "当前配置：$current",
                style = MaterialTheme.typography.bodySmall.copy(fontFamily = FontFamily.Monospace, fontFeatureSettings = "tnum"),
                color = MaterialTheme.colorScheme.onSurface,
            )
        }
        Spacer(Modifier.size(8.dp))
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            StatusPill(
                text = when {
                    status == null -> "待触发"
                    statusOk -> "系统已替换"
                    else -> "出现错误"
                },
                tone = when {
                    status == null -> StatusTone.Muted
                    statusOk -> StatusTone.Live
                    else -> StatusTone.Error
                },
            )
            Text(
                status ?: "配置保存不等于目标已收到，不改变实际无线网络。",
                style = MaterialTheme.typography.labelSmall.copy(
                    fontFamily = if (status != null) FontFamily.Monospace else FontFamily.Default,
                    fontFeatureSettings = "tnum",
                ),
                color = if (status != null && !statusOk) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

@Composable
private fun PresetItem(icon: ImageVector, title: String, subtitle: String, active: Boolean, onApply: () -> Unit, onEdit: () -> Unit, onDelete: () -> Unit) {
    ListItem(
        headlineContent = { Text(title, fontWeight = FontWeight.Medium, maxLines = 1, overflow = TextOverflow.Ellipsis) },
        supportingContent = {
            Text(
                subtitle,
                style = MaterialTheme.typography.labelSmall.copy(fontFamily = FontFamily.Monospace, fontFeatureSettings = "tnum"),
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
        },
        leadingContent = { if (active) IconBadge(Icons.Rounded.CheckCircle, tint = Success) else IconBadge(icon) },
        trailingContent = {
            Row {
                IconButton(onClick = onEdit) { Icon(Icons.Rounded.Edit, "编辑") }
                IconButton(onClick = onDelete) { Icon(Icons.Rounded.Delete, "删除") }
            }
        },
        colors = ListItemDefaults.colors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow),
        modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp).clip(MaterialTheme.shapes.large).clickable(onClick = onApply),
    )
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun <T> ScanSheet(
    title: String,
    rows: List<ScanRow<T>>,
    icon: ImageVector,
    applyAllLabel: String? = null,
    onApplyAll: (() -> Unit)? = null,
    onPick: (ScanRow<T>) -> Unit,
    onDismiss: () -> Unit,
) {
    ModalBottomSheet(onDismissRequest = onDismiss) {
        Text(title, style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.SemiBold, modifier = Modifier.padding(horizontal = 24.dp))
        Text("点击单条可保存为预设；或直接模拟本次扫描到的全部结果。刷新频率受系统限制。", style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(horizontal = 24.dp, vertical = 4.dp))
        if (applyAllLabel != null && onApplyAll != null && rows.isNotEmpty()) {
            Button(
                onClick = onApplyAll,
                shape = CircleShape,
                modifier = Modifier.fillMaxWidth().padding(horizontal = 24.dp, vertical = 8.dp),
            ) {
                Text(applyAllLabel)
            }
        }
        LazyColumn(Modifier.heightIn(max = 480.dp), contentPadding = PaddingValues(bottom = 24.dp)) {
            itemsIndexed(rows, key = { index, it -> "$index|${it.title}|${it.subtitle}" }) { _, row ->
                ListItem(
                    headlineContent = { Text(row.title) },
                    supportingContent = {
                        Text(
                            row.subtitle,
                            style = MaterialTheme.typography.labelSmall.copy(fontFamily = FontFamily.Monospace, fontFeatureSettings = "tnum"),
                        )
                    },
                    leadingContent = { IconBadge(icon, size = 36) },
                    colors = ListItemDefaults.colors(containerColor = androidx.compose.ui.graphics.Color.Transparent),
                    modifier = Modifier.clickable { onPick(row) },
                )
            }
        }
    }
}

// ---- Wi-Fi --------------------------------------------------------------------------------------

@Composable
fun WifiScreen(s: AppState, vm: AppViewModel, onBack: () -> Unit) {
    val r = s.runtime
    var editing by remember { mutableStateOf<WifiPreset?>(null) }
    var creating by remember { mutableStateOf<WifiDraft?>(null) }
    var deleting by remember { mutableStateOf<WifiPreset?>(null) }
    var scan by remember { mutableStateOf<List<ScanRow<ScannedWifi>>?>(null) }
    var groupOpen by remember { mutableStateOf(false) }
    var showWifiList by remember { mutableStateOf(true) }
    var band by remember { mutableStateOf("全部") }
    var details by remember { mutableStateOf<String?>(null) }
    var pendingWifiAction by remember { mutableStateOf<Pair<List<ConsistencyWarning>, () -> Unit>?>(null) }
    val status = s.reports["wifi"]
    val wifiList = r.wifiScan.ifEmpty { listOfNotNull(r.wifi) }
    val primary = r.wifi ?: wifiList.firstOrNull()
    val filtered = remember(wifiList, band) {
        wifiList.filter { band == "全部" || band == bandName(it.frequency) }
    }
    val sampleTime by rememberSignalTime(r.wifiEnabled && primary != null, s.settings.lowPerformanceMode)

    fun runWithWifiCheck(wifiCount: Int, action: () -> Unit) {
        vm.run<List<ConsistencyWarning>>(onDone = { warnings ->
            if (warnings.isEmpty()) action() else pendingWifiAction = warnings to action
        }) { checkWifiConsistency(wifiCount) }
    }

    SignalPage("Wi-Fi 模拟", onBack, onScan = {
        vm.toast("扫描Wi-Fi网络中...")
        vm.run<List<ScanRow<ScannedWifi>>>(onDone = { if (it.isEmpty()) vm.toast("未发现Wi-Fi网络或者未开启WIFI") else scan = it }) { scanWifi() }
    }, addLabel = "添加Wi-Fi", onAdd = { creating = WifiDraft() }) {
        item {
            SwitchCard(
                "Wi-Fi 模拟", "设置连接热点和附近热点，不改变实际连接。",
                checked = r.wifiEnabled,
                current = primary?.let {
                    val ssidText = it.ssid.ifBlank { "隐藏网络" }
                    val live = if (r.wifiEnabled) " · ${RadioSignal.wifiRssi(it, r.noiseSeed, sampleTime)} dBm" else ""
                    val count = if (wifiList.size > 1) " · 共 ${wifiList.size} 个热点" else ""
                    "$ssidText$live · ${it.bssid}$count"
                },
                status = status?.let { "${if (it.ok) "系统已替换" else "出现错误"} · ${it.detail}" },
                statusOk = status?.ok ?: true,
            ) { on ->
                if (on) runWithWifiCheck(wifiList.size.coerceAtLeast(1)) {
                    vm.run("模拟已开启") { setWifiEnabled(true) }
                } else {
                    vm.run("模拟已关闭") { setWifiEnabled(false) }
                }
            }
        }
        if (r.wifiEnabled && primary != null) item {
            SignalPlot(primary to r.noiseSeed, primary.ssid.ifBlank { "隐藏网络" },
                listOfNotNull("RSSI", bandName(primary.frequency), primary.radio?.modeLabel()?.let { "802.11$it" }).joinToString(" · "),
                s.settings.lowPerformanceMode) { RadioSignal.wifiRssi(primary, r.noiseSeed, it) }
        }
        if (wifiList.isNotEmpty()) {
            item {
                Spacer(Modifier.size(6.dp))
                SettingGroup {
                    SettingRow(
                        title = "当前模拟热点列表",
                        subtitle = "应用扫描 Wi-Fi 时将返回以下全部热点",
                        icon = Icons.Rounded.Wifi,
                        value = "${wifiList.size} 个 · ${if (showWifiList) "收起" else "展开"}",
                        onClick = { showWifiList = !showWifiList },
                    )
                }
            }
            if (showWifiList) {
                val bands = listOf("全部") + wifiList.map { bandName(it.frequency) }.distinct().sorted()
                item {
                    LaunchedEffect(bands) { if (band !in bands) band = "全部" }
                    Row(Modifier.horizontalScroll(rememberScrollState()).padding(horizontal = 16.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        bands.forEach { name ->
                            val count = if (name == "全部") wifiList.size else wifiList.count { bandName(it.frequency) == name }
                            FilterChip(selected = band == name, onClick = { band = name }, label = { Text("$name  $count") })
                        }
                    }
                }
                items(filtered.sortedByDescending { it.bssid == primary?.bssid }, key = { "ap-" + it.bssid }) { w ->
                    val level = if (r.wifiEnabled) RadioSignal.wifiRssi(w, r.noiseSeed, sampleTime) else w.rssi
                    val ap = ScannedWifi(w.ssid, w.bssid, level, w.frequency, w.radio)
                    PortalCard(Modifier.padding(horizontal = 16.dp, vertical = 3.dp).clickable {
                        details = if (details == w.bssid) null else w.bssid
                    }) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text(w.ssid.ifBlank { "隐藏网络" }, Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.titleSmall)
                            if (primary?.bssid == w.bssid) Text("主热点  ", color = MaterialTheme.colorScheme.tertiary, style = MaterialTheme.typography.labelSmall)
                            Text("$level dBm", style = MaterialTheme.typography.labelLarge.copy(fontFeatureSettings = "tnum"))
                        }
                        val meta = listOfNotNull(bandName(w.frequency), w.radio?.modeLabel()?.let { "802.11$it" }, w.bssid).joinToString(" · ")
                        Text(meta, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        if (details == w.bssid) Text(ap.summary(), style = MaterialTheme.typography.bodySmall)
                    }
                }
            }
        }
        item {
            TextButton(onClick = {
                if (s.wifiPresets.size < 2) vm.toast("请先添加至少两个预设") else groupOpen = true
            }, modifier = Modifier.fillMaxWidth()) { Text("组合多个热点") }
            SectionTitle("预设 · 点击单独应用")
        }
        if (s.wifiPresets.isEmpty()) item { EmptyState(Icons.Rounded.Wifi, "没有Wi-Fi预设", "点击「扫描」添加或一键模拟附近全部网络，也可手动创建") }
        items(s.wifiPresets, key = { it.id }) { p ->
            val spec = p.spec
            val subtitle = buildList {
                if (p.ssid.isBlank()) {
                    if (!p.name.startsWith("隐藏网络")) add("隐藏网络")
                } else if (p.name != p.ssid) add(p.ssid)
                add(p.bssid)
                add("${spec.frequency} MHz")
                spec.radio?.modeLabel()?.let { add("802.11$it") }
            }.joinToString(" · ")
            PresetItem(Icons.Rounded.Wifi, p.name, subtitle,
                active = r.wifiEnabled && spec in wifiList,
                onApply = { runWithWifiCheck(1) { vm.run("${p.name} 的Wi-Fi设置已应用") { applyWifiPreset(p.id) } } },
                onEdit = { editing = p }, onDelete = { deleting = p })
        }
    }

    if (groupOpen) GroupDialog(
        "组合多个热点", "连接热点", "附近热点", s.wifiPresets,
        remember(s.wifiPresets, wifiList) { wifiList.mapNotNull { w -> s.wifiPresets.find { it.spec == w }?.id } },
        { "${it.ssid.ifBlank { "隐藏网络" }} · ${it.bssid} · ${it.spec.frequency} MHz" }, { groupOpen = false },
    ) { chosen ->
        val group = wifiGroup(chosen)
        groupOpen = false
        runWithWifiCheck(group.size) {
            vm.run("已模拟 ${group.size} 个热点") { applyWifiGroup(chosen.map { it.id }) }
        }
    }
    val form = editing?.let { WifiDraft(it.name, it.ssid, it.bssid, it.scan) } ?: creating
    if (form != null) {
        WifiDialog(form, title = if (editing != null) "编辑Wi-Fi" else "添加Wi-Fi", onDismiss = { editing = null; creating = null }) { name, ap ->
            val id = editing?.id
            vm.run(if (id != null) "预设已更新" else "预设已添加", onDone = { _: String -> editing = null; creating = null }) { saveWifiPreset(name, ap.ssid, ap.bssid, id, ap) }
        }
    }
    deleting?.let { p ->
        ConfirmDialog("删除预设", "确定要删除「${p.name}」的Wi-Fi设置吗？", confirm = "删除", danger = true, onDismiss = { deleting = null }) {
            vm.run("预设已删除") { delete(RecordKind.WIFI, setOf(p.id)) }
        }
    }
    scan?.let { rows ->
        ScanSheet(
            title = "扫描到的Wi-Fi网络",
            rows = rows,
            icon = Icons.Rounded.Wifi,
            applyAllLabel = "模拟全部 ${rows.size} 个热点",
            onApplyAll = {
                val scanned = rows.map { it.value }
                scan = null
                runWithWifiCheck(buildSimWifiScan(scanned).size.coerceAtLeast(1)) {
                    vm.run<String>(onDone = vm::toast) { applyScannedWifi(scanned) }
                }
            },
            onPick = { row ->
                scan = null
                creating = WifiDraft(row.title, row.value.ssid, row.value.bssid, row.value)
            },
            onDismiss = { scan = null },
        )
    }
    pendingWifiAction?.let { (warnings, proceed) ->
        ConsistencyWarningDialog(
            warnings = warnings,
            onDismiss = { pendingWifiAction = null },
            onContinue = {
                pendingWifiAction = null
                proceed()
            },
        )
    }
}

// ---- Cell ---------------------------------------------------------------------------------------

@Composable
fun CellScreen(s: AppState, vm: AppViewModel, onBack: () -> Unit) {
    val r = s.runtime
    var editing by remember { mutableStateOf<CellPreset?>(null) }
    var creating by remember { mutableStateOf<CellDraft?>(null) }
    var deleting by remember { mutableStateOf<CellPreset?>(null) }
    var scan by remember { mutableStateOf<List<ScanRow<ScannedCell>>?>(null) }
    var groupOpen by remember { mutableStateOf(false) }
    var pendingNeighbor by remember { mutableStateOf<String?>(null) }
    var showCellList by remember { mutableStateOf(false) }
    var pendingCellAction by remember { mutableStateOf<Pair<List<ConsistencyWarning>, () -> Unit>?>(null) }
    val sampleTime by rememberSignalTime(r.cellEnabled && r.cells.isNotEmpty(), s.settings.lowPerformanceMode)
    val serving = r.cells.primaryCell()
    val status = s.reports["phone"] ?: s.reports["callbacks"]

    fun runWithCellCheck(cells: List<CellSpec>, action: () -> Unit) {
        vm.run<List<ConsistencyWarning>>(onDone = { warnings ->
            if (warnings.isEmpty()) action() else pendingCellAction = warnings to action
        }) { checkCellConsistency(cells) }
    }

    SignalPage("基站模拟", onBack, onScan = {
        vm.toast("扫描基站信息中...")
        vm.run<List<ScanRow<ScannedCell>>>(onDone = { if (it.isEmpty()) vm.toast("没有找到基站") else scan = it }) { scanCells() }
    }, addLabel = "添加基站", onAdd = {
        creating = CellDraft.manual(r.cells, s.cellPresets.map { it.cell })
    }) {
        item {
            SwitchCard(
                "基站模拟", "主小区与邻区可组合使用，不改变真实网络注册。",
                checked = r.cellEnabled,
                current = when {
                    serving != null -> formatCellSummary(serving) + if (r.cells.size > 1) " 等 ${r.cells.size} 个小区" else ""
                    r.cells.isNotEmpty() -> "仅 ${r.cells.size} 个邻区，无主小区"
                    else -> null
                },
                status = status?.let { "${if (it.ok) "系统已替换" else "出现错误"} · ${it.detail}" },
                statusOk = status?.ok ?: true,
            ) { on ->
                if (on) runWithCellCheck(r.cells) {
                    vm.run("基站模拟已开启") { setCellEnabled(true) }
                } else {
                    vm.run("基站模拟已关闭") { setCellEnabled(false) }
                }
            }
        }
        if (r.cellEnabled && serving != null) item {
            val mnc = serving.identityMnc
            SignalPlot(serving to r.noiseSeed, "${Geoshift.carrier(serving.mcc, mnc)} · ${serving.type}",
                "${serving.mcc}-$mnc  ·  主小区  ·  ${r.cells.count { !it.registered }} 个邻区",
                s.settings.lowPerformanceMode) { RadioSignal.cellSample(serving, r.noiseSeed, it).dbm }
            Row(Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 8.dp)) {
                val lte = serving.type == CellType.LTE || serving.type == CellType.NR
                listOf((if (lte) "TAC" else "区域码") to serving.area, (if (lte) "PCI" else "识别码") to serving.pci,
                    "频点" to serving.channel).forEach { (label, value) ->
                    Column(Modifier.weight(1f), horizontalAlignment = Alignment.CenterHorizontally) {
                        Text(label, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        Text(if (value < 0) "—" else value.toString(), style = MaterialTheme.typography.titleMedium)
                    }
                }
            }
            val metrics = listOfNotNull(serving.type.radioAt(serving.channel)?.label(),
                serving.playbackBandwidth()?.takeIf { serving.type == CellType.NR }?.let { "BW ${mhz(it)} MHz" }
            ) + cellMeasurements(serving.type, serving.registered, serving.bandwidthKhz,
                serving.timingAdvance, serving.quality, RadioSignal.cellSample(serving, r.noiseSeed, sampleTime))
            if (metrics.isNotEmpty()) Text(metrics.joinToString("  ·  "), Modifier.padding(horizontal = 20.dp),
                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        if (r.cells.size > 1 || (r.cells.isNotEmpty() && serving == null)) {
            item {
                Spacer(Modifier.size(6.dp))
                SettingGroup {
                    SettingRow(
                        title = "当前模拟小区列表",
                        subtitle = "应用读取基站列表时将返回以下全部小区",
                        icon = Icons.Rounded.CellTower,
                        value = "${r.cells.size} 个 · ${if (showCellList) "收起" else "展开"}",
                        onClick = { showCellList = !showCellList },
                    )
                    AnimatedVisibility(showCellList) {
                        Column {
                            r.cells.sortedBy { it !== serving }.forEach { c ->
                                RowDivider()
                                Column(Modifier.fillMaxWidth().padding(start = 60.dp, end = 16.dp, top = 8.dp, bottom = 8.dp)) {
                                    Text(
                                        "${c.type} · ${if (c === serving) "主小区" else if (c.registered) "辅小区" else "邻区"}",
                                        style = MaterialTheme.typography.bodyMedium,
                                    )
                                    Text(
                                        formatCellDetail(c, if (r.cellEnabled) RadioSignal.cellSample(c, r.noiseSeed, sampleTime) else null),
                                        style = MaterialTheme.typography.labelSmall.copy(fontFamily = FontFamily.Monospace, fontFeatureSettings = "tnum"),
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }
        item {
            TextButton(onClick = {
                when {
                    s.cellPresets.none { it.cell.registered } -> vm.toast("请先添加主小区预设")
                    s.cellPresets.size < 2 -> vm.toast("请再添加一个邻区或主小区预设")
                    else -> groupOpen = true
                }
            }, modifier = Modifier.fillMaxWidth()) { Text("组合主小区与邻区") }
            SectionTitle("预设 · 点主小区应用，点邻区组合")
        }
        if (s.cellPresets.isEmpty()) item { EmptyState(Icons.Rounded.CellTower, "没有基站预设", "点击「扫描」可添加或一键模拟全部基站小区，也可手动添加基站预设") }
        items(s.cellPresets, key = { it.id }) { p ->
            PresetItem(Icons.Rounded.CellTower, p.name,
                "${if (p.cell.registered) "主小区" else "邻区"} · ${p.cell.type} · ${formatCellDetail(p.cell)}",
                active = r.cellEnabled && r.cells.any { c -> p.cell.withRegistration(c.registered) == c },
                onApply = {
                    if (p.cell.registered) runWithCellCheck(listOf(p.cell)) {
                        vm.run("${p.name} 的基站设置已应用") { applyCellPreset(p.id) }
                    } else if (s.cellPresets.none { it.cell.registered }) vm.toast("请先添加主小区预设")
                    else { pendingNeighbor = p.id; groupOpen = true }
                },
                onEdit = { editing = p }, onDelete = { deleting = p })
        }
    }

    if (groupOpen) GroupDialog(
        "组合主小区与邻区", "主小区", "邻区", s.cellPresets,
        remember(s.cellPresets, r.cells, pendingNeighbor) {
            val current = r.cells.mapNotNull { c -> s.cellPresets.find { it.cell.withRegistration(c.registered) == c }?.id }
            (current + listOfNotNull(pendingNeighbor)).distinct()
        },
        { "${if (it.cell.registered) "主小区" else "邻区"} · ${it.cell.type} · ${formatCellDetail(it.cell)}" },
        { groupOpen = false; pendingNeighbor = null }, canLead = { it.cell.registered },
    ) { chosen ->
        val group = cellGroup(chosen, Build.VERSION.SDK_INT)
        pendingNeighbor = null
        groupOpen = false
        runWithCellCheck(group) {
            vm.run("已模拟主小区和 ${group.size - 1} 个邻区") { applyCellGroup(chosen.map { it.id }) }
        }
    }
    val form = editing?.let { CellDraft(it.name, it.cell) } ?: creating
    if (form != null) {
        val id = editing?.id
        CellDialog(form, title = if (editing != null) "编辑基站" else "添加基站", onDismiss = { editing = null; creating = null }) { name, cell ->
            vm.run(if (id != null) "基站预设已更新" else "基站预设已添加", onDone = { editing = null; creating = null }) { saveCellPreset(name, cell, id) }
        }
    }
    deleting?.let { p ->
        ConfirmDialog("删除预设", "确定要删除「${p.name}」的基站设置吗？", confirm = "删除", danger = true, onDismiss = { deleting = null }) {
            vm.run("基站预设已删除") { delete(RecordKind.CELLS, setOf(p.id)) }
        }
    }
    scan?.let { rows ->
        ScanSheet(
            title = "扫描到的基站",
            rows = rows,
            icon = Icons.Rounded.CellTower,
            applyAllLabel = "模拟全部 ${rows.size} 个小区",
            onApplyAll = {
                val scanned = rows.map { it.value }
                scan = null
                runWithCellCheck(buildSimCells(scanned, Build.VERSION.SDK_INT)) {
                    vm.run<String>(onDone = vm::toast) { applyScannedCells(scanned) }
                }
            },
            onPick = { row ->
                scan = null
                try { creating = CellDraft.scanned(row.title, row.value) } catch (e: UserError) { vm.toast(e.message.orEmpty()) }
            },
            onDismiss = { scan = null },
        )
    }
    pendingCellAction?.let { (warnings, proceed) ->
        ConsistencyWarningDialog(
            warnings = warnings,
            onDismiss = { pendingCellAction = null },
            onContinue = {
                pendingCellAction = null
                proceed()
            },
        )
    }
}

private fun CellSpec.carrierLabel(): String? {
    if (mcc.isBlank() || mnc.isBlank()) return null
    val label = "${Geoshift.carrier(mcc, mnc)} ($mcc-$mnc)"
    val broadcast = identityMnc
    return if (broadcast == mnc) label else "广播 ${Geoshift.carrier(mcc, broadcast)} ($mcc-$broadcast) · 注册 $label"
}

private fun formatCellSummary(c: CellSpec): String = buildList {
    add(c.type.name)
    c.carrierLabel()?.let { add(it) }
    if (c.cid >= 0) {
        add("${cellCidLabel(c.type.name)} ${c.cid}")
    } else if (c.pci >= 0 && c.type != CellType.GSM) {
        add("${cellPciLabel(c.type.name)} ${c.pci}")
    } else if (c.channel >= 0) {
        add("CH ${c.channel}")
    }
}.joinToString(" · ")

private fun formatCellDetail(c: CellSpec, live: CellSignalSample? = null): String {
    val metrics = formatCellMetrics(c.type.name, c.mcc, c.mnc, c.area, c.cid, c.pci, c.channel, c.dbm, includeCarrier = false,
        registered = c.registered, bandwidthKhz = c.bandwidthKhz, timingAdvance = c.timingAdvance, quality = c.quality, live = live)
    return c.carrierLabel()?.let { "$it · $metrics" } ?: metrics
}

/** Editor contents for a Wi-Fi preset. */
internal data class WifiDraft(val name: String = "", val ssid: String = "", val bssid: String = "", val scan: ScannedWifi? = null)

@Composable
private fun <T : Record> GroupDialog(
    title: String, primary: String, other: String, presets: List<T>, initial: List<String>,
    details: (T) -> String, onDismiss: () -> Unit, canLead: (T) -> Boolean = { true }, onApply: (List<T>) -> Unit,
) {
    var ids by remember { mutableStateOf(initial) }
    val byId = remember(presets) { presets.associateBy { it.id } }
    val selected = ids.mapNotNull(byId::get)
    val leader = selected.firstOrNull(canLead)
    val chosen = if (leader == null) selected else listOf(leader) + selected.filterNot { it.id == leader.id }
    var error by remember { mutableStateOf<String?>(null) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title, style = MaterialTheme.typography.titleLarge) },
        text = {
            Column {
                Text(if (presets.any { !canLead(it) }) "请选择一个$primary，可搭配多个$other。" else "第一个选中的预设作为$primary，其余作为$other。再次点击可取消选择。", style = MaterialTheme.typography.bodySmall)
                error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
                LazyColumn(Modifier.heightIn(max = 360.dp)) {
                    items(presets, key = { it.id }) { p ->
                        val active = p.id in ids
                        Row(Modifier.fillMaxWidth().clickable {
                            error = null
                            ids = if (active) ids - p.id else ids + p.id
                        }.padding(vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                            androidx.compose.material3.Checkbox(checked = active, onCheckedChange = null)
                            Spacer(Modifier.width(10.dp))
                            Column(Modifier.weight(1f)) {
                                Text(p.name, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                Text(details(p), style = MaterialTheme.typography.bodySmall)
                            }
                            if (leader?.id == p.id) Text(primary, color = MaterialTheme.colorScheme.primary)
                            else if (canLead(p)) TextButton(onClick = { ids = listOf(p.id) + (ids - p.id); error = null }) { Text("设为$primary") }
                        }
                    }
                }
            }
        },
        confirmButton = {
            TextButton(enabled = leader != null, onClick = {
                try { onApply(chosen) } catch (e: UserError) { error = e.message }
            }) { Text("应用（${chosen.size}）") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("取消") } },
    )
}


private fun bandName(mhz: Int) = when {
    mhz >= 5925 -> "6 GHz"
    mhz >= 4900 -> "5 GHz"
    else -> "2.4 GHz"
}
