package app.geoshift.ui.mock

import android.os.Build
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import app.geoshift.core.CellSpec
import app.geoshift.core.CellType
import app.geoshift.core.mhz
import app.geoshift.core.radioAt
import app.geoshift.data.*
import app.geoshift.ui.components.Segmented

@Composable
internal fun CellDialog(initial: CellDraft, title: String, onDismiss: () -> Unit, onSave: (String, CellSpec) -> Unit) {
    var draft by remember { mutableStateOf(initial) }
    var alternate by remember { mutableStateOf(initial.neighborTemplate?.let { CellDraft(source = it) }) }
    var error by remember { mutableStateOf<String?>(null) }
    val modes = listOf(CellType.LTE, CellType.GSM, CellType.NR)
    val type = draft.type
    val serving = draft.serving
    val gsm = type == CellType.GSM
    val nr = type == CellType.NR
    val channel = draft.channelNumber
    val radio = channel?.let { type.radioAt(it) }
    val width = draft.selectedWidth
    val channelName = when (type) { CellType.LTE -> "EARFCN"; CellType.NR -> "NR-ARFCN"; else -> "ARFCN" }
    val role = if (serving) "主小区" else "邻区"
    LaunchedEffect(draft) { error = null }
    Dialog(onDismissRequest = onDismiss, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Surface(Modifier.padding(12.dp).widthIn(max = 480.dp).fillMaxWidth().imePadding(), shape = RoundedCornerShape(24.dp)) {
            Column(Modifier.padding(horizontal = 18.dp)) {
                Text(title, Modifier.padding(vertical = 12.dp), style = MaterialTheme.typography.titleLarge)
                Column(Modifier.weight(1f, fill = false).verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Segmented(listOf("主小区", "邻区"), if (serving) 0 else 1) { index ->
                        if (serving != (index == 0)) {
                            val other = alternate
                            if (other != null) {
                                alternate = draft
                                draft = other
                            } else draft = draft.copy(serving = index == 0)
                        }
                    }
                    Segmented(modes.map { it.name }, modes.indexOf(type)) { draft = draft.changeType(modes[it]) }
                    if (!serving) Text("邻区与主小区组合使用，无需填写运营商、区域码和小区 ID。", style = MaterialTheme.typography.bodySmall)
                    if (serving) {
                        val currentMcc = draft.mcc.trim()
                        val currentMnc = draft.mnc.trim()
                        if (draft.broadcastPlmn.isNotEmpty()) Text(
                            "小区广播 ${draft.broadcastPlmn} · 模拟注册网 $currentMcc$currentMnc",
                            style = MaterialTheme.typography.bodySmall,
                        )
                        Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            Geoshift.CARRIERS.forEach { (label, mcc, mnc) ->
                                FilterChip(currentMcc == mcc && currentMnc == mnc,
                                    { draft = draft.copy(mcc = mcc, mnc = mnc) }, label = { Text(label) })
                            }
                        }
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            NumberField("MCC", draft.mcc, Modifier.weight(1f)) { draft = draft.copy(mcc = it) }
                            NumberField("MNC", draft.mnc, Modifier.weight(1f)) { draft = draft.copy(mnc = it) }
                        }
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            NumberField(cellAreaLabel(type.name), draft.area, Modifier.weight(1f)) { draft = draft.copy(area = it) }
                            NumberField(cellCidLabel(type.name), draft.cid, Modifier.weight(1.3f)) { draft = draft.copy(cid = it) }
                        }
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        NumberField(channelName, draft.channel, Modifier.weight(1.5f)) { draft = draft.copy(channel = it) }
                        if (!gsm) NumberField("PCI", draft.pci, Modifier.weight(1f)) { draft = draft.copy(pci = it) }
                    }
                    Surface(shape = RoundedCornerShape(12.dp), color = MaterialTheme.colorScheme.surfaceContainer) {
                        Column(Modifier.fillMaxWidth().padding(12.dp)) {
                            Text(radio?.label() ?: if (channel == null) "输入频点预览频率" else "无法仅凭频点确定频率",
                                style = MaterialTheme.typography.titleSmall)
                            if (radio != null && radio.duplex == null) Text("该频点无法唯一确定双工方式", style = MaterialTheme.typography.bodySmall)
                            if (gsm && channel != null && channel in 512..810) Text("DCS 1800 或 PCS 1900 · FDD", style = MaterialTheme.typography.bodySmall)
                        }
                    }
                    if (serving && !gsm) {
                        var open by remember { mutableStateOf(false) }
                        Box {
                            OutlinedButton(onClick = { open = true }, modifier = Modifier.fillMaxWidth()) {
                                Text("带宽 BW   " + (width?.let { "${mhz(it)} MHz" } ?: "未指定") + "   ▾")
                            }
                            DropdownMenu(open, { open = false }, Modifier.heightIn(max = 300.dp)) {
                                (draft.widths + listOfNotNull(width)).distinct().sorted().forEach { w ->
                                    DropdownMenuItem(text = { Text("${mhz(w)} MHz") }, onClick = {
                                        draft = draft.copy(bandwidth = w); open = false
                                    })
                                }
                                DropdownMenuItem(text = { Text("未指定") }, onClick = { draft = draft.copy(bandwidth = null); open = false })
                            }
                        }
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        NumberField("信号 dBm", draft.dbm, Modifier.weight(1f), signed = true) { draft = draft.copy(dbm = it) }
                        if (serving) NumberField(if (nr) "TA μs（选填）" else "TA（选填）", draft.ta, Modifier.weight(1f)) {
                            draft = draft.copy(ta = it)
                        }
                    }
                    OutlinedTextField(draft.name, { draft = draft.copy(name = it) }, Modifier.fillMaxWidth(),
                        label = { Text("预设名称（选填）") }, placeholder = { Text("$type $role · ${draft.channel}") }, singleLine = true)
                }
                error?.let { Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall) }
                Row(Modifier.fillMaxWidth().padding(vertical = 8.dp), horizontalArrangement = Arrangement.End,
                    verticalAlignment = Alignment.CenterVertically) {
                    TextButton(onClick = onDismiss) { Text("取消") }
                    Spacer(Modifier.width(10.dp))
                    Button(onClick = {
                        try {
                            if (nr && Build.VERSION.SDK_INT < 29) fail("5G NR 需要 Android 10 或更高版本。")
                            val spec = draft.build()
                            val suffix = if (gsm) "" else " · PCI ${spec.pci}"
                            onSave(Validate.name(draft.name.ifBlank { "$type $role · ${spec.channel}$suffix" }), spec)
                        } catch (e: UserError) { error = e.message }
                    }) { Text("保存$role") }
                }
            }
        }
    }
}

@Composable
private fun NumberField(label: String, value: String, modifier: Modifier, signed: Boolean = false, change: (String) -> Unit) {
    OutlinedTextField(value, change, modifier, label = { Text(label) }, singleLine = true,
        keyboardOptions = KeyboardOptions(keyboardType = if (signed) KeyboardType.Text else KeyboardType.Number))
}
