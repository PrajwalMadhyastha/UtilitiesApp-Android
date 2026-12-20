package com.prajwal.utilities.tools.wealthtracker

import androidx.compose.foundation.layout.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.BarChart
import androidx.compose.material.icons.filled.EmojiEvents
import androidx.compose.material.icons.filled.PieChart
import androidx.compose.material.icons.filled.Wallet
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.LockOpen
import androidx.compose.material.icons.filled.Visibility
import androidx.compose.material.icons.filled.VisibilityOff
import androidx.compose.ui.Alignment
import androidx.compose.ui.platform.LocalContext
import androidx.fragment.app.FragmentActivity
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.compose.ui.platform.LocalLifecycleOwner
import kotlinx.coroutines.launch
import com.prajwal.utilities.tools.wealthtracker.components.ZerodhaImportPreviewSheet
import com.prajwal.utilities.tools.wealthtracker.tabs.AllocateTab
import com.prajwal.utilities.tools.wealthtracker.tabs.HoldingsTab
import com.prajwal.utilities.tools.wealthtracker.tabs.MilestonesTab
import com.prajwal.utilities.tools.wealthtracker.tabs.PortfolioTab
import com.prajwal.utilities.tools.wealthtracker.tabs.ReportsTab
import androidx.compose.material.icons.filled.List
import androidx.compose.material.icons.filled.MoreVert
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import android.widget.Toast
import android.net.Uri

private enum class WealthTab(val label: String, val icon: ImageVector) {
    PORTFOLIO("Portfolio", Icons.Default.Wallet),
    HOLDINGS("Holdings", Icons.Default.List),
    MILESTONES("Milestones", Icons.Default.EmojiEvents),
    REPORTS("Reports", Icons.Default.BarChart),
    ALLOCATE("Allocate", Icons.Default.PieChart)
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun WealthTrackerScreen(
    viewModel: WealthTrackerViewModel,
    onNavigateBack: () -> Unit
) {
    val snapshots by viewModel.snapshots.collectAsState()
    val transactions by viewModel.transactions.collectAsState()
    val dividendEvents by viewModel.dividendEvents.collectAsState()
    val calculatorSettings by viewModel.calculatorSettings.collectAsState()
    val holdings by viewModel.holdings.collectAsState()
    val isSyncing by viewModel.isSyncing.collectAsState()
    val searchResults by viewModel.searchResults.collectAsState()
    val holdingsSortOption by viewModel.holdingsSortOption.collectAsState()
    val holdingsSortAscending by viewModel.holdingsSortAscending.collectAsState()
    val autoSnapshotEnabled by viewModel.autoSnapshotEnabled.collectAsState()
    val autoSnapshotDayOfMonth by viewModel.autoSnapshotDayOfMonth.collectAsState()
    val includeRetirementInTotal by viewModel.includeRetirementInTotal.collectAsState()
    val nifty50Prices by viewModel.nifty50Prices.collectAsState()
    val bangaloreMetalPrices by viewModel.bangaloreMetalPrices.collectAsState()
    var selectedTab by remember { mutableStateOf(WealthTab.PORTFOLIO) }

    val isBiometricEnabled by viewModel.isBiometricEnabled.collectAsState()
    val isAuthenticated by viewModel.isAuthenticated.collectAsState()

    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val coroutineScope = rememberCoroutineScope()

    val exportLauncher = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/json")) { uri ->
        if (uri != null) {
            viewModel.exportData(uri, context.contentResolver) { success ->
                val msg = if (success) "Export successful" else "Export failed"
                Toast.makeText(context, msg, Toast.LENGTH_SHORT).show()
            }
        }
    }

    // FIX #4: Store the picked URI so we can show a confirmation dialog before importing.
    // Immediately calling importData would silently create duplicates on repeated imports.
    var pendingImportUri by remember { mutableStateOf<Uri?>(null) }

    val importLauncher = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) {
            pendingImportUri = uri  // Defer — show confirmation dialog first
        }
    }

    // Zerodha tradebook import: pick CSVs → preview sheet → confirm
    val zerodhaImport by viewModel.zerodhaImport.collectAsState()
    val zerodhaLauncher = rememberLauncherForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { uris ->
        if (uris.isNotEmpty()) viewModel.previewZerodhaImport(uris, context.contentResolver)
    }
    val detailsLauncher = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("text/csv")) { uri ->
        if (uri != null) {
            viewModel.exportZerodhaImportDetails(uri, context.contentResolver) { success ->
                val msg = if (success) "Import details saved" else "Export failed"
                Toast.makeText(context, msg, Toast.LENGTH_SHORT).show()
            }
        }
    }
    when (val state = zerodhaImport) {
        is ZerodhaImportState.Preview -> ZerodhaImportPreviewSheet(
            plan = state.plan,
            fileNames = state.files.map { it.name },
            skippedLines = state.skippedLines,
            amfiUnavailable = state.amfiUnavailable,
            onConfirm = { viewModel.confirmZerodhaImport(it) },
            onDismiss = { viewModel.dismissZerodhaImport() },
            onExportDetails = {
                val stamp = java.text.SimpleDateFormat("yyyyMMdd-HHmm", java.util.Locale.US).format(java.util.Date())
                detailsLauncher.launch("zerodha-import-details-$stamp.csv")
            }
        )
        is ZerodhaImportState.Loading -> AlertDialog(
            onDismissRequest = {},
            confirmButton = {},
            title = { Text("Zerodha import") },
            text = {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    CircularProgressIndicator(modifier = Modifier.size(24.dp))
                    Spacer(Modifier.width(16.dp))
                    Text(state.message)
                }
            }
        )
        is ZerodhaImportState.Done -> LaunchedEffect(state) {
            Toast.makeText(context, state.message, Toast.LENGTH_LONG).show()
            viewModel.dismissZerodhaImport()
        }
        is ZerodhaImportState.Failed -> AlertDialog(
            onDismissRequest = { viewModel.dismissZerodhaImport() },
            title = { Text("Zerodha import") },
            text = { Text(state.message) },
            confirmButton = { TextButton(onClick = { viewModel.dismissZerodhaImport() }) { Text("OK") } }
        )
        ZerodhaImportState.Idle -> Unit
    }

    // Import confirmation dialog
    pendingImportUri?.let { uri ->
        AlertDialog(
            onDismissRequest = { pendingImportUri = null },
            title = { Text("Import Data") },
            text = {
                Text(
                    "This will add all holdings and snapshots from the backup file to your existing data.\n\n" +
                    "⚠\uFE0F Importing the same backup more than once will create duplicate entries."
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    pendingImportUri = null
                    viewModel.importData(uri, context.contentResolver) { success ->
                        val msg = if (success) "Import successful" else "Import failed"
                        Toast.makeText(context, msg, Toast.LENGTH_SHORT).show()
                    }
                }) { Text("Import") }
            },
            dismissButton = {
                TextButton(onClick = { pendingImportUri = null }) { Text("Cancel") }
            }
        )
    }

    var showAutoSnapshotDialog by remember { mutableStateOf(false) }

    if (showAutoSnapshotDialog) {
        var localEnabled by remember { mutableStateOf(autoSnapshotEnabled) }
        var localDay by remember { mutableStateOf(autoSnapshotDayOfMonth.toString()) }
        var inputError by remember { mutableStateOf(false) }

        AlertDialog(
            onDismissRequest = { showAutoSnapshotDialog = false },
            title = { Text("Auto Snapshot Settings") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(16.dp)) {
                    Text(
                        "Automatically take a portfolio snapshot once a month on your chosen day after a background sync completes.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Text("Enable Auto Snapshots")
                        Switch(checked = localEnabled, onCheckedChange = { localEnabled = it })
                    }
                    if (localEnabled) {
                        OutlinedTextField(
                            value = localDay,
                            onValueChange = { 
                                localDay = it
                                val day = it.toIntOrNull()
                                inputError = day == null || day !in 1..31
                            },
                            label = { Text("Day of Month (1-31)") },
                            keyboardOptions = androidx.compose.foundation.text.KeyboardOptions(keyboardType = androidx.compose.ui.text.input.KeyboardType.Number),
                            isError = inputError,
                            supportingText = if (inputError) { { Text("Enter a valid day between 1 and 31") } } else null
                        )
                    }
                }
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        if (!inputError) {
                            viewModel.updateAutoSnapshotEnabled(localEnabled)
                            localDay.toIntOrNull()?.let { viewModel.updateAutoSnapshotDayOfMonth(it) }
                            showAutoSnapshotDialog = false
                        }
                    },
                    enabled = !inputError
                ) { Text("Save") }
            },
            dismissButton = {
                TextButton(onClick = { showAutoSnapshotDialog = false }) { Text("Cancel") }
            }
        )
    }

    val currentIsAuthenticated by rememberUpdatedState(isAuthenticated)
    val currentIsBiometricEnabled by rememberUpdatedState(isBiometricEnabled)

    var showSyncStatusScreen by remember { mutableStateOf(false) }

    if (showSyncStatusScreen) {
        androidx.compose.ui.window.Dialog(
            onDismissRequest = { showSyncStatusScreen = false },
            properties = androidx.compose.ui.window.DialogProperties(usePlatformDefaultWidth = false)
        ) {
            com.prajwal.utilities.tools.wealthtracker.components.SyncStatusScreen(
                viewModel = viewModel,
                onNavigateBack = { showSyncStatusScreen = false }
            )
        }
    }

    // Register device-lock listener (idempotent) and manage biometric unlock prompt
    LaunchedEffect(Unit) {
        BiometricSessionManager.ensureRegistered(context)
    }

    var isPromptShowing by remember { mutableStateOf(false) }
    var hasAutoPrompted by remember { mutableStateOf(false) }

    val triggerUnlock: () -> Unit = {
        if (!isPromptShowing) {
            val activity = context as? FragmentActivity
            if (activity != null && BiometricHelper.isBiometricAvailable(activity)) {
                isPromptShowing = true
                coroutineScope.launch {
                    try {
                        val success = BiometricHelper.authenticate(
                            activity = activity,
                            title = "Unlock Wealth Tracker",
                            subtitle = "Verify your identity to access your portfolio"
                        )
                        if (success) {
                            viewModel.setAuthenticated(true)
                        }
                    } finally {
                        isPromptShowing = false
                    }
                }
            }
        }
    }

    LaunchedEffect(isBiometricEnabled, isAuthenticated) {
        if (!isBiometricEnabled || isAuthenticated) {
            hasAutoPrompted = false
        } else if (!hasAutoPrompted && !isPromptShowing &&
            lifecycleOwner.lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED)
        ) {
            hasAutoPrompted = true
            triggerUnlock()
        }
    }

    // Observe lifecycle to auto-prompt on resume when locked; stay unlocked across app switches
    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_STOP) {
                if (!isPromptShowing) {
                    hasAutoPrompted = false
                }
            } else if (event == Lifecycle.Event.ON_RESUME) {
                if (currentIsBiometricEnabled && !currentIsAuthenticated && !hasAutoPrompted && !isPromptShowing) {
                    hasAutoPrompted = true
                    triggerUnlock()
                }
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose {
            lifecycleOwner.lifecycle.removeObserver(observer)
        }
    }

    if (isBiometricEnabled && !isAuthenticated) {
        Scaffold(
            topBar = {
                TopAppBar(
                    title = { Text("Wealth Tracker", fontWeight = FontWeight.Bold) },
                    colors = TopAppBarDefaults.topAppBarColors(
                        containerColor = MaterialTheme.colorScheme.primaryContainer,
                        titleContentColor = MaterialTheme.colorScheme.onPrimaryContainer
                    ),
                    navigationIcon = {
                        IconButton(onClick = onNavigateBack) {
                            Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back")
                        }
                    }
                )
            }
        ) { padding ->
            Box(modifier = Modifier.fillMaxSize().padding(padding), contentAlignment = Alignment.Center) {
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    Icon(Icons.Default.Lock, contentDescription = "Locked", modifier = Modifier.size(64.dp), tint = MaterialTheme.colorScheme.primary)
                    Spacer(modifier = Modifier.height(16.dp))
                    Text("Wealth Tracker is locked", style = MaterialTheme.typography.titleLarge)
                    Spacer(modifier = Modifier.height(16.dp))
                    Button(onClick = triggerUnlock) {
                        Text("Unlock")
                    }
                }
            }
        }
        return
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = {
                    Column {
                        Text("Wealth Tracker", fontWeight = FontWeight.Bold)
                        Text(
                            "Your personal portfolio hub",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onPrimaryContainer.copy(alpha = 0.7f)
                        )
                    }
                },
                colors = TopAppBarDefaults.topAppBarColors(
                    containerColor = MaterialTheme.colorScheme.primaryContainer,
                    titleContentColor = MaterialTheme.colorScheme.onPrimaryContainer
                ),
                navigationIcon = {
                    IconButton(onClick = onNavigateBack) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back")
                    }
                },
                actions = {
                    val hideValues by viewModel.hideValues.collectAsState()
                    LaunchedEffect(hideValues) {
                        com.prajwal.utilities.tools.wealthtracker.data.MilestoneCalculator.isValuesHidden = hideValues
                    }

                    IconButton(onClick = { viewModel.toggleHideValues() }) {
                        Icon(
                            imageVector = if (hideValues) Icons.Default.VisibilityOff else Icons.Default.Visibility,
                            contentDescription = "Toggle Hide Values"
                        )
                    }

                    if (BiometricHelper.isBiometricAvailable(context)) {
                        IconButton(onClick = { viewModel.toggleBiometric() }) {
                            Icon(
                                imageVector = if (isBiometricEnabled) Icons.Default.Lock else Icons.Default.LockOpen,
                                contentDescription = "Toggle Biometric Lock"
                            )
                        }
                    }

                    var showMenu by remember { mutableStateOf(false) }
                    IconButton(onClick = { showMenu = true }) {
                        Icon(Icons.Default.MoreVert, contentDescription = "More Options")
                    }
                    DropdownMenu(
                        expanded = showMenu,
                        onDismissRequest = { showMenu = false }
                    ) {
                        DropdownMenuItem(
                            text = { Text("Export Data") },
                            onClick = {
                                showMenu = false
                                val sdf = java.text.SimpleDateFormat("yyyy-MM-dd_HH-mm-ss", java.util.Locale.getDefault())
                                val fileName = "wealth_tracker_backup_${sdf.format(java.util.Date())}.json"
                                exportLauncher.launch(fileName)
                            }
                        )
                        DropdownMenuItem(
                            text = { Text("Import Data") },
                            onClick = {
                                showMenu = false
                                importLauncher.launch(arrayOf("application/json", "*/*"))
                            }
                        )
                        DropdownMenuItem(
                            text = { Text("Import Zerodha Tradebook (CSV)") },
                            onClick = {
                                showMenu = false
                                zerodhaLauncher.launch(arrayOf("text/csv", "text/comma-separated-values", "text/plain", "application/vnd.ms-excel"))
                            }
                        )
                        DropdownMenuItem(
                            text = { Text("Price Sync Status") },
                            onClick = {
                                showMenu = false
                                showSyncStatusScreen = true
                            }
                        )
                        DropdownMenuItem(
                            text = { Text("Auto Snapshots") },
                            onClick = {
                                showMenu = false
                                showAutoSnapshotDialog = true
                            }
                        )
                        DropdownMenuItem(
                            text = { Text("Sync Dividends") },
                            onClick = {
                                showMenu = false
                                viewModel.syncDividends { msg ->
                                    Toast.makeText(context, msg, Toast.LENGTH_SHORT).show()
                                }
                            }
                        )
                    }
                }
            )
        }
    ) { paddingValues ->
        val syncProgress by viewModel.syncProgress.collectAsState()
        val syncMessage by viewModel.syncMessage.collectAsState()

        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(paddingValues)
        ) {
            if (isSyncing) {
                LinearProgressIndicator(
                    progress = { syncProgress },
                    modifier = Modifier.fillMaxWidth(),
                    trackColor = MaterialTheme.colorScheme.surfaceVariant
                )
                Text(
                    text = syncMessage,
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp)
                )
            }

            // Tab row
            ScrollableTabRow(
                selectedTabIndex = selectedTab.ordinal,
                edgePadding = 16.dp,
                containerColor = MaterialTheme.colorScheme.surface,
                contentColor = MaterialTheme.colorScheme.primary
            ) {
                WealthTab.entries.forEach { tab ->
                    Tab(
                        selected = selectedTab == tab,
                        onClick = { selectedTab = tab },
                        text = { Text(tab.label, fontWeight = if (selectedTab == tab) FontWeight.Bold else FontWeight.Normal, style = MaterialTheme.typography.labelMedium) },
                        icon = { Icon(tab.icon, contentDescription = tab.label, modifier = Modifier) }
                    )
                }
            }

            // Tab content
            when (selectedTab) {
                WealthTab.HOLDINGS -> HoldingsTab(
                    holdings = holdings,
                    transactions = transactions,
                    isSyncing = isSyncing,
                    searchResults = searchResults,
                    sortOption = holdingsSortOption,
                    sortAscending = holdingsSortAscending,
                    nifty50Prices = nifty50Prices,
                    onSortOptionChanged = viewModel::onSortChipClicked,
                    onSearchQueryChanged = viewModel::updateSearchQuery,
                    onAddHolding = viewModel::addHolding,
                    onUpdateHolding = viewModel::updateHolding,
                    onTopUpHolding = viewModel::topUpHolding,
                    onSellHolding = viewModel::sellHolding,
                    onDeleteHolding = viewModel::deleteHolding,
                    onAddTransaction = viewModel::addTransaction,
                    onUpdateTransaction = viewModel::updateTransaction,
                    onDeleteTransaction = viewModel::deleteTransaction,
                    onSyncNow = {
                        viewModel.syncPricesNow { msg ->
                            Toast.makeText(context, msg, Toast.LENGTH_SHORT).show()
                        }
                    },
                    onRefreshHolding = { holding ->
                        viewModel.refreshHoldingPrice(holding) { msg ->
                            Toast.makeText(context, msg, Toast.LENGTH_SHORT).show()
                        }
                    }
                )

                WealthTab.PORTFOLIO -> {
                    val totalDividends by viewModel.totalDividendsEarned.collectAsState()
                    PortfolioTab(
                        snapshots = snapshots,
                        holdings = holdings,
                        transactions = transactions,
                        isSyncing = isSyncing,
                        includeRetirement = includeRetirementInTotal,
                        lastAutoSyncTimestamp = viewModel.lastAutoSyncTimestamp.collectAsState().value,
                        nifty50Prices = nifty50Prices,
                        bangaloreMetalPrices = bangaloreMetalPrices,
                        totalDividendsEarned = totalDividends,
                    onToggleIncludeRetirement = viewModel::toggleIncludeRetirementInTotal,
                    onSyncNow = {
                        viewModel.syncPricesNow { msg ->
                            Toast.makeText(context, msg, Toast.LENGTH_SHORT).show()
                        }
                    },
                    onSave = { snapshot ->
                        viewModel.saveSnapshot(snapshot)
                    },
                    onUpdate = viewModel::updateSnapshot,
                    onDelete = viewModel::deleteSnapshot
                )
                }

                WealthTab.REPORTS -> ReportsTab(
                    snapshots = snapshots,
                    transactions = transactions,
                    dividendEvents = dividendEvents,
                    includeRetirement = includeRetirementInTotal,
                    holdings = holdings,
                    expectedReturnPercent = calculatorSettings.expectedReturnPercent,
                    expenseRatioSyncFailed = viewModel.expenseRatioSyncFailed.collectAsState().value,
                    portfolioXirr = viewModel.portfolioXirr.collectAsState().value,
                    growthHistory = viewModel.growthHistory.collectAsState().value,
                    onLoadGrowthHistory = viewModel::loadGrowthHistory
                )

                WealthTab.MILESTONES -> MilestonesTab(
                    latestSnapshot = snapshots.firstOrNull(),
                    settings = calculatorSettings,
                    includeRetirement = includeRetirementInTotal,
                    onMonthlyInvestmentChange = viewModel::updateMonthlyInvestment,
                    onStepupChange = viewModel::updateAnnualStepup,
                    onStepupMonthChange = viewModel::updateStepupMonth,
                    onReturnChange = viewModel::updateExpectedReturn
                )

                WealthTab.ALLOCATE -> AllocateTab(
                    holdings = holdings,
                    savedGroupPercents = viewModel.allocationPercents.collectAsState().value,
                    savedHoldingPercents = viewModel.allocationHoldingPercents.collectAsState().value,
                    onGroupPercentsChange = viewModel::updateAllocationPercents,
                    onHoldingPercentsChange = viewModel::updateAllocationHoldingPercents
                )
            }
        }
    }
}
