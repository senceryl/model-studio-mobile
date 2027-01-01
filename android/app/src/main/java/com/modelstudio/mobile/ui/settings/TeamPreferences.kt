package com.modelstudio.mobile.ui.settings

import com.modelstudio.mobile.uiText

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.modelstudio.mobile.ui.theme.IdeIcons
import com.modelstudio.mobile.viewmodel.IdeUiState

@Composable
internal fun TeamPreferences(
    state: IdeUiState,
    onManageTeam: () -> Unit,
    onUpdateOrchestratorPolicy: (
        enabled: Boolean,
        policy: String,
        customModelId: String,
        maxWorkers: Int,
        useVerifier: Boolean,
        autoParallel: Boolean,
    ) -> Unit,
) {
    var showAgy by remember { mutableStateOf(false) }
    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(horizontal = 18.dp, vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        item {
            FilledTonalButton(onClick = onManageTeam, modifier = Modifier.fillMaxWidth()) {
                Text(uiText("Ortak Ekip") + " · " + uiText("Ekip yönetimi"))
            }
        }
        item {
            TextButton(onClick = { showAgy = !showAgy }, modifier = Modifier.fillMaxWidth()) {
                Text("Antigravity CLI · " + uiText("Alt Ajan & Orkestratör Kontrolü") + if (showAgy) "  −" else "  +")
            }
        }
        if (showAgy) item {
            Card(modifier = Modifier.fillMaxWidth()) {
                Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Icon(
                            IdeIcons.Hub,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.size(20.dp),
                        )
                        Text(
                            text = uiText("Alt Ajan & Orkestratör Kontrolü"),
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.Bold,
                        )
                    }

                    ConfigSwitchRow(
                        title = uiText("Alt Ajan Politikasını Etkinleştir (Skill)"),
                        subtitle = if (state.orchestratorPolicyEnabled) {
                            uiText("Açık: Mesajlara eklenmez; yalnızca alt ajan gerektiğinde skill olarak okunur.")
                        } else {
                            uiText("Kapalı (Önerilen): CLI varsayılanı kullanılır, mesajlara veya Remote'a ekstra token eklenmez.")
                        },
                        checked = state.orchestratorPolicyEnabled,
                        onCheckedChange = { enabled ->
                            onUpdateOrchestratorPolicy(
                                enabled,
                                state.subagentModelPolicy,
                                state.subagentCustomModelId,
                                state.orchestratorMaxWorkers,
                                state.orchestratorUseVerifier,
                                state.orchestratorAutoParallel,
                            )
                        },
                    )

                    if (state.orchestratorPolicyEnabled) {
                        HorizontalDivider()

                        val tm = state.quota.tieredModels
                        val proChipLabel = if (tm.proLabel.isNotBlank()) uiText("Pro ({0})", tm.proLabel) else "Pro"

                        Text(
                            text = uiText("Alt Ajan Modeli (CLI Destekli Seçenekler)"),
                            style = MaterialTheme.typography.labelMedium,
                            fontWeight = FontWeight.SemiBold,
                        )
                        Row(
                            modifier = Modifier.horizontalScroll(rememberScrollState()),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            listOf(
                                "auto" to uiText("Otomatik"),
                                "inherit" to uiText("Ana Model (inherit)"),
                                "pro" to proChipLabel,
                                "flash" to "Flash",
                                "flash_lite" to "Flash Lite",
                            ).forEach { (id, label) ->
                                FilterChip(
                                    selected = state.subagentModelPolicy == id ||
                                        (id == "auto" && state.subagentModelPolicy !in setOf("auto", "inherit", "pro", "flash", "flash_lite")),
                                    onClick = {
                                        onUpdateOrchestratorPolicy(
                                            true,
                                            id,
                                            "",
                                            state.orchestratorMaxWorkers,
                                            state.orchestratorUseVerifier,
                                            state.orchestratorAutoParallel,
                                        )
                                    },
                                    label = { Text(label) },
                                )
                            }
                        }

                        Text(
                            text = uiText("Maksimum Paralel Alt Ajan"),
                            style = MaterialTheme.typography.labelMedium,
                            fontWeight = FontWeight.SemiBold,
                        )
                        Row(
                            modifier = Modifier.horizontalScroll(rememberScrollState()),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            listOf(2, 3, 4, 6, 8).forEach { count ->
                                FilterChip(
                                    selected = state.orchestratorMaxWorkers == count,
                                    onClick = {
                                        onUpdateOrchestratorPolicy(
                                            true,
                                            state.subagentModelPolicy,
                                            state.subagentCustomModelId,
                                            count,
                                            state.orchestratorUseVerifier,
                                            state.orchestratorAutoParallel,
                                        )
                                    },
                                    label = { Text("$count") },
                                )
                            }
                        }

                        HorizontalDivider()

                        ConfigSwitchRow(
                            title = uiText("Otomatik Doğrulayıcı (Verifier) Ajan"),
                            subtitle = uiText("İşçiler bitirdikten sonra doğrulayıcı alt ajan çalıştır"),
                            checked = state.orchestratorUseVerifier,
                            onCheckedChange = { enabled ->
                                onUpdateOrchestratorPolicy(
                                    true,
                                    state.subagentModelPolicy,
                                    state.subagentCustomModelId,
                                    state.orchestratorMaxWorkers,
                                    enabled,
                                    state.orchestratorAutoParallel,
                                )
                            },
                        )
                        ConfigSwitchRow(
                            title = uiText("Çoklu Görevde Otomatik Paralelleştir"),
                            subtitle = uiText("Büyük görevlerde orkestratörün alt ajan açmasını teşvik et (skill içinde)"),
                            checked = state.orchestratorAutoParallel,
                            onCheckedChange = { enabled ->
                                onUpdateOrchestratorPolicy(
                                    true,
                                    state.subagentModelPolicy,
                                    state.subagentCustomModelId,
                                    state.orchestratorMaxWorkers,
                                    state.orchestratorUseVerifier,
                                    enabled,
                                )
                            },
                        )

                        val activeSubagentDesc = when (state.subagentModelPolicy) {
                            "inherit" -> uiText("Alt ajanlar aktif ana modeli ({0}) devralır; Flash'a düşürülmez.", state.selectedModelLabel)
                            "pro" -> uiText("Alt ajanlar Pro katmanını ({0}) kullanır; Flash'a düşürülmez.", tm.proLabel.ifBlank { "pro" })
                            "flash" -> uiText("Alt ajanlar hızlı görevler için Flash katmanını ({0}) kullanır.", tm.flashLabel.ifBlank { "flash" })
                            "flash_lite" -> uiText("Alt ajanlar hafif görevler için Flash Lite ({0}) kullanır.", tm.flashLiteLabel.ifBlank { "flash_lite" })
                            else -> uiText("Otomatik: Antigravity CLI, görevin karmaşıklığına göre uygun alt ajan katmanını (inherit / pro / flash / flash_lite) kendisi seçer.")
                        }
                        Text(
                            text = activeSubagentDesc,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
            }
        }
    }
}
