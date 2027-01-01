package com.modelstudio.mobile.studio

import java.io.File
import java.util.Base64

/** Immutable Android ARM64 distribution and Q4_K_M weights. No model is distributed in the APK. */
internal object OfflineModel {
    val entries = mapOf(
        "libggml-base.so" to "27a4c3e8c8611c968f1f9ef466bf43dcb0b6905e2d60f23f29aaa5935df379bc",
        "libggml-cpu-android_armv8.0_1.so" to "de4005a58231665f30b01b014cd0602d00f34009c441126eeab3e5e9c86252cc",
        "libggml-cpu-android_armv8.2_1.so" to "280b67139a6bd1ecef759be2f05486770debfa5ae3153a695da5d34c90081009",
        "libggml-cpu-android_armv8.2_2.so" to "bd21461a167dad9334e09a969ed96207afa0b2b858e41502424d23a14c244584",
        "libggml-cpu-android_armv8.6_1.so" to "29d758cd5bba3828072eedb3ce56be2364c1ee6226df704e222b99966262be00",
        "libggml-cpu-android_armv9.0_1.so" to "991dc7f78083d24c1ddf8ca53664bc768413a54e40204018f813f4466cb15f89",
        "libggml-cpu-android_armv9.2_1.so" to "e1a425bb34f606942c35e10dc69300449e8852e5e4b32fa9e738dc65918bd2ff",
        "libggml-cpu-android_armv9.2_2.so" to "55ef1dce019de9255986038918ee38e8badc9aca43a378f90cd548b336fa976a",
        "libggml.so" to "9e6e4fd01ee2d104df5acac5384ac9f9ac38a99138b38b228f64eccceb769b7b",
        "libllama-common.so" to "02bae0344e2551f92b7104f6ccc420deae006bdd535ff2a0b8a4fde4053316e9",
        "libllama-completion-impl.so" to "148c16ce279f81f33d5862504ab2c421eed6a83788d593968430144fa2c5cbb8",
        "libllama.so" to "e7829d585d32c353468ab9ef257d19ca630e3072f2942a604d76bb863076da35",
        "llama-completion" to "3b4f924f5cfc4ada1924c017ff615d55195b5d7acf674a813ac1842bec7497b3",
    )

    fun pin(hex: String): String {
        require(hex.matches(Regex("[0-9a-f]{64}")))
        return Base64.getEncoder().encodeToString(ByteArray(32) { i -> hex.substring(2 * i, 2 * i + 2).toInt(16).toByte() })
    }

    val runtime = Archive(
        "https://github.com/ggml-org/llama.cpp/releases/download/b13810/llama-b13810-bin-android-arm64.tar.gz",
        pin("eda16e58406afdc6c3ebe05434d0e71c6e27d69535b3007681fda01e71cbac85"),
        entries.keys.associateBy { "llama-b13810/$it" }, 89_264_592, "SHA-256",
    )
    val model = Archive(
        "https://huggingface.co/Qwen/Qwen2.5-0.5B-Instruct-GGUF/resolve/9217f5db79a29953eb74d5343926648285ec7e67/qwen2.5-0.5b-instruct-q4_k_m.gguf",
        pin("74a4da8c9fdbcd15bd1f6d01d621410d31c6fc00986f5eb687824e7b93d7a9db"),
        emptyMap(), 491_400_032, "SHA-256",
    )

    fun arguments(weights: File, question: File) = listOf(
        "-m", weights.absolutePath, "-f", question.absolutePath, "--conversation", "--single-turn", "--no-escape",
        "--simple-io", "--offline", "--no-display-prompt", "--no-perf", "--log-verbosity", "0",
        "-ngl", "0", "-t", "2", "-c", "4096", "-n", "384", "--temp", "0.35",
    )
}
