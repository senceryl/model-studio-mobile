package com.modelstudio.mobile.engine

import kotlinx.serialization.Serializable

@Serializable
enum class HookEvent {
    PRE_TURN,
    POST_EDIT,
    PRE_COMMIT,
    ON_ERROR,
}

@Serializable
enum class PluginPermission {
    READ_WORKSPACE,
    WRITE_WORKSPACE,
    SHELL,
    NETWORK,
}

@Serializable
data class HookRule(
    val id: String,
    val event: HookEvent,
    val command: String,
    val description: String = "",
    val enabled: Boolean = true,
    val timeoutSec: Int = 30,
)

@Serializable
data class PluginManifest(
    val id: String,
    val name: String,
    val version: String,
    val description: String = "",
    val permissions: List<PluginPermission> = emptyList(),
    val hooks: List<HookRule> = emptyList(),
    val enabled: Boolean = true,
)

object PluginManifestValidator {
    private val idPattern = Regex("[a-z0-9][a-z0-9._-]{1,63}")
    private val semverPattern = Regex("\\d+\\.\\d+\\.\\d+(?:-[A-Za-z0-9.-]+)?")

    fun validate(manifest: PluginManifest): List<String> {
        val issues = mutableListOf<String>()
        if (!idPattern.matches(manifest.id)) {
            issues.add("Invalid plugin id: '${manifest.id}'")
        }
        if (manifest.name.isBlank() || manifest.name.length > 80) {
            issues.add("Plugin name must be 1..80 characters")
        }
        if (!semverPattern.matches(manifest.version)) {
            issues.add("Plugin version must follow semver: '${manifest.version}'")
        }
        val seenHookIds = mutableSetOf<String>()
        for (hook in manifest.hooks) {
            if (hook.id.isBlank() || !seenHookIds.add(hook.id)) {
                issues.add("Duplicate or blank hook id: '${hook.id}'")
            }
            if (hook.command.isBlank() || hook.command.length > 512) {
                issues.add("Hook '${hook.id}' command must be 1..512 characters")
            }
            if (hook.timeoutSec !in 1..300) {
                issues.add("Hook '${hook.id}' timeout must be 1..300 seconds")
            }
            if (PluginPermission.SHELL !in manifest.permissions) {
                issues.add("Hook '${hook.id}' requires SHELL permission in manifest")
            }
        }
        return issues
    }
}
