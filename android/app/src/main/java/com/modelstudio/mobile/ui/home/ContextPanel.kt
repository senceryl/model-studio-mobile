package com.modelstudio.mobile.ui.home

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.modelstudio.mobile.data.ActiveProvider
import com.modelstudio.mobile.uiText
import com.modelstudio.mobile.viewmodel.*
import java.text.NumberFormat

@Composable
internal fun ContextPanel(state: IdeUiState, reading: ContextReading, reports: Long, close: () -> Unit) {
    val numbers = remember { NumberFormat.getIntegerInstance() }
    val ratio = reading.count.toFloat() / MAX_CONTEXT
    val rows = remember(state.messages, reports, state.activeProvider) {
        val tail = state.messages.contextTail()
        fun tokens(chars: Long) = (chars + 2) / 3
        val files = tail.flatMap { it.files }.distinctBy { it.localPath }
        listOf(
            uiText("Sohbet ve özet") to tokens(tail.sumOf { it.text.length.toLong() }),
            uiText("Uygulama talimatları") to tokens(tail.sumOf { it.instructionChars.toLong() }),
            uiText("Görev devri") to tokens(tail.sumOf { it.delegationChars.toLong() }),
            uiText("Araç ve terminal kayıtları") to tokens(tail.sumOf { m -> m.tools.sumOf { it.title.length.toLong() + it.detail.length } }),
            uiText("Görseller") to tail.sumOf { it.images.size * 1024L },
            uiText("Eklenen dosya metni") to tokens(tail.sumOf { it.attachmentChars.toLong() }),
            uiText("Dosya yolları") to tokens(files.sumOf { it.localPath.length.toLong() }),
            uiText("Alt ajan raporları") to if (state.activeProvider == ActiveProvider.TEAM) tokens(reports) else 0L,
        )
    }
    AlertDialog(
        onDismissRequest = close,
        title = { Text(uiText("Bağlam kullanımı")) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text(state.activeProvider.title + "  ·  " + NumberFormat.getPercentInstance().apply {
                    maximumFractionDigits = 1
                }.format(ratio), fontWeight = FontWeight.Bold)
                LinearProgressIndicator(progress = { ratio.coerceIn(0f, 1f) }, modifier = Modifier.fillMaxWidth())
                Text((if (reading.estimated) "≈ " else "") + numbers.format(reading.count) + " / " + numbers.format(MAX_CONTEXT))
                Text(uiText("Kalan: {0}", numbers.format((MAX_CONTEXT - reading.count).coerceAtLeast(0))))
                Text(uiText("Harcanan: {0} token", numbers.format(state.sessionTotalTokens)))
                HorizontalDivider()
                Text(uiText("Yüklü geçmişin tahmini dağılımı"), fontWeight = FontWeight.Bold)
                rows.forEach { (label, value) ->
                    Row(Modifier.fillMaxWidth()) {
                        Text(label, Modifier.weight(1f))
                        Text("≈ " + numbers.format(value))
                    }
                }
                Text(uiText("Dosya içerikleri ve sağlayıcının dahili işlemleri tam ölçülemez. Satırların toplamı aktif bağlamdan farklı olabilir."),
                    style = MaterialTheme.typography.bodySmall)
            }
        },
        confirmButton = { TextButton(onClick = close) { Text(uiText("Kapat")) } },
    )
}
