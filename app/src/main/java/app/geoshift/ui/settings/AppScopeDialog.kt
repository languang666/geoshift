package app.geoshift.ui.settings

import android.content.Intent
import android.content.pm.ApplicationInfo
import android.content.pm.PackageManager
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import app.geoshift.ui.components.Segmented
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.ime
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.util.Locale

private data class AppEntry(
    val label: String,
    val pkg: String,
    val labelLower: String,
    val pkgLower: String,
    val isSystem: Boolean = false,
)

private val KNOWN_LOCATION_PACKAGES = listOf(
    "com.google.android.gms",
    "com.hihonor.lbs",
    "com.hihonor.location",
    "com.hihonor.hwid",
    "com.huawei.lbs",
    "com.huawei.hwid",
    "com.xiaomi.metoknlp",
    "com.amap.android.location",
    "com.baidu.map.location",
    "com.tencent.android.location",
    "com.oplus.location",
    "com.oplus.locationgeofence",
    "com.heytap.location",
    "com.vivo.nlp",
    "com.qualcomm.location",
)

private fun ApplicationInfo.isSystemApp(): Boolean =
    (flags and (ApplicationInfo.FLAG_SYSTEM or ApplicationInfo.FLAG_UPDATED_SYSTEM_APP)) != 0

private fun ApplicationInfo.toEntry(pm: PackageManager): AppEntry {
    val label = runCatching { loadLabel(pm).toString() }.getOrDefault(packageName).ifBlank { packageName }
    return AppEntry(
        label = label,
        pkg = packageName,
        labelLower = label.lowercase(Locale.ROOT),
        pkgLower = packageName.lowercase(Locale.ROOT),
        isSystem = isSystemApp(),
    )
}

/**
 * Chooses which apps see the simulation. "All apps" is the default; "only chosen apps" leaves every
 * other app on its real location, Wi-Fi, cells and satellites.
 */
@Composable
fun AppScopeDialog(scope: String, chosen: List<String>, onDismiss: () -> Unit, onSave: (String, List<String>) -> Unit) {
    val context = LocalContext.current
    var mode by remember { mutableStateOf(scope) }
    val picked = remember { mutableStateOf(chosen.toSet()) }
    var query by remember { mutableStateOf("") }
    var onlySelected by remember { mutableStateOf(false) }
    var showSystem by remember { mutableStateOf(false) }
    var apps by remember { mutableStateOf<List<AppEntry>?>(null) }
    var systemApps by remember { mutableStateOf<List<AppEntry>?>(null) }

    LaunchedEffect(mode) {
        if (mode == "all" || apps != null) return@LaunchedEffect
        apps = withContext(Dispatchers.IO) {
            val chosenSet = chosen.toHashSet()
            val pm = context.packageManager
            val launcher = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
            val special = (KNOWN_LOCATION_PACKAGES + chosen).distinct().mapNotNull { pkg ->
                runCatching { pm.getApplicationInfo(pkg, 0).toEntry(pm) }.getOrNull()
            }
            val launchableApps = pm.queryIntentActivities(launcher, 0)
                .map {
                    val label = it.loadLabel(pm).toString()
                    val pkg = it.activityInfo.packageName
                    val sys = it.activityInfo.applicationInfo?.isSystemApp() == true
                    AppEntry(label, pkg, label.lowercase(Locale.ROOT), pkg.lowercase(Locale.ROOT), isSystem = sys)
                }
            (special + launchableApps)
                .filter { it.pkg != context.packageName }
                .distinctBy { it.pkg }
                .sortedWith(compareBy({ it.pkg !in chosenSet }, { it.labelLower }))
        }
    }

    LaunchedEffect(mode, showSystem) {
        if (mode == "all" || !showSystem || systemApps != null) return@LaunchedEffect
        systemApps = withContext(Dispatchers.IO) {
            val pm = context.packageManager
            pm.getInstalledApplications(0)
                .asSequence()
                .filter { it.packageName != context.packageName }
                .map { it.toEntry(pm) }
                .toList()
        }
    }

    Dialog(onDismissRequest = onDismiss, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.surface) {
            Column(Modifier.fillMaxSize().statusBarsPadding().navigationBarsPadding().imePadding().padding(16.dp)) {
                val typing = WindowInsets.ime.getBottom(LocalDensity.current) > 0 && mode != "all"
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    TextButton(onClick = onDismiss) { Text("取消") }
                    Text("模拟范围", modifier = Modifier.weight(1f), textAlign = androidx.compose.ui.text.style.TextAlign.Center,
                        style = MaterialTheme.typography.titleMedium)
                    Button(onClick = { onSave(mode, picked.value.toList()) },
                        enabled = mode == "all" || picked.value.isNotEmpty()) { Text("保存") }
                }
                if (!typing) {
                    Spacer(Modifier.height(8.dp))
                    Segmented(listOf("所有应用", "仅选中的应用"), if (mode == "all") 0 else 1) {
                        mode = if (it == 0) "all" else "selected"
                    }
                    Spacer(Modifier.height(8.dp))
                }
                if (mode == "all") {
                    Text("模拟会影响所有应用，包括地图和导航。", style = MaterialTheme.typography.bodyMedium)
                    if (picked.value.isNotEmpty()) Text("已保留 ${picked.value.size} 个选择，切换到「仅选中的应用」后生效。",
                        style = MaterialTheme.typography.bodySmall)
                } else {
                    OutlinedTextField(
                        value = query, onValueChange = { query = it },
                        modifier = Modifier.fillMaxWidth(), singleLine = true,
                        label = { Text("搜索应用名或包名") },
                        trailingIcon = {
                            if (query.isNotEmpty()) {
                                IconButton(onClick = { query = "" }) { Icon(Icons.Rounded.Close, "清除") }
                            }
                        },
                    )
                    Spacer(Modifier.height(8.dp))
                    val baseList = apps
                    val extraList = systemApps
                    val loading = baseList == null || (showSystem && extraList == null)
                    if (loading) {
                        Column(
                            Modifier.weight(1f).fillMaxWidth().padding(top = 40.dp),
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.spacedBy(12.dp),
                        ) {
                            CircularProgressIndicator(Modifier.size(28.dp), strokeWidth = 2.dp)
                            Text(
                                if (showSystem && baseList != null) "正在读取全部应用…" else "正在读取应用列表…",
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    } else {
                        val chosenSet = remember(chosen) { chosen.toHashSet() }
                        val activeList = remember(baseList, extraList, showSystem || onlySelected, chosenSet) {
                            val extra = extraList
                            if ((!showSystem && !onlySelected) || extra == null) baseList
                            else (baseList + extra)
                                .distinctBy { it.pkg }
                                .sortedWith(compareBy({ it.pkg !in chosenSet }, { it.labelLower }))
                        }
                        val pickedSet = picked.value
                        val filtered = remember(activeList, query, onlySelected, if (onlySelected) pickedSet else null) {
                            val q = query.trim().lowercase(Locale.ROOT)
                            if (q.isEmpty() && !onlySelected) activeList else activeList.filter {
                                (q.isEmpty() || q in it.labelLower || q in it.pkgLower) &&
                                    (!onlySelected || it.pkg in pickedSet)
                            }
                        }
                        Row(
                            Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(bottom = 6.dp),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            FilterChip(
                                selected = onlySelected,
                                onClick = { onlySelected = !onlySelected },
                                shape = CircleShape,
                                label = { Text("已选 (${pickedSet.size})") },
                            )
                            FilterChip(
                                selected = showSystem,
                                onClick = { showSystem = !showSystem },
                                shape = CircleShape,
                                label = { Text("更多应用") },
                            )
                            TextButton(onClick = {
                                picked.value = pickedSet + filtered.map { it.pkg }
                            }) { Text("全选结果") }
                            TextButton(onClick = {
                                picked.value = pickedSet - filtered.map { it.pkg }.toSet()
                            }) { Text("取消结果选择") }
                        }
                        LazyColumn(Modifier.weight(1f)) {
                            if (!typing && query.isBlank() && !onlySelected) item {
                                Text("部分应用通过系统服务定位。勾选共享服务可能影响其他应用。",
                                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    modifier = Modifier.padding(vertical = 6.dp))
                            }
                            if (filtered.isEmpty()) item {
                                Text(if (onlySelected && pickedSet.isEmpty()) "尚未选择应用，请关闭「已选」" else "没有匹配的应用，请调整搜索或筛选条件")
                            }
                            items(filtered, key = { it.pkg }) { app ->
                                val on = app.pkg in pickedSet
                                Row(
                                    Modifier.fillMaxWidth().clickable { picked.value = if (on) pickedSet - app.pkg else pickedSet + app.pkg }
                                        .padding(vertical = 6.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                ) {
                                    Checkbox(on, onCheckedChange = { picked.value = if (it) pickedSet + app.pkg else pickedSet - app.pkg })
                                    Column(Modifier.weight(1f)) {
                                        Text(app.label, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                        Text(
                                            if (app.isSystem) "${app.pkg} · 系统" else app.pkg,
                                            style = MaterialTheme.typography.bodySmall.copy(fontFamily = FontFamily.Monospace, fontFeatureSettings = "tnum"),
                                            maxLines = 1, overflow = TextOverflow.Ellipsis, color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}
