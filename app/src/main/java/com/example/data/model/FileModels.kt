package com.example.data.model

import androidx.annotation.Keep
import com.google.firebase.Timestamp
import com.google.firebase.firestore.DocumentId
import com.google.firebase.firestore.IgnoreExtraProperties
import com.google.firebase.firestore.ServerTimestamp

enum class FileCategory(val label: String) {
    DOCUMENT("Documents"),
    IMAGE("Images"),
    VIDEO("Videos"),
    AUDIO("Audio"),
    ARCHIVE("Archives"),
    VAULT("Encrypted"),
    OTHER("Other");

    companion object {
        fun fromRaw(raw: String?): FileCategory =
            entries.firstOrNull { it.name == raw } ?: OTHER
    }
}

enum class SortField(val label: String) {
    NAME("Name"),
    DATE("Date Modified"),
    SIZE("Size"),
    TYPE("Type")
}

enum class ViewMode {
    LIST,
    GRID
}

enum class ThemeMode(val label: String) {
    SYSTEM("System"),
    LIGHT("Light"),
    DARK("Dark")
}

data class LocalFileItem(
    val name: String,
    val absolutePath: String,
    val relativePath: String,
    val directory: Boolean,
    val sizeBytes: Long,
    val lastModifiedMs: Long,
    val mimeType: String,
    val category: FileCategory,
    val encrypted: Boolean,
    val starred: Boolean,
    val synced: Boolean,
    val inTrash: Boolean = false
)

data class SafTreeBookmark(
    val uriString: String,
    val displayName: String
)

data class SafDocumentEntry(
    val documentId: String,
    val uriString: String,
    val name: String,
    val mimeType: String,
    val sizeBytes: Long,
    val lastModifiedMs: Long,
    val directory: Boolean
)

data class StorageSummary(
    val totalWorkspaceBytes: Long = 0L,
    val documentsBytes: Long = 0L,
    val mediaBytes: Long = 0L,
    val vaultBytes: Long = 0L,
    val archivesBytes: Long = 0L,
    val trashBytes: Long = 0L,
    val otherBytes: Long = 0L,
    val fileCount: Int = 0,
    val folderCount: Int = 0,
    val vaultCount: Int = 0,
    val trashCount: Int = 0
) {
    val totalAllBytes: Long
        get() = totalWorkspaceBytes + vaultBytes + trashBytes
}

@Keep
@IgnoreExtraProperties
data class UserProfile(
    @DocumentId val id: String = "",
    val userId: String = "",
    val displayName: String = "",
    val email: String? = null,
    val syncEnabled: Boolean = true,
    val cloudFileCount: Long = 0L,
    val cloudBytesUsed: Long = 0L,
    @ServerTimestamp val createdAt: Timestamp? = null,
    @ServerTimestamp val updatedAt: Timestamp? = null
)

@Keep
@IgnoreExtraProperties
data class CloudFileRecord(
    @DocumentId val id: String = "",
    val userId: String = "",
    val name: String = "",
    val relativePath: String = "",
    val mimeType: String = "application/octet-stream",
    val category: String = FileCategory.OTHER.name,
    val sizeBytes: Long = 0L,
    val sha256: String = "",
    val encrypted: Boolean = false,
    val starred: Boolean = false,
    val folder: Boolean = false,
    val hasPayload: Boolean = false,
    val payloadBase64: String? = null,
    @ServerTimestamp val createdAt: Timestamp? = null,
    @ServerTimestamp val updatedAt: Timestamp? = null
)

@Keep
@IgnoreExtraProperties
data class SyncActivityLog(
    @DocumentId val id: String = "",
    val userId: String = "",
    val action: String = "UPLOAD",
    val targetName: String = "",
    val detail: String = "",
    @ServerTimestamp val createdAt: Timestamp? = null
)

sealed interface UiState<out T> {
    data object Loading : UiState<Nothing>
    data class Success<T>(val data: T) : UiState<T>
    data class Error(val message: String) : UiState<Nothing>
}
