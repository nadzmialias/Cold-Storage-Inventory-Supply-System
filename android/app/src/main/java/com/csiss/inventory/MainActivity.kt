package com.csiss.inventory

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import androidx.core.content.ContextCompat
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.view.WindowCompat
import androidx.lifecycle.viewmodel.compose.viewModel
import com.csiss.inventory.ui.claims.ClaimScreen
import com.csiss.inventory.ui.claims.clearClaimEvidenceImageCache
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import com.csiss.inventory.data.ClaimRepository
import com.csiss.inventory.data.SupabaseClientProvider
import com.csiss.inventory.ui.auth.AuthViewModel
import com.csiss.inventory.ui.auth.CsissAuthGate
import com.csiss.inventory.ui.components.CsissBrandBadge
import com.csiss.inventory.ui.components.SupplierClaimIcon
import com.csiss.inventory.ui.components.FluentuiSystemIconsAlert
import com.csiss.inventory.ui.components.FluentuiSystemIconsBox
import com.csiss.inventory.ui.components.FluentuiSystemIconsClipboardBulletListRtl
import com.csiss.inventory.ui.components.FluentuiSystemIconsPerson
import com.csiss.inventory.ui.components.FluentuiSystemIconsSupplier
import com.csiss.inventory.ui.components.FluentuiSystemIconsTemperature
import com.csiss.inventory.ui.components.HeroiconsUserGroup
import com.csiss.inventory.ui.components.MaterialIconsInventory
import com.csiss.inventory.ui.components.VscodeCodiconsGraphLine
import com.csiss.inventory.ui.inventory.InventoryScreen
import com.csiss.inventory.ui.notification.AlertNotificationHelper
import com.csiss.inventory.ui.notification.AlertViewModel
import com.csiss.inventory.ui.notification.NotificationScreen
import com.csiss.inventory.ui.profile.ProfileScreen
import com.csiss.inventory.ui.reorder.ReorderScreen
import com.csiss.inventory.ui.reorder.SupplierReorderScreen
import com.csiss.inventory.ui.report.ReportScreen
import com.csiss.inventory.ui.stock.StockScreen
import com.csiss.inventory.ui.supplier.SupplierScreen
import com.csiss.inventory.ui.temperature.TemperatureScreen
import com.csiss.inventory.ui.theme.CSISSTheme
import com.csiss.inventory.ui.user.UserManagementScreen
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext


sealed class Screen(val route: String) {
    object Stock : Screen("stock")
    object Inventory : Screen("inventory")
    object Temperature : Screen("temperature")
    object Alerts : Screen("alerts")
    object Profile : Screen("profile")
    object Supplier : Screen("supplier")
    object UserManagement : Screen("user_management")
    object Reorder : Screen("reorder")
    object Reports : Screen("reports")
    object Claims : Screen("claims")
}

class MainActivity : ComponentActivity() {
    private var pendingRouteFromIntent by mutableStateOf<String?>(null)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        // Prevent Android from stacking a fresh MainActivity (resetting to Stock) when tapping the
        // launcher icon after the task was opened via Android Studio, APK installer, invite flow, or a notification.
        if (
            !isTaskRoot &&
            intent?.hasCategory(Intent.CATEGORY_LAUNCHER) == true &&
            intent?.action == Intent.ACTION_MAIN
        ) {
            finish()
            return
        }
        if (savedInstanceState == null) {
            pendingRouteFromIntent = intent?.getStringExtra(AlertNotificationHelper.EXTRA_OPEN_ROUTE)
            intent?.removeExtra(AlertNotificationHelper.EXTRA_OPEN_ROUTE)
        }
        enableEdgeToEdge()
        WindowCompat.getInsetsController(
            window,
            window.decorView
        ).isAppearanceLightStatusBars = true

        setContent {
            CSISSTheme(
                darkTheme = false,
                dynamicColor = false
            ) {
                val context = LocalContext.current
                val alertViewModel: AlertViewModel = viewModel()
                val authViewModel: AuthViewModel = viewModel()
                val authUiState by authViewModel.uiState.collectAsState()
                var lastRoute by rememberSaveable { mutableStateOf(Screen.Stock.route) }

                val clearShellSession: () -> Unit = {
                    lastRoute = Screen.Stock.route
                    alertViewModel.clearSession()
                    AlertNotificationHelper.reset(context)
                    clearClaimEvidenceImageCache()
                }

                CsissAuthGate(
                    authViewModel = authViewModel,
                    onSessionCleared = clearShellSession
                ) { currentUser, userEmail, onLogout ->
                    val alertUiState by alertViewModel.uiState.collectAsState()
                    val claimRepository = remember { ClaimRepository(SupabaseClientProvider.client) }

                    val isSupplier = currentUser.role == "SUPPLIER"
                    val isAdmin = currentUser.role == "ADMIN"

                    val allowedRoutes = remember(currentUser.role) {
                        when (currentUser.role) {
                            "SUPPLIER" -> setOf(
                                Screen.Reorder.route,
                                Screen.Claims.route,
                                Screen.Profile.route
                            )
                            "ADMIN" -> setOf(
                                Screen.Stock.route,
                                Screen.Inventory.route,
                                Screen.Temperature.route,
                                Screen.Alerts.route,
                                Screen.Profile.route,
                                Screen.Supplier.route,
                                Screen.UserManagement.route,
                                Screen.Reorder.route,
                                Screen.Reports.route,
                                Screen.Claims.route
                            )
                            else -> setOf(
                                Screen.Stock.route,
                                Screen.Inventory.route,
                                Screen.Temperature.route,
                                Screen.Alerts.route,
                                Screen.Profile.route,
                                Screen.Supplier.route,
                                Screen.Reorder.route,
                                Screen.Reports.route,
                                Screen.Claims.route
                            )
                        }
                    }

                    val defaultRoute = if (isSupplier) Screen.Reorder.route else Screen.Stock.route

                    val initialRoute = remember(currentUser.userId, currentUser.role) {
                        if (lastRoute in allowedRoutes) lastRoute else defaultRoute
                    }

                    val navController = rememberNavController()
                    val navBackStackEntry by navController.currentBackStackEntryAsState()
                    val currentRoute = navBackStackEntry?.destination?.route

                    val navigateTopLevel: (String) -> Unit = { route ->
                        navController.navigate(route) {
                            popUpTo(navController.graph.startDestinationId)
                            launchSingleTop = true
                        }
                    }

                    LaunchedEffect(currentRoute, allowedRoutes) {
                        if (currentRoute != null && currentRoute in allowedRoutes) {
                            lastRoute = currentRoute
                        } else if (currentRoute != null && currentRoute !in allowedRoutes) {
                            navController.navigate(defaultRoute) {
                                popUpTo(0) { inclusive = true }
                                launchSingleTop = true
                            }
                        }
                    }

                    val handleLogout: () -> Unit = {
                        clearShellSession()
                        onLogout()
                    }

                    var alertsFilter by rememberSaveable(currentUser.userId) { mutableIntStateOf(0) }
                    val openAlerts = alertUiState.activeAlerts
                    val openAlertCount = alertUiState.openCount
                    var pendingClaimCount by rememberSaveable(currentUser.userId) { mutableIntStateOf(0) }
                    var showStartupAlertPopup by rememberSaveable(currentUser.userId) { mutableStateOf(false) }
                    var hasShownPopupForSession by rememberSaveable(currentUser.userId) {
                        mutableStateOf(false)
                    }
                    val drawerState = rememberDrawerState(initialValue = DrawerValue.Closed)
                    val drawerScope = rememberCoroutineScope()
                    var showDrawerLogoutDialog by rememberSaveable(currentUser.userId) {
                        mutableStateOf(false)
                    }

                    // Request Android 13+ notification permission for system pop-up banners
                    val permissionLauncher = rememberLauncherForActivityResult(
                        contract = ActivityResultContracts.RequestPermission()
                    ) { granted ->
                        if (granted && !isSupplier) {
                            val activeNow = alertViewModel.uiState.value.activeAlerts
                            if (activeNow.isNotEmpty()) {
                                AlertNotificationHelper.showSystemPopupIfNeeded(context, activeNow)
                            }
                        }
                    }

                    LaunchedEffect(currentUser.userId, isSupplier) {
                        if (
                            !isSupplier &&
                            Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
                            ContextCompat.checkSelfPermission(
                                context,
                                Manifest.permission.POST_NOTIFICATIONS
                            ) != PackageManager.PERMISSION_GRANTED
                        ) {
                            permissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
                        }
                    }

                    // Handle deep-link navigation when tapping a CSISS system notification.
                    LaunchedEffect(pendingRouteFromIntent, allowedRoutes) {
                        val target = pendingRouteFromIntent ?: return@LaunchedEffect
                        pendingRouteFromIntent = null
                        if (target == AlertNotificationHelper.ROUTE_ALERTS && Screen.Alerts.route in allowedRoutes) {
                            alertsFilter = 0
                            navigateTopLevel(Screen.Alerts.route)
                        }
                    }

                    // Run startup sync once per signed-in session (shared with NotificationScreen via AlertViewModel).
                    LaunchedEffect(currentUser.userId, currentUser.role) {
                        alertViewModel.bindSession(currentUser.userId, isSupplier)
                        if (isSupplier) {
                            showStartupAlertPopup = false
                            AlertNotificationHelper.reset(context)
                            withContext(Dispatchers.IO) {
                                try {
                                    val count = claimRepository.claims().count { it.status == "PENDING" }
                                    withContext(Dispatchers.Main) {
                                        pendingClaimCount = count
                                    }
                                } catch (e: kotlinx.coroutines.CancellationException) {
                                    throw e
                                } catch (_: Exception) {
                                    // Keep previous badge count if transient network load fails.
                                }
                            }
                        } else {
                            pendingClaimCount = 0
                        }
                    }

                    // Sync system notification shade & once-per-session startup popup whenever loaded alerts update.
                    LaunchedEffect(alertUiState.isInitialLoadComplete, openAlerts, isSupplier) {
                        if (!isSupplier && alertUiState.isInitialLoadComplete) {
                            AlertNotificationHelper.showSystemPopupIfNeeded(context, openAlerts)
                            if (openAlerts.isNotEmpty() && !hasShownPopupForSession) {
                                showStartupAlertPopup = true
                                hasShownPopupForSession = true
                            }
                        }
                    }

                    ModalNavigationDrawer(
                        drawerState = drawerState,
                        drawerContent = {
                            CompactManagementDrawer(
                                userName = currentUser.fullName,
                                role = currentUser.role,
                                supplierSelected = currentRoute == Screen.Supplier.route,
                                profileSelected = currentRoute == Screen.Profile.route,
                                userSelected = currentRoute == Screen.UserManagement.route,
                                onSupplierClick = {
                                    drawerScope.launch {
                                        drawerState.close()
                                        navigateTopLevel(Screen.Supplier.route)
                                    }
                                },
                                onProfileClick = {
                                    drawerScope.launch {
                                        drawerState.close()
                                        navigateTopLevel(Screen.Profile.route)
                                    }
                                },
                                onLogoutClick = {
                                    drawerScope.launch {
                                        drawerState.close()
                                        showDrawerLogoutDialog = true
                                    }
                                },
                                onUserClick = {
                                    drawerScope.launch {
                                        drawerState.close()
                                        navigateTopLevel(Screen.UserManagement.route)
                                    }
                                },
                                reorderSelected = currentRoute == Screen.Reorder.route,
                                onReorderClick = {
                                    drawerScope.launch {
                                        drawerState.close()
                                        navigateTopLevel(Screen.Reorder.route)
                                    }
                                },
                                reportsSelected = currentRoute == Screen.Reports.route,
                                onReportsClick = {
                                    drawerScope.launch {
                                        drawerState.close()
                                        navigateTopLevel(Screen.Reports.route)
                                    }
                                },
                                claimsSelected = currentRoute == Screen.Claims.route,
                                onClaimsClick = {
                                    drawerScope.launch {
                                        drawerState.close()
                                        navigateTopLevel(Screen.Claims.route)
                                    }
                                }
                            )
                        }
                    ) {
                        Scaffold(
                            modifier = Modifier.fillMaxSize(),
                            topBar = {
                                Surface(color = Color.White) {
                                    Box(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .statusBarsPadding()
                                            .padding(vertical = 4.dp),
                                        contentAlignment = Alignment.Center
                                    ) {
                                        IconButton(
                                            onClick = {
                                                drawerScope.launch {
                                                    drawerState.open()
                                                }
                                            },
                                            modifier = Modifier
                                                .align(Alignment.CenterStart)
                                                .padding(start = 12.dp)
                                                .semantics {
                                                    contentDescription = "Open navigation menu"
                                                }
                                        ) {
                                            Column(
                                                modifier = Modifier.width(22.dp),
                                                verticalArrangement = Arrangement.spacedBy(5.dp)
                                            ) {
                                                repeat(3) {
                                                    HorizontalDivider(
                                                        thickness = 2.dp,
                                                        color = Color(0xFF132945)
                                                    )
                                                }
                                            }
                                        }

                                        Row(
                                            modifier = Modifier.padding(vertical = 10.dp),
                                            verticalAlignment = Alignment.CenterVertically,
                                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                                        ) {
                                            CsissBrandBadge(
                                                size = 28.dp,
                                                cornerRadius = 7.dp
                                            )
                                            Text(
                                                text = "CSISS",
                                                color = Color(0xFF132945),
                                                fontSize = 20.sp,
                                                fontWeight = FontWeight.Bold
                                            )
                                        }
                                    }
                                }
                            },
                            bottomBar = {
                                NavigationBar(
                                    containerColor = Color.White
                                ) {
                                    if (isSupplier) {
                                        NavigationBarItem(
                                            selected = currentRoute == Screen.Reorder.route,
                                            onClick = { navigateTopLevel(Screen.Reorder.route) },
                                            icon = {
                                                Icon(
                                                    imageVector = FluentuiSystemIconsClipboardBulletListRtl,
                                                    contentDescription = null
                                                )
                                            },
                                            label = { BottomNavLabel("Reorders") }
                                        )
                                        NavigationBarItem(
                                            selected = currentRoute == Screen.Claims.route,
                                            onClick = { navigateTopLevel(Screen.Claims.route) },
                                            icon = {
                                                BadgedBox(
                                                    badge = {
                                                        if (pendingClaimCount > 0) {
                                                            Badge(
                                                                containerColor = Color(0xFFC81E32),
                                                                contentColor = Color.White
                                                            ) {
                                                                Text(if (pendingClaimCount > 99) "99+" else "$pendingClaimCount")
                                                            }
                                                        }
                                                    }
                                                ) {
                                                    Icon(
                                                        imageVector = SupplierClaimIcon,
                                                        contentDescription = null
                                                    )
                                                }
                                            },
                                            label = { BottomNavLabel("Claims") }
                                        )
                                        NavigationBarItem(
                                            selected = currentRoute == Screen.Profile.route,
                                            onClick = { navigateTopLevel(Screen.Profile.route) },
                                            icon = {
                                                Icon(
                                                    imageVector = FluentuiSystemIconsPerson,
                                                    contentDescription = null
                                                )
                                            },
                                            label = { BottomNavLabel("Profile") }
                                        )
                                    } else {
                                        NavigationBarItem(
                                            selected = currentRoute == Screen.Stock.route,
                                            onClick = { navigateTopLevel(Screen.Stock.route) },
                                            icon = {
                                                Icon(
                                                    imageVector = FluentuiSystemIconsBox,
                                                    contentDescription = null
                                                )
                                            },
                                            label = { BottomNavLabel("Stock") }
                                        )
                                        NavigationBarItem(
                                            selected = currentRoute == Screen.Inventory.route,
                                            onClick = { navigateTopLevel(Screen.Inventory.route) },
                                            icon = {
                                                Icon(
                                                    imageVector = MaterialIconsInventory,
                                                    contentDescription = null
                                                )
                                            },
                                            label = { BottomNavLabel("Inventory") }
                                        )
                                        NavigationBarItem(
                                            selected = currentRoute == Screen.Temperature.route,
                                            onClick = { navigateTopLevel(Screen.Temperature.route) },
                                            icon = {
                                                Icon(
                                                    imageVector = FluentuiSystemIconsTemperature,
                                                    contentDescription = null
                                                )
                                            },
                                            label = { BottomNavLabel("Temp") }
                                        )
                                        NavigationBarItem(
                                            selected = currentRoute == Screen.Alerts.route,
                                            onClick = {
                                                alertsFilter = 0
                                                navigateTopLevel(Screen.Alerts.route)
                                            },
                                            icon = {
                                                BadgedBox(
                                                    badge = {
                                                        if (openAlertCount > 0) {
                                                            Badge(
                                                                containerColor = Color(0xFFC81E32),
                                                                contentColor = Color.White
                                                            ) {
                                                                Text(if (openAlertCount > 99) "99+" else "$openAlertCount")
                                                            }
                                                        }
                                                    }
                                                ) {
                                                    Icon(
                                                        imageVector = FluentuiSystemIconsAlert,
                                                        contentDescription = null
                                                    )
                                                }
                                            },
                                            label = { BottomNavLabel("Alerts") }
                                        )
                                    }
                                }
                            }
                        ) { innerPadding ->
                            NavHost(
                                navController = navController,
                                startDestination = initialRoute,
                                modifier = Modifier
                                    .fillMaxSize()
                                    .padding(innerPadding)
                                    .consumeWindowInsets(innerPadding)
                                    .imePadding(),
                                enterTransition = { EnterTransition.None },
                                exitTransition = { ExitTransition.None },
                                popEnterTransition = { EnterTransition.None },
                                popExitTransition = { ExitTransition.None }
                            ) {
                                composable(Screen.Stock.route) {
                                    RoleGuardedRoute(
                                        allowed = !isSupplier,
                                        onDenied = { navigateTopLevel(defaultRoute) }
                                    ) {
                                        StockScreen()
                                    }
                                }
                                composable(Screen.Temperature.route) {
                                    RoleGuardedRoute(
                                        allowed = !isSupplier,
                                        onDenied = { navigateTopLevel(defaultRoute) }
                                    ) {
                                        TemperatureScreen(
                                            canEditLimits = isAdmin,
                                            onOpenAlerts = {
                                                alertsFilter = 2
                                                navigateTopLevel(Screen.Alerts.route)
                                            }
                                        )
                                    }
                                }
                                composable(Screen.Alerts.route) {
                                    RoleGuardedRoute(
                                        allowed = !isSupplier,
                                        onDenied = { navigateTopLevel(defaultRoute) }
                                    ) {
                                        NotificationScreen(
                                            initialFilter = alertsFilter,
                                            userRole = currentUser.role,
                                            alertViewModel = alertViewModel
                                        )
                                    }
                                }
                                composable(Screen.Profile.route) {
                                    ProfileScreen(
                                        user = currentUser,
                                        userEmail = userEmail,
                                        supplierProfile = authUiState.supplierProfile,
                                        isRefreshing = authUiState.isRefreshingProfile,
                                        onRefresh = { authViewModel.refreshProfile() },
                                        onLogout = handleLogout
                                    )
                                }
                                composable(Screen.Inventory.route) {
                                    RoleGuardedRoute(
                                        allowed = !isSupplier,
                                        onDenied = { navigateTopLevel(defaultRoute) }
                                    ) {
                                        InventoryScreen(userRole = currentUser.role)
                                    }
                                }
                                composable(Screen.Supplier.route) {
                                    RoleGuardedRoute(
                                        allowed = !isSupplier,
                                        onDenied = { navigateTopLevel(defaultRoute) }
                                    ) {
                                        SupplierScreen(userRole = currentUser.role)
                                    }
                                }
                                composable(Screen.UserManagement.route) {
                                    RoleGuardedRoute(
                                        allowed = isAdmin,
                                        onDenied = { navigateTopLevel(defaultRoute) }
                                    ) {
                                        UserManagementScreen(
                                            currentUserId = currentUser.userId
                                        )
                                    }
                                }
                                composable(Screen.Reorder.route) {
                                    if (isSupplier) {
                                        SupplierReorderScreen()
                                    } else {
                                        ReorderScreen()
                                    }
                                }
                                composable(Screen.Claims.route) {
                                    ClaimScreen(
                                        modifier = Modifier.fillMaxSize(),
                                        isSupplierRole = isSupplier,
                                        onPendingCountChanged = { pendingClaimCount = it }
                                    )
                                }
                                composable(Screen.Reports.route) {
                                    RoleGuardedRoute(
                                        allowed = !isSupplier,
                                        onDenied = { navigateTopLevel(defaultRoute) }
                                    ) {
                                        ReportScreen()
                                    }
                                }
                            }
                        }
                    }

                    if (showStartupAlertPopup && openAlerts.isNotEmpty()) {
                        AlertDialog(
                            onDismissRequest = { showStartupAlertPopup = false },
                            title = {
                                Text(
                                    text = "Attention Required (${openAlerts.size} Active Alerts)",
                                    color = Color(0xFFC81E32),
                                    fontWeight = FontWeight.Bold,
                                    fontSize = 18.sp
                                )
                            },
                            text = {
                                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                    Text(
                                        text = "The following cold storage items require immediate staff attention:",
                                        fontSize = 13.sp,
                                        color = Color(0xFF182B48)
                                    )
                                    openAlerts.take(3).forEach { alert ->
                                        Surface(
                                            color = Color(0xFFFFF1F2),
                                            shape = RoundedCornerShape(10.dp),
                                            modifier = Modifier.fillMaxWidth()
                                        ) {
                                            Column(modifier = Modifier.padding(10.dp)) {
                                                Text(
                                                    text = alert.title,
                                                    color = Color(0xFFC81E32),
                                                    fontWeight = FontWeight.Bold,
                                                    fontSize = 13.sp
                                                )
                                                Text(
                                                    text = alert.message,
                                                    color = Color(0xFF182B48),
                                                    fontSize = 12.sp
                                                )
                                            }
                                        }
                                    }
                                    if (openAlerts.size > 3) {
                                        Text(
                                            text = "+ ${openAlerts.size - 3} more active alerts...",
                                            fontSize = 12.sp,
                                            color = Color(0xFF506583)
                                        )
                                    }
                                }
                            },
                            confirmButton = {
                                Button(
                                    onClick = {
                                        showStartupAlertPopup = false
                                        alertsFilter = 0
                                        navController.navigate(Screen.Alerts.route) {
                                            popUpTo(navController.graph.startDestinationId)
                                            launchSingleTop = true
                                        }
                                    },
                                    colors = ButtonDefaults.buttonColors(
                                        containerColor = Color(0xFF132945),
                                        contentColor = Color.White
                                    )
                                ) {
                                    Text("View Alerts Now")
                                }
                            },
                            dismissButton = {
                                TextButton(onClick = { showStartupAlertPopup = false }) {
                                    Text("Dismiss")
                                }
                            }
                        )
                    }

                    if (showDrawerLogoutDialog) {
                        AlertDialog(
                            onDismissRequest = {
                                showDrawerLogoutDialog = false
                            },
                            title = {
                                Text("Log out of CSISS?")
                            },
                            text = {
                                Text("You will return to the login screen.")
                            },
                            confirmButton = {
                                TextButton(
                                    onClick = {
                                        showDrawerLogoutDialog = false
                                        handleLogout()
                                    }
                                ) {
                                    Text(
                                        text = "Log out",
                                        color = Color(0xFFC81E32)
                                    )
                                }
                            },
                            dismissButton = {
                                TextButton(
                                    onClick = {
                                        showDrawerLogoutDialog = false
                                    }
                                ) {
                                    Text("Cancel")
                                }
                            }
                        )
                    }
                }
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        val route = intent.getStringExtra(AlertNotificationHelper.EXTRA_OPEN_ROUTE)
        intent.removeExtra(AlertNotificationHelper.EXTRA_OPEN_ROUTE)
        setIntent(intent)
        pendingRouteFromIntent = route
    }
}

@Composable
private fun BottomNavLabel(text: String) {
    Text(
        text = text,
        fontSize = 11.sp,
        maxLines = 1,
        overflow = TextOverflow.Ellipsis
    )
}

@Composable
private fun RoleGuardedRoute(
    allowed: Boolean,
    onDenied: () -> Unit,
    content: @Composable () -> Unit
) {
    if (allowed) {
        content()
    } else {
        LaunchedEffect(Unit) { onDenied() }
    }
}

@Composable
private fun CompactManagementDrawer(
    userName: String,
    role: String,
    supplierSelected: Boolean,
    profileSelected: Boolean,
    onSupplierClick: () -> Unit,
    onProfileClick: () -> Unit,
    onLogoutClick: () -> Unit,
    userSelected: Boolean,
    onUserClick: () -> Unit,
    reorderSelected: Boolean,
    onReorderClick: () -> Unit,
    reportsSelected: Boolean,
    onReportsClick: () -> Unit,
    claimsSelected: Boolean,
    onClaimsClick: () -> Unit
) {
    val navy = Color(0xFF132945)
    val ink = Color(0xFF182B48)
    val slate = Color(0xFF526075)
    val cardBg = Color(0xFFF5F7FA)
    val border = Color(0xFFE2E8F0)
    val divider = Color(0xFFEDF2F7)
    val dangerText = Color(0xFFC81E32)

    val initial = userName.trim().take(1).uppercase().ifBlank { "U" }
    val isSupplier = role == "SUPPLIER"
    val roleLabel = when (role) {
        "ADMIN" -> "Administrator"
        "SUPPLIER" -> "Supplier"
        else -> "Staff"
    }

    ModalDrawerSheet(
        modifier = Modifier.width(288.dp),
        drawerContainerColor = Color.White,
        drawerShape = RoundedCornerShape(topEnd = 20.dp, bottomEnd = 20.dp)
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(horizontal = 16.dp, vertical = 16.dp)
        ) {
            Row(
                modifier = Modifier.padding(horizontal = 4.dp, vertical = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                CsissBrandBadge(
                    size = 40.dp,
                    cornerRadius = 11.dp
                )
                Column(
                    verticalArrangement = Arrangement.spacedBy(2.dp)
                ) {
                    Text(
                        text = "CSISS",
                        color = navy,
                        fontSize = 18.sp,
                        fontWeight = FontWeight.SemiBold
                    )
                    Text(
                        text = if (isSupplier) "Supplier portal" else "Cold storage",
                        color = slate,
                        fontSize = 12.sp,
                        fontWeight = FontWeight.Normal
                    )
                }
            }

            Spacer(Modifier.height(16.dp))

            Surface(
                color = cardBg,
                shape = RoundedCornerShape(12.dp),
                border = BorderStroke(1.dp, border),
                modifier = Modifier.fillMaxWidth()
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    Box(
                        modifier = Modifier
                            .size(40.dp)
                            .background(navy, CircleShape),
                        contentAlignment = Alignment.Center
                    ) {
                        Text(
                            text = initial,
                            color = Color.White,
                            fontSize = 16.sp,
                            fontWeight = FontWeight.SemiBold
                        )
                    }

                    Column(
                        modifier = Modifier.weight(1f),
                        verticalArrangement = Arrangement.spacedBy(2.dp)
                    ) {
                        Text(
                            text = userName,
                            color = ink,
                            fontSize = 14.sp,
                            fontWeight = FontWeight.SemiBold,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        Text(
                            text = roleLabel,
                            color = slate,
                            fontSize = 12.sp,
                            fontWeight = FontWeight.Normal,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }
            }

            Spacer(Modifier.height(16.dp))
            HorizontalDivider(color = divider)

            Column(
                modifier = Modifier
                    .weight(1f)
                    .verticalScroll(rememberScrollState())
                    .padding(vertical = 12.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                if (isSupplier) {
                    DrawerSectionTitle("Supplier Portal")

                    DrawerMenuItem(
                        label = "Reorder Requests",
                        icon = FluentuiSystemIconsClipboardBulletListRtl,
                        selected = reorderSelected,
                        onClick = onReorderClick
                    )

                    DrawerMenuItem(
                        label = "Supplier Claims",
                        icon = SupplierClaimIcon,
                        selected = claimsSelected,
                        onClick = onClaimsClick
                    )
                } else {
                    DrawerSectionTitle("Management")

                    DrawerMenuItem(
                        label = "Supplier Management",
                        icon = FluentuiSystemIconsSupplier,
                        selected = supplierSelected,
                        onClick = onSupplierClick
                    )

                    DrawerMenuItem(
                        label = "Reorder Management",
                        icon = FluentuiSystemIconsClipboardBulletListRtl,
                        selected = reorderSelected,
                        onClick = onReorderClick
                    )

                    DrawerMenuItem(
                        label = "Reports",
                        icon = VscodeCodiconsGraphLine,
                        selected = reportsSelected,
                        onClick = onReportsClick
                    )

                    DrawerMenuItem(
                        label = "Supplier Claims",
                        icon = SupplierClaimIcon,
                        selected = claimsSelected,
                        onClick = onClaimsClick
                    )

                    if (role == "ADMIN") {
                        Spacer(Modifier.height(8.dp))
                        HorizontalDivider(color = divider)
                        Spacer(Modifier.height(4.dp))
                        DrawerSectionTitle("Administration")

                        DrawerMenuItem(
                            label = "User Management",
                            icon = HeroiconsUserGroup,
                            selected = userSelected,
                            onClick = onUserClick
                        )
                    }
                }

                Spacer(Modifier.height(8.dp))
                HorizontalDivider(color = divider)
                Spacer(Modifier.height(4.dp))
                DrawerSectionTitle("Account")

                DrawerMenuItem(
                    label = "My Profile",
                    icon = FluentuiSystemIconsPerson,
                    selected = profileSelected,
                    onClick = onProfileClick
                )
            }

            HorizontalDivider(color = divider)
            Spacer(Modifier.height(12.dp))

            Button(
                onClick = onLogoutClick,
                modifier = Modifier
                    .fillMaxWidth()
                    .height(48.dp),
                shape = RoundedCornerShape(10.dp),
                colors = ButtonDefaults.buttonColors(
                    containerColor = dangerText,
                    contentColor = Color.White
                )
            ) {
                Text(
                    text = "Log out",
                    fontSize = 14.sp,
                    fontWeight = FontWeight.SemiBold
                )
            }
        }
    }
}

@Composable
private fun DrawerSectionTitle(text: String) {
    Text(
        text = text,
        color = Color(0xFF526075),
        fontSize = 12.sp,
        fontWeight = FontWeight.Medium,
        modifier = Modifier.padding(start = 12.dp, top = 4.dp, bottom = 4.dp)
    )
}

@Composable
private fun DrawerMenuItem(
    label: String,
    icon: ImageVector,
    selected: Boolean,
    onClick: () -> Unit
) {
    val navy = Color(0xFF132945)
    val activeBg = Color(0xFFEEF4FA)
    val ink = Color(0xFF182B48)
    val iconMuted = Color(0xFF526075)

    Surface(
        onClick = onClick,
        color = if (selected) activeBg else Color.Transparent,
        shape = RoundedCornerShape(10.dp),
        modifier = Modifier
            .fillMaxWidth()
            .height(48.dp)
    ) {
        Row(
            modifier = Modifier
                .fillMaxSize()
                .padding(horizontal = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Icon(
                imageVector = icon,
                contentDescription = null,
                modifier = Modifier.size(20.dp),
                tint = if (selected) navy else iconMuted
            )
            Text(
                text = label,
                color = if (selected) navy else ink,
                fontSize = 14.sp,
                fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f)
            )
        }
    }
}
