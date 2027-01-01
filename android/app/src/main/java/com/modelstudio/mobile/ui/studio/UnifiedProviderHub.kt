package com.modelstudio.mobile.ui.studio

import com.modelstudio.mobile.studio.*

import com.modelstudio.mobile.uiText

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import androidx.activity.compose.BackHandler
import androidx.compose.ui.platform.LocalContext
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.animation.animateContentSize
import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.ui.window.DialogProperties
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.modelstudio.mobile.data.ActiveProvider
import com.modelstudio.mobile.data.BridgeClient
import com.modelstudio.mobile.data.ModelQuotaItem
import com.modelstudio.mobile.runtime.CloudCodeQuotaClient
import com.modelstudio.mobile.runtime.AUTO_UNAVAILABLE
import com.modelstudio.mobile.runtime.workModes
import com.modelstudio.mobile.ui.quota.ProviderGroupedModelCard
import com.modelstudio.mobile.ui.quota.QuotaModelsScreen
import com.modelstudio.mobile.ui.settings.NativeTerminalView
import com.modelstudio.mobile.ui.theme.IdeIcons
import com.modelstudio.mobile.ui.theme.IdeSemanticColors
import com.modelstudio.mobile.viewmodel.IdeTab
import com.modelstudio.mobile.viewmodel.IdeUiState
import com.modelstudio.mobile.viewmodel.IdeViewModel
import kotlin.math.roundToInt
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

@Composable
internal fun WorkModePanel(vm: IdeViewModel, state: IdeUiState) {
    var confirm by remember { mutableStateOf(false) }
    val idle = state.busyWorkspaces.isEmpty() && !state.isSendingPrompt && vm.studio.idle &&
        !vm.studio.teamActive && state.pendingPermission == null
    if (confirm) com.modelstudio.mobile.ui.auth.AccessDialog(vm) { confirm = false }
    Card(modifier=Modifier.fillMaxWidth()) {
        Column(Modifier.padding(14.dp),verticalArrangement=Arrangement.spacedBy(8.dp)) {
            Text(uiText("Çalışma modları"),style=MaterialTheme.typography.titleMedium,fontWeight=FontWeight.SemiBold)
            Text(uiText("Her seçim yalnızca ilgili sağlayıcıyı etkiler."),style=MaterialTheme.typography.bodySmall)
            OutlinedButton(enabled = idle, onClick = { confirm = true }) {
                Text(uiText("Erişim profili seç"))
            }
            ActiveProvider.entries.forEach { provider ->
                HorizontalDivider()
                val active = provider == state.activeProvider
                Text(provider.title + if (active) uiText(" · Etkin") else "",style=MaterialTheme.typography.titleSmall,
                    color=if (active) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface)
                ProviderModeRow(vm,state,provider)
            }
        }
    }
}

@Composable
private fun ProviderModeRow(vm: IdeViewModel, state: IdeUiState, provider: ActiveProvider) {
    val studio = vm.studio
    val api = when (provider) {
        ActiveProvider.OPENCODE -> studio.data.profile(Agent.OPENCODE).api
        ActiveProvider.CODEX -> studio.data.profile(Agent.CODEX).api
        ActiveProvider.CLAUDE -> studio.data.profile(Agent.CLAUDE).api
        else -> false
    }
    if (api) {
        Text(uiText("API bağlantısı · Yerel araçlar kapalı. Mod seçmek için CLI bağlantısını kullanın."),
            style=MaterialTheme.typography.bodySmall)
        return
    }
    val selected = when (provider) {
        ActiveProvider.OPENCODE -> state.workspaceContextStore.openCodeMode
        ActiveProvider.CODEX -> state.codexSandboxMode
        ActiveProvider.CLAUDE -> state.claudePermissionMode
        ActiveProvider.AGY -> state.activeModes.current ?: state.selectedMode
        ActiveProvider.TEAM -> if (studio.room.team) studio.room.mode.name.lowercase() else "off"
    }
    val editable = provider != ActiveProvider.TEAM || (studio.idle && !studio.teamActive)
    val options = workModes.getValue(provider)
    Row(modifier=Modifier.horizontalScroll(rememberScrollState()),horizontalArrangement=Arrangement.spacedBy(6.dp)) {
        options.forEach { mode ->
            val supported = provider != ActiveProvider.AGY || state.activeModes.supports(mode.id)
            FilterChip(selected=supported && selected == mode.id, enabled=editable && supported,
                onClick={ vm.setWorkMode(provider,mode.id) }, label={ Text(uiText(mode.label)) })
        }
    }
    val hint = when (provider) {
        ActiveProvider.AGY -> when {
            !state.activeModes.supports("auto") -> AUTO_UNAVAILABLE
            selected == "plan" -> uiText("Planlama ve inceleme için kullanılır.")
            selected == "accept-edits" -> uiText("Dosya düzenlemelerini kabul eder. Komutlar onay gerektirebilir.")
            selected == "auto" && state.activeModes.current == null -> uiText("Otomatik tercihi, oturum açıldığında doğrulanır.")
            selected == "auto" -> uiText("Düzenlemeler ve güvenli komutlar otomatik onaylanabilir.")
            else -> uiText("Standart modda araç izin kuralları uygulanır.")
        }
        ActiveProvider.CODEX -> when (selected) {
            "workspace-write" -> uiText("Yazma erişimi projeyle sınırlıdır. PRoot desteklemiyorsa işlem durur.")
            "danger-full-access" -> uiText("PRoot ortamında proje dışındaki dosyalar da değiştirilebilir.")
            else -> uiText("Dosyalara yazma kapalıdır.")
        }
        ActiveProvider.OPENCODE -> when (selected) {
            "auto" -> "OpenCode · build --auto"
            "build" -> "OpenCode · build"
            else -> "OpenCode · plan"
        }
        ActiveProvider.CLAUDE -> when (selected) {
            "bypassPermissions" -> uiText("Claude araç onaylarını atlar. Bu seçenek geniş yetki verir.")
            "acceptEdits" -> uiText("Dosya düzenlemelerini otomatik kabul eder.")
            "plan" -> uiText("Kod değişikliği yapmadan inceleme ve planlama.")
            else -> uiText("Claude kendi standart izin politikasını uygular.")
        }
        ActiveProvider.TEAM -> studio.room.project + " · " + when (selected) {
            "controlled" -> uiText("Yalnızca Ajanlar bölümünde seçtiğiniz yardımcılara iş verilir.")
            "ask" -> uiText("Her alt görev için onay istenir.")
            "auto" -> uiText("Uygun yardımcılara otomatik görev verilir. Cihaz izinleri değişmez.")
            else -> uiText("Ana ajan tek başına çalışır.")
        }
    }
    Text(hint,style=MaterialTheme.typography.bodySmall,color=MaterialTheme.colorScheme.onSurfaceVariant)
}

@Composable
private fun AntigravityWeeklyQuota(state: IdeUiState) {
    val weekly = state.quota.groups.mapNotNull { group ->
        val bucket = group.buckets.firstOrNull { it.window == "weekly" && it.remainingFraction != null }
            ?: return@mapNotNull null
        val label = when {
            group.displayName.contains("Gemini", true) -> "Gemini"
            CloudCodeQuotaClient.isThirdPartyModel(group.displayName, "") -> "Claude / GPT"
            else -> group.displayName
        }
        val percent = (requireNotNull(bucket.remainingFraction) * 100).roundToInt().coerceIn(0, 100)
        val countdown = CloudCodeQuotaClient.formatResetCountdown(bucket.resetTime)
        "$label %$percent" + if (countdown.isBlank()) "" else " ($countdown)"
    }
    val summary = when {
        weekly.isNotEmpty() -> uiText("Haftalık kalan · ") + weekly.joinToString("   •   ")
        state.isRefreshingQuota -> uiText("Haftalık kota yükleniyor…")
        else -> uiText("Haftalık kota verisi alınamadı")
    }
    Text(summary, style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.SemiBold)
}

@Composable
fun UnifiedProviderQuickSheet(
    viewModel: IdeViewModel,
    state: IdeUiState,
    onClose: () -> Unit,
    onBack: () -> Unit,
) {
    val s = viewModel.studio
    val selectedTab = state.activeProvider
    var configAgent by remember { mutableStateOf<Agent?>(null) }

    LazyColumn(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(max = 600.dp)
            .padding(horizontal = 16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        item {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, uiText("Model seç")) }
                Text(selectedTab.title, Modifier.weight(1f), style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                IconButton(onClick = { onClose(); viewModel.selectTab(IdeTab.QUOTA) }) {
                    Icon(IdeIcons.Hub, uiText("Tüm Ajanlar"))
                }
            }
        }

        item(key = "provider_section_${selectedTab.name}") {
            UnifiedProviderQuickSection(
                viewModel = viewModel,
                state = state,
                selectedTab = selectedTab,
                onClose = onClose,
                onSelectVariant = { v -> viewModel.selectProviderModelVariant(v) },
                onOpenConfig = { configAgent = it },
            )
        }

        item { Spacer(Modifier.height(24.dp)) }
    }

    configAgent?.let { agent ->
        UnifiedProviderConfigDialog(viewModel, state, s, agent, onClose = { configAgent = null })
    }
}

@Composable
internal fun UnifiedProviderQuickSection(
    viewModel: IdeViewModel,
    state: IdeUiState,
    selectedTab: ActiveProvider,
    onClose: () -> Unit,
    onSelectVariant: (com.modelstudio.mobile.data.ProviderModelVariant) -> Unit,
    onOpenConfig: (Agent) -> Unit,
    onActivateTeam: (() -> Unit)? = null,
) {
    val s = viewModel.studio
    val revision = s.revision
    when (selectedTab) {
        ActiveProvider.OPENCODE -> {
            val prof = s.data.profile(Agent.OPENCODE)
            val installed = remember(revision) { s.engines.packages.ready(Agent.OPENCODE) }
            val hasKey = remember(revision) { s.engines.keys.has(Agent.OPENCODE) }
            val ready = viewModel.isProviderReady(selectedTab)
            val openCodeModelIds = s.openCodeChoices(prof.api)
            val openCodeGroups = remember(openCodeModelIds, prof.api) {
                buildOpenCodeModelGroups(openCodeModelIds, prof.api)
            }
            var expandedOpenCodeModel by remember { mutableStateOf<String?>(null) }

            ProviderQuickControlCard(
                title = "OpenCode",
                ready = ready,
                status = when {
                    prof.api && hasKey && prof.model.isNotBlank() -> uiText("API Hazır • {0}", formatOpenCodeModelLabel(prof.model))
                    prof.api -> uiText("API anahtarı veya model gerekli")
                    !s.nativeArm -> uiText("Yerel CLI için ARM64 gerekli (API kullanılabilir)")
                    ready -> uiText("CLI Hazır • {0}", formatOpenCodeModelLabel(prof.model))
                    else -> s.engines.packages.progress(Agent.OPENCODE)
                },
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(uiText("Bağlantı Modu"), style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.SemiBold)
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        FilterChip(
                            selected = !prof.api,
                            enabled = s.nativeArm,
                            onClick = { viewModel.setOpenCodeConfig(useApi = false) },
                            label = { Text("OpenCode CLI") },
                        )
                        FilterChip(
                            selected = prof.api,
                            onClick = { viewModel.setOpenCodeConfig(useApi = true) },
                            label = { Text("OpenCode API") },
                        )
                    }
                }

                if (!prof.api) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(uiText("Çalışma / İzin Modu"), style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.SemiBold)
                        if (ready) {
                            TextButton(
                                onClick = { s.refreshOpenCodeModels() },
                                enabled = s.idle,
                            ) {
                                Text(uiText("Modelleri Yenile"))
                            }
                        }
                    }
                    ProviderModeRow(viewModel, state, selectedTab)
                } else {
                    Text(
                        text = uiText("{0} • {1} model", "OpenCode API", openCodeGroups.size),
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }

                if (openCodeGroups.isNotEmpty()) {
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        openCodeGroups.forEach { group ->
                            val key = group.primaryVariant.modelId
                            val isCurModel = state.activeProvider == ActiveProvider.OPENCODE && prof.model.equals(key, ignoreCase = true)
                            ProviderGroupedModelCard(
                                group = group,
                                selectedModelId = if (state.activeProvider == ActiveProvider.OPENCODE) prof.model else "",
                                selectedModelLabel = "",
                                selectedEffort = state.workspaceContextStore.openCodeEffort,
                                defaultProvider = state.defaultProvider,
                                defaultModelId = state.defaultModelId,
                                defaultEffort = state.defaultEffort,
                                expanded = expandedOpenCodeModel == key,
                                onHeaderClick = {
                                    if (group.variants.size <= 1) {
                                        if (!isCurModel) onSelectVariant(group.primaryVariant)
                                        else expandedOpenCodeModel = if (expandedOpenCodeModel == key) null else key
                                    } else {
                                        expandedOpenCodeModel = if (expandedOpenCodeModel == key) null else key
                                    }
                                },
                                onSelectVariant = onSelectVariant,
                                onSetDefault = { v -> viewModel.setDefaultProviderVariant(v) },
                            )
                        }
                    }
                }

                Row(
                    modifier = Modifier.horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    if (!prof.api && s.nativeArm) {
                        if (!installed) {
                            Button(enabled = s.idle, onClick = { onClose(); s.install(Agent.OPENCODE) }) {
                                Text(uiText("Kur veya devam et"))
                            }
                        } else {
                            Button(enabled = s.idle, onClick = { onClose(); viewModel.openProviderCliTerminal(Agent.OPENCODE, listOf("auth", "login")) }) {
                                Text(uiText("Oturum aç"))
                            }
                            OutlinedButton(
                                enabled = s.idle,
                                onClick = {
                                    onClose()
                                    val args = openCodeArgs(
                                        prof.model,
                                        state.workspaceContextStore.openCodeMode,
                                        null,
                                        interactive = true,
                                    )
                                    viewModel.openProviderCliTerminal(Agent.OPENCODE, args)
                                },
                            ) {
                                Text(uiText("Etkileşimli CLI"))
                            }
                        }
                    }
                    OutlinedButton(onClick = { onOpenConfig(Agent.OPENCODE) }) {
                        Text(uiText("API & Detay"))
                    }
                }
            }
        }
        ActiveProvider.CODEX -> {
            val prof = s.data.profile(Agent.CODEX)
            val installed = remember(revision) { s.engines.packages.ready(Agent.CODEX) }
            val hasCliAuth = remember(revision) { s.engines.hasCodexCliAuth() }
            val hasKey = remember(revision) { s.engines.keys.has(Agent.CODEX) }
            val codexQuota = state.providerQuotas[ActiveProvider.CODEX]
            val codexGroups = remember(state.codexModels, codexQuota?.groups) {
                LiveModelParsers.buildProviderModelGroups(ActiveProvider.CODEX, state.codexModels, codexQuota?.groups.orEmpty())
            }
            var expandedCodexModel by remember { mutableStateOf<String?>(null) }

            ProviderQuickControlCard(
                title = "OpenAI Codex",
                status = when {
                    prof.api && hasKey && prof.model.isNotBlank() -> uiText("API Hazır • {0}", prof.model)
                    prof.api -> uiText("API anahtarı veya model gerekli")
                    !s.nativeArm -> uiText("Yerel CLI için ARM64 gerekli (API kullanılabilir)")
                    installed && hasCliAuth -> {
                        val acct = codexQuota?.account?.takeIf { it.isNotBlank() }
                        val plan = codexQuota?.plan?.takeIf { it.isNotBlank() }
                        listOfNotNull(acct ?: uiText("ChatGPT CLI Hazır"), plan).joinToString(" • ")
                    }
                    installed -> uiText("CLI kurulu • ChatGPT girişi gerekli")
                    else -> s.engines.packages.progress(Agent.CODEX)
                },
                ready = viewModel.isProviderReady(ActiveProvider.CODEX),
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(uiText("Bağlantı Modu"), style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.SemiBold)
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        FilterChip(
                            selected = !prof.api,
                            enabled = s.nativeArm,
                            onClick = { viewModel.setCodexConfig(useApi = false) },
                            label = { Text("ChatGPT CLI") },
                        )
                        FilterChip(
                            selected = prof.api,
                            onClick = { viewModel.setCodexConfig(useApi = true) },
                            label = { Text("OpenAI API") },
                        )
                    }
                }

                if (!prof.api) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(uiText("Çalışma / Yetki Modu"), style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.SemiBold)
                        TextButton(
                            onClick = {
                                viewModel.refreshProviderModels(forceProbe = true)
                                viewModel.refreshProviderQuota(ActiveProvider.CODEX)
                            },
                            enabled = !state.isRefreshingProviderModels && codexQuota?.refreshing != true,
                        ) {
                            Text(if (state.isRefreshingProviderModels || codexQuota?.refreshing == true) uiText("Yenileniyor...") else uiText("Kotayı Yenile"))
                        }
                    }
                    ProviderModeRow(viewModel, state, ActiveProvider.CODEX)
                } else {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            text = uiText("{0} • {1} model", state.codexModelsSource, codexGroups.size),
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        TextButton(
                            onClick = {
                                viewModel.refreshProviderModels(forceProbe = true)
                                viewModel.refreshProviderQuota(ActiveProvider.CODEX)
                            },
                            enabled = !state.isRefreshingProviderModels,
                        ) {
                            Text(if (state.isRefreshingProviderModels) uiText("Yenileniyor...") else uiText("Yenile"))
                        }
                    }
                }

                if (codexGroups.isNotEmpty()) {
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        codexGroups.forEach { group ->
                            val key = group.primaryVariant.modelId
                            val isCurModel = state.activeProvider == ActiveProvider.CODEX && prof.model.equals(key, ignoreCase = true)
                            ProviderGroupedModelCard(
                                group = group,
                                selectedModelId = if (state.activeProvider == ActiveProvider.CODEX) prof.model else "",
                                selectedModelLabel = "",
                                selectedEffort = state.codexReasoningEffort,
                                defaultProvider = state.defaultProvider,
                                defaultModelId = state.defaultModelId,
                                defaultEffort = state.defaultEffort,
                                expanded = expandedCodexModel == key,
                                onHeaderClick = {
                                    if (group.variants.size <= 1) {
                                        if (!isCurModel) onSelectVariant(group.primaryVariant)
                                        else expandedCodexModel = if (expandedCodexModel == key) null else key
                                    } else {
                                        expandedCodexModel = if (expandedCodexModel == key) null else key
                                    }
                                },
                                onSelectVariant = onSelectVariant,
                                onSetDefault = { v -> viewModel.setDefaultProviderVariant(v) },
                            )
                        }
                    }
                }

                Row(
                    modifier = Modifier.horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    if (!prof.api && s.nativeArm) {
                        if (!installed) {
                            Button(enabled = s.idle, onClick = { onClose(); s.install(Agent.CODEX) }) {
                                Text(uiText("Codex CLI Kur"))
                            }
                        } else {
                            if (!hasCliAuth) {
                                Button(enabled = s.idle, onClick = { onClose(); viewModel.openProviderCliTerminal(Agent.CODEX, listOf("login")) }) {
                                    Text(uiText("ChatGPT Girişi"))
                                }
                                OutlinedButton(enabled = s.idle, onClick = { onClose(); viewModel.openProviderCliTerminal(Agent.CODEX, listOf("login", "--device-auth")) }) {
                                    Text(uiText("Cihaz Kodu"))
                                }
                            }
                            OutlinedButton(enabled = s.idle, onClick = { onClose(); viewModel.openProviderCliTerminal(Agent.CODEX, emptyList()) }) {
                                Text(uiText("Etkileşimli CLI"))
                            }
                        }
                    }
                    OutlinedButton(onClick = { onOpenConfig(Agent.CODEX) }) {
                        Text(uiText("API & Detay"))
                    }
                }
            }
        }

        ActiveProvider.CLAUDE -> {
            val prof = s.data.profile(Agent.CLAUDE)
            val installed = remember(revision) { s.engines.packages.ready(Agent.CLAUDE) }
            val hasCliAuth = remember(revision) { s.engines.hasClaudeCliAuth() }
            val hasKey = remember(revision) { s.engines.keys.has(Agent.CLAUDE) }
            val claudeQuota = state.providerQuotas[ActiveProvider.CLAUDE]
            val claudeGroups = remember(state.claudeModels, claudeQuota?.groups) {
                LiveModelParsers.buildProviderModelGroups(ActiveProvider.CLAUDE, state.claudeModels, claudeQuota?.groups.orEmpty())
            }
            var expandedClaudeModel by remember { mutableStateOf<String?>(null) }

            ProviderQuickControlCard(
                title = "Anthropic Claude Code",
                status = when {
                    prof.api && hasKey && prof.model.isNotBlank() -> uiText("API Hazır • {0}", prof.model)
                    prof.api -> uiText("API anahtarı veya model gerekli")
                    !s.nativeArm -> uiText("Yerel CLI için ARM64 gerekli (API kullanılabilir)")
                    installed && hasCliAuth -> {
                        val acct = claudeQuota?.account?.takeIf { it.isNotBlank() }
                        val plan = claudeQuota?.plan?.takeIf { it.isNotBlank() }
                        listOfNotNull(acct ?: uiText("Claude CLI Hazır"), plan).joinToString(" • ")
                    }
                    installed -> uiText("CLI kurulu • Claude girişi gerekli")
                    else -> s.engines.packages.progress(Agent.CLAUDE)
                },
                ready = viewModel.isProviderReady(ActiveProvider.CLAUDE),
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(uiText("Bağlantı Modu"), style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.SemiBold)
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        FilterChip(
                            selected = !prof.api,
                            enabled = s.nativeArm,
                            onClick = { viewModel.setClaudeConfig(useApi = false) },
                            label = { Text("Claude CLI") },
                        )
                        FilterChip(
                            selected = prof.api,
                            onClick = { viewModel.setClaudeConfig(useApi = true) },
                            label = { Text("Anthropic API") },
                        )
                    }
                }

                if (!prof.api) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(uiText("Çalışma / İzin Modu"), style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.SemiBold)
                        TextButton(
                            onClick = {
                                viewModel.refreshProviderModels(forceProbe = true)
                                viewModel.refreshProviderQuota(ActiveProvider.CLAUDE)
                            },
                            enabled = !state.isRefreshingProviderModels && claudeQuota?.refreshing != true,
                        ) {
                            Text(if (state.isRefreshingProviderModels || claudeQuota?.refreshing == true) uiText("Yenileniyor...") else uiText("Kotayı Yenile"))
                        }
                    }
                    ProviderModeRow(viewModel, state, ActiveProvider.CLAUDE)
                } else {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            text = uiText("{0} • {1} model", state.claudeModelsSource, claudeGroups.size),
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        TextButton(
                            onClick = {
                                viewModel.refreshProviderModels(forceProbe = true)
                                viewModel.refreshProviderQuota(ActiveProvider.CLAUDE)
                            },
                            enabled = !state.isRefreshingProviderModels,
                        ) {
                            Text(if (state.isRefreshingProviderModels) uiText("Yenileniyor...") else uiText("Yenile"))
                        }
                    }
                }

                if (claudeGroups.isNotEmpty()) {
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        claudeGroups.forEach { group ->
                            val key = group.primaryVariant.modelId
                            val isCurModel = state.activeProvider == ActiveProvider.CLAUDE && prof.model.equals(key, ignoreCase = true)
                            ProviderGroupedModelCard(
                                group = group,
                                selectedModelId = if (state.activeProvider == ActiveProvider.CLAUDE) prof.model else "",
                                selectedModelLabel = "",
                                selectedEffort = state.claudeReasoningEffort,
                                defaultProvider = state.defaultProvider,
                                defaultModelId = state.defaultModelId,
                                defaultEffort = state.defaultEffort,
                                expanded = expandedClaudeModel == key,
                                onHeaderClick = {
                                    if (group.variants.size <= 1) {
                                        if (!isCurModel) onSelectVariant(group.primaryVariant)
                                        else expandedClaudeModel = if (expandedClaudeModel == key) null else key
                                    } else {
                                        expandedClaudeModel = if (expandedClaudeModel == key) null else key
                                    }
                                },
                                onSelectVariant = onSelectVariant,
                                onSetDefault = { v -> viewModel.setDefaultProviderVariant(v) },
                            )
                        }
                    }
                }

                Row(
                    modifier = Modifier.horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    if (!prof.api && s.nativeArm) {
                        if (!installed) {
                            Button(enabled = s.idle, onClick = { onClose(); s.install(Agent.CLAUDE) }) {
                                Text(uiText("Claude CLI Kur"))
                            }
                        } else {
                            if (!hasCliAuth) {
                                Button(enabled = s.idle, onClick = { onClose(); viewModel.openProviderCliTerminal(Agent.CLAUDE, listOf("auth", "login")) }) {
                                    Text(uiText("Claude Girişi"))
                                }
                            }
                            OutlinedButton(enabled = s.idle, onClick = { onClose(); viewModel.openProviderCliTerminal(Agent.CLAUDE, emptyList()) }) {
                                Text(uiText("Etkileşimli CLI"))
                            }
                        }
                    }
                    OutlinedButton(onClick = { onOpenConfig(Agent.CLAUDE) }) {
                        Text(uiText("API & Detay"))
                    }
                }
            }
        }

        ActiveProvider.AGY -> {
            val agyGroups = remember(state.quota.models) {
                CloudCodeQuotaClient.groupAntigravityProviderModels(state.quota.models)
            }
            val agyInstalled = remember(revision) { viewModel.runtime.isBinaryReady() }
            var expandedBase by remember { mutableStateOf<String?>(null) }

            ProviderQuickControlCard(
                title = "Google Antigravity (ACP)",
                status = when {
                    !s.nativeArm -> uiText("Antigravity yerel motoru ARM64 cihaz gerektirir.")
                    !agyInstalled -> s.engines.packages.progress(Agent.AGY)
                    !state.authenticated -> uiText("Google hesabı bağlı değil")
                    else -> listOfNotNull(
                        state.quota.user.email.takeIf { it.isNotBlank() } ?: uiText("Google hesabı bağlı"),
                        state.quota.user.planName.takeIf { it.isNotBlank() },
                    ).joinToString(" • ")
                },
                ready = viewModel.isProviderReady(ActiveProvider.AGY),
            ) {
                if (!agyInstalled && s.nativeArm) {
                    Button(
                        enabled = s.idle,
                        onClick = {
                            onClose()
                            s.install(Agent.AGY)
                        },
                    ) {
                        Text(uiText("Antigravity CLI Kur"))
                    }
                } else if (!state.authenticated) {
                    Button(
                        enabled = s.nativeArm,
                        onClick = {
                            onClose()
                            viewModel.openGoogleLoginDialog()
                        },
                    ) {
                        Text(uiText("Google ile Giriş Yap"))
                    }
                } else {
                    AntigravityWeeklyQuota(state)
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(uiText("Çalışma Modu"), style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.SemiBold)
                        TextButton(onClick = { viewModel.refreshProviderQuota(ActiveProvider.AGY) }, enabled = !state.isRefreshingQuota) {
                            Text(if (state.isRefreshingQuota) uiText("Yenileniyor...") else uiText("Kotayı Yenile"))
                        }
                    }
                    ProviderModeRow(viewModel, state, ActiveProvider.AGY)
                    if (agyGroups.isNotEmpty()) {
                        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            agyGroups.forEach { group ->
                                val isCurModel = state.activeProvider == ActiveProvider.AGY &&
                                    group.variants.any {
                                        (state.selectedModelId.isNotBlank() && it.modelId.equals(state.selectedModelId, ignoreCase = true)) ||
                                            (state.selectedModelLabel.isNotBlank() && it.model.label.equals(state.selectedModelLabel, ignoreCase = true))
                                    }
                                ProviderGroupedModelCard(
                                    group = group,
                                    selectedModelId = if (state.activeProvider == ActiveProvider.AGY) state.selectedModelId else "",
                                    selectedModelLabel = if (state.activeProvider == ActiveProvider.AGY) state.selectedModelLabel else "",
                                    selectedEffort = "",
                                    defaultProvider = state.defaultProvider,
                                    defaultModelId = state.defaultModelId,
                                    defaultEffort = state.defaultEffort,
                                    expanded = expandedBase == group.baseName,
                                    onHeaderClick = {
                                        if (group.variants.size <= 1) {
                                            if (!isCurModel) onSelectVariant(group.primaryVariant)
                                            else expandedBase = if (expandedBase == group.baseName) null else group.baseName
                                        } else {
                                            expandedBase = if (expandedBase == group.baseName) null else group.baseName
                                        }
                                    },
                                    onSelectVariant = onSelectVariant,
                                    onSetDefault = { v -> viewModel.setDefaultProviderVariant(v) },
                                )
                            }
                        }
                    }
                }
            }
        }

        ActiveProvider.TEAM -> {
            val r = s.room
            val available = remember(revision, r, state.authenticated) { s.available() }
            val editable = s.idle && !s.teamActive
            ProviderQuickControlCard(
                title = uiText("Ortak Ekip · {0}", r.project),
                status = if (available.isEmpty()) {
                    uiText("Bağlantıları ve ekip bütçesini kontrol edin.")
                } else {
                    uiText("Hazır · {0}", available.joinToString { it.title })
                },
                ready = available.isNotEmpty(),
            ) {
                if (onActivateTeam != null && state.activeProvider != ActiveProvider.TEAM) {
                    Button(
                        modifier = Modifier.fillMaxWidth(),
                        onClick = onActivateTeam,
                    ) {
                        Text(uiText("Sohbeti aç"))
                    }
                }
                FilledTonalButton(
                    modifier = Modifier.fillMaxWidth(),
                    onClick = {
                        onClose()
                        viewModel.setAgentsSubTab(1)
                        viewModel.selectTab(IdeTab.QUOTA)
                    },
                ) {
                    Text(uiText("Görev panosu · {0}", teamBoardStatus(r, s.teamActive)))
                }
                Text(uiText("Ana Ajan"), style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.SemiBold)
                var menu by remember { mutableStateOf(false) }
                Box {
                    OutlinedButton(enabled = editable, onClick = { menu = true }) {
                        Text(r.leader?.title ?: uiText("Otomatik"))
                        Icon(Icons.Default.ArrowDropDown, null)
                    }
                    DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
                        (listOf<Agent?>(null) + available).forEach { agent ->
                            DropdownMenuItem(text = { Text(agent?.title ?: uiText("Otomatik")) },
                                trailingIcon = { if (r.leader == agent) Icon(Icons.Default.Check, null) },
                                onClick = { menu = false; s.change(r.copy(leader = agent)) })
                        }
                    }
                }
                ProviderModeRow(viewModel, state, ActiveProvider.TEAM)
                TeamAvailabilityHint(r, available)
            }
        }
    }
}

@Composable
private fun ProviderQuickControlCard(
    title: String,
    status: String,
    ready: Boolean,
    content: @Composable ColumnScope.() -> Unit,
) {
    Surface(
        shape = RoundedCornerShape(18.dp),
        color = MaterialTheme.colorScheme.surfaceContainer,
        border = BorderStroke(
            1.dp,
            if (ready) IdeSemanticColors.QuotaHigh.copy(alpha = 0.5f) else MaterialTheme.colorScheme.outlineVariant,
        ),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Box(
                    modifier = Modifier
                        .size(9.dp)
                        .clip(CircleShape)
                        .background(if (ready) IdeSemanticColors.QuotaHigh else MaterialTheme.colorScheme.outline),
                )
                Column(modifier = Modifier.weight(1f)) {
                    Text(title, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold)
                    Text(status, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
            content()
        }
    }
}

@Composable
fun UnifiedAgentsHubScreen(
    viewModel: IdeViewModel,
    state: IdeUiState,
) {
    val s = viewModel.studio
    Column(Modifier.fillMaxSize(), horizontalAlignment = Alignment.CenterHorizontally) {
        Column(Modifier.widthIn(max = 840.dp).fillMaxWidth()) {
            com.modelstudio.mobile.ui.theme.SectionPicker(
                listOf(uiText("Bağlantılar"), uiText("Ortak Ekip"), uiText("Limitler")),
                state.agentsSubTab, viewModel::setAgentsSubTab)
        }
        Box(Modifier.weight(1f).widthIn(max = 840.dp).fillMaxWidth()) {
            when (state.agentsSubTab) {
                0 -> UnifiedConnectionsTab(viewModel = viewModel, state = state, s = s)
                1 -> key(s.room.id) { UnifiedTeamTab(viewModel = viewModel, s = s, state = state) }
                2 -> {
                    val ocProf = s.data.profile(Agent.OPENCODE)
                    val ocModelIds = s.openCodeChoices(ocProf.api)
                    val ocGroups = remember(ocModelIds, ocProf.api) {
                        buildOpenCodeModelGroups(ocModelIds, ocProf.api)
                    }
                    val ocReady = viewModel.isProviderReady(ActiveProvider.OPENCODE)
                    QuotaModelsScreen(
                        state = state,
                        openCodeGroups = ocGroups,
                        openCodeSelectedModelId = ocProf.model,
                        openCodeConnected = ocReady,
                        openCodeIsApi = ocProf.api,
                        codexSelectedModelId = s.data.profile(Agent.CODEX).model,
                        claudeSelectedModelId = s.data.profile(Agent.CLAUDE).model,
                        onSelectVariant = { viewModel.selectProviderModelVariant(it) },
                        onSetDefaultVariant = { viewModel.setDefaultProviderVariant(it) },
                        onRefreshProvider = { prov ->
                            if (prov == ActiveProvider.OPENCODE && !ocProf.api && ocReady) {
                                s.refreshOpenCodeModels()
                            } else {
                                viewModel.refreshProviderQuota(prov)
                            }
                        },
                        onRefreshAll = {
                            viewModel.refreshProviderModels(forceProbe = true)
                            viewModel.refreshAllProviderQuotas()
                        },
                        onClaimBankedReset = { viewModel.claimBankedQuotaReset(it) },
                        onOpenConnections = { viewModel.setAgentsSubTab(0) },
                    )
                }
            }
        }
    }
}

@Composable
internal fun UnifiedConnectionsTab(
    viewModel: IdeViewModel,
    state: IdeUiState,
    s: Studio,
) {
    var configAgent by remember { mutableStateOf<Agent?>(null) }
    var installTarget by remember { mutableStateOf<Agent?>(null) }
    val ubuntu by viewModel.termuxManager.ubuntuState.collectAsStateWithLifecycle()
    val revision = s.revision

    var expandedAgent by remember { mutableStateOf<Agent?>(null) }
    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        item {
            val working = state.liveOfficeDesks.count { it.status == com.modelstudio.mobile.data.AgentDeskStatus.WORKING }
            Column(Modifier.fillMaxWidth().clickable { viewModel.openAgentOffice() }) {
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Text(uiText("{0} aktif ajan", working), Modifier.weight(1f), style = MaterialTheme.typography.titleMedium)
                    Text(uiText("Görevler"), color = MaterialTheme.colorScheme.primary,
                        style = MaterialTheme.typography.labelLarge)
                    Icon(IdeIcons.ArrowUpward, null, Modifier.size(18.dp).rotate(45f), tint = MaterialTheme.colorScheme.primary)
                }
                com.modelstudio.mobile.ui.office.ActivityWave(working > 0, Modifier.fillMaxWidth().height(86.dp))
            }
            if (!s.nativeArm) {
                Surface(
                    shape = RoundedCornerShape(12.dp),
                    color = MaterialTheme.colorScheme.secondaryContainer,
                    modifier = Modifier.fillMaxWidth().padding(top = 8.dp),
                ) {
                    Text(
                        text = uiText("Yerel CLI ikilileri ARM64 cihaz gerektirir. Bu cihazda Codex ve Claude için API bağlantılarını kullanabilirsiniz."),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSecondaryContainer,
                        modifier = Modifier.padding(12.dp),
                    )
                }
            }
            if (s.busy.isNotBlank()) {
                Row(
                    modifier = Modifier.fillMaxWidth().padding(top = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    CircularProgressIndicator(modifier = Modifier.size(16.dp), strokeWidth = 2.dp)
                    Text(s.busy, modifier = Modifier.weight(1f), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.primary)
                    TextButton(onClick = s::cancel) { Text(uiText("Durdur")) }
                }
                if (ubuntu.message.isNotBlank()) {
                    Text(ubuntu.message, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
            if (s.auth.isNotBlank()) {
                Text(s.auth, style = MaterialTheme.typography.bodySmall, color = IdeSemanticColors.QuotaHigh)
            }
            if (s.error.isNotBlank()) {
                Surface(
                    shape = RoundedCornerShape(12.dp),
                    color = MaterialTheme.colorScheme.errorContainer,
                    modifier = Modifier.fillMaxWidth().padding(top = 6.dp),
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(s.error, modifier = Modifier.weight(1f), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onErrorContainer)
                        IconButton(onClick = { s.error = "" }, modifier = Modifier.size(24.dp)) {
                            Icon(Icons.Default.Close, contentDescription = uiText("Kapat"), modifier = Modifier.size(16.dp))
                        }
                    }
                }
            }
        }

        items(Agent.entries, key = { it.name }) { a ->
            val p = s.data.profile(a)
            val providerEnum = when (a) {
                Agent.CODEX -> ActiveProvider.CODEX
                Agent.CLAUDE -> ActiveProvider.CLAUDE
                Agent.OPENCODE -> ActiveProvider.OPENCODE
                Agent.AGY -> ActiveProvider.AGY
            }
            val isActiveProvider = state.activeProvider == providerEnum
            val ready = remember(revision, a, state.authenticated, p) { viewModel.isProviderReady(providerEnum) }
            val installed = remember(revision, a) {
                if (a == Agent.AGY) viewModel.runtime.isBinaryReady() else s.engines.packages.ready(a)
            }

            val expanded = expandedAgent == a
            Surface(
                shape = RoundedCornerShape(18.dp),
                color = MaterialTheme.colorScheme.surfaceContainerLow,
                border = if (isActiveProvider) BorderStroke(1.dp, MaterialTheme.colorScheme.primary) else null,
                modifier = Modifier.fillMaxWidth(),
            ) {
                Column(modifier = Modifier.animateContentSize().padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth().clickable {
                            expandedAgent = if (expanded) null else a
                        }.heightIn(min = 48.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            modifier = Modifier.weight(1f),
                        ) {
                            Box(
                                modifier = Modifier
                                    .size(10.dp)
                                    .clip(CircleShape)
                                    .background(if (ready) IdeSemanticColors.QuotaHigh else MaterialTheme.colorScheme.outline),
                            )
                            Column {
                                Text(
                                    text = if (a == Agent.CLAUDE) "Claude Code" else a.title,
                                    style = MaterialTheme.typography.titleMedium,
                                    fontWeight = FontWeight.Bold,
                                )
                                Text(
                                    text = when {
                                        a == Agent.OPENCODE && ready && p.api -> uiText("API anahtarı kayıtlı · {0}",p.model)
                                        ready && p.api -> uiText("API Hazır • {0}", p.model)
                                        ready -> uiText("CLI Hazır • {0}", p.model.ifBlank { uiText("Varsayılan") })
                                        !s.nativeArm && !p.api -> if (a == Agent.AGY) uiText("ARM64 cihaz gerekli") else uiText("ARM64 gerekli (API eklenebilir)")
                                        p.api && !p.valid() -> uiText("API model kimliği gerekli")
                                        p.api && !s.engines.keys.has(a) -> uiText("API anahtarı gerekli")
                                        else -> uiText("Bağlantı / giriş bekleniyor")
                                    },
                                    style = MaterialTheme.typography.bodySmall,
                                    color = if (ready) IdeSemanticColors.QuotaHigh else MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                        }
                        Icon(Icons.Default.KeyboardArrowDown, uiText("Ayrıntılar"),
                            Modifier.rotate(if (expanded) 180f else 0f))
                    }
                    if (expanded) {
                        OutlinedButton(enabled = s.idle, onClick = { configAgent = a }) {
                            Text(uiText("Ayarla"))
                        }
                        if (a == Agent.AGY) {
                            if (state.authenticated) AntigravityWeeklyQuota(state)
                            Text(
                                text = uiText("Google hesabı · ACP · Canlı 5s/Haftalık kotalar · Çoklu alt ajan"),
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                            if (s.nativeArm) {
                                val agyStatusText = if (s.engines.packages.ready(Agent.AGY)) {
                                    s.engines.packages.progress(Agent.AGY)
                                } else if (installed) {
                                    uiText("Sürüm kontrolü geçti")
                                } else {
                                    s.engines.packages.progress(Agent.AGY)
                                }
                                Text(
                                    text = uiText("CLI durumu: {0}", agyStatusText),
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                            Row(
                                modifier = Modifier.horizontalScroll(rememberScrollState()),
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                            ) {
                                if (!installed && s.nativeArm) {
                                    Button(
                                        enabled = s.idle,
                                        onClick = { installTarget = Agent.AGY },
                                    ) {
                                        Text(uiText("Kur veya devam et"))
                                    }
                                } else if (!state.authenticated) {
                                    Button(
                                        enabled = s.idle && installed && s.nativeArm,
                                        onClick = { viewModel.openGoogleLoginDialog() },
                                    ) {
                                        Text(uiText("Google ile Giriş"))
                                    }
                                } else {
                                    FilledTonalButton(
                                        onClick = {
                                            viewModel.setActiveProvider(ActiveProvider.AGY)
                                            viewModel.selectTab(IdeTab.CHAT)
                                        },
                                    ) {
                                        Text(if (isActiveProvider) uiText("Aktif Sağlayıcı ✓") else uiText("Antigravity ile Sohbet"))
                                    }
                                    OutlinedButton(
                                        onClick = { viewModel.refreshLiveQuota() },
                                        enabled = !state.isRefreshingQuota,
                                    ) {
                                        Text(if (state.isRefreshingQuota) uiText("Yenileniyor…") else uiText("Kotayı Yenile"))
                                    }
                                    TextButton(onClick = { viewModel.logoutGoogle() }) {
                                        Text(uiText("Çıkış"))
                                    }
                                }
                                if (installed && s.nativeArm) {
                                    TextButton(enabled = s.idle, onClick = { installTarget = Agent.AGY }) {
                                        Text(uiText("Doğrula / Onar"))
                                    }
                                }
                            }
                            if (state.authenticated) {
                                com.modelstudio.mobile.ui.settings.AntigravityCreditPreference(state, viewModel::applySettings)
                            }
                        } else {
                            Text(
                                text = if (a == Agent.OPENCODE) {
                                    uiText("OpenCode CLI veya OpenCode API ile sohbet edin. API kullanımı ücretli olabilir.")
                                } else if (a == Agent.CLAUDE) {
                                    uiText("Claude Code CLI (abonelik) veya Anthropic Messages API ile tam sohbet, düşünme ve araç akışı.")
                                } else {
                                    uiText("OpenAI Codex CLI (ChatGPT cihaz kodu) veya OpenAI Responses API ile tam sohbet, reasoning ve araç akışı.")
                                },
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                            if (s.nativeArm) {
                                Text(
                                    text = uiText("CLI durumu: {0}", s.engines.packages.progress(a)),
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                            Row(
                                modifier = Modifier.horizontalScroll(rememberScrollState()),
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                            ) {
                                FilledTonalButton(
                                    onClick = {
                                        viewModel.setActiveProvider(providerEnum)
                                        viewModel.selectTab(IdeTab.CHAT)
                                    },
                                ) {
                                    Text(if (isActiveProvider) uiText("Aktif Sağlayıcı ✓") else uiText("{0} ile Sohbet", a.title))
                                }
                                if (s.nativeArm) {
                                    if (installed) {
                                        Button(
                                            enabled = s.idle,
                                            onClick = {
                                                val cmd = if (a == Agent.CODEX) listOf("login") else listOf("auth", "login")
                                                viewModel.openProviderCliTerminal(a, cmd)
                                            },
                                        ) {
                                            Text(if (a == Agent.OPENCODE) uiText("Oturum aç") else if (a == Agent.CODEX) uiText("ChatGPT Girişi") else uiText("Claude Girişi"))
                                        }
                                        if (a == Agent.CODEX) {
                                            OutlinedButton(
                                                enabled = s.idle,
                                                onClick = { viewModel.openProviderCliTerminal(Agent.CODEX, listOf("login", "--device-auth")) },
                                            ) {
                                                Text(uiText("Cihaz Kodu"))
                                            }
                                        }
                                        OutlinedButton(
                                            enabled = s.idle,
                                            onClick = {
                                                val args = if (a == Agent.OPENCODE) openCodeArgs(p.model,
                                                    state.workspaceContextStore.openCodeMode,null,interactive=true) else emptyList()
                                                viewModel.openProviderCliTerminal(a, args)
                                            },
                                        ) {
                                            Text(uiText("CLI Aç"))
                                        }
                                        if (a == Agent.OPENCODE) {
                                            TextButton(enabled=s.idle,onClick={s.refreshOpenCodeModels()}) { Text(uiText("Modelleri Yenile")) }
                                        } else if (ready) {
                                            val provQuota = state.providerQuotas[providerEnum]
                                            OutlinedButton(
                                                onClick = { viewModel.refreshProviderQuota(providerEnum) },
                                                enabled = provQuota?.refreshing != true,
                                            ) {
                                                Text(s.quota()[a]?.let { uiText("Kota %{0} ↻", it) } ?: uiText("Kotayı Yenile"))
                                            }
                                        }
                                    } else {
                                        Button(enabled = s.idle, onClick = { installTarget = a }) {
                                            Text(uiText("Kur veya devam et"))
                                        }
                                    }
                                }
                            }
                            if (a == Agent.OPENCODE) OpenCodeSelections(s,state,viewModel)
                            if (s.nativeArm && installed) {
                                Row(
                                    modifier = Modifier.horizontalScroll(rememberScrollState()),
                                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                                ) {
                                    val statusCmd = if (a == Agent.OPENCODE) listOf("auth","list") else if (a == Agent.CODEX) listOf("login", "status") else listOf("auth", "status", "--text")
                                    val logoutCmd = if (a == Agent.CODEX) listOf("logout") else listOf("auth", "logout")
                                    TextButton(enabled = s.idle, onClick = { viewModel.openProviderCliTerminal(a, statusCmd) }) {
                                        Text(uiText("Hesap Durumu"))
                                    }
                                    TextButton(enabled = s.idle, onClick = { viewModel.openProviderCliTerminal(a, logoutCmd) }) {
                                        Text(uiText("Çıkış"))
                                    }
                                    TextButton(enabled = s.idle, onClick = { installTarget = a }) {
                                        Text(uiText("Doğrula / Onar"))
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }

    configAgent?.let { agent ->
        UnifiedProviderConfigDialog(viewModel, state, s, agent, onClose = { configAgent = null })
    }

    installTarget?.let { a ->
        AlertDialog(
            onDismissRequest = { installTarget = null },
            title = { Text(uiText("{0} CLI Kurulumu", a.title)) },
            text = {
                when (a) {
                    Agent.AGY -> Text(uiText("Google resmî Antigravity ARM64 paketi indirilir ve SHA-512 ile doğrulanır. En az 600 MB boş alan gerekir."))
                    Agent.OPENCODE -> Text(uiText("OpenCode CLI 1.19.6 ARM64 paketi indirilir ve SHA-512 ile doğrulanır. En az 600 MB boş alan gerekir."))
                    else -> Text(uiText("Ubuntu ARM64 APK içinde gelir. İlk kurulumda yaklaşık 160 MB indirilir (1 GB boş alan önerilir). Arşiv SHA-512 ile doğrulanıp onarım için saklanır."))
                }
            },
            confirmButton = {
                Button(onClick = { installTarget = null; s.install(a) }) { Text(uiText("Devam Et")) }
            },
            dismissButton = {
                TextButton(onClick = { installTarget = null }) { Text(uiText("Vazgeç")) }
            },
        )
    }
}

@Composable
private fun UnifiedTeamTab(
    viewModel: IdeViewModel,
    s: Studio,
    state: IdeUiState,
) {
    val r = s.room
    val editable = s.idle && !s.teamActive
    var note by remember(r.id) { mutableStateOf("") }
    var clearDialog by remember(r.id) { mutableStateOf(false) }
    var priceAgent by remember { mutableStateOf<Agent?>(null) }

    var section by androidx.compose.runtime.saveable.rememberSaveable { mutableIntStateOf(0) }
    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(14.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        item {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(uiText("Ortak Ekip"), style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
                    Text(
                        text = r.project,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                FilledTonalButton(
                    onClick = {
                        viewModel.setActiveProvider(ActiveProvider.TEAM)
                        viewModel.selectTab(IdeTab.CHAT)
                    },
                ) {
                    Text(uiText("Sohbeti aç"))
                }
            }
        }

        item {
            com.modelstudio.mobile.ui.theme.SectionPicker(
                listOf(uiText("Pano"), uiText("Roller"), uiText("Bütçe"), uiText("Notlar")), section,
            ) { section = it }
        }
        if (section == 0) item("board") { TeamBoard(s, state, viewModel::resumeTeam, viewModel::openMediaOrFile) }

        if (section == 1) item("team_1") {
            Card(modifier = Modifier.fillMaxWidth()) {
                Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text(uiText("Ana ajan ve görev dağıtımı"), style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold)
                    Row(
                        modifier = Modifier.horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        (listOf<Agent?>(null) + Agent.entries).forEach { a ->
                            FilterChip(
                                selected = r.leader == a,
                                enabled = editable,
                                onClick = { s.change(r.copy(leader = a)) },
                                label = { Text(a?.title ?: uiText("Otomatik")) },
                            )
                        }
                    }
                    Text(
                        text = if (r.leader == null) {
                            uiText("Ana ajan göreve ve kotaya göre seçilir. Hata durumunda başka bir ajan devralabilir.")
                        } else {
                            uiText("Seçtiğiniz ajan durursa başka bir ana ajan seçerek devam edebilirsiniz.")
                        },
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    ProviderModeRow(viewModel,state,ActiveProvider.TEAM)
                    if (r.team) {
                        when (r.mode) {
                            Delegation.CONTROLLED -> {
                                Text(uiText("Alt görev alabilecek ajanları seçin."), style = MaterialTheme.typography.bodySmall)
                                Agent.entries.forEach { a ->
                                    Row(
                                        modifier = Modifier.fillMaxWidth(),
                                        horizontalArrangement = Arrangement.SpaceBetween,
                                        verticalAlignment = Alignment.CenterVertically,
                                    ) {
                                        Text(a.title, style = MaterialTheme.typography.bodyMedium)
                                        Switch(
                                            checked = a in r.allowed,
                                            enabled = editable,
                                            onCheckedChange = { checked ->
                                                s.change(r.copy(allowed = if (checked) r.allowed + a else r.allowed - a))
                                            },
                                        )
                                    }
                                }
                            }
                            Delegation.AUTO -> Text(uiText("Bağlı tüm ajanlar alt görev ve inceleme alabilir."), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            Delegation.ASK -> Text(uiText("Her alt görev devrinden önce onayınız istenir."), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                    }
                    TeamAvailabilityHint(r, s.available())
                    HorizontalDivider()
                    Text(
                        r.saveHint(),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        }

        if (section == 2) item("team_2") {
            Card(modifier = Modifier.fillMaxWidth()) {
                Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text(uiText("Ekip bütçesi"), style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold)
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(uiText("Ücretli API kullanımına izin ver"), style = MaterialTheme.typography.bodyMedium, modifier = Modifier.weight(1f))
                        Switch(checked = r.paid, enabled = editable, onCheckedChange = { s.change(r.copy(paid = it)) })
                    }
                    val budget = r.budget()
                    OutlinedTextField(
                        value = r.limit,
                        onValueChange = { value ->
                            if (value.length <= 10 && value.all { it.isDigit() || it in ".," }) {
                                s.change(r.copy(limit = value))
                            }
                        },
                        enabled = editable,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                        isError = r.paid && budget == 0L,
                        label = { Text(uiText("Sohbet bütçesi (USD)")) },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth(),
                    )
                    LinearProgressIndicator(
                        progress = { if (budget == 0L) 0f else (r.spent.toFloat() / budget).coerceIn(0f, 1f) },
                        modifier = Modifier.fillMaxWidth(),
                    )
                    Text(
                        text = uiText("Kullanılan veya ayrılan {0} USD · Kalan {1} USD", usd(r.spent), usd((budget - r.spent).coerceAtLeast(0L))),
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.primary,
                    )
                    Text(
                        uiText("Tahmini tutar, girdi ve çıktı için belirlediğiniz fiyatlara dayanır. Abonelikler ve tekli sohbetler bu sınıra dahil değildir."),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    if (r.paid && budget <= r.spent) {
                        Text(
                            if (budget == 0L) uiText("0 ile 100.000 USD arasında pozitif bir bütçe girin. En fazla 6 ondalık basamak kullanın.")
                            else uiText("Bütçe doldu. Yeni ücretli API istekleri duraklatıldı."),
                            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error,
                        )
                    }
                    Agent.entries.forEach { agent ->
                        val profile = s.data.profile(agent)
                        if (profile.enabled && profile.api) {
                            val valid = profile.rate(false) != null && profile.rate(true) != null
                            OutlinedButton(enabled = editable, onClick = { priceAgent = agent }) {
                                Text(
                                    if (valid) uiText("{0} fiyatlarını düzenle", agent.title)
                                    else uiText("{0} ekipte kullanılamıyor · Fiyat gir", agent.title),
                                    color = if (valid) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.error,
                                )
                            }
                        }
                    }
                }
            }
        }

        if (section == 3) item("team_3") {
            Card(modifier = Modifier.fillMaxWidth()) {
                Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text(uiText("Sohbet notları"), style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold)
                    Text(
                        text = uiText("Notlar yalnızca bu sohbetteki ekip görevleriyle paylaşılır. Şifre veya anahtar eklemeyin."),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    OutlinedTextField(
                        value = note,
                        onValueChange = { note = it.take(1200) },
                        label = { Text(uiText("Sohbet kararı veya not")) },
                        modifier = Modifier.fillMaxWidth(),
                    )
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Button(onClick = { s.memory(note); note = "" }, enabled = editable && note.isNotBlank()) {
                            Text(uiText("Not Ekle"))
                        }
                        TextButton(onClick = { clearDialog = true }, enabled = editable) {
                            Text(uiText("Notları Temizle"))
                        }
                    }
                }
            }
        }

        if (section == 3) items(r.chatNotes.asReversed()) { item ->
            Surface(
                shape = RoundedCornerShape(12.dp),
                color = MaterialTheme.colorScheme.surfaceContainer,
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                modifier = Modifier.fillMaxWidth(),
            ) {
                Text(item, style = MaterialTheme.typography.bodySmall, modifier = Modifier.padding(12.dp))
            }
        }
    }

    priceAgent?.let { agent ->
        UnifiedProviderConfigDialog(viewModel, state, s, agent, onClose = { priceAgent = null })
    }
    if (clearDialog) {
        AlertDialog(
            onDismissRequest = { clearDialog = false },
            title = { Text(uiText("Bu sohbetin notları silinsin mi?")) },
            text = { Text(uiText("Sohbet geçmişiniz korunur.")) },
            confirmButton = {
                TextButton(onClick = { s.clearNotes(); clearDialog = false }) { Text(uiText("Sil"), color = MaterialTheme.colorScheme.error) }
            },
            dismissButton = {
                TextButton(onClick = { clearDialog = false }) { Text(uiText("Vazgeç")) }
            },
        )
    }
}

@Composable
internal fun UnifiedProviderConfigDialog(
    viewModel: IdeViewModel,
    state: IdeUiState,
    s: Studio,
    agent: Agent,
    onClose: () -> Unit,
) {
    var p by remember(agent) {
        mutableStateOf(
            s.data.profile(agent).let {
                if (!s.nativeArm && agent == Agent.OPENCODE && !it.api)
                    it.copy(api=true,model="opencode/deepseek-v4.1-flash")
                else if (!s.nativeArm && agent != Agent.AGY) it.copy(api = true) else it
            }
        )
    }
    var secret by remember(agent) { mutableStateOf("") }
    val invalidInput = p.enabled && p.api && p.rate(false) == null
    val invalidOutput = p.enabled && p.api && p.rate(true) == null
    fun selectModel(model: String) {
        if (model.trim() != p.model.trim()) {
            p = p.copy(model = model, inputRate = "", outputRate = "")
        } else {
            p = p.copy(model = model)
        }
    }

    AlertDialog(
        onDismissRequest = onClose,
        properties = DialogProperties(usePlatformDefaultWidth = false),
        modifier = Modifier.padding(horizontal = 24.dp).widthIn(max = 520.dp),
        title = { Text(uiText("{0} Bağlantı Ayarları", agent.title)) },
        text = {
            Column(
                modifier = Modifier.heightIn(max = 460.dp).verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(uiText("Ortak Ekipte Etkin"), style = MaterialTheme.typography.bodyMedium)
                    Switch(checked = p.enabled, onCheckedChange = { p = p.copy(enabled = it) })
                }
                if (agent != Agent.AGY && s.nativeArm) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            if (agent == Agent.OPENCODE) uiText("OpenCode API kullan") else if (agent == Agent.CODEX) uiText("ChatGPT CLI yerine API kullan") else uiText("Claude CLI yerine API kullan"),
                            style = MaterialTheme.typography.bodyMedium,
                            modifier = Modifier.weight(1f),
                        )
                        Switch(
                            checked = p.api,
                            onCheckedChange = { nextApi ->
                                val fallbackModel = if (agent == Agent.OPENCODE) {
                                    if (nextApi) "opencode/deepseek-v4.1-flash" else OPEN_CODE_DEFAULT
                                } else if (nextApi && p.model.isBlank()) {
                                    when (agent) {
                                        Agent.CODEX -> state.codexModels.firstOrNull()?.id.orEmpty()
                                        Agent.CLAUDE -> state.claudeModels.firstOrNull { it.id.startsWith("claude-") }?.id
                                            ?: LiveModelParsers.FALLBACK_CLAUDE_API_MODELS.first().id
                                        Agent.AGY, Agent.OPENCODE -> p.model
                                    }
                                } else p.model
                                selectModel(fallbackModel)
                                p = p.copy(api = nextApi)
                            },
                        )
                    }
                }
                if (agent == Agent.AGY && state.quota.models.isNotEmpty()) {
                    Row(
                        modifier = Modifier.horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        state.quota.models.forEach { m ->
                            FilterChip(
                                selected = p.model == m.id,
                                onClick = { selectModel(m.id) },
                                label = { Text(m.label.ifBlank { m.id }) },
                            )
                        }
                    }
                } else if (agent == Agent.CODEX) {
                    Row(
                        modifier = Modifier.horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        state.codexModels.forEach { m ->
                            FilterChip(selected = p.model == m.id, onClick = { selectModel(m.id) }, label = { Text(m.label.ifBlank { m.id }) })
                        }
                    }
                } else if (agent == Agent.CLAUDE) {
                    val claudeChoices = if (p.api) {
                        state.claudeModels.filter { it.id.startsWith("claude-") }.ifEmpty { LiveModelParsers.FALLBACK_CLAUDE_API_MODELS }
                    } else {
                        state.claudeModels
                    }
                    Row(
                        modifier = Modifier.horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        claudeChoices.forEach { m ->
                            FilterChip(selected = p.model == m.id, onClick = { selectModel(m.id) }, label = { Text(m.label.ifBlank { m.id }) })
                        }
                    }
                }
                if (agent == Agent.OPENCODE) {
                    Row(Modifier.horizontalScroll(rememberScrollState()),horizontalArrangement=Arrangement.spacedBy(6.dp)) {
                        s.openCodeChoices(p.api).forEach { id ->
                            FilterChip(selected=p.model==id,onClick={selectModel(id)},label={Text(id)})
                        }
                    }
                }
                OutlinedTextField(
                    value = p.model,
                    onValueChange = { if (it.length < 100) selectModel(it) },
                    singleLine = true,
                    label = { Text(if (p.api) uiText("API model kimliği") else uiText("Model (isteğe bağlı)")) },
                    modifier = Modifier.fillMaxWidth(),
                )
                if (p.api) {
                    val has = s.engines.keys.has(agent)
                    OutlinedTextField(
                        value = secret,
                        onValueChange = { secret = it.replace("\n", "").replace("\r", "") },
                        singleLine = true,
                        visualTransformation = PasswordVisualTransformation(),
                        label = { Text(if (has) uiText("Yeni API anahtarı (isteğe bağlı)") else uiText("API anahtarı")) },
                        modifier = Modifier.fillMaxWidth(),
                    )
                    Text(
                        text = uiText("Anahtar Android Keystore ile şifrelenir. Ortak Ekip için seçilen modelin her iki fiyatını da girin. Tekli sohbetlerde fiyatlar isteğe bağlıdır."),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    OutlinedTextField(
                        value = p.inputRate,
                        onValueChange = { p = p.copy(inputRate = it.take(12)) },
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                        isError = invalidInput,
                        label = { Text(uiText("Girdi (USD / 1 milyon token)")) },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth(),
                    )
                    OutlinedTextField(
                        value = p.outputRate,
                        onValueChange = { p = p.copy(outputRate = it.take(12)) },
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                        isError = invalidOutput,
                        label = { Text(uiText("Çıktı (USD / 1 milyon token)")) },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth(),
                    )
                    if (invalidInput || invalidOutput) {
                        Text(uiText("Fiyatlar sıfırdan büyük olmalı. En fazla 8 ondalık basamak kullanın."),
                            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
                    }
                    if (has) {
                        TextButton(onClick = { s.forget(agent); onClose() }) {
                            Text(uiText("Kayıtlı anahtarı kaldır"), color = MaterialTheme.colorScheme.error)
                        }
                    }
                }
            }
        },
        confirmButton = {
            val cleanSecret = secret.trim()
            val hasApiKey = cleanSecret.isNotBlank() || s.engines.keys.has(agent)
            val validConnection = agent != Agent.OPENCODE || (validOpenCodeModel(p.model.trim()) &&
                (!p.api || openCodeCatalog[p.model.trim()]?.api == true))
            val canSave = validConnection && !invalidInput && !invalidOutput && (!p.api || (p.model.isNotBlank() && (!p.enabled || hasApiKey))) &&
                (p.model.isBlank() || p.model.matches(Regex("[A-Za-z0-9_][A-Za-z0-9_:./-]*")))
            Button(
                enabled = canSave,
                onClick = {
                    val previous = s.data.profile(agent)
                    s.profile(agent, p, cleanSecret)
                    if (agent == Agent.OPENCODE && previous.model != p.model) viewModel.setOpenCodeConfig(effort="")
                    secret = ""
                    viewModel.refreshProviderModels(forceProbe = true)
                    onClose()
                },
            ) {
                Text(uiText("Kaydet"))
            }
        },
        dismissButton = {
            TextButton(onClick = onClose) { Text(uiText("Kapat")) }
        },
    )
}

@Composable
internal fun UnifiedCliTerminalOverlay(s: Studio, openAuthUrl: (String) -> Unit) {
    val context = LocalContext.current
    val scroll = rememberScrollState()
    val value = s.console.orEmpty()
    val ptySession = s.terminalSession
    var command by remember { mutableStateOf("") }
    var copiedNotice by remember { mutableStateOf("") }
    BackHandler { s.closeTerminal() }
    LaunchedEffect(value) { if (ptySession == null) scroll.scrollTo(scroll.maxValue) }

    val authUrl = s.detectedAuthUrl
    val authCode = s.detectedAuthCode

    fun sendLine(text: String) {
        s.terminalInput(text + if (ptySession != null) "\r" else "\n")
    }

    fun copyToClipboard(label: String, text: String) {
        runCatching {
            val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
            cm?.setPrimaryClip(ClipData.newPlainText(label, text))
            copiedNotice = uiText("{0} kopyalandı ✓", label)
        }
    }

    fun pasteAndSendCode() {
        runCatching {
            val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
            val clipText = cm?.primaryClip?.getItemAt(0)?.coerceToText(context)?.toString()?.trim().orEmpty()
            if (clipText.isNotBlank()) {
                sendLine(clipText)
                copiedNotice = uiText("Panodaki kod gönderildi ✓")
            } else {
                copiedNotice = uiText("Panoda metin bulunamadı")
            }
        }
    }

    Surface(
        color = MaterialTheme.colorScheme.background,
        modifier = Modifier
            .fillMaxSize()
            .statusBarsPadding()
            .navigationBarsPadding()
            .imePadding(),
    ) {
        Column(modifier = Modifier.fillMaxSize()) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(MaterialTheme.colorScheme.surfaceContainer)
                    .padding(horizontal = 14.dp, vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Icon(IdeIcons.Terminal, contentDescription = null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(18.dp))
                Spacer(Modifier.width(8.dp))
                Text(
                    text = s.busy.ifBlank { uiText("Etkileşimli CLI") },
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.Bold,
                    modifier = Modifier.weight(1f),
                )
                TextButton(onClick = s::closeTerminal) { Text(uiText("Oturumu Kapat")) }
            }
            HorizontalDivider()
            if (authUrl.isNotBlank() || authCode.isNotBlank()) {
                Surface(
                    color = MaterialTheme.colorScheme.primaryContainer,
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Column(
                        modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Text(
                            text = uiText("Hızlı Giriş Yardımı"),
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.Bold,
                            color = MaterialTheme.colorScheme.onPrimaryContainer,
                        )
                        if (authCode.isNotBlank()) {
                            Text(
                                text = uiText("Cihaz Kodu: {0}", authCode),
                                style = MaterialTheme.typography.titleMedium,
                                fontFamily = FontFamily.Monospace,
                                fontWeight = FontWeight.Bold,
                                color = MaterialTheme.colorScheme.onPrimaryContainer,
                            )
                        }
                        if (authUrl.isNotBlank()) {
                            Text(
                                text = authUrl,
                                style = MaterialTheme.typography.labelSmall,
                                fontFamily = FontFamily.Monospace,
                                maxLines = 2,
                                overflow = TextOverflow.Ellipsis,
                                color = MaterialTheme.colorScheme.onPrimaryContainer.copy(alpha = 0.85f),
                            )
                        }
                        Row(
                            modifier = Modifier.horizontalScroll(rememberScrollState()),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            if (authUrl.isNotBlank()) {
                                Button(onClick = { openAuthUrl(authUrl) }) {
                                    Text(uiText("Tarayıcıda Aç"))
                                }
                                OutlinedButton(onClick = { copyToClipboard(uiText("Giriş bağlantısı"), authUrl) }) {
                                    Text(uiText("Bağlantıyı Kopyala"))
                                }
                            }
                            if (authCode.isNotBlank()) {
                                FilledTonalButton(onClick = { copyToClipboard(uiText("Cihaz kodu"), authCode) }) {
                                    Text(uiText("Kodu Kopyala"))
                                }
                            }
                            if (!s.idle) {
                                FilledTonalButton(onClick = { pasteAndSendCode() }) {
                                    Text(uiText("Panodan Kodu Gönder"))
                                }
                            }
                        }
                        if (copiedNotice.isNotBlank()) {
                            Text(
                                text = copiedNotice,
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onPrimaryContainer,
                            )
                        }
                    }
                }
                HorizontalDivider()
            }
            if (ptySession != null) {
                key(ptySession) {
                    AndroidView(
                        factory = { ctx -> NativeTerminalView(ctx, ptySession) },
                        modifier = Modifier
                            .weight(1f)
                            .fillMaxWidth(),
                        update = { it.contentDescription = uiText("Yerel terminal") },
                    )
                }
            } else {
                Box(
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxWidth()
                        .verticalScroll(scroll)
                        .padding(12.dp),
                ) {
                    SelectionContainer {
                        Text(
                            text = value.ifBlank { uiText("Başlatılıyor…") },
                            fontSize = 12.sp,
                            lineHeight = 17.sp,
                            fontFamily = FontFamily.Monospace,
                            color = MaterialTheme.colorScheme.onBackground,
                        )
                    }
                }
            }
            if (!s.idle) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState())
                        .padding(horizontal = 10.dp, vertical = 4.dp),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    val enterKey = if (ptySession != null) "\r" else "\n"
                    listOf(
                        "↑" to "\u001b[A",
                        "↓" to "\u001b[B",
                        "←" to "\u001b[D",
                        "→" to "\u001b[C",
                        "Enter" to enterKey,
                        "Esc" to "\u001b",
                        "Tab" to "\t",
                        "Ctrl+C" to "\u0003",
                    ).forEach { (k, seq) ->
                        OutlinedButton(
                            onClick = {
                                val mapped = if (ptySession?.terminal?.applicationCursor == true) {
                                    seq.replace("\u001b[", "\u001bO")
                                } else seq
                                s.terminalInput(mapped)
                            },
                            contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp),
                        ) {
                            Text(k, style = MaterialTheme.typography.labelSmall)
                        }
                    }
                    FilledTonalButton(
                        onClick = { pasteAndSendCode() },
                        contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp),
                    ) {
                        Text(uiText("Yapıştır & Gönder"), style = MaterialTheme.typography.labelSmall)
                    }
                }
                Row(
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 10.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    OutlinedTextField(
                        value = command,
                        onValueChange = { command = it },
                        singleLine = true,
                        label = { Text(uiText("CLI girdisi veya onay kodu")) },
                        modifier = Modifier.weight(1f),
                    )
                    Button(
                        onClick = {
                            sendLine(command)
                            command = ""
                        },
                    ) {
                        Text(uiText("Gönder"))
                    }
                }
            }
        }
    }
}

@Composable
internal fun UnifiedProposalEditorDialog(
    s: Studio,
    edit: Edit,
    onClose: () -> Unit,
) {
    var body by remember(edit) { mutableStateOf(edit.after) }
    val reviewed = reviewedFiles(s, listOf(edit))
    val checked = reviewed?.getOrNull()?.singleOrNull()
    AlertDialog(
        onDismissRequest = onClose,
        title = { Text("${edit.by} • ${edit.path}") },
        text = {
            Column(
                modifier = Modifier.verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                SaveFeedback(s, reviewed?.exceptionOrNull(), checked != null && checked != edit)
                Text(uiText("Önceki içerik:"), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                Surface(
                    shape = RoundedCornerShape(10.dp),
                    color = MaterialTheme.colorScheme.surfaceContainerLow,
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    SelectionContainer {
                        Text(
                            text = if (checked == null) "…" else checked.before ?: uiText("(Yeni dosya)"),
                            fontFamily = FontFamily.Monospace,
                            fontSize = 11.sp,
                            modifier = Modifier.padding(8.dp),
                        )
                    }
                }
                OutlinedTextField(
                    value = body,
                    enabled = s.idle,
                    onValueChange = { body = it },
                    minLines = 6,
                    maxLines = 16,
                    textStyle = MaterialTheme.typography.bodySmall.copy(fontFamily = FontFamily.Monospace),
                    label = { Text(uiText("Önerilen içerik")) },
                    modifier = Modifier.fillMaxWidth(),
                )
            }
        },
        confirmButton = {
            Button(enabled = checked != null && s.idle && !s.teamActive && !s.hasWork(), onClick = {
                checked?.let { s.applyReviewed(listOf(edit), listOf(it.copy(after = body)), onClose) }
            }) {
                Text(uiText("Kaydet"))
            }
        },
        dismissButton = {
            Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                TextButton(enabled = s.idle && !s.teamActive, onClick = { s.reject(edit); onClose() }) {
                    Text(uiText("Reddet"), color = MaterialTheme.colorScheme.error)
                }
                TextButton(onClick = onClose) { Text(uiText("Kapat")) }
            }
        },
    )
}
