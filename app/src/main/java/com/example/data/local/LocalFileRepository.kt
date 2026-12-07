package com.example.data.local

import android.content.Context
import android.net.Uri
import android.provider.DocumentsContract
import android.provider.OpenableColumns
import android.webkit.MimeTypeMap
import androidx.core.content.FileProvider
import com.example.data.crypto.CryptoManager
import com.example.data.model.FileCategory
import com.example.data.model.LocalFileItem
import com.example.data.model.SafDocumentEntry
import com.example.data.model.StorageSummary
import java.io.BufferedInputStream
import java.io.BufferedOutputStream
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream

class LocalFileRepository(
    private val context: Context,
    private val cryptoManager: CryptoManager = CryptoManager()
) {
    val workspaceRoot: File = File(context.filesDir, "workspace").apply { mkdirs() }
    val vaultRoot: File = File(context.filesDir, "vault").apply { mkdirs() }
    val trashRoot: File = File(context.filesDir, "trash").apply { mkdirs() }
    val sharedCacheDir: File = File(context.cacheDir, "shared").apply { mkdirs() }

    init {
        // Ensure clean base workspace directories exist
        listOf("Documents", "Downloads", "Media").forEach { dirName ->
            File(workspaceRoot, dirName).apply { if (!exists()) mkdirs() }
        }
    }

    private fun resolveSafeChild(root: File, relativePath: String): File {
        val clean = relativePath.trim('/').replace("\\", "/")
        val target = if (clean.isEmpty()) root else File(root, clean)
        val rootCanonical = root.canonicalPath
        val targetCanonical = target.canonicalPath
        require(targetCanonical == rootCanonical || targetCanonical.startsWith(rootCanonical + File.separator)) {
            "Path traversal blocked."
        }
        return target
    }

    private fun sanitizeFileName(rawName: String): String {
        val cleaned = rawName.trim().replace(Regex("[/\\\\:*?\"<>|\\x00-\\x1F]"), "_")
        require(cleaned.isNotBlank() && cleaned != "." && cleaned != "..") {
            "Invalid file or folder name."
        }
        return cleaned.take(180)
    }

    private fun uniqueTargetFile(parentDir: File, desiredName: String): File {
        var candidate = File(parentDir, desiredName)
        if (!candidate.exists()) return candidate
        val dotIndex = desiredName.lastIndexOf('.')
        val base = if (dotIndex > 0) desiredName.substring(0, dotIndex) else desiredName
        val ext = if (dotIndex > 0) desiredName.substring(dotIndex) else ""
        var index = 1
        while (candidate.exists()) {
            candidate = File(parentDir, "$base ($index)$ext")
            index++
        }
        return candidate
    }

    fun listDirectory(
        relativePath: String,
        showHidden: Boolean,
        starredPaths: Set<String>,
        syncedRelPaths: Set<String>
    ): List<LocalFileItem> {
        val dir = resolveSafeChild(workspaceRoot, relativePath)
        if (!dir.exists() || !dir.isDirectory) return emptyList()
        val children = dir.listFiles() ?: return emptyList()
        return children
            .filter { showHidden || !it.name.startsWith(".") }
            .map { file -> toLocalFileItem(file, workspaceRoot, starredPaths, syncedRelPaths, inTrash = false) }
    }

    fun listVaultFiles(
        starredPaths: Set<String>,
        syncedRelPaths: Set<String>
    ): List<LocalFileItem> {
        val children = vaultRoot.listFiles() ?: return emptyList()
        return children
            .filter { it.isFile }
            .map { file -> toLocalFileItem(file, vaultRoot, starredPaths, syncedRelPaths, inTrash = false, forceVaultPrefix = true) }
    }

    fun listTrashFiles(): List<LocalFileItem> {
        val children = trashRoot.listFiles() ?: return emptyList()
        return children.map { file ->
            toLocalFileItem(file, trashRoot, emptySet(), emptySet(), inTrash = true)
        }
    }

    fun searchAllWorkspace(
        query: String,
        category: FileCategory?,
        showHidden: Boolean,
        starredPaths: Set<String>,
        syncedRelPaths: Set<String>
    ): List<LocalFileItem> {
        val normalizedQuery = query.trim().lowercase()
        val results = mutableListOf<LocalFileItem>()
        workspaceRoot.walkTopDown()
            .onEnter { dir -> showHidden || !dir.name.startsWith(".") }
            .forEach { file ->
                if (file == workspaceRoot) return@forEach
                if (!showHidden && file.name.startsWith(".")) return@forEach
                val item = toLocalFileItem(file, workspaceRoot, starredPaths, syncedRelPaths, inTrash = false)
                val matchesQuery = normalizedQuery.isEmpty() || item.name.lowercase().contains(normalizedQuery)
                val matchesCategory = category == null || item.category == category
                if (matchesQuery && matchesCategory) {
                    results.add(item)
                }
            }
        return results
    }

    fun listRecentFiles(
        recentAbsolutePaths: List<String>,
        starredPaths: Set<String>,
        syncedRelPaths: Set<String>
    ): List<LocalFileItem> {
        return recentAbsolutePaths.mapNotNull { abs ->
            val file = File(abs)
            if (!file.exists() || !file.isFile) return@mapNotNull null
            val canonical = file.canonicalPath
            when {
                canonical.startsWith(workspaceRoot.canonicalPath + File.separator) ->
                    toLocalFileItem(file, workspaceRoot, starredPaths, syncedRelPaths, inTrash = false)
                canonical.startsWith(vaultRoot.canonicalPath + File.separator) ->
                    toLocalFileItem(file, vaultRoot, starredPaths, syncedRelPaths, inTrash = false, forceVaultPrefix = true)
                else -> null
            }
        }
    }

    fun listStarredFiles(
        starredPaths: Set<String>,
        syncedRelPaths: Set<String>
    ): List<LocalFileItem> {
        val results = mutableListOf<LocalFileItem>()
        workspaceRoot.walkTopDown().forEach { file ->
            if (file == workspaceRoot) return@forEach
            val rel = relativeToRoot(file, workspaceRoot)
            if (rel in starredPaths) {
                results.add(toLocalFileItem(file, workspaceRoot, starredPaths, syncedRelPaths, inTrash = false))
            }
        }
        vaultRoot.listFiles()?.forEach { file ->
            val rel = "Vault/${file.name}"
            if (rel in starredPaths) {
                results.add(toLocalFileItem(file, vaultRoot, starredPaths, syncedRelPaths, inTrash = false, forceVaultPrefix = true))
            }
        }
        return results
    }

    private fun toLocalFileItem(
        file: File,
        root: File,
        starredPaths: Set<String>,
        syncedRelPaths: Set<String>,
        inTrash: Boolean,
        forceVaultPrefix: Boolean = false
    ): LocalFileItem {
        val rawRel = relativeToRoot(file, root)
        val relPath = if (forceVaultPrefix) "Vault/$rawRel" else rawRel
        val isDir = file.isDirectory
        val isEncrypted = file.name.endsWith(CryptoManager.VAULT_EXTENSION, ignoreCase = true) ||
            (!isDir && cryptoManager.inspectEncryptedFile(file) != com.example.data.crypto.EncryptionScheme.NONE)
        val mime = if (isDir) "inode/directory" else detectMimeType(file.name)
        val cat = when {
            isDir -> FileCategory.OTHER
            isEncrypted -> FileCategory.VAULT
            else -> classifyCategory(file.name, mime)
        }
        val size = if (isDir) (file.listFiles()?.size?.toLong() ?: 0L) else file.length()
        return LocalFileItem(
            name = file.name,
            absolutePath = file.canonicalPath,
            relativePath = relPath,
            directory = isDir,
            sizeBytes = size,
            lastModifiedMs = file.lastModified(),
            mimeType = mime,
            category = cat,
            encrypted = isEncrypted,
            starred = relPath in starredPaths,
            synced = relPath in syncedRelPaths,
            inTrash = inTrash
        )
    }

    private fun relativeToRoot(file: File, root: File): String {
        val rootPath = root.canonicalPath
        val filePath = file.canonicalPath
        return if (filePath == rootPath) "" else filePath.removePrefix(rootPath).trimStart(File.separatorChar).replace(File.separatorChar, '/')
    }

    fun createFolder(parentRelPath: String, name: String): File {
        val safeName = sanitizeFileName(name)
        val parent = resolveSafeChild(workspaceRoot, parentRelPath)
        val target = uniqueTargetFile(parent, safeName)
        check(target.mkdirs()) { "Unable to create folder $safeName" }
        return target
    }

    fun createTextFile(parentRelPath: String, name: String, content: String): File {
        val safeName = sanitizeFileName(name)
        val parent = resolveSafeChild(workspaceRoot, parentRelPath)
        val target = uniqueTargetFile(parent, safeName)
        target.writeText(content)
        return target
    }

    fun readTextFile(file: File, maxBytes: Int = 256 * 1024): String {
        require(file.exists() && file.isFile) { "File not found." }
        val bytes = file.inputStream().use { input ->
            val buf = ByteArray(maxBytes)
            val read = input.read(buf)
            if (read <= 0) ByteArray(0) else buf.copyOf(read)
        }
        return bytes.toString(Charsets.UTF_8)
    }

    fun writeTextFile(file: File, content: String) {
        require(file.exists() && file.isFile) { "File not found." }
        file.writeText(content)
    }

    fun renameFile(file: File, newName: String): File {
        val safeName = sanitizeFileName(newName)
        val parent = file.parentFile ?: error("Missing parent directory.")
        val target = File(parent, safeName)
        require(!target.exists()) { "A file or folder named '$safeName' already exists." }
        check(file.renameTo(target)) { "Failed to rename ${file.name}" }
        return target
    }

    fun copyFile(source: File, targetRelDir: String): File {
        val destDir = resolveSafeChild(workspaceRoot, targetRelDir)
        val target = uniqueTargetFile(destDir, source.name)
        source.copyRecursively(target, overwrite = false)
        return target
    }

    fun moveFile(source: File, targetRelDir: String): File {
        val destDir = resolveSafeChild(workspaceRoot, targetRelDir)
        val target = uniqueTargetFile(destDir, source.name)
        if (source.canonicalPath == target.canonicalPath) return source
        if (!source.renameTo(target)) {
            source.copyRecursively(target, overwrite = false)
            source.deleteRecursively()
        }
        return target
    }

    fun moveToTrash(file: File): File {
        val target = uniqueTargetFile(trashRoot, file.name)
        if (!file.renameTo(target)) {
            file.copyRecursively(target, overwrite = false)
            file.deleteRecursively()
        }
        return target
    }

    fun restoreFromTrash(trashFile: File, targetRelDir: String = "Documents"): File {
        val destDir = resolveSafeChild(workspaceRoot, targetRelDir)
        val target = uniqueTargetFile(destDir, trashFile.name)
        if (!trashFile.renameTo(target)) {
            trashFile.copyRecursively(target, overwrite = false)
            trashFile.deleteRecursively()
        }
        return target
    }

    fun deletePermanently(file: File) {
        if (file.exists()) {
            file.deleteRecursively()
        }
    }

    fun emptyTrash(): Int {
        val files = trashRoot.listFiles() ?: return 0
        var count = 0
        files.forEach {
            if (it.deleteRecursively()) count++
        }
        return count
    }

    fun clearSharedCache(): Long {
        val files = sharedCacheDir.listFiles() ?: return 0L
        var freed = 0L
        files.forEach {
            freed += computeFileSizeRecursive(it)
            it.deleteRecursively()
        }
        return freed
    }

    fun importUri(uri: Uri, targetRelDir: String): File {
        val resolver = context.contentResolver
        val displayName = queryDisplayName(uri) ?: "imported_${System.currentTimeMillis()}"
        val safeName = sanitizeFileName(displayName)
        val destDir = resolveSafeChild(workspaceRoot, targetRelDir)
        val target = uniqueTargetFile(destDir, safeName)
        resolver.openInputStream(uri)?.use { input ->
            FileOutputStream(target).use { output ->
                input.copyTo(output)
            }
        } ?: error("Unable to open selected file.")
        return target
    }

    fun exportToUri(sourceFile: File, targetUri: Uri) {
        context.contentResolver.openOutputStream(targetUri)?.use { output ->
            FileInputStream(sourceFile).use { input ->
                input.copyTo(output)
            }
        } ?: error("Unable to write to selected destination.")
    }

    fun encryptToVault(sourceFile: File, passphrase: String?, deleteOriginal: Boolean): File {
        val targetName = if (sourceFile.name.endsWith(CryptoManager.VAULT_EXTENSION)) {
            sourceFile.name
        } else {
            sourceFile.name + CryptoManager.VAULT_EXTENSION
        }
        val target = uniqueTargetFile(vaultRoot, targetName)
        cryptoManager.encryptFile(sourceFile, target, passphrase)
        if (deleteOriginal && target.exists() && target.length() > 0) {
            sourceFile.delete()
        }
        return target
    }

    fun decryptFromVault(vaultFile: File, targetRelDir: String, passphrase: String?): File {
        val plainName = vaultFile.name.removeSuffix(CryptoManager.VAULT_EXTENSION)
            .ifBlank { "decrypted_${System.currentTimeMillis()}" }
        val destDir = resolveSafeChild(workspaceRoot, targetRelDir)
        val target = uniqueTargetFile(destDir, plainName)
        cryptoManager.decryptFile(vaultFile, target, passphrase)
        return target
    }

    fun decryptToTempBytes(vaultFile: File, passphrase: String?): ByteArray {
        return cryptoManager.decryptBytes(vaultFile.readBytes(), passphrase)
    }

    fun compressToZip(files: List<File>, targetRelDir: String, zipName: String): File {
        val safeBase = sanitizeFileName(zipName)
        val finalName = if (safeBase.endsWith(".zip", ignoreCase = true)) safeBase else "$safeBase.zip"
        val destDir = resolveSafeChild(workspaceRoot, targetRelDir)
        val targetZip = uniqueTargetFile(destDir, finalName)

        ZipOutputStream(BufferedOutputStream(FileOutputStream(targetZip))).use { zos ->
            files.forEach { file ->
                if (file.exists()) {
                    addToZip(zos, file, file.name)
                }
            }
        }
        return targetZip
    }

    private fun addToZip(zos: ZipOutputStream, file: File, entryPath: String) {
        if (file.isDirectory) {
            val dirEntry = if (entryPath.endsWith("/")) entryPath else "$entryPath/"
            zos.putNextEntry(ZipEntry(dirEntry))
            zos.closeEntry()
            file.listFiles()?.forEach { child ->
                addToZip(zos, child, "$entryPath/${child.name}")
            }
        } else {
            zos.putNextEntry(ZipEntry(entryPath))
            BufferedInputStream(FileInputStream(file)).use { bis ->
                bis.copyTo(zos)
            }
            zos.closeEntry()
        }
    }

    fun extractZip(zipFile: File, targetRelDir: String): File {
        val baseDir = resolveSafeChild(workspaceRoot, targetRelDir)
        val folderName = sanitizeFileName(zipFile.nameWithoutExtension.ifBlank { "Extracted" })
        val destRoot = uniqueTargetFile(baseDir, folderName).apply { mkdirs() }
        val destCanonical = destRoot.canonicalPath

        ZipInputStream(BufferedInputStream(FileInputStream(zipFile))).use { zis ->
            var entry = zis.nextEntry
            while (entry != null) {
                val outFile = File(destRoot, entry.name)
                val outCanonical = outFile.canonicalPath
                // Zip Slip protection
                require(outCanonical.startsWith(destCanonical + File.separator) || outCanonical == destCanonical) {
                    "Blocked unsafe zip entry: ${entry.name}"
                }
                if (entry.isDirectory) {
                    outFile.mkdirs()
                } else {
                    outFile.parentFile?.mkdirs()
                    FileOutputStream(outFile).use { fos -> zis.copyTo(fos) }
                }
                zis.closeEntry()
                entry = zis.nextEntry
            }
        }
        return destRoot
    }

    fun createShareUri(file: File): Uri {
        val target = if (file.canonicalPath.startsWith(workspaceRoot.canonicalPath)) {
            file
        } else {
            val copy = uniqueTargetFile(sharedCacheDir, file.name)
            file.copyTo(copy, overwrite = true)
            copy
        }
        return FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", target)
    }

    fun computeStorageSummary(): StorageSummary {
        var docs = 0L
        var media = 0L
        var archives = 0L
        var other = 0L
        var filesCount = 0
        var foldersCount = 0

        workspaceRoot.walkTopDown().forEach { f ->
            if (f == workspaceRoot) return@forEach
            if (f.isDirectory) {
                foldersCount++
            } else {
                filesCount++
                val size = f.length()
                when (classifyCategory(f.name, detectMimeType(f.name))) {
                    FileCategory.DOCUMENT -> docs += size
                    FileCategory.IMAGE, FileCategory.VIDEO, FileCategory.AUDIO -> media += size
                    FileCategory.ARCHIVE -> archives += size
                    FileCategory.VAULT, FileCategory.OTHER -> other += size
                }
            }
        }

        val vaultFiles = vaultRoot.listFiles()?.filter { it.isFile }.orEmpty()
        val vaultBytes = vaultFiles.sumOf { it.length() }

        val trashFiles = trashRoot.listFiles().orEmpty()
        val trashBytes = trashFiles.sumOf { computeFileSizeRecursive(it) }

        return StorageSummary(
            totalWorkspaceBytes = docs + media + archives + other,
            documentsBytes = docs,
            mediaBytes = media,
            vaultBytes = vaultBytes,
            archivesBytes = archives,
            trashBytes = trashBytes,
            otherBytes = other,
            fileCount = filesCount,
            folderCount = foldersCount,
            vaultCount = vaultFiles.size,
            trashCount = trashFiles.size
        )
    }

    private fun computeFileSizeRecursive(file: File): Long {
        if (!file.exists()) return 0L
        if (file.isFile) return file.length()
        return file.walkTopDown().filter { it.isFile }.sumOf { it.length() }
    }

    fun listSafTreeChildren(treeUriString: String, parentDocumentId: String? = null): List<SafDocumentEntry> {
        val treeUri = Uri.parse(treeUriString)
        val docId = parentDocumentId ?: DocumentsContract.getTreeDocumentId(treeUri)
        val childrenUri = DocumentsContract.buildChildDocumentsUriUsingTree(treeUri, docId)
        val projection = arrayOf(
            DocumentsContract.Document.COLUMN_DOCUMENT_ID,
            DocumentsContract.Document.COLUMN_DISPLAY_NAME,
            DocumentsContract.Document.COLUMN_MIME_TYPE,
            DocumentsContract.Document.COLUMN_SIZE,
            DocumentsContract.Document.COLUMN_LAST_MODIFIED
        )
        val entries = mutableListOf<SafDocumentEntry>()
        context.contentResolver.query(childrenUri, projection, null, null, null)?.use { cursor ->
            val idIdx = cursor.getColumnIndex(DocumentsContract.Document.COLUMN_DOCUMENT_ID)
            val nameIdx = cursor.getColumnIndex(DocumentsContract.Document.COLUMN_DISPLAY_NAME)
            val mimeIdx = cursor.getColumnIndex(DocumentsContract.Document.COLUMN_MIME_TYPE)
            val sizeIdx = cursor.getColumnIndex(DocumentsContract.Document.COLUMN_SIZE)
            val modIdx = cursor.getColumnIndex(DocumentsContract.Document.COLUMN_LAST_MODIFIED)
            while (cursor.moveToNext()) {
                val id = if (idIdx >= 0) cursor.getString(idIdx) else continue
                val name = if (nameIdx >= 0) cursor.getString(nameIdx) ?: "Unnamed" else "Unnamed"
                val mime = if (mimeIdx >= 0) cursor.getString(mimeIdx) ?: "application/octet-stream" else "application/octet-stream"
                val size = if (sizeIdx >= 0 && !cursor.isNull(sizeIdx)) cursor.getLong(sizeIdx) else 0L
                val mod = if (modIdx >= 0 && !cursor.isNull(modIdx)) cursor.getLong(modIdx) else 0L
                val docUri = DocumentsContract.buildDocumentUriUsingTree(treeUri, id).toString()
                entries.add(
                    SafDocumentEntry(
                        documentId = id,
                        uriString = docUri,
                        name = name,
                        mimeType = mime,
                        sizeBytes = size,
                        lastModifiedMs = mod,
                        directory = mime == DocumentsContract.Document.MIME_TYPE_DIR
                    )
                )
            }
        }
        return entries.sortedWith(compareBy<SafDocumentEntry> { !it.directory }.thenBy { it.name.lowercase() })
    }

    fun resolveTreeDisplayName(treeUri: Uri): String {
        val docId = DocumentsContract.getTreeDocumentId(treeUri)
        val docUri = DocumentsContract.buildDocumentUriUsingTree(treeUri, docId)
        return queryDisplayName(docUri) ?: docId.substringAfterLast(':').ifBlank { "Linked Folder" }
    }

    private fun queryDisplayName(uri: Uri): String? {
        context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { cursor ->
            if (cursor.moveToFirst()) {
                val idx = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                if (idx >= 0) return cursor.getString(idx)
            }
        }
        return uri.lastPathSegment?.substringAfterLast('/')
    }

    fun detectMimeType(fileName: String): String {
        val ext = fileName.substringAfterLast('.', "").lowercase()
        if (ext == "md" || ext == "markdown") return "text/markdown"
        if (ext == "json") return "application/json"
        if (ext == "kt" || ext == "py" || ext == "js" || ext == "ts" || ext == "xml" || ext == "yaml" || ext == "yml") {
            return "text/plain"
        }
        if (ext == "pfmenc") return "application/octet-stream"
        return MimeTypeMap.getSingleton().getMimeTypeFromExtension(ext) ?: "application/octet-stream"
    }

    fun classifyCategory(fileName: String, mimeType: String): FileCategory {
        val ext = fileName.substringAfterLast('.', "").lowercase()
        return when {
            ext == "pfmenc" -> FileCategory.VAULT
            mimeType.startsWith("image/") || ext in setOf("jpg", "jpeg", "png", "webp", "gif", "heic") -> FileCategory.IMAGE
            mimeType.startsWith("video/") || ext in setOf("mp4", "mkv", "mov", "webm") -> FileCategory.VIDEO
            mimeType.startsWith("audio/") || ext in setOf("mp3", "wav", "m4a", "ogg", "flac") -> FileCategory.AUDIO
            ext in setOf("zip", "tar", "gz", "7z", "rar") -> FileCategory.ARCHIVE
            mimeType.startsWith("text/") || ext in setOf("pdf", "doc", "docx", "txt", "md", "csv", "json", "xml", "kt", "py", "js", "html") -> FileCategory.DOCUMENT
            else -> FileCategory.OTHER
        }
    }
}
