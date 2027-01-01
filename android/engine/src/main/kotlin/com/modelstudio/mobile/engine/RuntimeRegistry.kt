package com.modelstudio.mobile.engine

// Adapted from And-Code (MIT), see THIRD_PARTY_NOTICES.md.
data class RuntimeCapabilities(
    val permissions: Boolean = false,
    val toolEvents: Boolean = false,
    val resume: Boolean = false,
    val fileEditing: Boolean = false,
    val acceptsImages: Boolean = false,
    val requiresHistory: Boolean = false,
)

enum class Transport { ACP, CLI, API, TEAM }

data class RuntimeTarget(val id: String, val transport: Transport, val capabilities: RuntimeCapabilities)

class RuntimeRegistry(targets: List<RuntimeTarget>) {
    private val index = targets.associateBy { it.id to it.transport }
    init {
        require(index.size == targets.size && targets.none { it.id.isBlank() })
    }

    fun resolve(id: String, api: Boolean = false): RuntimeTarget {
        val mode = when {
            api -> Transport.API
            id == "agy" -> Transport.ACP
            id == "team" -> Transport.TEAM
            else -> Transport.CLI
        }
        return index.getValue(id to mode)
    }

    companion object {
        val studio = RuntimeRegistry(buildList {
            add(RuntimeTarget("agy", Transport.ACP, RuntimeCapabilities(
                permissions = true, toolEvents = true, resume = true, fileEditing = true, acceptsImages = true)))
            add(RuntimeTarget("team", Transport.TEAM, RuntimeCapabilities(resume = true)))
            for (id in listOf("codex", "claude", "opencode")) {
                add(RuntimeTarget(id, Transport.CLI, RuntimeCapabilities(
                    toolEvents = true, resume = id != "opencode", fileEditing = true,
                    acceptsImages = id != "opencode", requiresHistory = id == "opencode")))
                add(RuntimeTarget(id, Transport.API, RuntimeCapabilities(
                    acceptsImages = true, requiresHistory = true)))
            }
        })
    }
}
