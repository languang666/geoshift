package app.geoshift.ui.history

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.border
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
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.Sort
import androidx.compose.material.icons.rounded.Checklist
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.CreateNewFolder
import androidx.compose.material.icons.rounded.Delete
import androidx.compose.material.icons.rounded.Download
import androidx.compose.material.icons.automirrored.rounded.DriveFileMove
import androidx.compose.material.icons.rounded.Edit
import androidx.compose.material.icons.rounded.FileOpen
import androidx.compose.material.icons.rounded.Folder
import androidx.compose.material.icons.rounded.FolderOpen
import androidx.compose.material.icons.rounded.KeyboardArrowDown
import androidx.compose.material.icons.rounded.KeyboardArrowUp
import androidx.compose.material.icons.rounded.Map
import androidx.compose.material.icons.rounded.MoreVert
import androidx.compose.material.icons.rounded.Place
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Radar
import androidx.compose.material.icons.rounded.Route
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.SwapVert
import androidx.compose.material.icons.rounded.Upload
import androidx.compose.material.icons.rounded.VerticalAlignTop
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Checkbox
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ListItem
import androidx.compose.material3.ListItemDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.RadioButton
import androidx.compose.material3.SwipeToDismissBox
import androidx.compose.material3.SwipeToDismissBoxValue
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TextField
import androidx.compose.material3.TextFieldDefaults
import androidx.compose.material3.rememberSwipeToDismissBoxState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import kotlinx.coroutines.launch
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.geoshift.core.LatLon
import app.geoshift.data.ConsistencyWarning
import android.content.Intent
import android.provider.Settings as AndroidSettings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.repeatOnLifecycle
import kotlinx.coroutines.withContext
import kotlinx.coroutines.Dispatchers
import app.geoshift.data.buildSimCells
import app.geoshift.data.buildSimWifiScan
import app.geoshift.data.radioStatus
import app.geoshift.data.EnvironmentRecord
import app.geoshift.ui.AppState
import app.geoshift.data.RoadProfile
import app.geoshift.data.SavedRoute
import app.geoshift.ui.AppViewModel
import app.geoshift.ui.components.Segmented
import app.geoshift.ui.components.ConfirmDialog
import app.geoshift.ui.components.ConsistencyWarningDialog
import app.geoshift.ui.components.EmptyState
import app.geoshift.ui.components.IconBadge
import app.geoshift.ui.components.InputDialog
import app.geoshift.ui.components.PageHeader
import app.geoshift.ui.components.formatCoord
import app.geoshift.ui.components.formatDistance
import app.geoshift.ui.components.formatEnvironmentDetails
import app.geoshift.ui.components.formatTime
import app.geoshift.ui.map.EnvironmentMapPreview
import app.geoshift.ui.map.RouteMapPreview
import app.geoshift.ui.map.VectorMap
import app.geoshift.ui.map.MapCamera
import app.geoshift.data.DeviceRadioState
import app.geoshift.data.editCollection
import app.geoshift.data.duplicates
import app.geoshift.data.environmentNetworkGen
import app.geoshift.core.carrierName
import app.geoshift.ui.theme.Danger
import app.geoshift.ui.theme.isDark

private const val FOLDER_ALL = "__ALL__"
private const val FOLDER_UNGROUPED = ""

private enum class Sort(val label: String) { CUSTOM("自定义顺序"), NEWEST("最新添加"), OLDEST("最早添加"), NAME("按名称排序") }

private data class HistoryRow(
    val key: String, val id: String, val name: String, val detail: String, val time: Long,
    val icon: ImageVector, val position: LatLon?,
)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun HistoryScreen(
    s: AppState,
    vm: AppViewModel,
    contentPadding: PaddingValues,
    initialTab: Int,
    onShowOnMap: (LatLon) -> Unit,
    onRouteEndOnMap: (LatLon) -> Unit,
    onShowEnvironmentOnMap: (EnvironmentRecord) -> Unit = { onShowOnMap(it.position) },
    onEditRoute: (SavedRoute) -> Unit,
    onGoMock: () -> Unit,
    onExport: () -> Unit,
    onImportGpx: () -> Unit = {},
    onExportGpx: (String, String) -> Unit = { _, _ -> },
) {
    var tab by rememberSaveable(initialTab) { mutableIntStateOf(initialTab) }
    var view by rememberSaveable { mutableIntStateOf(0) }
    var filterMenu by remember { mutableStateOf(false) }
    var origin by rememberSaveable { mutableStateOf("") }
    var generation by rememberSaveable { mutableStateOf("") }
    var carrier by rememberSaveable { mutableStateOf("") }
    val filters = listOf(origin, generation, carrier).count { it.isNotBlank() }
    val environmentsById = remember(s.environments) { s.environments.associateBy { it.id } }
    var currentNetwork by remember { mutableStateOf<DeviceRadioState?>(null) }
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    LaunchedEffect(tab, lifecycle) {
        if (tab == 2) lifecycle.repeatOnLifecycle(Lifecycle.State.RESUMED) {
            currentNetwork = withContext(Dispatchers.IO) {
                try { vm.engine.scanner.currentRadioState() } catch (_: SecurityException) { null }
            }
        }
    }
    var query by rememberSaveable { mutableStateOf("") }
    var sort by rememberSaveable { mutableStateOf(Sort.CUSTOM) }
    var selectedFolder by rememberSaveable { mutableStateOf(FOLDER_ALL) }
    var sortMenu by remember { mutableStateOf(false) }
    var sheet by remember { mutableStateOf<HistoryRow?>(null) }
    var confirmDelete by remember { mutableStateOf<HistoryRow?>(null) }
    var rename by remember { mutableStateOf<HistoryRow?>(null) }
    var detail by remember { mutableStateOf<String?>(null) }
    var selectionMode by rememberSaveable { mutableStateOf(false) }
    var reorderMode by rememberSaveable { mutableStateOf(false) }
    var selectedIds by remember { mutableStateOf<Set<String>>(emptySet()) }
    var exportIds by rememberSaveable { mutableStateOf(arrayOf<String>()) }
    val exportSelected = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/json")) { uri ->
        val ids = exportIds.toSet()
        exportIds = emptyArray()
        if (uri != null && ids.isNotEmpty()) vm.run("已导出 ${ids.size} 条环境记录，可在设置中导入备份") {
            exportEnvironmentsTo(uri, ids)
        }
    }
    fun exportRecords(ids: Set<String>) {
        exportIds = ids.toTypedArray()
        exportSelected.launch("geoshift-environments-${System.currentTimeMillis()}.json")
    }
    var batchEdit by remember { mutableStateOf("") }
    var duplicateIds by remember { mutableStateOf<Set<String>>(emptySet()) }
    var confirmBatchDelete by remember { mutableStateOf(false) }
    var createFolderIds by remember { mutableStateOf<Set<String>?>(null) }
    var manageFolders by remember { mutableStateOf(false) }
    var renamingFolder by remember { mutableStateOf<String?>(null) }
    var deletingFolder by remember { mutableStateOf<String?>(null) }
    var moveFolderIds by remember { mutableStateOf<Set<String>?>(null) }
    var pendingEnvApply by remember { mutableStateOf<Pair<String, List<ConsistencyWarning>>?>(null) }
    val haptic = LocalHapticFeedback.current

    fun launchEnvironmentWithCheck(envId: String) {
        vm.run<List<ConsistencyWarning>>(onDone = { warnings ->
            if (warnings.isEmpty()) {
                vm.run<String>(onDone = { msg -> vm.toast(msg); onGoMock() }) { applyEnvironment(envId) }
            } else {
                pendingEnvApply = envId to warnings
            }
        }) { checkEnvironmentConsistency(envId) }
    }

    LaunchedEffect(s.environments, tab) {
        if (tab == 2 && selectionMode) selectedIds = selectedIds.intersect(environmentsById.keys)
    }

    LaunchedEffect(tab) {
        selectionMode = false
        reorderMode = false
        selectedIds = emptySet()
    }

    LaunchedEffect(selectedFolder, s.environmentFolders) {
        if (selectedFolder != FOLDER_ALL && selectedFolder != FOLDER_UNGROUPED && selectedFolder !in s.environmentFolders) {
            selectedFolder = FOLDER_ALL
        }
    }

    BackHandler(enabled = selectionMode || reorderMode) {
        selectionMode = false
        reorderMode = false
        selectedIds = emptySet()
    }

    // Rebuilt only when the records, folder filter, search or order change, not on every simulation tick.
    val result = remember(tab, s.places, s.routes, s.environments, selectedFolder, query, sort, view, origin, generation, carrier) { mutableStateOf<List<HistoryRow>?>(null) }
    LaunchedEffect(result) {
        val filter = HistoryFilter(tab, selectedFolder, query, sort, view, origin, generation, carrier)
        if (filter.query.isNotEmpty()) kotlinx.coroutines.delay(120)
        result.value = withContext(Dispatchers.Default) { filter.rows(s) }
    }
    val rows = result.value.orEmpty()

    Column(Modifier.fillMaxSize().padding(bottom = contentPadding.calculateBottomPadding())) {
        if (selectionMode) {
            Row(
                Modifier.fillMaxWidth().statusBarsPadding().padding(horizontal = 8.dp, vertical = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                IconButton(onClick = { selectionMode = false; selectedIds = emptySet() }) {
                    Icon(Icons.Rounded.Close, "退出多选")
                }
                Text("已选 ${selectedIds.size} 项", style = MaterialTheme.typography.titleMedium, modifier = Modifier.weight(1f))
                TextButton(onClick = {
                    haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                    selectedIds = if (selectedIds.size == rows.size) emptySet() else rows.map { it.id }.toSet()
                }) {
                    Text(if (selectedIds.size == rows.size) "取消全选" else "全选")
                }
            }
        } else if (reorderMode) {
            Row(
                Modifier.fillMaxWidth().statusBarsPadding().padding(horizontal = 8.dp, vertical = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                IconButton(onClick = { reorderMode = false }) {
                    Icon(Icons.Rounded.Close, "退出排序")
                }
                Text("调整顺序", style = MaterialTheme.typography.titleMedium, modifier = Modifier.weight(1f))
                TextButton(onClick = { reorderMode = false }) { Text("完成") }
            }
        } else {
            PageHeader("收藏") {
                val canReorder = if (tab == 2) s.environments.size > 1 else rows.size > 1
                if (canReorder) {
                    IconButton(onClick = {
                        if (tab == 2) selectedFolder = FOLDER_ALL
                        query = ""
                        view = 0; origin = ""; generation = ""; carrier = ""
                        sort = Sort.CUSTOM
                        reorderMode = true
                    }) {
                        Icon(Icons.Rounded.SwapVert, "调整顺序")
                    }
                }
                if (rows.isNotEmpty()) {
                    IconButton(onClick = { selectionMode = true }) {
                        Icon(Icons.Rounded.Checklist, "批量管理")
                    }
                }
                if (tab == 1) {
                    IconButton(onClick = onImportGpx) { Icon(Icons.Rounded.FileOpen, "导入 GPX 路线") }
                }
                IconButton(onClick = onExport) { Icon(Icons.Rounded.Upload, "导出备份") }
                Box {
                    IconButton(onClick = { sortMenu = true }) { Icon(Icons.AutoMirrored.Rounded.Sort, "排序") }
                    DropdownMenu(sortMenu, onDismissRequest = { sortMenu = false }) {
                        Sort.entries.forEach {
                            DropdownMenuItem(text = { Text(it.label, fontWeight = if (it == sort) FontWeight.Bold else null) },
                                onClick = { sort = it; sortMenu = false })
                        }
                    }
                }
            }
        }
        val tabs = listOf("位置" to s.places.size, "路线" to s.routes.size, "环境" to s.environments.size)
        if (!selectionMode && !reorderMode) Segmented(tabs.map { (label, n) -> if (n > 0) "$label $n" else label }, tab, Modifier.padding(horizontal = 16.dp, vertical = 6.dp)) { tab = it }
        if (!reorderMode && !selectionMode) app.geoshift.ui.components.CompactSearch(
            query, when (tab) { 1 -> "搜索路线或标签"; 2 -> "搜索环境或标签"; else -> "搜索位置或标签" }
        ) { query = it }
        if (tab == 2 && !reorderMode && !selectionMode) {
            Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp), verticalAlignment = Alignment.CenterVertically) {
                Segmented(listOf("列表", "时间线", "地图"), view, Modifier.weight(1f)) { view = it }
                TextButton(onClick = { filterMenu = true }) { Text(if (filters > 0) "筛选 · $filters" else "筛选") }
            }
            val ungroupedCount = remember(s.environments) { s.environments.count { it.folder.isBlank() } }
            val folderCounts = remember(s.environments) {
                s.environments.mapNotNull { it.folder.trim().takeIf(String::isNotEmpty) }.groupingBy { it }.eachCount()
            }
            Row(
                Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(horizontal = 16.dp, vertical = 2.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                FilterChip(
                    selected = selectedFolder == FOLDER_ALL,
                    onClick = { selectedFolder = FOLDER_ALL },
                    shape = CircleShape,
                    label = { Text("全部 ${s.environments.size}") },
                )
                FilterChip(
                    selected = selectedFolder == FOLDER_UNGROUPED,
                    onClick = { selectedFolder = FOLDER_UNGROUPED },
                    shape = CircleShape,
                    label = { Text("未分组 $ungroupedCount") },
                )
                s.environmentFolders.forEach { folder ->
                    val n = folderCounts[folder] ?: 0
                    FilterChip(
                        selected = selectedFolder == folder,
                        onClick = { selectedFolder = folder },
                        shape = CircleShape,
                        leadingIcon = { Icon(Icons.Rounded.Folder, null, Modifier.size(16.dp)) },
                        label = { Text("$folder $n") },
                    )
                }
                FilterChip(
                    selected = false,
                    onClick = { createFolderIds = emptySet() },
                    shape = CircleShape,
                    leadingIcon = { Icon(Icons.Rounded.CreateNewFolder, null, Modifier.size(16.dp)) },
                    label = { Text("新建") },
                )
                if (s.environmentFolders.isNotEmpty()) {
                    FilterChip(
                        selected = false,
                        onClick = { manageFolders = true },
                        shape = CircleShape,
                        leadingIcon = { Icon(Icons.Rounded.FolderOpen, null, Modifier.size(16.dp)) },
                        label = { Text("管理") },
                    )
                }
            }
        }
        if (tab == 2 && selectionMode) {
            Segmented(listOf("列表", "地图"), if (view == 2) 1 else 0,
                Modifier.padding(horizontal = 16.dp, vertical = 6.dp)) { view = if (it == 1) 2 else 0 }
        }
        if (tab == 2 && view == 2 && rows.isNotEmpty() && !reorderMode) {
            val matching = remember(rows, environmentsById) { rows.mapNotNull { environmentsById[it.id] } }
            val camera = remember { MapCamera(matching.first().position, 14.0) }
            val target = remember(matching.first().id) { app.geoshift.ui.map.CenterRequest(matching.first().position, 14.0) }
            Box(Modifier.fillMaxWidth().weight(1f).padding(horizontal = 16.dp, vertical = 6.dp).clip(MaterialTheme.shapes.large)) {
                VectorMap(Modifier.fillMaxSize(), null, false, null, null, emptyList(), false, emptyList(),
                    environments = matching, selectedEnvironmentIds = selectedIds, online = s.settings.privacyAccepted, dark = isDark(s.settings.theme),
                    source = s.settings.mapSource, camera = camera, center = target, lowPerformanceMode = s.settings.lowPerformanceMode,
                    onTap = {}, onLongPress = {}, onSelectEnvironment = { id ->
                        if (selectionMode) {
                            haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                            selectedIds = if (id in selectedIds) selectedIds - id else selectedIds + id
                        } else environmentsById[id]?.let(onShowEnvironmentOnMap)
                    })
                val action = if (selectionMode) "点选或取消" else "点选查看"
                Text("${matching.size} 个采集点 · $action  ${s.settings.mapSource.attribution}",
                    Modifier.align(Alignment.BottomStart).background(MaterialTheme.colorScheme.surface.copy(alpha = .92f)).padding(6.dp),
                    style = MaterialTheme.typography.labelSmall)
            }
        } else if (result.value == null) {
            androidx.compose.material3.LinearProgressIndicator(Modifier.fillMaxWidth())
        } else if (rows.isEmpty()) {
            when {
                tab == 2 && filters > 0 -> Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally) {
                    EmptyState(Icons.Rounded.Search, "没有匹配的采集点", "试试其他筛选条件")
                    TextButton(onClick = { origin = ""; generation = ""; carrier = "" }) { Text("清除筛选") }
                }
                query.isNotBlank() && tab == 2 && selectedFolder != FOLDER_ALL -> Column(
                    Modifier.fillMaxSize().padding(32.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.Center,
                ) {
                    EmptyState(Icons.Rounded.Search, "当前文件夹未找到匹配记录", "可清除筛选或在全部环境中搜索")
                    Spacer(Modifier.size(12.dp))
                    OutlinedButton(onClick = { selectedFolder = FOLDER_ALL }, shape = CircleShape) {
                        Text("在全部环境中搜索")
                    }
                }
                query.isNotBlank() -> EmptyState(Icons.Rounded.Search, when (tab) { 1 -> "未找到匹配的路线"; 2 -> "未找到匹配的环境记录"; else -> "未找到匹配的位置" }, "尝试使用不同的关键词搜索")
                tab == 2 && selectedFolder != FOLDER_ALL -> EmptyState(Icons.Rounded.FolderOpen, "当前文件夹暂无环境记录", "可通过详情菜单或批量管理将记录移动到此文件夹")
                tab == 0 -> EmptyState(Icons.Rounded.Place, "还没有收藏位置", "在地图上选点，点卡片里的「收藏」")
                tab == 1 -> EmptyState(Icons.Rounded.Route, "还没有路线", "点地图左侧的路线按钮，依次点选途经点")
                else -> EmptyState(Icons.Rounded.Radar, "暂无环境记录", "在「控制台」记录此处的基站与 Wi-Fi")
            }
        } else {
            LazyColumn(Modifier.weight(1f), contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 4.dp, bottom = 16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                itemsIndexed(rows, key = { _, it -> it.key + it.id }) { index, row ->
                    if (selectionMode) {
                        val isSelected = selectedIds.contains(row.id)
                        ListItem(
                            headlineContent = { Text(row.name, maxLines = 1, overflow = TextOverflow.Ellipsis, fontWeight = FontWeight.Medium) },
                            supportingContent = {
                                Column {
                                    Text(row.detail, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                    Text(formatTime(row.time), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                }
                            },
                            leadingContent = {
                                Checkbox(
                                    checked = isSelected,
                                    onCheckedChange = { checked ->
                                        haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                        selectedIds = if (checked) selectedIds + row.id else selectedIds - row.id
                                    },
                                )
                            },
                            trailingContent = { IconBadge(row.icon) },
                            colors = ListItemDefaults.colors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow),
                            modifier = Modifier.clip(MaterialTheme.shapes.large)
                                .border(1.dp, if (isSelected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outlineVariant, MaterialTheme.shapes.large)
                                .clickable {
                                    haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                    selectedIds = if (isSelected) selectedIds - row.id else selectedIds + row.id
                                },
                        )
                    } else if (reorderMode) {
                        val kind = kindOf(row.key)
                        ListItem(
                            headlineContent = { Text(row.name, maxLines = 1, overflow = TextOverflow.Ellipsis, fontWeight = FontWeight.Medium) },
                            supportingContent = { Text(row.detail, maxLines = 1, overflow = TextOverflow.Ellipsis) },
                            leadingContent = {
                                Text(
                                    "#${index + 1}",
                                    style = MaterialTheme.typography.labelLarge.copy(fontFamily = FontFamily.Monospace, fontFeatureSettings = "tnum"),
                                    color = if (index == 0) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            },
                            trailingContent = {
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    IconButton(
                                        onClick = {
                                            haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                            vm.run { moveRecordToTop(kind, row.id) }
                                        },
                                        enabled = index > 0,
                                        modifier = Modifier.size(36.dp),
                                    ) { Icon(Icons.Rounded.VerticalAlignTop, "置顶", modifier = Modifier.size(20.dp)) }
                                    IconButton(
                                        onClick = {
                                            haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                            vm.run { moveRecord(kind, row.id, -1) }
                                        },
                                        enabled = index > 0,
                                        modifier = Modifier.size(36.dp),
                                    ) { Icon(Icons.Rounded.KeyboardArrowUp, "上移", modifier = Modifier.size(22.dp)) }
                                    IconButton(
                                        onClick = {
                                            haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                            vm.run { moveRecord(kind, row.id, 1) }
                                        },
                                        enabled = index < rows.lastIndex,
                                        modifier = Modifier.size(36.dp),
                                    ) { Icon(Icons.Rounded.KeyboardArrowDown, "下移", modifier = Modifier.size(22.dp)) }
                                }
                            },
                            colors = ListItemDefaults.colors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow),
                            modifier = Modifier.clip(MaterialTheme.shapes.large)
                                .border(1.dp, MaterialTheme.colorScheme.outlineVariant, MaterialTheme.shapes.large),
                        )
                    } else {
                        if (tab == 2 && view == 1 && (index == 0 || formatTime(rows[index - 1].time, "yyyy-MM-dd") != formatTime(row.time, "yyyy-MM-dd"))) {
                            Text(formatTime(row.time, "yyyy 年 M 月 d 日"), modifier = Modifier.padding(vertical = 8.dp),
                                style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                        SwipeRow(row, record = if (tab == 2) environmentsById[row.id] else null, device = currentNetwork, onClick = { sheet = row }, onDelete = { confirmDelete = row })
                    }
                }
            }
        }
        if (selectionMode && selectedIds.isNotEmpty() && result.value != null && rows.any { it.id in selectedIds }) {
            app.geoshift.ui.components.SettingGroup {
                Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.SpaceEvenly) {
                    if (tab == 2) {
                        TextButton(onClick = { exportRecords(selectedIds) }) { Text("导出") }
                        TextButton(onClick = { moveFolderIds = selectedIds }) { Text("移动") }
                    }
                    TextButton(onClick = { batchEdit = "添加标签" }) { Text("标签") }
                    TextButton(onClick = { batchEdit = "批量重命名" }) { Text("重命名") }
                    TextButton(onClick = {
                        val source = when (tab) { 0 -> s.places; 1 -> s.routes; else -> s.environments }
                        val ids = selectedIds
                        vm.run<Set<String>>(onDone = {
                            if (it.isEmpty()) vm.toast("选中记录没有完全重复项") else duplicateIds = it
                        }) { duplicates(source.filter { it.id in ids }) }
                    }) { Text("去重") }
                    TextButton(onClick = { confirmBatchDelete = true }) {
                        Text("删除（${selectedIds.size}）", color = MaterialTheme.colorScheme.error)
                    }
                }
            }
        }
    }

    if (filterMenu) ModalBottomSheet(onDismissRequest = { filterMenu = false }) {
        Column(Modifier.padding(horizontal = 20.dp).padding(bottom = 24.dp)) {
            Text("筛选环境", style = MaterialTheme.typography.titleLarge)
            FilterOptions("采集方式", listOf("手动", "自动"), origin) { origin = it }
            FilterOptions("网络制式", listOf("5G", "4G", "3G", "2G"), generation) { generation = it }
            FilterOptions("运营商", listOf("中国移动", "中国电信", "中国联通", "中国广电"), carrier) { carrier = it }
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                TextButton(onClick = { origin = ""; generation = ""; carrier = "" }) { Text("重置") }
                TextButton(onClick = { filterMenu = false }) { Text("查看 ${rows.size} 条记录") }
            }
        }
    }
    sheet?.let { row ->
        ModalBottomSheet(onDismissRequest = { sheet = null }) {
            Column {
                Row(Modifier.padding(horizontal = 24.dp, vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                    IconBadge(row.icon)
                    Spacer(Modifier.width(14.dp))
                    Column {
                        Text(row.name, style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.SemiBold)
                        Text(row.detail, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        Text("创建时间 ${formatTime(row.time)}", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
                val close = { sheet = null }
                val route = if (row.key == "routes") s.routes.firstOrNull { it.id == row.id } else null
                if (route != null) {
                    if (s.settings.privacyAccepted && route.points.size >= 2) {
                        RouteMapPreview(
                            points = route.points,
                            online = true,
                            dark = isDark(s.settings.theme),
                            source = s.settings.mapSource,
                            modifier = Modifier.padding(horizontal = 20.dp, vertical = 6.dp),
                            onOpenFullMap = {
                                close()
                                vm.run("已选择路线", onDone = { _: Unit -> row.position?.let(onShowOnMap) }) { selectRoute(row.id) }
                            },
                        )
                    } else {
                        RoutePreview(route.points)
                    }
                }
                Column(
                    Modifier
                        .heightIn(max = 320.dp)
                        .verticalScroll(rememberScrollState())
                        .padding(bottom = 24.dp),
                ) {
                    Spacer(Modifier.size(12.dp))
                    val envRecord = if (row.key == "environments") s.environments.firstOrNull { it.id == row.id } else null
                    if (envRecord != null) {
                        EnvironmentRadioStatus(envRecord, vm)
                        EnvironmentMapPreview(
                            position = envRecord.position,
                            online = s.settings.privacyAccepted,
                            dark = isDark(s.settings.theme),
                            source = s.settings.mapSource,
                            modifier = Modifier.padding(horizontal = 20.dp, vertical = 6.dp),
                            onOpenFullMap = {
                                close()
                                onShowEnvironmentOnMap(envRecord)
                            },
                        )
                    }
                    when (row.key) {
                        "locations" -> {
                            val p = row.position!!
                            SheetAction(Icons.Rounded.PlayArrow, "立即模拟此位置") {
                                close(); vm.run("模拟定位已开启", onDone = { _: Unit -> onShowOnMap(p) }) { startPoint(p) }
                            }
                            SheetAction(Icons.Rounded.Map, "设为模拟位置并在地图查看") {
                                close(); vm.run("已设为模拟位置", onDone = { _: Unit -> onShowOnMap(p) }) { setLocation(p) }
                            }
                            SheetAction(Icons.Rounded.Route, "设为路线模拟终点并在地图查看") {
                                close(); onRouteEndOnMap(p)
                            }
                            SheetAction(Icons.Rounded.Edit, "重命名") { close(); rename = row }
                        }
                        "routes" -> {
                            SheetAction(Icons.Rounded.PlayArrow, "开始路线模拟") {
                                close(); vm.run("路线模拟开始", onDone = { _: Unit -> onGoMock() }) { startRoute(row.id) }
                            }
                            SheetAction(Icons.Rounded.Map, "选择此路线并在地图查看") {
                                close(); vm.run("已选择路线", onDone = { _: Unit -> row.position?.let(onShowOnMap) }) { selectRoute(row.id) }
                            }
                            SheetAction(Icons.Rounded.Edit, "编辑路线（增删节点）") {
                                close()
                                s.routes.firstOrNull { it.id == row.id }?.let(onEditRoute)
                            }
                            SheetAction(Icons.Rounded.Download, "导出为 GPX 轨迹文件") {
                                close()
                                onExportGpx(row.id, row.name)
                            }
                        }
                        else -> {
                            SheetAction(Icons.Rounded.PlayArrow, "载入并开始模拟（位置、基站、Wi-Fi、卫星特征）") {
                                close(); launchEnvironmentWithCheck(row.id)
                            }
                            SheetAction(Icons.Rounded.Upload, "导出此环境") {
                                close()
                                exportRecords(setOf(row.id))
                            }
                            if (envRecord != null) {
                                SheetAction(Icons.Rounded.Map, "在地图中查看位置") {
                                    close(); onShowEnvironmentOnMap(envRecord)
                                }
                            }
                            SheetAction(Icons.AutoMirrored.Rounded.DriveFileMove, "移动到文件夹") {
                                close(); moveFolderIds = setOf(row.id)
                            }
                            SheetAction(Icons.Rounded.Edit, "重命名") { close(); rename = row }
                            SheetAction(Icons.Rounded.Search, "查看详情") {
                                close(); detail = envRecord?.let(::formatEnvironmentDetails)
                            }
                        }
                    }
                    SheetAction(Icons.Rounded.VerticalAlignTop, "置顶（排到第 1 位）") {
                        close()
                        sort = Sort.CUSTOM
                        vm.run("已置顶") { moveRecordToTop(kindOf(row.key), row.id) }
                    }
                    SheetAction(Icons.Rounded.Delete, "删除", danger = true) { close(); confirmDelete = row }
                }
            }
        }
    }

    confirmDelete?.let { row ->
        val what = when (row.key) { "locations" -> "位置"; "routes" -> "路线"; else -> "环境记录" }
        ConfirmDialog("删除$what", "您确定要删除「${row.name}」吗？可在设置的回收站中恢复。", confirm = "删除", danger = true,
            onDismiss = { confirmDelete = null }) {
            vm.run("${what}已成功删除") { delete(kindOf(row.key), setOf(row.id)) }
        }
    }
    // Search or sort can hide selected rows; only visible rows stay selected (and get deleted).
    val visibleIds = remember(rows) { rows.map { it.id }.toSet() }
    LaunchedEffect(visibleIds, result.value == null) { if (result.value != null) selectedIds = selectedIds intersect visibleIds }

    val batchKind = kindOf(when (tab) { 0 -> "locations"; 1 -> "routes"; else -> "environments" })
    if (batchEdit.isNotEmpty()) {
        val tag = batchEdit == "添加标签"
        InputDialog(batchEdit, initial = "", label = if (tag) "标签名称" else "名称前缀",
            hint = if (tag) "可通过搜索标签查找记录" else "按显示顺序自动追加编号 1、2、3…",
            onDismiss = { batchEdit = "" }) { input ->
            val ids = rows.mapNotNull { it.id.takeIf(selectedIds::contains) }
            vm.run("已更新 ${ids.size} 条记录") { editCollection(batchKind, ids, input, tag) }
        }
    }
    if (duplicateIds.isNotEmpty()) {
        val ids = duplicateIds
        ConfirmDialog("合并重复项", "保留内容相同的最新记录，将 ${ids.size} 条重复记录移入回收站。",
            confirm = "合并", onDismiss = { duplicateIds = emptySet() }) {
            vm.run("已合并重复项") { delete(batchKind, ids) }
        }
    }
    if (confirmBatchDelete) {
        val what = when (tab) { 0 -> "位置"; 1 -> "路线"; else -> "环境记录" }
        ConfirmDialog(
            "批量删除$what",
            "确定要删除选中的 ${selectedIds.size} 项$what 吗？可在设置的回收站中恢复。",
            confirm = "批量删除",
            danger = true,
            onDismiss = { confirmBatchDelete = false },
        ) {
            val key = when (tab) { 0 -> "locations"; 1 -> "routes"; else -> "environments" }
            val ids = (selectedIds intersect visibleIds).toList()
            val count = ids.size
            selectionMode = false
            selectedIds = emptySet()
            haptic.performHapticFeedback(HapticFeedbackType.LongPress)
            vm.run("已成功删除 ${count} 项$what") {
                delete(kindOf(key), ids.toSet())
            }
        }
    }
    rename?.let { row ->
        InputDialog("重命名", initial = row.name, label = "名称", onDismiss = { rename = null }) { name ->
            vm.run("已重命名") {
                if (row.key == "environments") renameEnvironment(row.id, name) else renamePlace(row.id, name)
            }
        }
    }
    detail?.let { text ->
        AlertDialog(
            onDismissRequest = { detail = null },
            title = { Text("环境详情") },
            text = {
                SelectionContainer {
                    Text(text, style = MaterialTheme.typography.bodySmall, fontFamily = FontFamily.Monospace,
                        modifier = Modifier.heightIn(max = 460.dp).verticalScroll(rememberScrollState()).horizontalScroll(rememberScrollState()))
                }
            },
            confirmButton = { TextButton(onClick = { detail = null }) { Text("关闭") } },
        )
    }
    createFolderIds?.let { pendingMoveIds ->
        InputDialog(
            title = if (pendingMoveIds.isEmpty()) "新建文件夹" else "新建文件夹并移入 ${pendingMoveIds.size} 条记录",
            initial = "",
            label = "文件夹名称",
            hint = "最多 40 字，不能与现有名称或「全部」「未分组」重复",
            onDismiss = { createFolderIds = null },
        ) { name ->
            vm.run<String>(onDone = { folder ->
                selectedFolder = folder
                if (pendingMoveIds.isNotEmpty()) {
                    selectionMode = false
                    selectedIds = emptySet()
                    vm.toast("已移入文件夹「$folder」")
                } else {
                    vm.toast("已创建文件夹「$folder」")
                }
            }) {
                val folder = createEnvironmentFolder(name)
                if (pendingMoveIds.isNotEmpty()) moveEnvironmentsToFolder(pendingMoveIds, folder)
                folder
            }
        }
    }
    moveFolderIds?.let { ids ->
        MoveToFolderDialog(
            folders = s.environmentFolders,
            count = ids.size,
            onDismiss = { moveFolderIds = null },
            onSelect = { folder ->
                moveFolderIds = null
                selectionMode = false
                selectedIds = emptySet()
                val label = folder.ifBlank { "未分组" }
                vm.run("已移入「$label」") { moveEnvironmentsToFolder(ids, folder) }
            },
            onCreateNew = {
                moveFolderIds = null
                createFolderIds = ids
            },
        )
    }
    if (manageFolders) {
        ManageFoldersDialog(
            folders = s.environmentFolders,
            counts = remember(s.environments) {
                s.environments.mapNotNull { it.folder.trim().takeIf(String::isNotEmpty) }.groupingBy { it }.eachCount()
            },
            onDismiss = { manageFolders = false },
            onRename = { folder -> renamingFolder = folder },
            onDelete = { folder -> deletingFolder = folder },
            onCreate = { createFolderIds = emptySet() },
        )
    }
    renamingFolder?.let { oldName ->
        InputDialog(
            title = "重命名文件夹",
            initial = oldName,
            label = "文件夹名称",
            onDismiss = { renamingFolder = null },
        ) { newName ->
            vm.run("文件夹已重命名", onDone = { _: Unit ->
                if (selectedFolder == oldName) selectedFolder = newName.trim()
            }) { renameEnvironmentFolder(oldName, newName) }
        }
    }
    deletingFolder?.let { folder ->
        ConfirmDialog(
            title = "删除文件夹",
            text = "确定删除文件夹「$folder」吗？其中的环境记录不会被删除，将自动移回「未分组」。",
            confirm = "删除",
            danger = true,
            onDismiss = { deletingFolder = null },
        ) {
            vm.run("文件夹已删除", onDone = { _: Unit ->
                if (selectedFolder == folder) selectedFolder = FOLDER_ALL
            }) { deleteEnvironmentFolder(folder) }
        }
    }
    pendingEnvApply?.let { (envId, warnings) ->
        ConsistencyWarningDialog(
            warnings = warnings,
            onDismiss = { pendingEnvApply = null },
            onContinue = {
                pendingEnvApply = null
                vm.run<String>(onDone = { msg -> vm.toast(msg); onGoMock() }) { applyEnvironment(envId) }
            },
        )
    }
}

@Composable
private fun MoveToFolderDialog(
    folders: List<String>,
    count: Int,
    onDismiss: () -> Unit,
    onSelect: (String) -> Unit,
    onCreateNew: () -> Unit,
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("移动到文件夹（$count 项）") },
        text = {
            Column(Modifier.heightIn(max = 360.dp).verticalScroll(rememberScrollState())) {
                Row(
                    Modifier.fillMaxWidth().clickable { onSelect(FOLDER_UNGROUPED) }.padding(vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    RadioButton(selected = false, onClick = { onSelect(FOLDER_UNGROUPED) })
                    Text("未分组", modifier = Modifier.weight(1f))
                }
                folders.forEach { folder ->
                    Row(
                        Modifier.fillMaxWidth().clickable { onSelect(folder) }.padding(vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        RadioButton(selected = false, onClick = { onSelect(folder) })
                        Icon(Icons.Rounded.Folder, null, Modifier.size(18.dp), tint = MaterialTheme.colorScheme.primary)
                        Spacer(Modifier.width(8.dp))
                        Text(folder, modifier = Modifier.weight(1f))
                    }
                }
            }
        },
        confirmButton = { TextButton(onClick = onCreateNew) { Text("新建文件夹并移入") } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("取消") } },
    )
}

@Composable
private fun ManageFoldersDialog(
    folders: List<String>,
    counts: Map<String, Int>,
    onDismiss: () -> Unit,
    onRename: (String) -> Unit,
    onDelete: (String) -> Unit,
    onCreate: () -> Unit,
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("管理环境文件夹") },
        text = {
            if (folders.isEmpty()) {
                Text("暂无自定义文件夹。", style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            } else {
                Column(Modifier.heightIn(max = 360.dp).verticalScroll(rememberScrollState())) {
                    folders.forEach { folder ->
                        Row(
                            Modifier.fillMaxWidth().padding(vertical = 4.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Icon(Icons.Rounded.Folder, null, Modifier.size(20.dp), tint = MaterialTheme.colorScheme.primary)
                            Spacer(Modifier.width(10.dp))
                            Column(Modifier.weight(1f)) {
                                Text(folder, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Medium)
                                Text("${counts[folder] ?: 0} 条记录", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                            IconButton(onClick = { onRename(folder) }) { Icon(Icons.Rounded.Edit, "重命名") }
                            IconButton(onClick = { onDelete(folder) }) { Icon(Icons.Rounded.Delete, "删除", tint = Danger) }
                        }
                    }
                }
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text("完成") } },
        dismissButton = { TextButton(onClick = onCreate) { Text("新建文件夹") } },
    )
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun SwipeRow(row: HistoryRow, record: EnvironmentRecord?, device: DeviceRadioState?, onClick: () -> Unit, onDelete: () -> Unit) {
    val state = rememberSwipeToDismissBoxState()
    val scope = rememberCoroutineScope()
    SwipeToDismissBox(
        state = state,
        enableDismissFromStartToEnd = false,
        onDismiss = {
            if (it == SwipeToDismissBoxValue.EndToStart) {
                onDelete()
                scope.launch { state.snapTo(SwipeToDismissBoxValue.Settled) }
            }
        },
        backgroundContent = {
            val swiping = state.dismissDirection == SwipeToDismissBoxValue.EndToStart
            Box(Modifier.fillMaxSize().clip(MaterialTheme.shapes.large)
                .background(if (swiping) Danger else MaterialTheme.colorScheme.background)
                .padding(end = 24.dp), contentAlignment = Alignment.CenterEnd) {
                Icon(Icons.Rounded.Delete, "删除", tint = androidx.compose.ui.graphics.Color.White)
            }
        },
    ) {
        Row(
            Modifier.fillMaxWidth().clip(MaterialTheme.shapes.large)
                .background(MaterialTheme.colorScheme.surface)
                .border(.6.dp, MaterialTheme.colorScheme.outlineVariant, MaterialTheme.shapes.large)
                .clickable(onClick = onClick).padding(horizontal = 14.dp, vertical = 11.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            IconBadge(row.icon, size = 30)
            Spacer(Modifier.width(11.dp))
            Column(Modifier.weight(1f)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(row.name, modifier = Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis,
                        style = MaterialTheme.typography.titleSmall)
                    Text(formatTime(row.time, "MM-dd HH:mm"), modifier = Modifier.padding(start = 6.dp),
                        style = MaterialTheme.typography.labelSmall.copy(fontFeatureSettings = "tnum"),
                        color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                Text(row.detail, maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant)
                if (record != null && device != null) {
                    val status = remember(record, device) {
                        val cells = buildSimCells(record.cells, android.os.Build.VERSION.SDK_INT)
                        val wifi = buildSimWifiScan(record.wifi)
                        if ((record.cells.isNotEmpty() && cells.isEmpty()) || (record.wifi.isNotEmpty() && wifi.isEmpty()))
                            null to "记录不完整" else radioStatus(cells, wifi.size, device)
                    }
                    Text(when (status.first) {
                        true -> "●  网络一致"
                        false -> "●  网络有差异"
                        null -> "○  ${status.second}"
                    }, maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.labelSmall,
                        color = when (status.first) {
                            true -> MaterialTheme.colorScheme.tertiary
                            false -> MaterialTheme.colorScheme.error
                            null -> MaterialTheme.colorScheme.onSurfaceVariant
                        })
                }
            }
            Icon(Icons.Rounded.MoreVert, "更多操作（左滑删除）", Modifier.padding(start = 6.dp).size(18.dp),
                tint = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

@Composable
private fun SheetAction(icon: ImageVector, text: String, danger: Boolean = false, onClick: () -> Unit) {
    ListItem(
        headlineContent = { Text(text, color = if (danger) Danger else MaterialTheme.colorScheme.onSurface) },
        leadingContent = { Icon(icon, null, tint = if (danger) Danger else MaterialTheme.colorScheme.primary) },
        colors = ListItemDefaults.colors(containerColor = androidx.compose.ui.graphics.Color.Transparent),
        modifier = Modifier.clickable(onClick = onClick).padding(horizontal = 8.dp),
    )
}

private fun kindOf(key: String) = when (key) {
    "locations" -> app.geoshift.data.RecordKind.PLACES
    "routes" -> app.geoshift.data.RecordKind.ROUTES
    else -> app.geoshift.data.RecordKind.ENVIRONMENTS
}

@Composable
private fun EnvironmentRadioStatus(record: EnvironmentRecord, vm: AppViewModel) {
    val context = LocalContext.current
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    var status by remember(record) { mutableStateOf<Pair<Boolean?, String>>(null to "正在核对网络…") }
    LaunchedEffect(record, lifecycle) {
        lifecycle.repeatOnLifecycle(Lifecycle.State.RESUMED) {
            status = withContext(Dispatchers.IO) {
                try {
                    val cells = buildSimCells(record.cells, android.os.Build.VERSION.SDK_INT)
                    val wifi = buildSimWifiScan(record.wifi)
                    if ((record.cells.isNotEmpty() && cells.isEmpty()) || (record.wifi.isNotEmpty() && wifi.isEmpty())) {
                        null to "部分记录无法载入，请查看环境详情"
                    } else radioStatus(cells, wifi.size, vm.engine.scanner.currentRadioState())
                } catch (_: SecurityException) {
                    null to "无法读取设备网络状态"
                }
            }
        }
    }
    Column(Modifier.padding(horizontal = 24.dp)) {
        Text(status.second, style = MaterialTheme.typography.bodyMedium, color = when (status.first) {
            true -> app.geoshift.ui.theme.Success
            false -> Danger
            null -> MaterialTheme.colorScheme.onSurfaceVariant
        })
        if (record.cells.isNotEmpty()) TextButton(onClick = {
            runCatching { context.startActivity(Intent(AndroidSettings.ACTION_NETWORK_OPERATOR_SETTINGS)) }
                .recoverCatching { context.startActivity(Intent(AndroidSettings.ACTION_WIRELESS_SETTINGS)) }
                .onFailure { vm.toast("请从系统设置打开移动网络") }
        }) { Text("系统移动网络设置 · 4G / 5G") }
    }
}

@Composable
private fun FilterOptions(label: String, options: List<String>, current: String, change: (String) -> Unit) {
    Text(label, Modifier.padding(top = 12.dp), style = MaterialTheme.typography.titleSmall)
    Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        (listOf("") + options).forEach { option ->
            FilterChip(selected = current == option, onClick = { change(option) }, label = { Text(option.ifBlank { "全部" }) })
        }
    }
}


private data class HistoryFilter(
    val tab: Int, val selectedFolder: String, val query: String, val sort: Sort, val view: Int,
    val origin: String, val generation: String, val carrier: String,
) {
    private fun List<String>.suffix() = if (isEmpty()) "" else joinToString(" #", "  #")
    fun rows(s: AppState): List<HistoryRow> = when (tab) {
        0 -> s.places.map {
            HistoryRow("locations", it.id, it.name, it.address.ifEmpty { formatCoord(it.position.lat, it.position.lon) } + it.tags.suffix(), it.createdAt, Icons.Rounded.Place, it.position)
        }
        1 -> s.routes.map {
            HistoryRow("routes", it.id, it.name, when {
                it.profile == RoadProfile.FLY -> "飞行 · ${it.waypointCount} 个途经点 · ${formatDistance(it.length)}"
                !it.profile.road -> "${it.points.size} 个点位 · ${formatDistance(it.length)}路线"
                else -> "沿道路${it.profile.label} · ${it.waypointCount} 个途经点 · ${formatDistance(it.length)}"
            } + it.tags.suffix(), it.createdAt, Icons.Rounded.Route, it.points.firstOrNull())
        }
        else -> s.environments
            .filter { env ->
                if (origin != "" && env.autoCaptured != (origin == "自动")) return@filter false
                if (generation.isNotEmpty() || carrier.isNotEmpty()) {
                    val cells = buildSimCells(env.cells, android.os.Build.VERSION.SDK_INT)
                    if (generation.isNotEmpty() && environmentNetworkGen(cells).label != generation) return@filter false
                    val primary = cells.firstOrNull { it.registered }
                    if (carrier.isNotEmpty() && primary?.let { carrierName(it.mcc, it.mnc) } != carrier) return@filter false
                }
                when (selectedFolder) {
                    FOLDER_ALL -> true
                    FOLDER_UNGROUPED -> env.folder.isBlank()
                    else -> env.folder == selectedFolder
                }
            }
            .map {
                val folderTag = if (it.folder.isNotBlank()) "[${it.folder}] " else ""
                HistoryRow("environments", it.id, it.name,
                    "${folderTag}${if (it.autoCaptured) "自动" else "手动"} · 基站 ${it.cells.size} · Wi-Fi ${it.wifi.size}${it.gnss?.let { g -> " · 卫星 ${g.visibleSatellites} 颗" }.orEmpty()}${if (it.simulatedAtCapture) " · 采集时模拟开启" else ""}" + it.tags.suffix(),
                    it.createdAt, Icons.Rounded.Radar, it.position)
            }
    }.filter { query.isBlank() || it.name.contains(query, true) || it.detail.contains(query, true) }
        .let { list ->
            when (if (tab == 2 && view == 1) Sort.NEWEST else sort) {
                Sort.CUSTOM -> list
                Sort.NEWEST -> list.sortedByDescending { it.time }
                Sort.OLDEST -> list.sortedBy { it.time }
                Sort.NAME -> list.sortedBy { it.name }
            }
        }
}
