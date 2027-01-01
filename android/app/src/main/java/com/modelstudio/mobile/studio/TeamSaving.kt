package com.modelstudio.mobile.studio

import com.modelstudio.mobile.uiText

internal fun teamAgyMode(config: String, session: String?): String =
    if (config == "plan" || session == "plan") "plan" else session ?: config

internal fun Agent.allowsTeamWrite(mode: String): Boolean = when (this) {
    Agent.CODEX -> mode in setOf("workspace-write", "danger-full-access")
    Agent.CLAUDE -> mode in setOf("acceptEdits", "bypassPermissions")
    Agent.AGY -> mode in setOf("accept-edits", "auto")
    Agent.OPENCODE -> mode in setOf("build", "auto")
}

internal fun Room.canAutoSave(previous: List<Edit>, fresh: List<Edit>, writable: Boolean) =
    writable && fresh.isNotEmpty() &&
        project !in setOf(".home", ".projects") && pending.isBlank() &&
        board.all { it.status == "completed" } &&
        previous.none { old -> fresh.any { old.path.equals(it.path, true) } }

// Only explicit review can turn a proposed creation into a replacement. Pin
// the bytes displayed to the user, then compare them again inside apply().
internal fun ProjectFiles.forReview(edit: Edit): Edit {
    val current = readIfPresent(edit.path) ?: return edit
    if (edit.before == current) return edit
    require(clean(current) == current) { uiText("Dosyada olası gizli bilgi bulundu.") }
    return edit.copy(before = current)
}

internal fun Room.saveHint() = if (!project.startsWith("."))
    uiText("Yazma izni varsa çakışmayan değişiklikler otomatik kaydedilir. Son kaydı geri alabilirsiniz.")
else uiText("Dosyalar inceleyip onayladığınızda projeye kaydedilir.")
