package com.orvo.vpn

import android.Manifest
import android.content.pm.PackageManager
import android.net.TrafficStats
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.SystemClock
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.ExpandLess
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material.icons.filled.PowerSettingsNew
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.rounded.Public
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.orvo.vpn.data.ServerRepository
import com.orvo.vpn.data.cache.AppStore
import com.orvo.vpn.domain.AppSettings
import com.orvo.vpn.domain.DnsOption
import com.orvo.vpn.domain.MtuOption
import com.orvo.vpn.domain.OvpnConfig
import com.orvo.vpn.domain.OvpnImport
import com.orvo.vpn.domain.PreferredProtocol
import com.orvo.vpn.domain.Server
import com.orvo.vpn.domain.asEnglishDigits
import com.orvo.vpn.domain.autoRankScore
import com.orvo.vpn.domain.countryNameArabic
import com.orvo.vpn.ui.theme.OrvoColors
import com.orvo.vpn.ui.theme.OrvoTheme
import com.orvo.vpn.vpn.OpenVpnController
import com.tim.basevpn.state.ConnectionState
import java.text.SimpleDateFormat
import java.util.Locale
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.statusBarColor = android.graphics.Color.rgb(5, 11, 20)
        window.navigationBarColor = android.graphics.Color.rgb(5, 11, 20)
        setContent { OrvoApp() }
    }
}

private enum class AppScreen(val title: String) {
    HOME("الرئيسية"),
    SERVERS("الدول"),
    SETTINGS("الإعدادات")
}

@Composable
private fun OrvoApp() {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val store = remember { AppStore(context) }
    val repository = remember { ServerRepository(store) }
    val settingsValue by store.settings.collectAsState(initial = null)
    val settings = settingsValue ?: AppSettings()
    val cached by store.cachedServers.collectAsState(initial = emptyList())
    val storedUpdatedAt by store.lastUpdatedAt.collectAsState(initial = 0L)
    val servers = remember { mutableStateListOf<Server>() }
    var refreshedAt by remember { mutableLongStateOf(0L) }
    var refreshing by remember { mutableStateOf(false) }
    var initialFetchDone by remember { mutableStateOf(false) }
    var selected by remember { mutableStateOf<Server?>(null) }
    var errorMessage by remember { mutableStateOf<String?>(null) }
    var screen by remember { mutableStateOf(AppScreen.HOME) }
    var autoConnectTriggered by remember { mutableStateOf(false) }
    val controller = remember { OpenVpnController(context) }
    val connectionState by controller.state.collectAsState()
    val diagnosticLogs by controller.diagnosticLogs.collectAsState()
    val scope = rememberCoroutineScope()

    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                controller.syncState()
                controller.refreshLogs()
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    val refreshNow: () -> Unit = {
        scope.launch {
            refresh(repository, settings, servers, { refreshedAt = it }) {
                refreshing = it
            }
            initialFetchDone = true
        }
    }

    val vpnPermissionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) { result -> controller.onPermissionResult(result.resultCode == android.app.Activity.RESULT_OK) }
    val notificationPermissionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { }

    val startConnection: (Server?) -> Unit = { targetServer ->
        val ranked = servers.sortedByDescending { it.autoRankScore(settings.preferredProtocol) }
        val current = targetServer ?: selected ?: ranked.firstOrNull()
        val sameCountry = if (current != null) {
            ranked.filter { it.countryCode.equals(current.countryCode, ignoreCase = true) }
        } else {
            emptyList()
        }
        val pool = if (sameCountry.isNotEmpty()) {
            listOfNotNull(current) + sameCountry.filterNot { it.id == current?.id }
        } else {
            ranked
        }
        val available = if (settings.preferredProtocol == PreferredProtocol.AUTO && pool.size > 3) {
            val topTcp = pool.filter { it.protocol == "TCP" }.take(3)
            val topUdp = pool.filter { it.protocol == "UDP" }.take(2)
            (topTcp + topUdp + pool).distinctBy(Server::id)
        } else {
            pool
        }
        val withCredentials = available.map { server ->
            val user = settings.defaultUsername.ifBlank { server.username }
            val password = settings.defaultPassword.ifBlank { server.password }
            server.copy(config = OvpnConfig.parse(server.config, user, password).config)
        }
        errorMessage = null
        controller.connect(
            candidates = withCredentials,
            allowedApplications = settings.disallowedApplications.toSet(),
            autoFailover = settings.autoBest || settings.autoReconnect,
            autoReconnect = settings.autoReconnect,
            dnsOption = settings.dnsOption,
            ipv6LeakProtection = settings.ipv6LeakProtection,
            mtuOption = settings.mtuOption,
            compatibilityMode = settings.compatibilityMode,
            onPermissionRequired = { vpnPermissionLauncher.launch(it) },
            onError = { errorMessage = it }
        )
    }

    LaunchedEffect(settingsValue != null) {
        if (settingsValue != null) {
            refresh(repository, settings, servers, { refreshedAt = it }) {
                refreshing = it
            }
            initialFetchDone = true
        }
    }
    LaunchedEffect(cached) {
        if (servers.isEmpty() && cached.isNotEmpty()) {
            servers.addAll(cached)
            selected = cached.firstOrNull()
        }
    }
    LaunchedEffect(servers.map(Server::id)) {
        if (selected?.id !in servers.map(Server::id)) selected = servers.firstOrNull()
    }
    LaunchedEffect(settingsValue, servers.size) {
        if (settingsValue != null && settings.autoConnectOnLaunch && !autoConnectTriggered &&
            servers.isNotEmpty() && connectionState == ConnectionState.DISCONNECTED
        ) {
            autoConnectTriggered = true
            startConnection(null)
        }
    }
    LaunchedEffect(Unit) {
        if (Build.VERSION.SDK_INT >= 33 &&
            ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) {
            notificationPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
        }
    }

    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri: Uri? ->
        if (uri != null) {
            runCatching {
                val text = context.contentResolver.openInputStream(uri)?.bufferedReader()?.use { it.readText() }
                    ?: error("تعذر قراءة الملف")
                OvpnConfig.parse(text)
                val name = queryDisplayName(context, uri)
                scope.launch {
                    val current = store.readSettings()
                    store.saveSettings(
                        current.copy(
                            localImports = current.localImports + OvpnImport(
                                id = "local-${System.currentTimeMillis()}",
                                name = name,
                                config = text
                            )
                        )
                    )
                }
            }.onFailure { errorMessage = it.message ?: "ملف OpenVPN غير صالح" }
        }
    }

    OrvoTheme {
        CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Rtl) {
            if (servers.isEmpty() && (settingsValue == null || refreshing || !initialFetchDone)) {
                InitialSplashScreen()
            } else if (servers.isEmpty() && initialFetchDone && !refreshing) {
                EmptyServersErrorScreen(onRetry = refreshNow)
            } else {
                Scaffold(
                    containerColor = OrvoColors.Background,
                    contentWindowInsets = WindowInsets.statusBars,
                    bottomBar = {
                        NavigationBar(
                            containerColor = OrvoColors.Surface,
                            windowInsets = WindowInsets.navigationBars
                        ) {
                            AppScreen.entries.forEach { item ->
                                NavigationBarItem(
                                    selected = screen == item,
                                    onClick = { screen = item },
                                    icon = {
                                        when (item) {
                                            AppScreen.HOME -> Icon(Icons.Default.PowerSettingsNew, null)
                                            AppScreen.SERVERS -> Icon(Icons.Rounded.Public, null)
                                            AppScreen.SETTINGS -> Icon(Icons.Default.Settings, null)
                                        }
                                    },
                                    label = { Text(item.title) }
                                )
                            }
                        }
                    }
                ) { padding ->
                    Column(Modifier.fillMaxSize().padding(padding)) {
                        when (screen) {
                            AppScreen.HOME -> HomeScreen(
                                state = connectionState,
                                server = selected ?: servers.firstOrNull(),
                                autoBest = settings.autoBest,
                                error = errorMessage,
                                onDismissError = { errorMessage = null },
                                onRefresh = refreshNow,
                                refreshing = refreshing,
                                onSettings = { screen = AppScreen.SETTINGS },
                                onChooseServer = { screen = AppScreen.SERVERS },
                                onPower = {
                                    if (connectionState == ConnectionState.CONNECTED ||
                                        connectionState == ConnectionState.CONNECTING
                                    ) {
                                        controller.disconnect()
                                    } else if (connectionState != ConnectionState.DISCONNECTING) {
                                        startConnection(null)
                                    }
                                }
                            )
                            AppScreen.SERVERS -> CountriesScreen(
                                servers = servers,
                                settings = settings,
                                selected = selected,
                                refreshing = refreshing,
                                onRefresh = refreshNow,
                                onSelectCountry = { bestInCountry ->
                                    selected = bestInCountry
                                    screen = AppScreen.HOME
                                    if (connectionState == ConnectionState.DISCONNECTED) {
                                        startConnection(bestInCountry)
                                    }
                                }
                            )
                            AppScreen.SETTINGS -> SettingsScreen(
                                settings = settings,
                                store = store,
                                repository = repository,
                                lastUpdatedAt = if (refreshedAt > 0L) refreshedAt else storedUpdatedAt,
                                diagnosticLogs = diagnosticLogs,
                                onClearLogs = { controller.clearLogs() },
                                onImport = {
                                    launcher.launch(
                                        arrayOf("application/x-openvpn-profile", "application/octet-stream", "text/plain")
                                    )
                                },
                                onError = { errorMessage = it },
                                onRefresh = refreshNow,
                                onClearCache = {
                                    scope.launch {
                                        repository.clearCache()
                                        servers.clear()
                                        selected = null
                                        initialFetchDone = false
                                        refreshNow()
                                    }
                                }
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun InitialSplashScreen() {
    val pulse by rememberInfiniteTransition(label = "splash-pulse").animateFloat(
        initialValue = 0.88f,
        targetValue = 1.04f,
        animationSpec = infiniteRepeatable(tween(1_100), RepeatMode.Reverse),
        label = "splash"
    )
    Box(
        modifier = Modifier.fillMaxSize().background(OrvoColors.Background),
        contentAlignment = Alignment.Center
    ) {
        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(20.dp),
            modifier = Modifier.padding(32.dp)
        ) {
            Box(
                modifier = Modifier.size(120.dp),
                contentAlignment = Alignment.Center
            ) {
                Canvas(Modifier.fillMaxSize()) {
                    drawCircle(OrvoColors.Glow.copy(alpha = 0.14f), radius = size.minDimension / 2 * pulse)
                    drawCircle(
                        OrvoColors.Glow,
                        radius = size.minDimension / 2 - 4.dp.toPx(),
                        style = androidx.compose.ui.graphics.drawscope.Stroke(2.5.dp.toPx())
                    )
                }
                Icon(
                    Icons.Default.PowerSettingsNew,
                    contentDescription = null,
                    tint = OrvoColors.Glow,
                    modifier = Modifier.size(48.dp)
                )
            }
            LtrText("ORVO VPN", fontSize = 26.sp, fontWeight = FontWeight.Bold, color = OrvoColors.Text)
            CircularProgressIndicator(
                modifier = Modifier.size(28.dp),
                strokeWidth = 2.5.dp,
                color = OrvoColors.Glow
            )
            Text(
                "جاري تجهيز أفضل السيرفرات...",
                fontSize = 14.sp,
                color = OrvoColors.SecondaryText,
                textAlign = TextAlign.Center
            )
        }
    }
}

@Composable
private fun EmptyServersErrorScreen(onRetry: () -> Unit) {
    Box(
        modifier = Modifier.fillMaxSize().background(OrvoColors.Background),
        contentAlignment = Alignment.Center
    ) {
        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(14.dp),
            modifier = Modifier.padding(32.dp)
        ) {
            Text("تعذر تحميل السيرفرات", fontSize = 20.sp, fontWeight = FontWeight.Bold, color = OrvoColors.Text)
            Text(
                "يرجى التحقق من اتصال الإنترنت ثم المحاولة مجدداً.",
                fontSize = 13.sp,
                color = OrvoColors.SecondaryText,
                textAlign = TextAlign.Center
            )
            Button(onClick = onRetry) {
                Text("إعادة المحاولة")
            }
        }
    }
}

private suspend fun refresh(
    repository: ServerRepository,
    settings: AppSettings,
    servers: MutableList<Server>,
    updated: (Long) -> Unit,
    loading: (Boolean) -> Unit
) {
    loading(true)
    try {
        val result = repository.refresh(settings)
        servers.clear()
        servers.addAll(result.servers)
        updated(result.updatedAt)
    } finally {
        loading(false)
    }
}

@Composable
private fun HomeScreen(
    state: ConnectionState,
    server: Server?,
    autoBest: Boolean,
    error: String?,
    onDismissError: () -> Unit,
    onRefresh: () -> Unit,
    refreshing: Boolean,
    onSettings: () -> Unit,
    onChooseServer: () -> Unit,
    onPower: () -> Unit
) {
    val context = LocalContext.current
    var now by remember { mutableLongStateOf(SystemClock.elapsedRealtime()) }
    var connectedAt by remember { mutableLongStateOf(0L) }
    var lastRx by remember { mutableLongStateOf(-1L) }
    var lastTx by remember { mutableLongStateOf(-1L) }
    var sessionBaseRx by remember { mutableLongStateOf(0L) }
    var sessionBaseTx by remember { mutableLongStateOf(0L) }
    var rxRate by remember { mutableLongStateOf(0L) }
    var txRate by remember { mutableLongStateOf(0L) }
    var rxTotal by remember { mutableLongStateOf(0L) }
    var txTotal by remember { mutableLongStateOf(0L) }

    LaunchedEffect(state) {
        if (state == ConnectionState.CONNECTED) {
            val startWallTime = context.getSharedPreferences(
                OpenVpnController.NOTIFICATION_PREFS,
                android.content.Context.MODE_MULTI_PROCESS
            ).getLong("connected_at", System.currentTimeMillis())
            connectedAt = SystemClock.elapsedRealtime() - (System.currentTimeMillis() - startWallTime).coerceAtLeast(0)
            lastRx = TrafficStats.getUidRxBytes(android.os.Process.myUid()).coerceAtLeast(0)
            lastTx = TrafficStats.getUidTxBytes(android.os.Process.myUid()).coerceAtLeast(0)
            sessionBaseRx = lastRx
            sessionBaseTx = lastTx
            rxTotal = 0
            txTotal = 0
            rxRate = 0
            txRate = 0
        } else if (state == ConnectionState.DISCONNECTED) {
            connectedAt = 0
            rxRate = 0
            txRate = 0
            rxTotal = 0
            txTotal = 0
        }
    }
    LaunchedEffect(state) {
        while (state == ConnectionState.CONNECTED) {
            delay(1_000)
            now = SystemClock.elapsedRealtime()
            val rx = TrafficStats.getUidRxBytes(android.os.Process.myUid()).coerceAtLeast(0)
            val tx = TrafficStats.getUidTxBytes(android.os.Process.myUid()).coerceAtLeast(0)
            if (lastRx >= 0 && lastTx >= 0) {
                rxRate = (rx - lastRx).coerceAtLeast(0)
                txRate = (tx - lastTx).coerceAtLeast(0)
            }
            lastRx = rx
            lastTx = tx
            rxTotal = (rx - sessionBaseRx).coerceAtLeast(0)
            txTotal = (tx - sessionBaseTx).coerceAtLeast(0)
        }
    }

    Column(
        modifier = Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 20.dp),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Row(
            modifier = Modifier.fillMaxWidth().padding(top = 10.dp, bottom = 12.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column(Modifier.weight(1f)) {
                LtrText("ORVO VPN", fontSize = 23.sp, fontWeight = FontWeight.Bold, color = OrvoColors.Text)
                Text("اتصال آمن وبسيط", fontSize = 12.sp, color = OrvoColors.SecondaryText)
            }
            Box(Modifier.size(42.dp), contentAlignment = Alignment.Center) {
                if (refreshing) {
                    CircularProgressIndicator(
                        modifier = Modifier.size(18.dp),
                        strokeWidth = 2.dp,
                        color = OrvoColors.Glow
                    )
                } else {
                    IconButton(onClick = onRefresh) {
                        Icon(Icons.Default.Refresh, "تحديث السيرفرات", tint = OrvoColors.SecondaryText)
                    }
                }
            }
            IconButton(onClick = onSettings) {
                Icon(Icons.Default.Settings, "الإعدادات", tint = OrvoColors.SecondaryText)
            }
        }
        Spacer(Modifier.height(10.dp))
        PowerButton(state = state, onClick = onPower)
        Spacer(Modifier.height(14.dp))
        Text(
            statusLabel(state),
            color = statusColor(state),
            fontSize = 18.sp,
            fontWeight = FontWeight.SemiBold
        )
        Spacer(Modifier.height(18.dp))
        LocationPill(server = server, autoBest = autoBest, onClick = onChooseServer)
        Spacer(Modifier.height(14.dp))
        Card(
            colors = CardDefaults.cardColors(containerColor = OrvoColors.Surface),
            border = BorderStroke(1.dp, OrvoColors.Border),
            shape = RoundedCornerShape(18.dp),
            modifier = Modifier.fillMaxWidth()
        ) {
            Column(Modifier.padding(16.dp)) {
                Row(
                    Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text("حالة الاتصال", color = OrvoColors.Text, fontWeight = FontWeight.SemiBold)
                    LtrText(
                        text = if (state == ConnectionState.CONNECTED) {
                            formatDuration((now - connectedAt).coerceAtLeast(0) / 1_000)
                        } else {
                            "00:00:00"
                        },
                        color = OrvoColors.Glow,
                        fontWeight = FontWeight.Medium,
                        fontSize = 14.sp
                    )
                }
                Spacer(Modifier.height(12.dp))
                HorizontalDivider(color = OrvoColors.Border)
                Spacer(Modifier.height(10.dp))
                MetricRow("التنزيل", "${formatRate(rxRate)}  •  ${formatBytes(rxTotal)}")
                MetricRow("الرفع", "${formatRate(txRate)}  •  ${formatBytes(txTotal)}")
            }
        }
        if (!error.isNullOrBlank()) {
            Spacer(Modifier.height(12.dp))
            Card(
                colors = CardDefaults.cardColors(containerColor = Color(0xFF2A1524)),
                border = BorderStroke(1.dp, OrvoColors.Error),
                modifier = Modifier.fillMaxWidth()
            ) {
                Row(
                    Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Text(error, color = OrvoColors.Text, fontSize = 13.sp, modifier = Modifier.weight(1f))
                    TextButton(onClick = onDismissError) { Text("حسناً", color = OrvoColors.Glow) }
                }
            }
        }
        Spacer(Modifier.height(16.dp))
    }
}

@Composable
private fun PowerButton(state: ConnectionState, onClick: () -> Unit) {
    val color = statusColor(state)
    val glow = Brush.linearGradient(listOf(OrvoColors.Glow.copy(alpha = 0.24f), OrvoColors.AccentDark.copy(alpha = 0.03f)))
    val pulse by rememberInfiniteTransition(label = "vpn-pulse").animateFloat(
        initialValue = 0.94f,
        targetValue = 1.0f,
        animationSpec = infiniteRepeatable(tween(1_250), RepeatMode.Reverse),
        label = "pulse"
    )
    Box(
        modifier = Modifier.size(204.dp).clip(CircleShape).background(glow).clickable(onClick = onClick),
        contentAlignment = Alignment.Center
    ) {
        Canvas(Modifier.size(182.dp)) {
            drawCircle(color.copy(alpha = 0.14f), radius = size.minDimension / 2 * pulse)
            drawCircle(color, radius = size.minDimension / 2, style = androidx.compose.ui.graphics.drawscope.Stroke(3.dp.toPx()))
            drawCircle(OrvoColors.Surface, radius = size.minDimension / 2 - 8.dp.toPx())
        }
        Icon(
            Icons.Default.PowerSettingsNew,
            contentDescription = "اتصال VPN",
            tint = if (state == ConnectionState.CONNECTED) OrvoColors.Glow else color,
            modifier = Modifier.size(68.dp)
        )
    }
}

@Composable
private fun LocationPill(server: Server?, autoBest: Boolean, onClick: () -> Unit) {
    val title = when {
        server != null -> countryNameArabic(server.countryCode, server.country)
        autoBest -> "الأفضل تلقائياً"
        else -> "اختر الدولة"
    }
    Card(
        modifier = Modifier.fillMaxWidth().clickable(onClick = onClick),
        colors = CardDefaults.cardColors(containerColor = OrvoColors.Surface),
        border = BorderStroke(1.dp, OrvoColors.Border),
        shape = RoundedCornerShape(16.dp)
    ) {
        Row(
            Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 14.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(server?.let { flagFor(it.countryCode) } ?: "🌐", fontSize = 24.sp)
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                Text(title, fontWeight = FontWeight.SemiBold, fontSize = 15.sp, color = OrvoColors.Text)
                Text("اضغط لتغيير الموقع", fontSize = 12.sp, color = OrvoColors.SecondaryText)
            }
            Icon(Icons.Default.ExpandMore, null, tint = OrvoColors.SecondaryText)
        }
    }
}

@Composable
private fun MetricRow(label: String, value: String) {
    Row(
        Modifier.fillMaxWidth().padding(vertical = 5.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(label, color = OrvoColors.SecondaryText, fontSize = 13.sp)
        LtrText(value.asEnglishDigits(), color = OrvoColors.Text, fontSize = 13.sp)
    }
}

@Composable
private fun LtrText(
    text: String,
    color: Color = OrvoColors.Text,
    fontSize: androidx.compose.ui.unit.TextUnit = 13.sp,
    fontWeight: FontWeight? = null,
    modifier: Modifier = Modifier
) {
    CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Ltr) {
        Text(
            text = text.asEnglishDigits(),
            color = color,
            fontSize = fontSize,
            fontWeight = fontWeight,
            maxLines = 1,
            modifier = modifier
        )
    }
}

@Composable
private fun CountriesScreen(
    servers: List<Server>,
    settings: AppSettings,
    selected: Server?,
    refreshing: Boolean,
    onRefresh: () -> Unit,
    onSelectCountry: (Server) -> Unit
) {
    var query by remember { mutableStateOf("") }
    val best = servers.maxByOrNull { it.autoRankScore(settings.preferredProtocol) }
    val groups = servers
        .groupBy { it.countryCode.ifBlank { it.country } }
        .mapValues { (_, list) -> list.maxByOrNull { it.autoRankScore(settings.preferredProtocol) }!! }
        .values
        .filter { server ->
            query.isBlank() ||
                countryNameArabic(server.countryCode, server.country).contains(query, ignoreCase = true) ||
                server.country.contains(query, ignoreCase = true)
        }
        .sortedBy { countryNameArabic(it.countryCode, it.country) }

    Column(Modifier.fillMaxSize().padding(horizontal = 16.dp)) {
        Row(
            Modifier.fillMaxWidth().padding(top = 10.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text("الدول", fontSize = 22.sp, fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f))
            Box(Modifier.size(42.dp), contentAlignment = Alignment.Center) {
                if (refreshing) {
                    CircularProgressIndicator(
                        modifier = Modifier.size(18.dp),
                        strokeWidth = 2.dp,
                        color = OrvoColors.Glow
                    )
                } else {
                    IconButton(onClick = onRefresh) {
                        Icon(Icons.Default.Refresh, "تحديث")
                    }
                }
            }
        }
        OutlinedTextField(
            value = query,
            onValueChange = { query = it },
            modifier = Modifier.fillMaxWidth().padding(vertical = 8.dp),
            singleLine = true,
            leadingIcon = { Icon(Icons.Default.Search, null) },
            placeholder = { Text("ابحث عن دولة") },
            shape = RoundedCornerShape(14.dp)
        )
        LazyColumn(
            modifier = Modifier.weight(1f).padding(top = 4.dp).pointerInput(onRefresh) {
                var pullDistance = 0f
                detectVerticalDragGestures(
                    onVerticalDrag = { _, dragAmount -> pullDistance += dragAmount },
                    onDragEnd = {
                        if (pullDistance > 100f) onRefresh()
                        pullDistance = 0f
                    },
                    onDragCancel = { pullDistance = 0f }
                )
            },
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            if (best != null && query.isBlank()) {
                item {
                    Card(
                        modifier = Modifier.fillMaxWidth().clickable { onSelectCountry(best) },
                        colors = CardDefaults.cardColors(containerColor = OrvoColors.Modal),
                        border = BorderStroke(1.dp, OrvoColors.Glow),
                        shape = RoundedCornerShape(16.dp)
                    ) {
                        Row(Modifier.padding(14.dp), verticalAlignment = Alignment.CenterVertically) {
                            Text("✦", color = OrvoColors.Glow, fontSize = 20.sp)
                            Spacer(Modifier.width(12.dp))
                            Column(Modifier.weight(1f)) {
                                Text("الأفضل تلقائياً", fontWeight = FontWeight.Bold, color = OrvoColors.Text)
                                Text(
                                    countryNameArabic(best.countryCode, best.country),
                                    color = OrvoColors.SecondaryText,
                                    fontSize = 12.sp
                                )
                            }
                            if (selected?.id == best.id) {
                                Icon(Icons.Default.Check, null, tint = OrvoColors.Connected)
                            }
                        }
                    }
                }
            }
            items(groups, key = { it.countryCode.ifBlank { it.country } }) { countryBest ->
                val isSelected = selected?.countryCode?.equals(countryBest.countryCode, ignoreCase = true) == true
                Card(
                    modifier = Modifier.fillMaxWidth().clickable { onSelectCountry(countryBest) },
                    colors = CardDefaults.cardColors(containerColor = OrvoColors.Surface),
                    border = BorderStroke(1.dp, if (isSelected) OrvoColors.Glow else OrvoColors.Border),
                    shape = RoundedCornerShape(14.dp)
                ) {
                    Row(
                        Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 14.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(flagFor(countryBest.countryCode), fontSize = 24.sp)
                        Spacer(Modifier.width(12.dp))
                        Text(
                            countryNameArabic(countryBest.countryCode, countryBest.country),
                            modifier = Modifier.weight(1f),
                            fontWeight = FontWeight.SemiBold,
                            color = OrvoColors.Text
                        )
                        if (isSelected) {
                            Icon(Icons.Default.Check, null, tint = OrvoColors.Connected)
                        }
                    }
                }
            }
            if (groups.isEmpty()) {
                item {
                    Text(
                        "لا توجد دول مطابقة",
                        color = OrvoColors.SecondaryText,
                        modifier = Modifier.padding(20.dp)
                    )
                }
            }
            item { Spacer(Modifier.height(12.dp)) }
        }
    }
}

@Composable
private fun SettingsScreen(
    settings: AppSettings,
    store: AppStore,
    repository: ServerRepository,
    lastUpdatedAt: Long,
    diagnosticLogs: List<String>,
    onClearLogs: () -> Unit,
    onImport: () -> Unit,
    onError: (String) -> Unit,
    onRefresh: () -> Unit,
    onClearCache: () -> Unit
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var mirrorsText by remember(settings.mirrorUrls) { mutableStateOf(settings.mirrorUrls.joinToString("\n")) }
    var feedUrl by remember(settings.remoteFeedUrl) { mutableStateOf(settings.remoteFeedUrl) }
    var username by remember(settings.defaultUsername) { mutableStateOf(settings.defaultUsername) }
    var password by remember(settings.defaultPassword) { mutableStateOf(settings.defaultPassword) }
    var resultMessage by remember { mutableStateOf<String?>(null) }
    var testing by remember { mutableStateOf(false) }
    var clearConfirm by remember { mutableStateOf(false) }
    var advancedExpanded by remember { mutableStateOf(false) }

    fun save(next: AppSettings) { scope.launch { store.saveSettings(next) } }

    LazyColumn(
        Modifier.fillMaxSize().padding(horizontal = 16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        item {
            Text("الإعدادات", fontSize = 22.sp, fontWeight = FontWeight.Bold, modifier = Modifier.padding(top = 10.dp))
        }
        item {
            SettingsCard("الاتصال") {
                SettingSwitch("الاتصال بالأفضل تلقائياً", settings.autoBest) {
                    save(settings.copy(autoBest = it))
                }
                SettingSwitch("الاتصال التلقائي عند فتح التطبيق", settings.autoConnectOnLaunch) {
                    save(settings.copy(autoConnectOnLaunch = it))
                }
                SettingSwitch("إعادة الاتصال التلقائي عند انقطاع الشبكة", settings.autoReconnect) {
                    save(settings.copy(autoReconnect = it))
                }
                HorizontalDivider(color = OrvoColors.Border)
                Text("البروتوكول", color = OrvoColors.SecondaryText, fontSize = 12.sp)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    PreferredProtocol.entries.forEach { protocol ->
                        val label = when (protocol) {
                            PreferredProtocol.AUTO -> "تلقائي"
                            PreferredProtocol.UDP -> "UDP"
                            PreferredProtocol.TCP -> "TCP"
                        }
                        FilterChip(
                            selected = settings.preferredProtocol == protocol,
                            onClick = { save(settings.copy(preferredProtocol = protocol)) },
                            label = { Text(label) }
                        )
                    }
                }
            }
        }
        item {
            SettingsCard("الحماية والشبكة") {
                Text("خادم DNS", color = OrvoColors.SecondaryText, fontSize = 12.sp)
                Row(
                    Modifier.horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    DnsOption.entries.forEach { option ->
                        FilterChip(
                            selected = settings.dnsOption == option,
                            onClick = { save(settings.copy(dnsOption = option)) },
                            label = { LtrText(option.label, fontSize = 12.sp) }
                        )
                    }
                }
                SettingSwitch("حماية من تسرب IPv6", settings.ipv6LeakProtection) {
                    save(settings.copy(ipv6LeakProtection = it))
                }
                Text("تحسين الاتصال (MTU)", color = OrvoColors.SecondaryText, fontSize = 12.sp)
                Row(
                    Modifier.horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    MtuOption.entries.forEach { option ->
                        FilterChip(
                            selected = settings.mtuOption == option,
                            onClick = { save(settings.copy(mtuOption = option)) },
                            label = { Text(option.label.asEnglishDigits()) }
                        )
                    }
                }
                OutlinedButton(
                    onClick = {
                        val intent = android.content.Intent(android.provider.Settings.ACTION_VPN_SETTINGS)
                        runCatching { context.startActivity(intent) }.onFailure { onError("تعذر فتح إعدادات VPN") }
                    },
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text("الحماية الدائمة (إعدادات VPN في النظام)")
                }
            }
        }
        item {
            SettingsCard("التطبيق") {
                val updatedLabel = if (lastUpdatedAt > 0L) {
                    "آخر تحديث: ${SimpleDateFormat("HH:mm", Locale.US).format(lastUpdatedAt)}"
                } else {
                    "لم يتم التحديث بعد"
                }
                Text(updatedLabel.asEnglishDigits(), color = OrvoColors.SecondaryText, fontSize = 12.sp)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Button(onClick = onRefresh, modifier = Modifier.weight(1f)) {
                        Text("تحديث السيرفرات الآن")
                    }
                    OutlinedButton(onClick = { clearConfirm = true }, modifier = Modifier.weight(1f)) {
                        Text("مسح الذاكرة المؤقتة")
                    }
                }
                HorizontalDivider(color = OrvoColors.Border)
                Text("\u200EORVO VPN • الإصدار 1.0".asEnglishDigits(), color = OrvoColors.Text, fontWeight = FontWeight.Medium)
                Text(
                    "تطبيق بسيط وآمن لتصفح الإنترنت بحرية. لا يقوم التطبيق بجمع أو مشاركة بياناتك.",
                    color = OrvoColors.SecondaryText,
                    fontSize = 12.sp
                )
            }
        }
        item {
            Card(
                modifier = Modifier.fillMaxWidth(),
                colors = CardDefaults.cardColors(containerColor = OrvoColors.Surface),
                border = BorderStroke(1.dp, OrvoColors.Border),
                shape = RoundedCornerShape(16.dp)
            ) {
                Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Row(
                        Modifier.fillMaxWidth().clickable { advancedExpanded = !advancedExpanded },
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text("إعدادات متقدمة", Modifier.weight(1f), fontWeight = FontWeight.SemiBold, color = OrvoColors.Text)
                        Icon(
                            if (advancedExpanded) Icons.Default.ExpandLess else Icons.Default.ExpandMore,
                            contentDescription = null,
                            tint = OrvoColors.SecondaryText
                        )
                    }
                    AnimatedVisibility(visible = advancedExpanded) {
                        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                            HorizontalDivider(color = OrvoColors.Border)
                            SettingSwitch("وضع التوافق (إعدادات السيرفر بدون إضافات)", settings.compatibilityMode) {
                                save(settings.copy(compatibilityMode = it))
                            }
                            Text(
                                "يتجاوز مؤقتاً حقن DNS وحظر IPv6 لأغراض الاختبار فقط مع بقاء الحماية الأمنية مفعّلة.",
                                color = OrvoColors.SecondaryText,
                                fontSize = 11.sp
                            )
                            Text("مصادر السيرفرات", color = OrvoColors.SecondaryText, fontSize = 12.sp)
                            SettingSwitch("VPN Gate", settings.useVpnGate) { save(settings.copy(useVpnGate = it)) }
                            SettingSwitch("خلاصة JSON عن بُعد", settings.useRemoteFeed) { save(settings.copy(useRemoteFeed = it)) }
                            OutlinedTextField(
                                mirrorsText,
                                {
                                    mirrorsText = it
                                    save(settings.copy(mirrorUrls = it.lines().map(String::trim).filter(String::isNotBlank)))
                                },
                                modifier = Modifier.fillMaxWidth(),
                                minLines = 2,
                                label = { Text("روابط VPN Gate الاحتياطية (رابط في كل سطر)") }
                            )
                            OutlinedTextField(
                                feedUrl,
                                { feedUrl = it; save(settings.copy(remoteFeedUrl = it)) },
                                modifier = Modifier.fillMaxWidth(),
                                singleLine = true,
                                label = { Text("رابط خلاصة JSON") },
                                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri)
                            )
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Button(
                                    onClick = {
                                        testing = true
                                        scope.launch {
                                            resultMessage = runCatching { "تم العثور على ${repository.testRemote(feedUrl)} سيرفر" }
                                                .getOrElse { "فشل الاختبار: ${it.message}" }
                                            testing = false
                                        }
                                    },
                                    enabled = feedUrl.isNotBlank() && !testing
                                ) { Text(if (testing) "جارٍ الاختبار..." else "اختبار الرابط") }
                                resultMessage?.let {
                                    Text(it, Modifier.padding(start = 8.dp), color = OrvoColors.SecondaryText, fontSize = 11.sp)
                                }
                            }
                            CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Ltr) {
                                Text(
                                    "[{ id, name, country, countryCode, protocol, host, port, sourceLabel, tier, enabled, username, password, ovpnBase64 | ovpnUrl }]",
                                    color = OrvoColors.SecondaryText,
                                    fontSize = 11.sp
                                )
                            }
                            HorizontalDivider(color = OrvoColors.Border)
                            OutlinedTextField(
                                username,
                                { username = it; save(settings.copy(defaultUsername = it)) },
                                modifier = Modifier.fillMaxWidth(),
                                label = { Text("اسم المستخدم الافتراضي") },
                                singleLine = true
                            )
                            OutlinedTextField(
                                password,
                                { password = it; save(settings.copy(defaultPassword = it)) },
                                modifier = Modifier.fillMaxWidth(),
                                label = { Text("كلمة المرور الافتراضية") },
                                singleLine = true,
                                visualTransformation = PasswordVisualTransformation()
                            )
                            Button(onClick = onImport) { Text("استيراد ملف .ovpn") }
                            settings.localImports.forEach { item ->
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    Text(item.name, Modifier.weight(1f), color = OrvoColors.Text, fontSize = 13.sp)
                                    TextButton(onClick = {
                                        save(settings.copy(localImports = settings.localImports.filterNot { it.id == item.id }))
                                    }) {
                                        Text("حذف", color = OrvoColors.Error)
                                    }
                                }
                            }
                            HorizontalDivider(color = OrvoColors.Border)
                            Text("سجل التشخيص", color = OrvoColors.SecondaryText, fontSize = 12.sp)
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                OutlinedButton(
                                    onClick = {
                                        val clipboard = context.getSystemService(android.content.Context.CLIPBOARD_SERVICE) as android.content.ClipboardManager
                                        clipboard.setPrimaryClip(android.content.ClipData.newPlainText("ORVO VPN Logs", diagnosticLogs.joinToString("\n")))
                                    },
                                    enabled = diagnosticLogs.isNotEmpty(),
                                    modifier = Modifier.weight(1f)
                                ) { Text("نسخ السجل") }
                                OutlinedButton(
                                    onClick = onClearLogs,
                                    enabled = diagnosticLogs.isNotEmpty(),
                                    modifier = Modifier.weight(1f)
                                ) { Text("مسح السجل") }
                            }
                            CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Ltr) {
                                Text(
                                    text = if (diagnosticLogs.isEmpty()) "No diagnostic events yet." else diagnosticLogs.joinToString("\n"),
                                    color = OrvoColors.SecondaryText,
                                    fontSize = 11.sp
                                )
                            }
                        }
                    }
                }
            }
        }
        item { Spacer(Modifier.height(12.dp)) }
    }
    if (clearConfirm) {
        AlertDialog(
            onDismissRequest = { clearConfirm = false },
            title = { Text("مسح الذاكرة المؤقتة؟") },
            text = { Text("سيتم حذف قائمة السيرفرات المحفوظة محلياً.") },
            confirmButton = {
                TextButton(onClick = { onClearCache(); clearConfirm = false }) { Text("مسح") }
            },
            dismissButton = { TextButton(onClick = { clearConfirm = false }) { Text("إلغاء") } }
        )
    }
}

@Composable
private fun SettingsCard(title: String, content: @Composable () -> Unit) {
    Card(
        modifier = Modifier.fillMaxWidth(),
        colors = CardDefaults.cardColors(containerColor = OrvoColors.Surface),
        border = BorderStroke(1.dp, OrvoColors.Border),
        shape = RoundedCornerShape(16.dp)
    ) {
        Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Text(title, fontWeight = FontWeight.SemiBold, color = OrvoColors.Text)
            content()
        }
    }
}

@Composable
private fun SettingSwitch(title: String, checked: Boolean, onChecked: (Boolean) -> Unit) {
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Text(title, Modifier.weight(1f), color = OrvoColors.Text, fontSize = 14.sp)
        Switch(checked, onCheckedChange = onChecked)
    }
}

private fun statusLabel(state: ConnectionState): String = when (state) {
    ConnectionState.CONNECTED -> "متصل"
    ConnectionState.CONNECTING -> "جاري الاتصال..."
    ConnectionState.DISCONNECTED, ConnectionState.IDLE, ConnectionState.READYFORCONNECT -> "غير متصل"
    ConnectionState.DISCONNECTING -> "جارٍ قطع الاتصال..."
    ConnectionState.PERMISSION_NOT_GRANTED -> "يلزم السماح باتصال VPN"
}

private fun statusColor(state: ConnectionState): Color = when (state) {
    ConnectionState.CONNECTED -> OrvoColors.Connected
    ConnectionState.CONNECTING -> OrvoColors.Connecting
    ConnectionState.DISCONNECTED, ConnectionState.IDLE, ConnectionState.READYFORCONNECT -> OrvoColors.Disconnected
    ConnectionState.DISCONNECTING -> OrvoColors.Connecting
    ConnectionState.PERMISSION_NOT_GRANTED -> OrvoColors.Error
}

private fun formatDuration(seconds: Long): String =
    String.format(Locale.US, "%02d:%02d:%02d", seconds / 3600, (seconds / 60) % 60, seconds % 60)

private fun formatBytes(bytes: Long): String = when {
    bytes >= 1_000_000_000 -> String.format(Locale.US, "%.2f GB", bytes / 1_000_000_000.0)
    bytes >= 1_000_000 -> String.format(Locale.US, "%.2f MB", bytes / 1_000_000.0)
    bytes >= 1_000 -> String.format(Locale.US, "%.1f KB", bytes / 1_000.0)
    else -> "$bytes B"
}

private fun formatRate(bytesPerSecond: Long): String =
    String.format(Locale.US, "%.2f Mbps", bytesPerSecond * 8 / 1_000_000.0)

private fun flagFor(code: String): String {
    if (code.length != 2 || code.any { it !in 'A'..'Z' && it !in 'a'..'z' }) return "🌐"
    return code.uppercase().map { char ->
        String(Character.toChars(0x1F1E6 + char.code - 'A'.code))
    }.joinToString("")
}

private fun queryDisplayName(context: android.content.Context, uri: Uri): String {
    val cursor = context.contentResolver.query(uri, arrayOf(android.provider.OpenableColumns.DISPLAY_NAME), null, null, null)
    return cursor?.use {
        if (it.moveToFirst()) it.getString(0) else "سيرفر محلي"
    } ?: "سيرفر محلي"
}
