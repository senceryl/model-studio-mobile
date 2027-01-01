package com.modelstudio.mobile.ui.settings

import android.content.Intent
import android.provider.Settings
import android.widget.Toast
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.modelstudio.mobile.StudioApplication
import com.modelstudio.mobile.runtime.NavigationAccessibility
import com.modelstudio.mobile.uiText
import kotlinx.coroutines.launch

@Composable
internal fun NavigationCard() {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val connected by NavigationAccessibility.available.collectAsStateWithLifecycle()
    var busy by remember { mutableStateOf(false) }
    fun unavailable() = Toast.makeText(context, uiText("Gezinme işlemi uygulanamadı."), Toast.LENGTH_SHORT).show()
    OutlinedCard(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(uiText("Root olmadan gezinme"), style = MaterialTheme.typography.titleMedium)
            Text(uiText("İsteğe bağlı erişilebilirlik hizmeti yalnızca burada seçtiğiniz gezinme işlemini uygular. Ekran içeriği okunmaz."),
                style = MaterialTheme.typography.bodySmall)
            if (connected) Row(Modifier.horizontalScroll(rememberScrollState())) {
                val actions = NavigationAccessibility.Action.entries
                val names = listOf(uiText("Geri"), uiText("Ana ekran"), uiText("Son uygulamalar"))
                actions.forEachIndexed { i, action ->
                    TextButton(enabled = !busy, onClick = {
                        val app = context.applicationContext as? StudioApplication
                        if (app != null) scope.launch {
                            busy = true
                            try {
                                if (!NavigationAccessibility.request(action, app.engine.biometricGuard)) unavailable()
                            } finally { busy = false }
                        }
                    }) { Text(names[i]) }
                }
            }
            OutlinedButton(onClick = {
                runCatching { context.startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS)) }.onFailure { unavailable() }
            }) { Text(uiText("Erişilebilirlik ayarları")) }
        }
    }
}
