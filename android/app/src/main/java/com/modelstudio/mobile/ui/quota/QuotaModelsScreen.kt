package com.modelstudio.mobile.ui.quota

import com.modelstudio.mobile.uiText

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.modelstudio.mobile.data.ActiveProvider
import com.modelstudio.mobile.data.BankedQuotaResetItem
import com.modelstudio.mobile.data.ModelFamilyGroup
import com.modelstudio.mobile.data.ModelQuotaItem
import com.modelstudio.mobile.data.ProviderModelGroup
import com.modelstudio.mobile.data.ProviderModelVariant
import com.modelstudio.mobile.data.ProviderQuotaState
import com.modelstudio.mobile.data.QuotaBucket
import com.modelstudio.mobile.data.QuotaGroupSummary
import com.modelstudio.mobile.runtime.CloudCodeQuotaClient
import com.modelstudio.mobile.studio.LiveModelParsers
import com.modelstudio.mobile.ui.theme.IdeIcons
import com.modelstudio.mobile.ui.theme.IdeSemanticColors
import com.modelstudio.mobile.viewmodel.IdeUiState
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale
import kotlin.math.roundToInt

@Composable
fun QuotaModelsScreen(
    state: IdeUiState,
    openCodeGroups: List<ProviderModelGroup> = emptyList(),
    openCodeSelectedModelId: String = "",
    openCodeConnected: Boolean = false,
    openCodeIsApi: Boolean = false,
    codexSelectedModelId: String = "",
    claudeSelectedModelId: String = "",
    onSelectVariant: (ProviderModelVariant) -> Unit,
    onSetDefaultVariant: (ProviderModelVariant) -> Unit = {},
    onRefreshProvider: (ActiveProvider) -> Unit = {},
    onRefreshAll: () -> Unit,
    onClaimBankedReset: (String) -> Unit = {},
    onOpenConnections: () -> Unit = {},
) {
    var providerFilter by remember { mutableStateOf<ActiveProvider?>(null) } // null = all 3
    var agySubFilter by remember { mutableStateOf("all") } // "all", "gemini", "third_party"
    var expandedCardKey by remember { mutableStateOf<String?>(null) }

    val agyQuota = state.providerQuotas[ActiveProvider.AGY] ?: ProviderQuotaState(
        provider = ActiveProvider.AGY,
        connected = state.authenticated,
        connectionLabel = if (state.authenticated) "Google Antigravity (ACP)" else uiText("Google hesabı bağlı değil"),
        account = state.quota.user.email.ifBlank { state.quota.user.name },
        plan = state.quota.user.planName,
        groups = state.quota.groups,
        models = state.quota.models,
        updatedAtMs = state.quota.lastUpdatedMs,
        refreshing = state.isRefreshingQuota,
    )
    val codexQuota = state.providerQuotas[ActiveProvider.CODEX] ?: ProviderQuotaState(
        provider = ActiveProvider.CODEX,
        connected = false,
        connectionLabel = uiText("Codex durumu kontrol ediliyor"),
    )
    val claudeQuota = state.providerQuotas[ActiveProvider.CLAUDE] ?: ProviderQuotaState(
        provider = ActiveProvider.CLAUDE,
        connected = false,
        connectionLabel = uiText("Claude durumu kontrol ediliyor"),
    )

    val agyFilteredModels = remember(state.quota.models, agySubFilter) {
        when (agySubFilter) {
            "gemini" -> state.quota.models.filter {
                it.family == "gemini" || !CloudCodeQuotaClient.isThirdPartyModel(it.label, it.id)
            }
            "third_party" -> state.quota.models.filter {
                it.family == "third_party" || CloudCodeQuotaClient.isThirdPartyModel(it.label, it.id)
            }
            else -> state.quota.models
        }
    }
    val agyModelGroups = remember(agyFilteredModels) {
        CloudCodeQuotaClient.groupAntigravityProviderModels(agyFilteredModels)
    }
    val codexModelGroups = remember(state.codexModels, codexQuota.groups) {
        LiveModelParsers.buildProviderModelGroups(ActiveProvider.CODEX, state.codexModels, codexQuota.groups)
    }
    val claudeModelGroups = remember(state.claudeModels, claudeQuota.groups) {
        LiveModelParsers.buildProviderModelGroups(ActiveProvider.CLAUDE, state.claudeModels, claudeQuota.groups)
    }

    val showAgy = providerFilter == null || providerFilter == ActiveProvider.AGY
    val showCodex = providerFilter == null || providerFilter == ActiveProvider.CODEX
    val showClaude = providerFilter == null || providerFilter == ActiveProvider.CLAUDE
    val showOpenCode = providerFilter == null || providerFilter == ActiveProvider.OPENCODE
    val openCodeQuota = state.providerQuotas[ActiveProvider.OPENCODE] ?: ProviderQuotaState(
        provider = ActiveProvider.OPENCODE,
        connected = openCodeConnected,
        connectionLabel = if (openCodeConnected) {
            if (openCodeIsApi) "OpenCode API" else "OpenCode CLI"
        } else {
            uiText("Bağlantı / giriş bekleniyor")
        },
        plan = if (openCodeConnected) (if (openCodeIsApi) "API" else "CLI") else "",
    )

    val anyRefreshing = state.isRefreshingQuota ||
        state.isRefreshingProviderModels ||
        agyQuota.refreshing ||
        codexQuota.refreshing ||
        claudeQuota.refreshing

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        // 0. Top Provider Filter Bar & Global Refresh
        item(key = "provider_filter_bar") {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = uiText("Limitler & Modeller"),
                            style = MaterialTheme.typography.titleLarge,
                            fontWeight = FontWeight.Bold,
                        )
                        Text(
                            text = uiText("Sağlayıcı kotaları, modelleri ve efor seviyeleri"),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    FilledTonalButton(
                        onClick = onRefreshAll,
                        enabled = !anyRefreshing,
                    ) {
                        if (anyRefreshing) {
                            CircularProgressIndicator(modifier = Modifier.size(15.dp), strokeWidth = 2.dp)
                            Spacer(Modifier.width(6.dp))
                        } else {
                            Icon(Icons.Default.Refresh, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(Modifier.width(4.dp))
                        }
                        Text(uiText("Yenile"))
                    }
                }
                Row(
                    modifier = Modifier.horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    FilterChip(
                        selected = providerFilter == null,
                        onClick = { providerFilter = null },
                        label = { Text(uiText("Tümü")) },
                    )
                    listOf(
                        ActiveProvider.AGY to "Antigravity",
                        ActiveProvider.CODEX to "Codex",
                        ActiveProvider.CLAUDE to "Claude",
                        ActiveProvider.OPENCODE to "OpenCode",
                    ).forEach { (prov, lbl) ->
                        val q = when (prov) {
                            ActiveProvider.AGY -> agyQuota
                            ActiveProvider.CODEX -> codexQuota
                            ActiveProvider.CLAUDE -> claudeQuota
                            ActiveProvider.OPENCODE -> openCodeQuota
                            ActiveProvider.TEAM -> null
                        }
                        FilterChip(
                            selected = providerFilter == prov,
                            onClick = { providerFilter = prov },
                            leadingIcon = {
                                Box(
                                    modifier = Modifier
                                        .size(7.dp)
                                        .clip(CircleShape)
                                        .background(
                                            if (q?.connected == true) IdeSemanticColors.QuotaHigh
                                            else MaterialTheme.colorScheme.outline
                                        ),
                                )
                            },
                            label = { Text(lbl) },
                        )
                    }
                }
            }
        }

        // ==================== SECTION 1: ANTIGRAVITY (GOOGLE) ====================
        if (showAgy) {
            item(key = "sec_agy_header") {
                ProviderSectionBanner(
                    title = "Antigravity",
                    subtitle = uiText("Google hesabı üzerinden sunulan tüm kotalar (Gemini + Google Claude & GPT)"),
                    quotaState = agyQuota,
                    creditsAmount = state.quota.credits.googleOneAiCredits,
                    isActiveProvider = state.activeProvider == ActiveProvider.AGY,
                    onRefresh = { onRefreshProvider(ActiveProvider.AGY) },
                    onConnectClick = onOpenConnections,
                )
            }

            if (agyQuota.connected) {
                if (agyQuota.groups.isEmpty()) {
                    item(key = "sec_agy_limits_empty") {
                        EmptyQuotaCard(
                            providerTitle = "Antigravity",
                            isRefreshing = agyQuota.refreshing || state.isRefreshingQuota,
                            message = uiText("Google kotaları henüz yüklenmedi. Yenile'ye dokunun."),
                            onRefresh = { onRefreshProvider(ActiveProvider.AGY) },
                        )
                    }
                } else {
                    items(agyQuota.groups, key = { "agy_grp_${it.displayName}" }) { group ->
                        QuotaGroupCard(
                            group = group,
                            provider = ActiveProvider.AGY,
                        )
                    }
                }

                if (state.quota.bankedResets.isNotEmpty()) {
                    item(key = "sec_agy_banked_resets") {
                        BankedResetsCard(
                            resets = state.quota.bankedResets,
                            isBusy = state.isRefreshingQuota,
                            onClaim = onClaimBankedReset,
                        )
                    }
                }

                if (state.quota.rawSummaryDebug.isNotBlank()) {
                    item(key = "sec_agy_raw_summary") {
                        RawQuotaSummaryDisclosure(rawSummaryDebug = state.quota.rawSummaryDebug)
                    }
                }
            }

            if (agyModelGroups.isNotEmpty() || agyQuota.connected) {
                item(key = "sec_agy_models_hdr") {
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text(
                            text = uiText("Antigravity Modelleri ({0})", agyModelGroups.size),
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.Bold,
                        )
                        Row(
                            modifier = Modifier.horizontalScroll(rememberScrollState()),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            listOf(
                                "all" to uiText("Tümü"),
                                "gemini" to "Gemini",
                                "third_party" to uiText("Claude & GPT (Google)"),
                            ).forEach { (id, label) ->
                                FilterChip(
                                    selected = agySubFilter == id,
                                    onClick = { agySubFilter = id },
                                    label = { Text(label) },
                                )
                            }
                        }
                    }
                }
                items(agyModelGroups, key = { "agy_fam_${it.baseName}" }) { group ->
                    val cardKey = "agy_${group.baseName}"
                    ProviderGroupedModelCard(
                        group = group,
                        selectedModelId = state.selectedModelId,
                        selectedModelLabel = state.selectedModelLabel,
                        selectedEffort = "",
                        defaultProvider = state.defaultProvider,
                        defaultModelId = state.defaultModelId,
                        defaultEffort = state.defaultEffort,
                        expanded = expandedCardKey == cardKey,
                        onHeaderClick = {
                            if (group.variants.size <= 1) {
                                onSelectVariant(group.primaryVariant)
                            } else {
                                expandedCardKey = if (expandedCardKey == cardKey) null else cardKey
                            }
                        },
                        onSelectVariant = onSelectVariant,
                        onSetDefault = onSetDefaultVariant,
                    )
                }
            }
        }

        // ==================== SECTION 2: CODEX (OPENAI / CHATGPT) ====================
        if (showCodex) {
            item(key = "sec_codex_header") {
                ProviderSectionBanner(
                    title = "Codex",
                    subtitle = uiText("OpenAI Codex CLI (ChatGPT aboneliği) veya OpenAI API limitleri ve modelleri"),
                    quotaState = codexQuota,
                    creditsAmount = null,
                    isActiveProvider = state.activeProvider == ActiveProvider.CODEX,
                    onRefresh = { onRefreshProvider(ActiveProvider.CODEX) },
                    onConnectClick = onOpenConnections,
                )
            }

            if (codexQuota.connected) {
                if (codexQuota.groups.isEmpty()) {
                    item(key = "sec_codex_limits_empty") {
                        EmptyQuotaCard(
                            providerTitle = "Codex",
                            isRefreshing = codexQuota.refreshing,
                            message = if (codexQuota.plan.contains("API", ignoreCase = true)) {
                                uiText("OpenAI API limitleri ilk API isteğinden sonra canlı yanıt başlıklarından görünür.")
                            } else {
                                uiText("Codex 5 saatlik ve haftalık limitlerini okumak için Yenile'ye dokunun.")
                            },
                            onRefresh = { onRefreshProvider(ActiveProvider.CODEX) },
                        )
                    }
                } else {
                    items(codexQuota.groups, key = { "codex_grp_${it.displayName}" }) { group ->
                        QuotaGroupCard(
                            group = group,
                            provider = ActiveProvider.CODEX,
                        )
                    }
                }
            }

            item(key = "sec_codex_models_hdr") {
                Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Text(
                        text = uiText("Codex Modelleri ({0})", codexModelGroups.size),
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.Bold,
                    )
                    Text(
                        text = uiText("{0} • Efor seviyesi (Low / Medium / High / XHigh / Max / Ultra) seçmek için dokunun", state.codexModelsSource),
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }

            items(codexModelGroups, key = { "codex_fam_${it.primaryVariant.modelId}" }) { group ->
                val cardKey = "codex_${group.primaryVariant.modelId}"
                ProviderGroupedModelCard(
                    group = group,
                    selectedModelId = codexSelectedModelId,
                    selectedModelLabel = "",
                    selectedEffort = state.codexReasoningEffort,
                    defaultProvider = state.defaultProvider,
                    defaultModelId = state.defaultModelId,
                    defaultEffort = state.defaultEffort,
                    expanded = expandedCardKey == cardKey,
                    onHeaderClick = {
                        if (group.variants.size <= 1) {
                            onSelectVariant(group.primaryVariant)
                        } else {
                            expandedCardKey = if (expandedCardKey == cardKey) null else cardKey
                        }
                    },
                    onSelectVariant = onSelectVariant,
                    onSetDefault = onSetDefaultVariant,
                )
            }
        }

        // ==================== SECTION 3: CLAUDE (ANTHROPIC) ====================
        if (showClaude) {
            item(key = "sec_claude_header") {
                ProviderSectionBanner(
                    title = "Claude",
                    subtitle = uiText("Anthropic Claude Code CLI veya Anthropic API limitleri ve modelleri"),
                    quotaState = claudeQuota,
                    creditsAmount = null,
                    isActiveProvider = state.activeProvider == ActiveProvider.CLAUDE,
                    onRefresh = { onRefreshProvider(ActiveProvider.CLAUDE) },
                    onConnectClick = onOpenConnections,
                )
            }

            if (claudeQuota.connected) {
                if (claudeQuota.groups.isEmpty()) {
                    item(key = "sec_claude_limits_empty") {
                        EmptyQuotaCard(
                            providerTitle = "Claude",
                            isRefreshing = claudeQuota.refreshing,
                            message = if (claudeQuota.plan.contains("API", ignoreCase = true)) {
                                uiText("Anthropic API limitleri ilk API isteğinden sonra canlı yanıt başlıklarından görünür.")
                            } else {
                                uiText("Claude CLI hesabı aktif. Abonelik kullanım penceresi Anthropic API başlıkları veya CLI oturumu üzerinden güncellenir.")
                            },
                            onRefresh = { onRefreshProvider(ActiveProvider.CLAUDE) },
                        )
                    }
                } else {
                    items(claudeQuota.groups, key = { "claude_grp_${it.displayName}" }) { group ->
                        QuotaGroupCard(
                            group = group,
                            provider = ActiveProvider.CLAUDE,
                        )
                    }
                }
            }

            item(key = "sec_claude_models_hdr") {
                Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Text(
                        text = uiText("Claude Modelleri ({0})", claudeModelGroups.size),
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.Bold,
                    )
                    Text(
                        text = uiText("{0} • Efor seviyesi (Low / Medium / High / Max) seçmek için dokunun", state.claudeModelsSource),
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }

            items(claudeModelGroups, key = { "claude_fam_${it.primaryVariant.modelId}" }) { group ->
                val cardKey = "claude_${group.primaryVariant.modelId}"
                ProviderGroupedModelCard(
                    group = group,
                    selectedModelId = claudeSelectedModelId,
                    selectedModelLabel = "",
                    selectedEffort = state.claudeReasoningEffort,
                    defaultProvider = state.defaultProvider,
                    defaultModelId = state.defaultModelId,
                    defaultEffort = state.defaultEffort,
                    expanded = expandedCardKey == cardKey,
                    onHeaderClick = {
                        if (group.variants.size <= 1) {
                            onSelectVariant(group.primaryVariant)
                        } else {
                            expandedCardKey = if (expandedCardKey == cardKey) null else cardKey
                        }
                    },
                    onSelectVariant = onSelectVariant,
                    onSetDefault = onSetDefaultVariant,
                )
            }
        }

        // ==================== SECTION 4: OPENCODE ====================
        if (showOpenCode) {
            item(key = "sec_opencode_header") {
                ProviderSectionBanner(
                    title = "OpenCode",
                    subtitle = uiText("OpenCode kullanım kotası bildirmiyor."),
                    quotaState = openCodeQuota,
                    creditsAmount = null,
                    isActiveProvider = state.activeProvider == ActiveProvider.OPENCODE,
                    onRefresh = { onRefreshProvider(ActiveProvider.OPENCODE) },
                    onConnectClick = onOpenConnections,
                )
            }

            if (openCodeGroups.isNotEmpty()) {
                item(key = "sec_opencode_models_hdr") {
                    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        Text(
                            text = uiText("OpenCode Modelleri ({0})", openCodeGroups.size),
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.Bold,
                        )
                        Text(
                            text = uiText("{0} • Efor seviyesi (None / Minimal / Low / Medium / High / XHigh / Max) seçmek için dokunun", if (openCodeIsApi) "OpenCode API" else "OpenCode CLI"),
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }

                items(openCodeGroups, key = { "opencode_fam_${it.primaryVariant.modelId}" }) { group ->
                    val cardKey = "opencode_${group.primaryVariant.modelId}"
                    val isCurModel = openCodeSelectedModelId.equals(group.primaryVariant.modelId, ignoreCase = true)
                    ProviderGroupedModelCard(
                        group = group,
                        selectedModelId = openCodeSelectedModelId,
                        selectedModelLabel = "",
                        selectedEffort = state.workspaceContextStore.openCodeEffort,
                        defaultProvider = state.defaultProvider,
                        defaultModelId = state.defaultModelId,
                        defaultEffort = state.defaultEffort,
                        expanded = expandedCardKey == cardKey,
                        onHeaderClick = {
                            if (group.variants.size <= 1) {
                                if (!isCurModel) onSelectVariant(group.primaryVariant)
                                else expandedCardKey = if (expandedCardKey == cardKey) null else cardKey
                            } else {
                                expandedCardKey = if (expandedCardKey == cardKey) null else cardKey
                            }
                        },
                        onSelectVariant = onSelectVariant,
                        onSetDefault = onSetDefaultVariant,
                    )
                }
            }
        }

        item(key = "bottom_spacer") { Spacer(Modifier.height(20.dp)) }
    }
}

@Composable
private fun ProviderSectionBanner(
    title: String,
    subtitle: String,
    quotaState: ProviderQuotaState,
    creditsAmount: Long?,
    isActiveProvider: Boolean,
    onRefresh: () -> Unit,
    onConnectClick: () -> Unit,
) {
    val updatedLabel = remember(quotaState.updatedAtMs) {
        if (quotaState.updatedAtMs <= 0L) ""
        else runCatching {
            val zdt = Instant.ofEpochMilli(quotaState.updatedAtMs).atZone(ZoneId.systemDefault())
            DateTimeFormatter.ofPattern("HH:mm:ss", Locale.forLanguageTag("tr-TR")).format(zdt)
        }.getOrDefault("")
    }

    Surface(
        shape = RoundedCornerShape(20.dp),
        color = MaterialTheme.colorScheme.surfaceContainer,
        border = BorderStroke(
            width = if (isActiveProvider) 1.5.dp else 1.dp,
            color = when {
                isActiveProvider -> MaterialTheme.colorScheme.primary
                quotaState.connected -> IdeSemanticColors.QuotaHigh.copy(alpha = 0.45f)
                else -> MaterialTheme.colorScheme.outlineVariant
            },
        ),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Box(
                            modifier = Modifier
                                .size(9.dp)
                                .clip(CircleShape)
                                .background(
                                    if (quotaState.connected) IdeSemanticColors.QuotaHigh
                                    else MaterialTheme.colorScheme.outline
                                ),
                        )
                        Text(
                            text = title,
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.Bold,
                        )
                        if (quotaState.plan.isNotBlank()) {
                            Surface(
                                shape = RoundedCornerShape(10.dp),
                                color = MaterialTheme.colorScheme.primaryContainer,
                            ) {
                                Text(
                                    text = quotaState.plan,
                                    style = MaterialTheme.typography.labelSmall,
                                    fontWeight = FontWeight.SemiBold,
                                    color = MaterialTheme.colorScheme.onPrimaryContainer,
                                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 2.dp),
                                )
                            }
                        }
                    }
                    Text(
                        text = quotaState.account.ifBlank { quotaState.connectionLabel.ifBlank { subtitle } },
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Text(
                        text = buildString {
                            append(subtitle)
                            if (updatedLabel.isNotBlank() && quotaState.connected) append(" • $updatedLabel")
                        },
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.78f),
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    if (!quotaState.connected) {
                        FilledTonalButton(
                            onClick = onConnectClick,
                            contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp),
                        ) {
                            Text(uiText("Bağla"), style = MaterialTheme.typography.labelSmall)
                        }
                    }
                    FilledTonalIconButton(onClick = onRefresh, enabled = !quotaState.refreshing) {
                        if (quotaState.refreshing) {
                            CircularProgressIndicator(modifier = Modifier.size(18.dp), strokeWidth = 2.dp)
                        } else {
                            Icon(Icons.Default.Refresh, contentDescription = uiText("{0} Limitlerini Yenile", title))
                        }
                    }
                }
            }

            if (creditsAmount != null) {
                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        Icon(
                            IdeIcons.Bolt,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.tertiary,
                            modifier = Modifier.size(16.dp),
                        )
                        Text(
                            text = uiText("Google One AI Kredisi"),
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    Surface(
                        shape = RoundedCornerShape(10.dp),
                        color = MaterialTheme.colorScheme.surfaceContainerHigh,
                    ) {
                        Text(
                            text = formatCreditAmount(creditsAmount),
                            style = MaterialTheme.typography.labelMedium,
                            fontWeight = FontWeight.Bold,
                            color = MaterialTheme.colorScheme.tertiary,
                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 3.dp),
                        )
                    }
                }
            }

            if (!quotaState.error.isNullOrBlank()) {
                Text(
                    text = quotaState.error,
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.error,
                )
            }
        }
    }
}

@Composable
private fun EmptyQuotaCard(
    providerTitle: String,
    isRefreshing: Boolean,
    message: String,
    onRefresh: () -> Unit,
) {
    Surface(
        shape = RoundedCornerShape(16.dp),
        color = MaterialTheme.colorScheme.surfaceContainer,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(14.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(
                    text = if (isRefreshing) uiText("{0} limitleri yükleniyor...", providerTitle) else uiText("{0} limit verisi yok", providerTitle),
                    style = MaterialTheme.typography.bodyMedium,
                    fontWeight = FontWeight.Medium,
                )
                Text(
                    text = message,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            Spacer(Modifier.width(8.dp))
            FilledTonalButton(onClick = onRefresh, enabled = !isRefreshing) {
                Text(uiText("Yenile"))
            }
        }
    }
}

@Composable
fun QuotaGroupCard(
    group: QuotaGroupSummary,
    modifier: Modifier = Modifier,
    provider: ActiveProvider = ActiveProvider.AGY,
    fallbackWeekly: QuotaBucket? = null,
) {
    val isGemini = provider == ActiveProvider.AGY && group.displayName.contains("Gemini", ignoreCase = true)
    val isAgyThirdParty = provider == ActiveProvider.AGY &&
        (group.displayName.contains("Claude", ignoreCase = true) || group.displayName.contains("GPT", ignoreCase = true))
    val groupTitle = when {
        isGemini -> uiText("Gemini Modelleri")
        isAgyThirdParty -> uiText("Claude & GPT Modelleri (Google Kotası)")
        else -> group.displayName
    }
    val isApiWindowGroup = group.buckets.any { it.window.startsWith("api_") }

    val displayBuckets = remember(group.buckets, fallbackWeekly, provider, isApiWindowGroup) {
        val list = group.buckets.toMutableList()
        if (!isApiWindowGroup) {
            val has5h = list.any { it.window == "5h" }
            val hasWeekly = list.any { it.window == "weekly" }
            val providerSourceName = when (provider) {
                ActiveProvider.AGY -> "Google API"
                ActiveProvider.CODEX -> "Codex API"
                ActiveProvider.CLAUDE -> "Anthropic API"
                ActiveProvider.OPENCODE -> "OpenCode API"
                ActiveProvider.TEAM -> "API"
            }
            if (!has5h) {
                list.add(
                    0,
                    QuotaBucket(
                        bucketId = "placeholder-5h",
                        window = "5h",
                        windowLabel = uiText("5 Saatlik Limit"),
                        description = uiText("{0} bu grup için 5s kova dönmedi", providerSourceName),
                        remainingFraction = null,
                    )
                )
            }
            if (!hasWeekly) {
                list.add(
                    fallbackWeekly?.copy(windowLabel = uiText("Haftalık Limit"), synthesized = true)
                        ?: QuotaBucket(
                            bucketId = "placeholder-weekly",
                            window = "weekly",
                            windowLabel = uiText("Haftalık Limit"),
                            description = uiText("{0} bu grup için haftalık veri döndürmüyor (5s aktif)", providerSourceName),
                            remainingFraction = null,
                        )
                )
            }
        }
        list.chunked(2)
    }

    Surface(
        shape = RoundedCornerShape(18.dp),
        color = MaterialTheme.colorScheme.surfaceContainer,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
        modifier = modifier
            .fillMaxWidth()
            .semantics(mergeDescendants = true) {
                contentDescription = groupTitle
            }
            .testTag("quota-group-${provider.id}"),
    ) {
        Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Surface(
                    shape = CircleShape,
                    color = when (provider) {
                        ActiveProvider.AGY -> if (isGemini) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.secondaryContainer
                        ActiveProvider.CODEX -> MaterialTheme.colorScheme.tertiaryContainer
                        ActiveProvider.CLAUDE -> MaterialTheme.colorScheme.secondaryContainer
                        ActiveProvider.OPENCODE, ActiveProvider.TEAM -> MaterialTheme.colorScheme.primaryContainer
                    },
                    modifier = Modifier.size(30.dp),
                ) {
                    Box(contentAlignment = Alignment.Center) {
                        Icon(
                            when {
                                isGemini -> IdeIcons.AutoAwesome
                                provider == ActiveProvider.CODEX -> IdeIcons.Terminal
                                else -> IdeIcons.Hub
                            },
                            contentDescription = null,
                            tint = when (provider) {
                                ActiveProvider.AGY -> if (isGemini) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.secondary
                                ActiveProvider.CODEX -> MaterialTheme.colorScheme.tertiary
                                ActiveProvider.CLAUDE -> MaterialTheme.colorScheme.secondary
                                ActiveProvider.OPENCODE, ActiveProvider.TEAM -> MaterialTheme.colorScheme.primary
                            },
                            modifier = Modifier.size(16.dp),
                        )
                    }
                }
                Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(1.dp)) {
                    Text(groupTitle, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold,
                        modifier = Modifier.semantics { heading() })
                    if (group.description.isNotBlank()) {
                        Text(
                            text = group.description.removePrefix("Models within this group: "),
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
            }

            displayBuckets.forEach { rowBuckets ->
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    rowBuckets.forEach { bucket ->
                        LimitWindowTile(
                            bucket = bucket,
                            modifier = Modifier.weight(1f),
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun LimitWindowTile(
    bucket: QuotaBucket,
    modifier: Modifier = Modifier,
) {
    val pct = bucket.remainingFraction?.let { (it * 100.0).roundToInt().coerceIn(0, 100) }
    val isPlaceholder = bucket.bucketId.startsWith("placeholder-")
    val barColor = when {
        bucket.disabled -> MaterialTheme.colorScheme.onSurfaceVariant
        isPlaceholder -> MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.72f)
        pct == null -> MaterialTheme.colorScheme.primary
        pct >= 50 -> IdeSemanticColors.QuotaHigh
        pct >= 20 -> IdeSemanticColors.QuotaMid
        else -> IdeSemanticColors.QuotaLow
    }
    val title = bucket.windowLabel.ifBlank {
        when (bucket.window) {
            "5h" -> uiText("5 Saatlik Limit")
            "weekly" -> uiText("Haftalık Limit")
            "daily" -> uiText("Günlük Limit")
            else -> bucket.displayName.ifBlank { bucket.window.ifBlank { uiText("Kota") } }
        }
    }
    val icon = when (bucket.window) {
        "5h" -> IdeIcons.Schedule
        "weekly" -> Icons.Default.DateRange
        "daily" -> Icons.Default.DateRange
        else -> IdeIcons.DataUsage
    }
    val countdown = CloudCodeQuotaClient.formatResetCountdown(bucket.resetTime)
    val clock = CloudCodeQuotaClient.formatResetClock(bucket.resetTime)

    Surface(
        shape = RoundedCornerShape(14.dp),
        color = MaterialTheme.colorScheme.surfaceContainerHigh,
        border = BorderStroke(
            width = 1.dp,
            color = if (!bucket.disabled && pct != null && pct < 20) IdeSemanticColors.QuotaLow.copy(alpha = 0.45f)
            else MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.7f),
        ),
        modifier = modifier,
    ) {
        Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(7.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                    modifier = Modifier.weight(1f),
                ) {
                    Icon(
                        icon,
                        contentDescription = null,
                        tint = barColor,
                        modifier = Modifier.size(14.dp),
                    )
                    Text(
                        text = title,
                        style = MaterialTheme.typography.labelSmall,
                        fontWeight = FontWeight.SemiBold,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                if (bucket.synthesized) {
                    Text(
                        text = uiText("Canlı"),
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.primary,
                    )
                }
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.Bottom,
            ) {
                Text(
                    text = when {
                        bucket.disabled -> uiText("Duraklatıldı")
                        pct != null -> "%$pct"
                        bucket.remainingAmount != null -> "${bucket.remainingAmount}"
                        isPlaceholder -> uiText("Veri Yok")
                        else -> "—"
                    },
                    style = if (bucket.disabled || isPlaceholder) MaterialTheme.typography.titleSmall else MaterialTheme.typography.titleLarge,
                    fontWeight = if (isPlaceholder) FontWeight.Medium else FontWeight.Bold,
                    color = barColor,
                    maxLines = 1,
                )
                if (!bucket.disabled && pct != null) {
                    Text(
                        text = uiText("kalan"),
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }

            LinearProgressIndicator(
                progress = {
                    when {
                        bucket.disabled -> 0f
                        isPlaceholder -> 0f
                        else -> (bucket.remainingFraction ?: 0.0).toFloat().coerceIn(0f, 1f)
                    }
                },
                modifier = Modifier
                    .fillMaxWidth()
                    .height(7.dp)
                    .clip(RoundedCornerShape(4.dp)),
                color = if (isPlaceholder) MaterialTheme.colorScheme.outlineVariant else barColor,
                trackColor = MaterialTheme.colorScheme.surfaceContainerLowest,
            )

            Text(
                text = when {
                    bucket.disabled -> uiText("Haftalık limit dolduğu için pasif")
                    isPlaceholder -> bucket.description.ifBlank { uiText("Bu grup için veri döndürülmedi") }
                    countdown.isNotBlank() && clock.isNotBlank() -> "$countdown ($clock)"
                    countdown.isNotBlank() -> uiText("Sıfırlanma: {0}", countdown)
                    bucket.description.isNotBlank() && bucket.window.startsWith("api_") -> bucket.description
                    pct == 100 -> uiText("Tam kapasite hazır")
                    else -> uiText("Aktif pencere")
                },
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

@Composable
private fun RawQuotaSummaryDisclosure(
    rawSummaryDebug: String,
    modifier: Modifier = Modifier,
) {
    var expanded by remember { mutableStateOf(false) }

    Surface(
        shape = RoundedCornerShape(14.dp),
        color = MaterialTheme.colorScheme.surfaceContainerLow,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
        modifier = modifier.fillMaxWidth(),
    ) {
        Column(modifier = Modifier.fillMaxWidth()) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable { expanded = !expanded }
                    .padding(horizontal = 14.dp, vertical = 10.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    modifier = Modifier.weight(1f),
                ) {
                    Icon(
                        Icons.Default.Info,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.size(16.dp),
                    )
                    Text(
                        text = uiText("Antigravity API Ham Kota Özeti"),
                        style = MaterialTheme.typography.labelMedium,
                        fontWeight = FontWeight.SemiBold,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                Icon(
                    if (expanded) Icons.Default.KeyboardArrowUp else Icons.Default.KeyboardArrowDown,
                    contentDescription = if (expanded) uiText("Gizle") else uiText("Göster"),
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.size(18.dp),
                )
            }

            AnimatedVisibility(visible = expanded) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(start = 14.dp, end = 14.dp, bottom = 12.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Text(
                        text = uiText("Google CloudCode API, Antigravity içinde hem Gemini hem de Google üzerinden sunulan Claude/GPT modelleri için kota kovaları döndürür."),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Surface(
                        shape = RoundedCornerShape(10.dp),
                        color = IdeSemanticColors.CodeSurface,
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        SelectionContainer {
                            Text(
                                text = rawSummaryDebug,
                                style = MaterialTheme.typography.labelSmall,
                                fontFamily = FontFamily.Monospace,
                                color = Color(0xFFE3DED5),
                                modifier = Modifier.padding(10.dp),
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun BankedResetsCard(
    resets: List<BankedQuotaResetItem>,
    isBusy: Boolean,
    onClaim: (String) -> Unit,
) {
    Surface(
        shape = RoundedCornerShape(16.dp),
        color = MaterialTheme.colorScheme.surfaceContainer,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                Icon(
                    Icons.Default.Refresh,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.tertiary,
                    modifier = Modifier.size(18.dp),
                )
                Text(uiText("Yedek Kota Sıfırlamaları"), style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold)
            }
            resets.forEach { item ->
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = item.displayLabel.ifBlank { uiText("Kota Sıfırlama Hakkı ({0})", item.remainingCount) },
                            style = MaterialTheme.typography.bodySmall,
                            fontWeight = FontWeight.SemiBold,
                        )
                        val exp = CloudCodeQuotaClient.formatResetCountdown(item.expireTime)
                        Text(
                            text = buildString {
                                append(uiText("Kalan hak: {0}", item.remainingCount))
                                if (exp.isNotBlank()) append(uiText(" • Geçerlilik: {0}", exp))
                            },
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    if (item.claimable && item.remainingCount > 0) {
                        FilledTonalButton(
                            onClick = { onClaim(item.resetId) },
                            enabled = !isBusy,
                        ) {
                            Text(uiText("Kullan"))
                        }
                    }
                }
            }
        }
    }
}

/**
 * Unified expandable model card shared identically across Antigravity, Codex, and Claude.
 * Every provider gets identical tier/effort expansion, quota bars, image indicator, and
 * "Varsayılan Ajan Yap" support.
 */
@Composable
fun ProviderGroupedModelCard(
    group: ProviderModelGroup,
    selectedModelId: String,
    selectedModelLabel: String,
    selectedEffort: String,
    defaultProvider: ActiveProvider,
    defaultModelId: String,
    defaultEffort: String,
    expanded: Boolean,
    onHeaderClick: () -> Unit,
    onSelectVariant: (ProviderModelVariant) -> Unit,
    onSetDefault: (ProviderModelVariant) -> Unit,
    modifier: Modifier = Modifier,
) {
    val activeVariant = remember(group, selectedModelId, selectedModelLabel, selectedEffort) {
        if (group.provider == ActiveProvider.AGY) {
            group.variants.firstOrNull {
                (selectedModelId.isNotBlank() && it.modelId.equals(selectedModelId, ignoreCase = true)) ||
                    (selectedModelLabel.isNotBlank() && it.model.label.equals(selectedModelLabel, ignoreCase = true))
            }
        } else {
            val matchingModel = group.variants.filter {
                selectedModelId.isNotBlank() && it.modelId.equals(selectedModelId, ignoreCase = true)
            }
            if (matchingModel.isEmpty()) {
                null
            } else if (selectedEffort.isNotBlank()) {
                matchingModel.firstOrNull { it.effort.equals(selectedEffort, ignoreCase = true) }
                    ?: matchingModel.first()
            } else {
                group.primaryVariant
            }
        }
    }
    val displayVariant = activeVariant ?: group.primaryVariant
    val displayModel = displayVariant.model
    val isSelected = activeVariant != null
    val isDefault = defaultProvider == group.provider && group.variants.any { v ->
        v.modelId.equals(defaultModelId, ignoreCase = true) &&
            (group.provider == ActiveProvider.AGY || defaultEffort.isBlank() || v.effort.equals(defaultEffort, ignoreCase = true))
    }

    val remFraction = displayModel.remainingFraction
    val pct = remFraction?.let { (it * 100.0).roundToInt().coerceIn(0, 100) }
    val pct5h = displayModel.shortTermFraction?.let { (it * 100.0).roundToInt().coerceIn(0, 100) }
    val pctWk = displayModel.weeklyFraction?.let { (it * 100.0).roundToInt().coerceIn(0, 100) }

    val barColor: Color = when {
        pct == null -> MaterialTheme.colorScheme.primary
        pct >= 50 -> IdeSemanticColors.QuotaHigh
        pct >= 20 -> IdeSemanticColors.QuotaMid
        else -> IdeSemanticColors.QuotaLow
    }
    val countdown = CloudCodeQuotaClient.formatResetCountdown(displayModel.resetTime)
    val availLabel = when {
        displayModel.availabilityState.contains("CONGESTED", ignoreCase = true) -> uiText("Kısıtlı")
        displayModel.availabilityState.contains("HIGH_TRAFFIC", ignoreCase = true) -> uiText("Yoğun")
        else -> ""
    }

    Surface(
        shape = RoundedCornerShape(16.dp),
        color = if (isSelected) MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.42f)
        else MaterialTheme.colorScheme.surfaceContainer,
        border = BorderStroke(
            width = if (isSelected) 1.5.dp else 1.dp,
            color = if (isSelected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outlineVariant,
        ),
        modifier = modifier
            .fillMaxWidth()
            .clickable(onClick = onHeaderClick),
    ) {
        Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        Text(
                            text = group.baseName,
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.Bold,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f, fill = false),
                        )
                        if (activeVariant != null && group.variants.size > 1) {
                            Surface(
                                shape = RoundedCornerShape(8.dp),
                                color = MaterialTheme.colorScheme.primary,
                            ) {
                                val badgeText = if (group.provider != ActiveProvider.AGY && selectedEffort.isBlank()) {
                                    if (activeVariant.effort.isBlank()) activeVariant.tierLabel else uiText("Varsayılan")
                                } else {
                                    activeVariant.tierLabel
                                }
                                Text(
                                    text = badgeText,
                                    style = MaterialTheme.typography.labelSmall,
                                    fontWeight = FontWeight.Bold,
                                    color = MaterialTheme.colorScheme.onPrimary,
                                    modifier = Modifier.padding(horizontal = 7.dp, vertical = 1.dp),
                                )
                            }
                        } else if (group.variants.size > 1) {
                            Surface(
                                shape = RoundedCornerShape(8.dp),
                                color = MaterialTheme.colorScheme.surfaceContainerHigh,
                            ) {
                                Text(
                                    text = uiText("{0} seviye", group.variants.size),
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    modifier = Modifier.padding(horizontal = 7.dp, vertical = 1.dp),
                                )
                            }
                        }
                        if (isDefault) {
                            Icon(
                                Icons.Default.Star,
                                contentDescription = uiText("Varsayılan Ajan"),
                                tint = IdeSemanticColors.QuotaMid,
                                modifier = Modifier.size(15.dp),
                            )
                        }
                        if (availLabel.isNotBlank()) {
                            Surface(
                                shape = RoundedCornerShape(6.dp),
                                color = IdeSemanticColors.QuotaMid.copy(alpha = 0.2f),
                            ) {
                                Text(
                                    text = availLabel,
                                    style = MaterialTheme.typography.labelSmall,
                                    color = IdeSemanticColors.QuotaMid,
                                    modifier = Modifier.padding(horizontal = 6.dp, vertical = 1.dp),
                                )
                            }
                        }
                        if (displayModel.supportsImages) {
                            Icon(
                                IdeIcons.Image,
                                contentDescription = uiText("Görsel destekli"),
                                modifier = Modifier.size(14.dp),
                                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                    if (displayModel.tagDescription.isNotBlank()) {
                        Text(
                            text = displayModel.tagDescription,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    if (pct5h != null || pctWk != null) {
                        Column(horizontalAlignment = Alignment.End) {
                            if (pct5h != null) {
                                val c5h = when {
                                    pct5h >= 50 -> IdeSemanticColors.QuotaHigh
                                    pct5h >= 20 -> IdeSemanticColors.QuotaMid
                                    else -> IdeSemanticColors.QuotaLow
                                }
                                Text(
                                    text = uiText("5s %{0}", pct5h),
                                    style = MaterialTheme.typography.labelMedium,
                                    fontWeight = FontWeight.Bold,
                                    color = c5h,
                                )
                            }
                            if (pctWk != null) {
                                val cWk = when {
                                    pctWk >= 50 -> IdeSemanticColors.QuotaHigh
                                    pctWk >= 20 -> IdeSemanticColors.QuotaMid
                                    else -> IdeSemanticColors.QuotaLow
                                }
                                Text(
                                    text = uiText("Haftalık %{0}", pctWk),
                                    style = MaterialTheme.typography.labelSmall,
                                    fontWeight = FontWeight.SemiBold,
                                    color = cWk,
                                )
                            }
                        }
                    } else if (pct != null) {
                        Text(
                            text = "%$pct",
                            style = MaterialTheme.typography.labelLarge,
                            fontWeight = FontWeight.Bold,
                            color = barColor,
                        )
                    }
                    if (isSelected) {
                        Icon(
                            Icons.Default.CheckCircle,
                            contentDescription = uiText("Seçili"),
                            tint = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.size(20.dp),
                        )
                    }
                    if (group.variants.size > 1) {
                        Icon(
                            if (expanded) Icons.Default.KeyboardArrowUp else Icons.Default.KeyboardArrowDown,
                            contentDescription = uiText("Seviyeleri göster"),
                            tint = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.size(20.dp),
                        )
                    }
                }
            }

            AnimatedVisibility(visible = expanded && (group.variants.size > 1 || isSelected)) {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    if (group.variants.size > 1) {
                        Row(
                            modifier = Modifier.horizontalScroll(rememberScrollState()),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text(
                                text = uiText("Seviye:"),
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                            group.variants.forEach { variant ->
                                val vSel = if (group.provider == ActiveProvider.AGY) {
                                    (selectedModelId.isNotBlank() && variant.modelId.equals(selectedModelId, ignoreCase = true)) ||
                                        (selectedModelLabel.isNotBlank() && variant.model.label.equals(selectedModelLabel, ignoreCase = true))
                                } else {
                                    selectedModelId.equals(variant.modelId, ignoreCase = true) &&
                                        (selectedEffort.equals(variant.effort, ignoreCase = true) ||
                                            (selectedEffort.isBlank() && variant == group.primaryVariant))
                                }
                                FilterChip(
                                    selected = vSel,
                                    onClick = { onSelectVariant(variant) },
                                    label = { Text(variant.tierLabel) },
                                )
                            }
                        }
                    }
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.End,
                    ) {
                        TextButton(
                            onClick = { onSetDefault(displayVariant) },
                            contentPadding = PaddingValues(horizontal = 10.dp, vertical = 0.dp),
                            modifier = Modifier.height(30.dp),
                        ) {
                            Icon(
                                Icons.Default.Star,
                                contentDescription = null,
                                tint = if (isDefault) IdeSemanticColors.QuotaMid else MaterialTheme.colorScheme.primary,
                                modifier = Modifier.size(14.dp),
                            )
                            Spacer(Modifier.width(4.dp))
                            Text(
                                text = if (isDefault) uiText("Varsayılan Ajan ✓") else uiText("Varsayılan Ajan Yap"),
                                style = MaterialTheme.typography.labelSmall,
                            )
                        }
                    }
                }
            }

            if (pct5h != null || pctWk != null || remFraction != null) {
                if (pct5h != null && pctWk != null) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                            val c5h = when {
                                pct5h >= 50 -> IdeSemanticColors.QuotaHigh
                                pct5h >= 20 -> IdeSemanticColors.QuotaMid
                                else -> IdeSemanticColors.QuotaLow
                            }
                            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                                Text(uiText("5 Saatlik: %{0}", pct5h), style = MaterialTheme.typography.labelSmall, fontWeight = FontWeight.SemiBold, color = c5h)
                                val cd5 = CloudCodeQuotaClient.formatResetCountdown(displayModel.shortTermResetTime)
                                if (cd5.isNotBlank()) Text(cd5, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                            LinearProgressIndicator(
                                progress = { (pct5h / 100f).coerceIn(0f, 1f) },
                                modifier = Modifier.fillMaxWidth().height(5.dp).clip(RoundedCornerShape(3.dp)),
                                color = c5h,
                                trackColor = MaterialTheme.colorScheme.surfaceContainerLowest,
                            )
                        }
                        Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                            val cWk = when {
                                pctWk >= 50 -> IdeSemanticColors.QuotaHigh
                                pctWk >= 20 -> IdeSemanticColors.QuotaMid
                                else -> IdeSemanticColors.QuotaLow
                            }
                            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                                Text(uiText("Haftalık: %{0}", pctWk), style = MaterialTheme.typography.labelSmall, fontWeight = FontWeight.SemiBold, color = cWk)
                                val cdW = CloudCodeQuotaClient.formatResetCountdown(displayModel.weeklyResetTime)
                                if (cdW.isNotBlank()) Text(cdW, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                            LinearProgressIndicator(
                                progress = { (pctWk / 100f).coerceIn(0f, 1f) },
                                modifier = Modifier.fillMaxWidth().height(5.dp).clip(RoundedCornerShape(3.dp)),
                                color = cWk,
                                trackColor = MaterialTheme.colorScheme.surfaceContainerLowest,
                            )
                        }
                    }
                } else {
                    val activeFrac = (displayModel.shortTermFraction ?: displayModel.weeklyFraction ?: remFraction ?: 0.0).toFloat().coerceIn(0f, 1f)
                    LinearProgressIndicator(
                        progress = { activeFrac },
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(5.dp)
                            .clip(RoundedCornerShape(3.dp)),
                        color = barColor,
                        trackColor = MaterialTheme.colorScheme.surfaceContainerLowest,
                    )
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            if (pct5h != null) MiniQuotaPill(label = uiText("5s"), pct = pct5h)
                            if (pctWk != null) MiniQuotaPill(label = uiText("Haftalık"), pct = pctWk)
                        }
                        if (countdown.isNotBlank()) {
                            Text(
                                text = uiText("Sıfırlanma: {0}", countdown),
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                }
            }
        }
    }
}

/** Compatibility wrapper delegating to [ProviderGroupedModelCard]. */
@Composable
fun GroupedModelCard(
    familyGroup: ModelFamilyGroup,
    selectedModelId: String,
    selectedModelLabel: String,
    defaultModelId: String,
    expanded: Boolean,
    onHeaderClick: () -> Unit,
    onSelectVariant: (ModelQuotaItem) -> Unit,
    onSetDefault: (ModelQuotaItem) -> Unit,
    modifier: Modifier = Modifier,
) {
    val providerGroup = remember(familyGroup) {
        val variants = familyGroup.variants.map { opt ->
            ProviderModelVariant(
                provider = ActiveProvider.AGY,
                modelId = opt.model.id,
                effort = opt.tierLabel.lowercase(Locale.ROOT),
                tierLabel = opt.tierLabel,
                model = opt.model,
            )
        }
        ProviderModelGroup(
            provider = ActiveProvider.AGY,
            baseName = familyGroup.baseName,
            family = familyGroup.family,
            variants = variants,
            primaryVariant = variants.firstOrNull { it.modelId == familyGroup.primaryModel.id } ?: variants.first(),
        )
    }
    ProviderGroupedModelCard(
        group = providerGroup,
        selectedModelId = selectedModelId,
        selectedModelLabel = selectedModelLabel,
        selectedEffort = "",
        defaultProvider = ActiveProvider.AGY,
        defaultModelId = defaultModelId,
        defaultEffort = "",
        expanded = expanded,
        onHeaderClick = onHeaderClick,
        onSelectVariant = { onSelectVariant(it.model) },
        onSetDefault = { onSetDefault(it.model) },
        modifier = modifier,
    )
}

@Composable
private fun MiniQuotaPill(label: String, pct: Int) {
    val c = when {
        pct >= 50 -> IdeSemanticColors.QuotaHigh
        pct >= 20 -> IdeSemanticColors.QuotaMid
        else -> IdeSemanticColors.QuotaLow
    }
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        Box(
            modifier = Modifier
                .size(6.dp)
                .clip(CircleShape)
                .background(c),
        )
        Text(
            text = "$label: %$pct",
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

private fun formatCreditAmount(amount: Long): String = when {
    amount >= 1_000_000L -> String.format(java.util.Locale.getDefault(), "%.1fM", amount / 1_000_000.0)
    amount >= 1_000L -> String.format(java.util.Locale.getDefault(), "%.1fK", amount / 1_000.0)
    else -> amount.toString()
}
