package com.example

import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Folder
import androidx.compose.material.icons.filled.Scanner
import androidx.compose.material.icons.filled.Usb
import androidx.compose.material.icons.outlined.Folder
import androidx.compose.material.icons.outlined.Scanner
import androidx.compose.material.icons.outlined.Usb
import androidx.compose.material3.Badge
import androidx.compose.material3.BadgedBox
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
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.navigation.NavType
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import androidx.navigation.navArgument
import com.example.ui.DeskScanViewModel
import com.example.ui.UiEvent
import com.example.ui.screens.DeviceScreen
import com.example.ui.screens.DocumentDetailScreen
import com.example.ui.screens.LibraryScreen
import com.example.ui.screens.ScanScreen
import com.example.ui.theme.DeskScanTheme
import com.example.usb.ConnectionState
import kotlinx.coroutines.launch

private const val ROUTE_SCAN = "scan"
private const val ROUTE_LIBRARY = "library"
private const val ROUTE_DEVICE = "device"
private const val ROUTE_DETAIL = "detail"
private const val ARG_DOC_ID = "docId"

private data class TopDestination(
    val route: String,
    val labelRes: Int,
    val selectedIcon: ImageVector,
    val unselectedIcon: ImageVector,
    val testTag: String,
)

class MainActivity : ComponentActivity() {

    private val appContainer by lazy { (application as DeskScanApp).container }

    private val viewModel: DeskScanViewModel by viewModels {
        DeskScanViewModel.Factory(
            usbManager = appContainer.usbScannerManager,
            repository = appContainer.scanRepository,
        )
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        appContainer.usbScannerManager.startMonitoring()
        appContainer.usbScannerManager.handleUsbIntent(intent)

        setContent {
            DeskScanTheme {
                DeskScanRootApp(viewModel = viewModel)
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        appContainer.usbScannerManager.handleUsbIntent(intent)
    }

    override fun onDestroy() {
        if (isFinishing) {
            appContainer.usbScannerManager.stopMonitoring()
        }
        super.onDestroy()
    }
}

@Composable
private fun DeskScanRootApp(viewModel: DeskScanViewModel) {
    val navController = rememberNavController()
    val backStackEntry by navController.currentBackStackEntryAsState()
    val currentRoute = backStackEntry?.destination?.route
    val isDetailScreen = currentRoute?.startsWith(ROUTE_DETAIL) == true

    val context = LocalContext.current
    val snackbarHostState = remember { SnackbarHostState() }
    val uiScope = rememberCoroutineScope()

    val isUsbHostSupported by viewModel.isUsbHostSupported.collectAsStateWithLifecycle()
    val attachedDevices by viewModel.attachedDevices.collectAsStateWithLifecycle()
    val connectionState by viewModel.connectionState.collectAsStateWithLifecycle()
    val protocolLogs by viewModel.protocolLogs.collectAsStateWithLifecycle()
    val scanSettings by viewModel.scanSettings.collectAsStateWithLifecycle()
    val isBusy by viewModel.isBusy.collectAsStateWithLifecycle()
    val allDocuments by viewModel.allDocuments.collectAsStateWithLifecycle()
    val filteredDocuments by viewModel.filteredDocuments.collectAsStateWithLifecycle()
    val searchQuery by viewModel.searchQuery.collectAsStateWithLifecycle()
    val activeFilter by viewModel.libraryFilter.collectAsStateWithLifecycle()

    // Track optional document target when launching Photo Picker to append a page
    var pendingTargetDocId by remember { mutableStateOf<Long?>(null) }
    val photoPickerLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.PickVisualMedia(),
    ) { uri ->
        if (uri != null) {
            viewModel.importImage(uri, targetDocumentId = pendingTargetDocId)
        }
        pendingTargetDocId = null
    }

    val launchPhotoPicker: (Long?) -> Unit = { targetDocId ->
        pendingTargetDocId = targetDocId
        photoPickerLauncher.launch(
            PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)
        )
    }

    LaunchedEffect(viewModel) {
        viewModel.events.collect { event ->
            when (event) {
                is UiEvent.ShowMessage -> snackbarHostState.showSnackbar(event.message)
                is UiEvent.OpenDocument -> navController.navigate("$ROUTE_DETAIL/${event.docId}")
                is UiEvent.LaunchShareIntent -> {
                    val chooser = Intent.createChooser(event.intent, "Share Scanned Document")
                    runCatching { context.startActivity(chooser) }
                        .onFailure {
                            snackbarHostState.showSnackbar("No app available to share this file")
                        }
                }
            }
        }
    }

    val destinations = remember {
        listOf(
            TopDestination(ROUTE_SCAN, R.string.nav_scan, Icons.Filled.Scanner, Icons.Outlined.Scanner, "nav_scan"),
            TopDestination(ROUTE_LIBRARY, R.string.nav_library, Icons.Filled.Folder, Icons.Outlined.Folder, "nav_library"),
            TopDestination(ROUTE_DEVICE, R.string.nav_device, Icons.Filled.Usb, Icons.Outlined.Usb, "nav_device"),
        )
    }

    val navigateTop: (String) -> Unit = { route ->
        if (currentRoute != route) {
            navController.navigate(route) {
                popUpTo(ROUTE_SCAN) { saveState = true }
                launchSingleTop = true
                restoreState = true
            }
        }
    }

    val isScannerConnected = connectionState is ConnectionState.Ready || connectionState is ConnectionState.Scanning

    BoxWithConstraints(modifier = Modifier.fillMaxSize()) {
        val useRail = maxWidth >= 600.dp

        Scaffold(
            containerColor = MaterialTheme.colorScheme.background,
            contentWindowInsets = WindowInsets.safeDrawing,
            snackbarHost = { SnackbarHost(snackbarHostState) },
            bottomBar = {
                if (!useRail && !isDetailScreen) {
                    NavigationBar(
                        windowInsets = WindowInsets.navigationBars,
                    ) {
                        destinations.forEach { dest ->
                            val selected = currentRoute == dest.route
                            NavigationBarItem(
                                selected = selected,
                                onClick = { navigateTop(dest.route) },
                                icon = {
                                    DestinationIcon(
                                        dest = dest,
                                        selected = selected,
                                        docCount = allDocuments.size,
                                        isConnected = isScannerConnected,
                                    )
                                },
                                label = { Text(stringResource(dest.labelRes)) },
                                modifier = Modifier.testTag(dest.testTag),
                            )
                        }
                    }
                }
            },
        ) { innerPadding ->
            Row(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(innerPadding),
            ) {
                if (useRail && !isDetailScreen) {
                    NavigationRail(
                        modifier = Modifier.windowInsetsPadding(WindowInsets.statusBars),
                    ) {
                        destinations.forEach { dest ->
                            val selected = currentRoute == dest.route
                            NavigationRailItem(
                                selected = selected,
                                onClick = { navigateTop(dest.route) },
                                icon = {
                                    DestinationIcon(
                                        dest = dest,
                                        selected = selected,
                                        docCount = allDocuments.size,
                                        isConnected = isScannerConnected,
                                    )
                                },
                                label = { Text(stringResource(dest.labelRes)) },
                                modifier = Modifier.testTag(dest.testTag),
                            )
                        }
                    }
                }

                Box(modifier = Modifier.weight(1f).fillMaxSize()) {
                    NavHost(
                        navController = navController,
                        startDestination = ROUTE_SCAN,
                    ) {
                        composable(ROUTE_SCAN) {
                            ScanScreen(
                                connectionState = connectionState,
                                isUsbHostSupported = isUsbHostSupported,
                                settings = scanSettings,
                                isBusy = isBusy,
                                onCheckUsb = viewModel::refreshUsbDevices,
                                onRequestPermission = viewModel::requestUsbPermission,
                                onStartScan = viewModel::startUsbScan,
                                onCancelScan = viewModel::cancelUsbScan,
                                onImportImage = { launchPhotoPicker(null) },
                                onOpenDeviceTab = { navigateTop(ROUTE_DEVICE) },
                                onColorModeChange = viewModel::setColorMode,
                                onDpiChange = viewModel::setDpi,
                                onPresetChange = viewModel::setPagePreset,
                                onCropChange = viewModel::setCustomCrop,
                                onFormatChange = viewModel::setOutputFormat,
                                onQualityChange = viewModel::setJpegQuality,
                            )
                        }
                        composable(ROUTE_LIBRARY) {
                            LibraryScreen(
                                documents = filteredDocuments,
                                totalCount = allDocuments.size,
                                searchQuery = searchQuery,
                                activeFilter = activeFilter,
                                onSearchChange = viewModel::updateSearchQuery,
                                onFilterChange = viewModel::updateLibraryFilter,
                                onOpenDocument = { docId -> navController.navigate("$ROUTE_DETAIL/$docId") },
                                onShareDocument = { doc -> viewModel.shareDocument(doc, asPdf = true) },
                                onImportImage = { launchPhotoPicker(null) },
                            )
                        }
                        composable(ROUTE_DEVICE) {
                            DeviceScreen(
                                isUsbHostSupported = isUsbHostSupported,
                                connectionState = connectionState,
                                attachedDevices = attachedDevices,
                                protocolLogs = protocolLogs,
                                onRefreshUsb = viewModel::refreshUsbDevices,
                                onRequestPermission = { name -> viewModel.requestUsbPermission(name) },
                                onTestStatus = viewModel::testScannerStatus,
                                onResetUsb = viewModel::resetUsbSession,
                                onClearLogs = viewModel::clearLogs,
                                onCopiedNotice = { msg ->
                                    uiScope.launch { snackbarHostState.showSnackbar(msg) }
                                },
                            )
                        }
                        composable(
                            route = "$ROUTE_DETAIL/{$ARG_DOC_ID}",
                            arguments = listOf(navArgument(ARG_DOC_ID) { type = NavType.LongType }),
                        ) { entry ->
                            val docId = entry.arguments?.getLong(ARG_DOC_ID) ?: -1L
                            val docFlow = remember(docId) { viewModel.observeDocument(docId) }
                            val doc by docFlow.collectAsStateWithLifecycle()

                            DocumentDetailScreen(
                                docWithPages = doc,
                                isBusy = isBusy,
                                onBack = { navController.popBackStack() },
                                onRename = { newTitle -> viewModel.renameDocument(docId, newTitle) },
                                onDeleteDocument = { viewModel.deleteDocument(it) },
                                onDeletePage = { viewModel.deletePage(it) },
                                onAddPageFromGallery = { launchPhotoPicker(docId) },
                                onEnhancePage = { page, rot, bright, contrast, mode ->
                                    viewModel.applyPageEnhancement(page, rot, bright, contrast, mode)
                                },
                                onSaveToDevice = { d, asPdf -> viewModel.saveToDevice(d, asPdf) },
                                onShare = { d, asPdf -> viewModel.shareDocument(d, asPdf) },
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun DestinationIcon(
    dest: TopDestination,
    selected: Boolean,
    docCount: Int,
    isConnected: Boolean,
) {
    val icon = if (selected) dest.selectedIcon else dest.unselectedIcon
    when (dest.route) {
        ROUTE_LIBRARY -> {
            BadgedBox(
                badge = {
                    if (docCount > 0) {
                        Badge { Text(docCount.coerceAtMost(99).toString()) }
                    }
                },
            ) {
                Icon(imageVector = icon, contentDescription = stringResource(dest.labelRes))
            }
        }
        ROUTE_DEVICE -> {
            BadgedBox(
                badge = {
                    if (isConnected) {
                        Badge(containerColor = MaterialTheme.colorScheme.primary)
                    }
                },
            ) {
                Icon(imageVector = icon, contentDescription = stringResource(dest.labelRes))
            }
        }
        else -> {
            Icon(imageVector = icon, contentDescription = stringResource(dest.labelRes))
        }
    }
}
