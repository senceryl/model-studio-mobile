package com.modelstudio.mobile.engine

data class TaskNode(val id: String, val dependencies: List<String>)

/** Validate both newly generated plans and persisted boards before starting workers. */
class TaskGraph(private val nodes: List<TaskNode>) {
    init {
        require(nodes.size <= 8 && nodes.map { it.id }.distinct().size == nodes.size)
        val done = mutableSetOf<String>()
        while (done.size < nodes.size) {
            val next = ready(done, emptySet())
            require(next.isNotEmpty()) { "Missing dependency or cycle" }
            done.addAll(next)
        }
    }

    fun ready(done: Set<String>, excluded: Set<String>): List<String> =
        nodes.filter { it.id !in done && it.id !in excluded && done.containsAll(it.dependencies) }.map { it.id }
}

data class DeviceBudget(
    val lowMemory: Boolean,
    val powerSave: Boolean,
    val thermalPressure: Boolean,
    val processors: Int,
) {
    val workers: Int get() = if (lowMemory || powerSave || thermalPressure || processors < 4) 1 else 2
}
