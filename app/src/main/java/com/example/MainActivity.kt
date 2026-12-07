package com.example

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CloudSync
import androidx.compose.material.icons.filled.Folder
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.PieChart
import androidx.compose.material.icons.outlined.CloudSync
import androidx.compose.material.icons.outlined.Folder
import androidx.compose.material.icons.outlined.Lock
import androidx.compose.material.icons.outlined.PieChart
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.NavigationRail
import androidx.compose.material3.NavigationRailItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.credentials.CredentialManager
import androidx.lifecycle.ViewModelProvider.AndroidViewModelFactory.Companion.APPLICATION_KEY
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import com.example.auth.GoogleAuthHelper
import com.example.data.crypto.CryptoManager
import com.example.data.local.LocalFileRepository
import com.example.data.local.PreferencesRepository
import com.example.data.model.ThemeMode
import com.example.data.remote.CloudSyncRepository
import com.example.ui.FileManagerViewModel
import com.example.ui.components.FileInspectorDialog
import com.example.ui.screens.AuthScreen
import com.example.ui.screens.CloudSyncScreen
import com.example.ui.screens.FilesBrowserScreen
import com.example.ui.screens.ImageViewerOverlay
import com.example.ui.screens.StorageAnalyticsScreen
import com.example.ui.screens.TextEditorOverlay
import com.example.ui.screens.VaultScreen
import com.example.ui.theme.PriyanshFileManagerTheme
import com.google.firebase.Firebase
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.auth.auth
import com.google.firebase.firestore.FirebaseFirestore
import kotlinx.coroutines.launch

private enum class MainTab(
    val titleRes: Int,
    val selectedIcon: ImageVector,
    val unselectedIcon: ImageVector,
    val testTag: String
) {
    FILES(R.string.nav_files, Icons.Filled.Folder, Icons.Outlined.Folder, "tab_files"),
    VAULT(R.string.nav_vault, Icons.Filled.Lock, Icons.Outlined.Lock, "tab_vault"),
    CLOUD(R.string.nav_cloud, Icons.Filled.CloudSync, Icons.Outlined.CloudSync, "tab_cloud"),
    STORAGE(R.string.nav_storage, Icons.Filled.PieChart, Icons.Outlined.PieChart, "tab_storage")
}

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent {
            AppContent()
        }
    }
}

@Composable
fun AppContent() {
    var currentUser by remember { mutableStateOf(Firebase.auth.currentUser) }

    DisposableEffect(Unit) {
        val listener = FirebaseAuth.AuthStateListener { auth ->
            currentUser = auth.currentUser
        }
        Firebase.auth.addAuthStateListener(listener)
        onDispose { Firebase.auth.removeAuthStateListener(listener) }
    }

    val user = currentUser
    if (user == null) {
        PriyanshFileManagerTheme {
            AuthScreen(
                onAuthSuccess = {
                    currentUser = Firebase.auth.currentUser
                }
            )
        }
    } else {
        val uid = user.uid
        val displayName = user.displayName?.takeIf { it.isNotBlank() } ?: "Priyansh User"
        val email = user.email
        key(uid) {
            MainShell(
                currentUserId = uid,
                userDisplayName = displayName,
                userEmail = email
            )
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun MainShell(
    currentUserId: String,
    userDisplayName: String,
    userEmail: String?
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val credentialManager = remember(context) { CredentialManager.create(context) }

    val viewModel: FileManagerViewModel = viewModel(
        key = currentUserId,
        factory = viewModelFactory {
            initializer {
                val app = checkNotNull(this[APPLICATION_KEY]) {
                    "APPLICATION_KEY missing from CreationExtras"
                }
                val databaseId = app.getString(R.string.firestore_database_id)
                val db = FirebaseFirestore.getInstance(databaseId)
                val crypto = CryptoManager()
                FileManagerViewModel(
                    localRepo = LocalFileRepository(app, crypto),
                    prefsRepo = PreferencesRepository(app),
                    cloudRepo = CloudSyncRepository(db = db, cryptoManager = crypto),
                    cryptoManager = crypto,
                    currentUserId = currentUserId,
                    userDisplayName = userDisplayName,
                    userEmail = userEmail
                )
            }
        }
    )

    val prefs by viewModel.preferences.collectAsStateWithLifecycle()
    val browserSnapshot by viewModel.browserState.collectAsStateWithLifecycle()
    val selectedPaths by viewModel.selectedPaths.collectAsStateWithLifecycle()
    val clipboard by viewModel.clipboard.collectAsStateWithLifecycle()
    val vaultUnlocked by viewModel.vaultUnlocked.collectAsStateWithLifecycle()
    val isBusy by viewModel.isBusy.collectAsStateWithLifecycle()
    val profileState by viewModel.userProfileState.collectAsStateWithLifecycle()
    val cloudFilesState by viewModel.cloudFilesState.collectAsStateWithLifecycle()
    val activityLogsState by viewModel.activityLogsState.collectAsStateWithLifecycle()
    val inspectionDetails by viewModel.inspectionDetails.collectAsStateWithLifecycle()
    val textPreview by viewModel.textPreview.collectAsStateWithLifecycle()
    val imagePreview by viewModel.imagePreview.collectAsStateWithLifecycle()

    val snackbarHostState = remember { SnackbarHostState() }
    var activeTab by remember { mutableStateOf(MainTab.FILES) }

    LaunchedEffect(viewModel) {
        viewModel.snackbar.collect { msg ->
            snackbarHostState.showSnackbar(msg)
        }
    }

    val darkTheme = when (prefs.themeMode) {
        ThemeMode.SYSTEM -> isSystemInDarkTheme()
        ThemeMode.LIGHT -> false
        ThemeMode.DARK -> true
    }

    PriyanshFileManagerTheme(
        darkTheme = darkTheme,
        dynamicColor = prefs.dynamicColor
    ) {
        when {
            textPreview != null -> {
                TextEditorOverlay(
                    state = textPreview!!,
                    onSave = { viewModel.saveTextPreview(it) },
                    onClose = { viewModel.closeTextPreview() }
                )
            }
            imagePreview != null -> {
                ImageViewerOverlay(
                    state = imagePreview!!,
                    onClose = { viewModel.closeImagePreview() }
                )
            }
            else -> {
                BoxWithConstraints(modifier = Modifier.fillMaxSize()) {
                    val useRail = maxWidth >= 600.dp

                    Row(modifier = Modifier.fillMaxSize()) {
                        if (useRail) {
                            NavigationRail(
                                modifier = Modifier.fillMaxHeight(),
                                containerColor = MaterialTheme.colorScheme.surface
                            ) {
                                MainTab.entries.forEach { tab ->
                                    val selected = activeTab == tab
                                    NavigationRailItem(
                                        selected = selected,
                                        onClick = { activeTab = tab },
                                        icon = {
                                            Icon(
                                                imageVector = if (selected) tab.selectedIcon else tab.unselectedIcon,
                                                contentDescription = stringResource(tab.titleRes)
                                            )
                                        },
                                        label = { Text(stringResource(tab.titleRes)) },
                                        modifier = Modifier.testTag(tab.testTag)
                                    )
                                }
                            }
                        }

                        Scaffold(
                            modifier = Modifier.weight(1f),
                            contentWindowInsets = WindowInsets.safeDrawing,
                            snackbarHost = { SnackbarHost(snackbarHostState) },
                            topBar = {
                                TopAppBar(
                                    title = {
                                        Text(
                                            text = when (activeTab) {
                                                MainTab.FILES -> stringResource(R.string.app_name)
                                                MainTab.VAULT -> "Encryption Vault"
                                                MainTab.CLOUD -> "Cloud Sync"
                                                MainTab.STORAGE -> "Storage & Settings"
                                            },
                                            style = MaterialTheme.typography.titleLarge
                                        )
                                    },
                                    colors = TopAppBarDefaults.topAppBarColors(
                                        containerColor = MaterialTheme.colorScheme.background
                                    )
                                )
                            },
                            bottomBar = {
                                if (!useRail) {
                                    NavigationBar {
                                        MainTab.entries.forEach { tab ->
                                            val selected = activeTab == tab
                                            NavigationBarItem(
                                                selected = selected,
                                                onClick = { activeTab = tab },
                                                icon = {
                                                    Icon(
                                                        imageVector = if (selected) tab.selectedIcon else tab.unselectedIcon,
                                                        contentDescription = stringResource(tab.titleRes)
                                                    )
                                                },
                                                label = { Text(stringResource(tab.titleRes)) },
                                                modifier = Modifier.testTag(tab.testTag)
                                            )
                                        }
                                    }
                                }
                            }
                        ) { innerPadding ->
                            Box(
                                modifier = Modifier
                                    .fillMaxSize()
                                    .padding(innerPadding),
                                contentAlignment = Alignment.TopCenter
                            ) {
                                Box(
                                    modifier = Modifier
                                        .widthIn(max = 920.dp)
                                        .fillMaxSize()
                                ) {
                                    when (activeTab) {
                                        MainTab.FILES -> FilesBrowserScreen(
                                            viewModel = viewModel,
                                            snapshot = browserSnapshot,
                                            prefs = prefs,
                                            selectedPaths = selectedPaths,
                                            clipboard = clipboard,
                                            onShowMessage = { msg ->
                                                scope.launch { snackbarHostState.showSnackbar(msg) }
                                            }
                                        )
                                        MainTab.VAULT -> VaultScreen(
                                            viewModel = viewModel,
                                            vaultItems = browserSnapshot.vaultItems,
                                            prefs = prefs,
                                            vaultUnlocked = vaultUnlocked,
                                            onShowMessage = { msg ->
                                                scope.launch { snackbarHostState.showSnackbar(msg) }
                                            }
                                        )
                                        MainTab.CLOUD -> CloudSyncScreen(
                                            viewModel = viewModel,
                                            profileState = profileState,
                                            cloudFilesState = cloudFilesState,
                                            activityLogsState = activityLogsState,
                                            isBusy = isBusy,
                                            onSignOutClick = {
                                                GoogleAuthHelper.signOut(credentialManager, scope)
                                            }
                                        )
                                        MainTab.STORAGE -> StorageAnalyticsScreen(
                                            viewModel = viewModel,
                                            summary = browserSnapshot.storageSummary,
                                            prefs = prefs
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }

        inspectionDetails?.let { details ->
            FileInspectorDialog(
                details = details,
                onDismiss = { viewModel.closeInspection() }
            )
        }
    }
}
