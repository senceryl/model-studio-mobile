package com.modelstudio.mobile.data

import kotlinx.serialization.Serializable

@Serializable
data class AttachedImage(
    val id: String,
    val displayName: String,
    val mimeType: String,
    val base64Data: String,
    @kotlinx.serialization.Transient val previewBytes: ByteArray = ByteArray(0),
)

@Serializable
data class AttachedFile(
    val id: String,
    val displayName: String,
    val mimeType: String,
    val localPath: String,
    val sizeBytes: Long,
    val isImage: Boolean = false,
)

@Serializable
data class QueuedPromptItem(
    val id: String,
    val text: String,
    val images: List<AttachedImage> = emptyList(),
    val files: List<AttachedFile> = emptyList(),
    val createdAtMs: Long = System.currentTimeMillis(),
    val providerId: String = "",
    val sessionId: String? = null,
    val needsReview: Boolean = false,
)
