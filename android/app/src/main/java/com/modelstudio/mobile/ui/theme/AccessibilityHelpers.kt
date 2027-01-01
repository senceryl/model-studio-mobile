package com.modelstudio.mobile.ui.theme

import androidx.compose.foundation.layout.heightIn
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.unit.dp

/**
 * Reusable Compose accessibility modifiers to guarantee consistent TalkBack semantics,
 * WCAG touch-target sizing (48 dp), live regions, and UI test tags across all screens.
 */
internal fun Modifier.accessibleHeading(tag: String? = null): Modifier {
    val base = semantics { heading() }
    return if (tag != null) base.testTag(tag) else base
}

internal fun Modifier.accessibleAction(
    label: String,
    actionRole: Role = Role.Button,
    state: String? = null,
    isSelected: Boolean? = null,
    tag: String? = null,
): Modifier {
    val base = heightIn(min = 48.dp).semantics(mergeDescendants = true) {
        role = actionRole
        contentDescription = label
        if (state != null) stateDescription = state
        if (isSelected != null) selected = isSelected
    }
    return if (tag != null) base.testTag(tag) else base
}

internal fun Modifier.accessibleCard(
    label: String,
    state: String? = null,
    isSelected: Boolean? = null,
    tag: String? = null,
): Modifier {
    val base = semantics(mergeDescendants = true) {
        contentDescription = label
        if (state != null) stateDescription = state
        if (isSelected != null) selected = isSelected
    }
    return if (tag != null) base.testTag(tag) else base
}

internal fun Modifier.accessibleLiveStatus(
    mode: LiveRegionMode = LiveRegionMode.Polite,
    tag: String? = null,
): Modifier {
    val base = semantics(mergeDescendants = true) {
        liveRegion = mode
    }
    return if (tag != null) base.testTag(tag) else base
}
