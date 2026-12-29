package com.melodynotation.android.bridge

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

@Serializable
data class SyncProject(
    @SerialName("project_id") val projectId: String,
    val name: String,
)

@Serializable
data class SyncBackup(
    @SerialName("revision_id") val revisionId: String,
    val name: String,
    val created: String,
)

@Serializable
data class SyncReport(
    val enabled: Boolean = false,
    val folder: String = "",
    @SerialName("project_id") val projectId: String = "",
    val status: String = "disabled",
    val pending: Int = 0,
    val message: String = "",
    val token: String = "",
    val added: List<String> = emptyList(),
    val changed: List<String> = emptyList(),
    val deleted: List<String> = emptyList(),
    @SerialName("directory_added") val directoriesAdded: List<String> = emptyList(),
    @SerialName("directory_deleted") val directoriesDeleted: List<String> = emptyList(),
    val conflicts: List<String> = emptyList(),
    @SerialName("revision_id") val revisionId: String = "",
    @SerialName("incoming_id") val incomingId: String = "",
    val backup: String = "",
    val projects: List<SyncProject> = emptyList(),
    val backups: List<SyncBackup> = emptyList(),
) {
    val reviewable: Boolean get() = token.isNotBlank() && status in setOf("incoming", "merge", "conflict", "restore")
}
