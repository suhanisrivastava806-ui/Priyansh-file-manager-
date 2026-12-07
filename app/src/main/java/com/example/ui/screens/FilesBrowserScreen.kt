package com.example.ui.screens

import android.content.Intent
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.Image
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.Sort
import androidx.compose.material.icons.automirrored.filled.ViewList
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.ContentPaste
import androidx.compose.material.icons.filled.CreateNewFolder
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.DeleteSweep
import androidx.compose.material.icons.filled.Description
import androidx.compose.material.icons.filled.DriveFolderUpload
import androidx.compose.material.icons.filled.Folder
import androidx.compose.material.icons.filled.FolderOpen
import androidx.compose.material.icons.filled.FolderZip
import androidx.compose.material.icons.filled.GridView
import androidx.compose.material.icons.filled.History
import androidx.compose.material.icons.filled.Home
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.NoteAdd
import androidx.compose.material.icons.filled.PhotoLibrary
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.SelectAll
import androidx.compose.material.icons.filled.Star
import androidx.compose.material.icons.filled.UploadFile
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FloatingActionButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.SmallFloatingActionButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.R
import com.example.data.crypto.EncryptionScheme
import com.example.data.local.AppPreferences
import com.example.data.model.FileCategory
import com.example.data.model.LocalFileItem
import com.example.data.model.SafDocumentEntry
import com.example.data.model.SortField
import com.example.data.model.ViewMode
import com.example.ui.BrowserSection
import com.example.ui.BrowserUiSnapshot
import com.example.ui.ClipboardMode
import com.example.ui.ClipboardState
import com.example.ui.FileManagerViewModel
import com.example.ui.components.CreateTextFileDialog
import com.example.ui.components.EncryptToVaultDialog
import com.example.ui.components.FileActionBottomSheet
import com.example.ui.components.FileGridCard
import com.example.ui.components.FileListRowCard
import com.example.ui.components.PassphrasePromptDialog
import com.example.ui.components.TextInputDialog
import com.example.ui.components.formatByteSize
import com.example.ui.components.formatTimestampMs

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun FilesBrowserScreen(
    viewModel: FileManagerViewModel,
    snapshot: BrowserUiSnapshot,
    prefs: AppPreferences,
    selectedPaths: Set<String>,
    clipboard: ClipboardState?,
    onShowMessage: (String) -> Unit
) {
    val context = LocalContext.current

    var fabExpanded by remember { mutableStateOf(false) }
    var showSortMenu by remember { mutableStateOf(false) }
    var showNewFolderDialog by remember { mutableStateOf(false) }
    var showNewFileDialog by remember { mutableStateOf(false) }
    var activeSheetItem by remember { mutableStateOf<LocalFileItem?>(null) }
    var renameTarget by remember { mutableStateOf<LocalFileItem?>(null) }
    var compressTargets by remember { mutableStateOf<List<LocalFileItem>?>(null) }
    var encryptTargets by remember { mutableStateOf<List<LocalFileItem>?>(null) }
    var decryptPromptTarget by remember { mutableStateOf<LocalFileItem?>(null) }
    var exportPendingItem by remember { mutableStateOf<LocalFileItem?>(null) }

    // Back handling for nested folder navigation or selection mode
    BackHandler(
        enabled = selectedPaths.isNotEmpty() ||
            snapshot.section != BrowserSection.WORKSPACE ||
            snapshot.currentRelPath.isNotEmpty()
    ) {
        if (selectedPaths.isNotEmpty()) {
            viewModel.clearSelection()
        } else {
            viewModel.navigateUpDirectory()
        }
    }

    val openDocsLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenMultipleDocuments()
    ) { uris ->
        if (uris.isNotEmpty()) viewModel.importUris(uris)
    }

    val photoPickerLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.PickMultipleVisualMedia()
    ) { uris ->
        if (uris.isNotEmpty()) viewModel.importUris(uris)
    }

    val safTreeLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocumentTree()
    ) { treeUri ->
        if (treeUri != null) {
            runCatching {
                context.contentResolver.takePersistableUriPermission(
                    treeUri,
                    Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION
                )
            }
            viewModel.addSafBookmark(treeUri)
        }
    }

    val exportDocLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.CreateDocument("*/*")
    ) { destUri ->
        val item = exportPendingItem
        exportPendingItem = null
        if (destUri != null && item != null) {
            viewModel.exportFileToUri(item, destUri)
        }
    }

    Box(modifier = Modifier.fillMaxSize()) {
        Column(modifier = Modifier.fillMaxSize()) {
            // Selection Contextual Toolbar
            AnimatedVisibility(visible = selectedPaths.isNotEmpty()) {
                val selectedItems = remember(selectedPaths, snapshot.items) {
                    snapshot.items.filter { it.absolutePath in selectedPaths }
                }
                Surface(
                    color = MaterialTheme.colorScheme.primaryContainer,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 12.dp, vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        IconButton(onClick = { viewModel.clearSelection() }) {
                            Icon(Icons.Filled.Close, contentDescription = "Clear selection")
                        }
                        Text(
                            text = "${selectedItems.size} selected",
                            style = MaterialTheme.typography.titleMedium,
                            modifier = Modifier.weight(1f)
                        )
                        IconButton(onClick = { viewModel.selectAllVisible(snapshot.items) }) {
                            Icon(Icons.Filled.SelectAll, contentDescription = "Select all")
                        }
                        IconButton(onClick = { viewModel.stageClipboard(ClipboardMode.COPY, selectedItems) }) {
                            Icon(Icons.Filled.Folder, contentDescription = "Copy selected")
                        }
                        IconButton(onClick = { compressTargets = selectedItems }) {
                            Icon(Icons.Filled.FolderZip, contentDescription = "Compress to ZIP")
                        }
                        IconButton(onClick = { encryptTargets = selectedItems }) {
                            Icon(Icons.Filled.Lock, contentDescription = "Encrypt selected")
                        }
                        IconButton(onClick = { viewModel.moveItemsToTrash(selectedItems) }) {
                            Icon(Icons.Filled.Delete, contentDescription = "Move to Trash")
                        }
                    }
                }
            }

            // Clipboard Paste Bar
            AnimatedVisibility(visible = clipboard != null && snapshot.section == BrowserSection.WORKSPACE) {
                clipboard?.let { clip ->
                    Surface(
                        color = MaterialTheme.colorScheme.tertiaryContainer,
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 16.dp, vertical = 8.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                text = "${if (clip.mode == ClipboardMode.COPY) "Copy" else "Move"}: ${clip.label}",
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onTertiaryContainer,
                                modifier = Modifier.weight(1f),
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                            TextButton(onClick = { viewModel.clearClipboard() }) { Text("Cancel") }
                            Button(onClick = { viewModel.pasteClipboard() }) {
                                Icon(Icons.Filled.ContentPaste, contentDescription = null, modifier = Modifier.size(16.dp))
                                Spacer(modifier = Modifier.width(6.dp))
                                Text("Paste Here")
                            }
                        }
                    }
                }
            }

            // Search + View & Sort Controls
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                OutlinedTextField(
                    value = snapshot.searchQuery,
                    onValueChange = { viewModel.updateSearchQuery(it) },
                    placeholder = { Text(stringResource(R.string.search_files_hint), maxLines = 1) },
                    leadingIcon = { Icon(Icons.Filled.Search, contentDescription = null) },
                    trailingIcon = {
                        if (snapshot.searchQuery.isNotEmpty()) {
                            IconButton(onClick = { viewModel.updateSearchQuery("") }) {
                                Icon(Icons.Filled.Close, contentDescription = "Clear search")
                            }
                        }
                    },
                    singleLine = true,
                    shape = RoundedCornerShape(18.dp),
                    colors = OutlinedTextFieldDefaults.colors(
                        focusedContainerColor = MaterialTheme.colorScheme.surface,
                        unfocusedContainerColor = MaterialTheme.colorScheme.surface
                    ),
                    modifier = Modifier
                        .weight(1f)
                        .testTag("search_files_input")
                )

                IconButton(
                    onClick = {
                        val next = if (prefs.viewMode == ViewMode.LIST) ViewMode.GRID else ViewMode.LIST
                        viewModel.setViewMode(next)
                    },
                    modifier = Modifier
                        .size(48.dp)
                        .testTag("toggle_view_mode_button")
                ) {
                    Icon(
                        imageVector = if (prefs.viewMode == ViewMode.LIST) Icons.Filled.GridView else Icons.AutoMirrored.Filled.ViewList,
                        contentDescription = "Toggle list or grid view"
                    )
                }

                Box {
                    IconButton(
                        onClick = { showSortMenu = true },
                        modifier = Modifier
                            .size(48.dp)
                            .testTag("sort_menu_button")
                    ) {
                        Icon(Icons.AutoMirrored.Filled.Sort, contentDescription = "Sort files")
                    }
                    DropdownMenu(expanded = showSortMenu, onDismissRequest = { showSortMenu = false }) {
                        SortField.entries.forEach { field ->
                            val isSelected = prefs.sortField == field
                            DropdownMenuItem(
                                text = {
                                    Text(
                                        text = if (isSelected) {
                                            "${field.label} (${if (prefs.sortAscending) "Asc" else "Desc"})"
                                        } else field.label
                                    )
                                },
                                onClick = {
                                    val asc = if (isSelected) !prefs.sortAscending else true
                                    viewModel.setSort(field, asc)
                                    showSortMenu = false
                                }
                            )
                        }
                    }
                }
            }

            // Quick Space Switcher (Workspace, Starred, Recent, Trash, SAF Linked Folders)
            LazyRow(
                contentPadding = PaddingValues(horizontal = 16.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                modifier = Modifier.fillMaxWidth()
            ) {
                item {
                    FilterChip(
                        selected = snapshot.section == BrowserSection.WORKSPACE,
                        onClick = { viewModel.selectSection(BrowserSection.WORKSPACE) },
                        label = { Text("Workspace") },
                        leadingIcon = { Icon(Icons.Filled.Home, contentDescription = null, modifier = Modifier.size(16.dp)) }
                    )
                }
                item {
                    FilterChip(
                        selected = snapshot.section == BrowserSection.STARRED,
                        onClick = { viewModel.selectSection(BrowserSection.STARRED) },
                        label = { Text("Starred") },
                        leadingIcon = { Icon(Icons.Filled.Star, contentDescription = null, modifier = Modifier.size(16.dp)) }
                    )
                }
                item {
                    FilterChip(
                        selected = snapshot.section == BrowserSection.RECENT,
                        onClick = { viewModel.selectSection(BrowserSection.RECENT) },
                        label = { Text("Recent") },
                        leadingIcon = { Icon(Icons.Filled.History, contentDescription = null, modifier = Modifier.size(16.dp)) }
                    )
                }
                item {
                    FilterChip(
                        selected = snapshot.section == BrowserSection.TRASH,
                        onClick = { viewModel.selectSection(BrowserSection.TRASH) },
                        label = { Text("Trash (${snapshot.trashItems.size})") },
                        leadingIcon = { Icon(Icons.Filled.Delete, contentDescription = null, modifier = Modifier.size(16.dp)) }
                    )
                }
                items(prefs.safBookmarks, key = { it.uriString }) { bookmark ->
                    FilterChip(
                        selected = snapshot.section == BrowserSection.SAF_TREE && snapshot.safBookmark?.uriString == bookmark.uriString,
                        onClick = { viewModel.openSafBookmark(bookmark) },
                        label = { Text(bookmark.displayName, maxLines = 1, overflow = TextOverflow.Ellipsis) },
                        leadingIcon = { Icon(Icons.Filled.FolderOpen, contentDescription = null, modifier = Modifier.size(16.dp)) }
                    )
                }
                item {
                    AssistChip(
                        onClick = { safTreeLauncher.launch(null) },
                        label = { Text("Link Device Folder") },
                        leadingIcon = { Icon(Icons.Filled.DriveFolderUpload, contentDescription = null, modifier = Modifier.size(16.dp)) }
                    )
                }
            }

            // Category Filter Chips (when in Workspace)
            if (snapshot.section == BrowserSection.WORKSPACE) {
                LazyRow(
                    contentPadding = PaddingValues(horizontal = 16.dp, vertical = 4.dp),
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    val cats = listOf(
                        FileCategory.DOCUMENT,
                        FileCategory.IMAGE,
                        FileCategory.VIDEO,
                        FileCategory.AUDIO,
                        FileCategory.ARCHIVE
                    )
                    items(cats) { category ->
                        FilterChip(
                            selected = snapshot.categoryFilter == category,
                            onClick = { viewModel.toggleCategoryFilter(category) },
                            label = { Text(category.label) }
                        )
                    }
                }
            }

            // Breadcrumb Trail Bar or Trash Header
            if (snapshot.section == BrowserSection.WORKSPACE && snapshot.currentRelPath.isNotEmpty()) {
                BreadcrumbRow(
                    segments = snapshot.currentRelPath.split('/').filter { it.isNotBlank() },
                    onNavigateRoot = { viewModel.navigateToPath("") },
                    onNavigateSegment = { idx ->
                        val path = snapshot.currentRelPath.split('/').filter { it.isNotBlank() }.take(idx + 1).joinToString("/")
                        viewModel.navigateToPath(path)
                    },
                    onBackUp = { viewModel.navigateUpDirectory() }
                )
            } else if (snapshot.section == BrowserSection.TRASH && snapshot.trashItems.isNotEmpty()) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 4.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = "${snapshot.trashItems.size} item(s) in Trash",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    TextButton(onClick = { viewModel.emptyTrash() }) {
                        Icon(Icons.Filled.DeleteSweep, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(modifier = Modifier.width(6.dp))
                        Text("Empty Trash")
                    }
                }
            } else if (snapshot.section == BrowserSection.SAF_TREE) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 4.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    IconButton(onClick = { viewModel.navigateUpDirectory() }) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back up")
                    }
                    Text(
                        text = snapshot.safBreadcrumbs.joinToString(" › ") { it.second },
                        style = MaterialTheme.typography.titleSmall,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f)
                    )
                    snapshot.safBookmark?.let { bm ->
                        TextButton(onClick = { viewModel.removeSafBookmark(bm) }) {
                            Text("Unlink")
                        }
                    }
                }
            }

            // Main Content Area
            if (snapshot.section == BrowserSection.SAF_TREE) {
                SafEntriesList(
                    entries = snapshot.safEntries,
                    onFolderClick = { viewModel.openSafSubfolder(it) },
                    onImportClick = { viewModel.importSafEntryToWorkspace(it) }
                )
            } else if (snapshot.items.isEmpty()) {
                EmptyFilesView(
                    isSearch = snapshot.searchQuery.isNotBlank() || snapshot.categoryFilter != null,
                    isTrash = snapshot.section == BrowserSection.TRASH,
                    onCreateFolder = { showNewFolderDialog = true },
                    onImportFile = { openDocsLauncher.launch(arrayOf("*/*")) }
                )
            } else if (prefs.viewMode == ViewMode.LIST) {
                LazyColumn(
                    contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 6.dp, bottom = 96.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                    modifier = Modifier.fillMaxSize()
                ) {
                    items(snapshot.items, key = { it.absolutePath }) { item ->
                        val isSelected = item.absolutePath in selectedPaths
                        FileListRowCard(
                            item = item,
                            selected = isSelected,
                            selectionMode = selectedPaths.isNotEmpty(),
                            onClick = {
                                if (selectedPaths.isNotEmpty()) {
                                    viewModel.toggleSelection(item.absolutePath)
                                } else {
                                    viewModel.openFile(item) { intent ->
                                        runCatching { context.startActivity(intent) }
                                            .onFailure { onShowMessage("No external app found to open ${item.name}") }
                                    }
                                }
                            },
                            onLongClick = { viewModel.toggleSelection(item.absolutePath) },
                            onMoreClick = { activeSheetItem = item }
                        )
                    }
                }
            } else {
                LazyVerticalGrid(
                    columns = GridCells.Adaptive(minSize = 154.dp),
                    contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 6.dp, bottom = 96.dp),
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                    modifier = Modifier.fillMaxSize()
                ) {
                    items(snapshot.items, key = { it.absolutePath }) { item ->
                        val isSelected = item.absolutePath in selectedPaths
                        FileGridCard(
                            item = item,
                            selected = isSelected,
                            onClick = {
                                if (selectedPaths.isNotEmpty()) {
                                    viewModel.toggleSelection(item.absolutePath)
                                } else {
                                    viewModel.openFile(item) { intent ->
                                        runCatching { context.startActivity(intent) }
                                            .onFailure { onShowMessage("No external app found to open ${item.name}") }
                                    }
                                }
                            },
                            onLongClick = { viewModel.toggleSelection(item.absolutePath) },
                            onMoreClick = { activeSheetItem = item }
                        )
                    }
                }
            }
        }

        // Expandable Material 3 Speed-Dial FAB in Workspace
        if (snapshot.section == BrowserSection.WORKSPACE) {
            Column(
                modifier = Modifier
                    .align(Alignment.BottomEnd)
                    .padding(16.dp),
                horizontalAlignment = Alignment.End,
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                AnimatedVisibility(visible = fabExpanded) {
                    Column(
                        horizontalAlignment = Alignment.End,
                        verticalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        FabActionPill("Pick Photos / Video", Icons.Filled.PhotoLibrary) {
                            fabExpanded = false
                            photoPickerLauncher.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageAndVideo))
                        }
                        FabActionPill("Import Document", Icons.Filled.UploadFile) {
                            fabExpanded = false
                            openDocsLauncher.launch(arrayOf("*/*"))
                        }
                        FabActionPill("New Text / Note", Icons.Filled.NoteAdd) {
                            fabExpanded = false
                            showNewFileDialog = true
                        }
                        FabActionPill("New Folder", Icons.Filled.CreateNewFolder) {
                            fabExpanded = false
                            showNewFolderDialog = true
                        }
                    }
                }
                FloatingActionButton(
                    onClick = { fabExpanded = !fabExpanded },
                    modifier = Modifier.testTag("workspace_fab")
                ) {
                    Icon(
                        imageVector = if (fabExpanded) Icons.Filled.Close else Icons.Filled.Add,
                        contentDescription = "Create or import files"
                    )
                }
            }
        }
    }

    // Dialogs & Bottom Sheet
    if (showNewFolderDialog) {
        TextInputDialog(
            title = "Create New Folder",
            label = "Folder name",
            initialValue = "",
            confirmLabel = "Create",
            onDismiss = { showNewFolderDialog = false },
            onConfirm = {
                showNewFolderDialog = false
                viewModel.createFolder(it)
            }
        )
    }

    if (showNewFileDialog) {
        CreateTextFileDialog(
            onDismiss = { showNewFileDialog = false },
            onConfirm = { name, content ->
                showNewFileDialog = false
                viewModel.createTextFile(name, content)
            }
        )
    }

    renameTarget?.let { target ->
        TextInputDialog(
            title = "Rename Item",
            label = "New name",
            initialValue = target.name,
            confirmLabel = "Rename",
            onDismiss = { renameTarget = null },
            onConfirm = { newName ->
                renameTarget = null
                viewModel.renameItem(target, newName)
            }
        )
    }

    compressTargets?.let { targets ->
        val defaultName = if (targets.size == 1) "${targets.first().name.substringBeforeLast('.')}.zip" else "archive.zip"
        TextInputDialog(
            title = "Compress to ZIP",
            label = "Archive filename",
            initialValue = defaultName,
            confirmLabel = "Compress",
            onDismiss = { compressTargets = null },
            onConfirm = { zipName ->
                compressTargets = null
                viewModel.compressItemsToZip(targets, zipName)
            }
        )
    }

    encryptTargets?.let { targets ->
        EncryptToVaultDialog(
            itemCount = targets.size,
            onDismiss = { encryptTargets = null },
            onConfirm = { passphrase, deleteOriginals ->
                encryptTargets = null
                viewModel.encryptItemsToVault(targets, passphrase, deleteOriginals)
            }
        )
    }

    decryptPromptTarget?.let { target ->
        PassphrasePromptDialog(
            title = "Decrypt '${target.name}'",
            subtitle = "Enter the passphrase used when encrypting this file.",
            confirmLabel = "Decrypt",
            onDismiss = { decryptPromptTarget = null },
            onConfirm = { pass ->
                decryptPromptTarget = null
                viewModel.decryptVaultItem(target, pass)
            }
        )
    }

    activeSheetItem?.let { item ->
        FileActionBottomSheet(
            item = item,
            onDismiss = { activeSheetItem = null },
            onOpen = {
                activeSheetItem = null
                viewModel.openFile(item) { intent ->
                    runCatching { context.startActivity(intent) }
                        .onFailure { onShowMessage("No external app found to open ${item.name}") }
                }
            },
            onToggleStar = {
                activeSheetItem = null
                viewModel.toggleStar(item)
            },
            onRename = {
                activeSheetItem = null
                renameTarget = item
            },
            onCopy = {
                activeSheetItem = null
                viewModel.stageClipboard(ClipboardMode.COPY, listOf(item))
            },
            onMove = {
                activeSheetItem = null
                viewModel.stageClipboard(ClipboardMode.MOVE, listOf(item))
            },
            onCompress = {
                activeSheetItem = null
                compressTargets = listOf(item)
            },
            onExtractZip = {
                activeSheetItem = null
                viewModel.extractZip(item)
            },
            onEncrypt = {
                activeSheetItem = null
                encryptTargets = listOf(item)
            },
            onDecrypt = {
                activeSheetItem = null
                if (viewModel.getEncryptionScheme(item) == EncryptionScheme.PASSPHRASE_PBKDF2) {
                    decryptPromptTarget = item
                } else {
                    viewModel.decryptVaultItem(item, null)
                }
            },
            onSyncCloud = {
                activeSheetItem = null
                viewModel.syncItemToCloud(item)
            },
            onShare = {
                activeSheetItem = null
                runCatching {
                    val shareIntent = Intent.createChooser(viewModel.buildShareIntent(item), "Share ${item.name}")
                    context.startActivity(shareIntent)
                }.onFailure {
                    onShowMessage("Unable to share ${item.name}")
                }
            },
            onExportDevice = {
                activeSheetItem = null
                exportPendingItem = item
                exportDocLauncher.launch(item.name)
            },
            onInspect = {
                activeSheetItem = null
                viewModel.inspectFile(item)
            },
            onMoveToTrash = {
                activeSheetItem = null
                viewModel.moveItemsToTrash(listOf(item))
            },
            onRestore = {
                activeSheetItem = null
                viewModel.restoreFromTrash(item)
            },
            onDeleteForever = {
                activeSheetItem = null
                viewModel.deletePermanently(item)
            }
        )
    }
}

@Composable
private fun FabActionPill(
    label: String,
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    onClick: () -> Unit
) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Surface(
            color = MaterialTheme.colorScheme.secondaryContainer,
            shape = RoundedCornerShape(12.dp),
            tonalElevation = 2.dp
        ) {
            Text(
                text = label,
                style = MaterialTheme.typography.labelLarge,
                color = MaterialTheme.colorScheme.onSecondaryContainer,
                modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp)
            )
        }
        Spacer(modifier = Modifier.width(8.dp))
        SmallFloatingActionButton(onClick = onClick) {
            Icon(icon, contentDescription = label)
        }
    }
}

@Composable
private fun BreadcrumbRow(
    segments: List<String>,
    onNavigateRoot: () -> Unit,
    onNavigateSegment: (Int) -> Unit,
    onBackUp: () -> Unit
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 12.dp, vertical = 2.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        IconButton(onClick = onBackUp, modifier = Modifier.size(40.dp)) {
            Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Go up a folder")
        }
        Row(
            modifier = Modifier
                .weight(1f)
                .horizontalScroll(rememberScrollState()),
            verticalAlignment = Alignment.CenterVertically
        ) {
            TextButton(onClick = onNavigateRoot) { Text("Home") }
            segments.forEachIndexed { index, name ->
                Text("›", color = MaterialTheme.colorScheme.onSurfaceVariant)
                TextButton(onClick = { onNavigateSegment(index) }) {
                    Text(name, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
            }
        }
    }
}

@Composable
private fun SafEntriesList(
    entries: List<SafDocumentEntry>,
    onFolderClick: (SafDocumentEntry) -> Unit,
    onImportClick: (SafDocumentEntry) -> Unit
) {
    if (entries.isEmpty()) {
        Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
            Text(
                text = "This device folder is empty.",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
        return
    }
    LazyColumn(
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
        modifier = Modifier.fillMaxSize()
    ) {
        items(entries, key = { it.documentId }) { entry ->
            Card(
                onClick = {
                    if (entry.directory) onFolderClick(entry) else onImportClick(entry)
                },
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                shape = RoundedCornerShape(16.dp)
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(14.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Icon(
                        imageVector = if (entry.directory) Icons.Filled.Folder else Icons.Filled.Description,
                        contentDescription = null,
                        tint = if (entry.directory) com.example.ui.theme.AccentFolder else MaterialTheme.colorScheme.primary,
                        modifier = Modifier.size(32.dp)
                    )
                    Spacer(modifier = Modifier.width(12.dp))
                    Column(modifier = Modifier.weight(1f)) {
                        Text(entry.name, style = MaterialTheme.typography.titleSmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        Text(
                            text = if (entry.directory) "Folder" else "${formatByteSize(entry.sizeBytes)} · ${formatTimestampMs(entry.lastModifiedMs)}",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    if (!entry.directory) {
                        TextButton(onClick = { onImportClick(entry) }) {
                            Text("Import")
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun EmptyFilesView(
    isSearch: Boolean,
    isTrash: Boolean,
    onCreateFolder: () -> Unit,
    onImportFile: () -> Unit
) {
    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(28.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center
    ) {
        Image(
            painter = painterResource(id = R.drawable.img_empty_files),
            contentDescription = null,
            contentScale = ContentScale.Crop,
            modifier = Modifier
                .size(180.dp)
                .clip(RoundedCornerShape(24.dp))
        )
        Spacer(modifier = Modifier.height(16.dp))
        Text(
            text = when {
                isSearch -> "No matching files"
                isTrash -> "Trash is empty"
                else -> stringResource(R.string.empty_folder_title)
            },
            style = MaterialTheme.typography.titleLarge,
            color = MaterialTheme.colorScheme.onSurface
        )
        Spacer(modifier = Modifier.height(6.dp))
        Text(
            text = when {
                isSearch -> "Try adjusting your search keywords or category filter."
                isTrash -> "Deleted items stay here until you restore or permanently delete them."
                else -> stringResource(R.string.empty_folder_subtitle)
            },
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        if (!isSearch && !isTrash) {
            Spacer(modifier = Modifier.height(18.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                Button(onClick = onImportFile) { Text("Import File") }
                TextButton(onClick = onCreateFolder) { Text("New Folder") }
            }
        }
    }
}
