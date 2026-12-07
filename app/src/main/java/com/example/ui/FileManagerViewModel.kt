package com.example.ui

import android.content.Intent
import android.net.Uri
import android.util.Log
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.example.data.crypto.CryptoManager
import com.example.data.crypto.EncryptionScheme
import com.example.data.local.AppPreferences
import com.example.data.local.LocalFileRepository
import com.example.data.local.PreferencesRepository
import com.example.data.model.CloudFileRecord
import com.example.data.model.FileCategory
import com.example.data.model.LocalFileItem
import com.example.data.model.SafDocumentEntry
import com.example.data.model.SafTreeBookmark
import com.example.data.model.SortField
import com.example.data.model.StorageSummary
import com.example.data.model.SyncActivityLog
import com.example.data.model.ThemeMode
import com.example.data.model.UiState
import com.example.data.model.UserProfile
import com.example.data.model.ViewMode
import com.example.data.remote.CloudSyncRepository
import com.google.firebase.Firebase
import com.google.firebase.auth.auth
import com.google.firebase.firestore.FirebaseFirestoreException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

enum class BrowserSection {
    WORKSPACE,
    STARRED,
    RECENT,
    TRASH,
    SAF_TREE
}

enum class ClipboardMode {
    COPY,
    MOVE
}

data class ClipboardState(
    val mode: ClipboardMode,
    val sourcePaths: List<String>,
    val label: String
)

data class FileInspectionDetails(
    val item: LocalFileItem,
    val sha256: String,
    val md5: String,
    val encryptionScheme: EncryptionScheme
)

data class TextPreviewState(
    val title: String,
    val file: File?,
    val initialContent: String,
    val editable: Boolean
)

data class ImagePreviewState(
    val title: String,
    val imageBytes: ByteArray?,
    val file: File?
)

data class BrowserUiSnapshot(
    val section: BrowserSection = BrowserSection.WORKSPACE,
    val currentRelPath: String = "",
    val searchQuery: String = "",
    val categoryFilter: FileCategory? = null,
    val items: List<LocalFileItem> = emptyList(),
    val vaultItems: List<LocalFileItem> = emptyList(),
    val trashItems: List<LocalFileItem> = emptyList(),
    val safBookmark: SafTreeBookmark? = null,
    val safBreadcrumbs: List<Pair<String?, String>> = emptyList(),
    val safEntries: List<SafDocumentEntry> = emptyList(),
    val storageSummary: StorageSummary = StorageSummary()
)

class FileManagerViewModel(
    private val localRepo: LocalFileRepository,
    private val prefsRepo: PreferencesRepository,
    private val cloudRepo: CloudSyncRepository,
    private val cryptoManager: CryptoManager,
    val currentUserId: String,
    val userDisplayName: String,
    val userEmail: String?
) : ViewModel() {

    private val _section = MutableStateFlow(BrowserSection.WORKSPACE)
    private val _currentRelPath = MutableStateFlow("")
    private val _searchQuery = MutableStateFlow("")
    private val _categoryFilter = MutableStateFlow<FileCategory?>(null)
    private val _refreshTick = MutableStateFlow(0)

    private val _selectedPaths = MutableStateFlow<Set<String>>(emptySet())
    val selectedPaths: StateFlow<Set<String>> = _selectedPaths.asStateFlow()

    private val _clipboard = MutableStateFlow<ClipboardState?>(null)
    val clipboard: StateFlow<ClipboardState?> = _clipboard.asStateFlow()

    private val _activeSafBookmark = MutableStateFlow<SafTreeBookmark?>(null)
    private val _safBreadcrumbs = MutableStateFlow<List<Pair<String?, String>>>(emptyList())
    private val _safEntries = MutableStateFlow<List<SafDocumentEntry>>(emptyList())

    private val _vaultUnlocked = MutableStateFlow(false)
    val vaultUnlocked: StateFlow<Boolean> = _vaultUnlocked.asStateFlow()

    private val _inspectionDetails = MutableStateFlow<FileInspectionDetails?>(null)
    val inspectionDetails: StateFlow<FileInspectionDetails?> = _inspectionDetails.asStateFlow()

    private val _textPreview = MutableStateFlow<TextPreviewState?>(null)
    val textPreview: StateFlow<TextPreviewState?> = _textPreview.asStateFlow()

    private val _imagePreview = MutableStateFlow<ImagePreviewState?>(null)
    val imagePreview: StateFlow<ImagePreviewState?> = _imagePreview.asStateFlow()

    private val _isBusy = MutableStateFlow(false)
    val isBusy: StateFlow<Boolean> = _isBusy.asStateFlow()

    private val _snackbar = MutableSharedFlow<String>(extraBufferCapacity = 16)
    val snackbar: SharedFlow<String> = _snackbar.asSharedFlow()

    val preferences: StateFlow<AppPreferences> = prefsRepo.preferencesFlow
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000L), AppPreferences())

    val userProfileState: StateFlow<UiState<UserProfile?>> = cloudRepo.observeUserProfile(currentUserId)
        .map<UserProfile?, UiState<UserProfile?>> { UiState.Success(it) }
        .catch { error ->
            val firestoreError = generateSequence(error) { it.cause }
                .filterIsInstance<FirebaseFirestoreException>()
                .firstOrNull()
            if (firestoreError == null && error is CancellationException) throw error
            val rootError = firestoreError ?: error
            Log.w(TAG, "Error observing user profile", rootError)
            emit(UiState.Error(rootError.localizedMessage ?: "Failed to load cloud profile"))
        }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000L), UiState.Loading)

    val cloudFilesState: StateFlow<UiState<List<CloudFileRecord>>> = cloudRepo.observeCloudFiles(currentUserId)
        .map<List<CloudFileRecord>, UiState<List<CloudFileRecord>>> { UiState.Success(it) }
        .catch { error ->
            val firestoreError = generateSequence(error) { it.cause }
                .filterIsInstance<FirebaseFirestoreException>()
                .firstOrNull()
            if (firestoreError == null && error is CancellationException) throw error
            val rootError = firestoreError ?: error
            Log.w(TAG, "Error observing cloud files", rootError)
            emit(UiState.Error(rootError.localizedMessage ?: "Failed to load synced files"))
        }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000L), UiState.Loading)

    val activityLogsState: StateFlow<UiState<List<SyncActivityLog>>> = cloudRepo.observeActivityLogs(currentUserId)
        .map<List<SyncActivityLog>, UiState<List<SyncActivityLog>>> { UiState.Success(it) }
        .catch { error ->
            val firestoreError = generateSequence(error) { it.cause }
                .filterIsInstance<FirebaseFirestoreException>()
                .firstOrNull()
            if (firestoreError == null && error is CancellationException) throw error
            val rootError = firestoreError ?: error
            Log.w(TAG, "Error observing activity logs", rootError)
            emit(UiState.Error(rootError.localizedMessage ?: "Failed to load activity logs"))
        }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000L), UiState.Loading)

    private val filterInputs = combine(
        _section,
        _currentRelPath,
        _searchQuery,
        _categoryFilter,
        _refreshTick
    ) { section, relPath, query, category, tick ->
        FilterParams(section, relPath, query, category, tick)
    }

    private val safInputs = combine(
        _activeSafBookmark,
        _safBreadcrumbs,
        _safEntries
    ) { bookmark, crumbs, entries ->
        Triple(bookmark, crumbs, entries)
    }

    val browserState: StateFlow<BrowserUiSnapshot> = combine(
        filterInputs,
        preferences,
        cloudFilesState,
        safInputs
    ) { params, prefs, cloudState, saf ->
        val syncedRelPaths = (cloudState as? UiState.Success)?.data
            ?.map { it.relativePath }
            ?.toSet()
            ?: emptySet()

        val rawItems = withContext(Dispatchers.IO) {
            when (params.section) {
                BrowserSection.WORKSPACE -> {
                    if (params.query.isNotBlank() || params.category != null) {
                        localRepo.searchAllWorkspace(
                            query = params.query,
                            category = params.category,
                            showHidden = prefs.showHiddenFiles,
                            starredPaths = prefs.starredPaths,
                            syncedRelPaths = syncedRelPaths
                        )
                    } else {
                        localRepo.listDirectory(
                            relativePath = params.relPath,
                            showHidden = prefs.showHiddenFiles,
                            starredPaths = prefs.starredPaths,
                            syncedRelPaths = syncedRelPaths
                        )
                    }
                }
                BrowserSection.STARRED -> localRepo.listStarredFiles(prefs.starredPaths, syncedRelPaths)
                BrowserSection.RECENT -> localRepo.listRecentFiles(prefs.recentPaths, prefs.starredPaths, syncedRelPaths)
                BrowserSection.TRASH -> localRepo.listTrashFiles()
                BrowserSection.SAF_TREE -> emptyList()
            }
        }

        val sortedItems = sortItems(rawItems, prefs.sortField, prefs.sortAscending)
        val vaultItems = withContext(Dispatchers.IO) {
            sortItems(
                localRepo.listVaultFiles(prefs.starredPaths, syncedRelPaths),
                prefs.sortField,
                prefs.sortAscending
            )
        }
        val trashItems = withContext(Dispatchers.IO) {
            localRepo.listTrashFiles()
        }
        val summary = withContext(Dispatchers.IO) {
            localRepo.computeStorageSummary()
        }

        BrowserUiSnapshot(
            section = params.section,
            currentRelPath = params.relPath,
            searchQuery = params.query,
            categoryFilter = params.category,
            items = sortedItems,
            vaultItems = vaultItems,
            trashItems = trashItems,
            safBookmark = saf.first,
            safBreadcrumbs = saf.second,
            safEntries = saf.third,
            storageSummary = summary
        )
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000L), BrowserUiSnapshot())

    init {
        viewModelScope.launch {
            Firebase.auth.currentUser?.let { user ->
                cloudRepo.ensureUserProfile(user)
            }
        }
    }

    private fun sortItems(
        items: List<LocalFileItem>,
        field: SortField,
        ascending: Boolean
    ): List<LocalFileItem> {
        val comparator = when (field) {
            SortField.NAME -> compareBy<LocalFileItem> { it.name.lowercase() }
            SortField.DATE -> compareBy<LocalFileItem> { it.lastModifiedMs }
            SortField.SIZE -> compareBy<LocalFileItem> { it.sizeBytes }
            SortField.TYPE -> compareBy<LocalFileItem> { it.category.name }.thenBy { it.name.lowercase() }
        }
        return items.sortedWith { a, b ->
            if (a.directory != b.directory) {
                if (a.directory) -1 else 1
            } else {
                val res = comparator.compare(a, b)
                if (ascending) res else -res
            }
        }
    }

    fun refresh() {
        _refreshTick.value += 1
    }

    fun selectSection(section: BrowserSection) {
        _section.value = section
        _selectedPaths.value = emptySet()
        if (section != BrowserSection.SAF_TREE) {
            _activeSafBookmark.value = null
        }
    }

    fun navigateToPath(relPath: String) {
        _section.value = BrowserSection.WORKSPACE
        _currentRelPath.value = relPath.trim('/')
        _searchQuery.value = ""
        _categoryFilter.value = null
        _selectedPaths.value = emptySet()
    }

    fun navigateUpDirectory(): Boolean {
        return when (_section.value) {
            BrowserSection.WORKSPACE -> {
                val cur = _currentRelPath.value
                if (cur.isEmpty()) false
                else {
                    _currentRelPath.value = cur.substringBeforeLast('/', "")
                    _selectedPaths.value = emptySet()
                    true
                }
            }
            BrowserSection.SAF_TREE -> {
                val crumbs = _safBreadcrumbs.value
                if (crumbs.size > 1) {
                    val parentCrumbs = crumbs.dropLast(1)
                    _safBreadcrumbs.value = parentCrumbs
                    val bookmark = _activeSafBookmark.value
                    if (bookmark != null) {
                        loadSafChildren(bookmark.uriString, parentCrumbs.last().first)
                    }
                    true
                } else {
                    selectSection(BrowserSection.WORKSPACE)
                    true
                }
            }
            else -> {
                selectSection(BrowserSection.WORKSPACE)
                true
            }
        }
    }

    fun updateSearchQuery(query: String) {
        _searchQuery.value = query
    }

    fun toggleCategoryFilter(category: FileCategory?) {
        _categoryFilter.value = if (_categoryFilter.value == category) null else category
    }

    fun toggleSelection(absPath: String) {
        val current = _selectedPaths.value.toMutableSet()
        if (!current.add(absPath)) current.remove(absPath)
        _selectedPaths.value = current
    }

    fun selectAllVisible(items: List<LocalFileItem>) {
        _selectedPaths.value = items.map { it.absolutePath }.toSet()
    }

    fun clearSelection() {
        _selectedPaths.value = emptySet()
    }

    fun setViewMode(mode: ViewMode) {
        viewModelScope.launch { prefsRepo.setViewMode(mode) }
    }

    fun setSort(field: SortField, ascending: Boolean) {
        viewModelScope.launch { prefsRepo.setSort(field, ascending) }
    }

    fun setThemeMode(mode: ThemeMode) {
        viewModelScope.launch { prefsRepo.setThemeMode(mode) }
    }

    fun setDynamicColor(enabled: Boolean) {
        viewModelScope.launch { prefsRepo.setDynamicColor(enabled) }
    }

    fun setShowHidden(show: Boolean) {
        viewModelScope.launch { prefsRepo.setShowHidden(show) }
    }

    fun toggleStar(item: LocalFileItem) {
        viewModelScope.launch {
            prefsRepo.toggleStarred(item.relativePath)
            refresh()
        }
    }

    fun createFolder(name: String) {
        viewModelScope.launch {
            runCatching {
                withContext(Dispatchers.IO) {
                    localRepo.createFolder(_currentRelPath.value, name)
                }
            }.onSuccess {
                refresh()
                _snackbar.tryEmit("Created folder '${it.name}'")
            }.onFailure {
                _snackbar.tryEmit(it.message ?: "Failed to create folder")
            }
        }
    }

    fun createTextFile(name: String, content: String) {
        viewModelScope.launch {
            runCatching {
                withContext(Dispatchers.IO) {
                    val targetName = if (name.contains('.')) name else "$name.txt"
                    localRepo.createTextFile(_currentRelPath.value, targetName, content)
                }
            }.onSuccess {
                refresh()
                _snackbar.tryEmit("Saved '${it.name}'")
            }.onFailure {
                _snackbar.tryEmit(it.message ?: "Failed to create file")
            }
        }
    }

    fun importUris(uris: List<Uri>) {
        if (uris.isEmpty()) return
        viewModelScope.launch {
            _isBusy.value = true
            runCatching {
                withContext(Dispatchers.IO) {
                    uris.map { uri -> localRepo.importUri(uri, _currentRelPath.value) }
                }
            }.onSuccess { imported ->
                refresh()
                _snackbar.tryEmit("Imported ${imported.size} item(s)")
            }.onFailure {
                _snackbar.tryEmit(it.message ?: "Failed to import selected file")
            }
            _isBusy.value = false
        }
    }

    fun exportFileToUri(item: LocalFileItem, targetUri: Uri) {
        viewModelScope.launch {
            runCatching {
                withContext(Dispatchers.IO) {
                    localRepo.exportToUri(File(item.absolutePath), targetUri)
                }
            }.onSuccess {
                _snackbar.tryEmit("Exported '${item.name}'")
            }.onFailure {
                _snackbar.tryEmit(it.message ?: "Export failed")
            }
        }
    }

    fun openFile(item: LocalFileItem, onLaunchExternal: (Intent) -> Unit) {
        if (item.directory) {
            navigateToPath(item.relativePath)
            return
        }
        viewModelScope.launch {
            prefsRepo.recordRecent(item.absolutePath)
            val file = File(item.absolutePath)
            if (item.encrypted) {
                _snackbar.tryEmit("Encrypted file: tap Decrypt or Unlock to view securely.")
                inspectFile(item)
                return@launch
            }
            when {
                item.category == FileCategory.IMAGE -> {
                    _imagePreview.value = ImagePreviewState(item.name, null, file)
                }
                isTextLike(item) -> {
                    val content = withContext(Dispatchers.IO) { localRepo.readTextFile(file) }
                    _textPreview.value = TextPreviewState(item.name, file, content, editable = !item.inTrash)
                }
                else -> {
                    runCatching {
                        val shareUri = localRepo.createShareUri(file)
                        Intent(Intent.ACTION_VIEW).apply {
                            setDataAndType(shareUri, item.mimeType)
                            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                        }
                    }.onSuccess { intent ->
                        onLaunchExternal(intent)
                    }.onFailure {
                        inspectFile(item)
                    }
                }
            }
        }
    }

    private fun isTextLike(item: LocalFileItem): Boolean {
        val ext = item.name.substringAfterLast('.', "").lowercase()
        return item.mimeType.startsWith("text/") ||
            item.mimeType == "application/json" ||
            ext in setOf("txt", "md", "markdown", "json", "xml", "csv", "kt", "java", "py", "js", "ts", "html", "css", "yaml", "yml", "log")
    }

    fun saveTextPreview(content: String) {
        val preview = _textPreview.value ?: return
        val file = preview.file ?: return
        viewModelScope.launch {
            runCatching {
                withContext(Dispatchers.IO) { localRepo.writeTextFile(file, content) }
            }.onSuccess {
                _textPreview.value = preview.copy(initialContent = content)
                refresh()
                _snackbar.tryEmit("Saved changes to '${preview.title}'")
            }.onFailure {
                _snackbar.tryEmit(it.message ?: "Failed to save file")
            }
        }
    }

    fun closeTextPreview() {
        _textPreview.value = null
    }

    fun closeImagePreview() {
        _imagePreview.value = null
    }

    fun inspectFile(item: LocalFileItem) {
        viewModelScope.launch {
            val file = File(item.absolutePath)
            val details = withContext(Dispatchers.IO) {
                FileInspectionDetails(
                    item = item,
                    sha256 = if (item.directory) "" else cryptoManager.computeSha256(file),
                    md5 = if (item.directory) "" else cryptoManager.computeMd5(file),
                    encryptionScheme = if (item.directory) EncryptionScheme.NONE else cryptoManager.inspectEncryptedFile(file)
                )
            }
            _inspectionDetails.value = details
        }
    }

    fun closeInspection() {
        _inspectionDetails.value = null
    }

    fun renameItem(item: LocalFileItem, newName: String) {
        viewModelScope.launch {
            runCatching {
                withContext(Dispatchers.IO) { localRepo.renameFile(File(item.absolutePath), newName) }
            }.onSuccess { renamed ->
                cloudRepo.logActivity("RENAME", renamed.name, "Renamed from ${item.name}")
                refresh()
                _snackbar.tryEmit("Renamed to '${renamed.name}'")
            }.onFailure {
                _snackbar.tryEmit(it.message ?: "Rename failed")
            }
        }
    }

    fun stageClipboard(mode: ClipboardMode, items: List<LocalFileItem>) {
        if (items.isEmpty()) return
        _clipboard.value = ClipboardState(
            mode = mode,
            sourcePaths = items.map { it.absolutePath },
            label = if (items.size == 1) items.first().name else "${items.size} items"
        )
        _selectedPaths.value = emptySet()
        _snackbar.tryEmit("${if (mode == ClipboardMode.COPY) "Copied" else "Ready to move"} ${items.size} item(s). Navigate and tap Paste.")
    }

    fun pasteClipboard() {
        val clip = _clipboard.value ?: return
        viewModelScope.launch {
            _isBusy.value = true
            runCatching {
                withContext(Dispatchers.IO) {
                    clip.sourcePaths.forEach { path ->
                        val src = File(path)
                        if (src.exists()) {
                            if (clip.mode == ClipboardMode.COPY) {
                                localRepo.copyFile(src, _currentRelPath.value)
                            } else {
                                localRepo.moveFile(src, _currentRelPath.value)
                            }
                        }
                    }
                }
            }.onSuccess {
                _clipboard.value = null
                refresh()
                _snackbar.tryEmit("Pasted into ${if (_currentRelPath.value.isEmpty()) "Workspace" else _currentRelPath.value}")
            }.onFailure {
                _snackbar.tryEmit(it.message ?: "Paste failed")
            }
            _isBusy.value = false
        }
    }

    fun clearClipboard() {
        _clipboard.value = null
    }

    fun moveItemsToTrash(items: List<LocalFileItem>) {
        viewModelScope.launch {
            runCatching {
                withContext(Dispatchers.IO) {
                    items.forEach { localRepo.moveToTrash(File(it.absolutePath)) }
                }
            }.onSuccess {
                _selectedPaths.value = emptySet()
                refresh()
                _snackbar.tryEmit("Moved ${items.size} item(s) to Trash")
            }.onFailure {
                _snackbar.tryEmit(it.message ?: "Move to Trash failed")
            }
        }
    }

    fun restoreFromTrash(item: LocalFileItem) {
        viewModelScope.launch {
            runCatching {
                withContext(Dispatchers.IO) {
                    localRepo.restoreFromTrash(File(item.absolutePath))
                }
            }.onSuccess {
                refresh()
                _snackbar.tryEmit("Restored '${item.name}' to Documents")
            }.onFailure {
                _snackbar.tryEmit(it.message ?: "Restore failed")
            }
        }
    }

    fun deletePermanently(item: LocalFileItem) {
        viewModelScope.launch {
            runCatching {
                withContext(Dispatchers.IO) {
                    localRepo.deletePermanently(File(item.absolutePath))
                }
            }.onSuccess {
                cloudRepo.logActivity("DELETE", item.name, "Permanently deleted")
                refresh()
                _snackbar.tryEmit("Deleted '${item.name}' permanently")
            }.onFailure {
                _snackbar.tryEmit(it.message ?: "Delete failed")
            }
        }
    }

    fun emptyTrash() {
        viewModelScope.launch {
            val count = withContext(Dispatchers.IO) { localRepo.emptyTrash() }
            refresh()
            _snackbar.tryEmit("Emptied Trash ($count item(s))")
        }
    }

    fun clearPreviewCache() {
        viewModelScope.launch {
            val bytes = withContext(Dispatchers.IO) { localRepo.clearSharedCache() }
            _snackbar.tryEmit("Cleared ${bytes / 1024} KB temporary cache")
        }
    }

    fun compressItemsToZip(items: List<LocalFileItem>, zipName: String) {
        if (items.isEmpty()) return
        viewModelScope.launch {
            _isBusy.value = true
            runCatching {
                withContext(Dispatchers.IO) {
                    localRepo.compressToZip(
                        files = items.map { File(it.absolutePath) },
                        targetRelDir = _currentRelPath.value,
                        zipName = zipName
                    )
                }
            }.onSuccess { zipFile ->
                _selectedPaths.value = emptySet()
                cloudRepo.logActivity("ARCHIVE", zipFile.name, "Compressed ${items.size} item(s) to ZIP")
                refresh()
                _snackbar.tryEmit("Created '${zipFile.name}'")
            }.onFailure {
                _snackbar.tryEmit(it.message ?: "Compression failed")
            }
            _isBusy.value = false
        }
    }

    fun extractZip(item: LocalFileItem) {
        viewModelScope.launch {
            _isBusy.value = true
            runCatching {
                withContext(Dispatchers.IO) {
                    localRepo.extractZip(File(item.absolutePath), _currentRelPath.value)
                }
            }.onSuccess { folder ->
                cloudRepo.logActivity("ARCHIVE", item.name, "Extracted archive into ${folder.name}")
                refresh()
                _snackbar.tryEmit("Extracted to '${folder.name}'")
            }.onFailure {
                _snackbar.tryEmit(it.message ?: "Extraction failed")
            }
            _isBusy.value = false
        }
    }

    fun encryptItemsToVault(
        items: List<LocalFileItem>,
        passphrase: String?,
        deleteOriginals: Boolean
    ) {
        val filesOnly = items.filter { !it.directory }
        if (filesOnly.isEmpty()) {
            _snackbar.tryEmit("Select at least one file to encrypt.")
            return
        }
        viewModelScope.launch {
            _isBusy.value = true
            runCatching {
                withContext(Dispatchers.IO) {
                    filesOnly.map { item ->
                        localRepo.encryptToVault(
                            sourceFile = File(item.absolutePath),
                            passphrase = passphrase?.takeIf { it.isNotBlank() },
                            deleteOriginal = deleteOriginals
                        )
                    }
                }
            }.onSuccess { encrypted ->
                _selectedPaths.value = emptySet()
                val modeDesc = if (passphrase.isNullOrBlank()) "Hardware Keystore AES-256-GCM" else "Passphrase PBKDF2 + AES-256-GCM"
                cloudRepo.logActivity("ENCRYPT", encrypted.first().name, "Encrypted ${encrypted.size} file(s) ($modeDesc)")
                refresh()
                _snackbar.tryEmit("Encrypted ${encrypted.size} file(s) into Secure Vault")
            }.onFailure {
                _snackbar.tryEmit(it.message ?: "Encryption failed")
            }
            _isBusy.value = false
        }
    }

    fun encryptUriDirectlyToVault(uri: Uri, passphrase: String?) {
        viewModelScope.launch {
            _isBusy.value = true
            runCatching {
                withContext(Dispatchers.IO) {
                    val tempImported = localRepo.importUri(uri, "")
                    localRepo.encryptToVault(tempImported, passphrase?.takeIf { it.isNotBlank() }, deleteOriginal = true)
                }
            }.onSuccess { encrypted ->
                cloudRepo.logActivity("ENCRYPT", encrypted.name, "Imported & encrypted directly to Vault")
                refresh()
                _snackbar.tryEmit("Encrypted '${encrypted.name}' into Vault")
            }.onFailure {
                _snackbar.tryEmit(it.message ?: "Vault import failed")
            }
            _isBusy.value = false
        }
    }

    fun decryptVaultItem(item: LocalFileItem, passphrase: String?) {
        viewModelScope.launch {
            _isBusy.value = true
            runCatching {
                withContext(Dispatchers.IO) {
                    localRepo.decryptFromVault(
                        vaultFile = File(item.absolutePath),
                        targetRelDir = "Documents",
                        passphrase = passphrase?.takeIf { it.isNotBlank() }
                    )
                }
            }.onSuccess { outFile ->
                cloudRepo.logActivity("DECRYPT", outFile.name, "Decrypted from Vault to Documents")
                refresh()
                _snackbar.tryEmit("Decrypted to Documents/${outFile.name}")
            }.onFailure {
                _snackbar.tryEmit("Decryption failed: check passphrase or key integrity.")
            }
            _isBusy.value = false
        }
    }

    fun previewDecryptedVaultItem(item: LocalFileItem, passphrase: String?) {
        viewModelScope.launch {
            _isBusy.value = true
            runCatching {
                withContext(Dispatchers.IO) {
                    val bytes = localRepo.decryptToTempBytes(
                        File(item.absolutePath),
                        passphrase?.takeIf { it.isNotBlank() }
                    )
                    val plainName = item.name.removeSuffix(CryptoManager.VAULT_EXTENSION)
                    plainName to bytes
                }
            }.onSuccess { (plainName, bytes) ->
                val ext = plainName.substringAfterLast('.', "").lowercase()
                if (ext in setOf("jpg", "jpeg", "png", "webp", "gif")) {
                    _imagePreview.value = ImagePreviewState(plainName, bytes, null)
                } else {
                    val text = bytes.take(256 * 1024).toByteArray().toString(Charsets.UTF_8)
                    _textPreview.value = TextPreviewState(plainName, null, text, editable = false)
                }
            }.onFailure {
                _snackbar.tryEmit("Unable to decrypt preview: verify passphrase.")
            }
            _isBusy.value = false
        }
    }

    fun setVaultPin(pin: String) {
        if (pin.length < 4) {
            _snackbar.tryEmit("PIN must be at least 4 digits.")
            return
        }
        viewModelScope.launch {
            val (hash, salt) = withContext(Dispatchers.Default) { cryptoManager.createPinHash(pin) }
            prefsRepo.setVaultPin(hash, salt)
            _vaultUnlocked.value = true
            _snackbar.tryEmit("Vault PIN enabled.")
        }
    }

    fun unlockVault(pin: String): Boolean {
        val prefs = preferences.value
        val ok = cryptoManager.verifyPin(pin, prefs.vaultPinHash, prefs.vaultPinSalt)
        if (ok) {
            _vaultUnlocked.value = true
        } else {
            _snackbar.tryEmit("Incorrect Vault PIN.")
        }
        return ok
    }

    fun lockVault() {
        _vaultUnlocked.value = false
    }

    fun removeVaultPin() {
        viewModelScope.launch {
            prefsRepo.clearVaultPin()
            _vaultUnlocked.value = true
            _snackbar.tryEmit("Vault PIN lock removed.")
        }
    }

    fun syncItemToCloud(item: LocalFileItem) {
        if (item.directory) {
            _snackbar.tryEmit("Select files inside folders to sync to Cloud.")
            return
        }
        viewModelScope.launch {
            _isBusy.value = true
            val result = withContext(Dispatchers.IO) {
                cloudRepo.syncLocalFile(item, File(item.absolutePath))
            }
            result.onSuccess { record ->
                refresh()
                _snackbar.tryEmit(
                    if (record.hasPayload) "Synced '${record.name}' to Cloud"
                    else "Synced '${record.name}' metadata & SHA-256 index (>500 KB)"
                )
            }.onFailure { err ->
                _snackbar.tryEmit(err.localizedMessage ?: "Cloud sync failed")
            }
            _isBusy.value = false
        }
    }

    fun syncAllWorkspaceToCloud() {
        viewModelScope.launch {
            _isBusy.value = true
            val allFiles = withContext(Dispatchers.IO) {
                localRepo.searchAllWorkspace("", null, false, emptySet(), emptySet())
                    .filter { !it.directory } +
                    localRepo.listVaultFiles(emptySet(), emptySet())
            }
            var successCount = 0
            allFiles.take(30).forEach { item ->
                val res = withContext(Dispatchers.IO) {
                    cloudRepo.syncLocalFile(item, File(item.absolutePath))
                }
                if (res.isSuccess) successCount++
            }
            refresh()
            _snackbar.tryEmit("Synced $successCount of ${allFiles.size} file(s) to Cloud")
            _isBusy.value = false
        }
    }

    fun downloadCloudRecord(record: CloudFileRecord) {
        viewModelScope.launch {
            _isBusy.value = true
            val targetFile = if (record.encrypted || record.relativePath.startsWith("Vault/")) {
                File(localRepo.vaultRoot, record.name)
            } else {
                val rel = record.relativePath.trim('/')
                if (rel.contains('/')) File(localRepo.workspaceRoot, rel)
                else File(File(localRepo.workspaceRoot, "Documents"), record.name)
            }
            val result = withContext(Dispatchers.IO) {
                cloudRepo.downloadCloudFile(record, targetFile)
            }
            result.onSuccess { restored ->
                refresh()
                _snackbar.tryEmit("Restored '${restored.name}' from Cloud")
            }.onFailure { err ->
                _snackbar.tryEmit(err.localizedMessage ?: "Download failed")
            }
            _isBusy.value = false
        }
    }

    fun toggleCloudStar(record: CloudFileRecord) {
        viewModelScope.launch {
            cloudRepo.toggleCloudStar(record.id, !record.starred)
                .onFailure { _snackbar.tryEmit(it.localizedMessage ?: "Failed to update star") }
        }
    }

    fun deleteCloudRecord(record: CloudFileRecord) {
        viewModelScope.launch {
            cloudRepo.deleteCloudFile(record.id, record.name)
                .onSuccess {
                    refresh()
                    _snackbar.tryEmit("Removed '${record.name}' from Cloud")
                }
                .onFailure { _snackbar.tryEmit(it.localizedMessage ?: "Cloud delete failed") }
        }
    }

    fun setCloudSyncEnabled(enabled: Boolean) {
        viewModelScope.launch {
            cloudRepo.updateSyncEnabled(enabled)
                .onFailure { _snackbar.tryEmit(it.localizedMessage ?: "Failed to update sync setting") }
        }
    }

    fun addSafBookmark(treeUri: Uri) {
        viewModelScope.launch {
            val name = withContext(Dispatchers.IO) { localRepo.resolveTreeDisplayName(treeUri) }
            prefsRepo.addSafBookmark(treeUri.toString(), name)
            _snackbar.tryEmit("Linked device folder '$name'")
        }
    }

    fun removeSafBookmark(bookmark: SafTreeBookmark) {
        viewModelScope.launch {
            prefsRepo.removeSafBookmark(bookmark.uriString)
            if (_activeSafBookmark.value?.uriString == bookmark.uriString) {
                selectSection(BrowserSection.WORKSPACE)
            }
        }
    }

    fun openSafBookmark(bookmark: SafTreeBookmark) {
        _activeSafBookmark.value = bookmark
        _safBreadcrumbs.value = listOf(null to bookmark.displayName)
        _section.value = BrowserSection.SAF_TREE
        loadSafChildren(bookmark.uriString, null)
    }

    fun openSafSubfolder(entry: SafDocumentEntry) {
        val bookmark = _activeSafBookmark.value ?: return
        _safBreadcrumbs.value = _safBreadcrumbs.value + (entry.documentId to entry.name)
        loadSafChildren(bookmark.uriString, entry.documentId)
    }

    private fun loadSafChildren(treeUriString: String, parentDocId: String?) {
        viewModelScope.launch {
            _isBusy.value = true
            runCatching {
                withContext(Dispatchers.IO) { localRepo.listSafTreeChildren(treeUriString, parentDocId) }
            }.onSuccess { entries ->
                _safEntries.value = entries
            }.onFailure {
                _snackbar.tryEmit("Unable to read linked folder. Re-link access if revoked.")
            }
            _isBusy.value = false
        }
    }

    fun importSafEntryToWorkspace(entry: SafDocumentEntry) {
        viewModelScope.launch {
            _isBusy.value = true
            runCatching {
                withContext(Dispatchers.IO) {
                    localRepo.importUri(Uri.parse(entry.uriString), _currentRelPath.value)
                }
            }.onSuccess { file ->
                refresh()
                _snackbar.tryEmit("Imported '${file.name}' into Workspace")
            }.onFailure {
                _snackbar.tryEmit(it.localizedMessage ?: "Import failed")
            }
            _isBusy.value = false
        }
    }

    fun buildShareIntent(item: LocalFileItem): Intent {
        val uri = localRepo.createShareUri(File(item.absolutePath))
        return Intent(Intent.ACTION_SEND).apply {
            type = item.mimeType
            putExtra(Intent.EXTRA_STREAM, uri)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
    }

    fun getEncryptionScheme(item: LocalFileItem): EncryptionScheme {
        return cryptoManager.inspectEncryptedFile(File(item.absolutePath))
    }

    private data class FilterParams(
        val section: BrowserSection,
        val relPath: String,
        val query: String,
        val category: FileCategory?,
        val tick: Int
    )

    private companion object {
        const val TAG = "FileManagerVM"
    }
}
