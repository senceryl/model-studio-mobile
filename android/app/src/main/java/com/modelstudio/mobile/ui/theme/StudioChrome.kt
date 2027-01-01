package com.modelstudio.mobile.ui.theme

import androidx.compose.animation.*
import androidx.compose.animation.core.*
import androidx.compose.foundation.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import com.modelstudio.mobile.R
import com.modelstudio.mobile.uiText
import com.modelstudio.mobile.viewmodel.IdeUiState
import com.modelstudio.mobile.data.ConversationItem
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.modelstudio.mobile.viewmodel.IdeTab

@Composable
internal fun StudioMark(modifier: Modifier) {
    Image(
        painter = painterResource(R.drawable.model_studio_logo),
        contentDescription = null,
        contentScale = ContentScale.Fit,
        modifier = modifier,
    )
}

// Animate only the incoming pane so a switch never mounts two terminals or WebViews.
@Composable
internal fun Modifier.studioEntrance(destination: Any): Modifier {
    val progress = remember(destination) { Animatable(0f) }
    LaunchedEffect(progress) { progress.animateTo(1f, tween(210, easing = FastOutSlowInEasing)) }
    return graphicsLayer {
        alpha = progress.value
        translationY = (1f - progress.value) * 8.dp.toPx()
    }
}

internal data class StudioLayout(val rail: Boolean, val library: Boolean, val bottom: Boolean)

internal fun studioLayout(width: Float, chat: Boolean, split: Boolean, ime: Boolean) =
    StudioLayout(width >= 680f, width >= 1050f && chat && !split, width < 680f && !ime)

internal fun horizontalPreview(width: Float) = width >= 600f

@Composable
internal fun StudioFrame(
    state: IdeUiState,
    select: (IdeTab) -> Unit,
    newChat: () -> Unit,
    resume: (ConversationItem) -> Unit,
    more: () -> Unit,
    imeVisible: Boolean,
    content: @Composable (Boolean) -> Unit,
) {
    BoxWithConstraints(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background)
        .windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Horizontal))) {
        val (rail, library, bottom) = studioLayout(maxWidth.value, state.activeTab == IdeTab.CHAT, state.splitPreviewInChat, imeVisible)
        Row(Modifier.fillMaxSize()) {
            if (rail) {
                Column(Modifier.width(88.dp).fillMaxHeight().background(MaterialTheme.colorScheme.surfaceContainerLow)
                    .systemBarsPadding().verticalScroll(rememberScrollState()).selectableGroup().padding(vertical = 16.dp),
                    horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    StudioMark(Modifier.size(32.dp))
                    Spacer(Modifier.height(12.dp))
                    IdeTab.entries.forEach { item ->
                        Destination(item, state.activeTab == item, Modifier.fillMaxWidth(), select)
                    }
                }
            }
            if (library) {
                ConversationLibrary(state, newChat, resume, more)
                VerticalDivider()
            }
            Column(Modifier.weight(1f)) {
                Box(Modifier.weight(1f)) { content(library) }
                if (bottom) {
                    HorizontalDivider()
                    Row(Modifier.fillMaxWidth().navigationBarsPadding().selectableGroup().padding(vertical = 4.dp)) {
                        IdeTab.entries.forEach { item ->
                            Destination(item, state.activeTab == item, Modifier.weight(1f), select)
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun Destination(tab: IdeTab, selected: Boolean, modifier: Modifier, select: (IdeTab) -> Unit) {
    val icon = when (tab) {
        IdeTab.CHAT -> IdeIcons.Chat
        IdeTab.WORKSPACE -> IdeIcons.Folder
        IdeTab.QUOTA -> IdeIcons.Hub
        IdeTab.SETTINGS -> IdeIcons.Tune
    }
    val colors = MaterialTheme.colorScheme
    val ink by animateColorAsState(if (selected) colors.primary else colors.onSurfaceVariant, tween(180), label = "nav")
    val length by animateDpAsState(if (selected) 24.dp else 0.dp, tween(210), label = "selection")
    Column(
        modifier
            .heightIn(min = 48.dp)
            .semantics(mergeDescendants = true) {
                role = Role.Tab
                this.selected = selected
                contentDescription = tab.label
            }
            .testTag("nav-tab-${tab.name}")
            .selectable(selected, role = Role.Tab, onClick = { if (!selected) select(tab) })
            .padding(vertical = 5.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(3.dp),
    ) {
        Icon(icon, null, Modifier.size(22.dp), tint = ink)
        Text(tab.label, color = ink, style = MaterialTheme.typography.labelMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
        Box(Modifier.width(length).height(3.dp).background(ink, CircleShape))
    }
}

@Composable
private fun ConversationLibrary(state: IdeUiState, newChat: () -> Unit, resume: (ConversationItem) -> Unit, more: () -> Unit) {
    val recent = remember(state.conversations, state.activeWorkspace) {
        state.conversations.filter { !it.archived && it.workspacePath == state.activeWorkspace }.sortedByDescending { it.pinned }
    }
    Column(Modifier.width(256.dp).fillMaxHeight().systemBarsPadding().padding(14.dp)) {
        Text("Model Studio", color = MaterialTheme.colorScheme.onSurface, style = MaterialTheme.typography.titleLarge,
            modifier = Modifier.semantics { heading() })
        Text(state.activeWorkspace.substringAfterLast('/'), style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
        Spacer(Modifier.height(18.dp))
        FilledTonalButton(onClick = newChat, modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp).testTag("library-new-chat")) {
            Icon(Icons.Default.Add, null)
            Text(uiText("Yeni Sohbet"), Modifier.padding(start = 8.dp))
        }
        Spacer(Modifier.height(12.dp))
        LazyColumn(Modifier.weight(1f).testTag("library-conversations")) {
            items(recent, key = { it.id }) { item ->
                Surface(onClick = { resume(item) },
                    modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp).semantics(mergeDescendants = true) {
                        role = Role.Button
                        selected = item.id == state.activeSessionId
                        if (item.pinned) stateDescription = uiText("Sabitlenmiş")
                    }.testTag("library-conv-${item.id}"), shape = RoundedCornerShape(12.dp),
                    color = if (item.id == state.activeSessionId) MaterialTheme.colorScheme.surfaceContainerHigh else MaterialTheme.colorScheme.background) {
                    Row(Modifier.fillMaxWidth().padding(12.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        if (item.pinned) Icon(IdeIcons.PushPin, uiText("Sabitlenmiş"), Modifier.size(16.dp))
                        Text(item.title.ifBlank { item.summary.ifBlank { uiText("Yeni Sohbet") } }, maxLines = 2,
                            overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.bodyMedium)
                    }
                }
            }
        }
        TextButton(onClick = more) { Text(uiText("Tüm sohbetler")) }
    }
}

@Composable
internal fun SectionPicker(labels: List<String>, selected: Int, onSelect: (Int) -> Unit) {
    Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).selectableGroup()
        .padding(horizontal = 14.dp, vertical = 5.dp), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        labels.forEachIndexed { index, name ->
            val active = selected == index
            val color by animateColorAsState(if (active) MaterialTheme.colorScheme.surfaceContainerHighest
                else MaterialTheme.colorScheme.background, tween(160), label = "section")
            Text(
                name,
                Modifier
                    .clip(RoundedCornerShape(13.dp))
                    .background(color)
                    .heightIn(min = 48.dp)
                    .semantics(mergeDescendants = true) {
                        role = Role.Tab
                        this.selected = active
                        contentDescription = name
                    }
                    .testTag("section-tab-$index")
                    .selectable(active, role = Role.Tab, onClick = { onSelect(index) })
                    .padding(horizontal = 14.dp, vertical = 13.dp),
                style = MaterialTheme.typography.labelLarge,
                color = if (active) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}
