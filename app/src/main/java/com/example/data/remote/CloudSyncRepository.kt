package com.example.data.remote

import android.content.Context
import android.util.Base64
import com.example.R
import com.example.data.crypto.CryptoManager
import com.example.data.model.CloudFileRecord
import com.example.data.model.FileCategory
import com.example.data.model.LocalFileItem
import com.example.data.model.SyncActivityLog
import com.example.data.model.UserProfile
import com.google.firebase.Firebase
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.auth.FirebaseUser
import com.google.firebase.auth.auth
import com.google.firebase.firestore.DocumentSnapshot
import com.google.firebase.firestore.FieldValue
import com.google.firebase.firestore.FirebaseFirestore
import com.google.firebase.firestore.FirebaseFirestoreException
import com.google.firebase.firestore.Query
import com.google.firebase.firestore.snapshots
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.emitAll
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.tasks.await
import java.io.File

class CloudSyncRepository(
    private val db: FirebaseFirestore,
    private val auth: FirebaseAuth = Firebase.auth,
    private val cryptoManager: CryptoManager = CryptoManager()
) {
    constructor(context: Context) : this(
        FirebaseFirestore.getInstance(
            context.applicationContext.getString(R.string.firestore_database_id)
        )
    )

    companion object {
        // Keep inline Base64 payload <= 500 KB raw (~667 KB base64) so document stays safely under Firestore 1 MB limit
        const val MAX_INLINE_PAYLOAD_BYTES = 500 * 1024L
    }

    private fun requireUserId(): String {
        return auth.currentUser?.uid
            ?: throw IllegalStateException("User must be signed in with Google before accessing Cloud Sync.")
    }

    fun observeUserProfile(userId: String): Flow<UserProfile?> = flow {
        val uid = requireUserId()
        check(uid == userId) { "User mismatch" }
        val docRef = db.collection("users").document(uid)
        emitAll(
            docRef.snapshots()
                .map { snapshot ->
                    snapshot.toObject(UserProfile::class.java, DocumentSnapshot.ServerTimestampBehavior.ESTIMATE)
                }
                .catch { error ->
                    val firestoreError = generateSequence(error) { it.cause }
                        .filterIsInstance<FirebaseFirestoreException>()
                        .firstOrNull()
                    if (firestoreError == null && error is CancellationException) throw error
                    val exceptionToLog = firestoreError ?: (error as? Exception)
                    if (exceptionToLog != null && auth.currentUser?.uid == uid) {
                        handleFirestoreError(exceptionToLog, OperationType.GET, docRef.path)
                    }
                    throw error
                }
        )
    }

    fun observeCloudFiles(userId: String): Flow<List<CloudFileRecord>> = flow {
        val uid = requireUserId()
        check(uid == userId) { "User mismatch" }
        val path = "users/$uid/cloudFiles"
        emitAll(
            db.collection("users").document(uid).collection("cloudFiles")
                .snapshots()
                .map { snapshot ->
                    snapshot.toObjects(CloudFileRecord::class.java, DocumentSnapshot.ServerTimestampBehavior.ESTIMATE)
                        .sortedByDescending { it.updatedAt?.toDate()?.time ?: 0L }
                }
                .catch { error ->
                    val firestoreError = generateSequence(error) { it.cause }
                        .filterIsInstance<FirebaseFirestoreException>()
                        .firstOrNull()
                    if (firestoreError == null && error is CancellationException) throw error
                    val exceptionToLog = firestoreError ?: (error as? Exception)
                    if (exceptionToLog != null && auth.currentUser?.uid == uid) {
                        handleFirestoreError(exceptionToLog, OperationType.LIST, path)
                    }
                    throw error
                }
        )
    }

    fun observeActivityLogs(userId: String): Flow<List<SyncActivityLog>> = flow {
        val uid = requireUserId()
        check(uid == userId) { "User mismatch" }
        val path = "users/$uid/activityLogs"
        emitAll(
            db.collection("users").document(uid).collection("activityLogs")
                .orderBy("createdAt", Query.Direction.DESCENDING)
                .limit(40)
                .snapshots()
                .map { snapshot ->
                    snapshot.toObjects(SyncActivityLog::class.java, DocumentSnapshot.ServerTimestampBehavior.ESTIMATE)
                }
                .catch { error ->
                    val firestoreError = generateSequence(error) { it.cause }
                        .filterIsInstance<FirebaseFirestoreException>()
                        .firstOrNull()
                    if (firestoreError == null && error is CancellationException) throw error
                    val exceptionToLog = firestoreError ?: (error as? Exception)
                    if (exceptionToLog != null && auth.currentUser?.uid == uid) {
                        handleFirestoreError(exceptionToLog, OperationType.LIST, path)
                    }
                    throw error
                }
        )
    }

    suspend fun ensureUserProfile(user: FirebaseUser): Result<Unit> {
        val uid = user.uid
        val path = "users/$uid"
        return try {
            val docRef = db.collection("users").document(uid)
            val existing = docRef.get().await()
            val safeName = (user.displayName?.takeIf { it.isNotBlank() } ?: "Priyansh User").take(80)
            val safeEmail = user.email?.takeIf { it.isNotBlank() }?.take(120)
            if (!existing.exists()) {
                val payload = mapOf(
                    "userId" to uid,
                    "displayName" to safeName,
                    "email" to safeEmail,
                    "syncEnabled" to true,
                    "cloudFileCount" to 0L,
                    "cloudBytesUsed" to 0L,
                    "createdAt" to FieldValue.serverTimestamp(),
                    "updatedAt" to FieldValue.serverTimestamp()
                ).filterValues { it != null }
                docRef.set(payload).await()
            } else {
                val updatePayload = mapOf(
                    "displayName" to safeName,
                    "email" to safeEmail,
                    "updatedAt" to FieldValue.serverTimestamp()
                ).filterValues { it != null }
                docRef.update(updatePayload).await()
            }
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.WRITE, path)
            Result.failure(e)
        }
    }

    suspend fun syncLocalFile(item: LocalFileItem, fileOnDisk: File): Result<CloudFileRecord> {
        var path = "users/${auth.currentUser?.uid ?: "unauthenticated"}/cloudFiles"
        return try {
            val uid = requireUserId()
            require(!item.directory && fileOnDisk.exists() && fileOnDisk.isFile) {
                "Only existing files can be uploaded to Cloud Sync."
            }

            val sizeBytes = fileOnDisk.length()
            val sha256 = cryptoManager.computeSha256(fileOnDisk)
            val canInline = sizeBytes <= MAX_INLINE_PAYLOAD_BYTES
            val encodedPayload = if (canInline) {
                Base64.encodeToString(fileOnDisk.readBytes(), Base64.NO_WRAP)
            } else {
                null
            }

            // Deterministic valid ID from relativePath so re-syncing updates the same cloud doc
            val docId = "file_" + cryptoManager.computeSha256Bytes(item.relativePath.toByteArray()).take(24)
            val docRef = db.collection("users").document(uid).collection("cloudFiles").document(docId)
            path = docRef.path

            val existing = docRef.get().await()
            val safeName = item.name.take(200)
            val safePath = item.relativePath.ifBlank { item.name }.take(500)
            val safeMime = item.mimeType.ifBlank { "application/octet-stream" }.take(120)

            if (!existing.exists()) {
                val payload = mapOf(
                    "userId" to uid,
                    "name" to safeName,
                    "relativePath" to safePath,
                    "mimeType" to safeMime,
                    "category" to item.category.name,
                    "sizeBytes" to sizeBytes,
                    "sha256" to sha256,
                    "encrypted" to item.encrypted,
                    "starred" to item.starred,
                    "folder" to false,
                    "hasPayload" to (encodedPayload != null),
                    "payloadBase64" to encodedPayload,
                    "createdAt" to FieldValue.serverTimestamp(),
                    "updatedAt" to FieldValue.serverTimestamp()
                ).filterValues { it != null }
                docRef.set(payload).await()
            } else {
                val updateMap = mutableMapOf<String, Any>(
                    "name" to safeName,
                    "relativePath" to safePath,
                    "mimeType" to safeMime,
                    "category" to item.category.name,
                    "sizeBytes" to sizeBytes,
                    "sha256" to sha256,
                    "encrypted" to item.encrypted,
                    "hasPayload" to (encodedPayload != null),
                    "updatedAt" to FieldValue.serverTimestamp()
                )
                if (encodedPayload != null) {
                    updateMap["payloadBase64"] = encodedPayload
                }
                docRef.update(updateMap).await()
            }

            refreshUserCloudStats(uid)
            logActivity(
                action = "UPLOAD",
                targetName = safeName,
                detail = if (encodedPayload != null) {
                    if (item.encrypted) "Synced encrypted vault file (${sizeBytes} B)" else "Synced file content (${sizeBytes} B)"
                } else {
                    "Synced metadata & SHA-256 index (${sizeBytes} B)"
                }
            )

            Result.success(
                CloudFileRecord(
                    id = docId,
                    userId = uid,
                    name = safeName,
                    relativePath = safePath,
                    mimeType = safeMime,
                    category = item.category.name,
                    sizeBytes = sizeBytes,
                    sha256 = sha256,
                    encrypted = item.encrypted,
                    starred = item.starred,
                    folder = false,
                    hasPayload = encodedPayload != null,
                    payloadBase64 = encodedPayload
                )
            )
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.WRITE, path)
            Result.failure(e)
        }
    }

    suspend fun downloadCloudFile(record: CloudFileRecord, destinationFile: File): Result<File> {
        val path = "users/${auth.currentUser?.uid ?: "unauthenticated"}/cloudFiles/${record.id}"
        return try {
            requireUserId()
            val base64 = record.payloadBase64
            require(record.hasPayload && !base64.isNullOrBlank()) {
                "This file exceeded the 500 KB inline cloud payload limit; only its metadata index is synced."
            }
            val bytes = Base64.decode(base64, Base64.DEFAULT)
            if (record.sha256.isNotBlank()) {
                val actualHash = cryptoManager.computeSha256Bytes(bytes)
                check(actualHash == record.sha256) {
                    "Integrity check failed: downloaded bytes do not match SHA-256 checksum."
                }
            }
            destinationFile.parentFile?.mkdirs()
            destinationFile.writeBytes(bytes)
            logActivity("DOWNLOAD", record.name, "Restored from Cloud Sync (${bytes.size} B)")
            Result.success(destinationFile)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.GET, path)
            Result.failure(e)
        }
    }

    suspend fun toggleCloudStar(fileId: String, starred: Boolean): Result<Unit> {
        var path = "users/${auth.currentUser?.uid ?: "unauthenticated"}/cloudFiles/$fileId"
        return try {
            val uid = requireUserId()
            require(fileId.isNotBlank())
            val docRef = db.collection("users").document(uid).collection("cloudFiles").document(fileId)
            path = docRef.path
            docRef.update(
                mapOf(
                    "starred" to starred,
                    "updatedAt" to FieldValue.serverTimestamp()
                )
            ).await()
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.UPDATE, path)
            Result.failure(e)
        }
    }

    suspend fun deleteCloudFile(fileId: String, fileName: String): Result<Unit> {
        var path = "users/${auth.currentUser?.uid ?: "unauthenticated"}/cloudFiles/$fileId"
        return try {
            val uid = requireUserId()
            require(fileId.isNotBlank())
            val docRef = db.collection("users").document(uid).collection("cloudFiles").document(fileId)
            path = docRef.path
            docRef.delete().await()
            refreshUserCloudStats(uid)
            logActivity("DELETE", fileName, "Removed from Cloud Sync")
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.DELETE, path)
            Result.failure(e)
        }
    }

    suspend fun updateSyncEnabled(enabled: Boolean): Result<Unit> {
        var path = "users/${auth.currentUser?.uid ?: "unauthenticated"}"
        return try {
            val uid = requireUserId()
            val docRef = db.collection("users").document(uid)
            path = docRef.path
            docRef.update(
                mapOf(
                    "syncEnabled" to enabled,
                    "updatedAt" to FieldValue.serverTimestamp()
                )
            ).await()
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.UPDATE, path)
            Result.failure(e)
        }
    }

    suspend fun logActivity(action: String, targetName: String, detail: String): Result<Unit> {
        var path = "users/${auth.currentUser?.uid ?: "unauthenticated"}/activityLogs"
        return try {
            val uid = requireUserId()
            val allowed = setOf("UPLOAD", "DOWNLOAD", "ENCRYPT", "DECRYPT", "DELETE", "RENAME", "ARCHIVE")
            val safeAction = if (action in allowed) action else "UPLOAD"
            val docRef = db.collection("users").document(uid).collection("activityLogs").document()
            path = docRef.path
            docRef.set(
                mapOf(
                    "userId" to uid,
                    "action" to safeAction,
                    "targetName" to targetName.ifBlank { "item" }.take(200),
                    "detail" to detail.take(300),
                    "createdAt" to FieldValue.serverTimestamp()
                )
            ).await()
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.CREATE, path)
            Result.failure(e)
        }
    }

    private suspend fun refreshUserCloudStats(uid: String) {
        val snap = db.collection("users").document(uid).collection("cloudFiles").get().await()
        val count = snap.size().toLong()
        val totalBytes = snap.documents.sumOf { doc ->
            (doc.get("sizeBytes") as? Number)?.toLong() ?: 0L
        }
        db.collection("users").document(uid).update(
            mapOf(
                "cloudFileCount" to count,
                "cloudBytesUsed" to totalBytes,
                "updatedAt" to FieldValue.serverTimestamp()
            )
        ).await()
    }
}
