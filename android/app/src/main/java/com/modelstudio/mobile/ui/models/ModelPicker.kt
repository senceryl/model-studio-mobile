package com.modelstudio.mobile.ui.models

import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.modelstudio.mobile.data.ActiveProvider
import com.modelstudio.mobile.data.ProviderModelGroup
import com.modelstudio.mobile.data.ProviderModelVariant
import com.modelstudio.mobile.runtime.CloudCodeQuotaClient
import com.modelstudio.mobile.studio.*
import com.modelstudio.mobile.ui.quota.ProviderGroupedModelCard
import com.modelstudio.mobile.ui.studio.UnifiedProviderConfigDialog
import com.modelstudio.mobile.ui.studio.UnifiedProviderQuickSection
import com.modelstudio.mobile.ui.theme.IdeIcons
import com.modelstudio.mobile.ui.theme.IdeSemanticColors
import com.modelstudio.mobile.uiText
import com.modelstudio.mobile.viewmodel.IdeTab
import com.modelstudio.mobile.viewmodel.IdeUiState
import com.modelstudio.mobile.viewmodel.IdeViewModel

@Composable
internal fun ModelPicker(viewModel: IdeViewModel, state: IdeUiState, onClose: () -> Unit) {
    val s = viewModel.studio
    val revision = s.revision
    var selectedTab by remember(state.activeProvider) { mutableStateOf(state.activeProvider) }
    var query by remember { mutableStateOf("") }
    var expandedSearchCard by remember { mutableStateOf<String?>(null) }
    var configAgent by remember { mutableStateOf<Agent?>(null) }

    val selectAndClose: (ProviderModelVariant) -> Unit = { variant ->
        viewModel.selectProviderModelVariant(variant)
        if (state.activeProvider != variant.provider) {
            viewModel.setActiveProvider(variant.provider)
        }
        onClose()
    }

    LaunchedEffect(selectedTab, state.authenticated, query.isNotBlank()) {
        if (selectedTab == ActiveProvider.AGY || query.isNotBlank()) viewModel.loadAgyPicker()
    }
    val allGroups = remember(
        state.quota.models,
        state.codexModels,
        state.claudeModels,
        state.providerQuotas,
        revision,
    ) {
        val ocProf = s.data.profile(Agent.OPENCODE)
        val agy = CloudCodeQuotaClient.groupAntigravityProviderModels(state.quota.models)
        val codex = LiveModelParsers.buildProviderModelGroups(
            ActiveProvider.CODEX,
            state.codexModels,
            state.providerQuotas[ActiveProvider.CODEX]?.groups.orEmpty(),
        )
        val claude = LiveModelParsers.buildProviderModelGroups(
            ActiveProvider.CLAUDE,
            state.claudeModels,
            state.providerQuotas[ActiveProvider.CLAUDE]?.groups.orEmpty(),
        )
        val openCode = buildOpenCodeModelGroups(s.openCodeChoices(ocProf.api), ocProf.api)
        agy + codex + claude + openCode
    }
    val searchedGroups = remember(allGroups, query) {
        if (query.isBlank()) emptyMap() else filterGroupedModels(allGroups, query)
    }

    LazyColumn(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(max = 620.dp)
            .testTag("model-picker-sheet"),
        contentPadding = PaddingValues(horizontal = 16.dp, vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        item(key = "picker_header") {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = selectedTab.title,
                        modifier = Modifier.weight(1f),
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Bold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    IconButton(
                        onClick = {
                            if (selectedTab == ActiveProvider.AGY) viewModel.loadAgyPicker(force = true)
                            viewModel.refreshProviderModels(forceProbe = true)
                            viewModel.refreshAllProviderQuotas()
                        },
                        enabled = !state.isRefreshingProviderModels && !state.isRefreshingQuota,
                    ) {
                        Icon(Icons.Default.Refresh, uiText("Yenile"))
                    }
                    IconButton(onClick = { onClose(); viewModel.selectTab(IdeTab.QUOTA) }) {
                        Icon(IdeIcons.Hub, uiText("Tüm Ajanlar"))
                    }
                }

                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    ActiveProvider.entries.forEach { provider ->
                        val ready = remember(revision, provider, state.authenticated) {
                            viewModel.isProviderReady(provider)
                        }
                        FilterChip(
                            selected = selectedTab == provider,
                            onClick = {
                                selectedTab = provider
                                query = ""
                            },
                            modifier = Modifier.testTag("model-picker-provider-${provider.id}"),
                            leadingIcon = {
                                Box(
                                    modifier = Modifier
                                        .size(8.dp)
                                        .clip(CircleShape)
                                        .background(
                                            if (ready) IdeSemanticColors.QuotaHigh
                                            else MaterialTheme.colorScheme.outline,
                                        ),
                                )
                            },
                            label = { Text(provider.title, maxLines = 1) },
                        )
                    }
                }

                OutlinedTextField(
                    value = query,
                    onValueChange = { query = it },
                    singleLine = true,
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("model-picker-search"),
                    shape = RoundedCornerShape(16.dp),
                    leadingIcon = { Icon(Icons.Default.Search, null) },
                    trailingIcon = {
                        if (query.isNotEmpty()) {
                            IconButton(onClick = { query = "" }) {
                                Icon(Icons.Default.Close, uiText("Kapat"))
                            }
                        }
                    },
                    placeholder = { Text(uiText("Model veya sağlayıcı ara")) },
                )
            }
        }

        if (state.loadingAgyModels && selectedTab == ActiveProvider.AGY) {
            item(key = "agy_loading") { LinearProgressIndicator(Modifier.fillMaxWidth()) }
        } else if (query.isBlank()) {
            item(key = "organized_provider_${selectedTab.name}") {
                UnifiedProviderQuickSection(
                    viewModel = viewModel,
                    state = state,
                    selectedTab = selectedTab,
                    onClose = onClose,
                    onSelectVariant = selectAndClose,
                    onOpenConfig = { configAgent = it },
                    onActivateTeam = {
                        viewModel.setActiveProvider(ActiveProvider.TEAM)
                        onClose()
                    },
                )
            }
        } else if (searchedGroups.isEmpty()) {
            item(key = "picker_empty") {
                Text(uiText("Sonuç bulunamadı"), Modifier.padding(16.dp))
            }
        } else {
            for ((provider, groups) in searchedGroups) {
                item(key = "search_hdr_${provider.name}") {
                    Text(
                        text = provider.title,
                        modifier = Modifier.padding(top = 6.dp, bottom = 2.dp),
                        style = MaterialTheme.typography.labelLarge,
                        fontWeight = FontWeight.Bold,
                        color = MaterialTheme.colorScheme.primary,
                    )
                }
                items(groups, key = { "search_${provider.name}:${it.baseName}:${it.primaryVariant.modelId}" }) { group ->
                    val cardKey = "${provider.name}:${group.baseName}:${group.primaryVariant.modelId}"
                    val selectedId = when (provider) {
                        ActiveProvider.AGY -> if (state.activeProvider == ActiveProvider.AGY) state.selectedModelId else ""
                        ActiveProvider.CODEX -> if (state.activeProvider == ActiveProvider.CODEX) s.data.profile(Agent.CODEX).model else ""
                        ActiveProvider.CLAUDE -> if (state.activeProvider == ActiveProvider.CLAUDE) s.data.profile(Agent.CLAUDE).model else ""
                        ActiveProvider.OPENCODE -> if (state.activeProvider == ActiveProvider.OPENCODE) s.data.profile(Agent.OPENCODE).model else ""
                        ActiveProvider.TEAM -> ""
                    }
                    val selectedLabel = if (provider == ActiveProvider.AGY && state.activeProvider == ActiveProvider.AGY) {
                        state.selectedModelLabel
                    } else ""
                    val selectedEffort = when (provider) {
                        ActiveProvider.CODEX -> state.codexReasoningEffort
                        ActiveProvider.CLAUDE -> state.claudeReasoningEffort
                        ActiveProvider.OPENCODE -> state.workspaceContextStore.openCodeEffort
                        else -> ""
                    }
                    val isCurModel = state.activeProvider == provider && group.variants.any {
                        (selectedId.isNotBlank() && it.modelId.equals(selectedId, ignoreCase = true)) ||
                            (selectedLabel.isNotBlank() && it.model.label.equals(selectedLabel, ignoreCase = true))
                    }
                    ProviderGroupedModelCard(
                        group = group,
                        selectedModelId = selectedId,
                        selectedModelLabel = selectedLabel,
                        selectedEffort = selectedEffort,
                        defaultProvider = state.defaultProvider,
                        defaultModelId = state.defaultModelId,
                        defaultEffort = state.defaultEffort,
                        expanded = expandedSearchCard == cardKey,
                        onHeaderClick = {
                            if (group.variants.size <= 1) {
                                if (!isCurModel) selectAndClose(group.primaryVariant)
                                else expandedSearchCard = if (expandedSearchCard == cardKey) null else cardKey
                            } else {
                                expandedSearchCard = if (expandedSearchCard == cardKey) null else cardKey
                            }
                        },
                        onSelectVariant = selectAndClose,
                        onSetDefault = { v -> viewModel.setDefaultProviderVariant(v) },
                    )
                }
            }
        }

        item(key = "picker_bottom_spacer") { Spacer(Modifier.height(16.dp)) }
    }

    configAgent?.let { agent ->
        UnifiedProviderConfigDialog(viewModel, state, s, agent, onClose = { configAgent = null })
    }
}

internal fun filterGroupedModels(
    groups: List<ProviderModelGroup>,
    query: String,
): Map<ActiveProvider, List<ProviderModelGroup>> {
    val terms = query.trim().split(Regex("[ /._-]+")).filter(String::isNotBlank)
    if (terms.isEmpty()) return groups.groupBy { it.provider }
    return groups
        .filter { group ->
            terms.all { term ->
                group.provider.title.contains(term, ignoreCase = true) ||
                    group.baseName.contains(term, ignoreCase = true) ||
                    group.family.contains(term, ignoreCase = true) ||
                    group.variants.any { v ->
                        v.modelId.contains(term, ignoreCase = true) ||
                            v.tierLabel.contains(term, ignoreCase = true) ||
                            v.model.label.contains(term, ignoreCase = true)
                    }
            }
        }
        .groupBy { it.provider }
}

internal fun pickerGroups(catalog: List<ModelChoice>, filter: ActiveProvider?, query: String): Map<Agent, List<ModelChoice>> {
    val terms = query.trim().split(Regex("[ /._-]+")).filter(String::isNotBlank)
    return catalog.asSequence()
        .filter { filter == null || filter.name == it.agent.name }
        .filter { model -> terms.isEmpty() || terms.all { term ->
            model.agent.title.contains(term, true) || model.label.contains(term, true) || model.id.contains(term, true)
        } }
        .distinctBy { it.agent to it.id }
        .groupBy { it.agent }
}
