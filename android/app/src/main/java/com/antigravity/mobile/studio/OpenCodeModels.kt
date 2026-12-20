package com.antigravity.mobile.studio

// Public model IDs and variants reported by the pinned OpenCode 1.19.6 CLI.
// Only Chat Completions models with direct reasoningEffort mapping can use the API.
internal data class OpenCodeModel(val efforts: List<String>, val images: Boolean, val api: Boolean)
internal val openCodeCatalog = mapOf(
    "opencode/amazon-ergo-1.0" to OpenCodeModel(listOf("low", "medium", "high", "xhigh", "max"), false, true),
    "opencode/big-pickle" to OpenCodeModel(listOf(), false, false),
    "opencode/deepseek-v4-pro" to OpenCodeModel(listOf("high", "max"), false, true),
    "opencode/deepseek-v4.1-flash" to OpenCodeModel(listOf("low", "high", "max"), true, true),
    "opencode/deepseek-v4.1-flash-fast" to OpenCodeModel(listOf("low", "high", "max"), true, true),
    "opencode/deepseek-v4.1-flash-free" to OpenCodeModel(listOf("low", "high", "max"), true, false),
    "opencode/deepseek-v4.1-flash-ultra-fast" to OpenCodeModel(listOf("low", "high", "max"), true, true),
    "opencode/flint-v1.1-free" to OpenCodeModel(listOf(), false, false),
    "opencode/glm-5.3" to OpenCodeModel(listOf("low", "high", "max"), false, true),
    "opencode/glm-5.3-fast" to OpenCodeModel(listOf("low", "high", "max"), false, true),
    "opencode/glm-5.3-flash" to OpenCodeModel(listOf("low", "high", "max"), true, true),
    "opencode/hy4" to OpenCodeModel(listOf("none", "high"), true, true),
    "opencode/hy4-flash-free" to OpenCodeModel(listOf("none", "high"), true, false),
    "opencode/iceman-free" to OpenCodeModel(listOf(), false, false),
    "opencode/kimi-k3" to OpenCodeModel(listOf("low", "high", "max"), true, true),
    "opencode/kimi-k3.1-pro" to OpenCodeModel(listOf("low", "high", "max"), true, true),
    "opencode/kimi-k3.1-pro-fast" to OpenCodeModel(listOf("low", "high", "max"), true, true),
    "opencode/mimo-v2.6-flash-free" to OpenCodeModel(listOf(), true, false),
    "opencode/minimax-m2.5" to OpenCodeModel(listOf(), false, true),
    "opencode/minimax-m2.7" to OpenCodeModel(listOf(), false, true),
    "opencode/minimax-m3.1-flash" to OpenCodeModel(listOf("low", "medium", "high", "xhigh", "max"), true, true),
    "opencode/muse-ember-1.1-free" to OpenCodeModel(listOf("minimal", "low", "medium", "high", "xhigh", "max"), true, false),
    "opencode/nemotron-3.5-lightning-free" to OpenCodeModel(listOf(), false, false),
    "opencode/nemotron-3.5-super-vl" to OpenCodeModel(listOf("low", "medium", "high"), true, true),
    "opencode/nemotron-3.5-super-vl-free" to OpenCodeModel(listOf("none", "minimal", "low", "medium", "high", "xhigh"), true, false),
    "opencode/qwen3.8-max" to OpenCodeModel(listOf("low", "medium", "xhigh"), true, true),
    "opencode/qwen3.8-omni-flash" to OpenCodeModel(listOf("none", "low", "medium", "xhigh"), true, true),
    "opencode/subq-savant-1.4-free" to OpenCodeModel(listOf("low", "high", "max"), true, false),
)
