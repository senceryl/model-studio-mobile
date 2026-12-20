package com.antigravity.mobile.ui.settings

import com.antigravity.mobile.uiText

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.antigravity.mobile.runtime.OfficialRemoteSnapshot
import com.antigravity.mobile.ui.theme.IdeSemanticColors

/** Official `agy remote-control serve` card: registers this phone with Google's Remote Control dashboard. */
@Composable
fun OfficialRemoteControlCard(
    snap: OfficialRemoteSnapshot,
    onStart: () -> Unit,
    onStop: () -> Unit,
    onRefresh: () -> Unit,
    onOpenUrl: (String) -> Unit,
) {
    LaunchedEffect(snap.authUrl) {
        if (snap.authUrl.isNotBlank()) onOpenUrl(snap.authUrl)
    }
    val active = snap.status == "running"
    val busy = snap.status == "starting" || snap.status == "needs_auth"
    val label = when (snap.status) {
        "running" -> uiText("Aktif ✓")
        "starting" -> uiText("Başlatılıyor...")
        "needs_auth" -> uiText("Giriş gerekli")
        "error" -> uiText("Hata")
        else -> uiText("Kapalı")
    }
    val color = when (snap.status) {
        "running" -> IdeSemanticColors.QuotaHigh
        "error" -> MaterialTheme.colorScheme.error
        else -> MaterialTheme.colorScheme.onSurfaceVariant
    }
    Surface(
        shape = RoundedCornerShape(18.dp),
        color = MaterialTheme.colorScheme.surfaceContainer,
        border = BorderStroke(1.dp, if (active) color.copy(alpha = 0.55f) else MaterialTheme.colorScheme.outlineVariant),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Text(
                    uiText("Antigravity Remote Control (Resmî)"),
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.Bold,
                )
                Text(label, style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.Bold, color = color)
            }
            Text(
                uiText("Bu cihazı Google'ın resmî uzaktan kontrol paneline (antigravity.google.com) bağlar; ") +
                    uiText("tarayıcıdan ve uygulamadan sohbetleri eş zamanlı yönetebilirsiniz."),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            if (snap.message.isNotBlank()) {
                Text(snap.message, style = MaterialTheme.typography.bodySmall, fontFamily = FontFamily.Monospace)
            }
            if (snap.status == "needs_auth" && snap.authUrl.isNotBlank()) {
                FilledTonalButton(onClick = { onOpenUrl(snap.authUrl) }) {
                    Text(uiText("Google ile giriş yap"))
                }
            }
            snap.lastError?.takeIf { it.isNotBlank() }?.let {
                Surface(shape = RoundedCornerShape(10.dp), color = MaterialTheme.colorScheme.errorContainer) {
                    Text(
                        it,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onErrorContainer,
                        modifier = Modifier.padding(10.dp),
                    )
                }
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                if (active || busy) {
                    OutlinedButton(onClick = onStop, contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp)) {
                        Text(uiText("Durdur"))
                    }
                } else {
                    Button(onClick = onStart, contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp)) {
                        Text(uiText("Başlat"))
                    }
                }
                OutlinedButton(onClick = onRefresh, contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp)) {
                    Text(uiText("Durum"))
                }
                OutlinedButton(
                    onClick = { onOpenUrl(snap.dashboardUrl) },
                    contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp),
                ) {
                    Text(uiText("Paneli Aç"))
                }
            }
        }
    }
}
