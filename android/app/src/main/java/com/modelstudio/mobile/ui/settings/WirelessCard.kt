package com.modelstudio.mobile.ui.settings

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.*
import androidx.compose.ui.unit.dp
import com.modelstudio.mobile.runtime.*
import com.modelstudio.mobile.uiText

@Composable
internal fun WirelessCard(adb: WirelessAdb, settings: () -> Unit) {
    val status by adb.state.collectAsState()
    var port by remember { mutableStateOf("") }
    var code by remember { mutableStateOf("") }
    var connect by remember { mutableStateOf("") }
    val keyboard = KeyboardOptions(keyboardType = KeyboardType.Number)
    val busy = status.phase in setOf(AdbPhase.PAIRING, AdbPhase.CONNECTING, AdbPhase.INSTALLING)
    Card {
        Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text("Wireless ADB · " + status.phase.name + if (status.port > 0) "  :" + status.port else "",
                style = MaterialTheme.typography.titleMedium)
            Text(uiText("Yalnızca bu telefon. Bağlanınca ADB kabuk erişimi ve otomatik yeniden bağlanma etkinleşir."))
            if (status.detail.isNotEmpty()) Text(status.detail)
            if (!adb.online) {
                TextButton(settings) { Text(uiText("Geliştirici seçenekleri")) }
                OutlinedButton(adb::install, enabled = !busy) { Text("Termux · apt install android-tools") }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(port, { port = it.filter(Char::isDigit).take(5) }, Modifier.weight(1f),
                        label = { Text(uiText("Eşleme portu")) }, keyboardOptions = keyboard, singleLine = true)
                    OutlinedTextField(code, { code = it.filter(Char::isDigit).take(6) }, Modifier.weight(1f),
                        label = { Text(uiText("6 haneli kod")) }, keyboardOptions = keyboard,
                        visualTransformation = PasswordVisualTransformation(), singleLine = true)
                }
                TextButton({ adb.pair(port.toInt(), code); code = "" },
                    enabled = !busy && validPairing(port.toIntOrNull() ?: 0, code)) { Text(uiText("Eşleştir")) }
                OutlinedTextField(connect, { connect = it.filter(Char::isDigit).take(5) },
                    label = { Text(uiText("Bağlantı portu")) }, keyboardOptions = keyboard, singleLine = true)
                Button({ adb.connect(connect.toInt()) }, enabled = !busy && (connect.toIntOrNull() ?: 0) in 1024..65535) {
                    Text(uiText("Bağlan"))
                }
            }
            if (status.phase != AdbPhase.OFF) TextButton(adb::disconnect) { Text(uiText("Bağlantıyı kes")) }
        }
    }
}
