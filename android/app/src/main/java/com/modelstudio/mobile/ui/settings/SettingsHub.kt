package com.modelstudio.mobile.ui.settings

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.modelstudio.mobile.ui.theme.IdeIcons
import com.modelstudio.mobile.ui.theme.studioEntrance
import com.modelstudio.mobile.uiText

internal enum class PreferencesPage(val title: String, val hint: String, val icon: ImageVector, val group: String) {
    APPEARANCE("Görünüm ve dil", "Tema, dil, bildirimler ve token sayacı", IdeIcons.Visibility, "Kişisel"),
    ACCOUNT("Bağlantılar", "Codex, Claude, OpenCode ve Antigravity", IdeIcons.Language, "Kişisel"),
    MODELS("Model tercihleri", "Varsayılan ajan ve çalışma modları", IdeIcons.AutoAwesome, "Çalışma alanı"),
    TEAM("Ekip yönetimi", "Alt ajanlar ve paralel görevler", IdeIcons.Hub, "Çalışma alanı"),
    AUTOMATIONS("Otomasyonlar", "Cron zamanlayıcı ve periyodik görevler", IdeIcons.Schedule, "Çalışma alanı"),
    EXTENSIONS("Eklentiler", "MCP sunucuları, hook kuralları ve beceriler", IdeIcons.AccountTree, "Çalışma alanı"),
    PRIVACY("Antigravity · Erişim kuralları", "Sandbox, internet ve güvenilen klasörler", IdeIcons.Security, "Güvenlik"),
    REMOTE("Uzaktan erişim", "Antigravity", IdeIcons.Wifi, "Güvenlik"),
    PERMISSIONS("Android izinleri", "ADB, Shizuku ve dosya erişimi", IdeIcons.PhoneAndroid, "Cihaz"),
    POWER("Arka plan", "Pil ve WakeLock", IdeIcons.Power, "Cihaz"),
    SHELL("Terminal", "Sekmeler ve komut geçmişi", IdeIcons.Terminal, "Geliştirici"),
    ENVIRONMENT("Çalışma ortamı", "Termux, Ubuntu ve paketler", IdeIcons.Code, "Geliştirici"),
    TOOLS("Cihaz araçları", "Ekran görüntüsü ve sistem komutları", IdeIcons.Screenshot, "Geliştirici");

    val device get() = this in setOf(PERMISSIONS, POWER, SHELL, ENVIRONMENT, TOOLS)
    fun matches(query: String) = listOf(title, hint, group).any { uiText(it).contains(query.trim(), ignoreCase = true) }
}

@Composable
internal fun SettingsHub(openEnvironment: Boolean, consumeShortcut: () -> Unit, detail: @Composable (PreferencesPage) -> Unit) {
    var selected by rememberSaveable { mutableStateOf<PreferencesPage?>(null) }
    var query by rememberSaveable { mutableStateOf("") }
    val list = rememberLazyListState()
    val focus = LocalFocusManager.current
    val pages = rememberSaveableStateHolder()
    LaunchedEffect(openEnvironment) {
        if (openEnvironment) {
            selected = PreferencesPage.ENVIRONMENT
            consumeShortcut()
        }
    }
    BoxWithConstraints(Modifier.fillMaxSize()) {
        val split = maxWidth >= 750.dp
        val current = selected ?: if (split) PreferencesPage.APPEARANCE else null
        BackHandler(enabled = selected != null || query.isNotEmpty()) {
            if (selected != null) selected = null else query = ""
        }
        Row(Modifier.widthIn(max = 1200.dp).fillMaxSize().align(Alignment.TopCenter)) {
            if (split || current == null) {
                Column(if (split) Modifier.width(304.dp) else Modifier.fillMaxWidth()) {
                    OutlinedTextField(value = query, onValueChange = { query = it }, singleLine = true,
                        modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp).testTag("settings-search"),
                        shape = RoundedCornerShape(18.dp), placeholder = { Text(uiText("Ayar ara")) },
                        leadingIcon = { Icon(Icons.Default.Search, null) },
                        trailingIcon = { if (query.isNotEmpty()) IconButton(onClick = { query = "" }) {
                            Icon(Icons.Default.Close, uiText("Temizle"))
                        } })
                    val results = PreferencesPage.entries.filter { it.matches(query) }
                    LazyColumn(state = list, contentPadding = PaddingValues(12.dp), modifier = Modifier.weight(1f).testTag("settings-list")) {
                        if (results.isEmpty()) item { Text(uiText("Sonuç bulunamadı"), Modifier.padding(12.dp)) }
                        for ((group, rows) in results.groupBy { it.group }) {
                            item(key = group) {
                                Text(uiText(group), Modifier.padding(12.dp).semantics { heading() }, style = MaterialTheme.typography.labelLarge,
                                    color = MaterialTheme.colorScheme.primary)
                            }
                            items(rows, key = { it.name }) { page ->
                                val active = page == current
                                Surface(onClick = { focus.clearFocus(); selected = page },
                                    color = if (active) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.background,
                                    shape = RoundedCornerShape(16.dp),
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .heightIn(min = 52.dp)
                                        .semantics(mergeDescendants = true) {
                                            role = Role.Button
                                            this.selected = active
                                            contentDescription = "${uiText(page.title)}: ${uiText(page.hint)}"
                                        }
                                        .testTag("settings-item-${page.name}")) {
                                    Row(Modifier.fillMaxWidth().padding(12.dp), verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                                        Icon(page.icon, null, Modifier.size(22.dp))
                                        Column(Modifier.weight(1f)) {
                                            Text(uiText(page.title), style = MaterialTheme.typography.titleSmall)
                                            Text(uiText(page.hint), style = MaterialTheme.typography.bodySmall,
                                                color = if (active) MaterialTheme.colorScheme.onPrimaryContainer else MaterialTheme.colorScheme.onSurfaceVariant)
                                        }
                                        if (!split) Text("›", style = MaterialTheme.typography.titleLarge)
                                    }
                                }
                            }
                        }
                    }
                }
            }
            if (current != null) {
                if (split) VerticalDivider()
                Column(Modifier.weight(1f).studioEntrance(current)) {
                    Row(Modifier.fillMaxWidth().heightIn(min = 52.dp).padding(horizontal = 8.dp),
                        verticalAlignment = Alignment.CenterVertically) {
                        if (!split) IconButton(onClick = { selected = null }) {
                            Icon(Icons.AutoMirrored.Filled.ArrowBack, uiText("Geri"))
                        }
                        Text(
                            uiText(current.title),
                            Modifier.padding(horizontal = 10.dp).semantics { heading() }.testTag("settings-detail-title"),
                            style = MaterialTheme.typography.titleLarge,
                        )
                    }
                    pages.SaveableStateProvider(current.name) { detail(current) }
                }
            }
        }
    }
}
